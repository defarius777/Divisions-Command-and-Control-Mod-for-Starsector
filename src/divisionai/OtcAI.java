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
        float facing = ship.getFacing();
        float cos = CombatPhysicsProfile.fastCosDeg(facing);
        float sin = CombatPhysicsProfile.fastSinDeg(facing);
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
            float maxRoseReuseAge = BattlefieldFirepowerEvaluator.isRealCombatEngine(engine) ? 0.085f : 1e-4f;
            float roseAge = now - BattlefieldFirepowerEvaluator.lastRoseUpdateTime;
            if (BattlefieldFirepowerEvaluator.lastRoseUpdateEngine != engine
                    || roseAge < -1e-4f
                    || roseAge > maxRoseReuseAge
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
                preSeedFriendlyFp += d.getLiveTsfPower();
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
            boolean isPassiveContactCluster = div.id != null
                    && (div.id.startsWith("unassigned_") || div.id.contains("_contact_"));
            if (!battleGroup.isPassiveOpposingView || isPassiveContactCluster) {
                updateSingleDivisionTelemetry(engine, battleGroup, div);
            }
            if (!div.isUnableDivision && !div.getAliveMembers().isEmpty()) {
                fleetWeightedX += div.centroid.x * div.getLiveTsfPower();
                fleetWeightedY += div.centroid.y * div.getLiveTsfPower();
                totalFriendlyFp += div.getLiveTsfPower();
                if (!isDivisionUnderPlayerOverride(div)) {
                    otcCmdWeightedX += div.centroid.x * div.getLiveTsfPower();
                    otcCmdWeightedY += div.centroid.y * div.getLiveTsfPower();
                    otcCmdDivFp += div.getLiveTsfPower();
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
                float lineW = div.getLiveTsfPower();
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
        float telemNow = (engine != null) ? engine.getTotalElapsedTime(false) : 0f;
        updateFleetEchelonFrame(engine, battleGroup, null, telemNow);
        if (battleGroup.battleZoneField == null || !battleGroup.battleZoneField.valid) {
            updateOtcBattleZones(engine, battleGroup, null, telemNow);
        }
        updateReserveAndEngagementCorridors(engine, battleGroup, frontlineWeightedX, frontlineWeightedY, frontlineFp);
    }

    private static final ShipAPI[] STERN_VICTIM_SCRATCH = new ShipAPI[1];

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
            div.coreTsfRatio = 1f;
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
            div.effectiveEngagementLevel = 0f;
            div.engagedTsfMass = 0f;
            div.hasShipNeedingHelp = false;
            div.shipNeedingHelp = null;
            div.hasAdriftMember = false;
            div.adriftMember = null;
            div.hasRearBlinkOrFlankInfiltration = false;
            div.rearInfiltratorEnemyShip = null;
            div.rearThreatProtectedMember = null;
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
                ableWeightSum += BattlefieldFirepowerEvaluator.computeEffectiveShipCombatPower(s);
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
        boolean anyAdrift = false;
        ShipAPI adriftShip = null;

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
            float baseW = Math.max(1f, BattlefieldFirepowerEvaluator.computeIntrinsicShipTsfMass(s));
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
                boolean sAdrift = BattlefieldFirepowerEvaluator.isShipEnginesAdriftOrCrippled(s);
                if (sAdrift && !manualPlayerShip && !decoupledIndivDirectOrder) {
                    anyAdrift = true;
                    if (adriftShip == null
                            || s.getHullLevel() < adriftShip.getHullLevel() - 0.05f
                            || (Math.abs(s.getHullLevel() - adriftShip.getHullLevel()) <= 0.05f
                                    && baseW > BattlefieldFirepowerEvaluator.computeIntrinsicShipTsfMass(adriftShip))) {
                        adriftShip = s;
                    }
                    needsHelp = true;
                    helpShip = adriftShip;
                } else if (!excludeManualFromAiStress) {
                    ShipwideAIFlags flags = s.getAIFlags();
                    if (flags != null && (flags.hasFlag(AIFlags.NEEDS_HELP) || flags.hasFlag(AIFlags.IN_CRITICAL_DPS_DANGER))) {
                        needsHelp = true;
                        if (helpShip == null || !anyAdrift) helpShip = s;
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
        div.hasAdriftMember = anyAdrift;
        div.adriftMember = adriftShip;
        div.usableStrikeAmmoCount = strikeAmmo;
        if (!div.hasMissileStrikeCapability
                && strikeAmmo > 0
                && div.archetype != null
                && (div.archetype.isMissileArchetype() || div.archetype.isPhaseArchetype())) {
            div.hasMissileStrikeCapability = true;
        }
        div.tsfCombatPower = (ableCount > 0) ? Math.max(1f, ableWeightSum) : Math.max(1f, weightSum * 0.25f);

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
        ShipAPI sternThreat = BattlefieldFirepowerEvaluator.findUnshieldedSternThreatForDivision(
                engine, div, STERN_VICTIM_SCRATCH);
        div.rearInfiltratorEnemyShip = sternThreat;
        div.rearThreatProtectedMember = STERN_VICTIM_SCRATCH[0];
        STERN_VICTIM_SCRATCH[0] = null;
        div.hasRearBlinkOrFlankInfiltration = (sternThreat != null);
        if (div.hasAdriftMember && div.localEnemyStrength < 1f && sternThreat == null) {
            // Out of all enemy contact, clear emergency help flag while keeping adrift anchor awareness
            boolean nonAdriftCrisis = false;
            for (int i = 0; i < alive.size(); i++) {
                ShipAPI s = alive.get(i);
                if (s != null && !shipUnable[i] && (s.getFluxLevel() >= 0.84f || s.getHullLevel() <= 0.45f)) {
                    nonAdriftCrisis = true;
                    break;
                }
            }
            if (!nonAdriftCrisis) {
                div.hasShipNeedingHelp = false;
            }
        }
        if (div.crossfireCordonIndex >= 0.30f && div.localEnemyStrength > 1f) {
            float cordonMult = 1.0f + (div.crossfireCordonIndex - 0.18f) * 0.62f;
            div.localEnemyStrength *= cordonMult;
            div.localForceRatio = div.localFriendlyStrength / Math.max(1f, div.localEnemyStrength);
        }

        div.activeWeaponFiringRatio = DynamicBattleMusicController.computeDivisionActiveFiringRatio(div);
        div.violentContactIntensity = DynamicBattleMusicController.computeDivisionViolentContactIntensity(
                div, div.activeWeaponFiringRatio);
        float divLiveTsf = Math.max(2f, div.getLiveTsfPower());
        float inRangeOutFrac = (div.inRangeFirepowerScore > 1f)
                ? Math.min(1f, div.inRangeFirepowerScore / Math.max(25f, Math.max(div.liveFirepowerScore, divLiveTsf * 3.0f) * 0.60f))
                : 0f;
        float inRangeInFrac = (div.incomingInRangeFirepower > 2f)
                ? Math.min(1f, div.incomingInRangeFirepower / Math.max(30f, Math.max(divLiveTsf * 2.4f, div.totalEffectiveHp * 0.0020f)))
                : 0f;
        float carrierStrikeEng = (div.archetype != null && div.archetype.isCarrierArchetype()
                && div.voidstrikeStage >= 2 && !div.voidstrikeEgressActive)
                ? 0.75f
                : 0f;
        float actualCombatSignal = Math.max(
                Math.max(div.firepowerInRangeUptime, div.activeWeaponFiringRatio),
                Math.max(Math.max(inRangeOutFrac * 0.85f, inRangeInFrac * 0.85f), carrierStrikeEng));
        float cohesionScale = 0.55f + 0.45f * Math.max(0f, Math.min(1f, div.coreTsfRatio));
        div.effectiveEngagementLevel = (actualCombatSignal <= 0.03f)
                ? 0f
                : Math.max(0f, Math.min(1f, actualCombatSignal * cohesionScale));
        div.engagedTsfMass = div.getLiveTsfPower() * div.violentContactIntensity;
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
                float adriftAnchorCutoff = Math.max(1750f, div.stationKeepingRadius * 2.35f);
                float adriftAnchorCutoffSq = adriftAnchorCutoff * adriftAnchorCutoff;
                for (int i = 0; i < alive.size(); i++) {
                    if (!inCore[i]) {
                        ShipAPI si = alive.get(i);
                        float dx = si.getLocation().x - prelimX;
                        float dy = si.getLocation().y - prelimY;
                        float limSq = (!DivisionState.isShipUnable(si)
                                && BattlefieldFirepowerEvaluator.isShipEnginesAdriftOrCrippled(si))
                                ? adriftAnchorCutoffSq
                                : outlierCutoffSq;
                        if ((dx * dx + dy * dy) <= limSq) {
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
        div.coreTsfRatio = coreWeightSum / Math.max(1f, weightSum);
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
                float fp = BattlefieldFirepowerEvaluator.computeEffectiveShipCombatPower(s);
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
        battleGroup.friendlyIndependentTsf = indepFp;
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
                stationFp += sb.getLiveTsfPower();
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
        float halfW = (engine != null && engine.getMapWidth() > 2000f) ? (engine.getMapWidth() * 0.5f) : 9000f;
        float maxEdgeX = halfW * 0.80f;
        float backX = 0f;
        float backY = retreatDirY;
        if (!isRearguardEscape && battleGroup.echelonFrameInitialized) {
            backX = -battleGroup.echelonAxisX;
            backY = -battleGroup.echelonAxisY;
        }
        if (frontlineFp > 0f) {
            float fx = frontlineWeightedX / frontlineFp;
            float fy = frontlineWeightedY / frontlineFp;
            float pullBackDist = (isRearguardEscape ? 1150f : (edgeBastionPosture ? 740f : 620f)) * rScale;
            float targetResX = Math.max(-maxEdgeX, Math.min(maxEdgeX, fx + backX * pullBackDist));
            float targetResY = Math.max(-maxEdgeY, Math.min(maxEdgeY, fy + backY * pullBackDist));
            battleGroup.reserveStation.set(targetResX, targetResY);
            battleGroup.fleetEngagementZoneCenter.set(fx, fy);
            float corridorStep = (isRearguardEscape ? 950f : 560f) * rScale;
            battleGroup.fleetSafeCorridorCenter.set(
                    Math.max(-maxEdgeX, Math.min(maxEdgeX, fx + backX * corridorStep)),
                    Math.max(-maxEdgeY, Math.min(maxEdgeY, fy + backY * corridorStep)));
        } else if (battleGroup.reserveStation.x == 0f && battleGroup.reserveStation.y == 0f) {
            float pullBackDist = (isRearguardEscape ? 1150f : 620f) * rScale;
            battleGroup.reserveStation.set(
                    Math.max(-maxEdgeX, Math.min(maxEdgeX, battleGroup.fleetCentroid.x + backX * pullBackDist)),
                    Math.max(-maxEdgeY, Math.min(maxEdgeY, battleGroup.fleetCentroid.y + backY * pullBackDist)));
            battleGroup.fleetEngagementZoneCenter.set(battleGroup.fleetCentroid.x, battleGroup.fleetCentroid.y);
            float corridorStep = (isRearguardEscape ? 950f : 560f) * rScale;
            battleGroup.fleetSafeCorridorCenter.set(
                    Math.max(-maxEdgeX, Math.min(maxEdgeX, battleGroup.fleetCentroid.x + backX * corridorStep)),
                    Math.max(-maxEdgeY, Math.min(maxEdgeY, battleGroup.fleetCentroid.y + backY * corridorStep)));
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
        // Spec 01 C2-INV-18 & C2-INV-29: Monotonic Forward Second-Echelon Reserve Advance (Orchestrated Advance ON or OFF).
        // Out of enemy threat, NEVER park an uncommitted Reserve division at a rear station behind its own centroid
        // (which forces battlecruisers to drop to 0-2 su/s and spin 150 deg backwards near the deployment edge!).
        // Keep reserveStation advancing steadily along the fleet's forward axis in second-echelon readiness so the
        // Reserve cruises smoothly forward with bows held toward the enemy and can spring immediately into the line!
        DivisionState resDiv = battleGroup.reserveDivision;
        if (!isRearguardEscape
                && !battleGroup.fleetFeignedRetreatActive
                && !battleGroup.fleetTradeSpaceActive
                && battleGroup.currentPhase != DivisionModel.BattlePhase.FIGHTING_RETIREMENT
                && battleGroup.engagedDivisionCount == 0
                && resDiv != null
                && resDiv.isCombatEffective()
                && resDiv.centroid != null
                && resDiv.localEnemyStrength < 6f
                && resDiv.incomingInRangeFirepower <= 0f) {
            float fwdAx = battleGroup.echelonFrameInitialized ? battleGroup.echelonAxisX : 0f;
            float fwdAy = battleGroup.echelonFrameInitialized ? battleGroup.echelonAxisY : -retreatDirY;
            float perpAx = fwdAy;
            float perpAy = -fwdAx;
            float resFwd = resDiv.centroid.x * fwdAx + resDiv.centroid.y * fwdAy;
            float mainFwdRef = (battleGroup.mainEffortDivision != null && battleGroup.mainEffortDivision.centroid != null)
                    ? (battleGroup.mainEffortDivision.centroid.x * fwdAx + battleGroup.mainEffortDivision.centroid.y * fwdAy)
                    : resFwd;
            // Project reserveStation forward behind the advancing main-body carrot (not behind the static centroid!)
            float desiredSecondEchelonLead = 540f * Math.max(1f, rScale * 0.85f);
            float projectedMainLineFwd = Math.max(mainFwdRef + 1150f * Math.max(1f, rScale * 0.85f), resFwd + desiredSecondEchelonLead);
            float targetResFwd = Math.max(resFwd + desiredSecondEchelonLead, projectedMainLineFwd - 580f * rScale);
            float curResStnFwd = battleGroup.reserveStation.x * fwdAx + battleGroup.reserveStation.y * fwdAy;
            if (curResStnFwd < targetResFwd) {
                float latBase = battleGroup.fleetAdvanceOriginInitialized
                        ? (battleGroup.fleetAdvanceOriginX * perpAx)
                        : (battleGroup.reserveStation.x * perpAx + battleGroup.reserveStation.y * perpAy);
                float resLat = resDiv.centroid.x * perpAx + resDiv.centroid.y * perpAy;
                float clampedLat = resLat + Math.max(-520f * rScale, Math.min(520f * rScale, latBase - resLat));
                float mx = Math.max(-maxEdgeX, Math.min(maxEdgeX, fwdAx * targetResFwd + perpAx * clampedLat));
                float my = Math.max(-maxEdgeY, Math.min(maxEdgeY, fwdAy * targetResFwd + perpAy * clampedLat));
                battleGroup.reserveStation.set(mx, my);
            }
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
        float rScale = CombatPhysicsProfile.getWeaponRangeScale(null);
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
                    && DivisionUiWidgets.distance(d.centroid, group.otcTaskGroupCentroid) > 3000f * rScale) {
                continue;
            }
            float w = Math.max(1f, d.getLiveTsfPower());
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
     * Spec 01 C2-INV-21: Battle-line echelon anchor. Before main-body contact this is exactly
     * {@link #computeMainBodyCentroid}. After contact it is the centre of the battle line itself: the Main Effort counts
     * double and wing workers (flankers, envelopment, scouts) count only 0.20x, so divisions wrapping around the enemy
     * in a U cannot drag the anchor into the enemy body. Also refreshes {@code group.echelonFrontGap}, the minimum
     * distance the anchor keeps short of the enemy main-body CoG.
     */
    static Vector2f computeBattleLineEchelonAnchor(
            CombatEngineAPI engine,
            BattleGroupState group,
            boolean postContact,
            float now,
            Vector2f out) {
        Vector2f dst = (out != null) ? out : new Vector2f();
        if (group == null) {
            dst.set(0f, 0f);
            return dst;
        }
        float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        if (!postContact) {
            computeMainBodyCentroid(group, dst);
            group.echelonFrontGap = 1100f * rScale;
            return dst;
        }
        float sumX = 0f;
        float sumY = 0f;
        float weightSum = 0f;
        float rangeSum = 0f;
        float rangeW = 0f;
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
                    && DivisionUiWidgets.distance(d.centroid, group.otcTaskGroupCentroid) > 3000f * rScale) {
                continue;
            }
            float w = Math.max(1f, d.getLiveTsfPower());
            if (d.archetype != null && d.archetype.isHeavyLineArchetype()) {
                w *= 1.5f;
            }
            if (d == group.mainEffortDivision) {
                w *= 2.0f;
            } else if (isWingWorkerForLineAnchor(d, BattlefieldFirepowerEvaluator.isDivisionUnderConvergence(group, d), now)) {
                w *= 0.20f;
            }
            sumX += d.centroid.x * w;
            sumY += d.centroid.y * w;
            weightSum += w;
            if (d.avgEngageRange > 250f) {
                rangeSum += d.avgEngageRange * w;
                rangeW += w;
            }
        }
        if (weightSum > 0.5f) {
            dst.set(sumX / weightSum, sumY / weightSum);
        } else {
            computeMainBodyCentroid(group, dst);
        }
        float lineRange = (rangeW > 0.5f) ? (rangeSum / rangeW) : (1100f * rScale);
        group.echelonFrontGap = Math.max(800f * rScale, Math.min(1800f * rScale, lineRange * 0.80f));
        return dst;
    }

    /** Spec 01 C2-INV-21: divisions working a wing (flank, envelopment, scouting) that must not pull the line anchor. */
    public static boolean isWingWorkerForLineAnchor(DivisionState d, float now) {
        return isWingWorkerForLineAnchor(d, false, now);
    }

    public static boolean isWingWorkerForLineAnchor(DivisionState d, boolean useConvergence, float now) {
        if (d == null) return false;
        if (d.currentIntent == DivisionModel.DivisionIntentType.WORK_FLANK) return true;
        if (d.otcOrder != null && d.otcOrder.isActive(now) && d.otcOrder.type == DivisionModel.OtcOrderType.FLANK) {
            return true;
        }
        DivisionMissionType m = DivisionCommanderAI.resolveActiveMission(d, now);
        if (m == DivisionMissionType.ENVELOPMENT
                || m == DivisionMissionType.SCOUTING
                || m == DivisionMissionType.ARMED_RECONNAISSANCE) {
            return true;
        }
        // Under Linear Warfare, keep non-anvil flankers at 0.20x weight even after they turn the enemy flank and
        // transition from WORK_FLANK into CLOSE_AND_ENGAGE / HARASS / EXECUTE_STRIKE inside a wing sector, preventing
        // a 5x weight snap deep on the flanks without discounting Convergence Action Groups.
        if (!useConvergence
                && !d.isDurableLineAnvil()
                && d.consentedWingSide != 0
                && (d.observedBattleZone == DivisionModel.OtcBattleZoneType.PORT_WING_SECTOR
                        || d.observedBattleZone == DivisionModel.OtcBattleZoneType.STARBOARD_WING_SECTOR)) {
            return true;
        }
        return false;
    }

    /**
     * Spec 01 C2-INV-21: Front-side clamp. Pushes the battle-line anchor back along the echelon axis so it stays at
     * least {@code echelonFrontGap} short of the last measured enemy main-body CoG (fresh for 3s), easing the push-back
     * at no more than 450 u/s so FoW flickers in the enemy CoG never snap the frame.
     */
    private static void applyBattleLineFrontClamp(BattleGroupState g, float now, float ax, float ay) {
        float dt = (g.echelonFrontClampTime > -100f) ? Math.max(0f, Math.min(1.0f, now - g.echelonFrontClampTime)) : 0.5f;
        g.echelonFrontClampTime = now;
        float targetOffset = 0f;
        boolean cogFresh = g.mainBodyContactDeveloped
                && g.echelonEnemyCogTime > -100f
                && (now - g.echelonEnemyCogTime) <= 3.0f;
        if (cogFresh && g.echelonFrontGap > 1f) {
            float gap = (g.echelonEnemyCog.x - g.echelonAnchor.x) * ax + (g.echelonEnemyCog.y - g.echelonAnchor.y) * ay;
            if (gap < g.echelonFrontGap) {
                targetOffset = Math.min(g.echelonFrontGap * 2.5f, g.echelonFrontGap - gap);
            }
        }
        float maxStep = 450f * dt;
        float delta = targetOffset - g.echelonFrontClampOffset;
        g.echelonFrontClampOffset += Math.max(-maxStep, Math.min(maxStep, delta));
        if (g.echelonFrontClampOffset > 0.5f) {
            g.echelonAnchor.x -= ax * g.echelonFrontClampOffset;
            g.echelonAnchor.y -= ay * g.echelonFrontClampOffset;
        } else {
            g.echelonFrontClampOffset = Math.max(0f, g.echelonFrontClampOffset);
        }
    }

    /**
     * Updates the OTC's 2D Oriented Fleet Echelon Coordinate Frame (VAN / CENTER / REAR spatial bands)
     * anchored at {@link #computeMainBodyCentroid(BattleGroupState, Vector2f)} and aligned orthogonal to the
     * fleet's primary threat axis, plus persistent per-band lateral lanes ({@code div.echelonLateralOffset})
     * so divisions marching in Fog-of-War or Open Flotilla keep clean echelon depth and lateral spacing
     * instead of funneling into a single centerline clump.
     */
    private static final float[] SCRATCH_ECH_AXIS = new float[2];
    /** Spec 01 C2-INV-21: pre-allocated flood-fill scratch for connected flank-lobe extraction (32 x 32 grid). */
    private static final int[] SCRATCH_LOBE_QUEUE = new int[DivisionModel.OtcTsfcBattleZoneField.GRID_N * DivisionModel.OtcTsfcBattleZoneField.GRID_N];
    private static final boolean[] SCRATCH_LOBE_VISITED = new boolean[DivisionModel.OtcTsfcBattleZoneField.GRID_N * DivisionModel.OtcTsfcBattleZoneField.GRID_N];
    /** Spec 01 C2-INV-21: enemy main-body CoG from the last computeStabilizedOperationalThreatAxis call: x, y, valid. */
    private static final float[] SCRATCH_ECH_ENEMY_COG = new float[3];
    private static final Vector2f SCRATCH_ECH_PREV_ANCHOR = new Vector2f();

    /**
     * Computes a stabilized operational threat axis anchored on the TSFC-weighted visible Enemy Main Body Center of
     * Gravity (weighting heavy battleline / cruisers 1.65x and discounting flanking light skirmishers & transient
     * "unassigned_" stragglers 0.18x), clamped against extreme sideways 90-deg wing-flanker hijacks whenever an enemy
     * main body still lies in the forward hemisphere.
     */
    private static boolean computeStabilizedOperationalThreatAxis(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup,
            Vector2f origin,
            float[] outAxis) {
        float fwdY = getBattleGroupForwardDirY(myGroup);
        outAxis[0] = 0f;
        outAxis[1] = fwdY;
        SCRATCH_ECH_ENEMY_COG[2] = 0f;
        if (myGroup == null || origin == null) return false;

        float sumEx = 0f;
        float sumEy = 0f;
        float sumW = 0f;
        boolean anyHeavyOrLineInForwardHemisphere = false;

        boolean anyOrganizedEnemyVisible = false;
        if (enemyGroup != null) {
            List<DivisionState> effEnemies = getEffectiveEnemyDivisions(engine, enemyGroup);
            for (int i = 0, n = effEnemies.size(); i < n; i++) {
                DivisionState ed = effEnemies.get(i);
                if (ed == null || !ed.isCombatEffective() || !isDivisionVisibleToSide(engine, myGroup.side, ed)) continue;
                if ((ed.id == null || !ed.id.startsWith("unassigned_")) && ed.divisionNumber < 90) {
                    anyOrganizedEnemyVisible = true;
                    break;
                }
            }
            for (int i = 0, n = effEnemies.size(); i < n; i++) {
                DivisionState ed = effEnemies.get(i);
                if (ed == null || !ed.isCombatEffective() || !isDivisionVisibleToSide(engine, myGroup.side, ed)) continue;
                Vector2f ep = getVisibleCentroidForSide(engine, myGroup.side, ed);
                if (ep == null) continue;
                float baseTsf = Math.max(1f, getVisibleTsfPowerForSide(engine, myGroup.side, ed) * Math.max(0.28f, ed.combatThreatWeight));
                boolean isUnassignedStraggler = anyOrganizedEnemyVisible && ed.id != null && ed.id.startsWith("unassigned_");
                boolean isLightSkirmisher = ed.archetype != null
                        && (ed.archetype.isFrigateArchetype()
                                || (ed.archetype.isDestroyerArchetype() && ed.currentIntent == DivisionModel.DivisionIntentType.WORK_FLANK));
                boolean isHeavyCore = BattlefieldFirepowerEvaluator.isStationBastionDivision(ed)
                        || (ed.archetype != null && (ed.archetype.isHeavyLineArchetype() || ed.archetype.isCarrierArchetype()));
                float roleMult = isUnassignedStraggler ? 0.16f : (isLightSkirmisher ? 0.22f : (isHeavyCore ? 1.65f : 1.0f));
                float w = baseTsf * roleMult;
                sumEx += ep.x * w;
                sumEy += ep.y * w;
                sumW += w;
                if ((isHeavyCore || baseTsf >= 28f) && ((ep.y - origin.y) * fwdY > -450f)) {
                    anyHeavyOrLineInForwardHemisphere = true;
                }
            }
        }

        DivisionState prim = myGroup.primaryThreatEnemyDivision;
        if (prim != null && prim.isCombatEffective() && isDivisionVisibleToSide(engine, myGroup.side, prim)) {
            Vector2f pp = getVisibleCentroidForSide(engine, myGroup.side, prim);
            if (pp != null) {
                boolean primStraggler = anyOrganizedEnemyVisible && prim.id != null && prim.id.startsWith("unassigned_");
                boolean primLight = prim.archetype != null
                        && (prim.archetype.isFrigateArchetype() || prim.archetype.isDestroyerArchetype());
                if (sumW <= 0.5f) {
                    if (!primStraggler) {
                        sumEx = pp.x;
                        sumEy = pp.y;
                        sumW = 1.0f;
                    }
                } else if (!primStraggler && !primLight) {
                    // Blend at most 22% toward a heavy primary threat so Enemy Main Body CoG stays dominant
                    float pw = sumW * 0.28f;
                    sumEx += pp.x * pw;
                    sumEy += pp.y * pw;
                    sumW += pw;
                }
            }
        }

        if (sumW <= 0.5f) return false;
        SCRATCH_ECH_ENEMY_COG[0] = sumEx / sumW;
        SCRATCH_ECH_ENEMY_COG[1] = sumEy / sumW;
        SCRATCH_ECH_ENEMY_COG[2] = 1f;
        float tx = (sumEx / sumW) - origin.x;
        float ty = (sumEy / sumW) - origin.y;
        float len = (float) Math.sqrt(tx * tx + ty * ty);
        if (len <= 150f) return false;

        float rawAx = tx / len;
        float rawAy = ty / len;
        if (!isPursuitBattle(engine, myGroup)) {
            float fwdDeg = CombatPhysicsProfile.fastAtan2Deg(fwdY, 0f);
            float rawDeg = CombatPhysicsProfile.fastAtan2Deg(rawAy, rawAx);
            float tiltDiff = rawDeg - fwdDeg;
            while (tiltDiff > 180f) tiltDiff -= 360f;
            while (tiltDiff < -180f) tiltDiff += 360f;
            float maxTiltDeg = (anyHeavyOrLineInForwardHemisphere || myGroup.unspottedEnemyReserveDemandTsf > 28f)
                    ? 42.0f
                    : 58.0f;
            if (Math.abs(tiltDiff) > maxTiltDeg) {
                float clampedDeg = fwdDeg + Math.signum(tiltDiff) * maxTiltDeg;
                rawAx = CombatPhysicsProfile.fastCosDeg(clampedDeg);
                rawAy = CombatPhysicsProfile.fastSinDeg(clampedDeg);
            }
        }
        outAxis[0] = rawAx;
        outAxis[1] = rawAy;
        return true;
    }

    public static void updateFleetEchelonFrame(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup,
            float now) {
        if (myGroup == null) return;

        // Spec 01 C2-INV-21: after main-body contact, anchor the frame on the battle line (not the whole fleet's mean,
        // which lands inside the enemy once the wings wrap around it) and measure the threat axis from the previous,
        // already-clamped anchor so a wrapped raw centroid cannot swing the frame sideways.
        boolean lineAnchorPostContact = myGroup.mainBodyContactDeveloped && myGroup.echelonFrameInitialized;
        SCRATCH_ECH_PREV_ANCHOR.set(myGroup.echelonAnchor);
        computeBattleLineEchelonAnchor(engine, myGroup, lineAnchorPostContact, now, myGroup.echelonAnchor);
        updateContactDevelopmentAndGuideSpeed(engine, myGroup, enemyGroup, now);

        float desX = myGroup.echelonFrameInitialized ? myGroup.echelonAxisX : 0f;
        float desY = myGroup.echelonFrameInitialized ? myGroup.echelonAxisY : getBattleGroupForwardDirY(myGroup);
        // Spec 01 C2-INV-18 / C2-INV-19: Do not twist the fleet's 2D echelon coordinate frame onto lone off-axis
        // scout/flanker packs, and when called from 10 Hz updateTelemetry (enemyGroup == null), preserve the current
        // stabilized axis rather than snapping back to North!
        boolean allowThreatAxisRotation = myGroup.mainBodyContactDeveloped
                || isPursuitBattle(engine, myGroup)
                || myGroup.divisions.size() <= 2;
        if (enemyGroup != null) {
            Vector2f axisOrigin = lineAnchorPostContact ? SCRATCH_ECH_PREV_ANCHOR : myGroup.echelonAnchor;
            boolean axisOk = allowThreatAxisRotation
                    && computeStabilizedOperationalThreatAxis(engine, myGroup, enemyGroup, axisOrigin, SCRATCH_ECH_AXIS);
            if (allowThreatAxisRotation && SCRATCH_ECH_ENEMY_COG[2] > 0.5f) {
                myGroup.echelonEnemyCog.set(SCRATCH_ECH_ENEMY_COG[0], SCRATCH_ECH_ENEMY_COG[1]);
                myGroup.echelonEnemyCogTime = now;
            }
            if (axisOk) {
                desX = SCRATCH_ECH_AXIS[0];
                desY = SCRATCH_ECH_AXIS[1];
            } else if (!allowThreatAxisRotation) {
                desX = 0f;
                desY = getBattleGroupForwardDirY(myGroup);
            }
        }

        if (!myGroup.echelonFrameInitialized || now <= 0.15f || myGroup.echelonLastUpdateTime < -50f) {
            myGroup.echelonAxisX = desX;
            myGroup.echelonAxisY = desY;
            myGroup.echelonFrameInitialized = true;
        } else if (enemyGroup != null) {
            float dt = Math.max(0f, Math.min(2.0f, now - myGroup.echelonLastUpdateTime));
            if (dt > 0.001f) {
                float curDeg = CombatPhysicsProfile.fastAtan2Deg(myGroup.echelonAxisY, myGroup.echelonAxisX);
                float desDeg = CombatPhysicsProfile.fastAtan2Deg(desY, desX);
                float diff = desDeg - curDeg;
                while (diff > 180f) diff -= 360f;
                while (diff < -180f) diff += 360f;
                float maxStep = 12.0f * dt;
                float nextDeg = curDeg + Math.max(-maxStep, Math.min(maxStep, diff));
                myGroup.echelonAxisX = CombatPhysicsProfile.fastCosDeg(nextDeg);
                myGroup.echelonAxisY = CombatPhysicsProfile.fastSinDeg(nextDeg);
            }
        }
        if (enemyGroup != null || myGroup.echelonLastUpdateTime < 0f) {
            myGroup.echelonLastUpdateTime = now;
        }

        float ax = myGroup.echelonAxisX;
        float ay = myGroup.echelonAxisY;
        float px = ay;
        float py = -ax;
        if (lineAnchorPostContact) {
            applyBattleLineFrontClamp(myGroup, now, ax, ay);
        } else {
            myGroup.echelonFrontClampOffset = 0f;
            myGroup.echelonFrontClampTime = now;
        }

        float iScale = Math.max(
                CombatPhysicsProfile.getGlobalDivisionIntervalMult(),
                CombatPhysicsProfile.getWeaponRangeScale(engine) > 1.25f
                        ? (0.30f + 0.70f * CombatPhysicsProfile.getWeaponRangeScale(engine))
                        : 1.0f);
        float sumInter = 0f;
        int activeCount = 0;
        int sig = 17;
        for (int i = 0, n = myGroup.divisions.size(); i < n; i++) {
            DivisionState d = myGroup.divisions.get(i);
            if (d == null || !d.isCombatEffective()) continue;
            sumInter += Math.max(680f * iScale, d.divisionInterval);
            activeCount++;
            PermanentDivisionManager.LineStation lst = (d.lineStation != null)
                    ? d.lineStation
                    : PermanentDivisionManager.LineStation.CENTER;
            sig = 31 * sig + (d.id != null ? d.id.hashCode() : i);
            sig = 31 * sig + lst.ordinal();
        }
        float effInterval = (activeCount > 0) ? (sumInter / activeCount) : (950f * iScale);

        float centerMinS = 0f;
        float centerMaxS = 0f;
        float maxObsLat = 0f;
        int coreLineWidthCount = 0;
        for (int i = 0, n = myGroup.divisions.size(); i < n; i++) {
            DivisionState d = myGroup.divisions.get(i);
            if (d == null || !d.isCombatEffective() || d.centroid == null) continue;
            float relX = d.centroid.x - myGroup.echelonAnchor.x;
            float relY = d.centroid.y - myGroup.echelonAnchor.y;
            float s = relX * ax + relY * ay;
            float u = relX * px + relY * py;
            boolean isCoreSurface = d.archetype != null
                    && !d.archetype.isCarrierArchetype()
                    && d.archetype != DivisionArchetype.SERVICE_GROUP
                    && !(d == myGroup.reserveDivision && !myGroup.reserveCommitted);
            boolean isCoreNonFrigate = isCoreSurface && !d.archetype.isFrigateArchetype();
            if (isCoreNonFrigate) {
                coreLineWidthCount++;
                if (Math.abs(u) <= effInterval * 2.4f && Math.abs(u) > maxObsLat) {
                    maxObsLat = Math.abs(u);
                }
            }
            if (isCoreSurface && Math.abs(s) <= effInterval * 2.2f) {
                PermanentDivisionManager.LineStation lst = (d.lineStation != null)
                        ? d.lineStation
                        : PermanentDivisionManager.LineStation.CENTER;
                if (lst == PermanentDivisionManager.LineStation.CENTER || d == myGroup.mainEffortDivision) {
                    if (s < centerMinS) centerMinS = s;
                    if (s > centerMaxS) centerMaxS = s;
                }
            }
        }

        float cRear = Math.max(-0.85f * effInterval, Math.min(-0.26f * effInterval, centerMinS - 0.14f * effInterval));
        float cFront = Math.min(0.85f * effInterval, Math.max(0.26f * effInterval, centerMaxS + 0.14f * effInterval));
        myGroup.echelonCenterRearS = cRear;
        myGroup.echelonCenterFrontS = cFront;
        myGroup.echelonVanFrontS = cFront + 0.90f * effInterval;
        myGroup.echelonRearBackS = cRear - 0.95f * effInterval;

        float maxMapHalfW = (engine != null && engine.getMapWidth() > 2000f)
                ? (engine.getMapWidth() * 0.28f)
                : (3400f * iScale);
        int widthUnits = Math.max(2, Math.min(6, coreLineWidthCount > 0 ? coreLineWidthCount : Math.min(4, activeCount)));
        float countSpan = Math.max(1.20f * effInterval, widthUnits * 0.48f * effInterval);
        float desiredHalfW = Math.min(maxMapHalfW, Math.max(countSpan, maxObsLat + 0.50f * effInterval));

        // Enemy-Body Lateral Clearance Clamp: once Main Body Contact has developed, never let a tilted echelon stick
        // thrust its lateral ends through an organized Cruiser/Capital enemy body sitting ABEAM in our REAR..CENTER slab!
        if (myGroup.mainBodyContactDeveloped && enemyGroup != null) {
            float rScaleEch = CombatPhysicsProfile.getWeaponRangeScale(engine);
            List<DivisionState> effEnemies = getEffectiveEnemyDivisions(engine, enemyGroup);
            boolean anyOrganizedForClamp = false;
            for (int i = 0, n = effEnemies.size(); i < n; i++) {
                DivisionState ed = effEnemies.get(i);
                if (ed == null || !ed.isCombatEffective() || !isDivisionVisibleToSide(engine, myGroup.side, ed)) continue;
                if ((ed.id == null || !ed.id.startsWith("unassigned_")) && ed.divisionNumber < 90) {
                    anyOrganizedForClamp = true;
                    break;
                }
            }
            for (int i = 0, n = effEnemies.size(); i < n; i++) {
                DivisionState ed = effEnemies.get(i);
                if (ed == null || !ed.isCombatEffective() || !isDivisionVisibleToSide(engine, myGroup.side, ed)) continue;
                if (anyOrganizedForClamp && ed.id != null && ed.id.startsWith("unassigned_")) continue;
                if (ed.archetype != null && (ed.archetype.isFrigateArchetype() || ed.archetype.isDestroyerArchetype())) continue;
                float eTsf = getVisibleTsfPowerForSide(engine, myGroup.side, ed);
                if (eTsf < 18f) continue;
                Vector2f ep = getVisibleCentroidForSide(engine, myGroup.side, ed);
                if (ep == null) continue;
                float erx = ep.x - myGroup.echelonAnchor.x;
                float ery = ep.y - myGroup.echelonAnchor.y;
                float es = erx * ax + ery * ay;
                float eu = Math.abs(erx * px + ery * py);
                if (es >= myGroup.echelonRearBackS - 250f * rScaleEch
                        && es <= cFront + 180f * rScaleEch) {
                    float eGunClear = Math.max(950f * rScaleEch, (ed.avgEngageRange > 250f ? ed.avgEngageRange : 1100f * rScaleEch) * 0.80f);
                    if (eu > 550f * rScaleEch) {
                        desiredHalfW = Math.min(desiredHalfW, Math.max(720f * iScale, eu - eGunClear));
                    }
                }
            }
        }
        myGroup.echelonHalfWidth = desiredHalfW;

        // Classify each division's live observed echelon band inside the 2D frame
        for (int i = 0, n = myGroup.divisions.size(); i < n; i++) {
            DivisionState d = myGroup.divisions.get(i);
            if (d == null || !d.isCombatEffective() || d.centroid == null) continue;
            float s = (d.centroid.x - myGroup.echelonAnchor.x) * ax
                    + (d.centroid.y - myGroup.echelonAnchor.y) * ay;
            if (s > cFront) {
                d.observedEchelonBand = PermanentDivisionManager.LineStation.VAN;
            } else if (s < cRear) {
                d.observedEchelonBand = PermanentDivisionManager.LineStation.REAR;
            } else {
                d.observedEchelonBand = PermanentDivisionManager.LineStation.CENTER;
            }
        }

        // Assign persistent lateral lanes within each doctrinal LineStation band (VAN, CENTER, REAR)
        if (sig != myGroup.echelonLaneSignature) {
            myGroup.echelonLaneSignature = sig;
            PermanentDivisionManager.LineStation[] bands = PermanentDivisionManager.LineStation.values();
            List<DivisionState> bandList = new ArrayList<>();
            for (int bIdx = 0; bIdx < bands.length; bIdx++) {
                PermanentDivisionManager.LineStation band = bands[bIdx];
                bandList.clear();
                for (int i = 0, n = myGroup.divisions.size(); i < n; i++) {
                    DivisionState d = myGroup.divisions.get(i);
                    if (d == null || !d.isCombatEffective()) continue;
                    PermanentDivisionManager.LineStation lst = (d.lineStation != null)
                            ? d.lineStation
                            : PermanentDivisionManager.LineStation.CENTER;
                    if (lst == band) {
                        bandList.add(d);
                    }
                }
                if (bandList.isEmpty()) continue;
                if (bandList.size() == 1) {
                    DivisionState lone = bandList.get(0);
                    if (!lone.echelonLaneInitialized) {
                        float curU = (lone.centroid != null)
                                ? ((lone.centroid.x - myGroup.echelonAnchor.x) * px
                                        + (lone.centroid.y - myGroup.echelonAnchor.y) * py)
                                : 0f;
                        if (lone == myGroup.mainEffortDivision) {
                            lone.echelonLateralOffset = 0f;
                        } else {
                            float maxLoneU = myGroup.echelonHalfWidth * 0.55f;
                            lone.echelonLateralOffset = Math.abs(curU) > 180f
                                    ? Math.max(-maxLoneU, Math.min(maxLoneU, curU))
                                    : 0f;
                        }
                        lone.echelonLaneInitialized = true;
                    }
                } else {
                    bandList.sort((a, b) -> {
                        float ua = a.echelonLaneInitialized
                                ? a.echelonLateralOffset
                                : ((a.centroid.x - myGroup.echelonAnchor.x) * px + (a.centroid.y - myGroup.echelonAnchor.y) * py);
                        float ub = b.echelonLaneInitialized
                                ? b.echelonLateralOffset
                                : ((b.centroid.x - myGroup.echelonAnchor.x) * px + (b.centroid.y - myGroup.echelonAnchor.y) * py);
                        int cmp = Float.compare(ua, ub);
                        return cmp != 0 ? cmp : Integer.compare(a.divisionNumber, b.divisionNumber);
                    });
                    int m = bandList.size();
                    float maxLaneHalf = myGroup.echelonHalfWidth * 0.82f;
                    for (int k = 0; k < m; k++) {
                        DivisionState d = bandList.get(k);
                        float laneInter = Math.max(700f * iScale, d.divisionInterval * 0.88f);
                        float step = Math.min(laneInter, (2f * maxLaneHalf) / Math.max(1, m - 1));
                        float centered = k - (m - 1) * 0.5f;
                        d.echelonLateralOffset = centered * step;
                        d.echelonLaneInitialized = true;
                    }
                }
            }
        }
    }

    /**
     * Spec 01 C2-INV-18: Evaluates Opening Contact Development (distinguishing lone light scout pickets from enemy
     * main-body contact so a 14-TSFC frigate picket cannot collapse the fleet's Grand Formation) and measures the
     * Fleet Guide cruise speed ({@code mainEffortDivision}'s core cruise capability including active ZFSB).
     */
    public static void updateContactDevelopmentAndGuideSpeed(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup,
            float now) {
        if (myGroup == null) return;

        // 1. Fleet Guide Cruise Speed (slowest core hull in Main Effort, or median battleline speed)
        float guideSpeed = 0f;
        DivisionState guideDiv = myGroup.mainEffortDivision;
        if (guideDiv != null && guideDiv.isCombatEffective()) {
            float minCoreSpd = Float.MAX_VALUE;
            for (int i = 0, n = guideDiv.members.size(); i < n; i++) {
                ShipAPI s = guideDiv.members.get(i);
                if (s == null || DivisionState.isShipUnable(s)) continue;
                if (guideDiv.detachedStragglerIds != null && guideDiv.detachedStragglerIds.contains(s.getId())) continue;
                float baseSpd = ShipCaptainAI.resolveUngovernedMaxSpeed(s);
                float zfsb = (s.getFluxLevel() <= 0.05f && s.getMutableStats() != null && s.getMutableStats().getZeroFluxSpeedBoost() != null)
                        ? Math.max(0f, s.getMutableStats().getZeroFluxSpeedBoost().getModifiedValue())
                        : 0f;
                float effCruise = baseSpd + zfsb * 0.85f;
                if (effCruise > 5f && effCruise < minCoreSpd) {
                    minCoreSpd = effCruise;
                }
            }
            if (minCoreSpd < Float.MAX_VALUE * 0.5f) {
                guideSpeed = minCoreSpd;
            } else if (guideDiv.weightedTimeSpeed > 5f) {
                guideSpeed = guideDiv.weightedTimeSpeed;
            }
        }
        myGroup.fleetGuideCruiseSpeed = guideSpeed;
        if (enemyGroup == null && myGroup.echelonFrameInitialized) {
            return;
        }

        // 2. Contact Development Gate + Unspotted Enemy Reserve Demand TSFC (C2-INV-33):
        //    Only inspect FoW-visible live enemy ships when scanning engine.getShips() (never leaking live hull/flux/attrition
        //    of unspotted ships!). Combine visible contacts with immutable pre-battle CombatFleetManager roster intel
        //    (static FleetMemberAPI specs, zero live ship health/flux/positions) + undeployed reserves.
        float visibleFieldEnemyTsf = 0f;
        if (engine != null && engine.getShips() != null) {
            int oppOwner = 1 - myGroup.side;
            List<ShipAPI> allShips = engine.getShips();
            for (int i = 0, n = allShips.size(); i < n; i++) {
                ShipAPI s = allShips.get(i);
                if (s == null || s.getOwner() != oppOwner || s.isFighter() || !s.isAlive() || s.isHulk()) continue;
                if (s.getParentStation() != null) continue;
                if (!isShipVisibleToSide(engine, myGroup.side, s)) continue;
                visibleFieldEnemyTsf += Math.max(0f, BattlefieldFirepowerEvaluator.computeEffectiveShipCombatPower(s));
            }
        }
        float rosterEnemyTsf = estimateSidePreBattleCombatStrength(engine, 1 - myGroup.side);
        float totalKnownEnemyTsf = Math.max(
                rosterEnemyTsf,
                Math.max(myGroup.totalEnemyStrength, visibleFieldEnemyTsf)
                        + Math.max(0f, myGroup.enemyUndeployedReserveTsf));
        float visibleEnemyTsf = 0f;
        int visibleEnemyHullCount = 0;
        boolean anyEnemyHeavyOrCarrierVisible = false;
        float minDistToMainBody = Float.MAX_VALUE;
        Vector2f mainAnchor = (guideDiv != null && guideDiv.centroid != null) ? guideDiv.centroid : myGroup.echelonAnchor;

        if (enemyGroup != null) {
            List<DivisionState> effEnemies = getEffectiveEnemyDivisions(engine, enemyGroup);
            float rawTotalEnemy = Math.max(0f, myGroup.enemyUndeployedReserveTsf);
            for (int i = 0, n = effEnemies.size(); i < n; i++) {
                DivisionState ed = effEnemies.get(i);
                if (ed == null || !ed.isCombatEffective()) continue;
                if (!isDivisionVisibleToSide(engine, myGroup.side, ed)) continue;
                float visTsf = getVisibleTsfPowerForSide(engine, myGroup.side, ed);
                rawTotalEnemy += visTsf;
                visibleEnemyTsf += visTsf;
                if (BattlefieldFirepowerEvaluator.isStationBastionDivision(ed)) {
                    anyEnemyHeavyOrCarrierVisible = true;
                } else {
                    for (int m = 0, mn = ed.members.size(); m < mn; m++) {
                        ShipAPI es = ed.members.get(m);
                        if (es == null || !es.isAlive() || es.isHulk() || es.isFighter() || !isShipVisibleToSide(engine, myGroup.side, es)) continue;
                        visibleEnemyHullCount++;
                        if (es.isCapital() || es.isCruiser() || es.isDestroyer() || es.getNumFighterBays() > 0) {
                            anyEnemyHeavyOrCarrierVisible = true;
                        }
                    }
                }
                Vector2f ePos = getVisibleCentroidOrNullForSide(engine, myGroup.side, ed);
                if (ePos != null && mainAnchor != null) {
                    float d = DivisionUiWidgets.distance(mainAnchor, ePos);
                    if (d < minDistToMainBody) minDistToMainBody = d;
                }
            }
            if (rawTotalEnemy > totalKnownEnemyTsf) {
                totalKnownEnemyTsf = rawTotalEnemy;
            }
        } else if (myGroup.primaryThreatEnemyDivision != null
                && isDivisionVisibleToSide(engine, myGroup.side, myGroup.primaryThreatEnemyDivision)) {
            DivisionState p = myGroup.primaryThreatEnemyDivision;
            visibleEnemyTsf = getVisibleTsfPowerForSide(engine, myGroup.side, p);
            if (p.archetype != null && (p.archetype.isHeavyLineArchetype() || p.archetype.isCarrierArchetype())) {
                anyEnemyHeavyOrCarrierVisible = true;
            }
            Vector2f ePos = getVisibleCentroidOrNullForSide(engine, myGroup.side, p);
            if (ePos != null && mainAnchor != null) {
                minDistToMainBody = DivisionUiWidgets.distance(mainAnchor, ePos);
            }
        }

        float friendlyRefTsf = Math.max(myGroup.totalFriendlyStrength, myGroup.otcTheaterFriendlyStrength);
        float expectedEnemyFloor = (totalKnownEnemyTsf > 1f) ? totalKnownEnemyTsf : Math.max(visibleEnemyTsf, friendlyRefTsf * 0.70f);
        float prevUnspottedDemand = myGroup.unspottedEnemyReserveDemandTsf;
        float computedUnspottedDemand = Math.max(0f, expectedEnemyFloor - visibleEnemyTsf);
        // When CombatFleetManager roster is absent (e.g. headless SimArena without FleetMemberAPI proxies),
        // preserve pre-contact unspotted demand until main-body contact develops so a single scout does not zero it out.
        if (rosterEnemyTsf <= 1f && !myGroup.mainBodyContactDeveloped && prevUnspottedDemand > computedUnspottedDemand) {
            myGroup.unspottedEnemyReserveDemandTsf = prevUnspottedDemand;
        } else {
            myGroup.unspottedEnemyReserveDemandTsf = computedUnspottedDemand;
        }

        if (myGroup.mainBodyContactDeveloped) {
            return;
        }
        float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        float mainGunHorizon = (guideDiv != null)
                ? Math.max(1550f * rScale, guideDiv.standoffRange * 1.45f)
                : (1850f * rScale);
        boolean significantVisibleShare = visibleEnemyHullCount >= 2
                || visibleEnemyTsf >= 18f
                || (totalKnownEnemyTsf > 0f && myGroup.unspottedEnemyReserveDemandTsf <= totalKnownEnemyTsf * 0.45f);
        if (isPursuitBattle(engine, myGroup)
                || isFullAssaultActive(engine, myGroup)
                || now >= 42f
                || anyEnemyHeavyOrCarrierVisible
                || significantVisibleShare
                || myGroup.fleetEngagementLevel >= 0.20f
                || myGroup.engagedMassFraction >= 0.18f
                || myGroup.mainEffortEngaged
                || minDistToMainBody <= mainGunHorizon) {
            if (visibleEnemyTsf > 0.5f || now >= 42f || myGroup.fleetEngagementLevel >= 0.20f) {
                myGroup.mainBodyContactDeveloped = true;
            }
        }
    }

    // Pre-allocated scratch buffers for zero-allocation 32x32 3-way TSFC Battle Zone field intersection
    private static final int MAX_BZ_DIVS = 32;
    private static final float[] SCRATCH_BZ_FX = new float[MAX_BZ_DIVS];
    private static final float[] SCRATCH_BZ_FY = new float[MAX_BZ_DIVS];
    private static final float[] SCRATCH_BZ_SPACE_R = new float[MAX_BZ_DIVS];
    private static final float[] SCRATCH_BZ_GUN_R = new float[MAX_BZ_DIVS];
    private static final float[] SCRATCH_BZ_TIME_R = new float[MAX_BZ_DIVS];
    private static final float[] SCRATCH_BZ_TSF = new float[MAX_BZ_DIVS];
    private static final float[] SCRATCH_BZ_ANVIL_W = new float[MAX_BZ_DIVS];
    private static final boolean[] SCRATCH_BZ_IS_ALLY = new boolean[MAX_BZ_DIVS];
    private static final boolean[] SCRATCH_BZ_IS_FAST = new boolean[MAX_BZ_DIVS];
    private static final boolean[] SCRATCH_BZ_NEEDS_SCREEN = new boolean[MAX_BZ_DIVS];
    private static final boolean[] SCRATCH_BZ_IS_FWD_SCREEN = new boolean[MAX_BZ_DIVS];

    private static final float[] SCRATCH_BZ_EX = new float[MAX_BZ_DIVS];
    private static final float[] SCRATCH_BZ_EY = new float[MAX_BZ_DIVS];
    private static final float[] SCRATCH_BZ_ESPACE_R = new float[MAX_BZ_DIVS];
    private static final float[] SCRATCH_BZ_EGUN_R = new float[MAX_BZ_DIVS];
    private static final float[] SCRATCH_BZ_ETSF = new float[MAX_BZ_DIVS];
    private static final float[] SCRATCH_BZ_ESEAM_W = new float[MAX_BZ_DIVS];
    private static final boolean[] SCRATCH_BZ_EFAST = new boolean[MAX_BZ_DIVS];

    private static final float[] SCRATCH_ROLE_ANVIL = new float[MAX_BZ_DIVS];
    private static final float[] SCRATCH_ROLE_RANGE = new float[MAX_BZ_DIVS];
    private static final float[] SCRATCH_ROLE_SPEED = new float[MAX_BZ_DIVS];
    private static final float[] SCRATCH_RECON_U = new float[DivisionModel.OtcBattleZone.MAX_RECON_NODES];
    private static final float[] SCRATCH_RECON_S = new float[DivisionModel.OtcBattleZone.MAX_RECON_NODES];
    private static final float[] SCRATCH_RECON_PX = new float[DivisionModel.OtcBattleZone.MAX_RECON_NODES];
    private static final float[] SCRATCH_RECON_PY = new float[DivisionModel.OtcBattleZone.MAX_RECON_NODES];
    private static final float[] SCRATCH_RECON_RAD = new float[DivisionModel.OtcBattleZone.MAX_RECON_NODES];

    /**
     * Authoritative predicate determining whether {@code d} belongs to the fleet's Forward Recon / Screening Blanket
     * ({@code VAN_RECON_SCREEN}).
     * <p>
     * Pre-contact: includes the ENTIRE blanket of scouting/screening light divisions (including {@code mainEffortDivision}
     * in an all-frigate/destroyer scouting force!), while strictly excluding heavy line divisions (Battleships,
     * Battlecruisers, Line Cruisers) on {@code CLOSE_ACTION} / {@code STANDOFF_ENGAGEMENT} whose {@code LineStation.VAN}
     * is a battleline depth rank rather than a recon screen.
     * In-contact: includes dedicated {@code SCREEN} / {@code TAKE_SCREENING_STATION} escorts and non-anvil light screens.
     */
    public static boolean isDivisionInForwardReconScreen(
            DivisionState d,
            BattleGroupState myGroup,
            float now) {
        if (d == null || !d.isCombatEffective() || d.centroid == null) return false;
        if (d.archetype != null && (d.archetype.isCarrierArchetype()
                || d.archetype == DivisionArchetype.SERVICE_GROUP)) {
            return false;
        }
        if (myGroup != null && d == myGroup.reserveDivision && !myGroup.reserveCommitted) {
            return false;
        }
        DivisionMissionType dMis = DivisionCommanderAI.resolveActiveMission(d, now);
        if (dMis == DivisionMissionType.RESERVE || dMis == DivisionMissionType.CARRIER_STANDOFF) {
            return false;
        }
        boolean isLightHull = d.archetype != null
                && (d.archetype.isFrigateArchetype() || d.archetype.isPhaseArchetype());
        boolean isDestroyer = d.archetype != null && d.archetype.isDestroyerArchetype();
        boolean isHeavyLine = d.isDurableLineAnvil()
                || (d.archetype != null && (d.archetype.isBattleshipArchetype()
                        || d.archetype == DivisionArchetype.BATTLECRUISER_DIVISION
                        || d.archetype == DivisionArchetype.CRUISER_DIVISION
                        || d.archetype.isMissileArchetype()));

        boolean preContact = (myGroup == null || !myGroup.mainBodyContactDeveloped);
        if (preContact) {
            if (dMis == DivisionMissionType.SCOUTING || dMis == DivisionMissionType.SCREEN) {
                return true;
            }
            if (isLightHull) {
                return true;
            }
            if (isDestroyer && (dMis == DivisionMissionType.ENVELOPMENT
                    || d.fleetRelativeRole == DivisionModel.FleetRelativeDivisionRole.LIGHT_SCREEN_RECON
                    || d.currentIntent == DivisionModel.DivisionIntentType.TAKE_AND_HOLD
                    || d.currentIntent == DivisionModel.DivisionIntentType.TAKE_SCREENING_STATION)) {
                return true;
            }
            // Never classify Battleships, Battlecruisers, or Line Cruisers on CLOSE_ACTION/STANDOFF as Recon Screen
            if (isHeavyLine) {
                return false;
            }
            return d.fleetRelativeRole == DivisionModel.FleetRelativeDivisionRole.LIGHT_SCREEN_RECON;
        }

        // Post-contact: only dedicated screen escorts or active light screen divisions belong to FORWARD SCREEN
        if (dMis == DivisionMissionType.SCREEN
                || d.currentIntent == DivisionModel.DivisionIntentType.TAKE_SCREENING_STATION) {
            return !isHeavyLine || dMis == DivisionMissionType.SCREEN;
        }
        return !isHeavyLine && d.fleetRelativeRole == DivisionModel.FleetRelativeDivisionRole.LIGHT_SCREEN_RECON;
    }

    private static float distSqPointToSegment(
            float px, float py, float ax, float ay, float bx, float by) {
        float vx = bx - ax;
        float vy = by - ay;
        float wx = px - ax;
        float wy = py - ay;
        float lenSq = vx * vx + vy * vy;
        if (lenSq <= 1e-4f) {
            return wx * wx + wy * wy;
        }
        float t = (wx * vx + wy * vy) / lenSq;
        if (t < 0f) t = 0f;
        else if (t > 1f) t = 1f;
        float dx = px - (ax + t * vx);
        float dy = py - (ay + t * vy);
        return dx * dx + dy * dy;
    }

    /**
     * Spec 01 C2-INV-19: Dynamically classifies each combat-effective division's tactical role relative to the
     * live deployed friendly (+ co-belligerent allied) fleet across relative Anvil durability, P70 gun reach,
     * and Time mobility — active symmetrically across Player, Allied AI, and Enemy OTCs.
     */
    public static void updateFleetRelativeDivisionRoles(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            float now) {
        if (myGroup == null || myGroup.divisions.isEmpty()) return;

        int surfCount = 0;
        float maxAnvil = 1f;
        BattleGroupState allyGroup = myGroup.coBelligerentAlliedGroup;
        for (int pass = 0; pass < 2; pass++) {
            BattleGroupState grp = (pass == 0) ? myGroup : allyGroup;
            if (grp == null || grp.divisions.isEmpty()) continue;
            for (int i = 0, n = grp.divisions.size(); i < n; i++) {
                DivisionState d = grp.divisions.get(i);
                if (d == null || !d.isCombatEffective()) continue;
                if (d.archetype != null && (d.archetype.isCarrierArchetype() || d.archetype == DivisionArchetype.SERVICE_GROUP)) {
                    if (pass == 0) {
                        d.fleetRelativeRole = DivisionModel.FleetRelativeDivisionRole.CARRIER_STRIKE_SUPPORT;
                    }
                    continue;
                }
                if (surfCount < MAX_BZ_DIVS) {
                    float anv = Math.max(1f, d.anvilDurability);
                    float rng = Math.max(450f, d.avgEngageRange > 250f ? d.avgEngageRange : d.standoffRange);
                    float spd = Math.max(30f, d.weightedTimeSpeed);
                    SCRATCH_ROLE_ANVIL[surfCount] = anv;
                    SCRATCH_ROLE_RANGE[surfCount] = rng;
                    SCRATCH_ROLE_SPEED[surfCount] = spd;
                    if (anv > maxAnvil) maxAnvil = anv;
                    surfCount++;
                }
            }
        }

        if (surfCount <= 0) return;
        java.util.Arrays.sort(SCRATCH_ROLE_ANVIL, 0, surfCount);
        java.util.Arrays.sort(SCRATCH_ROLE_RANGE, 0, surfCount);
        java.util.Arrays.sort(SCRATCH_ROLE_SPEED, 0, surfCount);

        float medianAnvil = SCRATCH_ROLE_ANVIL[surfCount / 2];
        float q25Anvil = SCRATCH_ROLE_ANVIL[Math.max(0, (surfCount - 1) / 4)];
        float medianRange = SCRATCH_ROLE_RANGE[surfCount / 2];
        float medianSpeed = SCRATCH_ROLE_SPEED[surfCount / 2];
        float guideSpd = (myGroup.fleetGuideCruiseSpeed > 20f) ? myGroup.fleetGuideCruiseSpeed : medianSpeed;

        for (int i = 0, n = myGroup.divisions.size(); i < n; i++) {
            DivisionState d = myGroup.divisions.get(i);
            if (d == null || !d.isCombatEffective()) continue;
            if (d.archetype != null && (d.archetype.isCarrierArchetype() || d.archetype == DivisionArchetype.SERVICE_GROUP)) {
                d.fleetRelativeRole = DivisionModel.FleetRelativeDivisionRole.CARRIER_STRIKE_SUPPORT;
                continue;
            }
            float anv = Math.max(1f, d.anvilDurability);
            float rng = Math.max(450f, d.avgEngageRange > 250f ? d.avgEngageRange : d.standoffRange);
            float spd = Math.max(30f, d.weightedTimeSpeed);
            boolean isMain = (d == myGroup.mainEffortDivision);
            boolean isGuidedMissile = (d.archetype != null && d.archetype.isMissileArchetype())
                    || d.primaryMissileLoadoutRatio >= 0.55f;
            boolean fasterThanCore = spd >= Math.min(medianSpeed * 1.06f, guideSpd * 1.18f);

            boolean isLongRangeBattlecruiserOrStandoff = !isMain && (isGuidedMissile
                    || (rng >= medianRange * 1.18f && d.standoffRange >= medianRange * 1.10f
                            && ((d.archetype != null && d.archetype == DivisionArchetype.BATTLECRUISER_DIVISION)
                                    || anv < maxAnvil * 0.85f)));

            boolean explicitLightScreen = d.archetype != null && d.archetype.isFrigateArchetype();

            if (isMain || (surfCount == 1)) {
                d.fleetRelativeRole = DivisionModel.FleetRelativeDivisionRole.HEAVY_LINE_ANVIL;
            } else if (isLongRangeBattlecruiserOrStandoff) {
                d.fleetRelativeRole = DivisionModel.FleetRelativeDivisionRole.LONG_RANGE_FIRE_SUPPORT;
            } else if (anv >= Math.max(medianAnvil * 1.35f, maxAnvil * 0.62f)) {
                d.fleetRelativeRole = DivisionModel.FleetRelativeDivisionRole.HEAVY_LINE_ANVIL;
            } else if (surfCount >= 3
                    && anv <= q25Anvil * 1.15f
                    && explicitLightScreen
                    && spd >= medianSpeed * 0.98f) {
                d.fleetRelativeRole = DivisionModel.FleetRelativeDivisionRole.LIGHT_SCREEN_RECON;
            } else if (fasterThanCore || d.isFastFlanker || rng <= medianRange * 1.05f) {
                d.fleetRelativeRole = DivisionModel.FleetRelativeDivisionRole.INNER_EXPLOITATION;
            } else {
                d.fleetRelativeRole = DivisionModel.FleetRelativeDivisionRole.HEAVY_LINE_ANVIL;
            }
        }
    }

    /**
     * Spec 01 C2-INV-18 & C2-INV-19: Evaluates the 3-way intersection of (Own + Co-Belligerent Allied) TSFC fields
     * against FoW-visible Enemy TSFC fields on a pre-allocated 32x32 grid (zero per-tick heap allocations, 100%
     * divorced from Fleet-Wide Formations / Echelons, active across Player, Allied AI, and Enemy OTCs).
     * Extracts organic Battle Zone lobes that spawn, warp, and dissolve dynamically as enemy clusters shift or collapse.
     */
    public static void updateOtcBattleZones(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup,
            float now) {
        if (myGroup == null || myGroup.battleZones == null) return;
        DivisionModel.OtcTsfcBattleZoneField field = myGroup.battleZoneField;

        DivisionModel.OtcBattleZone zVan = myGroup.battleZones[DivisionModel.OtcBattleZoneType.VAN_RECON_SCREEN.ordinal()];
        DivisionModel.OtcBattleZone zAnvil = myGroup.battleZones[DivisionModel.OtcBattleZoneType.CENTER_ANVIL.ordinal()];
        DivisionModel.OtcBattleZone zPort = myGroup.battleZones[DivisionModel.OtcBattleZoneType.PORT_WING_SECTOR.ordinal()];
        DivisionModel.OtcBattleZone zStbd = myGroup.battleZones[DivisionModel.OtcBattleZoneType.STARBOARD_WING_SECTOR.ordinal()];
        DivisionModel.OtcBattleZone zRear = myGroup.battleZones[DivisionModel.OtcBattleZoneType.REAR_SANCTUARY.ordinal()];
        DivisionModel.OtcBattleZone zKill = myGroup.battleZones[DivisionModel.OtcBattleZoneType.STRIKE_KILL_BOX.ordinal()];

        for (int i = 0; i < myGroup.battleZones.length; i++) {
            DivisionModel.OtcBattleZone z = myGroup.battleZones[i];
            z.active = false;
            z.peakIntensity = 0f;
            z.effectiveRadius = 0f;
            z.friendlyTsfSupply = 0f;
            z.alliedTsfSupply = 0f;
            z.hostileTsfDemand = 0f;
            z.spottedHostileTsfDemand = 0f;
            z.engagedFriendlyTsfNow = 0f;
            z.inboundFriendlyTsf15s = 0f;
            z.earliestReinforceEtaSec = -1f;
            z.timeHorizonEvaluated = false;
            z.scoutDirectVisionContact = false;
            z.isMainBodyPresent = false;
            z.hasRearLeeAssets = false;
            z.reconNodeCount = 0;
            z.reconSpanWidth = 0f;
            z.hasCarrierReconSupport = false;
            z.seamOpportunityScore = 0f;
            z.primaryEnemyInZone = null;
            z.focalRadius = 0f;
        }
        boolean canSnapshotHistory = enemyGroup != null
                && field != null
                && field.valid
                && field.lastHadEnemyGroup
                && now >= field.lastEvalTime + 0.08f;
        if (field != null) {
            if (canSnapshotHistory) {
                field.snapshotToHistory();
            } else if (enemyGroup == null) {
                field.clearHistory();
            }
            field.clear();
        }
        float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);

        // 1. Gather Own + Co-Belligerent Allied active divisions AND friendly station bastions (zero allocation into scratch buffers)
        int fCount = 0;
        float fWeightSum = 0f, fCogX = 0f, fCogY = 0f;
        float anvilWeightSum = 0f, anvilCogX = 0f, anvilCogY = 0f;
        int mainBodySurfaceCount = 0;
        float mainBodyWeightSum = 0f, mainBodyCogX = 0f, mainBodyCogY = 0f;
        boolean hasRearLeeAssets = false;
        boolean hasCarrierArmedRecon = false;
        float boxMinX = Float.MAX_VALUE, boxMinY = Float.MAX_VALUE;
        float boxMaxX = -Float.MAX_VALUE, boxMaxY = -Float.MAX_VALUE;

        BattleGroupState allyGroup = myGroup.coBelligerentAlliedGroup;
        for (int pass = 0; pass < 2; pass++) {
            BattleGroupState grp = (pass == 0) ? myGroup : allyGroup;
            if (grp == null) continue;
            boolean isAlly = (pass == 1);
            for (int i = 0, n = grp.divisions.size(); i < n && fCount < MAX_BZ_DIVS; i++) {
                DivisionState d = grp.divisions.get(i);
                if (d == null || !d.isCombatEffective() || d.centroid == null) continue;
                float cx = d.centroid.x;
                float cy = d.centroid.y;
                float tsf = Math.max(4f, d.getLiveTsfPower());
                float gunR = Math.max(650f * rScale, (d.avgEngageRange > 250f ? d.avgEngageRange : d.standoffRange) + d.spreadRadius * 0.45f);
                float spR = Math.max(700f * rScale, d.spaceDominatedRadius > 150f ? d.spaceDominatedRadius : gunR * 0.92f);
                float tmR = Math.max(950f * rScale, d.effectiveTimeRadius > 200f ? d.effectiveTimeRadius : d.weightedTimeSpeed * 11f * rScale);
                boolean isCarrier = d.archetype != null && d.archetype.isCarrierArchetype();
                boolean isService = d.archetype == DivisionArchetype.SERVICE_GROUP;
                boolean isCarrierOrStandoff = (d.archetype != null && (isCarrier || d.archetype.isMissileArchetype()))
                        || d.hasAdriftMember;
                float anvilW = d.isDurableLineAnvil() ? (tsf * 1.35f)
                        : (isCarrier ? (tsf * 0.20f) : (tsf * 0.75f));

                SCRATCH_BZ_FX[fCount] = cx;
                SCRATCH_BZ_FY[fCount] = cy;
                SCRATCH_BZ_GUN_R[fCount] = gunR;
                SCRATCH_BZ_SPACE_R[fCount] = spR;
                SCRATCH_BZ_TIME_R[fCount] = tmR;
                SCRATCH_BZ_TSF[fCount] = tsf;
                SCRATCH_BZ_ANVIL_W[fCount] = anvilW;
                SCRATCH_BZ_IS_ALLY[fCount] = isAlly;
                SCRATCH_BZ_IS_FAST[fCount] = d.isFastFlanker
                        || d.fleetRelativeRole == DivisionModel.FleetRelativeDivisionRole.INNER_EXPLOITATION
                        || d.fleetRelativeRole == DivisionModel.FleetRelativeDivisionRole.LIGHT_SCREEN_RECON;
                SCRATCH_BZ_NEEDS_SCREEN[fCount] = isCarrierOrStandoff;
                boolean isFwdRecon = !isAlly && isDivisionInForwardReconScreen(d, myGroup, now);
                SCRATCH_BZ_IS_FWD_SCREEN[fCount] = isFwdRecon;

                if (!isAlly) {
                    DivisionMissionType dMis = DivisionCommanderAI.resolveActiveMission(d, now);
                    if (isCarrier) {
                        hasRearLeeAssets = true;
                        if (dMis == DivisionMissionType.ARMED_RECONNAISSANCE
                                || DivisionCommanderAI.resolveActiveStrikeCraftMission(d, now)
                                        == PermanentDivisionManager.StrikeCraftMissionType.ARMED_RECONNAISSANCE) {
                            hasCarrierArmedRecon = true;
                        }
                    } else if (isService
                            || (d == myGroup.reserveDivision && !myGroup.reserveCommitted)
                            || dMis == DivisionMissionType.RESERVE
                            || d.currentIntent == DivisionModel.DivisionIntentType.HAUL_OUT_TO_VENT
                            || d.currentIntent == DivisionModel.DivisionIntentType.BREAK_OFF_AND_RETIRE
                            || d.isDurableLineAnvil()) {
                        hasRearLeeAssets = true;
                    }
                    if (!isCarrier && !isService && !isFwdRecon
                            && !(d == myGroup.reserveDivision && !myGroup.reserveCommitted)
                            && dMis != DivisionMissionType.RESERVE) {
                        mainBodySurfaceCount++;
                        mainBodyCogX += cx * anvilW;
                        mainBodyCogY += cy * anvilW;
                        mainBodyWeightSum += anvilW;
                    }
                }
                fCount++;

                fCogX += cx * tsf;
                fCogY += cy * tsf;
                fWeightSum += tsf;
                anvilCogX += cx * anvilW;
                anvilCogY += cy * anvilW;
                anvilWeightSum += anvilW;

                if (cx < boxMinX) boxMinX = cx;
                if (cx > boxMaxX) boxMaxX = cx;
                if (cy < boxMinY) boxMinY = cy;
                if (cy > boxMaxY) boxMaxY = cy;
            }
            // Spec 01 C2-INV-37: Include friendly/allied Station Bastions in Battle Zone supply & anvil anchor
            // (immobile: tmR = gunR so bastions never project fake mobile Time beyond weapon envelope).
            List<DivisionState> bastions = BattlefieldFirepowerEvaluator.syncAndGetStationBastionsForGroup(engine, grp);
            for (int bi = 0, bn = bastions.size(); bi < bn && fCount < MAX_BZ_DIVS; bi++) {
                DivisionState sb = bastions.get(bi);
                if (sb == null || !sb.isCombatEffective() || sb.centroid == null) continue;
                float cx = sb.centroid.x;
                float cy = sb.centroid.y;
                float tsf = Math.max(4f, sb.getLiveTsfPower());
                float gunR = Math.max(650f * rScale, (sb.avgEngageRange > 250f ? sb.avgEngageRange : sb.standoffRange) + sb.spreadRadius * 0.45f);
                float spR = Math.max(700f * rScale, sb.spaceDominatedRadius > 150f ? sb.spaceDominatedRadius : gunR * 0.92f);
                float anvilW = tsf * 1.45f;

                SCRATCH_BZ_FX[fCount] = cx;
                SCRATCH_BZ_FY[fCount] = cy;
                SCRATCH_BZ_GUN_R[fCount] = gunR;
                SCRATCH_BZ_SPACE_R[fCount] = spR;
                SCRATCH_BZ_TIME_R[fCount] = gunR;
                SCRATCH_BZ_TSF[fCount] = tsf;
                SCRATCH_BZ_ANVIL_W[fCount] = anvilW;
                SCRATCH_BZ_IS_ALLY[fCount] = isAlly;
                SCRATCH_BZ_IS_FAST[fCount] = false;
                SCRATCH_BZ_NEEDS_SCREEN[fCount] = false;
                SCRATCH_BZ_IS_FWD_SCREEN[fCount] = false;
                if (!isAlly) {
                    hasRearLeeAssets = true;
                    mainBodySurfaceCount++;
                    mainBodyCogX += cx * anvilW;
                    mainBodyCogY += cy * anvilW;
                    mainBodyWeightSum += anvilW;
                }
                fCount++;

                fCogX += cx * tsf;
                fCogY += cy * tsf;
                fWeightSum += tsf;
                anvilCogX += cx * anvilW;
                anvilCogY += cy * anvilW;
                anvilWeightSum += anvilW;

                if (cx < boxMinX) boxMinX = cx;
                if (cx > boxMaxX) boxMaxX = cx;
                if (cy < boxMinY) boxMinY = cy;
                if (cy > boxMaxY) boxMaxY = cy;
            }
        }
        if (fCount == 0) return;

        fCogX /= Math.max(1f, fWeightSum);
        fCogY /= Math.max(1f, fWeightSum);
        if (anvilWeightSum > 1f) {
            anvilCogX /= anvilWeightSum;
            anvilCogY /= anvilWeightSum;
        } else {
            anvilCogX = fCogX;
            anvilCogY = fCogY;
        }
        if (mainBodyWeightSum > 1f) {
            mainBodyCogX /= mainBodyWeightSum;
            mainBodyCogY /= mainBodyWeightSum;
        } else {
            mainBodyCogX = anvilCogX;
            mainBodyCogY = anvilCogY;
        }
        zAnvil.isMainBodyPresent = (mainBodySurfaceCount > 0);
        zRear.hasRearLeeAssets = hasRearLeeAssets;
        zVan.hasCarrierReconSupport = hasCarrierArmedRecon;

        // 2. Gather FoW-visible Enemy divisions (100% Fog-of-War symmetric; zero position leakage!)
        int eCount = 0;
        float eWeightSum = 0f, eCogX = 0f, eCogY = 0f;
        DivisionState bestCenterEnemy = null;
        float bestCenterEnemyTsf = 0f;
        if (enemyGroup != null) {
            List<DivisionState> effEnemies = getEffectiveEnemyDivisions(engine, enemyGroup);
            for (int i = 0, n = effEnemies.size(); i < n && eCount < MAX_BZ_DIVS; i++) {
                DivisionState ed = effEnemies.get(i);
                if (ed == null || !ed.isCombatEffective() || !isDivisionVisibleToSide(engine, myGroup.side, ed)) continue;
                Vector2f ep = getVisibleCentroidForSide(engine, myGroup.side, ed);
                if (ep == null) continue;
                float visTsf = Math.max(3f, getVisibleTsfPowerForSide(engine, myGroup.side, ed) * Math.max(0.30f, ed.combatThreatWeight));
                float eGunR = Math.max(650f * rScale, (ed.avgEngageRange > 250f ? ed.avgEngageRange : ed.standoffRange) + ed.spreadRadius * 0.45f);
                float eSpR = Math.max(700f * rScale, ed.spaceDominatedRadius > 150f ? ed.spaceDominatedRadius : eGunR * 0.92f);
                float seamW = 1.0f + (ed.isWeakPoint ? 0.45f : 0f) + Math.max(0f, 0.75f - ed.crossfireCordonIndex) * 0.40f;
                boolean eFast = ed.isFastFlanker
                        || (ed.archetype != null && (ed.archetype.isLightSkirmisherArchetype() || ed.archetype.isDestroyerArchetype()));

                SCRATCH_BZ_EX[eCount] = ep.x;
                SCRATCH_BZ_EY[eCount] = ep.y;
                SCRATCH_BZ_EGUN_R[eCount] = eGunR;
                SCRATCH_BZ_ESPACE_R[eCount] = eSpR;
                SCRATCH_BZ_ETSF[eCount] = visTsf;
                SCRATCH_BZ_ESEAM_W[eCount] = seamW;
                SCRATCH_BZ_EFAST[eCount] = eFast;
                eCount++;

                eCogX += ep.x * visTsf;
                eCogY += ep.y * visTsf;
                eWeightSum += visTsf;
                if (visTsf > bestCenterEnemyTsf) {
                    bestCenterEnemyTsf = visTsf;
                    bestCenterEnemy = ed;
                }
                if (ep.x < boxMinX) boxMinX = ep.x;
                if (ep.x > boxMaxX) boxMaxX = ep.x;
                if (ep.y < boxMinY) boxMinY = ep.y;
                if (ep.y > boxMaxY) boxMaxY = ep.y;
            }
        }

        // 3. Formation-Independent Operational Axis: [(Own + Allied) CoG -> Visible Enemy Main Body CoG],
        // preserving anti-scout-stabilized axis before main-body contact develops when unspotted reserves dominate.
        boolean bzLineFrame = myGroup.mainBodyContactDeveloped && myGroup.echelonFrameInitialized;
        float ax = 0f;
        float ay = (myGroup.side == 0) ? 1f : -1f;
        if (eWeightSum > 1f) {
            eCogX /= eWeightSum;
            eCogY /= eWeightSum;
        }
        if (!myGroup.mainBodyContactDeveloped && myGroup.echelonFrameInitialized
                && myGroup.unspottedEnemyReserveDemandTsf > eWeightSum) {
            ax = myGroup.echelonAxisX;
            ay = myGroup.echelonAxisY;
        } else if (eCount > 0 && eWeightSum > 1f) {
            // Spec 01 C2-INV-21: after contact, measure from the battle-line anchor (kept on our side of the enemy) rather
            // than the anvil CoG, which sits inside the enemy once the line wraps around it.
            float axOrgX = bzLineFrame ? myGroup.echelonAnchor.x : anvilCogX;
            float axOrgY = bzLineFrame ? myGroup.echelonAnchor.y : anvilCogY;
            float dx = eCogX - axOrgX;
            float dy = eCogY - axOrgY;
            float dLen = (float) Math.sqrt(dx * dx + dy * dy);
            if (dLen > 80f) {
                ax = dx / dLen;
                ay = dy / dLen;
            } else if (bzLineFrame && myGroup.battleZoneAxisInitialized) {
                ax = myGroup.battleZoneAxisX;
                ay = myGroup.battleZoneAxisY;
            }
        } else if (myGroup.echelonFrameInitialized) {
            ax = myGroup.echelonAxisX;
            ay = myGroup.echelonAxisY;
        }
        // Spec 01 C2-INV-21: the post-contact frame turns at most 25 deg/s, so it never flips on a wrapped fleet.
        // (Time going backwards or a stale frame >3s old snaps instead, as in isolated scenario re-evaluations.)
        if (bzLineFrame && myGroup.battleZoneAxisInitialized) {
            float bzDt = now - myGroup.battleZoneAxisLastTime;
            if (bzDt > 0.001f && bzDt <= 3.0f) {
                float curDeg = CombatPhysicsProfile.fastAtan2Deg(myGroup.battleZoneAxisY, myGroup.battleZoneAxisX);
                float desDeg = CombatPhysicsProfile.fastAtan2Deg(ay, ax);
                float diff = desDeg - curDeg;
                while (diff > 180f) diff -= 360f;
                while (diff < -180f) diff += 360f;
                float maxStep = 25.0f * bzDt;
                float nextDeg = curDeg + Math.max(-maxStep, Math.min(maxStep, diff));
                ax = CombatPhysicsProfile.fastCosDeg(nextDeg);
                ay = CombatPhysicsProfile.fastSinDeg(nextDeg);
            } else if (bzDt <= 0.001f && bzDt > -0.001f) {
                ax = myGroup.battleZoneAxisX;
                ay = myGroup.battleZoneAxisY;
            }
        }
        // Hemisphere-stabilize battleZoneAxis against sideways 70..90 deg flips when enemy remnants split left/right
        // along the far map edge (prevents far-edge enemies from projecting behind s < -420 as a phantom "REAR SECTOR").
        if (!isPursuitBattle(engine, myGroup) && eCount > 0 && eWeightSum > 1f) {
            float fwdY = getBattleGroupForwardDirY(myGroup);
            float refOy = myGroup.echelonFrameInitialized ? myGroup.echelonAnchor.y : anvilCogY;
            if ((eCogY - refOy) * fwdY >= -600f * rScale) {
                float fwdDeg = CombatPhysicsProfile.fastAtan2Deg(fwdY, 0f);
                float curDeg = CombatPhysicsProfile.fastAtan2Deg(ay, ax);
                float tilt = curDeg - fwdDeg;
                while (tilt > 180f) tilt -= 360f;
                while (tilt < -180f) tilt += 360f;
                float maxBzTilt = 52.0f;
                if (Math.abs(tilt) > maxBzTilt) {
                    float clampedDeg = fwdDeg + Math.signum(tilt) * maxBzTilt;
                    ax = CombatPhysicsProfile.fastCosDeg(clampedDeg);
                    ay = CombatPhysicsProfile.fastSinDeg(clampedDeg);
                }
            }
        }
        myGroup.battleZoneAxisX = ax;
        myGroup.battleZoneAxisY = ay;
        myGroup.battleZoneAxisInitialized = true;
        myGroup.battleZoneAxisLastTime = now;
        // Convention matching 2D echelon frame: px = ay, py = -ax -> u < 0 is Port (left), u > 0 is Starboard (right)
        float px = ay;
        float py = -ax;
        float ox = myGroup.echelonFrameInitialized ? myGroup.echelonAnchor.x : anvilCogX;
        float oy = myGroup.echelonFrameInitialized ? myGroup.echelonAnchor.y : anvilCogY;
        // Spec 01 C2-INV-21: one centreline for every port/starboard decision after contact (anchor -> enemy CoG).
        float latOx = bzLineFrame ? ox : anvilCogX;
        float latOy = bzLineFrame ? oy : anvilCogY;

        // Build ordered port-to-starboard Recon Screen Blanket across ALL active forward-recon divisions
        // (zero-allocation primitive sort so the entire scouting blanket resolves as one unified frontier rather than
        // snapping onto whichever single frigate happens to be foremost or nearest a grid sample).
        boolean preContactPlumes = !myGroup.mainBodyContactDeveloped;
        int reconCount = 0;
        if (preContactPlumes) {
            for (int fi = 0; fi < fCount && reconCount < DivisionModel.OtcBattleZone.MAX_RECON_NODES; fi++) {
                if (!SCRATCH_BZ_IS_FWD_SCREEN[fi]) continue;
                float rx = SCRATCH_BZ_FX[fi];
                float ry = SCRATCH_BZ_FY[fi];
                float ru = (rx - latOx) * px + (ry - latOy) * py;
                float rs = (rx - latOx) * ax + (ry - latOy) * ay;
                float rRad = Math.max(960f * rScale, SCRATCH_BZ_GUN_R[fi] * 1.18f);
                zVan.reconNodeX[reconCount] = rx;
                zVan.reconNodeY[reconCount] = ry;
                zVan.reconNodeRadius[reconCount] = rRad;
                SCRATCH_RECON_U[reconCount] = ru;
                SCRATCH_RECON_S[reconCount] = rs;
                reconCount++;
            }
            // Insertion-sort recon nodes port-to-starboard (u ascending)
            for (int i = 1; i < reconCount; i++) {
                float ku = SCRATCH_RECON_U[i];
                float ks = SCRATCH_RECON_S[i];
                float kx = zVan.reconNodeX[i];
                float ky = zVan.reconNodeY[i];
                float kr = zVan.reconNodeRadius[i];
                int j = i - 1;
                while (j >= 0 && SCRATCH_RECON_U[j] > ku) {
                    SCRATCH_RECON_U[j + 1] = SCRATCH_RECON_U[j];
                    SCRATCH_RECON_S[j + 1] = SCRATCH_RECON_S[j];
                    zVan.reconNodeX[j + 1] = zVan.reconNodeX[j];
                    zVan.reconNodeY[j + 1] = zVan.reconNodeY[j];
                    zVan.reconNodeRadius[j + 1] = zVan.reconNodeRadius[j];
                    j--;
                }
                SCRATCH_RECON_U[j + 1] = ku;
                SCRATCH_RECON_S[j + 1] = ks;
                zVan.reconNodeX[j + 1] = kx;
                zVan.reconNodeY[j + 1] = ky;
                zVan.reconNodeRadius[j + 1] = kr;
            }
            zVan.reconNodeCount = reconCount;
            if (reconCount >= 2) {
                zVan.reconSpanWidth = Math.max(0f, SCRATCH_RECON_U[reconCount - 1] - SCRATCH_RECON_U[0]);
            } else if (reconCount == 1) {
                zVan.reconSpanWidth = zVan.reconNodeRadius[0] * 1.4f;
            }
            float fwdProj = 360f * rScale;
            for (int ri = 0; ri < reconCount; ri++) {
                SCRATCH_RECON_PX[ri] = zVan.reconNodeX[ri] + ax * fwdProj;
                SCRATCH_RECON_PY[ri] = zVan.reconNodeY[ri] + ay * fwdProj;
                SCRATCH_RECON_RAD[ri] = zVan.reconNodeRadius[ri];
            }
        }
        // Enemy body lateral reach on each side of the centreline (significant visible enemy divisions only).
        float enemyHalfPort = 400f * rScale;
        float enemyHalfStbd = 400f * rScale;
        if (bzLineFrame && eCount > 0) {
            float maxETsf = 0f;
            for (int ei = 0; ei < eCount; ei++) {
                if (SCRATCH_BZ_ETSF[ei] > maxETsf) maxETsf = SCRATCH_BZ_ETSF[ei];
            }
            for (int ei = 0; ei < eCount; ei++) {
                if (SCRATCH_BZ_ETSF[ei] < maxETsf * 0.12f) continue;
                float eu = (SCRATCH_BZ_EX[ei] - latOx) * px + (SCRATCH_BZ_EY[ei] - latOy) * py;
                if (-eu > enemyHalfPort) enemyHalfPort = -eu;
                if (eu > enemyHalfStbd) enemyHalfStbd = eu;
            }
            enemyHalfPort += 250f * rScale;
            enemyHalfStbd += 250f * rScale;
        }

        float pad = 2150f * rScale;
        boxMinX -= pad;
        boxMaxX += pad;
        boxMinY -= pad;
        boxMaxY += pad;
        // Include forward recon space when pre-contact
        if (!myGroup.mainBodyContactDeveloped) {
            float fwdTipX = anvilCogX + ax * 2800f * rScale;
            float fwdTipY = anvilCogY + ay * 2800f * rScale;
            float rearTipX = anvilCogX - ax * 2200f * rScale;
            float rearTipY = anvilCogY - ay * 2200f * rScale;
            boxMinX = Math.min(boxMinX, Math.min(fwdTipX, rearTipX) - 1400f * rScale);
            boxMaxX = Math.max(boxMaxX, Math.max(fwdTipX, rearTipX) + 1400f * rScale);
            boxMinY = Math.min(boxMinY, Math.min(fwdTipY, rearTipY) - 1400f * rScale);
            boxMaxY = Math.max(boxMaxY, Math.max(fwdTipY, rearTipY) + 1400f * rScale);
        }
        if (engine != null && engine.getMapWidth() > 1000f && engine.getMapHeight() > 1000f) {
            float halfW = engine.getMapWidth() * 0.5f - 180f;
            float halfH = engine.getMapHeight() * 0.5f - 180f;
            boxMinX = Math.max(-halfW, boxMinX);
            boxMaxX = Math.min(halfW, Math.max(boxMinX + 1600f, boxMaxX));
            boxMinY = Math.max(-halfH, boxMinY);
            boxMaxY = Math.min(halfH, Math.max(boxMinY + 1600f, boxMaxY));
        }

        // 4. Identify dynamic STRIKE_KILL_BOX ("KILLZONE") focal target strictly from OTC multi-division synchronized
        //    strikes (StrikePlan or Stage-2 sprung Feigned Retreat trap), using smoothed anchor coordinates so the
        //    Killzone never hops across routine solo-carrier sorties or snaps 600u on single-ship FoW flickers.
        DivisionState killBoxTarget = null;
        Vector2f lockedKbAnchor = null;
        if (myGroup.strikePlan != null && myGroup.strikePlan.target != null
                && myGroup.strikePlan.target.isCombatEffective()
                && isDivisionVisibleToSide(engine, myGroup.side, myGroup.strikePlan.target)) {
            killBoxTarget = myGroup.strikePlan.target;
            Vector2f rawKb = getVisibleCentroidForSide(engine, myGroup.side, killBoxTarget);
            if (rawKb != null) {
                myGroup.strikePlan.updateSmoothedAnchor(rawKb);
            }
            if (myGroup.strikePlan.anchorInitialized) {
                lockedKbAnchor = myGroup.strikePlan.anchorPos;
            }
        } else if (myGroup.fleetFeignedRetreatActive
                && myGroup.fleetFeignedRetreatStage == 2
                && myGroup.feignedRetreatTargetEnemy != null
                && myGroup.feignedRetreatTargetEnemy.isCombatEffective()
                && isDivisionVisibleToSide(engine, myGroup.side, myGroup.feignedRetreatTargetEnemy)) {
            killBoxTarget = myGroup.feignedRetreatTargetEnemy;
        }
        if (killBoxTarget != null) {
            Vector2f kbPos = lockedKbAnchor != null
                    ? lockedKbAnchor
                    : getVisibleCentroidForSide(engine, myGroup.side, killBoxTarget);
            if (kbPos != null) {
                float kbRad = Math.max(620f * rScale, killBoxTarget.spreadRadius + 380f * rScale);
                zKill.active = true;
                zKill.center.set(kbPos);
                zKill.peakPoint.set(kbPos);
                zKill.peakIntensity = 0.92f;
                zKill.focalRadius = kbRad;
                zKill.effectiveRadius = kbRad;
                zKill.primaryEnemyInZone = killBoxTarget;
                zKill.hostileTsfDemand = getVisibleTsfPowerForSide(engine, myGroup.side, killBoxTarget)
                        * Math.max(0.4f, killBoxTarget.combatThreatWeight);
            }
        }

        // 5. Evaluate 32x32 3-Way (Own + Allied) ∩ Enemy TSFC Scalar Field Grid (with temporal bounding-box & channel EMA
        //    so FoW flickers never snap grid cells or pop isobar contours, while immediate enemy-dissolution clears cleanly!)
        final int N = DivisionModel.OtcTsfcBattleZoneField.GRID_N;
        boolean blendHistory = canSnapshotHistory
                && field != null
                && field.hasHistory
                && (now - field.prevEvalTime) >= 0.08f
                && (now - field.prevEvalTime) <= 3.0f
                && (eCount > 0 || !myGroup.mainBodyContactDeveloped);
        if (!blendHistory && field != null && eCount == 0) {
            field.clearHistory();
        }
        if (blendHistory) {
            float prevMaxX = field.prevMinX + field.prevStepX * (N - 1);
            float prevMaxY = field.prevMinY + field.prevStepY * (N - 1);
            if (Math.abs(boxMinX - field.prevMinX) < 3600f && Math.abs(boxMaxX - prevMaxX) < 3600f
                    && Math.abs(boxMinY - field.prevMinY) < 3600f && Math.abs(boxMaxY - prevMaxY) < 3600f) {
                boxMinX = field.prevMinX + (boxMinX - field.prevMinX) * 0.34f;
                boxMaxX = prevMaxX + (boxMaxX - prevMaxX) * 0.34f;
                boxMinY = field.prevMinY + (boxMinY - field.prevMinY) * 0.34f;
                boxMaxY = prevMaxY + (boxMaxY - prevMaxY) * 0.34f;
            }
        }
        float spanX = Math.max(1600f, boxMaxX - boxMinX);
        float spanY = Math.max(1600f, boxMaxY - boxMinY);
        float stepX = spanX / (N - 1);
        float stepY = spanY / (N - 1);
        if (field != null) {
            field.minX = boxMinX;
            field.minY = boxMinY;
            field.stepX = stepX;
            field.stepY = stepY;
            field.lastEvalTime = now;
            field.lastHadEnemyGroup = (enemyGroup != null);
            field.valid = true;
        }

        float normTsfRef = Math.max(24f, (fWeightSum + eWeightSum) * 0.24f);
        float hwPlume = Math.max(900f * rScale, myGroup.echelonHalfWidth > 400f ? myGroup.echelonHalfWidth : 1650f * rScale);
        float reconBridgeMaxDistSq = (6400f * rScale) * (6400f * rScale);
        float reconBridgeRad = 920f * rScale;

        float maxClash = 0f, maxPort = 0f, maxStbd = 0f, maxScreen = 0f, maxSanc = 0f;
        Vector2f gatePos = myGroup.enemySpawnGateCenter;
        float gateHw = Math.max(400f, myGroup.enemySpawnCorridorHalfWidth);
        float gateDepth = Math.max(400f, myGroup.enemySpawnCorridorDepth);
        float gateHazardScale = Math.max(0f, myGroup.enemyReinforcementHazard);

        for (int gy = 0; gy < N; gy++) {
            float wy = boxMinY + gy * stepY;
            int rowOff = gy * N;
            for (int gx = 0; gx < N; gx++) {
                float wx = boxMinX + gx * stepX;
                int idx = rowOff + gx;

                // Own + Allied TSFC field superposition at (wx, wy)
                float ownSpaceFp = 0f;
                float allySpaceFp = 0f;
                float ownFastTimeReach = 0f;
                float anvilLee = 0f;
                float screenAssetPull = 0f;
                float fwdUnitEnvelope = 0f;

                for (int fi = 0; fi < fCount; fi++) {
                    float dx = wx - SCRATCH_BZ_FX[fi];
                    float dy = wy - SCRATCH_BZ_FY[fi];
                    float d2 = dx * dx + dy * dy;
                    float gunR = SCRATCH_BZ_GUN_R[fi];
                    float reachLim = gunR * 1.48f;
                    if (d2 < reachLim * reachLim) {
                        float dist = (float) Math.sqrt(d2);
                        float wGun = Math.max(0f, 1.0f - dist / reachLim);
                        // Peak projection near optimal weapon standoff band (0.55..1.05 * gunR)
                        float bandBoost = 1.0f - 0.35f * Math.abs(dist - gunR * 0.72f) / Math.max(300f, gunR);
                        float contrib = SCRATCH_BZ_TSF[fi] * wGun * Math.max(0.55f, bandBoost);
                        if (SCRATCH_BZ_IS_ALLY[fi]) {
                            allySpaceFp += contrib;
                        } else {
                            ownSpaceFp += contrib;
                        }
                    }
                    float tmLim = SCRATCH_BZ_TIME_R[fi] * 1.65f;
                    if (!SCRATCH_BZ_IS_ALLY[fi] && SCRATCH_BZ_IS_FAST[fi] && d2 < tmLim * tmLim) {
                        float dist = (float) Math.sqrt(d2);
                        ownFastTimeReach += SCRATCH_BZ_TSF[fi] * Math.max(0f, 1.0f - dist / tmLim);
                    }
                    // Rear wind-shadow lee behind durable friendly + allied anvils (clear of stern collision footprint: s < -380u)
                    if (hasRearLeeAssets) {
                        float sFromAnvil = dx * ax + dy * ay;
                        float uFromAnvil = dx * px + dy * py;
                        float leeDepth = 2150f * rScale;
                        float leeWidth = 1450f * rScale;
                        if (sFromAnvil < -380f * rScale && sFromAnvil > -leeDepth && Math.abs(uFromAnvil) < leeWidth) {
                            float ds = (-sFromAnvil - 860f * rScale) / (leeDepth * 0.56f);
                            float du = uFromAnvil / leeWidth;
                            float leeKernel = Math.max(0f, 1.0f - 0.65f * ds * ds - 0.85f * du * du);
                            anvilLee += SCRATCH_BZ_ANVIL_W[fi] * leeKernel;
                        }
                    }
                    // Forward screen chord ahead of carriers / missile standoffs / adrift capitals
                    if (SCRATCH_BZ_NEEDS_SCREEN[fi]) {
                        float sAhead = dx * ax + dy * ay;
                        float uFromAnvil = dx * px + dy * py;
                        if (sAhead > 180f * rScale && sAhead < 1450f * rScale && Math.abs(uFromAnvil) < 1250f * rScale) {
                            float ks = 1.0f - Math.abs(sAhead - 720f * rScale) / (760f * rScale);
                            float ku = 1.0f - Math.abs(uFromAnvil) / (1250f * rScale);
                            if (ks > 0f && ku > 0f) {
                                screenAssetPull += SCRATCH_BZ_TSF[fi] * ks * ku;
                            }
                        }
                    }
                }

                // Pre-contact cohesive Recon Screen Blanket across ALL scouting/screening divisions:
                // connects adjacent recon nodes within <= 6,400u into ONE sweeping frontier ribbon so the entire
                // blanket of divisions scouting resolves as a unified Recon Screen instead of disconnected dots!
                if (preContactPlumes && reconCount > 0) {
                    for (int ri = 0; ri < reconCount; ri++) {
                        float fdx = wx - SCRATCH_RECON_PX[ri];
                        float fdy = wy - SCRATCH_RECON_PY[ri];
                        float fd2 = fdx * fdx + fdy * fdy;
                        float rRad = SCRATCH_RECON_RAD[ri];
                        if (fd2 < rRad * rRad) {
                            float fd = (float) Math.sqrt(fd2);
                            float v = 0.72f * (1.0f - fd / rRad);
                            if (v > fwdUnitEnvelope) fwdUnitEnvelope = v;
                        }
                        if (ri + 1 < reconCount) {
                            float bx = SCRATCH_RECON_PX[ri + 1] - SCRATCH_RECON_PX[ri];
                            float by = SCRATCH_RECON_PY[ri + 1] - SCRATCH_RECON_PY[ri];
                            float spanSq = bx * bx + by * by;
                            if (spanSq <= reconBridgeMaxDistSq) {
                                float segD2 = distSqPointToSegment(
                                        wx, wy,
                                        SCRATCH_RECON_PX[ri], SCRATCH_RECON_PY[ri],
                                        SCRATCH_RECON_PX[ri + 1], SCRATCH_RECON_PY[ri + 1]);
                                if (segD2 < reconBridgeRad * reconBridgeRad) {
                                    float segD = (float) Math.sqrt(segD2);
                                    float spanFade = 1.0f - 0.18f * (float) Math.sqrt(spanSq / reconBridgeMaxDistSq);
                                    float v = 0.62f * spanFade * (1.0f - segD / reconBridgeRad);
                                    if (v > fwdUnitEnvelope) fwdUnitEnvelope = v;
                                }
                            }
                        }
                    }
                } else if (preContactPlumes && hasCarrierArmedRecon) {
                    // Carrier-only Armed Recon frontier ahead of the task force when zero surface scouts exist
                    float sCar = (wx - anvilCogX) * ax + (wy - anvilCogY) * ay;
                    float uCar = (wx - anvilCogX) * px + (wy - anvilCogY) * py;
                    float ks = 1.0f - Math.abs(sCar - 1450f * rScale) / (950f * rScale);
                    float ku = 1.0f - Math.abs(uCar) / Math.max(1200f * rScale, hwPlume * 0.95f);
                    if (ks > 0f && ku > 0f) {
                        fwdUnitEnvelope = 0.56f * ks * ku;
                    }
                }

                // FoW-visible Enemy TSFC field superposition at (wx, wy)
                float enemySpaceFp = 0f;
                float enemyCrossfireOverlap = 0f;
                float enemyPortShoulder = 0f;
                float enemyStbdShoulder = 0f;
                float enemyFastThreat = 0f;
                int enemiesCoveringCell = 0;

                for (int ei = 0; ei < eCount; ei++) {
                    float edx = wx - SCRATCH_BZ_EX[ei];
                    float edy = wy - SCRATCH_BZ_EY[ei];
                    float ed2 = edx * edx + edy * edy;
                    float eGunR = SCRATCH_BZ_EGUN_R[ei];
                    float eLim = eGunR * 1.42f;
                    if (ed2 < eLim * eLim) {
                        float eDist = (float) Math.sqrt(ed2);
                        float wE = Math.max(0f, 1.0f - eDist / eLim);
                        float eContrib = SCRATCH_BZ_ETSF[ei] * wE;
                        enemySpaceFp += eContrib;
                        if (wE > 0.22f) {
                            enemiesCoveringCell++;
                        }
                        // Tactical weapon-reach Exploitation Seam Ring (400u .. 1,520u * rScale around REAL enemy cluster!)
                        float minSeamR = 360f * rScale;
                        float maxSeamR = Math.min(1580f * rScale, eGunR * 1.26f);
                        if (eDist >= minSeamR && eDist <= maxSeamR) {
                            float optR = 0.5f * (minSeamR + maxSeamR);
                            float halfBand = Math.max(260f, 0.52f * (maxSeamR - minSeamR));
                            float ringK = Math.max(0f, 1.0f - Math.abs(eDist - optR) / halfBand);
                            // Project relative to threat axis: lateral shoulder (|u_e|) + rear/beam bonus
                            float uRelE = (edx * px + edy * py) / Math.max(200f, eDist);
                            float sRelE = (edx * ax + edy * ay) / Math.max(200f, eDist);
                            // Avoid pure head-on frontal nose (sRelE < -0.78 && |uRelE| < 0.45); reward beam & rear quarter!
                            float flankAspect = Math.abs(uRelE) + Math.max(0f, sRelE + 0.25f) * 0.45f;
                            if (flankAspect > 0.42f && ringK > 0f) {
                                float seamMag = SCRATCH_BZ_ETSF[ei] * SCRATCH_BZ_ESEAM_W[ei] * ringK * Math.min(1.25f, flankAspect);
                                // Classify Port vs Starboard relative to overall operational frame & local enemy shoulder
                                float globalU = (wx - latOx) * px + (wy - latOy) * py;
                                if (bzLineFrame) {
                                    // Spec 01 C2-INV-21: side-locked to the centreline, outer shoulders only, weighted
                                    // toward the enemy body's lateral extremities so port and starboard can never cross.
                                    if (globalU < 0f && uRelE <= 0.15f) {
                                        float outer = Math.min(1f, -globalU / Math.max(300f, enemyHalfPort));
                                        enemyPortShoulder += seamMag * (0.45f + 0.55f * outer);
                                    } else if (globalU > 0f && uRelE >= -0.15f) {
                                        float outer = Math.min(1f, globalU / Math.max(300f, enemyHalfStbd));
                                        enemyStbdShoulder += seamMag * (0.45f + 0.55f * outer);
                                    }
                                } else {
                                    if (uRelE < -0.18f || (uRelE <= 0.15f && globalU < -120f)) {
                                        enemyPortShoulder += seamMag;
                                    }
                                    if (uRelE > 0.18f || (uRelE >= -0.15f && globalU > 120f)) {
                                        enemyStbdShoulder += seamMag;
                                    }
                                }
                            }
                        }
                    }
                    float fastLim = 2400f * rScale;
                    if (SCRATCH_BZ_EFAST[ei] && ed2 < fastLim * fastLim) {
                        float eDist = (float) Math.sqrt(ed2);
                        enemyFastThreat += SCRATCH_BZ_ETSF[ei] * Math.max(0f, 1.0f - eDist / fastLim);
                    }
                }
                if (enemiesCoveringCell >= 2) {
                    enemyCrossfireOverlap = Math.min(0.68f, (enemiesCoveringCell - 1) * 0.26f);
                }

                // Inline enemy spawn-corridor hazard penalty (avoids allocations)
                float gatePenalty = 0f;
                if (gateHazardScale > 0.05f && gatePos != null) {
                    float gdx = Math.abs(wx - gatePos.x);
                    float gdy = Math.abs(wy - gatePos.y);
                    if (gdx < gateHw && gdy < gateDepth) {
                        gatePenalty = gateHazardScale * (1.0f - gdx / gateHw) * (1.0f - gdy / gateDepth);
                    }
                }

                float combinedFriendFp = ownSpaceFp + allySpaceFp;
                float sMain = (wx - mainBodyCogX) * ax + (wy - mainBodyCogY) * ay;
                float uMain = (wx - mainBodyCogX) * px + (wy - mainBodyCogY) * py;

                // Channel 1: Clash / Anvil Front = sqrt((Own + Allied) * Enemy)
                // Pre-contact: only project an advancing Main Body envelope when non-recon main-body surface divisions
                // actually exist (never fabricate a fake "CENTER LINE" battleline blob in an all-frigate scout sweep!).
                float clashVal = 0f;
                if (eCount > 0 && combinedFriendFp > 0.5f && enemySpaceFp > 0.5f) {
                    clashVal = (float) Math.sqrt(combinedFriendFp * enemySpaceFp) / normTsfRef;
                    clashVal *= (1.0f - 0.42f * gatePenalty);
                }
                if (preContactPlumes && mainBodySurfaceCount > 0) {
                    float ks = 1.0f - Math.abs(sMain - 140f * rScale) / (860f * rScale);
                    float ku = 1.0f - Math.abs(uMain) / Math.max(680f * rScale, hwPlume * 0.62f);
                    if (ks > 0f && ku > 0f) {
                        clashVal = Math.max(clashVal, 0.68f * ks * ku);
                    }
                }
                clashVal = Math.max(0f, Math.min(1f, clashVal));

                // Channel 2 & 3: Port / Starboard Exploitation Seam Lobes (Time_own ∩ Enemy_Shoulder \ Cordon \ Allied_Saturation)
                // Strictly driven by real visible enemy shoulders (zero phantom empty-space wing smudges in pure FoW!).
                float timeAccess = Math.min(1.25f, 0.42f + (ownFastTimeReach + ownSpaceFp * 0.32f) / normTsfRef);
                float allySatDiscount = 1.0f / (1.0f + (allySpaceFp / Math.max(12f, normTsfRef)) * 1.65f);
                float seamOverlap = enemyCrossfireOverlap;
                if (bzLineFrame) {
                    float cellU = (wx - latOx) * px + (wy - latOy) * py;
                    if (cellU < -enemyHalfPort || cellU > enemyHalfStbd) {
                        // Spec 01 C2-INV-21: beyond the enemy body's lateral edge a contested flank stays a real flank.
                        seamOverlap = Math.min(0.30f, seamOverlap);
                    }
                }
                float cordonKeep = (1.0f - seamOverlap) * (1.0f - 0.65f * gatePenalty);

                float portVal = 0f;
                float stbdVal = 0f;
                if (enemyPortShoulder > 0.5f) {
                    portVal = (enemyPortShoulder / normTsfRef) * timeAccess * cordonKeep * allySatDiscount;
                }
                if (enemyStbdShoulder > 0.5f) {
                    stbdVal = (enemyStbdShoulder / normTsfRef) * timeAccess * cordonKeep * allySatDiscount;
                }
                portVal = Math.max(0f, Math.min(1f, portVal));
                stbdVal = Math.max(0f, Math.min(1f, stbdVal));

                // Channel 4: Forward Screen / Interdiction Lens (threat chord into Carriers/Adrift) OR live pre-contact Recon Blanket
                float screenVal = 0f;
                if (screenAssetPull > 0.5f && enemyFastThreat > 0.5f) {
                    screenVal = ((float) Math.sqrt(screenAssetPull * enemyFastThreat) / (normTsfRef * 0.72f));
                }
                if (preContactPlumes && fwdUnitEnvelope > 0.01f) {
                    screenVal = Math.max(screenVal, fwdUnitEnvelope);
                }
                screenVal = Math.max(0f, Math.min(1f, screenVal));

                // Channel 5: Sanctuary / Wind-Shadow Lee behind (Own + Allied) Anvils where Anvil hulls occlude Enemy fire
                float sancVal = 0f;
                if (hasRearLeeAssets && anvilLee > 0.5f) {
                    float leeShielding = 1.0f / (1.0f + anvilLee / Math.max(10f, normTsfRef * 0.50f));
                    float occludedEnemyFp = enemySpaceFp * leeShielding;
                    float rawLee = (anvilLee * 1.15f + combinedFriendFp * 0.25f - occludedEnemyFp * 1.55f) / (normTsfRef * 0.95f);
                    if (rawLee > 0f) {
                        sancVal = Math.min(1f, rawLee * (1.0f - 0.75f * gatePenalty));
                    }
                }

                float signedBal = (combinedFriendFp - enemySpaceFp) / Math.max(12f, combinedFriendFp + enemySpaceFp + 8f);
                if (blendHistory && field != null) {
                    clashVal = clashVal * 0.46f + field.sampleHistoryChannel(field.prevClashField, wx, wy) * 0.54f;
                    portVal = portVal * 0.46f + field.sampleHistoryChannel(field.prevSeamPortField, wx, wy) * 0.54f;
                    stbdVal = stbdVal * 0.46f + field.sampleHistoryChannel(field.prevSeamStbdField, wx, wy) * 0.54f;
                    screenVal = screenVal * 0.46f + field.sampleHistoryChannel(field.prevScreenField, wx, wy) * 0.54f;
                    sancVal = sancVal * 0.46f + field.sampleHistoryChannel(field.prevSanctuaryField, wx, wy) * 0.54f;
                    signedBal = signedBal * 0.46f + field.sampleHistoryChannel(field.prevBalanceField, wx, wy) * 0.54f;
                }
                if (field != null) {
                    field.clashField[idx] = clashVal;
                    field.seamPortField[idx] = portVal;
                    field.seamStbdField[idx] = stbdVal;
                    field.screenField[idx] = screenVal;
                    field.sanctuaryField[idx] = sancVal;
                    field.balanceField[idx] = Math.max(-1f, Math.min(1f, signedBal));
                }

                if (clashVal > maxClash) maxClash = clashVal;
                if (portVal > maxPort) maxPort = portVal;
                if (stbdVal > maxStbd) maxStbd = stbdVal;
                if (screenVal > maxScreen) maxScreen = screenVal;
                if (sancVal > maxSanc) maxSanc = sancVal;
            }
        }

        // 6. Extract Watershed Lobe Moments (active / dissolve lifecycle with hysteresis, peakPoint, weighted center, radius, s/u bounds)
        if (field != null) {
            extractBattleZoneLobeFromField(field, field.clashField, maxClash, 0.16f, ox, oy, ax, ay, px, py, now, eCount > 0, false, zAnvil);
            extractBattleZoneLobeFromField(field, field.seamPortField, maxPort, 0.18f, ox, oy, ax, ay, px, py, now, eCount > 0, bzLineFrame, zPort);
            extractBattleZoneLobeFromField(field, field.seamStbdField, maxStbd, 0.18f, ox, oy, ax, ay, px, py, now, eCount > 0, bzLineFrame, zStbd);
            extractBattleZoneLobeFromField(field, field.screenField, maxScreen, 0.18f, ox, oy, ax, ay, px, py, now, eCount > 0, false, zVan);
            extractBattleZoneLobeFromField(field, field.sanctuaryField, maxSanc, 0.15f, ox, oy, ax, ay, px, py, now, eCount > 0, false, zRear);
        }

        // Rationalize pre-contact Recon Screen Blanket center/peakPoint: anchor cleanly to the CENTER of the entire
        // scouting blanket (never snapping onto whichever single wingtip frigate happened to align with a grid cell!).
        if (preContactPlumes && reconCount > 0) {
            float sumU = 0f, sumS = 0f, maxS = -Float.MAX_VALUE;
            for (int ri = 0; ri < reconCount; ri++) {
                sumU += SCRATCH_RECON_U[ri];
                sumS += SCRATCH_RECON_S[ri];
                if (SCRATCH_RECON_S[ri] > maxS) maxS = SCRATCH_RECON_S[ri];
            }
            float meanU = sumU / reconCount;
            float meanS = sumS / reconCount;
            // Ride cleanly on the forward face of the entire scouting blanket
            float blanketS = meanS * 0.65f + maxS * 0.35f + 340f * rScale;
            float bCx = latOx + ax * blanketS + px * meanU;
            float bCy = latOy + ay * blanketS + py * meanU;
            zVan.active = true;
            zVan.lastActiveTime = now;
            zVan.peakIntensity = Math.max(zVan.peakIntensity, 0.65f);
            zVan.center.set(bCx, bCy);
            zVan.peakPoint.set(bCx, bCy);
            zVan.effectiveRadius = Math.max(760f * rScale, Math.min(3400f * rScale, zVan.reconSpanWidth * 0.45f));
        } else if (preContactPlumes && hasCarrierArmedRecon && zVan.active) {
            // Smooth center anchor for carrier-only Armed Recon frontier
            zVan.peakPoint.set(zVan.center);
        }

        // Pre-contact Main Body: only active when real non-recon main-body surface divisions exist; smooth centroid anchor
        if (preContactPlumes && eCount == 0) {
            if (mainBodySurfaceCount > 0) {
                zAnvil.active = true;
                zAnvil.lastActiveTime = now;
                zAnvil.center.set(mainBodyCogX + ax * 120f * rScale, mainBodyCogY + ay * 120f * rScale);
                zAnvil.peakPoint.set(zAnvil.center);
                zAnvil.effectiveRadius = Math.max(780f * rScale, zAnvil.effectiveRadius);
            } else {
                zAnvil.active = false;
                zAnvil.peakIntensity = 0f;
            }
            // No phantom wing zones in pure FoW
            zPort.active = false;
            zPort.peakIntensity = 0f;
            zStbd.active = false;
            zStbd.peakIntensity = 0f;
        } else if (!zAnvil.active) {
            zAnvil.active = true;
            zAnvil.center.set(eCount > 0 ? (0.5f * (anvilCogX + eCogX)) : (anvilCogX + ax * 320f * rScale),
                    eCount > 0 ? (0.5f * (anvilCogY + eCogY)) : (anvilCogY + ay * 320f * rScale));
            zAnvil.peakPoint.set(zAnvil.center);
            zAnvil.effectiveRadius = 900f * rScale;
        }

        // Rear Sanctuary: only active when real rear-lee assets exist (anvils, carriers, reserves, or venting units),
        // and anchored smoothly on the weighted sanctuary pool centroid (zero grid-cell jitter).
        if (!hasRearLeeAssets) {
            zRear.active = false;
            zRear.peakIntensity = 0f;
        } else if (!zRear.active) {
            zRear.active = true;
            zRear.center.set(anvilCogX - ax * 950f * rScale, anvilCogY - ay * 950f * rScale);
            zRear.peakPoint.set(zRear.center);
            zRear.effectiveRadius = 850f * rScale;
        } else {
            zRear.peakPoint.set(zRear.center);
        }
        zAnvil.primaryEnemyInZone = bestCenterEnemy;

        // 7. Couple Hostile TSFC Demand & Seam Opportunity directly to Active Lobes (dissolved zones receive 0 demand!)
        float bestVanE = 0f, bestPortE = 0f, bestStbdE = 0f, bestRearE = 0f;
        if (enemyGroup != null) {
            List<DivisionState> effEnemies = getEffectiveEnemyDivisions(engine, enemyGroup);
            for (int i = 0, n = effEnemies.size(); i < n; i++) {
                DivisionState ed = effEnemies.get(i);
                if (ed == null || !ed.isCombatEffective() || !isDivisionVisibleToSide(engine, myGroup.side, ed)) continue;
                Vector2f ep = getVisibleCentroidForSide(engine, myGroup.side, ed);
                if (ep == null) continue;
                float visTsf = getVisibleTsfPowerForSide(engine, myGroup.side, ed) * Math.max(0.30f, ed.combatThreatWeight);
                float relX = ep.x - latOx;
                float relY = ep.y - latOy;
                float s = relX * ax + relY * ay;
                float u = relX * px + relY * py;
                float seamVal = (ed.isWeakPoint ? 24f : 0f) + Math.max(0f, 1.0f - ed.crossfireCordonIndex) * 14f;

                float dPort = zPort.active ? DivisionUiWidgets.distance(ep, zPort.peakPoint) : Float.MAX_VALUE;
                float dStbd = zStbd.active ? DivisionUiWidgets.distance(ep, zStbd.peakPoint) : Float.MAX_VALUE;
                float dVan = zVan.active ? DivisionUiWidgets.distance(ep, zVan.peakPoint) : Float.MAX_VALUE;
                float wingCapR = 1750f * rScale;
                boolean scoutVisionHit = zVan.active
                        && !myGroup.mainBodyContactDeveloped
                        && isEnemyInsideForwardScoutVisionCircle(engine, myGroup, ed, now);
                if (scoutVisionHit) {
                    zVan.scoutDirectVisionContact = true;
                }

                boolean rearHemisphere = s < -360f * rScale
                        && (ep.y - latOy) * getBattleGroupForwardDirY(myGroup) < -240f * rScale;
                if (rearHemisphere) {
                    zRear.hostileTsfDemand += visTsf;
                    zRear.spottedHostileTsfDemand += visTsf;
                    if (zRear.spottedHostileTsfDemand >= 8f && !zRear.active) {
                        zRear.active = true;
                        zRear.hasRearLeeAssets = true;
                        zRear.center.set(ep);
                        zRear.peakPoint.set(ep);
                        zRear.effectiveRadius = Math.max(850f * rScale, zRear.effectiveRadius);
                    }
                    if (visTsf > bestRearE) {
                        bestRearE = visTsf;
                        zRear.primaryEnemyInZone = ed;
                    }
                } else if (zPort.active && u < -180f * rScale && (u < -420f * rScale || dPort <= wingCapR) && dPort < dStbd) {
                    zPort.hostileTsfDemand += visTsf;
                    zPort.spottedHostileTsfDemand += visTsf;
                    zPort.seamOpportunityScore += seamVal;
                    if (visTsf > bestPortE) {
                        bestPortE = visTsf;
                        zPort.primaryEnemyInZone = ed;
                    }
                } else if (zStbd.active && u > 180f * rScale && (u > 420f * rScale || dStbd <= wingCapR) && dStbd < dPort) {
                    zStbd.hostileTsfDemand += visTsf;
                    zStbd.spottedHostileTsfDemand += visTsf;
                    zStbd.seamOpportunityScore += seamVal;
                    if (visTsf > bestStbdE) {
                        bestStbdE = visTsf;
                        zStbd.primaryEnemyInZone = ed;
                    }
                } else if (zVan.active && !myGroup.mainBodyContactDeveloped && visTsf < 24f
                        && (scoutVisionHit || dVan <= Math.max(1850f * rScale, zVan.effectiveRadius * 1.35f))) {
                    zVan.hostileTsfDemand += visTsf;
                    zVan.spottedHostileTsfDemand += visTsf;
                    if (visTsf > bestVanE) {
                        bestVanE = visTsf;
                        zVan.primaryEnemyInZone = ed;
                    }
                } else {
                    zAnvil.hostileTsfDemand += visTsf;
                    zAnvil.spottedHostileTsfDemand += visTsf;
                    boolean edFast = ed.isFastFlanker
                            || (ed.archetype != null && (ed.archetype.isLightSkirmisherArchetype() || ed.archetype.isDestroyerArchetype()));
                    if (zVan.active && (scoutVisionHit || edFast)) {
                        float vanShare = scoutVisionHit ? visTsf : (visTsf * 0.35f);
                        zVan.hostileTsfDemand += vanShare;
                        zVan.spottedHostileTsfDemand += vanShare;
                        if (visTsf > bestVanE) {
                            bestVanE = visTsf;
                            zVan.primaryEnemyInZone = ed;
                        }
                    }
                }
            }
        }
        if (preContactPlumes && myGroup.unspottedEnemyReserveDemandTsf > 4f && !isPursuitBattle(engine, myGroup)) {
            float unspotted = myGroup.unspottedEnemyReserveDemandTsf;
            zAnvil.hostileTsfDemand += unspotted * 0.50f;
            if (zPort.active) zPort.hostileTsfDemand += unspotted * 0.20f;
            if (zStbd.active) zStbd.hostileTsfDemand += unspotted * 0.20f;
            if (zVan.active) zVan.hostileTsfDemand += unspotted * 0.10f;
        }

        // Credit Co-Belligerent Allied TSF Supply into active Battle Zones so Own + Allied OTCs share sector accounting!
        if (allyGroup != null && !allyGroup.divisions.isEmpty()) {
            for (int i = 0, n = allyGroup.divisions.size(); i < n; i++) {
                DivisionState ad = allyGroup.divisions.get(i);
                if (ad == null || !ad.isCombatEffective() || ad.centroid == null) continue;
                DivisionModel.OtcBattleZoneType aZone = classifyPointObservedBattleZone(
                        field, ad.centroid.x, ad.centroid.y, latOx, latOy, ax, ay, px, py, rScale, zVan, zPort, zStbd);
                myGroup.battleZones[aZone.ordinal()].alliedTsfSupply += Math.max(0f, ad.getLiveTsfPower());
            }
        }

        // 8. Classify each division's live observedBattleZone (from field!) and dynamic assignedBattleZone
        //    (NEVER assigning a division to a dissolved flank/screen zone — routing idle flankers into active sectors!)
        for (int i = 0, n = myGroup.divisions.size(); i < n; i++) {
            DivisionState d = myGroup.divisions.get(i);
            if (d == null || !d.isCombatEffective() || d.centroid == null) continue;

            d.observedBattleZone = classifyPointObservedBattleZone(
                    field, d.centroid.x, d.centroid.y, latOx, latOy, ax, ay, px, py, rScale, zVan, zPort, zStbd);

            float u = (d.centroid.x - latOx) * px + (d.centroid.y - latOy) * py;
            PermanentDivisionManager.LineStation lst = (d.lineStation != null)
                    ? d.lineStation
                    : PermanentDivisionManager.LineStation.CENTER;
            DivisionMissionType activeMis = DivisionCommanderAI.resolveActiveMission(d, now);
            boolean isCarrierOrService = d.archetype != null
                    && (d.archetype.isCarrierArchetype() || d.archetype == DivisionArchetype.SERVICE_GROUP);
            boolean isGuidedMissileStandoff = (d.archetype != null && d.archetype.isMissileArchetype())
                    || d.primaryMissileLoadoutRatio >= 0.55f;
            boolean isActivelyRotatingRear = d.currentIntent == DivisionModel.DivisionIntentType.HAUL_OUT_TO_VENT
                    || d.currentIntent == DivisionModel.DivisionIntentType.BREAK_OFF_AND_RETIRE
                    || (d == myGroup.reserveDivision && !myGroup.reserveCommitted)
                    || activeMis == DivisionMissionType.RESERVE;

            DivisionModel.OtcBattleZoneType assigned;
            boolean isFwdRecon = isDivisionInForwardReconScreen(d, myGroup, now);
            if (zKill.active && myGroup.strikePlan != null && myGroup.strikePlan.participants.contains(d)) {
                assigned = DivisionModel.OtcBattleZoneType.STRIKE_KILL_BOX;
            } else if (isCarrierOrService || isActivelyRotatingRear || (lst == PermanentDivisionManager.LineStation.REAR && isGuidedMissileStandoff)) {
                assigned = DivisionModel.OtcBattleZoneType.REAR_SANCTUARY;
            } else if (zVan.active && preContactPlumes && isFwdRecon) {
                assigned = DivisionModel.OtcBattleZoneType.VAN_RECON_SCREEN;
            } else if (d == myGroup.mainEffortDivision) {
                assigned = DivisionModel.OtcBattleZoneType.CENTER_ANVIL;
            } else if (zVan.active && isFwdRecon
                    && (activeMis == DivisionMissionType.SCREEN
                            || d.currentIntent == DivisionModel.DivisionIntentType.TAKE_SCREENING_STATION
                            || zVan.hostileTsfDemand >= 6f)) {
                assigned = DivisionModel.OtcBattleZoneType.VAN_RECON_SCREEN;
            } else if ((d.consentedWingSide < 0 || u < -560f * rScale)
                    && (preContactPlumes || (zPort.active && (zPort.hostileTsfDemand > 1f || zPort.peakIntensity >= 0.24f)))) {
                assigned = DivisionModel.OtcBattleZoneType.PORT_WING_SECTOR;
            } else if ((d.consentedWingSide > 0 || u > 560f * rScale)
                    && (preContactPlumes || (zStbd.active && (zStbd.hostileTsfDemand > 1f || zStbd.peakIntensity >= 0.24f)))) {
                assigned = DivisionModel.OtcBattleZoneType.STARBOARD_WING_SECTOR;
            } else if (zPort.active && zPort.hostileTsfDemand > (zPort.friendlyTsfSupply + zPort.alliedTsfSupply)
                    && d.fleetRelativeRole == DivisionModel.FleetRelativeDivisionRole.INNER_EXPLOITATION) {
                assigned = DivisionModel.OtcBattleZoneType.PORT_WING_SECTOR;
            } else if (zStbd.active && zStbd.hostileTsfDemand > (zStbd.friendlyTsfSupply + zStbd.alliedTsfSupply)
                    && d.fleetRelativeRole == DivisionModel.FleetRelativeDivisionRole.INNER_EXPLOITATION) {
                assigned = DivisionModel.OtcBattleZoneType.STARBOARD_WING_SECTOR;
            } else {
                // Dissolved wing fallback: converge directly into the active CENTER_ANVIL Clash lobe!
                assigned = DivisionModel.OtcBattleZoneType.CENTER_ANVIL;
            }

            d.assignedBattleZone = assigned;
            float liveTsf = Math.max(0f, d.getLiveTsfPower());
            DivisionModel.OtcBattleZone assignedZone = myGroup.battleZones[assigned.ordinal()];
            assignedZone.friendlyTsfSupply += liveTsf;
            if (assigned == DivisionModel.OtcBattleZoneType.STRIKE_KILL_BOX) {
                DivisionModel.OtcBattleZone obsZ = myGroup.battleZones[d.observedBattleZone.ordinal()];
                obsZ.friendlyTsfSupply += liveTsf * 0.5f;
            }
        }

        // 9. Spec 01 C2-INV-22: Physical Two-Horizon Time-to-Action (TTA) Firepower Accounting + 1..K Engagement Zones
        //    Replaces infinite-range administrative supply with real weapon-reach TTA (Horizon 1: <= 3.5s, Horizon 2: <= 15s)
        //    and clusters active clashes into 1..K emergent Engagement Zones symmetrically across all OTCs.
        evaluatePhysicalTimeHorizonOnBattleZones(engine, myGroup, allyGroup, rScale, now);
        updateContestedEngagementZones(engine, myGroup, allyGroup, enemyGroup, latOx, latOy, ax, ay, px, py, rScale, now);
    }

    // Pre-allocated scratch buffers for 1..K Engagement Zone clustering (zero per-tick heap allocations)
    private static final int MAX_EZ_ENEMY = DivisionModel.OtcEngagementZone.MAX_CONTACTS;
    private static final float[] SCRATCH_EZ_EVX_SUM = new float[DivisionModel.OtcEngagementZone.MAX_ZONES];
    private static final float[] SCRATCH_EZ_EVY_SUM = new float[DivisionModel.OtcEngagementZone.MAX_ZONES];
    private static final float[] SCRATCH_EZ_FVX_SUM = new float[DivisionModel.OtcEngagementZone.MAX_ZONES];
    private static final float[] SCRATCH_EZ_FVY_SUM = new float[DivisionModel.OtcEngagementZone.MAX_ZONES];
    private static final int[] SCRATCH_EZ_CROSS_SLOT = new int[MAX_EZ_ENEMY];
    private static final float[] SCRATCH_EZ_CROSS_ETA = new float[MAX_EZ_ENEMY];

    private static final DivisionState[] SCRATCH_EZ_EDIV = new DivisionState[MAX_EZ_ENEMY];
    private static final float[] SCRATCH_EZ_EX = new float[MAX_EZ_ENEMY];
    private static final float[] SCRATCH_EZ_EY = new float[MAX_EZ_ENEMY];
    private static final float[] SCRATCH_EZ_EVX = new float[MAX_EZ_ENEMY];
    private static final float[] SCRATCH_EZ_EVY = new float[MAX_EZ_ENEMY];
    private static final float[] SCRATCH_EZ_ESPREAD = new float[MAX_EZ_ENEMY];
    private static final float[] SCRATCH_EZ_ESPD = new float[MAX_EZ_ENEMY];
    private static final float[] SCRATCH_EZ_EFLUX = new float[MAX_EZ_ENEMY];
    private static final float[] SCRATCH_EZ_ERANGE = new float[MAX_EZ_ENEMY];
    private static final boolean[] SCRATCH_EZ_EVIS_UNAVAIL = new boolean[MAX_EZ_ENEMY];
    private static final float[] SCRATCH_EZ_ETSF = new float[MAX_EZ_ENEMY];
    private static final float[] SCRATCH_EZ_EGUN = new float[MAX_EZ_ENEMY];
    private static final int[] SCRATCH_EZ_PARENT = new int[MAX_EZ_ENEMY];
    private static final int[] SCRATCH_EZ_ROOT_TO_SLOT = new int[MAX_EZ_ENEMY];
    private static final float[] SCRATCH_EZ_SUM_EX = new float[DivisionModel.OtcEngagementZone.MAX_ZONES];
    private static final float[] SCRATCH_EZ_SUM_EY = new float[DivisionModel.OtcEngagementZone.MAX_ZONES];
    private static final float[] SCRATCH_EZ_SUM_EW = new float[DivisionModel.OtcEngagementZone.MAX_ZONES];
    private static final float[] SCRATCH_EZ_SUM_FX = new float[DivisionModel.OtcEngagementZone.MAX_ZONES];
    private static final float[] SCRATCH_EZ_SUM_FY = new float[DivisionModel.OtcEngagementZone.MAX_ZONES];
    private static final float[] SCRATCH_EZ_SUM_FW = new float[DivisionModel.OtcEngagementZone.MAX_ZONES];
    private static final float[] SCRATCH_EZ_BEST_ETSF = new float[DivisionModel.OtcEngagementZone.MAX_ZONES];
    private static final float[] SCRATCH_EZ_BEST_FTSF = new float[DivisionModel.OtcEngagementZone.MAX_ZONES];
    private static final float[] SCRATCH_EZ_PREV_X = new float[DivisionModel.OtcEngagementZone.MAX_ZONES];
    private static final float[] SCRATCH_EZ_PREV_Y = new float[DivisionModel.OtcEngagementZone.MAX_ZONES];
    private static final int[] SCRATCH_EZ_PREV_ID = new int[DivisionModel.OtcEngagementZone.MAX_ZONES];
    private static final String[] SCRATCH_EZ_PREV_TITLE = new String[DivisionModel.OtcEngagementZone.MAX_ZONES];
    private static final com.fs.starfarer.api.combat.BattleObjectiveAPI[] SCRATCH_EZ_PREV_OBJ =
            new com.fs.starfarer.api.combat.BattleObjectiveAPI[DivisionModel.OtcEngagementZone.MAX_ZONES];
    private static final boolean[] SCRATCH_EZ_PREV_USED = new boolean[DivisionModel.OtcEngagementZone.MAX_ZONES];
    private static final int[] SCRATCH_EZ_SORT_IDX = new int[DivisionModel.OtcEngagementZone.MAX_ZONES];
    private static final float[] SCRATCH_EZ_OBJ_DIST = new float[DivisionModel.OtcEngagementZone.MAX_ZONES];
    private static final boolean[] SCRATCH_EZ_OBJ_INCUMBENT = new boolean[DivisionModel.OtcEngagementZone.MAX_ZONES];
    private static final String[] SCRATCH_EZ_USED_TITLES = new String[DivisionModel.OtcEngagementZone.MAX_ZONES];

    /**
     * Computes physical Time-to-Action (seconds) for {@code div} to bring its effective weapons to bear on {@code targetPos}.
     * Carriers with active strike craft project across strike range; surface ships close at {@code weightedTimeSpeed}.
     */
    public static float computeDivisionTimeToActionSec(
            DivisionState div, Vector2f targetPos, float targetRadius, float rScale) {
        if (div == null || div.centroid == null || targetPos == null) return 999f;
        boolean isCarrier = div.archetype != null && div.archetype.isCarrierArchetype();
        if (isCarrier) {
            float scRange = Math.max(3400f * rScale, div.standoffRange * 1.15f);
            float dist = DivisionUiWidgets.distance(div.centroid, targetPos);
            if (dist <= scRange + targetRadius * 0.5f) return 1.5f;
            float scSpd = Math.max(150f, div.weightedTimeSpeed * 2.2f);
            return 1.5f + (dist - scRange) / scSpd;
        }
        float rawReach = Math.max(div.avgEngageRange, div.standoffRange);
        if (div.primaryMissileLoadoutRatio >= 0.55f || (div.archetype != null && div.archetype.isMissileArchetype())) {
            rawReach = Math.max(rawReach, 1850f * rScale);
        }
        float effReach = Math.max(580f * rScale, rawReach) + div.spreadRadius * 0.45f + Math.min(480f * rScale, targetRadius * 0.45f);
        float dx = targetPos.x - div.centroid.x;
        float dy = targetPos.y - div.centroid.y;
        float dist = (float) Math.sqrt(dx * dx + dy * dy);
        float gap = dist - effReach;
        if (gap <= 0f) return 0f;
        if (BattlefieldFirepowerEvaluator.isStationBastionDivision(div)) return 999f;
        float baseSpd = Math.max(35f, div.weightedTimeSpeed > 15f ? div.weightedTimeSpeed : div.avgMaxSpeed);
        // Spec 01 C2-INV-24: Discount theoretical straight-line max speed by live TSFC maneuver freedom, in-contact
        // bow-on formation strafe drag, and live translational momentum (only when the division is actually moving
        // > 15 su/s, so static / accelerating-from-rest formations are never falsely penalized).
        float freedomClamped = Math.max(0.15f, Math.min(1.0f, div.timeFreedomFactor));
        float freedomMult = 0.48f + 0.52f * freedomClamped;
        float contactDrag = (div.effectiveEngagementLevel >= 0.25f)
                ? (1.0f - 0.28f * Math.min(1.0f, div.effectiveEngagementLevel))
                : 1.0f;
        float maneuverSpd = baseSpd * Math.min(freedomMult, contactDrag);
        float velSq = div.velocity.x * div.velocity.x + div.velocity.y * div.velocity.y;
        if (dist > 1f && velSq > 225f) {
            float velProj = (div.velocity.x * dx + div.velocity.y * dy) / dist;
            float velDelta = (velProj - maneuverSpd * 0.55f) * 0.38f;
            float maxNeg = -0.28f * baseSpd;
            float maxPos = 0.24f * baseSpd;
            if (velDelta < maxNeg) velDelta = maxNeg;
            else if (velDelta > maxPos) velDelta = maxPos;
            maneuverSpd += velDelta;
        }
        return gap / Math.max(22f, maneuverSpd);
    }

    // C2-INV-43. Travel, recovery and turning overlap. Use the slowest constraint,
    // not their sum. Keep the old TTA discount as the upper bound on delivery.
    private static float arrivalReadiness(float eta, float recovery, float turn, float flux) {
        float ready = Math.max(eta, Math.max(recovery, turn));
        return ready > 15f ? 0f : readyPowerFraction(ready, flux);
    }

    private static float readyPowerFraction(float ready, float flux) {
        float pressure = Math.max(0f, flux - 0.7f);
        return arrivalDiscount(ready) * (1f - pressure);
    }

    private static float turnToFire(ShipAPI ship, float dx, float dy) {
        var rose = BattlefieldFirepowerEvaluator.getRoseForShip(ship);
        if (rose == null || !rose.initialized || rose.peakSectorShortDot <= 1f) return 0f;
        float rate = ship.getMaxTurnRate();
        if (rate >= 180f / 3.5f) return 0f;
        // Nearest productive arc, not necessarily the bow (broadside ships).
        float bearing = CombatPhysicsProfile.fastAtan2Deg(dy, dx) - rose.smoothedFacingDeg;
        float best = 360f;
        for (int i = 0; i < rose.shortDot.length; i++) {
            if (rose.shortDot[i] < rose.peakSectorShortDot * 0.5f) continue;
            float angle = Math.abs((bearing - i * BattlefieldFirepowerEvaluator.SECTOR_DEG) % 360f);
            best = Math.min(best, Math.min(angle, 360f - angle));
            if (best <= 7.5f) return 0f;
        }
        return best > 180f ? 0f : (best - 7.5f) / Math.max(1f, rate);
    }

    private static float deferredArrival(CombatEngineAPI engine, int observer, DivisionState d,
            float x, float y, float speed, Vector2f front, float vx, float vy, float eta, float power) {
        if (d.archetype != null && d.archetype.isCarrierArchetype()) return 0f; // wing delivery, not hull bearing
        float dx = front.x - x, dy = front.y - y;
        float dist = (float) Math.sqrt(dx * dx + dy * dy);
        // Trust current target motion for at most five seconds. Own momentum is in TTA already.
        float receding = (dx * vx + dy * vy) / Math.max(1f, dist);
        float pursuit = eta + Math.min(eta, 5f) * Math.max(0f, receding) / Math.max(35f, speed);
        boolean late = eta > 15f;
        float horizon = late ? 30f : 15f;
        float raw = power * arrivalDiscount(eta);
        if (pursuit > horizon) return raw;
        float sum = 0f, ready = 0f;
        for (int i = 0; i < d.members.size(); i++) {
            ShipAPI ship = d.members.get(i);
            if (ship == null || !ship.isAlive() || ship.isHulk() || ship.isExpired()) continue;
            if (observer >= 0 && !isShipVisibleToSide(engine, observer, ship)) continue;
            float weight = Math.max(1f, BattlefieldFirepowerEvaluator.computeEffectiveShipCombatPower(ship));
            sum += weight;
            // Long-range reach alone is not evidence of an approach. Check each observed hull.
            if (late) {
                Vector2f v = ship.getVelocity();
                if (DivisionState.isShipUnable(ship) || v == null || v.x * dx + v.y * dy < 0.25f * Math.max(35f, speed) * dist) continue;
            }
            var ft = ship.getFluxTracker();
            float recovery = 0f;
            if (ft != null && ft.isOverloaded()) recovery = ft.getOverloadTimeRemaining();
            else if (ft != null && ft.isVenting()) recovery = ft.getTimeToVent();
            float flux = (ft != null && ft.isVenting() && recovery < horizon) ? 0f : ship.getFluxLevel();
            float turn = turnToFire(ship, dx, dy);
            ready += weight * (late ? readyPowerFraction(Math.max(pursuit, Math.max(recovery, turn)), flux)
                                    : arrivalReadiness(pursuit, recovery, turn, flux));
        }
        return sum > 0f ? Math.max(0f, raw - power * ready / sum) : raw;
    }

    private static float deferredHostileArrival(CombatEngineAPI engine, int side, int i, int s,
            Vector2f front, float eta) {
        float fw = Math.max(1f, SCRATCH_EZ_SUM_FW[s]);
        return deferredArrival(engine, side, SCRATCH_EZ_EDIV[i], SCRATCH_EZ_EX[i], SCRATCH_EZ_EY[i],
                SCRATCH_EZ_ESPD[i], front, SCRATCH_EZ_FVX_SUM[s] / fw, SCRATCH_EZ_FVY_SUM[s] / fw,
                eta, SCRATCH_EZ_ETSF[i]);
    }

    private static float computeHorizon15sInboundDiscount(float ttaSec) {
        return ttaSec > 15f ? 0f : arrivalDiscount(ttaSec);
    }

    private static float arrivalDiscount(float ttaSec) {
        if (ttaSec <= 3.5f) return 1f;
        if (ttaSec > 30f) return 0f;
        float norm = (ttaSec - 3.5f) / 7.5f;
        return 1.0f / (1.0f + norm * norm);
    }

    private static float estimateVisibleShipEngageRange(ShipAPI s, float rScale) {
        if (s == null) return 750f * rScale;
        float rangeSum = 0f;
        float weightSum = 0f;
        List<WeaponAPI> weapons = s.getAllWeapons();
        if (weapons != null) {
            for (int i = 0, n = weapons.size(); i < n; i++) {
                WeaponAPI w = weapons.get(i);
                if (w == null || w.isDisabled() || w.isPermanentlyDisabled()) continue;
                boolean pdOnly = w.hasAIHint(AIHints.PD_ONLY)
                        || (w.hasAIHint(AIHints.PD) && !w.hasAIHint(AIHints.PD_ALSO));
                if (pdOnly) continue;
                float wr = w.getRange();
                if (wr <= 150f) continue;
                WeaponAPI.WeaponSize sz = w.getSize();
                float ww = (sz == WeaponAPI.WeaponSize.LARGE) ? 4f
                        : (sz == WeaponAPI.WeaponSize.MEDIUM ? 2f : 1f);
                rangeSum += wr * ww;
                weightSum += ww;
            }
        }
        if (weightSum > 0f) {
            float avg = rangeSum / weightSum;
            return Math.max(450f * rScale, Math.min(2200f * rScale, avg));
        }
        if (s.isCapital()) return 1050f * rScale;
        if (s.isCruiser()) return 920f * rScale;
        if (s.isDestroyer()) return 780f * rScale;
        return 650f * rScale;
    }

    /**
     * FoW-honest Time-to-Action estimate for a visible enemy division using strictly observed ship kinematics
     * (never reading raw unspotted {@code centroid}/{@code velocity}, private {@code timeFreedomFactor}, or
     * private {@code effectiveEngagementLevel}).
     */
    private static float computeVisibleEnemyTimeToActionSec(
            DivisionState ed,
            float visX, float visY,
            float visVx, float visVy,
            float visSpread,
            float visSpd,
            float visFlux,
            float visGunReach,
            Vector2f targetPos,
            float targetRadius,
            float rScale) {
        if (ed == null || targetPos == null) return 999f;
        boolean isCarrier = ed.archetype != null && ed.archetype.isCarrierArchetype();
        if (isCarrier) {
            float scRange = Math.max(3400f * rScale, visGunReach * 1.15f);
            float dx = targetPos.x - visX;
            float dy = targetPos.y - visY;
            float dist = (float) Math.sqrt(dx * dx + dy * dy);
            if (dist <= scRange + targetRadius * 0.5f) return 1.5f;
            float scSpd = Math.max(150f, visSpd * 2.2f);
            return 1.5f + (dist - scRange) / scSpd;
        }
        float rawReach = visGunReach;
        if (ed.archetype != null && ed.archetype.isMissileArchetype()) {
            rawReach = Math.max(rawReach, 1850f * rScale);
        }
        float effReach = Math.max(580f * rScale, rawReach) + visSpread * 0.45f + Math.min(480f * rScale, targetRadius * 0.45f);
        float dx = targetPos.x - visX;
        float dy = targetPos.y - visY;
        float dist = (float) Math.sqrt(dx * dx + dy * dy);
        float gap = dist - effReach;
        if (gap <= 0f) return 0f;
        if (BattlefieldFirepowerEvaluator.isStationBastionDivision(ed)) return 999f;
        float baseSpd = Math.max(35f, visSpd);
        float maneuverSpd = baseSpd * (visFlux >= 0.45f ? 0.78f : 0.95f);
        float velSq = visVx * visVx + visVy * visVy;
        if (dist > 1f && velSq > 225f) {
            float velProj = (visVx * dx + visVy * dy) / dist;
            float velDelta = (velProj - maneuverSpd * 0.55f) * 0.38f;
            float maxNeg = -0.28f * baseSpd;
            float maxPos = 0.24f * baseSpd;
            if (velDelta < maxNeg) velDelta = maxNeg;
            else if (velDelta > maxPos) velDelta = maxPos;
            maneuverSpd += velDelta;
        }
        return gap / Math.max(22f, maneuverSpd);
    }

    private static float computeEngagedNowWeight(DivisionState d) {
        if (d == null || d.currentIntent == null) return 1.0f;
        DivisionModel.DivisionIntentType intent = d.currentIntent;
        if (intent == DivisionModel.DivisionIntentType.HAUL_OUT_TO_VENT) return 0.35f;
        if (intent.isWithdrawalOrBreakout()) return 0.15f;
        if (intent == DivisionModel.DivisionIntentType.FEIGNED_RETREAT
                || intent == DivisionModel.DivisionIntentType.TRADE_SPACE_FOR_TIME) {
            return 0.65f;
        }
        return 1.0f;
    }

    private static boolean isDivisionHeldOrUnavailableForImmediateArrival(
            BattleGroupState grp,
            DivisionState d,
            Vector2f clashPos,
            float rScale,
            float now) {
        if (d == null || !d.isAbleCombatEffective()) return true;
        if (d.archetype == DivisionArchetype.SERVICE_GROUP) return true;
        if (BattlefieldFirepowerEvaluator.isStationBastionDivision(d)) return true;
        if (grp != null && d == grp.reserveDivision && !grp.reserveCommitted) return true;
        if (grp != null && grp.fleetFeignedRetreatActive && grp.fleetFeignedRetreatStage == 1
                && d == grp.feignedRetreatBaitDivision) {
            return true;
        }
        DivisionModel.DivisionIntentType intent = d.currentIntent;
        if (intent != null) {
            // Spec 01 C2-INV-34 / C2-INV-37: Exclude divisions withdrawing, holding reserve, marshaling,
            // trading space, executing a feigned retreat, or guarding/screening a distant objective/ally.
            if (intent.isWithdrawalOrBreakout()
                    || intent == DivisionModel.DivisionIntentType.HOLD_IN_RESERVE
                    || intent == DivisionModel.DivisionIntentType.MARSHAL_FOR_STRIKE
                    || intent == DivisionModel.DivisionIntentType.TRADE_SPACE_FOR_TIME
                    || intent == DivisionModel.DivisionIntentType.FEIGNED_RETREAT) {
                return true;
            }
            if (intent == DivisionModel.DivisionIntentType.TAKE_AND_HOLD) {
                if (clashPos == null) return true;
                Vector2f holdPos = (d.targetObjective != null && d.targetObjective.getLocation() != null)
                        ? d.targetObjective.getLocation()
                        : d.centroid;
                float distantFloor = Math.max(1400f * rScale, d.avgEngageRange * 1.25f);
                if (holdPos == null || DivisionUiWidgets.distance(holdPos, clashPos) > distantFloor) {
                    return true;
                }
            }
            if (intent == DivisionModel.DivisionIntentType.TAKE_SCREENING_STATION && clashPos != null && d.centroid != null) {
                float distantScreen = Math.max(1500f * rScale, d.avgEngageRange * 1.30f);
                if (DivisionUiWidgets.distance(d.centroid, clashPos) > distantScreen) {
                    return true;
                }
            }
        }
        // Also exclude active OTC hold/marshal/retreat/feign orders on the same tick before currentIntent refreshes
        if (d.otcOrder != null && d.otcOrder.isActive(now)) {
            DivisionModel.OtcOrderType ot = d.otcOrder.type;
            if (ot == DivisionModel.OtcOrderType.HOLD_RESERVE
                    || ot == DivisionModel.OtcOrderType.MARSHAL
                    || ot == DivisionModel.OtcOrderType.TACTICAL_RETREAT
                    || ot == DivisionModel.OtcOrderType.FEIGN_RETREAT_TRAP) {
                return true;
            }
        }
        if (isDivisionUnderPlayerOverride(d) && !d.isAssaultObjectiveOrder() && clashPos != null && d.centroid != null) {
            float distantOverride = Math.max(1650f * rScale, d.avgEngageRange * 1.35f);
            if (DivisionUiWidgets.distance(d.centroid, clashPos) > distantOverride) {
                return true;
            }
        }
        // Do not credit a division pinned down in a separate distant fight (> 1,750u * rScale from this clash)
        if (clashPos != null && d.centroid != null
                && d.effectiveEngagementLevel >= 0.32f
                && d.localEnemyStrength >= 10f
                && DivisionUiWidgets.distance(d.centroid, clashPos) > Math.max(1750f * rScale, d.avgEngageRange * 1.35f)) {
            return true;
        }
        return false;
    }

    private static void evaluatePhysicalTimeHorizonOnBattleZones(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            BattleGroupState allyGroup,
            float rScale,
            float now) {
        if (myGroup == null || myGroup.battleZones == null) return;
        for (int zi = 0; zi < myGroup.battleZones.length; zi++) {
            DivisionModel.OtcBattleZone z = myGroup.battleZones[zi];
            if (z == null || !z.active) continue;
            if (z.type == DivisionModel.OtcBattleZoneType.REAR_SANCTUARY
                    || z.type == DivisionModel.OtcBattleZoneType.STRIKE_KILL_BOX) {
                continue;
            }
            if (z.spottedHostileTsfDemand < 4f) {
                // Pre-contact or uncontested sector: keep structural march supply intact
                continue;
            }
            Vector2f clashPos = (z.primaryEnemyInZone != null)
                    ? getVisibleCentroidForSide(engine, myGroup.side, z.primaryEnemyInZone)
                    : null;
            if (clashPos == null) {
                clashPos = z.peakPoint;
            }
            float tgtRad = (z.primaryEnemyInZone != null) ? Math.max(250f * rScale, z.primaryEnemyInZone.spreadRadius) : 350f * rScale;
            float engNow = 0f;
            float inb15 = 0f;
            float bestHeavyEta = -1f;

            for (int pass = 0; pass < 2; pass++) {
                BattleGroupState grp = (pass == 0) ? myGroup : allyGroup;
                if (grp == null) continue;
                for (int i = 0, n = grp.divisions.size(); i < n; i++) {
                    DivisionState d = grp.divisions.get(i);
                    if (d == null || !d.isCombatEffective() || d.centroid == null) continue;
                    if (d.archetype == DivisionArchetype.SERVICE_GROUP) continue;
                    float tsf = Math.max(0f, d.getLiveTsfPower());
                    if (d.archetype != null && d.archetype.isCarrierArchetype()) {
                        // Carriers contribute strike-craft projection rather than surface line hull mass
                        tsf *= 0.45f;
                    }
                    float tta = computeDivisionTimeToActionSec(d, clashPos, tgtRad, rScale);
                    if (tta <= 3.5f) {
                        engNow += tsf * computeEngagedNowWeight(d);
                    } else if (!isDivisionHeldOrUnavailableForImmediateArrival(grp, d, clashPos, rScale, now)) {
                        if (tta <= 15.0f) {
                            inb15 += tsf * computeHorizon15sInboundDiscount(tta);
                        }
                        boolean isHeavyMain = d.isDurableLineAnvil()
                                || (d.archetype != null && (d.archetype.isHeavyLineArchetype() || d.archetype == DivisionArchetype.CRUISER_DIVISION));
                        if (isHeavyMain && tta <= 90.0f && (bestHeavyEta < 0f || tta < bestHeavyEta)) {
                            bestHeavyEta = tta;
                        }
                    }
                }
                // Spec 01 C2-INV-37: Friendly/allied station bastions whose guns reach clashPos contribute to engNow
                List<DivisionState> bastions = BattlefieldFirepowerEvaluator.syncAndGetStationBastionsForGroup(engine, grp);
                for (int bi = 0, bn = bastions.size(); bi < bn; bi++) {
                    DivisionState sb = bastions.get(bi);
                    if (sb == null || !sb.isCombatEffective() || sb.centroid == null) continue;
                    if (computeDivisionTimeToActionSec(sb, clashPos, tgtRad, rScale) <= 3.5f) {
                        engNow += Math.max(0f, sb.getLiveTsfPower());
                    }
                }
            }
            z.engagedFriendlyTsfNow = engNow;
            z.inboundFriendlyTsf15s = inb15;
            z.earliestReinforceEtaSec = bestHeavyEta;
            z.timeHorizonEvaluated = true;
        }
    }

    private static int findEzRoot(int x) {
        while (SCRATCH_EZ_PARENT[x] != x) {
            SCRATCH_EZ_PARENT[x] = SCRATCH_EZ_PARENT[SCRATCH_EZ_PARENT[x]];
            x = SCRATCH_EZ_PARENT[x];
        }
        return x;
    }

    // C2-INV-56. Project only the visible contacts gathered for this observer.
    private static final int[] FRONT_ROOT = new int[MAX_EZ_ENEMY];
    private static final int[] FRONT_KEY = new int[MAX_EZ_ENEMY];
    private static final float[] FRONT_U = new float[MAX_EZ_ENEMY];
    private static final boolean[] FRONT_HELD = new boolean[MAX_EZ_ENEMY];
    private static final Vector2f FRONT_POINT = new Vector2f();
    private static final int[] PREV_FRONT = new int[DivisionModel.OtcEngagementZone.MAX_ZONES];
    private static final DivisionState[] PREV_LEAD = new DivisionState[DivisionModel.OtcEngagementZone.MAX_ZONES];

    /** Each surface division can anchor only its closest immediate contact, even with overlapping ranges. */
    private static void markLocalFights(BattleGroupState group, int count, float px, float py, float scale) {
        if (group == null) return;
        for (int k = 0; k < group.divisions.size(); k++) {
            DivisionState d = group.divisions.get(k);
            if (d == null || d.centroid == null || !d.isAbleCombatEffective() || d.getLiveTsfPower() < 2.5f
                    || d.archetype == DivisionArchetype.SERVICE_GROUP
                    || (d.archetype != null && d.archetype.isCarrierArchetype())) continue;
            int nearest = -1;
            float best = Float.MAX_VALUE;
            for (int i = 0; i < count; i++) {
                float dx = SCRATCH_EZ_EX[i] - d.centroid.x, dy = SCRATCH_EZ_EY[i] - d.centroid.y;
                float dist = dx * dx + dy * dy;
                if (dist > best || (dist == best && nearest >= 0 && FRONT_U[i] >= FRONT_U[nearest])) continue;
                nearest = i;
                best = dist;
            }
            if (nearest < 0 || SCRATCH_EZ_EVIS_UNAVAIL[nearest]) continue;
            FRONT_POINT.set(SCRATCH_EZ_EX[nearest], SCRATCH_EZ_EY[nearest]);
            float lateral = d.centroid.x * px + d.centroid.y * py;
            if (Math.abs(lateral - FRONT_U[nearest]) <= 520f * scale
                    && computeDivisionTimeToActionSec(d, FRONT_POINT, 0f, scale) <= 3.5f) {
                FRONT_HELD[nearest] = true;
            }
        }
    }

    private static int previousSector(int contact, int prevCount) {
        for (int p = 0; p < prevCount; p++) {
            if (PREV_FRONT[p] != 0 && PREV_LEAD[p] == SCRATCH_EZ_EDIV[contact]) return p;
        }
        return -1;
    }

    /** Refine a connected line before power accounting, never at the expense of a separate fight. */
    private static void splitLocalFronts(BattleGroupState group, BattleGroupState allies, int count,
            int prevCount, float px, float py, float scale) {
        int spare = DivisionModel.OtcEngagementZone.MAX_ZONES;
        for (int i = 0; i < count; i++) {
            FRONT_ROOT[i] = findEzRoot(i);
            if (FRONT_ROOT[i] == i) spare--;
            FRONT_U[i] = SCRATCH_EZ_EX[i] * px + SCRATCH_EZ_EY[i] * py;
            FRONT_KEY[i] = 0;
            FRONT_HELD[i] = false;
        }
        if (spare <= 0 || count < 2) return;
        markLocalFights(group, count, px, py, scale);
        markLocalFights(allies, count, px, py, scale);
        for (int root = 0; root < count && spare > 0; root++) {
            if (FRONT_ROOT[root] != root) continue;
            int left = -1, right = -1;
            for (int i = 0; i < count; i++) {
                if (FRONT_ROOT[i] != root || !FRONT_HELD[i]) continue;
                if (left < 0 || FRONT_U[i] < FRONT_U[left]) left = i;
                if (right < 0 || FRONT_U[i] > FRONT_U[right]) right = i;
            }
            if (left == right) continue;
            int l = previousSector(left, prevCount), r = previousSector(right, prevCount);
            boolean continuing = l >= 0 && r >= 0 && PREV_FRONT[l] == PREV_FRONT[r];
            float span = FRONT_U[right] - FRONT_U[left];
            if (span < (continuing ? 1200f : 1450f) * scale) continue;
            int middle = -1;
            float clearance = 0f;
            if (spare >= 2) {
                for (int i = 0; i < count; i++) {
                    if (FRONT_ROOT[i] != root || !FRONT_HELD[i]) continue;
                    float gap = Math.min(FRONT_U[i] - FRONT_U[left], FRONT_U[right] - FRONT_U[i]);
                    int m = previousSector(i, prevCount);
                    boolean keep = continuing && m >= 0 && PREV_FRONT[m] == PREV_FRONT[l];
                    if (gap >= (keep ? 1000f : 1200f) * scale && (gap > clearance
                            || (gap == clearance && middle >= 0 && FRONT_U[i] < FRONT_U[middle]))) {
                        middle = i;
                        clearance = gap;
                    }
                }
            }
            // Give each contact one home. The original roots were frozen before rewriting any parent.
            float lo = (FRONT_U[left] + FRONT_U[middle < 0 ? right : middle]) * 0.5f;
            float hi = middle < 0 ? lo : (FRONT_U[middle] + FRONT_U[right]) * 0.5f;
            for (int i = 0; i < count; i++) {
                if (FRONT_ROOT[i] != root) continue;
                SCRATCH_EZ_PARENT[i] = FRONT_U[i] <= lo ? left : FRONT_U[i] <= hi ? middle : right;
                FRONT_KEY[i] = root + 1;
            }
            spare -= middle < 0 ? 1 : 2;
        }
    }

    /**
     * Spec 01 C2-INV-22: Builds 1..K data-driven Contested Engagement Zones from live FoW-visible enemy contacts and
     * engaged/closing friendly forces, preserving persistent cluster IDs across ticks so Battle Zones never blink out
     * from arbitrary 3-slot limits or crossfire normalization penalties.
     */
    private static void updateContestedEngagementZones(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            BattleGroupState allyGroup,
            BattleGroupState enemyGroup,
            float frameOx, float frameOy,
            float ax, float ay,
            float px, float py,
            float rScale,
            float now) {
        if (myGroup == null || myGroup.engagementZones == null) return;

        // Snapshot previous active engagement zones for sticky persistentId & objective continuity
        int prevCount = 0;
        for (int i = 0; i < DivisionModel.OtcEngagementZone.MAX_ZONES; i++) {
            DivisionModel.OtcEngagementZone ez = myGroup.engagementZones[i];
            if (ez.active && ez.persistentId > 0 && (now - ez.lastActiveTime) <= 4.0f) {
                SCRATCH_EZ_PREV_X[prevCount] = ez.center.x;
                SCRATCH_EZ_PREV_Y[prevCount] = ez.center.y;
                SCRATCH_EZ_PREV_ID[prevCount] = ez.persistentId;
                PREV_FRONT[prevCount] = ez.frontKey;
                PREV_LEAD[prevCount] = ez.primaryEnemyDivision;
                SCRATCH_EZ_PREV_TITLE[prevCount] = ez.zoneTitle;
                SCRATCH_EZ_PREV_OBJ[prevCount] = ez.anchorObjective;
                SCRATCH_EZ_PREV_USED[prevCount] = false;
                prevCount++;
            }
            ez.reset();
        }
        myGroup.activeEngagementZoneCount = 0;
        for (int i = 0, n = myGroup.divisions.size(); i < n; i++) {
            DivisionState d = myGroup.divisions.get(i);
            if (d != null) {
                d.activeEngagementZoneIndex = -1;
                d.activeEngagementZoneTtaSec = 99f;
            }
        }
        if (enemyGroup == null) return;

        // 1. Gather FoW-visible combat-effective enemy divisions + visible-only ship kinematics (C2-INV-33)
        List<DivisionState> effEnemies = getEffectiveEnemyDivisions(engine, enemyGroup);
        int eCnt = 0;
        for (int i = 0, n = effEnemies.size(); i < n && eCnt < MAX_EZ_ENEMY; i++) {
            DivisionState ed = effEnemies.get(i);
            if (ed == null || !ed.isCombatEffective() || !isDivisionVisibleToSide(engine, myGroup.side, ed)) continue;
            Vector2f ep = getVisibleCentroidOrNullForSide(engine, myGroup.side, ed);
            if (ep == null) continue;
            float eTsf = getVisibleTsfPowerForSide(engine, myGroup.side, ed) * Math.max(0.35f, ed.combatThreatWeight);
            if (eTsf < 2.5f) continue;

            float vxSum = 0f;
            float vySum = 0f;
            float spdSum = 0f;
            float fluxSum = 0f;
            float rangeSum = 0f;
            float wSum = 0f;
            float distSqSum = 0f;
            int visCnt = 0;
            int visUnavailCnt = 0;
            for (int m = 0, mn = ed.members.size(); m < mn; m++) {
                ShipAPI es = ed.members.get(m);
                if (es == null || !es.isAlive() || es.isHulk() || es.isExpired()) continue;
                if (!isShipVisibleToSide(engine, myGroup.side, es)) continue;
                visCnt++;
                float sw = Math.max(1f, BattlefieldFirepowerEvaluator.computeEffectiveShipCombatPower(es));
                if (es.getVelocity() != null) {
                    vxSum += es.getVelocity().x * sw;
                    vySum += es.getVelocity().y * sw;
                }
                spdSum += ShipCaptainAI.resolveUngovernedMaxSpeed(es) * sw;
                float flx = Math.max(0f, Math.min(1f, es.getFluxLevel()));
                fluxSum += flx * sw;
                rangeSum += estimateVisibleShipEngageRange(es, rScale) * sw;
                wSum += sw;
                if (es.getLocation() != null) {
                    float ddx = es.getLocation().x - ep.x;
                    float ddy = es.getLocation().y - ep.y;
                    distSqSum += ddx * ddx + ddy * ddy;
                }
                boolean ventingOrOverloaded = es.getFluxTracker() != null
                        && (es.getFluxTracker().isVenting() || es.getFluxTracker().isOverloaded());
                if (DivisionState.isShipUnable(es) || ventingOrOverloaded) {
                    visUnavailCnt++;
                }
            }
            if (visCnt <= 0 || wSum <= 0f) continue;
            float visSpread = (float) Math.sqrt(distSqSum / visCnt);
            float visRange = rangeSum / wSum;
            SCRATCH_EZ_EDIV[eCnt] = ed;
            SCRATCH_EZ_EX[eCnt] = ep.x;
            SCRATCH_EZ_EY[eCnt] = ep.y;
            SCRATCH_EZ_EVX[eCnt] = vxSum / wSum;
            SCRATCH_EZ_EVY[eCnt] = vySum / wSum;
            SCRATCH_EZ_ESPREAD[eCnt] = visSpread;
            SCRATCH_EZ_ESPD[eCnt] = Math.max(35f, spdSum / wSum);
            SCRATCH_EZ_EFLUX[eCnt] = fluxSum / wSum;
            SCRATCH_EZ_ERANGE[eCnt] = visRange;
            SCRATCH_EZ_EVIS_UNAVAIL[eCnt] = (ed.archetype == DivisionArchetype.SERVICE_GROUP)
                    || (visUnavailCnt * 2 >= visCnt);
            SCRATCH_EZ_ETSF[eCnt] = eTsf;
            SCRATCH_EZ_EGUN[eCnt] = Math.max(700f * rScale, visRange + visSpread * 0.5f);
            SCRATCH_EZ_CROSS_SLOT[eCnt] = -1;
            SCRATCH_EZ_CROSS_ETA[eCnt] = Float.MAX_VALUE;
            SCRATCH_EZ_PARENT[eCnt] = eCnt;
            SCRATCH_EZ_ROOT_TO_SLOT[eCnt] = -1;
            eCnt++;
        }
        if (eCnt == 0) return;

        // 2. Diameter-bounded mutual-support tactical coupling (Spec 01 C2-INV-24):
        //    Two enemy divisions belong to the same Engagement Zone only when their weapon envelopes mutually support
        //    (dist <= min(2450u * rScale, max(1500u * rScale, 0.72 * (gunA + gunB)))) AND uniting their components keeps
        //    the combined cluster span <= 3400u * rScale (preventing single-linkage chaining across an entire battle line).
        float maxClusterDiamSq = (3400f * rScale) * (3400f * rScale);
        for (int i = 0; i < eCnt; i++) {
            for (int j = i + 1; j < eCnt; j++) {
                float dx = SCRATCH_EZ_EX[i] - SCRATCH_EZ_EX[j];
                float dy = SCRATCH_EZ_EY[i] - SCRATCH_EZ_EY[j];
                float mergeDist = Math.max(1500f * rScale, (SCRATCH_EZ_EGUN[i] + SCRATCH_EZ_EGUN[j]) * 0.72f);
                mergeDist = Math.min(2450f * rScale, mergeDist);
                if (dx * dx + dy * dy <= mergeDist * mergeDist) {
                    int ri = findEzRoot(i);
                    int rj = findEzRoot(j);
                    if (ri != rj) {
                        boolean withinDiam = true;
                        for (int a = 0; a < eCnt && withinDiam; a++) {
                            if (findEzRoot(a) != ri) continue;
                            for (int b = 0; b < eCnt; b++) {
                                if (findEzRoot(b) != rj) continue;
                                float sdx = SCRATCH_EZ_EX[a] - SCRATCH_EZ_EX[b];
                                float sdy = SCRATCH_EZ_EY[a] - SCRATCH_EZ_EY[b];
                                if (sdx * sdx + sdy * sdy > maxClusterDiamSq) {
                                    withinDiam = false;
                                    break;
                                }
                            }
                        }
                        if (withinDiam) {
                            SCRATCH_EZ_PARENT[rj] = ri;
                        }
                    }
                }
            }
        }

        splitLocalFronts(myGroup, allyGroup, eCnt, prevCount, px, py, rScale);

        // 3. Aggregate raw spatial components (enemy CoG, primary enemy, flank score; TTA reach partitioning runs after Step 4)
        int rawClusters = 0;
        for (int i = 0; i < DivisionModel.OtcEngagementZone.MAX_ZONES; i++) {
            SCRATCH_EZ_SUM_EX[i] = 0f;
            SCRATCH_EZ_SUM_EY[i] = 0f;
            SCRATCH_EZ_SUM_EW[i] = 0f;
            SCRATCH_EZ_EVX_SUM[i] = SCRATCH_EZ_EVY_SUM[i] = 0f;
            SCRATCH_EZ_FVX_SUM[i] = SCRATCH_EZ_FVY_SUM[i] = 0f;
            SCRATCH_EZ_SUM_FX[i] = 0f;
            SCRATCH_EZ_SUM_FY[i] = 0f;
            SCRATCH_EZ_SUM_FW[i] = 0f;
            SCRATCH_EZ_BEST_ETSF[i] = 0f;
            SCRATCH_EZ_BEST_FTSF[i] = 0f;
        }
        for (int i = 0; i < eCnt; i++) {
            int root = findEzRoot(i);
            int slot = SCRATCH_EZ_ROOT_TO_SLOT[root];
            if (slot < 0) {
                if (rawClusters < DivisionModel.OtcEngagementZone.MAX_ZONES) {
                    slot = rawClusters++;
                    SCRATCH_EZ_ROOT_TO_SLOT[root] = slot;
                } else {
                    // Fold overflow enemy contact into nearest existing slot
                    float bestD2 = Float.MAX_VALUE;
                    slot = 0;
                    for (int s = 0; s < rawClusters; s++) {
                        float cx = SCRATCH_EZ_SUM_EX[s] / Math.max(1f, SCRATCH_EZ_SUM_EW[s]);
                        float cy = SCRATCH_EZ_SUM_EY[s] / Math.max(1f, SCRATCH_EZ_SUM_EW[s]);
                        float dx = SCRATCH_EZ_EX[i] - cx;
                        float dy = SCRATCH_EZ_EY[i] - cy;
                        float d2 = dx * dx + dy * dy;
                        if (d2 < bestD2) {
                            bestD2 = d2;
                            slot = s;
                        }
                    }
                }
            }
            // Persist resolved slot back onto root so all members lookup O(1)
            SCRATCH_EZ_ROOT_TO_SLOT[root] = slot;
            float w = SCRATCH_EZ_ETSF[i];
            SCRATCH_EZ_SUM_EX[slot] += SCRATCH_EZ_EX[i] * w;
            SCRATCH_EZ_SUM_EY[slot] += SCRATCH_EZ_EY[i] * w;
            SCRATCH_EZ_SUM_EW[slot] += w;
            SCRATCH_EZ_EVX_SUM[slot] += SCRATCH_EZ_EVX[i] * w;
            SCRATCH_EZ_EVY_SUM[slot] += SCRATCH_EZ_EVY[i] * w;
            DivisionModel.OtcEngagementZone ez = myGroup.engagementZones[slot];
            ez.frontKey = FRONT_KEY[i];
            ez.addContact(SCRATCH_EZ_EDIV[i]);
            if (w > SCRATCH_EZ_BEST_ETSF[slot]) {
                SCRATCH_EZ_BEST_ETSF[slot] = w;
                ez.primaryEnemyDivision = SCRATCH_EZ_EDIV[i];
            }
            float peerSupport = 0f;
            float supportDistSq = (1550f * rScale) * (1550f * rScale);
            for (int j = 0; j < eCnt; j++) {
                if (j == i) continue;
                float pdx = SCRATCH_EZ_EX[i] - SCRATCH_EZ_EX[j];
                float pdy = SCRATCH_EZ_EY[i] - SCRATCH_EZ_EY[j];
                if (pdx * pdx + pdy * pdy <= supportDistSq) {
                    peerSupport += SCRATCH_EZ_ETSF[j];
                }
            }
            boolean visExposedFlank = (peerSupport < 12f) && (SCRATCH_EZ_EFLUX[i] >= 0.35f || peerSupport <= 0.1f);
            float supportCov = Math.min(1.0f, peerSupport / Math.max(12f, w * 0.75f));
            float flankOpp = (visExposedFlank ? 22f : 0f) + Math.max(0f, 1.0f - supportCov) * 16f;
            if (flankOpp > ez.exposedFlankScore) {
                ez.exposedFlankScore = flankOpp;
            }
        }

        // Finalize initial enemy CoG and bounding radius for each candidate cluster
        for (int s = 0; s < rawClusters; s++) {
            DivisionModel.OtcEngagementZone ez = myGroup.engagementZones[s];
            float ew = Math.max(1f, SCRATCH_EZ_SUM_EW[s]);
            ez.enemyCog.set(SCRATCH_EZ_SUM_EX[s] / ew, SCRATCH_EZ_SUM_EY[s] / ew);
            float maxR = 650f * rScale;
            for (int i = 0; i < eCnt; i++) {
                int root = findEzRoot(i);
                if (SCRATCH_EZ_ROOT_TO_SLOT[root] != s) continue;
                float dx = SCRATCH_EZ_EX[i] - ez.enemyCog.x;
                float dy = SCRATCH_EZ_EY[i] - ez.enemyCog.y;
                float r = (float) Math.sqrt(dx * dx + dy * dy) + Math.max(320f * rScale, SCRATCH_EZ_ESPREAD[i] + 240f * rScale);
                if (r > maxR) maxR = r;
            }
            ez.radius = Math.min(2400f * rScale, maxR);
        }

        // 4. Couple Friendly + Allied divisions to clusters via physical Time-to-Action (TTA)!
        //    A cluster becomes an active contested Engagement Zone ONLY if at least one friendly/allied division is
        //    within a 15-second closing horizon (TTA <= 15s) or actively targeting an enemy in that cluster (no distant
        //    uncontested FoW blips pretending to be active firefights!).
        for (int pass = 0; pass < 2; pass++) {
            BattleGroupState grp = (pass == 0) ? myGroup : allyGroup;
            if (grp == null) continue;
            boolean isOwn = (pass == 0);
            for (int i = 0, n = grp.divisions.size(); i < n; i++) {
                DivisionState d = grp.divisions.get(i);
                if (d == null || !d.isCombatEffective() || d.centroid == null) continue;
                if (d.archetype == DivisionArchetype.SERVICE_GROUP) continue;
                boolean isCarrier = d.archetype != null && d.archetype.isCarrierArchetype();
                float rawTsf = Math.max(0f, d.getLiveTsfPower());
                float tsf = isCarrier ? (rawTsf * 0.45f) : rawTsf;

                int targetClusterSlot = -1;
                if (d.targetEnemyDivision != null) {
                    for (int ei = 0; ei < eCnt; ei++) {
                        if (SCRATCH_EZ_EDIV[ei] == d.targetEnemyDivision) {
                            targetClusterSlot = SCRATCH_EZ_ROOT_TO_SLOT[findEzRoot(ei)];
                            break;
                        }
                    }
                }
                int bestSlot = -1;
                float bestTta = 999f;
                for (int s = 0; s < rawClusters; s++) {
                    DivisionModel.OtcEngagementZone ez = myGroup.engagementZones[s];
                    float tta = computeDivisionTimeToActionSec(d, ez.enemyCog, ez.radius, rScale);
                    // Bias toward the cluster containing d's explicit targetEnemyDivision (any member, not just primary!)
                    boolean targetsCluster = (s == targetClusterSlot);
                    float scoreTta = targetsCluster ? Math.max(0f, tta - 2.5f) : tta;
                    boolean tiedHere = bestSlot >= 0 && scoreTta == bestTta && ez.frontKey != 0
                            && ez.frontKey == myGroup.engagementZones[bestSlot].frontKey;
                    if (scoreTta < bestTta || (tiedHere && (targetsCluster || (bestSlot != targetClusterSlot
                            && DivisionUiWidgets.distance(d.centroid, ez.enemyCog)
                            < DivisionUiWidgets.distance(d.centroid, myGroup.engagementZones[bestSlot].enemyCog))))) {
                        bestTta = scoreTta;
                        bestSlot = s;
                    }
                }
                if (bestSlot < 0) continue;
                DivisionModel.OtcEngagementZone bestEz = myGroup.engagementZones[bestSlot];
                float trueTta = computeDivisionTimeToActionSec(d, bestEz.enemyCog, bestEz.radius, rScale);

                if (isOwn && trueTta <= 22.0f) {
                    d.activeEngagementZoneIndex = bestSlot;
                    d.activeEngagementZoneTtaSec = trueTta;
                }

                boolean isHeavyMain = !isCarrier && (d.isDurableLineAnvil()
                        || (d.archetype != null && (d.archetype.isHeavyLineArchetype()
                                || d.archetype == DivisionArchetype.CRUISER_DIVISION)));
                if (trueTta <= 3.5f) {
                    float eff = tsf * computeEngagedNowWeight(d);
                    bestEz.engagedFriendlyTsfNow += eff;
                    if (!isCarrier) {
                        bestEz.engagedFriendlyDivCount++;
                        SCRATCH_EZ_SUM_FX[bestSlot] += d.centroid.x * eff;
                        SCRATCH_EZ_SUM_FY[bestSlot] += d.centroid.y * eff;
                        SCRATCH_EZ_SUM_FW[bestSlot] += eff;
                        SCRATCH_EZ_FVX_SUM[bestSlot] += d.velocity.x * eff;
                        SCRATCH_EZ_FVY_SUM[bestSlot] += d.velocity.y * eff;
                        if (isOwn && rawTsf > SCRATCH_EZ_BEST_FTSF[bestSlot]) {
                            SCRATCH_EZ_BEST_FTSF[bestSlot] = rawTsf;
                            bestEz.leadFriendlyDivision = d;
                        }
                    }
                } else if (!isDivisionHeldOrUnavailableForImmediateArrival(grp, d, bestEz.enemyCog, rScale, now)) {
                    boolean late = trueTta > 15f;
                    boolean closing = false;
                    boolean approachingFront = trueTta <= 30f && !isCarrier && d.effectiveEngagementLevel < 0.25f
                            && (targetClusterSlot < 0 || targetClusterSlot == bestSlot);
                    if (!late || approachingFront) {
                        float arrival = tsf * arrivalDiscount(trueTta);
                        float ew = Math.max(1f, SCRATCH_EZ_SUM_EW[bestSlot]);
                        boolean diverted = targetClusterSlot >= 0 && targetClusterSlot != bestSlot
                                && d.effectiveEngagementLevel >= 0.25f;
                        boolean blocked = targetClusterSlot == bestSlot && d.frontageSaturatedUntil > now
                                && d.frontageSaturatedTargetId != null && d.frontageSaturatedTargetId.equals(d.targetEnemyDivision.id);
                        float deferred = diverted || blocked ? arrival : deferredArrival(engine, -1, d,
                                d.centroid.x, d.centroid.y, d.weightedTimeSpeed > 15f ? d.weightedTimeSpeed : d.avgMaxSpeed,
                                bestEz.enemyCog, SCRATCH_EZ_EVX_SUM[bestSlot] / ew, SCRATCH_EZ_EVY_SUM[bestSlot] / ew,
                                trueTta, tsf);
                        if (late) bestEz.lateFriendly += Math.max(0f, arrival - deferred);
                        else {
                            bestEz.inboundFriendlyTsf15s += arrival;
                            bestEz.deferredFriendly += deferred;
                        }
                        closing = approachingFront && arrival > 0f && deferred < arrival * 0.5f
                                && (bestEz.enemyCog.x - d.centroid.x) * d.velocity.x
                                 + (bestEz.enemyCog.y - d.centroid.y) * d.velocity.y > 0f;
                    }
                    if (isOwn && isHeavyMain && trueTta <= 90.0f) {
                        // Other zones may use this division's reach, but only its best clash can name it.
                        if (bestEz.primaryArrivalEtaSec < 0f || trueTta < bestEz.primaryArrivalEtaSec) {
                            bestEz.primaryArrivalEtaSec = trueTta;
                            bestEz.primaryArrivalDivision = d;
                        }
                        // A nearer stationary line can own the raw ETA without offering cover.
                        if (closing && (bestEz.closingLine == null || trueTta < bestEz.closingLineEtaSec)) {
                            bestEz.closingLine = d;
                            bestEz.closingLineEtaSec = trueTta;
                        }
                        if (bestEz.mainBodyArrivalEtaSec < 0f || trueTta < bestEz.mainBodyArrivalEtaSec) {
                            bestEz.mainBodyArrivalEtaSec = trueTta;
                            bestEz.inboundMainBodyDivision = d;
                        }
                    }
                }

                // Also evaluate closing heavy main-body ETA against secondary clusters so a major enemy formation
                // never blinks out of the Battle Zones overlay purely because our heavy line nudged closer to a neighbor!
                if (isOwn && isHeavyMain && rawClusters > 1) {
                    for (int s = 0; s < rawClusters; s++) {
                        if (s == bestSlot) continue;
                        DivisionModel.OtcEngagementZone ez = myGroup.engagementZones[s];
                        if (isDivisionHeldOrUnavailableForImmediateArrival(grp, d, ez.enemyCog, rScale, now)) continue;
                        float sTta = computeDivisionTimeToActionSec(d, ez.enemyCog, ez.radius, rScale);
                        if (sTta > 3.5f && sTta <= 45.0f
                                && (ez.mainBodyArrivalEtaSec < 0f || sTta < ez.mainBodyArrivalEtaSec)) {
                            ez.mainBodyArrivalEtaSec = sTta;
                            ez.inboundMainBodyDivision = d;
                        }
                    }
                }
            }
            // Spec 01 C2-INV-37: Friendly/allied Station Bastions whose guns cover a cluster anchor its immediate defense
            // (never counted as 15s mobile inbound reinforcements since bastions are immobile).
            List<DivisionState> bastions = BattlefieldFirepowerEvaluator.syncAndGetStationBastionsForGroup(engine, grp);
            for (int bi = 0, bn = bastions.size(); bi < bn; bi++) {
                DivisionState sb = bastions.get(bi);
                if (sb == null || !sb.isCombatEffective() || sb.centroid == null) continue;
                float sbTsf = Math.max(0f, sb.getLiveTsfPower());
                if (sbTsf < 1f) continue;
                for (int s = 0; s < rawClusters; s++) {
                    DivisionModel.OtcEngagementZone ez = myGroup.engagementZones[s];
                    if (computeDivisionTimeToActionSec(sb, ez.enemyCog, ez.radius, rScale) <= 3.5f) {
                        ez.engagedFriendlyTsfNow += sbTsf;
                        ez.engagedFriendlyDivCount++;
                        SCRATCH_EZ_SUM_FX[s] += sb.centroid.x * sbTsf;
                        SCRATCH_EZ_SUM_FY[s] += sb.centroid.y * sbTsf;
                        SCRATCH_EZ_SUM_FW[s] += sbTsf;
                        if (isOwn && sbTsf > SCRATCH_EZ_BEST_FTSF[s]) {
                            SCRATCH_EZ_BEST_FTSF[s] = sbTsf;
                            ez.leadFriendlyDivision = sb;
                        }
                    }
                }
            }
        }

        // 4b. Reach-partitioned Hostile Now vs Inbound 15s (Spec 01 C2-INV-24):
        //     Measure every visible enemy division's physical weapon-reach TTA against each zone's active friendly front
        //     (friendlyCog when engaged friendlies are in contact; enemyCog when friendlies are still closing from 4..15s).
        //     Rear-echelon enemy divisions inside the same cluster at 3.5s < TTA <= 15s properly register in
        //     inboundHostileTsf15s instead of inflating immediate engagedHostileTsfNow and blinding 15s threat growth.
        for (int s = 0; s < rawClusters; s++) {
            DivisionModel.OtcEngagementZone ez = myGroup.engagementZones[s];
            boolean hasEngagedFriendlies = SCRATCH_EZ_SUM_FW[s] > 1.0f;
            if (hasEngagedFriendlies) {
                ez.friendlyCog.set(
                        SCRATCH_EZ_SUM_FX[s] / SCRATCH_EZ_SUM_FW[s],
                        SCRATCH_EZ_SUM_FY[s] / SCRATCH_EZ_SUM_FW[s]);
            } else {
                ez.friendlyCog.set(frameOx, frameOy);
            }
            Vector2f frontAnchor = hasEngagedFriendlies ? ez.friendlyCog : ez.enemyCog;
            float frontRad = hasEngagedFriendlies ? Math.min(720f * rScale, ez.radius * 0.55f) : ez.radius * 0.65f;

            int closestSameClusterIdx = -1;
            float closestSameClusterTta = Float.MAX_VALUE;
            float deferredLead = 0f;
            for (int i = 0; i < eCnt; i++) {
                int slot = SCRATCH_EZ_ROOT_TO_SLOT[findEzRoot(i)];
                DivisionState ed = SCRATCH_EZ_EDIV[i];
                float w = SCRATCH_EZ_ETSF[i];
                float ttaE = computeVisibleEnemyTimeToActionSec(
                        ed,
                        SCRATCH_EZ_EX[i], SCRATCH_EZ_EY[i],
                        SCRATCH_EZ_EVX[i], SCRATCH_EZ_EVY[i],
                        SCRATCH_EZ_ESPREAD[i],
                        SCRATCH_EZ_ESPD[i],
                        SCRATCH_EZ_EFLUX[i],
                        SCRATCH_EZ_ERANGE[i],
                        frontAnchor, frontRad, rScale);
                // A distant wave belongs to its own engaged clash, or ONE reachable
                // neighboring front. A nearer 15s assignment always takes precedence.
                if (hasEngagedFriendlies && ttaE > 15f && ttaE <= 30f && !SCRATCH_EZ_EVIS_UNAVAIL[i]
                        && (ed.archetype == null || !ed.archetype.isCarrierArchetype())
                        && (slot == s || (SCRATCH_EZ_SUM_FW[slot] <= 1f && SCRATCH_EZ_EFLUX[i] < 0.35f
                            && myGroup.engagementZones[slot].inboundFriendlyTsf15s < 2.5f))
                        && ttaE < SCRATCH_EZ_CROSS_ETA[i]
                        && (frontAnchor.x - SCRATCH_EZ_EX[i]) * SCRATCH_EZ_EVX[i]
                         + (frontAnchor.y - SCRATCH_EZ_EY[i]) * SCRATCH_EZ_EVY[i] > 0f) {
                    SCRATCH_EZ_CROSS_ETA[i] = ttaE;
                    SCRATCH_EZ_CROSS_SLOT[i] = s;
                }
                if (slot == s) {
                    if (ttaE < closestSameClusterTta) {
                        closestSameClusterTta = ttaE;
                        closestSameClusterIdx = i;
                    }
                    if (!hasEngagedFriendlies || ttaE <= 3.5f) {
                        ez.engagedHostileTsfNow += w;
                        ez.engagedEnemyDivCount++;
                    } else if (ttaE <= 15.0f) {
                        ez.inboundHostileTsf15s += w * computeHorizon15sInboundDiscount(ttaE);
                        float deferred = deferredHostileArrival(engine, myGroup.side, i, s, frontAnchor, ttaE);
                        ez.deferredHostile += deferred;
                        if (closestSameClusterIdx == i) deferredLead = deferred;
                    }
                } else {
                    if (ttaE <= 15.0f && !SCRATCH_EZ_EVIS_UNAVAIL[i]) {
                        float visDx = SCRATCH_EZ_EX[i] - frontAnchor.x;
                        float visDy = SCRATCH_EZ_EY[i] - frontAnchor.y;
                        float visDistToFront = (float) Math.sqrt(visDx * visDx + visDy * visDy);
                        boolean engagedInOwnCluster = (slot >= 0 && slot < DivisionModel.OtcEngagementZone.MAX_ZONES
                                && SCRATCH_EZ_SUM_FW[slot] > 1.0f)
                                || SCRATCH_EZ_EFLUX[i] >= 0.35f;
                        boolean pinnedElsewhere = engagedInOwnCluster
                                && visDistToFront > Math.max(1750f * rScale, SCRATCH_EZ_ERANGE[i] * 1.35f);
                        if (!pinnedElsewhere) {
                            float eta = Math.max(3.8f, ttaE);
                            float arrival = w * computeHorizon15sInboundDiscount(eta);
                            ez.inboundHostileTsf15s += arrival;
                            ez.deferredHostile += arrival;
                            if (hasEngagedFriendlies && !engagedInOwnCluster && slot >= 0 && slot < rawClusters
                                    && myGroup.engagementZones[slot].inboundFriendlyTsf15s < 2.5f
                                    && eta < SCRATCH_EZ_CROSS_ETA[i]) {
                                SCRATCH_EZ_CROSS_ETA[i] = eta;
                                SCRATCH_EZ_CROSS_SLOT[i] = s;
                            }
                        }
                    }
                }
            }
            // If friendlies are inside TTA <= 3.5s of the cluster bounding circle while individual enemy centroids sit just
            // beyond 3.5s from friendlyCog, anchor engagedHostileTsfNow on the nearest lead enemy division in the cluster.
            if (hasEngagedFriendlies && ez.engagedHostileTsfNow < 1.0f && closestSameClusterIdx >= 0) {
                float wLead = SCRATCH_EZ_ETSF[closestSameClusterIdx];
                if (SCRATCH_EZ_CROSS_SLOT[closestSameClusterIdx] == s) SCRATCH_EZ_CROSS_SLOT[closestSameClusterIdx] = -1;
                ez.engagedHostileTsfNow += wLead;
                ez.engagedEnemyDivCount++;
                if (closestSameClusterTta > 3.5f && closestSameClusterTta <= 15.0f) {
                    ez.inboundHostileTsf15s = Math.max(0f,
                            ez.inboundHostileTsf15s - wLead * computeHorizon15sInboundDiscount(closestSameClusterTta));
                    ez.deferredHostile = Math.max(0f, ez.deferredHostile - deferredLead);
                }
            }
        }

        // Adjacent reach is a warning, not multiple copies of one reinforcement. Only a
        // free contact can contribute to another front, and only at its best reachable one.
        for (int i = 0; i < eCnt; i++) {
            int s = SCRATCH_EZ_CROSS_SLOT[i];
            if (s < 0) continue;
            var ez = myGroup.engagementZones[s];
            float eta = SCRATCH_EZ_CROSS_ETA[i];
            float available = SCRATCH_EZ_ETSF[i] * arrivalDiscount(eta)
                    - deferredHostileArrival(engine, myGroup.side, i, s, ez.friendlyCog, eta);
            if (eta > 15f) ez.lateHostile += Math.max(0f, available);
            else ez.deferredHostile = Math.max(0f, ez.deferredHostile - available);
        }

        // 5. Filter to genuinely contested / closing clashes (with sticky-ID exit hysteresis), compute Clash Center,
        //    enforce 1-to-1 objective ownership with hysteresis, and assign clean unique military titles.
        List<com.fs.starfarer.api.combat.BattleObjectiveAPI> objectives = (engine != null) ? engine.getObjectives() : null;
        int activeCount = 0;
        for (int s = 0; s < rawClusters; s++) {
            DivisionModel.OtcEngagementZone ez = myGroup.engagementZones[s];
            // Compute provisional center first so sticky persistentId matching works before exit-hysteresis gating
            if (SCRATCH_EZ_SUM_FW[s] > 1f) {
                ez.friendlyCog.set(SCRATCH_EZ_SUM_FX[s] / SCRATCH_EZ_SUM_FW[s], SCRATCH_EZ_SUM_FY[s] / SCRATCH_EZ_SUM_FW[s]);
                ez.center.set(ez.friendlyCog.x * 0.42f + ez.enemyCog.x * 0.58f,
                        ez.friendlyCog.y * 0.42f + ez.enemyCog.y * 0.58f);
            } else {
                ez.friendlyCog.set(frameOx, frameOy);
                ez.center.set(ez.enemyCog);
            }

            // Match sticky persistentId from previous tick
            int matchedPrevIdx = -1;
            float bestPrevD = 2200f * rScale;
            for (int p = 0; p < prevCount; p++) {
                if (SCRATCH_EZ_PREV_USED[p]) continue;
                float dx = ez.center.x - SCRATCH_EZ_PREV_X[p];
                float dy = ez.center.y - SCRATCH_EZ_PREV_Y[p];
                float d = (float) Math.sqrt(dx * dx + dy * dy);
                if (d <= bestPrevD) {
                    bestPrevD = d;
                    matchedPrevIdx = p;
                }
            }
            boolean wasActive = (matchedPrevIdx >= 0);
            float totalHostileTsf = ez.engagedHostileTsfNow + ez.inboundHostileTsf15s;
            boolean tinyRemnant = totalHostileTsf < 6.0f;
            boolean contestedOrClosing;
            if (tinyRemnant) {
                contestedOrClosing = (ez.engagedFriendlyTsfNow >= 2.5f)
                        || (ez.inboundFriendlyTsf15s >= (wasActive ? 4.0f : 8.0f));
            } else if (wasActive) {
                contestedOrClosing = (ez.engagedFriendlyTsfNow >= 1.5f)
                        || (ez.inboundFriendlyTsf15s >= 2.5f)
                        || (myGroup.mainBodyContactDeveloped && totalHostileTsf >= 12f
                                && ez.mainBodyArrivalEtaSec > 0f && ez.mainBodyArrivalEtaSec <= 32f);
            } else {
                contestedOrClosing = (ez.engagedFriendlyTsfNow >= 2.5f)
                        || (ez.inboundFriendlyTsf15s >= 5.0f)
                        || (myGroup.mainBodyContactDeveloped && ez.engagedHostileTsfNow >= 18f
                                && ez.mainBodyArrivalEtaSec > 0f && ez.mainBodyArrivalEtaSec <= 24f);
            }
            if (!contestedOrClosing) {
                ez.reset();
                continue;
            }
            ez.active = true;
            ez.lastActiveTime = now;

            if (SCRATCH_EZ_SUM_FW[s] > 1f) {
                float halfSpan = 0.5f * DivisionUiWidgets.distance(ez.friendlyCog, ez.enemyCog) + 420f * rScale;
                float maxCap = (totalHostileTsf < 8.0f) ? (1450f * rScale) : (2600f * rScale);
                ez.radius = Math.min(maxCap, Math.max(ez.radius, halfSpan));
            } else if (totalHostileTsf < 8.0f) {
                ez.radius = Math.min(1350f * rScale, ez.radius);
            }

            float relX = ez.center.x - frameOx;
            float relY = ez.center.y - frameOy;
            ez.frameS = relX * ax + relY * ay;
            ez.frameU = relX * px + relY * py;
            ez.exposedEnemyFlankSide = (ez.exposedFlankScore >= 16f)
                    ? (ez.frameU < -120f ? -1 : (ez.frameU > 120f ? 1 : 0))
                    : 0;

            // Detect Battle 2's Vanguard / Outpost Trap: light forward forces severely outgunned right now while heavy
            // cruisers/capitals are > 10s away!
            float immRatio = ez.getImmediateForceRatio();
            float horRatio = ez.getHorizon15sForceRatio();
            boolean leadIsLight = ez.leadFriendlyDivision != null
                    && !ez.leadFriendlyDivision.isDurableLineAnvil()
                    && (ez.leadFriendlyDivision.archetype == null
                            || ez.leadFriendlyDivision.archetype.isFrigateArchetype()
                            || ez.leadFriendlyDivision.archetype.isDestroyerArchetype());
            ez.vanguardOutgunnedTrap = ez.engagedFriendlyTsfNow >= 2.5f
                    && ez.engagedHostileTsfNow >= 16f
                    && immRatio < 0.65f
                    && horRatio < 0.85f
                    && (leadIsLight || ez.mainBodyArrivalEtaSec > 10.0f);

            com.fs.starfarer.api.combat.BattleObjectiveAPI prevObj = null;
            if (matchedPrevIdx >= 0) {
                SCRATCH_EZ_PREV_USED[matchedPrevIdx] = true;
                ez.persistentId = SCRATCH_EZ_PREV_ID[matchedPrevIdx];
                String prevTitle = SCRATCH_EZ_PREV_TITLE[matchedPrevIdx];
                ez.zoneTitle = prevTitle != null ? prevTitle : "";
                prevObj = SCRATCH_EZ_PREV_OBJ[matchedPrevIdx];
            } else {
                ez.persistentId = myGroup.nextEngagementZonePersistentId++;
                ez.zoneTitle = "";
            }

            // Match nearby objective with enter/keep hysteresis so a continuous clash over an objective never flips
            // back and forth between the objective name and PORT/STBD FLANK!
            SCRATCH_EZ_OBJ_DIST[s] = Float.MAX_VALUE;
            SCRATCH_EZ_OBJ_INCUMBENT[s] = false;
            if (objectives != null) {
                float enterObjD = Math.max(1250f * rScale, Math.min(2050f * rScale, ez.radius * 0.95f));
                float keepObjD = Math.max(1750f * rScale, Math.min(2550f * rScale, ez.radius * 1.25f));
                float bestObjD = Float.MAX_VALUE;
                for (int oi = 0, on = objectives.size(); oi < on; oi++) {
                    com.fs.starfarer.api.combat.BattleObjectiveAPI obj = objectives.get(oi);
                    if (obj == null || obj.getLocation() == null) continue;
                    float dObj = DivisionUiWidgets.distance(ez.center, obj.getLocation());
                    boolean isIncumbent = (obj == prevObj);
                    float lim = isIncumbent ? keepObjD : enterObjD;
                    if (dObj <= lim && (dObj < bestObjD || (isIncumbent && dObj <= bestObjD + 220f * rScale))) {
                        bestObjD = dObj;
                        ez.anchorObjective = obj;
                        SCRATCH_EZ_OBJ_DIST[s] = dObj;
                        SCRATCH_EZ_OBJ_INCUMBENT[s] = isIncumbent;
                    }
                }
            }

            SCRATCH_EZ_SORT_IDX[activeCount++] = s;
        }

        // Enforce strict 1-to-1 objective ownership across active Engagement Zones (closest/incumbent zone wins;
        // strong 650u incumbent stickiness prevents a brief peripheral skirmish from stealing an objective's name!).
        for (int a = 0; a < activeCount; a++) {
            int sa = SCRATCH_EZ_SORT_IDX[a];
            DivisionModel.OtcEngagementZone za = myGroup.engagementZones[sa];
            if (za.anchorObjective == null) continue;
            for (int b = a + 1; b < activeCount; b++) {
                int sb = SCRATCH_EZ_SORT_IDX[b];
                DivisionModel.OtcEngagementZone zb = myGroup.engagementZones[sb];
                if (zb.anchorObjective == za.anchorObjective) {
                    float effDa = SCRATCH_EZ_OBJ_DIST[sa] - (SCRATCH_EZ_OBJ_INCUMBENT[sa] ? 650f * rScale : 0f);
                    float effDb = SCRATCH_EZ_OBJ_DIST[sb] - (SCRATCH_EZ_OBJ_INCUMBENT[sb] ? 650f * rScale : 0f);
                    if (effDa <= effDb) {
                        zb.anchorObjective = null;
                    } else {
                        za.anchorObjective = null;
                        break;
                    }
                }
            }
        }

        // Compact active zones into [0..activeCount-1] sorted port-to-starboard (frameU ascending) and assign unique titles
        if (activeCount > 0) {
            for (int i = 1; i < activeCount; i++) {
                int keySlot = SCRATCH_EZ_SORT_IDX[i];
                float keyU = myGroup.engagementZones[keySlot].frameU;
                int j = i - 1;
                while (j >= 0 && myGroup.engagementZones[SCRATCH_EZ_SORT_IDX[j]].frameU > keyU) {
                    SCRATCH_EZ_SORT_IDX[j + 1] = SCRATCH_EZ_SORT_IDX[j];
                    j--;
                }
                SCRATCH_EZ_SORT_IDX[j + 1] = keySlot;
            }
            // Remap division activeEngagementZoneIndex to compacted index if needed
            for (int i = 0, n = myGroup.divisions.size(); i < n; i++) {
                DivisionState d = myGroup.divisions.get(i);
                if (d == null || d.activeEngagementZoneIndex < 0) continue;
                int oldSlot = d.activeEngagementZoneIndex;
                int newIdx = -1;
                for (int k = 0; k < activeCount; k++) {
                    if (SCRATCH_EZ_SORT_IDX[k] == oldSlot) {
                        newIdx = k;
                        break;
                    }
                }
                d.activeEngagementZoneIndex = newIdx;
            }
            float fwdY = getBattleGroupForwardDirY(myGroup);
            assignEngagementZoneTitles(myGroup, SCRATCH_EZ_SORT_IDX, activeCount, frameOy, fwdY, rScale);
            // In-place compaction when slots had inactive gaps or reordered
            if (activeCount < rawClusters || (activeCount > 1)) {
                for (int targetIdx = 0; targetIdx < activeCount; targetIdx++) {
                    int srcSlot = SCRATCH_EZ_SORT_IDX[targetIdx];
                    if (srcSlot == targetIdx) continue;
                    DivisionModel.OtcEngagementZone tmp = myGroup.engagementZones[targetIdx];
                    myGroup.engagementZones[targetIdx] = myGroup.engagementZones[srcSlot];
                    myGroup.engagementZones[srcSlot] = tmp;
                    for (int m = targetIdx + 1; m < activeCount; m++) {
                        if (SCRATCH_EZ_SORT_IDX[m] == targetIdx) {
                            SCRATCH_EZ_SORT_IDX[m] = srcSlot;
                        }
                    }
                }
            }
        }
        myGroup.activeEngagementZoneCount = activeCount;
    }

    private static boolean isEzTitleAlreadyUsed(String title, int usedCount) {
        if (title == null) return false;
        for (int i = 0; i < usedCount; i++) {
            if (title.equals(SCRATCH_EZ_USED_TITLES[i])) return true;
        }
        return false;
    }

    private static void assignEngagementZoneTitles(
            BattleGroupState myGroup, int[] sortedSlots, int count, float frameOy, float fwdY, float rScale) {
        boolean usedCenter = false;
        boolean usedPort = false;
        boolean usedStbd = false;
        boolean usedRear = false;
        int usedTitleCount = 0;
        float flankBand = 620f * rScale;

        for (int k = 0; k < count; k++) {
            DivisionModel.OtcEngagementZone ez = myGroup.engagementZones[sortedSlots[k]];
            String prevSpatialTitle = ez.zoneTitle;
            if (ez.anchorObjective != null && ez.anchorObjective.getDisplayName() != null) {
                String objName = ez.anchorObjective.getDisplayName().trim().toUpperCase(java.util.Locale.ROOT);
                if (!objName.isEmpty() && !isEzTitleAlreadyUsed(objName, usedTitleCount)) {
                    ez.zoneTitle = objName;
                    SCRATCH_EZ_USED_TITLES[usedTitleCount++] = objName;
                    continue;
                }
            }
            // Genuine rear-sector check: clash must be BOTH clearly astern along the battle-zone axis AND well astern
            // of our battle-line anchor toward our own deployment edge (with hysteresis so flanking battles ~250u off
            // our beam never flicker into "REAR SECTOR"!).
            boolean wasRear = "REAR SECTOR".equals(prevSpatialTitle);
            float rearSMin = wasRear ? (-400f * rScale) : (-580f * rScale);
            float rearYMin = wasRear ? (-420f * rScale) : (-650f * rScale);
            boolean genuinelyInOurRear = ez.frameS < rearSMin
                    && (ez.center.y - frameOy) * fwdY < rearYMin;

            // Apply +/- 320u * rScale angular hysteresis so a persistent clash does not rename mid-wheel
            if ("CENTER LINE".equals(prevSpatialTitle)
                    && !usedCenter
                    && !genuinelyInOurRear
                    && Math.abs(ez.frameU) <= flankBand + 320f * rScale) {
                ez.zoneTitle = "CENTER LINE";
                usedCenter = true;
                SCRATCH_EZ_USED_TITLES[usedTitleCount++] = ez.zoneTitle;
                continue;
            }
            if ("PORT FLANK".equals(prevSpatialTitle)
                    && !usedPort
                    && !genuinelyInOurRear
                    && ez.frameU < -(flankBand - 280f * rScale)) {
                ez.zoneTitle = "PORT FLANK";
                usedPort = true;
                SCRATCH_EZ_USED_TITLES[usedTitleCount++] = ez.zoneTitle;
                continue;
            }
            if ("STBD FLANK".equals(prevSpatialTitle)
                    && !usedStbd
                    && !genuinelyInOurRear
                    && ez.frameU > (flankBand - 280f * rScale)) {
                ez.zoneTitle = "STBD FLANK";
                usedStbd = true;
                SCRATCH_EZ_USED_TITLES[usedTitleCount++] = ez.zoneTitle;
                continue;
            }
            if (genuinelyInOurRear && !usedRear) {
                ez.zoneTitle = "REAR SECTOR";
                usedRear = true;
            } else if (count == 1 && Math.abs(ez.frameU) <= flankBand * 1.35f) {
                ez.zoneTitle = "CENTER LINE";
                usedCenter = true;
            } else if (ez.frameU < -flankBand) {
                if (!usedPort) {
                    ez.zoneTitle = "PORT FLANK";
                    usedPort = true;
                } else if (!isEzTitleAlreadyUsed("OUTER PORT FLANK", usedTitleCount)) {
                    ez.zoneTitle = "OUTER PORT FLANK";
                } else {
                    ez.zoneTitle = "PORT SECTOR " + (k + 1);
                }
            } else if (ez.frameU > flankBand) {
                if (!usedStbd) {
                    ez.zoneTitle = "STBD FLANK";
                    usedStbd = true;
                } else if (!isEzTitleAlreadyUsed("OUTER STBD FLANK", usedTitleCount)) {
                    ez.zoneTitle = "OUTER STBD FLANK";
                } else {
                    ez.zoneTitle = "STBD SECTOR " + (k + 1);
                }
            } else if (!usedCenter) {
                ez.zoneTitle = "CENTER LINE";
                usedCenter = true;
            } else if (ez.frameU < 0f && !usedPort) {
                ez.zoneTitle = "PORT FLANK";
                usedPort = true;
            } else if (!usedStbd) {
                ez.zoneTitle = "STBD FLANK";
                usedStbd = true;
            } else {
                ez.zoneTitle = "SECTOR " + (k + 1);
            }
            SCRATCH_EZ_USED_TITLES[usedTitleCount++] = ez.zoneTitle;
        }
    }

    /**
     * Exact Starsector combat Fog-of-War vision circle radius for a ship ({@code sightRadiusMod.computeEffective(3000f)}).
     */
    public static float computeEffectiveShipVisionRadius(ShipAPI ship) {
        final float baseVisionRadius = 3000.0f;
        if (ship == null) return baseVisionRadius;
        com.fs.starfarer.api.combat.MutableShipStatsAPI stats = ship.getMutableStats();
        if (stats == null || stats.getSightRadiusMod() == null) return baseVisionRadius;
        float eff = stats.getSightRadiusMod().computeEffective(baseVisionRadius);
        return (Float.isNaN(eff) || Float.isInfinite(eff) || eff <= 50f) ? baseVisionRadius : eff;
    }

    /**
     * Returns true only when at least one FoW-visible live hull of {@code enemyDiv} sits inside the actual combat
     * vision circle of a friendly surface forward-screen / scouting ship (excluding carrier recon strike craft,
     * captured objective pads, or distant flank ships outside the scouts' own vision circles).
     */
    public static boolean isEnemyInsideForwardScoutVisionCircle(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            DivisionState enemyDiv,
            float now) {
        if (myGroup == null || enemyDiv == null || myGroup.divisions.isEmpty() || enemyDiv.members.isEmpty()) {
            return false;
        }
        FogOfWarAPI fog = (engine != null) ? engine.getFogOfWar(myGroup.side) : null;
        for (int i = 0, n = myGroup.divisions.size(); i < n; i++) {
            DivisionState d = myGroup.divisions.get(i);
            if (!isDivisionInForwardReconScreen(d, myGroup, now)) continue;
            List<ShipAPI> scouts = d.members;
            for (int si = 0, sn = scouts.size(); si < sn; si++) {
                ShipAPI sc = scouts.get(si);
                if (sc == null || !sc.isAlive() || sc.isHulk() || sc.isFighter()) continue;
                Vector2f sLoc = sc.getLocation();
                if (sLoc == null) continue;
                float visR = computeEffectiveShipVisionRadius(sc);
                float visRSq = visR * visR;
                for (int ei = 0, en = enemyDiv.members.size(); ei < en; ei++) {
                    ShipAPI es = enemyDiv.members.get(ei);
                    if (es == null || !es.isAlive() || es.isHulk() || es.isFighter()) continue;
                    if (fog != null && !fog.isVisible(es)) continue;
                    Vector2f eLoc = es.getLocation();
                    if (eLoc == null) continue;
                    float dx = eLoc.x - sLoc.x;
                    float dy = eLoc.y - sLoc.y;
                    if (dx * dx + dy * dy <= visRSq) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static void extractBattleZoneLobeFromField(
            DivisionModel.OtcTsfcBattleZoneField field,
            float[] arr,
            float maxVal,
            float activeThreshold,
            float ox, float oy,
            float ax, float ay,
            float px, float py,
            float now,
            boolean hasVisibleEnemies,
            boolean connectedFromPeak,
            DivisionModel.OtcBattleZone outZone) {
        float effThresh = (hasVisibleEnemies && outZone.lastActiveTime > -50f && (now - outZone.lastActiveTime) <= 2.75f)
                ? (activeThreshold * 0.72f)
                : activeThreshold;
        if (maxVal < effThresh) {
            outZone.active = false;
            outZone.peakIntensity = maxVal;
            return;
        }
        final int N = DivisionModel.OtcTsfcBattleZoneField.GRID_N;
        float cut = Math.max(effThresh * 0.85f, maxVal * (connectedFromPeak ? 0.24f : 0.34f));
        float wSum = 0f, wxSum = 0f, wySum = 0f;
        float bestV = -1f, bestX = ox, bestY = oy;
        float minS = Float.MAX_VALUE, maxS = -Float.MAX_VALUE;
        float minU = Float.MAX_VALUE, maxU = -Float.MAX_VALUE;

        if (connectedFromPeak) {
            // Spec 01 C2-INV-21: one flank = one connected region grown from its peak cell (4-neighbour flood fill on
            // pre-allocated scratch), so separate shoulder fragments are never averaged into a centre between them.
            int peakIdx = -1;
            float peakV = -1f;
            for (int i = 0, nCells = N * N; i < nCells; i++) {
                if (arr[i] > peakV) {
                    peakV = arr[i];
                    peakIdx = i;
                }
            }
            if (peakIdx >= 0 && peakV >= cut) {
                java.util.Arrays.fill(SCRATCH_LOBE_VISITED, false);
                int head = 0;
                int tail = 0;
                SCRATCH_LOBE_QUEUE[tail++] = peakIdx;
                SCRATCH_LOBE_VISITED[peakIdx] = true;
                while (head < tail) {
                    int idx = SCRATCH_LOBE_QUEUE[head++];
                    int gx = idx % N;
                    int gy = idx / N;
                    float v = arr[idx];
                    float wx = field.minX + gx * field.stepX;
                    float wy = field.minY + gy * field.stepY;
                    float w = v * v;
                    wSum += w;
                    wxSum += wx * w;
                    wySum += wy * w;
                    if (v > bestV) {
                        bestV = v;
                        bestX = wx;
                        bestY = wy;
                    }
                    float relX = wx - ox;
                    float relY = wy - oy;
                    float s = relX * ax + relY * ay;
                    float u = relX * px + relY * py;
                    if (s < minS) minS = s;
                    if (s > maxS) maxS = s;
                    if (u < minU) minU = u;
                    if (u > maxU) maxU = u;
                    for (int k = 0; k < 4; k++) {
                        int nx = gx + ((k == 0) ? 1 : (k == 1) ? -1 : 0);
                        int ny = gy + ((k == 2) ? 1 : (k == 3) ? -1 : 0);
                        if (nx < 0 || ny < 0 || nx >= N || ny >= N) continue;
                        int nIdx = ny * N + nx;
                        if (SCRATCH_LOBE_VISITED[nIdx] || arr[nIdx] < cut) continue;
                        SCRATCH_LOBE_VISITED[nIdx] = true;
                        SCRATCH_LOBE_QUEUE[tail++] = nIdx;
                    }
                }
            }
        }
        for (int gy = 0; gy < N && !connectedFromPeak; gy++) {
            float wy = field.minY + gy * field.stepY;
            int rowOff = gy * N;
            for (int gx = 0; gx < N; gx++) {
                float v = arr[rowOff + gx];
                if (v < cut) continue;
                float wx = field.minX + gx * field.stepX;
                float w = v * v;
                wSum += w;
                wxSum += wx * w;
                wySum += wy * w;
                if (v > bestV) {
                    bestV = v;
                    bestX = wx;
                    bestY = wy;
                }
                float relX = wx - ox;
                float relY = wy - oy;
                float s = relX * ax + relY * ay;
                float u = relX * px + relY * py;
                if (s < minS) minS = s;
                if (s > maxS) maxS = s;
                if (u < minU) minU = u;
                if (u > maxU) maxU = u;
            }
        }
        if (wSum <= 1e-5f) {
            outZone.active = false;
            return;
        }
        float cx = wxSum / wSum;
        float cy = wySum / wSum;
        outZone.active = true;
        outZone.lastActiveTime = now;
        outZone.peakIntensity = maxVal;
        outZone.center.set(cx, cy);
        outZone.peakPoint.set(bestX, bestY);
        float spanS = Math.max(220f, maxS - minS);
        float spanU = Math.max(220f, maxU - minU);
        outZone.effectiveRadius = Math.max(380f, 0.36f * (spanS + spanU));
    }

    private static DivisionModel.OtcBattleZoneType classifyPointObservedBattleZone(
            DivisionModel.OtcTsfcBattleZoneField field,
            float wx, float wy,
            float anvilCogX, float anvilCogY,
            float ax, float ay,
            float px, float py,
            float rScale,
            DivisionModel.OtcBattleZone zVan,
            DivisionModel.OtcBattleZone zPort,
            DivisionModel.OtcBattleZone zStbd) {
        float relX = wx - anvilCogX;
        float relY = wy - anvilCogY;
        float s = relX * ax + relY * ay;
        float u = relX * px + relY * py;

        if (field != null && field.valid && field.stepX > 1f && field.stepY > 1f) {
            int gx = Math.max(0, Math.min(DivisionModel.OtcTsfcBattleZoneField.GRID_N - 1, Math.round((wx - field.minX) / field.stepX)));
            int gy = Math.max(0, Math.min(DivisionModel.OtcTsfcBattleZoneField.GRID_N - 1, Math.round((wy - field.minY) / field.stepY)));
            int idx = gy * DivisionModel.OtcTsfcBattleZoneField.GRID_N + gx;
            float vSanc = field.sanctuaryField[idx];
            float vClash = field.clashField[idx];
            float vPort = zPort.active ? field.seamPortField[idx] : 0f;
            float vStbd = zStbd.active ? field.seamStbdField[idx] : 0f;
            float vScr = zVan.active ? field.screenField[idx] : 0f;

            if (s < -420f * rScale && vSanc >= Math.max(0.12f, vClash * 0.85f)) {
                return DivisionModel.OtcBattleZoneType.REAR_SANCTUARY;
            }
            if (vPort > 0.20f && vPort >= vClash && vPort >= vStbd && u < 0f) {
                return DivisionModel.OtcBattleZoneType.PORT_WING_SECTOR;
            }
            if (vStbd > 0.20f && vStbd >= vClash && vStbd >= vPort && u > 0f) {
                return DivisionModel.OtcBattleZoneType.STARBOARD_WING_SECTOR;
            }
            if (vScr > 0.22f && vScr > vClash && s > 420f * rScale) {
                return DivisionModel.OtcBattleZoneType.VAN_RECON_SCREEN;
            }
        }
        if (s < -480f * rScale) {
            return DivisionModel.OtcBattleZoneType.REAR_SANCTUARY;
        }
        if (zVan.active && s > 680f * rScale) {
            return DivisionModel.OtcBattleZoneType.VAN_RECON_SCREEN;
        }
        if (zPort.active && u < -560f * rScale) {
            return DivisionModel.OtcBattleZoneType.PORT_WING_SECTOR;
        }
        if (zStbd.active && u > 560f * rScale) {
            return DivisionModel.OtcBattleZoneType.STARBOARD_WING_SECTOR;
        }
        return DivisionModel.OtcBattleZoneType.CENTER_ANVIL;
    }

    /**
     * Spec 02 SC-INV-04, SC-INV-05 & Spec 03 PHYS-INV-02: Resolves a carrier division's "Match Fighter Range"
     * strike envelope as 80% of the Ordnance-Point-weighted average maximum engagement range of its fitted
     * offensive LPCs (reading base {@code FighterWingSpecAPI.getRange()} + hullmod deck bonuses while ignoring
     * temporary {@code VOIDSTRIKE_MAX_RANGE_STAT_ID} full-map overrides and capping map-wide 100,000u exotic wings).
     */
    public static float resolveCarrierEffectiveStrikeEnvelope(CombatEngineAPI engine, DivisionState div) {
        float fScale = CombatPhysicsProfile.getFighterRangeScale(engine);
        if (div == null) {
            return PermanentDivisionManager.DEFAULT_CARRIER_STANDOFF_RANGE_UNITS * Math.max(1f, fScale);
        }
        PermanentDivisionManager.DoctrineDivisionType dt =
                PermanentDivisionManager.DoctrineDivisionType.forArchetype(div.archetype);
        return PermanentDivisionManager.computeCombatDivisionMatchedFighterStandoff(engine, div, dt, null);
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
        // Anchor carrier rear echelon orientation on the fleet's stabilized Enemy Main-Body echelon axis when available
        // so a single flanking enemy destroyer abeam of our line cannot tilt the 3-carrier REAR/CENTER bar 90 deg
        // sideways straight into the enemy main body's gun range!
        if (myGroup != null && myGroup.echelonFrameInitialized) {
            axisX = myGroup.echelonAxisX;
            axisY = myGroup.echelonAxisY;
        } else if (enemyPos != null) {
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

        // Spec 01 C2-INV-20: Carrier-Guided Breakwater Lee Orbit — when Carrier-Centric Ops makes the Carrier Group
        // the operational anchor and visible enemies close toward carrier standoff, step carriers smoothly along the
        // retrograde/lateral lee orbit instead of letting forward surface brawls drag carriers toward the enemy!
        if (myGroup != null
                && myGroup.activeOperationalGeometry == DivisionModel.OtcOperationalGeometry.CARRIER_GUIDED_BREAKWATER
                && myGroup.carrierGuideOrbitActive
                && station != PermanentDivisionManager.LineStation.VAN) {
            stX = myGroup.carrierGuideOrbitTarget.x + perpX * (latOffset * 0.75f);
            stY = myGroup.carrierGuideOrbitTarget.y + perpY * (latOffset * 0.75f);
        }

        // Enemy-Gun-Range Lateral Exclusion on Carrier Echelon Slots:
        // If a tilted lateral carrier wing offset (perp * latOffset) places a REAR/CENTER carrier division within
        // gun threat reach of ANY visible enemy Destroyer/Cruiser/Capital hull, collapse latOffset inward behind
        // mainBody and push the station astern along -axis into the protected lee!
        if (engine != null && engine.getShips() != null && hasSurfaceMainBody) {
            int oppOwner = 1 - div.side;
            List<ShipAPI> allShips = engine.getShips();
            float worstPushAstern = 0f;
            boolean lateralEndThreatened = false;
            for (int si = 0, sn = allShips.size(); si < sn; si++) {
                ShipAPI es = allShips.get(si);
                if (es == null || es.getOwner() != oppOwner || es.isFighter() || !es.isAlive() || es.isHulk()) continue;
                if (!es.isCapital() && !es.isCruiser() && !es.isDestroyer()) continue;
                if (!isShipVisibleToSide(engine, div.side, es) || es.getLocation() == null) continue;
                float safeClear = (es.isCapital() ? 2300f : (es.isCruiser() ? 2000f : 1700f)) * wScale;
                float edx = stX - es.getLocation().x;
                float edy = stY - es.getLocation().y;
                float ed2 = edx * edx + edy * edy;
                if (ed2 < safeClear * safeClear) {
                    lateralEndThreatened = true;
                    float ed = (float) Math.sqrt(Math.max(1f, ed2));
                    float deficit = safeClear - ed;
                    if (deficit > worstPushAstern) worstPushAstern = deficit;
                }
            }
            if (lateralEndThreatened) {
                float tuckedLat = latOffset * 0.30f;
                float tuckedAlong = alongOffset - Math.min(950f * iScale, worstPushAstern * 0.85f);
                stX = mainBody.x + axisX * tuckedAlong + perpX * tuckedLat;
                stY = mainBody.y + axisY * tuckedAlong + perpY * tuckedLat;
            }
        }

        // Spec 01 C2-INV-18: Monotonic Forward Carrier Approach Separation.
        // Right after deployment / travel-drive coast, REAR/CENTER carriers often sit closer to mainBody than
        // their target rear offset (-0.85x interval). When out of enemy surface threat during the opening approach,
        // never put stationPoint behind the carrier division's current centroid (which makes carriers slam reverse
        // thrust at t=2.5s!); keep stationPoint ahead while Engine Telegraph throttles down so Main Body pulls ahead.
        float nowCv = (engine != null) ? engine.getTotalElapsedTime(false) : 0f;
        float distToVisEnemy = (enemyPos != null && div.centroid != null)
                ? DivisionUiWidgets.distance(div.centroid, enemyPos)
                : Float.MAX_VALUE;
        boolean carrierOutOfSurfaceDanger = nowCv < 10f
                && (myGroup == null || (myGroup.currentPhase != DivisionModel.BattlePhase.FIGHTING_RETIREMENT
                        && myGroup.missionContext != MissionContextType.REARGUARD_ACTION))
                && div.centroid != null
                && div.localEnemyStrength < 6f
                && div.incomingInRangeFirepower <= 0f
                && distToVisEnemy > 2650f * wScale;
        if (hasSurfaceMainBody && div.centroid != null
                && (myGroup == null || (myGroup.currentPhase != DivisionModel.BattlePhase.FIGHTING_RETIREMENT
                        && myGroup.missionContext != MissionContextType.REARGUARD_ACTION))
                && div.localEnemyStrength < 6f
                && div.incomingInRangeFirepower <= 0f
                && distToVisEnemy > 2650f * wScale) {
            float avgFwdVel = 0f;
            int velCnt = 0;
            for (int mi = 0, mn = div.members.size(); mi < mn; mi++) {
                ShipAPI ms = div.members.get(mi);
                if (ms != null && ms.isAlive() && !ms.isHulk() && ms.getVelocity() != null) {
                    avgFwdVel += ms.getVelocity().x * axisX + ms.getVelocity().y * axisY;
                    velCnt++;
                }
            }
            if (velCnt > 0) avgFwdVel /= velCnt;
            float curRelMainS = (div.centroid.x - mainBody.x) * axisX + (div.centroid.y - mainBody.y) * axisY;
            boolean hasEntryCoastOrCompressedSpawn = avgFwdVel > 105f
                    || (carrierOutOfSurfaceDanger && (avgFwdVel > 10f || curRelMainS > -0.58f * effInterval));
            if (hasEntryCoastOrCompressedSpawn) {
                float fwdDelta = (stX - div.centroid.x) * axisX + (stY - div.centroid.y) * axisY;
                if (fwdDelta < 0f) {
                    float latDelta = (stX - div.centroid.x) * perpX + (stY - div.centroid.y) * perpY;
                    stX = div.centroid.x + perpX * latDelta;
                    stY = div.centroid.y + perpY * latDelta;
                }
            }
        }

        // When a visible enemy target exists, enforce BOTH:
        //  (a) Surface-gun safety floor (`minSafeStandoff` so VAN/CENTER pure carriers don't drive into enemy broadsides), and
        //  (b) Strike-envelope ceiling (`maxStrikeDist` so REAR/CENTER/VAN carriers never sit out of striking range!).
        if (enemyPos != null) {
            float fScale = CombatPhysicsProfile.getFighterRangeScale(engine);
            float hardFloor = PermanentDivisionManager.MIN_CARRIER_STANDOFF_RANGE_UNITS * Math.max(1f, Math.min(wScale, fScale));
            boolean explicitCustomCarrierRange = div.hasExplicitCustomCarrierStandoff || !div.carrierStandoffMatchFighterRange;
            boolean legacyExplicitStandoff = !explicitCustomCarrierRange && div.hasExplicitCustomStandoff;
            float minSafeStandoff;
            float maxStrikeDist;
            if (explicitCustomCarrierRange) {
                float desired = Math.max(hardFloor, div.carrierStandoffRange);
                minSafeStandoff = desired;
                maxStrikeDist = desired;
            } else if (legacyExplicitStandoff) {
                float enemyGunRange = Math.max(1050f * wScale, enemyTarget.avgEngageRange);
                minSafeStandoff = Math.max(1750f * wScale, enemyGunRange + 550f * wScale);
                maxStrikeDist = Math.max(minSafeStandoff, div.standoffRange);
            } else {
                float enemyGunRange = Math.max(1050f * wScale, enemyTarget.avgEngageRange);
                float rawGunSafeFloor = Math.max(1750f * wScale, enemyGunRange + 550f * wScale);
                float liveStrikeEnv = resolveCarrierEffectiveStrikeEnvelope(engine, div);
                // Short-legged LPCs (e.g. 2,000u Warthogs -> 1,600u Match Fighter Range) step inside rawGunSafeFloor so
                // their wings can actually engage; standard >= 3,200u carriers keep the full surface-gun safety floor!
                minSafeStandoff = Math.max(hardFloor, Math.min(liveStrikeEnv, rawGunSafeFloor));
                maxStrikeDist = Math.max(minSafeStandoff, liveStrikeEnv);
                if (hasSurfaceMainBody) {
                    if (station == PermanentDivisionManager.LineStation.VAN) {
                        maxStrikeDist = Math.max(minSafeStandoff,
                                Math.min(maxStrikeDist, minSafeStandoff + (maxStrikeDist - minSafeStandoff) * 0.45f));
                    } else if (station == PermanentDivisionManager.LineStation.CENTER) {
                        maxStrikeDist = Math.max(minSafeStandoff,
                                Math.min(maxStrikeDist, minSafeStandoff + (maxStrikeDist - minSafeStandoff) * 0.75f));
                    }
                } else {
                    // Pure carrier task force without a surface battle line: hold directly near Match Fighter Range
                    minSafeStandoff = Math.max(minSafeStandoff, maxStrikeDist - 200f * wScale);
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
        int ableGridShips = 0;
        float ableCombatStrength = 0f;
        for (ShipAPI m : div.getAliveMembers()) {
            float mPower = BattlefieldFirepowerEvaluator.computeEffectiveShipCombatPower(m);
            selfCombatStrength += mPower;
            if (!DivisionState.isShipUnable(m)) {
                ableGridShips++;
                ableCombatStrength += mPower;
            }
            BattlefieldFirepowerEvaluator.ShipFirepowerRose mRose = BattlefieldFirepowerEvaluator.getShipRose(m);
            if (mRose != null && mPower > 0f) {
                antiShieldWeighted += mRose.antiShieldShare * mPower;
                antiArmorWeighted += mRose.antiArmorShare * mPower;
                magReloadWeighted += mRose.magazineReloadingRatio * mPower;
                roseWeightSum += mPower;
            }
        }
        if (!div.members.isEmpty()) {
            div.tsfCombatPower = (ableGridShips > 0) ? Math.max(1f, ableCombatStrength) : Math.max(1f, selfCombatStrength * 0.25f);
        }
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
            div.localFriendlyStrength = Math.max(selfCombatStrength, div.getLiveTsfPower() * 0.5f);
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
        float hostileFighterTsf = 0f;
        float friendlyCapFighterTsf = 0f;
        float fighterCheckDist = 1550f * rScale;

        Iterator<Object> iter = grid.getCheckIterator(div.centroid, evalDiam, evalDiam);
        while (iter != null && iter.hasNext()) {
            Object obj = iter.next();
            if (!(obj instanceof ShipAPI)) continue;
            ShipAPI s = (ShipAPI) obj;
            if (s.isFighter()) {
                if (!s.isAlive() || s.isHulk() || s.isExpired()) continue;
                float fdx = s.getLocation().x - div.centroid.x;
                float fdy = s.getLocation().y - div.centroid.y;
                float fdSq = fdx * fdx + fdy * fdy;
                if (fdSq > fighterCheckDist * fighterCheckDist) continue;
                float fDist = (float) Math.sqrt(fdSq);
                BattlefieldFirepowerEvaluator.ShipFirepowerRose fRose = BattlefieldFirepowerEvaluator.getShipRose(s);
                float craftPower = (fRose != null && (fRose.peakSectorAlpha > 10f || fRose.peakSectorShortDot > 5f))
                        ? Math.min(8.5f, fRose.peakSectorAlpha * 0.0032f + fRose.peakSectorShortDot * 0.012f)
                        : 1.8f;
                float fWeight = (fDist <= 850f * rScale)
                        ? 1.0f
                        : Math.max(0.30f, 1.0f - (fDist - 850f * rScale) / Math.max(1f, 700f * rScale));
                if (s.getOwner() == div.side) {
                    if (fDist <= 950f * rScale) {
                        friendlyCapFighterTsf += craftPower * fWeight * 0.65f;
                    }
                } else if (isShipVisibleToSide(engine, div.side, s)) {
                    hostileFighterTsf += craftPower * fWeight;
                }
                continue;
            }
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
                if (ownMember) {
                    friendlyTsf += shipTsf;
                } else {
                    float neighborSupportMult = 1.0f;
                    boolean sOverloadedOrHighFlux = (s.getFluxTracker() != null && s.getFluxTracker().isOverloadedOrVenting())
                            || s.getFluxLevel() >= 0.80f;
                    DivisionState peerDiv = (myGroup != null && s.getId() != null)
                            ? myGroup.shipIdToDivision.get(s.getId())
                            : null;
                    if (peerDiv != null && peerDiv.currentIntent != null && peerDiv.currentIntent.isWithdrawalOrBreakout()) {
                        // Spec 01 C2-INV-13: A neighbor hauling out to vent / retiring behind us cannot hold the front line!
                        neighborSupportMult = 0.30f;
                    } else if (sOverloadedOrHighFlux) {
                        neighborSupportMult = 0.35f;
                    } else if (peerDiv != null && peerDiv.inDoubleLineRelief
                            && peerDiv.engagementZoneTsf > 0f && peerDiv.getLiveTsfPower() > 1f) {
                        float frontShare = Math.max(0.45f, Math.min(1.0f, peerDiv.engagementZoneTsf / peerDiv.getLiveTsfPower()));
                        neighborSupportMult = 0.55f + 0.45f * frontShare;
                    }
                    friendlyTsf += shipTsf * distWeight * neighborSupportMult;
                }
            } else if (isShipVisibleToSide(engine, div.side, s)) {
                BattlefieldFirepowerEvaluator.ShipFirepowerRose rose = BattlefieldFirepowerEvaluator.getShipRose(s);
                float bearingWeight = distWeight;
                if (rose != null && rose.maxGeneralRange > 100f && dist <= outrangeCheckDist) {
                    float worldBearToUs = CombatPhysicsProfile.fastAtan2Deg(-dy, -dx);
                    float relAng = ((worldBearToUs - s.getFacing()) % 360f + 360f) % 360f;
                    float sectorReach = BattlefieldFirepowerEvaluator.sampleDirectFireBearingReach(rose, relAng);
                    if (sectorReach <= 50f) {
                        sectorReach = BattlefieldFirepowerEvaluator.ShipFirepowerRose.sampleRangeArrayAtRelAngle(rose.generalRange, relAng);
                    }
                    if (sectorReach > div.avgEngageRange + 160f * rScale && s.getFluxLevel() < 0.60f) {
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

        // Spec 01 C2-INV-13: Factor in airborne hostile strike craft (`hostileFighterTsf` net of friendly CAP umbrella)
        // so divisions under heavy bomber/fighter voidstrikes register real local enemy pressure even when enemy carriers
        // sit > 2,500u away, without double-counting surface ships or polluting surface-only `crossfireCordonIndex`!
        float netHostileAirTsf = Math.max(0f, hostileFighterTsf - friendlyCapFighterTsf);
        if (netHostileAirTsf > 2.0f) {
            enemyTsf += Math.min(Math.max(18f, selfCombatStrength * 0.55f), netHostileAirTsf);
        }
        if (div.currentDivisionZone == DivisionModel.TacticalZoneType.KILL_ZONE && enemyTsf > 8f) {
            enemyTsf *= 1.08f;
        }

        float minSelfFloor = selfCombatStrength * 0.5f;
        div.localFriendlyStrength = Math.max(friendlyTsf, minSelfFloor);
        div.localEnemyStrength = enemyTsf;
        div.localForceRatio = (enemyTsf <= 1f) ? 3.0f : (div.localFriendlyStrength / enemyTsf);
    }

    public static boolean isShipVisibleToSide(CombatEngineAPI engine, int observerSide, ShipAPI ship) {
        if (ship == null || !ship.isAlive() || ship.isHulk()) return false;
        if (engine == null) return true;
        return BattlefieldFirepowerEvaluator.isShipVisibleStickyForSide(engine, observerSide, ship);
    }

    public static boolean isDivisionVisibleToSide(CombatEngineAPI engine, int observerSide, DivisionState div) {
        if (div == null) return false;
        if (observerSide == div.side || engine == null) return div.isCombatEffective();
        FogOfWarAPI fog = engine.getFogOfWar(observerSide);
        List<ShipAPI> members = div.members;
        for (int i = 0, n = members.size(); i < n; i++) {
            ShipAPI s = members.get(i);
            if (s != null && s.isAlive() && !s.isHulk() && !s.isExpired()) {
                if (fog == null || BattlefieldFirepowerEvaluator.isShipVisibleStickyForSide(engine, observerSide, s)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * FoW-strict visible centroid query (C2-INV-33): returns {@code null} when {@code div} has no ships visible to
     * {@code observerSide} rather than leaking the unspotted raw {@code div.centroid}.
     */
    public static Vector2f getVisibleCentroidOrNullForSide(CombatEngineAPI engine, int observerSide, DivisionState div) {
        if (div == null) return null;
        if (observerSide == div.side || engine == null) return div.centroid;
        FogOfWarAPI fog = engine.getFogOfWar(observerSide);
        if (fog == null) return div.centroid;
        float sumX = 0f;
        float sumY = 0f;
        float weightSum = 0f;
        List<ShipAPI> members = div.members;
        for (int i = 0, n = members.size(); i < n; i++) {
            ShipAPI s = members.get(i);
            if (s == null || !s.isAlive() || s.isHulk() || s.isExpired() || s.getLocation() == null) continue;
            if (!BattlefieldFirepowerEvaluator.isShipVisibleStickyForSide(engine, observerSide, s)) continue;
            float w = BattlefieldFirepowerEvaluator.computeEffectiveShipCombatPower(s) * (DivisionState.isShipUnable(s) ? 0.15f : 1.0f);
            sumX += s.getLocation().x * w;
            sumY += s.getLocation().y * w;
            weightSum += w;
        }
        if (weightSum <= 0f) {
            return null;
        }
        return new Vector2f(sumX / weightSum, sumY / weightSum);
    }

    public static Vector2f getVisibleCentroidForSide(CombatEngineAPI engine, int observerSide, DivisionState div) {
        if (div == null) return new Vector2f(0f, 0f);
        Vector2f vis = getVisibleCentroidOrNullForSide(engine, observerSide, div);
        return (vis != null) ? vis : div.centroid;
    }

    /**
     * Computes the visible structural TSFC mass of {@code div} from {@code observerSide}'s Fog-of-War view.
     * Uses pure TSFC {@link BattlefieldFirepowerEvaluator#computeIntrinsicShipTsfMass(ShipAPI)} scaled by structural
     * hull integrity (zero FP/DP!) rather than transient flux/overload discounts so an overloaded enemy division's
     * {@code overkillCapTsf} and primary-target weight never collapse right before securing the kill.
     */
    public static float getVisibleTsfPowerForSide(CombatEngineAPI engine, int observerSide, DivisionState div) {
        if (div == null) return 0f;
        FogOfWarAPI fog = (engine != null && observerSide != div.side) ? engine.getFogOfWar(observerSide) : null;
        float tsfSum = 0f;
        List<ShipAPI> members = div.members;
        for (int i = 0, n = members.size(); i < n; i++) {
            ShipAPI s = members.get(i);
            if (s == null || !s.isAlive() || s.isHulk() || s.isExpired()) continue;
            if (fog == null || BattlefieldFirepowerEvaluator.isShipVisibleStickyForSide(engine, observerSide, s)) {
                float hullMod = 0.55f + 0.45f * Math.max(0f, Math.min(1f, s.getHullLevel()));
                float w = BattlefieldFirepowerEvaluator.computeIntrinsicShipTsfMass(s) * hullMod;
                tsfSum += DivisionState.isShipUnable(s) ? (w * 0.20f) : w;
            }
        }
        return tsfSum;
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
        float otcCombatDenominatorFp = 0f;
        float otcEngagedWeightedFp = 0f;
        int otcCmdCount = 0;
        boolean anyOverriddenOrDirectShip = false;
        float otcWx = 0f;
        float otcWy = 0f;
        for (int i = 0, n = myGroup.divisions.size(); i < n; i++) {
            DivisionState d = myGroup.divisions.get(i);
            if (d == null || d.isUnableDivision || d.getAliveMembers().isEmpty()) continue;
            if (!isDivisionUnderPlayerOverride(d)) {
                otcCmdDivFp += d.getLiveTsfPower();
                otcWx += d.centroid.x * d.getLiveTsfPower();
                otcWy += d.centroid.y * d.getLiveTsfPower();
                if (d.isAbleCombatEffective()) {
                    otcCmdCount++;
                    boolean isNonCombatant = d.archetype == DivisionArchetype.SERVICE_GROUP;
                    float combatMass = isNonCombatant ? (d.getLiveTsfPower() * 0.25f) : d.getLiveTsfPower();
                    otcCombatDenominatorFp += combatMass;
                    otcEngagedWeightedFp += combatMass * d.effectiveEngagementLevel;
                }
                if (d.directOrderShipIds != null && !d.directOrderShipIds.isEmpty()) {
                    anyOverriddenOrDirectShip = true;
                }
            } else {
                anyOverriddenOrDirectShip = true;
            }
        }
        if (myGroup.friendlyIndependentTsf > 1f && myGroup.friendlyIndependentLiveFirepower > 1f) {
            float indepMass = myGroup.friendlyIndependentTsf;
            float indepEng = Math.min(1f, myGroup.friendlyIndependentLiveFirepower / Math.max(20f, indepMass * 4.5f));
            if (myGroup.engagedDivisionCount >= 1) {
                otcCombatDenominatorFp += indepMass * 0.65f;
                otcEngagedWeightedFp += indepMass * 0.65f * indepEng;
            }
        }
        myGroup.otcEngagedMassFraction = (otcCombatDenominatorFp > 0.5f)
                ? Math.max(0f, Math.min(1f, otcEngagedWeightedFp / otcCombatDenominatorFp))
                : myGroup.engagedMassFraction;
        myGroup.otcCommandedDivisionCount = otcCmdCount;
        if (otcCmdDivFp > 0.5f) {
            myGroup.otcTaskGroupCentroid.set(otcWx / otcCmdDivFp, otcWy / otcCmdDivFp);
        }

        boolean battleContactUnderway = visibleEnemyFp > 1f
                && (myGroup.engagedDivisionCount >= 1 || myGroup.smoothedEngagementLevel >= 0.22f);
        boolean anyUnengagedOffAxisOtcDiv = false;
        if (battleContactUnderway) {
            for (int i = 0, n = myGroup.divisions.size(); i < n; i++) {
                DivisionState d = myGroup.divisions.get(i);
                if (d == null || d.isUnableDivision || d.getAliveMembers().isEmpty()) continue;
                if (isDivisionUnderPlayerOverride(d)) continue;
                if (d.archetype != null && d.archetype.isCarrierArchetype()) continue;
                if (d.archetype == DivisionArchetype.SERVICE_GROUP) continue;
                if (d.currentIntent != null && d.currentIntent.isWithdrawalOrBreakout()) continue;
                if (d.effectiveEngagementLevel < 0.12f) {
                    float dEnemy = distanceToNearestEnemyDivision(engine, d, enemyGroup);
                    if (dEnemy > fullCoupleDist) {
                        anyUnengagedOffAxisOtcDiv = true;
                        break;
                    }
                }
            }
            if (!anyUnengagedOffAxisOtcDiv) {
                List<DivisionState> friendlyBastions = BattlefieldFirepowerEvaluator.syncAndGetStationBastionsForGroup(engine, myGroup);
                for (int bi = 0, bn = friendlyBastions.size(); bi < bn; bi++) {
                    DivisionState sb = friendlyBastions.get(bi);
                    if (sb == null || !sb.isCombatEffective() || sb.centroid == null) continue;
                    if (minDistPointToVisibleEnemy(engine, myGroup.side, sb.centroid, enemyGroup) > fullCoupleDist) {
                        anyUnengagedOffAxisOtcDiv = true;
                        break;
                    }
                }
            }
        }
        if (!anyOverriddenOrDirectShip
                && !anyUnengagedOffAxisOtcDiv
                && myGroup.otcCommandedStrength >= myGroup.totalFriendlyStrength - 0.5f) {
            myGroup.otcTheaterFriendlyStrength = myGroup.totalFriendlyStrength;
            myGroup.otcTheaterForceRatio = myGroup.forceRatio;
            return;
        }

        // Start with forces directly under OTC command (OTC-commanded divisions + non-overridden independent ships + bastions)
        float theaterFriendlyFp = Math.max(0f, myGroup.otcCommandedStrength);
        if (theaterFriendlyFp <= 0.1f && otcCmdDivFp > 0f) {
            theaterFriendlyFp = otcCmdDivFp;
        }
        float minOtcFloor = theaterFriendlyFp * 0.62f;

        // Add spatial/engagement-coupled contribution from player-detached divisions AND taper far off-axis unengaged OTC divisions:
        // - Off-axis buoy cappers (`>= 4800 su` from enemy & OTC fight) contribute `0%` (preventing false GENERAL_CHASE).
        // - Unengaged OTC surface divisions marching far outside gun/supporting reach (`> 2600..4800 su`) are tapered
        //   down toward `0.45x` once battle contact is underway so empty-space marches never inflate theater balance!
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
                        float sFp = BattlefieldFirepowerEvaluator.computeEffectiveShipCombatPower(s);
                        if (sFp <= 0.5f) sFp = BattlefieldFirepowerEvaluator.computeEffectiveShipCombatPower(s);
                        float dEnemy = minDistPointToVisibleEnemy(engine, myGroup.side, s.getLocation(), enemyGroup);
                        float w = computeTheaterCouplingWeight(dEnemy, fullCoupleDist, zeroCoupleDist);
                        theaterFriendlyFp -= sFp * (1f - w);
                    }
                }
                if (battleContactUnderway
                        && (d.archetype == null || !d.archetype.isCarrierArchetype())
                        && d.archetype != DivisionArchetype.SERVICE_GROUP
                        && (d.currentIntent == null || !d.currentIntent.isWithdrawalOrBreakout())
                        && d.effectiveEngagementLevel < 0.12f) {
                    float dEnemy = distanceToNearestEnemyDivision(engine, d, enemyGroup);
                    if (dEnemy > fullCoupleDist) {
                        float rawCouple = computeTheaterCouplingWeight(dEnemy, fullCoupleDist, zeroCoupleDist);
                        float dWeight = (0.45f + 0.55f * rawCouple)
                                * (0.75f + 0.25f * Math.max(0f, Math.min(1f, d.coreTsfRatio)));
                        float dTsf = d.getLiveTsfPower();
                        theaterFriendlyFp = Math.max(minOtcFloor, theaterFriendlyFp - dTsf * (1.0f - dWeight));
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
            theaterFriendlyFp += d.getLiveTsfPower() * w;
        }
        if (battleContactUnderway) {
            List<DivisionState> friendlyBastions = BattlefieldFirepowerEvaluator.syncAndGetStationBastionsForGroup(engine, myGroup);
            for (int bi = 0, bn = friendlyBastions.size(); bi < bn; bi++) {
                DivisionState sb = friendlyBastions.get(bi);
                if (sb == null || !sb.isCombatEffective() || sb.centroid == null) continue;
                float dEnemy = minDistPointToVisibleEnemy(engine, myGroup.side, sb.centroid, enemyGroup);
                if (dEnemy > fullCoupleDist) {
                    float w = computeTheaterCouplingWeight(dEnemy, fullCoupleDist, zeroCoupleDist);
                    theaterFriendlyFp -= sb.getLiveTsfPower() * (1.0f - w);
                }
            }
        }
        theaterFriendlyFp = Math.max(0f, theaterFriendlyFp);
        myGroup.otcTheaterFriendlyStrength = theaterFriendlyFp;

        // Symmetrically weight enemy divisions against the OTC Task Group theater so an enemy picket chasing a lone
        // player buoy-capper `6,000 su` away does not distort the main OTC battle-line balance
        float theaterVisibleEnemyFp = 0f;
        for (DivisionState eDiv : getEffectiveEnemyDivisions(engine, enemyGroup)) {
            float visFp = getVisibleTsfPowerForSide(engine, myGroup.side, eDiv);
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
            visibleEnemyFp += getVisibleTsfPowerForSide(engine, myGroup.side, eDiv);
        }
        myGroup.totalEnemyStrength = visibleEnemyFp;
        float myUndeployedReserveFp = computeFriendlyUndeployedReserveFp(engine, myGroup);
        // Account symmetrically for undeployed reserves: only the EXCESS of enemy reserves over our own undeployed
        // reserves depresses general forceRatio (preventing equal Medium/Large fleets with reserves from falsely
        // reading forceRatio ~0.81 and entering defensive/retirement posture!), while GENERAL_CHASE additionally
        // checks enemyUndeployedReserveTsf directly so vanguards never blind-charge an active enemy spawn gate.
        float netExcessEnemyReserveFp = Math.max(0f, myGroup.enemyUndeployedReserveTsf - myUndeployedReserveFp) * 0.45f;
        float estimatedEnemyFleetFp = Math.max(
                visibleEnemyFp + netExcessEnemyReserveFp,
                Math.min(enemyGroup.totalFriendlyStrength + netExcessEnemyReserveFp, myGroup.totalFriendlyStrength * 0.85f));
        myGroup.forceRatio = (estimatedEnemyFleetFp <= 1f)
                ? 1.25f
                : (myGroup.totalFriendlyStrength / estimatedEnemyFleetFp);
        updateOtcTheaterBalance(engine, myGroup, enemyGroup, visibleEnemyFp, netExcessEnemyReserveFp);
        float otcForceRatio = myGroup.otcTheaterForceRatio;

        // If this side's OTC is disabled due to flagship destruction (duration depends on ship and OTC type),
        // suspend OTC phase changes, battle-plan retasking, and independent fleet signals until command is restored.
        if (DivisionOtcCommandManager.isOtcDisabled(myGroup, now)) {
            // Spec 01 C2-INV-02: no planner runs during the blackout, so the strike plan must lapse on its own clock.
            // Refresh Battle Zones / Engagement Zones as read-only situational telemetry so Warroom cards never freeze.
            OtcBattlePlanner.retireStrikePlanDuringOtcDisruption(engine, myGroup, now);
            updateOtcBattleZones(engine, myGroup, enemyGroup, now);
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
        DivisionState strongestLineDiv = myGroup.mainEffortDivision;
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
                boolean significant = div.getLiveTsfPower() >= significantFp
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
            updateOtcBattleZones(engine, myGroup, enemyGroup, now);
            return;
        }

        // Spec 01 C2-INV-34: Reuse the single consented Main Effort selection computed above so
        // synchronizeGrandFormationConsent and evaluateOtcStrategy never disagree or flip roles within the same tick.
        if (strongestLineDiv == null
                || !strongestLineDiv.isAbleCombatEffective()
                || isDivisionUnderPlayerOverride(strongestLineDiv)) {
            strongestLineDiv = selectMainEffortDivision(engine, myGroup, enemyGroup, now);
        }
        myGroup.mainEffortDivision = strongestLineDiv;
        bestReserveCandidate = selectConsentedReserveCandidate(engine, myGroup, enemyGroup, strongestLineDiv, otcActiveDivCount, now);
        myGroup.primaryThreatEnemyDivision = pickPrimaryEnemyTargetDivision(engine, myGroup, enemyGroup);

        // Determine operational BattlePhase (strictly respecting Fog of War: if no enemy is spotted yet, stay in APPROACH)
        float minContactDist = minDistanceBetweenFleets(engine, myGroup, enemyGroup);
        List<BattleObjectiveAPI> objectives = engine.getObjectives();
        boolean hasUncapturedObjectives = !isPursuitBattle(engine, myGroup)
                && myGroup.objectiveCapturePolicy != PermanentDivisionManager.ObjectiveCapturePolicy.DIRECT_ORDERS_ONLY
                && hasContestObjectives(objectives, myGroup.side);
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
        float heavyEnemyReserveRatio = myGroup.enemyUndeployedReserveTsf / effectiveOtcRefStrength;
        float reserveCautionAdd = Math.max(
                myGroup.enemyReinforcementHazard * 0.28f,
                heavyEnemyReserveRatio >= 0.45f ? Math.min(0.26f, heavyEnemyReserveRatio * 0.25f) : 0f)
                + (torpedoStrikeArm ? 0.10f : 0f);
        float chaseForceRatioReq = (carrierStrikeArm ? 1.48f : 1.35f) + reserveCautionAdd;
        boolean significantMinorCrisis = minorEndangeredDiv != null
                && (minorEndangeredDiv.getLiveTsfPower() >= Math.max(14f, effectiveOtcRefStrength * 0.18f)
                || otcActiveDivCount <= 2);
        boolean hasEndangeredMainOrWing = crisis || significantMinorCrisis;
        float wScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        float mapScale = CombatPhysicsProfile.getMapScale(engine);
        float contactScale = Math.max(wScale, mapScale * 0.85f);
        boolean endgameMopUp = isEndgameMopUpActive(engine, myGroup, enemyGroup, now);
        boolean unspottedMainBodyCleared = myGroup.unspottedEnemyReserveDemandTsf <= Math.max(20f, visibleEnemyFp * 0.65f);
        boolean noUnspottedCombatDivisions = !hasUnspottedCombatEnemyDivision(engine, myGroup.side, enemyGroup)
                && myGroup.enemyUndeployedReserveTsf <= Math.max(15f, effectiveOtcRefStrength * 0.25f);
        boolean chaseEngagementFloorMet = otcActiveDivCount <= 1
                || carrierStrikeArm
                || myGroup.otcEngagedMassFraction >= 0.42f
                || myGroup.fleetFirepowerUptime >= 0.42f
                || (otcForceRatio >= 2.35f && unspottedMainBodyCleared);
        boolean onlyStationBastionsVisible = anyEnemyVisible
                && areAllVisibleEnemiesStationBastions(engine, myGroup.side, enemyGroup);
        boolean generalChase = isPursuitInterception
                ? (anyEnemyVisible && !hasEndangeredMainOrWing)
                : (!onlyStationBastionsVisible
                        && !enemyBaitTrapSuspected
                        && !hasEndangeredMainOrWing
                        && (endgameMopUp
                        || (allVisibleEnemiesNonCombatant && myGroup.enemyReinforcementHazard < 0.25f
                                && noUnspottedCombatDivisions && otcForceRatio >= 1.15f)
                        || (chaseEngagementFloorMet
                        && otcForceRatio >= chaseForceRatioReq
                        && myGroup.enemyUndeployedReserveTsf <= effectiveOtcRefStrength * 0.55f
                        && unspottedMainBodyCleared
                        && visibleEnemyFp >= 30f && minContactDist < 3000f * contactScale)));
        boolean generalChasePersists = isPursuitInterception
                ? (anyEnemyVisible && !crisis)
                : (!onlyStationBastionsVisible
                        && !enemyBaitTrapSuspected
                        && !crisis
                        && current == BattlePhase.GENERAL_CHASE
                        && (endgameMopUp
                        || (allVisibleEnemiesNonCombatant && myGroup.enemyReinforcementHazard < 0.35f
                                && noUnspottedCombatDivisions)
                        || ((now - myGroup.phaseEnteredTime) < 16.0f && otcForceRatio >= 1.12f && minContactDist < 4200f * contactScale
                                && myGroup.unspottedEnemyReserveDemandTsf <= Math.max(25f, visibleEnemyFp * 0.90f))
                        || (otcForceRatio >= ((carrierStrikeArm ? 1.24f : 1.14f) + reserveCautionAdd * 0.60f)
                        && myGroup.enemyUndeployedReserveTsf <= effectiveOtcRefStrength * 0.72f
                        && myGroup.unspottedEnemyReserveDemandTsf <= Math.max(25f, visibleEnemyFp * 0.90f)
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
                || (!fullAssault && !isPursuitInterception && !myGroup.mainBodyContactDeveloped
                    && minContactDist > 2550f * contactScale && now < 65f * mapScale && myGroup.fleetEngagementLevel < 0.12f)
                || (!fullAssault && minContactDist > 3300f * contactScale && hasUncapturedObjectives && now < 75f * mapScale && myGroup.fleetEngagementLevel < 0.22f)) {
            nextPhase = BattlePhase.APPROACH;
        } else if (generalChase || generalChasePersists) {
            nextPhase = BattlePhase.GENERAL_CHASE;
        } else if (myGroup.authority != null
                && myGroup.authority.allowsPositioning()
                && myGroup.isPlayEnabled(OtcPlay.TIME_ON_TARGET_STRIKES)
                && (strikeRunning || (hasMissileOrStrikeDivisionReady(myGroup) && minContactDist < (torpedoStrikeArm ? 4100f : 3400f) * contactScale))) {
            // Spec 01 C2-INV-34: Only enter COORDINATED_STRIKE when authority allows positioning and strike play is enabled,
            // preventing FIRE_DISTRIBUTION_ONLY from broadcasting a dead COORDINATED_STRIKE phase.
            nextPhase = BattlePhase.COORDINATED_STRIKE;
        } else {
            nextPhase = BattlePhase.GENERAL_ENGAGEMENT;
        }

        // Minimum dwell: a phase holds for MIN_PHASE_DWELL seconds unless withdrawal is ordered, a severe crisis erupts,
        // Full Assault is active, or the fleet was in APPROACH and genuine Main Body contact (or close-range battle) has developed!
        boolean dwellElapsed = (now - myGroup.phaseEnteredTime) >= MIN_PHASE_DWELL;
        boolean severeCrisis = endangeredDiv != null && worstLocalRatio < 0.45f;
        boolean approachContactEstablished = (current == BattlePhase.APPROACH)
                && anyEnemyVisible
                && ((myGroup.mainBodyContactDeveloped && minContactDist < 3200f * contactScale)
                    || minContactDist < 2450f * contactScale
                    || myGroup.fleetEngagementLevel >= 0.14f
                    || isPursuitInterception);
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

        // Reserve management: hold a mobile reserve when clearly outnumbering or explicitly ordered via Opening: Reserve,
        // but commit automatic reserves early whenever a fair or tough main-body fight is developing ahead so heavy
        // battlecruisers/cruisers never sit idle in the back during an equal/hard battle!
        // Spec 01 C2-INV-34: Uses the same unified helpers & thresholds as synchronizeGrandFormationConsent.
        boolean explicitOpeningReserve = bestReserveCandidate != null
                && DivisionCommanderAI.resolveActiveMission(bestReserveCandidate, now) == DivisionMissionType.RESERVE;
        boolean frontlineInCloseFight = evaluateFrontlineInCloseFightForReserve(
                engine, myGroup, explicitOpeningReserve, crisis, hasEndangeredMainOrWing, minContactDist, otcForceRatio);
        if ((frontlineInCloseFight || isPursuitInterception || isRearguardEscape) && myGroup.reserveDivision != null) {
            myGroup.reserveCommitted = true;
        }
        boolean holdReserve = shouldHoldReserveDivision(
                engine, myGroup, bestReserveCandidate, otcActiveDivCount, nextPhase, frontlineInCloseFight, now);

        for (DivisionState d : myGroup.divisions) {
            d.isDesignatedMainEffort = (d == myGroup.mainEffortDivision);
            d.isDesignatedReserve = holdReserve && (d == bestReserveCandidate);
        }
        myGroup.reserveDivision = holdReserve ? bestReserveCandidate : null;

        // Orchestrate: compute multi-division / fleet-wide formation geometry, then turn the battle plan into per-division taskings
        boolean hadActiveStrikePlanBefore = (myGroup.strikePlan != null);
        if (otcActiveDivCount > 0) {
            updateFleetRelativeDivisionRoles(engine, myGroup, now);
            updateFleetWideFormationGeometry(engine, myGroup, enemyGroup);
            updateOtcBattleZones(engine, myGroup, enemyGroup, now);
            evaluateOperationalGeometryAndPrimitives(engine, myGroup, enemyGroup, now);
            OtcBattlePlanner.planBattle(engine, myGroup, enemyGroup, endangeredDiv, minorEndangeredDiv, now);
            updateFleetPriorityFocusShip(engine, myGroup, enemyGroup, now);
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
     * Designates the Battle Group's single fleet-wide priority focus target ({@code myGroup.fleetPriorityFocusShip})
     * so multiple in-range surface divisions and carrier air wings converge lethal mass onto one exposed enemy hull
     * until destroyed (Lanchester concentration of fire across all 4 OTC authorities, especially Fire Distribution Only).
     */
    public static void updateFleetPriorityFocusShip(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup,
            float now) {
        if (engine == null || myGroup == null || myGroup.divisions == null || myGroup.divisions.isEmpty()) {
            if (myGroup != null) myGroup.fleetPriorityFocusShip = null;
            return;
        }
        if (myGroup.side == 0 && !myGroup.isAlliedAi
                && myGroup.playerPriorityEliminateShip != null
                && myGroup.playerPriorityEliminateShip.isAlive()
                && !myGroup.playerPriorityEliminateShip.isHulk()
                && isShipVisibleToSide(engine, myGroup.side, myGroup.playerPriorityEliminateShip)) {
            myGroup.fleetPriorityFocusShip = myGroup.playerPriorityEliminateShip;
            return;
        }
        List<ShipAPI> allShips = engine.getShips();
        if (allShips == null || allShips.isEmpty()) {
            myGroup.fleetPriorityFocusShip = null;
            return;
        }
        ShipAPI prev = myGroup.fleetPriorityFocusShip;
        if (prev != null && (!prev.isAlive() || prev.isHulk() || prev.isRetreating()
                || !isShipVisibleToSide(engine, myGroup.side, prev))) {
            prev = null;
        }
        Vector2f fleetRef = (myGroup.mainEffortDivision != null && myGroup.mainEffortDivision.centroid != null
                && myGroup.mainEffortDivision.isCombatEffective())
                ? myGroup.mainEffortDivision.centroid
                : myGroup.fleetCentroid;
        DivisionState primEnemyDiv = myGroup.primaryThreatEnemyDivision;
        boolean checkPlayerFilters = (myGroup.side == 0 && !myGroup.isAlliedAi);

        float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        float fScale = CombatPhysicsProfile.getFighterRangeScale(engine);
        List<DivisionState> friendlyBastions = BattlefieldFirepowerEvaluator.syncAndGetStationBastionsForGroup(engine, myGroup);

        ShipAPI best = null;
        float bestScore = -Float.MAX_VALUE;
        for (int i = 0, n = allShips.size(); i < n; i++) {
            ShipAPI e = allShips.get(i);
            if (e == null || !e.isAlive() || e.isHulk() || e.isFighter() || e.getOwner() == myGroup.side) continue;
            if (e.getLocation() == null || !isShipVisibleToSide(engine, myGroup.side, e)) continue;
            if (checkPlayerFilters && DivisionCommanderAI.isShipIgnoredOrAvoidedByPlayer(myGroup, e)) continue;

            int bearingSurfaceDivs = 0;
            int bearingCarrierDivs = 0;
            int bearingShips = 0;
            float minDivDist = Float.MAX_VALUE;
            for (int di = 0, dn = myGroup.divisions.size(); di < dn; di++) {
                DivisionState d = myGroup.divisions.get(di);
                if (d == null || !d.isCombatEffective() || d.centroid == null) continue;
                if (d.archetype == DivisionArchetype.SERVICE_GROUP) continue;
                float distD = DivisionUiWidgets.distance(d.centroid, e.getLocation());
                if (distD < minDivDist) minDivDist = distD;
                boolean isCv = d.archetype != null && d.archetype.isCarrierArchetype();
                if (isCv) {
                    if (distD <= Math.max(4200f * fScale, d.standoffRange * 2.2f)) {
                        bearingCarrierDivs++;
                    }
                } else {
                    float dReach = Math.max(1550f * rScale, Math.max(d.avgEngageRange, d.standoffRange) * 1.48f);
                    if (distD <= dReach) {
                        bearingSurfaceDivs++;
                        List<ShipAPI> mems = d.getAliveMembers();
                        for (int mi = 0, mn = mems.size(); mi < mn; mi++) {
                            ShipAPI ms = mems.get(mi);
                            if (ms == null || ms.getLocation() == null || DivisionState.isShipUnable(ms)) continue;
                            float mReach = Math.max(850f * rScale, BattlefieldFirepowerEvaluator.resolveShipDirectFireReach(ms, d) * 1.25f);
                            if (DivisionUiWidgets.distance(ms.getLocation(), e.getLocation()) <= mReach) {
                                bearingShips++;
                            }
                        }
                    }
                }
            }
            for (int bi = 0, bn = friendlyBastions.size(); bi < bn; bi++) {
                DivisionState sb = friendlyBastions.get(bi);
                if (sb == null || !sb.isCombatEffective() || sb.centroid == null) continue;
                float distB = DivisionUiWidgets.distance(sb.centroid, e.getLocation());
                if (distB < minDivDist) minDivDist = distB;
                float bReach = Math.max(1550f * rScale, Math.max(sb.avgEngageRange, sb.standoffRange) * 1.25f + sb.spreadRadius * 0.5f);
                if (distB <= bReach) {
                    bearingSurfaceDivs++;
                    bearingShips += 2;
                }
            }
            if (bearingSurfaceDivs == 0 && bearingCarrierDivs == 0 && minDivDist > 3400f * rScale) continue;

            boolean ovl = e.getFluxTracker() != null && e.getFluxTracker().isOverloadedOrVenting();
            float eFlux = e.getFluxLevel();
            float eHull = e.getHullLevel();
            float eHard = (e.getFluxTracker() != null && e.getFluxTracker().getMaxFlux() > 1f)
                    ? (e.getFluxTracker().getHardFlux() / e.getFluxTracker().getMaxFlux()) : 0f;
            float distFleet = (fleetRef != null) ? DivisionUiWidgets.distance(fleetRef, e.getLocation()) : minDivDist;

            float score = bearingSurfaceDivs * 480f
                    + Math.min(8, bearingShips) * 145f
                    + bearingCarrierDivs * 340f
                    + (ovl ? 1400f : 0f)
                    + eFlux * 780f
                    + Math.max(0f, eFlux - 0.40f) * 900f
                    + eHard * 520f
                    + (1f - eHull) * 760f
                    + Math.max(0f, 0.65f - eHull) * 650f
                    - (distFleet / rScale) * 0.28f
                    - (minDivDist / rScale) * 0.22f;
            if (primEnemyDiv != null && primEnemyDiv.members != null && primEnemyDiv.members.contains(e)) {
                score += 240f;
            }
            if (e.isCruiser() || e.isCapital()) {
                score += 180f;
            } else if (e.isDestroyer()) {
                score += 90f;
            }
            if (e == prev) {
                score += 620f + 460f * eFlux + 420f * (1f - eHull) + (ovl ? 300f : 0f);
            }
            if (score > bestScore) {
                bestScore = score;
                best = e;
            }
        }
        if (best != myGroup.fleetPriorityFocusShip) {
            myGroup.fleetPriorityFocusShip = best;
            myGroup.fleetPriorityFocusSince = (best != null) ? now : -100f;
        }
    }

    /**
     * Spec 01 C2-INV-20: Evaluates the OTC's active C2 Spatial Primitive ({@code OtcAuthority}) and Operational
     * Maneuver Geometry ({@code Conduct of Battle x Authority}) symmetrically across Player, Allied AI, and Enemy OTCs:
     *  - {@code CARRIER_GUIDED_BREAKWATER}: Carrier Group acts as Fleet Guide on a retrograde/lateral lee orbit while
     *    surface divisions form a 110-deg curved anti-closure breakwater arc ahead.
     *  - {@code CONVERGENT_WOLFPACKS}: Open Flotilla partitions surface divisions into 2-3 convergent crossfire task
     *    cells that dynamically swap Lure (Trade Space) and Strike (Open-Flank) roles.
     *  - {@code CRUSHED_WING_OBLIQUE}: Battle Line weights ~70-75% of wing mass onto the enemy's most exposed flank
     *    while designating a single opposite-wing division as a standoff Refused Flank screen.
     *  - {@code DRESSED_BATTLELINE}: Balanced linear front.
     */
    private static final DivisionState[] SCRATCH_GEOM_SURF = new DivisionState[32];
    private static final float[] SCRATCH_WP_WX = new float[3];
    private static final float[] SCRATCH_WP_WY = new float[3];
    private static final float[] SCRATCH_WP_MASS = new float[3];
    private static final float[] SCRATCH_WP_INFP = new float[3];
    private static final float[] SCRATCH_WP_FLUXW = new float[3];
    private static final float[] SCRATCH_WP_LFRW = new float[3];
    private static final float[] SCRATCH_WP_EDEM = new float[3];
    private static final int[] SCRATCH_WP_CNT = new int[3];
    private static final Vector2f SCRATCH_WP_FOCUS = new Vector2f();

    public static void evaluateOperationalGeometryAndPrimitives(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup,
            float now) {
        if (myGroup == null) return;

        PermanentDivisionManager.OtcAuthority auth = (myGroup.authority != null)
                ? myGroup.authority
                : PermanentDivisionManager.OtcAuthority.COMMAND_BY_DIRECTION;
        switch (auth) {
            case POSITIVE_CONTROL:
                myGroup.activeSpatialPrimitive = DivisionModel.OtcSpatialPrimitive.DRESSED_ECHELON;
                break;
            case COMMAND_BY_NEGATION:
                myGroup.activeSpatialPrimitive = DivisionModel.OtcSpatialPrimitive.VETO_ENVELOPES;
                break;
            case FIRE_DISTRIBUTION_ONLY:
                myGroup.activeSpatialPrimitive = DivisionModel.OtcSpatialPrimitive.FIRE_CONTROL_SECTORS;
                break;
            case COMMAND_BY_DIRECTION:
            default:
                myGroup.activeSpatialPrimitive = DivisionModel.OtcSpatialPrimitive.OPERATIONAL_ZONES;
                break;
        }

        int prevCrushedSide = myGroup.crushedWingSide;
        DivisionState prevRefusedDiv = null;
        for (int i = 0, n = myGroup.divisions.size(); i < n; i++) {
            DivisionState d = myGroup.divisions.get(i);
            if (d != null && d.isRefusedWingScreen) {
                prevRefusedDiv = d;
                break;
            }
        }
        myGroup.activeOperationalGeometry = DivisionModel.OtcOperationalGeometry.DRESSED_BATTLELINE;
        myGroup.crushedWingSide = 0;
        myGroup.wolfpackCellCount = 0;
        for (int c = 0; c < 3; c++) {
            myGroup.wolfpackCellLure[c] = false;
            myGroup.wolfpackCellTsfSupply[c] = 0f;
            myGroup.wolfpackCellEnemyDemand[c] = 0f;
            myGroup.wolfpackCellAvgFlux[c] = 0f;
            myGroup.wolfpackCellDivCount[c] = 0;
        }
        myGroup.carrierGuideOrbitActive = false;
        myGroup.carrierBreakwaterRadius = 0f;

        int surfCount = 0;
        for (int i = 0, n = myGroup.divisions.size(); i < n; i++) {
            DivisionState d = myGroup.divisions.get(i);
            if (d == null) continue;
            d.wolfpackCellIndex = -1;
            d.wolfpackLureRole = false;
            d.isCrushedWingStrike = false;
            d.isRefusedWingScreen = false;
            if (!d.isCombatEffective() || d.centroid == null || isDivisionUnderPlayerOverride(d)) continue;
            if (d.archetype != null && (d.archetype.isCarrierArchetype() || d.archetype == DivisionArchetype.SERVICE_GROUP)) {
                continue;
            }
            if (d == myGroup.reserveDivision && !myGroup.reserveCommitted) continue;
            if (surfCount < SCRATCH_GEOM_SURF.length) {
                SCRATCH_GEOM_SURF[surfCount++] = d;
            }
        }

        if (isPursuitBattle(engine, myGroup) || isFullAssaultActive(engine, myGroup)) {
            return;
        }

        float wScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        float ax = myGroup.echelonFrameInitialized ? myGroup.echelonAxisX : 0f;
        float ay = myGroup.echelonFrameInitialized ? myGroup.echelonAxisY : getBattleGroupForwardDirY(myGroup);
        float px = ay;
        float py = -ax;

        // Visible enemy Center of Gravity for breakwater chord & wolfpack convergence
        Vector2f enemyFocus = null;
        if (myGroup.primaryThreatEnemyDivision != null
                && myGroup.primaryThreatEnemyDivision.isCombatEffective()
                && isDivisionVisibleToSide(engine, myGroup.side, myGroup.primaryThreatEnemyDivision)) {
            enemyFocus = getVisibleCentroidForSide(engine, myGroup.side, myGroup.primaryThreatEnemyDivision);
        } else if (myGroup.hasEnemyCenterOfGravity) {
            enemyFocus = myGroup.enemyCenterOfGravity;
        }

        // 1. CARRIER-GUIDED BREAKWATER (Carrier-Centric Ops / Carrier Screen)
        DivisionState carrierAnchor = findPrimaryCarrierAnchorDivision(myGroup);
        boolean carrierCentricPosture = carrierAnchor != null
                && carrierAnchor.centroid != null
                && (myGroup.operationalAnchor == PermanentDivisionManager.OperationalAnchor.CARRIER_SCREEN
                        || (myGroup.operationalAnchor != PermanentDivisionManager.OperationalAnchor.BATTLE_LINE
                                && myGroup.engagementDiscipline == PermanentDivisionManager.EngagementDiscipline.CLOSE_SCREEN));
        if (carrierCentricPosture) {
            myGroup.activeOperationalGeometry = DivisionModel.OtcOperationalGeometry.CARRIER_GUIDED_BREAKWATER;
            myGroup.carrierBreakwaterCenter.set(carrierAnchor.centroid);
            myGroup.carrierBreakwaterRadius = ((myGroup.engagementDiscipline == PermanentDivisionManager.EngagementDiscipline.CLOSE_SCREEN)
                    ? 1150f
                    : 1420f) * wScale;
            float hdgX = ax;
            float hdgY = ay;
            float distToThreat = Float.MAX_VALUE;
            if (enemyFocus != null) {
                float dx = enemyFocus.x - carrierAnchor.centroid.x;
                float dy = enemyFocus.y - carrierAnchor.centroid.y;
                float len = (float) Math.sqrt(dx * dx + dy * dy);
                if (len > 80f) {
                    hdgX = dx / len;
                    hdgY = dy / len;
                    distToThreat = len;
                }
            }
            myGroup.carrierBreakwaterHeadingDeg = CombatPhysicsProfile.fastAtan2Deg(hdgY, hdgX);

            // Retrograde + Lateral Lee Orbit when visible enemies close inside carrier standoff comfort envelope
            float cvStandoff = Math.max(2400f * wScale, carrierAnchor.standoffRange);
            if (enemyFocus != null && distToThreat < cvStandoff * 0.98f && auth != PermanentDivisionManager.OtcAuthority.FIRE_DISTRIBUTION_ONLY) {
                float halfW = (engine != null && engine.getMapWidth() > 2000f) ? (engine.getMapWidth() * 0.5f) : 9000f;
                float halfH = (engine != null && engine.getMapHeight() > 2000f) ? (engine.getMapHeight() * 0.5f) : 9000f;
                float maxX = halfW * 0.76f;
                float maxY = halfH * 0.78f;
                float backStep = Math.min(680f * wScale, Math.max(260f * wScale, (cvStandoff * 0.98f - distToThreat) * 0.65f));
                float latX = hdgY;
                float latY = -hdgX;
                DivisionModel.OtcBattleZone zPort = myGroup.battleZones[DivisionModel.OtcBattleZoneType.PORT_WING_SECTOR.ordinal()];
                DivisionModel.OtcBattleZone zStbd = myGroup.battleZones[DivisionModel.OtcBattleZoneType.STARBOARD_WING_SECTOR.ordinal()];
                float portDanger = (zPort != null && zPort.active ? zPort.hostileTsfDemand : 0f)
                        + Math.max(0f, (-maxX + 1200f) - carrierAnchor.centroid.x) * 0.04f;
                float stbdDanger = (zStbd != null && zStbd.active ? zStbd.hostileTsfDemand : 0f)
                        + Math.max(0f, carrierAnchor.centroid.x - (maxX - 1200f)) * 0.04f;
                float orbitSign = (portDanger <= stbdDanger) ? -1f : 1f;
                float latStep = 380f * wScale * orbitSign;
                float ox = Math.max(-maxX, Math.min(maxX, carrierAnchor.centroid.x - hdgX * backStep + latX * latStep));
                float oy = Math.max(-maxY, Math.min(maxY, carrierAnchor.centroid.y - hdgY * backStep + latY * latStep));
                myGroup.carrierGuideOrbitActive = true;
                myGroup.carrierGuideOrbitTarget.set(ox, oy);
            }
            return;
        }

        // 2. CONVERGENT WOLFPACKS (Light & Strike Warfare / Open Flotilla with >= 2 mobile surface divisions)
        if (myGroup.operationalAnchor == PermanentDivisionManager.OperationalAnchor.OPEN_FLOTILLA && surfCount >= 2) {
            myGroup.activeOperationalGeometry = DivisionModel.OtcOperationalGeometry.CONVERGENT_WOLFPACKS;
            int cellCount = (surfCount >= 6) ? 3 : 2;
            myGroup.wolfpackCellCount = cellCount;

            // Insertion-sort SCRATCH_GEOM_SURF[0..surfCount) by lateral u so left/center/right cells are spatially cohesive
            for (int i = 1; i < surfCount; i++) {
                DivisionState key = SCRATCH_GEOM_SURF[i];
                float keyU = (key.centroid.x - myGroup.echelonAnchor.x) * px + (key.centroid.y - myGroup.echelonAnchor.y) * py;
                int j = i - 1;
                while (j >= 0) {
                    DivisionState dj = SCRATCH_GEOM_SURF[j];
                    float djU = (dj.centroid.x - myGroup.echelonAnchor.x) * px + (dj.centroid.y - myGroup.echelonAnchor.y) * py;
                    if (djU <= keyU) break;
                    SCRATCH_GEOM_SURF[j + 1] = dj;
                    j--;
                }
                SCRATCH_GEOM_SURF[j + 1] = key;
            }

            for (int c = 0; c < 3; c++) {
                SCRATCH_WP_WX[c] = 0f;
                SCRATCH_WP_WY[c] = 0f;
                SCRATCH_WP_MASS[c] = 0f;
                SCRATCH_WP_INFP[c] = 0f;
                SCRATCH_WP_FLUXW[c] = 0f;
                SCRATCH_WP_LFRW[c] = 0f;
                SCRATCH_WP_EDEM[c] = 0f;
                SCRATCH_WP_CNT[c] = 0;
            }

            for (int i = 0; i < surfCount; i++) {
                DivisionState d = SCRATCH_GEOM_SURF[i];
                int cIdx = Math.min(cellCount - 1, (i * cellCount) / surfCount);
                d.wolfpackCellIndex = cIdx;
                float m = Math.max(2f, d.getLiveTsfPower());
                SCRATCH_WP_WX[cIdx] += d.centroid.x * m;
                SCRATCH_WP_WY[cIdx] += d.centroid.y * m;
                SCRATCH_WP_MASS[cIdx] += m;
                SCRATCH_WP_INFP[cIdx] += d.incomingInRangeFirepower + d.localEnemyStrength * 0.55f;
                SCRATCH_WP_FLUXW[cIdx] += d.avgFluxLevel * m;
                SCRATCH_WP_LFRW[cIdx] += d.localForceRatio * m;
                float divEnemyDemand = (d.localEnemyStrength > 1f)
                        ? d.localEnemyStrength
                        : (d.incomingInRangeFirepower > 4f && d.localForceRatio > 0.05f && d.localForceRatio < 4.5f
                                ? (m / Math.max(0.25f, d.localForceRatio))
                                : 0f);
                SCRATCH_WP_EDEM[cIdx] = Math.max(SCRATCH_WP_EDEM[cIdx], divEnemyDemand) + divEnemyDemand * 0.28f;
                SCRATCH_WP_CNT[cIdx]++;
            }

            int pressuredCell = -1;
            float worstPressure = 0f;
            for (int c = 0; c < cellCount; c++) {
                myGroup.wolfpackCellLure[c] = false;
                myGroup.wolfpackCellTsfSupply[c] = SCRATCH_WP_MASS[c];
                myGroup.wolfpackCellEnemyDemand[c] = SCRATCH_WP_EDEM[c] > 0f ? (SCRATCH_WP_EDEM[c] / 1.28f) : 0f;
                myGroup.wolfpackCellDivCount[c] = SCRATCH_WP_CNT[c];
                if (SCRATCH_WP_MASS[c] > 0.5f) {
                    myGroup.wolfpackCellCentroids[c].set(
                            SCRATCH_WP_WX[c] / SCRATCH_WP_MASS[c],
                            SCRATCH_WP_WY[c] / SCRATCH_WP_MASS[c]);
                    float avgFl = SCRATCH_WP_FLUXW[c] / SCRATCH_WP_MASS[c];
                    float avgLfr = SCRATCH_WP_LFRW[c] / SCRATCH_WP_MASS[c];
                    myGroup.wolfpackCellAvgFlux[c] = avgFl;
                    if (SCRATCH_WP_INFP[c] > 18f && (avgFl >= 0.32f || avgLfr < 0.98f)) {
                        float pScore = SCRATCH_WP_INFP[c] * (1.0f + avgFl);
                        if (pScore > worstPressure) {
                            worstPressure = pScore;
                            pressuredCell = c;
                        }
                    }
                } else {
                    myGroup.wolfpackCellCentroids[c].set(myGroup.echelonAnchor);
                }
            }
            // Only assign Lure role when at least one OTHER cell has substantially lighter enemy attention to exploit the flank!
            if (pressuredCell >= 0) {
                boolean otherCellFreeToStrike = false;
                for (int c = 0; c < cellCount; c++) {
                    if (c != pressuredCell && SCRATCH_WP_MASS[c] > 0.5f
                            && SCRATCH_WP_INFP[c] * 1.35f + 12f < SCRATCH_WP_INFP[pressuredCell]) {
                        otherCellFreeToStrike = true;
                        break;
                    }
                }
                if (otherCellFreeToStrike) {
                    myGroup.wolfpackCellLure[pressuredCell] = true;
                }
            }

            Vector2f focus;
            if (enemyFocus != null) {
                focus = enemyFocus;
            } else {
                SCRATCH_WP_FOCUS.set(
                        myGroup.echelonAnchor.x + ax * 1800f * wScale,
                        myGroup.echelonAnchor.y + ay * 1800f * wScale);
                focus = SCRATCH_WP_FOCUS;
            }
            float baseBackDeg = CombatPhysicsProfile.fastAtan2Deg(-ay, -ax);
            for (int c = 0; c < cellCount; c++) {
                float angleOff = (cellCount == 2)
                        ? (c == 0 ? -44f : 44f)
                        : (c == 0 ? -52f : (c == 1 ? 0f : 52f));
                float ang = baseBackDeg + angleOff;
                float rad = (myGroup.wolfpackCellLure[c] ? 1320f : 940f) * wScale;
                myGroup.wolfpackCellTargetPoints[c].set(
                        focus.x + CombatPhysicsProfile.fastCosDeg(ang) * rad,
                        focus.y + CombatPhysicsProfile.fastSinDeg(ang) * rad);
            }
            for (int i = 0; i < surfCount; i++) {
                DivisionState d = SCRATCH_GEOM_SURF[i];
                if (d.wolfpackCellIndex >= 0 && d.wolfpackCellIndex < 3) {
                    d.wolfpackLureRole = myGroup.wolfpackCellLure[d.wolfpackCellIndex];
                }
            }
            return;
        }

        // 3. CRUSHED-WING OBLIQUE (Linear Warfare under Positive Control / Command by Direction against multi-sector enemy lines)
        int organizedVisibleEnemyDivs = 0;
        int substantialVisibleContactClusters = 0;
        if (enemyGroup != null) {
            for (int i = 0, n = enemyGroup.divisions.size(); i < n; i++) {
                DivisionState ed = enemyGroup.divisions.get(i);
                if (ed == null || !ed.isCombatEffective() || !isDivisionVisibleToSide(engine, myGroup.side, ed)) continue;
                boolean isContactCluster = ed.divisionNumber >= 90
                        || (ed.id != null && (ed.id.startsWith("unassigned_") || ed.id.startsWith("indep_")));
                if (!isContactCluster) {
                    organizedVisibleEnemyDivs++;
                } else if (ed.getAliveMembers().size() >= 2 || getVisibleTsfPowerForSide(engine, myGroup.side, ed) >= 16f) {
                    substantialVisibleContactClusters++;
                }
            }
        }
        int effectiveEnemySectors = (organizedVisibleEnemyDivs > 0)
                ? organizedVisibleEnemyDivs
                : substantialVisibleContactClusters;
        boolean eligibleForObliqueCrush = myGroup.operationalAnchor == PermanentDivisionManager.OperationalAnchor.BATTLE_LINE
                && (auth == PermanentDivisionManager.OtcAuthority.POSITIVE_CONTROL
                        || auth == PermanentDivisionManager.OtcAuthority.COMMAND_BY_DIRECTION)
                && myGroup.mainBodyContactDeveloped
                && effectiveEnemySectors >= 2
                && ((auth == PermanentDivisionManager.OtcAuthority.POSITIVE_CONTROL && surfCount >= 3) || surfCount >= 4);
        if (eligibleForObliqueCrush) {
            DivisionModel.OtcBattleZone zPort = myGroup.battleZones[DivisionModel.OtcBattleZoneType.PORT_WING_SECTOR.ordinal()];
            DivisionModel.OtcBattleZone zStbd = myGroup.battleZones[DivisionModel.OtcBattleZoneType.STARBOARD_WING_SECTOR.ordinal()];
            float portScore = (zPort != null && zPort.active)
                    ? (zPort.seamOpportunityScore * 1.6f + (zPort.friendlyTsfSupply + zPort.alliedTsfSupply - zPort.hostileTsfDemand) * 0.40f + 12f)
                    : -20f;
            float stbdScore = (zStbd != null && zStbd.active)
                    ? (zStbd.seamOpportunityScore * 1.6f + (zStbd.friendlyTsfSupply + zStbd.alliedTsfSupply - zStbd.hostileTsfDemand) * 0.40f + 12f)
                    : -20f;
            if (prevCrushedSide == -1) portScore += 18f;
            else if (prevCrushedSide == 1) stbdScore += 18f;

            boolean hasOpenFlankOpportunity = ((zPort != null && zPort.active && zPort.seamOpportunityScore > 14f)
                    || (zStbd != null && zStbd.active && zStbd.seamOpportunityScore > 14f))
                    && Math.abs(portScore - stbdScore) >= 12f;
            if (hasOpenFlankOpportunity) {
                int crushSide = (portScore >= stbdScore) ? -1 : 1;
                myGroup.activeOperationalGeometry = DivisionModel.OtcOperationalGeometry.CRUSHED_WING_OBLIQUE;
                myGroup.crushedWingSide = crushSide;

                // Identify the single outer non-Main-Effort division on -crushSide as the Refused Wing Screen
                // (with incumbent sticky hysteresis + light/medium screen preference so the role does not hop across
                // crossing divisions or bench heavy Battlecruisers), and weight mobile wing/exploitation divisions
                // onto +crushSide to roll up the Open Flank!
                DivisionState refusedCand = null;
                float bestRefusedScore = 0f;
                for (int i = 0; i < surfCount; i++) {
                    DivisionState d = SCRATCH_GEOM_SURF[i];
                    if (d == myGroup.mainEffortDivision) continue;
                    float u = (d.centroid.x - myGroup.echelonAnchor.x) * px + (d.centroid.y - myGroup.echelonAnchor.y) * py;
                    float awayProj = u * (-crushSide);
                    boolean isIncumbent = (prevCrushedSide == crushSide && d == prevRefusedDiv && awayProj >= -220f * wScale);
                    if (awayProj <= 0f && !isIncumbent) continue;
                    float screenBias = (d.archetype != null && !d.archetype.isHeavyLineArchetype()) ? (220f * wScale) : 0f;
                    float stickyBias = isIncumbent ? (650f * wScale) : 0f;
                    float score = awayProj + screenBias + stickyBias;
                    if (score > bestRefusedScore) {
                        bestRefusedScore = score;
                        refusedCand = d;
                    }
                }
                if (refusedCand != null) {
                    refusedCand.isRefusedWingScreen = true;
                }
                for (int i = 0; i < surfCount; i++) {
                    DivisionState d = SCRATCH_GEOM_SURF[i];
                    if (d == myGroup.mainEffortDivision || d == refusedCand) continue;
                    float u = (d.centroid.x - myGroup.echelonAnchor.x) * px + (d.centroid.y - myGroup.echelonAnchor.y) * py;
                    if (u * crushSide >= -280f * wScale
                            || d.fleetRelativeRole == DivisionModel.FleetRelativeDivisionRole.INNER_EXPLOITATION) {
                        d.isCrushedWingStrike = true;
                    }
                }
            }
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
        float cmdCadence = BattlefieldFirepowerEvaluator.isDivisionUnderConvergence(myGroup, null) ? 2.0f : 3.0f;
        if (myGroup.activeIndependentCommand != DivisionModel.FleetIndependentCommand.NONE
                && (now - myGroup.lastIndependentCommandUpdateTime) < cmdCadence) {
            return;
        }
        myGroup.lastIndependentCommandUpdateTime = now;

        float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        float fwdDirY = getBattleGroupForwardDirY(myGroup);
        myGroup.fleetIndependentCarrierPoint.set(
                myGroup.fleetCentroid.x,
                myGroup.fleetCentroid.y - fwdDirY * 540f * rScale);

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
            myGroup.fleetIndependentCommandPoint.set(anchor.x, anchor.y + fwdDirY * 140f * rScale);
        } else if (myGroup.currentPhase == BattlePhase.APPROACH && !primaryVisible) {
            myGroup.activeIndependentCommand = DivisionModel.FleetIndependentCommand.RALLY_ON_FLEET_CENTER;
            myGroup.fleetIndependentCommandPoint.set(
                    myGroup.fleetCentroid.x,
                    myGroup.fleetCentroid.y + fwdDirY * 220f * rScale);
        } else {
            myGroup.activeIndependentCommand = (myGroup.currentPhase == BattlePhase.COORDINATED_STRIKE)
                    ? DivisionModel.FleetIndependentCommand.PRESS_COORDINATED_STRIKE
                    : DivisionModel.FleetIndependentCommand.ENGAGE_PRIMARY_SECTOR;
            if (primaryVisible) {
                Vector2f ePos = getVisibleCentroidForSide(engine, myGroup.side, primary);
                myGroup.fleetIndependentCommandPoint.set(ePos);
            } else {
                myGroup.fleetIndependentCommandPoint.set(myGroup.fleetCentroid.x, myGroup.fleetCentroid.y + fwdDirY * 600f * rScale);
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
        return ship.getShipAI() == null;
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
        float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        for (ShipAPI s : myGroup.friendlyIndependentShips) {
            if (s == null || !s.isAlive() || divMembers.contains(s)) continue;
            if (isPlayerManuallyPiloting(engine, s)) continue;
            ShipwideAIFlags flags = s.getAIFlags();
            if (flags == null) continue;

            // Lane-preserving fleet-wide step-back target (never clumps independent ships into a single pinpoint deathball)
            Vector2f laneRetreatGoal = new Vector2f(
                    s.getLocation().x,
                    s.getLocation().y - fwdDirY * 360f * rScale);

            switch (myGroup.activeIndependentCommand) {
                case RALLY_ON_FLEET_CENTER: {
                    if (isPursuit) break;
                    Vector2f laneRallyGoal = new Vector2f(
                            s.getLocation().x,
                            myGroup.fleetIndependentCommandPoint.y);
                    if (DivisionUiWidgets.distance(s.getLocation(), laneRallyGoal) > 1650f * rScale) {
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
                    if (DivisionUiWidgets.distance(s.getLocation(), myGroup.fleetIndependentCommandPoint) > 1950f * rScale) {
                        flags.setFlag(AIFlags.CAMP_LOCATION, 0.85f, sectorGoal);
                    }
                    break;
                }
                case ENGAGE_PRIMARY_SECTOR:
                case PRESS_COORDINATED_STRIKE: {
                    if (DivisionUiWidgets.distance(s.getLocation(), myGroup.fleetIndependentCommandPoint) > 2350f * rScale) {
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

        float now = (engine != null) ? engine.getTotalElapsedTime(false) : 0f;
        if (myGroup.mainEffortDivision == null
                || !myGroup.mainEffortDivision.isAbleCombatEffective()
                || isDivisionUnderPlayerOverride(myGroup.mainEffortDivision)) {
            myGroup.mainEffortDivision = selectMainEffortDivision(engine, myGroup, enemyGroup, now);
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
            updateFleetEchelonFrame(engine, myGroup, enemyGroup, now);
            return;
        }
        if (resolved == null || resolved == PermanentDivisionManager.FleetWideFormation.DOCTRINAL_AUTO) {
            resolved = resolveDoctrinalAutoFleetFormation(engine, myGroup, enemyGroup, active);
        }
        myGroup.activeFleetWideFormation = resolved;

        float axisX = 0f;
        float axisY = getBattleGroupForwardDirY(myGroup);
        Vector2f formOrigin = (myGroup.otcCommandedDivisionCount > 0) ? myGroup.otcTaskGroupCentroid : myGroup.fleetCentroid;
        if (myGroup.mainBodyContactDeveloped
                && myGroup.primaryThreatEnemyDivision != null
                && computeStabilizedOperationalThreatAxis(engine, myGroup, enemyGroup, formOrigin, SCRATCH_ECH_AXIS)) {
            axisX = SCRATCH_ECH_AXIS[0];
            axisY = SCRATCH_ECH_AXIS[1];
        }
        float perpX = axisY;
        float perpY = -axisX;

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

        if (!myGroup.fleetAdvanceOriginInitialized && myGroup.mainEffortDivision != null && myGroup.mainEffortDivision.centroid != null) {
            myGroup.fleetAdvanceOriginX = myGroup.mainEffortDivision.centroid.x;
            myGroup.fleetAdvanceOriginInitialized = true;
        } else if (myGroup.mainBodyContactDeveloped && myGroup.mainEffortDivision != null && myGroup.mainEffortDivision.centroid != null) {
            myGroup.fleetAdvanceOriginX = myGroup.fleetAdvanceOriginX * 0.90f + myGroup.mainEffortDivision.centroid.x * 0.10f;
        }

        orderCombatDivisionsByConsent(myGroup, combatDivs, perpX, perpY, now);
        // Harmonize unmarshalled divisions AFTER consentedWingSide is assigned and BEFORE lane-width sizing
        // so both AI and Player fleets size fleet lanes for the actual intra-division formations that deploy.
        if (!myGroup.initialDeploymentDone) {
            for (int i = 0, n = active.size(); i < n; i++) {
                DivisionState d = active.get(i);
                if (d != null && !d.initialDeploymentMarshalled) {
                    DivisionCommanderAI.evaluateAndUpdateDivisionFormation(engine, d, myGroup, now);
                }
            }
        }
        assignCombatDivisionsFleetFormationOffsets(
                engine, combatDivs, resolved, axisX, axisY, perpX, perpY, !myGroup.mainBodyContactDeveloped);
        assignSupportDivisionsFleetFormationOffsets(supportDivs, resolved, axisX, axisY, perpX, perpY);
        updateFleetEchelonFrame(engine, myGroup, enemyGroup, now);
    }

    /**
     * Spec 01 C2-INV-29: Computes a division's true lateral half-width footprint (su) from its ship count,
     * hull spacing, and active formation geometry so adjacent divisions in a fleet-wide formation NEVER overlap!
     */
    static float computeDivisionLateralHalfWidth(DivisionState d, float iScale) {
        if (d == null) return 320f * iScale;
        int n = (d.members != null && !d.members.isEmpty()) ? d.members.size() : 3;
        float spacing = Math.max(210f * iScale, d.stationSpacing);
        PermanentDivisionManager.DivisionFormation fm = (d.activeFormation != null)
                ? d.activeFormation
                : (d.doctrinalFormation != null ? d.doctrinalFormation : PermanentDivisionManager.DivisionFormation.LINE_ABREAST);
        float maxHullR = 65f;
        if (d.members != null) {
            for (int i = 0; i < d.members.size(); i++) {
                ShipAPI s = d.members.get(i);
                if (s != null && s.isAlive() && !s.isHulk()) {
                    float r = CombatPhysicsProfile.resolvePhysicalShieldOrHullRadius(s);
                    if (r > maxHullR) maxHullR = r;
                }
            }
        }
        float halfSpan;
        switch (fm) {
            case LINE_AHEAD:
                halfSpan = spacing * 0.35f + maxHullR;
                break;
            case FORWARD_WEDGE:
            case REVERSE_WEDGE:
            case ECHELON_LEFT:
            case ECHELON_RIGHT:
                halfSpan = Math.max(0.5f, (n - 1) * 0.34f) * spacing + maxHullR;
                break;
            case CIRCLE:
            case PROTECTIVE_CIRCLE:
                halfSpan = spacing * 0.72f + maxHullR;
                break;
            case FORWARD_SEMICIRCLE:
            case REVERSE_SEMICIRCLE:
            case LINE_ABREAST:
            case NONE:
            default:
                halfSpan = Math.max(0.5f, (n - 1) * 0.50f) * spacing + maxHullR * 0.90f;
                break;
        }
        float divIntHalf = (d.divisionInterval > 0f) ? (d.divisionInterval * 0.41f) : (260f * iScale);
        float maxCap = Math.max(700f * iScale, (d.divisionInterval > 0f ? d.divisionInterval * 0.48f : 700f * iScale));
        return Math.max(250f * iScale, Math.min(maxCap, Math.max(halfSpan, divIntHalf)));
    }

    private static float estimateSidePreBattleCombatStrength(CombatEngineAPI engine, int side) {
        if (engine == null) return 0f;
        CombatFleetManagerAPI fm = engine.getFleetManager(side);
        if (fm == null) return 0f;
        float total = 0f;
        List<FleetMemberAPI> deployed = fm.getDeployedCopy();
        if (deployed != null) {
            for (int i = 0, n = deployed.size(); i < n; i++) {
                FleetMemberAPI m = deployed.get(i);
                if (m == null || m.isFighterWing()) continue;
                float s = ShipCapabilityProfile.computeFleetMemberPhysicalStrength(m);
                total += m.isCivilian() ? (s * 0.28f) : s;
            }
        }
        List<FleetMemberAPI> reserves = fm.getReservesCopy();
        if (reserves != null) {
            for (int i = 0, n = reserves.size(); i < n; i++) {
                FleetMemberAPI m = reserves.get(i);
                if (m == null || m.isFighterWing()) continue;
                float s = ShipCapabilityProfile.computeFleetMemberPhysicalStrength(m);
                total += m.isCivilian() ? (s * 0.28f) : s;
            }
        }
        return total;
    }

    private static PermanentDivisionManager.FleetWideFormation resolveDoctrinalAutoFleetFormation(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup,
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
        float effForceRatio = myGroup.forceRatio;
        // Wave-1 deployment (t=0.01s) runs before the opposing side deploys and before the first OTC tick sets forceRatio:
        // estimate pre-battle strength ratio symmetrically from FleetManager deployed+reserve combat rosters (zero DP).
        if (!myGroup.initialDeploymentDone
                && Math.abs(effForceRatio - 1.0f) < 0.005f
                && myGroup.totalEnemyStrength <= 0.1f
                && (enemyGroup == null || enemyGroup.totalFriendlyStrength <= 0.1f)
                && engine != null) {
            float myPreTsf = estimateSidePreBattleCombatStrength(engine, myGroup.side);
            float enPreTsf = estimateSidePreBattleCombatStrength(engine, 1 - myGroup.side);
            if (myPreTsf > 1f && enPreTsf > 1f) {
                effForceRatio = myPreTsf / enPreTsf;
            }
        }
        if (hasCarrier && effForceRatio < 0.92f) {
            return PermanentDivisionManager.FleetWideFormation.FLEET_PROTECTIVE_BASTION;
        }
        if (myGroup.organizationRatio < 0.55f) {
            return (heavyLineDivs >= 1 && active.size() >= 2)
                    ? PermanentDivisionManager.FleetWideFormation.GRAND_WEDGE_SPEARHEAD
                    : PermanentDivisionManager.FleetWideFormation.GRAND_LINE_ABREAST;
        }
        if (BattlefieldFirepowerEvaluator.isDivisionUnderConvergence(myGroup, null) && fastFlankers >= 2 && active.size() >= 3) {
            return PermanentDivisionManager.FleetWideFormation.CRESCENT_HORNS;
        }
        if ((effForceRatio >= 1.22f && active.size() >= 3)
                || (heavyLineDivs >= 2 && effForceRatio >= 1.05f && active.size() >= 3)) {
            return PermanentDivisionManager.FleetWideFormation.GRAND_WEDGE_SPEARHEAD;
        }
        if (effForceRatio < 0.80f && active.size() >= 3) {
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
            float perpY,
            boolean preContactApproach) {
        int nCombat = combatDivs.size();
        float iScale = Math.max(
                CombatPhysicsProfile.getGlobalDivisionIntervalMult(),
                CombatPhysicsProfile.getWeaponRangeScale(engine) > 1.25f
                        ? (0.30f + 0.70f * CombatPhysicsProfile.getWeaponRangeScale(engine))
                        : 1.0f);
        float mapSpanCap = (engine != null && engine.getMapWidth() > 0f)
                ? (engine.getMapWidth() * 0.36f)
                : (4200f * iScale);
        float maxSpanHalf = mapSpanCap;
        // Spec 01 C2-INV-29: Precompute cumulative edge-to-edge lateral slots using each division's physical lateral
        // footprint half-width so wide LINE_ABREAST cruiser/capital divisions NEVER spawn or march overlapping,
        // while keeping staggered wedge/crescent ranks within mutual fire support and never letting frigate spam
        // compress core capital/cruiser line spacing!
        float[] halfWidths = new float[nCombat];
        boolean[] isLightOuterArr = new boolean[nCombat];
        for (int cIdx = 0; cIdx < nCombat; cIdx++) {
            DivisionState cd = combatDivs.get(cIdx);
            halfWidths[cIdx] = computeDivisionLateralHalfWidth(cd, iScale);
            isLightOuterArr[cIdx] = cd != null && cd.archetype != null
                    && (cd.archetype.isFrigateArchetype()
                    || cd.archetype == DivisionArchetype.PHASE_DIVISION
                    || cd.archetype == DivisionArchetype.MISSILE_PHASE_DIVISION);
        }
        float interDivGap = 150f * iScale;
        float[] cumLat = new float[nCombat];
        float[] fwdArr = new float[nCombat];
        int[] rankArr = new int[nCombat];
        int[] sideArr = new int[nCombat];
        float portEdge = (nCombat > 0) ? -halfWidths[0] : 0f;
        float stbdEdge = (nCombat > 0) ? halfWidths[0] : 0f;
        float coreMaxLatAbs = 0f;

        for (int i = 0; i < nCombat; i++) {
            DivisionState d = combatDivs.get(i);
            float hw = halfWidths[i];
            float rawInterval = Math.max(680f * iScale, Math.min(960f * iScale, hw * 2.0f + interDivGap));
            boolean isLightOuterHorn = isLightOuterArr[i];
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
                        float stepScale = (isLightOuterHorn && wingRank > 3) ? 0.52f : 0.72f;
                        if (isLightOuterHorn && wingRank > 3) {
                            float extraRank = wingRank - 3;
                            fwd = (420f - (3.0f + extraRank * 0.35f) * 480f) * iScale;
                        } else {
                            fwd = (420f - wingRank * 480f) * iScale;
                        }
                        if (side < 0) {
                            lat = portEdge - interDivGap * 0.60f - hw * stepScale;
                            portEdge = lat - hw * stepScale;
                        } else {
                            lat = stbdEdge + interDivGap * 0.60f + hw * stepScale;
                            stbdEdge = lat + hw * stepScale;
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
                        float stepScale = (isLightOuterHorn && wingRank > 3) ? 0.52f : 0.72f;
                        if (isLightOuterHorn && wingRank > 3) {
                            float extraRank = wingRank - 3;
                            fwd = (-280f + (3.0f + extraRank * 0.35f) * 440f) * iScale;
                        } else {
                            fwd = (-280f + wingRank * 440f) * iScale;
                        }
                        if (side < 0) {
                            lat = portEdge - interDivGap * 0.60f - hw * stepScale;
                            portEdge = lat - hw * stepScale;
                        } else {
                            lat = stbdEdge + interDivGap * 0.60f + hw * stepScale;
                            stbdEdge = lat + hw * stepScale;
                        }
                        rankIdx = wingRank;
                        wingSide = side;
                    }
                    break;
                }
                case REFUSED_FLANK_OBLIQUE: {
                    float centered = i - (nCombat - 1) * 0.5f;
                    lat = centered * Math.min(rawInterval, maxSpanHalf / Math.max(1f, nCombat * 0.5f)) * 0.85f;
                    fwd = (360f - i * 340f) * iScale;
                    rankIdx = i;
                    wingSide = (i == 0) ? 0 : 1;
                    break;
                }
                case REFUSED_FLANK_LEFT: {
                    float centered = (nCombat - 1) * 0.5f - i;
                    lat = centered * Math.min(rawInterval, maxSpanHalf / Math.max(1f, nCombat * 0.5f)) * 0.85f;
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
                        float stepScale = (isLightOuterHorn && wingRank > 3) ? 0.52f : 0.78f;
                        fwd = (-60f + Math.min(260f, wingRank * 110f)) * iScale;
                        if (side < 0) {
                            lat = portEdge - interDivGap * 0.68f - hw * stepScale;
                            portEdge = lat - hw * stepScale;
                        } else {
                            lat = stbdEdge + interDivGap * 0.68f + hw * stepScale;
                            stbdEdge = lat + hw * stepScale;
                        }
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
                        float stepScale = (isLightOuterHorn && wingRank > 3) ? 0.52f : 0.78f;
                        fwd = (260f - Math.min(480f, wingRank * 210f)) * iScale;
                        if (side < 0) {
                            lat = portEdge - interDivGap * 0.68f - hw * stepScale;
                            portEdge = lat - hw * stepScale;
                        } else {
                            lat = stbdEdge + interDivGap * 0.68f + hw * stepScale;
                            stbdEdge = lat + hw * stepScale;
                        }
                        rankIdx = wingRank;
                        wingSide = side;
                    }
                    break;
                }
                case CHECKERBOARD_QUINCUNX: {
                    int rank = i % 2;
                    float centered = i - (nCombat - 1) * 0.5f;
                    fwd = ((rank == 0) ? 240f : -380f) * iScale;
                    lat = centered * Math.min(rawInterval, maxSpanHalf / Math.max(1f, nCombat * 0.5f)) * 0.80f;
                    rankIdx = rank;
                    wingSide = (centered < -0.05f) ? -1 : ((centered > 0.05f) ? 1 : 0);
                    break;
                }
                case FLEET_PROTECTIVE_BASTION: {
                    float angleDeg = (nCombat == 1)
                            ? 0f
                            : (-75.6f + (151.2f * i) / (nCombat - 1));
                    float radius = Math.max(820f * iScale, rawInterval * 0.88f);
                    fwd = CombatPhysicsProfile.fastCosDeg(angleDeg) * radius;
                    lat = CombatPhysicsProfile.fastSinDeg(angleDeg) * radius;
                    rankIdx = 0;
                    wingSide = (lat < -50f) ? -1 : ((lat > 50f) ? 1 : 0);
                    break;
                }
                case GRAND_LINE_ABREAST:
                case DOCTRINAL_AUTO:
                default: {
                    if (i == 0) {
                        lat = 0f;
                        rankIdx = 0;
                        wingSide = 0;
                    } else {
                        int wingRank = (i + 1) / 2;
                        int side = (i % 2 == 1) ? -1 : 1;
                        float stepScale = (isLightOuterHorn && wingRank > 3) ? 0.58f : 0.90f;
                        if (side < 0) {
                            lat = portEdge - interDivGap * 0.85f - hw * stepScale;
                            portEdge = lat - hw * stepScale;
                        } else {
                            lat = stbdEdge + interDivGap * 0.85f + hw * stepScale;
                            stbdEdge = lat + hw * stepScale;
                        }
                        rankIdx = wingRank;
                        wingSide = side;
                    }
                    fwd = (i == 0) ? 90f * iScale : 0f;
                    if (i > 0) {
                        PermanentDivisionManager.LineStation lst = (d.lineStation != null)
                                ? d.lineStation
                                : PermanentDivisionManager.LineStation.CENTER;
                        if (lst == PermanentDivisionManager.LineStation.VAN) {
                            fwd += 0.28f * rawInterval;
                        } else if (lst == PermanentDivisionManager.LineStation.REAR) {
                            fwd -= 0.34f * rawInterval;
                        }
                    }
                    break;
                }
            }
            if (preContactApproach
                    && i == nCombat - 1
                    && (nCombat - 1) % 2 == 1
                    && d.consentedWingSide == 1
                    && wingSide == -1
                    && resolved != PermanentDivisionManager.FleetWideFormation.REFUSED_FLANK_OBLIQUE
                    && resolved != PermanentDivisionManager.FleetWideFormation.REFUSED_FLANK_LEFT) {
                lat = stbdEdge + interDivGap * 0.85f + hw * 0.88f;
                stbdEdge = lat + hw * 0.88f;
                wingSide = 1;
            }
            cumLat[i] = lat;
            fwdArr[i] = fwd;
            rankArr[i] = rankIdx;
            sideArr[i] = wingSide;
            // Only measure core line divisions against core span cap so frigate spam NEVER compresses capital/cruiser spacing!
            if (!isLightOuterHorn) {
                float ext = Math.abs(lat) + hw * 0.5f;
                if (ext > coreMaxLatAbs) coreMaxLatAbs = ext;
            }
        }

        // Compress core line ONLY if core divisions alone exceed map width; clamp outer frigate-spam horns to map width independently
        float coreCompress = (coreMaxLatAbs > maxSpanHalf && coreMaxLatAbs > 1f)
                ? Math.max(0.65f, maxSpanHalf / coreMaxLatAbs)
                : 1.0f;
        for (int i = 0; i < nCombat; i++) {
            DivisionState d = combatDivs.get(i);
            float lat = cumLat[i] * coreCompress;
            if (Math.abs(lat) > maxSpanHalf) {
                lat = Math.signum(lat) * maxSpanHalf;
            }
            float fwd = fwdArr[i];
            d.fleetFormationRank = rankArr[i];
            d.fleetFormationWingSide = sideArr[i];
            d.fleetFormationSlotIndex = i;
            if (d.consentedWingSide == 0 && sideArr[i] != 0) {
                d.consentedWingSide = sideArr[i];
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
                baseFwd = -100f;
            } else if (st == PermanentDivisionManager.LineStation.VAN && d.archetype != DivisionArchetype.SERVICE_GROUP) {
                baseFwd = 150f;
            } else if (st == PermanentDivisionManager.LineStation.CENTER && d.archetype != DivisionArchetype.SERVICE_GROUP) {
                baseFwd = -220f;
            } else {
                baseFwd = -460f;
            }
            float fwd = baseFwd * iScale;
            float lat = centered * interval * 0.58f;
            d.fleetFormationRank = (st == PermanentDivisionManager.LineStation.VAN) ? 0
                    : (st == PermanentDivisionManager.LineStation.CENTER ? 1 : 2);
            d.fleetFormationWingSide = (centered < -0.05f) ? -1 : ((centered > 0.05f) ? 1 : 0);
            d.fleetFormationSlotIndex = 100 + i;
            d.consentedWingSide = 0;
            d.fleetFormationOffset.set(axisX * fwd + perpX * lat, axisY * fwd + perpY * lat);
            d.hasFleetFormationOffset = true;
        }
    }

    // Spec 01 C2-INV-34: Unified automatic reserve eligibility thresholds shared by
    // synchronizeGrandFormationConsent and evaluateOtcStrategy so both passes never disagree in the same tick.
    private static final int RESERVE_MIN_OTC_DIVISIONS = 4;
    private static final float RESERVE_AUTO_MAX_TIME_PLAY = 45f;
    private static final float RESERVE_AUTO_MAX_TIME_NO_PLAY = 30f;
    private static final float RESERVE_AUTO_MAX_AGGRESSION_PLAY = 1.28f;
    private static final float RESERVE_AUTO_MAX_AGGRESSION_NO_PLAY = 1.15f;

    /**
     * Spec 01 C2-INV-34: Single canonical Main Effort selector used by synchronizeGrandFormationConsent,
     * evaluateOtcStrategy, and updateFleetWideFormationGeometry.
     */
    private static DivisionState selectMainEffortDivision(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup,
            float now) {
        if (myGroup == null || myGroup.divisions == null || myGroup.divisions.isEmpty()) {
            return null;
        }
        if (isOrchestratedAdvanceActive(engine, myGroup, enemyGroup)
                && myGroup.mainEffortDivision != null
                && myGroup.mainEffortDivision.isAbleCombatEffective()
                && !isDivisionUnderPlayerOverride(myGroup.mainEffortDivision)) {
            return myGroup.mainEffortDivision;
        }
        DivisionState strongestLineDiv = null;
        float strongestLineFp = -Float.MAX_VALUE;
        for (int i = 0, n = myGroup.divisions.size(); i < n; i++) {
            DivisionState div = myGroup.divisions.get(i);
            if (div == null || !div.isAbleCombatEffective() || isDivisionUnderPlayerOverride(div)) continue;
            float score = computeMainEffortCandidateScore(myGroup, div, now);
            if (score > strongestLineFp) {
                strongestLineFp = score;
                strongestLineDiv = div;
            }
        }
        return strongestLineDiv;
    }

    private static boolean evaluateFrontlineInCloseFightForReserve(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            boolean explicitOpeningReserve,
            boolean crisis,
            boolean hasEndangeredMainOrWing,
            float minContactDist,
            float effForceRatio) {
        if (myGroup == null) return false;
        float wScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        boolean genuineLineContact = myGroup.fleetEngagementLevel >= 0.26f
                || crisis
                || (minContactDist < 1650f * wScale && hasEndangeredMainOrWing);
        boolean fairOrToughMainBodyApproaching = !explicitOpeningReserve
                && myGroup.mainBodyContactDeveloped
                && minContactDist < 4200f * wScale
                && effForceRatio <= 1.28f;
        return (genuineLineContact
                && (effForceRatio <= 1.18f || crisis || myGroup.fleetEngagementLevel >= 0.38f))
                || fairOrToughMainBodyApproaching;
    }

    private static boolean shouldHoldReserveDivision(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            DivisionState bestReserveCandidate,
            int otcActiveDivCount,
            BattlePhase phase,
            boolean frontlineInCloseFight,
            float now) {
        if (myGroup == null || bestReserveCandidate == null) return false;
        boolean isPursuitInterception = (myGroup.missionContext == MissionContextType.INTERCEPTION)
                || isPursuitBattle(engine, myGroup);
        boolean isRearguardEscape = (myGroup.missionContext == MissionContextType.REARGUARD_ACTION);
        if (isPursuitInterception || isRearguardEscape) {
            return false;
        }
        if (myGroup.authority == null || !myGroup.authority.allowsRetasking()) {
            return false;
        }
        if (myGroup.reserveCommitted || frontlineInCloseFight) {
            return false;
        }
        boolean explicitOpeningReserve =
                DivisionCommanderAI.resolveActiveMission(bestReserveCandidate, now) == DivisionMissionType.RESERVE;
        if (explicitOpeningReserve) {
            return phase != BattlePhase.FIGHTING_RETIREMENT
                    && phase != BattlePhase.GENERAL_CHASE;
        }
        if (myGroup.isPlayEnabled(OtcPlay.RESERVE_AND_GENERAL_CHASE)) {
            return (now < RESERVE_AUTO_MAX_TIME_PLAY)
                    && (otcActiveDivCount >= RESERVE_MIN_OTC_DIVISIONS)
                    && phase != BattlePhase.FIGHTING_RETIREMENT
                    && phase != BattlePhase.GENERAL_CHASE
                    && (myGroup.otc.aggressionBias <= RESERVE_AUTO_MAX_AGGRESSION_PLAY);
        }
        return (now < RESERVE_AUTO_MAX_TIME_NO_PLAY)
                && (otcActiveDivCount >= RESERVE_MIN_OTC_DIVISIONS)
                && (phase == BattlePhase.APPROACH)
                && (myGroup.otc.aggressionBias <= RESERVE_AUTO_MAX_AGGRESSION_NO_PLAY);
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
        for (int i = 0, n = myGroup.divisions.size(); i < n; i++) {
            DivisionState div = myGroup.divisions.get(i);
            if (div != null && div.isAbleCombatEffective() && !isDivisionUnderPlayerOverride(div)) {
                activeDivCount++;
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

        DivisionState strongestLineDiv = selectMainEffortDivision(engine, myGroup, enemyGroup, now);
        myGroup.mainEffortDivision = strongestLineDiv;

        DivisionState bestReserve = selectConsentedReserveCandidate(
                engine, myGroup, enemyGroup, strongestLineDiv, activeDivCount, now);
        float minContactDist = (enemyGroup != null) ? minDistanceBetweenFleets(engine, myGroup, enemyGroup) : Float.MAX_VALUE;
        float effRatio = (myGroup.otcCommandedDivisionCount > 0) ? myGroup.otcTheaterForceRatio : myGroup.forceRatio;
        boolean explicitOpeningReserve = bestReserve != null
                && DivisionCommanderAI.resolveActiveMission(bestReserve, now) == DivisionMissionType.RESERVE;
        boolean frontlineInCloseFight = evaluateFrontlineInCloseFightForReserve(
                engine, myGroup, explicitOpeningReserve, false, false, minContactDist, effRatio);
        boolean isPursuit = isPursuitBattle(engine, myGroup);
        boolean holdReserve = shouldHoldReserveDivision(
                engine, myGroup, bestReserve, activeDivCount, myGroup.currentPhase, frontlineInCloseFight, now);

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
        float liveTsf = div.getLiveTsfPower();
        float totalAnvilUnits = div.anvilDurability > 100f
                ? (div.anvilDurability / 1950f)
                : (div.totalEffectiveHp > 100f ? (div.totalEffectiveHp / 1950f) : liveTsf);
        // Top-3 hull concentration with diminishing marginal frontage (>3 hulls at 0.30x):
        // 2 Battleships retain 100% of their capital anvil weight and beat 5 Cruisers, while a 4-ship intact
        // Cruiser line can still take over Main Effort if a Battleship division is whittled down to 1 hull!
        float bestShipAnvil1 = 0f;
        float bestShipAnvil2 = 0f;
        float bestShipAnvil3 = 0f;
        float bestShipMaxAnvil = 0f;
        float bestShipTsf1 = 0f;
        float bestShipTsf2 = 0f;
        float bestShipTsf3 = 0f;
        for (int i = 0, n = div.members.size(); i < n; i++) {
            ShipAPI s = div.members.get(i);
            if (s == null || DivisionState.isShipUnable(s)) continue;
            float sMaxAnv = BattlefieldFirepowerEvaluator.computeShipAnvilDurability(s, true);
            if (sMaxAnv > bestShipMaxAnvil) {
                bestShipMaxAnvil = sMaxAnv;
            }
            float sAnv = BattlefieldFirepowerEvaluator.computeShipAnvilDurability(s, false) / 1950f;
            if (sAnv > bestShipAnvil1) {
                bestShipAnvil3 = bestShipAnvil2;
                bestShipAnvil2 = bestShipAnvil1;
                bestShipAnvil1 = sAnv;
            } else if (sAnv > bestShipAnvil2) {
                bestShipAnvil3 = bestShipAnvil2;
                bestShipAnvil2 = sAnv;
            } else if (sAnv > bestShipAnvil3) {
                bestShipAnvil3 = sAnv;
            }
            float sTsf = BattlefieldFirepowerEvaluator.computeEffectiveShipCombatPower(s);
            if (sTsf > bestShipTsf1) {
                bestShipTsf3 = bestShipTsf2;
                bestShipTsf2 = bestShipTsf1;
                bestShipTsf1 = sTsf;
            } else if (sTsf > bestShipTsf2) {
                bestShipTsf3 = bestShipTsf2;
                bestShipTsf2 = sTsf;
            } else if (sTsf > bestShipTsf3) {
                bestShipTsf3 = sTsf;
            }
        }
        float topThreeAnvil = (bestShipAnvil1 > 0f) ? (bestShipAnvil1 + bestShipAnvil2 + bestShipAnvil3) : totalAnvilUnits;
        float topThreeTsf = (bestShipTsf1 > 0f) ? (bestShipTsf1 + bestShipTsf2 + bestShipTsf3) : liveTsf;
        float anvilUnits = topThreeAnvil + Math.max(0f, totalAnvilUnits - topThreeAnvil) * 0.25f;
        float effectiveTsf = topThreeTsf + Math.max(0f, liveTsf - topThreeTsf) * 0.25f;
        float mainScore = (anvilUnits * 0.72f + effectiveTsf * 0.48f) * (1.20f - 0.50f * div.avgFluxLevel);

        DivisionArchetype arch = div.archetype;
        boolean hasAbleNonCarrierCombatDiv = false;
        boolean hasOtherDurableLineAnvilDiv = false;
        boolean hasIntactMultiShipLineAnvilDiv = false;
        if (myGroup != null && myGroup.divisions != null) {
            for (int i = 0, n = myGroup.divisions.size(); i < n; i++) {
                DivisionState other = myGroup.divisions.get(i);
                if (other == null || !other.isAbleCombatEffective()) continue;
                if (other.archetype != null
                        && !other.archetype.isCarrierArchetype()
                        && other.archetype != DivisionArchetype.SERVICE_GROUP) {
                    hasAbleNonCarrierCombatDiv = true;
                }
                if (other != div && other.isDurableLineAnvil()
                        && (other.archetype == null || !other.archetype.isMissileArchetype())) {
                    hasOtherDurableLineAnvilDiv = true;
                    int otherAble = other.ableMemberCount > 0 ? other.ableMemberCount : other.members.size();
                    if (otherAble >= 3 && (other.archetype == null || !other.archetype.isFastStrikeArchetype())) {
                        hasIntactMultiShipLineAnvilDiv = true;
                    }
                }
            }
        }
        int activeShips = Math.max(1, div.ableMemberCount > 0 ? div.ableMemberCount : div.coreMemberCount);
        float avgShipMaxAnvil = div.maxAnvilDurability / activeShips;
        boolean isMissileArch = arch != null && arch.isMissileArchetype();
        boolean isFastStrikeArch = arch != null && arch.isFastStrikeArchetype();
        boolean isCapitalBrickAnvil = !isMissileArch
                && ((div.isDurableLineAnvil() && avgShipMaxAnvil >= 68000f)
                        || (!isFastStrikeArch && arch != null && arch.isBattleshipArchetype() && bestShipMaxAnvil >= 68000f));
        if (isMissileArch) {
            mainScore *= (hasOtherDurableLineAnvilDiv ? 0.52f : 0.78f);
        } else if (isCapitalBrickAnvil) {
            if (activeShips >= 2 || !hasIntactMultiShipLineAnvilDiv) {
                mainScore = mainScore * 2.05f + 25f;
            } else {
                // Lone surviving capital hull yields Main Effort to an intact >=3-ship durable Cruiser line
                mainScore = mainScore * 1.65f + 8f;
            }
        } else if (!isFastStrikeArch && div.isDurableLineAnvil() && arch != null && arch.isBattleshipArchetype()) {
            mainScore = (activeShips >= 2 || !hasIntactMultiShipLineAnvilDiv)
                    ? (mainScore * 1.92f + 18f)
                    : (mainScore * 1.55f + 6f);
        } else if (isFastStrikeArch && !div.isDurableLineAnvil()) {
            // Fast Battlecruisers / Strike Cruisers without dreadnought durability should flank/standoff, not tank the line
            mainScore *= (hasOtherDurableLineAnvilDiv ? 0.72f : 1.05f);
        } else if (div.isDurableLineAnvil()) {
            mainScore *= 1.40f;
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
        // Spec 01 C2-INV-18: Honor doctrinal LineStation — both VAN (Spearhead) and CENTER (Battleline) are full
        // frontline Main Effort candidates, whereas REAR divisions step back when another durable anvil exists!
        PermanentDivisionManager.LineStation lst = (div.lineStation != null)
                ? div.lineStation
                : PermanentDivisionManager.LineStation.CENTER;
        if (lst == PermanentDivisionManager.LineStation.REAR && hasOtherDurableLineAnvilDiv) {
            mainScore *= 0.84f;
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
            PermanentDivisionManager.LineStation divLineSt = (div.lineStation != null)
                    ? div.lineStation
                    : PermanentDivisionManager.LineStation.CENTER;
            // Honor explicit player/doctrine RESERVE missions on any warship division (including Battlecruisers!),
            // while preferring REAR-stationed eligible mobile divisions via rearAffinityBonus without hijacking Tier-1 Cruisers!
            if (!explicitReserve) {
                if (divLineSt == PermanentDivisionManager.LineStation.VAN) {
                    continue;
                }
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
            float rearAffinityBonus = (divLineSt == PermanentDivisionManager.LineStation.REAR) ? 2.2f : 0f;
            float reserveScore = distFactor + (div.isFastFlanker ? 1.5f : 0.8f) + speedBonus + timeFreedomBonus + rearAffinityBonus - div.avgFluxLevel;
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

        // Spec 01 C2-INV-29: If consent was already locked and combatDivs changed size (e.g., a Reserve committed
        // or a reinforcement arrived mid-battle), NEVER reshuffle already-deployed wings across the fleet!
        // Preserve each existing wing's consented side (-1 Port / +1 Starboard) and inner-to-outer order, and append
        // newly entered divisions onto whichever wing side matches their live position relative to Main Effort!
        if (myGroup.grandFormationConsentLocked && myGroup.consentedDivisionCount > 0) {
            List<DivisionState> portWing = new ArrayList<>();
            List<DivisionState> stbdWing = new ArrayList<>();
            List<DivisionState> newcomers = new ArrayList<>();
            DivisionState anchorDiv = combatDivs.get(0);
            float refX = (anchorDiv != null && anchorDiv.centroid != null) ? anchorDiv.centroid.x : myGroup.fleetCentroid.x;
            float refY = (anchorDiv != null && anchorDiv.centroid != null) ? anchorDiv.centroid.y : myGroup.fleetCentroid.y;
            for (int i = 1; i < combatDivs.size(); i++) {
                DivisionState d = combatDivs.get(i);
                if (d.consentedWingSide < 0 && d.fleetFormationSlotIndex >= 1 && d.fleetFormationSlotIndex < 100) {
                    portWing.add(d);
                } else if (d.consentedWingSide > 0 && d.fleetFormationSlotIndex >= 1 && d.fleetFormationSlotIndex < 100) {
                    stbdWing.add(d);
                } else {
                    newcomers.add(d);
                }
            }
            portWing.sort((a, b) -> Integer.compare(a.fleetFormationSlotIndex, b.fleetFormationSlotIndex));
            stbdWing.sort((a, b) -> Integer.compare(a.fleetFormationSlotIndex, b.fleetFormationSlotIndex));
            for (DivisionState nc : newcomers) {
                float lat = (nc.centroid != null)
                        ? ((nc.centroid.x - refX) * perpX + (nc.centroid.y - refY) * perpY)
                        : 0f;
                boolean goStbd = (Math.abs(lat) > 120f) ? (lat > 0f) : (stbdWing.size() < portWing.size());
                if (goStbd) {
                    nc.consentedWingSide = 1;
                    stbdWing.add(nc);
                } else {
                    nc.consentedWingSide = -1;
                    portWing.add(nc);
                }
            }
            List<DivisionState> interleaved = new ArrayList<>(combatDivs.size() - 1);
            int maxSide = Math.max(portWing.size(), stbdWing.size());
            for (int k = 0; k < maxSide; k++) {
                if (k < portWing.size()) interleaved.add(portWing.get(k));
                if (k < stbdWing.size()) interleaved.add(stbdWing.get(k));
            }
            combatDivs.get(0).fleetFormationSlotIndex = 0;
            combatDivs.get(0).consentedWingSide = 0;
            for (int i = 0; i < interleaved.size(); i++) {
                DivisionState w = interleaved.get(i);
                w.fleetFormationSlotIndex = i + 1;
                combatDivs.set(i + 1, w);
            }
            myGroup.consentedDivisionCount = combatDivs.size();
            return;
        }

        List<DivisionState> wings = new ArrayList<>(combatDivs.subList(1, combatDivs.size()));
        final PermanentDivisionManager.FleetWideFormation form = myGroup.activeFleetWideFormation;
        final boolean hornsProjectForward = (form == PermanentDivisionManager.FleetWideFormation.CRESCENT_HORNS
                || form == PermanentDivisionManager.FleetWideFormation.REVERSE_WEDGE);
        wings.sort((a, b) -> {
            int tierA = computeGrandFormationRoleTier(a, hornsProjectForward, now);
            int tierB = computeGrandFormationRoleTier(b, hornsProjectForward, now);
            if (tierA != tierB) return Integer.compare(tierA, tierB);
            int lsA = lineStationDepthOrder(a.lineStation, hornsProjectForward);
            int lsB = lineStationDepthOrder(b.lineStation, hornsProjectForward);
            if (lsA != lsB) return Integer.compare(lsA, lsB);
            int fpCmp = Float.compare(b.getLiveTsfPower(), a.getLiveTsfPower());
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
                float latLast = (last.centroid != null && myGroup.fleetCentroid != null)
                        ? ((last.centroid.x - myGroup.fleetCentroid.x) * perpX
                                + (last.centroid.y - myGroup.fleetCentroid.y) * perpY)
                        : 0f;
                last.consentedWingSide = (latLast > 15f) ? 1 : -1;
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

    private static int lineStationDepthOrder(PermanentDivisionManager.LineStation ls, boolean hornsProjectForward) {
        PermanentDivisionManager.LineStation eff = (ls != null) ? ls : PermanentDivisionManager.LineStation.CENTER;
        if (hornsProjectForward) {
            // In Crescent / Reverse-Wedge, higher slot indices project forward onto the enveloping horns
            return (eff == PermanentDivisionManager.LineStation.REAR) ? 0
                    : (eff == PermanentDivisionManager.LineStation.CENTER ? 1 : 2);
        }
        // In Wedge / Double-Line / Echelon / Box / Diamond / Line-Abreast, lower slot indices sit closer to the spearhead/center
        return (eff == PermanentDivisionManager.LineStation.VAN) ? 0
                : (eff == PermanentDivisionManager.LineStation.CENTER ? 1 : 2);
    }

    private static int computeGrandFormationRoleTier(DivisionState d, boolean hornsProjectForward, float now) {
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
        if (myGroup.enemyUndeployedReserveTsf > 1.0f || myGroup.enemyReinforcementHazard >= 0.25f) {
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
                visibleEnemyFp += getVisibleTsfPowerForSide(engine, myGroup.side, eDiv);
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
        boolean alreadyChasing = (myGroup.currentPhase == BattlePhase.GENERAL_CHASE);
        // Spec 01 C2-INV-31: Never declare Endgame Mop-Up while a deployed enemy main body remains unspotted in Fog of War
        // (even when enemyUndeployedReserveTsf == 0 on a full Wave-1 deploy or when callers pass enemyGroup == null).
        if (myGroup.unspottedEnemyReserveDemandTsf > Math.max(15f, visibleEnemyFp * (alreadyChasing ? 0.60f : 0.45f))) {
            return false;
        }
        float maxEnemyShare = alreadyChasing ? 0.26f : 0.20f;
        float minEffRatio = alreadyChasing ? 3.4f : 4.0f;
        if (visibleEnemyFp > Math.max(30f, friendlyRefFp * maxEnemyShare)) {
            return false;
        }
        float effRatio = (myGroup.otcTheaterForceRatio > 0.1f)
                ? myGroup.otcTheaterForceRatio
                : ((myGroup.forceRatio > 0.1f) ? myGroup.forceRatio : (friendlyRefFp / visibleEnemyFp));
        float totalKnownEnemyFp = Math.max(
                visibleEnemyFp + Math.max(0f, myGroup.unspottedEnemyReserveDemandTsf),
                (enemyGroup != null) ? enemyGroup.totalFriendlyStrength : 0f);
        if (totalKnownEnemyFp > 0.1f) {
            effRatio = Math.min(effRatio, friendlyRefFp / totalKnownEnemyFp);
        }
        return effRatio >= minEffRatio;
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
                    && d.getLiveTsfPower() < lightScoutFpThreshold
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
                || (group.engagedDivisionCount >= 4 && group.engagedTsfMass >= Math.max(36f, group.totalFriendlyStrength * 0.20f))) {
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
                    float sFacing = s.getFacing();
                    sumHx += CombatPhysicsProfile.fastCosDeg(sFacing);
                    sumHy += CombatPhysicsProfile.fastSinDeg(sFacing);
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
                float w = Math.max(1f, BattlefieldFirepowerEvaluator.computeEffectiveShipCombatPower(s));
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
                float dw = Math.max(4f, d.getLiveTsfPower());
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
                    ? 0.96f
                    : (group.authority == PermanentDivisionManager.OtcAuthority.COMMAND_BY_NEGATION ? 1.08f : 1.0f);
            float otcCohesionScale = Math.max(0.94f, Math.min(1.14f, authorityScale * Math.max(0.92f, Math.min(1.12f, 1.92f - 0.92f * otcStrictness))));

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
                    if (s != null && !isPlayerManuallyPiloting(engine, s)) {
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
                    ? 0.96f
                    : (group.authority == PermanentDivisionManager.OtcAuthority.COMMAND_BY_NEGATION ? 1.08f : 1.0f);
            float otcCohesionScale = Math.max(0.94f, Math.min(1.14f, authorityScale * Math.max(0.92f, Math.min(1.12f, 1.92f - 0.92f * otcStrictness))));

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
                    if (s != null && !isPlayerManuallyPiloting(engine, s)) {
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
                        float w = Math.max(1f, BattlefieldFirepowerEvaluator.computeEffectiveShipCombatPower(s));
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
                float w = Math.max(1f, BattlefieldFirepowerEvaluator.computeEffectiveShipCombatPower(s));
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
                if (isPlayerManuallyPiloting(engine, s)) {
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
        float initFacingDeg = CombatPhysicsProfile.fastAtan2Deg(initHy, initHx);

        PermanentDivisionManager.DivisionFormation fm = div.activeFormation != null
                ? div.activeFormation
                : (div.doctrinalFormation != null ? div.doctrinalFormation : PermanentDivisionManager.DivisionFormation.LINE_ABREAST);

        float divStrictness = (div.commander != null) ? div.commander.stationKeepingStrictness : 1.0f;
        float combinedStrictness = 0.5f * (otcStrictness + divStrictness);
        float looseness = Math.max(0f, 1.05f - combinedStrictness) * 0.25f;
        float effectiveSpacing = Math.max(210f, div.stationSpacing * Math.max(0.78f, Math.min(1.30f, div.stationKeepingMult * (1.85f - 0.85f * divStrictness))));

        if (anyTravelDriveActive && !isPursuitBattle(engine, group)) {
            effectiveSpacing = DivisionFormationNavigator.coveredEntrySpacing(div, divWaveShips, fm, effectiveSpacing);
        }
        div.assignedSlotByShipId.clear();
        div.lastSlotAssignedFormation = fm;
        div.lastSlotAssignedCount = divWaveShips.size();

        for (int i = 0; i < divWaveShips.size(); i++) {
            ShipAPI s = divWaveShips.get(i);
            if (s == null) continue;
            if (s.getId() != null) {
                div.assignedSlotByShipId.put(s.getId(), i);
            }
            if (isPlayerManuallyPiloting(engine, s)) {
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
                float angDeg = 45f * k;
                float cx = Math.max(-maxAbsX, Math.min(maxAbsX, desiredX + CombatPhysicsProfile.fastCosDeg(angDeg) * step * ring));
                float cy = desiredY + CombatPhysicsProfile.fastSinDeg(angDeg) * step * ring;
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
                    if (s != null && !isPlayerManuallyPiloting(engine, s)) {
                        unplacedGroupShips.add(s);
                    }
                }
            }
        }

        int activeDeployDivs = 0;
        float avgOffsetX = 0f;
        float avgOffsetY = 0f;
        float offsetWeightSum = 0f;
        for (DivisionState d : battleGroup.divisions) {
            if (d == null || !d.isCombatEffective()) continue;
            activeDeployDivs++;
            float dw = Math.max(4f, d.getLiveTsfPower());
            avgOffsetX += d.fleetFormationOffset.x * dw;
            avgOffsetY += d.fleetFormationOffset.y * dw;
            offsetWeightSum += dw;
        }
        if (offsetWeightSum > 0f) {
            avgOffsetX /= offsetWeightSum;
            avgOffsetY /= offsetWeightSum;
        }
        float otcStrictness = (battleGroup.otc != null) ? battleGroup.otc.stationKeepingStrictness : 1.0f;
        float authorityScale = (battleGroup.authority == PermanentDivisionManager.OtcAuthority.POSITIVE_CONTROL)
                ? 0.96f
                : (battleGroup.authority == PermanentDivisionManager.OtcAuthority.COMMAND_BY_NEGATION ? 1.06f : 1.0f);
        float otcCohesionScale = Math.max(0.94f, Math.min(1.12f, authorityScale * Math.max(0.92f, Math.min(1.08f, 1.88f - 0.88f * otcStrictness))));

        for (DivisionState div : battleGroup.divisions) {
            if (div == null || !div.isCombatEffective() || div.initialDeploymentMarshalled) continue;
            float nearestEnemy = (enemyGroup != null) ? distanceToNearestEnemyDivision(engine, div, enemyGroup) : 99999f;
            if (nearestEnemy < 2000f) {
                div.initialDeploymentMarshalled = true;
                continue;
            }
            float relFleetX = (activeDeployDivs >= 2) ? (div.fleetFormationOffset.x - avgOffsetX) * otcCohesionScale : 0f;
            float relFleetY = (activeDeployDivs >= 2) ? (div.fleetFormationOffset.y - avgOffsetY) * otcCohesionScale : 0f;
            float lineStationBiasY = 0f;
            boolean isCarrierDeploy = div.archetype != null && div.archetype.isCarrierArchetype();
            if (isCarrierDeploy) {
                lineStationBiasY = -fwdDirY * 260f;
            } else if (div.lineStation == PermanentDivisionManager.LineStation.VAN) {
                lineStationBiasY = fwdDirY * 70f;
            } else if (div.lineStation == PermanentDivisionManager.LineStation.REAR
                    && (div.archetype == null || !div.archetype.isMissileArchetype())) {
                lineStationBiasY = -fwdDirY * 140f;
            }
            // Keep initial battle-group deployment compact laterally (<= +-1,050u) and keep surface combat divisions
            // (including missile cruisers!) aligned on the front line while carriers ALWAYS deploy behind the screen!
            float clampedOffsetX = Math.max(-1050f, Math.min(1050f, relFleetX));
            float rawForwardY = (relFleetY + lineStationBiasY) * fwdDirY;
            float clampedForwardY = isCarrierDeploy
                    ? Math.max(-320f, Math.min(-180f, rawForwardY))
                    : Math.max(-140f, Math.min(90f, rawForwardY));
            float targetCenterX = battleGroup.fleetCentroid.x + clampedOffsetX;
            float targetCenterY = battleGroup.fleetCentroid.y + clampedForwardY * fwdDirY;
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
            // C2-INV-51: match wave deployment. Under boost a turn to a side objective
            // would split the screen before the division can dress or cover its lead.
            List<ShipAPI> alive = div.getAliveMembers();
            boolean underBoost = DivisionFormationNavigator.isDivisionInEntryTravelDrive(alive);
            if (!isHeavyOrCarrier && !underBoost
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
            float initFacingDeg = CombatPhysicsProfile.fastAtan2Deg(initHy, initHx);

            if (now <= 1.6f) {
                PermanentDivisionManager.DivisionFormation fm = div.activeFormation != null
                        ? div.activeFormation
                        : (div.doctrinalFormation != null ? div.doctrinalFormation : PermanentDivisionManager.DivisionFormation.LINE_ABREAST);
                float spacing = Math.max(220f, div.stationSpacing);
                if (underBoost) spacing = DivisionFormationNavigator.coveredEntrySpacing(div, alive, fm, spacing);
                for (int i = 0; i < alive.size(); i++) {
                    ShipAPI s = alive.get(i);
                    if (s == null || isPlayerManuallyPiloting(engine, s)) continue;
                    Vector2f slot = DivisionFormationNavigator.computeFormationSlotPositionForAnchor(
                            fm, i, alive, s, targetCenterX, targetCenterY, initHx, initHy, spacing);
                    float minDeployX = Math.max(-maxAbsX, battleGroup.fleetCentroid.x - 1350f);
                    float maxDeployX = Math.min(maxAbsX, battleGroup.fleetCentroid.x + 1350f);
                    float sx = Math.max(minDeployX, Math.min(maxDeployX, slot.x));
                    float relSlotFwd = (slot.y - battleGroup.fleetCentroid.y) * fwdDirY;
                    float clampedSlotFwd = isCarrierDeploy
                            ? Math.max(-360f, Math.min(-160f, relSlotFwd))
                            : Math.max(-180f, Math.min(110f, relSlotFwd));
                    float sy = Math.max(-maxAbsY, Math.min(maxAbsY, battleGroup.fleetCentroid.y + clampedSlotFwd * fwdDirY));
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
            eDiv.committedFriendlyTsfAgainst = 0f;
            eDiv.isOverkilled = false;
            if (!eDiv.isCombatEffective() || !isDivisionVisibleToSide(engine, myGroup.side, eDiv)) {
                eDiv.combatThreatWeight = 1.0f;
                eDiv.overkillCapTsf = 999f;
                continue;
            }
            eDiv.combatThreatWeight = computeDivisionCombatThreatWeight(engine, myGroup.side, eDiv);
            if (isPursuitInterception || (!eDiv.isUnableDivision && eDiv.retreatingFraction < 0.50f)) {
                visibleAbleEnemyCount++;
                Vector2f visPos = getVisibleCentroidForSide(engine, myGroup.side, eDiv);
                float visFp = getVisibleTsfPowerForSide(engine, myGroup.side, eDiv);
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
                eDiv.overkillCapTsf = 999f;
                continue;
            }
            Vector2f visPos = getVisibleCentroidForSide(engine, myGroup.side, eDiv);
            float visFp = getVisibleTsfPowerForSide(engine, myGroup.side, eDiv);
            boolean isServiceGroup = eDiv.archetype == DivisionArchetype.SERVICE_GROUP;
            // Wounded enemy warships project lower live TSFC yet remain dangerous until destroyed — keep a kill-finish floor
            // based on surviving hulls so divisions stay on battered combat targets and finish them off instead of switching!
            float woundedFinishFloor = isServiceGroup ? 0f : eDiv.getAliveMembers().size() * 10f * eDiv.combatThreatWeight;
            float effectiveThreatFp = Math.max(5f, Math.max(visFp * eDiv.combatThreatWeight, woundedFinishFloor));
            float rScaleOverkill = CombatPhysicsProfile.getWeaponRangeScale(engine);
            float distToCog = myGroup.hasEnemyCenterOfGravity ? DivisionUiWidgets.distance(visPos, myGroup.enemyCenterOfGravity) : 0f;
            boolean isPeripheralFlankPack = (distToCog > 2000f * rScaleOverkill && effectiveThreatFp < 26f)
                    || eDiv.combatThreatWeight <= 0.58f
                    || isServiceGroup;
            if (visibleAbleEnemyCount <= 1) {
                eDiv.overkillCapTsf = 999f;
            } else if (isServiceGroup) {
                // Keep civilian/service freighter packs tightly capped so combat divisions never pile onto stray logistics ships
                eDiv.overkillCapTsf = Math.max(14f, effectiveThreatFp * 1.35f);
            } else if (isPeripheralFlankPack) {
                // 50% less overkill-averse: allow decisive local concentration to finish combat peripheral packs quickly
                eDiv.overkillCapTsf = Math.max(21f, effectiveThreatFp * 2.02f);
            } else {
                float mult = (eDiv == myGroup.primaryThreatEnemyDivision) ? 3.22f : 2.32f;
                eDiv.overkillCapTsf = Math.max(33f, effectiveThreatFp * mult);
            }
        }

        float rScaleCommit = CombatPhysicsProfile.getWeaponRangeScale(engine);
        boolean contactUnderwayForCommit = myGroup.engagedDivisionCount >= 1
                && myGroup.smoothedEngagementLevel >= 0.22f;
        for (DivisionState myDiv : myGroup.divisions) {
            if (myDiv == null || !myDiv.isAbleCombatEffective()) continue;
            DivisionState assigned = (myDiv.otcOrder != null && myDiv.otcOrder.targetEnemy != null
                    && myDiv.otcOrder.targetEnemy.isCombatEffective())
                    ? myDiv.otcOrder.targetEnemy
                    : myDiv.targetEnemyDivision;
            if (assigned != null && assigned.isCombatEffective()) {
                float commitMult = 1.0f;
                boolean isCarrierMyDiv = myDiv.archetype != null && myDiv.archetype.isCarrierArchetype();
                if (contactUnderwayForCommit
                        && !isCarrierMyDiv
                        && myDiv.effectiveEngagementLevel < 0.10f
                        && myDiv.firepowerInRangeUptime < 0.06f) {
                    Vector2f aPos = getVisibleCentroidForSide(engine, myGroup.side, assigned);
                    float dToTarget = DivisionUiWidgets.distance(myDiv.centroid, aPos);
                    float fullCommitDist = Math.max(2600f * rScaleCommit, myDiv.standoffRange * 1.85f);
                    float minCommitDist = Math.max(fullCommitDist + 1800f * rScaleCommit, 4800f * rScaleCommit);
                    if (dToTarget > fullCommitDist) {
                        float t = Math.min(1f, (dToTarget - fullCommitDist) / Math.max(1f, minCommitDist - fullCommitDist));
                        commitMult = (1.0f - 0.55f * t) * (0.75f + 0.25f * Math.max(0f, Math.min(1f, myDiv.coreTsfRatio)));
                    }
                }
                assigned.committedFriendlyTsfAgainst += myDiv.getLiveTsfPower() * commitMult;
            }
        }

        if (visibleAbleEnemyCount >= 2) {
            boolean anyUnderAllocatedAbleEnemy = false;
            for (DivisionState eDiv : enemyDivs) {
                if (eDiv == null || !eDiv.isAbleCombatEffective() || !isDivisionVisibleToSide(engine, myGroup.side, eDiv)) {
                    continue;
                }
                if (eDiv.committedFriendlyTsfAgainst < eDiv.overkillCapTsf * 0.92f) {
                    anyUnderAllocatedAbleEnemy = true;
                    break;
                }
            }
            if (anyUnderAllocatedAbleEnemy) {
                for (DivisionState eDiv : enemyDivs) {
                    if (eDiv == null || !eDiv.isCombatEffective()) continue;
                    eDiv.isOverkilled = eDiv.committedFriendlyTsfAgainst >= eDiv.overkillCapTsf;
                }
            }
        }
    }

    public static boolean areAllVisibleEnemiesStationBastions(
            CombatEngineAPI engine,
            int observerSide,
            BattleGroupState enemyGroup) {
        if (enemyGroup == null) return false;
        List<DivisionState> allE = getEffectiveEnemyDivisions(engine, enemyGroup);
        int visibleCount = 0;
        for (int i = 0, n = allE.size(); i < n; i++) {
            DivisionState eDiv = allE.get(i);
            if (eDiv == null || !eDiv.isCombatEffective()) continue;
            if (!isDivisionVisibleToSide(engine, observerSide, eDiv)) continue;
            visibleCount++;
            if (!BattlefieldFirepowerEvaluator.isStationBastionDivision(eDiv)) {
                return false;
            }
        }
        return visibleCount > 0;
    }

    private static boolean hasUnspottedCombatEnemyDivision(
            CombatEngineAPI engine,
            int observerSide,
            BattleGroupState enemyGroup) {
        if (enemyGroup == null) return false;
        List<DivisionState> effEnemies = getEffectiveEnemyDivisions(engine, enemyGroup);
        for (int i = 0, n = effEnemies.size(); i < n; i++) {
            DivisionState ed = effEnemies.get(i);
            if (ed == null || !ed.isAbleCombatEffective()) continue;
            if (ed.archetype == DivisionArchetype.SERVICE_GROUP) continue;
            if (!isDivisionVisibleToSide(engine, observerSide, ed)) {
                return true;
            }
        }
        return false;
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
            float fp = Math.max(1f, BattlefieldFirepowerEvaluator.computeEffectiveShipCombatPower(s));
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
                if (getVisibleTsfPowerForSide(engine, myGroup.side, eDiv) >= 20f) {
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
            Vector2f visCentroid = getVisibleCentroidOrNullForSide(engine, myGroup.side, eDiv);
            if (visCentroid == null) continue;

            // Compute FoW-honest visible-only telemetry across spotted ships of eDiv (C2-INV-33):
            // never read omniscient eDiv.avgFluxLevel / avgHullLevel / stationKeepingRatio / isWeakPoint /
            // isStrongpoint / engagementLevel computed from unspotted enemy members or private enemy TSFC state.
            float visFluxSum = 0f;
            float visHullSum = 0f;
            float visSpeedSum = 0f;
            float visWeightSum = 0f;
            float visDistSqSum = 0f;
            int visShipCount = 0;
            int visUnableCount = 0;
            int visEngagedCount = 0;
            for (int mi = 0, mn = eDiv.members.size(); mi < mn; mi++) {
                ShipAPI es = eDiv.members.get(mi);
                if (es == null || !es.isAlive() || es.isHulk() || es.isExpired()) continue;
                if (!isShipVisibleToSide(engine, myGroup.side, es)) continue;
                visShipCount++;
                if (DivisionState.isShipUnable(es)) visUnableCount++;
                float sw = Math.max(1f, BattlefieldFirepowerEvaluator.computeIntrinsicShipTsfMass(es));
                float flx = Math.max(0f, Math.min(1f, es.getFluxLevel()));
                float hll = Math.max(0f, Math.min(1f, es.getHullLevel()));
                float spd = ShipCaptainAI.resolveUngovernedMaxSpeed(es);
                visFluxSum += flx * sw;
                visHullSum += hll * sw;
                visSpeedSum += spd * sw;
                visWeightSum += sw;
                if (es.getLocation() != null) {
                    float ddx = es.getLocation().x - visCentroid.x;
                    float ddy = es.getLocation().y - visCentroid.y;
                    visDistSqSum += ddx * ddx + ddy * ddy;
                }
                boolean ventingOrOverloaded = es.getFluxTracker() != null
                        && (es.getFluxTracker().isOverloaded() || es.getFluxTracker().isVenting());
                if (flx >= 0.22f || hll < 0.95f || ventingOrOverloaded) {
                    visEngagedCount++;
                }
            }
            if (visShipCount <= 0 || visWeightSum <= 0f) continue;
            float visAvgFlux = visFluxSum / visWeightSum;
            float visAvgHull = visHullSum / visWeightSum;
            float visAvgMaxSpeed = visSpeedSum / visWeightSum;
            float visUnableFrac = (float) visUnableCount / (float) visShipCount;
            float visEngagedShipFrac = (float) visEngagedCount / (float) visShipCount;
            float visSpreadRadius = (float) Math.sqrt(visDistSqSum / visShipCount);
            float visNominalStationRadius = Math.max(300f, 240f * Math.max(1.0f, (float) Math.sqrt(visShipCount) * 0.80f));
            float visStationKeepingRatio = (visShipCount >= 2) ? (visSpreadRadius / visNominalStationRadius) : 0f;

            float rawVisFp = getVisibleTsfPowerForSide(engine, myGroup.side, eDiv);
            float threatWeight = isPursuitInterception ? Math.max(0.65f, eDiv.combatThreatWeight) : Math.max(0.28f, eDiv.combatThreatWeight);
            float visFp = (isStationBastion ? Math.min(rawVisFp, 75f) : rawVisFp) * threatWeight;
            float dist = (anchorDiv != null)
                    ? DivisionUiWidgets.distance(anchorDiv.centroid, visCentroid)
                    : DivisionUiWidgets.distance(myGroup.fleetCentroid, visCentroid);
            float auxPenalty = (!isPursuitInterception && (eDiv.archetype == DivisionArchetype.SERVICE_GROUP || threatWeight <= 0.52f)) ? -520f : 0f;
            // Item F: Heavily deprioritize retreating ("unable") enemy divisions in normal battles while able enemies remain;
            // in INTERCEPTION (pursuit battles), escaping enemies are the primary targets!
            float unablePenalty = (!isPursuitInterception && anyAbleVisibleEnemy && visUnableFrac >= 0.5f) ? -1400f : 0f;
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
            float visFreeTimeRadius = Math.max(450f, Math.min(1800f, visAvgMaxSpeed * 6.0f));
            float edgePinchBonus = BattlefieldFirepowerEvaluator.computeEdgeProximityPinch(engine, visCentroid, visFreeTimeRadius)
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
            // If non-Main-Effort friendly surface divisions already commit >= eDiv.overkillCapTsf against this division
            // while another visible able enemy division is NOT overkilled, Main Effort must NOT pile on!
            // Exclude:
            //  - Carrier divisions (air support on the primary threat must never push surface Main Effort off target).
            //  - Friendly divisions executing an OTC combined-arms support order (FLANK "Doubling", Kill-Box MARSHAL/
            //    EXECUTE_STRIKE, or FEIGN_RETREAT_TRAP) onto the incumbent primary threat — otherwise OTC ordering two
            //    frigate divisions to "Double" Main Effort's target immediately trips overkillCapTsf on the next tick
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
                    nonMainCommittedFp += myDiv.getLiveTsfPower();
                }
            }
            boolean otherUnderCapExists = false;
            if (ableVisibleEnemyCount >= 2 && nonMainCommittedFp >= eDiv.overkillCapTsf) {
                for (DivisionState otherE : enemyDivs) {
                    if (otherE == null || otherE == eDiv || !otherE.isAbleCombatEffective()) continue;
                    if (!isDivisionVisibleToSide(engine, myGroup.side, otherE)) continue;
                    if (!otherE.isOverkilled) {
                        otherUnderCapExists = true;
                        break;
                    }
                }
            }
            float overkillPrimaryPenalty = (otherUnderCapExists && nonMainCommittedFp >= eDiv.overkillCapTsf)
                    ? -800f
                    : 0f;

            // Item D (Independent Ship Disposition Alignment):
            // When our fleet has a substantial independent ship component (organizationRatio < 0.75),
            // strongly favor the enemy division/cluster that our friendly independent ships are already engaging or
            // closing upon so our organized divisions concentrate fire with our independents instead of fighting a separate war!
            float indepAlignmentBonus = 0f;
            if (myGroup.friendlyIndependentTsf >= 12f && myGroup.organizationRatio < 0.78f) {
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
                if (visShipCount <= 1 && rawVisFp <= 14f) {
                    unassignedStragglerPenalty = -580f;
                } else if (rawVisFp < 48f) {
                    float distFade = Math.max(0.32f, Math.min(1.0f, (minDivDist - 620f * rScale) / (680f * rScale)));
                    unassignedStragglerPenalty = -380f * distFade;
                }
            }
            float frontlineDistCap = 1450f * rScale;
            float visProximityEngaged = (minDivDist <= frontlineDistCap)
                    ? Math.max(0f, Math.min(1f, 1.0f - (minDivDist / Math.max(1f, frontlineDistCap)) * 0.65f))
                    : 0f;
            float visEngagementLevel = Math.max(visEngagedShipFrac, visProximityEngaged);
            float frontlineContactBonus = (minDivDist <= frontlineDistCap ? ((frontlineDistCap - minDivDist) / rScale) * 0.32f : 0f)
                    + ((minDivDist <= frontlineDistCap && rawVisFp >= 18f && visEngagementLevel >= 0.25f) ? 180f * threatWeight : 0f);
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
            boolean isTransientUnassigned = isUnassignedContact && anyOrganizedCombatEnemy;
            float steadyPrimaryStickiness = isTransientUnassigned ? 195f : (eIsHeavyLine ? 480f : 380f);
            float incumbentBonus = (isCurrentPrimary
                    && overkillPrimaryPenalty == 0f
                    && (unablePenalty == 0f || (inGeneralChasePhase && !anyAbleVisibleEnemy))
                    && feignPenalty == 0f)
                    ? (inGeneralChasePhase ? (isTransientUnassigned ? 340f : 520f) : steadyPrimaryStickiness)
                    : 0f;

            float lightSpeedThreshold = CombatPhysicsProfile.scaleVanillaSpeedThreshold(engine, 130f);
            boolean isLightSkirmisherArch = eDiv.archetype != null && eDiv.archetype.isLightSkirmisherArchetype();
            boolean isLightUnfluxedScreen = anyAbleVisibleSubstantialEnemy
                    && !isPursuitInterception
                    && rawVisFp <= (isLightSkirmisherArch ? 32f : 20f)
                    && visAvgFlux < 0.68f
                    && (isLightSkirmisherArch || visAvgMaxSpeed >= lightSpeedThreshold);
            float lightScreenPrimaryPenalty = isLightUnfluxedScreen ? -540f : 0f;

            // FoW-honest visible enemy peer support & isolation (shared by TORPEDO_STRIKES and Human seam scoring)
            float nearestEnemyPeerDist = Float.MAX_VALUE;
            float visEnemyPeerSupport = 0f;
            if (ableVisibleEnemyCount >= 2) {
                float supportDist = 1550f * rScale;
                for (DivisionState peerE : enemyDivs) {
                    if (peerE == null || peerE == eDiv || !peerE.isAbleCombatEffective()) continue;
                    if (!isDivisionVisibleToSide(engine, myGroup.side, peerE)) continue;
                    Vector2f peerVisPos = getVisibleCentroidOrNullForSide(engine, myGroup.side, peerE);
                    if (peerVisPos == null) continue;
                    float pd = DivisionUiWidgets.distance(visCentroid, peerVisPos);
                    if (pd < nearestEnemyPeerDist) nearestEnemyPeerDist = pd;
                    if (pd <= supportDist) {
                        visEnemyPeerSupport += getVisibleTsfPowerForSide(engine, myGroup.side, peerE);
                    }
                }
            }
            boolean visIsStrongpoint = isStationBastion
                    ? (visAvgFlux < 0.78f)
                    : ((visEnemyPeerSupport >= Math.max(24f, rawVisFp * 0.58f)) && visAvgFlux < 0.62f);
            boolean visIsWeakPoint = !isStationBastion
                    && (visEnemyPeerSupport < 12f)
                    && (visAvgFlux >= 0.38f || visAvgHull <= 0.72f || visStationKeepingRatio > 1.45f || minDivDist <= frontlineDistCap);

            float decisiveArmBonus = 0f;
            if (myGroup.decisiveArm == PermanentDivisionManager.DecisiveArm.TORPEDO_STRIKES) {
                boolean isolatedDetachment = (ableVisibleEnemyCount >= 2 && nearestEnemyPeerDist >= 1350f * rScale)
                        || (myGroup.hasEnemyCenterOfGravity
                        && ableVisibleEnemyCount >= 3
                        && DivisionUiWidgets.distance(visCentroid, myGroup.enemyCenterOfGravity) >= 1350f * rScale);
                float torpPreyScale = (!isLightUnfluxedScreen || visAvgFlux >= 0.45f) ? 1.0f : 0.25f;
                if (isolatedDetachment || visStationKeepingRatio > 1.35f || visIsWeakPoint) {
                    decisiveArmBonus += 340f * threatWeight * torpPreyScale;
                } else if (ableVisibleEnemyCount >= 2 && visAvgFlux < 0.25f) {
                    decisiveArmBonus -= 140f;
                }
                decisiveArmBonus += visAvgFlux * 440f;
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
            if (BattlefieldFirepowerEvaluator.isDivisionUnderConvergence(myGroup, null)) {
                // Convergence OTC decision-making (AI / Threat / Abyssal or Alpha Core flagship):
                // Synthesizes Capital/Cruiser mass value with Time, Space, and Firepower vulnerability
                float collapseBonus = (visFp >= 20f)
                        ? (visAvgFlux * 360f + (1.0f - visAvgHull) * 320f)
                        : 0f;
                score = visFp * 9.5f + rawAvgConv * 0.55f + collapseBonus + sharedModifiers;
            } else {
                // Human OTC decision-making: weights Firepower value, Space Strongpoint/Weak Point seams, Time pinning, and Map-Edge pinching.
                // Multi-division target synthesis scales smoothly with organizationRatio while scaling seam bonuses by target mass
                // so unfluxed 10-14 FP frigate screens never usurp enemy Cruiser/Battleship lines as Primary Threat.
                float avgConv = rawAvgConv * computeOrganizationC2Scale(myGroup);
                boolean isIndepCluster = eDiv.divisionNumber >= 90;
                float seamMassScale = Math.max(0.20f, Math.min(1.0f, rawVisFp / 26f));
                float isolationBonus = (!isIndepCluster && visStationKeepingRatio > 1.45f)
                        ? 180f * threatWeight * seamMassScale
                        : 0f;
                float spaceSeamBonus = (visIsWeakPoint ? 110f : (visIsStrongpoint ? -45f : 0f)) * seamMassScale;
                float dirAnchorBonus = (anchorDiv != null)
                        ? BattlefieldFirepowerEvaluator.computeHumanDirectionalSeamBonus(
                                anchorDiv, eDiv, visCentroid, minDivDist, rawVisFp, 80f, 85f, 50f, 25f) * 0.50f
                        : 0f;
                float pinnedBonus = visEngagementLevel * 180f * threatWeight;
                float collapseBonus = (visFp >= 18f)
                        ? (visAvgFlux * 360f + (1.0f - visAvgHull) * 320f)
                        : 0f;
                score = visFp * 9.5f + avgConv * 0.45f + isolationBonus + spaceSeamBonus + dirAnchorBonus + pinnedBonus + collapseBonus + sharedModifiers;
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
            if (myGroup.side == 0 && rm.isAlly() != myGroup.isAlliedAi) continue;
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
            float w = Math.max(4f, d.getLiveTsfPower());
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
            if (getVisibleTsfPowerForSide(engine, myGroup.side, scrE) < 16f) continue;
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
            float s = d.getLiveTsfPower();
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
