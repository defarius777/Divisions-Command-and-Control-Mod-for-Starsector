package divisionai;
import com.fs.starfarer.api.combat.BattleObjectiveAPI;
import com.fs.starfarer.api.combat.CombatAssignmentType;
import com.fs.starfarer.api.combat.CombatEngineAPI;
import com.fs.starfarer.api.combat.CombatFleetManagerAPI;
import com.fs.starfarer.api.combat.CombatFleetManagerAPI.AssignmentInfo;
import com.fs.starfarer.api.combat.CombatTaskManagerAPI;
import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.api.combat.ShipAIPlugin;
import com.fs.starfarer.api.combat.ShipwideAIFlags;
import com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags;
import divisionai.DivisionModel.BattlePhase;
import divisionai.DivisionModel.BattleGroupState;
import divisionai.DivisionModel.OtcOrderType;
import divisionai.DivisionModel.OtcOrder;
import divisionai.DivisionModel.DivisionArchetype;
import divisionai.DivisionModel.DivisionIntentType;
import divisionai.DivisionModel.DivisionState;
import divisionai.DivisionModel.ShipRankState;
import divisionai.DivisionModel.StrikePlan;
import divisionai.PermanentDivisionManager.DivisionFormation;
import divisionai.PermanentDivisionManager.DivisionMovementStickiness;
import divisionai.PermanentDivisionManager.DivisionSetpieceAttack;
import divisionai.PermanentDivisionManager.FleetWideFormation;
import divisionai.PermanentDivisionManager.OtcAuthority;
import divisionai.PermanentDivisionManager.DivisionMissionType;
import divisionai.PermanentDivisionManager.OtcPlay;
import divisionai.PermanentDivisionManager.LineStation;
import divisionai.PermanentDivisionManager.SquadronFormation;
import divisionai.PermanentDivisionManager.VoidstrikeCoordinationMode;
import divisionai.PermanentDivisionManager.VoidstrikeTargetObservance;
import org.lwjgl.util.vector.Vector2f;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.List;

/**
 * Naval Formation Slot Geometry, Tactical Station Calculators (Standoff, Reinforce, Screening, Flank),
 * and Out-of-Contact Wide-Arc Route Planner for {@link DivisionCommanderAI}.
 */
public class DivisionFormationNavigator {

    public static Vector2f computeShipFormationSlot(
            CombatEngineAPI engine,
            ShipAPI ship,
            int shipIdx,
            List<ShipAPI> alive,
            DivisionState div,
            BattleGroupState myGroup) {

        boolean closingUp = (div.currentIntent == DivisionIntentType.CLOSE_UP);
        boolean uncapturedObjectiveMarch = (div.currentIntent == DivisionIntentType.TAKE_AND_HOLD
                && div.targetObjective != null
                && div.targetObjective.getOwner() != div.side);
        float baseSpacing = Math.max(150f, DivisionAutoFormer.resolvePhysicsAwareStationSpacing(div));
        float minHullPairSpacing = DivisionAutoFormer.computeMinHullSafePairSpacing(div);
        float effectiveSlotSpacing = closingUp ? Math.max(minHullPairSpacing, baseSpacing * 0.72f) : baseSpacing;

        Vector2f rawCenter;
        if (closingUp) {
            rawCenter = (div.flagship != null && div.flagship.isAlive() && !div.flagship.isHulk()
                    && !div.detachedStragglerIds.contains(div.flagship.getId()))
                    ? div.flagship.getLocation()
                    : div.centroid;
        } else if (div.hasRouteWaypoint) {
            rawCenter = div.routeWaypoint;
        } else {
            rawCenter = div.stationPoint;
        }

        float centerX = rawCenter.x;
        float centerY = rawCenter.y;

        // Moving Formation Carriage: when a division in a structured formation is marching toward a distant
        // objective or station (e.g. right after deploying as a solid block), project the formation carriage
        // a bounded lead distance ahead of the division's core centroid along the march vector so ships
        // immediately fan out laterally into their Wedge / Semicircle / Line Abreast / Echelon while advancing!
        DivisionFormation formation = div.activeFormation != null
                ? div.activeFormation
                : (div.doctrinalFormation != null ? div.doctrinalFormation : DivisionFormation.LINE_ABREAST);
        float marchDirX = 0f;
        float marchDirY = 0f;
        float marchDist = 0f;
        if (div.centroid != null && (Math.abs(div.centroid.x) > 1f || Math.abs(div.centroid.y) > 1f)) {
            float gdx = centerX - div.centroid.x;
            float gdy = centerY - div.centroid.y;
            marchDist = (float) Math.sqrt(gdx * gdx + gdy * gdy);
            if (marchDist > 1f) {
                marchDirX = gdx / marchDist;
                marchDirY = gdy / marchDist;
            }
        }
        if (!closingUp
                && !div.hasRouteWaypoint
                && formation != DivisionFormation.NONE
                && alive.size() >= 2
                && (div.currentIntent == DivisionIntentType.TAKE_AND_HOLD
                || div.currentIntent == DivisionIntentType.CLOSE_AND_ENGAGE
                || div.currentIntent == DivisionIntentType.FORM_LINE_AND_FIX
                || div.currentIntent == DivisionIntentType.WORK_FLANK
                || div.currentIntent == DivisionIntentType.TAKE_SCREENING_STATION
                || div.currentIntent == DivisionIntentType.REINFORCE_DIVISION)
                && marchDist > 1f) {
            // Only use the short 680u cautious step on TAKE_AND_HOLD when advancing into enemy-controlled space
            // (Station assault, Pursuit battle, or Enemy Space on the objective) or under a Cautious commander.
            // During CLOSE_AND_ENGAGE, FORM_LINE_AND_FIX, and standard Meeting Engagement TAKE_AND_HOLD, project the
            // carriage >= 1950u ahead so rear Wedge/Column ranks never fall at/behind div.centroid and ships never
            // stall inside vanilla BasicShipAI's < 450u CAMP_LOCATION braking zone!
            boolean cautiousObjectiveStep = (div.currentIntent == DivisionIntentType.TAKE_AND_HOLD)
                    && !div.isAssaultObjectiveOrder()
                    && !div.underDirectWaypointOrder
                    && DivisionCommanderAI.shouldAdvanceCautiouslyOnObjective(engine, div, myGroup, null);
            boolean enteringEnemyContact = div.targetEnemyDivision != null
                    && div.targetEnemyDivision.isCombatEffective()
                    && !div.isAssaultObjectiveOrder()
                    && !div.underDirectWaypointOrder
                    && (div.localEnemyStrength >= 4f || marchDist <= 1450f);
            float maxCarriageLead = cautiousObjectiveStep
                    ? Math.max(850f, effectiveSlotSpacing * 2.10f)
                    : (enteringEnemyContact
                            ? Math.max(720f, effectiveSlotSpacing * 2.25f)
                            : Math.max(1950f, effectiveSlotSpacing * 4.0f));
            if (marchDist > maxCarriageLead) {
                centerX = div.centroid.x + marchDirX * maxCarriageLead;
                centerY = div.centroid.y + marchDirY * maxCarriageLead;
            }
        }

        // Whole-division inter-division spacing & main-line clearance (applied to the division center as a unit,
        // never pushing individual ships of the same division in opposite directions!
        // CRITICAL: When the division is advancing toward a target/objective (marchDist > 180f), project out any
        // backward component along marchDir so friendly divisions ONLY separate laterally and NEVER push a division's
        // carriage backward onto its own centroid, which previously froze Missile Frigate Div 2 in the middle of battle!)
        boolean pinnedToUncapturedObjective = uncapturedObjectiveMarch
                && (div.underDirectObjectiveOrder || marchDist <= 1150f)
                && marchDist <= 1150f
                && !div.hasRouteWaypoint;
        if (!closingUp && !pinnedToUncapturedObjective && myGroup != null) {
            Vector2f spacedCenter = applyInterDivisionCenterSpacing(
                    div, myGroup, centerX, centerY, marchDist, marchDirX, marchDirY);
            centerX = spacedCenter.x;
            centerY = spacedCenter.y;
        }

        boolean divisionInEntryTravelDrive = isDivisionInEntryTravelDrive(alive);
        updateDivisionFormationHeading(
                engine, div, myGroup, rawCenter, shipIdx, divisionInEntryTravelDrive,
                uncapturedObjectiveMarch, marchDist, marchDirX, marchDirY);

        float fwdX = div.formationHeadingX;
        float fwdY = div.formationHeadingY;
        // Lateral axis perpendicular to forward threat vector (+lat = starboard / right of heading)
        float latX = fwdY;
        float latY = -fwdX;

        float stationDepthBias = computeLineStationDepthBias(div, closingUp);
        float anchorX = divisionInEntryTravelDrive && div.centroid != null
                ? (div.centroid.x + fwdX * 1800f)
                : (centerX + fwdX * stationDepthBias);
        float anchorY = divisionInEntryTravelDrive && div.centroid != null
                ? (div.centroid.y + fwdY * 1800f)
                : (centerY + fwdY * stationDepthBias);

        int n = Math.max(1, alive.size());
        float[] slotLx = new float[n];
        float[] slotLy = new float[n];
        float sumSlotLx = 0f;
        float sumSlotLy = 0f;
        for (int k = 0; k < n; k++) {
            float[] local = computeLocalFormationOffset(formation, k, n, effectiveSlotSpacing);
            slotLx[k] = local[0];
            slotLy[k] = local[1];
            sumSlotLx += local[0];
            sumSlotLy += local[1];
        }
        float meanSlotLx = sumSlotLx / n;
        float meanSlotLy = sumSlotLy / n;

        Vector2f[] worldSlots = new Vector2f[n];
        float curCenterX = (div.centroid != null) ? div.centroid.x : anchorX;
        float curCenterY = (div.centroid != null) ? div.centroid.y : anchorY;
        Vector2f[] currentCentroidSlots = new Vector2f[n];
        for (int k = 0; k < n; k++) {
            float lx = slotLx[k];
            float ly = slotLy[k];
            worldSlots[k] = new Vector2f(
                    anchorX + latX * lx + fwdX * ly,
                    anchorY + latY * lx + fwdY * ly);
            currentCentroidSlots[k] = new Vector2f(
                    curCenterX + latX * lx + fwdX * ly,
                    curCenterY + latY * lx + fwdY * ly);
        }

        int leadIdx = findFlagshipLeadIndex(div, alive, n);
        int assignedSlotIdx = 0;
        boolean shipInSafeReliefRank = false;
        boolean isCircularFormation = (formation == DivisionFormation.CIRCLE
                || formation == DivisionFormation.PROTECTIVE_CIRCLE);

        if (!closingUp
                && div.inDoubleLineRelief
                && !isCircularFormation
                && n >= 2
                && div.engagementZoneShipCount >= 1
                && div.safeZoneShipCount >= 1
                && div.engagementZoneShipCount + div.safeZoneShipCount == n) {
            int encoded = assignDoubleLineReliefSlots(
                    div, formation, ship, shipIdx, alive, n, effectiveSlotSpacing,
                    anchorX, anchorY, curCenterX, curCenterY, fwdX, fwdY, latX, latY,
                    slotLx, slotLy, worldSlots);
            assignedSlotIdx = encoded & 0x7FFF;
            shipInSafeReliefRank = (encoded & 0x8000) != 0;
        } else if (!closingUp
                && isCircularFormation
                && div.cantabrianCircleActive
                && n >= 3
                && ship != null) {
            assignedSlotIdx = shipIdx;
            computeCantabrianCircleSlot(
                    formation, shipIdx, alive, div, anchorX, anchorY, curCenterX, curCenterY,
                    fwdX, fwdY, latX, latY, effectiveSlotSpacing, worldSlots[assignedSlotIdx]);
        } else if (formation == DivisionFormation.PROTECTIVE_CIRCLE && n > 1) {
            assignedSlotIdx = assignProtectiveCircleSlot(div, shipIdx, alive, n, worldSlots);
        } else if (shipIdx != leadIdx && n > 1) {
            int[] slotByShip = resolvePersistentSlots(div, alive, leadIdx, currentCentroidSlots, formation);
            assignedSlotIdx = slotByShip[shipIdx];
        }

        float slotX = worldSlots[assignedSlotIdx].x;
        float slotY = worldSlots[assignedSlotIdx].y;
        boolean outOfCombatMarch = !OtcAI.isPursuitBattle(engine, myGroup)
                && isDivisionInOutOfCombatMarch(engine, div);

        if (!outOfCombatMarch
                && !closingUp
                && !shipInSafeReliefRank
                && ship != null
                && n >= 2
                && !div.archetype.isCarrierArchetype()
                && !div.currentIntent.isWithdrawalOrBreakout()
                && div.currentIntent != DivisionIntentType.TAKE_AND_HOLD
                && div.targetEnemyDivision != null
                && div.targetEnemyDivision.centroid != null
                && DivisionCommanderAI.distance(div.centroid, div.targetEnemyDivision.centroid) <= div.avgEngageRange + 950f) {
            float personalLongOffset = computeConstituentStandoffOffset(div, ship);
            slotX += fwdX * personalLongOffset;
            slotY += fwdY * personalLongOffset;
        }

        if (!closingUp
                && !shipInSafeReliefRank
                && !div.inDoubleLineRelief
                && formation != DivisionFormation.NONE
                && n >= 2
                && marchDist > 220f
                && (div.currentIntent == DivisionIntentType.TAKE_AND_HOLD
                || div.currentIntent == DivisionIntentType.CLOSE_AND_ENGAGE
                || div.currentIntent == DivisionIntentType.FORM_LINE_AND_FIX)) {
            Vector2f dressed = computeMarchingRankDressedSlot(
                    engine, div, formation, ship, alive, n, leadIdx, assignedSlotIdx,
                    curCenterX, curCenterY, fwdX, fwdY, latX, latY,
                    slotLx, slotLy, meanSlotLx, meanSlotLy, currentCentroidSlots,
                    marchDist, outOfCombatMarch, uncapturedObjectiveMarch, slotX, slotY);
            slotX = dressed.x;
            slotY = dressed.y;
        }

        // Intra-division & Inter-division Helmsmanship Anti-Collision
        float repelThreshold = (formation == DivisionFormation.NONE)
                ? (effectiveSlotSpacing * 0.85f)
                : (effectiveSlotSpacing * 0.48f);
        for (ShipAPI peer : alive) {
            if (peer == null || peer == ship || !peer.isAlive()) continue;
            float pdx = ship.getLocation().x - peer.getLocation().x;
            float pdy = ship.getLocation().y - peer.getLocation().y;
            float pDist = (float) Math.sqrt(pdx * pdx + pdy * pdy);
            if (pDist > 1f && pDist < repelThreshold) {
                float push = (repelThreshold - pDist) * 0.55f;
                slotX += (pdx / pDist) * push;
                slotY += (pdy / pDist) * push;
            }
        }

        Vector2f helmSlot = applyFleetHelmsmanshipVectorAvoidance(
                engine, ship, slotX, slotY, fwdX, fwdY, latX, latY, alive, div, myGroup);
        if (engine != null
                && engine.getMapHeight() >= 11500f
                && !divisionInEntryTravelDrive
                && !ship.isRetreating()
                && div.currentIntent != DivisionIntentType.BREAK_OFF_AND_RETIRE) {
            clampToMapBounds(engine, helmSlot, 620f);
        }
        return helmSlot;
    }

    private static Vector2f applyInterDivisionCenterSpacing(
            DivisionState div,
            BattleGroupState myGroup,
            float centerX,
            float centerY,
            float marchDist,
            float marchDirX,
            float marchDirY) {
        float iScale = Math.max(1.0f, CombatPhysicsProfile.getGlobalDivisionIntervalMult());
        float desiredInter = Math.max(400f * iScale, div.divisionInterval);
        for (DivisionState peerDiv : myGroup.divisions) {
            if (peerDiv == null || peerDiv == div || !peerDiv.isCombatEffective()) continue;
            if (peerDiv == div.targetFriendlyDivision) continue;
            float minInter = Math.max(desiredInter, peerDiv.divisionInterval) * 0.85f;
            // Spec 01 C2-INV-29: During pre-contact fleet-formation march, divisions already have edge-to-edge
            // non-overlapping fleetFormationOffsets! Only apply emergency separation when centroids genuinely
            // intrude (< 58% of normal combat interval), preventing 1,200u sideways shoves and ratcheting!
            if (!myGroup.mainBodyContactDeveloped && div.hasFleetFormationOffset && peerDiv.hasFleetFormationOffset) {
                minInter = Math.max(360f * iScale, minInter * 0.58f);
            }
            float rawDx = div.centroid.x - peerDiv.centroid.x;
            float rawDy = div.centroid.y - peerDiv.centroid.y;
            float rawCentroidDist = (float) Math.sqrt(rawDx * rawDx + rawDy * rawDy);
            if (rawCentroidDist > minInter * 1.35f) continue;
            float selfStepX = centerX - div.centroid.x;
            float selfStepY = centerY - div.centroid.y;
            float selfStepLen = (float) Math.sqrt(selfStepX * selfStepX + selfStepY * selfStepY);
            float maxLook = 450f * iScale;
            if (selfStepLen > maxLook && selfStepLen > 1f) {
                selfStepX = (selfStepX / selfStepLen) * maxLook;
                selfStepY = (selfStepY / selfStepLen) * maxLook;
            }
            float selfX = div.centroid.x + selfStepX * 0.35f;
            float selfY = div.centroid.y + selfStepY * 0.35f;
            float peerRefX = peerDiv.centroid.x;
            float peerRefY = peerDiv.centroid.y;
            if (peerDiv.stationPoint != null && (peerDiv.stationPoint.x != 0f || peerDiv.stationPoint.y != 0f)) {
                float pStepX = peerDiv.stationPoint.x - peerDiv.centroid.x;
                float pStepY = peerDiv.stationPoint.y - peerDiv.centroid.y;
                float pStepLen = (float) Math.sqrt(pStepX * pStepX + pStepY * pStepY);
                if (pStepLen > maxLook && pStepLen > 1f) {
                    pStepX = (pStepX / pStepLen) * maxLook;
                    pStepY = (pStepY / pStepLen) * maxLook;
                }
                peerRefX += pStepX * 0.35f;
                peerRefY += pStepY * 0.35f;
            }
            float idx = selfX - peerRefX;
            float idy = selfY - peerRefY;
            float iDist = (float) Math.sqrt(idx * idx + idy * idy);
            if (iDist > 1f && iDist < minInter) {
                float push = Math.min(420f * iScale, (minInter - iDist) * 0.55f);
                float px = (idx / iDist) * push;
                float py = (idy / iDist) * push;
                if (marchDist > 180f) {
                    float dot = px * marchDirX + py * marchDirY;
                    if (dot < 0f) {
                        px -= dot * marchDirX;
                        py -= dot * marchDirY;
                    }
                }
                centerX += px;
                centerY += py;
            }
        }

        if (div.archetype != null
                && (div.archetype.isFrigateArchetype() || div.archetype.isPhaseArchetype())
                && myGroup.mainEffortDivision != null
                && myGroup.mainEffortDivision != div
                && myGroup.mainEffortDivision != div.targetFriendlyDivision
                && myGroup.mainEffortDivision.isCombatEffective()) {
            Vector2f mainPos = myGroup.mainEffortDivision.centroid;
            float mdx = div.centroid.x - mainPos.x;
            float mdy = div.centroid.y - mainPos.y;
            float mDist = (float) Math.sqrt(mdx * mdx + mdy * mdy);
            float minClearance = Math.max(550f, Math.max(div.divisionInterval * 0.80f, div.standoffRange * 0.75f));
            if (mDist > 1f && mDist < minClearance) {
                float push = Math.min(500f, (minClearance - mDist) * 0.70f);
                float px = (mdx / mDist) * push;
                float py = (mdy / mDist) * push;
                if (marchDist > 180f) {
                    float dot = px * marchDirX + py * marchDirY;
                    if (dot < 0f) {
                        px -= dot * marchDirX;
                        py -= dot * marchDirY;
                    }
                }
                centerX += px;
                centerY += py;
            }
        }
        return new Vector2f(centerX, centerY);
    }

    private static boolean isDivisionInEntryTravelDrive(List<ShipAPI> alive) {
        for (int i = 0; i < alive.size(); i++) {
            ShipAPI m = alive.get(i);
            if (m != null && m.getFullTimeDeployed() < 8.5f && m.getTravelDrive() != null && m.getTravelDrive().isActive()) {
                return true;
            }
        }
        return false;
    }

    private static void updateDivisionFormationHeading(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            Vector2f rawCenter,
            int shipIdx,
            boolean divisionInEntryTravelDrive,
            boolean uncapturedObjectiveMarch,
            float marchDist,
            float marchDirX,
            float marchDirY) {
        float desiredFwdX = 0f;
        float desiredFwdY = OtcAI.getBattleGroupForwardDirY(myGroup);
        if (divisionInEntryTravelDrive) {
            if (div.pursuitSpawnZone < 0) {
                desiredFwdX = 1f;
                desiredFwdY = 0f;
            } else if (div.pursuitSpawnZone > 0) {
                desiredFwdX = -1f;
                desiredFwdY = 0f;
            }
        } else {
            boolean longFlankOrScreenMarch = (div.currentIntent == DivisionIntentType.WORK_FLANK
                    || div.currentIntent == DivisionIntentType.TAKE_SCREENING_STATION
                    || div.currentIntent == DivisionIntentType.REINFORCE_DIVISION
                    || div.hasRouteWaypoint)
                    && marchDist > 680f;
            boolean preContactFleetLineMarch = myGroup != null
                    && !myGroup.mainBodyContactDeveloped
                    && div.hasFleetFormationOffset
                    && !uncapturedObjectiveMarch
                    && !OtcAI.isPursuitBattle(engine, myGroup)
                    && div.localEnemyStrength < 6f
                    && div.incomingInRangeFirepower <= 0f
                    && div.currentIntent != DivisionIntentType.TAKE_AND_HOLD
                    && div.currentIntent != DivisionIntentType.WORK_FLANK
                    && div.currentIntent != DivisionIntentType.TAKE_SCREENING_STATION
                    && div.currentIntent != DivisionIntentType.REINFORCE_DIVISION
                    && div.currentIntent != DivisionIntentType.HAUL_OUT_TO_VENT
                    && div.currentIntent != DivisionIntentType.BREAK_OFF_AND_RETIRE
                    && !div.hasRouteWaypoint;
            if (div.targetEnemyDivision != null && !(uncapturedObjectiveMarch && marchDist > 450f)) {
                Vector2f visEnemy = OtcAI.getVisibleCentroidForSide(engine, div.side, div.targetEnemyDivision);
                float dx = visEnemy.x - div.centroid.x;
                float dy = visEnemy.y - div.centroid.y;
                float len = (float) Math.sqrt(dx * dx + dy * dy);
                if (longFlankOrScreenMarch && len > 1350f && marchDist > 1f) {
                    float mx = marchDirX * 0.72f + (len > 1f ? (dx / len) * 0.28f : 0f);
                    float my = marchDirY * 0.72f + (len > 1f ? (dy / len) * 0.28f : 0f);
                    float mLen = (float) Math.sqrt(mx * mx + my * my);
                    if (mLen > 0.001f) {
                        desiredFwdX = mx / mLen;
                        desiredFwdY = my / mLen;
                    }
                } else if (len > 1f) {
                    desiredFwdX = dx / len;
                    desiredFwdY = dy / len;
                }
            } else if (preContactFleetLineMarch) {
                // Spec 01 C2-INV-29: During pre-contact fleet-formation advance, lock formationHeading toward the
                // expected enemy front (echelonAxis / map front), NEVER slewing 90 deg sideways toward a laterally
                // shifted station point! Ships strafe smoothly into their lateral lane with bows facing the enemy.
                if (myGroup.echelonFrameInitialized
                        && (Math.abs(myGroup.echelonAxisX) > 0.01f || Math.abs(myGroup.echelonAxisY) > 0.01f)) {
                    desiredFwdX = myGroup.echelonAxisX;
                    desiredFwdY = myGroup.echelonAxisY;
                }
            } else if (div.centroid != null && rawCenter != null) {
                float dx = rawCenter.x - div.centroid.x;
                float dy = rawCenter.y - div.centroid.y;
                float len = (float) Math.sqrt(dx * dx + dy * dy);
                if (len > 220f) {
                    desiredFwdX = dx / len;
                    desiredFwdY = dy / len;
                } else if (div.pursuitSpawnZone < 0 && OtcAI.isPursuitBattle(engine, myGroup)) {
                    desiredFwdX = 0.7071f;
                    desiredFwdY = 0.7071f;
                } else if (div.pursuitSpawnZone > 0 && OtcAI.isPursuitBattle(engine, myGroup)) {
                    desiredFwdX = -0.7071f;
                    desiredFwdY = 0.7071f;
                }
            }
        }

        if (!div.formationHeadingInitialized || divisionInEntryTravelDrive) {
            div.formationHeadingX = desiredFwdX;
            div.formationHeadingY = desiredFwdY;
            div.formationHeadingInitialized = true;
        } else if (shipIdx == 0) {
            boolean activelyTradingGunfire = div.targetEnemyDivision != null
                    && !(uncapturedObjectiveMarch && marchDist > 450f)
                    && (div.inRangeFirepowerScore > 0f || div.incomingInRangeFirepower > 10f);
            float minTurnRate = Float.MAX_VALUE;
            if (activelyTradingGunfire) {
                for (int mIdx = 0, mN = div.members.size(); mIdx < mN; mIdx++) {
                    ShipAPI m = div.members.get(mIdx);
                    if (m != null && m.isAlive() && !m.isHulk()) {
                        float tr = m.getMaxTurnRate();
                        if (tr > 1f && tr < minTurnRate) {
                            minTurnRate = tr;
                        }
                    }
                }
            }
            if (activelyTradingGunfire && minTurnRate < 45f) {
                // Wheel Capital/Cruiser/Destroyer battle lines at a physically realizable angular velocity
                // instead of snapping the formation axis 90 deg in 1s and throwing wingmen's slots astern!
                float curDeg = CombatPhysicsProfile.fastAtan2Deg(div.formationHeadingY, div.formationHeadingX);
                float desDeg = CombatPhysicsProfile.fastAtan2Deg(desiredFwdY, desiredFwdX);
                float diff = (desDeg - curDeg) % 360f;
                if (diff > 180f) diff -= 360f;
                if (diff < -180f) diff += 360f;
                float maxStepDeg = Math.max(4.5f, Math.min(20.0f, minTurnRate * 0.45f));
                float step = diff * 0.28f;
                if (step > maxStepDeg) step = maxStepDeg;
                if (step < -maxStepDeg) step = -maxStepDeg;
                float nextDeg = curDeg + step;
                div.formationHeadingX = CombatPhysicsProfile.fastCosDeg(nextDeg);
                div.formationHeadingY = CombatPhysicsProfile.fastSinDeg(nextDeg);
            } else {
                float blend = (div.targetEnemyDivision == null || (uncapturedObjectiveMarch && marchDist > 450f)) ? 0.50f : 0.28f;
                float bx = div.formationHeadingX * (1f - blend) + desiredFwdX * blend;
                float by = div.formationHeadingY * (1f - blend) + desiredFwdY * blend;
                float bLen = (float) Math.sqrt(bx * bx + by * by);
                if (bLen > 0.001f) {
                    div.formationHeadingX = bx / bLen;
                    div.formationHeadingY = by / bLen;
                }
            }
        }
    }

    private static float computeLineStationDepthBias(DivisionState div, boolean closingUp) {
        LineStation lineStation = (div.lineStation != null) ? div.lineStation : LineStation.CENTER;
        if (!closingUp
                && div.targetEnemyDivision == null
                && div.currentIntent != DivisionIntentType.TAKE_AND_HOLD
                && div.currentIntent != DivisionIntentType.HOLD_IN_RESERVE
                && div.currentIntent != DivisionIntentType.HAUL_OUT_TO_VENT
                && div.currentIntent != DivisionIntentType.BREAK_OFF_AND_RETIRE) {
            if (lineStation == LineStation.VAN) return 220f;
            if (lineStation == LineStation.REAR) return -320f;
        }
        return 0f;
    }

    private static int findFlagshipLeadIndex(DivisionState div, List<ShipAPI> alive, int n) {
        if (div.flagship != null) {
            for (int i = 0; i < n; i++) {
                if (alive.get(i) == div.flagship) return i;
            }
        }
        return 0;
    }

    private static int assignDoubleLineReliefSlots(
            DivisionState div,
            DivisionFormation formation,
            ShipAPI ship,
            int shipIdx,
            List<ShipAPI> alive,
            int n,
            float effectiveSlotSpacing,
            float anchorX,
            float anchorY,
            float curCenterX,
            float curCenterY,
            float fwdX,
            float fwdY,
            float latX,
            float latY,
            float[] slotLx,
            float[] slotLy,
            Vector2f[] worldSlots) {
        int frontCount = div.engagementZoneShipCount;
        int reliefCount = div.safeZoneShipCount;
        float reliefDepth = Math.max(440f, div.reliefRankDepth);
        for (int fIdx = 0; fIdx < frontCount; fIdx++) {
            float[] local = computeLocalFormationOffset(formation, fIdx, frontCount, effectiveSlotSpacing);
            slotLx[fIdx] = local[0];
            slotLy[fIdx] = local[1] + 35f;
            worldSlots[fIdx] = new Vector2f(
                    anchorX + latX * slotLx[fIdx] + fwdX * slotLy[fIdx],
                    anchorY + latY * slotLx[fIdx] + fwdY * slotLy[fIdx]);
        }
        for (int rIdx = 0; rIdx < reliefCount; rIdx++) {
            int slotK = frontCount + rIdx;
            float rLat;
            if (reliefCount == 1) {
                float side = DivisionCommanderAI.computeReliefLaneSide(ship, div, latX, latY);
                rLat = side * Math.max(185f, effectiveSlotSpacing * 0.54f);
            } else {
                float baseLat = (rIdx - (reliefCount - 1) * 0.5f) * (effectiveSlotSpacing * 0.86f);
                rLat = baseLat + ((frontCount % 2 == 1) ? (effectiveSlotSpacing * 0.42f) : 0f);
            }
            float rDepth = -reliefDepth;
            slotLx[slotK] = rLat;
            slotLy[slotK] = rDepth;
            worldSlots[slotK] = new Vector2f(
                    curCenterX + latX * rLat + fwdX * rDepth,
                    curCenterY + latY * rLat + fwdY * rDepth);
        }

        int assignedSlotIdx = 0;
        boolean shipInSafeReliefRank = false;
        boolean[] slotTaken = new boolean[n];
        for (int i = 0; i < n; i++) {
            ShipAPI s = alive.get(i);
            ShipRankState rs = (s != null && s.getId() != null)
                    ? div.shipRankStateByShipId.get(s.getId())
                    : ShipRankState.FRONT_ENGAGEMENT;
            boolean isRelief = (rs == ShipRankState.RELIEF_SAFE);
            int startK = isRelief ? frontCount : 0;
            int endK = isRelief ? n : frontCount;
            int bestSlot = startK;
            float bestDistSq = Float.MAX_VALUE;
            for (int k = startK; k < endK; k++) {
                if (slotTaken[k]) continue;
                float dx = s.getLocation().x - worldSlots[k].x;
                float dy = s.getLocation().y - worldSlots[k].y;
                float dSq = dx * dx + dy * dy;
                if (dSq < bestDistSq) {
                    bestDistSq = dSq;
                    bestSlot = k;
                }
            }
            slotTaken[bestSlot] = true;
            if (i == shipIdx) {
                assignedSlotIdx = bestSlot;
                shipInSafeReliefRank = isRelief;
            }
        }
        return assignedSlotIdx | (shipInSafeReliefRank ? 0x8000 : 0);
    }

    private static void computeCantabrianCircleSlot(
            DivisionFormation formation,
            int shipIdx,
            List<ShipAPI> alive,
            DivisionState div,
            float anchorX,
            float anchorY,
            float curCenterX,
            float curCenterY,
            float fwdX,
            float fwdY,
            float latX,
            float latY,
            float effectiveSlotSpacing,
            Vector2f outSlot) {
        Vector2f baseSlot = computeProtectiveOrCircularSlot(
                formation, shipIdx, alive, div, anchorX, anchorY, fwdX, fwdY, latX, latY, effectiveSlotSpacing);
        float relX = baseSlot.x - curCenterX;
        float relY = baseSlot.y - curCenterY;
        float rLen = (float) Math.sqrt(relX * relX + relY * relY);
        float cantX = baseSlot.x;
        float cantY = baseSlot.y;
        if (rLen > 40f) {
            float phase = div.cantabrianPhase;
            float cosP = (float) Math.cos(phase);
            float sinP = (float) Math.sin(phase);
            float rotX = relX * cosP - relY * sinP;
            float rotY = relX * sinP + relY * cosP;
            float tangSign = div.cantabrianOffensive ? 1f : -1f;
            float tangentLead = effectiveSlotSpacing * 0.55f;
            cantX = curCenterX + rotX - (rotY / rLen) * tangSign * tangentLead;
            cantY = curCenterY + rotY + (rotX / rLen) * tangSign * tangentLead;
        }
        outSlot.set(cantX, cantY);
    }

    private static int assignProtectiveCircleSlot(
            DivisionState div,
            int shipIdx,
            List<ShipAPI> alive,
            int n,
            Vector2f[] worldSlots) {
        int coreCount = computeProtectiveCircleCoreCount(n);
        boolean[] isCoreMember = new boolean[n];
        for (int c = 0; c < coreCount; c++) {
            int bestShipIdx = -1;
            float bestPrio = -Float.MAX_VALUE;
            for (int i = 0; i < n; i++) {
                if (isCoreMember[i]) continue;
                float prio = computeProtectiveCircleCorePriority(alive.get(i), div);
                if (prio > bestPrio) {
                    bestPrio = prio;
                    bestShipIdx = i;
                }
            }
            if (bestShipIdx >= 0) {
                isCoreMember[bestShipIdx] = true;
            }
        }
        boolean[] slotTaken = new boolean[n];
        if (isCoreMember[shipIdx]) {
            int coreSlotCursor = 0;
            for (int i = 0; i < n; i++) {
                if (!isCoreMember[i]) continue;
                int slot = Math.min(coreCount - 1, coreSlotCursor++);
                slotTaken[slot] = true;
                if (i == shipIdx) return slot;
            }
        } else {
            for (int c = 0; c < coreCount; c++) {
                slotTaken[c] = true;
            }
            for (int i = 0; i < n; i++) {
                if (isCoreMember[i]) continue;
                ShipAPI s = alive.get(i);
                int bestSlot = coreCount;
                float bestDistSq = Float.MAX_VALUE;
                for (int k = coreCount; k < n; k++) {
                    if (slotTaken[k]) continue;
                    float dx = s.getLocation().x - worldSlots[k].x;
                    float dy = s.getLocation().y - worldSlots[k].y;
                    float dSq = dx * dx + dy * dy;
                    if (dSq < bestDistSq) {
                        bestDistSq = dSq;
                        bestSlot = k;
                    }
                }
                slotTaken[bestSlot] = true;
                if (i == shipIdx) return bestSlot;
            }
        }
        return 0;
    }

    private static float computeConstituentStandoffOffset(DivisionState div, ShipAPI ship) {
        BattlefieldFirepowerEvaluator.ShipFirepowerRose sRose = BattlefieldFirepowerEvaluator.getShipRose(ship);
        float personalRange = (sRose != null && sRose.maxGeneralRange > 150f)
                ? sRose.maxGeneralRange
                : div.avgEngageRange;
        if (personalRange <= 150f || div.avgEngageRange <= 150f) return 0f;
        float rangeDelta = div.avgEngageRange - personalRange;
        float personalLongOffset = Math.max(-210f, Math.min(210f, rangeDelta * 0.42f));
        if (BattlefieldFirepowerEvaluator.isShieldlessArmorTank(ship) && ship.getHullLevel() >= 0.65f) {
            personalLongOffset = Math.min(220f, personalLongOffset + 70f);
        }
        if (sRose != null && sRose.magazineReloadingRatio >= 0.65f) {
            personalLongOffset -= 135f;
        }
        return personalLongOffset;
    }

    private static Vector2f computeMarchingRankDressedSlot(
            CombatEngineAPI engine,
            DivisionState div,
            DivisionFormation formation,
            ShipAPI ship,
            List<ShipAPI> alive,
            int n,
            int leadIdx,
            int assignedSlotIdx,
            float curCenterX,
            float curCenterY,
            float fwdX,
            float fwdY,
            float latX,
            float latY,
            float[] slotLx,
            float[] slotLy,
            float meanSlotLx,
            float meanSlotLy,
            Vector2f[] currentCentroidSlots,
            float marchDist,
            boolean outOfCombatMarch,
            boolean uncapturedObjectiveMarch,
            float slotX,
            float slotY) {
        boolean divUnderPlayerSpatialOrder = div.underDirectObjectiveOrder || div.underDirectWaypointOrder;
        boolean flagshipDetachedOrPilotedAway = div.flagship != null
                && ((div.detachedStragglerIds != null && div.detachedStragglerIds.contains(div.flagship.getId()))
                || (div.directOrderShipIds != null && div.directOrderShipIds.contains(div.flagship.getId()) && !divUnderPlayerSpatialOrder)
                || (divUnderPlayerSpatialOrder && OtcAI.isPlayerManuallyPiloting(engine, div.flagship)));
        ShipAPI refShip = (div.flagship != null && div.flagship.isAlive() && !div.flagship.isHulk()
                && !flagshipDetachedOrPilotedAway)
                ? div.flagship : null;
        // Spec 01 C2-INV-29: Anchor marching rank dressing primarily to the division's formation corridor
        // (curCenter) laterally while using refShip/slowest longitudinal progress, preventing a bumped flagship
        // from pulling the entire division sideways across adjacent fleet lanes!
        float refX;
        float refY;
        float refOffLx;
        float refOffLy;
        if (refShip != null && refShip.getLocation() != null) {
            float curRelS = curCenterX * fwdX + curCenterY * fwdY;
            float curRelP = curCenterX * latX + curCenterY * latY;
            float shipRelS = refShip.getLocation().x * fwdX + refShip.getLocation().y * fwdY;
            float shipRelP = refShip.getLocation().x * latX + refShip.getLocation().y * latY;
            float maxFlagLatPull = Math.max(120f, div.stationSpacing * 0.45f);
            float clampedLatDiff = Math.max(-maxFlagLatPull, Math.min(maxFlagLatPull, shipRelP - curRelP));
            float refP = curRelP + clampedLatDiff * 0.25f;
            float refS = shipRelS * 0.50f + curRelS * 0.50f;
            refX = fwdX * refS + latX * refP;
            refY = fwdY * refS + latY * refP;
            refOffLx = slotLx[leadIdx] * 0.25f + meanSlotLx * 0.75f;
            refOffLy = slotLy[leadIdx] * 0.50f + meanSlotLy * 0.50f;
        } else {
            refX = curCenterX;
            refY = curCenterY;
            refOffLx = meanSlotLx;
            refOffLy = meanSlotLy;
        }

        float minSpd = computeDivisionSustainableSpeed(div, alive);
        float maxSpd = computeDivisionMaxMemberSpeed(div, alive);
        boolean mixedSpeedOutOfCombat = outOfCombatMarch
                && !(div.underDirectObjectiveOrder && uncapturedObjectiveMarch)
                && !div.underDirectWaypointOrder
                && (maxSpd - minSpd) > 16f
                && maxSpd > minSpd * 1.18f
                && (minSpd < 105f || maxSpd > minSpd * 1.38f);
        if (mixedSpeedOutOfCombat) {
            int[] allSlots = (n > 1)
                    ? resolvePersistentSlots(div, alive, leadIdx, currentCentroidSlots, formation)
                    : new int[]{0};
            float refFwdProj = refX * fwdX + refY * fwdY - refOffLy;
            float slowestRankProj = refFwdProj;
            for (int mIdx = 0; mIdx < n; mIdx++) {
                ShipAPI m = alive.get(mIdx);
                if (m == null || !m.isAlive() || m.isHulk() || m.getLocation() == null) continue;
                if (div.detachedStragglerIds != null && div.detachedStragglerIds.contains(m.getId())) continue;
                if (DivisionCommanderAI.distance(m.getLocation(), div.centroid) > div.stationKeepingRadius * 1.35f) continue;
                int mSlot = (mIdx < allSlots.length) ? allSlots[mIdx] : mIdx;
                float mRankProj = (m.getLocation().x * fwdX + m.getLocation().y * fwdY) - slotLy[mSlot];
                if (mRankProj < slowestRankProj) {
                    slowestRankProj = mRankProj;
                }
            }
            float rankPullBack = Math.max(0f, Math.min(340f, refFwdProj - slowestRankProj));
            refX -= fwdX * rankPullBack;
            refY -= fwdY * rankPullBack;
        }

        float relSlotLx = slotLx[assignedSlotIdx] - refOffLx;
        float relSlotLy = slotLy[assignedSlotIdx] - refOffLy;
        float trueRankX = refX + latX * relSlotLx + fwdX * relSlotLy;
        float trueRankY = refY + latY * relSlotLx + fwdY * relSlotLy;

        float errX = ship.getLocation().x - trueRankX;
        float errY = ship.getLocation().y - trueRankY;
        float alongError = errX * fwdX + errY * fwdY;
        float latError = Math.abs(errX * latX + errY * latY);

        float sScale = Math.max(1.0f, CombatPhysicsProfile.getGlobalStationSpacingMult());
        float alongThreshold = (mixedSpeedOutOfCombat ? 15f : 55f) * sScale;
        if (alongError > alongThreshold) {
            float aheadOfShipLead = mixedSpeedOutOfCombat
                    ? Math.min(marchDist, Math.max(45f * sScale, 185f * sScale - alongError * 0.85f - latError * 0.15f))
                    : Math.min(marchDist, Math.max(460f * sScale, 680f * sScale - alongError * 0.40f - latError * 0.15f));
            float dressLead = alongError + aheadOfShipLead;
            if (dressLead < marchDist) {
                slotX = trueRankX + fwdX * dressLead;
                slotY = trueRankY + fwdY * dressLead;
            }
        } else if (latError > 95f * sScale) {
            float lateralDressLead = Math.max(480f * sScale, Math.min(950f * sScale, 1150f * sScale - latError * 0.85f));
            if (marchDist > lateralDressLead) {
                slotX = trueRankX + fwdX * lateralDressLead;
                slotY = trueRankY + fwdY * lateralDressLead;
            }
        }
        return new Vector2f(slotX, slotY);
    }

    /**
     * Returns true when {@code div} is marching out of combat (no weapons in range, not taking fire, low engagement level,
     * and enemy main body still outside standoff approach horizon), so mixed-speed divisions pace to their slowest member.
     * Once combat opens up, returns false ("all bets are off").
     */
    public static boolean isDivisionInOutOfCombatMarch(CombatEngineAPI engine, DivisionState div) {
        if (div == null) return false;
        // Spec 01 C2-INV-28: Mixed-speed carrier divisions (e.g., 21 su/s supercarrier + 56 su/s escort Herons)
        // launch fighters from 7,000u+ away; keep formation speed pacing active unless the carrier HULLS themselves
        // face direct surface threat or are executing a withdrawal/vent maneuver!
        if (div.archetype != null && div.archetype.isCarrierArchetype()) {
            if (div.incomingInRangeFirepower > 2f || div.localEnemyStrength >= 6f) {
                return false;
            }
            if (div.currentIntent == DivisionIntentType.HAUL_OUT_TO_VENT
                    || div.currentIntent == DivisionIntentType.BREAK_OFF_AND_RETIRE
                    || div.currentIntent == DivisionIntentType.RUN_THE_GAUNTLET) {
                return false;
            }
            return true;
        }
        if (div.inRangeFirepowerScore > 0f
                || div.incomingInRangeFirepower > 2f
                || div.engagementLevel >= 0.12f
                || div.localEnemyStrength >= 6f) {
            return false;
        }
        if (div.currentIntent == DivisionIntentType.HAUL_OUT_TO_VENT
                || div.currentIntent == DivisionIntentType.BREAK_OFF_AND_RETIRE
                || div.currentIntent == DivisionIntentType.TOT_ALPHA_STRIKE
                || div.currentIntent == DivisionIntentType.TOT_MISSILE_STRIKE
                || div.currentIntent == DivisionIntentType.PRESS_HOME
                || div.currentIntent == DivisionIntentType.GIVE_GENERAL_CHASE) {
            return false;
        }
        if (div.targetEnemyDivision != null && div.targetEnemyDivision.isCombatEffective() && div.centroid != null) {
            Vector2f visE = OtcAI.getVisibleCentroidForSide(engine, div.side, div.targetEnemyDivision);
            float distE = DivisionCommanderAI.distance(div.centroid, visE);
            if (distE <= Math.max(1450f, div.standoffRange * 1.30f)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Computes the greatest sustainable speed that ALL non-straggler core members of {@code div} can maintain.
     */
    public static float computeDivisionSustainableSpeed(DivisionState div, List<ShipAPI> alive) {
        if (alive == null || alive.isEmpty()) return 100f;
        float minSpd = Float.MAX_VALUE;
        for (int i = 0; i < alive.size(); i++) {
            ShipAPI s = alive.get(i);
            if (s == null || !s.isAlive() || s.isHulk()) continue;
            if (div != null && div.detachedStragglerIds != null && div.detachedStragglerIds.contains(s.getId())) continue;
            float spd = Math.max(20f, ShipCaptainAI.resolveUngovernedMaxSpeed(s));
            if (spd < minSpd) {
                minSpd = spd;
            }
        }
        return minSpd < Float.MAX_VALUE ? minSpd : 100f;
    }

    public static float computeDivisionMaxMemberSpeed(DivisionState div, List<ShipAPI> alive) {
        if (alive == null || alive.isEmpty()) return 100f;
        float maxSpd = 20f;
        for (int i = 0; i < alive.size(); i++) {
            ShipAPI s = alive.get(i);
            if (s == null || !s.isAlive() || s.isHulk()) continue;
            if (div != null && div.detachedStragglerIds != null && div.detachedStragglerIds.contains(s.getId())) continue;
            float spd = Math.max(20f, ShipCaptainAI.resolveUngovernedMaxSpeed(s));
            if (spd > maxSpd) {
                maxSpd = spd;
            }
        }
        return maxSpd;
    }

    /**
     * Fleet-wide Helmsmanship Anti-Collision: inspects both intra-division peers and friendly ships in other divisions
     * across {@code myGroup}. If another friendly ship sits on {@code (slotX, slotY)} or lies directly in {@code ship}'s
     * travel chord / velocity vector toward {@code (slotX, slotY)}, deflects the slot laterally around the friendly hull
     * and prevents rear-ending slower friendly ships!
     */
    private static Vector2f applyFleetHelmsmanshipVectorAvoidance(
            CombatEngineAPI engine,
            ShipAPI ship,
            float slotX,
            float slotY,
            float fwdX,
            float fwdY,
            float latX,
            float latY,
            List<ShipAPI> alive,
            DivisionState div,
            BattleGroupState myGroup) {
        if (ship == null || ship.getLocation() == null) {
            return new Vector2f(slotX, slotY);
        }
        float sx = ship.getLocation().x;
        float sy = ship.getLocation().y;
        float myR = Math.max(40f, CombatPhysicsProfile.resolvePhysicalShieldOrHullRadius(ship));
        float toSlotX = slotX - sx;
        float toSlotY = slotY - sy;
        float distToSlot = (float) Math.sqrt(toSlotX * toSlotX + toSlotY * toSlotY);
        float dirX = distToSlot > 1f ? (toSlotX / distToSlot) : fwdX;
        float dirY = distToSlot > 1f ? (toSlotY / distToSlot) : fwdY;
        float perpX = -dirY;
        float perpY = dirX;

        float vx = (ship.getVelocity() != null) ? ship.getVelocity().x : 0f;
        float vy = (ship.getVelocity() != null) ? ship.getVelocity().y : 0f;
        float mySpd = (float) Math.sqrt(vx * vx + vy * vy);
        float cpaHorizonSec = CombatPhysicsProfile.hasExtremeInertia(ship)
                ? Math.max(2.6f, Math.min(5.8f, CombatPhysicsProfile.computeStoppingTime(mySpd, ship.getDeceleration()) * 0.45f))
                : 2.6f;

        if (myGroup != null && myGroup.divisions != null) {
            for (int dIdx = 0; dIdx < myGroup.divisions.size(); dIdx++) {
                DivisionState otherDiv = myGroup.divisions.get(dIdx);
                if (otherDiv == null) continue;
                List<ShipAPI> members = otherDiv.getAliveMembers();
                for (int i = 0; i < members.size(); i++) {
                    ShipAPI other = members.get(i);
                    if (other == null || other == ship || !other.isAlive() || other.isHulk() || other.isFighter() || other.getLocation() == null) {
                        continue;
                    }
                    boolean sameDiv = (otherDiv == div);
                    float otherR = Math.max(40f, CombatPhysicsProfile.resolvePhysicalShieldOrHullRadius(other));
                    float combinedR = myR + otherR;
                    float ox = other.getLocation().x;
                    float oy = other.getLocation().y;
                    float ovx = (other.getVelocity() != null) ? other.getVelocity().x : 0f;
                    float ovy = (other.getVelocity() != null) ? other.getVelocity().y : 0f;

                    // 1. Direct intra-division & inter-division physical hull clearance & slot de-confliction:
                    //    Prevents same-division wingmen from hugging oversized dreadnoughts or piling onto overlapping slots!
                    float dsx = sx - ox;
                    float dsy = sy - oy;
                    float curDist = (float) Math.sqrt(dsx * dsx + dsy * dsy);
                    float hullSafeDist = sameDiv ? (combinedR * 0.84f + 20f) : (combinedR * 1.22f + 45f);
                    if (curDist > 1f && curDist < hullSafeDist) {
                        float push = (hullSafeDist - curDist) * (sameDiv ? 0.68f : 0.80f);
                        slotX += (dsx / curDist) * push;
                        slotY += (dsy / curDist) * push;
                    }

                    float slotDx = slotX - ox;
                    float slotDy = slotY - oy;
                    float slotDist = (float) Math.sqrt(slotDx * slotDx + slotDy * slotDy);
                    float minSlotClearance = sameDiv ? (combinedR * 0.82f + 20f) : (combinedR * 1.18f + 45f);
                    if (slotDist > 1f && slotDist < minSlotClearance) {
                        float push = (minSlotClearance - slotDist) * (sameDiv ? 0.68f : 0.80f);
                        slotX += (slotDx / slotDist) * push;
                        slotY += (slotDy / slotDist) * push;
                    }

                    // 2. True Velocity-Vector Closest-Point-of-Approach (CPA) Helmsmanship Avoidance:
                    //    If our relative velocity vector (V_my - V_other) is closing on `other` and will bring our
                    //    hulls within safe clearance inside the next 2.6 seconds, deflect our slot laterally away from
                    //    the collision trajectory!
                    float rvx = vx - ovx;
                    float rvy = vy - ovy;
                    float relSpdSq = rvx * rvx + rvy * rvy;
                    if (relSpdSq > 144f) { // > 12 su/s relative speed
                        float relOx = ox - sx;
                        float relOy = oy - sy;
                        float tca = (relOx * rvx + relOy * rvy) / relSpdSq;
                        if (tca > 0f && tca < cpaHorizonSec) {
                            float cpaX = relOx - rvx * tca;
                            float cpaY = relOy - rvy * tca;
                            float cpaDist = (float) Math.sqrt(cpaX * cpaX + cpaY * cpaY);
                            float safePassDist = combinedR * 1.15f + 38f;
                            if (cpaDist < safePassDist) {
                                float relSpd = (float) Math.sqrt(relSpdSq);
                                float rPerpX = -rvy / relSpd;
                                float rPerpY = rvx / relSpd;
                                float latSigned = relOx * rPerpX + relOy * rPerpY;
                                float avoidSign = (latSigned >= 0f) ? -1f : 1f;
                                float latDeflect = (safePassDist - cpaDist) * 1.25f + 40f;
                                slotX += rPerpX * avoidSign * latDeflect - (rvx / relSpd) * 35f;
                                slotY += rPerpY * avoidSign * latDeflect - (rvy / relSpd) * 35f;
                            }
                        }
                    }
                }
            }
        }
        return new Vector2f(slotX, slotY);
    }

    private static Vector2f computeProtectiveOrCircularSlot(
            DivisionFormation formation,
            int shipIdx,
            List<ShipAPI> alive,
            divisionai.DivisionModel.DivisionState div,
            float anchorX,
            float anchorY,
            float fwdX,
            float fwdY,
            float latX,
            float latY,
            float spacing) {
        float[] local = computeLocalFormationOffset(formation, shipIdx, Math.max(1, alive.size()), spacing);
        return new Vector2f(
                anchorX + latX * local[0] + fwdX * local[1],
                anchorY + latY * local[0] + fwdY * local[1]);
    }

    /** Minimum total-distance gain (su) required before two wingmen swap stations in an established formation. */
    static final float SLOT_SWAP_GAIN_THRESHOLD = 380f;

    /**
     * Returns slot index per ship index in {@code alive} (slot 0 = flagship command slot). Assignments persist in
     * {@link DivisionState#assignedSlotByShipId}. A full greedy re-solve happens only when the formation type,
     * member count, or flagship changes (or a member has no valid stored slot). Otherwise only pairwise swaps that
     * shorten the pair's combined distance to their stations by more than {@link #SLOT_SWAP_GAIN_THRESHOLD} occur.
     */
    static int[] resolvePersistentSlots(
            DivisionState div,
            List<ShipAPI> alive,
            int leadIdx,
            Vector2f[] slotPositions,
            DivisionFormation formation) {
        int n = alive.size();
        int[] result = new int[n];
        String flagId = (leadIdx >= 0 && leadIdx < n && alive.get(leadIdx) != null) ? alive.get(leadIdx).getId() : null;
        boolean structuralChange = div.lastSlotAssignedFormation != formation
                || div.lastSlotAssignedCount != n
                || (flagId != null && !Integer.valueOf(0).equals(div.assignedSlotByShipId.get(flagId)));

        boolean valid = !structuralChange;
        if (valid) {
            boolean[] seen = new boolean[n];
            for (int i = 0; i < n; i++) {
                ShipAPI s = alive.get(i);
                Integer k = (s != null) ? div.assignedSlotByShipId.get(s.getId()) : null;
                if (k == null || k < 0 || k >= n || seen[k] || (i == leadIdx) != (k == 0)) {
                    valid = false;
                    break;
                }
                seen[k] = true;
                result[i] = k;
            }
        }

        if (!valid) {
            // Greedy nearest-station re-solve (flagship holds slot 0)
            boolean[] slotTaken = new boolean[n];
            slotTaken[0] = true;
            result[leadIdx] = 0;
            for (int i = 0; i < n; i++) {
                if (i == leadIdx) continue;
                ShipAPI s = alive.get(i);
                int bestSlot = -1;
                float bestDistSq = Float.MAX_VALUE;
                for (int k = 1; k < n; k++) {
                    if (slotTaken[k]) continue;
                    float dx = s.getLocation().x - slotPositions[k].x;
                    float dy = s.getLocation().y - slotPositions[k].y;
                    float dSq = dx * dx + dy * dy;
                    if (dSq < bestDistSq) {
                        bestDistSq = dSq;
                        bestSlot = k;
                    }
                }
                if (bestSlot < 0) bestSlot = 0;
                slotTaken[bestSlot] = true;
                result[i] = bestSlot;
            }
        } else {
            // Established formation: allow at most one clearly beneficial pairwise swap per evaluation
            float bestGain = SLOT_SWAP_GAIN_THRESHOLD;
            int swapA = -1;
            int swapB = -1;
            for (int a = 0; a < n; a++) {
                if (a == leadIdx) continue;
                for (int b = a + 1; b < n; b++) {
                    if (b == leadIdx) continue;
                    Vector2f pa = alive.get(a).getLocation();
                    Vector2f pb = alive.get(b).getLocation();
                    float cur = dist(pa, slotPositions[result[a]]) + dist(pb, slotPositions[result[b]]);
                    float swapped = dist(pa, slotPositions[result[b]]) + dist(pb, slotPositions[result[a]]);
                    float gain = cur - swapped;
                    if (gain > bestGain) {
                        bestGain = gain;
                        swapA = a;
                        swapB = b;
                    }
                }
            }
            if (swapA >= 0) {
                int t = result[swapA];
                result[swapA] = result[swapB];
                result[swapB] = t;
            }
        }

        div.assignedSlotByShipId.clear();
        for (int i = 0; i < n; i++) {
            ShipAPI s = alive.get(i);
            if (s != null && s.getId() != null) div.assignedSlotByShipId.put(s.getId(), result[i]);
        }
        div.lastSlotAssignedFormation = formation;
        div.lastSlotAssignedCount = n;
        return result;
    }

    private static float dist(Vector2f a, Vector2f b) {
        float dx = a.x - b.x;
        float dy = a.y - b.y;
        return (float) Math.sqrt(dx * dx + dy * dy);
    }

    /**
     * Scope Item 4: Computes the world-space formation slot position for {@code ship} (at index {@code shipIdx}
     * in {@code alive}) anchored around {@code (anchorX, anchorY)} with heading {@code (headingX, headingY)}.
     * Used by initial Fleet-Wide Formation deployment marshalling so divisions deploy directly in formation.
     */
    public static Vector2f computeFormationSlotPositionForAnchor(
            DivisionFormation formation,
            int shipIdx,
            List<ShipAPI> alive,
            ShipAPI ship,
            float anchorX,
            float anchorY,
            float headingX,
            float headingY,
            float spacing) {
        int n = (alive != null) ? alive.size() : 1;
        if (n <= 1) {
            return new Vector2f(anchorX, anchorY);
        }
        float rightX = headingY;
        float rightY = -headingX;
        float[] local = computeLocalFormationOffset(formation, shipIdx, n, Math.max(180f, spacing));
        float lat = local[0];
        float depth = local[1];
        return new Vector2f(
                anchorX + rightX * lat + headingX * depth,
                anchorY + rightY * lat + headingY * depth);
    }

    /**
     * Computes the local (lateralOffset, forwardDepthOffset) in combat units for slot {@code k} of {@code n} ships
     * in the given {@link DivisionFormation}.
     * Slot {@code k = 0} is always the Flagship Command Slot.
     * {@code +lateral} = starboard (right of heading), {@code -lateral} = port (left of heading);
     * {@code +depth} = ahead (toward enemy), {@code -depth} = astern.
     */
    public static float[] computeLocalFormationOffset(
            DivisionFormation formation,
            int k,
            int n,
            float spacing) {
        if (n <= 1) {
            return new float[]{0f, 0f};
        }
        DivisionFormation f = (formation != null) ? formation : DivisionFormation.LINE_ABREAST;
        int rank = (k + 1) / 2;
        float sideSign = (k == 0) ? 0f : ((k % 2 == 1) ? -1f : 1f);

        switch (f) {
            case LINE_ABREAST: {
                // Pure lateral battle line perpendicular to the enemy; flagship in the center
                return new float[]{sideSign * rank * spacing, 0f};
            }
            case LINE_AHEAD: {
                // Single-file column: flagship at the van (k=0, depth=0), wingmen astern in its wake
                return new float[]{0f, -k * (spacing * 0.82f)};
            }
            case FORWARD_WEDGE: {
                // V-wedge pointing forward: flagship at the forward apex (k=0, depth=0), wingmen stepped back on both shoulders
                float lat = sideSign * rank * (spacing * 0.84f);
                float depth = -rank * (spacing * 0.68f);
                return new float[]{lat, depth};
            }
            case REVERSE_WEDGE: {
                // Inverted V-pocket opening toward the enemy: flagship at the rear vertex (k=0), wingmen forward on shoulders
                int maxRank = Math.max(1, n / 2);
                float vertexRear = -maxRank * (spacing * 0.68f);
                float lat = sideSign * rank * (spacing * 0.84f);
                float depth = vertexRear + rank * (spacing * 0.68f);
                return new float[]{lat, depth};
            }
            case ECHELON_LEFT: {
                // Stepped diagonal line back and to port (-lateral) from flagship at front-starboard (k=0, depth=0)
                float step = spacing * 0.72f;
                return new float[]{-k * step, -k * (step * 0.82f)};
            }
            case ECHELON_RIGHT: {
                // Stepped diagonal line back and to starboard (+lateral) from flagship at front-port (k=0, depth=0)
                float step = spacing * 0.72f;
                return new float[]{k * step, -k * (step * 0.82f)};
            }
            case CIRCLE: {
                // All-around defensive ring: flagship at the forward crown (k=0, depth=0), wingmen around the ring behind it
                float radius = Math.max(spacing * 0.65f, (float) ((n * spacing * 0.72f) / (2.0 * Math.PI)));
                double angleFromFwd = (2.0 * Math.PI * k) / n;
                float lat = (float) (Math.sin(angleFromFwd) * radius);
                float depth = (float) ((Math.cos(angleFromFwd) - 1.0) * radius);
                return new float[]{lat, depth};
            }
            case PROTECTIVE_CIRCLE: {
                // Protective Circle for mixed large + small ship divisions:
                // Core slots (0 .. coreCount-1) sit inside the protected center; escort slots (coreCount .. n-1)
                // form a 360-degree outer defensive ring around the center at radius R.
                int coreCount = computeProtectiveCircleCoreCount(n);
                if (k < coreCount) {
                    if (coreCount == 1) {
                        return new float[]{0f, 0f};
                    }
                    float coreLat = (k - (coreCount - 1) * 0.5f) * (spacing * 0.62f);
                    return new float[]{coreLat, 0f};
                }
                int ringCount = Math.max(1, n - coreCount);
                int ringIdx = k - coreCount;
                float radius = Math.max(spacing * 0.82f, (float) ((ringCount * spacing * 0.72f) / (2.0 * Math.PI)));
                double angleFromFwd = (2.0 * Math.PI * ringIdx) / ringCount;
                float lat = (float) (Math.sin(angleFromFwd) * radius);
                float depth = (float) (Math.cos(angleFromFwd) * radius);
                return new float[]{lat, depth};
            }
            case FORWARD_SEMICIRCLE: {
                // Convex dome bowing toward the enemy: flagship at the forward crown (k=0, depth=0), wingmen curving back along +-70 deg arc
                int maxRank = Math.max(1, (n + 1) / 2);
                float radius = Math.max(spacing * 0.85f, maxRank * spacing * 0.82f);
                double maxAngle = Math.toRadians(70.0);
                double theta = (k == 0) ? 0.0 : (sideSign * (rank / (double) maxRank) * maxAngle);
                float lat = (float) (Math.sin(theta) * radius);
                float depth = (float) ((Math.cos(theta) - 1.0) * radius);
                return new float[]{lat, depth};
            }
            case REVERSE_SEMICIRCLE: {
                // Concave crescent opening toward the enemy: flagship at the rear-center base (k=0), wingmen curving forward on both wings
                int maxRank = Math.max(1, (n + 1) / 2);
                float radius = Math.max(spacing * 0.85f, maxRank * spacing * 0.82f);
                double maxAngle = Math.toRadians(70.0);
                double theta = (k == 0) ? 0.0 : (sideSign * (rank / (double) maxRank) * maxAngle);
                float lat = (float) (Math.sin(theta) * radius);
                float depth = (float) (-Math.cos(theta) * radius * 0.55f);
                return new float[]{lat, depth};
            }
            case NONE:
            default: {
                // Loose organic scatter for free maneuver
                float lat = sideSign * rank * (spacing * 0.95f);
                float depth = ((k % 3) - 1) * (spacing * 0.28f);
                return new float[]{lat, depth};
            }
        }
    }

    /**
     * Number of center-protected core slots in {@link DivisionFormation#PROTECTIVE_CIRCLE} for {@code n} ships.
     */
    public static int computeProtectiveCircleCoreCount(int n) {
        if (n <= 4) return 1;
        return Math.max(1, Math.min(3, n / 3));
    }

    /**
     * Priority score for placing a ship in the protected inner core of {@link DivisionFormation#PROTECTIVE_CIRCLE}:
     * larger hulls (Capitals, Cruisers), dedicated carriers, and the division flagship belong in the inner core,
     * while smaller escort hulls (Frigates, Destroyers) belong on the 360-degree outer protective circle.
     */
    public static float computeProtectiveCircleCorePriority(ShipAPI s, DivisionState div) {
        if (s == null) return 0f;
        float score = BattlefieldFirepowerEvaluator.computeEffectiveShipCombatPower(s) * 2.0f;
        if (div != null && s == div.flagship) {
            score += 45f;
        }
        int bays = s.getNumFighterBays();
        if (bays > 0) {
            score += 110f * bays;
        }
        ShipAPI.HullSize hs = s.getHullSize();
        if (hs == ShipAPI.HullSize.CAPITAL_SHIP) {
            score += 400f;
        } else if (hs == ShipAPI.HullSize.CRUISER) {
            score += 240f;
        } else if (hs == ShipAPI.HullSize.DESTROYER) {
            score += 90f;
        } else if (hs == ShipAPI.HullSize.FRIGATE) {
            score += 20f;
        }
        return score;
    }

    public static float resolveEffectiveHullCollisionRadius(ShipAPI s) {
        if (s == null) return 65f;
        float floor = 55f;
        ShipAPI.HullSize hs = s.getHullSize();
        if (hs == ShipAPI.HullSize.CAPITAL_SHIP) floor = 210f;
        else if (hs == ShipAPI.HullSize.CRUISER) floor = 130f;
        else if (hs == ShipAPI.HullSize.DESTROYER) floor = 85f;
        return Math.max(floor, CombatPhysicsProfile.resolvePhysicalHullRadius(s));
    }

    public static void computeStandoffStation(
            CombatEngineAPI engine,
            DivisionState div,
            DivisionState enemyDiv,
            Vector2f outStation) {
        computeStandoffStation(engine, div, enemyDiv, null, outStation);
    }

    public static void computeStandoffStation(
            CombatEngineAPI engine,
            DivisionState div,
            DivisionState enemyDiv,
            BattleGroupState myGroup,
            Vector2f outStation) {
        if (enemyDiv == null) {
            outStation.set(div.centroid);
            return;
        }
        Vector2f visEnemyPos = OtcAI.getVisibleCentroidForSide(engine, div.side, enemyDiv);
        float dx = div.centroid.x - visEnemyPos.x;
        float dy = div.centroid.y - visEnemyPos.y;
        float len = (float) Math.sqrt(dx * dx + dy * dy);
        float now = (engine != null) ? engine.getTotalElapsedTime(false) : 0f;
        float standoff = Math.max(400f, PermanentDivisionManager.resolveEffectiveCombatGunStandoff(div, now));
        if (div != null && div.archetype != null && div.archetype.isCarrierArchetype() && !div.hasExplicitCustomStandoff) {
            standoff = Math.min(standoff, OtcAI.resolveCarrierEffectiveStrikeEnvelope(engine, div));
        }
        boolean enemyIsStation = BattlefieldFirepowerEvaluator.isStationBastionDivision(enemyDiv);
        float wScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        if (!div.archetype.isCarrierArchetype() && div.avgEngageRange > 250f) {
            if (enemyIsStation) {
                // Against a stationary orbital station (which never closes onto our line), clamp non-carrier gun
                // divisions to their actual primary gun envelope so high custom standoff values don't park ships out of range!
                standoff = Math.min(standoff, Math.max(540f, div.avgEngageRange * 0.86f));
            } else if (div.standoffRange <= 1050f * wScale) {
                standoff = Math.min(standoff, Math.max(540f, div.avgEngageRange * 0.88f));
            }
        }
        LineStation lineStation = (div.lineStation != null) ? div.lineStation : LineStation.CENTER;
        boolean isLightOrDdDiv = div.archetype == DivisionArchetype.DESTROYER_DIVISION
                || div.archetype == DivisionArchetype.MISSILE_DESTROYER_DIVISION
                || div.archetype == DivisionArchetype.FRIGATE_DIVISION
                || div.archetype == DivisionArchetype.MISSILE_FRIGATE_DIVISION;
        boolean outmatchedOrFragile = isLightOrDdDiv
                && (div.localForceRatio < 0.95f
                || div.effectiveHpRatio < 0.72f
                || (enemyDiv.totalEffectiveHp > div.totalEffectiveHp * 1.35f && div.totalEffectiveHp > 100f));
        boolean enemyEscapingInPursuit = DivisionState.isDivisionEscapingInPursuit(engine, enemyDiv);
        boolean targetCorneredOrAuxiliary = !div.archetype.isCarrierArchetype()
                && !outmatchedOrFragile
                && !enemyIsStation
                && div.avgFluxLevel < 0.60f
                && (enemyDiv.edgeProximityPinch >= 0.28f
                || enemyDiv.isUnableDivision
                || enemyDiv.retreatingFraction >= 0.35f
                || enemyEscapingInPursuit
                || enemyDiv.combatThreatWeight <= 0.60f);
        if (targetCorneredOrAuxiliary) {
            float refWeaponRange = (div.avgEngageRange > 250f) ? div.avgEngageRange : div.standoffRange;
            standoff = Math.max(480f, Math.min(760f * wScale, refWeaponRange * 0.75f));
        } else if (outmatchedOrFragile && div.avgEngageRange > 250f) {
            // Kite near the outer edge of our own gun envelope (never outside our own weapons!)
            standoff = Math.max(standoff, Math.min(1080f * wScale, div.avgEngageRange * 0.92f));
        } else if (lineStation == LineStation.REAR && !enemyIsStation) {
            standoff = standoff * 1.14f;
            if (!div.archetype.isCarrierArchetype() && div.avgEngageRange > 300f) {
                standoff = Math.min(standoff, div.avgEngageRange * 0.96f);
            }
        } else if (lineStation == LineStation.VAN
                && !enemyIsStation
                && !div.archetype.isCarrierArchetype()
                && div != (myGroup != null ? myGroup.mainEffortDivision : null)
                && div.avgFluxLevel < 0.50f) {
            standoff = Math.max(460f, standoff * 0.92f);
        }
        // Account for the forward hull projection of a multi-ship enemy division's front rank (or a multi-module
        // station's outer ring) ahead of visEnemyPos, AND enforce a strict edge-to-edge minimum center-to-center
        // clearance against EVERY enemy division (including 1-ship Capitals!) so low manual/SO standoff values
        // never place stationPoint inside an enemy Capital's collision radius or reactor death-blast!
        List<ShipAPI> eMembers = enemyDiv.getAliveMembers();
        boolean rammingDivisionActive = div.rammingMode != null
                && div.rammingMode != PermanentDivisionManager.DivisionRammingMode.OFF
                && div.ramCapableMemberCount > 0;
        if (!rammingDivisionActive && !eMembers.isEmpty()) {
            float ux = (len > 1f) ? (dx / len) : 0f;
            float uy = (len > 1f) ? (dy / len) : (div.side == 0 ? -1f : 1f);
            float ownLeadRadius = (div.flagship != null) ? resolveEffectiveHullCollisionRadius(div.flagship) : 95f;
            float fwdRankOffset = (div.activeFormation == DivisionFormation.FORWARD_WEDGE && div.getAliveMembers().size() >= 2)
                    ? Math.min(220f, div.stationSpacing * 0.45f)
                    : 0f;
            boolean hasSoOrLightHull = isLightOrDdDiv;
            if (!hasSoOrLightHull && div.profiles != null) {
                for (ShipCapabilityProfile p : div.profiles) {
                    if (p != null && p.hasSafetyOverrides) {
                        hasSoOrLightHull = true;
                        break;
                    }
                }
            }
            float maxLeadHullClearance = 0f;
            for (int i = 0; i < eMembers.size(); i++) {
                ShipAPI es = eMembers.get(i);
                if (es == null || !OtcAI.isShipVisibleToSide(engine, div.side, es) || es.getLocation() == null) continue;
                if (enemyDiv.detachedStragglerIds != null && enemyDiv.detachedStragglerIds.contains(es.getId())) continue;
                float rx = es.getLocation().x - visEnemyPos.x;
                float ry = es.getLocation().y - visEnemyPos.y;
                if (rx * rx + ry * ry > 900f * 900f) continue;
                float proj = Math.max(0f, rx * ux + ry * uy);
                float eRad = resolveEffectiveHullCollisionRadius(es);
                ShipAPI.HullSize esHs = es.getHullSize();
                boolean esCap = es.isCapital() || esHs == ShipAPI.HullSize.CAPITAL_SHIP;
                boolean esCru = es.isCruiser() || esHs == ShipAPI.HullSize.CRUISER;
                boolean dyingExplosionHazard = (esCap || esCru)
                        && (es.isHulk()
                        || es.getHullLevel() <= 0.22f
                        || (es.getHullLevel() <= 0.32f
                        && es.getFluxTracker() != null
                        && es.getFluxTracker().isOverloadedOrVenting()
                        && es.getFluxLevel() >= 0.72f));
                float gapFloor = (dyingExplosionHazard && hasSoOrLightHull)
                        ? (esCap ? 480f : 310f)
                        : 220f;
                float reqFromVisCenter = proj + eRad + ownLeadRadius + fwdRankOffset + gapFloor;
                if (reqFromVisCenter > maxLeadHullClearance) {
                    maxLeadHullClearance = reqFromVisCenter;
                }
            }
            if (maxLeadHullClearance > standoff) {
                standoff = maxLeadHullClearance;
            }
        }
        if (!targetCorneredOrAuxiliary && len > 1f && (eMembers.size() >= 4 || enemyIsStation)) {
            float ux = dx / len;
            float uy = dy / len;
            float maxEnemyFrontProj = 0f;
            float maxMemberRad = enemyIsStation ? 950f : 680f;
            for (int i = 0; i < eMembers.size(); i++) {
                ShipAPI es = eMembers.get(i);
                if (es == null || !OtcAI.isShipVisibleToSide(engine, div.side, es) || es.getLocation() == null) continue;
                if (enemyDiv.detachedStragglerIds != null && enemyDiv.detachedStragglerIds.contains(es.getId())) continue;
                float rx = es.getLocation().x - visEnemyPos.x;
                float ry = es.getLocation().y - visEnemyPos.y;
                if (rx * rx + ry * ry > maxMemberRad * maxMemberRad) continue;
                float proj = rx * ux + ry * uy + (enemyIsStation ? Math.min(120f, es.getCollisionRadius() * 0.45f) : 0f);
                if (proj > maxEnemyFrontProj) {
                    maxEnemyFrontProj = proj;
                }
            }
            if (maxEnemyFrontProj > 160f) {
                float frontBuffer = Math.min(340f, (maxEnemyFrontProj - 160f) * (enemyIsStation ? 0.72f : 0.58f));
                standoff += frontBuffer;
            }
        }
        if (len > 1f) {
            float rayUx = dx / len;
            float rayUy = dy / len;
            // Multi-division concave frontage deconfliction: when >= 2 in-theater friendly surface divisions share
            // this enemy target in frontal standoff AND their natural approach bearings form a narrow V-cone
            // (< minSepDeg apart), push adjacent rays apart just enough to prevent standoff pileups while preserving
            // natural bearings when divisions are already spread wider (and never perturbing engaged lines for
            // distant out-of-theater strays).
            if (myGroup != null
                    && !div.archetype.isCarrierArchetype()
                    && div.archetype != DivisionArchetype.SERVICE_GROUP
                    && !enemyEscapingInPursuit
                    && len <= standoff * 2.35f + 900f
                    && (div.currentIntent == DivisionIntentType.CLOSE_AND_ENGAGE
                            || div.currentIntent == DivisionIntentType.FORM_LINE_AND_FIX)) {
                float myDeg = CombatPhysicsProfile.fastAtan2Deg(rayUy, rayUx);
                float iScale = Math.max(1.0f, CombatPhysicsProfile.getGlobalDivisionIntervalMult());
                float arcStepUnits = Math.max(680f * iScale, div.divisionInterval * 0.80f);
                float minSepDeg = Math.min(22f, (float) Math.toDegrees(Math.atan2(arcStepUnits, Math.max(680f, standoff))));
                float maxTheaterDist = standoff * 2.35f + 900f;
                float angularPushDeg = 0f;
                for (int i = 0, n = myGroup.divisions.size(); i < n; i++) {
                    DivisionState peer = myGroup.divisions.get(i);
                    if (peer == null || peer == div || !peer.isCombatEffective() || peer.centroid == null) continue;
                    if (peer.archetype != null && (peer.archetype.isCarrierArchetype()
                            || peer.archetype == DivisionArchetype.SERVICE_GROUP)) continue;
                    if (peer.targetEnemyDivision != enemyDiv
                            || (peer.currentIntent != DivisionIntentType.CLOSE_AND_ENGAGE
                                    && peer.currentIntent != DivisionIntentType.FORM_LINE_AND_FIX)) {
                        continue;
                    }
                    float pdx = peer.centroid.x - visEnemyPos.x;
                    float pdy = peer.centroid.y - visEnemyPos.y;
                    float plen = (float) Math.sqrt(pdx * pdx + pdy * pdy);
                    if (plen < 1f || plen > maxTheaterDist) continue;
                    float peerDeg = CombatPhysicsProfile.fastAtan2Deg(pdy / plen, pdx / plen);
                    float diffDeg = myDeg - peerDeg;
                    while (diffDeg > 180f) diffDeg -= 360f;
                    while (diffDeg < -180f) diffDeg += 360f;
                    float absDiff = Math.abs(diffDeg);
                    if (absDiff < minSepDeg) {
                        float sign;
                        if (absDiff > 0.5f) {
                            sign = (diffDeg >= 0f) ? 1f : -1f;
                        } else {
                            sign = (div.divisionNumber >= peer.divisionNumber) ? 1f : -1f;
                        }
                        boolean iAmAnchor = (div == myGroup.mainEffortDivision
                                || div.currentIntent == DivisionIntentType.FORM_LINE_AND_FIX);
                        boolean peerIsAnchor = (peer == myGroup.mainEffortDivision
                                || peer.currentIntent == DivisionIntentType.FORM_LINE_AND_FIX);
                        float share = (iAmAnchor && !peerIsAnchor) ? 0.20f : ((!iAmAnchor && peerIsAnchor) ? 0.80f : 0.50f);
                        angularPushDeg += sign * (minSepDeg - absDiff) * share;
                    }
                }
                if (Math.abs(angularPushDeg) > 0.25f) {
                    angularPushDeg = Math.max(-20f, Math.min(20f, angularPushDeg));
                    float fanDeg = myDeg + angularPushDeg;
                    rayUx = CombatPhysicsProfile.fastCosDeg(fanDeg);
                    rayUy = CombatPhysicsProfile.fastSinDeg(fanDeg);
                }
            }
            outStation.set(
                    visEnemyPos.x + rayUx * standoff,
                    visEnemyPos.y + rayUy * standoff);
            if (!div.archetype.isCarrierArchetype()
                    && !outmatchedOrFragile
                    && (enemyDiv.isUnableDivision || enemyDiv.retreatingFraction >= 0.35f || enemyEscapingInPursuit)) {
                // Press into gun range against an escaping enemy division rather than trailing behind its wake
                outStation.y += 260f;
                if (div.pursuitSpawnZone != 0) {
                    outStation.x -= div.pursuitSpawnZone * 160f;
                }
            }
        } else {
            float backY = (div.side == 0) ? -standoff : standoff;
            outStation.set(visEnemyPos.x, visEnemyPos.y + backY);
        }
        // Concave Salient & Projected Crossfire Pocket Guard:
        // Evaluate TSFC crossfire & counter-attack horizon AT the projected `outStation` BEFORE marching into it
        // (not only after `div.centroid` is already trapped inside a U-pocket!). When `enemyDiv` falls back behind
        // flanking enemy divisions into an L/U salient and the division commander's personality + TSFC horizon
        // rejects pocket entry, pull `outStation` back along `rayU` onto the outer lip of the salient.
        if (!div.archetype.isCarrierArchetype() && engine != null) {
            DivisionMissionType activeM = DivisionCommanderAI.resolveActiveMission(div, now);
            boolean standoffMission = activeM == DivisionMissionType.STANDOFF_ENGAGEMENT
                    || activeM == DivisionMissionType.SCOUTING
                    || div.localForceRatio < 0.95f;
            float effBias = BattlefieldFirepowerEvaluator.resolveEffectivePursuitAggression(div.flagship, div, standoffMission);
            float maxStationCordon = (effBias <= 0.82f) ? 0.28f : (effBias <= 1.12f ? 0.34f : (effBias <= 1.40f ? 0.44f : 0.62f));
            float shieldArc = BattlefieldFirepowerEvaluator.computeDivisionAvgShieldArc(div);
            BattlefieldFirepowerEvaluator.PointFirepowerEval stEval =
                    BattlefieldFirepowerEvaluator.evaluatePoint(engine, div.side, outStation, shieldArc);

            boolean salientPocketRejected = false;
            if (effBias <= 1.40f && len > 1f) {
                boolean fullAssaultOrMopUp = OtcAI.isFullAssaultActive(engine, myGroup)
                        || div.isEliminateEnemyOrder()
                        || (myGroup != null && OtcAI.isEndgameMopUpActive(engine, myGroup, null, now));
                if (!fullAssaultOrMopUp) {
                    float pocketDepth = BattlefieldFirepowerEvaluator.computeEnemyScreeningPocketDepth(
                            engine, div.side, div.centroid, visEnemyPos, null, enemyDiv);
                    float maxPocket = (effBias <= 0.82f ? 180f : (effBias <= 1.12f ? (standoffMission ? 240f : 340f) : 480f)) * wScale;
                    int nAlive = Math.max(1, div.getAliveMembers().size());
                    float divBuf = Math.max(600f, (div.totalEffectiveHp / nAlive) * (effBias <= 1.12f ? 0.42f : 0.58f));
                    float tEsc = (Math.max(40f, div.avgMaxSpeed) / 18f) + (standoffMission ? 5.0f : 3.8f);
                    float minHMult = (effBias <= 0.82f) ? 2.60f : (effBias <= 1.12f ? (standoffMission ? 2.00f : 1.65f) : 1.25f);
                    float tCounter = divBuf / Math.max(1f, stEval.effectiveDanger);

                    salientPocketRejected = (stEval.cordonIndex >= maxStationCordon
                                    && stEval.effectiveDanger >= 35f
                                    && (tCounter < minHMult * tEsc || div.localForceRatio < 1.35f))
                            || (pocketDepth > maxPocket
                                    && (div.localForceRatio < 1.35f || stEval.cordonIndex >= 0.28f));
                }
            }

            if (salientPocketRejected && len > 1f) {
                float pUx = dx / len;
                float pUy = dy / len;
                float step = 300f * wScale;
                float bestX = outStation.x;
                float bestY = outStation.y;
                for (int s = 1; s <= 4; s++) {
                    float candX = outStation.x + pUx * (step * s);
                    float candY = outStation.y + pUy * (step * s);
                    Vector2f candPt = new Vector2f(candX, candY);
                    BattlefieldFirepowerEvaluator.PointFirepowerEval cEval =
                            BattlefieldFirepowerEvaluator.evaluatePoint(engine, div.side, candPt, shieldArc);
                    bestX = candX;
                    bestY = candY;
                    if (cEval.cordonIndex < maxStationCordon && cEval.effectiveDanger < stEval.effectiveDanger * 0.62f) {
                        break;
                    }
                }
                outStation.set(bestX, bestY);
                stEval = BattlefieldFirepowerEvaluator.evaluatePoint(engine, div.side, outStation, shieldArc);
            }

            if (div.crossfireCordonIndex >= 0.28f || (salientPocketRejected && stEval.cordonIndex >= maxStationCordon)) {
                if (div.useConvergence) {
                    BattlefieldFirepowerEvaluator.optimizeConvergenceStation(
                            engine, div, enemyDiv, null, null, visEnemyPos, outStation, 28f, outStation);
                } else {
                    BattlefieldFirepowerEvaluator.optimizeStationAlongArc(
                            engine, div, enemyDiv, visEnemyPos, outStation, 24f, 5, outStation);
                }
            }
        }
    }

    /**
     * Places a reinforcing division on the friendly / low-cordon shoulder of the beleaguered division
     * rather than diving straight onto its centroid inside an L- or U-shaped enemy crossfire pocket.
     */
    static void computeReinforceStation(
            CombatEngineAPI engine,
            DivisionState reinforcer,
            DivisionState friend,
            Vector2f outStation,
            BattleGroupState myGroup) {
        if (friend == null) return;
        if (reinforcer == null) {
            outStation.set(friend.centroid);
            return;
        }
        // Default support offset: 480u toward the reinforcer / friendly reserve side of friend.centroid
        float dx = reinforcer.centroid.x - friend.centroid.x;
        float dy = reinforcer.centroid.y - friend.centroid.y;
        if (myGroup != null) {
            dx = dx * 0.65f + (myGroup.reserveStation.x - friend.centroid.x) * 0.35f;
            dy = dy * 0.65f + (myGroup.reserveStation.y - friend.centroid.y) * 0.35f;
        }
        float len = (float) Math.sqrt(dx * dx + dy * dy);
        float sScale = Math.max(1.0f, CombatPhysicsProfile.getGlobalStationSpacingMult());
        float supportDist = Math.max(420f * sScale, Math.min(680f * sScale, reinforcer.stationSpacing * 1.15f));
        if (len > 1f) {
            outStation.set(
                    friend.centroid.x + (dx / len) * supportDist,
                    friend.centroid.y + (dy / len) * supportDist);
        } else {
            float backY = (reinforcer.side == 0) ? -supportDist : supportDist;
            outStation.set(friend.centroid.x, friend.centroid.y + backY);
        }
        BattlefieldFirepowerEvaluator.optimizeStationAlongArc(
                engine, reinforcer, friend.targetEnemyDivision, friend.centroid, outStation, 50f, 5, outStation);
        clampToMapBounds(engine, outStation, 650f);
    }

    public static void computeScreeningStation(
            CombatEngineAPI engine,
            DivisionState screenDiv,
            DivisionState protectedDiv,
            DivisionState enemyDiv,
            Vector2f outStation,
            int side) {
        if (protectedDiv == null) return;
        float wScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        float standoff = (screenDiv != null) ? Math.max(550f, screenDiv.standoffRange) : 750f;

        // Zero-Bearing-Rate Aegis Picket vs Shoulder-Clear Surface Screen (Spec 01 C2-INV-24):
        //  - For CARRIER protectedDivs or scaled high-speed missile physics (wScale > 1.45, e.g. Better Combat 4x missiles),
        //    center a lone screen directly on the threat line-of-bearing (`lateralOffset = 0`) so missiles/bombers fly
        //    down forward PD throats (~0 deg/s crossing angular rate).
        //  - For engaged direct-fire SURFACE protectedDivs at vanilla/near-vanilla weapon scales (wScale <= 1.45), slide
        //    the screen laterally onto the protected division's firing-corridor shoulder once guns bear or friendly LOF
        //    occlusion registers, so screening frigates never park across friendly cruiser/capital main batteries!
        boolean protectedIsCarrier = protectedDiv.archetype != null && protectedDiv.archetype.isCarrierArchetype();
        boolean multipleScreensOnSameAnchor = ShipCaptainAI.hasSiblingScreenOnSameAnchor(screenDiv, protectedDiv, side);
        boolean surfaceGunsShadowedByScreen = !protectedIsCarrier
                && wScale <= 1.45f
                && protectedDiv.friendlyLofOccludedFraction >= 0.24f
                && protectedDiv.inRangeFirepowerScore > 0.5f;
        float flankSign;
        if (surfaceGunsShadowedByScreen && Math.abs(protectedDiv.friendlyLofUnmaskSign) > 0.5f) {
            // Unmask in the opposite lateral direction of the protected gun line's unmask sign so screen & gun line part cleanly
            flankSign = -protectedDiv.friendlyLofUnmaskSign;
        } else {
            flankSign = (screenDiv != null && screenDiv.consentedWingSide != 0)
                    ? (float) screenDiv.consentedWingSide
                    : ((screenDiv != null && screenDiv.divisionNumber % 2 == 0) ? -1f : 1f);
        }
        float lateralOffset;
        if (surfaceGunsShadowedByScreen) {
            lateralOffset = Math.min(360f, Math.max(220f, protectedDiv.spreadRadius * 0.42f)) * flankSign;
        } else if (multipleScreensOnSameAnchor && screenDiv != null) {
            lateralOffset = Math.max(320f, screenDiv.stationSpacing * 0.75f) * flankSign;
        } else {
            lateralOffset = 0f;
        }

        // Anti-Blink Rear-Guard & Adrift Sister Rescue Screen (Spec 01 C2-INV-17):
        // When protectedDiv suffers an adrift member or unshielded-stern blink infiltration, interpose the escort
        // screen directly between the endangered member and the close-in stern assassin / primary threat rather than
        // parking 600u ahead of the division centroid while blinkers strip exposed engines in the wake!
        ShipAPI crisisAnchor = (protectedDiv.hasAdriftMember
                && protectedDiv.adriftMember != null
                && protectedDiv.adriftMember.isAlive()
                && !protectedDiv.adriftMember.isHulk())
                ? protectedDiv.adriftMember
                : ((protectedDiv.hasRearBlinkOrFlankInfiltration
                && protectedDiv.rearThreatProtectedMember != null
                && protectedDiv.rearThreatProtectedMember.isAlive()
                && !protectedDiv.rearThreatProtectedMember.isHulk())
                ? protectedDiv.rearThreatProtectedMember
                : null);
        if (crisisAnchor != null && crisisAnchor.getLocation() != null) {
            Vector2f aLoc = crisisAnchor.getLocation();
            Vector2f threatPt = (protectedDiv.rearInfiltratorEnemyShip != null
                    && protectedDiv.rearInfiltratorEnemyShip.isAlive()
                    && !protectedDiv.rearInfiltratorEnemyShip.isHulk()
                    && protectedDiv.rearInfiltratorEnemyShip.getLocation() != null)
                    ? protectedDiv.rearInfiltratorEnemyShip.getLocation()
                    : (enemyDiv != null ? OtcAI.getVisibleCentroidForSide(engine, side, enemyDiv) : null);
            if (threatPt != null) {
                float cdx = threatPt.x - aLoc.x;
                float cdy = threatPt.y - aLoc.y;
                float clen = (float) Math.sqrt(cdx * cdx + cdy * cdy);
                if (clen > 1f) {
                    float coverLead = Math.min(Math.max(220f, clen * 0.45f), 420f * Math.min(1.6f, wScale));
                    outStation.set(
                            aLoc.x + (cdx / clen) * coverLead,
                            aLoc.y + (cdy / clen) * coverLead);
                    clampToMapBounds(engine, outStation, 480f);
                    return;
                }
            }
        }

        if (enemyDiv != null) {
            Vector2f visEnemyPos = OtcAI.getVisibleCentroidForSide(engine, side, enemyDiv);
            float dx = visEnemyPos.x - protectedDiv.centroid.x;
            float dy = visEnemyPos.y - protectedDiv.centroid.y;
            float len = (float) Math.sqrt(dx * dx + dy * dy);
            if (len > 1f) {
                float fwdX = dx / len;
                float fwdY = dy / len;
                float latX = -fwdY;
                float latY = fwdX;
                float minEnemyClearance = Math.max(780f * Math.min(2.2f, wScale),
                        (screenDiv != null && screenDiv.avgEngageRange > 250f) ? screenDiv.avgEngageRange * 0.85f : standoff);
                float desiredPicketLead = (wScale > 1.25f)
                        ? Math.max(standoff * 0.78f, Math.min(2100f, 620f * wScale))
                        : standoff * 0.65f;
                float fwdAdvance = Math.min(desiredPicketLead, Math.max(160f * Math.min(2.0f, wScale), len - minEnemyClearance));
                outStation.set(
                        protectedDiv.centroid.x + fwdX * fwdAdvance + latX * lateralOffset,
                        protectedDiv.centroid.y + fwdY * fwdAdvance + latY * lateralOffset);
                return;
            }
        }
        float forwardY = (side == 0) ? standoff * 0.80f : -standoff * 0.80f;
        outStation.set(protectedDiv.centroid.x + lateralOffset, protectedDiv.centroid.y + forwardY);
    }

    public static void computeFlankStation(
            CombatEngineAPI engine,
            DivisionState flankerDiv,
            DivisionState enemyDiv,
            Vector2f outStation,
            BattleGroupState myGroup) {
        Vector2f visEnemyPos = OtcAI.getVisibleCentroidForSide(engine, flankerDiv.side, enemyDiv);
        float weaponRange = (flankerDiv.avgEngageRange > 250f) ? flankerDiv.avgEngageRange : flankerDiv.standoffRange;
        boolean enemyIsLightOrFlanking = (enemyDiv.archetype != null && enemyDiv.archetype.isLightSkirmisherArchetype())
                || enemyDiv.currentIntent == DivisionIntentType.WORK_FLANK;
        boolean targetCorneredOrWeak = enemyDiv.edgeProximityPinch >= 0.25f
                || enemyDiv.isUnableDivision
                || enemyDiv.retreatingFraction >= 0.35f
                || DivisionState.isDivisionEscapingInPursuit(engine, enemyDiv)
                || enemyDiv.combatThreatWeight <= 0.62f
                || enemyIsLightOrFlanking;
        float wScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        float baseFlankRadius = targetCorneredOrWeak
                ? Math.max(540f, Math.min(840f * wScale, weaponRange * 0.78f))
                : Math.max(1250f * wScale, flankerDiv.standoffRange + enemyDiv.spreadRadius * 0.55f + flankerDiv.stationSpacing * 0.65f);
        // Spec 01 C2-INV-19: Zero-Uptime Flank Ring Contraction — if a flanking division has been sitting out of
        // gun range (unengagedFlankDwellSec > 2.5s), progressively contract its flank ring inward to actual weapon
        // reach (0.80x weaponRange) and collapse outer echelon expansion so it engages instead of holding dead space!
        float contractFrac = (flankerDiv.unengagedFlankDwellSec > 2.5f)
                ? Math.min(1.0f, (flankerDiv.unengagedFlankDwellSec - 2.5f) / 4.5f)
                : 0f;
        float contractedGunRadius = Math.max(520f, weaponRange * 0.80f);
        float flankRadius = baseFlankRadius * (1.0f - contractFrac) + Math.min(baseFlankRadius, contractedGunRadius) * contractFrac;
        float mapClampMargin = (enemyDiv.edgeProximityPinch >= 0.22f) ? 360f : 650f;

        // Pincer: an OTC-assigned flank side is measured on the battlegroup's attack axis (fleet centre -> target),
        // so two flankers on opposite sides really do envelop the target from left and right.
        float assignedSide = DivisionCommanderAI.assignedFlankSide(flankerDiv, enemyDiv, myGroup);
        if (flankerDiv.pursuitSpawnZone != 0) {
            assignedSide = flankerDiv.pursuitSpawnZone;
        }
        if (assignedSide != 0f && myGroup != null) {
            float ax = visEnemyPos.x - myGroup.fleetCentroid.x;
            float ay = visEnemyPos.y - myGroup.fleetCentroid.y;
            if (OtcAI.isPursuitBattle(engine, myGroup)) {
                ax = 0f;
                ay = 1f;
            }
            float aLen = (float) Math.sqrt(ax * ax + ay * ay);
            if (aLen > 1f) {
                float fwdX = ax / aLen;
                float fwdY = ay / aLen;
                float perpX = -fwdY;
                float perpY = fwdX;
                // Check if the flanker is still approaching from the front hemisphere of the target division;
                // if so, swing wider laterally so it sweeps around the enemy's outer wing out of contact.
                float relX = flankerDiv.centroid.x - visEnemyPos.x;
                float relY = flankerDiv.centroid.y - visEnemyPos.y;
                float relLen = (float) Math.sqrt(relX * relX + relY * relY);
                float forwardDot = (relLen > 1f) ? ((relX * fwdX + relY * fwdY) / relLen) : -1f;
                // Smoothly ramp lateral/depth flank offsets across forwardDot in [-0.35, +0.05] to prevent ~1,100u step jumps!
                float frontBlend = Math.max(0f, Math.min(1f, (-0.05f - forwardDot) / 0.30f));
                float lateralMult = targetCorneredOrWeak ? 1.0f : (1.0f + 0.28f * frontBlend * (1.0f - contractFrac));
                float depthMult = 0.32f - 0.17f * frontBlend;
                int echIdx = (flankerDiv.otcOrder != null
                        && flankerDiv.otcOrder.type == DivisionModel.OtcOrderType.FLANK
                        && flankerDiv.otcOrder.targetEnemy == enemyDiv)
                        ? Math.max(0, Math.min(4, flankerDiv.otcOrder.flankEchelonIndex))
                        : 0;
                float baseLatVec = flankRadius * lateralMult * assignedSide;
                float baseDepthVec = flankRadius * depthMult;
                if (echIdx > 0 && contractFrac < 0.99f) {
                    // Stagger 2nd+ flankers on the same wing along an echeloned crescent (+22 deg arc step + outer radial step),
                    // collapsing smoothly inward as contractFrac rises so unengaged outer flankers close into weapon reach!
                    float echKeep = 1.0f - contractFrac;
                    float fanDeg = echIdx * 22.0f * echKeep * assignedSide;
                    float cosF = CombatPhysicsProfile.fastCosDeg(fanDeg);
                    float sinF = CombatPhysicsProfile.fastSinDeg(fanDeg);
                    float radScale = 1.0f + echIdx * 0.16f * echKeep;
                    float rotDepth = (baseDepthVec * cosF - baseLatVec * sinF) * radScale;
                    float rotLat = (baseDepthVec * sinF + baseLatVec * cosF) * radScale;
                    baseDepthVec = rotDepth;
                    baseLatVec = rotLat;
                }
                outStation.set(
                        visEnemyPos.x + perpX * baseLatVec + fwdX * baseDepthVec,
                        visEnemyPos.y + perpY * baseLatVec + fwdY * baseDepthVec);
                // Spec 01 C2-INV-19: Warp toward active TSFC Seam Battle Zone lobe peak as contractFrac rises
                if (contractFrac > 0.01f) {
                    DivisionModel.OtcBattleZoneType seamType = (assignedSide > 0f)
                            ? DivisionModel.OtcBattleZoneType.PORT_WING_SECTOR
                            : DivisionModel.OtcBattleZoneType.STARBOARD_WING_SECTOR;
                    DivisionModel.OtcBattleZone seamZone = myGroup.battleZones[seamType.ordinal()];
                    if (seamZone != null && seamZone.active && seamZone.peakIntensity >= 0.24f) {
                        float dSeamToEnemy = DivisionCommanderAI.distance(seamZone.peakPoint, visEnemyPos);
                        if (dSeamToEnemy >= 320f && dSeamToEnemy <= weaponRange * 1.18f) {
                            float seamBlend = 0.35f * contractFrac;
                            outStation.set(
                                    outStation.x * (1f - seamBlend) + seamZone.peakPoint.x * seamBlend,
                                    outStation.y * (1f - seamBlend) + seamZone.peakPoint.y * seamBlend);
                        }
                    }
                }
                // If this flank station lands inside the enemy's active North/South-Center Reinforcement Gate, pull its
                // depth onto the friendly-side gun-range shoulder (<= 0.86x weaponRange) instead of backing into dead space!
                if (BattlefieldFirepowerEvaluator.computeEnemySpawnCorridorDanger(myGroup, outStation) >= 0.20f) {
                    float safeGunShoulder = Math.min(flankRadius, Math.max(520f, weaponRange * 0.86f));
                    Vector2f oppSample = new Vector2f(
                            visEnemyPos.x - perpX * safeGunShoulder * 0.88f * assignedSide - fwdX * safeGunShoulder * 0.32f,
                            visEnemyPos.y - perpY * safeGunShoulder * 0.88f * assignedSide - fwdY * safeGunShoulder * 0.32f);
                    if (BattlefieldFirepowerEvaluator.computeEnemySpawnCorridorDanger(myGroup, oppSample) < 0.16f) {
                        outStation.set(oppSample);
                    } else {
                        outStation.set(
                                visEnemyPos.x + perpX * safeGunShoulder * 0.78f * assignedSide - fwdX * safeGunShoulder * 0.42f,
                                visEnemyPos.y + perpY * safeGunShoulder * 0.78f * assignedSide - fwdY * safeGunShoulder * 0.42f);
                    }
                }
                if (!enemyIsLightOrFlanking) {
                    if (flankerDiv.useConvergence) {
                        BattlefieldFirepowerEvaluator.optimizeConvergenceStation(
                                engine, flankerDiv, enemyDiv, myGroup, null, visEnemyPos, outStation, 52f, outStation);
                    } else {
                        BattlefieldFirepowerEvaluator.optimizeStationAlongArc(
                                engine, flankerDiv, enemyDiv, visEnemyPos, outStation, 48f, 7, outStation);
                    }
                }
                // Spec 01 C2-INV-27/28: Apply spawn-throat guard AFTER arc/convergence optimization so nothing pushes
                // flank stations back beneath incoming enemy spawn waves while reserves remain (>= 3 ships or hazard >= 0.25).
                clampFlankStationOutsideEnemySpawnThroat(myGroup, outStation);
                clampToMapBounds(engine, outStation, mapClampMargin);
                return;
            }
        }

        float dx = visEnemyPos.x - flankerDiv.centroid.x;
        float dy = visEnemyPos.y - flankerDiv.centroid.y;
        float len = (float) Math.sqrt(dx * dx + dy * dy);
        if (len <= 1f) {
            outStation.set(visEnemyPos);
            return;
        }
        // Perpendicular offset to swing around the enemy division's flank, scaled by weapon envelope
        float perpX = -dy / len;
        float perpY = dx / len;
        float sideSign = (flankerDiv.consentedWingSide != 0)
                ? -flankerDiv.consentedWingSide
                : ((flankerDiv.divisionNumber % 2 == 1) ? 1f : -1f);
        // Item D: Check map-edge clearance on both flanks of the enemy division so an autonomous flanker never
        // tries to squeeze into a pinched gap between the enemy and the map wall, and instead swings around the
        // open flank to pin the enemy against the map edge!
        float posClearance = BattlefieldFirepowerEvaluator.computeDirectionalBoundaryClearance(
                engine, visEnemyPos, perpX * sideSign, perpY * sideSign, 200f);
        float negClearance = BattlefieldFirepowerEvaluator.computeDirectionalBoundaryClearance(
                engine, visEnemyPos, -perpX * sideSign, -perpY * sideSign, 200f);
        Vector2f posSample = new Vector2f(visEnemyPos.x + perpX * flankRadius * sideSign, visEnemyPos.y + perpY * flankRadius * sideSign);
        Vector2f negSample = new Vector2f(visEnemyPos.x - perpX * flankRadius * sideSign, visEnemyPos.y - perpY * flankRadius * sideSign);
        float posGate = BattlefieldFirepowerEvaluator.computeEnemySpawnCorridorDanger(myGroup, posSample);
        float negGate = BattlefieldFirepowerEvaluator.computeEnemySpawnCorridorDanger(myGroup, negSample);
        if ((posClearance < 950f && negClearance > posClearance + 400f)
                || (posGate >= 0.14f && posGate > negGate + 0.10f)) {
            sideSign = -sideSign;
        }
        outStation.set(
                visEnemyPos.x + perpX * flankRadius * sideSign,
                visEnemyPos.y + perpY * flankRadius * sideSign);
        if (!enemyIsLightOrFlanking) {
            if (flankerDiv.useConvergence) {
                BattlefieldFirepowerEvaluator.optimizeConvergenceStation(
                        engine, flankerDiv, enemyDiv, myGroup, null, visEnemyPos, outStation, 60f, outStation);
            } else {
                BattlefieldFirepowerEvaluator.optimizeStationAlongArc(
                        engine, flankerDiv, enemyDiv, visEnemyPos, outStation, 55f, 7, outStation);
            }
        }
        clampFlankStationOutsideEnemySpawnThroat(myGroup, outStation);
        clampToMapBounds(engine, outStation, mapClampMargin);
    }

    /**
     * Spec 01 C2-INV-27/28: While enemy reinforcements still hold undeployed reserves (>= 3 ships or hazard >= 0.25),
     * hold flank and strike stations on the friendly side of the enemy spawn-chute throat instead of camping directly
     * beneath incoming spawn waves. Invoked AFTER arc/convergence optimization so nothing pushes the station back in.
     */
    public static void clampFlankStationOutsideEnemySpawnThroat(BattleGroupState myGroup, Vector2f outStation) {
        if (myGroup == null || outStation == null) return;
        if (myGroup.enemyReinforcementHazard < 0.14f) return;
        if (myGroup.enemyUndeployedReserveCount < 3 && myGroup.enemyReinforcementHazard < 0.25f) return;
        float minDanger = (myGroup.enemyUndeployedReserveCount >= 3) ? 0.06f : 0.10f;
        if (BattlefieldFirepowerEvaluator.computeEnemySpawnCorridorDanger(myGroup, outStation) < minDanger) return;
        float mScaleGate = Math.max(1.0f, CombatPhysicsProfile.getGlobalMapScale());
        float throatStandClear = Math.max(1850f * mScaleGate, myGroup.enemySpawnCorridorDepth * 0.76f);
        float safeEdgeY = (myGroup.side == 0)
                ? (myGroup.enemySpawnGateCenter.y - throatStandClear)
                : (myGroup.enemySpawnGateCenter.y + throatStandClear);
        if (myGroup.side == 0 && outStation.y > safeEdgeY) {
            outStation.y = safeEdgeY;
        } else if (myGroup.side == 1 && outStation.y < safeEdgeY) {
            outStation.y = safeEdgeY;
        }
    }

    /**
     * Updates a division's out-of-contact wide-arc route waypoint (div.routeWaypoint).
     * When a division is executing a flank, staging for a strike, seizing an objective, reinforcing,
     * screening, or retiring to vent, and an enemy division / battle line lies across the straight chord
     * from div.centroid to div.stationPoint, projects an intermediate tangent waypoint around the outer
     * perimeter of the enemy threat zone so the division maneuvers out of contact before assuming station.
     */
    public static void updateDivisionOutOfContactRoute(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup) {

        div.routeWaypoint.set(div.stationPoint);
        div.hasRouteWaypoint = false;
        if (enemyGroup == null || enemyGroup.divisions.isEmpty()) return;

        DivisionIntentType intent = div.currentIntent;
        if (intent == DivisionIntentType.CLOSE_UP || intent == DivisionIntentType.RUN_THE_GAUNTLET) {
            return;
        }
        // When marching onto a player-ordered or uncaptured control point, drive directly onto the
        // control point rather than projecting a wide-arc detour around nearby contesting enemies.
        float directObjCutoff = div.underDirectObjectiveOrder ? 2400f : 1350f;
        if (intent == DivisionIntentType.TAKE_AND_HOLD
                && div.targetObjective != null
                && (div.underDirectObjectiveOrder || div.targetObjective.getOwner() != div.side)
                && DivisionCommanderAI.distance(div.centroid, div.stationPoint) <= directObjCutoff) {
            return;
        }

        // Spec 01 C2-INV-13: Heavy battleline divisions (`isDurableLineAnvil` / `isHeavyLineArchetype`) fixing the
        // front (`FORM_LINE_AND_FIX`, `PRESS_HOME`) or closing on an in-sector target (`<= 2,450u * rScale`) advance
        // directly along their battleline bearing rather than projecting wide 2,850u flanking detours, while still
        // skirting intervening enemy divisions on long (> 2,450u) cross-theater transits.
        boolean isHeavyBattlelineDiv = div.isDurableLineAnvil()
                || (div.archetype != null && div.archetype.isHeavyLineArchetype());
        if (isHeavyBattlelineDiv) {
            float rScaleNav = CombatPhysicsProfile.getWeaponRangeScale(engine);
            boolean directAnvilIntent = intent == DivisionIntentType.FORM_LINE_AND_FIX
                    || intent == DivisionIntentType.PRESS_HOME;
            boolean closeInFrontalEngage = (intent == DivisionIntentType.CLOSE_AND_ENGAGE
                    || intent == DivisionIntentType.GIVE_GENERAL_CHASE)
                    && div.targetEnemyDivision != null
                    && DivisionCommanderAI.distance(
                            div.centroid,
                            OtcAI.getVisibleCentroidForSide(engine, div.side, div.targetEnemyDivision))
                    <= Math.max(2450f * rScaleNav, div.standoffRange * 1.70f);
            if (directAnvilIntent || closeInFrontalEngage) {
                return;
            }
        }

        boolean flankTargetIsLightOrFlanking = false;
        if (intent == DivisionIntentType.WORK_FLANK && div.targetEnemyDivision != null) {
            DivisionState fTgt = div.targetEnemyDivision;
            flankTargetIsLightOrFlanking = (fTgt.archetype != null && fTgt.archetype.isLightSkirmisherArchetype())
                    || fTgt.currentIntent == DivisionIntentType.WORK_FLANK;
        }

        // Direct close-in attack intents do not detour around their own attack target once within 2400u,
        // though they still skirt around other intervening enemy divisions on long transits.
        boolean directAttackIntent = (intent == DivisionIntentType.PRESS_HOME
                || intent == DivisionIntentType.FORM_LINE_AND_FIX
                || intent == DivisionIntentType.TOT_MISSILE_STRIKE
                || intent == DivisionIntentType.TOT_ALPHA_STRIKE
                || intent == DivisionIntentType.HARASSING_MISSILE_ATTACK
                || intent == DivisionIntentType.GIVE_GENERAL_CHASE
                || intent == DivisionIntentType.CLOSE_AND_ENGAGE
                || flankTargetIsLightOrFlanking);

        DivisionState ignoreDirectTarget = directAttackIntent ? div.targetEnemyDivision : null;
        DivisionState flankTarget = (intent == DivisionIntentType.WORK_FLANK && !flankTargetIsLightOrFlanking)
                ? div.targetEnemyDivision
                : null;

        float preferredSide = DivisionCommanderAI.assignedFlankSide(div, div.targetEnemyDivision, myGroup);
        if (preferredSide == 0f) {
            preferredSide = div.routeSkirtSide;
        }

        float[] chosenSide = new float[]{preferredSide};
        Vector2f wp = computeOutOfContactRoutePoint(
                engine,
                div.side,
                div.centroid,
                div.stationPoint,
                ignoreDirectTarget,
                flankTarget,
                preferredSide,
                myGroup,
                enemyGroup,
                chosenSide);
        div.routeSkirtSide = chosenSide[0];
        div.routeWaypoint.set(wp);
        div.hasRouteWaypoint = DivisionCommanderAI.distance(div.routeWaypoint, div.stationPoint) > 220f;
    }

    public static Vector2f computeOutOfContactRoutePoint(
            CombatEngineAPI engine,
            int side,
            Vector2f startPos,
            Vector2f goalPos,
            DivisionState ignoreDirectAttackTarget,
            DivisionState flankTargetDiv,
            float preferredSideHint,
            BattleGroupState enemyGroup,
            float[] outChosenSide) {
        return computeOutOfContactRoutePoint(
                engine, side, startPos, goalPos, ignoreDirectAttackTarget, flankTargetDiv,
                preferredSideHint, null, enemyGroup, outChosenSide);
    }

    /**
     * Computes an out-of-contact wide-arc waypoint from startPos (A) to goalPos (B) that skirts around
     * any intervening visible enemy division threat zones and active enemy reinforcement spawn gates.
     *
     * If the straight chord A -> B slices through an enemy threat circle (or enemy battle line cluster),
     * returns a tangent/arc waypoint W at ~52 degrees ahead along the outer perimeter of the obstacle
     * on the open flank side. Once the chord A -> B is clear of enemy threat zones, returns goalPos (B).
     */
    public static Vector2f computeOutOfContactRoutePoint(
            CombatEngineAPI engine,
            int side,
            Vector2f startPos,
            Vector2f goalPos,
            DivisionState ignoreDirectAttackTarget,
            DivisionState flankTargetDiv,
            float preferredSideHint,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup,
            float[] outChosenSide) {

        if (startPos == null || goalPos == null) {
            return goalPos != null ? new Vector2f(goalPos) : new Vector2f();
        }
        List<DivisionState> enemyUnits = (enemyGroup != null)
                ? OtcAI.getEffectiveEnemyDivisions(engine, enemyGroup)
                : java.util.Collections.<DivisionState>emptyList();
        if (enemyUnits.isEmpty()) {
            return new Vector2f(goalPos);
        }

        float chordX = goalPos.x - startPos.x;
        float chordY = goalPos.y - startPos.y;
        float chordLen = (float) Math.sqrt(chordX * chordX + chordY * chordY);
        if (chordLen < 360f) {
            return new Vector2f(goalPos);
        }

        float dirX = chordX / chordLen;
        float dirY = chordY / chordLen;

        // Find the primary visible enemy division whose threat zone blocks the straight segment A -> B
        DivisionState blockingDiv = null;
        Vector2f blockingCenter = null;
        float blockingRadius = 0f;
        float earliestBlockProj = Float.MAX_VALUE;

        for (DivisionState eDiv : enemyUnits) {
            if (eDiv == null || !eDiv.isCombatEffective()) continue;
            if (!OtcAI.isDivisionVisibleToSide(engine, side, eDiv)) continue;
            if (eDiv == ignoreDirectAttackTarget) continue;
            if (ignoreDirectAttackTarget != null && OtcAI.getVisibleTsfPowerForSide(engine, side, eDiv) < 24f) continue;

            Vector2f eCenter = OtcAI.getVisibleCentroidForSide(engine, side, eDiv);
            float distGoalToEnemy = DivisionCommanderAI.distance(goalPos, eCenter);
            float distStartToEnemy = DivisionCommanderAI.distance(startPos, eCenter);

            // Threat avoidance radius: enemy engagement range + spread + out-of-contact buffer (including station Space zone)
            float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
            float threatRadius = Math.max(1150f * rScale, eDiv.avgEngageRange * 1.10f)
                    + Math.min(700f * rScale, eDiv.spreadRadius * 0.70f)
                    + 320f * rScale;
            if (BattlefieldFirepowerEvaluator.isStationBastionDivision(eDiv)) {
                threatRadius = Math.max(threatRadius, eDiv.spaceDominatedRadius + 220f * rScale);
            }
            if (eDiv == flankTargetDiv) {
                // For the enemy division being flanked, keep the avoidance disc just inside the flank station radius
                // so the flanker sweeps around its front/beam out of contact rather than cutting across its nose.
                threatRadius = Math.min(threatRadius, Math.max(850f * rScale, distGoalToEnemy * 0.88f));
            } else if (distGoalToEnemy < 950f * rScale) {
                // If goalPos itself (e.g. a contested Control Point) sits inside or right next to this enemy division,
                // do not detour around goalPos itself — the division must enter goalPos directly!
                continue;
            } else if (distGoalToEnemy < threatRadius + 140f * rScale) {
                // If goalPos sits near the edge of this enemy division, shrink avoidance radius so goalPos remains reachable
                threatRadius = Math.max(700f * rScale, distGoalToEnemy - 140f * rScale);
            }

            // Project eCenter onto segment A -> B
            float relX = eCenter.x - startPos.x;
            float relY = eCenter.y - startPos.y;
            float proj = relX * dirX + relY * dirY;
            if (proj <= 60f || proj >= chordLen - 40f) {
                continue;
            }

            float closestX = startPos.x + dirX * proj;
            float closestY = startPos.y + dirY * proj;
            float perpDist = (float) Math.sqrt(
                    (eCenter.x - closestX) * (eCenter.x - closestX)
                            + (eCenter.y - closestY) * (eCenter.y - closestY));

            if (perpDist < threatRadius * 0.96f && proj < earliestBlockProj) {
                // Also skip if startPos is already closer to goalPos than to eCenter and moving away
                if (distStartToEnemy > distGoalToEnemy && proj > chordLen * 0.75f) {
                    continue;
                }
                earliestBlockProj = proj;
                blockingDiv = eDiv;
                blockingCenter = eCenter;
                blockingRadius = threatRadius;
            }
        }

        if (blockingDiv == null || blockingCenter == null) {
            return new Vector2f(goalPos);
        }

        // Expand obstacle center/radius slightly if adjacent enemy divisions form a contiguous battle line with blockingDiv
        float blockVisTsf = Math.max(1f, OtcAI.getVisibleTsfPowerForSide(engine, side, blockingDiv));
        float clusterX = blockingCenter.x * blockVisTsf;
        float clusterY = blockingCenter.y * blockVisTsf;
        float clusterWeight = blockVisTsf;
        float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        for (DivisionState otherE : enemyUnits) {
                    if (otherE == null || otherE == blockingDiv || !otherE.isCombatEffective()) continue;
            if (!OtcAI.isDivisionVisibleToSide(engine, side, otherE)) continue;
            if (otherE == ignoreDirectAttackTarget) continue;
            Vector2f oPos = OtcAI.getVisibleCentroidForSide(engine, side, otherE);
            float dBetween = DivisionCommanderAI.distance(blockingCenter, oPos);
            if (dBetween < 1850f * rScale) {
                // Project onto A -> B as well
                float oProj = (oPos.x - startPos.x) * dirX + (oPos.y - startPos.y) * dirY;
                if (oProj > 0f && oProj < chordLen) {
                    float w = Math.max(1f, OtcAI.getVisibleTsfPowerForSide(engine, side, otherE)) * 0.55f;
                    clusterX += oPos.x * w;
                    clusterY += oPos.y * w;
                    clusterWeight += w;
                }
            }
        }
        Vector2f obsCenter = new Vector2f(clusterX / clusterWeight, clusterY / clusterWeight);
        float extraClusterSpan = DivisionCommanderAI.distance(obsCenter, blockingCenter);
        float skirtRadius = Math.min(2850f * rScale, blockingRadius + extraClusterSpan * 0.65f + 240f * rScale);

        // Two candidate normals perpendicular to A -> B: +1 (Port / Left of chord) and -1 (Starboard / Right of chord)
        float normX = -dirY;
        float normY = dirX;

        float bestSide = (preferredSideHint != 0f) ? Math.signum(preferredSideHint) : 1f;
        float bestSideScore = -Float.MAX_VALUE;

        for (int sIdx = 0; sIdx < 2; sIdx++) {
            float candidateSide = (sIdx == 0) ? 1f : -1f;
            float candX = obsCenter.x + normX * candidateSide * skirtRadius;
            float candY = obsCenter.y + normY * candidateSide * skirtRadius;
            Vector2f candApex = new Vector2f(candX, candY);

            float score = 0f;
            // 1. Prefer swinging around the OUTSIDE of the enemy fleet centroid rather than between enemy divisions
            if (enemyGroup.totalFriendlyStrength > 0f) {
                score += DivisionCommanderAI.distance(candApex, enemyGroup.fleetCentroid) * 0.42f;
            }
            // 2. Penalize candidate apex if other visible enemy divisions sit near that side
            for (DivisionState otherE : enemyUnits) {
                        if (otherE == null || otherE == blockingDiv || !otherE.isCombatEffective()) continue;
                if (!OtcAI.isDivisionVisibleToSide(engine, side, otherE)) continue;
                Vector2f oPos = OtcAI.getVisibleCentroidForSide(engine, side, otherE);
                float dToCand = DivisionCommanderAI.distance(candApex, oPos);
                if (dToCand < 1900f) {
                    score -= (1900f - dToCand) * 0.65f;
                }
            }
            // 2b. Penalize candidate apex by actual overlapping weapon-arc firepower & L/U crossfire cordon
            BattlefieldFirepowerEvaluator.PointFirepowerEval fpEval =
                    BattlefieldFirepowerEvaluator.evaluatePoint(engine, side, candApex, 180f);
            score -= fpEval.effectiveDanger * 0.42f + fpEval.cordonIndex * 380f;
            if (blockingDiv != null) {
                score += BattlefieldFirepowerEvaluator.evaluateBlindSpotAdvantage(engine, side, blockingDiv, candApex) * 0.85f;
            }
            if (myGroup != null || enemyGroup != null) {
                score += BattlefieldFirepowerEvaluator.evaluateNetSpaceControlAtPoint(
                        engine, side, candApex, myGroup, enemyGroup) * 0.95f;
            }
            // 2c. Strongly avoid detouring across the enemy's active North/South-Center Reinforcement Gate!
            if (myGroup != null && myGroup.enemyReinforcementHazard > 0.12f) {
                float gateHazard = BattlefieldFirepowerEvaluator.computeEnemySpawnCorridorDanger(myGroup, candApex);
                score -= gateHazard * 1550f;
            }
            // 2d. When withdrawing or screening (no offensive attack/flank target), prefer swinging on the friendly-fleet
            // side of the obstacle rather than behind the enemy's northern rear!
            if (myGroup != null && myGroup.totalFriendlyStrength > 0f
                    && ignoreDirectAttackTarget == null && flankTargetDiv == null) {
                score -= DivisionCommanderAI.distance(candApex, myGroup.fleetCentroid) * 0.28f;
            }

            // 3. Shorter tangent geometry from startPos around obsCenter
            float crossStart = (startPos.x - obsCenter.x) * normX * candidateSide
                    + (startPos.y - obsCenter.y) * normY * candidateSide;
            score += crossStart * 0.35f;

            // 4. Hysteresis / OTC flank-side stickiness so units don't flip-flop mid-flank
            if (preferredSideHint != 0f && Math.signum(preferredSideHint) == candidateSide) {
                score += 620f;
            }

            // 5. Penalize proximity to combat map borders
            if (engine != null) {
                float halfW = engine.getMapWidth() * 0.5f - 900f;
                float halfH = engine.getMapHeight() * 0.5f - 900f;
                if (Math.abs(candX) > halfW) {
                    score -= (Math.abs(candX) - halfW) * 1.2f;
                }
                if (Math.abs(candY) > halfH) {
                    score -= (Math.abs(candY) - halfH) * 1.2f;
                }
            }

            if (score > bestSideScore) {
                bestSideScore = score;
                bestSide = candidateSide;
            }
        }

        if (outChosenSide != null && outChosenSide.length > 0) {
            outChosenSide[0] = bestSide;
        }

        // Place waypoint W along the outer perimeter of obsCenter, stepped ~52 degrees ahead along the chosen side arc
        float rx = startPos.x - obsCenter.x;
        float ry = startPos.y - obsCenter.y;
        float rLen = (float) Math.sqrt(rx * rx + ry * ry);
        float ux;
        float uy;
        if (rLen > 1f) {
            ux = rx / rLen;
            uy = ry / rLen;
        } else {
            ux = normX * bestSide;
            uy = normY * bestSide;
        }

        // Tangent vector perpendicular to u that advances toward goalPos around the chosen side
        float t1x = -uy;
        float t1y = ux;
        float t2x = uy;
        float t2y = -ux;
        // Pick the tangent whose projection along (dir + 0.5 * chosenNormal) is positive
        float guideX = dirX + normX * bestSide * 0.65f;
        float guideY = dirY + normY * bestSide * 0.65f;
        float tx;
        float ty;
        if (t1x * guideX + t1y * guideY >= t2x * guideX + t2y * guideY) {
            tx = t1x;
            ty = t1y;
        } else {
            tx = t2x;
            ty = t2y;
        }

        // 52-degree angular step around the perimeter (cos 52° ≈ 0.616, sin 52° ≈ 0.788)
        float stepDirX = 0.616f * ux + 0.788f * tx;
        float stepDirY = 0.616f * uy + 0.788f * ty;
        float stepLen = (float) Math.sqrt(stepDirX * stepDirX + stepDirY * stepDirY);
        if (stepLen > 1e-4f) {
            stepDirX /= stepLen;
            stepDirY /= stepLen;
        }

        Vector2f waypoint = new Vector2f(
                obsCenter.x + stepDirX * skirtRadius,
                obsCenter.y + stepDirY * skirtRadius);
        clampToMapBounds(engine, waypoint, 650f);
        return waypoint;
    }

    static boolean isShipNearVisibleEnemy(
            CombatEngineAPI engine,
            int side,
            Vector2f pos,
            BattleGroupState enemyGroup,
            float radius) {
        if (pos == null || enemyGroup == null) return false;
        float rSq = radius * radius;
        for (DivisionState eDiv : enemyGroup.divisions) {
            if (eDiv == null || !eDiv.isCombatEffective()) continue;
            for (ShipAPI e : eDiv.getAliveMembers()) {
                if (!OtcAI.isShipVisibleToSide(engine, side, e)) continue;
                float dx = pos.x - e.getLocation().x;
                float dy = pos.y - e.getLocation().y;
                if ((dx * dx + dy * dy) <= rSq) {
                    return true;
                }
            }
        }
        return false;
    }

    static void clampToMapBounds(CombatEngineAPI engine, Vector2f pt, float margin) {
        if (engine == null || pt == null) return;
        float maxW = Math.max(2000f, engine.getMapWidth() * 0.5f - margin);
        float maxH = Math.max(2000f, engine.getMapHeight() * 0.5f - margin);
        if (pt.x > maxW) pt.x = maxW;
        if (pt.x < -maxW) pt.x = -maxW;
        if (pt.y > maxH) pt.y = maxH;
        if (pt.y < -maxH) pt.y = -maxH;
    }

    /**
     * Pure read-only slot preview for the Warroom C2 Overlay: writes each alive member's target formation
     * slot world coordinates into {@code outSlotX}/{@code outSlotY} (up to {@code maxOut}) and returns the count.
     */
    public static int computeC2OverlayDivisionSlots(
            DivisionState div,
            List<ShipAPI> alive,
            float[] outSlotX,
            float[] outSlotY,
            int maxOut) {
        if (div == null || alive == null || alive.isEmpty() || outSlotX == null || outSlotY == null) return 0;
        DivisionFormation formation = div.activeFormation != null
                ? div.activeFormation
                : (div.doctrinalFormation != null ? div.doctrinalFormation : DivisionFormation.LINE_ABREAST);
        if (formation == DivisionFormation.NONE || div.inIndividualCombatMovementMode) return 0;

        boolean closingUp = (div.currentIntent == DivisionIntentType.CLOSE_UP);
        float baseSpacing = Math.max(150f, DivisionAutoFormer.resolvePhysicsAwareStationSpacing(div));
        float minHullPairSpacing = DivisionAutoFormer.computeMinHullSafePairSpacing(div);
        float effectiveSlotSpacing = closingUp ? Math.max(minHullPairSpacing, baseSpacing * 0.72f) : baseSpacing;

        Vector2f rawCenter = closingUp
                ? ((div.flagship != null && div.flagship.isAlive() && !div.flagship.isHulk())
                        ? div.flagship.getLocation()
                        : div.centroid)
                : (div.hasRouteWaypoint ? div.routeWaypoint : div.stationPoint);
        if (rawCenter == null || (rawCenter.x == 0f && rawCenter.y == 0f && div.centroid != null)) {
            rawCenter = div.centroid;
        }
        if (rawCenter == null) return 0;

        float centerX = rawCenter.x;
        float centerY = rawCenter.y;
        if (!closingUp && !div.hasRouteWaypoint && div.centroid != null && alive.size() >= 2) {
            float gdx = centerX - div.centroid.x;
            float gdy = centerY - div.centroid.y;
            float mDist = (float) Math.sqrt(gdx * gdx + gdy * gdy);
            float maxLead = Math.max(1450f, effectiveSlotSpacing * 3.2f);
            if (mDist > maxLead) {
                centerX = div.centroid.x + (gdx / mDist) * maxLead;
                centerY = div.centroid.y + (gdy / mDist) * maxLead;
            }
        }

        float fwdX = div.formationHeadingInitialized ? div.formationHeadingX : 0f;
        float fwdY = div.formationHeadingInitialized ? div.formationHeadingY : ((div.side == 0) ? 1f : -1f);
        float fLen = (float) Math.sqrt(fwdX * fwdX + fwdY * fwdY);
        if (fLen > 1e-4f) {
            fwdX /= fLen;
            fwdY /= fLen;
        } else {
            fwdX = 0f;
            fwdY = (div.side == 0) ? 1f : -1f;
        }
        float latX = fwdY;
        float latY = -fwdX;

        int n = Math.min(alive.size(), maxOut);
        Vector2f[] curSlots = new Vector2f[n];
        float curCx = (div.centroid != null) ? div.centroid.x : centerX;
        float curCy = (div.centroid != null) ? div.centroid.y : centerY;
        float[] lxArr = new float[n];
        float[] lyArr = new float[n];
        for (int k = 0; k < n; k++) {
            float[] local = computeLocalFormationOffset(formation, k, n, effectiveSlotSpacing);
            lxArr[k] = local[0];
            lyArr[k] = local[1];
            curSlots[k] = new Vector2f(
                    curCx + latX * local[0] + fwdX * local[1],
                    curCy + latY * local[0] + fwdY * local[1]);
        }
        int leadIdx = findFlagshipLeadIndex(div, alive, n);
        int[] slotByShip = (n > 1) ? resolvePersistentSlots(div, alive.subList(0, n), leadIdx, curSlots, formation) : null;
        for (int i = 0; i < n; i++) {
            int sIdx = (i == leadIdx || slotByShip == null) ? 0 : slotByShip[i];
            if (sIdx < 0 || sIdx >= n) sIdx = i;
            outSlotX[i] = centerX + latX * lxArr[sIdx] + fwdX * lyArr[sIdx];
            outSlotY[i] = centerY + latY * lxArr[sIdx] + fwdY * lyArr[sIdx];
        }
        return n;
    }

}
