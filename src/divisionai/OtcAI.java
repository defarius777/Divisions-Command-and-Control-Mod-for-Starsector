package divisionai;

import com.fs.starfarer.api.combat.BattleObjectiveAPI;
import com.fs.starfarer.api.combat.CollisionGridAPI;
import com.fs.starfarer.api.combat.CombatEngineAPI;
import com.fs.starfarer.api.combat.CombatFleetManagerAPI;
import com.fs.starfarer.api.combat.CombatTaskManagerAPI;
import com.fs.starfarer.api.combat.FogOfWarAPI;
import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.api.combat.ShipwideAIFlags;
import com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags;
import com.fs.starfarer.api.combat.WeaponAPI;
import com.fs.starfarer.api.combat.WeaponAPI.AIHints;
import com.fs.starfarer.api.combat.WeaponAPI.WeaponType;
import com.fs.starfarer.api.fleet.FleetMemberAPI;
import divisionai.DivisionModel.BattlePhase;
import divisionai.DivisionModel.BattleGroupState;
import divisionai.DivisionModel.DivisionArchetype;
import divisionai.DivisionModel.DivisionState;
import divisionai.DivisionModel.MissionContextType;
import divisionai.PermanentDivisionManager.DivisionMissionType;
import divisionai.PermanentDivisionManager.OtcPlay;
import org.lwjgl.util.vector.Vector2f;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Force-level OTC AI:
 *  1. Updates division telemetry (centroid, spread/cohesion, flux/hull pressure, strike ammo,
 *     and local overmatch via CombatEngineAPI's spatial grid iterator).
 *  2. Evaluates battle-wide force ratios, endangered friendly divisions, and high-value enemy
 *     divisions.
 *  3. Chooses the Battle Group operational phase, designates Main Effort and Reserve divisions,
 *     and issues battle-wide directives logged to the player's combat feed.
 */
public class OtcAI {

    private static final float LOCAL_EVAL_DIAMETER = 4600f; // 2300u radius around division centroid
    private static final float MIN_PHASE_DWELL = 10f;

    /**
     * Returns true when the current battle is a Pursuit / Escape engagement
     * ({@link MissionContextType#INTERCEPTION} or {@link MissionContextType#REARGUARD_ACTION}).
     * Fleet-wide formations and cross-map wave hijacking are disabled in pursuit battles.
     */
    public static boolean isPursuitBattle(CombatEngineAPI engine, BattleGroupState group) {
        if (group != null
                && (group.missionContext == MissionContextType.INTERCEPTION
                || group.missionContext == MissionContextType.REARGUARD_ACTION)) {
            return true;
        }
        if (engine != null) {
            int side = (group != null) ? group.side : 0;
            MissionContextType ctxType = DivisionAutoFormer.detectMissionContext(engine, side);
            if (ctxType == MissionContextType.INTERCEPTION || ctxType == MissionContextType.REARGUARD_ACTION) {
                if (group != null) {
                    group.missionContext = ctxType;
                }
                return true;
            }
        }
        return false;
    }

    /**
     * Returns the primary forward march Y direction for {@code group}.
     * In Starsector pursuit battles ({@link MissionContextType#INTERCEPTION} or {@link MissionContextType#REARGUARD_ACTION}),
     * BOTH sides spawn in the southern half facing 90 deg North (+Y) and advance/escape toward the top edge (+Y).
     */
    public static float getBattleGroupForwardDirY(BattleGroupState group) {
        if (group != null
                && (group.missionContext == MissionContextType.INTERCEPTION
                || group.missionContext == MissionContextType.REARGUARD_ACTION)) {
            return 1f;
        }
        return (group == null || group.side == 0) ? 1f : -1f;
    }

    /**
     * Returns the safe fallback / retirement Y direction for {@code group}.
     * When being pursued ({@link MissionContextType#REARGUARD_ACTION}), the pursuing enemy is behind us in the South (-Y)
     * and our escape exit is the North edge (+Y), so retirement / reserve fallback moves North (+1f).
     * When pursuing ({@link MissionContextType#INTERCEPTION}), safe fallback is South (-1f).
     */
    public static float getBattleGroupRetreatDirY(BattleGroupState group) {
        if (group != null) {
            if (group.missionContext == MissionContextType.REARGUARD_ACTION) {
                return 1f;
            }
            if (group.missionContext == MissionContextType.INTERCEPTION) {
                return -1f;
            }
        }
        return (group == null || group.side == 0) ? -1f : 1f;
    }

    /**
     * Classifies a newly deployed ship's pursuit spawn zone:
     * {@code -1} = Deploy Left (port flank edge, facing ~0 deg East),
     * {@code +1} = Deploy Right (starboard flank edge, facing ~180 deg West),
     * {@code  0} = Deploy Center / Regular (bottom edge, facing ~90 deg North).
     */
    public static int resolveShipPursuitSpawnZone(CombatEngineAPI engine, ShipAPI ship) {
        if (ship == null || ship.getLocation() == null) return 0;
        double rad = Math.toRadians(ship.getFacing());
        float cos = (float) Math.cos(rad);
        float sin = (float) Math.sin(rad);
        float mapW = (engine != null && engine.getMapWidth() > 0f) ? engine.getMapWidth() : 18000f;
        float x = ship.getLocation().x;
        if (Math.abs(cos) > Math.abs(sin)) {
            if (cos > 0.5f && x < -mapW * 0.18f) {
                return -1;
            }
            if (cos < -0.5f && x > mapW * 0.18f) {
                return 1;
            }
        }
        return 0;
    }

    public static void updateTelemetry(CombatEngineAPI engine, BattleGroupState battleGroup) {
        if (engine != null) {
            float now = engine.getTotalElapsedTime(false);
            if (BattlefieldFirepowerEvaluator.lastRoseUpdateEngine != engine
                    || Math.abs(now - BattlefieldFirepowerEvaluator.lastRoseUpdateTime) > 1e-4f
                    || BattlefieldFirepowerEvaluator.getRoseCount() == 0) {
                BattlefieldFirepowerEvaluator.updateBattlefieldRoses(engine, now);
            }
        }
        float fleetWeightedX = 0f;
        float fleetWeightedY = 0f;
        float totalFriendlyFp = 0f;

        float preSeedFriendlyFp = 0f;
        for (DivisionState d : battleGroup.divisions) {
            if (d != null && !d.getAliveMembers().isEmpty()) {
                preSeedFriendlyFp += d.totalFpStrength;
            }
        }
        if (preSeedFriendlyFp > 1f && battleGroup.totalFriendlyStrength < 1f) {
            battleGroup.totalFriendlyStrength = preSeedFriendlyFp;
        }
        if (!battleGroup.isPassiveOpposingView) {
            DivisionNomenclature.advanceBattleGroupDynamicNomenclature(engine, battleGroup);
            BattlefieldFirepowerEvaluator.updateEnemyReinforcementCorridor(engine, battleGroup);
        }

        if (!battleGroup.isPassiveOpposingView && battleGroup.side == 0) {
            DivisionCommanderAI.syncPlayerObjectiveAssignmentsForGroup(engine, battleGroup);
            DivisionCommanderAI.syncPlayerWaypointAssignmentsForGroup(engine, battleGroup);
        }

        float otcCmdWeightedX = 0f;
        float otcCmdWeightedY = 0f;
        float otcCmdDivFp = 0f;
        int otcCmdDivCount = 0;

        for (DivisionState div : battleGroup.divisions) {
            if (!battleGroup.isPassiveOpposingView || (div.id != null && div.id.startsWith("unassigned_"))) {
                updateSingleDivisionTelemetry(engine, battleGroup, div);
            }
            if (!div.isUnableDivision && !div.getAliveMembers().isEmpty()) {
                fleetWeightedX += div.centroid.x * div.totalFpStrength;
                fleetWeightedY += div.centroid.y * div.totalFpStrength;
                totalFriendlyFp += div.totalFpStrength;
                if (!isDivisionUnderPlayerOverride(div)) {
                    otcCmdWeightedX += div.centroid.x * div.totalFpStrength;
                    otcCmdWeightedY += div.centroid.y * div.totalFpStrength;
                    otcCmdDivFp += div.totalFpStrength;
                    if (div.isAbleCombatEffective()) {
                        otcCmdDivCount++;
                    }
                }
            }
        }
        battleGroup.otcCommandedDivisionCount = otcCmdDivCount;
        if (otcCmdDivFp > 0.5f) {
            battleGroup.otcTaskGroupCentroid.set(otcCmdWeightedX / otcCmdDivFp, otcCmdWeightedY / otcCmdDivFp);
        } else if (totalFriendlyFp > 0.5f) {
            battleGroup.otcTaskGroupCentroid.set(fleetWeightedX / totalFriendlyFp, fleetWeightedY / totalFriendlyFp);
        }

        float frontlineWeightedX = 0f;
        float frontlineWeightedY = 0f;
        float frontlineFp = 0f;
        float sumFleetLiveFp = 0f;
        float sumFleetInRangeFp = 0f;
        for (DivisionState div : battleGroup.divisions) {
            if (!div.isAbleCombatEffective()) continue;
            sumFleetLiveFp += div.liveFirepowerScore;
            sumFleetInRangeFp += div.inRangeFirepowerScore;
            if (div.currentIntent != DivisionModel.DivisionIntentType.HOLD_IN_RESERVE
                    && div.currentIntent != DivisionModel.DivisionIntentType.HAUL_OUT_TO_VENT
                    && div.currentIntent != DivisionModel.DivisionIntentType.BREAK_OFF_AND_RETIRE
                    && div.currentIntent != DivisionModel.DivisionIntentType.RUN_THE_GAUNTLET) {
                float lineW = div.totalFpStrength;
                if (otcCmdDivFp > 0.5f
                        && isDivisionUnderPlayerOverride(div)
                        && !div.isAssaultObjectiveOrder()
                        && !div.underDirectEnemyOrder
                        && !div.underDirectEscortOrder
                        && DivisionUiWidgets.distance(div.centroid, battleGroup.otcTaskGroupCentroid) > 3200f) {
                    lineW = 0f;
                }
                if (lineW > 0f) {
                    frontlineWeightedX += div.centroid.x * lineW;
                    frontlineWeightedY += div.centroid.y * lineW;
                    frontlineFp += lineW;
                }
            }
        }
        battleGroup.fleetLiveFirepower = sumFleetLiveFp;
        battleGroup.fleetInRangeFirepower = sumFleetInRangeFp;
        battleGroup.fleetFirepowerUptime = (sumFleetLiveFp > 1f)
                ? Math.min(1f, sumFleetLiveFp > 0f ? sumFleetInRangeFp / sumFleetLiveFp : 0f)
                : 0f;

        if (battleGroup.isPassiveOpposingView) {
            if (totalFriendlyFp > 1f) {
                battleGroup.fleetCentroid.set(fleetWeightedX / totalFriendlyFp, fleetWeightedY / totalFriendlyFp);
                battleGroup.totalFriendlyStrength = totalFriendlyFp;
                battleGroup.otcCommandedStrength = totalFriendlyFp;
                battleGroup.otcTheaterFriendlyStrength = totalFriendlyFp;
                battleGroup.otcTaskGroupCentroid.set(battleGroup.fleetCentroid);
            }
            return;
        }

        updateIndependentShipsAndFleetCentroid(
                engine, battleGroup, fleetWeightedX, fleetWeightedY, totalFriendlyFp,
                otcCmdWeightedX, otcCmdWeightedY, otcCmdDivFp);
        DynamicBattleMusicController.updateBattleGroupEngagementTelemetry(battleGroup);
        updateReserveAndEngagementCorridors(engine, battleGroup, frontlineWeightedX, frontlineWeightedY, frontlineFp);
    }

    private static void updateSingleDivisionTelemetry(
            CombatEngineAPI engine,
            BattleGroupState battleGroup,
            DivisionState div) {
        List<ShipAPI> alive = div.getAliveMembers();
        div.detachedStragglerIds.clear();
        if (alive.isEmpty()) {
            div.coreMemberCount = 0;
            div.ableMemberCount = 0;
            div.retreatingMemberCount = 0;
            div.retreatingFraction = 0f;
            div.isUnableDivision = true;
            div.coreFpRatio = 1f;
            div.localFriendlyStrength = 0f;
            div.localEnemyStrength = 0f;
            div.localForceRatio = 1f;
            div.incomingAlphaThreat = 0f;
            div.incomingShortDotThreat = 0f;
            div.incomingSustainedDotThreat = 0f;
            div.incomingPdThreat = 0f;
            div.crossfireCordonIndex = 0f;
            div.smoothedDangerScore = 0f;
            div.activeWeaponFiringRatio = 0f;
            div.violentContactIntensity = 0f;
            div.engagedFpMass = 0f;
            return;
        }

        int ableCount = 0;
        int retreatingCount = 0;
        float ableWeightSum = 0f;
        boolean[] shipUnable = new boolean[alive.size()];
        for (int i = 0; i < alive.size(); i++) {
            ShipAPI s = alive.get(i);
            boolean unable = DivisionState.isShipUnable(s);
            shipUnable[i] = unable;
            if (unable) {
                retreatingCount++;
            } else {
                ableCount++;
                ableWeightSum += ShipCapabilityProfile.resolveShipFpStrength(s);
            }
        }
        div.ableMemberCount = ableCount;
        div.retreatingMemberCount = retreatingCount;
        div.retreatingFraction = (float) retreatingCount / Math.max(1, alive.size());
        div.isUnableDivision = (ableCount == 0 || div.retreatingFraction >= 0.65f);

        div.stationKeepingRadius = DivisionAutoFormer.computeStationKeepingRadius(
                div.archetype,
                Math.max(1, ableCount > 0 ? ableCount : alive.size()),
                DivisionAutoFormer.resolvePhysicsAwareStationSpacing(div),
                div.stationKeepingMult,
                div.commander.stationKeepingStrictness);

        float sumX = 0f;
        float sumY = 0f;
        float sumVx = 0f;
        float sumVy = 0f;
        float weightSum = 0f;
        float stressWeightSum = 0f;
        float fluxSum = 0f;
        float maxFlux = 0f;
        float hullSum = 0f;
        int strikeAmmo = 0;
        boolean needsHelp = false;
        ShipAPI helpShip = null;

        boolean divUnderPlayerSpatialOrder = div.underDirectObjectiveOrder || div.underDirectWaypointOrder;
        int aiControlledInDiv = 0;
        for (int i = 0; i < alive.size(); i++) {
            ShipAPI s = alive.get(i);
            if (s != null && !isPlayerManuallyPiloting(engine, s)) {
                aiControlledInDiv++;
            }
        }

        float[] weights = new float[alive.size()];
        for (int i = 0; i < alive.size(); i++) {
            ShipAPI s = alive.get(i);
            float baseW = ShipCapabilityProfile.resolveShipFpStrength(s);
            boolean manualPlayerShip = isPlayerManuallyPiloting(engine, s);
            boolean decoupledManualFlagship = divUnderPlayerSpatialOrder
                    && aiControlledInDiv >= 1
                    && manualPlayerShip;
            boolean decoupledIndivDirectOrder = !divUnderPlayerSpatialOrder
                    && alive.size() >= 2
                    && div.directOrderShipIds != null
                    && s.getId() != null
                    && div.directOrderShipIds.contains(s.getId())
                    && div.directOrderShipIds.size() < alive.size();
            boolean lowWeightOutlier = (shipUnable[i] && ableCount > 0)
                    || decoupledManualFlagship
                    || decoupledIndivDirectOrder;
            float w = lowWeightOutlier ? (baseW * 0.05f) : baseW;
            weights[i] = w;
            if (lowWeightOutlier) {
                div.detachedStragglerIds.add(s.getId());
            }
            sumX += s.getLocation().x * w;
            sumY += s.getLocation().y * w;
            sumVx += s.getVelocity().x * w;
            sumVy += s.getVelocity().y * w;
            weightSum += w;

            float fl = s.getFluxLevel();
            float hl = s.getHullLevel();
            // Do not let a manually piloted player flagship's voluntary phase/weapon flux cycling inflate the AI
            // wingmen's division-wide withdrawal telemetry when AI-controlled ships exist in the division!
            boolean excludeManualFromAiStress = manualPlayerShip && aiControlledInDiv >= 1;
            if (!excludeManualFromAiStress) {
                // Vulnerability-boosted telemetry weight so a stressed/damaged ship is never masked by a fresh wingman
                float stressW = w * (1.0f + fl * 0.55f + (1.0f - hl) * 0.65f);
                fluxSum += fl * stressW;
                if (!shipUnable[i] && fl > maxFlux) maxFlux = fl;
                hullSum += hl * stressW;
                stressWeightSum += stressW;
            }

            if (!shipUnable[i]) {
                if (!excludeManualFromAiStress) {
                    ShipwideAIFlags flags = s.getAIFlags();
                    if (flags != null && (flags.hasFlag(AIFlags.NEEDS_HELP) || flags.hasFlag(AIFlags.IN_CRITICAL_DPS_DANGER))) {
                        needsHelp = true;
                        helpShip = s;
                    } else if (fl >= 0.84f || s.getHullLevel() <= 0.45f) {
                        needsHelp = true;
                        if (helpShip == null) helpShip = s;
                    }
                }
                strikeAmmo += countUsableStrikeAmmo(s);
            }
        }

        float rawCenterX = sumX / Math.max(1f, weightSum);
        float rawCenterY = sumY / Math.max(1f, weightSum);
        float rawDistSqSum = 0f;
        for (ShipAPI s : alive) {
            float dx = s.getLocation().x - rawCenterX;
            float dy = s.getLocation().y - rawCenterY;
            rawDistSqSum += (dx * dx + dy * dy);
        }
        div.rawAllMemberSpreadRadius = (float) Math.sqrt(rawDistSqSum / alive.size());

        computeCoreClusterAndStragglers(div, alive, weights, sumX, sumY, sumVx, sumVy, weightSum);

        float denomStressW = Math.max(1e-4f, stressWeightSum);
        div.avgFluxLevel = fluxSum / denomStressW;
        div.maxMemberFluxLevel = maxFlux;
        div.avgHullLevel = hullSum / denomStressW;
        div.hasShipNeedingHelp = needsHelp;
        div.shipNeedingHelp = helpShip;
        div.usableStrikeAmmoCount = strikeAmmo;
        if (!div.hasMissileStrikeCapability
                && strikeAmmo > 0
                && div.archetype != null
                && (div.archetype.isMissileArchetype() || div.archetype.isPhaseArchetype())) {
            div.hasMissileStrikeCapability = true;
        }
        div.totalFpStrength = (ableCount > 0) ? Math.max(1f, ableWeightSum) : Math.max(1f, weightSum * 0.25f);

        float coreDistSqSum = 0f;
        int spreadSamples = 0;
        for (ShipAPI s : alive) {
            if (div.detachedStragglerIds.contains(s.getId())) continue;
            float dx = s.getLocation().x - div.centroid.x;
            float dy = s.getLocation().y - div.centroid.y;
            coreDistSqSum += (dx * dx + dy * dy);
            spreadSamples++;
        }
        div.spreadRadius = (spreadSamples > 0)
                ? (float) Math.sqrt(coreDistSqSum / spreadSamples)
                : div.rawAllMemberSpreadRadius;
        div.stationKeepingRatio = div.spreadRadius / Math.max(300f, div.stationKeepingRadius);

        BattlefieldFirepowerEvaluator.updateDivisionFirepowerTelemetry(engine, div);
        BattlefieldFirepowerEvaluator.updateDivisionBaseTimeSpace(div);
        ShipSystemCoordinator.updateDivisionSkillTelemetry(div);
        evaluateLocalForceRatioViaGrid(engine, div, battleGroup);
        if (div.crossfireCordonIndex >= 0.30f && div.localEnemyStrength > 1f) {
            float cordonMult = 1.0f + (div.crossfireCordonIndex - 0.18f) * 0.62f;
            div.localEnemyStrength *= cordonMult;
            div.localForceRatio = div.localFriendlyStrength / Math.max(1f, div.localEnemyStrength);
        }

        div.activeWeaponFiringRatio = DynamicBattleMusicController.computeDivisionActiveFiringRatio(div);
        div.violentContactIntensity = DynamicBattleMusicController.computeDivisionViolentContactIntensity(
                div, div.activeWeaponFiringRatio);
        div.engagedFpMass = div.totalFpStrength * div.violentContactIntensity;
    }

    private static void computeCoreClusterAndStragglers(
            DivisionState div,
            List<ShipAPI> alive,
            float[] weights,
            float sumX,
            float sumY,
            float sumVx,
            float sumVy,
            float weightSum) {
        float coreSumX = sumX;
        float coreSumY = sumY;
        float coreSumVx = sumVx;
        float coreSumVy = sumVy;
        float coreWeightSum = weightSum;
        int coreCount = alive.size();

        if (alive.size() >= 2) {
            boolean anyLinearBurn = div.hasActiveLinearSkillBurn || div.synchronizedSkillManeuverActive;
            float burnSpreadMult = anyLinearBurn ? 2.25f : 1.0f;
            float neighborRadius = Math.max(820f, div.stationKeepingRadius * 1.45f) * burnSpreadMult;
            float neighborRadiusSq = neighborRadius * neighborRadius;

            int anchorIdx = 0;
            float bestClusterScore = -1f;
            for (int i = 0; i < alive.size(); i++) {
                ShipAPI si = alive.get(i);
                boolean alreadyDetached = si.getId() != null && div.detachedStragglerIds.contains(si.getId());
                float score = weights[i] * ((si == div.flagship && !alreadyDetached) ? 1.30f : 1.0f);
                for (int j = 0; j < alive.size(); j++) {
                    if (i == j) continue;
                    ShipAPI sj = alive.get(j);
                    float dx = si.getLocation().x - sj.getLocation().x;
                    float dy = si.getLocation().y - sj.getLocation().y;
                    if ((dx * dx + dy * dy) <= neighborRadiusSq) {
                        score += weights[j];
                    }
                }
                if (score > bestClusterScore) {
                    bestClusterScore = score;
                    anchorIdx = i;
                }
            }

            boolean[] inCore = new boolean[alive.size()];
            inCore[anchorIdx] = true;
            boolean addedAny = true;
            while (addedAny) {
                addedAny = false;
                for (int i = 0; i < alive.size(); i++) {
                    if (inCore[i]) continue;
                    ShipAPI si = alive.get(i);
                    for (int j = 0; j < alive.size(); j++) {
                        if (!inCore[j]) continue;
                        ShipAPI sj = alive.get(j);
                        float dx = si.getLocation().x - sj.getLocation().x;
                        float dy = si.getLocation().y - sj.getLocation().y;
                        if ((dx * dx + dy * dy) <= neighborRadiusSq) {
                            inCore[i] = true;
                            addedAny = true;
                            break;
                        }
                    }
                }
            }

            float prelimX = 0f;
            float prelimY = 0f;
            float prelimW = 0f;
            for (int i = 0; i < alive.size(); i++) {
                if (inCore[i]) {
                    prelimX += alive.get(i).getLocation().x * weights[i];
                    prelimY += alive.get(i).getLocation().y * weights[i];
                    prelimW += weights[i];
                }
            }
            if (prelimW > 0f) {
                prelimX /= prelimW;
                prelimY /= prelimW;
                float outlierCutoff = Math.max(1050f, div.stationKeepingRadius * 1.68f) * burnSpreadMult;
                float outlierCutoffSq = outlierCutoff * outlierCutoff;
                for (int i = 0; i < alive.size(); i++) {
                    if (!inCore[i]) {
                        float dx = alive.get(i).getLocation().x - prelimX;
                        float dy = alive.get(i).getLocation().y - prelimY;
                        if ((dx * dx + dy * dy) <= outlierCutoffSq) {
                            inCore[i] = true;
                        }
                    }
                }
            }

            int candidateCoreCount = 0;
            float candidateCoreWeight = 0f;
            for (int i = 0; i < alive.size(); i++) {
                if (inCore[i]) {
                    candidateCoreCount++;
                    candidateCoreWeight += weights[i];
                }
            }

            boolean validMultiShipCore = alive.size() >= 3
                    && candidateCoreCount >= 2
                    && candidateCoreCount < alive.size()
                    && (candidateCoreWeight >= weightSum * 0.50f || candidateCoreCount * 2 >= alive.size());
            boolean validSingleShipCore = alive.size() >= 2
                    && candidateCoreCount == 1
                    && div.rawAllMemberSpreadRadius > Math.max(950f, div.stationKeepingRadius * 1.35f);

            if (validMultiShipCore || validSingleShipCore) {
                coreSumX = 0f;
                coreSumY = 0f;
                coreSumVx = 0f;
                coreSumVy = 0f;
                coreWeightSum = 0f;
                coreCount = 0;
                for (int i = 0; i < alive.size(); i++) {
                    ShipAPI s = alive.get(i);
                    if (inCore[i]) {
                        float w = weights[i];
                        coreSumX += s.getLocation().x * w;
                        coreSumY += s.getLocation().y * w;
                        coreSumVx += s.getVelocity().x * w;
                        coreSumVy += s.getVelocity().y * w;
                        coreWeightSum += w;
                        coreCount++;
                    } else {
                        div.detachedStragglerIds.add(s.getId());
                    }
                }
            }
        }

        div.coreMemberCount = coreCount;
        div.coreFpRatio = coreWeightSum / Math.max(1f, weightSum);
        div.centroid.set(coreSumX / Math.max(1f, coreWeightSum), coreSumY / Math.max(1f, coreWeightSum));
        div.velocity.set(coreSumVx / Math.max(1f, coreWeightSum), coreSumVy / Math.max(1f, coreWeightSum));
    }

    private static void updateIndependentShipsAndFleetCentroid(
            CombatEngineAPI engine,
            BattleGroupState battleGroup,
            float fleetWeightedX,
            float fleetWeightedY,
            float totalFriendlyFp,
            float otcCmdWeightedX,
            float otcCmdWeightedY,
            float otcCmdDivFp) {
        battleGroup.friendlyIndependentShips.clear();
        float indepFp = 0f;
        float indepOtcFp = 0f;
        float indepOtcWx = 0f;
        float indepOtcWy = 0f;
        float indepLiveFp = 0f;
        float indepEhp = 0f;
        float indepWx = 0f;
        float indepWy = 0f;
        float indepVx = 0f;
        float indepVy = 0f;
        CombatFleetManagerAPI fm = (engine != null) ? engine.getFleetManager(battleGroup.side) : null;
        com.fs.starfarer.api.combat.CombatTaskManagerAPI tm = (fm != null) ? fm.getTaskManager(battleGroup.isAlliedAi) : null;
        if (engine != null && engine.getShips() != null) {
            for (ShipAPI s : engine.getShips()) {
                if (s == null || s.getOwner() != battleGroup.side) continue;
                if (!DivisionAutoFormer.isEligibleCombatHull(s) || DivisionState.isShipUnable(s)) continue;
                if (battleGroup.side == 0 && s.isAlly() != battleGroup.isAlliedAi) continue;
                if (battleGroup.shipIdToDivision.containsKey(s.getId())) continue;
                battleGroup.friendlyIndependentShips.add(s);
                float fp = ShipCapabilityProfile.resolveShipFpStrength(s);
                indepFp += fp;
                indepLiveFp += BattlefieldFirepowerEvaluator.computeShipLiveFirepowerScore(s, false);
                indepEhp += BattlefieldFirepowerEvaluator.computeShipEffectiveHp(s);
                indepWx += s.getLocation().x * fp;
                indepWy += s.getLocation().y * fp;
                if (!isPlayerManuallyPiloting(engine, s)
                        && (battleGroup.side != 0 || battleGroup.isAlliedAi
                        || !DivisionCommanderAI.isDirectPlayerShipOrder(s, tm, false))) {
                    indepOtcFp += fp;
                    indepOtcWx += s.getLocation().x * fp;
                    indepOtcWy += s.getLocation().y * fp;
                }
                if (s.getVelocity() != null) {
                    indepVx += s.getVelocity().x * fp;
                    indepVy += s.getVelocity().y * fp;
                }
            }
        }
        battleGroup.friendlyIndependentFp = indepFp;
        battleGroup.friendlyIndependentLiveFirepower = indepLiveFp;
        battleGroup.friendlyIndependentEhp = indepEhp;
        float totalCombinedFp = totalFriendlyFp + indepFp;
        battleGroup.organizationRatio = (totalCombinedFp > 1f)
                ? (totalFriendlyFp / totalCombinedFp)
                : 1.0f;
        if (indepFp > 0f) {
            battleGroup.independentCentroid.set(indepWx / indepFp, indepWy / indepFp);
            battleGroup.independentVelocity.set(indepVx / indepFp, indepVy / indepFp);
            battleGroup.independentProjectedCentroid.set(
                    battleGroup.independentCentroid.x + battleGroup.independentVelocity.x * 4.0f,
                    battleGroup.independentCentroid.y + battleGroup.independentVelocity.y * 4.0f);
        } else if (totalFriendlyFp > 0f) {
            battleGroup.independentCentroid.set(fleetWeightedX / totalFriendlyFp, fleetWeightedY / totalFriendlyFp);
            battleGroup.independentVelocity.set(0f, 0f);
            battleGroup.independentProjectedCentroid.set(battleGroup.independentCentroid);
        }

        float stationFp = 0f;
        List<DivisionState> friendlyBastions = BattlefieldFirepowerEvaluator.syncAndGetStationBastionsForGroup(engine, battleGroup);
        for (int i = 0; i < friendlyBastions.size(); i++) {
            DivisionState sb = friendlyBastions.get(i);
            if (sb != null && sb.isCombatEffective()) {
                stationFp += sb.totalFpStrength;
            }
        }
        battleGroup.totalFriendlyStrength = totalCombinedFp + stationFp;
        float totalOtcCmdFp = otcCmdDivFp + indepOtcFp + stationFp;
        battleGroup.otcCommandedStrength = totalOtcCmdFp;
        if (totalFriendlyFp > 0f) {
            float orgCenterX = fleetWeightedX / totalFriendlyFp;
            float orgCenterY = fleetWeightedY / totalFriendlyFp;
            if (indepFp > 10f && battleGroup.organizationRatio < 0.65f) {
                float indepBlend = Math.min(0.50f, (0.68f - battleGroup.organizationRatio) * 0.75f);
                orgCenterX = orgCenterX * (1f - indepBlend) + battleGroup.independentCentroid.x * indepBlend;
                orgCenterY = orgCenterY * (1f - indepBlend) + battleGroup.independentCentroid.y * indepBlend;
            }
            battleGroup.fleetCentroid.set(orgCenterX, orgCenterY);
        } else if (indepFp > 0f) {
            battleGroup.fleetCentroid.set(battleGroup.independentCentroid);
        } else if (!friendlyBastions.isEmpty() && friendlyBastions.get(0) != null) {
            battleGroup.fleetCentroid.set(friendlyBastions.get(0).centroid);
        }
        if ((otcCmdDivFp + indepOtcFp) > 0.5f) {
            battleGroup.otcTaskGroupCentroid.set(
                    (otcCmdWeightedX + indepOtcWx) / (otcCmdDivFp + indepOtcFp),
                    (otcCmdWeightedY + indepOtcWy) / (otcCmdDivFp + indepOtcFp));
        } else {
            battleGroup.otcTaskGroupCentroid.set(battleGroup.fleetCentroid);
        }
    }

    public static List<DivisionState> getEffectiveEnemyDivisions(
            CombatEngineAPI engine,
            BattleGroupState enemyGroup) {
        if (enemyGroup == null) return java.util.Collections.emptyList();
        return BattlefieldFirepowerEvaluator.getDivisionsAndStationBastionsForRendering(engine, enemyGroup);
    }

    private static void updateReserveAndEngagementCorridors(
            CombatEngineAPI engine,
            BattleGroupState battleGroup,
            float frontlineWeightedX,
            float frontlineWeightedY,
            float frontlineFp) {
        float retreatDirY = getBattleGroupRetreatDirY(battleGroup);
        float halfH = (engine != null && engine.getMapHeight() > 2000f) ? (engine.getMapHeight() * 0.5f) : 9000f;
        float maxEdgeY = halfH * 0.78f;
        boolean isRearguardEscape = (battleGroup.missionContext == MissionContextType.REARGUARD_ACTION);
        boolean edgeBastionPosture = battleGroup.forceRatio < 0.82f
                || battleGroup.currentPhase == DivisionModel.BattlePhase.FIGHTING_RETIREMENT
                || battleGroup.activeFleetWideFormation == PermanentDivisionManager.FleetWideFormation.FLEET_PROTECTIVE_BASTION;
        float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        if (frontlineFp > 0f) {
            float fx = frontlineWeightedX / frontlineFp;
            float fy = frontlineWeightedY / frontlineFp;
            float pullBackDist = (isRearguardEscape ? 1150f : (edgeBastionPosture ? 740f : 620f)) * rScale;
            float targetResY = Math.max(-maxEdgeY, Math.min(maxEdgeY, fy + retreatDirY * pullBackDist));
            battleGroup.reserveStation.set(fx, targetResY);
            battleGroup.fleetEngagementZoneCenter.set(fx, fy);
            float corridorStep = (isRearguardEscape ? 950f : 560f) * rScale;
            battleGroup.fleetSafeCorridorCenter.set(fx, Math.max(-maxEdgeY, Math.min(maxEdgeY, fy + retreatDirY * corridorStep)));
        } else if (battleGroup.reserveStation.x == 0f && battleGroup.reserveStation.y == 0f) {
            float pullBackDist = (isRearguardEscape ? 1150f : 620f) * rScale;
            battleGroup.reserveStation.set(battleGroup.fleetCentroid.x, battleGroup.fleetCentroid.y + retreatDirY * pullBackDist);
            battleGroup.fleetEngagementZoneCenter.set(battleGroup.fleetCentroid.x, battleGroup.fleetCentroid.y);
            battleGroup.fleetSafeCorridorCenter.set(battleGroup.fleetCentroid.x, battleGroup.fleetCentroid.y + retreatDirY * ((isRearguardEscape ? 950f : 560f) * rScale));
        }
        if (isOrchestratedAdvanceActive(engine, battleGroup, null)
                && battleGroup.reserveDivision != null
                && battleGroup.reserveDivision.hasFleetFormationOffset
                && battleGroup.mainEffortDivision != null) {
            float rx = battleGroup.mainEffortDivision.centroid.x + battleGroup.reserveDivision.fleetFormationOffset.x;
            float ry = Math.max(-maxEdgeY, Math.min(maxEdgeY,
                    battleGroup.mainEffortDivision.centroid.y + battleGroup.reserveDivision.fleetFormationOffset.y));
            battleGroup.reserveStation.set(rx, ry);
        }
    }

    /**
     * Spec 01 C2-INV-07 & Spec 02 SC-INV-04: Computes the FP-weighted centroid of the fleet's active combat surface
     * Main Body (excluding pure carrier divisions, SERVICE_GROUPs, and uncommitted reserve divisions so rear units
     * never drag the main body's reference frame backward in a feedback loop). Falls back to {@code fleetCentroid}
     * only when the fleet contains zero active surface combat divisions.
     */
    public static Vector2f computeMainBodyCentroid(BattleGroupState group, Vector2f out) {
        Vector2f dst = (out != null) ? out : new Vector2f();
        if (group == null) {
            dst.set(0f, 0f);
            return dst;
        }
        float sumX = 0f;
        float sumY = 0f;
        float weightSum = 0f;
        for (int i = 0, n = group.divisions.size(); i < n; i++) {
            DivisionState d = group.divisions.get(i);
            if (d == null || !d.isCombatEffective() || d.centroid == null) continue;
            if (d.archetype != null && (d.archetype.isCarrierArchetype() || d.archetype == DivisionArchetype.SERVICE_GROUP)) {
                continue;
            }
            if (d == group.reserveDivision && !group.reserveCommitted) continue;
            if (group.otcCommandedDivisionCount > 0
                    && isDivisionUnderPlayerOverride(d)
                    && !d.isAssaultObjectiveOrder()
                    && DivisionUiWidgets.distance(d.centroid, group.otcTaskGroupCentroid) > 3000f) {
                continue;
            }
            float w = Math.max(1f, d.totalFpStrength);
            // Weight heavy line divisions (Battleships / Battlecruisers / Cruisers) slightly higher so far-flung light
            // scouts do not pull the Main Body center sideways away from the battle line.
            if (d.archetype != null && d.archetype.isHeavyLineArchetype()) {
                w *= 1.5f;
            }
            sumX += d.centroid.x * w;
            sumY += d.centroid.y * w;
            weightSum += w;
        }
        if (weightSum > 0.5f) {
            dst.set(sumX / weightSum, sumY / weightSum);
        } else {
            dst.set(group.fleetCentroid);
        }
        return dst;
    }

    /**
     * Spec 02 SC-INV-04 & Spec 03 PHYS-INV-02: Measures a carrier division's true operational fighter/bomber strike
     * envelope (reading base {@code FighterWingSpecAPI.getRange()} + hullmod deck bonuses while ignoring temporary
     * {@code VOIDSTRIKE_MAX_RANGE_STAT_ID} full-map overrides) so carriers never hold back beyond effective sortie reach.
     */
    public static float resolveCarrierEffectiveStrikeEnvelope(CombatEngineAPI engine, DivisionState div) {
        float fScale = CombatPhysicsProfile.getFighterRangeScale(engine);
        float wScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        float fallbackEnv = Math.max(3400f * wScale, 3800f * fScale);
        if (div == null) return fallbackEnv;
        float wingSum = 0f;
        int wingCount = 0;
        List<ShipAPI> alive = div.getAliveMembers();
        for (int i = 0, n = alive.size(); i < n; i++) {
            ShipAPI ship = alive.get(i);
            if (ship == null || ship.getAllWings() == null) continue;
            if (VoidstrikeCoordinator.isCarrierFighterRangeZeroedByHullmod(ship)) continue;
            for (com.fs.starfarer.api.combat.FighterWingAPI w : ship.getAllWings()) {
                if (w == null) continue;
                if (VoidstrikeCoordinator.isWingTetheredZeroRange(ship, w)
                        || VoidstrikeCoordinator.isSupportEscortOnlyWing(ship, w)) {
                    continue;
                }
                float doctrinalRange = 0f;
                float liveWingRange = w.getRange();
                if (liveWingRange > 0f) {
                    float vsBoost = 0f;
                    if (ship.getMutableStats() != null && ship.getMutableStats().getFighterWingRange() != null) {
                        com.fs.starfarer.api.combat.MutableStat.StatMod vsMod =
                                ship.getMutableStats().getFighterWingRange().getFlatBonus(VoidstrikeCoordinator.VOIDSTRIKE_MAX_RANGE_STAT_ID);
                        if (vsMod != null && vsMod.getValue() > 0f) {
                            vsBoost = vsMod.getValue();
                        }
                    }
                    doctrinalRange = liveWingRange - vsBoost;
                }
                if (doctrinalRange <= 200f && w.getSpec() != null && w.getSpec().getRange() > 0f) {
                    doctrinalRange = w.getSpec().getRange() * fScale;
                    if (ship.getVariant() != null && ship.getVariant().hasHullMod("recovery_shuttles")) {
                        doctrinalRange *= 0.85f;
                    }
                }
                if (doctrinalRange > 200f) {
                    wingSum += doctrinalRange;
                    wingCount++;
                }
            }
        }
        float rawWingRange;
        if (wingCount > 0) {
            rawWingRange = wingSum / wingCount;
        } else if (div.avgEngageRange > 600f && div.avgEngageRange < 12500f) {
            rawWingRange = div.avgEngageRange;
        } else {
            rawWingRange = fallbackEnv;
        }
        // Operational strike reach: 0.88x of wing operational range (with scaled minimum floor so short-legged wings
        // still keep safe carrier standoff).
        float minEnvelope = Math.max(2200f * wScale, 2500f * fScale);
        float maxEnvelope = Math.max(minEnvelope + 500f * wScale, rawWingRange * 0.88f);
        return Math.max(minEnvelope, maxEnvelope);
    }

    /**
     * Spec 02 SC-INV-04: Computes a carrier division's dynamic `VAN` / `CENTER` / `REAR` station anchored to the
     * advancing/maneuvering Main Body of the fleet and clamped within effective striking range of {@code enemyTarget}
     * (when present) and outside enemy surface-gun safety floor {@code minSafeStandoff}.
     */
    public static void computeMainBodyCarrierStation(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            DivisionState enemyTarget,
            Vector2f out) {
        if (div == null || out == null) return;
        float mapW = (engine != null && engine.getMapWidth() > 0f) ? engine.getMapWidth() : 16000f;
        float mapH = (engine != null && engine.getMapHeight() > 0f) ? engine.getMapHeight() : 16000f;
        float maxX = mapW * 0.42f;
        float maxY = mapH * 0.42f;

        Vector2f mainBody = new Vector2f();
        boolean hasSurfaceMainBody = false;
        if (myGroup != null) {
            for (int i = 0, n = myGroup.divisions.size(); i < n; i++) {
                DivisionState d = myGroup.divisions.get(i);
                if (d != null && d.isCombatEffective() && d.archetype != null
                        && !d.archetype.isCarrierArchetype()
                        && d.archetype != DivisionArchetype.SERVICE_GROUP
                        && !(d == myGroup.reserveDivision && !myGroup.reserveCommitted)) {
                    hasSurfaceMainBody = true;
                    break;
                }
            }
            computeMainBodyCentroid(myGroup, mainBody);
        } else {
            mainBody.set(div.centroid);
        }

        Vector2f enemyPos = (enemyTarget != null && isDivisionVisibleToSide(engine, div.side, enemyTarget))
                ? getVisibleCentroidForSide(engine, div.side, enemyTarget)
                : null;

        float axisX = 0f;
        float axisY = (div.side == 0) ? 1f : -1f;
        if (enemyPos != null) {
            float dx = enemyPos.x - mainBody.x;
            float dy = enemyPos.y - mainBody.y;
            float len = (float) Math.sqrt(dx * dx + dy * dy);
            if (len > 25f) {
                axisX = dx / len;
                axisY = dy / len;
            }
        } else if (myGroup != null && myGroup.primaryThreatEnemyDivision != null
                && isDivisionVisibleToSide(engine, div.side, myGroup.primaryThreatEnemyDivision)) {
            Vector2f pPos = getVisibleCentroidForSide(engine, div.side, myGroup.primaryThreatEnemyDivision);
            float dx = pPos.x - mainBody.x;
            float dy = pPos.y - mainBody.y;
            float len = (float) Math.sqrt(dx * dx + dy * dy);
            if (len > 25f) {
                axisX = dx / len;
                axisY = dy / len;
            }
        }
        float perpX = -axisY;
        float perpY = axisX;

        float iScale = Math.max(1.0f, CombatPhysicsProfile.getGlobalDivisionIntervalMult());
        float wScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        float effInterval = Math.max(750f * iScale, div.divisionInterval);

        // Measure live Main Body depth along the advance axis so VAN / CENTER / REAR scale organically with the fleet!
        float frontProj = 0f;
        float rearProj = 0f;
        if (hasSurfaceMainBody && myGroup != null) {
            for (int i = 0, n = myGroup.divisions.size(); i < n; i++) {
                DivisionState d = myGroup.divisions.get(i);
                if (d == null || !d.isCombatEffective() || d.centroid == null) continue;
                if (d.archetype != null && (d.archetype.isCarrierArchetype() || d.archetype == DivisionArchetype.SERVICE_GROUP)) {
                    continue;
                }
                if (d == myGroup.reserveDivision && !myGroup.reserveCommitted) continue;
                float proj = (d.centroid.x - mainBody.x) * axisX + (d.centroid.y - mainBody.y) * axisY;
                // Ignore extreme far-flank outliers (> 2.5x interval from main body) when sizing core depth
                if (Math.abs(proj) <= effInterval * 2.5f) {
                    if (proj > frontProj) frontProj = proj;
                    if (proj < rearProj) rearProj = proj;
                }
            }
        }
        float mainBodyHalfDepth = Math.max(effInterval * 0.45f, 0.5f * (frontProj - rearProj));

        PermanentDivisionManager.LineStation station = (div.lineStation != null)
                ? div.lineStation
                : PermanentDivisionManager.LineStation.REAR;
        float alongOffset;
        switch (station) {
            case VAN:
                // Forward echelon riding abreast / just behind the leading shoulder of the Main Body
                alongOffset = Math.min(frontProj, 0.30f * mainBodyHalfDepth) + 0.15f * effInterval;
                break;
            case CENTER:
                // Protected fleet-core pocket tucked inside / immediately behind the Main Body centroid
                alongOffset = -0.35f * effInterval;
                break;
            case REAR:
            default:
                // Screened close-rear echelon behind the Main Body (scales & moves with Main Body, never map-edge exile!)
                alongOffset = Math.max(rearProj, -0.55f * mainBodyHalfDepth) - 0.85f * effInterval;
                break;
        }

        // Lateral spreading among friendly carrier divisions sharing the same LineStation band
        float latOffset = 0f;
        if (myGroup != null) {
            int sameBandIdx = 0;
            int sameBandCount = 0;
            for (int i = 0, n = myGroup.divisions.size(); i < n; i++) {
                DivisionState sib = myGroup.divisions.get(i);
                if (sib == null || !sib.isCombatEffective() || sib.archetype == null || !sib.archetype.isCarrierArchetype()) {
                    continue;
                }
                PermanentDivisionManager.LineStation sibSt = (sib.lineStation != null)
                        ? sib.lineStation
                        : PermanentDivisionManager.LineStation.REAR;
                if (sibSt == station) {
                    if (sib == div) sameBandIdx = sameBandCount;
                    sameBandCount++;
                }
            }
            if (sameBandCount > 1) {
                float centered = sameBandIdx - (sameBandCount - 1) * 0.5f;
                latOffset = centered * Math.max(700f * iScale, effInterval * 0.80f);
            }
        }

        // In Fog of War (no visible enemy target yet): if there is no surface main body, advance gently rather than reversing!
        if (enemyPos == null && !hasSurfaceMainBody) {
            alongOffset = 650f * iScale;
        }

        float stX = mainBody.x + axisX * alongOffset + perpX * latOffset;
        float stY = mainBody.y + axisY * alongOffset + perpY * latOffset;

        // When a visible enemy target exists, enforce BOTH:
        //  (a) Surface-gun safety floor (`minSafeStandoff` so VAN/CENTER pure carriers don't drive into enemy broadsides), and
        //  (b) Strike-envelope ceiling (`maxStrikeDist` so REAR/CENTER/VAN carriers never sit out of striking range!).
        if (enemyPos != null) {
            float enemyGunRange = Math.max(1050f * wScale, enemyTarget.avgEngageRange);
            float minSafeStandoff = Math.max(1750f * wScale, enemyGunRange + 550f * wScale);
            float liveStrikeEnv = resolveCarrierEffectiveStrikeEnvelope(engine, div);
            float maxStrikeDist = div.hasExplicitCustomStandoff
                    ? Math.max(minSafeStandoff, div.standoffRange)
                    : Math.max(minSafeStandoff + 250f * wScale, liveStrikeEnv);

            // Echelon-tiered ceiling within the strike envelope so VAN stays closer than CENTER and CENTER closer than REAR
            if (!div.hasExplicitCustomStandoff) {
                if (station == PermanentDivisionManager.LineStation.VAN) {
                    maxStrikeDist = Math.max(minSafeStandoff, Math.min(maxStrikeDist, minSafeStandoff + (maxStrikeDist - minSafeStandoff) * 0.45f));
                } else if (station == PermanentDivisionManager.LineStation.CENTER) {
                    maxStrikeDist = Math.max(minSafeStandoff, Math.min(maxStrikeDist, minSafeStandoff + (maxStrikeDist - minSafeStandoff) * 0.75f));
                }
            }

            float dxFromEnemy = stX - enemyPos.x;
            float dyFromEnemy = stY - enemyPos.y;
            float distFromEnemy = (float) Math.sqrt(dxFromEnemy * dxFromEnemy + dyFromEnemy * dyFromEnemy);
            if (distFromEnemy < 1f) {
                dxFromEnemy = -axisX;
                dyFromEnemy = -axisY;
                distFromEnemy = 1f;
            }
            if (distFromEnemy < minSafeStandoff) {
                stX = enemyPos.x + (dxFromEnemy / distFromEnemy) * minSafeStandoff;
                stY = enemyPos.y + (dyFromEnemy / distFromEnemy) * minSafeStandoff;
            } else if (distFromEnemy > maxStrikeDist) {
                stX = enemyPos.x + (dxFromEnemy / distFromEnemy) * maxStrikeDist;
                stY = enemyPos.y + (dyFromEnemy / distFromEnemy) * maxStrikeDist;
            }
        }

        out.set(
                Math.max(-maxX, Math.min(maxX, stX)),
                Math.max(-maxY, Math.min(maxY, stY)));
    }

        private static void evaluateLocalForceRatioViaGrid(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup) {
        float selfCombatStrength = 0f;
        float antiShieldWeighted = 0f;
        float antiArmorWeighted = 0f;
        float magReloadWeighted = 0f;
        float roseWeightSum = 0f;
        for (ShipAPI m : div.getAliveMembers()) {
            float mPower = BattlefieldFirepowerEvaluator.computeEffectiveShipCombatPower(m);
            selfCombatStrength += mPower;
            BattlefieldFirepowerEvaluator.ShipFirepowerRose mRose = BattlefieldFirepowerEvaluator.getShipRose(m);
            if (mRose != null && mPower > 0f) {
                antiShieldWeighted += mRose.antiShieldShare * mPower;
                antiArmorWeighted += mRose.antiArmorShare * mPower;
                magReloadWeighted += mRose.magazineReloadingRatio * mPower;
                roseWeightSum += mPower;
            }
        }
        div.tsfCombatPower = selfCombatStrength;
        if (roseWeightSum > 0.1f) {
            div.antiShieldFirepowerRatio = antiShieldWeighted / roseWeightSum;
            div.antiArmorFirepowerRatio = antiArmorWeighted / roseWeightSum;
            div.magazineReloadingRatio = magReloadWeighted / roseWeightSum;
        } else {
            div.antiShieldFirepowerRatio = 0.5f;
            div.antiArmorFirepowerRatio = 0.5f;
            div.magazineReloadingRatio = 0.0f;
        }
        div.inEnemyReinforcementHazard = myGroup != null
                && BattlefieldFirepowerEvaluator.computeEnemySpawnCorridorDanger(myGroup, div.centroid) >= 0.22f;

        CollisionGridAPI grid = (engine != null) ? engine.getAiGridShips() : null;
        if (grid == null && engine != null) {
            grid = engine.getShipGrid();
        }
        if (grid == null) {
            div.localFriendlyStrength = Math.max(selfCombatStrength, div.totalFpStrength * 0.5f);
            div.localEnemyStrength = 0f;
            div.localForceRatio = 2.0f;
            return;
        }

        // Physics-scaled TSF local evaluation horizon (2,300u * rScale radius) with symmetric distance-taper
        // beyond 1,150u * rScale so close-quarters threats dominate while Better Combat standoff gunfire remains visible!
        float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        float evalDiam = LOCAL_EVAL_DIAMETER * rScale;
        float evalRadius = evalDiam * 0.5f;
        float radiusSq = evalRadius * evalRadius;
        float fullWeightDist = 1150f * rScale;
        float taperSpan = 1850f * rScale;
        float outrangeCheckDist = 1350f * rScale;

        float friendlyTsf = 0f;
        float enemyTsf = 0f;

        Iterator<Object> iter = grid.getCheckIterator(div.centroid, evalDiam, evalDiam);
        while (iter != null && iter.hasNext()) {
            Object obj = iter.next();
            if (!(obj instanceof ShipAPI)) continue;
            ShipAPI s = (ShipAPI) obj;
            if (!DivisionAutoFormer.isEligibleCombatHull(s)
                    && !BattlefieldFirepowerEvaluator.isStationOrModuleCombatUnit(s)) continue;
            if (DivisionState.isShipUnable(s)) continue;

            float dx = s.getLocation().x - div.centroid.x;
            float dy = s.getLocation().y - div.centroid.y;
            float dSq = dx * dx + dy * dy;
            if (dSq > radiusSq) continue;
            float dist = (float) Math.sqrt(dSq);

            float shipTsf = BattlefieldFirepowerEvaluator.computeEffectiveShipCombatPower(s);
            float distWeight = (dist <= fullWeightDist)
                    ? 1.0f
                    : Math.max(0.38f, 1.0f - (dist - fullWeightDist) / taperSpan);
            if (s.getOwner() == div.side) {
                boolean ownMember = div.members.contains(s);
                friendlyTsf += shipTsf * (ownMember ? 1.0f : distWeight);
            } else if (isShipVisibleToSide(engine, div.side, s)) {
                BattlefieldFirepowerEvaluator.ShipFirepowerRose rose = BattlefieldFirepowerEvaluator.getShipRose(s);
                float bearingWeight = distWeight;
                if (rose != null && rose.maxGeneralRange > 100f && dist <= outrangeCheckDist) {
                    float worldBearToUs = (float) Math.toDegrees(Math.atan2(-dy, -dx));
                    float relAng = ((worldBearToUs - s.getFacing()) % 360f + 360f) % 360f;
                    float sectorReach = BattlefieldFirepowerEvaluator.ShipFirepowerRose.sampleArrayAtRelAngle(rose.generalRange, relAng);
                    if (sectorReach > div.avgEngageRange + 160f && s.getFluxLevel() < 0.60f) {
                        bearingWeight = distWeight * 1.15f;
                    }
                }
                enemyTsf += shipTsf * bearingWeight;
            }
        }

        // If this division is inside the enemy's active North/South-Center Reinforcement Corridor while enemy contacts
        // are already present, factor in the imminent 600 su/s reinforcement threat!
        if (myGroup != null && enemyTsf > 2f && myGroup.enemyReinforcementHazard > 0.12f) {
            float gateHazard = BattlefieldFirepowerEvaluator.computeEnemySpawnCorridorDanger(myGroup, div.centroid);
            if (gateHazard > 0.08f) {
                enemyTsf += gateHazard * Math.max(10f, selfCombatStrength * 0.45f);
            }
        }

        // Factor in Time-freedom compression when pinned under heavy incoming fire
        if (enemyTsf > 4f && div.engagementLevel >= 0.35f && div.incomingInRangeFirepower > div.inRangeFirepowerScore * 1.25f) {
            enemyTsf *= (1.0f + (div.engagementLevel - 0.25f) * 0.35f);
        }

        float minSelfFloor = selfCombatStrength * 0.5f;
        div.localFriendlyStrength = Math.max(friendlyTsf, minSelfFloor);
        div.localEnemyStrength = enemyTsf;
        div.localForceRatio = (enemyTsf <= 1f) ? 3.0f : (div.localFriendlyStrength / enemyTsf);
    }

    public static boolean isShipVisibleToSide(CombatEngineAPI engine, int observerSide, ShipAPI ship) {
        if (ship == null || !ship.isAlive() || ship.isHulk()) return false;
        if (engine == null) return true;
        FogOfWarAPI fog = engine.getFogOfWar(observerSide);
        return fog == null || fog.isVisible(ship);
    }

    public static boolean isDivisionVisibleToSide(CombatEngineAPI engine, int observerSide, DivisionState div) {
        if (div == null) return false;
        if (observerSide == div.side || engine == null) return div.isCombatEffective();
        FogOfWarAPI fog = engine.getFogOfWar(observerSide);
        List<ShipAPI> members = div.members;
        for (int i = 0, n = members.size(); i < n; i++) {
            ShipAPI s = members.get(i);
            if (s != null && s.isAlive() && !s.isHulk() && !s.isExpired()) {
                if (fog == null || fog.isVisible(s)) {
                    return true;
                }
            }
        }
        return false;
    }

    public static Vector2f getVisibleCentroidForSide(CombatEngineAPI engine, int observerSide, DivisionState div) {
        if (div == null) return new Vector2f(0f, 0f);
        if (observerSide == div.side || engine == null) return div.centroid;
        FogOfWarAPI fog = engine.getFogOfWar(observerSide);
        if (fog == null) return div.centroid;
        float sumX = 0f;
        float sumY = 0f;
        float weightSum = 0f;
        List<ShipAPI> members = div.members;
        for (int i = 0, n = members.size(); i < n; i++) {
            ShipAPI s = members.get(i);
            if (s == null || !s.isAlive() || s.isHulk() || s.isExpired()) continue;
            if (!fog.isVisible(s)) continue;
            float w = ShipCapabilityProfile.resolveShipFpStrength(s) * (DivisionState.isShipUnable(s) ? 0.15f : 1.0f);
            sumX += s.getLocation().x * w;
            sumY += s.getLocation().y * w;
            weightSum += w;
        }
        if (weightSum <= 0f) {
            return div.centroid;
        }
        return new Vector2f(sumX / weightSum, sumY / weightSum);
    }

    public static float getVisibleFpForSide(CombatEngineAPI engine, int observerSide, DivisionState div) {
        if (div == null) return 0f;
        float ownStrength = div.tsfCombatPower > 1f ? div.tsfCombatPower : div.totalFpStrength;
        if (observerSide == div.side || engine == null) return ownStrength;
        FogOfWarAPI fog = engine.getFogOfWar(observerSide);
        if (fog == null) return ownStrength;
        float fpSum = 0f;
        List<ShipAPI> members = div.members;
        for (int i = 0, n = members.size(); i < n; i++) {
            ShipAPI s = members.get(i);
            if (s == null || !s.isAlive() || s.isHulk() || s.isExpired()) continue;
            if (fog.isVisible(s)) {
                float w = BattlefieldFirepowerEvaluator.computeEffectiveShipCombatPower(s);
                if (w <= 0.5f) {
                    w = ShipCapabilityProfile.resolveShipFpStrength(s);
                }
                fpSum += DivisionState.isShipUnable(s) ? (w * 0.20f) : w;
            }
        }
        return fpSum;
    }

    public static boolean isDivisionUnderPlayerOverride(DivisionState d) {
        if (d == null) return false;
        if (d.isUnderAnyPlayerCommandOrder()) {
            return true;
        }
        if (d.directOrderShipIds != null && !d.directOrderShipIds.isEmpty()) {
            int aliveCount = d.getAliveMembers().size();
            if (aliveCount > 0 && d.directOrderShipIds.size() * 2 >= aliveCount) {
                return true;
            }
        }
        return false;
    }

    private static void updateOtcTheaterBalance(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup,
            float visibleEnemyFp,
            float netExcessEnemyReserveFp) {
        float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        float fullCoupleDist = 2600f * rScale;
        float zeroCoupleDist = 4800f * rScale;

        float otcCmdDivFp = 0f;
        int otcCmdCount = 0;
        boolean anyOverriddenOrDirectShip = false;
        float otcWx = 0f;
        float otcWy = 0f;
        for (int i = 0, n = myGroup.divisions.size(); i < n; i++) {
            DivisionState d = myGroup.divisions.get(i);
            if (d == null || d.isUnableDivision || d.getAliveMembers().isEmpty()) continue;
            if (!isDivisionUnderPlayerOverride(d)) {
                otcCmdDivFp += d.totalFpStrength;
                otcWx += d.centroid.x * d.totalFpStrength;
                otcWy += d.centroid.y * d.totalFpStrength;
                if (d.isAbleCombatEffective()) {
                    otcCmdCount++;
                }
                if (d.directOrderShipIds != null && !d.directOrderShipIds.isEmpty()) {
                    anyOverriddenOrDirectShip = true;
                }
            } else {
                anyOverriddenOrDirectShip = true;
            }
        }
        myGroup.otcCommandedDivisionCount = otcCmdCount;
        if (otcCmdDivFp > 0.5f) {
            myGroup.otcTaskGroupCentroid.set(otcWx / otcCmdDivFp, otcWy / otcCmdDivFp);
        }
        if (!anyOverriddenOrDirectShip && myGroup.otcCommandedStrength >= myGroup.totalFriendlyStrength - 0.5f) {
            myGroup.otcTheaterFriendlyStrength = myGroup.totalFriendlyStrength;
            myGroup.otcTheaterForceRatio = myGroup.forceRatio;
            return;
        }

        // Start with forces directly under OTC command (OTC-commanded divisions + non-overridden independent ships + bastions)
        float theaterFriendlyFp = Math.max(0f, myGroup.otcCommandedStrength);
        if (theaterFriendlyFp <= 0.1f && otcCmdDivFp > 0f) {
            theaterFriendlyFp = otcCmdDivFp;
        }

        // Add spatial/engagement-coupled contribution from player-detached divisions:
        // - Off-axis buoy cappers (`>= 4800 su` from enemy & OTC fight) contribute `0%` (preventing false GENERAL_CHASE).
        // - In-theater player ASSAULT / engaged divisions (`<= 2600 su` of enemy or fighting near OTC) contribute `100%`
        //   so OTC presses alongside the player's spearhead instead of entering false FIGHTING_RETIREMENT!
        for (int i = 0, n = myGroup.divisions.size(); i < n; i++) {
            DivisionState d = myGroup.divisions.get(i);
            if (d == null || d.isUnableDivision || d.getAliveMembers().isEmpty()) continue;
            if (!isDivisionUnderPlayerOverride(d)) {
                // Subtract any detached direct-order individual ships inside an OTC division that are far off-axis
                if (d.directOrderShipIds != null && !d.directOrderShipIds.isEmpty()) {
                    for (ShipAPI s : d.getAliveMembers()) {
                        if (s == null || !d.directOrderShipIds.contains(s.getId())) continue;
                        float sFp = ShipCapabilityProfile.resolveShipFpStrength(s);
                        float dEnemy = minDistPointToVisibleEnemy(engine, myGroup.side, s.getLocation(), enemyGroup);
                        float w = computeTheaterCouplingWeight(dEnemy, fullCoupleDist, zeroCoupleDist);
                        theaterFriendlyFp -= sFp * (1f - w);
                    }
                }
                continue;
            }
            float dToEnemy = (visibleEnemyFp > 1f)
                    ? distanceToNearestEnemyDivision(engine, d, enemyGroup)
                    : Float.MAX_VALUE;
            float dToOtc = (otcCmdCount > 0)
                    ? DivisionUiWidgets.distance(d.centroid, myGroup.otcTaskGroupCentroid)
                    : 0f;
            float effectiveDist;
            if (d.isAssaultObjectiveOrder() || d.underDirectEnemyOrder || d.underDirectEscortOrder) {
                effectiveDist = Math.min(dToEnemy * 0.80f, dToOtc);
            } else if (d.localEnemyStrength >= 10f && dToOtc <= 3400f * rScale) {
                effectiveDist = Math.min(dToEnemy, dToOtc * 0.85f);
            } else if (visibleEnemyFp > 1f) {
                effectiveDist = (otcCmdCount > 0) ? Math.max(dToEnemy, dToOtc * 0.65f) : dToEnemy;
            } else {
                effectiveDist = dToOtc;
            }
            float w = computeTheaterCouplingWeight(effectiveDist, fullCoupleDist, zeroCoupleDist);
            theaterFriendlyFp += d.totalFpStrength * w;
        }
        theaterFriendlyFp = Math.max(0f, theaterFriendlyFp);
        myGroup.otcTheaterFriendlyStrength = theaterFriendlyFp;

        // Symmetrically weight enemy divisions against the OTC Task Group theater so an enemy picket chasing a lone
        // player buoy-capper `6,000 su` away does not distort the main OTC battle-line balance
        float theaterVisibleEnemyFp = 0f;
        for (DivisionState eDiv : getEffectiveEnemyDivisions(engine, enemyGroup)) {
            float visFp = getVisibleFpForSide(engine, myGroup.side, eDiv);
            if (visFp <= 0f) continue;
            if (otcCmdCount > 0) {
                Vector2f ePos = getVisibleCentroidForSide(engine, myGroup.side, eDiv);
                float dToOtc = DivisionUiWidgets.distance(ePos, myGroup.otcTaskGroupCentroid);
                float ew = computeTheaterCouplingWeight(dToOtc, 3400f * rScale, 6000f * rScale);
                theaterVisibleEnemyFp += visFp * Math.max(0.25f, ew);
            } else {
                theaterVisibleEnemyFp += visFp;
            }
        }
        float referenceFriendlyForFloor = Math.max(theaterFriendlyFp, otcCmdDivFp);
        float estimatedTheaterEnemyFp = Math.max(
                theaterVisibleEnemyFp + netExcessEnemyReserveFp,
                Math.min(enemyGroup.totalFriendlyStrength + netExcessEnemyReserveFp, referenceFriendlyForFloor * 0.85f));
        myGroup.otcTheaterForceRatio = (estimatedTheaterEnemyFp <= 1f)
                ? 1.25f
                : (theaterFriendlyFp / estimatedTheaterEnemyFp);
    }

    private static float computeTheaterCouplingWeight(float dist, float fullDist, float zeroDist) {
        if (dist <= fullDist) return 1.0f;
        if (dist >= zeroDist) return 0.0f;
        return 1.0f - ((dist - fullDist) / Math.max(1f, zeroDist - fullDist));
    }

    private static float minDistPointToVisibleEnemy(
            CombatEngineAPI engine,
            int observerSide,
            Vector2f pt,
            BattleGroupState enemyGroup) {
        if (pt == null || enemyGroup == null) return Float.MAX_VALUE;
        float minDist = Float.MAX_VALUE;
        for (DivisionState eDiv : getEffectiveEnemyDivisions(engine, enemyGroup)) {
            if (eDiv == null || !eDiv.isCombatEffective() || !isDivisionVisibleToSide(engine, observerSide, eDiv)) {
                continue;
            }
            Vector2f ePos = getVisibleCentroidForSide(engine, observerSide, eDiv);
            float d = DivisionUiWidgets.distance(pt, ePos);
            if (d < minDist) minDist = d;
        }
        return minDist;
    }

    /**
     * Evaluates Battle Group strategy, phase transitions, Main Effort, and Reserve designations.
     */
    public static void evaluateOtcStrategy(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup,
            float now) {

        if (myGroup.side == 0 && !myGroup.isAlliedAi) {
            DivisionCommanderAI.syncAllPlayerCommandAssignments(engine, myGroup, enemyGroup);
        }

        // Each side's OTC evaluates only its own divisions against the enemy; the enemy OTC does the reverse on its own
        // update. Running enemy->my here too mutated directional radii mid-frame and made results depend on update order.
        // If DivisionAICombatPlugin already evaluated cross-group Time/Space/Convergence for this tick at `now`, skip
        // re-evaluating here so EMA filters and TSFC keyframes never double-step on OTC ticks.
        if (!BattlefieldFirepowerEvaluator.isGroupTimeSpaceUpToDateForTick(myGroup, now)) {
            BattlefieldFirepowerEvaluator.updateCrossGroupTimeSpaceConvergence(engine, myGroup, enemyGroup);
        }
        BattlefieldFirepowerEvaluator.updateEnemyReinforcementCorridor(engine, myGroup);
        BattlefieldFirepowerEvaluator.updateEnemyFeignedRetreatSuspicion(engine, myGroup, enemyGroup);
        updateEnemyOverkillAndCenterOfGravity(engine, myGroup, enemyGroup);

        float visibleEnemyFp = 0f;
        for (DivisionState eDiv : getEffectiveEnemyDivisions(engine, enemyGroup)) {
            visibleEnemyFp += getVisibleFpForSide(engine, myGroup.side, eDiv);
        }
        myGroup.totalEnemyStrength = visibleEnemyFp;
        float myUndeployedReserveFp = computeFriendlyUndeployedReserveFp(engine, myGroup);
        // Account symmetrically for undeployed reserves: only the EXCESS of enemy reserves over our own undeployed
        // reserves depresses general forceRatio (preventing equal Medium/Large fleets with reserves from falsely
        // reading forceRatio ~0.81 and entering defensive/retirement posture!), while GENERAL_CHASE additionally
        // checks enemyUndeployedReserveFp directly so vanguards never blind-charge an active enemy spawn gate.
        float netExcessEnemyReserveFp = Math.max(0f, myGroup.enemyUndeployedReserveFp - myUndeployedReserveFp) * 0.45f;
        float estimatedEnemyFleetFp = Math.max(
                visibleEnemyFp + netExcessEnemyReserveFp,
                Math.min(enemyGroup.totalFriendlyStrength + netExcessEnemyReserveFp, myGroup.totalFriendlyStrength * 0.85f));
        myGroup.forceRatio = (estimatedEnemyFleetFp <= 1f)
                ? 1.25f
                : (myGroup.totalFriendlyStrength / estimatedEnemyFleetFp);
        updateOtcTheaterBalance(engine, myGroup, enemyGroup, visibleEnemyFp, netExcessEnemyReserveFp);
        float otcForceRatio = myGroup.otcTheaterForceRatio;

        // If this side's OTC is disabled due to flagship destruction (120s for overall commander, 30s for lower/no station),
        // suspend OTC phase changes, battle-plan retasking, and independent fleet signals until command is restored.
        if (DivisionOtcCommandManager.isOtcDisabled(myGroup, now)) {
            return;
        }
        if (myGroup.otcDisabledWarningActive) {
            myGroup.otcDisabledWarningActive = false;
            DivisionOtcCommandManager.onOtcRestored(engine, myGroup, now);
        }

        // Synchronize Grand Formation & OTC division role/wing distribution ("Consent") before evaluating phases
        synchronizeGrandFormationConsent(engine, myGroup, enemyGroup, now);

        int activeDivCount = 0;
        int otcActiveDivCount = 0;
        DivisionState endangeredDiv = null;
        float worstLocalRatio = Float.MAX_VALUE;
        DivisionState strongestLineDiv = null;
        float strongestLineFp = -1f;
        DivisionState bestReserveCandidate = null;

        float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        float significantFp = Math.max(10f, Math.max(myGroup.otcTheaterFriendlyStrength, myGroup.otcCommandedStrength) * 0.12f);
        DivisionState minorEndangeredDiv = null;
        float worstMinorLocalRatio = Float.MAX_VALUE;
        for (DivisionState div : myGroup.divisions) {
            if (!div.isAbleCombatEffective()) {
                div.isDesignatedMainEffort = false;
                div.isDesignatedReserve = false;
                continue;
            }
            activeDivCount++;
            boolean overriddenByPlayer = isDivisionUnderPlayerOverride(div);
            if (!overriddenByPlayer) {
                otcActiveDivCount++;
            } else {
                div.isDesignatedMainEffort = false;
                div.isDesignatedReserve = false;
            }

            // OTC mutual support (`REINFORCE_THE_LINE` / local relief) covers OTC-commanded divisions AND in-theater
            // player `ASSAULT` / coupled divisions (`<= 3600 su` of the OTC Task Group), while off-axis `CAPTURE`
            // divisions `6,000 su` away handle their own standoff without yanking the entire battle line sideways!
            boolean coupledForMutualSupport = !overriddenByPlayer
                    || div.isAssaultObjectiveOrder()
                    || div.underDirectEnemyOrder
                    || div.underDirectEscortOrder
                    || (myGroup.otcCommandedDivisionCount > 0
                    && DivisionUiWidgets.distance(div.centroid, myGroup.otcTaskGroupCentroid) <= 3600f * rScale);
            if (coupledForMutualSupport) {
                boolean significant = div.totalFpStrength >= significantFp
                        || (div.archetype != null && div.archetype.isBattleshipArchetype())
                        || div.archetype.isCarrierArchetype();
                if (significant && div.localEnemyStrength > 8f && div.localForceRatio < worstLocalRatio) {
                    worstLocalRatio = div.localForceRatio;
                    endangeredDiv = div;
                }
                if (div.localEnemyStrength > 8f && div.localForceRatio < 0.60f && div.localForceRatio < worstMinorLocalRatio) {
                    worstMinorLocalRatio = div.localForceRatio;
                    minorEndangeredDiv = div;
                }
            }

            if (!overriddenByPlayer) {
                float mainScore = computeMainEffortCandidateScore(myGroup, div, now);
                if (mainScore > strongestLineFp) {
                    strongestLineFp = mainScore;
                    strongestLineDiv = div;
                }
            }
        }
        myGroup.otcCommandedDivisionCount = otcActiveDivCount;

        // If 100% of combat divisions are currently under explicit player objective/waypoint command, OTC has zero
        // maneuver divisions in its Task Group: clear stale OTC designations/orders and idle cleanly (still signaling
        // unassigned independent ships if any exist).
        if (otcActiveDivCount == 0) {
            myGroup.mainEffortDivision = null;
            myGroup.reserveDivision = null;
            myGroup.crisisDivision = null;
            myGroup.reinforcingDivision = null;
            if (myGroup.strikePlan != null) {
                myGroup.strikePlan.participants.clear();
                myGroup.strikePlan = null;
            }
            for (DivisionState d : myGroup.divisions) {
                if (d == null) continue;
                d.isDesignatedMainEffort = false;
                d.isDesignatedReserve = false;
                d.hasFleetFormationOffset = false;
                d.fleetFormationOffset.set(0f, 0f);
                d.otcOrder.clear();
                d.appliedOtcOrderVersion = d.otcOrder.version;
            }
            if (!myGroup.friendlyIndependentShips.isEmpty()) {
                myGroup.primaryThreatEnemyDivision = pickPrimaryEnemyTargetDivision(engine, myGroup, enemyGroup);
                updateFleetIndependentCommand(engine, myGroup, enemyGroup, endangeredDiv, now);
                applyFleetIndependentCommands(engine, myGroup, enemyGroup, now);
            }
            return;
        }

        // Second pass: pick a mobile reserve candidate strictly from OTC-commanded divisions (`otcActiveDivCount`)
        bestReserveCandidate = selectConsentedReserveCandidate(engine, myGroup, enemyGroup, strongestLineDiv, otcActiveDivCount, now);

        // Consent lock: While Orchestrated Advance is active and existing Main Effort remains combat-effective,
        // keep the consented Main Effort so the Grand Formation spearhead never swaps mid-advance.
        if (isOrchestratedAdvanceActive(engine, myGroup, enemyGroup)
                && myGroup.mainEffortDivision != null
                && myGroup.mainEffortDivision.isAbleCombatEffective()
                && !isDivisionUnderPlayerOverride(myGroup.mainEffortDivision)) {
            strongestLineDiv = myGroup.mainEffortDivision;
        }
        myGroup.mainEffortDivision = strongestLineDiv;
        myGroup.primaryThreatEnemyDivision = pickPrimaryEnemyTargetDivision(engine, myGroup, enemyGroup);

        // Determine operational BattlePhase (strictly respecting Fog of War: if no enemy is spotted yet, stay in APPROACH)
        float minContactDist = minDistanceBetweenFleets(engine, myGroup, enemyGroup);
        List<BattleObjectiveAPI> objectives = engine.getObjectives();
        boolean hasUncapturedObjectives = !isPursuitBattle(engine, myGroup) && hasContestObjectives(objectives, myGroup.side);
        boolean anyEnemyVisible = (myGroup.primaryThreatEnemyDivision != null);
        BattlePhase current = myGroup.currentPhase;

        // Hysteresis: entering a phase needs a clearer signal than staying in it, so the battlegroup does not
        // flap between Stabilize and Breakthrough every few seconds.
        boolean crisis = endangeredDiv != null
                && (worstLocalRatio < 0.72f || (endangeredDiv.hasShipNeedingHelp && worstLocalRatio < 0.85f));
        boolean crisisPersists = current == BattlePhase.REINFORCE_THE_LINE
                && endangeredDiv != null && worstLocalRatio < 0.90f;
        boolean enemyBaitTrapSuspected = myGroup.primaryThreatEnemyDivision != null
                && myGroup.primaryThreatEnemyDivision.enemyFeignedRetreatSuspicion >= 0.60f;
        boolean isPursuitInterception = (myGroup.missionContext == MissionContextType.INTERCEPTION);
        boolean isRearguardEscape = (myGroup.missionContext == MissionContextType.REARGUARD_ACTION);
        boolean allVisibleEnemiesNonCombatant = anyEnemyVisible
                && areAllVisibleEnemiesServiceOrUnable(engine, myGroup.side, enemyGroup);
        boolean carrierStrikeArm = myGroup.decisiveArm == PermanentDivisionManager.DecisiveArm.CARRIER_STRIKE
                && findPrimaryCarrierAnchorDivision(myGroup) != null;
        boolean torpedoStrikeArm = myGroup.decisiveArm == PermanentDivisionManager.DecisiveArm.TORPEDO_STRIKES;
        float effectiveOtcRefStrength = Math.max(24f, myGroup.otcTheaterFriendlyStrength);
        float heavyEnemyReserveRatio = myGroup.enemyUndeployedReserveFp / effectiveOtcRefStrength;
        float reserveCautionAdd = Math.max(
                myGroup.enemyReinforcementHazard * 0.28f,
                heavyEnemyReserveRatio >= 0.45f ? Math.min(0.26f, heavyEnemyReserveRatio * 0.25f) : 0f)
                + (torpedoStrikeArm ? 0.10f : 0f);
        float chaseForceRatioReq = (carrierStrikeArm ? 1.48f : 1.35f) + reserveCautionAdd;
        boolean significantMinorCrisis = minorEndangeredDiv != null
                && (minorEndangeredDiv.totalFpStrength >= Math.max(14f, effectiveOtcRefStrength * 0.18f)
                || otcActiveDivCount <= 2);
        boolean hasEndangeredMainOrWing = crisis || significantMinorCrisis;
        float wScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        float mapScale = CombatPhysicsProfile.getMapScale(engine);
        float contactScale = Math.max(wScale, mapScale * 0.85f);
        boolean endgameMopUp = isEndgameMopUpActive(engine, myGroup, enemyGroup, now);
        boolean generalChase = isPursuitInterception
                ? (anyEnemyVisible && !crisis)
                : (!enemyBaitTrapSuspected
                        && !hasEndangeredMainOrWing
                        && (endgameMopUp
                        || (allVisibleEnemiesNonCombatant && myGroup.enemyReinforcementHazard < 0.25f && otcForceRatio >= 1.15f)
                        || (otcForceRatio >= chaseForceRatioReq
                        && myGroup.enemyUndeployedReserveFp <= effectiveOtcRefStrength * 0.55f
                        && visibleEnemyFp >= 30f && minContactDist < 3000f * contactScale)));
        boolean generalChasePersists = isPursuitInterception
                ? (anyEnemyVisible && !crisis)
                : (!enemyBaitTrapSuspected
                        && !crisis
                        && current == BattlePhase.GENERAL_CHASE
                        && (endgameMopUp
                        || (allVisibleEnemiesNonCombatant && myGroup.enemyReinforcementHazard < 0.35f)
                        || ((now - myGroup.phaseEnteredTime) < 16.0f && otcForceRatio >= 1.12f && minContactDist < 4200f * contactScale)
                        || (otcForceRatio >= ((carrierStrikeArm ? 1.24f : 1.14f) + reserveCautionAdd * 0.60f)
                        && myGroup.enemyUndeployedReserveFp <= effectiveOtcRefStrength * 0.72f
                        && visibleEnemyFp >= 10f && minContactDist < 4200f * contactScale)));
        boolean strikeRunning = myGroup.strikePlan != null && myGroup.isPlayEnabled(OtcPlay.TIME_ON_TARGET_STRIKES);

        boolean fullAssault = isFullAssaultActive(engine, myGroup);
        boolean pressuredForRetirement = !fullAssault
                && myUndeployedReserveFp <= 8f
                && endangeredDiv != null && worstLocalRatio < 0.52f && endangeredDiv.avgFluxLevel >= 0.38f;
        BattlePhase nextPhase;
        if (fullAssault && anyEnemyVisible) {
            nextPhase = BattlePhase.GENERAL_CHASE;
        } else if (!fullAssault && (isRearguardEscape
                || (anyEnemyVisible && now > 40f && otcForceRatio < 0.45f && pressuredForRetirement
                && myGroup.missionContext != MissionContextType.FIGHT_TO_THE_LAST
                && !isPursuitInterception))) {
            nextPhase = BattlePhase.FIGHTING_RETIREMENT;
        } else if (!fullAssault && (crisis || crisisPersists)) {
            nextPhase = BattlePhase.REINFORCE_THE_LINE;
        } else if (isPursuitInterception && anyEnemyVisible) {
            nextPhase = BattlePhase.GENERAL_CHASE;
        } else if ((!anyEnemyVisible && now < 90f * mapScale)
                || (!fullAssault && minContactDist > 3300f * contactScale && hasUncapturedObjectives && now < 75f * mapScale && myGroup.fleetEngagementLevel < 0.22f)) {
            nextPhase = BattlePhase.APPROACH;
        } else if (generalChase || generalChasePersists) {
            nextPhase = BattlePhase.GENERAL_CHASE;
        } else if (strikeRunning || (hasMissileOrStrikeDivisionReady(myGroup) && minContactDist < (torpedoStrikeArm ? 4100f : 3400f) * contactScale)) {
            nextPhase = BattlePhase.COORDINATED_STRIKE;
        } else {
            nextPhase = BattlePhase.GENERAL_ENGAGEMENT;
        }

        // Minimum dwell: a phase holds for MIN_PHASE_DWELL seconds unless withdrawal is ordered, a severe crisis erupts,
        // Full Assault is active, or the fleet was in APPROACH without enemy contact and has now spotted the enemy within engagement distance!
        boolean dwellElapsed = (now - myGroup.phaseEnteredTime) >= MIN_PHASE_DWELL;
        boolean severeCrisis = endangeredDiv != null && worstLocalRatio < 0.45f;
        boolean approachContactEstablished = (current == BattlePhase.APPROACH)
                && anyEnemyVisible
                && (minContactDist < 3200f * contactScale || isPursuitInterception);
        if (nextPhase != current && !dwellElapsed
                && !fullAssault
                && !approachContactEstablished
                && nextPhase != BattlePhase.FIGHTING_RETIREMENT
                && !(nextPhase == BattlePhase.REINFORCE_THE_LINE && severeCrisis)) {
            nextPhase = current;
        }

        myGroup.previousPhase = current;
        myGroup.currentPhase = nextPhase;
        if (nextPhase != current) {
            myGroup.phaseEnteredTime = now;
        }

        // Reserve management: hold a mobile reserve during approach or while enjoying a clear force advantage,
        // but commit the reserve immediately once the main battle line is in violent contact against an equal/superior force
        // so we never fight 4v5 outnumbered while 20% of the fleet watches from the rear.
        // Do NOT prematurely burn reserveCommitted just because a lone forward scout frigate brushed enemy screen!
        boolean reservePlay = myGroup.isPlayEnabled(OtcPlay.RESERVE_AND_GENERAL_CHASE) && myGroup.authority.allowsRetasking();
        boolean genuineLineContact = myGroup.fleetEngagementLevel >= 0.26f
                || crisis
                || (minContactDist < 1650f * wScale && hasEndangeredMainOrWing);
        boolean frontlineInCloseFight = genuineLineContact
                && (otcForceRatio <= 1.18f || crisis || myGroup.fleetEngagementLevel >= 0.38f);
        if ((frontlineInCloseFight || isPursuitInterception || isRearguardEscape) && myGroup.reserveDivision != null) {
            myGroup.reserveCommitted = true;
        }
        boolean explicitOpeningReserve = bestReserveCandidate != null
                && DivisionCommanderAI.resolveActiveMission(bestReserveCandidate, now) == DivisionMissionType.RESERVE;
        boolean holdReserve;
        if (isPursuitInterception || isRearguardEscape) {
            holdReserve = false;
        } else if (explicitOpeningReserve) {
            holdReserve = !myGroup.reserveCommitted
                    && !frontlineInCloseFight
                    && nextPhase != BattlePhase.FIGHTING_RETIREMENT
                    && nextPhase != BattlePhase.GENERAL_CHASE;
        } else if (reservePlay) {
            holdReserve = !myGroup.reserveCommitted
                    && !frontlineInCloseFight
                    && (now < 90f)
                    && (otcActiveDivCount >= 4)
                    && nextPhase != BattlePhase.FIGHTING_RETIREMENT
                    && (myGroup.otc.aggressionBias <= 1.35f);
        } else {
            holdReserve = !myGroup.reserveCommitted
                    && !frontlineInCloseFight
                    && (now < 45f)
                    && (otcActiveDivCount >= 4)
                    && (nextPhase == BattlePhase.APPROACH)
                    && (myGroup.otc.aggressionBias <= 1.20f);
        }

        for (DivisionState d : myGroup.divisions) {
            d.isDesignatedMainEffort = (d == myGroup.mainEffortDivision);
            d.isDesignatedReserve = holdReserve && (d == bestReserveCandidate);
        }
        myGroup.reserveDivision = holdReserve ? bestReserveCandidate : null;

        // Orchestrate: compute multi-division / fleet-wide formation geometry, then turn the battle plan into per-division taskings
        boolean hadActiveStrikePlanBefore = (myGroup.strikePlan != null);
        if (otcActiveDivCount > 0) {
            updateFleetWideFormationGeometry(engine, myGroup, enemyGroup);
            OtcBattlePlanner.planBattle(engine, myGroup, enemyGroup, endangeredDiv, minorEndangeredDiv, now);
        }
        // If an active StrikePlan was just cancelled on this tick (e.g. target dipped into Fog of War), immediately
        // step currentPhase down from COORDINATED_STRIKE so OTC does not log a stale "strike divisions stand by" line!
        if (hadActiveStrikePlanBefore
                && myGroup.strikePlan == null
                && myGroup.currentPhase == BattlePhase.COORDINATED_STRIKE) {
            myGroup.currentPhase = (generalChase || generalChasePersists)
                    ? BattlePhase.GENERAL_CHASE
                    : BattlePhase.GENERAL_ENGAGEMENT;
            myGroup.phaseEnteredTime = now;
        }
        // Issue simple fleet-wide general signals to any friendly independent ships in the battle group
        updateFleetIndependentCommand(engine, myGroup, enemyGroup, endangeredDiv, now);
        applyFleetIndependentCommands(engine, myGroup, enemyGroup, now);

        // Log OTC operational directive when phase or primary focus shifts
        if (otcActiveDivCount > 0) {
            String directive = buildOtcSignal(myGroup, endangeredDiv);
            DivisionCombatLog.logOtcSignal(engine, myGroup, directive, now);
        }
    }

    /**
     * Selects a single coarse fleet-wide general signal ({@link DivisionModel.FleetIndependentCommand})
     * and objective point for all friendly independent ships in {@code myGroup}.
     */
    public static void updateFleetIndependentCommand(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup,
            DivisionState endangeredDiv,
            float now) {
        if (myGroup == null || myGroup.friendlyIndependentShips.isEmpty()) {
            if (myGroup != null) {
                myGroup.activeIndependentCommand = DivisionModel.FleetIndependentCommand.NONE;
            }
            return;
        }
        float cmdCadence = myGroup.useConvergence ? 2.0f : 3.0f;
        if (myGroup.activeIndependentCommand != DivisionModel.FleetIndependentCommand.NONE
                && (now - myGroup.lastIndependentCommandUpdateTime) < cmdCadence) {
            return;
        }
        myGroup.lastIndependentCommandUpdateTime = now;

        float fwdDirY = getBattleGroupForwardDirY(myGroup);
        myGroup.fleetIndependentCarrierPoint.set(
                myGroup.fleetCentroid.x,
                myGroup.fleetCentroid.y - fwdDirY * 540f);

        float sumFlux = 0f;
        float maxFlux = 0f;
        int highFluxCount = 0;
        int nAlive = 0;
        for (ShipAPI s : myGroup.friendlyIndependentShips) {
            if (s != null && s.isAlive()) {
                float fl = s.getFluxLevel();
                sumFlux += fl;
                if (fl > maxFlux) maxFlux = fl;
                if (fl >= 0.58f) highFluxCount++;
                nAlive++;
            }
        }
        float avgIndepFlux = (nAlive > 0) ? (sumFlux / nAlive) : 0f;

        DivisionState primary = myGroup.primaryThreatEnemyDivision;
        boolean primaryVisible = primary != null
                && primary.isCombatEffective()
                && isDivisionVisibleToSide(engine, myGroup.side, primary);

        if (isFullAssaultActive(engine, myGroup) || myGroup.currentPhase == BattlePhase.GENERAL_CHASE) {
            myGroup.activeIndependentCommand = DivisionModel.FleetIndependentCommand.FULL_ASSAULT_CHARGE;
            if (primaryVisible) {
                myGroup.fleetIndependentCommandPoint.set(getVisibleCentroidForSide(engine, myGroup.side, primary));
            }
        } else if (myGroup.currentPhase == BattlePhase.FIGHTING_RETIREMENT
                || myGroup.fleetTradeSpaceActive) {
            myGroup.activeIndependentCommand = DivisionModel.FleetIndependentCommand.GENERAL_RETREAT_RALLY;
            myGroup.fleetIndependentCommandPoint.set(myGroup.reserveStation);
        } else if (myGroup.currentPhase == BattlePhase.REINFORCE_THE_LINE
                || (endangeredDiv != null && endangeredDiv.isCombatEffective())) {
            myGroup.activeIndependentCommand = DivisionModel.FleetIndependentCommand.REINFORCE_THREATENED_SECTOR;
            Vector2f anchor = (endangeredDiv != null && endangeredDiv.isCombatEffective())
                    ? endangeredDiv.centroid
                    : myGroup.fleetCentroid;
            myGroup.fleetIndependentCommandPoint.set(anchor.x, anchor.y + fwdDirY * 140f);
        } else if (myGroup.currentPhase == BattlePhase.APPROACH && !primaryVisible) {
            myGroup.activeIndependentCommand = DivisionModel.FleetIndependentCommand.RALLY_ON_FLEET_CENTER;
            myGroup.fleetIndependentCommandPoint.set(
                    myGroup.fleetCentroid.x,
                    myGroup.fleetCentroid.y + fwdDirY * 220f);
        } else {
            myGroup.activeIndependentCommand = (myGroup.currentPhase == BattlePhase.COORDINATED_STRIKE)
                    ? DivisionModel.FleetIndependentCommand.PRESS_COORDINATED_STRIKE
                    : DivisionModel.FleetIndependentCommand.ENGAGE_PRIMARY_SECTOR;
            if (primaryVisible) {
                Vector2f ePos = getVisibleCentroidForSide(engine, myGroup.side, primary);
                myGroup.fleetIndependentCommandPoint.set(ePos);
            } else {
                myGroup.fleetIndependentCommandPoint.set(myGroup.fleetCentroid.x, myGroup.fleetCentroid.y + fwdDirY * 600f);
            }
        }
    }

    /**
     * Applies the OTC's active {@link DivisionModel.FleetIndependentCommand} to all friendly independent ships
     * via coarse {@link ShipwideAIFlags}. Unlike organized divisions (which have Division Commanders to manage
     * per-slot formation geometry, fine double-line rank relief, and division focus-fire target links),
     * independent ships receive only blanket fleet-wide posture signals along their own lanes.
     */
    /**
     * Returns true when {@code ship} is the player's currently piloted ship under manual helm control
     * (Autopilot OFF).
     *
     * Note on Starsector engine quirk: in {@code com.fs.starfarer.combat.CombatEngine.isUIAutopilotOn()},
     * vanilla Starsector returns {@code !combatUI.isAutopilotOn()} (inverted: true when manual control is active,
     * false when autopilot is active), whereas {@code CombatUI.setAutopilot(boolean)} sets
     * {@code playerShip.setShipAI(null)} during manual control and attaches a non-null {@code ShipAIPlugin}
     * when autopilot is enabled. Checking {@code ship.getShipAI() == null} reliably detects manual player control.
     */
    public static boolean isPlayerManuallyPiloting(CombatEngineAPI engine, ShipAPI ship) {
        if (engine == null || ship == null || ship != engine.getPlayerShip()) {
            return false;
        }
        return ship.getShipAI() == null || !engine.isUIAutopilotOn();
    }

    public static void applyFleetIndependentCommands(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup,
            float now) {
        if (myGroup == null
                || myGroup.friendlyIndependentShips.isEmpty()
                || myGroup.activeIndependentCommand == DivisionModel.FleetIndependentCommand.NONE) {
            return;
        }
        Set<ShipAPI> divMembers = new HashSet<>();
        for (DivisionState d : myGroup.divisions) {
            if (d != null && d.members != null) divMembers.addAll(d.members);
        }
        boolean isPursuit = isPursuitBattle(engine, myGroup);
        float fwdDirY = getBattleGroupForwardDirY(myGroup);
        for (ShipAPI s : myGroup.friendlyIndependentShips) {
            if (s == null || !s.isAlive() || divMembers.contains(s)) continue;
            if (isPlayerManuallyPiloting(engine, s)) continue;
            ShipwideAIFlags flags = s.getAIFlags();
            if (flags == null) continue;

            // Lane-preserving fleet-wide step-back target (never clumps independent ships into a single pinpoint deathball)
            Vector2f laneRetreatGoal = new Vector2f(
                    s.getLocation().x,
                    s.getLocation().y - fwdDirY * 360f);

            switch (myGroup.activeIndependentCommand) {
                case RALLY_ON_FLEET_CENTER: {
                    if (isPursuit) break;
                    Vector2f laneRallyGoal = new Vector2f(
                            s.getLocation().x,
                            myGroup.fleetIndependentCommandPoint.y);
                    if (DivisionUiWidgets.distance(s.getLocation(), laneRallyGoal) > 1650f) {
                        flags.setFlag(AIFlags.CAMP_LOCATION, 0.85f, laneRallyGoal);
                    }
                    break;
                }
                case GENERAL_RETREAT_RALLY:
                    // Blanket fleet-wide recoil: without a Division Commander to isolate only the >=62% flux ships
                    // into a second rank, the OTC's general recall pulls back all moderately fluxed independent ships!
                    flags.setFlag(AIFlags.DO_NOT_PURSUE, 0.85f);
                    if (s.getFluxLevel() >= 0.28f) {
                        flags.setFlag(AIFlags.BACK_OFF, 0.85f);
                        flags.setFlag(AIFlags.CAMP_LOCATION, 0.85f, laneRetreatGoal);
                    }
                    break;
                case REINFORCE_THREATENED_SECTOR: {
                    Vector2f sectorGoal = new Vector2f(
                            s.getLocation().x * 0.65f + myGroup.fleetIndependentCommandPoint.x * 0.35f,
                            myGroup.fleetIndependentCommandPoint.y);
                    if (DivisionUiWidgets.distance(s.getLocation(), myGroup.fleetIndependentCommandPoint) > 1950f) {
                        flags.setFlag(AIFlags.CAMP_LOCATION, 0.85f, sectorGoal);
                    }
                    break;
                }
                case ENGAGE_PRIMARY_SECTOR:
                case PRESS_COORDINATED_STRIKE: {
                    if (DivisionUiWidgets.distance(s.getLocation(), myGroup.fleetIndependentCommandPoint) > 2350f) {
                        Vector2f laneAdvanceGoal = new Vector2f(
                                s.getLocation().x * 0.70f + myGroup.fleetIndependentCommandPoint.x * 0.30f,
                                myGroup.fleetIndependentCommandPoint.y);
                        flags.setFlag(AIFlags.CAMP_LOCATION, 0.85f, laneAdvanceGoal);
                    }
                    break;
                }
                case FULL_ASSAULT_CHARGE:
                    flags.unsetFlag(AIFlags.CAMP_LOCATION);
                    flags.unsetFlag(AIFlags.DO_NOT_PURSUE);
                    if (s.getFluxLevel() < 0.55f) {
                        flags.setFlag(AIFlags.HARASS_MOVE_IN, 0.85f);
                        flags.setFlag(AIFlags.PURSUING, 0.85f);
                    }
                    break;
                default:
                    break;
            }
        }
    }

    private static String buildOtcSignal(BattleGroupState battleGroup, DivisionState endangeredDiv) {
        String mainName = battleGroup.mainEffortDivision != null ? "\"" + battleGroup.mainEffortDivision.displayName + "\"" : "the main body";
        String targetName = battleGroup.primaryThreatEnemyDivision != null ? "\"" + battleGroup.primaryThreatEnemyDivision.displayName + "\"" : "the enemy line";
        String fwTag = (battleGroup.activeFleetWideFormation != null
                && battleGroup.activeFleetWideFormation != PermanentDivisionManager.FleetWideFormation.NONE)
                ? " [" + battleGroup.activeFleetWideFormation.shortName + "]"
                : "";
        String spTag = (battleGroup.activeMultiDivisionSetpiece != null
                && battleGroup.activeMultiDivisionSetpiece != PermanentDivisionManager.MultiDivisionSetpiece.NONE)
                ? " {" + battleGroup.activeMultiDivisionSetpiece.shortName + "}"
                : "";

        boolean openFlotilla = battleGroup.operationalAnchor == PermanentDivisionManager.OperationalAnchor.OPEN_FLOTILLA;
        switch (battleGroup.currentPhase) {
            case APPROACH:
                if (battleGroup.missionContext == MissionContextType.INTERCEPTION) {
                    return String.format("Pursuit stations: %s and flank divisions advance to intercept escaping enemy.", mainName);
                }
                if (battleGroup.reserveDivision != null) {
                    return String.format("Scouts ahead%s, %s leading; \"%s\" held in reserve.", fwTag, mainName, battleGroup.reserveDivision.displayName);
                }
                return String.format("Scouts ahead%s, %s leading, to take objectives and gain contact.", fwTag, mainName);
            case COORDINATED_STRIKE:
                if (battleGroup.strikePlan != null && battleGroup.strikePlan.target != null) {
                    return String.format(openFlotilla
                                    ? "%s leads flotilla%s%s; %d strike division%s on time-on-target against \"%s\"."
                                    : "%s fixes%s%s; %d strike division%s on time-on-target against \"%s\".",
                            mainName,
                            fwTag,
                            spTag,
                            battleGroup.strikePlan.participants.size(),
                            battleGroup.strikePlan.participants.size() == 1 ? "" : "s",
                            battleGroup.strikePlan.target.displayName);
                }
                return String.format(openFlotilla
                                ? "%s leads flotilla%s%s; strike divisions stand by against %s."
                                : "%s fixes%s%s; strike divisions stand by against %s.",
                        mainName, fwTag, spTag, targetName);
            case REINFORCE_THE_LINE:
                if (endangeredDiv != null) {
                    return String.format("Reinforce \"%s\" (local ratio %.2f); close up the screens.",
                            endangeredDiv.displayName, endangeredDiv.localForceRatio);
                }
                return "Reinforce the line and haul hot divisions out to vent.";
            case GENERAL_CHASE:
                if (battleGroup.missionContext == MissionContextType.INTERCEPTION) {
                    return String.format("Pursuit interception: cut off and destroy %s before escape.", targetName);
                }
                if (battleGroup.forceRatio < 1.05f) {
                    return String.format("Full assault: all divisions press home the attack on %s.", targetName);
                }
                return String.format("General chase: press the advantage (%.2fx) on %s.", battleGroup.forceRatio, targetName);
            case FIGHTING_RETIREMENT:
                if (battleGroup.missionContext == MissionContextType.REARGUARD_ACTION) {
                    return "Rearguard action: delay pursuers and screen escaping units toward the northern exit.";
                }
                return "Retire by divisions toward the rendezvous, covering each other.";
            case GENERAL_ENGAGEMENT:
            default:
                return String.format(openFlotilla
                                ? "Flotilla%s%s led by %s, engaging %s."
                                : "Line of battle%s%s formed on %s, engaging %s.",
                        fwTag, spTag, mainName, targetName);
        }
    }

    /** Returns true when Starsector's Full Assault command is active for the given BattleGroup's side/task manager. */
    public static boolean isFullAssaultActive(CombatEngineAPI engine, BattleGroupState group) {
        if (engine == null || group == null) return false;
        try {
            CombatFleetManagerAPI fm = engine.getFleetManager(group.side);
            if (fm == null) return false;
            CombatTaskManagerAPI tm = fm.getTaskManager(group.side == 0 && group.isAlliedAi);
            if (tm != null && tm.isFullAssault()) return true;
            if (group.side == 0 && group.isAlliedAi) {
                CombatTaskManagerAPI playerTm = fm.getTaskManager(false);
                if (playerTm != null && playerTm.isFullAssault()) return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    /**
     * Scope Items 3 & 4: Computes the Fleet-Wide (Multi-Division) Formation offsets for all active divisions
     * in the BattleGroup relative to the fleet advance axis, and supports initial deployment marshalling.
     */
    public static void updateFleetWideFormationGeometry(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup) {
        if (myGroup == null) return;
        if (isPursuitBattle(engine, myGroup)) {
            myGroup.activeFleetWideFormation = PermanentDivisionManager.FleetWideFormation.NONE;
            for (DivisionState d : myGroup.divisions) {
                if (d != null) {
                    d.fleetFormationRank = 0;
                    d.fleetFormationWingSide = d.pursuitSpawnZone;
                    if (d.pursuitSpawnZone != 0) {
                        d.consentedWingSide = d.pursuitSpawnZone;
                    }
                    d.hasFleetFormationOffset = false;
                    d.fleetFormationOffset.set(0f, 0f);
                }
            }
            return;
        }
        if (isFullAssaultActive(engine, myGroup)) {
            for (DivisionState d : myGroup.divisions) {
                if (d != null) {
                    d.hasFleetFormationOffset = false;
                    d.fleetFormationOffset.set(0f, 0f);
                }
            }
            return;
        }
        List<DivisionState> active = new ArrayList<>();
        for (DivisionState d : myGroup.divisions) {
            if (d == null) continue;
            if (!d.isCombatEffective() || isDivisionUnderPlayerOverride(d)) {
                d.fleetFormationRank = 0;
                d.fleetFormationWingSide = 0;
                d.fleetFormationOffset.set(0f, 0f);
                d.hasFleetFormationOffset = false;
                continue;
            }
            active.add(d);
        }
        if (active.isEmpty()) return;

        if (myGroup.mainEffortDivision == null || isDivisionUnderPlayerOverride(myGroup.mainEffortDivision)) {
            DivisionState bestMain = null;
            float bestFp = -1f;
            for (DivisionState d : active) {
                if (d.archetype != null && (d.archetype.isCarrierArchetype() || d.archetype == DivisionArchetype.SERVICE_GROUP)) {
                    continue;
                }
                if (d.totalFpStrength > bestFp) {
                    bestFp = d.totalFpStrength;
                    bestMain = d;
                }
            }
            if (bestMain == null && !active.isEmpty()) {
                bestMain = active.get(0);
            }
            myGroup.mainEffortDivision = bestMain;
        }

        PermanentDivisionManager.FleetWideFormation configured = myGroup.fleetWideFormation != null
                ? myGroup.fleetWideFormation
                : PermanentDivisionManager.FleetWideFormation.DOCTRINAL_AUTO;
        PermanentDivisionManager.FleetWideFormation resolved = configured;
        if (resolved == PermanentDivisionManager.FleetWideFormation.NONE) {
            myGroup.activeFleetWideFormation = PermanentDivisionManager.FleetWideFormation.NONE;
            for (DivisionState d : active) {
                d.fleetFormationRank = 0;
                d.fleetFormationWingSide = 0;
                d.fleetFormationOffset.set(0f, 0f);
                d.hasFleetFormationOffset = false;
            }
            return;
        }
        if (resolved == null || resolved == PermanentDivisionManager.FleetWideFormation.DOCTRINAL_AUTO) {
            resolved = resolveDoctrinalAutoFleetFormation(myGroup, active);
        }
        myGroup.activeFleetWideFormation = resolved;

        float axisX = 0f;
        float axisY = getBattleGroupForwardDirY(myGroup);
        if (myGroup.primaryThreatEnemyDivision != null
                && isDivisionVisibleToSide(engine, myGroup.side, myGroup.primaryThreatEnemyDivision)) {
            Vector2f ePos = getVisibleCentroidForSide(engine, myGroup.side, myGroup.primaryThreatEnemyDivision);
            Vector2f origin = (myGroup.otcCommandedDivisionCount > 0) ? myGroup.otcTaskGroupCentroid : myGroup.fleetCentroid;
            float dx = ePos.x - origin.x;
            float dy = ePos.y - origin.y;
            float len = (float) Math.sqrt(dx * dx + dy * dy);
            if (len > 50f) {
                axisX = dx / len;
                axisY = dy / len;
            }
        }
        float perpX = axisY;
        float perpY = -axisX;
        float now = (engine != null) ? engine.getTotalElapsedTime(false) : 0f;

        if (myGroup.mainEffortDivision == null || !myGroup.mainEffortDivision.isAbleCombatEffective()) {
            synchronizeGrandFormationConsent(engine, myGroup, enemyGroup, now);
        }

        List<DivisionState> combatDivs = new ArrayList<>();
        List<DivisionState> supportDivs = new ArrayList<>();
        for (DivisionState d : active) {
            if (d.archetype != null && (d.archetype.isCarrierArchetype()
                    || d.archetype == DivisionArchetype.SERVICE_GROUP
                    || d.isDesignatedReserve)) {
                supportDivs.add(d);
            } else {
                combatDivs.add(d);
            }
        }
        if (myGroup.mainEffortDivision != null && combatDivs.remove(myGroup.mainEffortDivision)) {
            combatDivs.add(0, myGroup.mainEffortDivision);
        }

        orderCombatDivisionsByConsent(myGroup, combatDivs, perpX, perpY, now);
        assignCombatDivisionsFleetFormationOffsets(engine, combatDivs, resolved, axisX, axisY, perpX, perpY);
        assignSupportDivisionsFleetFormationOffsets(supportDivs, resolved, axisX, axisY, perpX, perpY);
    }

    private static PermanentDivisionManager.FleetWideFormation resolveDoctrinalAutoFleetFormation(
            BattleGroupState myGroup,
            List<DivisionState> active) {
        boolean hasCarrier = false;
        int fastFlankers = 0;
        int heavyLineDivs = 0;
        for (DivisionState d : active) {
            if (d.archetype != null && d.archetype.isCarrierArchetype()) hasCarrier = true;
            if (d.isFastFlanker) fastFlankers++;
            if (d.archetype != null && (d.archetype.isBattleshipArchetype()
                    || d.archetype == DivisionArchetype.CRUISER_DIVISION
                    || d.archetype == DivisionArchetype.STRIKE_CRUISER_DIVISION)) {
                heavyLineDivs++;
            }
        }
        if (hasCarrier && myGroup.forceRatio < 0.92f) {
            return PermanentDivisionManager.FleetWideFormation.FLEET_PROTECTIVE_BASTION;
        }
        if (myGroup.organizationRatio < 0.55f) {
            return (heavyLineDivs >= 1 && active.size() >= 2)
                    ? PermanentDivisionManager.FleetWideFormation.GRAND_WEDGE_SPEARHEAD
                    : PermanentDivisionManager.FleetWideFormation.GRAND_LINE_ABREAST;
        }
        if (myGroup.useConvergence && fastFlankers >= 2 && active.size() >= 3) {
            return PermanentDivisionManager.FleetWideFormation.CRESCENT_HORNS;
        }
        if ((myGroup.forceRatio >= 1.22f && active.size() >= 3)
                || (heavyLineDivs >= 2 && myGroup.forceRatio >= 1.05f && active.size() >= 3)) {
            return PermanentDivisionManager.FleetWideFormation.GRAND_WEDGE_SPEARHEAD;
        }
        if (myGroup.forceRatio < 0.80f && active.size() >= 3) {
            return PermanentDivisionManager.FleetWideFormation.REFUSED_FLANK_OBLIQUE;
        }
        if (hasCarrier && active.size() >= 3) {
            return PermanentDivisionManager.FleetWideFormation.CHECKERBOARD_QUINCUNX;
        }
        return PermanentDivisionManager.FleetWideFormation.GRAND_LINE_ABREAST;
    }

    private static void assignCombatDivisionsFleetFormationOffsets(
            CombatEngineAPI engine,
            List<DivisionState> combatDivs,
            PermanentDivisionManager.FleetWideFormation resolved,
            float axisX,
            float axisY,
            float perpX,
            float perpY) {
        int nCombat = combatDivs.size();
        float iScale = Math.max(
                CombatPhysicsProfile.getGlobalDivisionIntervalMult(),
                CombatPhysicsProfile.getWeaponRangeScale(engine) > 1.25f
                        ? (0.30f + 0.70f * CombatPhysicsProfile.getWeaponRangeScale(engine))
                        : 1.0f);
        float maxSpanHalf = (engine != null && engine.getMapWidth() > 0f)
                ? (engine.getMapWidth() * 0.36f)
                : (4200f * iScale);
        int coreLineCount = 0;
        for (int cIdx = 0; cIdx < nCombat; cIdx++) {
            DivisionState cd = combatDivs.get(cIdx);
            boolean isLightOuter = cd != null && cd.archetype != null
                    && (cd.archetype.isFrigateArchetype() || cd.archetype == DivisionArchetype.PHASE_DIVISION
                    || cd.archetype == DivisionArchetype.MISSILE_PHASE_DIVISION);
            if (!isLightOuter) {
                coreLineCount++;
            }
        }
        int spanBoundedDivs = Math.min(nCombat, Math.max(5, coreLineCount + 2));
        float maxRanks = Math.max(1f, (spanBoundedDivs + 1) * 0.5f);
        for (int i = 0; i < nCombat; i++) {
            DivisionState d = combatDivs.get(i);
            int shipCount = (d.members != null && !d.members.isEmpty()) ? d.members.size() : 3;
            float divFootprint = Math.min(5, Math.max(2, shipCount)) * Math.max(200f * iScale, d.stationSpacing * 0.85f) + 160f * iScale;
            float rawInterval = Math.max(680f * iScale, Math.min(920f * iScale, Math.max(d.divisionInterval * 0.82f, divFootprint)));
            float interval = (nCombat >= 4)
                    ? Math.max(640f * iScale, Math.min(rawInterval, Math.min(820f * iScale, maxSpanHalf / maxRanks)))
                    : rawInterval;
            boolean isLightOuterHorn = d.archetype != null
                    && (d.archetype.isFrigateArchetype()
                    || d.archetype == DivisionArchetype.PHASE_DIVISION
                    || d.archetype == DivisionArchetype.MISSILE_PHASE_DIVISION);
            float fwd = 0f;
            float lat = 0f;
            int rankIdx = 0;
            int wingSide = 0;
            switch (resolved) {
                case GRAND_COLUMN_IN_DEPTH: {
                    fwd = ((nCombat - 1) * 0.5f - i) * 650f * iScale;
                    lat = (i == 0) ? 0f : ((i % 2 == 1) ? -160f * iScale : 160f * iScale);
                    rankIdx = i;
                    wingSide = (i == 0) ? 0 : ((i % 2 == 1) ? -1 : 1);
                    break;
                }
                case GRAND_WEDGE_SPEARHEAD: {
                    if (i == 0) {
                        fwd = 420f * iScale;
                        lat = 0f;
                        rankIdx = 0;
                        wingSide = 0;
                    } else {
                        int wingRank = (i + 1) / 2;
                        int side = (i % 2 == 1) ? -1 : 1;
                        if (isLightOuterHorn && wingRank > 3) {
                            float extraRank = wingRank - 3;
                            fwd = (420f - (3.0f + extraRank * 0.35f) * 480f) * iScale;
                            lat = side * (3.0f * interval * 0.88f + extraRank * interval * 0.52f);
                        } else {
                            fwd = (420f - wingRank * 480f) * iScale;
                            lat = side * wingRank * interval * 0.88f;
                        }
                        rankIdx = wingRank;
                        wingSide = side;
                    }
                    break;
                }
                case REVERSE_WEDGE: {
                    if (i == 0) {
                        fwd = -280f * iScale;
                        lat = 0f;
                        rankIdx = 0;
                        wingSide = 0;
                    } else {
                        int wingRank = (i + 1) / 2;
                        int side = (i % 2 == 1) ? -1 : 1;
                        if (isLightOuterHorn && wingRank > 3) {
                            float extraRank = wingRank - 3;
                            fwd = (-280f + (3.0f + extraRank * 0.35f) * 440f) * iScale;
                            lat = side * (3.0f * interval * 0.86f + extraRank * interval * 0.52f);
                        } else {
                            fwd = (-280f + wingRank * 440f) * iScale;
                            lat = side * wingRank * interval * 0.86f;
                        }
                        rankIdx = wingRank;
                        wingSide = side;
                    }
                    break;
                }
                case REFUSED_FLANK_OBLIQUE: {
                    float centered = i - (nCombat - 1) * 0.5f;
                    lat = centered * interval * 0.85f;
                    fwd = (360f - i * 340f) * iScale;
                    rankIdx = i;
                    wingSide = (i == 0) ? 0 : 1;
                    break;
                }
                case REFUSED_FLANK_LEFT: {
                    float centered = (nCombat - 1) * 0.5f - i;
                    lat = centered * interval * 0.85f;
                    fwd = (360f - i * 340f) * iScale;
                    rankIdx = i;
                    wingSide = (i == 0) ? 0 : -1;
                    break;
                }
                case CRESCENT_HORNS: {
                    if (i == 0) {
                        fwd = -80f * iScale;
                        lat = 0f;
                        rankIdx = 0;
                        wingSide = 0;
                    } else {
                        int wingRank = (i + 1) / 2;
                        int side = (i % 2 == 1) ? -1 : 1;
                        fwd = (-60f + Math.min(260f, wingRank * 110f)) * iScale;
                        lat = side * wingRank * interval * 0.82f;
                        rankIdx = wingRank;
                        wingSide = side;
                    }
                    break;
                }
                case REVERSE_CRESCENT: {
                    if (i == 0) {
                        fwd = 260f * iScale;
                        lat = 0f;
                        rankIdx = 0;
                        wingSide = 0;
                    } else {
                        int wingRank = (i + 1) / 2;
                        int side = (i % 2 == 1) ? -1 : 1;
                        fwd = (260f - Math.min(480f, wingRank * 210f)) * iScale;
                        lat = side * wingRank * interval * 0.84f;
                        rankIdx = wingRank;
                        wingSide = side;
                    }
                    break;
                }
                case CHECKERBOARD_QUINCUNX: {
                    int rank = i % 2;
                    float centered = i - (nCombat - 1) * 0.5f;
                    fwd = ((rank == 0) ? 240f : -380f) * iScale;
                    lat = centered * interval * 0.78f;
                    rankIdx = rank;
                    wingSide = (centered < -0.05f) ? -1 : ((centered > 0.05f) ? 1 : 0);
                    break;
                }
                case FLEET_PROTECTIVE_BASTION: {
                    double angle = (nCombat == 1)
                            ? 0.0
                            : (-Math.PI * 0.42 + (Math.PI * 0.84 * i) / (nCombat - 1));
                    float radius = Math.max(780f * iScale, interval * 0.82f);
                    fwd = (float) Math.cos(angle) * radius;
                    lat = (float) Math.sin(angle) * radius;
                    rankIdx = 0;
                    wingSide = (lat < -50f) ? -1 : ((lat > 50f) ? 1 : 0);
                    break;
                }
                case GRAND_LINE_ABREAST:
                case DOCTRINAL_AUTO:
                default: {
                    float centered;
                    if (i == 0) {
                        centered = 0f;
                        rankIdx = 0;
                        wingSide = 0;
                    } else {
                        int wingRank = (i + 1) / 2;
                        int side = (i % 2 == 1) ? -1 : 1;
                        centered = side * wingRank;
                        rankIdx = wingRank;
                        wingSide = side;
                    }
                    fwd = (i == 0) ? 90f * iScale : 0f;
                    lat = centered * interval * 0.90f;
                    break;
                }
            }
            d.fleetFormationRank = rankIdx;
            d.fleetFormationWingSide = wingSide;
            d.fleetFormationSlotIndex = i;
            if (d.consentedWingSide == 0 && wingSide != 0) {
                d.consentedWingSide = wingSide;
            } else if (i == 0) {
                d.consentedWingSide = 0;
            }
            d.fleetFormationOffset.set(axisX * fwd + perpX * lat, axisY * fwd + perpY * lat);
            d.hasFleetFormationOffset = true;
        }
    }

    private static void assignSupportDivisionsFleetFormationOffsets(
            List<DivisionState> supportDivs,
            PermanentDivisionManager.FleetWideFormation resolved,
            float axisX,
            float axisY,
            float perpX,
            float perpY) {
        int nSupport = supportDivs.size();
        float iScale = Math.max(1.0f, CombatPhysicsProfile.getGlobalDivisionIntervalMult());
        for (int i = 0; i < nSupport; i++) {
            DivisionState d = supportDivs.get(i);
            float interval = Math.max(850f * iScale, d.divisionInterval);
            float centered = i - (nSupport - 1) * 0.5f;
            PermanentDivisionManager.LineStation st = (d.lineStation != null)
                    ? d.lineStation
                    : PermanentDivisionManager.LineStation.REAR;
            float baseFwd;
            if (resolved == PermanentDivisionManager.FleetWideFormation.FLEET_PROTECTIVE_BASTION) {
                baseFwd = -120f;
            } else if (st == PermanentDivisionManager.LineStation.VAN && d.archetype != DivisionArchetype.SERVICE_GROUP) {
                baseFwd = 220f;
            } else if (st == PermanentDivisionManager.LineStation.CENTER && d.archetype != DivisionArchetype.SERVICE_GROUP) {
                baseFwd = -360f;
            } else {
                baseFwd = -880f;
            }
            float fwd = baseFwd * iScale;
            float lat = centered * interval * 0.75f;
            d.fleetFormationRank = (st == PermanentDivisionManager.LineStation.VAN) ? 0
                    : (st == PermanentDivisionManager.LineStation.CENTER ? 1 : 2);
            d.fleetFormationWingSide = (centered < -0.05f) ? -1 : ((centered > 0.05f) ? 1 : 0);
            d.fleetFormationSlotIndex = 100 + i;
            d.consentedWingSide = 0;
            d.fleetFormationOffset.set(axisX * fwd + perpX * lat, axisY * fwd + perpY * lat);
            d.hasFleetFormationOffset = true;
        }
    }

    /**
     * Synchronizes Grand Formations and what the OTC considers an appropriate distribution of divisions
     * across the wider fleet ("Consent"). Runs at deployment time (t = 0.0s) before wave placement and
     * before OTC tasking so Main Effort, Reserve, and Port/Center/Starboard wing assignments agree from frame 0.
     */
    public static void synchronizeGrandFormationConsent(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup,
            float now) {
        if (myGroup == null || myGroup.divisions.isEmpty()) return;

        int activeDivCount = 0;
        DivisionState strongestLineDiv = null;
        float strongestLineFp = -1f;
        for (DivisionState div : myGroup.divisions) {
            if (div == null || !div.isAbleCombatEffective() || isDivisionUnderPlayerOverride(div)) continue;
            activeDivCount++;
            float score = computeMainEffortCandidateScore(myGroup, div, now);
            if (score > strongestLineFp) {
                strongestLineFp = score;
                strongestLineDiv = div;
            }
        }
        if (activeDivCount == 0) {
            myGroup.mainEffortDivision = null;
            myGroup.reserveDivision = null;
            for (DivisionState d : myGroup.divisions) {
                if (d != null) {
                    d.isDesignatedMainEffort = false;
                    d.isDesignatedReserve = false;
                }
            }
            return;
        }

        boolean oaActive = isOrchestratedAdvanceActive(engine, myGroup, enemyGroup);
        if (oaActive
                && myGroup.mainEffortDivision != null
                && myGroup.mainEffortDivision.isAbleCombatEffective()
                && !isDivisionUnderPlayerOverride(myGroup.mainEffortDivision)) {
            strongestLineDiv = myGroup.mainEffortDivision;
        }
        myGroup.mainEffortDivision = strongestLineDiv;

        DivisionState bestReserve = selectConsentedReserveCandidate(
                engine, myGroup, enemyGroup, strongestLineDiv, activeDivCount, now);
        boolean reservePlay = myGroup.isPlayEnabled(OtcPlay.RESERVE_AND_GENERAL_CHASE) && myGroup.authority.allowsRetasking();
        float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        float minContactDist = (enemyGroup != null) ? minDistanceBetweenFleets(engine, myGroup, enemyGroup) : Float.MAX_VALUE;
        float effRatio = (myGroup.otcCommandedDivisionCount > 0) ? myGroup.otcTheaterForceRatio : myGroup.forceRatio;
        boolean frontlineInCloseFight = (minContactDist < 1850f * rScale || myGroup.fleetEngagementLevel >= 0.26f)
                && (effRatio <= 1.18f || myGroup.fleetEngagementLevel >= 0.38f);
        boolean isPursuit = isPursuitBattle(engine, myGroup);
        boolean holdReserve = !isPursuit && (reservePlay
                ? (!myGroup.reserveCommitted && !frontlineInCloseFight && now < 90f && activeDivCount >= 4
                        && myGroup.currentPhase != BattlePhase.FIGHTING_RETIREMENT && myGroup.otc.aggressionBias <= 1.35f)
                : (!frontlineInCloseFight && now < 45f && activeDivCount >= 4
                        && myGroup.currentPhase == BattlePhase.APPROACH && myGroup.otc.aggressionBias <= 1.20f));

        for (DivisionState d : myGroup.divisions) {
            if (d == null) continue;
            d.isDesignatedMainEffort = (d == myGroup.mainEffortDivision);
            d.isDesignatedReserve = holdReserve && (d == bestReserve);
            if (isPursuit && d.pursuitSpawnZone != 0) {
                d.consentedWingSide = d.pursuitSpawnZone;
            }
        }
        myGroup.reserveDivision = holdReserve ? bestReserve : null;
    }

    private static float computeMainEffortCandidateScore(BattleGroupState myGroup, DivisionState div, float now) {
        // Score Main Effort / Battle-Line Anvil from real physical Anvil Durability (armor DR + sustainable shield/hull EHP)
        // and live TSFC combat power — NEVER from Deployment Points or blind hull-size archetype multipliers!
        float liveTsf = div.tsfCombatPower > 1f ? div.tsfCombatPower : div.totalFpStrength;
        float anvilUnits = div.anvilDurability > 100f
                ? (div.anvilDurability / 1950f)
                : (div.totalEffectiveHp > 100f ? (div.totalEffectiveHp / 1950f) : liveTsf);
        float mainScore = (anvilUnits * 0.72f + liveTsf * 0.48f) * (1.20f - 0.50f * div.avgFluxLevel);

        DivisionArchetype arch = div.archetype;
        boolean hasAbleNonCarrierCombatDiv = false;
        boolean hasOtherDurableLineAnvilDiv = false;
        if (myGroup != null && myGroup.divisions != null) {
            for (int i = 0, n = myGroup.divisions.size(); i < n; i++) {
                DivisionState other = myGroup.divisions.get(i);
                if (other == null || !other.isAbleCombatEffective()) continue;
                if (other.archetype != null
                        && !other.archetype.isCarrierArchetype()
                        && other.archetype != DivisionArchetype.SERVICE_GROUP) {
                    hasAbleNonCarrierCombatDiv = true;
                }
                if (other != div && other.isDurableLineAnvil()) {
                    hasOtherDurableLineAnvilDiv = true;
                }
            }
        }
        int activeShips = Math.max(1, div.ableMemberCount > 0 ? div.ableMemberCount : div.coreMemberCount);
        float avgShipMaxAnvil = div.maxAnvilDurability / activeShips;
        boolean isCapitalBrickAnvil = div.isDurableLineAnvil() && avgShipMaxAnvil >= 68000f;
        if (isCapitalBrickAnvil) {
            mainScore = mainScore * 2.05f + 25f;
        } else if (div.isDurableLineAnvil()) {
            mainScore *= 1.40f;
        } else if (arch != null && arch.isMissileArchetype()) {
            mainScore *= (hasOtherDurableLineAnvilDiv ? 0.52f : 0.78f);
        } else if (arch != null && arch.isFastStrikeArchetype()) {
            // Fast Battlecruisers / Strike Cruisers without dreadnought durability should flank/standoff, not tank the line
            mainScore *= (hasOtherDurableLineAnvilDiv ? 0.72f : 1.05f);
        } else if (arch != null && arch.isCruiserArchetype() && !arch.isPhaseArchetype()) {
            mainScore *= 1.25f;
        } else if (arch != null && arch.isPhaseArchetype()) {
            mainScore *= 0.42f;
        } else if (arch != null && arch.isCarrierArchetype()) {
            // Pure carriers / carrier standoff divisions must NEVER become the G. Wedge vanguard spearhead
            // while any non-carrier warship division (Destroyer/Frigate/Cruiser/Battleship) is combat-effective!
            if (hasAbleNonCarrierCombatDiv && DivisionCommanderAI.isCarrierStandoffPosture(div, now)) {
                mainScore = mainScore * 0.03f - 50f;
            } else if (arch == DivisionArchetype.CARRIER_GROUP) {
                mainScore *= (hasAbleNonCarrierCombatDiv ? 0.08f : 0.35f);
            } else {
                mainScore *= (hasAbleNonCarrierCombatDiv ? 0.05f : 0.12f);
            }
        } else if (arch == DivisionArchetype.SERVICE_GROUP) {
            mainScore *= 0.04f;
        }
        DivisionMissionType mission = DivisionCommanderAI.resolveActiveMission(div, now);
        if (mission == DivisionMissionType.ENVELOPMENT
                || mission == DivisionMissionType.SCREEN
                || mission == DivisionMissionType.RESERVE
                || mission == DivisionMissionType.SCOUTING) {
            mainScore *= 0.55f;
        } else if (mission == DivisionMissionType.STANDOFF_ENGAGEMENT
                || div.mainMission == DivisionMissionType.STANDOFF_ENGAGEMENT) {
            // Respect explicit Standoff configuration when another durable line anvil can hold the line!
            mainScore *= (hasOtherDurableLineAnvilDiv ? 0.50f : 0.92f);
        }
        if (div == myGroup.mainEffortDivision) {
            mainScore *= 1.15f;
        }
        if (div.underDirectObjectiveOrder || div.underDirectWaypointOrder) {
            mainScore *= 0.15f;
        }
        return mainScore;
    }

    private static DivisionState selectConsentedReserveCandidate(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup,
            DivisionState strongestLineDiv,
            int activeDivCount,
            float now) {
        if (myGroup.reserveDivision != null
                && myGroup.reserveDivision.isAbleCombatEffective()
                && !isDivisionUnderPlayerOverride(myGroup.reserveDivision)
                && myGroup.reserveDivision != strongestLineDiv
                && isOrchestratedAdvanceActive(engine, myGroup, enemyGroup)) {
            return myGroup.reserveDivision;
        }
        DivisionState bestReserveCandidate = null;
        float bestReserveScore = -1f;
        for (DivisionState div : myGroup.divisions) {
            if (div == null || !div.isAbleCombatEffective() || isDivisionUnderPlayerOverride(div)) continue;
            if (div == strongestLineDiv
                    || (div.archetype != null && div.archetype.isCarrierArchetype())
                    || div.archetype == DivisionArchetype.SERVICE_GROUP) {
                continue;
            }
            DivisionMissionType divMission = DivisionCommanderAI.resolveActiveMission(div, now);
            boolean explicitReserve = (divMission == DivisionMissionType.RESERVE);
            // Honor explicit player/doctrine RESERVE missions on any warship division (including Battlecruisers!);
            // only exclude heavy line divisions from automatic opportunistic reserve drafting when not assigned to RESERVE.
            if (!explicitReserve) {
                if (div.isDurableLineAnvil()
                        || (div.archetype != null && div.archetype.isBattleshipArchetype())
                        || div.archetype == DivisionArchetype.CRUISER_DIVISION
                        || div.archetype == DivisionArchetype.MISSILE_CRUISER_DIVISION
                        || div.archetype == DivisionArchetype.STRIKE_CRUISER_DIVISION) {
                    continue;
                }
                // Consent: never hijack divisions explicitly assigned to Envelopment, Screen, Scouting, or Standoff into
                // Reserve unless their mission is RESERVE (prevents yanking a Scouting Destroyer division backward at t=1.5s!)
                if (activeDivCount < 4
                        || divMission == DivisionMissionType.ENVELOPMENT
                        || divMission == DivisionMissionType.SCREEN
                        || divMission == DivisionMissionType.SCOUTING
                        || divMission == DivisionMissionType.STANDOFF_ENGAGEMENT) {
                    continue;
                }
            }
            float distToEnemy = (enemyGroup != null) ? distanceToNearestEnemyDivision(engine, div, enemyGroup) : 4000f;
            float distFactor = (distToEnemy < Float.MAX_VALUE * 0.5f) ? (distToEnemy * 0.001f) : 2.0f;
            float timeRefRadius = 2400f * CombatPhysicsProfile.getWeaponRangeScale(engine);
            float timeFreedomBonus = div.timeFreedomFactor * 0.85f + (div.effectiveTimeRadius / timeRefRadius) * 0.45f;
            float speedBonus = Math.min(1.4f, Math.max(0f, (div.weightedTimeSpeed - 55f) / 65f));
            float reserveScore = distFactor + (div.isFastFlanker ? 1.5f : 0.8f) + speedBonus + timeFreedomBonus - div.avgFluxLevel;
            if (explicitReserve) {
                reserveScore += 6.5f;
            }
            if (div == myGroup.reserveDivision) {
                reserveScore += 1.5f;
            }
            if (reserveScore > bestReserveScore) {
                bestReserveScore = reserveScore;
                bestReserveCandidate = div;
            }
        }
        return bestReserveCandidate;
    }

    /**
     * Orders {@code combatDivs} (with {@code combatDivs.get(0)} as Main Effort) by doctrinal Grand Formation
     * role tier (Inner Line: Heavy/Screen -> Mid Wing: Destroyers -> Outer Horns: Fast Flankers / Envelopment / Scouts)
     * and locks Port (-1) vs Starboard (+1) wing pairing so divisions never swap wings after deployment.
     */
    private static void orderCombatDivisionsByConsent(
            BattleGroupState myGroup,
            List<DivisionState> combatDivs,
            float perpX,
            float perpY,
            float now) {
        if (combatDivs == null || combatDivs.size() <= 1) return;

        boolean canReuseLockedSlots = myGroup.grandFormationConsentLocked
                && myGroup.consentedDivisionCount == combatDivs.size();
        if (canReuseLockedSlots) {
            for (int i = 1; i < combatDivs.size(); i++) {
                DivisionState d = combatDivs.get(i);
                if (d.fleetFormationSlotIndex < 1 || d.fleetFormationSlotIndex >= combatDivs.size()) {
                    canReuseLockedSlots = false;
                    break;
                }
            }
        }
        if (canReuseLockedSlots) {
            List<DivisionState> wings = new ArrayList<>(combatDivs.subList(1, combatDivs.size()));
            wings.sort((a, b) -> Integer.compare(a.fleetFormationSlotIndex, b.fleetFormationSlotIndex));
            for (int i = 0; i < wings.size(); i++) {
                combatDivs.set(i + 1, wings.get(i));
            }
            return;
        }

        List<DivisionState> wings = new ArrayList<>(combatDivs.subList(1, combatDivs.size()));
        wings.sort((a, b) -> {
            int tierA = computeGrandFormationRoleTier(a, now);
            int tierB = computeGrandFormationRoleTier(b, now);
            if (tierA != tierB) return Integer.compare(tierA, tierB);
            int fpCmp = Float.compare(b.totalFpStrength, a.totalFpStrength);
            if (fpCmp != 0) return fpCmp;
            return Integer.compare(a.divisionNumber, b.divisionNumber);
        });

        // Within each symmetric wing pair (slot 2k-1 = Port -1, slot 2k = Starboard +1), match each division
        // to its consented wing side or current lateral offset along (perpX, perpY) so divisions never cross the fleet!
        for (int idx = 0; idx + 1 < wings.size(); idx += 2) {
            DivisionState dPort = wings.get(idx);
            DivisionState dStar = wings.get(idx + 1);
            float latA = (dPort.consentedWingSide != 0)
                    ? (dPort.consentedWingSide * 2000f)
                    : ((dPort.centroid.x - myGroup.fleetCentroid.x) * perpX
                            + (dPort.centroid.y - myGroup.fleetCentroid.y) * perpY);
            float latB = (dStar.consentedWingSide != 0)
                    ? (dStar.consentedWingSide * 2000f)
                    : ((dStar.centroid.x - myGroup.fleetCentroid.x) * perpX
                            + (dStar.centroid.y - myGroup.fleetCentroid.y) * perpY);
            if (latA > latB + 15f) {
                wings.set(idx, dStar);
                wings.set(idx + 1, dPort);
            }
            wings.get(idx).consentedWingSide = -1;
            wings.get(idx + 1).consentedWingSide = 1;
        }
        if (wings.size() % 2 == 1) {
            DivisionState last = wings.get(wings.size() - 1);
            if (last.consentedWingSide == 0) {
                last.consentedWingSide = -1;
            }
        }

        combatDivs.get(0).fleetFormationSlotIndex = 0;
        combatDivs.get(0).consentedWingSide = 0;
        for (int i = 0; i < wings.size(); i++) {
            DivisionState w = wings.get(i);
            w.fleetFormationSlotIndex = i + 1;
            combatDivs.set(i + 1, w);
        }
        myGroup.grandFormationConsentLocked = true;
        myGroup.consentedDivisionCount = combatDivs.size();
    }

    private static int computeGrandFormationRoleTier(DivisionState d, float now) {
        if (d == null) return 3;
        DivisionMissionType mission = DivisionCommanderAI.resolveActiveMission(d, now);
        if ((d.archetype != null && d.archetype.isBattleshipArchetype())
                || d.archetype == DivisionArchetype.CRUISER_DIVISION
                || d.archetype == DivisionArchetype.MISSILE_CRUISER_DIVISION
                || d.archetype == DivisionArchetype.STRIKE_CRUISER_DIVISION
                || mission == DivisionMissionType.SCREEN) {
            return 1; // Inner Battleline adjacent to Main Effort
        }
        if ((d.archetype != null && d.archetype.isDestroyerArchetype())
                && mission != DivisionMissionType.ENVELOPMENT
                && mission != DivisionMissionType.SCOUTING) {
            return 2; // Mid-Wing Support Line
        }
        return 3; // Outer Flanks / Horns (Frigates, Fast Flankers, Envelopment, Scouting)
    }

    /**
     * Formation-Aware Combat Deployment Hijack (built on top of vanilla CombatFleetManager.deploy as a failsafe):
     * Rearranges newly spawned deployment waves into their Fleet-Wide and Intra-Division formations at the map
     * entry zone and synchronizes their travel-drive burn durations so entire fleets and divisions zoom into
     * the battlefield already in formation (modulated by Fleet Doctrine, OTC personality, Division personality,
     * and Division settings). If any error occurs, restores the exact vanilla deployment state.
     */
    /**
     * Returns true if "Orchestrated Advance" is currently active for {@code group}:
     * the fleet advances cohesively in its given Fleet-Wide Formation toward the enemy until significant contact is made.
     */
    /**
     * Spec 01 C2-INV-09: Fog-safe Endgame Mop-Up detector.
     * Fires only after initial deployment (`now >= 25s`), outside Rearguard Actions, when the enemy has zero
     * undeployed reserves, no active reinforcement hazard, no stationary bastion on field, overwhelming theater
     * TSFC superiority (`>= 4.0x`, which already accounts for total enemy fleet TSFC so unspotted main bodies in
     * Fog of War never trigger false mop-up), and only light remnant TSFC (`<= max(30, 0.20x friendly TSFC)`) visible.
     */
    public static boolean isEndgameMopUpActive(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup,
            float now) {
        if (myGroup == null || now < 25f) return false;
        if (myGroup.missionContext == MissionContextType.REARGUARD_ACTION) return false;
        if (myGroup.enemyUndeployedReserveFp > 1.0f || myGroup.enemyReinforcementHazard >= 0.25f) {
            return false;
        }
        float friendlyRefFp = Math.max(myGroup.otcTheaterFriendlyStrength, myGroup.totalFriendlyStrength);
        if (friendlyRefFp < 35f) {
            return false;
        }
        float visibleEnemyFp = 0f;
        if (enemyGroup != null) {
            for (DivisionState eDiv : getEffectiveEnemyDivisions(engine, enemyGroup)) {
                if (eDiv == null || !eDiv.isCombatEffective()) continue;
                if (BattlefieldFirepowerEvaluator.isStationBastionDivision(eDiv) && isDivisionVisibleToSide(engine, myGroup.side, eDiv)) {
                    return false;
                }
                visibleEnemyFp += getVisibleFpForSide(engine, myGroup.side, eDiv);
            }
        } else {
            visibleEnemyFp = myGroup.totalEnemyStrength;
            if (myGroup.primaryThreatEnemyDivision != null
                    && BattlefieldFirepowerEvaluator.isStationBastionDivision(myGroup.primaryThreatEnemyDivision)) {
                return false;
            }
        }
        if (visibleEnemyFp <= 0.1f) {
            return false;
        }
        if (visibleEnemyFp > Math.max(30f, friendlyRefFp * 0.20f)) {
            return false;
        }
        float effRatio = (myGroup.otcTheaterForceRatio > 0.1f)
                ? myGroup.otcTheaterForceRatio
                : ((myGroup.forceRatio > 0.1f) ? myGroup.forceRatio : (friendlyRefFp / visibleEnemyFp));
        if (enemyGroup != null && enemyGroup.totalFriendlyStrength > 0.1f) {
            effRatio = Math.min(effRatio, friendlyRefFp / enemyGroup.totalFriendlyStrength);
        }
        return effRatio >= 4.0f;
    }

    public static boolean isOrchestratedAdvanceActive(
            CombatEngineAPI engine,
            BattleGroupState group,
            BattleGroupState enemyGroup) {
        if (group == null || !group.orchestratedAdvance) return false;
        if (isPursuitBattle(engine, group)) {
            return false;
        }
        if (group.fleetWideFormation == PermanentDivisionManager.FleetWideFormation.NONE
                || group.activeFleetWideFormation == PermanentDivisionManager.FleetWideFormation.NONE) {
            return false;
        }
        if (isFullAssaultActive(engine, group)) {
            group.orchestratedAdvanceContactMade = true;
            return false;
        }
        if (group.orchestratedAdvanceContactMade) {
            return false;
        }
        if (group.fleetEngagementLevel >= 0.22f
                || group.smoothedEngagementLevel >= 0.22f
                || group.engagedMassFraction >= 0.20f
                || group.mainEffortEngaged) {
            group.orchestratedAdvanceContactMade = true;
            return false;
        }
        int engagedLineOrMediumDivs = 0;
        float nowCheck = (engine != null) ? engine.getTotalElapsedTime(false) : 0f;
        float lightScoutFpThreshold = Math.max(18f, group.totalFriendlyStrength * 0.14f);
        for (DivisionState d : group.divisions) {
            if (d == null || !d.isCombatEffective()) continue;
            DivisionMissionType dMis = DivisionCommanderAI.resolveActiveMission(d, nowCheck);
            boolean isLightAdvanceScout = d != group.mainEffortDivision
                    && d.archetype != null
                    && (d.archetype.isFrigateArchetype() || d.archetype == DivisionArchetype.PHASE_DIVISION)
                    && d.totalFpStrength < lightScoutFpThreshold
                    && (dMis == DivisionMissionType.SCOUTING || dMis == DivisionMissionType.ENVELOPMENT);
            if (!isLightAdvanceScout && d.violentContactIntensity >= 0.30f) {
                engagedLineOrMediumDivs++;
            }
            if (!isLightAdvanceScout
                    && (d.inRangeFirepowerScore >= 180f
                    || d.incomingInRangeFirepower >= 180f
                    || d.violentContactIntensity >= 0.35f)) {
                group.orchestratedAdvanceContactMade = true;
                return false;
            }
        }
        if (engagedLineOrMediumDivs >= 2
                || (group.engagedDivisionCount >= 4 && group.engagedFpMass >= Math.max(36f, group.totalFriendlyStrength * 0.20f))) {
            group.orchestratedAdvanceContactMade = true;
            return false;
        }
        if (group.mainEffortDivision != null && enemyGroup != null) {
            float dist = distanceToNearestEnemyDivision(engine, group.mainEffortDivision, enemyGroup);
            float contactThreshold = Math.max(1250f, group.mainEffortDivision.standoffRange * 1.15f);
            if (dist <= contactThreshold) {
                group.orchestratedAdvanceContactMade = true;
                return false;
            }
        }
        return true;
    }

    public static void hijackNewlyDeployedWaveIntoFormation(
            CombatEngineAPI engine,
            BattleGroupState group,
            BattleGroupState enemyGroup,
            List<ShipAPI> newlyDeployedShips,
            float now) {
        if (engine == null || group == null || newlyDeployedShips == null || newlyDeployedShips.isEmpty()) {
            return;
        }
        if (isPursuitBattle(engine, group)) {
            // In pursuit battles (INTERCEPTION / REARGUARD_ACTION), fleet-wide formations are disabled so ships
            // deployed Center, Deploy Left, or Deploy Right are never teleported or pinned to another flank.
            for (ShipAPI s : newlyDeployedShips) {
                if (s != null && s.getId() != null) {
                    group.formationSpawnHijackedShipIds.add(s.getId());
                }
            }
            group.activeFleetWideFormation = PermanentDivisionManager.FleetWideFormation.NONE;
            java.util.Map<DivisionState, List<ShipAPI>> waveShipsByDiv = new java.util.LinkedHashMap<>();
            for (ShipAPI s : newlyDeployedShips) {
                if (s == null || !s.isAlive() || s.isFighter()) continue;
                DivisionState d = group.shipIdToDivision.get(s.getId());
                if (d == null) {
                    for (DivisionState cand : group.divisions) {
                        if (cand != null && cand.members.contains(s)) {
                            d = cand;
                            if (s.getId() != null) group.shipIdToDivision.put(s.getId(), cand);
                            break;
                        }
                    }
                }
                if (d == null) continue;
                List<ShipAPI> list = waveShipsByDiv.get(d);
                if (list == null) {
                    list = new ArrayList<>();
                    waveShipsByDiv.put(d, list);
                }
                list.add(s);
            }
            for (java.util.Map.Entry<DivisionState, List<ShipAPI>> entry : waveShipsByDiv.entrySet()) {
                DivisionState d = entry.getKey();
                List<ShipAPI> ships = entry.getValue();
                if (d == null || ships == null || ships.isEmpty()) continue;
                int leftCnt = 0;
                int rightCnt = 0;
                int centerCnt = 0;
                float sumX = 0f;
                float sumY = 0f;
                float sumHx = 0f;
                float sumHy = 0f;
                for (ShipAPI s : ships) {
                    int z = resolveShipPursuitSpawnZone(engine, s);
                    if (z < 0) leftCnt++;
                    else if (z > 0) rightCnt++;
                    else centerCnt++;
                    sumX += s.getLocation().x;
                    sumY += s.getLocation().y;
                    double r = Math.toRadians(s.getFacing());
                    sumHx += (float) Math.cos(r);
                    sumHy += (float) Math.sin(r);
                }
                int zone = 0;
                if (leftCnt > rightCnt && leftCnt >= centerCnt && leftCnt > 0) zone = -1;
                else if (rightCnt > leftCnt && rightCnt >= centerCnt && rightCnt > 0) zone = 1;
                d.pursuitSpawnZone = zone;
                d.fleetFormationWingSide = zone;
                if (zone != 0) {
                    d.consentedWingSide = zone;
                }
                d.hasFleetFormationOffset = false;
                d.fleetFormationOffset.set(0f, 0f);
                float hLen = (float) Math.sqrt(sumHx * sumHx + sumHy * sumHy);
                if (hLen > 0.01f) {
                    d.formationHeadingX = sumHx / hLen;
                    d.formationHeadingY = sumHy / hLen;
                } else if (zone < 0) {
                    d.formationHeadingX = 1f;
                    d.formationHeadingY = 0f;
                } else if (zone > 0) {
                    d.formationHeadingX = -1f;
                    d.formationHeadingY = 0f;
                } else {
                    d.formationHeadingX = 0f;
                    d.formationHeadingY = getBattleGroupForwardDirY(group);
                }
                d.formationHeadingInitialized = true;
                float cx = sumX / ships.size();
                float cy = sumY / ships.size();
                d.centroid.set(cx, cy);
                d.stationPoint.set(cx + d.formationHeadingX * 1800f, cy + d.formationHeadingY * 1800f);
                d.initialDeploymentMarshalled = true;
            }
            // Always marshal pursuit waves by zones (CENTER, LEFT, RIGHT) so vanilla's hull-size-sorted DeploymentSpec
            // never leaves divisions interleaved across each other within the same pursuit zone.
            marshalPursuitWaveByZones(engine, group, waveShipsByDiv, newlyDeployedShips, now);
            group.initialDeploymentDone = true;
            return;
        }
        if (!group.deployInFleetFormation
                || group.fleetWideFormation == PermanentDivisionManager.FleetWideFormation.NONE) {
            for (ShipAPI s : newlyDeployedShips) {
                if (s != null && s.getId() != null) group.formationSpawnHijackedShipIds.add(s.getId());
            }
            return;
        }
        if (group.divisions.isEmpty()) {
            return;
        }
        for (ShipAPI s : newlyDeployedShips) {
            if (s != null && s.getId() != null) group.formationSpawnHijackedShipIds.add(s.getId());
        }

        final int count = newlyDeployedShips.size();
        final float[] backupLocX = new float[count];
        final float[] backupLocY = new float[count];
        final float[] backupVelX = new float[count];
        final float[] backupVelY = new float[count];
        final float[] backupFacing = new float[count];
        for (int i = 0; i < count; i++) {
            ShipAPI s = newlyDeployedShips.get(i);
            if (s != null) {
                backupLocX[i] = s.getLocation().x;
                backupLocY[i] = s.getLocation().y;
                backupVelX[i] = s.getVelocity().x;
                backupVelY[i] = s.getVelocity().y;
                backupFacing[i] = s.getFacing();
            }
        }

        try {
            updateFleetWideFormationGeometry(engine, group, enemyGroup);

            List<DivisionState> deployingDivs = new ArrayList<>();
            java.util.Map<DivisionState, List<ShipAPI>> waveShipsByDiv = new java.util.LinkedHashMap<>();
            float waveSumX = 0f;
            float waveSumY = 0f;
            float waveWeight = 0f;
            float frontmostEntryY = (group.side == 0) ? -Float.MAX_VALUE : Float.MAX_VALUE;
            boolean anyTravelDriveActive = false;

            for (ShipAPI s : newlyDeployedShips) {
                if (s == null || !s.isAlive() || s.isFighter()) continue;
                DivisionState d = group.shipIdToDivision.get(s.getId());
                if (d == null) {
                    for (DivisionState cand : group.divisions) {
                        if (cand != null && cand.members.contains(s)) {
                            d = cand;
                            if (s.getId() != null) group.shipIdToDivision.put(s.getId(), cand);
                            break;
                        }
                    }
                }
                if (d == null) continue;
                List<ShipAPI> list = waveShipsByDiv.get(d);
                if (list == null) {
                    list = new ArrayList<>();
                    waveShipsByDiv.put(d, list);
                    deployingDivs.add(d);
                }
                list.add(s);
                float w = Math.max(1f, ShipCapabilityProfile.resolveShipFpStrength(s));
                waveSumX += s.getLocation().x * w;
                waveSumY += s.getLocation().y * w;
                waveWeight += w;
                if (group.side == 0) {
                    if (s.getLocation().y > frontmostEntryY) frontmostEntryY = s.getLocation().y;
                } else {
                    if (s.getLocation().y < frontmostEntryY) frontmostEntryY = s.getLocation().y;
                }
                if (s.getTravelDrive() != null && s.getTravelDrive().isActive()) {
                    anyTravelDriveActive = true;
                }
            }

            if (deployingDivs.isEmpty() || waveWeight <= 0f) {
                return;
            }

            float waveCenterX = waveSumX / waveWeight;
            float waveAverageY = waveSumY / waveWeight;
            float mapW = Math.max(8000f, engine.getMapWidth());
            float mapH = Math.max(8000f, engine.getMapHeight());
            float maxAbsX = mapW * 0.42f;
            float maxAbsY = mapH * 0.42f;
            float fwdDirY = (group.side == 0) ? 1f : -1f;

            float avgOffsetX = 0f;
            float avgOffsetY = 0f;
            float offsetWeightSum = 0f;
            for (DivisionState d : deployingDivs) {
                float dw = Math.max(4f, d.totalFpStrength);
                avgOffsetX += d.fleetFormationOffset.x * dw;
                avgOffsetY += d.fleetFormationOffset.y * dw;
                offsetWeightSum += dw;
            }
            if (offsetWeightSum > 0f) {
                avgOffsetX /= offsetWeightSum;
                avgOffsetY /= offsetWeightSum;
            }

            float otcStrictness = (group.otc != null) ? group.otc.stationKeepingStrictness : 1.0f;
            float otcAggression = (group.otc != null) ? group.otc.aggressionBias : 1.0f;
            float authorityScale = (group.authority == PermanentDivisionManager.OtcAuthority.POSITIVE_CONTROL)
                    ? 0.92f
                    : (group.authority == PermanentDivisionManager.OtcAuthority.COMMAND_BY_NEGATION ? 1.12f : 1.0f);
            float otcCohesionScale = authorityScale * Math.max(0.82f, Math.min(1.22f, 2.0f - otcStrictness));

            float entryBaseY;
            if (anyTravelDriveActive) {
                float rawEntryY = frontmostEntryY - fwdDirY * 160f;
                entryBaseY = (fwdDirY > 0f)
                        ? Math.max(-mapH * 0.5f + 450f, rawEntryY)
                        : Math.min(mapH * 0.5f - 450f, rawEntryY);
            } else {
                entryBaseY = waveAverageY;
            }
            float mapScale = CombatPhysicsProfile.getMapScale(engine);
            float stopInset = Math.min(mapH * 0.22f, 2150f * mapScale);
            float vanillaStopLineY = (group.side == 0)
                    ? (-mapH * 0.5f + stopInset)
                    : (mapH * 0.5f - stopInset);
            float travelDistToStopLine = (group.side == 0)
                    ? (vanillaStopLineY - entryBaseY)
                    : (entryBaseY - vanillaStopLineY);
            float maxWaveBurnCap = 4.20f * Math.max(1f, (float) Math.sqrt(mapScale));
            float maxSyncBurnCap = 4.50f * Math.max(1f, (float) Math.sqrt(mapScale));
            float effBurnVel = 600f * Math.max(1f, mapScale * 0.55f);
            float baseWaveBurnDur = Math.max(1.30f, Math.min(maxWaveBurnCap, travelDistToStopLine / effBurnVel));
            float otcBurnBonus = (otcAggression - 1.0f) * 0.35f;
            float syncFleetBurnDur = Math.max(1.20f, Math.min(maxSyncBurnCap, baseWaveBurnDur + otcBurnBonus));

            Set<ShipAPI> unplacedWaveShips = new HashSet<>();
            for (List<ShipAPI> divShips : waveShipsByDiv.values()) {
                for (ShipAPI s : divShips) {
                    if (s != null && !(s == engine.getPlayerShip() && !engine.isUIAutopilotOn())) {
                        unplacedWaveShips.add(s);
                    }
                }
            }

            for (DivisionState div : deployingDivs) {
                List<ShipAPI> divWaveShips = waveShipsByDiv.get(div);
                if (divWaveShips == null || divWaveShips.isEmpty()) continue;
                placeDivisionWaveShipsInFormation(
                        engine, group, div, divWaveShips, deployingDivs.size(),
                        waveCenterX, waveAverageY, entryBaseY, avgOffsetX, avgOffsetY,
                        otcStrictness, otcCohesionScale, syncFleetBurnDur,
                        maxAbsX, maxAbsY, fwdDirY, anyTravelDriveActive, unplacedWaveShips, now);
            }
            group.initialDeploymentDone = true;
        } catch (Throwable t) {
            for (int i = 0; i < count; i++) {
                ShipAPI s = newlyDeployedShips.get(i);
                if (s != null && s.getId() != null) group.formationSpawnHijackedShipIds.add(s.getId());
                if (s != null && s.isAlive()) {
                    s.getLocation().set(backupLocX[i], backupLocY[i]);
                    s.getVelocity().set(backupVelX[i], backupVelY[i]);
                    s.setFacing(backupFacing[i]);
                }
            }
        }
    }

    private static void marshalPursuitWaveByZones(
            CombatEngineAPI engine,
            BattleGroupState group,
            java.util.Map<DivisionState, List<ShipAPI>> waveShipsByDiv,
            List<ShipAPI> newlyDeployedShips,
            float now) {
        if (engine == null || group == null || waveShipsByDiv == null || waveShipsByDiv.isEmpty()) {
            return;
        }
        final int count = newlyDeployedShips.size();
        final float[] backupLocX = new float[count];
        final float[] backupLocY = new float[count];
        final float[] backupVelX = new float[count];
        final float[] backupVelY = new float[count];
        final float[] backupFacing = new float[count];
        for (int i = 0; i < count; i++) {
            ShipAPI s = newlyDeployedShips.get(i);
            if (s != null) {
                backupLocX[i] = s.getLocation().x;
                backupLocY[i] = s.getLocation().y;
                backupVelX[i] = s.getVelocity().x;
                backupVelY[i] = s.getVelocity().y;
                backupFacing[i] = s.getFacing();
            }
        }

        try {
            float mapW = Math.max(8000f, engine.getMapWidth());
            float mapH = Math.max(8000f, engine.getMapHeight());
            float maxAbsX = mapW * 0.44f;
            float maxAbsY = mapH * 0.48f;
            float otcStrictness = (group.otc != null) ? group.otc.stationKeepingStrictness : 1.0f;
            float otcAggression = (group.otc != null) ? group.otc.aggressionBias : 1.0f;
            float authorityScale = (group.authority == PermanentDivisionManager.OtcAuthority.POSITIVE_CONTROL)
                    ? 0.92f
                    : (group.authority == PermanentDivisionManager.OtcAuthority.COMMAND_BY_NEGATION ? 1.12f : 1.0f);
            float otcCohesionScale = authorityScale * Math.max(0.82f, Math.min(1.22f, 2.0f - otcStrictness));

            java.util.Map<DivisionState, List<ShipAPI>> centerWaveByDiv = new java.util.LinkedHashMap<>();
            java.util.Map<DivisionState, List<ShipAPI>> leftWaveByDiv = new java.util.LinkedHashMap<>();
            java.util.Map<DivisionState, List<ShipAPI>> rightWaveByDiv = new java.util.LinkedHashMap<>();
            List<DivisionState> centerDivs = new ArrayList<>();
            List<DivisionState> leftFlankDivs = new ArrayList<>();
            List<DivisionState> rightFlankDivs = new ArrayList<>();
            for (java.util.Map.Entry<DivisionState, List<ShipAPI>> entry : waveShipsByDiv.entrySet()) {
                DivisionState d = entry.getKey();
                List<ShipAPI> ships = entry.getValue();
                if (d == null || ships == null || ships.isEmpty()) continue;
                for (ShipAPI s : ships) {
                    if (s == null || !s.isAlive()) continue;
                    int z = resolveShipPursuitSpawnZone(engine, s);
                    if (z < 0) {
                        List<ShipAPI> l = leftWaveByDiv.get(d);
                        if (l == null) {
                            l = new ArrayList<>();
                            leftWaveByDiv.put(d, l);
                            leftFlankDivs.add(d);
                        }
                        l.add(s);
                    } else if (z > 0) {
                        List<ShipAPI> r = rightWaveByDiv.get(d);
                        if (r == null) {
                            r = new ArrayList<>();
                            rightWaveByDiv.put(d, r);
                            rightFlankDivs.add(d);
                        }
                        r.add(s);
                    } else {
                        List<ShipAPI> c = centerWaveByDiv.get(d);
                        if (c == null) {
                            c = new ArrayList<>();
                            centerWaveByDiv.put(d, c);
                            centerDivs.add(d);
                        }
                        c.add(s);
                    }
                }
            }

            Set<ShipAPI> unplacedWaveShips = new HashSet<>();
            for (List<ShipAPI> divShips : waveShipsByDiv.values()) {
                for (ShipAPI s : divShips) {
                    if (s != null && !(s == engine.getPlayerShip() && !engine.isUIAutopilotOn())) {
                        unplacedWaveShips.add(s);
                    }
                }
            }

            if (!centerDivs.isEmpty()) {
                float fwdDirY = getBattleGroupForwardDirY(group);
                float waveSumX = 0f;
                float waveSumY = 0f;
                float waveWeight = 0f;
                boolean anyCenterTravelDrive = false;
                for (DivisionState d : centerDivs) {
                    List<ShipAPI> ships = centerWaveByDiv.get(d);
                    if (ships == null) continue;
                    for (ShipAPI s : ships) {
                        if (s == null || !s.isAlive()) continue;
                        float w = Math.max(1f, ShipCapabilityProfile.resolveShipFpStrength(s));
                        waveSumX += s.getLocation().x * w;
                        waveSumY += s.getLocation().y * w;
                        waveWeight += w;
                        if (s.getTravelDrive() != null && s.getTravelDrive().isActive()) {
                            anyCenterTravelDrive = true;
                        }
                    }
                }
                if (waveWeight > 0f) {
                    float waveCenterX = waveSumX / waveWeight;
                    float waveAverageY = waveSumY / waveWeight;
                    float entryBaseY = waveAverageY;
                    float otcBurnBonus = (otcAggression - 1.0f) * 0.25f;
                    float syncFleetBurnDur = Math.max(1.20f, Math.min(2.20f, 1.50f + otcBurnBonus));

                    List<DivisionState> combatCenterDivs = new ArrayList<>();
                    List<DivisionState> supportCenterDivs = new ArrayList<>();
                    for (DivisionState d : centerDivs) {
                        if ((d.archetype != null && d.archetype.isCarrierArchetype())
                                || d.archetype == DivisionArchetype.SERVICE_GROUP
                                || d.isDesignatedReserve) {
                            supportCenterDivs.add(d);
                        } else {
                            combatCenterDivs.add(d);
                        }
                    }
                    if (combatCenterDivs.isEmpty()) {
                        combatCenterDivs.addAll(supportCenterDivs);
                        supportCenterDivs.clear();
                    }

                    assignPursuitCenterRowOffsets(combatCenterDivs, centerWaveByDiv, otcCohesionScale, 0f);
                    if (!supportCenterDivs.isEmpty()) {
                        assignPursuitCenterRowOffsets(supportCenterDivs, centerWaveByDiv, otcCohesionScale, -fwdDirY * 320f);
                    }

                    for (DivisionState div : centerDivs) {
                        List<ShipAPI> divWaveShips = centerWaveByDiv.get(div);
                        if (divWaveShips == null || divWaveShips.isEmpty()) continue;
                        placeDivisionWaveShipsInFormation(
                                engine, group, div, divWaveShips, centerDivs.size(),
                                waveCenterX, waveAverageY, entryBaseY, 0f, 0f,
                                otcStrictness, otcCohesionScale, syncFleetBurnDur,
                                maxAbsX, maxAbsY, fwdDirY, anyCenterTravelDrive, unplacedWaveShips, now);
                        div.fleetFormationOffset.set(0f, 0f);
                        div.hasFleetFormationOffset = false;
                    }
                }
            }

            if (!leftFlankDivs.isEmpty()) {
                placeFlankPursuitWaveDivisions(
                        engine, group, leftFlankDivs, leftWaveByDiv, -1,
                        otcStrictness, otcCohesionScale, unplacedWaveShips, now);
            }
            if (!rightFlankDivs.isEmpty()) {
                placeFlankPursuitWaveDivisions(
                        engine, group, rightFlankDivs, rightWaveByDiv, 1,
                        otcStrictness, otcCohesionScale, unplacedWaveShips, now);
            }
        } catch (Throwable t) {
            for (int i = 0; i < count; i++) {
                ShipAPI s = newlyDeployedShips.get(i);
                if (s != null && s.isAlive()) {
                    s.getLocation().set(backupLocX[i], backupLocY[i]);
                    s.getVelocity().set(backupVelX[i], backupVelY[i]);
                    s.setFacing(backupFacing[i]);
                }
            }
        }
    }

    private static void assignPursuitCenterRowOffsets(
            List<DivisionState> rowDivs,
            java.util.Map<DivisionState, List<ShipAPI>> waveShipsByDiv,
            float otcCohesionScale,
            float rowOffsetY) {
        if (rowDivs == null || rowDivs.isEmpty()) return;
        int n = rowDivs.size();
        if (n == 1) {
            DivisionState d = rowDivs.get(0);
            d.fleetFormationOffset.set(0f, rowOffsetY);
            d.hasFleetFormationOffset = false;
            return;
        }
        float[] widths = new float[n];
        float totalSpan = 0f;
        for (int i = 0; i < n; i++) {
            DivisionState d = rowDivs.get(i);
            List<ShipAPI> ships = (waveShipsByDiv != null) ? waveShipsByDiv.get(d) : null;
            int shipCount = (ships != null && !ships.isEmpty()) ? ships.size() : d.members.size();
            float divStrictness = (d.commander != null) ? d.commander.stationKeepingStrictness : 1.0f;
            float effSpacing = Math.max(210f, d.stationSpacing * Math.max(0.78f, Math.min(1.30f, d.stationKeepingMult * (1.85f - 0.85f * divStrictness))));
            int maxRank = Math.max(1, shipCount / 2);
            float formationSpan = 2f * maxRank * effSpacing + 420f;
            float w = Math.max(580f, Math.max(d.divisionInterval * otcCohesionScale, formationSpan / Math.max(0.75f, otcCohesionScale)));
            widths[i] = w;
            if (i > 0) {
                totalSpan += 0.5f * (widths[i - 1] + widths[i]);
            }
        }
        float curX = -0.5f * totalSpan;
        for (int i = 0; i < n; i++) {
            if (i > 0) {
                curX += 0.5f * (widths[i - 1] + widths[i]);
            }
            DivisionState d = rowDivs.get(i);
            d.fleetFormationOffset.set(curX, rowOffsetY);
            d.hasFleetFormationOffset = false;
        }
    }

    private static void placeFlankPursuitWaveDivisions(
            CombatEngineAPI engine,
            BattleGroupState group,
            List<DivisionState> flankDivs,
            java.util.Map<DivisionState, List<ShipAPI>> waveShipsByDiv,
            int flankSign,
            float otcStrictness,
            float otcCohesionScale,
            Set<ShipAPI> unplacedWaveShips,
            float now) {
        if (flankDivs == null || flankDivs.isEmpty()) return;
        float mapW = Math.max(8000f, engine.getMapWidth());
        float mapH = Math.max(8000f, engine.getMapHeight());
        float maxFlankAbsX = mapW * 0.52f;
        float maxAbsY = mapH * 0.42f;
        float initHx = (flankSign < 0) ? 1f : -1f;
        float initHy = 0f;
        float initFacingDeg = (flankSign < 0) ? 0f : 180f;

        float waveSumX = 0f;
        float waveSumY = 0f;
        float waveWeight = 0f;
        float frontmostEntryX = (flankSign < 0) ? -Float.MAX_VALUE : Float.MAX_VALUE;
        boolean anyFlankTravelDrive = false;

        for (DivisionState d : flankDivs) {
            List<ShipAPI> ships = waveShipsByDiv.get(d);
            if (ships == null) continue;
            for (ShipAPI s : ships) {
                if (s == null || !s.isAlive()) continue;
                float w = Math.max(1f, ShipCapabilityProfile.resolveShipFpStrength(s));
                waveSumX += s.getLocation().x * w;
                waveSumY += s.getLocation().y * w;
                waveWeight += w;
                if (flankSign < 0) {
                    if (s.getLocation().x > frontmostEntryX) frontmostEntryX = s.getLocation().x;
                } else {
                    if (s.getLocation().x < frontmostEntryX) frontmostEntryX = s.getLocation().x;
                }
                if (s.getTravelDrive() != null && s.getTravelDrive().isActive()) {
                    anyFlankTravelDrive = true;
                }
            }
        }
        if (waveWeight <= 0f) return;

        float waveAverageX = waveSumX / waveWeight;
        float waveCenterY = waveSumY / waveWeight;
        float entryBaseX = waveAverageX;
        float syncFlankBurnDur = 1.50f;

        int n = flankDivs.size();
        float[] latOffsetsY = new float[n];
        if (n > 1) {
            float[] spans = new float[n];
            float totalSpan = 0f;
            for (int i = 0; i < n; i++) {
                spans[i] = Math.max(540f, flankDivs.get(i).divisionInterval * otcCohesionScale);
                if (i > 0) totalSpan += 0.5f * (spans[i - 1] + spans[i]);
            }
            float curY = -0.5f * totalSpan;
            for (int i = 0; i < n; i++) {
                if (i > 0) curY += 0.5f * (spans[i - 1] + spans[i]);
                latOffsetsY[i] = curY;
            }
        }

        for (int idx = 0; idx < n; idx++) {
            DivisionState div = flankDivs.get(idx);
            List<ShipAPI> divWaveShips = waveShipsByDiv.get(div);
            if (divWaveShips == null || divWaveShips.isEmpty()) continue;

            float divAnchorX = entryBaseX;
            float divAnchorY = Math.max(-maxAbsY, Math.min(maxAbsY, waveCenterY + latOffsetsY[idx]));

            div.formationHeadingX = initHx;
            div.formationHeadingY = initHy;
            div.formationHeadingInitialized = true;

            float divStrictness = (div.commander != null) ? div.commander.stationKeepingStrictness : 1.0f;
            float effectiveSpacing = Math.max(175f, div.stationSpacing * Math.max(0.78f, Math.min(1.30f, div.stationKeepingMult * (1.85f - 0.85f * divStrictness))));
            PermanentDivisionManager.DivisionFormation fm = (div.activeFormation != null)
                    ? div.activeFormation
                    : (div.doctrinalFormation != null ? div.doctrinalFormation : PermanentDivisionManager.DivisionFormation.LINE_ABREAST);

            float placedSumX = 0f;
            float placedSumY = 0f;
            int placedCount = 0;

            for (int i = 0; i < divWaveShips.size(); i++) {
                ShipAPI s = divWaveShips.get(i);
                if (s == null || !s.isAlive()) continue;
                if (s == engine.getPlayerShip() && !engine.isUIAutopilotOn()) {
                    placedSumX += s.getLocation().x;
                    placedSumY += s.getLocation().y;
                    placedCount++;
                    continue;
                }
                Vector2f slotPos = DivisionFormationNavigator.computeFormationSlotPositionForAnchor(
                        fm, i, divWaveShips, s, divAnchorX, divAnchorY, initHx, initHy, effectiveSpacing);
                unplacedWaveShips.remove(s);
                Vector2f safePos = resolveSafeDeploymentPosition(
                        engine, s, slotPos.x, slotPos.y, maxFlankAbsX, unplacedWaveShips);

                s.getLocation().set(safePos.x, safePos.y);
                s.setFacing(initFacingDeg);
                s.setAngularVelocity(0f);

                if (anyFlankTravelDrive) {
                    float vLen = (float) Math.sqrt(
                            s.getVelocity().x * s.getVelocity().x
                                    + s.getVelocity().y * s.getVelocity().y);
                    float spd = Math.max(560f, vLen);
                    s.getVelocity().set(initHx * spd, initHy * spd);
                    try {
                        s.turnOnTravelDrive(syncFlankBurnDur);
                    } catch (Throwable ignored) {
                    }
                } else {
                    s.getVelocity().set(0f, 0f);
                }

                placedSumX += safePos.x;
                placedSumY += safePos.y;
                placedCount++;
            }

            if (placedCount > 0) {
                div.centroid.set(placedSumX / placedCount, placedSumY / placedCount);
            } else {
                div.centroid.set(divAnchorX, divAnchorY);
            }
            div.stationPoint.set(div.centroid.x + initHx * 1800f, div.centroid.y + initHy * 1800f);
            div.fleetFormationOffset.set(0f, 0f);
            div.hasFleetFormationOffset = false;
            div.initialDeploymentMarshalled = true;
        }
    }

    private static void placeDivisionWaveShipsInFormation(
            CombatEngineAPI engine,
            BattleGroupState group,
            DivisionState div,
            List<ShipAPI> divWaveShips,
            int totalDeployingDivs,
            float waveCenterX,
            float waveAverageY,
            float entryBaseY,
            float avgOffsetX,
            float avgOffsetY,
            float otcStrictness,
            float otcCohesionScale,
            float syncFleetBurnDur,
            float maxAbsX,
            float maxAbsY,
            float fwdDirY,
            boolean anyTravelDriveActive,
            Set<ShipAPI> unplacedWaveShips,
            float now) {
        if (div.flagship != null && divWaveShips.remove(div.flagship)) {
            divWaveShips.add(0, div.flagship);
        }

        DivisionCommanderAI.evaluateAndUpdateDivisionFormation(engine, div, group, now);

        float relFleetX = (totalDeployingDivs >= 2)
                ? (div.fleetFormationOffset.x - avgOffsetX) * otcCohesionScale
                : 0f;
        float relFleetY = (totalDeployingDivs >= 2)
                ? (div.fleetFormationOffset.y - avgOffsetY) * otcCohesionScale
                : 0f;

        float lineStationBiasY = 0f;
        if (div.lineStation == PermanentDivisionManager.LineStation.VAN) {
            lineStationBiasY = fwdDirY * 150f;
        } else if (div.lineStation == PermanentDivisionManager.LineStation.REAR
                || (div.archetype != null && div.archetype.isCarrierArchetype())) {
            lineStationBiasY = -fwdDirY * 220f;
        }

        float divAnchorX = Math.max(-maxAbsX, Math.min(maxAbsX, waveCenterX + relFleetX));
        float divAnchorY = anyTravelDriveActive
                ? (entryBaseY + relFleetY + lineStationBiasY)
                : Math.max(-maxAbsY, Math.min(maxAbsY, waveAverageY + relFleetY + lineStationBiasY));

        float initHx = 0f;
        float initHy = fwdDirY;
        boolean isHeavyOrCarrier = (div.archetype != null && div.archetype.isBattleshipArchetype())
                || (div.archetype != null && div.archetype.isCarrierArchetype());
        DivisionMissionType openMission = DivisionCommanderAI.resolveActiveMission(div, now);
        if (!anyTravelDriveActive
                && !isPursuitBattle(engine, group)
                && !isHeavyOrCarrier
                && openMission != DivisionMissionType.RESERVE
                && engine.getObjectives() != null
                && !engine.getObjectives().isEmpty()) {
            BattleObjectiveAPI nearestObj = null;
            float bestObjDist = Float.MAX_VALUE;
            for (BattleObjectiveAPI obj : engine.getObjectives()) {
                if (obj == null || obj.getOwner() == group.side) continue;
                float odx = obj.getLocation().x - divAnchorX;
                float ody = obj.getLocation().y - divAnchorY;
                float d = (float) Math.sqrt(odx * odx + ody * ody);
                if (d < bestObjDist) {
                    bestObjDist = d;
                    nearestObj = obj;
                }
            }
            if (nearestObj != null && bestObjDist > 250f) {
                float odx = nearestObj.getLocation().x - divAnchorX;
                float ody = nearestObj.getLocation().y - divAnchorY;
                float oLen = (float) Math.sqrt(odx * odx + ody * ody);
                if (oLen > 1f) {
                    initHx = odx / oLen;
                    initHy = ody / oLen;
                }
            }
        }

        div.formationHeadingX = initHx;
        div.formationHeadingY = initHy;
        div.formationHeadingInitialized = true;
        float initFacingDeg = (float) Math.toDegrees(Math.atan2(initHy, initHx));
        if (initFacingDeg < 0f) initFacingDeg += 360f;

        PermanentDivisionManager.DivisionFormation fm = div.activeFormation != null
                ? div.activeFormation
                : (div.doctrinalFormation != null ? div.doctrinalFormation : PermanentDivisionManager.DivisionFormation.LINE_ABREAST);

        float divStrictness = (div.commander != null) ? div.commander.stationKeepingStrictness : 1.0f;
        float combinedStrictness = 0.5f * (otcStrictness + divStrictness);
        float looseness = Math.max(0f, 1.05f - combinedStrictness) * 0.25f;
        float effectiveSpacing = Math.max(210f, div.stationSpacing * Math.max(0.78f, Math.min(1.30f, div.stationKeepingMult * (1.85f - 0.85f * divStrictness))));

        div.assignedSlotByShipId.clear();
        div.lastSlotAssignedFormation = fm;
        div.lastSlotAssignedCount = divWaveShips.size();

        for (int i = 0; i < divWaveShips.size(); i++) {
            ShipAPI s = divWaveShips.get(i);
            if (s == null) continue;
            if (s.getId() != null) {
                div.assignedSlotByShipId.put(s.getId(), i);
            }
            if (s == engine.getPlayerShip() && !engine.isUIAutopilotOn()) {
                continue;
            }
            Vector2f slot = DivisionFormationNavigator.computeFormationSlotPositionForAnchor(
                    fm, i, divWaveShips, s, divAnchorX, divAnchorY, initHx, initHy, effectiveSpacing);

            int hash = (s.getId() != null) ? s.getId().hashCode() : (i * 7919);
            float jx = (((hash & 0xFF) / 127.5f) - 1.0f) * 45f * looseness;
            float jy = ((((hash >> 8) & 0xFF) / 127.5f) - 1.0f) * 35f * looseness;

            float targetX = Math.max(-maxAbsX, Math.min(maxAbsX, slot.x + jx));
            float targetY = anyTravelDriveActive
                    ? (slot.y + jy)
                    : Math.max(-maxAbsY, Math.min(maxAbsY, slot.y + jy));

            unplacedWaveShips.remove(s);
            Vector2f safePos = resolveSafeDeploymentPosition(engine, s, targetX, targetY, maxAbsX, unplacedWaveShips);
            if (!Float.isNaN(safePos.x) && !Float.isNaN(safePos.y)) {
                float deltaX = safePos.x - s.getLocation().x;
                float deltaY = safePos.y - s.getLocation().y;
                s.getLocation().set(safePos.x, safePos.y);
                s.setFacing(initFacingDeg);
                if (anyTravelDriveActive && s.getTravelDrive() != null && s.getTravelDrive().isActive()) {
                    float origSpeed = (float) Math.sqrt(
                            s.getVelocity().x * s.getVelocity().x + s.getVelocity().y * s.getVelocity().y);
                    float spd = (origSpeed >= 250f && origSpeed <= 750f) ? origSpeed : 600f;
                    s.getVelocity().set(initHx * spd, initHy * spd);
                    s.turnOnTravelDrive(syncFleetBurnDur);
                }
                translateSpawnedChildModulesAndWings(s, deltaX, deltaY, initFacingDeg);
            }
        }

        float postBurnX = Math.max(-maxAbsX, Math.min(maxAbsX, divAnchorX + (anyTravelDriveActive ? initHx * 600f * syncFleetBurnDur : 0f)));
        float postBurnY = Math.max(-maxAbsY, Math.min(maxAbsY, divAnchorY + (anyTravelDriveActive ? initHy * 600f * syncFleetBurnDur : 0f)));
        div.stationPoint.set(postBurnX, postBurnY);
        div.centroid.set(divAnchorX, divAnchorY);
        div.initialDeploymentMarshalled = true;
    }

    private static void translateSpawnedChildModulesAndWings(
            ShipAPI s,
            float deltaX,
            float deltaY,
            float initFacingDeg) {
        try {
            if (s.getChildModulesCopy() != null) {
                for (ShipAPI mod : s.getChildModulesCopy()) {
                    if (mod != null && mod.getLocation() != null) {
                        mod.getLocation().set(mod.getLocation().x + deltaX, mod.getLocation().y + deltaY);
                        mod.setFacing(initFacingDeg);
                    }
                }
            }
            if (s.getAllWings() != null) {
                for (com.fs.starfarer.api.combat.FighterWingAPI w : s.getAllWings()) {
                    if (w == null || w.getWingMembers() == null) continue;
                    for (ShipAPI fmShip : w.getWingMembers()) {
                        if (fmShip != null && fmShip.getLocation() != null) {
                            fmShip.getLocation().set(
                                    fmShip.getLocation().x + deltaX,
                                    fmShip.getLocation().y + deltaY);
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static Vector2f resolveSafeDeploymentPosition(
            CombatEngineAPI engine,
            ShipAPI movingShip,
            float desiredX,
            float desiredY,
            float maxAbsX,
            Set<ShipAPI> unplacedGroupShips) {
        if (isDeploymentSlotClear(engine, movingShip, desiredX, desiredY, unplacedGroupShips)) {
            return new Vector2f(desiredX, desiredY);
        }
        float step = Math.max(95f, CombatPhysicsProfile.resolvePhysicalShieldOrHullRadius(movingShip) * 1.15f);
        for (int ring = 1; ring <= 6; ring++) {
            for (int k = 0; k < 8; k++) {
                double ang = (Math.PI * 0.25) * k;
                float cx = Math.max(-maxAbsX, Math.min(maxAbsX, desiredX + (float) Math.cos(ang) * step * ring));
                float cy = desiredY + (float) Math.sin(ang) * step * ring;
                if (isDeploymentSlotClear(engine, movingShip, cx, cy, unplacedGroupShips)) {
                    return new Vector2f(cx, cy);
                }
            }
        }
        return new Vector2f(desiredX, desiredY);
    }

    /**
     * Scope Item 4: Deploys/marshals divisions directly into their Fleet-Wide Formation and intra-division
     * formation slots at battle start (when safe in the deployment zone before close combat begins).
     */
    public static boolean applyInitialFleetFormationDeployment(
            CombatEngineAPI engine,
            BattleGroupState battleGroup,
            BattleGroupState enemyGroup,
            float now) {
        if (engine == null || battleGroup == null) return false;
        if (isPursuitBattle(engine, battleGroup)) {
            battleGroup.activeFleetWideFormation = PermanentDivisionManager.FleetWideFormation.NONE;
            for (DivisionState d : battleGroup.divisions) {
                if (d != null) {
                    d.hasFleetFormationOffset = false;
                    d.fleetFormationOffset.set(0f, 0f);
                    d.initialDeploymentMarshalled = true;
                }
            }
            battleGroup.initialDeploymentDone = true;
            return false;
        }
        if (!battleGroup.deployInFleetFormation
                || battleGroup.fleetWideFormation == PermanentDivisionManager.FleetWideFormation.NONE) return false;
        if (now > 3.5f && battleGroup.initialDeploymentDone) return false;
        if (battleGroup.divisions.isEmpty()) return false;

        updateFleetWideFormationGeometry(engine, battleGroup, enemyGroup);

        float mapW = Math.max(8000f, engine.getMapWidth());
        float mapH = Math.max(8000f, engine.getMapHeight());
        float maxAbsX = mapW * 0.42f;
        float maxAbsY = mapH * 0.42f;
        float fwdDirY = (battleGroup.side == 0) ? 1f : -1f;

        Set<ShipAPI> unplacedGroupShips = new HashSet<>();
        if (now <= 1.6f) {
            for (DivisionState d : battleGroup.divisions) {
                if (d == null || !d.isCombatEffective() || d.initialDeploymentMarshalled) continue;
                for (ShipAPI s : d.getAliveMembers()) {
                    if (s != null && !(s == engine.getPlayerShip() && !engine.isUIAutopilotOn())) {
                        unplacedGroupShips.add(s);
                    }
                }
            }
        }

        float maxFwdOffset = 0f;
        for (DivisionState d : battleGroup.divisions) {
            if (d == null || !d.isCombatEffective()) continue;
            float fwdOff = d.fleetFormationOffset.y * fwdDirY;
            if (fwdOff > maxFwdOffset) {
                maxFwdOffset = fwdOff;
            }
        }

        for (DivisionState div : battleGroup.divisions) {
            if (div == null || !div.isCombatEffective() || div.initialDeploymentMarshalled) continue;
            float nearestEnemy = (enemyGroup != null) ? distanceToNearestEnemyDivision(engine, div, enemyGroup) : 99999f;
            if (nearestEnemy < 2000f) {
                div.initialDeploymentMarshalled = true;
                continue;
            }
            float targetCenterX = battleGroup.fleetCentroid.x + div.fleetFormationOffset.x;
            float targetCenterY = battleGroup.fleetCentroid.y + div.fleetFormationOffset.y - maxFwdOffset * fwdDirY;
            targetCenterX = Math.max(-maxAbsX, Math.min(maxAbsX, targetCenterX));
            targetCenterY = Math.max(-maxAbsY, Math.min(maxAbsY, targetCenterY));

            div.stationPoint.set(targetCenterX, targetCenterY);
            // Item A: Orient initial deployment heading toward the division's opening objective (e.g. Comm Relay Beta NW
            // or Sensor Jammer Delta NE) when the division is a scouting/fast/non-heavy unit, so Line Abreast and
            // Echelon Right deploy perpendicular/echeloned to their actual opening march vector instead of facing 90 deg North!
            float initHx = 0f;
            float initHy = fwdDirY;
            boolean isHeavyOrCarrier = (div.archetype != null && div.archetype.isBattleshipArchetype())
                    || (div.archetype != null && div.archetype.isCarrierArchetype());
            DivisionMissionType openMission = DivisionCommanderAI.resolveActiveMission(div, now);
            if (!isHeavyOrCarrier
                    && openMission != DivisionMissionType.RESERVE
                    && engine.getObjectives() != null
                    && !engine.getObjectives().isEmpty()) {
                BattleObjectiveAPI nearestObj = null;
                float bestObjDist = Float.MAX_VALUE;
                for (BattleObjectiveAPI obj : engine.getObjectives()) {
                    if (obj == null || obj.getOwner() == battleGroup.side) continue;
                    float odx = obj.getLocation().x - targetCenterX;
                    float ody = obj.getLocation().y - targetCenterY;
                    float d = (float) Math.sqrt(odx * odx + ody * ody);
                    if (d < bestObjDist) {
                        bestObjDist = d;
                        nearestObj = obj;
                    }
                }
                if (nearestObj != null && bestObjDist > 250f) {
                    float odx = nearestObj.getLocation().x - targetCenterX;
                    float ody = nearestObj.getLocation().y - targetCenterY;
                    float oLen = (float) Math.sqrt(odx * odx + ody * ody);
                    if (oLen > 1f) {
                        initHx = odx / oLen;
                        initHy = ody / oLen;
                    }
                }
            }
            div.formationHeadingX = initHx;
            div.formationHeadingY = initHy;
            div.formationHeadingInitialized = true;
            float initFacingDeg = (float) Math.toDegrees(Math.atan2(initHy, initHx));
            if (initFacingDeg < 0f) initFacingDeg += 360f;

            if (now <= 1.6f) {
                List<ShipAPI> alive = div.getAliveMembers();
                PermanentDivisionManager.DivisionFormation fm = div.activeFormation != null
                        ? div.activeFormation
                        : (div.doctrinalFormation != null ? div.doctrinalFormation : PermanentDivisionManager.DivisionFormation.LINE_ABREAST);
                float spacing = Math.max(220f, div.stationSpacing);
                for (int i = 0; i < alive.size(); i++) {
                    ShipAPI s = alive.get(i);
                    if (s == null || s == engine.getPlayerShip() && !engine.isUIAutopilotOn()) continue;
                    Vector2f slot = DivisionFormationNavigator.computeFormationSlotPositionForAnchor(
                            fm, i, alive, s, targetCenterX, targetCenterY, initHx, initHy, spacing);
                    float sx = Math.max(-maxAbsX, Math.min(maxAbsX, slot.x));
                    float sy = Math.max(-maxAbsY, Math.min(maxAbsY, slot.y));
                    unplacedGroupShips.remove(s);
                    if (isDeploymentSlotClear(engine, s, sx, sy, unplacedGroupShips)) {
                        s.getLocation().set(sx, sy);
                        s.setFacing(initFacingDeg);
                    }
                }
                div.centroid.set(targetCenterX, targetCenterY);
            }
            div.initialDeploymentMarshalled = true;
        }
        battleGroup.initialDeploymentDone = true;
        return true;
    }

    private static boolean isDeploymentSlotClear(
            CombatEngineAPI engine,
            ShipAPI movingShip,
            float x,
            float y,
            Set<ShipAPI> unplacedGroupShips) {
        if (engine == null || engine.getShips() == null) return true;
        float myRad = Math.max(40f, CombatPhysicsProfile.resolvePhysicalShieldOrHullRadius(movingShip));
        for (ShipAPI other : engine.getShips()) {
            if (other == null || other == movingShip || !other.isAlive() || other.isFighter()) continue;
            if (unplacedGroupShips != null && unplacedGroupShips.contains(other)) continue;
            float minSep = (myRad + Math.max(40f, CombatPhysicsProfile.resolvePhysicalShieldOrHullRadius(other))) * 0.92f;
            float dx = other.getLocation().x - x;
            float dy = other.getLocation().y - y;
            if ((dx * dx + dy * dy) < minSep * minSep) {
                return false;
            }
        }
        return true;
    }

    /**
     * Computes each enemy division's war-fighting threat weight (discounting civilian/freighter/converted-freighter/light
     * auxiliary hulls), locates the Enemy Center of Gravity, and evaluates per-target OTC Overkill thresholds so the
     * fleet does not send 4 divisions to chase stray armed freighters on a flank while the Enemy Center of Gravity
     * engages our battleline.
     */
    public static void updateEnemyOverkillAndCenterOfGravity(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup) {
        if (myGroup == null || enemyGroup == null) return;
        myGroup.hasEnemyCenterOfGravity = false;
        List<DivisionState> enemyDivs = getEffectiveEnemyDivisions(engine, enemyGroup);
        if (enemyDivs.isEmpty()) return;

        float cogSumX = 0f;
        float cogSumY = 0f;
        float cogWeightSum = 0f;
        int visibleAbleEnemyCount = 0;

        boolean isPursuitInterception = (myGroup.missionContext == MissionContextType.INTERCEPTION);
        for (DivisionState eDiv : enemyDivs) {
            if (eDiv == null) continue;
            eDiv.committedFriendlyFpAgainst = 0f;
            eDiv.isOverkilled = false;
            if (!eDiv.isCombatEffective() || !isDivisionVisibleToSide(engine, myGroup.side, eDiv)) {
                eDiv.combatThreatWeight = 1.0f;
                eDiv.overkillCapFp = 999f;
                continue;
            }
            eDiv.combatThreatWeight = computeDivisionCombatThreatWeight(engine, myGroup.side, eDiv);
            if (isPursuitInterception || (!eDiv.isUnableDivision && eDiv.retreatingFraction < 0.50f)) {
                visibleAbleEnemyCount++;
                Vector2f visPos = getVisibleCentroidForSide(engine, myGroup.side, eDiv);
                float visFp = getVisibleFpForSide(engine, myGroup.side, eDiv);
                float lineMult = (eDiv.archetype != null && eDiv.archetype.isHeavyLineArchetype()
                        && !eDiv.archetype.isPhaseArchetype()) ? 1.35f : 1.0f;
                float w = Math.max(1f, Math.min(visFp, 95f) * eDiv.combatThreatWeight * lineMult);
                cogSumX += visPos.x * w;
                cogSumY += visPos.y * w;
                cogWeightSum += w;
            }
        }

        if (cogWeightSum > 0f) {
            myGroup.enemyCenterOfGravity.set(cogSumX / cogWeightSum, cogSumY / cogWeightSum);
            myGroup.hasEnemyCenterOfGravity = true;
        }

        // Compute per-enemy-division Overkill FP cap and committed friendly FP
        for (DivisionState eDiv : enemyDivs) {
            if (eDiv == null || !eDiv.isCombatEffective() || !isDivisionVisibleToSide(engine, myGroup.side, eDiv)) {
                continue;
            }
            if (BattlefieldFirepowerEvaluator.isStationBastionDivision(eDiv)) {
                eDiv.overkillCapFp = 999f;
                continue;
            }
            Vector2f visPos = getVisibleCentroidForSide(engine, myGroup.side, eDiv);
            float visFp = getVisibleFpForSide(engine, myGroup.side, eDiv);
            float effectiveThreatFp = Math.max(5f, visFp * eDiv.combatThreatWeight);
            float rScaleOverkill = CombatPhysicsProfile.getWeaponRangeScale(engine);
            float distToCog = myGroup.hasEnemyCenterOfGravity ? DivisionUiWidgets.distance(visPos, myGroup.enemyCenterOfGravity) : 0f;
            boolean isPeripheralFlankPack = (distToCog > 2000f * rScaleOverkill && effectiveThreatFp < 26f)
                    || eDiv.combatThreatWeight <= 0.58f
                    || eDiv.archetype == DivisionArchetype.SERVICE_GROUP;
            if (visibleAbleEnemyCount <= 1) {
                eDiv.overkillCapFp = 999f;
            } else if (isPeripheralFlankPack) {
                // Stray flank pack or armed freighters: 1 light/medium division (~15-22 FP) is already 100% sufficient!
                eDiv.overkillCapFp = Math.max(14f, effectiveThreatFp * 1.35f);
            } else {
                float mult = (eDiv == myGroup.primaryThreatEnemyDivision) ? 2.15f : 1.55f;
                eDiv.overkillCapFp = Math.max(22f, effectiveThreatFp * mult);
            }
        }

        for (DivisionState myDiv : myGroup.divisions) {
            if (myDiv == null || !myDiv.isAbleCombatEffective()) continue;
            DivisionState assigned = (myDiv.otcOrder != null && myDiv.otcOrder.targetEnemy != null
                    && myDiv.otcOrder.targetEnemy.isCombatEffective())
                    ? myDiv.otcOrder.targetEnemy
                    : myDiv.targetEnemyDivision;
            if (assigned != null && assigned.isCombatEffective()) {
                assigned.committedFriendlyFpAgainst += myDiv.totalFpStrength;
            }
        }

        if (visibleAbleEnemyCount >= 2) {
            boolean anyUnderAllocatedAbleEnemy = false;
            for (DivisionState eDiv : enemyDivs) {
                if (eDiv == null || !eDiv.isAbleCombatEffective() || !isDivisionVisibleToSide(engine, myGroup.side, eDiv)) {
                    continue;
                }
                if (eDiv.committedFriendlyFpAgainst < eDiv.overkillCapFp * 0.92f) {
                    anyUnderAllocatedAbleEnemy = true;
                    break;
                }
            }
            if (anyUnderAllocatedAbleEnemy) {
                for (DivisionState eDiv : enemyDivs) {
                    if (eDiv == null || !eDiv.isCombatEffective()) continue;
                    eDiv.isOverkilled = eDiv.committedFriendlyFpAgainst >= eDiv.overkillCapFp;
                }
            }
        }
    }

    public static boolean areAllVisibleEnemiesServiceOrUnable(
            CombatEngineAPI engine,
            int observerSide,
            BattleGroupState enemyGroup) {
        if (enemyGroup == null || enemyGroup.divisions == null || enemyGroup.divisions.isEmpty()) return false;
        int visibleCount = 0;
        for (DivisionState eDiv : enemyGroup.divisions) {
            if (eDiv == null || !eDiv.isCombatEffective()) continue;
            if (!isDivisionVisibleToSide(engine, observerSide, eDiv)) continue;
            visibleCount++;
            if (eDiv.archetype != DivisionArchetype.SERVICE_GROUP
                    && !eDiv.isUnableDivision
                    && eDiv.retreatingFraction < 0.55f) {
                return false;
            }
        }
        return visibleCount > 0;
    }

    public static float computeDivisionCombatThreatWeight(
            CombatEngineAPI engine,
            int observerSide,
            DivisionState div) {
        if (div == null) return 1.0f;
        if (div.archetype == DivisionArchetype.SERVICE_GROUP) return 0.35f;
        float weightedSum = 0f;
        float fpSum = 0f;
        for (ShipAPI s : div.getAliveMembers()) {
            if (s == null) continue;
            if (engine != null && observerSide != div.side && !isShipVisibleToSide(engine, observerSide, s)) {
                continue;
            }
            float fp = Math.max(1f, ShipCapabilityProfile.resolveShipFpStrength(s));
            float shipThreat = classifyShipCombatThreatWeight(s);
            weightedSum += fp * shipThreat;
            fpSum += fp;
        }
        if (fpSum <= 0f) return 1.0f;
        return Math.max(0.25f, Math.min(1.0f, weightedSum / fpSum));
    }

    private static float classifyShipCombatThreatWeight(ShipAPI s) {
        if (s == null) return 1.0f;
        boolean civ = (s.getVariant() != null && s.getVariant().isCivilian())
                || (s.getHullSpec() != null && s.getHullSpec().isCivilianNonCarrier());
        String hullId = "";
        if (s.getHullSpec() != null && s.getHullSpec().getHullId() != null) {
            hullId = s.getHullSpec().getHullId().toLowerCase();
        } else if (s.getName() != null) {
            hullId = s.getName().toLowerCase();
        }
        boolean isConvertedOrArmedFreighter = hullId.contains("wayfarer")
                || hullId.contains("mule")
                || hullId.contains("colossus")
                || hullId.contains("buffalo")
                || hullId.contains("hound")
                || hullId.contains("cerberus")
                || hullId.contains("shepherd")
                || hullId.contains("kite")
                || hullId.contains("tarsus")
                || hullId.contains("gemini")
                || hullId.contains("valkyrie")
                || hullId.contains("phaeton")
                || hullId.contains("dram")
                || hullId.contains("starliner")
                || hullId.contains("nebula")
                || hullId.contains("mudskipper")
                || hullId.contains("hermes")
                || hullId.contains("mercury")
                || hullId.contains("salvage")
                || hullId.contains("crig");
        if (civ) return 0.28f;
        if (isConvertedOrArmedFreighter) return 0.42f;
        if (s.isCapital() || s.isCruiser()) return 1.0f;
        if (s.isDestroyer()) return 0.92f;
        return 0.78f;
    }

    public static DivisionState pickPrimaryEnemyTargetDivision(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup) {
        DivisionState best = null;
        float bestScore = -Float.MAX_VALUE;
        DivisionState anchorDiv = (myGroup.mainEffortDivision != null && myGroup.mainEffortDivision.isCombatEffective())
                ? myGroup.mainEffortDivision
                : (!myGroup.divisions.isEmpty() ? myGroup.divisions.get(0) : null);

        List<DivisionState> enemyDivs = getEffectiveEnemyDivisions(engine, enemyGroup);
        boolean anyAbleVisibleEnemy = false;
        boolean anyAbleVisibleMobileCombatEnemy = false;
        boolean anyOrganizedCombatEnemy = false;
        boolean anyAbleVisibleSubstantialEnemy = false;
        int ableVisibleEnemyCount = 0;
        for (DivisionState eDiv : enemyDivs) {
            if (eDiv.isAbleCombatEffective() && isDivisionVisibleToSide(engine, myGroup.side, eDiv)) {
                anyAbleVisibleEnemy = true;
                ableVisibleEnemyCount++;
                if (getVisibleFpForSide(engine, myGroup.side, eDiv) >= 20f) {
                    anyAbleVisibleSubstantialEnemy = true;
                }
                if (!BattlefieldFirepowerEvaluator.isStationBastionDivision(eDiv)
                        && eDiv.archetype != DivisionArchetype.SERVICE_GROUP
                        && eDiv.combatThreatWeight > 0.55f) {
                    anyAbleVisibleMobileCombatEnemy = true;
                    if (eDiv.id == null || !eDiv.id.startsWith("unassigned_")) {
                        anyOrganizedCombatEnemy = true;
                    }
                }
            }
        }

        boolean isPursuitInterception = (myGroup.missionContext == MissionContextType.INTERCEPTION);
        boolean isRearguardEscape = (myGroup.missionContext == MissionContextType.REARGUARD_ACTION);
        float mapHalfH = (engine != null && engine.getMapHeight() > 2000f) ? (engine.getMapHeight() * 0.5f) : 9000f;

        for (DivisionState eDiv : enemyDivs) {
            if (!eDiv.isCombatEffective()) continue;
            if (!isDivisionVisibleToSide(engine, myGroup.side, eDiv)) continue;
            boolean isStationBastion = BattlefieldFirepowerEvaluator.isStationBastionDivision(eDiv);
            Vector2f visCentroid = getVisibleCentroidForSide(engine, myGroup.side, eDiv);
            float rawVisFp = getVisibleFpForSide(engine, myGroup.side, eDiv);
            float threatWeight = isPursuitInterception ? Math.max(0.65f, eDiv.combatThreatWeight) : Math.max(0.28f, eDiv.combatThreatWeight);
            float visFp = (isStationBastion ? Math.min(rawVisFp, 75f) : rawVisFp) * threatWeight;
            float dist = (anchorDiv != null)
                    ? DivisionUiWidgets.distance(anchorDiv.centroid, visCentroid)
                    : DivisionUiWidgets.distance(myGroup.fleetCentroid, visCentroid);
            float auxPenalty = (!isPursuitInterception && (eDiv.archetype == DivisionArchetype.SERVICE_GROUP || threatWeight <= 0.52f)) ? -520f : 0f;
            // Item F: Heavily deprioritize retreating ("unable") enemy divisions in normal battles while able enemies remain;
            // in INTERCEPTION (pursuit battles), escaping enemies are the primary targets!
            float unablePenalty = (!isPursuitInterception && anyAbleVisibleEnemy && (eDiv.isUnableDivision || eDiv.retreatingFraction >= 0.5f)) ? -1400f : 0f;
            // In INTERCEPTION, prioritize enemy divisions that are closer to the northern escape edge (+Y) so fast units cut them off;
            // in REARGUARD_ACTION, prioritize pursuing enemy divisions that are close to our fleet or blocking our northern escape corridor!
            float pursuitContextBonus = 0f;
            if (isPursuitInterception) {
                float escapeProgress = Math.max(0f, Math.min(1f, (visCentroid.y + mapHalfH * 0.5f) / Math.max(1f, mapHalfH * 1.2f)));
                pursuitContextBonus = escapeProgress * 340f;
            } else if (isRearguardEscape) {
                if (visCentroid.y >= myGroup.fleetCentroid.y - 500f) {
                    pursuitContextBonus += 380f;
                }
            }
            // Item D: Bonus for enemy divisions pinched against a map edge or corner (restricted maneuver options)
            float edgePinchBonus = BattlefieldFirepowerEvaluator.computeEdgeProximityPinch(engine, visCentroid, eDiv.freeTimeRadius)
                    * 220f * threatWeight;

            // Enemy Center of Gravity Alignment: under Linear/Surface-Gunfire doctrine, Main Effort fixes the Enemy
            // Center of Gravity; under Torpedo Strikes doctrine, flotillas hunt isolated or high-flux detachments in detail.
            float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
            float cogBonus = 0f;
            if (myGroup.hasEnemyCenterOfGravity
                    && ableVisibleEnemyCount >= 2
                    && myGroup.decisiveArm != PermanentDivisionManager.DecisiveArm.TORPEDO_STRIKES) {
                float distToCogNorm = DivisionUiWidgets.distance(visCentroid, myGroup.enemyCenterOfGravity) / rScale;
                cogBonus = Math.max(-460f, 260f - distToCogNorm * 0.18f);
            }

            // OTC Overkill Veto for Primary Threat:
            // If non-Main-Effort friendly surface divisions already commit >= eDiv.overkillCapFp against this division
            // while another visible able enemy division is NOT overkilled, Main Effort must NOT pile on!
            // Exclude:
            //  - Carrier divisions (air support on the primary threat must never push surface Main Effort off target).
            //  - Friendly divisions executing an OTC combined-arms support order (FLANK "Doubling", Kill-Box MARSHAL/
            //    EXECUTE_STRIKE, or FEIGN_RETREAT_TRAP) onto the incumbent primary threat — otherwise OTC ordering two
            //    frigate divisions to "Double" Main Effort's target immediately trips overkillCapFp on the next tick
            //    and bounces Main Effort off its own target in a 1.5s feedback loop!
            boolean isUnassignedContact = eDiv.id != null && eDiv.id.startsWith("unassigned_");
            boolean isCurrentPrimaryForOverkill = myGroup.primaryThreatEnemyDivision != null
                    && (eDiv == myGroup.primaryThreatEnemyDivision
                    || (eDiv.id != null && eDiv.id.equals(myGroup.primaryThreatEnemyDivision.id)));
            float nonMainCommittedFp = 0f;
            for (DivisionState myDiv : myGroup.divisions) {
                if (myDiv == null || !myDiv.isAbleCombatEffective() || myDiv == anchorDiv) continue;
                if (myDiv.archetype != null && myDiv.archetype.isCarrierArchetype()) continue;
                if (isCurrentPrimaryForOverkill && myDiv.otcOrder != null && myDiv.otcOrder.targetEnemy != null) {
                    DivisionModel.OtcOrderType ot = myDiv.otcOrder.type;
                    boolean otcSupportOnPrimary = (ot == DivisionModel.OtcOrderType.FLANK
                            || ot == DivisionModel.OtcOrderType.MARSHAL
                            || ot == DivisionModel.OtcOrderType.EXECUTE_STRIKE
                            || ot == DivisionModel.OtcOrderType.FEIGN_RETREAT_TRAP)
                            && (myDiv.otcOrder.targetEnemy == eDiv
                            || (eDiv.id != null && eDiv.id.equals(myDiv.otcOrder.targetEnemy.id)));
                    if (otcSupportOnPrimary) continue;
                }
                DivisionState tgt = (myDiv.otcOrder != null && myDiv.otcOrder.targetEnemy != null)
                        ? myDiv.otcOrder.targetEnemy
                        : myDiv.targetEnemyDivision;
                if (tgt == eDiv) {
                    nonMainCommittedFp += myDiv.totalFpStrength;
                }
            }
            boolean otherUnderCapExists = false;
            if (ableVisibleEnemyCount >= 2 && nonMainCommittedFp >= eDiv.overkillCapFp) {
                for (DivisionState otherE : enemyDivs) {
                    if (otherE == null || otherE == eDiv || !otherE.isAbleCombatEffective()) continue;
                    if (!isDivisionVisibleToSide(engine, myGroup.side, otherE)) continue;
                    if (!otherE.isOverkilled) {
                        otherUnderCapExists = true;
                        break;
                    }
                }
            }
            float overkillPrimaryPenalty = (otherUnderCapExists && nonMainCommittedFp >= eDiv.overkillCapFp)
                    ? -1600f
                    : 0f;

            // Item D (Independent Ship Disposition Alignment):
            // When our fleet has a substantial independent ship component (organizationRatio < 0.75),
            // strongly favor the enemy division/cluster that our friendly independent ships are already engaging or
            // closing upon so our organized divisions concentrate fire with our independents instead of fighting a separate war!
            float indepAlignmentBonus = 0f;
            if (myGroup.friendlyIndependentFp >= 12f && myGroup.organizationRatio < 0.78f) {
                float dIndep = DivisionUiWidgets.distance(myGroup.independentProjectedCentroid, visCentroid);
                float indepWeight = Math.min(1.0f, (0.85f - myGroup.organizationRatio) * 1.25f);
                if (dIndep <= 1850f) {
                    indepAlignmentBonus = (1850f - dIndep) * 0.34f * indepWeight;
                } else {
                    indepAlignmentBonus = -(dIndep - 1850f) * 0.22f * indepWeight;
                }
            }

            // Frontline proximity & active-fire bonus: measure from Main Effort and heavy battleline divisions
            // (Battleship/Cruiser/Strike Cruiser) rather than from a lone scouting frigate 3,500u away on a flank!
            float minDivDist = dist;
            for (DivisionState myDiv : myGroup.divisions) {
                if (!myDiv.isAbleCombatEffective()) continue;
                boolean isHeavyBattleline = (myDiv == anchorDiv)
                        || (myDiv.archetype != null && myDiv.archetype.isHeavyLineArchetype());
                if (!isHeavyBattleline && anchorDiv != null) continue;
                float dd = DivisionUiWidgets.distance(myDiv.centroid, visCentroid);
                if (dd < minDivDist) minDivDist = dd;
            }
            // Deprioritize unorganized "Independent Contact" spatial clusters for Main Effort while cohesive enemy
            // combat divisions remain active, unless the cluster holds capital-grade mass or is right in our heavy line's face!
            float unassignedStragglerPenalty = 0f;
            if (!isPursuitInterception && anyOrganizedCombatEnemy && isUnassignedContact) {
                if (eDiv.members.size() <= 1 && rawVisFp <= 14f) {
                    unassignedStragglerPenalty = -580f;
                } else if (rawVisFp < 48f) {
                    float distFade = Math.max(0.32f, Math.min(1.0f, (minDivDist - 620f * rScale) / (680f * rScale)));
                    unassignedStragglerPenalty = -380f * distFade;
                }
            }
            float frontlineDistCap = 1450f * rScale;
            float frontlineContactBonus = (minDivDist <= frontlineDistCap ? ((frontlineDistCap - minDivDist) / rScale) * 0.32f : 0f)
                    + (eDiv.inRangeFirepowerScore > 25f ? 180f * threatWeight : 0f);
            // While able mobile enemy combat divisions are actively screening in front of an orbital station (> 1550u * rScale away),
            // defeat the mobile garrison first; once within 1550u * rScale of the station or the garrison is cleared, focus the station!
            float stationBehindScreenPenalty = (isStationBastion && anyAbleVisibleMobileCombatEnemy && minDivDist > 1550f * rScale)
                    ? -420f
                    : 0f;
            // Similarly, when a rear-echelon enemy Carrier division sits >= 750u behind an able enemy warship line
            // (and we are not executing an explicit CARRIER_STRIKE template), our surface Main Effort fixes/breaks the
            // intervening warship screen first while friendly strike craft still target backline hulls via VoidstrikeBias.
            float carrierBehindScreenPenalty = isRearCarrierScreenedByWarships(
                    engine, myGroup, anchorDiv, eDiv, enemyDivs, minDivDist, ableVisibleEnemyCount)
                    ? -420f
                    : 0f;
            // Item F Defensive Counter: if an enemy division is suspected of feigning retreat, discount its lure priority
            float feignPenalty = (eDiv.enemyFeignedRetreatSuspicion >= 0.60f) ? -320f : 0f;
            // Incumbent primary-threat hysteresis: prevent Main Effort from ping-ponging across nearby contacts every 1.5s
            // on minor centroid/distance shifts while the current primary target remains able, un-overkilled, and non-feigning.
            boolean isCurrentPrimary = myGroup.primaryThreatEnemyDivision != null
                    && (eDiv == myGroup.primaryThreatEnemyDivision
                    || (eDiv.id != null && eDiv.id.equals(myGroup.primaryThreatEnemyDivision.id)));
            boolean inGeneralChasePhase = myGroup.currentPhase == BattlePhase.GENERAL_CHASE;
            boolean eIsHeavyLine = eDiv.archetype != null && eDiv.archetype.isHeavyLineArchetype();
            float steadyPrimaryStickiness = isUnassignedContact ? 195f : (eIsHeavyLine ? 480f : 380f);
            float incumbentBonus = (isCurrentPrimary
                    && overkillPrimaryPenalty == 0f
                    && (unablePenalty == 0f || (inGeneralChasePhase && !anyAbleVisibleEnemy))
                    && feignPenalty == 0f)
                    ? (inGeneralChasePhase ? (isUnassignedContact ? 340f : 520f) : steadyPrimaryStickiness)
                    : 0f;

            float lightSpeedThreshold = CombatPhysicsProfile.scaleVanillaSpeedThreshold(engine, 130f);
            boolean isLightSkirmisherArch = eDiv.archetype != null && eDiv.archetype.isLightSkirmisherArchetype();
            boolean isLightUnfluxedScreen = anyAbleVisibleSubstantialEnemy
                    && !isPursuitInterception
                    && rawVisFp <= (isLightSkirmisherArch ? 32f : 20f)
                    && eDiv.avgFluxLevel < 0.68f
                    && (isLightSkirmisherArch || eDiv.avgMaxSpeed >= lightSpeedThreshold);
            float lightScreenPrimaryPenalty = isLightUnfluxedScreen ? -540f : 0f;

            float decisiveArmBonus = 0f;
            if (myGroup.decisiveArm == PermanentDivisionManager.DecisiveArm.TORPEDO_STRIKES) {
                float nearestEnemyPeerDist = Float.MAX_VALUE;
                if (ableVisibleEnemyCount >= 2) {
                    for (DivisionState peerE : enemyDivs) {
                        if (peerE == null || peerE == eDiv || !peerE.isAbleCombatEffective()) continue;
                        if (!isDivisionVisibleToSide(engine, myGroup.side, peerE)) continue;
                        float pd = DivisionUiWidgets.distance(visCentroid, getVisibleCentroidForSide(engine, myGroup.side, peerE));
                        if (pd < nearestEnemyPeerDist) nearestEnemyPeerDist = pd;
                    }
                }
                boolean isolatedDetachment = (ableVisibleEnemyCount >= 2 && nearestEnemyPeerDist >= 1350f * rScale)
                        || (myGroup.hasEnemyCenterOfGravity
                        && ableVisibleEnemyCount >= 3
                        && DivisionUiWidgets.distance(visCentroid, myGroup.enemyCenterOfGravity) >= 1350f * rScale);
                float torpPreyScale = (!isLightUnfluxedScreen || eDiv.avgFluxLevel >= 0.45f) ? 1.0f : 0.25f;
                if (isolatedDetachment || eDiv.stationKeepingRatio > 1.35f || eDiv.isWeakPoint) {
                    decisiveArmBonus += 340f * threatWeight * torpPreyScale;
                } else if (ableVisibleEnemyCount >= 2 && eDiv.avgFluxLevel < 0.25f) {
                    decisiveArmBonus -= 140f;
                }
                decisiveArmBonus += eDiv.avgFluxLevel * 440f;
            } else if (myGroup.decisiveArm == PermanentDivisionManager.DecisiveArm.CARRIER_STRIKE) {
                int hullMask = DivisionCommanderAI.inspectVisibleEnemyDivisionHullMask(engine, myGroup.side, eDiv);
                if ((hullMask & 4) != 0) {
                    decisiveArmBonus += 260f;
                } else if ((hullMask & 1) != 0) {
                    decisiveArmBonus += 210f;
                }
            }

            boolean isPlayerPriorityTarget = myGroup.playerPriorityEnemyDivision != null
                    && (eDiv == myGroup.playerPriorityEnemyDivision
                    || (eDiv.id != null && eDiv.id.equals(myGroup.playerPriorityEnemyDivision.id)));
            if (isPlayerPriorityTarget) {
                overkillPrimaryPenalty = 0f;
            }
            float playerOrderAdjust = 0f;
            if (isPlayerPriorityTarget) {
                playerOrderAdjust = 1450f;
            } else if (DivisionCommanderAI.isEnemyDivisionAllIgnoredOrAvoided(engine, myGroup, eDiv)
                    && minDivDist > 900f * rScale) {
                playerOrderAdjust = -6500f;
            }

            float rawAvgConv = computeAverageFleetConvergenceScore(engine, myGroup, eDiv);
            float normMinDivDist = minDivDist / rScale;
            float sharedModifiers = decisiveArmBonus + lightScreenPrimaryPenalty + auxPenalty + unablePenalty
                    + edgePinchBonus + cogBonus + overkillPrimaryPenalty + unassignedStragglerPenalty + pursuitContextBonus
                    + indepAlignmentBonus + frontlineContactBonus + stationBehindScreenPenalty + carrierBehindScreenPenalty
                    + feignPenalty + incumbentBonus + playerOrderAdjust - normMinDivDist * (isRearguardEscape ? 0.82f : 0.52f);

            float score;
            if (myGroup.useConvergence) {
                // Convergence OTC decision-making (AI / Threat / Abyssal or Alpha Core flagship):
                // Synthesizes Capital/Cruiser mass value with Time, Space, and Firepower vulnerability
                float collapseBonus = (visFp >= 20f)
                        ? (eDiv.avgFluxLevel * 360f + (1.0f - eDiv.avgHullLevel) * 320f)
                        : 0f;
                score = visFp * 9.5f + rawAvgConv * 0.55f + collapseBonus + sharedModifiers;
            } else {
                // Human OTC decision-making: weights Firepower value, Space Strongpoint/Weak Point seams, Time pinning, and Map-Edge pinching.
                // Multi-division target synthesis scales smoothly with organizationRatio while scaling seam bonuses by target mass
                // so unfluxed 10-14 FP frigate screens never usurp enemy Cruiser/Battleship lines as Primary Threat.
                float avgConv = rawAvgConv * computeOrganizationC2Scale(myGroup);
                boolean isIndepCluster = eDiv.divisionNumber >= 90;
                float seamMassScale = Math.max(0.20f, Math.min(1.0f, rawVisFp / 26f));
                float isolationBonus = (!isIndepCluster && eDiv.stationKeepingRatio > 1.45f)
                        ? 180f * threatWeight * seamMassScale
                        : 0f;
                float spaceSeamBonus = (eDiv.isWeakPoint ? 110f : (eDiv.isStrongpoint ? -45f : 0f)) * seamMassScale;
                float pinnedBonus = eDiv.engagementLevel * 180f * threatWeight;
                float collapseBonus = (visFp >= 18f)
                        ? (eDiv.avgFluxLevel * 360f + (1.0f - eDiv.avgHullLevel) * 320f)
                        : 0f;
                score = visFp * 9.5f + avgConv * 0.45f + isolationBonus + spaceSeamBonus + pinnedBonus + collapseBonus + sharedModifiers;
            }
            if (score > bestScore) {
                bestScore = score;
                best = eDiv;
            }
        }
        return best;
    }

    public static float computeOrganizationC2Scale(BattleGroupState group) {
        if (group == null) return 0f;
        return Math.max(0f, Math.min(1f, (group.organizationRatio - 0.93f) / 0.07f));
    }

    private static float computeFriendlyUndeployedReserveFp(CombatEngineAPI engine, BattleGroupState myGroup) {
        if (engine == null || myGroup == null || isPursuitBattle(engine, myGroup)) return 0f;
        CombatFleetManagerAPI myFm = engine.getFleetManager(myGroup.side);
        if (myFm == null || myFm.getReservesCopy() == null) return 0f;
        float reserveFp = 0f;
        for (FleetMemberAPI rm : myFm.getReservesCopy()) {
            if (rm == null || rm.isFighterWing() || rm.isCivilian()) continue;
            reserveFp += ShipCapabilityProfile.computeFleetMemberPhysicalStrength(rm);
        }
        return reserveFp;
    }

    private static float computeAverageFleetConvergenceScore(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            DivisionState enemyDiv) {
        if (myGroup == null || myGroup.divisions.isEmpty()) return 0f;
        float convWeightedSum = 0f;
        float weightSum = 0f;
        for (int i = 0, n = myGroup.divisions.size(); i < n; i++) {
            DivisionState d = myGroup.divisions.get(i);
            if (d == null || !d.isAbleCombatEffective()) continue;
            float w = Math.max(4f, d.totalFpStrength);
            convWeightedSum += BattlefieldFirepowerEvaluator.computeConvergenceTargetScore(engine, d, enemyDiv, myGroup) * w;
            weightSum += w;
        }
        return (weightSum > 0f) ? (convWeightedSum / weightSum) : 0f;
    }

    private static boolean isRearCarrierScreenedByWarships(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            DivisionState anchorDiv,
            DivisionState candidateCarrier,
            List<DivisionState> enemyDivs,
            float minDivDist,
            int ableVisibleEnemyCount) {
        float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        if (candidateCarrier.archetype == null
                || !candidateCarrier.archetype.isCarrierArchetype()
                || myGroup.decisiveArm == PermanentDivisionManager.DecisiveArm.CARRIER_STRIKE
                || minDivDist <= 1450f * rScale
                || ableVisibleEnemyCount < 2) {
            return false;
        }
        Vector2f refOrigin = (anchorDiv != null) ? anchorDiv.centroid : myGroup.fleetCentroid;
        for (int i = 0, n = enemyDivs.size(); i < n; i++) {
            DivisionState scrE = enemyDivs.get(i);
            if (scrE == null || scrE == candidateCarrier || !scrE.isAbleCombatEffective()) continue;
            if (scrE.archetype != null && scrE.archetype.isCarrierArchetype()) continue;
            if (scrE.archetype == DivisionArchetype.SERVICE_GROUP) continue;
            if (!isDivisionVisibleToSide(engine, myGroup.side, scrE)) continue;
            if (getVisibleFpForSide(engine, myGroup.side, scrE) < 16f) continue;
            Vector2f scrPos = getVisibleCentroidForSide(engine, myGroup.side, scrE);
            if (DivisionUiWidgets.distance(refOrigin, scrPos) + 750f * rScale < minDivDist) {
                return true;
            }
        }
        return false;
    }

    public static DivisionState findPrimaryCarrierAnchorDivision(BattleGroupState group) {
        if (group == null || group.divisions == null) return null;
        DivisionState best = null;
        float bestScore = -1f;
        for (int i = 0; i < group.divisions.size(); i++) {
            DivisionState d = group.divisions.get(i);
            if (d == null || !d.isAbleCombatEffective() || d.archetype == null || !d.archetype.isCarrierArchetype()) {
                continue;
            }
            float s = d.totalFpStrength;
            if (d.archetype == DivisionArchetype.FLEET_CARRIER_DIVISION || d.archetype == DivisionArchetype.CARRIER_GROUP) {
                s *= 1.35f;
            }
            if (s > bestScore) {
                bestScore = s;
                best = d;
            }
        }
        return best;
    }

    private static boolean hasMissileOrStrikeDivisionReady(BattleGroupState battleGroup) {
        for (DivisionState d : battleGroup.divisions) {
            if (d.isCombatEffective()
                    && !isDivisionUnderPlayerOverride(d)
                    && d.hasMissileStrikeCapability
                    && d.avgFluxLevel < 0.60f
                    && d.usableStrikeAmmoCount > 0) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasContestObjectives(List<BattleObjectiveAPI> objectives, int side) {
        if (objectives == null || objectives.isEmpty()) return false;
        for (BattleObjectiveAPI obj : objectives) {
            if (obj != null && obj.getOwner() != side) {
                return true;
            }
        }
        return false;
    }

    private static float minDistanceBetweenFleets(CombatEngineAPI engine, BattleGroupState a, BattleGroupState b) {
        float minDist = Float.MAX_VALUE;
        float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        for (DivisionState da : a.divisions) {
            if (!da.isCombatEffective()) continue;
            if (a.otcCommandedDivisionCount > 0
                    && isDivisionUnderPlayerOverride(da)
                    && !da.isAssaultObjectiveOrder()
                    && DivisionUiWidgets.distance(da.centroid, a.otcTaskGroupCentroid) > 3200f * rScale) {
                continue;
            }
            float d = distanceToNearestEnemyDivision(engine, da, b);
            if (d < minDist) minDist = d;
        }
        if (!a.friendlyIndependentShips.isEmpty()) {
            for (DivisionState eDiv : getEffectiveEnemyDivisions(engine, b)) {
                if (!eDiv.isCombatEffective() || !isDivisionVisibleToSide(engine, a.side, eDiv)) continue;
                Vector2f visCentroid = getVisibleCentroidForSide(engine, a.side, eDiv);
                float d = DivisionUiWidgets.distance(a.independentCentroid, visCentroid);
                if (d < minDist) minDist = d;
            }
        }
        return minDist;
    }

    public static float distanceToNearestEnemyDivision(
            CombatEngineAPI engine,
            DivisionState myDiv,
            BattleGroupState enemyGroup) {
        float minDist = Float.MAX_VALUE;
        for (DivisionState eDiv : getEffectiveEnemyDivisions(engine, enemyGroup)) {
            if (!eDiv.isCombatEffective()) continue;
            if (!isDivisionVisibleToSide(engine, myDiv.side, eDiv)) continue;
            Vector2f visCentroid = getVisibleCentroidForSide(engine, myDiv.side, eDiv);
            float d = DivisionUiWidgets.distance(myDiv.centroid, visCentroid);
            if (d < minDist) minDist = d;
        }
        return minDist;
    }

    public static int countUsableStrikeAmmo(ShipAPI ship) {
        if (ship == null) return 0;
        int total = 0;
        int antiShipMissileRacks = 0;
        List<WeaponAPI> weapons = ship.getAllWeapons();
        if (weapons == null) return 0;
        for (WeaponAPI w : weapons) {
            if (w == null || w.isDisabled() || w.isPermanentlyDisabled()) continue;
            if (w.getType() != WeaponType.MISSILE) continue;
            boolean isPdOnly = w.hasAIHint(AIHints.PD_ONLY)
                    || (w.hasAIHint(AIHints.PD) && !w.hasAIHint(AIHints.PD_ALSO));
            if (isPdOnly) continue;
            antiShipMissileRacks++;
            if (w.hasAIHint(AIHints.STRIKE)) {
                total += w.usesAmmo() ? w.getAmmo() : 4;
            } else {
                // Count non-STRIKE anti-ship missile racks (Sabots, Squalls, MIRVs, Pilums, modded missiles)
                // normalized by burst size so all-missile / missile-phase divisions track usable salvos accurately.
                if (!w.usesAmmo()) {
                    total += 3;
                } else if (w.getAmmo() > 0) {
                    int burst = Math.max(1, w.getSpec() != null ? w.getSpec().getBurstSize() : 1);
                    total += Math.max(1, Math.min(8, (w.getAmmo() + burst - 1) / burst));
                }
            }
        }
        if (antiShipMissileRacks > 0 && ship.getSystem() != null && ship.getSystem().getId() != null) {
            String sysId = ship.getSystem().getId().toLowerCase(java.util.Locale.ROOT);
            if ((sysId.contains("forge") || sysId.contains("missile_reload")) && ship.getSystem().getAmmo() > 0) {
                total += ship.getSystem().getAmmo() * Math.max(2, antiShipMissileRacks * 2);
            }
        }
        return total;
    }

}
