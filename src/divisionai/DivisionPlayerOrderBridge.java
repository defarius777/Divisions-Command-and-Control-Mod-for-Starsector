package divisionai;

import com.fs.starfarer.api.combat.AssignmentTargetAPI;
import com.fs.starfarer.api.combat.BattleObjectiveAPI;
import com.fs.starfarer.api.combat.CombatAssignmentType;
import com.fs.starfarer.api.combat.CombatEngineAPI;
import com.fs.starfarer.api.combat.CombatFleetManagerAPI;
import com.fs.starfarer.api.combat.CombatFleetManagerAPI.AssignmentInfo;
import com.fs.starfarer.api.combat.CombatTaskManagerAPI;
import com.fs.starfarer.api.combat.DeployedFleetMemberAPI;
import com.fs.starfarer.api.combat.ShipAPI;
import divisionai.DivisionModel.BattleGroupState;
import divisionai.DivisionModel.OtcOrderType;
import divisionai.DivisionModel.DivisionArchetype;
import divisionai.DivisionModel.DivisionIntentType;
import divisionai.DivisionModel.DivisionState;
import divisionai.PermanentDivisionManager.DivisionMissionType;
import org.lwjgl.util.vector.Vector2f;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.List;

/**
 * Player Warroom Order Bridge extracted from {@link DivisionCommanderAI}.
 * Handles every-frame pooled auto-assignment scrubbing, direct player ship order checks,
 * objective/waypoint/enemy/escort/strike-craft assignment synchronization, avoid/ignore
 * filtering, and objective capper & station projection.
 */
final class DivisionPlayerOrderBridge {

    static boolean resolvedTaskManagerHandles = false;
    static Class<?> obfShipClass = null;
    static Class<?> obfFleetManagerClass = null;
    static Class<?> obfTaskManagerClass = null;
    static Class<?> obfDeployedMemberClass = null;
    static MethodHandle getDeployedFleetMemberHandle = null;
    static MethodHandle hasDirectOrdersHandle = null;
    static MethodHandle clearAssignedOrdersHandle = null;

    /**
     * Vanilla {@code BattleObjective.advance(float)} capture progress is strictly non-additive ({@code Math.max(rate)}
     * inside a {@code 700 su} circle: 1 ship captures at the exact same speed as 5 ships!).
     * Selects and caches a single healthy, able AI ship ({@code div.designatedCapperShipId}) to step onto the buoy
     * while all other wingmen hold full combat formation spacing around/ahead of it.
     */
    private static final float OBJECTIVE_CONTEST_TRIGGER_RADIUS = 1200f;
    private static final float OBJECTIVE_CONTEST_RELEASE_RADIUS = 1500f;

    private DivisionPlayerOrderBridge() {}

    /**
     * Returns true ONLY when a division advancing on a battlefield objective (TAKE_AND_HOLD) should advance
     * cautiously step-by-step in tight formation rather than racing at full meeting-engagement speed:
     *   1. The enemy already has Space control over the battlefield: attacking an enemy Station, OR
     *      the friendly fleet is being pursued in a Pursuit / Fighting Retreat battle.
     *   2. Enemy forces / Enemy Space already contest or threaten the objective (or are within 2300u of the division).
     *   3. The division commander has a Cautious / Timid temperament (aggressionBias < 0.85f).
     * In a standard Starsector pitched battle (Meeting Engagement) where the objective is uncontested at battle start,
     * returns false so divisions advance briskly at full speed to seize the objective!
     */
    public static boolean shouldAdvanceCautiouslyOnObjective(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup) {
        if (div == null) return false;
        // 1. Cautious or Timid division commander naturally advances cautiously
        if (div.commander != null && div.commander.aggressionBias < 0.85f) {
            return true;
        }
        // 2. Pursuit battle (enemy is pursuing us) or Station assault (enemy station already dominates space)
        if (myGroup != null && myGroup.missionContext == DivisionModel.MissionContextType.REARGUARD_ACTION) {
            return true;
        }
        if (engine != null) {
            try {
                if (div.side == 0 && engine.getContext() != null
                        && engine.getContext().getPlayerGoal() == com.fs.starfarer.api.fleet.FleetGoal.ESCAPE) {
                    return true;
                }
            } catch (Throwable ignored) {
            }
            List<ShipAPI> allShips = engine.getShips();
            if (allShips != null) {
                for (ShipAPI s : allShips) {
                    if (s == null || !s.isAlive() || s.isHulk()) continue;
                    if (s.getOwner() != div.side && (s.isStation() || s.isStationModule() || s.getParentStation() != null)) {
                        return true;
                    }
                }
            }
        }
        // 3. Visible enemy division or Enemy Space already contests the objective or presses near this division
        if (div.localEnemyStrength >= 8f || div.hostileSpacePressure > 6f) {
            return true;
        }
        Vector2f objLoc = (div.targetObjective != null && div.targetObjective.getLocation() != null)
                ? div.targetObjective.getLocation()
                : div.stationPoint;
        if (enemyGroup != null) {
            for (DivisionState eDiv : OtcAI.getEffectiveEnemyDivisions(engine, enemyGroup)) {
                if (eDiv == null || !eDiv.isCombatEffective()) continue;
                if (!OtcAI.isDivisionVisibleToSide(engine, div.side, eDiv)) continue;
                Vector2f ePos = OtcAI.getVisibleCentroidForSide(engine, div.side, eDiv);
                float enemyReach = Math.max(2100f, eDiv.spacePotentialRadius);
                if (DivisionCommanderAI.distance(objLoc, ePos) <= enemyReach || DivisionCommanderAI.distance(div.centroid, ePos) <= 2300f) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Enforces {@link PermanentDivisionManager.ObjectiveCapturePolicy} and lateral battle-axis discipline for
     * autonomous objective capture (never restricts explicit player Command Window objective orders!).
     */
    public static boolean canDivisionAutonomouslyCaptureObjective(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            BattleObjectiveAPI obj,
            DivisionMissionType activeMission,
            DivisionState nearestEnemyDiv,
            float distToVisibleEnemy) {
        if (div == null || obj == null || obj.getLocation() == null) return false;
        if ((div.archetype != null && div.archetype.isBattleshipArchetype())
                || div.archetype.isCarrierArchetype()
                || div.archetype == DivisionArchetype.SERVICE_GROUP) {
            return false;
        }
        PermanentDivisionManager.ObjectiveCapturePolicy policy =
                (myGroup != null && myGroup.objectiveCapturePolicy != null)
                        ? myGroup.objectiveCapturePolicy
                        : PermanentDivisionManager.ObjectiveCapturePolicy.LIGHT_FORCES_ONLY;
        if (policy == PermanentDivisionManager.ObjectiveCapturePolicy.DIRECT_ORDERS_ONLY) {
            return false;
        }

        boolean isCruiserLine = div.archetype != null && div.archetype.isCruiserArchetype() && !div.archetype.isPhaseArchetype();
        float distToObj = (div.centroid != null) ? DivisionCommanderAI.distance(div.centroid, obj.getLocation()) : 4000f;
        float axisX = (div.centroid != null) ? div.centroid.x : 0f;
        if (myGroup != null) {
            axisX = myGroup.fleetCentroid.x + (div.hasFleetFormationOffset ? div.fleetFormationOffset.x : 0f);
            if (myGroup.hasEnemyCenterOfGravity) {
                axisX = axisX * 0.65f + myGroup.enemyCenterOfGravity.x * 0.35f;
            }
        }
        float offAxisDist = Math.abs(obj.getLocation().x - axisX);
        boolean battleUnderwayElsewhere = false;
        if (myGroup != null && (myGroup.engagedDivisionCount >= 1 || myGroup.fleetEngagementLevel >= 0.18f)) {
            Vector2f fightCenter = null;
            if (myGroup.hasEnemyCenterOfGravity) {
                fightCenter = myGroup.enemyCenterOfGravity;
            } else if (nearestEnemyDiv != null) {
                fightCenter = OtcAI.getVisibleCentroidForSide(engine, div.side, nearestEnemyDiv);
            }
            if (fightCenter != null && DivisionCommanderAI.distance(obj.getLocation(), fightCenter) > 2500f) {
                battleUnderwayElsewhere = true;
            }
        }

        switch (policy) {
            case FLEET_AXIS_ONLY: {
                if (battleUnderwayElsewhere) return false;
                if (isCruiserLine && activeMission != DivisionMissionType.SCOUTING) return false;
                return offAxisDist <= 1350f && distToObj <= 2200f;
            }
            case ACTIVE_CONTEST: {
                if (div.archetype == DivisionArchetype.CRUISER_DIVISION && activeMission != DivisionMissionType.SCOUTING) {
                    return !battleUnderwayElsewhere && offAxisDist <= 2800f && distToVisibleEnemy > 2400f;
                }
                return !battleUnderwayElsewhere || div.isFastFlanker || activeMission == DivisionMissionType.SCOUTING || distToObj <= 2400f;
            }
            case LIGHT_FORCES_ONLY:
            default: {
                if (isCruiserLine) {
                    if (activeMission == DivisionMissionType.SCOUTING) {
                        return !battleUnderwayElsewhere && offAxisDist <= 2200f;
                    }
                    // Cruiser divisions never split out of the battle line to cap distant/flank objectives;
                    // they may only pick up an objective sitting directly inside their advance lane while unengaged!
                    return !battleUnderwayElsewhere
                            && distToVisibleEnemy > 3000f
                            && offAxisDist <= 850f
                            && distToObj <= 1600f;
                }
                if (battleUnderwayElsewhere && !div.isFastFlanker && activeMission != DivisionMissionType.SCOUTING && distToObj > 3000f) {
                    return false;
                }
                return true;
            }
        }
    }

    /**
     * Respects explicit Command Window orders (such as CAPTURE / ASSAULT / DEFEND on a control point,
     * RALLY, ESCORT, RETREAT, etc.) so Division AI never pulls ships away from player-ordered control points.
     * In vanilla Starsector, ships without an explicit task have assignment == null or SEARCH_AND_DESTROY.
     */
    static void ensureTaskManagerHandles(Object tmObj) {
        if (resolvedTaskManagerHandles || tmObj == null) return;
        resolvedTaskManagerHandles = true;
        try {
            ClassLoader cl = tmObj.getClass().getClassLoader();
            obfShipClass = Class.forName("com.fs.starfarer.combat.entities.Ship", false, cl);
            obfFleetManagerClass = Class.forName("com.fs.starfarer.combat.CombatFleetManager", false, cl);
            obfTaskManagerClass = Class.forName("com.fs.starfarer.combat.tasks.CombatTaskManager", false, cl);
            obfDeployedMemberClass = ObfuscatedBytecodeBridge.resolveClassOrMethodReturn(
                    cl, "com.fs.starfarer.combat.CombatFleetManager$O0", obfFleetManagerClass.getName(), "getBiggestStation");
            MethodHandles.Lookup lookup = MethodHandles.lookup();
            getDeployedFleetMemberHandle = lookup.findVirtual(
                    obfFleetManagerClass,
                    "getDeployedFleetMember",
                    MethodType.methodType(obfDeployedMemberClass, obfShipClass));
            hasDirectOrdersHandle = lookup.findVirtual(
                    obfTaskManagerClass,
                    "hasDirectOrders",
                    MethodType.methodType(boolean.class, obfDeployedMemberClass));
            clearAssignedOrdersHandle = lookup.findVirtual(
                    obfTaskManagerClass,
                    "clearAssignedOrders",
                    MethodType.methodType(void.class, obfDeployedMemberClass));
        } catch (Throwable t) {
            hasDirectOrdersHandle = null;
            clearAssignedOrdersHandle = null;
            if (tmObj != null && tmObj.getClass().getName().startsWith("com.fs.starfarer.combat.")) {
                DivisionCommanderAI.LOG.warn("[DivisionAI] Obfuscated CombatTaskManager MethodHandle resolution failed: " + t);
            }
        }
    }

    /**
     * Runs every frame inside {@code DivisionAICombatPlugin.advance} (immediately after
     * {@code CombatTaskManager.advance} runs {@code fillTasks()} and BEFORE {@code CombatState.traverse}
     * advances the Warroom order-arrow manager {@code com.fs.starfarer.combat.new.O0OO}).
     *
     * <p>Why this must run every frame rather than only on 0.50s C2 ticks:
     * Vanilla's {@code CombatTaskManager.advance} runs {@code fillTasks()} every 0.5–1.0s and auto-assigns
     * pooled tasks (such as a Warroom {@code CAPTURE} order on a Comm Relay) to ships across the fleet.
     * If {@code clearAssignedOrders} only runs on 0.50s C2 ticks, {@code O0OO.super(float)} sees all ~25 fleet
     * ships gain a task order on the {@code fillTasks()} frame and then lose it on the C2 tick frame, pushing
     * 25–50 fading-out {@code O0OO$o} arrow instances per second into {@code O0OO.\u00d600000} (a LinkedList
     * from which vanilla Starsector NEVER removes faded-out arrows, causing 50,000–100,000+ invisible OpenGL
     * quad draw calls per Warroom frame). Clearing pooled auto-assignments on the exact same frame inside
     * {@code engine.advance} prevents {@code O0OO} from ever observing the transient auto-assignment.
     */
    public static void scrubPooledAutoAssignmentsEveryFrame(CombatEngineAPI engine, BattleGroupState myGroup) {
        scrubPooledAutoAssignmentsEveryFrame(engine, myGroup, null);
    }

    public static void scrubPooledAutoAssignmentsEveryFrame(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup) {
        if (engine == null || myGroup == null || myGroup.divisions.isEmpty()) return;
        CombatFleetManagerAPI fm = engine.getFleetManager(myGroup.side);
        if (fm == null) return;
        if (myGroup.side == 0 && !myGroup.isAlliedAi) {
            syncAllPlayerCommandAssignments(engine, myGroup, enemyGroup);
        }
        for (int dIdx = 0, dSize = myGroup.divisions.size(); dIdx < dSize; dIdx++) {
            DivisionState div = myGroup.divisions.get(dIdx);
            if (div == null || div.members.isEmpty()) continue;
            for (int mIdx = 0, mSize = div.members.size(); mIdx < mSize; mIdx++) {
                ShipAPI ship = div.members.get(mIdx);
                if (ship == null || !ship.isAlive() || ship.isHulk()) continue;
                if (OtcAI.isPlayerManuallyPiloting(engine, ship)) continue;
                CombatTaskManagerAPI tm = fm.getTaskManager(ship.isAlly());
                if (tm == null) continue;
                hasExplicitCommandOrder(ship, div, myGroup, tm);
            }
        }
    }

    static boolean isAutoEscortAssignmentType(CombatAssignmentType t) {
        return t == CombatAssignmentType.LIGHT_ESCORT
                || t == CombatAssignmentType.MEDIUM_ESCORT
                || t == CombatAssignmentType.HEAVY_ESCORT;
    }

    static boolean isPlayerSpatialWaypointAssignment(AssignmentInfo info) {
        if (info == null || info.getType() == null || info.getTarget() == null) return false;
        AssignmentTargetAPI target = info.getTarget();
        if (target.getLocation() == null) return false;
        if (target instanceof BattleObjectiveAPI
                || target instanceof ShipAPI
                || target instanceof DeployedFleetMemberAPI) {
            return false;
        }
        CombatAssignmentType t = info.getType();
        return t == CombatAssignmentType.RALLY_TASK_FORCE
                || t == CombatAssignmentType.RECON
                || t == CombatAssignmentType.RALLY_CIVILIAN
                || t == CombatAssignmentType.RALLY_STRIKE_FORCE
                || t == CombatAssignmentType.RALLY_CARRIER
                || t == CombatAssignmentType.DEFEND
                || t == CombatAssignmentType.CONTROL
                || t == CombatAssignmentType.ASSAULT
                || t == CombatAssignmentType.STRIKE;
    }

    static boolean hasLiveHostileCombatShipsOnField(CombatEngineAPI engine, int friendlySide) {
        if (engine == null || engine.getShips() == null) return false;
        List<ShipAPI> ships = engine.getShips();
        for (int i = 0, n = ships.size(); i < n; i++) {
            ShipAPI s = ships.get(i);
            if (s == null || !s.isAlive() || s.isHulk() || s.isFighter()) continue;
            if (s.getOwner() != friendlySide && s.getOwner() != 100) {
                if (s.getMaxSpeed() <= 1f && (s.getAllWeapons() == null || s.getAllWeapons().isEmpty())) {
                    continue;
                }
                return true;
            }
        }
        return false;
    }

    private static boolean hasUnassignedFriendlyPlayerCombatShip(CombatEngineAPI engine, BattleGroupState myGroup) {
        if (engine == null || myGroup == null || engine.getShips() == null) return false;
        java.util.Set<ShipAPI> inDiv = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        for (int i = 0; i < myGroup.divisions.size(); i++) {
            DivisionState d = myGroup.divisions.get(i);
            if (d == null) continue;
            inDiv.addAll(d.members);
        }
        List<ShipAPI> ships = engine.getShips();
        for (int i = 0, n = ships.size(); i < n; i++) {
            ShipAPI s = ships.get(i);
            if (s == null || !s.isAlive() || s.isHulk() || s.isFighter() || s.isStation() || s.isStationModule()) continue;
            if (s.getOwner() == 0 && !s.isAlly() && !OtcAI.isPlayerManuallyPiloting(engine, s) && !inDiv.contains(s)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Returns true when a ship has an explicit per-ship direct order in the Command Window
     * ({@code CombatTaskManager.hasDirectOrders(o0) == true}), as opposed to a pooled task auto-assigned by
     * {@code CombatTaskManager.fillTasks()} (which otherwise hijacks battleships/cruisers onto control points!).
     * In headless mock tests where obfuscated classes are absent, falls back to true.
     */
    static boolean isDirectPlayerShipOrder(ShipAPI ship, CombatTaskManagerAPI tm, boolean clearIfPooledAutoAssignment) {
        if (ship == null || tm == null) return false;
        ensureTaskManagerHandles(tm);
        if (hasDirectOrdersHandle == null
                || obfTaskManagerClass == null
                || !obfTaskManagerClass.isInstance(tm)
                || obfShipClass == null
                || !obfShipClass.isInstance(ship)) {
            return true;
        }
        try {
            CombatEngineAPI engine = com.fs.starfarer.api.Global.getCombatEngine();
            CombatFleetManagerAPI fm = (engine != null) ? engine.getFleetManager(ship.getOriginalOwner()) : null;
            if (fm == null || !obfFleetManagerClass.isInstance(fm)) return true;
            Object deployedMember = getDeployedFleetMemberHandle.invoke(fm, ship);
            if (deployedMember == null) return false;
            boolean direct = (boolean) hasDirectOrdersHandle.invoke(tm, deployedMember);
            if (!direct && clearIfPooledAutoAssignment && clearAssignedOrdersHandle != null) {
                clearAssignedOrdersHandle.invoke(tm, deployedMember);
            }
            return direct;
        } catch (Throwable ignored) {
            return true;
        }
    }

    static boolean hasExplicitCommandOrder(ShipAPI ship, DivisionState div, BattleGroupState myGroup, CombatTaskManagerAPI tm) {
        if (ship == null) return false;
        if (ship.isDirectRetreat()) return true;
        boolean isRearguardEscape = (myGroup != null && myGroup.missionContext == DivisionModel.MissionContextType.REARGUARD_ACTION);
        if (ship.isRetreating()) {
            // In REARGUARD_ACTION (FleetGoal.ESCAPE), vanilla CombatFleetManager sets non-direct retreat
            // (isRetreating() == true, isDirectRetreat() == false) on all escaping ships so they can exit the top edge.
            // Keep vanilla's RETREAT assignment intact (do NOT clear it), and allow Division Commander C2 to coordinate
            // weapons, fighters, and rearguard withdrawal unless the ship has a per-ship direct order or the division is retiring!
            if (!isRearguardEscape) return true;
            if (div != null && div.currentIntent == DivisionIntentType.BREAK_OFF_AND_RETIRE) return true;
            return isDirectPlayerShipOrder(ship, tm, false);
        }
        if (tm == null) return false;
        AssignmentInfo info = tm.getAssignmentFor(ship);
        if (info == null || info.getType() == null) return false;
        CombatAssignmentType t = info.getType();
        if (t == CombatAssignmentType.SEARCH_AND_DESTROY) {
            return false;
        }
        if (t == CombatAssignmentType.RETREAT || t == CombatAssignmentType.REPAIR_AND_REFIT) {
            if (isRearguardEscape && t == CombatAssignmentType.RETREAT) {
                if (div != null && div.currentIntent == DivisionIntentType.BREAK_OFF_AND_RETIRE) return true;
                return isDirectPlayerShipOrder(ship, tm, false);
            }
            return true;
        }
        // C2-INV-08 Harmonized Division Integrity:
        // Ships belonging to a Division (div != null) NEVER detach individually for objectives, enemy targets,
        // escorts, or waypoints. Pooled auto-assignments are scrubbed immediately so vanilla's orderResponseModule
        // and arrow manager never tug division members out of formation, while Direct per-ship orders remain intact
        // in CombatTaskManager so syncAllPlayerCommandAssignments promotes them atomically to the entire division!
        if (div != null) {
            if (isPlayerSpatialWaypointAssignment(info)) {
                AssignmentTargetAPI wp = info.getTarget();
                boolean divMarchingToThisWp = div.underDirectWaypointOrder && div.activeWaypoint == wp;
                if (divMarchingToThisWp) {
                    return false;
                }
                isDirectPlayerShipOrder(ship, tm, true);
                return false;
            }
            AssignmentTargetAPI tgt = info.getTarget();
            boolean isCustomPeacefulTarget = !(tgt instanceof BattleObjectiveAPI)
                    && !(tgt instanceof ShipAPI)
                    && !(tgt instanceof DeployedFleetMemberAPI)
                    && !isAutoEscortAssignmentType(t)
                    && t != CombatAssignmentType.AVOID
                    && t != CombatAssignmentType.IGNORE;
            if (isCustomPeacefulTarget) {
                CombatEngineAPI curEngine = com.fs.starfarer.api.Global.getCombatEngine();
                if (curEngine != null && !hasLiveHostileCombatShipsOnField(curEngine, myGroup != null ? myGroup.side : 0)) {
                    if (div.isUnderAnyPlayerCommandOrder()) {
                        isDirectPlayerShipOrder(ship, tm, true);
                        return false;
                    }
                    return true;
                }
            }
            isDirectPlayerShipOrder(ship, tm, true);
            return false;
        }
        if (isAutoEscortAssignmentType(t)) {
            return isDirectPlayerShipOrder(ship, tm, true);
        }
        return isDirectPlayerShipOrder(ship, tm, true);
    }

    private static boolean isObjectiveClaimedByAnyDivision(BattleObjectiveAPI obj, BattleGroupState myGroup) {
        if (obj == null || myGroup == null || myGroup.divisions == null) return false;
        for (int i = 0; i < myGroup.divisions.size(); i++) {
            DivisionState d = myGroup.divisions.get(i);
            if (d != null && d.isCombatEffective()
                    && ((d.underDirectObjectiveOrder && d.targetObjective == obj)
                    || (d.currentIntent == DivisionIntentType.TAKE_AND_HOLD && d.targetObjective == obj))) {
                return true;
            }
        }
        return false;
    }

    private static boolean isWaypointClaimedByAnyDivision(AssignmentTargetAPI wp, BattleGroupState myGroup) {
        if (wp == null || myGroup == null || myGroup.divisions == null) return false;
        for (int i = 0; i < myGroup.divisions.size(); i++) {
            DivisionState d = myGroup.divisions.get(i);
            if (d != null && d.isCombatEffective() && d.underDirectWaypointOrder && d.activeWaypoint == wp) {
                return true;
            }
        }
        return false;
    }

    public static void syncAllPlayerCommandAssignments(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup) {
        if (engine == null || myGroup == null || myGroup.side != 0 || myGroup.isAlliedAi) return;
        syncPlayerObjectiveAssignmentsForGroup(engine, myGroup);
        syncPlayerWaypointAssignmentsForGroup(engine, myGroup);
        syncPlayerEnemyAndEscortAssignmentsForGroup(engine, myGroup, enemyGroup);
    }

    static boolean isShipIgnoredOrAvoidedByPlayer(BattleGroupState myGroup, ShipAPI ship) {
        if (myGroup == null || ship == null) return false;
        if (myGroup.playerIgnoredEnemyShips.contains(ship)) return true;
        for (int i = 0; i < myGroup.playerAvoidedTargets.size(); i++) {
            AssignmentTargetAPI t = myGroup.playerAvoidedTargets.get(i);
            if (extractTargetShip(t) == ship) return true;
        }
        return false;
    }

    public static boolean isEnemyDivisionAllIgnoredOrAvoided(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            DivisionState enemyDiv) {
        if (myGroup == null || enemyDiv == null) return false;
        if (myGroup.playerIgnoredEnemyShips.isEmpty() && myGroup.playerAvoidedTargets.isEmpty()) return false;
        List<ShipAPI> alive = enemyDiv.getAliveMembers();
        if (alive.isEmpty()) return false;
        int checked = 0;
        for (int i = 0; i < alive.size(); i++) {
            ShipAPI s = alive.get(i);
            if (s == null || !s.isAlive() || s.isHulk() || s.isFighter()) continue;
            if (engine != null && !OtcAI.isShipVisibleToSide(engine, myGroup.side, s)) continue;
            checked++;
            if (!isShipIgnoredOrAvoidedByPlayer(myGroup, s)) {
                return false;
            }
        }
        return checked > 0;
    }

    static ShipAPI extractTargetShip(AssignmentTargetAPI target) {
        if (target instanceof ShipAPI) {
            return (ShipAPI) target;
        }
        if (target instanceof DeployedFleetMemberAPI) {
            return ((DeployedFleetMemberAPI) target).getShip();
        }
        return null;
    }

    static void computeFallbackShipStandoffPoint(
            DivisionState div,
            Vector2f enemyLoc,
            float desiredDist,
            Vector2f out) {
        if (div == null || out == null) return;
        if (enemyLoc == null) {
            out.set(div.centroid);
            return;
        }
        float dx = div.centroid.x - enemyLoc.x;
        float dy = div.centroid.y - enemyLoc.y;
        float len = (float) Math.sqrt(dx * dx + dy * dy);
        float band = Math.max(680f, desiredDist);
        if (len > 1f) {
            out.set(enemyLoc.x + dx / len * band, enemyLoc.y + dy / len * band);
        } else {
            out.set(enemyLoc.x, enemyLoc.y + (div.side == 0 ? -band : band));
        }
    }

    public static void computeDirectShipEscortStation(
            CombatEngineAPI engine,
            DivisionState escortDiv,
            ShipAPI guardedShip,
            DivisionState nearestEnemyDiv,
            Vector2f out) {
        if (escortDiv == null || guardedShip == null || guardedShip.getLocation() == null || out == null) return;
        Vector2f gLoc = guardedShip.getLocation();
        float dirX = 0f;
        float dirY = (escortDiv.side == 0) ? 1f : -1f;
        if (nearestEnemyDiv != null && OtcAI.isDivisionVisibleToSide(engine, escortDiv.side, nearestEnemyDiv)) {
            Vector2f eLoc = OtcAI.getVisibleCentroidForSide(engine, escortDiv.side, nearestEnemyDiv);
            float dx = eLoc.x - gLoc.x;
            float dy = eLoc.y - gLoc.y;
            float len = (float) Math.sqrt(dx * dx + dy * dy);
            if (len > 1f) {
                dirX = dx / len;
                dirY = dy / len;
            }
        }
        float guardRadius = Math.max(90f, guardedShip.getCollisionRadius());
        float escortWeightMult = 1.0f;
        if (escortDiv.directEscortOrderType == CombatAssignmentType.LIGHT_ESCORT) {
            escortWeightMult = 1.22f;
        } else if (escortDiv.directEscortOrderType == CombatAssignmentType.HEAVY_ESCORT
                || escortDiv.directEscortOrderType == CombatAssignmentType.DEFEND) {
            escortWeightMult = 0.78f;
        }
        float screenDist = Math.max(380f, (guardRadius + 420f) * escortWeightMult);
        out.set(gLoc.x + dirX * screenDist, gLoc.y + dirY * screenDist);
    }

    static void applyPlayerAvoidKeepOutOffset(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup) {
        if (div == null || myGroup == null || myGroup.side != 0 || myGroup.isAlliedAi) return;
        if (myGroup.playerAvoidedTargets.isEmpty()) return;
        if (div.underDirectObjectiveOrder || div.underDirectWaypointOrder) return;
        float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        for (int i = 0; i < myGroup.playerAvoidedTargets.size(); i++) {
            AssignmentTargetAPI avoidTgt = myGroup.playerAvoidedTargets.get(i);
            if (avoidTgt == null || avoidTgt.getLocation() == null) continue;
            ShipAPI avoidShip = extractTargetShip(avoidTgt);
            if (avoidShip != null) {
                if (!avoidShip.isAlive() || avoidShip.isHulk()) continue;
                if (div.underDirectEnemyOrder && div.directTargetEnemyShip == avoidShip) continue;
                if (engine != null && !OtcAI.isShipVisibleToSide(engine, div.side, avoidShip)) continue;
            }
            Vector2f aLoc = avoidTgt.getLocation();
            float keepOut = 2350f * rScale;
            if (avoidShip != null) {
                keepOut = Math.max(keepOut,
                        BattlefieldFirepowerEvaluator.estimateMaxDirectWeaponRange(avoidShip) + 850f * rScale);
            }
            float dx = div.stationPoint.x - aLoc.x;
            float dy = div.stationPoint.y - aLoc.y;
            float dist = (float) Math.sqrt(dx * dx + dy * dy);
            if (dist < keepOut) {
                if (dist > 1f) {
                    div.stationPoint.set(aLoc.x + (dx / dist) * keepOut, aLoc.y + (dy / dist) * keepOut);
                } else {
                    float fdx = div.centroid.x - aLoc.x;
                    float fdy = div.centroid.y - aLoc.y;
                    float flen = (float) Math.sqrt(fdx * fdx + fdy * fdy);
                    if (flen > 1f) {
                        div.stationPoint.set(aLoc.x + (fdx / flen) * keepOut, aLoc.y + (fdy / flen) * keepOut);
                    } else {
                        div.stationPoint.set(aLoc.x, aLoc.y - keepOut);
                    }
                }
            }
        }
    }

    static float computeHostileTsfcNearPoint(
            CombatEngineAPI engine,
            int friendlySide,
            Vector2f point,
            float radius) {
        return computeHostileTsfcNearPoint(engine, friendlySide, point, radius, false);
    }

    static float computeHostileTsfcNearPoint(
            CombatEngineAPI engine,
            int friendlySide,
            Vector2f point,
            float radius,
            boolean ownedObjectiveSight) {
        if (engine == null || point == null || engine.getShips() == null) return 0f;
        float rSq = radius * radius;
        float objSightSq = ownedObjectiveSight ? radius * radius : 0f;
        float totalTsfc = 0f;
        List<ShipAPI> ships = engine.getShips();
        for (int i = 0, n = ships.size(); i < n; i++) {
            ShipAPI s = ships.get(i);
            if (s == null || !s.isAlive() || s.isHulk() || s.isFighter()) continue;
            if (s.getOwner() == friendlySide || s.getOwner() == 100) continue;
            Vector2f loc = s.getLocation();
            if (loc == null) continue;
            float dx = loc.x - point.x;
            float dy = loc.y - point.y;
            float dSq = dx * dx + dy * dy;
            if (dSq <= rSq && (OtcAI.isShipVisibleToSide(engine, friendlySide, s) || (ownedObjectiveSight && dSq <= objSightSq))) {
                totalTsfc += Math.max(2f, BattlefieldFirepowerEvaluator.computeEffectiveShipCombatPower(s));
            }
        }
        return totalTsfc;
    }

    private static float getEffectiveDivisionTsfc(DivisionState d) {
        if (d == null) return 0f;
        if (d.tsfCombatPower > 0.5f) return d.tsfCombatPower;
        float sum = 0f;
        for (ShipAPI s : d.getAliveMembers()) {
            sum += Math.max(2f, BattlefieldFirepowerEvaluator.computeEffectiveShipCombatPower(s));
        }
        return Math.max(4f, sum);
    }

    /**
     * Synchronizes {@code underDirectObjectiveOrder} and {@code targetObjective} across all player divisions in
     * {@code myGroup} using deterministic global matching + TSFC threat scaling so OTC planning and division evaluation
     * immediately respect all player-issued Objective orders (`CAPTURE`, `CONTROL`, `DEFEND`, `ASSAULT`) across all OTC modes.
     */
    public static void syncPlayerObjectiveAssignmentsForGroup(CombatEngineAPI engine, BattleGroupState myGroup) {
        if (engine == null || myGroup == null || myGroup.side != 0 || myGroup.divisions.isEmpty()) return;
        java.util.Map<DivisionState, CombatAssignmentType> orderTypes = new java.util.IdentityHashMap<>();
        java.util.Map<DivisionState, BattleObjectiveAPI> matched =
                resolvePlayerObjectiveAssignmentsForGroup(engine, myGroup, orderTypes);
        for (int i = 0; i < myGroup.divisions.size(); i++) {
            DivisionState d = myGroup.divisions.get(i);
            if (d == null) continue;
            if (!d.isCombatEffective()) {
                if (d.underDirectObjectiveOrder) {
                    d.underDirectObjectiveOrder = false;
                }
                d.directObjectiveOrderType = null;
                d.designatedCapperShipId = null;
                continue;
            }
            BattleObjectiveAPI obj = matched.get(d);
            if (obj != null) {
                d.underDirectObjectiveOrder = true;
                d.targetObjective = obj;
                CombatAssignmentType t = orderTypes.get(d);
                d.directObjectiveOrderType = (t != null) ? t : CombatAssignmentType.CAPTURE;
                if (d.underDirectWaypointOrder) {
                    d.underDirectWaypointOrder = false;
                    d.activeWaypoint = null;
                }
                if (d.underDirectEnemyOrder) {
                    d.underDirectEnemyOrder = false;
                    d.directEnemyOrderType = null;
                    d.directTargetEnemyShip = null;
                }
                if (d.underDirectEscortOrder) {
                    d.underDirectEscortOrder = false;
                    d.directEscortOrderType = null;
                    d.directEscortTargetShip = null;
                }
                if (d.otcOrder != null) {
                    d.otcOrder.clear();
                    d.appliedOtcOrderVersion = d.otcOrder.version;
                }
            } else if (d.underDirectObjectiveOrder) {
                d.underDirectObjectiveOrder = false;
                d.directObjectiveOrderType = null;
                d.designatedCapperShipId = null;
            }
        }
    }

    static java.util.Map<DivisionState, BattleObjectiveAPI> resolvePlayerObjectiveAssignmentsForGroup(
            CombatEngineAPI engine,
            BattleGroupState myGroup) {
        return resolvePlayerObjectiveAssignmentsForGroup(engine, myGroup, null);
    }

    static java.util.Map<DivisionState, BattleObjectiveAPI> resolvePlayerObjectiveAssignmentsForGroup(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            java.util.Map<DivisionState, CombatAssignmentType> orderTypesOut) {
        if (engine == null || myGroup == null || myGroup.side != 0 || myGroup.divisions == null || myGroup.divisions.isEmpty()) {
            return java.util.Collections.emptyMap();
        }
        CombatFleetManagerAPI fm = engine.getFleetManager(0);
        CombatTaskManagerAPI tm = (fm != null) ? fm.getTaskManager(false) : null;
        if (tm == null) return java.util.Collections.emptyMap();

        List<DivisionState> allPlayerDivs = new java.util.ArrayList<>(myGroup.divisions.size());
        int nonCarrierDivCount = 0;
        int nonBattleshipNonCarrierDivCount = 0;
        for (int i = 0; i < myGroup.divisions.size(); i++) {
            DivisionState d = myGroup.divisions.get(i);
            if (d == null || !d.isCombatEffective()) continue;
            if (d.side != 0 || (d.flagship != null && d.flagship.isAlly())) continue;
            allPlayerDivs.add(d);
            boolean isCarrier = d.archetype != null && d.archetype.isCarrierArchetype();
            boolean isBattleship = d.archetype != null && d.archetype.isBattleshipArchetype();
            if (!isCarrier) {
                nonCarrierDivCount++;
                if (!isBattleship) {
                    nonBattleshipNonCarrierDivCount++;
                }
            }
        }
        if (allPlayerDivs.isEmpty()) return java.util.Collections.emptyMap();

        java.util.Map<DivisionState, BattleObjectiveAPI> result = new java.util.IdentityHashMap<>();
        java.util.Map<BattleObjectiveAPI, Float> assignedTsfcByObj = new java.util.IdentityHashMap<>();
        java.util.Set<BattleObjectiveAPI> claimedObjectives = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);

        // Pass 1: Direct per-ship objective assignments (explicitly assigned to >= 1 ship in a division in the Warroom).
        // Rule B: Selecting even 1 ship in a division promotes the order atomically to its entire division!
        for (int i = 0; i < allPlayerDivs.size(); i++) {
            DivisionState d = allPlayerDivs.get(i);
            BattleObjectiveAPI directObj = null;
            CombatAssignmentType directType = null;
            for (ShipAPI s : d.getAliveMembers()) {
                AssignmentInfo info = tm.getAssignmentFor(s);
                if (info != null && info.getTarget() instanceof BattleObjectiveAPI
                        && isDirectPlayerShipOrder(s, tm, false)) {
                    BattleObjectiveAPI obj = (BattleObjectiveAPI) info.getTarget();
                    if (directObj == null
                            || (obj == directObj && info.getType() == CombatAssignmentType.ASSAULT)) {
                        directObj = obj;
                        directType = (info.getType() != null) ? info.getType() : CombatAssignmentType.CAPTURE;
                    }
                }
            }
            if (directObj != null) {
                boolean isOwnedNonAssault = directObj.getOwner() == 0 && directType != CombatAssignmentType.ASSAULT;
                boolean alreadyContestingThisObj = d.underDirectObjectiveOrder && d.targetObjective == directObj;
                float contestRadius = (alreadyContestingThisObj
                        ? OBJECTIVE_CONTEST_RELEASE_RADIUS
                        : OBJECTIVE_CONTEST_TRIGGER_RADIUS) * rScale;
                float threatTsfc = (directObj.getLocation() != null)
                        ? computeHostileTsfcNearPoint(engine, 0, directObj.getLocation(), contestRadius, directObj.getOwner() == 0)
                        : 0f;
                // Rule A (CONTROL = Contest): On an already-owned objective, only contest while an enemy ship actually
                // enters the pad-contest zone (1,200u entry / 1,500u hysteresis); never park a garrison when clear!
                if (isOwnedNonAssault && threatTsfc <= 0.5f) {
                    continue;
                }
                result.put(d, directObj);
                if (orderTypesOut != null) {
                    orderTypesOut.put(d, directType);
                }
                claimedObjectives.add(directObj);
                assignedTsfcByObj.put(directObj,
                        assignedTsfcByObj.getOrDefault(directObj, 0f) + getEffectiveDivisionTsfc(d));
            }
        }

        boolean unassignedShipsExist = hasUnassignedFriendlyPlayerCombatShip(engine, myGroup);
        boolean liveEnemiesOnField = hasLiveHostileCombatShipsOnField(engine, 0);
        List<DivisionState> availDivs = new java.util.ArrayList<>(allPlayerDivs.size());
        for (int i = 0; i < allPlayerDivs.size(); i++) {
            DivisionState d = allPlayerDivs.get(i);
            if (result.containsKey(d)) continue;
            boolean isCarrier = d.archetype != null && d.archetype.isCarrierArchetype();
            if (isCarrier && (nonCarrierDivCount > 0 || unassignedShipsExist)) {
                continue;
            }
            availDivs.add(d);
        }
        if (availDivs.isEmpty()) return result;

        // Pass 2: Pooled objective orders in tm.getAllAssignments() -- match 1 suited division per active objective
        // (multiple divisions only pile onto the same objective when explicitly Direct-ordered in Pass 1, keeping the
        // OTC main battle line intact!)
        List<AssignmentInfo> all = tm.getAllAssignments();
        if (all == null || all.isEmpty()) return result;

        List<BattleObjectiveAPI> pooledObjs = new java.util.ArrayList<>();
        List<CombatAssignmentType> pooledTypes = new java.util.ArrayList<>();
        List<Float> pooledThreatTsfc = new java.util.ArrayList<>();

        for (int i = 0; i < all.size(); i++) {
            AssignmentInfo info = all.get(i);
            if (info == null || !(info.getTarget() instanceof BattleObjectiveAPI)) continue;
            CombatAssignmentType t = info.getType();
            if (t != CombatAssignmentType.CAPTURE
                    && t != CombatAssignmentType.ASSAULT
                    && t != CombatAssignmentType.CONTROL
                    && t != CombatAssignmentType.DEFEND
                    && t != CombatAssignmentType.RECON) {
                continue;
            }
            BattleObjectiveAPI obj = (BattleObjectiveAPI) info.getTarget();
            if (claimedObjectives.contains(obj)) continue;
            boolean anyAlreadyContestingObj = isObjectiveClaimedByAnyDivision(obj, myGroup);
            float threatRadius = ((t == CombatAssignmentType.ASSAULT)
                    ? 2650f
                    : (anyAlreadyContestingObj ? OBJECTIVE_CONTEST_RELEASE_RADIUS : OBJECTIVE_CONTEST_TRIGGER_RADIUS)) * rScale;
            float threatTsfc = (obj.getLocation() != null)
                    ? computeHostileTsfcNearPoint(engine, 0, obj.getLocation(), threatRadius, obj.getOwner() == 0)
                    : 0f;
            int existingIdx = pooledObjs.indexOf(obj);
            if (existingIdx >= 0) {
                if (t == CombatAssignmentType.ASSAULT) {
                    pooledTypes.set(existingIdx, CombatAssignmentType.ASSAULT);
                }
                continue;
            }
            // Rule A (CONTROL = Contest): Already-owned non-ASSAULT objectives require contesting ONLY while a visible
            // enemy ship actually enters the pad-contest perimeter (1,200u entry / 1,500u hysteresis). Never pull
            // divisions out of the main battle to "garrison" an uncontested friendly point!
            if (obj.getOwner() == 0 && t != CombatAssignmentType.ASSAULT) {
                if (threatTsfc <= 0.5f) {
                    continue;
                }
            }
            pooledObjs.add(obj);
            pooledTypes.add(t);
            pooledThreatTsfc.add(threatTsfc);
        }

        while (!pooledObjs.isEmpty() && !availDivs.isEmpty()) {
            int availLightOrDdCount = 0;
            for (int dIdx = 0; dIdx < availDivs.size(); dIdx++) {
                if (isLightOrDestroyerContestDivision(availDivs.get(dIdx))) {
                    availLightOrDdCount++;
                }
            }
            DivisionState bestDiv = null;
            int bestObjIdx = -1;
            int bestDivIdx = -1;
            float bestScore = -900000f;

            for (int oIdx = 0; oIdx < pooledObjs.size(); oIdx++) {
                BattleObjectiveAPI obj = pooledObjs.get(oIdx);
                CombatAssignmentType objType = pooledTypes.get(oIdx);
                boolean isAssault = (objType == CombatAssignmentType.ASSAULT);
                for (int dIdx = 0; dIdx < availDivs.size(); dIdx++) {
                    DivisionState d = availDivs.get(dIdx);
                    if (!isAssault && liveEnemiesOnField) {
                        // Never pull the fleet's Main Effort or a division actively covering a friendly withdrawal onto a pooled buoy!
                        if ((d == myGroup.mainEffortDivision || d.isCoveringFriend
                                || (d.otcOrder != null && d.otcOrder.type == OtcOrderType.REINFORCE))
                                && (availDivs.size() > 1 || obj.getOwner() == 0)) {
                            continue;
                        }
                        if (d.archetype != null
                                && (d.archetype.isBattleshipArchetype() || d.archetype.isBattlecarrierArchetype())
                                && (nonBattleshipNonCarrierDivCount > 0 || unassignedShipsExist || obj.getOwner() == 0)) {
                            continue;
                        }
                        // Protect Line Cruisers, Battlecruisers, and Durable Line Anvils from CONTROL/DEFEND poaching:
                        // Standing CONTROL / DEFEND orders (whether the point is owned OR enemy-flipped!) must NEVER pull
                        // heavy battleline divisions away from the fleet fight when light/DD divisions or unassigned hulls exist,
                        // or whenever the heavy division is engaged in active combat!
                        boolean isControlOrOwnedContest = obj.getOwner() == 0
                                || objType == CombatAssignmentType.CONTROL
                                || objType == CombatAssignmentType.DEFEND;
                        if (isControlOrOwnedContest && isHeavyBattlelineDivision(d)) {
                            boolean committedInBattle = isDivisionCommittedInActiveCombat(d, myGroup);
                            if (availLightOrDdCount > 0 || unassignedShipsExist || committedInBattle) {
                                continue;
                            }
                        }
                    }
                    float s = scoreDivisionForObjectiveCapture(d, obj, d.targetObjective, true, objType);
                    if (s > bestScore) {
                        bestScore = s;
                        bestDiv = d;
                        bestObjIdx = oIdx;
                        bestDivIdx = dIdx;
                    }
                }
            }

            if (bestDiv == null || bestObjIdx < 0) break;
            BattleObjectiveAPI bestObj = pooledObjs.remove(bestObjIdx);
            CombatAssignmentType bestType = pooledTypes.remove(bestObjIdx);
            pooledThreatTsfc.remove(bestObjIdx);
            availDivs.remove(bestDivIdx);
            result.put(bestDiv, bestObj);
            if (orderTypesOut != null) {
                orderTypesOut.put(bestDiv, bestType);
            }
            claimedObjectives.add(bestObj);
        }

        return result;
    }

    /**
     * Synchronizes {@code underDirectWaypointOrder} and {@code activeWaypoint} across all player divisions in
     * {@code myGroup} for Warroom spatial waypoint orders ({@code RALLY_TASK_FORCE}, {@code RECON},
     * {@code RALLY_CIVILIAN}, {@code RALLY_STRIKE_FORCE}, {@code RALLY_CARRIER}, {@code DEFEND}).
     */
    public static void syncPlayerWaypointAssignmentsForGroup(CombatEngineAPI engine, BattleGroupState myGroup) {
        if (engine == null || myGroup == null || myGroup.side != 0 || myGroup.divisions.isEmpty()) return;
        java.util.Map<DivisionState, AssignmentTargetAPI> matched = resolvePlayerWaypointAssignmentsForGroup(engine, myGroup);
        for (int i = 0; i < myGroup.divisions.size(); i++) {
            DivisionState d = myGroup.divisions.get(i);
            if (d == null) continue;
            if (!d.isCombatEffective() || d.underDirectObjectiveOrder) {
                if (d.underDirectWaypointOrder) {
                    d.underDirectWaypointOrder = false;
                    d.activeWaypoint = null;
                }
                continue;
            }
            AssignmentTargetAPI wp = matched.get(d);
            if (wp != null && wp.getLocation() != null) {
                d.underDirectWaypointOrder = true;
                d.activeWaypoint = wp;
                if (d.underDirectEnemyOrder) {
                    d.underDirectEnemyOrder = false;
                    d.directEnemyOrderType = null;
                    d.directTargetEnemyShip = null;
                }
                if (d.underDirectEscortOrder) {
                    d.underDirectEscortOrder = false;
                    d.directEscortOrderType = null;
                    d.directEscortTargetShip = null;
                }
                if (d.otcOrder != null) {
                    d.otcOrder.clear();
                    d.appliedOtcOrderVersion = d.otcOrder.version;
                }
            } else if (d.underDirectWaypointOrder) {
                d.underDirectWaypointOrder = false;
                d.activeWaypoint = null;
            }
        }
    }

    static java.util.Map<DivisionState, AssignmentTargetAPI> resolvePlayerWaypointAssignmentsForGroup(
            CombatEngineAPI engine,
            BattleGroupState myGroup) {
        if (engine == null || myGroup == null || myGroup.side != 0 || myGroup.divisions == null || myGroup.divisions.isEmpty()) {
            return java.util.Collections.emptyMap();
        }
        CombatFleetManagerAPI fm = engine.getFleetManager(0);
        CombatTaskManagerAPI tm = (fm != null) ? fm.getTaskManager(false) : null;
        if (tm == null) return java.util.Collections.emptyMap();

        List<DivisionState> availDivs = new java.util.ArrayList<>(myGroup.divisions.size());
        for (int i = 0; i < myGroup.divisions.size(); i++) {
            DivisionState d = myGroup.divisions.get(i);
            if (d == null || !d.isCombatEffective() || d.underDirectObjectiveOrder) continue;
            if (d.side != 0 || (d.flagship != null && d.flagship.isAlly())) continue;
            availDivs.add(d);
        }
        if (availDivs.isEmpty()) return java.util.Collections.emptyMap();

        java.util.Map<DivisionState, AssignmentTargetAPI> result = new java.util.IdentityHashMap<>();
        java.util.Set<AssignmentTargetAPI> claimedWaypoints = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());

        // Pass 1 (Rule B): Direct per-ship waypoint selection (>= 1 member in a division) promotes to the whole division!
        for (int dIdx = availDivs.size() - 1; dIdx >= 0; dIdx--) {
            DivisionState d = availDivs.get(dIdx);
            AssignmentTargetAPI directWp = null;
            for (ShipAPI s : d.getAliveMembers()) {
                AssignmentInfo sInfo = tm.getAssignmentFor(s);
                if (isPlayerSpatialWaypointAssignment(sInfo) && isDirectPlayerShipOrder(s, tm, false)) {
                    directWp = sInfo.getTarget();
                    break;
                }
            }
            if (directWp != null) {
                result.put(d, directWp);
                claimedWaypoints.add(directWp);
                availDivs.remove(dIdx);
            }
        }
        if (availDivs.isEmpty()) return result;

        List<AssignmentInfo> all = tm.getAllAssignments();
        if (all == null || all.isEmpty()) return result;

        List<AssignmentInfo> pooledWaypoints = new java.util.ArrayList<>();
        java.util.Set<AssignmentTargetAPI> seenTargets = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        seenTargets.addAll(claimedWaypoints);
        for (int i = 0; i < all.size(); i++) {
            AssignmentInfo info = all.get(i);
            if (!isPlayerSpatialWaypointAssignment(info)) continue;
            AssignmentTargetAPI wp = info.getTarget();
            if (seenTargets.add(wp)) {
                pooledWaypoints.add(info);
            }
        }
        if (pooledWaypoints.isEmpty()) return result;

        while (!pooledWaypoints.isEmpty() && !availDivs.isEmpty()) {
            DivisionState bestDiv = null;
            int bestWIdx = -1;
            int bestDivIdx = -1;
            float bestScore = -900000f;

            for (int wIdx = 0; wIdx < pooledWaypoints.size(); wIdx++) {
                AssignmentInfo info = pooledWaypoints.get(wIdx);
                AssignmentTargetAPI wp = info.getTarget();
                for (int dIdx = 0; dIdx < availDivs.size(); dIdx++) {
                    DivisionState d = availDivs.get(dIdx);
                    float s = scoreDivisionForWaypointOrder(d, info, wp, d.activeWaypoint, availDivs);
                    if (s > bestScore) {
                        bestScore = s;
                        bestDiv = d;
                        bestWIdx = wIdx;
                        bestDivIdx = dIdx;
                    }
                }
            }
            if (bestDiv == null || bestWIdx < 0) break;
            AssignmentInfo bestInfo = pooledWaypoints.remove(bestWIdx);
            availDivs.remove(bestDivIdx);
            result.put(bestDiv, bestInfo.getTarget());
        }
        return result;
    }

    /**
     * C2-INV-08: Synchronizes player Warroom Enemy orders (`ENGAGE`, `INTERCEPT` ["Eliminate"], `HARASS`,
     * `STRIKE` ["Fighter Strike"], `AVOID`, `IGNORE`) and Friendly Escort/Defend orders (`DEFEND`,
     * `LIGHT_ESCORT`, `MEDIUM_ESCORT`, `HEAVY_ESCORT`) across OTC state and nearby suited divisions.
     */
    public static void syncPlayerEnemyAndEscortAssignmentsForGroup(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup) {
        if (engine == null || myGroup == null || myGroup.side != 0 || myGroup.isAlliedAi) return;
        myGroup.playerIgnoredEnemyShips.clear();
        myGroup.playerAvoidedTargets.clear();
        myGroup.playerPriorityEliminateShip = null;
        myGroup.playerPriorityEnemyDivision = null;

        CombatFleetManagerAPI fm = engine.getFleetManager(0);
        CombatTaskManagerAPI tm = (fm != null) ? fm.getTaskManager(false) : null;

        // Capture previous targets for sticky hysteresis before resetting division transient command state
        int nDivs = myGroup.divisions.size();
        ShipAPI[] prevEnemyTarget = new ShipAPI[nDivs];
        ShipAPI[] prevEscortTarget = new ShipAPI[nDivs];
        for (int i = 0; i < nDivs; i++) {
            DivisionState d = myGroup.divisions.get(i);
            if (d == null) continue;
            prevEnemyTarget[i] = d.underDirectEnemyOrder ? d.directTargetEnemyShip : null;
            prevEscortTarget[i] = d.underDirectEscortOrder ? d.directEscortTargetShip : null;
            d.underDirectEnemyOrder = false;
            d.directEnemyOrderType = null;
            d.directTargetEnemyShip = null;
            d.underDirectStrikeCraftOrder = false;
            d.directStrikeCraftTargetShip = null;
            d.underDirectEscortOrder = false;
            d.directEscortOrderType = null;
            d.directEscortTargetShip = null;
        }
        if (tm == null || nDivs == 0) return;

        // Collect all Warroom assignments (pooled + direct) for AVOID, IGNORE, OTC priority, and Pass-2 routing
        List<AssignmentInfo> all = tm.getAllAssignments();
        List<AssignmentInfo> pooledEnemyOrders = new java.util.ArrayList<>();
        List<ShipAPI> pooledEnemyShips = new java.util.ArrayList<>();
        List<AssignmentInfo> pooledStrikeOrders = new java.util.ArrayList<>();
        List<ShipAPI> pooledStrikeShips = new java.util.ArrayList<>();
        List<AssignmentInfo> pooledEscortOrders = new java.util.ArrayList<>();
        List<ShipAPI> pooledEscortShips = new java.util.ArrayList<>();

        ShipAPI firstEngageShip = null;
        if (all != null) {
            for (int i = 0; i < all.size(); i++) {
                AssignmentInfo info = all.get(i);
                if (info == null || info.getType() == null || info.getTarget() == null) continue;
                CombatAssignmentType t = info.getType();
                AssignmentTargetAPI tgt = info.getTarget();
                if (t == CombatAssignmentType.AVOID) {
                    if (!myGroup.playerAvoidedTargets.contains(tgt)) {
                        myGroup.playerAvoidedTargets.add(tgt);
                    }
                    continue;
                }
                ShipAPI shipTgt = extractTargetShip(tgt);
                if (shipTgt == null || !shipTgt.isAlive() || shipTgt.isHulk() || shipTgt.isFighter()) continue;
                if (t == CombatAssignmentType.IGNORE) {
                    if (shipTgt.getOwner() != 0) {
                        myGroup.playerIgnoredEnemyShips.add(shipTgt);
                    }
                    continue;
                }
                if (shipTgt.getOwner() != 0 && shipTgt.getOwner() != 100) {
                    if (t == CombatAssignmentType.INTERCEPT) {
                        if (myGroup.playerPriorityEliminateShip == null) {
                            myGroup.playerPriorityEliminateShip = shipTgt;
                        }
                        if (!pooledEnemyShips.contains(shipTgt)) {
                            pooledEnemyOrders.add(info);
                            pooledEnemyShips.add(shipTgt);
                        } else {
                            int idx = pooledEnemyShips.indexOf(shipTgt);
                            pooledEnemyOrders.set(idx, info);
                        }
                    } else if (t == CombatAssignmentType.ENGAGE || t == CombatAssignmentType.ASSAULT) {
                        if (firstEngageShip == null) firstEngageShip = shipTgt;
                        if (!pooledEnemyShips.contains(shipTgt)) {
                            pooledEnemyOrders.add(info);
                            pooledEnemyShips.add(shipTgt);
                        }
                    } else if (t == CombatAssignmentType.HARASS) {
                        if (!pooledEnemyShips.contains(shipTgt)) {
                            pooledEnemyOrders.add(info);
                            pooledEnemyShips.add(shipTgt);
                        }
                    } else if (t == CombatAssignmentType.STRIKE) {
                        if (!pooledStrikeShips.contains(shipTgt)) {
                            pooledStrikeOrders.add(info);
                            pooledStrikeShips.add(shipTgt);
                        }
                    }
                } else if (shipTgt.getOwner() == 0) {
                    if (t == CombatAssignmentType.DEFEND || isAutoEscortAssignmentType(t)) {
                        if (!pooledEscortShips.contains(shipTgt)) {
                            pooledEscortOrders.add(info);
                            pooledEscortShips.add(shipTgt);
                        }
                    }
                }
            }
        }

        // Resolve OTC priority enemy division from Eliminate (INTERCEPT) first, else Engage
        ShipAPI otcPrioShip = (myGroup.playerPriorityEliminateShip != null)
                ? myGroup.playerPriorityEliminateShip
                : firstEngageShip;
        if (otcPrioShip != null) {
            myGroup.playerPriorityEnemyDivision = DivisionCommanderAI.resolveEnemyDivisionContainingShip(engine, 0, enemyGroup, otcPrioShip);
        }

        List<DivisionState> availHullDivs = new java.util.ArrayList<>(nDivs);
        List<DivisionState> availStrikeDivs = new java.util.ArrayList<>(nDivs);
        java.util.Map<ShipAPI, Float> assignedTsfcByEnemy = new java.util.IdentityHashMap<>();
        java.util.Set<ShipAPI> claimedEscortShips = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        java.util.Set<ShipAPI> claimedHarassShips = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());

        // Pass 1 (Rule B): Direct per-ship selection (>= 1 member in a division) promotes to the entire division!
        for (int i = 0; i < nDivs; i++) {
            DivisionState d = myGroup.divisions.get(i);
            if (d == null || !d.isCombatEffective()) continue;
            if (d.side != 0 || (d.flagship != null && d.flagship.isAlly())) continue;
            if (d.underDirectObjectiveOrder || d.underDirectWaypointOrder) {
                if (DivisionCommanderAI.hasDivisionStrikeCraftCapability(d)) {
                    availStrikeDivs.add(d);
                }
                continue;
            }

            ShipAPI directEnemy = null;
            CombatAssignmentType directEnemyType = null;
            ShipAPI directEscort = null;
            CombatAssignmentType directEscortType = null;

            for (ShipAPI s : d.getAliveMembers()) {
                AssignmentInfo sInfo = tm.getAssignmentFor(s);
                if (sInfo == null || sInfo.getType() == null || sInfo.getTarget() == null) continue;
                if (!isDirectPlayerShipOrder(s, tm, false)) continue;
                CombatAssignmentType st = sInfo.getType();
                ShipAPI tgtShip = extractTargetShip(sInfo.getTarget());
                if (tgtShip == null || !tgtShip.isAlive() || tgtShip.isHulk() || tgtShip.isFighter()) continue;
                if (tgtShip.getOwner() != 0 && tgtShip.getOwner() != 100) {
                    if (st == CombatAssignmentType.INTERCEPT
                            || st == CombatAssignmentType.ENGAGE
                            || st == CombatAssignmentType.ASSAULT
                            || st == CombatAssignmentType.HARASS
                            || st == CombatAssignmentType.STRIKE) {
                        directEnemy = tgtShip;
                        directEnemyType = (st == CombatAssignmentType.ASSAULT) ? CombatAssignmentType.INTERCEPT : st;
                        break;
                    }
                } else if (tgtShip.getOwner() == 0 && !d.members.contains(tgtShip)) {
                    if (st == CombatAssignmentType.DEFEND || isAutoEscortAssignmentType(st)) {
                        directEscort = tgtShip;
                        directEscortType = st;
                    }
                }
            }

            if (directEnemy != null) {
                if (directEnemyType == CombatAssignmentType.STRIKE && DivisionCommanderAI.hasDivisionStrikeCraftCapability(d)) {
                    d.underDirectStrikeCraftOrder = true;
                    d.directStrikeCraftTargetShip = directEnemy;
                    if (d.archetype != null && d.archetype.isCarrierArchetype()) {
                        d.underDirectEnemyOrder = true;
                        d.directEnemyOrderType = CombatAssignmentType.STRIKE;
                        d.directTargetEnemyShip = directEnemy;
                    } else {
                        availHullDivs.add(d);
                    }
                } else {
                    d.underDirectEnemyOrder = true;
                    d.directEnemyOrderType = directEnemyType;
                    d.directTargetEnemyShip = directEnemy;
                    if (DivisionCommanderAI.hasDivisionStrikeCraftCapability(d)) {
                        d.underDirectStrikeCraftOrder = true;
                        d.directStrikeCraftTargetShip = directEnemy;
                    }
                    assignedTsfcByEnemy.put(directEnemy,
                            assignedTsfcByEnemy.getOrDefault(directEnemy, 0f) + getEffectiveDivisionTsfc(d));
                    if (directEnemyType == CombatAssignmentType.HARASS) {
                        claimedHarassShips.add(directEnemy);
                    }
                    if (directEnemyType == CombatAssignmentType.INTERCEPT && myGroup.playerPriorityEliminateShip == null) {
                        myGroup.playerPriorityEliminateShip = directEnemy;
                        myGroup.playerPriorityEnemyDivision = DivisionCommanderAI.resolveEnemyDivisionContainingShip(engine, 0, enemyGroup, directEnemy);
                    }
                }
            } else if (directEscort != null) {
                d.underDirectEscortOrder = true;
                d.directEscortOrderType = directEscortType;
                d.directEscortTargetShip = directEscort;
                claimedEscortShips.add(directEscort);
            } else {
                availHullDivs.add(d);
                if (DivisionCommanderAI.hasDivisionStrikeCraftCapability(d)) {
                    availStrikeDivs.add(d);
                }
            }
        }

        // Pass 2A: Route pooled STRIKE ("Fighter Strike") orders to available Carrier / Battlecarrier strike-craft channels
        // first (keeping carrier hulls at safe standoff!). Fallback to a surface torpedo/strike division only if no bays exist.
        for (int sIdx = 0; sIdx < pooledStrikeShips.size(); sIdx++) {
            ShipAPI strikeShip = pooledStrikeShips.get(sIdx);
            boolean anyAssigned = false;
            for (int dIdx = availStrikeDivs.size() - 1; dIdx >= 0; dIdx--) {
                DivisionState d = availStrikeDivs.get(dIdx);
                d.underDirectStrikeCraftOrder = true;
                d.directStrikeCraftTargetShip = strikeShip;
                if (d.archetype != null && d.archetype.isCarrierArchetype() && availHullDivs.remove(d)) {
                    d.underDirectEnemyOrder = true;
                    d.directEnemyOrderType = CombatAssignmentType.STRIKE;
                    d.directTargetEnemyShip = strikeShip;
                }
                availStrikeDivs.remove(dIdx);
                anyAssigned = true;
            }
            if (!anyAssigned && !availHullDivs.isEmpty()) {
                int bestIdx = -1;
                float bestScore = -900000f;
                for (int dIdx = 0; dIdx < availHullDivs.size(); dIdx++) {
                    DivisionState d = availHullDivs.get(dIdx);
                    if (d.archetype == DivisionArchetype.SERVICE_GROUP) continue;
                    float dist = (d.centroid != null && strikeShip.getLocation() != null)
                            ? DivisionCommanderAI.distance(d.centroid, strikeShip.getLocation())
                            : 4000f;
                    float roleBonus = (d.archetype != null && (d.archetype.isPhaseArchetype() || d.archetype.isFrigateArchetype()))
                            ? 950f : 300f;
                    float score = roleBonus - dist * 0.65f;
                    if (score > bestScore) {
                        bestScore = score;
                        bestIdx = dIdx;
                    }
                }
                if (bestIdx >= 0) {
                    DivisionState d = availHullDivs.remove(bestIdx);
                    d.underDirectEnemyOrder = true;
                    d.directEnemyOrderType = CombatAssignmentType.ENGAGE;
                    d.directTargetEnemyShip = strikeShip;
                }
            }
        }

        // Also direct available strike-craft wings onto playerPriorityEliminateShip if no explicit STRIKE order used them
        if (myGroup.playerPriorityEliminateShip != null && !availStrikeDivs.isEmpty()) {
            for (int dIdx = availStrikeDivs.size() - 1; dIdx >= 0; dIdx--) {
                DivisionState d = availStrikeDivs.get(dIdx);
                if (!d.underDirectStrikeCraftOrder) {
                    d.underDirectStrikeCraftOrder = true;
                    d.directStrikeCraftTargetShip = myGroup.playerPriorityEliminateShip;
                }
            }
        }

        // Pass 2B: Route pooled Friendly Escort / Defend orders (1 suited escort division per guarded ship)
        for (int eIdx = 0; eIdx < pooledEscortShips.size() && !availHullDivs.isEmpty(); eIdx++) {
            ShipAPI guarded = pooledEscortShips.get(eIdx);
            if (claimedEscortShips.contains(guarded)) continue;
            CombatAssignmentType escType = pooledEscortOrders.get(eIdx).getType();
            int bestIdx = -1;
            float bestScore = -900000f;
            for (int dIdx = 0; dIdx < availHullDivs.size(); dIdx++) {
                DivisionState d = availHullDivs.get(dIdx);
                if (d.members.contains(guarded)) continue;
                if (d.archetype == DivisionArchetype.SERVICE_GROUP) continue;
                if (d.archetype != null && d.archetype.isCarrierArchetype()) continue;
                float dist = (d.centroid != null && guarded.getLocation() != null)
                        ? DivisionCommanderAI.distance(d.centroid, guarded.getLocation())
                        : 3500f;
                DivisionArchetype arch = d.archetype;
                boolean isLight = arch != null && (arch.isFrigateArchetype() || arch.isDestroyerArchetype());
                boolean isMed = arch != null && (arch.isDestroyerArchetype() || arch.isCruiserArchetype());
                boolean isHeavy = arch != null && (arch.isCruiserArchetype() || arch.isBattleshipArchetype());
                float roleBonus = 300f;
                if (escType == CombatAssignmentType.LIGHT_ESCORT) {
                    roleBonus = isLight ? 1850f : (arch != null && arch.isBattleshipArchetype() ? -1400f : 450f);
                } else if (escType == CombatAssignmentType.MEDIUM_ESCORT) {
                    roleBonus = isMed ? 1850f : 650f;
                } else {
                    roleBonus = isHeavy ? 1750f : (isMed ? 1350f : 600f);
                }
                int origIdx = myGroup.divisions.indexOf(d);
                float sticky = (origIdx >= 0 && origIdx < nDivs && prevEscortTarget[origIdx] == guarded) ? 2200f : 0f;
                float score = roleBonus + sticky - dist * 0.75f - d.avgFluxLevel * 450f;
                if (score > bestScore) {
                    bestScore = score;
                    bestIdx = dIdx;
                }
            }
            if (bestIdx >= 0) {
                DivisionState d = availHullDivs.remove(bestIdx);
                d.underDirectEscortOrder = true;
                d.directEscortOrderType = escType;
                d.directEscortTargetShip = guarded;
                claimedEscortShips.add(guarded);
            }
        }

        // Pass 2C: Route pooled Enemy orders (INTERCEPT ["Eliminate"], ENGAGE, HARASS) to nearby combat divisions:
        //  - Sub-pass 1: Assign 1 primary suited division to each distinct enemy order (HARASS -> nimble Frigate/Destroyer
        //    first so heavy Eliminate orders don't starve flank harassment; INTERCEPT/ENGAGE -> nearest combat division).
        //  - Sub-pass 2: Scale additional divisions onto INTERCEPT / ENGAGE targets using real physical TSFC (never DP!)
        //    until combined division TSFC matches target/cluster TSFC, without pulling the whole fleet onto a lone frigate!
        float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        // Sub-pass 1: 1 primary division per distinct enemy order (HARASS first so nimble divisions claim scout harassment,
        // then INTERCEPT, then ENGAGE)
        int[] primaryOrderSeq = {2, 0, 1};
        for (int sStep = 0; sStep < primaryOrderSeq.length && !availHullDivs.isEmpty(); sStep++) {
            int targetPass = primaryOrderSeq[sStep];
            for (int oIdx = 0; oIdx < pooledEnemyOrders.size() && !availHullDivs.isEmpty(); oIdx++) {
                AssignmentInfo info = pooledEnemyOrders.get(oIdx);
                CombatAssignmentType rawType = info.getType();
                CombatAssignmentType eType = (rawType == CombatAssignmentType.ASSAULT)
                        ? CombatAssignmentType.INTERCEPT
                        : rawType;
                int typePass = (eType == CombatAssignmentType.INTERCEPT) ? 0
                        : (eType == CombatAssignmentType.HARASS ? 2 : 1);
                if (typePass != targetPass) continue;

                ShipAPI enemyShip = pooledEnemyShips.get(oIdx);
                if (eType == CombatAssignmentType.HARASS) {
                    if (claimedHarassShips.contains(enemyShip)) continue;
                } else if (assignedTsfcByEnemy.getOrDefault(enemyShip, 0f) > 0.1f) {
                    continue;
                }

                float shipTsfc = Math.max(4f, BattlefieldFirepowerEvaluator.computeEffectiveShipCombatPower(enemyShip));
                int bestIdx = -1;
                float bestScore = -900000f;
                for (int dIdx = 0; dIdx < availHullDivs.size(); dIdx++) {
                    DivisionState d = availHullDivs.get(dIdx);
                    if (d.archetype == DivisionArchetype.SERVICE_GROUP) continue;
                    if (d.archetype != null && d.archetype.isCarrierArchetype()) continue;
                    DivisionArchetype arch = d.archetype;
                    float dist = (d.centroid != null && enemyShip.getLocation() != null)
                            ? DivisionCommanderAI.distance(d.centroid, enemyShip.getLocation())
                            : 4000f;
                    float roleBonus;
                    if (eType == CombatAssignmentType.HARASS) {
                        boolean nimble = arch != null
                                && (arch.isFrigateArchetype() || arch.isPhaseArchetype() || arch.isDestroyerArchetype());
                        roleBonus = nimble ? 2100f : (arch != null && arch.isBattleshipArchetype() ? -1500f : 550f);
                    } else {
                        float divTsfc = getEffectiveDivisionTsfc(d);
                        roleBonus = 800f + Math.min(850f, divTsfc * 3.2f);
                        if (shipTsfc < 22f && arch != null && arch.isBattleshipArchetype() && availHullDivs.size() > 1) {
                            roleBonus -= 1100f;
                        }
                    }
                    int origIdx = myGroup.divisions.indexOf(d);
                    float sticky = (origIdx >= 0 && origIdx < nDivs && prevEnemyTarget[origIdx] == enemyShip) ? 2300f : 0f;
                    float score = roleBonus + sticky - dist * 0.72f - d.avgFluxLevel * 500f;
                    if (score > bestScore) {
                        bestScore = score;
                        bestIdx = dIdx;
                    }
                }
                if (bestIdx >= 0) {
                    DivisionState d = availHullDivs.remove(bestIdx);
                    d.underDirectEnemyOrder = true;
                    d.directEnemyOrderType = eType;
                    d.directTargetEnemyShip = enemyShip;
                    if (eType == CombatAssignmentType.HARASS) {
                        claimedHarassShips.add(enemyShip);
                    } else {
                        assignedTsfcByEnemy.put(enemyShip,
                                assignedTsfcByEnemy.getOrDefault(enemyShip, 0f) + getEffectiveDivisionTsfc(d));
                    }
                }
            }
        }

        // Sub-pass 2: TSFC reinforcement for INTERCEPT ("Eliminate") first, then ENGAGE
        for (int pass = 0; pass < 2 && !availHullDivs.isEmpty(); pass++) {
            for (int oIdx = 0; oIdx < pooledEnemyOrders.size() && !availHullDivs.isEmpty(); oIdx++) {
                AssignmentInfo info = pooledEnemyOrders.get(oIdx);
                CombatAssignmentType rawType = info.getType();
                CombatAssignmentType eType = (rawType == CombatAssignmentType.ASSAULT)
                        ? CombatAssignmentType.INTERCEPT
                        : rawType;
                if (eType == CombatAssignmentType.HARASS) continue;
                int typePass = (eType == CombatAssignmentType.INTERCEPT) ? 0 : 1;
                if (typePass != pass) continue;

                ShipAPI enemyShip = pooledEnemyShips.get(oIdx);
                float shipTsfc = Math.max(4f, BattlefieldFirepowerEvaluator.computeEffectiveShipCombatPower(enemyShip));
                float localClusterTsfc = (enemyShip.getLocation() != null)
                        ? computeHostileTsfcNearPoint(engine, 0, enemyShip.getLocation(), 1450f * rScale)
                        : shipTsfc;
                float effectiveEnemyTsfc = Math.max(shipTsfc, Math.min(shipTsfc * 2.6f, localClusterTsfc));
                float requiredTsfc = effectiveEnemyTsfc * (eType == CombatAssignmentType.INTERCEPT ? 1.25f : 1.0f);

                while (!availHullDivs.isEmpty()
                        && assignedTsfcByEnemy.getOrDefault(enemyShip, 0f) < requiredTsfc) {
                    int bestIdx = -1;
                    float bestScore = -900000f;
                    for (int dIdx = 0; dIdx < availHullDivs.size(); dIdx++) {
                        DivisionState d = availHullDivs.get(dIdx);
                        if (d.archetype == DivisionArchetype.SERVICE_GROUP) continue;
                        if (d.archetype != null && d.archetype.isCarrierArchetype()) continue;
                        float dist = (d.centroid != null && enemyShip.getLocation() != null)
                                ? DivisionCommanderAI.distance(d.centroid, enemyShip.getLocation())
                                : 4000f;
                        float divTsfc = getEffectiveDivisionTsfc(d);
                        float roleBonus = 800f + Math.min(850f, divTsfc * 3.2f);
                        if (effectiveEnemyTsfc < 22f && d.archetype != null && d.archetype.isBattleshipArchetype()
                                && availHullDivs.size() > 1) {
                            roleBonus -= 1100f;
                        }
                        int origIdx = myGroup.divisions.indexOf(d);
                        float sticky = (origIdx >= 0 && origIdx < nDivs && prevEnemyTarget[origIdx] == enemyShip) ? 2400f : 0f;
                        float score = roleBonus + sticky - dist * 0.72f - d.avgFluxLevel * 500f;
                        if (score > bestScore) {
                            bestScore = score;
                            bestIdx = dIdx;
                        }
                    }
                    if (bestIdx < 0) break;
                    DivisionState d = availHullDivs.remove(bestIdx);
                    d.underDirectEnemyOrder = true;
                    d.directEnemyOrderType = eType;
                    d.directTargetEnemyShip = enemyShip;
                    assignedTsfcByEnemy.put(enemyShip,
                            assignedTsfcByEnemy.getOrDefault(enemyShip, 0f) + getEffectiveDivisionTsfc(d));
                }
            }
        }
    }

    static AssignmentTargetAPI findTaskManagerWaypointForDivision(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            AssignmentTargetAPI previousWaypoint) {
        if (engine == null || div == null) return null;
        boolean divIsAlly = (div.flagship != null && div.flagship.isAlly());
        if (div.side != 0 || divIsAlly) return null;
        if (myGroup != null && myGroup.divisions != null && !myGroup.divisions.isEmpty()) {
            java.util.Map<DivisionState, AssignmentTargetAPI> matched = resolvePlayerWaypointAssignmentsForGroup(engine, myGroup);
            return matched.get(div);
        }
        CombatFleetManagerAPI fm = engine.getFleetManager(div.side);
        CombatTaskManagerAPI tm = (fm != null) ? fm.getTaskManager(false) : null;
        if (tm == null) return null;
        List<AssignmentInfo> all = tm.getAllAssignments();
        if (all != null) {
            for (AssignmentInfo info : all) {
                if (isPlayerSpatialWaypointAssignment(info)) {
                    return info.getTarget();
                }
            }
        }
        return null;
    }

    private static float scoreDivisionForWaypointOrder(
            DivisionState d,
            AssignmentInfo info,
            AssignmentTargetAPI wp,
            AssignmentTargetAPI prevWp,
            List<DivisionState> availDivs) {
        if (d == null || wp == null || wp.getLocation() == null) return -1000000f;
        CombatAssignmentType t = info.getType();
        DivisionArchetype arch = d.archetype;
        boolean isCarrier = arch != null && arch.isCarrierArchetype();
        boolean isService = arch == DivisionArchetype.SERVICE_GROUP;
        boolean isLight = arch != null && (arch.isFrigateArchetype() || arch.isDestroyerArchetype() || arch.isPhaseArchetype());
        boolean isBattleship = arch != null && arch.isBattleshipArchetype();
        float roleBonus = 800f;
        if (t == CombatAssignmentType.RALLY_CARRIER) {
            boolean anyCarrierAvail = false;
            for (int i = 0; i < availDivs.size(); i++) {
                DivisionState o = availDivs.get(i);
                if (o.archetype != null && o.archetype.isCarrierArchetype()) {
                    anyCarrierAvail = true;
                    break;
                }
            }
            if (!isCarrier && anyCarrierAvail) return -1000000f;
            roleBonus = isCarrier ? 3600f : -1200f;
        } else if (t == CombatAssignmentType.RALLY_CIVILIAN) {
            boolean anyServiceAvail = false;
            for (int i = 0; i < availDivs.size(); i++) {
                if (availDivs.get(i).archetype == DivisionArchetype.SERVICE_GROUP) {
                    anyServiceAvail = true;
                    break;
                }
            }
            if (!isService && anyServiceAvail) return -1000000f;
            roleBonus = isService ? 3600f : 200f;
        } else if (t == CombatAssignmentType.RECON) {
            roleBonus = isLight ? 2600f : (isBattleship || isCarrier ? -1600f : 900f);
        } else if (t == CombatAssignmentType.RALLY_STRIKE_FORCE || t == CombatAssignmentType.ASSAULT || t == CombatAssignmentType.STRIKE) {
            roleBonus = isCarrier || isService ? -1400f : (isBattleship ? 1600f : 1900f);
        } else {
            roleBonus = isService ? -600f : (isCarrier ? -400f : 1400f);
        }
        float dist = (d.centroid != null) ? DivisionCommanderAI.distance(d.centroid, wp.getLocation()) : 3000f;
        boolean stickyMatch = (d.underDirectWaypointOrder && (d.activeWaypoint == wp || prevWp == wp))
                || prevWp == wp;
        float sticky = stickyMatch ? 3500f : 0f;
        return roleBonus + sticky - dist - (d.avgFluxLevel * 500f);
    }

    /**
     * Checks if any ship in this division has been directly assigned to an objective in CombatTaskManager,
     * or if this division is matched to an active player/task-manager objective assignment in tm.getAllAssignments().
     */
    static BattleObjectiveAPI findTaskManagerObjectiveForDivision(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            BattleObjectiveAPI previousObjective) {
        if (engine == null || div == null) return null;
        boolean divIsAlly = (div.flagship != null && div.flagship.isAlly());
        if (div.side != 0 || divIsAlly) return null;
        if (myGroup != null && myGroup.divisions != null && !myGroup.divisions.isEmpty()) {
            java.util.Map<DivisionState, BattleObjectiveAPI> matched = resolvePlayerObjectiveAssignmentsForGroup(engine, myGroup);
            return matched.get(div);
        }
        if (div.archetype != null && div.archetype.isCarrierArchetype()) {
            return null;
        }
        CombatFleetManagerAPI fm = engine.getFleetManager(div.side);
        CombatTaskManagerAPI tm = (fm != null) ? fm.getTaskManager(false) : null;
        if (tm == null) return null;
        List<AssignmentInfo> all = tm.getAllAssignments();
        if (all != null) {
            for (AssignmentInfo info : all) {
                if (info != null && info.getTarget() instanceof BattleObjectiveAPI) {
                    return (BattleObjectiveAPI) info.getTarget();
                }
            }
        }
        return null;
    }

    static CombatAssignmentType findTaskManagerObjectiveTypeForDivision(
            CombatEngineAPI engine,
            DivisionState div,
            BattleObjectiveAPI targetObj) {
        if (engine == null || div == null || targetObj == null) return null;
        if (div.side != 0 || (div.flagship != null && div.flagship.isAlly())) return null;
        CombatFleetManagerAPI fm = engine.getFleetManager(div.side);
        CombatTaskManagerAPI tm = (fm != null) ? fm.getTaskManager(false) : null;
        if (tm == null) {
            return (div.directObjectiveOrderType != null) ? div.directObjectiveOrderType : CombatAssignmentType.CAPTURE;
        }
        CombatAssignmentType bestType = null;
        for (ShipAPI s : div.getAliveMembers()) {
            AssignmentInfo info = tm.getAssignmentFor(s);
            if (info != null && info.getTarget() == targetObj && isDirectPlayerShipOrder(s, tm, false)) {
                if (info.getType() == CombatAssignmentType.ASSAULT) return CombatAssignmentType.ASSAULT;
                if (bestType == null && info.getType() != null) bestType = info.getType();
            }
        }
        if (bestType != null) return bestType;
        List<AssignmentInfo> all = tm.getAllAssignments();
        if (all != null) {
            for (int i = 0; i < all.size(); i++) {
                AssignmentInfo info = all.get(i);
                if (info != null && info.getTarget() == targetObj && info.getType() != null) {
                    CombatAssignmentType t = info.getType();
                    if (t == CombatAssignmentType.ASSAULT) return CombatAssignmentType.ASSAULT;
                    if (bestType == null
                            && (t == CombatAssignmentType.CAPTURE
                            || t == CombatAssignmentType.CONTROL
                            || t == CombatAssignmentType.DEFEND
                            || t == CombatAssignmentType.RECON)) {
                        bestType = t;
                    }
                }
            }
        }
        if (bestType != null) return bestType;
        return (div.directObjectiveOrderType != null) ? div.directObjectiveOrderType : CombatAssignmentType.CAPTURE;
    }

    static boolean isLightOrDestroyerContestDivision(DivisionState d) {
        if (d == null || d.archetype == null) return false;
        return d.archetype.isFrigateArchetype()
                || d.archetype.isPhaseArchetype()
                || d.archetype.isDestroyerArchetype();
    }

    private static boolean isHeavyBattlelineDivision(DivisionState d) {
        if (d == null || isLightOrDestroyerContestDivision(d)) return false;
        if (d.isDurableLineAnvil()) return true;
        if (d.archetype == null) return false;
        return d.archetype.isBattleshipArchetype()
                || d.archetype.isBattlecarrierArchetype()
                || d.archetype == DivisionArchetype.CRUISER_DIVISION
                || d.archetype.isFastStrikeArchetype();
    }

    private static boolean isDivisionCommittedInActiveCombat(DivisionState d, BattleGroupState myGroup) {
        if (d == null) return false;
        if (myGroup != null && d == myGroup.mainEffortDivision) return true;
        if (d.isCoveringFriend) return true;
        if (d.otcOrder != null && d.otcOrder.type == OtcOrderType.REINFORCE) return true;
        if (d.inRangeFirepowerScore > 4f || d.incomingInRangeFirepower > 12f) return true;
        if (d.effectiveEngagementLevel >= 0.14f) return true;
        return d.localEnemyStrength >= Math.max(14f, d.getLiveTsfPower() * 0.18f) && d.targetEnemyDivision != null;
    }

    static boolean isEnemyInsideObjectiveCaptureRing(
            CombatEngineAPI engine,
            int friendlySide,
            BattleObjectiveAPI obj,
            float ringRadius) {
        if (engine == null || obj == null || obj.getLocation() == null || engine.getShips() == null) return false;
        Vector2f objLoc = obj.getLocation();
        float rSq = ringRadius * ringRadius;
        List<ShipAPI> ships = engine.getShips();
        for (int i = 0, n = ships.size(); i < n; i++) {
            ShipAPI s = ships.get(i);
            if (s == null || !s.isAlive() || s.isHulk() || s.isFighter() || s.isShuttlePod()) continue;
            if (s.getOwner() == friendlySide || s.getOwner() == 100) continue;
            Vector2f loc = s.getLocation();
            if (loc == null) continue;
            float dx = loc.x - objLoc.x;
            float dy = loc.y - objLoc.y;
            if (dx * dx + dy * dy <= rSq) {
                return true;
            }
        }
        return false;
    }

    static Vector2f computeObjectiveCapperGoalPoint(
            CombatEngineAPI engine,
            DivisionState div,
            BattleObjectiveAPI obj,
            BattleGroupState myGroup) {
        Vector2f objLoc = obj.getLocation();
        if (div == null || objLoc == null || div.isAssaultObjectiveOrder()) {
            return objLoc;
        }
        boolean isContestOrder = div.directObjectiveOrderType == CombatAssignmentType.CONTROL
                || div.directObjectiveOrderType == CombatAssignmentType.DEFEND
                || obj.getOwner() == div.side;
        if (isContestOrder && div.targetEnemyDivision != null && div.targetEnemyDivision.isCombatEffective()) {
            // Rim-touch contest point: stay inside Starsector's 700 su capture circle (~430u from center) on the
            // friendly side opposite the enemy cappers, freezing/flipping the capture bar without sitting at (0,0)!
            Vector2f ePos = OtcAI.getVisibleCentroidForSide(engine, div.side, div.targetEnemyDivision);
            if (ePos != null) {
                float dx = objLoc.x - ePos.x;
                float dy = objLoc.y - ePos.y;
                float len = (float) Math.sqrt(dx * dx + dy * dy);
                if (len < 1f) {
                    Vector2f ref = (myGroup != null) ? myGroup.fleetCentroid : div.centroid;
                    dx = (ref != null ? ref.x : 0f) - objLoc.x;
                    dy = (ref != null ? ref.y : (div.side == 0 ? -1000f : 1000f)) - objLoc.y;
                    len = Math.max(1f, (float) Math.sqrt(dx * dx + dy * dy));
                }
                return new Vector2f(objLoc.x + (dx / len) * 430f, objLoc.y + (dy / len) * 430f);
            }
        }
        return objLoc;
    }

    public static boolean isDesignatedObjectiveCapper(
            CombatEngineAPI engine,
            DivisionState div,
            ShipAPI ship) {
        if (div == null || ship == null || !ship.isAlive() || ship.isHulk() || ship.isFighter()) return false;
        if (div.targetObjective == null) return false;
        if ("".equals(div.designatedCapperShipId)) {
            // Explicitly suppressed (e.g. non-ASSAULT stand-off or owned objective with no enemy inside the 780u ring)
            return false;
        }
        if (div.targetObjective.getOwner() == div.side
                && (div.designatedCapperShipId == null || !isEnemyInsideObjectiveCaptureRing(
                        engine, div.side, div.targetObjective, 780f * CombatPhysicsProfile.getWeaponRangeScale(engine)))) {
            return false;
        }
        ShipAPI capper = updateDesignatedObjectiveCapper(engine, div, div.targetObjective);
        return capper == ship;
    }

    static ShipAPI updateDesignatedObjectiveCapper(
            CombatEngineAPI engine,
            DivisionState div,
            BattleObjectiveAPI obj) {
        if (div == null || obj == null || obj.getLocation() == null) {
            if (div != null) div.designatedCapperShipId = null;
            return null;
        }
        List<ShipAPI> alive = div.getAliveMembers();
        if (alive == null || alive.isEmpty()) {
            div.designatedCapperShipId = null;
            return null;
        }
        Vector2f objLoc = obj.getLocation();
        ShipAPI best = null;
        float bestScore = -1000000f;
        String currentId = div.designatedCapperShipId;
        for (int i = 0; i < alive.size(); i++) {
            ShipAPI s = alive.get(i);
            if (s == null || !s.isAlive() || s.isHulk() || s.isFighter()) continue;
            if (engine != null && OtcAI.isPlayerManuallyPiloting(engine, s)) continue;
            if (div.directOrderShipIds != null && div.directOrderShipIds.contains(s.getId())) continue;
            if (s.getFluxTracker() != null && s.getFluxTracker().isOverloadedOrVenting()) continue;
            if (s.getFluxLevel() >= 0.82f) continue;

            float dist = DivisionCommanderAI.distance(s.getLocation(), objLoc);
            float score = -dist - s.getFluxLevel() * 420f + s.getHullLevel() * 180f;
            if (s.getNumFighterBays() > 0 && !s.isFrigate() && !s.isDestroyer()) {
                score -= 2200f;
            }
            if (s.isFrigate() || s.isDestroyer()) {
                score += 180f;
            }
            if (s == div.flagship) {
                score += 140f;
            }
            if (currentId != null && currentId.equals(s.getId())) {
                score += 220f;
            }
            if (score > bestScore) {
                bestScore = score;
                best = s;
            }
        }
        div.designatedCapperShipId = (best != null) ? best.getId() : null;
        return best;
    }

    static boolean isObjectiveHeldBySuperiorEnemy(
            CombatEngineAPI engine,
            DivisionState div,
            BattleObjectiveAPI obj,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup) {
        if (engine == null || div == null || obj == null || obj.getLocation() == null) return false;
        Vector2f objLoc = obj.getLocation();
        float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        float enemyHoldRadius = Math.max(950f, 950f * rScale);
        float friendlySupportRadius = Math.max(1650f, 1650f * rScale);

        float enemyPadStrength = 0f;
        boolean heavyEnemyOnPad = false;
        com.fs.starfarer.api.combat.FogOfWarAPI fog = engine.getFogOfWar(div.side);
        List<ShipAPI> ships = engine.getShips();
        if (ships != null && !ships.isEmpty()) {
            for (int i = 0; i < ships.size(); i++) {
                ShipAPI s = ships.get(i);
                if (s == null || !s.isAlive() || s.isHulk() || s.isFighter() || s.isShuttlePod() || s.isStationModule()) {
                    continue;
                }
                if (s.getOwner() == div.side || s.getOwner() == 100) continue;
                if (fog != null && !fog.isVisible(s)) continue;
                if (DivisionCommanderAI.distance(s.getLocation(), objLoc) <= enemyHoldRadius) {
                    float padPower = BattlefieldFirepowerEvaluator.computeEffectiveShipCombatPower(s);
                    enemyPadStrength += Math.max(2f, padPower);
                    if (s.isCruiser() || s.isCapital() || s.isStation()) {
                        heavyEnemyOnPad = true;
                    }
                }
            }
        } else if (enemyGroup != null) {
            for (DivisionState eDiv : OtcAI.getEffectiveEnemyDivisions(engine, enemyGroup)) {
                if (eDiv == null || !eDiv.isCombatEffective()) continue;
                if (!OtcAI.isDivisionVisibleToSide(engine, div.side, eDiv)) continue;
                Vector2f ePos = OtcAI.getVisibleCentroidForSide(engine, div.side, eDiv);
                if (ePos != null && DivisionCommanderAI.distance(ePos, objLoc) <= enemyHoldRadius) {
                    enemyPadStrength = Math.max(enemyPadStrength, eDiv.getLiveTsfPower());
                    if (eDiv.archetype != null
                            && (eDiv.archetype == DivisionArchetype.CRUISER_DIVISION
                            || eDiv.archetype.isBattleshipArchetype())) {
                        heavyEnemyOnPad = true;
                    }
                }
            }
        }
        if (enemyPadStrength < 6f) {
            return false;
        }

        float friendlySupportStrength = Math.max(2f, div.getLiveTsfPower());
        if (myGroup != null && myGroup.divisions != null) {
            for (int i = 0; i < myGroup.divisions.size(); i++) {
                DivisionState ally = myGroup.divisions.get(i);
                if (ally == null || ally == div || !ally.isCombatEffective()) continue;
                if (ally.currentIntent != null && ally.currentIntent.isWithdrawalOrBreakout()) continue;
                if (ally.centroid != null && DivisionCommanderAI.distance(ally.centroid, objLoc) <= friendlySupportRadius) {
                    friendlySupportStrength += ally.getLiveTsfPower();
                }
            }
        }

        float padRatio = friendlySupportStrength / Math.max(1f, enemyPadStrength);
        if (padRatio < 0.78f) {
            return true;
        }
        // Light frigate/phase divisions ordered to CAPTURE an objective guarded by enemy cruisers/capitals without friendly
        // heavy support should stand off rather than diving inside `< 700 su` cruiser kill-zones at near-parity FP!
        boolean lightCapDiv = div.archetype != null
                && (div.archetype.isFrigateArchetype() || div.archetype.isPhaseArchetype());
        if (lightCapDiv && heavyEnemyOnPad && friendlySupportStrength <= div.getLiveTsfPower() * 1.15f && padRatio < 1.15f) {
            return true;
        }
        if (padRatio < 1.05f
                && div.centroid != null
                && DivisionCommanderAI.distance(div.centroid, objLoc) <= 1450f * rScale
                && div.localEnemyStrength >= 12f
                && div.localForceRatio < 0.68f) {
            return true;
        }
        return false;
    }

    static void computeActiveObjectiveFormationStation(
            CombatEngineAPI engine,
            DivisionState div,
            BattleObjectiveAPI obj,
            BattleGroupState myGroup,
            DivisionState padEnemy,
            Vector2f out) {
        if (obj == null || obj.getLocation() == null) return;
        Vector2f objLoc = obj.getLocation();
        float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        float distToObj = (div.centroid != null) ? DivisionCommanderAI.distance(div.centroid, objLoc) : 0f;
        boolean isContestMode = !div.isAssaultObjectiveOrder()
                && (div.directObjectiveOrderType == CombatAssignmentType.CONTROL
                || div.directObjectiveOrderType == CombatAssignmentType.DEFEND
                || obj.getOwner() == div.side);
        if (div.isAssaultObjectiveOrder() || isContestMode || distToObj <= 1250f * rScale) {
            div.targetEnemyDivision = padEnemy;
        } else {
            div.targetEnemyDivision = null;
        }

        // Contest positioning against an enemy division on/around a CONTROL / DEFEND / owned objective:
        // NEVER park the division dead-center on `objLoc`! Fight `padEnemy` in open space at combat weapon standoff
        // on the friendly side of the engagement (while at most 1 rim-touch ship freezes the 700 su ring if needed).
        if (isContestMode && padEnemy != null && padEnemy.isCombatEffective()) {
            Vector2f ePos = OtcAI.getVisibleCentroidForSide(engine, div.side, padEnemy);
            if (ePos != null) {
                float rawStandoff = div.standoffRange > 100f ? div.standoffRange * 0.90f : div.avgEngageRange * 0.85f;
                float combatStandoff = Math.max(680f * rScale, Math.min(1280f * rScale, rawStandoff));
                Vector2f friendlyRef = (div.centroid != null && DivisionCommanderAI.distance(div.centroid, ePos) > 150f)
                        ? div.centroid
                        : ((myGroup != null && myGroup.fleetCentroid != null) ? myGroup.fleetCentroid : objLoc);
                float ax = friendlyRef.x - ePos.x;
                float ay = friendlyRef.y - ePos.y;
                float aLen = (float) Math.sqrt(ax * ax + ay * ay);
                if (aLen < 1f) {
                    ax = 0f;
                    ay = (div.side == 0) ? -1f : 1f;
                    aLen = 1f;
                }
                float sx = ePos.x + (ax / aLen) * combatStandoff;
                float sy = ePos.y + (ay / aLen) * combatStandoff;
                // Keep the division formation off dead-center `objLoc` (>= 420u clear of the buoy center)
                float odx = sx - objLoc.x;
                float ody = sy - objLoc.y;
                float oLen = (float) Math.sqrt(odx * odx + ody * ody);
                float minClear = 420f * rScale;
                if (oLen < minClear) {
                    if (oLen < 1f) {
                        odx = ax / aLen;
                        ody = ay / aLen;
                        oLen = 1f;
                    }
                    sx = objLoc.x + (odx / oLen) * minClear;
                    sy = objLoc.y + (ody / oLen) * minClear;
                }
                out.set(sx, sy);
                return;
            }
        }

        // Uncontested 1-ship CAPTURE / ASSAULT: single capper steps onto `objLoc` ONLY while uncaptured (`owner != div.side`)
        if (obj.getOwner() != div.side
                && (div.getAliveMembers().size() <= 1
                || div.designatedCapperShipId == null
                || div.designatedCapperShipId.isEmpty())) {
            out.set(objLoc);
            return;
        }

        // Multi-ship division (or already-owned brief hysteresis tick): anchor combat formation clear of `objLoc`!
        float offsetDist = (div.getAliveMembers().size() == 2 && obj.getOwner() != div.side)
                ? Math.max(260f, div.stationSpacing * 0.55f)
                : Math.max(480f, div.stationSpacing * 1.10f);
        float dx;
        float dy;
        if (div.targetEnemyDivision != null && div.targetEnemyDivision.isCombatEffective()) {
            Vector2f ePos = OtcAI.getVisibleCentroidForSide(engine, div.side, div.targetEnemyDivision);
            dx = ePos.x - objLoc.x;
            dy = ePos.y - objLoc.y;
            float eLen = (float) Math.sqrt(dx * dx + dy * dy);
            if (eLen > 1f) {
                float screenStep = Math.min(offsetDist, Math.max(420f, eLen * 0.42f));
                out.set(objLoc.x + (dx / eLen) * screenStep, objLoc.y + (dy / eLen) * screenStep);
                return;
            }
        }
        Vector2f refFrom = (div.centroid != null && DivisionCommanderAI.distance(div.centroid, objLoc) > 180f)
                ? div.centroid
                : (myGroup != null ? myGroup.fleetCentroid : null);
        dx = (refFrom != null) ? (refFrom.x - objLoc.x) : 0f;
        dy = (refFrom != null) ? (refFrom.y - objLoc.y) : ((div.side == 0) ? -1f : 1f);
        float len = (float) Math.sqrt(dx * dx + dy * dy);
        if (len < 1f) {
            dx = 0f;
            dy = (div.side == 0) ? -1f : 1f;
            len = 1f;
        }
        out.set(objLoc.x + (dx / len) * offsetDist, objLoc.y + (dy / len) * offsetDist);
    }

    static void computeCautiousObjectiveStandoffPoint(
            CombatEngineAPI engine,
            DivisionState div,
            BattleObjectiveAPI obj,
            BattleGroupState myGroup,
            DivisionState contestEnemy,
            Vector2f out) {
        Vector2f objLoc = obj.getLocation();
        float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        float standoffDist = Math.max(1150f * rScale, Math.max(div.standoffRange * 1.12f, div.avgEngageRange * 1.05f));
        Vector2f safeRef = (myGroup != null && myGroup.otcCommandedDivisionCount > 0)
                ? myGroup.otcTaskGroupCentroid
                : (myGroup != null ? myGroup.fleetCentroid : div.centroid);
        Vector2f threatCenter = (contestEnemy != null)
                ? OtcAI.getVisibleCentroidForSide(engine, div.side, contestEnemy)
                : objLoc;
        float dx = (div.centroid != null ? div.centroid.x : safeRef.x) - threatCenter.x;
        float dy = (div.centroid != null ? div.centroid.y : safeRef.y) - threatCenter.y;
        float len = (float) Math.sqrt(dx * dx + dy * dy);
        if (len < 1f) {
            dx = safeRef.x - objLoc.x;
            dy = safeRef.y - objLoc.y;
            len = (float) Math.sqrt(dx * dx + dy * dy);
        }
        if (len < 1f) {
            dx = 0f;
            dy = (div.side == 0) ? -1f : 1f;
            len = 1f;
        }
        out.set(objLoc.x + (dx / len) * standoffDist, objLoc.y + (dy / len) * standoffDist);
    }

    private static float scoreDivisionForObjectiveCapture(
            DivisionState d,
            BattleObjectiveAPI obj,
            BattleObjectiveAPI prevObj,
            boolean allowCarrierFallback,
            CombatAssignmentType orderType) {
        if (d == null || obj == null) return -1000000f;
        if (d.archetype != null && d.archetype.isCarrierArchetype() && !allowCarrierFallback) return -1000000f;
        boolean isAssault = (orderType == CombatAssignmentType.ASSAULT);
        float roleBonus;
        if (d.archetype != null && d.archetype.isCarrierArchetype()) {
            roleBonus = -3200f;
        } else if (isAssault) {
            if (d.archetype == DivisionArchetype.CRUISER_DIVISION
                    || (d.archetype != null && d.archetype.isDestroyerArchetype())) {
                roleBonus = 2300f;
            } else if (d.archetype != null && d.archetype.isBattleshipArchetype()) {
                roleBonus = -400f;
            } else {
                roleBonus = 1800f;
            }
        } else if (d.archetype != null && (d.archetype.isFrigateArchetype()
                || d.archetype.isPhaseArchetype()
                || d.archetype.isDestroyerArchetype())) {
            roleBonus = 2200f;
        } else if (d.archetype != null && d.archetype.isBattleshipArchetype()) {
            roleBonus = -2400f;
        } else {
            roleBonus = 600f;
        }
        float dist = (d.centroid != null && obj.getLocation() != null)
                ? DivisionCommanderAI.distance(d.centroid, obj.getLocation())
                : 3000f;
        boolean alreadyExecutingOnThisObj = (d.underDirectObjectiveOrder && (d.targetObjective == obj || prevObj == obj))
                || (d.currentIntent == DivisionIntentType.TAKE_AND_HOLD && (d.targetObjective == obj || prevObj == obj));
        float sticky = alreadyExecutingOnThisObj ? 1850f : ((prevObj == obj || d.targetObjective == obj) ? 600f : 0f);
        float fluxPenalty = alreadyExecutingOnThisObj ? (d.avgFluxLevel * 250f) : (d.avgFluxLevel * 800f);
        float disengagePenalty = (!isAssault && !alreadyExecutingOnThisObj
                && (d.inRangeFirepowerScore > 8f || d.effectiveEngagementLevel >= 0.20f))
                ? (1800f + d.effectiveEngagementLevel * 1200f)
                : 0f;
        return roleBonus + sticky - dist - fluxPenalty - disengagePenalty;
    }

    static BattleObjectiveAPI findNearestContestObjective(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            BattleObjectiveAPI previousObjective) {
        if (engine == null || div == null || OtcAI.isPursuitBattle(engine, myGroup)) return null;
        List<BattleObjectiveAPI> objs = engine.getObjectives();
        if (objs == null || objs.isEmpty()) return null;

        // First pass: prefer uncaptured objectives NOT already claimed by another friendly division,
        // weighted by Grand Formation Wing Consent so divisions take objectives in their consented lane
        // instead of crossing the fleet or swapping objectives after deployment!
        BattleObjectiveAPI bestUnclaimed = null;
        float bestScore = -Float.MAX_VALUE;
        for (BattleObjectiveAPI obj : objs) {
            if (obj == null || obj.getOwner() == div.side) continue;
            if (isObjectiveClaimedByOtherDivision(obj, div, myGroup)) continue;
            float d = DivisionCommanderAI.distance(div.centroid, obj.getLocation());
            float sticky = (obj == previousObjective) ? 750f : 0f;
            float consentBonus = 0f;
            if (myGroup != null) {
                if (div.hasFleetFormationOffset) {
                    float laneX = myGroup.fleetCentroid.x + div.fleetFormationOffset.x;
                    float lateralDiff = Math.abs(obj.getLocation().x - laneX);
                    consentBonus -= lateralDiff * 0.25f;
                }
                if (div.consentedWingSide != 0) {
                    float objSide = Math.signum(obj.getLocation().x - myGroup.fleetCentroid.x);
                    if (objSide == div.consentedWingSide) {
                        consentBonus += 580f;
                    } else if (objSide == -div.consentedWingSide) {
                        consentBonus -= 680f;
                    }
                }
            }
            float score = -d + sticky + consentBonus;
            if (score > bestScore) {
                bestScore = score;
                bestUnclaimed = obj;
            }
        }
        return bestUnclaimed;
    }

    /**
     * True when an objective is already ours, garrisoned by hulls from OTHER friendly divisions, and no enemy
     * warship is near it. A capture-and-hold order on such a point is satisfied; holding an extra division
     * beside it (inter-division spacing keeps it off the crowded point) just parks it out of the battle.
     */
    static boolean isObjectiveSecuredByOtherDivisions(
            CombatEngineAPI engine,
            BattleObjectiveAPI obj,
            DivisionState myDiv,
            BattleGroupState myGroup) {
        if (engine == null || obj == null || myDiv == null || obj.getLocation() == null) return false;
        if (obj.getOwner() != myDiv.side) return false;
        java.util.Set<ShipAPI> mine = new java.util.HashSet<>(myDiv.getAliveMembers());
        float garrison = 0f;
        List<ShipAPI> ships = engine.getShips();
        if (ships == null) return false;
        for (ShipAPI s : ships) {
            if (s == null || !s.isAlive() || s.isHulk() || s.isFighter() || s.isShuttlePod()) continue;
            float d = DivisionCommanderAI.distance(s.getLocation(), obj.getLocation());
            if (s.getOwner() == myDiv.side) {
                if (mine.contains(s) || d > 1100f || s.isRetreating()) continue;
                switch (s.getHullSize()) {
                    case CAPITAL_SHIP: garrison += 4f; break;
                    case CRUISER: garrison += 3f; break;
                    case DESTROYER: garrison += 2f; break;
                    default: garrison += 1f; break;
                }
            } else if (s.getOwner() != 100 && d <= 1700f) {
                return false; // contested: keep holding
            }
        }
        return garrison >= 3f;
    }

    static boolean isObjectiveClaimedByOtherDivision(
            BattleObjectiveAPI obj,
            DivisionState myDiv,
            BattleGroupState myGroup) {
        if (obj == null || myGroup == null) return false;
        for (DivisionState peer : myGroup.divisions) {
            if (peer != myDiv && peer.isCombatEffective()
                    && peer.currentIntent == DivisionIntentType.TAKE_AND_HOLD
                    && peer.targetObjective == obj) {
                return true;
            }
        }
        return false;
    }
}
