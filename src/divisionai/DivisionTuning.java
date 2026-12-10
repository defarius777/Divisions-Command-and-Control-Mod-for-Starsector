package divisionai;

import divisionai.DivisionModel.BattleGroupState;

import java.util.Arrays;

/**
 * Spec 05 (DST-INV-01): the one home for division-AI values that the Battle Testing Harness tunes.
 *
 * <p>Every field starts at the literal it replaced, so the shipped defaults reproduce the hand-set script exactly.
 * Game code only reads these fields. Only the harness writes them, through {@link #set}, {@link #setAt} and
 * {@link #setTuningId}: a plain {@code switch} over ids, with zero {@code java.lang.reflect}
 * ({@code ScriptClassLoader}-safe). No other class in {@code divisionai} may call those writers (DST-INV-08).</p>
 *
 * <p>Authority-split values are {@code float[AUTHORITY_COUNT]} arrays indexed by {@link #authorityIndex}. A split
 * stays at four equal entries until a tuning run earns a per-authority value on held-out bouts (DST-INV-05).</p>
 *
 * <p>Ids equal field names. Spec 05 section 2 lists each group's ids with their current values; change both together.</p>
 */
public final class DivisionTuning {

    /** Names the value set in use; reported in BATTLE SUMMARY as {@code tuning=<id>}. Bump on every write-back. */
    public static String TUNING_ID = "baseline-2026-12";

    /** Number of {@code PermanentDivisionManager.OtcAuthority} values; length of every authority-split array. */
    public static final int AUTHORITY_COUNT = 4;

    private DivisionTuning() {
    }

    // ------------------------------------------------------------------------------------------------------------
    // G1a: haul-out entry (DivisionCommanderAI.isUnderHighFluxPressure)
    // ------------------------------------------------------------------------------------------------------------

    /** Division average flux at or above which it rotates out to vent (floor under the commander's rotation threshold). */
    public static float haulEntryFluxFloor = 0.64f;
    /** The same floor under the Skirmish-and-Withdraw engagement discipline. */
    public static float haulEntryFluxFloorSkirmish = 0.54f;
    /** A member counts as endangered at or above this flux level. */
    public static float memberHighFlux = 0.66f;
    /** ...or below this hull level while also at or above {@link #memberLowHullFlux}. */
    public static float memberLowHull = 0.58f;
    /** Flux level paired with {@link #memberLowHull}. */
    public static float memberLowHullFlux = 0.40f;
    /** Crossfire cordon index at or above which the division counts as inside a crossfire cordon. */
    public static float crossfireCordonEntry = 0.36f;
    /** Multi-ship extraction: minimum division average flux once half or more of the members are endangered. */
    public static float multiShipExtractionFlux = 0.48f;
    /** Multi-ship extraction: local force ratio below which it applies (alternatives: cordon, high flux). */
    public static float multiShipExtractionForceRatio = 0.85f;
    /** Multi-ship extraction: average flux at or above which it applies whatever the force ratio. */
    public static float multiShipExtractionHighFlux = 0.56f;

    // ------------------------------------------------------------------------------------------------------------
    // G1b: haul-out hold & release (DivisionCommanderAI.trySelectWithdrawalOrVentIntent, step 2)
    // ------------------------------------------------------------------------------------------------------------

    /** Keep rotating while average flux stays at or above this multiple of the commander's rotation threshold. */
    public static final float[] haulHoldRotationMult = {0.52f, 0.52f, 0.52f, 0.52f};
    /** Crossfire hold: keep rotating at or above this average flux... */
    public static float haulHoldCordonAvgFlux = 0.22f;
    /** ...with the most fluxed member at or above this level... */
    public static float haulHoldCordonMaxFlux = 0.48f;
    /** ...inside a crossfire cordon at or above this index. */
    public static float haulHoldCordonIndex = 0.34f;
    /** Deep-cordon hold: keep rotating inside a cordon at or above this index... */
    public static float haulHoldDeepCordonIndex = 0.40f;
    /** ...while average flux is at or above this level. */
    public static float haulHoldDeepCordonAvgFlux = 0.30f;
    /** Minimum vent dwell (Spec 01 C2-INV-25): seconds a fresh rotation is held in a contested fight. */
    public static float ventDwellSeconds = 3.2f;
    /** The dwell applies while the local force ratio is below this. */
    public static float ventDwellMaxForceRatio = 1.30f;
    /** The dwell applies while average flux is at or above this. */
    public static float ventDwellMinFlux = 0.34f;
    /** Winning release (Spec 01 C2-INV-04): release once average flux is below this... */
    public static final float[] releaseAvgFlux = {0.42f, 0.42f, 0.42f, 0.42f};
    /** ...the most fluxed member is below this... */
    public static final float[] releaseMaxMemberFlux = {0.56f, 0.56f, 0.56f, 0.56f};
    /** ...and the local force ratio is at or above this. */
    public static final float[] releaseForceRatio = {1.35f, 1.35f, 1.35f, 1.35f};
    /** A relief-rank front may re-engage once the crossfire cordon index is below this... */
    public static float frontRankReengageCordon = 0.30f;
    /** ...and average flux is below this. */
    public static float frontRankReengageFlux = 0.48f;
    /** Low-flux guard: with average flux below this... */
    public static float lowFluxGuardAvgFlux = 0.28f;
    /** ...and the most fluxed member below this, trade space instead of hauling out (nothing to vent). */
    public static float lowFluxGuardMaxFlux = 0.52f;

    // ------------------------------------------------------------------------------------------------------------
    // Id registry (harness read/write path)
    // ------------------------------------------------------------------------------------------------------------

    /** Every tunable id, in spec order. */
    public static final String[] IDS = {
            "haulEntryFluxFloor",
            "haulEntryFluxFloorSkirmish",
            "memberHighFlux",
            "memberLowHull",
            "memberLowHullFlux",
            "crossfireCordonEntry",
            "multiShipExtractionFlux",
            "multiShipExtractionForceRatio",
            "multiShipExtractionHighFlux",
            "haulHoldRotationMult",
            "haulHoldCordonAvgFlux",
            "haulHoldCordonMaxFlux",
            "haulHoldCordonIndex",
            "haulHoldDeepCordonIndex",
            "haulHoldDeepCordonAvgFlux",
            "ventDwellSeconds",
            "ventDwellMaxForceRatio",
            "ventDwellMinFlux",
            "releaseAvgFlux",
            "releaseMaxMemberFlux",
            "releaseForceRatio",
            "frontRankReengageCordon",
            "frontRankReengageFlux",
            "lowFluxGuardAvgFlux",
            "lowFluxGuardMaxFlux"
    };

    /** Index into authority-split arrays for this battle group (0 when the group or its authority is unknown). */
    public static int authorityIndex(BattleGroupState group) {
        if (group == null || group.authority == null) {
            return 0;
        }
        int ordinal = group.authority.ordinal();
        return (ordinal >= 0 && ordinal < AUTHORITY_COUNT) ? ordinal : 0;
    }

    /** Number of entries behind an id: {@link #AUTHORITY_COUNT} for authority-split values, 1 for scalars, 0 if unknown. */
    public static int size(String id) {
        if (id == null) {
            return 0;
        }
        float[] arr = arrayFor(id);
        if (arr != null) {
            return arr.length;
        }
        return isScalarId(id) ? 1 : 0;
    }

    /** Value of a scalar id, or entry 0 of an authority-split id. */
    public static float get(String id) {
        return getAt(id, 0);
    }

    /** Value of one entry; scalars only have index 0. Throws on an unknown id or index. */
    public static float getAt(String id, int index) {
        if (id == null) {
            throw new IllegalArgumentException("null tuning id");
        }
        float[] arr = arrayFor(id);
        if (arr != null) {
            return arr[index];
        }
        if (index != 0) {
            throw new IllegalArgumentException("scalar tuning id has no index " + index + ": " + id);
        }
        switch (id) {
            case "haulEntryFluxFloor": return haulEntryFluxFloor;
            case "haulEntryFluxFloorSkirmish": return haulEntryFluxFloorSkirmish;
            case "memberHighFlux": return memberHighFlux;
            case "memberLowHull": return memberLowHull;
            case "memberLowHullFlux": return memberLowHullFlux;
            case "crossfireCordonEntry": return crossfireCordonEntry;
            case "multiShipExtractionFlux": return multiShipExtractionFlux;
            case "multiShipExtractionForceRatio": return multiShipExtractionForceRatio;
            case "multiShipExtractionHighFlux": return multiShipExtractionHighFlux;
            case "haulHoldCordonAvgFlux": return haulHoldCordonAvgFlux;
            case "haulHoldCordonMaxFlux": return haulHoldCordonMaxFlux;
            case "haulHoldCordonIndex": return haulHoldCordonIndex;
            case "haulHoldDeepCordonIndex": return haulHoldDeepCordonIndex;
            case "haulHoldDeepCordonAvgFlux": return haulHoldDeepCordonAvgFlux;
            case "ventDwellSeconds": return ventDwellSeconds;
            case "ventDwellMaxForceRatio": return ventDwellMaxForceRatio;
            case "ventDwellMinFlux": return ventDwellMinFlux;
            case "frontRankReengageCordon": return frontRankReengageCordon;
            case "frontRankReengageFlux": return frontRankReengageFlux;
            case "lowFluxGuardAvgFlux": return lowFluxGuardAvgFlux;
            case "lowFluxGuardMaxFlux": return lowFluxGuardMaxFlux;
            default:
                throw new IllegalArgumentException("unknown tuning id: " + id);
        }
    }

    /**
     * Harness only. Sets a scalar id, or every entry of an authority-split id (the shared value).
     * Returns false for an unknown id.
     */
    public static boolean set(String id, float value) {
        if (id == null) {
            return false;
        }
        float[] arr = arrayFor(id);
        if (arr != null) {
            Arrays.fill(arr, value);
            return true;
        }
        switch (id) {
            case "haulEntryFluxFloor": haulEntryFluxFloor = value; return true;
            case "haulEntryFluxFloorSkirmish": haulEntryFluxFloorSkirmish = value; return true;
            case "memberHighFlux": memberHighFlux = value; return true;
            case "memberLowHull": memberLowHull = value; return true;
            case "memberLowHullFlux": memberLowHullFlux = value; return true;
            case "crossfireCordonEntry": crossfireCordonEntry = value; return true;
            case "multiShipExtractionFlux": multiShipExtractionFlux = value; return true;
            case "multiShipExtractionForceRatio": multiShipExtractionForceRatio = value; return true;
            case "multiShipExtractionHighFlux": multiShipExtractionHighFlux = value; return true;
            case "haulHoldCordonAvgFlux": haulHoldCordonAvgFlux = value; return true;
            case "haulHoldCordonMaxFlux": haulHoldCordonMaxFlux = value; return true;
            case "haulHoldCordonIndex": haulHoldCordonIndex = value; return true;
            case "haulHoldDeepCordonIndex": haulHoldDeepCordonIndex = value; return true;
            case "haulHoldDeepCordonAvgFlux": haulHoldDeepCordonAvgFlux = value; return true;
            case "ventDwellSeconds": ventDwellSeconds = value; return true;
            case "ventDwellMaxForceRatio": ventDwellMaxForceRatio = value; return true;
            case "ventDwellMinFlux": ventDwellMinFlux = value; return true;
            case "frontRankReengageCordon": frontRankReengageCordon = value; return true;
            case "frontRankReengageFlux": frontRankReengageFlux = value; return true;
            case "lowFluxGuardAvgFlux": lowFluxGuardAvgFlux = value; return true;
            case "lowFluxGuardMaxFlux": lowFluxGuardMaxFlux = value; return true;
            default:
                return false;
        }
    }

    /**
     * Harness only. Sets one entry of an authority-split id (index = {@code OtcAuthority.ordinal()}),
     * or a scalar id at index 0. Returns false for an unknown id or an out-of-range index.
     */
    public static boolean setAt(String id, int index, float value) {
        if (id == null) {
            return false;
        }
        float[] arr = arrayFor(id);
        if (arr != null) {
            if (index < 0 || index >= arr.length) {
                return false;
            }
            arr[index] = value;
            return true;
        }
        return index == 0 && set(id, value);
    }

    /** Harness only. Labels the value set under test (shows in BATTLE SUMMARY). */
    public static void setTuningId(String tuningId) {
        if (tuningId != null && !tuningId.trim().isEmpty()) {
            TUNING_ID = tuningId.trim();
        }
    }

    private static float[] arrayFor(String id) {
        switch (id) {
            case "haulHoldRotationMult": return haulHoldRotationMult;
            case "releaseAvgFlux": return releaseAvgFlux;
            case "releaseMaxMemberFlux": return releaseMaxMemberFlux;
            case "releaseForceRatio": return releaseForceRatio;
            default: return null;
        }
    }

    private static boolean isScalarId(String id) {
        for (int i = 0; i < IDS.length; i++) {
            if (IDS[i].equals(id)) {
                return arrayFor(id) == null;
            }
        }
        return false;
    }
}
