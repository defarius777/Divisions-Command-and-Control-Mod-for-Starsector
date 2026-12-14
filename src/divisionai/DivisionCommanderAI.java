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
import com.fs.starfarer.api.combat.ShipAIPlugin;
import com.fs.starfarer.api.combat.ShipCommand;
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
import divisionai.DivisionModel.TacticalZoneType;
import divisionai.PermanentDivisionManager.DivisionFormation;
import divisionai.PermanentDivisionManager.DivisionMovementStickiness;
import divisionai.PermanentDivisionManager.DivisionSetpieceAttack;
import divisionai.PermanentDivisionManager.FleetWideFormation;
import divisionai.PermanentDivisionManager.OtcAuthority;
import divisionai.PermanentDivisionManager.DivisionMissionType;
import divisionai.PermanentDivisionManager.StrikeCraftMissionType;
import divisionai.PermanentDivisionManager.OtcPlay;
import divisionai.PermanentDivisionManager.LineStation;
import divisionai.PermanentDivisionManager.SquadronFormation;
import divisionai.PermanentDivisionManager.VoidstrikeCoordinationMode;
import divisionai.PermanentDivisionManager.VoidstrikeTargetObservance;
import org.apache.log4j.Logger;
import org.lwjgl.util.vector.Vector2f;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.List;

public class DivisionCommanderAI {

    private static final Logger LOG = Logger.getLogger(DivisionCommanderAI.class);
    static final float STRIKE_WINDOW_DURATION = 14.0f;
    static final float FLAG_TTL = 0.85f;
    private static final float DEG_TO_RAD = 0.017453292f;
    private static final float RAD_TO_DEG = 57.29578f;
    private static final Vector2f FRONTAGE_CAND_SCRATCH = new Vector2f();
    private static final Vector2f DECONFLICT_CAND_A_SCRATCH = new Vector2f();
    private static final Vector2f DECONFLICT_CAND_B_SCRATCH = new Vector2f();

    static boolean resolvedBasicAiHandles = false;
    static Class<?> basicShipAiClass = null;
    static Class<?> shipAiWrapperClass = null;
    static Class<?> obfShipClass = null;
    static MethodHandle unwrapAiHandle = null;
    static MethodHandle setTargetOverrideHandle = null;

    static boolean resolvedTaskManagerHandles = false;
    static Class<?> obfFleetManagerClass = null;
    static Class<?> obfTaskManagerClass = null;
    static Class<?> obfDeployedMemberClass = null;
    static MethodHandle getDeployedFleetMemberHandle = null;
    static MethodHandle hasDirectOrdersHandle = null;
    static MethodHandle clearAssignedOrdersHandle = null;

    public static void evaluateAndExecuteDivisions(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup,
            float now) {

        VoidstrikeCoordinator.bindCombatEngine(engine, myGroup, enemyGroup);

        int nDivs = myGroup.divisions.size();
        boolean[] prevUnderObj = new boolean[nDivs];
        BattleObjectiveAPI[] prevAssignedObj = new BattleObjectiveAPI[nDivs];
        CombatAssignmentType[] prevAssignedObjType = new CombatAssignmentType[nDivs];
        boolean[] prevUnderWp = new boolean[nDivs];
        AssignmentTargetAPI[] prevAssignedWp = new AssignmentTargetAPI[nDivs];
        boolean[] prevUnderEnemy = new boolean[nDivs];
        ShipAPI[] prevAssignedEnemyShip = new ShipAPI[nDivs];
        CombatAssignmentType[] prevAssignedEnemyType = new CombatAssignmentType[nDivs];
        boolean[] prevUnderEscort = new boolean[nDivs];
        ShipAPI[] prevAssignedEscortShip = new ShipAPI[nDivs];
        CombatAssignmentType[] prevAssignedEscortType = new CombatAssignmentType[nDivs];
        for (int i = 0; i < nDivs; i++) {
            DivisionState d = myGroup.divisions.get(i);
            if (d != null) {
                prevUnderObj[i] = d.underDirectObjectiveOrder;
                prevAssignedObj[i] = d.targetObjective;
                prevAssignedObjType[i] = d.directObjectiveOrderType;
                prevUnderWp[i] = d.underDirectWaypointOrder;
                prevAssignedWp[i] = d.activeWaypoint;
                prevUnderEnemy[i] = d.underDirectEnemyOrder;
                prevAssignedEnemyShip[i] = d.directTargetEnemyShip;
                prevAssignedEnemyType[i] = d.directEnemyOrderType;
                prevUnderEscort[i] = d.underDirectEscortOrder;
                prevAssignedEscortShip[i] = d.directEscortTargetShip;
                prevAssignedEscortType[i] = d.directEscortOrderType;
            }
        }

        if (myGroup.side == 0 && !myGroup.isAlliedAi) {
            syncAllPlayerCommandAssignments(engine, myGroup, enemyGroup);
        }

        if (OtcAI.isFullAssaultActive(engine, myGroup)
                && myGroup.currentPhase != BattlePhase.GENERAL_CHASE
                && !OtcAI.getEffectiveEnemyDivisions(engine, enemyGroup).isEmpty()) {
            myGroup.previousPhase = myGroup.currentPhase;
            myGroup.currentPhase = BattlePhase.GENERAL_CHASE;
            myGroup.phaseEnteredTime = now;
        }

        for (int divIdx = 0; divIdx < myGroup.divisions.size(); divIdx++) {
            DivisionState div = myGroup.divisions.get(divIdx);
            if (!div.isCombatEffective()) continue;

            boolean wasUnderObj = (divIdx < nDivs) && prevUnderObj[divIdx];
            BattleObjectiveAPI wasObj = (divIdx < nDivs) ? prevAssignedObj[divIdx] : null;
            CombatAssignmentType prevObjType = (divIdx < nDivs) ? prevAssignedObjType[divIdx] : null;
            boolean wasUnderWp = (divIdx < nDivs) && prevUnderWp[divIdx];
            AssignmentTargetAPI wasWp = (divIdx < nDivs) ? prevAssignedWp[divIdx] : null;
            boolean wasUnderEnemy = (divIdx < nDivs) && prevUnderEnemy[divIdx];
            ShipAPI wasEnemyShip = (divIdx < nDivs) ? prevAssignedEnemyShip[divIdx] : null;
            CombatAssignmentType prevEnemyType = (divIdx < nDivs) ? prevAssignedEnemyType[divIdx] : null;
            boolean wasUnderEscort = (divIdx < nDivs) && prevUnderEscort[divIdx];
            ShipAPI wasEscortShip = (divIdx < nDivs) ? prevAssignedEscortShip[divIdx] : null;
            CombatAssignmentType prevEscortType = (divIdx < nDivs) ? prevAssignedEscortType[divIdx] : null;

            BattleObjectiveAPI assignedPlayerObj = (myGroup.side == 0 && !myGroup.isAlliedAi)
                    ? (div.underDirectObjectiveOrder ? div.targetObjective : null)
                    : null;
            CombatAssignmentType assignedObjType = (assignedPlayerObj != null)
                    ? (div.directObjectiveOrderType != null
                            ? div.directObjectiveOrderType
                            : findTaskManagerObjectiveTypeForDivision(engine, div, assignedPlayerObj))
                    : null;
            AssignmentTargetAPI assignedPlayerWp = (myGroup.side == 0 && !myGroup.isAlliedAi && assignedPlayerObj == null)
                    ? (div.underDirectWaypointOrder ? div.activeWaypoint : null)
                    : null;
            ShipAPI assignedEnemyShip = (myGroup.side == 0 && !myGroup.isAlliedAi && assignedPlayerObj == null && assignedPlayerWp == null)
                    ? (div.underDirectEnemyOrder ? div.directTargetEnemyShip : null)
                    : null;
            ShipAPI assignedEscortShip = (myGroup.side == 0 && !myGroup.isAlliedAi
                    && assignedPlayerObj == null && assignedPlayerWp == null && assignedEnemyShip == null)
                    ? (div.underDirectEscortOrder ? div.directEscortTargetShip : null)
                    : null;
            boolean nonSurvivalNonHoldIntent = div.currentIntent != DivisionIntentType.TAKE_AND_HOLD
                    && (div.currentIntent != DivisionIntentType.TRADE_SPACE_FOR_TIME
                            || (assignedObjType == CombatAssignmentType.ASSAULT && div.avgFluxLevel < 0.84f))
                    && (div.currentIntent == null || !div.currentIntent.isWithdrawalOrBreakout());
            boolean playerObjectiveUrgent = (assignedPlayerObj != null
                    && (!wasUnderObj
                    || !div.lastCommittedIntentFromPlayerOrder
                    || wasObj != assignedPlayerObj
                    || prevObjType != assignedObjType
                    || nonSurvivalNonHoldIntent))
                    || (wasUnderObj && assignedPlayerObj == null);
            boolean playerWaypointUrgent = (assignedPlayerWp != null
                    && (!wasUnderWp
                    || div.currentIntent != DivisionIntentType.TAKE_AND_HOLD
                    || wasWp != assignedPlayerWp))
                    || (wasUnderWp && assignedPlayerWp == null);
            boolean enemyIntentAlreadyAligned = false;
            if (assignedEnemyShip != null) {
                CombatAssignmentType et = div.directEnemyOrderType;
                if (div.currentIntent != null && div.currentIntent.isWithdrawalOrBreakout()) {
                    enemyIntentAlreadyAligned = true;
                } else if ((et == CombatAssignmentType.STRIKE || (div.archetype != null && div.archetype.isCarrierArchetype()))
                        && hasDivisionStrikeCraftCapability(div)) {
                    enemyIntentAlreadyAligned = div.currentIntent == DivisionIntentType.LAUNCH_DECKLOAD_STRIKE
                            || div.currentIntent == DivisionIntentType.LAUNCH_ALPHA_STRIKE;
                } else if (et == CombatAssignmentType.INTERCEPT) {
                    enemyIntentAlreadyAligned = div.currentIntent == DivisionIntentType.PRESS_HOME;
                } else if (et == CombatAssignmentType.HARASS) {
                    enemyIntentAlreadyAligned = div.currentIntent == DivisionIntentType.WORK_FLANK;
                } else {
                    enemyIntentAlreadyAligned = div.currentIntent == DivisionIntentType.CLOSE_AND_ENGAGE;
                }
            }
            boolean playerEnemyUrgent = (assignedEnemyShip != null
                    && (!wasUnderEnemy
                    || wasEnemyShip != assignedEnemyShip
                    || prevEnemyType != div.directEnemyOrderType
                    || !enemyIntentAlreadyAligned))
                    || (wasUnderEnemy && assignedEnemyShip == null)
                    || (assignedPlayerObj == null && assignedPlayerWp == null
                    && assignedEnemyShip == null && assignedEscortShip == null
                    && div.lastCommittedIntentFromPlayerOrder);
            boolean playerEscortUrgent = (assignedEscortShip != null
                    && (!wasUnderEscort
                    || wasEscortShip != assignedEscortShip
                    || prevEscortType != div.directEscortOrderType
                    || div.currentIntent != DivisionIntentType.TAKE_SCREENING_STATION))
                    || (wasUnderEscort && assignedEscortShip == null);
            boolean playerOrderUrgent = playerObjectiveUrgent || playerWaypointUrgent || playerEnemyUrgent || playerEscortUrgent;

            // Re-evaluate on the commander's decision cadence, holding a committed intent unless an urgent trigger
            // preempts (Spec 01 C2-INV-34: urgent triggers no longer wait 2.0-3.5s for cadenceDue; a 0.45s floor
            // prevents same-frame jitter while letting EXECUTE_STRIKE / REINFORCE / flux crisis / target loss fire).
            boolean cadenceDue = (now - div.lastIntentEvaluatedTime) >= div.commander.decisionCadenceSeconds;
            boolean urgentFloorElapsed = (now - div.lastIntentEvaluatedTime) >= 0.45f;
            boolean committed = now < div.intentCommitUntil;
            boolean fullAssaultUrgent = OtcAI.isFullAssaultActive(engine, myGroup)
                    && (div.archetype == null || !div.archetype.isCarrierArchetype())
                    && !div.isUnderAnyPlayerCommandOrder()
                    && assignedPlayerObj == null
                    && assignedPlayerWp == null
                    && assignedEnemyShip == null
                    && assignedEscortShip == null
                    && div.avgFluxLevel < 0.86f
                    && div.currentIntent != DivisionIntentType.PRESS_HOME
                    && div.currentIntent != DivisionIntentType.GIVE_GENERAL_CHASE;
            boolean endgameMopUpUrgent = OtcAI.isEndgameMopUpActive(engine, myGroup, enemyGroup, now)
                    && (div.archetype == null || (!div.archetype.isCarrierArchetype() && div.archetype != DivisionArchetype.SERVICE_GROUP))
                    && !div.isUnderAnyPlayerCommandOrder()
                    && assignedPlayerObj == null
                    && assignedPlayerWp == null
                    && assignedEnemyShip == null
                    && assignedEscortShip == null
                    && div.avgFluxLevel < 0.65f
                    && div.currentIntent != DivisionIntentType.PRESS_HOME
                    && div.currentIntent != DivisionIntentType.GIVE_GENERAL_CHASE;
            if (playerOrderUrgent || fullAssaultUrgent || endgameMopUpUrgent
                    || (cadenceDue && !committed)
                    || (urgentFloorElapsed && hasUrgentTrigger(engine, div, myGroup, enemyGroup, now))) {
                DivisionIntentType prevIntent = div.currentIntent;
                DivisionState prevEnemy = div.targetEnemyDivision;
                DivisionState prevFriendly = div.targetFriendlyDivision;
                BattleObjectiveAPI prevObjective = div.targetObjective;
                AssignmentTargetAPI prevWaypoint = div.activeWaypoint;

                if (playerOrderUrgent) {
                    div.synchronizedSkillManeuverActive = false;
                    div.synchronizedSkillStage = 0;
                    div.activeSetpieceAttack = DivisionSetpieceAttack.NONE;
                    div.setpieceStage = 0;
                }

                boolean midRamLanceCharge = !playerOrderUrgent
                        && div.rammingMode != PermanentDivisionManager.DivisionRammingMode.OFF
                        && div.ramCapableMemberCount >= 1
                        && div.avgFluxLevel < 0.72f
                        && div.targetEnemyDivision != null
                        && div.targetEnemyDivision.isCombatEffective()
                        && ((div.synchronizedSkillManeuverActive && div.synchronizedSkillStage > 0)
                        || (div.activeSetpieceAttack == DivisionSetpieceAttack.LANCE_CHARGE && div.setpieceStage > 0)
                        || div.hasActiveLinearSkillBurn);
                if (midRamLanceCharge) {
                    if (div.currentIntent != DivisionIntentType.PRESS_HOME
                            && div.currentIntent != DivisionIntentType.CLOSE_AND_ENGAGE
                            && div.currentIntent != DivisionIntentType.WORK_FLANK
                            && div.currentIntent != DivisionIntentType.TOT_ALPHA_STRIKE) {
                        div.currentIntent = DivisionIntentType.PRESS_HOME;
                    }
                } else {
                    selectDivisionIntent(engine, div, myGroup, enemyGroup, now);
                }
                div.lastIntentEvaluatedTime = now;
                if (div.currentIntent != prevIntent) {
                    div.lastIntentChangeTime = now;
                }
                div.appliedOtcOrderVersion = div.otcOrder.version;

                boolean changed = div.currentIntent != prevIntent
                        || div.targetEnemyDivision != prevEnemy
                        || div.targetFriendlyDivision != prevFriendly
                        || div.targetObjective != prevObjective
                        || div.activeWaypoint != prevWaypoint;
                if (changed) {
                    if (playerOrderUrgent
                            || div.targetObjective != prevObjective
                            || div.activeWaypoint != prevWaypoint) {
                        cancelDivisionMemberManeuvers(engine, div);
                    }
                    if (isCommittableIntent(div.currentIntent)) {
                        div.intentCommitUntil = now + Math.max(3f, div.commander.intentCommitSeconds);
                    } else if (div.currentIntent == DivisionIntentType.TRADE_SPACE_FOR_TIME) {
                        if (div.currentIntent != prevIntent) {
                            div.intentCommitUntil = now + 2.5f;
                        }
                    } else {
                        div.intentCommitUntil = now;
                    }
                }
            }

            // Refresh 3-band TSFC Engagement Zone Regime (`STRIKE` / `ENGAGE` / `REAR`) after intent evaluation;
            // formation & station refresh run right after Setpiece staging below so station radius matches formation!
            List<ShipAPI> aliveForZones = div.getAliveMembers();
            if (!aliveForZones.isEmpty()) {
                BattlefieldFirepowerEvaluator.updateDivisionStrikeRangeAndZoneRegime(
                        engine,
                        div,
                        aliveForZones,
                        aliveForZones.size(),
                        resolveZoneFrontShipCount(div, aliveForZones.size()),
                        div.safeZoneShipCount,
                        div.crossfireCordonIndex >= 0.45f && div.localEnemyStrength >= 10f);
            }

            // Update division-level concentrated-fire focus target & Division-Leader-owned 3-band Engagement Envelope
            // FIRST so whole-division flank contraction, active formation selection, and stationPoint geometry all see
            // live bearing-ship fractions and synchronized AMB/Strike pack-wave state!
            updateDivisionConcentratedFocusTarget(engine, div, myGroup, now);
            updateDivisionEngagementEnvelope(engine, div, myGroup, now);

            // Spec 01 C2-INV-19 & C2-INV-32: Track whole-division flank dwell time across all OTCs once a flanking
            // division enters its flank approach envelope so outer-echelon flankers contract inward until >= 62-78% of
            // able division warships bring main batteries to bear (never freezing contraction just because 1 inner hull
            // grazed max weapon range while 3-4 sisters hang 800-1,500u out in dead space!).
            float dtFlankDwell = (div.lastFlankDwellUpdateTime >= 0f && now >= div.lastFlankDwellUpdateTime)
                    ? Math.min(1.5f, now - div.lastFlankDwellUpdateTime)
                    : 0.25f;
            div.lastFlankDwellUpdateTime = now;
            boolean flankingActive = (div.currentIntent == DivisionIntentType.WORK_FLANK
                    || div.otcOrder.type == DivisionModel.OtcOrderType.FLANK);
            String flankTgtId = (div.targetEnemyDivision != null) ? div.targetEnemyDivision.id : null;
            if (!flankingActive) {
                div.unengagedFlankDwellSec = Math.max(0f, div.unengagedFlankDwellSec - dtFlankDwell * 2.5f);
                if (div.unengagedFlankDwellSec <= 0.01f) {
                    div.lastFlankDwellTargetId = null;
                }
            } else {
                if (flankTgtId != null && div.lastFlankDwellTargetId != null && !flankTgtId.equals(div.lastFlankDwellTargetId)) {
                    div.unengagedFlankDwellSec = 0f;
                }
                div.lastFlankDwellTargetId = flankTgtId;
                boolean nearFlankStation = div.centroid != null && div.stationPoint != null
                        && distance(div.centroid, div.stationPoint) <= Math.max(840f, div.spreadRadius + 480f);
                boolean inFlankApproachBand = false;
                if (!nearFlankStation && div.centroid != null && div.targetEnemyDivision != null
                        && div.targetEnemyDivision.isCombatEffective()) {
                    Vector2f visE = OtcAI.getVisibleCentroidForSide(engine, div.side, div.targetEnemyDivision);
                    if (visE != null) {
                        float wRng = (div.avgEngageRange > 250f) ? div.avgEngageRange : div.standoffRange;
                        float approachCap = Math.max(2200f, wRng * 1.45f) + Math.min(500f, div.targetEnemyDivision.spreadRadius * 0.60f);
                        inFlankApproachBand = distance(div.centroid, visE) <= approachCap;
                    }
                }
                boolean outOfShipGunRange = (div.inRangeFirepowerScore <= 0f && div.firepowerInRangeUptime < 0.08f);
                float targetBearingFrac = (div.localForceRatio >= 1.50f
                        || (div.archetype != null && div.archetype.isStrikeArchetype()))
                        ? 0.78f : 0.62f;
                boolean underCommittedOnFlank = outOfShipGunRange
                        || (div.engagementEnvelopeValid
                                && div.zoneAbleMemberCount >= 2
                                && div.zoneEngagedMemberFraction < targetBearingFrac);
                if ((nearFlankStation || inFlankApproachBand) && underCommittedOnFlank) {
                    float dwellRate = (div.localForceRatio >= 1.55f && div.avgFluxLevel < 0.42f) ? 1.65f : 1.0f;
                    div.unengagedFlankDwellSec = Math.min(18f, div.unengagedFlankDwellSec + dtFlankDwell * dwellRate);
                }
                // Note: Once >= targetBearingFrac of division ships are actively bearing guns, HOLD unengagedFlankDwellSec
                // steady rather than decaying it back to 0 so the station never yo-yos back out to outer dead space!
            }

            // Evaluate independent Strike Craft mission channel (CAP, Voidstrikes, Sweep, Recon, or Match Division)
            // for any division with fighter bays or active wings without clobbering hull maneuver orders!
            evaluateDivisionStrikeCraftChannel(engine, div, myGroup, enemyGroup, now);

            // Scope Item 1: Advance Setpiece Division Attack staging (Stage 1 IP dress -> Stage 2 formation pass)
            updateAndApplySetpieceDivisionAttack(engine, div, myGroup, now);

            // Evaluate active formation (inherited from doctrine -> auto-assigner -> battle, modified or broken up
            // at the discretion of the Division Commander or an OTC with enough authority), then refresh stationPoint
            // using Division-Leader-owned engagement zones, peer firing-lane negotiation, and proactive LOF unmasking!
            evaluateAndUpdateDivisionFormation(engine, div, myGroup, now);
            refreshStationPoint(engine, div, myGroup, enemyGroup, now);

            // Ring active Naval Engine Order Telegraph (1/3, 1/2, Full, Flank) from doctrinal setting or C2 intent
            evaluateAndUpdateDivisionEngineTelegraph(engine, div, myGroup, enemyGroup, now);

            // Apply per-tick (0.5s cadence) ShipwideAIFlags nudges to division members
            applyDivisionFlagsToShips(engine, div, myGroup, enemyGroup, now);
        }
        // Refresh coarse fleet-wide general signals on any friendly independent ships in the battle group
        OtcAI.applyFleetIndependentCommands(engine, myGroup, enemyGroup, now);
        sampleFleetFrontageGeometry(engine, myGroup, enemyGroup, now);
    }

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

    /**
     * Resolves {@code div.activeEngineTelegraph} ({@code ONE_THIRD}, {@code ONE_HALF}, {@code FULL}, {@code FLANK})
     * for both Player and AI divisions:
     *  - Explicit per-division / doctrine telegraph overrides are respected (promoting to {@code FLANK} only on
     *    life-saving {@code RUN_THE_GAUNTLET} breakout or Fleet-wide {@code FULL_ASSAULT}).
     *  - Under {@code AUTO}, C2 selects the bell from tactical intent, standoff distance, and hull class so Battle
     *    and Cruiser lines downshift before overshooting their standoff envelope.
     */
    public static void evaluateAndUpdateDivisionEngineTelegraph(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup,
            float now) {
        if (div == null) return;
        boolean vanillaOpeningSeparationAllowed = myGroup != null
                && now < 22f
                && !myGroup.mainBodyContactDeveloped
                && !OtcAI.isPursuitBattle(engine, myGroup)
                && (isCarrierStandoffPosture(div, now)
                    || div.isDesignatedReserve
                    || div.currentIntent == DivisionIntentType.HOLD_IN_RESERVE);
        if (!div.speedGovernorEnabled && !vanillaOpeningSeparationAllowed) {
            div.activeEngineTelegraph = PermanentDivisionManager.DivisionEngineTelegraph.FLANK;
            return;
        }
        PermanentDivisionManager.DivisionEngineTelegraph configured = div.doctrinalEngineTelegraph;
        boolean fullAssault = OtcAI.isFullAssaultActive(engine, myGroup)
                && (div.archetype == null || !div.archetype.isCarrierArchetype());
        if (configured != null && configured != PermanentDivisionManager.DivisionEngineTelegraph.AUTO) {
            if (fullAssault || div.currentIntent == DivisionIntentType.RUN_THE_GAUNTLET) {
                div.activeEngineTelegraph = PermanentDivisionManager.DivisionEngineTelegraph.FLANK;
            } else {
                div.activeEngineTelegraph = configured;
            }
            return;
        }

        DivisionIntentType intent = div.currentIntent;
        float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        float effStandoff = Math.max(450f, div.standoffRange);
        boolean hasStation = (div.stationPoint.x != 0f || div.stationPoint.y != 0f)
                || (div.otcOrder != null && div.otcOrder.hasStation);
        float distToStation = hasStation ? distance(div.centroid, div.stationPoint) : Float.MAX_VALUE;
        float distToEnemy = Float.MAX_VALUE;
        if (div.targetEnemyDivision != null && div.targetEnemyDivision.isCombatEffective()) {
            Vector2f ePos = OtcAI.getVisibleCentroidForSide(
                    engine, myGroup != null ? myGroup.side : div.side, div.targetEnemyDivision);
            if (ePos != null) {
                distToEnemy = distance(div.centroid, ePos);
            }
        }
        if (distToEnemy >= Float.MAX_VALUE * 0.5f && enemyGroup != null) {
            distToEnemy = OtcAI.distanceToNearestEnemyDivision(engine, div, enemyGroup);
        }

        boolean isLightFrigate = div.archetype != null && div.archetype.isFrigateArchetype();
        boolean isLightDestroyer = div.archetype != null && div.archetype.isDestroyerArchetype();
        boolean isCarrierStandoff = isCarrierStandoffPosture(div, now);
        float lineHoldRadius = Math.max(550f, div.stationSpacing * 0.92f);
        boolean orchAdvanceOutOfContact = OtcAI.isOrchestratedAdvanceActive(engine, myGroup, enemyGroup)
                && distToEnemy > Math.max(effStandoff * 2.10f, 2200f * rScale);
        // Spec 01 C2-INV-18: Monotonic Echelon Separation via Engine Telegraph Throttle-Down (never reverse out of contact!).
        // If a REAR / Carrier / Reserve division (or an Orchestrated Advance wing division) overshot its desired 2D longitudinal
        // depth relative to Main Effort right after deployment / travel-drive coast, step down to 1/3 or 1/2 Ahead so VAN and
        // CENTER naturally pull ahead without anyone slamming reverse thrust.
        float echelonOvershootS = 0f;
        if (myGroup != null
                && !OtcAI.isPursuitBattle(engine, myGroup)
                && myGroup.currentPhase != BattlePhase.FIGHTING_RETIREMENT
                && myGroup.missionContext != DivisionModel.MissionContextType.REARGUARD_ACTION
                && myGroup.mainEffortDivision != null
                && myGroup.mainEffortDivision != div
                && myGroup.mainEffortDivision.isCombatEffective()
                && div.centroid != null
                && myGroup.mainEffortDivision.centroid != null
                && div.localEnemyStrength < 6f
                && div.incomingInRangeFirepower <= 0f
                && distToEnemy > Math.max(effStandoff * 1.85f, 2200f * rScale)) {
            float ax = myGroup.echelonFrameInitialized ? myGroup.echelonAxisX : 0f;
            float ay = myGroup.echelonFrameInitialized ? myGroup.echelonAxisY : OtcAI.getBattleGroupForwardDirY(myGroup);
            float relCurS = (div.centroid.x - myGroup.mainEffortDivision.centroid.x) * ax
                    + (div.centroid.y - myGroup.mainEffortDivision.centroid.y) * ay;
            LineStation lst = (div.lineStation != null) ? div.lineStation : LineStation.CENTER;
            float iScale = Math.max(1.0f, CombatPhysicsProfile.getGlobalDivisionIntervalMult());
            float effInter = Math.max(750f * iScale, div.divisionInterval);
            boolean checkDepthPacing = isCarrierStandoff
                    || intent == DivisionIntentType.HOLD_IN_RESERVE
                    || div.isDesignatedReserve
                    || lst == LineStation.REAR
                    || orchAdvanceOutOfContact;
            if (checkDepthPacing && resolveActiveMission(div, now) != DivisionMissionType.SCOUTING) {
                float desiredRelS;
                if (isCarrierStandoff || intent == DivisionIntentType.HOLD_IN_RESERVE || div.isDesignatedReserve) {
                    desiredRelS = (lst == LineStation.VAN) ? (0.10f * effInter)
                            : (lst == LineStation.CENTER ? (-0.30f * effInter) : (-0.62f * effInter));
                } else if (div.hasFleetFormationOffset && myGroup.mainEffortDivision.hasFleetFormationOffset && orchAdvanceOutOfContact) {
                    float rx = div.fleetFormationOffset.x - myGroup.mainEffortDivision.fleetFormationOffset.x;
                    float ry = div.fleetFormationOffset.y - myGroup.mainEffortDivision.fleetFormationOffset.y;
                    desiredRelS = rx * ax + ry * ay;
                } else if (lst == LineStation.REAR) {
                    desiredRelS = -0.35f * effInter;
                } else if (lst == LineStation.VAN) {
                    desiredRelS = 0.42f * effInter;
                } else {
                    desiredRelS = 140f;
                }
                echelonOvershootS = relCurS - desiredRelS;
            }
        }
        if (!fullAssault && echelonOvershootS > 360f) {
            div.activeEngineTelegraph = PermanentDivisionManager.DivisionEngineTelegraph.ONE_THIRD;
            return;
        }
        if (!fullAssault && echelonOvershootS > 150f) {
            div.activeEngineTelegraph = PermanentDivisionManager.DivisionEngineTelegraph.ONE_HALF;
            return;
        }
        if (!div.speedGovernorEnabled) {
            div.activeEngineTelegraph = PermanentDivisionManager.DivisionEngineTelegraph.FLANK;
            return;
        }
        boolean uprangeApproachTransit = !isCarrierStandoff
                && echelonOvershootS <= 40f
                && intent != DivisionIntentType.CLOSE_UP
                && intent != DivisionIntentType.HOLD_IN_RESERVE
                && intent != DivisionIntentType.TRADE_SPACE_FOR_TIME
                && intent != DivisionIntentType.FEIGNED_RETREAT
                && distToEnemy > Math.max(effStandoff * 2.15f, 2200f * rScale)
                && (!hasStation || orchAdvanceOutOfContact || distToStation > Math.max(lineHoldRadius * 2.25f, 1850f * rScale));

        boolean enemyActivelyKitingAway = div.targetEnemyDivision != null
                && (div.targetEnemyDivision.currentIntent == DivisionIntentType.TRADE_SPACE_FOR_TIME
                || div.targetEnemyDivision.currentIntent == DivisionIntentType.HAUL_OUT_TO_VENT
                || div.targetEnemyDivision.currentIntent == DivisionIntentType.BREAK_OFF_AND_RETIRE
                || div.targetEnemyDivision.currentIntent == DivisionIntentType.RUN_THE_GAUNTLET
                || div.targetEnemyDivision.retreatingFraction >= 0.35f)
                && distToEnemy > effStandoff * 0.92f;

        // 1. All Ahead Flank: uprange transit to the front (retains Zero-Flux Speed Boost!), shock charges, pursuit,
        //    gauntlet breakouts, emergency high-flux extraction, and distant objective sprints
        if (fullAssault
                || uprangeApproachTransit
                || isMartyrdomActive(div, myGroup, now)
                || intent == DivisionIntentType.PRESS_HOME
                || intent == DivisionIntentType.RUN_THE_GAUNTLET
                || intent == DivisionIntentType.GIVE_GENERAL_CHASE
                || intent == DivisionIntentType.BREAK_OFF_AND_RETIRE
                || (intent == DivisionIntentType.FORM_LINE_AND_FIX
                        && enemyActivelyKitingAway
                        && distToEnemy > effStandoff * 1.45f)
                || (div.activeSetpieceAttack == DivisionSetpieceAttack.LANCE_CHARGE && div.setpieceStage == 2)
                || (intent == DivisionIntentType.HAUL_OUT_TO_VENT
                        && (div.avgFluxLevel >= 0.72f || div.localForceRatio < 0.65f))
                || (intent == DivisionIntentType.TAKE_AND_HOLD
                        && ((div.targetObjective != null
                        && distance(div.centroid, div.targetObjective.getLocation()) > 1650f * rScale)
                        || (div.underDirectWaypointOrder
                        && div.activeWaypoint != null
                        && div.activeWaypoint.getLocation() != null
                        && distance(div.centroid, div.activeWaypoint.getLocation()) > 950f * rScale)))) {
            div.activeEngineTelegraph = PermanentDivisionManager.DivisionEngineTelegraph.FLANK;
            return;
        }

        // 2. 1/3 Ahead: tight gunline hold (ONLY when actually in tactical standoff proximity to the enemy!),
        //    formation re-dressing, settled reserve, or settled close screen
        if (intent == DivisionIntentType.CLOSE_UP
                || (intent == DivisionIntentType.HOLD_IN_RESERVE
                        && distToStation <= Math.max(600f, div.stationKeepingRadius * 1.15f))
                || (intent == DivisionIntentType.FORM_LINE_AND_FIX
                        && !enemyActivelyKitingAway
                        && distToEnemy <= effStandoff * 1.48f
                        && (distToStation <= lineHoldRadius || distToEnemy <= effStandoff * 1.15f))
                || (intent == DivisionIntentType.TAKE_SCREENING_STATION
                        && distToStation <= lineHoldRadius
                        && div.targetFriendlyDivision != null
                        && div.targetFriendlyDivision.activeEngineTelegraph == PermanentDivisionManager.DivisionEngineTelegraph.ONE_THIRD)) {
            div.activeEngineTelegraph = PermanentDivisionManager.DivisionEngineTelegraph.ONE_THIRD;
            return;
        }

        // 3. 1/2 Ahead: controlled line maneuver, kiting, standoff engagement zone (bleeds momentum right before weapon range,
        //    WITHOUT killing Zero-Flux Speed Boost 700-1400u outside weapon reach during the opening approach!)
        if ((intent == DivisionIntentType.FORM_LINE_AND_FIX
                        && !enemyActivelyKitingAway
                        && distToEnemy <= effStandoff * 2.05f)
                || intent == DivisionIntentType.TRADE_SPACE_FOR_TIME
                || intent == DivisionIntentType.FEIGNED_RETREAT
                || intent == DivisionIntentType.HAUL_OUT_TO_VENT
                || (div.activeSetpieceAttack != null
                        && div.activeSetpieceAttack != DivisionSetpieceAttack.NONE
                        && div.setpieceStage == 1)
                || (isCarrierStandoff && distToEnemy <= effStandoff * 1.60f)
                || ((intent == DivisionIntentType.CLOSE_AND_ENGAGE
                        || intent == DivisionIntentType.REINFORCE_DIVISION)
                        && distToEnemy <= effStandoff * ((div.archetype != null && div.archetype.isMissileArchetype()) ? 1.05f : 1.42f)
                        && (!isLightFrigate || effStandoff >= 1450f))
                || ((intent == DivisionIntentType.TOT_MISSILE_STRIKE
                        || intent == DivisionIntentType.HARASSING_MISSILE_ATTACK
                        || intent == DivisionIntentType.TOT_ALPHA_STRIKE)
                        && distToEnemy <= effStandoff * 1.05f
                        && (!isLightFrigate || effStandoff >= 1450f))
                || (intent == DivisionIntentType.WORK_FLANK
                        && !isLightFrigate
                        && !isLightDestroyer
                        && distToEnemy <= effStandoff * 1.25f)
                || (intent == DivisionIntentType.TAKE_SCREENING_STATION
                        && distToStation <= lineHoldRadius * 1.85f)) {
            div.activeEngineTelegraph = PermanentDivisionManager.DivisionEngineTelegraph.ONE_HALF;
            return;
        }

        // 4. Full Ahead: brisk uprange approach, scouting, marshaling, and flank sweeps
        div.activeEngineTelegraph = PermanentDivisionManager.DivisionEngineTelegraph.FULL;
    }

    /**
     * Resolves and updates a division's active combat formation:
     *  - Starts from {@code div.doctrinalFormation} (inherited from Fleet Doctrine / Division Auto-Assigner / Division Editor).
     *  - Can be changed or broken up ({@link DivisionFormation#NONE}) at the discretion of:
     *      (a) an OTC with sufficient authority ({@link OtcAuthority#POSITIVE_CONTROL} or {@link OtcAuthority#COMMAND_BY_DIRECTION}), or
     *      (b) the Division Commander responding to tactical reality (breaking formation during General Chase,
     *          Haul Out to Vent, Fighting Retirement, Martyrdom, or severe high-flux close-quarters disruption;
     *          shifting to Circle when surrounded in a crossfire cordon; shifting to Line Ahead when threading
     *          out-of-contact corridors; shifting to Forward Semicircle when screening; shifting to Echelon or
     *          Reverse Semicircle when flanking; or shifting to Forward Wedge on a shock charge).
     */
    public static void evaluateAndUpdateDivisionFormation(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            float now) {
        if (div == null) return;
        DivisionFormation base = div.doctrinalFormation != null
                ? div.doctrinalFormation
                : DivisionFormation.LINE_ABREAST;
        int aliveCount = div.getAliveMembers().size();

        DivisionFormation desired = base;
        div.otcOrderedFormation = (div.otcOrder != null && div.otcOrder.isActive(now))
                ? div.otcOrder.orderedFormation
                : null;

        boolean martyrdom = isMartyrdomActive(div, myGroup, now);
        boolean fullAssaultBreakup = OtcAI.isFullAssaultActive(engine, myGroup)
                && (div.archetype == null || !div.archetype.isCarrierArchetype());
        boolean urgentBreakup = martyrdom
                || fullAssaultBreakup
                || div.currentIntent == DivisionIntentType.GIVE_GENERAL_CHASE
                || div.currentIntent == DivisionIntentType.BREAK_OFF_AND_RETIRE
                || (div.currentIntent == DivisionIntentType.HAUL_OUT_TO_VENT
                        && (div.avgFluxLevel >= 0.78f || div.spreadRadius > div.stationKeepingRadius * 1.45f))
                || (div.avgFluxLevel >= 0.72f && div.localEnemyStrength >= 12f && div.commander.aggressionBias < 1.30f)
                || (div.maxMemberFluxLevel >= 0.86f && div.localEnemyStrength >= 14f && div.spreadRadius > div.stationKeepingRadius * 1.35f);

        if (urgentBreakup) {
            desired = DivisionFormation.NONE;
        } else if (div.activeSetpieceAttack != null
                && div.activeSetpieceAttack != DivisionSetpieceAttack.NONE
                && div.setpieceStage > 0
                && aliveCount >= 2) {
            if (div.activeSetpieceAttack == DivisionSetpieceAttack.ECHELON_STRIKE) {
                float fSide = (div.otcOrder != null && div.otcOrder.flankSide != 0f)
                        ? div.otcOrder.flankSide
                        : div.routeSkirtSide;
                desired = (fSide >= 0f) ? DivisionFormation.ECHELON_LEFT : DivisionFormation.ECHELON_RIGHT;
            } else if (div.activeSetpieceAttack.signatureFormation != null) {
                desired = div.activeSetpieceAttack.signatureFormation;
            }
        } else if (div.otcOrderedFormation != null
                && myGroup != null
                && (myGroup.authority == OtcAuthority.POSITIVE_CONTROL
                || (myGroup.authority == OtcAuthority.COMMAND_BY_DIRECTION && div.commander.stationKeepingStrictness >= 0.88f))) {
            desired = div.otcOrderedFormation;
        } else if (myGroup == null || myGroup.authority != OtcAuthority.POSITIVE_CONTROL || base != DivisionFormation.NONE) {
            // Engagement-Zone-Driven Formation Handling (3-Band TSFC: STRIKE / ENGAGE / REAR):
            // 1. Preserve doctrinal PROTECTIVE_CIRCLE bastion or Carrier / Strike-Craft formations
            boolean isCarrierAirIntent = div.currentIntent == DivisionIntentType.LAUNCH_ALPHA_STRIKE
                    || div.currentIntent == DivisionIntentType.LAUNCH_DECKLOAD_STRIKE
                    || div.currentIntent == DivisionIntentType.FLY_COMBAT_SPACE_PATROL
                    || div.currentIntent == DivisionIntentType.FLY_FIGHTER_SWEEP
                    || (div.archetype != null && div.archetype.isCarrierArchetype());
            float distToZoneTarget = Float.MAX_VALUE;
            if (div.targetEnemyDivision != null && div.centroid != null) {
                Vector2f zTgt = OtcAI.getVisibleCentroidForSide(engine, div.side, div.targetEnemyDivision);
                if (zTgt != null) {
                    distToZoneTarget = distance(div.centroid, zTgt);
                }
            }
            boolean nonGunlineManeuverIntent = div.currentIntent == DivisionIntentType.MARSHAL_FOR_STRIKE
                    || div.currentIntent == DivisionIntentType.WORK_FLANK
                    || div.currentIntent == DivisionIntentType.CLOSE_UP
                    || div.currentIntent == DivisionIntentType.TAKE_AND_HOLD;
            boolean hasFleetApproachFormation = myGroup != null
                    && myGroup.activeFleetWideFormation != null
                    && !OtcAI.isFullAssaultActive(engine, myGroup);
            boolean inLiveEngagementContact = !isCarrierAirIntent
                    && !nonGunlineManeuverIntent
                    && (div.inRangeFirepowerScore > 0f
                    || div.incomingInRangeFirepower > 12f
                    || div.firepowerInRangeUptime >= 0.10f
                    || (!hasFleetApproachFormation
                            && div.targetEnemyDivision != null
                            && distToZoneTarget <= Math.max(1150f, div.standoffRange * 1.15f)));

            if (base == DivisionFormation.PROTECTIVE_CIRCLE && aliveCount >= 2) {
                desired = DivisionFormation.PROTECTIVE_CIRCLE;
            } else if (div.crossfireCordonIndex >= 0.52f && aliveCount >= 3) {
                desired = DivisionFormation.CIRCLE;
            } else if (div.currentIntent == DivisionIntentType.TAKE_SCREENING_STATION && aliveCount >= 2) {
                desired = DivisionFormation.FORWARD_SEMICIRCLE;
            } else if ((div.currentIntent == DivisionIntentType.LAUNCH_ALPHA_STRIKE
                    || div.currentIntent == DivisionIntentType.LAUNCH_DECKLOAD_STRIKE)
                    && aliveCount >= 2) {
                desired = DivisionFormation.REVERSE_SEMICIRCLE;
            } else if (div.currentIntent == DivisionIntentType.FLY_COMBAT_SPACE_PATROL && aliveCount >= 2) {
                desired = DivisionFormation.REVERSE_WEDGE;
            } else if (div.currentIntent == DivisionIntentType.FLY_FIGHTER_SWEEP && aliveCount >= 2) {
                desired = (div.divisionNumber % 2 == 0)
                        ? DivisionFormation.ECHELON_RIGHT
                        : DivisionFormation.ECHELON_LEFT;
            } else if (!isCarrierAirIntent
                    && div.activeZoneRegime == DivisionModel.DivisionZoneRegime.STRIKE_ENVELOP
                    && aliveCount >= 2) {
                // Superior TSFC vs singular/compact strained heavy target: concave crescent wrapping around target in Strike zone!
                desired = DivisionFormation.REVERSE_SEMICIRCLE;
            } else if (!isCarrierAirIntent
                    && div.activeZoneRegime == DivisionModel.DivisionZoneRegime.STRIKE_SPEARHEAD
                    && aliveCount >= 2) {
                // Superior TSFC + positive Time-for-Firepower advantage vs multi-ship line: penetrating wedge spearhead!
                desired = DivisionFormation.FORWARD_WEDGE;
            } else if (div.currentIntent == DivisionIntentType.WORK_FLANK
                    && aliveCount >= 2) {
                float wRng = (div.avgEngageRange > 250f) ? div.avgEngageRange : Math.max(450f, div.standoffRange);
                boolean inFlankGunBand = !div.hasRouteWaypoint
                        && distToZoneTarget <= Math.max(1150f, wRng * 1.32f);
                if (inFlankGunBand) {
                    // Once inside the flank engagement band, flatten out of deep diagonal ECHELON into LINE_ABREAST
                    // facing the enemy flank so 75-100% of division hulls bring guns to bear at equal range instead of
                    // stringing wingmen 800-1,400u back into dead space!
                    if (base == DivisionFormation.LINE_ABREAST
                            || base == DivisionFormation.FORWARD_SEMICIRCLE
                            || base == DivisionFormation.FORWARD_WEDGE
                            || base == DivisionFormation.ECHELON_LEFT
                            || base == DivisionFormation.ECHELON_RIGHT
                            || base == DivisionFormation.REVERSE_SEMICIRCLE) {
                        desired = DivisionFormation.LINE_ABREAST;
                    }
                } else if (!inLiveEngagementContact || div.inRangeFirepowerScore <= 18f) {
                    if (base == DivisionFormation.LINE_ABREAST
                            || base == DivisionFormation.FORWARD_SEMICIRCLE
                            || base == DivisionFormation.FORWARD_WEDGE
                            || base == DivisionFormation.REVERSE_SEMICIRCLE) {
                        float fSide = (div.otcOrder != null && div.otcOrder.flankSide != 0f)
                                ? div.otcOrder.flankSide
                                : div.routeSkirtSide;
                        desired = (fSide >= 0f)
                                ? DivisionFormation.ECHELON_LEFT
                                : DivisionFormation.ECHELON_RIGHT;
                    }
                }
            } else if (inLiveEngagementContact
                    && aliveCount >= 2
                    && (div.activeZoneRegime == DivisionModel.DivisionZoneRegime.ENGAGE_LINE
                    || div.activeZoneRegime == DivisionModel.DivisionZoneRegime.REAR_RELIEF)
                    && (base == DivisionFormation.LINE_ABREAST
                    || base == DivisionFormation.FORWARD_WEDGE
                    || base == DivisionFormation.ECHELON_LEFT
                    || base == DivisionFormation.ECHELON_RIGHT
                    || base == DivisionFormation.REVERSE_SEMICIRCLE)) {
                // Equal TSFC / sustained-gun battleline trade: deploy into a planar LINE_ABREAST across the Engage band
                // so every ship brings its main battery to bear without sacrificing flank angles or Time margin!
                desired = DivisionFormation.LINE_ABREAST;
            } else if (div.currentIntent == DivisionIntentType.TOT_ALPHA_STRIKE && aliveCount >= 2) {
                desired = DivisionFormation.FORWARD_WEDGE;
            } else if (div.currentIntent == DivisionIntentType.PRESS_HOME && aliveCount >= 3) {
                if (base == DivisionFormation.LINE_ABREAST || base == DivisionFormation.LINE_AHEAD) {
                    desired = DivisionFormation.FORWARD_WEDGE;
                }
            } else if (myGroup != null
                    && myGroup.activeFleetWideFormation != null
                    && !OtcAI.isFullAssaultActive(engine, myGroup)
                    && aliveCount >= 2
                    && (base == DivisionFormation.LINE_ABREAST || base == DivisionFormation.FORWARD_WEDGE)) {
                DivisionFormation harmonized = resolveFleetHarmonizedDivisionFormation(
                        myGroup.activeFleetWideFormation, div, myGroup, base);
                if (harmonized != null) {
                    desired = harmonized;
                }
            }
        }

        if (div.activeFormation == null) {
            div.activeFormation = desired;
            div.lastFormationChangeTime = now;
            return;
        }

        if (desired != div.activeFormation) {
            boolean strikeEnvelopImmediate = desired == DivisionFormation.REVERSE_SEMICIRCLE
                    && div.activeZoneRegime == DivisionModel.DivisionZoneRegime.STRIKE_ENVELOP;
            boolean sameTickTelemetryInit = Math.abs(now - div.lastFormationChangeTime) < 1e-3f
                    && div.targetEnemyDivision != null;
            boolean immediate = urgentBreakup
                    || strikeEnvelopImmediate
                    || sameTickTelemetryInit
                    || !div.initialDeploymentMarshalled
                    || div.lastFormationChangeTime <= 0f
                    || div.activeFormation == DivisionFormation.NONE
                    || (now - div.lastFormationChangeTime) >= 4.0f;
            if (immediate) {
                div.activeFormation = desired;
                div.lastFormationChangeTime = now;
            }
        }
    }

    /**
     * Automatically harmonizes a division's intra-division formation with its assigned wing/rank/role inside the
     * active Fleet-Wide Formation when the division is using a default formation (Line Abreast / Forward Wedge).
     */
    public static DivisionFormation resolveFleetHarmonizedDivisionFormation(
            FleetWideFormation fleetFm,
            DivisionState div,
            BattleGroupState myGroup,
            DivisionFormation base) {
        if (fleetFm == null || div == null) return base;
        boolean isCarrierOrSupport = div.archetype != null
                && (div.archetype.isCarrierArchetype() || div.archetype == DivisionArchetype.SERVICE_GROUP);
        if (isCarrierOrSupport) {
            return (fleetFm == FleetWideFormation.FLEET_PROTECTIVE_BASTION)
                    ? DivisionFormation.PROTECTIVE_CIRCLE
                    : DivisionFormation.REVERSE_SEMICIRCLE;
        }
        int wingSide = (div.fleetFormationWingSide != 0) ? div.fleetFormationWingSide : div.consentedWingSide;
        boolean isMainOrCenter = (myGroup != null && div == myGroup.mainEffortDivision)
                || wingSide == 0;
        switch (fleetFm) {
            case NONE:
                return base;
            case GRAND_WEDGE_SPEARHEAD:
            case REFUSED_FLANK_OBLIQUE:
                if (isMainOrCenter) return DivisionFormation.FORWARD_WEDGE;
                return (wingSide < 0)
                        ? DivisionFormation.ECHELON_LEFT
                        : DivisionFormation.ECHELON_RIGHT;
            case REFUSED_FLANK_LEFT:
                if (isMainOrCenter) return DivisionFormation.FORWARD_WEDGE;
                return (wingSide > 0)
                        ? DivisionFormation.ECHELON_RIGHT
                        : DivisionFormation.ECHELON_LEFT;
            case REVERSE_WEDGE:
                if (isMainOrCenter) return DivisionFormation.REVERSE_WEDGE;
                return (wingSide < 0)
                        ? DivisionFormation.ECHELON_RIGHT
                        : DivisionFormation.ECHELON_LEFT;
            case CRESCENT_HORNS:
                if (isMainOrCenter) return DivisionFormation.REVERSE_SEMICIRCLE;
                return (wingSide < 0)
                        ? DivisionFormation.ECHELON_RIGHT
                        : DivisionFormation.ECHELON_LEFT;
            case REVERSE_CRESCENT:
                if (isMainOrCenter) return DivisionFormation.FORWARD_SEMICIRCLE;
                return (wingSide < 0)
                        ? DivisionFormation.ECHELON_LEFT
                        : DivisionFormation.ECHELON_RIGHT;
            case CHECKERBOARD_QUINCUNX:
                return (div.fleetFormationRank == 0)
                        ? DivisionFormation.FORWARD_WEDGE
                        : DivisionFormation.LINE_ABREAST;
            case FLEET_PROTECTIVE_BASTION:
                if (isMainOrCenter) return DivisionFormation.FORWARD_SEMICIRCLE;
                return (div.fleetFormationWingSide < 0)
                        ? DivisionFormation.ECHELON_LEFT
                        : DivisionFormation.ECHELON_RIGHT;
            case GRAND_COLUMN_IN_DEPTH:
                return (div.fleetFormationRank == 0)
                        ? DivisionFormation.FORWARD_WEDGE
                        : DivisionFormation.LINE_AHEAD;
            case GRAND_LINE_ABREAST:
            case DOCTRINAL_AUTO:
            default:
                if (div.isFastFlanker && div.fleetFormationWingSide != 0) {
                    return (div.fleetFormationWingSide < 0)
                            ? DivisionFormation.ECHELON_LEFT
                            : DivisionFormation.ECHELON_RIGHT;
                }
                return base;
        }
    }

    /** Opening Mission during the opening window (30s-60s), Main Mission for the rest of the battle. */
    public static DivisionMissionType resolveActiveMission(DivisionState div, float now) {
        boolean inOpeningWindow = isInOpeningWindow(div, now);
        DivisionMissionType activeMission = inOpeningWindow ? div.openingMission : div.mainMission;
        if (activeMission == null) {
            if (div.archetype != null && div.archetype.isCarrierArchetype()) {
                activeMission = DivisionMissionType.CARRIER_STANDOFF;
            } else {
                activeMission = inOpeningWindow
                        ? DivisionMissionType.SCOUTING
                        : DivisionMissionType.CLOSE_ACTION;
            }
        }
        // Once a scouting/reconnaissance division has made contact with the enemy main body within 3200u,
        // reconnaissance is complete — transition immediately to its combat mainMission (e.g. ENVELOPMENT, SCREEN, STRIKE).
        if (inOpeningWindow
                && div.mainMission != null
                && div.mainMission != DivisionMissionType.CLOSE_ACTION
                && (activeMission == DivisionMissionType.SCOUTING
                || activeMission == DivisionMissionType.ARMED_RECONNAISSANCE)
                && (div.localEnemyStrength >= 4f
                || div.engagementLevel >= 0.08f
                || (div.targetEnemyDivision != null
                && div.targetEnemyDivision.isCombatEffective()
                && distance(div.centroid, div.targetEnemyDivision.centroid) <= 3200f))) {
            activeMission = div.mainMission;
        }
        return activeMission;
    }

    /**
     * Resolves the division's active Strike Craft Mission (Opening vs Main), auto-migrating any legacy carrier
     * DivisionMissionType assigned directly in tests or old saves, and transitioning Armed Reconnaissance -> Main
     * Strike Craft Mission once enemy contact is made within 3,200u.
     */
    public static StrikeCraftMissionType resolveActiveStrikeCraftMission(DivisionState div, float now) {
        if (div == null) return StrikeCraftMissionType.MATCH_DIVISION;
        boolean inOpeningWindow = isInOpeningWindow(div, now);
        StrikeCraftMissionType scMission = inOpeningWindow
                ? div.strikeCraftOpeningMission
                : div.strikeCraftMainMission;
        DivisionMissionType rawHullMission = inOpeningWindow ? div.openingMission : div.mainMission;
        if (rawHullMission != null && rawHullMission.isCarrierMission) {
            StrikeCraftMissionType legacy = StrikeCraftMissionType.fromLegacyCarrierMission(rawHullMission);
            if (legacy != null) {
                scMission = legacy;
            }
        }
        if (scMission == null) {
            if (div.archetype != null && div.archetype.isCarrierArchetype()) {
                scMission = inOpeningWindow
                        ? StrikeCraftMissionType.ARMED_RECONNAISSANCE
                        : StrikeCraftMissionType.DECKLOAD_STRIKE;
            } else {
                scMission = StrikeCraftMissionType.MATCH_DIVISION;
            }
        }
        boolean explicitAlliedCapAssignment = scMission == StrikeCraftMissionType.COMBAT_SPACE_PATROL
                && ((div.archetype == DivisionArchetype.ESCORT_CARRIER_DIVISION)
                || (div.strikeCraftTargetFriendlyDivision != null && div.strikeCraftTargetFriendlyDivision != div)
                || (div.targetFriendlyDivision != null && div.targetFriendlyDivision != div));
        if (inOpeningWindow
                && !explicitAlliedCapAssignment
                && (scMission == StrikeCraftMissionType.ARMED_RECONNAISSANCE
                || scMission == StrikeCraftMissionType.COMBAT_SPACE_PATROL)) {
            StrikeCraftMissionType mainSc = div.strikeCraftMainMission;
            if (div.mainMission != null && div.mainMission.isCarrierMission) {
                mainSc = StrikeCraftMissionType.fromLegacyCarrierMission(div.mainMission);
            }
            if (mainSc != null
                    && mainSc != StrikeCraftMissionType.ARMED_RECONNAISSANCE
                    && mainSc != StrikeCraftMissionType.COMBAT_SPACE_PATROL
                    && mainSc != StrikeCraftMissionType.MATCH_DIVISION) {
                DivisionState scTgt = div.getEffectiveStrikeCraftTargetEnemyDivision();
                float contactThresh = (scMission == StrikeCraftMissionType.COMBAT_SPACE_PATROL) ? 2800f : 3200f;
                if (div.localEnemyStrength >= 4f
                        || div.engagementLevel >= 0.08f
                        || (scTgt != null
                        && scTgt.isCombatEffective()
                        && distance(div.centroid, scTgt.centroid) <= contactThresh)) {
                    scMission = mainSc;
                }
            }
        }
        return scMission;
    }

    public static boolean hasDivisionStrikeCraftCapability(DivisionState div) {
        if (div == null) return false;
        if (div.hasCarrierCapability) return true;
        for (ShipAPI s : div.getAliveMembers()) {
            if (s == null) continue;
            if (s.getNumFighterBays() > 0) return true;
            if (s.getAllWings() != null && !s.getAllWings().isEmpty()) return true;
        }
        return false;
    }

    public static boolean isCarrierStandoffPosture(DivisionState div, float now) {
        if (div == null) return false;
        DivisionMissionType m = resolveActiveMission(div, now);
        return m == DivisionMissionType.CARRIER_STANDOFF || (m != null && m.isCarrierMission);
    }

    static boolean isInOpeningWindow(DivisionState div, float now) {
        return now <= Math.max(30f, Math.min(60f, div.openingPhaseDurationSeconds));
    }

    /** Intents that hold for the commander's commitment time; the rest end on their own triggers. */
    static boolean isCommittableIntent(DivisionIntentType intent) {
        switch (intent) {
            case CLOSE_UP:
            case HOLD_IN_RESERVE:
            case HAUL_OUT_TO_VENT:
            case BREAK_OFF_AND_RETIRE:
            case MARSHAL_FOR_STRIKE:
            case GIVE_GENERAL_CHASE:
            case TRADE_SPACE_FOR_TIME:
            case FEIGNED_RETREAT:
                return false;
            default:
                return true;
        }
    }

    /**
     * Returns true when Martyrdom tactics are active for this division:
     *  - The division's active mission is MARTYRDOM, OR
     *  - The Battle Group has OtcPlay.MARTYRDOM enabled AND the division either contains VBIED/IED hulls,
     *    has MARTYRDOM as its opening/main mission, or is on a close-action charge.
     */
    public static boolean isMartyrdomActive(DivisionState div, BattleGroupState myGroup, float now) {
        if (div == null || div.archetype.isCarrierArchetype() || div.archetype == DivisionArchetype.SERVICE_GROUP) {
            return false;
        }
        DivisionMissionType activeMission = resolveActiveMission(div, now);
        if (activeMission == DivisionMissionType.MARTYRDOM) {
            return true;
        }
        if (myGroup != null && myGroup.isPlayEnabled(OtcPlay.MARTYRDOM)) {
            if (div.openingMission == DivisionMissionType.MARTYRDOM || div.mainMission == DivisionMissionType.MARTYRDOM) {
                return true;
            }
            for (ShipAPI s : div.getAliveMembers()) {
                if (isVbiedOrFanaticHull(s)) {
                    return true;
                }
            }
            if (activeMission == DivisionMissionType.CLOSE_ACTION) {
                return true;
            }
        }
        return false;
    }

    public static boolean isVbiedOrFanaticHull(ShipAPI ship) {
        if (ship == null) return false;
        if (ship.getHullSpec() != null) {
            String hId = ship.getHullSpec().getHullId() != null ? ship.getHullSpec().getHullId().toLowerCase() : "";
            String hName = ship.getHullSpec().getHullName() != null ? ship.getHullSpec().getHullName().toLowerCase() : "";
            if (hId.contains("ied") || hId.contains("vbied") || hId.contains("martyr") || hId.contains("kamikaze")
                    || hId.contains("suicide") || hName.contains("ied") || hName.contains("martyr")) {
                return true;
            }
        }
        if (ship.getSystem() != null && ship.getSystem().getId() != null) {
            String sysId = ship.getSystem().getId().toLowerCase();
            if (sysId.contains("ied") || sysId.contains("detonat") || sysId.contains("martyr") || sysId.contains("selfdestruct")) {
                return true;
            }
        }
        return false;
    }

    /** Events that break intent commitment and force an immediate re-evaluation. */
    static boolean hasUrgentTrigger(CombatEngineAPI engine, DivisionState div, BattleGroupState myGroup, float now) {
        return hasUrgentTrigger(engine, div, myGroup, null, now);
    }

    static boolean hasUrgentTrigger(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup,
            float now) {
        boolean alreadyWithdrawingOrBreakingOut = div.currentIntent != null
                && div.currentIntent.isWithdrawalOrBreakout();
        boolean alreadyInLowFluxTradeSpace = div.currentIntent == DivisionIntentType.TRADE_SPACE_FOR_TIME
                && div.avgFluxLevel < Math.min(0.36f, DivisionTuning.lowFluxGuardAvgFlux + 0.06f)
                && div.maxMemberFluxLevel < Math.min(0.60f, DivisionTuning.lowFluxGuardMaxFlux + 0.06f);
        if (div.underDirectObjectiveOrder && div.targetObjective != null) {
            BattleObjectiveAPI currentAssigned = findTaskManagerObjectiveForDivision(engine, div, myGroup, div.targetObjective);
            if (currentAssigned != div.targetObjective) return true;
            CombatAssignmentType curType = findTaskManagerObjectiveTypeForDivision(engine, div, currentAssigned);
            if (curType != div.directObjectiveOrderType) return true;
            if (div.isAssaultObjectiveOrder()) {
                if (div.currentIntent == DivisionIntentType.TRADE_SPACE_FOR_TIME && div.avgFluxLevel < 0.84f) {
                    return true;
                }
                return div.avgFluxLevel >= 0.84f && !alreadyWithdrawingOrBreakingOut;
            }
            boolean martyrdom = isMartyrdomActive(div, myGroup, now);
            if (!martyrdom && isUnderHighFluxPressure(div, myGroup)
                    && !alreadyWithdrawingOrBreakingOut
                    && !alreadyInLowFluxTradeSpace) {
                return true;
            }
            if (div.currentIntent == DivisionIntentType.TAKE_AND_HOLD
                    && div.targetObjective.getOwner() != div.side
                    && isObjectiveHeldBySuperiorEnemy(engine, div, div.targetObjective, myGroup, enemyGroup)) {
                return true;
            }
            if (div.currentIntent != DivisionIntentType.TAKE_AND_HOLD
                    && div.avgFluxLevel < 0.40f
                    && !isObjectiveHeldBySuperiorEnemy(engine, div, div.targetObjective, myGroup, enemyGroup)) {
                return true;
            }
            return false;
        }
        if (div.otcOrder.version != div.appliedOtcOrderVersion) {
            DivisionModel.OtcOrderType ot = (div.otcOrder != null) ? div.otcOrder.type : null;
            boolean urgentOrderType = ot == DivisionModel.OtcOrderType.EXECUTE_STRIKE
                    || ot == DivisionModel.OtcOrderType.MARSHAL
                    || ot == DivisionModel.OtcOrderType.REINFORCE
                    || ot == DivisionModel.OtcOrderType.GENERAL_CHASE
                    || ot == DivisionModel.OtcOrderType.TACTICAL_RETREAT
                    || ot == DivisionModel.OtcOrderType.FEIGN_RETREAT_TRAP;
            if (!alreadyWithdrawingOrBreakingOut || urgentOrderType) {
                if (urgentOrderType || (now - div.lastIntentEvaluatedTime) >= div.commander.decisionCadenceSeconds) {
                    return true;
                }
            }
        }
        boolean fullAssault = OtcAI.isFullAssaultActive(engine, myGroup);
        if (fullAssault
                && (div.archetype == null || !div.archetype.isCarrierArchetype())
                && !div.underDirectObjectiveOrder
                && div.currentIntent != DivisionIntentType.PRESS_HOME
                && div.currentIntent != DivisionIntentType.GIVE_GENERAL_CHASE) {
            return true;
        }
        if (OtcAI.isEndgameMopUpActive(engine, myGroup, enemyGroup, now)
                && (div.archetype == null || (!div.archetype.isCarrierArchetype() && div.archetype != DivisionArchetype.SERVICE_GROUP))
                && !div.isUnderAnyPlayerCommandOrder()
                && div.avgFluxLevel < 0.65f
                && div.currentIntent != DivisionIntentType.GIVE_GENERAL_CHASE
                && div.currentIntent != DivisionIntentType.PRESS_HOME) {
            return true;
        }
        boolean martyrdom = isMartyrdomActive(div, myGroup, now);
        if (!martyrdom && !fullAssault && isStrikeRunOver(div, now)) return true;
        if (!martyrdom && (!fullAssault || div.avgFluxLevel >= 0.86f) && isUnderHighFluxPressure(div, myGroup)
                && !alreadyWithdrawingOrBreakingOut
                && !alreadyInLowFluxTradeSpace) {
            return true;
        }
        if (!martyrdom && myGroup.currentPhase == BattlePhase.FIGHTING_RETIREMENT
                && (div.avgFluxLevel >= 0.32f
                || (div.archetype == DivisionArchetype.SERVICE_GROUP
                && div.currentIntent != DivisionIntentType.BREAK_OFF_AND_RETIRE))
                && !alreadyWithdrawingOrBreakingOut) {
            return true;
        }
        if (div.targetEnemyDivision != null
                && (!div.targetEnemyDivision.isCombatEffective()
                || !OtcAI.isDivisionVisibleToSide(engine, div.side, div.targetEnemyDivision))) {
            return true;
        }
        if (hasDivisionStrikeCraftCapability(div)
                && !div.voidstrikeEgressActive
                && div.voidstrikeStage == 0
                && div.activeVoidstrikeSortieNumber <= 0
                && !VoidstrikeCoordinator.hasArmedStrikeCraftCommittedDownrange(div)) {
            List<DivisionState> effEnemies = (enemyGroup != null)
                    ? OtcAI.getEffectiveEnemyDivisions(engine, enemyGroup)
                    : null;
            DivisionState curScTarget = div.getEffectiveStrikeCraftTargetEnemyDivision();
            if (resolveActiveStrikeCraftMission(div, now) == StrikeCraftMissionType.ALPHA_STRIKE
                    && myGroup != null
                    && myGroup.primaryThreatEnemyDivision != null
                    && myGroup.primaryThreatEnemyDivision != curScTarget
                    && myGroup.primaryThreatEnemyDivision.isCombatEffective()
                    && OtcAI.isDivisionVisibleToSide(engine, div.side, myGroup.primaryThreatEnemyDivision)
                    && !hasHigherPriorityVoidstrikeBiasTarget(
                            engine, div.side, div, myGroup.primaryThreatEnemyDivision, effEnemies)) {
                return true;
            }
            if (curScTarget != null
                    && effEnemies != null
                    && hasHigherPriorityVoidstrikeBiasTarget(
                            engine, div.side, div, curScTarget, effEnemies)) {
                return true;
            }
        }
        if (div.targetFriendlyDivision != null && !div.targetFriendlyDivision.isCombatEffective()) return true;
        if (div.currentIntent == DivisionIntentType.TAKE_AND_HOLD) {
            if (div.targetObjective != null && div.targetObjective.getOwner() == div.side) {
                return true;
            }
            // Break autonomous TAKE_AND_HOLD inertia immediately if combat policy or an active battle elsewhere
            // forbids this division from detouring to the point (never overrides explicit player direct orders!)
            if (!div.underDirectObjectiveOrder && div.targetObjective != null) {
                CombatEngineAPI activeEng = VoidstrikeCoordinator.lastVoidstrikeUpdateEngine;
                DivisionMissionType curMis = resolveActiveMission(div, now);
                DivisionState nearEnemy = (div.targetEnemyDivision != null && div.targetEnemyDivision.isCombatEffective())
                        ? div.targetEnemyDivision
                        : null;
                float dVis = (nearEnemy != null && nearEnemy.centroid != null)
                        ? distance(div.centroid, nearEnemy.centroid)
                        : Float.MAX_VALUE;
                if (!canDivisionAutonomouslyCaptureObjective(activeEng, div, myGroup, div.targetObjective, curMis, nearEnemy, dVis)) {
                    return true;
                }
            }
        }
        if (div.currentIntent == DivisionIntentType.REINFORCE_DIVISION
                && div.targetFriendlyDivision != null && div.targetFriendlyDivision.localForceRatio >= 1.0f
                && !(div.otcOrder != null && div.otcOrder.isActive(now)
                && div.otcOrder.type == OtcOrderType.REINFORCE
                && div.otcOrder.targetFriendly == div.targetFriendlyDivision)) {
            return true;
        }
        if (div.currentIntent == DivisionIntentType.CLOSE_UP && div.localEnemyStrength >= 8f) {
            return true;
        }
        return false;
    }

    /** A missile run, ToT Alpha Strike, or flank maneuver finished its window (or expended torpedoes / built flux) -> break off! */
    static boolean isStrikeRunOver(DivisionState div, float now) {
        boolean inMissileStrike = (div.currentIntent == DivisionIntentType.HARASSING_MISSILE_ATTACK
                || div.currentIntent == DivisionIntentType.TOT_MISSILE_STRIKE);
        boolean inTotAlphaStrike = (div.currentIntent == DivisionIntentType.TOT_ALPHA_STRIKE);
        boolean inFlankManeuver = (div.currentIntent == DivisionIntentType.WORK_FLANK);
        if (!inMissileStrike && !inTotAlphaStrike && !inFlankManeuver) {
            return false;
        }
        float strikeElapsed = now - div.strikeCommittedTimestamp;
        // Spec 01 C2-INV-34: Honor a 4.0s dwell floor after a fresh strike commit or declined post-strike
        // withdrawal (which advances strikeCommittedTimestamp = now) unless flux crosses the unconditional
        // post-strike withdrawal line (>= 0.62), preventing hasUrgentTrigger from re-firing every tick.
        if (div.strikeCommittedTimestamp > -50f && strikeElapsed >= 0f && strikeElapsed < 4.0f && div.avgFluxLevel < 0.62f) {
            return false;
        }

        boolean tradingFavorablyInRange = div.inRangeFirepowerScore > 30f
                && div.weaponReadinessRatio >= 0.35f
                && div.firepowerExchangeRatio >= 0.72f
                && div.avgFluxLevel < 0.62f;
        boolean windowElapsedAndPressured = (strikeElapsed >= STRIKE_WINDOW_DURATION)
                && !tradingFavorablyInRange
                && (div.avgFluxLevel >= 0.55f || (div.avgFluxLevel >= 0.42f && div.localEnemyStrength >= 14f && div.localForceRatio < 0.75f));
        boolean missileRunComplete = inMissileStrike && (windowElapsedAndPressured
                || div.avgFluxLevel >= Math.max(0.62f, div.commander.rotationFluxThreshold * 0.92f)
                || (div.hasMissileStrikeCapability && div.usableStrikeAmmoCount <= 0 && div.avgFluxLevel >= 0.52f));

        // ToT Alpha Strike ("get out of dodge"): dump guns/torpedoes over an attack pass,
        // but do not abandon a winning gun exchange at 30-45% flux while weapons are still ready!
        boolean totAlphaRunComplete = inTotAlphaStrike && ((strikeElapsed >= 11.5f && !tradingFavorablyInRange && div.avgFluxLevel >= 0.50f)
                || div.avgFluxLevel >= 0.64f
                || (div.maxMemberFluxLevel >= 0.82f && (!div.inDoubleLineRelief || div.avgFluxLevel >= 0.58f))
                || (div.hasMissileStrikeCapability && div.usableStrikeAmmoCount <= 0 && strikeElapsed >= 6.0f && div.avgFluxLevel >= 0.48f)
                || (div.localForceRatio < 0.45f && div.localEnemyStrength >= 16f && div.avgFluxLevel >= 0.48f));

        boolean flankBreakOffNeeded = inFlankManeuver
                && (div.avgFluxLevel >= div.commander.rotationFluxThreshold * 0.88f
                || (strikeElapsed >= (STRIKE_WINDOW_DURATION * 1.5f) && div.avgFluxLevel >= 0.45f));
        return missileRunComplete || totAlphaRunComplete || flankBreakOffNeeded;
    }

    /** Requires actual flux buildup (or critical damage under heavy local overmatch / L-U crossfire cordon) so fresh divisions never retreat. */
    public static boolean isUnderHighFluxPressure(DivisionState div, BattleGroupState myGroup) {
        boolean inCrossfireCordon = div.crossfireCordonIndex >= DivisionTuning.crossfireCordonEntry && div.localEnemyStrength >= 10f;
        boolean isLoneFrigateDiv = (div.getAliveMembers().size() == 1)
                && (div.getLiveTsfPower() <= 10f
                || (div.archetype != null && div.archetype.isFrigateArchetype()));
        boolean isPhaseDiv = div.archetype != null && div.archetype.isPhaseArchetype();
        // Protect lone frigates from getting turned into swiss cheese when outnumbered,
        // even under a Reckless commander (where vanilla AI's helpless-target overmatch would otherwise make them dive)!
        // Spec 01 C2-INV-04: Phase divisions cloak rather than "vent behind line" at low (<42%) flux.
        boolean loneFrigateOvermatched = isLoneFrigateDiv
                && (!isPhaseDiv || div.avgFluxLevel >= 0.42f)
                && div.localEnemyStrength >= 10f
                && div.localForceRatio < 0.65f
                && (div.avgFluxLevel >= 0.35f
                || div.maxMemberFluxLevel >= 0.45f
                || (div.avgHullLevel < 0.75f && (div.avgFluxLevel >= 0.15f || div.maxMemberFluxLevel >= 0.20f)));

        // Protect fragile or ram-capable destroyer divisions (e.g. Hammerhead / Sunder / Rambunctious packs) from
        // fighting to the death when their Effective HP or post-ram shields are depleted against heavy resistance!
        boolean isFragileDestroyerDiv = div.archetype != null && div.archetype.isDestroyerArchetype();
        List<ShipAPI> alive = div.getAliveMembers();
        CombatEngineAPI refEng = VoidstrikeCoordinator.lastVoidstrikeUpdateEngine;
        int aiAliveCount = 0;
        for (int i = 0; i < alive.size(); i++) {
            ShipAPI m = alive.get(i);
            if (m != null && !OtcAI.isPlayerManuallyPiloting(refEng, m)) {
                aiAliveCount++;
            }
        }
        int endangeredMemberCount = 0;
        int postRamExposedCount = 0;
        for (int i = 0; i < alive.size(); i++) {
            ShipAPI m = alive.get(i);
            if (m == null || !m.isAlive() || m.isHulk()) continue;
            if (aiAliveCount >= 1 && OtcAI.isPlayerManuallyPiloting(refEng, m)) continue;
            boolean overloaded = m.getFluxTracker() != null && m.getFluxTracker().isOverloadedOrVenting();
            boolean highFluxOrLowHull = m.getFluxLevel() >= DivisionTuning.memberHighFlux
                    || (m.getHullLevel() < DivisionTuning.memberLowHull && m.getFluxLevel() >= DivisionTuning.memberLowHullFlux);
            boolean ramRecoveringUnderFire = false;
            ShipSystemCoordinator.ShipSkillProfile sp = ShipSystemCoordinator.getSkillProfile(m);
            if (sp.isDesignedToRam && m.getSystem() != null && !m.getSystem().isActive() && !m.getSystem().isChargeup()) {
                if (m.getSystem().getCooldownRemaining() > 0.4f
                        && div.localEnemyStrength >= 10f
                        && (m.getFluxLevel() >= 0.58f
                        || (m.getHullLevel() < 0.64f && m.getFluxLevel() >= 0.36f)
                        || (div.localForceRatio < 0.68f && m.getFluxLevel() >= 0.45f))) {
                    ramRecoveringUnderFire = true;
                    postRamExposedCount++;
                }
            }
            if (overloaded || highFluxOrLowHull || ramRecoveringUnderFire) {
                endangeredMemberCount++;
            }
        }
        boolean multiShipExtractionNeeded = div.localEnemyStrength >= 10f
                && ((alive.size() >= 2 && endangeredMemberCount >= 2 && endangeredMemberCount * 2 >= alive.size()
                && div.avgFluxLevel >= DivisionTuning.multiShipExtractionFlux
                && (div.localForceRatio < DivisionTuning.multiShipExtractionForceRatio || inCrossfireCordon
                || div.avgFluxLevel >= DivisionTuning.multiShipExtractionHighFlux))
                || (postRamExposedCount >= 2 && div.avgFluxLevel >= 0.46f
                && (div.localForceRatio < 0.78f || inCrossfireCordon || div.avgFluxLevel >= 0.52f)));

        float minEhpVentAvgFlux = (div.ableMemberCount >= 2) ? 0.48f : 0.24f;
        boolean ehpDepletedUnderFire = div.localEnemyStrength >= 10f
                && div.avgHullLevel < 0.88f
                && (div.avgFluxLevel >= minEhpVentAvgFlux || (div.ableMemberCount <= 1 && div.maxMemberFluxLevel >= 0.34f))
                && ((div.effectiveHpRatio < 0.48f && (div.avgFluxLevel >= 0.52f || div.localForceRatio < 0.72f))
                || (isFragileDestroyerDiv && div.effectiveHpRatio < 0.54f && div.localForceRatio < 0.68f && div.avgFluxLevel >= 0.55f)
                || ((isFragileDestroyerDiv || div.ramCapableMemberCount >= 1)
                && div.effectiveHpRatio < 0.64f && div.localForceRatio < 0.82f
                && (div.avgFluxLevel >= 0.48f || (div.ableMemberCount <= 2 && div.maxMemberFluxLevel >= 0.64f))));

        // Gate withdrawal suppression by REAL physical frontline durability (isDurableLineAnvil), NOT coarse hull size!
        // Fragile Battlecruisers, Strike Cruisers, Missile Capitals, and Phase Cruisers withdraw when overmatched/fluxed.
        boolean isHeavyLineDiv = div.isDurableLineAnvil();
        boolean skirmishWithdrawDiscipline = myGroup != null
                && myGroup.engagementDiscipline == PermanentDivisionManager.EngagementDiscipline.SKIRMISH_WITHDRAW
                && !isHeavyLineDiv
                && div != myGroup.mainEffortDivision;
        float effFluxThreshold = Math.max(
                skirmishWithdrawDiscipline ? DivisionTuning.haulEntryFluxFloorSkirmish : DivisionTuning.haulEntryFluxFloor,
                div.commander.rotationFluxThreshold - (skirmishWithdrawDiscipline ? 0.10f : 0f));
        boolean skirmishSalvoSpentUnderFire = skirmishWithdrawDiscipline
                && div.localEnemyStrength >= 10f
                && div.avgFluxLevel >= 0.48f
                && div.hasMissileStrikeCapability
                && div.usableStrikeAmmoCount <= 0;
        boolean isCarrierDiv = div.archetype != null && div.archetype.isCarrierArchetype();
        boolean singleOutlierInFreshWinningPack = (alive.size() >= 2
                && endangeredMemberCount <= 1
                && div.avgFluxLevel < 0.46f
                && div.localForceRatio >= 1.25f)
                || (alive.size() >= 3
                && endangeredMemberCount <= 1
                && div.avgFluxLevel < 0.48f
                && div.effectiveHpRatio >= 0.58f
                && !div.inEnemyReinforcementHazard)
                || (div.ableMemberCount >= 4
                && endangeredMemberCount <= 2
                && postRamExposedCount <= 1
                && div.avgFluxLevel < 0.48f
                && div.effectiveHpRatio >= 0.60f
                && !div.inEnemyReinforcementHazard);
        boolean carrierSafeStandoffSuperiority = isCarrierDiv
                && div.avgFluxLevel < 0.52f
                && div.maxMemberFluxLevel < 0.72f
                && div.avgHullLevel >= 0.65f
                && div.localForceRatio >= 1.25f;
        boolean bomberOrKillZonePressure = !isHeavyLineDiv
                && !carrierSafeStandoffSuperiority
                && div.currentDivisionZone == TacticalZoneType.KILL_ZONE
                && div.incomingAlphaThreat >= 180f
                && div.avgFluxLevel >= 0.60f
                && div.localForceRatio < 0.68f;
        boolean highFluxPressure = div.avgFluxLevel >= effFluxThreshold
                || skirmishSalvoSpentUnderFire
                || loneFrigateOvermatched
                || multiShipExtractionNeeded
                || bomberOrKillZonePressure
                || (!isHeavyLineDiv && !carrierSafeStandoffSuperiority && ehpDepletedUnderFire)
                || (!isHeavyLineDiv && !singleOutlierInFreshWinningPack && !carrierSafeStandoffSuperiority && div.maxMemberFluxLevel >= 0.76f && div.localEnemyStrength > 10f && (div.localForceRatio < 0.75f || (inCrossfireCordon && div.localForceRatio < 1.25f)))
                || (!isHeavyLineDiv && div.avgFluxLevel >= 0.52f && div.localEnemyStrength > 12f && div.localForceRatio < 0.62f && div.commander.aggressionBias < 1.35f)
                || (!isHeavyLineDiv && !singleOutlierInFreshWinningPack && !carrierSafeStandoffSuperiority && inCrossfireCordon && ((div.maxMemberFluxLevel >= 0.60f && (div.avgFluxLevel >= 0.44f || div.localForceRatio < 1.25f)) || (div.avgFluxLevel >= 0.36f && div.localForceRatio < 0.72f)));
        // Intra-Division Double-Line Rank Relief: ONLY applies to divisions of >= 3 able combat ships that are NOT
        // locally TSF-overmatched (< 0.68x), NOT inside an active enemy reinforcement gate, and NOT in a crossfire cordon!
        // A 2-ship destroyer division overmatched 0.50x must never suppress withdrawal because 1 ship is momentarily < 66% flux.
        if (highFluxPressure
                && div.inDoubleLineRelief
                && div.ableMemberCount >= 3
                && div.localForceRatio >= 0.68f
                && !div.inEnemyReinforcementHazard
                && !inCrossfireCordon
                && !loneFrigateOvermatched
                && !multiShipExtractionNeeded
                && div.avgFluxLevel < 0.74f) {
            highFluxPressure = false;
        }
        // Item C: If our division is actively delivering strong in-range firepower and trading favorably
        // (and is NOT locally TSF-overmatched, trapped in an L/U crossfire pocket, or in a multi-ship extraction crisis),
        // do not sacrifice gun uptime!
        if (highFluxPressure
                && !inCrossfireCordon
                && !loneFrigateOvermatched
                && !multiShipExtractionNeeded
                && div.localForceRatio >= 0.78f
                && (div.inRangeFirepowerScore > 40f || div.firepowerInRangeUptime >= 0.35f)
                && div.firepowerExchangeRatio >= 0.85f
                && div.avgFluxLevel < div.commander.rotationFluxThreshold
                && div.maxMemberFluxLevel < 0.86f) {
            highFluxPressure = false;
        }
        if (highFluxPressure
                && isPhaseDiv
                && !inCrossfireCordon
                && !loneFrigateOvermatched
                && div.localForceRatio >= 1.65f
                && div.avgHullLevel >= 0.65f
                && div.avgFluxLevel < 0.78f
                && div.maxMemberFluxLevel < 0.86f) {
            highFluxPressure = false;
        }
        boolean canRotateOut = (div != myGroup.mainEffortDivision
                || (!isHeavyLineDiv && multiShipExtractionNeeded)
                || div.avgFluxLevel >= 0.75f
                || div.effectiveHpRatio < 0.42f);
        return highFluxPressure && canRotateOut;
    }

    static boolean isEndangered(DivisionState div) {
        return div.localEnemyStrength >= 12f && div.localForceRatio < 0.85f;
    }

    /**
     * The enemy division this division should fight: the OTC's allocated target when one is active
     * (binding under Hybrid / Central Planning / Target Coordination; preferred under Mission-Type Tactics,
     * where a much closer enemy on top of the division takes precedence), otherwise its own pick.
     */
    public static DivisionState resolveOtcTarget(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            OtcOrder task,
            boolean taskActive,
            OtcAuthority auth,
            DivisionState ownPick) {
        if (!taskActive || task.targetEnemy == null) return ownPick;
        DivisionState otcTarget = task.targetEnemy;
        if (!otcTarget.isCombatEffective() || !OtcAI.isDivisionVisibleToSide(engine, div.side, otcTarget)) {
            return ownPick;
        }
        if (ownPick == null || ownPick == otcTarget) return otcTarget;
        float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        float dOwn = distance(div.centroid, OtcAI.getVisibleCentroidForSide(engine, div.side, ownPick));
        float dOtc = distance(div.centroid, OtcAI.getVisibleCentroidForSide(engine, div.side, otcTarget));
        // Spec 01 C2-INV-13: Under Command by Direction, ENGAGE_ASSIGNED is target-only (`hasStation = false`).
        // If OTC pointed a heavy battleline division at a rear enemy division while a non-overkilled combat warship
        // division sits right in front of it, engage the frontline blocker instead of marching past enemy guns!
        boolean isConvergenceOtc = BattlefieldFirepowerEvaluator.isDivisionUnderConvergence(myGroup, div);
        if (!isConvergenceOtc
                && auth == OtcAuthority.COMMAND_BY_DIRECTION
                && task.type == OtcOrderType.ENGAGE_ASSIGNED
                && (div.isDurableLineAnvil() || (div.archetype != null && div.archetype.isHeavyLineArchetype()))
                && ownPick.isAbleCombatEffective()
                && ownPick.archetype != DivisionArchetype.SERVICE_GROUP
                && !ownPick.isOverkilled
                && dOwn < Math.max(1350f * rScale, div.standoffRange * 1.05f)
                && dOtc > Math.max(2900f * rScale, dOwn + 1650f * rScale)) {
            return ownPick;
        }
        // Spec 01 C2-INV-35: a division that found no frontage on the OTC's target takes its own able pick within reach
        // instead of hovering behind the friendlies already engaging it (every authority except Positive Control).
        if (auth != OtcAuthority.POSITIVE_CONTROL
                && isFrontageSaturatedTarget(engine, div, otcTarget)
                && ownPick.isAbleCombatEffective()
                && !ownPick.isOverkilled
                && !isFrontageSaturatedTarget(engine, div, ownPick)
                && dOwn <= dOtc + 1400f * rScale) {
            return ownPick;
        }
        // Spec 01 C2-INV-36: a surface division the OTC pointed at a target it cannot trade with (X x p < 0.25) takes its
        // own pick when that pick is a markedly better trade within reach (every authority except Positive Control).
        // Allocation orders only: Main Effort fixing, relief, and time-on-target / feint setpieces stay binding (a ToT
        // package arrives together, so one division's solo exchange is not the measure).
        if (auth != OtcAuthority.POSITIVE_CONTROL
                && (task.type == OtcOrderType.ENGAGE_ASSIGNED
                        || task.type == OtcOrderType.FLANK
                        || task.type == OtcOrderType.GENERAL_CHASE)
                && div.archetype != null
                && !div.archetype.isCarrierArchetype()
                && div.archetype != DivisionArchetype.SERVICE_GROUP
                && ownPick.isAbleCombatEffective()
                && !ownPick.isOverkilled
                && dOwn <= dOtc + 1400f * rScale) {
            float xOtc = OtcBattlePlanner.exchangeTimesCatch(engine, div, otcTarget, myGroup);
            if (xOtc < 0.25f) {
                float xOwn = OtcBattlePlanner.exchangeTimesCatch(engine, div, ownPick, myGroup);
                if (xOwn >= Math.max(0.5f, 2f * xOtc)) {
                    return ownPick;
                }
            }
        }
        if (auth.isBinding()) return otcTarget;
        return (dOwn < 1400f * rScale && dOtc > 2600f * rScale) ? ownPick : otcTarget;
    }

    // =========================================================================
    // Section 2: Division Intent Priority Ladder & Tactical Sub-Evaluators
    // =========================================================================

    static boolean commitIntent(
            CombatEngineAPI engine,
            DivisionState div,
            DivisionIntentType intent,
            String targetLabel,
            String reason,
            float now) {
        boolean intentChanged = div != null && div.currentIntent != intent;
        if (div != null && div.currentIntent != null && intentChanged && now > 2.0f) {
            boolean isEmergencyOrPlayerCommand = intent == DivisionIntentType.HAUL_OUT_TO_VENT
                    || intent == DivisionIntentType.BREAK_OFF_AND_RETIRE
                    || intent == DivisionIntentType.RUN_THE_GAUNTLET
                    || div.currentIntent == DivisionIntentType.HOLD_IN_RESERVE
                    || "Full Assault".equals(reason)
                    || (reason != null && reason.startsWith("endgame mop-up on "))
                    || "under direct orders".equals(reason)
                    || "under assault orders".equals(reason)
                    || "under waypoint orders".equals(reason)
                    || "under engage orders".equals(reason)
                    || "under eliminate orders".equals(reason)
                    || "under harass orders".equals(reason)
                    || "under strike orders".equals(reason)
                    || "under escort orders".equals(reason);
            if (!isEmergencyOrPlayerCommand && div.lastIntentChangeTime > 0f && (now - div.lastIntentChangeTime) < 3.0f) {
                div.rapidFlipAuditCount++;
            }
        }
        boolean keepDirectObjAcrossSurvival = div.underDirectObjectiveOrder
                && div.targetObjective != null
                && (intent == DivisionIntentType.TRADE_SPACE_FOR_TIME
                || (intent != null && intent.isWithdrawalOrBreakout()));
        div.currentIntent = intent;
        if (intentChanged || div.lastIntentChangeTime <= 0f) {
            div.lastIntentChangeTime = now;
        }
        div.underDirectObjectiveOrder = keepDirectObjAcrossSurvival
                || (intent == DivisionIntentType.TAKE_AND_HOLD
                && ("under direct orders".equals(reason) || "under assault orders".equals(reason)));
        div.underDirectWaypointOrder = (intent == DivisionIntentType.TAKE_AND_HOLD && "under waypoint orders".equals(reason));
        div.lastCommittedIntentFromPlayerOrder = keepDirectObjAcrossSurvival
                || "under direct orders".equals(reason)
                || "under assault orders".equals(reason)
                || "under waypoint orders".equals(reason)
                || "under engage orders".equals(reason)
                || "under eliminate orders".equals(reason)
                || "under harass orders".equals(reason)
                || "under strike orders".equals(reason)
                || "under escort orders".equals(reason);
        DivisionCombatLog.logDivisionIntent(engine, div, targetLabel, reason, now);
        return true;
    }

    static void selectDivisionIntent(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup,
            float now) {

        DivisionState prevEnemyTarget = div.targetEnemyDivision;
        DivisionState prevFriendlyTarget = div.targetFriendlyDivision;
        BattleObjectiveAPI prevObjective = div.targetObjective;
        AssignmentTargetAPI prevWaypoint = div.activeWaypoint;
        DivisionIntentType prevIntent = div.currentIntent;

        div.targetEnemyDivision = null;
        div.targetFriendlyDivision = null;
        div.targetObjective = null;
        div.activeWaypoint = null;

        OtcAuthority auth = myGroup.authority;
        OtcOrder task = div.otcOrder;
        boolean taskActive = task.isActive(now);

        DivisionState ownNearestEnemyDiv = findBestEnemyDivisionFor(engine, div, myGroup, enemyGroup, false, prevEnemyTarget);
        DivisionState nearestEnemyDiv = resolveOtcTarget(engine, div, myGroup, task, taskActive, auth, ownNearestEnemyDiv);
        // Spec 01 C2-INV-36 telemetry: the resolved target's marginal exchange (surface warship divisions).
        if (nearestEnemyDiv != null && div.archetype != null
                && !div.archetype.isCarrierArchetype()
                && div.archetype != DivisionArchetype.SERVICE_GROUP) {
            float xp = OtcBattlePlanner.exchangeTimesCatch(engine, div, nearestEnemyDiv, myGroup);
            div.lastTargetExchange = xp;
            myGroup.exchangePickSamples++;
            if (xp < 0.25f) myGroup.exchangeBadPickSamples++;
        }
        DivisionState missileTargetEnemyDiv = (taskActive && task.targetEnemy != null && nearestEnemyDiv == task.targetEnemy && auth.isBinding())
                ? nearestEnemyDiv
                : findBestEnemyDivisionFor(engine, div, myGroup, enemyGroup, true, prevEnemyTarget);
        DivisionState endangeredFriendlyDiv = findEndangeredFriendlyDivision(div, myGroup);
        DivisionState heavyFriendlyToScreen = findHeavyFriendlyDivisionToScreen(div, myGroup);
        BattleObjectiveAPI commandAssignedObj = (div.side == 0 && !myGroup.isAlliedAi)
                ? (div.underDirectObjectiveOrder ? prevObjective : null)
                : findTaskManagerObjectiveForDivision(engine, div, myGroup, prevObjective);
        AssignmentTargetAPI commandAssignedWp = (commandAssignedObj == null)
                ? ((div.side == 0 && !myGroup.isAlliedAi)
                        ? (div.underDirectWaypointOrder ? prevWaypoint : null)
                        : findTaskManagerWaypointForDivision(engine, div, myGroup, prevWaypoint))
                : null;
        BattleObjectiveAPI uncapturedObj = (commandAssignedObj != null)
                ? commandAssignedObj
                : (OtcAI.isPursuitBattle(engine, myGroup) ? null : findNearestContestObjective(engine, div, myGroup, prevObjective));

        float distToVisibleEnemy = (nearestEnemyDiv != null)
                ? distance(div.centroid, OtcAI.getVisibleCentroidForSide(engine, div.side, nearestEnemyDiv))
                : Float.MAX_VALUE;
        float distToMissileTarget = (missileTargetEnemyDiv != null)
                ? distance(div.centroid, OtcAI.getVisibleCentroidForSide(engine, div.side, missileTargetEnemyDiv))
                : Float.MAX_VALUE;

        boolean martyrdom = isMartyrdomActive(div, myGroup, now);
        DivisionMissionType activeMission = resolveActiveMission(div, now);
        String missionPhaseTag = isInOpeningWindow(div, now) ? "Opening: " : "Main: ";
        boolean isHeavyLineOrCarrier = div.archetype != null
                && (div.archetype.isBattleshipArchetype() || div.archetype.isCarrierArchetype());

        // Step 1: Explicit Command Window objective or spatial waypoint order (Player holds absolute C2 authority at all times!).
        // - ASSAULT: committed attack onto an enemy-held or contested objective (suppresses cautious standoff, only vents near >= 84% overload).
        // - CAPTURE / CONTROL / DEFEND / RECON: survivable objective seizure — respects division venting/gauntlet survival and holds
        //   standoff / trades space when superior enemy warships occupy the capture circle instead of suiciding into enemy guns!
        if (commandAssignedObj != null) {
            CombatAssignmentType assignedObjType = findTaskManagerObjectiveTypeForDivision(engine, div, commandAssignedObj);
            if (assignedObjType == null) {
                assignedObjType = CombatAssignmentType.CAPTURE;
            }
            boolean isAssaultOrder = (assignedObjType == CombatAssignmentType.ASSAULT);
            div.otcOrder.clear();
            div.appliedOtcOrderVersion = div.otcOrder.version;
            float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);

            if (!martyrdom && (!isAssaultOrder || div.avgFluxLevel >= 0.84f)
                    && trySelectWithdrawalOrVentIntent(engine, div, myGroup, prevIntent, nearestEnemyDiv, heavyFriendlyToScreen, now)) {
                div.underDirectObjectiveOrder = true;
                div.targetObjective = commandAssignedObj;
                div.directObjectiveOrderType = assignedObjType;
                div.designatedCapperShipId = "";
                return;
            }

            div.targetObjective = commandAssignedObj;
            div.directObjectiveOrderType = assignedObjType;
            Vector2f objLoc = commandAssignedObj.getLocation();
            float distToObj = (div.centroid != null && objLoc != null)
                    ? distance(div.centroid, objLoc)
                    : 0f;
            DivisionState padEnemy = (objLoc != null)
                    ? findEnemyDivisionNearPoint(engine, div.side, enemyGroup, objLoc, 1450f * rScale)
                    : null;

            if (!isAssaultOrder
                    && isObjectiveHeldBySuperiorEnemy(engine, div, commandAssignedObj, myGroup, enemyGroup)) {
                div.designatedCapperShipId = "";
                DivisionState contestEnemy = (padEnemy != null) ? padEnemy : nearestEnemyDiv;
                if (contestEnemy != null && contestEnemy.isCombatEffective()) {
                    Vector2f ePos = OtcAI.getVisibleCentroidForSide(engine, div.side, contestEnemy);
                    float dEnemy = (div.centroid != null && ePos != null) ? distance(div.centroid, ePos) : Float.MAX_VALUE;
                    if (dEnemy <= Math.max(1050f * rScale, div.standoffRange * 0.98f) || div.avgFluxLevel >= 0.44f) {
                        div.targetEnemyDivision = contestEnemy;
                        BattlefieldFirepowerEvaluator.computeTradeSpaceForTimeOffset(
                                engine, div, contestEnemy, myGroup, div.spaceOffsetVector);
                        div.stationPoint.set(
                                div.centroid.x + div.spaceOffsetVector.x,
                                div.centroid.y + div.spaceOffsetVector.y);
                        div.tradeSpaceStartTime = now;
                        commitIntent(engine, div, DivisionIntentType.TRADE_SPACE_FOR_TIME,
                                contestEnemy.displayName,
                                String.format("contested %s, local overmatch", commandAssignedObj.getDisplayName()), now);
                        div.underDirectObjectiveOrder = true;
                        div.targetObjective = commandAssignedObj;
                        div.directObjectiveOrderType = assignedObjType;
                        return;
                    }
                }
                div.targetEnemyDivision = contestEnemy;
                computeCautiousObjectiveStandoffPoint(engine, div, commandAssignedObj, myGroup, contestEnemy, div.stationPoint);
                commitIntent(engine, div, DivisionIntentType.TAKE_AND_HOLD,
                        commandAssignedObj.getDisplayName(), "under direct orders", now);
                div.directObjectiveOrderType = assignedObjType;
                return;
            }

            boolean needObjectiveCapper = commandAssignedObj.getOwner() != div.side
                    || isEnemyInsideObjectiveCaptureRing(engine, div.side, commandAssignedObj, 780f * rScale);
            if (needObjectiveCapper) {
                updateDesignatedObjectiveCapper(engine, div, commandAssignedObj);
            } else {
                div.designatedCapperShipId = "";
            }
            computeActiveObjectiveFormationStation(engine, div, commandAssignedObj, myGroup, padEnemy, div.stationPoint);
            commitIntent(engine, div, DivisionIntentType.TAKE_AND_HOLD,
                    commandAssignedObj.getDisplayName(),
                    isAssaultOrder ? "under assault orders" : "under direct orders", now);
            div.directObjectiveOrderType = assignedObjType;
            return;
        }
        div.directObjectiveOrderType = null;
        div.designatedCapperShipId = null;
        if (commandAssignedWp != null && commandAssignedWp.getLocation() != null) {
            div.activeWaypoint = commandAssignedWp;
            div.stationPoint.set(commandAssignedWp.getLocation());
            div.otcOrder.clear();
            div.appliedOtcOrderVersion = div.otcOrder.version;
            div.targetEnemyDivision = findEnemyDivisionNearPoint(
                    engine, div.side, enemyGroup, commandAssignedWp.getLocation(), 1450f);
            commitIntent(engine, div, DivisionIntentType.TAKE_AND_HOLD,
                    "ordered waypoint", "under waypoint orders", now);
            return;
        }
        if (div.underDirectEnemyOrder
                && div.directTargetEnemyShip != null
                && div.directTargetEnemyShip.isAlive()
                && !div.directTargetEnemyShip.isHulk()) {
            ShipAPI orderedEnemy = div.directTargetEnemyShip;
            CombatAssignmentType eType = (div.directEnemyOrderType != null)
                    ? div.directEnemyOrderType
                    : CombatAssignmentType.ENGAGE;
            boolean isEliminate = (eType == CombatAssignmentType.INTERCEPT);
            boolean isStrikeOrder = (eType == CombatAssignmentType.STRIKE);
            boolean isHarassOrder = (eType == CombatAssignmentType.HARASS);
            div.otcOrder.clear();
            div.appliedOtcOrderVersion = div.otcOrder.version;
            DivisionState orderedEnemyDiv = resolveEnemyDivisionContainingShip(engine, div.side, enemyGroup, orderedEnemy);
            if (orderedEnemyDiv == null) {
                orderedEnemyDiv = nearestEnemyDiv;
            }
            if ((isStrikeOrder || (div.archetype != null && div.archetype.isCarrierArchetype()))
                    && hasDivisionStrikeCraftCapability(div)) {
                if (!martyrdom && trySelectWithdrawalOrVentIntent(
                        engine, div, myGroup, prevIntent, nearestEnemyDiv, heavyFriendlyToScreen, now)) {
                    return;
                }
                div.targetEnemyDivision = orderedEnemyDiv;
                String tgtLabel = (orderedEnemyDiv != null && orderedEnemyDiv.displayName != null)
                        ? orderedEnemyDiv.displayName
                        : (orderedEnemy.getName() != null ? orderedEnemy.getName() : "ordered target");
                assignCarrierStandoffOrReserveStation(engine, div, myGroup, orderedEnemyDiv);
                DivisionIntentType cvStrikeIntent = (resolveActiveStrikeCraftMission(div, now) == StrikeCraftMissionType.ALPHA_STRIKE)
                        ? DivisionIntentType.LAUNCH_ALPHA_STRIKE
                        : DivisionIntentType.LAUNCH_DECKLOAD_STRIKE;
                commitIntent(engine, div, cvStrikeIntent, tgtLabel, "under strike orders", now);
                return;
            }
            if (!martyrdom && (!isEliminate || div.avgFluxLevel >= 0.82f)
                    && trySelectWithdrawalOrVentIntent(engine, div, myGroup, prevIntent, nearestEnemyDiv, heavyFriendlyToScreen, now)) {
                return;
            }
            div.targetEnemyDivision = orderedEnemyDiv;
            String tgtLabel = (orderedEnemyDiv != null && orderedEnemyDiv.displayName != null)
                    ? orderedEnemyDiv.displayName
                    : (orderedEnemy.getName() != null ? orderedEnemy.getName() : "ordered target");
            Vector2f eLoc = (OtcAI.isShipVisibleToSide(engine, div.side, orderedEnemy) && orderedEnemy.getLocation() != null)
                    ? orderedEnemy.getLocation()
                    : (orderedEnemyDiv != null ? OtcAI.getVisibleCentroidForSide(engine, div.side, orderedEnemyDiv) : div.centroid);
            if (isEliminate) {
                float pdx = div.centroid.x - eLoc.x;
                float pdy = div.centroid.y - eLoc.y;
                float plen = (float) Math.sqrt(pdx * pdx + pdy * pdy);
                float baseRange = (div.avgEngageRange > 250f ? div.avgEngageRange : div.standoffRange);
                float band = Math.max(660f, baseRange * 0.80f);
                if (plen > 1f) {
                    div.stationPoint.set(eLoc.x + pdx / plen * band, eLoc.y + pdy / plen * band);
                } else {
                    div.stationPoint.set(eLoc.x, eLoc.y + (div.side == 0 ? -band : band));
                }
                commitIntent(engine, div, DivisionIntentType.PRESS_HOME, tgtLabel, "under eliminate orders", now);
                return;
            }
            if (isHarassOrder) {
                if (orderedEnemyDiv != null) {
                    DivisionFormationNavigator.computeFlankStation(engine, div, orderedEnemyDiv, div.stationPoint, myGroup);
                } else {
                    computeFallbackShipStandoffPoint(div, eLoc, Math.max(850f, div.standoffRange), div.stationPoint);
                }
                commitIntent(engine, div, DivisionIntentType.WORK_FLANK, tgtLabel, "under harass orders", now);
                return;
            }
            if (orderedEnemyDiv != null) {
                DivisionFormationNavigator.computeStandoffStation(engine, div, orderedEnemyDiv, div.stationPoint);
            } else {
                computeFallbackShipStandoffPoint(div, eLoc, Math.max(720f, div.standoffRange), div.stationPoint);
            }
            commitIntent(engine, div, DivisionIntentType.CLOSE_AND_ENGAGE, tgtLabel, "under engage orders", now);
            return;
        }
        if (div.underDirectEscortOrder
                && div.directEscortTargetShip != null
                && div.directEscortTargetShip.isAlive()
                && !div.directEscortTargetShip.isHulk()) {
            ShipAPI escortTarget = div.directEscortTargetShip;
            div.otcOrder.clear();
            div.appliedOtcOrderVersion = div.otcOrder.version;
            if (!martyrdom && trySelectWithdrawalOrVentIntent(
                    engine, div, myGroup, prevIntent, nearestEnemyDiv, heavyFriendlyToScreen, now)) {
                return;
            }
            DivisionState escortFriendDiv = (myGroup != null && escortTarget.getId() != null)
                    ? myGroup.shipIdToDivision.get(escortTarget.getId())
                    : null;
            if (escortFriendDiv == div) {
                escortFriendDiv = null;
            }
            div.targetFriendlyDivision = escortFriendDiv;
            div.targetEnemyDivision = nearestEnemyDiv;
            if (escortFriendDiv != null && escortFriendDiv.isCombatEffective()) {
                DivisionFormationNavigator.computeScreeningStation(
                        engine, div, escortFriendDiv, nearestEnemyDiv, div.stationPoint, div.side);
            } else {
                computeDirectShipEscortStation(engine, div, escortTarget, nearestEnemyDiv, div.stationPoint);
            }
            String escLabel = (escortFriendDiv != null && escortFriendDiv.displayName != null)
                    ? escortFriendDiv.displayName
                    : (escortTarget.getName() != null ? escortTarget.getName() : "escorted vessel");
            commitIntent(engine, div, DivisionIntentType.TAKE_SCREENING_STATION, escLabel, "under escort orders", now);
            return;
        }

        // Step 1b: Player Full Assault Authority (unconditional aggressive attack across all non-carrier combat
        // divisions unless critically overloaded >= 86% flux; suppresses standoff kiting, screening, reserve holds,
        // trade-space-for-time, feigned retreat, and post-strike retirement).
        boolean fullAssault = OtcAI.isFullAssaultActive(engine, myGroup);
        if (fullAssault && !div.archetype.isCarrierArchetype() && div.archetype != DivisionArchetype.SERVICE_GROUP) {
            if (div.avgFluxLevel < 0.86f) {
                if (nearestEnemyDiv != null) {
                    Vector2f visEnemyPos = OtcAI.getVisibleCentroidForSide(engine, div.side, nearestEnemyDiv);
                    div.targetEnemyDivision = nearestEnemyDiv;
                    div.stationPoint.set(visEnemyPos);
                    commitIntent(engine, div, DivisionIntentType.PRESS_HOME,
                            nearestEnemyDiv.displayName, "Full Assault", now);
                    return;
                }
                if (uncapturedObj != null) {
                    div.targetObjective = uncapturedObj;
                    div.stationPoint.set(uncapturedObj.getLocation());
                    commitIntent(engine, div, DivisionIntentType.TAKE_AND_HOLD,
                            uncapturedObj.getDisplayName(), "Full Assault", now);
                    return;
                }
                if (OtcAI.isPursuitBattle(engine, myGroup)) {
                    computePursuitBlindAdvanceStation(engine, div, myGroup, div.stationPoint);
                } else {
                    float scoutDirY = (div.side == 0) ? 1600f : -1600f;
                    div.stationPoint.set(div.centroid.x * 0.85f, div.centroid.y + scoutDirY);
                }
                commitIntent(engine, div, DivisionIntentType.CLOSE_AND_ENGAGE,
                        "enemy forces", "Full Assault", now);
                return;
            }
        }

        // Steps 2 & 3: Post-strike retirement or high-flux line rotation / division extraction (HAUL_OUT_TO_VENT)
        if (!martyrdom && trySelectWithdrawalOrVentIntent(
                engine, div, myGroup, prevIntent, nearestEnemyDiv, heavyFriendlyToScreen, now)) {
            return;
        }

        // Step 3b (Spec 01 C2-INV-09): Endgame Mop-Up Pursuit across all OTC Authority schemes (including
        // Fire Distribution Only, Command by Direction, Command by Negation, Positive Control, and disrupted OTC).
        // When only light stragglers remain and the enemy has zero reserves (`>= 4.0x` theater TSFC superiority),
        // non-carrier, non-service combat divisions never bog down in FORM_LINE_AND_FIX or 8s setpiece marshals.
        if (nearestEnemyDiv != null
                && !div.archetype.isCarrierArchetype()
                && div.archetype != DivisionArchetype.SERVICE_GROUP
                && div.avgFluxLevel < 0.65f
                && OtcAI.isEndgameMopUpActive(engine, myGroup, enemyGroup, now)) {
            Vector2f visEnemyPos = OtcAI.getVisibleCentroidForSide(engine, div.side, nearestEnemyDiv);
            div.targetEnemyDivision = nearestEnemyDiv;
            div.stationPoint.set(visEnemyPos);
            commitIntent(engine, div, DivisionIntentType.GIVE_GENERAL_CHASE,
                    nearestEnemyDiv.displayName,
                    "endgame mop-up on \"" + nearestEnemyDiv.displayName + "\"", now);
            return;
        }

        // Step 4: Active OTC orchestration order
        if (taskActive && applyOtcOrder(engine, div, myGroup, task, auth, activeMission, prevIntent, now)) {
            return;
        }

        boolean isPursuitBattle = OtcAI.isPursuitBattle(engine, myGroup);
        boolean isPursuitInterception = (myGroup != null && myGroup.missionContext == DivisionModel.MissionContextType.INTERCEPTION);
        boolean isRearguardEscape = (myGroup != null && myGroup.missionContext == DivisionModel.MissionContextType.REARGUARD_ACTION);

        // Step 4b: Non-combatant civilian SERVICE_GROUP divisions (freighters, tankers, salvage rigs):
        // In Rearguard Escape / Fighting Retirement they sprint continuously toward the escape border while combat
        // divisions screen them; in standard battles they hold safely in the rear reserve rather than charging enemies.
        if (div.archetype == DivisionArchetype.SERVICE_GROUP) {
            if (isRearguardEscape || (myGroup != null && myGroup.currentPhase == BattlePhase.FIGHTING_RETIREMENT)) {
                float halfH = (engine != null && engine.getMapHeight() > 2000f) ? (engine.getMapHeight() * 0.5f) : 9000f;
                float retreatDirY = OtcAI.getBattleGroupRetreatDirY(myGroup);
                float escY = Math.max(-halfH * 0.90f, Math.min(halfH * 0.90f, div.centroid.y + retreatDirY * 2400f));
                div.stationPoint.set(div.centroid.x, escY);
                commitIntent(engine, div, DivisionIntentType.BREAK_OFF_AND_RETIRE,
                        "safe extraction corridor", "non-combatant convoy escaping", now);
            } else {
                div.stationPoint.set(myGroup.reserveStation);
                commitIntent(engine, div, DivisionIntentType.HOLD_IN_RESERVE,
                        "", "non-combatant logistics train", now);
            }
            return;
        }

        // Step 5: Mission-driven objective seizure (Main Effort stays on its fixing task instead;
        // under Consent + Orchestrated Advance, non-scouting battleline divisions stay in their Grand Formation lanes;
        // in Rearguard Escape, divisions focus on screening and escaping North rather than detouring for side objectives;
        // mid-battle General Chase / Coordinated Strike / close-range combat divisions stay focused on the enemy fleet)
        boolean stationedByOtc = taskActive
                && task.type != OtcOrderType.MARCH_IN_ZONE
                && ((task.type == OtcOrderType.FORM_LINE && auth.allowsPositioning()) || auth.allowsRetasking());
        boolean fleetCommittedToBattle = myGroup != null
                && (myGroup.currentPhase == BattlePhase.GENERAL_CHASE
                || myGroup.currentPhase == BattlePhase.COORDINATED_STRIKE
                || myGroup.currentPhase == BattlePhase.REINFORCE_THE_LINE);
        float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        boolean engagedNearEnemy = activeMission != DivisionMissionType.SCOUTING
                && nearestEnemyDiv != null
                && distToVisibleEnemy <= 2800f * rScale;
        boolean isNonPhaseCruiser = div.archetype != null
                && div.archetype.isCruiserArchetype()
                && !div.archetype.isPhaseArchetype();
        boolean lightScoutsExistInGroup = false;
        if (myGroup != null) {
            for (int si = 0, sn = myGroup.divisions.size(); si < sn; si++) {
                DivisionState sd = myGroup.divisions.get(si);
                if (sd != null && sd != div && sd.isCombatEffective() && isLightOrDestroyerContestDivision(sd)) {
                    lightScoutsExistInGroup = true;
                    break;
                }
            }
        }
        boolean holdGrandFormationAdvance = auth != OtcAuthority.FIRE_DISTRIBUTION_ONLY
                && OtcAI.isOrchestratedAdvanceActive(engine, myGroup, enemyGroup)
                && (activeMission != DivisionMissionType.SCOUTING || (isNonPhaseCruiser && lightScoutsExistInGroup))
                && (!div.isFastFlanker || div.fleetFormationRank <= 1 || isNonPhaseCruiser);
        // Spec 01 C2-INV-18: Keep Cruiser & Strike-Cruiser divisions inside their Battle Zone lanes rather than
        // solo-sprinting across the map for side buoys whenever light Frigate/Destroyer scouts exist in the fleet!
        boolean holdAnvilCruisersInLine = (div.isDurableLineAnvil() && activeMission != DivisionMissionType.SCOUTING && lightScoutsExistInGroup)
                || (isNonPhaseCruiser && lightScoutsExistInGroup
                && uncapturedObj != null && uncapturedObj.getLocation() != null && div.centroid != null
                && Math.abs(uncapturedObj.getLocation().x - div.centroid.x) > 1250f * rScale);
        if (!stationedByOtc
                && !fleetCommittedToBattle
                && !engagedNearEnemy
                && !holdGrandFormationAdvance
                && !isRearguardEscape
                && !isPursuitBattle
                && uncapturedObj != null
                && !isHeavyLineOrCarrier
                && !holdAnvilCruisersInLine
                && activeMission != DivisionMissionType.RESERVE
                && div.localEnemyStrength < Math.max(14f, div.getLiveTsfPower() * 0.24f)
                && canDivisionAutonomouslyCaptureObjective(
                        engine, div, myGroup, uncapturedObj, activeMission, nearestEnemyDiv, distToVisibleEnemy)
                && (activeMission == DivisionMissionType.SCOUTING
                || (nearestEnemyDiv == null && !isPursuitInterception)
                || (activeMission == DivisionMissionType.CLOSE_ACTION && distToVisibleEnemy > 2400f * rScale && !isPursuitInterception)
                || (div.isFastFlanker && distance(div.centroid, uncapturedObj.getLocation()) + 400f * rScale < distToVisibleEnemy && !isPursuitInterception))) {
            div.targetObjective = uncapturedObj;
            updateDesignatedObjectiveCapper(engine, div, uncapturedObj);
            computeActiveObjectiveFormationStation(engine, div, uncapturedObj, myGroup, null, div.stationPoint);
            commitIntent(engine, div, DivisionIntentType.TAKE_AND_HOLD,
                    uncapturedObj.getDisplayName(), missionPhaseTag + activeMission.shortName, now);
            return;
        }

        // Step 6: Battle Group Reserve hold when the OTC is not orchestrating the reserve directly
        boolean otcHoldsReserve = myGroup.isPlayEnabled(OtcPlay.RESERVE_AND_GENERAL_CHASE) && auth.allowsRetasking();
        if (!otcHoldsReserve) {
            boolean calledUpByOtc = (endangeredFriendlyDiv != null)
                    || (myGroup.currentPhase == BattlePhase.REINFORCE_THE_LINE && nearestEnemyDiv != null)
                    || (myGroup.currentPhase == BattlePhase.GENERAL_CHASE && nearestEnemyDiv != null)
                    || (myGroup.currentPhase == BattlePhase.COORDINATED_STRIKE && nearestEnemyDiv != null && div.hasMissileStrikeCapability);
            if ((activeMission == DivisionMissionType.RESERVE || div.isDesignatedReserve) && !calledUpByOtc) {
                div.stationPoint.set(myGroup.reserveStation);
                String reason = (activeMission == DivisionMissionType.RESERVE)
                        ? (missionPhaseTag + "Reserve, awaiting OTC orders")
                        : "awaiting OTC orders";
                commitIntent(engine, div, DivisionIntentType.HOLD_IN_RESERVE, "", reason, now);
                return;
            }
        }

        // Step 7: Local mutual support (relieve an endangered friendly division on own initiative)
        boolean closeReinforcementAllowed = !otcHoldsReserve || !auth.isBinding();
        if (closeReinforcementAllowed
                && endangeredFriendlyDiv != null
                && !div.archetype.isCarrierArchetype()
                && div.avgFluxLevel < 0.58f
                && !isEndangered(div)
                && (!otcHoldsReserve || distance(div.centroid, endangeredFriendlyDiv.centroid) < 2500f * rScale)
                && (activeMission == DivisionMissionType.RESERVE
                || div.isDesignatedReserve
                || div.isFastFlanker
                || div.localEnemyStrength < Math.max(15f, div.getLiveTsfPower() * 0.30f))) {
            div.targetFriendlyDivision = endangeredFriendlyDiv;
            DivisionFormationNavigator.computeReinforceStation(engine, div, endangeredFriendlyDiv, div.stationPoint, myGroup);
            String reason = (activeMission == DivisionMissionType.RESERVE || div.isDesignatedReserve)
                    ? String.format("reserve called forward to reinforce (local ratio %.2f)", endangeredFriendlyDiv.localForceRatio)
                    : String.format("hard pressed, local ratio %.2f", endangeredFriendlyDiv.localForceRatio);
            commitIntent(engine, div, DivisionIntentType.REINFORCE_DIVISION, endangeredFriendlyDiv.displayName, reason, now);
            return;
        }

        // Step 8: Cohesion check (reform core cluster ONLY when out of enemy contact)
        // Item C: Carrier divisions operate at standoff or maximum strike range; never pull carriers into CLOSE_UP when
        // a target enemy division exists, because CLOSE_UP interrupts carrier Voidstrikes!
        boolean carrierHasStrikeTarget = isCarrierStandoffPosture(div, now)
                && (nearestEnemyDiv != null || prevEnemyTarget != null);
        boolean linearSkillBurnInFlight = div.hasActiveLinearSkillBurn
                || div.synchronizedSkillManeuverActive
                || isPursuitBattle
                || isDivisionInEntryTravelDrive(div);
        boolean enterCloseUp = div.stationKeepingRatio > 1.48f && !carrierHasStrikeTarget && !linearSkillBurnInFlight;
        boolean stayClosingUp = (prevIntent == DivisionIntentType.CLOSE_UP) && div.stationKeepingRatio > 1.08f
                && !carrierHasStrikeTarget && !linearSkillBurnInFlight;
        float closeUpSafeClearance = Math.max(2100f * rScale,
                Math.max(div.avgEngageRange, nearestEnemyDiv != null ? nearestEnemyDiv.avgEngageRange : 0f) * 1.25f);
        float closeUpContactCap = (div.inRangeFirepowerScore <= 2f && div.incomingInRangeFirepower <= 5f)
                ? Math.max(11f, div.getLiveTsfPower() * 0.22f)
                : 8f;
        boolean outOfEnemyContact = div.localEnemyStrength < closeUpContactCap && distToVisibleEnemy >= closeUpSafeClearance;
        if ((enterCloseUp || stayClosingUp) && div.coreMemberCount >= 2 && outOfEnemyContact) {
            if (div.flagship != null && div.flagship.isAlive() && !div.flagship.isHulk()
                    && !div.detachedStragglerIds.contains(div.flagship.getId())) {
                div.stationPoint.set(div.flagship.getLocation());
            } else {
                div.stationPoint.set(div.centroid);
            }
            String reason = String.format("stations spread to %.0fu, limit %.0fu", div.spreadRadius, div.stationKeepingRadius);
            commitIntent(engine, div, DivisionIntentType.CLOSE_UP, "", reason, now);
            return;
        }

        // Step 9: Configured Opening / Main Mission execution (Carrier Missions a..f and Combat Missions)
        boolean strikeCooldownElapsed = (now - div.lastBreakOffTimestamp) >= 12.0f;
        boolean soloStrikeAllowed = isSoloStrikeAllowed(myGroup, distToMissileTarget);

        if ((activeMission == DivisionMissionType.CARRIER_STANDOFF || activeMission.isCarrierMission)
                && trySelectCarrierMissionIntent(
                        engine, div, myGroup, enemyGroup, activeMission, missionPhaseTag,
                        prevEnemyTarget, prevFriendlyTarget, prevIntent, nearestEnemyDiv, endangeredFriendlyDiv, heavyFriendlyToScreen, uncapturedObj, now)) {
            return;
        }

        if (trySelectCombatMissionIntent(
                engine, div, myGroup, enemyGroup, activeMission, missionPhaseTag, prevIntent,
                nearestEnemyDiv, missileTargetEnemyDiv, heavyFriendlyToScreen,
                distToVisibleEnemy, distToMissileTarget, strikeCooldownElapsed, soloStrikeAllowed, martyrdom, now)) {
            return;
        }

        // Steps 10-13: Fallback screening, opportunistic torpedo/flank strikes, and line advance
        selectFallbackTacticalIntent(
                engine, div, myGroup, enemyGroup, prevIntent, isHeavyLineOrCarrier,
                nearestEnemyDiv, missileTargetEnemyDiv, heavyFriendlyToScreen, uncapturedObj,
                distToVisibleEnemy, distToMissileTarget, strikeCooldownElapsed, soloStrikeAllowed, now);
    }

    public static boolean trySelectWithdrawalOrVentIntent(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            DivisionIntentType prevIntent,
            DivisionState nearestEnemyDiv,
            DivisionState heavyFriendlyToScreen,
            float now) {

        // 0. Embattled Encirclement / Spawn-Gate Trap Breakout ("Run the Gauntlet"):
        // When a non-carrier, non-capital-anchor division is cut off, caught inside an L/U crossfire pocket, or trapped
        // inside an active North/South-Center Enemy Reinforcement Gate under heavy local TSF overmatch, slow reverse
        // backing (HAUL_OUT_TO_VENT) or wide 1,800u out-of-contact detours are fatal. Instead, punch bow-first at full
        // forward burn + mobility ship systems straight through the lowest-lethality TSF seam toward friendly Space!
        boolean isHeavyBattleAnchor = (div == myGroup.mainEffortDivision && div.getLiveTsfPower() >= 45f)
                || (div.archetype != null && div.archetype.isBattleshipArchetype());
        if (!div.archetype.isCarrierArchetype()
                && div.archetype != DivisionArchetype.SERVICE_GROUP
                && !isHeavyBattleAnchor
                && !OtcAI.isFullAssaultActive(engine, myGroup)) {
            int cutoffMask = evaluateGauntletCutoffMask(engine, div, myGroup, nearestEnemyDiv);
            boolean genuinelyCutOff = (cutoffMask & 1) != 0;
            boolean enemyBlockingRetreat = (cutoffMask & 2) != 0;

            // RUN_THE_GAUNTLET turns bows away from enemy guns at 100% forward burn; ONLY trigger it when genuinely
            // cut off behind/between enemy formations (with a friendly anchor to break out toward) or trapped inside
            // an active northern enemy spawn chute — NEVER when our rear lane is open (where bow-on HAUL_OUT_TO_VENT
            // keeps front shields facing enemy fire and prevents marching off our own map border)!
            boolean continuingGauntlet = prevIntent == DivisionIntentType.RUN_THE_GAUNTLET
                    && (now - div.gauntletStartTime) < 11.0f
                    && div.localEnemyStrength >= 8f
                    && ((now - div.gauntletStartTime) < 4.0f
                    || div.inEnemyReinforcementHazard
                    || (div.hasShipNeedingHelp && div.localForceRatio < 0.92f)
                    || (genuinelyCutOff && div.localForceRatio < 0.78f));
            boolean encircledOvermatch = genuinelyCutOff
                    && div.localEnemyStrength >= 16f
                    && div.localForceRatio < 0.56f
                    && (div.crossfireCordonIndex >= 0.28f || enemyBlockingRetreat)
                    && (div.avgFluxLevel >= 0.36f || div.effectiveHpRatio < 0.72f || div.hasShipNeedingHelp);
            boolean trappedInSpawnGate = div.inEnemyReinforcementHazard
                    && div.localEnemyStrength >= 12f
                    && div.localForceRatio < 0.76f
                    && (div.avgFluxLevel >= 0.28f || genuinelyCutOff || div.crossfireCordonIndex >= 0.30f);

            if (continuingGauntlet || encircledOvermatch || trappedInSpawnGate) {
                if (prevIntent != DivisionIntentType.RUN_THE_GAUNTLET) {
                    div.gauntletStartTime = now;
                }
                DivisionState rallyFriend = BattlefieldFirepowerEvaluator.computeGauntletBreakoutWaypoint(
                        engine, div, myGroup, div.stationPoint);
                div.targetFriendlyDivision = rallyFriend;
                div.coveringFriendDivision = rallyFriend;
                div.targetEnemyDivision = nearestEnemyDiv;
                if (rallyFriend != null) {
                    rallyFriend.isCoveringFriend = true;
                }
                String rallyLabel = rallyFriend != null ? rallyFriend.displayName : "friendly lines";
                String reason = div.inEnemyReinforcementHazard
                        ? String.format("clearing enemy reinforcement corridor (local TSF %.2fx)", div.localForceRatio)
                        : String.format("encircled, local TSF %.2fx", div.localForceRatio);
                return commitIntent(engine, div, DivisionIntentType.RUN_THE_GAUNTLET, rallyLabel, reason, now);
            }
        }

        // 1. Torpedo strike window finished / torpedoes expended / flux built up:
        // Item E: If flux is not critical (< 0.72) and nearestEnemyDiv is visible, Trade Space for Time
        // (offset centroid backward/laterally while keeping guns firing) instead of turning tail to reserveStation!
        if (isStrikeRunOver(div, now)) {
            boolean isLightOrDd = div.archetype != null
                    && (div.archetype.isFrigateArchetype() || div.archetype.isDestroyerArchetype());
            boolean needsPostStrikeSpace = (isLightOrDd && (div.avgFluxLevel >= 0.42f || div.localForceRatio < 0.85f))
                    || (!div.inDoubleLineRelief && div.avgFluxLevel >= 0.52f)
                    || div.avgFluxLevel >= 0.62f
                    || (div.crossfireCordonIndex >= 0.36f && div.avgFluxLevel >= 0.44f);
            if (!needsPostStrikeSpace && div.avgFluxLevel < 0.72f) {
                div.lastBreakOffTimestamp = now;
                div.strikeCommittedTimestamp = now;
                return false;
            }
            if (nearestEnemyDiv != null && nearestEnemyDiv.isCombatEffective() && div.avgFluxLevel < 0.72f) {
                div.targetEnemyDivision = nearestEnemyDiv;
                BattlefieldFirepowerEvaluator.computeTradeSpaceForTimeOffset(
                        engine, div, nearestEnemyDiv, myGroup, div.spaceOffsetVector);
                div.stationPoint.set(
                        div.centroid.x + div.spaceOffsetVector.x,
                        div.centroid.y + div.spaceOffsetVector.y);
                div.tradeSpaceStartTime = now;
                div.lastBreakOffTimestamp = now;
                String reason = String.format("offset (%.0f, %.0f), flux %.0f%%",
                        div.spaceOffsetVector.x, div.spaceOffsetVector.y, div.avgFluxLevel * 100f);
                return commitIntent(engine, div, DivisionIntentType.TRADE_SPACE_FOR_TIME,
                        nearestEnemyDiv.displayName, reason, now);
            }
            div.targetEnemyDivision = nearestEnemyDiv;
            div.stationPoint.set(myGroup.reserveStation);
            div.lastBreakOffTimestamp = now;
            String targetLabel = nearestEnemyDiv != null ? nearestEnemyDiv.displayName : "contact zone";
            String reason = String.format("avg flux %.0f%%", div.avgFluxLevel * 100f);
            return commitIntent(engine, div, DivisionIntentType.BREAK_OFF_AND_RETIRE, targetLabel, reason, now);
        }

        // 2. High flux / damaged division -> Rotate to reserve behind a friendly division
        // Hold HAUL_OUT_TO_VENT until BOTH average flux and the most fluxed ship (e.g. a second Hammerhead)
        // have vented down to safe levels when in an L/U crossfire pocket, preventing premature re-entry!
        // Spec 05 DST-INV-02 (G1b): hold & release values live in DivisionTuning; authority-split ones use authIdx.
        int authIdx = DivisionTuning.authorityIndex(myGroup);
        boolean frontRankReadyToReengage = div.inDoubleLineRelief
                && div.crossfireCordonIndex < DivisionTuning.frontRankReengageCordon
                && div.avgFluxLevel < DivisionTuning.frontRankReengageFlux;
        // Spec 01 C2-INV-04 & C2-INV-25: Release HAUL_OUT_TO_VENT once flux drops below 42% if locally overmatching (>= 1.35x),
        // while holding a minimum 3.2s rotation commitment in contested non-relief fights (localForceRatio < 1.30x, avgFlux >= 34%)
        // so 1-2% flux ticks never oscillate HAUL_OUT_TO_VENT <-> TRADE_SPACE_FOR_TIME at 0.5s cadence.
        boolean minVentDwellActive = prevIntent == DivisionIntentType.HAUL_OUT_TO_VENT
                && !frontRankReadyToReengage
                && div.localForceRatio < DivisionTuning.ventDwellMaxForceRatio
                && div.lastIntentChangeTime > 0f
                && (now - div.lastIntentChangeTime) < DivisionTuning.ventDwellSeconds
                && div.avgFluxLevel >= DivisionTuning.ventDwellMinFlux;
        boolean winningLocalRelease = !minVentDwellActive
                && div.avgFluxLevel < DivisionTuning.releaseAvgFlux[authIdx]
                && div.maxMemberFluxLevel < DivisionTuning.releaseMaxMemberFlux[authIdx]
                && div.localForceRatio >= DivisionTuning.releaseForceRatio[authIdx];
        boolean fightingRetirementVent = (myGroup.currentPhase == BattlePhase.FIGHTING_RETIREMENT && div.avgFluxLevel >= 0.32f);
        // Chase-trap breakout: if HAUL_OUT_TO_VENT has been running >= 14s against equal-or-faster pursuers
        // (nearest enemy still within 1500u) while at least one sister is fresh (< 0.50 flux) and avgFlux < 0.78,
        // stop running off the map in stern chase and turn shields-forward to fight with double-line relief!
        boolean pursuedChaseTrapBreakout = false;
        if (prevIntent == DivisionIntentType.HAUL_OUT_TO_VENT
                && !fightingRetirementVent
                && div.lastIntentChangeTime > 0f
                && (now - div.lastIntentChangeTime) >= 14.0f
                && div.avgFluxLevel < 0.78f
                && nearestEnemyDiv != null && nearestEnemyDiv.isCombatEffective()
                && nearestEnemyDiv.centroid != null && div.centroid != null
                && distance(div.centroid, nearestEnemyDiv.centroid) <= 1500f * CombatPhysicsProfile.getWeaponRangeScale(engine)) {
            for (ShipAPI m : div.getAliveMembers()) {
                if (m != null && m.isAlive() && !m.isHulk() && m.getFluxLevel() < 0.50f) {
                    pursuedChaseTrapBreakout = true;
                    break;
                }
            }
        }
        boolean stillRotating = prevIntent == DivisionIntentType.HAUL_OUT_TO_VENT
                && !pursuedChaseTrapBreakout
                && (minVentDwellActive
                || (!frontRankReadyToReengage
                && !winningLocalRelease
                && (div.avgFluxLevel >= div.commander.rotationFluxThreshold * DivisionTuning.haulHoldRotationMult[authIdx]
                || (div.avgFluxLevel >= DivisionTuning.haulHoldCordonAvgFlux
                && div.maxMemberFluxLevel >= DivisionTuning.haulHoldCordonMaxFlux
                && div.crossfireCordonIndex >= DivisionTuning.haulHoldCordonIndex)
                || (div.crossfireCordonIndex >= DivisionTuning.haulHoldDeepCordonIndex
                && div.avgFluxLevel >= DivisionTuning.haulHoldDeepCordonAvgFlux))));
        if ((!pursuedChaseTrapBreakout && isUnderHighFluxPressure(div, myGroup)) || stillRotating || fightingRetirementVent) {
            // Low-flux overmatch guard (Spec 01 C2-INV-34): if the division has low flux (< 28% avg and < 52% max)
            // outside a fleet-wide Fighting Retirement, shadow/open range via TRADE_SPACE_FOR_TIME instead of
            // oscillating into HAUL_OUT_TO_VENT; apply +6% exit hysteresis while already trading space so [0.28, 0.34)
            // transitions cleanly into HAUL_OUT_TO_VENT once ventDwellMinFlux (0.34) engages.
            float lowFluxAvgCeiling = (prevIntent == DivisionIntentType.TRADE_SPACE_FOR_TIME)
                    ? Math.min(0.36f, DivisionTuning.lowFluxGuardAvgFlux + 0.06f)
                    : DivisionTuning.lowFluxGuardAvgFlux;
            float lowFluxMaxCeiling = (prevIntent == DivisionIntentType.TRADE_SPACE_FOR_TIME)
                    ? Math.min(0.60f, DivisionTuning.lowFluxGuardMaxFlux + 0.06f)
                    : DivisionTuning.lowFluxGuardMaxFlux;
            if (!fightingRetirementVent
                    && !stillRotating
                    && div.avgFluxLevel < lowFluxAvgCeiling
                    && div.maxMemberFluxLevel < lowFluxMaxCeiling) {
                if (nearestEnemyDiv != null && nearestEnemyDiv.isCombatEffective()) {
                    div.targetEnemyDivision = nearestEnemyDiv;
                    BattlefieldFirepowerEvaluator.computeTradeSpaceForTimeOffset(
                            engine, div, nearestEnemyDiv, myGroup, div.spaceOffsetVector);
                    div.stationPoint.set(
                            div.centroid.x + div.spaceOffsetVector.x,
                            div.centroid.y + div.spaceOffsetVector.y);
                    if (prevIntent != DivisionIntentType.TRADE_SPACE_FOR_TIME) {
                        div.tradeSpaceStartTime = now;
                    }
                    String reason = String.format("TSF overmatch (%.2fx), shadowing at low flux (%.0f%%)",
                            div.localForceRatio, div.avgFluxLevel * 100f);
                    return commitIntent(engine, div, DivisionIntentType.TRADE_SPACE_FOR_TIME,
                            nearestEnemyDiv.displayName, reason, now);
                }
                return false;
            }
            DivisionState candidateFriend = (myGroup.mainEffortDivision != null && myGroup.mainEffortDivision != div)
                    ? myGroup.mainEffortDivision
                    : heavyFriendlyToScreen;
            DivisionState ventBehindFriend = null;
            // Inter-Division Mutual Cover: pick the nearest healthy, consenting friendly division to slide behind.
            // Preference: the OTC's designated line-pass coverer, then the nearest heavy/line division.
            DivisionState otcCoverer = myGroup.linePassCovererByDivisionId.get(div.id);
            if (otcCoverer != null
                    && otcCoverer.isAbleCombatEffective()
                    && otcCoverer != div
                    && otcCoverer.avgFluxLevel < 0.62f
                    && (div.archetype.isCarrierArchetype() || !otcCoverer.archetype.isCarrierArchetype())) {
                candidateFriend = otcCoverer;
            }
            boolean divIsHeavyLine = div.archetype != null && div.archetype.isHeavyLineArchetype();
            boolean divIsLightOrDd = div.archetype != null
                    && (div.archetype.isFrigateArchetype()
                    || div.archetype.isDestroyerArchetype()
                    || div.archetype.isLightSkirmisherArchetype())
                    && div.getLiveTsfPower() < 26f;
            boolean candIsLightOrDd = candidateFriend != null && candidateFriend.archetype != null
                    && (candidateFriend.archetype.isFrigateArchetype()
                    || candidateFriend.archetype.isDestroyerArchetype()
                    || candidateFriend.archetype.isLightSkirmisherArchetype());
            float divMaxAnvil = div.maxAnvilDurability > 100f ? div.maxAnvilDurability : div.maxEffectiveHp;
            float candLiveAnvil = candidateFriend != null
                    ? (candidateFriend.anvilDurability > 100f ? candidateFriend.anvilDurability : candidateFriend.totalEffectiveHp)
                    : 0f;
            boolean candTooLightForCover = candidateFriend != null
                    && ((candidateFriend.archetype != null && candidateFriend.archetype.isPhaseArchetype())
                    || (!divIsLightOrDd && (candIsLightOrDd || candLiveAnvil < 38000f))
                    || (divIsHeavyLine && candLiveAnvil < Math.min(85000f, divMaxAnvil * 0.55f))
                    || (!divIsHeavyLine && candLiveAnvil < divMaxAnvil * 0.50f));
            if (candidateFriend != null
                    && !candTooLightForCover
                    && candidateFriend.isAbleCombatEffective()
                    && candidateFriend.currentIntent != DivisionIntentType.HAUL_OUT_TO_VENT
                    && candidateFriend.currentIntent != DivisionIntentType.BREAK_OFF_AND_RETIRE
                    && (div.archetype.isCarrierArchetype() || !candidateFriend.archetype.isCarrierArchetype())) {
                // Verify that candidateFriend is within real mutual-cover reach (<= 2400u) AND that behindPos is neither
                // closer to the enemy nor sitting ACROSS an intervening local enemy flotilla (Spec 01 C2-INV-25: prevents
                // a detached flank division from routing its HAUL_OUT_TO_VENT station 6800u across enemy lines).
                float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
                float retreatDirY = OtcAI.getBattleGroupRetreatDirY(myGroup);
                Vector2f behindPos = new Vector2f(candidateFriend.centroid.x, candidateFriend.centroid.y + retreatDirY * 1100f * rScale);
                boolean anchorSafe = distance(div.centroid, candidateFriend.centroid) <= 2400f * rScale
                        && distance(div.centroid, behindPos) <= 2850f * rScale;
                if (anchorSafe && nearestEnemyDiv != null && nearestEnemyDiv.isCombatEffective()) {
                    Vector2f ePos = OtcAI.getVisibleCentroidForSide(engine, div.side, nearestEnemyDiv);
                    if (ePos != null) {
                        if (distance(behindPos, ePos) < Math.min(1150f * rScale, distance(div.centroid, ePos) + 150f * rScale)
                                || isVentCoverCorridorBlockedByEnemy(div.centroid, behindPos, ePos, nearestEnemyDiv.spreadRadius, rScale)) {
                            anchorSafe = false;
                        }
                    }
                }
                if (anchorSafe) {
                    ventBehindFriend = candidateFriend;
                }
            }

            // Item C & E: If there is NO covering friendly division (ventBehindFriend == null) and enemies are actively
            // shooting us in gun range, heavy line divisions (Cruisers/Battleships/Battlecarriers) step back bow-on via
            // Trade Space for Time instead of turning their unshielded stern for a 1,350u HAUL_OUT_TO_VENT sprint,
            // unless hull/flux is genuinely critical or encircled; whereas Frigate/Destroyer/Ramming divisions sprint clear!
            boolean isLightOrRamDiv = (div.archetype != null
                    && (div.archetype.isLightSkirmisherArchetype() || div.archetype.isDestroyerArchetype()))
                    || div.ramCapableMemberCount >= 1;
            boolean isCapitalAnvilDiv = div.isDurableLineAnvil()
                    && div.archetype != null
                    && (div.archetype.isBattleshipArchetype() || div.archetype.isBattlecarrierArchetype());
            boolean activelyCoveredLinePass = div.underCoverByFriend
                    && div.linePassActive
                    && now < div.linePassUntil;
            if (ventBehindFriend == null
                    && !activelyCoveredLinePass
                    && !isLightOrRamDiv
                    && !fightingRetirementVent
                    && div.crossfireCordonIndex < (isCapitalAnvilDiv ? 0.58f : 0.42f)
                    && (div.incomingInRangeFirepower > 35f || isCapitalAnvilDiv)
                    && div.avgHullLevel >= (isCapitalAnvilDiv ? 0.48f : 0.65f)
                    && div.avgFluxLevel < (isCapitalAnvilDiv ? 0.80f : div.commander.rotationFluxThreshold)
                    && div.maxMemberFluxLevel < (isCapitalAnvilDiv ? 0.88f : 0.86f)) {
                if (nearestEnemyDiv != null && nearestEnemyDiv.isCombatEffective()) {
                    div.targetEnemyDivision = nearestEnemyDiv;
                    BattlefieldFirepowerEvaluator.computeTradeSpaceForTimeOffset(
                            engine, div, nearestEnemyDiv, myGroup, div.spaceOffsetVector);
                    div.stationPoint.set(
                            div.centroid.x + div.spaceOffsetVector.x,
                            div.centroid.y + div.spaceOffsetVector.y);
                    if (prevIntent != DivisionIntentType.TRADE_SPACE_FOR_TIME) {
                        div.tradeSpaceStartTime = now;
                    }
                    String reason = String.format("offset (%.0f, %.0f), flux %.0f%%",
                            div.spaceOffsetVector.x, div.spaceOffsetVector.y, div.avgFluxLevel * 100f);
                    return commitIntent(engine, div, DivisionIntentType.TRADE_SPACE_FOR_TIME,
                            nearestEnemyDiv.displayName, reason, now);
                }
                return false;
            }

            if (nearestEnemyDiv != null && nearestEnemyDiv.isCombatEffective()) {
                div.targetEnemyDivision = nearestEnemyDiv;
            }
            div.targetFriendlyDivision = ventBehindFriend;
            div.coveringFriendDivision = ventBehindFriend;
            div.underCoverByFriend = (ventBehindFriend != null);
            div.linePassActive = (ventBehindFriend != null);
            if (ventBehindFriend != null) {
                ventBehindFriend.isCoveringFriend = true;
                div.linePassUntil = now + 10f;
            }
            String targetLabel;
            float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
            float retreatDirY = OtcAI.getBattleGroupRetreatDirY(myGroup);
            if (ventBehindFriend != null) {
                div.stationPoint.set(ventBehindFriend.centroid.x, ventBehindFriend.centroid.y + retreatDirY * 720f * rScale);
                targetLabel = ventBehindFriend.displayName;
            } else if (nearestEnemyDiv != null && nearestEnemyDiv.isCombatEffective()) {
                // Compute a clear high-speed Escape Vector 1,350u * rScale away from the enemy threat (blended toward the fleet's
                // safe corridor / rear) so faster divisions (e.g. Rambunctious DDs) sprint directly out of enemy gun range!
                Vector2f ePos = OtcAI.getVisibleCentroidForSide(engine, div.side, nearestEnemyDiv);
                float edx = div.centroid.x - ePos.x;
                float edy = div.centroid.y - ePos.y;
                float elen = (float) Math.sqrt(edx * edx + edy * edy);
                float escDirX = (elen > 1f) ? (edx / elen) : 0f;
                float escDirY = (elen > 1f) ? (edy / elen) : retreatDirY;
                float rearBiasY = retreatDirY * 0.35f;
                escDirY += rearBiasY;
                float nLen = (float) Math.sqrt(escDirX * escDirX + escDirY * escDirY);
                if (nLen > 0.01f) {
                    escDirX /= nLen;
                    escDirY /= nLen;
                }
                float escDist = 1350f * rScale;
                if (!isLightOrRamDiv
                        && (Math.abs(div.safeZonePoint.x) > 1f || Math.abs(div.safeZonePoint.y) > 1f)
                        && distance(div.safeZonePoint, ePos) > elen + 260f) {
                    BattlefieldFirepowerEvaluator.PointFirepowerEval szEval =
                            BattlefieldFirepowerEvaluator.evaluatePoint(engine, div.side, div.safeZonePoint, 180f);
                    if (szEval.effectiveDanger < 85f && szEval.cordonIndex < 0.25f) {
                        escDist = Math.max(680f * rScale, Math.min(940f * rScale, div.reliefRankDepth + 240f * rScale));
                    }
                }
                div.stationPoint.set(
                        div.centroid.x + escDirX * escDist,
                        div.centroid.y + escDirY * escDist);
                targetLabel = "safe extraction corridor";
            } else {
                div.stationPoint.set(myGroup.fleetSafeCorridorCenter.x != 0f || myGroup.fleetSafeCorridorCenter.y != 0f
                        ? myGroup.fleetSafeCorridorCenter
                        : myGroup.reserveStation);
                targetLabel = "the reserve station";
            }
            String reason = String.format("flux %.0f%%, local ratio %.2f", div.avgFluxLevel * 100f, div.localForceRatio);
            return commitIntent(engine, div, DivisionIntentType.HAUL_OUT_TO_VENT, targetLabel, reason, now);
        }

        // 3. Item E (Division-Level "Trade Space for Time" / "Tactical Retreat"):
        // When a non-carrier division is absorbing heavy enemy firepower at an unfavorable exchange ratio
        // (flux 44%..70%, incomingInRangeFirepower > inRangeFirepowerScore * 1.25), offset its space centroid
        // by (dx, dy) to step outside the enemy's short-range alpha envelope while keeping all guns firing!
        // In INTERCEPTION (pursuing a fleeing enemy), do not passively trade space unless flux is high (>= 0.65f);
        // in REARGUARD_ACTION (being pursued), readily trade space North toward the escape exit!
        boolean isPursuitInterception = (myGroup != null && myGroup.missionContext == DivisionModel.MissionContextType.INTERCEPTION);
        boolean isRearguardEscape = (myGroup != null && myGroup.missionContext == DivisionModel.MissionContextType.REARGUARD_ACTION);
        if (!div.archetype.isCarrierArchetype()
                && div.archetype != DivisionArchetype.SERVICE_GROUP
                && !isPursuitInterception
                && nearestEnemyDiv != null
                && nearestEnemyDiv.isCombatEffective()) {
            // Spec 01 C2-INV-34: Bridge the [0.28, 0.30) dead gap between lowFluxGuard and continuingTradeSpace with
            // a 3.0s minimum dwell (unless under direct player order, friendly exposed ahead, or collapsing enemy at
            // near-zero flux) and align the continuation floor smoothly below DivisionTuning.lowFluxGuardAvgFlux (0.14).
            float tradeSpaceElapsed = now - div.tradeSpaceStartTime;
            boolean withinTradeSpaceMinDwell = div.tradeSpaceStartTime > -50f
                    && tradeSpaceElapsed >= 0f
                    && tradeSpaceElapsed < 3.0f;
            float tradeSpaceContFluxFloor = isRearguardEscape
                    ? 0.12f
                    : Math.max(0.10f, Math.min(0.14f, DivisionTuning.lowFluxGuardAvgFlux * 0.50f));
            boolean enemyCollapsingLowFluxUnlock = div.avgFluxLevel < tradeSpaceContFluxFloor
                    && (nearestEnemyDiv.avgFluxLevel >= 0.58f
                    || nearestEnemyDiv.avgHullLevel < 0.48f
                    || nearestEnemyDiv.isUnableDivision);
            boolean continuingTradeSpace = prevIntent == DivisionIntentType.TRADE_SPACE_FOR_TIME
                    && tradeSpaceElapsed < (isRearguardEscape ? 8.5f : 5.5f)
                    && div.avgFluxLevel < div.commander.rotationFluxThreshold
                    && ((withinTradeSpaceMinDwell && !div.isUnderAnyPlayerCommandOrder() && !enemyCollapsingLowFluxUnlock)
                    || div.avgFluxLevel >= tradeSpaceContFluxFloor);
            // Division-level battle-sequence chaining: after 4.5s of trading space, if the enemy has overextended
            // (closing on us), our flux has dropped below 0.52, no friendly division is left behind, and a friendly
            // hammer division gives >= 1.28x combined trap superiority, escalate to a feigned retreat lure -> alpha strike!
            DivisionState seqHammer = (prevIntent == DivisionIntentType.TRADE_SPACE_FOR_TIME && !isRearguardEscape)
                    ? OtcBattlePlanner.findValidFeignedRetreatHammer(engine, myGroup, div, nearestEnemyDiv)
                    : null;
            boolean escalateToFeignedRetreat = prevIntent == DivisionIntentType.TRADE_SPACE_FOR_TIME
                    && !isRearguardEscape
                    && (now - div.tradeSpaceStartTime) >= 4.5f
                    && (div.getAliveMembers().size() >= 3 || div.getLiveTsfPower() >= 28f)
                    && div.avgFluxLevel >= 0.28f && div.avgFluxLevel < 0.52f
                    && seqHammer != null
                    && nearestEnemyDiv.closingSpeedToEnemy > 12f
                    && (now - div.lastFeignedRetreatEndTime) >= 20f;
            if (escalateToFeignedRetreat) {
                div.feignedRetreatStage = 1;
                div.feignedRetreatStartTime = now;
                div.fleetBattleSequenceStage = 2;
                div.targetEnemyDivision = nearestEnemyDiv;
                BattlefieldFirepowerEvaluator.computeFeignedRetreatBaitOffset(
                        engine, div, nearestEnemyDiv, seqHammer, myGroup, div.spaceOffsetVector);
                div.stationPoint.set(
                        div.centroid.x + div.spaceOffsetVector.x,
                        div.centroid.y + div.spaceOffsetVector.y);
                return commitIntent(engine, div, DivisionIntentType.FEIGNED_RETREAT,
                        nearestEnemyDiv.displayName, "battle-sequence: trade space -> feigned retreat", now);
            }
            boolean rankReliefHoldingFront = div.inDoubleLineRelief
                    && div.avgFluxLevel < 0.62f
                    && div.crossfireCordonIndex < 0.36f;
            boolean friendlyExposedAhead = !isRearguardEscape && OtcBattlePlanner.hasFriendlyDivisionLeftBehindOrExposed(
                    engine, myGroup, div, nearestEnemyDiv);
            boolean inKillZoneNow = div.currentDivisionZone == TacticalZoneType.KILL_ZONE;
            boolean startTradeSpace = !rankReliefHoldingFront
                    && !friendlyExposedAhead
                    && (now - div.lastTradeSpaceEndTime) >= (isRearguardEscape ? 4.0f : 7.0f)
                    && ((isRearguardEscape
                            && div.avgFluxLevel >= 0.25f
                            && div.avgFluxLevel < div.commander.rotationFluxThreshold
                            && (div.incomingInRangeFirepower > 20f || distance(div.centroid, OtcAI.getVisibleCentroidForSide(engine, div.side, nearestEnemyDiv)) <= 1650f))
                    || (div.avgFluxLevel >= (inKillZoneNow ? 0.44f : 0.52f)
                            && div.avgFluxLevel < div.commander.rotationFluxThreshold
                            && (div.incomingInRangeFirepower > 45f
                            || div.smoothedDangerScore > 115f
                            || div.incomingShortDotThreat > 55f
                            || div.incomingSustainedDotThreat > 52f
                            || inKillZoneNow)
                            && div.firepowerExchangeRatio < 0.72f
                            && (div.localForceRatio < 0.78f || inKillZoneNow || (div.netSpaceControl < -6f && div.friendlySpaceSupport < 4f))));
            if ((continuingTradeSpace && !friendlyExposedAhead) || startTradeSpace) {
                div.targetEnemyDivision = nearestEnemyDiv;
                BattlefieldFirepowerEvaluator.computeTradeSpaceForTimeOffset(
                        engine, div, nearestEnemyDiv, myGroup, div.spaceOffsetVector);
                div.stationPoint.set(
                        div.centroid.x + div.spaceOffsetVector.x,
                        div.centroid.y + div.spaceOffsetVector.y);
                if (prevIntent != DivisionIntentType.TRADE_SPACE_FOR_TIME) {
                    div.tradeSpaceStartTime = now;
                }
                String reason = String.format("offset (%.0f, %.0f), flux %.0f%%",
                        div.spaceOffsetVector.x, div.spaceOffsetVector.y, div.avgFluxLevel * 100f);
                return commitIntent(engine, div, DivisionIntentType.TRADE_SPACE_FOR_TIME,
                        nearestEnemyDiv.displayName, reason, now);
            } else if (prevIntent == DivisionIntentType.TRADE_SPACE_FOR_TIME) {
                div.lastTradeSpaceEndTime = now;
            }
        }
        return false;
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

    static DivisionState selectStickyStrikeCraftTargetDivision(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup,
            StrikeCraftMissionType scMission,
            DivisionState prevCarrierTarget,
            DivisionState nearestEnemyDiv,
            DivisionState endangeredFriendlyDiv) {
        List<DivisionState> allEffectiveEnemies = OtcAI.getEffectiveEnemyDivisions(engine, enemyGroup);
        DivisionState carrierTargetDiv = nearestEnemyDiv;
        int friendlyCarrierDivCount = 0;
        if (myGroup != null && myGroup.divisions != null) {
            for (DivisionState fd : myGroup.divisions) {
                if (fd != null && fd.isAbleCombatEffective() && hasDivisionStrikeCraftCapability(fd)) {
                    friendlyCarrierDivCount++;
                }
            }
        }
        boolean splitMultiDivTargets = !BattlefieldFirepowerEvaluator.isDivisionUnderConvergence(myGroup, div)
                && friendlyCarrierDivCount >= 2
                && scMission != StrikeCraftMissionType.ALPHA_STRIKE
                && div.voidstrikeSplitMode == PermanentDivisionManager.VoidstrikeSplitMode.SPLIT_TARGETS
                && allEffectiveEnemies.size() >= 2;
        if (splitMultiDivTargets && myGroup != null) {
            DivisionState distributed = pickDistributedStrikeCraftTargetDivision(
                    engine, div, myGroup, allEffectiveEnemies, prevCarrierTarget, nearestEnemyDiv);
            if (distributed != null) {
                carrierTargetDiv = distributed;
            }
        } else if (scMission == StrikeCraftMissionType.ALPHA_STRIKE
                && myGroup != null
                && myGroup.primaryThreatEnemyDivision != null
                && OtcAI.isDivisionVisibleToSide(engine, div.side, myGroup.primaryThreatEnemyDivision)
                && !hasHigherPriorityVoidstrikeBiasTarget(
                        engine, div.side, div, myGroup.primaryThreatEnemyDivision, allEffectiveEnemies)) {
            carrierTargetDiv = myGroup.primaryThreatEnemyDivision;
        } else if (scMission == StrikeCraftMissionType.COMBAT_SPACE_PATROL
                && endangeredFriendlyDiv != null) {
            DivisionState threatToFriend = findBestEnemyDivisionFor(engine, endangeredFriendlyDiv, myGroup, enemyGroup, false, prevCarrierTarget);
            if (threatToFriend != null) {
                carrierTargetDiv = threatToFriend;
            }
        }
        // Item C: Keep the strike-craft channel's target sticky while strike wings are marshaling or airborne on a run
        // (supporting maximum-range strikes across the entire map without arbitrary distance cutoffs!), unless the
        // current target is destroyed/combat-ineffective, screened behind a closer enemy division, or a closer/heavier
        // enemy division has entered the approach lane.
        if (prevCarrierTarget != null && prevCarrierTarget.isAbleCombatEffective()) {
            boolean visNow = OtcAI.isDivisionVisibleToSide(engine, div.side, prevCarrierTarget);
            boolean armedCommittedDownrange = !div.voidstrikeEgressActive
                    && VoidstrikeCoordinator.hasArmedStrikeCraftCommittedDownrange(div);
            boolean airborneWaveActive = !div.voidstrikeEgressActive
                    && (div.voidstrikeStage == 1
                    || div.voidstrikeStage == 2
                    || div.activeVoidstrikeSortieNumber > 0
                    || armedCommittedDownrange);
            if (visNow || airborneWaveActive) {
                Vector2f prevPos = OtcAI.getVisibleCentroidForSide(engine, div.side, prevCarrierTarget);
                float prevDist = distance(div.centroid, prevPos);
                boolean prevScreenedByCloserEnemy = isEnemyDivisionScreenedByCloserEnemy(
                        engine, div, prevCarrierTarget, allEffectiveEnemies);
                boolean prevIsLightSkirmisher = prevCarrierTarget.archetype != null
                        && prevCarrierTarget.archetype.isLightSkirmisherArchetype();
                boolean newIsHeavierLineTarget = carrierTargetDiv != null
                        && carrierTargetDiv != prevCarrierTarget
                        && carrierTargetDiv.archetype != null
                        && (carrierTargetDiv.archetype.isDestroyerArchetype()
                        || carrierTargetDiv.archetype.isHeavyLineArchetype()
                        || carrierTargetDiv.archetype.isCarrierArchetype());
                float newDist = (carrierTargetDiv != null)
                        ? distance(div.centroid, OtcAI.getVisibleCentroidForSide(engine, div.side, carrierTargetDiv))
                        : Float.MAX_VALUE;
                boolean prevIsTinyUnassignedContact = prevCarrierTarget.id != null
                        && prevCarrierTarget.id.startsWith("unassigned_enemy_contacts_")
                        && prevCarrierTarget.getAliveMembers().size() <= 1;
                boolean newIsTinyUnassignedContact = carrierTargetDiv != null
                        && carrierTargetDiv.id != null
                        && carrierTargetDiv.id.startsWith("unassigned_enemy_contacts_")
                        && carrierTargetDiv.getAliveMembers().size() <= 1;
                boolean lockCommittedWaveOnTarget = armedCommittedDownrange && !prevIsTinyUnassignedContact;
                int prevBiasTier = getVoidstrikeTargetBiasTier(engine, div.side, div, prevCarrierTarget);
                int newBiasTier = (carrierTargetDiv != null)
                        ? getVoidstrikeTargetBiasTier(engine, div.side, div, carrierTargetDiv)
                        : prevBiasTier;
                boolean newOutranksUnderBias = carrierTargetDiv != null
                        && carrierTargetDiv != prevCarrierTarget
                        && newBiasTier > prevBiasTier;
                boolean prevOutranksNewUnderBias = carrierTargetDiv != null
                        && carrierTargetDiv != prevCarrierTarget
                        && prevBiasTier > newBiasTier;
                if (prevOutranksNewUnderBias) {
                    prevScreenedByCloserEnemy = false;
                }
                float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
                boolean closerTargetIntervening = !lockCommittedWaveOnTarget
                        && carrierTargetDiv != null
                        && carrierTargetDiv != prevCarrierTarget
                        && !newIsTinyUnassignedContact
                        && !prevOutranksNewUnderBias
                        && (newOutranksUnderBias
                        || prevScreenedByCloserEnemy
                        || (!airborneWaveActive && newDist + 650f * rScale < prevDist)
                        || (airborneWaveActive && newDist + 1150f * rScale < prevDist && newIsHeavierLineTarget)
                        || ((prevIsLightSkirmisher || prevIsTinyUnassignedContact) && newIsHeavierLineTarget && newDist <= prevDist + 950f * rScale));
                boolean alreadyInTerminalEnvelope = VoidstrikeCoordinator.hasStrikeCraftInTerminalEnvelope(
                        div, prevCarrierTarget, 1250f * CombatPhysicsProfile.getMissileRangeScale(engine));
                boolean upgradeOffLightScout = prevIsLightSkirmisher
                        && prevCarrierTarget.getLiveTsfPower() < 18f
                        && newOutranksUnderBias
                        && !alreadyInTerminalEnvelope;
                if (upgradeOffLightScout) {
                    lockCommittedWaveOnTarget = false;
                }
                if (carrierTargetDiv == null || (airborneWaveActive && (!closerTargetIntervening || alreadyInTerminalEnvelope))) {
                    boolean emergencyCloseThreat = carrierTargetDiv != null
                            && carrierTargetDiv != prevCarrierTarget
                            && newDist <= 1050f * rScale
                            && div.localEnemyStrength >= 16f
                            && div.avgFluxLevel >= 0.55f;
                    if (!emergencyCloseThreat) {
                        carrierTargetDiv = prevCarrierTarget;
                    }
                } else if (!closerTargetIntervening) {
                    boolean alignBetweenWavesToSharedAlphaTarget = scMission == StrikeCraftMissionType.ALPHA_STRIKE
                            && carrierTargetDiv != null
                            && myGroup != null
                            && carrierTargetDiv == myGroup.primaryThreatEnemyDivision;
                    if (!alignBetweenWavesToSharedAlphaTarget && prevDist <= newDist + 1650f * rScale) {
                        carrierTargetDiv = prevCarrierTarget;
                    }
                }
            }
        }
        return carrierTargetDiv;
    }

    private static DivisionState pickDistributedStrikeCraftTargetDivision(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            List<DivisionState> allEffectiveEnemies,
            DivisionState prevCarrierTarget,
            DivisionState fallback) {
        if (div == null || myGroup == null || allEffectiveEnemies == null || allEffectiveEnemies.isEmpty()) {
            return fallback;
        }
        DivisionState best = null;
        float bestScore = -Float.MAX_VALUE;
        for (int i = 0; i < allEffectiveEnemies.size(); i++) {
            DivisionState cand = allEffectiveEnemies.get(i);
            if (cand == null || !cand.isAbleCombatEffective() || !OtcAI.isDivisionVisibleToSide(engine, div.side, cand)) {
                continue;
            }
            int assignedOtherCarrierDivs = 0;
            for (int j = 0; j < myGroup.divisions.size(); j++) {
                DivisionState peer = myGroup.divisions.get(j);
                if (peer == null || peer == div || !peer.isAbleCombatEffective() || !hasDivisionStrikeCraftCapability(peer)) {
                    continue;
                }
                if (peer.getEffectiveStrikeCraftTargetEnemyDivision() == cand) {
                    assignedOtherCarrierDivs++;
                }
            }
            Vector2f cPos = OtcAI.getVisibleCentroidForSide(engine, div.side, cand);
            float d = distance(div.centroid, cPos);
            int biasTier = getVoidstrikeTargetBiasTier(engine, div.side, div, cand);
            float eTsfc = Math.max(8f, OtcAI.getVisibleTsfPowerForSide(engine, div.side, cand));
            float saturationPenalty = assignedOtherCarrierDivs * Math.max(28f, 95f - eTsfc * 0.45f);
            float aaPenalty = Math.min(32f,
                    BattlefieldFirepowerEvaluator.evaluateEnemyDivisionAntiAirSaturation(engine, div.side, cand, div.centroid) * 0.11f);
            float stickyBonus = (cand == prevCarrierTarget) ? 24f : 0f;
            float score = biasTier * 55f + Math.min(85f, eTsfc * 0.70f) - d * 0.018f - saturationPenalty - aaPenalty + stickyBonus;
            if (score > bestScore) {
                bestScore = score;
                best = cand;
            }
        }
        return best != null ? best : fallback;
    }

    /**
     * Evaluates and updates the division's independent Strike Craft C2 channel ({@code currentStrikeCraftIntent},
     * {@code strikeCraftTargetEnemyDivision}, {@code strikeCraftTargetFriendlyDivision}) so surface divisions with
     * Converted Hangars and brawling Battlecarriers can run independent CAP, Sweep, Recon, or Voidstrike missions
     * without overriding their ships' hull maneuver orders.
     */
    static void evaluateDivisionStrikeCraftChannel(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup,
            float now) {
        if (div == null) return;
        if (!hasDivisionStrikeCraftCapability(div)) {
            div.currentStrikeCraftIntent = null;
            div.strikeCraftTargetEnemyDivision = null;
            div.strikeCraftTargetFriendlyDivision = null;
            return;
        }
        if (div.underDirectStrikeCraftOrder
                && div.directStrikeCraftTargetShip != null
                && div.directStrikeCraftTargetShip.isAlive()
                && !div.directStrikeCraftTargetShip.isHulk()
                && !(div.archetype != null && div.archetype.isCarrierArchetype())) {
            DivisionState orderedAirDiv = resolveEnemyDivisionContainingShip(
                    engine, div.side, enemyGroup, div.directStrikeCraftTargetShip);
            if (orderedAirDiv != null) {
                div.currentStrikeCraftIntent = DivisionIntentType.LAUNCH_DECKLOAD_STRIKE;
                div.strikeCraftTargetEnemyDivision = orderedAirDiv;
                div.strikeCraftTargetFriendlyDivision = null;
                return;
            }
        }
        DivisionMissionType hullMission = resolveActiveMission(div, now);
        StrikeCraftMissionType scMission = resolveActiveStrikeCraftMission(div, now);
        boolean hullIsCarrierStandoff = hullMission == DivisionMissionType.CARRIER_STANDOFF
                || (hullMission != null && hullMission.isCarrierMission);
        if (hullIsCarrierStandoff || scMission == StrikeCraftMissionType.MATCH_DIVISION) {
            div.currentStrikeCraftIntent = null;
            div.strikeCraftTargetEnemyDivision = null;
            div.strikeCraftTargetFriendlyDivision = null;
            return;
        }

        DivisionState prevScTarget = div.strikeCraftTargetEnemyDivision != null
                ? div.strikeCraftTargetEnemyDivision
                : div.targetEnemyDivision;
        boolean preferVoidstrikeBias = scMission == StrikeCraftMissionType.ALPHA_STRIKE
                || scMission == StrikeCraftMissionType.DECKLOAD_STRIKE
                || scMission == StrikeCraftMissionType.SEARCH_AND_DESTROY
                || scMission == StrikeCraftMissionType.CYCLIC_STRIKES;
        DivisionState nearestEnemyDiv = findBestEnemyDivisionFor(
                engine, div, myGroup, enemyGroup, preferVoidstrikeBias, prevScTarget);
        DivisionState endangeredFriendlyDiv = findEndangeredFriendlyDivision(div, myGroup);
        DivisionState heavyFriendlyToScreen = findHeavyFriendlyDivisionToScreen(div, myGroup);
        DivisionState scTargetDiv = selectStickyStrikeCraftTargetDivision(
                engine, div, myGroup, enemyGroup, scMission, prevScTarget, nearestEnemyDiv, endangeredFriendlyDiv);
        List<DivisionState> allEffectiveEnemies = OtcAI.getEffectiveEnemyDivisions(engine, enemyGroup);

        switch (scMission) {
            case HOLD_ON_DECK:
                div.currentStrikeCraftIntent = DivisionIntentType.HOLD_IN_RESERVE;
                div.strikeCraftTargetEnemyDivision = null;
                div.strikeCraftTargetFriendlyDivision = null;
                break;
            case COMBAT_SPACE_PATROL: {
                DivisionState prevCapFriendly = div.currentStrikeCraftIntent == DivisionIntentType.FLY_COMBAT_SPACE_PATROL
                        ? div.strikeCraftTargetFriendlyDivision
                        : null;
                DivisionState protectedFriendly = selectStickyCapProtectedDivision(
                        div, myGroup, prevCapFriendly, endangeredFriendlyDiv, heavyFriendlyToScreen, true, now);
                if (protectedFriendly == null) {
                    protectedFriendly = div;
                }
                div.currentStrikeCraftIntent = DivisionIntentType.FLY_COMBAT_SPACE_PATROL;
                div.strikeCraftTargetFriendlyDivision = protectedFriendly;
                div.strikeCraftTargetEnemyDivision = scTargetDiv;
                break;
            }
            case SPACE_SUPERIORITY:
                div.currentStrikeCraftIntent = DivisionIntentType.FLY_FIGHTER_SWEEP;
                div.strikeCraftTargetEnemyDivision = scTargetDiv;
                div.strikeCraftTargetFriendlyDivision = null;
                break;
            case ARMED_RECONNAISSANCE:
                div.currentStrikeCraftIntent = DivisionIntentType.FLY_ARMED_RECONNAISSANCE;
                div.strikeCraftTargetEnemyDivision = scTargetDiv;
                div.strikeCraftTargetFriendlyDivision = null;
                break;
            case SEARCH_AND_DESTROY:
                div.currentStrikeCraftIntent = DivisionIntentType.LAUNCH_SEARCH_AND_DESTROY;
                div.strikeCraftTargetEnemyDivision = scTargetDiv;
                div.strikeCraftTargetFriendlyDivision = null;
                break;
            case CYCLIC_STRIKES: {
                boolean holdForMainBody = shouldHoldCarrierDeckloadForMainBody(
                        engine, div, myGroup, allEffectiveEnemies, scTargetDiv, now);
                div.currentStrikeCraftIntent = holdForMainBody
                        ? DivisionIntentType.FLY_FIGHTER_SWEEP
                        : DivisionIntentType.FLY_CYCLIC_STRIKES;
                div.strikeCraftTargetEnemyDivision = scTargetDiv;
                div.strikeCraftTargetFriendlyDivision = null;
                break;
            }
            case DECKLOAD_STRIKE: {
                boolean holdForMainBody = shouldHoldCarrierDeckloadForMainBody(
                        engine, div, myGroup, allEffectiveEnemies, scTargetDiv, now);
                div.currentStrikeCraftIntent = holdForMainBody
                        ? DivisionIntentType.FLY_FIGHTER_SWEEP
                        : DivisionIntentType.LAUNCH_DECKLOAD_STRIKE;
                div.strikeCraftTargetEnemyDivision = scTargetDiv;
                div.strikeCraftTargetFriendlyDivision = null;
                break;
            }
            case ALPHA_STRIKE: {
                boolean otcMarshal = div.otcOrder != null
                        && div.otcOrder.isActive(now)
                        && div.otcOrder.type == OtcOrderType.MARSHAL;
                boolean holdForMainBody = !otcMarshal && shouldHoldCarrierDeckloadForMainBody(
                        engine, div, myGroup, allEffectiveEnemies, scTargetDiv, now);
                div.currentStrikeCraftIntent = otcMarshal
                        ? DivisionIntentType.MARSHAL_FOR_STRIKE
                        : (holdForMainBody ? DivisionIntentType.FLY_FIGHTER_SWEEP : DivisionIntentType.LAUNCH_ALPHA_STRIKE);
                div.strikeCraftTargetEnemyDivision = scTargetDiv;
                div.strikeCraftTargetFriendlyDivision = null;
                break;
            }
            case MATCH_DIVISION:
            default:
                div.currentStrikeCraftIntent = null;
                div.strikeCraftTargetEnemyDivision = null;
                div.strikeCraftTargetFriendlyDivision = null;
                break;
        }
    }

    /**
     * Returns true during the opening contact window ({@code now < 25s}) when {@code target} is a lone/small
     * light scout or auxiliary contact ({@code < 16 FP}, zero visible cruisers/capitals/carriers), is not
     * pressuring any friendly division at close range, and our fleet is large enough ({@code >= 45 FP}) with
     * most of the enemy fleet still unspotted behind Fog of War ({@code visEnemyFp < myFleetFp * 0.42f}).
     * Prevents multi-carrier Voidstrike groups from blowing Wave 1 on an opening Kite/Hound scout 6s before
     * the enemy cruiser/capital battleline enters sensor range, while never delaying small skirmish battles.
     */
    public static boolean isPrematureOpeningScoutStrikeTarget(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            List<DivisionState> visibleOrEffectiveEnemies,
            DivisionState target,
            float now) {
        if (myGroup == null || target == null || now >= 25.0f) return false;
        if (myGroup.missionContext == DivisionModel.MissionContextType.INTERCEPTION
                || myGroup.missionContext == DivisionModel.MissionContextType.REARGUARD_ACTION) {
            return false;
        }
        int mask = inspectVisibleEnemyDivisionHullMask(engine, myGroup.side, target);
        if ((mask & (1 | 2 | 4)) != 0) {
            return false;
        }
        float targetVisFp = OtcAI.getVisibleTsfPowerForSide(engine, myGroup.side, target);
        boolean isLightScout = (target.archetype != null && target.archetype.isLightSkirmisherArchetype())
                || target.archetype == DivisionArchetype.SERVICE_GROUP
                || targetVisFp < 16f;
        if (!isLightScout || targetVisFp >= 18f) {
            return false;
        }
        float myFleetFp = myGroup.friendlyIndependentTsf;
        Vector2f tPos = OtcAI.getVisibleCentroidForSide(engine, myGroup.side, target);
        float minDistToFriend = Float.MAX_VALUE;
        for (int i = 0, n = myGroup.divisions.size(); i < n; i++) {
            DivisionState f = myGroup.divisions.get(i);
            if (f == null || !f.isAbleCombatEffective()) continue;
            myFleetFp += f.getLiveTsfPower();
            if (tPos != null && f.centroid != null) {
                float d = distance(f.centroid, tPos);
                if (d < minDistToFriend) minDistToFriend = d;
            }
        }
        if (myFleetFp < 45f || minDistToFriend <= 1500f) {
            return false;
        }
        float totalVisEnemyFp = 0f;
        if (visibleOrEffectiveEnemies != null) {
            for (int i = 0, n = visibleOrEffectiveEnemies.size(); i < n; i++) {
                DivisionState e = visibleOrEffectiveEnemies.get(i);
                if (e == null || !e.isCombatEffective()) continue;
                if (!OtcAI.isDivisionVisibleToSide(engine, myGroup.side, e)) continue;
                int em = inspectVisibleEnemyDivisionHullMask(engine, myGroup.side, e);
                if ((em & (1 | 2 | 4)) != 0) {
                    return false;
                }
                totalVisEnemyFp += OtcAI.getVisibleTsfPowerForSide(engine, myGroup.side, e);
            }
        }
        return totalVisEnemyFp < myFleetFp * 0.42f;
    }

    static boolean shouldHoldCarrierDeckloadForMainBody(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            List<DivisionState> allEffectiveEnemies,
            DivisionState target,
            float now) {
        if (div == null || target == null || now >= 25.0f) return false;
        PermanentDivisionManager.VoidstrikeTargetingBias bias = div.voidstrikeTargetingBias != null
                ? div.voidstrikeTargetingBias
                : PermanentDivisionManager.VoidstrikeTargetingBias.CRUISERS_AND_CAPITALS;
        if (bias == PermanentDivisionManager.VoidstrikeTargetingBias.FREE_SELECTION) {
            return false;
        }
        if (!div.voidstrikeEgressActive
                && (div.voidstrikeStage == 2 || VoidstrikeCoordinator.hasArmedStrikeCraftCommittedDownrange(div))) {
            return false;
        }
        int totalBays = 0;
        for (ShipAPI m : div.getAliveMembers()) {
            if (m != null && m.getAllWings() != null) {
                totalBays += m.getAllWings().size();
            }
        }
        if (totalBays < 3) {
            return false;
        }
        Vector2f tPos = OtcAI.getVisibleCentroidForSide(engine, div.side, target);
        if (tPos != null && div.centroid != null && distance(div.centroid, tPos) <= 1850f) {
            return false;
        }
        return isPrematureOpeningScoutStrikeTarget(engine, myGroup, allEffectiveEnemies, target, now);
    }

    public static DivisionState selectStickyCapProtectedDivision(
            DivisionState div,
            BattleGroupState myGroup,
            DivisionState incumbent,
            DivisionState endangeredFriendlyDiv,
            DivisionState heavyFriendlyToScreen,
            boolean allowSelfFallback,
            float now) {
        DivisionState defaultAnchor = (heavyFriendlyToScreen != null)
                ? heavyFriendlyToScreen
                : (myGroup != null ? myGroup.mainEffortDivision : null);
        DivisionState freshPick = (endangeredFriendlyDiv != null) ? endangeredFriendlyDiv : defaultAnchor;
        if (freshPick == null && allowSelfFallback) {
            freshPick = div;
        }
        if (incumbent != null && incumbent != div && incumbent.isAbleCombatEffective()) {
            float distInc = distance(div.centroid, incumbent.centroid);
            if (distInc <= 4800f) {
                float heldFor = now - div.lastCapTargetSelectTime;
                boolean incumbentStillRelevant = (incumbent == freshPick)
                        || incumbent == defaultAnchor
                        || incumbent == (myGroup != null ? myGroup.mainEffortDivision : null)
                        || incumbent.localEnemyStrength >= 10f
                        || incumbent.archetype.isHeavyLineArchetype()
                        || incumbent.archetype.isCarrierArchetype();
                boolean criticalOverride = endangeredFriendlyDiv != null
                        && endangeredFriendlyDiv != incumbent
                        && endangeredFriendlyDiv.localForceRatio < 0.52f
                        && (endangeredFriendlyDiv.hasShipNeedingHelp || endangeredFriendlyDiv.avgFluxLevel >= 0.62f)
                        && (incumbent.localEnemyStrength < 8f || incumbent.localForceRatio >= 1.15f)
                        && heldFor >= 8.0f;
                if (incumbentStillRelevant && !criticalOverride && heldFor < 20.0f) {
                    return incumbent;
                }
            }
        }
        if (freshPick != incumbent) {
            div.lastCapTargetSelectTime = now;
        }
        return freshPick;
    }

    static boolean trySelectCarrierMissionIntent(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup,
            DivisionMissionType activeMission,
            String missionPhaseTag,
            DivisionState prevCarrierTarget,
            DivisionState prevFriendlyTarget,
            DivisionIntentType prevIntent,
            DivisionState nearestEnemyDiv,
            DivisionState endangeredFriendlyDiv,
            DivisionState heavyFriendlyToScreen,
            BattleObjectiveAPI uncapturedObj,
            float now) {

        StrikeCraftMissionType scMission = resolveActiveStrikeCraftMission(div, now);
        DivisionState carrierTargetDiv = selectStickyStrikeCraftTargetDivision(
                engine, div, myGroup, enemyGroup, scMission, prevCarrierTarget, nearestEnemyDiv, endangeredFriendlyDiv);

        String scLabel = (scMission != null && scMission != StrikeCraftMissionType.MATCH_DIVISION)
                ? scMission.shortName
                : activeMission.shortName;
        String baseReason = missionPhaseTag + scLabel;
        List<DivisionState> effectiveEnemies = null;
        switch (scMission) {
            case HOLD_ON_DECK: {
                String targetLabel = assignCarrierStandoffOrReserveStation(engine, div, myGroup, carrierTargetDiv);
                return commitIntent(engine, div, DivisionIntentType.HOLD_IN_RESERVE, targetLabel, baseReason, now);
            }
            case ARMED_RECONNAISSANCE: {
                div.targetEnemyDivision = carrierTargetDiv;
                String targetLabel;
                if (carrierTargetDiv != null) {
                    OtcAI.computeMainBodyCarrierStation(engine, div, myGroup, carrierTargetDiv, div.stationPoint);
                    targetLabel = carrierTargetDiv.displayName;
                } else if (uncapturedObj != null) {
                    div.targetObjective = uncapturedObj;
                    OtcAI.computeMainBodyCarrierStation(engine, div, myGroup, null, div.stationPoint);
                    targetLabel = uncapturedObj.getDisplayName();
                } else {
                    OtcAI.computeMainBodyCarrierStation(engine, div, myGroup, null, div.stationPoint);
                    targetLabel = "the main body";
                }
                return commitIntent(engine, div, DivisionIntentType.FLY_ARMED_RECONNAISSANCE, targetLabel, baseReason, now);
            }
            case SEARCH_AND_DESTROY: {
                String targetLabel = assignCarrierStandoffOrReserveStation(engine, div, myGroup, carrierTargetDiv);
                if (carrierTargetDiv == null) {
                    targetLabel = div.side == 0 ? "enemy center-north" : "enemy approach axis";
                }
                return commitIntent(engine, div, DivisionIntentType.LAUNCH_SEARCH_AND_DESTROY, targetLabel, baseReason, now);
            }
            case SPACE_SUPERIORITY: {
                String targetLabel = assignCarrierStandoffOrReserveStation(engine, div, myGroup, carrierTargetDiv);
                return commitIntent(engine, div, DivisionIntentType.FLY_FIGHTER_SWEEP, targetLabel, baseReason, now);
            }
            case COMBAT_SPACE_PATROL: {
                DivisionState prevCapFriendly = (prevIntent == DivisionIntentType.FLY_COMBAT_SPACE_PATROL)
                        ? prevFriendlyTarget
                        : null;
                DivisionState protectedFriendly = selectStickyCapProtectedDivision(
                        div, myGroup, prevCapFriendly, endangeredFriendlyDiv, heavyFriendlyToScreen, false, now);
                div.targetFriendlyDivision = protectedFriendly;
                div.targetEnemyDivision = carrierTargetDiv;
                String targetLabel;
                if (protectedFriendly != null && protectedFriendly != div) {
                    computePatrolStation(div, protectedFriendly, div.stationPoint);
                    targetLabel = protectedFriendly.displayName;
                } else if (carrierTargetDiv != null) {
                    OtcAI.computeMainBodyCarrierStation(engine, div, myGroup, carrierTargetDiv, div.stationPoint);
                    targetLabel = carrierTargetDiv.displayName;
                } else {
                    OtcAI.computeMainBodyCarrierStation(engine, div, myGroup, null, div.stationPoint);
                    targetLabel = "the battle line";
                }
                return commitIntent(engine, div, DivisionIntentType.FLY_COMBAT_SPACE_PATROL, targetLabel, baseReason, now);
            }
            case CYCLIC_STRIKES:
            case MATCH_DIVISION: {
                String targetLabel = assignCarrierStandoffOrReserveStation(engine, div, myGroup, carrierTargetDiv);
                effectiveEnemies = OtcAI.getEffectiveEnemyDivisions(engine, enemyGroup);
                if (carrierTargetDiv != null && shouldHoldCarrierDeckloadForMainBody(
                        engine, div, myGroup, effectiveEnemies, carrierTargetDiv, now)) {
                    return commitIntent(engine, div, DivisionIntentType.FLY_FIGHTER_SWEEP, targetLabel,
                            baseReason + " (holding strike wave for main body)", now);
                }
                return commitIntent(engine, div, DivisionIntentType.FLY_CYCLIC_STRIKES, targetLabel, baseReason, now);
            }
            case DECKLOAD_STRIKE: {
                String targetLabel = assignCarrierStandoffOrReserveStation(engine, div, myGroup, carrierTargetDiv);
                if (carrierTargetDiv == null) {
                    targetLabel = div.side == 0 ? "enemy center-north" : "enemy approach axis";
                    return commitIntent(engine, div, DivisionIntentType.LAUNCH_DECKLOAD_STRIKE, targetLabel, baseReason, now);
                }
                effectiveEnemies = OtcAI.getEffectiveEnemyDivisions(engine, enemyGroup);
                if (shouldHoldCarrierDeckloadForMainBody(
                        engine, div, myGroup, effectiveEnemies, carrierTargetDiv, now)) {
                    return commitIntent(engine, div, DivisionIntentType.FLY_FIGHTER_SWEEP, targetLabel,
                            baseReason + " (holding strike wave for main body)", now);
                }
                return commitIntent(engine, div, DivisionIntentType.LAUNCH_DECKLOAD_STRIKE, targetLabel, baseReason, now);
            }
            case ALPHA_STRIKE: {
                String targetLabel = assignCarrierStandoffOrReserveStation(engine, div, myGroup, carrierTargetDiv);
                if (carrierTargetDiv == null) {
                    targetLabel = div.side == 0 ? "enemy center-north" : "enemy approach axis";
                    return commitIntent(engine, div, DivisionIntentType.LAUNCH_ALPHA_STRIKE, targetLabel, baseReason, now);
                }
                effectiveEnemies = OtcAI.getEffectiveEnemyDivisions(engine, enemyGroup);
                if (shouldHoldCarrierDeckloadForMainBody(
                        engine, div, myGroup, effectiveEnemies, carrierTargetDiv, now)) {
                    return commitIntent(engine, div, DivisionIntentType.FLY_FIGHTER_SWEEP, targetLabel,
                            baseReason + " (holding strike wave for main body)", now);
                }
                String syncPartner = (myGroup.mainEffortDivision != null && myGroup.mainEffortDivision != div)
                        ? (" with \"" + myGroup.mainEffortDivision.displayName + "\"")
                        : "";
                return commitIntent(engine, div, DivisionIntentType.LAUNCH_ALPHA_STRIKE, targetLabel, baseReason + syncPartner, now);
            }
            default:
                return false;
        }
    }

    private static int resolveZoneFrontShipCount(DivisionState div, int aliveCount) {
        if (div != null && div.engagementZoneShipCount > 0) {
            return Math.min(aliveCount, div.engagementZoneShipCount);
        }
        int relief = (div != null) ? Math.max(0, div.safeZoneShipCount) : 0;
        return Math.max(1, aliveCount - relief);
    }

    static boolean trySelectCombatMissionIntent(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup,
            DivisionMissionType activeMission,
            String missionPhaseTag,
            DivisionIntentType prevIntent,
            DivisionState nearestEnemyDiv,
            DivisionState missileTargetEnemyDiv,
            DivisionState heavyFriendlyToScreen,
            float distToVisibleEnemy,
            float distToMissileTarget,
            boolean strikeCooldownElapsed,
            boolean soloStrikeAllowed,
            boolean martyrdom,
            float now) {

        boolean inMissileStrike = (prevIntent == DivisionIntentType.HARASSING_MISSILE_ATTACK
                || prevIntent == DivisionIntentType.TOT_MISSILE_STRIKE
                || prevIntent == DivisionIntentType.TOT_ALPHA_STRIKE);
        boolean inFlankManeuver = (prevIntent == DivisionIntentType.WORK_FLANK);

        if (activeMission == DivisionMissionType.TOT_ALPHA_STRIKE && nearestEnemyDiv != null) {
            DivisionState alphaTarget = (missileTargetEnemyDiv != null && distToMissileTarget <= 4400f)
                    ? missileTargetEnemyDiv
                    : nearestEnemyDiv;
            boolean targetCollapsing = alphaTarget.avgFluxLevel >= 0.62f || alphaTarget.avgHullLevel < 0.52f
                    || (myGroup != null && myGroup.fleetFeignedRetreatStage == 2);
            boolean prefersStandoffSalvo = div.archetype.isMissileArchetype()
                    || div.primaryMissileLoadoutRatio >= 0.55f;
            if (prefersStandoffSalvo
                    && div.hasMissileStrikeCapability
                    && div.usableStrikeAmmoCount > 0
                    && strikeCooldownElapsed
                    && div.avgFluxLevel < 0.56f
                    && (!targetCollapsing || alphaTarget.avgFluxLevel < 0.42f
                    || div.archetype == DivisionArchetype.MISSILE_PHASE_DIVISION
                    || div.primaryMissileLoadoutRatio >= 0.55f)) {
                Vector2f visTargetPos = OtcAI.getVisibleCentroidForSide(engine, div.side, alphaTarget);
                div.targetEnemyDivision = alphaTarget;
                div.stationPoint.set(visTargetPos);
                if (prevIntent != DivisionIntentType.TOT_MISSILE_STRIKE) {
                    div.strikeCommittedTimestamp = now;
                }
                String reason = missionPhaseTag + "ToT Missile Strike (standoff salvo)";
                return commitIntent(engine, div, DivisionIntentType.TOT_MISSILE_STRIKE,
                        alphaTarget.displayName, reason, now);
            }
            // Spec 01 C2-INV-36: the strike window is this division's own TSFC exchange on a run (enemy fire already
            // committed against our other divisions does not count against it), not overwhelming local odds.
            float xRun = BattlefieldFirepowerEvaluator.evaluateMarginalExchange(engine, div, alphaTarget, myGroup, true);
            boolean exchangeWindow = now >= 6f && xRun >= 0.85f;
            boolean overmatchWindow = now >= 18f && div.localForceRatio >= 1.15f && div.localEnemyStrength >= 12f;
            Vector2f alphaPos = OtcAI.getVisibleCentroidForSide(engine, div.side, alphaTarget);
            boolean onRun = prevIntent == DivisionIntentType.TOT_ALPHA_STRIKE;
            if (onRun && div.centroid != null && alphaPos != null
                    && distance(div.centroid, alphaPos)
                    <= BattlefieldFirepowerEvaluator.resolveEffectiveDivisionStrikeRange(engine, div, alphaTarget) + 250f) {
                if (div.strikeRunContactSince < 0f) div.strikeRunContactSince = now;
            } else if (!onRun) {
                div.strikeRunContactSince = -1f;
            }
            // In-and-out: a run in contact for 14 s (target not collapsing), or fluxed out, ends; the cooldown starts.
            boolean runSpent = onRun && !targetCollapsing
                    && ((div.strikeRunContactSince >= 0f && now - div.strikeRunContactSince >= 14f)
                    || div.avgFluxLevel >= 0.48f);
            if (runSpent) {
                div.lastBreakOffTimestamp = now;
                div.strikeRunContactSince = -1f;
                strikeCooldownElapsed = false;
            }
            div.strikeRunExchange = xRun;
            if (strikeCooldownElapsed && div.avgFluxLevel < 0.48f
                    && (targetCollapsing || exchangeWindow || overmatchWindow)) {
                div.targetEnemyDivision = alphaTarget;
                div.stationPoint.set(alphaPos);
                if (prevIntent != DivisionIntentType.TOT_ALPHA_STRIKE) {
                    div.strikeCommittedTimestamp = now;
                    if (myGroup != null) {
                        myGroup.strikeRunsLaunched++;
                        if (!targetCollapsing && !overmatchWindow) myGroup.strikeRunsByExchange++;
                    }
                }
                String reason = missionPhaseTag + activeMission.shortName + " (all guns & torpedoes"
                        + ((exchangeWindow && !targetCollapsing && !overmatchWindow)
                                ? String.format(java.util.Locale.ROOT, ", exchange %.2fx", xRun)
                                : "") + ")";
                return commitIntent(engine, div, DivisionIntentType.TOT_ALPHA_STRIKE,
                        alphaTarget.displayName, reason, now);
            } else {
                // Between runs (cooldown) or without a window, hold standoff outside enemy gun range
                div.targetEnemyDivision = alphaTarget;
                DivisionFormationNavigator.computeStandoffStation(engine, div, alphaTarget, div.stationPoint);
                String waitReason = (strikeCooldownElapsed && div.avgFluxLevel < 0.48f)
                        ? String.format(java.util.Locale.ROOT, "awaiting strike window (exchange %.2fx)", xRun)
                        : "re-forming after ToT Alpha Strike";
                return commitIntent(engine, div, DivisionIntentType.CLOSE_AND_ENGAGE,
                        alphaTarget.displayName, missionPhaseTag + waitReason, now);
            }
        }

        if (activeMission == DivisionMissionType.SCREEN && heavyFriendlyToScreen != null) {
            div.targetFriendlyDivision = heavyFriendlyToScreen;
            div.targetEnemyDivision = resolveEnemyDivisionContainingShip(
                    heavyFriendlyToScreen.rearInfiltratorEnemyShip, enemyGroup, nearestEnemyDiv);
            DivisionFormationNavigator.computeScreeningStation(
                    engine, div, heavyFriendlyToScreen, div.targetEnemyDivision, div.stationPoint, div.side);
            return commitIntent(engine, div, DivisionIntentType.TAKE_SCREENING_STATION,
                    heavyFriendlyToScreen.displayName, missionPhaseTag + activeMission.shortName, now);
        }

        // Anti-Blink Rear-Guard & Adrift Heavy-Line Rescue Diversion (Spec 01 C2-INV-17):
        // When a nearby friendly heavy/cruiser line division suffers rear-engine blink infiltration or an adrift
        // flamed-out hull and currently has no screening division, nearby light screening divisions (Frigates/Destroyers)
        // that are not pinned in heavy close combat peel back to clear the heavy division's exposed stern!
        if (!martyrdom
                && div.isScreenCapable
                && div.archetype != null
                && !div.archetype.isHeavyLineArchetype()
                && !div.archetype.isCarrierArchetype()
                && !div.archetype.isMissileArchetype()
                && div.avgFluxLevel < 0.52f
                && heavyFriendlyToScreen != null
                && (heavyFriendlyToScreen.hasAdriftMember || heavyFriendlyToScreen.hasRearBlinkOrFlankInfiltration)) {
            float rScale = Math.max(1.0f, CombatPhysicsProfile.getWeaponRangeScale(engine));
            float distToHeavy = distance(div.centroid, heavyFriendlyToScreen.centroid);
            if (distToHeavy <= 2500f * rScale
                    && (div.localEnemyStrength < 14f || distToHeavy <= 1450f * rScale)) {
                div.targetFriendlyDivision = heavyFriendlyToScreen;
                div.targetEnemyDivision = resolveEnemyDivisionContainingShip(
                        heavyFriendlyToScreen.rearInfiltratorEnemyShip, enemyGroup, nearestEnemyDiv);
                DivisionFormationNavigator.computeScreeningStation(
                        engine, div, heavyFriendlyToScreen, div.targetEnemyDivision, div.stationPoint, div.side);
                String rescueReason = heavyFriendlyToScreen.hasAdriftMember
                        ? (missionPhaseTag + "adrift line-hull rescue screen")
                        : (missionPhaseTag + "anti-blink rear-guard screen");
                return commitIntent(engine, div, DivisionIntentType.TAKE_SCREENING_STATION,
                        heavyFriendlyToScreen.displayName, rescueReason, now);
            }
        }

        if (activeMission == DivisionMissionType.ENVELOPMENT && nearestEnemyDiv != null) {
            boolean holdOperationalStandoffOrCellGunline = myGroup != null
                    && myGroup.authority != null
                    && myGroup.authority.allowsPositioning()
                    && (div.wolfpackLureRole
                            || div.isRefusedWingScreen
                            || (myGroup.activeOperationalGeometry == DivisionModel.OtcOperationalGeometry.CONVERGENT_WOLFPACKS
                                    && div.wolfpackCellIndex >= 0
                                    && !div.isFastFlanker));
            if (holdOperationalStandoffOrCellGunline) {
                div.targetEnemyDivision = nearestEnemyDiv;
                BattlefieldFirepowerEvaluator.updateDivisionStrikeRangeAndZoneRegime(
                        engine,
                        div,
                        div.getAliveMembers(),
                        div.getAliveMembers().size(),
                        resolveZoneFrontShipCount(div, div.getAliveMembers().size()),
                        div.safeZoneShipCount,
                        div.crossfireCordonIndex >= 0.45f && div.localEnemyStrength >= 10f);
                DivisionFormationNavigator.computeStandoffStation(engine, div, nearestEnemyDiv, myGroup, div.stationPoint);
                String cellOrScreenReason = div.wolfpackLureRole
                        ? ("OTC: Action Group " + (div.wolfpackCellIndex + 1) + " lure-and-kite")
                        : (div.isRefusedWingScreen
                                ? "OTC: refused flank screen"
                                : ("OTC: Action Group " + (div.wolfpackCellIndex + 1) + " crossfire gunline"));
                return commitIntent(engine, div, DivisionIntentType.CLOSE_AND_ENGAGE,
                        nearestEnemyDiv.displayName, cellOrScreenReason, now);
            }
            if (div.archetype != null
                    && div.archetype.isFrigateArchetype()
                    && div.localForceRatio < 0.68f
                    && div.localEnemyStrength >= 16f
                    && shouldStandOffDueToTsfOvermatch(engine, div, nearestEnemyDiv, myGroup, now)) {
                return applyTsfOvermatchResponse(
                        engine, div, nearestEnemyDiv, myGroup, prevIntent, strikeCooldownElapsed, missionPhaseTag, now);
            }
            float missileStrikeHorizon = 4600f * Math.max(1.0f, CombatPhysicsProfile.getWeaponRangeScale(engine) * 0.85f);
            if (strikeCooldownElapsed
                    && soloStrikeAllowed
                    && div.hasMissileStrikeCapability
                    && div.usableStrikeAmmoCount > 0
                    && div.avgFluxLevel < 0.55f
                    && missileTargetEnemyDiv != null
                    && distToMissileTarget <= missileStrikeHorizon) {
                Vector2f visTargetPos = OtcAI.getVisibleCentroidForSide(engine, div.side, missileTargetEnemyDiv);
                div.targetEnemyDivision = missileTargetEnemyDiv;
                div.stationPoint.set(visTargetPos);
                if (!inMissileStrike) {
                    div.strikeCommittedTimestamp = now;
                }
                String reason = String.format("%s%s (%d salvos)", missionPhaseTag, activeMission.shortName, div.usableStrikeAmmoCount);
                return commitIntent(engine, div, DivisionIntentType.HARASSING_MISSILE_ATTACK,
                        missileTargetEnemyDiv.displayName, reason, now);
            }
            if (strikeCooldownElapsed && div.avgFluxLevel < 0.58f) {
                div.targetEnemyDivision = nearestEnemyDiv;
                BattlefieldFirepowerEvaluator.updateDivisionStrikeRangeAndZoneRegime(
                        engine,
                        div,
                        div.getAliveMembers(),
                        div.getAliveMembers().size(),
                        resolveZoneFrontShipCount(div, div.getAliveMembers().size()),
                        div.safeZoneShipCount,
                        div.crossfireCordonIndex >= 0.45f && div.localEnemyStrength >= 10f);
                Vector2f visEnvPos = OtcAI.getVisibleCentroidForSide(engine, div.side, nearestEnemyDiv);
                if (div.activeZoneRegime == DivisionModel.DivisionZoneRegime.STRIKE_ENVELOP
                        && div.strikeTimeAdvantageScore >= 0.08f
                        && div.effectiveHpRatio >= 0.60f
                        && distToVisibleEnemy <= 2300f
                        && nearestEnemyDiv.enemyFeignedRetreatSuspicion < 0.60f
                        && BattlefieldFirepowerEvaluator.isPursuitIntoEnemySpacePermissible(
                                engine, div, myGroup, div.flagship, visEnvPos, null, nearestEnemyDiv, false)) {
                    div.stationPoint.set(visEnvPos);
                    if (prevIntent != DivisionIntentType.TOT_ALPHA_STRIKE) {
                        div.strikeCommittedTimestamp = now;
                    }
                    String envReason = String.format("%senveloping in Strike zone (adv +%.2f)",
                            missionPhaseTag, div.strikeTimeAdvantageScore);
                    return commitIntent(engine, div, DivisionIntentType.TOT_ALPHA_STRIKE,
                            nearestEnemyDiv.displayName, envReason, now);
                }
                // Do not send fast flankers (Shrike/Sunder/Vanguard/Eradicator) solo behind an unfixed enemy fleet
                // before our main battleline makes contact — advance with the fleet in CLOSE_AND_ENGAGE until contact develops!
                boolean hasUnengagedMainLine = myGroup != null
                        && !myGroup.mainBodyContactDeveloped
                        && myGroup.divisions.size() >= 3
                        && myGroup.mainEffortDivision != null
                        && myGroup.mainEffortDivision != div
                        && myGroup.mainEffortDivision.isCombatEffective()
                        && (div.otcOrder == null || !div.otcOrder.isActive(now) || div.otcOrder.type != DivisionModel.OtcOrderType.FLANK)
                        && div.localForceRatio < 1.35f;
                if (hasUnengagedMainLine) {
                    DivisionFormationNavigator.computeStandoffStation(engine, div, nearestEnemyDiv, myGroup, div.stationPoint);
                    return commitIntent(engine, div, DivisionIntentType.CLOSE_AND_ENGAGE,
                            nearestEnemyDiv.displayName, missionPhaseTag + "closing with main line before flanking", now);
                }
                DivisionFormationNavigator.computeFlankStation(engine, div, nearestEnemyDiv, div.stationPoint, myGroup);
                if (!inFlankManeuver) {
                    div.strikeCommittedTimestamp = now;
                }
                String reason = missionPhaseTag + activeMission.shortName + flankSideTag(div, nearestEnemyDiv, myGroup);
                return commitIntent(engine, div, DivisionIntentType.WORK_FLANK,
                        nearestEnemyDiv.displayName, reason, now);
            }
        }

        if ((activeMission == DivisionMissionType.STANDOFF_ENGAGEMENT
                || activeMission == DivisionMissionType.SCOUTING)
                && nearestEnemyDiv != null) {
            div.targetEnemyDivision = nearestEnemyDiv;
            BattlefieldFirepowerEvaluator.updateDivisionStrikeRangeAndZoneRegime(
                    engine,
                    div,
                    div.getAliveMembers(),
                    div.getAliveMembers().size(),
                    Math.max(1, div.engagementZoneShipCount),
                    div.safeZoneShipCount,
                    div.crossfireCordonIndex >= 0.45f && div.localEnemyStrength >= 10f);
            DivisionFormationNavigator.computeStandoffStation(engine, div, nearestEnemyDiv, myGroup, div.stationPoint);
            String reason = String.format("%s%s (standoff range %.0fu)", missionPhaseTag, activeMission.shortName, div.standoffRange);
            return commitIntent(engine, div, DivisionIntentType.CLOSE_AND_ENGAGE,
                    nearestEnemyDiv.displayName, reason, now);
        }

        if (martyrdom && nearestEnemyDiv != null) {
            Vector2f visEnemyPos = OtcAI.getVisibleCentroidForSide(engine, div.side, nearestEnemyDiv);
            div.targetEnemyDivision = nearestEnemyDiv;
            div.stationPoint.set(visEnemyPos);
            return commitIntent(engine, div, DivisionIntentType.PRESS_HOME,
                    nearestEnemyDiv.displayName, missionPhaseTag + "Martyrdom", now);
        }

        if (activeMission == DivisionMissionType.CLOSE_ACTION && nearestEnemyDiv != null) {
            Vector2f visEnemyPos = OtcAI.getVisibleCentroidForSide(engine, div.side, nearestEnemyDiv);
            div.targetEnemyDivision = nearestEnemyDiv;
            BattlefieldFirepowerEvaluator.updateDivisionStrikeRangeAndZoneRegime(
                    engine,
                    div,
                    div.getAliveMembers(),
                    div.getAliveMembers().size(),
                    Math.max(1, div.engagementZoneShipCount),
                    div.safeZoneShipCount,
                    div.crossfireCordonIndex >= 0.45f && div.localEnemyStrength >= 10f);
            boolean explicitLanceRamDivision = div.shipSkillCoordination == PermanentDivisionManager.ShipSkillCoordinationMode.SYNCHRONIZED
                    && div.ramCapableMemberCount >= 1
                    && div.ramCapableMemberCount * 2 >= Math.max(1, div.getAliveMembers().size())
                    && (div.doctrinalSetpieceAttack == DivisionSetpieceAttack.LANCE_CHARGE
                    || div.activeSetpieceAttack == DivisionSetpieceAttack.LANCE_CHARGE)
                    && (div.readySkillMemberRatio >= 0.50f || div.hasActiveLinearSkillBurn);
            if (explicitLanceRamDivision && div.avgFluxLevel < 0.62f && distToVisibleEnemy <= 2450f) {
                div.stationPoint.set(visEnemyPos);
                return commitIntent(engine, div, DivisionIntentType.PRESS_HOME,
                        nearestEnemyDiv.displayName, missionPhaseTag + "Synchronized Ram Charge", now);
            }
            if (div.activeZoneRegime == DivisionModel.DivisionZoneRegime.STRIKE_ENVELOP
                    && div.strikeTimeAdvantageScore >= 0.08f
                    && div.effectiveHpRatio >= 0.60f
                    && distToVisibleEnemy <= 2300f
                    && nearestEnemyDiv.enemyFeignedRetreatSuspicion < 0.60f
                    && BattlefieldFirepowerEvaluator.isPursuitIntoEnemySpacePermissible(
                            engine, div, myGroup, div.flagship, visEnemyPos, null, nearestEnemyDiv, false)) {
                div.stationPoint.set(visEnemyPos);
                if (prevIntent != DivisionIntentType.TOT_ALPHA_STRIKE) {
                    div.strikeCommittedTimestamp = now;
                }
                String envReason = String.format("%senveloping in Strike zone (adv +%.2f)",
                        missionPhaseTag, div.strikeTimeAdvantageScore);
                return commitIntent(engine, div, DivisionIntentType.TOT_ALPHA_STRIKE,
                        nearestEnemyDiv.displayName, envReason, now);
            }
            boolean fragileFrigate = div.archetype != null && div.archetype.isFrigateArchetype();
            boolean isLightOrDestroyer = fragileFrigate
                    || (div.archetype != null && div.archetype.isDestroyerArchetype());
            // T-S-F-C interplay: if a fast Destroyer/Frigate division faces a slower enemy Strongpoint that outmatches
            // its frontal EHP (Space disadvantage, Time advantage), use Time superiority to outflank (WORK_FLANK)
            // into the enemy's lateral/stern blind spot BEFORE falling back to passive standoff!
            boolean enemyOutmatchesEhp = div.localForceRatio < 0.85f
                    || (nearestEnemyDiv.totalEffectiveHp > div.totalEffectiveHp * 1.38f);
            float bearToNearestEnemy = CombatPhysicsProfile.fastAtan2Deg(
                    visEnemyPos.y - div.centroid.y, visEnemyPos.x - div.centroid.x);
            float ownDirTimeR = BattlefieldFirepowerEvaluator.getDirectionalTimeRadius(div, bearToNearestEnemy);
            float enemyDirTimeR = BattlefieldFirepowerEvaluator.getDirectionalTimeRadius(
                    nearestEnemyDiv, BattlefieldFirepowerEvaluator.normalizeAngle360(bearToNearestEnemy + 180f));
            boolean dirTimeUnpinched = !div.directionalTimeInitialized
                    || !nearestEnemyDiv.directionalTimeInitialized
                    || ownDirTimeR > enemyDirTimeR * 1.05f;
            boolean hasTimeAdvantage = div.weightedTimeSpeed > Math.max(40f, nearestEnemyDiv.weightedTimeSpeed * 1.08f)
                    && dirTimeUnpinched;
            if (fragileFrigate && shouldStandOffDueToTsfOvermatch(engine, div, nearestEnemyDiv, myGroup, now)) {
                return applyTsfOvermatchResponse(engine, div, nearestEnemyDiv, myGroup, prevIntent, strikeCooldownElapsed, missionPhaseTag, now);
            }
            if (isLightOrDestroyer
                    && !BattlefieldFirepowerEvaluator.isStationBastionDivision(nearestEnemyDiv)
                    && enemyOutmatchesEhp
                    && hasTimeAdvantage
                    && div.avgFluxLevel < 0.56f
                    && BattlefieldFirepowerEvaluator.computeEnemySpawnCorridorDanger(myGroup, visEnemyPos) < 0.40f) {
                DivisionFormationNavigator.computeFlankStation(engine, div, nearestEnemyDiv, div.stationPoint, myGroup);
                if (!inFlankManeuver) {
                    div.strikeCommittedTimestamp = now;
                }
                return commitIntent(engine, div, DivisionIntentType.WORK_FLANK,
                        nearestEnemyDiv.displayName, missionPhaseTag + "Time-flank on heavy target", now);
            }
            // Generic TSF Overmatch Check (independent of hardcoded hull sizes):
            // If this division (plus any converging friendly divisions) is TSF-overmatched against an unfixed,
            // healthy target and lacks a Time-flank opening, shadow outside its primary gun ring!
            if (shouldStandOffDueToTsfOvermatch(engine, div, nearestEnemyDiv, myGroup, now)) {
                return applyTsfOvermatchResponse(engine, div, nearestEnemyDiv, myGroup, prevIntent, strikeCooldownElapsed, missionPhaseTag, now);
            }
            float cmdCommit = (div.commander != null) ? div.commander.commitForceRatio : 1.02f;
            float pressRatioReq = Math.max(isLightOrDestroyer ? 1.45f : 1.28f, cmdCommit * 1.20f);
            boolean ehpReadyToPress = div.effectiveHpRatio >= (isLightOrDestroyer ? 0.75f : 0.65f);
            boolean realLocalOvermatch = div.localEnemyStrength >= 12f
                    && div.localForceRatio >= pressRatioReq
                    && (myGroup.forceRatio >= 1.25f || myGroup.currentPhase == BattlePhase.GENERAL_CHASE)
                    && BattlefieldFirepowerEvaluator.isPursuitIntoEnemySpacePermissible(
                            engine, div, myGroup, div.flagship, visEnemyPos, null, nearestEnemyDiv, false);
            boolean adriftAnchorHold = div.hasAdriftMember
                    && !martyrdom
                    && !div.isEliminateEnemyOrder();
            DivisionIntentType intent = (!adriftAnchorHold && realLocalOvermatch && ehpReadyToPress && distToVisibleEnemy < 2200f)
                    ? DivisionIntentType.PRESS_HOME
                    : DivisionIntentType.CLOSE_AND_ENGAGE;
            DivisionFormationNavigator.computeStandoffStation(engine, div, nearestEnemyDiv, myGroup, div.stationPoint);
            if (adriftAnchorHold) {
                anchorStationToAdriftMemberIfUnderFire(engine, div, nearestEnemyDiv, div.stationPoint);
            }
            return commitIntent(engine, div, intent,
                    nearestEnemyDiv.displayName, missionPhaseTag + activeMission.shortName, now);
        }

        return false;
    }

    static void selectFallbackTacticalIntent(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup,
            DivisionIntentType prevIntent,
            boolean isHeavyLineOrCarrier,
            DivisionState nearestEnemyDiv,
            DivisionState missileTargetEnemyDiv,
            DivisionState heavyFriendlyToScreen,
            BattleObjectiveAPI uncapturedObj,
            float distToVisibleEnemy,
            float distToMissileTarget,
            boolean strikeCooldownElapsed,
            boolean soloStrikeAllowed,
            float now) {

        boolean inMissileStrike = (prevIntent == DivisionIntentType.HARASSING_MISSILE_ATTACK
                || prevIntent == DivisionIntentType.TOT_MISSILE_STRIKE
                || prevIntent == DivisionIntentType.TOT_ALPHA_STRIKE);
        boolean inFlankManeuver = (prevIntent == DivisionIntentType.WORK_FLANK);

        boolean isPursuitBattle = OtcAI.isPursuitBattle(engine, myGroup);
        boolean isPursuitInterception = (myGroup != null && myGroup.missionContext == DivisionModel.MissionContextType.INTERCEPTION);

        // 10. Fallback Monotype Screening when Capital/Carrier needs screen
        boolean skipPursuitScreen = isPursuitBattle
                && (div.pursuitSpawnZone != 0 || (isPursuitInterception && nearestEnemyDiv == null));
        if (!skipPursuitScreen
                && !div.archetype.isComposite
                && !div.archetype.isHeavyLineArchetype()
                && !div.archetype.isCarrierArchetype()
                && div.isScreenCapable
                && !div.hasMissileStrikeCapability
                && heavyFriendlyToScreen != null) {
            float distToHeavy = distance(div.centroid, heavyFriendlyToScreen.centroid);
            boolean isCapitalOrCarrier = heavyFriendlyToScreen.archetype.isCarrierArchetype()
                    || heavyFriendlyToScreen.archetype.isBattleshipArchetype();
            boolean cruiserNeedsScreen = !div.isFastFlanker
                    || nearestEnemyDiv == null
                    || (heavyFriendlyToScreen.localEnemyStrength > 14f && heavyFriendlyToScreen.localForceRatio < 0.90f);
            // Spec 01 C2-INV-18: Do not implode outer Grand Formation wings inward onto Capitals/Carriers at t=0.5s
            // in total Fog of War when this division's mission is NOT Screen and zero enemies are visible or threatening!
            boolean preContactGrandWingLane = nearestEnemyDiv == null
                    && now < 35f
                    && div.hasFleetFormationOffset
                    && div.consentedWingSide != 0
                    && resolveActiveMission(div, now) != DivisionMissionType.SCREEN
                    && heavyFriendlyToScreen.localEnemyStrength <= 2f
                    && !heavyFriendlyToScreen.hasAdriftMember
                    && !heavyFriendlyToScreen.hasRearBlinkOrFlankInfiltration;
            boolean heavyNeedsScreen = !preContactGrandWingLane
                    && (isCapitalOrCarrier
                    || (cruiserNeedsScreen && (heavyFriendlyToScreen.localEnemyStrength > 10f || distToHeavy < 2400f)));

            if (heavyNeedsScreen) {
                div.targetFriendlyDivision = heavyFriendlyToScreen;
                div.targetEnemyDivision = nearestEnemyDiv;
                DivisionFormationNavigator.computeScreeningStation(engine, div, heavyFriendlyToScreen, nearestEnemyDiv, div.stationPoint, div.side);
                commitIntent(engine, div, DivisionIntentType.TAKE_SCREENING_STATION,
                        heavyFriendlyToScreen.displayName, "forward PD and anti-flank screen", now);
                return;
            }
        }

        // 11. Torpedo / Strike Division: Harassing torpedo attack or Time-on-Target strike (scaled with weapon envelope)
        if (div.archetype != null
                && div.archetype.isFrigateArchetype()
                && nearestEnemyDiv != null
                && div.localForceRatio < 0.68f
                && div.localEnemyStrength >= 16f
                && shouldStandOffDueToTsfOvermatch(engine, div, nearestEnemyDiv, myGroup, now)) {
            applyTsfOvermatchResponse(
                    engine, div, nearestEnemyDiv, myGroup, prevIntent, strikeCooldownElapsed, "", now);
            return;
        }
        float oppMissileHorizon = 4600f * Math.max(1.0f, CombatPhysicsProfile.getWeaponRangeScale(engine) * 0.85f);
        if (strikeCooldownElapsed
                && soloStrikeAllowed
                && div.hasMissileStrikeCapability
                && div.usableStrikeAmmoCount > 0
                && div.avgFluxLevel < 0.55f
                && missileTargetEnemyDiv != null
                && distToMissileTarget <= oppMissileHorizon) {

            boolean timeOnTargetCue = (myGroup.currentPhase == BattlePhase.COORDINATED_STRIKE)
                    && (myGroup.mainEffortDivision != null && myGroup.mainEffortDivision != div)
                    && (missileTargetEnemyDiv == myGroup.primaryThreatEnemyDivision);
            boolean targetHasHeavyHybridFlak = hasEnemyHybridFlakScreen(missileTargetEnemyDiv);
            boolean isLightOrDestroyerDiv = (div.archetype != null
                    && (div.archetype.isFrigateArchetype() || div.archetype.isDestroyerArchetype()));
            // Opportunistic ToT Alpha Strike: only charge in with all guns when the target capital is genuinely
            // high-flux / damaged & isolated AND (for frigates/destroyers) not protected by active Large/Medium Flak!
            boolean strandedCapitalTarget = div.archetype != DivisionArchetype.MISSILE_PHASE_DIVISION
                    && div.primaryMissileLoadoutRatio < 0.55f
                    && (missileTargetEnemyDiv.archetype.isBattleshipArchetype()
                    || missileTargetEnemyDiv.archetype.isCarrierArchetype())
                    && (missileTargetEnemyDiv.avgFluxLevel >= 0.68f
                    || missileTargetEnemyDiv.effectiveHpRatio <= 0.45f)
                    && missileTargetEnemyDiv.localFriendlyStrength <= 45f
                    && (!isLightOrDestroyerDiv || !targetHasHeavyHybridFlak || missileTargetEnemyDiv.avgFluxLevel >= 0.80f)
                    && (isLightOrDestroyerDiv
                    || div.archetype == DivisionArchetype.STRIKE_CRUISER_DIVISION
                    || div.archetype == DivisionArchetype.PHASE_CRUISER_DIVISION)
                    && div.getAliveMembers().size() >= 2
                    && div.avgFluxLevel < 0.38f;

            DivisionIntentType strikeIntent = strandedCapitalTarget
                    ? DivisionIntentType.TOT_ALPHA_STRIKE
                    : (timeOnTargetCue
                    ? DivisionIntentType.TOT_MISSILE_STRIKE
                    : DivisionIntentType.HARASSING_MISSILE_ATTACK);
            String reason = strandedCapitalTarget
                    ? ("ToT Alpha Strike on vulnerable " + missileTargetEnemyDiv.displayName)
                    : (timeOnTargetCue
                    ? ("time-on-target with \"" + myGroup.mainEffortDivision.displayName + "\"")
                    : String.format("%d missile salvos ready", div.usableStrikeAmmoCount));

            Vector2f visTargetPos = OtcAI.getVisibleCentroidForSide(engine, div.side, missileTargetEnemyDiv);
            div.targetEnemyDivision = missileTargetEnemyDiv;
            div.stationPoint.set(visTargetPos);
            if (!inMissileStrike) {
                div.strikeCommittedTimestamp = now;
            }
            commitIntent(engine, div, strikeIntent, missileTargetEnemyDiv.displayName, reason, now);
            return;
        }

        // 12. Fast flankers swing wide to flank visible enemy division within operational contact range (<= 4500u)
        // Only swing wide on WORK_FLANK when not already delivering strong in-range firepower on the battleline shoulder
        // and when the enemy is not broken into >= 4 dispersed clusters (where wide solo flanks lose gun uptime!).
        if (strikeCooldownElapsed
                && div.isFastFlanker
                && !(div.activeZoneRegime == DivisionModel.DivisionZoneRegime.STRIKE_ENVELOP && distToVisibleEnemy <= 2300f)
                && !(myGroup != null && myGroup.authority != null && myGroup.authority.allowsPositioning()
                        && (div.wolfpackLureRole || div.isRefusedWingScreen))
                && nearestEnemyDiv != null
                && distToVisibleEnemy <= 4500f
                && (div.inRangeFirepowerScore <= 25f || distToVisibleEnemy > div.avgEngageRange * 1.15f)
                && (enemyGroup == null || enemyGroup.divisions.size() <= 3)
                && myGroup.mainEffortDivision != null
                && myGroup.mainEffortDivision != div
                && div.avgFluxLevel < 0.52f) {
            div.targetEnemyDivision = nearestEnemyDiv;
            DivisionFormationNavigator.computeFlankStation(engine, div, nearestEnemyDiv, div.stationPoint, myGroup);
            if (!inFlankManeuver) {
                div.strikeCommittedTimestamp = now;
            }
            String reason = "envelopment" + flankSideTag(div, nearestEnemyDiv, myGroup);
            commitIntent(engine, div, DivisionIntentType.WORK_FLANK, nearestEnemyDiv.displayName, reason, now);
            return;
        }

        // 12b. Item F (Autonomous Division-Level "Feigned Retreat" for Large Divisions):
        // Large divisions (aliveMembers >= 4 or totalFp >= 32) can autonomously execute a 2-stage Feigned Retreat
        // ONLY when: (a) bait alone does not outmatch the enemy (<= 1.05x) so the enemy is pulled inward,
        // (b) no friendly division is left behind/exposed ahead of us, and (c) at least one nearby friendly
        // hammer division provides >= 1.28x combined trap superiority.
        if (!div.archetype.isCarrierArchetype()
                && div.archetype != DivisionArchetype.SERVICE_GROUP
                && nearestEnemyDiv != null
                && nearestEnemyDiv.isAbleCombatEffective()
                && !BattlefieldFirepowerEvaluator.isStationBastionDivision(nearestEnemyDiv)
                && (div.getAliveMembers().size() >= 4 || div.getLiveTsfPower() >= 32f)) {
            DivisionState validHammer = OtcBattlePlanner.findValidFeignedRetreatHammer(
                    engine, myGroup, div, nearestEnemyDiv);
            boolean friendlyExposed = OtcBattlePlanner.hasFriendlyDivisionLeftBehindOrExposed(
                    engine, myGroup, div, nearestEnemyDiv);
            if (prevIntent == DivisionIntentType.FEIGNED_RETREAT) {
                float feignElapsed = now - div.feignedRetreatStartTime;
                if (!friendlyExposed && div.avgFluxLevel < 0.60f && feignElapsed <= 9.5f) {
                    if (distToVisibleEnemy <= Math.max(960f, div.avgEngageRange * 0.94f)
                            || (feignElapsed >= 3.5f && nearestEnemyDiv.closingSpeedToEnemy > 25f)
                            || feignElapsed >= 5.0f) {
                        // Stage 2: Spring the alpha-strike ambush!
                        div.feignedRetreatStage = 2;
                        div.lastFeignedRetreatEndTime = now;
                        div.targetEnemyDivision = nearestEnemyDiv;
                        div.stationPoint.set(OtcAI.getVisibleCentroidForSide(engine, div.side, nearestEnemyDiv));
                        div.strikeCommittedTimestamp = now;
                        commitIntent(engine, div, DivisionIntentType.TOT_ALPHA_STRIKE,
                                nearestEnemyDiv.displayName, "Feigned Retreat trap sprung", now);
                        return;
                    } else if (validHammer != null) {
                        // Continue Stage 1 bait lure
                        div.targetEnemyDivision = nearestEnemyDiv;
                        BattlefieldFirepowerEvaluator.computeFeignedRetreatBaitOffset(
                                engine, div, nearestEnemyDiv, validHammer, myGroup, div.spaceOffsetVector);
                        div.stationPoint.set(
                                div.centroid.x + div.spaceOffsetVector.x,
                                div.centroid.y + div.spaceOffsetVector.y);
                        commitIntent(engine, div, DivisionIntentType.FEIGNED_RETREAT,
                                nearestEnemyDiv.displayName, "baiting into alpha strike", now);
                        return;
                    }
                }
                div.feignedRetreatStage = 0;
                div.lastFeignedRetreatEndTime = now;
            } else if (validHammer != null
                    && !friendlyExposed
                    && (now - div.lastFeignedRetreatEndTime) >= 26.0f
                    && distToVisibleEnemy >= 920f
                    && distToVisibleEnemy <= 1600f
                    && div.avgFluxLevel < 0.34f
                    && div.weaponReadinessRatio >= 0.72f
                    && nearestEnemyDiv.enemyFeignedRetreatSuspicion < 0.45f
                    && nearestEnemyDiv.avgFluxLevel < 0.52f
                    && nearestEnemyDiv.closingSpeedToEnemy > 12f) {
                div.feignedRetreatStage = 1;
                div.feignedRetreatStartTime = now;
                div.targetEnemyDivision = nearestEnemyDiv;
                BattlefieldFirepowerEvaluator.computeFeignedRetreatBaitOffset(
                        engine, div, nearestEnemyDiv, validHammer, myGroup, div.spaceOffsetVector);
                div.stationPoint.set(
                        div.centroid.x + div.spaceOffsetVector.x,
                        div.centroid.y + div.spaceOffsetVector.y);
                commitIntent(engine, div, DivisionIntentType.FEIGNED_RETREAT,
                        nearestEnemyDiv.displayName, "baiting into alpha strike", now);
                return;
            }
        }

        // 13. Press local overmatch vs standard line advance (strictly respecting Fog of War & Generic TSF Overmatch)
        if (nearestEnemyDiv != null) {
            if (shouldStandOffDueToTsfOvermatch(engine, div, nearestEnemyDiv, myGroup, now)) {
                applyTsfOvermatchResponse(engine, div, nearestEnemyDiv, myGroup, prevIntent, strikeCooldownElapsed, "", now);
                return;
            }
            div.targetEnemyDivision = nearestEnemyDiv;
            BattlefieldFirepowerEvaluator.updateDivisionStrikeRangeAndZoneRegime(
                    engine,
                    div,
                    div.getAliveMembers(),
                    div.getAliveMembers().size(),
                    Math.max(1, div.engagementZoneShipCount),
                    div.safeZoneShipCount,
                    div.crossfireCordonIndex >= 0.45f && div.localEnemyStrength >= 10f);
            DivisionFormationNavigator.computeStandoffStation(engine, div, nearestEnemyDiv, myGroup, div.stationPoint);

            DivisionMissionType fallbackMission = resolveActiveMission(div, now);
            boolean standoffOrScoutFallback = fallbackMission == DivisionMissionType.STANDOFF_ENGAGEMENT
                    || fallbackMission == DivisionMissionType.SCOUTING;
            DivisionIntentType intent;
            String reason;
            if (!standoffOrScoutFallback
                    && nearestEnemyDiv.enemyFeignedRetreatSuspicion < 0.60f
                    && div.activeZoneRegime == DivisionModel.DivisionZoneRegime.STRIKE_ENVELOP
                    && div.strikeTimeAdvantageScore >= 0.08f
                    && div.effectiveHpRatio >= 0.60f
                    && distToVisibleEnemy < 2300f
                    && BattlefieldFirepowerEvaluator.isPursuitIntoEnemySpacePermissible(
                            engine, div, myGroup, div.flagship, null, null, nearestEnemyDiv, false)) {
                intent = DivisionIntentType.TOT_ALPHA_STRIKE;
                if (prevIntent != DivisionIntentType.TOT_ALPHA_STRIKE) {
                    div.strikeCommittedTimestamp = now;
                }
                reason = String.format("enveloping in Strike zone (adv +%.2f)", div.strikeTimeAdvantageScore);
            } else if (!standoffOrScoutFallback
                    && isShortRangeStrikePackDivision(div, CombatPhysicsProfile.getWeaponRangeScale(engine))
                    && nearestEnemyDiv.enemyFeignedRetreatSuspicion < 0.60f
                    && (div.localForceRatio >= 0.80f || nearestEnemyDiv.avgFluxLevel >= 0.50f || div.localEnemyStrength < 10f)
                    && distToVisibleEnemy < 2450f
                    && BattlefieldFirepowerEvaluator.isPursuitIntoEnemySpacePermissible(
                            engine, div, myGroup, div.flagship, null, null, nearestEnemyDiv, false)) {
                intent = DivisionIntentType.TOT_ALPHA_STRIKE;
                if (prevIntent != DivisionIntentType.TOT_ALPHA_STRIKE && div.strikePackWaveActive) {
                    div.strikeCommittedTimestamp = now;
                }
                reason = div.strikePackWaveActive ? "synchronized strike-pack run" : "synchronized strike-pack kite/reload";
            } else if (!standoffOrScoutFallback
                    && nearestEnemyDiv.enemyFeignedRetreatSuspicion < 0.60f
                    && div.localEnemyStrength >= 12f
                    && div.localForceRatio >= Math.max(1.38f, div.commander.commitForceRatio * 1.25f)
                    && (myGroup.forceRatio >= 1.25f || myGroup.currentPhase == BattlePhase.GENERAL_CHASE)
                    && div.effectiveHpRatio >= 0.68f
                    && distToVisibleEnemy < 2200f
                    && BattlefieldFirepowerEvaluator.isPursuitIntoEnemySpacePermissible(
                            engine, div, myGroup, div.flagship, null, null, nearestEnemyDiv, false)) {
                intent = DivisionIntentType.PRESS_HOME;
                reason = String.format("local advantage %.2fx", div.localForceRatio);
            } else {
                intent = DivisionIntentType.CLOSE_AND_ENGAGE;
                reason = "keeping the line";
                if (div.otcOrder != null && div.otcOrder.isActive(now) && myGroup != null
                        && myGroup.authority != null && myGroup.authority.isBinding()
                        && div.otcOrder.type == OtcOrderType.FLANK
                        && Math.abs(now - div.otcOrder.issuedTime) < 0.05f) {
                    myGroup.specOtcOrderVetoes++;
                }
            }
            commitIntent(engine, div, intent, nearestEnemyDiv.displayName, reason, now);
        } else if (uncapturedObj != null
                && !isHeavyLineOrCarrier
                && !div.isDurableLineAnvil()
                && !(myGroup != null
                        && myGroup.authority != OtcAuthority.FIRE_DISTRIBUTION_ONLY
                        && OtcAI.isOrchestratedAdvanceActive(engine, myGroup, enemyGroup)
                        && resolveActiveMission(div, now) != DivisionMissionType.SCOUTING)
                && canDivisionAutonomouslyCaptureObjective(
                        engine, div, myGroup, uncapturedObj, resolveActiveMission(div, now), nearestEnemyDiv, distToVisibleEnemy)) {
            div.targetObjective = uncapturedObj;
            updateDesignatedObjectiveCapper(engine, div, uncapturedObj);
            computeActiveObjectiveFormationStation(engine, div, uncapturedObj, myGroup, null, div.stationPoint);
            commitIntent(engine, div, DivisionIntentType.TAKE_AND_HOLD,
                    uncapturedObj.getDisplayName(), "advancing without contact", now);
        } else {
            DivisionIntentType oldFallbackIntent = div.currentIntent;
            div.currentIntent = DivisionIntentType.CLOSE_AND_ENGAGE;
            if (isPursuitBattle) {
                computePursuitBlindAdvanceStation(engine, div, myGroup, div.stationPoint);
            } else {
                computeEchelonBlindAdvanceStation(engine, div, myGroup, div.stationPoint);
            }
            if (oldFallbackIntent != DivisionIntentType.CLOSE_AND_ENGAGE || div.lastIntentChangeTime <= 0f) {
                div.lastIntentChangeTime = now;
            }
        }
    }

    static boolean isDivisionInEntryTravelDrive(DivisionState div) {
        if (div == null || div.members == null) return false;
        for (int i = 0, n = div.members.size(); i < n; i++) {
            ShipAPI m = div.members.get(i);
            if (m != null && m.isAlive() && !m.isHulk()
                    && m.getFullTimeDeployed() < 8.5f
                    && m.getTravelDrive() != null
                    && m.getTravelDrive().isActive()) {
                return true;
            }
        }
        return false;
    }

    static void computePursuitBlindAdvanceStation(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            Vector2f outStation) {
        if (div == null || outStation == null) return;
        float fwdY = OtcAI.getBattleGroupForwardDirY(myGroup);
        if (isDivisionInEntryTravelDrive(div)) {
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

    /**
     * Spec 01 C2-INV-21: single shared predicate for "this surface division is already fighting and will not go to a
     * strike marshal point". {@link #applyOtcOrder} declines {@code MARSHAL} on it and {@code OtcBattlePlanner}
     * recruits marshal-phase strikers with it, so the OTC never plans around a marshal move that will not happen.
     */
    static boolean isEngagedForStrikeMarshal(DivisionState div) {
        if (div == null || div.archetype == null || div.archetype.isCarrierArchetype()) return false;
        return div.inRangeFirepowerScore > 0f
                || div.firepowerInRangeUptime >= 0.10f
                || div.effectiveEngagementLevel >= 0.16f
                || div.incomingInRangeFirepower > 25f;
    }

    /**
     * Expresses an active Battle Group tasking as this division's intent. Returns false when the tasking only
     * shapes the division's own mission (targets, flank sides) or when the division declines a request
     * under Mission-Type Tactics; the mission ladder then runs with the OTC target applied.
     */
    static boolean applyOtcOrder(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            OtcOrder task,
            OtcAuthority auth,
            DivisionMissionType activeMission,
            DivisionIntentType prevIntent,
            float now) {

        DivisionState target = task.targetEnemy;
        if (div.archetype != null && div.archetype.isCarrierArchetype()
                && div.targetEnemyDivision != null
                && div.targetEnemyDivision.isAbleCombatEffective()
                && !(div.targetEnemyDivision.id != null
                && div.targetEnemyDivision.id.startsWith("unassigned_enemy_contacts_")
                && div.targetEnemyDivision.getAliveMembers().size() <= 1)
                && !div.voidstrikeEgressActive
                && VoidstrikeCoordinator.hasArmedStrikeCraftCommittedDownrange(div)
                && OtcAI.isDivisionVisibleToSide(engine, div.side, div.targetEnemyDivision)) {
            target = div.targetEnemyDivision;
        }
        boolean targetValid = target != null && target.isCombatEffective()
                && OtcAI.isDivisionVisibleToSide(engine, div.side, target);
        // Spec 01 C2-INV-14: Under Fire Distribution Only, OTC shares target locks ONLY and hands 100% of maneuver
        // and intent authority to the division leader (except explicit Martyrdom play).
        if (auth == OtcAuthority.FIRE_DISTRIBUTION_ONLY) {
            if (targetValid && activeMission == DivisionMissionType.MARTYRDOM) {
                div.currentIntent = DivisionIntentType.PRESS_HOME;
                div.targetEnemyDivision = target;
                div.stationPoint.set(OtcAI.getVisibleCentroidForSide(engine, div.side, target));
                return commitIntent(engine, div, div.currentIntent, target.displayName,
                        "OTC: martyrdom charge on \"" + target.displayName + "\"", now);
            }
            if (targetValid) {
                div.targetEnemyDivision = target;
            }
            return false;
        }
        boolean binding = auth.isBinding();
        String reason = task.reason;

        switch (task.type) {
            case MARSHAL: {
                if (!targetValid || (!binding && !acceptsStrikeRequest(div))) return false;
                // Item C: Never stall a non-carrier division in MARSHAL_FOR_STRIKE when it is already exchanging
                // gun fire in range — sitting at a staging point with DO_NOT_PURSUE wastes firepower-in-range uptime!
                // (Spec 01 C2-INV-21: the planner recruits with the same predicate, so it never counts on a marshal
                // move this division would decline.)
                if (isEngagedForStrikeMarshal(div)) {
                    return false;
                }
                div.currentIntent = DivisionIntentType.MARSHAL_FOR_STRIKE;
                div.targetEnemyDivision = target;
                if (task.hasStation) {
                    div.stationPoint.set(task.station);
                } else {
                    DivisionFormationNavigator.computeStandoffStation(engine, div, target, div.stationPoint);
                }
                break;
            }
            case EXECUTE_STRIKE: {
                if (!targetValid || (!binding && !acceptsStrikeRequest(div))) return false;
                if (prevIntent == DivisionIntentType.BREAK_OFF_AND_RETIRE) return false; // already spent this strike
                boolean wasStriking = prevIntent == DivisionIntentType.TOT_MISSILE_STRIKE
                        || prevIntent == DivisionIntentType.TOT_ALPHA_STRIKE
                        || prevIntent == DivisionIntentType.LAUNCH_ALPHA_STRIKE;
                div.targetEnemyDivision = target;
                boolean isLightOrDestroyer = div.archetype == DivisionArchetype.FRIGATE_DIVISION
                        || div.archetype == DivisionArchetype.MISSILE_FRIGATE_DIVISION
                        || div.archetype == DivisionArchetype.DESTROYER_DIVISION
                        || div.archetype == DivisionArchetype.MISSILE_DESTROYER_DIVISION;
                boolean flakProtectedHeavyTarget = isLightOrDestroyer
                        && hasEnemyHybridFlakScreen(target)
                        && target.avgFluxLevel < 0.78f;
                if (div.archetype.isCarrierArchetype()) {
                    div.currentIntent = DivisionIntentType.LAUNCH_ALPHA_STRIKE;
                    DivisionFormationNavigator.computeStandoffStation(engine, div, target, div.stationPoint);
                } else if (flakProtectedHeavyTarget && activeMission != DivisionMissionType.TOT_ALPHA_STRIKE) {
                    if (div.hasMissileStrikeCapability && div.usableStrikeAmmoCount > 0) {
                        div.currentIntent = DivisionIntentType.TOT_MISSILE_STRIKE;
                        div.stationPoint.set(OtcAI.getVisibleCentroidForSide(engine, div.side, target));
                    } else {
                        div.currentIntent = DivisionIntentType.WORK_FLANK;
                        DivisionFormationNavigator.computeFlankStation(engine, div, target, div.stationPoint, myGroup);
                    }
                } else if ((activeMission == DivisionMissionType.TOT_ALPHA_STRIKE
                        && !((div.archetype.isMissileArchetype() || div.primaryMissileLoadoutRatio >= 0.55f)
                        && div.hasMissileStrikeCapability && div.usableStrikeAmmoCount > 0))
                        || !div.hasMissileStrikeCapability
                        || div.archetype == DivisionArchetype.STRIKE_CRUISER_DIVISION
                        || div.archetype == DivisionArchetype.BATTLECRUISER_DIVISION) {
                    boolean explicitStandoffPosture = activeMission == DivisionMissionType.STANDOFF_ENGAGEMENT
                            || div.mainMission == DivisionMissionType.STANDOFF_ENGAGEMENT
                            || (div.hasExplicitCustomStandoff
                            && div.standoffRange >= 1200f * CombatPhysicsProfile.getWeaponRangeScale(engine));
                    boolean targetCollapsingExec = explicitStandoffPosture
                            ? (target.avgFluxLevel >= 0.74f || target.avgHullLevel < 0.42f)
                            : (target.avgFluxLevel >= 0.58f || target.avgHullLevel < 0.58f);
                    boolean shortRangePackExec = !explicitStandoffPosture
                            && isShortRangeStrikePackDivision(div, CombatPhysicsProfile.getWeaponRangeScale(engine))
                            && (div.localForceRatio >= 0.80f || div.localEnemyStrength < 10f);
                    if (targetCollapsingExec
                            || shortRangePackExec
                            || (!explicitStandoffPosture && now >= 18f && div.localEnemyStrength >= 12f && div.localForceRatio >= 1.15f)) {
                        div.currentIntent = DivisionIntentType.TOT_ALPHA_STRIKE;
                        div.stationPoint.set(OtcAI.getVisibleCentroidForSide(engine, div.side, target));
                    } else if (!isMartyrdomActive(div, myGroup, now)
                            && !OtcAI.isFullAssaultActive(engine, myGroup)
                            && div.localEnemyStrength >= 16f
                            && div.localForceRatio < 0.75f) {
                        div.currentIntent = DivisionIntentType.WORK_FLANK;
                        DivisionFormationNavigator.computeFlankStation(engine, div, target, div.stationPoint, myGroup);
                    } else {
                        div.currentIntent = DivisionIntentType.CLOSE_AND_ENGAGE;
                        DivisionFormationNavigator.computeStandoffStation(engine, div, target, div.stationPoint);
                    }
                } else {
                    div.currentIntent = DivisionIntentType.TOT_MISSILE_STRIKE;
                    div.stationPoint.set(OtcAI.getVisibleCentroidForSide(engine, div.side, target));
                }
                if (!wasStriking) {
                    StrikePlan plan = myGroup.strikePlan;
                    div.strikeCommittedTimestamp = (plan != null && plan.committed) ? plan.commitTime : now;
                }
                break;
            }
            case REINFORCE: {
                DivisionState friend = task.targetFriendly;
                if (friend == null || !friend.isCombatEffective() || friend == div) return false;
                float reinforceDetachCap = Math.max(15f, div.getLiveTsfPower() * 0.30f);
                if (!binding && !(div.avgFluxLevel < 0.58f && (div.localEnemyStrength < reinforceDetachCap || div.localForceRatio >= 1.0f))) {
                    return false;
                }
                div.targetFriendlyDivision = friend;
                DivisionFormationNavigator.computeReinforceStation(engine, div, friend, div.stationPoint, myGroup);
                return commitIntent(engine, div, DivisionIntentType.REINFORCE_DIVISION, friend.displayName, reason, now);
            }
            case HOLD_RESERVE: {
                // Item C: Veto HOLD_RESERVE if this division already has enemies in range or the battle line is engaged
                // and needs gun uptime on the front!
                if (div.inRangeFirepowerScore > 0f
                        || div.firepowerInRangeUptime >= 0.10f
                        || div.effectiveEngagementLevel >= 0.16f
                        || div.incomingInRangeFirepower > 20f
                        || div.localEnemyStrength >= 6f
                        || (myGroup != null && myGroup.engagedDivisionCount >= 1
                        && (myGroup.fleetFirepowerUptime < 0.58f || myGroup.otcEngagedMassFraction < 0.48f))) {
                    return false;
                }
                div.stationPoint.set(myGroup.reserveStation);
                return commitIntent(engine, div, DivisionIntentType.HOLD_IN_RESERVE, "", reason, now);
            }
            case GENERAL_CHASE: {
                boolean isPursuitInterception = myGroup != null
                        && myGroup.missionContext == DivisionModel.MissionContextType.INTERCEPTION;
                if (!targetValid
                        || div.avgFluxLevel >= 0.58f
                        || div.maxMemberFluxLevel >= 0.78f
                        || (!binding && div.avgFluxLevel >= 0.50f)) {
                    return false;
                }
                if (!isPursuitInterception && !OtcAI.isFullAssaultActive(engine, myGroup)) {
                    if (BattlefieldFirepowerEvaluator.isStationBastionDivision(target)) return false;
                    if (div.localEnemyStrength > 6f && div.localForceRatio < 0.78f) return false;
                    if (div.inEnemyReinforcementHazard || div.crossfireCordonIndex >= 0.40f) return false;
                    Vector2f tPos = OtcAI.getVisibleCentroidForSide(engine, div.side, target);
                    if (BattlefieldFirepowerEvaluator.computeEnemySpawnCorridorDanger(myGroup, tPos) >= 0.35f) {
                        return false;
                    }
                    if (shouldStandOffDueToTsfOvermatch(engine, div, target, myGroup, now)) {
                        return false;
                    }
                }
                div.currentIntent = DivisionIntentType.GIVE_GENERAL_CHASE;
                div.targetEnemyDivision = target;
                div.stationPoint.set(OtcAI.getVisibleCentroidForSide(engine, div.side, target));
                break;
            }
            case FORM_LINE: {
                if (!targetValid) return false;
                // Martyrdom divisions always charge point-blank on the OTC's assigned target regardless of fixing orders!
                if (activeMission == DivisionMissionType.MARTYRDOM) {
                    div.currentIntent = DivisionIntentType.PRESS_HOME;
                    div.targetEnemyDivision = target;
                    div.stationPoint.set(OtcAI.getVisibleCentroidForSide(engine, div.side, target));
                    reason = "OTC: martyrdom charge on \"" + target.displayName + "\"";
                    break;
                }
                // Strike time: the Main Effort presses the struck division (timing is within every authority but D)
                if (OtcBattlePlanner.isStrikeExecutingOn(myGroup, target) && auth != OtcAuthority.FIRE_DISTRIBUTION_ONLY) {
                    div.currentIntent = DivisionIntentType.PRESS_HOME;
                    div.targetEnemyDivision = target;
                    div.stationPoint.set(OtcAI.getVisibleCentroidForSide(engine, div.side, target));
                    reason = "OTC: execute, press home on \"" + target.displayName + "\"";
                    break;
                }
                if (myGroup.engagementDiscipline == PermanentDivisionManager.EngagementDiscipline.SKIRMISH_WITHDRAW
                        && shouldStandOffDueToTsfOvermatch(engine, div, target, myGroup, now)) {
                    return applyTsfOvermatchResponse(engine, div, target, myGroup, prevIntent, (now - div.lastBreakOffTimestamp) >= 12f, "OTC: ", now);
                }
                // Spec 01 C2-INV-09: Under Fire Distribution Only (!allowsPositioning()), OTC designates the Main Effort's
                // primary target without forcing a static FORM_LINE_AND_FIX posture; let the division run its own mission!
                if (!auth.allowsPositioning()) {
                    div.targetEnemyDivision = target;
                    return false;
                }
                // Only Central Planning overrides the Main Effort's own mission style with a fixing posture
                if (auth != OtcAuthority.POSITIVE_CONTROL) {
                    // Human (Command by Direction) Main Effort: keep fighting its OTC-assigned primary enemy
                    // instead of drifting onto transient contact clusters that happen to pass nearby.
                    div.targetEnemyDivision = target;
                    DivisionFormationNavigator.computeStandoffStation(engine, div, target, div.stationPoint);
                    div.currentIntent = DivisionIntentType.FORM_LINE_AND_FIX;
                    if (task.hasStation) {
                        div.stationPoint.set(task.station);
                    }
                    if (div.currentIntent != prevIntent) {
                        div.lastIntentChangeTime = now;
                    }
                    DivisionCombatLog.logDivisionIntent(engine, div, target.displayName, "OTC: hold the line on the primary threat", now);
                    return true;
                }
                div.currentIntent = DivisionIntentType.FORM_LINE_AND_FIX;
                div.targetEnemyDivision = target;
                if (task.hasStation) {
                    div.stationPoint.set(task.station);
                } else {
                    DivisionFormationNavigator.computeStandoffStation(engine, div, target, div.stationPoint);
                }
                break;
            }
            case FLANK: {
                // Spec 01 C2-INV-01 & C2-INV-34: Share the exact authority/hysteresis contract with OtcBattlePlanner
                // via canAcceptOtcFlankOrder (honoring POSITIVE_CONTROL, COMMAND_BY_DIRECTION, and ENVELOPMENT under
                // COMMAND_BY_NEGATION) instead of unconditionally rejecting non-POSITIVE_CONTROL flank orders.
                if (!canAcceptOtcFlankOrder(engine, div, target, myGroup, auth, prevIntent == DivisionIntentType.WORK_FLANK, now)) {
                    return false;
                }
                boolean fragileFrigateFlank = div.archetype != null && div.archetype.isFrigateArchetype();
                if ((fragileFrigateFlank || myGroup == null || myGroup.divisions.size() <= 1)
                        && shouldStandOffDueToTsfOvermatch(engine, div, target, myGroup, now)) {
                    return applyTsfOvermatchResponse(engine, div, target, myGroup, prevIntent, (now - div.lastBreakOffTimestamp) >= 12f, "OTC: ", now);
                }
                boolean wasFlanking = prevIntent == DivisionIntentType.WORK_FLANK;
                div.currentIntent = DivisionIntentType.WORK_FLANK;
                div.targetEnemyDivision = target;
                DivisionFormationNavigator.computeFlankStation(engine, div, target, div.stationPoint, myGroup);
                if (!wasFlanking) {
                    div.strikeCommittedTimestamp = now;
                }
                break;
            }
            case ENGAGE_ASSIGNED: {
                if (auth != OtcAuthority.POSITIVE_CONTROL) return false;
                if (!targetValid || div.archetype.isCarrierArchetype() || activeMission == DivisionMissionType.SCREEN) return false;
                if (shouldStandOffDueToTsfOvermatch(engine, div, target, myGroup, now)) {
                    return applyTsfOvermatchResponse(engine, div, target, myGroup, prevIntent, (now - div.lastBreakOffTimestamp) >= 12f, "OTC: ", now);
                }
                Vector2f visEnemyPos = OtcAI.getVisibleCentroidForSide(engine, div.side, target);
                float dist = distance(div.centroid, visEnemyPos);
                div.targetEnemyDivision = target;
                DivisionFormationNavigator.computeStandoffStation(engine, div, target, myGroup, div.stationPoint);
                if (activeMission != DivisionMissionType.STANDOFF_ENGAGEMENT
                        && activeMission != DivisionMissionType.SCOUTING
                        && target.enemyFeignedRetreatSuspicion < 0.60f
                        && div.localEnemyStrength >= 12f
                        && div.localForceRatio >= Math.max(1.35f, div.commander.commitForceRatio * 1.2f)
                        && (myGroup.forceRatio >= 1.25f || myGroup.currentPhase == BattlePhase.GENERAL_CHASE)
                        && div.effectiveHpRatio >= 0.68f
                        && dist < 2200f
                        && BattlefieldFirepowerEvaluator.isPursuitIntoEnemySpacePermissible(
                                engine, div, myGroup, div.flagship, visEnemyPos, null, target, false)) {
                    div.currentIntent = DivisionIntentType.PRESS_HOME;
                } else {
                    div.currentIntent = DivisionIntentType.CLOSE_AND_ENGAGE;
                }
                break;
            }
            case TACTICAL_RETREAT: {
                if (!targetValid || div.archetype.isCarrierArchetype()) return false;
                div.currentIntent = DivisionIntentType.TRADE_SPACE_FOR_TIME;
                div.targetEnemyDivision = target;
                if (task.hasStation) {
                    div.stationPoint.set(task.station);
                } else {
                    BattlefieldFirepowerEvaluator.computeTradeSpaceForTimeOffset(
                            engine, div, target, myGroup, div.spaceOffsetVector);
                    div.stationPoint.set(
                            div.centroid.x + div.spaceOffsetVector.x,
                            div.centroid.y + div.spaceOffsetVector.y);
                }
                if (prevIntent != DivisionIntentType.TRADE_SPACE_FOR_TIME) {
                    div.tradeSpaceStartTime = now;
                }
                break;
            }
            case FEIGN_RETREAT_TRAP: {
                if (!targetValid || div.archetype.isCarrierArchetype()) return false;
                div.currentIntent = DivisionIntentType.FEIGNED_RETREAT;
                div.targetEnemyDivision = target;
                div.feignedRetreatStage = 1;
                if (prevIntent != DivisionIntentType.FEIGNED_RETREAT) {
                    div.feignedRetreatStartTime = now;
                }
                if (task.hasStation) {
                    div.stationPoint.set(task.station);
                } else {
                    BattlefieldFirepowerEvaluator.computeFeignedRetreatBaitOffset(
                            engine, div, target, null, myGroup, div.spaceOffsetVector);
                    div.stationPoint.set(
                            div.centroid.x + div.spaceOffsetVector.x,
                            div.centroid.y + div.spaceOffsetVector.y);
                }
                break;
            }
            case MARCH_IN_ZONE: {
                if (div.archetype != null && (div.archetype.isCarrierArchetype() || div.archetype == DivisionArchetype.SERVICE_GROUP)) {
                    return false;
                }
                // If an enemy is already inside local engagement horizon, yield immediately to combat tasking!
                if (div.inRangeFirepowerScore > 0f
                        || div.incomingInRangeFirepower > 15f
                        || div.effectiveEngagementLevel >= 0.14f
                        || div.localEnemyStrength >= Math.max(10f, div.getLiveTsfPower() * 0.25f)) {
                    return false;
                }
                div.targetEnemyDivision = null;
                div.currentIntent = DivisionIntentType.CLOSE_AND_ENGAGE;
                if (task.hasStation) {
                    div.stationPoint.set(task.station);
                } else {
                    computeEchelonBlindAdvanceStation(engine, div, myGroup, div.stationPoint);
                }
                if (div.currentIntent != prevIntent) {
                    div.lastIntentChangeTime = now;
                    DivisionCombatLog.logDivisionIntent(engine, div, "", reason, now);
                }
                return true;
            }
            default:
                return false;
        }

        if (div.currentIntent != prevIntent) {
            div.lastIntentChangeTime = now;
        }
        DivisionCombatLog.logDivisionIntent(engine, div, target != null ? target.displayName : "", reason, now);
        return true;
    }

    /** Mission-Type Tactics: a division joins a timed strike only if it is in shape to. */
    static boolean acceptsStrikeRequest(DivisionState div) {
        return div.avgFluxLevel < 0.60f && (div.localEnemyStrength < 20f || div.localForceRatio >= 0.90f);
    }

    /**
     * Generic Time-Space-Firepower (TSF) Overmatch Gate (hull-agnostic):
     * Evaluates {@code div} (plus converging/fixing friendly divisions) against {@code target} across T, S, and F.
     * Returns true when {@code target} is unfixed, healthy, and decisively outmatches {@code div}'s TSF combat power
     * so {@code div} shadows/harasses from outside the enemy's primary gun ring rather than trading bow-to-bow.
     */
    static boolean shouldStandOffDueToTsfOvermatch(
            CombatEngineAPI engine,
            DivisionState div,
            DivisionState target,
            BattleGroupState myGroup,
            float now) {
        if (div == null || target == null || !target.isCombatEffective()) return false;
        if (div.archetype.isCarrierArchetype() || div.archetype == DivisionArchetype.SERVICE_GROUP) return false;
        if (isMartyrdomActive(div, myGroup, now) || OtcAI.isFullAssaultActive(engine, myGroup)) return false;
        if (myGroup != null && OtcBattlePlanner.isStrikeExecutingOn(myGroup, target)) return false;
        // Main Effort battle-line anchor (cruisers/capitals holding the fleet center) stands and fixes unless under
        // Explicit Skirmish & Withdraw posture!
        boolean skirmishPosture = myGroup != null
                && myGroup.engagementDiscipline == PermanentDivisionManager.EngagementDiscipline.SKIRMISH_WITHDRAW;
        boolean linePosture = myGroup != null
                && myGroup.engagementDiscipline == PermanentDivisionManager.EngagementDiscipline.LINE_COHESION;
        if (!skirmishPosture
                && myGroup != null
                && div == myGroup.mainEffortDivision) {
            return false;
        }
        // Wounded, high-flux, or unable prey can be pressed even by lighter forces!
        if (target.avgFluxLevel >= 0.58f || target.avgHullLevel < 0.48f || target.isUnableDivision) {
            div.targetTsfRatio = 1.35f;
            return false;
        }
        float tsfRatio = BattlefieldFirepowerEvaluator.evaluateTsfEngagementRatio(engine, div, target, myGroup);
        div.targetTsfRatio = tsfRatio;
        boolean fragileFrigate = div.archetype != null && div.archetype.isFrigateArchetype();
        // Multi-division concentration: only hold a division back at standoff when it is genuinely isolated ahead
        // of friendly surface forces. Once an allied non-reserve surface division is committed nearby (or our Main
        // Effort is actively engaging the target inside gun range), fighting shoulder-to-shoulder prevents defeat in detail.
        if (!fragileFrigate && hasCommittedSurfaceAllyNearTarget(engine, div, target, myGroup, now)) {
            return false;
        }
        float overmatchThreshold = fragileFrigate
                ? 0.72f
                : (skirmishPosture ? 0.72f : (linePosture ? 0.50f : 0.58f));
        // Require clearly inferior TSF AND target not yet heavily pinned in combat by allied anvils
        return tsfRatio < overmatchThreshold && target.engagementLevel < 0.38f;
    }

    private static boolean hasCommittedSurfaceAllyNearTarget(
            CombatEngineAPI engine,
            DivisionState div,
            DivisionState target,
            BattleGroupState myGroup,
            float now) {
        if (myGroup == null || myGroup.divisions.size() < 2) return false;
        Vector2f tPos = OtcAI.getVisibleCentroidForSide(engine, div.side, target);
        for (int i = 0, n = myGroup.divisions.size(); i < n; i++) {
            DivisionState ally = myGroup.divisions.get(i);
            if (ally == null || ally == div || !ally.isAbleCombatEffective() || ally.archetype == null) continue;
            if (ally.archetype.isCarrierArchetype()
                    || ally.archetype == DivisionArchetype.SERVICE_GROUP
                    || ally.archetype.isFrigateArchetype()) continue;
            if (resolveActiveMission(ally, now) == DivisionMissionType.RESERVE) continue;
            if (ally.currentIntent != null && ally.currentIntent.isWithdrawalOrBreakout()) continue;
            float dToTarget = (tPos != null) ? distance(ally.centroid, tPos) : 99999f;
            float dToDiv = distance(div.centroid, ally.centroid);
            if (dToDiv <= 1850f || dToTarget <= 2350f) {
                return true;
            }
        }
        return false;
    }

    private static int evaluateGauntletCutoffMask(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            DivisionState nearestEnemyDiv) {
        if (myGroup == null || nearestEnemyDiv == null) return 0;
        float retreatDirY = OtcAI.getBattleGroupRetreatDirY(myGroup);
        Vector2f ePos = OtcAI.getVisibleCentroidForSide(engine, div.side, nearestEnemyDiv);
        float nearestAllyDist = Float.MAX_VALUE;
        DivisionState nearestAbleAlly = null;
        for (int i = 0, n = myGroup.divisions.size(); i < n; i++) {
            DivisionState ally = myGroup.divisions.get(i);
            if (ally == null || ally == div || !ally.isAbleCombatEffective()) continue;
            if (ally.currentIntent == DivisionIntentType.RUN_THE_GAUNTLET) continue;
            float dAlly = distance(div.centroid, ally.centroid);
            if (dAlly < nearestAllyDist) {
                nearestAllyDist = dAlly;
                nearestAbleAlly = ally;
            }
        }
        // Only consider a breakout toward friendly lines when genuinely separated (>= 1,200u) from our nearest able ally
        if (nearestAbleAlly == null || nearestAllyDist < 1200f) return 0;

        boolean enemyBlockingRetreat = (ePos.y - div.centroid.y) * retreatDirY > 240f
                && distance(div.centroid, ePos) < 1500f
                && (nearestAbleAlly.centroid.y - ePos.y) * retreatDirY > 150f;
        float dFleetToEnemy = distance(myGroup.fleetCentroid, ePos);
        float dFleetToUs = distance(myGroup.fleetCentroid, div.centroid);
        boolean enemyInterposedToFleet = dFleetToUs > 1950f
                && dFleetToEnemy + 420f < dFleetToUs
                && ((div.centroid.y - myGroup.fleetCentroid.y) * (-retreatDirY) > 750f);
        float chordX = nearestAbleAlly.centroid.x - div.centroid.x;
        float chordY = nearestAbleAlly.centroid.y - div.centroid.y;
        float chordLen = (float) Math.sqrt(chordX * chordX + chordY * chordY);
        boolean enemyOnChordToAlly = false;
        if (chordLen > 1650f) {
            float relEx = ePos.x - div.centroid.x;
            float relEy = ePos.y - div.centroid.y;
            float proj = (relEx * chordX + relEy * chordY) / chordLen;
            float perp = Math.abs(relEx * (-chordY / chordLen) + relEy * (chordX / chordLen));
            enemyOnChordToAlly = proj > 320f && proj < chordLen - 320f && perp < 740f;
        }
        boolean genuinelyCutOff = enemyInterposedToFleet || enemyOnChordToAlly || enemyBlockingRetreat;
        return (genuinelyCutOff ? 1 : 0) | (enemyBlockingRetreat ? 2 : 0);
    }

    /**
     * Executes standoff shadowing, missile harassment, or Trade Space for Time when TSF-overmatched by {@code target}
     * until friendly divisions or carrier Voidstrikes converge and tip the TSF balance!
     */
    static boolean applyTsfOvermatchResponse(
            CombatEngineAPI engine,
            DivisionState div,
            DivisionState target,
            BattleGroupState myGroup,
            DivisionIntentType prevIntent,
            boolean strikeCooldownElapsed,
            String prefixTag,
            float now) {
        Vector2f ePos = OtcAI.getVisibleCentroidForSide(engine, div.side, target);
        float dist = distance(div.centroid, ePos);
        div.targetEnemyDivision = target;

        // 1. If already inside the superior target's Space-dominated heavy gun envelope, Trade Space for Time FIRST
        // rather than diving toward ePos with a light missile salvo!
        float safeShadowFloor = Math.max(
                Math.max(1080f, div.standoffRange),
                Math.max(target.spaceDominatedRadius, target.avgEngageRange) + 220f);
        if (dist < safeShadowFloor - 80f) {
            BattlefieldFirepowerEvaluator.computeTradeSpaceForTimeOffset(
                    engine, div, target, myGroup, div.spaceOffsetVector);
            div.stationPoint.set(
                    div.centroid.x + div.spaceOffsetVector.x,
                    div.centroid.y + div.spaceOffsetVector.y);
            if (prevIntent != DivisionIntentType.TRADE_SPACE_FOR_TIME) {
                div.tradeSpaceStartTime = now;
            }
            String reason = String.format("%sTSF overmatch (%.2fx), opening range", prefixTag, div.targetTsfRatio);
            return commitIntent(engine, div, DivisionIntentType.TRADE_SPACE_FOR_TIME, target.displayName, reason, now);
        }

        // 2. If outside the heavy gun ring and strike missiles/torpedoes are ready within strike horizon, harass from standoff!
        if (div.hasMissileStrikeCapability
                && div.usableStrikeAmmoCount > 0
                && strikeCooldownElapsed
                && div.avgFluxLevel < 0.52f
                && dist <= 4200f) {
            div.stationPoint.set(ePos);
            if (prevIntent != DivisionIntentType.HARASSING_MISSILE_ATTACK) {
                div.strikeCommittedTimestamp = now;
            }
            String reason = String.format("%sTSF ratio %.2fx, standoff strike", prefixTag, div.targetTsfRatio);
            return commitIntent(engine, div, DivisionIntentType.HARASSING_MISSILE_ATTACK, target.displayName, reason, now);
        }

        // 3. Otherwise shadow just outside the enemy's gun envelope, ready to pounce as soon as allies fix/flux it!
        float dx = div.centroid.x - ePos.x;
        float dy = div.centroid.y - ePos.y;
        float len = (float) Math.sqrt(dx * dx + dy * dy);
        if (len < 1f) {
            dx = 0f;
            dy = OtcAI.getBattleGroupRetreatDirY(myGroup);
            len = 1f;
        }
        div.stationPoint.set(
                ePos.x + (dx / len) * safeShadowFloor,
                ePos.y + (dy / len) * safeShadowFloor);
        // Pull shadow station out of any active northern enemy reinforcement gate
        if (myGroup != null && BattlefieldFirepowerEvaluator.computeEnemySpawnCorridorDanger(myGroup, div.stationPoint) >= 0.25f) {
            div.stationPoint.y += OtcAI.getBattleGroupRetreatDirY(myGroup) * 650f;
        }
        if (prevIntent != DivisionIntentType.TRADE_SPACE_FOR_TIME) {
            div.tradeSpaceStartTime = now;
        }
        String reason = String.format("%sTSF overmatch (%.2fx), shadowing at %.0fu", prefixTag, div.targetTsfRatio, safeShadowFloor);
        return commitIntent(engine, div, DivisionIntentType.TRADE_SPACE_FOR_TIME, target.displayName, reason, now);
    }

    /**
     * With the Timed Strikes play (outside Mission-Type Tactics) strike divisions hold their missiles for the OTC's
     * synchronized strikes instead of freelancing, except against targets that come within close range.
     */
    static boolean isSoloStrikeAllowed(BattleGroupState myGroup, float distToMissileTarget) {
        if (!myGroup.isPlayEnabled(OtcPlay.TIME_ON_TARGET_STRIKES)) return true;
        if (myGroup.authority == OtcAuthority.COMMAND_BY_NEGATION) return true;
        if (myGroup.strikePlan != null) return false;
        if (myGroup.mainEffortDivision == null) return true;
        return distToMissileTarget < 2200f;
    }

    static String flankSideTag(DivisionState div, DivisionState enemyDiv, BattleGroupState myGroup) {
        float side = assignedFlankSide(div, enemyDiv, myGroup);
        if (side == 0f) return "";
        String sideWord = side > 0f ? "port" : "starboard";
        if (myGroup != null && div != null) {
            if (myGroup.activeOperationalGeometry == DivisionModel.OtcOperationalGeometry.CONVERGENT_WOLFPACKS
                    && div.wolfpackCellIndex >= 0) {
                return " [OTC: Action Group " + (div.wolfpackCellIndex + 1) + " " + sideWord + " crossfire]";
            }
            if (myGroup.activeOperationalGeometry == DivisionModel.OtcOperationalGeometry.CRUSHED_WING_OBLIQUE
                    && div.isCrushedWingStrike) {
                return " [OTC: weighted wing " + sideWord + " flank]";
            }
        }
        return " [OTC: " + sideWord + " flank]";
    }

    /** The OTC-assigned flank side for this target, or 0 if the OTC has not assigned one. */
    static float assignedFlankSide(DivisionState div, DivisionState enemyDiv, BattleGroupState myGroup) {
        if (myGroup == null || !myGroup.authority.allowsPositioning()) return 0f;
        OtcOrder task = div.otcOrder;
        if (task.type == OtcOrderType.FLANK && task.targetEnemy == enemyDiv && task.flankSide != 0f) {
            return task.flankSide;
        }
        return 0f;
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
            enforceWholeDivisionZoneCommitment(engine, div, myGroup, enemy, enemyTrackable, fullAssault, now);
            applyOtcAuthoritySpatialPrimitives(engine, div, myGroup, enemyGroup, enemy, enemyTrackable, fullAssault, now);
            negotiatePeerFiringLanesAndUnmaskLof(engine, div, myGroup, enemy, enemyTrackable, fullAssault, now);
            applyInterDivisionStationDeconfliction(engine, div, myGroup, enemy, enemyTrackable, fullAssault, now);
        }

        if (isCarrierStandoffPosture(div, now)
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

        applyPlayerAvoidKeepOutOffset(engine, div, myGroup);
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
                            && isObjectiveHeldBySuperiorEnemy(engine, div, div.targetObjective, myGroup, enemyGroup)) {
                        div.designatedCapperShipId = "";
                        DivisionState padEnemy = findEnemyDivisionNearPoint(
                                engine, div.side, enemyGroup, div.targetObjective.getLocation(), 1500f * rScale);
                        div.targetEnemyDivision = padEnemy;
                        computeCautiousObjectiveStandoffPoint(engine, div, div.targetObjective, myGroup, padEnemy, div.stationPoint);
                    } else {
                        boolean needCapper = div.targetObjective.getOwner() != div.side
                                || (div.underDirectObjectiveOrder
                                && isEnemyInsideObjectiveCaptureRing(engine, div.side, div.targetObjective, 780f * rScale));
                        if (needCapper) {
                            updateDesignatedObjectiveCapper(engine, div, div.targetObjective);
                        } else {
                            div.designatedCapperShipId = "";
                        }
                        boolean isContestMode = div.directObjectiveOrderType == CombatAssignmentType.CONTROL
                                || div.directObjectiveOrderType == CombatAssignmentType.DEFEND
                                || div.targetObjective.getOwner() == div.side;
                        if (!div.isAssaultObjectiveOrder()
                                && !isContestMode
                                && div.targetObjective.getOwner() != div.side
                                && distance(div.centroid, div.targetObjective.getLocation()) > 950f * rScale) {
                            div.targetEnemyDivision = null;
                        } else if (div.targetEnemyDivision == null || !div.targetEnemyDivision.isCombatEffective()) {
                            div.targetEnemyDivision = findEnemyDivisionNearPoint(
                                    engine, div.side, enemyGroup, div.targetObjective.getLocation(), 1500f * rScale);
                        }
                        computeActiveObjectiveFormationStation(
                                engine, div, div.targetObjective, myGroup, div.targetEnemyDivision, div.stationPoint);
                    }
                } else if (div.activeWaypoint != null && div.activeWaypoint.getLocation() != null) {
                    div.stationPoint.set(div.activeWaypoint.getLocation());
                    if (div.targetEnemyDivision == null || !div.targetEnemyDivision.isCombatEffective()) {
                        div.targetEnemyDivision = findEnemyDivisionNearPoint(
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
                    computeDirectShipEscortStation(engine, div, div.directEscortTargetShip, enemy, div.stationPoint);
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
                        && resolveActiveMission(div, now) != DivisionMissionType.SCOUTING
                        && myGroup.currentPhase != BattlePhase.GENERAL_CHASE
                        && div.localForceRatio < 1.30f) {
                    div.stationPoint.set(div.otcOrder.station);
                } else if (enemyTrackable) {
                    DivisionFormationNavigator.computeFlankStation(engine, div, enemy, div.stationPoint, myGroup);
                    clampCarrierTaskForceEscortAdvance(engine, div, myGroup);
                } else if (div.underDirectEnemyOrder
                        && div.directTargetEnemyShip != null
                        && OtcAI.isShipVisibleToSide(engine, div.side, div.directTargetEnemyShip)) {
                    computeFallbackShipStandoffPoint(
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
                    boolean martyrCharge = isMartyrdomActive(div, myGroup, now);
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
                if (div.hasAdriftMember && !isMartyrdomActive(div, myGroup, now) && !div.isEliminateEnemyOrder()) {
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

    private static boolean isVentCoverCorridorBlockedByEnemy(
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

    private static void computeHaulOutToVentStation(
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
            if (distance(div.centroid, friend.centroid) <= 2550f * rScale
                    && distance(div.centroid, friendBehind) <= 2950f * rScale) {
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
            if (distance(div.centroid, fd.centroid) <= 1850f) {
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
            if (distance(mainPos, ePos) <= mainEngageThreshold) {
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
            DivisionMissionType mission = resolveActiveMission(div, now);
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
    private static void applyOtcAuthoritySpatialPrimitives(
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
                    float dCv = distance(div.centroid, cvAnchor.centroid);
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
                    && resolveActiveMission(div, now) != DivisionMissionType.SCOUTING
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
                float ownReach = resolveShipDirectFireReach(s, div);
                float selfPad = DivisionFormationNavigator.resolveEffectiveHullCollisionRadius(s);
                boolean shipBears = false;
                if (focusTrackable) {
                    float dF = distance(s.getLocation(), focus.getLocation());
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
                        if (distance(s.getLocation(), es.getLocation()) <= ownReach * 1.03f + selfPad + ePad) {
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
    private static void enforceWholeDivisionZoneCommitment(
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
        if (resolveActiveMission(div, now) == DivisionMissionType.STANDOFF_ENGAGEMENT
                || resolveActiveMission(div, now) == DivisionMissionType.SCOUTING) {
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
    private static float updateAndResolveStrikeQuietSideBearing(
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

    private static final int FRONTAGE_MAX_INTERVALS = 48;
    private static final float[] FRONTAGE_IV_CENTER = new float[FRONTAGE_MAX_INTERVALS];
    private static final float[] FRONTAGE_IV_HALF = new float[FRONTAGE_MAX_INTERVALS];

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
    private static float sampleFrontageThreatAt(CombatEngineAPI engine, int side, float x, float y, float rScale) {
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

    private static void negotiateDivisionFrontage(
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
            boolean sameCluster = allyNegotiates && distance(ePos, ally.claimedSectorTargetPos) <= clusterR;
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
                            && distance(div.centroid, ally.centroid) >= Math.max(640f * rScale, (div.spreadRadius + ally.spreadRadius) * 0.72f)) {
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
                if (allyNegotiates && !iYield && distance(ePos, ally.claimedSectorTargetPos) <= clusterR * 1.4f) continue;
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
        if (myGroup.fleetCentroid != null && distance(myGroup.fleetCentroid, ePos) > 300f) {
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

    private static float normalizeSignedDeg(float deg) {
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
                ? distance(div.stationPoint, div.zoneTargetAnchor)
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
                        && distance(div.claimedSectorTargetPos, ally.claimedSectorTargetPos) <= 1550f * rScale) {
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
                        ? distance(div.centroid, ally.centroid)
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

    private static int computeDivisionDeconflictPriority(DivisionState d) {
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
                || isMartyrdomActive(div, myGroup, now)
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
        float distToEnemy = distance(div.centroid, visEnemyPos);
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
                    && distance(div.centroid, div.setpieceIpPoint) <= (isRamDivisionForPass ? 380f : 460f);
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

    /**
     * Shared OTC <-> Division Commander contract for {@link OtcOrderType#FLANK} with entry/exit hysteresis so
     * {@link OtcBattlePlanner#assignDoublingSides} never issues a flank order that the subordinate immediately vetoes
     * into {@code keeping the line}.
     */
    public static boolean canAcceptOtcFlankOrder(
            CombatEngineAPI engine,
            DivisionState div,
            DivisionState target,
            BattleGroupState myGroup,
            OtcAuthority auth,
            boolean alreadyFlanking,
            float now) {
        if (div == null || target == null || auth == null || !auth.isBinding()) return false;
        if (!target.isCombatEffective() || !OtcAI.isDivisionVisibleToSide(engine, div.side, target)) return false;
        if ((now - div.lastBreakOffTimestamp) < 12f) return false;
        float fluxCeiling = alreadyFlanking ? 0.63f : 0.53f;
        if (div.avgFluxLevel >= fluxCeiling) return false;
        Vector2f flankEnemyPos = OtcAI.getVisibleCentroidForSide(engine, div.side, target);
        float corridorCeiling = alreadyFlanking ? 0.53f : 0.38f;
        if (BattlefieldFirepowerEvaluator.computeEnemySpawnCorridorDanger(myGroup, flankEnemyPos) >= corridorCeiling) {
            return false;
        }
        return true;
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
     * Cooperatively nudges ships in the division via ShipwideAIFlags.
     * Never overrides the player's manually piloted flagship or explicit player orders.
     */
    static void applyDivisionFlagsToShips(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup,
            float now) {

        ShipAPI playerShip = (engine != null) ? engine.getPlayerShip() : null;

        CombatFleetManagerAPI fm = (engine != null) ? engine.getFleetManager(div.side) : null;

        List<ShipAPI> alive = div.getAliveMembers();
        if (alive.isEmpty()) return;

        ShipAPI focusEnemyShip = updateDivisionConcentratedFocusTarget(engine, div, myGroup, now);
        StrikePlan plan = (myGroup != null) ? myGroup.strikePlan : null;

        DivisionIntentType scIntent = div.getEffectiveStrikeCraftIntent();
        DivisionState scTargetEnemyDiv = div.getEffectiveStrikeCraftTargetEnemyDivision();
        ShipAPI strikeFocusEnemyShip;
        if (div.underDirectStrikeCraftOrder
                && div.directStrikeCraftTargetShip != null
                && div.directStrikeCraftTargetShip.isAlive()
                && !div.directStrikeCraftTargetShip.isHulk()
                && OtcAI.isShipVisibleToSide(engine, div.side, div.directStrikeCraftTargetShip)) {
            strikeFocusEnemyShip = div.directStrikeCraftTargetShip;
        } else if (div.currentStrikeCraftIntent != null) {
            strikeFocusEnemyShip = VoidstrikeCoordinator.resolveVoidstrikeFocusShip(div);
            if (strikeFocusEnemyShip == null && scTargetEnemyDiv != null) {
                strikeFocusEnemyShip = pickFocusEnemyShip(
                        engine,
                        div.side,
                        scTargetEnemyDiv,
                        div.centroid,
                        BattlefieldFirepowerEvaluator.isDivisionUnderConvergence(myGroup, div),
                        myGroup,
                        div);
            }
            if (plan != null && plan.committed && plan.focusShip != null
                    && plan.focusShip.isAlive() && !plan.focusShip.isHulk()
                    && resolveActiveStrikeCraftMission(div, now) == StrikeCraftMissionType.ALPHA_STRIKE
                    && OtcAI.isShipVisibleToSide(engine, div.side, plan.focusShip)) {
                strikeFocusEnemyShip = plan.focusShip;
            }
        } else {
            strikeFocusEnemyShip = focusEnemyShip;
            if (strikeFocusEnemyShip == null
                    && !div.voidstrikeEgressActive
                    && scTargetEnemyDiv != null
                    && (div.voidstrikeStage == 1
                    || div.voidstrikeStage == 2
                    || div.activeVoidstrikeSortieNumber > 0
                    || scIntent == DivisionIntentType.LAUNCH_ALPHA_STRIKE
                    || scIntent == DivisionIntentType.MARSHAL_FOR_STRIKE
                    || scIntent == DivisionIntentType.FLY_CYCLIC_STRIKES
                    || VoidstrikeCoordinator.hasArmedStrikeCraftAirborne(div))) {
                strikeFocusEnemyShip = VoidstrikeCoordinator.resolveVoidstrikeFocusShip(div);
            }
        }

        VoidstrikeCoordinator.updateDivisionVoidstrikeStaging(div, myGroup, strikeFocusEnemyShip, now);
        ShipSystemCoordinator.updateDivisionSkillManeuverState(engine, div, myGroup, enemyGroup, focusEnemyShip, now);

        boolean outOfCombatMarch = DivisionFormationNavigator.isDivisionInOutOfCombatMarch(engine, div);
        float minSustainableSpeed = outOfCombatMarch
                ? DivisionFormationNavigator.computeDivisionSustainableSpeed(div, alive)
                : 1000f;
        float maxMemberSpeed = outOfCombatMarch
                ? DivisionFormationNavigator.computeDivisionMaxMemberSpeed(div, alive)
                : 0f;
        boolean paceMixedDivisionSpeed = outOfCombatMarch
                && alive.size() >= 2
                && (maxMemberSpeed - minSustainableSpeed) > 16f
                && maxMemberSpeed > minSustainableSpeed * 1.18f
                && (minSustainableSpeed < 105f || maxMemberSpeed > minSustainableSpeed * 1.38f);

        // Pre-scan for any division member requiring immediate extraction or adrift shield-screening so healthy division
        // mates step onto the interposing line-of-fire chord to cover and screen their vulnerable sister hull!
        ShipAPI extractingTeamMember = (div.hasAdriftMember
                && div.adriftMember != null
                && div.adriftMember.isAlive()
                && !div.adriftMember.isHulk())
                ? div.adriftMember
                : null;
        for (int i = 0; i < alive.size() && extractingTeamMember == null; i++) {
            ShipAPI cand = alive.get(i);
            if (cand == null || !cand.isAlive() || cand.isHulk()) continue;
            if (BattlefieldFirepowerEvaluator.isShipEnginesAdriftOrCrippled(cand)) {
                extractingTeamMember = cand;
                break;
            }
            if (div.detachedStragglerIds != null && div.detachedStragglerIds.contains(cand.getId())) continue;
            boolean ovl = cand.getFluxTracker() != null && cand.getFluxTracker().isOverloadedOrVenting();
            ShipSystemCoordinator.ShipSkillProfile csp = ShipSystemCoordinator.getSkillProfile(cand);
            boolean ramRecovering = csp.isDesignedToRam
                    && cand.getSystem() != null
                    && !cand.getSystem().isActive()
                    && !cand.getSystem().isChargeup()
                    && cand.getSystem().getCooldownRemaining() > 0.4f
                    && div.localEnemyStrength >= 10f
                    && (cand.getFluxLevel() >= 0.62f
                    || (cand.getHullLevel() < 0.62f && cand.getFluxLevel() >= 0.38f)
                    || (div.localForceRatio < 0.68f && cand.getFluxLevel() >= 0.48f));
            boolean candBreakingOff = ShipCaptainAI.isSurvivalBreakOffActive(cand);
            boolean candReliefSafe = cand.getId() != null
                    && div.shipRankStateByShipId.get(cand.getId()) == ShipRankState.RELIEF_SAFE
                    && (cand.getFluxLevel() >= 0.48f || cand.getHullLevel() < 0.62f);
            if (ovl || candBreakingOff || candReliefSafe || ramRecovering
                    || cand.getFluxLevel() >= 0.64f
                    || (cand.getHullLevel() < 0.55f && cand.getFluxLevel() >= 0.36f)) {
                extractingTeamMember = cand;
                break;
            }
        }

        div.directOrderShipIds.clear();
        // Spec 01 C2-INV-33: Run formation heading, persistent slot & double-line relief assignment ONCE per division
        // before per-ship early-exit skips so heading never freezes when alive.get(0) is player-piloted/skipped and
        // two ships can never claim the same slot index on the same tick.
        DivisionFormationNavigator.prepareDivisionFormationForTick(engine, div, myGroup, alive, now);
        for (int shipIdx = 0; shipIdx < alive.size(); shipIdx++) {
            ShipAPI ship = alive.get(shipIdx);

            if (OtcAI.isPlayerManuallyPiloting(engine, ship)) {
                div.fighterPullbackShipIds.remove(ship.getId());
                continue;
            }
            CombatTaskManagerAPI tm = (fm != null) ? fm.getTaskManager(ship.isAlly()) : null;
            if (hasExplicitCommandOrder(ship, div, myGroup, tm)) {
                if (ship.getId() != null) {
                    div.directOrderShipIds.add(ship.getId());
                }
                if (div.fighterPullbackShipIds.remove(ship.getId())
                        && !VoidstrikeCoordinator.analyzeCarrierBayComposition(ship).isAllTetheredZeroRange()) {
                    ship.setForceCarrierPullBackTime(0f);
                }
                continue;
            }

            ShipwideAIFlags flags = ship.getAIFlags();
            if (flags == null) continue;

            // Individual Ship Crisis Self-Preservation & Intra-Division Covered Extraction:
            //  1. If an individual ship is at >= 74% flux, overloaded/venting, critically hull-damaged under fire, or
            //     a ramming destroyer with its ram drive on cooldown at close range, extract it at full forward speed
            //     along a clear escape vector (unsetting MANEUVER_TARGET so it turns and burns away instead of reversing
            //     at 35% speed while facing enemy guns!).
            //  2. Healthy division mates step onto the interposing cover chord to screen the extracting ship!
            boolean martyrdom = isMartyrdomActive(div, myGroup, now)
                    || (myGroup.isPlayEnabled(OtcPlay.MARTYRDOM) && isVbiedOrFanaticHull(ship));
            ShipSystemCoordinator.ShipSkillProfile shipSkillProf = ShipSystemCoordinator.getSkillProfile(ship);
            boolean shipInRamCharge = shipSkillProf.isDesignedToRam
                    && div.rammingMode != PermanentDivisionManager.DivisionRammingMode.OFF
                    && div.currentIntent != DivisionIntentType.HAUL_OUT_TO_VENT
                    && div.currentIntent != DivisionIntentType.BREAK_OFF_AND_RETIRE
                    && div.currentIntent != DivisionIntentType.RUN_THE_GAUNTLET
                    && ship.getFluxLevel() < 0.74f
                    && ship.getHullLevel() > 0.38f
                    && ((ship.getSystem() != null && (ship.getSystem().isActive() || ship.getSystem().isChargeup()))
                    || (div.synchronizedSkillManeuverActive && div.synchronizedSkillStage > 0)
                    || (div.activeSetpieceAttack == DivisionSetpieceAttack.LANCE_CHARGE && div.setpieceStage > 0));

            boolean uncapturedObjAdvance = div.currentIntent == DivisionIntentType.TAKE_AND_HOLD
                    && div.targetObjective != null
                    && div.targetObjective.getLocation() != null
                    && div.targetObjective.getOwner() != div.side;
            boolean playerWaypointAdvance = div.currentIntent == DivisionIntentType.TAKE_AND_HOLD
                    && div.underDirectWaypointOrder
                    && div.activeWaypoint != null
                    && div.activeWaypoint.getLocation() != null;
            boolean advancingAheadOntoObjective = (uncapturedObjAdvance
                    && (div.underDirectObjectiveOrder
                    || distance(ship.getLocation(), div.targetObjective.getLocation())
                            <= distance(div.centroid, div.targetObjective.getLocation()) + 380f))
                    || (playerWaypointAdvance
                    && distance(ship.getLocation(), div.activeWaypoint.getLocation())
                            <= distance(div.centroid, div.activeWaypoint.getLocation()) + 520f);
            // Spec 01 C2-INV-30: Evaluate Captain Survival Horizon Break-Off BEFORE detached-straggler rejoin so a
            // breaking-off ship that drifts beyond stationKeepingRadius is NEVER hijacked into a low-flux RUN_QUICKLY
            // sprint with BACK_OFF stripped while still inside enemy guns!
            boolean captainSurvivalBreakOff = ShipCaptainAI.isSurvivalBreakOffActive(ship)
                    && !(div.currentIntent != null && div.currentIntent.isWithdrawalOrBreakout());

            // Spec 01 C2-INV-27: Autonomous ShipCaptainAI Isolated Rescue Authority.
            // When a cut-off ship is separated from its parent division by hostile TSFC threat (or critically detached
            // behind enemy lines), the division leader yields conn to ShipCaptainAI to safely pilot the ship to
            // friendly sanctuary waters and circle around the rear area until it reattaches to its parent division.
            boolean underIsolatedCaptainConn = !shipInRamCharge
                    && !advancingAheadOntoObjective
                    && !(captainSurvivalBreakOff && CombatPhysicsProfile.isInsideLiveEnemyGunEnvelope(engine, ship))
                    && ShipCaptainAI.evaluateAndApplyIsolatedCaptainRescue(
                            engine, ship, div, myGroup, enemyGroup, flags);
            if (underIsolatedCaptainConn) {
                div.stragglerSkirtSideByShipId.remove(ship.getId());
                if (ship.getAllWings() != null && !ship.getAllWings().isEmpty()) {
                    VoidstrikeCoordinator.dressShipStrikeCraftInFormation(ship, shipIdx, strikeFocusEnemyShip, div, myGroup, now);
                }
                continue;
            }

            boolean isDetachedStraggler = !shipInRamCharge
                    && !advancingAheadOntoObjective
                    && !captainSurvivalBreakOff
                    && div.detachedStragglerIds.contains(ship.getId());
            if (isDetachedStraggler) {
                // Detached straggler: route around any intervening enemy battle line out of contact to rejoin the Core Cluster,
                // without freezing the Core Cluster in CLOSE_UP!
                Vector2f rejoinGoal = (div.flagship != null && div.flagship.isAlive() && !div.flagship.isHulk()
                        && !div.detachedStragglerIds.contains(div.flagship.getId()))
                        ? div.flagship.getLocation()
                        : div.centroid;
                Float prevSideObj = div.stragglerSkirtSideByShipId.get(ship.getId());
                float prevSkirtSide = prevSideObj != null ? prevSideObj : div.routeSkirtSide;
                float[] chosenSide = new float[]{prevSkirtSide};
                Vector2f rejoinWaypoint = DivisionFormationNavigator.computeOutOfContactRoutePoint(
                        engine,
                        div.side,
                        ship.getLocation(),
                        rejoinGoal,
                        null,
                        null,
                        prevSkirtSide,
                        enemyGroup,
                        chosenSide);
                div.stragglerSkirtSideByShipId.put(ship.getId(), chosenSide[0]);

                flags.setFlag(AIFlags.DO_NOT_PURSUE, FLAG_TTL);
                flags.setFlag(AIFlags.CAMP_LOCATION, FLAG_TTL, rejoinWaypoint);
                // Spec 01 C2-INV-25: Sprint nose-toward the skirted rejoinWaypoint instead of setting BACK_OFF at low flux
                // whenever any enemy is within 1,450u (BACK_OFF reverses away from the nearest enemy and can pin a 0%-flux
                // straggler straight into the far map corner!). Only hold BACK_OFF during high-flux (>= 72%) shield recovery.
                if (ship.getFluxLevel() < 0.72f) {
                    flags.unsetFlag(AIFlags.MANEUVER_TARGET);
                    flags.unsetFlag(AIFlags.BACK_OFF);
                    flags.unsetFlag(AIFlags.HARASS_MOVE_IN);
                    flags.unsetFlag(AIFlags.PURSUING);
                    flags.setFlag(AIFlags.RUN_QUICKLY, FLAG_TTL * 1.4f);
                    flags.setFlag(AIFlags.MOVEMENT_DEST, FLAG_TTL * 1.4f, rejoinWaypoint);
                } else {
                    flags.setFlag(AIFlags.BACK_OFF, FLAG_TTL);
                }
                if (ship.getAllWings() != null && !ship.getAllWings().isEmpty()) {
                    VoidstrikeCoordinator.dressShipStrikeCraftInFormation(ship, shipIdx, strikeFocusEnemyShip, div, myGroup, now);
                }
                continue;
            } else {
                div.stragglerSkirtSideByShipId.remove(ship.getId());
            }

                // Active Helmsmanship Collision Avoidance (fleet-wide): prevent this ship's velocity vector from slamming
                // into any friendly ship in its own division or another division!
                applyActiveHelmsmanshipCollisionAvoidance(engine, ship, flags, alive, div, myGroup);

            float shipCurrEhp = BattlefieldFirepowerEvaluator.computeShipEffectiveHp(ship);
            float shipMaxEhp = BattlefieldFirepowerEvaluator.computeShipMaxEffectiveHp(ship);
            float shipEhpRatio = shipCurrEhp / Math.max(1f, shipMaxEhp);
            float hardFluxFrac = getHardFluxFraction(ship);

            boolean uncapturedDirectObjMarch = div.underDirectObjectiveOrder
                    && div.currentIntent == DivisionIntentType.TAKE_AND_HOLD
                    && div.targetObjective != null
                    && div.targetObjective.getOwner() != div.side;
            boolean uncapturedAssaultObjMarch = div.isAssaultObjectiveOrder()
                    && uncapturedDirectObjMarch;
            boolean shipAdrift = BattlefieldFirepowerEvaluator.isShipEnginesAdriftOrCrippled(ship);
            boolean slowFrontShieldAdriftUnderFire = shipAdrift
                    && BattlefieldFirepowerEvaluator.isSlowFrontShieldHull(ship)
                    && (div.localEnemyStrength >= 5f || div.hasRearBlinkOrFlankInfiltration || focusEnemyShip != null);
            // Spec 01 C2-INV-16 / C2-INV-30: captainSurvivalBreakOff already evaluated above straggler/isolated gates.
            boolean shipInPersonalCrisis = captainSurvivalBreakOff || isShipInPersonalCrisis(
                    ship, alive.size(), div, focusEnemyShip, shipSkillProf,
                    shipInRamCharge, martyrdom, uncapturedAssaultObjMarch, shipEhpRatio, hardFluxFrac);
            if (slowFrontShieldAdriftUnderFire || (shipInPersonalCrisis && shipAdrift && BattlefieldFirepowerEvaluator.isSlowFrontShieldHull(ship))) {
                // Spec 01 C2-INV-17: NEVER command a flamed-out / engine-crippled slow FRONT-shield hull (e.g. Champion)
                // to unset MANEUVER_TARGET and execute a RUN_QUICKLY tail-turn sprint — turning its unshielded stern
                // toward enemy guns while thrust is crippled is fatal! Keep its FRONT shield & guns trained onto the
                // highest-lethality attacker while backing out once nozzles reignite.
                ShipAPI adriftThreat = resolveShipAntiBlinkFocusOverride(ship, focusEnemyShip, div);
                flags.unsetFlag(AIFlags.DO_NOT_BACK_OFF);
                flags.unsetFlag(AIFlags.HARASS_MOVE_IN);
                flags.unsetFlag(AIFlags.PURSUING);
                flags.unsetFlag(AIFlags.RUN_QUICKLY);
                flags.unsetFlag(AIFlags.MOVEMENT_DEST);
                flags.setFlag(AIFlags.BACK_OFF, FLAG_TTL * 1.4f);
                flags.setFlag(AIFlags.DO_NOT_PURSUE, FLAG_TTL * 1.4f);
                if (adriftThreat != null && adriftThreat.isAlive() && !adriftThreat.isHulk()) {
                    directShipAndFightersOntoTarget(ship, flags, adriftThreat, div);
                }
                ShipCaptainAI.applyCombatBearingDiscipline(engine, ship, div, flags);
                if (ship.getAllWings() != null && !ship.getAllWings().isEmpty()) {
                    VoidstrikeCoordinator.dressShipStrikeCraftInFormation(ship, shipIdx, strikeFocusEnemyShip, div, myGroup, now);
                }
                continue;
            }
            if (shipInPersonalCrisis) {
                Vector2f extractGoal = computePersonalExtractionPoint(engine, ship, div, myGroup, focusEnemyShip);
                flags.unsetFlag(AIFlags.DO_NOT_BACK_OFF);
                flags.unsetFlag(AIFlags.HARASS_MOVE_IN);
                flags.unsetFlag(AIFlags.PURSUING);
                flags.setFlag(AIFlags.BACK_OFF, FLAG_TTL * 1.4f);
                flags.setFlag(AIFlags.DO_NOT_PURSUE, FLAG_TTL * 1.4f);
                boolean intactShieldUnderFire = ship.getShield() != null
                        && ship.getShield().getType() != com.fs.starfarer.api.combat.ShieldAPI.ShieldType.NONE
                        && (ship.getFluxTracker() == null || !ship.getFluxTracker().isOverloadedOrVenting())
                        && (CombatPhysicsProfile.isInsideLiveEnemyGunEnvelope(engine, ship)
                        || hasLiveThreatWithinRange(engine, ship, 2100f));
                if (intactShieldUnderFire) {
                    // Spec 01 C2-INV-30: Shielded warships extracting from inside live enemy weapon reach MUST keep
                    // shields forward and reverse/strafe out along the all-enemy TSFC escape vector — NEVER unset
                    // MANEUVER_TARGET and force RUN_QUICKLY + MOVEMENT_DEST (which causes a 180-deg stern-turn stall)!
                    flags.unsetFlag(AIFlags.RUN_QUICKLY);
                    flags.unsetFlag(AIFlags.MOVEMENT_DEST);
                    if (ship.getFluxLevel() < 0.70f) {
                        flags.setFlag(AIFlags.KEEP_SHIELDS_ON, FLAG_TTL * 1.2f);
                    }
                    if (focusEnemyShip != null && focusEnemyShip.isAlive() && !focusEnemyShip.isHulk()) {
                        directShipAndFightersOntoTarget(ship, flags, focusEnemyShip, div);
                    }
                    if (extractGoal != null) {
                        flags.setFlag(AIFlags.CAMP_LOCATION, FLAG_TTL, extractGoal);
                    }
                } else {
                    flags.unsetFlag(AIFlags.MANEUVER_TARGET);
                    flags.setFlag(AIFlags.RUN_QUICKLY, FLAG_TTL * 1.4f);
                    if (extractGoal != null) {
                        flags.setFlag(AIFlags.CAMP_LOCATION, FLAG_TTL, extractGoal);
                        flags.setFlag(AIFlags.MOVEMENT_DEST, FLAG_TTL, extractGoal);
                    }
                }
                if (ship.getAllWings() != null && !ship.getAllWings().isEmpty()) {
                    VoidstrikeCoordinator.dressShipStrikeCraftInFormation(ship, shipIdx, focusEnemyShip, div, myGroup, now);
                }
                continue;
            }

            Vector2f slotPos = DivisionFormationNavigator.computeShipFormationSlot(engine, ship, shipIdx, alive, div, myGroup, now);
            // Intra-Division Covering Screen & Active Line-Passing Relief (Spec 01 C2-INV-17 / C2-INV-30):
            // When a teammate is adrift, breaking off, or rotating into RELIEF_SAFE, healthy fresh sisters step
            // forward on an offset lateral chord to pass lines and absorb fire while their sister vents!
            boolean mateIsAdrift = extractingTeamMember != null
                    && BattlefieldFirepowerEvaluator.isShipEnginesAdriftOrCrippled(extractingTeamMember);
            ShipAPI coverThreatRef = (mateIsAdrift
                    && div.rearInfiltratorEnemyShip != null
                    && div.rearInfiltratorEnemyShip.isAlive()
                    && !div.rearInfiltratorEnemyShip.isHulk())
                    ? div.rearInfiltratorEnemyShip
                    : focusEnemyShip;
            boolean freshReliever = !mateIsAdrift && ship.getFluxLevel() < 0.40f && ship.getHullLevel() >= 0.72f;
            float maxCoverFlux = mateIsAdrift ? 0.62f : 0.46f;
            float minCoverHull = mateIsAdrift ? 0.55f : 0.68f;
            float maxCoverRadius = mateIsAdrift ? 1180f : (freshReliever ? 1350f : 760f);
            if (extractingTeamMember != null
                    && extractingTeamMember != ship
                    && coverThreatRef != null
                    && ship.getFluxLevel() < maxCoverFlux
                    && ship.getHullLevel() >= minCoverHull
                    && distance(ship.getLocation(), extractingTeamMember.getLocation()) <= maxCoverRadius) {
                Vector2f exLoc = extractingTeamMember.getLocation();
                Vector2f enLoc = coverThreatRef.getLocation();
                float cdx = enLoc.x - exLoc.x;
                float cdy = enLoc.y - exLoc.y;
                float clen = (float) Math.sqrt(cdx * cdx + cdy * cdy);
                if (clen > 140f) {
                    float minHullClear = Math.min(clen * 0.68f,
                            DivisionFormationNavigator.resolveEffectiveHullCollisionRadius(extractingTeamMember)
                            + DivisionFormationNavigator.resolveEffectiveHullCollisionRadius(ship) + 45f);
                    float coverDist = mateIsAdrift
                            ? Math.max(minHullClear, Math.min(320f, clen * 0.52f))
                            : Math.max(minHullClear, Math.min(310f, clen * 0.42f));
                    float latSign = ((shipIdx & 1) == 0) ? 1f : -1f;
                    // Keep lateral corridor clearance so the relieving sister passes alongside the withdrawing hull
                    // instead of parking dead on its stern!
                    float latSpread = (mateIsAdrift
                            ? Math.min(130f, ship.getCollisionRadius() * 0.85f)
                            : Math.max(115f, Math.min(210f, ship.getCollisionRadius() * 1.45f))) * latSign;
                    float ux = cdx / clen;
                    float uy = cdy / clen;
                    float coverX = exLoc.x + ux * coverDist + (-uy) * latSpread;
                    float coverY = exLoc.y + uy * coverDist + ux * latSpread;
                    float blend = mateIsAdrift ? 0.92f : (freshReliever ? 0.72f : 0.60f);
                    slotPos = new Vector2f(slotPos.x * (1f - blend) + coverX * blend, slotPos.y * (1f - blend) + coverY * blend);
                    if (mateIsAdrift) {
                        flags.setFlag(AIFlags.DO_NOT_PURSUE, FLAG_TTL);
                        if (distance(ship.getLocation(), slotPos) > 95f) {
                            flags.setFlag(AIFlags.CAMP_LOCATION, FLAG_TTL, slotPos);
                        }
                    }
                }
            }
            boolean crowdedByPeer = isShipCrowdedByDivisionPeer(ship, alive, div.stationSpacing * 0.72f);

            // Out-of-Combat Mixed-Division Speed Governor:
            // When marching out of combat in a mixed-speed division (e.g. Battle Division 1), govern faster ships that
            // have reached or passed the slowest core member's rank so the entire division advances coherently at the
            // greatest sustainable speed that all its ships can maintain! Once combat opens up, all bets are off.
            if (paceMixedDivisionSpeed
                    && !uncapturedDirectObjMarch
                    && !div.underDirectWaypointOrder
                    && ship.getMaxSpeed() > minSustainableSpeed + 4f) {
                applyOutOfCombatSpeedGovernor(ship, flags, slotPos, alive, div, minSustainableSpeed);
            }

            float distToDivCenter = distance(ship.getLocation(), div.centroid);
            boolean shipStraggling = !shipInRamCharge
                    && !uncapturedDirectObjMarch
                    && !advancingAheadOntoObjective
                    && div.coreMemberCount >= 2
                    && distToDivCenter > (div.stationKeepingRadius * 1.38f);

            // Bounded pursuit & cohesion leash: prevent lone ships from chasing bait 3000u away
            if (shipStraggling && div.currentIntent != DivisionIntentType.HARASSING_MISSILE_ATTACK
                    && div.currentIntent != DivisionIntentType.TOT_MISSILE_STRIKE
                    && div.currentIntent != DivisionIntentType.RUN_THE_GAUNTLET) {
                float[] chosenSide = new float[]{div.routeSkirtSide};
                Vector2f safeSlotPos = DivisionFormationNavigator.computeOutOfContactRoutePoint(
                        engine,
                        div.side,
                        ship.getLocation(),
                        slotPos,
                        null,
                        null,
                        div.routeSkirtSide,
                        enemyGroup,
                        chosenSide);
                flags.setFlag(AIFlags.DO_NOT_PURSUE, FLAG_TTL);
                flags.setFlag(AIFlags.CAMP_LOCATION, FLAG_TTL, safeSlotPos);
                if (ship.getAllWings() != null && !ship.getAllWings().isEmpty()) {
                    if (div.currentStrikeCraftIntent != null) {
                        applyIndependentStrikeCraftTargetFlags(ship, flags, strikeFocusEnemyShip, div);
                    } else if (isCarrierStandoffPosture(div, now)
                            && div.currentIntent != DivisionIntentType.FLY_COMBAT_SPACE_PATROL
                            && div.currentIntent != DivisionIntentType.HOLD_IN_RESERVE) {
                        applyCarrierBayTargetObservanceFlags(ship, flags, strikeFocusEnemyShip, div);
                    }
                    VoidstrikeCoordinator.dressShipStrikeCraftInFormation(ship, shipIdx, strikeFocusEnemyShip, div, myGroup, now);
                }
                continue;
            }

            ShipAPI shipFocusEnemy = resolveShipAntiBlinkFocusOverride(ship, focusEnemyShip, div);
            applyIntentFlagsToShip(engine, ship, shipIdx, flags, slotPos, crowdedByPeer, shipFocusEnemy, div, myGroup, enemyGroup, now);
            applyIndependentStrikeCraftTargetFlags(ship, flags, strikeFocusEnemyShip, div);
            VoidstrikeCoordinator.dressShipStrikeCraftInFormation(ship, shipIdx, strikeFocusEnemyShip, div, myGroup, now);
        }
    }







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
                if (distance(objLoc, ePos) <= enemyReach || distance(div.centroid, ePos) <= 2300f) {
                    return true;
                }
            }
        }
        return false;
    }

    static void applyIntentFlagsToShip(
            CombatEngineAPI engine,
            ShipAPI ship,
            int shipIdx,
            ShipwideAIFlags flags,
            Vector2f slotPos,
            boolean crowdedByPeer,
            ShipAPI focusEnemyShip,
            DivisionState div,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup,
            float now) {

        DivisionFormation activeForm = div.activeFormation != null
                ? div.activeFormation
                : DivisionFormation.LINE_ABREAST;
        boolean structuredFormation = (activeForm != DivisionFormation.NONE) && (div.getAliveMembers().size() >= 2);
        DivisionMovementStickiness stickiness = div.activeMovementStickiness != null
                ? div.activeMovementStickiness
                : DivisionMovementStickiness.fromStationKeepingMult(div.stationKeepingMult);
        div.activeMovementStickiness = stickiness;

        float dressTol = structuredFormation
                ? Math.max(150f, div.stationSpacing * 0.34f * Math.max(0.75f, stickiness.stationKeepingMult))
                : Math.max(480f, div.stationSpacing * 0.90f);
        final float individualEngageHorizon;
        final float rawCombatSlotLeash;
        switch (stickiness) {
            case STRICT:
                individualEngageHorizon = Math.max(1350f, div.standoffRange * 1.25f);
                rawCombatSlotLeash = dressTol * 1.35f;
                break;
            case LOOSE:
                individualEngageHorizon = Math.max(2050f, div.standoffRange * 1.75f);
                rawCombatSlotLeash = dressTol * 2.65f;
                break;
            case FREE:
                individualEngageHorizon = Math.max(2600f, div.standoffRange * 2.25f);
                rawCombatSlotLeash = Float.MAX_VALUE;
                break;
            case BALANCED:
            default:
                individualEngageHorizon = Math.max(1650f, div.standoffRange * 1.45f);
                rawCombatSlotLeash = dressTol * 1.95f;
                break;
        }
        final float combatSlotLeash = (div.activeSetpieceAttack != null
                && div.activeSetpieceAttack != DivisionSetpieceAttack.NONE
                && div.setpieceStage > 0
                && structuredFormation)
                ? Math.min(rawCombatSlotLeash, Math.max(150f, dressTol * 1.15f))
                : rawCombatSlotLeash;
        float shipDistToEnemy = (focusEnemyShip != null)
                ? distance(ship.getLocation(), focusEnemyShip.getLocation())
                : Float.MAX_VALUE;
        float nearestEnemyDist = computeNearestVisibleEnemyShipDist(
                engine, div.side, ship.getLocation(), div.targetEnemyDivision, enemyGroup, focusEnemyShip);
        float effectiveContactDist = Math.min(shipDistToEnemy, nearestEnemyDist);
        boolean structuredStrikeEnvelop = structuredFormation
                && div.activeZoneRegime == DivisionModel.DivisionZoneRegime.STRIKE_ENVELOP
                && div.activeFormation == DivisionFormation.REVERSE_SEMICIRCLE;
        div.inIndividualCombatMovementMode = !structuredStrikeEnvelop
                && (focusEnemyShip != null && effectiveContactDist <= individualEngageHorizon);

        if (applyZoneVentingAndRankReliefFlags(engine, ship, flags, slotPos, focusEnemyShip, div, myGroup, effectiveContactDist, now)) {
            return;
        }
        if (tryApplyActiveRammerFlags(ship, flags, div)) {
            return;
        }
        if (tryApplyDeathBlastStandClearFlags(ship, flags, focusEnemyShip, div, myGroup, now)) {
            return;
        }

        if (!div.currentIntent.isWithdrawalOrBreakout()
                && !div.detachedStragglerIds.contains(ship.getId())) {
            flags.unsetFlag(AIFlags.MOVEMENT_DEST);
        }

        switch (div.currentIntent) {
            case FORM_LINE_AND_FIX:
                applyFormLineAndFixFlags(
                        engine, ship, flags, slotPos, crowdedByPeer, focusEnemyShip, div, myGroup,
                        structuredFormation, dressTol, combatSlotLeash, effectiveContactDist);
                break;

            case MARSHAL_FOR_STRIKE:
                flags.setFlag(AIFlags.DO_NOT_PURSUE, FLAG_TTL);
                flags.setFlag(AIFlags.DELAY_STRIKE_FIRE, FLAG_TTL);
                if (focusEnemyShip != null
                        && distance(ship.getLocation(), focusEnemyShip.getLocation()) <= Math.max(1850f, div.avgEngageRange * 1.22f)) {
                    directShipAndFightersOntoTarget(ship, flags, focusEnemyShip, div);
                }
                if ((focusEnemyShip == null || distance(ship.getLocation(), focusEnemyShip.getLocation()) > Math.max(1100f, div.avgEngageRange * 1.12f))
                        && (distance(ship.getLocation(), slotPos) > 300f || crowdedByPeer)) {
                    flags.setFlag(AIFlags.CAMP_LOCATION, FLAG_TTL, slotPos);
                }
                break;

            case GIVE_GENERAL_CHASE:
                applyGiveGeneralChaseFlags(ship, flags, slotPos, focusEnemyShip, div, myGroup);
                break;

            case HARASSING_MISSILE_ATTACK:
            case TOT_MISSILE_STRIKE:
                applyMissileStrikeFlags(
                        engine, ship, flags, slotPos, focusEnemyShip, div, myGroup,
                        structuredFormation, combatSlotLeash, now);
                break;

            case TOT_ALPHA_STRIKE:
                applyTotAlphaStrikeFlags(engine, ship, shipIdx, flags, slotPos, focusEnemyShip, div, myGroup, dressTol, now);
                break;

            case PRESS_HOME:
                applyPressHomeFlags(engine, ship, shipIdx, flags, slotPos, focusEnemyShip, div, myGroup, structuredFormation, dressTol, now);
                break;

            case RUN_THE_GAUNTLET:
                applyRunTheGauntletFlags(ship, flags, slotPos, div);
                break;

            case BREAK_OFF_AND_RETIRE:
            case HAUL_OUT_TO_VENT:
                applyCoordinatedExtractionFlags(engine, ship, shipIdx, flags, slotPos, focusEnemyShip, div);
                break;

            case TRADE_SPACE_FOR_TIME:
            case FEIGNED_RETREAT: {
                float wScaleKite = CombatPhysicsProfile.getWeaponRangeScale(engine);
                boolean shortRangeKitePack = isShortRangeStrikePackDivision(div, wScaleKite)
                        && div.engagementEnvelopeValid
                        && !div.strikePackWaveActive;
                flags.unsetFlag(AIFlags.DO_NOT_BACK_OFF);
                flags.unsetFlag(AIFlags.HARASS_MOVE_IN);
                flags.unsetFlag(AIFlags.PURSUING);
                flags.setFlag(AIFlags.DO_NOT_PURSUE, FLAG_TTL);
                if (focusEnemyShip != null) {
                    directShipAndFightersOntoTarget(ship, flags, focusEnemyShip, div);
                    float distToEnemy = distance(ship.getLocation(), focusEnemyShip.getLocation());
                    float kiteClearFloor = shortRangeKitePack
                            ? (div.zoneRearSanctuaryRadius * 0.92f)
                            : Math.max(div.standoffRange * 0.90f,
                                    (div.targetEnemyDivision != null && div.standoffRange < 750f * wScaleKite)
                                            ? Math.min(1250f * wScaleKite, div.targetEnemyDivision.avgEngageRange * 0.92f)
                                            : 0f);
                    if (distToEnemy < kiteClearFloor || div.currentIntent == DivisionIntentType.FEIGNED_RETREAT) {
                        flags.setFlag(AIFlags.BACK_OFF, FLAG_TTL);
                    }
                } else if (shortRangeKitePack && slotPos != null) {
                    flags.setFlag(AIFlags.BACK_OFF, FLAG_TTL);
                }
                if (slotPos != null && (shortRangeKitePack || distance(ship.getLocation(), slotPos) > 220f)) {
                    flags.setFlag(AIFlags.CAMP_LOCATION, FLAG_TTL, slotPos);
                    if (shortRangeKitePack) {
                        flags.setFlag(AIFlags.MOVEMENT_DEST, FLAG_TTL, slotPos);
                    }
                }
                break;
            }

            case TAKE_SCREENING_STATION: {
                ShipAPI screenTarget = (div.targetFriendlyDivision != null
                        && div.targetFriendlyDivision.rearInfiltratorEnemyShip != null
                        && div.targetFriendlyDivision.rearInfiltratorEnemyShip.isAlive()
                        && !div.targetFriendlyDivision.rearInfiltratorEnemyShip.isHulk())
                        ? div.targetFriendlyDivision.rearInfiltratorEnemyShip
                        : focusEnemyShip;
                boolean rearInfiltratorActive = div.targetFriendlyDivision != null
                        && div.targetFriendlyDivision.rearInfiltratorEnemyShip != null
                        && div.targetFriendlyDivision.rearInfiltratorEnemyShip.isAlive()
                        && !div.targetFriendlyDivision.rearInfiltratorEnemyShip.isHulk();
                float distToScreenTgt = (screenTarget != null)
                        ? distance(ship.getLocation(), screenTarget.getLocation())
                        : Float.MAX_VALUE;
                float distToSlot = distance(ship.getLocation(), slotPos);
                if (screenTarget != null
                        && distToScreenTgt < Math.max(2400f, div.avgEngageRange * 1.45f)) {
                    directShipAndFightersOntoTarget(ship, flags, screenTarget, div);
                }
                // Active forward screen: when no rear infiltrator threatens our guarded line and the enemy is
                // within tactical support reach, let fresh screening warships advance to gun range instead of
                // sitting idle behind the heavy line with DO_NOT_PURSUE!
                boolean activeScreenFireSupport = !rearInfiltratorActive
                        && screenTarget != null
                        && distToScreenTgt <= Math.max(2600f, div.avgEngageRange * 1.65f)
                        && distToSlot <= Math.max(1650f, div.stationSpacing * 3.0f)
                        && ship.getFluxLevel() < 0.54f;
                if (activeScreenFireSupport && distToScreenTgt > Math.max(600f, div.avgEngageRange * 0.92f)) {
                    flags.unsetFlag(AIFlags.DO_NOT_PURSUE);
                    flags.setFlag(AIFlags.HARASS_MOVE_IN, FLAG_TTL);
                } else {
                    flags.setFlag(AIFlags.DO_NOT_PURSUE, FLAG_TTL);
                }
                if (!activeScreenFireSupport
                        && (distToSlot > (structuredFormation ? dressTol : Math.max(260f, div.stationSpacing * 0.55f))
                        || (!structuredFormation && crowdedByPeer && (screenTarget == null || distToScreenTgt > 1300f)))) {
                    flags.setFlag(AIFlags.CAMP_LOCATION, FLAG_TTL, slotPos);
                }
                break;
            }

            case REINFORCE_DIVISION: {
                ShipAPI reinforceTarget = (div.targetFriendlyDivision != null
                        && div.targetFriendlyDivision.rearInfiltratorEnemyShip != null
                        && div.targetFriendlyDivision.rearInfiltratorEnemyShip.isAlive()
                        && !div.targetFriendlyDivision.rearInfiltratorEnemyShip.isHulk())
                        ? div.targetFriendlyDivision.rearInfiltratorEnemyShip
                        : focusEnemyShip;
                if (reinforceTarget != null
                        && distance(ship.getLocation(), reinforceTarget.getLocation()) < Math.max(1850f, div.avgEngageRange * 1.30f)) {
                    directShipAndFightersOntoTarget(ship, flags, reinforceTarget, div);
                }
                if (div.targetFriendlyDivision != null && div.targetFriendlyDivision.shipNeedingHelp != null
                        && div.targetFriendlyDivision.shipNeedingHelp.isAlive()
                        && shipIdx == 0) {
                    flags.setFlag(AIFlags.ESCORT_OTHER_SHIP, FLAG_TTL, div.targetFriendlyDivision.shipNeedingHelp);
                } else {
                    flags.setFlag(AIFlags.CAMP_LOCATION, FLAG_TTL, slotPos);
                }
                break;
            }

            case WORK_FLANK:
                applyWorkFlankFlags(
                        engine, ship, flags, slotPos, crowdedByPeer, focusEnemyShip, div, myGroup,
                        structuredFormation, dressTol, individualEngageHorizon, combatSlotLeash, effectiveContactDist, now);
                break;

            case TAKE_AND_HOLD:
                applyTakeAndHoldFlags(
                        engine, ship, shipIdx, flags, slotPos, crowdedByPeer, focusEnemyShip,
                        div, myGroup, enemyGroup, structuredFormation, dressTol,
                        individualEngageHorizon, combatSlotLeash, effectiveContactDist, now);
                break;

            case HOLD_IN_RESERVE:
                if (distance(ship.getLocation(), slotPos) > (structuredFormation ? dressTol : Math.max(320f, div.stationSpacing * 0.65f)) || crowdedByPeer) {
                    flags.setFlag(AIFlags.CAMP_LOCATION, FLAG_TTL, slotPos);
                }
                break;

            case CLOSE_UP:
                flags.setFlag(AIFlags.DO_NOT_PURSUE, FLAG_TTL);
                if (distance(ship.getLocation(), slotPos) > Math.max(200f, div.stationSpacing * 0.42f) || crowdedByPeer) {
                    flags.setFlag(AIFlags.CAMP_LOCATION, FLAG_TTL, slotPos);
                }
                break;

            case FLY_ARMED_RECONNAISSANCE:
            case LAUNCH_SEARCH_AND_DESTROY:
            case FLY_FIGHTER_SWEEP:
            case FLY_COMBAT_SPACE_PATROL:
            case FLY_CYCLIC_STRIKES:
            case LAUNCH_DECKLOAD_STRIKE:
            case LAUNCH_ALPHA_STRIKE:
                applyCarrierIntentFlags(ship, flags, slotPos, crowdedByPeer, focusEnemyShip, div, myGroup, effectiveContactDist);
                break;

            case CLOSE_AND_ENGAGE:
            default:
                applyCloseAndEngageFlags(
                        engine, ship, shipIdx, flags, slotPos, crowdedByPeer, focusEnemyShip, div, myGroup,
                        structuredFormation, dressTol, individualEngageHorizon, combatSlotLeash, effectiveContactDist, now);
                break;
        }
        // Kill-Press Pursuit Discipline (Spec 01 C2-INV-16 & C2-INV-34): when a healthy warship (< 50% flux, >= 48% hull)
        // has a pressured, high-flux (>= 56%), overloaded, venting, or crippled focus target directly in gun reach,
        // drop DO_NOT_PURSUE and press ONLY when pursuit into enemy space is permissible under C2-INV-16, the ship/
        // division is neither cautious nor standoff-locked, and we are clear of deep U-pockets / enemy spawn corridors.
        if (focusEnemyShip != null
                && focusEnemyShip.isAlive()
                && !focusEnemyShip.isHulk()
                && !ShipCaptainAI.isSurvivalBreakOffActive(ship)
                && !ShipCaptainAI.isBearingHoldActive(ship)
                && !flags.hasFlag(AIFlags.BACK_OFF)
                && !div.currentIntent.isWithdrawalOrBreakout()
                && (div.currentIntent != DivisionIntentType.TAKE_AND_HOLD || div.isAssaultObjectiveOrder())
                && div.currentIntent != DivisionIntentType.TAKE_SCREENING_STATION
                && div.currentIntent != DivisionIntentType.HOLD_IN_RESERVE
                && div.currentIntent != DivisionIntentType.CLOSE_UP
                && div.currentIntent != DivisionIntentType.MARSHAL_FOR_STRIKE
                && div.currentIntent != DivisionIntentType.TRADE_SPACE_FOR_TIME
                && div.currentIntent != DivisionIntentType.FEIGNED_RETREAT
                && (div.archetype == null || !div.archetype.isCarrierArchetype())
                && !ship.isFrigate()
                && ship.getFluxLevel() < 0.50f
                && ship.getHullLevel() >= 0.48f
                && div.localForceRatio >= 0.72f
                && div.crossfireCordonIndex < 0.40f
                && !div.inEnemyReinforcementHazard
                && div.activeNegationVetoTag == null
                && !isEnemyShipNearLethalDeathBlast(ship, div, focusEnemyShip)) {
            DivisionMissionType kpMission = resolveActiveMission(div, now);
            boolean kpStandoffLocked = kpMission == DivisionMissionType.STANDOFF_ENGAGEMENT
                    || kpMission == DivisionMissionType.SCOUTING
                    || div.isRefusedWingScreen
                    || div.wolfpackLureRole
                    || (div.hasExplicitCustomStandoff
                    && kpMission != DivisionMissionType.CLOSE_ACTION
                    && kpMission != DivisionMissionType.MARTYRDOM)
                    || (myGroup != null
                    && myGroup.engagementDiscipline == PermanentDivisionManager.EngagementDiscipline.SKIRMISH_WITHDRAW
                    && kpMission != DivisionMissionType.CLOSE_ACTION);
            boolean kpCautiousPosture = BattlefieldFirepowerEvaluator.resolveEffectivePursuitAggression(
                    ship, div, kpStandoffLocked) <= 0.82f;
            CombatEngineAPI kpEng = (engine != null) ? engine : com.fs.starfarer.api.Global.getCombatEngine();
            boolean kpPursuitPermissible = !kpStandoffLocked
                    && !kpCautiousPosture
                    && BattlefieldFirepowerEvaluator.isPursuitIntoEnemySpacePermissible(
                            kpEng, div, myGroup, ship, focusEnemyShip.getLocation(),
                            focusEnemyShip, div.targetEnemyDivision, false);
            if (kpPursuitPermissible) {
                boolean tgtOverloadedOrVenting = focusEnemyShip.getFluxTracker() != null
                        && focusEnemyShip.getFluxTracker().isOverloadedOrVenting();
                boolean tgtPressured = tgtOverloadedOrVenting
                        || focusEnemyShip.getFluxLevel() >= 0.56f
                        || focusEnemyShip.getHullLevel() <= 0.42f;
                float killPressReach = Math.max(1550f, div.avgEngageRange * 1.28f);
                float dFocusNow = distance(ship.getLocation(), focusEnemyShip.getLocation());
                if (tgtPressured && dFocusNow <= killPressReach) {
                    flags.unsetFlag(AIFlags.DO_NOT_PURSUE);
                    flags.setFlag(AIFlags.HARASS_MOVE_IN, FLAG_TTL);
                    if (dFocusNow > Math.max(480f, div.standoffRange * 0.72f)) {
                        flags.unsetFlag(AIFlags.CAMP_LOCATION);
                    }
                }
            }
        }
        applyFrontageTransitFlags(engine, ship, flags, slotPos, div, myGroup, now);
        ShipCaptainAI.applyCombatBearingDiscipline(engine, ship, div, flags);
    }

    /**
     * Spec 01 C2-INV-35/37: Returns true when {@code ship} belongs to a division holding a negotiated frontage slot
     * and the ship's current bearing from the target is outside {@code max(14 deg, halfSpan)} (Regime 2 transit).
     */
    private static boolean isShipOffNegotiatedFrontage(
            CombatEngineAPI engine,
            ShipAPI ship,
            DivisionState div,
            BattleGroupState myGroup,
            float now) {
        if (ship == null || div == null || myGroup == null) return false;
        if (myGroup.authority == OtcAuthority.POSITIVE_CONTROL) return false;
        if (!div.frontageSlotActive || now - div.frontageHeldTime > 1.0f) return false;
        DivisionIntentType intent = div.currentIntent;
        if (intent != DivisionIntentType.PRESS_HOME && intent != DivisionIntentType.CLOSE_AND_ENGAGE
                && intent != DivisionIntentType.WORK_FLANK && intent != DivisionIntentType.TOT_ALPHA_STRIKE
                && intent != DivisionIntentType.FORM_LINE_AND_FIX) {
            return false;
        }
        if (div.isUnderAnyPlayerCommandOrder() || OtcAI.isFullAssaultActive(engine, myGroup)) return false;
        Vector2f tgt = div.claimedSectorTargetPos;
        if (tgt == null || (tgt.x == 0f && tgt.y == 0f)) return false;
        Vector2f loc = ship.getLocation();
        if (loc == null) return false;
        float dx = loc.x - tgt.x;
        float dy = loc.y - tgt.y;
        float r = (float) Math.sqrt(dx * dx + dy * dy);
        float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        if (r < 120f || r > 2800f * rScale) return false;
        float shipBearing = CombatPhysicsProfile.fastAtan2Deg(dy, dx);
        float offFrontage = Math.abs(normalizeSignedDeg(shipBearing - div.frontageHeldBearingDeg));
        return offFrontage > Math.max(14f, div.claimedSectorHalfSpanDeg);
    }

    /**
     * Spec 01 C2-INV-35/37 (Regime 2 — Off-Frontage Transit): a division that negotiated frontage off a masked
     * bearing sails to that frontage before it closes on its focus ship. Never clobbers Regime 1 Captain Safety or
     * Bearing-Hold Overrides.
     */
    private static void applyFrontageTransitFlags(
            CombatEngineAPI engine,
            ShipAPI ship,
            ShipwideAIFlags flags,
            Vector2f slotPos,
            DivisionState div,
            BattleGroupState myGroup,
            float now) {
        if (ship == null || flags == null || slotPos == null || div == null || myGroup == null) return;
        if (ShipCaptainAI.isSurvivalBreakOffActive(ship) || ShipCaptainAI.isBearingHoldActive(ship)) return;
        if (flags.hasFlag(AIFlags.BACK_OFF) || ship.getFluxLevel() >= 0.62f) return;
        if (!isShipOffNegotiatedFrontage(engine, ship, div, myGroup, now)) return; // on our frontage: engage normally
        flags.setFlag(AIFlags.CAMP_LOCATION, FLAG_TTL, slotPos);
        flags.setFlag(AIFlags.MOVEMENT_DEST, FLAG_TTL, slotPos);
        flags.unsetFlag(AIFlags.MOVEMENT_DEST_WHILE_SIDETRACKED);
        flags.unsetFlag(AIFlags.HARASS_MOVE_IN);
        flags.setFlag(AIFlags.DO_NOT_PURSUE, FLAG_TTL);
    }

    /**
     * Spec 01 C2-INV-37 (Wave 3.3 — Regime 3: On-Frontage Active Combat Cooperation):
     * Transitions an on-frontage combat warship cleanly off hard {@code CAMP_LOCATION} ({@code maneuvers.U}) onto
     * vanilla {@code BasicShipAI}'s {@code StrafeTargetManeuverV2}, guiding formation drift, range band, broadside
     * presentation, ToT strike-fire discipline, and offensive ship systems cooperatively via
     * {@code MOVEMENT_DEST_WHILE_SIDETRACKED}, {@code BACK_OFF_MIN_RANGE}/{@code BACK_OFF_MAX_RANGE},
     * {@code PREFER_LEFT_BROADSIDE}/{@code PREFER_RIGHT_BROADSIDE}, {@code DELAY_STRIKE_FIRE}, and
     * {@code TARGET_FOR_SHIP_SYSTEM}. Preserves Regime 1 (Captain Safety / Bearing-Hold) and Regime 2 (Off-Frontage
     * Transit / Structured Dress-Up) strictly untouched.
     */
    private static void applyOnFrontageBasicAiCooperationFlags(
            CombatEngineAPI engine,
            ShipAPI ship,
            ShipwideAIFlags flags,
            Vector2f slotPos,
            ShipAPI focusEnemyShip,
            DivisionState div,
            BattleGroupState myGroup,
            float minRangeFloor,
            float preferredMaxRange,
            boolean releaseCampLocation,
            boolean delayStrikeFire,
            float now) {
        if (ship == null || flags == null || div == null) return;
        if (ShipCaptainAI.isSurvivalBreakOffActive(ship) || ShipCaptainAI.isBearingHoldActive(ship)) return;
        if (div.archetype != null
                && (div.archetype.isCarrierArchetype() || div.archetype == DivisionArchetype.SERVICE_GROUP)) {
            return;
        }
        if (focusEnemyShip == null || !focusEnemyShip.isAlive() || focusEnemyShip.isHulk()) return;
        if (isShipOffNegotiatedFrontage(engine, ship, div, myGroup, now)) return;

        if (releaseCampLocation) {
            flags.unsetFlag(AIFlags.CAMP_LOCATION);
        }
        if (slotPos != null) {
            flags.setFlag(AIFlags.MOVEMENT_DEST_WHILE_SIDETRACKED, FLAG_TTL, slotPos);
        }

        float wScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        float minBand = Math.max(160f * wScale, minRangeFloor);
        float maxBand = Math.max(minBand + 140f * wScale, preferredMaxRange);
        flags.setFlag(AIFlags.BACK_OFF_MIN_RANGE, FLAG_TTL, Float.valueOf(minBand));
        flags.setFlag(AIFlags.BACK_OFF_MAX_RANGE, FLAG_TTL, Float.valueOf(maxBand));

        int broadsideSide = BattlefieldFirepowerEvaluator.computePreferredBroadsideSide(ship);
        if (broadsideSide < 0) {
            flags.unsetFlag(AIFlags.PREFER_RIGHT_BROADSIDE);
            flags.setFlag(AIFlags.PREFER_LEFT_BROADSIDE, FLAG_TTL);
        } else if (broadsideSide > 0) {
            flags.unsetFlag(AIFlags.PREFER_LEFT_BROADSIDE);
            flags.setFlag(AIFlags.PREFER_RIGHT_BROADSIDE, FLAG_TTL);
        } else {
            flags.unsetFlag(AIFlags.PREFER_LEFT_BROADSIDE);
            flags.unsetFlag(AIFlags.PREFER_RIGHT_BROADSIDE);
        }

        if (delayStrikeFire) {
            flags.setFlag(AIFlags.DELAY_STRIKE_FIRE, FLAG_TTL);
        } else {
            flags.unsetFlag(AIFlags.DELAY_STRIKE_FIRE);
        }

        ShipSystemCoordinator.ShipSkillProfile sp = ShipSystemCoordinator.getSkillProfile(ship);
        boolean eligibleForSysTarget = !delayStrikeFire
                && div.activeNegationVetoTag == null
                && !flags.hasFlag(AIFlags.BACK_OFF)
                && ship.getSystem() != null
                && sp != null
                && sp.acceptsShipSystemTarget;
        if (eligibleForSysTarget) {
            flags.setFlag(AIFlags.TARGET_FOR_SHIP_SYSTEM, FLAG_TTL, focusEnemyShip);
        } else if (delayStrikeFire || div.activeNegationVetoTag != null || flags.hasFlag(AIFlags.BACK_OFF)) {
            flags.unsetFlag(AIFlags.TARGET_FOR_SHIP_SYSTEM);
        }
    }

    private static boolean tryApplyActiveRammerFlags(
            ShipAPI ship,
            ShipwideAIFlags flags,
            DivisionState div) {
        ShipSystemCoordinator.ShipSkillProfile ramCheckProf = ShipSystemCoordinator.getSkillProfile(ship);
        boolean shipActivelyRammingOrCharging = ramCheckProf.isDesignedToRam
                && div.rammingMode != PermanentDivisionManager.DivisionRammingMode.OFF
                && ((ship.getSystem() != null && (ship.getSystem().isActive() || ship.getSystem().isChargeup()))
                || (div.synchronizedSkillManeuverActive && div.synchronizedSkillStage > 0)
                || (div.activeSetpieceAttack == DivisionSetpieceAttack.LANCE_CHARGE && div.setpieceStage > 0));
        if (shipActivelyRammingOrCharging
                && div.currentIntent != DivisionIntentType.HAUL_OUT_TO_VENT
                && div.currentIntent != DivisionIntentType.BREAK_OFF_AND_RETIRE
                && div.currentIntent != DivisionIntentType.RUN_THE_GAUNTLET
                && ship.getFluxLevel() < 0.78f
                && ship.getHullLevel() > 0.35f) {
            flags.unsetFlag(AIFlags.BACK_OFF);
            flags.unsetFlag(AIFlags.DO_NOT_PURSUE);
            flags.setFlag(AIFlags.DO_NOT_BACK_OFF, FLAG_TTL);
            flags.setFlag(AIFlags.HARASS_MOVE_IN, FLAG_TTL);
            flags.setFlag(AIFlags.PURSUING, FLAG_TTL);
            return true;
        }
        return false;
    }

    private static boolean tryApplyDeathBlastStandClearFlags(
            ShipAPI ship,
            ShipwideAIFlags flags,
            ShipAPI focusEnemyShip,
            DivisionState div,
            BattleGroupState myGroup,
            float now) {
        if (isMartyrdomActive(div, myGroup, now)
                || focusEnemyShip == null
                || !isEnemyShipNearLethalDeathBlast(ship, div, focusEnemyShip)) {
            return false;
        }
        boolean enemyCap = focusEnemyShip.isCapital() || focusEnemyShip.getHullSize() == ShipAPI.HullSize.CAPITAL_SHIP;
        float blastMult = CombatPhysicsProfile.resolveExplosionRadiusMult(focusEnemyShip);
        float blastSafeDist = DivisionFormationNavigator.resolveEffectiveHullCollisionRadius(focusEnemyShip)
                + DivisionFormationNavigator.resolveEffectiveHullCollisionRadius(ship)
                + (enemyCap ? 480f : 310f) * blastMult;
        if (distance(ship.getLocation(), focusEnemyShip.getLocation()) >= blastSafeDist) {
            return false;
        }
        Vector2f clearPt = computeRadialStandClearPoint(ship, focusEnemyShip, blastSafeDist + 90f);
        flags.unsetFlag(AIFlags.DO_NOT_BACK_OFF);
        flags.unsetFlag(AIFlags.HARASS_MOVE_IN);
        flags.unsetFlag(AIFlags.PURSUING);
        flags.setFlag(AIFlags.DO_NOT_PURSUE, FLAG_TTL);
        flags.setFlag(AIFlags.BACK_OFF, FLAG_TTL);
        flags.setFlag(AIFlags.RUN_QUICKLY, FLAG_TTL);
        flags.setFlag(AIFlags.CAMP_LOCATION, FLAG_TTL, clearPt);
        flags.setFlag(AIFlags.MOVEMENT_DEST, FLAG_TTL, clearPt);
        return true;
    }

    private static void applyRunTheGauntletFlags(
            ShipAPI ship,
            ShipwideAIFlags flags,
            Vector2f slotPos,
            DivisionState div) {
        flags.unsetFlag(AIFlags.MANEUVER_TARGET);
        flags.unsetFlag(AIFlags.BACK_OFF);
        flags.unsetFlag(AIFlags.HARASS_MOVE_IN);
        flags.unsetFlag(AIFlags.PURSUING);
        flags.setFlag(AIFlags.DO_NOT_BACK_OFF, FLAG_TTL * 1.5f);
        flags.setFlag(AIFlags.RUN_QUICKLY, FLAG_TTL * 1.5f);
        flags.setFlag(AIFlags.DO_NOT_PURSUE, FLAG_TTL * 1.5f);
        Vector2f gauntletGoal = (slotPos != null && distance(ship.getLocation(), slotPos) > 180f)
                ? slotPos
                : div.stationPoint;
        flags.setFlag(AIFlags.MOVEMENT_DEST, FLAG_TTL * 1.5f, gauntletGoal);
        flags.setFlag(AIFlags.CAMP_LOCATION, FLAG_TTL * 1.5f, gauntletGoal);
    }

    public static void applyCoordinatedExtractionFlags(
            CombatEngineAPI engine,
            ShipAPI ship,
            int shipIdx,
            ShipwideAIFlags flags,
            Vector2f slotPos,
            ShipAPI focusEnemyShip,
            DivisionState div) {
        ShipSystemCoordinator.ShipSkillProfile sp = ShipSystemCoordinator.getSkillProfile(ship);
        boolean shieldlessTankCarrier = div.archetype != null
                && div.archetype.isCarrierArchetype()
                && BattlefieldFirepowerEvaluator.isShieldlessArmorTank(ship)
                && ship.getHullLevel() >= 0.45f
                && ship.getFluxLevel() < 0.72f;
        boolean freshRearguardCover = div.currentIntent == DivisionIntentType.HAUL_OUT_TO_VENT
                && (shieldlessTankCarrier
                || (div.getAliveMembers().size() >= 2
                && div.archetype != DivisionArchetype.SERVICE_GROUP
                && !sp.isDesignedToRam
                && ship.getFluxLevel() < 0.35f
                && ship.getHullLevel() >= 0.74f));
        boolean actAsRearguardCover = freshRearguardCover
                || ((shipIdx == 0 && div.getAliveMembers().size() >= 2)
                && div.archetype != DivisionArchetype.SERVICE_GROUP
                && !sp.isDesignedToRam
                && ship.getFluxLevel() < 0.40f
                && ship.getHullLevel() >= 0.78f);
        CombatEngineAPI activeEng = (engine != null) ? engine : com.fs.starfarer.api.Global.getCombatEngine();
        boolean hasShield = ship.getShield() != null
                && ship.getShield().getType() != com.fs.starfarer.api.combat.ShieldAPI.ShieldType.NONE;
        boolean overloaded = ship.getFluxTracker() != null && ship.getFluxTracker().isOverloaded();
        // Shielded non-frigate warships (Cruisers, Capitals, Destroyers) executing HAUL_OUT_TO_VENT inside live
        // enemy direct-fire gun reach must back out shields-forward rather than taking 6-12s to spin 180 deg and
        // expose unshielded engines (`MOVEMENT_DEST` + `RUN_QUICKLY`).
        boolean shieldedFightingBackout = div.currentIntent == DivisionIntentType.HAUL_OUT_TO_VENT
                && !ship.isFrigate()
                && !ShipCapabilityProfile.hasTruePhaseCloak(ship)
                && !sp.isDesignedToRam
                && hasShield
                && !overloaded
                && ship.getHullLevel() >= 0.45f
                && CombatPhysicsProfile.evaluateLiveDirectFireThreat(activeEng, ship, focusEnemyShip, null);
        if ((actAsRearguardCover
                && focusEnemyShip != null
                && distance(ship.getLocation(), focusEnemyShip.getLocation()) <= Math.max(1400f, div.avgEngageRange * 1.20f))
                || shieldedFightingBackout) {
            flags.unsetFlag(AIFlags.MOVEMENT_DEST);
            flags.unsetFlag(AIFlags.RUN_QUICKLY);
            if (focusEnemyShip != null && ship.getFluxLevel() < 0.86f) {
                directShipAndFightersOntoTarget(ship, flags, focusEnemyShip, div);
            }
        } else {
            flags.unsetFlag(AIFlags.MANEUVER_TARGET);
            flags.setFlag(AIFlags.RUN_QUICKLY, FLAG_TTL * 1.4f);
            if (distance(ship.getLocation(), slotPos) > 220f) {
                flags.setFlag(AIFlags.MOVEMENT_DEST, FLAG_TTL * 1.4f, slotPos);
            }
        }
        flags.unsetFlag(AIFlags.DO_NOT_BACK_OFF);
        flags.unsetFlag(AIFlags.HARASS_MOVE_IN);
        flags.unsetFlag(AIFlags.PURSUING);
        if (!freshRearguardCover) {
            flags.setFlag(AIFlags.BACK_OFF, FLAG_TTL * 1.4f);
        }
        flags.setFlag(AIFlags.DO_NOT_PURSUE, FLAG_TTL * 1.4f);
        flags.setFlag(AIFlags.CAMP_LOCATION, FLAG_TTL * 1.4f, slotPos);
    }

    private static void applyTakeAndHoldFlags(
            CombatEngineAPI engine,
            ShipAPI ship,
            int shipIdx,
            ShipwideAIFlags flags,
            Vector2f slotPos,
            boolean crowdedByPeer,
            ShipAPI focusEnemyShip,
            DivisionState div,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup,
            boolean structuredFormation,
            float dressTol,
            float individualEngageHorizon,
            float combatSlotLeash,
            float effectiveContactDist,
            float now) {
        boolean cautiousAdvance = !div.isAssaultObjectiveOrder()
                && !div.underDirectWaypointOrder
                && shouldAdvanceCautiouslyOnObjective(engine, div, myGroup, enemyGroup);
        float distToGoal = distance(ship.getLocation(), div.stationPoint);
        boolean objectiveStillUncaptured = div.targetObjective != null
                && div.targetObjective.getOwner() != div.side;
        boolean marchingToPlayerWaypoint = div.underDirectWaypointOrder
                && div.targetObjective == null
                && div.activeWaypoint != null
                && div.activeWaypoint.getLocation() != null;
        float captureEngageHorizon = Math.max(1350f, CombatPhysicsProfile.computeShipMaxStoppingDistance(ship) * 1.45f + 420f);
        boolean isDesignatedCapper = div.targetObjective != null
                && (div.underDirectObjectiveOrder || distToGoal <= captureEngageHorizon)
                && isDesignatedObjectiveCapper(engine, div, ship);
        boolean activelyContestingEnemyOnPad = !div.isAssaultObjectiveOrder()
                && !marchingToPlayerWaypoint
                && div.targetObjective != null
                && div.targetEnemyDivision != null
                && div.targetEnemyDivision.isCombatEffective();
        if (isDesignatedCapper) {
            Vector2f objLoc = div.targetObjective.getLocation();
            Vector2f padGoal = computeObjectiveCapperGoalPoint(engine, div, div.targetObjective, myGroup);
            float distShipToObjNow = distance(ship.getLocation(), objLoc);
            Vector2f capGoal = (div.hasRouteWaypoint && distShipToObjNow > 1250f && div.routeWaypoint != null)
                    ? div.routeWaypoint
                    : padGoal;
            flags.unsetFlag(AIFlags.BACK_OFF);
            if (div.isAssaultObjectiveOrder()
                    || ship.getFluxLevel() < 0.56f
                    || focusEnemyShip == null
                    || distance(ship.getLocation(), focusEnemyShip.getLocation()) > 950f) {
                flags.setFlag(AIFlags.DO_NOT_BACK_OFF, FLAG_TTL);
            }
            flags.setFlag(AIFlags.DO_NOT_PURSUE, FLAG_TTL);
            flags.setFlag(AIFlags.CAMP_LOCATION, FLAG_TTL, capGoal);
            flags.setFlag(AIFlags.MOVEMENT_DEST, FLAG_TTL, capGoal);
            float distShipToObj = distance(ship.getLocation(), objLoc);
            float distShipToCapGoal = distance(ship.getLocation(), capGoal);
            if (distShipToObj > 420f) {
                flags.unsetFlag(AIFlags.MANEUVER_TARGET);
                flags.unsetFlag(AIFlags.HARASS_MOVE_IN);
                flags.unsetFlag(AIFlags.PURSUING);
                flags.setFlag(AIFlags.RUN_QUICKLY, FLAG_TTL);
                clearBasicShipAiTargetOverride(ship);
            } else if (focusEnemyShip != null && distance(ship.getLocation(), focusEnemyShip.getLocation()) <= Math.max(1350f, div.avgEngageRange * 1.15f)) {
                directShipAndFightersOntoTarget(ship, flags, focusEnemyShip, div);
            }
            ShipSystemCoordinator.steerShipHelmOntoObjectivePoint(ship, capGoal, distShipToCapGoal, distShipToObj);
        } else if (div.isAssaultObjectiveOrder() && objectiveStillUncaptured && slotPos != null) {
            // ASSAULT wingmen: hold full combat formation (`slotPos`, never clumped onto `0 su`!) while aggressively
            // engaging defenders around the objective to clear the `< 700 su` capture circle for the designated capper!
            flags.unsetFlag(AIFlags.BACK_OFF);
            flags.setFlag(AIFlags.DO_NOT_BACK_OFF, FLAG_TTL);
            flags.setFlag(AIFlags.CAMP_LOCATION, FLAG_TTL, slotPos);
            if (distance(ship.getLocation(), slotPos) > 220f) {
                flags.setFlag(AIFlags.MOVEMENT_DEST, FLAG_TTL, slotPos);
            }
            if (focusEnemyShip != null && distance(ship.getLocation(), focusEnemyShip.getLocation()) <= Math.max(1550f, div.avgEngageRange * 1.25f)) {
                directShipAndFightersOntoTarget(ship, flags, focusEnemyShip, div);
                flags.setFlag(AIFlags.HARASS_MOVE_IN, FLAG_TTL);
            } else if (distToGoal > 650f) {
                flags.setFlag(AIFlags.DO_NOT_PURSUE, FLAG_TTL);
                flags.setFlag(AIFlags.RUN_QUICKLY, FLAG_TTL);
            }
        } else if (marchingToPlayerWaypoint && slotPos != null) {
            flags.unsetFlag(AIFlags.BACK_OFF);
            flags.setFlag(AIFlags.DO_NOT_BACK_OFF, FLAG_TTL);
            flags.setFlag(AIFlags.CAMP_LOCATION, FLAG_TTL, slotPos);
            float distShipToSlot = distance(ship.getLocation(), slotPos);
            if (distShipToSlot > 180f) {
                flags.setFlag(AIFlags.MOVEMENT_DEST, FLAG_TTL, slotPos);
            }
            if (distToGoal > 620f && (focusEnemyShip == null || distance(ship.getLocation(), focusEnemyShip.getLocation()) > 1350f)) {
                flags.setFlag(AIFlags.DO_NOT_PURSUE, FLAG_TTL);
                flags.unsetFlag(AIFlags.MANEUVER_TARGET);
                flags.unsetFlag(AIFlags.HARASS_MOVE_IN);
                flags.unsetFlag(AIFlags.PURSUING);
                flags.setFlag(AIFlags.RUN_QUICKLY, FLAG_TTL);
                clearBasicShipAiTargetOverride(ship);
            } else if (focusEnemyShip != null && distance(ship.getLocation(), focusEnemyShip.getLocation()) <= 1450f) {
                directShipAndFightersOntoTarget(ship, flags, focusEnemyShip, div);
            }
        } else if (activelyContestingEnemyOnPad && focusEnemyShip != null
                && distance(ship.getLocation(), focusEnemyShip.getLocation()) <= Math.max(1650f, div.avgEngageRange * 1.35f)) {
            // Contesting an enemy division on/around a CONTROL/DEFEND/CAPTURE point: fight the enemy cappers with
            // full combat maneuvering rather than parking passively on a static buoy location!
            applyCloseAndEngageFlags(
                    engine, ship, shipIdx, flags, slotPos, crowdedByPeer, focusEnemyShip, div, myGroup,
                    structuredFormation, dressTol, individualEngageHorizon, combatSlotLeash, effectiveContactDist, now);
        } else if (!cautiousAdvance && distToGoal > 850f) {
            flags.unsetFlag(AIFlags.BACK_OFF);
            flags.setFlag(AIFlags.DO_NOT_BACK_OFF, FLAG_TTL);
            if (focusEnemyShip != null && distance(ship.getLocation(), focusEnemyShip.getLocation()) <= Math.max(1350f, div.avgEngageRange * 1.15f)) {
                directShipAndFightersOntoTarget(ship, flags, focusEnemyShip, div);
            }
            if (distance(ship.getLocation(), slotPos) > (structuredFormation ? dressTol * 1.45f : Math.max(320f, div.stationSpacing * 0.65f)) || crowdedByPeer) {
                flags.setFlag(AIFlags.CAMP_LOCATION, FLAG_TTL, slotPos);
            }
        } else {
            if (focusEnemyShip != null && distance(ship.getLocation(), focusEnemyShip.getLocation()) <= Math.max(1350f, div.avgEngageRange * 1.18f)) {
                directShipAndFightersOntoTarget(ship, flags, focusEnemyShip, div);
            }
            if (distance(ship.getLocation(), slotPos) > (structuredFormation ? dressTol : Math.max(320f, div.stationSpacing * 0.65f)) || crowdedByPeer) {
                flags.setFlag(AIFlags.CAMP_LOCATION, FLAG_TTL, slotPos);
            }
        }
    }

    private static boolean applyZoneVentingAndRankReliefFlags(
            CombatEngineAPI engine,
            ShipAPI ship,
            ShipwideAIFlags flags,
            Vector2f slotPos,
            ShipAPI focusEnemyShip,
            DivisionState div,
            BattleGroupState myGroup,
            float shipDistToEnemy,
            float now) {
        String shipId = ship.getId();
        TacticalZoneType shipZone = (shipId != null) ? div.shipZoneTypeByShipId.get(shipId) : null;
        ShipRankState rankState = (shipId != null) ? div.shipRankStateByShipId.get(shipId) : null;
        boolean fullAssault = OtcAI.isFullAssaultActive(engine, myGroup);
        float safeVentClearance = Math.min(1320f, Math.max(920f, div.avgEngageRange * 0.90f));
        if (div.currentIntent != null && div.currentIntent.isWithdrawalOrBreakout()) {
            // Never strip CAMP_LOCATION or force nose-in MANEUVER_TARGET reverse-backing when a division is actively
            // withdrawing (HAUL_OUT_TO_VENT / BREAK_OFF_AND_RETIRE) or punching out (RUN_THE_GAUNTLET)!
            if (shipZone == TacticalZoneType.SAFE_ZONE || shipDistToEnemy > safeVentClearance) {
                flags.unsetFlag(AIFlags.DO_NOT_VENT);
            }
            return false;
        }
        boolean backingOffNow = flags.hasFlag(AIFlags.BACK_OFF);
        boolean screenedByFriendly = isShipScreenedByFriendlyFromThreat(engine, ship);
        if (backingOffNow
                || screenedByFriendly
                || (shipZone == TacticalZoneType.SAFE_ZONE && shipDistToEnemy > safeVentClearance)) {
            flags.unsetFlag(AIFlags.DO_NOT_VENT);
        } else if ((shipZone == TacticalZoneType.ENGAGEMENT_ZONE
                || shipZone == TacticalZoneType.KILL_ZONE
                || shipZone == TacticalZoneType.OVERMATCH_BAND
                || shipDistToEnemy <= safeVentClearance)
                && (div.localEnemyStrength >= 8f || shipDistToEnemy <= safeVentClearance)
                && ship.getFluxLevel() < 0.36f) {
            flags.setFlag(AIFlags.DO_NOT_VENT, FLAG_TTL);
        } else if (ship.getFluxLevel() >= 0.36f) {
            flags.unsetFlag(AIFlags.DO_NOT_VENT);
        }
        // Confident Engagement-Band Safe Venting: if a non-carrier, non-phase warship has its line of fire blocked /
        // screened by healthy friendly sisters from ALL visible enemies in direct gun reach (or is clear outside
        // close gun/missile reach), let it vent accumulated flux immediately instead of holding shields to overload!
        // Spec 01 C2-INV-34: Never force VENT_FLUX on true phase-cloak ships (phase ships dissipate flux via PhaseCloakAI).
        if (!isMartyrdomActive(div, myGroup, now)
                && !fullAssault
                && div.archetype != null && !div.archetype.isCarrierArchetype()
                && ship.getNumFighterBays() == 0
                && ship.getPhaseCloak() == null
                && !ShipCapabilityProfile.hasTruePhaseCloak(ship)
                && ship.getFluxTracker() != null
                && !ship.getFluxTracker().isOverloadedOrVenting()
                && (screenedByFriendly || shipDistToEnemy > Math.max(1350f, safeVentClearance))) {
            float hardFracNow = ship.getFluxTracker().getHardFlux()
                    / Math.max(1f, ship.getFluxTracker().getMaxFlux());
            float minFluxToVent = screenedByFriendly ? 0.44f : 0.56f;
            float minHardToVent = screenedByFriendly ? 0.30f : 0.40f;
            if ((ship.getFluxLevel() >= minFluxToVent || hardFracNow >= minHardToVent)
                    && isSafeForScreenedEngagementVent(engine, ship, screenedByFriendly, Math.max(1350f, safeVentClearance))) {
                flags.unsetFlag(AIFlags.DO_NOT_VENT);
                flags.unsetFlag(AIFlags.KEEP_SHIELDS_ON);
                ship.giveCommand(com.fs.starfarer.api.combat.ShipCommand.VENT_FLUX, null, 0);
            }
        }
        if ((fullAssault && ship.getFluxLevel() < 0.86f)
                || (div.isAssaultObjectiveOrder()
                && div.currentIntent == DivisionIntentType.TAKE_AND_HOLD
                && div.targetObjective != null
                && div.targetObjective.getOwner() != div.side
                && ship.getFluxLevel() < 0.80f)
                || (div.underDirectWaypointOrder
                && div.currentIntent == DivisionIntentType.TAKE_AND_HOLD
                && div.activeWaypoint != null
                && ship.getFluxLevel() < 0.80f)) {
            return false;
        }
        boolean strikeCommitted = div.currentIntent == DivisionIntentType.TOT_ALPHA_STRIKE
                || div.currentIntent == DivisionIntentType.PRESS_HOME
                || div.currentIntent == DivisionIntentType.FEIGNED_RETREAT;
        boolean criticallyFluxedOnCommittedStrike = strikeCommitted && ship.getFluxLevel() >= 0.66f;
        if (shipZone == TacticalZoneType.KILL_ZONE
                && (!strikeCommitted || criticallyFluxedOnCommittedStrike)
                && ship.getFluxLevel() >= 0.50f
                && !isMartyrdomActive(div, myGroup, now)) {
            flags.unsetFlag(AIFlags.DO_NOT_BACK_OFF);
            flags.unsetFlag(AIFlags.CAMP_LOCATION);
            flags.unsetFlag(AIFlags.HARASS_MOVE_IN);
            flags.setFlag(AIFlags.BACK_OFF, FLAG_TTL);
            flags.setFlag(AIFlags.DO_NOT_PURSUE, FLAG_TTL);
            if (focusEnemyShip != null) directShipAndFightersOntoTarget(ship, flags, focusEnemyShip, div);
            return true;
        }
        if (div.inDoubleLineRelief
                && rankState == ShipRankState.RELIEF_SAFE
                && !isMartyrdomActive(div, myGroup, now)) {
            boolean safelyClearInRear = (shipZone == TacticalZoneType.SAFE_ZONE && shipDistToEnemy > safeVentClearance)
                    || shipDistToEnemy > Math.max(1450f, div.avgEngageRange * 1.25f);
            flags.unsetFlag(AIFlags.DO_NOT_BACK_OFF);
            flags.unsetFlag(AIFlags.HARASS_MOVE_IN);
            flags.unsetFlag(AIFlags.PURSUING);
            flags.unsetFlag(AIFlags.MOVEMENT_DEST);
            flags.setFlag(AIFlags.DO_NOT_PURSUE, FLAG_TTL * 1.4f);
            if (safelyClearInRear) {
                flags.unsetFlag(AIFlags.BACK_OFF);
                flags.unsetFlag(AIFlags.DO_NOT_VENT);
                flags.unsetFlag(AIFlags.KEEP_SHIELDS_ON);
                // Non-carrier, non-phase warships stuck in RELIEF_SAFE with >= 30% hard flux (below BasicShipAI's 45% vent floor):
                // vent cleanly ONLY when verified clear of enemy ships (>= 1450u), fighters/bombers (>= 2500u), and missiles (>= 2200u)!
                if (div.archetype != null && !div.archetype.isCarrierArchetype()
                        && ship.getNumFighterBays() == 0
                        && ship.getPhaseCloak() == null
                        && !ShipCapabilityProfile.hasTruePhaseCloak(ship)
                        && ship.getFluxTracker() != null
                        && !ship.getFluxTracker().isOverloadedOrVenting()
                        && ship.getFluxLevel() >= 0.32f) {
                    float hardFrac = ship.getFluxTracker().getHardFlux()
                            / Math.max(1f, ship.getFluxTracker().getMaxFlux());
                    if (hardFrac >= 0.30f
                            && isSafeForRearRankReliefVent(engine, ship, Math.max(1450f, safeVentClearance))) {
                        ship.giveCommand(com.fs.starfarer.api.combat.ShipCommand.VENT_FLUX, null, 0);
                    }
                }
            } else {
                flags.setFlag(AIFlags.BACK_OFF, FLAG_TTL * 1.4f);
            }
            flags.setFlag(AIFlags.CAMP_LOCATION, FLAG_TTL * 1.4f, slotPos);
            if (focusEnemyShip != null
                    && ship.getFluxLevel() < 0.84f
                    && shipDistToEnemy <= Math.max(1450f, div.avgEngageRange * 1.25f)) {
                directShipAndFightersOntoTarget(ship, flags, focusEnemyShip, div);
            }
            return true;
        }
        if (rankState == ShipRankState.RETURNING_FRONT
                && slotPos != null
                && ship.getFluxLevel() < 0.42f) {
            flags.unsetFlag(AIFlags.BACK_OFF);
            flags.setFlag(AIFlags.DO_NOT_BACK_OFF, FLAG_TTL);
            if (distance(ship.getLocation(), slotPos) > 220f) {
                flags.setFlag(AIFlags.CAMP_LOCATION, FLAG_TTL, slotPos);
                flags.setFlag(AIFlags.RUN_QUICKLY, FLAG_TTL);
            }
        }
        return false;
    }

    /**
     * Returns true when any enemy ship, fighter, or incoming projectile/missile is within {@code range} units,
     * preventing shielded warships in personal crisis from spinning 180-deg stern-first into incoming salvos.
     */
    private static boolean hasLiveThreatWithinRange(
            CombatEngineAPI engine, ShipAPI ship, float range) {
        if (engine == null || ship == null || ship.getLocation() == null) return false;
        Vector2f pos = ship.getLocation();
        int myOwner = ship.getOwner();
        float rSq = range * range;
        List<ShipAPI> ships = engine.getShips();
        if (ships != null) {
            for (int i = 0, n = ships.size(); i < n; i++) {
                ShipAPI o = ships.get(i);
                if (o == null || !o.isAlive() || o.isHulk() || o.getOwner() == myOwner || o.getLocation() == null) {
                    continue;
                }
                float dx = o.getLocation().x - pos.x;
                float dy = o.getLocation().y - pos.y;
                if (dx * dx + dy * dy <= rSq) return true;
            }
        }
        List<com.fs.starfarer.api.combat.DamagingProjectileAPI> projs = engine.getProjectiles();
        if (projs != null) {
            for (int i = 0, n = projs.size(); i < n; i++) {
                com.fs.starfarer.api.combat.DamagingProjectileAPI p = projs.get(i);
                if (p == null || p.isExpired() || p.getOwner() == myOwner || p.getLocation() == null) continue;
                float dx = p.getLocation().x - pos.x;
                float dy = p.getLocation().y - pos.y;
                if (dx * dx + dy * dy <= rSq) return true;
            }
        }
        return false;
    }

    /**
     * Strict safety verification before triggering a rear-rank RELIEF_SAFE vent on a non-carrier warship:
     * requires clearance from enemy ships (>= minShipClearance), enemy fighters/bombers (>= 2500u so a
     * bomber strike wave cannot cross during a 5-7s vent), and enemy missiles (>= 2200u).
     */
    private static boolean isSafeForRearRankReliefVent(
            CombatEngineAPI engine, ShipAPI ship, float minShipClearance) {
        if (engine == null || ship == null || ship.getLocation() == null) return false;
        Vector2f pos = ship.getLocation();
        int myOwner = ship.getOwner();
        float shipClearSq = minShipClearance * minShipClearance;
        float fighterClearSq = 2500f * 2500f;
        List<ShipAPI> ships = engine.getShips();
        if (ships != null) {
            for (int i = 0, n = ships.size(); i < n; i++) {
                ShipAPI o = ships.get(i);
                if (o == null || !o.isAlive() || o.isHulk() || o.getOwner() == myOwner || o.getLocation() == null) {
                    continue;
                }
                float dx = o.getLocation().x - pos.x;
                float dy = o.getLocation().y - pos.y;
                float dSq = dx * dx + dy * dy;
                if (o.isFighter()) {
                    if (dSq < fighterClearSq) return false;
                } else {
                    if (dSq < shipClearSq) return false;
                }
            }
        }
        float missileClearSq = 2200f * 2200f;
        List<com.fs.starfarer.api.combat.DamagingProjectileAPI> projs = engine.getProjectiles();
        if (projs != null) {
            for (int i = 0, n = projs.size(); i < n; i++) {
                com.fs.starfarer.api.combat.DamagingProjectileAPI p = projs.get(i);
                if (p == null || p.isExpired() || p.getOwner() == myOwner || p.getLocation() == null) continue;
                float dx = p.getLocation().x - pos.x;
                float dy = p.getLocation().y - pos.y;
                float dSq = dx * dx + dy * dy;
                if (p instanceof com.fs.starfarer.api.combat.MissileAPI) {
                    if (dSq < missileClearSq) return false;
                } else if (dSq < 850f * 850f) {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * Spec 01 C2-INV-34: Returns true ONLY when at least one visible combat enemy warship is within direct gun reach
     * AND EVERY visible combat enemy warship within direct gun reach has a healthy, non-phased friendly combat warship
     * directly between {@code ship} and that enemy (blocking direct gun fire from all live bearings).
     */
    static boolean isShipScreenedByFriendlyFromThreat(CombatEngineAPI engine, ShipAPI ship) {
        if (engine == null || ship == null || ship.getLocation() == null) return false;
        Vector2f pos = ship.getLocation();
        int myOwner = ship.getOwner();
        List<ShipAPI> ships = engine.getShips();
        if (ships == null) return false;
        float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        float pointBlankSq = 420f * 420f;
        int threatsInReachCount = 0;
        int n = ships.size();
        for (int i = 0; i < n; i++) {
            ShipAPI o = ships.get(i);
            if (o == null || !o.isAlive() || o.isHulk() || o.isFighter()
                    || o.getOwner() == myOwner || o.getLocation() == null) {
                continue;
            }
            if (!OtcAI.isShipVisibleToSide(engine, myOwner, o)) {
                continue;
            }
            float dx = o.getLocation().x - pos.x;
            float dy = o.getLocation().y - pos.y;
            float dSq = dx * dx + dy * dy;
            if (dSq < pointBlankSq) {
                return false;
            }
            float estGunReach = BattlefieldFirepowerEvaluator.estimateMaxDirectWeaponRange(o);
            float gunReach = (estGunReach > 200f)
                    ? Math.max(1200f * rScale, estGunReach + 240f * rScale)
                    : (1350f * rScale);
            if (dSq > gunReach * gunReach) {
                continue;
            }
            threatsInReachCount++;
            float eDist = (float) Math.sqrt(dSq);
            float dirX = dx / Math.max(1f, eDist);
            float dirY = dy / Math.max(1f, eDist);
            boolean thisEnemyScreened = false;
            for (int j = 0; j < n; j++) {
                ShipAPI f = ships.get(j);
                if (f == null || f == ship || !f.isAlive() || f.isHulk() || f.isFighter()
                        || f.getOwner() != myOwner || f.getLocation() == null) {
                    continue;
                }
                if (f.getParentStation() == ship || ship.getParentStation() == f) continue;
                if (f.isPhased()) continue;
                if (f.getFluxTracker() != null && f.getFluxTracker().isOverloadedOrVenting()) continue;
                float fx = f.getLocation().x - pos.x;
                float fy = f.getLocation().y - pos.y;
                float along = fx * dirX + fy * dirY;
                if (along <= 60f || along >= eDist - 120f) continue;
                float perp = Math.abs(fx * (-dirY) + fy * dirX);
                float coverHalfWidth = Math.max(90f, f.getCollisionRadius() * 1.45f);
                if (perp <= coverHalfWidth) {
                    thisEnemyScreened = true;
                    break;
                }
            }
            if (!thisEnemyScreened) {
                return false;
            }
        }
        return threatsInReachCount > 0;
    }

    /**
     * Checks whether it is safe to vent inside or behind the division's engagement band:
     * requires clearance from close enemy missiles and strike fighters/bombers, plus either friendly-hull screening
     * or direct enemy-ship clearance.
     */
    private static boolean isSafeForScreenedEngagementVent(
            CombatEngineAPI engine, ShipAPI ship, boolean screenedByFriendly, float minShipClearance) {
        if (engine == null || ship == null || ship.getLocation() == null) return false;
        Vector2f pos = ship.getLocation();
        int myOwner = ship.getOwner();
        float shipClearSq = screenedByFriendly ? (650f * 650f) : (minShipClearance * minShipClearance);
        float fighterClearSq = screenedByFriendly ? (1450f * 1450f) : (2300f * 2300f);
        List<ShipAPI> ships = engine.getShips();
        if (ships != null) {
            for (int i = 0, n = ships.size(); i < n; i++) {
                ShipAPI o = ships.get(i);
                if (o == null || !o.isAlive() || o.isHulk() || o.getOwner() == myOwner || o.getLocation() == null) {
                    continue;
                }
                float dx = o.getLocation().x - pos.x;
                float dy = o.getLocation().y - pos.y;
                float dSq = dx * dx + dy * dy;
                if (o.isFighter()) {
                    if (dSq < fighterClearSq) return false;
                } else {
                    if (dSq < shipClearSq) return false;
                }
            }
        }
        float missileClearSq = screenedByFriendly ? (1350f * 1350f) : (2000f * 2000f);
        List<com.fs.starfarer.api.combat.DamagingProjectileAPI> projs = engine.getProjectiles();
        if (projs != null) {
            for (int i = 0, n = projs.size(); i < n; i++) {
                com.fs.starfarer.api.combat.DamagingProjectileAPI p = projs.get(i);
                if (p == null || p.isExpired() || p.getOwner() == myOwner || p.getLocation() == null) continue;
                float dx = p.getLocation().x - pos.x;
                float dy = p.getLocation().y - pos.y;
                float dSq = dx * dx + dy * dy;
                if (p instanceof com.fs.starfarer.api.combat.MissileAPI) {
                    if (dSq < missileClearSq) return false;
                } else if (!screenedByFriendly && dSq < 800f * 800f) {
                    return false;
                }
            }
        }
        return true;
    }

    static float computeReliefLaneSide(ShipAPI ship, DivisionState div, float latNx, float latNy) {
        if (ship == null || div == null) return 1f;
        ShipAPI nearestFront = null;
        float nearestDist = Float.MAX_VALUE;
        for (int i = 0, n = div.members.size(); i < n; i++) {
            ShipAPI other = div.members.get(i);
            if (other == null || other == ship || !other.isAlive() || other.isHulk()) continue;
            if (div.shipRankStateByShipId.get(other.getId()) == ShipRankState.FRONT_ENGAGEMENT) {
                float d = distance(ship.getLocation(), other.getLocation());
                if (d < nearestDist) {
                    nearestDist = d;
                    nearestFront = other;
                }
            }
        }
        if (nearestFront != null && nearestDist <= 750f) {
            float relX = ship.getLocation().x - nearestFront.getLocation().x;
            float relY = ship.getLocation().y - nearestFront.getLocation().y;
            float proj = relX * latNx + relY * latNy;
            if (Math.abs(proj) > 10f) {
                return proj >= 0f ? 1f : -1f;
            }
        }
        return ((ship.getId() != null ? ship.getId().hashCode() : 0) & 1) == 0 ? 1f : -1f;
    }

    private static void applyFormLineAndFixFlags(
            CombatEngineAPI engine,
            ShipAPI ship,
            ShipwideAIFlags flags,
            Vector2f slotPos,
            boolean crowdedByPeer,
            ShipAPI focusEnemyShip,
            DivisionState div,
            BattleGroupState myGroup,
            boolean structuredFormation,
            float dressTol,
            float combatSlotLeash,
            float distToEnemy) {
        float distToSlot = distance(ship.getLocation(), slotPos);
        float now = (engine != null)
                ? engine.getTotalElapsedTime(false)
                : ((com.fs.starfarer.api.Global.getCombatEngine() != null)
                        ? com.fs.starfarer.api.Global.getCombatEngine().getTotalElapsedTime(false)
                        : 0f);
        boolean closeActionLine = div.archetype != null
                && !div.archetype.isCarrierArchetype()
                && !div.archetype.isMissileArchetype()
                && resolveActiveMission(div, now) == DivisionMissionType.CLOSE_ACTION;
        float effLineStandoff = closeActionLine
                ? PermanentDivisionManager.resolveEffectiveCombatGunStandoff(div, now)
                : div.standoffRange;
        boolean inActiveGunRange = distToEnemy <= Math.max(1550f, effLineStandoff * 1.30f);
        Vector2f chaseTargetLoc = (focusEnemyShip != null && focusEnemyShip.getLocation() != null)
                ? focusEnemyShip.getLocation()
                : div.stationPoint;
        boolean pursuitPermissible = BattlefieldFirepowerEvaluator.isPursuitIntoEnemySpacePermissible(
                engine, div, myGroup, ship, chaseTargetLoc, focusEnemyShip, div.targetEnemyDivision, !closeActionLine);
        boolean targetActivelyKiting = div.targetEnemyDivision != null
                && (div.targetEnemyDivision.currentIntent == DivisionIntentType.TRADE_SPACE_FOR_TIME
                || div.targetEnemyDivision.currentIntent == DivisionIntentType.HAUL_OUT_TO_VENT
                || div.targetEnemyDivision.currentIntent == DivisionIntentType.BREAK_OFF_AND_RETIRE
                || div.targetEnemyDivision.currentIntent == DivisionIntentType.RUN_THE_GAUNTLET)
                && distToEnemy > effLineStandoff * 0.92f
                && pursuitPermissible;
        boolean targetCorneredOrWeak = div.targetEnemyDivision != null
                && ((div.targetEnemyDivision.edgeProximityPinch >= 0.28f && pursuitPermissible)
                || div.targetEnemyDivision.isUnableDivision
                || div.targetEnemyDivision.retreatingFraction >= 0.35f
                || DivisionState.isDivisionEscapingInPursuit(engine, div.targetEnemyDivision)
                || (div.targetEnemyDivision.combatThreatWeight <= 0.60f && pursuitPermissible)
                || targetActivelyKiting);
        boolean uprangeMarchToLine = closeActionLine
                ? (distToEnemy > Math.max(650f, effLineStandoff * 1.06f)
                        && ship.getFluxLevel() < 0.60f
                        && (distToEnemy > Math.max(2100f, div.standoffRange * 1.55f) || pursuitPermissible))
                : (distToEnemy > Math.max(2100f, div.standoffRange * 1.75f));
        if (uprangeMarchToLine) {
            flags.unsetFlag(AIFlags.DO_NOT_PURSUE);
            flags.setFlag(AIFlags.DO_NOT_BACK_OFF, FLAG_TTL);
            if (closeActionLine && distToEnemy <= effLineStandoff * 1.65f && ship.getFluxLevel() < 0.50f && pursuitPermissible) {
                flags.setFlag(AIFlags.HARASS_MOVE_IN, FLAG_TTL);
            }
        } else if (!targetCorneredOrWeak) {
            flags.setFlag(AIFlags.DO_NOT_PURSUE, FLAG_TTL);
        } else if (ship.getFluxLevel() < 0.58f) {
            flags.unsetFlag(AIFlags.DO_NOT_PURSUE);
            flags.setFlag(AIFlags.HARASS_MOVE_IN, FLAG_TTL);
            flags.setFlag(AIFlags.DO_NOT_BACK_OFF, FLAG_TTL);
        }
        if (focusEnemyShip != null) {
            directShipAndFightersOntoTarget(ship, flags, focusEnemyShip, div);
            boolean enemyCollapsed = (focusEnemyShip.getFluxTracker() != null && focusEnemyShip.getFluxTracker().isOverloadedOrVenting())
                    || focusEnemyShip.getFluxLevel() >= 0.78f
                    || (focusEnemyShip.getHullLevel() < 0.45f && focusEnemyShip.getFluxLevel() >= 0.50f);
            boolean focusKillPressActive = div.focusTargetKillPress >= 0.45f
                    && isShipFitToPressAttack(ship, div, 0.54f)
                    && !isEnemyShipNearLethalDeathBlast(ship, div, focusEnemyShip);
            if ((ship.getFluxLevel() < 0.56f && enemyCollapsed && pursuitPermissible)
                    || (focusKillPressActive && pursuitPermissible)) {
                flags.unsetFlag(AIFlags.DO_NOT_PURSUE);
                flags.setFlag(AIFlags.HARASS_MOVE_IN, FLAG_TTL);
                flags.setFlag(AIFlags.DO_NOT_BACK_OFF, FLAG_TTL);
            }
        }
        float wScaleLine = CombatPhysicsProfile.getWeaponRangeScale(engine);
        boolean setpieceDressUp = div.activeSetpieceAttack != null
                && div.activeSetpieceAttack != DivisionSetpieceAttack.NONE
                && div.setpieceStage == 1;
        if (focusEnemyShip != null && inActiveGunRange && !uprangeMarchToLine) {
            DivisionMovementStickiness stickiness = div.activeMovementStickiness != null
                    ? div.activeMovementStickiness
                    : DivisionMovementStickiness.BALANCED;
            boolean strictFormationClamp = structuredFormation
                    && stickiness == DivisionMovementStickiness.STRICT
                    && distToSlot > Math.max(combatSlotLeash * 1.45f, dressTol * 1.65f);
            boolean extremeSlotDrift = structuredFormation
                    && !targetCorneredOrWeak
                    && distToSlot > Math.max(combatSlotLeash * 2.40f, 1100f * wScaleLine);
            boolean holdCampForDress = setpieceDressUp || strictFormationClamp || extremeSlotDrift;
            if (holdCampForDress) {
                flags.setFlag(AIFlags.CAMP_LOCATION, FLAG_TTL, slotPos);
            }
            float minLineFloor = Math.max(420f * wScaleLine, effLineStandoff * 0.78f);
            float maxLineBand = Math.max(minLineFloor + 160f * wScaleLine, effLineStandoff * 1.08f);
            applyOnFrontageBasicAiCooperationFlags(
                    engine, ship, flags, slotPos, focusEnemyShip, div, myGroup,
                    minLineFloor, maxLineBand, !holdCampForDress, setpieceDressUp, now);
        } else if (structuredFormation) {
            if (distToSlot > dressTol) {
                flags.setFlag(AIFlags.CAMP_LOCATION, FLAG_TTL, slotPos);
            }
            if (setpieceDressUp) {
                flags.setFlag(AIFlags.DELAY_STRIKE_FIRE, FLAG_TTL);
            }
        } else if ((!inActiveGunRange && (distToSlot > Math.max(450f, div.stationSpacing * 0.8f) || crowdedByPeer))
                || distToSlot > Math.max(920f, div.stationSpacing * 1.65f)) {
            flags.setFlag(AIFlags.CAMP_LOCATION, FLAG_TTL, slotPos);
        }
    }

    /** Public for headless regression tests (Scenario 72: per-ship chase flux gate, C2-INV-09). */
    /**
     * Spec 01 C2-INV-30: Per-ship strike/chase fitness gate. Healthy ships press strikes and general chases hard
     * (DO_NOT_BACK_OFF + HARASS_MOVE_IN + PURSUING), while hull-battered, high-hard-flux, or breaking-off ships
     * never receive suicidal press pins and cycle behind healthy sisters instead.
     */
    public static boolean isShipFitToPressAttack(ShipAPI ship, DivisionState div, float maxFlux) {
        if (ship == null || !ship.isAlive() || ship.isHulk()) return false;
        if (ShipCaptainAI.isSurvivalBreakOffActive(ship)) return false;
        if (ship.getFluxTracker() != null && ship.getFluxTracker().isOverloadedOrVenting()) return false;
        float flux = ship.getFluxLevel();
        if (flux >= maxFlux) return false;
        float hardFrac = getHardFluxFraction(ship);
        if (hardFrac >= Math.min(0.42f, maxFlux * 0.78f)) return false;
        float hull = ship.getHullLevel();
        if (hull < 0.35f && (flux >= 0.14f || (div != null && div.localEnemyStrength >= 5f))) {
            return false;
        }
        if (hull < 0.56f && (flux >= 0.30f || hardFrac >= 0.22f)) {
            return false;
        }
        if (div != null && ship.getId() != null
                && div.shipRankStateByShipId.get(ship.getId()) == ShipRankState.RELIEF_SAFE) {
            return false;
        }
        return true;
    }

    public static void applyGiveGeneralChaseFlags(
            ShipAPI ship,
            ShipwideAIFlags flags,
            Vector2f slotPos,
            ShipAPI focusEnemyShip,
            DivisionState div,
            BattleGroupState myGroup) {
        boolean isPursuit = OtcAI.isPursuitBattle(null, myGroup) || (div != null && div.pursuitSpawnZone != 0);
        if (!isPursuit && myGroup != null) {
            float dx = ship.getLocation().x - myGroup.fleetCentroid.x;
            float dy = ship.getLocation().y - myGroup.fleetCentroid.y;
            float fromFleet = (float) Math.sqrt(dx * dx + dy * dy);
            float effChaseLeash = OtcBattlePlanner.getEffectiveChaseLeash(null);
            if (fromFleet > effChaseLeash) {
                float k = (effChaseLeash * 0.8f) / Math.max(1f, fromFleet);
                flags.unsetFlag(AIFlags.DO_NOT_BACK_OFF);
                flags.unsetFlag(AIFlags.HARASS_MOVE_IN);
                flags.unsetFlag(AIFlags.PURSUING);
                flags.setFlag(AIFlags.DO_NOT_PURSUE, FLAG_TTL);
                flags.setFlag(AIFlags.CAMP_LOCATION, FLAG_TTL,
                        new Vector2f(myGroup.fleetCentroid.x + dx * k, myGroup.fleetCentroid.y + dy * k));
                return;
            }
        }
        // Spec 01 C2-INV-09 / C2-INV-30: Healthy ships chase hard; damaged/high-hard-flux/breaking-off ships never
        // get pinned forward into enemy guns during General Chase.
        boolean pressChase = isShipFitToPressAttack(ship, div, 0.56f);
        if (pressChase) {
            flags.unsetFlag(AIFlags.DO_NOT_PURSUE);
            flags.unsetFlag(AIFlags.BACK_OFF);
            flags.setFlag(AIFlags.DO_NOT_BACK_OFF, FLAG_TTL);
        } else {
            flags.unsetFlag(AIFlags.DO_NOT_BACK_OFF);
            flags.unsetFlag(AIFlags.HARASS_MOVE_IN);
            flags.unsetFlag(AIFlags.PURSUING);
            if (ship.getHullLevel() < 0.45f || ship.getFluxLevel() >= 0.62f) {
                flags.setFlag(AIFlags.DO_NOT_PURSUE, FLAG_TTL);
            }
        }
        if (focusEnemyShip != null) {
            if (pressChase) {
                flags.setFlag(AIFlags.HARASS_MOVE_IN, FLAG_TTL);
                flags.setFlag(AIFlags.PURSUING, FLAG_TTL);
            }
            directShipAndFightersOntoTarget(ship, flags, focusEnemyShip, div);
        } else {
            flags.setFlag(AIFlags.CAMP_LOCATION, FLAG_TTL, slotPos);
        }
    }

    private static void applyMissileStrikeFlags(
            CombatEngineAPI engine,
            ShipAPI ship,
            ShipwideAIFlags flags,
            Vector2f slotPos,
            ShipAPI focusEnemyShip,
            DivisionState div,
            BattleGroupState myGroup,
            boolean structuredFormation,
            float combatSlotLeash,
            float now) {
        boolean waitingForMainLine = !isMartyrdomActive(div, myGroup, now)
                && now < 25f
                && myGroup != null
                && myGroup.mainEffortDivision != null
                && myGroup.mainEffortDivision != div
                && myGroup.mainEffortDivision.isCombatEffective()
                && myGroup.mainEffortDivision.inRangeFirepowerScore <= 0f
                && myGroup.mainEffortDivision.localEnemyStrength < 10f;
        if (waitingForMainLine) {
            flags.setFlag(AIFlags.DO_NOT_PURSUE, FLAG_TTL);
            flags.setFlag(AIFlags.DELAY_STRIKE_FIRE, FLAG_TTL);
            if (focusEnemyShip != null
                    && distance(ship.getLocation(), focusEnemyShip.getLocation()) <= Math.max(1650f, div.avgEngageRange * 1.25f)) {
                directShipAndFightersOntoTarget(ship, flags, focusEnemyShip, div);
            }
            if (distance(ship.getLocation(), slotPos) > 200f) {
                flags.setFlag(AIFlags.CAMP_LOCATION, FLAG_TTL, slotPos);
            }
            return;
        }
        boolean isPhaseMissileBoat = ShipCapabilityProfile.hasTruePhaseCloak(ship)
                && (div.archetype == DivisionArchetype.MISSILE_PHASE_DIVISION
                || div.primaryMissileLoadoutRatio >= 0.50f);
        if (isPhaseMissileBoat && focusEnemyShip != null) {
            if (coordinatePhaseMissileSalvoWindow(ship, flags, slotPos, focusEnemyShip, div, now)) {
                return;
            }
        }
        boolean targetPdSaturatedOnBearing = (div != null && (div.incomingPdThreat + div.incomingHybridThreat * 1.15f) >= 115f);
        if (!targetPdSaturatedOnBearing && focusEnemyShip != null && focusEnemyShip.getLocation() != null && ship.getLocation() != null) {
            boolean tgtOvl = focusEnemyShip.getFluxTracker() != null && focusEnemyShip.getFluxTracker().isOverloadedOrVenting();
            if (!tgtOvl && focusEnemyShip.getFluxLevel() < 0.55f) {
                BattlefieldFirepowerEvaluator.ShipFirepowerRose fRose =
                        BattlefieldFirepowerEvaluator.getShipRose(focusEnemyShip);
                if (fRose != null && fRose.initialized) {
                    float bearEnemyToShip = BattlefieldFirepowerEvaluator.normalizeAngle360(
                            CombatPhysicsProfile.fastAtan2Deg(
                                    ship.getLocation().y - focusEnemyShip.getLocation().y,
                                    ship.getLocation().x - focusEnemyShip.getLocation().x));
                    float bearingPd = fRose.samplePdAtWorldAngle(bearEnemyToShip)
                            + fRose.sampleHybridAtWorldAngle(bearEnemyToShip) * 1.15f;
                    targetPdSaturatedOnBearing = bearingPd >= 145f;
                }
            }
        }
        boolean isDedicatedMissileBoat = div != null
                && (div.primaryMissileLoadoutRatio >= 0.45f
                || div.archetype == DivisionArchetype.MISSILE_BATTLESHIP_DIVISION);
        float dFocusPre = (focusEnemyShip != null)
                ? distance(ship.getLocation(), focusEnemyShip.getLocation())
                : Float.MAX_VALUE;
        float missileHoldFloor = isDedicatedMissileBoat
                ? Math.max(1050f, div.standoffRange * 0.92f)
                : Math.max(680f, div.avgEngageRange * 0.80f);
        if (ship.getFluxLevel() < 0.55f
                && !isPhaseMissileBoat
                && !targetPdSaturatedOnBearing
                && (!isDedicatedMissileBoat || dFocusPre > missileHoldFloor * 1.15f)) {
            flags.setFlag(AIFlags.HARASS_MOVE_IN, FLAG_TTL * 1.5f);
        } else if ((targetPdSaturatedOnBearing || (isDedicatedMissileBoat && dFocusPre <= missileHoldFloor * 1.15f))
                && !isPhaseMissileBoat) {
            flags.setFlag(AIFlags.DO_NOT_PURSUE, FLAG_TTL);
        }
        if (focusEnemyShip != null) {
            directShipAndFightersOntoTarget(ship, flags, focusEnemyShip, div);
            float dEnemy = dFocusPre;
            float wScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
            float minSafeStrikeDist = isPhaseMissileBoat
                    ? Math.max(980f, Math.min(1320f * wScale, div.standoffRange * 0.90f))
                    : missileHoldFloor;
            boolean holdMissileSalvo = isPhaseMissileBoat
                    || (div.currentIntent == DivisionIntentType.TOT_MISSILE_STRIKE
                            && dEnemy > Math.max(2100f * wScale, div.avgEngageRange * 1.18f));
            if (dEnemy < minSafeStrikeDist && (isPhaseMissileBoat || isDedicatedMissileBoat || ship.getFluxLevel() >= 0.45f)) {
                flags.unsetFlag(AIFlags.HARASS_MOVE_IN);
                flags.setFlag(AIFlags.DO_NOT_PURSUE, FLAG_TTL);
                if (isPhaseMissileBoat || ship.getFluxLevel() >= 0.42f || dEnemy < minSafeStrikeDist * 0.78f) {
                    flags.setFlag(AIFlags.BACK_OFF, FLAG_TTL);
                }
                applyOnFrontageBasicAiCooperationFlags(
                        engine, ship, flags, slotPos, focusEnemyShip, div, myGroup,
                        minSafeStrikeDist, Math.max(minSafeStrikeDist + 180f * wScale, div.standoffRange * 1.10f),
                        true, holdMissileSalvo, now);
            } else if (dEnemy > Math.max(2100f, div.avgEngageRange * 1.25f)
                    || (structuredFormation && distance(ship.getLocation(), slotPos) > Math.max(combatSlotLeash * 2.20f, 1000f * wScale))) {
                flags.setFlag(AIFlags.CAMP_LOCATION, FLAG_TTL, slotPos);
                if (holdMissileSalvo) {
                    flags.setFlag(AIFlags.DELAY_STRIKE_FIRE, FLAG_TTL);
                }
            } else {
                applyOnFrontageBasicAiCooperationFlags(
                        engine, ship, flags, slotPos, focusEnemyShip, div, myGroup,
                        minSafeStrikeDist, Math.max(minSafeStrikeDist + 180f * wScale, div.standoffRange * 1.12f),
                        true, holdMissileSalvo, now);
            }
        } else if (div.targetEnemyDivision != null) {
            flags.setFlag(AIFlags.CAMP_LOCATION, FLAG_TTL, slotPos);
        }
    }

    /**
     * Coordinates brief division-level unphase + missile release windows (2.8s every ~7.5s) for
     * Missile Phase / missile-autoforge phase divisions so members unphase together at safe missile
     * standoff and salvo simultaneously rather than sitting cloaked until overfluxed.
     */
    private static boolean coordinatePhaseMissileSalvoWindow(
            ShipAPI ship,
            ShipwideAIFlags flags,
            Vector2f slotPos,
            ShipAPI focusEnemyShip,
            DivisionState div,
            float now) {
        if (ship == null || flags == null || focusEnemyShip == null || div == null) return false;
        float maxMslRange = resolveMaxReadyAntiShipMissileRange(ship, false);
        if (maxMslRange <= 0f) {
            return false;
        }
        float readyMslRange = resolveMaxReadyAntiShipMissileRange(ship, true);
        boolean shipRackReady = readyMslRange > 0f && ship.getFluxLevel() < 0.74f;
        float dEnemy = distance(ship.getLocation(), focusEnemyShip.getLocation());

        // Trigger a new division-wide 2.8s salvo window once cooldown has elapsed and a quorum of phase boats have ready racks in range
        if (now - div.lastPhaseMissileSalvoTimestamp > 7.5f && shipRackReady && dEnemy <= readyMslRange * 0.96f) {
            List<ShipAPI> alive = div.getAliveMembers();
            int phaseCount = 0;
            int readyInRangeCount = 0;
            for (int i = 0, n = alive.size(); i < n; i++) {
                ShipAPI m = alive.get(i);
                if (m == null || m.getPhaseCloak() == null) continue;
                phaseCount++;
                float mReadyRange = resolveMaxReadyAntiShipMissileRange(m, true);
                if (mReadyRange > 0f && m.getFluxLevel() < 0.74f
                        && distance(m.getLocation(), focusEnemyShip.getLocation()) <= mReadyRange * 0.98f) {
                    readyInRangeCount++;
                }
            }
            if (phaseCount > 0 && readyInRangeCount >= Math.max(1, (phaseCount + 1) / 2)) {
                div.lastPhaseMissileSalvoTimestamp = now;
            }
        }

        boolean inSalvoWindow = div.lastPhaseMissileSalvoTimestamp > -100f
                && (now - div.lastPhaseMissileSalvoTimestamp) <= 2.8f;
        if (inSalvoWindow && shipRackReady && dEnemy <= readyMslRange * 0.96f && dEnemy >= 600f) {
            directShipAndFightersOntoTarget(ship, flags, focusEnemyShip, div);
            // Drop CAMP_LOCATION flocking vector and pulse DO_NOT_USE_FLUX so PhaseCloakAI unphases cleanly
            flags.unsetFlag(AIFlags.CAMP_LOCATION);
            flags.unsetFlag(AIFlags.STAY_PHASED);
            flags.unsetFlag(AIFlags.DELAY_STRIKE_FIRE);
            flags.setFlag(AIFlags.DO_NOT_PURSUE, FLAG_TTL);
            flags.setFlag(AIFlags.DO_NOT_USE_FLUX, 0.35f);
            float dx = focusEnemyShip.getLocation().x - ship.getLocation().x;
            float dy = focusEnemyShip.getLocation().y - ship.getLocation().y;
            float aimDeg = CombatPhysicsProfile.fastAtan2Deg(dy, dx);
            float diffDeg = Math.abs(com.fs.starfarer.api.util.Misc.getAngleDiff(ship.getFacing(), aimDeg));
            if (diffDeg <= 50f) {
                if (ship.isPhased() && ship.getPhaseCloak() != null && ship.getPhaseCloak().isActive()) {
                    ship.giveCommand(com.fs.starfarer.api.combat.ShipCommand.TOGGLE_SHIELD_OR_PHASE_CLOAK, null, 0);
                }
                if (!ship.isPhased()) {
                    commandReadyAntiShipMissileSalvo(ship, focusEnemyShip, dEnemy);
                }
            }
            return true;
        }
        return false;
    }

    private static float resolveMaxReadyAntiShipMissileRange(ShipAPI ship, boolean requireReadyNow) {
        if (ship == null || ship.getAllWeapons() == null) return 0f;
        float best = 0f;
        for (com.fs.starfarer.api.combat.WeaponAPI w : ship.getAllWeapons()) {
            if (w == null || w.isDisabled() || w.isPermanentlyDisabled()) continue;
            if (w.getType() != com.fs.starfarer.api.combat.WeaponAPI.WeaponType.MISSILE) continue;
            if (w.hasAIHint(com.fs.starfarer.api.combat.WeaponAPI.AIHints.PD_ONLY)
                    || (w.hasAIHint(com.fs.starfarer.api.combat.WeaponAPI.AIHints.PD)
                    && !w.hasAIHint(com.fs.starfarer.api.combat.WeaponAPI.AIHints.PD_ALSO))) {
                continue;
            }
            if (requireReadyNow) {
                if (w.usesAmmo() && w.getAmmo() <= 0) continue;
                if (w.getCooldownRemaining() > 0.25f) continue;
            }
            if (w.getRange() > best) {
                best = w.getRange();
            }
        }
        return best;
    }

    private static void commandReadyAntiShipMissileSalvo(ShipAPI ship, ShipAPI target, float distToTarget) {
        if (ship == null || target == null || ship.getWeaponGroupsCopy() == null) return;
        List<com.fs.starfarer.api.combat.WeaponGroupAPI> groups = ship.getWeaponGroupsCopy();
        for (int gIdx = 0; gIdx < groups.size(); gIdx++) {
            com.fs.starfarer.api.combat.WeaponGroupAPI grp = groups.get(gIdx);
            if (grp == null || grp.getWeaponsCopy() == null) continue;
            boolean hasReadyMissileInRange = false;
            for (com.fs.starfarer.api.combat.WeaponAPI w : grp.getWeaponsCopy()) {
                if (w == null || w.isDisabled() || w.isPermanentlyDisabled()) continue;
                if (w.getType() != com.fs.starfarer.api.combat.WeaponAPI.WeaponType.MISSILE) continue;
                if (w.hasAIHint(com.fs.starfarer.api.combat.WeaponAPI.AIHints.PD_ONLY)
                        || (w.hasAIHint(com.fs.starfarer.api.combat.WeaponAPI.AIHints.PD)
                        && !w.hasAIHint(com.fs.starfarer.api.combat.WeaponAPI.AIHints.PD_ALSO))) {
                    continue;
                }
                if ((!w.usesAmmo() || w.getAmmo() > 0)
                        && w.getCooldownRemaining() <= 0.05f
                        && distToTarget <= w.getRange() * 0.97f) {
                    hasReadyMissileInRange = true;
                    break;
                }
            }
            if (hasReadyMissileInRange) {
                ship.giveCommand(com.fs.starfarer.api.combat.ShipCommand.SELECT_GROUP, null, gIdx);
                ship.giveCommand(com.fs.starfarer.api.combat.ShipCommand.FIRE, target.getLocation(), gIdx);
            }
        }
    }

    private static void applyTotAlphaStrikeFlags(
            CombatEngineAPI engine,
            ShipAPI ship,
            int shipIdx,
            ShipwideAIFlags flags,
            Vector2f slotPos,
            ShipAPI focusEnemyShip,
            DivisionState div,
            BattleGroupState myGroup,
            float dressTol,
            float now) {
        float wScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        boolean shortRangePack = isShortRangeStrikePackDivision(div, wScale);
        // 1. Synchronized Short-Range AMB/Strike Pack Kite-Out Phase: when the pack wave has expended its burst / built
        //    flux (`!strikePackWaveActive`), pull ALL pack members out to REAR sanctuary together instead of trickling!
        if (shortRangePack && div.engagementEnvelopeValid && !div.strikePackWaveActive && slotPos != null) {
            flags.unsetFlag(AIFlags.DO_NOT_BACK_OFF);
            flags.unsetFlag(AIFlags.HARASS_MOVE_IN);
            flags.unsetFlag(AIFlags.PURSUING);
            flags.setFlag(AIFlags.DO_NOT_PURSUE, FLAG_TTL);
            flags.setFlag(AIFlags.BACK_OFF, FLAG_TTL);
            flags.setFlag(AIFlags.DELAY_STRIKE_FIRE, FLAG_TTL);
            flags.setFlag(AIFlags.CAMP_LOCATION, FLAG_TTL, slotPos);
            flags.setFlag(AIFlags.MOVEMENT_DEST, FLAG_TTL, slotPos);
            if (focusEnemyShip != null) {
                directShipAndFightersOntoTarget(ship, flags, focusEnemyShip, div);
            }
            return;
        }

        // 2. Only hold a flak stand-clear floor when the ship's OWN primary reach significantly outranges enemy flak
        //    (never paralyze a 488-600u Antimatter Blaster strike frigate at 1,500u with DO_NOT_PURSUE against PD!).
        boolean flakDanger = !shortRangePack
                && !div.strikePackWaveActive
                && isEnemyShipFlakLethalToLightHull(ship, focusEnemyShip);
        if (flakDanger && focusEnemyShip != null) {
            float flakReach = BattlefieldFirepowerEvaluator.sampleBearingFlakReachToward(focusEnemyShip, ship.getLocation());
            float ownReach = resolveShipDirectFireReach(ship, div);
            if (flakReach > 50f && ownReach <= flakReach * 1.24f) {
                flakDanger = false;
            }
        }
        if (flakDanger) {
            flags.setFlag(AIFlags.DO_NOT_PURSUE, FLAG_TTL);
            flags.setFlag(AIFlags.HARASS_MOVE_IN, FLAG_TTL * 1.4f);
            if (focusEnemyShip != null) {
                directShipAndFightersOntoTarget(ship, flags, focusEnemyShip, div);
                float distToEnemy = distance(ship.getLocation(), focusEnemyShip.getLocation());
                float safeFlakFloor = resolveDynamicSafeFlakFloor(ship, focusEnemyShip, div);
                if (distToEnemy < safeFlakFloor) {
                    flags.setFlag(AIFlags.BACK_OFF, FLAG_TTL);
                } else if (distToEnemy > Math.max(1500f, div.avgEngageRange * 1.15f)) {
                    flags.setFlag(AIFlags.CAMP_LOCATION, FLAG_TTL, slotPos);
                }
            }
            return;
        }
        boolean targetVulnerableForPush = div.targetEnemyDivision == null
                || div.targetEnemyDivision.avgFluxLevel >= 0.55f
                || div.targetEnemyDivision.avgHullLevel < 0.60f
                || div.targetEnemyDivision.getLiveTsfPower() < 40f;
        boolean lowFluxForAlphaPush = isShipFitToPressAttack(ship, div, shortRangePack ? 0.58f : 0.54f)
                && (div.strikePackWaveActive
                || div.localForceRatio >= 0.82f
                || (div.currentIntent == DivisionIntentType.TOT_ALPHA_STRIKE
                        && div.strikeRunExchange >= 0.85f) // Spec 01 C2-INV-36: the run's own exchange window
                || (targetVulnerableForPush && ship.getFluxLevel() < 0.44f));
        if (lowFluxForAlphaPush) {
            flags.unsetFlag(AIFlags.DO_NOT_PURSUE);
            flags.unsetFlag(AIFlags.BACK_OFF);
            flags.setFlag(AIFlags.DO_NOT_BACK_OFF, FLAG_TTL * 1.2f);
            flags.setFlag(AIFlags.HARASS_MOVE_IN, FLAG_TTL * 1.4f);
            flags.setFlag(AIFlags.PURSUING, FLAG_TTL * 1.2f);
        } else {
            flags.unsetFlag(AIFlags.DO_NOT_BACK_OFF);
            flags.unsetFlag(AIFlags.HARASS_MOVE_IN);
            flags.unsetFlag(AIFlags.PURSUING);
            if (ship.getFluxLevel() >= 0.60f || ship.getHullLevel() < 0.48f) {
                flags.setFlag(AIFlags.DO_NOT_PURSUE, FLAG_TTL);
            }
        }
        if (focusEnemyShip != null) {
            directShipAndFightersOntoTarget(ship, flags, focusEnemyShip, div);
            if (div.activeZoneRegime == DivisionModel.DivisionZoneRegime.STRIKE_ENVELOP
                    && div.activeFormation == DivisionFormation.REVERSE_SEMICIRCLE
                    && slotPos != null) {
                float dToSlot = distance(ship.getLocation(), slotPos);
                if (dToSlot > Math.max(90f, dressTol * 0.55f) && lowFluxForAlphaPush) {
                    flags.setFlag(AIFlags.MOVEMENT_DEST, FLAG_TTL, slotPos);
                } else {
                    flags.setFlag(AIFlags.CAMP_LOCATION, FLAG_TTL, slotPos);
                }
                return;
            }
            float distToEnemy = distance(ship.getLocation(), focusEnemyShip.getLocation());
            float shipOwnReach = resolveShipDirectFireReach(ship, div);
            float effDirectRange = (shipOwnReach > 220f)
                    ? shipOwnReach
                    : ((div.avgEngageRange > 250f) ? div.avgEngageRange : Math.max(450f, div.standoffRange));
            float strikeR = div.engagementEnvelopeValid
                    ? div.zoneStrikeOuterRadius
                    : ((div.strikeRange > 150f) ? div.strikeRange : (effDirectRange * 0.78f));
            float minPenFloor = shortRangePack ? (265f * wScale) : (350f * wScale);
            float allGunsCloseRange = Math.max(minPenFloor, Math.min(840f * wScale, Math.min(strikeR, effDirectRange * 0.80f)));
            boolean outsideAlphaRelease = shortRangePack
                    ? (distToEnemy > allGunsCloseRange * 1.18f)
                    : (distToEnemy > Math.max(allGunsCloseRange * 1.35f, effDirectRange * 1.05f));
            if (distToEnemy > allGunsCloseRange && lowFluxForAlphaPush) {
                Vector2f eLoc = focusEnemyShip.getLocation();
                float baseAngDeg;
                if (div.hasClaimedFiringSector && distance(eLoc, div.claimedSectorTargetPos) <= 950f * wScale) {
                    baseAngDeg = div.claimedSectorBearingDeg;
                } else if (div.centroid != null && distance(div.centroid, eLoc) > 20f) {
                    baseAngDeg = CombatPhysicsProfile.fastAtan2Deg(div.centroid.y - eLoc.y, div.centroid.x - eLoc.x);
                } else {
                    baseAngDeg = CombatPhysicsProfile.fastAtan2Deg(ship.getLocation().y - eLoc.y, ship.getLocation().x - eLoc.x);
                }
                // Fan 100% of pack hulls across a +-50 deg concave penetration arc around focusEnemyShip so all 4-5
                // frigates bring AMBs/strike guns to bear simultaneously with zero self-occlusion!
                int nPack = Math.max(1, div.zoneAbleMemberCount);
                float fanOffsetDeg = 0f;
                if (nPack >= 2) {
                    int clampedIdx = Math.max(0, Math.min(nPack - 1, shipIdx));
                    float centered = clampedIdx - (nPack - 1) * 0.5f;
                    float stepDeg = Math.min(24f, 100f / Math.max(1, nPack - 1));
                    fanOffsetDeg = centered * stepDeg;
                }
                float attackAng = baseAngDeg + fanOffsetDeg;
                Vector2f bandPt = new Vector2f(
                        eLoc.x + CombatPhysicsProfile.fastCosDeg(attackAng) * allGunsCloseRange,
                        eLoc.y + CombatPhysicsProfile.fastSinDeg(attackAng) * allGunsCloseRange);
                flags.setFlag(AIFlags.MOVEMENT_DEST, FLAG_TTL, bandPt);
                // Spec 01 C2-INV-32 (P0): Vanilla BasicShipAI ignores soft MOVEMENT_DEST when MANEUVER_TARGET is
                // set against a longer-range Cruiser/Capital, leaving 400-600u AMB frigates orbiting sideways at
                // ~1,300u at 0% flux. Stamp CAMP_LOCATION on the concave penetration fan until inside close gun
                // reach (allGunsCloseRange * 1.18f), then release so BasicShipAI aims & fires cleanly at point-blank!
                if (shortRangePack && distToEnemy > allGunsCloseRange * 1.18f) {
                    flags.setFlag(AIFlags.CAMP_LOCATION, FLAG_TTL, bandPt);
                    flags.setFlag(AIFlags.DELAY_STRIKE_FIRE, FLAG_TTL);
                    return;
                }
            }
            if (!shortRangePack
                    && distToEnemy > Math.max(1650f, div.avgEngageRange * 1.18f)
                    && distance(ship.getLocation(), slotPos) > dressTol * 1.25f) {
                flags.setFlag(AIFlags.CAMP_LOCATION, FLAG_TTL, slotPos);
                if (outsideAlphaRelease) {
                    flags.setFlag(AIFlags.DELAY_STRIKE_FIRE, FLAG_TTL);
                }
            } else {
                applyOnFrontageBasicAiCooperationFlags(
                        engine, ship, flags, slotPos, focusEnemyShip, div, myGroup,
                        minPenFloor, Math.max(allGunsCloseRange, effDirectRange * 0.85f),
                        true, outsideAlphaRelease, now);
            }
        } else if (div.targetEnemyDivision != null) {
            flags.setFlag(AIFlags.CAMP_LOCATION, FLAG_TTL, slotPos);
            flags.setFlag(AIFlags.DELAY_STRIKE_FIRE, FLAG_TTL);
        }
    }

    private static void applyPressHomeFlags(
            CombatEngineAPI engine,
            ShipAPI ship,
            int shipIdx,
            ShipwideAIFlags flags,
            Vector2f slotPos,
            ShipAPI focusEnemyShip,
            DivisionState div,
            BattleGroupState myGroup,
            boolean structuredFormation,
            float dressTol,
            float now) {
        boolean martyrdomOrFanatic = isMartyrdomActive(div, myGroup, now)
                || (myGroup.isPlayEnabled(OtcPlay.MARTYRDOM) && isVbiedOrFanaticHull(ship));
        if (martyrdomOrFanatic) {
            flags.setFlag(AIFlags.DO_NOT_BACK_OFF, FLAG_TTL);
            flags.setFlag(AIFlags.DO_NOT_VENT, FLAG_TTL * 2f);
            flags.setFlag(AIFlags.HARASS_MOVE_IN, FLAG_TTL * 2f);
            flags.setFlag(AIFlags.PURSUING, FLAG_TTL * 2f);
            flags.unsetFlag(AIFlags.BACK_OFF);
            flags.unsetFlag(AIFlags.RUN_QUICKLY);
            if (focusEnemyShip != null) {
                directShipAndFightersOntoTarget(ship, flags, focusEnemyShip, div);
                flags.setFlag(AIFlags.MOVEMENT_DEST, FLAG_TTL, focusEnemyShip.getLocation());
                if (distance(ship.getLocation(), focusEnemyShip.getLocation()) > 420f) {
                    flags.setFlag(AIFlags.CAMP_LOCATION, FLAG_TTL, focusEnemyShip.getLocation());
                }
            } else if (div.targetEnemyDivision != null) {
                flags.setFlag(AIFlags.MOVEMENT_DEST, FLAG_TTL, div.stationPoint);
                flags.setFlag(AIFlags.CAMP_LOCATION, FLAG_TTL, div.stationPoint);
            }
            return;
        }
        boolean fullAssault = OtcAI.isFullAssaultActive(engine, myGroup);
        if (fullAssault && ship.getFluxLevel() < 0.86f) {
            flags.unsetFlag(AIFlags.BACK_OFF);
            flags.unsetFlag(AIFlags.DO_NOT_PURSUE);
            flags.unsetFlag(AIFlags.RUN_QUICKLY);
            flags.setFlag(AIFlags.DO_NOT_BACK_OFF, FLAG_TTL * 1.5f);
            flags.setFlag(AIFlags.HARASS_MOVE_IN, FLAG_TTL * 1.5f);
            flags.setFlag(AIFlags.PURSUING, FLAG_TTL * 1.5f);
            if (focusEnemyShip != null) {
                directShipAndFightersOntoTarget(ship, flags, focusEnemyShip, div);
                float distToEnemy = distance(ship.getLocation(), focusEnemyShip.getLocation());
                float closePushBand = Math.max(460f, Math.min(720f, div.avgEngageRange * 0.58f));
                if (distToEnemy > closePushBand) {
                    flags.setFlag(AIFlags.MOVEMENT_DEST, FLAG_TTL, focusEnemyShip.getLocation());
                }
            } else if (div.targetEnemyDivision != null) {
                flags.setFlag(AIFlags.MOVEMENT_DEST, FLAG_TTL, div.stationPoint);
            }
            return;
        }
        if (isShipFitToPressAttack(ship, div, 0.56f) && div.localForceRatio >= 0.90f) {
            flags.setFlag(AIFlags.DO_NOT_BACK_OFF, FLAG_TTL);
        } else {
            flags.unsetFlag(AIFlags.DO_NOT_BACK_OFF);
            flags.unsetFlag(AIFlags.HARASS_MOVE_IN);
        }
        if (focusEnemyShip != null) {
            directShipAndFightersOntoTarget(ship, flags, focusEnemyShip, div);
            float distToEnemy = distance(ship.getLocation(), focusEnemyShip.getLocation());
            float shipReach = resolveShipDirectFireReach(ship, div);
            float wScalePress = CombatPhysicsProfile.getWeaponRangeScale(engine);
            boolean isWingman = (div.flagship != null && ship != div.flagship) || (div.flagship == null && shipIdx > 0);
            boolean setpieceDressUp = div.activeSetpieceAttack != null
                    && div.activeSetpieceAttack != DivisionSetpieceAttack.NONE
                    && div.setpieceStage == 1;
            if (distToEnemy > Math.max(2100f, shipReach * 1.32f)
                    || (structuredFormation && isWingman && distToEnemy > Math.max(950f, shipReach * 1.04f)
                    && ship.getFluxLevel() < 0.65f
                    && distance(ship.getLocation(), slotPos) > Math.max(dressTol * 1.95f, div.stationSpacing * 0.85f))) {
                flags.setFlag(AIFlags.CAMP_LOCATION, FLAG_TTL, slotPos);
                if (setpieceDressUp) {
                    flags.setFlag(AIFlags.DELAY_STRIKE_FIRE, FLAG_TTL);
                }
            } else {
                boolean holdCamp = setpieceDressUp
                        || (structuredFormation && distance(ship.getLocation(), slotPos) > Math.max(dressTol * 2.80f, 1100f * wScalePress));
                if (holdCamp) {
                    flags.setFlag(AIFlags.CAMP_LOCATION, FLAG_TTL, slotPos);
                }
                applyOnFrontageBasicAiCooperationFlags(
                        engine, ship, flags, slotPos, focusEnemyShip, div, myGroup,
                        Math.max(320f * wScalePress, shipReach * 0.58f),
                        Math.max(520f * wScalePress, shipReach * 0.90f),
                        !holdCamp, setpieceDressUp, now);
            }
        } else if (div.targetEnemyDivision != null) {
            flags.setFlag(AIFlags.CAMP_LOCATION, FLAG_TTL, slotPos);
        }
    }

    private static float computeNearestVisibleEnemyShipDist(
            CombatEngineAPI engine,
            int side,
            Vector2f shipLoc,
            DivisionState targetEnemyDiv,
            BattleGroupState enemyGroup,
            ShipAPI focusEnemyShip) {
        if (shipLoc == null) return Float.MAX_VALUE;
        float minDist = (focusEnemyShip != null && focusEnemyShip.isAlive() && !focusEnemyShip.isHulk() && focusEnemyShip.getLocation() != null)
                ? distance(shipLoc, focusEnemyShip.getLocation())
                : Float.MAX_VALUE;
        if (targetEnemyDiv != null) {
            List<ShipAPI> eMembers = targetEnemyDiv.getAliveMembers();
            for (int i = 0; i < eMembers.size(); i++) {
                ShipAPI es = eMembers.get(i);
                if (es == null || !OtcAI.isShipVisibleToSide(engine, side, es) || es.getLocation() == null) continue;
                if (targetEnemyDiv.detachedStragglerIds != null && targetEnemyDiv.detachedStragglerIds.contains(es.getId())) continue;
                float d = distance(shipLoc, es.getLocation());
                if (d < minDist) {
                    minDist = d;
                }
            }
        }
        if (enemyGroup != null) {
            float scanHorizon = 2600f * CombatPhysicsProfile.getWeaponRangeScale(engine);
            List<DivisionState> effEnemyDivs = OtcAI.getEffectiveEnemyDivisions(engine, enemyGroup);
            for (int dIdx = 0; dIdx < effEnemyDivs.size(); dIdx++) {
                DivisionState eDiv = effEnemyDivs.get(dIdx);
                if (eDiv == null || eDiv == targetEnemyDiv || !eDiv.isCombatEffective() || eDiv.centroid == null) continue;
                if (eDiv.coreMemberCount < 2 && !BattlefieldFirepowerEvaluator.isStationBastionDivision(eDiv)) continue;
                if (distance(shipLoc, eDiv.centroid) > scanHorizon) continue;
                List<ShipAPI> eMembers = eDiv.getAliveMembers();
                for (int i = 0; i < eMembers.size(); i++) {
                    ShipAPI es = eMembers.get(i);
                    if (es == null || !OtcAI.isShipVisibleToSide(engine, side, es) || es.getLocation() == null) continue;
                    if (eDiv.detachedStragglerIds != null && eDiv.detachedStragglerIds.contains(es.getId())) continue;
                    float d = distance(shipLoc, es.getLocation());
                    if (d < minDist) {
                        minDist = d;
                    }
                }
            }
        }
        return minDist;
    }

    private static void applyWorkFlankFlags(
            CombatEngineAPI engine,
            ShipAPI ship,
            ShipwideAIFlags flags,
            Vector2f slotPos,
            boolean crowdedByPeer,
            ShipAPI focusEnemyShip,
            DivisionState div,
            BattleGroupState myGroup,
            boolean structuredFormation,
            float dressTol,
            float individualEngageHorizon,
            float combatSlotLeash,
            float nearestEnemyDist,
            float now) {
        float distToFocus = (focusEnemyShip != null)
                ? distance(ship.getLocation(), focusEnemyShip.getLocation())
                : Float.MAX_VALUE;
        float contactDist = Math.min(distToFocus, nearestEnemyDist);
        float distToSlot = distance(ship.getLocation(), slotPos);
        boolean enemyIsLightOrFlanking = div.targetEnemyDivision != null
                && ((div.targetEnemyDivision.archetype != null && div.targetEnemyDivision.archetype.isLightSkirmisherArchetype())
                || div.targetEnemyDivision.currentIntent == DivisionIntentType.WORK_FLANK);
        boolean targetCorneredOrWeak = div.targetEnemyDivision != null
                && (div.targetEnemyDivision.edgeProximityPinch >= 0.25f
                || div.targetEnemyDivision.isUnableDivision
                || div.targetEnemyDivision.retreatingFraction >= 0.35f
                || DivisionState.isDivisionEscapingInPursuit(com.fs.starfarer.api.Global.getCombatEngine(), div.targetEnemyDivision)
                || div.targetEnemyDivision.combatThreatWeight <= 0.62f
                || enemyIsLightOrFlanking);
        boolean overmatchFlankCommit = div.localForceRatio >= 1.38f
                && div.avgFluxLevel < 0.46f
                && div.crossfireCordonIndex < 0.42f;
        boolean pressFlank = targetCorneredOrWeak || overmatchFlankCommit;
        float flankAcquireHorizon = Math.max(2200f, div.avgEngageRange * 1.28f);
        if (focusEnemyShip != null && distToFocus < flankAcquireHorizon) {
            directShipAndFightersOntoTarget(ship, flags, focusEnemyShip, div);
            if (pressFlank && !div.hasRouteWaypoint && isShipFitToPressAttack(ship, div, 0.56f)) {
                flags.setFlag(AIFlags.HARASS_MOVE_IN, FLAG_TTL);
                flags.setFlag(AIFlags.DO_NOT_BACK_OFF, FLAG_TTL);
                if (ship.getFluxLevel() < 0.48f && ship.getHullLevel() >= 0.58f) {
                    flags.unsetFlag(AIFlags.DO_NOT_PURSUE);
                    if (targetCorneredOrWeak || div.localForceRatio >= 1.75f) {
                        flags.setFlag(AIFlags.PURSUING, FLAG_TTL);
                    }
                }
            } else if (!isShipFitToPressAttack(ship, div, 0.56f)) {
                flags.unsetFlag(AIFlags.DO_NOT_BACK_OFF);
                flags.unsetFlag(AIFlags.HARASS_MOVE_IN);
                flags.unsetFlag(AIFlags.PURSUING);
                if (ship.getHullLevel() < 0.45f || ship.getFluxLevel() >= 0.56f) {
                    flags.setFlag(AIFlags.DO_NOT_PURSUE, FLAG_TTL);
                }
            }
        }
        float minFlankFloor = overmatchFlankCommit
                ? Math.max(360f, div.standoffRange * 0.54f)
                : Math.max(520f, div.standoffRange * 0.68f);
        float flankBackFlux = (div.archetype != null && div.archetype.isFrigateArchetype())
                ? (overmatchFlankCommit ? 0.36f : 0.22f)
                : (overmatchFlankCommit ? 0.56f : 0.44f);
        if (!targetCorneredOrWeak && contactDist < minFlankFloor && ship.getFluxLevel() >= flankBackFlux) {
            // Prevent flanking ships under flux pressure from diving nose-first into the enemy battle line!
            flags.unsetFlag(AIFlags.HARASS_MOVE_IN);
            flags.unsetFlag(AIFlags.DO_NOT_BACK_OFF);
            flags.setFlag(AIFlags.DO_NOT_PURSUE, FLAG_TTL);
            flags.setFlag(AIFlags.BACK_OFF, FLAG_TTL);
            flags.setFlag(AIFlags.CAMP_LOCATION, FLAG_TTL, slotPos);
            return;
        }
        float wScaleFlank = CombatPhysicsProfile.getWeaponRangeScale(engine);
        boolean setpieceDressUp = div.activeSetpieceAttack != null
                && div.activeSetpieceAttack != DivisionSetpieceAttack.NONE
                && div.setpieceStage == 1;
        if (!div.hasRouteWaypoint && focusEnemyShip != null && contactDist <= Math.max(individualEngageHorizon, flankAcquireHorizon * 0.85f)) {
            DivisionMovementStickiness stickiness = div.activeMovementStickiness != null
                    ? div.activeMovementStickiness
                    : DivisionMovementStickiness.BALANCED;
            boolean strictFormationClamp = structuredFormation
                    && stickiness == DivisionMovementStickiness.STRICT
                    && distToSlot > Math.max(combatSlotLeash * 1.45f, dressTol * 1.65f);
            boolean extremeSlotDrift = structuredFormation
                    && !pressFlank
                    && distToSlot > Math.max(combatSlotLeash * 2.40f, 1100f * wScaleFlank);
            boolean holdCamp = setpieceDressUp || strictFormationClamp || extremeSlotDrift;
            if (holdCamp) {
                flags.setFlag(AIFlags.CAMP_LOCATION, FLAG_TTL, slotPos);
            }
            applyOnFrontageBasicAiCooperationFlags(
                    engine, ship, flags, slotPos, focusEnemyShip, div, myGroup,
                    minFlankFloor, Math.max(minFlankFloor + 160f * wScaleFlank, div.standoffRange),
                    !holdCamp, setpieceDressUp, now);
            return;
        }
        float flankSlotTol = (pressFlank && !div.hasRouteWaypoint && contactDist <= Math.max(1350f, div.standoffRange * 1.35f))
                ? Math.max(combatSlotLeash * 1.35f, 520f)
                : (structuredFormation ? dressTol * 1.15f : Math.max(320f, div.stationSpacing * 0.65f));
        if (div.hasRouteWaypoint
                || distToSlot > flankSlotTol
                || (!structuredFormation && crowdedByPeer && contactDist > 1450f)) {
            flags.setFlag(AIFlags.CAMP_LOCATION, FLAG_TTL, slotPos);
        }
    }

    private static void applyCarrierIntentFlags(
            ShipAPI ship,
            ShipwideAIFlags flags,
            Vector2f slotPos,
            boolean crowdedByPeer,
            ShipAPI focusEnemyShip,
            DivisionState div,
            BattleGroupState myGroup,
            float nearestEnemyDist) {
        if (div.archetype == DivisionArchetype.CARRIER_GROUP
                && div.flagship != null
                && ship != div.flagship
                && ship.getNumFighterBays() == 0) {
            flags.setFlag(AIFlags.DO_NOT_PURSUE, FLAG_TTL);
            flags.setFlag(AIFlags.ESCORT_OTHER_SHIP, FLAG_TTL, div.flagship);
            return;
        }
        flags.setFlag(AIFlags.DO_NOT_PURSUE, FLAG_TTL);
        if (focusEnemyShip != null) {
            float distToEnemy = distance(ship.getLocation(), focusEnemyShip.getLocation());
            float contactDist = Math.min(distToEnemy, nearestEnemyDist);
            float carWScale = CombatPhysicsProfile.getWeaponRangeScale(VoidstrikeCoordinator.lastVoidstrikeUpdateEngine);
            boolean pureCarrierHull = ship.getNumFighterBays() > 0
                    && div.archetype != null
                    && div.archetype.isCarrierArchetype();
            boolean armoredBattleCarrier = pureCarrierHull
                    && ship.getHullSize() != ShipAPI.HullSize.FRIGATE
                    && ship.getHullSize() != ShipAPI.HullSize.DESTROYER
                    && BattlefieldFirepowerEvaluator.isShieldlessArmorTank(ship);
            boolean carrierOnlyTaskForce = pureCarrierHull && isCarrierHeavyTaskForceWithoutBattleLine(myGroup);
            float carrierBackOffFloor;
            if (armoredBattleCarrier) {
                // Armored Damper-Field battlecarriers (Mora, etc.) have heavy hull/armor and mid-range guns/missiles:
                // hold at 920-1,150u instead of backing off to 1,850-2,650u where their guns sit idle and sorties take 2x longer!
                carrierBackOffFloor = Math.min(div.standoffRange * 0.72f, 920f * carWScale);
            } else if (pureCarrierHull) {
                carrierBackOffFloor = carrierOnlyTaskForce
                        ? Math.min(1350f * carWScale, Math.max(1150f * carWScale, div.carrierStandoffRange * 0.62f))
                        : Math.max(div.standoffRange * 0.85f,
                                Math.min(2650f * carWScale, Math.max(1850f * carWScale, div.carrierStandoffRange * 0.78f)));
            } else {
                carrierBackOffFloor = div.standoffRange * 0.85f;
            }
            if (contactDist < carrierBackOffFloor) {
                flags.setFlag(AIFlags.BACK_OFF, FLAG_TTL);
                flags.setFlag(AIFlags.CAMP_LOCATION, FLAG_TTL, slotPos);
            } else if (distance(ship.getLocation(), slotPos) > Math.max(320f, div.stationSpacing * 0.65f) || crowdedByPeer) {
                flags.setFlag(AIFlags.CAMP_LOCATION, FLAG_TTL, slotPos);
            }
            if (ship.getNumFighterBays() > 0) {
                if (div.currentIntent == DivisionIntentType.FLY_COMBAT_SPACE_PATROL) {
                    ShipAPI protectedAnchor = (div.targetFriendlyDivision != null
                            && div.targetFriendlyDivision.flagship != null
                            && div.targetFriendlyDivision.flagship.isAlive())
                            ? div.targetFriendlyDivision.flagship
                            : ship;
                    CombatEngineAPI activeEng = VoidstrikeCoordinator.lastVoidstrikeUpdateEngine;
                    float wScale = CombatPhysicsProfile.getWeaponRangeScale(activeEng);
                    float fScale = CombatPhysicsProfile.getFighterRangeScale(activeEng);
                    float fSpd = CombatPhysicsProfile.getFighterPackageSpeedCeiling(activeEng);
                    boolean scaledAir = fScale > 1.25f || wScale > 1.25f || fSpd > 360f;
                    float capProtR = scaledAir
                            ? Math.min(4000f * fScale * 0.88f, Math.max(1850f * wScale, 1250f * wScale + fSpd * 4.5f))
                            : 1850f;
                    float capCarR = scaledAir ? (capProtR * 0.90f) : 1650f;
                    float distToProtected = distance(protectedAnchor.getLocation(), focusEnemyShip.getLocation());
                    boolean strikeCraftEscortCarrier = div.archetype == DivisionArchetype.ESCORT_CARRIER_DIVISION
                            && distToEnemy <= 2900f * Math.max(1f, fScale);
                    if (distToEnemy <= capCarR || distToProtected <= capProtR || strikeCraftEscortCarrier) {
                        directShipAndFightersOntoTarget(ship, flags, focusEnemyShip, div);
                    } else if (protectedAnchor != ship) {
                        flags.setFlag(AIFlags.ESCORT_OTHER_SHIP, FLAG_TTL, protectedAnchor);
                    }
                } else if (div.voidstrikeCoordination != VoidstrikeCoordinationMode.COORDINATED
                        || div.voidstrikeStage == 2) {
                    directShipAndFightersOntoTarget(ship, flags, focusEnemyShip, div);
                }
            } else if (distToEnemy < Math.max(2200f, div.avgEngageRange * 1.25f)) {
                directShipAndFightersOntoTarget(ship, flags, focusEnemyShip, div);
            }
        } else {
            flags.setFlag(AIFlags.CAMP_LOCATION, FLAG_TTL, slotPos);
        }
    }

    private static void applyCloseAndEngageFlags(
            CombatEngineAPI engine,
            ShipAPI ship,
            int shipIdx,
            ShipwideAIFlags flags,
            Vector2f slotPos,
            boolean crowdedByPeer,
            ShipAPI focusEnemyShip,
            DivisionState div,
            BattleGroupState myGroup,
            boolean structuredFormation,
            float dressTol,
            float individualEngageHorizon,
            float combatSlotLeash,
            float nearestEnemyDist,
            float now) {
        DivisionMissionType activeMission = resolveActiveMission(div, now);
        boolean isLightOrDestroyerDiv = div.archetype != null
                && (div.archetype.isDestroyerArchetype()
                || div.archetype.isFrigateArchetype()
                || div.archetype == DivisionArchetype.MISSILE_PHASE_DIVISION);
        boolean isAssaultCruiserDiv = div.archetype == DivisionArchetype.STRIKE_CRUISER_DIVISION;
        boolean standoffPosture = (activeMission == DivisionMissionType.STANDOFF_ENGAGEMENT
                || activeMission == DivisionMissionType.SCOUTING
                || (isLightOrDestroyerDiv && div.localForceRatio < 1.15f)
                || (!isAssaultCruiserDiv && div.localForceRatio < 0.92f)
                || (isAssaultCruiserDiv && div.localForceRatio < 0.68f)
                || div.effectiveHpRatio < (isAssaultCruiserDiv ? 0.52f : 0.68f));

        if (div.archetype == DivisionArchetype.CARRIER_GROUP
                && div.flagship != null
                && ship != div.flagship
                && ship.getNumFighterBays() == 0) {
            flags.setFlag(AIFlags.DO_NOT_PURSUE, FLAG_TTL);
            flags.setFlag(AIFlags.ESCORT_OTHER_SHIP, FLAG_TTL, div.flagship);
        } else if (standoffPosture && focusEnemyShip != null) {
            applyStandoffEngageFlags(
                    engine, ship, flags, slotPos, focusEnemyShip, div, myGroup, isLightOrDestroyerDiv,
                    structuredFormation, dressTol, individualEngageHorizon, combatSlotLeash, nearestEnemyDist, now);
        } else if (focusEnemyShip != null) {
            applyDirectCloseEngageFlags(
                    engine, ship, shipIdx, flags, slotPos, crowdedByPeer, focusEnemyShip, div, myGroup, activeMission,
                    structuredFormation, dressTol, individualEngageHorizon, combatSlotLeash, nearestEnemyDist, now);
        } else if (slotPos != null
                && (div.targetEnemyDivision != null
                        || (structuredFormation
                                && (div.id == null || !div.id.startsWith("unassigned_"))
                                && div.avgFluxLevel <= 0.05f
                                && div.inRangeFirepowerScore <= 0f
                                && (myGroup == null
                                        || myGroup.primaryThreatEnemyDivision == null)))
                && (distance(ship.getLocation(), slotPos) > (structuredFormation ? dressTol : 950f)
                        || crowdedByPeer)) {
            flags.setFlag(AIFlags.CAMP_LOCATION, FLAG_TTL, slotPos);
        }
    }

    private static void applyStandoffEngageFlags(
            CombatEngineAPI engine,
            ShipAPI ship,
            ShipwideAIFlags flags,
            Vector2f slotPos,
            ShipAPI focusEnemyShip,
            DivisionState div,
            BattleGroupState myGroup,
            boolean isLightOrDdDiv,
            boolean structuredFormation,
            float dressTol,
            float individualEngageHorizon,
            float combatSlotLeash,
            float nearestEnemyDist,
            float now) {
        CombatEngineAPI effEng = (engine != null) ? engine : com.fs.starfarer.api.Global.getCombatEngine();
        if (ShipCapabilityProfile.hasTruePhaseCloak(ship)
                && (div.archetype == DivisionArchetype.MISSILE_PHASE_DIVISION
                || div.primaryMissileLoadoutRatio >= 0.50f)
                && effEng != null) {
            if (coordinatePhaseMissileSalvoWindow(
                    ship, flags, slotPos, focusEnemyShip, div, effEng.getTotalElapsedTime(false))) {
                return;
            }
        }
        float distToFocus = distance(ship.getLocation(), focusEnemyShip.getLocation());
        float contactDist = Math.min(distToFocus, nearestEnemyDist);
        float distToSlot = distance(ship.getLocation(), slotPos);
        int divAliveCount = div.getAliveMembers().size();
        boolean outmatchedInTsfc = div.localForceRatio < 0.95f
                || div.effectiveHpRatio < 0.72f
                || div.crossfireCordonIndex >= 0.30f
                || (div.targetEnemyDivision != null
                && div.targetEnemyDivision.totalEffectiveHp > div.totalEffectiveHp * 1.35f
                && div.totalEffectiveHp > 100f);
        boolean outmatchedInEhp = isLightOrDdDiv && outmatchedInTsfc;
        float wScale = CombatPhysicsProfile.getWeaponRangeScale(effEng);
        float enemyRangeRef = (div.targetEnemyDivision != null)
                ? div.targetEnemyDivision.avgEngageRange
                : div.standoffRange;
        float effectiveStandoff = outmatchedInEhp
                ? Math.max(div.standoffRange * 1.15f, Math.max(960f, Math.min(1250f * wScale, enemyRangeRef * 1.06f)))
                : div.standoffRange;
        boolean isLoneOrOutnumberedFrigOrDd = (ship.isFrigate() || ship.isDestroyer())
                && (divAliveCount == 1 || outmatchedInEhp);

        // Hull-size-agnostic TSFC + Officer-Personality Pursuit Gate:
        // A Steady/Cautious Standoff hull (whether Frigate, Cruiser, or Freebooter Battlecruiser!) MUST keep
        // DO_NOT_PURSUE ON when its target retreats behind enemy lines or when stepping forward violates its
        // counter-attack survival horizon / crossfire limit — never dropping DO_NOT_PURSUE just because the
        // retreating enemy backed past 1.08x standoff!
        boolean pursuitPermissible = !isLoneOrOutnumberedFrigOrDd
                && BattlefieldFirepowerEvaluator.isPursuitIntoEnemySpacePermissible(
                        effEng, div, myGroup, ship, focusEnemyShip.getLocation(),
                        focusEnemyShip, div.targetEnemyDivision, true);
        if (!pursuitPermissible) {
            flags.setFlag(AIFlags.DO_NOT_PURSUE, FLAG_TTL);
        }
        directShipAndFightersOntoTarget(ship, flags, focusEnemyShip, div);

        boolean safeToNudgeIn = pursuitPermissible && ship.getFluxLevel() < 0.35f;
        float hullContactClearance = (focusEnemyShip != null)
                ? (DivisionFormationNavigator.resolveEffectiveHullCollisionRadius(focusEnemyShip)
                + DivisionFormationNavigator.resolveEffectiveHullCollisionRadius(ship) + 195f)
                : 0f;
        boolean deathBlastHazard = isEnemyShipNearLethalDeathBlast(ship, div, focusEnemyShip);
        float blastMult = CombatPhysicsProfile.resolveExplosionRadiusMult(focusEnemyShip);
        float deathBlastSafeDist = deathBlastHazard && focusEnemyShip != null
                ? (DivisionFormationNavigator.resolveEffectiveHullCollisionRadius(focusEnemyShip)
                + DivisionFormationNavigator.resolveEffectiveHullCollisionRadius(ship)
                + (focusEnemyShip.isCapital() ? 480f : 310f) * blastMult)
                : 0f;
        boolean explicitStandoffMission = resolveActiveMission(div, effEng != null ? effEng.getTotalElapsedTime(false) : 0f)
                == DivisionMissionType.STANDOFF_ENGAGEMENT;
        boolean focusKillPressActive = !explicitStandoffMission
                && !outmatchedInTsfc
                && !isLoneOrOutnumberedFrigOrDd
                && !deathBlastHazard
                && div.focusTargetKillPress >= 0.48f
                && pursuitPermissible
                && isShipFitToPressAttack(ship, div, 0.52f);
        if (focusKillPressActive) {
            flags.unsetFlag(AIFlags.DO_NOT_PURSUE);
        }
        float cordonBackOffFloor = (div.crossfireCordonIndex >= 0.34f && !pursuitPermissible)
                ? (effectiveStandoff * 0.95f)
                : (outmatchedInEhp ? (effectiveStandoff * 0.92f) : (effectiveStandoff * (focusKillPressActive ? (0.80f - 0.08f * div.focusTargetKillPress) : 0.82f)));
        float backOffThreshold = Math.max(Math.max(hullContactClearance, deathBlastSafeDist), cordonBackOffFloor);
        if (deathBlastHazard && distToFocus < deathBlastSafeDist) {
            Vector2f clearPt = computeRadialStandClearPoint(ship, focusEnemyShip, deathBlastSafeDist + 90f);
            flags.unsetFlag(AIFlags.HARASS_MOVE_IN);
            flags.unsetFlag(AIFlags.DO_NOT_BACK_OFF);
            flags.setFlag(AIFlags.DO_NOT_PURSUE, FLAG_TTL);
            flags.setFlag(AIFlags.BACK_OFF, FLAG_TTL);
            flags.setFlag(AIFlags.RUN_QUICKLY, FLAG_TTL);
            flags.setFlag(AIFlags.CAMP_LOCATION, FLAG_TTL, clearPt);
            flags.setFlag(AIFlags.MOVEMENT_DEST, FLAG_TTL, clearPt);
        } else if (contactDist < backOffThreshold) {
            boolean freshIntactWarship = ship.getFluxLevel() < 0.36f && ship.getHullLevel() >= 0.72f;
            boolean deepInsideStandoff = contactDist < Math.max(hullContactClearance, effectiveStandoff * 0.62f);
            boolean needEmergencyBackOff = contactDist < hullContactClearance
                    || ship.getFluxLevel() >= 0.40f
                    || ship.getHullLevel() < 0.68f
                    || div.crossfireCordonIndex >= 0.44f
                    || ((explicitStandoffMission || outmatchedInEhp) && (!freshIntactWarship || deepInsideStandoff))
                    || isLoneOrOutnumberedFrigOrDd;
            flags.unsetFlag(AIFlags.HARASS_MOVE_IN);
            flags.setFlag(AIFlags.DO_NOT_PURSUE, FLAG_TTL);
            if (needEmergencyBackOff) {
                flags.unsetFlag(AIFlags.DO_NOT_BACK_OFF);
                flags.setFlag(AIFlags.BACK_OFF, FLAG_TTL);
                flags.setFlag(AIFlags.CAMP_LOCATION, FLAG_TTL, slotPos);
            } else {
                applyOnFrontageBasicAiCooperationFlags(
                        effEng, ship, flags, slotPos, focusEnemyShip, div, myGroup,
                        backOffThreshold, effectiveStandoff * 1.06f, true, false, now);
            }
        } else if (contactDist > individualEngageHorizon) {
            if (!pursuitPermissible) {
                flags.unsetFlag(AIFlags.HARASS_MOVE_IN);
                flags.setFlag(AIFlags.DO_NOT_PURSUE, FLAG_TTL);
                if (distToSlot > Math.min(dressTol, combatSlotLeash)) {
                    flags.setFlag(AIFlags.CAMP_LOCATION, FLAG_TTL, slotPos);
                }
            } else if (distToSlot > dressTol) {
                flags.setFlag(AIFlags.CAMP_LOCATION, FLAG_TTL, slotPos);
            } else if (safeToNudgeIn && div.engagementLevel >= 0.25f) {
                flags.setFlag(AIFlags.HARASS_MOVE_IN, FLAG_TTL);
            }
        } else {
            boolean setpieceDressUp = div.activeSetpieceAttack != null
                    && div.activeSetpieceAttack != DivisionSetpieceAttack.NONE
                    && div.setpieceStage == 1;
            DivisionMovementStickiness stickiness = div.activeMovementStickiness != null
                    ? div.activeMovementStickiness
                    : DivisionMovementStickiness.BALANCED;
            boolean strictFormationClamp = structuredFormation
                    && stickiness == DivisionMovementStickiness.STRICT
                    && distToSlot > Math.max(combatSlotLeash * 1.45f, dressTol * 1.65f);
            boolean extremeSlotDrift = structuredFormation
                    && distToSlot > Math.max(combatSlotLeash * 2.40f, 1100f * wScale);
            boolean holdCamp = setpieceDressUp || strictFormationClamp || extremeSlotDrift;
            if (contactDist > effectiveStandoff * 1.08f) {
                if (!pursuitPermissible) {
                    flags.unsetFlag(AIFlags.HARASS_MOVE_IN);
                    flags.setFlag(AIFlags.DO_NOT_PURSUE, FLAG_TTL);
                    if (distToSlot > Math.max(combatSlotLeash * 1.65f, 650f * wScale)) {
                        holdCamp = true;
                    }
                } else if (safeToNudgeIn && (contactDist > effectiveStandoff * 1.18f || div.engagementLevel >= 0.25f)) {
                    flags.setFlag(AIFlags.HARASS_MOVE_IN, FLAG_TTL);
                }
            } else if (!focusKillPressActive || contactDist <= effectiveStandoff * (0.86f - 0.08f * div.focusTargetKillPress)) {
                // Maintaining contact in the standoff band: guide via StrafeTargetManeuverV2 range band instead of hard CAMP_LOCATION
                flags.unsetFlag(AIFlags.HARASS_MOVE_IN);
                flags.setFlag(AIFlags.DO_NOT_PURSUE, FLAG_TTL);
                if ((isLoneOrOutnumberedFrigOrDd || !pursuitPermissible)
                        && distToSlot > Math.max(combatSlotLeash * 1.85f, 760f * wScale)) {
                    holdCamp = true;
                }
            } else {
                // Spec 01 C2-INV-31: Focused enemy warship's flux/armor is buckling while our battle line holds flux
                // superiority — step in together to keep batteries locked on instead of letting a 60u back-pedal break fire!
                flags.unsetFlag(AIFlags.DO_NOT_PURSUE);
                flags.setFlag(AIFlags.HARASS_MOVE_IN, FLAG_TTL);
                if (ship.getFluxLevel() < 0.46f) {
                    flags.setFlag(AIFlags.DO_NOT_BACK_OFF, FLAG_TTL);
                }
            }
            if (holdCamp) {
                flags.setFlag(AIFlags.CAMP_LOCATION, FLAG_TTL, slotPos);
            }
            applyOnFrontageBasicAiCooperationFlags(
                    effEng, ship, flags, slotPos, focusEnemyShip, div, myGroup,
                    backOffThreshold, effectiveStandoff * 1.06f, !holdCamp, setpieceDressUp, now);
        }
    }

    private static void applyDirectCloseEngageFlags(
            CombatEngineAPI engine,
            ShipAPI ship,
            int shipIdx,
            ShipwideAIFlags flags,
            Vector2f slotPos,
            boolean crowdedByPeer,
            ShipAPI focusEnemyShip,
            DivisionState div,
            BattleGroupState myGroup,
            DivisionMissionType activeMission,
            boolean structuredFormation,
            float dressTol,
            float individualEngageHorizon,
            float combatSlotLeash,
            float nearestEnemyDist,
            float now) {
        float shipEhpRatio = BattlefieldFirepowerEvaluator.computeShipEffectiveHp(ship)
                / Math.max(1f, BattlefieldFirepowerEvaluator.computeShipMaxEffectiveHp(ship));
        boolean loneOrOutnumberedFrigate = ship.isFrigate()
                && (div.getAliveMembers().size() == 1 || div.localForceRatio < 0.72f);
        boolean pressuredDestroyer = ship.isDestroyer()
                && (div.localForceRatio < 0.85f || shipEhpRatio < 0.65f || ship.getFluxLevel() >= 0.45f);
        boolean flakDangerToLightHull = isEnemyShipFlakLethalToLightHull(ship, focusEnemyShip);

        directShipAndFightersOntoTarget(ship, flags, focusEnemyShip, div);
        float distToFocus = distance(ship.getLocation(), focusEnemyShip.getLocation());
        float contactDist = Math.min(distToFocus, nearestEnemyDist);
        float distToSlot = distance(ship.getLocation(), slotPos);
        boolean isWingman = (div.flagship != null && ship != div.flagship) || (div.flagship == null && shipIdx > 0);
        float safeFlakFloor = resolveDynamicSafeFlakFloor(ship, focusEnemyShip, div);
        float wScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        if (isShortRangeStrikePackDivision(div, wScale)
                && div.engagementEnvelopeValid
                && activeMission != DivisionMissionType.STANDOFF_ENGAGEMENT
                && activeMission != DivisionMissionType.SCOUTING) {
            applyTotAlphaStrikeFlags(engine, ship, shipIdx, flags, slotPos, focusEnemyShip, div, myGroup, dressTol, now);
            return;
        }

        float hullContactClearance = (focusEnemyShip != null)
                ? (DivisionFormationNavigator.resolveEffectiveHullCollisionRadius(focusEnemyShip)
                + DivisionFormationNavigator.resolveEffectiveHullCollisionRadius(ship) + 185f)
                : 0f;
        float effectiveStandoff = Math.max(hullContactClearance,
                (div.avgEngageRange > 250f && div.standoffRange <= 1050f * wScale)
                        ? Math.min(div.standoffRange, div.avgEngageRange * 0.88f)
                        : div.standoffRange);
        boolean isLightHull = ship.isFrigate() || ship.isDestroyer();
        boolean deathBlastHazard = isEnemyShipNearLethalDeathBlast(ship, div, focusEnemyShip);
        float blastMult = CombatPhysicsProfile.resolveExplosionRadiusMult(focusEnemyShip);
        float deathBlastSafeDist = deathBlastHazard && focusEnemyShip != null
                ? (DivisionFormationNavigator.resolveEffectiveHullCollisionRadius(focusEnemyShip)
                + DivisionFormationNavigator.resolveEffectiveHullCollisionRadius(ship)
                + (focusEnemyShip.isCapital() ? 480f : 310f) * blastMult)
                : 0f;
        // Spec 01 C2-INV-26: Derive minimum contact floor from the division's actual shortest primary battery
        // envelope (floored by physical hullContactClearance) so 400-600u gun frigates are never backed out at 560u.
        float ownAllGunsBand = (div.minMainBatteryRange > 180f)
                ? (div.minMainBatteryRange * 0.90f)
                : (effectiveStandoff * (isLightHull ? 0.78f : 0.75f));
        float minContactFloor = Math.max(
                hullContactClearance,
                Math.min(isLightHull ? 860f * wScale : 820f * wScale,
                        Math.min(effectiveStandoff * (isLightHull ? 0.82f : 0.75f), ownAllGunsBand)));

        boolean enemyCollapsed = focusEnemyShip != null
                && ((focusEnemyShip.getFluxTracker() != null && focusEnemyShip.getFluxTracker().isOverloadedOrVenting())
                || focusEnemyShip.getFluxLevel() >= 0.82f
                || (focusEnemyShip.getHullLevel() < 0.40f && focusEnemyShip.getFluxLevel() >= 0.55f));
        boolean enemyWeakenedForFinish = focusEnemyShip != null
                && (enemyCollapsed
                || focusEnemyShip.getFluxLevel() >= 0.46f
                || focusEnemyShip.getHullLevel() < 0.72f);
        boolean pursuitOkForCloseLine = focusEnemyShip != null
                && !deathBlastHazard
                && !loneOrOutnumberedFrigate
                && !pressuredDestroyer
                && !flakDangerToLightHull
                && BattlefieldFirepowerEvaluator.isPursuitIntoEnemySpacePermissible(
                        engine != null ? engine : com.fs.starfarer.api.Global.getCombatEngine(),
                        div, myGroup, ship, focusEnemyShip.getLocation(),
                        focusEnemyShip, div.targetEnemyDivision, false);
        boolean focusKillPressActive = pursuitOkForCloseLine
                && div.focusTargetKillPress >= 0.44f
                && div.localForceRatio >= 0.84f
                && isShipFitToPressAttack(ship, div, 0.54f);
        boolean healthyFinishPush = enemyWeakenedForFinish
                && pursuitOkForCloseLine
                && activeMission == DivisionMissionType.CLOSE_ACTION
                && div.localForceRatio >= 0.88f
                && ship.getFluxLevel() < 0.46f
                && shipEhpRatio >= 0.70f;
        boolean pressCollapsedTarget = (enemyCollapsed
                && pursuitOkForCloseLine
                && div.localForceRatio >= 0.90f
                && ship.getFluxLevel() < 0.52f)
                || focusKillPressActive
                || healthyFinishPush;
        if (focusKillPressActive) {
            minContactFloor = Math.max(hullContactClearance, minContactFloor * (1.0f - 0.14f * div.focusTargetKillPress));
        }

        if (deathBlastHazard && distToFocus < deathBlastSafeDist) {
            Vector2f clearPt = computeRadialStandClearPoint(ship, focusEnemyShip, deathBlastSafeDist + 90f);
            flags.unsetFlag(AIFlags.DO_NOT_BACK_OFF);
            flags.unsetFlag(AIFlags.HARASS_MOVE_IN);
            flags.setFlag(AIFlags.DO_NOT_PURSUE, FLAG_TTL);
            flags.setFlag(AIFlags.BACK_OFF, FLAG_TTL);
            flags.setFlag(AIFlags.RUN_QUICKLY, FLAG_TTL);
            flags.setFlag(AIFlags.CAMP_LOCATION, FLAG_TTL, clearPt);
            flags.setFlag(AIFlags.MOVEMENT_DEST, FLAG_TTL, clearPt);
            return;
        }
        boolean closeFloorNeedsBackOff = !pressCollapsedTarget
                && contactDist < minContactFloor
                && (contactDist < hullContactClearance
                        || ship.getFluxLevel() >= 0.40f
                        || shipEhpRatio < 0.68f
                        || div.crossfireCordonIndex >= 0.44f
                        || (isLightHull && contactDist < minContactFloor * 0.76f));
        if ((flakDangerToLightHull && contactDist < safeFlakFloor)
                || closeFloorNeedsBackOff
                || (loneOrOutnumberedFrigate && contactDist < div.standoffRange * 0.85f && ship.getFluxLevel() >= 0.28f)
                || (pressuredDestroyer && contactDist < div.standoffRange * 0.85f && (ship.getFluxLevel() >= 0.38f || shipEhpRatio < 0.60f))) {
            flags.unsetFlag(AIFlags.DO_NOT_BACK_OFF);
            flags.unsetFlag(AIFlags.HARASS_MOVE_IN);
            flags.setFlag(AIFlags.DO_NOT_PURSUE, FLAG_TTL);
            flags.setFlag(AIFlags.BACK_OFF, FLAG_TTL);
            flags.setFlag(AIFlags.CAMP_LOCATION, FLAG_TTL, slotPos);
            return;
        }
        if (!pressCollapsedTarget && contactDist < minContactFloor) {
            flags.unsetFlag(AIFlags.HARASS_MOVE_IN);
            flags.setFlag(AIFlags.DO_NOT_PURSUE, FLAG_TTL);
            applyOnFrontageBasicAiCooperationFlags(
                    engine, ship, flags, slotPos, focusEnemyShip, div, myGroup,
                    minContactFloor, effectiveStandoff, true, false, now);
            return;
        }

        if (loneOrOutnumberedFrigate || pressuredDestroyer || flakDangerToLightHull || !pressCollapsedTarget) {
            if (contactDist <= effectiveStandoff * 1.28f) {
                flags.setFlag(AIFlags.DO_NOT_PURSUE, FLAG_TTL);
            }
        } else {
            flags.unsetFlag(AIFlags.DO_NOT_PURSUE);
        }
        if ((activeMission == DivisionMissionType.CLOSE_ACTION || pressCollapsedTarget)
                && contactDist >= minContactFloor * (pressCollapsedTarget ? 1.04f : 1.12f)
                && ship.getFluxLevel() < 0.48f
                && div.localForceRatio >= 0.95f) {
            flags.setFlag(AIFlags.DO_NOT_BACK_OFF, FLAG_TTL);
            if (pressCollapsedTarget) {
                flags.unsetFlag(AIFlags.DO_NOT_PURSUE);
                flags.setFlag(AIFlags.HARASS_MOVE_IN, FLAG_TTL);
            }
        }

        // Spec 01 C2-INV-32 (P0): Transit along the division's negotiated angular firing lane while still outside
        // direct weapon reach so peer divisions do not collapse onto one shared radial firing line (LOF stacking).
        boolean offClaimedFiringLane = false;
        if (div.hasClaimedFiringSector
                && focusEnemyShip != null
                && focusEnemyShip.getLocation() != null
                && ship.getLocation() != null
                && distToFocus > Math.max(effectiveStandoff * 1.16f, div.avgEngageRange * 1.10f)) {
            float liveAng = CombatPhysicsProfile.fastAtan2Deg(
                    ship.getLocation().y - focusEnemyShip.getLocation().y,
                    ship.getLocation().x - focusEnemyShip.getLocation().x);
            offClaimedFiringLane = Math.abs(normalizeSignedDeg(liveAng - div.claimedSectorBearingDeg)) > 20f;
        }
        boolean setpieceDressUp = div.activeSetpieceAttack != null
                && div.activeSetpieceAttack != DivisionSetpieceAttack.NONE
                && div.setpieceStage == 1;
        if (contactDist > individualEngageHorizon || offClaimedFiringLane) {
            // Regime 2 (Off-Frontage Transit / Approach outside individualEngageHorizon): hold CAMP_LOCATION.
            if (offClaimedFiringLane || distToSlot > dressTol || distance(ship.getLocation(), div.stationPoint) > 380f) {
                flags.setFlag(AIFlags.CAMP_LOCATION, FLAG_TTL, slotPos);
            }
            if (setpieceDressUp) {
                flags.setFlag(AIFlags.DELAY_STRIKE_FIRE, FLAG_TTL);
            }
        } else {
            // Regime 3 (On-Frontage Active Combat): release CAMP_LOCATION onto vanilla StrafeTargetManeuverV2
            // except during explicit setpiece dress-up, STRICT stickiness over-drift, or extreme formation drift.
            DivisionMovementStickiness stickiness = div.activeMovementStickiness != null
                    ? div.activeMovementStickiness
                    : DivisionMovementStickiness.BALANCED;
            boolean strictFormationClamp = structuredFormation
                    && stickiness == DivisionMovementStickiness.STRICT
                    && distToSlot > Math.max(combatSlotLeash * 1.45f, dressTol * 1.65f);
            boolean extremeSlotDrift = structuredFormation
                    && !pressCollapsedTarget
                    && distToSlot > Math.max(combatSlotLeash * 2.40f, 1100f * wScale);
            boolean holdCampForDress = setpieceDressUp || strictFormationClamp || extremeSlotDrift;
            if (holdCampForDress) {
                flags.setFlag(AIFlags.CAMP_LOCATION, FLAG_TTL, slotPos);
            }
            applyOnFrontageBasicAiCooperationFlags(
                    engine, ship, flags, slotPos, focusEnemyShip, div, myGroup,
                    minContactFloor, effectiveStandoff, !holdCampForDress, setpieceDressUp, now);
        }
    }

    static boolean isEnemyShipNearLethalDeathBlast(ShipAPI ship, DivisionState div, ShipAPI enemy) {
        if (ship == null || enemy == null) return false;
        if (div != null
                && div.rammingMode != null
                && div.rammingMode != PermanentDivisionManager.DivisionRammingMode.OFF
                && div.ramCapableMemberCount > 0) {
            return false;
        }
        ShipAPI.HullSize eHs = enemy.getHullSize();
        boolean enemyCapOrCru = enemy.isCapital() || enemy.isCruiser()
                || eHs == ShipAPI.HullSize.CAPITAL_SHIP || eHs == ShipAPI.HullSize.CRUISER;
        if (!enemyCapOrCru) return false;
        ShipAPI.HullSize sHs = ship.getHullSize();
        boolean lightOrSoHull = ship.isFrigate()
                || ship.isDestroyer()
                || sHs == ShipAPI.HullSize.FRIGATE
                || sHs == ShipAPI.HullSize.DESTROYER
                || ShipCapabilityProfile.isShipSafetyOverridesActive(ship);
        if (!lightOrSoHull) return false;
        if (enemy.isHulk() || enemy.getHullLevel() <= 0.22f) {
            return true;
        }
        return enemy.getHullLevel() <= 0.32f
                && enemy.getFluxTracker() != null
                && enemy.getFluxTracker().isOverloadedOrVenting()
                && enemy.getFluxLevel() >= 0.72f;
    }

    static Vector2f computeRadialStandClearPoint(ShipAPI ship, ShipAPI hazardEnemy, float desiredClearDist) {
        Vector2f sLoc = ship.getLocation();
        Vector2f eLoc = hazardEnemy.getLocation();
        float dx = sLoc.x - eLoc.x;
        float dy = sLoc.y - eLoc.y;
        float len = (float) Math.sqrt(dx * dx + dy * dy);
        if (len < 1f) {
            dx = 0f;
            dy = (ship.getOwner() == 0) ? -1f : 1f;
            len = 1f;
        }
        return new Vector2f(eLoc.x + (dx / len) * desiredClearDist, eLoc.y + (dy / len) * desiredClearDist);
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
        float distToObj = (div.centroid != null) ? distance(div.centroid, obj.getLocation()) : 4000f;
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
            if (fightCenter != null && distance(obj.getLocation(), fightCenter) > 2500f) {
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

    static boolean hasEnemyHybridFlakScreen(DivisionState enemyDiv) {
        if (enemyDiv == null) return false;
        for (ShipAPI e : enemyDiv.getAliveMembers()) {
            if (e == null || (!e.isCapital() && !e.isCruiser())) continue;
            if (BattlefieldFirepowerEvaluator.getShipHybridFirepower(e) >= 110f) {
                return true;
            }
        }
        return false;
    }

    /**
     * Spec 01 C2-INV-26: Bearing-resolved TSFC anti-light-hull Flak/Hybrid lethality check.
     * Evaluates the enemy heavy hull's Hybrid + PD firepower along the actual azimuth toward {@code ship}
     * (honoring stern/quarter blind spots!) against {@code ship}'s live TSFC pursuit survival buffer over its
     * kinematic escape horizon, rather than a flat hull-wide threshold.
     */
    public static boolean isEnemyShipFlakLethalToLightHull(ShipAPI ship, ShipAPI enemyShip) {
        if (ship == null || enemyShip == null) return false;
        if (!ship.isFrigate() && !ship.isDestroyer()) return false;
        if (!enemyShip.isCapital() && !enemyShip.isCruiser()) return false;
        if (enemyShip.getFluxTracker() != null && enemyShip.getFluxTracker().isOverloadedOrVenting()) return false;
        if (enemyShip.getFluxLevel() >= 0.82f) return false;
        Vector2f sLoc = ship.getLocation();
        float bearingFlakDps = BattlefieldFirepowerEvaluator.sampleBearingFlakDpsToward(enemyShip, sLoc);
        if (bearingFlakDps <= 18f) return false;
        float shipBufEhp = BattlefieldFirepowerEvaluator.computeShipPursuitSurvivalBuffer(ship, 1.0f);
        float tEsc = BattlefieldFirepowerEvaluator.computeShipEscapeHorizonSeconds(ship, false);
        return (bearingFlakDps * tEsc) > (shipBufEhp * 0.75f);
    }

    /**
     * Spec 01 C2-INV-26: Derives the safe anti-flak stand-clear distance directly from the enemy ship's
     * bearing-resolved Hybrid/PD weapon reach and physical hull clearance, without pushing low-flux short-range
     * strike hulls outside their own engagement reach.
     */
    public static float resolveDynamicSafeFlakFloor(ShipAPI ship, ShipAPI enemyShip, DivisionState div) {
        float hullClearance = (ship != null && enemyShip != null)
                ? (DivisionFormationNavigator.resolveEffectiveHullCollisionRadius(enemyShip)
                + DivisionFormationNavigator.resolveEffectiveHullCollisionRadius(ship) + 150f)
                : 320f;
        if (enemyShip == null) return hullClearance;
        Vector2f sLoc = ship != null ? ship.getLocation() : null;
        float flakReach = BattlefieldFirepowerEvaluator.sampleBearingFlakReachToward(enemyShip, sLoc);
        float desiredClear = Math.max(hullClearance, flakReach > 50f ? (flakReach * 1.04f) : hullClearance);
        float ownReach = BattlefieldFirepowerEvaluator.resolveShipOwnCombatReach(ship, div);
        if (ownReach > hullClearance && ship != null && ship.getFluxLevel() < 0.60f) {
            return Math.max(hullClearance, Math.min(desiredClear, ownReach * 0.88f));
        }
        return desiredClear;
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
                LOG.warn("[DivisionAI] Obfuscated CombatTaskManager MethodHandle resolution failed: " + t);
            }
        }
    }

    public static boolean verifyCombatObfuscatedHandles(ClassLoader cl) {
        if (cl == null) cl = DivisionCommanderAI.class.getClassLoader();
        try {
            Class<?> shipCls = Class.forName("com.fs.starfarer.combat.entities.Ship", false, cl);
            Class<?> fmCls = Class.forName("com.fs.starfarer.combat.CombatFleetManager", false, cl);
            Class<?> tmCls = Class.forName("com.fs.starfarer.combat.tasks.CombatTaskManager", false, cl);
            Class<?> dfmCls = ObfuscatedBytecodeBridge.resolveClassOrMethodReturn(
                    cl, "com.fs.starfarer.combat.CombatFleetManager$O0", fmCls.getName(), "getBiggestStation");
            Class<?> basicAiCls = Class.forName("com.fs.starfarer.combat.ai.BasicShipAI", false, cl);
            Class<?> wrapperCls = Class.forName("com.fs.starfarer.combat.entities.Ship$ShipAIWrapper", false, cl);
            Class<?> wrCls = ObfuscatedBytecodeBridge.resolveClassOrMethodReturn(
                    cl, "com.fs.starfarer.combat.new.OoOO", "com.fs.starfarer.combat.CombatState", "getWarroom");
            Class<?> wrMapCls = ObfuscatedBytecodeBridge.resolveClassOrMethodReturn(
                    cl, "com.fs.starfarer.combat.new.b", wrCls.getName(), "getMapDisplay");
            Class<?> arrowMgrCls = ObfuscatedBytecodeBridge.resolveWarroomArrowMgrClass(cl, wrMapCls);
            Class<?> arrowEntryCls = ObfuscatedBytecodeBridge.resolveWarroomArrowEntryClass(cl, arrowMgrCls);
            Class<?> faderCls = Class.forName("com.fs.graphics.util.Fader", false, cl);
            MethodHandles.Lookup lookup = MethodHandles.lookup();
            lookup.findVirtual(fmCls, "getDeployedFleetMember", MethodType.methodType(dfmCls, shipCls));
            lookup.findVirtual(tmCls, "hasDirectOrders", MethodType.methodType(boolean.class, dfmCls));
            lookup.findVirtual(tmCls, "clearAssignedOrders", MethodType.methodType(void.class, dfmCls));
            lookup.findVirtual(wrapperCls, "getAI", MethodType.methodType(ShipAIPlugin.class));
            lookup.findVirtual(basicAiCls, "setTargetOverride", MethodType.methodType(void.class, shipCls));
            String arrowMgrField = ObfuscatedBytecodeBridge.resolveFieldNameByDescriptor(
                    cl, wrMapCls, ObfuscatedBytecodeBridge.toDescriptor(arrowMgrCls), "\u00d3o0000");
            MethodHandles.privateLookupIn(wrMapCls, lookup).findGetter(wrMapCls, arrowMgrField, arrowMgrCls);
            String arrowListField = ObfuscatedBytecodeBridge.resolveFieldNameByDescriptor(
                    cl, arrowMgrCls, "Ljava/util/List;", "\u00d600000");
            MethodHandles.privateLookupIn(arrowMgrCls, lookup).findGetter(arrowMgrCls, arrowListField, List.class);
            String faderField = ObfuscatedBytecodeBridge.resolveFieldNameByDescriptor(
                    cl, arrowEntryCls, ObfuscatedBytecodeBridge.toDescriptor(faderCls), "\u00d600000");
            MethodHandles.privateLookupIn(arrowEntryCls, lookup).findGetter(arrowEntryCls, faderField, faderCls);
            lookup.findVirtual(faderCls, "isFadedOut", MethodType.methodType(boolean.class));
            return true;
        } catch (ClassNotFoundException ignored) {
            return false;
        } catch (Throwable t) {
            LOG.warn("[DivisionAI] Combat obfuscated MethodHandle verification failed: " + t);
            return false;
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

    /**
     * Inspects visible alive combat hulls in {@code eDiv} and returns a bitmask:
     *  bit 0 (1): has CAPITAL_SHIP
     *  bit 1 (2): has CRUISER
     *  bit 2 (4): has Carrier hull (numFighterBays > 0 or carrier archetype)
     *  bits 8..15: total visible fighter bays (clamped 0..32)
     */
    public static int inspectVisibleEnemyDivisionHullMask(
            CombatEngineAPI engine,
            int observerSide,
            DivisionState eDiv) {
        if (eDiv == null || !eDiv.isCombatEffective()) return 0;
        boolean hasCap = false;
        boolean hasCruiser = false;
        boolean hasCarrier = (eDiv.archetype != null && eDiv.archetype.isCarrierArchetype());
        int totalBays = 0;
        int inspectedVisible = 0;
        if (eDiv.members != null) {
            for (ShipAPI s : eDiv.members) {
                if (s == null || !s.isAlive() || s.isHulk() || s.isFighter()) continue;
                if (engine != null && !OtcAI.isShipVisibleToSide(engine, observerSide, s)) continue;
                inspectedVisible++;
                ShipAPI.HullSize hs = s.getHullSize();
                if (hs == ShipAPI.HullSize.CAPITAL_SHIP) hasCap = true;
                else if (hs == ShipAPI.HullSize.CRUISER) hasCruiser = true;
                int bays = s.getNumFighterBays();
                if (bays > 0) {
                    hasCarrier = true;
                    totalBays += bays;
                }
            }
        }
        if (inspectedVisible == 0 && eDiv.archetype != null) {
            if (eDiv.archetype.isBattleshipArchetype()) {
                hasCap = true;
            } else if (eDiv.archetype.isCruiserArchetype()
                    || eDiv.archetype == DivisionArchetype.FLEET_CARRIER_DIVISION
                    || eDiv.archetype == DivisionArchetype.LIGHT_CARRIER_DIVISION) {
                hasCruiser = true;
            }
        }
        int clampedBays = Math.min(32, totalBays);
        return (hasCap ? 1 : 0) | (hasCruiser ? 2 : 0) | (hasCarrier ? 4 : 0) | (clampedBays << 8);
    }

    /**
     * Computes ordinal priority tier (0..5) of {@code eDiv} under {@code carrierDiv}'s
     * {@link PermanentDivisionManager.VoidstrikeTargetingBias} and {@code voidstrikeFocusCarriers}.
     */
    public static int getVoidstrikeTargetBiasTier(
            CombatEngineAPI engine,
            int observerSide,
            DivisionState carrierDiv,
            DivisionState eDiv) {
        if (carrierDiv == null || eDiv == null) return 0;
        PermanentDivisionManager.VoidstrikeTargetingBias bias = carrierDiv.voidstrikeTargetingBias != null
                ? carrierDiv.voidstrikeTargetingBias
                : PermanentDivisionManager.VoidstrikeTargetingBias.CRUISERS_AND_CAPITALS;
        boolean focusCv = carrierDiv.voidstrikeFocusCarriers;
        int mask = inspectVisibleEnemyDivisionHullMask(engine, observerSide, eDiv);
        boolean hasCap = (mask & 1) != 0;
        boolean hasCruiser = (mask & 2) != 0;
        boolean hasCv = (mask & 4) != 0;

        switch (bias) {
            case FREE_SELECTION:
                return (focusCv && hasCv) ? 2 : 1;
            case CRUISERS_AND_CAPITALS:
                if (hasCap || hasCruiser) {
                    return (focusCv && hasCv) ? 4 : 3;
                }
                return (focusCv && hasCv) ? 2 : 0;
            case CAPITALS_FIRST:
            default:
                if (hasCap) {
                    return (focusCv && hasCv) ? 5 : 4;
                }
                if (hasCruiser) {
                    return (focusCv && hasCv) ? 3 : 2;
                }
                return (focusCv && hasCv) ? 1 : 0;
        }
    }

    public static int getMaxVisibleVoidstrikeBiasTier(
            CombatEngineAPI engine,
            int observerSide,
            DivisionState carrierDiv,
            List<DivisionState> enemyDivs) {
        if (carrierDiv == null || enemyDivs == null || enemyDivs.isEmpty()) return 0;
        boolean anyAble = false;
        for (DivisionState e : enemyDivs) {
            if (e != null && e.isAbleCombatEffective() && OtcAI.isDivisionVisibleToSide(engine, observerSide, e)
                    && !BattlefieldFirepowerEvaluator.isStationBastionDivision(e)
                    && e.archetype != DivisionArchetype.SERVICE_GROUP) {
                anyAble = true;
                break;
            }
        }
        int maxTier = 0;
        for (DivisionState e : enemyDivs) {
            if (e == null || !e.isCombatEffective() || !OtcAI.isDivisionVisibleToSide(engine, observerSide, e)) continue;
            if (anyAble && (e.isUnableDivision || e.retreatingFraction >= 0.5f)) continue;
            if (e.archetype == DivisionArchetype.SERVICE_GROUP) continue;
            int t = getVoidstrikeTargetBiasTier(engine, observerSide, carrierDiv, e);
            if (t > maxTier) maxTier = t;
        }
        return maxTier;
    }

    public static boolean hasHigherPriorityVoidstrikeBiasTarget(
            CombatEngineAPI engine,
            int observerSide,
            DivisionState carrierDiv,
            DivisionState candidate,
            List<DivisionState> enemyDivs) {
        if (carrierDiv == null || candidate == null || enemyDivs == null || enemyDivs.isEmpty()) return false;
        int candTier = getVoidstrikeTargetBiasTier(engine, observerSide, carrierDiv, candidate);
        int maxTier = getMaxVisibleVoidstrikeBiasTier(engine, observerSide, carrierDiv, enemyDivs);
        return maxTier > candTier;
    }

    static boolean hasEqualOrHigherUnderCapBiasAlternative(
            CombatEngineAPI engine,
            int observerSide,
            DivisionState carrierDiv,
            DivisionState currentCandidate,
            List<DivisionState> enemyDivs) {
        if (carrierDiv == null || currentCandidate == null || enemyDivs == null) return false;
        int currTier = getVoidstrikeTargetBiasTier(engine, observerSide, carrierDiv, currentCandidate);
        for (DivisionState otherE : enemyDivs) {
            if (otherE == null || otherE == currentCandidate || !otherE.isAbleCombatEffective()) continue;
            if (!OtcAI.isDivisionVisibleToSide(engine, observerSide, otherE)) continue;
            if (!otherE.isOverkilled && getVoidstrikeTargetBiasTier(engine, observerSide, carrierDiv, otherE) >= currTier) {
                return true;
            }
        }
        return false;
    }

    /**
     * Computes doctrinal Voidstrike target-selection score bonus/penalty for {@code candidateEnemy}
     * based on {@code carrierDiv.voidstrikeTargetingBias} and {@code carrierDiv.voidstrikeFocusCarriers}.
     */
    public static float computeVoidstrikeTargetBiasAdjustment(
            CombatEngineAPI engine,
            int observerSide,
            DivisionState carrierDiv,
            DivisionState candidateEnemy,
            List<DivisionState> enemyDivs) {
        if (carrierDiv == null || candidateEnemy == null || enemyDivs == null || enemyDivs.isEmpty()) {
            return 0f;
        }
        PermanentDivisionManager.VoidstrikeTargetingBias bias = carrierDiv.voidstrikeTargetingBias != null
                ? carrierDiv.voidstrikeTargetingBias
                : PermanentDivisionManager.VoidstrikeTargetingBias.CRUISERS_AND_CAPITALS;
        boolean focusCv = carrierDiv.voidstrikeFocusCarriers;
        if (bias == PermanentDivisionManager.VoidstrikeTargetingBias.FREE_SELECTION && !focusCv) {
            return 0f;
        }

        boolean anyAble = false;
        for (DivisionState e : enemyDivs) {
            if (e != null && e.isAbleCombatEffective() && OtcAI.isDivisionVisibleToSide(engine, observerSide, e)
                    && !BattlefieldFirepowerEvaluator.isStationBastionDivision(e)
                    && e.archetype != DivisionArchetype.SERVICE_GROUP) {
                anyAble = true;
                break;
            }
        }

        boolean anyVisCap = false;
        boolean anyVisCruiser = false;
        boolean anyVisCarrier = false;
        boolean anyVisHeavyCarrier = false;
        boolean anyVisCapCarrier = false;
        for (DivisionState e : enemyDivs) {
            if (e == null || !e.isCombatEffective() || !OtcAI.isDivisionVisibleToSide(engine, observerSide, e)) continue;
            if (anyAble && (e.isUnableDivision || e.retreatingFraction >= 0.5f)) continue;
            if (e.archetype == DivisionArchetype.SERVICE_GROUP) continue;
            int m = inspectVisibleEnemyDivisionHullMask(engine, observerSide, e);
            boolean cCap = (m & 1) != 0;
            boolean cCr = (m & 2) != 0;
            boolean cCv = (m & 4) != 0;
            if (cCap) anyVisCap = true;
            if (cCr) anyVisCruiser = true;
            if (cCv) {
                anyVisCarrier = true;
                if (cCap || cCr) anyVisHeavyCarrier = true;
                if (cCap) anyVisCapCarrier = true;
            }
        }

        int candMask = inspectVisibleEnemyDivisionHullMask(engine, observerSide, candidateEnemy);
        boolean candHasCap = (candMask & 1) != 0;
        boolean candHasCruiser = (candMask & 2) != 0;
        boolean candHasCv = (candMask & 4) != 0;
        int candBays = (candMask >>> 8) & 0xFF;

        float adj = 0f;
        if (bias == PermanentDivisionManager.VoidstrikeTargetingBias.CRUISERS_AND_CAPITALS) {
            if (anyVisCap || anyVisCruiser) {
                if (candHasCap || candHasCruiser) {
                    adj += candHasCap ? 1650f : 1450f;
                } else {
                    adj -= 2200f;
                }
            }
        } else if (bias == PermanentDivisionManager.VoidstrikeTargetingBias.CAPITALS_FIRST) {
            if (anyVisCap) {
                if (candHasCap) {
                    adj += 2100f;
                } else if (candHasCruiser) {
                    adj -= 950f;
                } else {
                    adj -= 2600f;
                }
            } else if (anyVisCruiser) {
                if (candHasCruiser) {
                    adj += 1450f;
                } else {
                    adj -= 2200f;
                }
            }
        }

        if (focusCv && anyVisCarrier) {
            boolean cvMatchesHullBias = (bias == PermanentDivisionManager.VoidstrikeTargetingBias.FREE_SELECTION)
                    || (bias == PermanentDivisionManager.VoidstrikeTargetingBias.CRUISERS_AND_CAPITALS
                    && (!anyVisHeavyCarrier || candHasCap || candHasCruiser))
                    || (bias == PermanentDivisionManager.VoidstrikeTargetingBias.CAPITALS_FIRST
                    && (!anyVisCap || candHasCap || !anyVisCapCarrier));
            if (candHasCv && cvMatchesHullBias) {
                float cvBonus = (bias == PermanentDivisionManager.VoidstrikeTargetingBias.CAPITALS_FIRST
                        && anyVisCap && !candHasCap)
                        ? 1350f
                        : 1850f;
                adj += cvBonus + Math.min(390f, candBays * 65f);
            } else if (!candHasCv) {
                boolean gentleCapHold = (bias == PermanentDivisionManager.VoidstrikeTargetingBias.CAPITALS_FIRST
                        && candHasCap && !anyVisCapCarrier);
                adj -= gentleCapHold ? 450f : 950f;
            }
        }
        return adj;
    }

    public static DivisionState findBestEnemyDivisionFor(
            CombatEngineAPI engine,
            DivisionState myDiv,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup,
            boolean preferMissilePrey,
            DivisionState previousTarget) {

        DivisionState best = null;
        float bestScore = -Float.MAX_VALUE;
        List<DivisionState> enemyDivs = OtcAI.getEffectiveEnemyDivisions(engine, enemyGroup);
        boolean anyAbleVisibleEnemy = false;
        boolean anyAbleVisibleMobileCombatEnemy = false;
        boolean anyAbleVisibleHeavyOrLineEnemy = false;
        boolean anyAbleVisibleOrganizedCombatEnemy = false;
        for (DivisionState eDiv : enemyDivs) {
            if (eDiv.isAbleCombatEffective() && OtcAI.isDivisionVisibleToSide(engine, myDiv.side, eDiv)) {
                anyAbleVisibleEnemy = true;
                if (!BattlefieldFirepowerEvaluator.isStationBastionDivision(eDiv)
                        && eDiv.archetype != DivisionArchetype.SERVICE_GROUP
                        && eDiv.combatThreatWeight > 0.55f) {
                    anyAbleVisibleMobileCombatEnemy = true;
                    if (eDiv.id == null || !eDiv.id.startsWith("unassigned_")) {
                        anyAbleVisibleOrganizedCombatEnemy = true;
                    }
                    if (eDiv.archetype != null
                            && (eDiv.archetype.isDestroyerArchetype()
                            || eDiv.archetype.isHeavyLineArchetype()
                            || eDiv.archetype.isCarrierArchetype())) {
                        anyAbleVisibleHeavyOrLineEnemy = true;
                    }
                }
            }
        }

        float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        for (DivisionState eDiv : enemyDivs) {
            if (!eDiv.isCombatEffective()) continue;
            // Strict Fog of War check: cannot target enemy divisions hidden in the Fog of War!
            if (!OtcAI.isDivisionVisibleToSide(engine, myDiv.side, eDiv)) {
                continue;
            }

            boolean isStationBastion = BattlefieldFirepowerEvaluator.isStationBastionDivision(eDiv);
            Vector2f visCentroid = OtcAI.getVisibleCentroidForSide(engine, myDiv.side, eDiv);
            float rawVisFp = OtcAI.getVisibleTsfPowerForSide(engine, myDiv.side, eDiv);
            float threatW = Math.max(0.28f, eDiv.combatThreatWeight);
            float visFp = (isStationBastion ? Math.min(rawVisFp, 75f) : rawVisFp) * threatW;
            float dist = distance(myDiv.centroid, visCentroid);
            float normDist = dist / rScale;
            // Spec 01 C2-INV-36: this surface division's own TSFC marginal exchange against eDiv (carriers keep their
            // Voidstrike targeting). Concentration pulls below count only to the extent it can trade with the target.
            boolean exchangeSurface = myDiv.archetype != null
                    && !myDiv.archetype.isCarrierArchetype()
                    && myDiv.archetype != DivisionArchetype.SERVICE_GROUP;
            float exX = 1f;
            float exP = 1f;
            if (exchangeSurface) {
                exX = BattlefieldFirepowerEvaluator.evaluateMarginalExchange(engine, myDiv, eDiv, myGroup, false);
                exP = BattlefieldFirepowerEvaluator.MARGINAL_EXCHANGE_OUT[1];
            }
            float exV = exchangeSurface ? BattlefieldFirepowerEvaluator.computeExchangeViability(exX, exP) : 1f;
            // Continuous piecewise-linear distance cost (no -391pt discontinuity cliff at 1500u that previously caused
            // wolfpacks approaching across 1500u to whip targets every 6s!).
            float score = (normDist <= 1500f)
                    ? (-normDist * 0.42f)
                    : (-(1500f * 0.42f) - (normDist - 1500f) * 0.68f);
            // Spec 01 C2-INV-27: Unified TSFC Approach-Commitment Target Hysteresis (continuous Time-to-Engage).
            // Applied once in the commitment block below (with full screened/backing/stray release guards) so closing
            // wolfpacks & strike divisions finish their run without double-stacking stickiness against real switches.
            if (anyAbleVisibleOrganizedCombatEnemy
                    && (myGroup == null || eDiv != myGroup.primaryThreatEnemyDivision)
                    && eDiv.id != null && eDiv.id.startsWith("unassigned_")
                    && dist > 950f * rScale) {
                score -= (rawVisFp < 26f) ? 520f : 280f;
            }
            if (myGroup != null && myDiv.side == 0 && !myGroup.isAlliedAi) {
                if (isEnemyDivisionAllIgnoredOrAvoided(engine, myGroup, eDiv)) {
                    if (dist > 900f * rScale) {
                        score -= 6500f;
                    }
                } else if (myGroup.playerPriorityEnemyDivision == eDiv) {
                    score += 850f;
                }
            }
            if (isStationBastion && anyAbleVisibleMobileCombatEnemy && dist > 1550f * rScale) {
                score -= 380f;
            }

            // Item F: Heavily deprioritize retreating ("unable") enemy divisions as long as able enemy divisions remain
            // (except in INTERCEPTION pursuit battles, where escaping enemy divisions are our primary targets!)
            boolean isPursuitInterception = (myGroup != null && myGroup.missionContext == DivisionModel.MissionContextType.INTERCEPTION);
            boolean isRearguardEscape = (myGroup != null && myGroup.missionContext == DivisionModel.MissionContextType.REARGUARD_ACTION);
            if (!isPursuitInterception
                    && anyAbleVisibleEnemy
                    && (myGroup == null || myGroup.currentPhase != BattlePhase.GENERAL_CHASE)
                    && (eDiv.isUnableDivision || eDiv.retreatingFraction >= 0.5f)) {
                score -= 1350f;
            }
            if (isPursuitInterception) {
                // Prioritize enemy divisions closest to the top (+Y) escape edge and in our flank lane
                float mapHalfH = (engine != null && engine.getMapHeight() > 0f) ? (engine.getMapHeight() * 0.5f) : 9000f;
                float escapeProgress = Math.max(0f, Math.min(1f, (visCentroid.y + mapHalfH) / Math.max(1f, mapHalfH * 2f)));
                score += escapeProgress * 420f;
                if (myDiv.pursuitSpawnZone != 0 && Math.signum(visCentroid.x) == myDiv.pursuitSpawnZone) {
                    score += 320f;
                }
            } else if (isRearguardEscape) {
                // In a rearguard escape, focus on the closest fast-closing pursuers threatening our fleet
                if (normDist <= 2200f) {
                    score += (2200f - normDist) * 0.24f;
                }
                if (eDiv.closingSpeedToEnemy > 15f) {
                    score += Math.min(260f, eDiv.closingSpeedToEnemy * 2.2f);
                }
            }

            // Spec 01 C2-INV-28: Priority-Ranked Smooth Continuous Overkill Distribution.
            // Count only peers with stronger claim to eDiv (already in engagement range, closer to eDiv than myDiv,
            // or higher TSF / deterministic ID tie-break when equidistant) and give previousTarget a 1.30x cushion
            // with a smooth ramp instead of a binary -1150 step cliff, eliminating multi-wolfpack target musical chairs!
            float peerClaimedOverkillFp = 0f;
            float effectiveOverkillCap = (eDiv == previousTarget)
                    ? (eDiv.overkillCapTsf * 1.30f)
                    : eDiv.overkillCapTsf;
            boolean myDivOverkillCapped = false;
            if (myGroup != null && anyAbleVisibleEnemy) {
                float myCommitDist = dist;
                float myLiveTsf = myDiv.getLiveTsfPower();
                float myInRangeFloor = Math.max(900f * rScale, myDiv.avgEngageRange * 1.25f);
                boolean myInRange = myCommitDist <= myInRangeFloor;
                for (DivisionState peer : myGroup.divisions) {
                    if (peer == null || peer == myDiv || !peer.isAbleCombatEffective()) continue;
                    DivisionState peerTgt = (peer.otcOrder != null && peer.otcOrder.targetEnemy != null)
                            ? peer.otcOrder.targetEnemy
                            : peer.targetEnemyDivision;
                    if (peerTgt == eDiv) {
                        float peerDist = (peer.centroid != null) ? distance(peer.centroid, visCentroid) : Float.MAX_VALUE;
                        float peerInRangeFloor = Math.max(900f * rScale, peer.avgEngageRange * 1.25f);
                        boolean peerInRange = peerDist <= peerInRangeFloor;
                        boolean peerHasPriority;
                        if (peerInRange != myInRange) {
                            peerHasPriority = peerInRange;
                        } else if (Math.abs(peerDist - myCommitDist) > 180f * rScale) {
                            peerHasPriority = peerDist < myCommitDist;
                        } else {
                            float peerTsf = peer.getLiveTsfPower();
                            if (Math.abs(peerTsf - myLiveTsf) > 1.5f) {
                                peerHasPriority = peerTsf > myLiveTsf;
                            } else {
                                String pid = peer.id != null ? peer.id : "";
                                String mid = myDiv.id != null ? myDiv.id : "";
                                peerHasPriority = pid.compareTo(mid) < 0;
                            }
                        }
                        if (peerHasPriority) {
                            peerClaimedOverkillFp += peer.getLiveTsfPower();
                        }
                    }
                }
                boolean otherUnderCapExists = false;
                for (DivisionState otherE : enemyDivs) {
                    if (otherE == null || otherE == eDiv || !otherE.isAbleCombatEffective()) continue;
                    if (!OtcAI.isDivisionVisibleToSide(engine, myDiv.side, otherE)) continue;
                    if (!otherE.isOverkilled) {
                        otherUnderCapExists = true;
                        break;
                    }
                }
                boolean skipCarrierBiasOverkillPenalty = myDiv.archetype != null
                        && myDiv.archetype.isCarrierArchetype()
                        && !hasEqualOrHigherUnderCapBiasAlternative(engine, myDiv.side, myDiv, eDiv, enemyDivs);
                if (otherUnderCapExists
                        && !skipCarrierBiasOverkillPenalty
                        && peerClaimedOverkillFp > 0.1f
                        && effectiveOverkillCap > 0.1f
                        && peerClaimedOverkillFp >= effectiveOverkillCap) {
                    myDivOverkillCapped = true;
                    float overRatio = Math.max(0f, (peerClaimedOverkillFp - effectiveOverkillCap) / Math.max(15f, effectiveOverkillCap));
                    // 50% less overkill-averse so divisions concentrate fire to finish wounded enemies cleanly
                    score -= Math.min(600f, 260f + overRatio * 340f);
                }
                // Enemy Center of Gravity & Beleaguered Friendly Line Relief
                if (myGroup.hasEnemyCenterOfGravity) {
                    float distToCog = distance(visCentroid, myGroup.enemyCenterOfGravity) / rScale;
                    float cogPull = Math.max(-280f, 150f - distToCog * 0.12f);
                    score += (cogPull > 0f) ? cogPull * exV : cogPull;
                }
                float friendReliefAccum = 0f;
                float friendRefMass = Math.max(22f, myGroup.totalFriendlyStrength * 0.15f);
                for (DivisionState friendDiv : myGroup.divisions) {
                    if (friendDiv == null || friendDiv == myDiv || !friendDiv.isAbleCombatEffective()) continue;
                    boolean friendIsLightFrigate = friendDiv.archetype != null && friendDiv.archetype.isFrigateArchetype();
                    if (friendIsLightFrigate && !friendDiv.hasShipNeedingHelp && friendDiv.avgFluxLevel < 0.62f) {
                        continue;
                    }
                    if (friendDiv.getLiveTsfPower() >= 18f
                            && friendDiv.localEnemyStrength >= 12f
                            && friendDiv.localForceRatio < 0.88f) {
                        float dFriend = distance(friendDiv.centroid, visCentroid) / rScale;
                        if (dFriend <= 2000f) {
                            float massShare = Math.min(1.0f, Math.max(0.30f, friendDiv.getLiveTsfPower() / friendRefMass));
                            friendReliefAccum += (2000f - dFriend) * 0.25f * massShare;
                        }
                    }
                }
                score += Math.min(420f, friendReliefAccum) * exV;
                if (myDiv.consentedWingSide != 0 && otherUnderCapExists) {
                    float latSide = Math.signum(visCentroid.x - myGroup.fleetCentroid.x);
                    if (latSide == myDiv.consentedWingSide) score += 180f;
                }
                if (myGroup.engagementZones != null
                        && myDiv.activeEngagementZoneIndex >= 0
                        && myDiv.activeEngagementZoneIndex < myGroup.activeEngagementZoneCount) {
                    DivisionModel.OtcEngagementZone myEz = myGroup.engagementZones[myDiv.activeEngagementZoneIndex];
                    if (myEz != null && myEz.active) {
                        float ezSpan = Math.max(750f * rScale, myEz.radius + 420f * rScale);
                        float dToMyEz = distance(visCentroid, myEz.center);
                        if (dToMyEz <= ezSpan) {
                            score += ((myDiv.activeEngagementZoneTtaSec <= 3.5f) ? 210f : 150f) * exV;
                        }
                    }
                }
            }

            // Item D: Bonus for enemy divisions pinched against a map edge or corner (restricted maneuver room)
            score += BattlefieldFirepowerEvaluator.computeEdgeProximityPinch(engine, visCentroid, eDiv.freeTimeRadius) * 210f * threatW;

            // Item D (Independent Ship Disposition Alignment):
            // In disorganized/semi-organized fleets (organizationRatio < 0.75), strongly prefer enemy divisions
            // near our friendly independent ships' projected centroid so our divisions fight alongside our independents!
            if (myGroup != null && myGroup.friendlyIndependentTsf >= 12f && myGroup.organizationRatio < 0.75f) {
                float dIndep = distance(myGroup.independentProjectedCentroid, visCentroid) / rScale;
                if (dIndep <= 1800f) {
                    score += (1800f - dIndep) * 0.28f * (1f - myGroup.organizationRatio);
                }
            }

            // Item F Defensive Counter: deprioritize enemy divisions suspected of feigning retreat
            if (eDiv.enemyFeignedRetreatSuspicion >= 0.60f) {
                score -= 260f;
            }

            boolean isCarrierDiv = (myDiv.archetype != null && myDiv.archetype.isCarrierArchetype())
                    || (preferMissilePrey && hasDivisionStrikeCraftCapability(myDiv));
            float evalNow = (engine != null) ? engine.getTotalElapsedTime(false) : 0f;
            DivisionMissionType myActiveMission = resolveActiveMission(myDiv, evalNow);
            boolean isStandoffSurfaceDiv = !isCarrierDiv
                    && (myActiveMission == DivisionMissionType.STANDOFF_ENGAGEMENT
                    || myActiveMission == DivisionMissionType.SCOUTING);
            boolean screenedByCloserEnemy = !isPursuitInterception
                    && anyAbleVisibleMobileCombatEnemy
                    && isEnemyDivisionScreenedByCloserEnemy(engine, myDiv, eDiv, enemyDivs);
            boolean eDivBackingIntoOwnLine = eDiv.currentIntent == DivisionIntentType.HAUL_OUT_TO_VENT
                    || eDiv.currentIntent == DivisionIntentType.TRADE_SPACE_FOR_TIME
                    || eDiv.currentIntent == DivisionIntentType.BREAK_OFF_AND_RETIRE;

            // Defeat-in-Detail: prefer isolated / collapsing enemy divisions (separated from mutual support or flux-locked),
            // UNLESS the high-flux enemy division has withdrawn behind fresh screening enemy divisions!
            if (eDiv.stationKeepingRatio > 1.45f && !screenedByCloserEnemy) {
                score += 320f;
            }
            if (visFp >= 18f) {
                float fluxBonusScale = (screenedByCloserEnemy && !isCarrierDiv)
                        ? (eDivBackingIntoOwnLine ? 0.10f : 0.35f)
                        : 1.0f;
                score += (eDiv.avgFluxLevel * 380f + (1.0f - eDiv.avgHullLevel) * 380f) * fluxBonusScale;
            }

            // Surface/Standoff Salient Screening Penalty: when an enemy division pulls back behind closer able enemy
            // warships, non-Reckless surface/standoff divisions switch targets onto the forward enemy jaw rather than
            // chasing into the throat of a U-shaped crossfire!
            if (!isCarrierDiv && screenedByCloserEnemy) {
                float effAgg = BattlefieldFirepowerEvaluator.resolveEffectivePursuitAggression(
                        myDiv.flagship, myDiv, isStandoffSurfaceDiv);
                float strictness = (myDiv.commander != null) ? myDiv.commander.stationKeepingStrictness : 1.10f;
                if (effAgg <= 1.40f) {
                    float baseScreenPen = isStandoffSurfaceDiv ? 720f : 500f;
                    if (eDivBackingIntoOwnLine) {
                        baseScreenPen += 240f;
                    }
                    score -= baseScreenPen * Math.max(0.75f, Math.min(1.35f, strictness));
                } else {
                    score -= 210f;
                }
            }

            // Spec 01 C2-INV-27: Unified TSFC Approach-Commitment Target Hysteresis.
            // Continuous Time-to-Engage (TTA <= 24s) commitment gradient (140..340, +90 on active TOT_ALPHA_STRIKE /
            // WORK_FLANK attack runs inside 2450u) prevents wolfpacks from ping-ponging between adjacent enemy divisions
            // every 6s mid-approach, while releasing immediately if previousTarget becomes overkilled, unable, an
            // unassigned stray while organized enemies exist, or withdraws behind a closer screening enemy division.
            boolean prevIsUnassignedStray = eDiv.id != null && eDiv.id.startsWith("unassigned_") && anyAbleVisibleOrganizedCombatEnemy;
            // Spec 01 C2-INV-35: a target whose frontage this division found saturated (no free TSFC-valid bearing and
            // guns not bearing) is worth less and holds no commitment, so the division seeks work elsewhere.
            boolean frontageSaturated = isFrontageSaturatedTarget(engine, myDiv, eDiv);
            if (frontageSaturated) {
                score -= 340f;
            }
            if (eDiv == previousTarget
                    && !frontageSaturated
                    && !myDivOverkillCapped
                    && !eDiv.isUnableDivision
                    && !prevIsUnassignedStray
                    && !myDiv.hasAdriftMember
                    && !myDiv.hasRearBlinkOrFlankInfiltration
                    && !(screenedByCloserEnemy && eDivBackingIntoOwnLine && !isCarrierDiv)) {
                boolean activeStrikeRun = myDiv.currentIntent == DivisionIntentType.TOT_ALPHA_STRIKE
                        || myDiv.currentIntent == DivisionIntentType.WORK_FLANK;
                float gapToEngage = Math.max(0f, dist - Math.max(myDiv.avgEngageRange, 550f * rScale));
                float ttaSec = gapToEngage / Math.max(30f, myDiv.avgMaxSpeed);
                if (ttaSec <= 24.0f) {
                    float ttaProximity = Math.max(0f, Math.min(1f, 1.0f - (ttaSec / 24.0f)));
                    score += 140f + 200f * ttaProximity;
                } else if (dist <= 1850f * rScale) {
                    score += 180f;
                }
                if (activeStrikeRun && dist <= 2450f * rScale) {
                    score += 90f;
                }
            }

            // Deprioritize civilian/auxiliary/armed-freighter groups when combat divisions exist
            if (eDiv.archetype == DivisionArchetype.SERVICE_GROUP || threatW <= 0.55f) {
                score -= 480f;
            }

            // Anti-Magnet Rule for Unassigned "Independent Contact" Stragglers:
            // Do not peel surface divisions or Carrier Voidstrikes off active organized enemy combat divisions
            // to chase stray unassigned ships across the map unless the straggler is at close quarters (< 1,250u)
            // or directly threatening a friendly carrier (< 1,650u)!
            boolean isUnassignedContactGroup = eDiv.id != null && eDiv.id.startsWith("unassigned_enemy_contacts_");
            if (!isPursuitInterception && isUnassignedContactGroup && anyAbleVisibleOrganizedCombatEnemy && rawVisFp < 45f) {
                boolean threateningFriendlyCarrier = false;
                if (myGroup != null && myGroup.divisions != null) {
                    for (int cIdx = 0, cLen = myGroup.divisions.size(); cIdx < cLen; cIdx++) {
                        DivisionState cDiv = myGroup.divisions.get(cIdx);
                        if (cDiv != null && cDiv.isCombatEffective()
                                && cDiv.archetype != null && cDiv.archetype.isCarrierArchetype()
                                && distance(cDiv.centroid, visCentroid) <= 1650f * CombatPhysicsProfile.getWeaponRangeScale(engine)) {
                            threateningFriendlyCarrier = true;
                            break;
                        }
                    }
                }
                if (!threateningFriendlyCarrier) {
                    float closeStragglerDist = 1250f * CombatPhysicsProfile.getWeaponRangeScale(engine);
                    if (dist > closeStragglerDist) {
                        score -= Math.min(560f, 260f + ((dist - closeStragglerDist) / CombatPhysicsProfile.getWeaponRangeScale(engine)) * 0.25f);
                    }
                    if (eDiv.getAliveMembers().size() <= 2) {
                        score -= 220f;
                    }
                }
            }

            boolean isLightDiv = myDiv.archetype != null
                    && (myDiv.archetype.isDestroyerArchetype()
                    || myDiv.archetype.isFrigateArchetype()
                    || myDiv.archetype.isPhaseArchetype());

            if (isCarrierDiv) {
                PermanentDivisionManager.VoidstrikeTargetingBias vsBias = myDiv.voidstrikeTargetingBias != null
                        ? myDiv.voidstrikeTargetingBias
                        : PermanentDivisionManager.VoidstrikeTargetingBias.CRUISERS_AND_CAPITALS;
                boolean strictBiasActive = vsBias != PermanentDivisionManager.VoidstrikeTargetingBias.FREE_SELECTION
                        || myDiv.voidstrikeFocusCarriers;
                int eBiasTier = getVoidstrikeTargetBiasTier(engine, myDiv.side, myDiv, eDiv);
                int maxBiasTier = getMaxVisibleVoidstrikeBiasTier(engine, myDiv.side, myDiv, enemyDivs);
                if (!strictBiasActive || eBiasTier < maxBiasTier) {
                    if (isEnemyDivisionScreenedByCloserEnemy(engine, myDiv, eDiv, enemyDivs)) {
                        score -= 780f;
                    }
                }
                score += computeVoidstrikeTargetBiasAdjustment(engine, myDiv.side, myDiv, eDiv, enemyDivs);
                float carrierAaSat = BattlefieldFirepowerEvaluator.evaluateEnemyDivisionAntiAirSaturation(
                        engine, myDiv.side, eDiv, myDiv.centroid);
                score -= Math.min(260f, carrierAaSat * 0.36f);
                boolean enemyIsLightSkirmisher = eDiv.archetype != null && eDiv.archetype.isLightSkirmisherArchetype();
                boolean isUnassignedStragglerForAir = isUnassignedContactGroup
                        && eDiv.getAliveMembers().size() <= 2
                        && rawVisFp < 40f;
                if (isUnassignedStragglerForAir && (anyAbleVisibleHeavyOrLineEnemy || anyAbleVisibleOrganizedCombatEnemy)) {
                    score -= 780f;
                }
                if (vsBias == PermanentDivisionManager.VoidstrikeTargetingBias.FREE_SELECTION) {
                    if (enemyIsLightSkirmisher) {
                        if (eDiv.avgMaxSpeed >= 155f || eDiv.getAliveMembers().size() <= 2) {
                            score -= 220f;
                        }
                    } else if (eDiv.archetype != null
                            && (eDiv.archetype.isDestroyerArchetype()
                            || eDiv.archetype.isCruiserArchetype()
                            || eDiv.archetype.isBattleshipArchetype()
                            || eDiv.archetype.isCarrierArchetype())) {
                        score += 240f;
                    }
                } else {
                    if (enemyIsLightSkirmisher) {
                        if (anyAbleVisibleHeavyOrLineEnemy) {
                            score -= 540f;
                        }
                        if (eDiv.avgMaxSpeed >= 155f || eDiv.getAliveMembers().size() <= 2) {
                            score -= 320f;
                        }
                    } else if (eDiv.archetype != null
                            && (eDiv.archetype.isDestroyerArchetype()
                            || eDiv.archetype.isCruiserArchetype()
                            || eDiv.archetype.isBattleshipArchetype()
                            || eDiv.archetype.isCarrierArchetype())) {
                        score += 420f;
                        if (eDiv.getAliveMembers().size() >= 2) {
                            score += 220f;
                        }
                    }
                }
            }

            // Damage-type matchup affinity: kinetic-rich divisions prefer cracking shielded low-flux formations;
            // HE/anti-armor divisions prefer finishing shieldless armor bricks or high-flux/stripped divisions
            // (scaled as a tie-breaker so it never overrides OTC / fleet concentration of force).
            float dmgMatchup = BattlefieldFirepowerEvaluator.computeDamageTypeMatchupMultiplier(engine, myDiv, eDiv);
            score += (dmgMatchup - 1.0f) * 420f;

            if (BattlefieldFirepowerEvaluator.isDivisionUnderConvergence(myGroup, myDiv)) {
                // Convergence Division Commander (Alpha Core flagship or non-human fleet):
                // Uses non-linear Phase-Space Convergence (Time + Space + Firepower rolled into one)
                score += BattlefieldFirepowerEvaluator.computeConvergenceTargetScore(engine, myDiv, eDiv, myGroup) * 0.55f;
                if (preferMissilePrey) {
                    float mslAaSat = BattlefieldFirepowerEvaluator.evaluateEnemyDivisionAntiAirSaturation(
                            engine, myDiv.side, eDiv, myDiv.centroid);
                    score += eDiv.avgFluxLevel * 450f - Math.min(220f, mslAaSat * 0.32f);
                }
            } else {
                // Human Division Commander: weights Time reachability, Space Weak Point/Strongpoint seams, and Firepower
                if (myGroup != null && eDiv == myGroup.primaryThreatEnemyDivision && dist <= 2400f) {
                    score += 320f * OtcAI.computeOrganizationC2Scale(myGroup) * exV;
                }
                score += BattlefieldFirepowerEvaluator.computeHumanDirectionalSeamBonus(
                        myDiv, eDiv, visCentroid, dist, visFp, 110f, 135f, 80f, 30f);
                if (preferMissilePrey) {
                    // Missile destroyers/cruisers love enemy Destroyers, Cruisers, Carriers, or high-flux targets
                    if (eDiv.archetype != null
                            && (eDiv.archetype.isDestroyerArchetype()
                            || eDiv.archetype.isHeavyLineArchetype()
                            || eDiv.archetype.isCarrierArchetype())) {
                        score += 420f;
                    }
                    float mslAaSat = BattlefieldFirepowerEvaluator.evaluateEnemyDivisionAntiAirSaturation(
                            engine, myDiv.side, eDiv, myDiv.centroid);
                    score += eDiv.avgFluxLevel * 600f - Math.min(220f, mslAaSat * 0.32f);
                } else {
                    // Spec 01 C2-INV-36: the threat-mass pull counts to the extent this division can trade with the
                    // target (replaces the hull-class EHP and anvil-versus-screen rules).
                    score += visFp * 6f * exV;
                }
            }

            // Spec 01 C2-INV-36: own marginal exchange, and Time: a target this division cannot bring to battle costs.
            if (exchangeSurface) {
                score += BattlefieldFirepowerEvaluator.computeExchangeScoreTerm(exX, exP);
                score -= 340f * BattlefieldFirepowerEvaluator.clampVal((1f - exP) / 0.6f, 0f, 1f);
            }

            if (score > bestScore) {
                bestScore = score;
                best = eDiv;
            }
        }
        return best;
    }

    /**
     * Returns true if {@code targetDiv} lies behind another visible able enemy division {@code blocker} along the
     * approach corridor from {@code myDiv.centroid}, such that strike craft or ships advancing toward {@code targetDiv}
     * would have to fly through {@code blocker}'s AA / engagement envelope first.
     */
    static boolean isEnemyDivisionScreenedByCloserEnemy(
            CombatEngineAPI engine,
            DivisionState myDiv,
            DivisionState targetDiv,
            List<DivisionState> enemyDivs) {
        if (myDiv == null || targetDiv == null || enemyDivs == null || enemyDivs.size() <= 1) {
            return false;
        }
        Vector2f origin = myDiv.centroid;
        Vector2f tgtPos = OtcAI.getVisibleCentroidForSide(engine, myDiv.side, targetDiv);
        if (origin == null || tgtPos == null) return false;
        float dx = tgtPos.x - origin.x;
        float dy = tgtPos.y - origin.y;
        float dTarget = (float) Math.sqrt(dx * dx + dy * dy);
        if (dTarget <= 1150f) return false;
        float uX = dx / dTarget;
        float uY = dy / dTarget;

        for (DivisionState other : enemyDivs) {
            if (other == null || other == targetDiv || !other.isAbleCombatEffective()) continue;
            if (!OtcAI.isDivisionVisibleToSide(engine, myDiv.side, other)) continue;
            if (other.archetype == DivisionArchetype.SERVICE_GROUP) continue;
            Vector2f oPos = OtcAI.getVisibleCentroidForSide(engine, myDiv.side, other);
            if (oPos == null) continue;
            float odx = oPos.x - origin.x;
            float ody = oPos.y - origin.y;
            float dOther = (float) Math.sqrt(odx * odx + ody * ody);
            if (dOther + 360f >= dTarget) continue;
            float proj = odx * uX + ody * uY;
            float perp = Math.abs(odx * (-uY) + ody * uX);
            float corridorWidth = 920f + Math.max(120f, other.stationKeepingRadius * 0.65f);
            if (proj > 180f && proj < (dTarget - 220f) && perp <= corridorWidth) {
                return true;
            }
        }
        return false;
    }

    static void directShipAndFightersOntoTarget(ShipAPI ship, ShipwideAIFlags flags, ShipAPI focusEnemyShip) {
        directShipAndFightersOntoTarget(ship, flags, focusEnemyShip, null);
    }

    public static void directShipAndFightersOntoTarget(
            ShipAPI ship,
            ShipwideAIFlags flags,
            ShipAPI focusEnemyShip,
            DivisionState div) {
        if (focusEnemyShip == null || !focusEnemyShip.isAlive() || focusEnemyShip.isHulk()) return;
        float now = (com.fs.starfarer.api.Global.getCombatEngine() != null)
                ? com.fs.starfarer.api.Global.getCombatEngine().getTotalElapsedTime(false)
                : 0f;
        if (!ShipSystemCoordinator.shouldSuppressManeuverTargetForLinearSkill(ship, div, null, now)) {
            flags.setFlag(AIFlags.MANEUVER_TARGET, FLAG_TTL, focusEnemyShip);
        } else {
            flags.unsetFlag(AIFlags.MANEUVER_TARGET);
        }
        if (ship.getNumFighterBays() > 0 && (div == null || div.currentStrikeCraftIntent == null)) {
            applyCarrierBayTargetObservanceFlags(ship, flags, focusEnemyShip, div);
        }
        ShipAPI currTarget = ship.getShipTarget();
        float distFocus = distance(ship.getLocation(), focusEnemyShip.getLocation());
        float shipReach = resolveShipDirectFireReach(ship, div);
        boolean doNotPursueActive = flags != null && flags.hasFlag(AIFlags.DO_NOT_PURSUE);
        float killPress = (div != null) ? Math.max(0f, Math.min(1f, div.focusTargetKillPress)) : 0f;
        boolean focusHighPriority = (focusEnemyShip.getFluxTracker() != null
                        && focusEnemyShip.getFluxTracker().isOverloadedOrVenting())
                || focusEnemyShip.getFluxLevel() >= 0.48f
                || focusEnemyShip.getHullLevel() < 0.72f
                || killPress >= 0.30f;
        // Spec 01 C2-INV-31: Wide LINE_ABREAST gunlines (e.g. 3-5 battleships spaced 480-600u laterally) sit at
        // diagonal distances ~1.08-1.22x main-battery reach from the division's designated focus ship. A 1.03x cliff
        // broke battle lines into indecisive 1v1 parallel lanes; allow cross-fire reticle & turret convergence out to
        // 1.18-1.26x reach while keeping BasicShipAI.setTargetOverride gated below against solo forward lunges!
        boolean divUnderConvergence = BattlefieldFirepowerEvaluator.isDivisionUnderConvergence(null, div);
        float crossFireReachMult = divUnderConvergence
                ? 1.26f
                : (1.16f + (focusHighPriority ? 0.08f : 0f) + 0.04f * killPress);
        float currDist = (currTarget != null && currTarget.getLocation() != null)
                ? distance(ship.getLocation(), currTarget.getLocation())
                : Float.MAX_VALUE;
        boolean currClearlyBetterLocal = currTarget != null
                && currTarget != focusEnemyShip
                && currTarget.isAlive()
                && !currTarget.isHulk()
                && !(focusHighPriority && currTarget.getFluxLevel() + 0.22f < focusEnemyShip.getFluxLevel());
        boolean wingmanKeepCloserInRangeTarget = currClearlyBetterLocal
                && ((distFocus > shipReach * (crossFireReachMult + 0.08f) && currDist <= shipReach * 1.02f)
                || (doNotPursueActive && distFocus > shipReach * crossFireReachMult && currDist <= shipReach * 0.98f));
        if (wingmanKeepCloserInRangeTarget && doNotPursueActive && flags != null) {
            flags.setFlag(AIFlags.MANEUVER_TARGET, FLAG_TTL, currTarget);
            clearBasicShipAiTargetOverride(ship);
            return;
        }
        float focusLockDist = divUnderConvergence
                ? Math.max(1950f, shipReach * 1.28f)
                : Math.max(1680f, shipReach * crossFireReachMult);
        boolean convLock = div != null && !wingmanKeepCloserInRangeTarget && distFocus <= focusLockDist;
        boolean preferFocus = !wingmanKeepCloserInRangeTarget
                && (currTarget == null
                || !currTarget.isAlive()
                || currTarget.isHulk()
                || convLock
                || distFocus + 250f < currDist);
        boolean isPlayerShip = false;
        try {
            CombatEngineAPI engine = com.fs.starfarer.api.Global.getCombatEngine();
            isPlayerShip = (engine != null && ship == engine.getPlayerShip());
        } catch (Throwable ignored) {
        }
        // Never overwrite the human player's R-key target reticle (ship.setShipTarget) on engine.getPlayerShip(),
        // even when Autopilot is enabled (since players frequently use R to aim manual missile groups or inspect flux).
        if (preferFocus && !isPlayerShip) {
            ship.setShipTarget(focusEnemyShip);
        }
        // When DO_NOT_PURSUE is active and focusEnemyShip has retreated outside direct-fire gun reach, NEVER stamp
        // BasicShipAI.setTargetOverride onto that out-of-range ship — vanilla BasicShipAI otherwise triggers an
        // unrestrainable forward finish-him lunge (including Maneuvering Jets) straight into enemy screening lines!
        float safeOverrideMult = 1.06f + 0.10f * killPress;
        if (doNotPursueActive && distFocus > shipReach * safeOverrideMult) {
            clearBasicShipAiTargetOverride(ship);
            return;
        }
        float overrideMaxDist = Math.max(2200f, shipReach * 1.28f);
        if (!wingmanKeepCloserInRangeTarget
                && distFocus <= overrideMaxDist
                && (preferFocus || distFocus <= currDist + Math.max(450f, shipReach * 0.25f))) {
            applyBasicShipAiTargetOverride(ship, focusEnemyShip);
        }
    }

    /** Spec 01 C2-INV-37 (Wave 3.2): Single-source-of-truth delegation to BattlefieldFirepowerEvaluator. */
    static float resolveShipDirectFireReach(ShipAPI ship, DivisionState div) {
        return BattlefieldFirepowerEvaluator.resolveShipDirectFireReach(ship, div);
    }

    private static void applyCarrierBayTargetObservanceFlags(
            ShipAPI ship,
            ShipwideAIFlags flags,
            ShipAPI targetEnemyShip,
            DivisionState div) {
        if (ship == null || targetEnemyShip == null || !targetEnemyShip.isAlive() || targetEnemyShip.isHulk()) return;
        VoidstrikeCoordinator.CarrierBayComposition bayComp = VoidstrikeCoordinator.analyzeCarrierBayComposition(ship);
        if (bayComp.totalWings > 0 && !bayComp.hasOffensiveCapableWings()) {
            flags.unsetFlag(AIFlags.CARRIER_FIGHTER_TARGET);
            ship.setForceCarrierTarget(null);
            return;
        }
        CombatEngineAPI activeEng = VoidstrikeCoordinator.lastVoidstrikeUpdateEngine;
        if (activeEng == null) {
            try {
                activeEng = com.fs.starfarer.api.Global.getCombatEngine();
            } catch (Throwable ignored) {
            }
        }
        int side = (div != null) ? div.side : (ship.getOwner() == 0 ? 0 : 1);
        if (!OtcAI.isShipVisibleToSide(activeEng, side, targetEnemyShip)) {
            return;
        }
        if (div != null && div.currentStrikeCraftIntent == null) {
            DivisionIntentType scIntent = div.getEffectiveStrikeCraftIntent();
            boolean explicitLongRangeStrike = scIntent == DivisionIntentType.LAUNCH_DECKLOAD_STRIKE
                    || scIntent == DivisionIntentType.LAUNCH_ALPHA_STRIKE
                    || scIntent == DivisionIntentType.LAUNCH_SEARCH_AND_DESTROY
                    || scIntent == DivisionIntentType.MARSHAL_FOR_STRIKE
                    || scIntent == DivisionIntentType.FLY_CYCLIC_STRIKES
                    || scIntent == DivisionIntentType.FLY_FIGHTER_SWEEP
                    || scIntent == DivisionIntentType.FLY_ARMED_RECONNAISSANCE
                    || scIntent == DivisionIntentType.TOT_ALPHA_STRIKE
                    || scIntent == DivisionIntentType.PRESS_HOME;
            if (!VoidstrikeCoordinator.isCarrierInCombatContactForFighterLaunch(
                    ship, ship, targetEnemyShip, div, null, bayComp.maxOffensiveWingRange, explicitLongRangeStrike, false)) {
                return;
            }
        }
        if (div != null && VoidstrikeCoordinator.hasAnyWingReservedForCapOnCarrier(div, ship)) {
            return;
        }
        boolean holdingForCoord = div != null
                && div.voidstrikeCoordination == VoidstrikeCoordinationMode.COORDINATED
                && (div.voidstrikeStage == 0 || div.voidstrikeStage == 1);
        if (holdingForCoord) return;
        VoidstrikeTargetObservance obs = (div != null && div.voidstrikeObservance != null)
                ? div.voidstrikeObservance
                : VoidstrikeTargetObservance.MEDIUM;
        ShipAPI carrierStrikeTgt = VoidstrikeCoordinator.resolveSurvivableSquadronTargetShip(
                ship, div, null, null, targetEnemyShip, obs, true);
        if (carrierStrikeTgt == null || !carrierStrikeTgt.isAlive() || carrierStrikeTgt.isHulk()) {
            carrierStrikeTgt = targetEnemyShip;
        }
        boolean splitTargetsActive = div != null
                && div.voidstrikeSplitMode == PermanentDivisionManager.VoidstrikeSplitMode.SPLIT_TARGETS;
        if (obs == VoidstrikeTargetObservance.HIGH) {
            if (!splitTargetsActive) {
                ship.setForceCarrierTarget(carrierStrikeTgt);
                ship.setForceCarrierTargetTime(1.2f);
            }
            flags.setFlag(AIFlags.CARRIER_FIGHTER_TARGET, 1.2f, carrierStrikeTgt);
        } else if (obs == VoidstrikeTargetObservance.MEDIUM) {
            if (!splitTargetsActive) {
                ship.setForceCarrierTarget(carrierStrikeTgt);
                ship.setForceCarrierTargetTime(0.9f);
            }
            flags.setFlag(AIFlags.CARRIER_FIGHTER_TARGET, 0.9f, carrierStrikeTgt);
        } else {
            flags.setFlag(AIFlags.CARRIER_FIGHTER_TARGET, FLAG_TTL * 0.6f, carrierStrikeTgt);
        }
    }

    /**
     * Applies fighter-bay target flags for divisions running an independent Strike Craft Mission (CAP, Sweep, Recon,
     * Cyclic/Deckload/Alpha Voidstrike, or Reserve) so ship hull maneuver targets never hijack squadron missions.
     */
    private static void applyIndependentStrikeCraftTargetFlags(
            ShipAPI ship,
            ShipwideAIFlags flags,
            ShipAPI strikeFocusEnemyShip,
            DivisionState div) {
        if (ship == null || flags == null || div == null || div.currentStrikeCraftIntent == null) return;
        if (ship.getNumFighterBays() <= 0 && (ship.getAllWings() == null || ship.getAllWings().isEmpty())) return;
        VoidstrikeCoordinator.CarrierBayComposition bayComp = VoidstrikeCoordinator.analyzeCarrierBayComposition(ship);
        if (bayComp.totalWings > 0 && !bayComp.hasOffensiveCapableWings()) {
            flags.unsetFlag(AIFlags.CARRIER_FIGHTER_TARGET);
            ship.setForceCarrierTarget(null);
            return;
        }
        DivisionIntentType scIntent = div.currentStrikeCraftIntent;
        if (scIntent == DivisionIntentType.HOLD_IN_RESERVE) {
            flags.unsetFlag(AIFlags.CARRIER_FIGHTER_TARGET);
            ship.setForceCarrierTarget(null);
            return;
        }
        if (scIntent == DivisionIntentType.FLY_COMBAT_SPACE_PATROL) {
            DivisionState scFriend = div.getEffectiveStrikeCraftTargetFriendlyDivision();
            ShipAPI protectedAnchor = (scFriend != null && scFriend.flagship != null && scFriend.flagship.isAlive())
                    ? scFriend.flagship
                    : ship;
            boolean inCapInterceptBand = strikeFocusEnemyShip != null
                    && strikeFocusEnemyShip.isAlive()
                    && !strikeFocusEnemyShip.isHulk()
                    && (distance(ship.getLocation(), strikeFocusEnemyShip.getLocation()) <= 1100f
                    || distance(protectedAnchor.getLocation(), strikeFocusEnemyShip.getLocation()) <= 1250f);
            if (inCapInterceptBand) {
                applyCarrierBayTargetObservanceFlags(ship, flags, strikeFocusEnemyShip, div);
            } else {
                flags.unsetFlag(AIFlags.CARRIER_FIGHTER_TARGET);
                ship.setForceCarrierTarget(null);
            }
            return;
        }
        if (strikeFocusEnemyShip != null && strikeFocusEnemyShip.isAlive() && !strikeFocusEnemyShip.isHulk()) {
            applyCarrierBayTargetObservanceFlags(ship, flags, strikeFocusEnemyShip, div);
        }
    }

    /**
     * Spec 01 C2-INV-37 (Wave 3.3): Routes focus-target overrides through public
     * {@link ShipCaptainAI#applyPublicTargetOverride(ShipAPI, ShipAPI)} ({@code ShipAIPlugin.setTargetOverride}),
     * eliminating {@code instanceof BasicShipAI} / third-party wrapper blindness with zero {@code java.lang.reflect}.
     */
    static void applyBasicShipAiTargetOverride(ShipAPI ship, ShipAPI focusEnemyShip) {
        if (ship == null || focusEnemyShip == null) return;
        ShipCaptainAI.applyPublicTargetOverride(ship, focusEnemyShip);
    }

    public static Object unwrapToInnerShipAi(ShipAIPlugin ai) throws Throwable {
        Object targetAi = ai;
        for (int depth = 0; depth < 4 && targetAi != null; depth++) {
            if (targetAi instanceof ShipCaptainAI) {
                targetAi = ((ShipCaptainAI) targetAi).getInnerDelegate();
            } else if (shipAiWrapperClass != null && shipAiWrapperClass.isInstance(targetAi) && unwrapAiHandle != null) {
                targetAi = unwrapAiHandle.invoke(targetAi);
            } else {
                break;
            }
        }
        return targetAi;
    }

    static void clearBasicShipAiTargetOverride(ShipAPI ship) {
        if (ship == null) return;
        ShipCaptainAI.applyPublicTargetOverride(ship, null);
    }

    static DivisionState findEnemyDivisionNearPoint(
            CombatEngineAPI engine,
            int side,
            BattleGroupState enemyGroup,
            Vector2f point,
            float maxDist) {
        if (enemyGroup == null || point == null) return null;
        DivisionState best = null;
        float bestDist = maxDist;
        for (DivisionState eDiv : OtcAI.getEffectiveEnemyDivisions(engine, enemyGroup)) {
            if (eDiv == null || !eDiv.isCombatEffective()) continue;
            if (!OtcAI.isDivisionVisibleToSide(engine, side, eDiv)) continue;
            Vector2f ePos = OtcAI.getVisibleCentroidForSide(engine, side, eDiv);
            float d = distance(point, ePos);
            if (d <= bestDist) {
                bestDist = d;
                best = eDiv;
            }
        }
        return best;
    }

    static DivisionState findEndangeredFriendlyDivision(DivisionState myDiv, BattleGroupState myGroup) {
        DivisionState best = null;
        float bestUrgency = 0f;
        for (DivisionState other : myGroup.divisions) {
            if (other == myDiv || !other.isAbleCombatEffective()) continue;
            boolean geometricRearOrAdriftCrisis = other.hasAdriftMember || other.hasRearBlinkOrFlankInfiltration;
            if (other.localEnemyStrength < (geometricRearOrAdriftCrisis ? 8f : 12f)) continue;
            // Do not relieve a division that already has local overmatch advantage (>= 0.85), UNLESS it suffers a
            // flamed-out/adrift hull or rear-engine blink infiltration (< 1.18x)!
            if (other.localForceRatio >= (geometricRearOrAdriftCrisis ? 1.18f : 0.85f)) continue;
            // Never relieve the division that is on its way to relieve us (mutual-relief ping-pong)
            if (other.currentIntent == DivisionIntentType.REINFORCE_DIVISION && other.targetFriendlyDivision == myDiv) continue;

            // Prevent relief dogpiling: if another friendly division is already relieving 'other', skip it
            boolean alreadyReinforced = false;
            for (DivisionState peer : myGroup.divisions) {
                if (peer != myDiv && peer != other && peer.isCombatEffective()
                        && peer.currentIntent == DivisionIntentType.REINFORCE_DIVISION
                        && peer.targetFriendlyDivision == other) {
                    alreadyReinforced = true;
                    break;
                }
            }
            if (alreadyReinforced) continue;

            float urgency = Math.max(0f, 1.0f - other.localForceRatio) * 1000f;
            if (other.hasShipNeedingHelp) {
                urgency += 300f;
            }
            if (other.hasAdriftMember) {
                urgency += 380f;
            } else if (other.hasRearBlinkOrFlankInfiltration) {
                urgency += 320f;
            }
            if (other.archetype.isCarrierArchetype()
                    || other.archetype.isBattleshipArchetype()) {
                urgency += 200f;
            } else if (other.archetype == DivisionArchetype.CRUISER_DIVISION) {
                urgency += 120f;
            }

            float dist = distance(myDiv.centroid, other.centroid);
            if (urgency > 350f && dist < 4200f) {
                float net = urgency - dist * 0.12f;
                if (net > bestUrgency) {
                    bestUrgency = net;
                    best = other;
                }
            }
        }
        return best;
    }

    static DivisionState findHeavyFriendlyDivisionToScreen(DivisionState myDiv, BattleGroupState myGroup) {
        DivisionState best = null;
        float bestScore = -Float.MAX_VALUE;
        for (DivisionState other : myGroup.divisions) {
            if (other == myDiv || !other.isAbleCombatEffective()) continue;
            boolean isHeavy = other.archetype.isBattleshipArchetype()
                    || other.archetype.isCarrierArchetype()
                    || other.archetype == DivisionArchetype.CRUISER_DIVISION;
            if (!isHeavy) continue;
            if (!myDiv.underDirectObjectiveOrder
                    && !myDiv.underDirectWaypointOrder
                    && (other.underDirectObjectiveOrder || other.underDirectWaypointOrder)
                    && !other.isAssaultObjectiveOrder()
                    && myGroup.otcCommandedDivisionCount >= 2
                    && distance(other.centroid, myGroup.otcTaskGroupCentroid) > 3400f) {
                continue;
            }

            // A Mixed Carrier division already has organic escorts; only assign an extra
            // screening division if it is under local enemy pressure or lost its escorts.
            if (other.archetype == DivisionArchetype.CARRIER_GROUP
                    && other.getAliveMembers().size() >= 2
                    && other.localEnemyStrength < 15f
                    && !other.hasAdriftMember
                    && !other.hasRearBlinkOrFlankInfiltration) {
                continue;
            }

            // Cap screening to at most 1 screening division per heavy division to prevent fleet-wide screen dogpiling
            boolean alreadyScreenedByPeer = false;
            for (DivisionState peer : myGroup.divisions) {
                if (peer != myDiv && peer != other && peer.isCombatEffective()
                        && peer.currentIntent == DivisionIntentType.TAKE_SCREENING_STATION
                        && peer.targetFriendlyDivision == other) {
                    alreadyScreenedByPeer = true;
                    break;
                }
            }
            if (alreadyScreenedByPeer) continue;

            // Keep existing screen target sticky to avoid ping-ponging between two heavy divisions
            float stickyBonus = (myDiv.currentIntent == DivisionIntentType.TAKE_SCREENING_STATION
                    && myDiv.targetFriendlyDivision == other) ? 350f : 0f;

            float dist = distance(myDiv.centroid, other.centroid);
            float score = other.getLiveTsfPower() * 10f - dist * 0.3f + stickyBonus;
            if (other.archetype.isBattleshipArchetype()) {
                score += 650f;
            } else if (other.archetype.isCarrierArchetype()) {
                score += 450f;
            }
            if (other.hasAdriftMember) {
                score += 580f;
            } else if (other.hasRearBlinkOrFlankInfiltration) {
                score += 440f;
            }
            if (score > bestScore) {
                bestScore = score;
                best = other;
            }
        }
        return best;
    }

    static DivisionState resolveEnemyDivisionContainingShip(
            ShipAPI enemyShip,
            BattleGroupState enemyGroup,
            DivisionState fallbackEnemyDiv) {
        if (enemyShip != null && enemyShip.isAlive() && !enemyShip.isHulk() && enemyGroup != null) {
            for (int i = 0, n = enemyGroup.divisions.size(); i < n; i++) {
                DivisionState ed = enemyGroup.divisions.get(i);
                if (ed != null && ed.members.contains(enemyShip)) {
                    return ed;
                }
            }
        }
        return fallbackEnemyDiv;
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

    /**
     * Intra-Division Wingman "Clear-My-Six" Focus Override (Spec 01 C2-INV-17):
     * When a Remnant blinker or flanker jumps behind a teammate's unshielded stern cone (or attacks an adrift sister),
     * adjacent healthy wingmen whose guns can reach the assassin—and who do not have to turn their own unshielded
     * sterns to a point-blank frontal enemy—immediately redirect focus fire onto that stern assassin to strip/destroy
     * it before it disables their neighbor's engines!
     */
    public static ShipAPI resolveShipAntiBlinkFocusOverride(
            ShipAPI ship,
            ShipAPI defaultFocusEnemy,
            DivisionState div) {
        if (ship == null || div == null || !div.hasRearBlinkOrFlankInfiltration) {
            return defaultFocusEnemy;
        }
        if (div.underDirectEnemyOrder && div.directTargetEnemyShip != null && div.directTargetEnemyShip.isAlive()) {
            return defaultFocusEnemy;
        }
        ShipAPI assassin = div.rearInfiltratorEnemyShip;
        if (assassin == null || !assassin.isAlive() || assassin.isHulk() || assassin.getLocation() == null) {
            return defaultFocusEnemy;
        }
        if (ship.getLocation() == null) {
            return defaultFocusEnemy;
        }
        float distAssassin = distance(ship.getLocation(), assassin.getLocation());
        float shipReach = resolveShipDirectFireReach(ship, div);
        if (distAssassin > Math.max(1150f, shipReach * 1.12f)) {
            return defaultFocusEnemy;
        }
        float distDefault = (defaultFocusEnemy != null && defaultFocusEnemy.isAlive() && defaultFocusEnemy.getLocation() != null)
                ? distance(ship.getLocation(), defaultFocusEnemy.getLocation())
                : Float.MAX_VALUE;
        boolean slowFront = BattlefieldFirepowerEvaluator.isSlowFrontShieldHull(ship);

        if (ship != div.rearThreatProtectedMember) {
            // Wingman cross-cover: adjacent line-abreast sister ship clears her neighbor's exposed tail!
            if (slowFront && distDefault < 640f && defaultFocusEnemy != null && defaultFocusEnemy.getLocation() != null) {
                float fx = CombatPhysicsProfile.fastCosDeg(ship.getFacing());
                float fy = CombatPhysicsProfile.fastSinDeg(ship.getFacing());
                float ddx = defaultFocusEnemy.getLocation().x - ship.getLocation().x;
                float ddy = defaultFocusEnemy.getLocation().y - ship.getLocation().y;
                float cosToDefault = (distDefault > 1f) ? ((ddx * fx + ddy * fy) / distDefault) : 1.0f;
                if (cosToDefault > 0.20f) {
                    float dx = assassin.getLocation().x - ship.getLocation().x;
                    float dy = assassin.getLocation().y - ship.getLocation().y;
                    float cosToAssassin = (distAssassin > 1f) ? ((dx * fx + dy * fy) / distAssassin) : 1.0f;
                    // Cos(118 deg) = -0.47: if a heavy enemy is < 640u off our bow and the assassin is also deep behind our
                    // OWN stern, don't expose our own rear to a point-blank bow capital
                    if (cosToAssassin < -0.47f) {
                        return defaultFocusEnemy;
                    }
                }
            }
            return assassin;
        }

        // Victim self-defense: pivot shield & guns onto the stern assassin unless pinned by a closer point-blank bow enemy
        if (BattlefieldFirepowerEvaluator.isShipEnginesAdriftOrCrippled(ship)
                || distDefault > Math.max(580f, distAssassin + 240f)) {
            return assassin;
        }
        return defaultFocusEnemy;
    }

    /**
     * Spec 01 C2-INV-31: Resolves and latches the division's concentrated-fire focus target ({@code designatedFocusShip}),
     * counts how many able division warships can bring direct-fire batteries onto it ({@code focusTargetBearingShips}),
     * and computes the continuous flux-advantage {@code focusTargetKillPress} ([0..1]) used by battle lines to press
     * into decisive kill range when a focused enemy battleship/cruiser begins to buckle.
     */
    public static ShipAPI updateDivisionConcentratedFocusTarget(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            float now) {
        if (div == null) return null;
        ShipAPI focus = pickFocusEnemyShip(
                engine,
                div.side,
                div.targetEnemyDivision,
                div.centroid,
                BattlefieldFirepowerEvaluator.isDivisionUnderConvergence(myGroup, div),
                myGroup,
                div);
        if (div.underDirectEnemyOrder
                && div.directTargetEnemyShip != null
                && div.directTargetEnemyShip.isAlive()
                && !div.directTargetEnemyShip.isHulk()
                && OtcAI.isShipVisibleToSide(engine, div.side, div.directTargetEnemyShip)) {
            focus = div.directTargetEnemyShip;
        }
        StrikePlan plan = (myGroup != null) ? myGroup.strikePlan : null;
        if (!div.underDirectEnemyOrder
                && plan != null && plan.committed && plan.focusShip != null
                && plan.focusShip.isAlive() && !plan.focusShip.isHulk()
                && (plan.participants.contains(div) || div == myGroup.mainEffortDivision)
                && OtcAI.isShipVisibleToSide(engine, div.side, plan.focusShip)) {
            focus = plan.focusShip;
        }
        // Spec 01 C2-INV-31/32 (P3): Honor 3.5-second focus-target dwell hysteresis (`focusTargetLockedSince`) so
        // divisions do not ping-pong designated focus ships every tick while the current focus hull is still alive,
        // visible, and in the assigned enemy division (always overridden by direct player orders or committed strikes).
        boolean forcedFocus = div.underDirectEnemyOrder
                || (plan != null && plan.committed && plan.focusShip == focus);
        ShipAPI prevFocus = div.designatedFocusShip;
        if (!forcedFocus
                && prevFocus != null
                && prevFocus != focus
                && prevFocus.isAlive()
                && !prevFocus.isHulk()
                && OtcAI.isShipVisibleToSide(engine, div.side, prevFocus)
                && div.focusTargetLockedSince > -50f
                && (now - div.focusTargetLockedSince) < 3.5f
                && div.targetEnemyDivision != null
                && div.targetEnemyDivision.members.contains(prevFocus)
                && (focus == null || focus.getFluxLevel() < 0.78f)) {
            focus = prevFocus;
        }
        if (focus != div.designatedFocusShip) {
            div.designatedFocusShip = focus;
            div.focusTargetLockedSince = (focus != null) ? now : -100f;
        }
        if (focus == null || !focus.isAlive() || focus.isHulk() || focus.getLocation() == null) {
            div.designatedFocusShip = null;
            div.focusTargetBearingShips = 0;
            div.focusTargetKillPress = 0f;
            return null;
        }
        int bearingCount = 0;
        List<ShipAPI> members = div.getAliveMembers();
        for (int i = 0, n = members.size(); i < n; i++) {
            ShipAPI m = members.get(i);
            if (m == null || m.getLocation() == null || DivisionState.isShipUnable(m)) continue;
            float mReach = resolveShipDirectFireReach(m, div);
            if (distance(m.getLocation(), focus.getLocation()) <= mReach * 1.18f) {
                bearingCount++;
            }
        }
        div.focusTargetBearingShips = bearingCount;

        boolean carrierOrService = div.archetype != null
                && (div.archetype.isCarrierArchetype() || div.archetype == DivisionArchetype.SERVICE_GROUP);
        ShipAPI refShip = (div.flagship != null && div.flagship.isAlive()) ? div.flagship : (!members.isEmpty() ? members.get(0) : null);
        boolean blastHazard = refShip != null && isEnemyShipNearLethalDeathBlast(refShip, div, focus);
        if (carrierOrService
                || blastHazard
                || div.crossfireCordonIndex >= 0.40f
                || div.avgFluxLevel >= 0.62f
                || resolveActiveMission(div, now) == DivisionMissionType.STANDOFF_ENGAGEMENT
                || resolveActiveMission(div, now) == DivisionMissionType.SCOUTING) {
            div.focusTargetKillPress = 0f;
        } else {
            boolean fOvl = focus.getFluxTracker() != null && focus.getFluxTracker().isOverloadedOrVenting();
            float fFlux = focus.getFluxLevel();
            float fHard = getHardFluxFraction(focus);
            float fHull = focus.getHullLevel();
            float vuln = fOvl
                    ? 1.0f
                    : Math.max(0f, Math.min(1f, Math.max(
                            (fFlux - 0.40f) / 0.30f,
                            Math.max((fHard - 0.28f) / 0.28f, (0.78f - fHull) / 0.38f))));
            float ourHeadroom = Math.max(0f, Math.min(1f, (0.64f - div.avgFluxLevel) / 0.26f));
            float relFluxAdv = fOvl
                    ? 1.0f
                    : Math.max(0.35f, Math.min(1f, (fFlux - div.avgFluxLevel + 0.16f) / 0.24f));
            float forceScale = Math.max(0f, Math.min(1f, (div.localForceRatio - 0.65f) / 0.32f));
            div.focusTargetKillPress = Math.max(0f, Math.min(1f, vuln * ourHeadroom * relFluxAdv * forceScale));
        }
        return focus;
    }

    public static ShipAPI pickFocusEnemyShip(
            CombatEngineAPI engine,
            int observerSide,
            DivisionState enemyDiv,
            Vector2f fromPoint) {
        return pickFocusEnemyShip(engine, observerSide, enemyDiv, fromPoint, false);
    }

    public static ShipAPI pickFocusEnemyShip(
            CombatEngineAPI engine,
            int observerSide,
            DivisionState enemyDiv,
            Vector2f fromPoint,
            boolean useConvergence) {
        return pickFocusEnemyShip(engine, observerSide, enemyDiv, fromPoint, useConvergence, null);
    }

    public static ShipAPI pickFocusEnemyShip(
            CombatEngineAPI engine,
            int observerSide,
            DivisionState enemyDiv,
            Vector2f fromPoint,
            boolean useConvergence,
            BattleGroupState myGroup) {
        return pickFocusEnemyShip(engine, observerSide, enemyDiv, fromPoint, useConvergence, myGroup, null);
    }

    public static ShipAPI pickFocusEnemyShip(
            CombatEngineAPI engine,
            int observerSide,
            DivisionState enemyDiv,
            Vector2f fromPoint,
            boolean useConvergence,
            BattleGroupState myGroup,
            DivisionState attackerDiv) {
        if (enemyDiv == null) return null;
        boolean pdSensitiveAttacker = attackerDiv != null
                && ((attackerDiv.archetype != null
                        && (attackerDiv.archetype.isMissileArchetype() || attackerDiv.archetype.isCarrierArchetype()))
                || attackerDiv.primaryMissileLoadoutRatio >= 0.45f
                || attackerDiv.currentIntent == DivisionIntentType.TOT_MISSILE_STRIKE
                || attackerDiv.currentIntent == DivisionIntentType.HARASSING_MISSILE_ATTACK);
        List<ShipAPI> enemies = enemyDiv.getAliveMembers();
        // OTC Fleet-Wide Fire Concentration: include myGroup.fleetPriorityFocusShip in candidate evaluation even if
        // it sits in an adjacent enemy contact cluster whenever this division (or carrier air wing) can bear on it!
        ShipAPI fleetPrioShip = (myGroup != null) ? myGroup.fleetPriorityFocusShip : null;
        if (fleetPrioShip != null
                && fleetPrioShip.isAlive()
                && !fleetPrioShip.isHulk()
                && !fleetPrioShip.isFighter()
                && fleetPrioShip.getOwner() != observerSide
                && fleetPrioShip.getLocation() != null
                && OtcAI.isShipVisibleToSide(engine, observerSide, fleetPrioShip)
                && !enemies.contains(fleetPrioShip)
                && attackerDiv != null
                && !attackerDiv.underDirectEnemyOrder) {
            boolean isCvCheck = attackerDiv.archetype != null && attackerDiv.archetype.isCarrierArchetype();
            Vector2f checkPt = (fromPoint != null) ? fromPoint : attackerDiv.centroid;
            float prioReach = isCvCheck
                    ? Math.max(4200f, attackerDiv.standoffRange * 2.2f)
                    : Math.max(1300f, Math.min(1850f, attackerDiv.avgEngageRange * 1.25f));
            if (checkPt == null || distance(checkPt, fleetPrioShip.getLocation()) <= prioReach) {
                List<ShipAPI> merged = new java.util.ArrayList<>(enemies.size() + 1);
                merged.addAll(enemies);
                merged.add(fleetPrioShip);
                enemies = merged;
            }
        }
        boolean isStationBastion = BattlefieldFirepowerEvaluator.isStationBastionDivision(enemyDiv);
        boolean hasVisibleArmedStationModule = false;
        boolean hasUnignoredVisibleEnemy = false;
        boolean checkPlayerFilters = (myGroup != null && observerSide == 0 && !myGroup.isAlliedAi);
        boolean isCarrierAttacker = attackerDiv != null
                && attackerDiv.archetype != null
                && attackerDiv.archetype.isCarrierArchetype();
        boolean checkSurfacePocketScreening = attackerDiv != null
                && !isCarrierAttacker
                && !isStationBastion
                && engine != null
                && !OtcAI.isFullAssaultActive(engine, myGroup)
                && !attackerDiv.isEliminateEnemyOrder();
        float maxFocusPocketDepth = Float.MAX_VALUE;
        boolean hasUnscreenedVisibleCandidate = false;
        Vector2f refPt = (fromPoint != null) ? fromPoint : enemyDiv.centroid;
        if (checkSurfacePocketScreening && refPt != null) {
            float fNow = engine.getTotalElapsedTime(false);
            DivisionMissionType attMission = resolveActiveMission(attackerDiv, fNow);
            boolean standoffAttacker = attMission == DivisionMissionType.STANDOFF_ENGAGEMENT
                    || attMission == DivisionMissionType.SCOUTING
                    || attackerDiv.localForceRatio < 0.95f;
            float effAgg = BattlefieldFirepowerEvaluator.resolveEffectivePursuitAggression(
                    attackerDiv.flagship, attackerDiv, standoffAttacker);
            float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
            maxFocusPocketDepth = (effAgg <= 0.82f ? 180f : (effAgg <= 1.12f ? (standoffAttacker ? 240f : 340f) : (effAgg <= 1.40f ? 480f : 820f))) * rScale;
        }
        for (int i = 0; i < enemies.size(); i++) {
            ShipAPI e = enemies.get(i);
            if (e == null || !OtcAI.isShipVisibleToSide(engine, observerSide, e)) continue;
            if (isStationBastion && !e.isStation()
                    && (BattlefieldFirepowerEvaluator.hasAnyUsableCombatWeapon(e) || e.getNumFighterBays() > 0)) {
                hasVisibleArmedStationModule = true;
            }
            if (checkPlayerFilters && !isShipIgnoredOrAvoidedByPlayer(myGroup, e)) {
                hasUnignoredVisibleEnemy = true;
            }
            if (checkSurfacePocketScreening && refPt != null && e.getLocation() != null) {
                float pDepth = BattlefieldFirepowerEvaluator.computeEnemyScreeningPocketDepth(
                        engine, observerSide, refPt, e.getLocation(), e, enemyDiv);
                if (pDepth <= maxFocusPocketDepth) {
                    hasUnscreenedVisibleCandidate = true;
                }
            }
        }
        List<ShipAPI> attackerShips = (attackerDiv != null && !isCarrierAttacker)
                ? attackerDiv.getAliveMembers()
                : null;
        float totalAttackerDps = 0f;
        if (attackerShips != null && !attackerShips.isEmpty()) {
            for (int i = 0, n = attackerShips.size(); i < n; i++) {
                ShipAPI ms = attackerShips.get(i);
                if (ms == null || ms.getLocation() == null || DivisionState.isShipUnable(ms)) continue;
                BattlefieldFirepowerEvaluator.ShipFirepowerRose mRose = BattlefieldFirepowerEvaluator.getShipRose(ms);
                float mDps = (mRose != null && mRose.initialized)
                        ? Math.max(15f, mRose.peakSectorSustained + mRose.peakSectorShortDot * 0.40f)
                        : Math.max(15f, BattlefieldFirepowerEvaluator.computeShipEffectiveHp(ms) * 0.04f);
                totalAttackerDps += mDps;
            }
        }
        ShipAPI prevFocus = (attackerDiv != null) ? attackerDiv.designatedFocusShip : null;

        ShipAPI best = null;
        float bestScore = -Float.MAX_VALUE;
        for (ShipAPI e : enemies) {
            if (!OtcAI.isShipVisibleToSide(engine, observerSide, e)) continue;
            float d = (refPt != null) ? distance(refPt, e.getLocation()) : 1000f;
            float playerCmdAdjust = 0f;
            if (checkPlayerFilters) {
                if (myGroup.playerPriorityEliminateShip == e) {
                    playerCmdAdjust += 2400f;
                }
                if (isShipIgnoredOrAvoidedByPlayer(myGroup, e) && (hasUnignoredVisibleEnemy || d > 900f)) {
                    playerCmdAdjust -= 4500f;
                }
            }
            float inRangeBonus = (d <= 1150f) ? 280f : (d <= 1450f ? 120f : 0f);
            // Spec 01 C2-INV-31: Division-wide main-battery convergence score — counts how much of attackerDiv's
            // direct-fire DPS can cross-fire onto candidate `e` right now (<= 1.04x reach) or with slight wing toe-in
            // (<= 1.22x reach), favoring targets the whole battle line can hammer simultaneously over isolated 1v1 ends.
            float batteryReachScore = 0f;
            int bearingMembers = 0;
            if (attackerShips != null && !attackerShips.isEmpty() && totalAttackerDps > 1f && e.getLocation() != null) {
                float weightedDps = 0f;
                for (int i = 0, n = attackerShips.size(); i < n; i++) {
                    ShipAPI ms = attackerShips.get(i);
                    if (ms == null || ms.getLocation() == null || DivisionState.isShipUnable(ms)) continue;
                    float mReach = Math.max(350f, resolveShipDirectFireReach(ms, attackerDiv));
                    float md = distance(ms.getLocation(), e.getLocation());
                    float w = 0f;
                    if (md <= mReach * 1.04f) {
                        w = 1.0f;
                        bearingMembers++;
                    } else if (md <= mReach * 1.22f) {
                        w = 0.68f * (1.0f - (md - mReach * 1.04f) / (mReach * 0.18f));
                        bearingMembers++;
                    } else if (md <= mReach * 1.42f) {
                        w = 0.22f * (1.0f - (md - mReach * 1.22f) / (mReach * 0.20f));
                    }
                    if (w > 0f) {
                        BattlefieldFirepowerEvaluator.ShipFirepowerRose mRose = BattlefieldFirepowerEvaluator.getShipRose(ms);
                        float mDps = (mRose != null && mRose.initialized)
                                ? Math.max(15f, mRose.peakSectorSustained + mRose.peakSectorShortDot * 0.40f)
                                : Math.max(15f, BattlefieldFirepowerEvaluator.computeShipEffectiveHp(ms) * 0.04f);
                        weightedDps += w * mDps;
                    }
                }
                float reachFrac = weightedDps / totalAttackerDps;
                batteryReachScore = reachFrac * 520f + Math.min(240f, bearingMembers * 60f);
            }
            float stationModAdjust = 0f;
            if (isStationBastion && hasVisibleArmedStationModule) {
                boolean armedOrCarrierMod = BattlefieldFirepowerEvaluator.hasAnyUsableCombatWeapon(e)
                        || e.getNumFighterBays() > 0;
                boolean neverDetachesStrut = e.getVariant() != null
                        && e.getVariant().hasHullMod("never_detaches");
                if (e.isStation() && !armedOrCarrierMod) {
                    // Central shared_flux_sink station hub with no weapons of its own cannot be killed until modules die
                    stationModAdjust = -2500f;
                } else if (neverDetachesStrut && !armedOrCarrierMod) {
                    // Structural station spurs (ii_module_strut) are invulnerable connectors
                    stationModAdjust = -2200f;
                } else if (armedOrCarrierMod && !e.isStation()) {
                    // Prioritize active combat/hangar station modules facing our division!
                    stationModAdjust = 450f;
                } else if (!armedOrCarrierMod) {
                    // Passive armor plates only take incidental fire unless blocking the line of fire
                    stationModAdjust = -520f;
                }
            }
            boolean ovl = e.getFluxTracker() != null && e.getFluxTracker().isOverloadedOrVenting();
            float eFlux = e.getFluxLevel();
            float eHull = e.getHullLevel();
            float hardFrac = getHardFluxFraction(e);
            float pdBearingAdjust = 0f;
            if (pdSensitiveAttacker && !ovl && refPt != null && e.getLocation() != null) {
                BattlefieldFirepowerEvaluator.ShipFirepowerRose eRose = BattlefieldFirepowerEvaluator.getShipRose(e);
                if (eRose != null && eRose.initialized) {
                    float bearEnemyToAttacker = BattlefieldFirepowerEvaluator.normalizeAngle360(
                            CombatPhysicsProfile.fastAtan2Deg(refPt.y - e.getLocation().y, refPt.x - e.getLocation().x));
                    float dirPd = eRose.samplePdAtWorldAngle(bearEnemyToAttacker) * 0.85f
                            + eRose.sampleHybridAtWorldAngle(bearEnemyToAttacker) * 1.05f;
                    pdBearingAdjust = -Math.min(240f, dirPd * 0.45f * (1.05f - 0.55f * eFlux));
                }
            }
            float fluxBloodlustScale = 1.0f;
            float pocketScreenPenalty = 0f;
            boolean pocketScreened = false;
            if (checkSurfacePocketScreening && refPt != null && e.getLocation() != null && playerCmdAdjust <= 0f) {
                float pDepth = BattlefieldFirepowerEvaluator.computeEnemyScreeningPocketDepth(
                        engine, observerSide, refPt, e.getLocation(), e, enemyDiv);
                if (pDepth > maxFocusPocketDepth) {
                    // Target has fallen back behind forward/flanking enemy hulls: suppress high-flux bloodlust so
                    // Standoff/Steady warships shift fire onto the forward jaws instead of chasing into a U-pocket!
                    pocketScreened = true;
                    fluxBloodlustScale = hasUnscreenedVisibleCandidate ? 0.12f : 0.40f;
                    pocketScreenPenalty = -Math.min(1150f, (pDepth - maxFocusPocketDepth * 0.50f) * 1.45f);
                }
            }
            // Nonlinear flux-break + exposed-hull priority + crackable-anvil tiebreaker on untouched battle lines
            float highFluxSpike = Math.max(0f, eFlux - 0.42f) * (useConvergence ? 820f : 740f);
            float lowHullSpike = (eHull < 0.58f) ? ((0.58f - eHull) * 520f) : 0f;
            float ehpVal = Math.max(800f, BattlefieldFirepowerEvaluator.computeShipEffectiveHp(e));
            float crackEfficiencyTerm = (!isStationBastion && !e.isFighter())
                    ? Math.min(190f, 145f * (4200f / Math.max(1400f, ehpVal)))
                    : 0f;
            float vulnTerm = (useConvergence
                    ? ((ovl ? 960f : 0f) + eFlux * 640f + highFluxSpike + hardFrac * 420f + (1f - eHull) * 580f + lowHullSpike)
                    : ((ovl ? 900f : 0f) + eFlux * 580f + highFluxSpike + hardFrac * 370f + (1f - eHull) * 530f + lowHullSpike))
                    + crackEfficiencyTerm;

            // Target-lock commitment hysteresis: hold division fire on the designated focus ship until it dies,
            // retreats behind a screening U-pocket, or leaves gun reach while closer unscreened enemies are in range.
            float focusLockBonus = 0f;
            if (e == prevFocus && !pocketScreened) {
                float divReach = (attackerDiv != null && attackerDiv.avgEngageRange > 250f)
                        ? attackerDiv.avgEngageRange
                        : 1150f;
                if (bearingMembers >= 1 || d <= Math.max(1550f, divReach * 1.28f)) {
                    focusLockBonus = 360f + 340f * eFlux + 240f * (1f - eHull) + (ovl ? 200f : 0f);
                }
            }

            // Inter-division & OTC fleet-wide target concentration: roll up the enemy line one hull at a time instead
            // of splitting fire across 5-7 healthy hulls simultaneously (Lanchester concentration of fire).
            float sharedFocusBonus = 0f;
            boolean canBearOnSharedTarget = (attackerShips == null || totalAttackerDps <= 1f || bearingMembers >= 1);
            if (e == fleetPrioShip && !pocketScreened && !(ovl && eHull < 0.10f)
                    && (isCarrierAttacker || (canBearOnSharedTarget && d <= Math.max(1350f, (attackerDiv != null ? attackerDiv.avgEngageRange * 1.25f : 1350f))))) {
                boolean strictFireDist = (myGroup != null && (useConvergence
                        || myGroup.authority == OtcAuthority.FIRE_DISTRIBUTION_ONLY
                        || myGroup.authority == OtcAuthority.POSITIVE_CONTROL
                        || myGroup.authority == OtcAuthority.COMMAND_BY_DIRECTION));
                sharedFocusBonus += strictFireDist ? 1450f : 950f;
            }
            if (!e.isFighter() && canBearOnSharedTarget && !pocketScreened && !(ovl && eHull < 0.12f)
                    && myGroup != null && myGroup.divisions != null && e.getLocation() != null) {
                int alliedFocusing = 0;
                boolean mainEffortFocusing = false;
                for (int i = 0, n = myGroup.divisions.size(); i < n; i++) {
                    DivisionState ally = myGroup.divisions.get(i);
                    if (ally == null || ally == attackerDiv || !ally.isCombatEffective()) continue;
                    if (ally.designatedFocusShip != e || ally.centroid == null) continue;
                    float allyReach = Math.max(1750f, Math.max(ally.avgEngageRange, ally.standoffRange) * 1.42f);
                    if (distance(ally.centroid, e.getLocation()) <= allyReach) {
                        alliedFocusing++;
                        if (ally == myGroup.mainEffortDivision) {
                            mainEffortFocusing = true;
                        }
                    }
                }
                if (alliedFocusing > 0) {
                    float perAlly = (useConvergence
                            || myGroup.authority == OtcAuthority.POSITIVE_CONTROL
                            || myGroup.authority == OtcAuthority.FIRE_DISTRIBUTION_ONLY)
                            ? 480f : 380f;
                    sharedFocusBonus += Math.min(760f, alliedFocusing * perAlly + (mainEffortFocusing ? 80f : 0f));
                }
            }

            float rearInfiltratorBonus = (attackerDiv != null
                    && attackerDiv.hasRearBlinkOrFlankInfiltration
                    && attackerDiv.rearInfiltratorEnemyShip == e)
                    ? 260f
                    : 0f;
            float distSlope = (attackerShips != null && totalAttackerDps > 1f)
                    ? 0.44f
                    : (useConvergence ? 0.72f : 0.74f);
            float score = (-d * distSlope)
                    + inRangeBonus
                    + batteryReachScore
                    + stationModAdjust
                    + pdBearingAdjust
                    + vulnTerm * fluxBloodlustScale
                    + focusLockBonus
                    + sharedFocusBonus
                    + rearInfiltratorBonus
                    + pocketScreenPenalty
                    + playerCmdAdjust;
            if (score > bestScore) {
                bestScore = score;
                best = e;
            }
        }
        return best;
    }

    static void cancelDivisionMemberManeuvers(CombatEngineAPI engine, DivisionState div) {
        if (div == null) return;
        for (ShipAPI s : div.getAliveMembers()) {
            if (s == null || OtcAI.isPlayerManuallyPiloting(engine, s)) continue;
            ShipAIPlugin ai = s.getShipAI();
            if (ai != null) {
                ai.cancelCurrentManeuver();
                ai.forceCircumstanceEvaluation();
            }
        }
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

    static DivisionState resolveEnemyDivisionContainingShip(
            CombatEngineAPI engine,
            int observerSide,
            BattleGroupState enemyGroup,
            ShipAPI enemyShip) {
        if (enemyShip == null) return null;
        if (enemyGroup != null && enemyShip.getId() != null) {
            DivisionState byId = enemyGroup.shipIdToDivision.get(enemyShip.getId());
            if (byId != null && byId.isCombatEffective()) {
                return byId;
            }
        }
        List<DivisionState> enemyDivs = OtcAI.getEffectiveEnemyDivisions(engine, enemyGroup);
        for (int i = 0; i < enemyDivs.size(); i++) {
            DivisionState eDiv = enemyDivs.get(i);
            if (eDiv == null || !eDiv.isCombatEffective()) continue;
            if (eDiv.members.contains(enemyShip)) {
                return eDiv;
            }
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
            myGroup.playerPriorityEnemyDivision = resolveEnemyDivisionContainingShip(engine, 0, enemyGroup, otcPrioShip);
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
                if (hasDivisionStrikeCraftCapability(d)) {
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
                if (directEnemyType == CombatAssignmentType.STRIKE && hasDivisionStrikeCraftCapability(d)) {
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
                    if (hasDivisionStrikeCraftCapability(d)) {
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
                        myGroup.playerPriorityEnemyDivision = resolveEnemyDivisionContainingShip(engine, 0, enemyGroup, directEnemy);
                    }
                }
            } else if (directEscort != null) {
                d.underDirectEscortOrder = true;
                d.directEscortOrderType = directEscortType;
                d.directEscortTargetShip = directEscort;
                claimedEscortShips.add(directEscort);
            } else {
                availHullDivs.add(d);
                if (hasDivisionStrikeCraftCapability(d)) {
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
                            ? distance(d.centroid, strikeShip.getLocation())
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
                        ? distance(d.centroid, guarded.getLocation())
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
                            ? distance(d.centroid, enemyShip.getLocation())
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
                                ? distance(d.centroid, enemyShip.getLocation())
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
        float dist = (d.centroid != null) ? distance(d.centroid, wp.getLocation()) : 3000f;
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

    /**
     * Vanilla {@code BattleObjective.advance(float)} capture progress is strictly non-additive ({@code Math.max(rate, 1f)})
     * inside a {@code 700 su} circle: 1 ship captures at the exact same speed as 5 ships!
     * Selects and caches a single healthy, able AI ship ({@code div.designatedCapperShipId}) to step onto the buoy pad
     * while all other wingmen hold full combat formation spacing around/ahead of it.
     */
    private static final float OBJECTIVE_CONTEST_TRIGGER_RADIUS = 1200f;
    private static final float OBJECTIVE_CONTEST_RELEASE_RADIUS = 1500f;

    private static boolean isLightOrDestroyerContestDivision(DivisionState d) {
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

    private static Vector2f computeObjectiveCapperGoalPoint(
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

            float dist = distance(s.getLocation(), objLoc);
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
                if (distance(s.getLocation(), objLoc) <= enemyHoldRadius) {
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
                if (ePos != null && distance(ePos, objLoc) <= enemyHoldRadius) {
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
                if (ally.centroid != null && distance(ally.centroid, objLoc) <= friendlySupportRadius) {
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
                && distance(div.centroid, objLoc) <= 1450f * rScale
                && div.localEnemyStrength >= 12f
                && div.localForceRatio < 0.68f) {
            return true;
        }
        return false;
    }

    private static void computeActiveObjectiveFormationStation(
            CombatEngineAPI engine,
            DivisionState div,
            BattleObjectiveAPI obj,
            BattleGroupState myGroup,
            DivisionState padEnemy,
            Vector2f out) {
        if (obj == null || obj.getLocation() == null) return;
        Vector2f objLoc = obj.getLocation();
        float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        float distToObj = (div.centroid != null) ? distance(div.centroid, objLoc) : 0f;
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
                Vector2f friendlyRef = (div.centroid != null && distance(div.centroid, ePos) > 150f)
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
        Vector2f refFrom = (div.centroid != null && distance(div.centroid, objLoc) > 180f)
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

    private static void computeCautiousObjectiveStandoffPoint(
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
                ? distance(d.centroid, obj.getLocation())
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

    private static float getHardFluxFraction(ShipAPI ship) {
        if (ship == null || ship.getFluxTracker() == null || ship.getFluxTracker().getMaxFlux() <= 1f) {
            return 0f;
        }
        return ship.getFluxTracker().getHardFlux() / ship.getFluxTracker().getMaxFlux();
    }

    private static boolean isShipInPersonalCrisis(
            ShipAPI ship,
            int aliveDivisionCount,
            DivisionState div,
            ShipAPI focusEnemyShip,
            ShipSystemCoordinator.ShipSkillProfile shipSkillProf,
            boolean shipInRamCharge,
            boolean martyrdom,
            boolean uncapturedDirectObjMarch,
            float shipEhpRatio,
            float hardFluxFrac) {
        if (martyrdom
                || div.localEnemyStrength < 8f
                || (div.currentIntent != null && div.currentIntent.isWithdrawalOrBreakout())) {
            return false;
        }
        boolean loneOrOutnumberedFrigateInDanger = ship.isFrigate()
                && (aliveDivisionCount == 1 || (div.localForceRatio < 0.55f && ship.getFluxLevel() >= 0.58f))
                && (ship.getFluxLevel() >= 0.44f
                || hardFluxFrac >= 0.35f
                || (ship.getHullLevel() < 0.72f && ship.getFluxLevel() >= 0.25f));
        boolean postRamCooldownDanger = !shipInRamCharge
                && shipSkillProf.isDesignedToRam
                && ship.getSystem() != null
                && !ship.getSystem().isActive()
                && !ship.getSystem().isChargeup()
                && ship.getSystem().getCooldownRemaining() > 0.4f
                && div.localEnemyStrength >= 10f
                && focusEnemyShip != null
                && distance(ship.getLocation(), focusEnemyShip.getLocation()) <= 620f
                && (ship.getFluxLevel() >= 0.62f
                || (ship.getHullLevel() < 0.62f && ship.getFluxLevel() >= 0.38f)
                || (div.localForceRatio < 0.68f && ship.getFluxLevel() >= 0.48f));
        boolean destroyerInEhpDanger = !shipInRamCharge
                && ship.isDestroyer()
                && div.localEnemyStrength >= 10f
                && (postRamCooldownDanger
                || (ship.getHullLevel() < 0.68f && ship.getFluxLevel() >= 0.50f)
                || (shipEhpRatio < 0.52f && ship.getFluxLevel() >= 0.40f)
                || (div.localForceRatio < 0.80f && shipEhpRatio < 0.58f && (ship.getFluxLevel() >= 0.48f || hardFluxFrac >= 0.38f))
                || (div.localForceRatio < 0.72f && ship.getFluxLevel() >= 0.62f));
        if (!uncapturedDirectObjMarch && (loneOrOutnumberedFrigateInDanger || destroyerInEhpDanger || postRamCooldownDanger)) {
            return true;
        }
        boolean shieldlessArmorHealthy = BattlefieldFirepowerEvaluator.isShieldlessArmorTank(ship)
                && ship.getHullLevel() >= 0.62f
                && BattlefieldFirepowerEvaluator.computeShipArmorIntegrityRatio(ship) >= 0.52f;
        float crisisFluxThreshold = uncapturedDirectObjMarch
                ? (shieldlessArmorHealthy ? 0.90f : 0.86f)
                : (((div.incomingInRangeFirepower > 35f || div.localEnemyStrength >= 14f) ? 0.74f : 0.80f)
                + (shieldlessArmorHealthy ? 0.10f : 0f));
        boolean structurallyOrCrCrippled = ship.getHullLevel() < 0.50f
                || (ship.losesCRDuringCombat() && ship.getCurrentCR() > 0f && ship.getCurrentCR() <= 0.25f);
        boolean shipCrippledInContact = !uncapturedDirectObjMarch
                && structurallyOrCrCrippled
                && BattlefieldFirepowerEvaluator.isShipCrippledOrPeakExhausted(ship)
                && (ship.getFluxLevel() >= 0.48f || (ship.getHullLevel() < 0.35f && div.incomingInRangeFirepower > 25f));
        boolean overloadedOrDeepVent = ship.getFluxTracker() != null
                && (ship.getFluxTracker().isOverloaded()
                || (ship.getFluxTracker().isVenting() && (ship.getFluxLevel() >= 0.30f || ship.getHullLevel() < 0.65f)));
        return shipCrippledInContact
                || overloadedOrDeepVent
                || ship.getFluxLevel() >= crisisFluxThreshold
                || (ship.getHullLevel() < (uncapturedDirectObjMarch ? 0.32f : 0.42f) && ship.getFluxLevel() >= 0.45f);
    }

    private static Vector2f computePersonalExtractionPoint(
            CombatEngineAPI engine,
            ShipAPI ship,
            DivisionState div,
            BattleGroupState myGroup,
            ShipAPI focusEnemyShip) {
        if (ship == null || ship.getLocation() == null) {
            return (myGroup != null) ? myGroup.reserveStation : null;
        }
        Vector2f sLoc = ship.getLocation();
        float retreatDirY = OtcAI.getBattleGroupRetreatDirY(myGroup);

        // Spec 01 C2-INV-30: Prefer the ALL-ENEMY TSFC gun-envelope away vector over a single focusEnemyShip vector
        // so extracting ships never dodge sideways out of one enemy straight into two adjacent enemies!
        float[] awayScratch = new float[2];
        boolean hasAllEnemyAway = ShipCaptainAI.getSurvivalEscapeVector(ship, awayScratch);
        if (!hasAllEnemyAway && engine != null) {
            float dEnv = CombatPhysicsProfile.computeDepthInsideLiveEnemyGunEnvelope(engine, ship, awayScratch);
            hasAllEnemyAway = dEnv > 0f && (awayScratch[0] * awayScratch[0] + awayScratch[1] * awayScratch[1] > 0.01f);
        }

        float escX;
        float escY;
        float focusDist = 0f;
        if (hasAllEnemyAway) {
            escX = awayScratch[0];
            escY = awayScratch[1] + retreatDirY * 0.25f;
            if (focusEnemyShip != null && focusEnemyShip.getLocation() != null) {
                focusDist = distance(sLoc, focusEnemyShip.getLocation());
            }
        } else if (focusEnemyShip != null && focusEnemyShip.getLocation() != null) {
            Vector2f eLoc = focusEnemyShip.getLocation();
            float dx = sLoc.x - eLoc.x;
            float dy = sLoc.y - eLoc.y;
            float len = (float) Math.sqrt(dx * dx + dy * dy);
            focusDist = len;
            escX = len > 1f ? (dx / len) : 0f;
            escY = (len > 1f ? (dy / len) : retreatDirY) + retreatDirY * 0.35f;
        } else {
            return (myGroup != null && myGroup.reserveStation != null)
                    ? myGroup.reserveStation
                    : div.stationPoint;
        }
        float nLen = (float) Math.sqrt(escX * escX + escY * escY);
        if (nLen > 0.01f) {
            escX /= nLen;
            escY /= nLen;
        } else {
            escX = 0f;
            escY = retreatDirY;
        }
        float pullDist = 950f;
        if (div != null && focusEnemyShip != null && focusEnemyShip.getLocation() != null
                && (Math.abs(div.safeZonePoint.x) > 1f || Math.abs(div.safeZonePoint.y) > 1f)) {
            float dSafeEnemy = distance(div.safeZonePoint, focusEnemyShip.getLocation());
            if (dSafeEnemy > focusDist + 180f) {
                BattlefieldFirepowerEvaluator.PointFirepowerEval szEval =
                        BattlefieldFirepowerEvaluator.evaluatePoint(engine, div.side, div.safeZonePoint, 180f);
                if (szEval.effectiveDanger < 95f && szEval.cordonIndex < 0.25f) {
                    float projBack = (div.safeZonePoint.x - sLoc.x) * escX + (div.safeZonePoint.y - sLoc.y) * escY;
                    pullDist = BattlefieldFirepowerEvaluator.clampVal(projBack + 120f, 520f, 820f);
                }
            }
        }
        Vector2f pt = new Vector2f(sLoc.x + escX * pullDist, sLoc.y + escY * pullDist);
        DivisionFormationNavigator.clampToMapBounds(engine, pt, 1050f);
        return pt;
    }

    private static void applyOutOfCombatSpeedGovernor(
            ShipAPI ship,
            ShipwideAIFlags flags,
            Vector2f slotPos,
            List<ShipAPI> alive,
            DivisionState div,
            float minSustainableSpeed) {
        if (ship == null || ship.getLocation() == null || div == null || alive == null) return;
        float fwdX = div.formationHeadingX;
        float fwdY = div.formationHeadingY;
        if (Math.abs(fwdX) < 0.01f && Math.abs(fwdY) < 0.01f) {
            fwdY = (div.side == 0) ? 1f : -1f;
        }
        // Find the slowest core member's current forward projection along the march axis (never exclude flagship!)
        float slowestFwdProj = Float.MAX_VALUE;
        for (int i = 0; i < alive.size(); i++) {
            ShipAPI m = alive.get(i);
            if (m == null || !m.isAlive() || m.isHulk() || m.getLocation() == null) continue;
            if (m != div.flagship
                    && div.detachedStragglerIds != null
                    && div.detachedStragglerIds.contains(m.getId())) continue;
            float p = m.getLocation().x * fwdX + m.getLocation().y * fwdY;
            if (p < slowestFwdProj) {
                slowestFwdProj = p;
            }
        }
        if (slowestFwdProj >= Float.MAX_VALUE * 0.5f) return;

        float myFwdProj = ship.getLocation().x * fwdX + ship.getLocation().y * fwdY;
        float leadOverSlowest = myFwdProj - slowestFwdProj;
        float sScale = Math.max(1.0f, CombatPhysicsProfile.getGlobalStationSpacingMult());
        // Account for natural formation depth (LINE_ABREAST is a flat rank; Wedge/Echelon/Line Ahead have staggered depth)
        float depthMult;
        if (div.activeFormation == DivisionFormation.LINE_AHEAD) {
            depthMult = 1.65f;
        } else if (div.activeFormation == DivisionFormation.LINE_ABREAST || div.activeFormation == null) {
            depthMult = 0.45f;
        } else {
            depthMult = 0.78f;
        }
        float allowedFormationDepthLead = Math.max(80f * sScale, div.stationSpacing * depthMult);
        float excessLead = leadOverSlowest - allowedFormationDepthLead;
        if (excessLead > 15f * sScale) {
            flags.setFlag(AIFlags.DO_NOT_PURSUE, FLAG_TTL);
            if (slotPos != null) {
                flags.setFlag(AIFlags.CAMP_LOCATION, FLAG_TTL, slotPos);
            }
            float curFwdVel = (ship.getVelocity() != null)
                    ? (ship.getVelocity().x * fwdX + ship.getVelocity().y * fwdY)
                    : 0f;
            if (curFwdVel > minSustainableSpeed + 2f
                    || (excessLead > 65f * sScale && curFwdVel > minSustainableSpeed * 0.78f)) {
                ship.blockCommandForOneFrame(ShipCommand.ACCELERATE);
                if (curFwdVel > minSustainableSpeed + 9f || excessLead > 105f * sScale) {
                    ship.giveCommand(ShipCommand.DECELERATE, null, 0);
                }
            }
        }
    }

    private static void applyActiveHelmsmanshipCollisionAvoidance(
            CombatEngineAPI engine,
            ShipAPI ship,
            ShipwideAIFlags flags,
            List<ShipAPI> alive,
            DivisionState div,
            BattleGroupState myGroup) {
        if (ship == null || ship.getLocation() == null || ship.getVelocity() == null) return;
        float vx = ship.getVelocity().x;
        float vy = ship.getVelocity().y;
        float spd = (float) Math.sqrt(vx * vx + vy * vy);
        if (spd < 18f) return;

        ShipAPI obstacle = ShipSystemCoordinator.findImminentFriendlyInForwardPath(
                engine, ship, alive, myGroup, Math.max(240f, Math.min(540f, spd * 2.1f)));
        if (obstacle == null || obstacle.getLocation() == null) return;

        // During an active/marshaling division ram charge, same-division wingmen have non-crossing parallel target lanes;
        // do not swerve sideways into a neighbor's lane unless the obstacle is directly dead ahead on our bow!
        boolean sameDivPeer = alive != null && alive.contains(obstacle);
        ShipSystemCoordinator.ShipSkillProfile ramProf = ShipSystemCoordinator.getSkillProfile(ship);
        boolean inRamCharge = div != null && ramProf.isDesignedToRam
                && div.rammingMode != PermanentDivisionManager.DivisionRammingMode.OFF
                && ((ship.getSystem() != null && (ship.getSystem().isActive() || ship.getSystem().isChargeup()))
                || (div.synchronizedSkillManeuverActive && div.synchronizedSkillStage > 0)
                || (div.activeSetpieceAttack == DivisionSetpieceAttack.LANCE_CHARGE && div.setpieceStage > 0));
        if (sameDivPeer && inRamCharge) {
            return;
        }

        float dx = obstacle.getLocation().x - ship.getLocation().x;
        float dy = obstacle.getLocation().y - ship.getLocation().y;
        float dist = (float) Math.sqrt(dx * dx + dy * dy);
        if (dist < 1f) return;
        float nx = dx / dist;
        float ny = dy / dist;
        float oVx = (obstacle.getVelocity() != null) ? obstacle.getVelocity().x : 0f;
        float oVy = (obstacle.getVelocity() != null) ? obstacle.getVelocity().y : 0f;
        float closingSpd = (vx - oVx) * nx + (vy - oVy) * ny;
        float combinedR = Math.max(40f, CombatPhysicsProfile.resolvePhysicalShieldOrHullRadius(ship))
                + Math.max(40f, CombatPhysicsProfile.resolvePhysicalShieldOrHullRadius(obstacle));

        // Spec 01 C2-INV-30: Line-passing relief sidestep — when a fresh (< 48% flux) ship approaches a friendly
        // warship that is actively breaking off / backing out under high flux, sidestep laterally PAST it to take
        // its place on the line instead of parking behind its stern and blocking its retreat!
        ShipwideAIFlags obsFlags = obstacle.getAIFlags();
        boolean obstacleWithdrawing = ShipCaptainAI.isSurvivalBreakOffActive(obstacle)
                || (obsFlags != null && obsFlags.hasFlag(AIFlags.BACK_OFF) && obstacle.getFluxLevel() >= 0.55f);
        if (obstacleWithdrawing && ship.getFluxLevel() < 0.48f && dist <= combinedR * 1.85f + 220f) {
            float perpX = -ny;
            float perpY = nx;
            float hdgX = CombatPhysicsProfile.fastCosDeg(ship.getFacing());
            float hdgY = CombatPhysicsProfile.fastSinDeg(ship.getFacing());
            float sideSign = (hdgX * perpX + hdgY * perpY >= 0f) ? 1f : -1f;
            if (flags != null) {
                Vector2f passPt = new Vector2f(
                        obstacle.getLocation().x + perpX * sideSign * (combinedR + 150f) + nx * 120f,
                        obstacle.getLocation().y + perpY * sideSign * (combinedR + 150f) + ny * 120f);
                flags.setFlag(AIFlags.MOVEMENT_DEST, 0.30f, passPt);
            }
            if (closingSpd > 18f && dist <= combinedR * 1.25f + 80f) {
                ship.blockCommandForOneFrame(ShipCommand.ACCELERATE);
                ship.giveCommand(sideSign > 0f ? ShipCommand.STRAFE_LEFT : ShipCommand.STRAFE_RIGHT, null, 0);
            }
            return;
        }

        if (closingSpd > 15f && dist <= combinedR * 1.45f + 130f) {
            ship.blockCommandForOneFrame(ShipCommand.ACCELERATE);
            if (dist <= combinedR * 1.20f + 70f && closingSpd > 28f) {
                ship.giveCommand(ShipCommand.DECELERATE, null, 0);
            }
            if (flags != null && dist <= combinedR * 1.30f + 90f) {
                float perpX = -ny;
                float perpY = nx;
                float hdgX = CombatPhysicsProfile.fastCosDeg(ship.getFacing());
                float hdgY = CombatPhysicsProfile.fastSinDeg(ship.getFacing());
                float sideSign = (hdgX * perpX + hdgY * perpY >= 0f) ? 1f : -1f;
                Vector2f avoidPt = new Vector2f(
                        ship.getLocation().x + perpX * sideSign * (combinedR + 110f) - nx * 60f,
                        ship.getLocation().y + perpY * sideSign * (combinedR + 110f) - ny * 60f);
                flags.setFlag(AIFlags.MOVEMENT_DEST, 0.25f, avoidPt);
            }
        }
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
            float d = distance(div.centroid, obj.getLocation());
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
            float d = distance(s.getLocation(), obj.getLocation());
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

    static boolean isShipCrowdedByDivisionPeer(ShipAPI ship, List<ShipAPI> alive, float minSpacing) {
        if (ship == null || alive == null || alive.size() <= 1) return false;
        for (ShipAPI peer : alive) {
            if (peer == null || peer == ship || !peer.isAlive()) continue;
            if (distance(ship.getLocation(), peer.getLocation()) < minSpacing) {
                return true;
            }
        }
        return false;
    }














    static float distance(Vector2f a, Vector2f b) {
        float dx = a.x - b.x;
        float dy = a.y - b.y;
        return (float) Math.sqrt(dx * dx + dy * dy);
    }
}
