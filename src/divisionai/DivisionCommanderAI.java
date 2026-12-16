package divisionai;

import com.fs.starfarer.api.combat.AssignmentTargetAPI;
import com.fs.starfarer.api.combat.BattleObjectiveAPI;
import com.fs.starfarer.api.combat.CombatAssignmentType;
import com.fs.starfarer.api.combat.CombatEngineAPI;
import com.fs.starfarer.api.combat.CombatTaskManagerAPI;
import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.api.combat.ShipAIPlugin;
import com.fs.starfarer.api.combat.ShipwideAIFlags;
import divisionai.DivisionModel.BattlePhase;
import divisionai.DivisionModel.BattleGroupState;
import divisionai.DivisionModel.OtcOrderType;
import divisionai.DivisionModel.OtcOrder;
import divisionai.DivisionModel.DivisionArchetype;
import divisionai.DivisionModel.DivisionIntentType;
import divisionai.DivisionModel.DivisionState;
import divisionai.DivisionModel.StrikePlan;
import divisionai.DivisionModel.TacticalZoneType;
import divisionai.PermanentDivisionManager.DivisionFormation;
import divisionai.PermanentDivisionManager.DivisionSetpieceAttack;
import divisionai.PermanentDivisionManager.FleetWideFormation;
import divisionai.PermanentDivisionManager.OtcAuthority;
import divisionai.PermanentDivisionManager.DivisionMissionType;
import divisionai.PermanentDivisionManager.StrikeCraftMissionType;
import divisionai.PermanentDivisionManager.OtcPlay;
import divisionai.PermanentDivisionManager.LineStation;
import org.apache.log4j.Logger;
import org.lwjgl.util.vector.Vector2f;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.List;
import divisionai.DivisionModel.IntentSource;

public class DivisionCommanderAI {

    static final Logger LOG = Logger.getLogger(DivisionCommanderAI.class);
    static final float STRIKE_WINDOW_DURATION = 14.0f;
    static final float FLAG_TTL = 0.85f;

    static boolean resolvedBasicAiHandles = false;
    static Class<?> basicShipAiClass = null;
    static Class<?> shipAiWrapperClass = null;
    static Class<?> obfShipClass = null;
    static MethodHandle unwrapAiHandle = null;
    static MethodHandle setTargetOverrideHandle = null;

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
            DivisionPlayerOrderBridge.syncAllPlayerCommandAssignments(engine, myGroup, enemyGroup);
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
                            : DivisionPlayerOrderBridge.findTaskManagerObjectiveTypeForDivision(engine, div, assignedPlayerObj))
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
                        div.lastIntentSource = IntentSource.DOCTRINE;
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
                        DivisionShipFlagDispatcher.cancelDivisionMemberManeuvers(engine, div);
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
            DivisionShipFlagDispatcher.updateDivisionConcentratedFocusTarget(engine, div, myGroup, now);
            DivisionFrontageAndStationPipeline.updateDivisionEngagementEnvelope(engine, div, myGroup, now);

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
            DivisionFrontageAndStationPipeline.updateAndApplySetpieceDivisionAttack(engine, div, myGroup, now);

            // Evaluate active formation (inherited from doctrine -> auto-assigner -> battle, modified or broken up
            // at the discretion of the Division Commander or an OTC with enough authority), then refresh stationPoint
            // using Division-Leader-owned engagement zones, peer firing-lane negotiation, and proactive LOF unmasking!
            evaluateAndUpdateDivisionFormation(engine, div, myGroup, now);
            DivisionFrontageAndStationPipeline.refreshStationPoint(engine, div, myGroup, enemyGroup, now);

            // Ring active Naval Engine Order Telegraph (1/3, 1/2, Full, Flank) from doctrinal setting or C2 intent
            evaluateAndUpdateDivisionEngineTelegraph(engine, div, myGroup, enemyGroup, now);

            // Apply per-tick (0.5s cadence) ShipwideAIFlags nudges to division members
            DivisionShipFlagDispatcher.applyDivisionFlagsToShips(engine, div, myGroup, enemyGroup, now);
        }
        // Refresh coarse fleet-wide general signals on any friendly independent ships in the battle group
        OtcAI.applyFleetIndependentCommands(engine, myGroup, enemyGroup, now);
        DivisionFrontageAndStationPipeline.sampleFleetFrontageGeometry(engine, myGroup, enemyGroup, now);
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
            BattleObjectiveAPI currentAssigned = DivisionPlayerOrderBridge.findTaskManagerObjectiveForDivision(engine, div, myGroup, div.targetObjective);
            if (currentAssigned != div.targetObjective) return true;
            CombatAssignmentType curType = DivisionPlayerOrderBridge.findTaskManagerObjectiveTypeForDivision(engine, div, currentAssigned);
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
                    && DivisionPlayerOrderBridge.isObjectiveHeldBySuperiorEnemy(engine, div, div.targetObjective, myGroup, enemyGroup)) {
                return true;
            }
            if (div.currentIntent != DivisionIntentType.TAKE_AND_HOLD
                    && div.avgFluxLevel < 0.40f
                    && !DivisionPlayerOrderBridge.isObjectiveHeldBySuperiorEnemy(engine, div, div.targetObjective, myGroup, enemyGroup)) {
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
        // C2-INV-44: an unassigned line wing can already have lost its target when
        // command changes hands. Re-run normal selection, not a forced chase or helm order.
        if (div.targetEnemyDivision == null && div.currentIntent == DivisionIntentType.CLOSE_AND_ENGAGE
                && div.lastIntentSource == IntentSource.DOCTRINE && div.archetype != null
                && div.archetype.isHeavyLineArchetype() && div.targetFriendlyDivision == null
                && div.targetObjective == null && div.activeWaypoint == null && !div.isDesignatedReserve
                && myGroup.reserveDivision != div && myGroup.currentPhase != BattlePhase.FIGHTING_RETIREMENT
                && (myGroup.mainBodyContactDeveloped || myGroup.currentPhase == BattlePhase.GENERAL_CHASE)
                && !OtcAI.isPursuitBattle(engine, myGroup) && !OtcAI.isOrchestratedAdvanceActive(engine, myGroup, enemyGroup)
                && resolveActiveMission(div, now) == DivisionMissionType.CLOSE_ACTION) {
            boolean ordered = div.otcOrder.isActive(now);
            DivisionState known = ordered ? div.otcOrder.targetEnemy : myGroup.primaryThreatEnemyDivision;
            if ((!ordered || div.otcOrder.type == OtcOrderType.ENGAGE_ASSIGNED)
                    && known != null && OtcAI.isDivisionVisibleToSide(engine, div.side, known)
                    && eligibleContactRecovery(engine, myGroup, div, known)) {
                DivisionCombatLog.logContactRecovery(engine, div, known, "rechecking targetless line near");
                return true;
            }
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
                if (!DivisionPlayerOrderBridge.canDivisionAutonomouslyCaptureObjective(activeEng, div, myGroup, div.targetObjective, curMis, nearEnemy, dVis)) {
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
                && DivisionFrontageAndStationPipeline.isFrontageSaturatedTarget(engine, div, otcTarget)
                && ownPick.isAbleCombatEffective()
                && !ownPick.isOverkilled
                && !DivisionFrontageAndStationPipeline.isFrontageSaturatedTarget(engine, div, ownPick)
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

    static boolean commitIntent(
            CombatEngineAPI engine,
            DivisionState div,
            DivisionIntentType intent,
            String targetLabel,
            String reason,
            float now,
            IntentSource source) {
        IntentSource effectiveSource = (source != null) ? source : IntentSource.DOCTRINE;
        boolean intentChanged = div != null && div.currentIntent != intent;
        if (div != null && div.currentIntent != null && intentChanged && now > 2.0f) {
            boolean isEmergencyOrPlayerCommand = effectiveSource.isExemptFromRapidFlipAudit()
                    || (intent != null && intent.isWithdrawalOrBreakout())
                    || div.currentIntent == DivisionIntentType.HOLD_IN_RESERVE;
            if (!isEmergencyOrPlayerCommand && div.lastIntentChangeTime > 0f && (now - div.lastIntentChangeTime) < 3.0f) {
                div.rapidFlipAuditCount++;
            }
        }
        boolean keepDirectObjAcrossSurvival = div.underDirectObjectiveOrder
                && div.targetObjective != null
                && (intent == DivisionIntentType.TRADE_SPACE_FOR_TIME
                || (intent != null && intent.isWithdrawalOrBreakout()));
        div.currentIntent = intent;
        div.lastIntentSource = effectiveSource;
        if (intentChanged || div.lastIntentChangeTime <= 0f) {
            div.lastIntentChangeTime = now;
        }
        div.underDirectObjectiveOrder = keepDirectObjAcrossSurvival
                || (intent == DivisionIntentType.TAKE_AND_HOLD
                && effectiveSource == IntentSource.PLAYER_DIRECT_OBJECTIVE);
        div.underDirectWaypointOrder = (intent == DivisionIntentType.TAKE_AND_HOLD
                && effectiveSource == IntentSource.PLAYER_WAYPOINT);
        div.lastCommittedIntentFromPlayerOrder = keepDirectObjAcrossSurvival
                || effectiveSource.isPlayerDirectOrder();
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
                : DivisionPlayerOrderBridge.findTaskManagerObjectiveForDivision(engine, div, myGroup, prevObjective);
        AssignmentTargetAPI commandAssignedWp = (commandAssignedObj == null)
                ? ((div.side == 0 && !myGroup.isAlliedAi)
                        ? (div.underDirectWaypointOrder ? prevWaypoint : null)
                        : DivisionPlayerOrderBridge.findTaskManagerWaypointForDivision(engine, div, myGroup, prevWaypoint))
                : null;
        BattleObjectiveAPI uncapturedObj = (commandAssignedObj != null)
                ? commandAssignedObj
                : (OtcAI.isPursuitBattle(engine, myGroup) ? null : DivisionPlayerOrderBridge.findNearestContestObjective(engine, div, myGroup, prevObjective));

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
            CombatAssignmentType assignedObjType = DivisionPlayerOrderBridge.findTaskManagerObjectiveTypeForDivision(engine, div, commandAssignedObj);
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
                    && DivisionPlayerOrderBridge.isObjectiveHeldBySuperiorEnemy(engine, div, commandAssignedObj, myGroup, enemyGroup)) {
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
                                String.format("contested %s, local overmatch", commandAssignedObj.getDisplayName()), now, IntentSource.DOCTRINE);
                        div.underDirectObjectiveOrder = true;
                        div.targetObjective = commandAssignedObj;
                        div.directObjectiveOrderType = assignedObjType;
                        return;
                    }
                }
                div.targetEnemyDivision = contestEnemy;
                DivisionPlayerOrderBridge.computeCautiousObjectiveStandoffPoint(engine, div, commandAssignedObj, myGroup, contestEnemy, div.stationPoint);
                commitIntent(engine, div, DivisionIntentType.TAKE_AND_HOLD,
                        commandAssignedObj.getDisplayName(), "under direct orders", now, IntentSource.PLAYER_DIRECT_OBJECTIVE);
                div.directObjectiveOrderType = assignedObjType;
                return;
            }

            boolean needObjectiveCapper = commandAssignedObj.getOwner() != div.side
                    || DivisionPlayerOrderBridge.isEnemyInsideObjectiveCaptureRing(engine, div.side, commandAssignedObj, 780f * rScale);
            if (needObjectiveCapper) {
                DivisionPlayerOrderBridge.updateDesignatedObjectiveCapper(engine, div, commandAssignedObj);
            } else {
                div.designatedCapperShipId = "";
            }
            DivisionPlayerOrderBridge.computeActiveObjectiveFormationStation(engine, div, commandAssignedObj, myGroup, padEnemy, div.stationPoint);
            commitIntent(engine, div, DivisionIntentType.TAKE_AND_HOLD,
                    commandAssignedObj.getDisplayName(),
                    isAssaultOrder ? "under assault orders" : "under direct orders", now, IntentSource.PLAYER_DIRECT_OBJECTIVE);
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
                    "ordered waypoint", "under waypoint orders", now, IntentSource.PLAYER_WAYPOINT);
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
                DivisionFrontageAndStationPipeline.assignCarrierStandoffOrReserveStation(engine, div, myGroup, orderedEnemyDiv);
                DivisionIntentType cvStrikeIntent = (resolveActiveStrikeCraftMission(div, now) == StrikeCraftMissionType.ALPHA_STRIKE)
                        ? DivisionIntentType.LAUNCH_ALPHA_STRIKE
                        : DivisionIntentType.LAUNCH_DECKLOAD_STRIKE;
                commitIntent(engine, div, cvStrikeIntent, tgtLabel, "under strike orders", now, IntentSource.PLAYER_COMBAT_ORDER);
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
                commitIntent(engine, div, DivisionIntentType.PRESS_HOME, tgtLabel, "under eliminate orders", now, IntentSource.PLAYER_COMBAT_ORDER);
                return;
            }
            if (isHarassOrder) {
                if (orderedEnemyDiv != null) {
                    DivisionFormationNavigator.computeFlankStation(engine, div, orderedEnemyDiv, div.stationPoint, myGroup);
                } else {
                    DivisionPlayerOrderBridge.computeFallbackShipStandoffPoint(div, eLoc, Math.max(850f, div.standoffRange), div.stationPoint);
                }
                commitIntent(engine, div, DivisionIntentType.WORK_FLANK, tgtLabel, "under harass orders", now, IntentSource.PLAYER_COMBAT_ORDER);
                return;
            }
            if (orderedEnemyDiv != null) {
                DivisionFormationNavigator.computeStandoffStation(engine, div, orderedEnemyDiv, div.stationPoint);
            } else {
                DivisionPlayerOrderBridge.computeFallbackShipStandoffPoint(div, eLoc, Math.max(720f, div.standoffRange), div.stationPoint);
            }
            commitIntent(engine, div, DivisionIntentType.CLOSE_AND_ENGAGE, tgtLabel, "under engage orders", now, IntentSource.PLAYER_COMBAT_ORDER);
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
                DivisionPlayerOrderBridge.computeDirectShipEscortStation(engine, div, escortTarget, nearestEnemyDiv, div.stationPoint);
            }
            String escLabel = (escortFriendDiv != null && escortFriendDiv.displayName != null)
                    ? escortFriendDiv.displayName
                    : (escortTarget.getName() != null ? escortTarget.getName() : "escorted vessel");
            commitIntent(engine, div, DivisionIntentType.TAKE_SCREENING_STATION, escLabel, "under escort orders", now, IntentSource.PLAYER_COMBAT_ORDER);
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
                            nearestEnemyDiv.displayName, "Full Assault", now, IntentSource.FULL_ASSAULT);
                    return;
                }
                if (uncapturedObj != null) {
                    div.targetObjective = uncapturedObj;
                    div.stationPoint.set(uncapturedObj.getLocation());
                    commitIntent(engine, div, DivisionIntentType.TAKE_AND_HOLD,
                            uncapturedObj.getDisplayName(), "Full Assault", now, IntentSource.FULL_ASSAULT);
                    return;
                }
                if (OtcAI.isPursuitBattle(engine, myGroup)) {
                    DivisionFrontageAndStationPipeline.computePursuitBlindAdvanceStation(engine, div, myGroup, div.stationPoint);
                } else {
                    float scoutDirY = (div.side == 0) ? 1600f : -1600f;
                    div.stationPoint.set(div.centroid.x * 0.85f, div.centroid.y + scoutDirY);
                }
                commitIntent(engine, div, DivisionIntentType.CLOSE_AND_ENGAGE,
                        "enemy forces", "Full Assault", now, IntentSource.FULL_ASSAULT);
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
                    "endgame mop-up on \"" + nearestEnemyDiv.displayName + "\"", now, IntentSource.ENDGAME_MOP_UP);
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
                        "safe extraction corridor", "non-combatant convoy escaping", now, IntentSource.SURVIVAL_OR_VENT);
            } else {
                div.stationPoint.set(myGroup.reserveStation);
                commitIntent(engine, div, DivisionIntentType.HOLD_IN_RESERVE,
                        "", "non-combatant logistics train", now, IntentSource.DOCTRINE);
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
                if (sd != null && sd != div && sd.isCombatEffective() && DivisionPlayerOrderBridge.isLightOrDestroyerContestDivision(sd)) {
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
                && DivisionPlayerOrderBridge.canDivisionAutonomouslyCaptureObjective(
                        engine, div, myGroup, uncapturedObj, activeMission, nearestEnemyDiv, distToVisibleEnemy)
                && (activeMission == DivisionMissionType.SCOUTING
                || (nearestEnemyDiv == null && !isPursuitInterception)
                || (activeMission == DivisionMissionType.CLOSE_ACTION && distToVisibleEnemy > 2400f * rScale && !isPursuitInterception)
                || (div.isFastFlanker && distance(div.centroid, uncapturedObj.getLocation()) + 400f * rScale < distToVisibleEnemy && !isPursuitInterception))) {
            div.targetObjective = uncapturedObj;
            DivisionPlayerOrderBridge.updateDesignatedObjectiveCapper(engine, div, uncapturedObj);
            DivisionPlayerOrderBridge.computeActiveObjectiveFormationStation(engine, div, uncapturedObj, myGroup, null, div.stationPoint);
            commitIntent(engine, div, DivisionIntentType.TAKE_AND_HOLD,
                    uncapturedObj.getDisplayName(), missionPhaseTag + activeMission.shortName, now, IntentSource.DOCTRINE);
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
                commitIntent(engine, div, DivisionIntentType.HOLD_IN_RESERVE, "", reason, now, IntentSource.DOCTRINE);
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
            commitIntent(engine, div, DivisionIntentType.REINFORCE_DIVISION, endangeredFriendlyDiv.displayName, reason, now, IntentSource.DOCTRINE);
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
            commitIntent(engine, div, DivisionIntentType.CLOSE_UP, "", reason, now, IntentSource.DOCTRINE);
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
                return commitIntent(engine, div, DivisionIntentType.RUN_THE_GAUNTLET, rallyLabel, reason, now, IntentSource.SURVIVAL_OR_VENT);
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
                        nearestEnemyDiv.displayName, reason, now, IntentSource.DOCTRINE);
            }
            div.targetEnemyDivision = nearestEnemyDiv;
            div.stationPoint.set(myGroup.reserveStation);
            div.lastBreakOffTimestamp = now;
            String targetLabel = nearestEnemyDiv != null ? nearestEnemyDiv.displayName : "contact zone";
            String reason = String.format("avg flux %.0f%%", div.avgFluxLevel * 100f);
            return commitIntent(engine, div, DivisionIntentType.BREAK_OFF_AND_RETIRE, targetLabel, reason, now, IntentSource.SURVIVAL_OR_VENT);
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
                            nearestEnemyDiv.displayName, reason, now, IntentSource.DOCTRINE);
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
                                || DivisionFrontageAndStationPipeline.isVentCoverCorridorBlockedByEnemy(div.centroid, behindPos, ePos, nearestEnemyDiv.spreadRadius, rScale)) {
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
                            nearestEnemyDiv.displayName, reason, now, IntentSource.DOCTRINE);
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
            return commitIntent(engine, div, DivisionIntentType.HAUL_OUT_TO_VENT, targetLabel, reason, now, IntentSource.SURVIVAL_OR_VENT);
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
            boolean killWindowUnlock = div.killWindowActive
                    && div.killWindowTarget != null
                    && div.killWindowTarget.isAlive()
                    && div.avgFluxLevel < 0.42f
                    && div.killWindowExposureRisk < 0.50f;
            boolean enemyCollapsingLowFluxUnlock = killWindowUnlock
                    || (div.avgFluxLevel < tradeSpaceContFluxFloor
                    && (nearestEnemyDiv.avgFluxLevel >= 0.58f
                    || nearestEnemyDiv.avgHullLevel < 0.48f
                    || nearestEnemyDiv.isUnableDivision));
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
                        nearestEnemyDiv.displayName, "battle-sequence: trade space -> feigned retreat", now, IntentSource.DOCTRINE);
            }
            boolean rankReliefHoldingFront = div.inDoubleLineRelief
                    && div.avgFluxLevel < 0.62f
                    && div.crossfireCordonIndex < 0.36f;
            boolean friendlyExposedAhead = !isRearguardEscape && OtcBattlePlanner.hasFriendlyDivisionLeftBehindOrExposed(
                    engine, myGroup, div, nearestEnemyDiv);
            boolean inKillZoneNow = div.currentDivisionZone == TacticalZoneType.KILL_ZONE;
            boolean startTradeSpace = !rankReliefHoldingFront
                    && !friendlyExposedAhead
                    && !killWindowUnlock
                    && (now - div.lastTradeSpaceEndTime) >= (isRearguardEscape ? 4.0f : 7.0f)
                    && ((isRearguardEscape
                            && div.avgFluxLevel >= 0.25f
                            && div.avgFluxLevel < div.commander.rotationFluxThreshold
                            && (div.incomingInRangeFirepower > 20f || distance(div.centroid, OtcAI.getVisibleCentroidForSide(engine, div.side, nearestEnemyDiv)) <= 1650f))
                    || (div.avgFluxLevel >= ((inKillZoneNow ? 0.44f : 0.52f) + (inKillZoneNow ? 0f : 0.06f * div.harassmentTimeAdvantage))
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
                        nearestEnemyDiv.displayName, reason, now, IntentSource.DOCTRINE);
            } else if (prevIntent == DivisionIntentType.TRADE_SPACE_FOR_TIME) {
                div.lastTradeSpaceEndTime = now;
            }
        }
        return false;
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
                String targetLabel = DivisionFrontageAndStationPipeline.assignCarrierStandoffOrReserveStation(engine, div, myGroup, carrierTargetDiv);
                return commitIntent(engine, div, DivisionIntentType.HOLD_IN_RESERVE, targetLabel, baseReason, now, IntentSource.DOCTRINE);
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
                return commitIntent(engine, div, DivisionIntentType.FLY_ARMED_RECONNAISSANCE, targetLabel, baseReason, now, IntentSource.DOCTRINE);
            }
            case SEARCH_AND_DESTROY: {
                String targetLabel = DivisionFrontageAndStationPipeline.assignCarrierStandoffOrReserveStation(engine, div, myGroup, carrierTargetDiv);
                if (carrierTargetDiv == null) {
                    targetLabel = div.side == 0 ? "enemy center-north" : "enemy approach axis";
                }
                return commitIntent(engine, div, DivisionIntentType.LAUNCH_SEARCH_AND_DESTROY, targetLabel, baseReason, now, IntentSource.DOCTRINE);
            }
            case SPACE_SUPERIORITY: {
                String targetLabel = DivisionFrontageAndStationPipeline.assignCarrierStandoffOrReserveStation(engine, div, myGroup, carrierTargetDiv);
                return commitIntent(engine, div, DivisionIntentType.FLY_FIGHTER_SWEEP, targetLabel, baseReason, now, IntentSource.DOCTRINE);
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
                    DivisionFrontageAndStationPipeline.computePatrolStation(div, protectedFriendly, div.stationPoint);
                    targetLabel = protectedFriendly.displayName;
                } else if (carrierTargetDiv != null) {
                    OtcAI.computeMainBodyCarrierStation(engine, div, myGroup, carrierTargetDiv, div.stationPoint);
                    targetLabel = carrierTargetDiv.displayName;
                } else {
                    OtcAI.computeMainBodyCarrierStation(engine, div, myGroup, null, div.stationPoint);
                    targetLabel = "the battle line";
                }
                return commitIntent(engine, div, DivisionIntentType.FLY_COMBAT_SPACE_PATROL, targetLabel, baseReason, now, IntentSource.DOCTRINE);
            }
            case CYCLIC_STRIKES:
            case MATCH_DIVISION: {
                String targetLabel = DivisionFrontageAndStationPipeline.assignCarrierStandoffOrReserveStation(engine, div, myGroup, carrierTargetDiv);
                effectiveEnemies = OtcAI.getEffectiveEnemyDivisions(engine, enemyGroup);
                if (carrierTargetDiv != null && shouldHoldCarrierDeckloadForMainBody(
                        engine, div, myGroup, effectiveEnemies, carrierTargetDiv, now)) {
                    return commitIntent(engine, div, DivisionIntentType.FLY_FIGHTER_SWEEP, targetLabel,
                            baseReason + " (holding strike wave for main body)", now, IntentSource.DOCTRINE);
                }
                return commitIntent(engine, div, DivisionIntentType.FLY_CYCLIC_STRIKES, targetLabel, baseReason, now, IntentSource.DOCTRINE);
            }
            case DECKLOAD_STRIKE: {
                String targetLabel = DivisionFrontageAndStationPipeline.assignCarrierStandoffOrReserveStation(engine, div, myGroup, carrierTargetDiv);
                if (carrierTargetDiv == null) {
                    targetLabel = div.side == 0 ? "enemy center-north" : "enemy approach axis";
                    return commitIntent(engine, div, DivisionIntentType.LAUNCH_DECKLOAD_STRIKE, targetLabel, baseReason, now, IntentSource.DOCTRINE);
                }
                effectiveEnemies = OtcAI.getEffectiveEnemyDivisions(engine, enemyGroup);
                if (shouldHoldCarrierDeckloadForMainBody(
                        engine, div, myGroup, effectiveEnemies, carrierTargetDiv, now)) {
                    return commitIntent(engine, div, DivisionIntentType.FLY_FIGHTER_SWEEP, targetLabel,
                            baseReason + " (holding strike wave for main body)", now, IntentSource.DOCTRINE);
                }
                return commitIntent(engine, div, DivisionIntentType.LAUNCH_DECKLOAD_STRIKE, targetLabel, baseReason, now, IntentSource.DOCTRINE);
            }
            case ALPHA_STRIKE: {
                String targetLabel = DivisionFrontageAndStationPipeline.assignCarrierStandoffOrReserveStation(engine, div, myGroup, carrierTargetDiv);
                if (carrierTargetDiv == null) {
                    targetLabel = div.side == 0 ? "enemy center-north" : "enemy approach axis";
                    return commitIntent(engine, div, DivisionIntentType.LAUNCH_ALPHA_STRIKE, targetLabel, baseReason, now, IntentSource.DOCTRINE);
                }
                effectiveEnemies = OtcAI.getEffectiveEnemyDivisions(engine, enemyGroup);
                if (shouldHoldCarrierDeckloadForMainBody(
                        engine, div, myGroup, effectiveEnemies, carrierTargetDiv, now)) {
                    return commitIntent(engine, div, DivisionIntentType.FLY_FIGHTER_SWEEP, targetLabel,
                            baseReason + " (holding strike wave for main body)", now, IntentSource.DOCTRINE);
                }
                String syncPartner = (myGroup.mainEffortDivision != null && myGroup.mainEffortDivision != div)
                        ? (" with \"" + myGroup.mainEffortDivision.displayName + "\"")
                        : "";
                return commitIntent(engine, div, DivisionIntentType.LAUNCH_ALPHA_STRIKE, targetLabel, baseReason + syncPartner, now, IntentSource.DOCTRINE);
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
                        alphaTarget.displayName, reason, now, IntentSource.DOCTRINE);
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
                        alphaTarget.displayName, reason, now, IntentSource.DOCTRINE);
            } else {
                // Between runs (cooldown) or without a window, hold standoff outside enemy gun range
                div.targetEnemyDivision = alphaTarget;
                DivisionFormationNavigator.computeStandoffStation(engine, div, alphaTarget, div.stationPoint);
                String waitReason = (strikeCooldownElapsed && div.avgFluxLevel < 0.48f)
                        ? String.format(java.util.Locale.ROOT, "awaiting strike window (exchange %.2fx)", xRun)
                        : "re-forming after ToT Alpha Strike";
                return commitIntent(engine, div, DivisionIntentType.CLOSE_AND_ENGAGE,
                        alphaTarget.displayName, missionPhaseTag + waitReason, now, IntentSource.DOCTRINE);
            }
        }

        if (activeMission == DivisionMissionType.SCREEN && heavyFriendlyToScreen != null) {
            div.targetFriendlyDivision = heavyFriendlyToScreen;
            div.targetEnemyDivision = resolveEnemyDivisionContainingShip(
                    heavyFriendlyToScreen.rearInfiltratorEnemyShip, enemyGroup, nearestEnemyDiv);
            DivisionFormationNavigator.computeScreeningStation(
                    engine, div, heavyFriendlyToScreen, div.targetEnemyDivision, div.stationPoint, div.side);
            return commitIntent(engine, div, DivisionIntentType.TAKE_SCREENING_STATION,
                    heavyFriendlyToScreen.displayName, missionPhaseTag + activeMission.shortName, now, IntentSource.DOCTRINE);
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
                        heavyFriendlyToScreen.displayName, rescueReason, now, IntentSource.DOCTRINE);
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
                        nearestEnemyDiv.displayName, cellOrScreenReason, now, IntentSource.DOCTRINE);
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
                        missileTargetEnemyDiv.displayName, reason, now, IntentSource.DOCTRINE);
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
                            nearestEnemyDiv.displayName, envReason, now, IntentSource.DOCTRINE);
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
                            nearestEnemyDiv.displayName, missionPhaseTag + "closing with main line before flanking", now, IntentSource.DOCTRINE);
                }
                DivisionFormationNavigator.computeFlankStation(engine, div, nearestEnemyDiv, div.stationPoint, myGroup);
                if (!inFlankManeuver) {
                    div.strikeCommittedTimestamp = now;
                }
                String reason = missionPhaseTag + activeMission.shortName + flankSideTag(div, nearestEnemyDiv, myGroup);
                return commitIntent(engine, div, DivisionIntentType.WORK_FLANK,
                        nearestEnemyDiv.displayName, reason, now, IntentSource.DOCTRINE);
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
                    nearestEnemyDiv.displayName, reason, now, IntentSource.DOCTRINE);
        }

        if (martyrdom && nearestEnemyDiv != null) {
            Vector2f visEnemyPos = OtcAI.getVisibleCentroidForSide(engine, div.side, nearestEnemyDiv);
            div.targetEnemyDivision = nearestEnemyDiv;
            div.stationPoint.set(visEnemyPos);
            return commitIntent(engine, div, DivisionIntentType.PRESS_HOME,
                    nearestEnemyDiv.displayName, missionPhaseTag + "Martyrdom", now, IntentSource.DOCTRINE);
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
                        nearestEnemyDiv.displayName, missionPhaseTag + "Synchronized Ram Charge", now, IntentSource.DOCTRINE);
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
                        nearestEnemyDiv.displayName, envReason, now, IntentSource.DOCTRINE);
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
                        nearestEnemyDiv.displayName, missionPhaseTag + "Time-flank on heavy target", now, IntentSource.DOCTRINE);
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
                DivisionFrontageAndStationPipeline.anchorStationToAdriftMemberIfUnderFire(engine, div, nearestEnemyDiv, div.stationPoint);
            }
            return commitIntent(engine, div, intent,
                    nearestEnemyDiv.displayName, missionPhaseTag + activeMission.shortName, now, IntentSource.DOCTRINE);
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
                        heavyFriendlyToScreen.displayName, "forward PD and anti-flank screen", now, IntentSource.DOCTRINE);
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
            boolean targetHasHeavyHybridFlak = DivisionShipFlagDispatcher.hasEnemyHybridFlakScreen(missileTargetEnemyDiv);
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
            commitIntent(engine, div, strikeIntent, missileTargetEnemyDiv.displayName, reason, now, IntentSource.DOCTRINE);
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
            commitIntent(engine, div, DivisionIntentType.WORK_FLANK, nearestEnemyDiv.displayName, reason, now, IntentSource.DOCTRINE);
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
                                nearestEnemyDiv.displayName, "Feigned Retreat trap sprung", now, IntentSource.DOCTRINE);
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
                                nearestEnemyDiv.displayName, "baiting into alpha strike", now, IntentSource.DOCTRINE);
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
                        nearestEnemyDiv.displayName, "baiting into alpha strike", now, IntentSource.DOCTRINE);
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
                    && DivisionFrontageAndStationPipeline.isShortRangeStrikePackDivision(div, CombatPhysicsProfile.getWeaponRangeScale(engine))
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
            commitIntent(engine, div, intent, nearestEnemyDiv.displayName, reason, now, IntentSource.DOCTRINE);
        } else if (uncapturedObj != null
                && !isHeavyLineOrCarrier
                && !div.isDurableLineAnvil()
                && !(myGroup != null
                        && myGroup.authority != OtcAuthority.FIRE_DISTRIBUTION_ONLY
                        && OtcAI.isOrchestratedAdvanceActive(engine, myGroup, enemyGroup)
                        && resolveActiveMission(div, now) != DivisionMissionType.SCOUTING)
                && DivisionPlayerOrderBridge.canDivisionAutonomouslyCaptureObjective(
                        engine, div, myGroup, uncapturedObj, resolveActiveMission(div, now), nearestEnemyDiv, distToVisibleEnemy)) {
            div.targetObjective = uncapturedObj;
            DivisionPlayerOrderBridge.updateDesignatedObjectiveCapper(engine, div, uncapturedObj);
            DivisionPlayerOrderBridge.computeActiveObjectiveFormationStation(engine, div, uncapturedObj, myGroup, null, div.stationPoint);
            commitIntent(engine, div, DivisionIntentType.TAKE_AND_HOLD,
                    uncapturedObj.getDisplayName(), "advancing without contact", now, IntentSource.DOCTRINE);
        } else {
            DivisionIntentType oldFallbackIntent = div.currentIntent;
            div.currentIntent = DivisionIntentType.CLOSE_AND_ENGAGE;
            div.lastIntentSource = IntentSource.DOCTRINE;
            if (isPursuitBattle) {
                DivisionFrontageAndStationPipeline.computePursuitBlindAdvanceStation(engine, div, myGroup, div.stationPoint);
            } else {
                DivisionFrontageAndStationPipeline.computeEchelonBlindAdvanceStation(engine, div, myGroup, div.stationPoint);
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
                        "OTC: martyrdom charge on \"" + target.displayName + "\"", now, IntentSource.OTC_ORDER);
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
                        && DivisionShipFlagDispatcher.hasEnemyHybridFlakScreen(target)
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
                            && DivisionFrontageAndStationPipeline.isShortRangeStrikePackDivision(div, CombatPhysicsProfile.getWeaponRangeScale(engine))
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
                div.lastIntentSource = IntentSource.OTC_ORDER;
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
                return commitIntent(engine, div, DivisionIntentType.REINFORCE_DIVISION, friend.displayName, reason, now, IntentSource.OTC_ORDER);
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
                return commitIntent(engine, div, DivisionIntentType.HOLD_IN_RESERVE, "", reason, now, IntentSource.OTC_ORDER);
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
                    div.lastIntentSource = IntentSource.OTC_ORDER;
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
                    DivisionFrontageAndStationPipeline.computeEchelonBlindAdvanceStation(engine, div, myGroup, div.stationPoint);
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

        div.lastIntentSource = IntentSource.OTC_ORDER;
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
            return commitIntent(engine, div, DivisionIntentType.TRADE_SPACE_FOR_TIME, target.displayName, reason, now, IntentSource.DOCTRINE);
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
            return commitIntent(engine, div, DivisionIntentType.HARASSING_MISSILE_ATTACK, target.displayName, reason, now, IntentSource.DOCTRINE);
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
        return commitIntent(engine, div, DivisionIntentType.TRADE_SPACE_FOR_TIME, target.displayName, reason, now, IntentSource.DOCTRINE);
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

    // C2-INV-44. Called only for an unrankable contact in the existing visible-candidate
    // loops. Never turn a failed estimate into a chase, a reserve release or an override.
    static boolean eligibleContactRecovery(CombatEngineAPI engine, BattleGroupState g, DivisionState d, DivisionState e) {
        if (g == null || d.archetype == null || d.archetype.isCarrierArchetype()
                || d.archetype == DivisionArchetype.SERVICE_GROUP || !d.isAbleCombatEffective()
                || OtcAI.isDivisionUnderPlayerOverride(d) || !e.isAbleCombatEffective()
                || e.retreatingFraction >= 0.5f || e.archetype == DivisionArchetype.SERVICE_GROUP) return false;
        return d.side != 0 || g.isAlliedAi || !DivisionPlayerOrderBridge.isEnemyDivisionAllIgnoredOrAvoided(engine, g, e);
    }

    public static DivisionState findBestEnemyDivisionFor(
            CombatEngineAPI engine,
            DivisionState myDiv,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup,
            boolean preferMissilePrey,
            DivisionState previousTarget) {

        DivisionState best = null;
        DivisionState recovery = null;
        float recoveryDist = Float.MAX_VALUE;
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
                if (DivisionPlayerOrderBridge.isEnemyDivisionAllIgnoredOrAvoided(engine, myGroup, eDiv)) {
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
            boolean frontageSaturated = DivisionFrontageAndStationPipeline.isFrontageSaturatedTarget(engine, myDiv, eDiv);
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

            if (!Float.isFinite(score)) {
                if (best == null && dist < recoveryDist && eligibleContactRecovery(engine, myGroup, myDiv, eDiv)) {
                    recoveryDist = dist;
                    recovery = eDiv;
                }
            } else if (best == null || score > bestScore) {
                bestScore = score;
                best = eDiv;
            }
        }
        if (best != null || recovery == null) return best;
        DivisionCombatLog.logContactRecovery(engine, myDiv, recovery, "division: recovered visible contact");
        return recovery;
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

    static float distance(Vector2f a, Vector2f b) {
        float dx = a.x - b.x;
        float dy = a.y - b.y;
        return (float) Math.sqrt(dx * dx + dy * dy);
    }

    // =========================================================================

    // Delegating Forwarders (API & Decision-Tree Viewer Compatibility Anchors)

    // =========================================================================

    public static void refreshStationPoint(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup,
            float now) {
        DivisionFrontageAndStationPipeline.refreshStationPoint(engine, div, myGroup, enemyGroup, now);
    }

    static boolean isVentCoverCorridorBlockedByEnemy(
            Vector2f fromPos,
            Vector2f behindPos,
            Vector2f enemyPos,
            float enemySpreadRadius,
            float rScale) {
        return DivisionFrontageAndStationPipeline.isVentCoverCorridorBlockedByEnemy(fromPos, behindPos, enemyPos, enemySpreadRadius, rScale);
    }

    static void computeHaulOutToVentStation(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            DivisionState enemy,
            DivisionState friend,
            boolean enemyTrackable) {
        DivisionFrontageAndStationPipeline.computeHaulOutToVentStation(engine, div, myGroup, enemy, friend, enemyTrackable);
    }

    public static void computeEchelonBlindAdvanceStation(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            Vector2f outStation) {
        DivisionFrontageAndStationPipeline.computeEchelonBlindAdvanceStation(engine, div, myGroup, outStation);
    }

    public static void applyFleetLateralStationKeeping(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            float now) {
        DivisionFrontageAndStationPipeline.applyFleetLateralStationKeeping(engine, div, myGroup, now);
    }

    static void applyOtcAuthoritySpatialPrimitives(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup,
            DivisionState enemy,
            boolean enemyTrackable,
            boolean fullAssault,
            float now) {
        DivisionFrontageAndStationPipeline.applyOtcAuthoritySpatialPrimitives(engine, div, myGroup, enemyGroup, enemy, enemyTrackable, fullAssault, now);
    }

    public static void updateDivisionEngagementEnvelope(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            float now) {
        DivisionFrontageAndStationPipeline.updateDivisionEngagementEnvelope(engine, div, myGroup, now);
    }

    static void enforceWholeDivisionZoneCommitment(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            DivisionState enemy,
            boolean enemyTrackable,
            boolean fullAssault,
            float now) {
        DivisionFrontageAndStationPipeline.enforceWholeDivisionZoneCommitment(engine, div, myGroup, enemy, enemyTrackable, fullAssault, now);
    }

    static float updateAndResolveStrikeQuietSideBearing(
            CombatEngineAPI engine,
            DivisionState div,
            DivisionState enemy,
            Vector2f ePos,
            float band,
            float now) {
        return DivisionFrontageAndStationPipeline.updateAndResolveStrikeQuietSideBearing(engine, div, enemy, ePos, band, now);
    }

    public static void negotiatePeerFiringLanesAndUnmaskLof(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            DivisionState enemy,
            boolean enemyTrackable,
            boolean fullAssault,
            float now) {
        DivisionFrontageAndStationPipeline.negotiatePeerFiringLanesAndUnmaskLof(engine, div, myGroup, enemy, enemyTrackable, fullAssault, now);
    }

    static float sampleFrontageThreatAt(CombatEngineAPI engine, int side, float x, float y, float rScale) {
        return DivisionFrontageAndStationPipeline.sampleFrontageThreatAt(engine, side, x, y, rScale);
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
        DivisionFrontageAndStationPipeline.negotiateDivisionFrontage(engine, div, myGroup, enemy, ePos, stR, baseAng, halfSpanDeg, myLiveAng, myDist, rScale, diveApproach, now);
    }

    public static void applyInterDivisionStationDeconfliction(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            DivisionState enemy,
            boolean enemyTrackable,
            boolean fullAssault,
            float now) {
        DivisionFrontageAndStationPipeline.applyInterDivisionStationDeconfliction(engine, div, myGroup, enemy, enemyTrackable, fullAssault, now);
    }

    static int computeDivisionDeconflictPriority(DivisionState d) {
        return DivisionFrontageAndStationPipeline.computeDivisionDeconflictPriority(d);
    }

    static void updateAndApplySetpieceDivisionAttack(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            float now) {
        DivisionFrontageAndStationPipeline.updateAndApplySetpieceDivisionAttack(engine, div, myGroup, now);
    }

    static void applyDivisionFlagsToShips(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup,
            float now) {
        DivisionShipFlagDispatcher.applyDivisionFlagsToShips(engine, div, myGroup, enemyGroup, now);
    }

    public static boolean shouldAdvanceCautiouslyOnObjective(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup) {
        return DivisionPlayerOrderBridge.shouldAdvanceCautiouslyOnObjective(engine, div, myGroup, enemyGroup);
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
        DivisionShipFlagDispatcher.applyIntentFlagsToShip(engine, ship, shipIdx, flags, slotPos, crowdedByPeer, focusEnemyShip, div, myGroup, enemyGroup, now);
    }

    static void applyFrontageTransitFlags(
            CombatEngineAPI engine,
            ShipAPI ship,
            ShipwideAIFlags flags,
            Vector2f slotPos,
            DivisionState div,
            BattleGroupState myGroup,
            float now) {
        DivisionShipFlagDispatcher.applyFrontageTransitFlags(engine, ship, flags, slotPos, div, myGroup, now);
    }

    static void applyOnFrontageBasicAiCooperationFlags(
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
        DivisionShipFlagDispatcher.applyOnFrontageBasicAiCooperationFlags(engine, ship, flags, slotPos, focusEnemyShip, div, myGroup, minRangeFloor, preferredMaxRange, releaseCampLocation, delayStrikeFire, now);
    }

    public static void applyCoordinatedExtractionFlags(
            CombatEngineAPI engine,
            ShipAPI ship,
            int shipIdx,
            ShipwideAIFlags flags,
            Vector2f slotPos,
            ShipAPI focusEnemyShip,
            DivisionState div) {
        DivisionShipFlagDispatcher.applyCoordinatedExtractionFlags(engine, ship, shipIdx, flags, slotPos, focusEnemyShip, div);
    }

    static boolean applyZoneVentingAndRankReliefFlags(
            CombatEngineAPI engine,
            ShipAPI ship,
            ShipwideAIFlags flags,
            Vector2f slotPos,
            ShipAPI focusEnemyShip,
            DivisionState div,
            BattleGroupState myGroup,
            float shipDistToEnemy,
            float now) {
        return DivisionShipFlagDispatcher.applyZoneVentingAndRankReliefFlags(engine, ship, flags, slotPos, focusEnemyShip, div, myGroup, shipDistToEnemy, now);
    }

    static boolean isShipScreenedByFriendlyFromThreat(CombatEngineAPI engine, ShipAPI ship) {
        return DivisionShipFlagDispatcher.isShipScreenedByFriendlyFromThreat(engine, ship);
    }

    static float computeReliefLaneSide(ShipAPI ship, DivisionState div, float latNx, float latNy) {
        return DivisionShipFlagDispatcher.computeReliefLaneSide(ship, div, latNx, latNy);
    }

    static void applyFormLineAndFixFlags(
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
        DivisionShipFlagDispatcher.applyFormLineAndFixFlags(engine, ship, flags, slotPos, crowdedByPeer, focusEnemyShip, div, myGroup, structuredFormation, dressTol, combatSlotLeash, distToEnemy);
    }

    public static boolean isShipFitToPressAttack(ShipAPI ship, DivisionState div, float maxFlux) {
        return DivisionShipFlagDispatcher.isShipFitToPressAttack(ship, div, maxFlux);
    }

    public static void applyGiveGeneralChaseFlags(
            ShipAPI ship,
            ShipwideAIFlags flags,
            Vector2f slotPos,
            ShipAPI focusEnemyShip,
            DivisionState div,
            BattleGroupState myGroup) {
        DivisionShipFlagDispatcher.applyGiveGeneralChaseFlags(ship, flags, slotPos, focusEnemyShip, div, myGroup);
    }

    static void applyMissileStrikeFlags(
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
        DivisionShipFlagDispatcher.applyMissileStrikeFlags(engine, ship, flags, slotPos, focusEnemyShip, div, myGroup, structuredFormation, combatSlotLeash, now);
    }

    static void applyTotAlphaStrikeFlags(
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
        DivisionShipFlagDispatcher.applyTotAlphaStrikeFlags(engine, ship, shipIdx, flags, slotPos, focusEnemyShip, div, myGroup, dressTol, now);
    }

    static void applyPressHomeFlags(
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
        DivisionShipFlagDispatcher.applyPressHomeFlags(engine, ship, shipIdx, flags, slotPos, focusEnemyShip, div, myGroup, structuredFormation, dressTol, now);
    }

    static void applyWorkFlankFlags(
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
        DivisionShipFlagDispatcher.applyWorkFlankFlags(engine, ship, flags, slotPos, crowdedByPeer, focusEnemyShip, div, myGroup, structuredFormation, dressTol, individualEngageHorizon, combatSlotLeash, nearestEnemyDist, now);
    }

    static void applyCloseAndEngageFlags(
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
        DivisionShipFlagDispatcher.applyCloseAndEngageFlags(engine, ship, shipIdx, flags, slotPos, crowdedByPeer, focusEnemyShip, div, myGroup, structuredFormation, dressTol, individualEngageHorizon, combatSlotLeash, nearestEnemyDist, now);
    }

    static void applyStandoffEngageFlags(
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
        DivisionShipFlagDispatcher.applyStandoffEngageFlags(engine, ship, flags, slotPos, focusEnemyShip, div, myGroup, isLightOrDdDiv, structuredFormation, dressTol, individualEngageHorizon, combatSlotLeash, nearestEnemyDist, now);
    }

    static void applyDirectCloseEngageFlags(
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
        DivisionShipFlagDispatcher.applyDirectCloseEngageFlags(engine, ship, shipIdx, flags, slotPos, crowdedByPeer, focusEnemyShip, div, myGroup, activeMission, structuredFormation, dressTol, individualEngageHorizon, combatSlotLeash, nearestEnemyDist, now);
    }

    public static boolean canDivisionAutonomouslyCaptureObjective(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            BattleObjectiveAPI obj,
            DivisionMissionType activeMission,
            DivisionState nearestEnemyDiv,
            float distToVisibleEnemy) {
        return DivisionPlayerOrderBridge.canDivisionAutonomouslyCaptureObjective(engine, div, myGroup, obj, activeMission, nearestEnemyDiv, distToVisibleEnemy);
    }

    public static boolean isEnemyShipFlakLethalToLightHull(ShipAPI ship, ShipAPI enemyShip) {
        return DivisionShipFlagDispatcher.isEnemyShipFlakLethalToLightHull(ship, enemyShip);
    }

    public static float resolveDynamicSafeFlakFloor(ShipAPI ship, ShipAPI enemyShip, DivisionState div) {
        return DivisionShipFlagDispatcher.resolveDynamicSafeFlakFloor(ship, enemyShip, div);
    }

    public static void scrubPooledAutoAssignmentsEveryFrame(CombatEngineAPI engine, BattleGroupState myGroup) {
        DivisionPlayerOrderBridge.scrubPooledAutoAssignmentsEveryFrame(engine, myGroup);
    }

    public static void scrubPooledAutoAssignmentsEveryFrame(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup) {
        DivisionPlayerOrderBridge.scrubPooledAutoAssignmentsEveryFrame(engine, myGroup, enemyGroup);
    }

    static boolean isDirectPlayerShipOrder(ShipAPI ship, CombatTaskManagerAPI tm, boolean clearIfPooledAutoAssignment) {
        return DivisionPlayerOrderBridge.isDirectPlayerShipOrder(ship, tm, clearIfPooledAutoAssignment);
    }

    static void directShipAndFightersOntoTarget(ShipAPI ship, ShipwideAIFlags flags, ShipAPI focusEnemyShip) {
        DivisionShipFlagDispatcher.directShipAndFightersOntoTarget(ship, flags, focusEnemyShip);
    }

    public static void directShipAndFightersOntoTarget(
            ShipAPI ship,
            ShipwideAIFlags flags,
            ShipAPI focusEnemyShip,
            DivisionState div) {
        DivisionShipFlagDispatcher.directShipAndFightersOntoTarget(ship, flags, focusEnemyShip, div);
    }

    static float resolveShipDirectFireReach(ShipAPI ship, DivisionState div) {
        return DivisionShipFlagDispatcher.resolveShipDirectFireReach(ship, div);
    }

    static void applyBasicShipAiTargetOverride(ShipAPI ship, ShipAPI focusEnemyShip) {
        DivisionShipFlagDispatcher.applyBasicShipAiTargetOverride(ship, focusEnemyShip);
    }

    static void clearBasicShipAiTargetOverride(ShipAPI ship) {
        DivisionShipFlagDispatcher.clearBasicShipAiTargetOverride(ship);
    }

    static void anchorStationToAdriftMemberIfUnderFire(
            CombatEngineAPI engine,
            DivisionState div,
            DivisionState enemyDiv,
            Vector2f outStation) {
        DivisionFrontageAndStationPipeline.anchorStationToAdriftMemberIfUnderFire(engine, div, enemyDiv, outStation);
    }

    public static ShipAPI resolveShipAntiBlinkFocusOverride(
            ShipAPI ship,
            ShipAPI defaultFocusEnemy,
            DivisionState div) {
        return DivisionShipFlagDispatcher.resolveShipAntiBlinkFocusOverride(ship, defaultFocusEnemy, div);
    }

    public static ShipAPI updateDivisionConcentratedFocusTarget(
            CombatEngineAPI engine,
            DivisionState div,
            BattleGroupState myGroup,
            float now) {
        return DivisionShipFlagDispatcher.updateDivisionConcentratedFocusTarget(engine, div, myGroup, now);
    }

    public static ShipAPI pickFocusEnemyShip(
            CombatEngineAPI engine,
            int observerSide,
            DivisionState enemyDiv,
            Vector2f fromPoint) {
        return DivisionShipFlagDispatcher.pickFocusEnemyShip(engine, observerSide, enemyDiv, fromPoint);
    }

    public static ShipAPI pickFocusEnemyShip(
            CombatEngineAPI engine,
            int observerSide,
            DivisionState enemyDiv,
            Vector2f fromPoint,
            boolean useConvergence) {
        return DivisionShipFlagDispatcher.pickFocusEnemyShip(engine, observerSide, enemyDiv, fromPoint, useConvergence);
    }

    public static ShipAPI pickFocusEnemyShip(
            CombatEngineAPI engine,
            int observerSide,
            DivisionState enemyDiv,
            Vector2f fromPoint,
            boolean useConvergence,
            BattleGroupState myGroup) {
        return DivisionShipFlagDispatcher.pickFocusEnemyShip(engine, observerSide, enemyDiv, fromPoint, useConvergence, myGroup);
    }

    public static ShipAPI pickFocusEnemyShip(
            CombatEngineAPI engine,
            int observerSide,
            DivisionState enemyDiv,
            Vector2f fromPoint,
            boolean useConvergence,
            BattleGroupState myGroup,
            DivisionState attackerDiv) {
        return DivisionShipFlagDispatcher.pickFocusEnemyShip(engine, observerSide, enemyDiv, fromPoint, useConvergence, myGroup, attackerDiv);
    }

    public static void syncAllPlayerCommandAssignments(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup) {
        DivisionPlayerOrderBridge.syncAllPlayerCommandAssignments(engine, myGroup, enemyGroup);
    }

    static boolean isShipIgnoredOrAvoidedByPlayer(BattleGroupState myGroup, ShipAPI ship) {
        return DivisionPlayerOrderBridge.isShipIgnoredOrAvoidedByPlayer(myGroup, ship);
    }

    public static boolean isEnemyDivisionAllIgnoredOrAvoided(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            DivisionState enemyDiv) {
        return DivisionPlayerOrderBridge.isEnemyDivisionAllIgnoredOrAvoided(engine, myGroup, enemyDiv);
    }

    public static void computeDirectShipEscortStation(
            CombatEngineAPI engine,
            DivisionState escortDiv,
            ShipAPI guardedShip,
            DivisionState nearestEnemyDiv,
            Vector2f out) {
        DivisionPlayerOrderBridge.computeDirectShipEscortStation(engine, escortDiv, guardedShip, nearestEnemyDiv, out);
    }

    public static void syncPlayerObjectiveAssignmentsForGroup(CombatEngineAPI engine, BattleGroupState myGroup) {
        DivisionPlayerOrderBridge.syncPlayerObjectiveAssignmentsForGroup(engine, myGroup);
    }

    public static void syncPlayerWaypointAssignmentsForGroup(CombatEngineAPI engine, BattleGroupState myGroup) {
        DivisionPlayerOrderBridge.syncPlayerWaypointAssignmentsForGroup(engine, myGroup);
    }

    public static void syncPlayerEnemyAndEscortAssignmentsForGroup(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup) {
        DivisionPlayerOrderBridge.syncPlayerEnemyAndEscortAssignmentsForGroup(engine, myGroup, enemyGroup);
    }

    public static boolean isDesignatedObjectiveCapper(
            CombatEngineAPI engine,
            DivisionState div,
            ShipAPI ship) {
        return DivisionPlayerOrderBridge.isDesignatedObjectiveCapper(engine, div, ship);
    }

    static boolean isShipInPersonalCrisis(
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
        return DivisionShipFlagDispatcher.isShipInPersonalCrisis(ship, aliveDivisionCount, div, focusEnemyShip, shipSkillProf, shipInRamCharge, martyrdom, uncapturedDirectObjMarch, shipEhpRatio, hardFluxFrac);
    }

    static Vector2f computePersonalExtractionPoint(
            CombatEngineAPI engine,
            ShipAPI ship,
            DivisionState div,
            BattleGroupState myGroup,
            ShipAPI focusEnemyShip) {
        return DivisionShipFlagDispatcher.computePersonalExtractionPoint(engine, ship, div, myGroup, focusEnemyShip);
    }

    static void applyActiveHelmsmanshipCollisionAvoidance(
            CombatEngineAPI engine,
            ShipAPI ship,
            ShipwideAIFlags flags,
            List<ShipAPI> alive,
            DivisionState div,
            BattleGroupState myGroup) {
        DivisionShipFlagDispatcher.applyActiveHelmsmanshipCollisionAvoidance(engine, ship, flags, alive, div, myGroup);
    }

    static boolean isObjectiveSecuredByOtherDivisions(
            CombatEngineAPI engine,
            BattleObjectiveAPI obj,
            DivisionState myDiv,
            BattleGroupState myGroup) {
        return DivisionPlayerOrderBridge.isObjectiveSecuredByOtherDivisions(engine, obj, myDiv, myGroup);
    }
}
