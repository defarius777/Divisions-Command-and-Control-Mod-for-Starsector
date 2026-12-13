package divisionai;
import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.characters.PersonAPI;
import com.fs.starfarer.api.combat.CombatEngineAPI;
import com.fs.starfarer.api.combat.CombatFleetManagerAPI;
import com.fs.starfarer.api.combat.DamageType;
import com.fs.starfarer.api.combat.FighterWingAPI;
import com.fs.starfarer.api.combat.FluxTrackerAPI;
import com.fs.starfarer.api.combat.FogOfWarAPI;
import com.fs.starfarer.api.combat.ShieldAPI;
import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.api.combat.ShipAPI.HullSize;
import com.fs.starfarer.api.combat.ViewportAPI;
import com.fs.starfarer.api.combat.WeaponAPI;
import com.fs.starfarer.api.combat.WeaponAPI.AIHints;
import com.fs.starfarer.api.combat.WeaponAPI.DerivedWeaponStatsAPI;
import com.fs.starfarer.api.combat.WeaponAPI.WeaponSize;
import com.fs.starfarer.api.combat.WeaponAPI.WeaponType;
import com.fs.starfarer.api.fleet.FleetMemberAPI;
import com.fs.starfarer.api.loading.WeaponSlotAPI;
import com.fs.starfarer.api.loading.WingRole;
import divisionai.DivisionModel.BattleGroupState;
import divisionai.DivisionModel.CommanderProfile;
import divisionai.DivisionModel.DivisionArchetype;
import divisionai.DivisionModel.DivisionState;
import org.lwjgl.util.vector.Vector2f;
import java.awt.Color;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import com.fs.starfarer.api.combat.BattleObjectiveAPI;
import com.fs.starfarer.api.combat.CombatAssignmentType;
import com.fs.starfarer.api.combat.CombatFleetManagerAPI.AssignmentInfo;
import com.fs.starfarer.api.combat.CombatTaskManagerAPI;
import com.fs.starfarer.api.combat.ShipAIPlugin;
import com.fs.starfarer.api.combat.ShipwideAIFlags;
import com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags;
import divisionai.DivisionModel.BattlePhase;
import divisionai.DivisionModel.OtcOrderType;
import divisionai.DivisionModel.OtcOrder;
import divisionai.DivisionModel.DivisionIntentType;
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
import divisionai.PermanentDivisionManager.VoidstrikeAoaCorrection;
import divisionai.PermanentDivisionManager.VoidstrikeAttackGeometry;
import divisionai.PermanentDivisionManager.VoidstrikeCoordinationMode;
import divisionai.PermanentDivisionManager.VoidstrikeGunneryMode;
import divisionai.PermanentDivisionManager.VoidstrikeSplitMode;
import divisionai.PermanentDivisionManager.VoidstrikeTargetObservance;
import com.fs.starfarer.api.combat.ShipCommand;
import com.fs.starfarer.api.loading.MissileSpecAPI;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * Unified Voidstrike Coordinator & Tracker:
 *  1. 3-Stage Carrier Voidstrike Staging (Stage 0 Orbit Carrier -> Stage 1 Marshal Point -> Stage 2 Attack Run)
 *  2. Compromise Strike Width x Depth (1..10) & 7 Squadron Craft Formations (Fighter & Bomber patrol vs Voidstrike)
 *  3. Target Selection Observance (FREE, MEDIUM, HIGH) & Fighter/Bomber Formation Dressing
 *  4. Multi-Division Voidstrike Clustering, Per-Side Numbering (Player, Enemy, Allies), and Tactical Map Tracking
 */
public class VoidstrikeCoordinator {

    public static final int VOIDSTRIKE_SIDE_PLAYER = 0;
    public static final int VOIDSTRIKE_SIDE_ENEMY = 1;
    public static final int VOIDSTRIKE_SIDE_ALLIED = 2;

    static final List<VoidstrikeRecord> activeVoidstrikes = new ArrayList<>();
    static final List<VoidstrikeRecord> recentVoidstrikeHistory = new ArrayList<>();
    static final int[] nextVoidstrikeNumberBySide = new int[]{1, 1, 1};
    static final String[] lastCulminationReasonBySide = new String[]{null, null, null};
    static CombatEngineAPI lastVoidstrikeUpdateEngine = null;
    static float lastVoidstrikeUpdateTime = -100f;

    public static class MassedStrikePackageProfile {
        public float maxEffectivePackageMass = 0f;
        public float currentArmedPackageMass = 0f;
        public int initialArmedBomberCount = 0;
        public int currentArmedBomberCount = 0;
        public int committedSquadronCount = 0;
        public int committedCraftCount = 0;
        public float effectivePackageSpeed = 180f;
        public float slowestBomberSpeed = 160f;
        public float packageAvgReleaseRange = 520f;
        public float executionDistanceToTarget = 0f;
        public float packageRouteDistance = 0f;
        public float packageApproachTimeoutSec = 48f;
        public float packageStrikePassTimeoutSec = 24f;
    }

    public static final float VOIDSTRIKE_RECRUITMENT_WINDOW_SEC = 2.75f;
    public static final float FLY_THROUGH_CARROT_LEAD_UNITS = 820f;

    public static class VoidstrikeRecord {
        public final int side; // 0 = Player, 1 = Enemy, 2 = Allies
        public int voidstrikeNumber;
        public String targetKey;
        public DivisionState targetDivision = null;
        public ShipAPI targetShip = null;
        public boolean recruitmentClosed = false;
        public float pushCommitTime = -100f;
        public final Set<String> committedWingKeys = new java.util.LinkedHashSet<>();
        public final Set<String> completedRearmedWingKeys = new java.util.LinkedHashSet<>();
        public final Set<String> participatingDivisionIds = new java.util.LinkedHashSet<>();
        public final Set<DivisionState> participatingDivisions = new java.util.LinkedHashSet<>();
        public final Set<String> participatingWingKeys = new java.util.LinkedHashSet<>();
        public final List<ShipAPI> activeFighters = new ArrayList<>();
        public final Vector2f center = new Vector2f();
        public final Vector2f visibleCenter = new Vector2f();
        public boolean visibleToPlayer = true;
        public float lastActiveTime = -100f;
        public float createdTime = -100f;
        public boolean reachedTarget = false;
        public float reachedTargetTime = -100f;
        public final Set<String> initialBomberWingKeys = new java.util.LinkedHashSet<>();
        public final Set<String> expendedBomberWingKeys = new java.util.LinkedHashSet<>();
        public final Set<String> initialWaveBomberCraftIds = new java.util.LinkedHashSet<>();
        public final Set<String> expendedWaveBomberCraftIds = new java.util.LinkedHashSet<>();
        public int peakFighterCount = 0;
        public boolean achievedCohesion = false;
        public boolean targetIsolatedAtLaunch = false;
        public boolean splitWingActive = false;
        public int subWingCount = 1;
        public int distinctTargetCount = 1;
        public final List<Vector2f> subWingCenters = new ArrayList<>();
        public float maxEffectivePackageMass = 0f;
        public float currentArmedPackageMass = 0f;
        public float maxBomberPackageMass = 0f;
        public float currentArmedBomberMass = 0f;
        public int initialArmedBomberCount = 0;
        public int currentArmedBomberCount = 0;
        public float effectivePackageSpeed = 180f;
        public float slowestBomberSpeed = 160f;
        public float packageAvgReleaseRange = 520f;
        public float executionDistanceToTarget = 0f;
        public float packageRouteDistance = 0f;
        public float packageApproachTimeoutSec = 48f;
        public float packageStrikePassTimeoutSec = 24f;
        public float minDistToTargetSeen = Float.MAX_VALUE;
        public float lastClosingProgressTime = -100f;
        public boolean emergencyRecallTriggered = false;
        public String culminationReason = null;

        public VoidstrikeRecord(int side, int voidstrikeNumber, String targetKey) {
            this.side = side;
            this.voidstrikeNumber = voidstrikeNumber;
            this.targetKey = targetKey;
        }

        public String getDisplayLabel() {
            BattleGroupState grp = (side == VOIDSTRIKE_SIDE_ENEMY)
                    ? lastVoidstrikeEnemyGroup
                    : (side == VOIDSTRIKE_SIDE_ALLIED ? lastVoidstrikeAlliedGroup : lastVoidstrikePlayerGroup);
            return DivisionNomenclature.formatVoidstrikeLabel(grp, voidstrikeNumber);
        }

        public boolean isMultiDivision() {
            return participatingDivisionIds.size() > 1;
        }
    }

    public static void bindCombatEngine(
            CombatEngineAPI engine,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup) {
        if (engine != null) {
            lastVoidstrikeUpdateEngine = engine;
        }
        if (myGroup != null) {
            if (myGroup.side == 0) {
                lastVoidstrikePlayerGroup = myGroup;
            } else if (myGroup.side == 1) {
                lastVoidstrikeEnemyGroup = myGroup;
            }
        }
        if (enemyGroup != null) {
            if (enemyGroup.side == 1) {
                lastVoidstrikeEnemyGroup = enemyGroup;
            } else if (enemyGroup.side == 0) {
                lastVoidstrikePlayerGroup = enemyGroup;
            }
        }
    }

    public enum PlayerFighterControlMode {
        REGROUP,
        ENGAGE,
        DIVISION
    }

    private static CombatEngineAPI trackedPlayerEngine = null;
    private static ShipAPI trackedPlayerShip = null;
    private static boolean trackedPlayerShipHadManualHelm = false;
    private static boolean trackedPlayerShipInDivision = false;
    private static PlayerFighterControlMode playerFighterMode = PlayerFighterControlMode.REGROUP;
    private static boolean visitedOppositeManualMode = false;
    private static boolean expectedPlayerPullBack = true;
    private static final float RAD_TO_DEG = 57.2957795f;
    private static final java.util.WeakHashMap<ShipAPI, CarrierBayComposition> CARRIER_BAY_COMP_CACHE =
            new java.util.WeakHashMap<>();

    public static void resetForNewBattle() {
        activeVoidstrikes.clear();
        recentVoidstrikeHistory.clear();
        cachedAliveFighters.clear();
        flankingGateClearedTargetByFighter.clear();
        latchedFlankSignByTarget.clear();
        CARRIER_BAY_COMP_CACHE.clear();
        cachedVisibleEnemiesForSide0.clear();
        cachedVisibleEnemiesForSide1.clear();
        cachedVisibleEnemiesEngine0 = null;
        cachedVisibleEnemiesEngine1 = null;
        cachedVisibleEnemiesTime0 = -999f;
        cachedVisibleEnemiesTime1 = -999f;
        cachedVisibleEnemiesRawCount0 = -1;
        cachedVisibleEnemiesRawCount1 = -1;
        frameCachedCombatShipsSide0 = null;
        frameCachedCombatShipsSide1 = null;
        nextVoidstrikeNumberBySide[0] = 1;
        nextVoidstrikeNumberBySide[1] = 1;
        nextVoidstrikeNumberBySide[2] = 1;
        lastCulminationReasonBySide[0] = null;
        lastCulminationReasonBySide[1] = null;
        lastCulminationReasonBySide[2] = null;
        lastVoidstrikeUpdateEngine = null;
        lastVoidstrikeUpdateTime = -100f;
        lastVoidstrikePlayerGroup = null;
        lastVoidstrikeAlliedGroup = null;
        lastVoidstrikeEnemyGroup = null;
        trackedPlayerEngine = null;
        trackedPlayerShip = null;
        trackedPlayerShipHadManualHelm = false;
        trackedPlayerShipInDivision = false;
        playerFighterMode = PlayerFighterControlMode.REGROUP;
        visitedOppositeManualMode = false;
        expectedPlayerPullBack = true;
    }

    public static PlayerFighterControlMode getPlayerFighterControlMode() {
        return playerFighterMode;
    }

    public static ShipAPI safeGetPlayerShip(CombatEngineAPI engine) {
        if (engine == null) return null;
        try {
            return engine.getPlayerShip();
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static boolean isCarrierUnderDivisionFighterControl(ShipAPI carrier) {
        if (carrier == null) return true;
        if (carrier != trackedPlayerShip) return true;
        if (carrier.getShipAI() != null) return true;
        return trackedPlayerShipInDivision && playerFighterMode == PlayerFighterControlMode.DIVISION;
    }

    public static boolean isCarrierUnderDivisionFighterControl(CombatEngineAPI engine, ShipAPI carrier) {
        if (carrier == null || engine == null) return true;
        ShipAPI pShip = (trackedPlayerEngine == engine) ? trackedPlayerShip : safeGetPlayerShip(engine);
        if (carrier != pShip) return true;
        // When Autopilot (U) is active, ShipAI drives the ship and Division AI coordinates its strike craft.
        if (carrier.getShipAI() != null) return true;
        return trackedPlayerShip == carrier && trackedPlayerShipInDivision
                && playerFighterMode == PlayerFighterControlMode.DIVISION;
    }

    public static void syncExpectedPlayerPullBackFromDivisionAi(ShipAPI carrier) {
        if (carrier != null && carrier == trackedPlayerShip
                && trackedPlayerShipHadManualHelm
                && trackedPlayerShipInDivision
                && playerFighterMode == PlayerFighterControlMode.DIVISION) {
            expectedPlayerPullBack = carrier.isPullBackFighters();
        }
    }

    public static void releaseCarrierFromDivisionFighterControl(
            ShipAPI carrier,
            DivisionState div,
            boolean clearCarrierForceTimers) {
        if (carrier == null) return;
        if (clearCarrierForceTimers) {
            carrier.setForceCarrierPullBackTime(0f);
            carrier.setForceCarrierTargetTime(0f);
            carrier.setForceCarrierTarget(null);
        }
        ShipwideAIFlags cFlags = carrier.getAIFlags();
        if (cFlags != null) {
            cFlags.unsetFlag(AIFlags.CARRIER_FIGHTER_TARGET);
        }
        if (div != null && carrier.getId() != null) {
            div.fighterPullbackShipIds.remove(carrier.getId());
        }
        if (carrier.getMutableStats() != null && carrier.getMutableStats().getFighterWingRange() != null) {
            carrier.getMutableStats().getFighterWingRange().unmodify(VOIDSTRIKE_MAX_RANGE_STAT_ID);
        }
        List<FighterWingAPI> wings = carrier.getAllWings();
        if (wings != null) {
            for (int w = 0; w < wings.size(); w++) {
                FighterWingAPI wing = wings.get(w);
                if (wing == null || wing.getWingMembers() == null) continue;
                List<ShipAPI> members = wing.getWingMembers();
                for (int i = 0; i < members.size(); i++) {
                    ShipAPI f = members.get(i);
                    if (f == null) continue;
                    if (f.getId() != null) {
                        flankingGateClearedTargetByFighter.remove(f.getId());
                    }
                    ShipwideAIFlags flags = f.getAIFlags();
                    if (flags != null) {
                        flags.unsetFlag(AIFlags.ESCORT_OTHER_SHIP);
                        flags.unsetFlag(AIFlags.MOVEMENT_DEST);
                        flags.unsetFlag(AIFlags.DO_NOT_PURSUE);
                        flags.unsetFlag(AIFlags.MANEUVER_TARGET);
                        flags.unsetFlag(AIFlags.CARRIER_FIGHTER_TARGET);
                    }
                }
            }
        }
    }

    /**
     * Keybind-agnostic 3-state fighter posture controller for player-piloted division ships:
     * <ul>
     *   <li>Player-piloted ships ALWAYS initialize in Starsector's default fighter posture ({@code REGROUP} when
     *       {@code ship.isPullBackFighters()} is {@code true}, {@code ENGAGE} when {@code false}).</li>
     *   <li>When assigned to a Division, pressing {@code SHIP_PULL_BACK_FIGHTERS} (default {@code Z}) cycles cleanly
     *       across {@code Regroup -> Engage -> Division Control} (and out of {@code Division Control} adaptively into
     *       whichever manual posture immediately flips the current fighter state, followed by the opposite manual
     *       posture, then back to {@code Division Control}).</li>
     *   <li>Unassigned player ships remain in pure 2-state vanilla {@code Regroup <-> Engage}.</li>
     * </ul>
     */
    public static void advancePlayerFighterControlCycle(CombatEngineAPI engine, BattleGroupState playerGroup) {
        if (engine == null) return;
        if (trackedPlayerEngine != engine) {
            trackedPlayerEngine = engine;
            trackedPlayerShip = null;
            trackedPlayerShipHadManualHelm = false;
            trackedPlayerShipInDivision = false;
            playerFighterMode = PlayerFighterControlMode.REGROUP;
            visitedOppositeManualMode = false;
            expectedPlayerPullBack = true;
        }

        ShipAPI pShip = safeGetPlayerShip(engine);
        if (pShip == null || !pShip.isAlive() || pShip.isHulk() || pShip.isShuttlePod()) {
            trackedPlayerShip = null;
            trackedPlayerShipHadManualHelm = false;
            trackedPlayerShipInDivision = false;
            return;
        }

        List<FighterWingAPI> wings = pShip.getAllWings();
        boolean hasFighterWings = (wings != null && !wings.isEmpty()) || pShip.getNumFighterBays() > 0;
        DivisionState pDiv = (playerGroup != null && pShip.getId() != null)
                ? playerGroup.shipIdToDivision.get(pShip.getId())
                : null;
        boolean inDivision = (pDiv != null);
        boolean manualHelm = (pShip.getShipAI() == null);

        if (!hasFighterWings) {
            trackedPlayerShip = pShip;
            trackedPlayerShipHadManualHelm = manualHelm;
            trackedPlayerShipInDivision = inDivision;
            expectedPlayerPullBack = pShip.isPullBackFighters();
            return;
        }

        // Ship transfer (X) or initial spawn, or toggling Autopilot (U) OFF back to manual helm:
        // Start manual control in the ship's current vanilla fighter posture (default Regroup at spawn).
        if (pShip != trackedPlayerShip || (manualHelm && !trackedPlayerShipHadManualHelm)) {
            boolean switchedFromAiHelm = (pShip == trackedPlayerShip && !trackedPlayerShipHadManualHelm)
                    || (trackedPlayerShip != null && pShip != trackedPlayerShip);
            trackedPlayerShip = pShip;
            trackedPlayerShipHadManualHelm = manualHelm;
            trackedPlayerShipInDivision = inDivision;
            boolean curPullBack = pShip.isPullBackFighters();
            playerFighterMode = curPullBack ? PlayerFighterControlMode.REGROUP : PlayerFighterControlMode.ENGAGE;
            visitedOppositeManualMode = false;
            expectedPlayerPullBack = curPullBack;
            if (manualHelm) {
                releaseCarrierFromDivisionFighterControl(pShip, pDiv, switchedFromAiHelm);
            }
            return;
        }

        // Autopilot (U) ON: Division AI controls fighters alongside ShipAI.
        if (!manualHelm) {
            trackedPlayerShipHadManualHelm = false;
            trackedPlayerShipInDivision = inDivision;
            expectedPlayerPullBack = pShip.isPullBackFighters();
            return;
        }

        // Division membership changed mid-battle (e.g. player assigned/unassigned flagship in Warroom):
        if (inDivision != trackedPlayerShipInDivision) {
            trackedPlayerShipInDivision = inDivision;
            if (!inDivision && playerFighterMode == PlayerFighterControlMode.DIVISION) {
                boolean curPullBack = pShip.isPullBackFighters();
                playerFighterMode = curPullBack ? PlayerFighterControlMode.REGROUP : PlayerFighterControlMode.ENGAGE;
                visitedOppositeManualMode = false;
                expectedPlayerPullBack = curPullBack;
                releaseCarrierFromDivisionFighterControl(pShip, null, true);
                return;
            }
        }

        boolean actualPullBack = pShip.isPullBackFighters();
        if (!inDivision) {
            // Unassigned player ship: pure 2-state vanilla Regroup <-> Engage
            playerFighterMode = actualPullBack ? PlayerFighterControlMode.REGROUP : PlayerFighterControlMode.ENGAGE;
            visitedOppositeManualMode = false;
            expectedPlayerPullBack = actualPullBack;
            return;
        }

        // Detect player pressing SHIP_PULL_BACK_FIGHTERS (Z or custom keybind) via unexpected flip of pullBackFighters
        if (actualPullBack != expectedPlayerPullBack) {
            if (playerFighterMode == PlayerFighterControlMode.DIVISION) {
                // Step out of Division Control into the immediate manual posture vanilla just toggled into
                playerFighterMode = actualPullBack ? PlayerFighterControlMode.REGROUP : PlayerFighterControlMode.ENGAGE;
                visitedOppositeManualMode = false;
                expectedPlayerPullBack = actualPullBack;
                releaseCarrierFromDivisionFighterControl(pShip, pDiv, false);
            } else if (!visitedOppositeManualMode) {
                // 1st Z press from initial manual posture -> opposite manual posture (e.g. Regroup -> Engage)
                playerFighterMode = actualPullBack ? PlayerFighterControlMode.REGROUP : PlayerFighterControlMode.ENGAGE;
                visitedOppositeManualMode = true;
                expectedPlayerPullBack = actualPullBack;
            } else {
                // 2nd Z press after visiting both manual postures -> enter Division Control!
                playerFighterMode = PlayerFighterControlMode.DIVISION;
                visitedOppositeManualMode = false;
                pShip.setForceCarrierPullBackTime(0f);
                pShip.setForceCarrierTargetTime(0f);
                pShip.setForceCarrierTarget(null);
                // Immediately run Division strike-craft C2 for this carrier so posture syncs on this exact frame
                ShipAPI focusEnemy = resolveVoidstrikeFocusShip(pDiv);
                int cIdx = pDiv.getAliveMembers().indexOf(pShip);
                if (cIdx < 0) cIdx = 0;
                dressShipStrikeCraftInFormation(
                        pShip, cIdx, focusEnemy, pDiv, playerGroup, engine.getTotalElapsedTime(false));
                expectedPlayerPullBack = pShip.isPullBackFighters();
            }
        } else if (playerFighterMode != PlayerFighterControlMode.DIVISION) {
            // Enforce locked manual posture so nothing can drift pullBackFighters while under manual control
            boolean wantPullBack = (playerFighterMode == PlayerFighterControlMode.REGROUP);
            if (actualPullBack != wantPullBack) {
                pShip.setPullBackFighters(wantPullBack);
            }
            expectedPlayerPullBack = wantPullBack;
        }
    }

    static final Map<String, String> flankingGateClearedTargetByFighter = new HashMap<>();
    static final Map<String, Float> latchedFlankSignByTarget = new HashMap<>();

    // Bounded Voidstrike sortie doctrine driven by the Maximum Average Effective Massed Strike Package upon execution.
    public static final String VOIDSTRIKE_MAX_RANGE_STAT_ID = "divai_voidstrike_max_range";
    static final float SORTIE_ARRIVAL_RADIUS = 920f;
    static final float APPROACH_TIMEOUT_SECONDS = 48f;
    static final float STRIKE_PASS_CULMINATION_SECONDS = 24f;
    static final float MAX_SORTIE_DURATION_SECONDS = 240f;
    static final float BOMBER_RELEASE_GRACE_SECONDS = 6f;
    static final float TARGET_ESCAPE_DISTANCE = 4200f;
    static final float TARGET_REJOIN_RADIUS = 950f;
    static final float SORTIE_COHESION_RADIUS = 1400f;
    static final float SORTIE_ATTRITION_FRACTION = 0.25f;
    static final float EGRESS_RECOVERY_RADIUS = 700f;
    static final float EGRESS_MAX_SECONDS = 6.5f;
    static BattleGroupState lastVoidstrikePlayerGroup;
    static BattleGroupState lastVoidstrikeAlliedGroup;
    static BattleGroupState lastVoidstrikeEnemyGroup;
    static final List<ShipAPI> cachedAliveFighters = new ArrayList<>();
    private static MethodHandle fighterAiReturnDataSetter = null;
    private static boolean fighterAiReturnDataSetterResolved = false;

    /**
     * Item D: Updates Coordinated vs. Uncoordinated Voidstrike staging for deck strikes and multi-division strikes:
     *  - UNCOORDINATED: voidstrikeStage = 2 immediately (wings attack in successive dispersed waves).
     *  - COORDINATED:
     *      * Stage 0 (Orbit Carrier, ~1.8s): Newly launched squadrons circle around their carrier as the deck cycle launches.
     *      * Stage 1 (Form Up at Marshal Point nearby, ~2.4s or until >= 72% of airborne wings reach the marshal point):
     *        Squadrons converge on a marshalling point ~420u ahead of the carrier division (or shared multi-division
     *        marshalling point for OTC StrikePlan participants) and dress into their Voidstrike formation & depth.
     *      * Stage 2 (Massed Voidstrike Attack Run): All marshalled squadrons unleash together onto the target!
     */
    public static void updateDivisionVoidstrikeStaging(
            DivisionState div,
            BattleGroupState myGroup,
            ShipAPI focusEnemyShip,
            float now) {
        if (div == null) return;

        boolean hasWings = false;
        int airborneWings = 0;
        int wingsClearedCarriers = 0;
        int wingsCommittedDownrange = 0;
        Set<String> reservedCapKeys = computeReservedCapWingKeys(div);
        for (ShipAPI m : div.getAliveMembers()) {
            if (!isCarrierUnderDivisionFighterControl(m)) continue;
            if (m.getAllWings() != null && !m.getAllWings().isEmpty()) {
                List<com.fs.starfarer.api.combat.FighterWingAPI> mWings = m.getAllWings();
                for (int wIdx = 0; wIdx < mWings.size(); wIdx++) {
                    com.fs.starfarer.api.combat.FighterWingAPI w = mWings.get(wIdx);
                    if (w == null || isSupportEscortOnlyWing(m, w)) continue;
                    if (reservedCapKeys.contains(buildCarrierWingKey(m, wIdx))) continue;
                    hasWings = true;
                    if (w.getWingMembers() != null && !w.getWingMembers().isEmpty()) {
                        airborneWings++;
                        ShipAPI leader = w.getLeader();
                        if (leader != null && leader.isAlive() && !w.isReturning(leader)) {
                            float dCarrier = DivisionUiWidgets.distance(leader.getLocation(), m.getLocation());
                            if (dCarrier >= 130f) wingsClearedCarriers++;
                            if (dCarrier >= 460f) wingsCommittedDownrange++;
                        }
                    }
                }
            }
        }
        CombatEngineAPI stagingEngine = (lastVoidstrikeUpdateEngine != null)
                ? lastVoidstrikeUpdateEngine
                : Global.getCombatEngine();
        boolean focusVisible = focusEnemyShip != null
                && focusEnemyShip.isAlive()
                && !focusEnemyShip.isHulk()
                && OtcAI.isShipVisibleToSide(stagingEngine, div.side, focusEnemyShip);
        if (!hasWings || !focusVisible) {
            div.voidstrikeStage = 0;
            div.voidstrikeLastTargetKey = null;
            return;
        }

        DivisionIntentType scIntent = div.getEffectiveStrikeCraftIntent();
        DivisionState scTargetEnemyDiv = div.getEffectiveStrikeCraftTargetEnemyDivision();
        boolean isDeckOrMultiDivStrike = scIntent == DivisionIntentType.LAUNCH_DECKLOAD_STRIKE
                || scIntent == DivisionIntentType.LAUNCH_ALPHA_STRIKE
                || scIntent == DivisionIntentType.LAUNCH_SEARCH_AND_DESTROY
                || scIntent == DivisionIntentType.MARSHAL_FOR_STRIKE
                || scIntent == DivisionIntentType.FLY_CYCLIC_STRIKES
                || scIntent == DivisionIntentType.FLY_FIGHTER_SWEEP
                || scIntent == DivisionIntentType.FLY_ARMED_RECONNAISSANCE
                || scIntent == DivisionIntentType.TOT_ALPHA_STRIKE
                || scIntent == DivisionIntentType.PRESS_HOME
                || (myGroup != null && myGroup.strikePlan != null && myGroup.strikePlan.participants.contains(div));

        // Physical egress recovery tracking: after a Voidstrike culminates, div.voidstrikeEgressActive remains true
        // until surviving airborne fighters have physically returned within EGRESS_RECOVERY_RADIUS of their carriers
        // (never merely w.isReturning(leader) while still 2000u downrange!).
        if (div.voidstrikeEgressActive) {
            float elapsedEgress = Math.max(0f, now - div.voidstrikeStageStartTime);
            int recoveredFighters = 0;
            int countedFighters = 0;
            for (ShipAPI m : div.getAliveMembers()) {
                if (!isCarrierUnderDivisionFighterControl(m)) continue;
                if (m.getAllWings() == null) continue;
                for (com.fs.starfarer.api.combat.FighterWingAPI w : m.getAllWings()) {
                    if (w == null || w.getWingMembers() == null) continue;
                    for (ShipAPI f : w.getWingMembers()) {
                        if (f == null || !f.isAlive() || f.isHulk() || f.isExpired()) continue;
                        countedFighters++;
                        if (DivisionUiWidgets.distance(f.getLocation(), m.getLocation()) <= EGRESS_RECOVERY_RADIUS) {
                            recoveredFighters++;
                        }
                    }
                }
            }
            boolean recoveredEnough = countedFighters == 0
                    || recoveredFighters >= Math.max(1, Math.round(countedFighters * 0.75f));
            if (recoveredEnough || elapsedEgress >= EGRESS_MAX_SECONDS) {
                div.voidstrikeEgressActive = false;
                div.culminatedVoidstrikeWingKeys.clear();
                div.culminatedVoidstrikeTargetKey = null;
                div.voidstrikeStageStartTime = now;
            } else {
                return;
            }
        }

        if (div.voidstrikeCoordination == VoidstrikeCoordinationMode.UNCOORDINATED
                && scIntent != DivisionIntentType.MARSHAL_FOR_STRIKE) {
            div.voidstrikeStage = 2;
            return;
        }
        if (!isDeckOrMultiDivStrike) {
            div.voidstrikeStage = 2;
            return;
        }

        // Compute nearby marshalling point (~360u ahead of carrier division centroid toward focusEnemyShip;
        // if part of a multi-division StrikePlan, blend 40% toward the StrikePlan's shared axis)
        Vector2f anchor = (div.centroid.x != 0f || div.centroid.y != 0f)
                ? div.centroid
                : ((div.flagship != null && div.flagship.isAlive() && !div.flagship.isHulk())
                ? div.flagship.getLocation()
                : div.centroid);
        float dx = focusEnemyShip.getLocation().x - anchor.x;
        float dy = focusEnemyShip.getLocation().y - anchor.y;
        float dist = (float) Math.sqrt(dx * dx + dy * dy);
        float dirX = dist > 1f ? (dx / dist) : 0f;
        float dirY = dist > 1f ? (dy / dist) : (div.side == 0 ? 1f : -1f);
        float marshalLead = Math.min(380f, Math.max(240f, dist * 0.20f));
        float mx = anchor.x + dirX * marshalLead;
        float my = anchor.y + dirY * marshalLead;

        if (myGroup != null && myGroup.strikePlan != null
                && myGroup.strikePlan.participants.size() >= 2
                && myGroup.strikePlan.participants.contains(div)) {
            float sumX = 0f;
            float sumY = 0f;
            int cnt = 0;
            for (DivisionState pDiv : myGroup.strikePlan.participants) {
                if (pDiv != null && pDiv.isAbleCombatEffective() && pDiv.hasCarrierCapability) {
                    sumX += pDiv.centroid.x;
                    sumY += pDiv.centroid.y;
                    cnt++;
                }
            }
            if (cnt >= 2) {
                float avgX = sumX / cnt + dirX * marshalLead;
                float avgY = sumY / cnt + dirY * marshalLead;
                mx = mx * 0.60f + avgX * 0.40f;
                my = my * 0.60f + avgY * 0.40f;
            }
        }
        div.voidstrikeMarshalPoint.set(mx, my);

        String targetKey = (scTargetEnemyDiv != null ? scTargetEnemyDiv.id : focusEnemyShip.getId());
        boolean hadPreviousTarget = (div.voidstrikeLastTargetKey != null);
        boolean targetChanged = (!hadPreviousTarget || !div.voidstrikeLastTargetKey.equals(targetKey));

        // If enemy is already at point-blank knife-fight range (< 850u), skip staging and strike immediately
        if (dist < 850f && scIntent != DivisionIntentType.MARSHAL_FOR_STRIKE) {
            div.voidstrikeStage = 2;
            div.voidstrikeLastTargetKey = targetKey;
            return;
        }

        // Item C: If a strike wave is already airborne downrange in Stage 2 (hadPreviousTarget && wingsCommittedDownrange > 0)
        // and the target changes mid-flight (e.g. target ship destroyed or retargeted), do NOT reset to Stage 0 and
        // abort the airborne wave! Keep voidstrikeStage = 2 so the airborne squadrons press home on the new target!
        if (targetChanged) {
            div.voidstrikeLastTargetKey = targetKey;
            if (hadPreviousTarget) {
                if (div.voidstrikeStage == 2 && (wingsCommittedDownrange > 0 || wingsClearedCarriers > 0)) {
                    return;
                }
                if (scIntent != DivisionIntentType.MARSHAL_FOR_STRIKE
                        && div.voidstrikeStage == 1 && wingsClearedCarriers > 0) {
                    return;
                }
            }
            div.voidstrikeStage = 0;
            div.voidstrikeStageStartTime = now;
        }

        // During OTC MARSHAL_FOR_STRIKE countdown, keep wings in Stage 0 -> Stage 1 at the marshal point
        // (instead of pulling them back into carrier bays!) so they are already formed up when the strike commits!
        // However, if armed strike craft are already committed downrange in Stage 2, never yank them back mid-run!
        if (scIntent == DivisionIntentType.MARSHAL_FOR_STRIKE) {
            if (div.voidstrikeStage == 2) {
                if (wingsCommittedDownrange == 0 || !hasArmedStrikeCraftCommittedDownrange(div)) {
                    div.voidstrikeStage = 1;
                    div.voidstrikeStageStartTime = now;
                }
            } else if (div.voidstrikeStage == 0) {
                float elapsed = Math.max(0f, now - div.voidstrikeStageStartTime);
                if ((elapsed >= 1.1f && airborneWings > 0)
                        || wingsClearedCarriers >= Math.max(1, Math.round(airborneWings * 0.65f))) {
                    div.voidstrikeStage = 1;
                    div.voidstrikeStageStartTime = now;
                }
            }
            return;
        }

        float elapsedInStage = Math.max(0f, now - div.voidstrikeStageStartTime);
        if (div.voidstrikeStage == 0) {
            if (div.voidstrikeEgressActive) {
                // Egress: the previous sortie culminated; wait until wings recover near their carriers
                // (or all bomber wings in the division have rearmed near their carriers so fast/Recall decks do not sit idle!)
                int recovered = 0;
                int counted = 0;
                int bomberCounted = 0;
                int bomberReadyNearDeck = 0;
                for (ShipAPI m : div.getAliveMembers()) {
                    if (!isCarrierUnderDivisionFighterControl(m)) continue;
                    if (m.getAllWings() == null) continue;
                    for (com.fs.starfarer.api.combat.FighterWingAPI w : m.getAllWings()) {
                        if (w == null || w.getLeader() == null || !w.getLeader().isAlive()) continue;
                        ShipAPI ldr = w.getLeader();
                        counted++;
                        boolean nearDeck = DivisionUiWidgets.distance(ldr.getLocation(), m.getLocation()) <= EGRESS_RECOVERY_RADIUS;
                        if (nearDeck) recovered++;
                        boolean isB = (w.getSpec() != null && w.getSpec().isBomber())
                                || w.getRole() == com.fs.starfarer.api.loading.WingRole.BOMBER
                                || hasFiniteAmmoStrikeWeapons(ldr);
                        if (isB) {
                            bomberCounted++;
                            if (nearDeck && !w.isReturning(ldr) && hasUnexpendedStrikeOrdnance(ldr, true)) {
                                bomberReadyNearDeck++;
                            }
                        }
                    }
                }
                boolean allBombersRearmedReady = bomberCounted > 0
                        && bomberReadyNearDeck >= bomberCounted
                        && elapsedInStage >= 2.5f;
                boolean recoveredEnough = counted == 0
                        || recovered >= Math.max(1, Math.round(counted * 0.7f))
                        || allBombersRearmedReady;
                if (!recoveredEnough && elapsedInStage < EGRESS_MAX_SECONDS) {
                    return;
                }
                div.voidstrikeEgressActive = false;
                div.voidstrikeStageStartTime = now;
                return;
            }
            // Stage 0: Squadrons launch and clear their carrier decks (~1.2s)
            if (elapsedInStage >= 1.2f && airborneWings > 0) {
                div.voidstrikeStage = 1;
                div.voidstrikeStageStartTime = now;
            }
        } else if (div.voidstrikeStage == 1) {
            // Stage 1: Squadrons form up at the marshalling point; wait until >= 70% of airborne wings are within
            // 420u of voidstrikeMarshalPoint, then execute Stage 2 and snapshot the Maximum Average Effective Massed Strike Package!
            int assembledWings = 0;
            for (ShipAPI m : div.getAliveMembers()) {
                if (!isCarrierUnderDivisionFighterControl(m)) continue;
                if (m.getAllWings() == null) continue;
                for (com.fs.starfarer.api.combat.FighterWingAPI w : m.getAllWings()) {
                    if (w == null || w.getLeader() == null || !w.getLeader().isAlive()) continue;
                    if (DivisionUiWidgets.distance(w.getLeader().getLocation(), div.voidstrikeMarshalPoint) <= 420f) {
                        assembledWings++;
                    }
                }
            }
            boolean majorityAssembled = airborneWings > 0 && assembledWings >= Math.max(1, Math.round(airborneWings * 0.70f));
            float maxStage1Wait = (airborneWings >= 2) ? 2.8f : 2.2f;
            if ((elapsedInStage >= 1.2f && majorityAssembled) || elapsedInStage >= maxStage1Wait) {
                div.voidstrikeStage = 2;
                div.voidstrikeStageStartTime = now;
                MassedStrikePackageProfile pkg = computeMassedStrikePackageProfile(div, focusEnemyShip);
                div.lastVoidstrikePackageMass = pkg.maxEffectivePackageMass;
                div.lastVoidstrikeEffectiveSpeed = pkg.effectivePackageSpeed;
                div.lastVoidstrikeApproachTimeoutSec = pkg.packageApproachTimeoutSec;
                div.lastVoidstrikePassTimeoutSec = pkg.packageStrikePassTimeoutSec;
            }
        } else if (div.voidstrikeStage == 2) {
            MassedStrikePackageProfile pkg = computeMassedStrikePackageProfile(div, focusEnemyShip);
            if (pkg.maxEffectivePackageMass > 0f) {
                div.lastVoidstrikePackageMass = Math.max(div.lastVoidstrikePackageMass, pkg.maxEffectivePackageMass);
                div.lastVoidstrikeEffectiveSpeed = pkg.effectivePackageSpeed;
                div.lastVoidstrikeApproachTimeoutSec = Math.max(div.lastVoidstrikeApproachTimeoutSec, pkg.packageApproachTimeoutSec);
                div.lastVoidstrikePassTimeoutSec = Math.max(div.lastVoidstrikePassTimeoutSec, pkg.packageStrikePassTimeoutSec);
            }
            // In cyclic / deckload strikes, if all strike craft returned near carrier after a long run (> 14s), re-marshal next wave
            if (elapsedInStage >= 14.5f && airborneWings > 0) {
                int nearCarrier = 0;
                for (ShipAPI m : div.getAliveMembers()) {
                    if (!isCarrierUnderDivisionFighterControl(m)) continue;
                    if (m.getAllWings() == null) continue;
                    for (com.fs.starfarer.api.combat.FighterWingAPI w : m.getAllWings()) {
                        if (w == null || w.getLeader() == null || !w.getLeader().isAlive()) continue;
                        if (DivisionUiWidgets.distance(w.getLeader().getLocation(), m.getLocation()) <= 340f) {
                            nearCarrier++;
                        }
                    }
                }
                if (nearCarrier >= Math.max(1, Math.round(airborneWings * 0.75f))) {
                    div.voidstrikeStage = 0;
                    div.voidstrikeStageStartTime = now;
                }
            }
        }
    }

    /**
     * Computes the effective [strikeWidth, strikeDepth] for {@code totalUnits} squadrons/craft given
     * requested {@code reqWidth} (1..10) and {@code reqDepth} (1..10).
     * If {@code reqWidth} and {@code reqDepth} cannot be achieved together ({@code reqWidth * reqDepth != totalUnits}),
     * averages each requested dimension with the feasible dimension implied by the other:
     *   {@code feasibleWidth = totalUnits / reqDepth}, {@code feasibleDepth = totalUnits / reqWidth},
     *   {@code effWidth = round(0.5 * (reqWidth + feasibleWidth))},
     *   {@code effDepth = round(0.5 * (reqDepth + feasibleDepth))}.
     */
    public static int[] computeCompromiseStrikeWidthAndDepth(int totalUnits, int reqWidth, int reqDepth) {
        int n = Math.max(1, totalUnits);
        int w = Math.max(1, Math.min(10, reqWidth));
        int d = Math.max(1, Math.min(10, reqDepth));
        if (w * d == n) {
            return new int[]{w, d};
        }
        float feasibleW = Math.max(1f, (float) n / d);
        float feasibleD = Math.max(1f, (float) n / w);
        int effW = Math.max(1, Math.min(10, Math.round(0.5f * (w + feasibleW))));
        int effD = Math.max(1, Math.min(10, Math.round(0.5f * (d + feasibleD))));
        return new int[]{effW, effD};
    }

    /**
     * Computes the 2D formation offset (in units) for a strike craft inside its squadron (and rank depth 1..10
     * during Voidstrikes) for Items E, D2, F, G, and H.
     */
    public static Vector2f computeSquadronCraftSlotOffset(
            SquadronFormation formation,
            int craftIdx,
            int craftCount,
            int squadronRankIdx,
            int squadronDepth,
            float craftSpacing,
            float fwdX,
            float fwdY,
            float rightX,
            float rightY) {
        return computeSquadronCraftSlotOffset(
                formation, craftIdx, craftCount, squadronRankIdx, squadronDepth, 0, 1,
                craftSpacing, fwdX, fwdY, rightX, rightY);
    }

    /**
     * Overloaded squadron craft slot offset calculator that incorporates both Voidstrike Strike Depth (1..10)
     * and Strike Width (1..10) with automatic averaging when width and depth cannot be achieved together.
     */
    public static Vector2f computeSquadronCraftSlotOffset(
            SquadronFormation formation,
            int craftIdx,
            int craftCount,
            int squadronRankIdx,
            int squadronDepth,
            int squadronColIdx,
            int squadronWidth,
            float craftSpacing,
            float fwdX,
            float fwdY,
            float rightX,
            float rightY) {

        SquadronFormation fm = formation != null ? formation : SquadronFormation.WEDGE;
        int n = Math.max(1, craftCount);
        int idx = Math.max(0, Math.min(n - 1, craftIdx));
        float sp = Math.max(28f, craftSpacing);

        // Lateral index centered around 0
        float centered = idx - (n - 1) * 0.5f;
        int wingSide = (idx % 2 == 1) ? 1 : -1;
        int pairRank = (idx + 1) / 2;

        float localFwd = 0f;
        float localRight = 0f;

        switch (fm) {
            case LINE_ABREAST:
                localRight = centered * sp;
                localFwd = 0f;
                break;
            case LINE_AHEAD:
                localRight = 0f;
                localFwd = -idx * sp * 0.92f;
                break;
            case WEDGE:
                if (idx == 0) {
                    localFwd = sp * 0.45f;
                    localRight = 0f;
                } else {
                    localRight = wingSide * pairRank * sp * 0.85f;
                    localFwd = (sp * 0.45f) - pairRank * sp * 0.72f;
                }
                break;
            case REVERSE_WEDGE:
                if (idx == 0) {
                    localFwd = -sp * 0.45f;
                    localRight = 0f;
                } else {
                    localRight = wingSide * pairRank * sp * 0.85f;
                    localFwd = (-sp * 0.45f) + pairRank * sp * 0.72f;
                }
                break;
            case CIRCLE: {
                float angDeg = (360f * idx) / n;
                float rad = Math.max(sp * 0.65f, (n * sp) / 6.2831853f);
                localFwd = CombatPhysicsProfile.fastCosDeg(angDeg) * rad;
                localRight = CombatPhysicsProfile.fastSinDeg(angDeg) * rad;
                break;
            }
            case SEMICIRCLE: {
                float tDeg = (n <= 1) ? 0f : ((idx / (float) (n - 1)) * 180f - 90f);
                float rad = Math.max(sp * 0.75f, n * sp * 0.34f);
                localFwd = CombatPhysicsProfile.fastCosDeg(tDeg) * rad * 0.65f;
                localRight = CombatPhysicsProfile.fastSinDeg(tDeg) * rad;
                break;
            }
            case REVERSE_SEMICIRCLE: {
                float tDeg = (n <= 1) ? 0f : ((idx / (float) (n - 1)) * 180f - 90f);
                float rad = Math.max(sp * 0.75f, n * sp * 0.34f);
                localFwd = -CombatPhysicsProfile.fastCosDeg(tDeg) * rad * 0.65f;
                localRight = CombatPhysicsProfile.fastSinDeg(tDeg) * rad;
                break;
            }
        }

        // Apply multi-rank Voidstrike Squadron Depth (1..10) and Strike Width (1..10):
        int clampedDepth = Math.max(1, Math.min(10, squadronDepth));
        if (clampedDepth > 1 && squadronRankIdx > 0) {
            int effRank = squadronRankIdx % clampedDepth;
            localFwd -= effRank * Math.max(85f, sp * 1.95f);
        }
        int clampedWidth = Math.max(1, Math.min(10, squadronWidth));
        if (clampedWidth > 1) {
            int effCol = Math.max(0, squadronColIdx) % clampedWidth;
            float centeredCol = effCol - (clampedWidth - 1) * 0.5f;
            localRight += centeredCol * Math.max(92f, sp * 2.15f);
        }

        return new Vector2f(
                fwdX * localFwd + rightX * localRight,
                fwdY * localFwd + rightY * localRight);
    }

    public static final String DEFENSIVE_TARGETING_ARRAY_HULLMOD_ID = "defensive_targeting_array";
    public static final String STAY_IN_FRONT_FIGHTER_TAG = "stay_in_front_of_ship";

    public static class CarrierBayComposition {
        public int totalWings;
        public int tetheredZeroRangeWings;
        public int rangedSupportEscortWings;
        public int offensiveCapableWings;
        public float maxOffensiveWingRange;
        public float maxSupportEscortWingRange;

        public boolean isAllTetheredZeroRange() {
            return totalWings > 0 && offensiveCapableWings == 0 && rangedSupportEscortWings == 0;
        }

        public boolean isPureSupportOrTethered() {
            return totalWings > 0 && offensiveCapableWings == 0;
        }

        public boolean hasOffensiveCapableWings() {
            return offensiveCapableWings > 0;
        }
    }

    /**
     * Returns true if {@code carrier} has a hullmod (such as vanilla {@code defensive_targeting_array} or a modded
     * fighter-tethering hullmod) that zeroes {@code FighterWingRange} or chains all spawned strike craft to the hull.
     */
    public static boolean isCarrierFighterRangeZeroedByHullmod(ShipAPI carrier) {
        if (carrier == null) return false;
        try {
            if (carrier.getVariant() != null) {
                if (carrier.getVariant().hasHullMod(DEFENSIVE_TARGETING_ARRAY_HULLMOD_ID)) {
                    return true;
                }
                if (carrier.getVariant().getHullMods() != null
                        && carrier.getVariant().getHullMods().contains(DEFENSIVE_TARGETING_ARRAY_HULLMOD_ID)) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            if (carrier.getMutableStats() != null && carrier.getMutableStats().getFighterWingRange() != null) {
                com.fs.starfarer.api.combat.StatBonus sb = carrier.getMutableStats().getFighterWingRange();
                if (!sb.isUnmodified() && sb.computeEffective(1000f) <= 1f) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        List<com.fs.starfarer.api.combat.FighterWingAPI> wings = carrier.getAllWings();
        if (wings != null && !wings.isEmpty()) {
            int aliveChecked = 0;
            int taggedCount = 0;
            for (com.fs.starfarer.api.combat.FighterWingAPI w : wings) {
                if (w == null || w.getWingMembers() == null) continue;
                for (ShipAPI f : w.getWingMembers()) {
                    if (f == null || !f.isAlive() || f.isHulk()) continue;
                    aliveChecked++;
                    if (f.hasTag(STAY_IN_FRONT_FIGHTER_TAG)) {
                        taggedCount++;
                    }
                }
            }
            if (aliveChecked > 0 && taggedCount == aliveChecked) {
                return true;
            }
        }
        return false;
    }

    /**
     * Returns true if {@code wing} on {@code carrier} is chained to 0 engagement range (e.g. {@code Xyphos},
     * {@code Sarissa}, {@code Mining Pod}, modded 0-range drone/gun pods, {@code isAlwaysEscort()}, or any LPC
     * mounted on a ship with {@code Defensive Targeting Array}).
     */
    public static boolean isWingTetheredZeroRange(ShipAPI carrier, com.fs.starfarer.api.combat.FighterWingAPI wing) {
        if (wing == null) return false;
        if (carrier != null && isCarrierFighterRangeZeroedByHullmod(carrier)) {
            return true;
        }
        com.fs.starfarer.api.loading.FighterWingSpecAPI spec = wing.getSpec();
        if (spec != null && (spec.hasTag("auto_escort") || spec.hasTag("always_escort"))) {
            return true;
        }
        boolean hasRealLoadedSpec = spec != null
                && (spec.getId() != null
                || spec.isSupport()
                || wing.getRole() == com.fs.starfarer.api.loading.WingRole.SUPPORT
                || (spec.getTags() != null && !spec.getTags().isEmpty()));
        if (hasRealLoadedSpec && wing.getRange() <= 0f && spec.getRange() <= 0f) {
            return true;
        }
        List<ShipAPI> members = wing.getWingMembers();
        if (members != null && !members.isEmpty()) {
            int aliveCount = 0;
            int stayFrontCount = 0;
            for (ShipAPI f : members) {
                if (f == null || !f.isAlive() || f.isHulk()) continue;
                aliveCount++;
                if (f.hasTag(STAY_IN_FRONT_FIGHTER_TAG)) {
                    stayFrontCount++;
                }
            }
            if (aliveCount > 0 && stayFrontCount == aliveCount) {
                return true;
            }
        }
        return false;
    }

    /**
     * Returns true if {@code wing} is a close-tethered 0-range wing OR a {@link com.fs.starfarer.api.loading.WingRole#SUPPORT}
     * wing (which in vanilla {@code FighterAI:474} never flies offensive attack runs against enemy hulls, and instead
     * escorts either a friendly {@code CARRIER_FIGHTER_TARGET} within {@code wing.getRange()} or its parent carrier).
     */
    public static boolean isSupportEscortOnlyWing(ShipAPI carrier, com.fs.starfarer.api.combat.FighterWingAPI wing) {
        if (wing == null) return false;
        if (isWingTetheredZeroRange(carrier, wing)) {
            return true;
        }
        return wing.getRole() == com.fs.starfarer.api.loading.WingRole.SUPPORT
                || (wing.getSpec() != null && wing.getSpec().isSupport());
    }

    /**
     * Resolves the effective engagement range of {@code wing} on {@code carrier}. Returns {@code 0f} for 0-range
     * tethered wings / {@code Defensive Targeting Array}, the live or computed effective range for real wings, and
     * {@code 2200f} only for unconfigured headless test mock wings.
     */
    public static float resolveEffectiveWingEngagementRange(ShipAPI carrier, com.fs.starfarer.api.combat.FighterWingAPI wing) {
        if (wing == null) return 0f;
        if (isWingTetheredZeroRange(carrier, wing)) {
            return 0f;
        }
        if (wing.getRange() > 0f) {
            return wing.getRange();
        }
        if (wing.getSpec() != null && wing.getSpec().getRange() > 0f) {
            float base = wing.getSpec().getRange();
            try {
                if (carrier != null && carrier.getMutableStats() != null && carrier.getMutableStats().getFighterWingRange() != null) {
                    float eff = carrier.getMutableStats().getFighterWingRange().computeEffective(base);
                    if (eff > 0f) return eff;
                }
            } catch (Throwable ignored) {
            }
            return base;
        }
        return 2200f;
    }

    public static CarrierBayComposition analyzeCarrierBayComposition(ShipAPI carrier) {
        if (carrier == null) return new CarrierBayComposition();
        List<com.fs.starfarer.api.combat.FighterWingAPI> wings = carrier.getAllWings();
        if (wings == null || wings.isEmpty()) return new CarrierBayComposition();
        CarrierBayComposition cached = CARRIER_BAY_COMP_CACHE.get(carrier);
        if (cached != null && cached.totalWings == wings.size()) {
            return cached;
        }
        CarrierBayComposition comp = new CarrierBayComposition();
        for (com.fs.starfarer.api.combat.FighterWingAPI w : wings) {
            if (w == null) continue;
            comp.totalWings++;
            if (isWingTetheredZeroRange(carrier, w)) {
                comp.tetheredZeroRangeWings++;
            } else if (isSupportEscortOnlyWing(carrier, w)) {
                comp.rangedSupportEscortWings++;
                float effR = resolveEffectiveWingEngagementRange(carrier, w);
                if (effR > comp.maxSupportEscortWingRange) {
                    comp.maxSupportEscortWingRange = effR;
                }
            } else {
                comp.offensiveCapableWings++;
                float effR = resolveEffectiveWingEngagementRange(carrier, w);
                if (effR > comp.maxOffensiveWingRange) {
                    comp.maxOffensiveWingRange = effR;
                }
            }
        }
        CARRIER_BAY_COMP_CACHE.put(carrier, comp);
        return comp;
    }

    /**
     * Locks {@code carrier} cleanly into vanilla Regroup ({@code pullBackFighters == true}) via public
     * {@code setForceCarrierPullBackTime}, preventing vanilla {@code E.class} from fighting DivisionAI and allowing
     * the carrier/battlecarrier to receive its full +50 su/s Zero-Flux Engine Speed Boost.
     */
    public static void applyCarrierRegroupHold(ShipAPI carrier, DivisionState div) {
        if (carrier == null) return;
        carrier.setForceCarrierTarget(null);
        carrier.setForceCarrierTargetTime(0f);
        carrier.setForceCarrierPullBackTime(1.6f);
        if (!carrier.isPullBackFighters()) {
            carrier.setPullBackFighters(true);
        }
        if (div != null && carrier.getId() != null) {
            div.fighterPullbackShipIds.add(carrier.getId());
        }
        ShipwideAIFlags cFlags = carrier.getAIFlags();
        if (cFlags != null) {
            cFlags.unsetFlag(AIFlags.CARRIER_FIGHTER_TARGET);
        }
        syncExpectedPlayerPullBackFromDivisionAi(carrier);
    }

    /**
     * Switches {@code carrier} cleanly into Engage ({@code pullBackFighters == false}) with {@code carrierTarget}
     * registered via {@code setForceCarrierTarget} so vanilla {@code E.class} (lines 188-193) holds Engage mode
     * without 1-second Engage/Regroup oscillation.
     */
    public static void applyCarrierEngageTarget(
            ShipAPI carrier,
            ShipAPI carrierTarget,
            DivisionState div,
            boolean alsoSetAiFlag) {
        if (carrier == null) return;
        carrier.setForceCarrierPullBackTime(0f);
        if (carrierTarget != null && carrierTarget.isAlive() && !carrierTarget.isHulk()) {
            carrier.setForceCarrierTarget(carrierTarget);
            carrier.setForceCarrierTargetTime(1.6f);
        }
        if (carrier.isPullBackFighters()) {
            carrier.setPullBackFighters(false);
        }
        if (div != null && carrier.getId() != null) {
            div.fighterPullbackShipIds.remove(carrier.getId());
        }
        ShipwideAIFlags cFlags = carrier.getAIFlags();
        if (cFlags != null && alsoSetAiFlag && carrierTarget != null && carrierTarget.isAlive() && !carrierTarget.isHulk()) {
            cFlags.setFlag(AIFlags.CARRIER_FIGHTER_TARGET, 1.2f, carrierTarget);
        }
        syncExpectedPlayerPullBackFromDivisionAi(carrier);
    }

    /**
     * Finds the highest-priority threatened friendly non-fighter hull ({@code ally != carrier}) within
     * {@code maxEscortRange} for ranged {@link com.fs.starfarer.api.loading.WingRole#SUPPORT} escort wings (~1000-2500u).
     * Returns {@code null} when out of contact or when only {@code carrier} itself needs cover (so {@code carrier}
     * stays in Regroup and keeps its Zero-Flux Speed Boost).
     */
    public static ShipAPI findThreatenedFriendlySupportEscortTarget(
            ShipAPI carrier,
            DivisionState div,
            BattleGroupState myGroup,
            ShipAPI preferredAnchor,
            float maxEscortRange) {
        if (carrier == null || carrier.getLocation() == null || maxEscortRange <= 0f) return null;
        CombatEngineAPI engine = (lastVoidstrikeUpdateEngine != null)
                ? lastVoidstrikeUpdateEngine
                : Global.getCombatEngine();
        int side = (div != null) ? div.side : (carrier.getOwner() == 0 ? 0 : 1);
        List<ShipAPI> visibleEnemies = collectVisibleEnemyCombatShipsForSide(engine, side);
        List<ShipAPI> visibleEnemyFighters = new ArrayList<>();
        for (ShipAPI ef : cachedAliveFighters) {
            if (ef != null && ef.isAlive() && !ef.isHulk() && ef.getOwner() != carrier.getOwner()
                    && ef.getLocation() != null && OtcAI.isShipVisibleToSide(engine, side, ef)) {
                visibleEnemyFighters.add(ef);
            }
        }
        if (visibleEnemies.isEmpty() && visibleEnemyFighters.isEmpty()) {
            return null;
        }

        List<ShipAPI> allies = collectFriendlyCombatShipsForOwner(carrier.getOwner());
        DivisionState scFriendDiv = (div != null) ? div.getEffectiveStrikeCraftTargetFriendlyDivision() : null;
        ShipAPI bestAlly = null;
        float bestScore = -Float.MAX_VALUE;

        for (ShipAPI ally : allies) {
            if (ally == null || ally == carrier || !ally.isAlive() || ally.isHulk()
                    || ally.isFighter() || ally.getLocation() == null) {
                continue;
            }
            float reachLimit = maxEscortRange
                    + Math.max(30f, carrier.getCollisionRadius())
                    + Math.max(30f, ally.getCollisionRadius());
            float dFromCarrier = DivisionUiWidgets.distance(carrier.getLocation(), ally.getLocation());
            if (dFromCarrier > reachLimit) continue;

            float minEnemyShipDist = Float.MAX_VALUE;
            for (ShipAPI es : visibleEnemies) {
                float d = DivisionUiWidgets.distance(ally.getLocation(), es.getLocation());
                if (d < minEnemyShipDist) minEnemyShipDist = d;
            }
            float minEnemyFighterDist = Float.MAX_VALUE;
            for (ShipAPI ef : visibleEnemyFighters) {
                float d = DivisionUiWidgets.distance(ally.getLocation(), ef.getLocation());
                if (d < minEnemyFighterDist) minEnemyFighterDist = d;
            }
            boolean isHelpTarget = (div != null && ally == div.shipNeedingHelp && div.localEnemyStrength > 0f);
            boolean allyThreatened = minEnemyShipDist <= 1550f
                    || minEnemyFighterDist <= 1350f
                    || (ally.getFluxLevel() >= 0.06f && minEnemyShipDist <= 2400f)
                    || isHelpTarget;
            if (!allyThreatened) continue;

            float score = 0f;
            if (ally == preferredAnchor) score += 650f;
            if (scFriendDiv != null && scFriendDiv.members != null && scFriendDiv.members.contains(ally)) score += 450f;
            if (isHelpTarget) score += 500f;
            if (div != null && div.members != null && div.members.contains(ally)) score += 280f;
            score += ally.getFluxLevel() * 320f;
            if (ally.getHullSize() != null) {
                score += ally.getHullSize().ordinal() * 75f;
            }
            float closestThreat = Math.min(minEnemyShipDist, minEnemyFighterDist);
            if (closestThreat < Float.MAX_VALUE) {
                score += Math.max(0f, 1800f - closestThreat) * 0.35f;
            }
            score -= dFromCarrier * 0.12f;
            if (score > bestScore) {
                bestScore = score;
                bestAlly = ally;
            }
        }
        return bestAlly;
    }

    /**
     * Returns true when {@code carrier} (or its CAP {@code referenceAnchor}) has a visible enemy target or threat
     * within its mission launch envelope. When false, the carrier stays in Regroup ({@code pullBackFighters == true})
     * so it receives its +50 su/s Zero-Flux Speed Boost without 1-second Engage/Regroup oscillation.
     */
    public static boolean isCarrierInCombatContactForFighterLaunch(
            ShipAPI carrier,
            ShipAPI referenceAnchor,
            ShipAPI focusEnemyShip,
            DivisionState div,
            BattleGroupState myGroup,
            float maxWingRange,
            boolean isExplicitLongRangeStrike,
            boolean isCapMission) {
        if (carrier == null || carrier.getLocation() == null) return false;
        CombatEngineAPI engine = (lastVoidstrikeUpdateEngine != null)
                ? lastVoidstrikeUpdateEngine
                : Global.getCombatEngine();
        int side = (div != null) ? div.side : (carrier.getOwner() == 0 ? 0 : 1);
        ShipAPI anchor = (referenceAnchor != null && referenceAnchor.getLocation() != null) ? referenceAnchor : carrier;
        float effWingRange = maxWingRange > 0f ? maxWingRange : 2200f;

        if (div != null && div.localEnemyStrength > 0f) {
            return true;
        }
        DivisionState scFriendDiv = (div != null && isCapMission)
                ? div.getEffectiveStrikeCraftTargetFriendlyDivision()
                : null;
        if (scFriendDiv != null && scFriendDiv.localEnemyStrength > 0f) {
            return true;
        }
        if (myGroup != null && myGroup.engagedDivisionCount >= 1) {
            return true;
        }
        if (isHullUnderFluxOrDamage(carrier) || isHullUnderFluxOrDamage(anchor)) {
            return true;
        }

        float fScale = CombatPhysicsProfile.getFighterRangeScale(engine);
        if (focusEnemyShip != null && focusEnemyShip.isAlive() && !focusEnemyShip.isHulk()
                && focusEnemyShip.getLocation() != null
                && OtcAI.isShipVisibleToSide(engine, side, focusEnemyShip)) {
            float dCarrier = DivisionUiWidgets.distance(carrier.getLocation(), focusEnemyShip.getLocation());
            float dAnchor = DivisionUiWidgets.distance(anchor.getLocation(), focusEnemyShip.getLocation());
            float minDist = Math.min(dCarrier, dAnchor);
            if (isCapMission) {
                float capPreContactDist = Math.max(2400f, Math.min(4200f * fScale, effWingRange + 600f * fScale));
                if (minDist <= capPreContactDist) {
                    return true;
                }
            } else if (isExplicitLongRangeStrike) {
                return true;
            } else {
                float launchDist = Math.max(
                        3200f,
                        effWingRange + carrier.getCollisionRadius() + focusEnemyShip.getCollisionRadius() + 1100f);
                if (minDist <= launchDist) {
                    return true;
                }
            }
        }

        float fighterAlertDist = isCapMission
                ? Math.max(1650f, Math.min(2800f * fScale, effWingRange + 300f * fScale))
                : 2600f * Math.max(1.0f, CombatPhysicsProfile.getWeaponRangeScale(engine));
        for (ShipAPI ef : cachedAliveFighters) {
            if (ef == null || !ef.isAlive() || ef.isHulk() || ef.getOwner() == carrier.getOwner() || ef.getLocation() == null) {
                continue;
            }
            if (!OtcAI.isShipVisibleToSide(engine, side, ef)) continue;
            if (DivisionUiWidgets.distance(carrier.getLocation(), ef.getLocation()) <= fighterAlertDist
                    || DivisionUiWidgets.distance(anchor.getLocation(), ef.getLocation()) <= fighterAlertDist) {
                return true;
            }
        }

        float shipAlertDist = isCapMission
                ? Math.max(2400f, Math.min(4200f * fScale, effWingRange + 600f * fScale))
                : Math.max(3200f, effWingRange + 1100f);
        List<ShipAPI> visibleAlertEnemies = collectVisibleEnemyCombatShipsForSide(engine, side);
        for (int i = 0, n = visibleAlertEnemies.size(); i < n; i++) {
            ShipAPI es = visibleAlertEnemies.get(i);
            if (es == null || es.getLocation() == null) continue;
            if (DivisionUiWidgets.distance(carrier.getLocation(), es.getLocation()) <= shipAlertDist
                    || DivisionUiWidgets.distance(anchor.getLocation(), es.getLocation()) <= shipAlertDist) {
                return true;
            }
        }
        return false;
    }

    /**
     * Integrates a ship's Strike Craft (FighterWingAPI squadrons) into the division's formation and Voidstrike doctrine:
     *  - Item C (VoidstrikeTargetObservance): FREE, MEDIUM, HIGH target observance on the designated strike target.
     *  - Item D (VoidstrikeCoordinationMode): COORDINATED (Stage 0 orbit carrier -> Stage 1 marshal point -> Stage 2 strike)
     *    vs UNCOORDINATED (dispersed waves).
     *  - Items E, D2, F, G (SquadronFormation): Fighter & Bomber formations in general patrol vs Voidstrike.
     *  - Item H (voidstrikeSquadronDepth 1..10): Multi-rank depth across squadrons in a Voidstrike.
     */
    static void dressShipStrikeCraftInFormation(
            ShipAPI carrier,
            int carrierIdxInDiv,
            ShipAPI focusEnemyShip,
            DivisionState div,
            BattleGroupState myGroup,
            float now) {
        if (carrier == null || div == null) return;
        if (!isCarrierUnderDivisionFighterControl(carrier)) return;
        List<com.fs.starfarer.api.combat.FighterWingAPI> wings = carrier.getAllWings();
        if (wings == null || wings.isEmpty()) return;

        CarrierBayComposition bayComp = analyzeCarrierBayComposition(carrier);

        // 1. Pure 0-Range / Defensive Targeting Array Hulls:
        //    In vanilla Starsector, any ship with launchBays in Engage mode (!isPullBackFighters()) has soft flux
        //    injected every frame to suppress its +50 su/s Zero-Flux Speed Boost, and FighterAI.isTooFar rejects
        //    any escort target != carrier when wing.getRange() <= 0f anyway. Keep pullBackFighters = true permanently!
        if (bayComp.isAllTetheredZeroRange()) {
            for (int wIdx = 0; wIdx < wings.size(); wIdx++) {
                DivisionAICombatPlugin.ensureFighterWingLeaderAndFlockingAI(wings.get(wIdx));
            }
            updateCarrierMaxRangeStrikeStat(carrier, null, div, false, true);
            applyCarrierRegroupHold(carrier, div);
            return;
        }

        // Emergency-Only Pullback Doctrine:
        //  - Carrier / division leader / OTC may pull back an active Voidstrike ONLY in genuine emergencies
        //    (carrier critically overloaded/damaged under close enemy fire, carrier division being overrun in CQB,
        //    emergency HAUL_OUT_TO_VENT under heavy fire, or no live target anywhere on the battlefield).
        //  - While armed bombers are committed downrange with unexpended ordnance and a live target exists,
        //    routine non-emergency intents or premature timers must NEVER recall them before ordnance expenditure!
        boolean emergencyPullback = isVoidstrikeEmergencyPullbackRequired(carrier, div, myGroup, focusEnemyShip);
        div.voidstrikeEmergencyRecallActive = emergencyPullback;
        boolean armedCommittedDownrange = hasArmedStrikeCraftCommittedDownrange(div);

        DivisionIntentType scIntent = div.getEffectiveStrikeCraftIntent();
        DivisionState scFriendlyDiv = div.getEffectiveStrikeCraftTargetFriendlyDivision();
        boolean isCapMission = scIntent == DivisionIntentType.FLY_COMBAT_SPACE_PATROL;

        // 2. Pure Ranged Support LPC Hulls (WingRole.SUPPORT with range > 0, e.g. ~1000-2500u escort wings):
        //    Vanilla FighterAI (lines 469-477) never sends Support wings on offensive strikes against enemy hulls;
        //    they escort a friendly CARRIER_FIGHTER_TARGET within wing.getRange() when !isPullBackFighters(), and
        //    otherwise escort their parent carrier. Only switch to Engage when covering a threatened allied ship
        //    (ally != carrier) within range; otherwise hold Regroup so the carrier keeps its Zero-Flux Speed Boost!
        if (bayComp.isPureSupportOrTethered()) {
            handlePureSupportOrTetheredCarrier(
                    carrier, wings, bayComp, div, myGroup, scIntent, scFriendlyDiv, isCapMission, emergencyPullback);
            return;
        }

        // Filter out Fog-of-War unspotted targets (SC-INV-02)
        CombatEngineAPI activeEngineForVis = (lastVoidstrikeUpdateEngine != null)
                ? lastVoidstrikeUpdateEngine
                : Global.getCombatEngine();
        if (focusEnemyShip != null
                && (!focusEnemyShip.isAlive()
                || focusEnemyShip.isHulk()
                || !OtcAI.isShipVisibleToSide(activeEngineForVis, div.side, focusEnemyShip))) {
            focusEnemyShip = null;
        }

        Set<String> reservedCapKeys = computeReservedCapWingKeys(div);
        boolean outboundFowWingAlreadyAirborne = div != null && div.fowSearchReachedEntry;
        if (!outboundFowWingAlreadyAirborne && !carrier.isPullBackFighters()) {
            for (int wIdx = 0; wIdx < wings.size(); wIdx++) {
                FighterWingAPI w = wings.get(wIdx);
                if (w == null || isSupportEscortOnlyWing(carrier, w)) continue;
                if (isCapMission || reservedCapKeys.contains(buildCarrierWingKey(carrier, wIdx))) continue;
                if (w.getWingMembers() == null) continue;
                for (ShipAPI wf : w.getWingMembers()) {
                    if (wf != null && wf.isAlive() && !wf.isHulk() && wf.getLocation() != null && !w.isReturning(wf)
                            && DivisionUiWidgets.distance(wf.getLocation(), carrier.getLocation()) >= 460f) {
                        outboundFowWingAlreadyAirborne = true;
                        break;
                    }
                }
                if (outboundFowWingAlreadyAirborne) break;
            }
        }
        boolean isFullPackageFowStrike = scIntent == DivisionIntentType.LAUNCH_SEARCH_AND_DESTROY
                || scIntent == DivisionIntentType.LAUNCH_ALPHA_STRIKE
                || scIntent == DivisionIntentType.LAUNCH_DECKLOAD_STRIKE;
        boolean isScoutSweepFowIntent = scIntent == DivisionIntentType.FLY_ARMED_RECONNAISSANCE
                || scIntent == DivisionIntentType.FLY_FIGHTER_SWEEP;
        boolean hasOutboundContinuityInFow = (armedCommittedDownrange || outboundFowWingAlreadyAirborne)
                && scIntent != DivisionIntentType.HOLD_IN_RESERVE
                && scIntent != DivisionIntentType.FLY_COMBAT_SPACE_PATROL
                && scIntent != DivisionIntentType.BREAK_OFF_AND_RETIRE
                && scIntent != DivisionIntentType.RUN_THE_GAUNTLET;
        boolean isFowSearchIntent = isFullPackageFowStrike || isScoutSweepFowIntent || hasOutboundContinuityInFow;
        if (focusEnemyShip == null && isFowSearchIntent) {
            focusEnemyShip = findLocalEnemyAcquiredByAirGroup(carrier, div, activeEngineForVis);
        }
        if (focusEnemyShip != null && div != null) {
            div.fowSearchReachedEntry = false;
            div.fowSearchEntryTimestamp = -100f;
        }

        int carrierNonSupportWings = 0;
        int carrierCapReservedWings = 0;
        int carrierFowOutboundWings = 0;
        for (int wIdx = 0; wIdx < wings.size(); wIdx++) {
            FighterWingAPI w = wings.get(wIdx);
            if (w == null || isSupportEscortOnlyWing(carrier, w)) continue;
            carrierNonSupportWings++;
            if (isCapMission || reservedCapKeys.contains(buildCarrierWingKey(carrier, wIdx))) {
                carrierCapReservedWings++;
            } else if (isFowSearchIntent) {
                boolean wBomber = (w.getSpec() != null && w.getSpec().isBomber()) || w.getRole() == WingRole.BOMBER;
                boolean wingAlreadyDownrange = false;
                if (w.getWingMembers() != null) {
                    for (ShipAPI wf : w.getWingMembers()) {
                        if (wf != null && wf.isAlive() && !wf.isHulk() && !w.isReturning(wf)
                                && DivisionUiWidgets.distance(wf.getLocation(), carrier.getLocation()) >= 460f) {
                            wingAlreadyDownrange = true;
                            break;
                        }
                    }
                }
                // First-Strike doctrines (Search & Destroy, Alpha Strike, Deckload Strike) commit the full strike
                // package (fighters + bombers) into Fog of War; Armed Recon / Fighter Sweep send non-bomber scouts
                // (while any wing already committed downrange before an Opening -> Main transition continues its sweep!).
                if (isFullPackageFowStrike
                        || ((isScoutSweepFowIntent || hasOutboundContinuityInFow) && !wBomber)
                        || wingAlreadyDownrange) {
                    carrierFowOutboundWings++;
                }
            }
        }
        boolean allCarrierWingsOnCap = isCapMission
                || (carrierNonSupportWings > 0 && carrierCapReservedWings == carrierNonSupportWings);

        ShipAPI escortAnchor = resolveAdaptiveCapUmbrellaAnchor(
                carrier, div, myGroup, scFriendlyDiv, isCapMission);
        ShipAPI capInterceptTarget = (isCapMission || carrierCapReservedWings > 0)
                ? findCapInterceptTarget(escortAnchor, carrier, focusEnemyShip)
                : null;

        boolean isExplicitLongRangeStrike = scIntent == DivisionIntentType.LAUNCH_DECKLOAD_STRIKE
                || scIntent == DivisionIntentType.LAUNCH_ALPHA_STRIKE
                || scIntent == DivisionIntentType.LAUNCH_SEARCH_AND_DESTROY
                || scIntent == DivisionIntentType.MARSHAL_FOR_STRIKE
                || scIntent == DivisionIntentType.FLY_CYCLIC_STRIKES
                || scIntent == DivisionIntentType.FLY_FIGHTER_SWEEP
                || scIntent == DivisionIntentType.FLY_ARMED_RECONNAISSANCE
                || scIntent == DivisionIntentType.TOT_ALPHA_STRIKE
                || scIntent == DivisionIntentType.PRESS_HOME
                || (myGroup != null && myGroup.strikePlan != null && myGroup.strikePlan.participants.contains(div));

        boolean inCombatContact = isCarrierInCombatContactForFighterLaunch(
                carrier, escortAnchor, focusEnemyShip, div, myGroup,
                bayComp.maxOffensiveWingRange, isExplicitLongRangeStrike, allCarrierWingsOnCap);

        boolean fowSearchActiveOnCarrier = !emergencyPullback
                && !div.voidstrikeEgressActive
                && !allCarrierWingsOnCap
                && focusEnemyShip == null
                && isFowSearchIntent
                && carrierFowOutboundWings > 0;
        Vector2f fowSearchWaypoint = fowSearchActiveOnCarrier
                ? computeFogOfWarSearchWaypoint(activeEngineForVis, carrier, div, now)
                : null;

        boolean holdFightersInFormation = emergencyPullback
                || (!armedCommittedDownrange && !outboundFowWingAlreadyAirborne && (div.voidstrikeEgressActive
                || scIntent == DivisionIntentType.HOLD_IN_RESERVE
                || scIntent == DivisionIntentType.BREAK_OFF_AND_RETIRE
                || scIntent == DivisionIntentType.RUN_THE_GAUNTLET
                || (!allCarrierWingsOnCap && !inCombatContact && !fowSearchActiveOnCarrier)
                || (scIntent == DivisionIntentType.CLOSE_UP && focusEnemyShip == null)
                || (scIntent == DivisionIntentType.HAUL_OUT_TO_VENT && div.localEnemyStrength < 10f && focusEnemyShip == null)));

        boolean holdCapInRegroupForBoost = allCarrierWingsOnCap
                && !armedCommittedDownrange
                && capInterceptTarget == null
                && (!inCombatContact || escortAnchor == carrier);

        boolean isReconOrSweepPatrol = scIntent == DivisionIntentType.FLY_ARMED_RECONNAISSANCE
                || scIntent == DivisionIntentType.FLY_FIGHTER_SWEEP
                || scIntent == DivisionIntentType.FLY_CYCLIC_STRIKES;
        boolean coordinatedStagingActive = !holdFightersInFormation
                && !allCarrierWingsOnCap
                && !isReconOrSweepPatrol
                && hasNonReservedBomberWings(div, reservedCapKeys)
                && div.voidstrikeStage != 2
                && focusEnemyShip != null
                && focusEnemyShip.isAlive()
                && (scIntent == DivisionIntentType.MARSHAL_FOR_STRIKE
                || (div.voidstrikeCoordination == VoidstrikeCoordinationMode.COORDINATED
                && (div.voidstrikeStage == 0 || div.voidstrikeStage == 1)));

        ShipAPI engageTarget;
        if (allCarrierWingsOnCap) {
            engageTarget = capInterceptTarget != null ? capInterceptTarget : escortAnchor;
        } else if (fowSearchActiveOnCarrier || coordinatedStagingActive) {
            engageTarget = carrier;
        } else if (carrierCapReservedWings > 0 && focusEnemyShip == null && capInterceptTarget != null) {
            engageTarget = capInterceptTarget;
        } else if (carrierCapReservedWings > 0 && focusEnemyShip == null && escortAnchor != carrier) {
            engageTarget = escortAnchor;
        } else {
            engageTarget = focusEnemyShip;
        }

        if (holdFightersInFormation
                || holdCapInRegroupForBoost
                || engageTarget == null
                || !engageTarget.isAlive()
                || engageTarget.isHulk()) {
            for (int wIdx = 0; wIdx < wings.size(); wIdx++) {
                DivisionAICombatPlugin.ensureFighterWingLeaderAndFlockingAI(wings.get(wIdx));
            }
            applyCarrierRegroupHold(carrier, div);
        } else {
            boolean alsoSetAiFlag = !allCarrierWingsOnCap
                    && !coordinatedStagingActive
                    && !fowSearchActiveOnCarrier
                    && carrierCapReservedWings == 0;
            if (allCarrierWingsOnCap && capInterceptTarget != null) {
                alsoSetAiFlag = true;
            }
            applyCarrierEngageTarget(carrier, engageTarget, div, alsoSetAiFlag);
        }

        boolean holdCapPatrolOverFriendly = allCarrierWingsOnCap && !holdFightersInFormation && capInterceptTarget == null;
        boolean inVoidstrike = !holdFightersInFormation
                && !allCarrierWingsOnCap
                && focusEnemyShip != null
                && focusEnemyShip.isAlive()
                && (scIntent == DivisionIntentType.LAUNCH_DECKLOAD_STRIKE
                || scIntent == DivisionIntentType.LAUNCH_ALPHA_STRIKE
                || scIntent == DivisionIntentType.LAUNCH_SEARCH_AND_DESTROY
                || scIntent == DivisionIntentType.FLY_CYCLIC_STRIKES
                || scIntent == DivisionIntentType.FLY_FIGHTER_SWEEP
                || scIntent == DivisionIntentType.FLY_ARMED_RECONNAISSANCE
                || scIntent == DivisionIntentType.TOT_ALPHA_STRIKE
                || scIntent == DivisionIntentType.PRESS_HOME
                || (myGroup != null && myGroup.strikePlan != null && myGroup.strikePlan.participants.contains(div))
                || DivisionUiWidgets.distance(carrier.getLocation(), focusEnemyShip.getLocation()) > 650f);

        updateCarrierMaxRangeStrikeStat(
                carrier,
                focusEnemyShip,
                fowSearchWaypoint,
                div,
                (inVoidstrike && !coordinatedStagingActive) || fowSearchActiveOnCarrier,
                emergencyPullback);

        float fwdX = div.formationHeadingInitialized ? div.formationHeadingX : 0f;
        float fwdY = div.formationHeadingInitialized ? div.formationHeadingY : (div.side == 0 ? 1f : -1f);
        if (focusEnemyShip != null && focusEnemyShip.isAlive()) {
            float dx = focusEnemyShip.getLocation().x - carrier.getLocation().x;
            float dy = focusEnemyShip.getLocation().y - carrier.getLocation().y;
            float len = (float) Math.sqrt(dx * dx + dy * dy);
            if (len > 1f) {
                fwdX = dx / len;
                fwdY = dy / len;
            }
        } else if (fowSearchWaypoint != null) {
            float dx = fowSearchWaypoint.x - carrier.getLocation().x;
            float dy = fowSearchWaypoint.y - carrier.getLocation().y;
            float len = (float) Math.sqrt(dx * dx + dy * dy);
            if (len > 1f) {
                fwdX = dx / len;
                fwdY = dy / len;
            }
        }
        float rightX = fwdY;
        float rightY = -fwdX;

        int reqDepth = Math.max(1, Math.min(10, div.voidstrikeSquadronDepth));
        int reqWidth = Math.max(1, Math.min(10, div.voidstrikeSquadronWidth));
        int totalDivWings = 0;
        int totalDivNonBomberStrikeWings = 0;
        int priorCarrierNonBomberStrikeWings = 0;
        int priorCarrierBomberStrikeWings = 0;
        List<ShipAPI> divAlive = div.getAliveMembers();
        for (int i = 0; i < divAlive.size(); i++) {
            ShipAPI m = divAlive.get(i);
            if (!isCarrierUnderDivisionFighterControl(m)) continue;
            List<FighterWingAPI> mWings = m.getAllWings();
            if (mWings == null) continue;
            for (int mw = 0; mw < mWings.size(); mw++) {
                FighterWingAPI candW = mWings.get(mw);
                if (candW == null || isSupportEscortOnlyWing(m, candW)) continue;
                boolean candCap = isCapMission
                        || (!((candW.getSpec() != null && candW.getSpec().isBomber()) || candW.getRole() == WingRole.BOMBER)
                        && reservedCapKeys.contains(buildCarrierWingKey(m, mw)));
                if (candCap && !isCapMission) continue;
                boolean candBomber = (candW.getSpec() != null && candW.getSpec().isBomber())
                        || candW.getRole() == WingRole.BOMBER;
                if (!candBomber) {
                    totalDivNonBomberStrikeWings++;
                    if (i < carrierIdxInDiv) priorCarrierNonBomberStrikeWings++;
                } else if (i < carrierIdxInDiv) {
                    priorCarrierBomberStrikeWings++;
                }
                totalDivWings++;
            }
        }
        if (totalDivWings <= 0) {
            for (int i = 0; i < divAlive.size(); i++) {
                ShipAPI m = divAlive.get(i);
                if (!isCarrierUnderDivisionFighterControl(m)) continue;
                totalDivWings += (m.getAllWings() != null) ? m.getAllWings().size() : 0;
            }
        }
        int[] compromise = computeCompromiseStrikeWidthAndDepth(Math.max(1, totalDivWings), reqWidth, reqDepth);
        int effSqdnWidth = compromise[0];
        int effSqdnDepth = compromise[1];
        VoidstrikeTargetObservance observance = div.voidstrikeObservance != null
                ? div.voidstrikeObservance
                : VoidstrikeTargetObservance.MEDIUM;
        VoidstrikeAttackGeometry attackGeometry = div.voidstrikeAttackGeometry != null
                ? div.voidstrikeAttackGeometry
                : VoidstrikeAttackGeometry.DIRECT_ASSAULT;
        VoidstrikeSplitMode splitMode = div.voidstrikeSplitMode != null
                ? div.voidstrikeSplitMode
                : VoidstrikeSplitMode.UNIFIED;
        VoidstrikeGunneryMode gunneryMode = div.voidstrikeGunneryMode != null
                ? div.voidstrikeGunneryMode
                : VoidstrikeGunneryMode.PRECISION;
        VoidstrikeAoaCorrection aoaCorrection = div.voidstrikeAoaCorrection != null
                ? div.voidstrikeAoaCorrection
                : VoidstrikeAoaCorrection.STRONG;

        if (carrierIdxInDiv == 0) {
            div.voidstrikeTerminalAlignedCraftCount = 0;
            div.voidstrikeFireGatedCraftCount = 0;
        }

        int numParticipatingDivs = 1;
        int divIdxInStrike = 0;
        VoidstrikeRecord activeSharedRecord = null;
        if (div.id != null && !activeVoidstrikes.isEmpty()) {
            for (VoidstrikeRecord rec : activeVoidstrikes) {
                if (rec != null && rec.participatingDivisionIds.contains(div.id)) {
                    activeSharedRecord = rec;
                    List<String> sortedDivs = new ArrayList<>(rec.participatingDivisionIds);
                    Collections.sort(sortedDivs);
                    numParticipatingDivs = Math.max(1, sortedDivs.size());
                    divIdxInStrike = Math.max(0, sortedDivs.indexOf(div.id));
                    break;
                }
            }
        }

        int totalMergedPackageWings = countMergedPackageWings(div, myGroup, activeSharedRecord, totalDivWings);
        int localBastionHulls = 0;
        int localHeavyBastionHulls = 0;
        if (inVoidstrike && focusEnemyShip != null && focusEnemyShip.getLocation() != null) {
            List<ShipAPI> visibleBastionEnemies = collectVisibleEnemyCombatShipsForSide(activeEngineForVis, carrier.getOwner());
            for (int eIdx = 0, eLen = visibleBastionEnemies.size(); eIdx < eLen; eIdx++) {
                ShipAPI es = visibleBastionEnemies.get(eIdx);
                if (es == null || es.getLocation() == null) continue;
                if (DivisionUiWidgets.distance(es.getLocation(), focusEnemyShip.getLocation()) <= 1150f) {
                    localBastionHulls++;
                    ShipAPI.HullSize hs = es.getHullSize();
                    if (hs == ShipAPI.HullSize.CAPITAL_SHIP || hs == ShipAPI.HullSize.CRUISER) {
                        localHeavyBastionHulls++;
                    }
                }
            }
            if (localBastionHulls >= 3 && localHeavyBastionHulls >= 2) {
                if (totalMergedPackageWings < 12 && splitMode == VoidstrikeSplitMode.SPLIT_AXES) {
                    splitMode = VoidstrikeSplitMode.UNIFIED;
                }
                if (attackGeometry == VoidstrikeAttackGeometry.PINCER_ENVELOPMENT) {
                    attackGeometry = (totalMergedPackageWings < 8)
                            ? VoidstrikeAttackGeometry.DIRECT_ASSAULT
                            : ((totalMergedPackageWings < 13) ? VoidstrikeAttackGeometry.ANVIL_CROSSFIRE : attackGeometry);
                }
            }
        }

        boolean multiAngleStrikeActive = inVoidstrike
                && (!coordinatedStagingActive || div.voidstrikeStage == 2)
                && focusEnemyShip != null
                && focusEnemyShip.isAlive()
                && (attackGeometry != VoidstrikeAttackGeometry.DIRECT_ASSAULT
                || splitMode == VoidstrikeSplitMode.SPLIT_AXES
                || numParticipatingDivs > 1);

        boolean computeVanguardCentroid = ((fowSearchActiveOnCarrier && isFullPackageFowStrike)
                || (inVoidstrike && !coordinatedStagingActive && totalDivNonBomberStrikeWings > 0))
                && hasNonReservedBomberWings(div, reservedCapKeys);
        Vector2f outboundBomberCentroid = computeVanguardCentroid
                ? computeOutboundBomberPackageCentroid(div, reservedCapKeys)
                : null;

        int localNonBomberStrikeSeen = 0;
        int localBomberStrikeSeen = 0;
        for (int wIdx = 0; wIdx < wings.size(); wIdx++) {
            FighterWingAPI wing = wings.get(wIdx);
            if (wing == null) continue;
            if (isSupportEscortOnlyWing(carrier, wing)) {
                DivisionAICombatPlugin.ensureFighterWingLeaderAndFlockingAI(wing);
                continue;
            }
            List<ShipAPI> wingMembers = wing.getWingMembers();
            if (wingMembers == null || wingMembers.isEmpty()) continue;
            ShipAPI wingLeader = DivisionAICombatPlugin.ensureFighterWingLeaderAndFlockingAI(wing);
            if (wingLeader == null || !wingLeader.isAlive()) {
                wingLeader = wingMembers.get(0);
            }

            boolean isBomberWing = (wing.getSpec() != null && wing.getSpec().isBomber())
                    || (wing.getRole() == WingRole.BOMBER);
            String carrierWingKey = buildCarrierWingKey(carrier, wIdx);
            boolean wingReservedForCap = isCapMission
                    || (!isBomberWing && reservedCapKeys.contains(carrierWingKey));
            boolean wingAlreadyDownrange = false;
            if (fowSearchActiveOnCarrier && !wingReservedForCap) {
                for (int mIdx = 0; mIdx < wingMembers.size(); mIdx++) {
                    ShipAPI mf = wingMembers.get(mIdx);
                    if (mf != null && mf.isAlive() && !mf.isHulk() && !wing.isReturning(mf)
                            && DivisionUiWidgets.distance(mf.getLocation(), carrier.getLocation()) >= 460f) {
                        wingAlreadyDownrange = true;
                        break;
                    }
                }
            }
            boolean wingFowSearchActive = fowSearchActiveOnCarrier
                    && !wingReservedForCap
                    && fowSearchWaypoint != null
                    && (isFullPackageFowStrike
                    || ((isScoutSweepFowIntent || hasOutboundContinuityInFow) && !isBomberWing)
                    || wingAlreadyDownrange);
            boolean dressAsStrikeFormation = (inVoidstrike || wingFowSearchActive) && !wingReservedForCap;

            SquadronFormation sqdnForm = isBomberWing
                    ? (dressAsStrikeFormation ? div.bomberVoidstrikeFormation : div.bomberFormation)
                    : (dressAsStrikeFormation ? div.fighterVoidstrikeFormation : div.fighterFormation);
            int globalSqdnIdx;
            if (wingReservedForCap && !isCapMission) {
                globalSqdnIdx = wIdx;
            } else if (!isBomberWing) {
                globalSqdnIdx = priorCarrierNonBomberStrikeWings + localNonBomberStrikeSeen++;
            } else {
                globalSqdnIdx = totalDivNonBomberStrikeWings + priorCarrierBomberStrikeWings + localBomberStrikeSeen++;
            }
            int colIdx = dressAsStrikeFormation ? (globalSqdnIdx % effSqdnWidth) : 0;
            int rankIdx = dressAsStrikeFormation ? ((globalSqdnIdx / effSqdnWidth) % effSqdnDepth) : 0;
            int activeColsInRank = Math.max(1, Math.min(effSqdnWidth, totalDivWings));

            ShipAPI rawWingTargetShip = wingReservedForCap
                    ? capInterceptTarget
                    : ((inVoidstrike && focusEnemyShip != null && focusEnemyShip.isAlive())
                    ? resolveWingVoidstrikeTargetShip(div, focusEnemyShip, globalSqdnIdx, Math.max(1, totalDivWings))
                    : focusEnemyShip);
            ShipAPI wingTargetShip = wingReservedForCap
                    ? capInterceptTarget
                    : resolveSurvivableSquadronTargetShip(
                            carrier, div, wingLeader, wingMembers, rawWingTargetShip, observance, isBomberWing);
            if (wingTargetShip == null || !wingTargetShip.isAlive() || wingTargetShip.isHulk()) {
                wingTargetShip = rawWingTargetShip;
            }
            float wingFwdX = fwdX;
            float wingFwdY = fwdY;
            if (wingTargetShip != null && wingTargetShip.isAlive()) {
                Vector2f refOrigin = (div.centroid != null && (div.centroid.x != 0f || div.centroid.y != 0f))
                        ? div.centroid
                        : carrier.getLocation();
                float wdx = wingTargetShip.getLocation().x - refOrigin.x;
                float wdy = wingTargetShip.getLocation().y - refOrigin.y;
                float wlen = (float) Math.sqrt(wdx * wdx + wdy * wdy);
                if (wlen > 1f) {
                    wingFwdX = wdx / wlen;
                    wingFwdY = wdy / wlen;
                }
            }

            float legAngleOffsetDeg = (!wingReservedForCap && inVoidstrike && wingTargetShip != null && wingTargetShip.isAlive())
                    ? computeSquadronAttackAngleOffsetDeg(
                            attackGeometry, splitMode, globalSqdnIdx, Math.max(1, totalDivWings),
                            isBomberWing, wingTargetShip, wingFwdX, wingFwdY)
                    : 0f;
            float cosLeg = CombatPhysicsProfile.fastCosDeg(legAngleOffsetDeg);
            float sinLeg = CombatPhysicsProfile.fastSinDeg(legAngleOffsetDeg);
            float legFwdX = wingFwdX * cosLeg - wingFwdY * sinLeg;
            float legFwdY = wingFwdX * sinLeg + wingFwdY * cosLeg;
            float legRightX = legFwdY;
            float legRightY = -legFwdX;

            for (int cIdx = 0; cIdx < wingMembers.size(); cIdx++) {
                ShipAPI fighter = wingMembers.get(cIdx);
                if (fighter == null || !fighter.isAlive() || fighter.isHulk()) continue;
                CombatEngineAPI activeEngine = Global.getCombatEngine();
                if ((activeEngine != null && (fighter == activeEngine.getPlayerShip() || fighter.getShipAI() == null))
                        || (fighter.getCaptain() != null && !fighter.getCaptain().isDefault())) {
                    continue;
                }
                ShipwideAIFlags fFlags = fighter.getAIFlags();
                if (fFlags == null) continue;
                boolean isWingLeader = (wingLeader == null || fighter == wingLeader);

                boolean useLegBasis = !wingReservedForCap
                        && inVoidstrike
                        && (!coordinatedStagingActive || div.voidstrikeStage == 2)
                        && focusEnemyShip != null
                        && focusEnemyShip.isAlive();
                Vector2f squadronSlotOffset = computeSquadronCraftSlotOffset(
                        sqdnForm, 0, 1, rankIdx, dressAsStrikeFormation ? effSqdnDepth : 1,
                        colIdx, dressAsStrikeFormation ? activeColsInRank : 1, 44f,
                        useLegBasis ? legFwdX : fwdX, useLegBasis ? legFwdY : fwdY,
                        useLegBasis ? legRightX : rightX, useLegBasis ? legRightY : rightY);

                if (wingReservedForCap) {
                    if (holdFightersInFormation || capInterceptTarget == null || !capInterceptTarget.isAlive()) {
                        applyCapOrRegroupFighterHold(
                                carrier, fighter, fFlags, escortAnchor, squadronSlotOffset,
                                holdFightersInFormation, !holdFightersInFormation, isWingLeader,
                                globalSqdnIdx, totalDivWings, fwdX, fwdY, rightX, rightY, now);
                    } else {
                        dressFighterOffensiveStrikePass(
                                carrier, wing, wingLeader, wingMembers, fighter, fFlags, wIdx, cIdx,
                                div, capInterceptTarget, capInterceptTarget, false, isWingLeader,
                                false, emergencyPullback, false,
                                null,
                                VoidstrikeTargetObservance.HIGH, VoidstrikeAttackGeometry.DIRECT_ASSAULT, VoidstrikeSplitMode.UNIFIED,
                                gunneryMode, aoaCorrection,
                                divIdxInStrike, numParticipatingDivs, globalSqdnIdx, totalDivWings,
                                effSqdnWidth, effSqdnDepth, wingFwdX, wingFwdY,
                                0f, wingFwdX, wingFwdY, legRightX, legRightY, now);
                    }
                } else if (holdFightersInFormation || holdCapPatrolOverFriendly) {
                    applyCapOrRegroupFighterHold(
                            carrier, fighter, fFlags, escortAnchor, squadronSlotOffset,
                            holdFightersInFormation, holdCapPatrolOverFriendly, isWingLeader,
                            globalSqdnIdx, totalDivWings, fwdX, fwdY, rightX, rightY, now);
                } else if (wingFowSearchActive) {
                    applyFogOfWarSearchStrikeFlight(
                            carrier, wing, wingLeader, fighter, fFlags, cIdx,
                            fowSearchWaypoint, outboundBomberCentroid, squadronSlotOffset,
                            isBomberWing, isWingLeader, isFullPackageFowStrike,
                            fwdX, fwdY, rightX, rightY);
                } else if (coordinatedStagingActive
                        && (div.voidstrikeStage == 0 || div.voidstrikeStage == 1)
                        && (DivisionUiWidgets.distance(wingLeader.getLocation(), carrier.getLocation()) <= 950f
                        || DivisionUiWidgets.distance(wingLeader.getLocation(), div.voidstrikeMarshalPoint) <= 950f)) {
                    applyCoordinatedStagingOrbitOrMarshal(
                            carrier, fighter, fFlags, div, squadronSlotOffset, wIdx, isWingLeader, now);
                } else if (wingTargetShip != null && wingTargetShip.isAlive()) {
                    dressFighterOffensiveStrikePass(
                            carrier, wing, wingLeader, wingMembers, fighter, fFlags, wIdx, cIdx,
                            div, focusEnemyShip, wingTargetShip, isBomberWing, isWingLeader,
                            holdFightersInFormation, emergencyPullback, inVoidstrike,
                            outboundBomberCentroid,
                            observance, attackGeometry, splitMode, gunneryMode, aoaCorrection,
                            divIdxInStrike, numParticipatingDivs, globalSqdnIdx, totalDivWings,
                            effSqdnWidth, effSqdnDepth, wingFwdX, wingFwdY,
                            legAngleOffsetDeg, legFwdX, legFwdY, legRightX, legRightY, now);
                } else {
                    applyCapOrRegroupFighterHold(
                            carrier, fighter, fFlags, carrier, squadronSlotOffset,
                            false, true, isWingLeader,
                            globalSqdnIdx, totalDivWings, fwdX, fwdY, rightX, rightY, now);
                }
            }
        }
    }

    private static void handlePureSupportOrTetheredCarrier(
            ShipAPI carrier,
            List<FighterWingAPI> wings,
            CarrierBayComposition bayComp,
            DivisionState div,
            BattleGroupState myGroup,
            DivisionIntentType scIntent,
            DivisionState scFriendlyDiv,
            boolean isCapMission,
            boolean emergencyPullback) {
        for (int wIdx = 0; wIdx < wings.size(); wIdx++) {
            DivisionAICombatPlugin.ensureFighterWingLeaderAndFlockingAI(wings.get(wIdx));
        }
        updateCarrierMaxRangeStrikeStat(carrier, null, div, false, true);
        if (emergencyPullback
                || scIntent == DivisionIntentType.HOLD_IN_RESERVE
                || scIntent == DivisionIntentType.BREAK_OFF_AND_RETIRE) {
            applyCarrierRegroupHold(carrier, div);
            return;
        }
        ShipAPI preferredSupportAnchor = (isCapMission
                && scFriendlyDiv != null
                && scFriendlyDiv.flagship != null
                && scFriendlyDiv.flagship.isAlive()
                && !scFriendlyDiv.flagship.isHulk())
                ? scFriendlyDiv.flagship
                : ((div.shipNeedingHelp != null && div.shipNeedingHelp.isAlive() && !div.shipNeedingHelp.isHulk())
                ? div.shipNeedingHelp
                : div.flagship);
        ShipAPI allyToCover = findThreatenedFriendlySupportEscortTarget(
                carrier, div, myGroup, preferredSupportAnchor, bayComp.maxSupportEscortWingRange);
        if (allyToCover != null && allyToCover != carrier) {
            applyCarrierEngageTarget(carrier, allyToCover, div, true);
        } else {
            applyCarrierRegroupHold(carrier, div);
        }
    }

    public static String buildCarrierWingKey(ShipAPI carrier, int wIdx) {
        String cid = (carrier != null && carrier.getId() != null) ? carrier.getId() : "carrier";
        return cid + "#wing_" + wIdx;
    }

    private static final class CapWingCandidate implements Comparable<CapWingCandidate> {
        final String key;
        final int roleTier;
        final float range;
        final float maxSpeed;
        final int stableOrder;

        CapWingCandidate(String key, int roleTier, float range, float maxSpeed, int stableOrder) {
            this.key = key;
            this.roleTier = roleTier;
            this.range = range;
            this.maxSpeed = maxSpeed;
            this.stableOrder = stableOrder;
        }

        @Override
        public int compareTo(CapWingCandidate o) {
            if (this.roleTier != o.roleTier) return Integer.compare(this.roleTier, o.roleTier);
            int rCmp = Float.compare(this.range, o.range);
            if (rCmp != 0) return rCmp;
            int sCmp = Float.compare(o.maxSpeed, this.maxSpeed);
            if (sCmp != 0) return sCmp;
            return Integer.compare(this.stableOrder, o.stableOrder);
        }
    }

    /**
     * Deterministically selects non-bomber combat wings in {@code div} to hold back on Adaptive Umbrella CAP
     * according to {@link PermanentDivisionManager.StrikeCraftCapReserve}.
     * Pure Bomber wings ({@code WingRole.BOMBER} / {@code spec.isBomber()}) and 0-range/support escort wings
     * are NEVER selected into CAP reserve.
     */
    public static Set<String> computeReservedCapWingKeys(DivisionState div) {
        if (div == null
                || div.strikeCraftCapReserve == null
                || div.strikeCraftCapReserve == PermanentDivisionManager.StrikeCraftCapReserve.NONE) {
            return Collections.emptySet();
        }
        List<ShipAPI> alive = div.getAliveMembers();
        if (alive == null || alive.isEmpty()) return Collections.emptySet();
        List<CapWingCandidate> candidates = new ArrayList<>();
        int interceptorCount = 0;
        for (int cIdx = 0; cIdx < alive.size(); cIdx++) {
            ShipAPI m = alive.get(cIdx);
            if (m == null || !isCarrierUnderDivisionFighterControl(m)) continue;
            List<FighterWingAPI> mWings = m.getAllWings();
            if (mWings == null || mWings.isEmpty()) continue;
            for (int wIdx = 0; wIdx < mWings.size(); wIdx++) {
                FighterWingAPI w = mWings.get(wIdx);
                if (w == null || isSupportEscortOnlyWing(m, w)) continue;
                com.fs.starfarer.api.loading.FighterWingSpecAPI spec = w.getSpec();
                boolean isBomber = (spec != null && spec.isBomber()) || w.getRole() == WingRole.BOMBER;
                if (isBomber) continue;
                boolean isInterceptor = (spec != null && spec.isInterceptor()) || w.getRole() == WingRole.INTERCEPTOR;
                int roleTier;
                if (isInterceptor) {
                    roleTier = 0;
                    interceptorCount++;
                } else if (w.getRole() == WingRole.FIGHTER) {
                    roleTier = 1;
                } else if (w.getRole() == WingRole.ASSAULT || (spec != null && spec.isAssault())) {
                    roleTier = 2;
                } else {
                    roleTier = 3;
                }
                float effRange = resolveEffectiveWingEngagementRange(m, w);
                float maxSpd = 240f;
                if (w.getWingMembers() != null && !w.getWingMembers().isEmpty() && w.getWingMembers().get(0) != null) {
                    maxSpd = Math.max(80f, w.getWingMembers().get(0).getMaxSpeed());
                }
                candidates.add(new CapWingCandidate(
                        buildCarrierWingKey(m, wIdx), roleTier, effRange, maxSpd, cIdx * 100 + wIdx));
            }
        }
        if (candidates.isEmpty()) return Collections.emptySet();
        Collections.sort(candidates);
        int targetCount;
        switch (div.strikeCraftCapReserve) {
            case ALL_INTERCEPTORS:
                targetCount = interceptorCount;
                break;
            case LIGHT_25:
                targetCount = (candidates.size() >= 3) ? Math.max(1, Math.round(candidates.size() * 0.25f)) : 0;
                break;
            case BALANCED_50:
                targetCount = Math.max(1, Math.round(candidates.size() * 0.50f));
                break;
            case NONE:
            default:
                targetCount = 0;
                break;
        }
        if (targetCount <= 0) return Collections.emptySet();
        targetCount = Math.min(targetCount, candidates.size());
        Set<String> res = new HashSet<>(targetCount * 2);
        for (int i = 0; i < targetCount; i++) {
            res.add(candidates.get(i).key);
        }
        return res;
    }

    public static boolean isWingReservedForCap(
            DivisionState div,
            ShipAPI carrier,
            FighterWingAPI wing,
            int wIdx) {
        if (div == null || carrier == null || wing == null) return false;
        if (div.getEffectiveStrikeCraftIntent() == DivisionIntentType.FLY_COMBAT_SPACE_PATROL) {
            return !isSupportEscortOnlyWing(carrier, wing);
        }
        if ((wing.getSpec() != null && wing.getSpec().isBomber()) || wing.getRole() == WingRole.BOMBER) {
            return false;
        }
        Set<String> keys = computeReservedCapWingKeys(div);
        return !keys.isEmpty() && keys.contains(buildCarrierWingKey(carrier, wIdx));
    }

    public static boolean hasAnyWingReservedForCapOnCarrier(DivisionState div, ShipAPI carrier) {
        if (div == null || carrier == null || carrier.getAllWings() == null) return false;
        Set<String> keys = computeReservedCapWingKeys(div);
        if (keys.isEmpty()) return false;
        List<FighterWingAPI> wings = carrier.getAllWings();
        for (int wIdx = 0; wIdx < wings.size(); wIdx++) {
            if (keys.contains(buildCarrierWingKey(carrier, wIdx))) return true;
        }
        return false;
    }

    private static boolean hasNonReservedBomberWings(DivisionState div, Set<String> reservedCapKeys) {
        if (div == null) return false;
        for (ShipAPI m : div.getAliveMembers()) {
            if (!isCarrierUnderDivisionFighterControl(m) || m.getAllWings() == null) continue;
            List<FighterWingAPI> wings = m.getAllWings();
            for (int wIdx = 0; wIdx < wings.size(); wIdx++) {
                FighterWingAPI w = wings.get(wIdx);
                if (w == null || isSupportEscortOnlyWing(m, w)) continue;
                if (reservedCapKeys != null && reservedCapKeys.contains(buildCarrierWingKey(m, wIdx))) continue;
                boolean isBomber = (w.getSpec() != null && w.getSpec().isBomber()) || w.getRole() == WingRole.BOMBER;
                if (isBomber && w.getWingMembers() != null && !w.getWingMembers().isEmpty()) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean hasNonReservedNonBomberWings(DivisionState div, Set<String> reservedCapKeys) {
        if (div == null) return false;
        for (ShipAPI m : div.getAliveMembers()) {
            if (!isCarrierUnderDivisionFighterControl(m) || m.getAllWings() == null) continue;
            List<FighterWingAPI> wings = m.getAllWings();
            for (int wIdx = 0; wIdx < wings.size(); wIdx++) {
                FighterWingAPI w = wings.get(wIdx);
                if (w == null || isSupportEscortOnlyWing(m, w)) continue;
                if (reservedCapKeys != null && reservedCapKeys.contains(buildCarrierWingKey(m, wIdx))) continue;
                boolean isBomber = (w.getSpec() != null && w.getSpec().isBomber()) || w.getRole() == WingRole.BOMBER;
                if (!isBomber) return true;
            }
        }
        return false;
    }

    /**
     * Adaptive Umbrella CAP Anchor: holds CAP patrol over the carrier division by default, and shifts automatically
     * to cover nearby friendly combat divisions / high-value hulls within CAP wing reach whenever they come under
     * enemy bomber, missile, or flanker threat.
     */
    public static ShipAPI resolveAdaptiveCapUmbrellaAnchor(
            ShipAPI carrier,
            DivisionState div,
            BattleGroupState myGroup,
            DivisionState scFriendlyDiv,
            boolean isFullCapMission) {
        if (carrier == null || div == null) return carrier;
        ShipAPI defaultAnchor = (div.flagship != null && div.flagship.isAlive() && !div.flagship.isHulk())
                ? div.flagship
                : carrier;
        if (div.shipNeedingHelp != null && div.shipNeedingHelp.isAlive() && !div.shipNeedingHelp.isHulk()) {
            defaultAnchor = div.shipNeedingHelp;
        }
        if (carrier.getLocation() == null) return defaultAnchor;

        float maxCapRange = 2200f;
        if (carrier.getAllWings() != null) {
            for (int wIdx = 0; wIdx < carrier.getAllWings().size(); wIdx++) {
                FighterWingAPI w = carrier.getAllWings().get(wIdx);
                if (w == null || isSupportEscortOnlyWing(carrier, w)) continue;
                float r = resolveEffectiveWingEngagementRange(carrier, w);
                if (r > maxCapRange) maxCapRange = r;
            }
        }
        CombatEngineAPI engine = (lastVoidstrikeUpdateEngine != null)
                ? lastVoidstrikeUpdateEngine
                : Global.getCombatEngine();
        float umbrellaReach = Math.max(1800f, maxCapRange * 0.88f);
        float airThreatRadius = 2500f * Math.max(1f, CombatPhysicsProfile.getWeaponRangeScale(engine));

        List<ShipAPI> visibleEnemyShips = collectVisibleEnemyCombatShipsForSide(engine, div.side);
        List<ShipAPI> visibleEnemyFighters = new ArrayList<>();
        for (ShipAPI ef : cachedAliveFighters) {
            if (ef != null && ef.isAlive() && !ef.isHulk() && ef.getOwner() != carrier.getOwner()
                    && ef.getLocation() != null && OtcAI.isShipVisibleToSide(engine, div.side, ef)) {
                visibleEnemyFighters.add(ef);
            }
        }

        ShipAPI bestThreatenedAlly = null;
        float bestThreatScore = -Float.MAX_VALUE;
        for (ShipAPI ally : collectFriendlyCombatShipsForOwner(carrier.getOwner())) {
            if (ally == null || !ally.isAlive() || ally.isHulk() || ally.isFighter() || ally.getLocation() == null) {
                continue;
            }
            float distFromCarrier = DivisionUiWidgets.distance(carrier.getLocation(), ally.getLocation());
            if (distFromCarrier > umbrellaReach) continue;

            float minEnemyFighterDist = Float.MAX_VALUE;
            boolean bomberClosing = false;
            for (ShipAPI ef : visibleEnemyFighters) {
                float d = DivisionUiWidgets.distance(ally.getLocation(), ef.getLocation());
                if (d < minEnemyFighterDist) minEnemyFighterDist = d;
                if (d <= airThreatRadius && ef.getWing() != null
                        && (ef.getWing().getRole() == WingRole.BOMBER
                        || (ef.getWing().getSpec() != null && ef.getWing().getSpec().isBomber()))) {
                    bomberClosing = true;
                }
            }
            float minEnemyShipDist = Float.MAX_VALUE;
            for (ShipAPI es : visibleEnemyShips) {
                float d = DivisionUiWidgets.distance(ally.getLocation(), es.getLocation());
                if (d < minEnemyShipDist) minEnemyShipDist = d;
            }
            boolean frontlineCasEngaged = minEnemyShipDist <= 1650f
                    || (ally.getFluxLevel() >= 0.06f && minEnemyShipDist <= 2100f);
            boolean threatened = minEnemyFighterDist <= airThreatRadius
                    || minEnemyShipDist <= airThreatRadius * 0.85f
                    || frontlineCasEngaged
                    || (ally.getFluxLevel() >= 0.12f && minEnemyShipDist <= airThreatRadius * 1.15f)
                    || ally == div.shipNeedingHelp;
            if (!threatened) continue;

            float score = 0f;
            if (bomberClosing) score += 950f;
            if (frontlineCasEngaged && ally.getNumFighterBays() == 0) {
                // Close Air Support (CAS) priority: keep 25% reserved fighter wings over our actively fighting surface line!
                score += 460f;
            }
            if (minEnemyFighterDist < Float.MAX_VALUE) {
                score += Math.max(0f, airThreatRadius - minEnemyFighterDist) * 0.42f;
            }
            if (minEnemyShipDist < Float.MAX_VALUE) {
                score += Math.max(0f, airThreatRadius - minEnemyShipDist) * 0.25f;
            }
            if (scFriendlyDiv != null && scFriendlyDiv.members != null && scFriendlyDiv.members.contains(ally)) {
                score += 550f;
                if (ally == scFriendlyDiv.flagship) {
                    score += 180f;
                }
            }
            if (ally == div.shipNeedingHelp) score += 450f;
            score += ally.getFluxLevel() * 320f;
            if (ally.getHullSize() != null) {
                score += ally.getHullSize().ordinal() * 95f;
            }
            if (ally.getNumFighterBays() > 0) score += 110f;
            score -= distFromCarrier * 0.08f;
            if (score > bestThreatScore) {
                bestThreatScore = score;
                bestThreatenedAlly = ally;
            }
        }
        if (bestThreatenedAlly != null) {
            return bestThreatenedAlly;
        }
        if (isFullCapMission
                && scFriendlyDiv != null
                && scFriendlyDiv != div
                && scFriendlyDiv.flagship != null
                && scFriendlyDiv.flagship.isAlive()
                && !scFriendlyDiv.flagship.isHulk()
                && DivisionUiWidgets.distance(carrier.getLocation(), scFriendlyDiv.flagship.getLocation()) <= umbrellaReach) {
            return scFriendlyDiv.flagship;
        }
        return defaultAnchor;
    }

    private static ShipAPI findLocalEnemyAcquiredByAirGroup(
            ShipAPI carrier,
            DivisionState div,
            CombatEngineAPI engine) {
        if (carrier == null || div == null) return null;
        float sensorScale = Math.max(
                1f,
                Math.max(CombatPhysicsProfile.getWeaponRangeScale(engine), CombatPhysicsProfile.getFighterRangeScale(engine)));
        float fighterSpotRadius = 1750f * sensorScale;
        List<ShipAPI> friendlyAir = new ArrayList<>();
        List<ShipAPI> divMembers = div.members;
        if (divMembers != null) {
            for (int mIdx = 0, mLen = divMembers.size(); mIdx < mLen; mIdx++) {
                ShipAPI m = divMembers.get(mIdx);
                if (m == null || !m.isAlive() || m.isHulk() || m.isExpired() || m.getAllWings() == null) continue;
                for (FighterWingAPI w : m.getAllWings()) {
                    if (w == null || w.getWingMembers() == null) continue;
                    for (ShipAPI f : w.getWingMembers()) {
                        if (f != null && f.isAlive() && !f.isHulk() && f.getLocation() != null) {
                            friendlyAir.add(f);
                        }
                    }
                }
            }
        }
        ShipAPI bestTarget = null;
        float bestScore = -Float.MAX_VALUE;
        List<ShipAPI> visibleEnemies = collectVisibleEnemyCombatShipsForSide(engine, div.side);
        for (int eIdx = 0, eLen = visibleEnemies.size(); eIdx < eLen; eIdx++) {
            ShipAPI es = visibleEnemies.get(eIdx);
            if (es == null || !es.isAlive() || es.isHulk() || es.isFighter() || es.getLocation() == null) {
                continue;
            }
            float minAirDist = Float.MAX_VALUE;
            for (int i = 0; i < friendlyAir.size(); i++) {
                float d = DivisionUiWidgets.distance(friendlyAir.get(i).getLocation(), es.getLocation());
                if (d < minAirDist) minAirDist = d;
            }
            if (engine == null && minAirDist > fighterSpotRadius) continue;

            float score = 0f;
            if (es.getHullSize() != null) {
                score += es.getHullSize().ordinal() * 220f;
            }
            if (div.voidstrikeFocusCarriers && es.getNumFighterBays() > 0) {
                score += 650f;
            }
            float refDist = minAirDist < Float.MAX_VALUE
                    ? minAirDist
                    : DivisionUiWidgets.distance(carrier.getLocation(), es.getLocation());
            score -= refDist * 0.12f;
            if (score > bestScore) {
                bestScore = score;
                bestTarget = es;
            }
        }
        return bestTarget;
    }

    /**
     * Computes the Fog-of-War search objective at the opposing fleet's center-north (for side 0) or center-south
     * (for side 1) spawn corridor, transitioning into a broad lateral sweep along the spawn belt if the lead
     * strike/recon craft arrive at spawn-center before making visual contact.
     */
    public static Vector2f computeFogOfWarSearchWaypoint(
            CombatEngineAPI engine,
            ShipAPI carrier,
            DivisionState div,
            float now) {
        float mapW = (engine != null && engine.getMapWidth() > 1000f) ? engine.getMapWidth() : 14000f;
        float mapH = (engine != null && engine.getMapHeight() > 1000f) ? engine.getMapHeight() : 14000f;
        float northSign = (div == null || div.side == 0) ? 1f : -1f;
        float centerNorthX = 0f;
        float centerNorthY = northSign * (mapH * 0.34f);

        boolean reachedCenterNorth = (div != null && div.fowSearchReachedEntry);
        if (!reachedCenterNorth && div != null) {
            float latchRad = Math.max(850f, mapH * 0.045f);
            float latchRadSq = latchRad * latchRad;
            for (ShipAPI m : div.getAliveMembers()) {
                if (m == null || m.getAllWings() == null) continue;
                for (FighterWingAPI w : m.getAllWings()) {
                    if (w == null || w.getWingMembers() == null) continue;
                    ShipAPI leader = w.getLeader();
                    if (leader != null && leader.isAlive() && leader.getLocation() != null && !w.isReturning(leader)) {
                        float dx = leader.getLocation().x - centerNorthX;
                        float dy = leader.getLocation().y - centerNorthY;
                        boolean pastEntryLat = (northSign > 0f)
                                ? (leader.getLocation().y >= centerNorthY - 300f && Math.abs(dx) <= mapW * 0.30f)
                                : (leader.getLocation().y <= centerNorthY + 300f && Math.abs(dx) <= mapW * 0.30f);
                        if (dx * dx + dy * dy <= latchRadSq || pastEntryLat) {
                            reachedCenterNorth = true;
                            div.fowSearchReachedEntry = true;
                            div.fowSearchEntryTimestamp = now;
                            break;
                        }
                    }
                }
                if (reachedCenterNorth) break;
            }
        }
        if (reachedCenterNorth) {
            float sweepElapsed = (div != null && div.fowSearchEntryTimestamp > -50f)
                    ? Math.max(0f, now - div.fowSearchEntryTimestamp)
                    : now;
            float deg = ((sweepElapsed * 16f) % 360f + 360f) % 360f;
            float depthProgress = Math.min(1.0f, sweepElapsed / 22.0f);
            float sweepX = CombatPhysicsProfile.fastSinDeg(deg) * (mapW * 0.28f);
            float sweepY = northSign * (mapH * (0.35f + 0.10f * depthProgress));
            return new Vector2f(sweepX, sweepY);
        }
        return new Vector2f(centerNorthX, centerNorthY);
    }

    private static Vector2f computeOutboundBomberPackageCentroid(DivisionState div, Set<String> reservedCapKeys) {
        if (div == null) return null;
        float sumX = 0f;
        float sumY = 0f;
        int cnt = 0;
        for (ShipAPI m : div.getAliveMembers()) {
            if (m == null || !isCarrierUnderDivisionFighterControl(m) || m.getAllWings() == null) continue;
            List<FighterWingAPI> wings = m.getAllWings();
            for (int wIdx = 0; wIdx < wings.size(); wIdx++) {
                FighterWingAPI w = wings.get(wIdx);
                if (w == null || isSupportEscortOnlyWing(m, w)) continue;
                if (reservedCapKeys != null && reservedCapKeys.contains(buildCarrierWingKey(m, wIdx))) continue;
                boolean isBomber = (w.getSpec() != null && w.getSpec().isBomber()) || w.getRole() == WingRole.BOMBER;
                if (!isBomber || w.getWingMembers() == null) continue;
                for (ShipAPI f : w.getWingMembers()) {
                    if (f == null || !f.isAlive() || f.isHulk() || f.getLocation() == null || w.isReturning(f)) {
                        continue;
                    }
                    if (!hasUnexpendedStrikeOrdnance(f, true)) continue;
                    sumX += f.getLocation().x;
                    sumY += f.getLocation().y;
                    cnt++;
                }
            }
        }
        return cnt > 0 ? new Vector2f(sumX / cnt, sumY / cnt) : null;
    }

    private static void applyFogOfWarSearchStrikeFlight(
            ShipAPI carrier,
            FighterWingAPI wing,
            ShipAPI wingLeader,
            ShipAPI fighter,
            ShipwideAIFlags fFlags,
            int craftIdxInWing,
            Vector2f fowSearchWaypoint,
            Vector2f outboundBomberCentroid,
            Vector2f squadronSlotOffset,
            boolean isBomberWing,
            boolean isWingLeader,
            boolean isSearchAndDestroyPackage,
            float fwdX,
            float fwdY,
            float rightX,
            float rightY) {
        if (fighter.getId() != null) {
            flankingGateClearedTargetByFighter.remove(fighter.getId());
        }
        boolean hasOrdnance = hasUnexpendedStrikeOrdnance(fighter, isBomberWing);
        boolean refitOk = fighter.getFighterTimeBeforeRefit() <= 0f || fighter.getFighterTimeBeforeRefit() > 2.5f;
        if (wing.isReturning(fighter)) {
            if (hasOrdnance && fighter.getHullLevel() >= 0.25f && !fighter.isLanding() && refitOk) {
                cancelPrematureFighterReturn(wing, fighter);
            } else {
                return;
            }
        }

        fighter.setShipTarget(null);
        fFlags.unsetFlag(AIFlags.MANEUVER_TARGET);
        fFlags.unsetFlag(AIFlags.CARRIER_FIGHTER_TARGET);
        fFlags.unsetFlag(AIFlags.ESCORT_OTHER_SHIP);
        fFlags.unsetFlag(AIFlags.CAMP_LOCATION);
        fFlags.setFlag(AIFlags.DO_NOT_PURSUE, DivisionCommanderAI.FLAG_TTL);

        // Spec 02 SC-INV-07: Non-leader wingmen NEVER receive MOVEMENT_DEST or helm overrides; they flock natively off wingLeader.
        if (!isWingLeader) {
            fFlags.unsetFlag(AIFlags.MOVEMENT_DEST);
            return;
        }

        float baseDestX = fowSearchWaypoint.x;
        float baseDestY = fowSearchWaypoint.y;
        // During a Search & Destroy maximum strike package, faster fighter escorts screen ~260u ahead of the
        // outbound bomber body so the package arrives at enemy center-north as one massed strike rather than piecemeal.
        if (isSearchAndDestroyPackage && !isBomberWing && outboundBomberCentroid != null) {
            float bToWpX = fowSearchWaypoint.x - outboundBomberCentroid.x;
            float bToWpY = fowSearchWaypoint.y - outboundBomberCentroid.y;
            float bToWpDist = (float) Math.sqrt(bToWpX * bToWpX + bToWpY * bToWpY);
            if (bToWpDist > 340f) {
                float dirX = bToWpX / bToWpDist;
                float dirY = bToWpY / bToWpDist;
                baseDestX = outboundBomberCentroid.x + dirX * 260f;
                baseDestY = outboundBomberCentroid.y + dirY * 260f;
            }
        }

        Vector2f rawDestPt = new Vector2f(
                baseDestX + squadronSlotOffset.x,
                baseDestY + squadronSlotOffset.y);
        Vector2f carrotPt = projectFlyThroughCarrot(
                fighter.getLocation(), rawDestPt, fwdX, fwdY, FLY_THROUGH_CARROT_LEAD_UNITS);
        fFlags.setFlag(AIFlags.MOVEMENT_DEST, DivisionCommanderAI.FLAG_TTL, carrotPt);
        steerFighterTowardPoint60Hz(fighter, carrotPt, true);
    }

    private static Vector2f projectFlyThroughCarrot(
            Vector2f fromLoc,
            Vector2f rawWaypoint,
            float fallbackDirX,
            float fallbackDirY,
            float minLeadDist) {
        if (fromLoc == null || rawWaypoint == null) return rawWaypoint;
        float dx = rawWaypoint.x - fromLoc.x;
        float dy = rawWaypoint.y - fromLoc.y;
        float dist = (float) Math.sqrt(dx * dx + dy * dy);
        if (dist >= minLeadDist) {
            return rawWaypoint;
        }
        float ux;
        float uy;
        if (dist > 8f) {
            ux = dx / dist;
            uy = dy / dist;
        } else {
            float flen = (float) Math.sqrt(fallbackDirX * fallbackDirX + fallbackDirY * fallbackDirY);
            ux = flen > 1e-4f ? (fallbackDirX / flen) : 0f;
            uy = flen > 1e-4f ? (fallbackDirY / flen) : 1f;
        }
        return new Vector2f(fromLoc.x + ux * minLeadDist, fromLoc.y + uy * minLeadDist);
    }

    private static int countMergedPackageWings(
            DivisionState div,
            BattleGroupState myGroup,
            VoidstrikeRecord activeSharedRecord,
            int totalDivWings) {
        int totalMergedPackageWings = totalDivWings;
        if (activeSharedRecord != null && myGroup != null && myGroup.divisions != null) {
            for (DivisionState peerDiv : myGroup.divisions) {
                if (peerDiv != null && peerDiv != div && peerDiv.id != null
                        && activeSharedRecord.participatingDivisionIds.contains(peerDiv.id)) {
                    for (ShipAPI mc : peerDiv.getAliveMembers()) {
                        if (!isCarrierUnderDivisionFighterControl(mc)) continue;
                        if (mc != null && mc.isAlive() && mc.getAllWings() != null) {
                            totalMergedPackageWings += mc.getAllWings().size();
                        }
                    }
                }
            }
        }
        return totalMergedPackageWings;
    }

    private static void applyCapOrRegroupFighterHold(
            ShipAPI carrier,
            ShipAPI fighter,
            ShipwideAIFlags fFlags,
            ShipAPI escortAnchor,
            Vector2f squadronSlotOffset,
            boolean holdFightersInFormation,
            boolean holdCapPatrolOverFriendly,
            boolean isWingLeader,
            int globalSqdnIdx,
            int totalDivWings,
            float fwdX,
            float fwdY,
            float rightX,
            float rightY,
            float now) {
        if (fighter.getId() != null) {
            flankingGateClearedTargetByFighter.remove(fighter.getId());
        }
        fighter.setShipTarget(null);
        fFlags.unsetFlag(AIFlags.MANEUVER_TARGET);
        fFlags.unsetFlag(AIFlags.CARRIER_FIGHTER_TARGET);
        fFlags.unsetFlag(AIFlags.CAMP_LOCATION);
        fFlags.setFlag(AIFlags.DO_NOT_PURSUE, DivisionCommanderAI.FLAG_TTL);
        fFlags.setFlag(AIFlags.ESCORT_OTHER_SHIP, DivisionCommanderAI.FLAG_TTL, escortAnchor);
        if (!isWingLeader) {
            fFlags.unsetFlag(AIFlags.MOVEMENT_DEST);
            return;
        }
        if (holdCapPatrolOverFriendly && !holdFightersInFormation) {
            float baseAngDeg = (totalDivWings > 1)
                    ? (((globalSqdnIdx / (float) Math.max(1, totalDivWings - 1)) - 0.5f) * 135f)
                    : 0f;
            float sweepPhaseDeg = (now * 0.55f + globalSqdnIdx * 1.15f) * RAD_TO_DEG;
            float patrolSweepDeg = CombatPhysicsProfile.fastSinDeg(sweepPhaseDeg) * (0.35f * RAD_TO_DEG);
            float capAngDeg = baseAngDeg + patrolSweepDeg;
            float capRad = Math.max(260f, CombatPhysicsProfile.resolvePhysicalHullRadius(escortAnchor) + 195f);
            float cosCap = CombatPhysicsProfile.fastCosDeg(capAngDeg);
            float sinCap = CombatPhysicsProfile.fastSinDeg(capAngDeg);
            float localCapFwd = cosCap * capRad;
            float localCapRight = sinCap * capRad;
            float capArcOffsetX = fwdX * localCapFwd + rightX * localCapRight;
            float capArcOffsetY = fwdY * localCapFwd + rightY * localCapRight;
            Vector2f patrolSlot = new Vector2f(
                    escortAnchor.getLocation().x + capArcOffsetX + squadronSlotOffset.x,
                    escortAnchor.getLocation().y + capArcOffsetY + squadronSlotOffset.y);
            float sweepDirSign = CombatPhysicsProfile.fastCosDeg(sweepPhaseDeg) >= 0f ? 1f : -1f;
            float tangLocalFwd = -sinCap * sweepDirSign;
            float tangLocalRight = cosCap * sweepDirSign;
            float tangWorldX = fwdX * tangLocalFwd + rightX * tangLocalRight;
            float tangWorldY = fwdY * tangLocalFwd + rightY * tangLocalRight;
            Vector2f patrolCarrot = projectFlyThroughCarrot(
                    fighter.getLocation(), patrolSlot, tangWorldX, tangWorldY, 520f);
            if (DivisionUiWidgets.distance(patrolCarrot, escortAnchor.getLocation()) < 240f) {
                patrolCarrot = new Vector2f(
                        escortAnchor.getLocation().x + fwdX * 320f + rightX * 140f,
                        escortAnchor.getLocation().y + fwdY * 320f + rightY * 140f);
            }
            fFlags.setFlag(AIFlags.MOVEMENT_DEST, DivisionCommanderAI.FLAG_TTL, patrolCarrot);
        } else {
            fFlags.unsetFlag(AIFlags.MOVEMENT_DEST);
        }
    }

    private static void applyCoordinatedStagingOrbitOrMarshal(
            ShipAPI carrier,
            ShipAPI fighter,
            ShipwideAIFlags fFlags,
            DivisionState div,
            Vector2f squadronSlotOffset,
            int wIdx,
            boolean isWingLeader,
            float now) {
        if (fighter.getId() != null) {
            flankingGateClearedTargetByFighter.remove(fighter.getId());
        }
        fighter.setShipTarget(null);
        fFlags.unsetFlag(AIFlags.MANEUVER_TARGET);
        fFlags.unsetFlag(AIFlags.CARRIER_FIGHTER_TARGET);
        fFlags.setFlag(AIFlags.DO_NOT_PURSUE, DivisionCommanderAI.FLAG_TTL);
        // Spec 02 SC-INV-07: Non-leader wingmen NEVER receive MOVEMENT_DEST or CAMP_LOCATION; they flock natively off wingLeader.
        if (!isWingLeader) {
            fFlags.unsetFlag(AIFlags.MOVEMENT_DEST);
            fFlags.unsetFlag(AIFlags.CAMP_LOCATION);
            fFlags.setFlag(AIFlags.ESCORT_OTHER_SHIP, DivisionCommanderAI.FLAG_TTL, carrier);
            return;
        }
        if (div.voidstrikeStage == 0) {
            float orbitAngDeg = ((now * 1.25f) + (wIdx * 1.57f)) * RAD_TO_DEG;
            float orbitCos = CombatPhysicsProfile.fastCosDeg(orbitAngDeg);
            float orbitSin = CombatPhysicsProfile.fastSinDeg(orbitAngDeg);
            float orbitRad = Math.max(210f, CombatPhysicsProfile.resolvePhysicalHullRadius(carrier) + 135f);
            Vector2f orbitPt = new Vector2f(
                    carrier.getLocation().x + orbitCos * orbitRad,
                    carrier.getLocation().y + orbitSin * orbitRad);
            float tangX = -orbitSin;
            float tangY = orbitCos;
            Vector2f orbitCarrot = projectFlyThroughCarrot(fighter.getLocation(), orbitPt, tangX, tangY, 480f);
            fFlags.setFlag(AIFlags.ESCORT_OTHER_SHIP, DivisionCommanderAI.FLAG_TTL, carrier);
            fFlags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL, orbitPt);
            fFlags.setFlag(AIFlags.MOVEMENT_DEST, DivisionCommanderAI.FLAG_TTL, orbitCarrot);
            steerFighterTowardPoint60Hz(fighter, orbitCarrot, true);
            return;
        }
        // Stage 1 Marshal Circuit: smooth banking racetrack around marshalSlot (ZERO DECELERATE clamps!)
        float circuitAngDeg = ((now * 1.45f) + (wIdx * 1.05f)) * RAD_TO_DEG;
        float circuitCos = CombatPhysicsProfile.fastCosDeg(circuitAngDeg);
        float circuitSin = CombatPhysicsProfile.fastSinDeg(circuitAngDeg);
        float circuitRad = 95f;
        Vector2f marshalOrbitPt = new Vector2f(
                div.voidstrikeMarshalPoint.x + squadronSlotOffset.x + circuitCos * circuitRad,
                div.voidstrikeMarshalPoint.y + squadronSlotOffset.y + circuitSin * circuitRad);
        float tangX = -circuitSin;
        float tangY = circuitCos;
        Vector2f marshalCarrot = projectFlyThroughCarrot(fighter.getLocation(), marshalOrbitPt, tangX, tangY, 480f);
        fFlags.unsetFlag(AIFlags.ESCORT_OTHER_SHIP);
        fFlags.setFlag(AIFlags.CAMP_LOCATION, DivisionCommanderAI.FLAG_TTL, marshalOrbitPt);
        fFlags.setFlag(AIFlags.MOVEMENT_DEST, DivisionCommanderAI.FLAG_TTL, marshalCarrot);
        steerFighterTowardPoint60Hz(fighter, marshalCarrot, true);
    }

    private static void dressFighterOffensiveStrikePass(
            ShipAPI carrier,
            FighterWingAPI wing,
            ShipAPI wingLeader,
            List<ShipAPI> wingMembers,
            ShipAPI fighter,
            ShipwideAIFlags fFlags,
            int wIdx,
            int cIdx,
            DivisionState div,
            ShipAPI focusEnemyShip,
            ShipAPI wingTargetShip,
            boolean isBomberWing,
            boolean isWingLeader,
            boolean holdFightersInFormation,
            boolean emergencyPullback,
            boolean inVoidstrike,
            Vector2f outboundBomberCentroid,
            VoidstrikeTargetObservance observance,
            VoidstrikeAttackGeometry attackGeometry,
            VoidstrikeSplitMode splitMode,
            VoidstrikeGunneryMode gunneryMode,
            VoidstrikeAoaCorrection aoaCorrection,
            int divIdxInStrike,
            int numParticipatingDivs,
            int globalSqdnIdx,
            int totalDivWings,
            int effSqdnWidth,
            int effSqdnDepth,
            float wingFwdX,
            float wingFwdY,
            float legAngleOffsetDeg,
            float legFwdX,
            float legFwdY,
            float legRightX,
            float legRightY,
            float now) {
        fFlags.unsetFlag(AIFlags.CAMP_LOCATION);
        fFlags.unsetFlag(AIFlags.ESCORT_OTHER_SHIP);
        fFlags.unsetFlag(AIFlags.DO_NOT_PURSUE);
        // Spec 02 SC-INV-07: Non-leader wingmen NEVER carry MOVEMENT_DEST; clear unconditionally every frame.
        if (!isWingLeader) {
            fFlags.unsetFlag(AIFlags.MOVEMENT_DEST);
        }
        boolean hasUnexpendedOrdnance = hasUnexpendedStrikeOrdnance(fighter, isBomberWing);
        boolean isFiniteAmmoCraft = isBomberWing || hasFiniteAmmoStrikeWeapons(fighter);
        float maxWepRange = computeMaxStrikeWeaponRange(fighter);
        float dToAssignedNow = DivisionUiWidgets.distance(fighter.getLocation(), wingTargetShip.getLocation());
        boolean inTerminalDropRange = dToAssignedNow <= 820f;
        float minContinueHull = isFiniteAmmoCraft ? (inTerminalDropRange ? 0.12f : 0.24f) : 0.22f;
        // Fighters/bombers already committed downrange (> 800u from carrier, inside 2,400u of target) press home
        // unless critically crippled (< 20% hull); damaged craft (< 48% hull) still near their carrier deck or far
        // from target (> 2,400u) break off cleanly before entering heavy AA.
        float dToCarrierNow = (carrier != null && carrier.getLocation() != null)
                ? DivisionUiWidgets.distance(fighter.getLocation(), carrier.getLocation())
                : Float.MAX_VALUE;
        boolean criticalSelfPreservationRetreat = ((dToAssignedNow > 2400f || (dToAssignedNow > 1050f && dToCarrierNow <= 800f))
                && fighter.getHullLevel() < 0.48f)
                || (!hasUnexpendedOrdnance && dToAssignedNow > 950f && fighter.getHullLevel() < 0.20f);
        if (!holdFightersInFormation && !emergencyPullback && inVoidstrike && wing.isReturning(fighter) && !criticalSelfPreservationRetreat) {
            boolean shouldKeepPressing = isFiniteAmmoCraft
                    ? (hasUnexpendedOrdnance && fighter.getHullLevel() >= minContinueHull)
                    : (fighter.getHullLevel() >= minContinueHull);
            boolean refitTimerOk = fighter.getFighterTimeBeforeRefit() <= 0f || fighter.getFighterTimeBeforeRefit() > 2.5f;
            if (shouldKeepPressing && !fighter.isLanding() && refitTimerOk) {
                cancelPrematureFighterReturn(wing, fighter);
            }
        }
        boolean hasOrdnance = hasStrikeOrdnanceRemaining(fighter, isBomberWing);
        if (wing.isReturning(fighter) || (isBomberWing && !hasOrdnance) || criticalSelfPreservationRetreat) {
            handleReturningOrRetreatingFighter(
                    carrier, wing, fighter, fFlags, wIdx, isBomberWing, isWingLeader,
                    hasUnexpendedOrdnance, criticalSelfPreservationRetreat, now);
            return;
        }

        applyFighterTargetObservanceFlags(
                fighter, fFlags, wingTargetShip, observance, isFiniteAmmoCraft,
                hasUnexpendedOrdnance, dToAssignedNow, maxWepRange);

        ShipAPI attackTarget = wingTargetShip;
        ShipAPI activeShipTgt = fighter.getShipTarget();
        if (activeShipTgt != null
                && activeShipTgt.isAlive()
                && !activeShipTgt.isHulk()
                && !activeShipTgt.isFighter()
                && activeShipTgt.getOwner() != carrier.getOwner()) {
            float dActive = DivisionUiWidgets.distance(fighter.getLocation(), activeShipTgt.getLocation());
            if (dActive <= 950f && (splitMode != VoidstrikeSplitMode.SPLIT_TARGETS || dActive + 320f < dToAssignedNow)) {
                attackTarget = activeShipTgt;
            }
        }
        float dEnemy = DivisionUiWidgets.distance(fighter.getLocation(), attackTarget.getLocation());
        boolean unguidedCraft = hasDriftBombOrdnance(fighter) || hasUnguidedStrikeMunitions(fighter);
        float baseGateDist = computeDoctrinalFlankingGateBaseDist(wing, maxWepRange);
        float terminalStartRange = Math.max(880f, Math.max(baseGateDist + 220f, maxWepRange + 140f));
        boolean isStandoffGunship = isStandoffGunshipOrCorvette(wing, fighter);

        boolean onFlankingDogleg = false;
        if (wingLeader != null && wingLeader.isAlive()) {
            onFlankingDogleg = steerFighterAlongFlankingDoglegOrDirect(
                    wingLeader, fighter, fFlags, wIdx, cIdx, focusEnemyShip, attackTarget,
                    isBomberWing, isWingLeader, hasOrdnance, unguidedCraft, dEnemy, baseGateDist, terminalStartRange,
                    outboundBomberCentroid, attackGeometry,
                    globalSqdnIdx, totalDivWings, effSqdnWidth, effSqdnDepth,
                    wingFwdX, wingFwdY, legAngleOffsetDeg, legFwdX, legFwdY, legRightX, legRightY, now);
        } else if (isWingLeader) {
            fFlags.unsetFlag(AIFlags.MOVEMENT_DEST);
        }

        if (!onFlankingDogleg && !isStandoffGunship && hasUnexpendedOrdnance && isFiniteAmmoCraft && dEnemy <= terminalStartRange) {
            int effDivIdx = divIdxInStrike;
            int effNumDivs = numParticipatingDivs;
            int effSqdnIdx = globalSqdnIdx;
            int effTotalSqdns = Math.max(1, totalDivWings);
            VoidstrikeGunneryMode effGunneryMode = gunneryMode;
            if (splitMode == VoidstrikeSplitMode.SPLIT_TARGETS && totalDivWings > 1) {
                int localIdx = 0;
                int localTotal = 0;
                for (int si = 0; si < totalDivWings; si++) {
                    ShipAPI candTgt = resolveWingVoidstrikeTargetShip(div, focusEnemyShip, si, totalDivWings);
                    if (candTgt == attackTarget) {
                        if (si < globalSqdnIdx) localIdx++;
                        localTotal++;
                    }
                }
                if (localTotal > 0 && localTotal < totalDivWings) {
                    effDivIdx = 0;
                    effNumDivs = 1;
                    effSqdnIdx = localIdx;
                    effTotalSqdns = localTotal;
                    if (localTotal <= 3) {
                        effGunneryMode = VoidstrikeGunneryMode.PRECISION;
                    }
                }
            }
            FiringSectorAssignment sector = computeHierarchicalFiringSector(
                    effGunneryMode, aoaCorrection, attackTarget, fighter,
                    effDivIdx, effNumDivs, effSqdnIdx, effTotalSqdns,
                    cIdx, Math.max(1, wingMembers.size()), legFwdX, legFwdY, legRightX, legRightY);
            div.lastVoidstrikeSpanWidth = sector.voidstrikeSpanWidth;
            boolean fireGated = applyTerminalStrikeCraftGunnery(
                    fighter, fFlags, attackTarget, sector, aoaCorrection, unguidedCraft, dEnemy);
            div.voidstrikeTerminalAlignedCraftCount++;
            if (fireGated) {
                div.voidstrikeFireGatedCraftCount++;
            }
        } else {
            // Spec 02 SC-INV-08: When approaching or inside firing range on non-finite-ammo fighters (or before terminal gunnery),
            // guarantee 100% forward engine drive on the wing leader (outside inner break-off floor) and friendly-fire safety.
            float rawTgtRad = CombatPhysicsProfile.resolvePhysicalHullRadius(attackTarget);
            float minInnerFloor = Math.max((rawTgtRad > 1f ? rawTgtRad : 60f) + 95f, 235f);
            if (!onFlankingDogleg && isWingLeader && !isStandoffGunship && dEnemy > minInnerFloor
                    && !fFlags.hasFlag(AIFlags.POST_ATTACK_RUN)) {
                float fFacing = fighter.getFacing();
                float toX = attackTarget.getLocation().x - fighter.getLocation().x;
                float toY = attackTarget.getLocation().y - fighter.getLocation().y;
                float noseDot = (CombatPhysicsProfile.fastCosDeg(fFacing) * toX
                        + CombatPhysicsProfile.fastSinDeg(fFacing) * toY) / Math.max(1f, dEnemy);
                if (noseDot > 0.15f) {
                    fighter.giveCommand(ShipCommand.ACCELERATE, null, 0);
                    fighter.blockCommandForOneFrame(ShipCommand.DECELERATE);
                    fighter.blockCommandForOneFrame(ShipCommand.ACCELERATE_BACKWARDS);
                }
            }
            if (unguidedCraft && dEnemy <= maxWepRange + 320f) {
                if (findFriendlyBlockingStrikeLineOfFire(fighter, attackTarget, attackTarget.getLocation()) != null) {
                    fighter.blockCommandForOneFrame(ShipCommand.FIRE);
                    div.voidstrikeFireGatedCraftCount++;
                }
            }
        }
    }

    private static void handleReturningOrRetreatingFighter(
            ShipAPI carrier,
            FighterWingAPI wing,
            ShipAPI fighter,
            ShipwideAIFlags fFlags,
            int wIdx,
            boolean isBomberWing,
            boolean isWingLeader,
            boolean hasUnexpendedOrdnance,
            boolean criticalSelfPreservationRetreat,
            float now) {
        if (fighter.getId() != null) {
            flankingGateClearedTargetByFighter.remove(fighter.getId());
        }
        if (!wing.isReturning(fighter) && ((isBomberWing && !hasUnexpendedOrdnance) || criticalSelfPreservationRetreat)) {
            try {
                wing.orderReturn(fighter);
            } catch (Throwable ignored) {
            }
        }
        fighter.setShipTarget(null);
        fFlags.unsetFlag(AIFlags.MANEUVER_TARGET);
        fFlags.unsetFlag(AIFlags.CARRIER_FIGHTER_TARGET);
        fFlags.unsetFlag(AIFlags.DO_NOT_BACK_OFF);
        fFlags.unsetFlag(AIFlags.CAMP_LOCATION);
        fFlags.setFlag(AIFlags.BACK_OFF, DivisionCommanderAI.FLAG_TTL);
        if (!isWingLeader) {
            fFlags.unsetFlag(AIFlags.MOVEMENT_DEST);
            return;
        }
        float dCarrier = DivisionUiWidgets.distance(fighter.getLocation(), carrier.getLocation());
        float landingHandOffDist = Math.max(520f, CombatPhysicsProfile.resolvePhysicalHullRadius(carrier) + 340f);
        if (!fighter.isLanding() && dCarrier > landingHandOffDist) {
            Vector2f safeReturnPt = computeAntiAaEvasionWaypoint(
                    fighter, null, carrier.getLocation(), wIdx, 0, now);
            if (DivisionUiWidgets.distance(safeReturnPt, carrier.getLocation()) >= 32f) {
                float rdx = safeReturnPt.x - fighter.getLocation().x;
                float rdy = safeReturnPt.y - fighter.getLocation().y;
                Vector2f returnCarrot = projectFlyThroughCarrot(
                        fighter.getLocation(), safeReturnPt, rdx, rdy, FLY_THROUGH_CARROT_LEAD_UNITS);
                fFlags.setFlag(AIFlags.MOVEMENT_DEST, DivisionCommanderAI.FLAG_TTL, returnCarrot);
                steerFighterTowardPoint60Hz(fighter, returnCarrot, true);
            } else {
                fFlags.unsetFlag(AIFlags.MOVEMENT_DEST);
            }
        } else {
            fFlags.unsetFlag(AIFlags.MOVEMENT_DEST);
        }
    }

    private static void applyFighterTargetObservanceFlags(
            ShipAPI fighter,
            ShipwideAIFlags fFlags,
            ShipAPI wingTargetShip,
            VoidstrikeTargetObservance observance,
            boolean isFiniteAmmoCraft,
            boolean hasUnexpendedOrdnance,
            float dToAssignedNow,
            float maxWepRange) {
        boolean holdTerminalCommit = isFiniteAmmoCraft
                && hasUnexpendedOrdnance
                && dToAssignedNow <= Math.max(760f, maxWepRange + 160f)
                && dToAssignedNow > Math.max(280f, maxWepRange * 0.48f);
        if (observance == VoidstrikeTargetObservance.HIGH) {
            fFlags.setFlag(AIFlags.MANEUVER_TARGET, DivisionCommanderAI.FLAG_TTL * 1.5f, wingTargetShip);
            fFlags.setFlag(AIFlags.CARRIER_FIGHTER_TARGET, DivisionCommanderAI.FLAG_TTL * 1.5f, wingTargetShip);
            if (holdTerminalCommit) {
                fFlags.setFlag(AIFlags.DO_NOT_BACK_OFF, DivisionCommanderAI.FLAG_TTL);
            } else {
                fFlags.unsetFlag(AIFlags.DO_NOT_BACK_OFF);
            }
            fighter.setShipTarget(wingTargetShip);
        } else if (observance == VoidstrikeTargetObservance.MEDIUM) {
            fFlags.setFlag(AIFlags.MANEUVER_TARGET, DivisionCommanderAI.FLAG_TTL, wingTargetShip);
            if (!holdTerminalCommit) {
                fFlags.unsetFlag(AIFlags.DO_NOT_BACK_OFF);
            }
            ShipAPI currTgt = fighter.getShipTarget();
            boolean hasCloseInterceptor = currTgt != null
                    && currTgt.isAlive()
                    && !currTgt.isHulk()
                    && currTgt != wingTargetShip
                    && DivisionUiWidgets.distance(fighter.getLocation(), currTgt.getLocation()) <= 680f;
            if (!hasCloseInterceptor) {
                fighter.setShipTarget(wingTargetShip);
            }
        } else {
            if (!holdTerminalCommit) {
                fFlags.unsetFlag(AIFlags.DO_NOT_BACK_OFF);
            }
            ShipAPI currTgt = fighter.getShipTarget();
            boolean hasOpportunityTarget = currTgt != null
                    && currTgt.isAlive()
                    && !currTgt.isHulk()
                    && DivisionUiWidgets.distance(fighter.getLocation(), currTgt.getLocation()) <= 1250f;
            if (!hasOpportunityTarget) {
                fFlags.setFlag(AIFlags.MANEUVER_TARGET, DivisionCommanderAI.FLAG_TTL, wingTargetShip);
            }
        }
    }

    /**
     * Spec 02 SC-INV-07 & SC-INV-08:
     *  - Wingmen (`!isWingLeader`) NEVER receive `MOVEMENT_DEST` or helm overrides; they flock natively off `wingLeader`.
     *  - Wing Leaders follow a 100%-speed **fly-through carrot** (`>= FLY_THROUGH_CARROT_LEAD_UNITS` ahead) along their
     *    assigned flanking dogleg (`ANVIL` / `PINCER` / `SPLIT_AXES`) or Width x Depth approach lane during transit.
     *  - Upon entering terminal engagement range (`dLeaderEnemy <= terminalReleaseRange`) or clearing a flank gate into
     *    attack range, `MOVEMENT_DEST` is completely cleared so `FighterAI` executes a full-speed Newtonian attack pass.
     * Returns true if the squadron is currently flying its outbound flanking dogleg leg prior to turning in.
     */
    private static boolean steerFighterAlongFlankingDoglegOrDirect(
            ShipAPI wingLeader,
            ShipAPI fighter,
            ShipwideAIFlags fFlags,
            int wIdx,
            int cIdx,
            ShipAPI focusEnemyShip,
            ShipAPI attackTarget,
            boolean isBomberWing,
            boolean isWingLeader,
            boolean hasOrdnance,
            boolean unguidedCraft,
            float dEnemy,
            float baseGateDist,
            float terminalStartRange,
            Vector2f outboundBomberCentroid,
            VoidstrikeAttackGeometry attackGeometry,
            int globalSqdnIdx,
            int totalDivWings,
            int effSqdnWidth,
            int effSqdnDepth,
            float wingFwdX,
            float wingFwdY,
            float legAngleOffsetDeg,
            float legFwdX,
            float legFwdY,
            float legRightX,
            float legRightY,
            float now) {
        String leaderIdKey = wingLeader.getId() != null ? wingLeader.getId() : ("L_" + globalSqdnIdx);
        String targetIdKey = attackTarget.getId() != null ? attackTarget.getId() : "TGT";
        float dLeaderEnemy = DivisionUiWidgets.distance(wingLeader.getLocation(), attackTarget.getLocation());

        // 1. Outbound Flanking Dogleg (ANVIL_CROSSFIRE +-85 deg, PINCER_ENVELOPMENT +-55 deg, SPLIT_AXES +-35 deg):
        if (Math.abs(legAngleOffsetDeg) > 5f && hasOrdnance && dLeaderEnemy <= 3400f) {
            int numAxes = (attackGeometry == VoidstrikeAttackGeometry.DIRECT_ASSAULT && totalDivWings >= 3) ? 3 : 2;
            int subWingSqdnIdx = globalSqdnIdx / numAxes;
            int subWingTotalSqdns = Math.max(1, (totalDivWings + numAxes - 1) / numAxes);
            int subWingCols = Math.max(1, Math.min(effSqdnWidth, subWingTotalSqdns));
            int subColIdx = subWingSqdnIdx % subWingCols;
            int subRankIdx = (subWingSqdnIdx / subWingCols) % Math.max(1, effSqdnDepth);

            float gateDist = baseGateDist + subRankIdx * 65f;
            float centeredCol = subColIdx - (subWingCols - 1) * 0.5f;
            Vector2f flankGate = new Vector2f(
                    attackTarget.getLocation().x - legFwdX * gateDist + legRightX * (centeredCol * 75f),
                    attackTarget.getLocation().y - legFwdY * gateDist + legRightY * (centeredCol * 75f));
            Vector2f activeGate = flankGate;
            if (Math.abs(legAngleOffsetDeg) >= 70f) {
                float dAlongPrimary = (attackTarget.getLocation().x - wingLeader.getLocation().x) * wingFwdX
                        + (attackTarget.getLocation().y - wingLeader.getLocation().y) * wingFwdY;
                if (dAlongPrimary > 500f) {
                    Vector2f outerElbow = new Vector2f(
                            attackTarget.getLocation().x - wingFwdX * 480f - legFwdX * gateDist + legRightX * (centeredCol * 75f),
                            attackTarget.getLocation().y - wingFwdY * 480f - legFwdY * gateDist + legRightY * (centeredCol * 75f));
                    if (DivisionUiWidgets.distance(wingLeader.getLocation(), outerElbow) > 220f) {
                        activeGate = outerElbow;
                    }
                }
            }
            Vector2f gateWaypoint = computeAntiAaEvasionWaypoint(wingLeader, attackTarget, activeGate, wIdx, 0, now);

            boolean leaderUnderAaFire = isFighterUnderAaFire(wingLeader);
            float toTgtX = attackTarget.getLocation().x - wingLeader.getLocation().x;
            float toTgtY = attackTarget.getLocation().y - wingLeader.getLocation().y;
            float curToTgtX = toTgtX / Math.max(1f, dLeaderEnemy);
            float curToTgtY = toTgtY / Math.max(1f, dLeaderEnemy);
            float cosLegAlign = curToTgtX * legFwdX + curToTgtY * legFwdY;
            float projAlongLeg = toTgtX * legFwdX + toTgtY * legFwdY;

            String prevLeaderClearedTgt = flankingGateClearedTargetByFighter.get(leaderIdKey);
            boolean rolledOverFromPriorTarget = (prevLeaderClearedTgt != null && !targetIdKey.equals(prevLeaderClearedTgt))
                    && (dLeaderEnemy <= Math.max(1150f, gateDist + 320f) || cosLegAlign >= 0.45f);
            boolean alreadyClearedGate = targetIdKey.equals(prevLeaderClearedTgt) || rolledOverFromPriorTarget;
            boolean alignedWithTerminalLeg = alreadyClearedGate
                    || (cosLegAlign >= 0.90f)
                    || (dLeaderEnemy <= Math.max(680f, baseGateDist + 60f) && cosLegAlign >= 0.72f)
                    || (projAlongLeg <= gateDist + 45f && cosLegAlign >= 0.65f)
                    || (leaderUnderAaFire && dLeaderEnemy <= Math.max(850f, baseGateDist + 230f))
                    || (DivisionUiWidgets.distance(wingLeader.getLocation(), flankGate) <= 195f)
                    || (DivisionUiWidgets.distance(wingLeader.getLocation(), activeGate) <= 195f)
                    || (DivisionUiWidgets.distance(wingLeader.getLocation(), gateWaypoint) <= 185f);
            if (alignedWithTerminalLeg) {
                flankingGateClearedTargetByFighter.put(leaderIdKey, targetIdKey);
            } else {
                if (isWingLeader) {
                    float gdx = gateWaypoint.x - fighter.getLocation().x;
                    float gdy = gateWaypoint.y - fighter.getLocation().y;
                    Vector2f doglegCarrot = projectFlyThroughCarrot(
                            fighter.getLocation(), gateWaypoint, gdx, gdy, FLY_THROUGH_CARROT_LEAD_UNITS);
                    fFlags.setFlag(AIFlags.MOVEMENT_DEST, DivisionCommanderAI.FLAG_TTL, doglegCarrot);
                    steerFighterTowardPoint60Hz(fighter, doglegCarrot, true);
                } else {
                    fFlags.unsetFlag(AIFlags.MOVEMENT_DEST);
                }
                if (unguidedCraft && dLeaderEnemy > Math.max(950f, baseGateDist + 250f)) {
                    fighter.blockCommandForOneFrame(ShipCommand.FIRE);
                }
                return true;
            }
        }

        // 2. Non-leader wingmen NEVER receive transit MOVEMENT_DEST; they flock natively off wingLeader.
        if (!isWingLeader) {
            fFlags.unsetFlag(AIFlags.MOVEMENT_DEST);
            return false;
        }

        // 3. Approach & Firing Envelope Release (SC-INV-08):
        //    Once within terminalReleaseRange of the enemy hull, clear transit MOVEMENT_DEST completely so FighterAI
        //    slashes in at 100% max speed without any static park-point deceleration!
        float terminalReleaseRange = Math.max(1050f, terminalStartRange + 140f);
        if (dLeaderEnemy <= terminalReleaseRange) {
            // Still skirt around any non-target AA ship physically blocking the corridor outside 620u
            if (dLeaderEnemy > 620f) {
                Vector2f throughTargetPt = new Vector2f(
                        attackTarget.getLocation().x + legFwdX * 420f,
                        attackTarget.getLocation().y + legFwdY * 420f);
                Vector2f evasivePt = computeAntiAaEvasionWaypoint(fighter, attackTarget, throughTargetPt, wIdx, 0, now);
                if (DivisionUiWidgets.distance(evasivePt, throughTargetPt) >= 45f) {
                    Vector2f skirtCarrot = projectFlyThroughCarrot(
                            fighter.getLocation(), evasivePt, legFwdX, legFwdY, FLY_THROUGH_CARROT_LEAD_UNITS);
                    fFlags.setFlag(AIFlags.MOVEMENT_DEST, DivisionCommanderAI.FLAG_TTL, skirtCarrot);
                    steerFighterTowardPoint60Hz(fighter, skirtCarrot, true);
                    return false;
                }
            }
            fFlags.unsetFlag(AIFlags.MOVEMENT_DEST);
            return false;
        }

        // 4. Deep Outbound Transit in Width x Depth Formation (dLeaderEnemy > terminalReleaseRange):
        //    - Width spreads columns laterally (colIdx) so squadrons cross enemy PD simultaneously.
        //    - Depth screens fighters as a 100%-speed sweeping vanguard ~300u ahead of outbound bombers in deep void
        //      (dLeaderEnemy > 1550u), releasing straight in at 100% speed well before enemy weapon range!
        int activeCols = Math.max(1, Math.min(effSqdnWidth, totalDivWings));
        int colIdx = globalSqdnIdx % activeCols;
        float centeredCol = colIdx - (activeCols - 1) * 0.5f;
        float laneLateralOffset = centeredCol * 115f;

        Vector2f rawCorridorAim;
        if (!isBomberWing && outboundBomberCentroid != null && dLeaderEnemy > 1550f) {
            float bToTgtX = attackTarget.getLocation().x - outboundBomberCentroid.x;
            float bToTgtY = attackTarget.getLocation().y - outboundBomberCentroid.y;
            float bToTgtDist = (float) Math.sqrt(bToTgtX * bToTgtX + bToTgtY * bToTgtY);
            float fToTgtDist = dLeaderEnemy;
            if (bToTgtDist - fToTgtDist > 360f && bToTgtDist > 1f) {
                float sweepLat = CombatPhysicsProfile.fastSinDeg((now * 1.10f + globalSqdnIdx * 1.57f) * RAD_TO_DEG) * 280f + laneLateralOffset;
                rawCorridorAim = new Vector2f(
                        outboundBomberCentroid.x + legFwdX * 320f + legRightX * sweepLat,
                        outboundBomberCentroid.y + legFwdY * 320f + legRightY * sweepLat);
            } else {
                rawCorridorAim = new Vector2f(
                        attackTarget.getLocation().x + legFwdX * 420f + legRightX * laneLateralOffset,
                        attackTarget.getLocation().y + legFwdY * 420f + legRightY * laneLateralOffset);
            }
        } else {
            rawCorridorAim = new Vector2f(
                    attackTarget.getLocation().x + legFwdX * 420f + legRightX * laneLateralOffset,
                    attackTarget.getLocation().y + legFwdY * 420f + legRightY * laneLateralOffset);
        }

        Vector2f aaSafeAim = computeAntiAaEvasionWaypoint(fighter, attackTarget, rawCorridorAim, wIdx, 0, now);
        Vector2f transitCarrot = projectFlyThroughCarrot(
                fighter.getLocation(), aaSafeAim, legFwdX, legFwdY, FLY_THROUGH_CARROT_LEAD_UNITS);
        fFlags.setFlag(AIFlags.MOVEMENT_DEST, DivisionCommanderAI.FLAG_TTL, transitCarrot);
        steerFighterTowardPoint60Hz(fighter, transitCarrot, true);
        return false;
    }

    private static boolean isFighterUnderAaFire(ShipAPI fighter) {
        return fighter.getHullLevel() < 0.92f
                || (fighter.getFluxTracker() != null && fighter.getFluxTracker().getFluxLevel() >= 0.08f);
    }

    // =========================================================================
    // Advanced Strike Craft Gunnery (Attack Geometry, Firing Sectors & AoA)
    // =========================================================================

    /**
     * Three-tier hierarchical firing sector assignment for an individual ordnance-bearing strike craft:
     *  1. Voidstrike Level: Total saturation footprint width across the target ship's silhouette & evasion path,
     *     partitioned across participating divisions (`divisionSectorCenter`, `divisionSectorWidth`).
     *  2. Squadron Level: Sub-sector assigned to the craft's squadron (`squadronSectorCenter`, `squadronSectorWidth`).
     *  3. Craft Level: Individual firing lane offset (`craftLateralOffset`, `craftDepthOffset`) and ballistic lead point.
     */
    public static class FiringSectorAssignment {
        public float voidstrikeSpanWidth;
        public float divisionSectorCenter;
        public float divisionSectorWidth;
        public float squadronSectorCenter;
        public float squadronSectorWidth;
        public float craftLateralOffset;
        public float craftDepthOffset;
        public final Vector2f worldSectorPoint = new Vector2f();
        public final Vector2f worldAimPoint = new Vector2f();
    }

    /**
     * Returns true if {@code fighter} carries unguided or low-turn-rate strike munitions (torpedoes,
     * rockets, bombs, or non-beam ballistic/energy strike weapons) that require nose-on AoA alignment.
     */
    public static ShipAPI findCapInterceptTarget(
            ShipAPI escortAnchor,
            ShipAPI carrier,
            ShipAPI focusEnemyShip) {
        if (escortAnchor == null || carrier == null) return null;
        int myOwner = carrier.getOwner();
        int observerSide = myOwner == 0 ? 0 : 1;
        CombatEngineAPI activeEngine = (lastVoidstrikeUpdateEngine != null)
                ? lastVoidstrikeUpdateEngine
                : Global.getCombatEngine();
        float fRangeScale = CombatPhysicsProfile.getFighterRangeScale(activeEngine);
        float wRangeScale = CombatPhysicsProfile.getWeaponRangeScale(activeEngine);
        float fSpdCeil = CombatPhysicsProfile.getFighterPackageSpeedCeiling(activeEngine);
        boolean scaledAirEnvironment = fRangeScale > 1.25f || wRangeScale > 1.25f || fSpdCeil > 360f;

        float capRadiusAroundProtected = 1250f;
        float capRadiusAroundCarrier = 1100f;
        if (scaledAirEnvironment) {
            // Outer Air Battle intercept envelope: meet 500-680 su/s bombers BEFORE their 2,500-3,500u torpedo release!
            float dynamicOuter = Math.max(1250f * wRangeScale, 950f * wRangeScale + fSpdCeil * 4.5f);
            float maxCarrierReach = 4000f * fRangeScale;
            if (carrier.getAllWings() != null) {
                float bestWingR = 0f;
                for (com.fs.starfarer.api.combat.FighterWingAPI cw : carrier.getAllWings()) {
                    if (cw != null && cw.getRange() > bestWingR) bestWingR = cw.getRange();
                }
                if (bestWingR > 800f) maxCarrierReach = bestWingR;
            }
            capRadiusAroundProtected = Math.min(maxCarrierReach * 0.88f, dynamicOuter);
            capRadiusAroundCarrier = Math.min(maxCarrierReach * 0.82f, dynamicOuter * 0.90f);
        }

        // 1. Prioritize enemy bombers/fighters inside the CAP umbrella around the protected division or carrier
        //    (weighting inbound closing velocity so high-speed strike packages are intercepted head-on downrange!)
        ShipAPI bestFighterThreat = null;
        float bestFighterScore = -1f;
        Vector2f protLoc = escortAnchor.getLocation();
        for (ShipAPI f : cachedAliveFighters) {
            if (f == null || !f.isAlive() || f.isHulk() || f.getOwner() == myOwner) continue;
            if (!OtcAI.isShipVisibleToSide(activeEngine, observerSide, f)) continue;
            Vector2f fLoc = f.getLocation();
            if (fLoc == null) continue;
            float dProt = DivisionUiWidgets.distance(fLoc, protLoc);
            float dCar = DivisionUiWidgets.distance(fLoc, carrier.getLocation());
            if (dProt > capRadiusAroundProtected && dCar > capRadiusAroundCarrier) continue;
            boolean isBomber = f.getWing() != null
                    && ((f.getWing().getSpec() != null && f.getWing().getSpec().isBomber())
                    || f.getWing().getRole() == com.fs.starfarer.api.loading.WingRole.BOMBER);
            float closingBonus = 0f;
            if (scaledAirEnvironment && protLoc != null && f.getVelocity() != null && dProt > 20f) {
                float ux = (protLoc.x - fLoc.x) / dProt;
                float uy = (protLoc.y - fLoc.y) / dProt;
                float vClose = f.getVelocity().x * ux + f.getVelocity().y * uy;
                if (vClose > 60f) {
                    closingBonus = Math.min(2400f, vClose * 2.5f);
                }
            }
            float score = (isBomber ? 3000f : 1200f) + closingBonus - Math.min(dProt, dCar) * 0.65f;
            if (score > bestFighterScore) {
                bestFighterScore = score;
                bestFighterThreat = f;
            }
        }
        if (bestFighterThreat != null) {
            return bestFighterThreat;
        }

        // 2. Otherwise intercept focusEnemyShip or any visible enemy combat hull inside the CAP defense perimeter
        if (focusEnemyShip != null && focusEnemyShip.isAlive() && !focusEnemyShip.isHulk()
                && OtcAI.isShipVisibleToSide(activeEngine, observerSide, focusEnemyShip)) {
            float dProt = DivisionUiWidgets.distance(focusEnemyShip.getLocation(), escortAnchor.getLocation());
            float dCar = DivisionUiWidgets.distance(focusEnemyShip.getLocation(), carrier.getLocation());
            if (dProt <= capRadiusAroundProtected || dCar <= capRadiusAroundCarrier) {
                return focusEnemyShip;
            }
        }
        ShipAPI bestCloseShip = null;
        float bestCloseDist = Float.MAX_VALUE;
        List<ShipAPI> visibleCapEnemies = collectVisibleEnemyCombatShipsForSide(activeEngine, observerSide);
        for (int i = 0, n = visibleCapEnemies.size(); i < n; i++) {
            ShipAPI es = visibleCapEnemies.get(i);
            if (es == null || es.getLocation() == null) continue;
            float dProt = DivisionUiWidgets.distance(es.getLocation(), escortAnchor.getLocation());
            float dCar = DivisionUiWidgets.distance(es.getLocation(), carrier.getLocation());
            if (dProt <= capRadiusAroundProtected || dCar <= capRadiusAroundCarrier) {
                float dMin = Math.min(dProt, dCar);
                if (dMin < bestCloseDist) {
                    bestCloseDist = dMin;
                    bestCloseShip = es;
                }
            }
        }
        return bestCloseShip;
    }

    private static boolean isStandoffGunshipOrCorvette(com.fs.starfarer.api.combat.FighterWingAPI wing, ShipAPI fighter) {
        if (wing != null && wing.getSpec() != null) {
            com.fs.starfarer.api.loading.FighterWingSpecAPI spec = wing.getSpec();
            if (spec.getTags() != null && spec.getTags().contains("attack_at_an_angle")) {
                return true;
            }
            String roleDesc = spec.getRoleDesc();
            if (roleDesc != null) {
                String lower = roleDesc.toLowerCase(Locale.ROOT);
                if (lower.contains("gunship") || lower.contains("corvette")
                        || lower.contains("artillery") || lower.contains("platform")) {
                    return true;
                }
            }
        }
        return false;
    }

    public static boolean hasUnguidedStrikeMunitions(ShipAPI fighter) {
        if (fighter == null) return false;
        List<WeaponAPI> weapons = fighter.getAllWeapons();
        if (weapons != null && !weapons.isEmpty()) {
            for (WeaponAPI w : weapons) {
                if (w == null || w.isDecorative() || w.isPermanentlyDisabled()) continue;
                WeaponType wt = w.getType();
                if (wt == WeaponType.LAUNCH_BAY || wt == WeaponType.SYSTEM || wt == WeaponType.STATION_MODULE) {
                    continue;
                }
                if (wt == WeaponType.MISSILE) {
                    String wId = (w.getSpec() != null && w.getSpec().getWeaponId() != null)
                            ? w.getSpec().getWeaponId().toLowerCase(Locale.ROOT)
                            : (w.getId() != null ? w.getId().toLowerCase(Locale.ROOT) : "");
                    boolean knownGuided = wId.contains("atropos") || wId.contains("sabot")
                            || wId.contains("harpoon") || wId.contains("swarmer")
                            || wId.contains("salamander") || wId.contains("gorgon")
                            || wId.contains("gazer") || wId.contains("pilum")
                            || wId.contains("locust") || wId.contains("breach")
                            || wId.contains("heatseeker") || wId.contains("squall")
                            || wId.contains("dragon") || wId.contains("hydra");
                    if (knownGuided) {
                        continue;
                    }
                    if (w.getSpec() != null && w.getSpec().getProjectileSpec() instanceof MissileSpecAPI) {
                        MissileSpecAPI ms = (MissileSpecAPI) w.getSpec().getProjectileSpec();
                        if (ms.getHullSpec() != null && ms.getHullSpec().getEngineSpec() != null) {
                            float maxTurn = ms.getHullSpec().getEngineSpec().getMaxTurnRate();
                            if (maxTurn <= 55f) {
                                return true;
                            }
                        } else {
                            return true;
                        }
                    } else {
                        return true;
                    }
                } else if ((wt == WeaponType.BALLISTIC || wt == WeaponType.ENERGY) && !w.isBeam()) {
                    // Only treat explicit unguided strike/bomb ordnance as unguided craft — never standard fighter
                    // pulse lasers, machine guns, or railguns (which fire cleanly over friendly ships).
                    boolean isBombOrRocketHint = w.getSpec() != null && w.getSpec().getAIHints() != null
                            && w.getSpec().getAIHints().contains(AIHints.BOMB);
                    if (isBombOrRocketHint) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /**
     * Returns true iff {@code w} is a non-regenerating, finite-ammo anti-ship strike weapon (torpedo, bomb, or
     * non-regenerating rocket pod) that must return to a carrier deck to reload once expended.
     * Excludes in-flight regenerating magazines ({@code getAmmoPerSecond() > 0}, e.g. beam capacitors / swarmer SRMs)
     * and secondary point-defense / anti-fighter guns so sustained escort fighters and mechs are never misclassified
     * as unexpended torpedo bombers holding a Voidstrike open!
     */
    public static boolean isNonRegeneratingFiniteStrikeWeapon(WeaponAPI w) {
        if (w == null || w.isDecorative() || w.isPermanentlyDisabled()) return false;
        boolean finitePool = w.usesAmmo() || (w.getMaxAmmo() > 0 && w.getMaxAmmo() < Integer.MAX_VALUE);
        if (!finitePool) return false;
        if (w.getAmmoPerSecond() > 0f) return false;
        if (w.getSpec() != null && w.getSpec().getAmmoPerSecond() > 0f) return false;
        if (w.getSpec() != null && w.getSpec().getAIHints() != null) {
            java.util.EnumSet<AIHints> hints = w.getSpec().getAIHints();
            boolean isExplicitStrike = hints.contains(AIHints.STRIKE);
            if (hints.contains(AIHints.PD_ONLY) || (hints.contains(AIHints.ANTI_FTR) && !isExplicitStrike)) {
                return false;
            }
            if (hints.contains(AIHints.PD) && w.getType() != WeaponType.MISSILE && !isExplicitStrike) {
                return false;
            }
        }
        return true;
    }

    /**
     * Returns true if {@code fighter} carries any non-regenerating finite-ammo strike weapon (torpedo, bomb, or rocket)
     * that requires returning to a carrier deck to rearm.
     */
    public static boolean hasFiniteAmmoStrikeWeapons(ShipAPI fighter) {
        if (fighter == null || fighter.getAllWeapons() == null) return false;
        for (WeaponAPI w : fighter.getAllWeapons()) {
            if (isNonRegeneratingFiniteStrikeWeapon(w)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Computes the fraction [0..1] of primary non-regenerating strike ammo remaining on {@code fighter}, ignoring
     * {@code wing.isReturning}. Regenerating weapons ({@code ammoPerSec > 0}) and PD/anti-fighter secondaries are
     * ignored so an escort mech's beam capacitor or flare launcher never masks an expended torpedo bay!
     */
    public static float computeStrikeOrdnanceFraction(ShipAPI fighter) {
        if (fighter == null || !fighter.isAlive() || fighter.isHulk()) return 0f;
        List<WeaponAPI> weapons = fighter.getAllWeapons();
        if (weapons == null || weapons.isEmpty()) return 1f;
        int missileStrikeCurr = 0;
        int missileStrikeMax = 0;
        int primaryAmmoCurr = 0;
        int primaryAmmoMax = 0;
        for (WeaponAPI w : weapons) {
            if (!isNonRegeneratingFiniteStrikeWeapon(w)) continue;
            int maxA = Math.max(1, (w.getMaxAmmo() > 0 && w.getMaxAmmo() < Integer.MAX_VALUE) ? w.getMaxAmmo() : Math.max(1, w.getAmmo()));
            int curA = Math.max(0, Math.min(maxA, w.getAmmo()));
            boolean isMissileOrStrike = w.getType() == WeaponType.MISSILE
                    || (w.getSpec() != null && w.getSpec().getAIHints() != null && w.getSpec().getAIHints().contains(AIHints.STRIKE));
            if (isMissileOrStrike) {
                missileStrikeCurr += curA;
                missileStrikeMax += maxA;
            }
            primaryAmmoCurr += curA;
            primaryAmmoMax += maxA;
        }
        if (missileStrikeMax > 0) {
            return (float) missileStrikeCurr / (float) missileStrikeMax;
        }
        if (primaryAmmoMax > 0) {
            return (float) primaryAmmoCurr / (float) primaryAmmoMax;
        }
        return 1f;
    }

    /**
     * Returns true if {@code fighter} still has unexpended strike ammo on its racks (checked directly on weapons,
     * independent of whether vanilla {@code wing.isReturning(fighter)} was triggered prematurely).
     */
    public static boolean hasUnexpendedStrikeOrdnance(ShipAPI fighter, boolean isBomberWing) {
        if (fighter == null || !fighter.isAlive() || fighter.isHulk()) return false;
        return computeStrikeOrdnanceFraction(fighter) > 0f;
    }

    /**
     * Returns true while {@code fighter} is not returning to its carrier and still has strike ammo remaining
     * in at least one ammo-using strike weapon (or carries unlimited-ammo strike weapons).
     */
    public static boolean hasStrikeOrdnanceRemaining(ShipAPI fighter, boolean isBomberWing) {
        if (fighter == null || !fighter.isAlive() || fighter.isHulk()) return false;
        if (fighter.getWing() != null && fighter.getWing().isReturning(fighter)) return false;
        return hasUnexpendedStrikeOrdnance(fighter, isBomberWing);
    }

    /**
     * Cancels a premature vanilla return order on an armed strike craft (e.g. triggered by vanilla's
     * {@code FighterWing.fighterNeedsRefit} when a bomber takes 1% hull scratch while its carrier is out of gun range,
     * or by a prior pullback flag), clearing both {@code wing.stopReturning(fighter)} and {@code FighterAI.returnData}.
     */
    public static void cancelPrematureFighterReturn(com.fs.starfarer.api.combat.FighterWingAPI wing, ShipAPI fighter) {
        if (wing == null || fighter == null) return;
        try {
            wing.stopReturning(fighter);
        } catch (Throwable ignored) {
        }
        ShipAIPlugin ai = fighter.getShipAI();
        if (ai == null) return;
        if (!fighterAiReturnDataSetterResolved) {
            fighterAiReturnDataSetterResolved = true;
            try {
                Class<?> aiClass = ai.getClass();
                Class<?> retType = com.fs.starfarer.api.combat.FighterWingAPI.ReturningFighter.class;
                MethodHandles.Lookup lookup = MethodHandles.privateLookupIn(aiClass, MethodHandles.lookup());
                fighterAiReturnDataSetter = lookup.findSetter(aiClass, "returnData", retType);
            } catch (Throwable ignored) {
                fighterAiReturnDataSetter = null;
            }
        }
        if (fighterAiReturnDataSetter != null) {
            try {
                fighterAiReturnDataSetter.invoke(ai, (Object) null);
                ai.cancelCurrentManeuver();
            } catch (Throwable ignored) {
            }
        }
    }

    /**
     * Dynamically boosts {@code carrier}'s {@code FighterWingRange} stat during active Voidstrikes so strike craft
     * can execute Maximum-Range Strikes across the entire map without vanilla {@code FighterAI.isTooFar} forcing pullback.
     */
    public static void updateCarrierMaxRangeStrikeStat(
            ShipAPI carrier,
            ShipAPI focusEnemyShip,
            DivisionState div,
            boolean activeVoidstrike,
            boolean emergencyPullback) {
        updateCarrierMaxRangeStrikeStat(carrier, focusEnemyShip, null, div, activeVoidstrike, emergencyPullback);
    }

    public static void updateCarrierMaxRangeStrikeStat(
            ShipAPI carrier,
            ShipAPI focusEnemyShip,
            Vector2f fallbackSearchWaypoint,
            DivisionState div,
            boolean activeVoidstrike,
            boolean emergencyPullback) {
        if (carrier == null || carrier.getMutableStats() == null || carrier.getMutableStats().getFighterWingRange() == null) {
            return;
        }
        boolean hasShipTarget = focusEnemyShip != null && focusEnemyShip.isAlive();
        boolean hasSearchWaypoint = fallbackSearchWaypoint != null;
        if (!activeVoidstrike
                || emergencyPullback
                || (!hasShipTarget && !hasSearchWaypoint)
                || isCarrierFighterRangeZeroedByHullmod(carrier)
                || !analyzeCarrierBayComposition(carrier).hasOffensiveCapableWings()) {
            carrier.getMutableStats().getFighterWingRange().unmodify(VOIDSTRIKE_MAX_RANGE_STAT_ID);
            return;
        }
        float maxDist = hasShipTarget
                ? DivisionUiWidgets.distance(carrier.getLocation(), focusEnemyShip.getLocation())
                : DivisionUiWidgets.distance(carrier.getLocation(), fallbackSearchWaypoint);
        if (hasShipTarget && hasSearchWaypoint) {
            maxDist = Math.max(maxDist, DivisionUiWidgets.distance(carrier.getLocation(), fallbackSearchWaypoint));
        }
        DivisionState scTargetEnemyDiv = div != null ? div.getEffectiveStrikeCraftTargetEnemyDivision() : null;
        if (scTargetEnemyDiv != null && scTargetEnemyDiv.members != null) {
            for (ShipAPI em : scTargetEnemyDiv.members) {
                if (em != null && em.isAlive() && !em.isHulk() && em.getLocation() != null) {
                    float d = DivisionUiWidgets.distance(carrier.getLocation(), em.getLocation());
                    if (d > maxDist) maxDist = d;
                }
            }
        }
        if (carrier.getAllWings() != null) {
            for (FighterWingAPI w : carrier.getAllWings()) {
                if (w == null || w.getWingMembers() == null) continue;
                for (ShipAPI wf : w.getWingMembers()) {
                    if (wf != null && wf.isAlive() && wf.getLocation() != null) {
                        float df = DivisionUiWidgets.distance(carrier.getLocation(), wf.getLocation());
                        if (df > maxDist) maxDist = df;
                    }
                }
            }
        }
        CombatEngineAPI activeEng = (lastVoidstrikeUpdateEngine != null)
                ? lastVoidstrikeUpdateEngine
                : Global.getCombatEngine();
        float mapSpanFloor = (activeEng != null && activeEng.getMapHeight() > 1000f)
                ? (activeEng.getMapHeight() * 0.95f)
                : 2500f;
        float requiredBonus = Math.max(Math.max(2500f, mapSpanFloor), maxDist + 4000f);
        carrier.getMutableStats().getFighterWingRange().modifyFlat(VOIDSTRIKE_MAX_RANGE_STAT_ID, requiredBonus);
    }

    /**
     * Returns true ONLY when the carrier, division leader, or OTC faces a genuine emergency requiring immediate
     * Voidstrike pullback before bombers expend their ordnance:
     *  1. Carrier is overloaded, or at critical flux (>= 82%) / critical hull (< 32%) under close enemy threat.
     *  2. Carrier division is being overrun in close quarters (localEnemyStrength >= 18, localForceRatio < 0.50,
     *     and avgFlux >= 58% or avgHull < 52%).
     *  3. Division is executing an emergency HAUL_OUT_TO_VENT extraction under heavy incoming fire (> 35 firepower,
     *     avgFlux >= 72%), or fleet-wide FIGHTING_RETIREMENT under local enemy fire.
     *  4. All enemy targets are destroyed and no fallback enemy ship exists.
     */
    public static boolean isVoidstrikeEmergencyPullbackRequired(
            ShipAPI carrier,
            DivisionState div,
            BattleGroupState myGroup,
            ShipAPI focusEnemyShip) {
        if (carrier != null && carrier.isAlive() && !carrier.isHulk()) {
            boolean carrierOverloaded = carrier.getFluxTracker() != null && carrier.getFluxTracker().isOverloaded();
            boolean enemyCloseToCarrier = (div != null && div.localEnemyStrength >= 16f)
                    || (focusEnemyShip != null && DivisionUiWidgets.distance(carrier.getLocation(), focusEnemyShip.getLocation()) <= 950f);
            if (carrierOverloaded && enemyCloseToCarrier) {
                return true;
            }
            if (enemyCloseToCarrier && carrier.getFluxLevel() >= 0.85f) {
                return true;
            }
        }
        if (div != null) {
            boolean divisionOverrunInCqb = div.localEnemyStrength >= 24f
                    && div.localForceRatio < 0.42f
                    && div.avgFluxLevel >= 0.82f;
            boolean emergencyVentUnderFire = div.currentIntent == DivisionIntentType.HAUL_OUT_TO_VENT
                    && div.incomingInRangeFirepower > 80f
                    && div.avgFluxLevel >= 0.86f;
            boolean emergencyFightingRetirement = myGroup != null
                    && myGroup.currentPhase == BattlePhase.FIGHTING_RETIREMENT
                    && div.localEnemyStrength >= 16f
                    && div.avgFluxLevel >= 0.78f;
            if (divisionOverrunInCqb || emergencyVentUnderFire || emergencyFightingRetirement) {
                return true;
            }
        }
        return false;
    }

    /**
     * Returns true if {@code div} currently has any airborne strike craft carrying unexpended strike ordnance.
     */
    public static boolean hasArmedStrikeCraftAirborne(DivisionState div) {
        if (div == null) return false;
        for (ShipAPI m : div.getAliveMembers()) {
            if (!isCarrierUnderDivisionFighterControl(m)) continue;
            if (m == null || m.getAllWings() == null) continue;
            for (com.fs.starfarer.api.combat.FighterWingAPI w : m.getAllWings()) {
                if (w == null || w.getWingMembers() == null || isSupportEscortOnlyWing(m, w)) continue;
                boolean isBomber = (w.getSpec() != null && w.getSpec().isBomber())
                        || w.getRole() == com.fs.starfarer.api.loading.WingRole.BOMBER;
                for (ShipAPI f : w.getWingMembers()) {
                    if (f == null || !f.isAlive() || f.isHulk() || f.isLanding()) continue;
                    if (hasUnexpendedStrikeOrdnance(f, isBomber)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /**
     * Returns true if {@code div} has armed strike craft (with unexpended ordnance) already committed > 460u downrange
     * from their parent carrier.
     */
    public static boolean hasArmedStrikeCraftCommittedDownrange(DivisionState div) {
        if (div == null) return false;
        for (ShipAPI m : div.getAliveMembers()) {
            if (!isCarrierUnderDivisionFighterControl(m)) continue;
            if (m == null || m.getAllWings() == null) continue;
            for (com.fs.starfarer.api.combat.FighterWingAPI w : m.getAllWings()) {
                if (w == null || w.getWingMembers() == null || isSupportEscortOnlyWing(m, w)) continue;
                boolean isBomber = (w.getSpec() != null && w.getSpec().isBomber())
                        || w.getRole() == com.fs.starfarer.api.loading.WingRole.BOMBER;
                for (ShipAPI f : w.getWingMembers()) {
                    if (f == null || !f.isAlive() || f.isHulk() || f.isLanding()) continue;
                    if ((isBomber || hasFiniteAmmoStrikeWeapons(f))
                            && hasUnexpendedStrikeOrdnance(f, isBomber)
                            && DivisionUiWidgets.distance(f.getLocation(), m.getLocation()) >= 460f) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /**
     * Estimates the primary strike weapon release range of {@code fighter} (clamped to [220, 1400] u).
     */
    public static float computePrimaryStrikeWeaponRange(ShipAPI fighter) {
        if (fighter == null || fighter.getAllWeapons() == null || fighter.getAllWeapons().isEmpty()) {
            return 500f;
        }
        float missileRangeSum = 0f;
        int missileCount = 0;
        float gunRangeSum = 0f;
        int gunCount = 0;
        for (WeaponAPI w : fighter.getAllWeapons()) {
            if (w == null || w.isDecorative() || w.isPermanentlyDisabled()) continue;
            float rng = w.getRange();
            if (rng <= 10f) continue;
            if (w.getType() == WeaponType.MISSILE || w.usesAmmo()) {
                missileRangeSum += rng;
                missileCount++;
            } else if (w.getType() == WeaponType.BALLISTIC || w.getType() == WeaponType.ENERGY) {
                gunRangeSum += rng;
                gunCount++;
            }
        }
        float avg = (missileCount > 0)
                ? (missileRangeSum / missileCount)
                : ((gunCount > 0) ? (gunRangeSum / gunCount) : 500f);
        float ordScale = Math.max(CombatPhysicsProfile.getMissileRangeScale(null), CombatPhysicsProfile.getWeaponRangeScale(null));
        return Math.max(220f, Math.min(1400f * ordScale, avg));
    }

    /**
     * Computes the Maximum Average Effective Massed Strike Package profile for {@code div} (or a multi-division
     * strike cluster) upon execution against {@code focusEnemyShip}, and derives the package-driven approach and
     * strike-pass timeouts from the package's mass-weighted effective speed, bomber speed, weapon release range,
     * transit distance, and doctrinal attack geometry.
     */
    public static MassedStrikePackageProfile computeMassedStrikePackageProfile(
            DivisionState div,
            ShipAPI focusEnemyShip) {
        MassedStrikePackageProfile profile = new MassedStrikePackageProfile();
        if (div == null) return profile;
        List<ShipAPI> carriers = div.getAliveMembers();
        if (carriers == null || carriers.isEmpty()) return profile;

        float totalMass = 0f;
        float weightedSpeedSum = 0f;
        float weightedRangeSum = 0f;
        float bomberMassSum = 0f;
        float bomberWeightedSpeedSum = 0f;
        float slowestBomberSpd = Float.MAX_VALUE;
        int armedBomberCount = 0;
        int sqdnCount = 0;
        int craftCount = 0;

        for (ShipAPI carrier : carriers) {
            if (!isCarrierUnderDivisionFighterControl(carrier)) continue;
            if (carrier == null || carrier.getAllWings() == null) continue;
            for (com.fs.starfarer.api.combat.FighterWingAPI w : carrier.getAllWings()) {
                if (w == null || w.getWingMembers() == null || w.getWingMembers().isEmpty()) continue;
                if (isSupportEscortOnlyWing(carrier, w)) continue;
                if (!isStrikeSortieOrdered(div, w)) continue;
                boolean isBomber = (w.getSpec() != null && w.getSpec().isBomber())
                        || w.getRole() == com.fs.starfarer.api.loading.WingRole.BOMBER;
                sqdnCount++;
                for (ShipAPI f : w.getWingMembers()) {
                    if (f == null || !f.isAlive() || f.isHulk()) continue;
                    craftCount++;
                    boolean isAmmoCraft = isBomber || hasFiniteAmmoStrikeWeapons(f);
                    float ordFrac = computeStrikeOrdnanceFraction(f);
                    float hullFactor = 0.5f + 0.5f * Math.max(0.2f, f.getHullLevel());
                    float craftMass;
                    if (isAmmoCraft) {
                        if (ordFrac <= 0f) continue;
                        craftMass = 2.5f * ordFrac * hullFactor;
                        armedBomberCount++;
                        float bSpd = Math.max(85f, f.getMaxSpeed());
                        bomberMassSum += craftMass;
                        bomberWeightedSpeedSum += craftMass * bSpd;
                        if (bSpd < slowestBomberSpd) slowestBomberSpd = bSpd;
                    } else {
                        craftMass = 1.0f * hullFactor;
                    }
                    float fSpd = Math.max(85f, f.getMaxSpeed());
                    float fRng = computePrimaryStrikeWeaponRange(f);
                    totalMass += craftMass;
                    weightedSpeedSum += craftMass * fSpd;
                    weightedRangeSum += craftMass * fRng;
                }
            }
        }

        profile.maxEffectivePackageMass = totalMass;
        profile.currentArmedPackageMass = totalMass;
        profile.initialArmedBomberCount = armedBomberCount;
        profile.currentArmedBomberCount = armedBomberCount;
        profile.committedSquadronCount = sqdnCount;
        profile.committedCraftCount = craftCount;

        float pkgAvgSpeed = (totalMass > 0f) ? (weightedSpeedSum / totalMass) : 180f;
        float bomberAvgSpeed = (bomberMassSum > 0f) ? (bomberWeightedSpeedSum / bomberMassSum) : pkgAvgSpeed;
        float effSpeed = (bomberMassSum > 0f)
                ? (0.70f * bomberAvgSpeed + 0.30f * pkgAvgSpeed)
                : pkgAvgSpeed;
        float speedCeiling = Math.max(320f, Math.min(950f, effSpeed * 1.05f));
        profile.effectivePackageSpeed = Math.max(85f, Math.min(speedCeiling, effSpeed));
        profile.slowestBomberSpeed = (slowestBomberSpd < Float.MAX_VALUE)
                ? Math.max(80f, slowestBomberSpd)
                : profile.effectivePackageSpeed;
        profile.packageAvgReleaseRange = (totalMass > 0f) ? (weightedRangeSum / totalMass) : 520f;

        Vector2f origin = (div.centroid != null && (div.centroid.x != 0f || div.centroid.y != 0f))
                ? div.centroid
                : (carriers.get(0).getLocation() != null ? carriers.get(0).getLocation() : new Vector2f());
        DivisionState scTargetEnemyDiv = div.getEffectiveStrikeCraftTargetEnemyDivision();
        Vector2f targetLoc = (focusEnemyShip != null && focusEnemyShip.getLocation() != null)
                ? focusEnemyShip.getLocation()
                : ((scTargetEnemyDiv != null) ? scTargetEnemyDiv.centroid : origin);
        float execDist = DivisionUiWidgets.distance(origin, targetLoc);
        profile.executionDistanceToTarget = execDist;

        VoidstrikeAttackGeometry geom = div.voidstrikeAttackGeometry != null
                ? div.voidstrikeAttackGeometry
                : VoidstrikeAttackGeometry.DIRECT_ASSAULT;
        float geomExtra = (geom == VoidstrikeAttackGeometry.ANVIL_CROSSFIRE)
                ? 1250f
                : ((geom == VoidstrikeAttackGeometry.PINCER_ENVELOPMENT) ? 750f : 220f);
        int[] comp = computeCompromiseStrikeWidthAndDepth(
                Math.max(1, sqdnCount),
                Math.max(1, div.voidstrikeSquadronWidth),
                Math.max(1, div.voidstrikeSquadronDepth));
        float rankDepthSpan = Math.max(0, comp[1] - 1) * 120f;
        float splitExtra = (div.voidstrikeSplitMode == VoidstrikeSplitMode.SPLIT_TARGETS) ? 420f
                : ((div.voidstrikeSplitMode == VoidstrikeSplitMode.SPLIT_AXES) ? 240f : 0f);
        profile.packageRouteDistance = Math.max(0f, execDist - profile.packageAvgReleaseRange * 0.5f)
                + geomExtra + rankDepthSpan + splitExtra;

        float targetAwaySpeed = 0f;
        if (focusEnemyShip != null && focusEnemyShip.getVelocity() != null && execDist > 1f) {
            float dx = (targetLoc.x - origin.x) / execDist;
            float dy = (targetLoc.y - origin.y) / execDist;
            float vAlong = focusEnemyShip.getVelocity().x * dx + focusEnemyShip.getVelocity().y * dy;
            if (vAlong > 0f) targetAwaySpeed = vAlong;
        }
        float netClosingSpeed = Math.max(70f, profile.effectivePackageSpeed - targetAwaySpeed * 0.55f);
        float rawApproachSec = (profile.packageRouteDistance / netClosingSpeed) * 1.50f + 16.0f;
        profile.packageApproachTimeoutSec = Math.max(48.0f, Math.min(220.0f, rawApproachSec));

        float rawPassSec = 22.0f + ((geomExtra * 0.65f + rankDepthSpan + splitExtra) / Math.max(85f, profile.effectivePackageSpeed))
                + (armedBomberCount > 0 ? 8.0f : 0f);
        profile.packageStrikePassTimeoutSec = Math.max(24.0f, Math.min(85.0f, rawPassSec));
        return profile;
    }

    /**
     * Estimates the average projectile speed of {@code fighter}'s primary strike weapons (clamped to [260, 1200] u/s).
     */
    public static float computeStrikeProjectileSpeed(ShipAPI fighter) {
        if (fighter == null || fighter.getAllWeapons() == null || fighter.getAllWeapons().isEmpty()) {
            return 460f;
        }
        float missileSpeedSum = 0f;
        int missileCount = 0;
        float gunSpeedSum = 0f;
        int gunCount = 0;
        for (WeaponAPI w : fighter.getAllWeapons()) {
            if (w == null || w.isDecorative() || w.isPermanentlyDisabled() || w.isBeam()) continue;
            float spd = w.getProjectileSpeed();
            if (spd <= 1f) continue;
            if (w.getType() == WeaponType.MISSILE || w.usesAmmo()) {
                missileSpeedSum += spd;
                missileCount++;
            } else if (w.getType() == WeaponType.BALLISTIC || w.getType() == WeaponType.ENERGY) {
                gunSpeedSum += spd;
                gunCount++;
            }
        }
        float avg = (missileCount > 0)
                ? (missileSpeedSum / missileCount)
                : ((gunCount > 0) ? (gunSpeedSum / gunCount) : 460f);
        float spdCap = Math.max(1200f, 1200f * CombatPhysicsProfile.getMissileRangeScale(null));
        return Math.max(260f, Math.min(spdCap, avg));
    }

    /**
     * Computes the angular offset (in degrees) of squadron {@code sqdnIdx}'s attack leg relative to the
     * primary Voidstrike axis {@code (primaryFwdX, primaryFwdY)} for the active {@link VoidstrikeAttackGeometry}:
     *  - DIRECT_ASSAULT: 0 deg (all squadrons attack along primary axis).
     *  - ANVIL_CROSSFIRE: L-shaped 90-degree hammer-and-anvil crossfire (even squadrons pin at 0 deg Anvil leg;
     *    odd squadrons / solo bomber wings flank at +-85 deg Hammer leg on the target's unshielded/weaker side).
     *  - PINCER_ENVELOPMENT: Converging +-55 deg pincer jaws bracketing both target beams.
     */
    /**
     * Resolves the enemy ship assigned to squadron {@code sqdnIdx} within {@code div}'s Voidstrike:
     *  - For UNIFIED or SPLIT_AXES: returns {@code focusEnemyShip}.
     *  - For SPLIT_TARGETS: distributes squadrons across alive combat ships of {@code div.targetEnemyDivision}
     *    (ordered with {@code focusEnemyShip} first, then by hull size descending and ship ID) within 1800u of
     *    {@code focusEnemyShip}, while keeping all squadrons unified inside the same Voidstrike entity.
     */
    public static ShipAPI resolveWingVoidstrikeTargetShip(
            DivisionState div,
            ShipAPI focusEnemyShip,
            int sqdnIdx,
            int totalSquadrons) {
        if (div == null || focusEnemyShip == null) return focusEnemyShip;
        VoidstrikeSplitMode splitMode = div.voidstrikeSplitMode != null
                ? div.voidstrikeSplitMode
                : VoidstrikeSplitMode.UNIFIED;
        DivisionState scTargetEnemyDiv = div.getEffectiveStrikeCraftTargetEnemyDivision();
        if (splitMode != VoidstrikeSplitMode.SPLIT_TARGETS
                || scTargetEnemyDiv == null
                || totalSquadrons <= 1) {
            return focusEnemyShip;
        }
        CombatEngineAPI visEng = (lastVoidstrikeUpdateEngine != null) ? lastVoidstrikeUpdateEngine : Global.getCombatEngine();
        List<ShipAPI> eligible = new ArrayList<>();
        if (focusEnemyShip.isAlive() && !focusEnemyShip.isHulk() && !focusEnemyShip.isFighter()
                && OtcAI.isShipVisibleToSide(visEng, div.side, focusEnemyShip)) {
            eligible.add(focusEnemyShip);
        }
        List<ShipAPI> others = new ArrayList<>();
        List<ShipAPI> enemyMembers = scTargetEnemyDiv.members;
        if (enemyMembers != null) {
            for (int i = 0, n = enemyMembers.size(); i < n; i++) {
                ShipAPI em = enemyMembers.get(i);
                if (em == null || em == focusEnemyShip || !em.isAlive() || em.isHulk() || em.isExpired() || em.isFighter()) continue;
                if (!OtcAI.isShipVisibleToSide(visEng, div.side, em)) continue;
                if (em.getLocation() != null && focusEnemyShip.getLocation() != null
                        && DivisionUiWidgets.distance(em.getLocation(), focusEnemyShip.getLocation()) <= 1800f) {
                    others.add(em);
                }
            }
        }
        // Spec 01 C2-INV-14: When SPLIT_TARGETS faces small/single-ship divisions or independent contact clusters,
        // expand squadron target distribution across nearby visible enemy ships from other divisions within 2,200u!
        if (1 + others.size() < Math.min(totalSquadrons, 4) && focusEnemyShip.getLocation() != null) {
            List<ShipAPI> visibleEnemies = collectVisibleEnemyCombatShipsForSide(visEng, div.side);
            for (int i = 0, n = visibleEnemies.size(); i < n; i++) {
                ShipAPI es = visibleEnemies.get(i);
                if (es == null || es == focusEnemyShip || others.contains(es) || !es.isAlive() || es.isHulk() || es.isFighter()) {
                    continue;
                }
                if (es.getLocation() == null) continue;
                if (DivisionUiWidgets.distance(es.getLocation(), focusEnemyShip.getLocation()) <= 2600f) {
                    others.add(es);
                }
            }
        }
        if (others.isEmpty()) {
            return focusEnemyShip;
        }
        final PermanentDivisionManager.VoidstrikeTargetingBias splitBias = div.voidstrikeTargetingBias != null
                ? div.voidstrikeTargetingBias
                : PermanentDivisionManager.VoidstrikeTargetingBias.CRUISERS_AND_CAPITALS;
        final boolean splitFocusCv = div.voidstrikeFocusCarriers;
        Collections.sort(others, new Comparator<ShipAPI>() {
            @Override
            public int compare(ShipAPI a, ShipAPI b) {
                int pa = computeShipVoidstrikeBiasRank(a, splitBias, splitFocusCv);
                int pb = computeShipVoidstrikeBiasRank(b, splitBias, splitFocusCv);
                if (pa != pb) return Integer.compare(pb, pa);
                int oa = a.getHullSize() != null ? a.getHullSize().ordinal() : 0;
                int ob = b.getHullSize() != null ? b.getHullSize().ordinal() : 0;
                if (oa != ob) return Integer.compare(ob, oa);
                String ida = a.getId() != null ? a.getId() : "";
                String idb = b.getId() != null ? b.getId() : "";
                return ida.compareTo(idb);
            }
        });
        eligible.addAll(others);
        if (eligible.isEmpty()) return focusEnemyShip;
        int maxTargets = Math.min(eligible.size(), 4);
        boolean heavyPrimary = focusEnemyShip.isCapital() || focusEnemyShip.isCruiser();
        int sqdnsPerTarget;
        int effectiveTargets;
        if (maxTargets < 2 || totalSquadrons <= 1) {
            effectiveTargets = 1;
            sqdnsPerTarget = Math.max(1, totalSquadrons);
        } else if (totalSquadrons <= 3) {
            effectiveTargets = Math.min(maxTargets, totalSquadrons);
            sqdnsPerTarget = 1;
        } else if (totalSquadrons <= 5) {
            sqdnsPerTarget = 2;
            effectiveTargets = Math.min(maxTargets, Math.max(2, totalSquadrons / 2));
        } else {
            int minHeavyPkg = heavyPrimary ? 4 : 3;
            effectiveTargets = Math.min(maxTargets, Math.max(2, totalSquadrons / minHeavyPkg));
            sqdnsPerTarget = Math.max(minHeavyPkg, (totalSquadrons + effectiveTargets - 1) / effectiveTargets);
        }
        int targetSlot = Math.min(effectiveTargets - 1, Math.abs(sqdnIdx) / sqdnsPerTarget);
        return eligible.get(targetSlot);
    }

    /**
     * Returns true if {@code div} currently has any alive non-returning strike craft within {@code radius}
     * of any alive member of {@code targetDiv} (or {@code targetDiv.centroid}).
     */
    private static boolean isHullUnderFluxOrDamage(ShipAPI ship) {
        if (ship == null) return false;
        float hardFlux = ship.getFluxTracker() != null ? ship.getFluxTracker().getHardFlux() : 0f;
        return hardFlux > 1f || ship.getFluxLevel() > 0.035f || ship.getHullLevel() < 0.99f;
    }

    static boolean hasAliveBomberWings(DivisionState div) {
        if (div == null || div.members == null) return false;
        for (int i = 0, n = div.members.size(); i < n; i++) {
            ShipAPI m = div.members.get(i);
            if (!isCarrierUnderDivisionFighterControl(m)) continue;
            if (m == null || !m.isAlive() || m.isHulk() || m.getAllWings() == null) continue;
            List<FighterWingAPI> wings = m.getAllWings();
            for (int wi = 0, wn = wings.size(); wi < wn; wi++) {
                FighterWingAPI w = wings.get(wi);
                if (w != null && ((w.getSpec() != null && w.getSpec().isBomber()) || w.getRole() == WingRole.BOMBER)) {
                    return true;
                }
            }
        }
        return false;
    }

    public static boolean hasStrikeCraftInTerminalEnvelope(
            DivisionState div,
            DivisionState targetDiv,
            float radius) {
        if (div == null || targetDiv == null) return false;
        for (ShipAPI carrier : div.getAliveMembers()) {
            if (!isCarrierUnderDivisionFighterControl(carrier)) continue;
            if (carrier == null || carrier.getAllWings() == null) continue;
            for (com.fs.starfarer.api.combat.FighterWingAPI w : carrier.getAllWings()) {
                if (w == null || w.getWingMembers() == null) continue;
                for (ShipAPI f : w.getWingMembers()) {
                    if (f == null || !f.isAlive() || f.isHulk() || w.isReturning(f) || f.isLanding()) continue;
                    float d = computeMinDistToTargetEntity(f.getLocation(), targetDiv.centroid, targetDiv, null);
                    if (d <= radius) return true;
                }
            }
        }
        return false;
    }

    private static List<ShipAPI> frameCachedCombatShipsSide0 = null;
    private static List<ShipAPI> frameCachedCombatShipsSide1 = null;
    private static final List<ShipAPI> cachedVisibleEnemiesForSide0 = new ArrayList<>();
    private static final List<ShipAPI> cachedVisibleEnemiesForSide1 = new ArrayList<>();
    private static CombatEngineAPI cachedVisibleEnemiesEngine0 = null;
    private static CombatEngineAPI cachedVisibleEnemiesEngine1 = null;
    private static float cachedVisibleEnemiesTime0 = -999f;
    private static float cachedVisibleEnemiesTime1 = -999f;
    private static int cachedVisibleEnemiesRawCount0 = -1;
    private static int cachedVisibleEnemiesRawCount1 = -1;

    /**
     * Spec 02 SC-INV-02: Collects all live non-fighter enemy combat ships opposing {@code observerSide}
     * that are strictly visible to {@code observerSide} under Fog of War ({@link OtcAI#isShipVisibleToSide}).
     * Cached per {@code (engine, now, rawShipCount, observerSide)} in pre-allocated lists so 60 Hz calls allocate zero lists.
     */
    public static List<ShipAPI> collectVisibleEnemyCombatShipsForSide(CombatEngineAPI engine, int observerSide) {
        CombatEngineAPI effEngine = (engine != null)
                ? engine
                : ((lastVoidstrikeUpdateEngine != null) ? lastVoidstrikeUpdateEngine : Global.getCombatEngine());
        int side = (observerSide == 1) ? 1 : 0;
        float now = (effEngine != null) ? effEngine.getTotalElapsedTime(false) : -1f;
        int rawShipCount = (effEngine != null && effEngine.getShips() != null) ? effEngine.getShips().size() : -1;
        List<ShipAPI> cache = (side == 0) ? cachedVisibleEnemiesForSide0 : cachedVisibleEnemiesForSide1;
        boolean cacheHit = effEngine != null
                && now > 0f
                && ((side == 0)
                        ? (cachedVisibleEnemiesEngine0 == effEngine
                                && cachedVisibleEnemiesTime0 == now
                                && cachedVisibleEnemiesRawCount0 == rawShipCount)
                        : (cachedVisibleEnemiesEngine1 == effEngine
                                && cachedVisibleEnemiesTime1 == now
                                && cachedVisibleEnemiesRawCount1 == rawShipCount));
        if (cacheHit) {
            return cache;
        }
        cache.clear();
        List<ShipAPI> rawEnemies = (engine != null && engine != lastVoidstrikeUpdateEngine)
                ? buildLiveCombatShipsForOwner(side == 0 ? 1 : 0, effEngine)
                : collectEnemyCombatShipsForOwner(side);
        for (int i = 0, n = rawEnemies.size(); i < n; i++) {
            ShipAPI es = rawEnemies.get(i);
            if (es == null || !es.isAlive() || es.isHulk() || es.isFighter() || es.getLocation() == null) continue;
            if (effEngine != null && !OtcAI.isShipVisibleToSide(effEngine, side, es)) continue;
            cache.add(es);
        }
        if (side == 0) {
            cachedVisibleEnemiesEngine0 = effEngine;
            cachedVisibleEnemiesTime0 = now;
            cachedVisibleEnemiesRawCount0 = rawShipCount;
        } else {
            cachedVisibleEnemiesEngine1 = effEngine;
            cachedVisibleEnemiesTime1 = now;
            cachedVisibleEnemiesRawCount1 = rawShipCount;
        }
        return cache;
    }

    /**
     * Collects all live non-fighter enemy combat ships opposing {@code mySideOwner}.
     */
    static List<ShipAPI> collectEnemyCombatShipsForOwner(int mySideOwner) {
        if (mySideOwner == 0 && frameCachedCombatShipsSide1 != null) {
            return frameCachedCombatShipsSide1;
        }
        if (mySideOwner == 1 && frameCachedCombatShipsSide0 != null) {
            return frameCachedCombatShipsSide0;
        }
        return buildLiveCombatShipsForOwner(mySideOwner == 0 ? 1 : 0);
    }

    /**
     * Collects all live non-fighter friendly combat ships on {@code mySideOwner}'s side (including allied AI hulls).
     */
    static List<ShipAPI> collectFriendlyCombatShipsForOwner(int mySideOwner) {
        if (mySideOwner == 0 && frameCachedCombatShipsSide0 != null) {
            return frameCachedCombatShipsSide0;
        }
        if (mySideOwner == 1 && frameCachedCombatShipsSide1 != null) {
            return frameCachedCombatShipsSide1;
        }
        return buildLiveCombatShipsForOwner(mySideOwner);
    }

    private static List<ShipAPI> buildLiveCombatShipsForOwner(int targetOwner) {
        CombatEngineAPI engine = (lastVoidstrikeUpdateEngine != null)
                ? lastVoidstrikeUpdateEngine
                : Global.getCombatEngine();
        return buildLiveCombatShipsForOwner(targetOwner, engine);
    }

    private static List<ShipAPI> buildLiveCombatShipsForOwner(int targetOwner, CombatEngineAPI engine) {
        List<ShipAPI> out = new ArrayList<>();
        Set<String> seenIds = new HashSet<>();
        if (engine == null || engine == lastVoidstrikeUpdateEngine) {
            if (targetOwner == 0) {
                appendGroupNonFighterCombatShips(lastVoidstrikePlayerGroup, 0, seenIds, out);
                appendGroupNonFighterCombatShips(lastVoidstrikeAlliedGroup, 0, seenIds, out);
            } else {
                appendGroupNonFighterCombatShips(lastVoidstrikeEnemyGroup, 1, seenIds, out);
            }
        }
        if (engine != null && engine.getShips() != null) {
            List<ShipAPI> ships = engine.getShips();
            for (int i = 0, n = ships.size(); i < n; i++) {
                ShipAPI s = ships.get(i);
                if (s == null || !s.isAlive() || s.isHulk() || s.isFighter() || s.getOwner() != targetOwner) continue;
                if (s.getLocation() == null) continue;
                if (s.getId() == null || seenIds.add(s.getId())) {
                    out.add(s);
                }
            }
        }
        return out;
    }

    private static void appendGroupNonFighterCombatShips(
            BattleGroupState group,
            int targetOwner,
            Set<String> seenIds,
            List<ShipAPI> out) {
        if (group == null || group.divisions == null) return;
        for (DivisionState d : group.divisions) {
            if (d == null || d.members == null) continue;
            for (ShipAPI s : d.members) {
                if (s == null || !s.isAlive() || s.isHulk() || s.isFighter() || s.getOwner() != targetOwner) continue;
                if (s.getLocation() == null) continue;
                if (s.getId() == null || seenIds.add(s.getId())) {
                    out.add(s);
                }
            }
        }
    }

    /**
     * Dynamically resolves a survivable target ship for a strike squadron (or carrier):
     *  - If the squadron is already within terminal approach range (<= 880u) of {@code assignedTarget}, keeps {@code assignedTarget}.
     *  - When {@code assignedTarget} is farther away (> 880u) and a closer enemy combat ship {@code cand} either:
     *      (a) physically blocks the squadron's approach corridor (forcing the squadron to fly through {@code cand}'s AA),
     *      (b) is within 1020u of the squadron while {@code assignedTarget} is >= 380u farther away,
     *      (c) is within 1400u while the squadron is actively taking AA/combat damage,
     *      (d) is closer than a fast-kiting frigate/phase {@code assignedTarget} (>= 165 speed at > 1350u), or
     *      (e) qualifies under MEDIUM (<= 1200u) or FREE (<= 1600u) target observance,
     *    switches the squadron onto the closer enemy combat ship {@code cand} instead of committing suicide into AA!
     */
    public static ShipAPI resolveSurvivableSquadronTargetShip(
            ShipAPI carrier,
            DivisionState div,
            ShipAPI wingLeader,
            List<ShipAPI> wingMembers,
            ShipAPI assignedTarget,
            VoidstrikeTargetObservance observance,
            boolean isBomberWing) {
        if (carrier == null || assignedTarget == null || !assignedTarget.isAlive() || assignedTarget.isHulk()) {
            return assignedTarget;
        }
        Vector2f refLoc = (wingLeader != null && wingLeader.getLocation() != null)
                ? wingLeader.getLocation()
                : carrier.getLocation();
        if (refLoc == null || assignedTarget.getLocation() == null) {
            return assignedTarget;
        }
        float dAssigned = DivisionUiWidgets.distance(refLoc, assignedTarget.getLocation());
        if (dAssigned <= 880f) {
            return assignedTarget;
        }

        boolean squadronTakingFire = false;
        if (wingMembers != null) {
            for (ShipAPI m : wingMembers) {
                if (m == null || !m.isAlive() || m.isHulk()) continue;
                if (m.getHullLevel() < 0.94f
                        || (m.getFluxTracker() != null && m.getFluxTracker().getFluxLevel() >= 0.08f)) {
                    squadronTakingFire = true;
                    break;
                }
            }
        }
        boolean assignedIsFastKiter = assignedTarget.getMaxSpeed() >= 165f && dAssigned >= 1350f;

        float segDx = assignedTarget.getLocation().x - refLoc.x;
        float segDy = assignedTarget.getLocation().y - refLoc.y;
        float segLen = Math.max(1f, dAssigned);
        float uX = segDx / segLen;
        float uY = segDy / segLen;

        PermanentDivisionManager.VoidstrikeTargetingBias vsBias = (div != null && div.voidstrikeTargetingBias != null)
                ? div.voidstrikeTargetingBias
                : PermanentDivisionManager.VoidstrikeTargetingBias.FREE_SELECTION;
        boolean focusCarriers = (div != null && div.voidstrikeFocusCarriers);
        int assignedBiasRank = computeShipVoidstrikeBiasRank(assignedTarget, vsBias, focusCarriers);

        CombatEngineAPI visEng = (lastVoidstrikeUpdateEngine != null)
                ? lastVoidstrikeUpdateEngine
                : Global.getCombatEngine();
        List<ShipAPI> candidates = collectVisibleEnemyCombatShipsForSide(visEng, carrier.getOwner());
        ShipAPI bestAlt = null;
        float bestAltScore = -Float.MAX_VALUE;
        for (int cIdx = 0, cLen = candidates.size(); cIdx < cLen; cIdx++) {
            ShipAPI cand = candidates.get(cIdx);
            if (cand == null || cand == assignedTarget || !cand.isAlive() || cand.isHulk() || cand.isFighter()) {
                continue;
            }
            if (observance != VoidstrikeTargetObservance.FREE
                    && (vsBias != PermanentDivisionManager.VoidstrikeTargetingBias.FREE_SELECTION || focusCarriers)) {
                int candBiasRank = computeShipVoidstrikeBiasRank(cand, vsBias, focusCarriers);
                ShipAPI.HullSize candHs = cand.getHullSize();
                boolean candIsHeavyAaBastion = (candHs == ShipAPI.HullSize.CAPITAL_SHIP || candHs == ShipAPI.HullSize.CRUISER)
                        && squadronTakingFire
                        && DivisionUiWidgets.distance(refLoc, cand.getLocation()) <= 1050f;
                // Never divert bombers off a preferred Capital/Cruiser/Carrier onto screening Frigates/Destroyers
                // in the approach corridor — computeAntiAaEvasionWaypoint skirts around light screens instead!
                if (candBiasRank < assignedBiasRank && !candIsHeavyAaBastion) {
                    continue;
                }
            }
            float dCand = DivisionUiWidgets.distance(refLoc, cand.getLocation());
            if (dCand + 220f >= dAssigned) {
                continue;
            }
            float relX = cand.getLocation().x - refLoc.x;
            float relY = cand.getLocation().y - refLoc.y;
            float proj = relX * uX + relY * uY;
            float perp = Math.abs(relX * (-uY) + relY * uX);
            float aaCorridorRadius = 780f + Math.max(45f, cand.getCollisionRadius());
            boolean blocksFlightCorridor = proj > -60f && proj < (dAssigned - 160f) && perp <= aaCorridorRadius;

            boolean switchForAaCorridor = blocksFlightCorridor && (dCand + 320f < dAssigned);
            boolean switchUnderFire = squadronTakingFire && blocksFlightCorridor && dCand <= 1450f && (dCand + 260f < dAssigned);
            boolean switchFromFastKiter = assignedIsFastKiter && dCand <= 1900f && (dCand + 360f < dAssigned);
            boolean switchForFreeObs = observance == VoidstrikeTargetObservance.FREE
                    && dCand <= 1550f && (dCand + 280f < dAssigned);

            if (switchForAaCorridor
                    || switchUnderFire
                    || switchFromFastKiter
                    || switchForFreeObs) {
                float candScore = -dCand
                        + (blocksFlightCorridor ? 420f : 0f)
                        + (cand.getHullSize() != null ? cand.getHullSize().ordinal() * 95f : 0f);
                if (candScore > bestAltScore) {
                    bestAltScore = candScore;
                    bestAlt = cand;
                }
            }
        }
        return (bestAlt != null) ? bestAlt : assignedTarget;
    }

    /**
     * Computes an anti-AA evasive waypoint for a strike craft in transit or egress:
     *  1. Smooth lateral + radial threat-skirting around any non-target enemy combat ship whose PD/AA envelope
     *     (580u + collisionRadius) intersects the flight segment {@code fighter -> rawWaypoint}, so squadrons
     *     curve around intervening hostile decks without zig-zagging in open space.
     *  2. Modest evasive weaving ONLY when the fighter is physically inside a non-target ship's PD envelope (<= 560u)
     *     and actively taking fire, never outside enemy PD range.
     */
    public static Vector2f computeAntiAaEvasionWaypoint(
            ShipAPI fighter,
            ShipAPI attackTarget,
            Vector2f rawWaypoint,
            int wingIdx,
            int craftIdx,
            float now) {
        if (fighter == null || fighter.getLocation() == null || rawWaypoint == null) {
            return rawWaypoint;
        }
        Vector2f fLoc = fighter.getLocation();
        float dx = rawWaypoint.x - fLoc.x;
        float dy = rawWaypoint.y - fLoc.y;
        float segDist = (float) Math.sqrt(dx * dx + dy * dy);
        if (segDist < 1f) {
            return new Vector2f(rawWaypoint);
        }
        float dirX = dx / segDist;
        float dirY = dy / segDist;
        float rightX = dirY;
        float rightY = -dirX;

        float dTarget = (attackTarget != null && attackTarget.getLocation() != null)
                ? DivisionUiWidgets.distance(fLoc, attackTarget.getLocation())
                : Float.MAX_VALUE;

        float avoidOffsetX = 0f;
        float avoidOffsetY = 0f;
        float minDistToNonTargetEnemy = Float.MAX_VALUE;

        CombatEngineAPI visEng = (lastVoidstrikeUpdateEngine != null)
                ? lastVoidstrikeUpdateEngine
                : Global.getCombatEngine();
        List<ShipAPI> enemies = collectVisibleEnemyCombatShipsForSide(visEng, fighter.getOwner());
        for (int eIdx = 0, eLen = enemies.size(); eIdx < eLen; eIdx++) {
            ShipAPI eShip = enemies.get(eIdx);
            if (eShip == null || !eShip.isAlive() || eShip.isHulk() || eShip.isFighter() || eShip.getLocation() == null) {
                continue;
            }
            if (eShip == attackTarget) {
                continue;
            }
            boolean isStationElem = eShip.isStation() || eShip.isStationModule() || eShip.getParentStation() != null;
            if (isStationElem && !BattlefieldFirepowerEvaluator.isStationOrModuleCombatUnit(eShip)) {
                continue;
            }
            if (attackTarget != null
                    && dTarget <= 1100f
                    && BattlefieldFirepowerEvaluator.isSameStationHierarchy(eShip, attackTarget)) {
                continue;
            }
            float dShip = DivisionUiWidgets.distance(fLoc, eShip.getLocation());
            if (dShip < minDistToNonTargetEnemy) {
                minDistToNonTargetEnemy = dShip;
            }
            float collR = Math.max(45f, eShip.getCollisionRadius());
            float keepOutRadius = 580f + collR;
            BattlefieldFirepowerEvaluator.ShipFirepowerRose eRose = BattlefieldFirepowerEvaluator.getShipRose(eShip);
            if (eRose != null && eRose.initialized) {
                float wScaleAa = CombatPhysicsProfile.getGlobalWeaponRangeScale();
                boolean ovlOrVent = eShip.getFluxTracker() != null && eShip.getFluxTracker().isOverloadedOrVenting();
                if (ovlOrVent || (eRose.maxPdRange <= 120f && eRose.maxHybridRange <= 120f)) {
                    keepOutRadius = 460f + collR;
                } else {
                    float bearToFighter = BattlefieldFirepowerEvaluator.normalizeAngle360(
                            CombatPhysicsProfile.fastAtan2Deg(fLoc.y - eShip.getLocation().y, fLoc.x - eShip.getLocation().x));
                    float relAng = BattlefieldFirepowerEvaluator.normalizeAngle360(bearToFighter - eRose.smoothedFacingDeg);
                    float dirPdReach = BattlefieldFirepowerEvaluator.ShipFirepowerRose.sampleRangeArrayAtRelAngle(eRose.pdRange, relAng);
                    float dirHybReach = BattlefieldFirepowerEvaluator.ShipFirepowerRose.sampleRangeArrayAtRelAngle(eRose.hybridRange, relAng);
                    float peakFlakReach = Math.max(
                            Math.max(dirPdReach, dirHybReach * 1.05f),
                            Math.max(eRose.maxPdRange * 0.72f, eRose.maxHybridRange * 0.84f));
                    float readyMod = 0.48f + 0.52f * Math.max(0.20f, eRose.liveReadinessMult);
                    keepOutRadius = BattlefieldFirepowerEvaluator.clampVal(
                            Math.max(keepOutRadius, peakFlakReach * 0.90f * readyMod + collR * 0.65f),
                            480f + collR,
                            1180f * wScaleAa);
                }
            }
            float relX = eShip.getLocation().x - fLoc.x;
            float relY = eShip.getLocation().y - fLoc.y;
            float proj = relX * dirX + relY * dirY;
            float signedLat = relX * rightX + relY * rightY;
            float absLat = Math.abs(signedLat);

            if (dShip <= keepOutRadius || (proj > -40f && proj < Math.min(segDist + 120f, Math.max(1350f, keepOutRadius + 240f)) && absLat <= keepOutRadius)) {
                float pushSide = (absLat > 45f)
                        ? ((signedLat > 0f) ? -1f : 1f)
                        : (((wingIdx & 1) == 0) ? -1f : 1f);
                float penetration = Math.max(0f, keepOutRadius - Math.min(dShip, absLat));
                float lateralPush = Math.min(380f, penetration * 0.72f);
                avoidOffsetX += rightX * (pushSide * lateralPush);
                avoidOffsetY += rightY * (pushSide * lateralPush);
                if (dShip < keepOutRadius && dShip > 1f) {
                    float awayX = (fLoc.x - eShip.getLocation().x) / dShip;
                    float awayY = (fLoc.y - eShip.getLocation().y) / dShip;
                    float radialPush = Math.min(220f, (keepOutRadius - dShip) * 0.55f);
                    avoidOffsetX += awayX * radialPush;
                    avoidOffsetY += awayY * radialPush;
                }
            }
        }

        if (attackTarget != null && dTarget <= 1550f && dTarget > 360f) {
            ShipAPI parentCarrier = (fighter.getWing() != null) ? fighter.getWing().getSourceShip() : null;
            List<ShipAPI> allies = collectFriendlyCombatShipsForOwner(fighter.getOwner());
            for (ShipAPI ally : allies) {
                if (ally == null || ally == fighter || ally == attackTarget || !ally.isAlive() || ally.isHulk() || ally.isFighter()) {
                    continue;
                }
                if (ally.isPhased() || ally.getLocation() == null) continue;
                ShipAPI.HullSize hs = ally.getHullSize();
                if (hs != ShipAPI.HullSize.CAPITAL_SHIP && hs != ShipAPI.HullSize.CRUISER && hs != ShipAPI.HullSize.DESTROYER) {
                    continue;
                }
                float relX = ally.getLocation().x - fLoc.x;
                float relY = ally.getLocation().y - fLoc.y;
                float proj = relX * dirX + relY * dirY;
                if (ally == parentCarrier && proj <= 65f) continue;
                float signedLat = relX * rightX + relY * rightY;
                float absLat = Math.abs(signedLat);
                float allyClearRad = Math.max(55f, ally.getCollisionRadius()) + 80f;
                if (proj > 15f && proj < Math.min(segDist - 70f, dTarget - 110f) && absLat <= allyClearRad) {
                    float pushSide;
                    if (absLat > 45f) {
                        pushSide = (signedLat > 0f) ? -1f : 1f;
                    } else {
                        pushSide = ((wingIdx & 1) == 0) ? -1f : 1f;
                    }
                    float penetration = Math.max(0f, allyClearRad - absLat);
                    float lateralPush = Math.min(260f, penetration * 0.85f);
                    avoidOffsetX += rightX * (pushSide * lateralPush);
                    avoidOffsetY += rightY * (pushSide * lateralPush);
                }
            }
        }

        float totalAvoidMag = (float) Math.sqrt(avoidOffsetX * avoidOffsetX + avoidOffsetY * avoidOffsetY);
        if (totalAvoidMag > 320f) {
            avoidOffsetX = (avoidOffsetX / totalAvoidMag) * 320f;
            avoidOffsetY = (avoidOffsetY / totalAvoidMag) * 320f;
        }

        return new Vector2f(rawWaypoint.x + avoidOffsetX, rawWaypoint.y + avoidOffsetY);
    }

    public static float computeSquadronAttackAngleOffsetDeg(
            VoidstrikeAttackGeometry geometry,
            int sqdnIdx,
            int totalSquadrons,
            boolean isBomberWing,
            ShipAPI focusEnemyShip,
            float primaryFwdX,
            float primaryFwdY) {
        return computeSquadronAttackAngleOffsetDeg(
                geometry,
                VoidstrikeSplitMode.UNIFIED,
                sqdnIdx,
                totalSquadrons,
                isBomberWing,
                focusEnemyShip,
                primaryFwdX,
                primaryFwdY);
    }

    public static float computeSquadronAttackAngleOffsetDeg(
            VoidstrikeAttackGeometry geometry,
            VoidstrikeSplitMode splitMode,
            int sqdnIdx,
            int totalSquadrons,
            boolean isBomberWing,
            ShipAPI focusEnemyShip,
            float primaryFwdX,
            float primaryFwdY) {
        VoidstrikeAttackGeometry effGeom = geometry != null ? geometry : VoidstrikeAttackGeometry.DIRECT_ASSAULT;
        VoidstrikeSplitMode effSplit = splitMode != null ? splitMode : VoidstrikeSplitMode.UNIFIED;
        float preferredFlankSign = resolveExposedFlankSign(focusEnemyShip, primaryFwdX, primaryFwdY);

        if (effGeom == VoidstrikeAttackGeometry.DIRECT_ASSAULT) {
            if ((effSplit == VoidstrikeSplitMode.SPLIT_AXES || effSplit == VoidstrikeSplitMode.SPLIT_TARGETS)
                    && totalSquadrons >= 2) {
                if (totalSquadrons == 2) {
                    return ((sqdnIdx % 2) == 0) ? -35f : 35f;
                }
                int mod3 = Math.abs(sqdnIdx) % 3;
                return (mod3 == 0) ? 0f : ((mod3 == 1) ? -38f : 38f);
            }
            return 0f;
        }
        if (effGeom == VoidstrikeAttackGeometry.ANVIL_CROSSFIRE) {
            boolean isHammerLeg = (totalSquadrons <= 1) ? isBomberWing : ((sqdnIdx % 2) == 1);
            if (!isHammerLeg) {
                return 0f;
            }
            if ((effSplit == VoidstrikeSplitMode.SPLIT_AXES || effSplit == VoidstrikeSplitMode.SPLIT_TARGETS)
                    && totalSquadrons >= 4) {
                return (((sqdnIdx / 2) % 2) == 0 ? 1f : -1f) * preferredFlankSign * 85f;
            }
            return preferredFlankSign * 85f;
        }
        if (effGeom == VoidstrikeAttackGeometry.PINCER_ENVELOPMENT) {
            if (totalSquadrons <= 1) {
                return preferredFlankSign * 55f;
            }
            return ((sqdnIdx % 2) == 0) ? -55f : 55f;
        }
        return 0f;
    }

    private static float resolveExposedFlankSign(ShipAPI target, float primaryFwdX, float primaryFwdY) {
        if (target == null) return 1f;
        float shieldFacing = target.getFacing();
        ShieldAPI shield = target.getShield();
        if (shield != null && shield.isOn()) {
            shieldFacing = shield.getFacing();
        }
        float incomingBearing = CombatPhysicsProfile.fastAtan2Deg(-primaryFwdY, -primaryFwdX);
        float plusBearing = incomingBearing + 85f;
        float minusBearing = incomingBearing - 85f;
        float sepPlus = Math.abs(shortestAngleDiffDeg(shieldFacing, plusBearing));
        float sepMinus = Math.abs(shortestAngleDiffDeg(shieldFacing, minusBearing));

        // Also evaluate adjacent non-target enemy AA ship density on the + vs - flank so the flanking leg
        // naturally avoids flying through a neighboring ship's PD bubble!
        float aaPenaltyPlus = 0f;
        float aaPenaltyMinus = 0f;
        if (target.getLocation() != null) {
            Vector2f plusProbe = new Vector2f(
                    target.getLocation().x + CombatPhysicsProfile.fastCosDeg(plusBearing) * 580f,
                    target.getLocation().y + CombatPhysicsProfile.fastSinDeg(plusBearing) * 580f);
            Vector2f minusProbe = new Vector2f(
                    target.getLocation().x + CombatPhysicsProfile.fastCosDeg(minusBearing) * 580f,
                    target.getLocation().y + CombatPhysicsProfile.fastSinDeg(minusBearing) * 580f);
            CombatEngineAPI visEng = (lastVoidstrikeUpdateEngine != null)
                    ? lastVoidstrikeUpdateEngine
                    : Global.getCombatEngine();
            int observerSide = (target.getOwner() == 0) ? 1 : 0;
            List<ShipAPI> sameSideShips = collectVisibleEnemyCombatShipsForSide(visEng, observerSide);
            for (int eIdx = 0, eLen = sameSideShips.size(); eIdx < eLen; eIdx++) {
                ShipAPI escort = sameSideShips.get(eIdx);
                if (escort == null || escort == target || !escort.isAlive() || escort.isHulk() || escort.isFighter()) continue;
                if (escort.getLocation() == null) continue;
                float dPlus = DivisionUiWidgets.distance(escort.getLocation(), plusProbe);
                float dMinus = DivisionUiWidgets.distance(escort.getLocation(), minusProbe);
                if (dPlus < 720f) {
                    aaPenaltyPlus += (720f - dPlus) * 0.12f;
                }
                if (dMinus < 720f) {
                    aaPenaltyMinus += (720f - dMinus) * 0.12f;
                }
            }
        }
        float scorePlus = sepPlus - aaPenaltyPlus;
        float scoreMinus = sepMinus - aaPenaltyMinus;
        float rawSign = (scorePlus >= scoreMinus) ? 1f : -1f;
        String tgtKey = target.getId();
        if (tgtKey != null && !tgtKey.isEmpty()) {
            Float latched = latchedFlankSignByTarget.get(tgtKey);
            if (latched != null) {
                float latchedAdv = (latched > 0f) ? (scorePlus - scoreMinus) : (scoreMinus - scorePlus);
                // Hysteresis latch: keep committed flanking side unless the opposite flank becomes safer/more exposed by > 55 pts,
                // preventing 170-deg (+85 <-> -85) mid-approach squadron snap-reversals when an enemy omni-shield rotates!
                if (latchedAdv >= -55f) {
                    return latched;
                }
            }
            latchedFlankSignByTarget.put(tgtKey, rawSign);
        }
        return rawSign;
    }

    private static float shortestAngleDiffDeg(float fromDeg, float toDeg) {
        float diff = (toDeg - fromDeg) % 360f;
        if (diff > 180f) diff -= 360f;
        if (diff < -180f) diff += 360f;
        return diff;
    }

    /**
     * Computes the 3-level hierarchical firing sector (Voidstrike -> Squadron -> Craft) and ballistic aim point
     * for an individual strike craft on its attack run.
     */
    public static FiringSectorAssignment computeHierarchicalFiringSector(
            VoidstrikeGunneryMode gunneryMode,
            VoidstrikeAoaCorrection aoaCorrection,
            ShipAPI target,
            ShipAPI fighter,
            int divIdxInStrike,
            int numParticipatingDivs,
            int sqdnIdx,
            int totalSquadrons,
            int craftIdx,
            int squadronSize,
            float legFwdX,
            float legFwdY,
            float legRightX,
            float legRightY) {
        FiringSectorAssignment out = new FiringSectorAssignment();
        if (target == null || target.getLocation() == null) {
            return out;
        }
        float rawRadius = CombatPhysicsProfile.resolvePhysicalHullRadius(target);
        if (rawRadius <= 1f && target.getHullSize() != null) {
            switch (target.getHullSize()) {
                case CAPITAL_SHIP:
                    rawRadius = 190f;
                    break;
                case CRUISER:
                    rawRadius = 125f;
                    break;
                case DESTROYER:
                    rawRadius = 85f;
                    break;
                default:
                    rawRadius = 55f;
                    break;
            }
        }
        float targetRadius = Math.max(45f, rawRadius);
        float projSpeed = computeStrikeProjectileSpeed(fighter);
        float distToTarget = (fighter != null && fighter.getLocation() != null)
                ? DivisionUiWidgets.distance(fighter.getLocation(), target.getLocation())
                : 450f;
        float tFlight = Math.max(0.12f, Math.min(1.80f, Math.max(0f, distToTarget - 105f) / projSpeed));

        float targetVx = (target.getVelocity() != null) ? target.getVelocity().x : 0f;
        float targetVy = (target.getVelocity() != null) ? target.getVelocity().y : 0f;
        float lateralTargetSpeed = Math.abs(targetVx * legRightX + targetVy * legRightY);

        // Level 1: Whole Voidstrike Saturation Span
        if (gunneryMode == VoidstrikeGunneryMode.AREA_SATURATION) {
            float rawSpan = 2.30f * targetRadius + 0.85f * lateralTargetSpeed * tFlight;
            out.voidstrikeSpanWidth = Math.max(120f, Math.min(560f, rawSpan));
        } else {
            // PRECISION: tight core grouping within +-18u of target center for small/medium strikes (< 8 squadrons),
            // widening modestly across the facing shield quadrant (up to ~145u) on large merged waves (>= 8 squadrons)
            // so 30-45 strike craft do not stack single-file into a single AoE Flak / Devastator burst!
            float basePrecSpan = Math.min(36f, 0.28f * targetRadius);
            int estWaveSquadrons = Math.max(1, numParticipatingDivs) * Math.max(1, totalSquadrons);
            if (estWaveSquadrons >= 8) {
                float scale = Math.min(1f, (estWaveSquadrons - 7) / 11f);
                float antiFlakFloor = 36f + scale * Math.min(115f, targetRadius * 0.95f);
                out.voidstrikeSpanWidth = Math.max(basePrecSpan, antiFlakFloor);
            } else {
                out.voidstrikeSpanWidth = basePrecSpan;
            }
        }

        int safeDivCount = Math.max(1, numParticipatingDivs);
        int safeDivIdx = Math.max(0, Math.min(safeDivCount - 1, divIdxInStrike));
        out.divisionSectorWidth = out.voidstrikeSpanWidth / safeDivCount;
        out.divisionSectorCenter = (((safeDivIdx + 0.5f) / safeDivCount) - 0.5f) * out.voidstrikeSpanWidth;

        // Level 2: Squadron Sub-Sector within the Division's Voidstrike slice
        int safeSqdnCount = Math.max(1, totalSquadrons);
        int safeSqdnIdx = Math.max(0, Math.min(safeSqdnCount - 1, sqdnIdx));
        out.squadronSectorWidth = out.divisionSectorWidth / safeSqdnCount;
        out.squadronSectorCenter = out.divisionSectorCenter
                + (((safeSqdnIdx + 0.5f) / safeSqdnCount) - 0.5f) * out.divisionSectorWidth;

        // Level 3: Individual Ordnance-Bearing Strike Craft Firing Lane within its Squadron Sub-Sector
        int safeCraftCount = Math.max(1, squadronSize);
        int safeCraftIdx = Math.max(0, Math.min(safeCraftCount - 1, craftIdx));
        out.craftLateralOffset = out.squadronSectorCenter
                + (((safeCraftIdx + 0.5f) / safeCraftCount) - 0.5f) * out.squadronSectorWidth;
        out.craftDepthOffset = (gunneryMode == VoidstrikeGunneryMode.AREA_SATURATION)
                ? (((safeCraftIdx % 2) == 0 ? -0.22f : 0.22f) * targetRadius)
                : 0f;

        Vector2f tLoc = target.getLocation();
        // Clamp the physical aim point lateral offset to +-65% of the target's collision radius so Area Saturation
        // salvos bracket the entire physical hull silhouette without aiming unguided torpedoes into empty space outside the hull!
        float maxHullAimOffset = Math.max(28f, targetRadius * 0.65f);
        float hullLateralAim = Math.max(-maxHullAimOffset, Math.min(maxHullAimOffset, out.craftLateralOffset));
        float hullDepthAim = Math.max(-maxHullAimOffset * 0.5f, Math.min(maxHullAimOffset * 0.5f, out.craftDepthOffset));
        out.worldSectorPoint.set(
                tLoc.x + legRightX * hullLateralAim + legFwdX * hullDepthAim,
                tLoc.y + legRightY * hullLateralAim + legFwdY * hullDepthAim);

        float leadFactor = (aoaCorrection == VoidstrikeAoaCorrection.LOW) ? 0.55f : 1.00f;
        out.worldAimPoint.set(
                out.worldSectorPoint.x + targetVx * tFlight * leadFactor,
                out.worldSectorPoint.y + targetVy * tFlight * leadFactor);
        return out;
    }

    /**
     * Computes the base flanking turning-gate standoff distance for Pincer Envelopment / L-Crossfire / Split-Axes
     * doglegs. Standard short-range wings turn in at 620u, while long-range standoff torpedo / MIRV / DEM wings
     * ({@code maxWepRange >= 1000u}, e.g. Dagger, Trident, Perdition, Longbow, EIS Dagger, JDP Trident, UAF Taufan/Exoscar)
     * clear their turning gate at up to 980u so they align on boresight and launch outside short-range flak!
     * Note: Starsector's {@code wing_data.csv} sets {@code attackRunRange = 100..600} on most 1200u torpedo bombers,
     * so gating must check {@code maxWepRange >= 1000u} directly (with {@code AIHints.BOMB} clamped in {@code computeMaxStrikeWeaponRange}).
     */
    public static float computeDoctrinalFlankingGateBaseDist(com.fs.starfarer.api.combat.FighterWingAPI wing, float maxWepRange) {
        float ordScale = Math.max(CombatPhysicsProfile.getMissileRangeScale(null), CombatPhysicsProfile.getWeaponRangeScale(null));
        if (maxWepRange >= 1000f) {
            return Math.min(980f * ordScale, Math.max(620f, maxWepRange * 0.80f));
        }
        return 620f;
    }

    /**
     * Estimates the maximum effective release range of {@code fighter}'s primary strike weapons.
     * Drift-bomb wings ({@code AIHints.BOMB}, e.g. Piranha) clamp to <= 520u so unguided mines drop close to the hull,
     * while true non-bomb standoff torpedo / MIRV / DEM wings ({@code maxStrikeRange >= 1000u}) scale up to 1500u * ordScale
     * even when {@code wing_data.csv} leaves {@code attackRunRange} at 100..600!
     */
    public static float computeMaxStrikeWeaponRange(ShipAPI fighter) {
        if (fighter == null || fighter.getAllWeapons() == null || fighter.getAllWeapons().isEmpty()) {
            return 520f;
        }
        float maxStrikeRange = 0f;
        float maxFallbackMissileRange = 0f;
        float maxGunRange = 0f;
        for (WeaponAPI w : fighter.getAllWeapons()) {
            if (w == null || w.isDecorative() || w.isPermanentlyDisabled()) continue;
            WeaponType wt = w.getType();
            if (wt == WeaponType.LAUNCH_BAY || wt == WeaponType.SYSTEM || wt == WeaponType.STATION_MODULE) continue;
            float rng = w.getRange();
            if (rng <= 1f) continue;
            boolean isDriftBomb = w.getSpec() != null
                    && w.getSpec().getAIHints() != null
                    && w.getSpec().getAIHints().contains(AIHints.BOMB);
            if (isDriftBomb) {
                rng = Math.min(rng, 520f);
            }
            if (isNonRegeneratingFiniteStrikeWeapon(w)) {
                if (rng > maxStrikeRange) maxStrikeRange = rng;
            } else if (wt == WeaponType.MISSILE || w.usesAmmo()) {
                if (rng > maxFallbackMissileRange) maxFallbackMissileRange = rng;
            } else if (wt == WeaponType.BALLISTIC || wt == WeaponType.ENERGY) {
                if (rng > maxGunRange) maxGunRange = rng;
            }
        }
        float chosen = (maxStrikeRange > 0f)
                ? maxStrikeRange
                : ((maxFallbackMissileRange > 0f) ? maxFallbackMissileRange : ((maxGunRange > 0f) ? maxGunRange : 520f));
        float ordScale = Math.max(CombatPhysicsProfile.getMissileRangeScale(null), CombatPhysicsProfile.getWeaponRangeScale(null));
        float upperCap = 950f * ordScale;
        float specRun = (fighter.getWing() != null && fighter.getWing().getSpec() != null)
                ? fighter.getWing().getSpec().getAttackRunRange()
                : 0f;
        float specEngage = (fighter.getWing() != null && fighter.getWing().getSpec() != null)
                ? fighter.getWing().getSpec().getRange()
                : 0f;
        boolean realStandoffWingSpec = (specEngage >= 1200f || specRun >= 500f) && maxStrikeRange <= 1850f * ordScale;
        if ((realStandoffWingSpec && maxStrikeRange >= 1000f) || specRun >= 1000f) {
            upperCap = Math.min(1500f * ordScale, Math.max(950f * ordScale, Math.max(maxStrikeRange, specRun * 0.90f)));
        }
        return Math.max(300f, Math.min(upperCap, chosen));
    }

    /**
     * 60 Hz helm driver for strike craft (`FighterAI`) during Stage 0/1 marshalling and multi-axis flanking doglegs
     * (`L-Crossfire` and `Pincer Envelopment`). Because Starsector's `FighterAI` does not read `AIFlags.MOVEMENT_DEST`
     * and runs after `EveryFrameCombatPlugin.advance` inside `CombatEngine.advanceInner`, this helper issues explicit
     * turn/throttle commands and blocks opposing commands for one frame via `blockCommandForOneFrame`.
     */
    private static float currentFrameDt = 0.016f;

    public static void steerFighterTowardPoint60Hz(ShipAPI fighter, Vector2f dest, boolean fullSpeed) {
        if (fighter == null || fighter.getLocation() == null || dest == null) return;
        // Spec 02 SC-INV-07: Never apply direct helm commands to non-leader wingmen; they flock natively off wingLeader.
        if (fighter.getWing() != null
                && fighter.getWing().getLeader() != null
                && fighter.getWing().getLeader().isAlive()
                && fighter.getWing().getLeader() != fighter) {
            return;
        }
        float dx = dest.x - fighter.getLocation().x;
        float dy = dest.y - fighter.getLocation().y;
        float dist = (float) Math.sqrt(dx * dx + dy * dy);
        if (dist < 8f) {
            return;
        }

        float dirX = dx / dist;
        float dirY = dy / dist;
        float desiredFacing = CombatPhysicsProfile.fastAtan2Deg(dirY, dirX);

        boolean underHeavyFire = fighter.getHullLevel() < 0.80f
                || (fighter.getFluxTracker() != null && fighter.getFluxTracker().getFluxLevel() >= 0.22f);
        float maxTurnRate = Math.max(110f, fighter.getMaxTurnRate() > 0f ? fighter.getMaxTurnRate() : 150f);
        float turnAccel = fighter.getTurnAcceleration() > 0f ? fighter.getTurnAcceleration() : (maxTurnRate * 2.4f);
        float angVel = fighter.getAngularVelocity();
        float stopLeadDeg = (angVel * Math.abs(angVel)) / Math.max(40f, 2.0f * turnAccel);
        float angleDiff = shortestAngleDiffDeg(fighter.getFacing(), desiredFacing);
        float leadDiff = angleDiff - stopLeadDeg;

        // Pure Newtonian helm commands (zero setFacing, zero velocity.set, zero DECELERATE braking, zero STRAFE deadband locks):
        if (leadDiff > 2.2f) {
            fighter.giveCommand(ShipCommand.TURN_LEFT, null, 0);
            fighter.blockCommandForOneFrame(ShipCommand.TURN_RIGHT);
        } else if (leadDiff < -2.2f) {
            fighter.giveCommand(ShipCommand.TURN_RIGHT, null, 0);
            fighter.blockCommandForOneFrame(ShipCommand.TURN_LEFT);
        } else if (!underHeavyFire && Math.abs(angVel) < 8f) {
            fighter.blockCommandForOneFrame(ShipCommand.TURN_LEFT);
            fighter.blockCommandForOneFrame(ShipCommand.TURN_RIGHT);
        }

        // Spec 02 SC-INV-08: Always maintain 100% forward engine thrust so fighters carve high-speed Newtonian banking arcs!
        fighter.giveCommand(ShipCommand.ACCELERATE, null, 0);
        fighter.blockCommandForOneFrame(ShipCommand.DECELERATE);
        fighter.blockCommandForOneFrame(ShipCommand.ACCELERATE_BACKWARDS);
    }

    /**
     * Spec 02 SC-INV-08 & SC-INV-09:
     * Applies 100%-speed Newtonian terminal gunnery on inbound ordnance runs:
     *  - NEVER stamps `MOVEMENT_DEST` onto `sector.worldAimPoint` or short forward points (which caused `FighterAI` arrival braking).
     *  - NEVER locks lateral `STRAFE` thrusters inside deadbands.
     *  - Maintains 100% forward `ACCELERATE` (`blockCommandForOneFrame(DECELERATE)`), aligns unguided strike ordnance
     *    (`STRONG` AoA), blocks friendly-fire / off-boresight torpedo waste, and fires immediately when aligned in range.
     * Returns true if off-boresight or friendly-fire gating blocked premature ordnance release on this frame.
     */
    public static boolean applyTerminalStrikeCraftGunnery(
            ShipAPI fighter,
            ShipwideAIFlags fFlags,
            ShipAPI target,
            FiringSectorAssignment sector,
            VoidstrikeAoaCorrection aoaCorrection,
            boolean hasUnguidedOrdnance,
            float dEnemy) {
        if (fighter == null || fighter.getLocation() == null || sector == null) return false;
        float dx = sector.worldAimPoint.x - fighter.getLocation().x;
        float dy = sector.worldAimPoint.y - fighter.getLocation().y;
        float distAim = (float) Math.sqrt(dx * dx + dy * dy);
        if (distAim < 1f) return false;

        float aimDirX = dx / distAim;
        float aimDirY = dy / distAim;
        float desiredFacing = CombatPhysicsProfile.fastAtan2Deg(aimDirY, aimDirX);

        float rawTgtRad = (target != null) ? CombatPhysicsProfile.resolvePhysicalHullRadius(target) : 0f;
        float targetRad = (rawTgtRad > 1f) ? rawTgtRad : 90f;
        float maxWepRange = computeMaxStrikeWeaponRange(fighter);
        float minStandoffFloor = Math.max(targetRad + 185f, 340f);
        float minInnerDiveFloor = Math.max(targetRad + 95f, 235f);

        // Inbound-Only Gate: never pull a craft that has completed its pass (POST_ATTACK_RUN) or is flying outbound
        // past/away from the target ship back into the enemy hull center!
        boolean postAttackRun = (fFlags != null && fFlags.hasFlag(AIFlags.POST_ATTACK_RUN));
        float fFacing = fighter.getFacing();
        float noseDotAim = CombatPhysicsProfile.fastCosDeg(fFacing) * aimDirX + CombatPhysicsProfile.fastSinDeg(fFacing) * aimDirY;
        Vector2f vel = fighter.getVelocity();
        float spd = (vel != null) ? (float) Math.sqrt(vel.x * vel.x + vel.y * vel.y) : 0f;
        float velDotAim = (vel != null && spd > 15f) ? ((vel.x * aimDirX + vel.y * aimDirY) / spd) : noseDotAim;
        boolean outboundPastTarget = postAttackRun
                || (noseDotAim < -0.10f && velDotAim < 0.0f)
                || (dEnemy <= Math.max(targetRad + 340f, 520f) && noseDotAim < 0.20f && velDotAim < 0.15f);

        if (outboundPastTarget || dEnemy <= minInnerDiveFloor) {
            if (fFlags != null) {
                fFlags.unsetFlag(AIFlags.DO_NOT_BACK_OFF);
                fFlags.unsetFlag(AIFlags.MOVEMENT_DEST);
                if (dEnemy <= minInnerDiveFloor) {
                    fFlags.setFlag(AIFlags.BACK_OFF, DivisionCommanderAI.FLAG_TTL);
                }
            }
            if (findFriendlyBlockingStrikeLineOfFire(fighter, target, sector.worldAimPoint) != null) {
                fighter.blockCommandForOneFrame(ShipCommand.FIRE);
                return true;
            }
            return false;
        }

        // Spec 02 SC-INV-08 & SC-INV-09: NEVER set MOVEMENT_DEST onto sector.worldAimPoint or short forward points!
        if (fFlags != null) {
            fFlags.unsetFlag(AIFlags.MOVEMENT_DEST);
            if (dEnemy > minStandoffFloor && hasUnguidedOrdnance) {
                fFlags.setFlag(AIFlags.DO_NOT_BACK_OFF, DivisionCommanderAI.FLAG_TTL);
            } else {
                fFlags.unsetFlag(AIFlags.DO_NOT_BACK_OFF);
            }
        }

        boolean isWingLeaderOrSolo = (fighter.getWing() == null
                || fighter.getWing().getLeader() == null
                || !fighter.getWing().getLeader().isAlive()
                || fighter.getWing().getLeader() == fighter);
        boolean isStrong = (aoaCorrection != VoidstrikeAoaCorrection.LOW);
        float maxDampDist = isStrong ? Math.max(880f, maxWepRange * 0.96f) : Math.max(650f, maxWepRange * 0.78f);
        float angleDiff = shortestAngleDiffDeg(fighter.getFacing(), desiredFacing);

        // Friendly-Fire Prevention & Clear-Lane Sidestep:
        ShipAPI blockingAlly = findFriendlyBlockingStrikeLineOfFire(fighter, target, sector.worldAimPoint);
        if (blockingAlly != null && blockingAlly.getLocation() != null) {
            fighter.blockCommandForOneFrame(ShipCommand.FIRE);
            if (isWingLeaderOrSolo) {
                float rightX = aimDirY;
                float rightY = -aimDirX;
                float relAx = blockingAlly.getLocation().x - fighter.getLocation().x;
                float relAy = blockingAlly.getLocation().y - fighter.getLocation().y;
                float signedLat = relAx * rightX + relAy * rightY;
                float skirtSign;
                if (Math.abs(signedLat) > 40f) {
                    skirtSign = (signedLat > 0f) ? -1f : 1f;
                } else {
                    String parityKey = (fighter.getWing() != null && fighter.getWing().getLeader() != null
                            && fighter.getWing().getLeader().getId() != null)
                            ? fighter.getWing().getLeader().getId()
                            : (fighter.getId() != null ? fighter.getId() : "0");
                    skirtSign = ((parityKey.hashCode() & 1) == 0) ? -1f : 1f;
                }
                boolean driftBomb = hasDriftBombOrdnance(fighter);
                float allyRad = Math.max(40f, CombatPhysicsProfile.resolvePhysicalShieldOrHullRadius(blockingAlly));
                float clearDist = allyRad + (driftBomb ? 135f : 105f);
                Vector2f rawClearGoal = new Vector2f(
                        blockingAlly.getLocation().x + rightX * skirtSign * clearDist + aimDirX * 220f,
                        blockingAlly.getLocation().y + rightY * skirtSign * clearDist + aimDirY * 220f);
                Vector2f clearCarrot = projectFlyThroughCarrot(
                        fighter.getLocation(), rawClearGoal, aimDirX, aimDirY, FLY_THROUGH_CARROT_LEAD_UNITS);
                if (fFlags != null) {
                    fFlags.setFlag(AIFlags.MOVEMENT_DEST, DivisionCommanderAI.FLAG_TTL, clearCarrot);
                }
                steerFighterTowardPoint60Hz(fighter, clearCarrot, true);
            }
            return true;
        }

        if (isWingLeaderOrSolo && dEnemy <= maxDampDist) {
            // Spec 02 SC-INV-08: Always engage at 100% forward speed on inbound attack run!
            fighter.giveCommand(ShipCommand.ACCELERATE, null, 0);
            fighter.blockCommandForOneFrame(ShipCommand.DECELERATE);
            fighter.blockCommandForOneFrame(ShipCommand.ACCELERATE_BACKWARDS);

            if (hasUnguidedOrdnance) {
                float maxTurnRate = Math.max(110f, fighter.getMaxTurnRate() > 0f ? fighter.getMaxTurnRate() : 150f);
                float turnAccel = fighter.getTurnAcceleration() > 0f ? fighter.getTurnAcceleration() : (maxTurnRate * 2.4f);
                float angVel = fighter.getAngularVelocity();
                float stopLeadDeg = (angVel * Math.abs(angVel)) / Math.max(40f, 2.0f * turnAccel);
                float leadDiff = angleDiff - stopLeadDeg;

                if (isStrong) {
                    if (leadDiff > 1.5f) {
                        fighter.giveCommand(ShipCommand.TURN_LEFT, null, 0);
                        fighter.blockCommandForOneFrame(ShipCommand.TURN_RIGHT);
                    } else if (leadDiff < -1.5f) {
                        fighter.giveCommand(ShipCommand.TURN_RIGHT, null, 0);
                        fighter.blockCommandForOneFrame(ShipCommand.TURN_LEFT);
                    }
                    // Trim heavy sideways slip ONLY when |vLeftOfAim| > 14 su/s, NEVER blocking evasive RCS inside deadband!
                    if (vel != null) {
                        float vLeftOfAim = vel.x * (-aimDirY) + vel.y * aimDirX;
                        if (vLeftOfAim > 14f) {
                            fighter.giveCommand(ShipCommand.STRAFE_RIGHT, null, 0);
                        } else if (vLeftOfAim < -14f) {
                            fighter.giveCommand(ShipCommand.STRAFE_LEFT, null, 0);
                        }
                    }
                } else {
                    if (leadDiff > 6.0f) {
                        fighter.giveCommand(ShipCommand.TURN_LEFT, null, 0);
                    } else if (leadDiff < -6.0f) {
                        fighter.giveCommand(ShipCommand.TURN_RIGHT, null, 0);
                    }
                }
            }
        }

        // Fire-Gate Discipline under STRONG AoA: hold unguided torpedo/rocket release on the wing leader when
        // significantly off-boresight (> 16 deg) outside standoff release floor (dEnemy > 420u), never muting wingmen!
        if (isWingLeaderOrSolo && isStrong && hasUnguidedOrdnance && Math.abs(angleDiff) > 16.0f && dEnemy > 420f) {
            fighter.blockCommandForOneFrame(ShipCommand.FIRE);
            return true;
        }

        // Standoff On-Boresight Trigger Release: launch ordnance immediately upon entering maximum weapon range!
        float alignGateDeg = isStrong ? 12.0f : 18.0f;
        float releaseEnvelope = maxWepRange + targetRad * 0.90f;
        if (Math.abs(angleDiff) <= alignGateDeg && dEnemy <= releaseEnvelope) {
            fighter.giveCommand(ShipCommand.FIRE, sector.worldAimPoint, 0);
            fighter.giveCommand(ShipCommand.FIRE, sector.worldAimPoint, 1);
            fighter.giveCommand(ShipCommand.FIRE, sector.worldAimPoint, 2);
        }
        return false;
    }

    public static boolean hasGuidedStrikeMunitions(ShipAPI fighter) {
        if (fighter == null || fighter.getAllWeapons() == null) return false;
        for (WeaponAPI w : fighter.getAllWeapons()) {
            if (w == null || w.isDecorative() || w.isPermanentlyDisabled()) continue;
            if (w.usesAmmo() && w.getAmmo() <= 0) continue;
            String wid = w.getId() != null ? w.getId().toLowerCase(Locale.ROOT) : "";
            if (wid.contains("atropos") || wid.contains("sabot") || wid.contains("harpoon")
                    || wid.contains("swarmer") || wid.contains("salamander") || wid.contains("gorgon")
                    || wid.contains("gazer") || wid.contains("pilum") || wid.contains("locust")
                    || wid.contains("breach") || wid.contains("heatseeker") || wid.contains("squall")
                    || wid.contains("dragon") || wid.contains("hydra")) {
                return true;
            }
        }
        return false;
    }

    public static boolean hasDriftBombOrdnance(ShipAPI fighter) {
        if (fighter == null || fighter.getAllWeapons() == null) return false;
        for (WeaponAPI w : fighter.getAllWeapons()) {
            if (w == null || w.isDecorative() || w.isPermanentlyDisabled()) continue;
            if (w.usesAmmo() && w.getAmmo() <= 0) continue;
            if (w.getSpec() != null && w.getSpec().getAIHints() != null
                    && w.getSpec().getAIHints().contains(AIHints.BOMB)) {
                // Guided torpedoes/missiles (e.g. Dagger Atropos, Khopesh/Longbow/Trident Sabot/Harpoon/Gorgon)
                // sometimes carry AIHints.BOMB for bomber-AI behavior; they steer around friendlies and must NOT
                // be classified as unguided drift-bombs!
                String wid = w.getId() != null ? w.getId().toLowerCase(Locale.ROOT) : "";
                if (wid.contains("atropos") || wid.contains("sabot") || wid.contains("harpoon")
                        || wid.contains("swarmer") || wid.contains("salamander") || wid.contains("gorgon")
                        || wid.contains("gazer") || wid.contains("pilum") || wid.contains("locust")
                        || wid.contains("breach") || wid.contains("heatseeker") || wid.contains("squall")
                        || wid.contains("dragon") || wid.contains("hydra")) {
                    continue;
                }
                return true;
            }
        }
        return false;
    }

    /**
     * Checks whether any friendly non-fighter combat ship lies inside {@code fighter}'s strike ordnance line-of-fire
     * toward {@code aimPoint} / {@code target} — testing both instant geometric corridor clearance (along both the
     * aim vector and the fighter's physical nose bore) and predictive closest-approach over the projectile's flight
     * time {@code t in [0.06s, tImpact]} against moving friendly ships (such as flanking frigates or brawling capitals).
     * Returns the closest blocking friendly ship, or {@code null} if the firing lane is clear.
     */
    public static ShipAPI findFriendlyBlockingStrikeLineOfFire(
            ShipAPI fighter,
            ShipAPI target,
            Vector2f aimPoint) {
        if (fighter == null || fighter.getLocation() == null) return null;
        Vector2f p0 = fighter.getLocation();
        Vector2f goal = (aimPoint != null)
                ? aimPoint
                : ((target != null) ? target.getLocation() : null);
        if (goal == null) return null;

        float dx = goal.x - p0.x;
        float dy = goal.y - p0.y;
        float distAim = (float) Math.sqrt(dx * dx + dy * dy);
        if (distAim < 1f) return null;
        float aimDirX = dx / distAim;
        float aimDirY = dy / distAim;

        float fFacing = fighter.getFacing();
        float boreX = CombatPhysicsProfile.fastCosDeg(fFacing);
        float boreY = CombatPhysicsProfile.fastSinDeg(fFacing);

        float dTargetCenter = (target != null && target.getLocation() != null)
                ? DivisionUiWidgets.distance(p0, target.getLocation())
                : distAim;
        float rawTgtRad = (target != null) ? CombatPhysicsProfile.resolvePhysicalHullRadius(target) : 0f;
        float targetRad = (rawTgtRad > 1f) ? rawTgtRad : 85f;
        boolean isDriftBomb = hasDriftBombOrdnance(fighter);
        boolean isUnguided = isDriftBomb || hasUnguidedStrikeMunitions(fighter);
        boolean guidedOnly = !isUnguided && hasGuidedStrikeMunitions(fighter);
        if (guidedOnly) {
            // Guided homing torpedoes/missiles (Dagger Atropos, Longbow Sabot, Harpoon, etc.) steer around friendlies
            // and never collide with friendly shields in Starsector — never freeze guided bombers behind the screen!
            return null;
        }
        float maxBlockProj = Math.max(85f, dTargetCenter - targetRad * (isDriftBomb ? 0.12f : 0.45f));
        float margin = isDriftBomb ? 95f : (isUnguided ? 65f : 18f);

        float vpX;
        float vpY;
        float tImpact;
        if (isDriftBomb) {
            float fvX = (fighter.getVelocity() != null) ? fighter.getVelocity().x : 0f;
            float fvY = (fighter.getVelocity() != null) ? fighter.getVelocity().y : 0f;
            vpX = fvX + boreX * 70f;
            vpY = fvY + boreY * 70f;
            float effSpd = Math.max(110f, (float) Math.sqrt(vpX * vpX + vpY * vpY));
            tImpact = Math.min(3.2f, maxBlockProj / effSpd);
        } else {
            float projSpd = computeStrikeProjectileSpeed(fighter);
            vpX = aimDirX * projSpd;
            vpY = aimDirY * projSpd;
            tImpact = Math.min(2.6f, maxBlockProj / Math.max(240f, projSpd));
        }

        ShipAPI parentCarrier = (fighter.getWing() != null) ? fighter.getWing().getSourceShip() : null;
        List<ShipAPI> allies = collectFriendlyCombatShipsForOwner(fighter.getOwner());
        ShipAPI closestBlocker = null;
        float closestProj = Float.MAX_VALUE;

        for (ShipAPI ally : allies) {
            if (ally == null || ally == fighter || ally == target || !ally.isAlive() || ally.isHulk() || ally.isFighter()) {
                continue;
            }
            if (ally.isPhased() || ally.getLocation() == null) continue;

            float relX = ally.getLocation().x - p0.x;
            float relY = ally.getLocation().y - p0.y;
            float projAim = relX * aimDirX + relY * aimDirY;
            if (ally == parentCarrier && projAim <= 35f) continue;

            float rawColRad = Math.max(35f, CombatPhysicsProfile.resolvePhysicalHullRadius(ally));
            ShieldAPI sh = ally.getShield();
            float allyBaseRad = (sh != null && sh.isOn())
                    ? Math.max(rawColRad * 0.85f, sh.getRadius())
                    : (rawColRad * 0.82f);
            float safeRad = allyBaseRad + margin;

            float perpAim = Math.abs(-relX * aimDirY + relY * aimDirX);
            boolean blocksAimRay = projAim > -20f && projAim <= maxBlockProj && perpAim < safeRad;

            float projBore = relX * boreX + relY * boreY;
            float perpBore = Math.abs(-relX * boreY + relY * boreX);
            boolean blocksBoreRay = projBore > -15f && projBore <= maxBlockProj && perpBore < (allyBaseRad + margin * 0.90f);

            boolean blocksMovingPath = false;
            if (!blocksAimRay && !blocksBoreRay && projAim > -75f && projAim <= maxBlockProj + 220f) {
                float vaX = (ally.getVelocity() != null) ? ally.getVelocity().x : 0f;
                float vaY = (ally.getVelocity() != null) ? ally.getVelocity().y : 0f;
                float vrX = vaX - vpX;
                float vrY = vaY - vpY;
                float vrSq = vrX * vrX + vrY * vrY;
                if (vrSq > 1f) {
                    float tStar = -(relX * vrX + relY * vrY) / vrSq;
                    if (tStar >= 0.06f && tStar <= tImpact) {
                        float cx = relX + vrX * tStar;
                        float cy = relY + vrY * tStar;
                        float minD = (float) Math.sqrt(cx * cx + cy * cy);
                        blocksMovingPath = minD < (allyBaseRad + margin * 0.85f);
                    }
                }
            }

            if (blocksAimRay || blocksBoreRay || blocksMovingPath) {
                float sortProj = Math.max(0f, projAim);
                if (sortProj < closestProj) {
                    closestProj = sortProj;
                    closestBlocker = ally;
                }
            }
        }
        return closestBlocker;
    }

    /**
     * 60 Hz per-frame strike craft gunnery & multi-axis dogleg updater.
     * Ensures off-boresight fire-gating (`blockCommandForOneFrame(ShipCommand.FIRE)`), lateral slip velocity
     * damping, and nose slewing execute on every combat frame rather than only on 2 Hz C2 ticks.
     */
    public static void advanceEveryFrameStrikeCraftGunnery(
            CombatEngineAPI engine,
            BattleGroupState playerGroup,
            BattleGroupState alliedAiGroup,
            BattleGroupState enemyGroup,
            float now) {
        if (engine != null && engine.getElapsedInLastFrame() > 0f) {
            currentFrameDt = Math.min(0.05f, engine.getElapsedInLastFrame());
        } else if (Global.getCombatEngine() != null && Global.getCombatEngine().getElapsedInLastFrame() > 0f) {
            currentFrameDt = Math.min(0.05f, Global.getCombatEngine().getElapsedInLastFrame());
        } else {
            currentFrameDt = 0.033f;
        }
        if (engine != null) {
            lastVoidstrikeUpdateEngine = engine;
        }
        if (playerGroup != null) lastVoidstrikePlayerGroup = playerGroup;
        if (alliedAiGroup != null) lastVoidstrikeAlliedGroup = alliedAiGroup;
        if (enemyGroup != null) lastVoidstrikeEnemyGroup = enemyGroup;

        frameCachedCombatShipsSide0 = buildLiveCombatShipsForOwner(0);
        frameCachedCombatShipsSide1 = buildLiveCombatShipsForOwner(1);
        cachedVisibleEnemiesTime0 = -999f;
        cachedVisibleEnemiesTime1 = -999f;
        try {
            advanceGroupStrikeCraftEveryFrame(playerGroup, now);
            advanceGroupStrikeCraftEveryFrame(alliedAiGroup, now);
            advanceGroupStrikeCraftEveryFrame(enemyGroup, now);
        } finally {
            frameCachedCombatShipsSide0 = null;
            frameCachedCombatShipsSide1 = null;
            cachedVisibleEnemiesTime0 = -999f;
            cachedVisibleEnemiesTime1 = -999f;
        }
    }

    private static void advanceGroupStrikeCraftEveryFrame(BattleGroupState group, float now) {
        if (group == null || group.divisions == null || group.isPassiveOpposingView) return;
        List<DivisionState> divs = group.divisions;
        for (int dIdx = 0, dLen = divs.size(); dIdx < dLen; dIdx++) {
            DivisionState div = divs.get(dIdx);
            if (div == null || div.members == null || div.members.isEmpty()) continue;
            ShipAPI focusEnemyShip = null;
            boolean focusResolved = false;
            int aliveIdx = 0;
            List<ShipAPI> members = div.members;
            for (int i = 0, n = members.size(); i < n; i++) {
                ShipAPI carrier = members.get(i);
                if (carrier == null || !carrier.isAlive() || carrier.isHulk() || carrier.isExpired()) continue;
                int cIdx = aliveIdx++;
                if (!isCarrierUnderDivisionFighterControl(carrier)) continue;
                if (carrier.getAllWings() == null || carrier.getAllWings().isEmpty()) continue;
                if (!focusResolved) {
                    focusEnemyShip = resolveVoidstrikeFocusShip(div);
                    focusResolved = true;
                }
                dressShipStrikeCraftInFormation(carrier, cIdx, focusEnemyShip, div, group, now);
            }
        }
    }

    public static int computeShipVoidstrikeBiasRank(
            ShipAPI ship,
            PermanentDivisionManager.VoidstrikeTargetingBias bias,
            boolean focusCarriers) {
        if (ship == null) return 0;
        PermanentDivisionManager.VoidstrikeTargetingBias effBias = bias != null
                ? bias
                : PermanentDivisionManager.VoidstrikeTargetingBias.CRUISERS_AND_CAPITALS;
        ShipAPI.HullSize hs = ship.getHullSize();
        boolean isCap = (hs == ShipAPI.HullSize.CAPITAL_SHIP);
        boolean isCruiser = (hs == ShipAPI.HullSize.CRUISER);
        boolean isCv = ship.getNumFighterBays() > 0 && !ship.isFighter();

        int rank;
        switch (effBias) {
            case FREE_SELECTION:
                rank = (focusCarriers && isCv) ? 20 : 10;
                break;
            case CRUISERS_AND_CAPITALS:
                if (isCap || isCruiser) {
                    rank = (focusCarriers && isCv) ? 40 : 30;
                } else {
                    rank = (focusCarriers && isCv) ? 20 : 5;
                }
                break;
            case CAPITALS_FIRST:
            default:
                if (isCap) {
                    rank = (focusCarriers && isCv) ? 50 : 40;
                } else if (isCruiser) {
                    rank = (focusCarriers && isCv) ? 35 : 20;
                } else {
                    rank = (focusCarriers && isCv) ? 15 : 5;
                }
                break;
        }
        return rank;
    }

    public static ShipAPI resolveVoidstrikeFocusShip(DivisionState div) {
        if (div != null && div.underDirectStrikeCraftOrder && div.directStrikeCraftTargetShip != null) {
            ShipAPI ordered = div.directStrikeCraftTargetShip;
            CombatEngineAPI eng = (lastVoidstrikeUpdateEngine != null)
                    ? lastVoidstrikeUpdateEngine
                    : Global.getCombatEngine();
            if (ordered.isAlive() && !ordered.isHulk() && !ordered.isFighter()
                    && OtcAI.isShipVisibleToSide(eng, div.side, ordered)) {
                return ordered;
            }
        }
        DivisionState scTargetDiv = div != null ? div.getEffectiveStrikeCraftTargetEnemyDivision() : null;
        if (scTargetDiv == null) return null;
        CombatEngineAPI activeEngine = (lastVoidstrikeUpdateEngine != null)
                ? lastVoidstrikeUpdateEngine
                : Global.getCombatEngine();
        PermanentDivisionManager.VoidstrikeTargetingBias bias = div.voidstrikeTargetingBias != null
                ? div.voidstrikeTargetingBias
                : PermanentDivisionManager.VoidstrikeTargetingBias.CRUISERS_AND_CAPITALS;
        boolean focusCarriers = div.voidstrikeFocusCarriers;
        ShipAPI flag = scTargetDiv.flagship;
        boolean flagAlive = flag != null && flag.isAlive() && !flag.isHulk() && !flag.isFighter()
                && OtcAI.isShipVisibleToSide(activeEngine, div.side, flag);
        if (bias == PermanentDivisionManager.VoidstrikeTargetingBias.FREE_SELECTION && !focusCarriers) {
            if (flagAlive) return flag;
        }
        List<ShipAPI> enemyMembers = scTargetDiv.members;
        if (enemyMembers == null || enemyMembers.isEmpty()) {
            return flagAlive ? flag : null;
        }
        ShipAPI best = null;
        int bestRank = -1;
        for (int i = 0, n = enemyMembers.size(); i < n; i++) {
            ShipAPI s = enemyMembers.get(i);
            if (s == null || !s.isAlive() || s.isHulk() || s.isExpired() || s.isFighter()) continue;
            if (!OtcAI.isShipVisibleToSide(activeEngine, div.side, s)) continue;
            int r = computeShipVoidstrikeBiasRank(s, bias, focusCarriers);
            if (s == flag) r += 1; // Prefer flagship as tie-breaker within the same doctrinal bias tier
            if (r > bestRank) {
                bestRank = r;
                best = s;
            }
        }
        if (best != null) return best;
        return flagAlive ? flag : null;
    }

    // =========================================================================
    // Voidstrike Instantiation, Multi-Division Merging & Lifecycle Tracking
    // =========================================================================

    static class WingStrikeCandidate {
        final int side;
        final String wingKey;
        final String divisionId;
        final DivisionState division;
        final String targetKey;
        final DivisionState targetDivision;
        final ShipAPI targetShip;
        final boolean isBomberWing;
        final Vector2f targetPos;
        final List<ShipAPI> activeFighters;
        final Vector2f center;

        WingStrikeCandidate(
                int side,
                String wingKey,
                String divisionId,
                DivisionState division,
                String targetKey,
                DivisionState targetDivision,
                ShipAPI targetShip,
                boolean isBomberWing,
                Vector2f targetPos,
                List<ShipAPI> activeFighters,
                Vector2f center) {
            this.side = side;
            this.wingKey = wingKey;
            this.divisionId = divisionId;
            this.division = division;
            this.targetKey = targetKey;
            this.targetDivision = targetDivision;
            this.targetShip = targetShip;
            this.isBomberWing = isBomberWing;
            this.targetPos = targetPos;
            this.activeFighters = activeFighters;
            this.center = center;
        }
    }

    public static List<VoidstrikeRecord> getActiveVoidstrikes() {
        return Collections.unmodifiableList(activeVoidstrikes);
    }

    public static int getNextVoidstrikeNumberForSide(int side) {
        int idx = (side == VOIDSTRIKE_SIDE_ALLIED) ? 2 : ((side == VOIDSTRIKE_SIDE_ENEMY) ? 1 : 0);
        return nextVoidstrikeNumberBySide[idx];
    }

    public static String getLastCulminationReasonForSide(int side) {
        int idx = (side == VOIDSTRIKE_SIDE_ALLIED) ? 2 : ((side == VOIDSTRIKE_SIDE_ENEMY) ? 1 : 0);
        return lastCulminationReasonBySide[idx];
    }

    private static void recordAndLogVoidstrikeCulminated(int side, int voidstrikeNumber, String reason, float now) {
        int idx = (side == VOIDSTRIKE_SIDE_ALLIED) ? 2 : ((side == VOIDSTRIKE_SIDE_ENEMY) ? 1 : 0);
        lastCulminationReasonBySide[idx] = reason;
        DivisionCombatLog.logVoidstrikeCulminated(side, voidstrikeNumber, reason, now);
    }

    /**
     * Evaluates all airborne strike craft across Player (side=0), Enemy (side=1), and Allied (side=2) battle groups:
     *  - Individual sides (Player, Enemy, Allies) maintain separate Voidstrike counters.
     *  - Instantiates and registers Voidstrikes for strike craft groups assigned an enemy target.
     *  - Merges multi-division strike craft attacking the same target (or flying within 1450u) into ONE Voidstrike.
     *  - Updates the live centroid ("Voidstrike #" position) of each active Voidstrike.
     *  - Removes a Voidstrike as soon as its strike craft begin returning to their carrier(s), causing
     *    "Voidstrike #" to disappear and the next instantiated Voidstrike to use the incremented counter.
     *  - Preserves existing Voidstrike identity across temporary Fog-of-War occlusion or brief target switches
     *    so the Voidstrike counter never runs away to 120+.
     */
    /**
     * Lightweight 60+ FPS render-loop helper: updates live fighter positions for active Voidstrikes in O(K)
     * every frame so "Voidstrike #" labels glide smoothly, while throttling full wing-clustering scans to ~7 Hz.
     */
    public static void refreshVoidstrikesForRender(
            CombatEngineAPI engine,
            BattleGroupState playerGroup,
            BattleGroupState alliedAiGroup,
            BattleGroupState enemyGroup,
            float now) {
        if (engine != lastVoidstrikeUpdateEngine || Math.abs(now - lastVoidstrikeUpdateTime) >= 0.45f) {
            updateVoidstrikes(engine, playerGroup, alliedAiGroup, enemyGroup, now);
            return;
        }
        if (activeVoidstrikes.isEmpty()) return;
        FogOfWarAPI playerFog = engine != null ? engine.getFogOfWar(0) : null;
        for (VoidstrikeRecord rec : activeVoidstrikes) {
            if (rec == null || rec.activeFighters.isEmpty()) continue;
            float sx = 0f, sy = 0f;
            int cnt = 0;
            float vsx = 0f, vsy = 0f;
            int vcnt = 0;
            for (ShipAPI fm : rec.activeFighters) {
                if (fm == null || !fm.isAlive() || fm.isHulk() || fm.isExpired()) continue;
                sx += fm.getLocation().x;
                sy += fm.getLocation().y;
                cnt++;
                if (rec.side != VOIDSTRIKE_SIDE_ENEMY || playerFog == null || playerFog.isVisible(fm)) {
                    vsx += fm.getLocation().x;
                    vsy += fm.getLocation().y;
                    vcnt++;
                }
            }
            if (cnt > 0) {
                rec.center.set(sx / cnt, sy / cnt);
            }
            if (rec.side != VOIDSTRIKE_SIDE_ENEMY) {
                rec.visibleToPlayer = cnt > 0;
                rec.visibleCenter.set(rec.center);
            } else {
                rec.visibleToPlayer = vcnt > 0;
                if (vcnt > 0) {
                    rec.visibleCenter.set(vsx / vcnt, vsy / vcnt);
                }
            }
        }
    }

    public static void updateVoidstrikes(
            CombatEngineAPI engine,
            BattleGroupState playerGroup,
            BattleGroupState alliedAiGroup,
            BattleGroupState enemyGroup,
            float now) {

        lastVoidstrikeUpdateEngine = engine;
        lastVoidstrikeUpdateTime = now;
        lastVoidstrikePlayerGroup = playerGroup;
        lastVoidstrikeAlliedGroup = alliedAiGroup;
        lastVoidstrikeEnemyGroup = enemyGroup;

        List<WingStrikeCandidate> candidatesPlayer = new ArrayList<>();
        List<WingStrikeCandidate> candidatesEnemy = new ArrayList<>();
        List<WingStrikeCandidate> candidatesAllied = new ArrayList<>();
        Set<String> visitedWingKeys = new HashSet<>();
        Set<String> returningWingKeys = new HashSet<>();

        Set<String> activeWingKeysSnapshot = new HashSet<>();
        for (VoidstrikeRecord rec : activeVoidstrikes) {
            if (rec != null) {
                activeWingKeysSnapshot.addAll(rec.participatingWingKeys);
            }
        }
        for (VoidstrikeRecord rec : recentVoidstrikeHistory) {
            if (rec != null && (now - rec.lastActiveTime) <= 1.25f) {
                activeWingKeysSnapshot.addAll(rec.participatingWingKeys);
            }
        }

        collectWingStrikeCandidatesFromGroup(
                playerGroup, VOIDSTRIKE_SIDE_PLAYER, enemyGroup, visitedWingKeys, activeWingKeysSnapshot, returningWingKeys, candidatesPlayer);
        collectWingStrikeCandidatesFromGroup(
                alliedAiGroup, VOIDSTRIKE_SIDE_ALLIED, enemyGroup, visitedWingKeys, activeWingKeysSnapshot, returningWingKeys, candidatesAllied);
        collectWingStrikeCandidatesFromGroup(
                enemyGroup, VOIDSTRIKE_SIDE_ENEMY, playerGroup, visitedWingKeys, activeWingKeysSnapshot, returningWingKeys, candidatesEnemy);

        // Also scan any unassigned carrier hulls in engine.getShips() so standalone carriers still register Voidstrikes,
        // and cache alive fighters once for O(F) local air-superiority checks.
        cachedAliveFighters.clear();
        if (engine != null && engine.getShips() != null) {
            for (ShipAPI ship : engine.getShips()) {
                if (ship == null || !ship.isAlive() || ship.isHulk()) continue;
                if (ship.isFighter()) {
                    cachedAliveFighters.add(ship);
                    continue;
                }
                if (ship.getAllWings() == null || ship.getAllWings().isEmpty()) continue;
                int side;
                DivisionState div = null;
                if (ship.getOwner() == 0) {
                    if (playerGroup != null && playerGroup.isPassiveOpposingView && !ship.isAlly()) continue;
                    if (alliedAiGroup != null && alliedAiGroup.isPassiveOpposingView && ship.isAlly()) continue;
                    if (playerGroup != null) div = playerGroup.shipIdToDivision.get(ship.getId());
                    if (div != null) {
                        side = VOIDSTRIKE_SIDE_PLAYER;
                    } else if (alliedAiGroup != null && alliedAiGroup.shipIdToDivision.containsKey(ship.getId())) {
                        div = alliedAiGroup.shipIdToDivision.get(ship.getId());
                        side = VOIDSTRIKE_SIDE_ALLIED;
                    } else {
                        side = ship.isAlly() ? VOIDSTRIKE_SIDE_ALLIED : VOIDSTRIKE_SIDE_PLAYER;
                    }
                } else {
                    if (enemyGroup != null && enemyGroup.isPassiveOpposingView) continue;
                    side = VOIDSTRIKE_SIDE_ENEMY;
                    if (enemyGroup != null) div = enemyGroup.shipIdToDivision.get(ship.getId());
                }
                BattleGroupState opp = (side == VOIDSTRIKE_SIDE_ENEMY) ? playerGroup : enemyGroup;
                List<WingStrikeCandidate> targetList = (side == VOIDSTRIKE_SIDE_PLAYER)
                        ? candidatesPlayer
                        : (side == VOIDSTRIKE_SIDE_ALLIED ? candidatesAllied : candidatesEnemy);
                collectWingStrikeCandidatesFromCarrier(
                        ship,
                        div,
                        side,
                        opp,
                        visitedWingKeys,
                        activeWingKeysSnapshot,
                        returningWingKeys,
                        targetList);
            }
        }

        FogOfWarAPI playerFog = (engine != null) ? engine.getFogOfWar(0) : null;
        reconcileVoidstrikesForSide(VOIDSTRIKE_SIDE_PLAYER, candidatesPlayer, returningWingKeys, playerFog, now);
        reconcileVoidstrikesForSide(VOIDSTRIKE_SIDE_ALLIED, candidatesAllied, returningWingKeys, playerFog, now);
        reconcileVoidstrikesForSide(VOIDSTRIKE_SIDE_ENEMY, candidatesEnemy, returningWingKeys, playerFog, now);
    }

    static void collectWingStrikeCandidatesFromGroup(
            BattleGroupState group,
            int side,
            BattleGroupState opposingGroup,
            Set<String> visitedWingKeys,
            Set<String> activeWingKeysSnapshot,
            Set<String> returningWingKeys,
            List<WingStrikeCandidate> outCandidates) {
        if (group == null || group.divisions == null || group.isPassiveOpposingView) return;
        for (DivisionState div : group.divisions) {
            if (div == null) continue;
            for (ShipAPI carrier : div.getAliveMembers()) {
                collectWingStrikeCandidatesFromCarrier(
                        carrier,
                        div,
                        side,
                        opposingGroup,
                        visitedWingKeys,
                        activeWingKeysSnapshot,
                        returningWingKeys,
                        outCandidates);
            }
        }
    }

    static void collectWingStrikeCandidatesFromCarrier(
            ShipAPI carrier,
            DivisionState div,
            int side,
            BattleGroupState opposingGroup,
            Set<String> visitedWingKeys,
            Set<String> activeWingKeysSnapshot,
            Set<String> returningWingKeys,
            List<WingStrikeCandidate> outCandidates) {
        if (carrier == null || !carrier.isAlive() || carrier.isHulk() || carrier.isExpired()) return;
        List<com.fs.starfarer.api.combat.FighterWingAPI> wings = carrier.getAllWings();
        if (wings == null || wings.isEmpty()) return;
        if (div != null && !isCarrierUnderDivisionFighterControl(carrier)) {
            for (int wIdx = 0; wIdx < wings.size(); wIdx++) {
                String wk = carrier.getId() + "#wing_" + wIdx;
                visitedWingKeys.add(wk);
                returningWingKeys.add(wk);
            }
            return;
        }

        // Emergency-Only Pullback: only discard a carrier's strike wings as returning when the carrier/division is
        // in a genuine emergency pullback or post-culmination egress with no armed craft still pressing downrange!
        DivisionModel.DivisionIntentType scIntent = div != null ? div.getEffectiveStrikeCraftIntent() : null;
        DivisionState scTargetEnemyDiv = div != null ? div.getEffectiveStrikeCraftTargetEnemyDivision() : null;
        boolean stagingOrStriking = div != null
                && scTargetEnemyDiv != null
                && (scIntent == DivisionModel.DivisionIntentType.MARSHAL_FOR_STRIKE
                || scIntent == DivisionModel.DivisionIntentType.LAUNCH_ALPHA_STRIKE
                || scIntent == DivisionModel.DivisionIntentType.LAUNCH_DECKLOAD_STRIKE
                || scIntent == DivisionModel.DivisionIntentType.FLY_CYCLIC_STRIKES
                || div.voidstrikeStage == 1
                || div.voidstrikeStage == 2);
        boolean armedDownrange = hasArmedStrikeCraftCommittedDownrange(div);
        boolean emergencyRecall = div != null && div.voidstrikeEmergencyRecallActive;
        boolean carrierPullingBack = emergencyRecall
                || (!armedDownrange && ((div != null && div.voidstrikeEgressActive)
                || (carrier.isPullBackFighters() && !stagingOrStriking)
                || (div != null && scTargetEnemyDiv == null && (scIntent == DivisionModel.DivisionIntentType.HOLD_IN_RESERVE
                || scIntent == DivisionModel.DivisionIntentType.BREAK_OFF_AND_RETIRE
                || scIntent == DivisionModel.DivisionIntentType.HAUL_OUT_TO_VENT))));
        if (carrierPullingBack) {
            for (int wIdx = 0; wIdx < wings.size(); wIdx++) {
                returningWingKeys.add(carrier.getId() + "#wing_" + wIdx);
            }
            return;
        }

        for (int wIdx = 0; wIdx < wings.size(); wIdx++) {
            com.fs.starfarer.api.combat.FighterWingAPI wing = wings.get(wIdx);
            if (wing == null) continue;
            String wingKey = carrier.getId() + "#wing_" + wIdx;
            if (!visitedWingKeys.add(wingKey)) continue;
            if (isSupportEscortOnlyWing(carrier, wing)
                    || (div != null && isWingReservedForCap(div, carrier, wing, wIdx))) {
                returningWingKeys.add(wingKey);
                continue;
            }

            List<ShipAPI> members = wing.getWingMembers();
            if (members == null || members.isEmpty()) continue;

            boolean isBomberWing = (wing.getSpec() != null && wing.getSpec().isBomber())
                    || (wing.getRole() == com.fs.starfarer.api.loading.WingRole.BOMBER);
            List<ShipAPI> nonReturningFighters = new ArrayList<>(members.size());
            float sumX = 0f;
            float sumY = 0f;
            ShipAPI fighterAssignedEnemy = null;

            for (ShipAPI f : members) {
                if (f == null || !f.isAlive() || f.isHulk() || f.isExpired()) continue;
                boolean hasUnexpended = hasUnexpendedStrikeOrdnance(f, isBomberWing);
                // If an armed bomber was prematurely marked returning by vanilla while not in emergency recall, cancel return!
                if (wing.isReturning(f) && !emergencyRecall && stagingOrStriking) {
                    boolean finiteAmmoCraft = isBomberWing || hasFiniteAmmoStrikeWeapons(f);
                    boolean refitTimerOk = f.getFighterTimeBeforeRefit() <= 0f || f.getFighterTimeBeforeRefit() > 2.5f;
                    if (finiteAmmoCraft && hasUnexpended && f.getHullLevel() >= 0.20f && !f.isLanding() && refitTimerOk) {
                        cancelPrematureFighterReturn(wing, f);
                    }
                }
                // When strike craft are returning to refit/land, or when a bomber has expended all of its strike ordnance,
                // they are no longer part of the active inbound strike package!
                if (wing.isReturning(f) || (isBomberWing && !hasUnexpended)) continue;
                nonReturningFighters.add(f);
                sumX += f.getLocation().x;
                sumY += f.getLocation().y;

                if (fighterAssignedEnemy == null) {
                    ShipAPI st = f.getShipTarget();
                    if (st != null && st.isAlive() && !st.isHulk() && st.getOwner() != carrier.getOwner()) {
                        fighterAssignedEnemy = st;
                    } else if (f.getAIFlags() != null) {
                        Object mt = f.getAIFlags().getCustom(com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.MANEUVER_TARGET);
                        if (mt instanceof ShipAPI) {
                            ShipAPI mst = (ShipAPI) mt;
                            if (mst.isAlive() && !mst.isHulk() && mst.getOwner() != carrier.getOwner()) {
                                fighterAssignedEnemy = mst;
                            }
                        }
                    }
                }
            }

            // If all fighters in the wing are returning (or destroyed), this wing is not on a Voidstrike
            if (nonReturningFighters.isEmpty()) {
                returningWingKeys.add(wingKey);
                if (div != null) {
                    div.culminatedVoidstrikeWingKeys.remove(wingKey);
                }
                continue;
            }

            Vector2f wingCenter = new Vector2f(
                    sumX / nonReturningFighters.size(),
                    sumY / nonReturningFighters.size());

            // Resolve assigned enemy target (from fighter target, carrier fighter target, carrier target, or division target)
            ShipAPI targetEnemyShip = fighterAssignedEnemy;
            if (targetEnemyShip == null && carrier.getAIFlags() != null) {
                Object cft = carrier.getAIFlags().getCustom(com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.CARRIER_FIGHTER_TARGET);
                if (cft instanceof ShipAPI) {
                    ShipAPI s = (ShipAPI) cft;
                    if (s.isAlive() && !s.isHulk() && s.getOwner() != carrier.getOwner()) {
                        targetEnemyShip = s;
                    }
                }
                if (targetEnemyShip == null) {
                    Object mt = carrier.getAIFlags().getCustom(com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.MANEUVER_TARGET);
                    if (mt instanceof ShipAPI) {
                        ShipAPI s = (ShipAPI) mt;
                        if (s.isAlive() && !s.isHulk() && s.getOwner() != carrier.getOwner()) {
                            targetEnemyShip = s;
                        }
                    }
                }
            }
            if (targetEnemyShip == null) {
                ShipAPI ct = carrier.getShipTarget();
                if (ct != null && ct.isAlive() && !ct.isHulk() && ct.getOwner() != carrier.getOwner()) {
                    targetEnemyShip = ct;
                }
            }

            // Map any fighter target (or enemy ship target) up to its parent enemy division so brief fighter-to-fighter
            // target switches during a dogfight never fragment or re-instantiate a new Voidstrike!
            DivisionState targetEnemyDiv = (scTargetEnemyDiv != null && scTargetEnemyDiv.isCombatEffective())
                    ? scTargetEnemyDiv
                    : null;
            if (targetEnemyDiv == null && targetEnemyShip != null && opposingGroup != null && opposingGroup.shipIdToDivision != null) {
                ShipAPI lookupShip = targetEnemyShip;
                if (lookupShip.isFighter() && lookupShip.getWing() != null && lookupShip.getWing().getSourceShip() != null) {
                    lookupShip = lookupShip.getWing().getSourceShip();
                }
                targetEnemyDiv = opposingGroup.shipIdToDivision.get(lookupShip.getId());
            }

            // A Voidstrike requires an assigned enemy target (targetEnemyDiv or targetEnemyShip)
            if (targetEnemyDiv == null && targetEnemyShip == null) continue;

            // Top-down instantiation gate (Division -> Carrier): a Voidstrike is a strike SORTIE the division commander
            // ordered, not "any fighter that happens to have a target". Escort/CSP/sweep/recon wings dogfighting near
            // their own line, and point-defence interceptors, are ordinary air activity and never open a Voidstrike.
            if (!isStrikeSortieOrdered(div, wing)) continue;

            // Prevent defensive carrier-escort wings or Stage 0 deck-orbiting wings right on top of their own carrier
            // from registering as an active downrange Voidstrike before they marshal/depart:
            boolean alreadyActive = activeWingKeysSnapshot != null && activeWingKeysSnapshot.contains(wingKey);
            float distFromCarrier = DivisionUiWidgets.distance(wingCenter, carrier.getLocation());
            if (div != null) {
                if (scIntent == DivisionModel.DivisionIntentType.FLY_COMBAT_SPACE_PATROL) {
                    if (targetEnemyShip == null || (!alreadyActive && distFromCarrier < 260f)) {
                        continue;
                    }
                }
                if (div.voidstrikeCoordination == VoidstrikeCoordinationMode.COORDINATED
                        && (div.voidstrikeStage == 0
                        || div.voidstrikeStage == 1
                        || scIntent == DivisionModel.DivisionIntentType.MARSHAL_FOR_STRIKE)
                        && !alreadyActive) {
                    continue;
                }
            }

            // Normalize targetKey to the enemy Division ID whenever known (or to the parent carrier of an enemy fighter)
            // so target key remains rock-solid throughout the entire strike sortie!
            String targetKey;
            if (targetEnemyDiv != null) {
                targetKey = "DIV:" + targetEnemyDiv.id;
            } else if (targetEnemyShip != null
                    && targetEnemyShip.isFighter()
                    && targetEnemyShip.getWing() != null
                    && targetEnemyShip.getWing().getSourceShip() != null) {
                targetKey = "SHIP:" + targetEnemyShip.getWing().getSourceShip().getId();
            } else {
                targetKey = "SHIP:" + targetEnemyShip.getId();
            }

            // Clear per-wing culmination lock if the division switched targets, or once the division has physically
            // completed egress recovery (!div.voidstrikeEgressActive) and the wing is back inside the carrier's
            // recovery/marshalling envelope (or all craft returned/refitted on deck at line 978).
            if (div != null) {
                if (!div.voidstrikeEgressActive
                        && div.culminatedVoidstrikeTargetKey != null && !div.culminatedVoidstrikeTargetKey.equals(targetKey)) {
                    div.culminatedVoidstrikeWingKeys.clear();
                    div.culminatedVoidstrikeTargetKey = null;
                }
                if (!div.voidstrikeEgressActive && (div.voidstrikeStage == 1 || distFromCarrier <= 320f)) {
                    div.culminatedVoidstrikeWingKeys.remove(wingKey);
                }
                if (div.culminatedVoidstrikeWingKeys.contains(wingKey)) {
                    continue;
                }
            }

            Vector2f resolvedTargetPos = null;
            if (targetEnemyShip != null && targetEnemyShip.getLocation() != null) {
                resolvedTargetPos = new Vector2f(targetEnemyShip.getLocation());
            } else if (targetEnemyDiv != null) {
                if (targetEnemyDiv.centroid.x != 0f || targetEnemyDiv.centroid.y != 0f) {
                    resolvedTargetPos = new Vector2f(targetEnemyDiv.centroid);
                } else if (targetEnemyDiv.flagship != null && targetEnemyDiv.flagship.getLocation() != null) {
                    resolvedTargetPos = new Vector2f(targetEnemyDiv.flagship.getLocation());
                }
            }
            String divId = (div != null && div.id != null) ? div.id : ("SHIP_DIV:" + carrier.getId());

            outCandidates.add(new WingStrikeCandidate(
                    side,
                    wingKey,
                    divId,
                    div,
                    targetKey,
                    targetEnemyDiv,
                    targetEnemyShip,
                    isBomberWing,
                    resolvedTargetPos,
                    nonReturningFighters,
                    wingCenter));
        }
    }

    private static boolean hasArmedStrikeOrdnanceInCandidate(WingStrikeCandidate wc) {
        if (wc == null || wc.activeFighters == null) return false;
        for (ShipAPI cf : wc.activeFighters) {
            if (cf != null && cf.isAlive() && !cf.isHulk() && hasUnexpendedStrikeOrdnance(cf, wc.isBomberWing)) {
                return true;
            }
        }
        return false;
    }

    private static VoidstrikeRecord resolveLockedOwnerRecordForCandidate(
            WingStrikeCandidate wc,
            List<VoidstrikeRecord> existingForSide) {
        if (wc == null || wc.wingKey == null || existingForSide == null) return null;
        for (int i = 0; i < existingForSide.size(); i++) {
            VoidstrikeRecord ex = existingForSide.get(i);
            if (ex == null) continue;
            if (ex.completedRearmedWingKeys.contains(wc.wingKey)) continue;
            boolean inManifest = ex.committedWingKeys.contains(wc.wingKey)
                    || ex.participatingWingKeys.contains(wc.wingKey);
            if (!inManifest) continue;
            // Spec 02 SC-INV-06: If a bomber wing already expended its ordnance on this Voidstrike and has now
            // refitted/rearmed back at its carrier with fresh strike ammo, graduate it out of Voidstrike N so its
            // new sortie forms/joins Voidstrike N+1!
            if (wc.isBomberWing
                    && ex.expendedBomberWingKeys.contains(wc.wingKey)
                    && hasArmedStrikeOrdnanceInCandidate(wc)) {
                ex.completedRearmedWingKeys.add(wc.wingKey);
                continue;
            }
            return ex;
        }
        return null;
    }

    private static void refreshVoidstrikeRecruitmentLocks(List<VoidstrikeRecord> existingForSide, float now) {
        if (existingForSide == null) return;
        for (int i = 0; i < existingForSide.size(); i++) {
            VoidstrikeRecord ex = existingForSide.get(i);
            if (ex == null) continue;
            if (ex.pushCommitTime < 0f) {
                ex.pushCommitTime = (ex.createdTime >= 0f) ? ex.createdTime : now;
            }
            if (ex.committedWingKeys.isEmpty() && !ex.participatingWingKeys.isEmpty()) {
                ex.committedWingKeys.addAll(ex.participatingWingKeys);
            }
            if (ex.reachedTarget || (now - ex.pushCommitTime) > VOIDSTRIKE_RECRUITMENT_WINDOW_SEC) {
                ex.recruitmentClosed = true;
            }
        }
    }

    static void reconcileVoidstrikesForSide(
            int side,
            List<WingStrikeCandidate> candidates,
            Set<String> returningWingKeys,
            FogOfWarAPI playerFog,
            float now) {

        List<VoidstrikeRecord> existingForSide = drainExistingAndRecentVoidstrikesForSide(side, now);
        refreshVoidstrikeRecruitmentLocks(existingForSide, now);
        List<List<WingStrikeCandidate>> mergedClusters = clusterWingStrikeCandidates(side, candidates, existingForSide);

        boolean[] existingUsed = new boolean[existingForSide.size()];
        List<VoidstrikeRecord> updatedForSide = new ArrayList<>(mergedClusters.size());
        int sideIdx = (side == VOIDSTRIKE_SIDE_ALLIED) ? 2 : ((side == VOIDSTRIKE_SIDE_ENEMY) ? 1 : 0);

        for (List<WingStrikeCandidate> cluster : mergedClusters) {
            Set<String> clusterWingKeys = new java.util.LinkedHashSet<>();
            Set<String> clusterBomberWingKeys = new java.util.LinkedHashSet<>();
            Set<String> clusterDivIds = new java.util.LinkedHashSet<>();
            Set<DivisionState> clusterDivs = new java.util.LinkedHashSet<>();
            List<ShipAPI> clusterFighters = new ArrayList<>();
            String primaryTargetKey = cluster.get(0).targetKey;
            Vector2f primaryTargetPos = cluster.get(0).targetPos;
            VoidstrikeRecord clusterLockedOwner = null;

            float sumX = 0f, sumY = 0f, visSumX = 0f, visSumY = 0f;
            int visCount = 0;
            for (WingStrikeCandidate wc : cluster) {
                clusterWingKeys.add(wc.wingKey);
                if (wc.isBomberWing) clusterBomberWingKeys.add(wc.wingKey);
                clusterDivIds.add(wc.divisionId);
                if (wc.division != null) clusterDivs.add(wc.division);
                if (primaryTargetPos == null && wc.targetPos != null) primaryTargetPos = wc.targetPos;
                if (clusterLockedOwner == null) {
                    clusterLockedOwner = resolveLockedOwnerRecordForCandidate(wc, existingForSide);
                }
                for (ShipAPI f : wc.activeFighters) {
                    clusterFighters.add(f);
                    sumX += f.getLocation().x;
                    sumY += f.getLocation().y;
                    if (side != VOIDSTRIKE_SIDE_ENEMY || playerFog == null || playerFog.isVisible(f)) {
                        visSumX += f.getLocation().x;
                        visSumY += f.getLocation().y;
                        visCount++;
                    }
                }
            }
            if (clusterFighters.isEmpty()) continue;

            boolean isVisibleToPlayer = (side != VOIDSTRIKE_SIDE_ENEMY) || (visCount > 0);
            Vector2f clusterCenter = new Vector2f(sumX / clusterFighters.size(), sumY / clusterFighters.size());
            Vector2f clusterVisCenter = (visCount > 0)
                    ? new Vector2f(visSumX / visCount, visSumY / visCount)
                    : new Vector2f(clusterCenter);
            float spread = 0f;
            for (ShipAPI f : clusterFighters) {
                spread += DivisionUiWidgets.distance(f.getLocation(), clusterCenter);
            }
            spread /= clusterFighters.size();

            VoidstrikeRecord matched = findBestMatchingVoidstrikeRecord(
                    existingForSide, existingUsed, clusterLockedOwner,
                    clusterWingKeys, clusterDivIds, primaryTargetKey, clusterCenter, now);

            boolean hasSplitWingsOrMultiAxis = hasSplitWingsOrMultiAxisGeometry(clusterDivs);
            float cohScale = Math.max(1f, CombatPhysicsProfile.getFighterRangeScale(null) * 0.55f);
            float baseCohRad = SORTIE_COHESION_RADIUS * cohScale;
            float effectiveCohesionRadius = hasSplitWingsOrMultiAxis
                    ? (baseCohRad * 1.85f + Math.max(0, clusterDivs.size() - 1) * 520f * cohScale)
                    : baseCohRad;

            int expectedFullCraft = 0;
            FighterWingAPI seenW0 = null;
            FighterWingAPI seenW1 = null;
            FighterWingAPI seenW2 = null;
            for (int fi = 0, fn = clusterFighters.size(); fi < fn; fi++) {
                ShipAPI cf = clusterFighters.get(fi);
                FighterWingAPI fw = (cf != null) ? cf.getWing() : null;
                if (fw == null || fw == seenW0 || fw == seenW1 || fw == seenW2) continue;
                if (seenW0 == null) seenW0 = fw;
                else if (seenW1 == null) seenW1 = fw;
                else if (seenW2 == null) seenW2 = fw;
                expectedFullCraft += (fw.getSpec() != null) ? Math.max(1, fw.getSpec().getNumFighters()) : 1;
            }
            boolean depletedRemnant = expectedFullCraft >= 5 && clusterFighters.size() <= 2;

            if (matched == null) {
                if (clusterWingKeys.size() < 2 || clusterFighters.size() < 2 || depletedRemnant) continue;
                if (clusterFighters.size() >= 3 && spread > effectiveCohesionRadius) continue;
                int assignedNumber = (side == VOIDSTRIKE_SIDE_ENEMY && !isVisibleToPlayer)
                        ? 0
                        : claimSortieNumber(clusterDivs, updatedForSide, existingForSide, sideIdx);
                matched = new VoidstrikeRecord(side, assignedNumber, primaryTargetKey);
                matched.createdTime = now;
                matched.pushCommitTime = now;
            } else if (!matched.reachedTarget
                    && (clusterWingKeys.size() < 2 || clusterFighters.size() < 2 || depletedRemnant)) {
                // If an outbound strike wave is shot down in transit to a single squadron or lone surviving craft
                // before ever reaching target arrival range, dissolve & reclaim its uncommitted sortie number
                // so a 1-squadron / 1-craft straggler never announces a formal Voidstrike terminal attack run!
                reclaimUncommittedSortieNumber(matched, updatedForSide, existingForSide);
                continue;
            } else if (matched.voidstrikeNumber <= 0 && (side != VOIDSTRIKE_SIDE_ENEMY || isVisibleToPlayer)) {
                if (clusterWingKeys.size() < 2 || clusterFighters.size() < 2 || depletedRemnant) continue;
                if (clusterFighters.size() >= 3 && spread > effectiveCohesionRadius) continue;
                matched.voidstrikeNumber = claimSortieNumber(clusterDivs, updatedForSide, existingForSide, sideIdx);
                if (matched.createdTime < 0f) matched.createdTime = now;
                if (matched.pushCommitTime < 0f) matched.pushCommitTime = now;
            }

            boolean previousObjectiveEliminated = matched.targetKey != null
                    && !matched.targetKey.equals(primaryTargetKey)
                    && isVoidstrikeObjectiveEliminated(matched);

            if (matched.createdTime < 0f) matched.createdTime = now;
            if (matched.pushCommitTime < 0f) matched.pushCommitTime = matched.createdTime;
            if (spread <= effectiveCohesionRadius) matched.achievedCohesion = true;

            updateSubWingCentersAndDoctrinalCount(matched, cluster, clusterDivs, hasSplitWingsOrMultiAxis);
            DivisionState primaryTargetDiv = findPrimaryTargetDivision(cluster);
            ShipAPI primaryTargetShip = findPrimaryTargetShip(cluster);

            boolean anyWingInStagingHold = false;
            boolean anyEmergencyRecall = false;
            for (DivisionState d : clusterDivs) {
                if (d == null) continue;
                if (d.voidstrikeEmergencyRecallActive) anyEmergencyRecall = true;
                if (d.voidstrikeCoordination == VoidstrikeCoordinationMode.COORDINATED
                        && (d.voidstrikeStage == 0 || d.voidstrikeStage == 1
                        || d.getEffectiveStrikeCraftIntent() == DivisionModel.DivisionIntentType.MARSHAL_FOR_STRIKE)) {
                    anyWingInStagingHold = true;
                }
            }
            if (anyWingInStagingHold && !matched.reachedTarget) {
                matched.createdTime = now;
                matched.pushCommitTime = now;
            }
            if (anyEmergencyRecall) matched.emergencyRecallTriggered = true;

            // Spec 02 SC-INV-06: Record manifest while recruitment is open; freeze manifest once push window closes!
            if (!matched.recruitmentClosed) {
                matched.committedWingKeys.addAll(clusterWingKeys);
                if (!anyWingInStagingHold
                        && (matched.reachedTarget || (now - matched.pushCommitTime) >= VOIDSTRIKE_RECRUITMENT_WINDOW_SEC)) {
                    matched.recruitmentClosed = true;
                }
            }

            updateInitialWaveBomberExpenditure(matched, cluster, clusterBomberWingKeys, returningWingKeys, now);
            updateVoidstrikeRecordPackageMetrics(
                    matched, cluster, clusterDivs, clusterFighters, clusterCenter, primaryTargetPos, primaryTargetDiv, now);
            checkStrikePackageArrivalAndLog(
                    side, matched, cluster, clusterWingKeys, clusterDivs, clusterFighters,
                    clusterCenter, primaryTargetKey, primaryTargetPos, primaryTargetDiv, now);
            if (matched.reachedTarget) {
                matched.recruitmentClosed = true;
            }

            String culminationReason = evaluateVoidstrikeCulminationReason(
                    matched, cluster, clusterWingKeys, clusterBomberWingKeys, clusterDivs, clusterFighters,
                    returningWingKeys, clusterCenter, primaryTargetPos, primaryTargetDiv,
                    spread, effectiveCohesionRadius, anyEmergencyRecall, previousObjectiveEliminated, now);
            if (culminationReason != null) {
                matched.culminationReason = culminationReason;
                Set<DivisionState> egressDivs = new java.util.LinkedHashSet<>(matched.participatingDivisions);
                egressDivs.addAll(clusterDivs);
                Set<String> allSortieWingKeys = new java.util.LinkedHashSet<>(matched.committedWingKeys);
                allSortieWingKeys.addAll(matched.participatingWingKeys);
                allSortieWingKeys.addAll(clusterWingKeys);
                for (DivisionState d : egressDivs) {
                    if (d != null) {
                        d.culminatedVoidstrikeTargetKey = primaryTargetKey;
                        d.culminatedVoidstrikeWingKeys.addAll(allSortieWingKeys);
                        beginVoidstrikeEgress(d, now);
                    }
                }
                releaseSortieNumber(matched);
                if (matched.voidstrikeNumber > 0) {
                    recordAndLogVoidstrikeCulminated(side, matched.voidstrikeNumber, culminationReason, now);
                }
                continue;
            }

            if (matched.voidstrikeNumber > 0) {
                for (DivisionState d : clusterDivs) {
                    if (d != null && !d.voidstrikeEgressActive) {
                        d.activeVoidstrikeSortieNumber = matched.voidstrikeNumber;
                    }
                }
            }
            matched.targetKey = primaryTargetKey;
            matched.targetDivision = primaryTargetDiv;
            matched.targetShip = primaryTargetShip;
            matched.participatingDivisionIds.clear();
            matched.participatingDivisionIds.addAll(clusterDivIds);
            for (DivisionState d : matched.participatingDivisions) {
                if (d != null && d.id != null) matched.participatingDivisionIds.add(d.id);
            }
            matched.participatingDivisions.addAll(clusterDivs);
            matched.participatingWingKeys.clear();
            matched.participatingWingKeys.addAll(clusterWingKeys);
            matched.activeFighters.clear();
            matched.activeFighters.addAll(clusterFighters);
            matched.center.set(clusterCenter);
            matched.visibleCenter.set(clusterVisCenter);
            matched.visibleToPlayer = isVisibleToPlayer && (matched.voidstrikeNumber > 0);
            if (isVisibleToPlayer || matched.voidstrikeNumber > 0) {
                matched.lastActiveTime = now;
            }
            updatedForSide.add(matched);
        }

        reconcileUnmatchedVoidstrikeLeftovers(side, existingForSide, existingUsed, returningWingKeys, updatedForSide, now);
        activeVoidstrikes.addAll(updatedForSide);
    }

    private static List<List<WingStrikeCandidate>> clusterWingStrikeCandidates(
            int side,
            List<WingStrikeCandidate> candidates,
            List<VoidstrikeRecord> existingForSide) {
        int n = candidates.size();
        VoidstrikeRecord[] lockedOwners = new VoidstrikeRecord[n];
        for (int i = 0; i < n; i++) {
            lockedOwners[i] = resolveLockedOwnerRecordForCandidate(candidates.get(i), existingForSide);
        }
        boolean[] visited = new boolean[n];
        List<List<WingStrikeCandidate>> mergedClusters = new ArrayList<>();
        float clusterScale = Math.max(1.0f, CombatPhysicsProfile.getWeaponRangeScale(lastVoidstrikeUpdateEngine) * 0.75f);
        float maxCenterMergeDist = 1150f * clusterScale;
        float maxSeedMergeDist = 1350f * clusterScale;
        float maxTargetMergeDist = 1800f * clusterScale;
        for (int i = 0; i < n; i++) {
            if (visited[i]) continue;
            List<WingStrikeCandidate> cluster = new ArrayList<>();
            cluster.add(candidates.get(i));
            VoidstrikeRecord clusterOwner = lockedOwners[i];
            visited[i] = true;

            boolean addedAny = true;
            while (addedAny) {
                addedAny = false;
                for (int j = 0; j < n; j++) {
                    if (visited[j]) continue;
                    WingStrikeCandidate candJ = candidates.get(j);
                    VoidstrikeRecord ownerJ = lockedOwners[j];

                    // Spec 02 SC-INV-06: Enforce closed-manifest wave separation!
                    if (clusterOwner != null && ownerJ != null) {
                        if (clusterOwner == ownerJ) {
                            cluster.add(candJ);
                            visited[j] = true;
                            addedAny = true;
                        }
                        continue;
                    }
                    if (clusterOwner != null && clusterOwner.recruitmentClosed) {
                        continue;
                    }
                    if (ownerJ != null && ownerJ.recruitmentClosed) {
                        continue;
                    }
                    if (clusterOwner != null && clusterOwner.completedRearmedWingKeys.contains(candJ.wingKey)) {
                        continue;
                    }
                    if (ownerJ != null) {
                        boolean anyCompletedInOwnerJ = false;
                        for (WingStrikeCandidate m : cluster) {
                            if (ownerJ.completedRearmedWingKeys.contains(m.wingKey)) {
                                anyCompletedInOwnerJ = true;
                                break;
                            }
                        }
                        if (anyCompletedInOwnerJ) continue;
                    }

                    boolean shouldMerge = false;
                    float distSeed = DivisionUiWidgets.distance(cluster.get(0).center, candJ.center);
                    for (WingStrikeCandidate member : cluster) {
                        float distCenters = DivisionUiWidgets.distance(member.center, candJ.center);
                        boolean sameDiv = member.divisionId.equals(candJ.divisionId);
                        boolean sameTarget = member.targetKey.equals(candJ.targetKey);
                        boolean adjacentTargetsSameWave = member.targetPos != null && candJ.targetPos != null
                                && DivisionUiWidgets.distance(member.targetPos, candJ.targetPos) <= maxTargetMergeDist
                                && distCenters <= maxSeedMergeDist * 1.35f;
                        // Unowned / freshly departing wings only merge when physically departing within the same wave span
                        boolean withinDepartureWaveSpan = distCenters <= maxSeedMergeDist * 1.45f;
                        if (withinDepartureWaveSpan && (sameDiv || sameTarget || adjacentTargetsSameWave
                                || (distCenters <= maxCenterMergeDist && distSeed <= maxSeedMergeDist))) {
                            shouldMerge = true;
                            break;
                        }
                    }
                    if (shouldMerge) {
                        cluster.add(candJ);
                        if (clusterOwner == null && ownerJ != null) {
                            clusterOwner = ownerJ;
                        }
                        visited[j] = true;
                        addedAny = true;
                    }
                }
            }
            mergedClusters.add(cluster);
        }
        return mergedClusters;
    }

    private static List<VoidstrikeRecord> drainExistingAndRecentVoidstrikesForSide(int side, float now) {
        List<VoidstrikeRecord> existingForSide = new ArrayList<>();
        Iterator<VoidstrikeRecord> it = activeVoidstrikes.iterator();
        while (it.hasNext()) {
            VoidstrikeRecord rec = it.next();
            if (rec.side == side) {
                existingForSide.add(rec);
                it.remove();
            }
        }
        Iterator<VoidstrikeRecord> histIt = recentVoidstrikeHistory.iterator();
        while (histIt.hasNext()) {
            VoidstrikeRecord hRec = histIt.next();
            if ((now - hRec.lastActiveTime) > 1.25f) {
                if (hRec.voidstrikeNumber > 0 && (hRec.reachedTarget || hRec.emergencyRecallTriggered)) {
                    if (hRec.culminationReason == null) {
                        String reason;
                        if (hRec.emergencyRecallTriggered) {
                            reason = "emergency recall";
                        } else if (isVoidstrikeObjectiveEliminated(hRec)) {
                            reason = "objective destroyed";
                        } else {
                            reason = "lost local advantage";
                        }
                        hRec.culminationReason = reason;
                        recordAndLogVoidstrikeCulminated(hRec.side, hRec.voidstrikeNumber, reason, now);
                    }
                    releaseSortieNumber(hRec);
                } else if (hRec.voidstrikeNumber > 0) {
                    reclaimUncommittedSortieNumber(hRec, null, existingForSide);
                }
                histIt.remove();
            } else if (hRec.side == side) {
                existingForSide.add(hRec);
                histIt.remove();
            }
        }
        return existingForSide;
    }

    private static boolean isVoidstrikeObjectiveEliminated(VoidstrikeRecord rec) {
        if (rec == null) return false;
        if (rec.targetDivision != null) {
            return !rec.targetDivision.isCombatEffective();
        }
        if (rec.targetShip != null) {
            return !rec.targetShip.isAlive() || rec.targetShip.isHulk() || rec.targetShip.isRetreating();
        }
        return false;
    }

    private static ShipAPI findPrimaryTargetShip(List<WingStrikeCandidate> cluster) {
        for (WingStrikeCandidate wc : cluster) {
            if (wc.targetShip != null) return wc.targetShip;
        }
        return null;
    }

    private static VoidstrikeRecord findBestMatchingVoidstrikeRecord(
            List<VoidstrikeRecord> existingForSide,
            boolean[] existingUsed,
            VoidstrikeRecord clusterLockedOwner,
            Set<String> clusterWingKeys,
            Set<String> clusterDivIds,
            String primaryTargetKey,
            Vector2f clusterCenter,
            float now) {
        if (clusterLockedOwner != null) {
            int ownerIdx = existingForSide.indexOf(clusterLockedOwner);
            if (ownerIdx >= 0 && !existingUsed[ownerIdx]) {
                // Spec 02 SC-INV-06: An airborne roster-locked wave NEVER clones itself into Voidstrike N+1
                // when C2 redirects its target or after it eliminates its prior target division!
                existingUsed[ownerIdx] = true;
                return clusterLockedOwner;
            }
        }

        float clusterScale = Math.max(1.0f, CombatPhysicsProfile.getWeaponRangeScale(lastVoidstrikeUpdateEngine) * 0.75f);
        float maxRecruitDist = 1450f * clusterScale;
        VoidstrikeRecord matched = null;
        int bestMatchIdx = -1;
        int bestMatchPriority = -1;
        for (int eIdx = 0; eIdx < existingForSide.size(); eIdx++) {
            if (existingUsed[eIdx]) continue;
            VoidstrikeRecord ex = existingForSide.get(eIdx);
            // Spec 02 SC-INV-06: Closed Voidstrike waves NEVER recruit new clusters!
            if (ex.recruitmentClosed) continue;
            if (containsAny(clusterWingKeys, ex.completedRearmedWingKeys)) continue;

            boolean sharesDiv = containsAny(clusterDivIds, ex.participatingDivisionIds);
            boolean sameTarget = ex.targetKey != null && ex.targetKey.equals(primaryTargetKey);
            boolean closeCenter = DivisionUiWidgets.distance(ex.center, clusterCenter) <= maxRecruitDist;
            if (closeCenter && (sameTarget || sharesDiv)) {
                int prio = (sharesDiv ? 2 : 0) + (sameTarget ? 1 : 0);
                if (matched == null
                        || prio > bestMatchPriority
                        || (prio == bestMatchPriority && ex.voidstrikeNumber > 0
                        && (matched.voidstrikeNumber <= 0 || ex.voidstrikeNumber < matched.voidstrikeNumber))) {
                    matched = ex;
                    bestMatchIdx = eIdx;
                    bestMatchPriority = prio;
                }
            }
        }
        if (bestMatchIdx >= 0) {
            existingUsed[bestMatchIdx] = true;
        }
        return matched;
    }

    private static boolean hasSplitWingsOrMultiAxisGeometry(Set<DivisionState> clusterDivs) {
        if (clusterDivs.size() > 1) return true;
        for (DivisionState cd : clusterDivs) {
            if (cd != null && (cd.voidstrikeSplitMode != VoidstrikeSplitMode.UNIFIED
                    || cd.voidstrikeAttackGeometry != VoidstrikeAttackGeometry.DIRECT_ASSAULT)) {
                return true;
            }
        }
        return false;
    }

    private static DivisionState findPrimaryTargetDivision(List<WingStrikeCandidate> cluster) {
        for (WingStrikeCandidate wc : cluster) {
            if (wc.targetDivision != null) return wc.targetDivision;
        }
        return null;
    }

    private static void updateSubWingCentersAndDoctrinalCount(
            VoidstrikeRecord matched,
            List<WingStrikeCandidate> cluster,
            Set<DivisionState> clusterDivs,
            boolean hasSplitWingsOrMultiAxis) {
        Set<String> distinctTargetShipIds = new HashSet<>();
        matched.subWingCenters.clear();
        for (WingStrikeCandidate wc : cluster) {
            if (wc.center != null) {
                boolean mergedSubCenter = false;
                for (Vector2f sc : matched.subWingCenters) {
                    if (DivisionUiWidgets.distance(sc, wc.center) <= 680f) {
                        sc.set((sc.x + wc.center.x) * 0.5f, (sc.y + wc.center.y) * 0.5f);
                        mergedSubCenter = true;
                        break;
                    }
                }
                if (!mergedSubCenter) {
                    matched.subWingCenters.add(new Vector2f(wc.center));
                }
            }
            for (ShipAPI cf : wc.activeFighters) {
                if (cf != null && cf.getShipTarget() != null && cf.getShipTarget().getId() != null) {
                    distinctTargetShipIds.add(cf.getShipTarget().getId());
                }
            }
        }
        matched.distinctTargetCount = Math.max(1, distinctTargetShipIds.size());
        int maxDoctrinalSubWings = 1;
        for (DivisionState cd : clusterDivs) {
            if (cd == null) continue;
            int divAxes = 1;
            if (cd.voidstrikeAttackGeometry == VoidstrikeAttackGeometry.ANVIL_CROSSFIRE
                    || cd.voidstrikeAttackGeometry == VoidstrikeAttackGeometry.PINCER_ENVELOPMENT) {
                divAxes = 2;
            }
            if (cd.voidstrikeSplitMode == VoidstrikeSplitMode.SPLIT_AXES) {
                divAxes = Math.max(divAxes, cd.voidstrikeAttackGeometry == VoidstrikeAttackGeometry.DIRECT_ASSAULT ? 3 : 2);
            } else if (cd.voidstrikeSplitMode == VoidstrikeSplitMode.SPLIT_TARGETS) {
                divAxes = Math.max(divAxes, matched.distinctTargetCount);
            }
            if (divAxes > maxDoctrinalSubWings) {
                maxDoctrinalSubWings = divAxes;
            }
        }
        if (clusterDivs.size() > 1) {
            maxDoctrinalSubWings = Math.max(maxDoctrinalSubWings, Math.min(4, clusterDivs.size() * 2));
        }
        int rawSubWings = Math.min(maxDoctrinalSubWings, Math.max(1, matched.subWingCenters.size()));
        if (hasSplitWingsOrMultiAxis && cluster.size() >= 2 && maxDoctrinalSubWings >= 2) {
            rawSubWings = Math.max(2, rawSubWings);
        }
        matched.subWingCount = Math.min(cluster.size(), rawSubWings);
        matched.splitWingActive = hasSplitWingsOrMultiAxis && (cluster.size() >= 2);
    }

    private static boolean isBomberOrFiniteStrikeCraft(WingStrikeCandidate wc, ShipAPI cf) {
        return wc.isBomberWing
                || (cf.getWing() != null && ((cf.getWing().getSpec() != null && cf.getWing().getSpec().isBomber())
                || cf.getWing().getRole() == WingRole.BOMBER))
                || hasFiniteAmmoStrikeWeapons(cf);
    }

    private static void updateInitialWaveBomberExpenditure(
            VoidstrikeRecord matched,
            List<WingStrikeCandidate> cluster,
            Set<String> clusterBomberWingKeys,
            Set<String> returningWingKeys,
            float now) {
        if (!matched.reachedTarget || (now - matched.reachedTargetTime) <= 4.0f) {
            matched.initialBomberWingKeys.addAll(clusterBomberWingKeys);
            for (WingStrikeCandidate wc : cluster) {
                if (wc == null || wc.activeFighters == null) continue;
                for (ShipAPI cf : wc.activeFighters) {
                    if (cf == null || cf.getId() == null || !cf.isAlive() || cf.isHulk()) continue;
                    if (isBomberOrFiniteStrikeCraft(wc, cf)) {
                        matched.initialWaveBomberCraftIds.add(cf.getId());
                    }
                }
            }
        }
        if ((now - matched.createdTime) >= 2.0f && (!matched.initialBomberWingKeys.isEmpty() || !matched.initialWaveBomberCraftIds.isEmpty())) {
            if (returningWingKeys != null) {
                for (String wk : matched.initialBomberWingKeys) {
                    if (returningWingKeys.contains(wk)) {
                        matched.expendedBomberWingKeys.add(wk);
                    }
                }
            }
            Set<String> stillArmedInitialCraftIds = new HashSet<>();
            for (WingStrikeCandidate wc : cluster) {
                if (wc == null) continue;
                boolean anyStillArmed = false;
                if (wc.activeFighters != null) {
                    for (ShipAPI cf : wc.activeFighters) {
                        if (cf == null || !cf.isAlive() || cf.isHulk()) continue;
                        if (isBomberOrFiniteStrikeCraft(wc, cf) && hasUnexpendedStrikeOrdnance(cf, true)) {
                            anyStillArmed = true;
                            if (cf.getId() != null && matched.initialWaveBomberCraftIds.contains(cf.getId())) {
                                stillArmedInitialCraftIds.add(cf.getId());
                            }
                        }
                    }
                }
                if (!anyStillArmed && wc.wingKey != null && matched.initialBomberWingKeys.contains(wc.wingKey)) {
                    matched.expendedBomberWingKeys.add(wc.wingKey);
                }
            }
            for (String craftId : matched.initialWaveBomberCraftIds) {
                if (!stillArmedInitialCraftIds.contains(craftId)) {
                    matched.expendedWaveBomberCraftIds.add(craftId);
                }
            }
        }
    }

    private static void checkStrikePackageArrivalAndLog(
            int side,
            VoidstrikeRecord matched,
            List<WingStrikeCandidate> cluster,
            Set<String> clusterWingKeys,
            Set<DivisionState> clusterDivs,
            List<ShipAPI> clusterFighters,
            Vector2f clusterCenter,
            String primaryTargetKey,
            Vector2f primaryTargetPos,
            DivisionState primaryTargetDiv,
            float now) {
        float vanillaArrival = SORTIE_ARRIVAL_RADIUS
                + Math.min(280f, Math.max(0f, (matched.packageAvgReleaseRange - 450f) * 0.45f));
        float effectiveArrivalRadius = Math.max(vanillaArrival, matched.packageAvgReleaseRange + 260f);
        float nearArrivalRadius = Math.max(1650f, effectiveArrivalRadius + 550f);
        boolean arrivedAtTarget;
        if (matched.currentArmedBomberCount > 0) {
            int armedBombersInArrival = 0;
            int armedBombersNear = 0;
            for (WingStrikeCandidate wc : cluster) {
                if (wc == null || wc.activeFighters == null) continue;
                for (ShipAPI cf : wc.activeFighters) {
                    if (cf == null || cf.getLocation() == null) continue;
                    if (!isBomberOrFiniteStrikeCraft(wc, cf) || !hasUnexpendedStrikeOrdnance(cf, true)) continue;
                    float dTgt = computeMinDistToTargetEntity(cf.getLocation(), primaryTargetPos, primaryTargetDiv, cf.getShipTarget());
                    if (dTgt <= effectiveArrivalRadius) armedBombersInArrival++;
                    if (dTgt <= nearArrivalRadius) armedBombersNear++;
                }
            }
            float centerDist = computeMinDistToTargetEntity(clusterCenter, primaryTargetPos, primaryTargetDiv, null);
            arrivedAtTarget = armedBombersInArrival >= 1
                    && (armedBombersNear >= Math.max(1, Math.round(matched.currentArmedBomberCount * 0.35f))
                    || centerDist <= 1450f);
        } else {
            float centerDist = computeMinDistToTargetEntity(clusterCenter, primaryTargetPos, primaryTargetDiv, null);
            arrivedAtTarget = centerDist <= effectiveArrivalRadius;
            if (!arrivedAtTarget && !clusterFighters.isEmpty()) {
                int nearCount = 0;
                for (ShipAPI cf : clusterFighters) {
                    if (cf == null || cf.getLocation() == null) continue;
                    float dTgt = computeMinDistToTargetEntity(cf.getLocation(), primaryTargetPos, primaryTargetDiv, cf.getShipTarget());
                    if (dTgt <= effectiveArrivalRadius) nearCount++;
                }
                arrivedAtTarget = nearCount >= Math.max(1, Math.round(clusterFighters.size() * 0.35f));
            }
        }
        if (arrivedAtTarget && !matched.reachedTarget) {
            matched.reachedTarget = true;
            matched.reachedTargetTime = now;
            DivisionState leadDiv = !clusterDivs.isEmpty() ? clusterDivs.iterator().next() : null;
            if (leadDiv != null && matched.voidstrikeNumber > 0) {
                StringBuilder geomSb = new StringBuilder();
                for (DivisionState cd : clusterDivs) {
                    if (cd == null || cd.voidstrikeAttackGeometry == null) continue;
                    String gName = cd.voidstrikeAttackGeometry.displayName;
                    if (geomSb.indexOf(gName) < 0) {
                        if (geomSb.length() > 0) geomSb.append("+");
                        geomSb.append(gName);
                    }
                }
                String geomStr = geomSb.length() > 0 ? geomSb.toString() : "Direct";
                VoidstrikeSplitMode leadSplit = leadDiv.voidstrikeSplitMode != null
                        ? leadDiv.voidstrikeSplitMode
                        : VoidstrikeSplitMode.UNIFIED;
                Global.getLogger(VoidstrikeCoordinator.class).info(String.format(
                        Locale.ROOT,
                        "[DivisionAI] [Voidstrike Gunnery] %s %s terminal attack run on %s: Geometry=%s, Split=%s (subWings=%d, targets=%d), Gunnery=%s (span=%.0fu), AoA=%s, squadrons=%d, craft=%d, pkgMass=%.1f, effSpd=%.0f, passBudget=%.0fs",
                        side == VOIDSTRIKE_SIDE_ENEMY ? "Enemy" : (side == VOIDSTRIKE_SIDE_ALLIED ? "Allied" : "Player"),
                        matched.getDisplayLabel(),
                        primaryTargetDiv != null ? ("\"" + primaryTargetDiv.displayName + "\" [" + primaryTargetDiv.getTelemetryTag() + "]") : primaryTargetKey,
                        geomStr,
                        leadSplit.displayName,
                        matched.subWingCount,
                        matched.distinctTargetCount,
                        leadDiv.voidstrikeGunneryMode != null ? leadDiv.voidstrikeGunneryMode.displayName : "Precision",
                        leadDiv.lastVoidstrikeSpanWidth > 0f ? leadDiv.lastVoidstrikeSpanWidth : 180f,
                        leadDiv.voidstrikeAoaCorrection != null ? leadDiv.voidstrikeAoaCorrection.displayName : "Strong",
                        clusterWingKeys.size(),
                        clusterFighters.size(),
                        matched.maxEffectivePackageMass,
                        matched.effectivePackageSpeed,
                        matched.packageStrikePassTimeoutSec));
            }
        }
    }

    private static String evaluateVoidstrikeCulminationReason(
            VoidstrikeRecord matched,
            List<WingStrikeCandidate> cluster,
            Set<String> clusterWingKeys,
            Set<String> clusterBomberWingKeys,
            Set<DivisionState> clusterDivs,
            List<ShipAPI> clusterFighters,
            Set<String> returningWingKeys,
            Vector2f clusterCenter,
            Vector2f primaryTargetPos,
            DivisionState primaryTargetDiv,
            float spread,
            float effectiveCohesionRadius,
            boolean anyEmergencyRecall,
            boolean previousObjectiveEliminated,
            float now) {
        if (clusterFighters.size() > matched.peakFighterCount) {
            matched.peakFighterCount = clusterFighters.size();
        }
        if (previousObjectiveEliminated && matched.reachedTarget) {
            float exploitScale = Math.max(1.0f, CombatPhysicsProfile.getFighterRangeScale(lastVoidstrikeUpdateEngine) * 0.75f);
            float maxPostKillExploitDist = 2600f * exploitScale;
            float distNewTarget = computeMinDistToTargetEntity(clusterCenter, primaryTargetPos, primaryTargetDiv, null);
            if (distNewTarget > maxPostKillExploitDist) {
                return "objective destroyed";
            }
        }
        float sortieAge = now - matched.createdTime;
        boolean hadBombersInPackage = !matched.initialBomberWingKeys.isEmpty() || matched.initialArmedBomberCount > 0;
        boolean allInitialWaveWingsDelivered = false;
        if (matched.reachedTarget && (now - matched.reachedTargetTime) >= 12.0f) {
            if (!matched.initialWaveBomberCraftIds.isEmpty()
                    && matched.expendedWaveBomberCraftIds.containsAll(matched.initialWaveBomberCraftIds)) {
                allInitialWaveWingsDelivered = true;
            } else if (!matched.initialBomberWingKeys.isEmpty() && !matched.expendedBomberWingKeys.isEmpty()) {
                allInitialWaveWingsDelivered = true;
                for (String wk : matched.initialBomberWingKeys) {
                    if (!matched.expendedBomberWingKeys.contains(wk) && clusterWingKeys.contains(wk)) {
                        allInitialWaveWingsDelivered = false;
                        break;
                    }
                }
            }
        }
        boolean bombersDeliveredAndReturning = hadBombersInPackage
                && (matched.currentArmedBomberCount == 0
                || allInitialWaveWingsDelivered
                || (!matched.initialBomberWingKeys.isEmpty()
                && !containsAny(clusterBomberWingKeys, matched.initialBomberWingKeys)
                && returningWingKeys != null
                && returningWingKeys.containsAll(matched.initialBomberWingKeys))
                || (matched.reachedTarget
                && (now - matched.reachedTargetTime) >= 3.0f
                && matched.maxEffectivePackageMass > 0f
                && matched.currentArmedPackageMass <= matched.maxEffectivePackageMass * 0.08f));

        boolean armedBombersPressingInTerminal = false;
        if (matched.currentArmedBomberCount > 0) {
            for (WingStrikeCandidate wc : cluster) {
                if (wc == null || wc.activeFighters == null) continue;
                for (ShipAPI cf : wc.activeFighters) {
                    if (cf == null || cf.getLocation() == null) continue;
                    if (isBomberOrFiniteStrikeCraft(wc, cf) && hasUnexpendedStrikeOrdnance(cf, true)) {
                        float dTgt = computeMinDistToTargetEntity(cf.getLocation(), primaryTargetPos, primaryTargetDiv, cf.getShipTarget());
                        if (dTgt <= 1850f) {
                            armedBombersPressingInTerminal = true;
                            break;
                        }
                    }
                }
                if (armedBombersPressingInTerminal) break;
            }
        }

        float effectivePassLimitSec = armedBombersPressingInTerminal
                ? Math.min(58.0f, matched.packageStrikePassTimeoutSec * 1.25f)
                : matched.packageStrikePassTimeoutSec;
        boolean strikePassComplete = matched.reachedTarget
                && matched.reachedTargetTime >= 0f
                && (now - matched.reachedTargetTime) > effectivePassLimitSec;

        boolean activelyClosingOnTarget = (now - matched.lastClosingProgressTime) <= 8.0f
                || armedBombersPressingInTerminal;
        boolean approachTimedOut = !matched.reachedTarget
                && sortieAge > matched.packageApproachTimeoutSec
                && !activelyClosingOnTarget;
        boolean maxSortieDurationExpired = sortieAge > Math.max(MAX_SORTIE_DURATION_SECONDS,
                matched.packageApproachTimeoutSec + matched.packageStrikePassTimeoutSec * 1.6f);

        boolean targetEscaped = false;
        if (primaryTargetPos != null
                && matched.reachedTarget
                && matched.reachedTargetTime >= 0f
                && (now - matched.reachedTargetTime) >= 8.0f
                && !activelyClosingOnTarget) {
            float minDistToTarget = computeMinDistToTargetEntity(clusterCenter, primaryTargetPos, primaryTargetDiv, null);
            float escScale = Math.max(
                    CombatPhysicsProfile.getFighterRangeScale(null),
                    CombatPhysicsProfile.getWeaponRangeScale(null));
            float escapeThreshold = Math.max(TARGET_ESCAPE_DISTANCE * escScale, matched.executionDistanceToTarget * 1.35f);
            targetEscaped = minDistToTarget > escapeThreshold;
        }

        boolean canCulminateThisFrame = (now - matched.createdTime) >= 3.0f;
        boolean lostCohesion = canCulminateThisFrame
                && matched.achievedCohesion
                && matched.currentArmedBomberCount == 0
                && clusterDivs.size() <= 1
                && clusterWingKeys.size() <= 1
                && clusterFighters.size() >= 3
                && spread > effectiveCohesionRadius * 1.35f;
        boolean heavyPreTerminalAaAttrition = !matched.reachedTarget
                && !armedBombersPressingInTerminal
                && matched.peakFighterCount >= 6
                && clusterFighters.size() <= Math.floor(matched.peakFighterCount * 0.45f);
        boolean lostAdvantage = canCulminateThisFrame
                && (heavyPreTerminalAaAttrition
                || (matched.currentArmedBomberCount == 0
                && matched.peakFighterCount >= 4
                && clusterFighters.size() < Math.ceil(matched.peakFighterCount * SORTIE_ATTRITION_FRACTION)));

        if (bombersDeliveredAndReturning) return "ordnance expended";
        if (anyEmergencyRecall) return "emergency recall";
        if (strikePassComplete) return "strike pass complete";
        if (approachTimedOut) return "approach timed out";
        if (maxSortieDurationExpired) return "sortie time limit";
        if (targetEscaped) return "target escaped";
        if (lostCohesion) return "lost cohesion";
        if (lostAdvantage) return "lost local advantage";
        return null;
    }

    private static void reconcileUnmatchedVoidstrikeLeftovers(
            int side,
            List<VoidstrikeRecord> existingForSide,
            boolean[] existingUsed,
            Set<String> returningWingKeys,
            List<VoidstrikeRecord> updatedForSide,
            float now) {
        for (int eIdx = 0; eIdx < existingForSide.size(); eIdx++) {
            if (existingUsed[eIdx]) continue;
            VoidstrikeRecord leftover = existingForSide.get(eIdx);
            boolean allWingsReturned = !leftover.participatingWingKeys.isEmpty()
                    && returningWingKeys != null
                    && returningWingKeys.containsAll(leftover.participatingWingKeys);
            if (!allWingsReturned && leftover.voidstrikeNumber > 0 && (now - leftover.lastActiveTime) <= 1.25f) {
                recentVoidstrikeHistory.add(leftover);
            } else if (leftover.voidstrikeNumber > 0
                    && (leftover.reachedTarget
                    || leftover.emergencyRecallTriggered
                    || (allWingsReturned && (leftover.createdTime >= 0f && (now - leftover.createdTime) >= 4.0f)))) {
                if (leftover.culminationReason == null) {
                    String reason;
                    if (leftover.emergencyRecallTriggered) {
                        reason = "emergency recall";
                    } else if (isVoidstrikeObjectiveEliminated(leftover)) {
                        reason = "objective destroyed";
                    } else if (allWingsReturned) {
                        reason = (!leftover.initialBomberWingKeys.isEmpty() || leftover.initialArmedBomberCount > 0 || leftover.reachedTarget)
                                ? "ordnance expended"
                                : "strike pass complete";
                    } else {
                        reason = "lost local advantage";
                    }
                    leftover.culminationReason = reason;
                    recordAndLogVoidstrikeCulminated(side, leftover.voidstrikeNumber, reason, now);
                }
                releaseSortieNumber(leftover);
            } else if (leftover.voidstrikeNumber > 0) {
                reclaimUncommittedSortieNumber(leftover, updatedForSide, existingForSide);
            }
        }
    }

    static float computeMinDistToTargetEntity(
            Vector2f fromLoc,
            Vector2f primaryTargetPos,
            DivisionState primaryTargetDiv,
            ShipAPI specificTargetShip) {
        if (fromLoc == null) return Float.MAX_VALUE;
        float minDist = (primaryTargetPos != null)
                ? DivisionUiWidgets.distance(fromLoc, primaryTargetPos)
                : Float.MAX_VALUE;
        if (specificTargetShip != null && specificTargetShip.isAlive() && !specificTargetShip.isHulk()
                && !specificTargetShip.isFighter() && specificTargetShip.getLocation() != null) {
            float d = DivisionUiWidgets.distance(fromLoc, specificTargetShip.getLocation());
            if (d < minDist) minDist = d;
        }
        if (primaryTargetDiv != null && primaryTargetDiv.members != null) {
            for (ShipAPI em : primaryTargetDiv.members) {
                if (em != null && em.isAlive() && !em.isHulk() && em.getLocation() != null) {
                    float d = DivisionUiWidgets.distance(fromLoc, em.getLocation());
                    if (d < minDist) minDist = d;
                }
            }
        }
        return minDist;
    }

    static void updateVoidstrikeRecordPackageMetrics(
            VoidstrikeRecord rec,
            List<WingStrikeCandidate> cluster,
            Set<DivisionState> clusterDivs,
            List<ShipAPI> clusterFighters,
            Vector2f clusterCenter,
            Vector2f primaryTargetPos,
            DivisionState primaryTargetDiv,
            float now) {
        if (rec == null) return;
        float totalMass = 0f;
        float weightedSpeedSum = 0f;
        float weightedRangeSum = 0f;
        float bomberMassSum = 0f;
        float bomberWeightedSpeedSum = 0f;
        float slowestBomberSpd = Float.MAX_VALUE;
        int armedBomberCount = 0;
        float minBomberDistToTarget = Float.MAX_VALUE;
        float maxBomberDistToTarget = 0f;

        for (WingStrikeCandidate wc : cluster) {
            if (wc == null || wc.activeFighters == null) continue;
            boolean alreadyExpendedFirstCycle = wc.wingKey != null && rec.expendedBomberWingKeys.contains(wc.wingKey);
            for (ShipAPI f : wc.activeFighters) {
                if (f == null || !f.isAlive() || f.isHulk()) continue;
                boolean isBomber = wc.isBomberWing
                        || (f.getWing() != null && ((f.getWing().getSpec() != null && f.getWing().getSpec().isBomber())
                        || f.getWing().getRole() == com.fs.starfarer.api.loading.WingRole.BOMBER))
                        || hasFiniteAmmoStrikeWeapons(f);
                float ordFrac = computeStrikeOrdnanceFraction(f);
                float hullFactor = 0.5f + 0.5f * Math.max(0.2f, f.getHullLevel());
                float craftMass;
                if (isBomber) {
                    if (ordFrac <= 0f || alreadyExpendedFirstCycle) continue;
                    craftMass = 2.5f * ordFrac * hullFactor;
                    armedBomberCount++;
                    float bSpd = Math.max(85f, f.getMaxSpeed());
                    bomberMassSum += craftMass;
                    bomberWeightedSpeedSum += craftMass * bSpd;
                    if (bSpd < slowestBomberSpd) slowestBomberSpd = bSpd;
                    float dTgt = computeMinDistToTargetEntity(f.getLocation(), primaryTargetPos, primaryTargetDiv, f.getShipTarget());
                    if (dTgt < minBomberDistToTarget) minBomberDistToTarget = dTgt;
                    if (dTgt < 25000f && dTgt > maxBomberDistToTarget) maxBomberDistToTarget = dTgt;
                } else {
                    craftMass = (rec.initialArmedBomberCount > 0 ? 0.45f : 1.0f) * hullFactor;
                }
                float fSpd = Math.max(85f, f.getMaxSpeed());
                float fRng = computePrimaryStrikeWeaponRange(f);
                totalMass += craftMass;
                weightedSpeedSum += craftMass * fSpd;
                weightedRangeSum += craftMass * fRng;
            }
        }

        rec.currentArmedPackageMass = totalMass;
        rec.currentArmedBomberMass = bomberMassSum;
        rec.currentArmedBomberCount = armedBomberCount;
        if (totalMass > rec.maxEffectivePackageMass) {
            rec.maxEffectivePackageMass = totalMass;
        }
        if (bomberMassSum > rec.maxBomberPackageMass) {
            rec.maxBomberPackageMass = bomberMassSum;
        }
        if (armedBomberCount > rec.initialArmedBomberCount) {
            rec.initialArmedBomberCount = armedBomberCount;
        }

        if (totalMass > 0f) {
            float pkgAvgSpeed = weightedSpeedSum / totalMass;
            float bomberAvgSpeed = (bomberMassSum > 0f) ? (bomberWeightedSpeedSum / bomberMassSum) : pkgAvgSpeed;
            float effSpeed = (bomberMassSum > 0f)
                    ? (0.70f * bomberAvgSpeed + 0.30f * pkgAvgSpeed)
                    : pkgAvgSpeed;
            float speedCeiling = Math.max(320f, Math.min(950f, effSpeed * 1.05f));
            rec.effectivePackageSpeed = Math.max(85f, Math.min(speedCeiling, effSpeed));
            rec.slowestBomberSpeed = (slowestBomberSpd < Float.MAX_VALUE)
                    ? Math.max(80f, slowestBomberSpd)
                    : rec.effectivePackageSpeed;
            if (bomberMassSum > 0f || rec.maxBomberPackageMass <= 0f) {
                rec.packageAvgReleaseRange = weightedRangeSum / totalMass;
            }
        }

        float currentDistToTarget = (minBomberDistToTarget < Float.MAX_VALUE)
                ? minBomberDistToTarget
                : computeMinDistToTargetEntity(clusterCenter, primaryTargetPos, primaryTargetDiv, null);
        if (currentDistToTarget < Float.MAX_VALUE) {
            if (rec.executionDistanceToTarget <= 1f || (!rec.reachedTarget && (now - rec.createdTime) <= 4.0f)) {
                float maxCarrierDist = currentDistToTarget;
                for (DivisionState d : clusterDivs) {
                    if (d != null && primaryTargetPos != null) {
                        float dDiv = DivisionUiWidgets.distance(d.centroid, primaryTargetPos);
                        if (dDiv > maxCarrierDist) maxCarrierDist = dDiv;
                    }
                }
                rec.executionDistanceToTarget = Math.max(rec.executionDistanceToTarget, maxCarrierDist);
            }
            if (currentDistToTarget < rec.minDistToTargetSeen - 20f
                    || (armedBomberCount > 0 && currentDistToTarget <= 2000f)) {
                rec.minDistToTargetSeen = Math.min(rec.minDistToTargetSeen, currentDistToTarget);
                rec.lastClosingProgressTime = now;
            } else if (rec.lastClosingProgressTime < 0f) {
                rec.minDistToTargetSeen = currentDistToTarget;
                rec.lastClosingProgressTime = now;
            }
        }

        float geomExtra = 220f;
        int maxDepth = 1;
        for (DivisionState d : clusterDivs) {
            if (d == null) continue;
            if (d.voidstrikeAttackGeometry == VoidstrikeAttackGeometry.ANVIL_CROSSFIRE) {
                geomExtra = Math.max(geomExtra, 1250f);
            } else if (d.voidstrikeAttackGeometry == VoidstrikeAttackGeometry.PINCER_ENVELOPMENT) {
                geomExtra = Math.max(geomExtra, 750f);
            }
            int[] comp = computeCompromiseStrikeWidthAndDepth(
                    Math.max(1, cluster.size()),
                    Math.max(1, d.voidstrikeSquadronWidth),
                    Math.max(1, d.voidstrikeSquadronDepth));
            if (comp[1] > maxDepth) maxDepth = comp[1];
        }
        float rankDepthSpan = Math.max(0, maxDepth - 1) * 120f;
        float splitSpread = Math.max(0, rec.subWingCount - 1) * 200f
                + Math.max(0, rec.distinctTargetCount - 1) * 320f;
        float baseExecDist = Math.max(rec.executionDistanceToTarget,
                currentDistToTarget < Float.MAX_VALUE ? currentDistToTarget : 2000f);
        rec.packageRouteDistance = Math.max(0f, baseExecDist - rec.packageAvgReleaseRange * 0.5f)
                + geomExtra + rankDepthSpan + splitSpread;

        float netClosingSpeed = Math.max(70f, rec.effectivePackageSpeed);
        float rawApproachSec = (rec.packageRouteDistance / netClosingSpeed) * 1.50f + 16.0f;
        rec.packageApproachTimeoutSec = Math.max(APPROACH_TIMEOUT_SECONDS, Math.min(220.0f, rawApproachSec));

        float bomberSpreadSpan = (armedBomberCount >= 2 && maxBomberDistToTarget > minBomberDistToTarget)
                ? Math.min(2600f, maxBomberDistToTarget - minBomberDistToTarget)
                : 0f;
        float rawPassSec = 22.0f
                + ((bomberSpreadSpan + geomExtra * 0.65f + rankDepthSpan + splitSpread) / Math.max(85f, rec.effectivePackageSpeed))
                + 3.5f * rec.subWingCount;
        rec.packageStrikePassTimeoutSec = Math.max(STRIKE_PASS_CULMINATION_SECONDS, Math.min(48.0f, rawPassSec));

        for (DivisionState d : clusterDivs) {
            if (d != null) {
                d.lastVoidstrikePackageMass = Math.max(d.lastVoidstrikePackageMass, rec.maxEffectivePackageMass);
                d.lastVoidstrikeEffectiveSpeed = rec.effectivePackageSpeed;
                d.lastVoidstrikeApproachTimeoutSec = rec.packageApproachTimeoutSec;
                d.lastVoidstrikePassTimeoutSec = rec.packageStrikePassTimeoutSec;
            }
        }
    }

    /**
     * Division-level sortie order check. Strike intents (deckload / alpha / cyclic strikes, marshalling) or an
     * active coordinated stage open Voidstrikes; air-superiority / patrol / recon intents do not. A carrier with no
     * division (unassigned hull) only counts with a bomber wing actually committed to a ship target.
     */
    static boolean isStrikeSortieOrdered(DivisionState div, com.fs.starfarer.api.combat.FighterWingAPI wing) {
        boolean isBomber = wing != null && ((wing.getSpec() != null && wing.getSpec().isBomber())
                || wing.getRole() == com.fs.starfarer.api.loading.WingRole.BOMBER);
        if (div == null) {
            return isBomber;
        }
        if (div.voidstrikeEgressActive) {
            return false;
        }
        DivisionModel.DivisionIntentType in = div.getEffectiveStrikeCraftIntent();
        if (in == DivisionModel.DivisionIntentType.LAUNCH_DECKLOAD_STRIKE
                || in == DivisionModel.DivisionIntentType.LAUNCH_ALPHA_STRIKE
                || in == DivisionModel.DivisionIntentType.LAUNCH_SEARCH_AND_DESTROY
                || in == DivisionModel.DivisionIntentType.FLY_CYCLIC_STRIKES
                || in == DivisionModel.DivisionIntentType.MARSHAL_FOR_STRIKE) {
            return true;
        }
        if ((in == DivisionModel.DivisionIntentType.TOT_ALPHA_STRIKE
                || in == DivisionModel.DivisionIntentType.PRESS_HOME) && isBomber) {
            return true;
        }
        return false;
    }

    /**
     * Returns the Voidstrike number for a newly-seen strike cluster: the open sortie number of a participating
     * division when one exists and is not already displayed by another live record this tick, otherwise the next
     * counter value for the side.
     */
    public static int claimSortieNumber(Set<DivisionState> clusterDivs, List<VoidstrikeRecord> liveThisTick, int sideIdx) {
        return claimSortieNumber(clusterDivs, liveThisTick, null, sideIdx);
    }

    public static int claimSortieNumber(
            Set<DivisionState> clusterDivs,
            List<VoidstrikeRecord> liveThisTick,
            List<VoidstrikeRecord> existingForSide,
            int sideIdx) {
        int targetSide = sideIdx == 2 ? VOIDSTRIKE_SIDE_ALLIED : (sideIdx == 1 ? VOIDSTRIKE_SIDE_ENEMY : VOIDSTRIKE_SIDE_PLAYER);
        if (clusterDivs != null) {
            for (DivisionState d : clusterDivs) {
                if (d == null || d.activeVoidstrikeSortieNumber <= 0 || d.voidstrikeEgressActive) continue;
                int cand = d.activeVoidstrikeSortieNumber;
                boolean taken = false;
                if (liveThisTick != null) {
                    for (VoidstrikeRecord r : liveThisTick) {
                        if (r != null && r.voidstrikeNumber == cand) { taken = true; break; }
                    }
                }
                if (!taken && existingForSide != null) {
                    for (VoidstrikeRecord r : existingForSide) {
                        if (r != null && r.voidstrikeNumber == cand) { taken = true; break; }
                    }
                }
                if (!taken) {
                    for (VoidstrikeRecord r : activeVoidstrikes) {
                        if (r != null && r.voidstrikeNumber == cand && r.side == targetSide) {
                            taken = true;
                            break;
                        }
                    }
                }
                if (!taken) {
                    for (VoidstrikeRecord r : recentVoidstrikeHistory) {
                        if (r != null && r.voidstrikeNumber == cand && r.side == targetSide) {
                            taken = true;
                            break;
                        }
                    }
                }
                if (!taken) return cand;
            }
        }
        return nextVoidstrikeNumberBySide[sideIdx]++;
    }

    /** Sortie over without a culmination event (all craft recovered / record expired): free the division's number. */
    static void releaseSortieNumber(VoidstrikeRecord rec) {
        if (rec == null || rec.voidstrikeNumber <= 0) return;
        for (BattleGroupState g : new BattleGroupState[] { lastVoidstrikePlayerGroup, lastVoidstrikeAlliedGroup, lastVoidstrikeEnemyGroup }) {
            if (g == null || g.divisions == null) continue;
            for (DivisionState d : g.divisions) {
                if (d != null && d.activeVoidstrikeSortieNumber == rec.voidstrikeNumber) {
                    d.activeVoidstrikeSortieNumber = 0;
                }
            }
        }
    }

    /**
     * Reclaims a sortie number allocated to a transient/aborted/merged cluster that never reached its target or
     * emitted a culmination announcement so Voidstrike numbering never skips numbers (e.g. 4 -> 6).
     */
    public static void reclaimUncommittedSortieNumber(
            VoidstrikeRecord rec,
            List<VoidstrikeRecord> liveThisTick,
            List<VoidstrikeRecord> existingForSide) {
        if (rec == null || rec.voidstrikeNumber <= 0) return;
        releaseSortieNumber(rec);
        int sideIdx = (rec.side == VOIDSTRIKE_SIDE_ALLIED) ? 2 : ((rec.side == VOIDSTRIKE_SIDE_ENEMY) ? 1 : 0);
        int num = rec.voidstrikeNumber;
        if (nextVoidstrikeNumberBySide[sideIdx] == num + 1) {
            boolean stillInUse = false;
            if (liveThisTick != null) {
                for (VoidstrikeRecord r : liveThisTick) {
                    if (r != null && r != rec && r.side == rec.side && r.voidstrikeNumber == num) {
                        stillInUse = true;
                        break;
                    }
                }
            }
            if (!stillInUse && existingForSide != null) {
                for (VoidstrikeRecord r : existingForSide) {
                    if (r != null && r != rec && r.side == rec.side && r.voidstrikeNumber == num && r.reachedTarget) {
                        stillInUse = true;
                        break;
                    }
                }
            }
            if (!stillInUse) {
                for (VoidstrikeRecord r : activeVoidstrikes) {
                    if (r != null && r != rec && r.side == rec.side && r.voidstrikeNumber == num) {
                        stillInUse = true;
                        break;
                    }
                }
            }
            if (!stillInUse) {
                for (VoidstrikeRecord r : recentVoidstrikeHistory) {
                    if (r != null && r != rec && r.side == rec.side && r.voidstrikeNumber == num) {
                        stillInUse = true;
                        break;
                    }
                }
            }
            if (!stillInUse) {
                nextVoidstrikeNumberBySide[sideIdx] = num;
            }
        }
    }

    static boolean containsAny(Set<String> a, Set<String> b) {
        if (a == null || b == null) return false;
        for (String k : b) {
            if (a.contains(k)) return true;
        }
        return false;
    }

    /** True when another able division of the target's side is within TARGET_REJOIN_RADIUS (the target is back in line). */
    static boolean isTargetSupportedByMainLine(DivisionState target) {
        if (target == null) return false;
        BattleGroupState g = null;
        for (BattleGroupState cand : new BattleGroupState[] { lastVoidstrikePlayerGroup, lastVoidstrikeAlliedGroup, lastVoidstrikeEnemyGroup }) {
            if (cand != null && cand.divisions != null && cand.divisions.contains(target)) {
                g = cand;
                break;
            }
        }
        if (g == null || g.divisions == null) return false;
        for (DivisionState other : g.divisions) {
            if (other == null || other == target || !other.isAbleCombatEffective()) continue;
            if (DivisionUiWidgets.distance(other.centroid, target.centroid)
                    <= TARGET_REJOIN_RADIUS + other.stationKeepingRadius + target.stationKeepingRadius) {
                return true;
            }
        }
        return false;
    }

    /** Counts visible enemy (defending) fighters near the strike package, used as the local air-superiority check. */
    static int countHostileFightersNear(DivisionState targetDiv, Vector2f center, float radius) {
        if (targetDiv == null || center == null) return 0;
        CombatEngineAPI engine = (lastVoidstrikeUpdateEngine != null)
                ? lastVoidstrikeUpdateEngine
                : Global.getCombatEngine();
        int observerSide = (targetDiv.side == 0) ? 1 : 0;
        if (!cachedAliveFighters.isEmpty()) {
            int n = 0;
            for (int i = 0, sz = cachedAliveFighters.size(); i < sz; i++) {
                ShipAPI s = cachedAliveFighters.get(i);
                if (s == null || s.getOwner() != targetDiv.side || !s.isAlive() || s.isHulk() || s.getLocation() == null) continue;
                if (engine != null && !OtcAI.isShipVisibleToSide(engine, observerSide, s)) continue;
                if (DivisionUiWidgets.distance(s.getLocation(), center) <= radius) n++;
            }
            return n;
        }
        if (engine == null || engine.getShips() == null) return 0;
        int n = 0;
        List<ShipAPI> allShips = engine.getShips();
        for (int i = 0, sz = allShips.size(); i < sz; i++) {
            ShipAPI s = allShips.get(i);
            if (s == null || !s.isFighter() || !s.isAlive() || s.isHulk() || s.getLocation() == null) continue;
            if (s.getOwner() != targetDiv.side) continue;
            if (!OtcAI.isShipVisibleToSide(engine, observerSide, s)) continue;
            if (DivisionUiWidgets.distance(s.getLocation(), center) <= radius) n++;
        }
        return n;
    }

    /** Culmination -> egress: packages recover toward their carriers (or refit on deck) before starting a new sortie. */
    static void beginVoidstrikeEgress(DivisionState d, float now) {
        if (d == null) return;
        d.voidstrikeEgressActive = true;
        d.activeVoidstrikeSortieNumber = 0;
        d.voidstrikeStageStartTime = now;
        if (d.voidstrikeCoordination == VoidstrikeCoordinationMode.COORDINATED
                && (d.voidstrikeStage == 1 || d.voidstrikeStage == 2)) {
            d.voidstrikeStage = 0;
        }
    }

}
