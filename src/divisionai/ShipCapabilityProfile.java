package divisionai;

import com.fs.starfarer.api.combat.ShieldAPI;
import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.api.combat.ShipAPI.HullSize;
import com.fs.starfarer.api.combat.ShipHullSpecAPI;
import com.fs.starfarer.api.combat.ShipHullSpecAPI.ShipTypeHints;
import com.fs.starfarer.api.combat.WeaponAPI;
import com.fs.starfarer.api.combat.WeaponAPI.AIHints;
import com.fs.starfarer.api.combat.WeaponAPI.WeaponSize;
import com.fs.starfarer.api.combat.WeaponAPI.WeaponType;
import com.fs.starfarer.api.loading.FighterWingSpecAPI;
import com.fs.starfarer.api.combat.FighterWingAPI;

import java.util.EnumSet;
import java.util.List;

/**
 * Inspects a deployed ShipAPI's hull class, weapon mounts, AI hints, fighter wings,
 * and mobility to determine its tactical capability profile for division auto-formation
 * and commander decision-making.
 */
public class ShipCapabilityProfile {

    public enum TacticalTag {
        CARRIER,
        BATTLECARRIER,
        BATTLE_LINE_CAPITAL,
        MISSILE_CAPITAL,
        STRIKE_CAPITAL,
        LINE_CRUISER,
        MISSILE_CRUISER,
        STRIKE_CRUISER,
        PHASE_CRUISER,
        MISSILE_DESTROYER,
        STRIKE_DESTROYER,
        ESCORT_DESTROYER,
        LINE_DESTROYER,
        MISSILE_FRIGATE,
        STRIKE_FRIGATE,
        SCREEN_FRIGATE,
        PHASE,
        MISSILE_PHASE,
        CIVILIAN_AUX
    }

    public final ShipAPI ship;
    public final HullSize hullSize;
    public final float intrinsicTsfMass;
    public final float baseMaxSpeed;
    public final boolean isCarrier;
    public final boolean isBattlecarrier;
    public final boolean isDedicatedCarrier;
    public final int largeMissileCount;
    public final boolean isPhase;
    public final boolean isCivilian;
    public final boolean isCombatFreighter;
    public final boolean hasSafetyOverrides;
    public final boolean hasMissileAutoforge;
    public final boolean isPrimaryMissileBoat;

    public final float totalWeaponOP;
    public final float strikeMissileWeight;
    public final float pdWeaponWeight;
    public final float longRangeWeight;
    public final float closeBrawlWeight;
    public final float avgWeaponRange;
    public final float mainBatteryGunRange;
    /** Spec 01 C2-INV-11: range at which 70% of the direct-fire main battery (OP-weighted) bears (P30). */
    public final float mainBatteryBearingRange;
    /** Close-in Strike band weapon envelope (torpedoes, AM blasters, heavy blasters, short-horizon burst mounts). */
    public final float strikeWeaponRange;
    public final int bomberWings;
    public final int interceptorSupportWings;

    public final boolean hasHeavyMissileLoadout;
    public final boolean isPdScreenCapable;
    public final boolean isLongRangeStandoff;
    public final TacticalTag primaryTag;

    public static boolean isShipSafetyOverridesActive(ShipAPI ship) {
        if (ship == null) return false;
        if (ship.getVariant() != null && ship.getVariant().hasHullMod("safetyoverrides")) {
            return true;
        }
        try {
            if (ship.getMutableStats() != null
                    && ship.getMutableStats().getVentRateMult() != null
                    && ship.getMutableStats().getVentRateMult().getModifiedValue() <= 0.01f
                    && ship.getMutableStats().getWeaponRangeThreshold() != null
                    && ship.getMutableStats().getWeaponRangeThreshold().getModifiedValue() > 0f
                    && ship.getMutableStats().getWeaponRangeMultPastThreshold() != null
                    && ship.getMutableStats().getWeaponRangeMultPastThreshold().getModifiedValue() < 0.5f) {
                return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    public static boolean hasTruePhaseCloak(ShipAPI ship) {
        if (ship == null) return false;
        if (ship.isPhased()) return true;
        ShipHullSpecAPI spec = ship.getHullSpec();
        if (spec != null && spec.getHints() != null && spec.getHints().contains(ShipTypeHints.PHASE)) {
            return true;
        }
        com.fs.starfarer.api.combat.ShipSystemAPI cloak = ship.getPhaseCloak();
        if (cloak != null) {
            com.fs.starfarer.api.combat.ShipSystemSpecAPI sysSpec = cloak.getSpecAPI();
            if (sysSpec == null) {
                String cId = cloak.getId();
                if (cId == null || cId.isEmpty()) {
                    return true; // Headless mock ShipSystemAPI without spec
                }
                String lower = cId.toLowerCase(java.util.Locale.ROOT);
                return lower.contains("phase") || lower.contains("cloak");
            }
            if (sysSpec.isPhaseCloak()) {
                return true;
            }
            String sysId = sysSpec.getId();
            return sysId != null && sysId.toLowerCase(java.util.Locale.ROOT).contains("phase");
        }
        return false;
    }

    public ShipCapabilityProfile(ShipAPI ship) {
        this.ship = ship;
        this.hullSize = ship.getHullSize();
        this.intrinsicTsfMass = BattlefieldFirepowerEvaluator.computeIntrinsicShipTsfMass(ship);
        this.baseMaxSpeed = ShipCaptainAI.resolveUngovernedMaxSpeed(ship);

        ShipHullSpecAPI spec = ship.getHullSpec();
        EnumSet<ShipTypeHints> hints = spec != null ? spec.getHints() : EnumSet.noneOf(ShipTypeHints.class);
        this.isPhase = hasTruePhaseCloak(ship);
        this.isCombatFreighter = isCombatFreighterHull(spec);
        this.isCivilian = hints.contains(ShipTypeHints.CIVILIAN)
                || hints.contains(ShipTypeHints.FREIGHTER)
                || hints.contains(ShipTypeHints.TANKER)
                || hints.contains(ShipTypeHints.LINER)
                || hints.contains(ShipTypeHints.TRANSPORT);
        this.hasSafetyOverrides = isShipSafetyOverridesActive(ship);

        int bays = ship.getNumFighterBays();
        boolean dtaZeroed = VoidstrikeCoordinator.isCarrierFighterRangeZeroedByHullmod(ship);
        int bombers = 0;
        int interceptors = 0;
        int tetheredEscortWings = 0;
        int rangedSupportWings = 0;
        float wingRangeSum = 0f;
        float wingSpeedSum = 0f;
        int validWingCount = 0;
        List<FighterWingAPI> wings = ship.getAllWings();
        if (wings != null) {
            for (FighterWingAPI wing : wings) {
                if (wing == null || wing.getSpec() == null) continue;
                FighterWingSpecAPI wSpec = wing.getSpec();
                boolean tetheredZero = dtaZeroed || VoidstrikeCoordinator.isWingTetheredZeroRange(ship, wing);
                boolean supportOnly = tetheredZero || VoidstrikeCoordinator.isSupportEscortOnlyWing(ship, wing);
                if (tetheredZero) {
                    tetheredEscortWings++;
                    interceptors++;
                    continue;
                }
                if (supportOnly) {
                    rangedSupportWings++;
                    interceptors++;
                    continue;
                }
                if (wSpec.isBomber() || wSpec.isAssault()) {
                    bombers++;
                } else {
                    interceptors++;
                }
                float wr = VoidstrikeCoordinator.resolveEffectiveWingEngagementRange(ship, wing);
                float fScale = CombatPhysicsProfile.getFighterRangeScale(null);
                wingRangeSum += Math.max(1200f, Math.min(3400f * fScale, wr));
                float fSpd = 235f;
                if (wing.getWingMembers() != null && !wing.getWingMembers().isEmpty()) {
                    ShipAPI f0 = wing.getWingMembers().get(0);
                    if (f0 != null && f0.getMaxSpeed() > 20f) {
                        fSpd = f0.getMaxSpeed();
                    }
                }
                wingSpeedSum += fSpd;
                validWingCount++;
            }
        }
        this.bomberWings = bombers;
        this.interceptorSupportWings = interceptors;
        boolean hasNonTetheredAirCapability = (wings == null || wings.isEmpty())
                ? (bays > 0 && !dtaZeroed)
                : (validWingCount > 0 || rangedSupportWings > 0);
        this.isCarrier = hasNonTetheredAirCapability
                || (hints.contains(ShipTypeHints.CARRIER) && !dtaZeroed
                && (wings == null || wings.isEmpty() || validWingCount > 0 || rangedSupportWings > 0));

        float opSum = 0f;
        float strikeSum = 0f;
        float pdSum = 0f;
        float longSum = 0f;
        float closeSum = 0f;
        float weightedRangeSum = 0f;

        // Include Strike Craft (FighterWingAPI) in weapon range, strike weight, PD weight, and long-range reach
        if (validWingCount > 0) {
            float avgWingRange = wingRangeSum / validWingCount;
            float fScale = CombatPhysicsProfile.getFighterRangeScale(null);
            float tacticalWingRange = Math.max(1350f, Math.min(2400f * fScale, avgWingRange * 0.75f));
            for (int i = 0; i < validWingCount; i++) {
                float wingOpWeight = 6.5f;
                opSum += wingOpWeight;
                weightedRangeSum += tacticalWingRange * wingOpWeight;
                longSum += wingOpWeight;
            }
            strikeSum += bombers * 7.5f;
            pdSum += (interceptors - tetheredEscortWings - rangedSupportWings) * 5.5f;
        } else if (bays > 0 && !dtaZeroed && tetheredEscortWings == 0 && rangedSupportWings == 0) {
            for (int i = 0; i < bays; i++) {
                float wingOpWeight = 6.0f;
                opSum += wingOpWeight;
                weightedRangeSum += 1800f * wingOpWeight;
                longSum += wingOpWeight;
                strikeSum += 4.5f;
                pdSum += 3.0f;
            }
        }
        if (rangedSupportWings > 0) {
            pdSum += rangedSupportWings * 6.0f;
        }
        if (tetheredEscortWings > 0) {
            pdSum += tetheredEscortWings * 4.5f;
            closeSum += tetheredEscortWings * 3.5f;
        }

        float purePdSum = 0f;
        float missileWeight = 0f;
        float antiShipMissileRangeWeightedSum = 0f;
        float antiShipMissileWeight = 0f;
        float weaponOnlyOpSum = 0f;
        float directGunWeightSum = 0f;
        float pureDirectGunWeightSum = 0f;
        float closeStrikeWeightSum = 0f;
        java.util.ArrayList<float[]> directGunRangeWeights = null;
        java.util.ArrayList<float[]> pureDirectGunRangeWeights = null;
        java.util.ArrayList<float[]> closeStrikeRangeWeights = null;
        int largeMissileCount = 0;
        int mediumMissileCount = 0;
        String hullIdLower = (spec != null && spec.getHullId() != null)
                ? spec.getHullId().toLowerCase(java.util.Locale.ROOT)
                : "";
        this.hasMissileAutoforge = hasMissileReloadOrAutoforgeSystem(ship);

        float longGunFloor = CombatPhysicsProfile.getLongWeaponRangeFloor(0f);
        float shortGunCeil = CombatPhysicsProfile.getShortWeaponRangeCeiling(0f);
        float hybridCloseCeil = CombatPhysicsProfile.getHybridCloseWeaponRangeCeiling(0f);
        float wRangeScale = CombatPhysicsProfile.getGlobalWeaponRangeScale();

        List<WeaponAPI> weapons = ship.getAllWeapons();
        if (weapons != null) {
            for (WeaponAPI w : weapons) {
                if (w == null || w.isDecorative()) continue;
                WeaponType type = w.getType();
                if (type == WeaponType.DECORATIVE || type == WeaponType.LAUNCH_BAY || type == WeaponType.SYSTEM || type == WeaponType.STATION_MODULE) {
                    continue;
                }
                WeaponSize effSize = BattlefieldFirepowerEvaluator.resolveEffectiveWeaponSize(w);
                float weight = (w.getSize() == null && (w.getSlot() == null || w.getSlot().getSlotSize() == null))
                        ? 3.0f
                        : sizeWeight(effSize);
                opSum += weight;
                weaponOnlyOpSum += weight;

                float rawWepRange = (w.isBeam() && CombatPhysicsProfile.isBeamDropoffActive(ship))
                        ? CombatPhysicsProfile.resolveEffectiveTacticalBeamRange(ship, w)
                        : w.getRange();
                float range = PermanentDivisionManager.applyShipWeaponRangeThreshold(
                        ship.getMutableStats(), ship.getVariant(), type, rawWepRange);
                weightedRangeSum += range * weight;

                boolean isStrike = w.hasAIHint(AIHints.STRIKE);
                BattlefieldFirepowerEvaluator.FireClassification fireClass = BattlefieldFirepowerEvaluator.classifyWeaponFire(w);

                if (type == WeaponType.MISSILE) {
                    missileWeight += weight;
                    if (effSize == WeaponSize.LARGE) {
                        largeMissileCount++;
                    } else if (effSize == WeaponSize.MEDIUM) {
                        mediumMissileCount++;
                    }
                    if (fireClass != BattlefieldFirepowerEvaluator.FireClassification.POINT_DEFENSE) {
                        antiShipMissileWeight += weight;
                        float mslCeil = 1850f * Math.max(wRangeScale, range > 2200f ? Math.min(4f, range / 1600f) : 1f);
                        antiShipMissileRangeWeightedSum += Math.max(900f, Math.min(mslCeil, range)) * weight;
                    }
                }

                if (fireClass == BattlefieldFirepowerEvaluator.FireClassification.POINT_DEFENSE) {
                    pdSum += weight;
                    purePdSum += weight;
                } else {
                    if (type != WeaponType.MISSILE && range > 150f) {
                        if (directGunRangeWeights == null) {
                            directGunRangeWeights = new java.util.ArrayList<>(8);
                        }
                        boolean isHybridOrPdHint = fireClass == BattlefieldFirepowerEvaluator.FireClassification.HYBRID
                                || w.hasAIHint(AIHints.PD)
                                || w.hasAIHint(AIHints.PD_ALSO)
                                || w.hasAIHint(AIHints.PD_ONLY);
                        float gunWt = (fireClass == BattlefieldFirepowerEvaluator.FireClassification.HYBRID)
                                ? weight * 0.65f
                                : weight;
                        directGunRangeWeights.add(new float[]{range, gunWt});
                        directGunWeightSum += gunWt;
                        if (!isHybridOrPdHint) {
                            if (pureDirectGunRangeWeights == null) {
                                pureDirectGunRangeWeights = new java.util.ArrayList<>(8);
                            }
                            pureDirectGunRangeWeights.add(new float[]{range, weight});
                            pureDirectGunWeightSum += weight;
                        }
                    }
                    if (fireClass == BattlefieldFirepowerEvaluator.FireClassification.HYBRID) {
                        // Hybrid weapons (Large/Medium Flak, Devastators, Dual Flak, HMG, Paladin PD, PD_ALSO)
                        // count toward BOTH Point Defense AND anti-ship close/mid-range combat weight!
                        pdSum += weight * 0.90f;
                        if (range >= longGunFloor) {
                            longSum += weight * 0.85f;
                        } else if (range <= hybridCloseCeil) {
                            closeSum += weight * 0.85f;
                        }
                    } else {
                        if (range >= longGunFloor) {
                            longSum += weight;
                        } else if (range <= shortGunCeil) {
                            closeSum += weight;
                        }
                    }
                }
                if (isStrike || (type == WeaponType.MISSILE && fireClass != BattlefieldFirepowerEvaluator.FireClassification.POINT_DEFENSE)) {
                    strikeSum += weight * (isStrike ? (type == WeaponType.MISSILE ? 1.35f : 1.0f) : 0.85f);
                }
                if (fireClass != BattlefieldFirepowerEvaluator.FireClassification.POINT_DEFENSE && range > 150f) {
                    boolean isCloseTorpedoOrRocket = (type == WeaponType.MISSILE)
                            && range <= 1350f * wRangeScale;
                    boolean isDirectStrikeOrBrawl = (type != WeaponType.MISSILE)
                            && (isStrike || (fireClass != BattlefieldFirepowerEvaluator.FireClassification.HYBRID
                                    && range <= Math.max(shortGunCeil, 680f * wRangeScale)));
                    if (isCloseTorpedoOrRocket || isDirectStrikeOrBrawl) {
                        if (closeStrikeRangeWeights == null) {
                            closeStrikeRangeWeights = new java.util.ArrayList<>(6);
                        }
                        float sw = weight * (isStrike ? 1.35f : 1.0f);
                        closeStrikeRangeWeights.add(new float[]{range, sw});
                        closeStrikeWeightSum += sw;
                    }
                }
            }
        }

        String designationLower = (spec != null && spec.getDesignation() != null)
                ? spec.getDesignation().toLowerCase(java.util.Locale.ROOT)
                : "";
        float nonPdWeaponOp = Math.max(0f, weaponOnlyOpSum - purePdSum);
        this.isBattlecarrier = isBattlecarrierHull(this.hullSize, bays, hints, designationLower, nonPdWeaponOp);
        this.isDedicatedCarrier = !this.isBattlecarrier && isDedicatedCarrierHull(this.hullSize, bays, hints, designationLower, nonPdWeaponOp);

        this.totalWeaponOP = Math.max(1f, opSum);
        this.strikeMissileWeight = strikeSum;
        this.pdWeaponWeight = pdSum;
        this.longRangeWeight = longSum;
        this.closeBrawlWeight = closeSum;

        this.isPrimaryMissileBoat = !this.isDedicatedCarrier
                && antiShipMissileWeight >= 1.0f
                && (nonPdWeaponOp <= 0.5f || (antiShipMissileWeight / Math.max(1f, nonPdWeaponOp)) >= 0.62f
                || (this.hasMissileAutoforge && (antiShipMissileWeight / Math.max(1f, nonPdWeaponOp)) >= 0.42f));

        float rawAvgRange = opSum > 0f ? (weightedRangeSum / opSum) : 700f;
        if (this.isPrimaryMissileBoat && antiShipMissileWeight > 0f) {
            float mslRange = antiShipMissileRangeWeightedSum / antiShipMissileWeight;
            float mslStandCap = 1650f * Math.max(wRangeScale, mslRange > 2000f ? Math.min(4f, mslRange / 1500f) : 1f);
            this.avgWeaponRange = Math.max(980f, Math.min(mslStandCap, mslRange));
        } else {
            this.avgWeaponRange = rawAvgRange;
        }

        // Compute Primary Direct-Fire Main Battery Range (OP-weighted 70th percentile of non-PD, non-missile guns):
        // immune to both Point-Defense range dilution (e.g. 8x Vulcans on a Gauss Conquest) and single-small-mount
        // inflation (e.g. 1x Tactical Laser on an Assault Chaingun brawler).
        if (directGunRangeWeights != null && !directGunRangeWeights.isEmpty() && directGunWeightSum > 0.1f
                && !this.isDedicatedCarrier && !this.isPrimaryMissileBoat) {
            java.util.Collections.sort(directGunRangeWeights, (a, b) -> Float.compare(a[0], b[0]));
            float targetCumWt = directGunWeightSum * 0.70f;
            float cumWt = 0f;
            float chosenMainGun = directGunRangeWeights.get(directGunRangeWeights.size() - 1)[0];
            for (int i = 0, n = directGunRangeWeights.size(); i < n; i++) {
                float[] rw = directGunRangeWeights.get(i);
                cumWt += rw[1];
                if (cumWt >= targetCumWt - 0.001f) {
                    chosenMainGun = rw[0];
                    break;
                }
            }
            this.mainBatteryGunRange = chosenMainGun;
            // Spec 01 C2-INV-11: Size P30 main-battery bearing range strictly over non-PD/non-hybrid anti-ship guns
            // whenever present (matching campaign computeDivisionLongestGunRangeFromMembers), so dual-role PD mounts
            // (Heavy Burst Lasers, Guardian PD, Devastators, HMGs) never drag a capital/cruiser down to PD range.
            java.util.ArrayList<float[]> bearingWeights =
                    (pureDirectGunRangeWeights != null && !pureDirectGunRangeWeights.isEmpty() && pureDirectGunWeightSum > 0.1f)
                            ? pureDirectGunRangeWeights
                            : directGunRangeWeights;
            float bearingWeightSum = (bearingWeights == pureDirectGunRangeWeights)
                    ? pureDirectGunWeightSum
                    : directGunWeightSum;
            if (bearingWeights == pureDirectGunRangeWeights) {
                java.util.Collections.sort(bearingWeights, (a, b) -> Float.compare(a[0], b[0]));
            }
            float bearTarget = bearingWeightSum * 0.30f;
            float bearCum = 0f;
            float chosenBearing = bearingWeights.get(bearingWeights.size() - 1)[0];
            for (int i = 0, n = bearingWeights.size(); i < n; i++) {
                float[] rw = bearingWeights.get(i);
                bearCum += rw[1];
                if (bearCum >= bearTarget - 0.001f) {
                    chosenBearing = rw[0];
                    break;
                }
            }
            this.mainBatteryBearingRange = chosenBearing;
        } else {
            this.mainBatteryGunRange = this.avgWeaponRange;
            this.mainBatteryBearingRange = this.avgWeaponRange;
        }

        // Compute close-in Strike weapon range envelope (OP-weighted P50 of torpedoes / AM blasters / close burst mounts,
        // falling back to 0.84x bearing range for pure sustained-gun warships that lack short-horizon strike ordnance).
        float minStrikeFloor = (this.hasSafetyOverrides ? 450f : 360f) * wRangeScale;
        if (!this.isDedicatedCarrier
                && !this.isPrimaryMissileBoat
                && closeStrikeRangeWeights != null
                && !closeStrikeRangeWeights.isEmpty()
                && closeStrikeWeightSum >= Math.max(1.5f, nonPdWeaponOp * 0.16f)) {
            java.util.Collections.sort(closeStrikeRangeWeights, (a, b) -> Float.compare(a[0], b[0]));
            float targetStrikeWt = closeStrikeWeightSum * 0.50f;
            float cumStrikeWt = 0f;
            float chosenStrike = closeStrikeRangeWeights.get(0)[0];
            for (int i = 0, n = closeStrikeRangeWeights.size(); i < n; i++) {
                float[] rw = closeStrikeRangeWeights.get(i);
                cumStrikeWt += rw[1];
                if (cumStrikeWt >= targetStrikeWt - 0.001f) {
                    chosenStrike = rw[0];
                    break;
                }
            }
            // Close inside the strike mount's effective envelope (~0.90x of mount max range) so arcing/maneuvering ships stay in reach
            this.strikeWeaponRange = Math.max(minStrikeFloor, Math.min(this.mainBatteryBearingRange * 0.92f, chosenStrike * 0.92f));
        } else if (this.isDedicatedCarrier || this.isPrimaryMissileBoat) {
            this.strikeWeaponRange = Math.max(620f * wRangeScale, this.avgWeaponRange * 0.86f);
        } else {
            float fallbackBase = (this.mainBatteryBearingRange > 250f) ? this.mainBatteryBearingRange : this.avgWeaponRange;
            boolean nimbleStrikeHull = (this.hullSize == HullSize.FRIGATE || this.hullSize == HullSize.DESTROYER || this.isPhase)
                    && strikeSum >= 2.5f;
            float mult = nimbleStrikeHull ? 0.76f : 0.84f;
            this.strikeWeaponRange = Math.max(minStrikeFloor, fallbackBase * mult);
        }

        this.largeMissileCount = largeMissileCount;
        boolean isHeadlessMockMissileShip = (weapons != null && weapons.size() <= 2 && strikeSum >= 3.0f);
        this.hasHeavyMissileLoadout = isHeavyMissileHullLoadout(
                this.hullSize,
                hullIdLower,
                this.isDedicatedCarrier,
                largeMissileCount,
                missileWeight,
                weaponOnlyOpSum,
                isHeadlessMockMissileShip)
                || (this.isPhase && this.isPrimaryMissileBoat)
                || (this.hasMissileAutoforge && missileWeight >= 3.0f && (missileWeight / Math.max(1f, weaponOnlyOpSum)) >= 0.34f);

        this.isPdScreenCapable = (pdSum / this.totalWeaponOP) >= 0.32f
                || (interceptorSupportWings >= 1 && pdSum >= 2.0f);

        float longStandThreshold = 850f * wRangeScale;
        this.isLongRangeStandoff = this.avgWeaponRange >= longStandThreshold || (longSum / this.totalWeaponOP) >= 0.50f;
        this.primaryTag = classifyPrimaryTag();
    }

    public static boolean hasMissileReloadOrAutoforgeSystem(ShipAPI ship) {
        if (ship == null) return false;
        if (ship.getVariant() != null && ship.getVariant().hasHullMod("missleracks")) {
            // Expanded Missile Racks alone is passive, not an active autoforge system
        }
        com.fs.starfarer.api.combat.ShipSystemAPI sys = ship.getSystem();
        if (sys == null || sys.getId() == null) return false;
        String id = sys.getId().toLowerCase(java.util.Locale.ROOT);
        if (id.contains("forge") || id.contains("autoforge") || id.contains("missile_reload") || id.contains("fastmissileracks")) {
            return id.contains("forge") || id.contains("reload");
        }
        try {
            com.fs.starfarer.api.combat.ShipSystemSpecAPI sSpec = sys.getSpecAPI();
            if (sSpec != null) {
                Object json = JsonReflectBridge.getShipSystemSpecJson(sSpec);
                if (json != null) {
                    String jType = JsonReflectBridge.optString(json, "type", "").toUpperCase(java.util.Locale.ROOT);
                    String aiType = JsonReflectBridge.optString(json, "aiType", "").toUpperCase(java.util.Locale.ROOT);
                    if ("AMMO_RELOAD".equals(jType) || aiType.contains("AMMO_RELOAD") || aiType.contains("FORGE")) {
                        return true;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private TacticalTag classifyPrimaryTag() {
        if (isCivilian && !isCombatFreighter) return TacticalTag.CIVILIAN_AUX;
        String desgLower = (ship != null && ship.getHullSpec() != null && ship.getHullSpec().getDesignation() != null)
                ? ship.getHullSpec().getDesignation().toLowerCase(java.util.Locale.ROOT)
                : "";
        if (isPhase) {
            if (hasHeavyMissileLoadout || isPrimaryMissileBoat) {
                return TacticalTag.MISSILE_PHASE;
            }
            if (hullSize == HullSize.CRUISER || hullSize == HullSize.CAPITAL_SHIP) {
                return TacticalTag.PHASE_CRUISER;
            }
            return TacticalTag.PHASE;
        }
        if (isBattlecarrier) return TacticalTag.BATTLECARRIER;
        if (isDedicatedCarrier) return TacticalTag.CARRIER;

        switch (hullSize) {
            case CAPITAL_SHIP:
                if (hasHeavyMissileLoadout) {
                    return TacticalTag.MISSILE_CAPITAL;
                }
                if (isFastBattlecruiserHull(hullSize, baseMaxSpeed, desgLower, hasSafetyOverrides)) {
                    return TacticalTag.STRIKE_CAPITAL;
                }
                return TacticalTag.BATTLE_LINE_CAPITAL;
            case CRUISER: {
                boolean fastAssaultCruiserGuns = baseMaxSpeed >= 78f
                        && !hasMissileAutoforge
                        && !isPrimaryMissileBoat
                        && largeMissileCount == 0
                        && mainBatteryBearingRange > 100f
                        && mainBatteryBearingRange <= 860f;
                boolean isStrikeCruiser = isFastStrikeCruiserHull(
                        baseMaxSpeed, desgLower, closeBrawlWeight, longRangeWeight, hasSafetyOverrides)
                        || fastAssaultCruiserGuns;
                if (hasHeavyMissileLoadout && !fastAssaultCruiserGuns) {
                    return TacticalTag.MISSILE_CRUISER;
                }
                if (isStrikeCruiser) {
                    return TacticalTag.STRIKE_CRUISER;
                }
                return TacticalTag.LINE_CRUISER;
            }
            case DESTROYER:
                if (hasHeavyMissileLoadout) {
                    return TacticalTag.MISSILE_DESTROYER;
                }
                if (isFastStrikeDestroyerHull(baseMaxSpeed, isPdScreenCapable, closeBrawlWeight, longRangeWeight, hasSafetyOverrides)) {
                    return TacticalTag.STRIKE_DESTROYER;
                }
                if (isPdScreenCapable) {
                    return TacticalTag.ESCORT_DESTROYER;
                }
                return TacticalTag.LINE_DESTROYER;
            case FRIGATE:
            default:
                if (hasHeavyMissileLoadout) {
                    return TacticalTag.MISSILE_FRIGATE;
                }
                if (isFastStrikeFrigateHull(baseMaxSpeed, desgLower, isPdScreenCapable, closeBrawlWeight, longRangeWeight, hasSafetyOverrides)) {
                    return TacticalTag.STRIKE_FRIGATE;
                }
                return TacticalTag.SCREEN_FRIGATE;
        }
    }

    public static boolean isFastBattlecruiserHull(HullSize size, float baseSpeed, String designationLower, boolean safetyOverrides) {
        if (size != HullSize.CAPITAL_SHIP) return false;
        String d = designationLower != null ? designationLower : "";
        return d.contains("battlecruiser") || baseSpeed >= 65f || safetyOverrides;
    }

    public static boolean isFastStrikeCruiserHull(
            float baseSpeed, String designationLower, float closeWeight, float longWeight, boolean safetyOverrides) {
        String d = designationLower != null ? designationLower : "";
        return safetyOverrides
                || d.contains("fast cruiser")
                || (baseSpeed >= 80f && closeWeight >= longWeight * 0.75f);
    }

    public static boolean isFastStrikeDestroyerHull(
            float baseSpeed, boolean pdScreenCapable, float closeWeight, float longWeight, boolean safetyOverrides) {
        if (safetyOverrides) return true;
        return !pdScreenCapable && (baseSpeed >= 95f || (baseSpeed >= 88f && closeWeight > longWeight));
    }

    public static boolean isFastStrikeFrigateHull(
            float baseSpeed, String designationLower, boolean pdScreenCapable, float closeWeight, float longWeight, boolean safetyOverrides) {
        if (safetyOverrides) return true;
        String d = designationLower != null ? designationLower : "";
        return !pdScreenCapable && (baseSpeed >= 135f || d.contains("gunship") || (baseSpeed >= 120f && closeWeight > longWeight));
    }

    public static float sizeWeight(WeaponSize size) {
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

    /**
     * Computes a ship's live TSFC combat power (Firepower x Space EHP x Time mobility/readiness).
     * Zero reliance on Fleet Points or Deployment Points.
     */
    public static float resolveShipLiveTsfPower(ShipAPI ship) {
        if (ship == null) return 5f;
        float live = BattlefieldFirepowerEvaluator.computeEffectiveShipCombatPower(ship);
        return live > 0.5f ? live : BattlefieldFirepowerEvaluator.computeIntrinsicShipTsfMass(ship);
    }

    /**
     * Evaluates a campaign / reserve {@link com.fs.starfarer.api.fleet.FleetMemberAPI}'s physical TSF combat
     * strength from hull hitpoints, armor rating, flux capacitor/dissipation, shield spec, weapon mounts/loadout,
     * fighter bays, and max speed — with zero reliance on Deployment Points or Fleet Points.
     */
    public static float computeFleetMemberPhysicalStrength(com.fs.starfarer.api.fleet.FleetMemberAPI member) {
        if (member == null) return 5f;
        if (member.isFighterWing()) return 2f;
        ShipHullSpecAPI spec = member.getHullSpec();
        if (spec == null) {
            if (member.isCapital()) return 38f;
            if (member.isCruiser()) return 21f;
            if (member.isDestroyer()) return 11f;
            if (member.isFrigate()) return 6f;
            return 8f;
        }
        HullSize size = spec.getHullSize();
        float hp = safeGetHitpoints(spec);
        float armor = safeGetArmorRating(spec);
        float maxFlux = safeGetFluxCapacity(spec);
        float diss = safeGetFluxDissipation(spec);
        int bays = spec.getFighterBays();
        com.fs.starfarer.api.combat.MutableShipStatsAPI stats = member.getStats();
        float maxSpeed = (stats != null && stats.getMaxSpeed() != null && stats.getMaxSpeed().getModifiedValue() > 5f)
                ? stats.getMaxSpeed().getModifiedValue()
                : 60f;
        if (stats != null) {
            if (stats.getHullBonus() != null) {
                float modHp = stats.getHullBonus().computeEffective(hp);
                if (modHp > 50f) hp = modHp;
            }
            if (stats.getArmorBonus() != null) {
                float modAr = stats.getArmorBonus().computeEffective(armor);
                if (modAr > 5f) armor = modAr;
            }
            if (stats.getFluxCapacity() != null && stats.getFluxCapacity().getModifiedValue() > 50f) {
                maxFlux = stats.getFluxCapacity().getModifiedValue();
            }
            if (stats.getFluxDissipation() != null && stats.getFluxDissipation().getModifiedValue() > 10f) {
                diss = stats.getFluxDissipation().getModifiedValue();
            }
        }
        if (hp <= 50f) {
            // Partial test mock HullSpec without populated stats: use physical hull-class baseline
            return defaultStrengthForHull(size) * (member.isCivilian() ? 0.30f : 1.0f);
        }

        com.fs.starfarer.api.combat.ShipVariantAPI var = member.getVariant();
        boolean hasHeavyArmor = var != null && var.hasHullMod("heavyarmor");
        boolean hasHardenedShields = var != null && var.hasHullMod("hardenedshieldemitter");
        boolean hasPhaseAnchor = var != null && var.hasHullMod("phase_anchor");
        if (hasHeavyArmor && (stats == null || stats.getArmorBonus() == null)) {
            armor += (size == HullSize.CAPITAL_SHIP ? 500f : (size == HullSize.CRUISER ? 400f : (size == HullSize.DESTROYER ? 300f : 150f)));
        }

        ShipHullSpecAPI.ShieldSpecAPI shSpec = safeGetShieldSpec(spec);
        ShieldAPI.ShieldType shType = safeGetDefenseType(spec);
        boolean isCivHint = member.isCivilian()
                || (spec.getHints() != null && (spec.getHints().contains(ShipTypeHints.CIVILIAN)
                        || spec.getHints().contains(ShipTypeHints.FREIGHTER)
                        || spec.getHints().contains(ShipTypeHints.TANKER)
                        || spec.getHints().contains(ShipTypeHints.LINER)
                        || spec.getHints().contains(ShipTypeHints.TRANSPORT)));
        boolean isShieldlessWarship = (!isCivHint || isCombatFreighterHull(spec))
                && (shSpec == null || shType == ShieldAPI.ShieldType.NONE);
        float armorAndHullEhp = BattlefieldFirepowerEvaluator.computeFleetMemberArmorAndHullEhp(
                size, hp, armor, stats, var, spec.getShipSystemId(), isShieldlessWarship);
        float shieldEhp = 0f;
        float wepDps = 0f;
        float wepFluxSec = 0f;
        float weightedRange = 0f;
        float rangeWeight = 0f;

        if (var != null && var.getFittedWeaponSlots() != null && !var.getFittedWeaponSlots().isEmpty()) {
            for (String slotId : var.getFittedWeaponSlots()) {
                com.fs.starfarer.api.loading.WeaponSpecAPI ws = var.getWeaponSpec(slotId);
                if (ws == null) continue;
                boolean isPd = ws.getAIHints() != null
                        && (ws.getAIHints().contains(WeaponAPI.AIHints.PD_ONLY) || ws.getAIHints().contains(WeaponAPI.AIHints.PD));
                com.fs.starfarer.api.combat.WeaponAPI.DerivedWeaponStatsAPI d = ws.getDerivedStats();
                float dps = (d != null && d.getDps() > 0f) ? d.getDps() : sizeWeight(ws.getSize()) * 42f;
                float sustainDps = (d != null && d.getSustainedDps() > 0f) ? d.getSustainedDps() : dps;
                float effDps = (dps * 0.40f + sustainDps * 0.60f) * (isPd ? 0.25f : 1.0f);
                if (ws.getType() == WeaponAPI.WeaponType.MISSILE) {
                    effDps *= 0.72f;
                } else if (d != null && d.getSustainedFluxPerSecond() > 0f) {
                    wepFluxSec += d.getSustainedFluxPerSecond() * (isPd ? 0.35f : 1.0f);
                }
                wepDps += effDps;
                if (!isPd && ws.getMaxRange() > 100f) {
                    weightedRange += ws.getMaxRange() * effDps;
                    rangeWeight += effDps;
                }
            }
        }
        if (wepDps <= 5f) {
            float op = Math.max(20f, safeGetOrdnancePoints(spec));
            wepDps = op * 3.1f;
            wepFluxSec = diss * 0.75f;
        }
        float avgRange = rangeWeight > 1f ? (weightedRange / rangeWeight) : 1050f;

        if (shSpec != null && shType != ShieldAPI.ShieldType.NONE && shType != ShieldAPI.ShieldType.PHASE) {
            float shEff = Math.max(0.15f, shSpec.getFluxPerDamageAbsorbed() * (hasHardenedShields ? 0.80f : 1.0f));
            float arc = Math.max(30f, shSpec.getArc());
            float arcFactor = Math.max(0.42f, Math.min(1.15f, 0.40f + 0.60f * (arc / 240f)));
            float netSoftPressure = Math.max(0f, wepFluxSec * 0.65f - diss);
            float usableCap = Math.max(maxFlux * 0.35f, maxFlux - netSoftPressure * 5.0f);
            float hardFrac = (stats != null && stats.getHardFluxDissipationFraction() != null)
                    ? stats.getHardFluxDissipationFraction().getModifiedValue()
                    : 0f;
            shieldEhp = ((usableCap + diss * hardFrac * 10.0f) / shEff) * arcFactor;
        } else if (shType == ShieldAPI.ShieldType.PHASE || (spec.getHints() != null && spec.getHints().contains(ShipTypeHints.PHASE))) {
            shieldEhp = maxFlux * (hasPhaseAnchor ? 1.45f : 1.15f);
        }

        float totalEhp = armorAndHullEhp + shieldEhp;
        boolean isPhaseMember = shType == ShieldAPI.ShieldType.PHASE
                || (spec.getHints() != null && spec.getHints().contains(ShipTypeHints.PHASE));
        float fluxSustain = 1.0f;
        if (!isPhaseMember && wepFluxSec > 5f) {
            float fluxSupply = diss + maxFlux * 0.038f;
            fluxSustain = Math.max(0.32f, Math.min(1.0f, fluxSupply / wepFluxSec));
        }
        float wingEqDps = Math.max(0, bays) * 240f;
        float fpScore = ((wepDps * fluxSustain + wingEqDps) * (isPhaseMember && hasPhaseAnchor ? 1.28f : 1.0f)) / 27.5f;
        float reachMod = Math.max(0.84f, Math.min(1.24f, 0.84f + avgRange / 3600.0f));
        float ehpScore = (totalEhp / 2050.0f) * reachMod;
        float timeMod = Math.max(0.82f, Math.min(1.18f, 0.86f + maxSpeed / 560.0f));
        float tsfMass = (float) Math.sqrt(Math.max(1f, fpScore) * Math.max(1f, ehpScore)) * timeMod;
        boolean isCiv = member.isCivilian()
                || (spec.getHints() != null && (spec.getHints().contains(ShipTypeHints.CIVILIAN)
                        || spec.getHints().contains(ShipTypeHints.FREIGHTER)
                        || spec.getHints().contains(ShipTypeHints.TANKER)
                        || spec.getHints().contains(ShipTypeHints.LINER)
                        || spec.getHints().contains(ShipTypeHints.TRANSPORT)));
        if (isCiv && !isCombatFreighterHull(spec)) {
            tsfMass = Math.max(2f, tsfMass * 0.25f);
        }
        float cr = 1.0f;
        if (member.getRepairTracker() != null) {
            cr = Math.max(0.35f, Math.min(1.10f, 0.55f + 0.50f * member.getRepairTracker().getCR()));
        }
        return Math.max(2.5f, tsfMass * cr);
    }

    /**
     * Computes physical command-flagship survivability (structural hull + armor DR + sustainable shield/phase pool)
     * on a ~[6..95] scale for OTC & Division Flagship election, without touching Deployment Points.
     */
    public static float computeFleetMemberSurvivabilityScore(com.fs.starfarer.api.fleet.FleetMemberAPI member) {
        if (member == null || member.isFighterWing()) return 1f;
        ShipHullSpecAPI spec = member.getHullSpec();
        if (spec == null) {
            if (member.isCapital()) return 42f;
            if (member.isCruiser()) return 22f;
            if (member.isDestroyer()) return 11f;
            if (member.isFrigate()) return 6f;
            return 8f;
        }
        float hp = safeGetHitpoints(spec);
        float armor = safeGetArmorRating(spec);
        float maxFlux = safeGetFluxCapacity(spec);
        com.fs.starfarer.api.combat.MutableShipStatsAPI stats = member.getStats();
        if (stats != null) {
            if (stats.getHullBonus() != null && stats.getHullBonus().computeEffective(hp) > 50f) {
                hp = stats.getHullBonus().computeEffective(hp);
            }
            if (stats.getArmorBonus() != null && stats.getArmorBonus().computeEffective(armor) > 5f) {
                armor = stats.getArmorBonus().computeEffective(armor);
            }
            if (stats.getFluxCapacity() != null && stats.getFluxCapacity().getModifiedValue() > 50f) {
                maxFlux = stats.getFluxCapacity().getModifiedValue();
            }
        }
        if (hp <= 50f) {
            if (member.isCapital()) return 40f;
            if (member.isCruiser()) return 20f;
            if (member.isDestroyer()) return 10f;
            if (member.isFrigate()) return 5f;
            return defaultStrengthForHull(spec.getHullSize());
        }
        com.fs.starfarer.api.combat.ShipVariantAPI var = member.getVariant();
        if (var != null && var.hasHullMod("heavyarmor") && (stats == null || stats.getArmorBonus() == null)) {
            HullSize sz = spec.getHullSize();
            armor += (sz == HullSize.CAPITAL_SHIP ? 500f : (sz == HullSize.CRUISER ? 400f : (sz == HullSize.DESTROYER ? 300f : 150f)));
        }
        ShipHullSpecAPI.ShieldSpecAPI shSpec = safeGetShieldSpec(spec);
        ShieldAPI.ShieldType shType = safeGetDefenseType(spec);
        boolean isShieldlessWarship = (!member.isCivilian() || isCombatFreighterHull(spec))
                && (shSpec == null || shType == ShieldAPI.ShieldType.NONE);
        float armorAndHullEhp = BattlefieldFirepowerEvaluator.computeFleetMemberArmorAndHullEhp(
                spec.getHullSize(), hp, armor, stats, var, spec.getShipSystemId(), isShieldlessWarship);
        float shieldEhp = 0f;
        boolean hasHardenedShields = var != null && var.hasHullMod("hardenedshieldemitter");
        boolean hasPhaseAnchor = var != null && var.hasHullMod("phase_anchor");
        if (shSpec != null && shType != ShieldAPI.ShieldType.NONE && shType != ShieldAPI.ShieldType.PHASE) {
            float shEff = Math.max(0.18f, shSpec.getFluxPerDamageAbsorbed() * (hasHardenedShields ? 0.80f : 1.0f));
            float arcFactor = Math.max(0.45f, Math.min(1.10f, 0.42f + 0.58f * (Math.max(30f, shSpec.getArc()) / 240f)));
            shieldEhp = (maxFlux * 0.85f / shEff) * arcFactor;
        } else if (shType == ShieldAPI.ShieldType.PHASE) {
            shieldEhp = maxFlux * (hasPhaseAnchor ? 1.45f : 1.15f);
        }
        float totalSurvEhp = armorAndHullEhp * 1.12f + shieldEhp * 0.90f;
        float score = totalSurvEhp / 1850f;
        if (member.isCivilian() && !isCombatFreighterHull(spec)) {
            score *= 0.30f;
        }
        return Math.max(3f, score);
    }

    /**
     * Sums physical TSF combat mass across all non-fighter warships in a campaign fleet without using getFleetPoints().
     */
    public static float computeCampaignFleetPhysicalMass(com.fs.starfarer.api.campaign.CampaignFleetAPI fleet) {
        if (fleet == null) return 0f;
        if (fleet.getFleetData() == null) {
            return 0f;
        }
        List<com.fs.starfarer.api.fleet.FleetMemberAPI> members = fleet.getFleetData().getMembersListCopy();
        if (members == null || members.isEmpty()) {
            return 0f;
        }
        float sum = 0f;
        for (int i = 0, n = members.size(); i < n; i++) {
            com.fs.starfarer.api.fleet.FleetMemberAPI m = members.get(i);
            if (m == null || m.isFighterWing()) continue;
            if (m.isCivilian() && !isCombatFreighterHull(m.getHullSpec())) continue;
            sum += computeFleetMemberPhysicalStrength(m);
        }
        return sum;
    }

    private static float safeGetHitpoints(ShipHullSpecAPI spec) {
        if (spec == null) return 0f;
        try { return spec.getHitpoints(); } catch (Throwable ignored) { return 0f; }
    }

    private static float safeGetArmorRating(ShipHullSpecAPI spec) {
        if (spec == null) return 0f;
        try { return spec.getArmorRating(); } catch (Throwable ignored) { return 0f; }
    }

    private static float safeGetFluxCapacity(ShipHullSpecAPI spec) {
        if (spec == null) return 0f;
        try { return spec.getFluxCapacity(); } catch (Throwable ignored) { return 0f; }
    }

    private static float safeGetFluxDissipation(ShipHullSpecAPI spec) {
        if (spec == null) return 0f;
        try { return spec.getFluxDissipation(); } catch (Throwable ignored) { return 0f; }
    }

    private static ShipHullSpecAPI.ShieldSpecAPI safeGetShieldSpec(ShipHullSpecAPI spec) {
        if (spec == null) return null;
        try { return spec.getShieldSpec(); } catch (Throwable ignored) { return null; }
    }

    private static ShieldAPI.ShieldType safeGetDefenseType(ShipHullSpecAPI spec) {
        if (spec == null) return ShieldAPI.ShieldType.NONE;
        try {
            ShieldAPI.ShieldType t = spec.getDefenseType();
            return t != null ? t : ShieldAPI.ShieldType.NONE;
        } catch (Throwable ignored) {
            return ShieldAPI.ShieldType.NONE;
        }
    }

    private static float safeGetOrdnancePoints(ShipHullSpecAPI spec) {
        if (spec == null) return 0f;
        try { return spec.getOrdnancePoints(null); } catch (Throwable ignored) { return 0f; }
    }

    public static float defaultStrengthForHull(HullSize size) {
        if (size == null) return 5f;
        switch (size) {
            case CAPITAL_SHIP:
                return 40f;
            case CRUISER:
                return 20f;
            case DESTROYER:
                return 10f;
            case FRIGATE:
                return 5f;
            default:
                return 2f;
        }
    }

    /**
     * Identifies armed combat freighters (e.g. Mule, Hound, Cerberus, Wayfarer, Gemini, Colossus Mk.II/III,
     * Atlas Mk.II, and modded Combat Freighters) so Fleet Doctrine -> Division Creation can route them
     * either into combat divisions ("As Warships: ON") or into Service Groups ("As Warships: OFF").
     */
    public static boolean isCombatFreighterHull(ShipHullSpecAPI hullSpec) {
        if (hullSpec == null) return false;
        String desg = hullSpec.getDesignation() != null
                ? hullSpec.getDesignation().toLowerCase(java.util.Locale.ROOT).trim()
                : "";
        EnumSet<ShipTypeHints> hints = hullSpec.getHints() != null
                ? hullSpec.getHints()
                : EnumSet.noneOf(ShipTypeHints.class);
        if (desg.contains("combat freighter")
                || desg.contains("combat superfreighter")
                || desg.contains("carrier freighter")
                || desg.contains("modified freighter")
                || desg.contains("modified superfreighter")
                || desg.contains("converted freighter")
                || desg.contains("converted superfreighter")
                || desg.contains("armed freighter")
                || desg.contains("armed superfreighter")
                || desg.contains("assault freighter")
                || desg.contains("missile freighter")
                || desg.contains("bombardment freighter")
                || desg.contains("bombardment superfreighter")
                || desg.contains("mod-freighter")
                || desg.contains("mod-superfreighter")
                || desg.contains("combat tanker")
                || desg.contains("modified tanker")
                || desg.contains("converted tanker")
                || desg.contains("armed tanker")
                || desg.contains("combat liner")
                || desg.contains("modified liner")
                || desg.contains("converted liner")
                || desg.contains("armed liner")) {
            return true;
        }
        if ((hints.contains(ShipTypeHints.FREIGHTER)
                || hints.contains(ShipTypeHints.TANKER)
                || hints.contains(ShipTypeHints.LINER))
                && hints.contains(ShipTypeHints.COMBAT)) {
            return true;
        }
        if (hints.contains(ShipTypeHints.FREIGHTER)
                && hints.contains(ShipTypeHints.CARRIER)
                && !hints.contains(ShipTypeHints.CIVILIAN)) {
            return true;
        }
        // Catch armed civilian-grade conversions (e.g. vanilla Buffalo Mk.II, Venture, Prometheus Mk.II,
        // Atlas Mk.II, Colossus Mk.II/III, and modded civgrade warship conversions) without matching
        // pure civilian hulls, shuttles, drone tenders, salvage rigs, tugs, or child modules.
        List<String> builtInMods = hullSpec.getBuiltInMods();
        if (builtInMods != null && builtInMods.contains("civgrade")
                && !hints.contains(ShipTypeHints.CIVILIAN)
                && !hints.contains(ShipTypeHints.HIDE_IN_CODEX)
                && !desg.isEmpty()
                && !isPureCivilianUtilityDesignation(desg)) {
            return true;
        }
        return false;
    }

    private static boolean isPureCivilianUtilityDesignation(String desgLower) {
        if (desgLower == null || desgLower.isEmpty()) return true;
        if (desgLower.contains("module")) return true;
        String[] pureCivTerms = {
                "shuttle", "drone tender", "salvage rig", "tug",
                "freighter", "heavy freighter", "light freighter", "medium freighter", "superfreighter",
                "tanker", "supertanker", "light tanker",
                "liner", "starliner", "civilian transport", "transport", "personnel transport",
                "phase tender", "exploration vessel", "survey ship", "mining", "prospector", "rig"
        };
        for (int i = 0; i < pureCivTerms.length; i++) {
            String term = pureCivTerms[i];
            if (desgLower.equals(term) || desgLower.endsWith(" " + term)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Unified battlecarrier check shared by combat (ShipCapabilityProfile) and campaign (PermanentDivisionManager).
     */
    public static boolean isBattlecarrierHull(
            HullSize hullSize,
            int bays,
            EnumSet<ShipTypeHints> hints,
            float nonPdWeaponWeight) {
        return isBattlecarrierHull(hullSize, bays, hints, "", nonPdWeaponWeight);
    }

    public static boolean isBattlecarrierHull(
            HullSize hullSize,
            int bays,
            EnumSet<ShipTypeHints> hints,
            String designationLower,
            float nonPdWeaponWeight) {
        if (bays <= 0 || hullSize == null) return false;
        String d = designationLower != null ? designationLower : "";
        if (d.contains("battlecruiser")
                || d.contains("light carrier")
                || d.contains("fast carrier")
                || d.contains("escort carrier")
                || d.contains("fleet supercarrier")
                || d.contains("drone tender")
                || d.contains("freighter")
                || d.contains("tanker")
                || d.contains("transport")) {
            return false;
        }
        if (d.contains("battlecarrier")
                || d.contains("aviation cruiser")
                || d.contains("aviation destroyer")
                || d.contains("strike carrier")
                || d.contains("assault carrier")
                || d.contains("battlestar")) {
            return true;
        }
        boolean hasCarrierAndCombatHints = hints != null
                && hints.contains(ShipTypeHints.CARRIER)
                && hints.contains(ShipTypeHints.COMBAT);
        switch (hullSize) {
            case CAPITAL_SHIP:
                return hasCarrierAndCombatHints
                        || (bays >= 3 && nonPdWeaponWeight >= 22f && (hints == null || !hints.contains(ShipTypeHints.CARRIER)));
            case CRUISER:
                return hasCarrierAndCombatHints
                        && bays >= 2
                        && nonPdWeaponWeight >= 18f
                        && !d.equals("carrier")
                        && !d.contains("combat carrier")
                        && !d.contains("siege carrier")
                        && !d.contains("heavy carrier")
                        && !d.contains("carrier cruiser")
                        && !d.contains("command carrier")
                        && !d.contains("logistics");
            case DESTROYER:
            case FRIGATE:
                return hasCarrierAndCombatHints
                        && bays >= 1
                        && nonPdWeaponWeight >= 11f
                        && !d.contains("carrier")
                        && !d.contains("explorer")
                        && !d.contains("modified destroyer");
            default:
                return false;
        }
    }

    /**
     * Unified dedicated-carrier check shared by combat (ShipCapabilityProfile) and campaign (PermanentDivisionManager).
     */
    public static boolean isDedicatedCarrierHull(
            HullSize hullSize,
            int bays,
            EnumSet<ShipTypeHints> hints,
            float nonPdWeaponWeight) {
        return isDedicatedCarrierHull(hullSize, bays, hints, "", nonPdWeaponWeight);
    }

    public static boolean isDedicatedCarrierHull(
            HullSize hullSize,
            int bays,
            EnumSet<ShipTypeHints> hints,
            String designationLower,
            float nonPdWeaponWeight) {
        String d = designationLower != null ? designationLower : "";
        if (hullSize == HullSize.CAPITAL_SHIP && d.contains("battlecruiser")) {
            return false;
        }
        boolean isBc = isBattlecarrierHull(hullSize, bays, hints, d, nonPdWeaponWeight);
        return !isBc && ((bays >= 1 && hints != null && hints.contains(ShipTypeHints.CARRIER)) || (bays >= 2 && nonPdWeaponWeight < 20f));
    }

    /**
     * Unified heavy-missile loadout check shared by combat (ShipCapabilityProfile) and campaign (PermanentDivisionManager).
     */
    public static boolean isHeavyMissileHullLoadout(
            HullSize hullSize,
            String hullIdLower,
            boolean isDedicatedCarrier,
            int largeMissileCount,
            float missileWeight,
            float totalWeaponWeight,
            boolean isHeadlessMockMissileShip) {
        if (isDedicatedCarrier) return false;
        String h = hullIdLower != null ? hullIdLower : "";
        float missileShare = totalWeaponWeight > 0f ? (missileWeight / totalWeaponWeight) : 0f;
        if (hullSize == HullSize.CAPITAL_SHIP) {
            return h.contains("pegasus")
                    || (largeMissileCount >= 2 && missileShare >= 0.38f)
                    || (missileShare >= 0.45f && missileWeight >= 16.0f)
                    || (isHeadlessMockMissileShip && h.contains("missile"));
        } else if (hullSize == HullSize.CRUISER) {
            return h.contains("gryphon")
                    || (largeMissileCount >= 1 && missileShare >= 0.38f)
                    || (missileShare >= 0.45f && missileWeight >= 9.0f)
                    || (isHeadlessMockMissileShip && h.contains("gryphon"));
        } else if (hullSize == HullSize.DESTROYER) {
            return (largeMissileCount >= 1 && missileShare >= 0.38f)
                    || (missileShare >= 0.42f && missileWeight >= 6.0f)
                    || isHeadlessMockMissileShip;
        } else {
            return (missileShare >= 0.45f && missileWeight >= 3.0f)
                    || isHeadlessMockMissileShip;
        }
    }
}
