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
import com.fs.starfarer.api.combat.ShipSystemAPI;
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
import divisionai.DivisionModel.DivisionIntentType;
import divisionai.DivisionModel.DivisionState;
import divisionai.DivisionModel.ShipRankState;
import divisionai.DivisionModel.TacticalZoneType;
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

/**
 * Battlefield Firepower-Space & Weapon-Arc Evaluator:
 *  1. Profiles every ship's weapons into "General" (anti-ship) and "Point Defense" (PD) roles across
 *     three time horizons:
 *       - Alpha Strike Score (0-2s burst/salvo deletion potential)
 *       - Short DoT Score (4-6s tactical pass burst DPS)
 *       - Sustained DoT Score (15-30s flux-clamped continuous DPS)
 *  2. Maintains a temporally and angularly stabilized 24-sector Polar Firepower Rose per ship
 *     (angular-velocity slew padding + soft cosine arc shoulders + asymmetric rise/fall EMA +
 *     instant blind-spot drop when a ship overloads or vents) so numbers never oscillate
 *     schizophrenically while genuine blind spots and disunified arcs are immediately exploitable.
 *  3. Detects L-shaped (~90 deg) and U-shaped (120-180 deg) overlapping crossfire cordons at any
 *     battlefield point so Hammerheads and Frigate Packs avoid diving into multi-vector kill pockets.
 *  4. Renders stabilized Firepower Roses / Planes on the battle screen (live view and Tab map),
 *     toggled via a compact button on the right side of the battle screen (OFF by default).
 */
public class BattlefieldFirepowerEvaluator {

    public static final int NUM_SECTORS = 24; // 15 degrees per sector around ship hull
    public static final float SECTOR_DEG = 360f / NUM_SECTORS;
    // 0.10s TSFC keyframe cadence, canonical 0.50s (2 Hz) C2 EMA reference cadence, & 2.0s max keyframe age
    public static final float TSFC_EVAL_INTERVAL = 0.10f;
    public static final float CANONICAL_C2_DT = 0.50f;
    public static final float TSFC_KEYFRAME_MAX_AGE = 2.0f;

    // Per-channel division EMA timestamps so invoking multiple BFE update methods on the same tick
    // never zeroes out dt for subsequent channels, while 10 Hz vs 2 Hz produces identical decay rates.
    private static final Map<DivisionState, Float> lastFirepowerEmaTimeByDiv = new java.util.WeakHashMap<>();
    private static final Map<DivisionState, Float> lastBaseSpeedEmaTimeByDiv = new java.util.WeakHashMap<>();
    private static final Map<DivisionState, Float> lastCrossGroupEmaTimeByDiv = new java.util.WeakHashMap<>();
    private static final Map<DivisionState, Float> lastConvergenceFocalEmaTimeByDiv = new java.util.WeakHashMap<>();
    private static final Map<DivisionState, Float> lastDirTimeEmaTimeByDiv = new java.util.WeakHashMap<>();
    private static final Map<DivisionState, Float> lastDirSpaceEmaTimeByDiv = new java.util.WeakHashMap<>();

    // Render-pass caches to avoid recomputing O(D^2 * 24) telemetry or copying FleetData lists every 60 FPS frame
    static CombatEngineAPI lastTimeSpaceConvEngine = null;
    static CombatEngineAPI lastRoseUpdateEngine = null;
    static float lastTimeSpaceConvUpdateTime = -100f;
    static float lastRoseUpdateTime = -100f;
    static float lastDivisionWatermarkDecayTime = -100f;
    static int lastTimeSpaceConvDivCountSig = -1;

    // Sliding opacity battle-high watermarks (track highest values seen in the current battle)
    static float battleMaxShipSustainedPeak = 220f;
    static float battleMaxShipShortDotPeak = 300f;
    static float battleMaxShipAlphaPeak = 480f;
    static float battleMaxShipCombinedPower = 300f;
    static float battleMaxDivisionSpaceDominance = 30f;
    static float battleMaxDivisionFreeTimeRadius = 1200f;
    static float battleMaxDivisionConvergenceScore = 25f;
    static int battleActiveFirepowerUnitCount = 1;
    static int battleActiveDivisionCount = 1;

    // Asymmetric temporal stabilization time constants (seconds) tuned for 0.10s keyframe sampling
    static final float TAU_HEADING_SMOOTH = 0.22f;
    static final float TAU_RISE = 0.24f;
    static final float TAU_FALL = 1.15f;
    static final float TAU_VENT_DROP = 0.14f;

    // Tactical Time Horizon for Division Mobility (seconds)
    public static final float TIME_HORIZON_SECONDS = 18.0f;

    public static final float STICKY_ENEMY_VISIBILITY_GRACE_SECONDS = 2.75f;
    static final Map<String, Float> enemyShipLastSeenTimeById = new HashMap<>();
    static final Map<String, Vector2f> smoothedEnemyVisualCentroidByDivId = new HashMap<>();

    static BattleGroupState activePlayerGroupRef = null;
    static BattleGroupState activeAlliedGroupRef = null;
    static BattleGroupState activeEnemyGroupRef = null;
    static BattleGroupState activeSide1OpposingViewRef = null;
    static BattleGroupState activeSide0OpposingViewRef = null;

    static final Map<String, ShipFirepowerRose> rosesByShipId = new HashMap<>();
    static final Map<String, DivisionState> stationBastionsByShipId = new HashMap<>();
    static final Map<String, DivisionState> independentShipUnitsByShipId = new HashMap<>();

    /**
     * Three-way tactical fire classification:
     *  - GENERAL:       Anti-ship weaponry (main guns, strike missiles, heavy beams).
     *  - POINT_DEFENSE: Dedicated anti-strike-craft / anti-missile point defense (small PD lasers, Vulcans, Light MGs).
     *  - HYBRID:        Dual-purpose weaponry effective against BOTH ships and strike craft
     *                   (Large/Medium Flak Cannons, Devastator Cannons, Dual Flak, Heavy Machine Guns, Paladin PD, PD_ALSO guns).
     */
    public enum FireClassification {
        GENERAL,
        POINT_DEFENSE,
        HYBRID
    }

    public static WeaponSize resolveEffectiveWeaponSize(WeaponAPI w) {
        if (w == null) return WeaponSize.SMALL;
        WeaponSize specSize = w.getSize();
        WeaponSize slotSize = (w.getSlot() != null) ? w.getSlot().getSlotSize() : null;
        if (specSize == WeaponSize.LARGE || slotSize == WeaponSize.LARGE) return WeaponSize.LARGE;
        if (specSize == WeaponSize.MEDIUM || slotSize == WeaponSize.MEDIUM) return WeaponSize.MEDIUM;
        return specSize != null ? specSize : (slotSize != null ? slotSize : WeaponSize.SMALL);
    }

    public static FireClassification classifyWeaponFire(WeaponAPI w) {
        if (w == null) return FireClassification.GENERAL;
        FireClassification cached = weaponFireClassCache.get(w);
        if (cached != null) return cached;
        FireClassification computed = computeWeaponFireClassUncached(w);
        weaponFireClassCache.put(w, computed);
        return computed;
    }

    private static FireClassification computeWeaponFireClassUncached(WeaponAPI w) {
        boolean isStrike = w.hasAIHint(AIHints.STRIKE);
        if (isStrike) return FireClassification.GENERAL;

        boolean isPdOnly = w.hasAIHint(AIHints.PD_ONLY) || w.hasAIHint(AIHints.ANTI_FTR);
        boolean isPdAlso = w.hasAIHint(AIHints.PD_ALSO);
        boolean isPd = isPdOnly || isPdAlso || w.hasAIHint(AIHints.PD);

        WeaponSize size = resolveEffectiveWeaponSize(w);
        String wId = w.getId() != null ? w.getId().toLowerCase(Locale.ROOT) : "";
        String wName = (w.getDisplayName() != null) ? w.getDisplayName().toLowerCase(Locale.ROOT) : "";

        // Hybrid weapons: explicit PD_ALSO weapons, Flak/Devastator/Paladin/HMG families,
        // any LARGE PD mount, or any MEDIUM non-PD_ONLY PD weapon
        boolean isNamedHybrid = wId.contains("flak") || wId.contains("devastator")
                || wId.contains("heavymg") || wId.contains("guardian") || wId.contains("paladin")
                || wName.contains("flak") || wName.contains("devastator");
        if (isPdAlso || isNamedHybrid
                || (isPd && size == WeaponSize.LARGE)
                || (isPd && !isPdOnly && size == WeaponSize.MEDIUM)) {
            return FireClassification.HYBRID;
        }
        if (isPd) {
            return FireClassification.POINT_DEFENSE;
        }
        return FireClassification.GENERAL;
    }

    public static float getShipHybridFirepower(ShipAPI ship) {
        if (ship == null) return 0f;
        ShipFirepowerRose rose = rosesByShipId.get(ship.getId());
        if (rose != null && rose.initialized) {
            return rose.peakSectorHybrid;
        }
        float totalHybrid = 0f;
        List<WeaponAPI> weapons = ship.getAllWeapons();
        if (weapons != null) {
            for (WeaponAPI w : weapons) {
                if (!isUsableCombatWeapon(w) || w.isDisabled() || w.isPermanentlyDisabled()) continue;
                if (classifyWeaponFire(w) == FireClassification.HYBRID) {
                    WeaponSize sz = resolveEffectiveWeaponSize(w);
                    totalHybrid += (sz == WeaponSize.LARGE ? 240f : (sz == WeaponSize.MEDIUM ? 135f : 55f));
                }
            }
        }
        return totalHybrid;
    }

    /**
     * Stabilized 24-sector Polar Firepower Rose for a single ship.
     * Sector 0 is centered on 0 deg (ship bow, relative to smoothedFacingDeg);
     * Sector 6 is +90 deg (port beam); Sector 12 is 180 deg (stern); Sector 18 is 270 deg (starboard beam).
     */
    public static class ShipFirepowerRose {
        public final String shipId;
        public ShipAPI ship;
        public float smoothedFacingDeg;
        public boolean initialized = false;
        public float lastUpdateTime = -100f;

        // 0.10s Keyframe timestamps & previous-keyframe buffers (anything > 2.0s old is thrown into the bin)
        public float prevKeyframeTime = -100f;
        public float currKeyframeTime = -100f;
        public float prevFacingDeg;
        public float prevReadinessMult = 1f;
        public float prevPeakShortDot = 1f;
        public float prevPeakAlpha = 1f;
        public float prevPeakSustained = 1f;
        public final float[] prevAlpha = new float[NUM_SECTORS];
        public final float[] prevShortDot = new float[NUM_SECTORS];
        public final float[] prevSustainedDot = new float[NUM_SECTORS];
        public final float[] prevPdScore = new float[NUM_SECTORS];
        public final float[] prevGeneralRange = new float[NUM_SECTORS];
        public final float[] prevSustainedRange = new float[NUM_SECTORS];
        public final float[] prevShortRange = new float[NUM_SECTORS];
        public final float[] prevAlphaRange = new float[NUM_SECTORS];
        public final float[] prevPdRange = new float[NUM_SECTORS];

        // Smoothed 3-horizon General scores, PD score, & Hybrid score per 15-degree sector
        public final float[] alpha = new float[NUM_SECTORS];
        public final float[] shortDot = new float[NUM_SECTORS];
        public final float[] sustainedDot = new float[NUM_SECTORS];
        public final float[] pdScore = new float[NUM_SECTORS];
        public final float[] hybridScore = new float[NUM_SECTORS];

        // Smoothed weapon reach (world units) per sector, weighted by potential damage per horizon
        public final float[] generalRange = new float[NUM_SECTORS];
        public final float[] sustainedRange = new float[NUM_SECTORS];
        public final float[] shortRange = new float[NUM_SECTORS];
        public final float[] alphaRange = new float[NUM_SECTORS];
        public final float[] directFireRange = new float[NUM_SECTORS];
        public final float[] pdRange = new float[NUM_SECTORS];
        public final float[] hybridRange = new float[NUM_SECTORS];
        public final float[] beamShare = new float[NUM_SECTORS];

        // Summary metrics for fast queries, potential-damage weighting, and blind-spot comparison
        public float peakSectorShortDot = 1f;
        public float peakSectorAlpha = 1f;
        public float peakSectorSustained = 1f;
        public float peakSectorHybrid = 0f;
        public float maxGeneralRange = 600f;
        public float maxDirectFireRange = 0f;
        public boolean directFireRangeTracked = false;
        public float maxPdRange = 400f;
        public float maxHybridRange = 400f;
        public boolean hasActiveBeamDropoff = false;
        public WeaponAPI representativeBeamWeapon = null;
        public float beamBakedMidMult = 1.0f;
        public float liveReadinessMult = 1f;
        public float antiShieldShare = 0.5f;
        public float antiArmorShare = 0.5f;
        public float magazineReloadingRatio = 0.0f;
        public float directFireFraction = 1.0f; // [0..1] direct-fire non-missile share (subject to friendly-hull occlusion)
        public float cachedFullArmorIntegrity = -1f; // [0.08..1.0] O(1) cached full-grid armor integrity for Space EHP
        public float cachedCombatPower = -1f;
        public float cachedIntrinsicTsfMass = -1f;
        public float cachedWeaponFluxPerSec = -1f;
        public float cachedPowerFlux = -1f;
        public float cachedPowerHull = -1f;
        public boolean cachedPowerOvl = false;
        public float cachedBowArmorIntegrity = 1.0f;
        public boolean cachedCrippledOrExhausted = false;
        public boolean cachedPhaseShip = false;
        public boolean cachedShieldlessArmorTank = false;
        public boolean shipFlagsInitialized = false;
        // Absolute potential-damage weight [0.35 .. 1.35] so heavy capital/cruiser firepower envelopes
        // render with visibly greater weight, reach prominence, and lethality contours than light plinkers
        public float potentialDamageWeight = 0.65f;

        public ShipFirepowerRose(ShipAPI ship) {
            this.shipId = ship.getId();
            this.ship = ship;
            float f = normalizeAngle360(ship.getFacing());
            this.smoothedFacingDeg = f;
            this.prevFacingDeg = f;
        }

        /**
         * Returns the C1 smoothstep keyframe interpolation factor in [0.0, 1.0] at {@code renderNow},
         * or -1.0f if this rose is uninitialized or its latest keyframe is older than {@link #TSFC_KEYFRAME_MAX_AGE}
         * (2.0 seconds — thrown into the bin).
         */
        public float computeKeyframeBlendFactor(float renderNow) {
            if (!initialized || currKeyframeTime < -50f) return -1f;
            float elapsedSinceCurr = renderNow - currKeyframeTime;
            if (elapsedSinceCurr > TSFC_KEYFRAME_MAX_AGE) {
                return -1f;
            }
            float span = currKeyframeTime - prevKeyframeTime;
            if (span <= 1e-4f || span > TSFC_KEYFRAME_MAX_AGE) {
                return 1.0f;
            }
            float u = clampVal(elapsedSinceCurr / span, 0.0f, 1.0f);
            return u;
        }

        public float getInterpolatedFacingDeg(float kfBlend) {
            if (kfBlend >= 0.999f) return smoothedFacingDeg;
            if (kfBlend <= 0.001f) return prevFacingDeg;
            float diff = shortestAngleDiffDeg(prevFacingDeg, smoothedFacingDeg);
            return normalizeAngle360(prevFacingDeg + diff * kfBlend);
        }

        static float sampleInterpolatedArrayAtRelAngle(float[] prevArr, float[] currArr, float kfBlend, float relAngleDeg) {
            float exactIdx = (relAngleDeg / SECTOR_DEG);
            int idx0 = ((int) Math.floor(exactIdx)) % NUM_SECTORS;
            if (idx0 < 0) idx0 += NUM_SECTORS;
            int idx1 = (idx0 + 1) % NUM_SECTORS;
            float frac = exactIdx - (float) Math.floor(exactIdx);
            float v0 = prevArr[idx0] + (currArr[idx0] - prevArr[idx0]) * kfBlend;
            float v1 = prevArr[idx1] + (currArr[idx1] - prevArr[idx1]) * kfBlend;
            return v0 * (1f - frac) + v1 * frac;
        }

        static float sampleInterpolatedRangeArrayAtRelAngle(float[] prevArr, float[] currArr, float kfBlend, float relAngleDeg) {
            float exactIdx = (relAngleDeg / SECTOR_DEG);
            int idx0 = ((int) Math.floor(exactIdx)) % NUM_SECTORS;
            if (idx0 < 0) idx0 += NUM_SECTORS;
            int idx1 = (idx0 + 1) % NUM_SECTORS;
            float frac = exactIdx - (float) Math.floor(exactIdx);
            float r0 = prevArr[idx0] + (currArr[idx0] - prevArr[idx0]) * kfBlend;
            float r1 = prevArr[idx1] + (currArr[idx1] - prevArr[idx1]) * kfBlend;
            if (r0 > 10f && r1 <= 10f) return r0;
            if (r1 > 10f && r0 <= 10f) return r1;
            return r0 * (1f - frac) + r1 * frac;
        }

        static float sampleRangeArrayAtRelAngle(float[] arr, float relAngleDeg) {
            float exactIdx = (relAngleDeg / SECTOR_DEG);
            int idx0 = ((int) Math.floor(exactIdx)) % NUM_SECTORS;
            if (idx0 < 0) idx0 += NUM_SECTORS;
            int idx1 = (idx0 + 1) % NUM_SECTORS;
            float frac = exactIdx - (float) Math.floor(exactIdx);
            float r0 = arr[idx0];
            float r1 = arr[idx1];
            if (r0 > 10f && r1 <= 10f) return r0;
            if (r1 > 10f && r0 <= 10f) return r1;
            return r0 * (1f - frac) + r1 * frac;
        }




        /** Interpolates Short DoT score at a world bearing (degrees). */
        public float sampleShortDotAtWorldAngle(float worldAngleDeg) {
            return sampleArrayAtRelAngle(shortDot, normalizeAngle360(worldAngleDeg - smoothedFacingDeg));
        }

        /** Interpolates Alpha Strike score at a world bearing (degrees). */
        public float sampleAlphaAtWorldAngle(float worldAngleDeg) {
            return sampleArrayAtRelAngle(alpha, normalizeAngle360(worldAngleDeg - smoothedFacingDeg));
        }


        /** Interpolates Point Defense score at a world bearing (degrees). */
        public float samplePdAtWorldAngle(float worldAngleDeg) {
            return sampleArrayAtRelAngle(pdScore, normalizeAngle360(worldAngleDeg - smoothedFacingDeg));
        }

        /** Interpolates Hybrid (dual anti-ship + anti-strike-craft) score at a world bearing (degrees). */
        public float sampleHybridAtWorldAngle(float worldAngleDeg) {
            return sampleArrayAtRelAngle(hybridScore, normalizeAngle360(worldAngleDeg - smoothedFacingDeg));
        }

        static float sampleArrayAtRelAngle(float[] arr, float relAngleDeg) {
            float exactIdx = (relAngleDeg / SECTOR_DEG);
            int idx0 = ((int) Math.floor(exactIdx)) % NUM_SECTORS;
            if (idx0 < 0) idx0 += NUM_SECTORS;
            int idx1 = (idx0 + 1) % NUM_SECTORS;
            float frac = exactIdx - (float) Math.floor(exactIdx);
            return arr[idx0] * (1f - frac) + arr[idx1] * frac;
        }
    }

    /**
     * Result of evaluating overlapping weapon arcs at a candidate point P(x, y) on the battlefield.
     */
    public static class PointFirepowerEval {
        public float incomingAlpha;
        public float incomingShortDot;
        public float incomingSustainedDot;
        public float incomingPd;
        public float incomingHybrid;

        public float friendlyShortDot;
        public float friendlySustainedDot;

        // Resultant unit direction pointing from P toward the net center of incoming enemy fire
        public float threatDirX;
        public float threatDirY;

        // 0.0 = unidirectional fire, ~0.35-0.55 = L-shaped 90-deg cordon, >= 0.62 = U-shaped 3-sided pocket
        public float cordonIndex;
        public float angularSpreadDeg;
        public int activeThreatOctants;

        // Combined danger score weighted by crossfire cordon multiplier and ship shield arc vulnerability
        public float effectiveDanger;

        // 8 compass octants of incoming Short DoT around P (for visualizing converging L/U crossfire vectors)
        public final float[] octantThreat = new float[8];
    }

    private static final int MAX_HULL_OCCLUSION_DISKS = 64;
    private static final float[] SCRATCH_OCC_CX = new float[MAX_HULL_OCCLUSION_DISKS];
    private static final float[] SCRATCH_OCC_CY = new float[MAX_HULL_OCCLUSION_DISKS];
    private static final float[] SCRATCH_OCC_RAD = new float[MAX_HULL_OCCLUSION_DISKS];
    private static final int[] SCRATCH_OCC_SIDE = new int[MAX_HULL_OCCLUSION_DISKS];

    private static float computeHorizonRangeFactor(float dist, float reach, float buffer) {
        if (reach <= 50f || dist > reach + buffer) return 0f;
        if (dist <= reach * 0.85f) return 1.0f;
        float u = (dist - reach * 0.85f) / Math.max(110f, reach * 0.15f + buffer);
        u = Math.max(0f, Math.min(1f, u));
        return 0.5f * (1.0f + CombatPhysicsProfile.fastCosDeg(u * 180f));
    }

    /**
     * Zero-trig smooth cubic Hermite range-band envelope for 60 Hz {@link ShipCaptainAI} TSFC evaluation.
     * Full weight inside {@code 0.85 * reach}, smoothly tapering to 0 at {@code reach + max(80, 0.16 * reach)}.
     */
    static float evalHermiteHorizonFactor(float dist, float reach) {
        if (reach <= 50f) return 0f;
        float outer = reach + Math.max(80f, reach * 0.16f);
        if (dist > outer) return 0f;
        float inner = reach * 0.85f;
        if (dist <= inner) return 1.0f;
        float u = (dist - inner) / Math.max(40f, outer - inner);
        if (u <= 0f) return 1.0f;
        if (u >= 1f) return 0f;
        return 1.0f - u * u * (3.0f - 2.0f * u);
    }

    private static final float FAST_LOG2_TWO_OVER_LN2 = 2.88539008f; // 2 / ln(2)

    /**
     * Spec 01 C2-INV-37 / PERF-INV-01: C2-JIT-safe fast base-2 logarithm (ZERO {@code java.lang.Math.log}).
     * Uses IEEE-754 float exponent extraction + Padé-series mantissa approximation (max abs error < 1e-4 for x > 0).
     */
    public static float fastLog2(float x) {
        if (x <= 0f || Float.isNaN(x)) return -126f;
        if (Float.isInfinite(x)) return 128f;
        float subnormalAdj = 0f;
        if (x < 1.17549435e-38f) {
            x *= 16777216f; // 2^24
            subnormalAdj = -24f;
        }
        int bits = Float.floatToRawIntBits(x);
        int exp = ((bits >>> 23) & 0xFF) - 127;
        float m = Float.intBitsToFloat((bits & 0x007FFFFF) | 0x3F800000);
        float u = (m - 1.0f) / (m + 1.0f);
        float u2 = u * u;
        float log2m = FAST_LOG2_TWO_OVER_LN2 * u * (1.0f + u2 * (0.33333334f + u2 * 0.211f));
        return exp + log2m + subnormalAdj;
    }

    /**
     * Spec 01 C2-INV-37: Unified single predicate for whether {@code div} operates under Convergence doctrine
     * in {@code group} (honoring explicit override, Alpha Core division command, and Convergence OTC fleet command).
     */
    public static boolean isDivisionUnderConvergence(BattleGroupState group, DivisionState div) {
        if (group != null && group.forceConvergenceOverride != null) {
            return group.forceConvergenceOverride.booleanValue();
        }
        return (div != null && div.useConvergence) || (group != null && group.useConvergence);
    }

    /**
     * Spec 01 C2-INV-37: O(1) live-distance beam dropoff rescale relative to the mid-range multiplier baked into
     * {@code rose}. Returns exact {@code 1.0f} when Beam Dropoff is inactive (1.0x Vanilla parity, PHYS-INV-01).
     */
    private static float resolveRoseLiveBeamScale(ShipFirepowerRose rose, float relAngleDeg, float dist) {
        if (rose == null || !rose.hasActiveBeamDropoff || rose.representativeBeamWeapon == null || rose.ship == null) {
            return 1.0f;
        }
        float bShare = ShipFirepowerRose.sampleArrayAtRelAngle(rose.beamShare, normalizeAngle360(relAngleDeg));
        if (bShare <= 0.02f) {
            return 1.0f;
        }
        float liveBeamMult = CombatPhysicsProfile.evaluateBeamDamageMultiplier(rose.ship, rose.representativeBeamWeapon, dist);
        float refMult = Math.max(0.25f, rose.beamBakedMidMult);
        return clampVal((1.0f - bShare) + bShare * (liveBeamMult / refMult), 0.15f, 1.50f);
    }

    /**
     * Spec 01 C2-INV-37: Returns direct-fire bearing reach on {@code relAngleDeg} from {@code rose.shortRange} /
     * {@code rose.sustainedRange}, bounded by {@code rose.directFireRange} when tracked so single max-range missiles
     * (Pilum/Salamander) or carrier fighter wings ({@code rose.generalRange}) never inflate bearing reach.
     */
    public static float sampleDirectFireBearingReach(ShipFirepowerRose rose, float relAngleDeg) {
        if (rose == null) return 0f;
        float normRel = normalizeAngle360(relAngleDeg);
        float shortR = ShipFirepowerRose.sampleRangeArrayAtRelAngle(rose.shortRange, normRel);
        float sustR = ShipFirepowerRose.sampleRangeArrayAtRelAngle(rose.sustainedRange, normRel);
        float baseR;
        if (shortR > 50f && sustR > 50f) {
            baseR = Math.max(shortR, sustR);
        } else if (shortR > 50f) {
            baseR = shortR;
        } else if (sustR > 50f) {
            baseR = sustR;
        } else {
            baseR = 0f;
        }
        if (rose.directFireRangeTracked) {
            if (rose.maxDirectFireRange <= 50f) {
                return 0f;
            }
            float dirR = ShipFirepowerRose.sampleRangeArrayAtRelAngle(rose.directFireRange, normRel);
            if (dirR <= 50f) {
                return 0f;
            }
            return (baseR > 50f) ? Math.min(baseR, dirR) : dirR;
        }
        return baseR;
    }

    /**
     * Spec 01 C2-INV-37: Returns distance-gated threat DPS on {@code relAngleDeg} at range {@code dist}.
     * Weapons whose tier reach ({@code shortRange}, {@code sustainedRange}, {@code alphaRange}) cannot reach
     * {@code dist} contribute {@code 0} (with smooth Hermite edge rolloff near the tier boundary and live-distance
     * beam dropoff when active — never scoring close-range {@code shortDot} at 3,000-7,500u).
     */
    public static float sampleBearingThreatDpsAtDistance(ShipFirepowerRose rose, float relAngleDeg, float dist) {
        if (rose == null) return 0f;
        if (rose.liveReadinessMult <= 0.05f) return 0f;
        float normRel = normalizeAngle360(relAngleDeg);
        float shortReach = ShipFirepowerRose.sampleRangeArrayAtRelAngle(rose.shortRange, normRel);
        float sustReach = ShipFirepowerRose.sampleRangeArrayAtRelAngle(rose.sustainedRange, normRel);
        float alphaReach = ShipFirepowerRose.sampleRangeArrayAtRelAngle(rose.alphaRange, normRel);
        if (shortReach <= 50f && sustReach <= 50f && alphaReach <= 50f) {
            if (!rose.initialized) {
                float genReach = ShipFirepowerRose.sampleRangeArrayAtRelAngle(rose.generalRange, normRel);
                shortReach = genReach;
                sustReach = genReach;
                alphaReach = genReach;
            } else {
                return 0f;
            }
        } else {
            if (shortReach <= 50f) shortReach = sustReach;
            if (sustReach <= 50f) sustReach = shortReach;
            if (alphaReach <= 50f) alphaReach = (shortReach > 50f) ? shortReach : sustReach;
        }
        float shortF = (shortReach > 50f) ? evalHermiteHorizonFactor(dist, shortReach) : 0f;
        float sustF = (sustReach > 50f) ? evalHermiteHorizonFactor(dist, sustReach) : 0f;
        float alphaF = (alphaReach > 50f) ? evalHermiteHorizonFactor(dist, alphaReach) : 0f;
        if (shortF <= 0f && sustF <= 0f && alphaF <= 0f) return 0f;

        float readinessScale = (rose.liveReadinessMult < 0.55f)
                ? clampVal(rose.liveReadinessMult / 0.55f, 0f, 1f)
                : 1.0f;
        float beamScale = resolveRoseLiveBeamScale(rose, normRel, dist);
        float sh = ShipFirepowerRose.sampleArrayAtRelAngle(rose.shortDot, normRel) * shortF;
        float su = ShipFirepowerRose.sampleArrayAtRelAngle(rose.sustainedDot, normRel) * sustF;
        float al = ShipFirepowerRose.sampleArrayAtRelAngle(rose.alpha, normRel) * alphaF;
        return (0.50f * sh + 0.50f * su + 0.12f * al) * readinessScale * beamScale;
    }

    /**
     * Spec 01 C2-INV-37: Single source of truth for direct-fire effective gun/short-range reach on {@code ship}
     * (excludes empty non-reloading missiles, long-range Pilum/Salamander LRMs, and carrier fighter wings).
     */
    public static float resolveShipDirectFireReach(ShipAPI ship, DivisionState div) {
        if (ship == null) return 0f;
        float wScale = CombatPhysicsProfile.getWeaponRangeScale(null);
        float liveDirectGunMax = 0f;
        float liveHybridGunMax = 0f;
        float liveShortMissileMax = 0f;
        float livePdGunMax = 0f;
        boolean hasAnyWeaponEntry = false;
        List<WeaponAPI> weapons = ship.getAllWeapons();
        if (weapons != null && !weapons.isEmpty()) {
            hasAnyWeaponEntry = true;
            float lrmCutoff = 1650f * wScale;
            for (int i = 0, n = weapons.size(); i < n; i++) {
                WeaponAPI w = weapons.get(i);
                if (!isUsableCombatWeapon(w) || w.isPermanentlyDisabled()) continue;
                if (w.usesAmmo() && w.getAmmo() <= 0 && w.getAmmoPerSecond() <= 0f) continue;
                float r = PermanentDivisionManager.applyShipWeaponRangeThreshold(
                        ship.getMutableStats(), ship.getVariant(), w.getType(), w.getRange());
                if (r <= 50f) continue;
                if (w.isBeam() && CombatPhysicsProfile.isBeamDropoffActive(ship)) {
                    r = CombatPhysicsProfile.resolveEffectiveTacticalBeamRange(ship, w);
                }
                if (w.getType() == WeaponType.MISSILE) {
                    if (r <= lrmCutoff && r > liveShortMissileMax) {
                        liveShortMissileMax = r;
                    }
                    continue;
                }
                FireClassification fc = classifyWeaponFire(w);
                if (fc == FireClassification.GENERAL) {
                    if (r > liveDirectGunMax) liveDirectGunMax = r;
                } else if (fc == FireClassification.HYBRID) {
                    if (r > liveHybridGunMax) liveHybridGunMax = r;
                } else {
                    if (r > livePdGunMax) livePdGunMax = r;
                }
            }
        }

        ShipCapabilityProfile p = null;
        if (div != null && div.profiles != null) {
            for (int i = 0, n = div.profiles.size(); i < n; i++) {
                ShipCapabilityProfile cand = div.profiles.get(i);
                if (cand != null && cand.ship == ship) {
                    p = cand;
                    break;
                }
            }
        }
        if (liveDirectGunMax > 100f) {
            if (p != null && p.mainBatteryGunRange > 100f) {
                return Math.min(liveDirectGunMax, p.mainBatteryGunRange);
            }
            ShipFirepowerRose rose = getShipRose(ship);
            if (rose != null && rose.initialized) {
                float bestRoseDirect = 0f;
                for (int s = 0; s < NUM_SECTORS; s++) {
                    float sr = sampleDirectFireBearingReach(rose, s * SECTOR_DEG);
                    if (sr > bestRoseDirect) bestRoseDirect = sr;
                }
                if (bestRoseDirect > 100f) {
                    return Math.min(liveDirectGunMax, bestRoseDirect);
                }
            }
            return liveDirectGunMax;
        }
        if (liveHybridGunMax > 100f) return liveHybridGunMax;
        if (liveShortMissileMax > 100f) return liveShortMissileMax;
        if (livePdGunMax > 100f) return livePdGunMax;
        if (hasAnyWeaponEntry) {
            return 0f;
        }
        if (ship.getNumFighterBays() > 0) {
            return 0f;
        }
        if (p != null && p.mainBatteryGunRange > 100f) return p.mainBatteryGunRange;
        if (div != null && div.avgEngageRange > 100f && div.avgEngageRange <= 1650f * wScale) {
            return div.avgEngageRange;
        }
        return 650f * wScale;
    }

    /**
     * Spec 01 C2-INV-37: Inspects cached {@link ShipFirepowerRose} for {@code ship} and returns:
     * {@code -1} if port/left sectors {@code [45..135 deg]} strongly dominate both starboard and bow;
     * {@code +1} if starboard/right sectors {@code [225..315 deg]} strongly dominate both port and bow;
     * {@code 0} if bow-focused, symmetric dual-broadside, fighter, or uninitialized/null.
     */
    public static int computePreferredBroadsideSide(ShipAPI ship) {
        if (ship == null || ship.isFighter()) return 0;
        ShipFirepowerRose rose = getShipRose(ship);
        if (rose == null || !rose.initialized) return 0;

        // Sector convention: 0 = bow (0 deg), 6 = port (+90 deg), 12 = stern (180 deg), 18 = starboard (270 deg)
        float bowPeak = 0f, bowSum = 0f;
        for (int i = 0; i < STRIKE_BOW_SECTORS.length; i++) {
            int s = STRIKE_BOW_SECTORS[i];
            float v = rose.shortDot[s] + rose.sustainedDot[s] * 0.65f + rose.alpha[s] * 0.20f;
            if (v > bowPeak) bowPeak = v;
            bowSum += v;
        }
        float portPeak = 0f, portSum = 0f;
        for (int s = 3; s <= 9; s++) { // 45..135 deg (port/left)
            float v = rose.shortDot[s] + rose.sustainedDot[s] * 0.65f + rose.alpha[s] * 0.20f;
            if (v > portPeak) portPeak = v;
            portSum += v;
        }
        float stbdPeak = 0f, stbdSum = 0f;
        for (int s = 15; s <= 21; s++) { // 225..315 deg (starboard/right)
            float v = rose.shortDot[s] + rose.sustainedDot[s] * 0.65f + rose.alpha[s] * 0.20f;
            if (v > stbdPeak) stbdPeak = v;
            stbdSum += v;
        }
        float bowScore = 0.60f * bowPeak + 0.40f * (bowSum / 5f);
        float portScore = 0.60f * portPeak + 0.40f * (portSum / 7f);
        float stbdScore = 0.60f * stbdPeak + 0.40f * (stbdSum / 7f);
        if (portScore > 40f && portScore >= bowScore * 1.18f && portScore >= stbdScore * 1.22f) {
            return -1;
        }
        if (stbdScore > 40f && stbdScore >= bowScore * 1.18f && stbdScore >= portScore * 1.22f) {
            return +1;
        }
        return 0;
    }

    /** Live wing readiness fraction [0..1] based on alive airborne + ready bay craft and replacement rate. */
    private static float computeSingleWingLiveFraction(
            com.fs.starfarer.api.combat.FighterWingAPI wing,
            boolean maxCapacityOnly) {
        if (wing == null) return 0f;
        if (maxCapacityOnly) return 1.0f;
        com.fs.starfarer.api.loading.FighterWingSpecAPI spec = wing.getSpec();
        int maxFighters = (spec != null && spec.getNumFighters() > 0) ? spec.getNumFighters() : 1;
        List<ShipAPI> members = wing.getWingMembers();
        com.fs.starfarer.api.combat.FighterLaunchBayAPI bay = wing.getSource();
        if (members == null && bay == null) {
            return 1.0f;
        }
        int aliveAirborne = 0;
        if (members != null) {
            for (int i = 0, n = members.size(); i < n; i++) {
                ShipAPI fm = members.get(i);
                if (fm != null && fm.isAlive() && !fm.isHulk() && !fm.isExpired()) {
                    aliveAirborne++;
                }
            }
        }
        int fastRepl = (bay != null) ? Math.max(0, bay.getFastReplacements()) : 0;
        float currRate = (bay != null && bay.getCurrRate() > 0f) ? clampVal(bay.getCurrRate(), 0.25f, 1.0f) : 1.0f;
        int effAlive = Math.min(maxFighters, aliveAirborne + fastRepl);
        if (effAlive <= 0) {
            if (wing.isDestroyed()) return 0f;
            if (bay != null && bay.getNumLost() == 0) return 1.0f;
            return (bay != null) ? (0.08f * currRate) : 0f;
        }
        return clampVal(((float) effAlive / (float) maxFighters) * (0.72f + 0.28f * currRate), 0f, 1.0f);
    }

    /** Effective live fighter bay count scaled by live squadron strength (never full spec count when depleted). */
    private static float computeEffectiveLiveBayCount(ShipAPI ship, boolean maxCapacityOnly) {
        if (ship == null) return 0f;
        int bays = Math.max(0, ship.getNumFighterBays());
        if (bays <= 0) return 0f;
        if (maxCapacityOnly) return (float) bays;
        List<com.fs.starfarer.api.combat.FighterWingAPI> wings = ship.getAllWings();
        if (wings == null || wings.isEmpty()) {
            return (float) bays;
        }
        float liveSum = 0f;
        for (int i = 0, n = wings.size(); i < n; i++) {
            com.fs.starfarer.api.combat.FighterWingAPI wing = wings.get(i);
            if (wing == null) continue;
            liveSum += computeSingleWingLiveFraction(wing, false);
        }
        return Math.min((float) bays, liveSum);
    }

    /**
     * Evaluates an enemy ship's bearing-resolved, range-band-stratified TSFC threat DPS able to physically bear on
     * and reach candidate point {@code (targetX, targetY)}. Short-range weapons do not leak out to long-range LRM
     * mounts, stern/blind arcs evaluate accurately via {@link ShipFirepowerRose}, and rose-less unit-test mocks
     * fall back to {@link #computeEffectiveShipCombatPower(ShipAPI)} attenuated by real weapon reach.
     */
    public static float sampleBearingThreatDpsAtPoint(
            ShipAPI enemyShip,
            ShipFirepowerRose rose,
            float targetX,
            float targetY) {
        if (enemyShip == null || !enemyShip.isAlive() || enemyShip.isHulk() || enemyShip.isExpired()) return 0f;
        if (enemyShip.getFluxTracker() != null && enemyShip.getFluxTracker().isOverloadedOrVenting()) return 0f;
        Vector2f eLoc = enemyShip.getLocation();
        if (eLoc == null) return 0f;
        float dx = targetX - eLoc.x;
        float dy = targetY - eLoc.y;
        float dist = (float) Math.sqrt(dx * dx + dy * dy);
        float eFlux = enemyShip.getFluxLevel();
        float fluxMult = (eFlux >= 0.78f) ? Math.max(0.28f, 1.0f - (eFlux - 0.78f) * 3.1f) : 1.0f;

        if (rose != null && rose.maxGeneralRange > 50f) {
            if (dist > rose.maxGeneralRange + Math.max(120f, rose.maxGeneralRange * 0.18f)) return 0f;
            float worldAng = (dist > 1f)
                    ? normalizeAngle360(CombatPhysicsProfile.fastAtan2Deg(dy, dx))
                    : rose.smoothedFacingDeg;
            float relAng = normalizeAngle360(worldAng - rose.smoothedFacingDeg);
            return sampleBearingThreatDpsAtDistance(rose, relAng, dist) * fluxMult;
        }

        float maxReach = 0f;
        List<WeaponAPI> weapons = enemyShip.getAllWeapons();
        if (weapons != null) {
            for (int i = 0, n = weapons.size(); i < n; i++) {
                WeaponAPI w = weapons.get(i);
                if (w == null || w.isDisabled() || w.isPermanentlyDisabled()) continue;
                if (w.usesAmmo() && w.getAmmo() <= 0 && w.getAmmoPerSecond() <= 0f) continue;
                if (w.hasAIHint(WeaponAPI.AIHints.PD_ONLY)) continue;
                if (w.getRange() > maxReach) maxReach = w.getRange();
            }
        }
        if (maxReach <= 50f) maxReach = 1100f * CombatPhysicsProfile.getWeaponRangeScale(null);
        float rf = evalHermiteHorizonFactor(dist, maxReach);
        if (rf <= 0f) return 0f;
        return computeEffectiveShipCombatPower(enemyShip) * 8.0f * rf * fluxMult;
    }

    /**
     * Samples bearing-resolved anti-light-hull Hybrid/Flak firepower of {@code enemyShip} directed at {@code targetLoc}.
     */
    public static float sampleBearingFlakDpsToward(ShipAPI enemyShip, Vector2f targetLoc) {
        if (enemyShip == null || targetLoc == null || !enemyShip.isAlive() || enemyShip.isHulk()) return 0f;
        ShipFirepowerRose eRose = getShipRose(enemyShip);
        if (eRose == null) return 0f;
        Vector2f eLoc = enemyShip.getLocation();
        if (eLoc == null) return 0f;
        float dx = targetLoc.x - eLoc.x;
        float dy = targetLoc.y - eLoc.y;
        float dist = (float) Math.sqrt(dx * dx + dy * dy);
        float worldAng = (dist > 1f)
                ? normalizeAngle360(CombatPhysicsProfile.fastAtan2Deg(dy, dx))
                : eRose.smoothedFacingDeg;
        float relAng = normalizeAngle360(worldAng - eRose.smoothedFacingDeg);
        float hyb = ShipFirepowerRose.sampleArrayAtRelAngle(eRose.hybridScore, relAng);
        float pd = ShipFirepowerRose.sampleArrayAtRelAngle(eRose.pdScore, relAng);
        return hyb + 0.30f * pd;
    }

    /**
     * Samples bearing-resolved Hybrid/Flak weapon reach of {@code enemyShip} directed at {@code targetLoc}.
     */
    public static float sampleBearingFlakReachToward(ShipAPI enemyShip, Vector2f targetLoc) {
        if (enemyShip == null) return 0f;
        ShipFirepowerRose eRose = getShipRose(enemyShip);
        if (eRose == null) return 0f;
        if (targetLoc == null || enemyShip.getLocation() == null) {
            return Math.max(eRose.maxHybridRange, eRose.maxPdRange);
        }
        float dx = targetLoc.x - enemyShip.getLocation().x;
        float dy = targetLoc.y - enemyShip.getLocation().y;
        float dist = (float) Math.sqrt(dx * dx + dy * dy);
        float worldAng = (dist > 1f)
                ? normalizeAngle360(CombatPhysicsProfile.fastAtan2Deg(dy, dx))
                : eRose.smoothedFacingDeg;
        float relAng = normalizeAngle360(worldAng - eRose.smoothedFacingDeg);
        float hybR = ShipFirepowerRose.sampleRangeArrayAtRelAngle(eRose.hybridRange, relAng);
        float pdR = ShipFirepowerRose.sampleRangeArrayAtRelAngle(eRose.pdRange, relAng);
        float best = Math.max(hybR, pdR);
        return best > 50f ? best : Math.max(eRose.maxHybridRange, eRose.maxPdRange);
    }

    /**
     * Resolves a ship's own primary direct-combat engagement reach from its {@link ShipFirepowerRose} sustained
     * envelope (falling back to {@code div.avgEngageRange}), without O(W) weapon iteration at 60 Hz.
     */
    public static float resolveShipOwnCombatReach(ShipAPI ship, DivisionState div) {
        if (ship != null) {
            ShipFirepowerRose ownRose = getShipRose(ship);
            if (ownRose != null) {
                float bestSust = 0f;
                for (int i = 0; i < NUM_SECTORS; i++) {
                    if (ownRose.sustainedRange[i] > bestSust) {
                        bestSust = ownRose.sustainedRange[i];
                    }
                }
                if (bestSust > 180f) return bestSust;
                if (ownRose.maxGeneralRange > 180f) return ownRose.maxGeneralRange;
            }
        }
        if (div != null && div.avgEngageRange > 180f) return div.avgEngageRange;
        return 600f * CombatPhysicsProfile.getWeaponRangeScale(null);
    }

    private static int populateHullOcclusionDisks(float[] outCx, float[] outCy, float[] outRad, int[] outSide) {
        int count = 0;
        BattleGroupState[] groups = new BattleGroupState[]{
                activePlayerGroupRef, activeAlliedGroupRef, activeEnemyGroupRef
        };
        for (int g = 0; g < groups.length; g++) {
            BattleGroupState grp = groups[g];
            if (grp == null || grp.divisions == null) continue;
            List<DivisionState> divs = grp.divisions;
            for (int i = 0, n = divs.size(); i < n && count < MAX_HULL_OCCLUSION_DISKS; i++) {
                DivisionState d = divs.get(i);
                if (d == null || !d.isCombatEffective() || d.isUnableDivision) continue;
                int coreShips = Math.max(1, d.coreMemberCount > 0 ? d.coreMemberCount : d.members.size());
                if (coreShips <= 1 && d.getLiveTsfPower() < 14f) continue;
                outCx[count] = d.centroid.x;
                outCy[count] = d.centroid.y;
                outRad[count] = clampVal(d.spreadRadius * 0.46f + 65f, 85f, 320f);
                outSide[count] = d.side;
                count++;
            }
        }
        return count;
    }

    static float computeFullGridArmorIntegrityUncached(ShipAPI ship) {
        if (ship == null) return 1.0f;
        float hullLevel = clampVal(ship.getHullLevel(), 0f, 1f);
        com.fs.starfarer.api.combat.ArmorGridAPI grid = ship.getArmorGrid();
        if (grid != null && grid.getGrid() != null && grid.getMaxArmorInCell() > 0f) {
            float[][] cells = grid.getGrid();
            float maxCell = grid.getMaxArmorInCell();
            float sum = 0f;
            int count = 0;
            for (int x = 0; x < cells.length; x++) {
                float[] col = cells[x];
                if (col == null) continue;
                for (int y = 0; y < col.length; y++) {
                    sum += clampVal(col[y] / maxCell, 0f, 1f);
                    count++;
                }
            }
            return count > 0 ? clampVal(sum / count, 0f, 1.0f) : Math.max(0.15f, hullLevel);
        }
        return Math.max(0.15f, hullLevel);
    }

    static float resolveShipTurnAgility(ShipAPI s) {
        if (s == null) return 0.55f;
        HullSize hs = s.getHullSize() != null ? s.getHullSize() : HullSize.DESTROYER;
        float defaultTurnRate;
        float hullLateralInertia;
        switch (hs) {
            case CAPITAL_SHIP:
                defaultTurnRate = 12f;
                hullLateralInertia = 0.24f;
                break;
            case CRUISER:
                defaultTurnRate = 22f;
                hullLateralInertia = 0.46f;
                break;
            case DESTROYER:
                defaultTurnRate = 38f;
                hullLateralInertia = 0.72f;
                break;
            case FRIGATE:
            case FIGHTER:
            default:
                defaultTurnRate = 65f;
                hullLateralInertia = 1.00f;
                break;
        }
        float turnRate = s.getMaxTurnRate();
        if (turnRate <= 1f) {
            turnRate = defaultTurnRate;
        }
        float turnComponent = clampVal(turnRate / 55f, 0.18f, 1.0f);
        float agil = clampVal(0.65f * turnComponent + 0.35f * hullLateralInertia, 0.18f, 1.0f);
        ShipSystemCoordinator.ShipSkillProfile profile = ShipSystemCoordinator.getSkillProfile(s);
        com.fs.starfarer.api.combat.ShipSystemAPI sys = s.getSystem();
        if (sys != null && !sys.isOutOfAmmo() && profile != null) {
            ShipSystemCoordinator.ShipSkillCategory cat = profile.category;
            if (cat == ShipSystemCoordinator.ShipSkillCategory.OMNI_AGILITY_JETS
                    || cat == ShipSystemCoordinator.ShipSkillCategory.BLINK_DISPLACER) {
                agil = Math.min(1.0f, agil + 0.24f);
            }
        }
        if (isPhaseShip(s)) {
            agil = Math.max(agil, 0.85f);
        }
        return agil;
    }

    static float resolveShipMobilityBurstRatio(ShipAPI s) {
        if (s == null) return 0f;
        float burst = 0f;
        FluxTrackerAPI ft = s.getFluxTracker();
        if (ft != null && ft.isEngineBoostActive()) {
            burst += 0.06f;
        }
        com.fs.starfarer.api.combat.ShipSystemAPI sys = s.getSystem();
        ShipSystemCoordinator.ShipSkillProfile profile = ShipSystemCoordinator.getSkillProfile(s);
        if (sys != null && !sys.isOutOfAmmo() && profile != null) {
            float readyScale = sys.isActive() ? 1.0f : (sys.getCooldownRemaining() <= 1.5f ? 0.82f : 0.35f);
            ShipSystemCoordinator.ShipSkillCategory cat = profile.category;
            if (cat == ShipSystemCoordinator.ShipSkillCategory.LINEAR_RAM_DRIVE
                    || cat == ShipSystemCoordinator.ShipSkillCategory.LINEAR_THRUST_DRIVE) {
                burst += 0.18f * readyScale;
            } else if (cat == ShipSystemCoordinator.ShipSkillCategory.OMNI_AGILITY_JETS
                    || cat == ShipSystemCoordinator.ShipSkillCategory.BLINK_DISPLACER) {
                burst += 0.14f * readyScale;
            }
        }
        if (ShipCapabilityProfile.hasTruePhaseCloak(s) && s.getFluxLevel() < 0.72f) {
            burst += 0.12f * clampVal(1.0f - s.getFluxLevel(), 0.20f, 1.0f);
        }
        return clampVal(burst, 0f, 0.26f);
    }

    /**
     * Spec 01 C2-INV-37: Computes effective operational Time speed for {@code s} by folding real acceleration /
     * deceleration kinematics and {@link ShipSystemCoordinator} mobility ship-system profiles (Burn Drive,
     * Plasma Burn, Phase Skimmer, Temporal Shell, Omni Jets, Phase Cloak) into {@code rawMaxSpd}.
     * Plain headless mocks with no accel/decel or system return exact {@code rawMaxSpd}.
     */
    private static float computeEffectiveTimeSpeed(ShipAPI s, float rawMaxSpd) {
        if (s == null) return rawMaxSpd;
        // 1. Real acceleration/deceleration ramp efficiency over tactical maneuver horizons
        float rawAccel = s.getAcceleration();
        float rawDecel = s.getDeceleration();
        float accelFactor = 1.0f;
        if (rawAccel > 1f || rawDecel > 1f) {
            float accel = (rawAccel > 1f) ? rawAccel : (rawMaxSpd * 0.65f);
            float decel = (rawDecel > 1f) ? rawDecel : accel;
            float tRamp = 0.5f * (rawMaxSpd / Math.max(8f, accel) + rawMaxSpd / Math.max(8f, decel));
            accelFactor = clampVal(1.0f - (tRamp - 1.5f) * 0.045f, 0.78f, 1.08f);
        }

        // 2. Duty-cycle mobility boost from ShipSystemCoordinator profiles & Phase Cloak / timeflow
        float systemBonus = 0f;
        boolean temporalCounted = false;
        com.fs.starfarer.api.combat.ShipSystemAPI sys = s.getSystem();
        ShipSystemCoordinator.ShipSkillProfile profile = ShipSystemCoordinator.getSkillProfile(s);
        if (sys != null && !sys.isOutOfAmmo() && profile != null
                && profile.category != ShipSystemCoordinator.ShipSkillCategory.NONE) {
            float readyScale = sys.isActive() ? 1.0f : (sys.getCooldownRemaining() <= 2.5f ? 0.92f : 0.75f);
            float activeDur = Math.max(0.5f, profile.activeDuration > 0f ? profile.activeDuration : Math.max(0.5f, sys.getChargeActiveDur()));
            float cd = Math.max(1.5f, sys.getCooldown() > 0f ? sys.getCooldown() : 8.0f);
            float cycleDur = Math.max(3.5f, profile.chargeUpDuration + activeDur + profile.chargeDownDuration + cd);
            float duty = clampVal(activeDur / cycleDur, 0.12f, 0.55f);
            ShipSystemCoordinator.ShipSkillCategory cat = profile.category;

            if (cat == ShipSystemCoordinator.ShipSkillCategory.LINEAR_RAM_DRIVE
                    || cat == ShipSystemCoordinator.ShipSkillCategory.LINEAR_THRUST_DRIVE) {
                float spdInc = profile.estimatedSpeedBonus > 10f
                        ? profile.estimatedSpeedBonus
                        : (profile.estimatedBurstDistance > 40f
                                ? (profile.estimatedBurstDistance / Math.max(1.2f, activeDur))
                                : (rawMaxSpd * 0.85f));
                systemBonus += Math.min(rawMaxSpd * 0.95f + 50f, spdInc * duty * 0.62f * readyScale);
            } else if (cat == ShipSystemCoordinator.ShipSkillCategory.BLINK_DISPLACER) {
                float burstDist = profile.estimatedBurstDistance > 40f ? profile.estimatedBurstDistance : 450f;
                float blinkSpd = burstDist / Math.max(3.5f, cd + activeDur + 1.0f);
                systemBonus += Math.min(rawMaxSpd * 0.75f + 40f, blinkSpd * 0.72f * readyScale);
            } else if (cat == ShipSystemCoordinator.ShipSkillCategory.OMNI_AGILITY_JETS) {
                String sid = profile.systemIdLower != null ? profile.systemIdLower : "";
                if (sid.contains("temporalshell") || sid.contains("timeflow")) {
                    temporalCounted = true;
                    // Temporal Shell ~3x ship timeflow during active window -> strong effective operational speed
                    systemBonus += rawMaxSpd * clampVal(duty * 1.45f, 0.22f, 0.58f) * readyScale;
                } else {
                    float spdInc = profile.estimatedSpeedBonus > 5f ? profile.estimatedSpeedBonus : (rawMaxSpd * 0.35f);
                    systemBonus += Math.min(rawMaxSpd * 0.45f, spdInc * duty * 0.68f * readyScale);
                }
            }
        }

        if (ShipCapabilityProfile.hasTruePhaseCloak(s)) {
            float phaseFluxFactor = clampVal(1.0f - s.getFluxLevel() * 0.90f, 0.15f, 1.0f);
            systemBonus += rawMaxSpd * 0.32f * phaseFluxFactor;
        } else if (!temporalCounted
                && s.getMutableStats() != null
                && s.getMutableStats().getTimeMult() != null) {
            float tMult = s.getMutableStats().getTimeMult().getModifiedValue();
            if (tMult > 1.08f) {
                systemBonus += rawMaxSpd * clampVal((tMult - 1.0f) * 0.35f, 0f, 0.50f);
            }
        }

        return clampVal(rawMaxSpd * accelFactor + systemBonus, 18f, rawMaxSpd * 1.85f + 65f);
    }

    public static void resetForNewBattle() {
        CombatPhysicsProfile.resetForNewBattle();
        TsfcWarroomRenderer.resetForNewBattle();
        VoidstrikeCoordinator.resetForNewBattle();
        DivisionOtcCommandManager.resetAlphaCoreAndFlagshipStateForNewBattle();
        enemyShipLastSeenTimeById.clear();
        smoothedEnemyVisualCentroidByDivId.clear();
        activePlayerGroupRef = null;
        activeAlliedGroupRef = null;
        activeEnemyGroupRef = null;
        activeSide1OpposingViewRef = null;
        activeSide0OpposingViewRef = null;
        rosesByShipId.clear();
        stationBastionsByShipId.clear();
        independentShipUnitsByShipId.clear();
        cachedStationBastionsByGroup.clear();
        cachedIndependentUnitsByGroup.clear();
        cachedTsfcUnitsByGroup.clear();
        lastStationBastionSyncEngine = null;
        lastIndependentUnitSyncEngine = null;
        lastTimeSpaceConvEngine = null;
        lastRoseUpdateEngine = null;
        lastTimeSpaceConvUpdateTime = -100f;
        lastRoseUpdateTime = -100f;
        lastDivisionWatermarkDecayTime = -100f;
        lastTimeSpaceConvDivCountSig = -1;
        battleMaxShipSustainedPeak = 220f;
        battleMaxShipShortDotPeak = 300f;
        battleMaxShipAlphaPeak = 480f;
        battleMaxShipCombinedPower = 300f;
        battleMaxDivisionSpaceDominance = 30f;
        battleMaxDivisionFreeTimeRadius = 1200f;
        battleMaxDivisionConvergenceScore = 25f;
        battleActiveFirepowerUnitCount = 1;
        battleActiveDivisionCount = 1;
        weaponFireClassCache.clear();
        weaponMaxDirectRangeCache.clear();
        shipStaticWeaponProfileCache.clear();
        shipStaticLiveMaxFpCache.clear();
        lastFirepowerEmaTimeByDiv.clear();
        lastBaseSpeedEmaTimeByDiv.clear();
        lastCrossGroupEmaTimeByDiv.clear();
        lastConvergenceFocalEmaTimeByDiv.clear();
        lastDirTimeEmaTimeByDiv.clear();
        lastDirSpaceEmaTimeByDiv.clear();
    }

    public static float getBattleMaxShipSustainedPeak() {
        return battleMaxShipSustainedPeak;
    }

    public static float getBattleMaxShipShortDotPeak() {
        return battleMaxShipShortDotPeak;
    }

    public static float getBattleMaxShipAlphaPeak() {
        return battleMaxShipAlphaPeak;
    }

    public static float getBattleMaxShipCombinedPower() {
        return battleMaxShipCombinedPower;
    }

    public static float getBattleMaxDivisionSpaceDominance() {
        return battleMaxDivisionSpaceDominance;
    }

    public static float getBattleMaxDivisionFreeTimeRadius() {
        return battleMaxDivisionFreeTimeRadius;
    }

    /**
     * Computes the sliding opacity multiplier for a single ship's Firepower Rose relative to the
     * highest firepower values seen in the battle so far, attenuated by total active firepower units
     * on the battlefield so large fleet engagements remain legible at a glance.
     */
    public static float computeShipSlidingOpacityScale(
            ShipFirepowerRose rose,
            float interpPeakSust,
            float interpPeakShort,
            float interpPeakAlpha) {
        if (rose == null) return 0.72f;
        float combined = interpPeakSust * 0.45f + interpPeakShort * 0.35f + (interpPeakAlpha * 0.35f) * 0.20f;
        float relToBattleMax = clampVal(combined / Math.max(220f, battleMaxShipCombinedPower), 0.0f, 1.0f);
        float sqRel = (float) Math.sqrt(relToBattleMax);
        float slidingWeight = 0.48f + 0.52f * (sqRel * (0.40f + 0.60f * (float) Math.sqrt(sqRel)));
        float crowdAtten = clampVal(
                1.0f / (float) Math.sqrt(Math.max(1.0f, battleActiveFirepowerUnitCount / 16.0f)),
                0.78f,
                1.0f);
        return slidingWeight * crowdAtten;
    }

    public static float computeShipSlidingOpacityScale(ShipFirepowerRose rose) {
        if (rose == null) return 0.65f;
        return computeShipSlidingOpacityScale(
                rose, rose.peakSectorSustained, rose.peakSectorShortDot, rose.peakSectorAlpha);
    }

    /**
     * Computes the sliding opacity multiplier for a division's Space (Zone of Control) overlay
     * relative to the highest division Space dominance weight seen in the battle.
     */
    public static float computeDivisionSpaceSlidingOpacityScale(DivisionState div, float interpDomWeight) {
        if (div == null) return 0.58f;
        float rel = clampVal(interpDomWeight / Math.max(20f, battleMaxDivisionSpaceDominance), 0.0f, 1.0f);
        float slidingWeight = 0.42f + 0.58f * (float) Math.sqrt(rel);
        float crowdAtten = clampVal(
                1.0f / (float) Math.sqrt(Math.max(1.0f, battleActiveDivisionCount / 6.0f)),
                0.68f,
                1.0f);
        return slidingWeight * crowdAtten;
    }

    /**
     * Computes the sliding opacity multiplier for a division's Time & Convergence overlays
     * relative to the highest division mobility reach and dominance seen in the battle.
     */
    public static float computeDivisionTimeSlidingOpacityScale(DivisionState div, float interpFreeTimeRad) {
        if (div == null) return 0.62f;
        float rel = clampVal(interpFreeTimeRad / Math.max(600f, battleMaxDivisionFreeTimeRadius), 0.0f, 1.0f);
        float slidingWeight = 0.46f + 0.54f * (float) Math.sqrt(rel);
        float crowdAtten = clampVal(
                1.0f / (float) Math.sqrt(Math.max(1.0f, battleActiveDivisionCount / 6.0f)),
                0.68f,
                1.0f);
        return slidingWeight * crowdAtten;
    }

    public static void setActiveBattleGroups(
            BattleGroupState playerGroup,
            BattleGroupState alliedAiGroup,
            BattleGroupState enemyGroup) {
        activePlayerGroupRef = playerGroup;
        activeAlliedGroupRef = alliedAiGroup;
        activeEnemyGroupRef = enemyGroup;
    }

    public static void setActiveOpposingViews(
            BattleGroupState side1OpposingView,
            BattleGroupState side0OpposingView) {
        activeSide1OpposingViewRef = side1OpposingView;
        activeSide0OpposingViewRef = side0OpposingView;
    }

    public static BattleGroupState resolveOpposingGroupForSide0(BattleGroupState fallbackEnemyGroup) {
        if (activeSide1OpposingViewRef != null && !activeSide1OpposingViewRef.divisions.isEmpty()) {
            return activeSide1OpposingViewRef;
        }
        return fallbackEnemyGroup != null ? fallbackEnemyGroup : activeEnemyGroupRef;
    }

    public static BattleGroupState resolveOpposingGroupForSide1(
            BattleGroupState fallbackPlayerGroup,
            BattleGroupState fallbackAlliedGroup) {
        if (activeSide0OpposingViewRef != null && !activeSide0OpposingViewRef.divisions.isEmpty()) {
            return activeSide0OpposingViewRef;
        }
        if (fallbackPlayerGroup != null && !fallbackPlayerGroup.divisions.isEmpty()) {
            return fallbackPlayerGroup;
        }
        return fallbackAlliedGroup != null ? fallbackAlliedGroup : fallbackPlayerGroup;
    }

    private static BattleGroupState resolveActiveGroupContainingDivision(DivisionState div) {
        if (div == null) return null;
        if (activePlayerGroupRef != null && activePlayerGroupRef.divisions.contains(div)) {
            return activePlayerGroupRef;
        }
        if (activeAlliedGroupRef != null && activeAlliedGroupRef.divisions.contains(div)) {
            return activeAlliedGroupRef;
        }
        if (activeEnemyGroupRef != null && activeEnemyGroupRef.divisions.contains(div)) {
            return activeEnemyGroupRef;
        }
        if (div.side == 0) {
            if (div.isAlliedDivision && activeAlliedGroupRef != null) {
                return activeAlliedGroupRef;
            }
            return activePlayerGroupRef != null ? activePlayerGroupRef : activeAlliedGroupRef;
        }
        return activeEnemyGroupRef;
    }

    private static BattleGroupState resolvePreferredOpposingGroupForSide(int side) {
        return (side == 0)
                ? resolveOpposingGroupForSide0(activeEnemyGroupRef)
                : resolveOpposingGroupForSide1(activePlayerGroupRef, activeAlliedGroupRef);
    }

    /**
     * Scales a canonical 0.50s (2 Hz) division EMA smoothing weight to elapsed step {@code dt} using exact
     * continuous-time exponential equivalence {@code 1 - exp((dt / 0.50) * ln(1 - baseWeight))}, so 10 Hz
     * Warroom TSFC ticks and 2 Hz C2 ticks yield identical decay rates.
     */
    public static float scaleEmaWeightForDt(float baseWeightAtHalfSec, float dt) {
        if (baseWeightAtHalfSec <= 0f) return 0f;
        if (baseWeightAtHalfSec >= 1f) return 1f;
        float clampedDt = clampVal(dt, 0.02f, 1.5f);
        if (Math.abs(clampedDt - CANONICAL_C2_DT) <= 1e-4f) {
            return baseWeightAtHalfSec;
        }
        double retain = 1.0 - (double) baseWeightAtHalfSec;
        double scaledRetain = StrictMath.exp(((double) clampedDt / (double) CANONICAL_C2_DT) * StrictMath.log(retain));
        return clampVal((float) (1.0 - scaledRetain), 0f, 1f);
    }

    private static float resolveChannelEmaDt(
            float now,
            DivisionState div,
            Map<DivisionState, Float> channelTimeMap) {
        if (div == null || now < 0f) {
            return CANONICAL_C2_DT;
        }
        Float chPrev = (channelTimeMap != null) ? channelTimeMap.get(div) : null;
        float prevTime;
        if (chPrev != null) {
            prevTime = chPrev.floatValue();
        } else if (div.lastTsfcEmaEvalTime >= 0f) {
            prevTime = div.lastTsfcEmaEvalTime;
        } else {
            prevTime = -999f;
        }
        float dt;
        if (prevTime < 0f || now < prevTime - 1e-4f) {
            dt = CANONICAL_C2_DT;
        } else {
            float rawDt = now - prevTime;
            dt = (rawDt <= 1e-4f) ? CANONICAL_C2_DT : clampVal(rawDt, 0.02f, 1.5f);
        }
        if (channelTimeMap != null) {
            channelTimeMap.put(div, now);
        }
        return dt;
    }

    private static float resolveBaseTimeSpaceEvalNow(CombatEngineAPI engine, DivisionState div) {
        if (engine != null) {
            return engine.getTotalElapsedTime(false);
        }
        if (div != null) {
            Float fpNow = lastFirepowerEmaTimeByDiv.get(div);
            if (fpNow != null && fpNow.floatValue() >= 0f) {
                return fpNow.floatValue();
            }
        }
        if (lastTimeSpaceConvEngine != null) {
            return lastTimeSpaceConvEngine.getTotalElapsedTime(false);
        }
        if (lastRoseUpdateEngine != null) {
            return lastRoseUpdateEngine.getTotalElapsedTime(false);
        }
        return -1f;
    }

    private static float resolveDirectEnvelopeEmaDt(
            CombatEngineAPI engine,
            DivisionState div,
            Map<DivisionState, Float> channelTimeMap) {
        if (engine == null || div == null) {
            return CANONICAL_C2_DT;
        }
        float now = engine.getTotalElapsedTime(false);
        return resolveChannelEmaDt(now, div, channelTimeMap);
    }















    /**
     * Sticky fog-of-war visibility for enemy ships on the Warroom & TSFC layers:
     * once a living enemy ship is spotted by player sensors, it stays visually tracked for
     * {@link #STICKY_ENEMY_VISIBILITY_GRACE_SECONDS} after brief sensor/nebula occlusion so
     * enemy division bubbles and TSFC circles never flicker on/off from frame to frame.
     */
    public static boolean isEnemyShipVisibleSticky(CombatEngineAPI engine, ShipAPI ship, FogOfWarAPI playerFog) {
        if (ship == null || !ship.isAlive() || ship.isHulk() || ship.isExpired()) return false;
        if (playerFog == null) return true;
        float now = (engine != null) ? engine.getTotalElapsedTime(false) : 0f;
        String id = ship.getId();
        ShipAPI parentStation = ship.getParentStation();
        if (playerFog.isVisible(ship) || (parentStation != null && playerFog.isVisible(parentStation))) {
            if (id != null) {
                enemyShipLastSeenTimeById.put(id, now);
            }
            return true;
        }
        if (id != null && engine != null) {
            Float lastSeen = enemyShipLastSeenTimeById.get(id);
            if (lastSeen != null && now >= lastSeen && (now - lastSeen) <= STICKY_ENEMY_VISIBILITY_GRACE_SECONDS) {
                return true;
            }
        }
        return false;
    }

    public static boolean isShipVisibleStickyForSide(CombatEngineAPI engine, int observerSide, ShipAPI ship) {
        if (ship == null || !ship.isAlive() || ship.isHulk() || ship.isExpired()) {
            return false;
        }
        if (engine == null || ship.getOwner() == observerSide) {
            return true;
        }
        FogOfWarAPI fog = engine.getFogOfWar(observerSide);
        if (fog == null) {
            return true;
        }
        float now = engine.getTotalElapsedTime(false);
        String shipId = ship.getId();
        String sideKey = (shipId != null) ? (observerSide + ":" + shipId) : null;
        ShipAPI parentSt = ship.getParentStation();
        if (fog.isVisible(ship) || (parentSt != null && fog.isVisible(parentSt))) {
            if (sideKey != null) {
                enemyShipLastSeenTimeById.put(sideKey, now);
            }
            if (observerSide == 0 && shipId != null) {
                enemyShipLastSeenTimeById.put(shipId, now);
            }
            return true;
        }
        if (sideKey != null) {
            Float lastSeen = enemyShipLastSeenTimeById.get(sideKey);
            if (lastSeen == null && observerSide == 0 && shipId != null) {
                lastSeen = enemyShipLastSeenTimeById.get(shipId);
            }
            if (lastSeen != null && now >= lastSeen && (now - lastSeen) <= STICKY_ENEMY_VISIBILITY_GRACE_SECONDS) {
                return true;
            }
        }
        return false;
    }

    public static float getEnemyShipStickyVisibilityAlpha(CombatEngineAPI engine, ShipAPI ship, FogOfWarAPI playerFog) {
        if (ship == null || !ship.isAlive() || ship.isHulk() || ship.isExpired()) return 0f;
        if (playerFog == null || playerFog.isVisible(ship)) {
            if (ship.getId() != null && engine != null) {
                enemyShipLastSeenTimeById.put(ship.getId(), engine.getTotalElapsedTime(false));
            }
            return 1.0f;
        }
        if (ship.getId() != null && engine != null) {
            Float lastSeen = enemyShipLastSeenTimeById.get(ship.getId());
            float now = engine.getTotalElapsedTime(false);
            if (lastSeen != null && now >= lastSeen) {
                float elapsed = now - lastSeen;
                if (elapsed <= STICKY_ENEMY_VISIBILITY_GRACE_SECONDS) {
                    float t = elapsed / STICKY_ENEMY_VISIBILITY_GRACE_SECONDS;
                    return Math.max(0.35f, 1.0f - t * 0.60f);
                }
            }
        }
        return 0f;
    }

    public static boolean isEnemyDivisionVisibleSticky(CombatEngineAPI engine, DivisionState div, FogOfWarAPI playerFog) {
        if (div == null) return false;
        for (ShipAPI s : div.getAliveMembers()) {
            if (isEnemyShipVisibleSticky(engine, s, playerFog)) {
                return true;
            }
        }
        return false;
    }

    public static float getEnemyDivisionStickyVisibilityAlpha(
            CombatEngineAPI engine,
            DivisionState div,
            FogOfWarAPI playerFog) {
        if (div == null) return 0f;
        if (playerFog == null) return 1.0f;
        float bestAlpha = 0f;
        for (ShipAPI s : div.getAliveMembers()) {
            float a = getEnemyShipStickyVisibilityAlpha(engine, s, playerFog);
            if (a > bestAlpha) {
                bestAlpha = a;
                if (bestAlpha >= 0.999f) break;
            }
        }
        return bestAlpha;
    }

    /**
     * Strictly read-only variants of the sticky FoW visibility queries for 60 Hz Warroom rendering:
     * never mutate {@link #enemyShipLastSeenTimeById} on the render thread.
     */
    public static boolean isEnemyShipVisibleStickyReadOnly(CombatEngineAPI engine, ShipAPI ship, FogOfWarAPI playerFog) {
        if (ship == null || !ship.isAlive() || ship.isHulk() || ship.isExpired()) return false;
        if (playerFog == null) return true;
        ShipAPI parentStation = ship.getParentStation();
        if (playerFog.isVisible(ship) || (parentStation != null && playerFog.isVisible(parentStation))) {
            return true;
        }
        String id = ship.getId();
        if (id != null && engine != null) {
            float now = engine.getTotalElapsedTime(false);
            Float lastSeen = enemyShipLastSeenTimeById.get(id);
            if (lastSeen != null && now >= lastSeen && (now - lastSeen) <= STICKY_ENEMY_VISIBILITY_GRACE_SECONDS) {
                return true;
            }
        }
        return false;
    }

    public static boolean isShipVisibleStickyForSideReadOnly(CombatEngineAPI engine, int observerSide, ShipAPI ship) {
        if (ship == null || !ship.isAlive() || ship.isHulk() || ship.isExpired()) {
            return false;
        }
        if (engine == null || ship.getOwner() == observerSide) {
            return true;
        }
        FogOfWarAPI fog = engine.getFogOfWar(observerSide);
        if (fog == null) {
            return true;
        }
        ShipAPI parentSt = ship.getParentStation();
        if (fog.isVisible(ship) || (parentSt != null && fog.isVisible(parentSt))) {
            return true;
        }
        String shipId = ship.getId();
        if (shipId != null) {
            float now = engine.getTotalElapsedTime(false);
            Float lastSeen = enemyShipLastSeenTimeById.get(observerSide + ":" + shipId);
            if (lastSeen == null && observerSide == 0) {
                lastSeen = enemyShipLastSeenTimeById.get(shipId);
            }
            if (lastSeen != null && now >= lastSeen && (now - lastSeen) <= STICKY_ENEMY_VISIBILITY_GRACE_SECONDS) {
                return true;
            }
        }
        return false;
    }

    public static float getEnemyShipStickyVisibilityAlphaReadOnly(CombatEngineAPI engine, ShipAPI ship, FogOfWarAPI playerFog) {
        if (ship == null || !ship.isAlive() || ship.isHulk() || ship.isExpired()) return 0f;
        ShipAPI parentStation = ship.getParentStation();
        if (playerFog == null || playerFog.isVisible(ship) || (parentStation != null && playerFog.isVisible(parentStation))) {
            return 1.0f;
        }
        if (ship.getId() != null && engine != null) {
            Float lastSeen = enemyShipLastSeenTimeById.get(ship.getId());
            float now = engine.getTotalElapsedTime(false);
            if (lastSeen != null && now >= lastSeen) {
                float elapsed = now - lastSeen;
                if (elapsed <= STICKY_ENEMY_VISIBILITY_GRACE_SECONDS) {
                    float t = elapsed / STICKY_ENEMY_VISIBILITY_GRACE_SECONDS;
                    return Math.max(0.35f, 1.0f - t * 0.60f);
                }
            }
        }
        return 0f;
    }

    public static boolean isEnemyDivisionVisibleStickyReadOnly(CombatEngineAPI engine, DivisionState div, FogOfWarAPI playerFog) {
        if (div == null) return false;
        List<ShipAPI> members = div.members;
        for (int i = 0, n = members.size(); i < n; i++) {
            if (isEnemyShipVisibleStickyReadOnly(engine, members.get(i), playerFog)) {
                return true;
            }
        }
        return false;
    }

    public static float getEnemyDivisionStickyVisibilityAlphaReadOnly(
            CombatEngineAPI engine,
            DivisionState div,
            FogOfWarAPI playerFog) {
        if (div == null) return 0f;
        if (playerFog == null) return 1.0f;
        float bestAlpha = 0f;
        List<ShipAPI> members = div.members;
        for (int i = 0, n = members.size(); i < n; i++) {
            float a = getEnemyShipStickyVisibilityAlphaReadOnly(engine, members.get(i), playerFog);
            if (a > bestAlpha) {
                bestAlpha = a;
                if (bestAlpha >= 0.999f) break;
            }
        }
        return bestAlpha;
    }

    public static Vector2f getSmoothedVisibleCentroidForEnemyDivision(
            CombatEngineAPI engine,
            DivisionState div,
            FogOfWarAPI playerFog) {
        if (div == null) return new Vector2f(0f, 0f);
        float sx = 0f;
        float sy = 0f;
        int count = 0;
        for (ShipAPI s : div.getAliveMembers()) {
            if (s != null && isEnemyShipVisibleSticky(engine, s, playerFog) && s.getLocation() != null) {
                sx += s.getLocation().x;
                sy += s.getLocation().y;
                count++;
            }
        }
        Vector2f raw = (count > 0)
                ? new Vector2f(sx / count, sy / count)
                : OtcAI.getVisibleCentroidForSide(engine, 0, div);
        if (div.id == null) return raw;
        Vector2f prev = smoothedEnemyVisualCentroidByDivId.get(div.id);
        if (prev == null || distance(prev, raw) > 1200f) {
            Vector2f copy = new Vector2f(raw.x, raw.y);
            smoothedEnemyVisualCentroidByDivId.put(div.id, copy);
            return copy;
        }
        prev.set(prev.x * 0.80f + raw.x * 0.20f, prev.y * 0.80f + raw.y * 0.20f);
        return prev;
    }


    public static ShipFirepowerRose getRoseForShip(ShipAPI ship) {
        if (ship == null) return null;
        return rosesByShipId.get(ship.getId());
    }

    public static int getRoseCount() {
        return rosesByShipId.size();
    }

    // Per-weapon & per-ship static caches: WeaponSpec data (damage, DPS, arc, fire classification) is immutable during a battle.
    private static final java.util.WeakHashMap<WeaponAPI, FireClassification> weaponFireClassCache = new java.util.WeakHashMap<>();
    private static final java.util.WeakHashMap<ShipAPI, Float> weaponMaxDirectRangeCache = new java.util.WeakHashMap<>();
    private static final java.util.WeakHashMap<ShipAPI, float[]> shipStaticWeaponProfileCache = new java.util.WeakHashMap<>();
    private static final java.util.WeakHashMap<ShipAPI, Float> shipStaticLiveMaxFpCache = new java.util.WeakHashMap<>();

    public static boolean isEligibleFirepowerUnit(ShipAPI ship) {
        if (ship == null || !ship.isAlive() || ship.isHulk() || ship.isExpired()) return false;
        if (ship.isShuttlePod() || ship.isDrone()) return false;
        if (ship.isStation() || ship.isStationModule() || ship.getParentStation() != null) {
            return hasAnyUsableCombatWeapon(ship) || ship.getNumFighterBays() > 0;
        }
        if (ship.isFighter()) {
            // Represent each airborne Strike Craft squadron (FighterWingAPI) via its live representative so the whole
            // squadron projects a unified, centroid-anchored Firepower Rose without 6x duplicate per-fighter clutter
            com.fs.starfarer.api.combat.FighterWingAPI wing = ship.getWing();
            if (wing == null) return true;
            return ship == resolveAliveWingLeader(wing);
        }
        return DivisionAutoFormer.isEligibleCombatHull(ship);
    }

    public static boolean hasAnyUsableCombatWeapon(ShipAPI ship) {
        if (ship == null) return false;
        float[] profile = resolveShipStaticWeaponProfile(ship, ship.getAllWeapons());
        return profile[1] > 0.5f;
    }

    /**
     * Caches immutable per-ship weapon profile counts ({@code [0] = nonPdAntiShipCount},
     * {@code [1] = hasAnyUsableCombatWeapon (1f/0f)}, {@code [2] = weaponListSize}) in
     * {@link #shipStaticWeaponProfileCache} so 2 Hz / 10 Hz power and eligibility queries avoid
     * repeatedly re-scanning weapon lists, while guarding against mock weapon-list mutation via size check.
     */
    private static float[] resolveShipStaticWeaponProfile(ShipAPI ship, List<WeaponAPI> wList) {
        int wCount = (wList != null) ? wList.size() : 0;
        float[] cached = (ship != null) ? shipStaticWeaponProfileCache.get(ship) : null;
        if (cached != null && ((int) cached[2]) == wCount) {
            return cached;
        }
        int nonPdCount = 0;
        boolean hasUsable = false;
        if (wList != null) {
            for (int i = 0; i < wCount; i++) {
                WeaponAPI w = wList.get(i);
                if (!isUsableCombatWeapon(w)) continue;
                hasUsable = true;
                if (!w.hasAIHint(WeaponAPI.AIHints.PD)
                        && !w.hasAIHint(WeaponAPI.AIHints.PD_ONLY)
                        && classifyWeaponFire(w) != FireClassification.POINT_DEFENSE
                        && computeWeaponBaseAntiShipScore(w) > 1.0f) {
                    nonPdCount++;
                }
            }
        }
        float[] profile = new float[]{(float) nonPdCount, hasUsable ? 1.0f : 0.0f, (float) wCount};
        if (ship != null) {
            shipStaticWeaponProfileCache.put(ship, profile);
        }
        return profile;
    }

    public static boolean isRootCombatStation(ShipAPI ship) {
        if (ship == null || !ship.isAlive() || ship.isHulk() || ship.isExpired()) return false;
        if (ship.isFighter() || ship.isShuttlePod() || ship.isDrone()) return false;
        if (ship.isStationModule() || ship.getParentStation() != null) return false;
        return ship.isStation();
    }

    public static boolean isStationOrModuleCombatUnit(ShipAPI ship) {
        if (ship == null || !ship.isAlive() || ship.isHulk() || ship.isExpired()) return false;
        if (ship.isFighter() || ship.isShuttlePod() || ship.isDrone()) return false;
        if (ship.isStation() || ship.isStationModule() || ship.getParentStation() != null) {
            return hasAnyUsableCombatWeapon(ship) || ship.getNumFighterBays() > 0;
        }
        return false;
    }

    public static boolean isStationBastionDivision(DivisionState div) {
        if (div == null) return false;
        if (div.id != null && div.id.startsWith("station_bastion_")) return true;
        return div.flagship != null
                && (div.flagship.isStation() || div.flagship.isStationModule() || div.flagship.getParentStation() != null);
    }

    public static boolean isSameStationHierarchy(ShipAPI a, ShipAPI b) {
        if (a == null || b == null) return false;
        boolean aSt = a.isStation() || a.isStationModule() || a.getParentStation() != null;
        boolean bSt = b.isStation() || b.isStationModule() || b.getParentStation() != null;
        if (!aSt || !bSt) return false;
        ShipAPI rootA = a.getParentStation() != null ? a.getParentStation() : a;
        ShipAPI rootB = b.getParentStation() != null ? b.getParentStation() : b;
        return rootA == rootB;
    }

    // Preallocated zero-allocation scratch buffers for updateSingleShipRose (eliminates 14 float[24] allocations per ship every 0.10s)
    private static final float[] SCRATCH_RAW_ALPHA = new float[NUM_SECTORS];
    private static final float[] SCRATCH_RAW_SHORT = new float[NUM_SECTORS];
    private static final float[] SCRATCH_RAW_SUST = new float[NUM_SECTORS];
    private static final float[] SCRATCH_RAW_PD = new float[NUM_SECTORS];
    private static final float[] SCRATCH_RAW_HYBRID = new float[NUM_SECTORS];
    private static final float[] SCRATCH_RAW_GEN_RANGE = new float[NUM_SECTORS];
    private static final float[] SCRATCH_RAW_SUST_RANGE_SUM = new float[NUM_SECTORS];
    private static final float[] SCRATCH_RAW_SHORT_RANGE_SUM = new float[NUM_SECTORS];
    private static final float[] SCRATCH_RAW_ALPHA_RANGE_SUM = new float[NUM_SECTORS];
    private static final float[] SCRATCH_RAW_PD_RANGE = new float[NUM_SECTORS];
    private static final float[] SCRATCH_RAW_HYBRID_RANGE = new float[NUM_SECTORS];
    private static final float[] SCRATCH_RAW_SUST_RANGE = new float[NUM_SECTORS];
    private static final float[] SCRATCH_RAW_SHORT_RANGE = new float[NUM_SECTORS];
    private static final float[] SCRATCH_RAW_ALPHA_RANGE = new float[NUM_SECTORS];
    private static final float[] SCRATCH_RAW_DIRECT_RANGE = new float[NUM_SECTORS];
    private static final float[] SCRATCH_SECTOR_FLUX = new float[NUM_SECTORS];
    private static final float[] SCRATCH_RAW_BEAM_SHORT = new float[NUM_SECTORS];

    private static int lastRoseUpdateShipCount = -1;
    private static int lastRoseNonFighterFingerprint = 0;
    private static final Vector2f SCRATCH_EVAL_SQ_CENTROID = new Vector2f();

    private static int computeNonFighterRoseRosterFingerprint(List<ShipAPI> ships) {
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

    public static boolean hasAnyMissingEligibleShipRose(CombatEngineAPI engine) {
        if (engine == null) return false;
        List<ShipAPI> ships = engine.getShips();
        if (ships == null || ships.isEmpty()) return false;
        int nonFighterFp = computeNonFighterRoseRosterFingerprint(ships);
        if (engine == lastRoseUpdateEngine && !rosesByShipId.isEmpty() && nonFighterFp == lastRoseNonFighterFingerprint) {
            return false;
        }
        for (int i = 0, n = ships.size(); i < n; i++) {
            ShipAPI ship = ships.get(i);
            // Fighter squadron leader roses refresh automatically on the 0.10s TSFC cadence; ignore mid-frame fighter
            // launches/deaths here so flak dogfights never force full OpenGL Warroom rose rebuilds.
            if (ship == null || ship.isFighter() || !isEligibleFirepowerUnit(ship)) continue;
            String id = ship.getId();
            if (id != null && !rosesByShipId.containsKey(id)) {
                return true;
            }
        }
        lastRoseNonFighterFingerprint = nonFighterFp;
        lastRoseUpdateShipCount = ships.size();
        return false;
    }

    /**
     * Updates stabilized Polar Firepower Roses for all active ships and airborne strike-craft squadrons in the battle.
     * Called on the 0.10s TSFC keyframe cadence (and C2 evaluation cadence); keyframes older than 2.0s are thrown into the bin.
     */
    public static void updateBattlefieldRoses(CombatEngineAPI engine, float now) {
        if (engine == null) return;
        if (lastRoseUpdateEngine != null && lastRoseUpdateEngine != engine) {
            rosesByShipId.clear();
            lastRoseUpdateShipCount = -1;
            lastRoseNonFighterFingerprint = 0;
            battleMaxShipSustainedPeak = 220f;
            battleMaxShipShortDotPeak = 300f;
            battleMaxShipAlphaPeak = 480f;
            battleMaxShipCombinedPower = 300f;
            battleActiveFirepowerUnitCount = 1;
        }
        lastRoseUpdateEngine = engine;
        lastRoseUpdateTime = now;
        List<ShipAPI> ships = engine.getShips();
        if (ships != null && !ships.isEmpty()) {
            lastRoseUpdateShipCount = ships.size();
            lastRoseNonFighterFingerprint = computeNonFighterRoseRosterFingerprint(ships);
            // Update airborne fighter-squadron leader roses FIRST so unarmed carriers see live airborne squadron
            // roses deterministically even on frame 0 and never double-count airborne wings on their own roses.
            for (int i = 0, n = ships.size(); i < n; i++) {
                ShipAPI ship = ships.get(i);
                if (ship == null || !ship.isFighter() || !isEligibleFirepowerUnit(ship)) continue;
                ShipFirepowerRose rose = findOrCreateUnitRose(ship);
                updateSingleShipRose(rose, ship, now);
            }
            for (int i = 0, n = ships.size(); i < n; i++) {
                ShipAPI ship = ships.get(i);
                if (ship == null || ship.isFighter() || !isEligibleFirepowerUnit(ship)) continue;
                ShipFirepowerRose rose = findOrCreateUnitRose(ship);
                updateSingleShipRose(rose, ship, now);
            }
        } else if (engine.getAiGridShips() != null) {
            lastRoseUpdateShipCount = -1;
            float gridW = Math.max(40000f, engine.getMapWidth() + 4000f);
            float gridH = Math.max(40000f, engine.getMapHeight() + 4000f);
            Iterator<Object> iter = engine.getAiGridShips().getCheckIterator(new Vector2f(0f, 0f), gridW, gridH);
            while (iter != null && iter.hasNext()) {
                Object obj = iter.next();
                if (!(obj instanceof ShipAPI)) continue;
                ShipAPI ship = (ShipAPI) obj;
                if (!isEligibleFirepowerUnit(ship)) continue;
                ShipFirepowerRose rose = findOrCreateUnitRose(ship);
                updateSingleShipRose(rose, ship, now);
            }
        }

        // Prune expired/destroyed ships and any rose whose keyframe is older than 2.0 seconds (thrown into the bin)
        FogOfWarAPI playerFog = engine.getFogOfWar(0);
        int activeCount = 0;
        float liveMaxSust = 220f;
        float liveMaxShort = 300f;
        float liveMaxAlpha = 480f;
        float liveMaxComb = 300f;
        Iterator<Map.Entry<String, ShipFirepowerRose>> it = rosesByShipId.entrySet().iterator();
        while (it.hasNext()) {
            ShipFirepowerRose r = it.next().getValue();
            if (r.ship == null
                    || !r.ship.isAlive()
                    || r.ship.isHulk()
                    || r.ship.isExpired()
                    || !isEligibleFirepowerUnit(r.ship)
                    || (r.currKeyframeTime >= -50f && (now - r.currKeyframeTime) > TSFC_KEYFRAME_MAX_AGE)) {
                it.remove();
            } else {
                // Only count visible warships/stations (not 5x-multiplied fighter squadrons or unspotted enemy
                // reinforcements hidden in fog of war) toward battle-wide opacity watermarks & crowd attenuation.
                if (r.ship.isFighter()) {
                    continue;
                }
                if (r.ship.getOwner() == 1 && playerFog != null && !isEnemyShipVisibleSticky(engine, r.ship, playerFog)) {
                    continue;
                }
                activeCount++;
                if (r.peakSectorSustained > liveMaxSust) {
                    liveMaxSust = r.peakSectorSustained;
                }
                if (r.peakSectorShortDot > liveMaxShort) {
                    liveMaxShort = r.peakSectorShortDot;
                }
                if (r.peakSectorAlpha > liveMaxAlpha) {
                    liveMaxAlpha = r.peakSectorAlpha;
                }
                float comb = r.peakSectorSustained * 0.45f + r.peakSectorShortDot * 0.35f + (r.peakSectorAlpha * 0.35f) * 0.20f;
                if (comb > liveMaxComb) {
                    liveMaxComb = comb;
                }
            }
        }
        battleMaxShipSustainedPeak = (liveMaxSust >= battleMaxShipSustainedPeak)
                ? (battleMaxShipSustainedPeak * 0.35f + liveMaxSust * 0.65f)
                : Math.max(220f, battleMaxShipSustainedPeak * 0.84f + liveMaxSust * 0.16f);
        battleMaxShipShortDotPeak = (liveMaxShort >= battleMaxShipShortDotPeak)
                ? (battleMaxShipShortDotPeak * 0.35f + liveMaxShort * 0.65f)
                : Math.max(300f, battleMaxShipShortDotPeak * 0.84f + liveMaxShort * 0.16f);
        battleMaxShipAlphaPeak = (liveMaxAlpha >= battleMaxShipAlphaPeak)
                ? (battleMaxShipAlphaPeak * 0.35f + liveMaxAlpha * 0.65f)
                : Math.max(480f, battleMaxShipAlphaPeak * 0.84f + liveMaxAlpha * 0.16f);
        battleMaxShipCombinedPower = (liveMaxComb >= battleMaxShipCombinedPower)
                ? (battleMaxShipCombinedPower * 0.35f + liveMaxComb * 0.65f)
                : Math.max(300f, battleMaxShipCombinedPower * 0.84f + liveMaxComb * 0.16f);
        battleActiveFirepowerUnitCount = Math.max(1, activeCount);
    }

    private static ShipFirepowerRose findOrCreateUnitRose(ShipAPI ship) {
        ShipFirepowerRose rose = rosesByShipId.get(ship.getId());
        if (rose != null) {
            rose.ship = ship;
            return rose;
        }
        // If this is a Strike Craft squadron whose previous wing leader died or rotated, migrate the existing
        // squadron rose to the new wing representative so keyframe interpolation stays seamless across the squadron
        if (ship.isFighter() && ship.getWing() != null) {
            com.fs.starfarer.api.combat.FighterWingAPI wing = ship.getWing();
            Iterator<Map.Entry<String, ShipFirepowerRose>> it = rosesByShipId.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<String, ShipFirepowerRose> entry = it.next();
                ShipFirepowerRose existing = entry.getValue();
                if (existing != null && existing.ship != null
                        && existing.ship.isFighter()
                        && existing.ship.getWing() == wing) {
                    it.remove();
                    existing.ship = ship;
                    rosesByShipId.put(ship.getId(), existing);
                    return existing;
                }
            }
        }
        rose = new ShipFirepowerRose(ship);
        rosesByShipId.put(ship.getId(), rose);
        return rose;
    }

    static void updateSingleShipRose(ShipFirepowerRose rose, ShipAPI ship, float now) {
        // Anything past 2.0 seconds is thrown into the bin (discard stale keyframe history)
        float rawElapsed = now - rose.lastUpdateTime;
        if (rose.initialized && (rawElapsed > TSFC_KEYFRAME_MAX_AGE || rawElapsed < -1e-4f)) {
            rose.initialized = false;
        }
        // If already evaluated within the current half-tick (e.g. when a reinforcement wave triggers an immediate
        // mid-frame update), do not re-step the EMA or collapse existing ships' keyframe spans.
        if (rose.initialized && rawElapsed >= 0f && rawElapsed < TSFC_EVAL_INTERVAL * 0.45f) {
            return;
        }
        boolean advancingKeyframe = rose.initialized && (now - rose.currKeyframeTime) >= TSFC_EVAL_INTERVAL * 0.45f;
        if (advancingKeyframe) {
            float blendAtNow = rose.computeKeyframeBlendFactor(now);
            if (blendAtNow < 0f) blendAtNow = 1.0f;
            rose.prevFacingDeg = rose.getInterpolatedFacingDeg(blendAtNow);
            rose.prevReadinessMult = rose.prevReadinessMult + (rose.liveReadinessMult - rose.prevReadinessMult) * blendAtNow;
            rose.prevPeakShortDot = rose.prevPeakShortDot + (rose.peakSectorShortDot - rose.prevPeakShortDot) * blendAtNow;
            rose.prevPeakAlpha = rose.prevPeakAlpha + (rose.peakSectorAlpha - rose.prevPeakAlpha) * blendAtNow;
            rose.prevPeakSustained = rose.prevPeakSustained + (rose.peakSectorSustained - rose.prevPeakSustained) * blendAtNow;
            for (int s = 0; s < NUM_SECTORS; s++) {
                rose.prevAlpha[s] = rose.prevAlpha[s] + (rose.alpha[s] - rose.prevAlpha[s]) * blendAtNow;
                rose.prevShortDot[s] = rose.prevShortDot[s] + (rose.shortDot[s] - rose.prevShortDot[s]) * blendAtNow;
                rose.prevSustainedDot[s] = rose.prevSustainedDot[s] + (rose.sustainedDot[s] - rose.prevSustainedDot[s]) * blendAtNow;
                rose.prevPdScore[s] = rose.prevPdScore[s] + (rose.pdScore[s] - rose.prevPdScore[s]) * blendAtNow;
                rose.prevGeneralRange[s] = rose.prevGeneralRange[s] + (rose.generalRange[s] - rose.prevGeneralRange[s]) * blendAtNow;
                rose.prevSustainedRange[s] = rose.prevSustainedRange[s] + (rose.sustainedRange[s] - rose.prevSustainedRange[s]) * blendAtNow;
                rose.prevShortRange[s] = rose.prevShortRange[s] + (rose.shortRange[s] - rose.prevShortRange[s]) * blendAtNow;
                rose.prevAlphaRange[s] = rose.prevAlphaRange[s] + (rose.alphaRange[s] - rose.prevAlphaRange[s]) * blendAtNow;
                rose.prevPdRange[s] = rose.prevPdRange[s] + (rose.pdRange[s] - rose.prevPdRange[s]) * blendAtNow;
            }
            rose.prevKeyframeTime = rose.currKeyframeTime;
            rose.currKeyframeTime = now;
        }

        float dt = rose.initialized ? Math.max(0.02f, Math.min(TSFC_KEYFRAME_MAX_AGE, rawElapsed)) : TSFC_EVAL_INTERVAL;
        rose.lastUpdateTime = now;

        float rawFacing = (ship.isFighter() && ship.getWing() != null)
                ? normalizeAngle360(resolveSquadronMeanFacingDeg(ship.getWing(), ship))
                : normalizeAngle360(ship.getFacing());
        if (!rose.initialized) {
            rose.smoothedFacingDeg = rawFacing;
            rose.prevFacingDeg = rawFacing;
        } else {
            float diff = shortestAngleDiffDeg(rose.smoothedFacingDeg, rawFacing);
            float headingAlpha = Math.min(1.0f, dt / (TAU_HEADING_SMOOTH + dt));
            rose.smoothedFacingDeg = normalizeAngle360(rose.smoothedFacingDeg + diff * headingAlpha);
        }

        FluxTrackerAPI ft = ship.getFluxTracker();
        boolean overloadedOrVenting = false;
        float ovldVentRemaining = 0f;
        if (ft != null && ft.isOverloadedOrVenting()) {
            overloadedOrVenting = true;
            ovldVentRemaining = Math.max(ft.getOverloadTimeRemaining(), ft.getTimeToVent());
        }

        float fluxLevel = ship.getFluxLevel();
        boolean isPhaseShip = ShipCapabilityProfile.hasTruePhaseCloak(ship);
        float readiness;
        if (overloadedOrVenting && (ovldVentRemaining > 0.6f || ovldVentRemaining <= 0f)) {
            readiness = 0.04f;
        } else if (isPhaseShip && ship.isPhased()) {
            readiness = Math.max(0.75f, 1.0f - Math.max(0f, fluxLevel - 0.80f) * 1.2f);
        } else if (fluxLevel > 0.70f) {
            readiness = Math.max(0.28f, 1.0f - (fluxLevel - 0.70f) * 2.2f);
        } else {
            readiness = 1.0f;
        }
        rose.liveReadinessMult = readiness;

        float shipDissipation = 250f;
        if (ship.getMutableStats() != null && ship.getMutableStats().getFluxDissipation() != null) {
            float d = ship.getMutableStats().getFluxDissipation().getModifiedValue();
            if (d > 1f) shipDissipation = d;
        } else {
            shipDissipation = ShipCapabilityProfile.defaultStrengthForHull(ship.getHullSize()) * 22f;
        }

        List<WeaponAPI> weapons = ship.getAllWeapons();

        java.util.Arrays.fill(SCRATCH_RAW_ALPHA, 0f);
        java.util.Arrays.fill(SCRATCH_RAW_SHORT, 0f);
        java.util.Arrays.fill(SCRATCH_RAW_SUST, 0f);
        java.util.Arrays.fill(SCRATCH_RAW_PD, 0f);
        java.util.Arrays.fill(SCRATCH_RAW_HYBRID, 0f);
        java.util.Arrays.fill(SCRATCH_RAW_GEN_RANGE, 0f);
        java.util.Arrays.fill(SCRATCH_RAW_SUST_RANGE_SUM, 0f);
        java.util.Arrays.fill(SCRATCH_RAW_SHORT_RANGE_SUM, 0f);
        java.util.Arrays.fill(SCRATCH_RAW_ALPHA_RANGE_SUM, 0f);
        java.util.Arrays.fill(SCRATCH_RAW_DIRECT_RANGE, 0f);
        java.util.Arrays.fill(SCRATCH_RAW_PD_RANGE, 0f);
        java.util.Arrays.fill(SCRATCH_RAW_HYBRID_RANGE, 0f);
        java.util.Arrays.fill(SCRATCH_SECTOR_FLUX, 0f);
        java.util.Arrays.fill(SCRATCH_RAW_BEAM_SHORT, 0f);

        float sectorReadiness = Math.max(0.55f, readiness);

        accumulateShipDirectWeaponSectors(
                rose, ship, weapons, isPhaseShip, sectorReadiness, shipDissipation,
                SCRATCH_RAW_ALPHA, SCRATCH_RAW_SHORT, SCRATCH_RAW_SUST, SCRATCH_RAW_PD, SCRATCH_RAW_HYBRID,
                SCRATCH_RAW_GEN_RANGE, SCRATCH_RAW_SUST_RANGE_SUM, SCRATCH_RAW_SHORT_RANGE_SUM, SCRATCH_RAW_ALPHA_RANGE_SUM,
                SCRATCH_RAW_DIRECT_RANGE, SCRATCH_RAW_PD_RANGE, SCRATCH_RAW_HYBRID_RANGE,
                SCRATCH_SECTOR_FLUX, SCRATCH_RAW_BEAM_SHORT);

        accumulateShipFighterWingSectors(
                rose, ship, sectorReadiness,
                SCRATCH_RAW_ALPHA, SCRATCH_RAW_SHORT, SCRATCH_RAW_SUST, SCRATCH_RAW_PD,
                SCRATCH_RAW_GEN_RANGE, SCRATCH_RAW_SUST_RANGE_SUM, SCRATCH_RAW_SHORT_RANGE_SUM, SCRATCH_RAW_ALPHA_RANGE_SUM,
                SCRATCH_RAW_DIRECT_RANGE, SCRATCH_RAW_PD_RANGE);

        boolean wasColdInit = !rose.initialized;
        applySectorEmaAndUpdateRosePeaks(
                rose, dt, overloadedOrVenting, ovldVentRemaining,
                SCRATCH_RAW_ALPHA, SCRATCH_RAW_SHORT, SCRATCH_RAW_SUST, SCRATCH_RAW_PD, SCRATCH_RAW_HYBRID,
                SCRATCH_RAW_GEN_RANGE, SCRATCH_RAW_SUST_RANGE_SUM, SCRATCH_RAW_SHORT_RANGE_SUM, SCRATCH_RAW_ALPHA_RANGE_SUM,
                SCRATCH_RAW_DIRECT_RANGE, SCRATCH_RAW_PD_RANGE, SCRATCH_RAW_HYBRID_RANGE, SCRATCH_RAW_BEAM_SHORT);

        if (wasColdInit || Math.abs(rose.currKeyframeTime - rose.prevKeyframeTime) <= 1e-4f) {
            rose.prevKeyframeTime = now;
            rose.currKeyframeTime = now;
            rose.prevFacingDeg = rose.smoothedFacingDeg;
            rose.prevReadinessMult = rose.liveReadinessMult;
            rose.prevPeakShortDot = rose.peakSectorShortDot;
            rose.prevPeakAlpha = rose.peakSectorAlpha;
            rose.prevPeakSustained = rose.peakSectorSustained;
            System.arraycopy(rose.alpha, 0, rose.prevAlpha, 0, NUM_SECTORS);
            System.arraycopy(rose.shortDot, 0, rose.prevShortDot, 0, NUM_SECTORS);
            System.arraycopy(rose.sustainedDot, 0, rose.prevSustainedDot, 0, NUM_SECTORS);
            System.arraycopy(rose.pdScore, 0, rose.prevPdScore, 0, NUM_SECTORS);
            System.arraycopy(rose.generalRange, 0, rose.prevGeneralRange, 0, NUM_SECTORS);
            System.arraycopy(rose.sustainedRange, 0, rose.prevSustainedRange, 0, NUM_SECTORS);
            System.arraycopy(rose.shortRange, 0, rose.prevShortRange, 0, NUM_SECTORS);
            System.arraycopy(rose.alphaRange, 0, rose.prevAlphaRange, 0, NUM_SECTORS);
            System.arraycopy(rose.pdRange, 0, rose.prevPdRange, 0, NUM_SECTORS);
        }

        // Refresh O(1) per-ship capability & readiness caches once per rose evaluation so spatial-grid TSF queries
        // (~1,300 calls/tick in 150-ship battles) never re-walk weapon lists, engine lists, or ArmorGrid cells!
        rose.cachedPhaseShip = isPhaseShipUncached(ship);
        rose.cachedShieldlessArmorTank = !rose.cachedPhaseShip && isShieldlessArmorTankUncached(ship);
        rose.cachedCrippledOrExhausted = computeShipCrippledOrPeakExhaustedUncached(ship, weapons);
        rose.cachedBowArmorIntegrity = computeShipArmorIntegrityRatioUncached(ship);
        rose.cachedFullArmorIntegrity = computeFullGridArmorIntegrityUncached(ship);
        rose.shipFlagsInitialized = true;
        rose.cachedPowerFlux = ship.getFluxLevel();
        rose.cachedPowerHull = ship.getHullLevel();
        rose.cachedPowerOvl = overloadedOrVenting;
        rose.cachedCombatPower = computeEffectiveShipCombatPowerUncached(ship, rose, weapons);
    }

    private static void accumulateShipDirectWeaponSectors(
            ShipFirepowerRose rose,
            ShipAPI ship,
            List<WeaponAPI> weapons,
            boolean isPhaseShip,
            float readiness,
            float shipDissipation,
            float[] rawAlpha,
            float[] rawShort,
            float[] rawSustained,
            float[] rawPd,
            float[] rawHybrid,
            float[] rawGenRange,
            float[] rawSustRangeWeightedSum,
            float[] rawShortRangeWeightedSum,
            float[] rawAlphaRangeWeightedSum,
            float[] rawDirectRange,
            float[] rawPdRange,
            float[] rawHybridRange,
            float[] sectorFluxSec,
            float[] rawBeamShort) {
        if (rose != null) {
            rose.directFireRangeTracked = true;
            rose.hasActiveBeamDropoff = false;
            rose.representativeBeamWeapon = null;
            rose.beamBakedMidMult = 1.0f;
        }
        if (weapons == null || weapons.isEmpty()) return;
        boolean beamDropoffOnShip = CombatPhysicsProfile.isBeamDropoffActive(ship);
        float directMissileCutoff = 1650f * CombatPhysicsProfile.getWeaponRangeScale(null);
        WeaponAPI bestBeamWeapon = null;
        float bestBeamScore = 0f;
        float bestBeamMidMult = 1.0f;
        float hullOmega = Math.abs(ship.getAngularVelocity());
        boolean isSquadronCraft = ship.isFighter() && ship.getWing() != null;
        float fighterHeadingDelta = isSquadronCraft
                ? shortestAngleDiffDeg(resolveSquadronMeanFacingDeg(ship.getWing(), ship), ship.getFacing())
                : 0f;
        float shieldTypedSum = 0f;
        float armorTypedSum = 0f;
        float magTotalWeight = 0f;
        float magDepletedWeight = 0f;
        float directGenSum = 0f;
        float arcingGenSum = 0f;
        if (isSquadronCraft) {
            // Airborne strike craft fly above hull collision planes and are never occluded by warship hulls
            arcingGenSum += 100f;
        }
        boolean usePerSectorFluxSustain = (rose != null && shipDissipation > 0f && sectorFluxSec != null);
        for (WeaponAPI w : weapons) {
            if (!isUsableCombatWeapon(w)) continue;
            if (w.isPermanentlyDisabled()) continue;
            float mountStatusMult = 1.0f;
            if (w.isDisabled()) {
                mountStatusMult = 0.42f;
            }
            boolean isNonMissileRegenMag = w.usesAmmo()
                    && w.getType() != WeaponAPI.WeaponType.MISSILE
                    && w.getAmmoPerSecond() > 0f
                    && w.getMaxAmmo() >= 2;
            boolean magDepleted = false;
            if (w.usesAmmo() && w.getAmmo() <= 0) {
                if (w.getAmmoPerSecond() > 0f) {
                    mountStatusMult *= 0.35f;
                    magDepleted = true;
                } else {
                    // Spec 01 C2-INV-37: Expended non-reloading missile/ammo mount contributes 0 firepower and 0 range
                    continue;
                }
            } else if (isNonMissileRegenMag && w.getAmmo() <= Math.max(1, (int) (w.getMaxAmmo() * 0.15f))) {
                mountStatusMult *= 0.52f;
                magDepleted = true;
            }

            float range = w.getRange();
            if (range <= 50f) continue;

            boolean isStrike = w.hasAIHint(AIHints.STRIKE);
            FireClassification fireClass = classifyWeaponFire(w);

            float pdFrac;
            float genFrac;
            float hybridFrac;
            if (fireClass == FireClassification.HYBRID) {
                pdFrac = 0.90f;
                genFrac = 0.85f;
                hybridFrac = 1.0f;
            } else if (fireClass == FireClassification.POINT_DEFENSE) {
                pdFrac = 1.0f;
                genFrac = 0.14f;
                hybridFrac = 0.0f;
            } else {
                pdFrac = 0.0f;
                genFrac = 1.0f;
                hybridFrac = 0.0f;
            }

            float sizeW = weaponSizeWeight(resolveEffectiveWeaponSize(w));
            DerivedWeaponStatsAPI derived = w.getDerivedStats();
            float burstDmg;
            float dps;
            float sustDps;
            if (derived != null && (derived.getDps() > 0f || derived.getBurstDamage() > 0f || derived.getDamagePerShot() > 0f)) {
                burstDmg = Math.max(derived.getBurstDamage(), derived.getDamagePerShot());
                dps = Math.max(derived.getDps(), derived.getSustainedDps());
                sustDps = Math.max(derived.getSustainedDps(), dps * 0.60f);
                if (dps <= 1f && burstDmg > 0f) {
                    float cd = Math.max(0.5f, w.getCooldown());
                    dps = burstDmg / Math.min(5f, cd);
                    sustDps = burstDmg / Math.max(1f, cd);
                }
            } else {
                float hullScale = (ship.getHullSize() == HullSize.CAPITAL_SHIP) ? 1.45f
                        : (ship.getHullSize() == HullSize.CRUISER ? 1.20f : 1.0f);
                burstDmg = sizeW * 150f * hullScale * (isStrike ? 2.2f : 1.0f);
                dps = sizeW * 95f * hullScale * (isStrike ? 1.4f : 1.0f);
                sustDps = sizeW * 75f * hullScale * (isStrike ? 0.55f : 1.0f);
            }

            DamageType dmgType = w.getDamageType();
            boolean isBeam = w.isBeam();
            boolean isMissile = w.getType() == WeaponAPI.WeaponType.MISSILE;
            float typeMult = 1.0f;
            if (dmgType == DamageType.FRAGMENTATION && !isStrike) {
                typeMult = (fireClass == FireClassification.HYBRID) ? 0.82f : 0.45f;
            } else if (dmgType == DamageType.KINETIC || dmgType == DamageType.HIGH_EXPLOSIVE) {
                typeMult = 1.12f;
            }
            // Non-beam projectiles generate hard flux on enemy shields (locking shields against dissipation),
            // whereas continuous low-burst beams deal soft flux unless they carry high burst/EMP (e.g. Tachyon Lance).
            float fluxHardnessMult = 1.0f;
            if (!isBeam) {
                fluxHardnessMult = (dmgType == DamageType.KINETIC) ? 1.09f : 1.05f;
            } else if (!isStrike && burstDmg < dps * 1.35f) {
                fluxHardnessMult = 0.92f;
            }

            float empDps = 0f;
            float empBurst = 0f;
            if (derived != null) {
                empDps = Math.max(0f, derived.getEmpPerSecond());
                empBurst = Math.max(0f, derived.getEmpPerShot());
            } else if (w.getDamage() != null && w.getDamage().getFluxComponent() > 0f) {
                empBurst = w.getDamage().getFluxComponent();
                empDps = empBurst / Math.max(1.0f, w.getCooldown() > 0f ? w.getCooldown() : 2.0f);
            }

            float wAlpha = (burstDmg * typeMult * (isStrike ? 1.65f : 1.0f) * fluxHardnessMult + empBurst * 0.22f) * mountStatusMult;
            float wShortDot = ((dps * 0.75f + (burstDmg / 4.5f) * 0.25f) * typeMult * (isStrike ? 1.25f : 1.0f) * fluxHardnessMult
                    + empDps * 0.28f) * mountStatusMult;
            if (genFrac > 0.20f) {
                float sMult = (dmgType != null) ? Math.max(0.15f, dmgType.getShieldMult()) : 1.0f;
                float aMult = (dmgType != null) ? Math.max(0.15f, dmgType.getArmorMult()) : 1.0f;
                if (!isBeam) sMult *= 1.08f;
                shieldTypedSum += (wShortDot + empDps * 0.15f) * genFrac * sMult;
                armorTypedSum += (wShortDot + empDps * 0.22f) * genFrac * aMult;
                if (isMissile) {
                    arcingGenSum += wShortDot * genFrac;
                } else {
                    directGenSum += wShortDot * genFrac;
                    magTotalWeight += sizeW * genFrac;
                    if (isNonMissileRegenMag && magDepleted) {
                        magDepletedWeight += sizeW * genFrac;
                    }
                }
            }
            float cdRem = w.getCooldownRemaining();
            if (cdRem > 0.20f && !isPhaseShip) {
                float alphaReloadMult = clampVal(1.0f - (cdRem - 0.20f) / 4.8f, 0.42f, 1.0f);
                float shortReloadMult = clampVal(1.0f - Math.max(0f, cdRem - 0.65f) / 6.5f, 0.52f, 1.0f);
                wAlpha *= alphaReloadMult;
                wShortDot *= shortReloadMult;
            }

            float ammoEndurance = 1.0f;
            if (w.usesAmmo() && w.getAmmoPerSecond() <= 0f) {
                ammoEndurance = Math.min(0.75f, Math.max(0.35f, w.getAmmo() / 16f));
            }
            float wingmateFallbackSustain = usePerSectorFluxSustain ? 1.0f : 0.85f;
            float wSustainedDot = sustDps * typeMult * wingmateFallbackSustain * ammoEndurance * mountStatusMult;
            float wFluxSec = 0f;
            if (usePerSectorFluxSustain && !isMissile) {
                float baseFlux = (derived != null && derived.getSustainedFluxPerSecond() > 0f)
                        ? derived.getSustainedFluxPerSecond()
                        : (weaponSizeWeight(w.getSize()) * 45f);
                float pdFluxScale = (fireClass == FireClassification.POINT_DEFENSE) ? 0.30f : 1.0f;
                wFluxSec = baseFlux * pdFluxScale * mountStatusMult;
            }

            float beamMidMult = (isBeam && beamDropoffOnShip)
                    ? (0.35f + 0.65f * CombatPhysicsProfile.evaluateBeamDamageMultiplier(ship, w, range * 0.62f))
                    : 1.0f;
            float tacticalRange = (isBeam && beamDropoffOnShip)
                    ? CombatPhysicsProfile.resolveEffectiveTacticalBeamRange(ship, w)
                    : range;
            if (isBeam && beamDropoffOnShip && genFrac > 0.20f && wShortDot * genFrac > bestBeamScore) {
                bestBeamScore = wShortDot * genFrac;
                bestBeamWeapon = w;
                bestBeamMidMult = beamMidMult;
            }

            float arcFacingRel = normalizeAngle360(w.getArcFacing());
            if (isSquadronCraft) {
                arcFacingRel = normalizeAngle360(w.getArcFacing() + fighterHeadingDelta);
            }
            float rawArc = w.getArc();
            if (rawArc <= 0f) {
                rawArc = isStrike ? 90f : 210f;
            }

            WeaponSlotAPI slot = w.getSlot();
            boolean isTurret = (slot == null) || slot.isTurret();
            float slewPad = Math.min(32f, hullOmega * 1.15f + (isTurret ? 14f : 8f));
            float halfArc = Math.min(180f, rawArc * 0.5f + slewPad * 0.5f);
            float shoulderWidth = 20f;

            for (int s = 0; s < NUM_SECTORS; s++) {
                float sectorCenterRel = s * SECTOR_DEG;
                float angDist = Math.abs(shortestAngleDiffDeg(sectorCenterRel, arcFacingRel));
                if (angDist > halfArc + shoulderWidth) continue;

                float angularWeight = (angDist <= halfArc)
                        ? 1.0f
                        : (0.5f * (1.0f + CombatPhysicsProfile.fastCosDeg(((angDist - halfArc) / shoulderWidth) * 180f)));

                if (usePerSectorFluxSustain && wFluxSec > 0f) {
                    sectorFluxSec[s] += wFluxSec * angularWeight;
                }
                if (genFrac > 0f) {
                    float gw = angularWeight * genFrac * readiness;
                    float aContrib = wAlpha * gw * beamMidMult;
                    float shContrib = wShortDot * gw * beamMidMult;
                    float suContrib = wSustainedDot * gw * beamMidMult;
                    rawAlpha[s] += aContrib;
                    rawShort[s] += shContrib;
                    rawSustained[s] += suContrib;
                    if (isBeam && beamDropoffOnShip && rawBeamShort != null) {
                        rawBeamShort[s] += shContrib;
                    }
                    float effRange = tacticalRange * (0.72f + 0.28f * angularWeight);
                    rawAlphaRangeWeightedSum[s] += aContrib * effRange;
                    rawShortRangeWeightedSum[s] += shContrib * effRange;
                    rawSustRangeWeightedSum[s] += suContrib * effRange;
                    if (effRange > rawGenRange[s]) {
                        rawGenRange[s] = effRange;
                    }
                    boolean directFireCapable = (!isMissile && genFrac > 0.20f)
                            || (isMissile && tacticalRange <= directMissileCutoff);
                    if (directFireCapable && rawDirectRange != null && effRange > rawDirectRange[s]) {
                        rawDirectRange[s] = effRange;
                    }
                }
                if (pdFrac > 0f) {
                    float pw = angularWeight * pdFrac * readiness;
                    rawPd[s] += (dps * 0.8f + burstDmg * 0.2f) * pw;
                    float effPdRange = range * (0.75f + 0.25f * angularWeight);
                    if (effPdRange > rawPdRange[s]) {
                        rawPdRange[s] = effPdRange;
                    }
                }
                if (hybridFrac > 0f) {
                    float hw = angularWeight * hybridFrac * readiness;
                    rawHybrid[s] += (wShortDot * 0.75f + wAlpha * 0.25f) * hw;
                    float effHybridRange = range * (0.76f + 0.24f * angularWeight);
                    if (effHybridRange > rawHybridRange[s]) {
                        rawHybridRange[s] = effHybridRange;
                    }
                }
            }
        }
        // Spec 01 C2-INV-37: Per-bearing active-arc flux sustainability so symmetrical dual-broadside hulls
        // (Conquest/Onslaught) are judged by the single broadside bearing on target, never summing opposite broadsides!
        if (usePerSectorFluxSustain) {
            for (int s = 0; s < NUM_SECTORS; s++) {
                float secFlux = sectorFluxSec[s];
                float secSustain = (isPhaseShip || secFlux <= 1f)
                        ? 1.0f
                        : clampVal(shipDissipation / secFlux, 0.35f, 1.0f);
                rawSustained[s] *= secSustain;
                rawSustRangeWeightedSum[s] *= secSustain;
            }
        }
        if (rose != null) {
            if (beamDropoffOnShip && bestBeamWeapon != null) {
                rose.hasActiveBeamDropoff = true;
                rose.representativeBeamWeapon = bestBeamWeapon;
                rose.beamBakedMidMult = bestBeamMidMult;
            }
            float typedTotal = shieldTypedSum + armorTypedSum;
            if (typedTotal > 1f) {
                rose.antiShieldShare = clampVal(shieldTypedSum / typedTotal, 0.15f, 0.85f);
                rose.antiArmorShare = clampVal(armorTypedSum / typedTotal, 0.15f, 0.85f);
            } else {
                rose.antiShieldShare = 0.5f;
                rose.antiArmorShare = 0.5f;
            }
            rose.magazineReloadingRatio = (magTotalWeight > 0.1f)
                    ? clampVal(magDepletedWeight / magTotalWeight, 0f, 1f)
                    : 0f;
            float totalModeSum = directGenSum + arcingGenSum;
            rose.directFireFraction = isSquadronCraft
                    ? 0f
                    : ((totalModeSum > 1f) ? clampVal(directGenSum / totalModeSum, 0f, 1f) : 1f);
        }
    }

    private static void accumulateShipFighterWingSectors(
            ShipFirepowerRose rose,
            ShipAPI ship,
            float readiness,
            float[] rawAlpha,
            float[] rawShort,
            float[] rawSustained,
            float[] rawPd,
            float[] rawGenRange,
            float[] rawSustRangeWeightedSum,
            float[] rawShortRangeWeightedSum,
            float[] rawAlphaRangeWeightedSum,
            float[] rawDirectRange,
            float[] rawPdRange) {
        if (ship.isFighter() && ship.getWing() != null && ship.getWing().getWingMembers() != null) {
            List<ShipAPI> wingmates = ship.getWing().getWingMembers();
            int extraAliveWithWeapons = 0;
            int extraAliveTotal = 0;
            for (int i = 0, n = wingmates.size(); i < n; i++) {
                ShipAPI wm = wingmates.get(i);
                if (wm == null || wm == ship || !wm.isAlive() || wm.isHulk() || wm.isExpired()) continue;
                extraAliveTotal++;
                List<WeaponAPI> wmWeapons = wm.getAllWeapons();
                if (wmWeapons != null && !wmWeapons.isEmpty()) {
                    extraAliveWithWeapons++;
                    accumulateShipDirectWeaponSectors(
                            null, wm, wmWeapons, wm.isPhased(), readiness * 0.88f, -1f,
                            rawAlpha, rawShort, rawSustained, rawPd, SCRATCH_RAW_HYBRID,
                            rawGenRange, rawSustRangeWeightedSum, rawShortRangeWeightedSum, rawAlphaRangeWeightedSum,
                            rawDirectRange, rawPdRange, SCRATCH_RAW_HYBRID_RANGE, null, null);
                }
            }
            int extraUnmodeled = Math.max(0, extraAliveTotal - extraAliveWithWeapons);
            if (extraUnmodeled > 0) {
                float mult = 1.0f + extraUnmodeled * 0.85f;
                for (int s = 0; s < NUM_SECTORS; s++) {
                    rawAlpha[s] *= mult;
                    rawShort[s] *= mult;
                    rawSustained[s] *= mult;
                    rawPd[s] *= mult;
                    rawAlphaRangeWeightedSum[s] *= mult;
                    rawShortRangeWeightedSum[s] *= mult;
                    rawSustRangeWeightedSum[s] *= mult;
                }
            }
        } else if (!ship.isFighter() && !hasAnyUsableCombatWeapon(ship)) {
            List<com.fs.starfarer.api.combat.FighterWingAPI> wings = ship.getAllWings();
            int bays = ship.getNumFighterBays();
            if (wings != null && !wings.isEmpty()) {
                for (com.fs.starfarer.api.combat.FighterWingAPI wing : wings) {
                    if (wing == null || wing.getSpec() == null) continue;
                    // Spec 01 C2-INV-37: Skip airborne wings already represented by their own live squadron rose
                    // in rosesByShipId so evaluatePoint never double-counts an unarmed carrier's airborne wings!
                    ShipAPI liveLeader = resolveAliveWingLeader(wing);
                    if (liveLeader != null && liveLeader.getId() != null && rosesByShipId.containsKey(liveLeader.getId())) {
                        continue;
                    }
                    float wingLiveFrac = computeSingleWingLiveFraction(wing, false);
                    if (wingLiveFrac <= 0.01f) continue;

                    com.fs.starfarer.api.loading.FighterWingSpecAPI wSpec = wing.getSpec();
                    boolean isBomberOrAssault = wSpec.isBomber() || wSpec.isAssault();
                    boolean isInterceptorOrSupport = wSpec.isInterceptor() || wSpec.isSupport();
                    List<ShipAPI> wMembers = wing.getWingMembers();
                    float wingDirX = 0f;
                    float wingDirY = 0f;
                    if (wMembers != null && !wMembers.isEmpty()) {
                        for (ShipAPI fm : wMembers) {
                            if (fm != null && fm.isAlive() && !fm.isHulk() && fm.getLocation() != null && ship.getLocation() != null) {
                                wingDirX += (fm.getLocation().x - ship.getLocation().x);
                                wingDirY += (fm.getLocation().y - ship.getLocation().y);
                            }
                        }
                    }
                    float wingLiveRatio = wingLiveFrac * readiness;
                    boolean wingTetheredZero = VoidstrikeCoordinator.isWingTetheredZeroRange(ship, wing);
                    float effWingEngage = VoidstrikeCoordinator.resolveEffectiveWingEngagementRange(ship, wing);
                    float fScale = CombatPhysicsProfile.getFighterRangeScale(null);
                    float wingRange = wingTetheredZero
                            ? Math.max(420f, CombatPhysicsProfile.resolvePhysicalHullRadius(ship) + 300f)
                            : clampVal(effWingEngage * 0.72f, 1100f, 2400f * fScale);

                    float wingAlpha = (isBomberOrAssault ? 360f : 140f) * wingLiveRatio;
                    float wingShort = (isBomberOrAssault ? 220f : 135f) * wingLiveRatio;
                    float wingSust = (isBomberOrAssault ? 155f : 120f) * wingLiveRatio;
                    float wingPd = (isInterceptorOrSupport ? 190f : 65f) * wingLiveRatio;

                    float wingBearingRel = 0f;
                    float dirLen = (float) Math.sqrt(wingDirX * wingDirX + wingDirY * wingDirY);
                    if (dirLen > 120f) {
                        float worldAng = normalizeAngle360(CombatPhysicsProfile.fastAtan2Deg(wingDirY, wingDirX));
                        wingBearingRel = normalizeAngle360(worldAng - rose.smoothedFacingDeg);
                    }

                    for (int s = 0; s < NUM_SECTORS; s++) {
                        float sectorCenterRel = s * SECTOR_DEG;
                        float angDist = Math.abs(shortestAngleDiffDeg(sectorCenterRel, wingBearingRel));
                        float dirBoost = (angDist <= 75f)
                                ? (0.55f + 0.45f * CombatPhysicsProfile.fastCosDeg((angDist / 75f) * 90f))
                                : 0.55f;
                        float aAdd = wingAlpha * dirBoost;
                        float shAdd = wingShort * dirBoost;
                        float suAdd = wingSust * dirBoost;
                        float effWingR = wingRange * (0.78f + 0.22f * dirBoost);
                        rawAlpha[s] += aAdd;
                        rawShort[s] += shAdd;
                        rawSustained[s] += suAdd;
                        rawAlphaRangeWeightedSum[s] += aAdd * effWingR;
                        rawShortRangeWeightedSum[s] += shAdd * effWingR;
                        rawSustRangeWeightedSum[s] += suAdd * effWingR;
                        if (wingRange * dirBoost > rawGenRange[s]) {
                            rawGenRange[s] = effWingR;
                        }
                        if (wingPd > 0f) {
                            rawPd[s] += wingPd * dirBoost;
                            float pdR = Math.min(1350f * fScale, wingRange * 0.65f);
                            if (pdR > rawPdRange[s]) {
                                rawPdRange[s] = pdR;
                            }
                        }
                    }
                }
            } else if (bays > 0) {
                float fScale = CombatPhysicsProfile.getFighterRangeScale(null);
                float wingRange = 1750f * fScale;
                float bayPdRange = 1100f * Math.max(1.0f, fScale * 0.70f);
                for (int s = 0; s < NUM_SECTORS; s++) {
                    float aAdd = bays * 210f * readiness;
                    float shAdd = bays * 145f * readiness;
                    float suAdd = bays * 115f * readiness;
                    rawAlpha[s] += aAdd;
                    rawShort[s] += shAdd;
                    rawSustained[s] += suAdd;
                    rawPd[s] += bays * 95f * readiness;
                    rawAlphaRangeWeightedSum[s] += aAdd * wingRange;
                    rawShortRangeWeightedSum[s] += shAdd * wingRange;
                    rawSustRangeWeightedSum[s] += suAdd * wingRange;
                    if (wingRange > rawGenRange[s]) rawGenRange[s] = wingRange;
                    if (bayPdRange > rawPdRange[s]) rawPdRange[s] = bayPdRange;
                }
            }
        }
    }

    private static void applySectorEmaAndUpdateRosePeaks(
            ShipFirepowerRose rose,
            float dt,
            boolean overloadedOrVenting,
            float ovldVentRemaining,
            float[] rawAlpha,
            float[] rawShort,
            float[] rawSustained,
            float[] rawPd,
            float[] rawHybrid,
            float[] rawGenRange,
            float[] rawSustRangeWeightedSum,
            float[] rawShortRangeWeightedSum,
            float[] rawAlphaRangeWeightedSum,
            float[] rawDirectRange,
            float[] rawPdRange,
            float[] rawHybridRange,
            float[] rawBeamShort) {
        float[] rawSustRange = SCRATCH_RAW_SUST_RANGE;
        float[] rawShortRange = SCRATCH_RAW_SHORT_RANGE;
        float[] rawAlphaRange = SCRATCH_RAW_ALPHA_RANGE;
        for (int s = 0; s < NUM_SECTORS; s++) {
            float maxR = rawGenRange[s];
            rawSustRange[s] = (rawSustained[s] > 1f)
                    ? (rawSustRangeWeightedSum[s] / rawSustained[s])
                    : maxR;
            rawShortRange[s] = (rawShort[s] > 1f)
                    ? (rawShortRangeWeightedSum[s] / rawShort[s])
                    : maxR;
            rawAlphaRange[s] = (rawAlpha[s] > 1f)
                    ? (rawAlphaRangeWeightedSum[s] / rawAlpha[s])
                    : rawShortRange[s];
        }

        float alphaRise = Math.min(1.0f, dt / (TAU_RISE + dt));
        float alphaFall = (overloadedOrVenting && ovldVentRemaining > 0.6f)
                ? Math.min(1.0f, dt / (TAU_VENT_DROP + dt))
                : Math.min(1.0f, dt / (TAU_FALL + dt));

        float peakShort = 1f;
        float peakAlpha = 1f;
        float peakSust = 1f;
        float peakHyb = 0f;
        float maxGenR = 300f;
        float maxDirectR = 0f;
        float maxPdR = 200f;
        float maxHybR = 200f;

        for (int s = 0; s < NUM_SECTORS; s++) {
            float rawBShare = (rawBeamShort != null && rawShort[s] > 1f)
                    ? clampVal(rawBeamShort[s] / rawShort[s], 0f, 1f)
                    : 0f;
            if (!rose.initialized) {
                rose.alpha[s] = rawAlpha[s];
                rose.shortDot[s] = rawShort[s];
                rose.sustainedDot[s] = rawSustained[s];
                rose.pdScore[s] = rawPd[s];
                rose.hybridScore[s] = rawHybrid[s];
                rose.generalRange[s] = rawGenRange[s];
                rose.sustainedRange[s] = rawSustRange[s];
                rose.shortRange[s] = rawShortRange[s];
                rose.alphaRange[s] = rawAlphaRange[s];
                rose.directFireRange[s] = rawDirectRange[s];
                rose.pdRange[s] = rawPdRange[s];
                rose.hybridRange[s] = rawHybridRange[s];
                rose.beamShare[s] = rawBShare;
            } else {
                rose.alpha[s] = blendAsymmetric(rose.alpha[s], rawAlpha[s], alphaRise, alphaFall);
                rose.shortDot[s] = blendAsymmetric(rose.shortDot[s], rawShort[s], alphaRise, alphaFall);
                rose.sustainedDot[s] = blendAsymmetric(rose.sustainedDot[s], rawSustained[s], alphaRise, alphaFall);
                rose.pdScore[s] = blendAsymmetric(rose.pdScore[s], rawPd[s], alphaRise, alphaFall);
                rose.hybridScore[s] = blendAsymmetric(rose.hybridScore[s], rawHybrid[s], alphaRise, alphaFall);
                rose.generalRange[s] = blendAsymmetric(rose.generalRange[s], rawGenRange[s], alphaRise, alphaFall * 0.7f);
                rose.sustainedRange[s] = blendAsymmetric(rose.sustainedRange[s], rawSustRange[s], alphaRise, alphaFall * 0.7f);
                rose.shortRange[s] = blendAsymmetric(rose.shortRange[s], rawShortRange[s], alphaRise, alphaFall * 0.7f);
                rose.alphaRange[s] = blendAsymmetric(rose.alphaRange[s], rawAlphaRange[s], alphaRise, alphaFall * 0.7f);
                rose.directFireRange[s] = blendAsymmetric(rose.directFireRange[s], rawDirectRange[s], alphaRise, alphaFall * 0.7f);
                rose.pdRange[s] = blendAsymmetric(rose.pdRange[s], rawPdRange[s], alphaRise, alphaFall * 0.7f);
                rose.hybridRange[s] = blendAsymmetric(rose.hybridRange[s], rawHybridRange[s], alphaRise, alphaFall * 0.7f);
                rose.beamShare[s] = rawBShare;
            }

            if (rose.shortDot[s] > peakShort) peakShort = rose.shortDot[s];
            if (rose.alpha[s] > peakAlpha) peakAlpha = rose.alpha[s];
            if (rose.sustainedDot[s] > peakSust) peakSust = rose.sustainedDot[s];
            if (rose.hybridScore[s] > peakHyb) peakHyb = rose.hybridScore[s];
            if (rose.generalRange[s] > maxGenR) maxGenR = rose.generalRange[s];
            if (rose.directFireRange[s] > maxDirectR) maxDirectR = rose.directFireRange[s];
            if (rose.pdRange[s] > maxPdR) maxPdR = rose.pdRange[s];
            if (rose.hybridRange[s] > maxHybR) maxHybR = rose.hybridRange[s];
        }

        rose.peakSectorShortDot = peakShort;
        rose.peakSectorAlpha = peakAlpha;
        rose.peakSectorSustained = peakSust;
        rose.peakSectorHybrid = peakHyb;
        rose.maxGeneralRange = maxGenR;
        rose.maxDirectFireRange = maxDirectR;
        rose.maxPdRange = maxPdR;
        rose.maxHybridRange = maxHybR;
        float compositePotentialDmg = peakShort * 0.45f + peakSust * 0.30f + (peakAlpha * 0.35f) * 0.25f;
        rose.potentialDamageWeight = clampVal(0.38f + 0.62f * (float) Math.sqrt(compositePotentialDmg / 950f), 0.38f, 1.32f);
        rose.initialized = true;
    }

    /**
     * Evaluates overlapping weapon arcs and directional crossfire (L-shaped / U-shaped cordons)
     * at a candidate world point P(x, y) from the perspective of observerSide (0 = player, 1 = enemy).
     */
    public static PointFirepowerEval evaluatePoint(
            CombatEngineAPI engine,
            int observerSide,
            Vector2f point,
            float friendlyShieldArcDeg) {

        PointFirepowerEval eval = new PointFirepowerEval();
        if (engine == null || point == null) return eval;

        float dirSumX = 0f;
        float dirSumY = 0f;
        float totalDirWeight = 0f;

        // Precollect active division solid hull-core occlusion disks so direct-fire non-missile guns stacked
        // directly behind a friendly division's hull mass are realistically attenuated (missiles & strike craft arc over!).
        float[] occCx = SCRATCH_OCC_CX;
        float[] occCy = SCRATCH_OCC_CY;
        float[] occRad = SCRATCH_OCC_RAD;
        int[] occSide = SCRATCH_OCC_SIDE;
        int occCount = populateHullOcclusionDisks(occCx, occCy, occRad, occSide);

        for (ShipFirepowerRose rose : rosesByShipId.values()) {
            ShipAPI s = rose.ship;
            if (s == null) continue;
            if ((!s.isAlive() || s.isHulk() || s.isExpired()) && s.isFighter() && s.getWing() != null) {
                ShipAPI nextLeader = resolveAliveWingLeader(s.getWing());
                if (nextLeader != null) {
                    rose.ship = nextLeader;
                    s = nextLeader;
                }
            }
            if (!s.isAlive() || s.isHulk() || s.isExpired()) continue;

            int unitSide = s.getOwner();
            boolean isFriendly = (unitSide == observerSide);
            if (!isFriendly && !OtcAI.isShipVisibleToSide(engine, observerSide, s)) {
                continue;
            }

            Vector2f sLoc = (s.isFighter() && s.getWing() != null)
                    ? resolveSquadronLiveCentroid(s.getWing(), s, SCRATCH_EVAL_SQ_CENTROID)
                    : s.getLocation();
            if (sLoc == null) continue;
            float dx = point.x - sLoc.x;
            float dy = point.y - sLoc.y;
            float dist = (float) Math.sqrt(dx * dx + dy * dy);
            float maxCheckRange = rose.maxGeneralRange + 320f;
            if (dist > maxCheckRange) continue;

            float worldAngleShipToPoint = (dist > 1f)
                    ? normalizeAngle360(CombatPhysicsProfile.fastAtan2Deg(dy, dx))
                    : rose.smoothedFacingDeg;
            float relAngle = normalizeAngle360(worldAngleShipToPoint - rose.smoothedFacingDeg);

            float sectorReach = ShipFirepowerRose.sampleRangeArrayAtRelAngle(rose.generalRange, relAngle);
            float alphaReach = ShipFirepowerRose.sampleRangeArrayAtRelAngle(rose.alphaRange, relAngle);
            float shortReach = ShipFirepowerRose.sampleRangeArrayAtRelAngle(rose.shortRange, relAngle);
            float sustReach = ShipFirepowerRose.sampleRangeArrayAtRelAngle(rose.sustainedRange, relAngle);
            if (alphaReach <= 50f) alphaReach = sectorReach;
            if (shortReach <= 50f) shortReach = sectorReach;
            if (sustReach <= 50f) sustReach = sectorReach;
            float pdReach = ShipFirepowerRose.sampleRangeArrayAtRelAngle(rose.pdRange, relAngle);

            // Range-band stratified envelopes (F1): short-range torpedoes/HMGs peak inside alphaRange/shortRange
            // instead of leaking out to the ship's longest standoff weapon (generalRange)!
            float alphaFactor = computeHorizonRangeFactor(dist, alphaReach, 220f);
            float shortFactor = computeHorizonRangeFactor(dist, shortReach, 240f);
            float sustFactor = computeHorizonRangeFactor(dist, sustReach, 240f);

            // Friendly-hull line-of-fire occlusion (F3): only direct-fire non-missile guns on warships are attenuated
            // when a same-side division's solid hull core sits squarely between the shooter and target point!
            float losMult = 1.0f;
            if ((alphaFactor > 0f || shortFactor > 0f || sustFactor > 0f)
                    && !s.isFighter()
                    && rose.directFireFraction > 0.08f
                    && dist > 380f
                    && occCount > 0) {
                float invDist = 1.0f / dist;
                float rux = dx * invDist;
                float ruy = dy * invDist;
                float maxBlock = 0f;
                for (int oi = 0; oi < occCount; oi++) {
                    if (occSide[oi] != unitSide) continue;
                    float bx = occCx[oi] - sLoc.x;
                    float by = occCy[oi] - sLoc.y;
                    float proj = bx * rux + by * ruy;
                    float bRad = occRad[oi];
                    // Skip the shooter's own local division neighborhood (proj <= bRad + 95f) and blockers past target
                    if (proj <= bRad + 95f || proj >= dist - 95f) continue;
                    float perp = Math.abs(bx * ruy - by * rux);
                    if (perp < bRad) {
                        float block = 1.0f - (perp / bRad);
                        if (block > maxBlock) maxBlock = block;
                    }
                }
                if (maxBlock > 0.02f) {
                    losMult = 1.0f - 0.44f * rose.directFireFraction * maxBlock;
                }
            }

            // Remove the 0.55f visual sector floor from updateSingleShipRose when a ship is overloaded/venting
            // (or severely flux-capped) so evaluatePoint does not project 55% phantom danger from incapacitated hulls.
            float readinessMult = (rose.liveReadinessMult < 0.55f)
                    ? clampVal(rose.liveReadinessMult / 0.55f, 0f, 1.0f)
                    : 1.0f;
            FluxTrackerAPI sFt = s.getFluxTracker();
            if (sFt != null && sFt.isOverloadedOrVenting()) {
                float ovldRem = Math.max(sFt.getOverloadTimeRemaining(), sFt.getTimeToVent());
                if (ovldRem > 0.6f || ovldRem <= 0f) {
                    readinessMult = Math.min(readinessMult, 0.04f / 0.55f);
                }
            }
            // Spec 01 C2-INV-37: Live-distance beam dropoff rescale (exact 1.0f when beam dropoff is inactive)
            float beamDistScale = resolveRoseLiveBeamScale(rose, relAngle, dist);
            float effMult = losMult * readinessMult * beamDistScale;

            if (isFriendly) {
                if (shortFactor > 0f || sustFactor > 0f) {
                    eval.friendlyShortDot += ShipFirepowerRose.sampleArrayAtRelAngle(rose.shortDot, relAngle) * shortFactor * effMult;
                    eval.friendlySustainedDot += ShipFirepowerRose.sampleArrayAtRelAngle(rose.sustainedDot, relAngle) * sustFactor * effMult;
                }
            } else {
                if (alphaFactor > 0f || shortFactor > 0f || sustFactor > 0f) {
                    float a = ShipFirepowerRose.sampleArrayAtRelAngle(rose.alpha, relAngle) * alphaFactor * effMult;
                    float sh = ShipFirepowerRose.sampleArrayAtRelAngle(rose.shortDot, relAngle) * shortFactor * effMult;
                    float su = ShipFirepowerRose.sampleArrayAtRelAngle(rose.sustainedDot, relAngle) * sustFactor * effMult;

                    eval.incomingAlpha += a;
                    eval.incomingShortDot += sh;
                    eval.incomingSustainedDot += su;

                    // Direction from point P toward the threatening enemy WARSHIP (-dx, -dy):
                    // Exclude fighters (!s.isFighter()) from octantThreat / cordonIndex so enemy interceptors buzzing
                    // behind a division's stern never fake a 180-deg warship crossfire pocket!
                    float w = sh + a * 0.35f;
                    if (!s.isFighter() && w > 1f && dist > 1f) {
                        float ux = -dx / dist;
                        float uy = -dy / dist;
                        dirSumX += ux * w;
                        dirSumY += uy * w;
                        totalDirWeight += w;

                        float threatBearing = normalizeAngle360(CombatPhysicsProfile.fastAtan2Deg(uy, ux));
                        int oct = ((int) Math.floor(((threatBearing + 22.5f) % 360f) / 45f)) & 7;
                        eval.octantThreat[oct] += w;
                    }
                }
                if (pdReach > 50f && dist <= pdReach + 120f) {
                    float pdFactor = (dist <= pdReach) ? 1.0f : Math.max(0f, 1.0f - (dist - pdReach) / 120f);
                    eval.incomingPd += ShipFirepowerRose.sampleArrayAtRelAngle(rose.pdScore, relAngle) * pdFactor * readinessMult;
                }
                float hybridReach = ShipFirepowerRose.sampleRangeArrayAtRelAngle(rose.hybridRange, relAngle);
                if (hybridReach > 50f && dist <= hybridReach + 180f) {
                    float hybFactor = (dist <= hybridReach) ? 1.0f : Math.max(0f, 1.0f - (dist - hybridReach) / 180f);
                    eval.incomingHybrid += ShipFirepowerRose.sampleArrayAtRelAngle(rose.hybridScore, relAngle) * hybFactor * readinessMult;
                }
            }
        }

        // Compute L-Shaped and U-Shaped Cordon Index from directional threat distribution
        if (totalDirWeight > 10f) {
            float netLen = (float) Math.sqrt(dirSumX * dirSumX + dirSumY * dirSumY);
            if (netLen > 1e-3f) {
                eval.threatDirX = dirSumX / netLen;
                eval.threatDirY = dirSumY / netLen;
            }
            float coherence = Math.max(0f, Math.min(1f, netLen / totalDirWeight));
            float rawDispersion = 1.0f - coherence;

            // Measure angular span across significant threat octants (>= 14% of total incoming fire and >= 45 threat)
            float sigThreshold = Math.max(45f, totalDirWeight * 0.14f);
            int sigCount = 0;
            float maxPairAngle = 0f;
            for (int i = 0; i < 8; i++) {
                if (eval.octantThreat[i] >= sigThreshold) {
                    sigCount++;
                    for (int j = i + 1; j < 8; j++) {
                        if (eval.octantThreat[j] >= sigThreshold) {
                            float ang = Math.abs(shortestAngleDiffDeg(i * 45f, j * 45f));
                            if (ang > maxPairAngle) {
                                maxPairAngle = ang;
                            }
                        }
                    }
                }
            }
            eval.activeThreatOctants = sigCount;
            eval.angularSpreadDeg = maxPairAngle;

            // Combine vector incoherence with angular spread:
            //  - 0 deg (single front): cordonIndex ~ 0.0
            //  - 90 deg (L-shaped crossfire): maxPairAngle = 90, rawDispersion ~ 0.29 -> cordonIndex ~ 0.45
            //  - 135-180 deg (U-shaped pocket): maxPairAngle >= 135, rawDispersion >= 0.55 -> cordonIndex ~ 0.75-1.0
            float spreadFactor = Math.max(0f, Math.min(1f, (maxPairAngle - 40f) / 115f));
            eval.cordonIndex = Math.max(0f, Math.min(1f, rawDispersion * 0.85f + spreadFactor * 0.55f));
        }

        // Narrow front shields (like Hammerhead's 90-deg front shield) suffer much higher crossfire vulnerability
        // when angularSpreadDeg exceeds their shield arc!
        float clampedShieldArc = Math.max(60f, Math.min(360f, friendlyShieldArcDeg));
        float shieldVuln = 1.0f + Math.max(0f, (240f - clampedShieldArc) / 150f);
        float baseThreat = eval.incomingShortDot * 0.68f + eval.incomingAlpha * 0.32f;
        eval.effectiveDanger = baseThreat * (1.0f + 1.80f * eval.cordonIndex * shieldVuln);

        return eval;
    }

    /**
     * Updates a division's live firepower & crossfire cordon telemetry at its current centroid.
     */
    public static void updateDivisionFirepowerTelemetry(CombatEngineAPI engine, DivisionState div) {
        float evalNow = (engine != null) ? engine.getTotalElapsedTime(false) : -1f;
        updateDivisionFirepowerTelemetryInternal(engine, div, evalNow);
    }

    private static void updateDivisionFirepowerTelemetryInternal(
            CombatEngineAPI engine,
            DivisionState div,
            float evalNow) {
        if (div == null || !div.isCombatEffective()) return;
        float emaDt = resolveChannelEmaDt(evalNow, div, lastFirepowerEmaTimeByDiv);
        float avgShieldArc = computeDivisionAvgShieldArc(div);
        PointFirepowerEval eval = evaluatePoint(engine, div.side, div.centroid, avgShieldArc);

        div.incomingAlphaThreat = eval.incomingAlpha;
        div.incomingShortDotThreat = eval.incomingShortDot;
        div.incomingSustainedDotThreat = eval.incomingSustainedDot;
        div.incomingPdThreat = eval.incomingPd;
        div.incomingHybridThreat = eval.incomingHybrid;
        div.crossfireCordonIndex = eval.cordonIndex;

        boolean isLightOrDestroyerDiv = div.archetype != null
                && (div.archetype.isLightSkirmisherArchetype() || div.archetype.isDestroyerArchetype());
        float dangerScore = eval.effectiveDanger;
        if (isLightOrDestroyerDiv && (eval.incomingHybrid > 0f || eval.incomingPd > 0f)) {
            // Hybrid weapons (Large/Medium Flak, Devastator, Dual Flak, HMG, Paladin PD) are especially
            // lethal to Frigates and Destroyers at close range!
            dangerScore += eval.incomingHybrid * 0.65f + eval.incomingPd * 0.25f;
        }

        // Asymmetric smoothing on division danger score (dt-normalized to 0.50s canonical C2 cadence)
        if (div.smoothedDangerScore <= 0f) {
            div.smoothedDangerScore = dangerScore;
        } else if (dangerScore >= div.smoothedDangerScore) {
            float alphaRise = scaleEmaWeightForDt(0.45f, emaDt);
            div.smoothedDangerScore = div.smoothedDangerScore * (1.0f - alphaRise) + dangerScore * alphaRise;
        } else {
            float alphaFall = scaleEmaWeightForDt(0.20f, emaDt);
            div.smoothedDangerScore = div.smoothedDangerScore * (1.0f - alphaFall) + dangerScore * alphaFall;
        }

        // Items A, B & C: Compute live division firepower (discounting disabled/reloading/empty weapons, phase-exempt)
        // and Effective-Firepower-in-Range Uptime (how much of our ready firepower actually has a visible enemy in range & arc
        // vs how much enemy firepower currently has our ships in range & arc).
        updateDivisionFirepowerUptimeTelemetry(engine, div, emaDt);
    }

    public static ShipFirepowerRose getShipRose(ShipAPI ship) {
        return (ship != null && ship.getId() != null) ? rosesByShipId.get(ship.getId()) : null;
    }

    /**
     * Computes a ship's current Lanchester TSF (Time x Space x Firepower) combat power in FP-equivalent units:
     *  - Firepower (F): Live ready weapon sustained + alpha + strike-craft ordnance (discounting disabled, empty,
     *    reloading, or flux-saturated mounts; phase ships preserve latent threat).
     *  - Space (S): Live Effective HP (Shield HP + remaining flux headroom + Armor HP + Hull HP) scaled by actual
     *    weapon reach authority so longer-ranged ships reflect their Space envelope advantage.
     *  - Time (T): Mobility / maneuver initiative factor (discounted when overloaded, venting, or flamed out).
     *  - Synthesized multiplicatively via Lanchester's Square Law: sqrt(F * S) * T.
     */
    public static float computeEffectiveShipCombatPower(ShipAPI ship) {
        if (ship == null || !ship.isAlive() || ship.isHulk()) return 0f;
        ShipFirepowerRose rose = getShipRose(ship);
        if (rose != null && rose.shipFlagsInitialized && rose.cachedCombatPower >= 0f) {
            float curFlux = ship.getFluxLevel();
            float curHull = ship.getHullLevel();
            boolean curOvl = ship.getFluxTracker() != null && ship.getFluxTracker().isOverloadedOrVenting();
            if (curOvl == rose.cachedPowerOvl
                    && Math.abs(curFlux - rose.cachedPowerFlux) < 0.03f
                    && Math.abs(curHull - rose.cachedPowerHull) < 0.03f) {
                return rose.cachedCombatPower;
            }
            float updated = computeEffectiveShipCombatPowerUncached(ship, rose, ship.getAllWeapons());
            rose.cachedCombatPower = updated;
            rose.cachedPowerFlux = curFlux;
            rose.cachedPowerHull = curHull;
            rose.cachedPowerOvl = curOvl;
            return updated;
        }
        return computeEffectiveShipCombatPowerUncached(ship, rose, ship.getAllWeapons());
    }

    private static final float TSF_DETAILED_FP_DIVISOR = 27.5f;
    private static final float TSF_DETAILED_EHP_DIVISOR = 2050f;
    private static final float TSF_FIGHTER_BAY_SCORE = 240f;

    /**
     * Spec 01 C2-INV-24: Computes flux-sustained, simultaneous-bearing physical firepower units on the ~[2..90] TSF
     * scale for multi-weapon / carrier warships, discounting infinite-flux gun summation by actual ship dissipation +
     * flux-buffer capacity, finite missile endurance, and best-hemisphere simultaneous arc bearing.
     */
    private static float computeSustainedPhysicalFirepowerUnits(
            ShipAPI ship,
            List<WeaponAPI> wList,
            boolean maxCapacityOnly) {
        if (ship == null) return 2.0f;
        boolean isPhaseShip = ShipCapabilityProfile.hasTruePhaseCloak(ship);
        FluxTrackerAPI ft = ship.getFluxTracker();
        if (!maxCapacityOnly && ft != null && ft.isOverloadedOrVenting()) {
            return 0.5f;
        }
        float fluxMult = 1.0f;
        if (!maxCapacityOnly && !isPhaseShip && ship.getFluxLevel() > 0.72f) {
            fluxMult = clampVal(1.0f - (ship.getFluxLevel() - 0.72f) * 2.4f, 0.22f, 1.0f);
        }

        float gunScoreTotal = 0f;
        float qBow = 0f, qStbd = 0f, qStern = 0f, qPort = 0f;
        float missileScoreTotal = 0f;
        if (wList != null) {
            for (int i = 0, n = wList.size(); i < n; i++) {
                WeaponAPI w = wList.get(i);
                if (!isUsableCombatWeapon(w) || w.isPermanentlyDisabled()) continue;
                if (w.usesAmmo() && w.getMaxAmmo() <= 0 && w.getAmmo() <= 0) continue;
                if (!maxCapacityOnly) {
                    if (w.isDisabled()) continue;
                    if (w.usesAmmo() && w.getAmmo() <= 0) continue;
                }
                if (w.getRange() <= 50f) continue;

                float wScore = computeWeaponBaseAntiShipScore(w);
                if (!maxCapacityOnly && !isPhaseShip) {
                    float cdRem = w.getCooldownRemaining();
                    if (cdRem > 0.20f) {
                        wScore *= clampVal(1.0f - (cdRem - 0.20f) / 5.2f, 0.15f, 1.0f);
                    }
                }
                boolean isMissile = w.getType() == WeaponAPI.WeaponType.MISSILE;
                if (isMissile) {
                    float endurance = 0.85f;
                    if (w.usesAmmo() && w.getAmmoPerSecond() <= 0f) {
                        DerivedWeaponStatsAPI ds = w.getDerivedStats();
                        float perShot = (ds != null && ds.getDamagePerShot() > 0f) ? ds.getDamagePerShot() : 250f;
                        float burst = (ds != null && ds.getBurstDamage() > perShot) ? ds.getBurstDamage() : perShot;
                        int capAmmo = maxCapacityOnly ? Math.max(1, w.getMaxAmmo()) : Math.max(0, w.getAmmo());
                        float totDmg = capAmmo * perShot;
                        endurance = clampVal(0.42f + 0.43f * (totDmg / Math.max(2400f, burst * 14f)), 0.45f, 0.85f);
                    }
                    missileScoreTotal += wScore * endurance;
                } else {
                    gunScoreTotal += wScore;
                    float arc = w.getArc();
                    if (arc <= 0f || arc >= 310f) {
                        qBow += wScore;
                        qStbd += wScore;
                        qStern += wScore;
                        qPort += wScore;
                    } else {
                        float halfArc = arc * 0.5f + 22f;
                        float af = w.getArcFacing();
                        if (Math.abs(shortestAngleDiffDeg(af, 0f)) <= halfArc) qBow += wScore;
                        if (Math.abs(shortestAngleDiffDeg(af, -90f)) <= halfArc) qStbd += wScore;
                        if (Math.abs(shortestAngleDiffDeg(af, 180f)) <= halfArc) qStern += wScore;
                        if (Math.abs(shortestAngleDiffDeg(af, 90f)) <= halfArc) qPort += wScore;
                    }
                }
            }
        }

        float bestQuadGun = Math.max(Math.max(qBow, qStern), Math.max(qStbd, qPort));
        float bearingGunScore = (gunScoreTotal > 0f)
                ? (0.68f * bestQuadGun + 0.32f * gunScoreTotal)
                : 0f;

        float fluxSustainMult = 1.0f;
        if (!isPhaseShip && bearingGunScore > 1f) {
            float gunFluxSec = resolveCachedWeaponFluxPerSec(ship);
            if (gunFluxSec > 5f) {
                com.fs.starfarer.api.combat.MutableShipStatsAPI ms = ship.getMutableStats();
                float maxFlx = (ft != null && ft.getMaxFlux() > 1f)
                        ? ft.getMaxFlux()
                        : ((ship.getHullSpec() != null && ship.getHullSpec().getFluxCapacity() > 1f)
                                ? ship.getHullSpec().getFluxCapacity() : 5000f);
                float diss = (ms != null && ms.getFluxDissipation() != null && ms.getFluxDissipation().getModifiedValue() > 1f)
                        ? ms.getFluxDissipation().getModifiedValue()
                        : ((ship.getHullSpec() != null && ship.getHullSpec().getFluxDissipation() > 1f)
                                ? ship.getHullSpec().getFluxDissipation() : (maxFlx * 0.05f));
                float fluxSupply = diss + maxFlx * 0.038f;
                fluxSustainMult = clampVal(fluxSupply / gunFluxSec, 0.32f, 1.0f);
            }
        }

        float effBays = computeEffectiveLiveBayCount(ship, maxCapacityOnly);
        float totalScore = (bearingGunScore * fluxSustainMult + missileScoreTotal + effBays * TSF_FIGHTER_BAY_SCORE) * fluxMult;
        if (isPhaseShip && ship.getVariant() != null && ship.getVariant().hasHullMod("phase_anchor")) {
            totalScore *= 1.28f;
        }
        return Math.max(0.5f, totalScore / TSF_DETAILED_FP_DIVISOR);
    }

    private static float computeEffectiveShipCombatPowerUncached(
            ShipAPI ship,
            ShipFirepowerRose rose,
            List<WeaponAPI> wList) {
        float intrinsicMass = computeIntrinsicShipTsfMass(ship);
        float readiness = Math.max(0.30f, ship.getHullLevel() * (1.15f - 0.55f * ship.getFluxLevel()));
        float liveFp = computeShipLiveFirepowerScore(ship, false);
        float maxFp = Math.max(5f, computeShipLiveFirepowerScore(ship, true));
        float weaponReadinessMod = clampVal(liveFp / maxFp, 0.12f, 1.0f);

        // Pure physical firepower term: on ships with >= 2 real anti-ship weapons or carrier wings, use 100% measured
        // flux-sustained weapon + strike-craft lethality (zero DP!); on 0/1-gun SimArena mocks, use intrinsic TSF mass.
        float[] weaponProfile = resolveShipStaticWeaponProfile(ship, wList);
        int nonPdCount = (int) weaponProfile[0];
        boolean hasAnyUsableWep = weaponProfile[1] > 0.5f;
        int totalBays = Math.max(0, ship.getNumFighterBays());
        boolean isStationElement = ship.isStation() || ship.isStationModule() || ship.getParentStation() != null;
        boolean isUnarmedStationElement = isStationElement
                && !hasAnyUsableWep
                && totalBays <= 0;
        boolean hasRealLoadout = ship.getHullSpec() != null
                && ship.getHullSpec().getHitpoints() > 1f
                && (nonPdCount >= 2 || totalBays > 0);
        float ehpDivisor = hasRealLoadout ? TSF_DETAILED_EHP_DIVISOR : 1550f;
        float ehpStrength = computeShipEffectiveHp(ship) / ehpDivisor;
        float measuredFirepowerFp = hasRealLoadout
                ? computeSustainedPhysicalFirepowerUnits(ship, wList, false)
                : (liveFp / 13.5f);
        float baselineFirepowerFp = intrinsicMass * readiness * weaponReadinessMod;
        float firepowerTerm = isUnarmedStationElement
                ? 0.35f
                : (hasRealLoadout
                ? Math.max(measuredFirepowerFp, baselineFirepowerFp * 0.55f)
                : ((nonPdCount >= 2 || totalBays > 0)
                        ? Math.max(measuredFirepowerFp, baselineFirepowerFp * 0.55f)
                        : Math.max(baselineFirepowerFp, measuredFirepowerFp * 0.50f)));

        // Space reach factor from cached ShipFirepowerRose max sector range (+ live carrier wing projection when
        // airborne wings live on their own squadron roses rather than duplicating onto an unarmed carrier's rose)
        float wScale = CombatPhysicsProfile.getWeaponRangeScale(null);
        float fScale = CombatPhysicsProfile.getFighterRangeScale(null);
        float maxReach = (rose != null && rose.maxGeneralRange > 100f) ? rose.maxGeneralRange : 850f * wScale;
        if (totalBays > 0 && !VoidstrikeCoordinator.isCarrierFighterRangeZeroedByHullmod(ship)) {
            float liveBayFrac = computeEffectiveLiveBayCount(ship, false) / totalBays;
            if (liveBayFrac > 0.05f) {
                maxReach = Math.max(maxReach, 2400f * fScale * clampVal(liveBayFrac, 0.25f, 1.0f));
            }
        }
        float spaceReachFactor = clampVal(0.84f + maxReach / (3600f * wScale), 0.84f, 1.24f);
        float spaceTerm = Math.max(0.35f, ehpStrength * spaceReachFactor);

        // Time mobility / initiative factor (station elements have translation Time=0 in the Time domain,
        // so keep bastion combat power unpenalized by engine flameout / speed clamps)
        FluxTrackerAPI ft = ship.getFluxTracker();
        boolean overloadedOrVenting = ft != null && ft.isOverloadedOrVenting();
        boolean enginesFlamedOut = !isStationElement
                && ship.getEngineController() != null
                && ship.getEngineController().isFlamedOut();
        float rawSpd = Math.max(20f, ShipCaptainAI.resolveUngovernedMaxSpeed(ship));
        float spdNormDenom = 560f * Math.max(1.0f, CombatPhysicsProfile.getGlobalWeaponRangeScale() * 0.58f);
        float timeMult = (overloadedOrVenting || enginesFlamedOut)
                ? 0.58f
                : (isStationElement ? 1.0f : clampVal(0.86f + rawSpd / spdNormDenom, 0.80f, 1.18f));
        boolean crippled = (rose != null && rose.shipFlagsInitialized)
                ? rose.cachedCrippledOrExhausted
                : computeShipCrippledOrPeakExhaustedUncached(ship, wList);
        float crippledMod = crippled ? 0.72f : 1.0f;

        return (float) Math.sqrt(Math.max(0.25f, firepowerTerm) * spaceTerm) * timeMult * crippledMod;
    }

    /**
     * Computes a ship's full-health intrinsic physical TSF combat mass on a ~[4..85] scale purely from
     * real Effective HP (hull + armor DR + flux-pressured shield/phase pool), weapon + strike-craft lethality,
     * reach, and ungoverned speed — completely independent of Deployment Points (DP).
     */
    public static float computeIntrinsicShipTsfMass(ShipAPI ship) {
        if (ship == null) return 5f;
        ShipFirepowerRose rose = getShipRose(ship);
        if (rose != null && rose.cachedIntrinsicTsfMass > 0f) {
            return rose.cachedIntrinsicTsfMass;
        }
        HullSize size = ship.getHullSize() != null ? ship.getHullSize() : HullSize.FRIGATE;
        if (size == HullSize.FIGHTER) return 2f;

        float maxEhp = computeShipMaxEffectiveHp(ship);
        float wepScore = 0f;
        float maxReach = 850f;
        List<WeaponAPI> wList = ship.getAllWeapons();
        int nonPdWeaponCount = 0;
        if (wList != null && !wList.isEmpty()) {
            for (int i = 0, n = wList.size(); i < n; i++) {
                WeaponAPI w = wList.get(i);
                if (!isUsableCombatWeapon(w) || w.isPermanentlyDisabled()) continue;
                float r = w.getRange();
                if (r <= 50f) continue;
                float baseWepScore = computeWeaponBaseAntiShipScore(w);
                wepScore += baseWepScore;
                boolean isPdMount = w.hasAIHint(WeaponAPI.AIHints.PD)
                        || w.hasAIHint(WeaponAPI.AIHints.PD_ONLY)
                        || classifyWeaponFire(w) == FireClassification.POINT_DEFENSE;
                if (!isPdMount) {
                    if (baseWepScore > 1.0f) {
                        nonPdWeaponCount++;
                    }
                    if (r > maxReach) {
                        maxReach = r;
                    }
                }
            }
        }
        int bays = Math.max(0, ship.getNumFighterBays());
        if (bays > 0) {
            wepScore += bays * 145f;
            if (!VoidstrikeCoordinator.isCarrierFighterRangeZeroedByHullmod(ship)) {
                maxReach = Math.max(maxReach, 2400f);
            }
        }
        if (ShipCapabilityProfile.hasTruePhaseCloak(ship)
                && ship.getVariant() != null
                && ship.getVariant().hasHullMod("phase_anchor")) {
            wepScore *= 1.28f;
        }
        // Minimal headless mocks with 0 or 1 baseline gun: derive baseline firepower from physical hull class
        float minBaselineFpScore;
        switch (size) {
            case CAPITAL_SHIP: minBaselineFpScore = 44f; break;
            case CRUISER:      minBaselineFpScore = 22.5f; break;
            case DESTROYER:    minBaselineFpScore = 11.2f; break;
            default:           minBaselineFpScore = 4.9f; break;
        }
        boolean isStationElement = ship.isStation() || ship.isStationModule() || ship.getParentStation() != null;
        boolean isUnarmedStationElement = isStationElement && !hasAnyUsableCombatWeapon(ship) && bays <= 0;
        boolean hasRealLoadout = ship.getHullSpec() != null
                && ship.getHullSpec().getHitpoints() > 1f
                && (nonPdWeaponCount >= 2 || bays > 0);
        float fpTerm = isUnarmedStationElement
                ? 0.5f
                : (hasRealLoadout
                ? Math.max(2.0f, computeSustainedPhysicalFirepowerUnits(ship, wList, true))
                : ((nonPdWeaponCount >= 2 || bays > 0)
                        ? Math.max(2.0f, wepScore / 13.5f)
                        : Math.max(minBaselineFpScore, wepScore / 13.5f)));

        float wScale = CombatPhysicsProfile.getWeaponRangeScale(null);
        float reachFactor = clampVal(0.84f + maxReach / (3600f * Math.max(1f, wScale)), 0.84f, 1.24f);
        float ehpDiv = hasRealLoadout ? TSF_DETAILED_EHP_DIVISOR : 1950f;
        float ehpTerm = Math.max(1.0f, (maxEhp / ehpDiv) * reachFactor);
        float rawSpd = Math.max(20f, ShipCaptainAI.resolveUngovernedMaxSpeed(ship));
        float spdDenom = 560f * Math.max(1.0f, CombatPhysicsProfile.getGlobalWeaponRangeScale() * 0.58f);
        float timeMod = isStationElement ? 1.0f : clampVal(0.86f + rawSpd / spdDenom, 0.82f, 1.18f);

        float mass = (float) Math.sqrt(fpTerm * ehpTerm) * timeMod;
        com.fs.starfarer.api.combat.ShipHullSpecAPI spec = ship.getHullSpec();
        if (spec != null && spec.getHints() != null) {
            java.util.EnumSet<com.fs.starfarer.api.combat.ShipHullSpecAPI.ShipTypeHints> hints = spec.getHints();
            boolean isCiv = hints.contains(com.fs.starfarer.api.combat.ShipHullSpecAPI.ShipTypeHints.CIVILIAN)
                    || hints.contains(com.fs.starfarer.api.combat.ShipHullSpecAPI.ShipTypeHints.FREIGHTER)
                    || hints.contains(com.fs.starfarer.api.combat.ShipHullSpecAPI.ShipTypeHints.TANKER)
                    || hints.contains(com.fs.starfarer.api.combat.ShipHullSpecAPI.ShipTypeHints.LINER)
                    || hints.contains(com.fs.starfarer.api.combat.ShipHullSpecAPI.ShipTypeHints.TRANSPORT);
            if (isCiv && !ShipCapabilityProfile.isCombatFreighterHull(spec)) {
                mass = Math.max(2.5f, mass * 0.25f);
            }
        }
        mass = Math.max(3.0f, mass);
        if (rose != null) {
            rose.cachedIntrinsicTsfMass = mass;
        }
        return mass;
    }

    public static boolean isPhaseShip(ShipAPI ship) {
        if (ship == null) return false;
        ShipFirepowerRose rose = rosesByShipId.get(ship.getId());
        if (rose != null && rose.shipFlagsInitialized) {
            return rose.cachedPhaseShip;
        }
        return isPhaseShipUncached(ship);
    }

    private static boolean isPhaseShipUncached(ShipAPI ship) {
        return ShipCapabilityProfile.hasTruePhaseCloak(ship);
    }

    public static boolean isShieldlessArmorTank(ShipAPI ship) {
        if (ship == null) return false;
        ShipFirepowerRose rose = rosesByShipId.get(ship.getId());
        if (rose != null && rose.shipFlagsInitialized) {
            return rose.cachedShieldlessArmorTank;
        }
        return !isPhaseShipUncached(ship) && isShieldlessArmorTankUncached(ship);
    }

    private static boolean isShieldlessArmorTankUncached(ShipAPI ship) {
        ShieldAPI sh = ship.getShield();
        if (sh != null) {
            return sh.getType() == ShieldAPI.ShieldType.NONE || sh.getType() == ShieldAPI.ShieldType.PHASE;
        }
        if (ship.getHullSpec() != null && ship.getHullSpec().getShieldType() != null) {
            return ship.getHullSpec().getShieldType() == ShieldAPI.ShieldType.NONE
                    || ship.getHullSpec().getShieldType() == ShieldAPI.ShieldType.PHASE;
        }
        return ship.getVariant() != null && ship.getVariant().hasHullMod("shield_shunt");
    }

    public static boolean hasNarrowFrontShield(ShipAPI ship) {
        if (ship == null) return false;
        ShieldAPI sh = ship.getShield();
        return sh != null
                && sh.getType() == ShieldAPI.ShieldType.FRONT
                && sh.getArc() > 0f
                && sh.getArc() <= 135f;
    }

    public static float computeShipArmorIntegrityRatio(ShipAPI ship) {
        if (ship == null) return 1.0f;
        ShipFirepowerRose rose = rosesByShipId.get(ship.getId());
        if (rose != null && rose.shipFlagsInitialized) {
            return rose.cachedBowArmorIntegrity;
        }
        return computeShipArmorIntegrityRatioUncached(ship);
    }

    private static float computeShipArmorIntegrityRatioUncached(ShipAPI ship) {
        if (ship == null) return 1.0f;
        try {
            com.fs.starfarer.api.combat.ArmorGridAPI grid = ship.getArmorGrid();
            if (grid != null) {
                float[][] cells = grid.getGrid();
                float maxCell = grid.getMaxArmorInCell();
                if (cells != null && cells.length > 0 && cells[0] != null && cells[0].length > 0) {
                    int gw = cells.length;
                    int gh = cells[0].length;
                    int leftOf = grid.getLeftOf();
                    int below = grid.getBelow();
                    float cx = (leftOf > 0 && leftOf < gw) ? leftOf : (gw - 1) * 0.5f;
                    float cy = (below > 0 && below < gh) ? below : (gh - 1) * 0.5f;
                    // Starsector armor grid local axes: +Y = true ship bow (above), -Y = stern (below).
                    // Sample the +/-60 deg bow cone (dy > 0 and cos^2(theta) >= cos^2(60) = 0.25).
                    float sum = 0f;
                    int count = 0;
                    for (int ix = 0; ix < gw; ix++) {
                        float dx = ix - cx;
                        float[] col = cells[ix];
                        if (col == null) continue;
                        int colLen = Math.min(gh, col.length);
                        for (int iy = 0; iy < colLen; iy++) {
                            float dy = iy - cy;
                            if (dy <= 0f) continue;
                            float dSq = dx * dx + dy * dy;
                            if (dSq < 0.25f || dy * dy < 0.25f * dSq) continue;
                            float frac = (maxCell > 0f) ? (col[iy] / maxCell) : grid.getArmorFraction(ix, iy);
                            if (Float.isNaN(frac)) continue;
                            sum += clampVal(frac, 0f, 1f);
                            count++;
                        }
                    }
                    if (count > 0) {
                        return clampVal(sum / count, 0f, 1f);
                    }
                }
                if (maxCell > 1f) {
                    float bowArmor = ship.getAverageArmorInSlice(ship.getFacing(), 120f);
                    if (!Float.isNaN(bowArmor) && bowArmor >= 0f) {
                        return clampVal(bowArmor / maxCell, 0f, 1f);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return clampVal(ship.getHullLevel(), 0f, 1f);
    }

    public static boolean isShipCrippledOrPeakExhausted(ShipAPI ship) {
        if (ship == null || !ship.isAlive() || ship.isHulk()) return false;
        ShipFirepowerRose rose = rosesByShipId.get(ship.getId());
        if (rose != null && rose.shipFlagsInitialized) {
            return rose.cachedCrippledOrExhausted;
        }
        return computeShipCrippledOrPeakExhaustedUncached(ship, ship.getAllWeapons());
    }

    private static boolean computeShipCrippledOrPeakExhaustedUncached(ShipAPI ship, List<WeaponAPI> weapons) {
        if (ship == null || !ship.isAlive() || ship.isHulk()) return false;
        try {
            if (ship.losesCRDuringCombat()) {
                float cr = ship.getCurrentCR();
                float ppt = ship.getPeakTimeRemaining();
                if ((cr > 0f && cr <= 0.24f) || (ppt <= 14f && cr > 0f && cr <= 0.45f)) {
                    return true;
                }
            }
            boolean isStationElem = ship.isStation() || ship.isStationModule() || ship.getParentStation() != null;
            if (!isStationElem && ship.getEngineController() != null) {
                if (ship.getEngineController().isFlamedOut()
                        || ship.getEngineController().computeDisabledFraction() >= 0.45f) {
                    return true;
                }
            }
            if (weapons != null && weapons.size() >= 2) {
                int majorMounts = 0;
                int disabledMajor = 0;
                for (int i = 0, n = weapons.size(); i < n; i++) {
                    WeaponAPI w = weapons.get(i);
                    if (w == null || w.isDecorative() || w.isPermanentlyDisabled()) continue;
                    if (w.getSize() == WeaponAPI.WeaponSize.MEDIUM || w.getSize() == WeaponAPI.WeaponSize.LARGE) {
                        majorMounts++;
                        if (w.isDisabled()) disabledMajor++;
                    }
                }
                if (majorMounts >= 2 && disabledMajor * 2 >= majorMounts) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    /**
     * First-principles engine propulsion loss check (Spec 01 C2-INV-17): returns {@code true} when a non-station
     * warship's engines are flamed out ("adrift") or {@code >= 50%} disabled, stripping its translational and
     * rotational authority regardless of hullsize or hull ID.
     */
    public static boolean isShipEnginesAdriftOrCrippled(ShipAPI ship) {
        if (ship == null || !ship.isAlive() || ship.isHulk() || ship.isFighter()) return false;
        try {
            if (ship.isStation() || ship.isStationModule() || ship.getParentStation() != null) {
                return false;
            }
            if (ship.getEngineController() != null) {
                return ship.getEngineController().isFlamedOut()
                        || ship.getEngineController().computeDisabledFraction() >= 0.50f;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    /**
     * First-principles fixed-front-shield stern-exposure physics check (Spec 01 C2-INV-17): returns {@code true}
     * when {@code ship} relies on a fixed {@link ShieldAPI.ShieldType#FRONT} shield ({@code < 325 deg} arc) and
     * has limited base yaw rate ({@code <= 28 deg/s}), leaving its rear engine cluster exposed to blink/flank strikes
     * that jump behind its forward shield hemisphere.
     */
    public static boolean isSlowFrontShieldHull(ShipAPI ship) {
        if (ship == null || !ship.isAlive() || ship.isHulk() || ship.isFighter()) return false;
        if (ShipCapabilityProfile.hasTruePhaseCloak(ship)) return false;
        ShieldAPI shield = ship.getShield();
        if (shield == null || shield.getType() != ShieldAPI.ShieldType.FRONT) return false;
        float arc = computeShipShieldArcForEval(ship);
        if (arc >= 325f) return false;
        return ship.getMaxTurnRate() <= 28f;
    }

    /**
     * Evaluates live TSFC + shield-geometry rear-engine infiltration across {@code div} (Spec 01 C2-INV-17):
     * identifies the highest-lethality visible enemy warship that has either:
     * <ol>
     *   <li>Penetrated inside the unshielded stern cone of a {@code div} member within direct weapon reach,</li>
     *   <li>Closed within {@code BLINK_DISPLACER} jump range ({@code <= 1,150u * wScale}) on the flank/stern
     *       hemisphere of a slow {@code FRONT}-shield member, or</li>
     *   <li>Closed onto an engine-adrift member ({@code isShipEnginesAdriftOrCrippled}).</li>
     * </ol>
     * Populates {@code outVictim[0]} (if non-null) with the endangered friendly hull so wingmen can cross-cover.
     */
    public static ShipAPI findUnshieldedSternThreatForDivision(
            CombatEngineAPI engine,
            DivisionState div,
            ShipAPI[] outVictim) {
        if (outVictim != null && outVictim.length > 0) {
            outVictim[0] = null;
        }
        if (engine == null || div == null) return null;
        List<ShipAPI> members = div.getAliveMembers();
        if (members.isEmpty()) return null;
        List<ShipAPI> allShips = engine.getShips();
        if (allShips == null || allShips.isEmpty()) return null;

        float wScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        float maxScan = 1280f * wScale;
        float maxScanSq = maxScan * maxScan;
        int mySide = div.side;

        ShipAPI bestEnemy = null;
        ShipAPI bestVictim = null;
        float bestUrgency = 0f;

        for (int mi = 0, mn = members.size(); mi < mn; mi++) {
            ShipAPI m = members.get(mi);
            if (m == null || !m.isAlive() || m.isHulk() || DivisionState.isShipUnable(m)) continue;
            if (div.detachedStragglerIds != null
                    && div.detachedStragglerIds.contains(m.getId())
                    && !isShipEnginesAdriftOrCrippled(m)) {
                continue;
            }
            Vector2f mLoc = m.getLocation();
            if (mLoc == null) continue;

            boolean mAdrift = isShipEnginesAdriftOrCrippled(m);
            ShieldAPI shield = m.getShield();
            boolean hasFrontShield = shield != null && shield.getType() == ShieldAPI.ShieldType.FRONT;
            float shieldArc = (shield != null && shield.getType() != ShieldAPI.ShieldType.NONE)
                    ? computeShipShieldArcForEval(m)
                    : 0f;
            boolean hasExposedStern = shieldArc > 0f && shieldArc < 325f
                    && (hasFrontShield || m.getMaxTurnRate() <= 24f);
            if (!mAdrift && !hasExposedStern) continue;

            float refFacing = (hasFrontShield || shield == null || !shield.isOn())
                    ? m.getFacing()
                    : shield.getFacing();
            float fx = CombatPhysicsProfile.fastCosDeg(refFacing);
            float fy = CombatPhysicsProfile.fastSinDeg(refFacing);
            float halfShieldDeg = Math.min(172f, Math.max(35f, shieldArc * 0.5f));
            float unshieldedEdgeCos = CombatPhysicsProfile.fastCosDeg(Math.min(176f, halfShieldDeg + 6f));
            boolean slowFrontHull = isSlowFrontShieldHull(m);
            float turnVulnMult = slowFrontHull
                    ? (1.25f + clampVal((28f - m.getMaxTurnRate()) / 20f, 0f, 0.75f))
                    : 1.0f;

            for (int ei = 0, en = allShips.size(); ei < en; ei++) {
                ShipAPI es = allShips.get(ei);
                if (es == null || es.isFighter() || !es.isAlive() || es.isHulk()) continue;
                if (es.getOwner() == m.getOwner() || es.getOwner() == 100) continue;
                if (es.isRetreating() || DivisionState.isShipUnable(es)) continue;
                if (!OtcAI.isShipVisibleToSide(engine, mySide, es)) continue;
                Vector2f eLoc = es.getLocation();
                if (eLoc == null) continue;

                float dx = eLoc.x - mLoc.x;
                float dy = eLoc.y - mLoc.y;
                float dSq = dx * dx + dy * dy;
                if (dSq > maxScanSq || dSq < 1f) continue;

                float dist = (float) Math.sqrt(dSq);
                float ux = dx / dist;
                float uy = dy / dist;
                float bowDot = fx * ux + fy * uy;

                ShipFirepowerRose eRose = getShipRose(es);
                float eGunReach = (eRose != null && eRose.maxGeneralRange > 220f)
                        ? (eRose.maxGeneralRange + 160f)
                        : (1050f * wScale);
                float eShortDps = (eRose != null && eRose.peakSectorShortDot > 15f)
                        ? eRose.peakSectorShortDot
                        : (es.isCapital() ? 780f : (es.isCruiser() ? 460f : (es.isDestroyer() ? 260f : 155f)));
                if (es.getFluxTracker() != null && es.getFluxTracker().isOverloadedOrVenting()) {
                    eShortDps *= 0.25f;
                }

                ShipSystemCoordinator.ShipSkillProfile eSkill = ShipSystemCoordinator.getSkillProfile(es);
                boolean isBlinkAssassin = eSkill != null
                        && eSkill.category == ShipSystemCoordinator.ShipSkillCategory.BLINK_DISPLACER;

                boolean insideUnshieldedStern = hasExposedStern
                        && bowDot < unshieldedEdgeCos
                        && dist <= Math.min(1080f * wScale, eGunReach);
                boolean coiledBlinkFlanker = slowFrontHull
                        && isBlinkAssassin
                        && bowDot < 0.34f
                        && dist <= 1160f * wScale;
                boolean threateningAdriftHull = mAdrift
                        && dist <= Math.min(1250f * wScale, Math.max(920f * wScale, eGunReach));

                if (!insideUnshieldedStern && !coiledBlinkFlanker && !threateningAdriftHull) {
                    continue;
                }

                float proxFactor = clampVal(1.35f - (dist / Math.max(400f, 1150f * wScale)) * 0.75f, 0.45f, 1.35f);
                float sternDepthMult = insideUnshieldedStern
                        ? (1.30f + Math.max(0f, unshieldedEdgeCos - bowDot) * 0.65f)
                        : 1.0f;
                float blinkMult = isBlinkAssassin ? 1.35f : 1.0f;
                float adriftMult = mAdrift ? 1.65f : 1.0f;
                float urgency = eShortDps * proxFactor * sternDepthMult * blinkMult * adriftMult * turnVulnMult;
                if (urgency > bestUrgency) {
                    bestUrgency = urgency;
                    bestEnemy = es;
                    bestVictim = m;
                }
            }
        }

        if (outVictim != null && outVictim.length > 0) {
            outVictim[0] = bestVictim;
        }
        return bestEnemy;
    }

    /**
     * Continuous live shield-EHP share [0..1] of {@code es} (0 for shieldless armor tanks, phase hulls, and
     * overloaded/venting ships; smooth EHP-ratio x flux-availability otherwise — zero hull-class switches).
     */
    private static float computeShipActiveShieldDefenseShare(ShipAPI es) {
        if (es == null) return 0.5f;
        if (isPhaseShip(es) || isShieldlessArmorTank(es)) return 0f;
        if (es.getFluxTracker() != null && es.getFluxTracker().isOverloadedOrVenting()) return 0f;
        float[] comps = computeShipEffectiveHpComponents(es, false, false);
        float tot = Math.max(1f, comps[0] + comps[1]);
        float shieldEhpFrac = clampVal(comps[1] / tot, 0f, 1f);
        float fluxShieldAvail = clampVal((0.92f - es.getFluxLevel()) / 0.45f, 0f, 1f);
        return clampVal(shieldEhpFrac * fluxShieldAvail, 0f, 1f);
    }

    /**
     * Evaluates how well {@code attackerDiv}'s damage-type profile (anti-shield kinetic vs anti-armor HE)
     * matches {@code targetDiv}'s live FoW-visible defense state (continuous shield-EHP vs armor/structural-EHP mix).
     */
    public static float computeDamageTypeMatchupMultiplier(
            CombatEngineAPI engine,
            DivisionState attackerDiv,
            DivisionState targetDiv) {
        if (attackerDiv == null || targetDiv == null) return 1.0f;
        float antiShield = clampVal(attackerDiv.antiShieldFirepowerRatio, 0.10f, 0.90f);
        float antiArmor = clampVal(attackerDiv.antiArmorFirepowerRatio, 0.10f, 0.90f);
        if (Math.abs(antiShield - 0.5f) < 0.03f && Math.abs(antiArmor - 0.5f) < 0.03f) {
            return 1.0f;
        }
        float shieldedShare = 0.5f;
        float armorShare = 0.5f;
        boolean canUseCache = (engine == null)
                && targetDiv.defenseProfileReady
                && Math.abs(targetDiv.avgFluxLevel - targetDiv.cachedDefenseAvgFlux) < 0.05f;
        if (canUseCache) {
            shieldedShare = clampVal(targetDiv.shieldedActiveDefenseShare, 0f, 1f);
            armorShare = clampVal(targetDiv.armorExposedDefenseShare, 0f, 1f);
        } else {
            float shieldedWeighted = 0f;
            float armorWeighted = 0f;
            float totalFp = 0f;
            for (int i = 0, n = targetDiv.members.size(); i < n; i++) {
                ShipAPI es = targetDiv.members.get(i);
                if (es == null || !es.isAlive() || es.isHulk() || DivisionState.isShipUnable(es)) continue;
                if (engine != null && !OtcAI.isShipVisibleToSide(engine, attackerDiv.side, es)) continue;
                float w = Math.max(2f, computeEffectiveShipCombatPower(es));
                totalFp += w;
                float sShare = computeShipActiveShieldDefenseShare(es);
                float aShare = isPhaseShip(es)
                        ? clampVal(0.45f + 0.55f * es.getFluxLevel(), 0.45f, 1.0f)
                        : (1.0f - sShare);
                shieldedWeighted += w * sShare;
                armorWeighted += w * aShare;
            }
            if (totalFp <= 1f) {
                if (targetDiv.defenseProfileReady) {
                    shieldedShare = clampVal(targetDiv.shieldedActiveDefenseShare, 0f, 1f);
                    armorShare = clampVal(targetDiv.armorExposedDefenseShare, 0f, 1f);
                } else {
                    return 1.0f;
                }
            } else {
                shieldedShare = shieldedWeighted / totalFp;
                armorShare = armorWeighted / totalFp;
            }
        }
        float defNorm = shieldedShare + armorShare;
        if (defNorm > 0.01f) {
            shieldedShare /= defNorm;
            armorShare /= defNorm;
        } else {
            return 1.0f;
        }

        // Continuous TSFC damage-type matchup ratio against live shield vs armor defense shares (zero step cliffs)
        float shieldBias = (antiShield - 0.50f) * 2.0f; // [-0.80 .. +0.80]
        float armorBias = (antiArmor - 0.50f) * 2.0f;   // [-0.80 .. +0.80]
        float mod = 1.0f + 0.34f * shieldBias * shieldedShare + 0.38f * armorBias * armorShare;
        if (antiShield <= 0.35f && !attackerDiv.hasMissileStrikeCapability) {
            mod -= 0.06f * shieldedShare;
        }
        return clampVal(mod, 0.76f, 1.28f);
    }

    /**
     * Evaluates the generic Time-Space-Firepower (TSF) engagement ratio for {@code myDiv} engaging {@code enemyDiv}
     * without restricting to hardcoded hull sizes:
     *  - Firepower (F): Committed friendly TSF firepower (including sibling divisions already actively engaging or
     *    converging on {@code enemyDiv}) vs {@code enemyDiv}'s directional firepower along {@code myDiv}'s bearing
     *    (accounting for stern/flank blind spots and attention splitting when {@code enemyDiv} is already fixed).
     *  - Space (S): Endurance & weapon-envelope reach differential ({@code enemyReach - myReach}).
     *  - Time (T): One-sided approach transit exposure time across any range deficit + maneuver Time-freedom ratio.
     *
     * Values < 0.74 indicate {@code myDiv} is TSF-overmatched in a direct frontal duel unless friendly divisions or
     * strike craft converge or spike the target's flux first.
     */
    public static float evaluateTsfEngagementRatio(
            CombatEngineAPI engine,
            DivisionState myDiv,
            DivisionState enemyDiv,
            DivisionModel.BattleGroupState myGroup) {
        if (myDiv == null || enemyDiv == null || !enemyDiv.isCombatEffective()) return 2.0f;
        if (!OtcAI.isDivisionVisibleToSide(engine, myDiv.side, enemyDiv)) return 1.5f;

        Vector2f ePos = OtcAI.getVisibleCentroidForSide(engine, myDiv.side, enemyDiv);
        float myTsf = Math.max(1.5f, myDiv.getLiveTsfPower());

        // Include sibling friendly divisions already fixing or converging onto this same enemy division
        float siblingCommittedTsf = 0f;
        int fixingSiblings = 0;
        if (myGroup != null) {
            for (int i = 0, n = myGroup.divisions.size(); i < n; i++) {
                DivisionState sib = myGroup.divisions.get(i);
                if (sib == null || sib == myDiv || !sib.isAbleCombatEffective()) continue;
                if (sib.currentIntent != null && sib.currentIntent.isWithdrawalOrBreakout()) continue;
                float dSib = distance(sib.centroid, ePos);
                boolean targetingSame = (sib.targetEnemyDivision == enemyDiv)
                        || (sib.otcOrder != null && sib.otcOrder.targetEnemy == enemyDiv)
                        || sib == myGroup.mainEffortDivision;
                float wScaleSib = CombatPhysicsProfile.getWeaponRangeScale(engine);
                float sibEngageReach = Math.max(1250f * wScaleSib, sib.spaceDominatedRadius + 350f * wScaleSib);
                boolean myDivIsFragileFrigate = myDiv.archetype != null && myDiv.archetype.isFrigateArchetype();
                boolean distantSupportCounts = !myDivIsFragileFrigate
                        || enemyDiv.engagementLevel >= 0.12f
                        || sib.engagementLevel >= 0.12f;
                if (dSib <= sibEngageReach || (targetingSame && distantSupportCounts && dSib <= 3250f * wScaleSib)) {
                    float w = (dSib <= sibEngageReach) ? 0.90f : (dSib <= 2200f * wScaleSib ? 0.68f : 0.50f);
                    float sibPower = sib.getLiveTsfPower();
                    siblingCommittedTsf += sibPower * w;
                    if (dSib <= sibEngageReach) fixingSiblings++;
                }
            }
        }

        // Visible enemy TSF combat power
        float enemyVisTsf = 0f;
        float maxEnemyReachTowardUs = 0f;
        float maxEnemyVisDirectReach = 0f;
        float enemyBearingFirepower = 0f;
        float enemyPeakFirepower = 0f;
        float enemyVisFluxWeighted = 0f;
        int enemyVisCount = 0;
        List<ShipAPI> eMembers = enemyDiv.members;
        for (int i = 0, n = eMembers.size(); i < n; i++) {
            ShipAPI es = eMembers.get(i);
            if (es == null || !es.isAlive() || es.isHulk() || DivisionState.isShipUnable(es)) continue;
            if (!OtcAI.isShipVisibleToSide(engine, myDiv.side, es)) continue;
            float esTsf = computeEffectiveShipCombatPower(es);
            enemyVisTsf += esTsf;
            enemyVisFluxWeighted += es.getFluxLevel() * Math.max(1f, esTsf);
            enemyVisCount++;
            ShipFirepowerRose rose = getShipRose(es);
            if (rose != null) {
                float dx = myDiv.centroid.x - es.getLocation().x;
                float dy = myDiv.centroid.y - es.getLocation().y;
                float worldBear = CombatPhysicsProfile.fastAtan2Deg(dy, dx);
                float relAng = normalizeAngle360(worldBear - es.getFacing());
                float reachOnBearing = ShipFirepowerRose.sampleRangeArrayAtRelAngle(rose.generalRange, relAng);
                if (reachOnBearing > maxEnemyReachTowardUs) {
                    maxEnemyReachTowardUs = reachOnBearing;
                }
                if (rose.maxGeneralRange > maxEnemyVisDirectReach) {
                    maxEnemyVisDirectReach = rose.maxGeneralRange;
                }
                float bearFp = ShipFirepowerRose.sampleArrayAtRelAngle(rose.shortDot, relAng)
                        + ShipFirepowerRose.sampleArrayAtRelAngle(rose.alpha, relAng) * 0.35f;
                float bowFp = ShipFirepowerRose.sampleArrayAtRelAngle(rose.shortDot, 0f)
                        + ShipFirepowerRose.sampleArrayAtRelAngle(rose.alpha, 0f) * 0.35f;
                enemyBearingFirepower += bearFp;
                enemyPeakFirepower += Math.max(bearFp, bowFp);
            } else {
                float dReach = resolveShipDirectFireReach(es, null);
                if (dReach > maxEnemyVisDirectReach) maxEnemyVisDirectReach = dReach;
            }
        }
        if (enemyVisTsf <= 0.5f) return 2.5f;

        // Bearing / Attention factor: if enemyDiv is already fixed by another division and we are approaching its
        // weaker flank/stern octant, discount its effective bearing lethality; if unfixed, it can slew its bow onto us!
        float bearingFraction = (enemyPeakFirepower > 5f)
                ? clampVal(enemyBearingFirepower / enemyPeakFirepower, 0.38f, 1.08f)
                : 1.0f;
        boolean enemyPinnedElsewhere = fixingSiblings >= 1 || enemyDiv.engagementLevel >= 0.32f;
        float effectiveBearingMod = enemyPinnedElsewhere
                ? (0.52f + 0.48f * bearingFraction)
                : Math.max(0.88f, bearingFraction);

        // Space & Time approach transit tax when visible enemy out-ranges our division and is not flux-saturated
        float visEnemyReach = Math.max(maxEnemyReachTowardUs, maxEnemyVisDirectReach);
        float enemyReach = (visEnemyReach > 100f)
                ? visEnemyReach
                : Math.max(enemyDiv.spaceDominatedRadius, enemyDiv.avgEngageRange);
        float enemyVisFlux = (enemyVisCount > 0 && enemyVisTsf > 0.5f)
                ? (enemyVisFluxWeighted / enemyVisTsf)
                : enemyDiv.avgFluxLevel;
        float myReach = Math.max(myDiv.spaceDominatedRadius, myDiv.avgEngageRange);
        float transitFactor = 1.0f;
        if (!myDiv.archetype.isCarrierArchetype()
                && enemyReach > myReach + 110f
                && enemyVisFlux < 0.58f) {
            float rangeDeficit = enemyReach - myReach;
            float netClosingSpd = Math.max(35f, myDiv.weightedTimeSpeed - enemyDiv.weightedTimeSpeed * 0.30f);
            float exposureSec = rangeDeficit / netClosingSpd;
            transitFactor = 1.0f / (1.0f + Math.min(0.75f, exposureSec * 0.085f));
        }

        // Directional Time maneuver freedom differential along the engagement chord (T2)
        float bearToEnemy = CombatPhysicsProfile.fastAtan2Deg(ePos.y - myDiv.centroid.y, ePos.x - myDiv.centroid.x);
        float bearToUs = normalizeAngle360(bearToEnemy + 180f);
        float myDirTime = getDirectionalTimeRadius(myDiv, bearToEnemy);
        float enDirTime = getDirectionalTimeRadius(enemyDiv, bearToUs);
        float myTime = Math.max(220f, myDirTime > 50f
                ? myDirTime
                : (myDiv.effectiveTimeRadius > 50f ? myDiv.effectiveTimeRadius : myDiv.avgMaxSpeed * 6f));
        float enTime = Math.max(220f, enDirTime > 50f
                ? enDirTime
                : (enemyDiv.effectiveTimeRadius > 50f ? enemyDiv.effectiveTimeRadius : enemyDiv.avgMaxSpeed * 6f));
        float timeAdv = isStationBastionDivision(enemyDiv) ? 1.0f : clampVal(myTime / enTime, 0.74f, 1.30f);

        // Reinforcement Corridor penalty: engaging an enemy division sitting inside its own active northern spawn chute
        // carries a steep TSF hazard because fresh 600 su/s enemy hulls can enter behind/beside it at any moment!
        float spawnGatePenalty = 1.0f;
        if (myGroup != null && myGroup.enemyReinforcementHazard > 0.12f) {
            float gateDanger = computeEnemySpawnCorridorDanger(myGroup, ePos);
            spawnGatePenalty = 1.0f / (1.0f + gateDanger * 0.55f);
        }

        float matchupMod = computeDamageTypeMatchupMultiplier(engine, myDiv, enemyDiv);
        float rawRatio = (myTsf * matchupMod + siblingCommittedTsf) / Math.max(1.0f, enemyVisTsf * effectiveBearingMod);
        return rawRatio * transitFactor * timeAdv * spawnGatePenalty;
    }

    /** Spec 01 C2-INV-36 scratch from {@link #evaluateMarginalExchange}: [0] X, [1] catch p, [2] fixRatio, [3] bearing. */
    public static final float[] MARGINAL_EXCHANGE_OUT = new float[4];

    /**
     * Spec 01 C2-INV-36: TSFC marginal exchange of {@code myDiv} alone against {@code enemyDiv}. TSF power already folds
     * firepower, staying power and mobility ({@code sqrt(F x S) x T}), so the Lanchester exchange is the squared TSF
     * ratio against the share of the enemy's fire that is free to bear on us. Friendly divisions already in contact with
     * the enemy commit its fire elsewhere (Convergence); they lower its free fire on us but never add to our own mass,
     * unlike {@link #evaluateTsfEngagementRatio}, which pools sibling TSF and so shows every division the clash's ratio.
     * Time (speed ratio, catch probability) and Space (reach margin, closing exposure) refine it. 1 = parity.
     */
    public static float evaluateMarginalExchange(
            CombatEngineAPI engine,
            DivisionState myDiv,
            DivisionState enemyDiv,
            DivisionModel.BattleGroupState myGroup,
            boolean strikeRun) {
        float[] out = MARGINAL_EXCHANGE_OUT;
        out[0] = 1f;
        out[1] = 1f;
        out[2] = 0f;
        out[3] = 1f;
        if (engine == null || myDiv == null || enemyDiv == null || myDiv.centroid == null || !enemyDiv.isCombatEffective()) {
            return 1f;
        }
        if (!OtcAI.isDivisionVisibleToSide(engine, myDiv.side, enemyDiv)) return 1f;
        Vector2f ePos = OtcAI.getVisibleCentroidForSide(engine, myDiv.side, enemyDiv);
        if (ePos == null) return 1f;
        float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);

        // Firepower, Speed, Flux & Reach strictly from FoW-visible enemy ships (zero hidden enemy stat leakage!)
        float eTsf = 0f;
        float bearFp = 0f;
        float peakFp = 0f;
        float eReachTowardUs = 0f;
        float eVisMaxReach = 0f;
        float eVisSpeedSum = 0f;
        float eVisFluxSum = 0f;
        float eVisWeightSum = 0f;
        int eVisible = 0;
        List<ShipAPI> eMembers = enemyDiv.members;
        for (int i = 0, n = eMembers.size(); i < n; i++) {
            ShipAPI es = eMembers.get(i);
            if (es == null || !es.isAlive() || es.isHulk() || DivisionState.isShipUnable(es)) continue;
            if (!OtcAI.isShipVisibleToSide(engine, myDiv.side, es)) continue;
            float esTsf = computeEffectiveShipCombatPower(es);
            float esW = Math.max(1f, esTsf);
            eTsf += esTsf;
            eVisWeightSum += esW;
            eVisSpeedSum += computeEffectiveTimeSpeed(es, Math.max(20f, ShipCaptainAI.resolveUngovernedMaxSpeed(es))) * esW;
            eVisFluxSum += es.getFluxLevel() * esW;
            eVisible++;
            ShipFirepowerRose rose = getShipRose(es);
            if (rose != null) {
                float dx = myDiv.centroid.x - es.getLocation().x;
                float dy = myDiv.centroid.y - es.getLocation().y;
                float relAng = normalizeAngle360(CombatPhysicsProfile.fastAtan2Deg(dy, dx) - rose.smoothedFacingDeg);
                float reach = ShipFirepowerRose.sampleRangeArrayAtRelAngle(rose.generalRange, relAng);
                if (reach > eReachTowardUs) eReachTowardUs = reach;
                if (rose.maxGeneralRange > eVisMaxReach) eVisMaxReach = rose.maxGeneralRange;
                float bFp = ShipFirepowerRose.sampleArrayAtRelAngle(rose.shortDot, relAng)
                        + ShipFirepowerRose.sampleArrayAtRelAngle(rose.alpha, relAng) * 0.35f;
                bearFp += bFp;
                peakFp += Math.max(bFp, Math.max(rose.peakSectorShortDot + rose.peakSectorAlpha * 0.35f, 1f));
            } else {
                float dReach = resolveShipDirectFireReach(es, null);
                if (dReach > eVisMaxReach) eVisMaxReach = dReach;
            }
        }
        float myTsf = Math.max(1.5f, myDiv.getLiveTsfPower()) * computeDamageTypeMatchupMultiplier(engine, myDiv, enemyDiv);
        float mySpeed = Math.max(20f, myDiv.weightedTimeSpeed > 1f ? myDiv.weightedTimeSpeed : myDiv.avgMaxSpeed);
        float eSpeed = (eVisWeightSum > 0.5f)
                ? Math.max(20f, eVisSpeedSum / eVisWeightSum)
                : Math.max(20f, enemyDiv.weightedTimeSpeed > 1f ? enemyDiv.weightedTimeSpeed : enemyDiv.avgMaxSpeed);
        float eVisFlux = (eVisWeightSum > 0.5f) ? (eVisFluxSum / eVisWeightSum) : enemyDiv.avgFluxLevel;
        float speedRatio = mySpeed / eSpeed;
        if (eTsf <= 0.5f) {
            out[0] = 16f;
            out[1] = clampVal(1.1f * speedRatio, 0.2f, 1f);
            return 16f;
        }
        float bearing = (peakFp > 5f) ? clampVal(bearFp / peakFp, 0.30f, 1.0f) : 1.0f;
        float visEnemyReach = Math.max(eReachTowardUs, eVisMaxReach);
        if (visEnemyReach <= 100f) {
            visEnemyReach = 850f * rScale;
        }

        // Convergence: friendly TSF in contact commits the enemy's fire; our own contact is not part of that.
        float fixTsf = resolveFriendlyContactTsfOn(engine, myGroup, enemyDiv, ePos, rScale, visEnemyReach)
                - friendlyContactTsf(myDiv, enemyDiv, ePos, rScale, visEnemyReach);
        float fixRatio = Math.max(0f, fixTsf) / eTsf;
        float share = Math.max(0.25f, 1f / (1f + fixRatio));

        float ratio = myTsf / eTsf;
        float x = ratio * ratio / Math.max(0.08f, share * bearing);
        if (strikeRun && eVisible > 2) {
            x *= eVisible / 2f; // a run engages at most two of its hulls
        }
        // Time: the faster side chooses when to fight and when to leave.
        x *= (float) Math.sqrt(clampVal(speedRatio, 0.6f, 1.6f));
        // Space: out-reaching lets us fight from outside its reach; being out-reached costs closing exposure.
        float myReach = Math.max(myDiv.spaceDominatedRadius, myDiv.avgEngageRange);
        float eReach = visEnemyReach;
        if (myReach > eReach + 60f * rScale && speedRatio >= 0.95f) {
            x *= 1f + 1.5f * clampVal((myReach - eReach) / Math.max(300f * rScale, eReach), 0f, 0.5f);
        } else if (eReach > myReach + 110f * rScale && eVisFlux < 0.58f) {
            float netClosingSpd = Math.max(35f, mySpeed - eSpeed * 0.30f);
            float exposureSec = (eReach - myReach) / netClosingSpd;
            x /= 1.0f + Math.min(0.75f, exposureSec * 0.085f);
        }
        x = clampVal(x, 0.0625f, 16f);
        out[0] = x;
        out[1] = clampVal(1.1f * speedRatio + 0.6f * Math.min(1f, fixRatio), 0.2f, 1f);
        out[2] = fixRatio;
        out[3] = bearing;
        return x;
    }

    /**
     * Spec 01 C2-INV-36: one friendly division's TSF fixing {@code enemyDiv}. Convergence is prospective: in contact and
     * engaged counts in full, in contact and committed to it 0.75, in contact otherwise 0.5, and committed to it (its
     * target or OTC order) while closing within 4500u 0.6, so a division joining a committed line sees the line's
     * fixing effect before the lines meet.
     */
    static float friendlyContactTsf(DivisionState f, DivisionState enemyDiv, Vector2f ePos, float rScale) {
        return friendlyContactTsf(f, enemyDiv, ePos, rScale, 0f);
    }

    /** FoW-safe variant using strictly FoW-visible enemy reach (never leaking hidden enemy division avgEngageRange). */
    static float friendlyContactTsf(
            DivisionState f,
            DivisionState enemyDiv,
            Vector2f ePos,
            float rScale,
            float visEnemyReach) {
        if (f == null || f.centroid == null || ePos == null || !f.isAbleCombatEffective()) return 0f;
        if (f.currentIntent != null && f.currentIntent.isWithdrawalOrBreakout()) return 0f;
        boolean committed = f.targetEnemyDivision == enemyDiv
                || (f.otcOrder != null && f.otcOrder.targetEnemy == enemyDiv);
        float knownEnemyReach = (visEnemyReach > 100f) ? visEnemyReach : 0f;
        float reach = Math.max(1250f * rScale, Math.max(f.avgEngageRange, knownEnemyReach) * 1.15f);
        float d = distance(f.centroid, ePos);
        if (d > reach) {
            return (committed && d <= 4500f * rScale) ? f.getLiveTsfPower() * 0.6f : 0f;
        }
        float w = (f.effectiveEngagementLevel >= 0.15f) ? 1.0f : (committed ? 0.75f : 0.5f);
        return f.getLiveTsfPower() * w;
    }

    /** Spec 01 C2-INV-36: all friendly TSF in contact with {@code enemyDiv}, cached on it per evaluation tick. */
    static float resolveFriendlyContactTsfOn(
            CombatEngineAPI engine,
            DivisionModel.BattleGroupState myGroup,
            DivisionState enemyDiv,
            Vector2f ePos,
            float rScale) {
        return resolveFriendlyContactTsfOn(engine, myGroup, enemyDiv, ePos, rScale, 0f);
    }

    static float resolveFriendlyContactTsfOn(
            CombatEngineAPI engine,
            DivisionModel.BattleGroupState myGroup,
            DivisionState enemyDiv,
            Vector2f ePos,
            float rScale,
            float visEnemyReach) {
        if (myGroup == null || myGroup.divisions == null) return 0f;
        float now = (engine != null) ? engine.getTotalElapsedTime(false) : 0f;
        if (enemyDiv.fixTsfGroupRef == myGroup && Math.abs(now - enemyDiv.fixTsfEvalTime) < 0.20f) {
            return enemyDiv.fixTsfTotal;
        }
        float sum = 0f;
        for (int i = 0, n = myGroup.divisions.size(); i < n; i++) {
            sum += friendlyContactTsf(myGroup.divisions.get(i), enemyDiv, ePos, rScale, visEnemyReach);
        }
        enemyDiv.fixTsfTotal = sum;
        enemyDiv.fixTsfEvalTime = now;
        enemyDiv.fixTsfGroupRef = myGroup;
        return sum;
    }

    /** Spec 01 C2-INV-36: exchange x catch probability at which a division can take a target on (viability). */
    public static final float EXCHANGE_VIABLE_XP = 0.35f;

    /**
     * Spec 01 C2-INV-36: target-score term for a marginal exchange {@code x} with catch probability {@code p}. The
     * exchange is a constraint, not an objective: a viable target ({@code x p >= 0.35}) scores 0 and concentration
     * decides; below viability the term falls as {@code 260 x log2(x p / 0.35)} (floor -780). Rewarding better trades
     * spread the fleet over the softest targets and lost Lanchester concentration in large battles.
     */
    public static float computeExchangeScoreTerm(float x, float p) {
        float xp = x * p;
        if (xp >= EXCHANGE_VIABLE_XP) return 0f;
        return 260f * fastLog2(Math.max(0.125f, xp / EXCHANGE_VIABLE_XP));
    }

    /** Spec 01 C2-INV-36: share of a concentration bonus a division earns on a target: full once viable. */
    public static float computeExchangeViability(float x, float p) {
        return clampVal(x * p / EXCHANGE_VIABLE_XP, 0.12f, 1f);
    }

    /**
     * Updates awareness of the enemy's North/South-Center Reinforcement Corridor from {@code getReservesCopy()}.
     * In standard (non-pursuit) battles, enemy reinforcements burn in at 600 su/s along {@code x in [-2250, +2250]}
     * from the enemy map edge. Once enemy reserves are exhausted, {@code enemyReinforcementHazard} drops to 0.
     */
    public static void updateEnemyReinforcementCorridor(
            CombatEngineAPI engine,
            DivisionModel.BattleGroupState myGroup) {
        if (myGroup == null) return;
        if (engine == null || OtcAI.isPursuitBattle(engine, myGroup)) {
            myGroup.enemyUndeployedReserveCount = 0;
            myGroup.enemyUndeployedReserveTsf = 0f;
            myGroup.enemyReinforcementHazard = 0f;
            return;
        }
        float mScale = CombatPhysicsProfile.getMapScale(engine);
        float wScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        float halfH = (engine.getMapHeight() > 2000f) ? (engine.getMapHeight() * 0.5f) : 9000f;
        float halfW = (engine.getMapWidth() > 2000f) ? (engine.getMapWidth() * 0.5f) : 9000f;
        float enemyEdgeY = (myGroup.side == 0) ? (halfH - 550f * mScale) : (-halfH + 550f * mScale);
        myGroup.enemySpawnGateCenter.set(0f, enemyEdgeY);
        myGroup.enemySpawnCorridorHalfWidth = Math.min(5200f * Math.max(mScale, wScale * 0.85f), halfW * 0.52f);
        myGroup.enemySpawnCorridorDepth = Math.min(3400f * Math.max(mScale, wScale * 0.85f), halfH * 0.40f);

        int enemyOwner = 1 - myGroup.side;
        com.fs.starfarer.api.combat.CombatFleetManagerAPI enemyFm = engine.getFleetManager(enemyOwner);
        int resCount = 0;
        float resFp = 0f;
        if (enemyFm != null && enemyFm.getReservesCopy() != null) {
            for (com.fs.starfarer.api.fleet.FleetMemberAPI rm : enemyFm.getReservesCopy()) {
                if (rm == null || rm.isFighterWing() || rm.isCivilian()) continue;
                resCount++;
                resFp += ShipCapabilityProfile.computeFleetMemberPhysicalStrength(rm);
            }
        }
        myGroup.enemyUndeployedReserveCount = resCount;
        myGroup.enemyUndeployedReserveTsf = resFp;
        if (resCount <= 0 || resFp <= 1f) {
            myGroup.enemyReinforcementHazard = 0f;
        } else {
            float refFriendly = Math.max(24f, myGroup.totalFriendlyStrength);
            myGroup.enemyReinforcementHazard = clampVal(resFp / (refFriendly * 0.85f), 0.18f, 1.0f);
        }
    }

    /**
     * Returns [0..1] reinforcement-chute hazard at world point {@code pt} (0 outside the north-center spawn gate or
     * when enemy reserves are empty; up to {@code enemyReinforcementHazard} at the north-center entry mouth).
     */
    public static float computeEnemySpawnCorridorDanger(
            DivisionModel.BattleGroupState myGroup,
            Vector2f pt) {
        if (myGroup == null || pt == null || myGroup.enemyReinforcementHazard <= 0.02f) return 0f;
        float dx = Math.abs(pt.x - myGroup.enemySpawnGateCenter.x);
        float halfW = Math.max(800f, myGroup.enemySpawnCorridorHalfWidth);
        if (dx >= halfW) return 0f;

        // Depth measured inward from enemy edge toward map center (using scaled 550f * mScale inset matching updateEnemyReinforcementCorridor)
        float mScale = Math.max(1.0f, CombatPhysicsProfile.getGlobalMapScale());
        float edgeInset = 550f * mScale;
        float inwardDist = (myGroup.side == 0)
                ? (myGroup.enemySpawnGateCenter.y + edgeInset - pt.y)
                : (pt.y - (myGroup.enemySpawnGateCenter.y - edgeInset));
        float maxDepth = Math.max(1200f, myGroup.enemySpawnCorridorDepth);
        if (inwardDist < -400f * mScale || inwardDist >= maxDepth) return 0f;

        // Spec 01 C2-INV-28: Starsector spawns enemy reinforcements uniformly across the enemy map edge rather than
        // solely at x=0; hold latFactor flat at 1.0 across the inner 65% of enemySpawnCorridorHalfWidth so flank
        // divisions at x=±1600..2200 while 4-9 reserves remain don't drop below the guard threshold!
        float flatHalfW = halfW * 0.65f;
        float latFactor = (dx <= flatHalfW)
                ? 1.0f
                : Math.max(0f, 1.0f - ((dx - flatHalfW) / Math.max(250f, halfW - flatHalfW)));
        float fullThroatDepth = Math.max(900f, maxDepth * 0.28f);
        float depthFactor = (inwardDist <= fullThroatDepth)
                ? 1.0f
                : Math.max(0f, 1.0f - ((inwardDist - fullThroatDepth) / Math.max(400f, maxDepth - fullThroatDepth)));
        return myGroup.enemyReinforcementHazard * latFactor * depthFactor;
    }

    /**
     * Computes a "Run the Gauntlet" breakout waypoint for an encircled, cut-off, or spawn-gate-trapped division:
     * locates the best friendly reception anchor (or fleet safe corridor) and samples 9 forward rays (-64..+64 deg)
     * across the TSF firepower + reinforcement-corridor field to punch straight through the lowest-lethality seam
     * back to friendly Space.
     */
    public static DivisionState computeGauntletBreakoutWaypoint(
            CombatEngineAPI engine,
            DivisionState div,
            DivisionModel.BattleGroupState myGroup,
            Vector2f outWaypoint) {
        float retreatDirY = OtcAI.getBattleGroupRetreatDirY(myGroup);
        DivisionState bestRallyFriend = null;
        float bestFriendScore = -Float.MAX_VALUE;
        if (myGroup != null) {
            for (int i = 0, n = myGroup.divisions.size(); i < n; i++) {
                DivisionState cand = myGroup.divisions.get(i);
                if (cand == null || cand == div || !cand.isAbleCombatEffective()) continue;
                if (cand.currentIntent == DivisionModel.DivisionIntentType.RUN_THE_GAUNTLET) continue;
                float d = distance(div.centroid, cand.centroid);
                if (d < 250f) continue;
                float gateDanger = computeEnemySpawnCorridorDanger(myGroup, cand.centroid);
                float incumbentBonus = (div.currentIntent == DivisionModel.DivisionIntentType.RUN_THE_GAUNTLET
                        && cand == div.targetFriendlyDivision
                        && gateDanger < 0.35f)
                        ? 240f
                        : 0f;
                float score = cand.getLiveTsfPower() * 9f
                        + incumbentBonus
                        - d * 0.14f
                        - cand.avgFluxLevel * 320f
                        - cand.crossfireCordonIndex * 380f
                        - gateDanger * 500f;
                if (score > bestFriendScore) {
                    bestFriendScore = score;
                    bestRallyFriend = cand;
                }
            }
        }

        Vector2f goalAnchor;
        if (bestRallyFriend != null) {
            goalAnchor = new Vector2f(
                    bestRallyFriend.centroid.x,
                    bestRallyFriend.centroid.y + retreatDirY * 520f);
        } else if (myGroup != null && (myGroup.fleetSafeCorridorCenter.x != 0f || myGroup.fleetSafeCorridorCenter.y != 0f)) {
            goalAnchor = myGroup.fleetSafeCorridorCenter;
        } else {
            goalAnchor = new Vector2f(div.centroid.x * 0.65f, div.centroid.y + retreatDirY * 1800f);
        }

        float gx = goalAnchor.x - div.centroid.x;
        float gy = goalAnchor.y - div.centroid.y;
        float gLen = (float) Math.sqrt(gx * gx + gy * gy);
        float baseAngDeg = (gLen > 40f)
                ? (float) Math.toDegrees(Math.atan2(gy, gx))
                : (retreatDirY < 0f ? -90f : 90f);

        float avgShieldArc = computeDivisionAvgShieldArc(div);
        float bestRayCost = Float.MAX_VALUE;
        float bestDx = (float) Math.cos(Math.toRadians(baseAngDeg));
        float bestDy = (float) Math.sin(Math.toRadians(baseAngDeg));

        for (int step = -4; step <= 4; step++) {
            float angDeg = baseAngDeg + step * 16f;
            float rad = (float) Math.toRadians(angDeg);
            float rdx = (float) Math.cos(rad);
            float rdy = (float) Math.sin(rad);

            Vector2f midPt = new Vector2f(div.centroid.x + rdx * 780f, div.centroid.y + rdy * 780f);
            Vector2f farPt = new Vector2f(div.centroid.x + rdx * 1500f, div.centroid.y + rdy * 1500f);

            // Reject rays that slam into a map wall
            float wallClear = computeDirectionalBoundaryClearance(engine, div.centroid, rdx, rdy, 180f);
            if (wallClear < 950f) continue;

            PointFirepowerEval midEval = evaluatePoint(engine, div.side, midPt, avgShieldArc);
            PointFirepowerEval farEval = evaluatePoint(engine, div.side, farPt, avgShieldArc);
            float spawnCost = (computeEnemySpawnCorridorDanger(myGroup, midPt)
                    + computeEnemySpawnCorridorDanger(myGroup, farPt)) * 420f;
            float devPenalty = Math.abs(step) * 42f;
            float friendlyRelief = (midEval.friendlySustainedDot + farEval.friendlySustainedDot) * 0.35f;
            float cost = midEval.effectiveDanger * 0.65f + farEval.effectiveDanger * 0.45f
                    + spawnCost + devPenalty - friendlyRelief;
            if (cost < bestRayCost) {
                bestRayCost = cost;
                bestDx = rdx;
                bestDy = rdy;
            }
        }

        float stepDist = (gLen > 400f) ? Math.min(1450f, Math.max(1050f, gLen)) : 1250f;
        float outX = div.centroid.x + bestDx * stepDist;
        float outY = div.centroid.y + bestDy * stepDist;
        if (engine != null && engine.getMapHeight() > 2000f
                && (myGroup == null
                || (myGroup.currentPhase != DivisionModel.BattlePhase.FIGHTING_RETIREMENT
                && myGroup.missionContext != DivisionModel.MissionContextType.REARGUARD_ACTION))) {
            float halfW = engine.getMapWidth() > 2000f ? engine.getMapWidth() * 0.5f : 9000f;
            float halfH = engine.getMapHeight() * 0.5f;
            outX = clampVal(outX, -halfW * 0.76f, halfW * 0.76f);
            outY = clampVal(outY, -halfH * 0.74f, halfH * 0.74f);
        }
        outWaypoint.set(outX, outY);
        return bestRallyFriend;
    }

    /**
     * Computes a ship's live or peak weapon firepower score across all non-decorative weapons and fighter wings.
     * Reloading and disabled weapons produce less or zero firepower; phase ships are exempt from reload suppression.
     */
    private static boolean hasAnyPermanentlyDisabledWeapon(List<WeaponAPI> weapons) {
        if (weapons == null || weapons.isEmpty()) return false;
        for (int i = 0, n = weapons.size(); i < n; i++) {
            WeaponAPI w = weapons.get(i);
            if (w != null && w.isPermanentlyDisabled()) {
                return true;
            }
        }
        return false;
    }

    public static float computeShipLiveFirepowerScore(ShipAPI ship, boolean maxCapacityOnly) {
        if (ship == null || !ship.isAlive() || ship.isHulk()) return 0f;
        List<WeaponAPI> weapons = ship.getAllWeapons();
        if (maxCapacityOnly) {
            Float cachedStaticMax = shipStaticLiveMaxFpCache.get(ship);
            if (cachedStaticMax != null && !hasAnyPermanentlyDisabledWeapon(weapons)) {
                return cachedStaticMax;
            }
        }
        boolean isPhaseShip = ShipCapabilityProfile.hasTruePhaseCloak(ship);

        FluxTrackerAPI ft = ship.getFluxTracker();
        boolean overloadedOrVenting = !maxCapacityOnly && ft != null && ft.isOverloadedOrVenting();
        if (overloadedOrVenting) {
            return 2f;
        }
        float fluxMult = 1.0f;
        if (!maxCapacityOnly && !isPhaseShip && ship.getFluxLevel() > 0.72f) {
            fluxMult = clampVal(1.0f - (ship.getFluxLevel() - 0.72f) * 2.4f, 0.22f, 1.0f);
        }

        float score = 0f;
        boolean anyPermanentlyDisabled = false;
        if (weapons != null) {
            for (int i = 0; i < weapons.size(); i++) {
                WeaponAPI w = weapons.get(i);
                if (!isUsableCombatWeapon(w)) continue;
                if (w.isPermanentlyDisabled()) {
                    anyPermanentlyDisabled = true;
                    continue;
                }
                if (w.usesAmmo() && w.getMaxAmmo() <= 0) continue;
                if (!maxCapacityOnly) {
                    if (w.isDisabled()) continue;
                    if (w.usesAmmo() && w.getAmmo() <= 0) continue;
                }
                float range = w.getRange();
                if (range <= 50f) continue;

                float wScore = computeWeaponBaseAntiShipScore(w);
                if (!maxCapacityOnly && !isPhaseShip) {
                    float cdRem = w.getCooldownRemaining();
                    if (cdRem > 0.20f) {
                        float reloadMult = clampVal(1.0f - (cdRem - 0.20f) / 5.2f, 0.15f, 1.0f);
                        wScore *= reloadMult;
                    }
                }
                score += wScore * fluxMult;
            }
        }
        float effBays = computeEffectiveLiveBayCount(ship, maxCapacityOnly);
        if (effBays > 0f) {
            score += effBays * 135f * fluxMult;
        }
        if (isPhaseShip && ship.getVariant() != null && ship.getVariant().hasHullMod("phase_anchor")) {
            score *= 1.28f;
        }
        float result;
        if (score <= 0f && (ship.isStation() || ship.isStationModule() || ship.getParentStation() != null)) {
            result = 0f;
        } else {
            result = Math.max(5f, score);
        }
        if (maxCapacityOnly && !anyPermanentlyDisabled) {
            shipStaticLiveMaxFpCache.put(ship, result);
        }
        return result;
    }

    /**
     * Computes how much of {@code attacker}'s ready firepower can currently bear on {@code target}
     * (within weapon range and firing arc, graded against target shields vs armor).
     */
    public static float computeShipInRangeFirepowerAgainstTarget(ShipAPI attacker, ShipAPI target) {
        return computeShipInRangeFirepowerAgainstTarget(attacker, target, null, null, null, null, 0);
    }

    /**
     * Spec 01 C2-INV-15 / C2-INV-24: Pairwise in-range firepower with optional friendly-hull direct-fire shot-shadow
     * attenuation (guided missiles and strike-craft bays arc around allied hulls at 1.0x; direct-fire guns/beams blocked
     * by an allied non-fighter warship hull >= 24u radius along [attacker -> target] attenuate to 0.32x).
     */
    static float computeShipInRangeFirepowerAgainstTarget(
            ShipAPI attacker,
            ShipAPI target,
            float[] allyOccX,
            float[] allyOccY,
            float[] allyOccR,
            ShipAPI[] allyOccShips,
            int allyOccCount) {
        if (attacker == null || target == null || !attacker.isAlive() || !target.isAlive()) return 0f;
        FluxTrackerAPI ft = attacker.getFluxTracker();
        if (ft != null && ft.isOverloadedOrVenting()) return 0f;

        boolean isPhaseShip = ShipCapabilityProfile.hasTruePhaseCloak(attacker);
        float dist = distance(attacker.getLocation(), target.getLocation());
        int attackerBays = attacker.getNumFighterBays();
        float fScale = CombatPhysicsProfile.getFighterRangeScale(null);
        float bayEngageReach = 3200f * fScale;
        ShipFirepowerRose attackerRose = rosesByShipId.get(attacker.getId());
        if (attackerRose != null && attackerRose.initialized) {
            float maxR = Math.max(attackerRose.maxGeneralRange, attackerRose.maxPdRange);
            float maxCarrierOrGunR = (attackerBays > 0) ? Math.max(maxR, bayEngageReach) : maxR;
            if (dist > maxCarrierOrGunR * 1.08f + 50f) {
                return 0f;
            }
        } else {
            float fallbackReach = Math.max(3400f * CombatPhysicsProfile.getWeaponRangeScale(null),
                    attackerBays > 0 ? bayEngageReach + 200f : 3400f);
            if (dist > fallbackReach) {
                return 0f;
            }
        }
        float bearing = normalizeAngle360((float) Math.toDegrees(Math.atan2(
                target.getLocation().y - attacker.getLocation().y,
                target.getLocation().x - attacker.getLocation().x)));

        boolean targetShieldsActive = target.getShield() != null
                && target.getShield().getType() != ShieldAPI.ShieldType.NONE
                && target.getShield().getType() != ShieldAPI.ShieldType.PHASE
                && (target.getFluxTracker() == null || !target.getFluxTracker().isOverloadedOrVenting())
                && target.getFluxLevel() < 0.90f;

        boolean directFireBlockedByAlly = false;
        if (allyOccCount > 0 && dist > 140f && attacker.getLocation() != null && target.getLocation() != null) {
            float ax = attacker.getLocation().x;
            float ay = attacker.getLocation().y;
            float ux = (target.getLocation().x - ax) / dist;
            float uy = (target.getLocation().y - ay) / dist;
            for (int k = 0; k < allyOccCount; k++) {
                ShipAPI occ = allyOccShips[k];
                if (occ == attacker || occ == target || isSameStationHierarchy(attacker, occ)) continue;
                float rx = allyOccX[k] - ax;
                float ry = allyOccY[k] - ay;
                float proj = rx * ux + ry * uy;
                if (proj <= 55f || proj >= dist - 75f) continue;
                float perp = Math.abs(-rx * uy + ry * ux);
                if (perp <= allyOccR[k]) {
                    directFireBlockedByAlly = true;
                    break;
                }
            }
        }

        float inRangeScore = 0f;
        List<WeaponAPI> weapons = attacker.getAllWeapons();
        if (weapons != null) {
            for (int i = 0; i < weapons.size(); i++) {
                WeaponAPI w = weapons.get(i);
                if (!isUsableCombatWeapon(w) || w.isDisabled() || w.isPermanentlyDisabled()) continue;
                if (w.usesAmmo() && w.getAmmo() <= 0) continue;
                float range = w.getRange();
                if (range <= 50f || dist > range * 1.08f) continue;

                float mountWorldFacing = normalizeAngle360(attacker.getFacing() + w.getArcFacing());
                float rawArc = w.getArc() > 0f ? w.getArc() : 210f;
                float offAxis = Math.abs(shortestAngleDiffDeg(mountWorldFacing, bearing));
                if (offAxis > rawArc * 0.5f + 22f) continue;

                if (w.hasAIHint(AIHints.STRIKE) && dist > Math.max(1300f, range * 0.92f)) continue;
                DamageType dt = w.getDamageType();
                float defenseMatchMult = (dt == DamageType.KINETIC)
                        ? (targetShieldsActive ? 1.20f : 0.80f)
                        : (dt == DamageType.HIGH_EXPLOSIVE ? (targetShieldsActive ? 0.84f : 1.30f) : 1.0f);
                float wScore = computeWeaponBaseAntiShipScore(w) * defenseMatchMult;
                if (w.isBeam()) {
                    wScore *= CombatPhysicsProfile.evaluateBeamDamageMultiplier(attacker, w, dist);
                }
                if (directFireBlockedByAlly && w.getType() != WeaponType.MISSILE) {
                    wScore *= 0.32f;
                }
                if (!isPhaseShip) {
                    float cdRem = w.getCooldownRemaining();
                    if (cdRem > 0.20f) {
                        wScore *= clampVal(1.0f - (cdRem - 0.20f) / 5.2f, 0.15f, 1.0f);
                    }
                }
                inRangeScore += wScore;
            }
        }
        float effBays = computeEffectiveLiveBayCount(attacker, false);
        if (effBays > 0f && dist <= bayEngageReach) {
            inRangeScore += effBays * 125f;
        }
        return inRangeScore;
    }

    private static void updateDivisionFirepowerUptimeTelemetry(CombatEngineAPI engine, DivisionState div, float emaDt) {
        List<ShipAPI> alive = div.getAliveMembers();
        if (alive.isEmpty()) {
            div.liveFirepowerScore = 0f;
            div.maxFirepowerScore = 0f;
            div.weaponReadinessRatio = 0f;
            div.inRangeFirepowerScore = 0f;
            div.firepowerInRangeUptime = 0f;
            div.incomingInRangeFirepower = 0f;
            div.firepowerExchangeRatio = 1.0f;
            return;
        }

        float sumLive = 0f;
        float sumMax = 0f;
        float antiShieldSum = 0f;
        float antiArmorSum = 0f;
        float magReloadSum = 0f;
        float roseWeightSum = 0f;
        float shieldedFpSum = 0f;
        float armorExpFpSum = 0f;
        float defWeightSum = 0f;
        for (int i = 0; i < alive.size(); i++) {
            ShipAPI m = alive.get(i);
            float mMax = Math.max(1f, computeShipLiveFirepowerScore(m, true));
            sumLive += computeShipLiveFirepowerScore(m, false);
            sumMax += mMax;
            ShipFirepowerRose mRose = rosesByShipId.get(m.getId());
            if (mRose != null) {
                antiShieldSum += mRose.antiShieldShare * mMax;
                antiArmorSum += mRose.antiArmorShare * mMax;
                magReloadSum += mRose.magazineReloadingRatio * mMax;
                roseWeightSum += mMax;
            }
            if (!DivisionState.isShipUnable(m)) {
                float w = Math.max(2f, computeEffectiveShipCombatPower(m));
                defWeightSum += w;
                float sShare = computeShipActiveShieldDefenseShare(m);
                float aShare = isPhaseShip(m)
                        ? clampVal(0.45f + 0.55f * m.getFluxLevel(), 0.45f, 1.0f)
                        : (1.0f - sShare);
                shieldedFpSum += w * sShare;
                armorExpFpSum += w * aShare;
            }
        }
        div.liveFirepowerScore = sumLive;
        div.maxFirepowerScore = Math.max(sumLive, sumMax);
        div.weaponReadinessRatio = clampVal(sumLive / Math.max(1f, div.maxFirepowerScore), 0.08f, 1.0f);
        if (roseWeightSum > 0.1f) {
            div.antiShieldFirepowerRatio = antiShieldSum / roseWeightSum;
            div.antiArmorFirepowerRatio = antiArmorSum / roseWeightSum;
            div.magazineReloadingRatio = magReloadSum / roseWeightSum;
        }
        if (defWeightSum > 0.5f) {
            div.shieldedActiveDefenseShare = shieldedFpSum / defWeightSum;
            div.armorExposedDefenseShare = armorExpFpSum / defWeightSum;
            div.cachedDefenseAvgFlux = div.avgFluxLevel;
            div.defenseProfileReady = true;
        } else {
            div.defenseProfileReady = false;
        }

        if (engine == null) return;
        com.fs.starfarer.api.combat.CollisionGridAPI grid = engine.getAiGridShips();
        if (grid == null) grid = engine.getShipGrid();
        if (grid == null) return;

        List<ShipAPI> nearbyEnemies = new ArrayList<>();
        List<ShipAPI> nearbyFriendlies = new ArrayList<>();
        List<ShipAPI> nearbyLofFriendlies = new ArrayList<>();
        float inRangeGridSpan = Math.max(6800f,
                6800f * Math.max(CombatPhysicsProfile.getWeaponRangeScale(engine), CombatPhysicsProfile.getMapScale(engine)));
        Iterator<Object> iter = grid.getCheckIterator(div.centroid, inRangeGridSpan, inRangeGridSpan);
        while (iter != null && iter.hasNext()) {
            Object obj = iter.next();
            if (!(obj instanceof ShipAPI)) continue;
            ShipAPI es = (ShipAPI) obj;
            // Spec 01 C2-INV-25: Drifting dead wrecks (HULKs >= 40u radius) physically block ballistic/energy shots
            // (37.4% of occluded frames in live 60+ kill battles); register them in `nearbyLofFriendlies` (and large
            // cruiser/capital wrecks >= 85u in `nearbyFriendlies`) so gun lines unmask laterally around dead hulks!
            if (es.isHulk()) {
                if (!es.isFighter() && !es.isPhased() && es.getLocation() != null) {
                    if (es.getCollisionRadius() >= 85f) {
                        nearbyFriendlies.add(es);
                    }
                    if (es.getCollisionRadius() >= 40f) {
                        nearbyLofFriendlies.add(es);
                    }
                }
                continue;
            }
            if ((!DivisionAutoFormer.isEligibleCombatHull(es) && !isStationOrModuleCombatUnit(es))
                    || DivisionState.isShipUnable(es)) continue;
            if (es.getOwner() == div.side) {
                if (!es.isFighter() && !es.isPhased() && es.getLocation() != null) {
                    if (es.getCollisionRadius() >= 55f) {
                        nearbyFriendlies.add(es);
                    }
                    if (es.getCollisionRadius() >= 24f) {
                        nearbyLofFriendlies.add(es);
                    }
                }
                continue;
            }
            if (!OtcAI.isShipVisibleToSide(engine, div.side, es)) continue;
            nearbyEnemies.add(es);
        }

        float sumInRangeOut = 0f;
        float sumInRangeIn = 0f;
        int numAlive = alive.size();
        int numEnemies = nearbyEnemies.size();
        float[] shipOutFp = new float[numAlive];
        float[] shipInFp = new float[numAlive];
        float lofCheckedWeight = 0f;
        float lofBlockedWeight = 0f;
        float lofUnmaskSignAccum = 0f;
        if (numEnemies > 0) {
            int fOccCap = Math.min(48, nearbyFriendlies.size());
            float[] fOccX = fOccCap > 0 ? new float[fOccCap] : null;
            float[] fOccY = fOccCap > 0 ? new float[fOccCap] : null;
            float[] fOccR = fOccCap > 0 ? new float[fOccCap] : null;
            ShipAPI[] fOccShips = fOccCap > 0 ? new ShipAPI[fOccCap] : null;
            int fOccCount = 0;
            for (int k = 0; k < fOccCap; k++) {
                ShipAPI fs = nearbyFriendlies.get(k);
                fOccX[fOccCount] = fs.getLocation().x;
                fOccY[fOccCount] = fs.getLocation().y;
                fOccR[fOccCount] = clampVal(fs.getCollisionRadius() * 0.92f, 65f, 240f);
                fOccShips[fOccCount] = fs;
                fOccCount++;
            }

            int lofCap = Math.min(64, nearbyLofFriendlies.size());
            float[] lofX = lofCap > 0 ? new float[lofCap] : null;
            float[] lofY = lofCap > 0 ? new float[lofCap] : null;
            float[] lofR = lofCap > 0 ? new float[lofCap] : null;
            ShipAPI[] lofShips = lofCap > 0 ? new ShipAPI[lofCap] : null;
            int lofCount = 0;
            for (int k = 0; k < lofCap; k++) {
                ShipAPI fs = nearbyLofFriendlies.get(k);
                lofX[lofCount] = fs.getLocation().x;
                lofY[lofCount] = fs.getLocation().y;
                lofR[lofCount] = clampVal(fs.getCollisionRadius() * 0.90f, 26f, 240f);
                lofShips[lofCount] = fs;
                lofCount++;
            }

            int eOccCap = Math.min(48, numEnemies);
            float[] eOccX = eOccCap > 1 ? new float[eOccCap] : null;
            float[] eOccY = eOccCap > 1 ? new float[eOccCap] : null;
            float[] eOccR = eOccCap > 1 ? new float[eOccCap] : null;
            ShipAPI[] eOccShips = eOccCap > 1 ? new ShipAPI[eOccCap] : null;
            int eOccCount = 0;
            if (eOccCap > 1) {
                for (int k = 0; k < eOccCap; k++) {
                    ShipAPI es = nearbyEnemies.get(k);
                    if (es.isFighter() || es.isPhased() || es.getLocation() == null || es.getCollisionRadius() < 55f) continue;
                    eOccX[eOccCount] = es.getLocation().x;
                    eOccY[eOccCount] = es.getLocation().y;
                    eOccR[eOccCount] = clampVal(es.getCollisionRadius() * 0.92f, 65f, 240f);
                    eOccShips[eOccCount] = es;
                    eOccCount++;
                }
            }

            // Compute each attacker->target pair's in-range firepower ONCE per tick (outFp[i][j] and inFp[j][i]).
            // Each enemy splits its fire among the ships of ours it can reach, so a ship's expected incoming fire is
            // sum_e(inFp(e->m) / targetsInReachOf(e)); comparable to its own single-target outgoing fire.
            float[][] inFpPair = new float[numEnemies][numAlive];
            int[] targetsInReach = new int[numEnemies];
            for (int j = 0; j < numEnemies; j++) {
                ShipAPI e = nearbyEnemies.get(j);
                float[] row = inFpPair[j];
                int c = 0;
                float bestIn = 0f;
                for (int i = 0; i < numAlive; i++) {
                    float inFp = computeShipInRangeFirepowerAgainstTarget(
                            e, alive.get(i), eOccX, eOccY, eOccR, eOccShips, eOccCount);
                    row[i] = inFp;
                    if (inFp > 0f) c++;
                    if (inFp > bestIn) bestIn = inFp;
                }
                targetsInReach[j] = Math.max(1, c);
                sumInRangeIn += bestIn;
            }
            for (int i = 0; i < numAlive; i++) {
                ShipAPI m = alive.get(i);
                float bestOut = 0f;
                ShipAPI bestEnemy = null;
                float nearestEnemyDist = Float.MAX_VALUE;
                ShipAPI nearestEnemy = null;
                float totalInOnShip = 0f;
                for (int j = 0; j < numEnemies; j++) {
                    ShipAPI e = nearbyEnemies.get(j);
                    float outFp = computeShipInRangeFirepowerAgainstTarget(
                            m, e, fOccX, fOccY, fOccR, fOccShips, fOccCount);
                    if (outFp > bestOut) {
                        bestOut = outFp;
                        bestEnemy = e;
                    }
                    if (m.getLocation() != null && e.getLocation() != null) {
                        float edx = e.getLocation().x - m.getLocation().x;
                        float edy = e.getLocation().y - m.getLocation().y;
                        float ed2 = edx * edx + edy * edy;
                        if (ed2 < nearestEnemyDist) {
                            nearestEnemyDist = ed2;
                            nearestEnemy = e;
                        }
                    }
                    totalInOnShip += inFpPair[j][i] / targetsInReach[j];
                }
                shipOutFp[i] = bestOut;
                shipInFp[i] = totalInOnShip;
                sumInRangeOut += bestOut;

                // Spec 01 C2-INV-24: Measure direct-fire line-of-fire occlusion on ships within direct weapon range
                ShipAPI refTgt = (bestEnemy != null) ? bestEnemy : nearestEnemy;
                float dirRange = estimateMaxDirectWeaponRange(m);
                if (lofCount > 0 && refTgt != null && dirRange > 150f
                        && m.getLocation() != null && refTgt.getLocation() != null) {
                    float tdx = refTgt.getLocation().x - m.getLocation().x;
                    float tdy = refTgt.getLocation().y - m.getLocation().y;
                    float tDist = (float) Math.sqrt(tdx * tdx + tdy * tdy);
                    if (tDist > 130f && tDist <= dirRange * 1.08f + 90f) {
                        float mw = Math.max(1f, computeEffectiveShipCombatPower(m));
                        lofCheckedWeight += mw;
                        float tux = tdx / tDist;
                        float tuy = tdy / tDist;
                        for (int k = 0; k < lofCount; k++) {
                            ShipAPI occ = lofShips[k];
                            if (occ == m || occ == refTgt || isSameStationHierarchy(m, occ)) continue;
                            float rx = lofX[k] - m.getLocation().x;
                            float ry = lofY[k] - m.getLocation().y;
                            float proj = rx * tux + ry * tuy;
                            if (proj <= 50f || proj >= tDist - 65f) continue;
                            float signedPerp = -rx * tuy + ry * tux;
                            if (Math.abs(signedPerp) <= lofR[k] + 18f) {
                                lofBlockedWeight += mw;
                                // Negative signedPerp means blocker sits to starboard of ray -> unmask port (+1), and vice versa
                                lofUnmaskSignAccum += (signedPerp >= 0f ? -1f : 1f) * mw;
                                break;
                            }
                        }
                    }
                }
            }
        }
        float instLofFrac = (lofCheckedWeight > 0.5f) ? clampVal(lofBlockedWeight / lofCheckedWeight, 0f, 1f) : 0f;
        float lofAlpha = scaleEmaWeightForDt(0.42f, emaDt);
        div.friendlyLofOccludedFraction = div.friendlyLofOccludedFraction * (1.0f - lofAlpha) + instLofFrac * lofAlpha;
        if (Math.abs(lofUnmaskSignAccum) > 0.25f) {
            div.friendlyLofUnmaskSign = Math.signum(lofUnmaskSignAccum);
        } else if (instLofFrac < 0.10f) {
            div.friendlyLofUnmaskSign = 0f;
        }

        div.inRangeFirepowerScore = sumInRangeOut;
        div.incomingInRangeFirepower = sumInRangeIn;
        float instUptime = clampVal(sumInRangeOut / Math.max(1f, sumLive), 0f, 1f);
        if (div.firepowerInRangeUptime <= 0.001f) {
            div.firepowerInRangeUptime = instUptime;
        } else {
            float uptimeAlpha = scaleEmaWeightForDt(0.45f, emaDt);
            div.firepowerInRangeUptime = div.firepowerInRangeUptime * (1.0f - uptimeAlpha) + instUptime * uptimeAlpha;
        }
        div.firepowerExchangeRatio = (sumInRangeOut + 25f) / Math.max(25f, sumInRangeIn + 25f);

        updateDivisionZonesAndRankRelief(engine, div, alive, nearbyEnemies, shipOutFp, shipInFp, emaDt);
    }

    public static boolean ZONE_DEBUG = false;
    public static float zoneDbgN, zoneDbgIn, zoneDbgOut, zoneDbgCordon;

    /** Longest live non-missile, non-PD direct-fire weapon range on {@code s} (0 when it has none). */
    static float estimateMaxDirectWeaponRange(ShipAPI s) {
        if (s == null || s.getAllWeapons() == null) return 0f;
        Float cached = weaponMaxDirectRangeCache.get(s);
        if (cached != null) return cached;
        float best = 0f;
        for (WeaponAPI w : s.getAllWeapons()) {
            if (!isUsableCombatWeapon(w) || w.isPermanentlyDisabled() || w.getType() == WeaponType.MISSILE) continue;
            if (w.hasAIHint(AIHints.PD_ONLY) || (w.hasAIHint(AIHints.PD) && w.getSize() == WeaponSize.SMALL)) continue;
            float effRange = PermanentDivisionManager.applyShipWeaponRangeThreshold(
                    s.getMutableStats(), s.getVariant(), w.getType(), w.getRange());
            if (w.isBeam() && CombatPhysicsProfile.isBeamDropoffActive(s)) {
                effRange = CombatPhysicsProfile.resolveEffectiveTacticalBeamRange(s, w);
            }
            if (effRange > best) best = effRange;
        }
        weaponMaxDirectRangeCache.put(s, best);
        return best;
    }

    /**
     * Evaluates the T-S-F-C Tactical Zone (Safe Zone, Overmatch Band, Engagement Zone, Kill Zone) and
     * Intra-Division Rank Relief state (FRONT_ENGAGEMENT vs RELIEF_SAFE) for each member of {@code div},
     * plus samples the enemy firepower field behind {@code div} to find the exact safe relief-rank depth.
     */
    private static void updateDivisionZonesAndRankRelief(
            CombatEngineAPI engine,
            DivisionState div,
            List<ShipAPI> alive,
            List<ShipAPI> nearbyEnemies,
            float[] shipOutFp,
            float[] shipInFp,
            float emaDt) {

        if (alive == null || alive.isEmpty()) {
            div.inDoubleLineRelief = false;
            div.strikeZoneShipCount = 0;
            div.engagementZoneShipCount = 0;
            div.safeZoneShipCount = 0;
            div.engagementZoneTsf = 0f;
            div.activeZoneRegime = DivisionModel.DivisionZoneRegime.ENGAGE_LINE;
            div.zoneCurvature = 0f;
            return;
        }

        boolean inKillZoneCordon = div.crossfireCordonIndex >= 0.45f && div.localEnemyStrength >= 10f;
        boolean fixingMission = div.isDesignatedMainEffort
                || div.currentIntent == DivisionIntentType.FORM_LINE_AND_FIX;
        float enterReliefFlux = fixingMission ? 0.70f : 0.66f;
        float enterReliefHardFlux = fixingMission ? 0.56f : 0.52f;
        float exitReliefFlux = 0.26f;

        int effectiveLineShips = 0;
        int freshFrontCandidates = 0;
        for (int i = 0; i < alive.size(); i++) {
            ShipAPI am = alive.get(i);
            if (am != null && !am.isRetreating() && !DivisionState.isShipUnable(am)) {
                effectiveLineShips++;
                boolean amOvl = am.getFluxTracker() != null && am.getFluxTracker().isOverloadedOrVenting();
                if (!amOvl && am.getFluxLevel() < 0.38f && am.getHullLevel() >= 0.72f
                        && !ShipCaptainAI.isSurvivalBreakOffActive(am)) {
                    freshFrontCandidates++;
                }
            }
        }
        // In a 2-ship division on combat maps (or any non-anvil/light/phase/carrier pair), pulling one hull 750u+ into a rear
        // relief rank leaves its lone partner to take 100% of enemy focus fire alone; require genuinely high flux stress!
        DivisionArchetype arch = div.archetype;
        boolean nonDurableAnvilPair = effectiveLineShips <= 2
                && !div.isDurableLineAnvil()
                && (engine == null || engine.getMapHeight() >= 11500f);
        boolean fragileTwoShipPair = effectiveLineShips <= 2
                && (nonDurableAnvilPair
                || (arch != null && (arch.isLightSkirmisherArchetype()
                || arch.isDestroyerArchetype()
                || arch.isCarrierArchetype()))
                || div.maxAnvilDurability < 75000f);
        if (fragileTwoShipPair) {
            enterReliefFlux = Math.max(enterReliefFlux, 0.72f);
            enterReliefHardFlux = Math.max(enterReliefHardFlux, 0.60f);
        } else if (freshFrontCandidates >= 1 && effectiveLineShips >= 3) {
            // Spec 01 C2-INV-30: Rotate fluxed/battered ships back to RELIEF_SAFE earlier when fresh sisters wait,
            // while keeping healthy (hull>=60%) warships above BasicShipAI's 0.45 safe-vent floor so 100%-HP cruisers
            // aren't exiled into non-venting BACK_OFF at 37% hard flux!
            enterReliefFlux = Math.max(0.58f, enterReliefFlux - 0.06f);
            enterReliefHardFlux = Math.max(0.47f, enterReliefHardFlux - 0.05f);
        }

        float avgShipMaxAnvil = div.maxAnvilDurability > 1f
                ? (div.maxAnvilDurability / Math.max(1, effectiveLineShips))
                : 0f;

        int frontCount = 0;
        int reliefCount = 0;
        float frontFp = 0f;

        for (int i = 0; i < alive.size(); i++) {
            ShipAPI m = alive.get(i);
            if (m == null || m.getId() == null) continue;
            String id = m.getId();
            if (m.isRetreating() || DivisionState.isShipUnable(m)) {
                // Never count a retreating or disabled hull as holding the Front-Rank Engagement Zone!
                div.shipZoneTypeByShipId.put(id, TacticalZoneType.SAFE_ZONE);
                div.shipRankStateByShipId.put(id, ShipRankState.RELIEF_SAFE);
                continue;
            }
            float outFp = shipOutFp[i];
            float inFp = shipInFp[i];

            if (ZONE_DEBUG && div.side == 0 && i == 0) {
                zoneDbgN++; zoneDbgIn += inFp; zoneDbgOut += outFp; if (inKillZoneCordon) zoneDbgCordon++;
            }
            TacticalZoneType zone;
            // Incoming is an upper bound (enemy fire on our other units is not excluded), so ratios are calibrated
            // against the observed ~3:1 in:out baseline of an even exchange.
            if (inKillZoneCordon || (inFp > 150f && inFp > outFp * 6.0f)) {
                zone = TacticalZoneType.KILL_ZONE;
            } else if (inFp <= 12f && outFp <= 10f) {
                zone = TacticalZoneType.SAFE_ZONE;
            } else if (outFp > 15f && inFp <= outFp * 1.2f) {
                zone = TacticalZoneType.OVERMATCH_BAND;
            } else {
                zone = TacticalZoneType.ENGAGEMENT_ZONE;
            }
            div.shipZoneTypeByShipId.put(id, zone);

            boolean ovlOrVent = m.getFluxTracker() != null && m.getFluxTracker().isOverloadedOrVenting();
            float flux = m.getFluxLevel();
            float hardFrac = (m.getFluxTracker() != null && m.getFluxTracker().getMaxFlux() > 1f)
                    ? (m.getFluxTracker().getHardFlux() / m.getFluxTracker().getMaxFlux())
                    : (flux * 0.55f);
            boolean shieldlessTank = isShieldlessArmorTank(m);
            boolean phaseHull = isPhaseShip(m);
            boolean narrowShieldInCordon = hasNarrowFrontShield(m) && div.crossfireCordonIndex >= 0.36f;
            float armorIntegrity = shieldlessTank ? computeShipArmorIntegrityRatio(m) : 1.0f;
            boolean crippledOrExhausted = isShipCrippledOrPeakExhausted(m);
            ShipFirepowerRose mRose = getShipRose(m);
            boolean magReloading = mRose != null
                    && mRose.magazineReloadingRatio >= 0.72f
                    && flux >= 0.50f
                    && !m.isCapital();

            // Within mixed divisions (e.g. Onslaught + lighter Cruiser, or Amaterasu + glass Conquest),
            // rotate physically fragile members out earlier while heavier anvil hulls stay in the front rank longer!
            float durabilityFluxOffset = 0f;
            if (effectiveLineShips >= 2 && avgShipMaxAnvil > 1000f) {
                float shipMaxAnvil = computeShipAnvilDurability(m, true);
                if (shipMaxAnvil < avgShipMaxAnvil * 0.72f) {
                    durabilityFluxOffset = -0.07f;
                } else if (shipMaxAnvil > avgShipMaxAnvil * 1.25f) {
                    durabilityFluxOffset = +0.06f;
                }
            }

            float shipEnterFlux = enterReliefFlux
                    + durabilityFluxOffset
                    + (shieldlessTank && m.getHullLevel() >= 0.62f && armorIntegrity >= 0.52f ? 0.12f : 0f)
                    - (narrowShieldInCordon ? 0.08f : 0f);
            float effectiveStressFlux = phaseHull ? Math.max(flux, hardFrac * 1.25f) : flux;

            ShipRankState prevState = div.shipRankStateByShipId.get(id);
            ShipRankState nextState;
            boolean captainBreakingOff = ShipCaptainAI.isSurvivalBreakOffActive(m);
            float shipProjFwd = 0f;
            if (div.centroid != null && m.getLocation() != null
                    && (Math.abs(div.formationHeadingX) > 0.01f || Math.abs(div.formationHeadingY) > 0.01f)) {
                shipProjFwd = (m.getLocation().x - div.centroid.x) * div.formationHeadingX
                        + (m.getLocation().y - div.centroid.y) * div.formationHeadingY;
            }
            if (prevState == ShipRankState.RELIEF_SAFE) {
                boolean stuckBelowVentFloorInSafe = zone == TacticalZoneType.SAFE_ZONE
                        && !ovlOrVent
                        && !captainBreakingOff
                        && !magReloading
                        && !crippledOrExhausted
                        && !phaseHull
                        && effectiveStressFlux < 0.46f;
                boolean stillRecovering = !stuckBelowVentFloorInSafe
                        && (ovlOrVent
                        || captainBreakingOff
                        || effectiveStressFlux >= exitReliefFlux
                        || magReloading
                        || (crippledOrExhausted && flux >= 0.18f));
                if (stillRecovering) {
                    nextState = ShipRankState.RELIEF_SAFE;
                } else {
                    nextState = (shipProjFwd < -220f && div.localEnemyStrength >= 4f)
                            ? ShipRankState.RETURNING_FRONT
                            : ShipRankState.FRONT_ENGAGEMENT;
                }
            } else {
                boolean shieldlessArmorDepleted = shieldlessTank
                        && (m.getHullLevel() < 0.56f || armorIntegrity < 0.38f)
                        && div.localEnemyStrength >= 8f;
                boolean damagedWithFreshRelief = freshFrontCandidates >= 1
                        && effectiveLineShips >= 3
                        && m.getHullLevel() < 0.60f
                        && (flux >= 0.42f || hardFrac >= 0.28f);
                boolean needsRelief = ovlOrVent
                        || captainBreakingOff
                        || crippledOrExhausted
                        || shieldlessArmorDepleted
                        || damagedWithFreshRelief
                        || magReloading
                        || effectiveStressFlux >= shipEnterFlux
                        || (!shieldlessTank && hardFrac >= enterReliefHardFlux)
                        || (m.getHullLevel() < 0.50f && flux >= 0.42f);
                if (needsRelief) {
                    nextState = ShipRankState.RELIEF_SAFE;
                } else if (prevState == ShipRankState.RETURNING_FRONT
                        && shipProjFwd < -160f
                        && div.localEnemyStrength >= 4f) {
                    nextState = ShipRankState.RETURNING_FRONT;
                } else {
                    nextState = ShipRankState.FRONT_ENGAGEMENT;
                }
            }
            div.shipRankStateByShipId.put(id, nextState);
            if (nextState == ShipRankState.RELIEF_SAFE) {
                reliefCount++;
            } else {
                frontCount++;
                frontFp += computeEffectiveShipCombatPower(m);
            }
        }

        div.engagementZoneShipCount = frontCount;
        div.safeZoneShipCount = reliefCount;
        div.engagementZoneTsf = frontFp;

        if (inKillZoneCordon) {
            div.currentDivisionZone = TacticalZoneType.KILL_ZONE;
        } else if (div.incomingInRangeFirepower <= 15f && div.inRangeFirepowerScore <= 12f) {
            div.currentDivisionZone = TacticalZoneType.SAFE_ZONE;
        } else if (div.inRangeFirepowerScore > 25f && div.incomingInRangeFirepower <= div.inRangeFirepowerScore * 0.45f) {
            div.currentDivisionZone = TacticalZoneType.OVERMATCH_BAND;
        } else {
            div.currentDivisionZone = TacticalZoneType.ENGAGEMENT_ZONE;
        }

        // Minimum Front Rule for Defensive Rank Relief: keep a second rank as long as the division is not trapped
        // in a 3-sided U-cordon Kill Zone AND at least half the division's active non-retreating ships (or >= 45% of
        // its FP with >= 2 active ships) remain healthy in the Front-Rank Engagement Zone.
        int n = effectiveLineShips;
        boolean minFrontMaintained = n >= 2 && (frontCount >= Math.max(1, (n + 1) / 2)
                || (n >= 3 && frontCount >= 1 && frontFp >= div.getLiveTsfPower() * 0.45f));
        boolean defensiveRankRelief = !inKillZoneCordon
                && !div.archetype.isCarrierArchetype()
                && div.archetype != DivisionArchetype.SERVICE_GROUP
                && n >= 2
                && reliefCount >= 1
                && minFrontMaintained;

        // Offensive Depth Column: when the division has local Space advantage (localForceRatio >= 1.30) and wants to
        // spearhead through a narrow enemy gap, stack healthy ships 1-2 wide into a deep column (Line Ahead / Wedge)
        // so the rear ships fire over the front instead of standing off to the side!
        boolean offensiveDepthColumn = !inKillZoneCordon
                && !div.archetype.isCarrierArchetype()
                && div.archetype != DivisionArchetype.SERVICE_GROUP
                && n >= 4
                && reliefCount == 0
                && div.localForceRatio >= 1.30f
                && div.currentIntent == DivisionIntentType.PRESS_HOME
                && div.avgFluxLevel < 0.42f;

        div.inDoubleLineRelief = defensiveRankRelief || offensiveDepthColumn;
        div.depthFormationMode = defensiveRankRelief ? -1 : (offensiveDepthColumn ? 1 : 0);
        if (!div.inDoubleLineRelief && !div.assignedReliefSlotByShipId.isEmpty()) {
            div.assignedReliefSlotByShipId.clear();
        }

        // Sample the enemy firepower field along the retreat axis (-fwd) to find the exact Relief-Rank Safe Zone depth
        float retreatDirX = -div.formationHeadingX;
        float retreatDirY = -div.formationHeadingY;
        if (Math.abs(retreatDirX) < 0.01f && Math.abs(retreatDirY) < 0.01f) {
            retreatDirX = 0f;
            retreatDirY = (div.side == 0) ? -1f : 1f;
        }
        float wScaleRelief = CombatPhysicsProfile.getWeaponRangeScale(engine);
        float chosenDepth = 520f * wScaleRelief;
        if (!nearbyEnemies.isEmpty() && div.centroid != null) {
            float[] sampleDepths = {480f * wScaleRelief, 620f * wScaleRelief, 780f * wScaleRelief, 960f * wScaleRelief};
            for (int dIdx = 0; dIdx < sampleDepths.length; dIdx++) {
                float candDepth = sampleDepths[dIdx];
                float sx = div.centroid.x + retreatDirX * candDepth;
                float sy = div.centroid.y + retreatDirY * candDepth;
                float enemyFireAtSample = 0f;
                for (int j = 0; j < nearbyEnemies.size(); j++) {
                    ShipAPI e = nearbyEnemies.get(j);
                    float eRange = estimateMaxDirectWeaponRange(e);
                    if (eRange <= 100f) eRange = 1050f;
                    float dx = sx - e.getLocation().x;
                    float dy = sy - e.getLocation().y;
                    if (dx * dx + dy * dy <= (eRange * 1.04f) * (eRange * 1.04f)) {
                        enemyFireAtSample += computeShipLiveFirepowerScore(e, false);
                    }
                }
                chosenDepth = candDepth;
                if (enemyFireAtSample <= Math.max(15f, div.incomingInRangeFirepower * 0.12f)) {
                    break;
                }
            }
        }
        div.reliefRankDepth = chosenDepth;
        if (div.centroid != null) {
            div.safeZonePoint.set(
                    div.centroid.x + retreatDirX * chosenDepth,
                    div.centroid.y + retreatDirY * chosenDepth);
        }

        // Cantabrian Circle (offensive / defensive) on circular formations:
        // Offensive when locally overmatching (orbit & fire), defensive when venting / absorbing heavy fire
        // (rotate exposed ships through the protected inner arc).
        boolean circularFormation = div.activeFormation == PermanentDivisionManager.DivisionFormation.CIRCLE
                || div.activeFormation == PermanentDivisionManager.DivisionFormation.PROTECTIVE_CIRCLE;
        div.cantabrianCircleActive = circularFormation && n >= 3;
        div.cantabrianOffensive = div.localForceRatio >= 1.05f && div.avgFluxLevel < 0.55f;
        float cantabrianDtScale = clampVal(emaDt, 0.02f, 1.5f) / CANONICAL_C2_DT;
        div.cantabrianPhase += (div.cantabrianOffensive ? 0.055f : -0.045f) * cantabrianDtScale;
        if (div.cantabrianPhase > 2f * Math.PI) div.cantabrianPhase -= 2f * Math.PI;
        else if (div.cantabrianPhase < 0f) div.cantabrianPhase += 2f * Math.PI;

        // 3-Band TSFC Engagement Zone Evaluation (STRIKE / ENGAGE / REAR) & Time-for-Firepower Strike Calculus:
        updateDivisionStrikeRangeAndZoneRegime(engine, div, alive, effectiveLineShips, frontCount, reliefCount, inKillZoneCordon);
    }

    private static final int[] STRIKE_BOW_SECTORS = {22, 23, 0, 1, 2};
    private static final int[] STRIKE_PORT_SECTORS = {4, 5, 6, 7, 8};
    private static final int[] STRIKE_STBD_SECTORS = {16, 17, 18, 19, 20};

    private static float peakArcRawPower(ShipFirepowerRose rose, int[] sectors) {
        float peak = 0f;
        for (int i = 0; i < sectors.length; i++) {
            int sec = sectors[i];
            float v = rose.shortDot[sec] + rose.sustainedDot[sec] * 0.65f + rose.alpha[sec] * 0.20f;
            if (v > peak) peak = v;
        }
        return peak;
    }

    /**
     * Evaluates a division's live `strikeRange`, Time-for-Firepower calculus (`strikeFirepowerGainRatio` vs
     * escape Time cost -> `strikeTimeAdvantageScore`), 3-band Engagement Zone Regime (`STRIKE_ENVELOP`,
     * `STRIKE_SPEARHEAD`, `ENGAGE_LINE`, `REAR_RELIEF`, `DEFENSIVE_SCREEN`), `strikeZoneShipCount`, and
     * TSFC deformation curvature (`zoneCurvature` in `[-1..+1]`).
     */
    public static void updateDivisionStrikeRangeAndZoneRegime(
            CombatEngineAPI engine,
            DivisionState div,
            List<ShipAPI> alive,
            int effectiveLineShips,
            int frontCount,
            int reliefCount,
            boolean inKillZoneCordon) {
        if (div == null || alive == null || alive.isEmpty()) return;
        if (div.archetype != null
                && (div.archetype.isCarrierArchetype()
                || div.archetype == DivisionArchetype.SERVICE_GROUP)) {
            div.activeZoneRegime = DivisionModel.DivisionZoneRegime.DEFENSIVE_SCREEN;
            div.strikeZoneShipCount = 0;
            div.strikeFirepowerGainRatio = 0f;
            div.strikeTimeAdvantageScore = -1f;
            div.zoneCurvature = -0.35f;
            return;
        }

        float wScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        float engageR = Math.max(420f * wScale, (div.standoffRange > 250f) ? div.standoffRange : div.avgEngageRange);
        if (div.strikeRange <= 150f || div.strikeRange > engageR * 0.94f) {
            div.strikeRange = PermanentDivisionManager.clampDivisionStrikeRangeToStandoff(div);
        }
        float strikeR = Math.max(360f * wScale, Math.min(engageR * 0.92f, div.strikeRange));

        // 1. Sample each ship's dominant firing arc (bow OR port/starboard broadside) at Engage range (`engageR`)
        //    vs Strike range (`strikeR`) using a single symmetric firepower metric so dual-broadside hulls
        //    (Conquest/Odyssey) evaluate their real main batteries and high-alpha long-range snipers never
        //    hallucinate phantom close-range firepower gain from asymmetric alpha weights!
        float fpAtEngage = 0f;
        float fpAtStrike = 0f;
        float minAlphaShortReach = Float.MAX_VALUE;
        int measuredRoses = 0;
        float softBand = 220f * wScale;
        float alphaSoftBand = 200f * wScale;
        for (int i = 0, n = alive.size(); i < n; i++) {
            ShipAPI s = alive.get(i);
            if (s == null || DivisionState.isShipUnable(s)) continue;
            ShipFirepowerRose rose = getShipRose(s);
            if (rose == null || !rose.initialized) continue;
            measuredRoses++;

            float bowPeak = peakArcRawPower(rose, STRIKE_BOW_SECTORS);
            float portPeak = peakArcRawPower(rose, STRIKE_PORT_SECTORS);
            float stbdPeak = peakArcRawPower(rose, STRIKE_STBD_SECTORS);
            int[] domSectors = STRIKE_BOW_SECTORS;
            if (portPeak > bowPeak * 1.08f && portPeak >= stbdPeak) {
                domSectors = STRIKE_PORT_SECTORS;
            } else if (stbdPeak > bowPeak * 1.08f && stbdPeak > portPeak) {
                domSectors = STRIKE_STBD_SECTORS;
            }

            float shipFpE = 0f;
            float shipFpS = 0f;
            float bestDomCloseR = 0f;
            for (int bi = 0; bi < domSectors.length; bi++) {
                int sec = domSectors[bi];
                float shR = (rose.shortRange[sec] > 80f) ? rose.shortRange[sec]
                        : ((rose.sustainedRange[sec] > 80f) ? rose.sustainedRange[sec] : rose.generalRange[sec]);
                float suR = (rose.sustainedRange[sec] > 80f) ? rose.sustainedRange[sec] : shR;
                float aR = (rose.alphaRange[sec] > 80f) ? rose.alphaRange[sec] : shR;
                float secDeg = sec * SECTOR_DEG;
                float eBeam = resolveRoseLiveBeamScale(rose, secDeg, engageR);
                float sBeam = resolveRoseLiveBeamScale(rose, secDeg, strikeR);
                float eScore = (rose.sustainedDot[sec] * computeHorizonRangeFactor(engageR, suR, softBand) * 0.45f
                        + rose.shortDot[sec] * computeHorizonRangeFactor(engageR, shR, softBand) * 0.35f
                        + (rose.alpha[sec] * 0.35f) * computeHorizonRangeFactor(engageR, aR, alphaSoftBand) * 0.20f) * eBeam;
                float sScore = (rose.sustainedDot[sec] * computeHorizonRangeFactor(strikeR, suR, softBand) * 0.45f
                        + rose.shortDot[sec] * computeHorizonRangeFactor(strikeR, shR, softBand) * 0.35f
                        + (rose.alpha[sec] * 0.35f) * computeHorizonRangeFactor(strikeR, aR, alphaSoftBand) * 0.20f) * sBeam;
                if (eScore > shipFpE) shipFpE = eScore;
                if (sScore > shipFpS) shipFpS = sScore;
                float closeR = Math.min(aR > 150f ? aR : 9999f, shR > 150f ? shR : 9999f);
                if (closeR < 9000f && closeR > bestDomCloseR) bestDomCloseR = closeR;
            }
            fpAtEngage += shipFpE;
            fpAtStrike += Math.max(shipFpE, shipFpS);
            if (bestDomCloseR > 220f && bestDomCloseR < minAlphaShortReach) {
                minAlphaShortReach = bestDomCloseR;
            }
        }
        // Also reward ready strike ordnance / short-range torpedo alpha when closing into strikeR
        boolean hasReadyStrikeOrdnance = div.hasMissileStrikeCapability && div.usableStrikeAmmoCount > 0;
        float rawFpGain = (measuredRoses > 0 && fpAtEngage > 5f)
                ? Math.max(0f, (fpAtStrike - fpAtEngage) / fpAtEngage)
                : 0f;
        if (hasReadyStrikeOrdnance && !div.archetype.isMissileArchetype() && div.primaryMissileLoadoutRatio < 0.55f) {
            rawFpGain += 0.48f;
        }
        if (measuredRoses == 0
                && engageR > strikeR * 1.24f
                && div.archetype != null
                && (div.archetype.isStrikeArchetype() || div.archetype.isPhaseArchetype())) {
            rawFpGain = Math.max(rawFpGain, Math.min(0.85f, (engageR - strikeR) / Math.max(300f, strikeR)));
        }
        div.strikeFirepowerGainRatio = clampVal(rawFpGain, 0f, 2.5f);

        // 2. Time-to-escape cost of trading Engage standoff (`engageR`) for close Strike depth (`strikeR`)
        boolean isSustainedHeavyGunLine = div.archetype != null
                && (div.archetype == DivisionArchetype.BATTLESHIP_DIVISION
                || div.archetype == DivisionArchetype.BATTLECRUISER_DIVISION
                || div.archetype == DivisionArchetype.BATTLECARRIER_DIVISION
                || div.archetype == DivisionArchetype.MEDIUM_BATTLECARRIER_DIVISION
                || (div.archetype == DivisionArchetype.CRUISER_DIVISION && !div.isFastFlanker && div.strikeFirepowerGainRatio < 0.35f));
        float spd = Math.max(35f, div.weightedTimeSpeed > 20f ? div.weightedTimeSpeed : div.avgMaxSpeed);
        float turnAgil = clampVal(div.turnAgilityRatio, 0.18f, 1.0f);
        float burstAgil = clampVal(div.forwardMobilityBurstRatio, 0f, 1.0f);
        float effAgility = Math.max(0.20f, 0.50f * turnAgil + 0.45f * Math.min(1.0f, spd / (145f * Math.max(1f, wScale * 0.75f))) + 0.25f * burstAgil);
        float depthDelta = Math.max(90f * wScale, engageR - strikeR);
        float tEscapeSec = (depthDelta / spd) / effAgility;
        float timeCost = Math.min(1.30f, tEscapeSec / 6.4f)
                + (isSustainedHeavyGunLine ? 0.38f : 0f)
                + Math.max(0f, div.avgFluxLevel - 0.34f) * 0.92f
                + (div.crossfireCordonIndex >= 0.32f ? div.crossfireCordonIndex * 0.55f : 0f);

        // 3. Target geometry & TSFC superiority / vulnerability evaluation
        DivisionState tgt = div.targetEnemyDivision;
        int tgtVisibleCount = 0;
        boolean tgtHasHeavyHull = false;
        boolean tgtAnyOverloaded = false;
        float tgtAvgFlux = 0f;
        float tgtAvgHull = 1f;
        float tgtSpread = 0f;
        Vector2f tgtPos = null;
        if (tgt != null) {
            tgtPos = OtcAI.getVisibleCentroidForSide(engine, div.side, tgt);
            tgtAvgFlux = tgt.avgFluxLevel;
            tgtAvgHull = tgt.avgHullLevel;
            tgtSpread = tgt.spreadRadius;
            List<ShipAPI> tMembers = tgt.getAliveMembers();
            for (int ti = 0; ti < tMembers.size(); ti++) {
                ShipAPI ts = tMembers.get(ti);
                if (ts == null || !OtcAI.isShipVisibleToSide(engine, div.side, ts)) continue;
                tgtVisibleCount++;
                ShipAPI.HullSize tsHs = ts.getHullSize();
                if (ts.isCapital() || ts.isCruiser() || ts.isStation() || ts.isStationModule()
                        || tsHs == ShipAPI.HullSize.CAPITAL_SHIP || tsHs == ShipAPI.HullSize.CRUISER) {
                    tgtHasHeavyHull = true;
                }
                if (ts.getFluxTracker() != null && ts.getFluxTracker().isOverloadedOrVenting()) {
                    tgtAnyOverloaded = true;
                }
            }
        }
        float lfr = (div.localEnemyStrength >= 4f) ? div.localForceRatio : 1.0f;
        float tgtVuln = 0f;
        if (tgtVisibleCount > 0) {
            if (tgtAvgFlux >= 0.48f) tgtVuln += (tgtAvgFlux - 0.45f) * 1.18f;
            if (tgtAnyOverloaded) tgtVuln += 0.32f;
            if (tgtAvgHull < 0.62f) tgtVuln += (0.62f - tgtAvgHull) * 0.85f;
        }
        if (lfr >= 1.12f) {
            tgtVuln += Math.min(0.58f, (lfr - 1.0f) * 0.68f);
        } else if (lfr < 0.95f) {
            tgtVuln -= (1.0f - lfr) * 0.90f;
        }

        float cmdAggro = (div.commander != null) ? (div.commander.aggressionBias - 1.0f) * 0.16f : 0f;
        div.strikeTimeAdvantageScore = clampVal(div.strikeFirepowerGainRatio * 0.72f + tgtVuln + cmdAggro - timeCost, -1.0f, 1.0f);

        // 4. Classify active 3-band DivisionZoneRegime & TSFC band curvature
        boolean defensiveScreen = inKillZoneCordon
                || div.crossfireCordonIndex >= 0.50f
                || div.currentIntent == DivisionIntentType.TAKE_SCREENING_STATION
                || div.doctrinalFormation == PermanentDivisionManager.DivisionFormation.PROTECTIVE_CIRCLE;
        boolean rearReliefActive = (div.inDoubleLineRelief && div.depthFormationMode == -1 && reliefCount >= 1)
                || div.currentIntent == DivisionIntentType.TRADE_SPACE_FOR_TIME
                || div.currentIntent == DivisionIntentType.HAUL_OUT_TO_VENT;

        boolean singularHeavyTarget = tgtVisibleCount == 1 && tgtHasHeavyHull;
        boolean targetStrainedWindow = tgtAnyOverloaded
                || tgtAvgFlux >= 0.54f
                || tgtAvgHull < 0.54f
                || div.currentIntent == DivisionIntentType.TOT_ALPHA_STRIKE;
        boolean explicitStandoffDoctrine = div.mainMission == PermanentDivisionManager.DivisionMissionType.STANDOFF_ENGAGEMENT
                || (div.hasExplicitCustomStandoff && div.standoffRange >= 1200f * wScale)
                || div.isRefusedWingScreen
                || div.wolfpackLureRole;

        boolean rearOrAdriftCrisis = div.hasAdriftMember || div.hasRearBlinkOrFlankInfiltration;
        boolean canEnvelopStrike = !defensiveScreen
                && !rearReliefActive
                && !rearOrAdriftCrisis
                && !isSustainedHeavyGunLine
                && !explicitStandoffDoctrine
                && !div.inEnemyReinforcementHazard
                && singularHeavyTarget
                && effectiveLineShips >= 2
                && effectiveLineShips > tgtVisibleCount
                && div.avgFluxLevel < 0.56f
                && div.crossfireCordonIndex < 0.44f
                && (lfr >= 1.12f || (div.currentIntent == DivisionIntentType.TOT_ALPHA_STRIKE && lfr >= 0.92f))
                && div.strikeTimeAdvantageScore >= 0.05f
                && (targetStrainedWindow || (lfr >= 1.35f && div.strikeTimeAdvantageScore >= 0.22f));

        boolean canSpearheadStrike = !defensiveScreen
                && !rearReliefActive
                && !rearOrAdriftCrisis
                && !canEnvelopStrike
                && !isSustainedHeavyGunLine
                && !explicitStandoffDoctrine
                && !div.inEnemyReinforcementHazard
                && tgtVisibleCount >= 1
                && div.avgFluxLevel < 0.48f
                && div.crossfireCordonIndex < 0.42f
                && ((lfr >= 1.30f && div.strikeTimeAdvantageScore >= 0.16f)
                        || (div.currentIntent == DivisionIntentType.TOT_ALPHA_STRIKE && lfr >= 1.05f));

        if (defensiveScreen) {
            div.activeZoneRegime = DivisionModel.DivisionZoneRegime.DEFENSIVE_SCREEN;
            div.zoneCurvature = (div.crossfireCordonIndex >= 0.50f) ? -0.90f : -0.62f;
        } else if (rearReliefActive) {
            div.activeZoneRegime = DivisionModel.DivisionZoneRegime.REAR_RELIEF;
            div.zoneCurvature = -0.16f;
        } else if (canEnvelopStrike) {
            div.activeZoneRegime = DivisionModel.DivisionZoneRegime.STRIKE_ENVELOP;
            float wrapStrength = clampVal(0.58f + 0.34f * Math.max(0f, div.strikeTimeAdvantageScore), 0.55f, 0.94f);
            div.zoneCurvature = wrapStrength;
        } else if (canSpearheadStrike) {
            div.activeZoneRegime = DivisionModel.DivisionZoneRegime.STRIKE_SPEARHEAD;
            div.zoneCurvature = -0.30f;
        } else {
            div.activeZoneRegime = DivisionModel.DivisionZoneRegime.ENGAGE_LINE;
            // Subtle TSFC deformation around planar 0.0: slight concave bow (+0.08) on overmatch, slight convex brace (-0.08) under pressure
            div.zoneCurvature = clampVal((lfr - 1.0f) * 0.14f, -0.10f, 0.10f);
        }

        // Count constituent ships currently operating inside the forward Strike band (strictly inside Engage standoff!)
        int strikeShips = 0;
        if (tgtPos != null) {
            float rawStrikeBandR = resolveEffectiveDivisionStrikeRange(engine, div, tgt) * 1.06f
                    + Math.min(80f, tgtSpread * 0.20f);
            float effStrikeBandR = (div.activeZoneRegime == DivisionModel.DivisionZoneRegime.STRIKE_ENVELOP
                    || div.activeZoneRegime == DivisionModel.DivisionZoneRegime.STRIKE_SPEARHEAD)
                    ? rawStrikeBandR
                    : Math.min(engageR * 0.88f, rawStrikeBandR);
            float effStrikeSq = effStrikeBandR * effStrikeBandR;
            for (int i = 0, n = alive.size(); i < n; i++) {
                ShipAPI s = alive.get(i);
                if (s == null || s.getLocation() == null || DivisionState.isShipUnable(s)) continue;
                ShipRankState rs = div.shipRankStateByShipId.get(s.getId());
                if (rs == ShipRankState.RELIEF_SAFE) continue;
                float dx = s.getLocation().x - tgtPos.x;
                float dy = s.getLocation().y - tgtPos.y;
                if (dx * dx + dy * dy <= effStrikeSq) {
                    strikeShips++;
                }
            }
        }
        if ((div.activeZoneRegime == DivisionModel.DivisionZoneRegime.STRIKE_ENVELOP
                || div.activeZoneRegime == DivisionModel.DivisionZoneRegime.STRIKE_SPEARHEAD)
                && strikeShips == 0) {
            strikeShips = frontCount;
        }
        div.strikeZoneShipCount = strikeShips;

        // 5. Spec 01 C2-INV-38: Continuous Angular Outmaneuver Ratio & Superior-Force Harassment Time Advantage
        float sumReadyAgilityBonus = 0f;
        int agilityCount = 0;
        for (int i = 0, n = alive.size(); i < n; i++) {
            ShipAPI s = alive.get(i);
            if (s == null || DivisionState.isShipUnable(s)) continue;
            ShipSystemCoordinator.ShipSkillProfile prof = ShipSystemCoordinator.getSkillProfile(s);
            if (prof != null && prof.category != ShipSystemCoordinator.ShipSkillCategory.NONE
                    && ShipSystemCoordinator.isShipSystemReady(s, prof)) {
                if (prof.category == ShipSystemCoordinator.ShipSkillCategory.OMNI_AGILITY_JETS
                        || prof.category == ShipSystemCoordinator.ShipSkillCategory.LINEAR_THRUST_DRIVE) {
                    sumReadyAgilityBonus += prof.estimatedSpeedBonus * 0.65f;
                } else if (prof.category == ShipSystemCoordinator.ShipSkillCategory.BLINK_DISPLACER) {
                    sumReadyAgilityBonus += Math.min(180f, prof.estimatedBurstDistance * 0.35f);
                }
            }
            agilityCount++;
        }
        float avgReadySysSpeedBonus = (agilityCount > 0) ? (sumReadyAgilityBonus / agilityCount) : 0f;
        float ourEffectiveOrbitSpd = spd + avgReadySysSpeedBonus;
        float angRatio = 0f;
        float harassAdv = 0f;
        if (tgt != null && tgtVisibleCount > 0) {
            float orbitR = Math.max(380f * wScale, Math.min(engageR, 1150f * wScale));
            // Angular rate we can sweep around target in deg/s: (v / R) * (180 / pi)
            float ourOrbitDegPerSec = (ourEffectiveOrbitSpd / orbitR) * 57.29578f;
            float tgtTurnSum = 0f;
            float tgtSpdSum = 0f;
            float tgtReachSum = 0f;
            int tgtCount = 0;
            List<ShipAPI> tMem = tgt.getAliveMembers();
            for (int ti = 0, tn = tMem.size(); ti < tn; ti++) {
                ShipAPI ts = tMem.get(ti);
                if (ts == null || !OtcAI.isShipVisibleToSide(engine, div.side, ts)) continue;
                float tr = Math.max(6f, ts.getMaxTurnRate());
                float tsp = Math.max(25f, ts.getMaxSpeed());
                float trch = resolveShipDirectFireReach(ts, tgt);
                tgtTurnSum += tr;
                tgtSpdSum += tsp;
                tgtReachSum += trch;
                tgtCount++;
            }
            if (tgtCount > 0) {
                float avgTgtTurn = tgtTurnSum / tgtCount;
                float avgTgtSpd = tgtSpdSum / tgtCount;
                float avgTgtReach = tgtReachSum / tgtCount;
                angRatio = clampVal(ourOrbitDegPerSec / Math.max(6f, avgTgtTurn), 0f, 3.0f);
                if (lfr < 0.96f || tgt.getLiveTsfPower() > div.getLiveTsfPower() * 1.12f) {
                    float spdRatio = ourEffectiveOrbitSpd / Math.max(30f, avgTgtSpd);
                    float reachRatio = engageR / Math.max(350f * wScale, avgTgtReach);
                    float spdAdv = clampVal((spdRatio - 1.12f) / 0.55f, 0f, 1.0f);
                    float rngAdv = clampVal((reachRatio - 1.10f) / 0.45f, 0f, 1.0f);
                    harassAdv = clampVal(Math.max(spdAdv, rngAdv) * clampVal((0.68f - div.avgFluxLevel) / 0.30f, 0f, 1f), 0f, 1.0f);
                }
            }
        }
        div.angularOutmaneuverRatio = angRatio;
        div.harassmentTimeAdvantage = harassAdv;
    }

    // -------------------------------------------------------------------------
    // Spec 01 C2-INV-38: Granular 10 Hz TSFC Kill-Window & System-Impulse Calculus
    // Zero-allocation static scratch buffers (safe for 60 Hz caller; throttled to 0.10s per division)
    // -------------------------------------------------------------------------
    private static final int KW_MAX_DIV_SHIPS = 24;
    private static final float KW_EVAL_INTERVAL = 0.10f;
    private static final float[] KW_SHIP_X = new float[KW_MAX_DIV_SHIPS];
    private static final float[] KW_SHIP_Y = new float[KW_MAX_DIV_SHIPS];
    private static final float[] KW_SHIP_COLR = new float[KW_MAX_DIV_SHIPS];
    private static final float[] KW_SHIP_BASE_SPD = new float[KW_MAX_DIV_SHIPS];
    private static final float[] KW_SHIP_SYS_SPD = new float[KW_MAX_DIV_SHIPS];
    private static final float[] KW_SHIP_SYS_DIST = new float[KW_MAX_DIV_SHIPS];
    private static final float[] KW_SHIP_SYS_CHARGEUP = new float[KW_MAX_DIV_SHIPS];
    private static final boolean[] KW_SHIP_IS_BLINK = new boolean[KW_MAX_DIV_SHIPS];
    private static final float[] KW_SHIP_REACH = new float[KW_MAX_DIV_SHIPS];
    private static final float[] KW_SHIP_DPS_BASE = new float[KW_MAX_DIV_SHIPS];
    private static final float[] KW_SHIP_DPS_SYS = new float[KW_MAX_DIV_SHIPS];
    private static final float[] KW_SHIP_TCLOSE_BASE = new float[KW_MAX_DIV_SHIPS];
    private static final float[] KW_SHIP_TCLOSE_SYS = new float[KW_MAX_DIV_SHIPS];

    /**
     * Clears a division's active TSFC Kill-Window impulse state.
     */
    public static void clearDivisionKillWindow(DivisionState div) {
        if (div == null) return;
        div.killWindowActive = false;
        div.killWindowTarget = null;
        div.killWindowRequiresSystems = false;
        div.killWindowDurationSec = 0f;
        div.killWindowTtkBaseSec = 999f;
        div.killWindowTtkSysSec = 999f;
        div.killWindowExposureRisk = 0f;
        div.killWindowExpiresAt = -100f;
    }

    /**
     * Exact piecewise-linear multi-ship Time-to-Kill solver:
     * finds the exact time {@code T >= 0} where {@code sum_i dps[i] * max(0, T - tClose[i]) == targetEhp},
     * using zero heap allocations ({@code count <= KW_MAX_DIV_SHIPS}). Returns {@code 999f} if unkillable.
     */
    private static float solveMultiShipTimeToKill(
            int count,
            float[] tCloseArr,
            float[] dpsArr,
            float targetEhp) {
        if (count <= 0 || targetEhp <= 1f) return 0f;
        // Find max arrival time and total DPS
        float totalDps = 0f;
        float maxClose = 0f;
        for (int i = 0; i < count; i++) {
            if (dpsArr[i] > 0.5f && tCloseArr[i] < 30f) {
                totalDps += dpsArr[i];
                if (tCloseArr[i] > maxClose) maxClose = tCloseArr[i];
            }
        }
        if (totalDps < 5f) return 999f;

        // Evaluate damage at each ship's arrival breakpoint to bracket the exact linear segment
        // (or solve analytically past maxClose). Since count <= 24 and we don't sort in place,
        // binary search over [0, upper] converges to < 0.01s accuracy in 12 iterations with 0 allocations!
        float dmgAtMax = 0f;
        for (int i = 0; i < count; i++) {
            float dt = maxClose - tCloseArr[i];
            if (dt > 0f) dmgAtMax += dpsArr[i] * dt;
        }
        if (dmgAtMax < targetEhp) {
            // Exact closed form once all participating ships are firing!
            return maxClose + (targetEhp - dmgAtMax) / totalDps;
        }
        float lo = 0f;
        float hi = maxClose;
        for (int iter = 0; iter < 12; iter++) {
            float mid = 0.5f * (lo + hi);
            float dmg = 0f;
            for (int i = 0; i < count; i++) {
                float dt = mid - tCloseArr[i];
                if (dt > 0f) dmg += dpsArr[i] * dt;
            }
            if (dmg >= targetEhp) {
                hi = mid;
            } else {
                lo = mid;
            }
        }
        return hi;
    }

    /**
     * Estimates remaining effective HP (live shield flux buffer + armor/hull structure) for a single enemy ship
     * for granular TSFC kill-window math. Returns {@code 0} shield buffer when overloaded, venting, or shieldless.
     */
    private static float estimateShipLiveRemainingEhpForWindow(ShipAPI enemy) {
        if (enemy == null || !enemy.isAlive() || enemy.isHulk()) return 0f;
        FluxTrackerAPI ft = enemy.getFluxTracker();
        boolean ovlOrVent = (ft != null && ft.isOverloadedOrVenting());
        float shieldEhp = 0f;
        if (!ovlOrVent && ft != null) {
            float fluxHeadroom = Math.max(0f, ft.getMaxFlux() - ft.getCurrFlux());
            if (enemy.getShield() != null && enemy.getShield().getType() != ShieldAPI.ShieldType.NONE) {
                float eff = Math.max(0.45f, enemy.getShield().getFluxPerPointOfDamage());
                shieldEhp = fluxHeadroom / eff;
            } else if (enemy.getPhaseCloak() != null) {
                shieldEhp = fluxHeadroom * 0.85f;
            }
        }
        float liveHull = Math.max(1f, enemy.getHitpoints());
        float hullLevel = Math.max(0.05f, Math.min(1f, enemy.getHullLevel()));
        float armorEhp = 0f;
        try {
            if (enemy.getArmorGrid() != null) {
                float maxArmor = enemy.getArmorGrid().getArmorRating();
                if (maxArmor > 10f) {
                    // Use live hull-correlated armor integrity (fast O(1), zero grid scan)
                    float armorIntegrity = Math.max(0.18f, Math.min(1.0f, 0.30f + 0.70f * hullLevel));
                    armorEhp = maxArmor * armorIntegrity * 1.40f;
                }
            }
        } catch (Throwable ignored) {
        }
        // Account for burst vulnerability when overloaded/venting (stripped shields take direct armor/hull hits)
        return shieldEhp + liveHull + armorEhp;
    }

    /**
     * Spec 01 C2-INV-38: Evaluates Granular 10 Hz TSFC Kill Windows across all visible enemy warships within
     * burst-intercept reach for {@code div}. Pure physics + kinematics + firepower calculus:
     * computes exact vulnerability / spatial-isolation duration {@code T_win}, solves multi-ship piecewise
     * {@code T_kill_base} (without ship systems) vs {@code T_kill_sys} (with synchronized Burn Drive / Jets /
     * Blink / Temporal Shell / Ammo Feeder / High Energy Focus / Fast Missile Racks), and verifies the
     * covering-hostile {@code exposureRisk} survival budget before locking {@code div.killWindowTarget}.
     * Zero heap allocations; safe to invoke from 60 Hz {@link ShipSystemCoordinator#advanceEveryFrame}.
     */
    public static void evaluateGranularTsfcKillWindow(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            float now) {
        if (engine == null || div == null || !div.isCombatEffective()) return;

        // 1. Validate existing kill window every frame (immediate cleanup on death/expiration/crisis!)
        if (div.killWindowActive) {
            ShipAPI curTgt = div.killWindowTarget;
            boolean invalid = (curTgt == null || !curTgt.isAlive() || curTgt.isHulk() || curTgt.isExpired()
                    || curTgt.getLocation() == null
                    || !OtcAI.isShipVisibleToSide(engine, div.side, curTgt)
                    || now > div.killWindowExpiresAt + 0.25f
                    || div.activeNegationVetoTag != null
                    || div.avgFluxLevel >= 0.64f
                    || div.crossfireCordonIndex >= 0.50f
                    || div.currentIntent.isWithdrawalOrBreakout());
            if (invalid) {
                clearDivisionKillWindow(div);
            }
        }

        // Throttle full candidate scan to 10 Hz (0.10s) so a 4s window is detected within 100ms at negligible CPU cost
        if (div.killWindowLastEvalTime >= -50f
                && now >= div.killWindowLastEvalTime - 0.05f
                && (now - div.killWindowLastEvalTime) < KW_EVAL_INTERVAL) {
            return;
        }
        div.killWindowLastEvalTime = now;

        // 2. Division-level doctrinal & safety eligibility
        if (div.archetype != null
                && (div.archetype.isCarrierArchetype() || div.archetype == DivisionArchetype.SERVICE_GROUP)) {
            clearDivisionKillWindow(div);
            return;
        }
        if (div.activeNegationVetoTag != null
                || div.avgFluxLevel >= 0.62f
                || div.crossfireCordonIndex >= 0.48f
                || div.inEnemyReinforcementHazard
                || div.currentIntent.isWithdrawalOrBreakout()
                || div.currentIntent == DivisionIntentType.HOLD_IN_RESERVE
                || div.currentIntent == DivisionIntentType.TAKE_SCREENING_STATION
                || div.currentIntent == DivisionIntentType.FEIGNED_RETREAT
                || div.currentIntent == DivisionIntentType.MARSHAL_FOR_STRIKE
                || (div.currentIntent == DivisionIntentType.TAKE_AND_HOLD && !div.isAssaultObjectiveOrder())) {
            clearDivisionKillWindow(div);
            return;
        }
        PermanentDivisionManager.DivisionMissionType activeMission = DivisionCommanderAI.resolveActiveMission(div, now);
        if (activeMission == PermanentDivisionManager.DivisionMissionType.SCOUTING
                || activeMission == PermanentDivisionManager.DivisionMissionType.SCREEN
                || activeMission == PermanentDivisionManager.DivisionMissionType.RESERVE) {
            clearDivisionKillWindow(div);
            return;
        }
        boolean standoffOnlyWindow = (activeMission == PermanentDivisionManager.DivisionMissionType.STANDOFF_ENGAGEMENT)
                || div.isRefusedWingScreen
                || div.wolfpackLureRole;

        // 3. Collect fit participating division members into zero-allocation scratch arrays
        List<ShipAPI> members = div.members;
        if (members == null || members.isEmpty()) {
            clearDivisionKillWindow(div);
            return;
        }
        float wScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        int fitCount = 0;
        float ourSafeHeadroomEhp = 0f;
        float maxDivBurstReach = 0f;
        float cxSum = 0f;
        float cySum = 0f;
        for (int i = 0, n = members.size(); i < n && fitCount < KW_MAX_DIV_SHIPS; i++) {
            ShipAPI s = members.get(i);
            if (s == null || !s.isAlive() || s.isHulk() || s.isExpired() || s.getLocation() == null) continue;
            if (DivisionState.isShipUnable(s)) continue;
            if (OtcAI.isPlayerManuallyPiloting(engine, s)) continue;
            String sid = s.getId();
            if (sid != null && div.directOrderShipIds != null && div.directOrderShipIds.contains(sid)) continue;
            if (ShipCaptainAI.isSurvivalBreakOffActive(s)
                    || ShipCaptainAI.isIsolatedCaptainRescueActive(s)
                    || ShipCaptainAI.isBearingHoldActive(s)) {
                continue;
            }
            if (s.getFluxLevel() >= 0.58f || s.getHullLevel() < 0.36f) continue;

            float baseSpd = Math.max(35f, ShipCaptainAI.resolveUngovernedMaxSpeed(s));
            float directR = Math.max(380f * wScale, resolveShipDirectFireReach(s, div));
            ShipFirepowerRose rose = getShipRose(s);
            float dpsBase = 0f;
            if (rose != null && rose.initialized) {
                dpsBase = (rose.peakSectorShortDot + rose.peakSectorAlpha * 0.25f) * Math.max(0.35f, rose.liveReadinessMult);
            }
            if (dpsBase < 25f) {
                // Fallback when rose hasn't sampled yet in synthetic unit tests: derive from combat power
                dpsBase = Math.max(120f, computeEffectiveShipCombatPower(s) * 95f);
            }

            ShipSystemCoordinator.ShipSkillProfile prof = ShipSystemCoordinator.getSkillProfile(s);
            boolean sysReadyOrActive = false;
            if (prof != null && prof.category != ShipSystemCoordinator.ShipSkillCategory.NONE) {
                ShipSystemAPI sys = s.getSystem();
                sysReadyOrActive = ShipSystemCoordinator.isShipSystemReady(s, prof)
                        || (sys != null && (sys.isActive() || sys.isChargeup()));
            }
            float dpsSys = dpsBase;
            float sysSpd = baseSpd;
            float sysDist = 0f;
            float sysCharge = 0f;
            boolean isBlink = false;
            if (sysReadyOrActive && prof != null) {
                ShipSystemCoordinator.ShipSkillCategory cat = prof.category;
                if (cat == ShipSystemCoordinator.ShipSkillCategory.OFFENSIVE_AMP) {
                    dpsSys = dpsBase * 1.60f;
                } else if (cat == ShipSystemCoordinator.ShipSkillCategory.AMMO_RELOAD) {
                    dpsSys = dpsBase * 1.35f;
                } else if (cat == ShipSystemCoordinator.ShipSkillCategory.TACTICAL_DEPLOYABLE && prof.acceptsShipSystemTarget) {
                    dpsSys = dpsBase * 1.25f;
                } else if (cat == ShipSystemCoordinator.ShipSkillCategory.OMNI_AGILITY_JETS) {
                    float spdBonus = Math.max(55f, prof.estimatedSpeedBonus);
                    sysSpd = baseSpd + spdBonus;
                    sysDist = sysSpd * Math.min(3.5f, Math.max(1.2f, prof.activeDuration));
                    sysCharge = prof.chargeUpDuration;
                    if (prof.systemIdLower.contains("temporal")) {
                        dpsSys = dpsBase * 1.85f;
                    }
                } else if (cat == ShipSystemCoordinator.ShipSkillCategory.BLINK_DISPLACER && !standoffOnlyWindow) {
                    isBlink = true;
                    sysDist = Math.max(240f, prof.estimatedBurstDistance);
                    sysCharge = Math.max(0.15f, prof.chargeUpDuration);
                } else if (cat == ShipSystemCoordinator.ShipSkillCategory.LINEAR_THRUST_DRIVE && !standoffOnlyWindow) {
                    float spdBonus = Math.max(120f, prof.estimatedSpeedBonus);
                    sysSpd = baseSpd + spdBonus;
                    sysDist = Math.max(prof.estimatedBurstDistance, sysSpd * Math.min(3.5f, Math.max(1.2f, prof.activeDuration)));
                    sysCharge = prof.chargeUpDuration;
                }
            }

            KW_SHIP_X[fitCount] = s.getLocation().x;
            KW_SHIP_Y[fitCount] = s.getLocation().y;
            KW_SHIP_COLR[fitCount] = s.getCollisionRadius();
            KW_SHIP_BASE_SPD[fitCount] = baseSpd;
            KW_SHIP_SYS_SPD[fitCount] = sysSpd;
            KW_SHIP_SYS_DIST[fitCount] = sysDist;
            KW_SHIP_SYS_CHARGEUP[fitCount] = sysCharge;
            KW_SHIP_IS_BLINK[fitCount] = isBlink;
            KW_SHIP_REACH[fitCount] = directR;
            KW_SHIP_DPS_BASE[fitCount] = dpsBase;
            KW_SHIP_DPS_SYS[fitCount] = dpsSys;
            cxSum += s.getLocation().x;
            cySum += s.getLocation().y;

            float reachPlusSys = directR + (standoffOnlyWindow ? 120f * wScale : Math.min(1150f * wScale, sysDist));
            if (reachPlusSys > maxDivBurstReach) maxDivBurstReach = reachPlusSys;

            // Safe absorption headroom (45% of remaining shield flux buffer + 30% of live hull)
            FluxTrackerAPI sFt = s.getFluxTracker();
            if (sFt != null && s.getShield() != null && s.getShield().getType() != ShieldAPI.ShieldType.NONE) {
                float eff = Math.max(0.50f, s.getShield().getFluxPerPointOfDamage());
                ourSafeHeadroomEhp += Math.max(0f, sFt.getMaxFlux() * 0.78f - sFt.getCurrFlux()) / eff * 0.65f;
            }
            ourSafeHeadroomEhp += s.getHitpoints() * 0.25f;
            fitCount++;
        }
        if (fitCount == 0) {
            clearDivisionKillWindow(div);
            return;
        }
        float divCx = cxSum / fitCount;
        float divCy = cySum / fitCount;
        float scanRadius = Math.max(1800f * wScale, maxDivBurstReach + 650f * wScale);
        float scanRadiusSq = scanRadius * scanRadius;

        // 4. Scan visible enemy warships from CombatPhysicsProfile's zero-allocation flat snapshot
        int totalWarships = CombatPhysicsProfile.snapshotActiveWarships(engine);
        if (totalWarships <= 0) {
            clearDivisionKillWindow(div);
            return;
        }
        ShipAPI bestTarget = null;
        float bestScore = -1f;
        float bestWindowSec = 0f;
        float bestTtkBase = 999f;
        float bestTtkSys = 999f;
        float bestExposureRisk = 0f;
        boolean bestReqSys = false;
        float bestPrefBearingDeg = 0f;

        float riskCap = (div.localForceRatio < 0.85f) ? 0.55f : 0.74f;
        ShipAPI prevWinTarget = div.killWindowActive ? div.killWindowTarget : null;

        for (int ei = 0; ei < totalWarships; ei++) {
            if (CombatPhysicsProfile.isSnapshotWarshipHulk(ei)) continue;
            int eOwner = CombatPhysicsProfile.getSnapshotWarshipOwner(ei);
            if (eOwner == div.side || eOwner == 100) continue;
            ShipAPI enemy = CombatPhysicsProfile.getSnapshotWarship(ei);
            if (enemy == null || !enemy.isAlive() || enemy.isHulk() || enemy.isExpired() || enemy.getLocation() == null) continue;
            if (!OtcAI.isShipVisibleToSide(engine, div.side, enemy)) continue;
            if (enemy.isStation() || enemy.isStationModule()) continue;

            float ex = enemy.getLocation().x;
            float ey = enemy.getLocation().y;
            float dxDiv = ex - divCx;
            float dyDiv = ey - divCy;
            float dDivSq = dxDiv * dxDiv + dyDiv * dyDiv;
            if (dDivSq > scanRadiusSq) continue;

            // Respect direct player ship order if set to a different ship
            if (div.underDirectEnemyOrder && div.directTargetEnemyShip != null && enemy != div.directTargetEnemyShip) {
                continue;
            }

            // A. Live vulnerability / disable window `tDisable`
            FluxTrackerAPI eFt = enemy.getFluxTracker();
            float tDisable = 0f;
            boolean eOvlOrVent = false;
            if (eFt != null) {
                if (eFt.isOverloaded()) {
                    eOvlOrVent = true;
                    float rem = eFt.getOverloadTimeRemaining();
                    tDisable = (rem > 0.2f) ? rem : 3.5f;
                } else if (eFt.isVenting()) {
                    eOvlOrVent = true;
                    float remVent = eFt.getTimeToVent();
                    tDisable = (remVent > 0.2f) ? Math.min(6.5f, remVent) : 2.5f;
                } else if (eFt.getFluxLevel() >= 0.72f) {
                    tDisable = 3.0f + (eFt.getFluxLevel() - 0.72f) * 6.0f;
                }
            }
            if (enemy.getEngineController() != null && enemy.getEngineController().isFlamedOut()) {
                tDisable = Math.max(tDisable, 3.5f);
            }

            // B. Spatial isolation / escort relief ETA `tRelief` & covering hostile DPS
            float ePower = Math.max(1f, computeEffectiveShipCombatPower(enemy));
            float minReinforceEta = 8.5f;
            float coveringHostileDps = 0f;
            if (!eOvlOrVent) {
                ShipFirepowerRose eRose = getShipRose(enemy);
                if (eRose != null && eRose.initialized) {
                    float bearingToUs = CombatPhysicsProfile.fastAtan2Deg(divCy - ey, divCx - ex);
                    float relToE = normalizeAngle360(bearingToUs - eRose.smoothedFacingDeg);
                    coveringHostileDps += sampleBearingThreatDpsAtDistance(eRose, relToE, (float) Math.sqrt(dDivSq));
                }
            }
            for (int si = 0; si < totalWarships; si++) {
                if (si == ei || CombatPhysicsProfile.isSnapshotWarshipHulk(si)) continue;
                int sOwner = CombatPhysicsProfile.getSnapshotWarshipOwner(si);
                if (sOwner != eOwner) continue;
                ShipAPI support = CombatPhysicsProfile.getSnapshotWarship(si);
                if (support == null || !support.isAlive() || support.isHulk() || support.getLocation() == null) continue;
                if (!OtcAI.isShipVisibleToSide(engine, div.side, support)) continue;
                if (support.getFluxTracker() != null && support.getFluxTracker().isOverloadedOrVenting()) continue;

                float supPower = computeEffectiveShipCombatPower(support);
                float sx = support.getLocation().x;
                float sy = support.getLocation().y;
                float dseX = sx - ex;
                float dseY = sy - ey;
                float dse = (float) Math.sqrt(dseX * dseX + dseY * dseY);
                float supReach = Math.max(450f * wScale, resolveShipDirectFireReach(support, null));
                if (dse <= supReach * 1.06f) {
                    if (supPower >= ePower * 0.25f) {
                        minReinforceEta = 0f;
                    }
                    ShipFirepowerRose supRose = getShipRose(support);
                    if (supRose != null && supRose.initialized) {
                        float brg = CombatPhysicsProfile.fastAtan2Deg(divCy - sy, divCx - sx);
                        float rel = normalizeAngle360(brg - supRose.smoothedFacingDeg);
                        float dSupUs = (float) Math.sqrt((divCx - sx) * (divCx - sx) + (divCy - sy) * (divCy - sy));
                        coveringHostileDps += sampleBearingThreatDpsAtDistance(supRose, rel, Math.max(250f, dSupUs * 0.85f));
                    } else {
                        coveringHostileDps += supPower * 45f;
                    }
                } else if (supPower >= ePower * 0.28f) {
                    float supSpd = Math.max(30f, support.getMaxSpeed());
                    float eta = (dse - supReach) / supSpd;
                    if (eta < minReinforceEta) {
                        minReinforceEta = eta;
                    }
                }
            }

            // C. Slow-pivot blind-spot window `tTurnWindow`
            float tTurnWindow = 0f;
            float prefBearingDeg = CombatPhysicsProfile.fastAtan2Deg(divCy - ey, divCx - ex);
            ShipFirepowerRose eRose = getShipRose(enemy);
            if (eRose != null && eRose.initialized && eRose.peakSectorShortDot > 15f) {
                float relUs = normalizeAngle360(prefBearingDeg - eRose.smoothedFacingDeg);
                float ourSecDps = eRose.sampleShortDotAtWorldAngle(prefBearingDeg);
                if (ourSecDps < eRose.peakSectorShortDot * 0.45f) {
                    float turnRate = Math.max(6f, enemy.getMaxTurnRate());
                    if (turnRate <= 30f) {
                        float angToBow = Math.abs(shortestAngleDiffDeg(0f, relUs));
                        tTurnWindow = clampVal(angToBow / turnRate, 0f, 4.5f);
                    }
                }
                // Find weakest arc near our approach bearing (within +-90 deg) for agile flank snap
                float bestWeakScore = Float.MAX_VALUE;
                for (int step = -3; step <= 3; step++) {
                    float candWorld = normalizeAngle360(prefBearingDeg + step * 30f);
                    float secScore = eRose.sampleShortDotAtWorldAngle(candWorld) + Math.abs(step) * (eRose.peakSectorShortDot * 0.08f);
                    if (secScore < bestWeakScore) {
                        bestWeakScore = secScore;
                        prefBearingDeg = candWorld;
                    }
                }
            }

            // Combine exact temporal window `tWindowSec`:
            // When the target is overloaded/venting (shields down -> shieldEhp=0 in ehpRem), the shield-down
            // window IS `tDisable` (the exact seconds until shields recover, plus tiny 0.35s grace only if hull
            // is already nearly dead < 28%). Do NOT add +1.8s of phantom shieldless time!
            float tWindowSec = 0f;
            if (eOvlOrVent && tDisable >= 1.2f) {
                float criticalGrace = (enemy.getHullLevel() < 0.28f) ? 0.35f : 0f;
                tWindowSec = Math.min(7.5f, tDisable + criticalGrace);
            } else if (tDisable >= 1.4f) {
                tWindowSec = Math.min(7.5f, Math.max(tDisable, Math.min(minReinforceEta, tDisable + 1.0f)));
            } else if (minReinforceEta >= 2.2f) {
                tWindowSec = Math.min(7.0f, minReinforceEta);
            } else if (tTurnWindow >= 2.5f && enemy.getHullLevel() < 0.72f) {
                tWindowSec = tTurnWindow;
            }
            if (tWindowSec < 1.5f) continue;

            // D. Compute per-ship time-to-close (base vs system-boosted) and solve exact multi-ship TTK!
            float eColR = enemy.getCollisionRadius();
            float dmgBaseInWindow = 0f;
            float dmgSysInWindow = 0f;
            int activeShootersSys = 0;
            for (int fi = 0; fi < fitCount; fi++) {
                float ddx = ex - KW_SHIP_X[fi];
                float ddy = ey - KW_SHIP_Y[fi];
                float dEdge = Math.max(0f, (float) Math.sqrt(ddx * ddx + ddy * ddy) - KW_SHIP_COLR[fi] - eColR);
                float gunGate = KW_SHIP_REACH[fi] * 0.90f;
                float gap = Math.max(0f, dEdge - gunGate);
                if (standoffOnlyWindow && gap > 140f * wScale) {
                    KW_SHIP_TCLOSE_BASE[fi] = 99f;
                    KW_SHIP_TCLOSE_SYS[fi] = 99f;
                    continue;
                }
                float tCloseBase = gap / KW_SHIP_BASE_SPD[fi];
                float tCloseSys;
                if (gap <= 1f) {
                    tCloseSys = 0f;
                } else if (KW_SHIP_IS_BLINK[fi] && KW_SHIP_SYS_DIST[fi] > 20f) {
                    float remGap = Math.max(0f, gap - KW_SHIP_SYS_DIST[fi]);
                    tCloseSys = KW_SHIP_SYS_CHARGEUP[fi] + remGap / KW_SHIP_BASE_SPD[fi];
                } else if (KW_SHIP_SYS_DIST[fi] > 20f && KW_SHIP_SYS_SPD[fi] > KW_SHIP_BASE_SPD[fi] + 1f) {
                    float boostedPart = Math.min(gap, KW_SHIP_SYS_DIST[fi]);
                    float remPart = Math.max(0f, gap - boostedPart);
                    tCloseSys = KW_SHIP_SYS_CHARGEUP[fi] * 0.5f
                            + boostedPart / KW_SHIP_SYS_SPD[fi]
                            + remPart / KW_SHIP_BASE_SPD[fi];
                } else {
                    tCloseSys = tCloseBase;
                }
                KW_SHIP_TCLOSE_BASE[fi] = tCloseBase;
                KW_SHIP_TCLOSE_SYS[fi] = tCloseSys;

                float fireBase = Math.max(0f, tWindowSec - tCloseBase);
                float fireSys = Math.max(0f, tWindowSec - tCloseSys);
                dmgBaseInWindow += KW_SHIP_DPS_BASE[fi] * fireBase;
                dmgSysInWindow += KW_SHIP_DPS_SYS[fi] * fireSys;
                if (fireSys >= 0.75f) activeShootersSys++;
            }
            if (activeShootersSys == 0) continue;

            float ehpRem = estimateShipLiveRemainingEhpForWindow(enemy);
            if (ehpRem <= 1f) continue;

            // Must be able to actually destroy (or decisively cripple into overload/death) inside the window!
            if (dmgSysInWindow < ehpRem * 0.90f) continue;

            float ttkBase = solveMultiShipTimeToKill(fitCount, KW_SHIP_TCLOSE_BASE, KW_SHIP_DPS_BASE, ehpRem);
            float ttkSys = solveMultiShipTimeToKill(fitCount, KW_SHIP_TCLOSE_SYS, KW_SHIP_DPS_SYS, ehpRem);
            if (ttkSys > Math.min(6.5f, tWindowSec * 1.12f)) continue;

            // E. Covering-hostile exposure / survival check
            float pounceDur = Math.min(tWindowSec, ttkSys + 0.55f);
            float projectedIncoming = coveringHostileDps * pounceDur;
            float exposureRisk = projectedIncoming / Math.max(600f, ourSafeHeadroomEhp);
            if (exposureRisk > riskCap) continue;

            boolean reqSys = (dmgBaseInWindow < ehpRem * 0.95f) || (ttkBase > tWindowSec * 0.95f);
            float killEfficiency = Math.min(2.2f, dmgSysInWindow / Math.max(1f, ehpRem));
            float score = (ePower * killEfficiency * (reqSys ? 1.25f : 1.0f))
                    / (Math.max(0.8f, ttkSys) * (1.0f + exposureRisk * 1.35f));
            if (enemy == prevWinTarget) {
                score *= 1.28f; // Sticky hysteresis onto active kill-window target
            }
            if (score > bestScore) {
                bestScore = score;
                bestTarget = enemy;
                bestWindowSec = tWindowSec;
                bestTtkBase = ttkBase;
                bestTtkSys = ttkSys;
                bestExposureRisk = exposureRisk;
                bestReqSys = reqSys;
                bestPrefBearingDeg = prefBearingDeg;
            }
        }

        if (bestTarget != null) {
            if (div.killWindowTarget != bestTarget || !div.killWindowActive) {
                div.killWindowDetectedAt = now;
            }
            div.killWindowTarget = bestTarget;
            div.killWindowActive = true;
            div.killWindowRequiresSystems = bestReqSys;
            div.killWindowDurationSec = bestWindowSec;
            div.killWindowTtkBaseSec = bestTtkBase;
            div.killWindowTtkSysSec = bestTtkSys;
            div.killWindowExposureRisk = bestExposureRisk;
            div.killWindowExpiresAt = now + Math.min(6.5f, bestWindowSec);
            div.killWindowPreferredBearingDeg = bestPrefBearingDeg;
        } else {
            clearDivisionKillWindow(div);
        }
    }

    /**
     * Resolves the physical world-space radius for a division's Strike engagement band against {@code enemy},
     * honoring {@code div.strikeRange}, edge-to-edge hull collision clearance, Safety Overrides floors, and
     * dying-capital reactor death-blast clearance (< 22% hull).
     */
    public static float resolveEffectiveDivisionStrikeRange(
            CombatEngineAPI engine,
            DivisionState div,
            DivisionState enemy) {
        float wScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        if (div == null) return 520f * wScale;
        float baseStrike = (div.strikeRange > 150f)
                ? div.strikeRange
                : PermanentDivisionManager.clampDivisionStrikeRangeToStandoff(div);
        boolean shortRangeStrikeDiv = !div.hasExplicitCustomStrikeRange
                && ((div.standoffRange > 150f && div.standoffRange <= 560f * wScale)
                || (div.avgEngageRange > 150f && div.avgEngageRange <= 680f * wScale)
                || baseStrike < 430f * wScale);
        float standoffCeilRatio = div.hasExplicitCustomStrikeRange ? 1.00f : (shortRangeStrikeDiv ? 0.85f : 0.92f);
        float refEngage = (div.standoffRange > 250f) ? div.standoffRange : div.avgEngageRange;
        float maxEngage = shortRangeStrikeDiv
                ? Math.max(270f * wScale, refEngage * standoffCeilRatio)
                : Math.max(420f * wScale, refEngage * standoffCeilRatio);
        float minFloor = (div.hasExplicitCustomStrikeRange ? 350f : (shortRangeStrikeDiv ? 250f : 360f)) * wScale;
        float eff = Math.max(minFloor, Math.min(maxEngage, baseStrike));

        float myMaxHullR = 65f;
        List<ShipAPI> myAlive = div.getAliveMembers();
        for (int i = 0; i < myAlive.size(); i++) {
            ShipAPI ms = myAlive.get(i);
            if (ms == null) continue;
            float r = DivisionFormationNavigator.resolveEffectiveHullCollisionRadius(ms);
            if (r > myMaxHullR) myMaxHullR = r;
        }

        if (enemy != null) {
            float enemyRefHullR = 75f;
            boolean dyingCapitalHazard = false;
            ShipAPI focus = div.designatedFocusShip;
            if (shortRangeStrikeDiv
                    && focus != null
                    && focus.isAlive()
                    && !focus.isHulk()
                    && OtcAI.isShipVisibleToSide(engine, div.side, focus)) {
                enemyRefHullR = Math.max(60f, DivisionFormationNavigator.resolveEffectiveHullCollisionRadius(focus));
                dyingCapitalHazard = (focus.isCapital() || focus.isStation()) && focus.getHullLevel() < 0.22f;
            } else {
                List<ShipAPI> eAlive = enemy.getAliveMembers();
                for (int i = 0; i < eAlive.size(); i++) {
                    ShipAPI es = eAlive.get(i);
                    if (es == null || !OtcAI.isShipVisibleToSide(engine, div.side, es)) continue;
                    float er = DivisionFormationNavigator.resolveEffectiveHullCollisionRadius(es);
                    if (er > enemyRefHullR) enemyRefHullR = er;
                    if ((es.isCapital() || es.isStation()) && es.getHullLevel() < 0.22f) {
                        if (!shortRangeStrikeDiv
                                || div.centroid == null
                                || es.getLocation() == null
                                || DivisionCommanderAI.distance(div.centroid, es.getLocation()) <= 820f * wScale) {
                            dyingCapitalHazard = true;
                        }
                    }
                }
            }
            float clearancePad = dyingCapitalHazard ? 465f : (shortRangeStrikeDiv ? 95f : 210f);
            float minSafeClearance = (myMaxHullR + enemyRefHullR) + clearancePad;
            if (shortRangeStrikeDiv && !dyingCapitalHazard && div.avgEngageRange > 240f) {
                minSafeClearance = Math.min(minSafeClearance, div.avgEngageRange * 0.78f);
            }
            if (eff < minSafeClearance) {
                eff = minSafeClearance;
            }
        }
        return eff;
    }

    /**
     * Item E ("Trade Space for Time" / "Tactical Retreat"):
     * Computes an offset vector (dx, dy) from {@code div.centroid} (or the current engagement line) that shifts
     * the unit's space centroid away from peak enemy firepower and L/U crossfire while keeping the unit at the outer
     * edge of its own effective gun range (0.94x..1.05x avgEngageRange) so weapons continue firing during withdrawal.
     */
    public static void computeTradeSpaceForTimeOffset(
            CombatEngineAPI engine,
            DivisionState div,
            DivisionState enemyDiv,
            BattleGroupState myGroup,
            Vector2f outOffset) {
        if (outOffset == null) return;
        outOffset.set(0f, 0f);
        if (div == null) return;

        Vector2f threatCenter = null;
        float enemyRange = 1050f;
        if (enemyDiv != null && enemyDiv.isCombatEffective()) {
            threatCenter = OtcAI.getVisibleCentroidForSide(engine, div.side, enemyDiv);
            enemyRange = Math.max(750f, enemyDiv.avgEngageRange);
        } else if (myGroup != null && myGroup.primaryThreatEnemyDivision != null
                && myGroup.primaryThreatEnemyDivision.isCombatEffective()) {
            threatCenter = OtcAI.getVisibleCentroidForSide(engine, div.side, myGroup.primaryThreatEnemyDivision);
            enemyRange = Math.max(750f, myGroup.primaryThreatEnemyDivision.avgEngageRange);
        }
        float wScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        float retreatDirY = OtcAI.getBattleGroupRetreatDirY(myGroup);
        boolean isRearguardEscape = (myGroup != null && myGroup.missionContext == DivisionModel.MissionContextType.REARGUARD_ACTION);
        if (threatCenter == null) {
            outOffset.set(0f, retreatDirY * 420f * wScale);
            return;
        }

        float dx = div.centroid.x - threatCenter.x;
        float dy = div.centroid.y - threatCenter.y;
        float dist = (float) Math.sqrt(dx * dx + dy * dy);
        if (dist < 1f) {
            dx = 0f;
            dy = retreatDirY;
            dist = 1f;
        }
        float awayX = dx / dist;
        float awayY = dy / dist;
        if (isRearguardEscape) {
            // In a Rearguard Escape (FleetGoal.ESCAPE), always bias tactical withdrawal North (+Y) toward the escape exit!
            awayY = Math.max(0.35f, awayY + 0.55f);
            float nLen = (float) Math.sqrt(awayX * awayX + awayY * awayY);
            if (nLen > 1e-4f) {
                awayX /= nLen;
                awayY /= nLen;
            }
        }
        float latX = -awayY;
        float latY = awayX;

        // Target distance: step back to the outer band of our own gun envelope (or just outside short-range enemy alpha)
        float myRange = Math.max(780f * wScale, div.avgEngageRange > 250f ? div.avgEngageRange : div.standoffRange);
        float desiredKiteDist = Math.max(myRange * 0.96f, Math.min(myRange * 1.06f, enemyRange * 0.98f));
        float radialStep = clampVal(desiredKiteDist - dist + 280f * wScale, 240f * wScale, 640f * wScale);

        // Check rear and lateral boundary clearance so we never back straight into a map corner;
        // if rear clearance is tight or we are in a crossfire cordon, slide laterally toward the open side!
        float rearClear = computeDirectionalBoundaryClearance(engine, div.centroid, awayX, awayY, 150f);
        float leftClear = computeDirectionalBoundaryClearance(engine, div.centroid, latX, latY, 150f);
        float rightClear = computeDirectionalBoundaryClearance(engine, div.centroid, -latX, -latY, 150f);

        float latSign = (leftClear >= rightClear) ? 1f : -1f;
        if (myGroup != null && myGroup.mainEffortDivision != null && myGroup.mainEffortDivision != div) {
            // Slide toward friendly Main Effort / independent mass for mutual fire support
            Vector2f anchor = (myGroup.organizationRatio < 0.65f && myGroup.friendlyIndependentTsf > 15f)
                    ? myGroup.independentCentroid
                    : myGroup.mainEffortDivision.centroid;
            float toAnchor = (anchor.x - div.centroid.x) * latX + (anchor.y - div.centroid.y) * latY;
            if (Math.abs(toAnchor) > 120f) {
                latSign = Math.signum(toAnchor);
            }
        }

        float latStep = (div.crossfireCordonIndex >= 0.28f) ? 310f : 175f;
        if (rearClear < 900f) {
            float pinch = clampVal((900f - rearClear) / 700f, 0f, 0.75f);
            radialStep *= (1f - pinch * 0.65f);
            latStep += pinch * 340f;
        }
        outOffset.set(awayX * radialStep + latX * latSign * latStep, awayY * radialStep + latY * latSign * latStep);
    }

    /**
     * Item F ("Feigned Retreat"):
     * Computes the Stage-1 bait withdrawal offset (dx, dy) that lures {@code enemyDiv} forward along a corridor
     * flanked by {@code hammerDiv} (or by our own division's wings) so the enemy overextends into an alpha-strike kill zone.
     */
    public static void computeFeignedRetreatBaitOffset(
            CombatEngineAPI engine,
            DivisionState baitDiv,
            DivisionState enemyDiv,
            DivisionState hammerDiv,
            BattleGroupState myGroup,
            Vector2f outOffset) {
        if (outOffset == null) return;
        outOffset.set(0f, 0f);
        if (baitDiv == null || enemyDiv == null) return;

        Vector2f ePos = OtcAI.getVisibleCentroidForSide(engine, baitDiv.side, enemyDiv);
        float dx = baitDiv.centroid.x - ePos.x;
        float dy = baitDiv.centroid.y - ePos.y;
        float dist = (float) Math.sqrt(dx * dx + dy * dy);
        if (dist < 1f) {
            dx = 0f;
            dy = (baitDiv.side == 0) ? -1f : 1f;
            dist = 1f;
        }
        float awayX = dx / dist;
        float awayY = dy / dist;
        float latX = -awayY;
        float latY = awayX;

        // Pull back 420..560u while angling slightly away from hammerDiv so the enemy turns its side/stern to the hammer!
        float lureDepth = 480f;
        float latBias = 0f;
        if (hammerDiv != null && hammerDiv != baitDiv && hammerDiv.isCombatEffective()) {
            float hammerLat = (hammerDiv.centroid.x - baitDiv.centroid.x) * latX
                    + (hammerDiv.centroid.y - baitDiv.centroid.y) * latY;
            latBias = (hammerLat >= 0f ? -1f : 1f) * 210f;
        }
        outOffset.set(awayX * lureDepth + latX * latBias, awayY * lureDepth + latY * latBias);
    }

    /**
     * Item F Defensive Counter:
     * Evaluates visible enemy divisions for signs of a "Feigned Retreat" bait trap (an enemy unit moving away while
     * still at low flux, high hull, and high weapon readiness, especially with a second enemy division nearby on the flank).
     */
    public static void updateEnemyFeignedRetreatSuspicion(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup) {
        if (myGroup == null || enemyGroup == null || enemyGroup.divisions.isEmpty()) return;
        int observerSide = myGroup.side;
        Vector2f myRef = (myGroup.organizationRatio < 0.50f && myGroup.friendlyIndependentTsf > 15f)
                ? myGroup.independentCentroid
                : myGroup.fleetCentroid;

        for (int i = 0; i < enemyGroup.divisions.size(); i++) {
            DivisionState eDiv = enemyGroup.divisions.get(i);
            if (eDiv == null || !eDiv.isCombatEffective()) continue;
            if (!OtcAI.isDivisionVisibleToSide(engine, observerSide, eDiv)) {
                eDiv.closingSpeedToEnemy = 0f;
                eDiv.enemyFeignedRetreatSuspicion *= 0.45f;
                continue;
            }

            Vector2f ePos = OtcAI.getVisibleCentroidForSide(engine, observerSide, eDiv);
            // Compute closing velocity, flux, hull, and readiness strictly from visible enemy members
            float toMyX = myRef.x - ePos.x;
            float toMyY = myRef.y - ePos.y;
            float toMyLen = (float) Math.sqrt(toMyX * toMyX + toMyY * toMyY);
            float closingSpeed = 0f;
            float vxSum = 0f;
            float vySum = 0f;
            int vCnt = 0;
            float fluxSum = 0f;
            float hullSum = 0f;
            float visLiveFp = 0f;
            float visMaxFp = 0f;
            int visCnt = 0;
            int visAbleCnt = 0;
            List<ShipAPI> eMembers = eDiv.members;
            for (int k = 0, en = eMembers.size(); k < en; k++) {
                ShipAPI es = eMembers.get(k);
                if (es == null || !es.isAlive() || es.isHulk() || es.isExpired()) continue;
                if (!OtcAI.isShipVisibleToSide(engine, observerSide, es)) continue;
                visCnt++;
                if (!DivisionState.isShipUnable(es)) {
                    visAbleCnt++;
                }
                float shipFlux = (es.getFluxTracker() != null)
                        ? es.getFluxTracker().getFluxLevel()
                        : es.getFluxLevel();
                fluxSum += shipFlux;
                hullSum += es.getHullLevel();
                visLiveFp += computeShipLiveFirepowerScore(es, false);
                visMaxFp += Math.max(1f, computeShipLiveFirepowerScore(es, true));
                if (es.getVelocity() != null) {
                    vxSum += es.getVelocity().x;
                    vySum += es.getVelocity().y;
                    vCnt++;
                }
            }
            if (visCnt == 0) {
                eDiv.closingSpeedToEnemy = 0f;
                eDiv.enemyFeignedRetreatSuspicion *= 0.45f;
                continue;
            }
            if (toMyLen > 1f && vCnt > 0) {
                closingSpeed = ((vxSum / vCnt) * toMyX + (vySum / vCnt) * toMyY) / toMyLen;
            }
            eDiv.closingSpeedToEnemy = closingSpeed;

            float visAvgFlux = fluxSum / visCnt;
            float visAvgHull = hullSum / visCnt;
            boolean visAble = (visAbleCnt > 0) && ((float) visAbleCnt / visCnt > 0.35f);
            float visWeaponReadiness = (visMaxFp > 1f)
                    ? clampVal(visLiveFp / visMaxFp, 0.08f, 1.0f)
                    : eDiv.weaponReadinessRatio;

            float suspicion = 0f;
            // If a visible enemy division is withdrawing (closingSpeed < -28) despite low flux, healthy hull, and ready weapons,
            // it is likely trading space or feigning retreat to bait us into an alpha strike!
            if (closingSpeed < -28f
                    && visAble
                    && visAvgFlux < 0.46f
                    && visAvgHull > 0.72f
                    && visWeaponReadiness >= 0.62f) {
                suspicion = 0.55f + clampVal((-closingSpeed - 28f) / 140f, 0f, 0.25f);
                // Check if another visible combat-ready enemy division is lurking within 2100u to spring a crossfire ambush
                for (int j = 0; j < enemyGroup.divisions.size(); j++) {
                    if (i == j) continue;
                    DivisionState lurker = enemyGroup.divisions.get(j);
                    if (lurker == null || !lurker.isAbleCombatEffective()) continue;
                    if (!OtcAI.isDivisionVisibleToSide(engine, observerSide, lurker)) continue;
                    Vector2f lurkerPos = OtcAI.getVisibleCentroidForSide(engine, observerSide, lurker);
                    if (distance(ePos, lurkerPos) > 2100f) continue;
                    float lFluxSum = 0f;
                    int lVisCnt = 0;
                    int lAbleCnt = 0;
                    List<ShipAPI> lMembers = lurker.members;
                    for (int lm = 0, ln = lMembers.size(); lm < ln; lm++) {
                        ShipAPI ls = lMembers.get(lm);
                        if (ls == null || !ls.isAlive() || ls.isHulk() || ls.isExpired()) continue;
                        if (!OtcAI.isShipVisibleToSide(engine, observerSide, ls)) continue;
                        lVisCnt++;
                        if (!DivisionState.isShipUnable(ls)) lAbleCnt++;
                        lFluxSum += (ls.getFluxTracker() != null)
                                ? ls.getFluxTracker().getFluxLevel()
                                : ls.getFluxLevel();
                    }
                    if (lVisCnt > 0 && lAbleCnt > 0 && (lFluxSum / lVisCnt) < 0.55f) {
                        suspicion = Math.min(1.0f, suspicion + 0.30f);
                        break;
                    }
                }
            }
            eDiv.enemyFeignedRetreatSuspicion = eDiv.enemyFeignedRetreatSuspicion * 0.45f + suspicion * 0.55f;
        }
    }

    /**
     * Scores how well a candidate station point exploits blind spots or disunified weapon arcs
     * of the target enemy division.
     * Returns a positive bonus when candidatePos lies in the target division's weak/stern/venting sector
     * or engages only the outer ship of a disunified enemy formation.
     */
    public static float evaluateBlindSpotAdvantage(
            CombatEngineAPI engine,
            int observerSide,
            DivisionState enemyDiv,
            Vector2f candidatePos) {

        if (enemyDiv == null || candidatePos == null) return 0f;
        float totalAdvantage = 0f;

        for (ShipAPI e : enemyDiv.getAliveMembers()) {
            if (!OtcAI.isShipVisibleToSide(engine, observerSide, e)) continue;
            ShipFirepowerRose rose = rosesByShipId.get(e.getId());
            if (rose == null || rose.peakSectorShortDot <= 5f) continue;

            float dx = candidatePos.x - e.getLocation().x;
            float dy = candidatePos.y - e.getLocation().y;
            float dist = (float) Math.sqrt(dx * dx + dy * dy);
            if (dist > rose.maxGeneralRange + 900f) continue;

            float worldBearing = (dist > 1f)
                    ? normalizeAngle360((float) Math.toDegrees(Math.atan2(dy, dx)))
                    : rose.smoothedFacingDeg;
            float bearingShortDot = Math.max(
                    rose.sampleShortDotAtWorldAngle(worldBearing),
                    rose.sampleHybridAtWorldAngle(worldBearing) * 0.90f);
            float sectorRatio = bearingShortDot / Math.max(1f, rose.peakSectorShortDot);

            // If this bearing has < 55% of the ship's peak arc firepower (e.g. stern/quarter blind spot or disunified facing)
            float fp = computeEffectiveShipCombatPower(e);
            if (sectorRatio < 0.55f) {
                totalAdvantage += (0.55f - sectorRatio) * fp * 14f;
            }
            // Extra temporal blind-spot bonus if the enemy ship is overloaded, venting, or above 80% flux
            if (rose.liveReadinessMult < 0.25f) {
                totalAdvantage += fp * 12f;
            } else if (e.getFluxLevel() >= 0.78f) {
                totalAdvantage += fp * 6f;
            }
        }
        return totalAdvantage;
    }

    /**
     * Evaluates candidate stations along an arc around centerPos at radius, choosing a position that:
     *  - Avoids L-shaped and U-shaped crossfire cordons (low effectiveDanger & low cordonIndex)
     *  - Exploits enemy blind spots / disunified weapon arcs (high evaluateBlindSpotAdvantage)
     *  - Maintains strong hysteresis stickiness toward preferredPos and the division's current stationPoint
     *    so stations glide smoothly and never jump back and forth.
     */
    public static void optimizeStationAlongArc(
            CombatEngineAPI engine,
            DivisionState myDiv,
            DivisionState targetEnemyDiv,
            Vector2f arcCenter,
            Vector2f preferredPos,
            float maxArcSweepDeg,
            int numSamples,
            Vector2f outStation) {

        if (myDiv == null || arcCenter == null || preferredPos == null) {
            if (outStation != null && preferredPos != null) outStation.set(preferredPos);
            return;
        }
        if (rosesByShipId.isEmpty() || numSamples <= 1) {
            outStation.set(preferredPos);
            return;
        }

        float dx = preferredPos.x - arcCenter.x;
        float dy = preferredPos.y - arcCenter.y;
        float radius = (float) Math.sqrt(dx * dx + dy * dy);
        if (radius < 150f) {
            outStation.set(preferredPos);
            return;
        }

        float baseAngleDeg = (float) Math.toDegrees(Math.atan2(dy, dx));
        float shieldArc = computeDivisionAvgShieldArc(myDiv);
        boolean missileStandoffDiv = myDiv.hasMissileStrikeCapability
                && ((myDiv.archetype != null && myDiv.archetype.isMissileArchetype())
                || myDiv.primaryMissileLoadoutRatio >= 0.45f
                || myDiv.currentIntent == DivisionModel.DivisionIntentType.TOT_MISSILE_STRIKE
                || myDiv.currentIntent == DivisionModel.DivisionIntentType.HARASSING_MISSILE_ATTACK);
        BattleGroupState myGroup = resolveActiveGroupContainingDivision(myDiv);
        BattleGroupState enemyGroup = resolvePreferredOpposingGroupForSide(myDiv.side);

        // Evaluate the default preferredPos first so we only shift if another angle is meaningfully better
        PointFirepowerEval prefEval = evaluatePoint(engine, myDiv.side, preferredPos, shieldArc);
        // Fast path: if preferredPos has zero crossfire cordon and low danger (and low PD saturation for missile boats), keep preferredPos
        if (prefEval.cordonIndex < 0.18f
                && prefEval.effectiveDanger < 120f
                && (!missileStandoffDiv || (prefEval.incomingPd + prefEval.incomingHybrid) < 75f)) {
            outStation.set(preferredPos);
            return;
        }

        float bestScore = -Float.MAX_VALUE;
        float bestX = preferredPos.x;
        float bestY = preferredPos.y;

        boolean hasPrevStation = (myDiv.stationPoint.x != 0f || myDiv.stationPoint.y != 0f);
        float halfSamples = (numSamples - 1) * 0.5f;
        // Cap effective angular sweep on large flank rings so a single sample step never teleports stationPoint 1,000-2,000u!
        float maxArcChord = 1350f * CombatPhysicsProfile.getWeaponRangeScale(engine);
        float chordLimitedDeg = (radius > 100f) ? (float) Math.toDegrees(maxArcChord / radius) : maxArcSweepDeg;
        float effArcSweepDeg = Math.min(maxArcSweepDeg, Math.max(18f, chordLimitedDeg));

        for (int i = 0; i < numSamples; i++) {
            float offsetFraction = (halfSamples > 0f) ? ((i - halfSamples) / halfSamples) : 0f;
            float angleDeg = baseAngleDeg + offsetFraction * effArcSweepDeg;
            float rad = (float) Math.toRadians(angleDeg);
            float candX = arcCenter.x + (float) Math.cos(rad) * radius;
            float candY = arcCenter.y + (float) Math.sin(rad) * radius;
            Vector2f cand = new Vector2f(candX, candY);

            PointFirepowerEval eval = (i == (int) halfSamples)
                    ? prefEval
                    : evaluatePoint(engine, myDiv.side, cand, shieldArc);
            float blindSpotBonus = (targetEnemyDiv != null)
                    ? evaluateBlindSpotAdvantage(engine, myDiv.side, targetEnemyDiv, cand)
                    : 0f;
            float netSpace = (myGroup != null || enemyGroup != null)
                    ? evaluateNetSpaceControlAtPoint(engine, myDiv.side, cand, myGroup, enemyGroup)
                    : 0f;

            // Score candidate: reward blind spots (boosted when our division can angularly out-turn the enemy!),
            // 24-spoke friendly Space continuity, and friendly fire; penalize L/U cordons
            float outmaneuverBoost = 1.0f + 0.55f * clampVal(myDiv.angularOutmaneuverRatio - 0.75f, 0f, 1.0f);
            float score = blindSpotBonus * 1.15f * outmaneuverBoost
                    + netSpace * 0.85f
                    + eval.friendlyShortDot * 0.12f
                    - eval.effectiveDanger * 0.55f
                    - eval.cordonIndex * 520f;

            if (missileStandoffDiv) {
                score -= eval.incomingPd * 0.28f + eval.incomingHybrid * 0.24f;
            }

            // Penalize high-alpha delete zones when our division already has elevated flux
            if (myDiv.avgFluxLevel >= 0.40f || myDiv.maxMemberFluxLevel >= 0.60f) {
                score -= eval.incomingAlpha * 0.45f;
            }

            // Deviation penalty from doctrinal preferred angle (keeps doctrinal geometry unless crossfire/PD forces a shift)
            score -= Math.abs(offsetFraction) * 165f;

            // Map-edge tactical awareness (Item D):
            score += evaluateMapEdgeStationScore(engine, myDiv, arcCenter, cand, myDiv.localForceRatio < 0.85f);

            // Temporal hysteresis stickiness toward current stationPoint so station never flickers
            if (hasPrevStation) {
                float distToPrev = distance(cand, myDiv.stationPoint);
                score -= distToPrev * 0.24f;
            }

            // 24-spoke directional Time reachability cost from current division centroid
            float distFromDiv = distance(cand, myDiv.centroid);
            float bearingFromDiv = (float) Math.toDegrees(Math.atan2(cand.y - myDiv.centroid.y, cand.x - myDiv.centroid.x));
            float dirTimeR = getDirectionalTimeRadius(myDiv, bearingFromDiv);
            float timeCost = (dirTimeR > 120f && distFromDiv > dirTimeR)
                    ? (dirTimeR * 0.06f + (distFromDiv - dirTimeR) * 0.18f)
                    : (distFromDiv * 0.08f);
            score -= timeCost;

            if (score > bestScore) {
                bestScore = score;
                bestX = candX;
                bestY = candY;
            }
        }

        outStation.set(bestX, bestY);
    }

    public static float computeDivisionAvgShieldArc(DivisionState div) {
        if (div == null) return 180f;
        List<ShipAPI> alive = div.getAliveMembers();
        if (alive.isEmpty()) return 180f;
        float sum = 0f;
        for (ShipAPI s : alive) {
            sum += computeShipShieldArcForEval(s);
        }
        return sum / alive.size();
    }

    public static float computeShipShieldArcForEval(ShipAPI s) {
        if (s == null) return 180f;
        ShieldAPI sh = s.getShield();
        if (sh != null && sh.getType() != ShieldAPI.ShieldType.NONE && sh.getArc() > 0f) {
            return sh.getArc();
        }
        if (ShipCapabilityProfile.hasTruePhaseCloak(s)) {
            return 270f;
        }
        return 90f; // Unshielded hulls are vulnerable to multi-angle crossfire
    }

    /**
     * Resolves an officer or captain's aggression bias from their Starsector personality
     * ({@code STEADY = 1.00f} default when un-officered or default captain).
     */
    public static float resolveOfficerAggressionBias(com.fs.starfarer.api.characters.PersonAPI person) {
        if (person == null || person.isDefault()
                || person.getPersonalityAPI() == null
                || person.getPersonalityAPI().getId() == null) {
            return 1.00f;
        }
        String pId = person.getPersonalityAPI().getId();
        switch (pId) {
            case com.fs.starfarer.api.impl.campaign.ids.Personalities.TIMID:
                return 0.55f;
            case com.fs.starfarer.api.impl.campaign.ids.Personalities.CAUTIOUS:
                return 0.78f;
            case com.fs.starfarer.api.impl.campaign.ids.Personalities.AGGRESSIVE:
                return 1.28f;
            case com.fs.starfarer.api.impl.campaign.ids.Personalities.RECKLESS:
                return 1.55f;
            case "fearless":
                return 1.60f;
            case com.fs.starfarer.api.impl.campaign.ids.Personalities.STEADY:
            default:
                return 1.00f;
        }
    }

    /**
     * Combines the Division Commander's personality ({@code div.commander}) with the individual
     * Ship Captain's personality ({@code ship.getCaptain()}, default {@code Steady = 1.00f}).
     * On standoff/scouting missions (or when an individual ship captain is more cautious than the
     * division commander), weights toward survival so a Steady/Cautious captain refuses suicidal
     * pocket dives while Aggressive/Reckless captains retain their doctrinal willingness to press.
     */
    public static float resolveEffectivePursuitAggression(
            ShipAPI ship,
            DivisionState div,
            boolean standoffPosture) {
        float divBias = (div != null && div.commander != null) ? div.commander.aggressionBias : 1.00f;
        float capBias = (ship != null) ? resolveOfficerAggressionBias(ship.getCaptain()) : divBias;
        if (ship == null) {
            return divBias;
        }
        if (standoffPosture || capBias < divBias) {
            return Math.min(divBias, capBias) * 0.65f + (divBias + capBias) * 0.175f;
        }
        return divBias * 0.45f + capBias * 0.55f;
    }

    /**
     * Computes the non-suicidal effective damage/flux absorption buffer (in EHP units matching
     * {@link PointFirepowerEval#effectiveDanger}) that {@code ship} can absorb before its captain
     * faces shield collapse / lethal hull loss.
     */
    public static float computeShipPursuitSurvivalBuffer(ShipAPI ship, float effAggression) {
        if (ship == null) return 6000f;
        float shieldHeadroom = 0f;
        ShieldAPI sh = ship.getShield();
        com.fs.starfarer.api.combat.FluxTrackerAPI ft = ship.getFluxTracker();
        boolean ovlOrVent = ft != null && ft.isOverloadedOrVenting();
        if (!ovlOrVent && sh != null && sh.getType() != ShieldAPI.ShieldType.NONE && ft != null && ft.getMaxFlux() > 1f) {
            float remFlux = Math.max(0f, ft.getMaxFlux() - ft.getCurrFlux());
            float eff = Math.max(0.35f, sh.getFluxPerPointOfDamage());
            shieldHeadroom = remFlux / eff;
        } else if (!ovlOrVent && ShipCapabilityProfile.hasTruePhaseCloak(ship) && ft != null && ft.getMaxFlux() > 1f) {
            shieldHeadroom = Math.max(0f, ft.getMaxFlux() - ft.getCurrFlux()) * 1.15f;
        }
        float anvilNow = computeShipAnvilDurability(ship, false);
        boolean shieldlessTank = isShieldlessArmorTank(ship);
        float hullWillingness = shieldlessTank
                ? 0.55f
                : (effAggression <= 0.82f ? 0.10f : (effAggression <= 1.12f ? 0.18f : (effAggression <= 1.40f ? 0.28f : 0.42f)));
        return Math.max(400f, shieldHeadroom + anvilNow * hullWillingness);
    }

    public static float computeShipEscapeHorizonSeconds(ShipAPI ship, boolean standoffPosture) {
        if (ship == null) return standoffPosture ? 8.0f : 6.0f;
        float maxSpd = Math.max(35f, ShipCaptainAI.resolveUngovernedMaxSpeed(ship));
        float decel = Math.max(12f, ship.getDeceleration());
        return (maxSpd / decel) + (standoffPosture ? 5.0f : 3.6f);
    }

    /**
     * Measures how deeply {@code targetLoc} sits behind forward/flanking visible able enemy warships
     * along the {@code [origin -> targetLoc]} approach corridor ({@code > 0} su = target has fallen back
     * behind closer screening or flanking enemy hulls that form the jaws of an L/U salient).
     */
    public static float computeEnemyScreeningPocketDepth(
            CombatEngineAPI engine,
            int observerSide,
            Vector2f origin,
            Vector2f targetLoc,
            ShipAPI targetShip,
            DivisionState targetDiv) {
        if (engine == null || origin == null || targetLoc == null) return 0f;
        float dx = targetLoc.x - origin.x;
        float dy = targetLoc.y - origin.y;
        float dTarget = (float) Math.sqrt(dx * dx + dy * dy);
        if (dTarget <= 720f) return 0f;
        float ux = dx / dTarget;
        float uy = dy / dTarget;
        float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        float maxLaneHalfWidth = 1400f * rScale;

        float maxPocketDepth = 0f;
        for (ShipFirepowerRose rose : rosesByShipId.values()) {
            ShipAPI es = rose.ship;
            if (es == null || es == targetShip || es.isFighter() || !es.isAlive() || es.isHulk() || es.isExpired()) {
                continue;
            }
            if (es.getOwner() == observerSide) continue;
            if (DivisionState.isShipUnable(es) || es.isRetreating()) continue;
            if (!OtcAI.isShipVisibleToSide(engine, observerSide, es)) continue;
            if (targetShip == null && targetDiv != null && targetDiv.members != null && targetDiv.members.contains(es)) {
                continue;
            }
            if (rose.maxGeneralRange <= 200f && es.getNumFighterBays() == 0) continue;
            Vector2f eLoc = es.getLocation();
            if (eLoc == null) continue;
            float odx = eLoc.x - origin.x;
            float ody = eLoc.y - origin.y;
            float proj = odx * ux + ody * uy;
            if (proj <= 120f || proj >= dTarget - 120f) continue;
            float perp = Math.abs(odx * (-uy) + ody * ux);
            float hullReach = Math.min(maxLaneHalfWidth, Math.max(850f * rScale, rose.maxGeneralRange * 0.85f));
            if (perp <= hullReach) {
                float depth = dTarget - proj;
                if (depth > maxPocketDepth) {
                    maxPocketDepth = depth;
                }
            }
        }
        return maxPocketDepth;
    }

    private static final Vector2f SCRATCH_PURSUIT_SAMPLE = new Vector2f();

    /**
     * Unified TSFC + Officer-Personality Pursuit & Pocket-Entry Governor.
     *
     * <p>Determines whether {@code div} (and optional individual {@code ship}) may drop {@code DO_NOT_PURSUE} /
     * step forward into enemy space at {@code chaseTargetLoc} to press a retreating, kiting, or high-flux enemy,
     * weighing:
     * <ol>
     *   <li><b>Command (Personality)</b>: Effective aggression blending {@code div.commander} and {@code ship.getCaptain()}
     *       (default {@code Steady = 1.00}, averse to suicidal trades unless explicitly ordered via Full Assault / Eliminate).</li>
     *   <li><b>Space (Crossfire & Pocket Depth)</b>: Projected {@code cordonIndex} (L/U crossfire) and forward screening
     *       depth ({@link #computeEnemyScreeningPocketDepth}).</li>
     *   <li><b>Firepower</b>: Cordon-discounted {@code localForceRatio} against personality commitment floor.</li>
     *   <li><b>Time</b>: Counter-attack collapse horizon {@code T_counter = BufferEHP / effectiveDanger} vs Newtonian
     *       braking/escape horizon {@code T_escape}, plus vent-completion race when chasing a venting hull behind cover.</li>
     * </ol>
     */
    public static boolean isPursuitIntoEnemySpacePermissible(
            CombatEngineAPI engine,
            DivisionState div,
            DivisionModel.BattleGroupState myGroup,
            ShipAPI ship,
            Vector2f chaseTargetLoc,
            ShipAPI targetShip,
            DivisionState targetDiv,
            boolean standoffPosture) {
        if (engine == null || div == null) return true;
        if (OtcAI.isFullAssaultActive(engine, myGroup)
                || div.isEliminateEnemyOrder()
                || div.isAssaultObjectiveOrder()) {
            return true;
        }
        if (myGroup != null) {
            if (myGroup.missionContext == DivisionModel.MissionContextType.INTERCEPTION) {
                return true;
            }
            if (myGroup.isPlayEnabled(PermanentDivisionManager.OtcPlay.MARTYRDOM)
                    && div.currentIntent == DivisionIntentType.PRESS_HOME) {
                return true;
            }
            float now = engine.getTotalElapsedTime(false);
            BattleGroupState oppGroup = resolvePreferredOpposingGroupForSide(myGroup.side);
            if (OtcAI.isEndgameMopUpActive(engine, myGroup, oppGroup, now)
                    || (myGroup.currentPhase == DivisionModel.BattlePhase.GENERAL_CHASE
                            && div.localForceRatio >= 2.60f
                            && div.crossfireCordonIndex < 0.25f)) {
                return true;
            }
        }

        float effBias = resolveEffectivePursuitAggression(ship, div, standoffPosture);
        // Timid / Cautious captains NEVER break Standoff discipline to chase retreating targets
        if (standoffPosture && effBias <= 0.82f) {
            return false;
        }

        float minForceRatio;
        float maxPermittedCordon;
        float minHorizonMult;
        float maxPocketDepth;
        if (effBias <= 0.82f) {
            minForceRatio = 1.50f;
            maxPermittedCordon = 0.28f;
            minHorizonMult = 2.60f;
            maxPocketDepth = 180f;
        } else if (effBias <= 1.12f) {
            // Steady (default): averse to dying; refuses pocket entries or marginal-ratio chases
            minForceRatio = standoffPosture ? 1.38f : 1.24f;
            maxPermittedCordon = standoffPosture ? 0.34f : 0.38f;
            minHorizonMult = standoffPosture ? 2.00f : 1.65f;
            maxPocketDepth = standoffPosture ? 240f : 340f;
        } else if (effBias <= 1.40f) {
            // Aggressive: presses wounded targets on moderate advantage, still avoids deep U-pockets on Standoff
            minForceRatio = standoffPosture ? 1.14f : 1.02f;
            maxPermittedCordon = standoffPosture ? 0.44f : 0.50f;
            minHorizonMult = 1.25f;
            maxPocketDepth = 480f;
        } else {
            // Reckless / Fearless: lunges for kills unless walking into instant overload collapse
            minForceRatio = standoffPosture ? 0.86f : 0.72f;
            maxPermittedCordon = 0.62f;
            minHorizonMult = 0.80f;
            maxPocketDepth = 820f;
        }

        Vector2f origin = (ship != null && ship.getLocation() != null) ? ship.getLocation() : div.centroid;
        if (origin == null) return true;
        Vector2f tgtPt = chaseTargetLoc;
        if (tgtPt == null && targetShip != null) {
            tgtPt = targetShip.getLocation();
        }
        if (tgtPt == null && targetDiv != null) {
            tgtPt = OtcAI.getVisibleCentroidForSide(engine, div.side, targetDiv);
        }
        if (tgtPt == null) return true;

        float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        float pocketDepth = computeEnemyScreeningPocketDepth(engine, div.side, origin, tgtPt, targetShip, targetDiv);
        if (pocketDepth > maxPocketDepth * rScale) {
            return false;
        }

        // Spec 01 C2-INV-31: Cohesive battleship-line kill-press step-in on an UNSCREENED focused warship whose flux/hull
        // is already buckling under concentrated capital fire while our battleship line retains low-flux headroom (<36%).
        // Scoped strictly to BATTLESHIP_DIVISION so cruisers/destroyers preserve full counter-attack survival margins.
        boolean unscreenedLineKillPress = !standoffPosture
                && div.archetype == DivisionModel.DivisionArchetype.BATTLESHIP_DIVISION
                && div.avgFluxLevel < 0.36f
                && effBias > 0.82f
                && targetShip != null
                && targetShip == div.designatedFocusShip
                && div.focusTargetKillPress >= 0.58f
                && pocketDepth <= 75f * rScale;

        // Project chase point partway along [origin -> tgtPt] (220u cohesive line step-in, or up to 720u deep chase)
        float dx = tgtPt.x - origin.x;
        float dy = tgtPt.y - origin.y;
        float dist = (float) Math.sqrt(dx * dx + dy * dy);
        float stepDist = unscreenedLineKillPress
                ? Math.min(220f * rScale, dist * 0.22f)
                : Math.min(720f * rScale, dist * 0.50f);
        if (dist > 1f) {
            SCRATCH_PURSUIT_SAMPLE.set(origin.x + (dx / dist) * stepDist, origin.y + (dy / dist) * stepDist);
        } else {
            SCRATCH_PURSUIT_SAMPLE.set(origin);
        }

        float shieldArc = (ship != null) ? computeShipShieldArcForEval(ship) : computeDivisionAvgShieldArc(div);
        PointFirepowerEval eval = evaluatePoint(engine, div.side, SCRATCH_PURSUIT_SAMPLE, shieldArc);

        // Negligible enemy counter-attack envelope at the chase point (e.g. lone kiting frigate in open space)
        if (eval.effectiveDanger <= 28f && eval.incomingSustainedDot <= 22f) {
            return div.localEnemyStrength < 12f || div.localForceRatio >= minForceRatio * 0.85f;
        }

        if (eval.cordonIndex >= maxPermittedCordon && eval.effectiveDanger >= 35f) {
            return false;
        }

        float effMinForceRatio = unscreenedLineKillPress
                ? (minForceRatio * (1.0f - 0.30f * div.focusTargetKillPress))
                : minForceRatio;
        float cordonDiscountedRatio = div.localForceRatio / (1.0f + eval.cordonIndex * (unscreenedLineKillPress ? 0.55f : 0.90f));
        if (div.localEnemyStrength >= 10f && cordonDiscountedRatio < effMinForceRatio) {
            return false;
        }

        float bufferEhp;
        float tEscape;
        if (ship != null) {
            bufferEhp = computeShipPursuitSurvivalBuffer(ship, effAggressionForBuffer(effBias));
            tEscape = computeShipEscapeHorizonSeconds(ship, standoffPosture);
        } else {
            List<ShipAPI> aliveMems = div.getAliveMembers();
            int nAlive = Math.max(1, aliveMems.size());
            float perShipEhp = div.totalEffectiveHp / nAlive;
            bufferEhp = Math.max(600f, perShipEhp * (effBias <= 1.12f ? 0.42f : 0.58f));
            float escSum = 0f;
            int escCnt = 0;
            for (int i = 0, n = aliveMems.size(); i < n; i++) {
                ShipAPI m = aliveMems.get(i);
                if (m == null || DivisionState.isShipUnable(m)) continue;
                escSum += computeShipEscapeHorizonSeconds(m, standoffPosture);
                escCnt++;
            }
            if (escCnt > 0) {
                tEscape = escSum / escCnt;
            } else {
                float divSpd = Math.max(35f, div.weightedTimeSpeed > 15f ? div.weightedTimeSpeed : div.avgMaxSpeed);
                tEscape = clampVal(220f / divSpd, 0.8f, 4.5f) + (standoffPosture ? 5.0f : 3.8f);
            }
        }
        float tCounter = bufferEhp / Math.max(1f, eval.effectiveDanger);
        float effMinHorizonMult = (unscreenedLineKillPress && div.focusTargetBearingShips >= 2)
                ? (minHorizonMult * (1.0f - 0.36f * div.focusTargetKillPress))
                : minHorizonMult;
        if (tCounter < effMinHorizonMult * tEscape) {
            return false;
        }

        // Vent-Recovery Time Race: if targetShip is venting behind partial enemy screening and will finish venting
        // before we can close into weapon reach, chasing only arrives into a freshly-vented enemy line!
        if (targetShip != null
                && pocketDepth > 120f * rScale
                && targetShip.getFluxTracker() != null
                && targetShip.getFluxTracker().isVenting()) {
            float reach = Math.max(700f, div.avgEngageRange);
            float gapToClose = Math.max(0f, dist - reach * 0.95f);
            float closeSpd = Math.max(25f, (ship != null ? ShipCaptainAI.resolveUngovernedMaxSpeed(ship) : div.avgMaxSpeed));
            float tClose = gapToClose / closeSpd;
            if (tClose > targetShip.getFluxTracker().getTimeToVent() + 1.0f) {
                return false;
            }
        }
        return true;
    }

    private static float effAggressionForBuffer(float effBias) {
        return effBias;
    }

    /**
     * Computes a ship's current Effective HP (Shield HP + Armor HP + Hull HP):
     *  - Hull HP: remaining hull hitpoints (with hull-size fallback for headless mock ships).
     *  - Armor HP: remaining armor pool weighted by armor rating damage reduction and armor grid integrity.
     *  - Shield HP: remaining flux capacity divided by shield flux/damage efficiency and weighted by shield arc coverage
     *    (0 if overloaded or venting; phase cloak uses remaining soft-flux evasion capacity).
     */
    public static float computeShipEffectiveHp(ShipAPI ship) {
        return computeShipEffectiveHpInternal(ship, false);
    }

    /**
     * Computes a ship's maximum uninjured/unfluxed Effective HP (Max Shield HP + Max Armor HP + Max Hull HP).
     */
    public static float computeShipMaxEffectiveHp(ShipAPI ship) {
        return computeShipEffectiveHpInternal(ship, true);
    }

    /**
     * First-principles structural hull + 3-point Starsector Armor DR Effective HP for pre-combat / reserve
     * {@link com.fs.starfarer.api.fleet.FleetMemberAPI} evaluation (campaign flagship election, NPC division
     * organization, deployment waves, and undeployed reserve TSF). Shares the exact physical DR quadrature,
     * {@code getEffectiveArmorBonus()} (e.g. {@code ablative_armor}), {@code minArmorFraction}, {@code maxArmorDR},
     * and shieldless hard-flux poise as live {@link #computeShipEffectiveHp(ShipAPI)}.
     */
    public static float computeFleetMemberArmorAndHullEhp(
            HullSize size,
            float hullHp,
            float rawArmor,
            com.fs.starfarer.api.combat.MutableShipStatsAPI mStats,
            com.fs.starfarer.api.combat.ShipVariantAPI var,
            String systemId,
            boolean isShieldlessWarship) {
        float effArmor = rawArmor;
        if (mStats != null && mStats.getEffectiveArmorBonus() != null) {
            float computed = mStats.getEffectiveArmorBonus().computeEffective(rawArmor);
            if (computed > 0f) {
                effArmor = computed;
            }
        } else if (var != null && var.hasHullMod("ablative_armor")) {
            effArmor = rawArmor * 0.10f;
        }
        float minArmorFrac = 0.05f;
        if (mStats != null && mStats.getMinArmorFraction() != null) {
            float v = mStats.getMinArmorFraction().getModifiedValue();
            if (v > 0.0005f && v <= 0.50f) {
                minArmorFrac = v;
            }
        } else if (var != null && var.hasHullMod("ablative_armor")) {
            minArmorFrac = 0.005f;
        }
        float maxDr = resolveMaxArmorDamageReduction(mStats);
        float armorEhp = computeArmorStripEhp(size, rawArmor, effArmor, minArmorFrac, maxDr, 1.0f);
        float hullEhp = computeResidualArmorHullEhp(hullHp, effArmor, minArmorFrac, maxDr, 1.0f);
        if (mStats != null) {
            if (mStats.getArmorDamageTakenMult() != null) {
                float adm = mStats.getArmorDamageTakenMult().getModifiedValue();
                if (adm > 0.05f && adm < 5.0f) {
                    armorEhp /= adm;
                }
            }
            if (mStats.getHullDamageTakenMult() != null) {
                float hdm = mStats.getHullDamageTakenMult().getModifiedValue();
                if (hdm > 0.05f && hdm < 5.0f) {
                    hullEhp /= hdm;
                }
            }
        }
        float combined = hullEhp + armorEhp;
        if (systemId != null) {
            String sid = systemId.toLowerCase(Locale.ROOT);
            if (sid.contains("damper")) {
                combined *= 1.32f;
            } else if (sid.contains("fortressshield")) {
                combined *= 1.25f;
            }
        }
        if (isShieldlessWarship) {
            combined *= 1.12f;
        }
        return combined;
    }

    private static float computeStarsectorArmorDrMultiplier(float effArmorAtState, float maxDr) {
        if (effArmorAtState <= 1.0f) return 1.0f;
        float floorMult = Math.max(0.10f, 1.0f - maxDr);
        // Mixed combat hit spectrum: 30% rapid kinetic/beams (180), 45% medium energy/ballistic (450), 25% heavy HE/torps (1100)
        float m180 = Math.max(floorMult, 180f / (180f + effArmorAtState));
        float m450 = Math.max(floorMult, 450f / (450f + effArmorAtState));
        float m1100 = Math.max(floorMult, 1100f / (1100f + effArmorAtState));
        float avgTakenMult = 0.30f * m180 + 0.45f * m450 + 0.25f * m1100;
        return 1.0f / Math.max(floorMult, avgTakenMult);
    }

    private static float resolveEffectiveDrArmor(
            ShipAPI ship,
            com.fs.starfarer.api.combat.MutableShipStatsAPI mStats,
            float rawArmor) {
        if (mStats != null && mStats.getEffectiveArmorBonus() != null) {
            float computed = mStats.getEffectiveArmorBonus().computeEffective(rawArmor);
            if (computed > 0f) {
                return computed;
            }
        }
        if (ship.getVariant() != null && ship.getVariant().hasHullMod("ablative_armor")) {
            return rawArmor * 0.10f;
        }
        return rawArmor;
    }

    private static float resolveMinArmorFraction(
            ShipAPI ship,
            com.fs.starfarer.api.combat.MutableShipStatsAPI mStats) {
        if (mStats != null && mStats.getMinArmorFraction() != null) {
            float v = mStats.getMinArmorFraction().getModifiedValue();
            if (v > 0.0005f && v <= 0.50f) {
                return v;
            }
        }
        if (ship.getVariant() != null && ship.getVariant().hasHullMod("ablative_armor")) {
            return 0.005f;
        }
        return 0.05f;
    }

    private static float resolveMaxArmorDamageReduction(com.fs.starfarer.api.combat.MutableShipStatsAPI mStats) {
        if (mStats != null && mStats.getMaxArmorDamageReduction() != null) {
            float v = mStats.getMaxArmorDamageReduction().getModifiedValue();
            if (v >= 0.40f && v <= 0.95f) {
                return v;
            }
        }
        return 0.85f;
    }

    private static float computeArmorStripEhp(
            HullSize size,
            float rawArmor,
            float effArmor,
            float minArmorFrac,
            float maxDr,
            float armorIntegrity) {
        float patchFac;
        switch (size != null ? size : HullSize.DESTROYER) {
            case CAPITAL_SHIP: patchFac = 5.8f; break;
            case CRUISER:      patchFac = 4.55f; break;
            case DESTROYER:    patchFac = 3.2f; break;
            case FIGHTER:      patchFac = 1.0f; break;
            case FRIGATE:
            default:           patchFac = 2.4f; break;
        }
        // Spec 01 C2-INV-37: C1-continuous sublinear cap above 2,800 raw armor (exact slope = 1.0 at 2,800,
        // strictly < rawArmor above 2,800, zero Math.pow cliff) + live armorIntegrity-scaled DR quadrature.
        float effPoolArmor = (rawArmor <= 2800f)
                ? rawArmor
                : (2800f + 1600f * ((float) Math.sqrt(1.0f + (rawArmor - 2800f) / 800f) - 1.0f));
        float rawPool = effPoolArmor * patchFac;
        float liveInt = clampVal(armorIntegrity, 0f, 1f);
        float liveEffArmor = effArmor * liveInt;
        float armorFloor = minArmorFrac * effArmor;
        float drStrip = 0.28f * computeStarsectorArmorDrMultiplier(Math.max(armorFloor, 0.85f * liveEffArmor), maxDr)
                + 0.44f * computeStarsectorArmorDrMultiplier(Math.max(armorFloor, 0.50f * liveEffArmor), maxDr)
                + 0.28f * computeStarsectorArmorDrMultiplier(Math.max(armorFloor, 0.15f * liveEffArmor), maxDr);
        return rawPool * drStrip * liveInt;
    }

    private static float computeResidualArmorHullEhp(
            float hullHp,
            float effArmor,
            float minArmorFrac,
            float maxDr,
            float armorIntegrity) {
        float residualArmor = effArmor * (minArmorFrac + 0.12f * armorIntegrity);
        float hullDrMult = Math.min(1.85f, computeStarsectorArmorDrMultiplier(residualArmor, maxDr));
        return hullHp * hullDrMult;
    }

    private static boolean hasDamperDefenseSystem(ShipAPI ship) {
        if (ship == null) return false;
        if (ship.getSystem() != null && ship.getSystem().getId() != null) {
            String sid = ship.getSystem().getId().toLowerCase(Locale.ROOT);
            if (sid.contains("damper")) return true;
        }
        if (ship.getPhaseCloak() != null && ship.getPhaseCloak().getId() != null) {
            String pid = ship.getPhaseCloak().getId().toLowerCase(Locale.ROOT);
            if (pid.contains("damper")) return true;
        }
        return false;
    }

    private static boolean hasFortressShieldSystem(ShipAPI ship) {
        if (ship == null) return false;
        if (ship.getSystem() != null && ship.getSystem().getId() != null) {
            String sid = ship.getSystem().getId().toLowerCase(Locale.ROOT);
            if (sid.contains("fortressshield")) return true;
        }
        return false;
    }

    static float computeShipEffectiveHpInternal(ShipAPI ship, boolean maxOnly) {
        return computeShipEffectiveHpComponents(ship, maxOnly, false)[2];
    }

    /**
     * Returns {@code {structuralEhp, shieldOrPhaseEhp, totalEhp}} grounded in Starsector's real nonlinear armor DR
     * ({@code hit / (hit + effArmor)} capped by {@code maxArmorDamageReduction}, honoring {@code AblativeArmor}),
     * residual stripped-armor hull DR, detachable child armor plates ({@code Onslaught Mk.I}), and active defensive systems.
     */
    private static float[] computeShipEffectiveHpComponents(ShipAPI ship, boolean maxOnly, boolean bowArmorForAnvil) {
        if (ship == null) return new float[]{1000f, 0f, 1000f};
        HullSize size = ship.getHullSize() != null ? ship.getHullSize() : HullSize.DESTROYER;
        boolean isStationElement = ship.isStation() || ship.isStationModule() || ship.getParentStation() != null;
        if (size == HullSize.FRIGATE && (ship.isStationModule() || ship.getParentStation() != null)) {
            size = HullSize.CRUISER;
        }

        // 1. Hull HP
        float defaultMaxHull;
        float defaultArmor;
        float defaultMaxFlux;
        switch (size) {
            case CAPITAL_SHIP:
                defaultMaxHull = 22500f;
                defaultArmor = 1500f;
                defaultMaxFlux = 18000f;
                break;
            case CRUISER:
                defaultMaxHull = 11500f;
                defaultArmor = 1000f;
                defaultMaxFlux = 10500f;
                break;
            case DESTROYER:
                defaultMaxHull = 5500f;
                defaultArmor = 550f;
                defaultMaxFlux = 5000f;
                break;
            case FIGHTER:
                defaultMaxHull = 600f;
                defaultArmor = 120f;
                defaultMaxFlux = 400f;
                break;
            case FRIGATE:
            default:
                defaultMaxHull = 2500f;
                defaultArmor = 300f;
                defaultMaxFlux = 2600f;
                break;
        }

        float maxHull = ship.getMaxHitpoints() > 1f ? ship.getMaxHitpoints() : defaultMaxHull;
        float hullLevel = clampVal(ship.getHullLevel(), 0f, 1f);
        float currHull;
        if (maxOnly) {
            currHull = maxHull;
        } else if (ship.getHitpoints() > 1f && ship.getMaxHitpoints() > 1f) {
            currHull = Math.min(maxHull, ship.getHitpoints());
        } else {
            currHull = maxHull * (hullLevel > 0f ? hullLevel : 1.0f);
        }

        // 2. Nonlinear Starsector Armor EHP + Residual Stripped-Armor Hull DR
        com.fs.starfarer.api.combat.MutableShipStatsAPI mStats = ship.getMutableStats();
        com.fs.starfarer.api.combat.ArmorGridAPI grid = ship.getArmorGrid();
        float rawArmor = (grid != null && grid.getArmorRating() > 0f)
                ? grid.getArmorRating()
                : ((ship.getHullSpec() != null && ship.getHullSpec().getArmorRating() > 0f)
                ? ship.getHullSpec().getArmorRating()
                : defaultArmor);
        float effArmor = resolveEffectiveDrArmor(ship, mStats, rawArmor);
        float minArmorFrac = resolveMinArmorFraction(ship, mStats);
        float maxDr = resolveMaxArmorDamageReduction(mStats);

        float armorIntegrity = 1.0f;
        if (!maxOnly) {
            if (bowArmorForAnvil) {
                armorIntegrity = computeShipArmorIntegrityRatio(ship);
            } else {
                ShipFirepowerRose cachedRose = (ship.getId() != null) ? rosesByShipId.get(ship.getId()) : null;
                if (cachedRose != null && cachedRose.cachedFullArmorIntegrity > 0f
                        && Math.abs(hullLevel - cachedRose.cachedPowerHull) < 0.04f) {
                    armorIntegrity = cachedRose.cachedFullArmorIntegrity;
                } else {
                    armorIntegrity = computeFullGridArmorIntegrityUncached(ship);
                    if (cachedRose != null) {
                        cachedRose.cachedFullArmorIntegrity = armorIntegrity;
                    }
                }
            }
        }
        float hullEhp = computeResidualArmorHullEhp(currHull, effArmor, minArmorFrac, maxDr, armorIntegrity);
        float armorEhp = computeArmorStripEhp(size, rawArmor, effArmor, minArmorFrac, maxDr, armorIntegrity);
        float liveHullDmgMult = 1.0f;
        if (mStats != null) {
            if (mStats.getArmorDamageTakenMult() != null) {
                float adm = mStats.getArmorDamageTakenMult().getModifiedValue();
                if (adm > 0.05f && adm < 5.0f) {
                    armorEhp /= adm;
                }
            }
            if (mStats.getHullDamageTakenMult() != null) {
                float hdm = mStats.getHullDamageTakenMult().getModifiedValue();
                if (hdm > 0.05f && hdm < 5.0f) {
                    hullEhp /= hdm;
                    liveHullDmgMult = hdm;
                }
            }
        }

        // 2b. Detachable Child Armor / Weapon Modules on Mobile Warships (e.g. Onslaught Mk.I twin bow armor plates).
        //     Excluded on orbital stations because syncAndGetStationBastionsForGroup aggregates station modules directly.
        float childModuleStructuralEhp = 0f;
        if (!isStationElement) {
            List<ShipAPI> childMods = ship.getChildModulesCopy();
            if (childMods != null && !childMods.isEmpty()) {
                for (int i = 0, n = childMods.size(); i < n; i++) {
                    ShipAPI cm = childMods.get(i);
                    if (cm == null || (!maxOnly && (!cm.isAlive() || cm.isHulk() || cm.isExpired()))) continue;
                    float cmMaxHull = cm.getMaxHitpoints() > 1f ? cm.getMaxHitpoints() : 6000f;
                    float cmHull = maxOnly
                            ? cmMaxHull
                            : (cm.getHitpoints() > 1f ? Math.min(cmMaxHull, cm.getHitpoints()) : cmMaxHull * clampVal(cm.getHullLevel(), 0f, 1f));
                    com.fs.starfarer.api.combat.ArmorGridAPI cmGrid = cm.getArmorGrid();
                    float cmRawArmor = (cmGrid != null && cmGrid.getArmorRating() > 0f)
                            ? cmGrid.getArmorRating()
                            : ((cm.getHullSpec() != null && cm.getHullSpec().getArmorRating() > 0f)
                            ? cm.getHullSpec().getArmorRating()
                            : 800f);
                    com.fs.starfarer.api.combat.MutableShipStatsAPI cmStats = cm.getMutableStats();
                    float cmEffArmor = resolveEffectiveDrArmor(cm, cmStats, cmRawArmor);
                    float cmMinFrac = resolveMinArmorFraction(cm, cmStats);
                    float cmMaxDr = resolveMaxArmorDamageReduction(cmStats);
                    float cmArmInt = maxOnly ? 1.0f : computeFullGridArmorIntegrityUncached(cm);
                    float cmHullEhp = computeResidualArmorHullEhp(cmHull, cmEffArmor, cmMinFrac, cmMaxDr, cmArmInt);
                    float cmArmorEhp = computeArmorStripEhp(HullSize.DESTROYER, cmRawArmor, cmEffArmor, cmMinFrac, cmMaxDr, cmArmInt);
                    if (cmStats != null) {
                        if (cmStats.getArmorDamageTakenMult() != null) {
                            float cadm = cmStats.getArmorDamageTakenMult().getModifiedValue();
                            if (cadm > 0.05f && cadm < 5.0f) cmArmorEhp /= cadm;
                        }
                        if (cmStats.getHullDamageTakenMult() != null) {
                            float chdm = cmStats.getHullDamageTakenMult().getModifiedValue();
                            if (chdm > 0.05f && chdm < 5.0f) cmHullEhp /= chdm;
                        }
                    }
                    childModuleStructuralEhp += (cmHullEhp + cmArmorEhp) * 0.65f;
                }
            }
        }

        float structuralEhp = hullEhp + armorEhp + childModuleStructuralEhp;
        boolean damperLiveInStats = !maxOnly && liveHullDmgMult < 0.80f;
        if (hasDamperDefenseSystem(ship) && !damperLiveInStats) {
            structuralEhp *= (size == HullSize.CAPITAL_SHIP || size == HullSize.CRUISER) ? 1.20f : 1.28f;
        }

        // 3. Shield Effective HP (Flux Buffer after Weapon Soft-Flux Pressure + Hard-Flux Dissipation / Shield Eff * Arc)
        FluxTrackerAPI ft = ship.getFluxTracker();
        float maxFlux = (ft != null && ft.getMaxFlux() > 1f) ? ft.getMaxFlux() : defaultMaxFlux;
        float fluxLevel = maxOnly ? 0f : clampVal(ship.getFluxLevel(), 0f, 1f);
        float currFlux = maxOnly
                ? 0f
                : ((ft != null && ft.getMaxFlux() > 1f && ft.getCurrFlux() >= 0f)
                ? Math.max(ft.getCurrFlux(), maxFlux * fluxLevel)
                : (maxFlux * fluxLevel));
        boolean ovldOrVent = !maxOnly && ft != null && ft.isOverloadedOrVenting();
        float diss = (mStats != null && mStats.getFluxDissipation() != null && mStats.getFluxDissipation().getModifiedValue() > 1f)
                ? mStats.getFluxDissipation().getModifiedValue()
                : ((ship.getHullSpec() != null && ship.getHullSpec().getFluxDissipation() > 1f)
                ? ship.getHullSpec().getFluxDissipation()
                : (maxFlux * 0.05f));
        float hardDissFrac = (mStats != null && mStats.getHardFluxDissipationFraction() != null)
                ? clampVal(mStats.getHardFluxDissipationFraction().getModifiedValue(), 0f, 0.65f)
                : 0f;

        ShieldAPI sh = ship.getShield();
        float shieldEhp = 0f;
        if (sh != null && sh.getType() != ShieldAPI.ShieldType.NONE && sh.getType() != ShieldAPI.ShieldType.PHASE) {
            if (!ovldOrVent) {
                float fluxPerDam = sh.getFluxPerPointOfDamage() > 0.05f ? sh.getFluxPerPointOfDamage() : 1.0f;
                float arc = sh.getArc() > 0f ? sh.getArc() : 180f;
                float arcFactor = clampVal(0.42f + 0.58f * (arc / 240f), 0.44f, 1.15f);
                float wepFluxSec = resolveCachedWeaponFluxPerSec(ship);
                float netSoftPressure = Math.max(0f, wepFluxSec * 0.62f - diss);
                float effectiveMaxPool = Math.max(maxFlux * 0.35f, maxFlux - netSoftPressure * 5.0f);
                float remFlux = maxOnly
                        ? effectiveMaxPool
                        : Math.max(0f, Math.min(maxFlux - currFlux, effectiveMaxPool * (1.0f - fluxLevel * 0.85f)));
                float hardBleedPool = diss * hardDissFrac * 10.0f * (maxOnly ? 1.0f : (1.0f - fluxLevel * 0.35f));
                shieldEhp = ((remFlux + hardBleedPool) / fluxPerDam) * arcFactor;
                float liveShieldDmgMult = 1.0f;
                if (mStats != null && mStats.getShieldDamageTakenMult() != null) {
                    float sdm = mStats.getShieldDamageTakenMult().getModifiedValue();
                    if (sdm > 0.05f && sdm < 5.0f) {
                        shieldEhp /= sdm;
                        liveShieldDmgMult = sdm;
                    }
                }
                if (hasFortressShieldSystem(ship) && (maxOnly || liveShieldDmgMult >= 0.50f)) {
                    shieldEhp *= 1.18f;
                }
            }
        } else if (ShipCapabilityProfile.hasTruePhaseCloak(ship)) {
            if (!ovldOrVent) {
                float remFlux = Math.max(0f, maxFlux - currFlux);
                boolean hasPhaseAnchor = ship.getVariant() != null && ship.getVariant().hasHullMod("phase_anchor");
                shieldEhp = remFlux * (hasPhaseAnchor ? 1.45f : 1.15f);
            }
        } else if (sh == null
                && (ship.getHullSpec() == null || ship.getHullSpec().getShieldType() == null)
                && size != HullSize.FIGHTER) {
            // Headless SimArena mock ship without explicit ShieldAPI mock: estimate baseline shield capacity from flux
            if (!ovldOrVent) {
                float remFlux = Math.max(0f, maxFlux - currFlux);
                shieldEhp = remFlux * 0.80f;
            }
        }

        float totalEhp = Math.max(100f, structuralEhp + shieldEhp);
        return new float[]{structuralEhp, shieldEhp, totalEhp};
    }

    private static float resolveCachedWeaponFluxPerSec(ShipAPI ship) {
        if (ship == null) return 0f;
        ShipFirepowerRose rose = (ship.getId() != null) ? rosesByShipId.get(ship.getId()) : null;
        if (rose != null && rose.cachedWeaponFluxPerSec >= 0f) {
            return rose.cachedWeaponFluxPerSec;
        }
        // Spec 01 C2-INV-37: Measure peak simultaneous-bearing active-arc weapon flux (never summing opposite broadsides!)
        float fBow = 0f, fStbd = 0f, fStern = 0f, fPort = 0f;
        List<WeaponAPI> weapons = ship.getAllWeapons();
        if (weapons != null) {
            for (int i = 0, n = weapons.size(); i < n; i++) {
                WeaponAPI w = weapons.get(i);
                if (!isUsableCombatWeapon(w) || w.isPermanentlyDisabled()) continue;
                if (w.getType() == WeaponAPI.WeaponType.MISSILE) continue;
                WeaponAPI.DerivedWeaponStatsAPI d = w.getDerivedStats();
                if (d != null && d.getSustainedFluxPerSecond() > 0f) {
                    boolean isPd = classifyWeaponFire(w) == FireClassification.POINT_DEFENSE;
                    float wf = d.getSustainedFluxPerSecond() * (isPd ? 0.30f : 1.0f);
                    float arc = w.getArc();
                    if (arc <= 0f || arc >= 310f) {
                        fBow += wf;
                        fStbd += wf;
                        fStern += wf;
                        fPort += wf;
                    } else {
                        float halfArc = arc * 0.5f + 22f;
                        float af = w.getArcFacing();
                        if (Math.abs(shortestAngleDiffDeg(af, 0f)) <= halfArc) fBow += wf;
                        if (Math.abs(shortestAngleDiffDeg(af, -90f)) <= halfArc) fStbd += wf;
                        if (Math.abs(shortestAngleDiffDeg(af, 180f)) <= halfArc) fStern += wf;
                        if (Math.abs(shortestAngleDiffDeg(af, 90f)) <= halfArc) fPort += wf;
                    }
                }
            }
        }
        float fluxSec = Math.max(Math.max(fBow, fStern), Math.max(fStbd, fPort));
        if (rose != null) {
            rose.cachedWeaponFluxPerSec = fluxSec;
        }
        return fluxSec;
    }

    /**
     * Computes a ship's frontline Anvil Durability (damage-soaking capacity when holding a battle line or
     * covering a friendly division's withdrawal).
     *  - Heavily rewards real structural HP + nonlinear Armor DR + sustainable low-flux-per-dam shields.
     *  - Excludes Phase Cloak flux pool from frontline blocking (phased hulls let enemy shots pass straight through
     *    into ships behind them!).
     *  - Discounts unarmored civilian hulls.
     */
    public static float computeShipAnvilDurability(ShipAPI ship, boolean maxOnly) {
        if (ship == null || (!maxOnly && (!ship.isAlive() || ship.isHulk()))) return 0f;
        HullSize size = ship.getHullSize() != null ? ship.getHullSize() : HullSize.FRIGATE;
        if (size == HullSize.FIGHTER) return 200f;

        float[] comps = computeShipEffectiveHpComponents(ship, maxOnly, true);
        float structuralEhp = comps[0];
        float shieldEhp = comps[1];

        com.fs.starfarer.api.combat.ShipHullSpecAPI spec = ship.getHullSpec();
        boolean isNonCombatCiv = false;
        if (spec != null && spec.getHints() != null) {
            java.util.EnumSet<com.fs.starfarer.api.combat.ShipHullSpecAPI.ShipTypeHints> hints = spec.getHints();
            boolean isCiv = hints.contains(com.fs.starfarer.api.combat.ShipHullSpecAPI.ShipTypeHints.CIVILIAN)
                    || hints.contains(com.fs.starfarer.api.combat.ShipHullSpecAPI.ShipTypeHints.FREIGHTER)
                    || hints.contains(com.fs.starfarer.api.combat.ShipHullSpecAPI.ShipTypeHints.TANKER)
                    || hints.contains(com.fs.starfarer.api.combat.ShipHullSpecAPI.ShipTypeHints.LINER)
                    || hints.contains(com.fs.starfarer.api.combat.ShipHullSpecAPI.ShipTypeHints.TRANSPORT);
            if (isCiv && !ShipCapabilityProfile.isCombatFreighterHull(spec)) {
                isNonCombatCiv = true;
            }
        }

        boolean shieldlessTank = isShieldlessArmorTank(ship);
        float anvil;
        if (ShipCapabilityProfile.hasTruePhaseCloak(ship)) {
            // Phase ships cannot physically screen allies while phased; only structural hull + armor count as anvil mass
            anvil = structuralEhp * 0.55f;
        } else {
            // Weight structural hull/armor above volatile shields so armored bricks hold the battle line
            anvil = structuralEhp * 1.12f + shieldEhp * 0.90f;
            if (shieldlessTank && !isNonCombatCiv) {
                com.fs.starfarer.api.combat.ArmorGridAPI grid = ship.getArmorGrid();
                float defaultArmor = (size == HullSize.CAPITAL_SHIP ? 1400f : (size == HullSize.CRUISER ? 900f : (size == HullSize.DESTROYER ? 550f : 300f)));
                float rawArmor = (grid != null && grid.getArmorRating() > 0f)
                        ? grid.getArmorRating()
                        : ((spec != null && spec.getArmorRating() > 0f) ? spec.getArmorRating() : defaultArmor);
                float effArmor = resolveEffectiveDrArmor(ship, ship.getMutableStats(), rawArmor);
                if (effArmor >= 600f) {
                    // Hard-flux overload immunity + dedicated weapon/system flux pool on heavily armored shieldless warships
                    float ovlImmunityMult = 1.08f + 0.10f * clampVal((effArmor - 600f) / 1000f, 0f, 1.0f);
                    anvil *= ovlImmunityMult;
                }
            }
        }
        if (isNonCombatCiv) {
            anvil *= 0.15f;
        }
        if (!maxOnly && ship.getFluxTracker() != null && ship.getFluxTracker().isOverloadedOrVenting()) {
            // Shieldless armor hulls venting soft weapon flux keep 100% physical armor DR while guns pause
            anvil *= shieldlessTank ? 0.80f : 0.35f;
        }
        return Math.max(100f, anvil);
    }

    // =========================================================================
    // Time, Space & Convergence Evaluators (Telemetry, Net Space Control & Phase-Space Convergence)
    // =========================================================================

    /**
     * Computes a division's weighted speed, unencumbered Time radius, and base Space (Zone of Control) radii.
     *  - Time is a function of how much space a division can cross using its weighted average speed
     *    (FP-weighted mean anchored by the slowest core hull so mixed-speed divisions stay cohesive).
     *  - Space is a division's Zone of Control (Inner Directly Dominated, Mid Dominated Nearby, Outer Potentially Dominated).
     */
    public static void updateDivisionBaseTimeSpace(DivisionState div) {
        updateDivisionBaseTimeSpaceInternal(null, div, -1f);
    }

    public static void updateDivisionBaseTimeSpace(CombatEngineAPI engine, DivisionState div) {
        float evalNow = (engine != null) ? engine.getTotalElapsedTime(false) : -1f;
        updateDivisionBaseTimeSpaceInternal(engine, div, evalNow);
    }

    private static void updateDivisionBaseTimeSpaceInternal(
            CombatEngineAPI engine,
            DivisionState div,
            float explicitEvalNow) {
        if (div == null) return;
        float evalNow = (explicitEvalNow >= 0f) ? explicitEvalNow : resolveBaseTimeSpaceEvalNow(engine, div);
        float emaDt = resolveChannelEmaDt(evalNow, div, lastBaseSpeedEmaTimeByDiv);
        List<ShipAPI> alive = div.getAliveMembers();
        if (alive.isEmpty()) {
            div.weightedTimeSpeed = 0f;
            div.freeTimeRadius = 0f;
            div.engagementLevel = 0f;
            div.timeFreedomFactor = 1f;
            div.effectiveTimeRadius = 0f;
            div.spaceInnerRadius = 0f;
            div.spaceDominatedRadius = 0f;
            div.spacePotentialRadius = 0f;
            div.spaceDominanceWeight = 0f;
            div.convergenceEnvelopeRadius = 0f;
            div.convergenceMinCardinalRadius = 0f;
            div.prevConvergenceEnvelopeRadius = 0f;
            div.prevConvergenceMinCardinalRadius = 0f;
            java.util.Arrays.fill(div.directionalConvergenceRadii, 0f);
            java.util.Arrays.fill(div.prevDirectionalConvergenceRadii, 0f);
            // A wiped-out / all-reserve division is a terminal TSFC state: mark its directional fields
            // initialized so the Warroom renderer never treats it as uninitialized.
            div.directionalTimeInitialized = true;
            div.directionalSpaceInitialized = true;
            div.directionalConvergenceInitialized = true;
            return;
        }

        float weightedSpeedSum = 0f;
        float weightedAgilitySum = 0f;
        float weightedBurstSum = 0f;
        float weightSum = 0f;
        float minCoreSpeed = Float.MAX_VALUE;
        float totalFighterWings = 0f;
        float wingSpeedAccum = 0f;
        float wingRangeAccum = 0f;
        float totalCurrEhp = 0f;
        float totalMaxEhp = 0f;
        float totalCurrAnvil = 0f;
        float totalMaxAnvil = 0f;

        for (ShipAPI s : alive) {
            if (div.detachedStragglerIds.contains(s.getId()) && div.coreMemberCount >= 1) {
                continue;
            }
            if (DivisionState.isShipUnable(s) && div.ableMemberCount >= 1) {
                continue;
            }
            float w = Math.max(1f, computeEffectiveShipCombatPower(s)) * (s == div.flagship ? 1.35f : 1.0f);
            boolean isStationElement = s.isStation() || s.isStationModule() || s.getParentStation() != null;
            boolean flamedOut = !isStationElement
                    && s.getEngineController() != null
                    && s.getEngineController().isFlamedOut();
            float rawMaxSpd = Math.max(25f, ShipCaptainAI.resolveUngovernedMaxSpeed(s));
            if (flamedOut) {
                rawMaxSpd = Math.max(18f, rawMaxSpd * 0.30f);
            }
            float spd = isStationElement
                    ? Math.max(48f, Math.min(115f, Math.max(850f, div.avgEngageRange) * 0.055f))
                    : (flamedOut ? rawMaxSpd : computeEffectiveTimeSpeed(s, rawMaxSpd));
            weightedSpeedSum += spd * w;
            weightedAgilitySum += (isStationElement ? 1.0f : (flamedOut ? 0.18f : resolveShipTurnAgility(s))) * w;
            weightedBurstSum += (isStationElement || flamedOut ? 0f : resolveShipMobilityBurstRatio(s)) * w;
            weightSum += w;
            if (spd < minCoreSpeed) {
                minCoreSpeed = spd;
            }
            totalCurrEhp += computeShipEffectiveHp(s);
            totalMaxEhp += computeShipMaxEffectiveHp(s);
            totalCurrAnvil += computeShipAnvilDurability(s, false);
            totalMaxAnvil += computeShipAnvilDurability(s, true);

            // Include Strike Craft (FighterWingAPI) in Time & Space base metrics scaled by live bay strength
            List<com.fs.starfarer.api.combat.FighterWingAPI> wings = s.getAllWings();
            if (wings != null && !wings.isEmpty()) {
                for (com.fs.starfarer.api.combat.FighterWingAPI wing : wings) {
                    if (wing == null || VoidstrikeCoordinator.isSupportEscortOnlyWing(s, wing)) continue;
                    float wingLive = computeSingleWingLiveFraction(wing, false);
                    if (wingLive <= 0.05f) continue;
                    totalFighterWings += wingLive;
                    float fSpd = 235f;
                    if (wing.getWingMembers() != null && !wing.getWingMembers().isEmpty()) {
                        ShipAPI f0 = wing.getWingMembers().get(0);
                        if (f0 != null && f0.getMaxSpeed() > 25f) {
                            fSpd = f0.getMaxSpeed();
                        }
                    }
                    wingSpeedAccum += fSpd * wingLive;
                    float wr = VoidstrikeCoordinator.resolveEffectiveWingEngagementRange(s, wing);
                    float fScale = CombatPhysicsProfile.getFighterRangeScale(null);
                    wingRangeAccum += clampVal(wr, 1200f, 3400f * Math.max(1.0f, fScale * 0.75f)) * wingLive;
                    // Strike craft project fast sortie Time speed for their carrier division
                    float wingTimeWeight = 5.5f * wingLive;
                    weightedSpeedSum += (fSpd * 0.72f) * wingTimeWeight;
                    weightSum += wingTimeWeight;
                }
            } else if (s.getNumFighterBays() > 0 && !VoidstrikeCoordinator.isCarrierFighterRangeZeroedByHullmod(s)) {
                int bays = s.getNumFighterBays();
                float fScale = CombatPhysicsProfile.getFighterRangeScale(null);
                totalFighterWings += bays;
                wingSpeedAccum += 235f * bays;
                wingRangeAccum += 2200f * Math.max(1.0f, fScale * 0.75f) * bays;
                float wingTimeWeight = 5.0f * bays;
                weightedSpeedSum += (235f * 0.72f) * wingTimeWeight;
                weightSum += wingTimeWeight;
            }
        }
        if (weightSum <= 0f) {
            ShipAPI first = alive.get(0);
            float spd = computeEffectiveTimeSpeed(first, Math.max(25f, ShipCaptainAI.resolveUngovernedMaxSpeed(first)));
            weightedSpeedSum = spd;
            weightedAgilitySum = resolveShipTurnAgility(first);
            weightedBurstSum = resolveShipMobilityBurstRatio(first);
            weightSum = 1f;
            minCoreSpeed = spd;
        }
        boolean isStationBastion = isStationBastionDivision(div);
        float wScaleTime = CombatPhysicsProfile.getWeaponRangeScale(null);
        float mScaleTime = CombatPhysicsProfile.getMapScale(null);
        float fScaleTime = CombatPhysicsProfile.getFighterRangeScale(null);
        if (isStationBastion) {
            // Immobile orbital bastions have strictly Time = 0 (zero hull translation/maneuver radius)
            div.weightedTimeSpeed = 0f;
            div.freeTimeRadius = 0f;
            div.effectiveTimeRadius = 0f;
            div.timeFreedomFactor = 0f;
            div.turnAgilityRatio = 0f;
            div.forwardMobilityBurstRatio = 0f;
        } else {
            float fpWeightedSpeed = weightedSpeedSum / weightSum;
            div.turnAgilityRatio = clampVal(
                    totalFighterWings > 0 ? Math.max(0.62f, weightedAgilitySum / weightSum) : (weightedAgilitySum / weightSum),
                    0.18f,
                    1.0f);
            div.forwardMobilityBurstRatio = clampVal(weightedBurstSum / weightSum, 0f, 0.26f);
            if (minCoreSpeed == Float.MAX_VALUE) minCoreSpeed = fpWeightedSpeed;
            if (totalFighterWings > 0) {
                // Strike craft lift the division's operational Time floor so carrier divisions project Time via their wings
                minCoreSpeed = Math.max(minCoreSpeed, fpWeightedSpeed * 0.78f);
            }

            // Mixed-speed weighting: 68% FP/flagship/wing-weighted mean + 32% slowest core member anchor
            float targetSpeed = 0.68f * fpWeightedSpeed + 0.32f * minCoreSpeed;
            // C2-INV-44: an invalid sample must not poison the guide's EMA until battle end.
            if (!Float.isFinite(targetSpeed)) {
                targetSpeed = Float.isFinite(div.weightedTimeSpeed) && div.weightedTimeSpeed > 1f
                        ? div.weightedTimeSpeed : (Float.isFinite(div.avgMaxSpeed) ? Math.max(18f, div.avgMaxSpeed) : 18f);
            }
            if (!Float.isFinite(div.weightedTimeSpeed) || div.weightedTimeSpeed <= 1f) {
                div.weightedTimeSpeed = targetSpeed;
            } else {
                float speedAlpha = scaleEmaWeightForDt(0.35f, emaDt);
                div.weightedTimeSpeed = div.weightedTimeSpeed * (1.0f - speedAlpha) + targetSpeed * speedAlpha;
            }

            // Unencumbered Time radius over TIME_HORIZON_SECONDS (including strike-craft sortie projection)
            float timeEnvScale = Math.max(1.0f, Math.max(mScaleTime, wScaleTime * 0.80f));
            float wingTimeBonus = totalFighterWings > 0
                    ? Math.min(520f * Math.max(1.0f, fScaleTime * 0.55f), totalFighterWings * 95f * Math.max(1.0f, fScaleTime * 0.45f))
                    : 0f;
            div.freeTimeRadius = clampVal(
                    div.weightedTimeSpeed * TIME_HORIZON_SECONDS + div.spreadRadius * 0.32f + wingTimeBonus,
                    850f,
                    3900f * timeEnvScale);
        }

        // Effective HP (Shield HP + Armor HP + Hull HP) & Combat Readiness for the 'Space' Domain:
        // Glass-cannon hulls (e.g. Hammerheads/Sunders) or divisions with depleted shields/armor/hull project less
        // sustainable Space dominance than heavily armored/shielded line divisions of the same FP cost!
        div.totalEffectiveHp = Math.max(100f, totalCurrEhp);
        div.maxEffectiveHp = Math.max(div.totalEffectiveHp, totalMaxEhp);
        div.effectiveHpRatio = clampVal(div.totalEffectiveHp / Math.max(1f, div.maxEffectiveHp), 0.18f, 1.0f);
        div.anvilDurability = Math.max(100f, totalCurrAnvil);
        div.maxAnvilDurability = Math.max(div.anvilDurability, totalMaxAnvil);

        float liveDivTsf = Math.max(2f, div.getLiveTsfPower());
        float ehpEquivalentStrength = div.totalEffectiveHp / 1600f;
        float ehpDensityRatio = ehpEquivalentStrength / Math.max(4f, liveDivTsf);
        boolean isIndepOrUnassigned = (div.id != null
                && (div.id.startsWith("indep_ship_") || div.id.startsWith("unassigned_")));
        // Force Mass Scale: differentiates an independent single frigate/destroyer from an organized multi-ship or capital division
        float forceMassScale = isIndepOrUnassigned
                ? clampVal(
                        0.72f + 0.28f * (float) Math.sqrt(clampVal(liveDivTsf / 26f, 0.14f, 1.50f)),
                        0.74f,
                        1.08f)
                : clampVal(
                        0.96f + 0.08f * (float) Math.sqrt(clampVal(liveDivTsf / 36f, 0.25f, 2.25f)),
                        1.00f,
                        1.14f);
        float ehpRadiusFactor = clampVal(
                (0.74f + 0.26f * (float) Math.sqrt(clampVal(ehpDensityRatio, 0.35f, 2.5f)))
                        * (0.68f + 0.32f * div.effectiveHpRatio)
                        * forceMassScale,
                0.58f,
                1.28f);

        float readiness = clampVal(
                (1.05f - 0.55f * div.avgFluxLevel) * Math.max(0.38f, div.avgHullLevel) * (0.45f + 0.55f * div.effectiveHpRatio),
                0.24f,
                1.10f);
        float avgWingReach = totalFighterWings > 0 ? (wingRangeAccum / totalFighterWings) : 0f;
        float coreHullEngageRange = Math.max(550f, div.avgEngageRange);
        float effRange = Math.max(coreHullEngageRange, avgWingReach * 0.68f);

        // Space Zone 1 (Directly Dominated Up Close — solid hull physical occupancy & direct gunline)
        // vs. Zone 2 (Dominated Nearby) & Zone 3 (Potentially Dominated):
        // Per Task F: Warships can physically fly/move right through strike craft squadrons (fighters have no
        // ship-to-ship hull collision blocking). Therefore, strike craft do NOT inflate Zone 1 (spaceInnerRadius),
        // which is strictly anchored by the division's solid warship hulls and direct hull weapon reach!
        // Strike craft instead project permeable sortie Space into Zone 2 (spaceDominatedRadius) and Zone 3 (spacePotentialRadius).
        float wScale = CombatPhysicsProfile.getWeaponRangeScale(null);
        float fScale = CombatPhysicsProfile.getFighterRangeScale(null);
        float wingInnerBonus = 0f;
        float wingDomBonus = Math.min(340f * Math.max(1.0f, fScale * 0.60f), totalFighterWings * 60f * readiness);
        float minInnerFloor = isStationBastion
                ? Math.max(460f, div.spreadRadius * 0.90f)
                : ((isIndepOrUnassigned && liveDivTsf < 20f) ? 240f : 380f);
        float stationSpreadTerm = isStationBastion ? (div.spreadRadius * 0.88f) : (div.spreadRadius * 0.55f);
        div.spaceInnerRadius = clampVal(
                (stationSpreadTerm + Math.min(900f * wScale, coreHullEngageRange * 0.50f)) * ehpRadiusFactor + wingInnerBonus,
                minInnerFloor,
                1720f * wScale);
        float domSpreadTerm = isStationBastion ? (div.spreadRadius * 0.92f) : (div.spreadRadius * 0.72f);
        div.spaceDominatedRadius = clampVal(
                (domSpreadTerm + effRange * (0.84f + 0.22f * readiness)) * ehpRadiusFactor + wingDomBonus,
                div.spaceInnerRadius + 220f,
                2880f * Math.max(wScale, fScale * 0.70f));
        float effectiveSpaceMass = 0.38f * liveDivTsf + 0.62f * ehpEquivalentStrength;
        float unableDiscount = div.isUnableDivision
                ? 0.22f
                : Math.max(0.25f, 1.0f - 0.72f * div.retreatingFraction);
        // Strike craft exert permeable harassment/sortie Space weight rather than solid hull-blocking mass
        div.spaceDominanceWeight = Math.max(2f, (effectiveSpaceMass + totalFighterWings * 2.2f) * readiness * unableDiscount);
        if (div.isUnableDivision || div.retreatingFraction > 0.25f) {
            float spaceShrink = Math.max(0.42f, 1.0f - 0.55f * div.retreatingFraction);
            div.spaceInnerRadius *= spaceShrink;
            div.spaceDominatedRadius *= spaceShrink;
        }

        // Default effectiveTimeRadius & spacePotentialRadius before cross-group engagement reduction
        if (isStationBastion) {
            div.timeFreedomFactor = 0f;
            div.effectiveTimeRadius = 0f;
            float wingSortiePot = totalFighterWings > 0
                    ? Math.min(680f * Math.max(1.0f, fScale * 0.65f), Math.max(220f, avgWingReach * 0.28f))
                    : 0f;
            div.spacePotentialRadius = div.spaceDominatedRadius + wingSortiePot;
            java.util.Arrays.fill(div.directionalTimeRadii, 0f);
            div.directionalTimeInitialized = true;
        } else {
            if (!Float.isFinite(div.effectiveTimeRadius) || div.effectiveTimeRadius <= 1f) {
                div.timeFreedomFactor = 1.0f - clampVal(Float.isFinite(div.engagementLevel) ? div.engagementLevel : 0f, 0f, 0.82f);
                div.effectiveTimeRadius = div.freeTimeRadius * div.timeFreedomFactor;
            }
            float fpScale = clampVal((float) Math.sqrt(liveDivTsf / 38f), 0.55f, 1.35f) * unableDiscount;
            float potEnvScale = Math.max(1.0f, Math.max(wScale, Math.max(mScaleTime, fScale * 0.70f)));
            div.spacePotentialRadius = clampVal(
                    div.spaceDominatedRadius + div.effectiveTimeRadius * 0.42f * fpScale,
                    div.spaceDominatedRadius + 180f * Math.max(1.0f, wScale * 0.65f),
                    Math.max(div.spaceDominatedRadius + 320f, 4100f * potEnvScale));
        }
        if (!div.directionalSpaceInitialized) {
            for (int s = 0; s < DivisionState.TIME_DIRECTIONS; s++) {
                div.directionalSpaceInnerRadii[s] = div.spaceInnerRadius;
                div.directionalSpaceDominatedRadii[s] = div.spaceDominatedRadius;
                div.directionalSpacePotentialRadii[s] = div.spacePotentialRadius;
                div.directionalFirepowerRadii[s] = coreHullEngageRange;
            }
        }
        if (!div.directionalConvergenceInitialized) {
            float baseFpR = Math.max(420f, div.avgEngageRange);
            float safeT = Math.max(180f, div.effectiveTimeRadius);
            float safeS = Math.max(240f, div.spaceDominatedRadius);
            float baseConvR = isStationBastion
                    ? (float) (Math.pow(safeS, 0.58) * Math.pow(baseFpR, 0.42))
                    : (float) (Math.pow(safeT, 0.36) * Math.pow(safeS, 0.38) * Math.pow(baseFpR, 0.26));
            div.convergenceEnvelopeRadius = baseConvR;
            div.convergenceMinCardinalRadius = baseConvR;
            java.util.Arrays.fill(div.directionalConvergenceRadii, baseConvR);
        }
    }

    /**
     * Synchronizes and returns synthetic Station Bastion {@link DivisionState}s for any live root orbital stations
     * belonging to {@code group} so stations project Time, Space, and Convergence without being issued mobile
     * maneuver orders or cluttering the map with mobile division callsigns.
     */
    private static CombatEngineAPI lastStationBastionSyncEngine = null;
    private static int lastStationBastionShipsSize = -1;
    private static float lastStationBastionSyncTime = -1000f;
    private static final Map<BattleGroupState, List<DivisionState>> cachedStationBastionsByGroup = new HashMap<>();

    private static CombatEngineAPI lastIndependentUnitSyncEngine = null;
    private static int lastIndependentUnitShipsSize = -1;
    private static float lastIndependentUnitSyncTime = -1000f;
    private static final Map<BattleGroupState, List<DivisionState>> cachedIndependentUnitsByGroup = new HashMap<>();
    private static final Map<BattleGroupState, List<DivisionState>> cachedTsfcUnitsByGroup = new HashMap<>();
    private static final Set<String> scratchCoreAssignedShipIds = new HashSet<>(256);

    public static List<DivisionState> syncAndGetStationBastionsForGroup(
            CombatEngineAPI engine,
            BattleGroupState group) {
        if (engine == null || group == null) return Collections.emptyList();
        List<ShipAPI> ships = engine.getShips();
        if (ships == null || ships.isEmpty()) return Collections.emptyList();

        float now = engine.getTotalElapsedTime(false);
        int shipsSize = ships.size();
        if (engine == lastStationBastionSyncEngine
                && shipsSize == lastStationBastionShipsSize
                && Math.abs(now - lastStationBastionSyncTime) < TSFC_EVAL_INTERVAL * 0.85f) {
            List<DivisionState> cached = cachedStationBastionsByGroup.get(group);
            if (cached != null) {
                return cached;
            }
        } else {
            lastStationBastionSyncEngine = engine;
            lastStationBastionShipsSize = shipsSize;
            lastStationBastionSyncTime = now;
            cachedStationBastionsByGroup.clear();
        }

        List<DivisionState> bastions = new ArrayList<>();
        for (int i = 0; i < ships.size(); i++) {
            ShipAPI st = ships.get(i);
            if (!isRootCombatStation(st)) continue;
            if (st.getOwner() != group.side) continue;
            if (group.side == 0 && st.isAlly() != group.isAlliedAi) continue;

            String key = st.getId();
            DivisionState bastion = stationBastionsByShipId.get(key);
            if (bastion == null) {
                CommanderProfile cmdr = new CommanderProfile(st.getCaptain(), st.getName() != null ? st.getName() : "Orbital Station");
                bastion = new DivisionState(
                        "station_bastion_" + key,
                        group.side,
                        90 + bastions.size(),
                        DivisionArchetype.BATTLESHIP_DIVISION,
                        st.getName() != null ? st.getName() : "Orbital Station",
                        cmdr);
                bastion.doctrinalFormation = PermanentDivisionManager.DivisionFormation.CIRCLE;
                bastion.activeFormation = PermanentDivisionManager.DivisionFormation.CIRCLE;
                stationBastionsByShipId.put(key, bastion);
            }
            bastion.isAlliedDivision = group.isAlliedAi || st.isAlly();
            bastion.useConvergence = group.useConvergence || DivisionOtcCommandManager.isAlphaCoreControlledShip(st);
            bastion.flagship = st;
            bastion.members.clear();
            bastion.members.add(st);

            List<ShipAPI> childMods = st.getChildModulesCopy();
            if (childMods != null) {
                for (int mIdx = 0; mIdx < childMods.size(); mIdx++) {
                    ShipAPI mod = childMods.get(mIdx);
                    if (mod != null && mod.isAlive() && !mod.isHulk() && !mod.isExpired() && !bastion.members.contains(mod)) {
                        bastion.members.add(mod);
                    }
                }
            }
            for (int mIdx = 0; mIdx < ships.size(); mIdx++) {
                ShipAPI mod = ships.get(mIdx);
                if (mod != null && mod != st && mod.isAlive() && !mod.isHulk() && !mod.isExpired()
                        && mod.getParentStation() == st && !bastion.members.contains(mod)) {
                    bastion.members.add(mod);
                }
            }

            Vector2f stLoc = st.getLocation() != null ? st.getLocation() : new Vector2f(0f, 0f);
            bastion.centroid.set(stLoc);
            bastion.stationPoint.set(stLoc);
            bastion.velocity.set(0f, 0f);
            double hRad = Math.toRadians(st.getFacing());
            bastion.formationHeadingX = (float) Math.cos(hRad);
            bastion.formationHeadingY = (float) Math.sin(hRad);
            bastion.formationHeadingInitialized = true;

            float maxSpread = Math.max(220f, st.getCollisionRadius());
            float totalFp = 0f;
            float rangeWeightedSum = 0f;
            float rangeWeightSum = 0f;
            float fluxSum = 0f;
            float hullSum = 0f;
            float combatModFluxSum = 0f;
            float combatModHullSum = 0f;
            int combatModCount = 0;
            float totalEhp = 0f;
            int count = 0;
            for (int mIdx = 0; mIdx < bastion.members.size(); mIdx++) {
                ShipAPI m = bastion.members.get(mIdx);
                if (m == null || !m.isAlive() || m.isHulk()) continue;
                count++;
                if (m.getLocation() != null) {
                    float d = distance(stLoc, m.getLocation()) + Math.max(40f, m.getCollisionRadius() * 0.65f);
                    if (d > maxSpread) maxSpread = d;
                }
                boolean armedOrCarrierMod = hasAnyUsableCombatWeapon(m) || m.getNumFighterBays() > 0;
                totalEhp += computeShipEffectiveHp(m);
                if (armedOrCarrierMod || (m == st && bastion.members.size() == 1)) {
                    totalFp += computeEffectiveShipCombatPower(m);
                }
                fluxSum += m.getFluxLevel();
                hullSum += m.getHullLevel();
                if (armedOrCarrierMod && (!m.isStation() || bastion.members.size() == 1)) {
                    combatModFluxSum += m.getFluxLevel();
                    combatModHullSum += m.getHullLevel();
                    combatModCount++;
                }

                List<WeaponAPI> weapons = m.getAllWeapons();
                if (weapons != null) {
                    for (int wIdx = 0; wIdx < weapons.size(); wIdx++) {
                        WeaponAPI w = weapons.get(wIdx);
                        if (!isUsableCombatWeapon(w)) continue;
                        float wr = w.getRange();
                        if (wr <= 150f) continue;
                        float ww = weaponSizeWeight(w.getSize());
                        rangeWeightedSum += wr * ww;
                        rangeWeightSum += ww;
                    }
                }
            }
            bastion.spreadRadius = clampVal(maxSpread, 240f, 850f);
            bastion.tsfCombatPower = Math.max(36f, totalFp);
            bastion.totalEffectiveHp = Math.max(8000f, totalEhp);
            bastion.effectiveHpRatio = (combatModCount > 0)
                    ? (combatModHullSum / combatModCount)
                    : ((count > 0) ? (hullSum / count) : 1f);
            float wScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
            bastion.avgEngageRange = (rangeWeightSum > 0f)
                    ? clampVal(rangeWeightedSum / rangeWeightSum, 650f, 2400f * wScale)
                    : 1150f * wScale;
            bastion.avgFluxLevel = (combatModCount > 0)
                    ? (combatModFluxSum / combatModCount)
                    : ((count > 0) ? (fluxSum / count) : 0f);
            bastion.avgHullLevel = (combatModCount > 0)
                    ? (combatModHullSum / combatModCount)
                    : ((count > 0) ? (hullSum / count) : 1f);
            bastion.coreMemberCount = Math.max(1, combatModCount > 0 ? combatModCount : count);
            bastion.ableMemberCount = Math.max(1, combatModCount > 0 ? combatModCount : count);
            bastion.isUnableDivision = false;
            bastion.retreatingFraction = 0f;

            float bastionShieldArc = computeDivisionAvgShieldArc(bastion);
            PointFirepowerEval eval = evaluatePoint(engine, group.side, stLoc, bastionShieldArc);
            bastion.incomingShortDotThreat = eval.incomingShortDot;
            bastion.crossfireCordonIndex = eval.cordonIndex;

            updateDivisionFirepowerTelemetry(engine, bastion);
            updateDivisionBaseTimeSpace(engine, bastion);
            bastions.add(bastion);
        }
        cachedStationBastionsByGroup.put(group, bastions);
        return bastions;
    }

    public static List<DivisionState> getDivisionsAndStationBastionsForRendering(
            CombatEngineAPI engine,
            BattleGroupState group) {
        if (group == null) return Collections.emptyList();
        List<DivisionState> bastions = syncAndGetStationBastionsForGroup(engine, group);
        if (bastions.isEmpty()) {
            return group.divisions;
        }
        if (group.divisions.isEmpty()) {
            return bastions;
        }
        List<DivisionState> combined = new ArrayList<>(group.divisions.size() + bastions.size());
        combined.addAll(group.divisions);
        combined.addAll(bastions);
        return combined;
    }

    /**
     * Synchronizes and returns persistent synthetic {@link DivisionState} wrappers ({@code "indep_ship_*"}) for:
     *  1. All live independent/unassigned warships belonging to {@code group} (not assigned to any division in
     *     {@code group.divisions}).
     *  2. Any detached straggler warship ({@code div.detachedStragglerIds}) separated by > 450 su from its division's
     *     core centroid.
     * This ensures independent ships and isolated stragglers project accurate Time, Space, and Convergence envelopes
     * and participate in mutual Space/Time interactions without drawing division water-droplet polygons.
     */
    public static List<DivisionState> syncAndGetIndependentShipUnitsForGroup(
            CombatEngineAPI engine,
            BattleGroupState group) {
        if (engine == null || group == null || group.isPassiveOpposingView) {
            return Collections.emptyList();
        }
        List<ShipAPI> ships = engine.getShips();
        if (ships == null || ships.isEmpty()) {
            return Collections.emptyList();
        }

        float now = engine.getTotalElapsedTime(false);
        int shipsSize = ships.size();
        if (engine == lastIndependentUnitSyncEngine
                && shipsSize == lastIndependentUnitShipsSize
                && Math.abs(now - lastIndependentUnitSyncTime) < TSFC_EVAL_INTERVAL * 0.85f) {
            List<DivisionState> cached = cachedIndependentUnitsByGroup.get(group);
            if (cached != null) {
                return cached;
            }
        } else {
            lastIndependentUnitSyncEngine = engine;
            lastIndependentUnitShipsSize = shipsSize;
            lastIndependentUnitSyncTime = now;
            cachedIndependentUnitsByGroup.clear();
            cachedTsfcUnitsByGroup.clear();
        }

        scratchCoreAssignedShipIds.clear();
        populateCoreAssignedShipIdsForGroup(group, scratchCoreAssignedShipIds);
        if (group.side == 0) {
            BattleGroupState sibling = group.isAlliedAi ? activePlayerGroupRef : activeAlliedGroupRef;
            if (sibling != null && sibling != group) {
                populateCoreAssignedShipIdsForGroup(sibling, scratchCoreAssignedShipIds);
            }
        }

        List<DivisionState> indepList = new ArrayList<>();
        for (int i = 0; i < shipsSize; i++) {
            ShipAPI s = ships.get(i);
            if (s == null || !s.isAlive() || s.isHulk() || s.isExpired()) continue;
            if (s.isFighter() || s.isShuttlePod() || s.isDrone()) continue;
            if (s.isStation() || s.isStationModule() || s.getParentStation() != null) continue;
            if (s.getOwner() != group.side) continue;
            if (group.side == 0 && s.isAlly() != group.isAlliedAi) continue;
            String shipId = s.getId();
            if (shipId == null || scratchCoreAssignedShipIds.contains(shipId)) continue;

            DivisionState unit = independentShipUnitsByShipId.get(shipId);
            if (unit == null) {
                String label = s.getName() != null ? s.getName() : "Independent Ship";
                CommanderProfile cmdr = new CommanderProfile(s.getCaptain(), label);
                unit = new DivisionState(
                        "indep_ship_" + shipId,
                        group.side,
                        200 + indepList.size(),
                        DivisionArchetype.FORCE_DIVISION,
                        label,
                        cmdr);
                unit.doctrinalFormation = PermanentDivisionManager.DivisionFormation.LINE_ABREAST;
                unit.activeFormation = PermanentDivisionManager.DivisionFormation.LINE_ABREAST;
                independentShipUnitsByShipId.put(shipId, unit);
            }
            unit.isAlliedDivision = group.isAlliedAi || s.isAlly();
            unit.useConvergence = group.useConvergence || DivisionOtcCommandManager.isAlphaCoreControlledShip(s);
            unit.flagship = s;
            unit.members.clear();
            unit.members.add(s);

            Vector2f sLoc = s.getLocation() != null ? s.getLocation() : new Vector2f(0f, 0f);
            unit.centroid.set(sLoc);
            unit.stationPoint.set(sLoc);
            if (s.getVelocity() != null) {
                unit.velocity.set(s.getVelocity());
            } else {
                unit.velocity.set(0f, 0f);
            }
            double hRad = Math.toRadians(s.getFacing());
            unit.formationHeadingX = (float) Math.cos(hRad);
            unit.formationHeadingY = (float) Math.sin(hRad);
            unit.formationHeadingInitialized = true;

            float physColRad = CombatPhysicsProfile.resolvePhysicalHullRadius(s);
            float wScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
            unit.spreadRadius = Math.max(35f, physColRad * 0.45f);
            unit.tsfCombatPower = Math.max(4f, computeEffectiveShipCombatPower(s));
            unit.totalEffectiveHp = Math.max(200f, computeShipEffectiveHp(s));
            unit.maxEffectiveHp = Math.max(unit.totalEffectiveHp, computeShipMaxEffectiveHp(s));
            unit.effectiveHpRatio = clampVal(unit.totalEffectiveHp / Math.max(1f, unit.maxEffectiveHp), 0.18f, 1.0f);

            ShipFirepowerRose rose = rosesByShipId.get(shipId);
            if (rose != null && rose.maxGeneralRange > 150f) {
                unit.avgEngageRange = clampVal(rose.maxGeneralRange * 0.85f, 450f, 2200f * wScale);
            } else if (unit.avgEngageRange <= 100f) {
                float rangeWeightedSum = 0f;
                float rangeWeightSum = 0f;
                List<WeaponAPI> weapons = s.getAllWeapons();
                if (weapons != null) {
                    for (int wIdx = 0, wLen = weapons.size(); wIdx < wLen; wIdx++) {
                        WeaponAPI w = weapons.get(wIdx);
                        if (!isUsableCombatWeapon(w)) continue;
                        float wr = w.getRange();
                        if (wr <= 150f) continue;
                        float ww = weaponSizeWeight(w.getSize());
                        rangeWeightedSum += wr * ww;
                        rangeWeightSum += ww;
                    }
                }
                unit.avgEngageRange = (rangeWeightSum > 0f)
                        ? clampVal(rangeWeightedSum / rangeWeightSum, 450f, 2200f * wScale)
                        : 750f * wScale;
            }

            unit.avgFluxLevel = (s.getFluxTracker() != null)
                    ? s.getFluxTracker().getFluxLevel()
                    : s.getFluxLevel();
            unit.avgHullLevel = s.getHullLevel();
            boolean unable = DivisionState.isShipUnable(s);
            unit.coreMemberCount = 1;
            unit.ableMemberCount = unable ? 0 : 1;
            unit.isUnableDivision = unable;
            unit.retreatingFraction = s.isRetreating() ? 1.0f : 0.0f;

            PointFirepowerEval eval = evaluatePoint(engine, group.side, sLoc, computeShipShieldArcForEval(s));
            unit.incomingShortDotThreat = eval.incomingShortDot;
            unit.crossfireCordonIndex = eval.cordonIndex;

            if (unit.freeTimeRadius <= 1f || !unit.tsfcKeyframesInitialized) {
                updateDivisionBaseTimeSpace(engine, unit);
            }
            indepList.add(unit);
        }
        cachedIndependentUnitsByGroup.put(group, indepList);
        return indepList;
    }

    private static void populateCoreAssignedShipIdsForGroup(BattleGroupState group, Set<String> outIds) {
        if (group == null || group.divisions == null) return;
        for (int i = 0, n = group.divisions.size(); i < n; i++) {
            DivisionState d = group.divisions.get(i);
            if (d == null || d.members == null) continue;
            for (int mIdx = 0, mLen = d.members.size(); mIdx < mLen; mIdx++) {
                ShipAPI m = d.members.get(mIdx);
                if (m == null || m.getId() == null) continue;
                String mId = m.getId();
                if (d.detachedStragglerIds.contains(mId)
                        && d.coreMemberCount >= 1
                        && m.getLocation() != null
                        && distance(m.getLocation(), d.centroid) > 450f) {
                    // Detached straggler > 450 su from its division centroid projects its own T/S/C envelope
                    continue;
                }
                outIds.add(mId);
            }
        }
    }

    /**
     * Returns all units that project Time, Space, and Convergence for {@code group}:
     *  1. Organized divisions ({@code group.divisions})
     *  2. Orbital station bastions ({@code "station_bastion_*"})
     *  3. Independent/unassigned ships and isolated detached stragglers ({@code "indep_ship_*"})
     */
    public static List<DivisionState> getUnitsForTsfcRenderingAndEvaluation(
            CombatEngineAPI engine,
            BattleGroupState group) {
        if (group == null) return Collections.emptyList();
        List<DivisionState> bastions = syncAndGetStationBastionsForGroup(engine, group);
        List<DivisionState> indep = syncAndGetIndependentShipUnitsForGroup(engine, group);
        if (bastions.isEmpty() && indep.isEmpty()) {
            return group.divisions;
        }
        List<DivisionState> cached = cachedTsfcUnitsByGroup.get(group);
        int expectedSize = group.divisions.size() + bastions.size() + indep.size();
        if (cached != null && cached.size() == expectedSize) {
            return cached;
        }
        List<DivisionState> combined = new ArrayList<>(expectedSize);
        combined.addAll(group.divisions);
        combined.addAll(bastions);
        combined.addAll(indep);
        cachedTsfcUnitsByGroup.put(group, combined);
        return combined;
    }

    /**
     * Strictly read-only unit list for 60 Hz Warroom rendering (Spec 03 PERF-INV-02):
     * returns the last periodic / 10 Hz cached union of {@code group.divisions}, station bastions,
     * and independent ship units without syncing or mutating any tactical state or cache.
     */
    public static List<DivisionState> getCachedUnitsForTsfcRendering(BattleGroupState group) {
        if (group == null) return Collections.emptyList();
        List<DivisionState> bastions = cachedStationBastionsByGroup.get(group);
        List<DivisionState> indep = cachedIndependentUnitsByGroup.get(group);
        boolean hasB = bastions != null && !bastions.isEmpty();
        boolean hasI = indep != null && !indep.isEmpty();
        if (!hasB && !hasI) {
            return group.divisions;
        }
        int expectedSize = group.divisions.size() + (hasB ? bastions.size() : 0) + (hasI ? indep.size() : 0);
        List<DivisionState> cached = cachedTsfcUnitsByGroup.get(group);
        if (cached != null && cached.size() == expectedSize) {
            return cached;
        }
        List<DivisionState> combined = new ArrayList<>(expectedSize);
        combined.addAll(group.divisions);
        if (hasB) combined.addAll(bastions);
        if (hasI) combined.addAll(indep);
        return combined;
    }

    private static List<DivisionState> collectPeerDivisionsAndStations(
            CombatEngineAPI engine,
            BattleGroupState group,
            boolean includeSiblingSide0Groups) {
        if (group == null) return Collections.emptyList();
        List<DivisionState> out = new ArrayList<>(getUnitsForTsfcRenderingAndEvaluation(engine, group));
        if (includeSiblingSide0Groups && group.side == 0) {
            BattleGroupState sibling = group.isAlliedAi ? activePlayerGroupRef : activeAlliedGroupRef;
            if (sibling != null && sibling != group) {
                List<DivisionState> sibUnits = getUnitsForTsfcRenderingAndEvaluation(engine, sibling);
                for (int i = 0; i < sibUnits.size(); i++) {
                    DivisionState d = sibUnits.get(i);
                    if (d != null && !out.contains(d)) out.add(d);
                }
            }
        }
        return out;
    }

    /**
     * Evaluates cross-division Time & Space interactions and Convergence across myGroup and enemyGroup:
     *  1. Computes Engagement Level (reduction of Time freedom caused by Enemy Space & Enemy Firepower overlapping
     *     a division's Time circle), updating effectiveTimeRadius = freeTimeRadius * (1 - engagementLevel).
     *  2. Updates Space Potential Radius as a function of effective Time and Firepower, and identifies Strongpoints
     *     (mutually supporting Space bastions) and Weak Points (exposed seams in the line).
     *  3. Updates Convergence states (Alpha Core flagship / non-human fleets) and computes phase-locked
     *     Convergence focal coordinates.
     */
    public static void updateCrossGroupTimeSpaceConvergence(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup) {
        if (myGroup == null) return;
        float evalNow = (engine != null)
                ? engine.getTotalElapsedTime(false)
                : (lastTimeSpaceConvUpdateTime >= 0f ? lastTimeSpaceConvUpdateTime + TSFC_EVAL_INTERVAL : 0f);
        updateCrossGroupTimeSpaceConvergence(engine, myGroup, enemyGroup, evalNow);
    }

    static void updateCrossGroupTimeSpaceConvergence(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup,
            float evalNow) {

        if (myGroup == null) return;
        if (engine != null) {
            lastTimeSpaceConvEngine = engine;
            lastTimeSpaceConvUpdateTime = evalNow;
        }
        DivisionOtcCommandManager.updateConvergenceCommandStates(engine, myGroup);
        if (enemyGroup != null) {
            DivisionOtcCommandManager.updateConvergenceCommandStates(engine, enemyGroup);
        }

        List<DivisionState> myEffectiveDivs = getUnitsForTsfcRenderingAndEvaluation(engine, myGroup);
        List<DivisionState> myPeersWithAllies = collectPeerDivisionsAndStations(engine, myGroup, true);
        List<DivisionState> enemyEffectiveDivs = (enemyGroup != null)
                ? collectPeerDivisionsAndStations(engine, enemyGroup, myGroup.side == 1)
                : Collections.<DivisionState>emptyList();

        int activeDivsTotal = 0;
        for (int i = 0, n = myEffectiveDivs.size(); i < n; i++) {
            DivisionState d = myEffectiveDivs.get(i);
            if (d.isCombatEffective()) {
                if (d.id == null || (!d.id.startsWith("unassigned_") && !d.id.startsWith("indep_ship_"))) {
                    activeDivsTotal++;
                }
                if ((!isStationBastionDivision(d) && d.freeTimeRadius <= 1f) || d.spaceDominatedRadius <= 1f) {
                    updateDivisionBaseTimeSpaceInternal(engine, d, evalNow);
                }
            }
        }
        for (int i = 0, n = enemyEffectiveDivs.size(); i < n; i++) {
            DivisionState e = enemyEffectiveDivs.get(i);
            if (e.isCombatEffective()) {
                if (e.id == null || (!e.id.startsWith("unassigned_") && !e.id.startsWith("indep_ship_"))) {
                    activeDivsTotal++;
                }
                if ((!isStationBastionDivision(e) && e.freeTimeRadius <= 1f) || e.spaceDominatedRadius <= 1f) {
                    updateDivisionBaseTimeSpaceInternal(engine, e, evalNow);
                }
            }
        }
        // Only use fallback activeDivsTotal when active battle group references are not registered (e.g. unit test);
        // in live combat, updateDivisionTsfcWatermarks computes a deterministic, call-order-independent count across
        // playerGroup, alliedAiGroup, and enemyGroup so empty alliedAiGroup calls never drop playerGroup from the count!
        if (activePlayerGroupRef != null || activeAlliedGroupRef != null || activeEnemyGroupRef != null) {
            updateDivisionTsfcWatermarks(engine, activePlayerGroupRef, activeAlliedGroupRef, activeEnemyGroupRef);
        } else {
            battleActiveDivisionCount = Math.max(1, activeDivsTotal);
        }

        for (int divIdx = 0, divLen = myEffectiveDivs.size(); divIdx < divLen; divIdx++) {
            DivisionState div = myEffectiveDivs.get(divIdx);
            if (!div.isCombatEffective()) continue;

            boolean advancingDivKeyframe = captureOrBinDivisionKeyframeBeforeUpdate(div, evalNow);
            float emaDt = resolveChannelEmaDt(evalNow, div, lastCrossGroupEmaTimeByDiv);

            // 1. Friendly Space mutual support from sibling divisions & friendly stations (excluding retreating/unable divisions)
            float friendlySupport = 0f;
            for (DivisionState peer : myPeersWithAllies) {
                if (peer == null || peer == div || !peer.isAbleCombatEffective()) continue;
                float d = distance(div.centroid, peer.centroid);
                float bearingToDiv = (float) Math.toDegrees(Math.atan2(div.centroid.y - peer.centroid.y, div.centroid.x - peer.centroid.x));
                float peerDomR = getDirectionalSpaceDominatedRadius(peer, bearingToDiv);
                float maxSupportDist = peerDomR + div.spaceInnerRadius;
                if (d < maxSupportDist) {
                    float ov = clampVal(1.0f - (d / Math.max(300f, maxSupportDist)), 0f, 1f);
                    friendlySupport += ov * peer.spaceDominanceWeight;
                }
            }
            div.friendlySpaceSupport = friendlySupport;

            // 2. Enemy Space overlap with this division's Time circle & footprint
            float enemySpaceOverlap = 0f;
            if (!enemyEffectiveDivs.isEmpty()) {
                for (DivisionState eDiv : enemyEffectiveDivs) {
                    if (eDiv == null || !eDiv.isCombatEffective()) continue;
                    if (!OtcAI.isDivisionVisibleToSide(engine, div.side, eDiv)) continue;
                    Vector2f ePos = OtcAI.getVisibleCentroidForSide(engine, div.side, eDiv);
                    float d = distance(div.centroid, ePos);
                    // Symmetric base radii so whichever side evaluates first sees the same enemy space overlap as the other.
                    float eDomR = Math.max(650f, eDiv.spaceDominatedRadius);
                    float eInR = Math.max(380f, eDiv.spaceInnerRadius);
                    float sumTimeAndEnemySpace = div.freeTimeRadius * 0.72f + eDomR;
                    if (d < sumTimeAndEnemySpace) {
                        float ov = clampVal(
                                1.0f - (d - eInR * 0.6f)
                                        / Math.max(350f, sumTimeAndEnemySpace - eInR * 0.6f),
                                0f,
                                1f);
                        enemySpaceOverlap += ov * eDiv.spaceDominanceWeight;
                    }
                }
            }
            div.hostileSpacePressure = enemySpaceOverlap;
            div.netSpaceControl = (friendlySupport + div.spaceDominanceWeight * 0.65f) - enemySpaceOverlap;

            // 2b. Map-Edge Proximity Pinch (Item D):
            //     A division close to a map edge or corner has fewer maneuver directions available; if enemy pressure
            //     is also present, the map boundary pinches its overall Time freedom.
            div.edgeProximityPinch = computeEdgeProximityPinch(engine, div.centroid, div.freeTimeRadius);

            // 3. Engagement Level = function of Enemy Space overlap + Enemy Firepower overlap + close flux load + map-edge pinch
            float divLiveTsf = Math.max(2f, div.getLiveTsfPower());
            float refStrength = Math.max(16f, divLiveTsf * 1.25f);
            float spaceEngagement = clampVal(enemySpaceOverlap / refStrength, 0f, 0.62f);
            float ehpDrainDenom = Math.max(160f, Math.max(divLiveTsf * 15f, div.totalEffectiveHp * 0.0085f));
            // C2-INV-45: a bad channel must not erase valid pressure or poison all future ticks.
            float intake = div.incomingShortDotThreat / ehpDrainDenom;
            float cordon = div.crossfireCordonIndex;
            if (!Float.isFinite(intake) || !Float.isFinite(cordon)) {
                DivisionCombatLog.logContactRecovery(engine, div, div, !Float.isFinite(intake)
                        ? "invalid incoming pressure for" : "invalid crossfire for");
                if (!Float.isFinite(intake)) intake = 0f;
                if (!Float.isFinite(cordon)) cordon = 0f;
            }
            float firepowerEngagement = clampVal(
                    intake * 0.45f + cordon * 0.36f,
                    0f,
                    0.62f);
            float fluxEngagement = clampVal(div.avgFluxLevel * 0.26f, 0f, 0.22f);
            float overmatchEdgeRelief = (div.localForceRatio >= 1.15f) ? 0.30f : 1.0f;
            float edgePinchTerm = div.edgeProximityPinch
                    * (0.14f + 0.26f * Math.max(spaceEngagement, firepowerEngagement))
                    * overmatchEdgeRelief;
            float rawEngagement = clampVal(
                    Math.max(spaceEngagement, firepowerEngagement)
                            + 0.38f * Math.min(spaceEngagement, firepowerEngagement)
                            + fluxEngagement
                            + edgePinchTerm,
                    0f,
                    0.85f);

            if (!Float.isFinite(rawEngagement)) {
                DivisionCombatLog.logContactRecovery(engine, div, div, "invalid engagement sample for");
                rawEngagement = Float.isFinite(div.engagementLevel) ? div.engagementLevel : firepowerEngagement;
            }
            if (!Float.isFinite(div.engagementLevel) || div.engagementLevel <= 0.001f) {
                div.engagementLevel = rawEngagement;
            } else {
                float engAlpha = scaleEmaWeightForDt(0.40f, emaDt);
                div.engagementLevel = div.engagementLevel * (1.0f - engAlpha) + rawEngagement * engAlpha;
            }
            boolean isStationBastion = isStationBastionDivision(div);
            if (isStationBastion) {
                div.timeFreedomFactor = 0f;
                div.effectiveTimeRadius = 0f;
                // Keep any strike-craft sortie extension computed in updateDivisionBaseTimeSpace; 0 maneuver halo if wingless
                div.spacePotentialRadius = Math.max(div.spaceDominatedRadius, div.spacePotentialRadius);
            } else {
                div.timeFreedomFactor = 1.0f - clampVal(div.engagementLevel, 0f, 0.85f);
                div.effectiveTimeRadius = div.freeTimeRadius * div.timeFreedomFactor;

                // 4. Space Potential Radius is a function of effective Time and Firepower
                float unableDiscount = div.isUnableDivision
                        ? 0.22f
                        : Math.max(0.25f, 1.0f - 0.72f * div.retreatingFraction);
                float fpScale = clampVal((float) Math.sqrt(divLiveTsf / 38f), 0.55f, 1.35f) * unableDiscount;
                float wScalePot = CombatPhysicsProfile.getWeaponRangeScale(engine);
                float mScalePot = CombatPhysicsProfile.getMapScale(engine);
                float fScalePot = CombatPhysicsProfile.getFighterRangeScale(engine);
                float potScale = Math.max(1.0f, Math.max(wScalePot, Math.max(mScalePot, fScalePot * 0.70f)));
                div.spacePotentialRadius = clampVal(
                        div.spaceDominatedRadius + div.effectiveTimeRadius * 0.42f * fpScale,
                        div.spaceDominatedRadius + 180f * Math.max(1.0f, wScalePot * 0.65f),
                        Math.max(div.spaceDominatedRadius + 320f, 4100f * potScale));
            }

            // 4b. Directional Engagement Pinch across 24 polar sectors (15 deg each):
            //     A division engaged on a given bearing is strongly pinched in the direction of enemy contact,
            //     Enemy Space, and Map Edges, while retaining much greater Time freedom to slide sideways or fall back.
            computeDirectionalTimeEnvelope(engine, div, myGroup, enemyGroup, refStrength, fluxEngagement, emaDt);

            // 4c. Directional, Non-Circular, Pinchable Space Envelope across 24 polar sectors (Items D & E):
            //     Space is shaped by formation & weapon-arc anisotropy, directionally pinched by opposing Enemy Space
            //     and Firepower, bolstered along friendly seams, and pinched against the combat map edges!
            computeDirectionalSpaceEnvelope(engine, div, myGroup, enemyGroup, refStrength, emaDt);

            // 4d. Precomputed 24-sector Directional Convergence Envelope (Time x Space x Firepower coincidence,
            //     map-edge pinched) so 60 Hz Warroom rendering is strictly read-only keyframe interpolation!
            computeDirectionalConvergenceEnvelope(engine, div);

            // 5. Strongpoint vs Weak Point classification (S1):
            //    Orbital stations are anchored fortress strongpoints.
            //    A healthy, unengaged fast flanker detachment (live TSF <= 32f) screening an open flank is NOT
            //    a Weak Point unless enemies are actually pressing its Space/Firepower envelope, pinching it against
            //    a map edge, or fast enough within Time reach to run it down!
            // isStationBastion already resolved above
            div.isStrongpoint = isStationBastion
                    ? (div.avgFluxLevel < 0.78f)
                    : ((friendlySupport >= Math.max(24f, divLiveTsf * 0.58f)) && div.avgFluxLevel < 0.62f);
            boolean catchableOrPressuredLightDetachment = false;
            if (divLiveTsf <= 32f) {
                if (enemySpaceOverlap > 4.5f
                        || div.incomingShortDotThreat > 45f
                        || div.edgeProximityPinch >= 0.35f) {
                    catchableOrPressuredLightDetachment = true;
                } else if (!enemyEffectiveDivs.isEmpty()) {
                    for (int ei = 0, en = enemyEffectiveDivs.size(); ei < en; ei++) {
                        DivisionState eDiv = enemyEffectiveDivs.get(ei);
                        if (eDiv == null || !eDiv.isAbleCombatEffective()) continue;
                        if (!OtcAI.isDivisionVisibleToSide(engine, div.side, eDiv)) continue;
                        Vector2f ePos = OtcAI.getVisibleCentroidForSide(engine, div.side, eDiv);
                        float d = distance(div.centroid, ePos);
                        if (d <= Math.max(1850f, eDiv.freeTimeRadius * 1.15f)
                                && eDiv.weightedTimeSpeed >= div.weightedTimeSpeed * 0.88f
                                && eDiv.getLiveTsfPower() >= divLiveTsf * 0.90f) {
                            catchableOrPressuredLightDetachment = true;
                            break;
                        }
                    }
                }
            }
            div.isWeakPoint = !isStationBastion
                    && (friendlySupport < 12f)
                    && (div.avgFluxLevel >= 0.38f
                    || div.crossfireCordonIndex >= 0.28f
                    || catchableOrPressuredLightDetachment
                    || enemySpaceOverlap > div.spaceDominanceWeight * 0.90f);

            // 6. Update Convergence focal point & score
            updateSingleDivisionConvergenceTargetAndWatermarks(engine, div, myGroup, evalNow, false);

            if (evalNow >= 0f) {
                div.lastTsfcEmaEvalTime = evalNow;
            }
            finalizeDivisionKeyframeAfterUpdate(div, evalNow, advancingDivKeyframe);
        }
        if (activePlayerGroupRef != null || activeAlliedGroupRef != null || activeEnemyGroupRef != null) {
            updateDivisionTsfcWatermarks(engine, activePlayerGroupRef, activeAlliedGroupRef, activeEnemyGroupRef);
        }
    }

    static void updateSingleDivisionConvergenceTargetAndWatermarks(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup) {
        float evalNow = (engine != null) ? engine.getTotalElapsedTime(false) : -1f;
        updateSingleDivisionConvergenceTargetAndWatermarks(engine, div, myGroup, evalNow, false);
    }

    static void updateSingleDivisionConvergenceTargetAndWatermarks(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            float evalNow,
            boolean skipSameTimestampFocalEma) {
        if (div == null || myGroup == null) return;
        float convDt;
        boolean skipFocalEma = false;
        if (evalNow >= 0f) {
            Float prevConvObj = lastConvergenceFocalEmaTimeByDiv.get(div);
            if (skipSameTimestampFocalEma
                    && prevConvObj != null
                    && Math.abs(evalNow - prevConvObj.floatValue()) <= 1e-4f) {
                skipFocalEma = true;
                convDt = 0f;
            } else {
                convDt = resolveChannelEmaDt(evalNow, div, lastConvergenceFocalEmaTimeByDiv);
            }
        } else {
            convDt = CANONICAL_C2_DT;
        }
        boolean isIndepShip = (div.id != null && div.id.startsWith("indep_ship_"));
        DivisionState focusEnemy = (!isIndepShip
                && div.targetEnemyDivision != null
                && div.targetEnemyDivision.isCombatEffective()
                && OtcAI.isDivisionVisibleToSide(engine, div.side, div.targetEnemyDivision))
                ? div.targetEnemyDivision
                : ((!isIndepShip
                        && myGroup.primaryThreatEnemyDivision != null
                        && myGroup.primaryThreatEnemyDivision.isCombatEffective()
                        && OtcAI.isDivisionVisibleToSide(engine, div.side, myGroup.primaryThreatEnemyDivision))
                        ? myGroup.primaryThreatEnemyDivision
                        : null);
        if (focusEnemy == null || !focusEnemy.isCombatEffective()
                || !OtcAI.isDivisionVisibleToSide(engine, div.side, focusEnemy)) {
            focusEnemy = null;
            BattleGroupState oppGroup = resolvePreferredOpposingGroupForSide(div.side);
            if (oppGroup != null) {
                ShipAPI directTarget = (div.flagship != null) ? div.flagship.getShipTarget() : null;
                boolean directTargetVisible = (directTarget != null
                        && OtcAI.isShipVisibleToSide(engine, div.side, directTarget));
                List<DivisionState> oppUnits = getUnitsForTsfcRenderingAndEvaluation(engine, oppGroup);
                float bestScore = -1f;
                for (int i = 0, n = oppUnits.size(); i < n; i++) {
                    DivisionState cand = oppUnits.get(i);
                    if (cand == null || !cand.isCombatEffective()) continue;
                    if (!OtcAI.isDivisionVisibleToSide(engine, div.side, cand)) continue;
                    Vector2f candPos = OtcAI.getVisibleCentroidForSide(engine, div.side, cand);
                    float dx = candPos.x - div.centroid.x;
                    float dy = candPos.y - div.centroid.y;
                    float dist = (float) Math.hypot(dx, dy);
                    float score = Math.max(4f, cand.getLiveTsfPower()) / Math.max(400f, dist);
                    if (directTargetVisible && cand.members.contains(directTarget)) {
                        score *= 3.0f;
                    }
                    if (score > bestScore) {
                        bestScore = score;
                        focusEnemy = cand;
                    }
                }
            }
            if (focusEnemy == null
                    && myGroup.primaryThreatEnemyDivision != null
                    && myGroup.primaryThreatEnemyDivision.isCombatEffective()
                    && OtcAI.isDivisionVisibleToSide(engine, div.side, myGroup.primaryThreatEnemyDivision)) {
                focusEnemy = myGroup.primaryThreatEnemyDivision;
            }
        }
        if (focusEnemy != null && focusEnemy.isCombatEffective()
                && OtcAI.isDivisionVisibleToSide(engine, div.side, focusEnemy)) {
            div.convergenceScore = computeConvergenceTargetScore(engine, div, focusEnemy, myGroup);
            Vector2f visEnemy = OtcAI.getVisibleCentroidForSide(engine, div.side, focusEnemy);
            float lookahead = clampVal(
                    distance(div.centroid, visEnemy) / Math.max(65f, div.weightedTimeSpeed * div.timeFreedomFactor * 1.4f),
                    1.5f,
                    8.0f);
            float fx = visEnemy.x + focusEnemy.velocity.x * lookahead * 0.65f;
            float fy = visEnemy.y + focusEnemy.velocity.y * lookahead * 0.65f;
            if (engine != null) {
                float maxW = Math.max(1500f, getMapHalfWidth(engine) - 350f);
                float maxH = Math.max(1500f, getMapHalfHeight(engine) - 350f);
                fx = clampVal(fx, -maxW, maxW);
                fy = clampVal(fy, -maxH, maxH);
            }
            float deltaFocal = (float) Math.hypot(
                    fx - div.convergenceFocalPoint.x,
                    fy - div.convergenceFocalPoint.y);
            if (div.tsfcKeyframesInitialized
                    && (Math.abs(div.convergenceFocalPoint.x) > 1f || Math.abs(div.convergenceFocalPoint.y) > 1f)
                    && deltaFocal <= 2400f) {
                if (!skipFocalEma) {
                    float focalAlpha = scaleEmaWeightForDt(0.65f, convDt);
                    div.convergenceFocalPoint.set(
                            div.convergenceFocalPoint.x * (1.0f - focalAlpha) + fx * focalAlpha,
                            div.convergenceFocalPoint.y * (1.0f - focalAlpha) + fy * focalAlpha);
                }
            } else {
                div.convergenceFocalPoint.set(fx, fy);
            }
        } else {
            div.convergenceScore = 0f;
            div.convergenceFocalPoint.set(div.stationPoint);
        }

        if (div.id == null || (!div.id.startsWith("unassigned_") && !div.id.startsWith("indep_ship_"))) {
            if (div.spaceDominanceWeight > battleMaxDivisionSpaceDominance) {
                battleMaxDivisionSpaceDominance = div.spaceDominanceWeight;
            }
            if (div.freeTimeRadius > battleMaxDivisionFreeTimeRadius) {
                battleMaxDivisionFreeTimeRadius = div.freeTimeRadius;
            }
            if (div.convergenceScore > battleMaxDivisionConvergenceScore) {
                battleMaxDivisionConvergenceScore = div.convergenceScore;
            }
        }
    }

    /**
     * Deterministically computes {@link #battleActiveDivisionCount} and division sliding-opacity watermarks
     * across all active battle groups (excluding passive {@code unassigned_*} contact clusters and unspotted
     * fog-of-war enemy divisions), with gentle late-battle watermark decay when divisions are destroyed.
     */
    public static void updateDivisionTsfcWatermarks(
            CombatEngineAPI engine,
            BattleGroupState playerGroup,
            BattleGroupState alliedAiGroup,
            BattleGroupState enemyGroup) {
        FogOfWarAPI playerFog = (engine != null) ? engine.getFogOfWar(0) : null;
        int count = 0;
        float frameMaxDom = 20f;
        float frameMaxTime = 850f;
        float frameMaxConv = 15f;

        BattleGroupState[] groups = new BattleGroupState[]{playerGroup, alliedAiGroup, enemyGroup};
        for (int gIdx = 0; gIdx < groups.length; gIdx++) {
            BattleGroupState g = groups[gIdx];
            if (g == null) continue;
            boolean isEnemy = (g.side == 1);
            List<DivisionState> divs = getUnitsForTsfcRenderingAndEvaluation(engine, g);
            for (int i = 0, n = divs.size(); i < n; i++) {
                DivisionState d = divs.get(i);
                if (d == null || !d.isCombatEffective()) continue;
                if (d.id != null && (d.id.startsWith("unassigned_") || d.id.startsWith("indep_ship_"))) continue;
                if (isEnemy && playerFog != null && !isEnemyDivisionVisibleSticky(engine, d, playerFog)) {
                    continue;
                }
                count++;
                if (d.spaceDominanceWeight > frameMaxDom) frameMaxDom = d.spaceDominanceWeight;
                if (d.freeTimeRadius > frameMaxTime) frameMaxTime = d.freeTimeRadius;
                if (d.convergenceScore > frameMaxConv) frameMaxConv = d.convergenceScore;
            }
        }
        battleActiveDivisionCount = Math.max(1, count);
        float now = (engine != null) ? engine.getTotalElapsedTime(false) : lastTimeSpaceConvUpdateTime;
        boolean allowDecayStep = (now >= 0f && Math.abs(now - lastDivisionWatermarkDecayTime) >= TSFC_EVAL_INTERVAL * 0.85f);
        if (allowDecayStep) {
            lastDivisionWatermarkDecayTime = now;
        }
        if (frameMaxDom > battleMaxDivisionSpaceDominance) {
            battleMaxDivisionSpaceDominance = frameMaxDom;
        } else if (allowDecayStep && count > 0 && frameMaxDom > 20f && battleMaxDivisionSpaceDominance > frameMaxDom * 1.30f) {
            battleMaxDivisionSpaceDominance = battleMaxDivisionSpaceDominance * 0.96f
                    + Math.max(frameMaxDom * 1.12f, battleMaxDivisionSpaceDominance * 0.60f) * 0.04f;
        }
        if (frameMaxTime > battleMaxDivisionFreeTimeRadius) {
            battleMaxDivisionFreeTimeRadius = frameMaxTime;
        } else if (allowDecayStep && count > 0 && frameMaxTime > 850f && battleMaxDivisionFreeTimeRadius > frameMaxTime * 1.25f) {
            battleMaxDivisionFreeTimeRadius = battleMaxDivisionFreeTimeRadius * 0.96f
                    + Math.max(frameMaxTime * 1.10f, battleMaxDivisionFreeTimeRadius * 0.65f) * 0.04f;
        }
        if (frameMaxConv > battleMaxDivisionConvergenceScore) {
            battleMaxDivisionConvergenceScore = frameMaxConv;
        }
    }

    public static boolean isGroupTimeSpaceUpToDateForTick(BattleGroupState group, float now) {
        if (group == null || group.divisions.isEmpty() || now < 0f) return false;
        boolean foundAny = false;
        for (int i = 0, n = group.divisions.size(); i < n; i++) {
            DivisionState d = group.divisions.get(i);
            if (d != null && d.isCombatEffective()) {
                foundAny = true;
                if (!d.tsfcKeyframesInitialized
                        || !d.directionalTimeInitialized
                        || !d.directionalSpaceInitialized
                        || Math.abs(now - d.currTsfcKeyframeTime) > 1e-4f) {
                    return false;
                }
            }
        }
        return foundAny;
    }

    public static void evaluateAllGroupsTimeSpaceConvergenceOncePerTick(
            CombatEngineAPI engine,
            float now,
            BattleGroupState playerGroup,
            BattleGroupState alliedAiGroup,
            BattleGroupState enemyGroup,
            BattleGroupState side1OpposingView,
            BattleGroupState side0OpposingView) {
        activePlayerGroupRef = playerGroup;
        activeAlliedGroupRef = alliedAiGroup;
        activeEnemyGroupRef = enemyGroup;
        activeSide1OpposingViewRef = side1OpposingView;
        activeSide0OpposingViewRef = side0OpposingView;

        BattleGroupState oppForSide0 = (side1OpposingView != null && !side1OpposingView.divisions.isEmpty())
                ? side1OpposingView
                : enemyGroup;
        if (playerGroup != null) {
            updateCrossGroupTimeSpaceConvergence(engine, playerGroup, oppForSide0, now);
        }
        if (alliedAiGroup != null) {
            updateCrossGroupTimeSpaceConvergence(engine, alliedAiGroup, oppForSide0, now);
        }
        if (enemyGroup != null) {
            BattleGroupState primarySide0 = (side0OpposingView != null && !side0OpposingView.divisions.isEmpty())
                    ? side0OpposingView
                    : ((playerGroup != null && !playerGroup.divisions.isEmpty()) ? playerGroup : alliedAiGroup);
            updateCrossGroupTimeSpaceConvergence(engine, enemyGroup, primarySide0, now);
        }
        updateDivisionTsfcWatermarks(engine, playerGroup, alliedAiGroup, enemyGroup);
        if (engine != null) {
            lastTimeSpaceConvEngine = engine;
            lastTimeSpaceConvUpdateTime = now;
            lastTimeSpaceConvDivCountSig = computeDivisionCountSignature(playerGroup, alliedAiGroup, enemyGroup);
        }
    }

    public static void refreshConvergenceTargetsAndWatermarksAfterC2(
            CombatEngineAPI engine,
            float now,
            BattleGroupState playerGroup,
            BattleGroupState alliedAiGroup,
            BattleGroupState enemyGroup) {
        BattleGroupState[] groups = new BattleGroupState[]{playerGroup, alliedAiGroup, enemyGroup};
        for (int gIdx = 0; gIdx < groups.length; gIdx++) {
            BattleGroupState g = groups[gIdx];
            if (g == null) continue;
            List<DivisionState> divs = getUnitsForTsfcRenderingAndEvaluation(engine, g);
            for (int i = 0, n = divs.size(); i < n; i++) {
                DivisionState d = divs.get(i);
                if (d == null || !d.isCombatEffective()) continue;
                updateSingleDivisionConvergenceTargetAndWatermarks(engine, d, g, now, true);
                if (Math.abs(d.currTsfcKeyframeTime - d.prevTsfcKeyframeTime) <= 1e-4f) {
                    d.prevConvergenceScore = d.convergenceScore;
                    d.prevConvergenceFocalPoint.set(d.convergenceFocalPoint);
                }
            }
        }
        updateDivisionTsfcWatermarks(engine, playerGroup, alliedAiGroup, enemyGroup);
        if (engine != null) {
            lastTimeSpaceConvEngine = engine;
            lastTimeSpaceConvUpdateTime = now;
            lastTimeSpaceConvDivCountSig = computeDivisionCountSignature(playerGroup, alliedAiGroup, enemyGroup);
        }
    }

    public static int computeDivisionCountSignature(
            BattleGroupState playerGroup,
            BattleGroupState alliedAiGroup,
            BattleGroupState enemyGroup) {
        return ((playerGroup != null ? playerGroup.divisions.size() : 0) << 16)
                ^ ((alliedAiGroup != null ? alliedAiGroup.divisions.size() : 0) << 8)
                ^ (enemyGroup != null ? enemyGroup.divisions.size() : 0)
                ^ (stationBastionsByShipId.size() << 24);
    }

    /**
     * Captures the division's current interpolated TSFC state into its {@code prev*} keyframe buffers
     * prior to a new 0.10s evaluation pass. If the existing keyframe is older than {@link #TSFC_KEYFRAME_MAX_AGE}
     * (2.0 seconds), it is thrown into the bin (discarded) so stale data is never interpolated.
     */
    static boolean captureOrBinDivisionKeyframeBeforeUpdate(DivisionState div, float evalNow) {
        if (div == null) return false;
        float elapsedSinceCurr = evalNow - div.currTsfcKeyframeTime;
        if (div.tsfcKeyframesInitialized
                && elapsedSinceCurr >= -1e-4f
                && elapsedSinceCurr < TSFC_EVAL_INTERVAL * 0.45f) {
            return (div.currTsfcKeyframeTime - div.prevTsfcKeyframeTime) > 1e-4f;
        }
        if (div.tsfcKeyframesInitialized
                && (elapsedSinceCurr > TSFC_KEYFRAME_MAX_AGE || elapsedSinceCurr < -1e-4f)) {
            div.tsfcKeyframesInitialized = false;
            div.directionalTimeInitialized = false;
            div.directionalSpaceInitialized = false;
            div.directionalConvergenceInitialized = false;
        }
        boolean advancing = div.tsfcKeyframesInitialized && elapsedSinceCurr > 1e-4f;
        if (advancing) {
            float blend = computeDivisionKeyframeBlendFactor(div, evalNow);
            if (blend < 0f) blend = 1.0f;
            div.prevFreeTimeRadius = div.prevFreeTimeRadius + (div.freeTimeRadius - div.prevFreeTimeRadius) * blend;
            div.prevEffectiveTimeRadius = div.prevEffectiveTimeRadius + (div.effectiveTimeRadius - div.prevEffectiveTimeRadius) * blend;
            div.prevEngagementLevel = div.prevEngagementLevel + (div.engagementLevel - div.prevEngagementLevel) * blend;
            div.prevSpaceInnerRadius = div.prevSpaceInnerRadius + (div.spaceInnerRadius - div.prevSpaceInnerRadius) * blend;
            div.prevSpaceDominatedRadius = div.prevSpaceDominatedRadius + (div.spaceDominatedRadius - div.prevSpaceDominatedRadius) * blend;
            div.prevSpacePotentialRadius = div.prevSpacePotentialRadius + (div.spacePotentialRadius - div.prevSpacePotentialRadius) * blend;
            div.prevSpaceDominanceWeight = div.prevSpaceDominanceWeight + (div.spaceDominanceWeight - div.prevSpaceDominanceWeight) * blend;
            div.prevCrossfireCordonIndex = div.prevCrossfireCordonIndex + (div.crossfireCordonIndex - div.prevCrossfireCordonIndex) * blend;
            div.prevConvergenceScore = div.prevConvergenceScore + (div.convergenceScore - div.prevConvergenceScore) * blend;
            div.prevConvergenceFocalPoint.set(
                    div.prevConvergenceFocalPoint.x + (div.convergenceFocalPoint.x - div.prevConvergenceFocalPoint.x) * blend,
                    div.prevConvergenceFocalPoint.y + (div.convergenceFocalPoint.y - div.prevConvergenceFocalPoint.y) * blend);
            div.prevConvergenceEnvelopeRadius = div.prevConvergenceEnvelopeRadius
                    + (div.convergenceEnvelopeRadius - div.prevConvergenceEnvelopeRadius) * blend;
            div.prevConvergenceMinCardinalRadius = div.prevConvergenceMinCardinalRadius
                    + (div.convergenceMinCardinalRadius - div.prevConvergenceMinCardinalRadius) * blend;
            int nDirs = DivisionState.TIME_DIRECTIONS;
            for (int s = 0; s < nDirs; s++) {
                div.prevDirectionalTimeRadii[s] = div.prevDirectionalTimeRadii[s]
                        + (div.directionalTimeRadii[s] - div.prevDirectionalTimeRadii[s]) * blend;
                div.prevDirectionalSpaceInnerRadii[s] = div.prevDirectionalSpaceInnerRadii[s]
                        + (div.directionalSpaceInnerRadii[s] - div.prevDirectionalSpaceInnerRadii[s]) * blend;
                div.prevDirectionalSpaceDominatedRadii[s] = div.prevDirectionalSpaceDominatedRadii[s]
                        + (div.directionalSpaceDominatedRadii[s] - div.prevDirectionalSpaceDominatedRadii[s]) * blend;
                div.prevDirectionalSpacePotentialRadii[s] = div.prevDirectionalSpacePotentialRadii[s]
                        + (div.directionalSpacePotentialRadii[s] - div.prevDirectionalSpacePotentialRadii[s]) * blend;
                div.prevDirectionalFirepowerRadii[s] = div.prevDirectionalFirepowerRadii[s]
                        + (div.directionalFirepowerRadii[s] - div.prevDirectionalFirepowerRadii[s]) * blend;
                div.prevDirectionalConvergenceRadii[s] = div.prevDirectionalConvergenceRadii[s]
                        + (div.directionalConvergenceRadii[s] - div.prevDirectionalConvergenceRadii[s]) * blend;
            }
            div.prevTsfcKeyframeTime = div.currTsfcKeyframeTime;
            div.currTsfcKeyframeTime = evalNow;
        }
        return advancing;
    }

    static void finalizeDivisionKeyframeAfterUpdate(DivisionState div, float evalNow, boolean wasAdvancing) {
        if (div == null) return;
        if (!wasAdvancing || !div.tsfcKeyframesInitialized || Math.abs(div.currTsfcKeyframeTime - div.prevTsfcKeyframeTime) <= 1e-4f) {
            div.prevTsfcKeyframeTime = evalNow;
            div.currTsfcKeyframeTime = evalNow;
            div.prevFreeTimeRadius = div.freeTimeRadius;
            div.prevEffectiveTimeRadius = div.effectiveTimeRadius;
            div.prevEngagementLevel = div.engagementLevel;
            div.prevSpaceInnerRadius = div.spaceInnerRadius;
            div.prevSpaceDominatedRadius = div.spaceDominatedRadius;
            div.prevSpacePotentialRadius = div.spacePotentialRadius;
            div.prevSpaceDominanceWeight = div.spaceDominanceWeight;
            div.prevCrossfireCordonIndex = div.crossfireCordonIndex;
            div.prevConvergenceScore = div.convergenceScore;
            div.prevConvergenceFocalPoint.set(div.convergenceFocalPoint);
            div.prevConvergenceEnvelopeRadius = div.convergenceEnvelopeRadius;
            div.prevConvergenceMinCardinalRadius = div.convergenceMinCardinalRadius;
            int nDirs = DivisionState.TIME_DIRECTIONS;
            System.arraycopy(div.directionalTimeRadii, 0, div.prevDirectionalTimeRadii, 0, nDirs);
            System.arraycopy(div.directionalSpaceInnerRadii, 0, div.prevDirectionalSpaceInnerRadii, 0, nDirs);
            System.arraycopy(div.directionalSpaceDominatedRadii, 0, div.prevDirectionalSpaceDominatedRadii, 0, nDirs);
            System.arraycopy(div.directionalSpacePotentialRadii, 0, div.prevDirectionalSpacePotentialRadii, 0, nDirs);
            System.arraycopy(div.directionalFirepowerRadii, 0, div.prevDirectionalFirepowerRadii, 0, nDirs);
            System.arraycopy(div.directionalConvergenceRadii, 0, div.prevDirectionalConvergenceRadii, 0, nDirs);
            div.tsfcKeyframesInitialized = true;
        }
    }

    /**
     * Returns the C1 smoothstep keyframe interpolation factor in [0.0, 1.0] for {@code div} at {@code renderNow},
     * or -1.0f if keyframes are uninitialized or older than {@link #TSFC_KEYFRAME_MAX_AGE} (2.0s — thrown into the bin).
     */
    public static float computeDivisionKeyframeBlendFactor(DivisionState div, float renderNow) {
        if (div == null || !div.tsfcKeyframesInitialized || div.currTsfcKeyframeTime < -50f) return -1f;
        float elapsedSinceCurr = renderNow - div.currTsfcKeyframeTime;
        if (elapsedSinceCurr > TSFC_KEYFRAME_MAX_AGE) {
            return -1f;
        }
        float span = div.currTsfcKeyframeTime - div.prevTsfcKeyframeTime;
        if (span <= 1e-4f || span > TSFC_KEYFRAME_MAX_AGE) {
            return 1.0f;
        }
        float u = clampVal(elapsedSinceCurr / span, 0.0f, 1.0f);
        return u;
    }

    /**
     * Lightweight 0.10s TSFC keyframe update for intermediate ticks between 0.20s Division C2 evaluations.
     * Refreshes ship Firepower Roses, base division Time/Space radii, and cross-group Time/Space/Convergence envelopes
     * so 60+ FPS rendering smoothly interpolates between 0.10s keyframes.
     */
    public static void updateTsfcKeyframeTick(
            CombatEngineAPI engine,
            float now,
            BattleGroupState playerGroup,
            BattleGroupState alliedAiGroup,
            BattleGroupState enemyGroup) {
        updateTsfcKeyframeTick(engine, now, playerGroup, alliedAiGroup, enemyGroup, null, null);
    }

    public static void updateTsfcKeyframeTick(
            CombatEngineAPI engine,
            float now,
            BattleGroupState playerGroup,
            BattleGroupState alliedAiGroup,
            BattleGroupState enemyGroup,
            BattleGroupState side1OpposingView,
            BattleGroupState side0OpposingView) {
        if (engine == null) return;
        activePlayerGroupRef = playerGroup;
        activeAlliedGroupRef = alliedAiGroup;
        activeEnemyGroupRef = enemyGroup;
        if (side1OpposingView != null) activeSide1OpposingViewRef = side1OpposingView;
        if (side0OpposingView != null) activeSide0OpposingViewRef = side0OpposingView;

        if ((now - lastRoseUpdateTime) >= TSFC_EVAL_INTERVAL * 0.85f || lastRoseUpdateTime < 0f) {
            updateBattlefieldRoses(engine, now);
        }
        refreshGroupBaseTimeSpaceForTsfcTick(engine, playerGroup, now);
        refreshGroupBaseTimeSpaceForTsfcTick(engine, alliedAiGroup, now);
        refreshGroupBaseTimeSpaceForTsfcTick(engine, enemyGroup, now);
        refreshPassiveOpposingContactsForTsfcTick(engine, side1OpposingView, now);
        refreshPassiveOpposingContactsForTsfcTick(engine, side0OpposingView, now);

        evaluateAllGroupsTimeSpaceConvergenceOncePerTick(
                engine,
                now,
                playerGroup,
                alliedAiGroup,
                enemyGroup,
                side1OpposingView != null ? side1OpposingView : activeSide1OpposingViewRef,
                side0OpposingView != null ? side0OpposingView : activeSide0OpposingViewRef);
    }

    private static void refreshPassiveOpposingContactsForTsfcTick(
            CombatEngineAPI engine,
            BattleGroupState opposingView,
            float evalNow) {
        if (opposingView == null || opposingView.divisions.isEmpty()) return;
        for (int i = 0, n = opposingView.divisions.size(); i < n; i++) {
            DivisionState div = opposingView.divisions.get(i);
            if (div == null || !div.isCombatEffective()) continue;
            if (div.id != null && div.id.startsWith("unassigned_")) {
                refreshDivisionLiveKinematicsForTsfcTick(div);
                updateDivisionBaseTimeSpaceInternal(engine, div, evalNow);
            }
        }
    }

    public static void snapshotGroupDivisionKeyframesBeforeUpdate(
            CombatEngineAPI engine,
            float evalNow,
            BattleGroupState playerGroup,
            BattleGroupState alliedAiGroup,
            BattleGroupState enemyGroup) {
        snapshotSingleGroupDivisionKeyframes(engine, playerGroup, evalNow);
        snapshotSingleGroupDivisionKeyframes(engine, alliedAiGroup, evalNow);
        snapshotSingleGroupDivisionKeyframes(engine, enemyGroup, evalNow);
    }

    private static void snapshotSingleGroupDivisionKeyframes(
            CombatEngineAPI engine,
            BattleGroupState group,
            float evalNow) {
        if (group == null) return;
        List<DivisionState> divs = getUnitsForTsfcRenderingAndEvaluation(engine, group);
        for (int i = 0, n = divs.size(); i < n; i++) {
            DivisionState div = divs.get(i);
            if (div != null && div.isCombatEffective()) {
                captureOrBinDivisionKeyframeBeforeUpdate(div, evalNow);
            }
        }
    }

    private static void refreshGroupBaseTimeSpaceForTsfcTick(
            CombatEngineAPI engine,
            BattleGroupState group,
            float evalNow) {
        if (group == null) return;
        List<DivisionState> divs = getUnitsForTsfcRenderingAndEvaluation(engine, group);
        for (int i = 0, n = divs.size(); i < n; i++) {
            DivisionState div = divs.get(i);
            if (div == null || !div.isCombatEffective()) continue;
            captureOrBinDivisionKeyframeBeforeUpdate(div, evalNow);
            refreshDivisionLiveKinematicsForTsfcTick(div);
            updateDivisionFirepowerTelemetryInternal(engine, div, evalNow);
            updateDivisionBaseTimeSpaceInternal(engine, div, evalNow);
        }
    }

    private static void refreshDivisionLiveKinematicsForTsfcTick(DivisionState div) {
        if (isStationBastionDivision(div)) return;
        List<ShipAPI> alive = div.getAliveMembers();
        if (alive.isEmpty()) return;
        float cx = 0f;
        float cy = 0f;
        float vx = 0f;
        float vy = 0f;
        float wSum = 0f;
        float fluxSum = 0f;
        float hullSum = 0f;
        int count = 0;
        for (int i = 0, n = alive.size(); i < n; i++) {
            ShipAPI s = alive.get(i);
            if (s == null || s.getLocation() == null) continue;
            if (div.detachedStragglerIds.contains(s.getId()) && div.coreMemberCount >= 1) continue;
            float baseW = Math.max(1f, computeIntrinsicShipTsfMass(s));
            float w = (DivisionState.isShipUnable(s) && div.ableMemberCount > 0) ? (baseW * 0.12f) : baseW;
            cx += s.getLocation().x * w;
            cy += s.getLocation().y * w;
            if (s.getVelocity() != null) {
                vx += s.getVelocity().x * w;
                vy += s.getVelocity().y * w;
            }
            wSum += w;
            if (s.getFluxTracker() != null) {
                fluxSum += s.getFluxTracker().getFluxLevel() * w;
            }
            hullSum += s.getHullLevel() * w;
            count++;
        }
        if (wSum > 0f && count > 0) {
            div.centroid.set(cx / wSum, cy / wSum);
            div.velocity.set(vx / wSum, vy / wSum);
            div.avgFluxLevel = fluxSum / wSum;
            div.avgHullLevel = hullSum / wSum;
            float coreDistSqSum = 0f;
            int spreadSamples = 0;
            for (int i = 0, n = alive.size(); i < n; i++) {
                ShipAPI s = alive.get(i);
                if (s == null || s.getLocation() == null) continue;
                if (div.detachedStragglerIds.contains(s.getId()) && div.coreMemberCount >= 1) continue;
                float dx = s.getLocation().x - div.centroid.x;
                float dy = s.getLocation().y - div.centroid.y;
                coreDistSqSum += (dx * dx + dy * dy);
                spreadSamples++;
            }
            if (spreadSamples > 0) {
                div.spreadRadius = (float) Math.sqrt(coreDistSqSum / spreadSamples);
            }
        }
    }

    /**
     * Computes the 24-sector Directional Time Horizon envelope for {@code div}:
     *   - Advancing directly toward an engaging enemy division or into Enemy Space suffers the full frontal
     *     Engagement Level pinch (blocking forward Time projection).
     *   - Sliding sideways (laterally perpendicular to the fighting) suffers only mild lateral friction,
     *     modulated by +/- Enemy Space vs Friendly Space on each flank.
     *   - Falling back away from the fighting retains near-full Time freedom (only minor flux/inertia drag),
     *     unless another enemy division or Enemy Space zone blocks the rear (e.g. L/U-cordon encirclement).
     */
    public static void computeDirectionalTimeEnvelope(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup,
            float refStrength,
            float fluxEngagement) {
        computeDirectionalTimeEnvelope(
                engine, div, myGroup, enemyGroup, refStrength, fluxEngagement,
                resolveDirectEnvelopeEmaDt(engine, div, lastDirTimeEmaTimeByDiv));
    }

    static void computeDirectionalTimeEnvelope(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup,
            float refStrength,
            float fluxEngagement,
            float emaDt) {
        if (div == null) return;
        int nDirs = DivisionState.TIME_DIRECTIONS;
        if (isStationBastionDivision(div) || div.freeTimeRadius <= 1f) {
            java.util.Arrays.fill(div.directionalTimeRadii, 0f);
            java.util.Arrays.fill(div.directionalEngagement, div.engagementLevel);
            div.directionalTimeInitialized = true;
            return;
        }
        float freeR = Math.max(200f, div.freeTimeRadius);
        float[] rawDirEng = new float[nDirs];

        // Baseline non-directional drag from the division's own flux load (venting/overloaded ships maneuver slower in all directions)
        float baseDrag = clampVal(fluxEngagement * 0.72f, 0f, 0.18f);
        List<DivisionState> myPeers = collectPeerDivisionsAndStations(engine, myGroup, true);
        List<DivisionState> enemyUnits = (enemyGroup != null)
                ? collectPeerDivisionsAndStations(engine, enemyGroup, div.side == 1)
                : Collections.<DivisionState>emptyList();

        // Precompute sector-invariant friendly peer & enemy division parameters once before the 24-sector loop
        int peerCap = myPeers.size();
        float[] peerCx = new float[peerCap];
        float[] peerCy = new float[peerCap];
        float[] peerInR = new float[peerCap];
        float[] peerDomR = new float[peerCap];
        float[] peerPotR = new float[peerCap];
        float[] peerDomW = new float[peerCap];
        int peerCount = 0;
        for (int i = 0; i < peerCap; i++) {
            DivisionState peer = myPeers.get(i);
            if (peer == null || peer == div || !peer.isCombatEffective()) continue;
            peerCx[peerCount] = peer.centroid.x;
            peerCy[peerCount] = peer.centroid.y;
            peerInR[peerCount] = peer.spaceInnerRadius;
            peerDomR[peerCount] = peer.spaceDominatedRadius;
            peerPotR[peerCount] = Math.max(peer.spaceDominatedRadius + 180f, peer.spacePotentialRadius);
            peerDomW[peerCount] = peer.spaceDominanceWeight;
            peerCount++;
        }

        int enemyCap = enemyUnits.size();
        float[] ePosX = new float[enemyCap];
        float[] ePosY = new float[enemyCap];
        float[] eEx = new float[enemyCap];
        float[] eEy = new float[enemyCap];
        float[] eRatioArr = new float[enemyCap];
        float[] eCloseGrappleArr = new float[enemyCap];
        boolean[] eInInteractRange = new boolean[enemyCap];
        float[] eInRArr = new float[enemyCap];
        float[] eDomRArr = new float[enemyCap];
        float[] ePotRArr = new float[enemyCap];
        float[] eDomWArr = new float[enemyCap];
        int enemyCount = 0;
        for (int i = 0; i < enemyCap; i++) {
            DivisionState eDiv = enemyUnits.get(i);
            if (eDiv == null || !eDiv.isCombatEffective()) continue;
            if (!OtcAI.isDivisionVisibleToSide(engine, div.side, eDiv)) continue;
            Vector2f ePos = OtcAI.getVisibleCentroidForSide(engine, div.side, eDiv);
            float dx = ePos.x - div.centroid.x;
            float dy = ePos.y - div.centroid.y;
            float d = (float) Math.sqrt(dx * dx + dy * dy);
            float eDomR = Math.max(850f, eDiv.spaceDominatedRadius);
            float eInR = Math.max(450f, eDiv.spaceInnerRadius);
            float maxInteractDist = freeR * 0.82f + eDomR;
            ePosX[enemyCount] = ePos.x;
            ePosY[enemyCount] = ePos.y;
            eInRArr[enemyCount] = eInR;
            eDomRArr[enemyCount] = eDomR;
            ePotRArr[enemyCount] = Math.max(1200f, eDiv.spacePotentialRadius);
            eDomWArr[enemyCount] = Math.max(10f, eDiv.spaceDominanceWeight);
            if (d < maxInteractDist) {
                float ov = clampVal(
                        1.0f - (d - eInR * 0.55f) / Math.max(350f, maxInteractDist - eInR * 0.55f),
                        0f,
                        1f);
                eRatioArr[enemyCount] = clampVal(
                        (ov * Math.max(12f, eDiv.spaceDominanceWeight)) / Math.max(16f, refStrength), 0f, 0.78f);
                eEx[enemyCount] = (d > 1f) ? (dx / d) : 1f;
                eEy[enemyCount] = (d > 1f) ? (dy / d) : 0f;
                eCloseGrappleArr[enemyCount] = (d < eInR) ? (0.20f * (1.0f - d / eInR)) : 0f;
                eInInteractRange[enemyCount] = true;
            }
            enemyCount++;
        }

        List<DivisionState> edgeEnemies = (enemyGroup != null)
                ? getDivisionsAndStationBastionsForRendering(engine, enemyGroup)
                : Collections.<DivisionState>emptyList();
        int edgeEnemyCap = edgeEnemies.size();
        float[] edgeEUx = new float[edgeEnemyCap];
        float[] edgeEUy = new float[edgeEnemyCap];
        float[] edgeEDist = new float[edgeEnemyCap];
        int edgeEnemyCount = 0;
        if (enemyGroup != null) {
            for (int i = 0; i < edgeEnemyCap; i++) {
                DivisionState eDiv = edgeEnemies.get(i);
                if (eDiv == null || !eDiv.isCombatEffective()) continue;
                if (!OtcAI.isDivisionVisibleToSide(engine, div.side, eDiv)) continue;
                Vector2f ePos = OtcAI.getVisibleCentroidForSide(engine, div.side, eDiv);
                float edx = ePos.x - div.centroid.x;
                float edy = ePos.y - div.centroid.y;
                float eDist = (float) Math.sqrt(edx * edx + edy * edy);
                if (eDist > 1f) {
                    edgeEUx[edgeEnemyCount] = edx / eDist;
                    edgeEUy[edgeEnemyCount] = edy / eDist;
                    edgeEDist[edgeEnemyCount] = eDist;
                    edgeEnemyCount++;
                }
            }
        }

        for (int s = 0; s < nDirs; s++) {
            float angleDeg = s * (360f / nDirs);
            double rad = Math.toRadians(angleDeg);
            float ux = (float) Math.cos(rad);
            float uy = (float) Math.sin(rad);

            float dirPinch = baseDrag;

            // 1. Directional Enemy Contact & Space Blocking Lobe
            for (int i = 0; i < enemyCount; i++) {
                if (!eInInteractRange[i]) continue;
                float cosAlign = ux * eEx[i] + uy * eEy[i];
                float closeGrapple = eCloseGrappleArr[i];
                float directionalFactor;
                if (cosAlign >= 0f) {
                    directionalFactor = 0.26f + 1.18f * cosAlign * cosAlign + closeGrapple;
                } else if (cosAlign >= -0.45f) {
                    float uLat = (cosAlign + 0.45f) / 0.45f;
                    directionalFactor = 0.04f + 0.22f * uLat * uLat + closeGrapple * 0.65f;
                } else {
                    directionalFactor = 0.02f + closeGrapple * 0.35f;
                }
                dirPinch += eRatioArr[i] * directionalFactor;
            }

            // 2. Plus/Minus External Space Control along the directional slide vector (P_step = centroid + u * 0.55 * freeR)
            float stepPtX = div.centroid.x + ux * (freeR * 0.55f);
            float stepPtY = div.centroid.y + uy * (freeR * 0.55f);
            float peerFriendlySpace = 0f;
            for (int i = 0; i < peerCount; i++) {
                float pdx = stepPtX - peerCx[i];
                float pdy = stepPtY - peerCy[i];
                float dist = (float) Math.sqrt(pdx * pdx + pdy * pdy);
                float potR = peerPotR[i];
                if (dist < potR) {
                    float inR = peerInR[i];
                    float domR = peerDomR[i];
                    float w = (dist <= inR) ? 1.0f
                            : (dist <= domR
                            ? (0.55f + 0.45f * (1f - (dist - inR) / Math.max(100f, domR - inR)))
                            : (0.55f * (1f - (dist - domR) / Math.max(100f, potR - domR))));
                    peerFriendlySpace += peerDomW[i] * Math.max(0f, w);
                }
            }
            float stepEnemySpace = 0f;
            for (int i = 0; i < enemyCount; i++) {
                float edx = stepPtX - ePosX[i];
                float edy = stepPtY - ePosY[i];
                float dist = (float) Math.sqrt(edx * edx + edy * edy);
                float potR = ePotRArr[i];
                if (dist < potR) {
                    float inR = eInRArr[i];
                    float domR = eDomRArr[i];
                    float w = (dist <= inR) ? 1.0f
                            : (dist <= domR
                            ? (0.55f + 0.45f * (1f - (dist - inR) / Math.max(100f, domR - inR)))
                            : (0.55f * (1f - (dist - domR) / Math.max(100f, potR - domR))));
                    stepEnemySpace += eDomWArr[i] * Math.max(0f, w);
                }
            }
            float externalNetSpace = peerFriendlySpace - stepEnemySpace;
            if (externalNetSpace < 0f) {
                dirPinch += clampVal((-externalNetSpace) / Math.max(20f, refStrength * 1.25f), 0f, 0.34f);
            } else if (externalNetSpace > 0f) {
                dirPinch -= clampVal(externalNetSpace / Math.max(24f, refStrength * 1.65f), 0f, 0.16f);
            }

            // 2b. Map-Edge Directional Pinch (Item D)
            float edgeDist = computeDirectionalBoundaryClearance(engine, div.centroid, ux, uy, 140f);
            if (edgeDist < freeR * 1.18f) {
                boolean enemyInEdgeCorridor = false;
                for (int i = 0; i < edgeEnemyCount; i++) {
                    if (edgeEDist[i] <= edgeDist + 280f) {
                        float dot = edgeEUx[i] * ux + edgeEUy[i] * uy;
                        if (dot >= 0.78f) {
                            enemyInEdgeCorridor = true;
                            break;
                        }
                    }
                }
                if (!enemyInEdgeCorridor) {
                    float pinchedR = pinchRadiusByBoundary(freeR, edgeDist);
                    float boundaryImpliedEng = clampVal(1.0f - (pinchedR / Math.max(100f, freeR)), 0.0f, 0.92f);
                    if (div.localForceRatio >= 1.15f) {
                        boundaryImpliedEng *= 0.45f;
                    }
                    dirPinch = Math.max(dirPinch, boundaryImpliedEng);
                }
            }

            rawDirEng[s] = clampVal(dirPinch, 0.0f, 0.90f);
        }

        // 3. Circular 3-tap angular smoothing + temporal EMA + Member Hull Span & Velocity Inertia so the polar Time contour is smooth and accurate
        List<ShipAPI> timeAlive = div.getAliveMembers();
        int tAliveCap = timeAlive.size();
        float[] tMemberRelX = (tAliveCap > 1) ? new float[tAliveCap] : null;
        float[] tMemberRelY = (tAliveCap > 1) ? new float[tAliveCap] : null;
        int tMemberCount = 0;
        if (tAliveCap > 1) {
            for (int mIdx = 0; mIdx < tAliveCap; mIdx++) {
                ShipAPI m = timeAlive.get(mIdx);
                if (m == null || m.getLocation() == null) continue;
                if (div.detachedStragglerIds.contains(m.getId()) && div.coreMemberCount >= 1) continue;
                tMemberRelX[tMemberCount] = m.getLocation().x - div.centroid.x;
                tMemberRelY[tMemberCount] = m.getLocation().y - div.centroid.y;
                tMemberCount++;
            }
        }
        float velMag = (float) Math.hypot(div.velocity.x, div.velocity.y);
        float velUx = (velMag > 8f) ? (div.velocity.x / velMag) : 0f;
        float velUy = (velMag > 8f) ? (div.velocity.y / velMag) : 0f;
        float velAnisotropyStrength = (velMag > 8f)
                ? (clampVal(velMag / Math.max(45f, div.weightedTimeSpeed), 0f, 1.0f) * 0.10f)
                : 0f;
        float tFwdX = div.formationHeadingInitialized ? div.formationHeadingX : 0f;
        float tFwdY = div.formationHeadingInitialized ? div.formationHeadingY : (div.side == 0 ? 1f : -1f);
        float tFwdLen = (float) Math.sqrt(tFwdX * tFwdX + tFwdY * tFwdY);
        if (tFwdLen > 1e-4f) {
            tFwdX /= tFwdLen;
            tFwdY /= tFwdLen;
        } else {
            tFwdX = 0f;
            tFwdY = (div.side == 0) ? 1f : -1f;
        }
        float nonAgility = clampVal(1.0f - div.turnAgilityRatio, 0f, 0.82f);
        float fwdBurst = div.forwardMobilityBurstRatio;

        float dirTimeAlpha = scaleEmaWeightForDt(0.45f, emaDt);
        for (int s = 0; s < nDirs; s++) {
            int prev = (s + nDirs - 1) % nDirs;
            int next = (s + 1) % nDirs;
            float smoothedAng = 0.24f * rawDirEng[prev] + 0.52f * rawDirEng[s] + 0.24f * rawDirEng[next];
            smoothedAng = clampVal(smoothedAng, 0.0f, 0.90f);
            if (!div.directionalTimeInitialized) {
                div.directionalEngagement[s] = smoothedAng;
            } else {
                div.directionalEngagement[s] = div.directionalEngagement[s] * (1.0f - dirTimeAlpha)
                        + smoothedAng * dirTimeAlpha;
            }
            float angleDeg = s * (360f / nDirs);
            double rad = Math.toRadians(angleDeg);
            float ux = (float) Math.cos(rad);
            float uy = (float) Math.sin(rad);

            float maxMemberProj = 0f;
            for (int mIdx = 0; mIdx < tMemberCount; mIdx++) {
                float proj = tMemberRelX[mIdx] * ux + tMemberRelY[mIdx] * uy;
                if (proj > maxMemberProj) maxMemberProj = proj;
            }
            // Turn-rate & reverse-thrust kinematics + mobility-system forward burst (T1):
            // Agile frigates/omni-jet hulls project nearly circular Time; low-turn-rate capitals incur beam slew
            // and reverse-thrust drag off-bow while gaining forward burst reach when mobility systems are ready!
            float cosHullFwd = ux * tFwdX + uy * tFwdY;
            float beamSlewDrag = nonAgility * 0.12f * (1.0f - cosHullFwd * cosHullFwd);
            float sternReverseDrag = nonAgility * 0.10f * Math.max(0f, -cosHullFwd);
            float sectorBurstBoost = (cosHullFwd > 0f)
                    ? (fwdBurst * (cosHullFwd * cosHullFwd) * (1.0f - div.directionalEngagement[s] * 0.70f))
                    : 0f;
            float kineFactor = clampVal(1.0f + sectorBurstBoost - beamSlewDrag - sternReverseDrag, 0.78f, 1.24f);
            float velFactor = 1.0f + velAnisotropyStrength * (ux * velUx + uy * velUy);
            float sectorFreeR = freeR * velFactor * kineFactor + clampVal(maxMemberProj * 0.45f, 0f, 360f);
            float unpinchedR = sectorFreeR * (1.0f - clampVal(div.directionalEngagement[s], 0.0f, 0.90f));
            float edgeDist = computeDirectionalBoundaryClearance(
                    engine, div.centroid, ux, uy, 80f);
            div.directionalTimeRadii[s] = pinchRadiusByBoundary(unpinchedR, edgeDist);
        }
        div.directionalTimeInitialized = true;
    }

    /**
     * Computes the 24-sector Directional, Non-Circular, Pinchable Space (Zone of Control) envelope for {@code div}
     * across all three tiers (Inner Directly Dominated, Mid Dominated Nearby, Outer Potentially Dominated).
     */
    public static void computeDirectionalSpaceEnvelope(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup,
            float refStrength) {
        computeDirectionalSpaceEnvelope(
                engine, div, myGroup, enemyGroup, refStrength,
                resolveDirectEnvelopeEmaDt(engine, div, lastDirSpaceEmaTimeByDiv));
    }

    static void computeDirectionalSpaceEnvelope(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup,
            float refStrength,
            float emaDt) {
        if (div == null) return;
        int nDirs = DivisionState.TIME_DIRECTIONS;
        boolean isStationBastion = isStationBastionDivision(div);
        float baseInner = Math.max(220f, div.spaceInnerRadius);
        float baseDom = Math.max(baseInner + 140f, div.spaceDominatedRadius);
        boolean stationWithoutWingPotential = isStationBastion && div.spacePotentialRadius <= baseDom + 15f;
        float basePot = stationWithoutWingPotential
                ? baseDom
                : Math.max(baseDom + 140f, div.spacePotentialRadius);

        float fwdX = div.formationHeadingInitialized ? div.formationHeadingX : 0f;
        float fwdY = div.formationHeadingInitialized ? div.formationHeadingY : (div.side == 0 ? 1f : -1f);
        float fLen = (float) Math.sqrt(fwdX * fwdX + fwdY * fwdY);
        if (fLen > 1e-4f) {
            fwdX /= fLen;
            fwdY /= fLen;
        } else {
            fwdX = 0f;
            fwdY = (div.side == 0) ? 1f : -1f;
        }
        float rightX = fwdY;
        float rightY = -fwdX;

        PermanentDivisionManager.DivisionFormation fm = div.activeFormation != null
                ? div.activeFormation
                : (div.doctrinalFormation != null ? div.doctrinalFormation : PermanentDivisionManager.DivisionFormation.LINE_ABREAST);

        List<ShipAPI> alive = div.getAliveMembers();
        List<DivisionState> myPeers = collectPeerDivisionsAndStations(engine, myGroup, true);
        List<DivisionState> enemyUnits = (enemyGroup != null)
                ? collectPeerDivisionsAndStations(engine, enemyGroup, div.side == 1)
                : Collections.<DivisionState>emptyList();
        float[] rawIn = new float[nDirs];
        float[] rawDom = new float[nDirs];
        float[] rawPot = new float[nDirs];

        // Precompute sector-invariant member ship, enemy division, enemy wing, and friendly peer arrays once before the 24-sector loop
        int aliveCap = alive.size();
        float[] mRelX = new float[aliveCap];
        float[] mRelY = new float[aliveCap];
        ShipFirepowerRose[] mRoses = new ShipFirepowerRose[aliveCap];
        float[] mFpWeights = new float[aliveCap];
        // Directional shield defense arrays (S2): 0 = mock/neutral, 1 = FRONT shield, 2 = OMNI/PHASE, 3 = unshielded armor
        float[] mColRad = new float[aliveCap];
        int[] mDefMode = new int[aliveCap];
        float[] mShieldFacingDeg = new float[aliveCap];
        float[] mShieldHalfArc = new float[aliveCap];
        float[] mDefWeight = new float[aliveCap];
        int mCount = 0;
        for (int mIdx = 0; mIdx < aliveCap; mIdx++) {
            ShipAPI m = alive.get(mIdx);
            if (m == null || (div.detachedStragglerIds.contains(m.getId()) && div.coreMemberCount >= 1)) continue;
            if (m.getLocation() != null) {
                mRelX[mCount] = m.getLocation().x - div.centroid.x;
                mRelY[mCount] = m.getLocation().y - div.centroid.y;
            }
            mColRad[mCount] = isStationBastion ? Math.max(0f, m.getCollisionRadius() * 0.75f) : 0f;
            float mW = Math.max(1f, computeEffectiveShipCombatPower(m));
            if (isStationBastion) {
                float ehpW = Math.max(1f, computeShipEffectiveHp(m) / 1550f);
                mDefWeight[mCount] = (m == div.flagship && aliveCap > 1) ? (ehpW * 0.25f) : ehpW;
            } else {
                mDefWeight[mCount] = mW;
            }
            ShieldAPI sh = m.getShield();
            boolean ovl = m.getFluxTracker() != null && m.getFluxTracker().isOverloadedOrVenting();
            if (sh != null && sh.getType() == ShieldAPI.ShieldType.FRONT && sh.getArc() > 0f) {
                if (!ovl) {
                    mDefMode[mCount] = 1;
                    mShieldFacingDeg[mCount] = normalizeAngle360(sh.getFacing() != 0f ? sh.getFacing() : m.getFacing());
                    mShieldHalfArc[mCount] = Math.min(180f, sh.getArc() * 0.5f);
                } else {
                    mDefMode[mCount] = 3;
                    mShieldFacingDeg[mCount] = normalizeAngle360(m.getFacing());
                }
            } else if ((sh != null && sh.getType() == ShieldAPI.ShieldType.OMNI)
                    || ShipCapabilityProfile.hasTruePhaseCloak(m)) {
                mDefMode[mCount] = ovl ? 3 : 2;
                if (ovl) {
                    mShieldFacingDeg[mCount] = normalizeAngle360(m.getFacing());
                }
            } else if (sh != null && (sh.getType() == ShieldAPI.ShieldType.NONE || sh.getType() == ShieldAPI.ShieldType.PHASE)) {
                mDefMode[mCount] = 3;
                mShieldFacingDeg[mCount] = normalizeAngle360(m.getFacing());
            } else {
                mDefMode[mCount] = 0; // Headless mock ship without explicit ShieldAPI -> neutral 1.0
            }
            ShipFirepowerRose rose = rosesByShipId.get(m.getId());
            if (rose != null && rose.maxGeneralRange > 50f) {
                mRoses[mCount] = rose;
                mFpWeights[mCount] = mW;
            }
            mCount++;
        }

        int eUnitCap = enemyUnits.size();
        float[] eUx = new float[eUnitCap];
        float[] eUy = new float[eUnitCap];
        float[] ePinchCoeff = new float[eUnitCap];
        float[] eHullPinchCoeff = new float[eUnitCap];
        int eActiveCount = 0;
        List<Float> wingUxList = null;
        List<Float> wingUyList = null;
        List<Float> wingCoeffList = null;

        for (int i = 0; i < eUnitCap; i++) {
            DivisionState eDiv = enemyUnits.get(i);
            if (eDiv == null || !eDiv.isCombatEffective()) continue;
            boolean eDivVisible = OtcAI.isDivisionVisibleToSide(engine, div.side, eDiv);
            Vector2f ePos = null;
            if (eDivVisible) {
                ePos = OtcAI.getVisibleCentroidForSide(engine, div.side, eDiv);
                float dx = ePos.x - div.centroid.x;
                float dy = ePos.y - div.centroid.y;
                float d = (float) Math.sqrt(dx * dx + dy * dy);
                float eDomR = Math.max(650f, eDiv.spaceDominatedRadius);
                float eInR = Math.max(380f, eDiv.spaceInnerRadius);
                float maxDist = basePot + eDomR;
                if (d < maxDist && d > 1f) {
                    float overlap = clampVal(1.0f - (d / Math.max(400f, maxDist)), 0f, 1f);
                    float weightRatio = eDiv.spaceDominanceWeight
                            / Math.max(8f, div.spaceDominanceWeight + eDiv.spaceDominanceWeight * 0.85f);
                    eUx[eActiveCount] = dx / d;
                    eUy[eActiveCount] = dy / d;
                    ePinchCoeff[eActiveCount] = overlap * weightRatio * 0.58f;
                    float hullBlockingSpan = baseInner + eInR * 1.35f;
                    if (d < hullBlockingSpan) {
                        float hullOverlap = clampVal(1.0f - (d / Math.max(300f, hullBlockingSpan)), 0f, 1f);
                        eHullPinchCoeff[eActiveCount] = hullOverlap * weightRatio * 0.52f;
                    }
                    eActiveCount++;
                }
            }
            // Even when an enemy carrier division itself is hidden in FoW, visible airborne strike wings
            // launched from it still pinch our directional Space along their bearing.
            List<ShipAPI> eMembers = eDiv.members;
            for (int esIdx = 0, esLen = eMembers.size(); esIdx < esLen; esIdx++) {
                ShipAPI es = eMembers.get(esIdx);
                if (es == null || !es.isAlive() || es.isHulk() || es.isExpired()) continue;
                List<com.fs.starfarer.api.combat.FighterWingAPI> eWings = es.getAllWings();
                if (eWings == null) continue;
                for (int wIdx = 0, wLen = eWings.size(); wIdx < wLen; wIdx++) {
                    com.fs.starfarer.api.combat.FighterWingAPI ew = eWings.get(wIdx);
                    ShipAPI wLead = resolveAliveWingLeader(ew);
                    if (wLead == null || wLead.getLocation() == null
                            || !OtcAI.isShipVisibleToSide(engine, div.side, wLead)) {
                        continue;
                    }
                    if (eDivVisible && ePos != null && distance(wLead.getLocation(), ePos) <= 260f) continue;
                    float wdx = wLead.getLocation().x - div.centroid.x;
                    float wdy = wLead.getLocation().y - div.centroid.y;
                    float wd = (float) Math.sqrt(wdx * wdx + wdy * wdy);
                    if (wd < basePot + 450f && wd > 1f) {
                        float wOv = clampVal(1.0f - (wd / Math.max(350f, basePot + 450f)), 0f, 1f);
                        if (wingUxList == null) {
                            wingUxList = new ArrayList<>(8);
                            wingUyList = new ArrayList<>(8);
                            wingCoeffList = new ArrayList<>(8);
                        }
                        wingUxList.add(wdx / wd);
                        wingUyList.add(wdy / wd);
                        wingCoeffList.add(wOv * 0.035f);
                    }
                }
            }
        }
        int wingCount = (wingUxList != null) ? wingUxList.size() : 0;

        int peerCap = myPeers.size();
        float[] pUx = new float[peerCap];
        float[] pUy = new float[peerCap];
        float[] pBolsterCoeff = new float[peerCap];
        int pActiveCount = 0;
        for (int i = 0; i < peerCap; i++) {
            DivisionState peer = myPeers.get(i);
            if (peer == null || peer == div || !peer.isAbleCombatEffective()) continue;
            float dx = peer.centroid.x - div.centroid.x;
            float dy = peer.centroid.y - div.centroid.y;
            float d = (float) Math.sqrt(dx * dx + dy * dy);
            float maxDist = baseDom + peer.spaceDominatedRadius;
            if (d < maxDist && d > 1f) {
                float overlap = clampVal(1.0f - (d / Math.max(400f, maxDist)), 0f, 1f);
                pUx[pActiveCount] = dx / d;
                pUy[pActiveCount] = dy / d;
                pBolsterCoeff[pActiveCount] = overlap * 0.14f;
                pActiveCount++;
            }
        }

        float dirSpaceAlpha = scaleEmaWeightForDt(0.45f, emaDt);
        for (int s = 0; s < nDirs; s++) {
            float angleDeg = s * (360f / nDirs);
            double rad = Math.toRadians(angleDeg);
            float ux = (float) Math.cos(rad);
            float uy = (float) Math.sin(rad);

            // 1. Formation & Hull Orientation Anisotropy (Space is not a perfect circle!)
            float cosFwd = ux * fwdX + uy * fwdY;
            float cosRight = ux * rightX + uy * rightY;
            float formShape = 1.0f;
            switch (fm) {
                case LINE_ABREAST:
                    formShape = 0.90f + 0.16f * (cosRight * cosRight) + (cosFwd >= 0f ? 0.14f * cosFwd : -0.14f * (-cosFwd));
                    break;
                case LINE_AHEAD:
                    formShape = 0.86f + 0.24f * (cosFwd * cosFwd);
                    break;
                case FORWARD_WEDGE:
                case FORWARD_SEMICIRCLE:
                    formShape = 0.92f + (cosFwd >= 0f ? 0.22f * cosFwd : -0.16f * (-cosFwd));
                    break;
                case REVERSE_WEDGE:
                case REVERSE_SEMICIRCLE:
                    formShape = 0.90f + 0.18f * (cosRight * cosRight) + (cosFwd >= 0f ? 0.10f * cosFwd : -0.12f * (-cosFwd));
                    break;
                case ECHELON_LEFT: {
                    float diag = 0.7071f * (cosFwd - cosRight);
                    formShape = 0.90f + 0.20f * (diag * diag) + (cosFwd >= 0f ? 0.08f * cosFwd : -0.08f * (-cosFwd));
                    break;
                }
                case ECHELON_RIGHT: {
                    float diag = 0.7071f * (cosFwd + cosRight);
                    formShape = 0.90f + 0.20f * (diag * diag) + (cosFwd >= 0f ? 0.08f * cosFwd : -0.08f * (-cosFwd));
                    break;
                }
                default:
                    formShape = isStationBastion ? 1.0f : (0.95f + 0.09f * cosFwd);
                    break;
            }

            // 1b. Member hull projection, directional shield defense & weapon-rose reach along sector angleDeg
            float maxMemberProj = 0f;
            float roseReachSum = 0f;
            float roseAbsRangeSum = 0f;
            float roseWeightSum = 0f;
            float defFactorSum = 0f;
            float defWeightSum = 0f;
            for (int mIdx = 0; mIdx < mCount; mIdx++) {
                float proj = mRelX[mIdx] * ux + mRelY[mIdx] * uy + mColRad[mIdx];
                if (proj > maxMemberProj) {
                    maxMemberProj = proj;
                }
                int defMode = mDefMode[mIdx];
                float dw = mDefWeight[mIdx];
                float shipDefMod = 1.0f;
                if (defMode == 1) {
                    float angOffShield = Math.abs(shortestAngleDiffDeg(angleDeg, mShieldFacingDeg[mIdx]));
                    float halfArc = mShieldHalfArc[mIdx];
                    if (angOffShield <= halfArc) {
                        shipDefMod = 1.05f;
                    } else if (angOffShield <= halfArc + 35f) {
                        float t = (angOffShield - halfArc) / 35f;
                        shipDefMod = 1.05f - 0.14f * t;
                    } else {
                        shipDefMod = 0.90f; // Exposed unshielded rear/quarter arc of a FRONT-shielded hull
                    }
                } else if (defMode == 2) {
                    shipDefMod = 1.02f; // Omni-shield / phase 360-deg coverage
                } else if (defMode == 3) {
                    float angOffBow = Math.abs(shortestAngleDiffDeg(angleDeg, mShieldFacingDeg[mIdx]));
                    shipDefMod = (angOffBow <= 75f) ? 1.02f : 0.94f;
                }
                defFactorSum += shipDefMod * dw;
                defWeightSum += dw;
                ShipFirepowerRose rose = mRoses[mIdx];
                if (rose != null) {
                    float w = mFpWeights[mIdx];
                    float relAngle = normalizeAngle360(angleDeg - rose.smoothedFacingDeg);
                    float secRange = ShipFirepowerRose.sampleRangeArrayAtRelAngle(rose.generalRange, relAngle);
                    float ratio = clampVal(secRange / Math.max(250f, rose.maxGeneralRange), 0.55f, 1.15f);
                    roseReachSum += ratio * w;
                    roseAbsRangeSum += Math.max(250f, secRange) * w;
                    roseWeightSum += w;
                }
            }
            float sectorDefenseFactor = (defWeightSum > 0f) ? (defFactorSum / defWeightSum) : 1.0f;
            float memberReachBoost = clampVal(maxMemberProj / Math.max(350f, baseInner), 0f, 0.22f);
            float spanCap = isStationBastion ? 850f : 480f;
            float memberSpanOffset = ((aliveCap > 1 || isStationBastion) && div.spreadRadius > 1f)
                    ? clampVal(Math.min(maxMemberProj * (isStationBastion ? 0.78f : 0.55f), div.spreadRadius * 0.92f), 0f, spanCap)
                    : 0f;
            float weaponArcFactor = (roseWeightSum > 0f) ? (roseReachSum / roseWeightSum) : 1.0f;
            float sectorFirepowerRange = (roseWeightSum > 0f)
                    ? (roseAbsRangeSum / roseWeightSum)
                    : Math.max(450f, div.avgEngageRange);
            if (!div.directionalSpaceInitialized) {
                div.directionalFirepowerRadii[s] = sectorFirepowerRange + memberSpanOffset * 0.5f;
            } else {
                div.directionalFirepowerRadii[s] = div.directionalFirepowerRadii[s] * (1.0f - dirSpaceAlpha)
                        + (sectorFirepowerRange + memberSpanOffset * 0.5f) * dirSpaceAlpha;
            }
            float sectorAnisotropy = clampVal(
                    formShape * sectorDefenseFactor * (0.78f + 0.22f * weaponArcFactor) + memberReachBoost * 0.5f,
                    0.70f,
                    1.28f);

            // 2. Directional Pinching by Opposing Enemy Space & Enemy Firepower (and bolstering by Friendly Space)
            float enemyPinch = 0f;
            float enemyHullInnerPinch = 0f;
            float enemyStrikeCraftSoftPinch = 0f;
            for (int i = 0; i < eActiveCount; i++) {
                float cosAlign = eUx[i] * ux + eUy[i] * uy;
                if (cosAlign > 0.05f) {
                    float cosSq = cosAlign * cosAlign;
                    enemyPinch += ePinchCoeff[i] * cosSq;
                    if (eHullPinchCoeff[i] > 0f) {
                        enemyHullInnerPinch += eHullPinchCoeff[i] * cosSq;
                    }
                }
            }
            for (int wIdx = 0; wIdx < wingCount; wIdx++) {
                float wCos = wingUxList.get(wIdx) * ux + wingUyList.get(wIdx) * uy;
                if (wCos > 0.10f) {
                    enemyStrikeCraftSoftPinch += wingCoeffList.get(wIdx) * (wCos * wCos);
                }
            }

            float friendlyBolster = 0f;
            for (int i = 0; i < pActiveCount; i++) {
                float cosAlign = pUx[i] * ux + pUy[i] * uy;
                if (cosAlign > 0.15f) {
                    friendlyBolster += pBolsterCoeff[i] * (cosAlign * cosAlign);
                }
            }

            float netPinchMult = clampVal(
                    1.0f - clampVal(enemyPinch + enemyStrikeCraftSoftPinch, 0f, 0.52f) + clampVal(friendlyBolster, 0f, 0.14f),
                    0.46f,
                    1.14f);
            float innerPinchMult = clampVal(
                    1.0f - clampVal(enemyHullInnerPinch, 0f, 0.34f) + clampVal(friendlyBolster * 0.5f, 0f, 0.08f),
                    0.62f,
                    1.12f);

            // Couple Potential Space to directional Time freedom in this sector so pinned sectors cannot project Potential Space
            float dirTimeR = div.directionalTimeInitialized ? div.directionalTimeRadii[s] : div.effectiveTimeRadius;
            float timeRatio = isStationBastion ? 1.0f : clampVal(dirTimeR / Math.max(250f, div.freeTimeRadius), 0.20f, 1.05f);

            float secIn = (baseInner * sectorAnisotropy + memberSpanOffset * 0.72f) * innerPinchMult;
            float secDom = Math.max(secIn + 110f, (baseDom * sectorAnisotropy + memberSpanOffset) * netPinchMult);
            float secPot = stationWithoutWingPotential
                    ? secDom
                    : Math.max(secDom + 110f, secDom + (basePot - baseDom) * sectorAnisotropy * netPinchMult * (0.45f + 0.55f * timeRatio));

            rawIn[s] = secIn;
            rawDom[s] = secDom;
            rawPot[s] = secPot;
        }

        // 3. Circular 3-tap angular smoothing + temporal EMA + Map-Edge Boundary Pinching
        for (int s = 0; s < nDirs; s++) {
            int prev = (s + nDirs - 1) % nDirs;
            int next = (s + 1) % nDirs;
            float smIn = 0.24f * rawIn[prev] + 0.52f * rawIn[s] + 0.24f * rawIn[next];
            float smDom = 0.24f * rawDom[prev] + 0.52f * rawDom[s] + 0.24f * rawDom[next];
            float smPot = 0.24f * rawPot[prev] + 0.52f * rawPot[s] + 0.24f * rawPot[next];

            float angleDeg = s * (360f / nDirs);
            double rad = Math.toRadians(angleDeg);
            float edgeDist = computeDirectionalBoundaryClearance(
                    engine, div.centroid, (float) Math.cos(rad), (float) Math.sin(rad), 110f);

            smIn = pinchRadiusByBoundary(smIn, Math.max(60f, edgeDist - 40f));
            smDom = Math.max(smIn + 25f, pinchRadiusByBoundary(smDom, Math.max(85f, edgeDist - 20f)));
            smPot = stationWithoutWingPotential
                    ? smDom
                    : Math.max(smDom + 25f, pinchRadiusByBoundary(smPot, edgeDist));

            if (!div.directionalSpaceInitialized) {
                div.directionalSpaceInnerRadii[s] = smIn;
                div.directionalSpaceDominatedRadii[s] = smDom;
                div.directionalSpacePotentialRadii[s] = smPot;
            } else {
                div.directionalSpaceInnerRadii[s] = div.directionalSpaceInnerRadii[s] * (1.0f - dirSpaceAlpha)
                        + smIn * dirSpaceAlpha;
                div.directionalSpaceDominatedRadii[s] = div.directionalSpaceDominatedRadii[s] * (1.0f - dirSpaceAlpha)
                        + smDom * dirSpaceAlpha;
                div.directionalSpacePotentialRadii[s] = div.directionalSpacePotentialRadii[s] * (1.0f - dirSpaceAlpha)
                        + smPot * dirSpaceAlpha;
            }
        }
        div.directionalSpaceInitialized = true;
    }

    /**
     * Precomputes the 24-sector Directional Convergence Envelope (multiplicative Time x Space x Firepower coincidence,
     * map-edge pinched) plus scalar envelope & cardinal glyph radii on periodic / 10 Hz TSFC ticks so 60 Hz
     * {@link TsfcWarroomRenderer} rendering is strictly read-only keyframe interpolation with zero {@code Math.pow}.
     */
    public static void computeDirectionalConvergenceEnvelope(CombatEngineAPI engine, DivisionState div) {
        if (div == null) return;
        int nDirs = DivisionState.TIME_DIRECTIONS;
        boolean isStationBastion = isStationBastionDivision(div);
        float baseFirepowerR = Math.max(420f, div.avgEngageRange);
        float safeT = Math.max(180f, div.effectiveTimeRadius);
        float safeS = Math.max(240f, div.spaceDominatedRadius);
        div.convergenceEnvelopeRadius = isStationBastion
                ? (float) (Math.pow(safeS, 0.58) * Math.pow(baseFirepowerR, 0.42))
                : (float) (Math.pow(safeT, 0.36) * Math.pow(safeS, 0.38) * Math.pow(baseFirepowerR, 0.26));

        float peakDirFp = baseFirepowerR;
        if (div.directionalSpaceInitialized) {
            for (int k = 0; k < nDirs; k++) {
                float fk = div.directionalFirepowerRadii[k];
                if (fk > peakDirFp) peakDirFp = fk;
            }
        }
        float minCardinal = Float.MAX_VALUE;
        for (int s = 0; s < nDirs; s++) {
            float tR = div.directionalTimeInitialized ? div.directionalTimeRadii[s] : Math.max(200f, div.effectiveTimeRadius);
            float sR = div.directionalSpaceInitialized ? div.directionalSpaceDominatedRadii[s] : Math.max(300f, div.spaceDominatedRadius);
            float fR = (div.directionalSpaceInitialized && div.directionalFirepowerRadii[s] > 100f)
                    ? div.directionalFirepowerRadii[s]
                    : baseFirepowerR;
            float clampedT = Math.max(150f, tR);
            float clampedS = Math.max(200f, sR);
            float clampedF = Math.max(180f, fR);
            float fpAlignment = clampVal(0.72f + 0.34f * (clampedF / Math.max(350f, peakDirFp)), 0.76f, 1.06f);
            float worldR = isStationBastion
                    ? (float) (Math.pow(clampedS, 0.58) * Math.pow(clampedF, 0.42)) * fpAlignment
                    : (float) (Math.pow(clampedT, 0.36) * Math.pow(clampedS, 0.38) * Math.pow(clampedF, 0.26)) * fpAlignment;
            if (div.centroid != null) {
                float angleDeg = s * (360f / nDirs);
                float cos = CombatPhysicsProfile.fastCosDeg(angleDeg);
                float sin = CombatPhysicsProfile.fastSinDeg(angleDeg);
                float edgeDist = computeDirectionalBoundaryClearance(engine, div.centroid, cos, sin, 110f);
                worldR = pinchRadiusByBoundary(worldR, edgeDist);
            }
            div.directionalConvergenceRadii[s] = worldR;
            if ((s % 6) == 0 && worldR < minCardinal) {
                minCardinal = worldR;
            }
        }
        div.convergenceMinCardinalRadius = (minCardinal < Float.MAX_VALUE) ? minCardinal : div.convergenceEnvelopeRadius;
        div.directionalConvergenceInitialized = true;
    }

    public static float getDirectionalSpaceInnerRadius(DivisionState div, float worldAngleDeg) {
        if (div == null) return 0f;
        if (!div.directionalSpaceInitialized) {
            return Math.max(100f, div.spaceInnerRadius);
        }
        return sampleDirectionalDivisionArray(div.directionalSpaceInnerRadii, worldAngleDeg);
    }

    public static float getDirectionalSpaceDominatedRadius(DivisionState div, float worldAngleDeg) {
        if (div == null) return 0f;
        if (!div.directionalSpaceInitialized) {
            return Math.max(200f, div.spaceDominatedRadius);
        }
        return sampleDirectionalDivisionArray(div.directionalSpaceDominatedRadii, worldAngleDeg);
    }

    public static float getDirectionalSpacePotentialRadius(DivisionState div, float worldAngleDeg) {
        if (div == null) return 0f;
        if (!div.directionalSpaceInitialized) {
            return Math.max(300f, div.spacePotentialRadius);
        }
        return sampleDirectionalDivisionArray(div.directionalSpacePotentialRadii, worldAngleDeg);
    }

    static float sampleDirectionalDivisionArray(float[] arr, float worldAngleDeg) {
        int nDirs = DivisionState.TIME_DIRECTIONS;
        float norm = normalizeAngle360(worldAngleDeg);
        float exactIdx = norm / (360f / nDirs);
        int i0 = ((int) Math.floor(exactIdx)) % nDirs;
        int i1 = (i0 + 1) % nDirs;
        float frac = exactIdx - (float) Math.floor(exactIdx);
        float w = 0.5f * (1.0f - (float) Math.cos(frac * Math.PI));
        return arr[i0] * (1.0f - w) + arr[i1] * w;
    }

    public static float getMapHalfWidth(CombatEngineAPI engine) {
        if (engine == null || engine.getMapWidth() <= 100f) return 9000f;
        return engine.getMapWidth() * 0.5f;
    }

    public static float getMapHalfHeight(CombatEngineAPI engine) {
        if (engine == null || engine.getMapHeight() <= 100f) return 9000f;
        return engine.getMapHeight() * 0.5f;
    }

    /**
     * Exact ray distance from {@code pos} along unit direction {@code (ux, uy)} to the combat map boundary
     * (inset by {@code margin}).
     */
    public static float computeDirectionalBoundaryClearance(
            CombatEngineAPI engine,
            Vector2f pos,
            float ux,
            float uy,
            float margin) {
        if (pos == null) return 99999f;
        if (engine == null) {
            try {
                engine = Global.getCombatEngine();
            } catch (Throwable ignored) {
            }
        }
        float halfW = Math.max(1200f, getMapHalfWidth(engine) - margin);
        float halfH = Math.max(1200f, getMapHalfHeight(engine) - margin);
        float rightWall = Math.max(halfW, pos.x + 250f);
        float leftWall = Math.min(-halfW, pos.x - 250f);
        float topWall = Math.max(halfH, pos.y + 250f);
        float botWall = Math.min(-halfH, pos.y - 250f);
        float tx = 99999f;
        if (ux > 1e-4f) {
            tx = (rightWall - pos.x) / ux;
        } else if (ux < -1e-4f) {
            tx = (leftWall - pos.x) / ux;
        }
        float ty = 99999f;
        if (uy > 1e-4f) {
            ty = (topWall - pos.y) / uy;
        } else if (uy < -1e-4f) {
            ty = (botWall - pos.y) / uy;
        }
        return Math.max(120f, Math.min(tx, ty));
    }

    /**
     * Smoothly pinches an unconstrained radius {@code radius} against directional map-edge clearance {@code edgeClearance}
     * so Time, Space, Firepower, and Convergence envelopes compress organically against the map walls and never spill past.
     */
    public static float pinchRadiusByBoundary(float radius, float edgeClearance) {
        if (radius <= 1f) return 0f;
        if (edgeClearance >= radius * 1.35f) return radius;
        float effEdge = Math.max(35f, edgeClearance);
        float scaledR = radius * 0.82f;
        float softPinch = (radius * effEdge) / (float) Math.sqrt(scaledR * scaledR + effEdge * effEdge);
        return Math.min(effEdge, softPinch);
    }

    /**
     * Returns [0..1] measuring how strongly {@code pos} is pinched against the nearest map edge or corner
     * relative to {@code referenceRadius}.
     */
    public static float computeEdgeProximityPinch(CombatEngineAPI engine, Vector2f pos, float referenceRadius) {
        if (pos == null) return 0f;
        float halfW = getMapHalfWidth(engine);
        float halfH = getMapHalfHeight(engine);
        float clearX = Math.max(0f, halfW - Math.abs(pos.x));
        float clearY = Math.max(0f, halfH - Math.abs(pos.y));
        float ref = Math.max(900f, referenceRadius * 0.85f);
        float pinchX = clearX < ref ? (1.0f - clearX / ref) : 0f;
        float pinchY = clearY < ref ? (1.0f - clearY / ref) : 0f;
        // Corner pinch is stronger than a single edge pinch because two orthogonal escape axes are blocked
        return clampVal(Math.max(pinchX, pinchY) + 0.45f * Math.min(pinchX, pinchY), 0f, 1.0f);
    }

    /**
     * Evaluates the tactical value of map edges at candidate station {@code cand} (Item D):
     *   - When outnumbered / defensive ({@code defensivePosture == true}), anchoring with a map edge behind our division
     *     (at 850u..2100u clearance, with the enemy inward toward the map center) is a SAFE ZONE because the map edge
     *     blocks rear flanking/encirclement and allows a balled-up fleet to concentrate fire in a narrow forward arc!
     *   - Conversely, getting wedged between an enemy division and a map edge on the offensive (< 850u from the wall
     *     or with the enemy blocking our inward escape) is heavily penalized.
     */
    public static float evaluateMapEdgeStationScore(
            CombatEngineAPI engine,
            DivisionState myDiv,
            Vector2f enemyFocusPos,
            Vector2f cand,
            boolean defensivePosture) {
        if (cand == null) return 0f;
        float halfW = getMapHalfWidth(engine);
        float halfH = getMapHalfHeight(engine);
        float clearX = halfW - Math.abs(cand.x);
        float clearY = halfH - Math.abs(cand.y);
        float minClear = Math.min(clearX, clearY);

        float enemyMinClear = 9999f;
        float eLen = 0f;
        if (enemyFocusPos != null) {
            float eClearX = halfW - Math.abs(enemyFocusPos.x);
            float eClearY = halfH - Math.abs(enemyFocusPos.y);
            enemyMinClear = Math.min(eClearX, eClearY);
            float edx = enemyFocusPos.x - cand.x;
            float edy = enemyFocusPos.y - cand.y;
            eLen = (float) Math.sqrt(edx * edx + edy * edy);
        }
        boolean enemyPinnedNearEdge = enemyMinClear < 1400f;
        float hardFloor = enemyPinnedNearEdge ? 360f : 650f;

        // Hard safety margin: allow closing to 360u when hunting an enemy pinned near the map boundary
        if (minClear < hardFloor) {
            return -(hardFloor - minClear) * 1.15f;
        }
        if (minClear > 2400f) {
            return 0f;
        }

        // Outward normal pointing toward the nearest map wall
        float wallNx = 0f;
        float wallNy = 0f;
        if (clearX < clearY) {
            wallNx = cand.x >= 0f ? 1f : -1f;
        } else {
            wallNy = cand.y >= 0f ? 1f : -1f;
        }

        float enemyDotWall = 0f;
        if (enemyFocusPos != null && eLen > 1f) {
            float edx = enemyFocusPos.x - cand.x;
            float edy = enemyFocusPos.y - cand.y;
            // Negative when enemy is toward map center and the map wall is BEHIND our candidate station
            enemyDotWall = (edx * wallNx + edy * wallNy) / eLen;
        }

        if (defensivePosture && enemyDotWall <= -0.20f) {
            // Safe defensive bastion zone: back to the map edge (900u..2000u clearance), facing inward toward the attacker!
            float sweetSpot = 1.0f - Math.abs(minClear - 1350f) / 1050f;
            return Math.max(0f, sweetSpot) * (-enemyDotWall) * 260f;
        }

        // When the target enemy itself is pinned near the map edge (enemyPinnedNearEdge), do NOT repel our station
        // 1,350u inward away from the enemy; instead reward stations that press the cornered enemy at gun range!
        if (enemyPinnedNearEdge) {
            float safeEdgeFloor = Math.max(380f, enemyMinClear - 180f);
            if (minClear < safeEdgeFloor) {
                return -(safeEdgeFloor - minClear) * 0.45f;
            }
            if (enemyDotWall >= -0.15f && eLen >= 420f && eLen <= 920f) {
                return 135f;
            }
            return 0f;
        }

        // If enemy is between us and the map center (enemyDotWall > 0.15f) or we are flanking into a tight wall gap (< 1250u),
        // penalize getting pinched against the map edge!
        if (minClear < 1350f) {
            float trapFactor = (1350f - minClear) / 700f;
            float trappedByEnemyMult = (enemyDotWall < -0.15f) ? 1.35f : 0.75f;
            return -trapFactor * 195f * trappedByEnemyMult;
        }
        return 0f;
    }

    /**
     * Smoothly samples a division's directional Time radius (in world units) at any world angle {@code worldAngleDeg}
     * (0 = East/+X, 90 = North/+Y, 180 = West/-X, 270 = South/-Y).
     */
    public static float getDirectionalTimeRadius(DivisionState div, float worldAngleDeg) {
        if (div == null || isStationBastionDivision(div)) return 0f;
        if (!div.directionalTimeInitialized) {
            return Math.max(100f, div.effectiveTimeRadius > 1f ? div.effectiveTimeRadius : div.freeTimeRadius);
        }
        int nDirs = DivisionState.TIME_DIRECTIONS;
        float norm = normalizeAngle360(worldAngleDeg);
        float exactIdx = norm / (360f / nDirs);
        int i0 = ((int) Math.floor(exactIdx)) % nDirs;
        int i1 = (i0 + 1) % nDirs;
        float frac = exactIdx - (float) Math.floor(exactIdx);
        // Cosine-smoothed interpolation between adjacent 15-deg sectors
        float w = 0.5f * (1.0f - (float) Math.cos(frac * Math.PI));
        return div.directionalTimeRadii[i0] * (1.0f - w) + div.directionalTimeRadii[i1] * w;
    }

    /**
     * Evaluates net Space control (Friendly Space dominance minus Enemy Space dominance) at any point P(x, y).
     * Positive values indicate Friendly Safe/Dominated Space; negative values indicate Enemy Dominated/Dangerous Space.
     */
    public static float evaluateNetSpaceControlAtPoint(
            CombatEngineAPI engine,
            int observerSide,
            Vector2f point,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup) {
        if (point == null) return 0f;
        float friendlySpace = 0f;
        float enemySpace = 0f;
        if (myGroup != null) {
            List<DivisionState> friendlyUnits = collectPeerDivisionsAndStations(engine, myGroup, true);
            for (int di = 0, dn = friendlyUnits.size(); di < dn; di++) {
                DivisionState d = friendlyUnits.get(di);
                if (d == null || !d.isAbleCombatEffective()) continue;
                float dist = distance(point, d.centroid);
                float bearing = (float) Math.toDegrees(Math.atan2(point.y - d.centroid.y, point.x - d.centroid.x));
                float inR = Math.max(220f, getDirectionalSpaceInnerRadius(d, bearing));
                float domR = Math.max(inR + 120f, getDirectionalSpaceDominatedRadius(d, bearing));
                float potR = Math.max(domR + 120f, getDirectionalSpacePotentialRadius(d, bearing));
                if (dist < potR) {
                    float w = (dist <= inR) ? 1.0f
                            : (dist <= domR
                            ? (0.55f + 0.45f * (1f - (dist - inR) / Math.max(100f, domR - inR)))
                            : (0.55f * (1f - (dist - domR) / Math.max(100f, potR - domR))));
                    friendlySpace += Math.max(2f, d.spaceDominanceWeight) * Math.max(0f, w);
                }
                // Airborne Strike Craft squadrons project permeable sortie Space at their squadron location.
                // Per Task F: Because warships can physically move right through strike craft (no ship-to-ship
                // collision blocking), strike craft have NO solid inner hull-exclusion core (inR = 0) and exert
                // a permeable harassment/screening Space field (smoothly tapering from center to 720u) rather than
                // a solid hull-blocking zone.
                for (ShipAPI s : d.getAliveMembers()) {
                    List<com.fs.starfarer.api.combat.FighterWingAPI> wings = s.getAllWings();
                    if (wings == null) continue;
                    for (com.fs.starfarer.api.combat.FighterWingAPI wing : wings) {
                        ShipAPI wLead = resolveAliveWingLeader(wing);
                        if (wLead == null || distance(wLead.getLocation(), d.centroid) <= 260f) continue;
                        float wDist = distance(point, wLead.getLocation());
                        if (wDist < 720f) {
                            float ww = 0.55f * (1.0f - (wDist / 720f));
                            friendlySpace += 2.2f * Math.max(0f, ww);
                        }
                    }
                }
            }
        }
        if (enemyGroup != null) {
            List<DivisionState> enemyUnits = collectPeerDivisionsAndStations(engine, enemyGroup, observerSide == 1);
            for (int ei = 0, en = enemyUnits.size(); ei < en; ei++) {
                DivisionState e = enemyUnits.get(ei);
                if (e == null || !e.isCombatEffective()) continue;
                boolean eVisible = OtcAI.isDivisionVisibleToSide(engine, observerSide, e);
                Vector2f ePos = null;
                if (eVisible) {
                    ePos = OtcAI.getVisibleCentroidForSide(engine, observerSide, e);
                    float dist = distance(point, ePos);
                    float bearing = (float) Math.toDegrees(Math.atan2(point.y - ePos.y, point.x - ePos.x));
                    float inR = Math.max(220f, getDirectionalSpaceInnerRadius(e, bearing));
                    float domR = Math.max(inR + 120f, getDirectionalSpaceDominatedRadius(e, bearing));
                    float potR = Math.max(domR + 120f, getDirectionalSpacePotentialRadius(e, bearing));
                    float domW = Math.max(2f, e.spaceDominanceWeight);
                    if (dist < potR) {
                        float w = (dist <= inR) ? 1.0f
                                : (dist <= domR
                                ? (0.55f + 0.45f * (1f - (dist - inR) / Math.max(100f, domR - inR)))
                                : (0.55f * (1f - (dist - domR) / Math.max(100f, potR - domR))));
                        enemySpace += domW * Math.max(0f, w);
                    }
                }
                // Enemy airborne Strike Craft squadrons also project permeable harassment Space at their squadron location
                // even if their parent carrier division is hidden in Fog of War.
                List<ShipAPI> eMembers = e.members;
                for (int si = 0, sn = eMembers.size(); si < sn; si++) {
                    ShipAPI s = eMembers.get(si);
                    if (s == null || !s.isAlive() || s.isHulk() || s.isExpired()) continue;
                    List<com.fs.starfarer.api.combat.FighterWingAPI> wings = s.getAllWings();
                    if (wings == null) continue;
                    for (int wi = 0, wn = wings.size(); wi < wn; wi++) {
                        com.fs.starfarer.api.combat.FighterWingAPI wing = wings.get(wi);
                        ShipAPI wLead = resolveAliveWingLeader(wing);
                        if (wLead == null || wLead.getLocation() == null
                                || !OtcAI.isShipVisibleToSide(engine, observerSide, wLead)) {
                            continue;
                        }
                        if (eVisible && ePos != null && distance(wLead.getLocation(), ePos) <= 260f) continue;
                        float wDist = distance(point, wLead.getLocation());
                        if (wDist < 720f) {
                            float ww = 0.55f * (1.0f - (wDist / 720f));
                            enemySpace += 2.2f * Math.max(0f, ww);
                        }
                    }
                }
            }
        }
        return friendlySpace - enemySpace;
    }

    public static ShipAPI resolveAliveWingLeader(com.fs.starfarer.api.combat.FighterWingAPI wing) {
        if (wing == null) return null;
        ShipAPI lead = wing.getLeader();
        if (lead != null && lead.isAlive() && !lead.isHulk() && !lead.isExpired()) {
            return lead;
        }
        List<ShipAPI> members = wing.getWingMembers();
        if (members != null) {
            for (ShipAPI fm : members) {
                if (fm != null && fm.isAlive() && !fm.isHulk() && !fm.isExpired()) {
                    return fm;
                }
            }
        }
        return null;
    }

    /**
     * Resolves the live center-of-mass centroid of an airborne Strike Craft squadron ({@link com.fs.starfarer.api.combat.FighterWingAPI})
     * across all alive squadron members, rejecting any lone replacement straggler > 520u from the core formation
     * so the Firepower, Time, Space, and Convergence overlays follow the whole squadron rather than a single fighter.
     */
    public static Vector2f resolveSquadronLiveCentroid(
            com.fs.starfarer.api.combat.FighterWingAPI wing,
            ShipAPI fallbackShip,
            Vector2f out) {
        if (out == null) {
            out = new Vector2f(0f, 0f);
        }
        if (wing != null) {
            List<ShipAPI> members = wing.getWingMembers();
            if (members != null && !members.isEmpty()) {
                float sumX = 0f;
                float sumY = 0f;
                int count = 0;
                for (int i = 0, n = members.size(); i < n; i++) {
                    ShipAPI fm = members.get(i);
                    if (fm != null && fm.isAlive() && !fm.isHulk() && !fm.isExpired() && fm.getLocation() != null) {
                        sumX += fm.getLocation().x;
                        sumY += fm.getLocation().y;
                        count++;
                    }
                }
                if (count == 1) {
                    out.set(sumX, sumY);
                    return out;
                } else if (count >= 2) {
                    float meanX = sumX / count;
                    float meanY = sumY / count;
                    if (count >= 3) {
                        float coreSumX = 0f;
                        float coreSumY = 0f;
                        int coreCount = 0;
                        for (int i = 0, n = members.size(); i < n; i++) {
                            ShipAPI fm = members.get(i);
                            if (fm != null && fm.isAlive() && !fm.isHulk() && !fm.isExpired() && fm.getLocation() != null) {
                                float dx = fm.getLocation().x - meanX;
                                float dy = fm.getLocation().y - meanY;
                                if (dx * dx + dy * dy <= 520f * 520f) {
                                    coreSumX += fm.getLocation().x;
                                    coreSumY += fm.getLocation().y;
                                    coreCount++;
                                }
                            }
                        }
                        if (coreCount >= 2) {
                            out.set(coreSumX / coreCount, coreSumY / coreCount);
                            return out;
                        }
                    }
                    out.set(meanX, meanY);
                    return out;
                }
            }
            ShipAPI lead = resolveAliveWingLeader(wing);
            if (lead != null && lead.getLocation() != null) {
                out.set(lead.getLocation());
                return out;
            }
        }
        if (fallbackShip != null && fallbackShip.getLocation() != null) {
            out.set(fallbackShip.getLocation());
        } else {
            out.set(0f, 0f);
        }
        return out;
    }

    /**
     * Computes the live formation spread radius of an airborne Strike Craft squadron around its centroid
     * so its Firepower Rose base and range contours envelop the entire squadron footprint.
     */
    public static float computeSquadronSpreadRadius(
            com.fs.starfarer.api.combat.FighterWingAPI wing,
            Vector2f squadronCentroid) {
        if (wing == null || squadronCentroid == null) return 0f;
        List<ShipAPI> members = wing.getWingMembers();
        if (members == null || members.isEmpty()) return 0f;
        float sumSq = 0f;
        float maxDist = 0f;
        float sumColRad = 0f;
        int coreCount = 0;
        for (int i = 0, n = members.size(); i < n; i++) {
            ShipAPI fm = members.get(i);
            if (fm == null || !fm.isAlive() || fm.isHulk() || fm.isExpired() || fm.getLocation() == null) continue;
            float dx = fm.getLocation().x - squadronCentroid.x;
            float dy = fm.getLocation().y - squadronCentroid.y;
            float distSq = dx * dx + dy * dy;
            if (distSq <= 540f * 540f) {
                float dist = (float) Math.sqrt(distSq);
                sumSq += distSq;
                if (dist > maxDist) maxDist = dist;
                sumColRad += Math.max(18f, fm.getCollisionRadius());
                coreCount++;
            }
        }
        if (coreCount <= 1) return 0f;
        float rms = (float) Math.sqrt(sumSq / coreCount);
        float avgCol = sumColRad / coreCount;
        float spread = Math.max(rms * 1.15f, maxDist * 0.85f) + avgCol * 0.55f;
        return clampVal(spread, 0f, 360f);
    }

    /**
     * Resolves the circular mean heading (in degrees [0, 360)) of all alive strike craft in a squadron.
     */
    public static float resolveSquadronMeanFacingDeg(
            com.fs.starfarer.api.combat.FighterWingAPI wing,
            ShipAPI fallbackShip) {
        if (wing != null) {
            List<ShipAPI> members = wing.getWingMembers();
            if (members != null && !members.isEmpty()) {
                float sumCos = 0f;
                float sumSin = 0f;
                int count = 0;
                for (int i = 0, n = members.size(); i < n; i++) {
                    ShipAPI fm = members.get(i);
                    if (fm != null && fm.isAlive() && !fm.isHulk() && !fm.isExpired()) {
                        double rad = Math.toRadians(fm.getFacing());
                        sumCos += (float) Math.cos(rad);
                        sumSin += (float) Math.sin(rad);
                        count++;
                    }
                }
                if (count > 0 && (Math.abs(sumCos) > 1e-4f || Math.abs(sumSin) > 1e-4f)) {
                    return normalizeAngle360((float) Math.toDegrees(Math.atan2(sumSin, sumCos)));
                }
            }
            ShipAPI lead = resolveAliveWingLeader(wing);
            if (lead != null) {
                return normalizeAngle360(lead.getFacing());
            }
        }
        return fallbackShip != null ? normalizeAngle360(fallbackShip.getFacing()) : 0f;
    }

    /**
     * Synthesizes Time, Space, and Firepower into a single non-linear Phase-Space Convergence score
     * for an AI / Alpha-Core commander evaluating an enemy division target:
     *  - Rather than adding Time + Space + Firepower linearly, computes the multiplicative coincidence of:
     *      (1) Reachability within myDiv's effectiveTimeRadius (can we project force before the window closes?),
     *      (2) Target's Space isolation & pinned state (high enemy engagementLevel + low friendlySpaceSupport = Weak Point),
     *      (3) Multi-division orthogonal crossfire synchronization (sibling divisions converging at 65-125 deg),
     *      (4) Target's flux/shield collapse vulnerability.
     */
    public static float computeConvergenceTargetScore(
            CombatEngineAPI engine,
            DivisionState myDiv,
            DivisionState enemyDiv,
            BattleGroupState myGroup) {
        if (myDiv == null || enemyDiv == null || !enemyDiv.isCombatEffective()) return 0f;
        Vector2f ePos = OtcAI.getVisibleCentroidForSide(engine, myDiv.side, enemyDiv);
        float dist = distance(myDiv.centroid, ePos);

        // 1. Temporal Reachability Coincidence (how cleanly myDiv's directional effectiveTimeRadius + weapon/strike-craft reach covers ePos)
        float bearingToEnemy = (float) Math.toDegrees(Math.atan2(ePos.y - myDiv.centroid.y, ePos.x - myDiv.centroid.x));
        float dirTimeReach = getDirectionalTimeRadius(myDiv, bearingToEnemy);
        float strikeCraftReachBonus = myDiv.hasCarrierCapability ? 650f : 0f;
        float reachHorizon = Math.max(900f, dirTimeReach + myDiv.avgEngageRange * 0.75f + strikeCraftReachBonus);
        float timeCoincidence = clampVal(1.35f - (dist / Math.max(600f, reachHorizon)), 0.15f, 1.35f);

        // 2. Target Pinning, Map-Edge Compression & Space Seam Vulnerability (Items D, E, F)
        //    Flankers, light forces, and carriers strongly exploit Weak Point seams and avoid Strongpoints (1.44 vs 0.74),
        //    whereas our own Battleship / Line Cruiser battle-line anvils exist to engage and fix the enemy main body
        //    head-on (1.16 vs 0.94) rather than turning away from enemy Capitals/Cruisers to chase screens!
        float enemyEdgePinch = computeEdgeProximityPinch(engine, ePos, enemyDiv.freeTimeRadius);
        float enemyPinnedBonus = 1.0f + enemyDiv.engagementLevel * 0.85f + enemyEdgePinch * 0.35f;
        boolean myDivIsBattleAnvil = (myDiv.archetype != null && myDiv.archetype.isLineAnvilArchetype())
                || (myGroup != null && myDiv == myGroup.mainEffortDivision);
        float seamVulnerability = myDivIsBattleAnvil
                ? (enemyDiv.isWeakPoint ? 1.16f : (enemyDiv.isStrongpoint ? 0.94f : 1.04f))
                : (enemyDiv.isWeakPoint ? 1.44f : (enemyDiv.isStrongpoint ? 0.74f : 1.06f));
        if (myDiv.hasCarrierCapability && !enemyDiv.isScreenCapable) {
            seamVulnerability *= 1.22f;
        }
        // Discount retreating ("unable") enemy divisions while able enemy divisions remain on the field
        float unableTargetMult = 1.0f;
        if (enemyDiv.isUnableDivision || enemyDiv.retreatingFraction >= 0.5f) {
            unableTargetMult = (myGroup != null && myGroup.currentPhase == DivisionModel.BattlePhase.GENERAL_CHASE) ? 0.85f : 0.35f;
        }

        // 3. Firepower / Flux Collapse Multiplier & Division Isolation (Defeat in Detail)
        float fluxCollapseMult = 1.0f + enemyDiv.avgFluxLevel * 1.90f + (1.0f - enemyDiv.avgHullLevel) * 1.25f;
        if (enemyDiv.stationKeepingRatio > 1.45f) {
            fluxCollapseMult *= 1.55f;
        }
        float blindSpot = evaluateBlindSpotAdvantage(engine, myDiv.side, enemyDiv, myDiv.centroid);

        // 4. Multi-Division Phase-Locked Orthogonal Convergence & Time-of-Arrival (delta-tau) Sync (C2, C3):
        //    Reward true 55-125 deg L-shaped / U-shaped crossfire bearings AND simultaneous arrival timing!
        float pincerSynergy = 1.0f;
        if (myGroup != null) {
            if (enemyDiv == myGroup.primaryThreatEnemyDivision) {
                pincerSynergy += 0.28f;
            }
            float myEffSpd = Math.max(45f, myDiv.weightedTimeSpeed * Math.max(0.25f, myDiv.timeFreedomFactor));
            float myEngageReach = myDiv.avgEngageRange * 0.85f + (myDiv.hasCarrierCapability ? 550f : 0f);
            float myTau = Math.max(0f, dist - myEngageReach) / myEffSpd;
            float myBearing = (float) Math.toDegrees(Math.atan2(myDiv.centroid.y - ePos.y, myDiv.centroid.x - ePos.x));
            for (DivisionState peer : myGroup.divisions) {
                if (peer == null || peer == myDiv || !peer.isAbleCombatEffective()) continue;
                if (peer.targetEnemyDivision == enemyDiv || peer == myGroup.mainEffortDivision) {
                    float peerDist = distance(peer.centroid, ePos);
                    float peerEffSpd = Math.max(45f, peer.weightedTimeSpeed * Math.max(0.25f, peer.timeFreedomFactor));
                    float peerReach = peer.avgEngageRange * 0.85f + (peer.hasCarrierCapability ? 550f : 0f);
                    float peerTau = Math.max(0f, peerDist - peerReach) / peerEffSpd;
                    // A guide participates in every candidate's score. Missing timing means
                    // no coordination bonus, not a veto on every visible target (C2-INV-44).
                    if (!Float.isFinite(myTau) || !Float.isFinite(peerTau)) {
                        DivisionCombatLog.logContactRecovery(engine, myDiv, Float.isFinite(myTau) ? peer : myDiv,
                                "skipping invalid arrival estimate for");
                        continue;
                    }
                    float tauSkew = Math.abs(myTau - peerTau);
                    float arrivalSync = clampVal(1.22f - tauSkew * 0.065f, 0.55f, 1.22f);

                    float peerBearing = (float) Math.toDegrees(Math.atan2(peer.centroid.y - ePos.y, peer.centroid.x - ePos.x));
                    float angDiff = Math.abs(shortestAngleDiffDeg(myBearing, peerBearing));
                    float angleBonus;
                    if (angDiff >= 55f && angDiff <= 125f) {
                        angleBonus = 0.44f; // True orthogonal L-cordon / U-cordon crossfire
                    } else if (angDiff >= 24f && angDiff < 55f) {
                        angleBonus = 0.28f; // Oblique converging wing
                    } else if (angDiff > 125f) {
                        angleBonus = 0.24f; // Opposing hammer-and-anvil pincer
                    } else {
                        angleBonus = 0.08f; // Narrow lane-stacked bearing
                    }
                    float peerMassScale = Math.min(1.15f, Math.max(0.35f, peer.getLiveTsfPower() / 26f));
                    pincerSynergy += angleBonus * arrivalSync * peerMassScale;
                }
            }
        }

        // Multiplicative phase-space product with bounded FP base so Weak Points & high-flux targets are prioritized (C1).
        // Monotonic Reachability Gate: targets inside our directional Time + weapon/sortie horizon score up to 2.7x higher
        // than unreachable rearward divisions 3,200u away!
        float reachabilityGate = 0.38f + timeCoincidence * 0.68f;
        float visFp = OtcAI.getVisibleTsfPowerForSide(engine, myDiv.side, enemyDiv);
        DivisionArchetype myArch = myDiv.archetype;
        DivisionArchetype enemyArch = enemyDiv.archetype;
        boolean enemyIsLightScreen = visFp < 22f
                && enemyDiv.avgMaxSpeed >= CombatPhysicsProfile.scaleVanillaSpeedThreshold(engine, 130f)
                && enemyArch != null
                && enemyArch.isLightSkirmisherArchetype();
        boolean enemyIsLightDdScreenVsCapital = myArch != null
                && myArch.isBattleshipArchetype()
                && visFp < 24f
                && enemyArch != null
                && enemyArch.isDestroyerArchetype();
        boolean myDivIsMainLineOrCarrier = myArch != null
                && (myArch.isHeavyLineArchetype() || myArch.isPhaseArchetype() || myArch.isCarrierArchetype());
        float skirmisherScreenMult = (enemyDiv.avgFluxLevel < 0.72f)
                ? ((enemyIsLightScreen && myDivIsMainLineOrCarrier) ? 0.42f : (enemyIsLightDdScreenVsCapital ? 0.62f : 1.0f))
                : 1.0f;
        float baseValue = Math.min(520f, 125f + visFp * 6.2f) + blindSpot * 0.95f;
        return baseValue * enemyPinnedBonus * seamVulnerability * fluxCollapseMult
                * Math.min(2.05f, pincerSynergy) * unableTargetMult * reachabilityGate * skirmisherScreenMult;
    }

    /**
     * Shared Human C2 target-scoring modifier combining directional Time reachability and Space Weak Point / Strongpoint
     * seam valuation, scaled by target mass for non-flankers so battleline Cruiser/Capital divisions do not chase light screens.
     */
    public static float computeHumanDirectionalSeamBonus(
            DivisionState myDiv,
            DivisionState enemyDiv,
            Vector2f enemyVisPos,
            float dist,
            float visFp,
            float reachWeight,
            float weakPointBonus,
            float flankerStrongpointPenalty,
            float lineStrongpointPenalty) {
        if (myDiv == null || enemyDiv == null || enemyVisPos == null) return 0f;
        float seamScale = myDiv.isFastFlanker ? 1.0f : Math.max(0.22f, Math.min(1.0f, visFp / 26f));
        float bearingToEnemy = (float) Math.toDegrees(Math.atan2(
                enemyVisPos.y - myDiv.centroid.y,
                enemyVisPos.x - myDiv.centroid.x));
        float dirTimeReach = getDirectionalTimeRadius(myDiv, bearingToEnemy);
        float dirFreedom = Math.max(0.15f, Math.min(1.05f, dirTimeReach / Math.max(250f, myDiv.freeTimeRadius)));
        float bonus = 0f;
        if (dist <= dirTimeReach + myDiv.avgEngageRange) {
            bonus += reachWeight * dirFreedom * seamScale;
        }
        if (enemyDiv.isWeakPoint) {
            bonus += weakPointBonus * seamScale;
        } else if (enemyDiv.isStrongpoint) {
            bonus -= (myDiv.isFastFlanker ? flankerStrongpointPenalty : lineStrongpointPenalty);
        }
        return bonus;
    }

    /**
     * Spec 01 C2-INV-15 & Spec 02 SC-INV-10: Evaluates directional + umbrella PD & Hybrid anti-air/anti-missile
     * saturation around {@code targetEnemyDiv} as seen from {@code attackerRefPos}.
     * Combines visible member {@link ShipFirepowerRose} directional PD/Hybrid power along the approach bearing
     * with reach bonuses, discounted when hulls are overloaded/venting or high-flux.
     */
    public static float evaluateEnemyDivisionAntiAirSaturation(
            CombatEngineAPI engine,
            int observerSide,
            DivisionState targetEnemyDiv,
            Vector2f attackerRefPos) {
        if (targetEnemyDiv == null) return 0f;
        float aaScore = 0f;
        List<ShipAPI> visMembers = targetEnemyDiv.getAliveMembers();
        for (int i = 0; i < visMembers.size(); i++) {
            ShipAPI s = visMembers.get(i);
            if (s == null || s.getLocation() == null || !OtcAI.isShipVisibleToSide(engine, observerSide, s)) continue;
            ShipFirepowerRose rose = getShipRose(s);
            if (rose == null || !rose.initialized) continue;
            if (s.getFluxTracker() != null && s.getFluxTracker().isOverloadedOrVenting()) continue;
            float bearFromEnemy = (attackerRefPos != null)
                    ? normalizeAngle360(CombatPhysicsProfile.fastAtan2Deg(
                            attackerRefPos.y - s.getLocation().y, attackerRefPos.x - s.getLocation().x))
                    : rose.smoothedFacingDeg;
            float dirPd = rose.samplePdAtWorldAngle(bearFromEnemy);
            float dirHyb = rose.sampleHybridAtWorldAngle(bearFromEnemy);
            float reachBonus = Math.max(0f, Math.max(rose.maxPdRange, rose.maxHybridRange) - 550f) * 0.08f;
            float fluxDisc = (s.getFluxTracker() != null)
                    ? clampVal(1.05f - 0.55f * s.getFluxTracker().getFluxLevel(), 0.45f, 1.0f)
                    : 1.0f;
            aaScore += (dirPd * 0.90f + dirHyb * 1.15f + reachBonus) * fluxDisc;
        }
        return aaScore;
    }

    /**
     * Phase-locked station optimizer used when Convergence decision-making is active (non-human fleets or
     * Alpha Core-commanded flagships):
     *  - Evaluates candidate points against predicted target position at arrival time (t + tau),
     *  - Maximizes orthogonal crossfire angle (75-115 deg) with sibling friendly divisions engaging the same target,
     *  - Exploits enemy weapon-arc blind spots while staying outside secondary enemy divisions' inner Space cores.
     */
    public static void optimizeConvergenceStation(
            CombatEngineAPI engine,
            DivisionState myDiv,
            DivisionState targetEnemyDiv,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup,
            Vector2f arcCenter,
            Vector2f preferredPos,
            float maxArcSweepDeg,
            Vector2f outStation) {

        if (myDiv == null || arcCenter == null || preferredPos == null) {
            if (outStation != null && preferredPos != null) outStation.set(preferredPos);
            return;
        }
        if (myGroup == null) {
            myGroup = resolveActiveGroupContainingDivision(myDiv);
        }
        if (enemyGroup == null) {
            enemyGroup = resolvePreferredOpposingGroupForSide(myDiv.side);
        }
        // Spec 01 C2-INV-15: Anchor Convergence station optimization on bounded velocity-extrapolated
        // convergenceFocalPoint when targetEnemyDiv is actively translating (>= 28 su/s).
        Vector2f effArcCenter = arcCenter;
        Vector2f effPreferredPos = preferredPos;
        if (targetEnemyDiv != null && targetEnemyDiv.velocity != null) {
            float tgtSpeed = (float) Math.hypot(targetEnemyDiv.velocity.x, targetEnemyDiv.velocity.y);
            if (tgtSpeed >= 28f
                    && (Math.abs(myDiv.convergenceFocalPoint.x) > 1f || Math.abs(myDiv.convergenceFocalPoint.y) > 1f)
                    && (targetEnemyDiv == myDiv.targetEnemyDivision
                    || (myGroup != null && targetEnemyDiv == myGroup.primaryThreatEnemyDivision))) {
                float rScaleLead = CombatPhysicsProfile.getWeaponRangeScale(engine);
                float fdx = myDiv.convergenceFocalPoint.x - arcCenter.x;
                float fdy = myDiv.convergenceFocalPoint.y - arcCenter.y;
                float fLen = (float) Math.hypot(fdx, fdy);
                if (fLen > 12f && fLen <= 980f * rScaleLead) {
                    float maxLead = 320f * rScaleLead;
                    float blendLen = Math.min(maxLead, fLen * 0.38f);
                    float lx = (fdx / fLen) * blendLen;
                    float ly = (fdy / fLen) * blendLen;
                    effArcCenter = new Vector2f(arcCenter.x + lx, arcCenter.y + ly);
                    effPreferredPos = new Vector2f(preferredPos.x + lx, preferredPos.y + ly);
                }
            }
        }

        float dx = effPreferredPos.x - effArcCenter.x;
        float dy = effPreferredPos.y - effArcCenter.y;
        float radius = (float) Math.sqrt(dx * dx + dy * dy);
        if (radius < 150f) {
            outStation.set(effPreferredPos);
            return;
        }

        int activePeerCount = 0;
        if (myGroup != null) {
            for (DivisionState peer : myGroup.divisions) {
                if (peer != null && peer != myDiv && peer.isAbleCombatEffective() && !peer.archetype.isCarrierArchetype()) {
                    activePeerCount++;
                }
            }
        }
        boolean multiWingCordon = activePeerCount >= 2;
        boolean missileStandoffDiv = myDiv.hasMissileStrikeCapability
                && ((myDiv.archetype != null && myDiv.archetype.isMissileArchetype())
                || myDiv.primaryMissileLoadoutRatio >= 0.45f
                || myDiv.currentIntent == DivisionModel.DivisionIntentType.TOT_MISSILE_STRIKE
                || myDiv.currentIntent == DivisionModel.DivisionIntentType.HARASSING_MISSILE_ATTACK);

        float baseAngleDeg = CombatPhysicsProfile.fastAtan2Deg(dy, dx);
        float shieldArc = computeDivisionAvgShieldArc(myDiv);
        int numSamples = 9;
        float halfSamples = (numSamples - 1) * 0.5f;
        boolean hasPrevStation = (myDiv.stationPoint.x != 0f || myDiv.stationPoint.y != 0f);

        // Spec 01 C2-INV-37: Never early-exit on low local danger — always evaluate crossfire synergy,
        // blind-spot advantage, and net space across the arc and publish the preferred Convergence bearing hint
        // for DivisionCommanderAI.negotiateDivisionFrontage.
        float bestScore = -Float.MAX_VALUE;
        float bestX = effPreferredPos.x;
        float bestY = effPreferredPos.y;
        float bestAngleDeg = baseAngleDeg;
        Vector2f cand = new Vector2f();

        for (int i = 0; i < numSamples; i++) {
            float offsetFraction = (halfSamples > 0f) ? ((i - halfSamples) / halfSamples) : 0f;
            float angleDeg = baseAngleDeg + offsetFraction * maxArcSweepDeg;
            float candX = effArcCenter.x + CombatPhysicsProfile.fastCosDeg(angleDeg) * radius;
            float candY = effArcCenter.y + CombatPhysicsProfile.fastSinDeg(angleDeg) * radius;
            cand.set(candX, candY);

            PointFirepowerEval fpEval = evaluatePoint(engine, myDiv.side, cand, shieldArc);
            float blindSpot = (targetEnemyDiv != null)
                    ? evaluateBlindSpotAdvantage(engine, myDiv.side, targetEnemyDiv, cand)
                    : 0f;
            float netSpace = evaluateNetSpaceControlAtPoint(engine, myDiv.side, cand, myGroup, enemyGroup);

            // Reward fleet-scale-adaptive crossfire bearings relative to sibling divisions targeting targetEnemyDiv:
            //  - With 3+ active combat divisions (multiWingCordon), form true 50-112 deg orthogonal L/U-cordons;
            //  - With only 2 combat divisions (activePeerCount == 1), peak at cohesive 28-66 deg oblique crossfire
            //    and penalize sep > 76 deg so a lone wing division never isolates itself behind enemy lines!
            float crossfireSynergy = 0f;
            if (myGroup != null && targetEnemyDiv != null) {
                for (DivisionState peer : myGroup.divisions) {
                    if (peer == null || peer == myDiv || !peer.isCombatEffective()) continue;
                    if (peer.targetEnemyDivision == targetEnemyDiv || peer == myGroup.mainEffortDivision) {
                        float peerAng = CombatPhysicsProfile.fastAtan2Deg(
                                peer.centroid.y - effArcCenter.y, peer.centroid.x - effArcCenter.x);
                        float sep = Math.abs(shortestAngleDiffDeg(angleDeg, peerAng));
                        crossfireSynergy += scorePeerCrossfireSeparation(sep, myDiv.localForceRatio, multiWingCordon);
                    }
                }
            }

            // Time reachability: prefer stations inside myDiv's directional effectiveTimeRadius
            float distFromDiv = distance(cand, myDiv.centroid);
            float bearingFromDiv = CombatPhysicsProfile.fastAtan2Deg(
                    cand.y - myDiv.centroid.y, cand.x - myDiv.centroid.x);
            float dirTimeR = getDirectionalTimeRadius(myDiv, bearingFromDiv);
            float timePenalty = (distFromDiv <= dirTimeR)
                    ? (distFromDiv * 0.05f)
                    : (dirTimeR * 0.05f + (distFromDiv - dirTimeR) * 0.22f);

            boolean defensivePosture = (myGroup != null && myGroup.forceRatio < 0.85f) || myDiv.localForceRatio < 0.82f;
            float edgeTacticalScore = evaluateMapEdgeStationScore(engine, myDiv, effArcCenter, cand, defensivePosture);

            float score = blindSpot * 1.45f
                    + crossfireSynergy
                    + netSpace * 1.65f
                    + fpEval.friendlyShortDot * 0.12f
                    + edgeTacticalScore
                    - fpEval.effectiveDanger * 0.65f
                    - fpEval.cordonIndex * 640f
                    - timePenalty * 0.65f
                    - Math.abs(offsetFraction) * 160f;
            if (missileStandoffDiv) {
                score -= fpEval.incomingPd * 0.28f + fpEval.incomingHybrid * 0.24f;
            }
            if (myDiv.avgFluxLevel >= 0.40f || myDiv.maxMemberFluxLevel >= 0.60f) {
                score -= fpEval.incomingAlpha * 0.45f;
            }

            if (hasPrevStation) {
                score -= distance(cand, myDiv.stationPoint) * 0.14f;
            }

            if (score > bestScore) {
                bestScore = score;
                bestX = candX;
                bestY = candY;
                bestAngleDeg = angleDeg;
            }
        }

        outStation.set(bestX, bestY);
        if (targetEnemyDiv != null && targetEnemyDiv.id != null) {
            float rdx = bestX - arcCenter.x;
            float rdy = bestY - arcCenter.y;
            float hintDeg = (rdx * rdx + rdy * rdy > 1f)
                    ? normalizeAngle360(CombatPhysicsProfile.fastAtan2Deg(rdy, rdx))
                    : normalizeAngle360(bestAngleDeg);
            myDiv.preferredConvergenceBearingTargetId = targetEnemyDiv.id;
            myDiv.preferredConvergenceBearingDeg = hintDeg;
            myDiv.preferredConvergenceBearingTime = (engine != null) ? engine.getTotalElapsedTime(false) : 0f;
        }
    }

    private static float smoothstepLerp(float a, float b, float t) {
        float u = clampVal(t, 0f, 1f);
        float s = u * u * (3f - 2f * u);
        return a + (b - a) * s;
    }

    private static float scorePeerCrossfireSeparation(float sep, float localForceRatio, boolean multiWingCordon) {
        if (multiWingCordon) {
            if (sep <= 12f) return -140f;
            if (sep <= 50f) return smoothstepLerp(-140f, 205f, (sep - 12f) / 38f);
            if (sep <= 85f) return smoothstepLerp(205f, 245f, (sep - 50f) / 35f);
            if (sep <= 115f) return smoothstepLerp(245f, 195f, (sep - 85f) / 30f);
            float highTarget = (localForceRatio < 1.15f) ? -64f : 85f;
            if (sep <= 140f) return smoothstepLerp(195f, highTarget, (sep - 115f) / 25f);
            return (localForceRatio < 1.15f)
                    ? (highTarget - (sep - 140f) * 4.0f)
                    : smoothstepLerp(85f, 45f, (sep - 140f) / 40f);
        }
        if (sep <= 10f) return -120f;
        if (sep <= 45f) return smoothstepLerp(-120f, 225f, (sep - 10f) / 35f);
        if (sep <= 64f) return smoothstepLerp(225f, 185f, (sep - 45f) / 19f);
        if (sep <= 84f) return smoothstepLerp(185f, -45f, (sep - 64f) / 20f);
        return -45f - (sep - 84f) * 4.5f;
    }

    static float clampVal(float v, float min, float max) {
        return Math.max(min, Math.min(max, v));
    }

    // =========================================================================
    // Battle Screen / Command View Window State Guards & Input/Rendering
    // =========================================================================

    /**
     * Returns true when the combat engine is running a Refit Simulator session
     * (Campaign Simulator or Mission Simulator). Simulator battles intentionally keep
     * 100% default vanilla UI and do not instantiate divisions (placeholder for future support).
     */
    public static boolean isSimulationEngine(CombatEngineAPI engine) {
        if (engine == null) return false;
        try {
            return engine.isSimulation() || engine.isInCampaignSim() || engine.isInMissionSim();
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * Returns true ONLY when the engine belongs to an active non-simulation combat battle (CombatState),
     * and false on the Main Menu background battle (TitleScreenState / GameState.TITLE), Campaign,
     * or Refit Simulator (isSimulation / isInCampaignSim / isInMissionSim).
     */
    public static boolean isRealCombatEngine(CombatEngineAPI engine) {
        if (engine == null || isSimulationEngine(engine)) return false;
        try {
            com.fs.starfarer.api.GameState state = Global.getCurrentState();
            if (state != null && state != com.fs.starfarer.api.GameState.COMBAT) {
                return false;
            }
        } catch (Throwable ignored) {
        }
        com.fs.starfarer.api.combat.CombatUIAPI ui = engine.getCombatUI();
        if (ui != null) {
            String clsName = ui.getClass().getName();
            if (clsName.contains("TitleScreenState")) {
                return false;
            }
            if (!"com.fs.starfarer.combat.CombatState".equals(clsName) && !clsName.contains("$Proxy")) {
                return false;
            }
            return true;
        }
        // In the live game (Global.getSettings() != null), a real battle always has a CombatState UI;
        // in headless SimArena unit tests, Global.getSettings() is null and ui is null.
        return Global.getSettings() == null;
    }

    /**
     * Returns true ONLY when the Command View Window (Tab tactical map) is actively open
     * inside a real battle (never on the Main Menu TitleScreenState, pre-battle deployment
     * dialog, or live arcade piloting HUD).
     */
    public static boolean isCommandViewWindowActive(CombatEngineAPI engine) {
        if (!isRealCombatEngine(engine)) return false;
        com.fs.starfarer.api.combat.CombatUIAPI ui = engine.getCombatUI();
        if (ui == null) return false;
        if (!ui.isShowingCommandUI() || ui.getCommandUIOpacity() <= 0.05f) {
            return false;
        }
        return true;
    }











    // =========================================================================
    // Math & Weapon Helpers
    // =========================================================================

    static boolean isUsableCombatWeapon(WeaponAPI w) {
        if (w == null || w.isDecorative()) return false;
        WeaponType type = w.getType();
        return type != WeaponType.DECORATIVE
                && type != WeaponType.LAUNCH_BAY
                && type != WeaponType.SYSTEM
                && type != WeaponType.STATION_MODULE;
    }

    static float weaponSizeWeight(WeaponSize size) {
        if (size == null) return 1f;
        switch (size) {
            case LARGE:
                return 7f;
            case MEDIUM:
                return 3f;
            case SMALL:
            default:
                return 1f;
        }
    }

    static float blendAsymmetric(float current, float target, float alphaRise, float alphaFall) {
        float a = (target >= current) ? alphaRise : alphaFall;
        return current + (target - current) * a;
    }

    public static float normalizeAngle360(float deg) {
        float a = deg % 360f;
        if (a < 0f) a += 360f;
        return a;
    }

    public static float shortestAngleDiffDeg(float fromDeg, float toDeg) {
        float diff = (toDeg - fromDeg) % 360f;
        if (diff > 180f) diff -= 360f;
        if (diff < -180f) diff += 360f;
        return diff;
    }

    static float distance(Vector2f a, Vector2f b) {
        float dx = a.x - b.x;
        float dy = a.y - b.y;
        return (float) Math.sqrt(dx * dx + dy * dy);
    }

    // =========================================================================
    // Voidstrike Instantiation, Multi-Division Merging & Lifecycle Tracking
    // (Delegated to VoidstrikeCoordinator & DivisionOtcCommandManager)
    // =========================================================================

    public static void updateConvergenceCommandStates(CombatEngineAPI engine, BattleGroupState group) {
        DivisionOtcCommandManager.updateConvergenceCommandStates(engine, group);
    }

    public static void updateVoidstrikes(
            CombatEngineAPI engine,
            BattleGroupState playerGroup,
            BattleGroupState alliedGroup,
            BattleGroupState enemyGroup,
            float now) {
        VoidstrikeCoordinator.updateVoidstrikes(engine, playerGroup, alliedGroup, enemyGroup, now);
    }

    public static List<VoidstrikeCoordinator.VoidstrikeRecord> getActiveVoidstrikes() {
        return VoidstrikeCoordinator.getActiveVoidstrikes();
    }




    private static float computeWeaponBaseAntiShipScore(WeaponAPI w) {
        FireClassification fc = classifyWeaponFire(w);
        float antiShipWeight = (fc == FireClassification.POINT_DEFENSE) ? 0.18f
                : (fc == FireClassification.HYBRID ? 0.85f : 1.0f);
        boolean isStrike = w.hasAIHint(AIHints.STRIKE);
        DerivedWeaponStatsAPI d = w.getDerivedStats();
        float dps;
        float burst;
        if (d != null && (d.getDps() > 0f || d.getBurstDamage() > 0f || d.getSustainedDps() > 0f)) {
            burst = Math.max(d.getBurstDamage(), d.getDamagePerShot());
            dps = Math.max(d.getSustainedDps(), d.getDps() * 0.75f);
            if (dps <= 1f && burst > 0f) {
                dps = burst / Math.max(1f, w.getCooldown());
            }
        } else {
            float szW = weaponSizeWeight(resolveEffectiveWeaponSize(w));
            burst = szW * 150f * (isStrike ? 2.0f : 1.0f);
            dps = szW * 85f * (isStrike ? 1.2f : 1.0f);
        }
        return (dps * 0.70f + (burst / 4.0f) * 0.30f) * antiShipWeight;
    }
}
