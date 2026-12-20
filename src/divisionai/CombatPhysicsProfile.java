package divisionai;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.SettingsAPI;
import com.fs.starfarer.api.combat.AutofireAIPlugin;
import com.fs.starfarer.api.combat.CombatEngineAPI;
import com.fs.starfarer.api.combat.DamageType;
import com.fs.starfarer.api.combat.FighterWingAPI;
import com.fs.starfarer.api.combat.MissileAPI;
import com.fs.starfarer.api.combat.MutableShipStatsAPI;
import com.fs.starfarer.api.combat.ShieldAPI;
import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.api.combat.ShipHullSpecAPI;
import com.fs.starfarer.api.combat.WeaponAPI;
import com.fs.starfarer.api.combat.WeaponAPI.AIHints;
import com.fs.starfarer.api.combat.WeaponAPI.WeaponType;
import com.fs.starfarer.api.combat.WeaponGroupAPI;
import com.fs.starfarer.api.combat.listeners.DamageDealtModifier;
import com.fs.starfarer.api.loading.FighterWingSpecAPI;
import com.fs.starfarer.api.loading.WeaponSpecAPI;
import org.lwjgl.util.vector.Vector2f;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Generic, mod-agnostic physics and combat-envelope analyzer.
 *
 * <p>Measures the active combat environment from live {@link WeaponSpecAPI}, {@link FighterWingSpecAPI},
 * {@link ShipAPI}, {@link ShipHullSpecAPI}, and {@link CombatEngineAPI} telemetry rather than hardcoding
 * vanilla range/speed/radius constants:
 * <ul>
 *   <li>Resolves to exact {@code 1.0f} identity when specs and kinematics fall within vanilla envelopes,
 *       preserving 100% parity on vanilla Starsector and standard ship/faction packs.</li>
 *   <li>Smoothly adapts standoff ceilings, weapon short/long classification, T-S-F-C range horizons,
 *       physical hull spacing vs. broadphase {@code collisionRadius} inflation, Newtonian braking
 *       horizons, friendly-fire clearance, beam distance dropoff, Voidstrike speeds, and map leashes
 *       under extreme combat overhauls (such as Better Combat, Realistic Combat, or custom configs).</li>
 * </ul>
 */
public final class CombatPhysicsProfile {

    /** Vanilla reference medians and baselines. */
    public static final float VANILLA_DIRECT_GUN_MEDIAN_RANGE = 700f;
    public static final float VANILLA_FIGHTER_ENGAGE_RANGE = 4000f;
    public static final float VANILLA_REFERENCE_MAP_SPAN = 18000f;
    public static final float VANILLA_MAX_STOPPING_DIST_THRESHOLD = 420f;
    public static final float VANILLA_MAX_STOPPING_TIME_THRESHOLD = 4.2f;

    // Global spec-environment cache (computed lazily from SettingsAPI specs + bcomSettings.json / LunaSettings)
    private static boolean globalSpecInitialized = false;
    private static SettingsAPI cachedSettingsRef = null;
    private static float cachedGlobalGunRangeScale = 1.0f;
    private static float cachedGlobalMissileRangeScale = 1.0f;
    private static float cachedGlobalFighterRangeScale = 1.0f;
    private static float cachedGlobalShipBoundsScale = 1.0f;
    private static float cachedGlobalSightScale = 1.0f;
    private static float cachedGlobalMapScale = 1.0f;
    private static float cachedGlobalShortGunCeiling = 650f;
    private static float cachedGlobalHybridCloseCeiling = 700f;
    private static float cachedGlobalLongGunFloor = 900f;
    private static boolean cachedGlobalBeamDropoffEnabled = false;
    private static float cachedBeamDropoffOffset = 0.30f;
    private static float cachedBeamDropoffExp = 1.20f;
    private static float cachedBeamDropoffMult = 1.00f;

    // Deterministic global-multiplier test override for headless unit tests
    private static boolean testGlobalScaleOverrideActive = false;
    private static float testGlobalGunScale = 1.0f;
    private static float testGlobalMissileScale = 1.0f;
    private static float testGlobalFighterScale = 1.0f;
    private static float testGlobalBoundsScale = 1.0f;
    private static float testGlobalMapScale = 1.0f;

    // Live per-battle scale cache (updated O(N) at most once per C2 tick)
    private static CombatEngineAPI cachedCombatEngine = null;
    private static float cachedCombatEvalTime = -999f;
    private static int cachedCombatShipCount = -1;
    private static float cachedLiveWeaponRangeScale = 1.0f;
    private static float cachedLiveFighterRangeScale = 1.0f;
    private static float cachedLiveMapScale = 1.0f;
    private static float cachedLiveMaxFighterSpeedCeiling = 320f;

    // Per-ship listener, weapon-reach & combat-bearing caches (cleared automatically by WeakHashMap)
    private static final WeakHashMap<ShipAPI, Boolean> SHIP_BEAM_DROPOFF_LISTENER_CACHE = new WeakHashMap<>();
    private static final WeakHashMap<ShipAPI, float[]> SHIP_MAX_GUN_REACH_CACHE = new WeakHashMap<>();
    private static final WeakHashMap<ShipAPI, float[]> SHIP_COMBAT_BEARING_CACHE = new WeakHashMap<>();
    private static final WeakHashMap<ShipAPI, float[]> SHIP_DIRECT_THREAT_CACHE = new WeakHashMap<>();
    private static final WeakHashMap<ShipAPI, CachedShipWeaponGroups> SHIP_WEAPON_GROUPS_CACHE = new WeakHashMap<>();

    private static final class CachedShipWeaponGroups {
        final WeaponGroupAPI[] groups;
        final WeaponAPI[][] groupWeapons;
        float refreshTime;

        CachedShipWeaponGroups(WeaponGroupAPI[] groups, WeaponAPI[][] groupWeapons, float refreshTime) {
            this.groups = groups;
            this.groupWeapons = groupWeapons;
            this.refreshTime = refreshTime;
        }
    }

    // Deterministic test override for headless unit tests
    private static Boolean testBeamDropoffOverride = null;
    private static float testBeamDropoffOffset = 0.30f;
    private static float testBeamDropoffExp = 1.20f;
    private static float testBeamDropoffMult = 1.00f;

    // Per-frame flat primitive obstacle snapshot (eliminates O(ships * weapons * ships) nested loops
    // and keeps every method small/flat so experimental Shenandoah-IU + VectorReboxing C2 flags never segfault)
    private static CombatEngineAPI lastObsEngine = null;
    private static float lastObsElapsed = -999f;
    private static int lastObsRawListSize = -1;
    private static int obsCount = 0;
    private static ShipAPI[] obsShips = new ShipAPI[128];
    private static ShipAPI[] obsParents = new ShipAPI[128];
    private static int[] obsOwners = new int[128];
    private static boolean[] obsIsHulk = new boolean[128];
    private static boolean[] obsOverloadedOrVenting = new boolean[128];
    private static float[] obsX = new float[128];
    private static float[] obsY = new float[128];
    private static float[] obsVx = new float[128];
    private static float[] obsVy = new float[128];
    private static float[] obsHullR = new float[128];
    private static float[] obsShieldR = new float[128];
    private static float[] obsMaxGunReach = new float[128];

    // Per-frame flat primitive armed-missile snapshot (for O(missiles) ShipCaptainAI incoming-salvo defense)
    private static CombatEngineAPI lastMisEngine = null;
    private static float lastMisElapsed = -999f;
    private static int misCount = 0;
    private static int[] misOwners = new int[256];
    private static boolean[] misGuided = new boolean[256];
    private static float[] misX = new float[256];
    private static float[] misY = new float[256];
    private static float[] misVx = new float[256];
    private static float[] misVy = new float[256];
    private static float[] misDmg = new float[256];

    // 4096-entry fast degree trig & 257-entry unit power LUTs:
    // Eliminates HotSpot C2 CallLeafNoFP -> ProjNode -> ConvD2FNode graphs (Math.sin/cos/atan2/pow)
    // inside 60 Hz combat loops, preventing OpenJDK 17.0.10 Shenandoah-IU C2 barrier/PhaseIterGVN segfaults.
    private static final int TRIG_BITS = 12;
    private static final int TRIG_MASK = (1 << TRIG_BITS) - 1;
    private static final float DEG_TO_INDEX = (1 << TRIG_BITS) / 360.0f;
    private static final float[] SIN_TABLE = new float[1 << TRIG_BITS];
    private static float cachedPowLutExp = -1.0f;
    private static final float[] UNIT_POW_LUT = new float[257];

    static {
        for (int i = 0; i < (1 << TRIG_BITS); i++) {
            SIN_TABLE[i] = (float) StrictMath.sin((i * 2.0 * Math.PI) / (1 << TRIG_BITS));
        }
        rebuildUnitPowLut(1.20f);
    }

    private static void rebuildUnitPowLut(float exp) {
        cachedPowLutExp = exp;
        UNIT_POW_LUT[0] = 0f;
        UNIT_POW_LUT[256] = 1f;
        for (int i = 1; i < 256; i++) {
            UNIT_POW_LUT[i] = (float) StrictMath.pow(i / 256.0, exp);
        }
    }

    private static float fastUnitPow(float ratio, float exp) {
        if (ratio <= 0f) return 0f;
        if (ratio >= 1f) return 1f;
        if (Math.abs(exp - 1.0f) < 0.005f) return ratio;
        if (Math.abs(exp - cachedPowLutExp) > 0.002f) {
            rebuildUnitPowLut(exp);
        }
        float scaled = ratio * 256.0f;
        int idx = (int) scaled;
        if (idx >= 256) return 1f;
        float frac = scaled - idx;
        return UNIT_POW_LUT[idx] + (UNIT_POW_LUT[idx + 1] - UNIT_POW_LUT[idx]) * frac;
    }

    public static float fastSinDeg(float deg) {
        int idx = Math.round(deg * DEG_TO_INDEX) & TRIG_MASK;
        return SIN_TABLE[idx];
    }

    public static float fastCosDeg(float deg) {
        int idx = (Math.round(deg * DEG_TO_INDEX) + (1 << (TRIG_BITS - 2))) & TRIG_MASK;
        return SIN_TABLE[idx];
    }

    private CombatPhysicsProfile() {
    }

    public static void resetForNewBattle() {
        cachedCombatEngine = null;
        cachedCombatEvalTime = -999f;
        cachedCombatShipCount = -1;
        cachedLiveWeaponRangeScale = 1.0f;
        cachedLiveFighterRangeScale = 1.0f;
        cachedLiveMapScale = 1.0f;
        cachedLiveMaxFighterSpeedCeiling = 320f;
        SHIP_BEAM_DROPOFF_LISTENER_CACHE.clear();
        SHIP_MAX_GUN_REACH_CACHE.clear();
        SHIP_COMBAT_BEARING_CACHE.clear();
        SHIP_DIRECT_THREAT_CACHE.clear();
        SHIP_WEAPON_GROUPS_CACHE.clear();
        clearObstacleSnapshot();
        clearMissileSnapshot();
    }

    private static void clearMissileSnapshot() {
        misCount = 0;
        lastMisEngine = null;
        lastMisElapsed = -999f;
    }

    private static void clearObstacleSnapshot() {
        for (int i = 0; i < obsCount; i++) {
            obsShips[i] = null;
            obsParents[i] = null;
        }
        obsCount = 0;
        lastObsEngine = null;
        lastObsElapsed = -999f;
        lastObsRawListSize = -1;
    }

    public static void invalidateGlobalSpecCache() {
        globalSpecInitialized = false;
        cachedSettingsRef = null;
        resetForNewBattle();
    }

    public static void setTestBeamDropoffOverride(Boolean enabled, float offset, float exp, float mult) {
        testBeamDropoffOverride = enabled;
        testBeamDropoffOffset = offset;
        testBeamDropoffExp = exp;
        testBeamDropoffMult = mult;
        SHIP_BEAM_DROPOFF_LISTENER_CACHE.clear();
    }

    public static void setTestGlobalMultipliersOverride(
            boolean active,
            float gunScale,
            float missileScale,
            float fighterScale,
            float boundsScale,
            float mapScale) {
        testGlobalScaleOverrideActive = active;
        testGlobalGunScale = Math.max(1.0f, gunScale);
        testGlobalMissileScale = Math.max(1.0f, missileScale);
        testGlobalFighterScale = Math.max(1.0f, fighterScale);
        testGlobalBoundsScale = Math.max(1.0f, boundsScale);
        testGlobalMapScale = Math.max(1.0f, mapScale);
        resetForNewBattle();
        FactionFleetDoctrines.invalidateDoctrineCache();
    }

    // =========================================================================
    // 1. GLOBAL SPEC-ENVIRONMENT SCALING (Campaign UI, Auto-Assigner & Defaults)
    // =========================================================================

    private static boolean cachedGlobalSpeedOverhaulActive = false;
    private static float cachedShipTargetSpeed = 600f;
    private static float cachedShipSpeedFactor = 0.0f;
    private static float cachedShipSpeedMult = 1.0f;
    private static float cachedShipSpeedAdd = 0.0f;

    private static void ensureGlobalSpecsEvaluated() {
        SettingsAPI settings = null;
        try {
            settings = Global.getSettings();
        } catch (Throwable ignored) {
        }
        if (globalSpecInitialized && settings == cachedSettingsRef) {
            return;
        }
        globalSpecInitialized = true;
        cachedSettingsRef = settings;
        cachedGlobalGunRangeScale = 1.0f;
        cachedGlobalMissileRangeScale = 1.0f;
        cachedGlobalFighterRangeScale = 1.0f;
        cachedGlobalShipBoundsScale = 1.0f;
        cachedGlobalSightScale = 1.0f;
        cachedGlobalMapScale = 1.0f;
        cachedGlobalShortGunCeiling = 650f;
        cachedGlobalHybridCloseCeiling = 700f;
        cachedGlobalLongGunFloor = 900f;
        cachedGlobalBeamDropoffEnabled = false;
        cachedGlobalSpeedOverhaulActive = false;
        cachedShipTargetSpeed = 600f;
        cachedShipSpeedFactor = 0.0f;
        cachedShipSpeedMult = 1.0f;
        cachedShipSpeedAdd = 0.0f;
        cachedBeamDropoffOffset = 0.30f;
        cachedBeamDropoffExp = 1.20f;
        cachedBeamDropoffMult = 1.00f;

        if (settings == null) {
            return;
        }

        // 1a. Measure loaded non-PD ballistic/energy & missile WeaponSpec range distributions
        try {
            List<WeaponSpecAPI> allWeapons = settings.getAllWeaponSpecs();
            if (allWeapons != null && allWeapons.size() >= 12) {
                List<Float> directGunRanges = new ArrayList<>(allWeapons.size());
                List<Float> missileRanges = new ArrayList<>(allWeapons.size() / 2);
                for (int i = 0, n = allWeapons.size(); i < n; i++) {
                    WeaponSpecAPI ws = allWeapons.get(i);
                    if (ws == null) continue;
                    WeaponType wt = ws.getType();
                    float r = ws.getMaxRange();
                    if (r <= 150f || r > 40000f) continue;
                    Set<AIHints> hints = ws.getAIHints();
                    if (hints != null && (hints.contains(AIHints.PD_ONLY)
                            || (hints.contains(AIHints.PD) && !hints.contains(AIHints.PD_ALSO)))) {
                        continue;
                    }
                    if (wt == WeaponType.BALLISTIC || wt == WeaponType.ENERGY) {
                        if (r <= 25000f) {
                            directGunRanges.add(r);
                        }
                    } else if (wt == WeaponType.MISSILE) {
                        if (hints == null || !hints.contains(AIHints.BOMB)) {
                            missileRanges.add(r);
                        }
                    }
                }
                if (directGunRanges.size() >= 10) {
                    Collections.sort(directGunRanges);
                    int sz = directGunRanges.size();
                    float p25 = directGunRanges.get(Math.min(sz - 1, (int) (sz * 0.25f)));
                    float p50 = directGunRanges.get(sz / 2);
                    float p68 = directGunRanges.get(Math.min(sz - 1, (int) (sz * 0.68f)));
                    float rawScale = p50 / VANILLA_DIRECT_GUN_MEDIAN_RANGE;
                    if (rawScale > 1.28f) {
                        cachedGlobalGunRangeScale = clamp(rawScale, 1.0f, 6.0f);
                        cachedGlobalShortGunCeiling = Math.max(650f, p25);
                        cachedGlobalHybridCloseCeiling = Math.max(700f, p25 * 1.05f);
                        cachedGlobalLongGunFloor = Math.max(cachedGlobalShortGunCeiling + 180f, Math.max(900f, p68));
                    }
                }
                if (missileRanges.size() >= 8) {
                    Collections.sort(missileRanges);
                    float m50 = missileRanges.get(missileRanges.size() / 2);
                    float rawMisScale = m50 / 1500f;
                    if (rawMisScale > 1.28f) {
                        cachedGlobalMissileRangeScale = clamp(rawMisScale, 1.0f, 6.0f);
                    }
                }
            }
        } catch (Throwable ignored) {
        }

        // 1b. Measure loaded non-support FighterWingSpec engagement range distribution
        try {
            List<FighterWingSpecAPI> allWings = settings.getAllFighterWingSpecs();
            if (allWings != null && allWings.size() >= 6) {
                List<Float> wingRanges = new ArrayList<>(allWings.size());
                for (int i = 0, n = allWings.size(); i < n; i++) {
                    FighterWingSpecAPI fw = allWings.get(i);
                    if (fw == null || fw.isSupport() || fw.hasTag("auto_escort")) continue;
                    float wr = fw.getRange();
                    if (wr > 400f && wr < 100000f) {
                        wingRanges.add(wr);
                    }
                }
                if (wingRanges.size() >= 4) {
                    Collections.sort(wingRanges);
                    float medWing = wingRanges.get(wingRanges.size() / 2);
                    float rawWingScale = medWing / VANILLA_FIGHTER_ENGAGE_RANGE;
                    if (rawWingScale > 1.25f) {
                        cachedGlobalFighterRangeScale = clamp(rawWingScale, 1.0f, 8.0f);
                    }
                }
            }
        } catch (Throwable ignored) {
        }

        // 1c. Read Better Combat (bcomSettings.json + optional LunaLib override) multipliers & beam dropoff curve
        try {
            if (settings.getModManager() != null && settings.getModManager().isModEnabled("bcom")) {
                Object bcomJson = JsonReflectBridge.loadMergedModJson("data/config/bcomSettings.json", "bcom");
                boolean useLuna = false;
                try {
                    if (settings.getModManager().isModEnabled("lunalib")) {
                        Boolean lEn = lunalib.lunaSettings.LunaSettings.getBoolean("bcom", "LUNALIB_SETTINGS_ENABLED");
                        useLuna = Boolean.TRUE.equals(lEn);
                    }
                } catch (Throwable ignored) {
                }
                if (bcomJson != null || useLuna) {
                    boolean dropFeat = readBcomBool(bcomJson, useLuna, "beamDamageDropoffFeature", "ENABLE_BEAM_DROPOFF", false);
                    if (dropFeat) {
                        cachedGlobalBeamDropoffEnabled = true;
                        cachedBeamDropoffOffset = clamp(
                                readBcomFloat(bcomJson, useLuna, "beamDropoffOffset", "BEAM_DROPOFF_OFFSET", 0.30f), 0.0f, 0.95f);
                        cachedBeamDropoffExp = clamp(
                                readBcomFloat(bcomJson, useLuna, "beamDropoffExp", "BEAM_DROPOFF_EXP", 1.20f), 0.1f, 5.0f);
                        cachedBeamDropoffMult = clamp(
                                readBcomFloat(bcomJson, useLuna, "beamDropoffMult", "BEAM_DROPOFF_MULT", 1.00f), 0.05f, 4.0f);
                    }
                    if (readBcomBool(bcomJson, useLuna, "weaponRangeFeature", "ENABLE_WEAPON_RANGE", false)) {
                        float wExp = readBcomFloat(bcomJson, useLuna, "weaponRangeExponent", "WEAPON_RANGE_EXPONENT", 1.0f);
                        float wMult = readBcomFloat(bcomJson, useLuna, "weaponRangeMultiplier", "WEAPON_RANGE_MULT", 1.0f);
                        float wAdd = readBcomFloat(bcomJson, useLuna, "weaponRangeAddition", "WEAPON_RANGE_ADDITION", 0.0f);
                        float bcomMed = ((float) StrictMath.pow(VANILLA_DIRECT_GUN_MEDIAN_RANGE, wExp)) * wMult + wAdd;
                        float bcomGunScale = clamp(bcomMed / VANILLA_DIRECT_GUN_MEDIAN_RANGE, 1.0f, 6.0f);
                        if (bcomGunScale > cachedGlobalGunRangeScale) {
                            cachedGlobalGunRangeScale = bcomGunScale;
                            float bcomP25 = ((float) StrictMath.pow(550f, wExp)) * wMult + wAdd;
                            float bcomP68 = ((float) StrictMath.pow(850f, wExp)) * wMult + wAdd;
                            cachedGlobalShortGunCeiling = Math.max(cachedGlobalShortGunCeiling, bcomP25);
                            cachedGlobalHybridCloseCeiling = Math.max(cachedGlobalHybridCloseCeiling, bcomP25 * 1.05f);
                            cachedGlobalLongGunFloor = Math.max(cachedGlobalShortGunCeiling + 180f,
                                    Math.max(cachedGlobalLongGunFloor, bcomP68));
                        }
                    }
                    if (readBcomBool(bcomJson, useLuna, "missileRangeFeature", "ENABLE_MISSILE_RANGE", false)) {
                        float mMult = readBcomFloat(bcomJson, useLuna, "missileRangeMultiplierStat", "MISSILE_RANGE_MULT_STAT", 1.0f);
                        cachedGlobalMissileRangeScale = Math.max(cachedGlobalMissileRangeScale, clamp(mMult, 1.0f, 6.0f));
                    }
                    if (readBcomBool(bcomJson, useLuna, "fighterRangeFeature", "ENABLE_FIGHTER_RANGE", false)) {
                        float fMult = readBcomFloat(bcomJson, useLuna, "fighterRangeMultiplier", "FIGHTER_RANGE_MULT", 1.0f);
                        cachedGlobalFighterRangeScale = Math.max(cachedGlobalFighterRangeScale, clamp(fMult, 1.0f, 8.0f));
                    }
                    if (readBcomBool(bcomJson, useLuna, "shipBoundsFeature", "ENABLE_SHIP_BOUNDS", false)) {
                        float bMult = readBcomFloat(bcomJson, useLuna, "shipBoundsMultiplier", "SHIP_BOUNDS_MULT", 1.0f);
                        cachedGlobalShipBoundsScale = Math.max(cachedGlobalShipBoundsScale, clamp(bMult, 1.0f, 5.0f));
                    }
                    if (readBcomBool(bcomJson, useLuna, "sightFeature", "ENABLE_SIGHT", false)) {
                        float sMult = readBcomFloat(bcomJson, useLuna, "sightMult", "SIGHT_MULT", 1.0f);
                        cachedGlobalSightScale = Math.max(cachedGlobalSightScale, clamp(sMult, 1.0f, 6.0f));
                    }
                    if (readBcomBool(bcomJson, useLuna, "mapFeature", "ENABLE_MAP", false)) {
                        float mapMult = readBcomFloat(bcomJson, useLuna, "mapSizeFactor", "MAP_SIZE_FACTOR", 1.0f);
                        cachedGlobalMapScale = Math.max(cachedGlobalMapScale, clamp(mapMult, 1.0f, 6.0f));
                    }
                    if (readBcomBool(bcomJson, useLuna, "shipSpeedFeature", "ENABLE_SHIP_SPEED", false)) {
                        float sTarget = readBcomFloat(bcomJson, useLuna, "shipTargetSpeed", "SHIP_TARGET_SPEED", 600f);
                        float sFactor = readBcomFloat(bcomJson, useLuna, "shipSpeedFactor", "SHIP_SPEED", 0.4f);
                        float sMult = readBcomFloat(bcomJson, useLuna, "shipSpeedMult", "SHIP_SPEED_MULT", 1.0f);
                        float sAdd = readBcomFloat(bcomJson, useLuna, "shipSpeedAdd", "SHIP_SPEED_ADD", 0.0f);
                        if (sFactor > 0.05f || sMult > 1.15f || sAdd > 25f) {
                            cachedGlobalSpeedOverhaulActive = true;
                            cachedShipTargetSpeed = clamp(sTarget, 100f, 2000f);
                            cachedShipSpeedFactor = clamp(sFactor, 0.0f, 1.0f);
                            cachedShipSpeedMult = clamp(sMult, 0.2f, 5.0f);
                            cachedShipSpeedAdd = clamp(sAdd, -200f, 1000f);
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static boolean readBcomBool(Object bcomJson, boolean useLuna, String jsonKey, String lunaKey, boolean defVal) throws Throwable {
        if (useLuna) {
            try {
                Boolean b = lunalib.lunaSettings.LunaSettings.getBoolean("bcom", lunaKey);
                if (b != null) return b;
            } catch (Throwable ignored) {
            }
        }
        return bcomJson != null ? JsonReflectBridge.optBoolean(bcomJson, jsonKey, defVal) : defVal;
    }

    private static float readBcomFloat(Object bcomJson, boolean useLuna, String jsonKey, String lunaKey, float defVal) throws Throwable {
        if (useLuna) {
            try {
                Double d = lunalib.lunaSettings.LunaSettings.getDouble("bcom", lunaKey);
                if (d != null) return d.floatValue();
            } catch (Throwable ignored) {
            }
        }
        return bcomJson != null ? JsonReflectBridge.optFloat(bcomJson, jsonKey, defVal) : defVal;
    }

    public static float getGlobalWeaponRangeScale() {
        if (testGlobalScaleOverrideActive) return testGlobalGunScale;
        ensureGlobalSpecsEvaluated();
        return cachedGlobalGunRangeScale;
    }

    public static float getGlobalMissileRangeScale() {
        if (testGlobalScaleOverrideActive) return testGlobalMissileScale;
        ensureGlobalSpecsEvaluated();
        return cachedGlobalMissileRangeScale;
    }

    public static float getGlobalFighterRangeScale() {
        if (testGlobalScaleOverrideActive) return testGlobalFighterScale;
        ensureGlobalSpecsEvaluated();
        return cachedGlobalFighterRangeScale;
    }

    public static float getGlobalShipBoundsScale() {
        if (testGlobalScaleOverrideActive) return testGlobalBoundsScale;
        ensureGlobalSpecsEvaluated();
        return cachedGlobalShipBoundsScale;
    }

    public static float getGlobalSightScale() {
        if (testGlobalScaleOverrideActive) return Math.max(1.0f, testGlobalGunScale * 0.85f);
        ensureGlobalSpecsEvaluated();
        return cachedGlobalSightScale;
    }

    public static float getGlobalMapScale() {
        if (testGlobalScaleOverrideActive) return testGlobalMapScale;
        ensureGlobalSpecsEvaluated();
        return cachedGlobalMapScale;
    }

    public static boolean isGlobalScaledEnvironment() {
        return getGlobalWeaponRangeScale() > 1.18f
                || getGlobalShipBoundsScale() > 1.18f
                || getGlobalFighterRangeScale() > 1.22f;
    }

    /**
     * Returns true when Better Combat (with ship speed overhaul or scaled physics) is active so Naval Engine
     * Speed Governing defaults ON; returns false in 1.0x Vanilla Starsector where ships brake naturally.
     */
    public static boolean isSpeedGoverningEnvironment() {
        if (testGlobalScaleOverrideActive) {
            return isGlobalScaledEnvironment();
        }
        ensureGlobalSpecsEvaluated();
        return cachedGlobalSpeedOverhaulActive || isGlobalScaledEnvironment();
    }

    /**
     * Maps a 1.0x Vanilla ship speed threshold (e.g. {@code 105f} for fast flankers, {@code 130f} for light screens)
     * into the active combat physics environment. Preserves exact {@code vanillaSpeed} in 1.0x Vanilla Starsector and
     * in {@code SimArena} scenarios whose hulls use unscaled vanilla speeds, while mapping through Better Combat's
     * {@code shipSpeedFeature} compression curve when speed-overhauled hulls are active.
     */
    public static float scaleVanillaSpeedThreshold(CombatEngineAPI engine, float vanillaSpeed) {
        ensureGlobalSpecsEvaluated();
        if (cachedGlobalSpeedOverhaulActive) {
            float blended = vanillaSpeed * (1.0f - cachedShipSpeedFactor) + cachedShipTargetSpeed * cachedShipSpeedFactor;
            return Math.max(vanillaSpeed, blended * cachedShipSpeedMult + cachedShipSpeedAdd);
        }
        if (engine != null && engine.getShips() != null) {
            int nonFighterCount = 0;
            int overhauledSpeedCount = 0;
            List<ShipAPI> ships = engine.getShips();
            for (int i = 0, n = ships.size(); i < n && nonFighterCount < 24; i++) {
                ShipAPI s = ships.get(i);
                if (s == null || s.isFighter() || s.isHulk() || s.isStation() || s.isStationModule()) continue;
                nonFighterCount++;
                if (ShipCaptainAI.resolveUngovernedMaxSpeed(s) >= 215f) {
                    overhauledSpeedCount++;
                }
            }
            if (nonFighterCount >= 2 && overhauledSpeedCount * 2 >= nonFighterCount) {
                return vanillaSpeed * 0.60f + 600f * 0.40f;
            }
        }
        return vanillaSpeed;
    }

    /**
     * Multiplicative factor applied to vanilla intra-division {@code stationSpacing} defaults ({@code 1.0f} in vanilla).
     * Scales by flocking/helm turning clearance ({@code shipBoundsMultiplier}) and overlapping Point-Defense umbrellas
     * rather than full weapon range (~1.70x in Better Combat: ~1,150u Battleships, ~900u Cruisers, ~600u Frigates) so
     * adjacent hulls share overlapping Flak/PD bubbles and concentrate direct-fire salvos on a common target.
     */
    public static float getGlobalStationSpacingMult() {
        float wScale = getGlobalWeaponRangeScale();
        float bScale = getGlobalShipBoundsScale();
        if (wScale <= 1.18f && bScale <= 1.18f) {
            return 1.0f;
        }
        float helmClearanceScale = (bScale > 1.18f) ? (0.88f + 0.27f * bScale) : 1.0f;
        float pdUmbrellaScale = (wScale > 1.18f) ? (1.05f + 0.18f * wScale) : 1.0f;
        return clamp(Math.max(helmClearanceScale, pdUmbrellaScale), 1.0f, 2.50f);
    }

    /**
     * Multiplicative factor applied to vanilla inter-division {@code divisionInterval} defaults ({@code 1.0f} in vanilla).
     * Keeps neighboring gun divisions within mutual cross-fire support distance (~1.96x in Better Combat: ~2,950u
     * Battleships, ~2,050u Cruisers) without crowding maneuver lanes.
     */
    public static float getGlobalDivisionIntervalMult() {
        float wScale = getGlobalWeaponRangeScale();
        float bScale = getGlobalShipBoundsScale();
        if (wScale <= 1.18f && bScale <= 1.18f) {
            return 1.0f;
        }
        float helmIntervalScale = (bScale > 1.18f) ? (1.00f + 0.32f * bScale) : 1.0f;
        float crossFireIntervalScale = (wScale > 1.18f) ? (1.08f + 0.24f * wScale) : 1.0f;
        return clamp(Math.max(helmIntervalScale, crossFireIntervalScale), 1.0f, 3.00f);
    }

    /**
     * Multiplicative factor applied to vanilla doctrinal {@code standoffRange} defaults ({@code 1.0f} in vanilla).
     */
    public static float getGlobalStandoffMult(boolean carrierType, boolean missileType) {
        float wScale = getGlobalWeaponRangeScale();
        float mScale = getGlobalMissileRangeScale();
        float fScale = getGlobalFighterRangeScale();
        if (wScale <= 1.18f && mScale <= 1.18f && (!carrierType || fScale <= 1.22f)) {
            return 1.0f;
        }
        if (carrierType) {
            return clamp(Math.max(wScale * 1.10f, fScale * 0.80f), 1.0f, 6.0f);
        }
        if (missileType) {
            return clamp(Math.max(wScale, mScale), 1.0f, 5.5f);
        }
        return clamp(wScale, 1.0f, 5.5f);
    }

    public static float getMissileRangeScale(CombatEngineAPI engine) {
        float wScale = getWeaponRangeScale(engine);
        float mScale = getGlobalMissileRangeScale();
        if (wScale <= 1.18f && mScale <= 1.18f) {
            return 1.0f;
        }
        return clamp(Math.max(mScale, wScale * 0.85f), 1.0f, 6.0f);
    }

    public static float getShortWeaponRangeCeiling(float shipAvgWeaponRangeHint) {
        float gScale = getGlobalWeaponRangeScale();
        if (gScale > 1.01f) {
            return testGlobalScaleOverrideActive ? (650f * gScale * 0.90f) : cachedGlobalShortGunCeiling;
        }
        // Fallback for standalone unit/sim harnesses with scaled ship weapons without global SettingsAPI specs
        if (shipAvgWeaponRangeHint > 1650f) {
            float estScale = clamp(shipAvgWeaponRangeHint / 900f, 1.0f, 5.5f);
            return 650f * estScale;
        }
        return 650f;
    }

    public static float getHybridCloseWeaponRangeCeiling(float shipAvgWeaponRangeHint) {
        float gScale = getGlobalWeaponRangeScale();
        if (gScale > 1.01f) {
            return testGlobalScaleOverrideActive ? (700f * gScale * 0.90f) : cachedGlobalHybridCloseCeiling;
        }
        if (shipAvgWeaponRangeHint > 1650f) {
            float estScale = clamp(shipAvgWeaponRangeHint / 900f, 1.0f, 5.5f);
            return 700f * estScale;
        }
        return 700f;
    }

    public static float getLongWeaponRangeFloor(float shipAvgWeaponRangeHint) {
        float gScale = getGlobalWeaponRangeScale();
        if (gScale > 1.01f) {
            return testGlobalScaleOverrideActive ? (900f * gScale * 0.95f) : cachedGlobalLongGunFloor;
        }
        if (shipAvgWeaponRangeHint > 1650f) {
            float estScale = clamp(shipAvgWeaponRangeHint / 900f, 1.0f, 5.5f);
            return 900f * estScale;
        }
        return 900f;
    }

    // =========================================================================
    // 2. LIVE COMBAT SCALE TELEMETRY (Cached per C2 tick)
    // =========================================================================

    private static void ensureLiveCombatEvaluated(CombatEngineAPI engine) {
        ensureGlobalSpecsEvaluated();
        if (engine == null) {
            return;
        }
        float now = engine.getTotalElapsedTime(false);
        if (engine == cachedCombatEngine && now > 0f && Math.abs(now - cachedCombatEvalTime) < 0.45f) {
            return;
        }
        List<ShipAPI> ships = engine.getShips();
        int shipCount = (ships != null) ? ships.size() : 0;
        if (engine == cachedCombatEngine
                && shipCount == cachedCombatShipCount
                && Math.abs(now - cachedCombatEvalTime) < 0.45f) {
            return;
        }
        cachedCombatEngine = engine;
        cachedCombatShipCount = shipCount;
        cachedCombatEvalTime = now;

        // Map scale relative to 18,000u vanilla standard span (deadzone <= 1.22 -> 1.0f)
        float mapW = engine.getMapWidth();
        float mapH = engine.getMapHeight();
        float minSpan = (mapW > 0f && mapH > 0f) ? Math.min(mapW, mapH) : VANILLA_REFERENCE_MAP_SPAN;
        float rawMapScale = minSpan / VANILLA_REFERENCE_MAP_SPAN;
        cachedLiveMapScale = (rawMapScale > 1.22f) ? clamp(rawMapScale, 1.0f, 5.0f) : 1.0f;

        // Live deployed ship gun & fighter scale
        float sumMaxGunRange = 0f;
        int gunShipSamples = 0;
        float maxFighterEngageSeen = 0f;
        float maxFighterSpeedSeen = 320f;

        if (ships != null) {
            for (int i = 0; i < shipCount; i++) {
                ShipAPI s = ships.get(i);
                if (s == null || !s.isAlive() || s.isHulk()) continue;
                if (s.isFighter()) {
                    float fSpd = s.getMaxSpeed();
                    if (fSpd > maxFighterSpeedSeen) {
                        maxFighterSpeedSeen = Math.min(900f, fSpd);
                    }
                    continue;
                }
                List<WeaponAPI> weapons = s.getAllWeapons();
                if (weapons != null && !weapons.isEmpty()) {
                    float shipBestGun = 0f;
                    for (int wIdx = 0, wLen = weapons.size(); wIdx < wLen; wIdx++) {
                        WeaponAPI w = weapons.get(wIdx);
                        if (w == null || w.isDecorative()) continue;
                        WeaponType wt = w.getType();
                        if (wt != WeaponType.BALLISTIC && wt != WeaponType.ENERGY) continue;
                        if (w.hasAIHint(AIHints.PD_ONLY)
                                || (w.hasAIHint(AIHints.PD) && !w.hasAIHint(AIHints.PD_ALSO))) {
                            continue;
                        }
                        float wr = w.getRange();
                        if (wr > shipBestGun && wr < 25000f) {
                            shipBestGun = wr;
                        }
                    }
                    if (shipBestGun > 200f) {
                        sumMaxGunRange += shipBestGun;
                        gunShipSamples++;
                    }
                }
                List<FighterWingAPI> wings = s.getAllWings();
                if (wings != null && !wings.isEmpty()) {
                    for (int fIdx = 0, fLen = wings.size(); fIdx < fLen; fIdx++) {
                        FighterWingAPI fw = wings.get(fIdx);
                        if (fw == null || fw.getSpec() == null || fw.getSpec().isSupport()) continue;
                        float wr = VoidstrikeCoordinator.resolveEffectiveWingEngagementRange(s, fw);
                        if (wr > maxFighterEngageSeen && wr < 50000f) {
                            maxFighterEngageSeen = wr;
                        }
                        List<ShipAPI> fMembers = fw.getWingMembers();
                        if (fMembers != null && !fMembers.isEmpty()) {
                            ShipAPI fm0 = fMembers.get(0);
                            if (fm0 != null && fm0.getMaxSpeed() > maxFighterSpeedSeen) {
                                maxFighterSpeedSeen = Math.min(900f, fm0.getMaxSpeed());
                            }
                        }
                    }
                }
            }
        }

        float liveGunScale = 1.0f;
        if (gunShipSamples >= 2) {
            float avgBestGun = sumMaxGunRange / gunShipSamples;
            // Vanilla fleet average longest direct gun (including ITU capitals) is ~950-1180u; deadzone at 1380u
            if (avgBestGun > 1380f) {
                liveGunScale = clamp(avgBestGun / 1050f, 1.0f, 6.0f);
            }
        }
        float gGunScale = getGlobalWeaponRangeScale();
        float gFighterScale = getGlobalFighterRangeScale();
        cachedLiveWeaponRangeScale = Math.max(gGunScale, liveGunScale);

        // Vanilla Thunder is 6,000u (up to ~6,900u with deck bonuses); deadzone at 7,200u prevents a single
        // vanilla Thunder wing from falsely inflating fighterRangeScale to 1.5x in a 1.0x vanilla battle.
        float liveWingScale = (maxFighterEngageSeen > 7200f)
                ? clamp(maxFighterEngageSeen / VANILLA_FIGHTER_ENGAGE_RANGE, 1.0f, 8.0f)
                : 1.0f;
        cachedLiveFighterRangeScale = Math.max(gFighterScale, liveWingScale);
        cachedLiveMaxFighterSpeedCeiling = Math.max(320f, maxFighterSpeedSeen * 1.08f);
    }

    public static float getWeaponRangeScale(CombatEngineAPI engine) {
        if (engine == null) {
            try {
                engine = Global.getCombatEngine();
            } catch (Throwable ignored) {
            }
        }
        ensureLiveCombatEvaluated(engine);
        return (engine != null) ? Math.max(getGlobalWeaponRangeScale(), cachedLiveWeaponRangeScale) : getGlobalWeaponRangeScale();
    }

    public static float getFighterRangeScale(CombatEngineAPI engine) {
        if (engine == null) {
            try {
                engine = Global.getCombatEngine();
            } catch (Throwable ignored) {
            }
        }
        ensureLiveCombatEvaluated(engine);
        return (engine != null) ? Math.max(getGlobalFighterRangeScale(), cachedLiveFighterRangeScale) : getGlobalFighterRangeScale();
    }

    public static float getMapScale(CombatEngineAPI engine) {
        if (engine == null) {
            try {
                engine = Global.getCombatEngine();
            } catch (Throwable ignored) {
            }
        }
        ensureLiveCombatEvaluated(engine);
        return (engine != null) ? cachedLiveMapScale : getGlobalMapScale();
    }

    public static float getFighterPackageSpeedCeiling(CombatEngineAPI engine) {
        if (engine == null) {
            try {
                engine = Global.getCombatEngine();
            } catch (Throwable ignored) {
            }
        }
        ensureLiveCombatEvaluated(engine);
        return (engine != null) ? cachedLiveMaxFighterSpeedCeiling : 320f;
    }

    // =========================================================================
    // 3. PHYSICAL HULL BOUNDS vs. BROADPHASE COLLISION-RADIUS INFLATION
    // =========================================================================

    /**
     * Returns the ship's true physical hull collision radius from {@link ShipHullSpecAPI#getCollisionRadius()},
     * unaffected by combat plugins that inflate {@code ShipAPI.setCollisionRadius(r * mult)} for broadphase
     * raycasting. Falls back cleanly to {@link ShipAPI#getCollisionRadius()} in headless mocks.
     */
    public static float resolvePhysicalHullRadius(ShipAPI ship) {
        if (ship == null) return 45f;
        float liveCol = ship.getCollisionRadius();
        ShipHullSpecAPI spec = ship.getHullSpec();
        if (spec != null) {
            float specCol = spec.getCollisionRadius();
            if (specCol > 12f && (liveCol <= 1f || liveCol > specCol * 1.30f)) {
                return specCol;
            }
        }
        return liveCol;
    }

    /**
     * Returns the ship's true physical combat envelope (hull radius or active/fitted shield radius, whichever is larger),
     * still immune to unshielded broadphase {@code collisionRadius} inflation.
     */
    public static float resolvePhysicalShieldOrHullRadius(ShipAPI ship) {
        if (ship == null) return 45f;
        float physHull = resolvePhysicalHullRadius(ship);
        ShieldAPI shield = ship.getShield();
        if (shield != null && shield.getType() != ShieldAPI.ShieldType.NONE && shield.getType() != ShieldAPI.ShieldType.PHASE) {
            float sr = shield.getRadius();
            if (sr > physHull && sr < physHull * 2.4f) {
                return sr;
            }
        }
        return physHull;
    }

    /**
     * Ratio of {@code ship.getCollisionRadius()} to {@code ship.getHullSpec().getCollisionRadius()} ({@code 1.0f} in vanilla).
     */
    public static float resolveCollisionRadiusInflation(ShipAPI ship) {
        if (ship == null) return 1.0f;
        ShipHullSpecAPI spec = ship.getHullSpec();
        if (spec == null) return 1.0f;
        float specCol = spec.getCollisionRadius();
        if (specCol <= 12f) return 1.0f;
        float ratio = ship.getCollisionRadius() / specCol;
        return ratio > 1.05f ? ratio : 1.0f;
    }

    /**
     * Reads dynamic {@code explosion_radius_mult} stat so death-blast stand-clear distance scales automatically
     * with hullmods or combat overhauls ({@code 1.0f} in vanilla).
     */
    public static float resolveExplosionRadiusMult(ShipAPI ship) {
        if (ship == null) return 1.0f;
        try {
            MutableShipStatsAPI stats = ship.getMutableStats();
            if (stats != null && stats.getDynamic() != null) {
                float m = stats.getDynamic().getStat("explosion_radius_mult").getModifiedValue();
                if (m > 0.1f && m < 10f) {
                    return m;
                }
            }
        } catch (Throwable ignored) {
        }
        return 1.0f;
    }

    // =========================================================================
    // 4. NEWTONIAN KINEMATICS & STOPPING HORIZONS
    // =========================================================================

    public static float computeStoppingDistance(float speed, float decel) {
        if (speed <= 1f) return 0f;
        float effDecel = Math.max(8f, decel);
        return (speed * speed) / (2f * effDecel);
    }

    public static float computeStoppingTime(float speed, float decel) {
        if (speed <= 1f) return 0f;
        return speed / Math.max(8f, decel);
    }

    public static float computeShipMaxStoppingDistance(ShipAPI ship) {
        if (ship == null) return 0f;
        float vMax = Math.max(ship.getMaxSpeed(),
                ship.getVelocity() != null ? ship.getVelocity().length() : 0f);
        return computeStoppingDistance(vMax, ship.getDeceleration());
    }

    /**
     * Returns {@code true} when a ship's stopping distance or stopping time exceeds vanilla {@code BasicShipAI}'s
     * hardcoded {@code 200u-500u} / {@code 5.0s} braking lookahead caps. Strictly {@code false} for vanilla hulls.
     */
    public static boolean hasExtremeInertia(ShipAPI ship) {
        if (ship == null || ship.isFighter() || ship.isStation() || ship.isStationModule()) {
            return false;
        }
        float decel = Math.max(8f, ship.getDeceleration());
        float vMax = Math.max(ship.getMaxSpeed(),
                ship.getVelocity() != null ? ship.getVelocity().length() : 0f);
        float dStop = (vMax * vMax) / (2f * decel);
        float tStop = vMax / decel;
        return dStop > VANILLA_MAX_STOPPING_DIST_THRESHOLD || tStop > VANILLA_MAX_STOPPING_TIME_THRESHOLD;
    }

    // =========================================================================
    // 5. BEAM DISTANCE-DROPOFF AWARENESS
    // =========================================================================

    public static boolean isBeamDropoffActive(ShipAPI ship) {
        if (testBeamDropoffOverride != null) {
            return testBeamDropoffOverride.booleanValue();
        }
        ensureGlobalSpecsEvaluated();
        if (cachedGlobalBeamDropoffEnabled) {
            return true;
        }
        if (ship == null) {
            return false;
        }
        Boolean cached = SHIP_BEAM_DROPOFF_LISTENER_CACHE.get(ship);
        if (cached != null) {
            return cached.booleanValue();
        }
        boolean found = false;
        try {
            List<DamageDealtModifier> mods = ship.getListeners(DamageDealtModifier.class);
            if (mods != null && !mods.isEmpty()) {
                for (int i = 0, n = mods.size(); i < n; i++) {
                    DamageDealtModifier m = mods.get(i);
                    if (m == null) continue;
                    String cn = m.getClass().getName().toLowerCase(Locale.ROOT);
                    if (cn.contains("beamdamage") || cn.contains("beamdropoff")) {
                        found = true;
                        break;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        SHIP_BEAM_DROPOFF_LISTENER_CACHE.put(ship, Boolean.valueOf(found));
        return found;
    }

    /**
     * Evaluates effective beam damage multiplier at {@code dist} relative to {@code weapon.getRange()}
     * ({@code 1.0f} when no beam distance-dropoff modifier is active).
     */
    public static float evaluateBeamDamageMultiplier(ShipAPI ship, WeaponAPI weapon, float dist) {
        if (weapon == null || !weapon.isBeam() || !isBeamDropoffActive(ship)) {
            return 1.0f;
        }
        float range = Math.max(1f, weapon.getRange());
        float offsetRatio = (testBeamDropoffOverride != null) ? testBeamDropoffOffset : cachedBeamDropoffOffset;
        float exp = (testBeamDropoffOverride != null) ? testBeamDropoffExp : cachedBeamDropoffExp;
        float mult = (testBeamDropoffOverride != null) ? testBeamDropoffMult : cachedBeamDropoffMult;

        float offsetDist = offsetRatio * range;
        if (dist <= offsetDist) {
            return 1.0f;
        }
        float past = dist - offsetDist;
        float ratio = Math.max(0f, 1.0f - (past / range));
        float dmgMult = fastUnitPow(ratio, exp) * mult;
        return clamp(dmgMult, 0f, 1.25f);
    }

    /**
     * Returns the effective tactical engagement range of a beam weapon accounting for distance dropoff
     * (so beam-heavy ships seek ranges where beams deal meaningful DPS instead of tickling at max range).
     */
    public static float resolveEffectiveTacticalBeamRange(ShipAPI ship, WeaponAPI weapon) {
        if (weapon == null) return 0f;
        float maxRange = weapon.getRange();
        if (!weapon.isBeam() || !isBeamDropoffActive(ship)) {
            return maxRange;
        }
        float offsetRatio = (testBeamDropoffOverride != null) ? testBeamDropoffOffset : cachedBeamDropoffOffset;
        // Aim for ~65-72% of max range (where dropoff still retains ~55-68% damage)
        float effFrac = clamp(offsetRatio + 0.38f, 0.48f, 0.85f);
        return maxRange * effFrac;
    }

    // =========================================================================
    // 6. PHANTOM FRIENDLY-FIRE UNBLOCKER & BEAM FLUX DISCIPLINE (60 Hz Helper)
    // =========================================================================

    /**
     * Rescues vanilla {@code AutofireAI} when inflated broadphase {@code collisionRadius} (e.g. {@code 3x})
     * plus high ship speeds create 2,500-3,500u-wide phantom friendly-fire hold-fire shadows, and cuts
     * continuous flux-hungry beams when firing into extreme distance dropoff at elevated ship flux.
     *
     * <p>Uses strictly public {@link WeaponAPI#setForceFireOneFrame(boolean)} and
     * {@link WeaponAPI#setForceNoFireOneFrame(boolean)} (never {@code ShipCommand.FIRE}), and steps aside
     * whenever a third-party autofire AI ({@code !grp.isUsingDefaultAI(w)}) is managing the weapon.
     */
    public static void applyAutofireBoundsAndBeamAssist(
            CombatEngineAPI engine,
            ShipAPI ship,
            boolean doNotUseFlux) {
        if (engine == null || ship == null || !ship.isAlive() || ship.isHulk() || ship.isPhased()) {
            return;
        }
        float inflation = resolveCollisionRadiusInflation(ship);
        boolean beamDrop = isBeamDropoffActive(ship);
        if (inflation <= 1.35f && !beamDrop) {
            return; // 0% touch on vanilla Starsector
        }
        ensureFrameObstacleSnapshot(engine);
        if (!hasEnemyWithinShipEngagementHorizon(engine, ship)) {
            return; // Zero weapon-group list allocations when no enemy warship is near gun range
        }
        float elapsed = engine.getTotalElapsedTime(false);
        CachedShipWeaponGroups cached = resolveCachedShipWeaponGroups(ship, elapsed);
        if (cached == null || cached.groups.length == 0) {
            return;
        }
        float fluxLevel = ship.getFluxLevel();
        boolean holdFire = ship.isHoldFire() || doNotUseFlux;
        WeaponGroupAPI[] groups = cached.groups;
        WeaponAPI[][] groupWeapons = cached.groupWeapons;
        for (int gIdx = 0, gLen = groups.length; gIdx < gLen; gIdx++) {
            WeaponGroupAPI grp = groups[gIdx];
            if (grp != null) {
                assistWeaponGroupCached(ship, grp, groupWeapons[gIdx], inflation, beamDrop, holdFire, fluxLevel);
            }
        }
    }

    private static CachedShipWeaponGroups resolveCachedShipWeaponGroups(ShipAPI ship, float elapsed) {
        CachedShipWeaponGroups cached = SHIP_WEAPON_GROUPS_CACHE.get(ship);
        if (cached != null && elapsed > 0f && Math.abs(elapsed - cached.refreshTime) < 2.5f) {
            return cached;
        }
        List<WeaponGroupAPI> rawGroups = ship.getWeaponGroupsCopy();
        if (rawGroups == null || rawGroups.isEmpty()) {
            return null;
        }
        int gLen = rawGroups.size();
        WeaponGroupAPI[] gArr = new WeaponGroupAPI[gLen];
        WeaponAPI[][] wMatrix = new WeaponAPI[gLen][];
        for (int i = 0; i < gLen; i++) {
            WeaponGroupAPI g = rawGroups.get(i);
            gArr[i] = g;
            if (g != null) {
                List<WeaponAPI> wList = g.getWeaponsCopy();
                wMatrix[i] = (wList != null && !wList.isEmpty())
                        ? wList.toArray(new WeaponAPI[0])
                        : new WeaponAPI[0];
            } else {
                wMatrix[i] = new WeaponAPI[0];
            }
        }
        CachedShipWeaponGroups built = new CachedShipWeaponGroups(gArr, wMatrix, elapsed);
        SHIP_WEAPON_GROUPS_CACHE.put(ship, built);
        return built;
    }

    private static void assistWeaponGroupCached(
            ShipAPI ship,
            WeaponGroupAPI grp,
            WeaponAPI[] weapons,
            float inflation,
            boolean beamDrop,
            boolean holdFire,
            float fluxLevel) {
        if (weapons == null || weapons.length == 0) {
            return;
        }
        boolean groupAutofiring = grp.isAutofiring();
        for (int wIdx = 0, wLen = weapons.length; wIdx < wLen; wIdx++) {
            WeaponAPI w = weapons[wIdx];
            if (w != null && !w.isDisabled() && !w.isPermanentlyDisabled() && !w.isDecorative()) {
                assistSingleWeapon(ship, grp, w, groupAutofiring, inflation, beamDrop, holdFire, fluxLevel);
            }
        }
    }

    private static void assistSingleWeapon(
            ShipAPI ship,
            WeaponGroupAPI grp,
            WeaponAPI w,
            boolean groupAutofiring,
            float inflation,
            boolean beamDrop,
            boolean holdFire,
            float fluxLevel) {
        // A. Beam Flux Discipline under severe distance dropoff
        if (beamDrop && tryBeamDropoffHoldFire(ship, grp, w, groupAutofiring, fluxLevel)) {
            return;
        }
        // B. Phantom Friendly-Fire Unblocker (only for default vanilla autofire groups blocked by inflated bounds)
        if (inflation <= 1.35f || holdFire || fluxLevel >= 0.72f || !groupAutofiring) {
            return;
        }
        if (!grp.isUsingDefaultAI(w)) {
            return; // Respect custom autofire mods (e.g. AI Tweaks)
        }
        if (w.getType() == WeaponType.MISSILE || w.hasAIHint(AIHints.STRIKE)) {
            return; // Never force-fire finite missiles or strike ordnance
        }
        if (w.getCooldownRemaining() > 0f || w.isFiring()) {
            return;
        }
        if (w.usesAmmo() && w.getAmmo() <= 0) {
            return;
        }
        if (w.getDamageType() == DamageType.FRAGMENTATION && w.hasAIHint(AIHints.PD_ONLY)) {
            return;
        }
        tryRescueBlockedAutofireTurret(ship, grp, w, beamDrop);
    }

    private static boolean tryBeamDropoffHoldFire(
            ShipAPI ship,
            WeaponGroupAPI grp,
            WeaponAPI w,
            boolean groupAutofiring,
            float fluxLevel) {
        if (!w.isBeam() || w.isBurstBeam() || w.getFluxCostToFire() <= 0f || fluxLevel < 0.45f) {
            return false;
        }
        AutofireAIPlugin af = groupAutofiring ? grp.getAutofirePlugin(w) : null;
        ShipAPI tgt = (af != null && af.getTargetShip() != null) ? af.getTargetShip() : ship.getShipTarget();
        if (tgt == null || !tgt.isAlive() || tgt.getLocation() == null || w.getLocation() == null) {
            return false;
        }
        float d = DivisionCommanderAI.distance(w.getLocation(), tgt.getLocation())
                - resolvePhysicalShieldOrHullRadius(tgt);
        if (d > w.getRange() * 0.84f && evaluateBeamDamageMultiplier(ship, w, d) < 0.38f) {
            w.setForceNoFireOneFrame(true);
            return true;
        }
        return false;
    }

    private static void tryRescueBlockedAutofireTurret(
            ShipAPI ship,
            WeaponGroupAPI grp,
            WeaponAPI w,
            boolean beamDrop) {
        AutofireAIPlugin af = grp.getAutofirePlugin(w);
        if (af == null || af.shouldFire()) {
            return;
        }
        ShipAPI tgtShip = af.getTargetShip();
        Vector2f wLoc = w.getLocation();
        if (tgtShip == null || !tgtShip.isAlive() || tgtShip.isHulk()
                || tgtShip.getOwner() == ship.getOwner()
                || tgtShip.getLocation() == null
                || wLoc == null) {
            return;
        }
        Vector2f aimPt = (af.getTarget() != null) ? af.getTarget() : tgtShip.getLocation();
        float dx = aimPt.x - wLoc.x;
        float dy = aimPt.y - wLoc.y;
        float distToAim = (float) Math.sqrt(dx * dx + dy * dy);
        float tgtPhysR = resolvePhysicalShieldOrHullRadius(tgtShip);
        if (distToAim <= 20f || distToAim > w.getRange() + tgtPhysR * 0.65f) {
            return;
        }
        if (beamDrop && w.isBeam() && !w.isBurstBeam()
                && evaluateBeamDamageMultiplier(ship, w, distToAim - tgtPhysR) < 0.25f) {
            return;
        }
        float barrelDeg = w.getCurrAngle();
        float rx = fastCosDeg(barrelDeg);
        float ry = fastSinDeg(barrelDeg);
        float forwardDot = dx * rx + dy * ry;
        if (forwardDot <= 0f) {
            return;
        }
        float perpAim = Math.abs(dx * (-ry) + dy * rx);
        float effDist = Math.max(80f, distToAim);
        float radAllow = tgtPhysR * 0.85f;
        float sinAllow = Math.max(0.0349f, radAllow / (float) Math.sqrt(effDist * effDist + radAllow * radAllow));
        if (perpAim > distToAim * sinAllow) {
            return;
        }
        float projSpeed = w.isBeam() ? 100000f : Math.max(250f, w.getProjectileSpeed());
        if (isSnapshotLineOfFireClear(ship, tgtShip, wLoc.x, wLoc.y, rx, ry, distToAim, projSpeed)) {
            w.setForceFireOneFrame(true);
        }
    }

    private static void ensureFrameObstacleSnapshot(CombatEngineAPI engine) {
        if (engine == null) {
            clearObstacleSnapshot();
            return;
        }
        float elapsed = engine.getTotalElapsedTime(false);
        if (elapsed > 0f && engine == lastObsEngine && elapsed == lastObsElapsed) {
            return;
        }
        List<ShipAPI> ships = engine.getShips();
        if (ships == null || ships.isEmpty()) {
            clearObstacleSnapshot();
            return;
        }
        int rawSize = ships.size();
        growObstacleSnapshotCapacity(rawSize);
        int out = 0;
        for (int i = 0; i < rawSize; i++) {
            ShipAPI s = ships.get(i);
            if (s == null || s.isFighter()) continue;
            boolean hulk = s.isHulk();
            if (!hulk && !s.isAlive()) continue;
            Vector2f loc = s.getLocation();
            if (loc == null) continue;
            Vector2f vel = s.getVelocity();
            obsShips[out] = s;
            obsParents[out] = s.getParentStation();
            obsOwners[out] = s.getOwner();
            obsIsHulk[out] = hulk;
            obsOverloadedOrVenting[out] = hulk
                    || (s.getFluxTracker() != null && s.getFluxTracker().isOverloadedOrVenting());
            obsX[out] = loc.x;
            obsY[out] = loc.y;
            obsVx[out] = (vel != null) ? vel.x : 0f;
            obsVy[out] = (vel != null) ? vel.y : 0f;
            obsHullR[out] = resolvePhysicalHullRadius(s);
            obsShieldR[out] = hulk ? obsHullR[out] : resolvePhysicalShieldOrHullRadius(s);
            obsMaxGunReach[out] = hulk ? 0f : resolveCachedMaxNonMissileReach(s, elapsed);
            out++;
        }
        for (int k = out; k < obsCount; k++) {
            obsShips[k] = null;
            obsParents[k] = null;
        }
        obsCount = out;
        lastObsEngine = engine;
        lastObsElapsed = elapsed;
        lastObsRawListSize = rawSize;
    }

    private static float resolveCachedMaxNonMissileReach(ShipAPI ship, float elapsed) {
        float[] slot = SHIP_MAX_GUN_REACH_CACHE.get(ship);
        if (slot != null && elapsed > 0f && Math.abs(elapsed - slot[1]) < 1.5f) {
            return slot[0];
        }
        float best = 0f;
        List<WeaponAPI> weapons = ship.getAllWeapons();
        if (weapons != null) {
            for (int i = 0, n = weapons.size(); i < n; i++) {
                WeaponAPI w = weapons.get(i);
                if (w == null || w.isDisabled() || w.isDecorative() || w.getType() == WeaponType.MISSILE) continue;
                float r = w.isBeam() ? resolveEffectiveTacticalBeamRange(ship, w) : w.getRange();
                if (r > best) {
                    best = r;
                }
            }
        }
        if (slot == null) {
            slot = new float[]{best, elapsed};
            SHIP_MAX_GUN_REACH_CACHE.put(ship, slot);
        } else {
            slot[0] = best;
            slot[1] = elapsed;
        }
        return best;
    }

    private static boolean hasEnemyWithinShipEngagementHorizon(CombatEngineAPI engine, ShipAPI ship) {
        int n = obsCount;
        if (n <= 0 || ship.getLocation() == null) {
            return false;
        }
        float myReach = resolveCachedMaxNonMissileReach(ship, engine.getTotalElapsedTime(false));
        if (myReach <= 50f) {
            // In minimal unit-test mocks where getAllWeapons() is empty (only getWeaponGroupsCopy() mocked), allow scan
            ShipAPI directTgt = ship.getShipTarget();
            if (directTgt != null && directTgt.isAlive()) {
                return true;
            }
            myReach = 4500f;
        }
        float horizon = myReach + 650f;
        float horizonSq = horizon * horizon;
        float mx = ship.getLocation().x;
        float my = ship.getLocation().y;
        int myOwner = ship.getOwner();
        for (int i = 0; i < n; i++) {
            if (obsIsHulk[i] || obsOwners[i] == myOwner || obsOwners[i] == 100) continue;
            float dx = obsX[i] - mx;
            float dy = obsY[i] - my;
            if (dx * dx + dy * dy <= horizonSq) {
                return true;
            }
        }
        return false;
    }

    /**
     * Zero-allocation per-frame snapshot of live combat warships (no fighters) for 10 Hz / 60 Hz TSFC window calculus.
     * Call {@link #getSnapshotWarship(int)}, {@link #getSnapshotWarshipOwner(int)}, and {@link #isSnapshotWarshipHulk(int)}
     * for {@code 0 <= idx < count}.
     */
    public static int snapshotActiveWarships(CombatEngineAPI engine) {
        if (engine == null) return 0;
        ensureFrameObstacleSnapshot(engine);
        return obsCount;
    }

    public static ShipAPI getSnapshotWarship(int index) {
        return (index >= 0 && index < obsCount) ? obsShips[index] : null;
    }

    public static int getSnapshotWarshipOwner(int index) {
        return (index >= 0 && index < obsCount) ? obsOwners[index] : 100;
    }

    public static boolean isSnapshotWarshipHulk(int index) {
        return index < 0 || index >= obsCount || obsIsHulk[index];
    }

    /**
     * Fast O(warships) flat-array nearest enemy warship lookup (avoids calling {@code engine.getShips()} or scanning fighters).
     */
    public static ShipAPI findNearestEnemyWarship(CombatEngineAPI engine, ShipAPI ship, float maxDist) {
        if (engine == null || ship == null || ship.getLocation() == null) {
            return null;
        }
        ensureFrameObstacleSnapshot(engine);
        int n = obsCount;
        if (n <= 0) return null;
        float mx = ship.getLocation().x;
        float my = ship.getLocation().y;
        int myOwner = ship.getOwner();
        ShipAPI best = null;
        float bestDistSq = maxDist * maxDist;
        for (int i = 0; i < n; i++) {
            if (obsIsHulk[i]) continue;
            int owner = obsOwners[i];
            if (owner == myOwner || owner == 100) continue;
            float dx = obsX[i] - mx;
            float dy = obsY[i] - my;
            float dSq = dx * dx + dy * dy;
            if (dSq < bestDistSq) {
                bestDistSq = dSq;
                best = obsShips[i];
            }
        }
        return best;
    }

    /**
     * Fast O(warships) flat-array check for whether any non-overloaded enemy warship currently holds {@code ship}
     * inside its live non-missile gun envelope (zero {@code getShips()} or {@code getAllWeapons()} calls per query).
     */
    public static boolean isInsideLiveEnemyGunEnvelope(CombatEngineAPI engine, ShipAPI ship) {
        if (engine == null || ship == null || ship.getLocation() == null) {
            return false;
        }
        ensureFrameObstacleSnapshot(engine);
        int n = obsCount;
        if (n <= 0) return false;
        float mx = ship.getLocation().x;
        float my = ship.getLocation().y;
        int myOwner = ship.getOwner();
        float myRad = resolvePhysicalShieldOrHullRadius(ship);
        for (int i = 0; i < n; i++) {
            if (obsIsHulk[i] || obsOverloadedOrVenting[i]) continue;
            int owner = obsOwners[i];
            if (owner == myOwner || owner == 100) continue;
            float maxEnemyGun = obsMaxGunReach[i];
            if (maxEnemyGun <= 400f) continue;
            float limit = maxEnemyGun * 0.96f + myRad;
            float dx = obsX[i] - mx;
            float dy = obsY[i] - my;
            if (dx * dx + dy * dy <= limit * limit) {
                return true;
            }
        }
        return false;
    }

    /**
     * Spec 01 C2-INV-16 (captain's survival horizon): how deep {@code ship} sits inside the live non-missile gun
     * envelope of the enemy warships holding it, as the largest {@code 0.96 x reach + own radius - distance}
     * ({@code 0} when outside every envelope), with the depth-weighted unit axis pointing away from those enemies
     * written to {@code outAway[0..1]} (zero when outside). Same filters as {@link #isInsideLiveEnemyGunEnvelope};
     * zero allocation (flat obstacle snapshot).
     */
    public static float computeDepthInsideLiveEnemyGunEnvelope(CombatEngineAPI engine, ShipAPI ship, float[] outAway) {
        boolean writeAway = outAway != null && outAway.length >= 2;
        if (writeAway) {
            outAway[0] = 0f;
            outAway[1] = 0f;
        }
        if (engine == null || ship == null || ship.getLocation() == null) {
            return 0f;
        }
        ensureFrameObstacleSnapshot(engine);
        int n = obsCount;
        if (n <= 0) return 0f;
        float mx = ship.getLocation().x;
        float my = ship.getLocation().y;
        int myOwner = ship.getOwner();
        float myRad = resolvePhysicalShieldOrHullRadius(ship);
        float maxDepth = 0f;
        float ax = 0f;
        float ay = 0f;
        for (int i = 0; i < n; i++) {
            if (obsIsHulk[i] || obsOverloadedOrVenting[i]) continue;
            int owner = obsOwners[i];
            if (owner == myOwner || owner == 100) continue;
            float maxEnemyGun = obsMaxGunReach[i];
            if (maxEnemyGun <= 400f) continue;
            float limit = maxEnemyGun * 0.96f + myRad;
            float dx = mx - obsX[i];
            float dy = my - obsY[i];
            float dSq = dx * dx + dy * dy;
            if (dSq >= limit * limit) continue;
            float d = (float) Math.sqrt(dSq);
            float depth = limit - d;
            if (depth > maxDepth) {
                maxDepth = depth;
            }
            if (d > 1f) {
                ax += (dx / d) * depth;
                ay += (dy / d) * depth;
            }
        }
        if (writeAway && maxDepth > 0f) {
            float len = (float) Math.sqrt(ax * ax + ay * ay);
            if (len > 1e-3f) {
                outAway[0] = ax / len;
                outAway[1] = ay / len;
            }
        }
        return maxDepth;
    }

    private static void growObstacleSnapshotCapacity(int needed) {
        if (needed <= obsShips.length) {
            return;
        }
        int cap = obsShips.length;
        while (cap < needed) {
            cap <<= 1;
        }
        obsShips = new ShipAPI[cap];
        obsParents = new ShipAPI[cap];
        obsOwners = new int[cap];
        obsIsHulk = new boolean[cap];
        obsOverloadedOrVenting = new boolean[cap];
        obsX = new float[cap];
        obsY = new float[cap];
        obsVx = new float[cap];
        obsVy = new float[cap];
        obsHullR = new float[cap];
        obsShieldR = new float[cap];
        obsMaxGunReach = new float[cap];
        obsCount = 0;
    }

    // =========================================================================
    // 7. FLAT ARMED-MISSILE SALVO SNAPSHOT (60 Hz Incoming-Ordnance Defense)
    // =========================================================================

    private static void ensureFrameMissileSnapshot(CombatEngineAPI engine) {
        if (engine == null) {
            clearMissileSnapshot();
            return;
        }
        float elapsed = engine.getTotalElapsedTime(false);
        if (elapsed > 0f && engine == lastMisEngine && elapsed == lastMisElapsed) {
            return;
        }
        List<MissileAPI> missiles = engine.getMissiles();
        if (missiles == null || missiles.isEmpty()) {
            misCount = 0;
            lastMisEngine = engine;
            lastMisElapsed = elapsed;
            return;
        }
        int rawSize = missiles.size();
        growMissileSnapshotCapacity(rawSize);
        int out = 0;
        for (int i = 0; i < rawSize; i++) {
            MissileAPI m = missiles.get(i);
            if (m == null || m.isFizzling() || m.isFlare() || m.isExpired()) continue;
            float dmg = m.getDamageAmount();
            if (dmg < 260f) continue;
            Vector2f loc = m.getLocation();
            Vector2f vel = m.getVelocity();
            if (loc == null || vel == null) continue;
            misOwners[out] = m.getOwner();
            misGuided[out] = m.isGuided();
            misX[out] = loc.x;
            misY[out] = loc.y;
            misVx[out] = vel.x;
            misVy[out] = vel.y;
            misDmg[out] = dmg;
            out++;
        }
        misCount = out;
        lastMisEngine = engine;
        lastMisElapsed = elapsed;
    }

    private static void growMissileSnapshotCapacity(int needed) {
        if (needed <= misOwners.length) {
            return;
        }
        int cap = misOwners.length;
        while (cap < needed) {
            cap <<= 1;
        }
        misOwners = new int[cap];
        misGuided = new boolean[cap];
        misX = new float[cap];
        misY = new float[cap];
        misVx = new float[cap];
        misVy = new float[cap];
        misDmg = new float[cap];
        misCount = 0;
    }

    /**
     * Evaluates incoming high-damage enemy missiles/torpedoes closing on {@code ship} within {@code maxTtiSeconds}
     * using contiguous primitive arrays (zero allocations, zero C2-unsafe trig).
     *
     * @param outSummary length >= 5:
     *                   [0] totalInboundDamage,
     *                   [1] minTimeToImpact,
     *                   [2] unitThreatDirX (from ship toward incoming salvo),
     *                   [3] unitThreatDirY,
     *                   [4] lateralMissSign (+1 or -1 perpendicular to threat vector for evasive strafe)
     *                   [5] optional single light-ship threat index for this frame, or -1
     */
    public static boolean evaluateInboundMissileSalvo(
            CombatEngineAPI engine,
            ShipAPI ship,
            float maxTtiSeconds,
            float[] outSummary) {
        if (engine == null || ship == null || ship.getLocation() == null || outSummary == null || outSummary.length < 5) {
            return false;
        }
        ensureFrameMissileSnapshot(engine);
        int n = misCount;
        if (n <= 0) {
            return false;
        }
        Vector2f sLoc = ship.getLocation();
        Vector2f sVel = ship.getVelocity();
        float sx = sLoc.x;
        float sy = sLoc.y;
        float svx = (sVel != null) ? sVel.x : 0f;
        float svy = (sVel != null) ? sVel.y : 0f;
        int myOwner = ship.getOwner();
        float hitRad = resolvePhysicalShieldOrHullRadius(ship);

        float totalDmg = 0f;
        float minTti = maxTtiSeconds + 1f;
        float sumTx = 0f;
        float sumTy = 0f;
        float sumLatSign = 0f;
        boolean light = ship.isDestroyer() || ship.isFrigate();
        var fog = light ? engine.getFogOfWar(myOwner) : null;
        float bestRisk = -1f, dodgeX = 0f, dodgeY = 0f, dodgeSign = 0f;
        int priorityTrack = -1, threats = 0;

        for (int i = 0; i < n; i++) {
            int mOwner = misOwners[i];
            if (mOwner == myOwner || mOwner == 100) continue;
            // Vector from missile -> ship
            float rx = sx - misX[i];
            float ry = sy - misY[i];
            float distSq = rx * rx + ry * ry;
            if (distSq < 4f || distSq > 4200f * 4200f) continue;

            // Relative velocity of missile toward ship
            float rvx = misVx[i] - svx;
            float rvy = misVy[i] - svy;
            float relSpdSq = rvx * rvx + rvy * rvy;
            if (relSpdSq < 140f * 140f) continue;

            float dist = (float) Math.sqrt(distSq);
            float invDist = 1.0f / dist;
            float ux = rx * invDist;
            float uy = ry * invDist;
            float closingSpd = rvx * ux + rvy * uy;
            if (closingSpd <= 120f) continue;

            float effDist = Math.max(1f, dist - hitRad);
            float tti = effDist / closingSpd;
            if (tti > maxTtiSeconds) continue;

            // Closest-approach perpendicular miss distance
            float relSpd = (float) Math.sqrt(relSpdSq);
            float mvx = rvx / relSpd;
            float mvy = rvy / relSpd;
            float signedPerp = rx * (-mvy) + ry * mvx;
            float allowMiss = hitRad + (misGuided[i] ? 240f : 95f);
            if (Math.abs(signedPerp) > allowMiss) continue;

            if (fog != null && !fog.isVisible(misX[i], misY[i])) continue;
            threats++;
            float w = misDmg[i];
            if (light) {
                // C2-INV-52: the relative velocity points INTO the hull. The captain
                // rotates the opposite vector, so negate the signed miss to widen it.
                float risk = w / (0.25f + tti);
                if (Math.abs(signedPerp) > hitRad) risk *= misGuided[i] ? 0.65f : 0.15f;
                if (risk > bestRisk) {
                    bestRisk = risk;
                    priorityTrack = i;
                    dodgeX = -mvx;
                    dodgeY = -mvy;
                    dodgeSign = signedPerp > 0f ? -1f : 1f;
                }
            }
            totalDmg += w;
            if (tti < minTti) {
                minTti = tti;
            }
            // Direction from ship TOWARD incoming missile (`-ux, -uy`)
            sumTx += (-ux) * w;
            sumTy += (-uy) * w;
            sumLatSign += (light ? (signedPerp > 0f ? -1f : 1f) : (signedPerp >= 0f ? 1f : -1f)) * w;
        }

        if (totalDmg <= 0f) {
            return false;
        }
        // A pack of seekers can steer back onto us. Keep the aggregate bearing
        // unless one high-damage track dominates, or a ballistic threat leads.
        if (light && priorityTrack >= 0 && (!misGuided[priorityTrack] || misDmg[priorityTrack] > totalDmg * 0.5f)) {
            sumTx = dodgeX;
            sumTy = dodgeY;
            sumLatSign = dodgeSign;
        }
        float tLen = (float) Math.sqrt(sumTx * sumTx + sumTy * sumTy);
        outSummary[0] = totalDmg;
        outSummary[1] = minTti;
        outSummary[2] = (tLen > 1e-4f) ? (sumTx / tLen) : 0f;
        outSummary[3] = (tLen > 1e-4f) ? (sumTy / tLen) : 1f;
        outSummary[4] = (sumLatSign >= 0f) ? 1f : -1f;
        if (outSummary.length > 5) outSummary[5] = threats == 1 ? priorityTrack : -1;
        return true;
    }

    // C2-INV-52: a shot opportunity, never assumed damage. Use only the current
    // visible track selected by evaluateInboundMissileSalvo in this same frame.
    static boolean hasNeighborPdWindow(CombatEngineAPI engine, ShipAPI ship, DivisionModel.DivisionState div,
                                       int track, float tti) {
        if (track < 0 || track >= misCount || tti <= 1f || !misGuided[track]) return false;
        var shield = ship.getShield();
        if (shield == null || !shield.isOn() || ship.getFluxLevel() >= 0.75f) return false;
        float bearing = fastAtan2Deg(misY[track] - ship.getLocation().y, misX[track] - ship.getLocation().x);
        if (Math.abs(shortestAngleDiff(shield.getFacing(), bearing)) > shield.getActiveArc() * 0.5f) return false;
        float horizon = tti * 0.65f;
        for (int i = 0; i < div.members.size(); i++) {
            ShipAPI mate = div.members.get(i);
            if (mate == ship || DivisionModel.DivisionState.isShipUnable(mate) || mate.getOwner() != ship.getOwner()
                    || mate.isPhased() || mate.isFighter() || mate.getFluxLevel() >= 0.75f
                    || (mate.getTravelDrive() != null && mate.getTravelDrive().isActive())
                    || (mate.getFluxTracker() != null && mate.getFluxTracker().isOverloadedOrVenting())) continue;
            List<WeaponAPI> guns = mate.getAllWeapons();
            if (guns == null || mate.getLocation() == null) continue;
            Vector2f v = mate.getVelocity();
            float px = misX[track] + (misVx[track] - (v == null ? 0f : v.x)) * horizon;
            float py = misY[track] + (misVy[track] - (v == null ? 0f : v.y)) * horizon;
            for (int j = 0; j < guns.size(); j++) {
                WeaponAPI w = guns.get(j);
                if (!BattlefieldFirepowerEvaluator.isUsableCombatWeapon(w) || w.getType() == WeaponType.MISSILE
                        || w.isDisabled() || w.isPermanentlyDisabled() || (w.usesAmmo() && w.getAmmo() <= 0)
                        || !(w.hasAIHint(AIHints.PD) || w.hasAIHint(AIHints.PD_ONLY) || w.hasAIHint(AIHints.PD_ALSO))) continue;
                Vector2f origin = w.getLocation();
                if (origin == null) origin = mate.getLocation();
                float dx = px - origin.x, dy = py - origin.y;
                float dist = (float) Math.sqrt(dx*dx + dy*dy);
                if (dist < 1f || dist > w.getRange()) continue;
                float speed = w.isBeam() ? 100000f : w.getProjectileSpeed();
                if (speed <= 0f) continue;
                float time = horizon - dist / speed;
                if (time < Math.max(0.06f, w.getCooldownRemaining())) continue;
                float angle = fastAtan2Deg(dy, dx);
                float center = mate.getFacing() + mate.getAngularVelocity() * time + w.getArcFacing();
                if (Math.abs(shortestAngleDiff(center, angle)) > w.getArc() * 0.5f
                        || Math.abs(shortestAngleDiff(w.getCurrAngle() + mate.getAngularVelocity()*time, angle))
                        > w.getTurnRate() * time + 2f) continue;
                ensureFrameObstacleSnapshot(engine);
                if (isSnapshotLineOfFireClear(mate, null, origin.x, origin.y, dx/dist, dy/dist, dist, speed)) return true;
            }
        }
        return false;
    }

    private static boolean isSnapshotLineOfFireClear(
            ShipAPI shooter,
            ShipAPI target,
            float ox,
            float oy,
            float rx,
            float ry,
            float targetDist,
            float projSpeed) {
        int n = obsCount;
        if (n <= 0) {
            return true;
        }
        int myOwner = shooter.getOwner();
        ShipAPI myParent = shooter.getParentStation();
        float maxAlong = targetDist - 15f;

        for (int i = 0; i < n; i++) {
            ShipAPI other = obsShips[i];
            if (other == shooter || other == target) continue;
            if (obsParents[i] == shooter || myParent == other || (myParent != null && myParent == obsParents[i])) continue;

            boolean isHulk = obsIsHulk[i];
            boolean isFriendly = !isHulk && (obsOwners[i] == myOwner);
            if (!isFriendly && !isHulk) continue;

            float vx = obsX[i] - ox;
            float vy = obsY[i] - oy;
            float along = vx * rx + vy * ry;
            if (along <= 15f || along >= maxAlong) continue;

            float signedPerp = vx * (-ry) + vy * rx;
            float perp = Math.abs(signedPerp);
            float safety = isFriendly ? (obsShieldR[i] * 1.18f + 18f) : (obsHullR[i] * 1.02f + 18f);
            if (isFriendly && projSpeed < 50000f) {
                float allyPerpVel = obsVx[i] * (-ry) + obsVy[i] * rx;
                if (signedPerp * allyPerpVel < 0f) {
                    float tFlight = Math.min(2.0f, along / projSpeed);
                    safety += Math.abs(allyPerpVel) * tFlight * 0.85f;
                }
            }
            if (perp < safety) {
                return false;
            }
        }
        return true;
    }

    /** Returns true when {@code ship}'s ungoverned top speed vs. deceleration creates runaway stopping inertia (> 2.65s or > 480u). */
    public static boolean hasRunawayBrakingInertia(ShipAPI ship, float ungovernedMaxSpeed) {
        if (ship == null || ship.isFighter()) return false;
        float v0 = Math.max(20f, ungovernedMaxSpeed);
        float decel = Math.max(8f, ship.getDeceleration());
        float tStop = v0 / decel;
        float stopDist = (v0 * v0) / (2.0f * decel);
        return tStop > 2.65f || stopDist > 480f;
    }

    /**
     * Computes the governed maximum non-boost speed for {@code ship} at {@code bell}:
     *  - In 1.0x vanilla physics ({@code tStop <= 2.65s} and {@code stopDist <= 480u}), applies true naval fractions
     *    ({@code 0.34f}, {@code 0.52f}, {@code 0.78f}, {@code 1.00f}).
     *  - On runaway-inertia combat overhauls (e.g. Better Combat where Capitals jump to ~264 su/s at 22 su/s^2 decel),
     *    additionally caps speed by the bell's braking-time & turn-rate envelope so heavy ships never become runaway
     *    freight trains while agile high-thrust frigates retain their natural speed.
     *  - Zero {@code Math.sin}/{@code cos}/{@code atan2}/{@code pow} for Shenandoah-IU C2 JIT safety.
     */
    public static float computeGovernedTelegraphSpeedCap(
            ShipAPI ship,
            float ungovernedMaxSpeed,
            PermanentDivisionManager.DivisionEngineTelegraph bell) {
        float v0 = Math.max(20f, ungovernedMaxSpeed);
        if (ship == null || ship.isFighter() || bell == null
                || bell == PermanentDivisionManager.DivisionEngineTelegraph.FLANK
                || bell == PermanentDivisionManager.DivisionEngineTelegraph.AUTO) {
            return v0;
        }
        float vFrac = Math.max(18f, v0 * bell.vanillaSpeedFraction);
        float decel = Math.max(8f, ship.getDeceleration());
        float tStop0 = v0 / decel;
        float stopDist0 = (v0 * v0) / (2.0f * decel);
        if (tStop0 <= 2.65f && stopDist0 <= 480f) {
            return vFrac;
        }
        float turnRate = Math.max(4f, ship.getMaxTurnRate());
        float tTurn90 = 90f / turnRate;
        float turnPenalty = clamp(1.0f - (tTurn90 - 4.0f) * 0.028f, 0.76f, 1.0f);
        float vBraking = decel * bell.maxBrakingSeconds * turnPenalty;
        float minFloor = Math.min(vFrac, Math.max(36f, decel * 2.35f));
        return clamp(Math.min(vFrac, vBraking), minFloor, v0);
    }

    // =========================================================================
    // 8. GENERIC COMBAT THREAT PROFILE & OPTIMAL COMBAT BEARING (C2-SAFE)
    // =========================================================================

    /**
     * C2-JIT-safe minimax polynomial {@code atan2(dy, dx)} returning {@code [0, 360)} degrees with
     * max error {@code < 0.08 deg} and zero {@code Math.atan2}/{@code sin}/{@code cos}/{@code pow} calls.
     */
    public static float fastAtan2Deg(float dy, float dx) {
        float ax = Math.abs(dx);
        float ay = Math.abs(dy);
        if (ax < 1e-6f && ay < 1e-6f) {
            return 0f;
        }
        float z = (ax >= ay) ? (ay / ax) : (ax / ay);
        float atanDeg = z * (45.0f - (z - 1.0f) * (14.02f + 3.83f * z));
        if (ay > ax) {
            atanDeg = 90.0f - atanDeg;
        }
        if (dx < 0f) {
            atanDeg = 180.0f - atanDeg;
        }
        if (dy < 0f) {
            atanDeg = 360.0f - atanDeg;
        }
        if (atanDeg >= 360.0f) atanDeg -= 360.0f;
        if (atanDeg < 0f) atanDeg += 360.0f;
        return atanDeg;
    }

    /**
     * Returns the time in seconds required for {@code ship} to slew from its current heading to
     * {@code desiredWorldFacingDeg} at its live {@code maxTurnRate}.
     */
    public static float computeShipTurnCommitmentSeconds(ShipAPI ship, float desiredWorldFacingDeg) {
        if (ship == null) return 0f;
        float diff = Math.abs(shortestAngleDiff(ship.getFacing(), desiredWorldFacingDeg));
        return diff / Math.max(6f, ship.getMaxTurnRate());
    }

    /**
     * Computes {@code ship}'s cached direct-fire mount profile:
     * {@code [0] = bowWeight, [1] = portPeakWeight, [2] = stbdPeakWeight, [3] = bestPortRelDeg (+40..+125), [4] = bestStbdRelDeg (-125..-40)}.
     */
    private static float[] getOrComputeShipCombatBearingProfile(ShipAPI ship) {
        if (ship == null) {
            return new float[]{1f, 0f, 0f, 0f, 0f};
        }
        float[] cached = SHIP_COMBAT_BEARING_CACHE.get(ship);
        if (cached != null) {
            return cached;
        }
        float[] binWeights = new float[36]; // 10-deg bins around hull [0, 10, ..., 350]
        List<WeaponAPI> weapons = ship.getAllWeapons();
        if (weapons != null) {
            for (int wIdx = 0, wN = weapons.size(); wIdx < wN; wIdx++) {
                WeaponAPI w = weapons.get(wIdx);
                if (w == null || w.isDecorative() || w.isPermanentlyDisabled()) continue;
                WeaponType type = w.getType();
                if (type == WeaponType.MISSILE || type == WeaponType.DECORATIVE
                        || type == WeaponType.LAUNCH_BAY || type == WeaponType.SYSTEM
                        || type == WeaponType.STATION_MODULE) {
                    continue;
                }
                if (w.hasAIHint(AIHints.PD_ONLY) || (w.hasAIHint(AIHints.PD) && !w.hasAIHint(AIHints.PD_ALSO))) {
                    continue;
                }
                float range = w.getRange();
                if (range <= 200f) continue;
                WeaponAPI.WeaponSize sz = w.getSize();
                float opWt = (sz == WeaponAPI.WeaponSize.LARGE) ? 4.0f
                        : (sz == WeaponAPI.WeaponSize.MEDIUM ? 2.0f : 1.0f);
                if (w.hasAIHint(AIHints.PD_ALSO)) {
                    opWt *= 0.55f;
                }
                float weight = opWt * (0.65f + 0.35f * clamp(range / Math.max(700f, 700f * getGlobalWeaponRangeScale()), 0.4f, 1.8f));
                float mountRel = w.getArcFacing();
                float halfArc = Math.max(6f, w.getArc() * 0.5f);
                for (int b = 0; b < 36; b++) {
                    float relDeg = b * 10f;
                    if (Math.abs(shortestAngleDiff(mountRel, relDeg)) <= halfArc + 3f) {
                        binWeights[b] += weight;
                    }
                }
            }
        }
        float bowWt = (binWeights[35] + binWeights[0] * 1.5f + binWeights[1]) / 3.5f;
        float portPeak = 0f;
        for (int b = 4; b <= 12; b++) {
            if (binWeights[b] > portPeak) portPeak = binWeights[b];
        }
        float bestPortDeg = 80f;
        if (portPeak > 0f) {
            float sumDeg = 0f;
            float sumWt = 0f;
            for (int b = 4; b <= 12; b++) { // +40..+120 deg (port broadside plateau centroid)
                if (binWeights[b] >= portPeak * 0.96f) {
                    sumDeg += (b * 10f) * binWeights[b];
                    sumWt += binWeights[b];
                }
            }
            if (sumWt > 0f) bestPortDeg = sumDeg / sumWt;
        }
        float stbdPeak = 0f;
        for (int b = 24; b <= 32; b++) {
            if (binWeights[b] > stbdPeak) stbdPeak = binWeights[b];
        }
        float bestStbdDeg = -80f;
        if (stbdPeak > 0f) {
            float sumDeg = 0f;
            float sumWt = 0f;
            for (int b = 24; b <= 32; b++) { // -120..-40 deg (starboard broadside plateau centroid)
                if (binWeights[b] >= stbdPeak * 0.96f) {
                    sumDeg += ((b * 10f) - 360f) * binWeights[b];
                    sumWt += binWeights[b];
                }
            }
            if (sumWt > 0f) bestStbdDeg = sumDeg / sumWt;
        }
        float[] profile = new float[]{bowWt, portPeak, stbdPeak, bestPortDeg, bestStbdDeg};
        SHIP_COMBAT_BEARING_CACHE.put(ship, profile);
        return profile;
    }

    /**
     * Returns the optimal relative target bearing (in degrees relative to {@code ship.getFacing()}) that puts
     * {@code ship}'s primary gun battery & shield onto the enemy: {@code 0f} for bow/turret hulls ({@code Onslaught},
     * {@code Eagle}), or {@code ~+75..+90f} / {@code ~-75..-90f} for broadside hulls ({@code Conquest}, {@code Odyssey}).
     *
     * <p>Therefore {@code desiredShipWorldFacing = normalize360(threatWorldAngleDeg - optimalRelBearingDeg)}.
     */
    public static float computeShipOptimalTargetRelBearingDeg(
            ShipAPI ship,
            float currentTargetRelBearingDeg,
            float fluxLevel) {
        if (ship == null) return 0f;
        float[] prof = getOrComputeShipCombatBearingProfile(ship);
        float bowWt = prof[0];
        float portPeak = prof[1];
        float stbdPeak = prof[2];
        float bestBroadside = Math.max(portPeak, stbdPeak);
        if (bestBroadside <= 0.1f || bestBroadside < bowWt * 1.32f) {
            return 0f;
        }
        float chosenRel;
        if (portPeak > stbdPeak * 1.45f) {
            chosenRel = prof[3];
        } else if (stbdPeak > portPeak * 1.45f) {
            chosenRel = prof[4];
        } else {
            // Symmetric broadside capital (e.g. Conquest): hold whichever broadside requires less turn (with 12-deg hysteresis)
            float errPort = Math.abs(shortestAngleDiff(currentTargetRelBearingDeg, prof[3]));
            float errStbd = Math.abs(shortestAngleDiff(currentTargetRelBearingDeg, prof[4]));
            chosenRel = (errPort <= errStbd + 12f && currentTargetRelBearingDeg >= -12f)
                    ? prof[3]
                    : (errStbd < errPort ? prof[4] : prof[3]);
        }
        com.fs.starfarer.api.combat.ShieldAPI shield = ship.getShield();
        if (shield != null
                && shield.getType() == com.fs.starfarer.api.combat.ShieldAPI.ShieldType.FRONT
                && fluxLevel >= 0.28f) {
            float maxFrontSafeRel = Math.max(15f, shield.getArc() * 0.38f);
            chosenRel = clamp(chosenRel, -maxFrontSafeRel, maxFrontSafeRel);
        }
        return chosenRel;
    }

    /**
     * Returns true when {@code ship}'s propulsion is flamed out or critically disabled ({@code >= 50%} thrust offline),
     * leaving the hull adrift or unable to maneuver out of rear-arc engine-sniping fire.
     */
    public static boolean isShipEnginesAdriftOrCrippled(ShipAPI ship) {
        if (ship == null || !ship.isAlive() || ship.isHulk() || ship.isStation() || ship.isStationModule()) {
            return false;
        }
        com.fs.starfarer.api.combat.ShipEngineControllerAPI ec = ship.getEngineController();
        if (ec == null) {
            return false;
        }
        return ec.isFlamedOut() || ec.computeDisabledFraction() >= 0.50f;
    }

    /**
     * Returns true when {@code ship} mounts a fixed {@code ShieldType.FRONT} (< 330 deg arc) with a slow hull turn
     * rate (<= 26 deg/s, e.g. line cruisers and capitals like {@code Champion}, {@code Eagle}, {@code Onslaught})
     * whose stern engines cannot rapidly pivot away from close-range blink flankers and must never turn tail in crisis.
     */
    public static boolean isSlowTurnFrontShieldHull(ShipAPI ship) {
        if (ship == null) return false;
        ShieldAPI shield = ship.getShield();
        if (shield == null || shield.getType() != ShieldAPI.ShieldType.FRONT) {
            return false;
        }
        return shield.getArc() < 330f && ship.getMaxTurnRate() <= 26f;
    }

    /**
     * Returns true when an enemy at {@code (ex, ey)} sits in {@code ship}'s unshielded flank/stern cone outside its
     * current {@code ShieldType.FRONT} arc (or outside {@code ShieldType.OMNI} coverage by {@code > 25 deg}), using
     * pure dot products (zero {@code CallLeafNoFP} trig and zero allocations).
     */
    public static boolean isPointInShipUnshieldedSternOrFlankCone(
            ShipAPI ship,
            float ex,
            float ey,
            float extraMarginDeg) {
        if (ship == null || ship.getLocation() == null) return false;
        ShieldAPI shield = ship.getShield();
        if (shield == null || shield.getType() == ShieldAPI.ShieldType.NONE) {
            return false;
        }
        float arc = shield.getArc();
        if (arc >= 340f) return false;
        float dx = ex - ship.getLocation().x;
        float dy = ey - ship.getLocation().y;
        float dSq = dx * dx + dy * dy;
        if (dSq < 1f) return false;
        float invD = 1.0f / (float) Math.sqrt(dSq);
        float refDeg = (shield.getType() == ShieldAPI.ShieldType.OMNI && shield.isOn())
                ? shield.getFacing()
                : ship.getFacing();
        float halfCov = Math.max(45f, Math.min(170f, arc * 0.5f - extraMarginDeg));
        if (shield.getType() == ShieldAPI.ShieldType.OMNI && !shield.isOn()) {
            // Omni shields rotate faster than hull turn rate, so only flag deep rear-hemisphere blind spots (> 115 deg)
            halfCov = Math.max(halfCov, 115f);
        }
        float cosHalf = fastCosDeg(halfCov);
        float cosRel = (dx * invD) * fastCosDeg(refDeg) + (dy * invD) * fastSinDeg(refDeg);
        return cosRel < cosHalf;
    }

    /**
     * Evaluates whether {@code ship} is currently inside a live direct-fire combat envelope (either within its own
     * direct-fire gun reach of a visible enemy OR within an enemy warship's live direct-fire gun reach), populating
     * {@code outThreat}:
     * <ul>
     *   <li>{@code outThreat[0]} = distance to primary threatening enemy</li>
     *   <li>{@code outThreat[1]} = world bearing (degrees {@code [0, 360)}) from {@code ship} toward that enemy</li>
     *   <li>{@code outThreat[2]} = maximum hostile direct-fire gun reach holding {@code ship} (or nearest threat's reach)</li>
     *   <li>{@code outThreat[3]} = {@code ship}'s own maximum direct-fire gun reach</li>
     * </ul>
     *
     * <p>Zero allocations and zero C2-unsafe trig; uses the flat per-frame {@code obsShips} snapshot when {@code engine != null}.
     * Close-range hostile warships that have blinked or flanked into a {@code FRONT}-shield hull's unshielded stern/engine
     * cone receive a physics-derived unshielded-lethality priority boost so {@code FACING_OVERRIDE} never pins the bow
     * toward a distant front-line target while point-blank blinkers strip the exposed engines.
     */
    public static boolean evaluateLiveDirectFireThreat(
            CombatEngineAPI engine,
            ShipAPI ship,
            ShipAPI focusEnemyHint,
            float[] outThreat) {
        if (ship == null || ship.getLocation() == null) {
            return false;
        }
        float elapsed = (engine != null) ? engine.getTotalElapsedTime(false) : 0f;
        // Spec 03 PERF-INV-02: Reuse per-ship threat vector across pre-advance & post-advance calls on the same frame
        // (and across a 2-frame / 30ms window in real live combat), cutting 60Hz O(N^2) bearing scans by up to 75%.
        float cacheTtl = (engine != null && elapsed > 0f && BattlefieldFirepowerEvaluator.isRealCombatEngine(engine))
                ? 0.030f
                : 1e-4f;
        float[] cachedSlot = (engine != null && elapsed > 0f) ? SHIP_DIRECT_THREAT_CACHE.get(ship) : null;
        if (cachedSlot != null && Math.abs(elapsed - cachedSlot[5]) < cacheTtl) {
            boolean hit = cachedSlot[4] > 0.5f;
            if (outThreat != null && outThreat.length >= 4) {
                outThreat[0] = cachedSlot[0];
                outThreat[1] = hit ? cachedSlot[1] : ship.getFacing();
                outThreat[2] = cachedSlot[2];
                outThreat[3] = cachedSlot[3];
            }
            return hit;
        }
        float sx = ship.getLocation().x;
        float sy = ship.getLocation().y;
        int myOwner = ship.getOwner();
        float ownGunReach = resolveCachedMaxNonMissileReach(ship, elapsed);
        float myRad = resolvePhysicalShieldOrHullRadius(ship);
        float wScale = getWeaponRangeScale(engine);

        ShieldAPI shield = ship.getShield();
        boolean hasFrontShield = shield != null
                && shield.getType() == ShieldAPI.ShieldType.FRONT
                && shield.getArc() < 330f;
        float shipFacing = ship.getFacing();
        float bowX = fastCosDeg(shipFacing);
        float bowY = fastSinDeg(shipFacing);
        float cosFrontHalf = hasFrontShield
                ? fastCosDeg(Math.max(45f, Math.min(165f, shield.getArc() * 0.5f - 6f)))
                : -1.0f;
        float sternAlertHorizon = 1020f * Math.max(1.0f, Math.min(1.6f, wScale)) + myRad;

        float bestThreatScore = -Float.MAX_VALUE;
        float bestDist = Float.MAX_VALUE;
        float bestDx = 0f;
        float bestDy = 0f;
        float maxHostileReachInEnvelope = 0f;
        boolean anyLiveDirectThreat = false;
        float frontThreatDist = Float.MAX_VALUE;

        if (focusEnemyHint != null && focusEnemyHint.isAlive() && !focusEnemyHint.isHulk()
                && focusEnemyHint.getOwner() != myOwner && focusEnemyHint.getLocation() != null) {
            float fdx = focusEnemyHint.getLocation().x - sx;
            float fdy = focusEnemyHint.getLocation().y - sy;
            float fDist = (float) Math.sqrt(fdx * fdx + fdy * fdy);
            float fEnemyGun = resolveCachedMaxNonMissileReach(focusEnemyHint, elapsed);
            float env = Math.max(ownGunReach * 1.10f, fEnemyGun * 1.14f) + myRad;
            if (fDist <= env) {
                anyLiveDirectThreat = true;
                maxHostileReachInEnvelope = Math.max(maxHostileReachInEnvelope, fEnemyGun);
                bestDist = fDist;
                bestDx = fdx;
                bestDy = fdy;
                frontThreatDist = fDist;
                bestThreatScore = 2500f - fDist * 0.35f + fEnemyGun * 0.25f;
            }
        }

        if (engine != null) {
            ensureFrameObstacleSnapshot(engine);
            int n = obsCount;
            for (int i = 0; i < n; i++) {
                if (obsIsHulk[i]) continue;
                int owner = obsOwners[i];
                if (owner == myOwner || owner == 100) continue;
                float edx = obsX[i] - sx;
                float edy = obsY[i] - sy;
                float distSq = edx * edx + edy * edy;
                float enemyGun = obsMaxGunReach[i];
                float env = Math.max(ownGunReach * 1.10f, enemyGun * 1.14f) + myRad;
                if (distSq > env * env) continue;
                float dist = (float) Math.sqrt(distSq);
                anyLiveDirectThreat = true;
                if (!obsOverloadedOrVenting[i] && dist <= enemyGun * 1.14f + myRad) {
                    if (enemyGun > maxHostileReachInEnvelope) {
                        maxHostileReachInEnvelope = enemyGun;
                    }
                    float cosRel = (dist > 1f) ? ((edx * bowX + edy * bowY) / dist) : 1.0f;
                    if (cosRel >= cosFrontHalf && dist < frontThreatDist) {
                        frontThreatDist = dist;
                    }
                }
                boolean isFocus = (obsShips[i] == focusEnemyHint);
                float score = (isFocus ? 2500f : 1200f) - dist * 0.35f + enemyGun * 0.25f;

                // Unshielded-Stern / Blink Engine-Sniper Priority (Spec 01 C2-INV-17):
                // When an active enemy warship penetrates inside sternAlertHorizon behind a FRONT-shielded hull's
                // unshielded flank/stern cone (and no enemy capital/cruiser is already point-blank < 520u on the bow),
                // boost its threat score by real unshielded engine exposure so FACING_OVERRIDE pivots the shield
                // before the exposed engines are flamed out!
                if (hasFrontShield && !obsOverloadedOrVenting[i] && dist <= sternAlertHorizon && dist <= enemyGun * 1.16f + myRad) {
                    float cosRel = (dist > 1f) ? ((edx * bowX + edy * bowY) / dist) : 1.0f;
                    if (cosRel < cosFrontHalf) {
                        float sternSeverity = clamp((cosFrontHalf - cosRel) / Math.max(0.25f, 1.0f + cosFrontHalf), 0f, 1.0f);
                        float proxWeight = clamp((sternAlertHorizon - dist) / Math.max(250f, sternAlertHorizon * 0.65f), 0.15f, 1.0f);
                        ShipAPI eShip = obsShips[i];
                        ShipSystemCoordinator.ShipSkillProfile eProf = (eShip != null)
                                ? ShipSystemCoordinator.getSkillProfile(eShip)
                                : null;
                        float blinkBonus = (eProf != null && eProf.category == ShipSystemCoordinator.ShipSkillCategory.BLINK_DISPLACER)
                                ? 340f
                                : 0f;
                        // Only yield bow shield if the frontal threat isn't point-blank (< dist * 0.72f and < 560u)
                        float frontPinDiscount = (frontThreatDist < 560f && frontThreatDist < dist * 0.85f) ? 0.42f : 1.0f;
                        score += (1420f + 920f * sternSeverity + blinkBonus) * proxWeight * frontPinDiscount;
                    }
                }
                if (score > bestThreatScore) {
                    bestThreatScore = score;
                    bestDist = dist;
                    bestDx = edx;
                    bestDy = edy;
                }
            }
        }

        float resolvedBearing = anyLiveDirectThreat ? fastAtan2Deg(bestDy, bestDx) : ship.getFacing();
        if (engine != null && elapsed > 0f) {
            if (cachedSlot == null) {
                cachedSlot = new float[]{bestDist, resolvedBearing, maxHostileReachInEnvelope, ownGunReach, anyLiveDirectThreat ? 1f : 0f, elapsed};
                SHIP_DIRECT_THREAT_CACHE.put(ship, cachedSlot);
            } else {
                cachedSlot[0] = bestDist;
                cachedSlot[1] = resolvedBearing;
                cachedSlot[2] = maxHostileReachInEnvelope;
                cachedSlot[3] = ownGunReach;
                cachedSlot[4] = anyLiveDirectThreat ? 1f : 0f;
                cachedSlot[5] = elapsed;
            }
        }
        if (outThreat != null && outThreat.length >= 4) {
            outThreat[0] = bestDist;
            outThreat[1] = resolvedBearing;
            outThreat[2] = maxHostileReachInEnvelope;
            outThreat[3] = ownGunReach;
        }
        return anyLiveDirectThreat;
    }

    private static final float[] THREAT_SCRATCH = new float[4];

    /**
     * Resolves the desired world combat facing (in degrees {@code [0, 360)}) that keeps {@code ship}'s primary
     * guns and shield oriented toward the active direct-fire threat ({@code Float.NaN} if no live direct-fire threat).
     */
    public static float resolveLiveCombatFacingOverrideDeg(
            CombatEngineAPI engine,
            ShipAPI ship,
            ShipAPI focusEnemyHint) {
        if (!evaluateLiveDirectFireThreat(engine, ship, focusEnemyHint, THREAT_SCRATCH)) {
            return Float.NaN;
        }
        float threatWorldDeg = THREAT_SCRATCH[1];
        float curTargetRel = shortestAngleDiff(ship.getFacing(), threatWorldDeg);
        float optRel = computeShipOptimalTargetRelBearingDeg(ship, curTargetRel, ship.getFluxLevel());
        float desiredWorld = (threatWorldDeg - optRel) % 360f;
        if (desiredWorld < 0f) desiredWorld += 360f;
        return desiredWorld;
    }

    private static float shortestAngleDiff(float fromDeg, float toDeg) {
        float d = (toDeg - fromDeg) % 360f;
        if (d > 180f) d -= 360f;
        if (d < -180f) d += 360f;
        return d;
    }

    private static float clamp(float v, float lo, float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }
}
