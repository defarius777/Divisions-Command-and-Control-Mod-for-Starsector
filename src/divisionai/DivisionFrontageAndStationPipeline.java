package divisionai;

import com.fs.starfarer.api.combat.CombatAssignmentType;
import com.fs.starfarer.api.combat.CombatEngineAPI;
import com.fs.starfarer.api.combat.ShipAPI;
import divisionai.DivisionModel.BattlePhase;
import divisionai.DivisionModel.BattleGroupState;
import divisionai.DivisionModel.OtcOrderType;
import divisionai.DivisionModel.DivisionArchetype;
import divisionai.DivisionModel.DivisionIntentType;
import divisionai.DivisionModel.DivisionState;
import divisionai.PermanentDivisionManager.DivisionFormation;
import divisionai.PermanentDivisionManager.DivisionSetpieceAttack;
import divisionai.PermanentDivisionManager.FleetWideFormation;
import divisionai.PermanentDivisionManager.OtcAuthority;
import divisionai.PermanentDivisionManager.DivisionMissionType;
import divisionai.PermanentDivisionManager.LineStation;
import org.lwjgl.util.vector.Vector2f;
import java.util.List;
import divisionai.DivisionModel.IntentSource;

/**
 * Division Station Projection, C2-INV-35 Division-Leader Frontage Negotiation,
 * Inter-Division Station Deconfliction, and Multi-Division Setpiece Attack Pipeline
 * extracted from {@link DivisionCommanderAI}.
 */
final class DivisionFrontageAndStationPipeline {

    private static final float DEG_TO_RAD = 0.017453292f;
    private static final float RAD_TO_DEG = 57.29578f;
    private static final Vector2f FRONTAGE_CAND_SCRATCH = new Vector2f();
    private static final Vector2f DECONFLICT_CAND_A_SCRATCH = new Vector2f();
    private static final Vector2f DECONFLICT_CAND_B_SCRATCH = new Vector2f();
    private static final int FRONTAGE_MAX_INTERVALS = 48;
    private static final float[] FRONTAGE_IV_CENTER = new float[FRONTAGE_MAX_INTERVALS];
    private static final float[] FRONTAGE_IV_HALF = new float[FRONTAGE_MAX_INTERVALS];

    private DivisionFrontageAndStationPipeline() {}

    /**
     * Spec 01 C2-INV-35 telemetry: every 2 s, the arc length to radial depth ratio (L:D) of this group's engaged combat
     * hulls around the visible enemy centroid (10th-90th percentile bearings and radii), averaged into the BATTLE SUMMARY
     * {@code frontage=[...]} field. A stacked 1:3 depth-to-length clump reads about 3; a wide envelopment reads higher.
     */
    static void sampleFleetFrontageGeometry(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup,
            float now) {
        if (engine == null || myGroup == null || enemyGroup == null || now - myGroup.frontageLastSampleTime < 2.0f) return;
        myGroup.frontageLastSampleTime = now;
        float ecx = 0f;
        float ecy = 0f;
        float ew = 0f;
        for (int i = 0, n = enemyGroup.divisions.size(); i < n; i++) {
            DivisionState e = enemyGroup.divisions.get(i);
            if (e == null || !e.isCombatEffective() || !OtcAI.isDivisionVisibleToSide(engine, myGroup.side, e)) continue;
            Vector2f c = OtcAI.getVisibleCentroidForSide(engine, myGroup.side, e);
            if (c == null) continue;
            float w = Math.max(1f, e.getAliveMembers().size());
            ecx += c.x * w;
            ecy += c.y * w;
            ew += w;
        }
        if (ew <= 0f) return;
        ecx /= ew;
        ecy /= ew;
        float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        float psi = (myGroup.fleetCentroid != null)
                ? CombatPhysicsProfile.fastAtan2Deg(myGroup.fleetCentroid.y - ecy, myGroup.fleetCentroid.x - ecx)
                : -90f;
        float[] bearings = new float[96];
        float[] radii = new float[96];
        int count = 0;
        int divCount = 0;
        for (int i = 0, n = myGroup.divisions.size(); i < n; i++) {
            DivisionState d = myGroup.divisions.get(i);
            if (d == null || !d.isAbleCombatEffective() || d.archetype == null
                    || d.archetype.isCarrierArchetype() || d.archetype == DivisionArchetype.SERVICE_GROUP
                    || d.currentIntent == null || d.currentIntent.isWithdrawalOrBreakout()
                    || d.currentIntent == DivisionIntentType.HOLD_IN_RESERVE
                    || d.targetEnemyDivision == null) {
                continue;
            }
            boolean counted = false;
            List<ShipAPI> alive = d.getAliveMembers();
            for (int k = 0, m = alive.size(); k < m && count < bearings.length; k++) {
                ShipAPI s = alive.get(k);
                if (s == null || s.getLocation() == null) continue;
                float dx = s.getLocation().x - ecx;
                float dy = s.getLocation().y - ecy;
                float r = (float) Math.sqrt(dx * dx + dy * dy);
                if (r < 150f || r > 3000f * rScale) continue;
                bearings[count] = normalizeSignedDeg(CombatPhysicsProfile.fastAtan2Deg(dy, dx) - psi);
                radii[count] = r;
                count++;
                counted = true;
            }
            if (counted) divCount++;
        }
        if (divCount < 3 || count < 6) return;
        float[] b = java.util.Arrays.copyOf(bearings, count);
        float[] r = java.util.Arrays.copyOf(radii, count);
        java.util.Arrays.sort(b);
        java.util.Arrays.sort(r);
        int lo = (int) (count * 0.10f);
        int hi = Math.max(lo, Math.min(count - 1, (int) (count * 0.90f)));
        float arcRad = Math.max(0f, b[hi] - b[lo]) * DEG_TO_RAD;
        float depth = Math.max(150f, r[hi] - r[lo]);
        float length = arcRad * r[count / 2];
        myGroup.frontageLdSum += length / depth;
        myGroup.frontageLdSamples++;
    }

    static String assignCarrierStandoffOrReserveStation(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            DivisionState carrierTargetDiv) {
        div.targetEnemyDivision = carrierTargetDiv;
        OtcAI.computeMainBodyCarrierStation(engine, div, myGroup, carrierTargetDiv, div.stationPoint);
        if (carrierTargetDiv != null) {
            return carrierTargetDiv.displayName;
        }
        return "the main body";
    }

    static void computePursuitBlindAdvanceStation(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            Vector2f outStation) {
        if (div == null || outStation == null) return;
        float fwdY = OtcAI.getBattleGroupForwardDirY(myGroup);
        if (DivisionCommanderAI.isDivisionInEntryTravelDrive(div)) {
            if (div.pursuitSpawnZone < 0) {
                outStation.set(div.centroid.x + 1800f, div.centroid.y);
            } else if (div.pursuitSpawnZone > 0) {
                outStation.set(div.centroid.x - 1800f, div.centroid.y);
            } else {
                outStation.set(div.centroid.x, div.centroid.y + fwdY * 1800f);
            }
            return;
        }
        float mapW = (engine != null) ? Math.max(8000f, engine.getMapWidth()) : 18000f;
        float mapH = (engine != null) ? Math.max(8000f, engine.getMapHeight()) : 18000f;
        float maxAdvanceY = (fwdY > 0f) ? (mapH * 0.5f - 950f) : (-mapH * 0.5f + 950f);
        float targetY = (fwdY > 0f)
                ? Math.min(maxAdvanceY, div.centroid.y + 1800f)
                : Math.max(maxAdvanceY, div.centroid.y - 1800f);
        if (div.pursuitSpawnZone < 0) {
            float targetX = Math.min(-450f, div.centroid.x + 1350f);
            outStation.set(targetX, targetY);
        } else if (div.pursuitSpawnZone > 0) {
            float targetX = Math.max(450f, div.centroid.x - 1350f);
            outStation.set(targetX, targetY);
        } else {
            float maxLaneX = mapW * 0.35f;
            outStation.set(Math.max(-maxLaneX, Math.min(maxLaneX, div.centroid.x)), targetY);
        }
        DivisionFormationNavigator.clampToMapBounds(engine, outStation, 550f);
    }

    /** Recomputes the current intent's maneuver station and out-of-contact wide-arc route waypoint every tick. */
    public static void refreshStationPoint(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup,
            float now) {
        DivisionState enemy = div.targetEnemyDivision;
        DivisionState friend = div.targetFriendlyDivision;
        boolean enemyTrackable = enemy != null && enemy.isCombatEffective()
                && OtcAI.isDivisionVisibleToSide(engine, div.side, enemy);
        boolean fullAssault = OtcAI.isFullAssaultActive(engine, myGroup);
        if (fullAssault && !div.archetype.isCarrierArchetype()
                && !div.isUnderAnyPlayerCommandOrder()
                && div.avgFluxLevel < 0.86f
                && div.currentIntent != DivisionIntentType.PRESS_HOME
                && div.currentIntent != DivisionIntentType.GIVE_GENERAL_CHASE) {
            div.currentIntent = (enemyTrackable) ? DivisionIntentType.PRESS_HOME : DivisionIntentType.CLOSE_AND_ENGAGE;
            div.lastIntentSource = IntentSource.FULL_ASSAULT;
        }

        // Spec 01 C2-INV-34: Preserve active Stage-1 (IP dress) and Stage-2 (formation pass) Setpiece Division
        // Attack stations produced by updateAndApplySetpieceDivisionAttack instead of overwriting div.stationPoint
        // immediately afterward, while still allowing withdrawals, gauntlet, Full Assault, and direct player orders.
        boolean activeSetpieceStation = div.setpieceStage > 0
                && div.activeSetpieceAttack != null
                && div.activeSetpieceAttack != DivisionSetpieceAttack.NONE
                && enemyTrackable
                && !fullAssault
                && !div.isUnderAnyPlayerCommandOrder()
                && div.currentIntent != null
                && !div.currentIntent.isWithdrawalOrBreakout()
                && div.currentIntent != DivisionIntentType.TAKE_AND_HOLD
                && div.currentIntent != DivisionIntentType.HOLD_IN_RESERVE
                && div.currentIntent != DivisionIntentType.CLOSE_UP
                && div.currentIntent != DivisionIntentType.TRADE_SPACE_FOR_TIME
                && div.currentIntent != DivisionIntentType.FEIGNED_RETREAT;
        if (activeSetpieceStation) {
            Vector2f setpiecePt = (div.setpieceStage == 1) ? div.setpieceIpPoint : div.setpiecePassTarget;
            if (setpiecePt != null
                    && !Float.isNaN(setpiecePt.x) && !Float.isNaN(setpiecePt.y)
                    && !Float.isInfinite(setpiecePt.x) && !Float.isInfinite(setpiecePt.y)) {
                div.stationPoint.set(setpiecePt);
                div.activeNegationVetoTag = null;
                div.fireSectorDeconflictDeg = 0f;
            } else {
                activeSetpieceStation = false;
            }
        }

        if (!activeSetpieceStation) {
            computeIntentBaseStationPoint(engine, div, myGroup, enemyGroup, enemy, friend, enemyTrackable, fullAssault, now);

            if (!fullAssault) {
                if (myGroup != null && OtcAI.isOrchestratedAdvanceActive(engine, myGroup, enemyGroup)) {
                    DivisionState main = myGroup.mainEffortDivision;
                    if (div == main && !enemyTrackable
                            && div.currentIntent != DivisionIntentType.TAKE_AND_HOLD
                            && !div.isUnderAnyPlayerCommandOrder()) {
                        computeEchelonBlindAdvanceStation(engine, div, myGroup, div.stationPoint);
                    }
                }
                applyFleetLateralStationKeeping(engine, div, myGroup, now);
            }

            applyMutualCoverInterposition(engine, div, myGroup, enemy, enemyTrackable);
            applyReloadingMagazineStandoffOffset(engine, div, enemy, enemyTrackable);

            if (!fullAssault) {
                applyOpeningBattlelineDepthPacing(engine, div, myGroup, enemy, enemyTrackable, now);
            }
            // A live delay station sets the withdrawal depth. Keep lateral clearance,
            // but never close back into the gun envelope to satisfy frontage goals.
            boolean delaying = !fullAssault && div.currentIntent == DivisionIntentType.TRADE_SPACE_FOR_TIME
                    && div.otcOrder.type == OtcOrderType.TACTICAL_RETREAT && div.otcOrder.hasStation
                    && div.otcOrder.isActive(now) && !div.isUnderAnyPlayerCommandOrder();
            if (!delaying) enforceWholeDivisionZoneCommitment(engine, div, myGroup, enemy, enemyTrackable, fullAssault, now);
            applyOtcAuthoritySpatialPrimitives(engine, div, myGroup, enemyGroup, enemy, enemyTrackable, fullAssault, now);
            negotiatePeerFiringLanesAndUnmaskLof(engine, div, myGroup, enemy, enemyTrackable, fullAssault, now);
            applyInterDivisionStationDeconfliction(engine, div, myGroup, enemy, enemyTrackable, fullAssault, now);
            if (delaying) {
                Vector2f ordered = div.otcOrder.station;
                // Both delay orders record the original offset. The remaining distance
                // vanishes at the station and reverses after overshoot.
                float dx = div.spaceOffsetVector.x, dy = div.spaceOffsetVector.y;
                float lenSq = dx * dx + dy * dy;
                float lost = (ordered.x - div.stationPoint.x) * dx + (ordered.y - div.stationPoint.y) * dy;
                if (lenSq > 1f && lost > 0f) div.stationPoint.translate(dx * lost / lenSq, dy * lost / lenSq);
            }
        }

        if (DivisionCommanderAI.isCarrierStandoffPosture(div, now)
                && myGroup != null
                && myGroup.mainEffortDivision != null
                && myGroup.mainEffortDivision != div
                && myGroup.mainEffortDivision.isCombatEffective()
                && div.centroid != null
                && myGroup.mainEffortDivision.centroid != null) {
            float fwdDirY = OtcAI.getBattleGroupForwardDirY(myGroup);
            float mainY = myGroup.mainEffortDivision.centroid.y;
            float maxCvY = mainY - fwdDirY * 450f;
            boolean outOfDanger = (now < 10f || computeDivisionForwardSpeed(div, 0f, fwdDirY) > 105f)
                    && myGroup.currentPhase != BattlePhase.FIGHTING_RETIREMENT
                    && myGroup.missionContext != DivisionModel.MissionContextType.REARGUARD_ACTION
                    && div.localEnemyStrength < 6f
                    && div.incomingInRangeFirepower <= 0f;
            if (fwdDirY >= 0f) {
                float capY = outOfDanger ? Math.max(maxCvY, div.centroid.y) : maxCvY;
                div.stationPoint.y = Math.min(div.stationPoint.y, capY);
            } else {
                float capY = outOfDanger ? Math.min(maxCvY, div.centroid.y) : maxCvY;
                div.stationPoint.y = Math.max(div.stationPoint.y, capY);
            }
        }

        div.openingPaceShip = div.openingPaceContact = null;
        if (!fullAssault && !activeSetpieceStation && enemyTrackable) {
            OpeningDiscipline.project(engine, div, myGroup, now);
        }
        DivisionPlayerOrderBridge.applyPlayerAvoidKeepOutOffset(engine, div, myGroup);
        DivisionFormationNavigator.updateDivisionOutOfContactRoute(engine, div, myGroup, enemyGroup);
    }

    private static void computeIntentBaseStationPoint(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup,
            DivisionState enemy,
            DivisionState friend,
            boolean enemyTrackable,
            boolean fullAssault,
            float now) {
        switch (div.currentIntent) {
            case TAKE_AND_HOLD:
                if (div.targetObjective != null && div.targetObjective.getLocation() != null) {
                    float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
                    if (div.underDirectObjectiveOrder
                            && !div.isAssaultObjectiveOrder()
                            && DivisionPlayerOrderBridge.isObjectiveHeldBySuperiorEnemy(engine, div, div.targetObjective, myGroup, enemyGroup)) {
                        div.designatedCapperShipId = "";
                        DivisionState padEnemy = DivisionCommanderAI.findEnemyDivisionNearPoint(
                                engine, div.side, enemyGroup, div.targetObjective.getLocation(), 1500f * rScale);
                        div.targetEnemyDivision = padEnemy;
                        DivisionPlayerOrderBridge.computeCautiousObjectiveStandoffPoint(engine, div, div.targetObjective, myGroup, padEnemy, div.stationPoint);
                    } else {
                        boolean needCapper = div.targetObjective.getOwner() != div.side
                                || (div.underDirectObjectiveOrder
                                && DivisionPlayerOrderBridge.isEnemyInsideObjectiveCaptureRing(engine, div.side, div.targetObjective, 780f * rScale));
                        if (needCapper) {
                            DivisionPlayerOrderBridge.updateDesignatedObjectiveCapper(engine, div, div.targetObjective);
                        } else {
                            div.designatedCapperShipId = "";
                        }
                        boolean isContestMode = div.directObjectiveOrderType == CombatAssignmentType.CONTROL
                                || div.directObjectiveOrderType == CombatAssignmentType.DEFEND
                                || div.targetObjective.getOwner() == div.side;
                        if (!div.isAssaultObjectiveOrder()
                                && !isContestMode
                                && div.targetObjective.getOwner() != div.side
                                && DivisionCommanderAI.distance(div.centroid, div.targetObjective.getLocation()) > 950f * rScale) {
                            div.targetEnemyDivision = null;
                        } else if (div.targetEnemyDivision == null || !div.targetEnemyDivision.isCombatEffective()) {
                            div.targetEnemyDivision = DivisionCommanderAI.findEnemyDivisionNearPoint(
                                    engine, div.side, enemyGroup, div.targetObjective.getLocation(), 1500f * rScale);
                        }
                        DivisionPlayerOrderBridge.computeActiveObjectiveFormationStation(
                                engine, div, div.targetObjective, myGroup, div.targetEnemyDivision, div.stationPoint);
                    }
                } else if (div.activeWaypoint != null && div.activeWaypoint.getLocation() != null) {
                    div.stationPoint.set(div.activeWaypoint.getLocation());
                    if (div.targetEnemyDivision == null || !div.targetEnemyDivision.isCombatEffective()) {
                        div.targetEnemyDivision = DivisionCommanderAI.findEnemyDivisionNearPoint(
                                engine, div.side, enemyGroup, div.activeWaypoint.getLocation(), 1450f);
                    }
                }
                break;
            case TAKE_SCREENING_STATION:
                if (friend != null) {
                    DivisionFormationNavigator.computeScreeningStation(engine, div, friend, enemy, div.stationPoint, div.side);
                } else if (div.underDirectEscortOrder
                        && div.directEscortTargetShip != null
                        && div.directEscortTargetShip.isAlive()
                        && !div.directEscortTargetShip.isHulk()) {
                    DivisionPlayerOrderBridge.computeDirectShipEscortStation(engine, div, div.directEscortTargetShip, enemy, div.stationPoint);
                }
                break;
            case WORK_FLANK:
                if (div.otcOrder.isActive(now)
                        && div.otcOrder.hasStation
                        && myGroup != null
                        && myGroup.authority.allowsPositioning()
                        && (myGroup.operationalAnchor == PermanentDivisionManager.OperationalAnchor.CARRIER_SCREEN
                                || myGroup.engagementDiscipline == PermanentDivisionManager.EngagementDiscipline.CLOSE_SCREEN
                                || isCarrierHeavyTaskForceWithoutBattleLine(myGroup))
                        && DivisionCommanderAI.resolveActiveMission(div, now) != DivisionMissionType.SCOUTING
                        && myGroup.currentPhase != BattlePhase.GENERAL_CHASE
                        && div.localForceRatio < 1.30f) {
                    div.stationPoint.set(div.otcOrder.station);
                } else if (enemyTrackable) {
                    DivisionFormationNavigator.computeFlankStation(engine, div, enemy, div.stationPoint, myGroup);
                    clampCarrierTaskForceEscortAdvance(engine, div, myGroup);
                } else if (div.underDirectEnemyOrder
                        && div.directTargetEnemyShip != null
                        && OtcAI.isShipVisibleToSide(engine, div.side, div.directTargetEnemyShip)) {
                    DivisionPlayerOrderBridge.computeFallbackShipStandoffPoint(
                            div, div.directTargetEnemyShip.getLocation(), Math.max(850f, div.standoffRange), div.stationPoint);
                }
                break;
            case REINFORCE_DIVISION:
                if (friend != null && friend.isCombatEffective()) {
                    DivisionFormationNavigator.computeReinforceStation(engine, div, friend, div.stationPoint, myGroup);
                }
                break;
            case PRESS_HOME:
            case HARASSING_MISSILE_ATTACK:
            case TOT_MISSILE_STRIKE:
            case TOT_ALPHA_STRIKE:
                if (enemyTrackable) {
                    Vector2f ePos = OtcAI.getVisibleCentroidForSide(engine, div.side, enemy);
                    boolean martyrCharge = DivisionCommanderAI.isMartyrdomActive(div, myGroup, now);
                    if ((fullAssault || martyrCharge) && div.currentIntent == DivisionIntentType.PRESS_HOME) {
                        div.stationPoint.set(ePos);
                        break;
                    }
                    float pdx = div.centroid.x - ePos.x;
                    float pdy = div.centroid.y - ePos.y;
                    float plen = (float) Math.sqrt(pdx * pdx + pdy * pdy);
                    float baseRange = (div.avgEngageRange > 250f ? div.avgEngageRange : div.standoffRange);
                    float strikeBand = BattlefieldFirepowerEvaluator.resolveEffectiveDivisionStrikeRange(engine, div, enemy);
                    float band;
                    if (div.currentIntent == DivisionIntentType.HARASSING_MISSILE_ATTACK
                            || div.currentIntent == DivisionIntentType.TOT_MISSILE_STRIKE) {
                        band = Math.max(620f, baseRange * 0.88f);
                    } else if (div.activeZoneRegime == DivisionModel.DivisionZoneRegime.STRIKE_ENVELOP
                            || div.activeZoneRegime == DivisionModel.DivisionZoneRegime.STRIKE_SPEARHEAD
                            || (div.currentIntent == DivisionIntentType.TOT_ALPHA_STRIKE && div.strikeTimeAdvantageScore >= 0.05f)) {
                        // Commit directly into the division's Strike engagement band (`strikeRange`): when in
                        // REVERSE_SEMICIRCLE (`STRIKE_ENVELOP`), stationPoint sits at R = strikeBand from ePos so
                        // every constituent ship surrounds the target on a concave arc of radius strikeBand!
                        if (div.activeZoneRegime == DivisionModel.DivisionZoneRegime.STRIKE_ENVELOP
                                && div.activeFormation == DivisionFormation.REVERSE_SEMICIRCLE) {
                            int nAlive = Math.max(1, div.getAliveMembers().size());
                            float effSp = Math.max(150f, DivisionAutoFormer.resolvePhysicsAwareStationSpacing(div));
                            band = DivisionFormationNavigator.computeReverseSemicircleArcRadius(div, nAlive, effSp);
                        } else {
                            band = strikeBand;
                        }
                    } else if (div.currentIntent == DivisionIntentType.TOT_ALPHA_STRIKE) {
                        // Gun-only division with negative Time-for-Firepower score executing an OTC strike:
                        // press to its inner main-battery gun band (~0.80x engage range) without over-diving!
                        band = Math.max(380f, baseRange * 0.80f);
                    } else {
                        // PRESS_HOME on a sustained-gun line (e.g. Battleships / Line Cruisers) where Time-for-Firepower
                        // makes point-blank brawling disadvantageous (`strikeTimeAdvantageScore < 0`): press firmly to
                        // the inner Engage gun-bearing band without surrendering Time margin!
                        band = (div.strikeTimeAdvantageScore >= 0.05f)
                                ? strikeBand
                                : Math.max(620f, baseRange * 0.80f);
                    }
                    boolean quietSideStandalone = plen > 1f && !fullAssault
                            && div.currentIntent == DivisionIntentType.TOT_ALPHA_STRIKE
                            && (myGroup == null
                                    || myGroup.authority == OtcAuthority.POSITIVE_CONTROL
                                    || div.isUnderAnyPlayerCommandOrder()
                                    || div.primaryMissileLoadoutRatio >= 0.75f
                                    || div.archetype == null
                                    || div.archetype.isCarrierArchetype()
                                    || div.archetype == DivisionArchetype.SERVICE_GROUP
                                    || plen < 140f
                                    || plen > 3000f * CombatPhysicsProfile.getWeaponRangeScale(engine));
                    if (quietSideStandalone
                            && applyStrikeQuietSideStation(engine, div, enemy, ePos, band, now)) {
                        // Spec 01 C2-INV-36/37: standalone quiet-side fallback when frontage negotiation is exempt.
                    } else if (plen > 1f) {
                        div.stationPoint.set(ePos.x + pdx / plen * band, ePos.y + pdy / plen * band);
                        if (!fullAssault && div.currentIntent == DivisionIntentType.TOT_ALPHA_STRIKE) {
                            // Spec 01 C2-INV-37: refresh quiet-side bearing hint for unified frontage negotiation.
                            updateAndResolveStrikeQuietSideBearing(engine, div, enemy, ePos, band, now);
                        }
                    } else {
                        div.stationPoint.set(ePos.x, ePos.y + (div.side == 0 ? -band : band));
                    }
                    if (!fullAssault) {
                        DivisionFormationNavigator.clampFlankStationOutsideEnemySpawnThroat(myGroup, div.stationPoint);
                    }
                }
                break;
            case TRADE_SPACE_FOR_TIME:
                if (div.otcOrder.isActive(now) && div.otcOrder.hasStation
                        && div.otcOrder.type == DivisionModel.OtcOrderType.TACTICAL_RETREAT) {
                    div.stationPoint.set(div.otcOrder.station);
                } else if (enemyTrackable) {
                    BattlefieldFirepowerEvaluator.computeTradeSpaceForTimeOffset(
                            engine, div, enemy, myGroup, div.spaceOffsetVector);
                    div.stationPoint.set(
                            div.centroid.x + div.spaceOffsetVector.x,
                            div.centroid.y + div.spaceOffsetVector.y);
                }
                break;
            case FEIGNED_RETREAT:
                if (div.otcOrder.isActive(now) && div.otcOrder.hasStation
                        && div.otcOrder.type == DivisionModel.OtcOrderType.FEIGN_RETREAT_TRAP) {
                    div.stationPoint.set(div.otcOrder.station);
                } else if (enemyTrackable) {
                    BattlefieldFirepowerEvaluator.computeFeignedRetreatBaitOffset(
                            engine, div, enemy, null, myGroup, div.spaceOffsetVector);
                    div.stationPoint.set(
                            div.centroid.x + div.spaceOffsetVector.x,
                            div.centroid.y + div.spaceOffsetVector.y);
                }
                break;
            case GIVE_GENERAL_CHASE:
                if (enemyTrackable) {
                    Vector2f ePos = OtcAI.getVisibleCentroidForSide(engine, div.side, enemy);
                    if (myGroup != null && myGroup.missionContext == DivisionModel.MissionContextType.INTERCEPTION
                            && (enemy.isUnableDivision || enemy.retreatingFraction >= 0.35f
                            || DivisionState.isDivisionEscapingInPursuit(engine, enemy))) {
                        float cutX = (div.pursuitSpawnZone != 0) ? (-div.pursuitSpawnZone * 220f) : 0f;
                        div.stationPoint.set(ePos.x + cutX, ePos.y + 420f);
                    } else {
                        div.stationPoint.set(ePos);
                    }
                } else if (OtcAI.isPursuitBattle(engine, myGroup)) {
                    computePursuitBlindAdvanceStation(engine, div, myGroup, div.stationPoint);
                }
                break;
            case CLOSE_AND_ENGAGE:
                if (div.otcOrder.isActive(now)
                        && div.otcOrder.hasStation
                        && div.otcOrder.type == DivisionModel.OtcOrderType.ENGAGE_ASSIGNED) {
                    div.stationPoint.set(div.otcOrder.station);
                } else if (enemyTrackable) {
                    DivisionFormationNavigator.computeStandoffStation(engine, div, enemy, myGroup, div.stationPoint);
                    clampCarrierTaskForceEscortAdvance(engine, div, myGroup);
                } else if (div.targetEnemyDivision == null) {
                    if (OtcAI.isPursuitBattle(engine, myGroup)) {
                        computePursuitBlindAdvanceStation(engine, div, myGroup, div.stationPoint);
                    } else {
                        computeEchelonBlindAdvanceStation(engine, div, myGroup, div.stationPoint);
                    }
                }
                if (div.hasAdriftMember && !DivisionCommanderAI.isMartyrdomActive(div, myGroup, now) && !div.isEliminateEnemyOrder()) {
                    anchorStationToAdriftMemberIfUnderFire(engine, div, enemy, div.stationPoint);
                }
                break;
            case FORM_LINE_AND_FIX:
                if (div.otcOrder.isActive(now) && div.otcOrder.hasStation) {
                    div.stationPoint.set(div.otcOrder.station);
                } else if (enemyTrackable) {
                    DivisionFormationNavigator.computeStandoffStation(engine, div, enemy, myGroup, div.stationPoint);
                    clampCarrierTaskForceEscortAdvance(engine, div, myGroup);
                }
                break;
            case MARSHAL_FOR_STRIKE:
                if (div.otcOrder.isActive(now) && div.otcOrder.hasStation) {
                    div.stationPoint.set(div.otcOrder.station);
                }
                break;
            case HOLD_IN_RESERVE:
                div.stationPoint.set(myGroup.reserveStation);
                break;
            case BREAK_OFF_AND_RETIRE:
                if (div.archetype == DivisionArchetype.SERVICE_GROUP
                        && myGroup != null
                        && (myGroup.missionContext == DivisionModel.MissionContextType.REARGUARD_ACTION
                        || myGroup.currentPhase == BattlePhase.FIGHTING_RETIREMENT)) {
                    float halfH = (engine != null && engine.getMapHeight() > 2000f) ? (engine.getMapHeight() * 0.5f) : 9000f;
                    float retreatDirY = OtcAI.getBattleGroupRetreatDirY(myGroup);
                    float escY = Math.max(-halfH * 0.90f, Math.min(halfH * 0.90f, div.centroid.y + retreatDirY * 2400f));
                    div.stationPoint.set(div.centroid.x, escY);
                } else {
                    div.stationPoint.set(myGroup.reserveStation);
                }
                break;
            case CLOSE_UP:
                if (div.flagship != null && div.flagship.isAlive() && !div.flagship.isHulk()
                        && !div.detachedStragglerIds.contains(div.flagship.getId())) {
                    div.stationPoint.set(div.flagship.getLocation());
                } else {
                    div.stationPoint.set(div.centroid);
                }
                break;
            case HAUL_OUT_TO_VENT:
                computeHaulOutToVentStation(engine, div, myGroup, enemy, friend, enemyTrackable);
                break;
            case FLY_COMBAT_SPACE_PATROL:
                if (friend != null && friend != div && friend.isCombatEffective()) {
                    computePatrolStation(div, friend, div.stationPoint);
                } else {
                    OtcAI.computeMainBodyCarrierStation(engine, div, myGroup, enemyTrackable ? enemy : null, div.stationPoint);
                }
                break;
            case FLY_ARMED_RECONNAISSANCE:
            case LAUNCH_SEARCH_AND_DESTROY:
            case FLY_FIGHTER_SWEEP:
            case FLY_CYCLIC_STRIKES:
            case LAUNCH_DECKLOAD_STRIKE:
            case LAUNCH_ALPHA_STRIKE:
                OtcAI.computeMainBodyCarrierStation(engine, div, myGroup, enemyTrackable ? enemy : null, div.stationPoint);
                break;
            default:
                break;
        }
    }

    static boolean isCarrierHeavyTaskForceWithoutBattleLine(BattleGroupState myGroup) {
        if (myGroup == null || myGroup.divisions == null || myGroup.divisions.isEmpty()) return false;
        int totalCarrierBays = 0;
        for (int i = 0, n = myGroup.divisions.size(); i < n; i++) {
            DivisionState d = myGroup.divisions.get(i);
            if (d == null || !d.isCombatEffective() || d.archetype == null) continue;
            if (d.archetype == DivisionArchetype.BATTLESHIP_DIVISION
                    || d.archetype == DivisionArchetype.MISSILE_BATTLESHIP_DIVISION
                    || d.archetype == DivisionArchetype.BATTLECRUISER_DIVISION
                    || d.archetype == DivisionArchetype.BATTLECARRIER_DIVISION) {
                return false;
            }
            if (d.archetype.isCarrierArchetype()) {
                for (ShipAPI ms : d.getAliveMembers()) {
                    if (ms != null && !ms.isFighter()) {
                        totalCarrierBays += Math.max(0, ms.getNumFighterBays());
                    }
                }
            }
        }
        return totalCarrierBays >= 12;
    }

    private static void clampCarrierTaskForceEscortAdvance(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup) {
        if (div == null || myGroup == null || div.archetype == null || div.archetype.isCarrierArchetype()) return;
        if (myGroup.currentPhase == BattlePhase.GENERAL_CHASE
                || OtcAI.isPursuitBattle(engine, myGroup)
                || div.underDirectEnemyOrder
                || div.underDirectObjectiveOrder
                || div.localForceRatio >= 1.30f) {
            return;
        }
        if (!isCarrierHeavyTaskForceWithoutBattleLine(myGroup)) return;

        DivisionState bestCarrierAnchor = null;
        float bestCvFp = -1f;
        for (int i = 0, n = myGroup.divisions.size(); i < n; i++) {
            DivisionState d = myGroup.divisions.get(i);
            if (d != null && d.isCombatEffective() && d.archetype != null
                    && d.archetype.isCarrierArchetype() && d.centroid != null
                    && d.getLiveTsfPower() > bestCvFp) {
                bestCvFp = d.getLiveTsfPower();
                bestCarrierAnchor = d;
            }
        }
        if (bestCarrierAnchor == null || bestCarrierAnchor.centroid == null) return;

        float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        float maxLead = ((myGroup.engagementDiscipline == PermanentDivisionManager.EngagementDiscipline.CLOSE_SCREEN)
                ? 1180f
                : 1420f) * rScale;
        float dx = div.stationPoint.x - bestCarrierAnchor.centroid.x;
        float dy = div.stationPoint.y - bestCarrierAnchor.centroid.y;
        float dist = (float) Math.sqrt(dx * dx + dy * dy);
        if (dist > maxLead && dist > 1f) {
            div.stationPoint.set(
                    bestCarrierAnchor.centroid.x + (dx / dist) * maxLead,
                    bestCarrierAnchor.centroid.y + (dy / dist) * maxLead);
        }
    }

    static boolean isVentCoverCorridorBlockedByEnemy(
            Vector2f fromPos,
            Vector2f behindPos,
            Vector2f enemyPos,
            float enemySpreadRadius,
            float rScale) {
        if (fromPos == null || behindPos == null || enemyPos == null) return false;
        float bx = behindPos.x - fromPos.x;
        float by = behindPos.y - fromPos.y;
        float bDist = (float) Math.sqrt(bx * bx + by * by);
        if (bDist < 120f) return false;
        float ux = bx / bDist;
        float uy = by / bDist;
        float ex = enemyPos.x - fromPos.x;
        float ey = enemyPos.y - fromPos.y;
        float proj = ex * ux + ey * uy;
        if (proj <= 80f || proj >= bDist + 220f * rScale) return false;
        float perp = Math.abs(ex * (-uy) + ey * ux);
        float blockHalfWidth = Math.max(760f * rScale, Math.max(0f, enemySpreadRadius) + 460f * rScale);
        return perp <= blockHalfWidth;
    }

    static void computeHaulOutToVentStation(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            DivisionState enemy,
            DivisionState friend,
            boolean enemyTrackable) {
        float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        float retreatDirY = OtcAI.getBattleGroupRetreatDirY(myGroup);
        boolean friendCoverUsable = false;
        Vector2f friendBehind = null;
        if (friend != null && friend.isCombatEffective() && friend.centroid != null && div.centroid != null) {
            friendBehind = new Vector2f(friend.centroid.x, friend.centroid.y + retreatDirY * 720f);
            if (DivisionCommanderAI.distance(div.centroid, friend.centroid) <= 2550f * rScale
                    && DivisionCommanderAI.distance(div.centroid, friendBehind) <= 2950f * rScale) {
                friendCoverUsable = true;
                if (enemyTrackable && enemy != null) {
                    Vector2f ePosCheck = OtcAI.getVisibleCentroidForSide(engine, div.side, enemy);
                    if (ePosCheck != null
                            && isVentCoverCorridorBlockedByEnemy(div.centroid, friendBehind, ePosCheck, enemy.spreadRadius, rScale)) {
                        friendCoverUsable = false;
                    }
                }
            }
        }
        if (friendCoverUsable && friendBehind != null) {
            div.stationPoint.set(friendBehind);
        } else if (enemyTrackable) {
            Vector2f ePos = OtcAI.getVisibleCentroidForSide(engine, div.side, enemy);
            float edx = div.centroid.x - ePos.x;
            float edy = div.centroid.y - ePos.y;
            float elen = (float) Math.sqrt(edx * edx + edy * edy);
            float escDirX = (elen > 1f) ? (edx / elen) : 0f;
            float escDirY = (elen > 1f) ? (edy / elen) : retreatDirY;
            escDirY += retreatDirY * 0.35f;
            float nLen = (float) Math.sqrt(escDirX * escDirX + escDirY * escDirY);
            if (nLen > 0.01f) {
                escDirX /= nLen;
                escDirY /= nLen;
            }
            div.stationPoint.set(
                    div.centroid.x + escDirX * 1350f,
                    div.centroid.y + escDirY * 1350f);
        } else if (myGroup.fleetSafeCorridorCenter.x != 0f || myGroup.fleetSafeCorridorCenter.y != 0f) {
            div.stationPoint.set(myGroup.fleetSafeCorridorCenter);
        } else {
            div.stationPoint.set(myGroup.reserveStation);
        }
    }

    private static void applyMutualCoverInterposition(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            DivisionState enemy,
            boolean enemyTrackable) {
        if (!div.isCoveringFriend
                || myGroup == null
                || div.currentIntent.isWithdrawalOrBreakout()
                || (div.currentIntent != DivisionIntentType.CLOSE_AND_ENGAGE
                && div.currentIntent != DivisionIntentType.FORM_LINE_AND_FIX
                && div.currentIntent != DivisionIntentType.PRESS_HOME)) {
            return;
        }
        for (DivisionState fd : myGroup.divisions) {
            if (fd == div || !fd.isCombatEffective() || fd.coveringFriendDivision != div) continue;
            if (DivisionCommanderAI.distance(div.centroid, fd.centroid) <= 1850f) {
                DivisionState threatDiv = (fd.targetEnemyDivision != null && fd.targetEnemyDivision.isCombatEffective())
                        ? fd.targetEnemyDivision
                        : enemy;
                Vector2f ePos = (threatDiv != null)
                        ? OtcAI.getVisibleCentroidForSide(engine, div.side, threatDiv)
                        : null;
                if (ePos == null && enemyTrackable) {
                    ePos = OtcAI.getVisibleCentroidForSide(engine, div.side, enemy);
                }
                if (ePos != null && fd.centroid != null) {
                    float tdx = ePos.x - fd.centroid.x;
                    float tdy = ePos.y - fd.centroid.y;
                    float tlen = (float) Math.sqrt(tdx * tdx + tdy * tdy);
                    if (tlen > 1f) {
                        float minHoldFromEnemy = Math.max(540f, div.standoffRange * 0.72f);
                        float stepAheadOfWard = Math.max(260f, Math.min(520f, tlen - minHoldFromEnemy));
                        if (tlen <= minHoldFromEnemy + 80f) {
                            stepAheadOfWard = Math.max(180f, tlen * 0.38f);
                        }
                        float screenX = fd.centroid.x + (tdx / tlen) * stepAheadOfWard;
                        float screenY = fd.centroid.y + (tdy / tlen) * stepAheadOfWard;
                        div.stationPoint.set(
                                div.stationPoint.x * 0.28f + screenX * 0.72f,
                                div.stationPoint.y * 0.28f + screenY * 0.72f);
                    }
                    break;
                }
            }
        }
    }

    private static void applyReloadingMagazineStandoffOffset(
            CombatEngineAPI engine,
            DivisionState div,
            DivisionState enemy,
            boolean enemyTrackable) {
        if (div.magazineReloadingRatio < 0.60f
                || !enemyTrackable
                || div.currentIntent.isWithdrawalOrBreakout()
                || div.currentIntent == DivisionIntentType.TAKE_AND_HOLD) {
            return;
        }
        Vector2f ePos = OtcAI.getVisibleCentroidForSide(engine, div.side, enemy);
        if (ePos != null) {
            float dx = div.stationPoint.x - ePos.x;
            float dy = div.stationPoint.y - ePos.y;
            float len = (float) Math.sqrt(dx * dx + dy * dy);
            if (len > 1f) {
                div.stationPoint.set(
                        div.stationPoint.x + (dx / len) * 145f,
                        div.stationPoint.y + (dy / len) * 145f);
            }
        }
    }

    /**
     * Advances a division without a visible enemy target along the OTC's 2D Oriented Fleet Echelon Frame
     * (VAN / CENTER / REAR spatial bands x persistent lateral lanes), preventing divisions in Fog-of-War or
     * Open Flotilla from funneling onto X = 0 or overtaking the Main Body into a centerline clump.
     */
    public static void computeEchelonBlindAdvanceStation(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            Vector2f outStation) {
        float mScale = CombatPhysicsProfile.getMapScale(engine);
        float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        float iScale = Math.max(1.0f, CombatPhysicsProfile.getGlobalDivisionIntervalMult());
        float maxAbsX = (engine != null && engine.getMapWidth() > 0f)
                ? (engine.getMapWidth() * 0.40f)
                : (5800f * mScale);
        float maxAbsY = (engine != null && engine.getMapHeight() > 0f)
                ? (engine.getMapHeight() * 0.36f)
                : (5400f * mScale);

        float marchStep = 1350f * Math.max(1.0f, Math.max(mScale, rScale * 0.80f));
        float ax = (myGroup != null && myGroup.echelonFrameInitialized)
                ? myGroup.echelonAxisX
                : 0f;
        float ay = (myGroup != null && myGroup.echelonFrameInitialized)
                ? myGroup.echelonAxisY
                : ((div.side == 0) ? 1f : -1f);
        float px = ay;
        float py = -ax;

        LineStation st = (div.lineStation != null) ? div.lineStation : LineStation.CENTER;
        float effInter = Math.max(750f * iScale, div.divisionInterval);
        boolean divConv = BattlefieldFirepowerEvaluator.isDivisionUnderConvergence(myGroup, div);
        float bandDepthBias = divConv
                ? 0f
                : ((st == LineStation.VAN)
                        ? (0.58f * effInter)
                        : (st == LineStation.REAR ? (-0.58f * effInter) : 0f));

        if (myGroup != null && myGroup.mainEffortDivision != null && myGroup.mainEffortDivision.isCombatEffective()) {
            DivisionState main = myGroup.mainEffortDivision;
            float tx;
            float ty;
            // Spec 01 C2-INV-29: Anchor the Fleet Guide's lateral corridor to fleetAdvanceOriginX while unengaged
            // so minor ship bumps NEVER ratchet the entire fleet's advance corridor thousands of su sideways!
            boolean fleetPreEngagement = myGroup.engagedDivisionCount == 0 && myGroup.fleetEngagementLevel < 0.08f;
            float guideAnchorX = (myGroup.fleetAdvanceOriginInitialized && fleetPreEngagement)
                    ? (myGroup.fleetAdvanceOriginX * 0.78f + main.centroid.x * 0.22f)
                    : main.centroid.x;
            float guideAnchorY = main.centroid.y;
            if (divConv) {
                if (div != main) {
                    tx = guideAnchorX + div.fleetFormationOffset.x;
                    ty = guideAnchorY + ((div.side == 0) ? marchStep : -marchStep) + div.fleetFormationOffset.y * 0.65f;
                } else {
                    tx = guideAnchorX * 0.90f;
                    ty = div.centroid.y + ((div.side == 0) ? marchStep : -marchStep);
                }
            } else if (div.hasFleetFormationOffset && main.hasFleetFormationOffset) {
                float rx = div.fleetFormationOffset.x - main.fleetFormationOffset.x;
                float ry = div.fleetFormationOffset.y - main.fleetFormationOffset.y;
                float relFwd = rx * ax + ry * ay;
                float relLat = rx * px + ry * py;
                float mainFwd = guideAnchorX * ax + guideAnchorY * ay;
                float divFwd = div.centroid.x * ax + div.centroid.y * ay;
                float baseFwd = Math.max(mainFwd, Math.min(divFwd, mainFwd + 320f));
                float baseLat = guideAnchorX * px + guideAnchorY * py;
                tx = ax * (baseFwd + marchStep + relFwd * 0.68f) + px * (baseLat + relLat);
                ty = ay * (baseFwd + marchStep + relFwd * 0.68f) + py * (baseLat + relLat);
            } else {
                Vector2f baseRef = (myGroup.echelonFrameInitialized) ? myGroup.echelonAnchor : main.centroid;
                float relFwd = (div == main) ? 0f : bandDepthBias;
                float relLat = div.echelonLaneInitialized
                        ? div.echelonLateralOffset
                        : ((div.centroid.x - baseRef.x) * px + (div.centroid.y - baseRef.y) * py);
                tx = baseRef.x + ax * (marchStep + relFwd) + px * relLat;
                ty = baseRef.y + ay * (marchStep + relFwd) + py * relLat;
            }
            outStation.set(
                    Math.max(-maxAbsX, Math.min(maxAbsX, tx)),
                    Math.max(-maxAbsY, Math.min(maxAbsY, ty)));
        } else {
            float tx = div.centroid.x + ax * (marchStep + bandDepthBias);
            float ty = div.centroid.y + ay * (marchStep + bandDepthBias);
            outStation.set(
                    Math.max(-maxAbsX, Math.min(maxAbsX, tx)),
                    Math.max(-maxAbsY, Math.min(maxAbsY, ty)));
        }
    }

    private static void applyOpeningBattlelineDepthPacing(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            DivisionState enemy,
            boolean enemyTrackable,
            float now) {
        if (OtcAI.isPursuitBattle(engine, myGroup)
                || now >= 75f
                || myGroup == null
                || myGroup.authority == OtcAuthority.FIRE_DISTRIBUTION_ONLY
                || myGroup.mainEffortDivision == null
                || myGroup.mainEffortDivision == div
                || !myGroup.mainEffortDivision.isCombatEffective()
                || myGroup.mainEffortDivision.inRangeFirepowerScore > 0f
                || div.centroid == null
                || myGroup.mainEffortDivision.centroid == null) {
            return;
        }
        if (div.currentIntent != DivisionIntentType.CLOSE_AND_ENGAGE
                && div.currentIntent != DivisionIntentType.FORM_LINE_AND_FIX
                && div.currentIntent != DivisionIntentType.PRESS_HOME
                && div.currentIntent != DivisionIntentType.HARASSING_MISSILE_ATTACK
                && div.currentIntent != DivisionIntentType.MARSHAL_FOR_STRIKE
                && div.currentIntent != DivisionIntentType.TOT_MISSILE_STRIKE
                && div.currentIntent != DivisionIntentType.TOT_ALPHA_STRIKE
                && div.currentIntent != DivisionIntentType.TAKE_SCREENING_STATION) {
            return;
        }
        Vector2f mainPos = myGroup.mainEffortDivision.centroid;
        if (enemyTrackable) {
            Vector2f ePos = OtcAI.getVisibleCentroidForSide(engine, div.side, enemy);
            float mainEngageThreshold = Math.max(1650f, myGroup.mainEffortDivision.standoffRange * 1.25f);
            if (DivisionCommanderAI.distance(mainPos, ePos) <= mainEngageThreshold) {
                return;
            }
        }
        // Spec 01 C2-INV-18: Keep opening battleline depth-pacing symmetric along the fleet's forward advance axis
        // (0, fwdDirY) so an off-center contact never skews one wing +250u ahead and the other -250u behind, and
        // enforce a non-reversing monotonic ratchet during post-deploy / travel-drive coast (now < 10s or fwdSpeed > 105)!
        float ax = 0f;
        float ay = OtcAI.getBattleGroupForwardDirY(myGroup);
        float px = ay;
        float py = -ax;
        float curRelS = (div.centroid.x - mainPos.x) * ax + (div.centroid.y - mainPos.y) * ay;
        float stRelS = (div.stationPoint.x - mainPos.x) * ax + (div.stationPoint.y - mainPos.y) * ay;
        float stRelU = (div.stationPoint.x - mainPos.x) * px + (div.stationPoint.y - mainPos.y) * py;
        float fwdEntrySpeed = computeDivisionForwardSpeed(div, ax, ay);
        boolean monotonicDeployCoast = (now < 10f || fwdEntrySpeed > 105f)
                && myGroup.currentPhase != BattlePhase.FIGHTING_RETIREMENT
                && myGroup.missionContext != DivisionModel.MissionContextType.REARGUARD_ACTION
                && div.localEnemyStrength < 6f
                && div.incomingInRangeFirepower <= 0f;
        // Spec 01 C2-INV-18 & C2-INV-29: Monotonic Forward Approach Separation with Battleline Cohesion.
        // During pre-contact approach, allow a steady advancing carrot (+780u ahead of rank) so wings on/behind
        // their depth rank NEVER stall at 0-2 su/s, while preventing fast wings from outrunning the heavy battleline
        // by 2,000u into piecemeal defeat (and never placing a station behind div.centroid!).
        boolean preContactApproach = !myGroup.mainBodyContactDeveloped
                && myGroup.currentPhase != BattlePhase.FIGHTING_RETIREMENT
                && myGroup.missionContext != DivisionModel.MissionContextType.REARGUARD_ACTION
                && div.localEnemyStrength < 6f
                && div.incomingInRangeFirepower <= 0f;

        boolean deepWedgeActive = now < 24f
                && (myGroup.activeFleetWideFormation == PermanentDivisionManager.FleetWideFormation.GRAND_WEDGE_SPEARHEAD
                || myGroup.activeFleetWideFormation == PermanentDivisionManager.FleetWideFormation.REVERSE_WEDGE
                || myGroup.activeFleetWideFormation == PermanentDivisionManager.FleetWideFormation.REFUSED_FLANK_OBLIQUE
                || myGroup.activeFleetWideFormation == PermanentDivisionManager.FleetWideFormation.REFUSED_FLANK_LEFT
                || myGroup.activeFleetWideFormation == PermanentDivisionManager.FleetWideFormation.REVERSE_CRESCENT)
                && myGroup.divisions.size() >= 3
                && !div.isFastFlanker
                && div.hasFleetFormationOffset
                && myGroup.mainEffortDivision.hasFleetFormationOffset;
        float maxAllowedRelS;
        if (deepWedgeActive) {
            float rx = div.fleetFormationOffset.x - myGroup.mainEffortDivision.fleetFormationOffset.x;
            float ry = div.fleetFormationOffset.y - myGroup.mainEffortDivision.fleetFormationOffset.y;
            float relWedgeS = rx * ax + ry * ay;
            if (relWedgeS < -80f) {
                maxAllowedRelS = relWedgeS + 120f;
            } else {
                maxAllowedRelS = 280f;
            }
        } else {
            LineStation lst = (div.lineStation != null) ? div.lineStation : LineStation.CENTER;
            float iScale = Math.max(1.0f, CombatPhysicsProfile.getGlobalDivisionIntervalMult());
            float effInter = Math.max(750f * iScale, div.divisionInterval);
            if (lst == LineStation.VAN) {
                maxAllowedRelS = 0.38f * effInter;
            } else if (lst == LineStation.REAR) {
                maxAllowedRelS = -0.35f * effInter;
            } else {
                maxAllowedRelS = 280f;
            }
        }
        float mainStnLeadS = (myGroup.mainEffortDivision.stationPoint != null)
                ? ((myGroup.mainEffortDivision.stationPoint.x - mainPos.x) * ax
                        + (myGroup.mainEffortDivision.stationPoint.y - mainPos.y) * ay)
                : 780f;
        float advanceCarrotLead = preContactApproach
                ? Math.max(0f, Math.min(780f, mainStnLeadS))
                : 0f;
        float effectiveAllowedRelS = maxAllowedRelS + advanceCarrotLead;
        float minMonotonicRelS;
        if (preContactApproach) {
            minMonotonicRelS = (curRelS <= maxAllowedRelS + 220f && mainStnLeadS > 320f)
                    ? (curRelS + Math.min(320f, mainStnLeadS * 0.5f))
                    : curRelS;
        } else {
            minMonotonicRelS = monotonicDeployCoast ? curRelS : -Float.MAX_VALUE;
        }
        float targetMaxRelS = Math.max(minMonotonicRelS, effectiveAllowedRelS);
        if (stRelS > targetMaxRelS) {
            div.stationPoint.set(
                    mainPos.x + ax * targetMaxRelS + px * stRelU,
                    mainPos.y + ay * targetMaxRelS + py * stRelU);
        }
    }

    private static float computeDivisionForwardSpeed(DivisionState div, float ax, float ay) {
        if (div == null || div.members == null || div.members.isEmpty()) return 0f;
        float sum = 0f;
        int cnt = 0;
        for (int i = 0, n = div.members.size(); i < n; i++) {
            ShipAPI s = div.members.get(i);
            if (s != null && s.isAlive() && !s.isHulk() && s.getVelocity() != null) {
                sum += s.getVelocity().x * ax + s.getVelocity().y * ay;
                cnt++;
            }
        }
        return (cnt > 0) ? (sum / cnt) : 0f;
    }

    /**
     * Fleet-wide advance station keeping: while advancing, engaging, or holding, line divisions keep BOTH their
     * lateral slot and their forward/depth rank relative to the Main Effort. The strength of this formation pull is
     * modulated by OTC authority, contact state, division movement stickiness, and the division commander's own
     * station-keeping strictness. Scouts, envelopment flankers, carriers, service divisions, strike/chase/retreat
     * taskings, line-passing coverers, and direct player objective orders remain autonomous.
     */
    public static void applyFleetLateralStationKeeping(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            float now) {
        if (myGroup == null || div == null || !div.hasFleetFormationOffset) return;
        if (OtcAI.isPursuitBattle(engine, myGroup)) return;
        if (myGroup.activeFleetWideFormation == PermanentDivisionManager.FleetWideFormation.NONE
                || myGroup.fleetWideFormation == PermanentDivisionManager.FleetWideFormation.NONE) return;
        DivisionState main = myGroup.mainEffortDivision;
        if (main == null || main == div || !main.isCombatEffective() || !main.hasFleetFormationOffset) return;
        if (div.archetype == null || div.archetype.isCarrierArchetype()
                || div.archetype == DivisionArchetype.SERVICE_GROUP) return;
        if (div.isCoveringFriend
                || div.underDirectObjectiveOrder
                || div.underDirectWaypointOrder
                || div.currentIntent == DivisionIntentType.TAKE_AND_HOLD
                || myGroup.authority == OtcAuthority.FIRE_DISTRIBUTION_ONLY) return;
        boolean orchAdvance = OtcAI.isOrchestratedAdvanceActive(engine, myGroup, null);
        if (!orchAdvance) {
            if (div.isFastFlanker) return;
            if (myGroup.authority == OtcAuthority.FIRE_DISTRIBUTION_ONLY) return;
            switch (div.currentIntent) {
                case CLOSE_AND_ENGAGE:
                case FORM_LINE_AND_FIX:
                case PRESS_HOME:
                case TOT_ALPHA_STRIKE:
                case TOT_MISSILE_STRIKE:
                case HARASSING_MISSILE_ATTACK:
                    break;
                default:
                    return;
            }
            DivisionMissionType mission = DivisionCommanderAI.resolveActiveMission(div, now);
            if (mission == DivisionMissionType.ENVELOPMENT || mission == DivisionMissionType.SCOUTING) return;
        }

        // Fleet facing: from fleet centroid toward the primary threat (fallback: straight ahead for this side)
        float fwdX = 0f;
        float fwdY = (div.side == 0) ? 1f : -1f;
        DivisionState threat = myGroup.primaryThreatEnemyDivision;
        if (threat != null && threat.isCombatEffective()) {
            Vector2f tPos = OtcAI.getVisibleCentroidForSide(engine, div.side, threat);
            float tdx = tPos.x - myGroup.fleetCentroid.x;
            float tdy = tPos.y - myGroup.fleetCentroid.y;
            float tl = (float) Math.sqrt(tdx * tdx + tdy * tdy);
            if (tl > 200f) {
                fwdX = tdx / tl;
                fwdY = tdy / tl;
            }
        }
        float latX = fwdY;
        float latY = -fwdX;
        boolean inCombatContact = div.inRangeFirepowerScore > 0f
                || div.incomingInRangeFirepower > 0f
                || div.localEnemyStrength >= 6f;
        float relX = div.fleetFormationOffset.x - main.fleetFormationOffset.x;
        float relY = div.fleetFormationOffset.y - main.fleetFormationOffset.y;
        float desiredLat = relX * latX + relY * latY;
        float desiredFwd = relX * fwdX + relY * fwdY;
        // Spec 01 C2-INV-29: During pre-contact blind advance, dress wings to main's ADVANCING formation line
        // (anchored laterally to fleetAdvanceOriginX and longitudinally to main's advancing station carrot),
        // NOT to main.centroid (which sits 1,350u behind the advance carrot and drags wings to a 0-2 su/s stall!).
        // Once enemy main body IS spotted (mainBodyContactDeveloped), pivot laterally with main toward contact.
        float refMainX = (!inCombatContact && myGroup.fleetAdvanceOriginInitialized && !myGroup.mainBodyContactDeveloped)
                ? (myGroup.fleetAdvanceOriginX * 0.78f + main.centroid.x * 0.22f)
                : main.centroid.x;
        float refMainY = main.centroid.y;
        float mainLat = refMainX * latX + refMainY * latY;
        float mainFwd = refMainX * fwdX + refMainY * fwdY;
        float targetLineFwd = mainFwd;
        if (!inCombatContact && !myGroup.mainBodyContactDeveloped) {
            float mainStnFwd = (main.stationPoint != null)
                    ? (main.stationPoint.x * fwdX + main.stationPoint.y * fwdY)
                    : (mainFwd + 1350f);
            // Pre-contact ONLY: dress wings to main's ADVANCING carrot (never main.centroid which stalls wings
            // at 0 su/s during opening cruise, and NEVER pushing past main.stationPoint once main spots an enemy!)
            float minAdvanceCarrot = (main.targetEnemyDivision == null) ? (mainFwd + 680f) : mainFwd;
            targetLineFwd = Math.max(minAdvanceCarrot, Math.min(mainFwd + 1350f, mainStnFwd));
        }
        float curLat = div.stationPoint.x * latX + div.stationPoint.y * latY;
        float curFwd = div.stationPoint.x * fwdX + div.stationPoint.y * fwdY;
        // Spec 01 C2-INV-20: Convergent Wolfpacks break out of the single-bar linear tether once contact develops
        // so Task Cells maneuver independently on convergent crossfire bearings!
        if (myGroup.activeOperationalGeometry == DivisionModel.OtcOperationalGeometry.CONVERGENT_WOLFPACKS
                && (inCombatContact
                        || (myGroup.mainBodyContactDeveloped && myGroup.authority != OtcAuthority.POSITIVE_CONTROL))) {
            return;
        }
        if (myGroup.activeOperationalGeometry == DivisionModel.OtcOperationalGeometry.CRUSHED_WING_OBLIQUE) {
            if (div.isRefusedWingScreen) {
                desiredFwd -= 340f;
            } else if (div.isCrushedWingStrike) {
                desiredFwd += 210f;
            }
        }
        float latErr = (mainLat + desiredLat) - curLat;
        float fwdErr = (targetLineFwd + desiredFwd) - curFwd;
        float approachWeight;
        float contactWeight;
        switch (myGroup.authority) {
            case POSITIVE_CONTROL:
                approachWeight = 0.86f;
                contactWeight = 0.54f;
                break;
            case COMMAND_BY_DIRECTION:
                approachWeight = 0.70f;
                contactWeight = 0.32f;
                break;
            case COMMAND_BY_NEGATION:
                approachWeight = 0.32f;
                contactWeight = 0.0f;
                break;
            case FIRE_DISTRIBUTION_ONLY:
            default:
                if (!orchAdvance) return;
                approachWeight = 0.75f;
                contactWeight = 0.0f;
                break;
        }
        float divStrictness = (div.commander != null) ? div.commander.stationKeepingStrictness : 1.0f;
        float stationMult = Math.max(0.65f, div.stationKeepingMult);
        float divisionAuthority = Math.max(0.45f, Math.min(1.30f,
                (0.82f + divStrictness * 0.34f) / stationMult));
        float rawWeight = (inCombatContact ? contactWeight : approachWeight) * divisionAuthority;
        if (orchAdvance && !inCombatContact) {
            rawWeight = Math.max(rawWeight, 0.86f);
        }
        float weight = Math.max(0f, Math.min(0.92f, rawWeight));
        if (weight <= 0.01f) return;

        float maxLatCorrection = inCombatContact
                ? (myGroup.authority == OtcAuthority.POSITIVE_CONTROL ? 430f : 260f)
                : Math.max(900f, Math.abs(desiredLat) + 600f);
        float maxFwdCorrection = inCombatContact
                ? (myGroup.authority == OtcAuthority.POSITIVE_CONTROL ? 520f : 300f)
                : Math.max(950f, Math.abs(desiredFwd) + 650f);
        float latCorrection = Math.max(-maxLatCorrection, Math.min(maxLatCorrection, latErr * weight));
        float fwdCorrection = Math.max(-maxFwdCorrection, Math.min(maxFwdCorrection, fwdErr * weight));
        div.stationPoint.x += latX * latCorrection + fwdX * fwdCorrection;
        div.stationPoint.y += latY * latCorrection + fwdY * fwdCorrection;
        // Spec 01 C2-INV-18 & C2-INV-29: Non-Reversing / Non-Stalling Forward Floor in 2-Axis Station Keeping —
        // out of combat contact, never pull stationPoint behind or right onto the division's centroid (which stalls
        // ships out of cruise and makes them spin in place waiting on Main Effort!).
        if (!inCombatContact
                && !myGroup.fleetFeignedRetreatActive
                && !myGroup.fleetTradeSpaceActive
                && myGroup.currentPhase != BattlePhase.FIGHTING_RETIREMENT
                && myGroup.missionContext != DivisionModel.MissionContextType.REARGUARD_ACTION
                && div.centroid != null) {
            float divFwd = div.centroid.x * fwdX + div.centroid.y * fwdY;
            float stnFwd = div.stationPoint.x * fwdX + div.stationPoint.y * fwdY;
            float minFwdFloor;
            if (!myGroup.mainBodyContactDeveloped) {
                // Keep a forward cruise carrot while on/behind our formation rank; once well ahead of main's rank,
                // hold at least divFwd (never reversing/spinning) so fast wings dress neatly on the advancing line!
                minFwdFloor = (divFwd <= mainFwd + desiredFwd + 260f) ? (divFwd + 360f) : divFwd;
            } else {
                minFwdFloor = (computeDivisionForwardSpeed(div, fwdX, fwdY) > 105f) ? divFwd : -Float.MAX_VALUE;
            }
            if (stnFwd < minFwdFloor) {
                float stnLat = div.stationPoint.x * latX + div.stationPoint.y * latY;
                div.stationPoint.set(
                        latX * stnLat + fwdX * minFwdFloor,
                        latY * stnLat + fwdY * minFwdFloor);
            }
        }
    }

    /**
     * Spec 01 C2-INV-20: Executes authority-distinct C2 spatial primitives and geometry discipline:
     *  - Wolfpack Lure Kiting / Refused-Wing Standoff Refusal
     *  - {@code COMMAND_BY_NEGATION} ({@code VETO_ENVELOPES}): Zero positive leash in contact; triggers Keep-Out
     *    veto vectors ONLY on Pocket Crossfire, Threatened Carrier Screen Breach, or Deep Outnumbered Isolation.
     *  - {@code FIRE_DISTRIBUTION_ONLY} ({@code FIRE_CONTROL_SECTORS}): Zero movement leash; applies +-18 deg
     *    angular firing-lane deconfliction around shared targets solely when friendly hulls shadow our line of fire.
     */
    static void applyOtcAuthoritySpatialPrimitives(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup,
            DivisionState enemy,
            boolean enemyTrackable,
            boolean fullAssault,
            float now) {
        if (div == null) return;
        div.activeNegationVetoTag = null;
        div.fireSectorDeconflictDeg = 0f;
        if (myGroup == null || fullAssault || div.centroid == null || div.isUnderAnyPlayerCommandOrder()) return;

        float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);

        // 1. Wolfpack Lure-and-Kite / Refused-Wing Standoff Delay
        if ((div.wolfpackLureRole || div.isRefusedWingScreen)
                && enemyTrackable
                && div.localForceRatio < 1.18f
                && div.currentIntent != DivisionIntentType.TAKE_AND_HOLD
                && div.currentIntent != DivisionIntentType.GIVE_GENERAL_CHASE) {
            Vector2f ePos = OtcAI.getVisibleCentroidForSide(engine, div.side, enemy);
            if (ePos != null) {
                float dx = div.stationPoint.x - ePos.x;
                float dy = div.stationPoint.y - ePos.y;
                float dist = (float) Math.sqrt(dx * dx + dy * dy);
                float minHold = Math.max(820f * rScale, div.standoffRange * (div.wolfpackLureRole ? 1.12f : 1.02f));
                if (div.avgEngageRange > 350f) {
                    minHold = Math.min(minHold, div.avgEngageRange * 0.94f);
                }
                if (dist < minHold) {
                    if (dist < 1f) {
                        dx = div.centroid.x - ePos.x;
                        dy = div.centroid.y - ePos.y;
                        dist = Math.max(1f, (float) Math.sqrt(dx * dx + dy * dy));
                    }
                    div.stationPoint.set(ePos.x + (dx / dist) * minHold, ePos.y + (dy / dist) * minHold);
                }
            }
        }

        // 2. COMMAND BY NEGATION -> VETO ENVELOPES (Command by Exception)
        if (myGroup.authority == OtcAuthority.COMMAND_BY_NEGATION) {
            // (a) POCKET VETO: caught inside a multi-bearing enemy crossfire concavity (>= 0.56) without local overmatch
            if (div.crossfireCordonIndex >= 0.56f && div.localForceRatio < 1.18f && enemyTrackable) {
                Vector2f ePos = OtcAI.getVisibleCentroidForSide(engine, div.side, enemy);
                if (ePos != null) {
                    float rx = div.centroid.x - ePos.x;
                    float ry = div.centroid.y - ePos.y;
                    float rl = (float) Math.sqrt(rx * rx + ry * ry);
                    if (rl < 1f) {
                        rx = 0f;
                        ry = OtcAI.getBattleGroupRetreatDirY(myGroup);
                        rl = 1f;
                    }
                    float pull = 520f * rScale;
                    div.negationVetoTarget.set(div.centroid.x + (rx / rl) * pull, div.centroid.y + (ry / rl) * pull);
                    div.stationPoint.set(div.negationVetoTarget);
                    div.activeNegationVetoTag = "POCKET VETO";
                    logThrottledNegationVeto(engine, myGroup, div, "veto:pocket:" + div.id,
                            "Veto - \"" + div.displayName + "\" abort advance, clear enemy crossfire pocket.", now);
                    return;
                }
            }
            // (b) SCREEN VETO: Carrier-Guided Breakwater carrier under active threat while this escort drifted > 1750u away
            if (myGroup.activeOperationalGeometry == DivisionModel.OtcOperationalGeometry.CARRIER_GUIDED_BREAKWATER
                    && div.archetype != null && !div.archetype.isCarrierArchetype()
                    && div.archetype != DivisionArchetype.SERVICE_GROUP) {
                DivisionState cvAnchor = OtcAI.findPrimaryCarrierAnchorDivision(myGroup);
                if (cvAnchor != null && cvAnchor != div && cvAnchor.centroid != null
                        && (cvAnchor.localEnemyStrength >= 10f || cvAnchor.incomingInRangeFirepower > 0f)) {
                    float dCv = DivisionCommanderAI.distance(div.centroid, cvAnchor.centroid);
                    if (dCv > 1750f * rScale) {
                        float cordR = Math.max(950f * rScale, myGroup.carrierBreakwaterRadius);
                        div.negationVetoTarget.set(
                                cvAnchor.centroid.x + CombatPhysicsProfile.fastCosDeg(myGroup.carrierBreakwaterHeadingDeg) * cordR,
                                cvAnchor.centroid.y + CombatPhysicsProfile.fastSinDeg(myGroup.carrierBreakwaterHeadingDeg) * cordR);
                        div.stationPoint.set(div.negationVetoTarget);
                        div.activeNegationVetoTag = "SCREEN VETO";
                        logThrottledNegationVeto(engine, myGroup, div, "veto:screen:" + div.id,
                                "Veto - \"" + div.displayName + "\" close breakwater gap, carrier lee exposed.", now);
                        return;
                    }
                }
            }
            // (c) ISOLATION VETO: Non-scout surface division > 2750u from fleet anchor while locally outnumbered
            if (myGroup.echelonFrameInitialized
                    && div.archetype != null && !div.archetype.isFrigateArchetype()
                    && !div.archetype.isCarrierArchetype()
                    && DivisionCommanderAI.resolveActiveMission(div, now) != DivisionMissionType.SCOUTING
                    && div.localEnemyStrength > Math.max(16f, div.getLiveTsfPower() * 1.15f)
                    && div.localForceRatio < 0.88f) {
                float adx = myGroup.echelonAnchor.x - div.centroid.x;
                float ady = myGroup.echelonAnchor.y - div.centroid.y;
                float aDist = (float) Math.sqrt(adx * adx + ady * ady);
                if (aDist > 2750f * rScale) {
                    float pull = 520f * rScale;
                    div.negationVetoTarget.set(div.centroid.x + (adx / aDist) * pull, div.centroid.y + (ady / aDist) * pull);
                    div.stationPoint.set(div.negationVetoTarget);
                    div.activeNegationVetoTag = "ISOLATION VETO";
                    logThrottledNegationVeto(engine, myGroup, div, "veto:iso:" + div.id,
                            "Veto - \"" + div.displayName + "\" unsupported beyond support envelope, fall back.", now);
                    return;
                }
            }
        }

        // 2b. COMMAND BY DIRECTION -> OPERATIONAL ZONES (Spec 01 C2-INV-20):
        //     Division Leaders maneuver locally inside their OTC-assigned Battle Zone sector:
        //      - Wing divisions assigned to an active Port/Starboard Open-Flank sector gently drift toward its TSFC peak.
        //      - Withdrawing/venting divisions assigned to REAR_SANCTUARY seek the active anvil lee wind-shadow.
        if (myGroup.activeSpatialPrimitive == DivisionModel.OtcSpatialPrimitive.OPERATIONAL_ZONES
                && myGroup.battleZones != null
                && div.assignedBattleZone != null
                && div.archetype != null
                && !div.archetype.isCarrierArchetype()
                && div.archetype != DivisionArchetype.SERVICE_GROUP) {
            boolean handledByLiveEngagementZone = false;
            if (myGroup.engagementZones != null
                    && div.activeEngagementZoneIndex >= 0
                    && div.activeEngagementZoneIndex < myGroup.activeEngagementZoneCount) {
                DivisionModel.OtcEngagementZone ez = myGroup.engagementZones[div.activeEngagementZoneIndex];
                if (ez != null && ez.active
                        && ez.exposedFlankScore >= 18f
                        && ez.exposedEnemyFlankSide != 0
                        && div.isFastFlanker
                        && enemyTrackable
                        && div.currentIntent != null
                        && !div.currentIntent.isWithdrawalOrBreakout()
                        && div.currentIntent != DivisionIntentType.TAKE_AND_HOLD
                        && div.currentIntent != DivisionIntentType.GIVE_GENERAL_CHASE) {
                    float ax = myGroup.battleZoneAxisInitialized ? myGroup.battleZoneAxisX : 0f;
                    float ay = myGroup.battleZoneAxisInitialized ? myGroup.battleZoneAxisY : (div.side == 0 ? 1f : -1f);
                    float latX = ay;
                    float latY = -ax;
                    float flankR = Math.max(680f * rScale, Math.min(1350f * rScale, ez.radius * 0.85f));
                    float tgtFlankX = ez.enemyCog.x + latX * (ez.exposedEnemyFlankSide * flankR);
                    float tgtFlankY = ez.enemyCog.y + latY * (ez.exposedEnemyFlankSide * flankR);
                    float fdx = tgtFlankX - div.stationPoint.x;
                    float fdy = tgtFlankY - div.stationPoint.y;
                    float fd = (float) Math.sqrt(fdx * fdx + fdy * fdy);
                    if (fd > 180f * rScale && fd < 2400f * rScale) {
                        float step = Math.min(240f * rScale, fd * 0.16f);
                        div.stationPoint.x += (fdx / fd) * step;
                        div.stationPoint.y += (fdy / fd) * step;
                        handledByLiveEngagementZone = true;
                    }
                }
            }
            DivisionModel.OtcBattleZone az = myGroup.battleZones[div.assignedBattleZone.ordinal()];
            if (!handledByLiveEngagementZone && az != null && az.active) {
                if ((div.assignedBattleZone == DivisionModel.OtcBattleZoneType.PORT_WING_SECTOR
                        || div.assignedBattleZone == DivisionModel.OtcBattleZoneType.STARBOARD_WING_SECTOR)
                        && az.seamOpportunityScore >= 14f
                        && enemyTrackable
                        && div.currentIntent != null
                        && !div.currentIntent.isWithdrawalOrBreakout()
                        && div.currentIntent != DivisionIntentType.TAKE_AND_HOLD
                        && div.currentIntent != DivisionIntentType.GIVE_GENERAL_CHASE) {
                    float zdx = az.peakPoint.x - div.stationPoint.x;
                    float zdy = az.peakPoint.y - div.stationPoint.y;
                    float zd = (float) Math.sqrt(zdx * zdx + zdy * zdy);
                    if (zd > 180f * rScale && zd < 2600f * rScale) {
                        float step = Math.min(260f * rScale, zd * 0.18f);
                        div.stationPoint.x += (zdx / zd) * step;
                        div.stationPoint.y += (zdy / zd) * step;
                    }
                } else if (div.assignedBattleZone == DivisionModel.OtcBattleZoneType.REAR_SANCTUARY
                        && div.currentIntent != null
                        && div.currentIntent.isWithdrawalOrBreakout()) {
                    float zdx = az.center.x - div.stationPoint.x;
                    float zdy = az.center.y - div.stationPoint.y;
                    float zd = (float) Math.sqrt(zdx * zdx + zdy * zdy);
                    if (zd > 160f * rScale && zd < 2800f * rScale) {
                        float step = Math.min(300f * rScale, zd * 0.22f);
                        div.stationPoint.x += (zdx / zd) * step;
                        div.stationPoint.y += (zdy / zd) * step;
                    }
                }
            }
        }
    }

    static boolean isShortRangeStrikePackDivision(DivisionState div, float wScale) {
        if (div == null || div.archetype == null || div.archetype.isCarrierArchetype()
                || div.archetype == DivisionArchetype.SERVICE_GROUP
                || div.archetype == DivisionArchetype.STRIKE_CRUISER_DIVISION
                || div.archetype == DivisionArchetype.CRUISER_DIVISION
                || div.archetype.isBattleshipArchetype()) {
            return false;
        }
        if (div.primaryMissileLoadoutRatio >= 0.65f) return false;
        boolean shortRange = (div.standoffRange > 150f && div.standoffRange <= 660f * wScale)
                || (div.avgEngageRange > 150f && div.avgEngageRange <= 720f * wScale);
        return shortRange
                && (div.archetype.isStrikeArchetype()
                || div.archetype.isFrigateArchetype()
                || div.archetype.isPhaseArchetype()
                || div.isFastFlanker);
    }

    /**
     * Spec 01 C2-INV-32 (Proposal 1): Continuously updates the Division Leader's owned 3-band Engagement Envelope
     * ({@code STRIKE} penetration zone, {@code ENGAGE} main-battery bearing zone, {@code REAR} kite/reload sanctuary),
     * measures {@code zoneEngagedMemberFraction} (what % of able division ships actually have guns bearing on the
     * enemy right now), and drives the hysteretic 100%-commitment / 100%-kite pack-wave cycle for short-range AMB
     * and strike wolfpacks so ships never trickle in 1-by-1.
     */
    public static void updateDivisionEngagementEnvelope(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            float now) {
        if (div == null) return;
        float wScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        List<ShipAPI> alive = div.getAliveMembers();
        if (alive.isEmpty()
                || div.archetype == null
                || div.archetype.isCarrierArchetype()
                || div.archetype == DivisionArchetype.SERVICE_GROUP) {
            div.engagementEnvelopeValid = false;
            div.zoneAbleMemberCount = 0;
            div.zoneBearingMemberCount = 0;
            div.zoneClearLofBearingCount = 0;
            div.zoneEngagedMemberFraction = 0f;
            div.strikePackWaveActive = false;
            div.hasClaimedFiringSector = false;
            return;
        }

        DivisionState enemy = div.targetEnemyDivision;
        Vector2f visEnemy = (enemy != null && enemy.isCombatEffective())
                ? OtcAI.getVisibleCentroidForSide(engine, div.side, enemy)
                : null;
        ShipAPI focus = div.designatedFocusShip;
        boolean focusTrackable = focus != null
                && focus.isAlive()
                && !focus.isHulk()
                && focus.getLocation() != null
                && OtcAI.isShipVisibleToSide(engine, div.side, focus);

        boolean shortRangePack = isShortRangeStrikePackDivision(div, wScale);
        float effEngageOuter = Math.max(360f * wScale,
                (div.avgEngageRange > 240f && div.standoffRange > 240f)
                        ? Math.max(div.standoffRange, div.avgEngageRange * 0.92f)
                        : Math.max(div.standoffRange, div.avgEngageRange));
        float effStrikeOuter = BattlefieldFirepowerEvaluator.resolveEffectiveDivisionStrikeRange(engine, div, enemy);
        if (shortRangePack && div.avgEngageRange > 240f) {
            effStrikeOuter = Math.min(effStrikeOuter, Math.max(270f * wScale, div.avgEngageRange * 0.82f));
        }
        float myMaxR = 65f;
        int ableCount = 0;
        int readyLowFluxCount = 0;
        int highFluxOrReloadCount = 0;
        for (int i = 0, n = alive.size(); i < n; i++) {
            ShipAPI s = alive.get(i);
            if (s == null || DivisionState.isShipUnable(s)) continue;
            if (div.detachedStragglerIds != null && div.detachedStragglerIds.contains(s.getId())) continue;
            ableCount++;
            float sr = DivisionFormationNavigator.resolveEffectiveHullCollisionRadius(s);
            if (sr > myMaxR) myMaxR = sr;
            float fl = s.getFluxLevel();
            boolean ovlOrVent = s.getFluxTracker() != null && s.getFluxTracker().isOverloadedOrVenting();
            if (!ovlOrVent && fl < 0.44f && s.getHullLevel() >= 0.48f) {
                readyLowFluxCount++;
            }
            if (ovlOrVent || fl >= 0.56f || ShipCaptainAI.isSurvivalBreakOffActive(s)) {
                highFluxOrReloadCount++;
            }
        }

        float tgtHullR = 90f;
        if (focusTrackable) {
            tgtHullR = Math.max(60f, DivisionFormationNavigator.resolveEffectiveHullCollisionRadius(focus));
        } else if (enemy != null) {
            List<ShipAPI> eAlive = enemy.getAliveMembers();
            for (int i = 0; i < eAlive.size(); i++) {
                ShipAPI es = eAlive.get(i);
                if (es == null || !OtcAI.isShipVisibleToSide(engine, div.side, es)) continue;
                float er = DivisionFormationNavigator.resolveEffectiveHullCollisionRadius(es);
                if (er > tgtHullR) tgtHullR = er;
            }
        }
        div.zoneTargetHullDepth = tgtHullR * 1.45f;
        div.zoneStrikeInnerRadius = Math.max(185f * wScale, myMaxR + tgtHullR + (shortRangePack ? 65f : 120f));
        div.zoneStrikeOuterRadius = Math.max(div.zoneStrikeInnerRadius + 75f, effStrikeOuter);
        div.zoneEngageInnerRadius = div.zoneStrikeOuterRadius;
        div.zoneEngageOuterRadius = Math.max(div.zoneEngageInnerRadius + 110f, effEngageOuter);
        float enemyReachRef = (enemy != null && enemy.avgEngageRange > 350f) ? enemy.avgEngageRange : 1100f * wScale;
        div.zoneRearSanctuaryRadius = Math.max(div.zoneEngageOuterRadius + 320f * wScale,
                Math.min(1850f * wScale, enemyReachRef * 1.12f + 180f * wScale));

        if (focusTrackable && (shortRangePack
                || div.activeZoneRegime == DivisionModel.DivisionZoneRegime.STRIKE_ENVELOP
                || (enemy != null && enemy.spreadRadius > 480f))) {
            div.zoneTargetAnchor.set(focus.getLocation());
            div.engagementEnvelopeValid = true;
        } else if (visEnemy != null) {
            div.zoneTargetAnchor.set(visEnemy);
            div.engagementEnvelopeValid = true;
        } else {
            div.engagementEnvelopeValid = false;
            div.hasClaimedFiringSector = false;
        }

        // Measure how many able ships currently have direct-fire weapons bearing on a visible enemy hull
        int bearingCount = 0;
        if (div.engagementEnvelopeValid) {
            List<ShipAPI> enemyCandidates = (enemy != null) ? enemy.getAliveMembers() : null;
            for (int i = 0, n = alive.size(); i < n; i++) {
                ShipAPI s = alive.get(i);
                if (s == null || s.getLocation() == null || DivisionState.isShipUnable(s)) continue;
                if (div.detachedStragglerIds != null && div.detachedStragglerIds.contains(s.getId())) continue;
                float ownReach = DivisionShipFlagDispatcher.resolveShipDirectFireReach(s, div);
                float selfPad = DivisionFormationNavigator.resolveEffectiveHullCollisionRadius(s);
                boolean shipBears = false;
                if (focusTrackable) {
                    float dF = DivisionCommanderAI.distance(s.getLocation(), focus.getLocation());
                    if (dF <= ownReach * 1.03f + selfPad + tgtHullR * 0.55f) {
                        shipBears = true;
                    }
                }
                if (!shipBears && enemyCandidates != null) {
                    for (int j = 0, m = enemyCandidates.size(); j < m; j++) {
                        ShipAPI es = enemyCandidates.get(j);
                        if (es == null || es.getLocation() == null || !OtcAI.isShipVisibleToSide(engine, div.side, es)) {
                            continue;
                        }
                        float ePad = DivisionFormationNavigator.resolveEffectiveHullCollisionRadius(es) * 0.55f;
                        if (DivisionCommanderAI.distance(s.getLocation(), es.getLocation()) <= ownReach * 1.03f + selfPad + ePad) {
                            shipBears = true;
                            break;
                        }
                    }
                }
                if (shipBears) {
                    bearingCount++;
                }
            }
        }
        div.zoneAbleMemberCount = ableCount;
        div.zoneBearingMemberCount = bearingCount;
        float clearFactor = Math.max(0f, 1.0f - Math.max(0f, div.friendlyLofOccludedFraction));
        div.zoneClearLofBearingCount = Math.round(bearingCount * clearFactor);
        div.zoneEngagedMemberFraction = (ableCount > 0) ? ((float) bearingCount / (float) ableCount) : 0f;

        // Hysteretic 100%-Commit / 100%-Kite Pack-Wave Cycle for short-range AMB & Strike divisions:
        // Commit ALL ready hulls together into the Strike penetration zone; once >= 50% of the pack builds high flux
        // (or avgFlux >= 54%), kite ALL hulls out together to zoneRearSanctuaryRadius to cool/vent before re-striking!
        if (!shortRangePack || !div.engagementEnvelopeValid || ableCount <= 0) {
            div.strikePackWaveActive = false;
            return;
        }
        float readyFrac = (float) readyLowFluxCount / (float) ableCount;
        float pressuredFrac = (float) highFluxOrReloadCount / (float) ableCount;
        boolean enemyVulnerable = enemy != null
                && (enemy.avgFluxLevel >= 0.58f || enemy.isUnableDivision || enemy.avgHullLevel < 0.45f);
        float stateAge = (div.strikePackWaveStateSince > -50f && now >= div.strikePackWaveStateSince)
                ? (now - div.strikePackWaveStateSince) : 99f;
        if (!div.strikePackWaveActive) {
            boolean cooledForNextWave = (readyFrac >= 0.60f && div.avgFluxLevel <= 0.34f && pressuredFrac <= 0.25f)
                    || (div.strikePackWaveStateSince < -50f && readyFrac >= 0.60f && div.avgFluxLevel < 0.44f)
                    || (enemyVulnerable && readyFrac >= 0.50f && div.avgFluxLevel < 0.46f);
            if (cooledForNextWave && (stateAge >= 2.2f || div.strikePackWaveStateSince < -50f)) {
                div.strikePackWaveActive = true;
                div.strikePackWaveStateSince = now;
            }
        } else {
            boolean waveSpent = (pressuredFrac >= 0.50f || div.avgFluxLevel >= 0.54f)
                    && !OtcAI.isFullAssaultActive(engine, myGroup);
            if (waveSpent && stateAge >= 2.4f) {
                div.strikePackWaveActive = false;
                div.strikePackWaveStateSince = now;
            }
        }
        // Spec 01 C2-INV-32: Keep legacy BFE zone regime fields synchronized with the unified Division Engagement
        // Envelope so Warroom, Flight Recorder, and formation logic read one single source of truth.
        if (div.strikePackWaveActive) {
            if (div.activeZoneRegime != DivisionModel.DivisionZoneRegime.STRIKE_ENVELOP) {
                div.activeZoneRegime = DivisionModel.DivisionZoneRegime.STRIKE_SPEARHEAD;
            }
            div.strikeZoneShipCount = ableCount;
        } else {
            div.activeZoneRegime = DivisionModel.DivisionZoneRegime.DEFENSIVE_SCREEN;
            div.strikeZoneShipCount = 0;
        }
    }

    /**
     * Spec 01 C2-INV-32 (Proposal 1 & Theory 3): Ensures a division committed to {@code ENGAGE} or {@code STRIKE}
     * places {@code >= 75-100%} of its constituent hulls inside its active firing band (compensating for formation
     * rear-slot depth instead of leaving 3-4 wingmen parked 800u outside gun range), and projects short-range AMB
     * wolfpacks cleanly out to {@code zoneRearSanctuaryRadius} during their synchronized kite/reload phase.
     */
    static void enforceWholeDivisionZoneCommitment(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            DivisionState enemy,
            boolean enemyTrackable,
            boolean fullAssault,
            float now) {
        if (div == null || !enemyTrackable || !div.engagementEnvelopeValid || div.stationPoint == null) return;
        if (div.isUnderAnyPlayerCommandOrder()) return;
        if (myGroup != null && myGroup.authority == OtcAuthority.POSITIVE_CONTROL) return;
        if (div.archetype == null || div.archetype.isCarrierArchetype() || div.archetype == DivisionArchetype.SERVICE_GROUP) {
            return;
        }
        DivisionIntentType intent = div.currentIntent;
        if (intent == null || intent.isWithdrawalOrBreakout()
                || intent == DivisionIntentType.HOLD_IN_RESERVE
                || intent == DivisionIntentType.TAKE_AND_HOLD
                || intent == DivisionIntentType.TAKE_SCREENING_STATION
                || intent == DivisionIntentType.REINFORCE_DIVISION
                || intent == DivisionIntentType.MARSHAL_FOR_STRIKE
                || intent == DivisionIntentType.CLOSE_UP) {
            return;
        }
        if (div.wolfpackLureRole || div.isRefusedWingScreen) return;
        if (DivisionCommanderAI.resolveActiveMission(div, now) == DivisionMissionType.STANDOFF_ENGAGEMENT
                || DivisionCommanderAI.resolveActiveMission(div, now) == DivisionMissionType.SCOUTING) {
            return;
        }

        float wScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        Vector2f anchor = div.zoneTargetAnchor;
        float sdx = div.stationPoint.x - anchor.x;
        float sdy = div.stationPoint.y - anchor.y;
        float stDist = (float) Math.sqrt(sdx * sdx + sdy * sdy);
        if (stDist < 1f) {
            sdx = (div.centroid != null) ? (div.centroid.x - anchor.x) : 0f;
            sdy = (div.centroid != null) ? (div.centroid.y - anchor.y) : -1f;
            stDist = Math.max(1f, (float) Math.sqrt(sdx * sdx + sdy * sdy));
        }
        float ux = sdx / stDist;
        float uy = sdy / stDist;

        // 1. Short-range AMB / Strike pack synchronized kite-out phase: pull the entire pack to REAR sanctuary together
        boolean shortRangePack = isShortRangeStrikePackDivision(div, wScale);
        if (shortRangePack && !fullAssault && !div.strikePackWaveActive
                && (intent == DivisionIntentType.TOT_ALPHA_STRIKE
                || intent == DivisionIntentType.CLOSE_AND_ENGAGE
                || intent == DivisionIntentType.TRADE_SPACE_FOR_TIME
                || intent == DivisionIntentType.WORK_FLANK)) {
            float kiteR = div.zoneRearSanctuaryRadius;
            if (stDist < kiteR) {
                div.stationPoint.set(anchor.x + ux * kiteR, anchor.y + uy * kiteR);
            }
            return;
        }

        // 2. Active Strike or Engage commitment: guarantee 75-100% of division slots sit inside weapon reach!
        boolean strikeCommit = (shortRangePack && div.strikePackWaveActive)
                || intent == DivisionIntentType.TOT_ALPHA_STRIKE
                || intent == DivisionIntentType.PRESS_HOME
                || div.activeZoneRegime == DivisionModel.DivisionZoneRegime.STRIKE_ENVELOP
                || div.activeZoneRegime == DivisionModel.DivisionZoneRegime.STRIKE_SPEARHEAD;
        boolean overmatchEngage = div.localForceRatio >= 1.45f && div.avgFluxLevel < 0.46f;
        if (!strikeCommit && !overmatchEngage && div.zoneEngagedMemberFraction >= 0.72f) {
            return;
        }
        if (div.avgFluxLevel >= 0.56f || (div.crossfireCordonIndex >= 0.45f && div.localForceRatio < 1.25f)) {
            return;
        }

        int nAlive = Math.max(1, div.zoneAbleMemberCount);
        DivisionFormation fm = (div.activeFormation != null) ? div.activeFormation : DivisionFormation.LINE_ABREAST;
        float spacing = Math.max(160f, DivisionAutoFormer.resolvePhysicsAwareStationSpacing(div));
        float rearDepth = 0f;
        if (fm != DivisionFormation.REVERSE_SEMICIRCLE && fm != DivisionFormation.NONE) {
            for (int k = 0; k < nAlive; k++) {
                float[] loc = DivisionFormationNavigator.computeLocalFormationOffset(div, fm, k, nAlive, spacing);
                if (-loc[1] > rearDepth) {
                    rearDepth = -loc[1];
                }
            }
        }
        float desiredMaxStationR;
        if (strikeCommit) {
            if (fm == DivisionFormation.REVERSE_SEMICIRCLE
                    && div.activeZoneRegime == DivisionModel.DivisionZoneRegime.STRIKE_ENVELOP) {
                desiredMaxStationR = DivisionFormationNavigator.computeReverseSemicircleArcRadius(div, nAlive, spacing);
            } else {
                desiredMaxStationR = Math.max(div.zoneStrikeInnerRadius,
                        div.zoneStrikeOuterRadius - Math.min(180f * wScale, rearDepth * 0.65f));
            }
        } else {
            // Pull station inward enough that the rear/wing slots of the division ALSO clear into the ENGAGE gun band!
            float bandFrac = overmatchEngage ? 0.78f : 0.88f;
            desiredMaxStationR = Math.max(div.zoneEngageInnerRadius,
                    div.zoneEngageOuterRadius * bandFrac - Math.min(340f * wScale, rearDepth * 0.75f));
        }

        if (stDist > desiredMaxStationR) {
            // If still executing a wide out-of-contact flank route waypoint, wait until past the waypoint
            if (intent == DivisionIntentType.WORK_FLANK && div.hasRouteWaypoint) {
                return;
            }
            div.stationPoint.set(anchor.x + ux * desiredMaxStationR, anchor.y + uy * desiredMaxStationR);
        }
    }

    /**
     * Spec 01 C2-INV-24, C2-INV-32 & C2-INV-35: Division-Leader-owned Peer Firing-Lane Sector Negotiation, Proactive
     * Line-of-Fire Unmasking and Frontage Negotiation across all OTC authorities.
     *
     * <p>Each Division Leader publishes its claimed angular firing wedge
     * ({@code [claimedSectorBearingDeg +- claimedSectorHalfSpanDeg, Inner..Outer]}) around its target cluster. Under
     * Positive Control the OTC geometry is kept and only a measured friendly-LOF shadow is nudged clear. Under the other
     * authorities (C2-INV-35) a division whose intended bearing overlaps the wedge of a peer it yields to — at ANY radial
     * depth — or sits behind a friendly that will not move, extends the line to the nearest free TSFC-valid bearing
     * around the target instead of stacking in depth; with no frontage left it marks the target saturated and seeks
     * work elsewhere.
     */
    /**
     * Spec 01 C2-INV-36/37: updates and returns the lowest-threat FoW-visible bearing around {@code enemy} at
     * {@code band} (costed by {@code (threat + 1) * (1 + arc / 180)}, 30 deg candidates, 3 s refresh with 0.85x
     * hysteresis). Uses {@code CombatPhysicsProfile.fastCosDeg}/{@code fastSinDeg} (zero {@code java.lang.Math}
     * transcendentals) so both unified frontage negotiation and standalone uncontested/exempt strike runs share one
     * quiet-side computation.
     */
    static float updateAndResolveStrikeQuietSideBearing(
            CombatEngineAPI engine,
            DivisionState div,
            DivisionState enemy,
            Vector2f ePos,
            float band,
            float now) {
        if (engine == null || div == null || enemy == null || ePos == null || div.centroid == null) {
            return Float.NaN;
        }
        float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        float liveDeg = CombatPhysicsProfile.fastAtan2Deg(div.centroid.y - ePos.y, div.centroid.x - ePos.x);
        boolean sameTarget = enemy.id != null && enemy.id.equals(div.strikeQuietSideTargetId);
        if (!sameTarget || now - div.strikeQuietSideTime >= 3.0f || now < div.strikeQuietSideTime) {
            float halfW = (engine.getMapWidth() > 2000f) ? engine.getMapWidth() * 0.5f : 9000f;
            float halfH = (engine.getMapHeight() > 2000f) ? engine.getMapHeight() * 0.5f : 9000f;
            float bestDeg = liveDeg;
            float bestCost = Float.MAX_VALUE;
            float prevCost = Float.MAX_VALUE;
            for (int k = 0; k <= 12; k++) {
                boolean prevCandidate = (k == 12);
                if (prevCandidate && !sameTarget) break;
                float cand = prevCandidate ? div.strikeQuietSideBearingDeg : (liveDeg + k * 30f);
                float px = ePos.x + CombatPhysicsProfile.fastCosDeg(cand) * band;
                float py = ePos.y + CombatPhysicsProfile.fastSinDeg(cand) * band;
                if (Math.abs(px) > halfW - 500f || Math.abs(py) > halfH - 500f) continue;
                float arc = Math.abs(strikeAngleDiffDeg(liveDeg, cand));
                float threat = sampleFrontageThreatAt(engine, div.side, px, py, rScale);
                float cost = (threat + 1f) * (1f + arc / 180f);
                if (prevCandidate) {
                    prevCost = cost;
                } else if (cost < bestCost) {
                    bestCost = cost;
                    bestDeg = cand;
                }
            }
            if (sameTarget && prevCost < Float.MAX_VALUE && bestCost >= prevCost * 0.85f) {
                bestDeg = div.strikeQuietSideBearingDeg;
            }
            div.strikeQuietSideTargetId = enemy.id;
            div.strikeQuietSideBearingDeg = normalizeSignedDeg(bestDeg);
            div.strikeQuietSideTime = now;
        }
        return div.strikeQuietSideBearingDeg;
    }

    private static void applyStrikeQuietSideStationFromBearing(
            DivisionState div,
            DivisionState enemy,
            Vector2f ePos,
            float band,
            float liveDeg,
            float rScale,
            float quietDeg) {
        float diff = strikeAngleDiffDeg(liveDeg, quietDeg);
        float stationDeg;
        float stationR;
        if (Math.abs(diff) > 50f) {
            stationDeg = normalizeSignedDeg(liveDeg + Math.signum(diff) * 50f);
            stationR = Math.max(enemy.avgEngageRange * 1.1f, band + 350f * rScale);
        } else {
            stationDeg = quietDeg;
            stationR = band;
        }
        div.stationPoint.set(
                ePos.x + CombatPhysicsProfile.fastCosDeg(stationDeg) * stationR,
                ePos.y + CombatPhysicsProfile.fastSinDeg(stationDeg) * stationR);
    }

    /**
     * Spec 01 C2-INV-36: a strike run approaches along the bearing around its target where the FoW-visible bearing
     * threat at the strike band is lowest, costed by the arc to sail ({@code threat x (1 + arc / 180)}, 30 deg
     * candidates, re-chosen every 3 s with hysteresis). More than 50 deg from that bearing, the station works around
     * outside the target's reach in steps of at most 50 deg; within it, the station dives to the strike band.
     */
    private static boolean applyStrikeQuietSideStation(
            CombatEngineAPI engine,
            DivisionState div,
            DivisionState enemy,
            Vector2f ePos,
            float band,
            float now) {
        float quiet = updateAndResolveStrikeQuietSideBearing(engine, div, enemy, ePos, band, now);
        if (Float.isNaN(quiet)) return false;
        float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        float liveDeg = CombatPhysicsProfile.fastAtan2Deg(div.centroid.y - ePos.y, div.centroid.x - ePos.x);
        applyStrikeQuietSideStationFromBearing(div, enemy, ePos, band, liveDeg, rScale, quiet);
        return true;
    }

    private static float strikeAngleDiffDeg(float fromDeg, float toDeg) {
        float d = (toDeg - fromDeg) % 360f;
        if (d > 180f) d -= 360f;
        if (d < -180f) d += 360f;
        return d;
    }

    public static void negotiatePeerFiringLanesAndUnmaskLof(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            DivisionState enemy,
            boolean enemyTrackable,
            boolean fullAssault,
            float now) {
        if (div == null) return;
        div.hasClaimedFiringSector = false;
        if (myGroup == null || myGroup.divisions == null || !enemyTrackable || enemy == null
                || div.centroid == null || div.stationPoint == null || div.isUnderAnyPlayerCommandOrder()) {
            div.frontageSlotActive = false;
            div.frontageContested = false;
            div.frontageWalkDirSign = 0;
            return;
        }
        if (div.archetype == null
                || div.archetype.isCarrierArchetype()
                || div.archetype == DivisionArchetype.SERVICE_GROUP
                || div.currentIntent == null
                || div.currentIntent == DivisionIntentType.TAKE_SCREENING_STATION
                || div.currentIntent == DivisionIntentType.REINFORCE_DIVISION
                || div.currentIntent == DivisionIntentType.HOLD_IN_RESERVE
                || div.currentIntent == DivisionIntentType.TAKE_AND_HOLD
                || div.currentIntent == DivisionIntentType.CLOSE_UP
                || div.currentIntent.isWithdrawalOrBreakout()) {
            div.frontageSlotActive = false;
            div.frontageContested = false;
            div.frontageWalkDirSign = 0;
            return;
        }

        float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        Vector2f ePos = div.engagementEnvelopeValid
                ? div.zoneTargetAnchor
                : OtcAI.getVisibleCentroidForSide(engine, div.side, enemy);
        if (ePos == null) {
            div.frontageSlotActive = false;
            div.frontageContested = false;
            div.frontageWalkDirSign = 0;
            return;
        }

        float vx = div.centroid.x - ePos.x;
        float vy = div.centroid.y - ePos.y;
        float myDist = (float) Math.sqrt(vx * vx + vy * vy);
        if (myDist < 140f || myDist > 3000f * rScale) {
            div.frontageSlotActive = false;
            div.frontageContested = false;
            div.frontageWalkDirSign = 0;
            return;
        }
        float myLiveAng = CombatPhysicsProfile.fastAtan2Deg(vy, vx);

        float stDx = div.stationPoint.x - ePos.x;
        float stDy = div.stationPoint.y - ePos.y;
        float stR = (float) Math.sqrt(stDx * stDx + stDy * stDy);
        float curSectorAng = (stR > 120f) ? CombatPhysicsProfile.fastAtan2Deg(stDy, stDx) : myLiveAng;
        float effBandR = Math.max(320f * rScale, stR > 120f ? stR : myDist);
        float halfSpanDeg = Math.max(14.0f, Math.min(34.0f,
                CombatPhysicsProfile.fastAtan2Deg(Math.max(150f, div.spreadRadius * 0.58f + div.stationSpacing * 0.35f), effBandR)));

        div.hasClaimedFiringSector = true;
        div.claimedSectorTargetPos.set(ePos);
        div.claimedSectorBearingDeg = curSectorAng;
        div.claimedSectorHalfSpanDeg = halfSpanDeg;
        div.claimedSectorInnerRadius = div.engagementEnvelopeValid ? div.zoneStrikeInnerRadius : Math.max(280f, effBandR * 0.65f);
        div.claimedSectorOuterRadius = div.engagementEnvelopeValid ? div.zoneEngageOuterRadius : Math.max(500f, effBandR * 1.15f);
        div.claimedSectorStationPoint.set(div.stationPoint);

        if (fullAssault || div.primaryMissileLoadoutRatio >= 0.75f) {
            div.frontageSlotActive = false;
            div.frontageContested = false;
            div.frontageWalkDirSign = 0;
            return;
        }

        if (myGroup.authority == OtcAuthority.POSITIVE_CONTROL) {
            // Positive Control preserves the OTC's exact geometry: only a measured friendly-LOF shadow is nudged clear.
            div.frontageSlotActive = false;
            div.frontageContested = false;
            div.frontageWalkDirSign = 0;
            boolean measuredLofShadow = div.friendlyLofOccludedFraction >= 0.30f
                    && (div.inRangeFirepowerScore > 0f || myDist <= div.claimedSectorOuterRadius * 1.25f);
            if (measuredLofShadow && stR > 180f) {
                float stepSign = resolveLofUnmaskSign(div);
                float lofWeight = Math.max(0.50f, Math.min(1.0f, div.friendlyLofOccludedFraction * 1.45f));
                float shiftDeg = 11f * lofWeight * stepSign;
                curSectorAng = normalizeSignedDeg(curSectorAng + shiftDeg);
                div.stationPoint.set(
                        ePos.x + CombatPhysicsProfile.fastCosDeg(curSectorAng) * stR,
                        ePos.y + CombatPhysicsProfile.fastSinDeg(curSectorAng) * stR);
                div.claimedSectorBearingDeg = curSectorAng;
                div.claimedSectorStationPoint.set(div.stationPoint);
                div.fireSectorDeconflictDeg = shiftDeg;
            }
            return;
        }

        DivisionIntentType intent = div.currentIntent;
        if (intent == DivisionIntentType.TRADE_SPACE_FOR_TIME
                || intent == DivisionIntentType.FEIGNED_RETREAT
                || intent == DivisionIntentType.GIVE_GENERAL_CHASE) {
            div.frontageSlotActive = false;
            div.frontageContested = false;
            div.frontageWalkDirSign = 0;
            return;
        }
        boolean diveApproach = false;
        if (stR < 200f) {
            // A strike/press dive puts its station on the target itself: negotiate the approach bearing instead, at the
            // strike radius, so a dive never comes in down a heavier division's line of fire.
            if (intent != DivisionIntentType.TOT_ALPHA_STRIKE && intent != DivisionIntentType.PRESS_HOME
                    && intent != DivisionIntentType.CLOSE_AND_ENGAGE && intent != DivisionIntentType.WORK_FLANK) {
                div.frontageSlotActive = false;
                div.frontageContested = false;
                return;
            }
            diveApproach = true;
            stR = Math.max(350f * rScale, div.engagementEnvelopeValid ? div.zoneStrikeOuterRadius : 450f * rScale);
            curSectorAng = myLiveAng;
            halfSpanDeg = Math.max(14.0f, Math.min(34.0f,
                    CombatPhysicsProfile.fastAtan2Deg(Math.max(150f, div.spreadRadius * 0.58f + div.stationSpacing * 0.35f), stR)));
            div.claimedSectorBearingDeg = curSectorAng;
            div.claimedSectorHalfSpanDeg = halfSpanDeg;
            div.claimedSectorStationPoint.set(
                    ePos.x + CombatPhysicsProfile.fastCosDeg(curSectorAng) * stR,
                    ePos.y + CombatPhysicsProfile.fastSinDeg(curSectorAng) * stR);
        }
        negotiateDivisionFrontage(engine, div, myGroup, enemy, ePos, stR, curSectorAng, halfSpanDeg, myLiveAng, myDist, rScale,
                diveApproach, now);
    }

    private static float resolveLofUnmaskSign(DivisionState div) {
        if (Math.abs(div.friendlyLofUnmaskSign) > 0.5f) return Math.signum(div.friendlyLofUnmaskSign);
        if (div.consentedWingSide != 0) return -div.consentedWingSide;
        return (div.divisionNumber % 2 == 0) ? 1f : -1f;
    }

    private static boolean isFrontageBearingFree(float bearingDeg, int ivCount, float margin) {
        for (int k = 0; k < ivCount; k++) {
            if (Math.abs(normalizeSignedDeg(bearingDeg - FRONTAGE_IV_CENTER[k])) < FRONTAGE_IV_HALF[k] + margin) {
                return false;
            }
        }
        return true;
    }

    /**
     * Spec 01 C2-INV-35: bearing-resolved FoW-visible enemy threat DPS able to bear on {@code (x, y)}. Lower than the
     * friendly front's threat means the enemy's guns are trained elsewhere: that is the envelopment payoff.
     */
    static float sampleFrontageThreatAt(CombatEngineAPI engine, int side, float x, float y, float rScale) {
        if (engine == null) return 0f;
        List<ShipAPI> ships = engine.getShips();
        if (ships == null) return 0f;
        int enemyOwner = (side == 0) ? 1 : 0;
        float reach = 2600f * rScale;
        float reachSq = reach * reach;
        float sum = 0f;
        for (int i = 0, n = ships.size(); i < n; i++) {
            ShipAPI s = ships.get(i);
            if (s == null || s.getOwner() != enemyOwner || !s.isAlive() || s.isHulk() || s.isFighter()) continue;
            Vector2f loc = s.getLocation();
            if (loc == null) continue;
            float dx = loc.x - x;
            float dy = loc.y - y;
            if (dx * dx + dy * dy > reachSq) continue;
            if (!OtcAI.isShipVisibleToSide(engine, side, s)) continue;
            sum += BattlefieldFirepowerEvaluator.sampleBearingThreatDpsAtPoint(
                    s, BattlefieldFirepowerEvaluator.getShipRose(s), x, y);
        }
        return sum;
    }

    /** Spec 01 C2-INV-35: true while {@code div} has marked {@code target} frontage-saturated (12 s window). */
    static boolean isFrontageSaturatedTarget(CombatEngineAPI engine, DivisionState div, DivisionState target) {
        if (div == null || target == null || target.id == null || div.frontageSaturatedTargetId == null) return false;
        float t = (engine != null) ? engine.getTotalElapsedTime(false) : 0f;
        return t < div.frontageSaturatedUntil && div.frontageSaturatedTargetId.equals(target.id);
    }

    static void negotiateDivisionFrontage(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            DivisionState enemy,
            Vector2f ePos,
            float stR,
            float baseAng,
            float halfSpanDeg,
            float myLiveAng,
            float myDist,
            float rScale,
            boolean diveApproach,
            float now) {
        int myPrio = computeDivisionDeconflictPriority(div);
        String myId = div.id != null ? div.id : "";
        String tgtId = enemy.id != null ? enemy.id : enemy.displayName;
        boolean sameTargetSlot = div.frontageSlotActive && tgtId != null && tgtId.equals(div.frontageSlotTargetId);
        boolean dressedBattleline = myGroup.authority == OtcAuthority.COMMAND_BY_DIRECTION
                && myGroup.activeOperationalGeometry == DivisionModel.OtcOperationalGeometry.DRESSED_BATTLELINE
                && div.hasFleetFormationOffset;
        float gapDeg = Math.max(4f, Math.min(12f, (180f * rScale / Math.max(300f, stR)) * RAD_TO_DEG));
        float clusterR = 1550f * rScale;

        // 1. Occupied bearings around this target: wedges of peers we yield to (at ANY radial depth) and friendlies
        //    physically inside our line of fire that will not negotiate themselves out of it.
        int ivCount = 0;
        for (int i = 0, n = myGroup.divisions.size(); i < n && ivCount < FRONTAGE_MAX_INTERVALS; i++) {
            DivisionState ally = myGroup.divisions.get(i);
            if (ally == null || ally == div || !ally.isCombatEffective() || ally.centroid == null) continue;
            if (ally.archetype == null || ally.archetype.isCarrierArchetype() || ally.archetype == DivisionArchetype.SERVICE_GROUP) {
                continue;
            }
            boolean allyNegotiates = ally.hasClaimedFiringSector
                    && ally.primaryMissileLoadoutRatio < 0.75f
                    && ally.currentIntent != null
                    && !ally.currentIntent.isWithdrawalOrBreakout();
            boolean sameCluster = allyNegotiates && DivisionCommanderAI.distance(ePos, ally.claimedSectorTargetPos) <= clusterR;
            int allyPrio = computeDivisionDeconflictPriority(ally);
            boolean iYield;
            if (myPrio != allyPrio) {
                iYield = myPrio < allyPrio;
            } else {
                String allyId = ally.id != null ? ally.id : "";
                iYield = myId.compareTo(allyId) > 0;
            }
            if (sameCluster) {
                if (!iYield) continue; // the peer yields to us and negotiates around our claim
                Vector2f ref = (ally.claimedSectorStationPoint.x != 0f || ally.claimedSectorStationPoint.y != 0f)
                        ? ally.claimedSectorStationPoint
                        : (ally.stationPoint != null ? ally.stationPoint : ally.centroid);
                float ax = ref.x - ePos.x;
                float ay = ref.y - ePos.y;
                float rA = (float) Math.sqrt(ax * ax + ay * ay);
                if (rA < 110f || rA > 3000f * rScale) continue;
                float wA = Math.max(150f, ally.spreadRadius * 0.58f + ally.stationSpacing * 0.35f);
                float halfA = Math.max(8f, Math.min(34f, CombatPhysicsProfile.fastAtan2Deg(wA, Math.max(320f * rScale, rA))));
                float claimAng = CombatPhysicsProfile.fastAtan2Deg(ay, ax);
                float lx = ally.centroid.x - ePos.x;
                float ly = ally.centroid.y - ePos.y;
                float rL = (float) Math.sqrt(lx * lx + ly * ly);
                float liveAng = (rL >= 110f) ? CombatPhysicsProfile.fastAtan2Deg(ly, lx) : claimAng;
                // Spec 01 C2-INV-35 (Wave 3.0): DRESSED_BATTLELINE skips peer conflict ONLY when peers are genuinely
                // angularly separated around the target (never merely radially stacked down the same firing bearing).
                if (dressedBattleline && ally.hasFleetFormationOffset && div.friendlyLofOccludedFraction < 0.30f) {
                    float minLaneSepDeg = halfA + halfSpanDeg + gapDeg * 0.5f;
                    float liveAngSep = Math.abs(normalizeSignedDeg(myLiveAng - liveAng));
                    float claimAngSep = Math.abs(normalizeSignedDeg(baseAng - claimAng));
                    if (liveAngSep >= minLaneSepDeg
                            && claimAngSep >= minLaneSepDeg
                            && DivisionCommanderAI.distance(div.centroid, ally.centroid) >= Math.max(640f * rScale, (div.spreadRadius + ally.spreadRadius) * 0.72f)) {
                        continue;
                    }
                }
                FRONTAGE_IV_CENTER[ivCount] = claimAng;
                FRONTAGE_IV_HALF[ivCount] = halfA + halfSpanDeg + gapDeg;
                ivCount++;
                // Its hulls occupy their live bearing until they reach the claimed one: never slot onto them.
                if (ivCount < FRONTAGE_MAX_INTERVALS && rL >= 110f && rL <= 2400f * rScale) {
                    if (Math.abs(normalizeSignedDeg(liveAng - claimAng)) > 6f) {
                        float halfL = Math.max(8f, Math.min(34f, CombatPhysicsProfile.fastAtan2Deg(wA, Math.max(320f * rScale, rL))));
                        FRONTAGE_IV_CENTER[ivCount] = liveAng;
                        FRONTAGE_IV_HALF[ivCount] = halfL + halfSpanDeg + gapDeg;
                        ivCount++;
                    }
                }
            } else {
                // Physical obstacle: closer to the target than our station, so it masks our guns along its bearing.
                if (allyNegotiates && !iYield && DivisionCommanderAI.distance(ePos, ally.claimedSectorTargetPos) <= clusterR * 1.4f) continue;
                float ax = ally.centroid.x - ePos.x;
                float ay = ally.centroid.y - ePos.y;
                float rA = (float) Math.sqrt(ax * ax + ay * ay);
                if (rA < 110f || rA > 2900f * rScale || rA >= stR - 95f) continue;
                float coneDeg = Math.max(12f, Math.min(28f,
                        CombatPhysicsProfile.fastAtan2Deg(Math.max(140f, ally.spreadRadius * 0.62f + 95f), rA)));
                FRONTAGE_IV_CENTER[ivCount] = CombatPhysicsProfile.fastAtan2Deg(ay, ax);
                FRONTAGE_IV_HALF[ivCount] = coneDeg + gapDeg * 0.5f;
                ivCount++;
            }
        }

        // Track last contested tick so a 1-tick ivCount flicker to 0 decays smoothly over 2.0 s instead of snapping.
        boolean contested = ivCount > 0;
        if (contested) {
            div.frontageLastContestedTime = now;
        }
        div.frontageContested = contested;
        boolean recentlyContested = contested
                || (div.frontageLastContestedTime > -50f && (now - div.frontageLastContestedTime) <= 2.0f);

        // Unified bearing hints: feed TOT_ALPHA_STRIKE quiet-side bearing and fresh BFE Convergence bearing hint
        // directly into frontage negotiation as preferred bearing seed / tie-breaker so they never fight each other.
        boolean hasQuietSideHint = false;
        float quietSideDeg = baseAng;
        if (div.currentIntent == DivisionIntentType.TOT_ALPHA_STRIKE && !diveApproach) {
            float q = updateAndResolveStrikeQuietSideBearing(engine, div, enemy, ePos, stR, now);
            if (!Float.isNaN(q)) {
                hasQuietSideHint = true;
                quietSideDeg = normalizeSignedDeg(q);
            }
        }
        boolean hasConvHint = BattlefieldFirepowerEvaluator.isDivisionUnderConvergence(myGroup, div)
                && tgtId != null
                && tgtId.equals(div.preferredConvergenceBearingTargetId)
                && (now - div.preferredConvergenceBearingTime) <= 1.5f
                && now >= div.preferredConvergenceBearingTime;
        float prefAng = hasQuietSideHint
                ? quietSideDeg
                : (hasConvHint ? normalizeSignedDeg(div.preferredConvergenceBearingDeg) : baseAng);

        // Standalone uncontested quiet-side fallback when no peer or recent frontage hold is active.
        if (!recentlyContested && hasQuietSideHint) {
            applyStrikeQuietSideStationFromBearing(div, enemy, ePos, stR, myLiveAng, rScale, quietSideDeg);
            div.claimedSectorBearingDeg = CombatPhysicsProfile.fastAtan2Deg(
                    div.stationPoint.y - ePos.y, div.stationPoint.x - ePos.x);
            div.claimedSectorStationPoint.set(div.stationPoint);
            div.fireSectorDeconflictDeg = normalizeSignedDeg(div.claimedSectorBearingDeg - baseAng);
            div.frontageSlotActive = false;
            div.frontageWalkDirSign = 0;
            div.frontageSaturationCandidateId = null;
            return;
        }

        // 2. Desired bearing: the preferred bearing if free (an existing slot holds until clear by 6 deg), nudged
        //    off a measured friendly-LOF shadow; otherwise the nearest free TSFC-valid bearing.
        boolean prefFree = isFrontageBearingFree(prefAng, ivCount, sameTargetSlot ? 6f : 0f);
        boolean heldValid = recentlyContested && tgtId != null && tgtId.equals(div.frontageHeldTargetId)
                && now - div.frontageHeldTime <= 2.0f && div.frontageHeldRadius > 1f;
        float heldAngPrev = heldValid ? div.frontageHeldBearingDeg : prefAng;
        float searchAnchorAng = heldValid ? heldAngPrev : prefAng;

        // 3. Friendly front bearing (from the target toward our fleet) and the TSFC maximum envelopment wrap.
        float psi;
        if (myGroup.fleetCentroid != null && DivisionCommanderAI.distance(myGroup.fleetCentroid, ePos) > 300f) {
            psi = CombatPhysicsProfile.fastAtan2Deg(myGroup.fleetCentroid.y - ePos.y, myGroup.fleetCentroid.x - ePos.x);
        } else if (myGroup.battleZoneAxisInitialized) {
            psi = CombatPhysicsProfile.fastAtan2Deg(-myGroup.battleZoneAxisY, -myGroup.battleZoneAxisX);
        } else {
            psi = myLiveAng;
        }
        float maxWrap;
        if (div.archetype.isHeavyLineArchetype()) {
            maxWrap = 50f;
        } else if (div.archetype.isCruiserArchetype()) {
            maxWrap = 70f;
        } else if (div.archetype.isDestroyerArchetype()) {
            maxWrap = 100f;
        } else {
            maxWrap = 130f;
        }
        if (div.isFastFlanker) maxWrap = Math.max(maxWrap, 130f);
        float myEffSpeed = (div.weightedTimeSpeed > 1f) ? div.weightedTimeSpeed : div.avgMaxSpeed;
        float enemyEffSpeed = (enemy.weightedTimeSpeed > 1f) ? enemy.weightedTimeSpeed : enemy.avgMaxSpeed;
        float speedRatio = myEffSpeed / Math.max(30f, enemyEffSpeed);
        maxWrap += 25f * Math.max(-0.6f, Math.min(1.0f, speedRatio - 1.0f));
        if (enemy.engagementLevel >= 0.30f) maxWrap += 20f;
        if (div.localForceRatio >= 1.20f) {
            maxWrap += 10f;
        } else if (div.localForceRatio < 0.70f) {
            maxWrap -= 15f;
        }
        maxWrap = Math.max(35f, Math.min(165f, maxWrap));
        float prefWrap = Math.abs(normalizeSignedDeg(prefAng - psi));
        float effMaxWrap = Math.max(maxWrap, prefWrap + 8f);
        float speed = Math.max(30f, myEffSpeed);

        float desiredAng = prefAng;
        boolean forceMove = false;
        boolean slotTaken = false;
        float slotThreatRatio = 1f;
        int slotSide = 0;
        if (prefFree) {
            div.frontageSaturationCandidateId = null;
            boolean measuredLofShadow = div.friendlyLofOccludedFraction >= 0.30f
                    && (div.inRangeFirepowerScore > 0f || myDist <= div.claimedSectorOuterRadius * 1.25f);
            if (measuredLofShadow) {
                float shiftDeg = 18f * Math.max(0.55f, Math.min(1.0f, div.friendlyLofOccludedFraction * 1.60f))
                        * resolveLofUnmaskSign(div);
                desiredAng = normalizeSignedDeg(prefAng + shiftDeg);
                forceMove = true;
            }
        } else {
            // 4. Extend the line: evaluate held bearing (if still free) plus nearest free, TSFC-valid bearing on
            //    each side. Anchor cost/hysteresis to searchAnchorAng (frontageHeldBearingDeg when held) and enforce
            //    a 4.0 s port<->starboard side-switch dwell unless the current side has no TSFC-valid candidate.
            float threatRef = sampleFrontageThreatAt(engine, div.side,
                    ePos.x + CombatPhysicsProfile.fastCosDeg(prefAng) * stR,
                    ePos.y + CombatPhysicsProfile.fastSinDeg(prefAng) * stR, rScale);
            // TSFC acceptance: a division with local overmatch accepts more incoming fire for a bearing on which its
            // guns actually bear (a masked bearing contributes nothing); an outmatched one only steps into less.
            float threatCap = 1.6f + 1.4f * Math.max(0f, Math.min(1f, (div.localForceRatio - 0.80f) / 0.70f));
            int currentSlotSide = 0;
            if (sameTargetSlot && div.frontageSlotSide != 0) {
                currentSlotSide = div.frontageSlotSide;
            } else if (heldValid) {
                float heldWrap = normalizeSignedDeg(heldAngPrev - psi);
                if (Math.abs(heldWrap) > 3f) {
                    currentSlotSide = (heldWrap < 0f) ? -1 : 1;
                }
            }
            boolean sideSwitchDwellActive = currentSlotSide != 0
                    && div.frontageLastSideSwitchTime > -50f
                    && (now - div.frontageLastSideSwitchTime) < 4.0f;
            boolean hasBearingHint = hasQuietSideHint || hasConvHint;

            float bestSameCost = Float.MAX_VALUE;
            float bestSameAng = desiredAng;
            float bestSameThreatRatio = 1f;
            int bestSameSide = 0;

            float bestAnyCost = Float.MAX_VALUE;
            float bestAnyAng = desiredAng;
            float bestAnyThreatRatio = 1f;
            int bestAnySide = 0;

            boolean heldStillFree = heldValid
                    && isFrontageBearingFree(heldAngPrev, ivCount, 0f)
                    && Math.abs(normalizeSignedDeg(heldAngPrev - psi)) <= effMaxWrap + 10f;
            if (heldStillFree) {
                float ang = heldAngPrev;
                float wrap = normalizeSignedDeg(ang - psi);
                float cosA = CombatPhysicsProfile.fastCosDeg(ang);
                float sinA = CombatPhysicsProfile.fastSinDeg(ang);
                FRONTAGE_CAND_SCRATCH.set(ePos.x + cosA * stR, ePos.y + sinA * stR);
                float clearance = BattlefieldFirepowerEvaluator.computeDirectionalBoundaryClearance(
                        engine, FRONTAGE_CAND_SCRATCH, cosA, sinA, 120f);
                if (clearance >= 420f
                        && BattlefieldFirepowerEvaluator.computeEnemySpawnCorridorDanger(myGroup, FRONTAGE_CAND_SCRATCH) < 0.30f) {
                    float threat = sampleFrontageThreatAt(engine, div.side, FRONTAGE_CAND_SCRATCH.x, FRONTAGE_CAND_SCRATCH.y, rScale);
                    if (threat <= threatRef * threatCap + 40f) {
                        float threatRatio = (threat + 30f) / (threatRef + 30f);
                        float cost = 26f * Math.max(-1.0f, Math.min(1.6f, threatRatio - 1.0f))
                                + Math.abs(normalizeSignedDeg(ang - myLiveAng)) * DEG_TO_RAD * stR / speed
                                - 6f;
                        int sideLabel = (wrap < 0f) ? -1 : 1;
                        if (div.consentedWingSide != 0 && sideLabel == div.consentedWingSide) cost -= 8f;
                        if (currentSlotSide != 0 && sideLabel == currentSlotSide) cost -= 14f;
                        if (hasBearingHint) {
                            float hintDiff = Math.abs(normalizeSignedDeg(ang - prefAng));
                            if (hintDiff <= 45f) cost -= (45f - hintDiff) * 0.22f;
                        }
                        if (clearance < 900f) cost += 10f;
                        if (cost < bestAnyCost) {
                            bestAnyCost = cost;
                            bestAnyAng = ang;
                            bestAnyThreatRatio = threatRatio;
                            bestAnySide = sideLabel;
                        }
                        if (currentSlotSide != 0 && sideLabel == currentSlotSide && cost < bestSameCost) {
                            bestSameCost = cost;
                            bestSameAng = ang;
                            bestSameThreatRatio = threatRatio;
                            bestSameSide = sideLabel;
                        }
                    }
                }
            }

            for (int dirSign = -1; dirSign <= 1; dirSign += 2) {
                int validityChecks = 0;
                for (float d = 3f; d <= 180f; d += 3f) {
                    float ang = normalizeSignedDeg(prefAng + dirSign * d);
                    float wrap = normalizeSignedDeg(ang - psi);
                    if (Math.abs(wrap) > effMaxWrap) {
                        float prevWrapAbs = Math.abs(normalizeSignedDeg((prefAng + dirSign * (d - 3f)) - psi));
                        if (Math.abs(wrap) >= prevWrapAbs) break;
                        continue;
                    }
                    if (!isFrontageBearingFree(ang, ivCount, 0f)) continue;
                    if (++validityChecks > 4) break;
                    float cosA = CombatPhysicsProfile.fastCosDeg(ang);
                    float sinA = CombatPhysicsProfile.fastSinDeg(ang);
                    FRONTAGE_CAND_SCRATCH.set(ePos.x + cosA * stR, ePos.y + sinA * stR);
                    float clearance = BattlefieldFirepowerEvaluator.computeDirectionalBoundaryClearance(
                            engine, FRONTAGE_CAND_SCRATCH, cosA, sinA, 120f);
                    if (clearance < 420f) continue;
                    if (BattlefieldFirepowerEvaluator.computeEnemySpawnCorridorDanger(myGroup, FRONTAGE_CAND_SCRATCH) >= 0.30f) continue;
                    float threat = sampleFrontageThreatAt(engine, div.side, FRONTAGE_CAND_SCRATCH.x, FRONTAGE_CAND_SCRATCH.y, rScale);
                    if (threat > threatRef * threatCap + 40f) continue;
                    float threatRatio = (threat + 30f) / (threatRef + 30f);
                    float anchorDist = Math.abs(normalizeSignedDeg(ang - searchAnchorAng));
                    float cost = anchorDist
                            + 26f * Math.max(-1.0f, Math.min(1.6f, threatRatio - 1.0f))
                            + Math.abs(normalizeSignedDeg(ang - myLiveAng)) * DEG_TO_RAD * stR / speed;
                    int sideLabel = (wrap < 0f) ? -1 : 1;
                    if (div.consentedWingSide != 0 && sideLabel == div.consentedWingSide) cost -= 8f;
                    if (currentSlotSide != 0 && sideLabel == currentSlotSide) cost -= 14f;
                    if (heldValid && Math.abs(normalizeSignedDeg(ang - heldAngPrev)) <= 8f) cost -= 6f;
                    if (hasBearingHint) {
                        float hintDiff = Math.abs(normalizeSignedDeg(ang - prefAng));
                        if (hintDiff <= 45f) cost -= (45f - hintDiff) * 0.22f;
                    }
                    if (clearance < 900f) cost += 10f;
                    if (cost < bestAnyCost) {
                        bestAnyCost = cost;
                        bestAnyAng = ang;
                        bestAnyThreatRatio = threatRatio;
                        bestAnySide = sideLabel;
                    }
                    if (currentSlotSide != 0 && sideLabel == currentSlotSide && cost < bestSameCost) {
                        bestSameCost = cost;
                        bestSameAng = ang;
                        bestSameThreatRatio = threatRatio;
                        bestSameSide = sideLabel;
                    }
                    break; // first valid free bearing on this side
                }
            }

            if (sideSwitchDwellActive && bestSameCost < Float.MAX_VALUE) {
                desiredAng = bestSameAng;
                slotThreatRatio = bestSameThreatRatio;
                slotSide = bestSameSide;
                slotTaken = true;
            } else if (bestAnyCost < Float.MAX_VALUE) {
                desiredAng = bestAnyAng;
                slotThreatRatio = bestAnyThreatRatio;
                slotSide = bestAnySide;
                slotTaken = true;
            }

            if (!slotTaken) {
                // 5. Saturated: no free TSFC-valid frontage on this target. Keep the intended bearing; if our guns
                //    still do not bear (or zero clear-LOF ships bear), mark the target saturated so target selection
                //    finds work elsewhere.
                if (tgtId != null) {
                    if (!tgtId.equals(div.frontageSaturationCandidateId)) {
                        div.frontageSaturationCandidateId = tgtId;
                        div.frontageSaturatedSince = now;
                    }
                    boolean zeroClearGuns = div.zoneAbleMemberCount > 0 && div.zoneClearLofBearingCount == 0;
                    boolean gunsNotBearing = zeroClearGuns
                            || div.zoneEngagedMemberFraction < 0.55f
                            || div.friendlyLofOccludedFraction >= 0.30f;
                    float satDwellSec = (zeroClearGuns
                            && (div.zoneEngagedMemberFraction < 0.45f || div.friendlyLofOccludedFraction >= 0.25f))
                            ? 2.5f : 4.0f;
                    boolean alreadyMarked = tgtId.equals(div.frontageSaturatedTargetId) && now < div.frontageSaturatedUntil;
                    if (gunsNotBearing && !alreadyMarked && now - div.frontageSaturatedSince >= satDwellSec) {
                        div.frontageSaturatedTargetId = tgtId;
                        div.frontageSaturatedUntil = now + 12.0f;
                        myGroup.frontageSaturations++;
                        logThrottledNegationVeto(engine, myGroup, div, "frontage_sat_" + div.id + "_" + tgtId,
                                String.format("Frontage: \"%s\" finds no frontage on \"%s\"; seeking work elsewhere",
                                        div.displayName, enemy.displayName), now);
                    }
                }
            } else {
                div.frontageSaturationCandidateId = null;
            }
        }

        // 6. Hold the agreed frontage in the target's frame. Division leaders change it only deliberately: a free held
        //    bearing absorbs intent jitter inside 25 deg, a larger drift must persist 2 s, and every change is rate
        //    limited to the arc the division can actually sail, so hulls settle on their frontage instead of chasing a
        //    station that re-negotiates every tick (and averaging into a clump behind the friendlies in between).
        float holdAng = desiredAng;
        float holdR = stR;
        if (heldValid) {
            float dt = Math.max(0.05f, Math.min(1.0f, now - div.frontageHeldTime));
            float held = heldAngPrev;
            boolean heldFree = isFrontageBearingFree(held, ivCount, 0f)
                    && Math.abs(normalizeSignedDeg(held - psi)) <= effMaxWrap + 10f;
            float diff = normalizeSignedDeg(desiredAng - held);
            boolean hold;
            if (!heldFree || forceMove) {
                hold = false;
                div.frontageDriftSince = -1f;
            } else if (!contested) {
                // Smoothly decay back toward desiredAng via rate-limiter during 2 s post-contest grace window.
                hold = false;
                div.frontageDriftSince = -1f;
            } else if (Math.abs(diff) <= 25f) {
                hold = true;
                div.frontageDriftSince = -1f;
            } else {
                if (div.frontageDriftSince < 0f) div.frontageDriftSince = now;
                hold = now - div.frontageDriftSince < 2.0f;
            }
            float maxDegPerSec = Math.max(5f, Math.min(45f, (speed * 1.2f / Math.max(300f, stR)) * RAD_TO_DEG));
            holdAng = hold ? held : normalizeSignedDeg(held + Math.signum(diff) * Math.min(Math.abs(diff), maxDegPerSec * dt));
            float maxDr = Math.max(60f, speed * 1.2f * dt);
            holdR = Math.max(div.frontageHeldRadius - maxDr, Math.min(div.frontageHeldRadius + maxDr, stR));
        } else {
            div.frontageDriftSince = -1f;
        }
        if (tgtId == null || !tgtId.equals(div.frontageHeldTargetId)) {
            div.frontageWalkDirSign = 0;
        }
        div.frontageHeldTargetId = tgtId;
        div.frontageHeldBearingDeg = holdAng;
        div.frontageHeldRadius = holdR;
        div.frontageHeldTime = now;

        // 7. Station on the held frontage. Large moves walk the arc at gun reach instead of cutting a chord past the
        //    target; persist frontageWalkDirSign across +/-180 deg to eliminate single-frame 120 deg sign flips.
        float holdCos = CombatPhysicsProfile.fastCosDeg(holdAng);
        float holdSin = CombatPhysicsProfile.fastSinDeg(holdAng);
        float liveDelta = normalizeSignedDeg(holdAng - myLiveAng);
        boolean keepDive = diveApproach && prefFree && !forceMove && Math.abs(liveDelta) <= 12f;
        if (!recentlyContested || Math.abs(liveDelta) <= 55f) {
            div.frontageWalkDirSign = 0;
        }
        if (keepDive) {
            div.frontageWalkDirSign = 0;
            // station stays on the target: the approach bearing is ours
        } else if (recentlyContested && Math.abs(liveDelta) > 70f) {
            if (div.frontageWalkDirSign == 0) {
                if (Math.abs(liveDelta) >= 165f && div.frontageSlotSide != 0) {
                    div.frontageWalkDirSign = div.frontageSlotSide;
                } else {
                    div.frontageWalkDirSign = (liveDelta >= 0f) ? 1 : -1;
                }
            }
            float stepAng = normalizeSignedDeg(myLiveAng + div.frontageWalkDirSign * 60f);
            float walkR = Math.max(holdR, div.engagementEnvelopeValid ? div.zoneEngageOuterRadius : holdR);
            div.stationPoint.set(
                    ePos.x + CombatPhysicsProfile.fastCosDeg(stepAng) * walkR,
                    ePos.y + CombatPhysicsProfile.fastSinDeg(stepAng) * walkR);
        } else {
            div.stationPoint.set(ePos.x + holdCos * holdR, ePos.y + holdSin * holdR);
        }
        div.claimedSectorBearingDeg = holdAng;
        div.claimedSectorStationPoint.set(ePos.x + holdCos * holdR, ePos.y + holdSin * holdR);
        div.fireSectorDeconflictDeg = normalizeSignedDeg(holdAng - baseAng);

        if (!slotTaken) {
            div.frontageSlotActive = false;
            return;
        }
        // 8. Commit-only side & extension tracking: only update frontageSlotSide, frontageLastSideSwitchTime, and
        //    frontageExtensions when holdAng actually commits to a side (never on rejected/held desiredAng jitter).
        float committedWrap = normalizeSignedDeg(holdAng - psi);
        int committedSide = (Math.abs(committedWrap) > 3f) ? ((committedWrap < 0f) ? -1 : 1) : slotSide;
        boolean targetChanged = tgtId == null || !tgtId.equals(div.frontageSlotTargetId);
        boolean lapsedSlot = (now - div.frontageSlotClaimTime) > 10f;
        boolean sideChanged = !targetChanged && div.frontageSlotSide != 0 && div.frontageSlotSide != committedSide;
        boolean newExtension = targetChanged || sideChanged || lapsedSlot;
        div.frontageSlotActive = true;
        div.frontageSlotTargetId = tgtId;
        div.frontageSlotBearingDeg = holdAng;
        div.frontageWrapDeg = Math.abs(committedWrap);
        div.frontageSlotClaimTime = now;
        if (targetChanged || sideChanged || div.frontageSlotSide == 0) {
            div.frontageSlotSide = committedSide;
            div.frontageLastSideSwitchTime = now;
        }
        if (newExtension) {
            div.frontageExtensionCount++;
            myGroup.frontageExtensions++;
            logThrottledNegationVeto(engine, myGroup, div, "frontage_ext_" + div.id + "_" + tgtId + "_" + committedSide,
                    String.format("Frontage: \"%s\" extends the line to the %s of \"%s\" (wrap %.0f deg, threat %.2f)",
                            div.displayName, committedSide < 0 ? "port" : "starboard", enemy.displayName,
                            div.frontageWrapDeg, slotThreatRatio), now);
        }
    }

    static float normalizeSignedDeg(float deg) {
        while (deg > 180f) deg -= 360f;
        while (deg < -180f) deg += 360f;
        return deg;
    }

    /**
     * Spec 01 C2-INV-30: Symmetric first-principles Inter-Division Tactical Station Deconfliction & Line-Passing Corridors.
     * Prevents combat divisions from piling onto the same coordinates or spawn-throat clamp line (blocking each other's
     * lines of fire and eliminating space to pass lines during high-flux relief). Higher-priority line anchors hold their
     * sector while lower-priority flanking/strike divisions fan cleanly along the enemy firing arc or lateral corridor.
     */
    public static void applyInterDivisionStationDeconfliction(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            DivisionState enemy,
            boolean enemyTrackable,
            boolean fullAssault,
            float now) {
        if (div == null || myGroup == null || myGroup.divisions == null || div.stationPoint == null) return;
        if (fullAssault || div.isUnderAnyPlayerCommandOrder()) return;
        if (myGroup.authority == OtcAuthority.POSITIVE_CONTROL) return; // Positive Control preserves exact fleet geometry
        if (div.archetype == null || div.archetype.isCarrierArchetype() || div.archetype == DivisionArchetype.SERVICE_GROUP) {
            return;
        }
        DivisionIntentType intent = div.currentIntent;
        if (intent == null
                || intent == DivisionIntentType.HOLD_IN_RESERVE
                || intent == DivisionIntentType.TAKE_SCREENING_STATION
                || intent == DivisionIntentType.REINFORCE_DIVISION
                || intent == DivisionIntentType.TAKE_AND_HOLD
                || intent == DivisionIntentType.CLOSE_UP
                || intent.isWithdrawalOrBreakout()) {
            return;
        }
        // Only deconflict divisions actively maneuvering in combat contact/approach (preserve exact opening fleet lanes)
        if (!enemyTrackable && div.localEnemyStrength < 4f && div.targetEnemyDivision == null) {
            return;
        }

        float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        float myR = Math.max(240f * rScale, Math.min(680f * rScale,
                div.spreadRadius * 0.60f + div.stationSpacing * 0.50f));
        int myPrio = computeDivisionDeconflictPriority(div);
        Vector2f ePos = (enemyTrackable && enemy != null)
                ? OtcAI.getVisibleCentroidForSide(engine, div.side, enemy)
                : null;

        float preDeconflictR = (div.engagementEnvelopeValid && div.zoneTargetAnchor != null)
                ? DivisionCommanderAI.distance(div.stationPoint, div.zoneTargetAnchor)
                : Float.MAX_VALUE;
        boolean anyDeconflictShift = false;
        boolean frontageHeldNow = now - div.frontageHeldTime <= 0.05f
                && div.hasClaimedFiringSector
                && (div.frontageContested
                        || (div.frontageLastContestedTime > -50f && now - div.frontageLastContestedTime <= 2.0f));
        for (int pass = 0; pass < 2; pass++) {
            boolean shiftedAny = false;
            for (int i = 0, n = myGroup.divisions.size(); i < n; i++) {
                DivisionState ally = myGroup.divisions.get(i);
                if (ally == null || ally == div || !ally.isCombatEffective() || ally.stationPoint == null) continue;
                if (ally.archetype == null || ally.archetype.isCarrierArchetype() || ally.archetype == DivisionArchetype.SERVICE_GROUP) {
                    continue;
                }
                if (ally.currentIntent == null || ally.currentIntent.isWithdrawalOrBreakout()
                        || ally.currentIntent == DivisionIntentType.HOLD_IN_RESERVE) {
                    continue;
                }
                // Deterministic priority: higher-priority divisions (Main Effort / Line) own their lane;
                // lower-priority peer yields cleanly around them with zero pairwise oscillation!
                int allyPrio = computeDivisionDeconflictPriority(ally);
                if (myPrio > allyPrio) continue;
                if (myPrio == allyPrio) {
                    String myId = div.id != null ? div.id : "";
                    String allyId = ally.id != null ? ally.id : "";
                    if (myId.compareTo(allyId) <= 0) continue;
                }
                // Spec 01 C2-INV-35: frontage on the same target cluster was already negotiated by bearing (claims and
                // live hulls); re-pushing it here only makes stations churn and blend back into a clump.
                if (frontageHeldNow && ally.hasClaimedFiringSector
                        && DivisionCommanderAI.distance(div.claimedSectorTargetPos, ally.claimedSectorTargetPos) <= 1550f * rScale) {
                    continue;
                }

                float allyR = Math.max(240f * rScale, Math.min(680f * rScale,
                        ally.spreadRadius * 0.60f + ally.stationSpacing * 0.50f));
                float corridorGap = Math.max(220f * rScale, Math.min(400f * rScale,
                        Math.max(div.stationSpacing, ally.stationSpacing) * 0.72f));
                float minSep = Math.min(1320f * rScale, myR + allyR + corridorGap);

                Vector2f allyRef = ally.stationPoint;
                float dx = div.stationPoint.x - allyRef.x;
                float dy = div.stationPoint.y - allyRef.y;
                float dist = (float) Math.sqrt(dx * dx + dy * dy);
                // Also detect live ship-cluster stacking (< minCentroidSep) when two divisions' actual centroids have
                // piled into the same approach throat even though their downrange stations look slightly separated!
                float liveCenDist = (div.centroid != null && ally.centroid != null)
                        ? DivisionCommanderAI.distance(div.centroid, ally.centroid)
                        : Float.MAX_VALUE;
                float minLiveCenSep = Math.min(920f * rScale, (myR + allyR) * 0.86f);
                if (dist >= minSep && liveCenDist >= minLiveCenSep) continue;
                if (dist >= minSep && liveCenDist < minLiveCenSep && ally.centroid != null && div.centroid != null) {
                    dx = div.centroid.x - ally.centroid.x;
                    dy = div.centroid.y - ally.centroid.y;
                    dist = Math.min(minSep - 180f * rScale, liveCenDist);
                    allyRef = ally.centroid;
                }

                // Prefer fanning tangentially along the enemy's firing arc when sharing or facing an enemy target
                // so both divisions keep optimal weapon range AND clear lines of fire + retreat lanes!
                boolean fannedOnArc = false;
                if (ePos != null) {
                    float stDx = div.stationPoint.x - ePos.x;
                    float stDy = div.stationPoint.y - ePos.y;
                    float stR = (float) Math.sqrt(stDx * stDx + stDy * stDy);
                    if (stR >= 340f && stR <= 3000f * rScale) {
                        float allyAng = CombatPhysicsProfile.fastAtan2Deg(allyRef.y - ePos.y, allyRef.x - ePos.x);
                        float myAng = CombatPhysicsProfile.fastAtan2Deg(stDy, stDx);
                        float angDiff = myAng - allyAng;
                        while (angDiff > 180f) angDiff -= 360f;
                        while (angDiff < -180f) angDiff += 360f;
                        float sideSign;
                        if (Math.abs(angDiff) > 4f) {
                            sideSign = Math.signum(angDiff);
                        } else if (div.consentedWingSide != 0) {
                            sideSign = -div.consentedWingSide;
                        } else {
                            sideSign = ((div.divisionNumber & 1) == 0) ? 1f : -1f;
                        }
                        float neededArcDeg = ((minSep - dist) / Math.max(420f, stR)) * RAD_TO_DEG;
                        float stepDeg = Math.min(34f, Math.max(10f, neededArcDeg));
                        float candAngA = myAng + stepDeg * sideSign;
                        float candAngB = myAng - stepDeg * sideSign;
                        float cosA = CombatPhysicsProfile.fastCosDeg(candAngA);
                        float sinA = CombatPhysicsProfile.fastSinDeg(candAngA);
                        float cosB = CombatPhysicsProfile.fastCosDeg(candAngB);
                        float sinB = CombatPhysicsProfile.fastSinDeg(candAngB);
                        DECONFLICT_CAND_A_SCRATCH.set(ePos.x + cosA * stR, ePos.y + sinA * stR);
                        DECONFLICT_CAND_B_SCRATCH.set(ePos.x + cosB * stR, ePos.y + sinB * stR);
                        float clearA = BattlefieldFirepowerEvaluator.computeDirectionalBoundaryClearance(
                                engine, DECONFLICT_CAND_A_SCRATCH, cosA, sinA, 120f);
                        float clearB = BattlefieldFirepowerEvaluator.computeDirectionalBoundaryClearance(
                                engine, DECONFLICT_CAND_B_SCRATCH, cosB, sinB, 120f);
                        float gateA = BattlefieldFirepowerEvaluator.computeEnemySpawnCorridorDanger(myGroup, DECONFLICT_CAND_A_SCRATCH);
                        float gateB = BattlefieldFirepowerEvaluator.computeEnemySpawnCorridorDanger(myGroup, DECONFLICT_CAND_B_SCRATCH);
                        Vector2f chosen = ((clearA < 520f && clearB > clearA + 250f) || (gateA >= 0.20f && gateB + 0.08f < gateA))
                                ? DECONFLICT_CAND_B_SCRATCH : DECONFLICT_CAND_A_SCRATCH;
                        div.stationPoint.set(chosen);
                        fannedOnArc = true;
                        shiftedAny = true;
                    }
                }
                if (!fannedOnArc) {
                    float push = (minSep - dist) * 0.92f;
                    float ux;
                    float uy;
                    if (dist > 8f) {
                        ux = dx / dist;
                        uy = dy / dist;
                    } else {
                        float sideSign = (div.consentedWingSide != 0) ? div.consentedWingSide : (((div.divisionNumber & 1) == 0) ? 1f : -1f);
                        ux = sideSign;
                        uy = 0f;
                    }
                    div.stationPoint.set(div.stationPoint.x + ux * push, div.stationPoint.y + uy * push);
                    shiftedAny = true;
                }
            }
            if (!shiftedAny) break;
            anyDeconflictShift = true;
        }
        // Spec 01 C2-INV-32 (P2 Unified Spatial Negotiation): Never let inter-division station repulsion push an
        // actively engaged division radially OUTWARD past its pre-deconflict / committed Engagement/Strike envelope!
        // Re-project any outward radial push introduced above back onto the division's active engagement radius around
        // zoneTargetAnchor so peer separation stays purely tangential while every hull stays in weapon range.
        if (anyDeconflictShift
                && myGroup.authority != OtcAuthority.POSITIVE_CONTROL
                && div.hasClaimedFiringSector
                && div.engagementEnvelopeValid
                && div.zoneTargetAnchor != null
                && enemyTrackable
                && div.currentIntent != null
                && !div.currentIntent.isWithdrawalOrBreakout()
                && div.currentIntent != DivisionIntentType.TRADE_SPACE_FOR_TIME
                && div.currentIntent != DivisionIntentType.FEIGNED_RETREAT
                && div.currentIntent != DivisionIntentType.TAKE_AND_HOLD
                && div.currentIntent != DivisionIntentType.MARSHAL_FOR_STRIKE
                && div.currentIntent != DivisionIntentType.HOLD_IN_RESERVE
                && !(isShortRangeStrikePackDivision(div, rScale) && !div.strikePackWaveActive)) {
            float adx = div.stationPoint.x - div.zoneTargetAnchor.x;
            float ady = div.stationPoint.y - div.zoneTargetAnchor.y;
            float postR = (float) Math.sqrt(adx * adx + ady * ady);
            boolean inStrikeCommitment = (div.currentIntent == DivisionIntentType.TOT_ALPHA_STRIKE
                    || div.currentIntent == DivisionIntentType.PRESS_HOME
                    || div.strikePackWaveActive);
            float bandCeilR = inStrikeCommitment
                    ? Math.max(div.zoneStrikeOuterRadius * 1.12f, div.zoneStrikeInnerRadius + 120f)
                    : Math.max(div.zoneEngageOuterRadius * 1.06f, div.zoneEngageInnerRadius + 140f);
            float maxAllowedR = (preDeconflictR < Float.MAX_VALUE)
                    ? Math.max(preDeconflictR, bandCeilR)
                    : bandCeilR;
            if (postR > maxAllowedR && postR > 1f) {
                float scaleBack = maxAllowedR / postR;
                div.stationPoint.set(
                        div.zoneTargetAnchor.x + adx * scaleBack,
                        div.zoneTargetAnchor.y + ady * scaleBack);
                div.claimedSectorBearingDeg = CombatPhysicsProfile.fastAtan2Deg(ady, adx);
            }
        }
        DivisionFormationNavigator.clampFlankStationOutsideEnemySpawnThroat(myGroup, div.stationPoint);
        DivisionFormationNavigator.clampToMapBounds(engine, div.stationPoint, 580f);
        // Spec 01 C2-INV-35: claims follow the final station so peers negotiate frontage against real positions
        // (a division that negotiated frontage this tick keeps its published frontage).
        if (anyDeconflictShift && div.hasClaimedFiringSector && !frontageHeldNow) {
            div.claimedSectorBearingDeg = CombatPhysicsProfile.fastAtan2Deg(
                    div.stationPoint.y - div.claimedSectorTargetPos.y,
                    div.stationPoint.x - div.claimedSectorTargetPos.x);
            div.claimedSectorStationPoint.set(div.stationPoint);
        }
    }

    static int computeDivisionDeconflictPriority(DivisionState d) {
        if (d == null) return 0;
        if (d.isDesignatedMainEffort) return 400;
        if (d.currentIntent == DivisionIntentType.FORM_LINE_AND_FIX) return 320;
        if (d.archetype != null && (d.archetype.isHeavyLineArchetype() || d.archetype.isCruiserArchetype())) {
            return (d.currentIntent == DivisionIntentType.CLOSE_AND_ENGAGE || d.currentIntent == DivisionIntentType.PRESS_HOME)
                    ? 260 : 210;
        }
        if (d.archetype != null && d.archetype.isDestroyerArchetype()) return 160;
        return 110;
    }

    private static void logThrottledNegationVeto(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            DivisionState div,
            String key,
            String msg,
            float now) {
        if (engine == null || myGroup == null || div == null) return;
        Float last = myGroup.orderLogTimes.get(key);
        if (last != null && (now - last) < 28.0f) return;
        myGroup.orderLogTimes.put(key, now);
        DivisionCombatLog.logOtcOrder(engine, myGroup, msg);
    }

    /**
     * Scope Item 1: Evaluates and executes Setpiece Division Attacks in Formation:
     *  - Stage 1 (Dressing at IP): Division forms up at an Initial Point in its setpiece formation.
     *  - Stage 2 (Executing Pass): The entire formation carriage translates along the strike vector in unison.
     */
    static void updateAndApplySetpieceDivisionAttack(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            float now) {
        if (div == null) return;
        DivisionState enemy = div.targetEnemyDivision;
        boolean enemyValid = enemy != null && enemy.isCombatEffective()
                && OtcAI.isDivisionVisibleToSide(engine, div.side, enemy);
        boolean nonCombatOrRetiring = div.archetype == null
                || div.archetype.isCarrierArchetype()
                || div.archetype == DivisionArchetype.SERVICE_GROUP
                || OtcAI.isFullAssaultActive(engine, myGroup)
                || DivisionCommanderAI.isMartyrdomActive(div, myGroup, now)
                || div.getAliveMembers().size() < 2
                || !div.detachedStragglerIds.isEmpty()
                || div.isUnderAnyPlayerCommandOrder()
                || div.currentIntent == null
                || div.currentIntent.isWithdrawalOrBreakout()
                || div.currentIntent == DivisionIntentType.TAKE_AND_HOLD
                || div.currentIntent == DivisionIntentType.HOLD_IN_RESERVE
                || div.currentIntent == DivisionIntentType.CLOSE_UP
                || div.currentIntent == DivisionIntentType.TRADE_SPACE_FOR_TIME
                || div.currentIntent == DivisionIntentType.FEIGNED_RETREAT
                || div.avgFluxLevel >= 0.64f
                || div.hasRouteWaypoint;

        if (!enemyValid || nonCombatOrRetiring) {
            div.activeSetpieceAttack = DivisionSetpieceAttack.NONE;
            div.setpieceStage = 0;
            return;
        }

        Vector2f visEnemyPos = OtcAI.getVisibleCentroidForSide(engine, div.side, enemy);
        float distToEnemy = DivisionCommanderAI.distance(div.centroid, visEnemyPos);
        if (distToEnemy > 2600f) {
            div.activeSetpieceAttack = DivisionSetpieceAttack.NONE;
            div.setpieceStage = 0;
            return;
        }

        // 1. Resolve desired setpiece attack (OTC multi-division setpiece order > division doctrine > auto T-S-F-C)
        DivisionSetpieceAttack ordered = (div.otcOrder != null && div.otcOrder.isActive(now))
                ? div.otcOrder.orderedSetpieceAttack
                : null;
        DivisionSetpieceAttack desired = DivisionSetpieceAttack.NONE;
        if (ordered != null && ordered != DivisionSetpieceAttack.NONE && ordered != DivisionSetpieceAttack.AUTO_TACTICAL) {
            desired = ordered;
        } else {
            DivisionSetpieceAttack doc = div.doctrinalSetpieceAttack != null
                    ? div.doctrinalSetpieceAttack
                    : DivisionSetpieceAttack.AUTO_TACTICAL;
            if (doc == DivisionSetpieceAttack.NONE) {
                desired = DivisionSetpieceAttack.NONE;
            } else if (doc != DivisionSetpieceAttack.AUTO_TACTICAL) {
                desired = doc;
            } else {
                // Auto T-S-F-C setpiece selection: trigger setpiece passes on decisive shock/alpha strikes
                // without overriding normal WORK_FLANK or standoff stationing unless explicitly configured
                boolean isLightOrDd = div.archetype != null
                        && (div.archetype.isFrigateArchetype() || div.archetype.isDestroyerArchetype());
                boolean outmatchedEhp = div.localForceRatio < 0.95f
                        || div.effectiveHpRatio < 0.70f
                        || (enemy.totalEffectiveHp > div.totalEffectiveHp * 1.35f && div.totalEffectiveHp > 100f);
                boolean enemyIsStation = BattlefieldFirepowerEvaluator.isStationBastionDivision(enemy);
                boolean isRamDivision = !enemyIsStation
                        && div.rammingMode != PermanentDivisionManager.DivisionRammingMode.OFF
                        && div.shipSkillCoordination == PermanentDivisionManager.ShipSkillCoordinationMode.SYNCHRONIZED
                        && div.ramCapableMemberCount >= 1
                        && div.ramCapableMemberCount * 2 >= Math.max(1, div.getAliveMembers().size());
                boolean lanceRamConfigured = isRamDivision
                        && (div.rammingMode == PermanentDivisionManager.DivisionRammingMode.SYNCHRONIZED_LANCE
                        || div.doctrinalSetpieceAttack == DivisionSetpieceAttack.LANCE_CHARGE);
                if (isRamDivision && (div.readySkillMemberRatio >= 0.50f || div.hasActiveLinearSkillBurn)
                        && (div.currentIntent == DivisionIntentType.PRESS_HOME
                        || div.currentIntent == DivisionIntentType.TOT_ALPHA_STRIKE
                        || (lanceRamConfigured
                                && (div.currentIntent == DivisionIntentType.CLOSE_AND_ENGAGE
                                || div.currentIntent == DivisionIntentType.WORK_FLANK
                                || div.currentIntent == DivisionIntentType.GIVE_GENERAL_CHASE)))) {
                    desired = DivisionSetpieceAttack.LANCE_CHARGE;
                } else if (div.activeZoneRegime == DivisionModel.DivisionZoneRegime.STRIKE_ENVELOP
                        || div.activeZoneRegime == DivisionModel.DivisionZoneRegime.STRIKE_SPEARHEAD
                        || isShortRangeStrikePackDivision(div, CombatPhysicsProfile.getWeaponRangeScale(engine))) {
                    // Strike Envelopment / Spearhead short-range strike packs execute directly in their synchronized
                    // Engagement Zone envelope (and negotiate peer firing lanes) rather than holding back at a Stage-1 IP!
                    desired = DivisionSetpieceAttack.NONE;
                } else if (!isLightOrDd || !outmatchedEhp) {
                    if (div.currentIntent == DivisionIntentType.PRESS_HOME
                            || div.currentIntent == DivisionIntentType.TOT_ALPHA_STRIKE) {
                        desired = enemyIsStation
                                ? DivisionSetpieceAttack.WALL_SALVO_PASS
                                : DivisionSetpieceAttack.LANCE_CHARGE;
                    } else if (div.currentIntent == DivisionIntentType.TOT_MISSILE_STRIKE) {
                        desired = DivisionSetpieceAttack.WALL_SALVO_PASS;
                    }
                }
            }
        }

        if (desired == DivisionSetpieceAttack.NONE) {
            div.activeSetpieceAttack = DivisionSetpieceAttack.NONE;
            div.setpieceStage = 0;
            return;
        }

        boolean otcImmediateCommit = (div.otcOrder != null && div.otcOrder.isActive(now)
                && div.otcOrder.type == OtcOrderType.EXECUTE_STRIKE);
        // Spec 01 C2-INV-35: a setpiece pass runs down the division's negotiated frontage, never back down the bearing
        // of the heavier division it yielded to. A division still walking the arc to its frontage starts no pass yet.
        String enemyKey = enemy.id != null ? enemy.id : enemy.displayName;
        boolean onNegotiatedFrontage = div.frontageContested && enemyKey != null && enemyKey.equals(div.frontageHeldTargetId)
                && now - div.frontageHeldTime <= 15.0f;
        float liveBearing = CombatPhysicsProfile.fastAtan2Deg(div.centroid.y - visEnemyPos.y, div.centroid.x - visEnemyPos.x);
        if (div.setpieceStage == 0) {
            if (!otcImmediateCommit && (now - div.lastSetpieceEndTime) < 10.0f) {
                return;
            }
            if (!otcImmediateCommit && onNegotiatedFrontage
                    && Math.abs(normalizeSignedDeg(div.frontageHeldBearingDeg - liveBearing)) > 70f) {
                return;
            }
            div.activeSetpieceAttack = desired;
            div.setpieceStage = otcImmediateCommit ? 2 : 1;
            div.setpieceStageStartTime = now;
        } else if (div.activeSetpieceAttack != desired && ordered != null) {
            div.activeSetpieceAttack = desired;
        }

        // Compute approach & lateral basis vectors from enemy toward division
        float dx = div.centroid.x - visEnemyPos.x;
        float dy = div.centroid.y - visEnemyPos.y;
        float len = (float) Math.sqrt(dx * dx + dy * dy);
        if (len < 1f) {
            dx = 0f;
            dy = (div.side == 0) ? -1f : 1f;
            len = 1f;
        }
        float dirX = dx / len;
        float dirY = dy / len;
        if (onNegotiatedFrontage && Math.abs(normalizeSignedDeg(div.frontageHeldBearingDeg - liveBearing)) <= 70f) {
            dirX = CombatPhysicsProfile.fastCosDeg(div.frontageHeldBearingDeg);
            dirY = CombatPhysicsProfile.fastSinDeg(div.frontageHeldBearingDeg);
        }
        float perpX = -dirY;
        float perpY = dirX;
        float baseStandoff = Math.max(520f, div.standoffRange);
        boolean enemyIsStationForPass = BattlefieldFirepowerEvaluator.isStationBastionDivision(enemy);
        if (enemyIsStationForPass && !div.archetype.isCarrierArchetype() && div.avgEngageRange > 250f) {
            baseStandoff = Math.min(baseStandoff, Math.max(540f, div.avgEngageRange * 0.86f));
        }

        float stageElapsed = Math.max(0f, now - div.setpieceStageStartTime);
        boolean isRamDivisionForPass = !enemyIsStationForPass
                && div.rammingMode != PermanentDivisionManager.DivisionRammingMode.OFF
                && div.shipSkillCoordination == PermanentDivisionManager.ShipSkillCoordinationMode.SYNCHRONIZED
                && div.ramCapableMemberCount >= 1
                && div.ramCapableMemberCount * 2 >= Math.max(1, div.getAliveMembers().size());
        if (div.setpieceStage == 1) {
            // Stage 1: Dress formation at Initial Point (IP)
            float ipDist = isRamDivisionForPass ? Math.min(1180f, Math.max(820f, baseStandoff * 0.85f)) : (baseStandoff * 1.05f);
            float latShift = (div.activeSetpieceAttack == DivisionSetpieceAttack.BROADSIDE_ROLL) ? -280f : 0f;
            div.setpieceIpPoint.set(
                    visEnemyPos.x + dirX * ipDist + perpX * latShift,
                    visEnemyPos.y + dirY * ipDist + perpY * latShift);
            DivisionFormationNavigator.clampToMapBounds(engine, div.setpieceIpPoint, 450f);
            div.stationPoint.set(div.setpieceIpPoint);

            boolean dressed = div.stationKeepingRatio <= (isRamDivisionForPass ? 0.90f : 0.72f)
                    && DivisionCommanderAI.distance(div.centroid, div.setpieceIpPoint) <= (isRamDivisionForPass ? 380f : 460f);
            float maxDressTime = isRamDivisionForPass ? 1.8f : 3.8f;
            float commitDist = isRamDivisionForPass
                    ? 720f
                    : (enemyIsStationForPass ? Math.max(1350f, baseStandoff * 1.45f) : (baseStandoff * 0.85f));
            if (otcImmediateCommit || (dressed && stageElapsed >= (isRamDivisionForPass ? 0.45f : 0f))
                    || stageElapsed >= maxDressTime || distToEnemy < commitDist) {
                div.setpieceStage = 2;
                div.setpieceStageStartTime = now;
                stageElapsed = 0f;
            } else {
                return;
            }
        }

        // Stage 2: Execute Setpiece Pass in locked formation carriage
        float maxPassDuration = isRamDivisionForPass ? 6.5f : 9.5f;
        if (stageElapsed >= maxPassDuration) {
            div.lastSetpieceEndTime = now;
            div.setpieceStage = 0;
            div.activeSetpieceAttack = DivisionSetpieceAttack.NONE;
            return;
        }

        float passProgress = Math.min(1f, stageElapsed / maxPassDuration);
        switch (div.activeSetpieceAttack) {
            case LANCE_CHARGE: {
                if (isRamDivisionForPass) {
                    // Ramming division Lance Charge: drive the formation station right through the target cluster
                    // so wingmen charge abreast through their assigned targets without turning sideways!
                    float targetDist = 180f - 360f * passProgress;
                    div.setpiecePassTarget.set(
                            visEnemyPos.x + dirX * targetDist,
                            visEnemyPos.y + dirY * targetDist);
                } else {
                    float targetDist = Math.max(440f, baseStandoff * (0.88f - 0.24f * passProgress));
                    div.setpiecePassTarget.set(
                            visEnemyPos.x + dirX * targetDist,
                            visEnemyPos.y + dirY * targetDist);
                }
                break;
            }
            case BROADSIDE_ROLL: {
                // Wheel across the enemy bow ("Crossing the T") from -260u to +380u laterally at 0.88x standoff
                float rollDist = baseStandoff * 0.88f;
                float latRoll = -240f + 620f * passProgress;
                div.setpiecePassTarget.set(
                        visEnemyPos.x + dirX * rollDist + perpX * latRoll,
                        visEnemyPos.y + dirY * rollDist + perpY * latRoll);
                break;
            }
            case WALL_SALVO_PASS: {
                // Step in to 0.86x standoff for synchronized salvo (first 5.5s), then recoil to 1.04x standoff
                float salvoDist = (stageElapsed <= 5.5f) ? (baseStandoff * 0.86f) : (baseStandoff * 1.04f);
                div.setpiecePassTarget.set(
                        visEnemyPos.x + dirX * salvoDist,
                        visEnemyPos.y + dirY * salvoDist);
                break;
            }
            case HORNS_OF_THE_BULL: {
                float hornDist = Math.max(460f, baseStandoff * 0.82f);
                div.setpiecePassTarget.set(
                        visEnemyPos.x + dirX * hornDist,
                        visEnemyPos.y + dirY * hornDist);
                break;
            }
            case ECHELON_STRIKE:
            default: {
                float side = (div.otcOrder != null && div.otcOrder.flankSide != 0f) ? div.otcOrder.flankSide : 1f;
                float echDist = baseStandoff * 0.86f;
                float latSlide = side * (180f + 260f * passProgress);
                div.setpiecePassTarget.set(
                        visEnemyPos.x + dirX * echDist + perpX * latSlide,
                        visEnemyPos.y + dirY * echDist + perpY * latSlide);
                break;
            }
        }
        DivisionFormationNavigator.clampToMapBounds(engine, div.setpiecePassTarget, 450f);
        div.stationPoint.set(div.setpiecePassTarget);
    }

    static void computePatrolStation(DivisionState carrierDiv, DivisionState protectedDiv, Vector2f outStation) {
        float backSign = (carrierDiv.side == 0) ? -1f : 1f;
        float iScale = Math.max(1.0f, CombatPhysicsProfile.getGlobalDivisionIntervalMult());
        float trailDist = Math.max(550f * iScale, Math.min(1150f * iScale, carrierDiv.standoffRange * 0.32f));
        if (carrierDiv.lineStation == PermanentDivisionManager.LineStation.VAN) {
            trailDist *= 0.35f;
        } else if (carrierDiv.lineStation == PermanentDivisionManager.LineStation.CENTER) {
            trailDist *= 0.65f;
        }
        outStation.set(
                protectedDiv.centroid.x,
                protectedDiv.centroid.y + backSign * trailDist);
    }

    /**
     * Anchors a line division's {@code outStation} around an engine-flamed-out ("adrift") sister hull under live enemy
     * threat (Spec 01 C2-INV-17) so healthy divisionmates hold an interposing shield screen around their crippled
     * teammate rather than marching forward and leaving her orphaned in the wake.
     */
    static void anchorStationToAdriftMemberIfUnderFire(
            CombatEngineAPI engine,
            DivisionState div,
            DivisionState enemyDiv,
            Vector2f outStation) {
        if (div == null || outStation == null || !div.hasAdriftMember) return;
        if (div.underDirectObjectiveOrder || div.underDirectWaypointOrder) return;
        ShipAPI adrift = div.adriftMember;
        if (adrift == null || !adrift.isAlive() || adrift.isHulk() || adrift.getLocation() == null) return;
        if (div.localEnemyStrength < 5f && !div.hasRearBlinkOrFlankInfiltration && enemyDiv == null) return;

        Vector2f aLoc = adrift.getLocation();
        Vector2f threatPt = (div.rearInfiltratorEnemyShip != null
                && div.rearInfiltratorEnemyShip.isAlive()
                && !div.rearInfiltratorEnemyShip.isHulk()
                && div.rearInfiltratorEnemyShip.getLocation() != null)
                ? div.rearInfiltratorEnemyShip.getLocation()
                : (enemyDiv != null ? OtcAI.getVisibleCentroidForSide(engine, div.side, enemyDiv) : null);

        float maxAdvanceFromAdrift = Math.max(260f, Math.min(420f, div.stationSpacing * 0.85f));
        if (threatPt != null) {
            float tdx = threatPt.x - aLoc.x;
            float tdy = threatPt.y - aLoc.y;
            float tlen = (float) Math.sqrt(tdx * tdx + tdy * tdy);
            if (tlen > 1f) {
                float coverStep = Math.min(maxAdvanceFromAdrift, Math.max(160f, tlen * 0.32f));
                outStation.set(aLoc.x + (tdx / tlen) * coverStep, aLoc.y + (tdy / tlen) * coverStep);
                return;
            }
        }
        float sdx = outStation.x - aLoc.x;
        float sdy = outStation.y - aLoc.y;
        float slen = (float) Math.sqrt(sdx * sdx + sdy * sdy);
        if (slen > maxAdvanceFromAdrift) {
            outStation.set(aLoc.x + (sdx / slen) * maxAdvanceFromAdrift, aLoc.y + (sdy / slen) * maxAdvanceFromAdrift);
        }
    }
}
