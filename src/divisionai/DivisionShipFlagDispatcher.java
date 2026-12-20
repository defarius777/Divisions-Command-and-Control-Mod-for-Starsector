package divisionai;

import com.fs.starfarer.api.combat.CombatEngineAPI;
import com.fs.starfarer.api.combat.CombatFleetManagerAPI;
import com.fs.starfarer.api.combat.CombatTaskManagerAPI;
import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.api.combat.ShipAIPlugin;
import com.fs.starfarer.api.combat.WeaponAPI;
import com.fs.starfarer.api.combat.ShipCommand;
import com.fs.starfarer.api.combat.ShipwideAIFlags;
import com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags;
import divisionai.DivisionModel.BattleGroupState;
import divisionai.DivisionModel.DivisionArchetype;
import divisionai.DivisionModel.DivisionIntentType;
import divisionai.DivisionModel.DivisionState;
import divisionai.DivisionModel.ShipRankState;
import divisionai.DivisionModel.StrikePlan;
import divisionai.DivisionModel.TacticalZoneType;
import divisionai.PermanentDivisionManager.DivisionFormation;
import divisionai.PermanentDivisionManager.DivisionMovementStickiness;
import divisionai.PermanentDivisionManager.DivisionSetpieceAttack;
import divisionai.PermanentDivisionManager.OtcAuthority;
import divisionai.PermanentDivisionManager.DivisionMissionType;
import divisionai.PermanentDivisionManager.StrikeCraftMissionType;
import divisionai.PermanentDivisionManager.OtcPlay;
import divisionai.PermanentDivisionManager.VoidstrikeCoordinationMode;
import divisionai.PermanentDivisionManager.VoidstrikeTargetObservance;
import org.lwjgl.util.vector.Vector2f;
import java.util.List;

/**
 * Per-Ship Combat, Frontage Transit, On-Frontage BasicShipAI Cooperation, Zone Venting,
 * Focus-Target Selection, and ShipwideAIFlags Dispatching Pipeline extracted from
 * {@link DivisionCommanderAI}.
 */
final class DivisionShipFlagDispatcher {

    private DivisionShipFlagDispatcher() {}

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
                    && DivisionCommanderAI.resolveActiveStrikeCraftMission(div, now) == StrikeCraftMissionType.ALPHA_STRIKE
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
            if (DivisionPlayerOrderBridge.hasExplicitCommandOrder(ship, div, myGroup, tm)) {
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
            boolean martyrdom = DivisionCommanderAI.isMartyrdomActive(div, myGroup, now)
                    || (myGroup.isPlayEnabled(OtcPlay.MARTYRDOM) && DivisionCommanderAI.isVbiedOrFanaticHull(ship));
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
                    || DivisionCommanderAI.distance(ship.getLocation(), div.targetObjective.getLocation())
                            <= DivisionCommanderAI.distance(div.centroid, div.targetObjective.getLocation()) + 380f))
                    || (playerWaypointAdvance
                    && DivisionCommanderAI.distance(ship.getLocation(), div.activeWaypoint.getLocation())
                            <= DivisionCommanderAI.distance(div.centroid, div.activeWaypoint.getLocation()) + 520f);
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

                flags.setFlag(AIFlags.DO_NOT_PURSUE, DivisionCommanderAI.FLAG_TTL);
                flags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL, rejoinWaypoint);
                // Spec 01 C2-INV-25: Sprint nose-toward the skirted rejoinWaypoint instead of setting BACK_OFF at low flux
                // whenever any enemy is within 1,450u (BACK_OFF reverses away from the nearest enemy and can pin a 0%-flux
                // straggler straight into the far map corner!). Only hold BACK_OFF during high-flux (>= 72%) shield recovery.
                if (ship.getFluxLevel() < 0.72f) {
                    flags.unsetFlag(AIFlags.MANEUVER_TARGET);
                    flags.unsetFlag(AIFlags.BACK_OFF);
                    flags.unsetFlag(AIFlags.HARASS_MOVE_IN);
                    flags.unsetFlag(AIFlags.PURSUING);
                    flags.setFlag(AIFlags.RUN_QUICKLY, DivisionCommanderAI.FLAG_TTL * 1.4f);
                    flags.setFlag(AIFlags.MOVEMENT_DEST, DivisionCommanderAI.FLAG_TTL * 1.4f, rejoinWaypoint);
                } else {
                    flags.setFlag(AIFlags.BACK_OFF, DivisionCommanderAI.FLAG_TTL);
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
                flags.setFlag(AIFlags.BACK_OFF, DivisionCommanderAI.FLAG_TTL * 1.4f);
                flags.setFlag(AIFlags.DO_NOT_PURSUE, DivisionCommanderAI.FLAG_TTL * 1.4f);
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
                flags.setFlag(AIFlags.BACK_OFF, DivisionCommanderAI.FLAG_TTL * 1.4f);
                flags.setFlag(AIFlags.DO_NOT_PURSUE, DivisionCommanderAI.FLAG_TTL * 1.4f);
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
                        flags.setFlag(AIFlags.KEEP_SHIELDS_ON, DivisionCommanderAI.FLAG_TTL * 1.2f);
                    }
                    if (focusEnemyShip != null && focusEnemyShip.isAlive() && !focusEnemyShip.isHulk()) {
                        directShipAndFightersOntoTarget(ship, flags, focusEnemyShip, div);
                    }
                    if (extractGoal != null) {
                        flags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL, extractGoal);
                    }
                } else {
                    flags.unsetFlag(AIFlags.MANEUVER_TARGET);
                    flags.setFlag(AIFlags.RUN_QUICKLY, DivisionCommanderAI.FLAG_TTL * 1.4f);
                    if (extractGoal != null) {
                        flags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL, extractGoal);
                        flags.setFlag(AIFlags.MOVEMENT_DEST, DivisionCommanderAI.FLAG_TTL, extractGoal);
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
                    && DivisionCommanderAI.distance(ship.getLocation(), extractingTeamMember.getLocation()) <= maxCoverRadius) {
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
                        flags.setFlag(AIFlags.DO_NOT_PURSUE, DivisionCommanderAI.FLAG_TTL);
                        if (DivisionCommanderAI.distance(ship.getLocation(), slotPos) > 95f) {
                            flags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL, slotPos);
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

            float distToDivCenter = DivisionCommanderAI.distance(ship.getLocation(), div.centroid);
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
                flags.setFlag(AIFlags.DO_NOT_PURSUE, DivisionCommanderAI.FLAG_TTL);
                flags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL, safeSlotPos);
                if (ship.getAllWings() != null && !ship.getAllWings().isEmpty()) {
                    if (div.currentStrikeCraftIntent != null) {
                        applyIndependentStrikeCraftTargetFlags(ship, flags, strikeFocusEnemyShip, div);
                    } else if (DivisionCommanderAI.isCarrierStandoffPosture(div, now)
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
                ? DivisionCommanderAI.distance(ship.getLocation(), focusEnemyShip.getLocation())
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
                flags.setFlag(AIFlags.DO_NOT_PURSUE, DivisionCommanderAI.FLAG_TTL);
                flags.setFlag(AIFlags.DELAY_STRIKE_FIRE, DivisionCommanderAI.FLAG_TTL);
                if (focusEnemyShip != null
                        && DivisionCommanderAI.distance(ship.getLocation(), focusEnemyShip.getLocation()) <= Math.max(1850f, div.avgEngageRange * 1.22f)) {
                    directShipAndFightersOntoTarget(ship, flags, focusEnemyShip, div);
                }
                if ((focusEnemyShip == null || DivisionCommanderAI.distance(ship.getLocation(), focusEnemyShip.getLocation()) > Math.max(1100f, div.avgEngageRange * 1.12f))
                        && (DivisionCommanderAI.distance(ship.getLocation(), slotPos) > 300f || crowdedByPeer)) {
                    flags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL, slotPos);
                }
                break;

            case GIVE_GENERAL_CHASE:
                applyGiveGeneralChaseFlags(engine, ship, flags, slotPos, focusEnemyShip, div, myGroup);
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
                boolean shortRangeKitePack = DivisionFrontageAndStationPipeline.isShortRangeStrikePackDivision(div, wScaleKite)
                        && div.engagementEnvelopeValid
                        && !div.strikePackWaveActive;
                flags.unsetFlag(AIFlags.DO_NOT_BACK_OFF);
                flags.unsetFlag(AIFlags.HARASS_MOVE_IN);
                flags.unsetFlag(AIFlags.PURSUING);
                flags.setFlag(AIFlags.DO_NOT_PURSUE, DivisionCommanderAI.FLAG_TTL);
                if (focusEnemyShip != null) {
                    directShipAndFightersOntoTarget(ship, flags, focusEnemyShip, div);
                    float distToEnemy = DivisionCommanderAI.distance(ship.getLocation(), focusEnemyShip.getLocation());
                    float kiteClearFloor = shortRangeKitePack
                            ? (div.zoneRearSanctuaryRadius * 0.92f)
                            : Math.max(div.standoffRange * 0.90f,
                                    (div.targetEnemyDivision != null && div.standoffRange < 750f * wScaleKite)
                                            ? Math.min(1250f * wScaleKite, div.targetEnemyDivision.avgEngageRange * 0.92f)
                                            : 0f);
                    if (distToEnemy < kiteClearFloor || div.currentIntent == DivisionIntentType.FEIGNED_RETREAT) {
                        flags.setFlag(AIFlags.BACK_OFF, DivisionCommanderAI.FLAG_TTL);
                    }
                } else if (shortRangeKitePack && slotPos != null) {
                    flags.setFlag(AIFlags.BACK_OFF, DivisionCommanderAI.FLAG_TTL);
                }
                if (slotPos != null && (shortRangeKitePack || DivisionCommanderAI.distance(ship.getLocation(), slotPos) > 220f)) {
                    flags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL, slotPos);
                    if (shortRangeKitePack) {
                        flags.setFlag(AIFlags.MOVEMENT_DEST, DivisionCommanderAI.FLAG_TTL, slotPos);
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
                        ? DivisionCommanderAI.distance(ship.getLocation(), screenTarget.getLocation())
                        : Float.MAX_VALUE;
                float distToSlot = DivisionCommanderAI.distance(ship.getLocation(), slotPos);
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
                    flags.setFlag(AIFlags.HARASS_MOVE_IN, DivisionCommanderAI.FLAG_TTL);
                } else {
                    flags.setFlag(AIFlags.DO_NOT_PURSUE, DivisionCommanderAI.FLAG_TTL);
                }
                if (!activeScreenFireSupport
                        && (distToSlot > (structuredFormation ? dressTol : Math.max(260f, div.stationSpacing * 0.55f))
                        || (!structuredFormation && crowdedByPeer && (screenTarget == null || distToScreenTgt > 1300f)))) {
                    flags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL, slotPos);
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
                        && DivisionCommanderAI.distance(ship.getLocation(), reinforceTarget.getLocation()) < Math.max(1850f, div.avgEngageRange * 1.30f)) {
                    directShipAndFightersOntoTarget(ship, flags, reinforceTarget, div);
                }
                if (div.targetFriendlyDivision != null && div.targetFriendlyDivision.shipNeedingHelp != null
                        && div.targetFriendlyDivision.shipNeedingHelp.isAlive()
                        && shipIdx == 0) {
                    flags.setFlag(AIFlags.ESCORT_OTHER_SHIP, DivisionCommanderAI.FLAG_TTL, div.targetFriendlyDivision.shipNeedingHelp);
                } else {
                    flags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL, slotPos);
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
                if (DivisionCommanderAI.distance(ship.getLocation(), slotPos) > (structuredFormation ? dressTol : Math.max(320f, div.stationSpacing * 0.65f)) || crowdedByPeer) {
                    flags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL, slotPos);
                }
                break;

            case CLOSE_UP:
                flags.setFlag(AIFlags.DO_NOT_PURSUE, DivisionCommanderAI.FLAG_TTL);
                if (DivisionCommanderAI.distance(ship.getLocation(), slotPos) > Math.max(200f, div.stationSpacing * 0.42f) || crowdedByPeer) {
                    flags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL, slotPos);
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
            DivisionMissionType kpMission = DivisionCommanderAI.resolveActiveMission(div, now);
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
                float dFocusNow = DivisionCommanderAI.distance(ship.getLocation(), focusEnemyShip.getLocation());
                if (tgtPressured && dFocusNow <= killPressReach) {
                    flags.unsetFlag(AIFlags.DO_NOT_PURSUE);
                    flags.setFlag(AIFlags.HARASS_MOVE_IN, DivisionCommanderAI.FLAG_TTL);
                    if (dFocusNow > Math.max(480f, div.standoffRange * 0.72f)) {
                        flags.unsetFlag(AIFlags.CAMP_LOCATION);
                    }
                }
            }
        }
        // Spec 01 C2-INV-38: Active Granular TSFC Kill-Window Impulse — allow all fit ships in the division
        // (including frigates/destroyers/cruisers) to surge onto the verified 2-6s kill-window target even when the
        // broader enemy fleet is superior (exposureRisk already verified by TSFC calculus!).
        if (div.killWindowActive
                && focusEnemyShip != null
                && focusEnemyShip == div.killWindowTarget
                && focusEnemyShip.isAlive()
                && !focusEnemyShip.isHulk()
                && !ShipCaptainAI.isSurvivalBreakOffActive(ship)
                && !ShipCaptainAI.isIsolatedCaptainRescueActive(ship)
                && !ShipCaptainAI.isBearingHoldActive(ship)
                && !flags.hasFlag(AIFlags.BACK_OFF)
                && !div.currentIntent.isWithdrawalOrBreakout()
                && div.activeNegationVetoTag == null
                && (div.archetype == null || (!div.archetype.isCarrierArchetype() && div.archetype != DivisionArchetype.SERVICE_GROUP))
                && ship.getFluxLevel() < 0.58f
                && ship.getHullLevel() >= 0.36f
                && !isEnemyShipNearLethalDeathBlast(ship, div, focusEnemyShip)) {
            DivisionMissionType kwMission = DivisionCommanderAI.resolveActiveMission(div, now);
            boolean kwStandoffOnly = (kwMission == DivisionMissionType.STANDOFF_ENGAGEMENT
                    || kwMission == DivisionMissionType.SCOUTING
                    || kwMission == DivisionMissionType.SCREEN
                    || div.isRefusedWingScreen
                    || div.wolfpackLureRole);
            flags.unsetFlag(AIFlags.DELAY_STRIKE_FIRE);
            if (!kwStandoffOnly) {
                flags.unsetFlag(AIFlags.DO_NOT_PURSUE);
                flags.setFlag(AIFlags.HARASS_MOVE_IN, DivisionCommanderAI.FLAG_TTL);
                float dKw = DivisionCommanderAI.distance(ship.getLocation(), focusEnemyShip.getLocation());
                float ownDirect = resolveShipDirectFireReach(ship, div);
                if (dKw > Math.max(340f, ownDirect * 0.68f)) {
                    flags.unsetFlag(AIFlags.CAMP_LOCATION);
                }
            }
        }
        if (structuredFormation && (div.currentIntent == DivisionIntentType.FORM_LINE_AND_FIX
                || div.currentIntent == DivisionIntentType.CLOSE_AND_ENGAGE)) {
            clearMaskedBattery(engine, ship, flags, slotPos, focusEnemyShip, div, myGroup, now);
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
        float offFrontage = Math.abs(DivisionFrontageAndStationPipeline.normalizeSignedDeg(shipBearing - div.frontageHeldBearingDeg));
        return offFrontage > Math.max(14f, div.claimedSectorHalfSpanDeg);
    }

    /**
     * Spec 01 C2-INV-35/37 (Regime 2 — Off-Frontage Transit): a division that negotiated frontage off a masked
     * bearing sails to that frontage before it closes on its focus ship. Never clobbers Regime 1 Captain Safety or
     * Bearing-Hold Overrides.
     */
    static void applyFrontageTransitFlags(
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
        flags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL, slotPos);
        flags.setFlag(AIFlags.MOVEMENT_DEST, DivisionCommanderAI.FLAG_TTL, slotPos);
        flags.unsetFlag(AIFlags.MOVEMENT_DEST_WHILE_SIDETRACKED);
        flags.unsetFlag(AIFlags.HARASS_MOVE_IN);
        flags.setFlag(AIFlags.DO_NOT_PURSUE, DivisionCommanderAI.FLAG_TTL);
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
            flags.setFlag(AIFlags.MOVEMENT_DEST_WHILE_SIDETRACKED, DivisionCommanderAI.FLAG_TTL, slotPos);
        }

        float wScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        float minBand = Math.max(160f * wScale, minRangeFloor);
        float maxBand = Math.max(minBand + 140f * wScale, preferredMaxRange);
        flags.setFlag(AIFlags.BACK_OFF_MIN_RANGE, DivisionCommanderAI.FLAG_TTL, Float.valueOf(minBand));
        flags.setFlag(AIFlags.BACK_OFF_MAX_RANGE, DivisionCommanderAI.FLAG_TTL, Float.valueOf(maxBand));

        int broadsideSide = BattlefieldFirepowerEvaluator.computePreferredBroadsideSide(ship);
        if (broadsideSide < 0) {
            flags.unsetFlag(AIFlags.PREFER_RIGHT_BROADSIDE);
            flags.setFlag(AIFlags.PREFER_LEFT_BROADSIDE, DivisionCommanderAI.FLAG_TTL);
        } else if (broadsideSide > 0) {
            flags.unsetFlag(AIFlags.PREFER_LEFT_BROADSIDE);
            flags.setFlag(AIFlags.PREFER_RIGHT_BROADSIDE, DivisionCommanderAI.FLAG_TTL);
        } else {
            flags.unsetFlag(AIFlags.PREFER_LEFT_BROADSIDE);
            flags.unsetFlag(AIFlags.PREFER_RIGHT_BROADSIDE);
        }

        if (delayStrikeFire) {
            flags.setFlag(AIFlags.DELAY_STRIKE_FIRE, DivisionCommanderAI.FLAG_TTL);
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
            flags.setFlag(AIFlags.TARGET_FOR_SHIP_SYSTEM, DivisionCommanderAI.FLAG_TTL, focusEnemyShip);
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
            flags.setFlag(AIFlags.DO_NOT_BACK_OFF, DivisionCommanderAI.FLAG_TTL);
            flags.setFlag(AIFlags.HARASS_MOVE_IN, DivisionCommanderAI.FLAG_TTL);
            flags.setFlag(AIFlags.PURSUING, DivisionCommanderAI.FLAG_TTL);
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
        if (DivisionCommanderAI.isMartyrdomActive(div, myGroup, now)
                || focusEnemyShip == null
                || !isEnemyShipNearLethalDeathBlast(ship, div, focusEnemyShip)) {
            return false;
        }
        boolean enemyCap = focusEnemyShip.isCapital() || focusEnemyShip.getHullSize() == ShipAPI.HullSize.CAPITAL_SHIP;
        float blastMult = CombatPhysicsProfile.resolveExplosionRadiusMult(focusEnemyShip);
        float blastSafeDist = DivisionFormationNavigator.resolveEffectiveHullCollisionRadius(focusEnemyShip)
                + DivisionFormationNavigator.resolveEffectiveHullCollisionRadius(ship)
                + (enemyCap ? 480f : 310f) * blastMult;
        if (DivisionCommanderAI.distance(ship.getLocation(), focusEnemyShip.getLocation()) >= blastSafeDist) {
            return false;
        }
        Vector2f clearPt = computeRadialStandClearPoint(ship, focusEnemyShip, blastSafeDist + 90f);
        flags.unsetFlag(AIFlags.DO_NOT_BACK_OFF);
        flags.unsetFlag(AIFlags.HARASS_MOVE_IN);
        flags.unsetFlag(AIFlags.PURSUING);
        flags.setFlag(AIFlags.DO_NOT_PURSUE, DivisionCommanderAI.FLAG_TTL);
        flags.setFlag(AIFlags.BACK_OFF, DivisionCommanderAI.FLAG_TTL);
        flags.setFlag(AIFlags.RUN_QUICKLY, DivisionCommanderAI.FLAG_TTL);
        flags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL, clearPt);
        flags.setFlag(AIFlags.MOVEMENT_DEST, DivisionCommanderAI.FLAG_TTL, clearPt);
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
        flags.setFlag(AIFlags.DO_NOT_BACK_OFF, DivisionCommanderAI.FLAG_TTL * 1.5f);
        flags.setFlag(AIFlags.RUN_QUICKLY, DivisionCommanderAI.FLAG_TTL * 1.5f);
        flags.setFlag(AIFlags.DO_NOT_PURSUE, DivisionCommanderAI.FLAG_TTL * 1.5f);
        Vector2f gauntletGoal = (slotPos != null && DivisionCommanderAI.distance(ship.getLocation(), slotPos) > 180f)
                ? slotPos
                : div.stationPoint;
        flags.setFlag(AIFlags.MOVEMENT_DEST, DivisionCommanderAI.FLAG_TTL * 1.5f, gauntletGoal);
        flags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL * 1.5f, gauntletGoal);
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
                && DivisionCommanderAI.distance(ship.getLocation(), focusEnemyShip.getLocation()) <= Math.max(1400f, div.avgEngageRange * 1.20f))
                || shieldedFightingBackout) {
            flags.unsetFlag(AIFlags.MOVEMENT_DEST);
            flags.unsetFlag(AIFlags.RUN_QUICKLY);
            if (focusEnemyShip != null && ship.getFluxLevel() < 0.86f) {
                directShipAndFightersOntoTarget(ship, flags, focusEnemyShip, div);
            }
        } else {
            flags.unsetFlag(AIFlags.MANEUVER_TARGET);
            flags.setFlag(AIFlags.RUN_QUICKLY, DivisionCommanderAI.FLAG_TTL * 1.4f);
            if (DivisionCommanderAI.distance(ship.getLocation(), slotPos) > 220f) {
                flags.setFlag(AIFlags.MOVEMENT_DEST, DivisionCommanderAI.FLAG_TTL * 1.4f, slotPos);
            }
        }
        flags.unsetFlag(AIFlags.DO_NOT_BACK_OFF);
        flags.unsetFlag(AIFlags.HARASS_MOVE_IN);
        flags.unsetFlag(AIFlags.PURSUING);
        if (!freshRearguardCover) {
            flags.setFlag(AIFlags.BACK_OFF, DivisionCommanderAI.FLAG_TTL * 1.4f);
        }
        flags.setFlag(AIFlags.DO_NOT_PURSUE, DivisionCommanderAI.FLAG_TTL * 1.4f);
        flags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL * 1.4f, slotPos);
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
                && DivisionPlayerOrderBridge.shouldAdvanceCautiouslyOnObjective(engine, div, myGroup, enemyGroup);
        float distToGoal = DivisionCommanderAI.distance(ship.getLocation(), div.stationPoint);
        boolean objectiveStillUncaptured = div.targetObjective != null
                && div.targetObjective.getOwner() != div.side;
        boolean marchingToPlayerWaypoint = div.underDirectWaypointOrder
                && div.targetObjective == null
                && div.activeWaypoint != null
                && div.activeWaypoint.getLocation() != null;
        float captureEngageHorizon = Math.max(1350f, CombatPhysicsProfile.computeShipMaxStoppingDistance(ship) * 1.45f + 420f);
        boolean isDesignatedCapper = div.targetObjective != null
                && (div.underDirectObjectiveOrder || distToGoal <= captureEngageHorizon)
                && DivisionPlayerOrderBridge.isDesignatedObjectiveCapper(engine, div, ship);
        boolean activelyContestingEnemyOnPad = !div.isAssaultObjectiveOrder()
                && !marchingToPlayerWaypoint
                && div.targetObjective != null
                && div.targetEnemyDivision != null
                && div.targetEnemyDivision.isCombatEffective();
        if (isDesignatedCapper) {
            Vector2f objLoc = div.targetObjective.getLocation();
            Vector2f padGoal = DivisionPlayerOrderBridge.computeObjectiveCapperGoalPoint(engine, div, div.targetObjective, myGroup);
            float distShipToObjNow = DivisionCommanderAI.distance(ship.getLocation(), objLoc);
            Vector2f capGoal = (div.hasRouteWaypoint && distShipToObjNow > 1250f && div.routeWaypoint != null)
                    ? div.routeWaypoint
                    : padGoal;
            flags.unsetFlag(AIFlags.BACK_OFF);
            if (div.isAssaultObjectiveOrder()
                    || ship.getFluxLevel() < 0.56f
                    || focusEnemyShip == null
                    || DivisionCommanderAI.distance(ship.getLocation(), focusEnemyShip.getLocation()) > 950f) {
                flags.setFlag(AIFlags.DO_NOT_BACK_OFF, DivisionCommanderAI.FLAG_TTL);
            }
            flags.setFlag(AIFlags.DO_NOT_PURSUE, DivisionCommanderAI.FLAG_TTL);
            flags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL, capGoal);
            flags.setFlag(AIFlags.MOVEMENT_DEST, DivisionCommanderAI.FLAG_TTL, capGoal);
            float distShipToObj = DivisionCommanderAI.distance(ship.getLocation(), objLoc);
            float distShipToCapGoal = DivisionCommanderAI.distance(ship.getLocation(), capGoal);
            if (distShipToObj > 420f) {
                flags.unsetFlag(AIFlags.MANEUVER_TARGET);
                flags.unsetFlag(AIFlags.HARASS_MOVE_IN);
                flags.unsetFlag(AIFlags.PURSUING);
                flags.setFlag(AIFlags.RUN_QUICKLY, DivisionCommanderAI.FLAG_TTL);
                clearBasicShipAiTargetOverride(ship);
            } else if (focusEnemyShip != null && DivisionCommanderAI.distance(ship.getLocation(), focusEnemyShip.getLocation()) <= Math.max(1350f, div.avgEngageRange * 1.15f)) {
                directShipAndFightersOntoTarget(ship, flags, focusEnemyShip, div);
            }
            ShipSystemCoordinator.steerShipHelmOntoObjectivePoint(ship, capGoal, distShipToCapGoal, distShipToObj);
        } else if (div.isAssaultObjectiveOrder() && objectiveStillUncaptured && slotPos != null) {
            // ASSAULT wingmen: hold full combat formation (`slotPos`, never clumped onto `0 su`!) while aggressively
            // engaging defenders around the objective to clear the `< 700 su` capture circle for the designated capper!
            flags.unsetFlag(AIFlags.BACK_OFF);
            flags.setFlag(AIFlags.DO_NOT_BACK_OFF, DivisionCommanderAI.FLAG_TTL);
            flags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL, slotPos);
            if (DivisionCommanderAI.distance(ship.getLocation(), slotPos) > 220f) {
                flags.setFlag(AIFlags.MOVEMENT_DEST, DivisionCommanderAI.FLAG_TTL, slotPos);
            }
            if (focusEnemyShip != null && DivisionCommanderAI.distance(ship.getLocation(), focusEnemyShip.getLocation()) <= Math.max(1550f, div.avgEngageRange * 1.25f)) {
                directShipAndFightersOntoTarget(ship, flags, focusEnemyShip, div);
                flags.setFlag(AIFlags.HARASS_MOVE_IN, DivisionCommanderAI.FLAG_TTL);
            } else if (distToGoal > 650f) {
                flags.setFlag(AIFlags.DO_NOT_PURSUE, DivisionCommanderAI.FLAG_TTL);
                flags.setFlag(AIFlags.RUN_QUICKLY, DivisionCommanderAI.FLAG_TTL);
            }
        } else if (marchingToPlayerWaypoint && slotPos != null) {
            flags.unsetFlag(AIFlags.BACK_OFF);
            flags.setFlag(AIFlags.DO_NOT_BACK_OFF, DivisionCommanderAI.FLAG_TTL);
            flags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL, slotPos);
            float distShipToSlot = DivisionCommanderAI.distance(ship.getLocation(), slotPos);
            if (distShipToSlot > 180f) {
                flags.setFlag(AIFlags.MOVEMENT_DEST, DivisionCommanderAI.FLAG_TTL, slotPos);
            }
            if (distToGoal > 620f && (focusEnemyShip == null || DivisionCommanderAI.distance(ship.getLocation(), focusEnemyShip.getLocation()) > 1350f)) {
                flags.setFlag(AIFlags.DO_NOT_PURSUE, DivisionCommanderAI.FLAG_TTL);
                flags.unsetFlag(AIFlags.MANEUVER_TARGET);
                flags.unsetFlag(AIFlags.HARASS_MOVE_IN);
                flags.unsetFlag(AIFlags.PURSUING);
                flags.setFlag(AIFlags.RUN_QUICKLY, DivisionCommanderAI.FLAG_TTL);
                clearBasicShipAiTargetOverride(ship);
            } else if (focusEnemyShip != null && DivisionCommanderAI.distance(ship.getLocation(), focusEnemyShip.getLocation()) <= 1450f) {
                directShipAndFightersOntoTarget(ship, flags, focusEnemyShip, div);
            }
        } else if (activelyContestingEnemyOnPad && focusEnemyShip != null
                && DivisionCommanderAI.distance(ship.getLocation(), focusEnemyShip.getLocation()) <= Math.max(1650f, div.avgEngageRange * 1.35f)) {
            // Contesting an enemy division on/around a CONTROL/DEFEND/CAPTURE point: fight the enemy cappers with
            // full combat maneuvering rather than parking passively on a static buoy location!
            applyCloseAndEngageFlags(
                    engine, ship, shipIdx, flags, slotPos, crowdedByPeer, focusEnemyShip, div, myGroup,
                    structuredFormation, dressTol, individualEngageHorizon, combatSlotLeash, effectiveContactDist, now);
        } else if (!cautiousAdvance && distToGoal > 850f) {
            flags.unsetFlag(AIFlags.BACK_OFF);
            flags.setFlag(AIFlags.DO_NOT_BACK_OFF, DivisionCommanderAI.FLAG_TTL);
            if (focusEnemyShip != null && DivisionCommanderAI.distance(ship.getLocation(), focusEnemyShip.getLocation()) <= Math.max(1350f, div.avgEngageRange * 1.15f)) {
                directShipAndFightersOntoTarget(ship, flags, focusEnemyShip, div);
            }
            if (DivisionCommanderAI.distance(ship.getLocation(), slotPos) > (structuredFormation ? dressTol * 1.45f : Math.max(320f, div.stationSpacing * 0.65f)) || crowdedByPeer) {
                flags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL, slotPos);
            }
        } else {
            if (focusEnemyShip != null && DivisionCommanderAI.distance(ship.getLocation(), focusEnemyShip.getLocation()) <= Math.max(1350f, div.avgEngageRange * 1.18f)) {
                directShipAndFightersOntoTarget(ship, flags, focusEnemyShip, div);
            }
            if (DivisionCommanderAI.distance(ship.getLocation(), slotPos) > (structuredFormation ? dressTol : Math.max(320f, div.stationSpacing * 0.65f)) || crowdedByPeer) {
                flags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL, slotPos);
            }
        }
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
            flags.setFlag(AIFlags.DO_NOT_VENT, DivisionCommanderAI.FLAG_TTL);
        } else if (ship.getFluxLevel() >= 0.36f) {
            flags.unsetFlag(AIFlags.DO_NOT_VENT);
        }
        // Confident Engagement-Band Safe Venting: if a non-carrier, non-phase warship has its line of fire blocked /
        // screened by healthy friendly sisters from ALL visible enemies in direct gun reach (or is clear outside
        // close gun/missile reach), let it vent accumulated flux immediately instead of holding shields to overload!
        // Spec 01 C2-INV-34: Never force VENT_FLUX on true phase-cloak ships (phase ships dissipate flux via PhaseCloakAI).
        if (!DivisionCommanderAI.isMartyrdomActive(div, myGroup, now)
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
                && !DivisionCommanderAI.isMartyrdomActive(div, myGroup, now)) {
            flags.unsetFlag(AIFlags.DO_NOT_BACK_OFF);
            flags.unsetFlag(AIFlags.CAMP_LOCATION);
            flags.unsetFlag(AIFlags.HARASS_MOVE_IN);
            flags.setFlag(AIFlags.BACK_OFF, DivisionCommanderAI.FLAG_TTL);
            flags.setFlag(AIFlags.DO_NOT_PURSUE, DivisionCommanderAI.FLAG_TTL);
            if (focusEnemyShip != null) directShipAndFightersOntoTarget(ship, flags, focusEnemyShip, div);
            return true;
        }
        if (div.inDoubleLineRelief
                && rankState == ShipRankState.RELIEF_SAFE
                && !DivisionCommanderAI.isMartyrdomActive(div, myGroup, now)) {
            boolean safelyClearInRear = (shipZone == TacticalZoneType.SAFE_ZONE && shipDistToEnemy > safeVentClearance)
                    || shipDistToEnemy > Math.max(1450f, div.avgEngageRange * 1.25f);
            flags.unsetFlag(AIFlags.DO_NOT_BACK_OFF);
            flags.unsetFlag(AIFlags.HARASS_MOVE_IN);
            flags.unsetFlag(AIFlags.PURSUING);
            flags.unsetFlag(AIFlags.MOVEMENT_DEST);
            flags.setFlag(AIFlags.DO_NOT_PURSUE, DivisionCommanderAI.FLAG_TTL * 1.4f);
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
                flags.setFlag(AIFlags.BACK_OFF, DivisionCommanderAI.FLAG_TTL * 1.4f);
            }
            flags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL * 1.4f, slotPos);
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
            flags.setFlag(AIFlags.DO_NOT_BACK_OFF, DivisionCommanderAI.FLAG_TTL);
            if (DivisionCommanderAI.distance(ship.getLocation(), slotPos) > 220f) {
                flags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL, slotPos);
                flags.setFlag(AIFlags.RUN_QUICKLY, DivisionCommanderAI.FLAG_TTL);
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
                float d = DivisionCommanderAI.distance(ship.getLocation(), other.getLocation());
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
        float distToSlot = DivisionCommanderAI.distance(ship.getLocation(), slotPos);
        float now = (engine != null)
                ? engine.getTotalElapsedTime(false)
                : ((com.fs.starfarer.api.Global.getCombatEngine() != null)
                        ? com.fs.starfarer.api.Global.getCombatEngine().getTotalElapsedTime(false)
                        : 0f);
        boolean closeActionLine = div.archetype != null
                && !div.archetype.isCarrierArchetype()
                && !div.archetype.isMissileArchetype()
                && DivisionCommanderAI.resolveActiveMission(div, now) == DivisionMissionType.CLOSE_ACTION;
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
            flags.setFlag(AIFlags.DO_NOT_BACK_OFF, DivisionCommanderAI.FLAG_TTL);
            if (closeActionLine && distToEnemy <= effLineStandoff * 1.65f && ship.getFluxLevel() < 0.50f && pursuitPermissible) {
                flags.setFlag(AIFlags.HARASS_MOVE_IN, DivisionCommanderAI.FLAG_TTL);
            }
        } else if (!targetCorneredOrWeak) {
            flags.setFlag(AIFlags.DO_NOT_PURSUE, DivisionCommanderAI.FLAG_TTL);
        } else if (ship.getFluxLevel() < 0.58f) {
            flags.unsetFlag(AIFlags.DO_NOT_PURSUE);
            flags.setFlag(AIFlags.HARASS_MOVE_IN, DivisionCommanderAI.FLAG_TTL);
            flags.setFlag(AIFlags.DO_NOT_BACK_OFF, DivisionCommanderAI.FLAG_TTL);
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
                flags.setFlag(AIFlags.HARASS_MOVE_IN, DivisionCommanderAI.FLAG_TTL);
                flags.setFlag(AIFlags.DO_NOT_BACK_OFF, DivisionCommanderAI.FLAG_TTL);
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
                flags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL, slotPos);
            }
            float minLineFloor = Math.max(420f * wScaleLine, effLineStandoff * 0.78f);
            float maxLineBand = Math.max(minLineFloor + 160f * wScaleLine, effLineStandoff * 1.08f);
            applyOnFrontageBasicAiCooperationFlags(
                    engine, ship, flags, slotPos, focusEnemyShip, div, myGroup,
                    minLineFloor, maxLineBand, !holdCampForDress, setpieceDressUp, now);
        } else if (structuredFormation) {
            if (distToSlot > dressTol) {
                flags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL, slotPos);
            }
            if (setpieceDressUp) {
                flags.setFlag(AIFlags.DELAY_STRIKE_FIRE, DivisionCommanderAI.FLAG_TTL);
            }
        } else if ((!inActiveGunRange && (distToSlot > Math.max(450f, div.stationSpacing * 0.8f) || crowdedByPeer))
                || distToSlot > Math.max(920f, div.stationSpacing * 1.65f)) {
            flags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL, slotPos);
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

    private static boolean isInwardChase(CombatEngineAPI engine, ShipAPI ship, ShipAPI focus,
            DivisionState div, BattleGroupState group, float leash) {
        if (div == null || div.currentIntent != DivisionIntentType.GIVE_GENERAL_CHASE
                || div.targetEnemyDivision == null || focus == null || focus.getLocation() == null
                || focus.getOwner() != 1 - div.side || !div.targetEnemyDivision.members.contains(focus)
                || !OtcAI.isShipVisibleToSide(engine, div.side, focus) || !isShipFitToPressAttack(ship, div, 0.56f)
                || OtcAI.isDivisionUnderPlayerOverride(div) || DivisionState.isShipUnable(ship)) return false;
        float dx = focus.getLocation().x - group.fleetCentroid.x;
        float dy = focus.getLocation().y - group.fleetCentroid.y;
        return dx * dx + dy * dy <= leash * leash;
    }

    public static void applyGiveGeneralChaseFlags(
            ShipAPI ship,
            ShipwideAIFlags flags,
            Vector2f slotPos,
            ShipAPI focusEnemyShip,
            DivisionState div,
            BattleGroupState myGroup) {
        applyGiveGeneralChaseFlags(com.fs.starfarer.api.Global.getCombatEngine(), ship, flags, slotPos, focusEnemyShip, div, myGroup);
    }

    private static void applyGiveGeneralChaseFlags(CombatEngineAPI engine, ShipAPI ship, ShipwideAIFlags flags,
            Vector2f slotPos, ShipAPI focusEnemyShip, DivisionState div, BattleGroupState myGroup) {
        boolean isPursuit = OtcAI.isPursuitBattle(engine, myGroup) || (div != null && div.pursuitSpawnZone != 0);
        if (!isPursuit && myGroup != null) {
            float dx = ship.getLocation().x - myGroup.fleetCentroid.x;
            float dy = ship.getLocation().y - myGroup.fleetCentroid.y;
            float fromFleet = (float) Math.sqrt(dx * dx + dy * dy);
            float effChaseLeash = OtcBattlePlanner.getEffectiveChaseLeash(engine);
            // C2-INV-45: an outlying wingman closing back onto the division's inboard
            // contact is already returning. A radial recall here splits the line.
            if (fromFleet > effChaseLeash && !isInwardChase(engine, ship, focusEnemyShip, div, myGroup, effChaseLeash)) {
                float k = (effChaseLeash * 0.8f) / Math.max(1f, fromFleet);
                flags.unsetFlag(AIFlags.DO_NOT_BACK_OFF);
                flags.unsetFlag(AIFlags.HARASS_MOVE_IN);
                flags.unsetFlag(AIFlags.PURSUING);
                flags.setFlag(AIFlags.DO_NOT_PURSUE, DivisionCommanderAI.FLAG_TTL);
                flags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL,
                        new Vector2f(myGroup.fleetCentroid.x + dx * k, myGroup.fleetCentroid.y + dy * k));
                return;
            }
            if (fromFleet > effChaseLeash && flags.hasFlag(AIFlags.DO_NOT_PURSUE)) {
                // A recall point can otherwise survive into the next accepted inward chase.
                flags.unsetFlag(AIFlags.CAMP_LOCATION);
            }
        }
        // Spec 01 C2-INV-09 / C2-INV-30: Healthy ships chase hard; damaged/high-hard-flux/breaking-off ships never
        // get pinned forward into enemy guns during General Chase.
        boolean pressChase = isShipFitToPressAttack(ship, div, 0.56f);
        if (pressChase) {
            flags.unsetFlag(AIFlags.DO_NOT_PURSUE);
            flags.unsetFlag(AIFlags.BACK_OFF);
            flags.setFlag(AIFlags.DO_NOT_BACK_OFF, DivisionCommanderAI.FLAG_TTL);
        } else {
            flags.unsetFlag(AIFlags.DO_NOT_BACK_OFF);
            flags.unsetFlag(AIFlags.HARASS_MOVE_IN);
            flags.unsetFlag(AIFlags.PURSUING);
            if (ship.getHullLevel() < 0.45f || ship.getFluxLevel() >= 0.62f) {
                flags.setFlag(AIFlags.DO_NOT_PURSUE, DivisionCommanderAI.FLAG_TTL);
            }
        }
        if (focusEnemyShip != null) {
            if (pressChase) {
                flags.setFlag(AIFlags.HARASS_MOVE_IN, DivisionCommanderAI.FLAG_TTL);
                flags.setFlag(AIFlags.PURSUING, DivisionCommanderAI.FLAG_TTL);
            }
            directShipAndFightersOntoTarget(ship, flags, focusEnemyShip, div);
        } else {
            flags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL, slotPos);
        }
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
        boolean waitingForMainLine = !DivisionCommanderAI.isMartyrdomActive(div, myGroup, now)
                && now < 25f
                && myGroup != null
                && myGroup.mainEffortDivision != null
                && myGroup.mainEffortDivision != div
                && myGroup.mainEffortDivision.isCombatEffective()
                && myGroup.mainEffortDivision.inRangeFirepowerScore <= 0f
                && myGroup.mainEffortDivision.localEnemyStrength < 10f;
        if (waitingForMainLine) {
            flags.setFlag(AIFlags.DO_NOT_PURSUE, DivisionCommanderAI.FLAG_TTL);
            flags.setFlag(AIFlags.DELAY_STRIKE_FIRE, DivisionCommanderAI.FLAG_TTL);
            if (focusEnemyShip != null
                    && DivisionCommanderAI.distance(ship.getLocation(), focusEnemyShip.getLocation()) <= Math.max(1650f, div.avgEngageRange * 1.25f)) {
                directShipAndFightersOntoTarget(ship, flags, focusEnemyShip, div);
            }
            if (DivisionCommanderAI.distance(ship.getLocation(), slotPos) > 200f) {
                flags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL, slotPos);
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
                ? DivisionCommanderAI.distance(ship.getLocation(), focusEnemyShip.getLocation())
                : Float.MAX_VALUE;
        float missileHoldFloor = isDedicatedMissileBoat
                ? Math.max(1050f, div.standoffRange * 0.92f)
                : Math.max(680f, div.avgEngageRange * 0.80f);
        if (ship.getFluxLevel() < 0.55f
                && !isPhaseMissileBoat
                && !targetPdSaturatedOnBearing
                && (!isDedicatedMissileBoat || dFocusPre > missileHoldFloor * 1.15f)) {
            flags.setFlag(AIFlags.HARASS_MOVE_IN, DivisionCommanderAI.FLAG_TTL * 1.5f);
        } else if ((targetPdSaturatedOnBearing || (isDedicatedMissileBoat && dFocusPre <= missileHoldFloor * 1.15f))
                && !isPhaseMissileBoat) {
            flags.setFlag(AIFlags.DO_NOT_PURSUE, DivisionCommanderAI.FLAG_TTL);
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
                flags.setFlag(AIFlags.DO_NOT_PURSUE, DivisionCommanderAI.FLAG_TTL);
                if (isPhaseMissileBoat || ship.getFluxLevel() >= 0.42f || dEnemy < minSafeStrikeDist * 0.78f) {
                    flags.setFlag(AIFlags.BACK_OFF, DivisionCommanderAI.FLAG_TTL);
                }
                applyOnFrontageBasicAiCooperationFlags(
                        engine, ship, flags, slotPos, focusEnemyShip, div, myGroup,
                        minSafeStrikeDist, Math.max(minSafeStrikeDist + 180f * wScale, div.standoffRange * 1.10f),
                        true, holdMissileSalvo, now);
            } else if (dEnemy > Math.max(2100f, div.avgEngageRange * 1.25f)
                    || (structuredFormation && DivisionCommanderAI.distance(ship.getLocation(), slotPos) > Math.max(combatSlotLeash * 2.20f, 1000f * wScale))) {
                flags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL, slotPos);
                if (holdMissileSalvo) {
                    flags.setFlag(AIFlags.DELAY_STRIKE_FIRE, DivisionCommanderAI.FLAG_TTL);
                }
            } else {
                applyOnFrontageBasicAiCooperationFlags(
                        engine, ship, flags, slotPos, focusEnemyShip, div, myGroup,
                        minSafeStrikeDist, Math.max(minSafeStrikeDist + 180f * wScale, div.standoffRange * 1.12f),
                        true, holdMissileSalvo, now);
            }
        } else if (div.targetEnemyDivision != null) {
            flags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL, slotPos);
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
        float dEnemy = DivisionCommanderAI.distance(ship.getLocation(), focusEnemyShip.getLocation());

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
                        && DivisionCommanderAI.distance(m.getLocation(), focusEnemyShip.getLocation()) <= mReadyRange * 0.98f) {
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
            flags.setFlag(AIFlags.DO_NOT_PURSUE, DivisionCommanderAI.FLAG_TTL);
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
        float wScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        boolean shortRangePack = DivisionFrontageAndStationPipeline.isShortRangeStrikePackDivision(div, wScale);
        // 1. Synchronized Short-Range AMB/Strike Pack Kite-Out Phase: when the pack wave has expended its burst / built
        //    flux (`!strikePackWaveActive`), pull ALL pack members out to REAR sanctuary together instead of trickling!
        if (shortRangePack && div.engagementEnvelopeValid && !div.strikePackWaveActive && slotPos != null) {
            flags.unsetFlag(AIFlags.DO_NOT_BACK_OFF);
            flags.unsetFlag(AIFlags.HARASS_MOVE_IN);
            flags.unsetFlag(AIFlags.PURSUING);
            flags.setFlag(AIFlags.DO_NOT_PURSUE, DivisionCommanderAI.FLAG_TTL);
            flags.setFlag(AIFlags.BACK_OFF, DivisionCommanderAI.FLAG_TTL);
            flags.setFlag(AIFlags.DELAY_STRIKE_FIRE, DivisionCommanderAI.FLAG_TTL);
            flags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL, slotPos);
            flags.setFlag(AIFlags.MOVEMENT_DEST, DivisionCommanderAI.FLAG_TTL, slotPos);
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
            flags.setFlag(AIFlags.DO_NOT_PURSUE, DivisionCommanderAI.FLAG_TTL);
            flags.setFlag(AIFlags.HARASS_MOVE_IN, DivisionCommanderAI.FLAG_TTL * 1.4f);
            if (focusEnemyShip != null) {
                directShipAndFightersOntoTarget(ship, flags, focusEnemyShip, div);
                float distToEnemy = DivisionCommanderAI.distance(ship.getLocation(), focusEnemyShip.getLocation());
                float safeFlakFloor = resolveDynamicSafeFlakFloor(ship, focusEnemyShip, div);
                if (distToEnemy < safeFlakFloor) {
                    flags.setFlag(AIFlags.BACK_OFF, DivisionCommanderAI.FLAG_TTL);
                } else if (distToEnemy > Math.max(1500f, div.avgEngageRange * 1.15f)) {
                    flags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL, slotPos);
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
            flags.setFlag(AIFlags.DO_NOT_BACK_OFF, DivisionCommanderAI.FLAG_TTL * 1.2f);
            flags.setFlag(AIFlags.HARASS_MOVE_IN, DivisionCommanderAI.FLAG_TTL * 1.4f);
            flags.setFlag(AIFlags.PURSUING, DivisionCommanderAI.FLAG_TTL * 1.2f);
        } else {
            flags.unsetFlag(AIFlags.DO_NOT_BACK_OFF);
            flags.unsetFlag(AIFlags.HARASS_MOVE_IN);
            flags.unsetFlag(AIFlags.PURSUING);
            if (ship.getFluxLevel() >= 0.60f || ship.getHullLevel() < 0.48f) {
                flags.setFlag(AIFlags.DO_NOT_PURSUE, DivisionCommanderAI.FLAG_TTL);
            }
        }
        if (focusEnemyShip != null) {
            directShipAndFightersOntoTarget(ship, flags, focusEnemyShip, div);
            if (div.activeZoneRegime == DivisionModel.DivisionZoneRegime.STRIKE_ENVELOP
                    && div.activeFormation == DivisionFormation.REVERSE_SEMICIRCLE
                    && slotPos != null) {
                float dToSlot = DivisionCommanderAI.distance(ship.getLocation(), slotPos);
                if (dToSlot > Math.max(90f, dressTol * 0.55f) && lowFluxForAlphaPush) {
                    flags.setFlag(AIFlags.MOVEMENT_DEST, DivisionCommanderAI.FLAG_TTL, slotPos);
                } else {
                    flags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL, slotPos);
                }
                return;
            }
            float distToEnemy = DivisionCommanderAI.distance(ship.getLocation(), focusEnemyShip.getLocation());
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
                if (div.hasClaimedFiringSector && DivisionCommanderAI.distance(eLoc, div.claimedSectorTargetPos) <= 950f * wScale) {
                    baseAngDeg = div.claimedSectorBearingDeg;
                } else if (div.centroid != null && DivisionCommanderAI.distance(div.centroid, eLoc) > 20f) {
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
                flags.setFlag(AIFlags.MOVEMENT_DEST, DivisionCommanderAI.FLAG_TTL, bandPt);
                // Spec 01 C2-INV-32 (P0): Vanilla BasicShipAI ignores soft MOVEMENT_DEST when MANEUVER_TARGET is
                // set against a longer-range Cruiser/Capital, leaving 400-600u AMB frigates orbiting sideways at
                // ~1,300u at 0% flux. Stamp CAMP_LOCATION on the concave penetration fan until inside close gun
                // reach (allGunsCloseRange * 1.18f), then release so BasicShipAI aims & fires cleanly at point-blank!
                if (shortRangePack && distToEnemy > allGunsCloseRange * 1.18f) {
                    flags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL, bandPt);
                    flags.setFlag(AIFlags.DELAY_STRIKE_FIRE, DivisionCommanderAI.FLAG_TTL);
                    return;
                }
            }
            if (!shortRangePack
                    && distToEnemy > Math.max(1650f, div.avgEngageRange * 1.18f)
                    && DivisionCommanderAI.distance(ship.getLocation(), slotPos) > dressTol * 1.25f) {
                flags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL, slotPos);
                if (outsideAlphaRelease) {
                    flags.setFlag(AIFlags.DELAY_STRIKE_FIRE, DivisionCommanderAI.FLAG_TTL);
                }
            } else {
                applyOnFrontageBasicAiCooperationFlags(
                        engine, ship, flags, slotPos, focusEnemyShip, div, myGroup,
                        minPenFloor, Math.max(allGunsCloseRange, effDirectRange * 0.85f),
                        true, outsideAlphaRelease, now);
            }
        } else if (div.targetEnemyDivision != null) {
            flags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL, slotPos);
            flags.setFlag(AIFlags.DELAY_STRIKE_FIRE, DivisionCommanderAI.FLAG_TTL);
        }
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
        boolean martyrdomOrFanatic = DivisionCommanderAI.isMartyrdomActive(div, myGroup, now)
                || (myGroup.isPlayEnabled(OtcPlay.MARTYRDOM) && DivisionCommanderAI.isVbiedOrFanaticHull(ship));
        if (martyrdomOrFanatic) {
            flags.setFlag(AIFlags.DO_NOT_BACK_OFF, DivisionCommanderAI.FLAG_TTL);
            flags.setFlag(AIFlags.DO_NOT_VENT, DivisionCommanderAI.FLAG_TTL * 2f);
            flags.setFlag(AIFlags.HARASS_MOVE_IN, DivisionCommanderAI.FLAG_TTL * 2f);
            flags.setFlag(AIFlags.PURSUING, DivisionCommanderAI.FLAG_TTL * 2f);
            flags.unsetFlag(AIFlags.BACK_OFF);
            flags.unsetFlag(AIFlags.RUN_QUICKLY);
            if (focusEnemyShip != null) {
                directShipAndFightersOntoTarget(ship, flags, focusEnemyShip, div);
                flags.setFlag(AIFlags.MOVEMENT_DEST, DivisionCommanderAI.FLAG_TTL, focusEnemyShip.getLocation());
                if (DivisionCommanderAI.distance(ship.getLocation(), focusEnemyShip.getLocation()) > 420f) {
                    flags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL, focusEnemyShip.getLocation());
                }
            } else if (div.targetEnemyDivision != null) {
                flags.setFlag(AIFlags.MOVEMENT_DEST, DivisionCommanderAI.FLAG_TTL, div.stationPoint);
                flags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL, div.stationPoint);
            }
            return;
        }
        boolean fullAssault = OtcAI.isFullAssaultActive(engine, myGroup);
        if (fullAssault && ship.getFluxLevel() < 0.86f) {
            flags.unsetFlag(AIFlags.BACK_OFF);
            flags.unsetFlag(AIFlags.DO_NOT_PURSUE);
            flags.unsetFlag(AIFlags.RUN_QUICKLY);
            flags.setFlag(AIFlags.DO_NOT_BACK_OFF, DivisionCommanderAI.FLAG_TTL * 1.5f);
            flags.setFlag(AIFlags.HARASS_MOVE_IN, DivisionCommanderAI.FLAG_TTL * 1.5f);
            flags.setFlag(AIFlags.PURSUING, DivisionCommanderAI.FLAG_TTL * 1.5f);
            if (focusEnemyShip != null) {
                directShipAndFightersOntoTarget(ship, flags, focusEnemyShip, div);
                float distToEnemy = DivisionCommanderAI.distance(ship.getLocation(), focusEnemyShip.getLocation());
                float closePushBand = Math.max(460f, Math.min(720f, div.avgEngageRange * 0.58f));
                if (distToEnemy > closePushBand) {
                    flags.setFlag(AIFlags.MOVEMENT_DEST, DivisionCommanderAI.FLAG_TTL, focusEnemyShip.getLocation());
                }
            } else if (div.targetEnemyDivision != null) {
                flags.setFlag(AIFlags.MOVEMENT_DEST, DivisionCommanderAI.FLAG_TTL, div.stationPoint);
            }
            return;
        }
        if (isShipFitToPressAttack(ship, div, 0.56f) && div.localForceRatio >= 0.90f) {
            flags.setFlag(AIFlags.DO_NOT_BACK_OFF, DivisionCommanderAI.FLAG_TTL);
        } else {
            flags.unsetFlag(AIFlags.DO_NOT_BACK_OFF);
            flags.unsetFlag(AIFlags.HARASS_MOVE_IN);
        }
        if (focusEnemyShip != null) {
            directShipAndFightersOntoTarget(ship, flags, focusEnemyShip, div);
            float distToEnemy = DivisionCommanderAI.distance(ship.getLocation(), focusEnemyShip.getLocation());
            float shipReach = resolveShipDirectFireReach(ship, div);
            float wScalePress = CombatPhysicsProfile.getWeaponRangeScale(engine);
            boolean isWingman = (div.flagship != null && ship != div.flagship) || (div.flagship == null && shipIdx > 0);
            boolean setpieceDressUp = div.activeSetpieceAttack != null
                    && div.activeSetpieceAttack != DivisionSetpieceAttack.NONE
                    && div.setpieceStage == 1;
            if (distToEnemy > Math.max(2100f, shipReach * 1.32f)
                    || (structuredFormation && isWingman && distToEnemy > Math.max(950f, shipReach * 1.04f)
                    && ship.getFluxLevel() < 0.65f
                    && DivisionCommanderAI.distance(ship.getLocation(), slotPos) > Math.max(dressTol * 1.95f, div.stationSpacing * 0.85f))) {
                flags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL, slotPos);
                if (setpieceDressUp) {
                    flags.setFlag(AIFlags.DELAY_STRIKE_FIRE, DivisionCommanderAI.FLAG_TTL);
                }
            } else {
                boolean holdCamp = setpieceDressUp
                        || (structuredFormation && DivisionCommanderAI.distance(ship.getLocation(), slotPos) > Math.max(dressTol * 2.80f, 1100f * wScalePress));
                if (holdCamp) {
                    flags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL, slotPos);
                }
                applyOnFrontageBasicAiCooperationFlags(
                        engine, ship, flags, slotPos, focusEnemyShip, div, myGroup,
                        Math.max(320f * wScalePress, shipReach * 0.58f),
                        Math.max(520f * wScalePress, shipReach * 0.90f),
                        !holdCamp, setpieceDressUp, now);
            }
        } else if (div.targetEnemyDivision != null) {
            flags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL, slotPos);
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
                ? DivisionCommanderAI.distance(shipLoc, focusEnemyShip.getLocation())
                : Float.MAX_VALUE;
        if (targetEnemyDiv != null) {
            List<ShipAPI> eMembers = targetEnemyDiv.getAliveMembers();
            for (int i = 0; i < eMembers.size(); i++) {
                ShipAPI es = eMembers.get(i);
                if (es == null || !OtcAI.isShipVisibleToSide(engine, side, es) || es.getLocation() == null) continue;
                if (targetEnemyDiv.detachedStragglerIds != null && targetEnemyDiv.detachedStragglerIds.contains(es.getId())) continue;
                float d = DivisionCommanderAI.distance(shipLoc, es.getLocation());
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
                if (DivisionCommanderAI.distance(shipLoc, eDiv.centroid) > scanHorizon) continue;
                List<ShipAPI> eMembers = eDiv.getAliveMembers();
                for (int i = 0; i < eMembers.size(); i++) {
                    ShipAPI es = eMembers.get(i);
                    if (es == null || !OtcAI.isShipVisibleToSide(engine, side, es) || es.getLocation() == null) continue;
                    if (eDiv.detachedStragglerIds != null && eDiv.detachedStragglerIds.contains(es.getId())) continue;
                    float d = DivisionCommanderAI.distance(shipLoc, es.getLocation());
                    if (d < minDist) {
                        minDist = d;
                    }
                }
            }
        }
        return minDist;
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
        float distToFocus = (focusEnemyShip != null)
                ? DivisionCommanderAI.distance(ship.getLocation(), focusEnemyShip.getLocation())
                : Float.MAX_VALUE;
        float contactDist = Math.min(distToFocus, nearestEnemyDist);
        float distToSlot = DivisionCommanderAI.distance(ship.getLocation(), slotPos);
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
                flags.setFlag(AIFlags.HARASS_MOVE_IN, DivisionCommanderAI.FLAG_TTL);
                flags.setFlag(AIFlags.DO_NOT_BACK_OFF, DivisionCommanderAI.FLAG_TTL);
                if (ship.getFluxLevel() < 0.48f && ship.getHullLevel() >= 0.58f) {
                    flags.unsetFlag(AIFlags.DO_NOT_PURSUE);
                    if (targetCorneredOrWeak || div.localForceRatio >= 1.75f) {
                        flags.setFlag(AIFlags.PURSUING, DivisionCommanderAI.FLAG_TTL);
                    }
                }
            } else if (!isShipFitToPressAttack(ship, div, 0.56f)) {
                flags.unsetFlag(AIFlags.DO_NOT_BACK_OFF);
                flags.unsetFlag(AIFlags.HARASS_MOVE_IN);
                flags.unsetFlag(AIFlags.PURSUING);
                if (ship.getHullLevel() < 0.45f || ship.getFluxLevel() >= 0.56f) {
                    flags.setFlag(AIFlags.DO_NOT_PURSUE, DivisionCommanderAI.FLAG_TTL);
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
            flags.setFlag(AIFlags.DO_NOT_PURSUE, DivisionCommanderAI.FLAG_TTL);
            flags.setFlag(AIFlags.BACK_OFF, DivisionCommanderAI.FLAG_TTL);
            flags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL, slotPos);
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
                flags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL, slotPos);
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
            flags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL, slotPos);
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
            flags.setFlag(AIFlags.DO_NOT_PURSUE, DivisionCommanderAI.FLAG_TTL);
            flags.setFlag(AIFlags.ESCORT_OTHER_SHIP, DivisionCommanderAI.FLAG_TTL, div.flagship);
            return;
        }
        flags.setFlag(AIFlags.DO_NOT_PURSUE, DivisionCommanderAI.FLAG_TTL);
        if (focusEnemyShip != null) {
            float distToEnemy = DivisionCommanderAI.distance(ship.getLocation(), focusEnemyShip.getLocation());
            float contactDist = Math.min(distToEnemy, nearestEnemyDist);
            float carWScale = CombatPhysicsProfile.getWeaponRangeScale(VoidstrikeCoordinator.lastVoidstrikeUpdateEngine);
            boolean pureCarrierHull = ship.getNumFighterBays() > 0
                    && div.archetype != null
                    && div.archetype.isCarrierArchetype();
            boolean armoredBattleCarrier = pureCarrierHull
                    && ship.getHullSize() != ShipAPI.HullSize.FRIGATE
                    && ship.getHullSize() != ShipAPI.HullSize.DESTROYER
                    && BattlefieldFirepowerEvaluator.isShieldlessArmorTank(ship);
            boolean carrierOnlyTaskForce = pureCarrierHull && DivisionFrontageAndStationPipeline.isCarrierHeavyTaskForceWithoutBattleLine(myGroup);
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
                flags.setFlag(AIFlags.BACK_OFF, DivisionCommanderAI.FLAG_TTL);
                flags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL, slotPos);
            } else if (DivisionCommanderAI.distance(ship.getLocation(), slotPos) > Math.max(320f, div.stationSpacing * 0.65f) || crowdedByPeer) {
                flags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL, slotPos);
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
                    float distToProtected = DivisionCommanderAI.distance(protectedAnchor.getLocation(), focusEnemyShip.getLocation());
                    boolean strikeCraftEscortCarrier = div.archetype == DivisionArchetype.ESCORT_CARRIER_DIVISION
                            && distToEnemy <= 2900f * Math.max(1f, fScale);
                    if (distToEnemy <= capCarR || distToProtected <= capProtR || strikeCraftEscortCarrier) {
                        directShipAndFightersOntoTarget(ship, flags, focusEnemyShip, div);
                    } else if (protectedAnchor != ship) {
                        flags.setFlag(AIFlags.ESCORT_OTHER_SHIP, DivisionCommanderAI.FLAG_TTL, protectedAnchor);
                    }
                } else if (div.voidstrikeCoordination != VoidstrikeCoordinationMode.COORDINATED
                        || div.voidstrikeStage == 2) {
                    directShipAndFightersOntoTarget(ship, flags, focusEnemyShip, div);
                }
            } else if (distToEnemy < Math.max(2200f, div.avgEngageRange * 1.25f)) {
                directShipAndFightersOntoTarget(ship, flags, focusEnemyShip, div);
            }
        } else {
            flags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL, slotPos);
        }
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
        DivisionMissionType activeMission = DivisionCommanderAI.resolveActiveMission(div, now);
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
            flags.setFlag(AIFlags.DO_NOT_PURSUE, DivisionCommanderAI.FLAG_TTL);
            flags.setFlag(AIFlags.ESCORT_OTHER_SHIP, DivisionCommanderAI.FLAG_TTL, div.flagship);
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
                && (DivisionCommanderAI.distance(ship.getLocation(), slotPos) > (structuredFormation ? dressTol : 950f)
                        || crowdedByPeer)) {
            flags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL, slotPos);
        }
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
        float distToFocus = DivisionCommanderAI.distance(ship.getLocation(), focusEnemyShip.getLocation());
        float contactDist = Math.min(distToFocus, nearestEnemyDist);
        float distToSlot = DivisionCommanderAI.distance(ship.getLocation(), slotPos);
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
            flags.setFlag(AIFlags.DO_NOT_PURSUE, DivisionCommanderAI.FLAG_TTL);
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
        boolean explicitStandoffMission = DivisionCommanderAI.resolveActiveMission(div, effEng != null ? effEng.getTotalElapsedTime(false) : 0f)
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
            flags.setFlag(AIFlags.DO_NOT_PURSUE, DivisionCommanderAI.FLAG_TTL);
            flags.setFlag(AIFlags.BACK_OFF, DivisionCommanderAI.FLAG_TTL);
            flags.setFlag(AIFlags.RUN_QUICKLY, DivisionCommanderAI.FLAG_TTL);
            flags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL, clearPt);
            flags.setFlag(AIFlags.MOVEMENT_DEST, DivisionCommanderAI.FLAG_TTL, clearPt);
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
            flags.setFlag(AIFlags.DO_NOT_PURSUE, DivisionCommanderAI.FLAG_TTL);
            if (needEmergencyBackOff) {
                flags.unsetFlag(AIFlags.DO_NOT_BACK_OFF);
                flags.setFlag(AIFlags.BACK_OFF, DivisionCommanderAI.FLAG_TTL);
                flags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL, slotPos);
            } else {
                applyOnFrontageBasicAiCooperationFlags(
                        effEng, ship, flags, slotPos, focusEnemyShip, div, myGroup,
                        backOffThreshold, effectiveStandoff * 1.06f, true, false, now);
            }
        } else if (contactDist > individualEngageHorizon) {
            if (!pursuitPermissible) {
                flags.unsetFlag(AIFlags.HARASS_MOVE_IN);
                flags.setFlag(AIFlags.DO_NOT_PURSUE, DivisionCommanderAI.FLAG_TTL);
                if (distToSlot > Math.min(dressTol, combatSlotLeash)) {
                    flags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL, slotPos);
                }
            } else if (distToSlot > dressTol) {
                flags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL, slotPos);
            } else if (safeToNudgeIn && div.engagementLevel >= 0.25f) {
                flags.setFlag(AIFlags.HARASS_MOVE_IN, DivisionCommanderAI.FLAG_TTL);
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
                    flags.setFlag(AIFlags.DO_NOT_PURSUE, DivisionCommanderAI.FLAG_TTL);
                    if (distToSlot > Math.max(combatSlotLeash * 1.65f, 650f * wScale)) {
                        holdCamp = true;
                    }
                } else if (safeToNudgeIn && (contactDist > effectiveStandoff * 1.18f || div.engagementLevel >= 0.25f)) {
                    flags.setFlag(AIFlags.HARASS_MOVE_IN, DivisionCommanderAI.FLAG_TTL);
                }
            } else if (!focusKillPressActive || contactDist <= effectiveStandoff * (0.86f - 0.08f * div.focusTargetKillPress)) {
                // Maintaining contact in the standoff band: guide via StrafeTargetManeuverV2 range band instead of hard CAMP_LOCATION
                flags.unsetFlag(AIFlags.HARASS_MOVE_IN);
                flags.setFlag(AIFlags.DO_NOT_PURSUE, DivisionCommanderAI.FLAG_TTL);
                if ((isLoneOrOutnumberedFrigOrDd || !pursuitPermissible)
                        && distToSlot > Math.max(combatSlotLeash * 1.85f, 760f * wScale)) {
                    holdCamp = true;
                }
            } else {
                // Spec 01 C2-INV-31: Focused enemy warship's flux/armor is buckling while our battle line holds flux
                // superiority — step in together to keep batteries locked on instead of letting a 60u back-pedal break fire!
                flags.unsetFlag(AIFlags.DO_NOT_PURSUE);
                flags.setFlag(AIFlags.HARASS_MOVE_IN, DivisionCommanderAI.FLAG_TTL);
                if (ship.getFluxLevel() < 0.46f) {
                    flags.setFlag(AIFlags.DO_NOT_BACK_OFF, DivisionCommanderAI.FLAG_TTL);
                }
            }
            if (holdCamp) {
                flags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL, slotPos);
            }
            applyOnFrontageBasicAiCooperationFlags(
                    effEng, ship, flags, slotPos, focusEnemyShip, div, myGroup,
                    backOffThreshold, effectiveStandoff * 1.06f, !holdCamp, setpieceDressUp, now);
        }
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
        float shipEhpRatio = BattlefieldFirepowerEvaluator.computeShipEffectiveHp(ship)
                / Math.max(1f, BattlefieldFirepowerEvaluator.computeShipMaxEffectiveHp(ship));
        boolean loneOrOutnumberedFrigate = ship.isFrigate()
                && (div.getAliveMembers().size() == 1 || div.localForceRatio < 0.72f);
        boolean pressuredDestroyer = ship.isDestroyer()
                && (div.localForceRatio < 0.85f || shipEhpRatio < 0.65f || ship.getFluxLevel() >= 0.45f);
        boolean flakDangerToLightHull = isEnemyShipFlakLethalToLightHull(ship, focusEnemyShip);

        directShipAndFightersOntoTarget(ship, flags, focusEnemyShip, div);
        float distToFocus = DivisionCommanderAI.distance(ship.getLocation(), focusEnemyShip.getLocation());
        float contactDist = Math.min(distToFocus, nearestEnemyDist);
        float distToSlot = DivisionCommanderAI.distance(ship.getLocation(), slotPos);
        boolean isWingman = (div.flagship != null && ship != div.flagship) || (div.flagship == null && shipIdx > 0);
        float safeFlakFloor = resolveDynamicSafeFlakFloor(ship, focusEnemyShip, div);
        float wScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        if (DivisionFrontageAndStationPipeline.isShortRangeStrikePackDivision(div, wScale)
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
            flags.setFlag(AIFlags.DO_NOT_PURSUE, DivisionCommanderAI.FLAG_TTL);
            flags.setFlag(AIFlags.BACK_OFF, DivisionCommanderAI.FLAG_TTL);
            flags.setFlag(AIFlags.RUN_QUICKLY, DivisionCommanderAI.FLAG_TTL);
            flags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL, clearPt);
            flags.setFlag(AIFlags.MOVEMENT_DEST, DivisionCommanderAI.FLAG_TTL, clearPt);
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
            flags.setFlag(AIFlags.DO_NOT_PURSUE, DivisionCommanderAI.FLAG_TTL);
            flags.setFlag(AIFlags.BACK_OFF, DivisionCommanderAI.FLAG_TTL);
            flags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL, slotPos);
            return;
        }
        if (!pressCollapsedTarget && contactDist < minContactFloor) {
            flags.unsetFlag(AIFlags.HARASS_MOVE_IN);
            flags.setFlag(AIFlags.DO_NOT_PURSUE, DivisionCommanderAI.FLAG_TTL);
            applyOnFrontageBasicAiCooperationFlags(
                    engine, ship, flags, slotPos, focusEnemyShip, div, myGroup,
                    minContactFloor, effectiveStandoff, true, false, now);
            return;
        }

        if (loneOrOutnumberedFrigate || pressuredDestroyer || flakDangerToLightHull || !pressCollapsedTarget) {
            if (contactDist <= effectiveStandoff * 1.28f) {
                flags.setFlag(AIFlags.DO_NOT_PURSUE, DivisionCommanderAI.FLAG_TTL);
            }
        } else {
            flags.unsetFlag(AIFlags.DO_NOT_PURSUE);
        }
        if ((activeMission == DivisionMissionType.CLOSE_ACTION || pressCollapsedTarget)
                && contactDist >= minContactFloor * (pressCollapsedTarget ? 1.04f : 1.12f)
                && ship.getFluxLevel() < 0.48f
                && div.localForceRatio >= 0.95f) {
            flags.setFlag(AIFlags.DO_NOT_BACK_OFF, DivisionCommanderAI.FLAG_TTL);
            if (pressCollapsedTarget) {
                flags.unsetFlag(AIFlags.DO_NOT_PURSUE);
                flags.setFlag(AIFlags.HARASS_MOVE_IN, DivisionCommanderAI.FLAG_TTL);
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
            offClaimedFiringLane = Math.abs(DivisionFrontageAndStationPipeline.normalizeSignedDeg(liveAng - div.claimedSectorBearingDeg)) > 20f;
        }
        boolean setpieceDressUp = div.activeSetpieceAttack != null
                && div.activeSetpieceAttack != DivisionSetpieceAttack.NONE
                && div.setpieceStage == 1;
        if (contactDist > individualEngageHorizon || offClaimedFiringLane) {
            // Regime 2 (Off-Frontage Transit / Approach outside individualEngageHorizon): hold CAMP_LOCATION.
            if (offClaimedFiringLane || distToSlot > dressTol || DivisionCommanderAI.distance(ship.getLocation(), div.stationPoint) > 380f) {
                flags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL, slotPos);
            }
            if (setpieceDressUp) {
                flags.setFlag(AIFlags.DELAY_STRIKE_FIRE, DivisionCommanderAI.FLAG_TTL);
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
                flags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL, slotPos);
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
            flags.setFlag(AIFlags.MANEUVER_TARGET, DivisionCommanderAI.FLAG_TTL, focusEnemyShip);
        } else {
            flags.unsetFlag(AIFlags.MANEUVER_TARGET);
        }
        if (ship.getNumFighterBays() > 0 && (div == null || div.currentStrikeCraftIntent == null)) {
            applyCarrierBayTargetObservanceFlags(ship, flags, focusEnemyShip, div);
        }
        ShipAPI currTarget = ship.getShipTarget();
        float distFocus = DivisionCommanderAI.distance(ship.getLocation(), focusEnemyShip.getLocation());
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
                ? DivisionCommanderAI.distance(ship.getLocation(), currTarget.getLocation())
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
            flags.setFlag(AIFlags.MANEUVER_TARGET, DivisionCommanderAI.FLAG_TTL, currTarget);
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

    // Both the division's lane adjustment and the captain's short helm assist must yield here.
    static boolean canDressGunLine(CombatEngineAPI engine, ShipAPI ship, ShipwideAIFlags flags,
            ShipAPI focus, DivisionState div, BattleGroupState group, float now) {
        if (engine == null || flags == null || group == null || focus == null || focus != div.designatedFocusShip
                || div.activeFormation != DivisionFormation.LINE_ABREAST || div.killWindowActive
                || div.hasRouteWaypoint || div.setpieceStage > 0 || div.hasActiveLinearSkillBurn
                || div.synchronizedSkillManeuverActive || div.isDesignatedReserve && !group.reserveCommitted
                || div.activeNegationVetoTag != null || div.inEnemyReinforcementHazard || div.crossfireCordonIndex >= 0.40f
                || div.isUnderAnyPlayerCommandOrder() || !div.directOrderShipIds.isEmpty() || div.lastIntentSource.isPlayerDirectOrder()
                || div.detachedStragglerIds.contains(ship.getId()) || div.shipZoneTypeByShipId.get(ship.getId()) == TacticalZoneType.KILL_ZONE
                || div.shipRankStateByShipId.get(ship.getId()) == ShipRankState.RELIEF_SAFE
                || div.archetype == null || div.archetype.isCarrierArchetype() || div.archetype.isMissileArchetype()
                || div.archetype == DivisionArchetype.SERVICE_GROUP || group.isPassiveOpposingView
                || flags.hasFlag(AIFlags.BACK_OFF) || flags.hasFlag(AIFlags.RUN_QUICKLY) || flags.hasFlag(AIFlags.MOVEMENT_DEST)
                || flags.hasFlag(AIFlags.HARASS_MOVE_IN) || flags.hasFlag(AIFlags.PURSUING)
                || ShipCaptainAI.isBearingHoldActive(ship) || !isShipFitToPressAttack(ship, div, 0.48f)
                || OtcAI.isPlayerManuallyPiloting(engine, ship) || OtcAI.isPursuitBattle(engine, group)
                || SpecialOtc.transcendent(group) || SpecialOtc.dweller(group) || OtcAI.isFullAssaultActive(engine, group)
                || isShipOffNegotiatedFrontage(engine, ship, div, group, now)
                || !OtcAI.isShipVisibleToSide(engine, div.side, focus) || focus.isPhased()) return false;
        return true;
    }

    // C2-INV-51. Step sideways into a clear firing lane, never forward through a sister ship.
    private static void clearMaskedBattery(CombatEngineAPI engine, ShipAPI ship, ShipwideAIFlags flags,
            Vector2f slot, ShipAPI focus, DivisionState div, BattleGroupState group, float now) {
        if (slot == null || !canDressGunLine(engine, ship, flags, focus, div, group, now)) return;
        Vector2f p = ship.getLocation(), q = focus.getLocation();
        float dx = q.x - p.x, dy = q.y - p.y;
        float range = (float) Math.sqrt(dx * dx + dy * dy);
        if (range < 1f || range > resolveShipDirectFireReach(ship, div) + focus.getCollisionRadius()) return;
        float lx = dy / range, ly = -dx / range;
        float lateral = (slot.x - p.x) * lx + (slot.y - p.y) * ly;
        float self = CombatPhysicsProfile.resolvePhysicalShieldOrHullRadius(ship);
        for (int i = 0; i < div.members.size(); i++) {
            ShipAPI mate = div.members.get(i);
            if (mate == ship || DivisionState.isShipUnable(mate) || mate.isPhased()) continue;
            float x = mate.getLocation().x - p.x, y = mate.getLocation().y - p.y;
            float ahead = y * lx - x * ly, across = x * lx + y * ly;
            float radius = CombatPhysicsProfile.resolvePhysicalShieldOrHullRadius(mate);
            if (ahead <= self || ahead >= range * 0.72f || Math.abs(across) >= radius) continue;
            boolean passing = div.depthFormationMode == -1 && div.inDoubleLineRelief
                    && div.shipRankStateByShipId.get(mate.getId()) == ShipRankState.RELIEF_SAFE;
            float step = Math.max((radius + 24f) / (1f - ahead / range), passing ? radius + self + 35f : 0f);
            if (step > div.stationSpacing * 0.80f || Math.abs(lateral) > div.stationSpacing) return;
            float sign = Math.abs(across) > 10f ? -Math.signum(across) : Math.signum(lateral);
            if (sign == 0f || sign * lateral < -0.35f * div.stationSpacing) return;
            List<ShipAPI> traffic = engine.getShips();
            if (hasGunLane(ship, focus, traffic) || !hasGunLane(ship, focus, null)) return;
            float sx = sign * lx * step, sy = sign * ly * step;
            Vector2f point = new Vector2f(p.x + sx, p.y + sy);
            if (Math.abs(point.x) > engine.getMapWidth()*0.5f - self || Math.abs(point.y) > engine.getMapHeight()*0.5f - self) return;
            for (int j = 0; j < traffic.size(); j++) {
                ShipAPI other = traffic.get(j);
                if (other == ship || other.isFighter() || other.isExpired() || other.isPhased()
                        || (other.getOwner() != div.side && !other.isHulk())) continue;
                float ox = other.getLocation().x - p.x, oy = other.getLocation().y - p.y;
                float u = Math.min(1f, Math.max(0f, (ox*sx + oy*sy)/(step*step)));
                float gap = self + CombatPhysicsProfile.resolvePhysicalShieldOrHullRadius(other) + 25f;
                ox -= u*sx; oy -= u*sy;
                if (ox*ox + oy*oy < gap*gap) return;
            }
            if (!hasGunLane(ship, focus, traffic, sx, sy)) return;
            flags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL, point);
            flags.setFlag(AIFlags.MOVEMENT_DEST_WHILE_SIDETRACKED, DivisionCommanderAI.FLAG_TTL, point);
            return;
        }
    }

    // Reused on the single combat thread. Only earlier hulls may match the current rack.
    private static float[] salvoArrivals = new float[16];
    // Only count distinct hulls with overlapping arrival estimates. No firing commands,
    // hold timers or changes to the gun-bearing count (C2-INV-52).
    private static boolean hasReadySalvoPair(CombatEngineAPI engine, DivisionState div,
            List<ShipAPI> members, ShipAPI target, List<ShipAPI> traffic) {
        if (target.isPhased() || target.isFighter() || target.getLocation() == null) return false;
        int count = 0;
        for (int i = 0; i < members.size(); i++) {
            int prior = count;
            ShipAPI s = members.get(i);
            if (s == null || (!s.isDestroyer() && !s.isFrigate()) || s.isPhased() || DivisionState.isShipUnable(s)
                    || (s.getTravelDrive() != null && s.getTravelDrive().isActive())
                    || div.detachedStragglerIds.contains(s.getId()) || !isShipFitToPressAttack(s, div, 0.55f)
                    || OtcAI.isPlayerManuallyPiloting(engine, s)) continue;
            var flags = s.getAIFlags();
            if (flags != null && (flags.hasFlag(AIFlags.BACK_OFF) || flags.hasFlag(AIFlags.RUN_QUICKLY)
                    || flags.hasFlag(AIFlags.DELAY_STRIKE_FIRE))) continue;
            var weapons = s.getAllWeapons();
            if (weapons == null) continue;
            for (int j = 0; j < weapons.size(); j++) {
                WeaponAPI w = weapons.get(j);
                if (w == null || w.getType() != WeaponAPI.WeaponType.MISSILE || w.isDecorative()
                        || w.isDisabled() || w.isPermanentlyDisabled() || (w.usesAmmo() && w.getAmmo() <= 0)
                        || w.getCooldownRemaining() > 0f || w.getProjectileSpeed() <= 0f
                        || w.hasAIHint(WeaponAPI.AIHints.PD) || w.hasAIHint(WeaponAPI.AIHints.PD_ONLY)
                        || w.hasAIHint(WeaponAPI.AIHints.ANTI_FTR)) continue;
                var origin = w.getLocation() != null ? w.getLocation() : s.getLocation();
                float x = target.getLocation().x - origin.x, y = target.getLocation().y - origin.y;
                float d = (float) Math.sqrt(x*x + y*y);
                if (d < 1f || d > w.getRange()) continue;
                float offset = DivisionFrontageAndStationPipeline.normalizeSignedDeg(
                        CombatPhysicsProfile.fastAtan2Deg(y,x) - s.getFacing() - w.getArcFacing());
                if (Math.abs(offset) > w.getArc()*0.5f || masked(s, origin.x, origin.y, x/d, y/d, d, traffic)) continue;
                float eta = d / w.getProjectileSpeed();
                for (int k = 0; k < prior; k++) {
                    if (Math.abs(eta - salvoArrivals[k]) <= 0.5f) return true;
                }
                if (count == salvoArrivals.length) salvoArrivals = java.util.Arrays.copyOf(salvoArrivals, count * 2);
                salvoArrivals[count++] = eta;
            }
        }
        return false;
    }

    // C2-INV-49: a ship may be close enough to maneuver onto a target without having a shot.
    // Test each mount so a masked bow battery does not also disqualify a clear broadside.
    private static boolean hasGunLane(ShipAPI shooter, ShipAPI target, List<ShipAPI> friendlies) {
        return hasGunLane(shooter, target, friendlies, 0f, 0f);
    }

    static boolean hasGunLane(ShipAPI shooter, ShipAPI target, List<ShipAPI> friendlies, float sx, float sy) {
        if (DivisionState.isShipUnable(shooter) || shooter.isPhased() || target.isPhased()
                || (shooter.getTravelDrive() != null && shooter.getTravelDrive().isActive())
                || (shooter.getFluxTracker() != null && shooter.getFluxTracker().isOverloadedOrVenting())) return false;
        List<WeaponAPI> weapons = shooter.getAllWeapons();
        if (weapons == null) return false;
        Vector2f aim = target.getLocation();
        float radius = target.getCollisionRadius();
        for (int i = 0; i < weapons.size(); i++) {
            var w = weapons.get(i);
            if (!BattlefieldFirepowerEvaluator.isUsableCombatWeapon(w) || w.isDisabled() || w.isPermanentlyDisabled()
                    || w.getType() == WeaponAPI.WeaponType.MISSILE
                    || (w.usesAmmo() && w.getAmmo() <= 0) || w.hasAIHint(WeaponAPI.AIHints.PD_ONLY)
                    || BattlefieldFirepowerEvaluator.classifyWeaponFire(w) == BattlefieldFirepowerEvaluator.FireClassification.POINT_DEFENSE) continue;
            Vector2f origin = w.getLocation();
            if (origin == null) origin = shooter.getLocation();
            float reach = PermanentDivisionManager.applyShipWeaponRangeThreshold(
                    shooter.getMutableStats(), shooter.getVariant(), w.getType(), w.getRange());
            if (w.isBeam() && CombatPhysicsProfile.isBeamDropoffActive(shooter)) {
                reach = CombatPhysicsProfile.resolveEffectiveTacticalBeamRange(shooter, w);
            }
            float dx = aim.x - origin.x - sx, dy = aim.y - origin.y - sy;
            float d2 = dx * dx + dy * dy;
            if (reach <= 0f || d2 > (reach + radius) * (reach + radius) || d2 < 1f) continue;
            float bearing = CombatPhysicsProfile.fastAtan2Deg(dy, dx);
            float offset = Math.abs(DivisionFrontageAndStationPipeline.normalizeSignedDeg(
                    bearing - shooter.getFacing() - w.getArcFacing()));
            float dist = (float) Math.sqrt(d2);
            if (offset > w.getArc() * 0.5f + CombatPhysicsProfile.fastAtan2Deg(radius, dist)) continue;
            if (friendlies == null || !masked(shooter, origin.x + sx, origin.y + sy, dx / dist, dy / dist, dist, friendlies)) return true;
        }
        return false;
    }

    private static boolean masked(ShipAPI shooter, float ox, float oy, float ux, float uy,
                                  float distance, List<ShipAPI> friendlies) {
        for (int i = 0; i < friendlies.size(); i++) {
            ShipAPI other = friendlies.get(i);
            if (other == null || other == shooter || other.getOwner() != shooter.getOwner() || other.isFighter()
                    || other.isPhased() || !other.isAlive() || other.isExpired()) continue;
            Vector2f p = other.getLocation();
            if (p == null) continue;
            float x = p.x - ox, y = p.y - oy;
            float along = x * ux + y * uy;
            if (along > 0f && along < distance && Math.abs(x * uy - y * ux) < other.getCollisionRadius() * 0.90f
                    && !BattlefieldFirepowerEvaluator.isSameStationHierarchy(shooter, other)) return true;
        }
        return false;
    }

    /** Spec 01 C2-INV-37: delegate nominal reach to the firepower evaluator. */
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
            flags.setFlag(AIFlags.CARRIER_FIGHTER_TARGET, DivisionCommanderAI.FLAG_TTL * 0.6f, carrierStrikeTgt);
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
                    && (DivisionCommanderAI.distance(ship.getLocation(), strikeFocusEnemyShip.getLocation()) <= 1100f
                    || DivisionCommanderAI.distance(protectedAnchor.getLocation(), strikeFocusEnemyShip.getLocation()) <= 1250f);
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

    static void clearBasicShipAiTargetOverride(ShipAPI ship) {
        if (ship == null) return;
        ShipCaptainAI.applyPublicTargetOverride(ship, null);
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
        float distAssassin = DivisionCommanderAI.distance(ship.getLocation(), assassin.getLocation());
        float shipReach = resolveShipDirectFireReach(ship, div);
        if (distAssassin > Math.max(1150f, shipReach * 1.12f)) {
            return defaultFocusEnemy;
        }
        float distDefault = (defaultFocusEnemy != null && defaultFocusEnemy.isAlive() && defaultFocusEnemy.getLocation() != null)
                ? DivisionCommanderAI.distance(ship.getLocation(), defaultFocusEnemy.getLocation())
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
        // Spec 01 C2-INV-38: Verified 10 Hz TSFC Kill Window overrides stale focus immediately so the entire
        // division snaps onto a 4-second vulnerable/isolated weak point within 100ms (unless direct order or StrikePlan).
        boolean killWindowOverride = !div.underDirectEnemyOrder
                && !(plan != null && plan.committed && plan.focusShip != null && plan.focusShip.isAlive()
                        && (plan.participants.contains(div) || div == myGroup.mainEffortDivision))
                && div.killWindowActive
                && div.killWindowTarget != null
                && div.killWindowTarget.isAlive()
                && !div.killWindowTarget.isHulk()
                && OtcAI.isShipVisibleToSide(engine, div.side, div.killWindowTarget);
        if (killWindowOverride) {
            focus = div.killWindowTarget;
        }
        // Spec 01 C2-INV-31/32 (P3): Honor 3.5-second focus-target dwell hysteresis (`focusTargetLockedSince`) so
        // divisions do not ping-pong designated focus ships every tick while the current focus hull is still alive,
        // visible, and in the assigned enemy division (always overridden by direct player orders, committed strikes,
        // or a verified C2-INV-38 TSFC Kill Window).
        boolean forcedFocus = div.underDirectEnemyOrder
                || killWindowOverride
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
        List<ShipAPI> traffic = engine == null ? members : engine.getShips();
        for (int i = 0, n = members.size(); i < n; i++) {
            ShipAPI m = members.get(i);
            if (m != null && m.getLocation() != null && hasGunLane(m, focus, traffic)) bearingCount++;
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
                || DivisionCommanderAI.resolveActiveMission(div, now) == DivisionMissionType.STANDOFF_ENGAGEMENT
                || DivisionCommanderAI.resolveActiveMission(div, now) == DivisionMissionType.SCOUTING) {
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
        if (killWindowOverride && !carrierOrService && !blastHazard && div.avgFluxLevel < 0.62f) {
            div.focusTargetKillPress = Math.max(div.focusTargetKillPress, 0.85f);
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
            if (checkPt == null || DivisionCommanderAI.distance(checkPt, fleetPrioShip.getLocation()) <= prioReach) {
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
            DivisionMissionType attMission = DivisionCommanderAI.resolveActiveMission(attackerDiv, fNow);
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
            if (checkPlayerFilters && !DivisionPlayerOrderBridge.isShipIgnoredOrAvoidedByPlayer(myGroup, e)) {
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
        // Keep the existing maneuver envelope for planning. Only a pair of clear lanes
        // merits the simultaneous-fire bonus, not two hulls that could turn into range.
        boolean compareLanes = attackerShips != null && attackerShips.size() >= 2
                && enemies.size() >= 2 && !pdSensitiveAttacker && !attackerDiv.underDirectEnemyOrder;
        boolean compareSalvos = engine != null && myGroup != null && !myGroup.isPassiveOpposingView
                && attackerShips != null && attackerShips.size() >= 2 && enemies.size() >= 2
                && (attackerDiv.currentIntent == DivisionIntentType.FORM_LINE_AND_FIX
                    || attackerDiv.currentIntent == DivisionIntentType.CLOSE_AND_ENGAGE)
                && !attackerDiv.isUnderAnyPlayerCommandOrder() && !attackerDiv.underDirectEnemyOrder
                && attackerDiv.directOrderShipIds.isEmpty() && attackerDiv.activeNegationVetoTag == null
                && !attackerDiv.killWindowActive && !attackerDiv.isDesignatedReserve && attackerDiv.setpieceStage == 0
                && DivisionCommanderAI.isInOpeningWindow(attackerDiv, engine.getTotalElapsedTime(false))
                && (myGroup.strikePlan == null || !myGroup.strikePlan.committed)
                && !SpecialOtc.transcendent(myGroup) && !SpecialOtc.dweller(myGroup) && !OtcAI.isPursuitBattle(engine, myGroup);
        List<ShipAPI> traffic = (compareLanes || compareSalvos) && engine != null ? engine.getShips() : attackerShips;

        ShipAPI best = null;
        float bestScore = -Float.MAX_VALUE;
        for (ShipAPI e : enemies) {
            if (!OtcAI.isShipVisibleToSide(engine, observerSide, e)) continue;
            float d = (refPt != null) ? DivisionCommanderAI.distance(refPt, e.getLocation()) : 1000f;
            float playerCmdAdjust = 0f;
            if (checkPlayerFilters) {
                if (myGroup.playerPriorityEliminateShip == e) {
                    playerCmdAdjust += 2400f;
                }
                if (DivisionPlayerOrderBridge.isShipIgnoredOrAvoidedByPlayer(myGroup, e) && (hasUnignoredVisibleEnemy || d > 900f)) {
                    playerCmdAdjust -= 4500f;
                }
            }
            float inRangeBonus = (d <= 1150f) ? 280f : (d <= 1450f ? 120f : 0f);
            // Spec 01 C2-INV-31: Division-wide main-battery convergence score — counts how much of attackerDiv's
            // direct-fire DPS can cross-fire onto candidate `e` right now (<= 1.04x reach) or with slight wing toe-in
            // (<= 1.22x reach), favoring targets the whole battle line can hammer simultaneously over isolated 1v1 ends.
            float batteryReachScore = 0f;
            int bearingMembers = 0;
            int supportingGuns = 0;
            if (attackerShips != null && !attackerShips.isEmpty() && totalAttackerDps > 1f && e.getLocation() != null) {
                float weightedDps = 0f;
                for (int i = 0, n = attackerShips.size(); i < n; i++) {
                    ShipAPI ms = attackerShips.get(i);
                    if (ms == null || ms.getLocation() == null || DivisionState.isShipUnable(ms)) continue;
                    float mReach = Math.max(350f, resolveShipDirectFireReach(ms, attackerDiv));
                    float md = DivisionCommanderAI.distance(ms.getLocation(), e.getLocation());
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
                        if (compareLanes && md <= mReach * 1.22f && hasGunLane(ms, e, traffic)) {
                            supportingGuns++;
                        }
                        weightedDps += w * mDps;
                    }
                }
                float reachFrac = weightedDps / totalAttackerDps;
                int supported = compareLanes ? (supportingGuns >= 2 ? supportingGuns : 0) : bearingMembers;
                batteryReachScore = reachFrac * 520f + Math.min(240f, supported * 60f);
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
                    if (DivisionCommanderAI.distance(ally.centroid, e.getLocation()) <= allyReach) {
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
            boolean jointSalvo = compareSalvos && !pocketScreened && playerCmdAdjust == 0f
                    && hasReadySalvoPair(engine, attackerDiv, attackerShips, e, traffic);
            float score = (-d * distSlope)
                    + (jointSalvo ? 80f : 0f)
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

    private static float getHardFluxFraction(ShipAPI ship) {
        if (ship == null || ship.getFluxTracker() == null || ship.getFluxTracker().getMaxFlux() <= 1f) {
            return 0f;
        }
        return ship.getFluxTracker().getHardFlux() / ship.getFluxTracker().getMaxFlux();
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
                && DivisionCommanderAI.distance(ship.getLocation(), focusEnemyShip.getLocation()) <= 620f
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

    static Vector2f computePersonalExtractionPoint(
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
                focusDist = DivisionCommanderAI.distance(sLoc, focusEnemyShip.getLocation());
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
            float dSafeEnemy = DivisionCommanderAI.distance(div.safeZonePoint, focusEnemyShip.getLocation());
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
            flags.setFlag(AIFlags.DO_NOT_PURSUE, DivisionCommanderAI.FLAG_TTL);
            if (slotPos != null) {
                flags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL, slotPos);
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

    static void applyActiveHelmsmanshipCollisionAvoidance(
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

    static boolean isShipCrowdedByDivisionPeer(ShipAPI ship, List<ShipAPI> alive, float minSpacing) {
        if (ship == null || alive == null || alive.size() <= 1) return false;
        for (ShipAPI peer : alive) {
            if (peer == null || peer == ship || !peer.isAlive()) continue;
            if (DivisionCommanderAI.distance(ship.getLocation(), peer.getLocation()) < minSpacing) {
                return true;
            }
        }
        return false;
    }
}
