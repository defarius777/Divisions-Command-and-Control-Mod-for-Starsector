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

    private static final class DivisionFormationFrame {
        boolean closingUp;
        boolean uncapturedObjectiveMarch;
        float effectiveSlotSpacing;
        Vector2f rawCenter;
        float centerX;
        float centerY;
        DivisionFormation formation;
        float marchDirX;
        float marchDirY;
        float marchDist;
        boolean divisionInEntryTravelDrive;
        float fwdX;
        float fwdY;
        float latX;
        float latY;
        float anchorX;
        float anchorY;
        float curCenterX;
        float curCenterY;
        int n;
        int leadIdx;
        boolean isCircularFormation;
        float[] slotLx;
        float[] slotLy;
        float meanSlotLx;
        float meanSlotLy;
        Vector2f[] worldSlots;
        Vector2f[] currentCentroidSlots;
    }

    /**
     * Spec 01 C2-INV-33: Once-per-division formation pre-pass executed before the per-ship flag loop.
     * Updates {@code div.formationHeadingX/Y}, resolves persistent formation slots ({@code div.assignedSlotByShipId})
     * or double-line relief / offensive-depth slots ({@code div.assignedReliefSlotByShipId}) exactly ONCE per tick,
     * and stamps {@code div.lastSlotPrePassTickTime = now}.
     */
    public static void prepareDivisionFormationForTick(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            List<ShipAPI> alive,
            float now) {
        if (div == null || alive == null || alive.isEmpty()) return;
        prepareDivisionFormationForTickInternal(engine, div, myGroup, alive, now, !Float.isNaN(now));
    }

    private static DivisionFormationFrame prepareDivisionFormationForTickInternal(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            List<ShipAPI> alive,
            float now,
            boolean stampTickTime) {
        DivisionFormationFrame frame = buildFormationFrame(engine, div, myGroup, alive, true);
        int n = frame.n;
        if (!frame.closingUp
                && div.inDoubleLineRelief
                && !frame.isCircularFormation
                && div.depthFormationMode == 1
                && n >= 4) {
            populateOffensiveDepthColumnGeometry(
                    frame.formation, n, frame.effectiveSlotSpacing,
                    frame.anchorX, frame.anchorY, frame.fwdX, frame.fwdY, frame.latX, frame.latY,
                    frame.slotLx, frame.slotLy, frame.worldSlots);
            resolveOffensiveDepthColumnSlots(div, alive, n, frame.leadIdx, frame.worldSlots);
        } else if (!frame.closingUp
                && div.inDoubleLineRelief
                && !frame.isCircularFormation
                && n >= 2
                && div.engagementZoneShipCount >= 1
                && div.safeZoneShipCount >= 1
                && div.engagementZoneShipCount + div.safeZoneShipCount == n) {
            populateDoubleLineReliefGeometry(
                    div, frame.formation, null, alive, n, frame.effectiveSlotSpacing,
                    frame.anchorX, frame.anchorY, frame.fwdX, frame.fwdY, frame.latX, frame.latY,
                    frame.slotLx, frame.slotLy, frame.worldSlots);
            resolveDoubleLineReliefSlots(div, alive, n, frame.worldSlots);
        } else if (!frame.closingUp
                && frame.isCircularFormation
                && div.cantabrianCircleActive
                && n >= 3) {
            // Cantabrian Circle assigns slots directly by shipIdx without mutating persistent slot maps.
        } else if (frame.formation == DivisionFormation.PROTECTIVE_CIRCLE && n > 1) {
            // Protective Circle is purely deterministic from alive members and worldSlots.
        } else {
            resolvePersistentSlots(div, alive, frame.leadIdx, frame.currentCentroidSlots, frame.formation);
        }
        if (stampTickTime) {
            div.lastSlotPrePassTickTime = now;
        }
        return frame;
    }

    private static DivisionFormationFrame buildFormationFrame(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            List<ShipAPI> alive,
            boolean updateHeading) {
        DivisionFormationFrame frame = new DivisionFormationFrame();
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
                    && (div.detachedStragglerIds == null || !div.detachedStragglerIds.contains(div.flagship.getId())))
                    ? div.flagship.getLocation()
                    : div.centroid;
        } else if (div.hasRouteWaypoint) {
            rawCenter = div.routeWaypoint;
        } else {
            rawCenter = div.stationPoint;
        }
        if (rawCenter == null) {
            rawCenter = (div.centroid != null) ? div.centroid : new Vector2f(0f, 0f);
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
        if (updateHeading || !div.formationHeadingInitialized) {
            updateDivisionFormationHeading(
                    engine, div, myGroup, rawCenter, divisionInEntryTravelDrive,
                    uncapturedObjectiveMarch, marchDist, marchDirX, marchDirY);
        }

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
            float[] local = computeLocalFormationOffset(div, formation, k, n, effectiveSlotSpacing);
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

        frame.closingUp = closingUp;
        frame.uncapturedObjectiveMarch = uncapturedObjectiveMarch;
        frame.effectiveSlotSpacing = effectiveSlotSpacing;
        frame.rawCenter = rawCenter;
        frame.centerX = centerX;
        frame.centerY = centerY;
        frame.formation = formation;
        frame.marchDirX = marchDirX;
        frame.marchDirY = marchDirY;
        frame.marchDist = marchDist;
        frame.divisionInEntryTravelDrive = divisionInEntryTravelDrive;
        frame.fwdX = fwdX;
        frame.fwdY = fwdY;
        frame.latX = latX;
        frame.latY = latY;
        frame.anchorX = anchorX;
        frame.anchorY = anchorY;
        frame.curCenterX = curCenterX;
        frame.curCenterY = curCenterY;
        frame.n = n;
        frame.leadIdx = findFlagshipLeadIndex(div, alive, n);
        frame.isCircularFormation = (formation == DivisionFormation.CIRCLE
                || formation == DivisionFormation.PROTECTIVE_CIRCLE);
        frame.slotLx = slotLx;
        frame.slotLy = slotLy;
        frame.meanSlotLx = meanSlotLx;
        frame.meanSlotLy = meanSlotLy;
        frame.worldSlots = worldSlots;
        frame.currentCentroidSlots = currentCentroidSlots;
        return frame;
    }

    private static boolean hasValidPreResolvedSlotStateForNullEngine(
            DivisionState div,
            List<ShipAPI> alive,
            int safeShipIdx) {
        int n = alive.size();
        if (n <= 0) return true;
        boolean closingUp = (div.currentIntent == DivisionIntentType.CLOSE_UP);
        DivisionFormation formation = div.activeFormation != null
                ? div.activeFormation
                : (div.doctrinalFormation != null ? div.doctrinalFormation : DivisionFormation.LINE_ABREAST);
        boolean isCircularFormation = (formation == DivisionFormation.CIRCLE
                || formation == DivisionFormation.PROTECTIVE_CIRCLE);
        int leadIdx = findFlagshipLeadIndex(div, alive, n);
        if (!closingUp && div.inDoubleLineRelief && !isCircularFormation && div.depthFormationMode == 1 && n >= 4) {
            return tryReadPreResolvedOffensiveDepthSlot(div, alive, n, leadIdx, safeShipIdx) >= 0;
        }
        if (!closingUp
                && div.inDoubleLineRelief
                && !isCircularFormation
                && n >= 2
                && div.engagementZoneShipCount >= 1
                && div.safeZoneShipCount >= 1
                && div.engagementZoneShipCount + div.safeZoneShipCount == n) {
            return tryReadPreResolvedDoubleLineReliefSlot(div, alive, n, div.engagementZoneShipCount, safeShipIdx) >= 0;
        }
        if ((!closingUp && isCircularFormation && div.cantabrianCircleActive && n >= 3)
                || (formation == DivisionFormation.PROTECTIVE_CIRCLE && n > 1)) {
            return true;
        }
        return tryReadValidPersistentSlots(div, alive, leadIdx, formation) != null;
    }

    public static Vector2f computeShipFormationSlot(
            CombatEngineAPI engine,
            ShipAPI ship,
            int shipIdx,
            List<ShipAPI> alive,
            DivisionState div,
            BattleGroupState myGroup) {
        float now = (engine != null) ? engine.getTotalElapsedTime(false) : Float.NaN;
        return computeShipFormationSlot(engine, ship, shipIdx, alive, div, myGroup, now);
    }

    public static Vector2f computeShipFormationSlot(
            CombatEngineAPI engine,
            ShipAPI ship,
            int shipIdx,
            List<ShipAPI> alive,
            DivisionState div,
            BattleGroupState myGroup,
            float now) {
        if (div == null || alive == null || alive.isEmpty()) {
            return (ship != null && ship.getLocation() != null)
                    ? new Vector2f(ship.getLocation())
                    : new Vector2f(0f, 0f);
        }
        int safeShipIdx = Math.max(0, Math.min(alive.size() - 1, shipIdx));
        boolean hasTickClock = !Float.isNaN(now);
        boolean needsPrePass;
        if (hasTickClock) {
            needsPrePass = Math.abs(now - div.lastSlotPrePassTickTime) > 1e-4f;
        } else if (!div.formationHeadingInitialized) {
            needsPrePass = true;
        } else if (div.lastSlotPrePassTickTime < -900f) {
            needsPrePass = (safeShipIdx == 0) || !hasValidPreResolvedSlotStateForNullEngine(div, alive, safeShipIdx);
        } else {
            needsPrePass = false;
        }

        DivisionFormationFrame frame = needsPrePass
                ? prepareDivisionFormationForTickInternal(engine, div, myGroup, alive, now, hasTickClock)
                : buildFormationFrame(engine, div, myGroup, alive, false);

        boolean closingUp = frame.closingUp;
        boolean uncapturedObjectiveMarch = frame.uncapturedObjectiveMarch;
        float effectiveSlotSpacing = frame.effectiveSlotSpacing;
        DivisionFormation formation = frame.formation;
        float marchDist = frame.marchDist;
        boolean divisionInEntryTravelDrive = frame.divisionInEntryTravelDrive;
        float fwdX = frame.fwdX;
        float fwdY = frame.fwdY;
        float latX = frame.latX;
        float latY = frame.latY;
        float anchorX = frame.anchorX;
        float anchorY = frame.anchorY;
        float curCenterX = frame.curCenterX;
        float curCenterY = frame.curCenterY;
        int n = frame.n;
        int leadIdx = frame.leadIdx;
        boolean isCircularFormation = frame.isCircularFormation;
        float[] slotLx = frame.slotLx;
        float[] slotLy = frame.slotLy;
        float meanSlotLx = frame.meanSlotLx;
        float meanSlotLy = frame.meanSlotLy;
        Vector2f[] worldSlots = frame.worldSlots;
        Vector2f[] currentCentroidSlots = frame.currentCentroidSlots;

        int assignedSlotIdx = 0;
        boolean shipInSafeReliefRank = false;
        int[] preResolvedPersistentSlots = null;

        if (!closingUp
                && div.inDoubleLineRelief
                && !isCircularFormation
                && div.depthFormationMode == 1
                && n >= 4) {
            populateOffensiveDepthColumnGeometry(
                    formation, n, effectiveSlotSpacing,
                    anchorX, anchorY, fwdX, fwdY, latX, latY,
                    slotLx, slotLy, worldSlots);
            assignedSlotIdx = tryReadPreResolvedOffensiveDepthSlot(div, alive, n, leadIdx, safeShipIdx);
            if (assignedSlotIdx < 0) {
                int[] resolved = resolveOffensiveDepthColumnSlots(div, alive, n, leadIdx, worldSlots);
                assignedSlotIdx = resolved[safeShipIdx];
            }
        } else if (!closingUp
                && div.inDoubleLineRelief
                && !isCircularFormation
                && n >= 2
                && div.engagementZoneShipCount >= 1
                && div.safeZoneShipCount >= 1
                && div.engagementZoneShipCount + div.safeZoneShipCount == n) {
            populateDoubleLineReliefGeometry(
                    div, formation, ship, alive, n, effectiveSlotSpacing,
                    anchorX, anchorY, fwdX, fwdY, latX, latY,
                    slotLx, slotLy, worldSlots);
            int encoded = tryReadPreResolvedDoubleLineReliefSlot(
                    div, alive, n, div.engagementZoneShipCount, safeShipIdx);
            if (encoded < 0) {
                int[] resolved = resolveDoubleLineReliefSlots(div, alive, n, worldSlots);
                String sId = (ship != null) ? ship.getId() : null;
                boolean isRelief = (sId != null
                        && div.shipRankStateByShipId.get(sId) == ShipRankState.RELIEF_SAFE);
                encoded = resolved[safeShipIdx] | (isRelief ? 0x8000 : 0);
            }
            assignedSlotIdx = encoded & 0x7FFF;
            shipInSafeReliefRank = (encoded & 0x8000) != 0;
        } else if (!closingUp
                && isCircularFormation
                && div.cantabrianCircleActive
                && n >= 3
                && ship != null) {
            assignedSlotIdx = safeShipIdx;
            computeCantabrianCircleSlot(
                    formation, safeShipIdx, alive, div, anchorX, anchorY, curCenterX, curCenterY,
                    fwdX, fwdY, latX, latY, effectiveSlotSpacing, worldSlots[assignedSlotIdx]);
        } else if (formation == DivisionFormation.PROTECTIVE_CIRCLE && n > 1) {
            assignedSlotIdx = assignProtectiveCircleSlot(div, safeShipIdx, alive, n, worldSlots);
        } else {
            preResolvedPersistentSlots = tryReadValidPersistentSlots(div, alive, leadIdx, formation);
            if (preResolvedPersistentSlots == null) {
                preResolvedPersistentSlots = resolvePersistentSlots(div, alive, leadIdx, currentCentroidSlots, formation);
            }
            assignedSlotIdx = preResolvedPersistentSlots[safeShipIdx];
        }

        if (assignedSlotIdx < 0 || assignedSlotIdx >= worldSlots.length) {
            assignedSlotIdx = 0;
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
                && (div.archetype == null || !div.archetype.isCarrierArchetype())
                && (div.currentIntent == null || !div.currentIntent.isWithdrawalOrBreakout())
                && div.currentIntent != DivisionIntentType.TAKE_AND_HOLD
                && div.targetEnemyDivision != null
                && div.centroid != null
                && (engine == null || OtcAI.isDivisionVisibleToSide(engine, div.side, div.targetEnemyDivision))) {
            Vector2f visTargetPos = OtcAI.getVisibleCentroidForSide(engine, div.side, div.targetEnemyDivision);
            if (visTargetPos != null
                    && DivisionCommanderAI.distance(div.centroid, visTargetPos) <= div.avgEngageRange + 950f) {
                float personalLongOffset = computeConstituentStandoffOffset(div, ship);
                slotX += fwdX * personalLongOffset;
                slotY += fwdY * personalLongOffset;
            }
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
                    preResolvedPersistentSlots,
                    curCenterX, curCenterY, fwdX, fwdY, latX, latY,
                    slotLx, slotLy, meanSlotLx, meanSlotLy, currentCentroidSlots,
                    marchDist, outOfCombatMarch, uncapturedObjectiveMarch, slotX, slotY);
            slotX = dressed.x;
            slotY = dressed.y;
        }

        // Intra-division & Inter-division Helmsmanship Anti-Collision
        if (ship != null && ship.getLocation() != null) {
            float repelThreshold = (formation == DivisionFormation.NONE)
                    ? (effectiveSlotSpacing * 0.85f)
                    : (effectiveSlotSpacing * 0.48f);
            for (ShipAPI peer : alive) {
                if (peer == null || peer == ship || !peer.isAlive() || peer.getLocation() == null) continue;
                float pdx = ship.getLocation().x - peer.getLocation().x;
                float pdy = ship.getLocation().y - peer.getLocation().y;
                float pDist = (float) Math.sqrt(pdx * pdx + pdy * pdy);
                if (pDist > 1f && pDist < repelThreshold) {
                    float push = (repelThreshold - pDist) * 0.55f;
                    slotX += (pdx / pDist) * push;
                    slotY += (pdy / pDist) * push;
                }
            }
        }

        Vector2f helmSlot = applyFleetHelmsmanshipVectorAvoidance(
                engine, ship, slotX, slotY, fwdX, fwdY, latX, latY, alive, div, myGroup);
        if (engine != null
                && engine.getMapHeight() >= 11500f
                && !divisionInEntryTravelDrive
                && (ship == null || !ship.isRetreating())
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

    // C2-INV-51: reserve a little interception time ahead of adjacent hulls. Never
    // change the configured station spacing, compress a column or stack large hulls.
    static float coveredEntrySpacing(DivisionState div, List<ShipAPI> wave, DivisionFormation formation,
                                     float spacing) {
        if (formation != DivisionFormation.LINE_ABREAST || wave.size() < 2 || div.isDesignatedReserve
                || div.isUnderAnyPlayerCommandOrder() || !div.directOrderShipIds.isEmpty()
                || div.archetype == null || div.archetype.isCarrierArchetype()
                || div.archetype == DivisionArchetype.SERVICE_GROUP) return spacing;
        float overlap = Float.MAX_VALUE;
        for (int i = 0; i < wave.size(); i++) {
            ShipAPI s = wave.get(i);
            if (DivisionState.isShipUnable(s) || s.getAllWeapons() == null
                    || CombatPhysicsProfile.resolveCollisionRadiusInflation(s) > 1.35f) return spacing;
            float port = 0f, starboard = 0f;
            var guns = s.getAllWeapons();
            for (int j = 0; j < guns.size(); j++) {
                var gun = guns.get(j);
                if (!BattlefieldFirepowerEvaluator.isUsableCombatWeapon(gun) || gun.isDisabled()
                        || gun.isPermanentlyDisabled() || (gun.usesAmmo() && gun.getAmmo() <= 0)
                        || !(gun.hasAIHint(com.fs.starfarer.api.combat.WeaponAPI.AIHints.PD)
                        || gun.hasAIHint(com.fs.starfarer.api.combat.WeaponAPI.AIHints.PD_ONLY)
                        || gun.hasAIHint(com.fs.starfarer.api.combat.WeaponAPI.AIHints.PD_ALSO))) continue;
                float half = 0.5f * gun.getArc();
                if (Math.abs(DivisionFrontageAndStationPipeline.normalizeSignedDeg(gun.getArcFacing() - 65f)) <= half)
                    port = Math.max(port, gun.getRange());
                if (Math.abs(DivisionFrontageAndStationPipeline.normalizeSignedDeg(gun.getArcFacing() + 65f)) <= half)
                    starboard = Math.max(starboard, gun.getRange());
            }
            overlap = Math.min(overlap, Math.min(port, starboard));
        }
        float clearance = Math.max(spacing * 0.78f, DivisionAutoFormer.computeMinHullSafePairSpacing(div));
        float desired = overlap * 0.84f;
        return overlap < clearance ? spacing : Math.min(spacing, Math.max(clearance, desired));
    }

    static boolean isDivisionInEntryTravelDrive(List<ShipAPI> alive) {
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
            if (div.targetEnemyDivision != null && div.centroid != null && !(uncapturedObjectiveMarch && marchDist > 450f)) {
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
        } else {
            boolean activelyTradingGunfire = div.targetEnemyDivision != null
                    && !(uncapturedObjectiveMarch && marchDist > 450f)
                    && (div.inRangeFirepowerScore > 0f || div.incomingInRangeFirepower > 10f);
            float minTurnRate = Float.MAX_VALUE;
            if (activelyTradingGunfire && div.members != null) {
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

    // C2-INV-50: moving recovering ships must not drag their own destination aft.
    // The caller supplies scratch storage; rendering never writes to the division.
    static void computeReliefOrigin(DivisionState div, List<ShipAPI> alive, Vector2f out) {
        out.set(div.centroid);
        if (!div.inDoubleLineRelief || div.depthFormationMode != -1
                || div.currentIntent == DivisionIntentType.CLOSE_UP) return;
        DivisionFormation formation = div.activeFormation != null ? div.activeFormation : div.doctrinalFormation;
        if (formation == DivisionFormation.CIRCLE || formation == DivisionFormation.PROTECTIVE_CIRCLE) return;
        float x = 0f, y = 0f;
        int count = 0;
        for (int i = 0; i < alive.size(); i++) {
            ShipAPI m = alive.get(i);
            if (m == null || m.getId() == null || m.getLocation() == null || m.isRetreating()
                    || DivisionState.isShipUnable(m) || div.shipRankStateByShipId.get(m.getId()) == ShipRankState.RELIEF_SAFE) continue;
            x += m.getLocation().x;
            y += m.getLocation().y;
            count++;
        }
        if (count > 0) out.set(x / count, y / count);
    }

    private static void populateDoubleLineReliefGeometry(
            DivisionState div,
            DivisionFormation formation,
            ShipAPI fallbackShip,
            List<ShipAPI> alive,
            int n,
            float effectiveSlotSpacing,
            float anchorX,
            float anchorY,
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
            float[] local = computeLocalFormationOffset(div, formation, fIdx, frontCount, effectiveSlotSpacing);
            slotLx[fIdx] = local[0];
            slotLy[fIdx] = local[1] + 35f;
            worldSlots[fIdx] = new Vector2f(
                    anchorX + latX * slotLx[fIdx] + fwdX * slotLy[fIdx],
                    anchorY + latY * slotLx[fIdx] + fwdY * slotLy[fIdx]);
        }
        ShipAPI singleReliefShip = null;
        if (reliefCount == 1) {
            for (int i = 0; i < n; i++) {
                ShipAPI cand = alive.get(i);
                if (cand != null && cand.getId() != null
                        && div.shipRankStateByShipId.get(cand.getId()) == ShipRankState.RELIEF_SAFE) {
                    singleReliefShip = cand;
                    break;
                }
            }
            if (singleReliefShip == null) {
                singleReliefShip = (fallbackShip != null) ? fallbackShip : alive.get(n - 1);
            }
        }
        Vector2f front = worldSlots[frontCount];
        computeReliefOrigin(div, alive, front);
        float reliefAnchorX = front.x;
        float reliefAnchorY = front.y;
        for (int rIdx = 0; rIdx < reliefCount; rIdx++) {
            int slotK = frontCount + rIdx;
            float rLat;
            if (reliefCount == 1) {
                float side = DivisionCommanderAI.computeReliefLaneSide(singleReliefShip, div, latX, latY);
                rLat = side * Math.max(185f, effectiveSlotSpacing * 0.54f);
            } else {
                float baseLat = (rIdx - (reliefCount - 1) * 0.5f) * (effectiveSlotSpacing * 0.86f);
                rLat = baseLat + ((frontCount % 2 == 1) ? (effectiveSlotSpacing * 0.42f) : 0f);
            }
            float rDepth = -reliefDepth;
            slotLx[slotK] = rLat;
            slotLy[slotK] = rDepth;
            worldSlots[slotK] = new Vector2f(
                    reliefAnchorX + latX * rLat + fwdX * rDepth,
                    reliefAnchorY + latY * rLat + fwdY * rDepth);
        }
    }

    private static int[] resolveDoubleLineReliefSlots(
            DivisionState div,
            List<ShipAPI> alive,
            int n,
            Vector2f[] worldSlots) {
        int frontCount = div.engagementZoneShipCount;
        int[] prevSlots = new int[n];
        for (int i = 0; i < n; i++) {
            ShipAPI s = alive.get(i);
            String sId = (s != null) ? s.getId() : null;
            Integer prevSlotObj = (sId != null) ? div.assignedReliefSlotByShipId.get(sId) : null;
            prevSlots[i] = (prevSlotObj != null) ? prevSlotObj.intValue() : -1;
        }
        int[] assigned = new int[n];
        boolean[] slotTaken = new boolean[n];
        for (int i = 0; i < n; i++) {
            ShipAPI s = alive.get(i);
            String sId = (s != null) ? s.getId() : null;
            ShipRankState rs = (sId != null)
                    ? div.shipRankStateByShipId.get(sId)
                    : ShipRankState.FRONT_ENGAGEMENT;
            boolean isRelief = (rs == ShipRankState.RELIEF_SAFE);
            int startK = isRelief ? frontCount : 0;
            int endK = isRelief ? n : frontCount;
            int prevSlot = prevSlots[i];
            int bestSlot = -1;
            float bestCost = Float.MAX_VALUE;
            for (int k = startK; k < endK; k++) {
                if (slotTaken[k]) continue;
                float dSq;
                if (s != null && s.getLocation() != null && worldSlots[k] != null) {
                    float dx = s.getLocation().x - worldSlots[k].x;
                    float dy = s.getLocation().y - worldSlots[k].y;
                    dSq = dx * dx + dy * dy;
                } else {
                    dSq = k;
                }
                float cost = (k == prevSlot) ? Math.max(0f, dSq - 180f * 180f) : dSq;
                if (cost < bestCost) {
                    bestCost = cost;
                    bestSlot = k;
                }
            }
            if (bestSlot < 0) {
                for (int k = 0; k < n; k++) {
                    if (!slotTaken[k]) {
                        bestSlot = k;
                        break;
                    }
                }
                if (bestSlot < 0) bestSlot = Math.max(0, Math.min(n - 1, startK));
            }
            slotTaken[bestSlot] = true;
            assigned[i] = bestSlot;
        }
        div.assignedReliefSlotByShipId.clear();
        for (int i = 0; i < n; i++) {
            ShipAPI s = alive.get(i);
            if (s != null && s.getId() != null) {
                div.assignedReliefSlotByShipId.put(s.getId(), Integer.valueOf(assigned[i]));
            }
        }
        return assigned;
    }

    private static int tryReadPreResolvedDoubleLineReliefSlot(
            DivisionState div,
            List<ShipAPI> alive,
            int n,
            int frontCount,
            int shipIdx) {
        if (div.assignedReliefSlotByShipId.isEmpty()) return -1;
        int actualReliefCount = 0;
        for (int i = 0; i < n; i++) {
            ShipAPI s = alive.get(i);
            String sId = (s != null) ? s.getId() : null;
            if (sId != null && div.shipRankStateByShipId.get(sId) == ShipRankState.RELIEF_SAFE) {
                actualReliefCount++;
            }
        }
        boolean strictRankPartition = (actualReliefCount == n - frontCount);
        boolean[] seen = new boolean[n];
        int shipSlot = -1;
        boolean shipIsRelief = false;
        for (int i = 0; i < n; i++) {
            ShipAPI s = alive.get(i);
            String sId = (s != null) ? s.getId() : null;
            if (sId == null) return -1;
            Integer slotObj = div.assignedReliefSlotByShipId.get(sId);
            if (slotObj == null) return -1;
            int k = slotObj.intValue();
            if (k < 0 || k >= n || seen[k]) return -1;
            boolean isRelief = (div.shipRankStateByShipId.get(sId) == ShipRankState.RELIEF_SAFE);
            if (strictRankPartition && (isRelief ? (k < frontCount) : (k >= frontCount))) {
                return -1;
            }
            seen[k] = true;
            if (i == shipIdx) {
                shipSlot = k;
                shipIsRelief = isRelief;
            }
        }
        return (shipSlot >= 0) ? (shipSlot | (shipIsRelief ? 0x8000 : 0)) : -1;
    }

    /**
     * Offensive 2-Rank Depth Spearhead ({@code div.depthFormationMode == 1}):
     * Compresses lateral frontage to {@code ceil(n / 2)} ships in the 1st firing rank and staggers the remaining
     * {@code floor(n / 2)} healthy ships into the firing intervals {@code ~0.78 * spacing} astern so both ranks keep
     * unobstructed gun lines inside weapon range when punching through an overmatched gap.
     */
    private static void populateOffensiveDepthColumnGeometry(
            DivisionFormation formation,
            int n,
            float effectiveSlotSpacing,
            float anchorX,
            float anchorY,
            float fwdX,
            float fwdY,
            float latX,
            float latY,
            float[] slotLx,
            float[] slotLy,
            Vector2f[] worldSlots) {
        int frontCount = Math.max(2, (n + 1) / 2);
        int rearCount = n - frontCount;
        DivisionFormation rankFormation = (formation == DivisionFormation.FORWARD_WEDGE)
                ? DivisionFormation.FORWARD_WEDGE
                : DivisionFormation.LINE_ABREAST;
        for (int fIdx = 0; fIdx < frontCount; fIdx++) {
            float[] local = computeLocalFormationOffset(rankFormation, fIdx, frontCount, effectiveSlotSpacing * 0.90f);
            slotLx[fIdx] = local[0];
            slotLy[fIdx] = local[1] + 45f;
            worldSlots[fIdx] = new Vector2f(
                    anchorX + latX * slotLx[fIdx] + fwdX * slotLy[fIdx],
                    anchorY + latY * slotLx[fIdx] + fwdY * slotLy[fIdx]);
        }
        float secondRankDepth = -Math.max(240f, Math.min(390f, effectiveSlotSpacing * 0.78f));
        float staggerShift = ((frontCount - rearCount) % 2 == 0) ? (effectiveSlotSpacing * 0.44f) : 0f;
        for (int rIdx = 0; rIdx < rearCount; rIdx++) {
            int slotK = frontCount + rIdx;
            float rLat = (rIdx - (rearCount - 1) * 0.5f) * (effectiveSlotSpacing * 0.90f) + staggerShift;
            slotLx[slotK] = rLat;
            slotLy[slotK] = secondRankDepth;
            worldSlots[slotK] = new Vector2f(
                    anchorX + latX * rLat + fwdX * secondRankDepth,
                    anchorY + latY * rLat + fwdY * secondRankDepth);
        }
    }

    private static int[] resolveOffensiveDepthColumnSlots(
            DivisionState div,
            List<ShipAPI> alive,
            int n,
            int leadIdx,
            Vector2f[] worldSlots) {
        int[] prevSlots = new int[n];
        for (int i = 0; i < n; i++) {
            ShipAPI s = alive.get(i);
            String sId = (s != null) ? s.getId() : null;
            Integer prevObj = (sId != null) ? div.assignedReliefSlotByShipId.get(sId) : null;
            prevSlots[i] = (prevObj != null) ? prevObj.intValue() : -1;
        }
        boolean[] slotTaken = new boolean[n];
        int[] assignedByShip = new int[n];
        slotTaken[0] = true;
        assignedByShip[leadIdx] = 0;
        for (int i = 0; i < n; i++) {
            if (i == leadIdx) continue;
            ShipAPI s = alive.get(i);
            int prevSlot = prevSlots[i];
            int bestSlot = -1;
            float bestCost = Float.MAX_VALUE;
            for (int k = 1; k < n; k++) {
                if (slotTaken[k]) continue;
                float dSq;
                if (s != null && s.getLocation() != null && worldSlots[k] != null) {
                    float dx = s.getLocation().x - worldSlots[k].x;
                    float dy = s.getLocation().y - worldSlots[k].y;
                    dSq = dx * dx + dy * dy;
                } else {
                    dSq = k;
                }
                float cost = (k == prevSlot) ? Math.max(0f, dSq - 160f * 160f) : dSq;
                if (cost < bestCost) {
                    bestCost = cost;
                    bestSlot = k;
                }
            }
            if (bestSlot < 0) bestSlot = 1;
            slotTaken[bestSlot] = true;
            assignedByShip[i] = bestSlot;
        }
        div.assignedReliefSlotByShipId.clear();
        for (int i = 0; i < n; i++) {
            ShipAPI s = alive.get(i);
            if (s != null && s.getId() != null) {
                div.assignedReliefSlotByShipId.put(s.getId(), Integer.valueOf(assignedByShip[i]));
            }
        }
        return assignedByShip;
    }

    private static int tryReadPreResolvedOffensiveDepthSlot(
            DivisionState div,
            List<ShipAPI> alive,
            int n,
            int leadIdx,
            int shipIdx) {
        if (div.assignedReliefSlotByShipId.isEmpty()) return -1;
        boolean[] seen = new boolean[n];
        int shipSlot = -1;
        for (int i = 0; i < n; i++) {
            ShipAPI s = alive.get(i);
            String sId = (s != null) ? s.getId() : null;
            if (sId == null) return -1;
            Integer slotObj = div.assignedReliefSlotByShipId.get(sId);
            if (slotObj == null) return -1;
            int k = slotObj.intValue();
            if (k < 0 || k >= n || seen[k] || (i == leadIdx) != (k == 0)) return -1;
            seen[k] = true;
            if (i == shipIdx) {
                shipSlot = k;
            }
        }
        return shipSlot;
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
            int[] preResolvedSlots,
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
        if (ship == null || ship.getLocation() == null) {
            return new Vector2f(slotX, slotY);
        }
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
            // Spec 01 C2-INV-33: slotLx/slotLy are indexed by slot index (flagship = slot 0), NEVER ship list index leadIdx!
            int leadSlotIdx = 0;
            if (refShip.getId() != null && div.assignedSlotByShipId != null) {
                Integer storedLeadSlot = div.assignedSlotByShipId.get(refShip.getId());
                if (storedLeadSlot != null) {
                    leadSlotIdx = storedLeadSlot.intValue();
                }
            }
            if (leadSlotIdx < 0 || leadSlotIdx >= slotLx.length) {
                leadSlotIdx = 0;
            }
            refOffLx = slotLx[leadSlotIdx] * 0.25f + meanSlotLx * 0.75f;
            refOffLy = slotLy[leadSlotIdx] * 0.50f + meanSlotLy * 0.50f;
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
            int[] allSlots = preResolvedSlots;
            if (allSlots == null || allSlots.length < n) {
                allSlots = (n > 1)
                        ? readPersistentSlotsNoMutate(div, alive, leadIdx, currentCentroidSlots, formation)
                        : new int[]{0};
            }
            float refFwdProj = refX * fwdX + refY * fwdY - refOffLy;
            float slowestRankProj = refFwdProj;
            for (int mIdx = 0; mIdx < n; mIdx++) {
                ShipAPI m = alive.get(mIdx);
                if (m == null || !m.isAlive() || m.isHulk() || m.getLocation() == null) continue;
                if (div.detachedStragglerIds != null && div.detachedStragglerIds.contains(m.getId())) continue;
                if (div.centroid != null && DivisionCommanderAI.distance(m.getLocation(), div.centroid) > div.stationKeepingRadius * 1.35f) continue;
                int mSlot = (mIdx < allSlots.length) ? allSlots[mIdx] : mIdx;
                if (mSlot < 0 || mSlot >= slotLy.length) mSlot = 0;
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
     * Pure read-only validation and extraction of {@link DivisionState#assignedSlotByShipId}.
     * Returns the bijective {@code slotByShip} array if the stored map is valid for {@code (alive, leadIdx, formation)},
     * or {@code null} if a structural re-solve is required. Never mutates {@code div} and never performs swaps.
     */
    private static int[] tryReadValidPersistentSlots(
            DivisionState div,
            List<ShipAPI> alive,
            int leadIdx,
            DivisionFormation formation) {
        int n = alive.size();
        if (n <= 0) return new int[0];
        if (leadIdx < 0 || leadIdx >= n) leadIdx = 0;
        if (div.lastSlotAssignedFormation != formation || div.lastSlotAssignedCount != n) {
            return null;
        }
        String flagId = (alive.get(leadIdx) != null) ? alive.get(leadIdx).getId() : null;
        if (flagId != null && !Integer.valueOf(0).equals(div.assignedSlotByShipId.get(flagId))) {
            return null;
        }
        int[] result = new int[n];
        boolean[] seen = new boolean[n];
        for (int i = 0; i < n; i++) {
            ShipAPI s = alive.get(i);
            Integer k = (s != null && s.getId() != null) ? div.assignedSlotByShipId.get(s.getId()) : null;
            if (k == null || k < 0 || k >= n || seen[k] || (i == leadIdx) != (k == 0)) {
                return null;
            }
            seen[k] = true;
            result[i] = k;
        }
        return result;
    }

    /**
     * Pure read-only slot lookup for marching-rank dressing and Warroom C2 Overlay rendering.
     * Uses {@link DivisionState#assignedSlotByShipId} when valid, otherwise computes a local greedy assignment
     * without mutating {@code div.assignedSlotByShipId} or executing mid-tick pairwise swaps.
     */
    private static int[] readPersistentSlotsNoMutate(
            DivisionState div,
            List<ShipAPI> alive,
            int leadIdx,
            Vector2f[] slotPositions,
            DivisionFormation formation) {
        int[] cached = tryReadValidPersistentSlots(div, alive, leadIdx, formation);
        if (cached != null) return cached;
        int n = alive.size();
        if (n <= 0) return new int[0];
        if (leadIdx < 0 || leadIdx >= n) leadIdx = 0;
        int[] result = new int[n];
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
                float dSq;
                if (s != null && s.getLocation() != null && slotPositions != null && k < slotPositions.length && slotPositions[k] != null) {
                    float dx = s.getLocation().x - slotPositions[k].x;
                    float dy = s.getLocation().y - slotPositions[k].y;
                    dSq = dx * dx + dy * dy;
                } else {
                    dSq = k;
                }
                if (dSq < bestDistSq) {
                    bestDistSq = dSq;
                    bestSlot = k;
                }
            }
            if (bestSlot < 0) bestSlot = 0;
            slotTaken[bestSlot] = true;
            result[i] = bestSlot;
        }
        return result;
    }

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
        if (n <= 0) return new int[0];
        if (leadIdx < 0 || leadIdx >= n) leadIdx = 0;
        int[] result = tryReadValidPersistentSlots(div, alive, leadIdx, formation);
        boolean valid = (result != null);
        if (!valid) {
            result = new int[n];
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
                    float dSq;
                    if (s != null && s.getLocation() != null && slotPositions != null && k < slotPositions.length && slotPositions[k] != null) {
                        float dx = s.getLocation().x - slotPositions[k].x;
                        float dy = s.getLocation().y - slotPositions[k].y;
                        dSq = dx * dx + dy * dy;
                    } else {
                        dSq = k;
                    }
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
                ShipAPI sa = alive.get(a);
                if (sa == null || sa.getLocation() == null) continue;
                Vector2f pa = sa.getLocation();
                for (int b = a + 1; b < n; b++) {
                    if (b == leadIdx) continue;
                    ShipAPI sb = alive.get(b);
                    if (sb == null || sb.getLocation() == null) continue;
                    Vector2f pb = sb.getLocation();
                    if (slotPositions == null || result[a] >= slotPositions.length || result[b] >= slotPositions.length
                            || slotPositions[result[a]] == null || slotPositions[result[b]] == null) {
                        continue;
                    }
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
        return computeLocalFormationOffset(null, formation, k, n, spacing);
    }

    /**
     * Symmetric angle fraction in [-1..+1] across {@code n} semicircle slots ordered from center outward
     * (odd {@code n}: {@code 0, +u1, -u1, ...}; even {@code n}: {@code +u0, -u0, +u1, -u1, ...}) so both
     * even- and odd-ship divisions form a balanced port/starboard crescent with zero heap allocations.
     */
    public static float computeSemicircleAngleFraction(int k, int n) {
        if (n <= 1) return 0f;
        int ck = Math.max(0, Math.min(n - 1, k));
        if ((n & 1) == 1) {
            if (ck == 0) return 0f;
            int pair = (ck + 1) / 2;
            int maxPair = (n - 1) / 2;
            float sign = ((ck & 1) == 1) ? 1f : -1f;
            return sign * (pair / (float) Math.max(1, maxPair));
        } else {
            int pair = ck / 2;
            float sign = ((ck & 1) == 0) ? 1f : -1f;
            return sign * ((2 * pair + 1) / (float) (n - 1));
        }
    }

    /**
     * Maximum half-span angle (radians) of a {@link DivisionFormation#REVERSE_SEMICIRCLE} enveloping arc for {@code n} ships.
     */
    public static double computeReverseSemicircleMaxAngleRad(int n) {
        double deg = Math.min(82.0, 32.0 + 11.0 * Math.max(1, n - 1));
        return Math.toRadians(deg);
    }

    /**
     * Resolves the concave arc radius for {@link DivisionFormation#REVERSE_SEMICIRCLE}: when {@code div} is in
     * {@link DivisionModel.DivisionZoneRegime#STRIKE_ENVELOP}, sizes the arc radius to {@code effectiveStrikeRange}
     * so every constituent ship wraps on an exact circle of radius {@code strikeRange} around the target!
     */
    public static float computeReverseSemicircleArcRadius(DivisionState div, int n, float spacing) {
        double maxAngle = computeReverseSemicircleMaxAngleRad(n);
        float minChordRadius = (n <= 1)
                ? spacing
                : (float) ((spacing * 0.86f) / Math.max(0.22, 2.0 * Math.sin(maxAngle / Math.max(1, n - 1))));
        if (div != null && div.activeZoneRegime == DivisionModel.DivisionZoneRegime.STRIKE_ENVELOP) {
            float strikeR = BattlefieldFirepowerEvaluator.resolveEffectiveDivisionStrikeRange(
                    null, div, div.targetEnemyDivision);
            return Math.max(minChordRadius, strikeR);
        }
        return Math.max(spacing * 0.90f, minChordRadius);
    }

    public static float[] computeLocalFormationOffset(
            DivisionState div,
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
                // Lateral battle line perpendicular to the enemy; flagship in the center.
                // Spec 01 C2-INV-31: Once in live gun engagement with a designated focus target (n >= 3), apply subtle
                // concave battery toe-in on outer wings (<= 220u) so flank battleships/cruisers bring main batteries
                // simultaneously into range of designatedFocusShip while keeping flat parade lines during approach!
                float lat = sideSign * rank * spacing;
                float depth = 0f;
                if (div != null && n >= 3 && rank >= 1 && div.designatedFocusShip != null
                        && (div.inRangeFirepowerScore > 0f
                                || div.firepowerInRangeUptime >= 0.08f
                                || div.focusTargetKillPress > 0.05f)) {
                    float effR = Math.max(550f, (div.avgEngageRange > 250f) ? div.avgEngageRange : div.standoffRange);
                    float radTerm = effR - (float) Math.sqrt(Math.max(effR * effR * 0.36f, effR * effR - lat * lat));
                    float cupScale = 0.55f + 0.35f * Math.max(0f, Math.min(1f, div.focusTargetKillPress));
                    depth = Math.min(Math.min(220f, Math.abs(lat) * 0.28f), Math.max(0f, radTerm * cupScale));
                }
                return new float[]{lat, depth};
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
                // Convex dome bowing toward the enemy: symmetric port/starboard arc curving back along +-70 deg
                int maxRank = Math.max(1, (n + 1) / 2);
                float radius = Math.max(spacing * 0.85f, maxRank * spacing * 0.82f);
                double maxAngle = Math.toRadians(70.0);
                double theta = computeSemicircleAngleFraction(k, n) * maxAngle;
                float lat = (float) (Math.sin(theta) * radius);
                float depth = (float) ((Math.cos(theta) - 1.0) * radius);
                return new float[]{lat, depth};
            }
            case REVERSE_SEMICIRCLE: {
                // Concave crescent opening toward the enemy: rear-center base at (0,0) = stationPoint, with both horns
                // curving forward along a true circle of radius R centered at (0, +R). When stationPoint sits at R = strikeRange
                // from a heavy target, every constituent ship surrounds the target at exact radius R inside the Strike zone!
                float radius = computeReverseSemicircleArcRadius(div, n, spacing);
                double maxAngle = computeReverseSemicircleMaxAngleRad(n);
                double theta = computeSemicircleAngleFraction(k, n) * maxAngle;
                float lat = (float) (Math.sin(theta) * radius);
                float depth = (float) ((1.0 - Math.cos(theta)) * radius);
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

    /**
     * Resolves the active opposing {@link BattleGroupState} for {@code myGroup} / {@code div} from
     * {@link BattlefieldFirepowerEvaluator} (preferring FoW-filtered OpposingView snapshots), guarding against
     * stale references from unrelated unit tests by confirming active-group identity or {@code enemyDiv} membership.
     */
    private static BattleGroupState resolveOpposingGroupFor(
            DivisionState div,
            DivisionState enemyDiv,
            BattleGroupState myGroup) {
        int mySide = (myGroup != null) ? myGroup.side : (div != null ? div.side : 0);
        BattleGroupState cand;
        boolean matchesActiveGroup;
        if (mySide == 0) {
            cand = BattlefieldFirepowerEvaluator.resolveOpposingGroupForSide0(null);
            matchesActiveGroup = (myGroup == null)
                    || (myGroup == BattlefieldFirepowerEvaluator.activePlayerGroupRef)
                    || (myGroup == BattlefieldFirepowerEvaluator.activeAlliedGroupRef);
        } else {
            cand = BattlefieldFirepowerEvaluator.resolveOpposingGroupForSide1(
                    BattlefieldFirepowerEvaluator.activePlayerGroupRef,
                    BattlefieldFirepowerEvaluator.activeAlliedGroupRef);
            matchesActiveGroup = (myGroup == null)
                    || (myGroup == BattlefieldFirepowerEvaluator.activeEnemyGroupRef);
        }
        if (cand == null) return null;
        if (matchesActiveGroup) {
            return cand;
        }
        if (enemyDiv != null && cand.divisions != null && cand.divisions.contains(enemyDiv)) {
            return cand;
        }
        return null;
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
        Vector2f rawVisEnemyPos = OtcAI.getVisibleCentroidForSide(engine, div.side, enemyDiv);
        Vector2f visEnemyPos = rawVisEnemyPos;
        float wScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        boolean enemyIsStation = BattlefieldFirepowerEvaluator.isStationBastionDivision(enemyDiv);
        // Spec 01 C2-INV-31: Anchor direct-fire battleline standoff toward the division's designated focus warship
        // (when alive, visible, in enemyDiv, and not a distant detached outlier) so the entire battle line centers its
        // firing envelope on the concentrated-fire target rather than floating out of range on a 4+ ship centroid!
        if (div != null && !enemyIsStation && !div.archetype.isCarrierArchetype()
                && div.designatedFocusShip != null
                && div.designatedFocusShip.isAlive()
                && !div.designatedFocusShip.isHulk()
                && div.designatedFocusShip.getLocation() != null
                && enemyDiv.members != null
                && enemyDiv.members.contains(div.designatedFocusShip)
                && OtcAI.isShipVisibleToSide(engine, div.side, div.designatedFocusShip)) {
            Vector2f fLoc = div.designatedFocusShip.getLocation();
            float fdx = fLoc.x - rawVisEnemyPos.x;
            float fdy = fLoc.y - rawVisEnemyPos.y;
            float maxFocusShift = Math.max(850f * wScale, enemyDiv.spreadRadius * 1.15f);
            if (fdx * fdx + fdy * fdy <= maxFocusShift * maxFocusShift) {
                float focusBlend = 0.62f + 0.18f * Math.max(0f, Math.min(1f, div.focusTargetKillPress));
                visEnemyPos = new Vector2f(
                        rawVisEnemyPos.x + fdx * focusBlend,
                        rawVisEnemyPos.y + fdy * focusBlend);
            }
        }
        float dx = div.centroid.x - visEnemyPos.x;
        float dy = div.centroid.y - visEnemyPos.y;
        float len = (float) Math.sqrt(dx * dx + dy * dy);
        float now = (engine != null) ? engine.getTotalElapsedTime(false) : 0f;
        float standoff = Math.max(400f, PermanentDivisionManager.resolveEffectiveCombatGunStandoff(div, now));
        if (div != null && div.archetype != null && div.archetype.isCarrierArchetype() && !div.hasExplicitCustomStandoff) {
            standoff = Math.min(standoff, OtcAI.resolveCarrierEffectiveStrikeEnvelope(engine, div));
        }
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
        // Stepped-Formation Gun-Range Depth Compensation:
        // In FORWARD_WEDGE, ECHELON_LEFT/RIGHT, and FORWARD_SEMICIRCLE, slot 0 sits at depth=0 (stationPoint) while
        // wingmen step back to negative depth (-150u..-500u). Pull the apex anchor inward by 55% of the active front
        // rank's mean rear setback (bounded by maxLeadHullClearance below!) so stepped-back wingmen reach gun range.
        if (!div.archetype.isCarrierArchetype()
                && div.archetype != DivisionArchetype.SERVICE_GROUP
                && !outmatchedOrFragile
                && !enemyIsStation
                && div.avgEngageRange > 300f) {
            int activeFrontN = (div.inDoubleLineRelief && div.engagementZoneShipCount >= 1)
                    ? div.engagementZoneShipCount
                    : div.getAliveMembers().size();
            DivisionFormation actFm = (div.activeFormation != null) ? div.activeFormation : div.doctrinalFormation;
            if (activeFrontN >= 2 && actFm != null) {
                float effSp = Math.max(180f, div.stationSpacing);
                float meanBackDepth = 0f;
                if (actFm == DivisionFormation.FORWARD_WEDGE) {
                    meanBackDepth = ((activeFrontN) / 4.0f) * effSp * 0.68f;
                } else if (actFm == DivisionFormation.ECHELON_LEFT || actFm == DivisionFormation.ECHELON_RIGHT) {
                    meanBackDepth = ((activeFrontN - 1) * 0.5f) * (effSp * 0.72f * 0.82f);
                } else if (actFm == DivisionFormation.FORWARD_SEMICIRCLE && activeFrontN >= 3) {
                    meanBackDepth = effSp * 0.34f;
                }
                if (meanBackDepth > 30f) {
                    float depthPull = Math.min(250f * wScale, meanBackDepth * 0.55f);
                    float gunFloor = Math.max(460f, div.avgEngageRange * 0.66f);
                    if (standoff > gunFloor) {
                        standoff = Math.max(gunFloor, standoff - depthPull);
                    }
                }
            }
        }
        // Spec 01 C2-INV-31: Decisive Concentrated-Fire Kill-Press — when the focused enemy warship's flux/armor is
        // buckling and our line holds flux advantage, step standoff inward by up to 18% (bounded below by physical
        // hull-collision and dying-capital reactor death-blast clearance!) so it cannot reverse 60u out of gun range.
        if (!div.archetype.isCarrierArchetype()
                && div.archetype != DivisionArchetype.SERVICE_GROUP
                && !outmatchedOrFragile
                && !enemyIsStation
                && div.focusTargetKillPress > 0.05f) {
            float kp = Math.max(0f, Math.min(1f, div.focusTargetKillPress));
            float pressFactor = 1.0f - 0.18f * kp;
            float gunFloor = Math.max(460f * wScale,
                    ((div.avgEngageRange > 250f) ? div.avgEngageRange : standoff) * 0.72f);
            standoff = Math.max(gunFloor, standoff * pressFactor);
        }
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
                float pressDamp = (div != null && !enemyIsStation)
                        ? (1.0f - 0.75f * Math.max(0f, Math.min(1f, div.focusTargetKillPress)))
                        : 1.0f;
                float frontBuffer = Math.min(340f, (maxEnemyFrontProj - 160f) * (enemyIsStation ? 0.72f : 0.58f)) * pressDamp;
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

            BattleGroupState opposingGroup = resolveOpposingGroupFor(div, enemyDiv, myGroup);
            boolean salientPocketRejected = false;
            if (effBias <= 1.40f && len > 1f) {
                boolean fullAssaultOrMopUp = OtcAI.isFullAssaultActive(engine, myGroup)
                        || div.isEliminateEnemyOrder()
                        || (myGroup != null && OtcAI.isEndgameMopUpActive(engine, myGroup, opposingGroup, now));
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
                            engine, div, enemyDiv, myGroup, opposingGroup, visEnemyPos, outStation, 28f, outStation);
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
        float enemyEdgePad = Math.min(420f * wScale, Math.max(0f, enemyDiv.spreadRadius * 0.45f));
        float divSpacingPad = Math.min(240f * wScale, Math.max(0f, flankerDiv.stationSpacing * 0.40f));
        float baseOuterFloor = Math.min(1050f * wScale, Math.max(380f * wScale, weaponRange * 0.96f));
        float baseFlankRadius = targetCorneredOrWeak
                ? Math.max(Math.min(540f, weaponRange * 0.76f), Math.min(840f * wScale, weaponRange * 0.78f))
                : Math.max(baseOuterFloor, Math.min(
                        flankerDiv.standoffRange + enemyEdgePad + divSpacingPad,
                        Math.max(Math.min(1250f * wScale, weaponRange * 1.05f), weaponRange * 1.15f + enemyEdgePad)));
        // Spec 01 C2-INV-19 & C2-INV-32: Whole-Division Flank Ring Contraction — if fewer than 65-80% of able division
        // warships have guns bearing (unengagedFlankDwellSec > 2.0s), progressively contract the flank ring inward to
        // deep main-battery reach so 75-100% of the division engages simultaneously instead of 1 inner ship poking!
        float contractFrac = (flankerDiv.unengagedFlankDwellSec > 2.0f)
                ? Math.min(1.0f, (flankerDiv.unengagedFlankDwellSec - 2.0f) / 4.2f)
                : 0f;
        float innerGunBand = Math.max(290f * wScale,
                Math.min(weaponRange * 0.76f, (flankerDiv.standoffRange > 220f ? flankerDiv.standoffRange * 0.82f : weaponRange * 0.76f)));
        float contractedGunRadius = innerGunBand + Math.min(weaponRange * 0.10f, enemyEdgePad * 0.22f);
        float flankRadius = baseFlankRadius * (1.0f - contractFrac) + Math.min(baseFlankRadius, contractedGunRadius) * contractFrac;
        float mapClampMargin = (enemyDiv.edgeProximityPinch >= 0.22f) ? 360f : 650f;

        // Pincer: an OTC-assigned flank side is measured on the battlegroup's attack axis (fleet centre -> target),
        // so two flankers on opposite sides really do envelop the target from left and right.
        float assignedSide = DivisionCommanderAI.assignedFlankSide(flankerDiv, enemyDiv, myGroup);
        if (flankerDiv.pursuitSpawnZone != 0) {
            // Spec 01 C2-INV-33: pursuitSpawnZone < 0 is West (Port), > 0 is East (Starboard).
            // With pursuit attack axis fwd = (0, +1), perp = (-fwdY, fwdX) = (-1, 0), so +1 maps to West (-X)
            // and -1 maps to East (+X). Negate pursuitSpawnZone so West/East flankers stay on their own wing.
            assignedSide = -flankerDiv.pursuitSpawnZone;
        }
        BattleGroupState opposingGroup = resolveOpposingGroupFor(flankerDiv, enemyDiv, myGroup);
        if (assignedSide != 0f && myGroup != null) {
            float ax = visEnemyPos.x - myGroup.fleetCentroid.x;
            float ay = visEnemyPos.y - myGroup.fleetCentroid.y;
            if (OtcAI.isPursuitBattle(engine, myGroup)) {
                ax = 0f;
                ay = 1f;
            }
            float aLen = (float) Math.sqrt(ax * ax + ay * ay);
            if (aLen > 0.01f) {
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
                float lateralMult = targetCorneredOrWeak ? 1.0f : (1.0f + 0.18f * frontBlend * (1.0f - contractFrac));
                float depthMult = 0.32f - 0.17f * frontBlend;
                int echIdx = (flankerDiv.otcOrder != null
                        && flankerDiv.otcOrder.type == DivisionModel.OtcOrderType.FLANK
                        && flankerDiv.otcOrder.targetEnemy == enemyDiv)
                        ? Math.max(0, Math.min(4, flankerDiv.otcOrder.flankEchelonIndex))
                        : 0;
                float baseLatVec = flankRadius * lateralMult * assignedSide;
                float baseDepthVec = flankRadius * depthMult;
                if (echIdx > 0) {
                    // Stagger 2nd+ flankers on the same wing primarily in ANGLE (+24 deg arc step) with only a light
                    // radial step (+6% per echelon, never inflating beyond weapon-reach ceiling into 4,000u dead space!).
                    // The radial step collapses as contractFrac rises so outer flankers keep guns bearing, but (Spec 01
                    // C2-INV-35) the angular fan never shrinks below one division's lateral separation at the flank
                    // radius, so contracting same-wing flankers extend the line instead of collapsing onto one bearing.
                    float echKeep = 1.0f - contractFrac;
                    float minLateralSep = Math.max(420f * wScale,
                            flankerDiv.spreadRadius * 1.10f + flankerDiv.stationSpacing * 0.50f);
                    float minFanStepDeg = Math.min(24.0f, (float) Math.toDegrees(minLateralSep / Math.max(300f, flankRadius)));
                    float fanDeg = echIdx * Math.max(24.0f * echKeep, minFanStepDeg) * assignedSide;
                    float cosF = CombatPhysicsProfile.fastCosDeg(fanDeg);
                    float sinF = CombatPhysicsProfile.fastSinDeg(fanDeg);
                    float radScale = 1.0f + echIdx * 0.06f * echKeep;
                    float rotDepth = (baseDepthVec * cosF - baseLatVec * sinF) * radScale;
                    float rotLat = (baseDepthVec * sinF + baseLatVec * cosF) * radScale;
                    baseDepthVec = rotDepth;
                    baseLatVec = rotLat;
                }
                // Hard post-echelon radius ceiling: never banish outer flankers 2x-3x past weapon range (e.g. 4,000u around stations)
                float maxAllowedFlankR = targetCorneredOrWeak
                        ? Math.max(680f, weaponRange * 0.95f)
                        : Math.max(1350f * wScale, weaponRange * (1.28f - 0.36f * contractFrac) + enemyEdgePad);
                float effR = (float) Math.sqrt(baseLatVec * baseLatVec + baseDepthVec * baseDepthVec);
                if (effR > maxAllowedFlankR && effR > 1f) {
                    float clampS = maxAllowedFlankR / effR;
                    baseLatVec *= clampS;
                    baseDepthVec *= clampS;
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
                                engine, flankerDiv, enemyDiv, myGroup, opposingGroup, visEnemyPos, outStation, 52f, outStation);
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
                        engine, flankerDiv, enemyDiv, myGroup, opposingGroup, visEnemyPos, outStation, 60f, outStation);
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

        // Spec 01 C2-INV-32: Never hijack an actively firing division with a 2,500-3,500u out-of-contact route
        // detour around its OWN engaged target when the division is ALREADY on the same side of the target as its
        // combat station! Genuine out-of-contact transits to the far side of an enemy gun ring still skirt wide.
        if (intent != null && !intent.isWithdrawalOrBreakout()
                && intent != DivisionIntentType.TAKE_AND_HOLD
                && div.engagementEnvelopeValid
                && div.zoneTargetAnchor != null) {
            float wScaleLock = CombatPhysicsProfile.getWeaponRangeScale(engine);
            float combatReachLock = Math.max(1250f * wScaleLock,
                    Math.max(div.avgEngageRange, div.standoffRange) * 1.25f);
            float distToAnchor = DivisionCommanderAI.distance(div.centroid, div.zoneTargetAnchor);
            float cax = div.centroid.x - div.zoneTargetAnchor.x;
            float cay = div.centroid.y - div.zoneTargetAnchor.y;
            float sax = div.stationPoint.x - div.zoneTargetAnchor.x;
            float say = div.stationPoint.y - div.zoneTargetAnchor.y;
            float caLen = (float) Math.sqrt(cax * cax + cay * cay);
            float saLen = (float) Math.sqrt(sax * sax + say * say);
            boolean sameSideAsStation = (caLen < 1f || saLen < 1f)
                    || ((cax * sax + cay * say) / (caLen * saLen)) >= 0.35f;
            boolean alreadyNearStation = DivisionCommanderAI.distance(div.centroid, div.stationPoint)
                    <= Math.max(1050f * wScaleLock, div.avgEngageRange * 1.15f);
            if ((sameSideAsStation || alreadyNearStation)
                    && (div.zoneBearingMemberCount >= 1
                    || (div.inRangeFirepowerScore > 0f && distToAnchor <= combatReachLock))) {
                div.hasRouteWaypoint = false;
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

        // Spec 01 C2-INV-33: Compute detour reference centroid strictly from visible enemy divisions
        // rather than omniscient enemyGroup.fleetCentroid / totalFriendlyStrength through Fog of War.
        float visFleetX = 0f;
        float visFleetY = 0f;
        float visFleetWeight = 0f;
        for (DivisionState eDiv : enemyUnits) {
            if (eDiv == null || !eDiv.isCombatEffective()) continue;
            if (!OtcAI.isDivisionVisibleToSide(engine, side, eDiv)) continue;
            Vector2f ePos = OtcAI.getVisibleCentroidForSide(engine, side, eDiv);
            if (ePos == null) continue;
            float w = Math.max(1f, OtcAI.getVisibleTsfPowerForSide(engine, side, eDiv));
            visFleetX += ePos.x * w;
            visFleetY += ePos.y * w;
            visFleetWeight += w;
        }
        Vector2f visibleEnemyCentroid = (visFleetWeight > 0f)
                ? new Vector2f(visFleetX / visFleetWeight, visFleetY / visFleetWeight)
                : null;

        float bestSide = (preferredSideHint != 0f) ? Math.signum(preferredSideHint) : 1f;
        float bestSideScore = -Float.MAX_VALUE;

        for (int sIdx = 0; sIdx < 2; sIdx++) {
            float candidateSide = (sIdx == 0) ? 1f : -1f;
            float candX = obsCenter.x + normX * candidateSide * skirtRadius;
            float candY = obsCenter.y + normY * candidateSide * skirtRadius;
            Vector2f candApex = new Vector2f(candX, candY);

            float score = 0f;
            // 1. Prefer swinging around the OUTSIDE of the visible enemy fleet centroid rather than between enemy divisions
            if (visibleEnemyCentroid != null) {
                score += DivisionCommanderAI.distance(candApex, visibleEnemyCentroid) * 0.42f;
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

    private static final int MAX_C2_OVERLAY_SLOTS = 64;
    private static final float[] SCRATCH_C2_LX = new float[MAX_C2_OVERLAY_SLOTS];
    private static final float[] SCRATCH_C2_LY = new float[MAX_C2_OVERLAY_SLOTS];
    private static final float[] SCRATCH_C2_WX = new float[MAX_C2_OVERLAY_SLOTS];
    private static final float[] SCRATCH_C2_WY = new float[MAX_C2_OVERLAY_SLOTS];
    private static final boolean[] SCRATCH_C2_TAKEN = new boolean[MAX_C2_OVERLAY_SLOTS];
    private static final Vector2f[] SCRATCH_C2_CUR_SLOTS = new Vector2f[MAX_C2_OVERLAY_SLOTS];

    static {
        for (int i = 0; i < MAX_C2_OVERLAY_SLOTS; i++) {
            SCRATCH_C2_CUR_SLOTS[i] = new Vector2f(0f, 0f);
        }
    }

    /**
     * Zero-allocation read-only slot preview for the Warroom C2 Overlay: writes each alive member's target formation
     * slot world coordinates into {@code outSlotX}/{@code outSlotY} (up to {@code maxOut}), accurately reflecting
     * 2-rank Defensive Relief, 2-rank Offensive Spearhead Depth, Cantabrian Circle, Protective Circle, and personal
     * gun-range standoff offsets.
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

        int n = Math.min(Math.min(alive.size(), maxOut), MAX_C2_OVERLAY_SLOTS);
        float curCx = (div.centroid != null) ? div.centroid.x : centerX;
        float curCy = (div.centroid != null) ? div.centroid.y : centerY;
        boolean isCircular = (formation == DivisionFormation.CIRCLE || formation == DivisionFormation.PROTECTIVE_CIRCLE);
        boolean applyPersonalRangeOffset = !closingUp
                && n >= 2
                && (div.archetype == null || !div.archetype.isCarrierArchetype())
                && (div.currentIntent == null || (!div.currentIntent.isWithdrawalOrBreakout()
                && div.currentIntent != DivisionIntentType.TAKE_AND_HOLD))
                && div.targetEnemyDivision != null
                && div.targetEnemyDivision.centroid != null
                && div.centroid != null
                && DivisionCommanderAI.distance(div.centroid, div.targetEnemyDivision.centroid) <= div.avgEngageRange + 950f;

        if (!closingUp
                && div.inDoubleLineRelief
                && !isCircular
                && div.depthFormationMode == 1
                && n >= 4) {
            int frontCount = Math.max(2, (n + 1) / 2);
            int rearCount = n - frontCount;
            DivisionFormation rankFm = (formation == DivisionFormation.FORWARD_WEDGE)
                    ? DivisionFormation.FORWARD_WEDGE
                    : DivisionFormation.LINE_ABREAST;
            for (int fIdx = 0; fIdx < frontCount; fIdx++) {
                float[] local = computeLocalFormationOffset(rankFm, fIdx, frontCount, effectiveSlotSpacing * 0.90f);
                SCRATCH_C2_WX[fIdx] = centerX + latX * local[0] + fwdX * (local[1] + 45f);
                SCRATCH_C2_WY[fIdx] = centerY + latY * local[0] + fwdY * (local[1] + 45f);
                SCRATCH_C2_TAKEN[fIdx] = false;
            }
            float secondDepth = -Math.max(240f, Math.min(390f, effectiveSlotSpacing * 0.78f));
            float stagger = ((frontCount - rearCount) % 2 == 0) ? (effectiveSlotSpacing * 0.44f) : 0f;
            for (int rIdx = 0; rIdx < rearCount; rIdx++) {
                int slotK = frontCount + rIdx;
                float rLat = (rIdx - (rearCount - 1) * 0.5f) * (effectiveSlotSpacing * 0.90f) + stagger;
                SCRATCH_C2_WX[slotK] = centerX + latX * rLat + fwdX * secondDepth;
                SCRATCH_C2_WY[slotK] = centerY + latY * rLat + fwdY * secondDepth;
                SCRATCH_C2_TAKEN[slotK] = false;
            }
            int leadIdx = findFlagshipLeadIndex(div, alive, n);
            SCRATCH_C2_TAKEN[0] = true;
            outSlotX[leadIdx] = SCRATCH_C2_WX[0];
            outSlotY[leadIdx] = SCRATCH_C2_WY[0];
            for (int i = 0; i < n; i++) {
                if (i == leadIdx) continue;
                ShipAPI s = alive.get(i);
                String sId = (s != null) ? s.getId() : null;
                Integer prevObj = (sId != null) ? div.assignedReliefSlotByShipId.get(sId) : null;
                int prevSlot = (prevObj != null) ? prevObj.intValue() : -1;
                int bestK = 1;
                float bestCost = Float.MAX_VALUE;
                for (int k = 1; k < n; k++) {
                    if (SCRATCH_C2_TAKEN[k]) continue;
                    float dx = s.getLocation().x - SCRATCH_C2_WX[k];
                    float dy = s.getLocation().y - SCRATCH_C2_WY[k];
                    float dSq = dx * dx + dy * dy;
                    float cost = (k == prevSlot) ? Math.max(0f, dSq - 160f * 160f) : dSq;
                    if (cost < bestCost) {
                        bestCost = cost;
                        bestK = k;
                    }
                }
                SCRATCH_C2_TAKEN[bestK] = true;
                outSlotX[i] = SCRATCH_C2_WX[bestK];
                outSlotY[i] = SCRATCH_C2_WY[bestK];
            }
            if (applyPersonalRangeOffset) {
                for (int i = 0; i < n; i++) {
                    float pOff = computeConstituentStandoffOffset(div, alive.get(i));
                    outSlotX[i] += fwdX * pOff;
                    outSlotY[i] += fwdY * pOff;
                }
            }
            return n;
        }

        if (!closingUp
                && div.inDoubleLineRelief
                && !isCircular
                && n >= 2
                && div.engagementZoneShipCount >= 1
                && div.safeZoneShipCount >= 1
                && div.engagementZoneShipCount + div.safeZoneShipCount == n) {
            int frontCount = div.engagementZoneShipCount;
            int reliefCount = div.safeZoneShipCount;
            float reliefDepth = Math.max(440f, div.reliefRankDepth);
            Vector2f front = SCRATCH_C2_CUR_SLOTS[0];
            computeReliefOrigin(div, alive, front);
            for (int fIdx = 0; fIdx < frontCount; fIdx++) {
                float[] local = computeLocalFormationOffset(div, formation, fIdx, frontCount, effectiveSlotSpacing);
                SCRATCH_C2_WX[fIdx] = centerX + latX * local[0] + fwdX * (local[1] + 35f);
                SCRATCH_C2_WY[fIdx] = centerY + latY * local[0] + fwdY * (local[1] + 35f);
                SCRATCH_C2_TAKEN[fIdx] = false;
            }
            ShipAPI singleReliefShip = null;
            if (reliefCount == 1) {
                for (int i = 0; i < n; i++) {
                    ShipAPI cand = alive.get(i);
                    if (cand != null && cand.getId() != null
                            && div.shipRankStateByShipId.get(cand.getId()) == ShipRankState.RELIEF_SAFE) {
                        singleReliefShip = cand;
                        break;
                    }
                }
            }
            for (int rIdx = 0; rIdx < reliefCount; rIdx++) {
                int slotK = frontCount + rIdx;
                float rLat;
                if (reliefCount == 1) {
                    float side = DivisionCommanderAI.computeReliefLaneSide(singleReliefShip, div, latX, latY);
                    rLat = side * Math.max(185f, effectiveSlotSpacing * 0.54f);
                } else {
                    float baseLat = (rIdx - (reliefCount - 1) * 0.5f) * (effectiveSlotSpacing * 0.86f);
                    rLat = baseLat + ((frontCount % 2 == 1) ? (effectiveSlotSpacing * 0.42f) : 0f);
                }
                SCRATCH_C2_WX[slotK] = front.x + latX * rLat - fwdX * reliefDepth;
                SCRATCH_C2_WY[slotK] = front.y + latY * rLat - fwdY * reliefDepth;
                SCRATCH_C2_TAKEN[slotK] = false;
            }
            for (int i = 0; i < n; i++) {
                ShipAPI s = alive.get(i);
                String sId = (s != null) ? s.getId() : null;
                boolean isRelief = (sId != null && div.shipRankStateByShipId.get(sId) == ShipRankState.RELIEF_SAFE);
                int startK = isRelief ? frontCount : 0;
                int endK = isRelief ? n : frontCount;
                Integer prevObj = (sId != null) ? div.assignedReliefSlotByShipId.get(sId) : null;
                int prevSlot = (prevObj != null) ? prevObj.intValue() : -1;
                int bestK = startK;
                float bestCost = Float.MAX_VALUE;
                for (int k = startK; k < endK; k++) {
                    if (SCRATCH_C2_TAKEN[k]) continue;
                    float dx = s.getLocation().x - SCRATCH_C2_WX[k];
                    float dy = s.getLocation().y - SCRATCH_C2_WY[k];
                    float dSq = dx * dx + dy * dy;
                    float cost = (k == prevSlot) ? Math.max(0f, dSq - 180f * 180f) : dSq;
                    if (cost < bestCost) {
                        bestCost = cost;
                        bestK = k;
                    }
                }
                SCRATCH_C2_TAKEN[bestK] = true;
                outSlotX[i] = SCRATCH_C2_WX[bestK];
                outSlotY[i] = SCRATCH_C2_WY[bestK];
                if (!isRelief && applyPersonalRangeOffset && s != null) {
                    float pOff = computeConstituentStandoffOffset(div, s);
                    outSlotX[i] += fwdX * pOff;
                    outSlotY[i] += fwdY * pOff;
                }
            }
            return n;
        }

        for (int k = 0; k < n; k++) {
            float[] local = computeLocalFormationOffset(div, formation, k, n, effectiveSlotSpacing);
            SCRATCH_C2_LX[k] = local[0];
            SCRATCH_C2_LY[k] = local[1];
            SCRATCH_C2_CUR_SLOTS[k].set(
                    curCx + latX * local[0] + fwdX * local[1],
                    curCy + latY * local[0] + fwdY * local[1]);
        }
        int leadIdx = findFlagshipLeadIndex(div, alive, n);
        List<ShipAPI> subAlive = (alive.size() == n) ? alive : alive.subList(0, n);
        int[] slotByShip = (n > 1) ? readPersistentSlotsNoMutate(div, subAlive, leadIdx, SCRATCH_C2_CUR_SLOTS, formation) : null;
        for (int i = 0; i < n; i++) {
            int sIdx = (i == leadIdx || slotByShip == null) ? 0 : slotByShip[i];
            if (sIdx < 0 || sIdx >= n) sIdx = i;
            outSlotX[i] = centerX + latX * SCRATCH_C2_LX[sIdx] + fwdX * SCRATCH_C2_LY[sIdx];
            outSlotY[i] = centerY + latY * SCRATCH_C2_LX[sIdx] + fwdY * SCRATCH_C2_LY[sIdx];
            if (applyPersonalRangeOffset) {
                float pOff = computeConstituentStandoffOffset(div, alive.get(i));
                outSlotX[i] += fwdX * pOff;
                outSlotY[i] += fwdY * pOff;
            }
        }
        return n;
    }

}
