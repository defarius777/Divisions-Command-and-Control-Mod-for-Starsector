package divisionai;

import com.fs.starfarer.api.combat.CombatEngineAPI;
import com.fs.starfarer.api.combat.ShipAPI;
import divisionai.DivisionModel.BattlePhase;
import divisionai.DivisionModel.BattleGroupState;
import divisionai.DivisionModel.OtcOrderType;
import divisionai.DivisionModel.DivisionArchetype;
import divisionai.DivisionModel.DivisionIntentType;
import divisionai.DivisionModel.DivisionState;
import divisionai.DivisionModel.StrikePlan;
import divisionai.PermanentDivisionManager.DivisionFormation;
import divisionai.PermanentDivisionManager.DivisionMissionType;
import divisionai.PermanentDivisionManager.StrikeCraftMissionType;
import divisionai.PermanentDivisionManager.DivisionSetpieceAttack;
import divisionai.PermanentDivisionManager.FleetWideFormation;
import divisionai.PermanentDivisionManager.MultiDivisionSetpiece;
import divisionai.PermanentDivisionManager.OtcAuthority;
import divisionai.PermanentDivisionManager.OtcPlay;
import org.lwjgl.util.vector.Vector2f;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * OTC orchestration: turns battle-wide intent into per-division {@link DivisionModel.OtcOrder}s.
 * Runs on the OTC cadence (1.5s) after the phase, Main Effort and Reserve have been chosen.
 *
 * Plays (each toggled in the Fleet Doctrine window, see {@link OtcPlay}):
 *  - Timed Strikes: missile/strike-craft divisions stage, then commit together onto one focus ship.
 *  - Reserve & Exploit: one relief division per crisis, reserve held until needed, leashed pursuit of broken enemies.
 *  - Anchor & Fix: Main Effort fixes the primary threat; other divisions get allocated enemy divisions.
 *  - Pincer Flanks: flankers on the same target get opposite flank sides.
 *
 * Authority ({@link OtcAuthority}) limits which taskings are issued here; whether a tasking is binding
 * or merely a request is decided by the Division Commander.
 */
public class OtcBattlePlanner {

    public static final float TASK_TTL = 4.5f;
    public static final float STRIKE_WINDOW = 14f;
    public static final float CHASE_LEASH = 4200f;

    private static final float STRIKE_COOLDOWN = 35f;
    /** Spec 01 C2-INV-21: the Execute (go) signal comes at this fraction of the slowest striker's ETA... */
    static final float STRIKE_GO_LEAD_FRACTION = 0.65f;
    /** ...clamped to 2..8.2s, so the package makes its final run together under Execute. */
    static final float MAX_MARSHAL_COUNTDOWN_SEC = 8.2f;
    /** Spec 01 C2-INV-21: a striker still able to arrive within this many seconds of the planned impact time is on time. */
    static final float STRIKE_ON_TIME_SLACK_SEC = 5f;
    /** Spec 01 C2-INV-21: another enemy at least this far (x rScale) from the strike target is a separate fight. */
    static final float STRIKE_SEPARATE_FIGHT_DIST = 1600f;
    private static final float STRIKE_MAX_RANGE = 5500f;
    private static final float MARSHAL_TIME_MIN = 6f;
    private static final float MARSHAL_TIME_MAX = 20f;
    private static final float MISSILE_MARSHAL_DIST = 1900f;
    private static final float REINFORCE_MAX_DIST = 5000f;
    private static final float CLOSE_REINFORCE_MAX_DIST = 2500f;
    private static final float ORDER_LOG_INTERVAL = 20f;

    public static float getEffectiveChaseLeash(CombatEngineAPI engine) {
        float scale = Math.max(
                CombatPhysicsProfile.getMapScale(engine),
                CombatPhysicsProfile.getWeaponRangeScale(engine));
        return CHASE_LEASH * scale;
    }

    static float getEffectiveStrikeMaxRange(CombatEngineAPI engine) {
        float scale = Math.max(
                CombatPhysicsProfile.getMapScale(engine),
                Math.max(CombatPhysicsProfile.getWeaponRangeScale(engine),
                        CombatPhysicsProfile.getFighterRangeScale(engine)));
        return STRIKE_MAX_RANGE * scale;
    }

    static float getEffectiveReinforceMaxDist(CombatEngineAPI engine) {
        float scale = Math.max(
                CombatPhysicsProfile.getMapScale(engine),
                CombatPhysicsProfile.getWeaponRangeScale(engine));
        return REINFORCE_MAX_DIST * scale;
    }

    static float getEffectiveCloseReinforceMaxDist(CombatEngineAPI engine) {
        float scale = Math.max(
                CombatPhysicsProfile.getMapScale(engine),
                CombatPhysicsProfile.getWeaponRangeScale(engine));
        return CLOSE_REINFORCE_MAX_DIST * scale;
    }

    /**
     * @param endangeredDiv the significant division whose trouble drives Stabilize & Relieve (may be null)
     * @param minorEndangeredDiv the worst-off division of any size, relieved locally when there is no major crisis
     */
    public static void planBattle(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup,
            DivisionState endangeredDiv,
            DivisionState minorEndangeredDiv,
            float now) {

        OtcAuthority auth = myGroup.authority;
        if (myGroup.side == 0 && !myGroup.isAlliedAi) {
            DivisionCommanderAI.syncPlayerObjectiveAssignmentsForGroup(engine, myGroup);
            DivisionCommanderAI.syncPlayerWaypointAssignmentsForGroup(engine, myGroup);
        }
        List<DivisionState> active = new ArrayList<>();
        for (DivisionState d : myGroup.divisions) {
            if (!d.isAbleCombatEffective()) continue;
            // Absolute C2 hierarchy: Player outranks OTC. Any division executing a player objective or waypoint order
            // (underDirectObjectiveOrder / underDirectWaypointOrder) is reserved for the player's command and must never be retasked by OTC.
            if (OtcAI.isDivisionUnderPlayerOverride(d)) {
                d.otcOrder.clear();
                d.appliedOtcOrderVersion = d.otcOrder.version;
                if (myGroup.strikePlan != null) {
                    myGroup.strikePlan.participants.remove(d);
                }
                if (myGroup.reserveDivision == d) {
                    d.isDesignatedReserve = false;
                    myGroup.reserveDivision = null;
                }
                continue;
            }
            active.add(d);
        }
        if (active.isEmpty()) {
            if (myGroup.strikePlan != null) {
                endStrikePlan(myGroup, now);
            }
            myGroup.crisisDivision = null;
            myGroup.reinforcingDivision = null;
            return;
        }
        List<DivisionState> visibleEnemies = new ArrayList<>();
        boolean anyAbleVisibleEnemy = false;
        boolean anyMobileVisibleEnemy = false;
        for (DivisionState e : OtcAI.getEffectiveEnemyDivisions(engine, enemyGroup)) {
            if (e.isCombatEffective() && OtcAI.isDivisionVisibleToSide(engine, myGroup.side, e)) {
                visibleEnemies.add(e);
                if (e.isAbleCombatEffective() && e.retreatingFraction < 0.5f) {
                    anyAbleVisibleEnemy = true;
                }
                if (!BattlefieldFirepowerEvaluator.isStationBastionDivision(e) && e.isAbleCombatEffective()) {
                    anyMobileVisibleEnemy = true;
                }
            }
        }
        // Item F: While able enemy divisions are still fighting on the field in normal battles, exclude retreating ("unable")
        // enemy divisions from standard battle-line fire distribution & strike plans (they are handled by General Chase).
        // In INTERCEPTION (pursuit battles), escaping enemy divisions are our primary targets and must never be excluded!
        boolean isPursuitInterception = (myGroup.missionContext == DivisionModel.MissionContextType.INTERCEPTION);
        if (!isPursuitInterception && anyAbleVisibleEnemy && myGroup.currentPhase != BattlePhase.GENERAL_CHASE) {
            for (Iterator<DivisionState> it = visibleEnemies.iterator(); it.hasNext(); ) {
                DivisionState e = it.next();
                if (e.isUnableDivision || e.retreatingFraction >= 0.5f) {
                    it.remove();
                }
            }
        }

        Set<DivisionState> tasked = new HashSet<>();
        float expires = now + TASK_TTL;
        boolean fullAssault = OtcAI.isFullAssaultActive(engine, myGroup);
        boolean endgameMopUp = OtcAI.isEndgameMopUpActive(engine, myGroup, enemyGroup, now);
        if ((fullAssault || endgameMopUp) && myGroup.strikePlan != null && !myGroup.strikePlan.committed) {
            myGroup.strikePlan.committed = true;
            myGroup.strikePlan.commitTime = now;
        }

        // 1a. Item F (Fleet-Wide / Multi-Division "Feigned Retreat") & Item E ("Trade Space for Time"):
        // Highly organized fleets (organizationRatio >= 0.75 or Convergence) can coordinate multi-division
        // space-centroid offsets (Trade Space for Time) and 2-stage Feigned Retreat alpha-strike traps
        // before committing to a standard frontal strike plan. Never feign retreat or trade space away from
        // a fleeing enemy in INTERCEPTION or endgame mop-up!
        // Spec 01 C2-INV-34: COMMAND_BY_NEGATION (!auth.isBinding()) must not issue binding TACTICAL_RETREAT
        // orders (Trade Space / Vanguard Delay), while voluntary Feigned Retreat remains allowed.
        if (!fullAssault && !endgameMopUp && !isPursuitInterception && auth.allowsPositioning()) {
            evaluateAndAssignFleetFeignedRetreat(engine, myGroup, active, visibleEnemies, now, expires, tasked);
            if (!myGroup.fleetFeignedRetreatActive && auth.isBinding()) {
                evaluateAndAssignFleetTradeSpaceForTime(engine, myGroup, active, visibleEnemies, now, expires, tasked);
                evaluateAndAssignVanguardOutgunnedDelay(engine, myGroup, active, now, expires, tasked);
            } else if (!auth.isBinding()) {
                myGroup.fleetTradeSpaceActive = false;
            }
        }

        // 1b. Timed strikes (claims its participants from remaining untasked divisions; skipped under Fire Distribution Only
        //     where maneuver & ship-skill authority belong strictly to division leaders — Spec 01 C2-INV-14)
        if (auth.allowsPositioning()
                && myGroup.isPlayEnabled(OtcPlay.TIME_ON_TARGET_STRIKES)
                && !myGroup.fleetFeignedRetreatActive
                && (!endgameMopUp || myGroup.strikePlan != null)) {
            runStrikePlan(engine, myGroup, active, visibleEnemies, now, expires, tasked);
        } else if (myGroup.strikePlan != null) {
            endStrikePlan(myGroup, now);
        }

        boolean reservePlay = myGroup.isPlayEnabled(OtcPlay.RESERVE_AND_GENERAL_CHASE) && auth.allowsRetasking();

        // 1c. Fleet-Wide Line Passing: assign healthy divisions to cover (line-pass) any division that is hauling out
        //     to vent, and run the Engage -> Trade Space -> Feigned Retreat -> Alpha Strike fleet battle sequence.
        //     Under Command by Negation (Spec 01 C2-INV-32), Division Leaders own local trade-space/strike tempo
        //     unless Feigned Retreat Trap is explicitly active.
        if (!fullAssault && !endgameMopUp && auth.allowsPositioning()) {
            assignFleetLinePassing(engine, myGroup, active, visibleEnemies, now, expires, tasked);
            if (auth != OtcAuthority.COMMAND_BY_NEGATION
                    || myGroup.fleetFeignedRetreatActive) {
                evaluateFleetBattleSequence(engine, myGroup, active, visibleEnemies, now, expires, tasked);
            }
        }

        // 2. Crisis relief: exactly one relief division per crisis. A major crisis (Stabilize & Relieve) may pull a
        //    division from across the field; a minor one (a small division in trouble) only gets a close neighbour.
        myGroup.crisisDivision = (myGroup.currentPhase == BattlePhase.REINFORCE_THE_LINE) ? endangeredDiv : null;
        boolean tryLocalRelief = false;
        DivisionState previousResponder = myGroup.reinforcingDivision;
        int taskedBeforeRelief = tasked.size();
        DivisionState failedMinor = null;
        if (reservePlay && myGroup.crisisDivision != null) {
            assignReinforcement(engine, myGroup, myGroup.crisisDivision, getEffectiveReinforceMaxDist(engine), true, active, now, expires, tasked);
            // Spec 01 C2-INV-13: If `assignReinforcement` found no relief division (e.g. only `mainEffortDivision` is
            // marching unengaged in empty space) and the crisis division is outnumbered (< 0.76x), recall the stray line;
            // if a first relief division is already assigned, allow detaching a second stray on severe crisis (< 0.60x).
            float strayCrisisRatioCap = (myGroup.reinforcingDivision == null) ? 0.76f : 0.60f;
            if (myGroup.crisisDivision.localForceRatio < strayCrisisRatioCap && myGroup.otcEngagedMassFraction < 0.48f) {
                recallUnengagedStrayLineDivision(engine, myGroup, enemyGroup, myGroup.crisisDivision, active, now, expires, tasked);
            }
            // Only after BOTH primary paths failed. A successful stray recall adds to tasked
            // without setting reinforcingDivision. Keep a prior responder for revalidation below.
            if (myGroup.reinforcingDivision == null && tasked.size() == taskedBeforeRelief
                    && myGroup.crisisDivision.isCombatEffective() && myGroup.crisisDivision.localForceRatio < 0.85f) {
                myGroup.reinforcingDivision = previousResponder;
                tryLocalRelief = true;
            }
        } else if (reservePlay && minorEndangeredDiv != null && minorEndangeredDiv.isCombatEffective()) {
            assignReinforcement(engine, myGroup, minorEndangeredDiv, getEffectiveCloseReinforceMaxDist(engine), false, active, now, expires, tasked);
            if (myGroup.reinforcingDivision == null
                    && !fullAssault
                    && myGroup.engagedDivisionCount >= 1
                    && myGroup.otcEngagedMassFraction < 0.45f
                    && (minorEndangeredDiv.archetype == null || !minorEndangeredDiv.archetype.isFrigateArchetype())
                    && minorEndangeredDiv.getLiveTsfPower() >= 20f
                    && minorEndangeredDiv.effectiveEngagementLevel >= 0.25f) {
                recallUnengagedStrayLineDivision(engine, myGroup, enemyGroup, minorEndangeredDiv, active, now, expires, tasked);
            }
            // C2-INV-55: a remote picket can be the worst ratio without being reachable.
            if (myGroup.reinforcingDivision == null && tasked.size() == taskedBeforeRelief
                    && myGroup.currentPhase != BattlePhase.GENERAL_CHASE && !endgameMopUp
                    && !OtcAI.isPursuitBattle(engine, myGroup) && myGroup.currentPhase != BattlePhase.FIGHTING_RETIREMENT) {
                myGroup.reinforcingDivision = previousResponder;
                failedMinor = minorEndangeredDiv;
                tryLocalRelief = true;
            }
        } else {
            tryLocalRelief = true;
        }
        if (tryLocalRelief) {
            // C2-INV-39: retain a live responder through selection, not past a failed replan.
            DivisionState incumbent = myGroup.reinforcingDivision;
            if (incumbent != null && (!active.contains(incumbent) || tasked.contains(incumbent)
                    || !incumbent.otcOrder.isActive(now) || incumbent.otcOrder.type != OtcOrderType.REINFORCE)) {
                myGroup.reinforcingDivision = null;
            }
            if (reservePlay
                    && !fullAssault
                    && myGroup.engagedDivisionCount >= 1) {
                // Proactive Engagement Zone Two-Horizon Fire-Inferiority relief: if an active 1..K Engagement Zone (or
                // time-horizon Battle Zone) remains in Fire Inferiority (< 0.75x) even over the 15-second arrival horizon,
                // dispatch a nearby unengaged/rear-lee division before the clash collapses into a crisis!
                DivisionState sectorInferiorityDiv = null;
                DivisionState responder = null;
                float maxDist = getEffectiveCloseReinforceMaxDist(engine);
                float bestSectorNeed = 0f;
                for (DivisionState cand : active) {
                    if (cand == null || cand == myGroup.crisisDivision || cand == failedMinor || !cand.isAbleCombatEffective()
                            || cand.effectiveEngagementLevel < 0.25f) continue;
                    float zSup = -1f;
                    float zDem = 0f;
                    if (cand.activeEngagementZoneIndex >= 0
                            && cand.activeEngagementZoneIndex < myGroup.activeEngagementZoneCount) {
                        DivisionModel.OtcEngagementZone ez = myGroup.engagementZones[cand.activeEngagementZoneIndex];
                        if (ez != null && ez.active && ez.engagedHostileTsfNow >= 18f) {
                            zSup = ez.projectedFriendlyTsf();
                            zDem = ez.projectedHostileTsf();
                        }
                    }
                    if (zSup < 0f) {
                        DivisionModel.OtcBattleZoneType bzType = cand.observedBattleZone != null
                                ? cand.observedBattleZone
                                : cand.assignedBattleZone;
                        if (bzType != null && myGroup.battleZones != null
                                && (bzType == DivisionModel.OtcBattleZoneType.CENTER_ANVIL
                                        || bzType == DivisionModel.OtcBattleZoneType.PORT_WING_SECTOR
                                        || bzType == DivisionModel.OtcBattleZoneType.STARBOARD_WING_SECTOR)) {
                            DivisionModel.OtcBattleZone bz = myGroup.battleZones[bzType.ordinal()];
                            if (bz != null && bz.active && bz.hostileTsfDemand >= 20f) {
                                zSup = bz.getEffectiveHorizonFriendlySupply();
                                zDem = bz.hostileTsfDemand;
                            }
                        }
                    }
                    if (zSup < 0f || zDem < 18f) continue;
                    float zRatio = zSup / Math.max(1f, zDem);
                    if (zRatio < 0.75f && (cand.avgFluxLevel >= 0.42f || cand.localForceRatio < 0.74f)) {
                        float need = (zDem - zSup) * (1.0f + cand.avgFluxLevel);
                        boolean renewing = myGroup.reinforcingDivision != null
                                && incumbent.otcOrder.targetFriendly == cand
                                && now - myGroup.lastReinforceSwitchTime < 15f;
                        if (need <= bestSectorNeed && !renewing) continue;
                        DivisionState available = selectReinforcement(engine, myGroup, cand, maxDist,
                                false, active, now, tasked, failedMinor);
                        if (available == null) continue;
                        if (renewing && available == incumbent) {
                            responder = incumbent;
                            sectorInferiorityDiv = cand;
                            break;
                        }
                        if (need > bestSectorNeed) {
                            bestSectorNeed = need;
                            sectorInferiorityDiv = cand;
                            responder = available;
                        }
                    }
                }
                commitReinforcement(engine, myGroup, sectorInferiorityDiv, responder, false, now, expires, tasked);
                if (failedMinor == null && myGroup.crisisDivision == null && myGroup.reinforcingDivision == null
                        && myGroup.otcEngagedMassFraction < 0.45f) {
                    DivisionState engagedPressuredAnchor = null;
                    float bestAnchorFp = -1f;
                    for (DivisionState cand : active) {
                        if (cand == null || !cand.isAbleCombatEffective()) continue;
                        if (cand.effectiveEngagementLevel >= 0.25f
                                && cand.localEnemyStrength >= 10f
                                && cand.localForceRatio < 0.76f
                                && cand.getLiveTsfPower() > bestAnchorFp) {
                            bestAnchorFp = cand.getLiveTsfPower();
                            engagedPressuredAnchor = cand;
                        }
                    }
                    if (engagedPressuredAnchor != null) {
                        recallUnengagedStrayLineDivision(engine, myGroup, enemyGroup, engagedPressuredAnchor, active, now, expires, tasked);
                    }
                }
            } else {
                myGroup.reinforcingDivision = null;
            }
        }

        // 3. Exploitation: commit the reserve and send fast divisions after broken enemies
        if (fullAssault && myGroup.reserveDivision != null) {
            myGroup.reserveCommitted = true;
            myGroup.reserveDivision.isDesignatedReserve = false;
            myGroup.reserveDivision = null;
        }
        if (reservePlay && (myGroup.currentPhase == BattlePhase.GENERAL_CHASE || endgameMopUp)) {
            if (!myGroup.reserveCommitted && myGroup.reserveDivision != null) {
                myGroup.reserveCommitted = true;
                logOrder(engine, myGroup, "chase_reserve",
                        String.format("Committing the reserve, \"%s\", to the general chase.", myGroup.reserveDivision.displayName), now);
                myGroup.reserveDivision.isDesignatedReserve = false;
                myGroup.reserveDivision = null;
            }
            assignGeneralChase(engine, myGroup, enemyGroup, active, visibleEnemies, endgameMopUp, now, expires, tasked);
        }

        // 4. Reserve hold (suspended during Full Assault, when only a stationary station bastion remains to be besieged,
        //    or when frontline divisions are engaged and firepower uptime is needed)
        boolean stationOnlySiege = !visibleEnemies.isEmpty() && !anyMobileVisibleEnemy;
        if (reservePlay && !fullAssault && !stationOnlySiege) {
            for (DivisionState d : active) {
                if (tasked.contains(d)) continue;
                // Item C: Never hold a division idle in reserve if enemies are already in range/contact with it
                // or if the fleet's engaged battle line has low firepower-in-range uptime and needs every gun on the line!
                boolean divisionAlreadyInContact = d.inRangeFirepowerScore > 0f
                        || d.firepowerInRangeUptime >= 0.10f
                        || d.effectiveEngagementLevel >= 0.16f
                        || d.incomingInRangeFirepower > 20f
                        || d.localEnemyStrength >= 6f;
                boolean frontlineNeedsGunsNow = myGroup.engagedDivisionCount >= 1
                        && (myGroup.forceRatio <= 1.15f
                        || myGroup.fleetFirepowerUptime < 0.58f
                        || myGroup.otcEngagedMassFraction < 0.48f);
                if (divisionAlreadyInContact || frontlineNeedsGunsNow) {
                    continue;
                }
                boolean reserveMission = DivisionCommanderAI.resolveActiveMission(d, now) == DivisionMissionType.RESERVE;
                boolean holdAsReserve = (d == myGroup.reserveDivision)
                        || (reserveMission && myGroup.currentPhase != BattlePhase.GENERAL_CHASE
                        && myGroup.currentPhase != BattlePhase.FIGHTING_RETIREMENT);
                if (holdAsReserve) {
                    d.otcOrder.set(OtcOrderType.HOLD_RESERVE, null, null, 0f, expires, "OTC: held in reserve");
                    d.otcOrder.hasStation = true;
                    d.otcOrder.station.set(myGroup.reserveStation);
                    tasked.add(d);
                }
            }
        }

        // 5. Anchor & fix + target allocation
        Map<DivisionState, DivisionState> allocation = new HashMap<>();
        if (myGroup.isPlayEnabled(OtcPlay.LINE_AND_FIRE_DISTRIBUTION)) {
            distributeFire(engine, myGroup, active, visibleEnemies, now, expires, tasked, allocation);
        }

        // 6. Pincer flank sides (under Command by Negation, Division Leaders negotiate flank firing lanes directly
        //    via Spec 01 C2-INV-32 rather than receiving top-down OTC FLANK micro-orders)
        if (myGroup.isPlayEnabled(OtcPlay.DOUBLING)
                && auth.allowsPositioning()
                && auth != OtcAuthority.COMMAND_BY_NEGATION) {
            assignDoublingSides(engine, myGroup, active, allocation, now, expires, tasked);
        }

        // 7. Spec 01 C2-INV-18: Fog-of-War / Pre-Contact Battle Zone Approach March (Orchestrated Advance ON or OFF).
        // When no enemy divisions are visible yet, keep Main Body divisions (Center Anvil + Port/Starboard Wing heavy/medium
        // divisions) advancing monotonically along their deployed Battle Zone lanes instead of clearing otcOrder and falling
        // through into random side-buoy detours, while leaving Scouting / light objective cappers free to seize forward pads!
        if (visibleEnemies.isEmpty()
                && !fullAssault
                && auth.allowsPositioning()
                && !OtcAI.isPursuitBattle(engine, myGroup)
                && myGroup.currentPhase != BattlePhase.FIGHTING_RETIREMENT) {
            assignApproachBattleZoneMarch(engine, myGroup, active, now, expires, tasked);
        }

        // Divisions the OTC did not task this cycle go back to their own missions immediately
        for (DivisionState d : active) {
            if (!tasked.contains(d)) {
                d.otcOrder.clear();
            }
        }
    }

    /**
     * Spec 01 C2-INV-18: Issues monotonic-forward {@link OtcOrderType#MARCH_IN_ZONE} orders to Main-Body divisions
     * when marching in Fog of War (or holding main-body lanes against a lone scout picket), leaving light Scouting /
     * Screen / Carrier divisions free to run their specialized Opening tasks.
     */
    private static void assignApproachBattleZoneMarch(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            List<DivisionState> active,
            float now,
            float expires,
            Set<DivisionState> tasked) {
        if (myGroup == null || active == null || active.isEmpty()) return;
        boolean policyAllowsCap = myGroup.objectiveCapturePolicy
                != PermanentDivisionManager.ObjectiveCapturePolicy.DIRECT_ORDERS_ONLY;
        boolean hasUncapturedObj = false;
        if (policyAllowsCap && engine != null && engine.getObjectives() != null) {
            for (com.fs.starfarer.api.combat.BattleObjectiveAPI obj : engine.getObjectives()) {
                if (obj != null && obj.getOwner() != myGroup.side) {
                    hasUncapturedObj = true;
                    break;
                }
            }
        }
        for (int i = 0, n = active.size(); i < n; i++) {
            DivisionState d = active.get(i);
            if (d == null || tasked.contains(d)) continue;
            if (d.archetype == null
                    || d.archetype.isCarrierArchetype()
                    || d.archetype == DivisionArchetype.SERVICE_GROUP) {
                continue;
            }
            DivisionMissionType activeMis = DivisionCommanderAI.resolveActiveMission(d, now);
            if (activeMis == DivisionMissionType.SCREEN || activeMis == DivisionMissionType.RESERVE) {
                continue;
            }
            boolean isLightCapper = (d.archetype.isFrigateArchetype()
                    || d.archetype.isPhaseArchetype()
                    || d.archetype.isDestroyerArchetype());
            boolean activeContestCruiser = (myGroup.objectiveCapturePolicy
                    == PermanentDivisionManager.ObjectiveCapturePolicy.ACTIVE_CONTEST)
                    && d.archetype.isCruiserArchetype()
                    && d.isFastFlanker;
            if (activeMis == DivisionMissionType.SCOUTING && (isLightCapper || !hasUncapturedObj)) {
                continue;
            }
            if (hasUncapturedObj && policyAllowsCap
                    && (isLightCapper || activeContestCruiser)
                    && !OtcAI.isOrchestratedAdvanceActive(engine, myGroup, null)) {
                continue;
            }
            computeMonotonicZoneMarchStation(engine, myGroup, d, d.otcOrder.station);
            String zLabel = (d.assignedBattleZone != null) ? d.assignedBattleZone.warroomLabel : "CENTER ANVIL";
            d.otcOrder.set(OtcOrderType.MARCH_IN_ZONE, null, null, 0f, expires,
                    "OTC: advance in " + zLabel + " sector");
            d.otcOrder.hasStation = true;
            tasked.add(d);
        }
    }

    static void computeMonotonicZoneMarchStation(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            DivisionState d,
            Vector2f outStation) {
        if (d == null || outStation == null) return;
        DivisionCommanderAI.computeEchelonBlindAdvanceStation(engine, d, myGroup, outStation);
        if (d.centroid == null) return;
        float ax = (myGroup != null && myGroup.echelonFrameInitialized)
                ? myGroup.echelonAxisX
                : 0f;
        float ay = (myGroup != null && myGroup.echelonFrameInitialized)
                ? myGroup.echelonAxisY
                : OtcAI.getBattleGroupForwardDirY(myGroup);
        float px = ay;
        float py = -ax;
        float dx = outStation.x - d.centroid.x;
        float dy = outStation.y - d.centroid.y;
        float fwdLead = dx * ax + dy * ay;
        float iScale = Math.max(1.0f, CombatPhysicsProfile.getGlobalDivisionIntervalMult());
        float minFwdLead = 360f * iScale;
        if (fwdLead < minFwdLead) {
            float latDelta = dx * px + dy * py;
            float maxAbsX = (engine != null && engine.getMapWidth() > 0f) ? (engine.getMapWidth() * 0.40f) : 6200f;
            float maxAbsY = (engine != null && engine.getMapHeight() > 0f) ? (engine.getMapHeight() * 0.38f) : 5800f;
            float tx = d.centroid.x + ax * minFwdLead + px * latDelta;
            float ty = d.centroid.y + ay * minFwdLead + py * latDelta;
            outStation.set(
                    Math.max(-maxAbsX, Math.min(maxAbsX, tx)),
                    Math.max(-maxAbsY, Math.min(maxAbsY, ty)));
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Timed strikes
    // ---------------------------------------------------------------------------------------------

    private static void runStrikePlan(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            List<DivisionState> active,
            List<DivisionState> visibleEnemies,
            float now,
            float expires,
            Set<DivisionState> tasked) {

        StrikePlan plan = myGroup.strikePlan;

        if (plan != null) {
            // Target Lock Rule: Once the synchronized strike countdown begins, plan.target is locked — never hot-swap
            // mid-marshal to a different primaryThreatEnemyDivision across the map. An uncommitted countdown only
            // cancels if the target is lost/destroyed, the fleet enters a defensive emergency, or a significant enemy
            // force overmatches the strike sector.
            boolean allowSuicidalSurfaceCharge = OtcAI.isFullAssaultActive(engine, myGroup)
                    || myGroup.isPlayEnabled(PermanentDivisionManager.OtcPlay.MARTYRDOM);
            if (!plan.committed && !allowSuicidalSurfaceCharge) {
                boolean fleetEmergency = myGroup.currentPhase == BattlePhase.FIGHTING_RETIREMENT
                        || (myGroup.currentPhase == BattlePhase.REINFORCE_THE_LINE
                                && myGroup.crisisDivision != null
                                && myGroup.forceRatio < 0.82f);
                    if (fleetEmergency) {
                        if (plan.target != null) {
                            logOrder(engine, myGroup, "strike_abort", String.format(
                                    "Strike on \"%s\" cancelled (fleet defensive emergency).",
                                    plan.target.displayName), now);
                        }
                        endStrikePlan(myGroup, now);
                        myGroup.lastStrikePlanEndTime = now - STRIKE_COOLDOWN + 6f;
                        myGroup.activeMultiDivisionSetpiece = MultiDivisionSetpiece.NONE;
                        return;
                    }
                }
                // Cancel an uncommitted strike if a major enemy threat emerges out of FoW, our Main Effort battle line
                // comes under heavy superior pressure elsewhere, or an opening ad-hoc 'unassigned_' contact picket is
                // superseded by a heavier main-body threat. Never silently hot-swap targets mid-countdown.
                if (!plan.committed && plan.target != null) {
                    DivisionState prim = myGroup.primaryThreatEnemyDivision;
                    boolean primValidOther = prim != null
                            && prim != plan.target
                            && prim.isAbleCombatEffective()
                            && OtcAI.isDivisionVisibleToSide(engine, myGroup.side, prim);
                    boolean targetIsAdHocContact = plan.target.id != null
                            && (plan.target.id.startsWith("unassigned_")
                                    || plan.target.id.startsWith("indep_contacts_"));
                    if (targetIsAdHocContact && primValidOther) {
                        // Ad-hoc contact clusters are synthetic k-means buckets of divisionless ships that re-index as
                        // ships emerge from Fog of War; track the mob's primary cluster rather than resetting countdowns.
                        plan.target = prim;
                    } else {
                        boolean majorNewEnemyThreat = primValidOther
                                && prim.getLiveTsfPower() >= Math.max(34f, plan.target.getLiveTsfPower() * 1.85f);
                        DivisionState me = myGroup.mainEffortDivision;
                        boolean mainEffortHardPressedElsewhere = !allowSuicidalSurfaceCharge
                                && me != null
                                && me.isAbleCombatEffective()
                                && me.localEnemyStrength >= 18f
                                && me.localForceRatio < 0.85f
                                && (me.avgFluxLevel >= 0.34f || me.incomingInRangeFirepower >= 18f)
                                && me.targetEnemyDivision != plan.target;
                        if (majorNewEnemyThreat || mainEffortHardPressedElsewhere) {
                            String reason = mainEffortHardPressedElsewhere
                                    ? "main battle line under heavy enemy pressure"
                                    : ("major enemy threat \"" + prim.displayName + "\" sighted");
                            logOrder(engine, myGroup, "strike_abort", String.format(
                                    "Strike on \"%s\" cancelled (%s).",
                                    plan.target.displayName, reason), now);
                            endStrikePlan(myGroup, now);
                            myGroup.lastStrikePlanEndTime = now - STRIKE_COOLDOWN + 2.0f;
                            myGroup.activeMultiDivisionSetpiece = MultiDivisionSetpiece.NONE;
                            return;
                        }
                    }
                }
            boolean currentlyVis = plan.target != null && OtcAI.isDivisionVisibleToSide(engine, myGroup.side, plan.target);
            if (currentlyVis) {
                plan.lastTargetVisibleTime = now;
                Vector2f visPos = OtcAI.getVisibleCentroidForSide(engine, myGroup.side, plan.target);
                if (visPos != null) {
                    plan.updateSmoothedAnchor(visPos);
                }
            }
            if (!plan.committed
                    && !allowSuicidalSurfaceCharge
                    && currentlyVis
                    && plan.target != null
                    && plan.target.avgFluxLevel < 0.58f
                    && plan.target.avgHullLevel >= 0.55f
                    && !plan.target.isUnableDivision) {
                float rScaleChk = CombatPhysicsProfile.getWeaponRangeScale(engine);
                Vector2f tChkPos = plan.anchorInitialized
                        ? plan.anchorPos
                        : OtcAI.getVisibleCentroidForSide(engine, myGroup.side, plan.target);
                if (tChkPos != null) {
                    float hostileSurfaceTsfNearTarget = 0f;
                    if (visibleEnemies != null) {
                        for (int i = 0, n = visibleEnemies.size(); i < n; i++) {
                            DivisionState e = visibleEnemies.get(i);
                            if (e == null || !e.isCombatEffective() || e.archetype == DivisionArchetype.SERVICE_GROUP) continue;
                            if (e.archetype != null && e.archetype.isCarrierArchetype() && e != plan.target) continue;
                            Vector2f ePos = OtcAI.getVisibleCentroidForSide(engine, myGroup.side, e);
                            if (e == plan.target || (ePos != null && DivisionUiWidgets.distance(ePos, tChkPos) <= 2400f * rScaleChk)) {
                                hostileSurfaceTsfNearTarget += Math.max(0f, e.getLiveTsfPower());
                            }
                        }
                    }
                    float friendlySurfacePackageTsf = 0f;
                    for (int i = 0, n = active.size(); i < n; i++) {
                        DivisionState f = active.get(i);
                        if (f == null || !f.isCombatEffective() || f == myGroup.reserveDivision) continue;
                        if (f.archetype == DivisionArchetype.SERVICE_GROUP
                                || (f.archetype != null && f.archetype.isCarrierArchetype())) continue;
                        if (plan.participants.contains(f)
                                || DivisionUiWidgets.distance(f.centroid, tChkPos) <= 3600f * rScaleChk) {
                            friendlySurfacePackageTsf += Math.max(0f, f.getLiveTsfPower());
                        }
                    }
                    if (hostileSurfaceTsfNearTarget >= 20f
                            && friendlySurfacePackageTsf < hostileSurfaceTsfNearTarget * 0.58f) {
                        for (Iterator<DivisionState> it = plan.participants.iterator(); it.hasNext(); ) {
                            DivisionState s = it.next();
                            boolean safeStandoffStriker = DivisionCommanderAI.isCarrierStandoffPosture(s, now)
                                    || (s.archetype != null && (s.archetype.isCarrierArchetype() || s.archetype.isMissileArchetype()))
                                    || s.primaryMissileLoadoutRatio >= 0.55f;
                            if (!safeStandoffStriker) {
                                if (s.otcOrder.type == OtcOrderType.MARSHAL || s.otcOrder.type == OtcOrderType.EXECUTE_STRIKE) {
                                    s.otcOrder.clear();
                                }
                                it.remove();
                            }
                        }
                        if (plan.participants.isEmpty()) {
                            logOrder(engine, myGroup, "strike_abort", String.format(
                                    "Strike on \"%s\" cancelled (significant enemy threat near target).",
                                    plan.target.displayName), now);
                            endStrikePlan(myGroup, now);
                            myGroup.lastStrikePlanEndTime = now - STRIKE_COOLDOWN + 6f;
                            myGroup.activeMultiDivisionSetpiece = MultiDivisionSetpiece.NONE;
                            return;
                        }
                    }
                }
            }
            boolean hasCarrierParticipant = false;
            boolean hasSurfaceParticipant = false;
            int surfaceCountBeforePrune = 0;
            for (int i = 0, n = plan.participants.size(); i < n; i++) {
                DivisionState pre = plan.participants.get(i);
                if (pre != null && !(DivisionCommanderAI.isCarrierStandoffPosture(pre, now)
                        || (pre.archetype != null && pre.archetype.isCarrierArchetype()))) {
                    surfaceCountBeforePrune++;
                }
            }
            boolean lostSurfaceParticipant = false;
            float maxCarrierPackageWindow = 36f;
            boolean anyCarrierVoidstrikeAirborne = false;
            for (Iterator<DivisionState> it = plan.participants.iterator(); it.hasNext(); ) {
                DivisionState p = it.next();
                boolean isCarrierPart = DivisionCommanderAI.isCarrierStandoffPosture(p, now)
                        || (p.archetype != null && p.archetype.isCarrierArchetype());
                if (plan.committed && isCarrierPart && p.voidstrikeEgressActive) {
                    plan.carrierSortieCommitted = true;
                }
                boolean locallyAmbushedMidMarshal = !plan.committed
                        && !isCarrierPart
                        && !OtcAI.isFullAssaultActive(engine, myGroup)
                        && p.localEnemyStrength >= 16f
                        && p.localForceRatio < 0.55f
                        && p.avgFluxLevel >= 0.48f;
                // Spec 01 C2-INV-21: a marshalling striker drawn into a fight away from the target declines MARSHAL
                // (shared predicate); drop it from the package rather than counting on it at Execute.
                Vector2f marshalRef = plan.anchorInitialized
                        ? plan.anchorPos
                        : (plan.target != null ? plan.target.centroid : null);
                DivisionState separateFight = (!plan.committed && !isCarrierPart && marshalRef != null
                        && DivisionCommanderAI.isEngagedForStrikeMarshal(p)
                        && !isInStrikeGunEnvelope(engine, p, marshalRef))
                        ? findSeparateFightForStriker(engine, myGroup, p, plan.target, marshalRef, visibleEnemies)
                        : null;
                if (separateFight != null) {
                    if (p.otcOrder.type == OtcOrderType.MARSHAL) {
                        p.otcOrder.clear();
                    }
                    logOrder(engine, myGroup, "strike_detach:" + p.id, String.format(
                            "\"%s\" drops out of the strike on \"%s\" (engaged with \"%s\").",
                            p.displayName, plan.target != null ? plan.target.displayName : "?", separateFight.displayName), now);
                    it.remove();
                    continue;
                }
                if (!p.isAbleCombatEffective()
                        || p.currentIntent.isWithdrawalOrBreakout()
                        || locallyAmbushedMidMarshal
                        || (plan.committed && isCarrierPart && p.voidstrikeEgressActive)) {
                    if (p.otcOrder.type == OtcOrderType.MARSHAL || p.otcOrder.type == OtcOrderType.EXECUTE_STRIKE) {
                        p.otcOrder.clear();
                    }
                    if (!isCarrierPart) {
                        lostSurfaceParticipant = true;
                    }
                    it.remove();
                } else if (isCarrierPart) {
                    hasCarrierParticipant = true;
                    float pkgWin = p.lastVoidstrikeApproachTimeoutSec + p.lastVoidstrikePassTimeoutSec;
                    if (pkgWin > maxCarrierPackageWindow) {
                        maxCarrierPackageWindow = pkgWin;
                    }
                    if (!p.voidstrikeEgressActive
                            && (p.voidstrikeStage == 2 || p.activeVoidstrikeSortieNumber > 0)) {
                        anyCarrierVoidstrikeAirborne = true;
                        if (plan.committed) {
                            plan.carrierSortieCommitted = true;
                        }
                    }
                } else {
                    hasSurfaceParticipant = true;
                }
            }
            // Dynamic Setpiece Anvil Handoff: if a fixing/surface division withdrew or broke out mid-setpiece while
            // other strike divisions are already marshaling or executing on a live target, hand off the Anvil role to
            // a healthy nearby battle-line/cruiser division within 1,650u before letting the coordinated strike collapse!
            if (lostSurfaceParticipant
                    && plan.target != null
                    && plan.target.isAbleCombatEffective()
                    && !plan.participants.isEmpty()) {
                DivisionState replacementAnvil = findReplacementStrikeAnvil(engine, myGroup, active, plan, tasked);
                if (replacementAnvil != null) {
                    plan.participants.add(replacementAnvil);
                    plan.participantSetpieces.put(replacementAnvil.id, DivisionSetpieceAttack.WALL_SALVO_PASS);
                    plan.participantFormations.put(replacementAnvil.id, DivisionFormation.LINE_ABREAST);
                    Vector2f tPos = OtcAI.getVisibleCentroidForSide(engine, myGroup.side, plan.target);
                    if (tPos != null && replacementAnvil.centroid != null) {
                        float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
                        float rdx = replacementAnvil.centroid.x - tPos.x;
                        float rdy = replacementAnvil.centroid.y - tPos.y;
                        float rlen = (float) Math.sqrt(rdx * rdx + rdy * rdy);
                        float hold = Math.max(850f * rScale, Math.min(1250f * rScale, replacementAnvil.standoffRange));
                        if (rlen > 1f) {
                            plan.marshalOffsets.put(replacementAnvil.id, new Vector2f((rdx / rlen) * hold, (rdy / rlen) * hold));
                        }
                    }
                    hasSurfaceParticipant = true;
                } else if (surfaceCountBeforePrune >= 2 && plan.participants.size() == 1 && hasSurfaceParticipant) {
                    // Graceful Setpiece Downgrade: if a multi-division surface setpiece loses its fixing partner with no
                    // replacement Anvil available, convert the lone surviving hammer cleanly into FLANK/SKIRMISH rather
                    // than stranding it on a solo head-on charge or nulling its order!
                    // Spec 01 C2-INV-34: Under COMMAND_BY_NEGATION (!isBinding()), downgrade to advisory ENGAGE_ASSIGNED
                    // rather than issuing a binding TACTICAL_RETREAT or FLANK order.
                    DivisionState loneHammer = plan.participants.get(0);
                    OtcOrderType fallbackOrder;
                    if (myGroup.authority != null && !myGroup.authority.isBinding()) {
                        fallbackOrder = OtcOrderType.ENGAGE_ASSIGNED;
                    } else {
                        fallbackOrder = (loneHammer.localForceRatio < 0.72f)
                                ? OtcOrderType.TACTICAL_RETREAT
                                : OtcOrderType.FLANK;
                    }
                    loneHammer.otcOrder.set(fallbackOrder, plan.target, null, 0f, expires,
                            "OTC: setpiece partner withdrew, transition to " + fallbackOrder.name().toLowerCase() + " on \"" + plan.target.displayName + "\"");
                    loneHammer.otcOrder.orderedSetpieceAttack = DivisionSetpieceAttack.NONE;
                    tasked.add(loneHammer);
                    myGroup.strikePlan = null;
                    myGroup.lastStrikePlanEndTime = now;
                    myGroup.activeMultiDivisionSetpiece = MultiDivisionSetpiece.NONE;
                    return;
                }
            }
            float visGrace = hasCarrierParticipant ? 20.0f : 6.5f;
            boolean targetValid = plan.target != null && plan.target.isAbleCombatEffective()
                    && (currentlyVis || (now - plan.lastTargetVisibleTime) <= visGrace || (plan.committed && anyCarrierVoidstrikeAirborne));
            float effStrikeWindow = hasCarrierParticipant
                    ? (plan.carrierSortieCommitted ? maxCarrierPackageWindow : Math.max(STRIKE_WINDOW, 22f))
                    : STRIKE_WINDOW;
            boolean carrierPassFinished = plan.committed
                    && hasCarrierParticipant
                    && plan.carrierSortieCommitted
                    && !anyCarrierVoidstrikeAirborne
                    && (!hasSurfaceParticipant || (now - plan.commitTime) > STRIKE_WINDOW);
            if (!targetValid || plan.participants.isEmpty() || carrierPassFinished) {
                if (!plan.committed && plan.target != null) {
                    logOrder(engine, myGroup, "strike_abort", String.format(
                            "Strike on \"%s\" cancelled (%s).",
                            plan.target.displayName,
                            targetValid ? "no strike divisions left" : "contact lost"), now);
                }
                endStrikePlan(myGroup, now);
                plan = null;
            } else if (plan.committed && now - plan.commitTime > effStrikeWindow) {
                endStrikePlan(myGroup, now);
                plan = null;
            } else if (!plan.committed && (now >= plan.strikeTime || allMarshalled(engine, myGroup, plan))) {
                // Spec 01 C2-INV-21: the deadline alone never sends a scattered package in piecemeal. At the go signal
                // the strike goes in only with at least half of its surface divisions in position or still on time for the
                // planned impact; else it is called off.
                countSurfaceParticipantsInPositionInto(engine, myGroup, plan, active, visibleEnemies, now, SCRATCH_STRIKE_POS_COUNTS);
                int inPosCnt = SCRATCH_STRIKE_POS_COUNTS[0];
                int totalSurfCnt = SCRATCH_STRIKE_POS_COUNTS[1];
                boolean quorum = totalSurfCnt == 0 || inPosCnt * 2 >= totalSurfCnt;
                if (!quorum && !allMarshalled(engine, myGroup, plan)) {
                    logOrder(engine, myGroup, "strike_abort", String.format(
                            "Strike on \"%s\" cancelled (only %d of %d strike divisions on time).",
                            plan.target.displayName, inPosCnt, totalSurfCnt), now);
                    endStrikePlan(myGroup, now);
                    myGroup.lastStrikePlanEndTime = now - STRIKE_COOLDOWN + 12f;
                    myGroup.activeMultiDivisionSetpiece = MultiDivisionSetpiece.NONE;
                    return;
                }
                plan.committed = true;
                plan.commitTime = now;
                if (anyCarrierVoidstrikeAirborne) {
                    plan.carrierSortieCommitted = true;
                }
                plan.focusShip = pickStrikeFocusShip(engine, myGroup.side, plan.target);
                logOrder(engine, myGroup, "strike_commit", String.format(
                        "Execute: %d division(s) strike \"%s\" together (%d of %d on time)%s.",
                        plan.participants.size(),
                        plan.target.displayName,
                        inPosCnt, totalSurfCnt,
                        plan.focusShip != null ? " (focus " + plan.focusShip.getName() + ")" : ""), now);
            }
        }

        if (plan == null && (now - myGroup.lastStrikePlanEndTime) >= STRIKE_COOLDOWN) {
            plan = tryCreateStrikePlan(engine, myGroup, active, visibleEnemies, now);
            myGroup.strikePlan = plan;
        }
        if (plan == null) {
            myGroup.activeMultiDivisionSetpiece = MultiDivisionSetpiece.NONE;
            return;
        }
        myGroup.activeMultiDivisionSetpiece = plan.setpieceType != null
                ? plan.setpieceType
                : MultiDivisionSetpiece.CONVERGENCE_KILL_BOX;

        Vector2f rawTargetPos = OtcAI.getVisibleCentroidForSide(engine, myGroup.side, plan.target);
        if (rawTargetPos != null) {
            plan.updateSmoothedAnchor(rawTargetPos);
        }
        Vector2f targetPos = rawTargetPos != null
                ? rawTargetPos
                : (plan.anchorInitialized ? plan.anchorPos : plan.target.centroid);
        String spLabel = (plan.setpieceType != null && plan.setpieceType != MultiDivisionSetpiece.NONE)
                ? " [" + plan.setpieceType.shortName + "]"
                : "";
        for (DivisionState p : plan.participants) {
            Vector2f offset = plan.marshalOffsets.get(p.id);
            OtcOrderType type = plan.committed ? OtcOrderType.EXECUTE_STRIKE : OtcOrderType.MARSHAL;
            DivisionSetpieceAttack pSetpiece = plan.participantSetpieces.get(p.id);
            DivisionFormation pForm = plan.participantFormations.get(p.id);
            String why = plan.committed
                    ? "OTC: execute" + spLabel + ", strike \"" + plan.target.displayName + "\""
                    : String.format("OTC: marshal%s, strike in %.0fs", spLabel, Math.max(0f, plan.strikeTime - now));
            p.otcOrder.set(type, plan.target, null, 0f, expires, why);
            p.otcOrder.orderedSetpieceAttack = pSetpiece;
            if (myGroup.authority.allowsPositioning()) {
                if (pForm != null) {
                    p.otcOrder.orderedFormation = pForm;
                } else if (plan.committed) {
                    DivisionMissionType pMis = DivisionCommanderAI.resolveActiveMission(p, now);
                    p.otcOrder.orderedFormation = (pMis == DivisionMissionType.TOT_ALPHA_STRIKE || !p.hasMissileStrikeCapability)
                            ? DivisionFormation.FORWARD_WEDGE
                            : DivisionFormation.REVERSE_SEMICIRCLE;
                } else {
                    p.otcOrder.orderedFormation = DivisionFormation.LINE_ABREAST;
                }
            }
            if (offset != null && targetPos != null) {
                    p.otcOrder.hasStation = true;
                    p.otcOrder.station.set(targetPos.x + offset.x, targetPos.y + offset.y);
                } else {
                p.otcOrder.hasStation = false;
            }
            tasked.add(p);
        }
    }

    private static DivisionState findReplacementStrikeAnvil(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            List<DivisionState> active,
            StrikePlan plan,
            Set<DivisionState> tasked) {
        if (myGroup == null || active == null || plan == null || plan.target == null) return null;
        Vector2f tPos = OtcAI.getVisibleCentroidForSide(engine, myGroup.side, plan.target);
        if (tPos == null) tPos = plan.target.centroid;
        if (tPos == null) return null;

        DivisionState best = null;
        float bestScore = -Float.MAX_VALUE;
        for (int i = 0, n = active.size(); i < n; i++) {
            DivisionState cand = active.get(i);
            if (cand == null || !cand.isAbleCombatEffective() || tasked.contains(cand)) continue;
            if (plan.participants.contains(cand)) continue;
            if (cand.currentIntent.isWithdrawalOrBreakout()
                    || cand.underDirectObjectiveOrder
                    || cand.underDirectWaypointOrder) continue;
            if (cand.archetype == null
                    || cand.archetype.isCarrierArchetype()
                    || cand.archetype.isMissileArchetype()
                    || cand.archetype.isPhaseArchetype()
                    || cand.archetype.isFrigateArchetype()
                    || cand.archetype == DivisionArchetype.SERVICE_GROUP) {
                continue;
            }
            if (cand.avgFluxLevel >= 0.68f || cand.effectiveHpRatio < 0.45f) continue;
            float candAnvil = cand.anvilDurability > 100f ? cand.anvilDurability : cand.totalEffectiveHp;
            if (candAnvil < 36000f) continue;
            float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
            float dist = DivisionUiWidgets.distance(cand.centroid, tPos);
            if (dist > 1750f * rScale) continue;

            // Score by absolute physical Anvil Durability (armor DR + shield/hull sustain), not % EHP or hull-size enum!
            float anvilScore = Math.min(950f, candAnvil * 0.0055f);
            float score = -(dist / rScale) + (1f - cand.avgFluxLevel) * 420f + anvilScore;
            if (cand.isDurableLineAnvil()) score += 220f;
            if (cand.mainMission == DivisionMissionType.STANDOFF_ENGAGEMENT) score -= 350f;
            if (score > bestScore) {
                bestScore = score;
                best = cand;
            }
        }
        return best;
    }

    private static StrikePlan tryCreateStrikePlan(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            List<DivisionState> active,
            List<DivisionState> visibleEnemies,
            float now) {

        DivisionState target = myGroup.primaryThreatEnemyDivision;
        if (target == null || !target.isCombatEffective()
                || target.archetype == DivisionArchetype.SERVICE_GROUP
                || target.isUnableDivision
                || OtcAI.isEndgameMopUpActive(engine, myGroup, null, now)
                || !OtcAI.isDivisionVisibleToSide(engine, myGroup.side, target)) {
            return null;
        }
        boolean holdCarriersForMainBody = DivisionCommanderAI.isPrematureOpeningScoutStrikeTarget(
                engine, myGroup, visibleEnemies, target, now);
        // Spec 01 C2-INV-18: Never draft the fleet's surface Cruisers/Destroyers into a multi-division [KillBox] / Setpiece
        // MARSHAL -> EXECUTE_STRIKE against an opening light vanguard picket while the enemy main body is still in Fog of War!
        if (holdCarriersForMainBody && !myGroup.mainBodyContactDeveloped) {
            return null;
        }
        Vector2f targetPos = OtcAI.getVisibleCentroidForSide(engine, myGroup.side, target);

        List<DivisionState> strikers = new ArrayList<>();
        int totalAlphaCarrierDivsInReach = 0;
        boolean sisterAlphaCarrierBusyOrRecovering = false;
        for (DivisionState d : active) {
            if (d == myGroup.mainEffortDivision || d == myGroup.reserveDivision || d == myGroup.reinforcingDivision) continue;
            if (holdCarriersForMainBody
                    && (DivisionCommanderAI.isCarrierStandoffPosture(d, now)
                    || (d.archetype != null && d.archetype.isCarrierArchetype()))) {
                continue;
            }
            float effStrikeMax = getEffectiveStrikeMaxRange(engine);
            float rScalePass1 = CombatPhysicsProfile.getWeaponRangeScale(engine);
            if (DivisionCommanderAI.hasDivisionStrikeCraftCapability(d)
                    && DivisionCommanderAI.resolveActiveStrikeCraftMission(d, now) == StrikeCraftMissionType.ALPHA_STRIKE
                    && d.avgFluxLevel < 0.60f
                    && DivisionUiWidgets.distance(d.centroid, targetPos) <= effStrikeMax) {
                totalAlphaCarrierDivsInReach++;
                if (d.voidstrikeEgressActive || d.voidstrikeStage == 2 || d.activeVoidstrikeSortieNumber > 0) {
                    sisterAlphaCarrierBusyOrRecovering = true;
                }
            }
            if (!isStrikeCandidate(d, myGroup, now)) continue;
            // Spec 01 C2-INV-25: Carrier Voidstrike wings reach `effStrikeMax` (6500..9000u), whereas short-range
            // (< 850u direct gun envelope) surface strike frigates/destroyers are capped at 4000u tactical maneuver
            // reach so 70 su/s Strike Frigates are never drafted 4400..7600u across the map; separate-fight trimming
            // is enforced uniformly at `!concentrateFireNow` (`!inPlace && isEngagedAwayFromStrikeTarget`).
            boolean isCarrierCand = DivisionCommanderAI.isCarrierStandoffPosture(d, now)
                    || (d.archetype != null && d.archetype.isCarrierArchetype());
            boolean isTrueMissileCand = !isCarrierCand
                    && ((d.archetype != null && d.archetype.isMissileArchetype())
                    || d.primaryMissileLoadoutRatio >= 0.55f);
            boolean isShortRangeSurfaceCand = !isCarrierCand
                    && !isTrueMissileCand
                    && d.avgEngageRange < 850f * rScalePass1;
            float candMaxReach = isShortRangeSurfaceCand
                    ? Math.min(effStrikeMax, 4000f * rScalePass1)
                    : effStrikeMax;
            if (DivisionUiWidgets.distance(d.centroid, targetPos) > candMaxReach) continue;
            strikers.add(d);
        }
        // Keep multi-division Alpha Strike air wings unified: if another ALPHA_STRIKE carrier division is currently
        // finishing egress recovery or already airborne on a Voidstrike, do not draft a lone carrier division into a
        // separate MARSHAL hold that splits a 22-squadron strike package into two half-strength 10-squadron waves!
        if (totalAlphaCarrierDivsInReach >= 2 && sisterAlphaCarrierBusyOrRecovering) {
            for (Iterator<DivisionState> it = strikers.iterator(); it.hasNext(); ) {
                DivisionState s = it.next();
                if (DivisionCommanderAI.isCarrierStandoffPosture(s, now)) {
                    it.remove();
                }
            }
        }
        float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        boolean mainEffortCanFix = canMainEffortFixStrikeTarget(myGroup.mainEffortDivision, target, targetPos, rScale);

        // Scope Item 2 & C2-INV-21: If Multi-Division Setpiece Doctrine is enabled (including AUTO_DOCTRINAL once
        // main-body contact has developed) and our Main Effort can fix the target, allow nearby unengaged / on-target
        // maneuver divisions to augment a sub-quorum strike package (< 2 strikers), ranked by corridor-adjusted ETA
        // so gun-focused fleets execute real setpieces without drafting congested rear divisions across the map.
        MultiDivisionSetpiece docSp = myGroup.multiDivisionSetpieceDoctrine != null
                ? myGroup.multiDivisionSetpieceDoctrine
                : MultiDivisionSetpiece.AUTO_DOCTRINAL;
        boolean explicitSetpieceDoctrine = docSp != MultiDivisionSetpiece.NONE
                && docSp != MultiDivisionSetpiece.AUTO_DOCTRINAL;
        boolean targetSoftenedForGunSetpiece = target.avgFluxLevel >= 0.48f
                || target.avgHullLevel < 0.72f
                || (now >= 55f && target.isWeakPoint && target.crossfireCordonIndex < 0.24f);
        // Spec 01 C2-INV-34: Allow Convergence OTC (AUTO_DOCTRINAL) to trigger CONVERGENCE_KILL_BOX / doctrinal
        // gun setpieces once main-body contact has developed and the target is softened, still governed by all
        // C2-INV-12 overmatch, corridor, and large-fleet safety gates below.
        boolean autoManeuverSetpieceEligible = docSp == MultiDivisionSetpiece.AUTO_DOCTRINAL
                && myGroup.mainBodyContactDeveloped
                && targetSoftenedForGunSetpiece;
        if (strikers.size() < 2
                && (explicitSetpieceDoctrine || autoManeuverSetpieceEligible)
                && active.size() >= 2
                && mainEffortCanFix
                && targetPos != null) {
            float maxManeuverReach = (explicitSetpieceDoctrine ? 3400f : 2750f) * rScale;
            List<DivisionState> manCands = null;
            for (DivisionState d : active) {
                if (d == myGroup.mainEffortDivision || d == myGroup.reserveDivision || d == myGroup.reinforcingDivision) continue;
                if (strikers.contains(d)) continue;
                if (d.archetype == DivisionArchetype.SERVICE_GROUP || !d.detachedStragglerIds.isEmpty()) continue;
                if (!explicitSetpieceDoctrine) {
                    if (d.archetype == DivisionArchetype.BATTLESHIP_DIVISION || d.isDurableLineAnvil()) continue;
                    if (d.lineStation == PermanentDivisionManager.LineStation.REAR || d.hasRouteWaypoint) continue;
                    if (d.otcOrder != null && d.otcOrder.isActive(now)
                            && d.otcOrder.type == OtcOrderType.FLANK
                            && target.avgFluxLevel < 0.56f) {
                        continue;
                    }
                    if (DivisionCommanderAI.isCarrierStandoffPosture(d, now)
                            || (d.archetype != null && d.archetype.isCarrierArchetype())) {
                        continue;
                    }
                }
                DivisionMissionType dMis = DivisionCommanderAI.resolveActiveMission(d, now);
                StrikeCraftMissionType dScMis = DivisionCommanderAI.resolveActiveStrikeCraftMission(d, now);
                if (dMis == DivisionMissionType.COMBAT_SPACE_PATROL
                        || dMis == DivisionMissionType.SPACE_SUPERIORITY
                        || dMis == DivisionMissionType.SCREEN
                        || dMis == DivisionMissionType.RESERVE) continue;
                if (!explicitSetpieceDoctrine
                        && (dMis == DivisionMissionType.SCOUTING
                                || dMis == DivisionMissionType.STANDOFF_ENGAGEMENT)) {
                    continue;
                }
                if (DivisionCommanderAI.isCarrierStandoffPosture(d, now)) {
                    if (dScMis != StrikeCraftMissionType.ALPHA_STRIKE) continue;
                    if (d.voidstrikeEgressActive || d.voidstrikeStage == 2 || d.activeVoidstrikeSortieNumber > 0) continue;
                }
                if (d.currentIntent == DivisionIntentType.HAUL_OUT_TO_VENT
                        || d.currentIntent == DivisionIntentType.BREAK_OFF_AND_RETIRE
                        || d.currentIntent.isWithdrawalOrBreakout()) continue;
                float maxFlux = explicitSetpieceDoctrine ? 0.48f : 0.45f;
                float minEhp = explicitSetpieceDoctrine ? 0.55f : 0.58f;
                if (d.avgFluxLevel >= maxFlux || d.effectiveHpRatio < minEhp) continue;
                // Spec 01 C2-INV-32 (P4): In large-fleet general engagements (>= 10 divisions, >= 4 already in contact),
                // never pull actively firing surface gun divisions back out of gun range into a 2,200u marshal hold!
                boolean largeFleetEngaged = (active.size() >= 10 && myGroup.engagedDivisionCount >= 4);
                boolean isCarrierOrMissile = DivisionCommanderAI.isCarrierStandoffPosture(d, now)
                        || (d.archetype != null && (d.archetype.isCarrierArchetype() || d.archetype.isMissileArchetype()))
                        || d.primaryMissileLoadoutRatio >= 0.55f;
                if (largeFleetEngaged && !explicitSetpieceDoctrine && !isCarrierOrMissile
                        && (d.effectiveEngagementLevel >= 0.25f || d.zoneBearingMemberCount >= 1)) {
                    continue;
                }
                if (DivisionUiWidgets.distance(d.centroid, targetPos) > maxManeuverReach) continue;
                if (!isInStrikeGunEnvelope(engine, d, targetPos)
                        && isEngagedAwayFromStrikeTarget(engine, myGroup, d, target, targetPos, visibleEnemies)) {
                    continue;
                }
                if (manCands == null) manCands = new ArrayList<>(4);
                manCands.add(d);
            }
            if (manCands != null && !manCands.isEmpty()) {
                if (manCands.size() > 1) {
                    java.util.Collections.sort(manCands, (a, b) -> Float.compare(
                            estimateStrikeEtaSec(engine, myGroup, a, target, targetPos.x, targetPos.y, rScale, active, visibleEnemies),
                            estimateStrikeEtaSec(engine, myGroup, b, target, targetPos.x, targetPos.y, rScale, active, visibleEnemies)));
                }
                int maxAdd = explicitSetpieceDoctrine ? manCands.size() : Math.min(manCands.size(), Math.max(1, 3 - strikers.size()));
                for (int mi = 0; mi < maxAdd; mi++) {
                    strikers.add(manCands.get(mi));
                }
            }
        }
        // C2-INV-12: Prevent Convergence Kill-Box / Setpiece strikes from drafting short-range surface gun divisions
        // into a suicidal bow-on dive against an unbroken, heavily superior enemy battle line (> 2.08x local surface TSF).
        // Carrier Voidstrike wings and standoff missile divisions remain eligible to strike from safe standoff.
        boolean targetHealthyAndUnbroken = target.avgFluxLevel < 0.58f
                && target.avgHullLevel >= 0.55f
                && !target.isUnableDivision;
        boolean allowSuicidalSurfaceCharge = OtcAI.isFullAssaultActive(engine, myGroup)
                || myGroup.isPlayEnabled(PermanentDivisionManager.OtcPlay.MARTYRDOM);
        if (targetHealthyAndUnbroken && !allowSuicidalSurfaceCharge && !strikers.isEmpty()) {
            float hostileSurfaceTsfNearTarget = 0f;
            if (visibleEnemies != null) {
                for (int i = 0, n = visibleEnemies.size(); i < n; i++) {
                    DivisionState e = visibleEnemies.get(i);
                    if (e == null || !e.isCombatEffective() || e.archetype == DivisionArchetype.SERVICE_GROUP) continue;
                    if (e.archetype != null && e.archetype.isCarrierArchetype() && e != target) continue;
                    Vector2f ePos = OtcAI.getVisibleCentroidForSide(engine, myGroup.side, e);
                    if (e == target || (ePos != null && DivisionUiWidgets.distance(ePos, targetPos) <= 2400f * rScale)) {
                        hostileSurfaceTsfNearTarget += Math.max(0f, e.getLiveTsfPower());
                    }
                }
            }
            if (hostileSurfaceTsfNearTarget <= 0f) {
                hostileSurfaceTsfNearTarget = Math.max(0f, target.getLiveTsfPower());
            }
            float friendlySurfacePackageTsf = 0f;
            for (int i = 0, n = active.size(); i < n; i++) {
                DivisionState f = active.get(i);
                if (f == null || !f.isCombatEffective() || f == myGroup.reserveDivision) continue;
                if (f.archetype == DivisionArchetype.SERVICE_GROUP
                        || (f.archetype != null && f.archetype.isCarrierArchetype())) continue;
                if (DivisionUiWidgets.distance(f.centroid, targetPos) <= 3600f * rScale) {
                    friendlySurfacePackageTsf += Math.max(0f, f.getLiveTsfPower());
                }
            }
            if (hostileSurfaceTsfNearTarget >= 16f
                    && friendlySurfacePackageTsf < hostileSurfaceTsfNearTarget * 0.78f) {
                for (Iterator<DivisionState> it = strikers.iterator(); it.hasNext(); ) {
                    DivisionState s = it.next();
                    boolean safeStandoffStriker = DivisionCommanderAI.isCarrierStandoffPosture(s, now)
                            || (s.archetype != null && (s.archetype.isCarrierArchetype() || s.archetype.isMissileArchetype()))
                            || s.primaryMissileLoadoutRatio >= 0.55f;
                    if (!safeStandoffStriker) {
                        it.remove();
                    }
                }
            }
        }
        if (strikers.isEmpty() || (strikers.size() < 2 && !mainEffortCanFix)) {
            return null;
        }
        // Prevent 1-division surface gun "Setpiece" spam when the sole striker is already engaged in gun range:
        // a fleet-level Setpiece with 1 striker requires either an air/missile/ToT alpha package or >= 5s staging
        // travel so OTC never logs a fake 8s marshal followed +2ms later by immediate execution.
        if (strikers.size() == 1) {
            DivisionState sole = strikers.get(0);
            boolean lightFrigatePack = sole.archetype == DivisionArchetype.FRIGATE_DIVISION
                    || sole.archetype == DivisionArchetype.STRIKE_FRIGATE_DIVISION
                    || sole.archetype == DivisionArchetype.MISSILE_FRIGATE_DIVISION;
            boolean isCarrierOrTorpAlpha = DivisionCommanderAI.isCarrierStandoffPosture(sole, now)
                    || DivisionCommanderAI.resolveActiveMission(sole, now) == DivisionMissionType.TOT_ALPHA_STRIKE
                    || (sole.archetype != null && sole.archetype.isMissileArchetype());
            if (lightFrigatePack
                    && sole.getLiveTsfPower() < 20f
                    && !DivisionCommanderAI.hasDivisionStrikeCraftCapability(sole)
                    && DivisionCommanderAI.resolveActiveMission(sole, now) != DivisionMissionType.TOT_ALPHA_STRIKE) {
                return null;
            }
            if (!isCarrierOrTorpAlpha
                    && (sole.inRangeFirepowerScore > 0f
                    || DivisionUiWidgets.distance(sole.centroid, targetPos) <= Math.max(1050f * rScale, sole.avgEngageRange * 1.06f))) {
                return null;
            }
        }

        MultiDivisionSetpiece chosenSetpiece = docSp;
        if (chosenSetpiece == MultiDivisionSetpiece.AUTO_DOCTRINAL) {
            boolean anyCarrierStriker = false;
            int flankCapable = 0;
            for (DivisionState s : strikers) {
                if (s.archetype != null && s.archetype.isCarrierArchetype()) anyCarrierStriker = true;
                if (s.isFastFlanker || (s.archetype != null && s.archetype.isFastStrikeArchetype())) flankCapable++;
            }
            if (BattlefieldFirepowerEvaluator.isDivisionUnderConvergence(myGroup, null) || anyCarrierStriker) {
                chosenSetpiece = MultiDivisionSetpiece.CONVERGENCE_KILL_BOX;
            } else if (flankCapable >= 2) {
                chosenSetpiece = MultiDivisionSetpiece.CANNAAE_DOUBLE_ENVELOPMENT;
            } else if (mainEffortCanFix && flankCapable >= 1) {
                chosenSetpiece = MultiDivisionSetpiece.HAMMER_AND_ANVIL;
            } else if (target.isStrongpoint) {
                chosenSetpiece = MultiDivisionSetpiece.ECHELONED_WAVE_BREACH;
            } else {
                chosenSetpiece = MultiDivisionSetpiece.CROSSING_THE_T_COLUMN;
            }
        }

        StrikePlan plan = new StrikePlan();
        plan.target = target;
        plan.setpieceType = chosenSetpiece;
        plan.createdTime = now;
        plan.lastTargetVisibleTime = now;
        if (targetPos != null) {
            plan.anchorPos.set(targetPos);
            plan.anchorInitialized = true;
        }
        float maxEta = 0f;
        float[] strikerEtas = new float[strikers.size()];

        // Compute front axis from target toward our fleet. Spec 01 C2-INV-21: use the battle-line echelon anchor, which
        // stays on our side of the enemy, so a wrapped fleet centroid cannot flip the marshal geometry.
        Vector2f frontRef = myGroup.echelonFrameInitialized ? myGroup.echelonAnchor : myGroup.fleetCentroid;
        float fdx = frontRef.x - targetPos.x;
        float fdy = frontRef.y - targetPos.y;
        float flen = (float) Math.sqrt(fdx * fdx + fdy * fdy);
        if (flen < 1f) {
            fdx = 0f;
            fdy = (myGroup.side == 0) ? -1f : 1f;
            flen = 1f;
        }
        fdx /= flen;
        fdy /= flen;
        float fperpX = -fdy;
        float fperpY = fdx;

        // Spec 01 C2-INV-21: sort strikers port-to-starboard along fperp for Cannae double-envelopment so wing
        // assignments follow real spatial order instead of arbitrary division creation order (zero X-crossing).
        if (chosenSetpiece == MultiDivisionSetpiece.CANNAAE_DOUBLE_ENVELOPMENT
                && strikers.size() >= 2
                && targetPos != null) {
            final float sortPerpX = fperpX;
            final float sortPerpY = fperpY;
            final float sortTx = targetPos.x;
            final float sortTy = targetPos.y;
            java.util.Collections.sort(strikers, (a, b) -> {
                float la = (a != null && a.centroid != null) ? ((a.centroid.x - sortTx) * sortPerpX + (a.centroid.y - sortTy) * sortPerpY) : 0f;
                float lb = (b != null && b.centroid != null) ? ((b.centroid.x - sortTx) * sortPerpX + (b.centroid.y - sortTy) * sortPerpY) : 0f;
                return Float.compare(la, lb);
            });
        }
        int cannaeNegAssigned = 0;
        int cannaePosAssigned = 0;

        for (int idx = 0; idx < strikers.size(); idx++) {
            DivisionState d = strikers.get(idx);
            float dx = d.centroid.x - targetPos.x;
            float dy = d.centroid.y - targetPos.y;
            float len = (float) Math.sqrt(dx * dx + dy * dy);
            if (len < 1f) {
                dx = fdx;
                dy = fdy;
                len = 1f;
            }
            boolean missileStandoffMarshal = (d.archetype != null && d.archetype.isMissileArchetype())
                    || d.primaryMissileLoadoutRatio >= 0.55f;
            float mScale = CombatPhysicsProfile.getMissileRangeScale(engine);
            float marshalDist = d.archetype.isCarrierArchetype()
                    ? Math.max(2000f * rScale, d.standoffRange)
                    : (missileStandoffMarshal
                    ? Math.max(1250f * mScale, Math.min(1650f * mScale, Math.max(d.standoffRange, d.avgEngageRange) * 1.05f))
                    : (DivisionCommanderAI.resolveActiveMission(d, now) == DivisionMissionType.TOT_ALPHA_STRIKE
                    ? Math.min(1150f * rScale, Math.max(800f * rScale, d.avgEngageRange * 1.05f))
                    : Math.max(850f * rScale, Math.min(1250f * rScale, d.avgEngageRange > 100f ? d.avgEngageRange * 1.05f : d.standoffRange))));

            DivisionSetpieceAttack spAtk = DivisionSetpieceAttack.WALL_SALVO_PASS;
            DivisionFormation spForm = DivisionFormation.LINE_ABREAST;
            Vector2f offset;

            if (d.archetype.isCarrierArchetype()) {
                spAtk = DivisionSetpieceAttack.NONE;
                spForm = d.doctrinalFormation != null ? d.doctrinalFormation : DivisionFormation.PROTECTIVE_CIRCLE;
                Vector2f cStation = new Vector2f();
                OtcAI.computeMainBodyCarrierStation(engine, d, myGroup, target, cStation);
                offset = new Vector2f(cStation.x - targetPos.x, cStation.y - targetPos.y);
            } else {
                switch (chosenSetpiece) {
                    case HAMMER_AND_ANVIL: {
                        boolean missileWing = d.hasMissileStrikeCapability && d.usableStrikeAmmoCount > 0;
                        spAtk = missileWing
                                ? DivisionSetpieceAttack.WALL_SALVO_PASS
                                : (d.getAliveMembers().size() >= 3 ? DivisionSetpieceAttack.HORNS_OF_THE_BULL : DivisionSetpieceAttack.LANCE_CHARGE);
                        spForm = missileWing
                                ? DivisionFormation.LINE_ABREAST
                                : DivisionFormation.FORWARD_WEDGE;
                        float side = ((d.centroid.x - targetPos.x) * fperpX + (d.centroid.y - targetPos.y) * fperpY) >= 0f ? 1f : -1f;
                        float vx = fdx * 0.86f + fperpX * side * 0.50f;
                        float vy = fdy * 0.86f + fperpY * side * 0.50f;
                        offset = new Vector2f(vx * marshalDist, vy * marshalDist);
                        break;
                    }
                    case CANNAAE_DOUBLE_ENVELOPMENT: {
                        // Spec 01 C2-INV-21: keep every striker >220u off-bore on its own natural wing so Cannae never
                        // routes a Port division across a 19-division gunline to Starboard (or vice versa). Only split
                        // dead-center strikers across (-1, +1), and fan multiple same-side strikers across outer/inner bearings.
                        float lat = (d.centroid.x - targetPos.x) * fperpX + (d.centroid.y - targetPos.y) * fperpY;
                        float side;
                        if (Math.abs(lat) > 220f * rScale) {
                            side = (lat >= 0f) ? 1f : -1f;
                        } else {
                            side = (cannaeNegAssigned <= cannaePosAssigned) ? -1f : 1f;
                        }
                        int sameSideRank = (side < 0f) ? cannaeNegAssigned++ : cannaePosAssigned++;
                        spAtk = (d.getAliveMembers().size() >= 3)
                                ? DivisionSetpieceAttack.HORNS_OF_THE_BULL
                                : DivisionSetpieceAttack.ECHELON_STRIKE;
                        spForm = (spAtk == DivisionSetpieceAttack.HORNS_OF_THE_BULL)
                                ? DivisionFormation.FORWARD_SEMICIRCLE
                                : (side > 0f ? DivisionFormation.ECHELON_LEFT : DivisionFormation.ECHELON_RIGHT);
                        float fwdC = (sameSideRank == 0) ? 0.45f : 0.76f;
                        float latC = (sameSideRank == 0) ? 0.89f : 0.65f;
                        float vx = fdx * fwdC + fperpX * side * latC;
                        float vy = fdy * fwdC + fperpY * side * latC;
                        offset = new Vector2f(vx * marshalDist, vy * marshalDist);
                        break;
                    }
                    case CROSSING_THE_T_COLUMN: {
                        spAtk = DivisionSetpieceAttack.BROADSIDE_ROLL;
                        spForm = DivisionFormation.LINE_AHEAD;
                        // Spec 01 C2-INV-21: marshal on the striker's own side so it never crosses its own line.
                        float side = ((d.centroid.x - targetPos.x) * fperpX + (d.centroid.y - targetPos.y) * fperpY) >= 0f ? 1f : -1f;
                        float vx = fdx * 0.85f + fperpX * side * 0.52f;
                        float vy = fdy * 0.85f + fperpY * side * 0.52f;
                        offset = new Vector2f(vx * marshalDist, vy * marshalDist);
                        break;
                    }
                    case ECHELONED_WAVE_BREACH: {
                        spAtk = DivisionSetpieceAttack.LANCE_CHARGE;
                        spForm = DivisionFormation.FORWARD_WEDGE;
                        float waveDist = marshalDist + idx * 360f;
                        offset = new Vector2f(dx / len * waveDist, dy / len * waveDist);
                        break;
                    }
                    case CONVERGENCE_KILL_BOX:
                    default: {
                        // Spec 01 C2-INV-21: converge from the striker's own flank, 45 deg off the frontal axis, rather
                        // than marshalling inside our own battle line straight in front of the target.
                        float side = ((d.centroid.x - targetPos.x) * fperpX + (d.centroid.y - targetPos.y) * fperpY) >= 0f ? 1f : -1f;
                        spAtk = d.hasMissileStrikeCapability
                                ? DivisionSetpieceAttack.WALL_SALVO_PASS
                                : DivisionSetpieceAttack.HORNS_OF_THE_BULL;
                        spForm = d.hasMissileStrikeCapability
                                ? DivisionFormation.LINE_ABREAST
                                : DivisionFormation.LINE_ABREAST;
                        float vx = fdx * 0.71f + fperpX * side * 0.71f;
                        float vy = fdy * 0.71f + fperpY * side * 0.71f;
                        float leadX = 0f;
                        float leadY = 0f;
                        if (BattlefieldFirepowerEvaluator.isDivisionUnderConvergence(myGroup, d) && target.velocity != null
                                && Math.hypot(target.velocity.x, target.velocity.y) >= 28f
                                && (Math.abs(d.convergenceFocalPoint.x) > 1f || Math.abs(d.convergenceFocalPoint.y) > 1f)) {
                            float ldx = d.convergenceFocalPoint.x - targetPos.x;
                            float ldy = d.convergenceFocalPoint.y - targetPos.y;
                            float lLen = (float) Math.hypot(ldx, ldy);
                            if (lLen > 10f && lLen <= 920f * rScale) {
                                float cap = Math.min(240f * rScale, lLen * 0.35f);
                                leadX = (ldx / lLen) * cap;
                                leadY = (ldy / lLen) * cap;
                            }
                        }
                        offset = new Vector2f(vx * marshalDist + leadX, vy * marshalDist + leadY);
                        break;
                    }
                }
            }

            plan.marshalOffsets.put(d.id, offset);
            plan.participantSetpieces.put(d.id, spAtk);
            plan.participantFormations.put(d.id, spForm);
            plan.participants.add(d);

            float eta = estimateStrikeEtaSec(
                    engine, myGroup, d, target, targetPos.x + offset.x, targetPos.y + offset.y, rScale, active, visibleEnemies);
            strikerEtas[idx] = (Float.isNaN(eta) || Float.isInfinite(eta)) ? 999f : eta;
            if (!Float.isNaN(eta) && !Float.isInfinite(eta) && eta > maxEta) {
                maxEta = eta;
            }
        }
        boolean allParticipantsInCombatRange = !plan.participants.isEmpty();
        boolean emergencyUnderFire = false;
        for (DivisionState p : plan.participants) {
            float pDistToTarget = DivisionUiWidgets.distance(p.centroid, targetPos);
            boolean nearStrikeTarget = pDistToTarget <= Math.max(1550f * rScale, p.avgEngageRange * 1.35f);
            boolean pInRange = !p.archetype.isCarrierArchetype()
                    && (((p.inRangeFirepowerScore > 0f || p.incomingInRangeFirepower > 25f) && nearStrikeTarget)
                    || pDistToTarget <= Math.max(1050f * rScale, p.avgEngageRange * 1.08f));
            if (!pInRange) {
                allParticipantsInCombatRange = false;
            }
            if (!p.archetype.isCarrierArchetype()
                    && p.incomingInRangeFirepower > 45f
                    && p.avgFluxLevel >= 0.42f
                    && pDistToTarget <= Math.max(1850f * rScale, p.avgEngageRange * 1.50f)) {
                emergencyUnderFire = true;
            }
        }
        float safeMaxEta = (Float.isNaN(maxEta) || Float.isInfinite(maxEta)) ? 4.0f : maxEta;
        boolean concentrateFireNow = safeMaxEta <= 3.5f || allParticipantsInCombatRange || emergencyUnderFire;
        if (!concentrateFireNow) {
            // Spec 01 C2-INV-21: a strike that needs a marshal phase recruits only divisions that will actually get
            // there: candidates already in the target's gun envelope join in place; candidates fighting a separate
            // battle (they would decline MARSHAL) are left out. Missile and carrier divisions are never excluded by
            // arrival time (they strike from standoff), while traffic-congested short-range surface gun outliers are
            // trimmed when a cohesive local strike package is already ready.
            maxEta = 0f;
            float minSurfaceEta = Float.MAX_VALUE;
            for (int i = strikers.size() - 1; i >= 0; i--) {
                DivisionState p = strikers.get(i);
                boolean isCarrierPart = DivisionCommanderAI.isCarrierStandoffPosture(p, now)
                        || (p.archetype != null && p.archetype.isCarrierArchetype());
                boolean inPlace = isInStrikeGunEnvelope(engine, p, targetPos);
                boolean engagedElsewhere = !inPlace
                        && isEngagedAwayFromStrikeTarget(engine, myGroup, p, target, targetPos, visibleEnemies);
                if (engagedElsewhere) {
                    plan.participants.remove(p);
                    plan.marshalOffsets.remove(p.id);
                    plan.participantSetpieces.remove(p.id);
                    plan.participantFormations.remove(p.id);
                    strikerEtas[i] = -1f;
                    continue;
                }
                if (!isCarrierPart) {
                    float effEta = inPlace ? 0f : strikerEtas[i];
                    if (effEta >= 0f && effEta < minSurfaceEta) {
                        minSurfaceEta = effEta;
                    }
                }
            }
            int minPackageSize = mainEffortCanFix ? 1 : 2;
            if (minSurfaceEta < 900f && plan.participants.size() > minPackageSize) {
                float outlierEtaCeil = Math.max(14.5f, minSurfaceEta + 8.5f);
                while (plan.participants.size() > minPackageSize) {
                    int worstIdx = -1;
                    float worstEta = outlierEtaCeil;
                    for (int i = 0; i < strikers.size(); i++) {
                        if (strikerEtas[i] <= worstEta) continue;
                        DivisionState p = strikers.get(i);
                        if (!plan.participants.contains(p)) continue;
                        boolean isCarrierOrMissileStandoff = DivisionCommanderAI.isCarrierStandoffPosture(p, now)
                                || (p.archetype != null && (p.archetype.isCarrierArchetype() || p.archetype.isMissileArchetype()))
                                || p.primaryMissileLoadoutRatio >= 0.55f;
                        if (isCarrierOrMissileStandoff || isInStrikeGunEnvelope(engine, p, targetPos)) continue;
                        // Never trim down to a lone already-in-range surface gun division (which C2-INV-02 rejects).
                        if (plan.participants.size() == 2) {
                            DivisionState other = (plan.participants.get(0) == p) ? plan.participants.get(1) : plan.participants.get(0);
                            boolean otherStandoffAlpha = DivisionCommanderAI.isCarrierStandoffPosture(other, now)
                                    || DivisionCommanderAI.resolveActiveMission(other, now) == DivisionMissionType.TOT_ALPHA_STRIKE
                                    || (other.archetype != null && other.archetype.isMissileArchetype());
                            if (!otherStandoffAlpha && (other.inRangeFirepowerScore > 0f || isInStrikeGunEnvelope(engine, other, targetPos))) {
                                continue;
                            }
                        }
                        worstEta = strikerEtas[i];
                        worstIdx = i;
                    }
                    if (worstIdx < 0) break;
                    DivisionState drop = strikers.get(worstIdx);
                    plan.participants.remove(drop);
                    plan.marshalOffsets.remove(drop.id);
                    plan.participantSetpieces.remove(drop.id);
                    plan.participantFormations.remove(drop.id);
                    strikerEtas[worstIdx] = -1f;
                }
            }
            for (int i = 0; i < strikers.size(); i++) {
                if (strikerEtas[i] < 0f) continue;
                DivisionState p = strikers.get(i);
                if (!plan.participants.contains(p)) continue;
                if (!isInStrikeGunEnvelope(engine, p, targetPos) && strikerEtas[i] < 900f && strikerEtas[i] > maxEta) {
                    maxEta = strikerEtas[i];
                }
            }
            if (plan.participants.isEmpty() || (plan.participants.size() < 2 && !mainEffortCanFix)) {
                return null;
            }
            if (plan.participants.size() == 1) {
                // C2-INV-02: a lone surface gun division already in gun range is not a setpiece.
                DivisionState sole = plan.participants.get(0);
                boolean soleStandoffAlpha = DivisionCommanderAI.isCarrierStandoffPosture(sole, now)
                        || DivisionCommanderAI.resolveActiveMission(sole, now) == DivisionMissionType.TOT_ALPHA_STRIKE
                        || (sole.archetype != null && sole.archetype.isMissileArchetype());
                if (!soleStandoffAlpha && (sole.inRangeFirepowerScore > 0f || isInStrikeGunEnvelope(engine, sole, targetPos))) {
                    return null;
                }
            }
            safeMaxEta = maxEta;
            allParticipantsInCombatRange = true;
            for (DivisionState p : plan.participants) {
                float pDistToTarget = DivisionUiWidgets.distance(p.centroid, targetPos);
                boolean nearStrikeTarget = pDistToTarget <= Math.max(1550f * rScale, p.avgEngageRange * 1.35f);
                if (!isInStrikeGunEnvelope(engine, p, targetPos)
                        && !(nearStrikeTarget && (p.inRangeFirepowerScore > 0f || p.incomingInRangeFirepower > 25f))) {
                    allParticipantsInCombatRange = false;
                }
            }
            concentrateFireNow = allParticipantsInCombatRange;
        }
        // Spec 01 C2-INV-21: the go signal comes at ~2/3 of the slowest striker's run (time-on-target), and the planned
        // impact time is the slowest striker's arrival; the deadline quorum checks who is still on time for it.
        float surfaceStrikeLeadSec = Math.max(2.0f, Math.min(MAX_MARSHAL_COUNTDOWN_SEC, safeMaxEta * STRIKE_GO_LEAD_FRACTION));
        // Spec 01 C2-INV-15 & C2-INV-13: Synchronize surface StrikePlan commit window with any active outbound
        // VoidstrikeRecord converging on the same target (without adding air-wing mass to surface overkill sums).
        for (int vIdx = 0; vIdx < VoidstrikeCoordinator.activeVoidstrikes.size(); vIdx++) {
            VoidstrikeCoordinator.VoidstrikeRecord vs = VoidstrikeCoordinator.activeVoidstrikes.get(vIdx);
            if (vs == null || vs.reachedTarget || vs.targetDivision != target) continue;
            boolean sameForce = (myGroup.side == 0) ? (vs.side == 0 || vs.side == 2) : (vs.side == 1);
            if (!sameForce || vs.currentArmedPackageMass < 8f || vs.effectivePackageSpeed <= 45f) continue;
            float airRemDist = Math.max(0f, DivisionUiWidgets.distance(vs.center, targetPos) - vs.packageAvgReleaseRange);
            float airEta = airRemDist / vs.effectivePackageSpeed;
            if (airEta >= 1.8f && airEta <= 8.2f && Math.abs(airEta - surfaceStrikeLeadSec) <= 3.2f) {
                surfaceStrikeLeadSec = 0.55f * airEta + 0.45f * surfaceStrikeLeadSec;
                break;
            }
        }
        plan.strikeTime = now + Math.max(2.0f, Math.min(MAX_MARSHAL_COUNTDOWN_SEC, surfaceStrikeLeadSec));
        plan.plannedImpactTime = Math.max(plan.strikeTime, now + safeMaxEta);
        if (concentrateFireNow) {
            // Every striker is already in the fight: this is a fire concentration, not a marshalled setpiece.
            plan.committed = true;
            plan.commitTime = now;
            plan.focusShip = pickStrikeFocusShip(engine, myGroup.side, plan.target);
            logOrder(engine, myGroup, "strike_commit", String.format(
                    "Concentrate fire: %d division(s) strike \"%s\" together%s.",
                    plan.participants.size(),
                    target.displayName,
                    plan.focusShip != null ? " (focus " + plan.focusShip.getName() + ")" : ""), now);
        } else {
            int nPart = plan.participants.size();
            logOrder(engine, myGroup, "strike_plan", String.format(
                    "Setpiece [%s]: %d division%s to marshal against \"%s\", strike in %.0fs%s.",
                    chosenSetpiece.displayName,
                    nPart,
                    nPart == 1 ? "" : "s",
                    target.displayName,
                    plan.strikeTime - now,
                    mainEffortCanFix ? " (\"" + myGroup.mainEffortDivision.displayName + "\" fixes as anvil)" : ""), now);
        }
        return plan;
    }

    private static boolean isStrikeCandidate(DivisionState d, BattleGroupState myGroup, float now) {
        if (d.currentIntent == DivisionIntentType.HAUL_OUT_TO_VENT
                || d.currentIntent == DivisionIntentType.BREAK_OFF_AND_RETIRE) {
            return false;
        }
        DivisionMissionType mission = DivisionCommanderAI.resolveActiveMission(d, now);
        StrikeCraftMissionType scMission = DivisionCommanderAI.resolveActiveStrikeCraftMission(d, now);
        if (DivisionCommanderAI.isCarrierStandoffPosture(d, now)) {
            if (d.avgFluxLevel >= 0.60f) return false;
            if (d.voidstrikeEgressActive || d.voidstrikeStage == 2 || d.activeVoidstrikeSortieNumber > 0) return false;
            if (scMission == StrikeCraftMissionType.ALPHA_STRIKE) return true;
            return myGroup.authority == OtcAuthority.POSITIVE_CONTROL
                    && scMission != StrikeCraftMissionType.COMBAT_SPACE_PATROL
                    && scMission != StrikeCraftMissionType.SPACE_SUPERIORITY
                    && scMission != StrikeCraftMissionType.HOLD_ON_DECK;
        }
        if (mission == DivisionMissionType.TOT_ALPHA_STRIKE) {
            return d.avgFluxLevel < 0.48f && (now - d.lastBreakOffTimestamp) >= 12f;
        }
        if (d.shipSkillCoordination == PermanentDivisionManager.ShipSkillCoordinationMode.SYNCHRONIZED
                && d.avgFluxLevel < 0.52f
                && d.readySkillMemberRatio >= 0.50f
                && (now - d.lastBreakOffTimestamp) >= 10f) {
            int aliveCnt = Math.max(1, d.getAliveMembers().size());
            if (d.ramCapableMemberCount * 2 >= aliveCnt) {
                return true;
            }
            if (myGroup.authority == OtcAuthority.POSITIVE_CONTROL
                    && (d.ramCapableMemberCount + d.linearThrustMemberCount) * 2 >= aliveCnt
                    && mission != DivisionMissionType.SCOUTING
                    && mission != DivisionMissionType.STANDOFF_ENGAGEMENT
                    && mission != DivisionMissionType.SCREEN
                    && mission != DivisionMissionType.RESERVE) {
                return true;
            }
        }
        return d.hasMissileStrikeCapability
                && d.usableStrikeAmmoCount > 0
                && d.avgFluxLevel < 0.55f
                && (now - d.lastBreakOffTimestamp) >= 12f;
    }

    /**
     * Spec 01 C2-INV-21: the anvil only counts if it can actually fix the strike target: combat-effective, not
     * hauling out to vent or breaking off, flux below 72%, and already on the target or within reach of it.
     */
    static boolean canMainEffortFixStrikeTarget(DivisionState me, DivisionState target, Vector2f targetPos, float rScale) {
        if (me == null || !me.isCombatEffective() || me.centroid == null || targetPos == null) return false;
        if (me.currentIntent == DivisionIntentType.HAUL_OUT_TO_VENT
                || me.currentIntent == DivisionIntentType.BREAK_OFF_AND_RETIRE
                || me.currentIntent.isWithdrawalOrBreakout()) {
            return false;
        }
        if (me.avgFluxLevel >= 0.72f) return false;
        float dist = DivisionUiWidgets.distance(me.centroid, targetPos);
        if (dist >= 4000f * rScale) return false;
        float reach = Math.max(900f * rScale, me.avgEngageRange) * 1.6f + 600f * rScale;
        return me.targetEnemyDivision == target || dist <= reach;
    }

    /** Spec 01 C2-INV-21: surface striker already inside the strike target's gun envelope (joins in place). */
    static boolean isInStrikeGunEnvelope(CombatEngineAPI engine, DivisionState p, Vector2f targetPos) {
        if (p == null || p.centroid == null || targetPos == null) return false;
        if (p.archetype == null || p.archetype.isCarrierArchetype()) return false;
        float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        return DivisionUiWidgets.distance(p.centroid, targetPos) <= Math.max(1050f * rScale, p.avgEngageRange * 1.06f);
    }

    /**
     * Spec 01 C2-INV-21: a surface striker fighting a different enemy division (it would decline MARSHAL and keep that
     * fight). A striker whose fire already reaches the strike target, missiles included, is not engaged elsewhere.
     */
    public static boolean isEngagedAwayFromStrikeTarget(CombatEngineAPI engine, BattleGroupState myGroup, DivisionState p,
            DivisionState target, Vector2f targetPos, List<DivisionState> visibleEnemies) {
        if (p == null || p.centroid == null || targetPos == null || visibleEnemies == null) return false;
        if (!DivisionCommanderAI.isEngagedForStrikeMarshal(p)) return false;
        if (isInStrikeGunEnvelope(engine, p, targetPos)) return false;
        return findSeparateFightForStriker(engine, myGroup, p, target, targetPos, visibleEnemies) != null;
    }

    /**
     * Spec 01 C2-INV-21: the visible enemy division a striker is fighting away from the strike target: within the
     * striker's reach, nearer to it than the target, and at least {@link #STRIKE_SEPARATE_FIGHT_DIST} from the target
     * (enemies packed around the target are the same fight). Null if none.
     */
    static DivisionState findSeparateFightForStriker(CombatEngineAPI engine, BattleGroupState myGroup, DivisionState p,
            DivisionState target, Vector2f targetPos, List<DivisionState> visibleEnemies) {
        if (p == null || p.centroid == null || targetPos == null || visibleEnemies == null) return null;
        float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        float reach = Math.max(1050f * rScale, p.avgEngageRange * 1.06f) + 300f * rScale;
        float dTarget = DivisionUiWidgets.distance(p.centroid, targetPos);
        if (dTarget <= reach) return null;
        float separate = Math.max(STRIKE_SEPARATE_FIGHT_DIST * rScale, reach);
        DivisionState best = null;
        float bestD = Float.MAX_VALUE;
        for (int i = 0, n = visibleEnemies.size(); i < n; i++) {
            DivisionState e = visibleEnemies.get(i);
            if (e == null || e == target || !e.isCombatEffective()) continue;
            Vector2f ePos = OtcAI.getVisibleCentroidForSide(engine, myGroup.side, e);
            if (ePos == null) continue;
            float d = DivisionUiWidgets.distance(p.centroid, ePos);
            if (d <= reach && d < dTarget && d < bestD
                    && DivisionUiWidgets.distance(ePos, targetPos) >= separate) {
                best = e;
                bestD = d;
            }
        }
        return best;
    }

    private static final int[] SCRATCH_STRIKE_POS_COUNTS = new int[2];

    /** Spec 01 C2-INV-21: planning speed of a striker's approach run (time-weighted speed, floor 45 u/s). */
    static float estimateStrikeApproachSpeed(DivisionState d) {
        float rawTimeSpd = (!Float.isNaN(d.weightedTimeSpeed) && d.weightedTimeSpeed > 1f)
                ? (d.weightedTimeSpeed * Math.max(0.45f, Float.isNaN(d.timeFreedomFactor) ? 1.0f : d.timeFreedomFactor))
                : (Float.isNaN(d.avgMaxSpeed) ? 60f : d.avgMaxSpeed * 0.8f);
        return Math.max(45f, Float.isNaN(rawTimeSpd) ? 60f : rawTimeSpd);
    }

    /**
     * Spec 01 C2-INV-21: estimates path detour / congestion delay (in world units) caused by friendly battleline hulls
     * or non-target enemy formations sitting directly across a surface striker's approach chord to its marshal point.
     */
    public static float estimateStrikeCorridorDetourUnits(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            DivisionState d,
            DivisionState target,
            float marshalX,
            float marshalY,
            float rScale,
            List<DivisionState> active,
            List<DivisionState> visibleEnemies) {
        if (d == null || d.centroid == null) return 0f;
        if (d.archetype != null && (d.archetype.isCarrierArchetype() || d.archetype.isMissileArchetype())) return 0f;
        if (d.primaryMissileLoadoutRatio >= 0.55f) return 0f;
        float sx = d.centroid.x;
        float sy = d.centroid.y;
        float dx = marshalX - sx;
        float dy = marshalY - sy;
        float segLen = (float) Math.sqrt(dx * dx + dy * dy);
        if (segLen <= 320f * rScale) return 0f;
        float ux = dx / segLen;
        float uy = dy / segLen;
        float detour = 0f;
        if (active != null) {
            for (int i = 0, n = active.size(); i < n; i++) {
                DivisionState f = active.get(i);
                if (f == null || f == d || !f.isCombatEffective() || f.centroid == null) continue;
                if (f.archetype != null && (f.archetype.isCarrierArchetype() || f.archetype == DivisionArchetype.SERVICE_GROUP)) {
                    continue;
                }
                float rx = f.centroid.x - sx;
                float ry = f.centroid.y - sy;
                float proj = rx * ux + ry * uy;
                if (proj <= 90f * rScale || proj >= segLen - 90f * rScale) continue;
                float perp = Math.abs(rx * (-uy) + ry * ux);
                float clearRad = Math.max(220f * rScale, f.spreadRadius * 0.85f + 160f * rScale);
                if (perp < clearRad) {
                    float blockFrac = 1.0f - (perp / clearRad);
                    detour += blockFrac * (f.isDurableLineAnvil() ? 420f : 260f) * rScale;
                }
            }
        }
        if (visibleEnemies != null && myGroup != null) {
            for (int i = 0, n = visibleEnemies.size(); i < n; i++) {
                DivisionState e = visibleEnemies.get(i);
                if (e == null || e == target || !e.isCombatEffective()) continue;
                Vector2f ePos = OtcAI.getVisibleCentroidForSide(engine, myGroup.side, e);
                if (ePos == null) continue;
                float rx = ePos.x - sx;
                float ry = ePos.y - sy;
                float proj = rx * ux + ry * uy;
                if (proj <= 90f * rScale || proj >= segLen - 90f * rScale) continue;
                float perp = Math.abs(rx * (-uy) + ry * ux);
                float eClear = Math.max(480f * rScale, e.spreadRadius + 320f * rScale);
                if (perp < eClear) {
                    detour += (1.0f - (perp / eClear)) * 620f * rScale;
                }
            }
        }
        return Math.min(2200f * rScale, detour);
    }

    /** Spec 01 C2-INV-21: seconds for a striker to reach its marshal point (250u arrival radius, blink discount). */
    static float estimateStrikeEtaSec(DivisionState d, Vector2f marshalPoint, float rScale) {
        if (d == null || d.centroid == null || marshalPoint == null) return 999f;
        return estimateStrikeEtaSec(null, null, d, null, marshalPoint.x, marshalPoint.y, rScale, null, null);
    }

    public static float estimateStrikeEtaSec(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            DivisionState d,
            DivisionState target,
            float marshalX,
            float marshalY,
            float rScale,
            List<DivisionState> active,
            List<DivisionState> visibleEnemies) {
        if (d == null || d.centroid == null) return 999f;
        float blinkBurstDiscount = (d.blinkMemberCount > 0 && d.archetype != null && !d.archetype.isCarrierArchetype())
                ? 280f * rScale : 0f;
        float dx = marshalX - d.centroid.x;
        float dy = marshalY - d.centroid.y;
        float rawDist = (float) Math.sqrt(dx * dx + dy * dy);
        float detour = estimateStrikeCorridorDetourUnits(
                engine, myGroup, d, target, marshalX, marshalY, rScale, active, visibleEnemies);
        float travel = Math.max(0f, rawDist + detour - 250f * rScale - blinkBurstDiscount);
        float appSpd = estimateStrikeApproachSpeed(d);
        float turnaroundSec = 0f;
        if (rawDist > 1f && d.velocity != null) {
            float velSq = d.velocity.x * d.velocity.x + d.velocity.y * d.velocity.y;
            if (velSq > 225f) {
                float velProj = (d.velocity.x * dx + d.velocity.y * dy) / rawDist;
                if (velProj < -10f) {
                    turnaroundSec = Math.min(5.5f, (-velProj) / Math.max(22f, appSpd * 0.55f));
                }
            }
        }
        return (travel / appSpd) + turnaroundSec;
    }

    /**
     * Spec 01 C2-INV-21: {on time, total} over a plan's surface participants (carriers excluded). On time: in the
     * target's gun envelope or within 350u of its marshal ring (the {@link #allMarshalled} readiness test), or still
     * able to reach its marshal point within {@link #STRIKE_ON_TIME_SLACK_SEC} of the plan's planned impact time.
     */
    public static int[] countSurfaceParticipantsInPosition(CombatEngineAPI engine, BattleGroupState myGroup, StrikePlan plan, float now) {
        int[] out = new int[2];
        countSurfaceParticipantsInPositionInto(engine, myGroup, plan, myGroup != null ? myGroup.divisions : null, null, now, out);
        return out;
    }

    private static void countSurfaceParticipantsInPositionInto(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            StrikePlan plan,
            List<DivisionState> active,
            List<DivisionState> visibleEnemies,
            float now,
            int[] outCounts) {
        int inPos = 0;
        int total = 0;
        Vector2f rawVis = OtcAI.getVisibleCentroidForSide(engine, myGroup.side, plan.target);
        Vector2f targetPos = rawVis != null
                ? rawVis
                : (plan.anchorInitialized ? plan.anchorPos : plan.target.centroid);
        float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        float iScale = Math.max(1.0f, CombatPhysicsProfile.getGlobalDivisionIntervalMult());
        for (int i = 0, n = plan.participants.size(); i < n; i++) {
            DivisionState p = plan.participants.get(i);
            if (p == null) continue;
            boolean isCarrierPart = DivisionCommanderAI.isCarrierStandoffPosture(p, now)
                    || (p.archetype != null && p.archetype.isCarrierArchetype());
            if (isCarrierPart) continue;
            total++;
            if (targetPos == null) continue;
            float dist = DivisionUiWidgets.distance(p.centroid, targetPos);
            boolean inGunEnvelope = p.inRangeFirepowerScore > 0f
                    || dist <= Math.max(1050f * rScale, p.avgEngageRange * 1.06f);
            Vector2f offset = plan.marshalOffsets.get(p.id);
            boolean onTime = false;
            if (offset != null && plan.plannedImpactTime > 0f) {
                float remainingEta = estimateStrikeEtaSec(
                        engine, myGroup, p, plan.target, targetPos.x + offset.x, targetPos.y + offset.y, rScale, active, visibleEnemies);
                onTime = remainingEta <= Math.max(0f, plan.plannedImpactTime - now) + STRIKE_ON_TIME_SLACK_SEC;
            }
            if (inGunEnvelope || offset == null || dist <= offset.length() + 350f * iScale || onTime) {
                inPos++;
            }
        }
        outCounts[0] = inPos;
        outCounts[1] = total;
    }

    private static boolean allMarshalled(CombatEngineAPI engine, BattleGroupState myGroup, StrikePlan plan) {
        Vector2f rawVis = OtcAI.getVisibleCentroidForSide(engine, myGroup.side, plan.target);
        Vector2f targetPos = rawVis != null
                ? rawVis
                : (plan.anchorInitialized ? plan.anchorPos : plan.target.centroid);
        if (targetPos == null) return false;
        float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        float iScale = Math.max(1.0f, CombatPhysicsProfile.getGlobalDivisionIntervalMult());
        boolean allReady = true;
        for (DivisionState p : plan.participants) {
            // Emergency early commit: if a surface striker is already under heavy enemy fire while waiting, unleash!
            if (!p.archetype.isCarrierArchetype()
                    && p.incomingInRangeFirepower > 45f
                    && p.avgFluxLevel >= 0.42f) {
                return true;
            }
            boolean inGunEnvelope = !p.archetype.isCarrierArchetype()
                    && (p.inRangeFirepowerScore > 0f
                    || DivisionUiWidgets.distance(p.centroid, targetPos) <= Math.max(1050f * rScale, p.avgEngageRange * 1.06f));
            if (inGunEnvelope) {
                continue;
            }
            Vector2f offset = plan.marshalOffsets.get(p.id);
            if (offset == null) continue;
            float marshalDist = offset.length();
            if (DivisionUiWidgets.distance(p.centroid, targetPos) > marshalDist + 350f * iScale) {
                allReady = false;
            }
        }
        return allReady;
    }

    private static ShipAPI pickStrikeFocusShip(CombatEngineAPI engine, int side, DivisionState target) {
        if (BattlefieldFirepowerEvaluator.isStationBastionDivision(target)) {
            return DivisionCommanderAI.pickFocusEnemyShip(engine, side, target, null, true);
        }
        ShipAPI best = null;
        float bestScore = -Float.MAX_VALUE;
        Vector2f refPt = target.centroid;
        for (ShipAPI s : target.getAliveMembers()) {
            if (!OtcAI.isShipVisibleToSide(engine, side, s)) continue;
            boolean ovl = s.getFluxTracker() != null && s.getFluxTracker().isOverloadedOrVenting();
            float dCenter = (refPt != null) ? DivisionUiWidgets.distance(refPt, s.getLocation()) : 0f;
            float score = BattlefieldFirepowerEvaluator.computeEffectiveShipCombatPower(s) * 5f
                    - dCenter * 0.25f
                    + (ovl ? 680f : 0f)
                    + s.getFluxLevel() * 480f
                    + (1f - s.getHullLevel()) * 420f;
            if (score > bestScore) {
                bestScore = score;
                best = s;
            }
        }
        return best;
    }

    private static void endStrikePlan(BattleGroupState myGroup, float now) {
        if (myGroup.strikePlan != null) {
            for (DivisionState p : myGroup.strikePlan.participants) {
                if (p.otcOrder.type == OtcOrderType.MARSHAL || p.otcOrder.type == OtcOrderType.EXECUTE_STRIKE) {
                    p.otcOrder.clear();
                }
            }
        }
        myGroup.strikePlan = null;
        myGroup.lastStrikePlanEndTime = now;
    }

    /**
     * Spec 01 C2-INV-02: while this side's OTC is disrupted, {@link OtcAI#evaluateOtcStrategy} stops planning, so the
     * strike plan's lifecycle runs here on its own. An uncommitted plan is cancelled (no one is left to give the go
     * signal); a committed plan runs out the same window {@link #runStrikePlan} would give it and then ends. Left alone,
     * a stale plan keeps {@link #isStrikeExecutingOn} true, keeps solo missile strikes on hold
     * ({@link DivisionCommanderAI#isSoloStrikeAllowed}) and keeps the plan's focus ship for the whole blackout.
     */
    public static void retireStrikePlanDuringOtcDisruption(CombatEngineAPI engine, BattleGroupState myGroup, float now) {
        if (myGroup == null) return;
        StrikePlan plan = myGroup.strikePlan;
        if (plan == null) return;
        String targetName = plan.target != null ? plan.target.displayName : "?";
        boolean targetGone = plan.target == null || !plan.target.isAbleCombatEffective();
        if (!plan.committed || targetGone) {
            if (!plan.committed && !targetGone) {
                DivisionCombatLog.logOtcDisruptedNote(engine, myGroup, String.format(
                        "Strike on \"%s\" cancelled before the go signal.", targetName));
            }
            endStrikePlan(myGroup, now);
            myGroup.activeMultiDivisionSetpiece = MultiDivisionSetpiece.NONE;
            return;
        }
        boolean hasCarrierParticipant = false;
        float maxCarrierPackageWindow = 36f;
        for (int i = 0, n = plan.participants.size(); i < n; i++) {
            DivisionState p = plan.participants.get(i);
            if (p == null) continue;
            if (DivisionCommanderAI.isCarrierStandoffPosture(p, now)
                    || (p.archetype != null && p.archetype.isCarrierArchetype())) {
                hasCarrierParticipant = true;
                float pkgWin = p.lastVoidstrikeApproachTimeoutSec + p.lastVoidstrikePassTimeoutSec;
                if (pkgWin > maxCarrierPackageWindow) {
                    maxCarrierPackageWindow = pkgWin;
                }
            }
        }
        float effStrikeWindow = hasCarrierParticipant
                ? (plan.carrierSortieCommitted ? maxCarrierPackageWindow : Math.max(STRIKE_WINDOW, 22f))
                : STRIKE_WINDOW;
        if (now - plan.commitTime > effStrikeWindow) {
            DivisionCombatLog.logOtcDisruptedNote(engine, myGroup, String.format(
                    "Strike on \"%s\" ran out its window and lapsed.", targetName));
            endStrikePlan(myGroup, now);
            myGroup.activeMultiDivisionSetpiece = MultiDivisionSetpiece.NONE;
        }
    }

    /** True while a committed strike is running against the given enemy division. */
    public static boolean isStrikeExecutingOn(BattleGroupState battleGroup, DivisionState enemyDiv) {
        return battleGroup != null && battleGroup.strikePlan != null && battleGroup.strikePlan.committed
                && enemyDiv != null && battleGroup.strikePlan.target == enemyDiv;
    }

    // ---------------------------------------------------------------------------------------------
    // Reserve, relief & exploitation
    // ---------------------------------------------------------------------------------------------

    private static void assignReinforcement(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            DivisionState crisis,
            float maxDist,
            boolean majorCrisis,
            List<DivisionState> active,
            float now,
            float expires,
            Set<DivisionState> tasked) {

        if (crisis == null || !crisis.isCombatEffective() || crisis.localForceRatio >= 0.85f) {
            myGroup.reinforcingDivision = null;
            return;
        }
        // Reinforcement hysteresis: prevent detaching a new flanker across the battleline every 10s for minor
        // frigate-pack fluctuations while an active reinforcer is already committed (< 15s) or when the candidate
        // is already delivering active in-range gunfire against a viable flank target!
        DivisionState existingReinf = myGroup.reinforcingDivision;
        if (!majorCrisis
                && existingReinf != null
                && existingReinf.isAbleCombatEffective()
                && !tasked.contains(existingReinf)
                && existingReinf.otcOrder.type == OtcOrderType.REINFORCE
                && existingReinf.otcOrder.targetFriendly != null
                && existingReinf.otcOrder.targetFriendly.isAbleCombatEffective()
                && existingReinf.otcOrder.targetFriendly.localEnemyStrength > 6f
                && existingReinf.otcOrder.targetFriendly.localForceRatio < 0.88f
                && (now - myGroup.lastReinforceSwitchTime) < 15.0f) {
            crisis = existingReinf.otcOrder.targetFriendly;
        }
        DivisionState best = selectReinforcement(engine, myGroup, crisis, maxDist, majorCrisis, active, now, tasked, null);
        commitReinforcement(engine, myGroup, crisis, best, majorCrisis, now, expires, tasked);
    }

    // C2-INV-55: release only actual surplus, not an apparent edge bought by the departing guns.
    private static boolean canShiftBattleZone(CombatEngineAPI engine, BattleGroupState g,
            DivisionState d, DivisionState crisis, Set<DivisionState> tasked, float scale) {
        int from = d.activeEngagementZoneIndex, to = crisis.activeEngagementZoneIndex;
        if (g.currentPhase != BattlePhase.GENERAL_ENGAGEMENT || !g.authority.isBinding()
                || from < 0 || to < 0 || from == to || from >= g.activeEngagementZoneCount || to >= g.activeEngagementZoneCount
                || d.activeEngagementZoneTtaSec > 3.5f || crisis.activeEngagementZoneTtaSec > 3.5f
                || g.fleetFeignedRetreatActive || g.fleetTradeSpaceActive || OtcAI.isPursuitBattle(engine, g)
                || OtcAI.isFullAssaultActive(engine, g) || tasked.contains(crisis)
                || d == g.mainEffortDivision || d.isDesignatedMainEffort || d.isDesignatedReserve
                || d.isCoveringFriend || d.isRefusedWingScreen || d.isCrushedWingStrike || d.wolfpackLureRole
                || d.hasShipNeedingHelp || d.avgHullLevel < .72f || d.localForceRatio < 1.25f
                || !d.directOrderShipIds.isEmpty() || d.underDirectStrikeCraftOrder || d.targetObjective != null
                || (g.strikePlan != null && g.strikePlan.participants.contains(d))
                || (d.currentIntent != DivisionIntentType.CLOSE_AND_ENGAGE && d.currentIntent != DivisionIntentType.WORK_FLANK
                    && d.currentIntent != DivisionIntentType.REINFORCE_DIVISION)) return false;
        var source = g.engagementZones[from];
        var dest = g.engagementZones[to];
        if (!source.active || !dest.active || source.persistentId == dest.persistentId
                || source.primaryEnemyDivision == null || dest.primaryEnemyDivision == null
                || source.engagedFriendlyDivCount < 2 || source.engagedHostileTsfNow <= 0f
                || dest.engagedHostileTsfNow < 18f || dest.getHorizon15sForceRatio() >= .75f
                || crisis.effectiveEngagementLevel < .25f || !crisis.isAbleCombatEffective()) return false;
        DivisionState line = source.leadFriendlyDivision;
        if (line == null || line == d || line.activeEngagementZoneIndex != from || !line.isAbleCombatEffective()
                || line.effectiveEngagementLevel < .25f || line.avgFluxLevel >= .58f || line.hasShipNeedingHelp
                || line.currentIntent == null || line.currentIntent.isWithdrawalOrBreakout()
                || line.currentIntent == DivisionIntentType.TRADE_SPACE_FOR_TIME || line.currentIntent == DivisionIntentType.FEIGNED_RETREAT
                || line.currentIntent == DivisionIntentType.REINFORCE_DIVISION || line.activeEngagementZoneTtaSec > 3.5f
                || tasked.contains(line) || OtcAI.isDivisionUnderPlayerOverride(line)) return false;
        // Count deliverable opposition without relying on the old lead or friendly arrivals.
        float left = source.engagedFriendlyTsfNow - d.getLiveTsfPower();
        float worst = source.engagedHostileTsfNow + source.deliverableHostile() + source.lateHostile;
        return left >= 1.25f * worst && OtcAI.computeDivisionTimeToActionSec(d, dest.enemyCog, dest.radius, scale) <= 15f;
    }

    // Ranking must not issue an order or change the previous assignment while other clashes compete.
    private static DivisionState selectReinforcement(CombatEngineAPI engine, BattleGroupState myGroup,
            DivisionState crisis, float maxDist, boolean majorCrisis, List<DivisionState> active,
            float now, Set<DivisionState> tasked, DivisionState excluded) {
        if (crisis.localForceRatio >= 0.85f) return null;
        boolean crisisIsLightFrigate = crisis.archetype != null && crisis.archetype.isFrigateArchetype();
        float minorIgnoreFpCap = Math.max(18f, myGroup.totalFriendlyStrength * 0.10f);
        if (!majorCrisis
                && (crisisIsLightFrigate || crisis.getLiveTsfPower() < minorIgnoreFpCap)
                && crisis.avgHullLevel >= 0.72f
                && crisis.avgFluxLevel < 0.58f
                && !crisis.hasShipNeedingHelp) {
            return null;
        }

        boolean linePlay = myGroup.isPlayEnabled(OtcPlay.LINE_AND_FIRE_DISTRIBUTION);
        DivisionState best = null;
        float bestScore = -Float.MAX_VALUE;
        boolean bestIsShift = false;

        for (DivisionState d : active) {
            if (d == excluded || d == crisis || d == myGroup.crisisDivision || tasked.contains(d)) continue;
            if (d.archetype.isCarrierArchetype() || d.archetype == DivisionArchetype.SERVICE_GROUP) continue;
            if (linePlay && d == myGroup.mainEffortDivision) continue;
            if (d.currentIntent != null && d.currentIntent.isWithdrawalOrBreakout()) continue;
            float maxReliefFlux = (d == myGroup.reinforcingDivision) ? 0.52f : 0.44f;
            if (d.avgFluxLevel >= maxReliefFlux) continue;
            boolean selfEngaged = d.localEnemyStrength >= 12f && d.localForceRatio < 1.0f;
            if (selfEngaged) continue;
            float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
            float dist = DivisionUiWidgets.distance(d.centroid, crisis.centroid);
            if (dist > maxDist) continue;
            // A silent turn or an overkill flag does not prove the source can spare the guns.
            boolean firing = d.firepowerInRangeUptime >= .18f || d.inRangeFirepowerScore > 16f;
            boolean shift = !majorCrisis && d.activeEngagementZoneIndex >= 0
                    && d.activeEngagementZoneIndex != crisis.activeEngagementZoneIndex
                    && d.activeEngagementZoneTtaSec <= 3.5f
                    && (d.effectiveEngagementLevel >= .25f || d == myGroup.reinforcingDivision || firing);
            if (shift) {
                if (!canShiftBattleZone(engine, myGroup, d, crisis, tasked, rScale)) continue;
            } else if (!majorCrisis && d != myGroup.reinforcingDivision && firing && d.localForceRatio >= .85f
                    && (d.otcOrder.targetEnemy == null || !d.otcOrder.targetEnemy.isOverkilled)) {
                continue;
            }
            boolean isHeavyLineReinforcer = d.archetype != null && d.archetype.isHeavyLineArchetype();
            boolean isLightFlankerCrisis = (crisis.archetype != null && crisis.archetype.isFrigateArchetype())
                    || crisis.getLiveTsfPower() < 16f;
            if (isHeavyLineReinforcer && isLightFlankerCrisis && dist > 1650f * rScale) {
                continue;
            }

            // Do not send a small Destroyer/Frigate division to commit suicide inside a deep multi-division
            // U-shaped crossfire pocket where combined friendly strength would still be heavily overmatched (< 0.55x).
            float dTsf = d.getLiveTsfPower();
            boolean isLightReinforcer = (d.archetype == DivisionArchetype.FRIGATE_DIVISION
                    || d.archetype == DivisionArchetype.MISSILE_FRIGATE_DIVISION)
                    || (dTsf <= 38f && (d.archetype == DivisionArchetype.DESTROYER_DIVISION
                            || d.archetype == DivisionArchetype.MISSILE_DESTROYER_DIVISION));
            if (isLightReinforcer && crisis.localEnemyStrength > 56f) {
                float combinedRatio = (crisis.localFriendlyStrength + dTsf) / Math.max(1f, crisis.localEnemyStrength);
                float crisisTsf = crisis.getLiveTsfPower();
                float minCombined = (crisisTsf >= 36f) ? 0.40f : 0.52f;
                float minCordonCombined = (crisisTsf >= 36f) ? 0.50f : 0.68f;
                if (combinedRatio < minCombined || (crisis.crossfireCordonIndex >= 0.45f && combinedRatio < minCordonCombined)) {
                    continue;
                }
            }

            boolean isReserve = (d == myGroup.reserveDivision)
                    || DivisionCommanderAI.resolveActiveMission(d, now) == DivisionMissionType.RESERVE;
            // The reserve is kept for real crises, not for a lone frigate in trouble
            if (isReserve && !majorCrisis) continue;
            // Directional Time freedom bonus: prefer divisions whose open directional Time reach toward the crisis
            // can cross the intervening space even if engaged on another bearing!
            float crisisBearing = CombatPhysicsProfile.fastAtan2Deg(
                    crisis.centroid.y - d.centroid.y,
                    crisis.centroid.x - d.centroid.x);
            float dirTimeReach = BattlefieldFirepowerEvaluator.getDirectionalTimeRadius(d, crisisBearing);
            float dirFreedom = Math.max(0.15f, Math.min(1.05f, dirTimeReach / Math.max(250f, d.freeTimeRadius)));
            float timeReachBonus = (dist <= dirTimeReach ? 260f : 0f) + dirFreedom * 180f;
            // Overkill & unengaged-march relief bonus: strongly prefer detaching divisions piled onto an overkilled
            // flank target or marching through empty space (`effectiveEngagementLevel < 0.12`, `netSpaceControl <= 0`)!
            float overkillDetachBonus = (d.otcOrder.targetEnemy != null && d.otcOrder.targetEnemy.isOverkilled) ? 420f : 0f;
            float unengagedMarchBonus = (d.effectiveEngagementLevel < 0.12f && d.firepowerInRangeUptime < 0.08f
                    && d.localEnemyStrength < Math.max(6f, dTsf * 0.15f))
                    ? (180f + (d.netSpaceControl <= 0f && d.friendlySpaceSupport < 4f ? 60f : 0f))
                    : 0f;
            float kineBonus = d.turnAgilityRatio * 35f + d.forwardMobilityBurstRatio * 110f;
            // Spec 01 C2-INV-18: Rotation-in-Depth — healthy non-missile surface divisions genuinely positioned in
            // second-rank Rear Sanctuary depth (at least 220u * rScale behind echelonCenterRearS, outside Feigned Retreat)
            // step forward first to relieve a threatened VAN/CENTER division rather than pulling a frontline wing sideways!
            float dDepthS = (myGroup.echelonFrameInitialized && d.centroid != null)
                    ? ((d.centroid.x - myGroup.echelonAnchor.x) * myGroup.echelonAxisX
                        + (d.centroid.y - myGroup.echelonAnchor.y) * myGroup.echelonAxisY)
                    : 0f;
            boolean eligibleRearRelief = !myGroup.fleetFeignedRetreatActive
                    && myGroup.echelonFrameInitialized
                    && d.observedBattleZone == DivisionModel.OtcBattleZoneType.REAR_SANCTUARY
                    && dDepthS < (myGroup.echelonCenterRearS - 220f * rScale)
                    && (d.archetype == null || !d.archetype.isMissileArchetype())
                    && d.inRangeFirepowerScore <= 0f
                    && d.localEnemyStrength < 8f
                    && d.currentIntent != DivisionIntentType.TOT_MISSILE_STRIKE
                    && d.currentIntent != DivisionIntentType.MARSHAL_FOR_STRIKE;
            float rearDepthBonus = eligibleRearRelief ? 165f : 0f;
            float score = -dist * 0.15f - d.avgFluxLevel * 400f + timeReachBonus + overkillDetachBonus + unengagedMarchBonus + kineBonus + rearDepthBonus;
            if (isReserve) score += 800f;
            if (d == myGroup.reinforcingDivision) score += (d.avgFluxLevel < 0.62f ? 520f : 400f);
            if (d.isFastFlanker) score += 150f;
            // Exhaust ordinary close relief before breaking off a winning fight.
            if (best == null || (bestIsShift != shift ? bestIsShift : score > bestScore)) {
                bestIsShift = shift;
                bestScore = score;
                best = d;
            }
        }

        return best;
    }

    private static void commitReinforcement(CombatEngineAPI engine, BattleGroupState myGroup,
            DivisionState crisis, DivisionState best, boolean majorCrisis, float now, float expires,
            Set<DivisionState> tasked) {
        DivisionState previousReinforcement = myGroup.reinforcingDivision;
        myGroup.reinforcingDivision = best;
        if (best == null) {
            if (majorCrisis) {
                logOrder(engine, myGroup, "reinforce_none:" + crisis.id, String.format(
                        "No division free to reinforce \"%s\" (local ratio %.2f).",
                        crisis.displayName, crisis.localForceRatio), now);
            }
            return;
        }

        best.otcOrder.set(OtcOrderType.REINFORCE, null, crisis, 0f, expires,
                String.format("OTC: reinforce \"%s\" (local ratio %.2f)", crisis.displayName, crisis.localForceRatio));
        tasked.add(best);

        boolean changedPair = (best != previousReinforcement)
                || (crisis.id != null && !crisis.id.equals(best.lastReinforceTargetId));
        if (changedPair) {
            myGroup.lastReinforceSwitchTime = now;
            best.lastReinforceAssignedTimestamp = now;
            best.lastReinforceTargetId = crisis.id;
            boolean fromReserve = (best == myGroup.reserveDivision);
            if (fromReserve) {
                myGroup.reserveCommitted = true;
                best.isDesignatedReserve = false;
                myGroup.reserveDivision = null;
            }
            logOrder(engine, myGroup, "relief:" + best.id + ">" + crisis.id, String.format(
                    "%s \"%s\" to %sreinforce \"%s\" (local ratio %.2f).",
                    fromReserve ? "Committing the reserve," : "Detaching",
                    best.displayName,
                    majorCrisis ? "" : "close-in ",
                    crisis.displayName, localForceRatioSafe(crisis)), now);
        }
    }

    private static float localForceRatioSafe(DivisionState d) {
        return d != null ? d.localForceRatio : 1.0f;
    }

    /**
     * Spec 01 C2-INV-13: Under both Positive Control and Command by Direction, recalls an unengaged heavy battleline
     * division (`effectiveEngagementLevel < 0.12`, `firepowerInRangeUptime < 0.08`) that has drifted far off-axis
     * (`> 2,800u * rScale`) when the engaged main body is hard-pressed and `otcEngagedMassFraction < 0.48`.
     */
    private static void recallUnengagedStrayLineDivision(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup,
            DivisionState anchorDiv,
            List<DivisionState> active,
            float now,
            float expires,
            Set<DivisionState> tasked) {
        if (anchorDiv == null || !anchorDiv.isCombatEffective()) return;
        float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        float minStrayDist = 2800f * rScale;
        float maxRecallDist = getEffectiveReinforceMaxDist(engine) * 1.35f;
        DivisionState bestStray = null;
        float bestScore = -Float.MAX_VALUE;
        for (DivisionState d : active) {
            if (d == null || d == anchorDiv || tasked.contains(d)) continue;
            // Allow recalling even an unengaged `mainEffortDivision` if it has drifted into empty space
            // (`effectiveEngagementLevel < 0.08`, `localEnemyStrength < 3`) under `OPEN_FLOTILLA` or a major crisis!
            if (d == myGroup.mainEffortDivision
                    && myGroup.operationalAnchor == PermanentDivisionManager.OperationalAnchor.BATTLE_LINE
                    && anchorDiv != myGroup.crisisDivision) {
                continue;
            }
            if (d.archetype == null || !d.archetype.isHeavyLineArchetype()) continue;
            if (d.archetype.isCarrierArchetype() || d.archetype == DivisionArchetype.SERVICE_GROUP) continue;
            if (d.currentIntent != null && d.currentIntent.isWithdrawalOrBreakout()) continue;
            if (d.avgFluxLevel >= 0.48f) continue;
            if (d.effectiveEngagementLevel >= 0.12f || d.firepowerInRangeUptime >= 0.08f
                    || d.localEnemyStrength >= Math.max(12f, d.getLiveTsfPower() * 0.22f)) {
                continue;
            }
            // Never yank a wing battleline division sideways across the front if an enemy division is already
            // within 2,500u / 1.75x standoff of its own wing! Only recall divisions marching in empty space.
            float dNearestEnemy = OtcAI.distanceToNearestEnemyDivision(engine, d, enemyGroup);
            if (dNearestEnemy <= Math.max(2500f * rScale, d.standoffRange * 1.75f)) {
                continue;
            }
            float distToAnchor = DivisionUiWidgets.distance(d.centroid, anchorDiv.centroid);
            if (distToAnchor < minStrayDist || distToAnchor > maxRecallDist) continue;
            float isolationBonus = (d.friendlySpaceSupport < 4f || d.netSpaceControl <= 0f) ? 160f : 0f;
            float score = d.getLiveTsfPower() * 3.5f - distToAnchor * 0.10f + isolationBonus;
            if (score > bestScore) {
                bestScore = score;
                bestStray = d;
            }
        }
        if (bestStray != null) {
            bestStray.otcOrder.set(OtcOrderType.REINFORCE, null, anchorDiv, 0f, expires,
                    String.format("OTC: recall unengaged line to support \"%s\"", anchorDiv.displayName));
            tasked.add(bestStray);
            logOrder(engine, myGroup, "recall_stray:" + bestStray.id + ">" + anchorDiv.id, String.format(
                    "Recalling unengaged \"%s\" to support \"%s\" (engaged ratio %.0f%%).",
                    bestStray.displayName, anchorDiv.displayName, myGroup.otcEngagedMassFraction * 100f), now);
        }
    }

    private static void assignGeneralChase(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup,
            List<DivisionState> active,
            List<DivisionState> visibleEnemies,
            boolean endgameMopUp,
            float now,
            float expires,
            Set<DivisionState> tasked) {

        boolean isPursuitInterception = (myGroup.missionContext == DivisionModel.MissionContextType.INTERCEPTION);
        float effChaseLeash = getEffectiveChaseLeash(engine);
        float maxChaseLeash = isPursuitInterception ? Math.max(16000f, effChaseLeash * 3.5f) : effChaseLeash;
        boolean anyOrganizedEnemyVisible = false;
        for (DivisionState e : visibleEnemies) {
            if (e != null && e.isAbleCombatEffective()
                    && (e.id == null || !e.id.startsWith("unassigned_"))
                    && e.archetype != DivisionArchetype.SERVICE_GROUP) {
                anyOrganizedEnemyVisible = true;
                break;
            }
        }
        List<DivisionState> broken = new ArrayList<>();
        for (DivisionState e : visibleEnemies) {
            if (BattlefieldFirepowerEvaluator.isStationBastionDivision(e)) continue;
            if (!isPursuitInterception
                    && !endgameMopUp
                    && anyOrganizedEnemyVisible
                    && e.id != null
                    && e.id.startsWith("unassigned_")) {
                continue;
            }
            if ((isPursuitInterception || endgameMopUp || isVisiblyBroken(engine, myGroup.side, e))
                    && DivisionUiWidgets.distance(myGroup.fleetCentroid, OtcAI.getVisibleCentroidForSide(engine, myGroup.side, e))
                    < (endgameMopUp ? Math.max(maxChaseLeash, 12000f) : maxChaseLeash)) {
                broken.add(e);
            }
        }
        if (broken.isEmpty()) return;

        float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        int chasers = 0;
        int dynamicReducedCap = 2;
        if (!isPursuitInterception && !endgameMopUp && myGroup.otcTheaterForceRatio >= 1.65f && active.size() >= 5) {
            dynamicReducedCap = Math.min(active.size() - 1,
                    2 + (int) ((myGroup.otcTheaterForceRatio - 1.50f) * 1.8f));
        }
        int maxChasers = (isPursuitInterception || endgameMopUp) ? Math.max(4, active.size()) : dynamicReducedCap;
        float maxNearestDist = ((isPursuitInterception || endgameMopUp) ? 12000f : 4000f) * rScale;
        Map<DivisionState, Float> chaseFpByTarget = new HashMap<>();
        for (DivisionState e : broken) {
            chaseFpByTarget.put(e, e.committedFriendlyTsfAgainst);
        }
        boolean otherEnemyActive = !endgameMopUp && visibleEnemies.size() > 1;
        List<DivisionState> chaseCandidates = active;
        if (!isPursuitInterception && !endgameMopUp && myGroup.otcTheaterForceRatio >= 1.60f && active.size() >= 3) {
            chaseCandidates = new ArrayList<>(active);
            chaseCandidates.sort((a, b) -> {
                boolean aIdleExploit = (a.fleetRelativeRole == DivisionModel.FleetRelativeDivisionRole.INNER_EXPLOITATION
                        || a.fleetRelativeRole == DivisionModel.FleetRelativeDivisionRole.LIGHT_SCREEN_RECON)
                        && (a.unengagedFlankDwellSec >= 3.0f || a.effectiveEngagementLevel < 0.10f);
                boolean bIdleExploit = (b.fleetRelativeRole == DivisionModel.FleetRelativeDivisionRole.INNER_EXPLOITATION
                        || b.fleetRelativeRole == DivisionModel.FleetRelativeDivisionRole.LIGHT_SCREEN_RECON)
                        && (b.unengagedFlankDwellSec >= 3.0f || b.effectiveEngagementLevel < 0.10f);
                if (aIdleExploit != bIdleExploit) {
                    return aIdleExploit ? -1 : 1;
                }
                return 0;
            });
        }
        for (DivisionState d : chaseCandidates) {
            if (chasers >= maxChasers) break;
            if (tasked.contains(d) || (!endgameMopUp && d == myGroup.mainEffortDivision)) continue;
            if (d.archetype.isCarrierArchetype() || d.archetype == DivisionArchetype.SERVICE_GROUP) continue;
            if (!endgameMopUp && !d.isFastFlanker && d.pursuitSpawnZone == 0) continue;
            if (d.avgFluxLevel >= ((isPursuitInterception || endgameMopUp) ? 0.62f : 0.48f)) continue;
            // Never order an overmatched, encircled, or breaking-out division into General Chase!
            if (!isPursuitInterception) {
                if (d.currentIntent != null && d.currentIntent.isWithdrawalOrBreakout()) continue;
                if (d.localEnemyStrength > 6f && d.localForceRatio < 0.82f) continue;
                if (d.crossfireCordonIndex >= 0.42f || d.hasShipNeedingHelp) continue;
            }

            DivisionState nearest = null;
            float nearestDist = Float.MAX_VALUE;
            for (DivisionState e : broken) {
                float curFp = chaseFpByTarget.getOrDefault(e, 0f);
                // OTC Overkill guard on General Chase: do not send multiple divisions to chase a broken flank pack
                // that already has >= overkillCapTsf committed while other enemy divisions remain active!
                if (otherEnemyActive && curFp >= e.overkillCapTsf
                        && !(d.otcOrder.type == OtcOrderType.GENERAL_CHASE && d.otcOrder.targetEnemy == e)) {
                    continue;
                }
                Vector2f ePos = OtcAI.getVisibleCentroidForSide(engine, myGroup.side, e);
                if (!isPursuitInterception) {
                    // Do not chase into an active North/South-Center Enemy Reinforcement Gate or into TSF overmatch!
                    float gateDanger = BattlefieldFirepowerEvaluator.computeEnemySpawnCorridorDanger(myGroup, ePos);
                    if (gateDanger >= 0.32f) continue;
                    boolean alreadyChasingThis = d.otcOrder.type == OtcOrderType.GENERAL_CHASE && d.otcOrder.targetEnemy == e;
                    float minTsfToHold = alreadyChasingThis ? 0.54f : 0.72f;
                    float minEnemyFluxToOverride = alreadyChasingThis ? 0.40f : 0.65f;
                    float tsfRatio = BattlefieldFirepowerEvaluator.evaluateTsfEngagementRatio(engine, d, e, myGroup);
                    if (tsfRatio < minTsfToHold && e.avgFluxLevel < minEnemyFluxToOverride && !e.isUnableDivision) continue;
                }
                float dist = DivisionUiWidgets.distance(d.centroid, ePos);
                if (d.otcOrder.type == OtcOrderType.GENERAL_CHASE && d.otcOrder.targetEnemy == e) {
                    dist -= 1800f;
                }
                if (isPursuitInterception && d.pursuitSpawnZone != 0 && Math.signum(ePos.x) == d.pursuitSpawnZone) {
                    dist -= 800f;
                }
                if (e.archetype == DivisionArchetype.PHASE_DIVISION && d.archetype != DivisionArchetype.PHASE_DIVISION) {
                    dist += 1100f;
                }
                if (dist < nearestDist) {
                    nearestDist = dist;
                    nearest = e;
                }
            }
            if (nearest == null || nearestDist > maxNearestDist) continue;

            boolean newOrder = !(d.otcOrder.type == OtcOrderType.GENERAL_CHASE && d.otcOrder.targetEnemy == nearest);
            d.otcOrder.set(OtcOrderType.GENERAL_CHASE, nearest, null, 0f, expires, "OTC: general chase on \"" + nearest.displayName + "\"");
            if (myGroup.authority.allowsPositioning()) {
                d.otcOrder.orderedFormation = DivisionFormation.NONE;
            }
            tasked.add(d);
            chaseFpByTarget.put(nearest, chaseFpByTarget.getOrDefault(nearest, 0f) + d.getLiveTsfPower());
            chasers++;
            if (newOrder) {
                logOrder(engine, myGroup, "pursue:" + d.id + ">" + nearest.id, String.format(
                        "General chase: \"%s\" to pursue \"%s\" (leash %.0fu).", d.displayName, nearest.displayName, effChaseLeash), now);
            }
        }
    }

    /** Broken = what we can see of it is badly damaged, flux-locked, or running away. */
    private static boolean isVisiblyBroken(CombatEngineAPI engine, int observerSide, DivisionState e) {
        int visible = 0;
        int retreating = 0;
        float hullSum = 0f;
        float fluxSum = 0f;
        for (ShipAPI s : e.members) {
            if (s == null || !s.isAlive() || s.isHulk()) continue;
            if (!OtcAI.isShipVisibleToSide(engine, observerSide, s)) continue;
            visible++;
            hullSum += s.getHullLevel();
            fluxSum += s.getFluxLevel();
            if (s.isRetreating()) retreating++;
        }
        if (visible == 0) return false;
        return (hullSum / visible) < 0.50f
                || (fluxSum / visible) > 0.78f
                || retreating * 2 >= visible;
    }

    // ---------------------------------------------------------------------------------------------
    // Anchor & fix, target allocation, pincer flanks
    // ---------------------------------------------------------------------------------------------

    private static void distributeFire(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            List<DivisionState> active,
            List<DivisionState> visibleEnemies,
            float now,
            float expires,
            Set<DivisionState> tasked,
            Map<DivisionState, DivisionState> allocationOut) {

        if (visibleEnemies.isEmpty()) return;

        Map<DivisionState, Float> assignedFp = new HashMap<>();
        Map<DivisionState, Float> neededFp = new HashMap<>();
        DivisionState primary = myGroup.primaryThreatEnemyDivision;
        if (primary != null && !visibleEnemies.contains(primary)) primary = null;
        boolean prematureScoutContactOnly = !myGroup.mainBodyContactDeveloped
                && visibleEnemies.size() == 1
                && primary != null
                && !OtcAI.isPursuitBattle(engine, myGroup)
                && !OtcAI.isFullAssaultActive(engine, myGroup)
                && DivisionCommanderAI.isPrematureOpeningScoutStrikeTarget(
                        engine, myGroup, visibleEnemies, primary, now);
        for (DivisionState e : visibleEnemies) {
            // Concentrate overwhelming overmatch into the primary threat (Enemy Center of Gravity),
            // while scaling secondary/flank targets by their war-fighting threat weight (e.combatThreatWeight)
            // and capping at e.overkillCapTsf when multiple enemy divisions exist so we never pile 4 divisions
            // onto stray armed freighters on a flank!
            // Spec 01 C2-INV-18: When the ONLY spotted enemy is an opening light scout picket while the enemy main body
            // remains hidden in Fog of War (unspottedEnemyReserveDemandTsf), cap TSFC demand on that scout so 1 Van/Wing
            // division handles it while Center Anvil & opposite Wings hold their Battle Zone sectors!
            float threatW = Math.max(0.28f, e.combatThreatWeight);
            float primaryMult = (myGroup.authority == OtcAuthority.FIRE_DISTRIBUTION_ONLY) ? 3.50f : 2.65f;
            float mult = prematureScoutContactOnly ? 1.50f : ((e == primary) ? primaryMult : 1.35f);
            float rawNeed = OtcAI.getVisibleTsfPowerForSide(engine, myGroup.side, e) * threatW * mult;
            if (prematureScoutContactOnly && e.overkillCapTsf > 8f) {
                rawNeed = Math.min(rawNeed, Math.max(22f, e.overkillCapTsf));
            } else if (visibleEnemies.size() >= 2 && e != primary) {
                rawNeed = Math.min(rawNeed, e.overkillCapTsf);
            }
            neededFp.put(e, Math.max(8f, rawNeed));
            assignedFp.put(e, 0f);
        }
        // Divisions already committed elsewhere still count toward the enemy they are engaging
        for (DivisionState d : active) {
            if (tasked.contains(d) && d.otcOrder.targetEnemy != null && assignedFp.containsKey(d.otcOrder.targetEnemy)) {
                assignedFp.put(d.otcOrder.targetEnemy, assignedFp.get(d.otcOrder.targetEnemy) + d.getLiveTsfPower());
            }
        }

        boolean fullAssault = OtcAI.isFullAssaultActive(engine, myGroup);

        // Main Effort fixes the primary threat (or leads the spearhead in GRAND_WEDGE_SPEARHEAD / REFUSED_FLANK_OBLIQUE)
        // When Full Assault is ordered, divisions no longer adhere to multi-division formations or standoff fixing lines.
        boolean wedgeOrOblique = !fullAssault
                && (myGroup.activeFleetWideFormation == FleetWideFormation.GRAND_WEDGE_SPEARHEAD
                || myGroup.activeFleetWideFormation == FleetWideFormation.REFUSED_FLANK_OBLIQUE
                || myGroup.activeFleetWideFormation == FleetWideFormation.REFUSED_FLANK_LEFT)
                && active.size() >= 3;
        DivisionState main = myGroup.mainEffortDivision;
        DivisionState carrierAnchor = OtcAI.findPrimaryCarrierAnchorDivision(myGroup);
        boolean openFlotillaAnchor = myGroup.operationalAnchor == PermanentDivisionManager.OperationalAnchor.OPEN_FLOTILLA;
        // Spec 01 C2-INV-07 & C2-INV-14: Under Linear Warfare (`BATTLE_LINE`), a true Battleship/Battlecruiser Battle Line
        // IS the operational anchor; however, in battleship-less carrier-dominated task forces (>= 40% carrier strength),
        // cruiser/destroyer escorts maintain Carrier Screen cohesion rather than charging solo beyond friendly air cover.
        boolean hasCapitalBattleLine = false;
        float totalCarrierStrength = 0f;
        int totalFleetFighterBays = 0;
        for (DivisionState ad : active) {
            if (ad == null || ad.archetype == null) continue;
            if (ad.archetype == DivisionArchetype.BATTLESHIP_DIVISION
                    || ad.archetype == DivisionArchetype.MISSILE_BATTLESHIP_DIVISION
                    || ad.archetype == DivisionArchetype.BATTLECRUISER_DIVISION
                    || ad.archetype == DivisionArchetype.BATTLECARRIER_DIVISION) {
                hasCapitalBattleLine = true;
            }
            if (ad.archetype.isCarrierArchetype()) {
                totalCarrierStrength += ad.getLiveTsfPower();
                for (ShipAPI ms : ad.getAliveMembers()) {
                    if (ms != null && !ms.isFighter()) {
                        totalFleetFighterBays += Math.max(0, ms.getNumFighterBays());
                    }
                }
            }
        }
        boolean carrierDominatedNoBattleLine = !hasCapitalBattleLine
                && carrierAnchor != null
                && myGroup.totalFriendlyStrength > 1f
                && ((totalCarrierStrength / myGroup.totalFriendlyStrength) >= 0.30f || totalFleetFighterBays >= 12);
        boolean carrierScreenAnchor = carrierAnchor != null
                && ((myGroup.operationalAnchor != PermanentDivisionManager.OperationalAnchor.BATTLE_LINE
                        && (myGroup.operationalAnchor == PermanentDivisionManager.OperationalAnchor.CARRIER_SCREEN
                                || myGroup.engagementDiscipline == PermanentDivisionManager.EngagementDiscipline.CLOSE_SCREEN))
                || carrierDominatedNoBattleLine);
        boolean isPursuitInterception = (myGroup.missionContext == DivisionModel.MissionContextType.INTERCEPTION);
        boolean isRearguardEscape = (myGroup.missionContext == DivisionModel.MissionContextType.REARGUARD_ACTION);

        if (!fullAssault && main != null && main.isCombatEffective() && !tasked.contains(main) && primary != null) {
            float rScaleMain = CombatPhysicsProfile.getWeaponRangeScale(engine);
            Vector2f pVis = OtcAI.getVisibleCentroidForSide(engine, myGroup.side, primary);
            float dMainToScout = (pVis != null && main.centroid != null)
                    ? DivisionUiWidgets.distance(main.centroid, pVis)
                    : 0f;
            boolean mainHoldsCenterAnvilAgainstScout = prematureScoutContactOnly
                    && myGroup.authority.allowsPositioning()
                    && active.size() >= 3
                    && main.archetype != null
                    && main.archetype.isHeavyLineArchetype()
                    && dMainToScout > Math.max(1650f * rScaleMain, main.standoffRange * 1.45f);
            if (mainHoldsCenterAnvilAgainstScout) {
                computeMonotonicZoneMarchStation(engine, myGroup, main, main.otcOrder.station);
                main.otcOrder.set(OtcOrderType.MARCH_IN_ZONE, null, null, 0f, expires,
                        "OTC: Main Effort holds CENTER ANVIL advance (ignoring scout picket)");
                main.otcOrder.hasStation = true;
                tasked.add(main);
            } else {
                DivisionState anvilTarget = resolveMainEffortAnvilTarget(engine, myGroup, main, primary, visibleEnemies);
                assignMainEffortFixingOrder(
                        engine, myGroup, active, main, anvilTarget, carrierAnchor,
                        wedgeOrOblique, openFlotillaAnchor, carrierScreenAnchor,
                        isPursuitInterception, isRearguardEscape,
                        now, expires, tasked, allocationOut, assignedFp);
            }
        }

        // Remaining divisions: economy-of-force allocation; against a lone premature scout picket, allocate VAN/light
        // divisions first so 1 fast Van/Wing division brushes the scout while heavy wing cruisers hold their Battle Zones!
        List<DivisionState> pool = new ArrayList<>();
        for (DivisionState d : active) {
            if (!tasked.contains(d)) pool.add(d);
        }
        final boolean scoutFirstSort = prematureScoutContactOnly;
        Collections.sort(pool, new Comparator<DivisionState>() {
            @Override
            public int compare(DivisionState a, DivisionState b) {
                if (scoutFirstSort) {
                    boolean aVan = a.assignedBattleZone == DivisionModel.OtcBattleZoneType.VAN_RECON_SCREEN || a.isFastFlanker;
                    boolean bVan = b.assignedBattleZone == DivisionModel.OtcBattleZoneType.VAN_RECON_SCREEN || b.isFastFlanker;
                    if (aVan != bVan) return aVan ? -1 : 1;
                }
                return Float.compare(b.getLiveTsfPower(), a.getLiveTsfPower());
            }
        });

        boolean orchestratedAdvanceActive = OtcAI.isOrchestratedAdvanceActive(engine, myGroup, null);
        DivisionState sharedAlphaCarrierTarget = null;
        for (DivisionState d : pool) {
            boolean isCarrierDiv = DivisionCommanderAI.isCarrierStandoffPosture(d, now);
            // Spec 01 C2-INV-18: When the lone opening scout picket's TSFC demand is already satisfied by a Van/Wing
            // division and this surface division is > 1.55x standoff away, keep this division marching in its own
            // assigned Battle Zone rather than collapsing all wings onto one frigate!
            if (prematureScoutContactOnly
                    && !isCarrierDiv
                    && myGroup.authority.allowsPositioning()
                    && primary != null
                    && assignedFp.getOrDefault(primary, 0f) >= neededFp.getOrDefault(primary, 18f)) {
                Vector2f pPos = OtcAI.getVisibleCentroidForSide(engine, myGroup.side, primary);
                float dScout = (pPos != null && d.centroid != null) ? DivisionUiWidgets.distance(d.centroid, pPos) : Float.MAX_VALUE;
                if (dScout > Math.max(1700f, d.standoffRange * 1.55f) && d.localEnemyStrength < 6f) {
                    computeMonotonicZoneMarchStation(engine, myGroup, d, d.otcOrder.station);
                    String zLbl = (d.assignedBattleZone != null) ? d.assignedBattleZone.warroomLabel : "WING";
                    d.otcOrder.set(OtcOrderType.MARCH_IN_ZONE, null, null, 0f, expires,
                            "OTC: hold " + zLbl + " sector advance");
                    d.otcOrder.hasStation = true;
                    tasked.add(d);
                    continue;
                }
            }
            boolean isAlphaStrikeCarrier = isCarrierDiv
                    && DivisionCommanderAI.resolveActiveStrikeCraftMission(d, now) == StrikeCraftMissionType.ALPHA_STRIKE;
            if (isAlphaStrikeCarrier
                    && sharedAlphaCarrierTarget == null
                    && primary != null
                    && visibleEnemies.contains(primary)
                    && !DivisionCommanderAI.hasHigherPriorityVoidstrikeBiasTarget(
                            engine, myGroup.side, d, primary, visibleEnemies)) {
                sharedAlphaCarrierTarget = primary;
            }
            DivisionState best = (isAlphaStrikeCarrier && sharedAlphaCarrierTarget != null && sharedAlphaCarrierTarget.isCombatEffective())
                    ? sharedAlphaCarrierTarget
                    : selectBestRemainingForceTarget(
                            engine, myGroup, d, primary, active, visibleEnemies,
                            assignedFp, neededFp, isCarrierDiv);
            if (best == null) continue;
            if (isAlphaStrikeCarrier && sharedAlphaCarrierTarget == null) {
                sharedAlphaCarrierTarget = best;
            }

            String orderReason;
            if (myGroup.authority == OtcAuthority.FIRE_DISTRIBUTION_ONLY) {
                orderReason = "OTC: primary fire designated on \"" + best.displayName + "\"";
            } else if (myGroup.activeOperationalGeometry == DivisionModel.OtcOperationalGeometry.CONVERGENT_WOLFPACKS
                    && d.wolfpackCellIndex >= 0) {
                orderReason = "OTC: Action Group " + (d.wolfpackCellIndex + 1)
                        + (d.wolfpackLureRole ? " lure-and-kite \"" : " crossfire strike \"")
                        + best.displayName + "\"";
            } else if (myGroup.activeOperationalGeometry == DivisionModel.OtcOperationalGeometry.CRUSHED_WING_OBLIQUE
                    && (d.isCrushedWingStrike || d.isRefusedWingScreen)) {
                orderReason = d.isRefusedWingScreen
                        ? ("OTC: refused flank screen vs \"" + best.displayName + "\"")
                        : ("OTC: weighted wing attack on \"" + best.displayName + "\"");
            } else if (myGroup.authority == OtcAuthority.COMMAND_BY_NEGATION) {
                orderReason = "OTC: free hunt - \"" + best.displayName + "\"";
            } else {
                orderReason = "OTC: fire distribution, engage \"" + best.displayName + "\"";
            }
            d.otcOrder.set(OtcOrderType.ENGAGE_ASSIGNED, best, null, 0f, expires, orderReason);
            d.otcOrder.hasStation = false;
            applySupportingDivisionStationOverrides(
                    engine, myGroup, d, main, best, primary, carrierAnchor,
                    carrierScreenAnchor, wedgeOrOblique, orchestratedAdvanceActive,
                    isPursuitInterception, isRearguardEscape, now);

            tasked.add(d);
            allocationOut.put(d, best);
            float weight = d.archetype.isCarrierArchetype() ? 0.5f : 1f;
            assignedFp.put(best, assignedFp.get(best) + d.getLiveTsfPower() * weight);
        }
    }

    private static boolean isLightScreenDivision(DivisionState d) {
        if (d == null || d.archetype == null) return false;
        DivisionArchetype arch = d.archetype;
        return arch.isFrigateArchetype()
                || arch.isDestroyerArchetype()
                || arch == DivisionArchetype.PHASE_DIVISION
                || arch == DivisionArchetype.MISSILE_PHASE_DIVISION;
    }

    /**
     * Prevents Heavy Line Anvils (Battleship / Battlecruiser / Line Cruiser divisions) from breaking their battleline
     * to chase nimble Frigate/Destroyer pickets while enemy Capital, Cruiser, or Carrier divisions remain on the field,
     * and applies incumbent hysteresis so the Line of Battle holds a steady fixing bearing.
     */
    private static DivisionState resolveMainEffortAnvilTarget(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            DivisionState main,
            DivisionState primary,
            List<DivisionState> visibleEnemies) {
        if (main == null || primary == null || visibleEnemies == null || visibleEnemies.isEmpty()) {
            return primary;
        }
        boolean mainIsHeavyLine = main.archetype != null && main.archetype.isHeavyLineArchetype();
        if (!mainIsHeavyLine) {
            return primary;
        }

        float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        float maxAnvilReach = Math.max(4800f * rScale, main.standoffRange * 2.5f);

        // 1. Incumbent Anvil stickiness: keep fixing our current heavy/cruiser target unless primary is far stronger
        DivisionState currentTarget = (main.otcOrder != null
                && (main.otcOrder.type == OtcOrderType.FORM_LINE || main.otcOrder.type == OtcOrderType.ENGAGE_ASSIGNED))
                ? main.otcOrder.targetEnemy
                : null;
        if (currentTarget != null
                && currentTarget != primary
                && visibleEnemies.contains(currentTarget)
                && currentTarget.isCombatEffective()
                && !isLightScreenDivision(currentTarget)
                && !isVisiblyBroken(engine, myGroup.side, currentTarget)) {
            Vector2f curPos = OtcAI.getVisibleCentroidForSide(engine, myGroup.side, currentTarget);
            if (curPos != null && DivisionUiWidgets.distance(main.centroid, curPos) <= maxAnvilReach) {
                float curW = OtcAI.getVisibleTsfPowerForSide(engine, myGroup.side, currentTarget)
                        * Math.max(0.4f, currentTarget.combatThreatWeight);
                float priW = OtcAI.getVisibleTsfPowerForSide(engine, myGroup.side, primary)
                        * Math.max(0.4f, primary.combatThreatWeight);
                if (isLightScreenDivision(primary) || priW < curW * 1.45f) {
                    return currentTarget;
                }
            }
        }

        // 2. Heavy-vs-Heavy discipline: if `primary` is a Frigate/Destroyer screen, prefer a visible enemy Capital/Cruiser/Carrier
        float now = (engine != null) ? engine.getTotalElapsedTime(false) : 0f;
        boolean closeActionMain = DivisionCommanderAI.resolveActiveMission(main, now)
                == PermanentDivisionManager.DivisionMissionType.CLOSE_ACTION;
        if (isLightScreenDivision(primary)) {
            DivisionState bestHeavy = null;
            float bestScore = -1f;
            for (int i = 0, n = visibleEnemies.size(); i < n; i++) {
                DivisionState e = visibleEnemies.get(i);
                if (e == null || !e.isCombatEffective() || isLightScreenDivision(e)
                        || e.archetype == DivisionArchetype.SERVICE_GROUP) {
                    continue;
                }
                Vector2f ePos = OtcAI.getVisibleCentroidForSide(engine, myGroup.side, e);
                if (ePos == null) continue;
                float dist = DivisionUiWidgets.distance(main.centroid, ePos);
                if (dist > maxAnvilReach) continue;
                float fp = OtcAI.getVisibleTsfPowerForSide(engine, myGroup.side, e) * Math.max(0.4f, e.combatThreatWeight);
                float score = fp / (1.0f + dist / (2800f * rScale));
                if (score > bestScore) {
                    bestScore = score;
                    bestHeavy = e;
                }
            }
            if (bestHeavy != null) {
                return bestHeavy;
            }
        } else if (closeActionMain && rScale > 1.25f) {
            // 3. CLOSE_ACTION Vanguard Breakthrough: if `primary` is a rear-echelon heavy anvil well outside our gun
            //    envelope while a closer enemy Capital/Cruiser combat division stands directly in front of our advance,
            //    engage and smash the closer frontline heavy/cruiser division first rather than parking south of the brawl!
            Vector2f priPos = OtcAI.getVisibleCentroidForSide(engine, myGroup.side, primary);
            float priDist = (priPos != null) ? DivisionUiWidgets.distance(main.centroid, priPos) : 0f;
            float gunReach = Math.max(1200f * rScale, main.avgEngageRange);
            if (priDist > gunReach * 1.45f) {
                DivisionState closerFrontline = null;
                float bestFrontScore = -1f;
                for (int i = 0, n = visibleEnemies.size(); i < n; i++) {
                    DivisionState e = visibleEnemies.get(i);
                    if (e == null || e == primary || !e.isCombatEffective() || isLightScreenDivision(e)
                            || e.archetype == DivisionArchetype.SERVICE_GROUP
                            || isVisiblyBroken(engine, myGroup.side, e)) {
                        continue;
                    }
                    Vector2f ePos = OtcAI.getVisibleCentroidForSide(engine, myGroup.side, e);
                    if (ePos == null) continue;
                    float d = DivisionUiWidgets.distance(main.centroid, ePos);
                    if (d + 1600f * rScale < priDist && d <= gunReach * 1.65f) {
                        float fp = OtcAI.getVisibleTsfPowerForSide(engine, myGroup.side, e) * Math.max(0.4f, e.combatThreatWeight);
                        float sc = fp / (1.0f + d / (1800f * rScale));
                        if (sc > bestFrontScore) {
                            bestFrontScore = sc;
                            closerFrontline = e;
                        }
                    }
                }
                if (closerFrontline != null) {
                    return closerFrontline;
                }
            }
        }
        return primary;
    }

    private static void assignMainEffortFixingOrder(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            List<DivisionState> active,
            DivisionState main,
            DivisionState primary,
            DivisionState carrierAnchor,
            boolean wedgeOrOblique,
            boolean openFlotillaAnchor,
            boolean carrierScreenAnchor,
            boolean isPursuitInterception,
            boolean isRearguardEscape,
            float now,
            float expires,
            Set<DivisionState> tasked,
            Map<DivisionState, DivisionState> allocationOut,
            Map<DivisionState, Float> assignedFp) {

        Vector2f primaryPos = OtcAI.getVisibleCentroidForSide(engine, myGroup.side, primary);
        boolean endgameMopUp = OtcAI.isEndgameMopUpActive(engine, myGroup, null, now);
        boolean primaryFleeing = (isPursuitInterception
                && (primary.isUnableDivision
                || primary.retreatingFraction >= 0.35f
                || DivisionState.isDivisionEscapingInPursuit(engine, primary)))
                || primary.archetype == DivisionArchetype.SERVICE_GROUP;
        boolean mainIsStandoffCarrier = isFragileStandoffCarrierDivision(main);
        boolean mainIsPhase = main.archetype != null && main.archetype.isPhaseArchetype();
        if (endgameMopUp
                && !BattlefieldFirepowerEvaluator.isStationBastionDivision(primary)
                && !main.archetype.isCarrierArchetype()
                && main.archetype != DivisionArchetype.SERVICE_GROUP
                && myGroup.authority.allowsRetasking()
                && main.avgFluxLevel < 0.62f) {
            boolean newChaseOrder = !(main.otcOrder.type == OtcOrderType.GENERAL_CHASE && main.otcOrder.targetEnemy == primary);
            main.otcOrder.set(OtcOrderType.GENERAL_CHASE, primary, null, 0f, expires,
                    "OTC: general chase on \"" + primary.displayName + "\"");
            main.otcOrder.orderedFormation = DivisionFormation.NONE;
            main.otcOrder.hasStation = false;
            tasked.add(main);
            allocationOut.put(main, primary);
            assignedFp.put(primary, assignedFp.get(primary) + main.getLiveTsfPower());
            if (newChaseOrder) {
                logOrder(engine, myGroup, "pursue:" + main.id + ">" + primary.id, String.format(
                        "General chase: \"%s\" to pursue \"%s\".", main.displayName, primary.displayName), now);
            }
            return;
        }
        boolean singleDestroyerLine = active.size() <= 1
                && main.archetype != null
                && main.archetype.isDestroyerArchetype();
        boolean mainIsHeavyLine = (main.archetype != null && main.archetype.isHeavyLineArchetype())
                || singleDestroyerLine;
        boolean flotillaSkirmishNoStaticLine = mainIsStandoffCarrier || mainIsPhase || openFlotillaAnchor;

        // Keep the Main Effort steady as the fixing Anvil during Hammer & Anvil, Double Envelopment, Crossing
        // the T, and Kill-Box setpieces; only surge onto EXECUTE_STRIKE during Echeloned Wave Breach or once breaking.
        boolean strikeExecuting = isStrikeExecutingOn(myGroup, primary)
                && myGroup.strikePlan != null
                && !myGroup.strikePlan.participants.isEmpty();
        MultiDivisionSetpiece activeSp = (myGroup.strikePlan != null && myGroup.strikePlan.setpieceType != null)
                ? myGroup.strikePlan.setpieceType
                : MultiDivisionSetpiece.NONE;
        boolean enemyBreakingUnderStrike = primary.effectiveHpRatio < 0.52f || primary.avgFluxLevel >= 0.65f;
        boolean mainPressesHomeWithStrike = strikeExecuting
                && !primaryFleeing
                && !main.archetype.isCarrierArchetype()
                && main.avgFluxLevel < 0.62f
                && main.effectiveHpRatio >= 0.58f
                && (activeSp == MultiDivisionSetpiece.ECHELONED_WAVE_BREACH || enemyBreakingUnderStrike);

        boolean fireDistOnly = (myGroup.authority == OtcAuthority.FIRE_DISTRIBUTION_ONLY);
        // Spec 01 C2-INV-34: COMMAND_BY_NEGATION (!isBinding()) must not issue binding FORM_LINE orders
        // or override the Main Effort's station point — issue advisory ENGAGE_ASSIGNED with hasStation = false.
        boolean nonBindingAuth = (myGroup.authority != null && !myGroup.authority.isBinding());
        OtcOrderType mainOrderType = (nonBindingAuth || primaryFleeing || flotillaSkirmishNoStaticLine)
                ? OtcOrderType.ENGAGE_ASSIGNED
                : (mainPressesHomeWithStrike ? OtcOrderType.EXECUTE_STRIKE : OtcOrderType.FORM_LINE);
        boolean newOrder = !(main.otcOrder.type == mainOrderType && main.otcOrder.targetEnemy == primary);
        String mainFlotillaReason = (myGroup.activeOperationalGeometry == DivisionModel.OtcOperationalGeometry.CONVERGENT_WOLFPACKS
                && main.wolfpackCellIndex >= 0)
                ? ("OTC: Action Group " + (main.wolfpackCellIndex + 1)
                        + (main.wolfpackLureRole ? " lure-and-kite \"" : " crossfire strike \"")
                        + primary.displayName + "\"")
                : ("OTC: Flotilla lead, skirmish \"" + primary.displayName + "\"");
        main.otcOrder.set(mainOrderType, primary, null, 0f, expires,
                fireDistOnly
                        ? ("OTC: designate primary target \"" + primary.displayName + "\"")
                        : (primaryFleeing
                        ? ("OTC: Main Effort, intercept and pin \"" + primary.displayName + "\"")
                        : (flotillaSkirmishNoStaticLine
                        ? mainFlotillaReason
                        : (nonBindingAuth
                        ? ("OTC: Main Effort advisory target \"" + primary.displayName + "\"")
                        : (mainPressesHomeWithStrike
                        ? ("OTC: Main Effort, press home on \"" + primary.displayName + "\"")
                        : ("OTC: Main Effort, form the line on \"" + primary.displayName + "\""))))));

        if (wedgeOrOblique && myGroup.authority != OtcAuthority.COMMAND_BY_NEGATION
                && myGroup.authority.allowsPositioning()) {
            main.otcOrder.orderedFormation = DivisionFormation.FORWARD_WEDGE;
        } else if (myGroup.authority == OtcAuthority.POSITIVE_CONTROL
                && !flotillaSkirmishNoStaticLine
                && (main.doctrinalFormation == null || main.doctrinalFormation == DivisionFormation.NONE)) {
            main.otcOrder.orderedFormation = DivisionFormation.LINE_ABREAST;
        }

        if (myGroup.authority.allowsPositioning()
                && !nonBindingAuth
                && !primaryFleeing
                && !flotillaSkirmishNoStaticLine) {
            computeMainEffortFixingStation(
                    engine, myGroup, main, primary, primaryPos, carrierAnchor,
                    wedgeOrOblique, carrierScreenAnchor, isPursuitInterception, isRearguardEscape,
                    now, main.otcOrder.station);
            main.otcOrder.hasStation = true;
        } else {
            main.otcOrder.hasStation = false;
        }

        tasked.add(main);
        allocationOut.put(main, primary);
        assignedFp.put(primary, assignedFp.get(primary) + main.getLiveTsfPower());
        if (newOrder && mainOrderType == OtcOrderType.FORM_LINE) {
            logOrder(engine, myGroup, "fix:" + main.id + ">" + primary.id, String.format(
                    "Main Effort \"%s\" to form the line on \"%s\" and fix it.", main.displayName, primary.displayName), now);
        } else if (newOrder && fireDistOnly) {
            logOrder(engine, myGroup, "desig:" + main.id + ">" + primary.id, String.format(
                    "Designating \"%s\" as primary target for Main Effort \"%s\".", primary.displayName, main.displayName), now);
        }
    }

    private static void computeMainEffortFixingStation(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            DivisionState main,
            DivisionState primary,
            Vector2f primaryPos,
            DivisionState carrierAnchor,
            boolean wedgeOrOblique,
            boolean carrierScreenAnchor,
            boolean isPursuitInterception,
            boolean isRearguardEscape,
            float now,
            Vector2f outStation) {

        float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        boolean closeActionMain = main.archetype != null
                && !main.archetype.isCarrierArchetype()
                && !main.archetype.isMissileArchetype()
                && DivisionCommanderAI.resolveActiveMission(main, now)
                        == PermanentDivisionManager.DivisionMissionType.CLOSE_ACTION;
        Vector2f refOrigin = ((rScale > 1.25f || closeActionMain) && main.centroid != null)
                ? main.centroid
                : myGroup.fleetCentroid;
        float dx = refOrigin.x - primaryPos.x;
        float dy = refOrigin.y - primaryPos.y;
        float len = (float) Math.sqrt(dx * dx + dy * dy);
        if (len < 1f) {
            dx = 0f;
            dy = (myGroup.side == 0) ? -1f : 1f;
            len = 1f;
        }
        float effStandoff = PermanentDivisionManager.resolveEffectiveCombatGunStandoff(main, now);
        float hold = Math.max(500f, effStandoff * (isPursuitInterception ? 0.68f : 0.9f));
        if (closeActionMain && !main.hasExplicitCustomStandoff) {
            float shortBat = (main.minMainBatteryRange > 350f) ? main.minMainBatteryRange : main.avgEngageRange;
            if (shortBat > 350f) {
                if (rScale > 1.25f || main.minMainBatteryRange > 1650f) {
                    hold = Math.min(hold, Math.max(520f, shortBat * 0.68f));
                } else if (effStandoff > shortBat * 0.88f) {
                    hold = Math.min(hold, Math.max(580f, shortBat * 0.78f));
                }
            }
        }
        if (BattlefieldFirepowerEvaluator.isStationBastionDivision(primary)
                && !main.archetype.isCarrierArchetype()
                && main.avgEngageRange > 250f) {
            float gunReach = Math.max(560f, main.avgEngageRange * 0.86f)
                    + Math.min(260f, Math.max(0f, primary.spreadRadius - 180f) * 0.55f);
            hold = Math.min(hold, gunReach);
        }
        if (wedgeOrOblique && myGroup.forceRatio >= 1.12f) {
            hold = Math.max(400f, hold * 0.78f);
        }
        if (myGroup.engagedDivisionCount >= 1
                && !myGroup.mainEffortEngaged
                && myGroup.forceRatio >= 0.88f) {
            hold = Math.max(460f, hold * 0.78f);
        }
        float stX = primaryPos.x + dx / len * hold;
        float stY = primaryPos.y + dy / len * hold;

        if (myGroup.organizationRatio < 0.65f && myGroup.friendlyIndependentTsf >= 15f) {
            float indepBlend = Math.min(0.45f, (0.68f - myGroup.organizationRatio) * 0.70f);
            stX = stX * (1f - indepBlend) + myGroup.independentCentroid.x * indepBlend;
            stY = stY * (1f - indepBlend) + myGroup.independentCentroid.y * indepBlend;
        }
        if (isRearguardEscape
                || myGroup.forceRatio < 0.84f
                || myGroup.activeFleetWideFormation == FleetWideFormation.FLEET_PROTECTIVE_BASTION) {
            float retreatDirY = OtcAI.getBattleGroupRetreatDirY(myGroup);
            stY += retreatDirY * (isRearguardEscape ? 320f : 140f);
        }
        if (carrierScreenAnchor
                && main != carrierAnchor
                && !isPursuitInterception
                && !isRearguardEscape
                && myGroup.currentPhase != BattlePhase.GENERAL_CHASE
                && carrierAnchor.centroid != null
                && carrierAnchor.getLiveTsfPower() >= Math.max(18f, myGroup.totalFriendlyStrength * 0.22f)
                && (main.localEnemyStrength < 12f || main.localForceRatio < 1.25f)) {
            float maxScreenLead = ((myGroup.engagementDiscipline == PermanentDivisionManager.EngagementDiscipline.CLOSE_SCREEN)
                    ? 1150f
                    : 1450f) * rScale;
            float cDistToPrimary = DivisionUiWidgets.distance(carrierAnchor.centroid, primaryPos);
            if (cDistToPrimary > maxScreenLead + 320f * rScale) {
                float cdx = stX - carrierAnchor.centroid.x;
                float cdy = stY - carrierAnchor.centroid.y;
                float cDist = (float) Math.sqrt(cdx * cdx + cdy * cdy);
                if (cDist > maxScreenLead) {
                    float tx = primaryPos.x - carrierAnchor.centroid.x;
                    float ty = primaryPos.y - carrierAnchor.centroid.y;
                    float tLen = (float) Math.sqrt(tx * tx + ty * ty);
                    if (tLen > 1f) {
                        stX = carrierAnchor.centroid.x + (tx / tLen) * maxScreenLead;
                        stY = carrierAnchor.centroid.y + (ty / tLen) * maxScreenLead;
                    }
                }
            }
        }
        outStation.set(stX, stY);
    }

    private static DivisionState selectBestRemainingForceTarget(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            DivisionState d,
            DivisionState primary,
            List<DivisionState> active,
            List<DivisionState> visibleEnemies,
            Map<DivisionState, Float> assignedFp,
            Map<DivisionState, Float> neededFp,
            boolean isCarrierDiv) {

        DivisionState previous = (d.otcOrder.type == OtcOrderType.ENGAGE_ASSIGNED || d.otcOrder.type == OtcOrderType.FLANK)
                ? d.otcOrder.targetEnemy : null;
        Vector2f prevPos = (previous != null && visibleEnemies.contains(previous) && previous.isCombatEffective())
                ? OtcAI.getVisibleCentroidForSide(engine, myGroup.side, previous)
                : null;
        float prevDist = (prevPos != null) ? DivisionUiWidgets.distance(d.centroid, prevPos) : Float.MAX_VALUE;
        float prevBearingDeg = (prevPos != null)
                ? CombatPhysicsProfile.fastAtan2Deg(prevPos.y - d.centroid.y, prevPos.x - d.centroid.x)
                : Float.NaN;
        float divTurnRateDegPerSec = estimateDivisionTurnRateDegPerSec(d);
        boolean anyOtherUnderCap = false;
        boolean anyOrganizedCombatEnemy = false;
        for (DivisionState otherE : visibleEnemies) {
            if (otherE != null && otherE.isAbleCombatEffective()
                    && otherE.archetype != DivisionArchetype.SERVICE_GROUP
                    && otherE.combatThreatWeight > 0.55f
                    && (otherE.id == null || !otherE.id.startsWith("unassigned_"))) {
                anyOrganizedCombatEnemy = true;
            }
            if (visibleEnemies.size() >= 2 && assignedFp.getOrDefault(otherE, 0f) < neededFp.getOrDefault(otherE, 10f)) {
                anyOtherUnderCap = true;
            }
        }

        DivisionState best = null;
        DivisionState recovery = null;
        float recoveryDist = Float.MAX_VALUE;
        float bestScore = -Float.MAX_VALUE;
        for (DivisionState e : visibleEnemies) {
            Vector2f ePos = OtcAI.getVisibleCentroidForSide(engine, myGroup.side, e);
            float need = Math.max(4f, neededFp.get(e));
            float have = assignedFp.get(e);
            float dist = DivisionUiWidgets.distance(d.centroid, ePos);
            float rawVisFp = OtcAI.getVisibleTsfPowerForSide(engine, myGroup.side, e);
            float threatW = Math.max(0.28f, e.combatThreatWeight);
            float visFp = rawVisFp * threatW;
            boolean targetOverkilled = anyOtherUnderCap && (have >= need || e.isOverkilled);

            float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
            float normDist = dist / rScale;
            float score = -normDist * (normDist > 1500f ? 0.62f : 0.48f);
            // Spec 01 C2-INV-36: the division's own TSFC marginal exchange against e (surface warship divisions);
            // concentration pulls count only to the extent it can trade with the target.
            boolean exchangeSurface = !isCarrierDiv && d.archetype != null && d.archetype != DivisionArchetype.SERVICE_GROUP;
            float exX = 1f;
            float exP = 1f;
            if (exchangeSurface) {
                exX = BattlefieldFirepowerEvaluator.evaluateMarginalExchange(engine, d, e, myGroup, false);
                exP = BattlefieldFirepowerEvaluator.MARGINAL_EXCHANGE_OUT[1];
            }
            float exV = exchangeSurface ? BattlefieldFirepowerEvaluator.computeExchangeViability(exX, exP) : 1f;
            if (e == previous && !targetOverkilled) {
                if (dist <= 2500f * rScale) {
                    score += 320f;
                }
                // Active Gun-Engagement Lock: keep combat divisions focused on an enemy already inside live gun reach
                // instead of whipping targets every few seconds across overlapping multi-division firefights!
                if (!isCarrierDiv && dist <= Math.max(1350f * rScale, d.avgEngageRange * 1.15f)) {
                    score += 380f;
                }
            } else if (!isCarrierDiv && !Float.isNaN(prevBearingDeg)
                    && previous != null && !previous.isOverkilled
                    && prevDist <= Math.max(1850f * rScale, d.avgEngageRange * 1.25f)
                    && (d.incomingInRangeFirepower > 12f || d.localEnemyStrength >= 12f || prevDist <= d.avgEngageRange * 1.05f)) {
                float candBearingDeg = CombatPhysicsProfile.fastAtan2Deg(ePos.y - d.centroid.y, ePos.x - d.centroid.x);
                float slewDeg = Math.abs(shortestAngleDiffDeg(prevBearingDeg, candBearingDeg));
                if (slewDeg > 24f) {
                    float slewSec = (slewDeg - 24f) / Math.max(8f, divTurnRateDegPerSec);
                    score -= Math.min(520f, slewSec * 44f);
                }
            }
            if (e == primary) score += ((dist <= 2400f * rScale) ? 720f : 460f) * exV;
            if (e.archetype == DivisionArchetype.SERVICE_GROUP || threatW <= 0.55f) score -= 480f;
            // Prevent transient "Independent Contact 1..7" straggler clusters from constantly hijacking combat
            // divisions while organized enemy combat divisions remain active on the field (unless point-blank <= 950u).
            if (anyOrganizedCombatEnemy
                    && e != primary
                    && e.id != null && e.id.startsWith("unassigned_")
                    && dist > 950f * rScale) {
                score -= (rawVisFp < 26f) ? 540f : 310f;
            }

            if (myGroup.hasEnemyCenterOfGravity && visibleEnemies.size() >= 2) {
                float distToCog = DivisionUiWidgets.distance(ePos, myGroup.enemyCenterOfGravity) / rScale;
                float cogPull = Math.max(-340f, 180f - distToCog * 0.14f);
                score += (cogPull > 0f) ? cogPull * exV : cogPull;
            }
            float reliefBonusSum = 0f;
            float friendRefMass = Math.max(22f, myGroup.totalFriendlyStrength * 0.15f);
            for (DivisionState friendDiv : active) {
                if (friendDiv == null || friendDiv == d || !friendDiv.isAbleCombatEffective()) continue;
                boolean friendIsLightFrigate = friendDiv.archetype != null && friendDiv.archetype.isFrigateArchetype();
                if (friendIsLightFrigate && !friendDiv.hasShipNeedingHelp && friendDiv.avgFluxLevel < 0.62f) {
                    continue;
                }
                if (friendDiv.getLiveTsfPower() >= 18f
                        && friendDiv.localEnemyStrength >= 12f
                        && friendDiv.localForceRatio < 0.90f) {
                    float dFriend = DivisionUiWidgets.distance(friendDiv.centroid, ePos) / rScale;
                    if (dFriend <= 2050f) {
                        float urgency = Math.min(1.6f, Math.max(0.4f, 1.15f - friendDiv.localForceRatio));
                        float massShare = Math.min(1.0f, Math.max(0.30f, friendDiv.getLiveTsfPower() / friendRefMass));
                        reliefBonusSum += (2050f - dFriend) * 0.32f * urgency * massShare;
                    }
                }
            }
            score += Math.min(460f, reliefBonusSum) * exV;
            if (d.consentedWingSide != 0 && visibleEnemies.size() >= 2) {
                float latSide = Math.signum(ePos.x - myGroup.fleetCentroid.x);
                if (latSide == d.consentedWingSide) {
                    score += 240f;
                    // Spec 01 C2-INV-18: Dynamic TSFC Battle Zone Deficit Boost — fund our assigned Wing Zone when
                    // hostile TSFC inside that physical Wing Battle Zone genuinely overmatches friendly wing supply,
                    // excluding dedicated SCREEN escorts and active fleet Feigned Retreat lure maneuvers.
                    boolean isDedicatedScreenEscort = d.currentIntent == DivisionIntentType.TAKE_SCREENING_STATION
                            || d.mainMission == DivisionMissionType.SCREEN
                            || d.openingMission == DivisionMissionType.SCREEN;
                    float divLatX = (d.centroid != null) ? (d.centroid.x - myGroup.fleetCentroid.x) : 0f;
                    if (!isDedicatedScreenEscort
                            && !myGroup.fleetFeignedRetreatActive
                            && divLatX * latSide >= 0f
                            && visFp >= 22f) {
                        DivisionModel.OtcBattleZoneType wingZoneType = (d.consentedWingSide < 0)
                                ? DivisionModel.OtcBattleZoneType.PORT_WING_SECTOR
                                : DivisionModel.OtcBattleZoneType.STARBOARD_WING_SECTOR;
                        DivisionModel.OtcBattleZone wz = myGroup.battleZones[wingZoneType.ordinal()];
                        if (wz != null && wz.active
                                && wz.hostileTsfDemand >= 28f
                                && wz.hostileTsfDemand > wz.getEffectiveHorizonFriendlySupply() * 1.15f) {
                            score += 120f;
                        }
                    }
                } else if (latSide == -d.consentedWingSide && e != primary) {
                    score -= 280f;
                }
            }
            if (myGroup.friendlyIndependentTsf >= 12f && myGroup.organizationRatio < 0.75f) {
                float dIndep = DivisionUiWidgets.distance(myGroup.independentProjectedCentroid, ePos);
                if (dIndep <= 1750f) {
                    score += (1750f - dIndep) * 0.25f * (1f - myGroup.organizationRatio);
                }
            }
            if (e.enemyFeignedRetreatSuspicion >= 0.60f && visibleEnemies.size() > 1) {
                score -= 280f;
            }
            if (e.divisionNumber < 90 && e.stationKeepingRatio > 1.45f && threatW >= 0.65f) {
                score += 220f;
            }
            if (visFp >= 18f) {
                score += e.avgFluxLevel * 280f + (1.0f - e.avgHullLevel) * 260f;
            }
            if ((d.getLiveTsfPower() >= 20f || isCarrierDiv) && visFp < 18f && e != primary && anyOtherUnderCap) {
                score -= 560f;
            } else if (d.getLiveTsfPower() >= 32f && visFp >= 28f) {
                score += Math.min(280f, visFp * 3.5f) * exV;
            }
            if (isCarrierDiv) {
                score += DivisionCommanderAI.computeVoidstrikeTargetBiasAdjustment(
                        engine, myGroup.side, d, e, visibleEnemies);
            }
            if (BattlefieldFirepowerEvaluator.isDivisionUnderConvergence(myGroup, d)) {
                score += BattlefieldFirepowerEvaluator.computeConvergenceTargetScore(engine, d, e, myGroup) * 0.48f;
            } else {
                score += BattlefieldFirepowerEvaluator.computeHumanDirectionalSeamBonus(
                        d, e, ePos, dist, rawVisFp, 120f, 140f, 90f, 30f);
            }
            if (myGroup.activeOperationalGeometry == DivisionModel.OtcOperationalGeometry.CONVERGENT_WOLFPACKS
                    && d.wolfpackCellIndex >= 0 && d.wolfpackCellIndex < myGroup.wolfpackCellCount) {
                float dCellObj = DivisionUiWidgets.distance(ePos, myGroup.wolfpackCellTargetPoints[d.wolfpackCellIndex]) / rScale;
                if (dCellObj < 1700f) {
                    score += (1700f - dCellObj) * 0.11f;
                }
            } else if (myGroup.activeOperationalGeometry == DivisionModel.OtcOperationalGeometry.CRUSHED_WING_OBLIQUE
                    && d.isCrushedWingStrike && myGroup.crushedWingSide != 0 && visibleEnemies.size() >= 2) {
                float px = myGroup.echelonAxisY;
                float py = -myGroup.echelonAxisX;
                float eLat = (ePos.x - myGroup.echelonAnchor.x) * px + (ePos.y - myGroup.echelonAnchor.y) * py;
                if (eLat * myGroup.crushedWingSide > 120f) {
                    score += 175f;
                }
            }

            if (exchangeSurface) {
                score += BattlefieldFirepowerEvaluator.computeExchangeScoreTerm(exX, exP);
                score -= 340f * BattlefieldFirepowerEvaluator.clampVal((1f - exP) / 0.6f, 0f, 1f);
            }

            boolean skipCarrierOverkill = isCarrierDiv
                    && !DivisionCommanderAI.hasEqualOrHigherUnderCapBiasAlternative(
                            engine, myGroup.side, d, e, visibleEnemies);
            if (have < need) {
                score += 280f;
            } else if (anyOtherUnderCap && !skipCarrierOverkill) {
                float overRatio = have / Math.max(1f, need);
                score -= 1450f + 650f * (overRatio - 1f);
            } else if (!skipCarrierOverkill) {
                float overAllocPenalty = (visibleEnemies.size() >= 3) ? 160f : 320f;
                score -= overAllocPenalty * (have / need - 1f);
            }
            if (!Float.isFinite(score)) {
                if (best == null && dist < recoveryDist && DivisionCommanderAI.eligibleContactRecovery(engine, myGroup, d, e)) {
                    recoveryDist = dist;
                    recovery = e;
                }
            } else if (best == null || score > bestScore) {
                bestScore = score;
                best = e;
            }
        }
        if (best != null || recovery == null) return best;
        DivisionCombatLog.logContactRecovery(engine, d, recovery, "OTC: recovered visible contact");
        return recovery;
    }

    private static void applySupportingDivisionStationOverrides(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            DivisionState d,
            DivisionState main,
            DivisionState best,
            DivisionState primary,
            DivisionState carrierAnchor,
            boolean carrierScreenAnchor,
            boolean wedgeOrOblique,
            boolean orchestratedAdvanceActive,
            boolean isPursuitInterception,
            boolean isRearguardEscape,
            float now) {

        if (carrierScreenAnchor
                && myGroup.authority.allowsPositioning()
                && !d.archetype.isCarrierArchetype()
                && d.archetype != DivisionArchetype.SERVICE_GROUP
                && !isPursuitInterception
                && !isRearguardEscape
                && myGroup.currentPhase != BattlePhase.GENERAL_CHASE
                && carrierAnchor.centroid != null) {
            Vector2f bPos = OtcAI.getVisibleCentroidForSide(engine, myGroup.side, best);
            float maxScreenLead = (myGroup.engagementDiscipline == PermanentDivisionManager.EngagementDiscipline.CLOSE_SCREEN)
                    ? 1150f
                    : 1450f;
            float tx = bPos.x - carrierAnchor.centroid.x;
            float ty = bPos.y - carrierAnchor.centroid.y;
            float tLen = (float) Math.sqrt(tx * tx + ty * ty);
            if (tLen > maxScreenLead + 350f) {
                if (myGroup.activeOperationalGeometry == DivisionModel.OtcOperationalGeometry.CARRIER_GUIDED_BREAKWATER) {
                    // Spec 01 C2-INV-20: Place surface escorts along a 110-deg curved breakwater arc centered on
                    // carrierAnchor at exact radius maxScreenLead so multi-division screens fan across enemy approach
                    // bearings while preserving strict carrier screen distance!
                    int escIdx = 0;
                    int escTotal = 0;
                    for (int i = 0, n = myGroup.divisions.size(); i < n; i++) {
                        DivisionState od = myGroup.divisions.get(i);
                        if (od == null || !od.isCombatEffective() || od == main) continue;
                        if (od.archetype != null && (od.archetype.isCarrierArchetype() || od.archetype == DivisionArchetype.SERVICE_GROUP)) {
                            continue;
                        }
                        if (od == d) escIdx = escTotal;
                        escTotal++;
                    }
                    float arcOffDeg;
                    if (escTotal <= 1) {
                        float latSign = (d.fleetFormationWingSide != 0) ? d.fleetFormationWingSide : ((d.divisionNumber % 2 == 0) ? 1f : -1f);
                        arcOffDeg = -latSign * 22f;
                    } else {
                        float frac = ((float) escIdx / (float) (escTotal - 1)) * 2f - 1f; // -1..+1
                        arcOffDeg = frac * 52f;
                    }
                    float baseDeg = CombatPhysicsProfile.fastAtan2Deg(ty, tx);
                    float stDeg = baseDeg + arcOffDeg;
                    d.otcOrder.hasStation = true;
                    d.otcOrder.station.set(
                            carrierAnchor.centroid.x + CombatPhysicsProfile.fastCosDeg(stDeg) * maxScreenLead,
                            carrierAnchor.centroid.y + CombatPhysicsProfile.fastSinDeg(stDeg) * maxScreenLead);
                } else {
                    float latSign = (d.fleetFormationWingSide != 0) ? d.fleetFormationWingSide : ((d.divisionNumber % 2 == 0) ? 1f : -1f);
                    float perpX = -(ty / tLen);
                    float perpY = (tx / tLen);
                    d.otcOrder.hasStation = true;
                    d.otcOrder.station.set(
                            carrierAnchor.centroid.x + (tx / tLen) * maxScreenLead + perpX * latSign * 380f,
                            carrierAnchor.centroid.y + (ty / tLen) * maxScreenLead + perpY * latSign * 380f);
                }
            }
        }
        if ((wedgeOrOblique || orchestratedAdvanceActive)
                && myGroup.authority.allowsPositioning()
                && d.hasFleetFormationOffset
                && main != null
                && main.hasFleetFormationOffset
                && !d.isFastFlanker
                && !d.archetype.isCarrierArchetype()
                && d.archetype != DivisionArchetype.SERVICE_GROUP
                && DivisionCommanderAI.resolveActiveMission(d, now) != DivisionMissionType.ENVELOPMENT
                && DivisionCommanderAI.resolveActiveMission(d, now) != DivisionMissionType.SCOUTING) {
            Vector2f bPos = OtcAI.getVisibleCentroidForSide(engine, myGroup.side, best);
            float distToTarget = DivisionUiWidgets.distance(d.centroid, bPos);
            if (wedgeOrOblique) {
                if (d.fleetFormationWingSide < 0) {
                    d.otcOrder.orderedFormation = DivisionFormation.ECHELON_LEFT;
                } else if (d.fleetFormationWingSide > 0) {
                    d.otcOrder.orderedFormation = DivisionFormation.ECHELON_RIGHT;
                }
            }
            if ((best == primary || orchestratedAdvanceActive)
                    && myGroup.engagedDivisionCount == 0
                    && distToTarget > Math.max(1650f, d.standoffRange * 1.55f)) {
                float anchorX = main.otcOrder.hasStation ? main.otcOrder.station.x : main.centroid.x;
                float anchorY = main.otcOrder.hasStation ? main.otcOrder.station.y : main.centroid.y;
                float relX = d.fleetFormationOffset.x - main.fleetFormationOffset.x;
                float relY = d.fleetFormationOffset.y - main.fleetFormationOffset.y;
                d.otcOrder.hasStation = true;
                d.otcOrder.station.set(anchorX + relX, anchorY + relY);
            }
        }
    }

    private static void assignDoublingSides(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            List<DivisionState> active,
            Map<DivisionState, DivisionState> allocation,
            float now,
            float expires,
            Set<DivisionState> tasked) {

        DivisionState primary = myGroup.primaryThreatEnemyDivision;
        boolean mainIsFixing = myGroup.mainEffortDivision != null
                && myGroup.mainEffortDivision.otcOrder.type == OtcOrderType.FORM_LINE;
        boolean central = myGroup.authority == OtcAuthority.POSITIVE_CONTROL;

        // Flankers grouped by the enemy division they envelop
        Map<DivisionState, List<DivisionState>> flankersByTarget = new HashMap<>();
        int centralExtraFlankers = 0;
        for (DivisionState d : active) {
            OtcOrderType t = d.otcOrder.type;
            boolean free = !tasked.contains(d) || t == OtcOrderType.ENGAGE_ASSIGNED;
            if (!free || d == myGroup.mainEffortDivision || d.archetype.isCarrierArchetype()) continue;
            // Spec 01 C2-INV-20: Refused-Wing screens, Wolfpack Lure cells, and non-fast-flanker heavy divisions
            // inside Convergent Wolfpacks (e.g. Battlecruisers / Line Cruisers) keep their ENGAGE_ASSIGNED standoff
            // or crossfire-cell gunline orders rather than wrapping onto wide-arc FLANK orbits.
            if (d.isRefusedWingScreen || d.wolfpackLureRole) continue;
            if (myGroup.activeOperationalGeometry == DivisionModel.OtcOperationalGeometry.CONVERGENT_WOLFPACKS
                    && d.wolfpackCellIndex >= 0
                    && !d.isFastFlanker) {
                continue;
            }

            boolean flankMission = DivisionCommanderAI.resolveActiveMission(d, now) == DivisionMissionType.ENVELOPMENT;
            boolean centralFlanker = central && mainIsFixing && d.isFastFlanker && d.avgFluxLevel < 0.55f
                    && centralExtraFlankers < 2;
            boolean crushedOrWolfpackStrike = myGroup.authority.allowsPositioning()
                    && d.isFastFlanker
                    && d.avgFluxLevel < 0.56f
                    && ((myGroup.activeOperationalGeometry == DivisionModel.OtcOperationalGeometry.CRUSHED_WING_OBLIQUE
                            && d.isCrushedWingStrike)
                        || (myGroup.activeOperationalGeometry == DivisionModel.OtcOperationalGeometry.CONVERGENT_WOLFPACKS
                            && d.wolfpackCellIndex >= 0 && !d.wolfpackLureRole));
            if (!flankMission && !centralFlanker && !crushedOrWolfpackStrike) continue;
            if (!flankMission && !crushedOrWolfpackStrike) centralExtraFlankers++;

            DivisionState target = allocation.get(d);
            // Spec 01 C2-INV-36: with no allocation, default onto the primary threat only if this division can trade
            // with it (X x p >= 0.35).
            if (target == null && primary != null && primary.isCombatEffective()
                    && exchangeTimesCatch(engine, d, primary, myGroup) >= 0.35f) {
                target = primary;
            }
            // Keep existing flank target sticky unless it is no longer combat-effective, is overkilled while
            // another target was allocated by distributeFire, is a light frigate/phase pack while primary is a
            // heavier combat division, or a new target is >900u closer
            if (d.otcOrder.type == OtcOrderType.FLANK
                    && d.otcOrder.targetEnemy != null
                    && d.otcOrder.targetEnemy.isCombatEffective()
                    && OtcAI.isDivisionVisibleToSide(engine, myGroup.side, d.otcOrder.targetEnemy)) {
                DivisionState prevTarget = d.otcOrder.targetEnemy;
                boolean prevOverkilled = prevTarget.isOverkilled && target != null && target != prevTarget && !target.isOverkilled;
                // Spec 01 C2-INV-36: concentrate a flanker onto the primary threat whenever its exchange there is viable
                // (X x p >= 0.35); never into a ruinous fight (replaces the hull-class redirect).
                boolean betterPrimaryTrade = primary != null && primary != prevTarget && primary.isCombatEffective()
                        && exchangeTimesCatch(engine, d, primary, myGroup) >= BattlefieldFirepowerEvaluator.EXCHANGE_VIABLE_XP;
                if (!prevOverkilled
                        && !betterPrimaryTrade) {
                    float rScaleSticky = CombatPhysicsProfile.getWeaponRangeScale(engine);
                    Vector2f prevVisPos = OtcAI.getVisibleCentroidForSide(engine, myGroup.side, prevTarget);
                    Vector2f newVisPos = (target != null) ? OtcAI.getVisibleCentroidForSide(engine, myGroup.side, target) : null;
                    float dPrev = DivisionUiWidgets.distance(d.centroid, prevVisPos);
                    float dNew = (newVisPos != null) ? DivisionUiWidgets.distance(d.centroid, newVisPos) : Float.MAX_VALUE;
                    boolean engagedInGunArc = dPrev <= Math.max(1400f * rScaleSticky, d.avgEngageRange * 1.15f);
                    boolean largeBearingWhip = false;
                    if (engagedInGunArc && newVisPos != null && target != prevTarget) {
                        float prevAng = CombatPhysicsProfile.fastAtan2Deg(prevVisPos.y - d.centroid.y, prevVisPos.x - d.centroid.x);
                        float newAng = CombatPhysicsProfile.fastAtan2Deg(newVisPos.y - d.centroid.y, newVisPos.x - d.centroid.x);
                        largeBearingWhip = Math.abs(shortestAngleDiffDeg(prevAng, newAng)) > 40f;
                    }
                    if (target == null
                            || dPrev <= dNew + 900f * rScaleSticky
                            || largeBearingWhip) {
                        target = prevTarget;
                    }
                }
            }
            if (target == null || !target.isCombatEffective()) continue;
            boolean alreadyFlanking = d.currentIntent == DivisionIntentType.WORK_FLANK
                    || (d.otcOrder.type == OtcOrderType.FLANK && d.otcOrder.targetEnemy == target);
            if (!DivisionCommanderAI.canAcceptOtcFlankOrder(engine, d, target, myGroup, myGroup.authority, alreadyFlanking, now)) {
                continue;
            }
            // Never peel flanking divisions off onto an unorganized "Independent Contact" cluster while our primary
            // threat is an active organized enemy combat division!
            if (target.id != null && target.id.startsWith("unassigned_")
                    && primary != null && primary != target && primary.isCombatEffective()
                    && (primary.id == null || !primary.id.startsWith("unassigned_"))) {
                target = primary;
            }
            // Do not wrap flankers around an enemy division parked directly inside its own active North/South-Center
            // reinforcement gate, or light forces will be caught in the jaws of incoming 600 su/s enemy waves!
            Vector2f candTargetPos = OtcAI.getVisibleCentroidForSide(engine, myGroup.side, target);
            if (BattlefieldFirepowerEvaluator.computeEnemySpawnCorridorDanger(myGroup, candTargetPos) >= 0.45f) {
                continue;
            }
            // Skip wide FLANK doubling when a solo division (< 0.58) or a wing (< 0.36) faces an unengaged stronger
            // force before our main body joins battle.
            if (target.engagementLevel < 0.22f
                    && BattlefieldFirepowerEvaluator.evaluateTsfEngagementRatio(engine, d, target, myGroup)
                    < (active.size() <= 1 ? 0.58f : 0.36f)) {
                continue;
            }
            // Spec 01 C2-INV-36: doubling needs this division's own exchange against the target (X x p >= 0.35)
            // unless the target is collapsing (replaces the frigate-only 0.68 gate).
            boolean doublingTargetCollapsing = target.avgFluxLevel >= 0.62f || target.avgHullLevel < 0.52f;
            if (!doublingTargetCollapsing && exchangeTimesCatch(engine, d, target, myGroup) < 0.35f) {
                continue;
            }
            // Avoid wide-arc FLANK ("Doubling") orders against fast enemy Frigate/Phase skirmisher packs that are
            // themselves flanking (which causes two frigate divisions to circle each other in a wide-arc carousel);
            // let distributeFire's ENGAGE_ASSIGNED order stand so our fast divisions close directly into gun range!
            // Spec 01 C2-INV-36 (Time): a target that is itself flanking at no slower speed turns doubling into a
            // wide-arc carousel; the ENGAGE_ASSIGNED order stands instead (no redirect onto the primary threat).
            float doublingMySpd = Math.max(20f, d.weightedTimeSpeed > 1f ? d.weightedTimeSpeed : d.avgMaxSpeed);
            float doublingTgtSpd = Math.max(20f, target.weightedTimeSpeed > 1f ? target.weightedTimeSpeed : target.avgMaxSpeed);
            if (doublingTgtSpd >= doublingMySpd * 0.90f
                    && (target.currentIntent == DivisionIntentType.WORK_FLANK || !flankMission)) {
                continue;
            }
            // OTC Overkill cap on flankers: a low-threat auxiliary/flank pack (< 22 effective FP) needs at most 1 flanker
            // when primary threat is a different active enemy division, and primary/secondary divisions cap at 4/2 flankers
            // when multiple enemy combat divisions are allocated so 7 frigate divisions do not dogpile one target's flanks!
            List<DivisionState> existingForTarget = flankersByTarget.get(target);
            float targetEffFp = OtcAI.getVisibleTsfPowerForSide(engine, myGroup.side, target) * Math.max(0.28f, target.combatThreatWeight);
            if (existingForTarget != null && !existingForTarget.isEmpty()
                    && target != primary && primary != null && primary.isCombatEffective()
                    && (targetEffFp < 22f || target.isOverkilled)) {
                target = primary;
                existingForTarget = flankersByTarget.get(target);
            }
            int maxFlankersOnTarget = (target == primary) ? 4 : 3;
            if (existingForTarget != null && existingForTarget.size() >= maxFlankersOnTarget) {
                DivisionState altTarget = allocation.get(d);
                if (altTarget != null && altTarget != target && altTarget.isCombatEffective() && !altTarget.isOverkilled) {
                    List<DivisionState> altExisting = flankersByTarget.get(altTarget);
                    if (altExisting == null || altExisting.size() < 3) {
                        target = altTarget;
                    } else if (d.archetype != null && d.archetype.isFrigateArchetype()) {
                        continue; // leave surplus frigate pack on ENGAGE_ASSIGNED standoff fire support
                    }
                } else if (allocation.size() >= 2 && d.archetype != null && d.archetype.isFrigateArchetype()
                        && existingForTarget.size() >= maxFlankersOnTarget + 1) {
                    continue;
                }
            }
            List<DivisionState> list = flankersByTarget.get(target);
            if (list == null) {
                list = new ArrayList<>();
                flankersByTarget.put(target, list);
            }
            list.add(d);
        }

        for (Map.Entry<DivisionState, List<DivisionState>> entry : flankersByTarget.entrySet()) {
            DivisionState target = entry.getKey();
            List<DivisionState> flankers = entry.getValue();
            Vector2f tPos = OtcAI.getVisibleCentroidForSide(engine, myGroup.side, target);
            float ax = tPos.x - myGroup.fleetCentroid.x;
            float ay = tPos.y - myGroup.fleetCentroid.y;
            float aLen = (float) Math.sqrt(ax * ax + ay * ay);
            if (aLen < 1f) {
                ax = 0f;
                ay = (myGroup.side == 0) ? 1f : -1f;
                aLen = 1f;
            }
            float perpX = -ay / aLen;
            float perpY = ax / aLen;

            Collections.sort(flankers, new Comparator<DivisionState>() {
                @Override
                public int compare(DivisionState a, DivisionState b) {
                    return Float.compare(b.getLiveTsfPower(), a.getLiveTsfPower());
                }
            });

            // Count already-committed flank sides first (including persistent 45s flank memory across brief ToT/vent/reinforce orders)
            // so existing flankers never flip port <-> starboard across the battleline!
            int left = 0;
            int right = 0;
            for (DivisionState d : flankers) {
                float committed = 0f;
                if (d.otcOrder.type == OtcOrderType.FLANK && d.otcOrder.targetEnemy == target && d.otcOrder.flankSide != 0f) {
                    committed = d.otcOrder.flankSide;
                } else if (target.id != null
                        && target.id.equals(d.lastCommittedFlankTargetId)
                        && d.lastCommittedFlankSide != 0f
                        && (now - d.lastCommittedFlankTimestamp) <= 45.0f) {
                    committed = d.lastCommittedFlankSide;
                }
                if (committed > 0f) right++;
                else if (committed < 0f) left++;
            }

            // Item D: Check map-edge clearance on port (+perp) vs starboard (-perp) of the target division.
            // If one flank of the enemy division is pinched against a map edge (< 1050u clearance), avoid sending
            // flankers into the pinched wall gap; instead swing on the open flank to pin the enemy against the map edge!
            float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
            float portClearance = BattlefieldFirepowerEvaluator.computeDirectionalBoundaryClearance(
                    engine, tPos, perpX, perpY, 200f);
            float starboardClearance = BattlefieldFirepowerEvaluator.computeDirectionalBoundaryClearance(
                    engine, tPos, -perpX, -perpY, 200f);
            float flankSampleDist = 1350f * rScale;
            Vector2f portFlankSample = new Vector2f(tPos.x + perpX * flankSampleDist, tPos.y + perpY * flankSampleDist);
            Vector2f stbdFlankSample = new Vector2f(tPos.x - perpX * flankSampleDist, tPos.y - perpY * flankSampleDist);
            float portGateDanger = BattlefieldFirepowerEvaluator.computeEnemySpawnCorridorDanger(myGroup, portFlankSample);
            float stbdGateDanger = BattlefieldFirepowerEvaluator.computeEnemySpawnCorridorDanger(myGroup, stbdFlankSample);
            boolean portPinchedByWall = (portClearance < 1050f * rScale && starboardClearance > portClearance + 450f * rScale)
                    || (portGateDanger >= 0.28f && portGateDanger > stbdGateDanger + 0.16f);
            boolean starboardPinchedByWall = (starboardClearance < 1050f * rScale && portClearance > starboardClearance + 450f * rScale)
                    || (stbdGateDanger >= 0.28f && stbdGateDanger > portGateDanger + 0.16f);

            DivisionModel.OtcEngagementZone clash = myGroup.engagementForContact(target);
            float ezExposedSide = clash != null && clash.exposedFlankScore >= 18f
                    ? -clash.exposedEnemyFlankSide : 0f;
            int portAssignedOrdinal = 0;
            int stbdAssignedOrdinal = 0;
            for (DivisionState d : flankers) {
                float previous = 0f;
                if (d.otcOrder.type == OtcOrderType.FLANK && d.otcOrder.targetEnemy == target && d.otcOrder.flankSide != 0f) {
                    previous = d.otcOrder.flankSide;
                } else if (target.id != null
                        && target.id.equals(d.lastCommittedFlankTargetId)
                        && d.lastCommittedFlankSide != 0f
                        && (now - d.lastCommittedFlankTimestamp) <= 45.0f) {
                    previous = d.lastCommittedFlankSide;
                }
                float lateralOffset = (d.centroid.x - tPos.x) * perpX + (d.centroid.y - tPos.y) * perpY;
                float side;
                if (portPinchedByWall) {
                    side = -1f; // port is pinched against map wall -> envelop from starboard to pin enemy into port wall
                } else if (starboardPinchedByWall) {
                    side = 1f;  // starboard is pinched against map wall -> envelop from port to pin enemy into starboard wall
                } else if (myGroup.activeOperationalGeometry == DivisionModel.OtcOperationalGeometry.CRUSHED_WING_OBLIQUE
                        && d.isCrushedWingStrike && myGroup.crushedWingSide != 0) {
                    // Spec 01 C2-INV-20: Concentrate crushed-wing strike divisions onto the designated Open Flank!
                    side = (myGroup.crushedWingSide < 0) ? 1f : -1f;
                } else if (myGroup.activeOperationalGeometry == DivisionModel.OtcOperationalGeometry.CONVERGENT_WOLFPACKS
                        && d.wolfpackCellIndex >= 0 && myGroup.wolfpackCellCount >= 2) {
                    // Spec 01 C2-INV-20: Cell 0 works Port (+1), rightmost Cell works Starboard (-1) for convergent crossfire!
                    side = (d.wolfpackCellIndex == 0) ? 1f : -1f;
                } else if (previous != 0f) {
                    side = previous;
                } else {
                    // Spec 01 C2-INV-22: If this clash's active Engagement Zone exposes a weak enemy flank
                    // (exposedFlankScore >= 18f), prefer exploiting that exposed wing before falling back to
                    // established lateral offset or consented wing side.
                    // Zone sides use negative port; FLANK orders use positive port.
                    if (ezExposedSide != 0f) {
                        side = ezExposedSide;
                        if (side > 0f) right++;
                        else left++;
                    } else if (Math.abs(lateralOffset) >= 420f * rScale) {
                        // Already physically established >420u * rScale on one flank of this enemy division: stay on our current side
                        // instead of cutting diagonally across the gun line!
                        side = Math.signum(lateralOffset);
                        if (side > 0f) right++;
                        else left++;
                    } else {
                        // Consent: prefer the division's consented Grand Formation wing side so Port Wing flankers
                        // envelop the port flank (+1) and Starboard Wing flankers envelop the starboard flank (-1)
                        // without crossing the fleet's battleline!
                        float natural;
                        if (d.consentedWingSide != 0) {
                            natural = (d.consentedWingSide < 0) ? 1f : -1f;
                        } else {
                            natural = Math.signum(lateralOffset);
                        }
                        if (natural == 0f) natural = 1f;
                        side = natural;
                        // Balance newly assigned flankers across port and starboard
                        if (side > 0f && right > left) side = -1f;
                        else if (side < 0f && left > right) side = 1f;
                        if (side > 0f) right++;
                        else left++;
                    }
                }
                d.lastCommittedFlankSide = side;
                d.lastCommittedFlankTargetId = target.id;
                d.lastCommittedFlankTimestamp = now;

                // Spec 01 C2-INV-19: Dissolved-Flank Exploitation Release — when the enemy fleet is reduced
                // (>= 1.75x theater advantage) and an INNER_EXPLOITATION / LIGHT_SCREEN_RECON division has sat idle
                // out of gun range for >= 6.0s on a wing whose TSFC Battle Zone has dissolved or has zero enemy demand,
                // release it from wide FLANK orbiting so its ENGAGE_ASSIGNED order drives straight into gun range!
                if (myGroup.otcTheaterForceRatio >= 1.75f
                        && d.unengagedFlankDwellSec >= 6.0f
                        && d.effectiveEngagementLevel < 0.08f
                        && (d.fleetRelativeRole == DivisionModel.FleetRelativeDivisionRole.INNER_EXPLOITATION
                                || d.fleetRelativeRole == DivisionModel.FleetRelativeDivisionRole.LIGHT_SCREEN_RECON)) {
                    DivisionModel.OtcBattleZoneType flankZoneType = (side > 0f)
                            ? DivisionModel.OtcBattleZoneType.PORT_WING_SECTOR
                            : DivisionModel.OtcBattleZoneType.STARBOARD_WING_SECTOR;
                    DivisionModel.OtcBattleZone fz = myGroup.battleZones[flankZoneType.ordinal()];
                    if (fz == null || !fz.active || fz.hostileTsfDemand < 4f) {
                        continue;
                    }
                }

                int echIdx = (side > 0f) ? (portAssignedOrdinal++) : (stbdAssignedOrdinal++);
                boolean newOrder = !(d.otcOrder.type == OtcOrderType.FLANK && d.otcOrder.targetEnemy == target
                        && Math.signum(d.otcOrder.flankSide) == Math.signum(side));
                String sideWord = side > 0f ? "port" : "starboard";
                String flankReason;
                if (myGroup.activeOperationalGeometry == DivisionModel.OtcOperationalGeometry.CONVERGENT_WOLFPACKS
                        && d.wolfpackCellIndex >= 0) {
                    flankReason = String.format("OTC: Action Group %d %s crossfire strike on \"%s\"",
                            d.wolfpackCellIndex + 1, sideWord, target.displayName);
                } else if (myGroup.activeOperationalGeometry == DivisionModel.OtcOperationalGeometry.CRUSHED_WING_OBLIQUE
                        && d.isCrushedWingStrike) {
                    flankReason = String.format("OTC: weighted wing %s flank attack on \"%s\"",
                            sideWord, target.displayName);
                } else {
                    flankReason = String.format("OTC: %s flank of \"%s\"", sideWord, target.displayName);
                }
                d.otcOrder.set(OtcOrderType.FLANK, target, null, side, expires, flankReason);
                d.otcOrder.flankEchelonIndex = echIdx;
                if (myGroup.authority.allowsPositioning()) {
                    if (BattlefieldFirepowerEvaluator.isDivisionUnderConvergence(myGroup, d) && d.getAliveMembers().size() >= 3) {
                        d.otcOrder.orderedFormation = DivisionFormation.REVERSE_SEMICIRCLE;
                    } else if (myGroup.authority == OtcAuthority.POSITIVE_CONTROL
                            || d.doctrinalFormation == DivisionFormation.LINE_ABREAST
                            || d.doctrinalFormation == DivisionFormation.FORWARD_SEMICIRCLE) {
                        d.otcOrder.orderedFormation = (side > 0f)
                                ? DivisionFormation.ECHELON_LEFT
                                : DivisionFormation.ECHELON_RIGHT;
                    }
                }
                d.otcOrder.hasStation = false;
                tasked.add(d);
                if (newOrder && flankers.size() >= 2 && myGroup.currentPhase != BattlePhase.GENERAL_CHASE) {
                    String sideKey = side > 0f ? "P" : "S";
                    String exactKey = "doubling:" + d.id + ">" + target.id + ":" + sideKey;
                    String divCooldownKey = "doubling_div_cd:" + d.id;
                    Float lastExact = myGroup.orderLogTimes.get(exactKey);
                    Float lastDiv = myGroup.orderLogTimes.get(divCooldownKey);
                    if ((lastExact == null || (now - lastExact) >= 45.0f)
                            && (lastDiv == null || (now - lastDiv) >= 28.0f)) {
                        myGroup.orderLogTimes.put(exactKey, now);
                        myGroup.orderLogTimes.put(divCooldownKey, now);
                        logOrder(engine, myGroup, "flank:" + d.id, String.format(
                                "Doubling: \"%s\" takes the %s flank of \"%s\".",
                                d.displayName, side > 0f ? "port" : "starboard", target.displayName), now);
                    }
                }
            }

            // Spec 01 C2-INV-19: Inside-Out Weapon-Range Flank Stacking — when 2+ flankers envelop the same side
            // of a target (e.g. short/medium-range Hammerheads alongside long-range Conquests), assign inner
            // flankEchelonIndex = 0 to the shorter-range INNER_EXPLOITATION / LIGHT_SCREEN_RECON division and push
            // LONG_RANGE_FIRE_SUPPORT out to outer arcs (echIdx = 1+) where its long batteries still bear!
            if (portAssignedOrdinal >= 2 || stbdAssignedOrdinal >= 2) {
                restackFlankEchelonIndicesByWeaponReach(flankers, target);
            }
        }
    }

    /** Spec 01 C2-INV-36: a surface division's marginal exchange times catch probability against {@code e}. */
    static float exchangeTimesCatch(CombatEngineAPI engine, DivisionState d, DivisionState e, BattleGroupState myGroup) {
        if (d == null || e == null) return 0f;
        float x = BattlefieldFirepowerEvaluator.evaluateMarginalExchange(engine, d, e, myGroup, false);
        return x * BattlefieldFirepowerEvaluator.MARGINAL_EXCHANGE_OUT[1];
    }

    private static void restackFlankEchelonIndicesByWeaponReach(List<DivisionState> flankers, DivisionState target) {
        for (int pass = 0; pass < 2; pass++) {
            float wantSide = (pass == 0) ? 1f : -1f;
            List<DivisionState> sameWing = null;
            for (int i = 0, n = flankers.size(); i < n; i++) {
                DivisionState d = flankers.get(i);
                if (d != null && d.otcOrder.type == OtcOrderType.FLANK && d.otcOrder.targetEnemy == target
                        && Math.signum(d.otcOrder.flankSide) == wantSide) {
                    if (sameWing == null) sameWing = new ArrayList<>(4);
                    sameWing.add(d);
                }
            }
            if (sameWing != null && sameWing.size() >= 2) {
                sameWing.sort((a, b) -> {
                    float rA = Math.min(Math.max(450f, a.standoffRange),
                            a.avgEngageRange > 250f ? a.avgEngageRange : Math.max(450f, a.standoffRange));
                    float rB = Math.min(Math.max(450f, b.standoffRange),
                            b.avgEngageRange > 250f ? b.avgEngageRange : Math.max(450f, b.standoffRange));
                    if (a.fleetRelativeRole == DivisionModel.FleetRelativeDivisionRole.LONG_RANGE_FIRE_SUPPORT) rA += 350f;
                    if (b.fleetRelativeRole == DivisionModel.FleetRelativeDivisionRole.LONG_RANGE_FIRE_SUPPORT) rB += 350f;
                    int cmp = Float.compare(rA, rB);
                    return cmp != 0 ? cmp : Integer.compare(a.divisionNumber, b.divisionNumber);
                });
                for (int k = 0; k < sameWing.size(); k++) {
                    sameWing.get(k).otcOrder.flankEchelonIndex = k;
                }
            }
        }
    }

    // ---------------------------------------------------------------------------------------------

    /**
     * Item E (Multi-Division / Fleet-Wide "Trade Space for Time" / "Tactical Retreat"):
     * In highly organized fleets (organizationRatio >= 0.75 or Convergence), when multiple frontline divisions are
     * absorbing heavy enemy firepower at an unfavorable exchange ratio (or recovering from a salvo), orders a
     * synchronized centroid offset (dx, dy) so the battleline steps back in unison while keeping weapons bearing.
     */
    private static void evaluateAndAssignFleetTradeSpaceForTime(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            List<DivisionState> active,
            List<DivisionState> visibleEnemies,
            float now,
            float expires,
            Set<DivisionState> tasked) {
        if (myGroup == null || visibleEnemies.isEmpty() || active.size() < 2) return;
        if (myGroup.authority != null && !myGroup.authority.isBinding()) {
            myGroup.fleetTradeSpaceActive = false;
            return;
        }
        boolean highOrg = myGroup.organizationRatio >= 0.75f
                || BattlefieldFirepowerEvaluator.isDivisionUnderConvergence(myGroup, null);
        if (!highOrg) return;

        DivisionState primary = myGroup.primaryThreatEnemyDivision;
        if (primary == null || !primary.isCombatEffective()) return;

        boolean skirmishDiscipline = myGroup.engagementDiscipline
                == PermanentDivisionManager.EngagementDiscipline.SKIRMISH_WITHDRAW;
        float pressureFluxFloor = skirmishDiscipline ? 0.46f : 0.52f;
        float pressureFluxSoloFloor = skirmishDiscipline ? 0.50f : 0.56f;
        float outtradeRatioReq = skirmishDiscipline ? 1.10f : 1.18f;
        float healthySkipFlux = skirmishDiscipline ? 0.44f : 0.48f;

        int pressuredCount = 0;
        float pressuredFp = 0f;
        float weightedFluxSum = 0f;
        float candidateFpSum = 0f;
        float sumInRangeOut = 0f;
        float sumInRangeIn = 0f;
        List<DivisionState> candidates = new ArrayList<>();
        for (DivisionState d : active) {
            if (tasked.contains(d) || d.archetype.isCarrierArchetype() || d.archetype == DivisionArchetype.SERVICE_GROUP) {
                continue;
            }
            if (d.incomingInRangeFirepower > 35f || d.localEnemyStrength >= 14f) {
                float divW = Math.max(4f, d.getLiveTsfPower());
                weightedFluxSum += d.avgFluxLevel * divW;
                candidateFpSum += divW;
                sumInRangeOut += d.inRangeFirepowerScore;
                sumInRangeIn += d.incomingInRangeFirepower;
                boolean reliefHolding = d.inDoubleLineRelief && d.avgFluxLevel < 0.60f && d.crossfireCordonIndex < 0.36f;
                if (!reliefHolding
                        && ((d.avgFluxLevel >= pressureFluxFloor && d.firepowerExchangeRatio < 0.78f && d.localForceRatio < 0.82f)
                        || (d.avgFluxLevel >= pressureFluxSoloFloor && d.localForceRatio < 0.78f)
                        || (d.crossfireCordonIndex >= 0.38f && d.avgFluxLevel >= 0.44f))) {
                    pressuredCount++;
                    pressuredFp += d.getLiveTsfPower();
                }
                candidates.add(d);
            }
        }

        boolean enoughPressuredMass = active.size() <= 3
                || pressuredFp >= Math.max(22f, myGroup.totalFriendlyStrength * 0.20f);
        boolean stayInTradeSpace = myGroup.fleetTradeSpaceActive
                && now < myGroup.fleetTradeSpaceUntil
                && pressuredCount >= 1
                && candidateFpSum > 0f
                && (weightedFluxSum / candidateFpSum) >= 0.42f;
        boolean triggerFleetTradeSpace = pressuredCount >= 2
                && enoughPressuredMass
                && sumInRangeIn > sumInRangeOut * outtradeRatioReq
                && (now - myGroup.fleetTradeSpaceUntil) >= 10.0f;

        if (!stayInTradeSpace && !triggerFleetTradeSpace) {
            myGroup.fleetTradeSpaceActive = false;
            return;
        }
        if (triggerFleetTradeSpace && !myGroup.fleetTradeSpaceActive) {
            myGroup.fleetTradeSpaceActive = true;
            myGroup.fleetTradeSpaceUntil = now + 5.5f;
        }

        DivisionState refDiv = (myGroup.mainEffortDivision != null && myGroup.mainEffortDivision.isCombatEffective())
                ? myGroup.mainEffortDivision
                : candidates.get(0);
        BattlefieldFirepowerEvaluator.computeTradeSpaceForTimeOffset(
                engine, refDiv, primary, myGroup, myGroup.fleetSpaceOffsetVector);

        int taskedCount = 0;
        for (DivisionState d : candidates) {
            // Healthy divisions (or divisions whose front rank is still holding via Double-Line Rank Relief)
            // stay on the line to cover the pressured divisions rather than retreating alongside them!
            if (d.avgFluxLevel < healthySkipFlux || (d.inDoubleLineRelief && d.avgFluxLevel < 0.58f && d.crossfireCordonIndex < 0.36f)) {
                continue;
            }
            // Never pull back in Trade Space if doing so leaves a friendly division stranded/exposed ahead of us
            if (hasFriendlyDivisionLeftBehindOrExposed(engine, myGroup, d, primary)) {
                continue;
            }
            d.spaceOffsetVector.set(myGroup.fleetSpaceOffsetVector);
            d.otcOrder.set(OtcOrderType.TACTICAL_RETREAT, primary, null, 0f, expires,
                    "OTC: Trade Space for Time against \"" + primary.displayName + "\"");
            d.otcOrder.hasStation = true;
            d.otcOrder.station.set(
                    d.centroid.x + myGroup.fleetSpaceOffsetVector.x,
                    d.centroid.y + myGroup.fleetSpaceOffsetVector.y);
            tasked.add(d);
            taskedCount++;
        }
        if (taskedCount == 0) {
            myGroup.fleetTradeSpaceActive = false;
            return;
        }
        if (triggerFleetTradeSpace) {
            logOrder(engine, myGroup, "trade_space:" + primary.id, String.format(
                    "Tactical Retreat [Trade Space for Time]: %d divisions offsetting centroid by (%.0f, %.0f) against \"%s\".",
                    taskedCount, myGroup.fleetSpaceOffsetVector.x, myGroup.fleetSpaceOffsetVector.y, primary.displayName), now);
        }
    }

    /**
     * Spec 01 C2-INV-22: Vanguard / Outpost Trap Prevention.
     * When an active Engagement Zone shows our forward frigates/destroyers severely outgunned right now (< 0.65x) AND
     * still outgunned over the 15-second horizon (< 0.85x) because our heavy cruisers/capitals are still closing from
     * far astern (> 10s away), orders those forward light divisions to give ground toward the approaching main body
     * rather than brawling unsupported against enemy battleships.
     */
    private static void evaluateAndAssignVanguardOutgunnedDelay(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            List<DivisionState> active,
            float now,
            float expires,
            Set<DivisionState> tasked) {
        if (myGroup == null || myGroup.activeEngagementZoneCount <= 0 || myGroup.fleetFeignedRetreatActive) return;
        if (myGroup.authority != null && !myGroup.authority.isBinding()) return;
        float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);

        for (int zi = 0; zi < myGroup.activeEngagementZoneCount; zi++) {
            DivisionModel.OtcEngagementZone ez = myGroup.engagementZones[zi];
            if (ez == null || !ez.active || ez.primaryEnemyDivision == null) continue;
            // C2-INV-53: a warning can move the screen, never commit the reserve.
            // Unlike an emergency, require a ready line actually closing on THIS fight.
            boolean early = !ez.vanguardOutgunnedTrap;
            DivisionState line = early ? ez.closingLine : ez.inboundMainBodyDivision;
            float eta = early ? ez.closingLineEtaSec : ez.mainBodyArrivalEtaSec;
            if (line == null || eta <= 8f) continue;
            // Trading space discounts the screen's own fire. Do not let that discount
            // reverse the order at the very next evaluation, or move the goal every tick.
            DivisionState screen = ez.leadFriendlyDivision;
            boolean continuing = early && screen != null && screen.otcOrder.isActive(now)
                    && screen.otcOrder.type == OtcOrderType.TACTICAL_RETREAT && screen.otcOrder.hasStation
                    && screen.otcOrder.targetFriendly == line && screen.otcOrder.targetEnemy == ez.primaryEnemyDivision;
            if (early && (ez.lateHostile <= 0f
                    || (!continuing && (ez.getImmediateForceRatio() < 0.8f || ez.getHorizon15sForceRatio() < 0.8f))
                    || ez.getHorizon30sForceRatio() >= 0.75f
                    || ez.outlookHostile() < 6f || ez.engagedFriendlyDivCount != 1
                    || myGroup.currentPhase == BattlePhase.GENERAL_CHASE
                    || myGroup.currentPhase == BattlePhase.FIGHTING_RETIREMENT
                    || myGroup.missionContext == DivisionModel.MissionContextType.REARGUARD_ACTION
                    || myGroup.missionContext == DivisionModel.MissionContextType.FIGHT_TO_THE_LAST
                    || !line.isAbleCombatEffective() || OtcAI.isDivisionUnderPlayerOverride(line)
                    || tasked.contains(line) || line.isCoveringFriend || line.isCrushedWingStrike
                    || (myGroup.strikePlan != null && myGroup.strikePlan.participants.contains(line)))) continue;
            Vector2f mainPos = line.centroid;
            Vector2f enemyPos = ez.enemyCog;
            if (mainPos == null) continue;

            for (int di = 0, dn = active.size(); di < dn; di++) {
                DivisionState d = active.get(di);
                if (d == null || tasked.contains(d) || d.activeEngagementZoneIndex != zi || d.centroid == null) continue;
                if (d == myGroup.mainEffortDivision || d.isDurableLineAnvil()) continue;
                if (d.archetype != null && (!d.archetype.isFrigateArchetype() && !d.archetype.isDestroyerArchetype())) {
                    continue;
                }
                if (d.isUnderAnyPlayerCommandOrder()
                        || d.currentIntent == DivisionModel.DivisionIntentType.TAKE_AND_HOLD
                        || d.currentIntent.isWithdrawalOrBreakout()) {
                    continue;
                }
                if (d.activeEngagementZoneTtaSec > 3.5f) continue;
                if (hasFriendlyDivisionLeftBehindOrExposed(engine, myGroup, d, ez.primaryEnemyDivision)) continue;

                if (early && (d != ez.leadFriendlyDivision || d.archetype == null || d.isCrushedWingStrike
                        || !d.directOrderShipIds.isEmpty() || d.isDesignatedReserve || d == myGroup.reserveDivision
                        || (myGroup.strikePlan != null && myGroup.strikePlan.participants.contains(d))
                        || (d.currentIntent != DivisionIntentType.CLOSE_AND_ENGAGE
                            && d.currentIntent != DivisionIntentType.FORM_LINE_AND_FIX
                            && d.currentIntent != DivisionIntentType.HARASSING_MISSILE_ATTACK
                            && !(continuing && d.currentIntent == DivisionIntentType.TRADE_SPACE_FOR_TIME)))) continue;
                // A precautionary step must open the range, not cross the enemy's bow.
                Vector2f origin = early ? d.centroid : enemyPos;
                float vx = mainPos.x - origin.x;
                float vy = mainPos.y - origin.y;
                if (early && vx * (enemyPos.x - origin.x) + vy * (enemyPos.y - origin.y) >= 0f) continue;
                float vLen = (float) Math.sqrt(vx * vx + vy * vy);
                if (vLen < 100f) continue;
                vx /= vLen;
                vy /= vLen;
                if (continuing) {
                    d.otcOrder.expiresTime = expires;
                    tasked.add(d);
                    continue;
                }
                float stepBack = early ? Math.min(360f * rScale, vLen * 0.35f) : 520f * rScale;
                d.spaceOffsetVector.set(vx * stepBack, vy * stepBack);
                d.otcOrder.set(OtcOrderType.TACTICAL_RETREAT, ez.primaryEnemyDivision, early ? line : null, 0f, expires,
                        String.format(java.util.Locale.ROOT,
                                "OTC: delaying action — fall back toward \"%s\" (ETA %.0fs)",
                                line.displayName, eta));
                d.otcOrder.hasStation = true;
                d.otcOrder.station.set(d.centroid.x + d.spaceOffsetVector.x, d.centroid.y + d.spaceOffsetVector.y);
                tasked.add(d);
            }
        }
    }

    /**
     * Returns true if {@code retreatingDiv} pulling back from {@code targetEnemy} would abandon or expose
     * a friendly division (e.g., a division hauling out to vent behind it, a division it is covering, or a
     * hard-pressed/slower friendly division positioned closer to the enemy that would be left behind).
     */
    public static boolean hasFriendlyDivisionLeftBehindOrExposed(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            DivisionState retreatingDiv,
            DivisionState targetEnemy) {
        if (myGroup == null || retreatingDiv == null || targetEnemy == null) return false;
        if (retreatingDiv.isCoveringFriend) {
            return true;
        }
        Vector2f targetPos = OtcAI.getVisibleCentroidForSide(engine, myGroup.side, targetEnemy);
        if (targetPos == null) {
            targetPos = targetEnemy.centroid;
        }
        float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        float retreatDistToEnemy = DivisionUiWidgets.distance(retreatingDiv.centroid, targetPos);
        for (DivisionState other : myGroup.divisions) {
            if (other == null || other == retreatingDiv || !other.isCombatEffective()) continue;
            if (other.coveringFriendDivision == retreatingDiv) {
                return true;
            }
            float distBetweenFriends = DivisionUiWidgets.distance(retreatingDiv.centroid, other.centroid);
            if (distBetweenFriends > 1850f * rScale) continue;

            float otherDistToEnemy = DivisionUiWidgets.distance(other.centroid, targetPos);
            boolean otherAheadOrAbreast = otherDistToEnemy <= retreatDistToEnemy + 250f * rScale;
            if (!otherAheadOrAbreast) continue;

            boolean otherWithdrawing = other.currentIntent == DivisionIntentType.HAUL_OUT_TO_VENT
                    || other.currentIntent == DivisionIntentType.BREAK_OFF_AND_RETIRE;
            boolean otherHardPressed = other.avgFluxLevel >= 0.52f
                    || (other.localEnemyStrength >= 10f && other.localForceRatio < 0.85f)
                    || other.effectiveHpRatio < 0.55f;
            boolean otherMuchSlower = !other.archetype.isCarrierArchetype()
                    && other.avgMaxSpeed > 1f
                    && retreatingDiv.avgMaxSpeed > 1f
                    && other.avgMaxSpeed < retreatingDiv.avgMaxSpeed * 0.82f
                    && otherDistToEnemy < retreatDistToEnemy + 100f * rScale;
            if (otherWithdrawing || otherHardPressed || otherMuchSlower) {
                return true;
            }
        }
        return false;
    }

    /**
     * Validates the two-part force disparity and friendly-protection rules required for a Feigned Retreat:
     *  1. Lure Credibility (Bait vs. Target): {@code bait} alone must NOT outmatch {@code targetEnemy}
     *     ({@code baitFp / enemyFp <= 1.05f} and {@code bait.localForceRatio <= 1.08f}), so the enemy has a
     *     genuine local advantage to press inward, while {@code baitFp / enemyFp >= 0.35f} so the bait survives.
     *  2. No Friendly Left Behind: {@link #hasFriendlyDivisionLeftBehindOrExposed} must be false.
     *  3. Combined Trap Overmatch: at least one combat-ready friendly non-carrier hammer division must be
     *     within 2,150u such that {@code (baitFp + readyHammerFp) / enemyFp >= 1.28f}.
     * Returns the best supporting hammer division if valid, or {@code null} if Feigned Retreat is invalid.
     */
    public static DivisionState findValidFeignedRetreatHammer(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            DivisionState bait,
            DivisionState targetEnemy) {
        if (myGroup == null || bait == null || targetEnemy == null) return null;
        if (!bait.isAbleCombatEffective() || !targetEnemy.isAbleCombatEffective()) return null;
        if (bait.archetype.isCarrierArchetype() || bait.archetype == DivisionArchetype.SERVICE_GROUP) return null;
        if (targetEnemy.archetype.isCarrierArchetype()
                || targetEnemy.archetype == DivisionArchetype.SERVICE_GROUP
                || BattlefieldFirepowerEvaluator.isStationBastionDivision(targetEnemy)) {
            return null;
        }
        if (hasFriendlyDivisionLeftBehindOrExposed(engine, myGroup, bait, targetEnemy)) {
            return null;
        }

        float visEnemyTsf = OtcAI.getVisibleTsfPowerForSide(engine, myGroup.side, targetEnemy);
        float enemyFp = Math.max(8f, visEnemyTsf > 0.5f ? visEnemyTsf : targetEnemy.getLiveTsfPower());
        float baitFp = Math.max(6f, bait.getLiveTsfPower());
        float baitToEnemyRatio = baitFp / enemyFp;
        // If bait alone already overmatches the enemy (> 1.05x), the enemy won't be pulled inward;
        // if bait is < 0.35x of enemy strength, bait will be crushed before the trap can spring.
        if (baitToEnemyRatio > 1.05f || baitToEnemyRatio < 0.35f) {
            return null;
        }
        if (bait.localEnemyStrength >= 8f && (baitFp / bait.localEnemyStrength) > 1.08f) {
            return null;
        }
        if (bait.turnAgilityRatio < 0.22f && bait.forwardMobilityBurstRatio <= 0.02f) {
            return null;
        }

        Vector2f targetPos = OtcAI.getVisibleCentroidForSide(engine, myGroup.side, targetEnemy);
        if (targetPos == null) {
            targetPos = targetEnemy.centroid;
        }

        float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        float totalSupportingHammerFp = 0f;
        DivisionState bestHammer = null;
        float bestHammerScore = -Float.MAX_VALUE;
        for (DivisionState d : myGroup.divisions) {
            if (d == null || d == bait || !d.isAbleCombatEffective()) continue;
            if (d.archetype.isCarrierArchetype() || d.archetype == DivisionArchetype.SERVICE_GROUP) continue;
            if (d.currentIntent == DivisionIntentType.HAUL_OUT_TO_VENT
                    || d.currentIntent == DivisionIntentType.BREAK_OFF_AND_RETIRE) continue;
            if (d.avgFluxLevel >= 0.48f || d.effectiveHpRatio < 0.58f) continue;

            float distToBait = DivisionUiWidgets.distance(d.centroid, bait.centroid);
            float distToTarget = DivisionUiWidgets.distance(d.centroid, targetPos);
            if (distToBait > 2150f * rScale && distToTarget > 2150f * rScale) continue;

            totalSupportingHammerFp += d.getLiveTsfPower();
            float kineScore = d.turnAgilityRatio * 65f + d.forwardMobilityBurstRatio * 180f;
            float score = d.getLiveTsfPower() * 4f - (distToBait / rScale) * 0.25f + (d.isFastFlanker ? 120f : 0f) + kineScore;
            if (score > bestHammerScore) {
                bestHammerScore = score;
                bestHammer = d;
            }
        }

        if (bestHammer == null) {
            return null;
        }
        float combinedTrapRatio = (baitFp + totalSupportingHammerFp) / enemyFp;
        if (combinedTrapRatio < 1.28f) {
            return null;
        }
        return bestHammer;
    }

    /**
     * Item F (Multi-Division / Fleet-Wide "Feigned Retreat"):
     * An offensive version of Tactical Retreat that deliberately baits an enemy division into overextending
     * along a retreat corridor, then springs a synchronized multi-division alpha strike!
     * Only doable fleet-wide in highly organized fleets (organizationRatio >= 0.80 or Convergence).
     */
    private static void evaluateAndAssignFleetFeignedRetreat(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            List<DivisionState> active,
            List<DivisionState> visibleEnemies,
            float now,
            float expires,
            Set<DivisionState> tasked) {
        if (myGroup == null || visibleEnemies.isEmpty() || active.size() < 2) return;
        boolean highOrg = myGroup.organizationRatio >= 0.80f
                || BattlefieldFirepowerEvaluator.isDivisionUnderConvergence(myGroup, null);
        if (!highOrg) return;
        float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);

        // If a Fleet Feigned Retreat is already active, advance its 2-stage state machine (Stage 1 Lure -> Stage 2 Alpha Trap)
        if (myGroup.fleetFeignedRetreatActive) {
            DivisionState bait = myGroup.feignedRetreatBaitDivision;
            DivisionState target = myGroup.feignedRetreatTargetEnemy;
            float elapsed = now - myGroup.fleetFeignedRetreatStartTime;
            float baitElapsed = (bait != null && bait.feignedRetreatStartTime > -50f)
                    ? (now - bait.feignedRetreatStartTime)
                    : elapsed;
            boolean friendlyLeftBehindMidLure = (myGroup.fleetFeignedRetreatStage == 1)
                    && hasFriendlyDivisionLeftBehindOrExposed(engine, myGroup, bait, target);
            if (bait == null || !bait.isAbleCombatEffective()
                    || target == null || !target.isCombatEffective()
                    || !OtcAI.isDivisionVisibleToSide(engine, myGroup.side, target)
                    || bait.avgFluxLevel >= 0.68f
                    || friendlyLeftBehindMidLure
                    || elapsed > 14.0f) {
                myGroup.fleetFeignedRetreatActive = false;
                myGroup.fleetFeignedRetreatStage = 0;
                myGroup.lastFleetFeignedRetreatEndTime = now;
                return;
            }

            Vector2f tPos = OtcAI.getVisibleCentroidForSide(engine, myGroup.side, target);
            float distBaitToTarget = DivisionUiWidgets.distance(bait.centroid, tPos);
            // Spec 01 C2-INV-37: Enforce minimum >= 4.0s lure dwell (both fleet-wide and per-division bait dwell)
            // before transitioning Stage 1 (Lure) -> Stage 2 (Spring Alpha Strike) so close-contact bait never
            // hair-trigger thrashes into EXECUTE_STRIKE after 1.5s.
            boolean lureDwellMet = elapsed >= 4.0f && baitElapsed >= 4.0f;
            if (myGroup.fleetFeignedRetreatStage == 1
                    && lureDwellMet
                    && (distBaitToTarget <= Math.max(980f * rScale, bait.avgEngageRange * 0.92f)
                    || target.closingSpeedToEnemy > 25f
                    || elapsed >= 6.0f)) {
                myGroup.fleetFeignedRetreatStage = 2;
                logOrder(engine, myGroup, "feign_spring:" + target.id, String.format(
                        "Feigned Retreat [SPRING TRAP]: \"%s\" & wing divisions unleash alpha strike on overextended \"%s\"!",
                        bait.displayName, target.displayName), now);
            }

            if (myGroup.fleetFeignedRetreatStage == 1) {
                // Stage 1: Bait division lures backward while wing/hammer divisions converge on the flanks
                DivisionState hammer = findValidFeignedRetreatHammer(engine, myGroup, bait, target);
                if (hammer == null) {
                    for (DivisionState d : active) {
                        if (d != bait && !d.archetype.isCarrierArchetype() && d.avgFluxLevel < 0.52f) {
                            hammer = d;
                            break;
                        }
                    }
                }
                BattlefieldFirepowerEvaluator.computeFeignedRetreatBaitOffset(
                        engine, bait, target, hammer, myGroup, bait.spaceOffsetVector);
                bait.feignedRetreatStage = 1;
                if (bait.feignedRetreatStartTime <= -50f) {
                    bait.feignedRetreatStartTime = myGroup.fleetFeignedRetreatStartTime;
                }
                bait.otcOrder.set(OtcOrderType.FEIGN_RETREAT_TRAP, target, null, 0f, expires,
                        "OTC: Feigned Retreat (bait lure) against \"" + target.displayName + "\"");
                bait.otcOrder.hasStation = true;
                bait.otcOrder.station.set(
                        bait.centroid.x + bait.spaceOffsetVector.x,
                        bait.centroid.y + bait.spaceOffsetVector.y);
                tasked.add(bait);
            } else {
                // Stage 2: Spring the trap — all nearby ready divisions execute a synchronized alpha strike on target!
                for (DivisionState d : active) {
                    if (tasked.contains(d) || d.archetype.isCarrierArchetype() || d.avgFluxLevel >= 0.65f) continue;
                    if (!d.detachedStragglerIds.isEmpty()) continue;
                    if (DivisionUiWidgets.distance(d.centroid, tPos) <= 2250f * rScale) {
                        d.feignedRetreatStage = 2;
                        d.otcOrder.set(OtcOrderType.EXECUTE_STRIKE, target, null, 0f, expires,
                                "OTC: Feigned Retreat trap sprung on \"" + target.displayName + "\"");
                        d.otcOrder.orderedSetpieceAttack = DivisionSetpieceAttack.HORNS_OF_THE_BULL;
                        tasked.add(d);
                    }
                }
            }
            return;
        }

        // Check cooldown and conditions to initiate a new Fleet Feigned Retreat
        if ((now - myGroup.lastFleetFeignedRetreatEndTime) < 28.0f) return;
        if (myGroup.forceRatio < 0.78f || myGroup.forceRatio > 2.40f) return;

        DivisionState target = myGroup.primaryThreatEnemyDivision;
        if (target == null || !target.isAbleCombatEffective()
                || target.archetype.isCarrierArchetype()
                || BattlefieldFirepowerEvaluator.isStationBastionDivision(target)) return;
        if (target.enemyFeignedRetreatSuspicion >= 0.50f || target.avgFluxLevel >= 0.55f) return;
        if (target.closingSpeedToEnemy < 10f) return;

        Vector2f tPos = OtcAI.getVisibleCentroidForSide(engine, myGroup.side, target);
        DivisionState baitCandidate = null;
        DivisionState hammerCandidate = null;
        for (DivisionState d : active) {
            if (tasked.contains(d) || d.archetype.isCarrierArchetype() || d.archetype == DivisionArchetype.SERVICE_GROUP) {
                continue;
            }
            float dist = DivisionUiWidgets.distance(d.centroid, tPos);
            if (dist >= 880f * rScale && dist <= 1650f * rScale && d.avgFluxLevel < 0.36f && d.weaponReadinessRatio >= 0.68f) {
                DivisionState validHammer = findValidFeignedRetreatHammer(engine, myGroup, d, target);
                if (validHammer != null) {
                    baitCandidate = d;
                    hammerCandidate = validHammer;
                    if (d == myGroup.mainEffortDivision) {
                        break;
                    }
                }
            }
        }
        if (baitCandidate != null && hammerCandidate != null) {
            myGroup.fleetFeignedRetreatActive = true;
            myGroup.fleetFeignedRetreatStage = 1;
            myGroup.fleetFeignedRetreatStartTime = now;
            myGroup.feignedRetreatBaitDivision = baitCandidate;
            myGroup.feignedRetreatTargetEnemy = target;
            BattlefieldFirepowerEvaluator.computeFeignedRetreatBaitOffset(
                    engine, baitCandidate, target, hammerCandidate, myGroup, baitCandidate.spaceOffsetVector);
            baitCandidate.feignedRetreatStage = 1;
            baitCandidate.feignedRetreatStartTime = now;
            baitCandidate.otcOrder.set(OtcOrderType.FEIGN_RETREAT_TRAP, target, null, 0f, expires,
                    "OTC: Feigned Retreat (bait lure) against \"" + target.displayName + "\"");
            baitCandidate.otcOrder.hasStation = true;
            baitCandidate.otcOrder.station.set(
                    baitCandidate.centroid.x + baitCandidate.spaceOffsetVector.x,
                    baitCandidate.centroid.y + baitCandidate.spaceOffsetVector.y);
            tasked.add(baitCandidate);
            logOrder(engine, myGroup, "feign_start:" + target.id, String.format(
                    "Feigned Retreat [LURE]: \"%s\" feigns withdrawal to bait \"%s\" into \"%s\"'s alpha strike.",
                    baitCandidate.displayName, target.displayName, hammerCandidate.displayName), now);
        }
    }


    // ---------------------------------------------------------------------------------------------
    // Fleet-Wide Line Passing (Inter-Division Mutual Cover) & Fleet Battle Sequence
    // ---------------------------------------------------------------------------------------------

    /**
     * Fleet-Wide Line Passing: whenever a division is hauling out to vent (or about to), assign the nearest healthy
     * friendly division to slide forward and cover its withdrawal, so the venting division passes THROUGH the line
     * into the fleet safe corridor while the covering division takes over its segment of the battle line.
     * At high authority (Central Planning / Positive Control) the covering division is overridden into REINFORCE.
     */
    private static void assignFleetLinePassing(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            List<DivisionState> active,
            List<DivisionState> visibleEnemies,
            float now,
            float expires,
            Set<DivisionState> tasked) {

        myGroup.linePassCovererByDivisionId.clear();
        // Cover relationships are re-derived every OTC tick so a coverer never stays locked in cover mode,
        // while preserving coveringFriendDivision hysteresis across both active withdrawals and preemptive high-flux cover.
        for (DivisionState d : myGroup.divisions) {
            d.isCoveringFriend = false;
            d.underCoverByFriend = false;
            boolean stillNeedsCover = d.currentIntent.isWithdrawalOrBreakout()
                    || (d.avgFluxLevel >= 0.58f && d.incomingInRangeFirepower > 30f);
            if (!stillNeedsCover) {
                d.coveringFriendDivision = null;
                d.linePassActive = false;
            }
        }
        for (DivisionState venting : active) {
            if (venting.isFastFlanker && venting.getLiveTsfPower() < 24f) continue;
            boolean needsCover = venting.currentIntent == DivisionIntentType.HAUL_OUT_TO_VENT
                    || venting.currentIntent == DivisionIntentType.BREAK_OFF_AND_RETIRE
                    || (venting.avgFluxLevel >= 0.62f && venting.incomingInRangeFirepower > 35f);
            if (!needsCover) continue;

            Vector2f threatPos = (venting.targetEnemyDivision != null && venting.targetEnemyDivision.centroid != null)
                    ? venting.targetEnemyDivision.centroid
                    : null;
            float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
            float iScale = Math.max(1.0f, CombatPhysicsProfile.getGlobalDivisionIntervalMult());
            Vector2f idealScreenPt = venting.centroid;
            if (threatPos != null && venting.centroid != null) {
                float tx = threatPos.x - venting.centroid.x;
                float ty = threatPos.y - venting.centroid.y;
                float tlen = (float) Math.sqrt(tx * tx + ty * ty);
                if (tlen > 1f) {
                    float step = Math.min(420f * iScale, tlen * 0.42f);
                    idealScreenPt = new Vector2f(
                            venting.centroid.x + (tx / tlen) * step,
                            venting.centroid.y + (ty / tlen) * step);
                }
            }

            boolean ventingIsLightOrDd = venting.archetype != null
                    && (venting.archetype.isFrigateArchetype()
                    || venting.archetype.isDestroyerArchetype()
                    || venting.archetype.isLightSkirmisherArchetype())
                    && venting.getLiveTsfPower() < 26f;
            boolean ventingIsWarshipLine = !ventingIsLightOrDd;
            boolean ventingIsHeavyLine = venting.archetype != null && venting.archetype.isHeavyLineArchetype();
            float ventingMaxAnvil = venting.maxAnvilDurability > 100f ? venting.maxAnvilDurability : venting.maxEffectiveHp;
            DivisionState bestCover = null;
            float bestScore = -Float.MAX_VALUE;
            for (DivisionState cand : active) {
                if (cand == venting || cand == myGroup.mainEffortDivision || tasked.contains(cand)) continue;
                if (cand.archetype.isCarrierArchetype()
                        || cand.archetype.isPhaseArchetype()
                        || cand.archetype == DivisionArchetype.SERVICE_GROUP) continue;
                // Anti-Meatshield Gate: never order Frigates, Destroyers, Phase packs, or Missile boats to step in front
                // of Cruiser/Capital/Phase-Capital divisions (even when Phase ships have discounted static anvil mass)!
                boolean candIsLightOrDd = cand.archetype.isFrigateArchetype()
                        || cand.archetype.isDestroyerArchetype()
                        || cand.archetype.isLightSkirmisherArchetype();
                if (ventingIsWarshipLine && (candIsLightOrDd || cand.archetype.isMissileArchetype())) {
                    continue;
                }
                float candLiveAnvil = cand.anvilDurability > 100f ? cand.anvilDurability : cand.totalEffectiveHp;
                if (ventingIsWarshipLine && candLiveAnvil < 38000f) {
                    continue;
                }
                if (ventingIsHeavyLine && candLiveAnvil < Math.min(88000f, ventingMaxAnvil * 0.56f)) {
                    continue;
                }
                if (cand.currentIntent.isWithdrawalOrBreakout()) continue;
                if (cand.avgFluxLevel >= 0.52f) continue;
                float dist = DivisionUiWidgets.distance(cand.centroid, venting.centroid);
                if (dist > 1450f * rScale) continue;
                float screenDist = (idealScreenPt != null)
                        ? DivisionUiWidgets.distance(cand.centroid, idealScreenPt)
                        : dist;
                float anvilUnits = candLiveAnvil / 1950f;
                // Spec 01 C2-INV-18: Rotation-in-Depth — prefer fresh non-missile coverers stepping up from genuine
                // second-rank Rear Sanctuary depth (>= 220u behind echelonCenterRearS)
                float cDepthS = (myGroup.echelonFrameInitialized && cand.centroid != null)
                        ? ((cand.centroid.x - myGroup.echelonAnchor.x) * myGroup.echelonAxisX
                            + (cand.centroid.y - myGroup.echelonAnchor.y) * myGroup.echelonAxisY)
                        : 0f;
                boolean eligibleRearCover = !myGroup.fleetFeignedRetreatActive
                        && myGroup.echelonFrameInitialized
                        && cand.observedBattleZone == DivisionModel.OtcBattleZoneType.REAR_SANCTUARY
                        && cDepthS < (myGroup.echelonCenterRearS - 220f * rScale)
                        && (cand.archetype == null || !cand.archetype.isMissileArchetype())
                        && cand.inRangeFirepowerScore <= 0f
                        && cand.currentIntent != DivisionIntentType.TOT_MISSILE_STRIKE
                        && cand.currentIntent != DivisionIntentType.MARSHAL_FOR_STRIKE;
                float rearCoverBonus = eligibleRearCover ? 185f : 0f;
                float score = -(screenDist / rScale) * 0.55f + anvilUnits * 4.5f - cand.avgFluxLevel * 300f + rearCoverBonus;
                if (cand.mainMission == DivisionMissionType.STANDOFF_ENGAGEMENT) score -= 220f;
                if (venting.coveringFriendDivision == cand) score += 440f;
                if (score > bestScore) {
                    bestScore = score;
                    bestCover = cand;
                }
            }
            if (bestCover != null) {
                myGroup.linePassCovererByDivisionId.put(venting.id, bestCover);
                bestCover.coveringFriendDivision = null;
                bestCover.isCoveringFriend = true;
                venting.underCoverByFriend = true;
                venting.coveringFriendDivision = bestCover;
                venting.linePassActive = true;
                venting.linePassUntil = now + 10f;
                // At high authority, if the coverer is not already engaged in gun range and is not the Main Effort,
                // order it to REINFORCE so it slides onto the venting division's line segment
                if (myGroup.authority == OtcAuthority.POSITIVE_CONTROL
                        && bestCover != myGroup.mainEffortDivision
                        && bestCover.inRangeFirepowerScore <= 0f
                        && !tasked.contains(bestCover)) {
                    if (bestCover == myGroup.reserveDivision) {
                        myGroup.reserveCommitted = true;
                        bestCover.isDesignatedReserve = false;
                        myGroup.reserveDivision = null;
                    }
                    bestCover.otcOrder.set(OtcOrderType.REINFORCE, null, venting, 0f, expires,
                            "OTC: line-pass, cover withdrawal of \"" + venting.displayName + "\"");
                    tasked.add(bestCover);
                }
                logOrder(engine, myGroup, "linepass:" + bestCover.id + ">" + venting.id, String.format(
                        "Line passing: \"%s\" covers the withdrawal of \"%s\".",
                        bestCover.displayName, venting.displayName), now);
            }
        }
    }

    /**
     * Fleet Battle Sequence: Engage -> Trade Space for Time -> Feigned Retreat -> Alpha Strike.
     * Stage 1: when 2+ frontline divisions are pressured, order a synchronized trade-space offset.
     * Stage 2: after ~5s, if the enemy keeps closing and our flux has dropped, escalate to a fleet feigned retreat lure.
     * Stage 3: once the enemy overextends into the engagement zone, spring a synchronized multi-division alpha strike.
     */
    private static void evaluateFleetBattleSequence(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            List<DivisionState> active,
            List<DivisionState> visibleEnemies,
            float now,
            float expires,
            Set<DivisionState> tasked) {

        if (myGroup.organizationRatio < 0.75f
                && !BattlefieldFirepowerEvaluator.isDivisionUnderConvergence(myGroup, null)) return;
        if (visibleEnemies.isEmpty() || active.size() < 2) return;

        DivisionState primary = myGroup.primaryThreatEnemyDivision;
        if (primary == null || !primary.isCombatEffective()) return;

        // Advance an already-running sequence
        if (myGroup.fleetBattleSequenceStage > 0) {
            float elapsed = now - myGroup.fleetBattleSequenceStartTime;
            if (elapsed > 22f) {
                myGroup.fleetBattleSequenceStage = 0;
                myGroup.lastFleetBattleSequenceEndTime = now;
                return;
            }
            if (myGroup.fleetBattleSequenceStage == 1 && elapsed >= 5.0f) {
                // Escalate Trade Space -> Feigned Retreat lure ONLY if a valid Fleet Feigned Retreat lure is active
                if (myGroup.fleetFeignedRetreatActive && myGroup.fleetFeignedRetreatStage == 1) {
                    myGroup.fleetBattleSequenceStage = 2;
                    DivisionState feignTgt = myGroup.feignedRetreatTargetEnemy != null ? myGroup.feignedRetreatTargetEnemy : primary;
                    logOrder(engine, myGroup, "battleseq_feign:" + feignTgt.id, String.format(
                            "Battle sequence: Trade Space for Time -> Feigned Retreat lure on \"%s\".", feignTgt.displayName), now);
                }
            }
            if (myGroup.fleetBattleSequenceStage == 2 && myGroup.fleetFeignedRetreatStage == 2) {
                myGroup.fleetBattleSequenceStage = 3;
                logOrder(engine, myGroup, "battleseq_alpha:" + primary.id, String.format(
                        "Battle sequence: Feigned Retreat -> synchronized Alpha Strike on \"%s\"!", primary.displayName), now);
            }
            if (myGroup.fleetBattleSequenceStage == 3 && elapsed >= 18f) {
                myGroup.fleetBattleSequenceStage = 0;
                myGroup.lastFleetBattleSequenceEndTime = now;
            }
            return;
        }

        // Initiate a new sequence (respect cooldown and the existing fleet trade-space trigger)
        if ((now - myGroup.lastFleetBattleSequenceEndTime) < 30f) return;
        if (!myGroup.fleetTradeSpaceActive) return;
        myGroup.fleetBattleSequenceStage = 1;
        myGroup.fleetBattleSequenceStartTime = now;
        logOrder(engine, myGroup, "battleseq_start:" + primary.id, String.format(
                "Battle sequence initiated against \"%s\": Engage -> Trade Space for Time.", primary.displayName), now);
    }

    private static boolean isFragileStandoffCarrierDivision(DivisionState div) {
        if (div == null || div.archetype == null || !div.archetype.isCarrierArchetype()) {
            return false;
        }
        if (div.archetype != DivisionArchetype.ESCORT_CARRIER_DIVISION) {
            return true;
        }
        float totalBaseHull = 0f;
        int hullCnt = 0;
        for (int i = 0, n = div.members.size(); i < n; i++) {
            ShipAPI ms = div.members.get(i);
            if (ms != null && ms.getHullSpec() != null) {
                totalBaseHull += ms.getHullSpec().getHitpoints();
                hullCnt++;
            }
        }
        float avgBaseHull = (hullCnt > 0) ? (totalBaseHull / hullCnt) : 0f;
        return avgBaseHull < 8000f;
    }

    private static boolean isScopedLogOnCooldown(
            BattleGroupState battleGroup,
            String scopeKey,
            float cooldownSec,
            float now) {
        Float last = battleGroup.orderLogTimes.get(scopeKey);
        if (last != null && (now - last) < cooldownSec) {
            return true;
        }
        battleGroup.orderLogTimes.put(scopeKey, now);
        return false;
    }

    private static void logOrder(CombatEngineAPI engine, BattleGroupState battleGroup, String key, String text, float now) {
        float minPairInterval = (key.startsWith("linepass:") || key.startsWith("relief:")) ? 35.0f : ORDER_LOG_INTERVAL;
        Float last = battleGroup.orderLogTimes.get(key);
        if (last != null && (now - last) < minPairInterval) return;

        if (key.startsWith("linepass:")) {
            int gtIdx = key.indexOf('>');
            if (gtIdx > 9 && isScopedLogOnCooldown(battleGroup, "linepass_vent_cd:" + key.substring(gtIdx + 1), 24.0f, now)) {
                return;
            }
        } else if (key.startsWith("relief:") && !text.startsWith("Committing the reserve")) {
            int gtIdx = key.indexOf('>');
            if (gtIdx > 7 && isScopedLogOnCooldown(battleGroup, "relief_crisis_cd:" + key.substring(gtIdx + 1), 22.0f, now)) {
                return;
            }
        }
        if (battleGroup.currentPhase == BattlePhase.GENERAL_CHASE
                && (key.startsWith("pursue:") || key.startsWith("flank:"))) {
            int gtIdx = key.indexOf('>');
            String divScope = (key.startsWith("pursue:") && gtIdx > 7)
                    ? "chase_div_cd:" + key.substring(7, gtIdx)
                    : "chase_div_cd:" + key;
            if (isScopedLogOnCooldown(battleGroup, divScope, 15.0f, now)) {
                return;
            }
        }
        battleGroup.orderLogTimes.put(key, now);
        DivisionCombatLog.logOtcOrder(engine, battleGroup, text);
    }

    private static float estimateDivisionTurnRateDegPerSec(DivisionState d) {
        if (d == null) return 24f;
        float minTurn = Float.MAX_VALUE;
        for (int i = 0, n = d.members.size(); i < n; i++) {
            ShipAPI m = d.members.get(i);
            if (m != null && m.isAlive() && !m.isHulk()) {
                float tr = m.getMaxTurnRate();
                if (tr > 1f && tr < minTurn) {
                    minTurn = tr;
                }
            }
        }
        if (minTurn < Float.MAX_VALUE) {
            return minTurn;
        }
        if (d.archetype != null) {
            if (d.archetype.isBattleshipArchetype()) return 13f;
            if (d.archetype.isHeavyLineArchetype() || d.archetype.isCruiserArchetype()) return 22f;
            if (d.archetype.isDestroyerArchetype()) return 36f;
            if (d.archetype.isFrigateArchetype()) return 60f;
        }
        return 25f;
    }

    private static float shortestAngleDiffDeg(float fromDeg, float toDeg) {
        float d = (toDeg - fromDeg) % 360f;
        if (d > 180f) d -= 360f;
        if (d < -180f) d += 360f;
        return d;
    }

}
