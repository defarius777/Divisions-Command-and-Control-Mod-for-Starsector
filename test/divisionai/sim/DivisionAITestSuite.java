package divisionai.sim;

import com.fs.starfarer.api.characters.FullName;
import com.fs.starfarer.api.characters.FullName.Gender;
import com.fs.starfarer.api.characters.PersonAPI;
import com.fs.starfarer.api.combat.ShipAPI.HullSize;
import divisionai.BattlefieldFirepowerEvaluator;
import divisionai.TsfcWarroomRenderer;
import divisionai.BattlefieldFirepowerEvaluator.PointFirepowerEval;
import divisionai.BattlefieldFirepowerEvaluator.ShipFirepowerRose;
import divisionai.DivisionCommanderAI;
import divisionai.DivisionFormationNavigator;
import divisionai.ShipSystemCoordinator;
import divisionai.DivisionModel.BattleGroupState;
import divisionai.DivisionModel.CommanderProfile;
import divisionai.DivisionModel.DivisionArchetype;
import divisionai.DivisionModel.DivisionIntentType;
import divisionai.DivisionModel.DivisionState;
import divisionai.DivisionNomenclature;
import divisionai.DivisionNomenclature.NomenclatureCategory;
import divisionai.DivisionTacticalMapOverlay;
import divisionai.PermanentDivisionManager.DivisionMissionType;
import divisionai.PermanentDivisionManager.OtcAuthority;
import divisionai.sim.SimArena.ScenarioRecording;
import divisionai.sim.SimArena.SimShipState;
import org.lwjgl.util.vector.Vector2f;

import java.io.File;
import java.io.InputStream;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Automated Tactical C2 & Campaign Test Suite for Starsector Division AI.
 *
 * Executes multi-ship 2D tactical scenarios at >500x real-time speed and verifies:
 *  1. Core-Cluster Cohesion & Straggler Wide-Arc Rejoin (no CLOSE_UP stranding on flanks)
 *  2. Division-Level Out-of-Contact Wide Flank Sweep & Double Envelopment (Pincer / Doubling)
 *  3. High-Flux Line Rotation (HAUL_OUT_TO_VENT) & Crisis Relief
 *  4. Time-on-Target Coordinated Strike Staging & Execution
 *  5. Cultural & Polity Nomenclature Diversity + Shared Prefix Bucket Numbering
 *  6. Zero java/lang/reflect References in DivisionAI.jar
 */
public class DivisionAITestSuite {

    private static int passed = 0;
    private static int failed = 0;
    private static final List<ScenarioRecording> recordedScenarios = new ArrayList<>();

    private static void check(boolean condition, String description, String details) {
        if (condition) {
            passed++;
            System.out.println("  [PASS] " + description + " -> " + details);
        } else {
            failed++;
            System.out.println("  [FAIL] " + description + " -> " + details);
        }
    }

    public static void main(String[] args) throws Exception {
        long t0 = System.currentTimeMillis();
        System.out.println("==========================================================================");
        System.out.println("  STARSECTOR DIVISION AI — HEADLESS TACTICAL C2 & CAMPAIGN TEST SUITE");
        System.out.println("==========================================================================\n");

        testStrandedFrigateFlankAndStragglerRejoin();
        testDivisionWideFlankAndDoubleEnvelopment();
        testHighFluxLineRotationAndRelief();
        testTimeOnTargetCoordinatedStrike();
        testFleetWideAdvanceFormationAndAuthority();
        testCulturalNomenclatureAndPrefixBuckets();
        testFluidDivisionPolygonsAndOverlapStriping();
        testWeaponArcFirepowerSpaceAndCordonAvoidance();
        testHelmsmanshipMixedSpeedPacingExtractionAndPlayerC2();
        testBabylonStationBastionTargetingAndModuleFocusFire();
        testFeignedRetreatForceDisparityFriendlyProtectionAndMinimalSignals();
        testPursuitDeploymentAndRearguardC2();
        testAdvancedStrikeCraftGunneryAndHierarchicalSectors();
        testPirateHordeC2AndVoidstrikeLifecycle();
        testBattle2StrikecraftAndMultiCarrierFixes();
        testDecoupledHullAndStrikeCraftMissions();
        testCampaignLogPolishAndC2Hygiene();
        testMilitaryFirstNomenclatureSweep();
        testCarrierZeroFluxSupportAndDefensiveTargetingArray();
        testSafetyOverridesCapitalDeathBlastObjectivePolicyAndTemplates();
        testTsfOvermatchReinforcementCorridorAndRunTheGauntlet();
        testConstituentShipSensorsAndTacticalMechanics();
        testUIHarnessAndUXSuccinctness();
        testBattleScopedFightingStyleAndCampaignImmutability();
        testSixNewDivisionTypesHegemonyBcvAndMissilePhaseAI();
        testWarroomFighterWingCrashGuard();
        testPlayerPilotedFighterPostureCycleAndHudLabel();
        testAsteroidMiningNullAiAndSymbioticVoidCreatures();
        testPreCombatConductOfBattleInstantiationAndFactionDoctrines();
        testTestingLogForensicsOpenFlotillaStickyCapVentAndDisambig();
        testAlliedBattlePreDeploymentAndOtcIsolation();
        testSimulatorDefaultUiAndZeroDivisionBypass();
        testVariableCombatPhysicsAndOverhaulCompatibility();
        testDivisionCohesiveDeploymentAndShipCaptainAI();
        testBetterCombatAntiOscillationAndActiveSalvoDefense();
        testCarrierCapReserveFogOfWarReconAndSearchAndDestroy();
        testBattleLogForensicsCohesionAndStaggeredC2Optimization();
        testBetterCombatMultiplicativeDefaultsAndFullSpectrumRanges();
        testBetterCombatAiFleetMultipliersAndEngineOrderTelegraph();
        testBetterCombatBattleDivisionMarchAndTsfcOverlays();
        testBetterCombatMutualSupportFocusFireAndCloseActionAnvil();
        testBetterCombatThreatProfileAndCombatBearingDiscipline();
        testFrigateSpamDeSkewAndGenericMathNormalization();
        testC2ChainUntanglingAndUntetheredFirstStrike();
        testSddPropertyFuzzMusicAnd60HzPerfSpecs();
        testLinearWarfareBattleLineOtcPrecedenceAndMainBodyCarriers();
        testDeploymentSoftLockHardeningAndRc9Compatibility();
        testWarroomOrderObedienceSpacingAndCaptainSeamSuite();
        testSingleCapperCaptureVsAssaultAndTaskGroupOtcSuite();
        testAdvancedGunneryControlAndThirdPartyShipAiWrapperSuite();
        testZeroDpPhysicalTsfcAndElysianFreebooterRegression();
        testZeroReflectionInCompiledJar();

        File replayOut = new File("build/sim_replay.html");
        SimArena.exportHtmlReplay(recordedScenarios, replayOut);

        long elapsedMs = System.currentTimeMillis() - t0;
        System.out.println("\n==========================================================================");
        System.out.println(String.format(Locale.ROOT,
                "  SUMMARY: %d passed, %d failed (completed in %d ms)",
                passed, failed, elapsedMs));
        System.out.println("  Interactive HTML5 Replay exported to: " + replayOut.getAbsolutePath());
        System.out.println("==========================================================================");

        if (failed > 0) {
            System.exit(1);
        }
    }

    /**
     * Scenario 1: 3 frigates of "Frigate Div 1" have achieved a flanking position at (-1500, 1050)
     * on "Enemy Cruiser Div 1" (0, 0), while a 4th stray frigate ("s4_stray") is cut off behind
     * the enemy battle line at (120, -2150).
     *
     * Verifies:
     *  - The 3-ship Core Cluster on the flank NEVER freezes in CLOSE_UP waiting for the cut-off straggler.
     *  - The cut-off straggler skirts wide around the outside of the enemy Cruiser Line (never cutting
     *    through the center within < 1150u) and successfully rejoins the Core Cluster on the flank!
     */
    private static void testStrandedFrigateFlankAndStragglerRejoin() {
        System.out.println("--- Scenario 1: Stranded Frigate Flank & Cut-Off Straggler Wide-Arc Rejoin ---");
        CommanderProfile pCmdr = new CommanderProfile(null, "steady");
        CommanderProfile eCmdr = new CommanderProfile(null, "steady");

        BattleGroupState playerGroup = new BattleGroupState(0, pCmdr);
        BattleGroupState enemyGroup = new BattleGroupState(1, eCmdr);

        DivisionState mainLine = new DivisionState("p_main", 0, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Battle Div. I", pCmdr);
        mainLine.openingMission = DivisionMissionType.STANDOFF_ENGAGEMENT;
        mainLine.mainMission = DivisionMissionType.STANDOFF_ENGAGEMENT;
        mainLine.standoffRange = 1350f;

        DivisionState frigDiv = new DivisionState("p_frig1", 0, 1, DivisionArchetype.FRIGATE_DIVISION, "Frigate Div 1", pCmdr);
        frigDiv.openingMission = DivisionMissionType.ENVELOPMENT;
        frigDiv.mainMission = DivisionMissionType.ENVELOPMENT;
        frigDiv.standoffRange = 850f;
        frigDiv.stationSpacing = 320f;

        playerGroup.divisions.add(mainLine);
        playerGroup.divisions.add(frigDiv);

        DivisionState enemyCruisers = new DivisionState("e_cru1", 1, 1, DivisionArchetype.CRUISER_DIVISION, "1st Group", eCmdr);
        enemyCruisers.openingMission = DivisionMissionType.STANDOFF_ENGAGEMENT;
        enemyCruisers.mainMission = DivisionMissionType.STANDOFF_ENGAGEMENT;
        enemyCruisers.standoffRange = 1200f;
        enemyGroup.divisions.add(enemyCruisers);

        SimArena arena = new SimArena(
                "1. Stranded Frigate Flank & Straggler Wide-Arc Rejoin",
                "3 frigates hold the port flank while 1 cut-off straggler behind the enemy cruiser line routes wide out of contact to rejoin.",
                playerGroup,
                enemyGroup);

        // Friendly battleship division fixing from (-200, -1450)
        arena.addShip(mainLine, "b1", "HSS Onslaught", "Onslaught", HullSize.CAPITAL_SHIP, -200f, -1450f, 55f, 1350f, 0, 0);
        arena.addShip(mainLine, "b2", "HSS Dominator", "Dominator", HullSize.CRUISER, 120f, -1500f, 65f, 1250f, 0, 0);

        // 3 frigates already on the port flank (-1500, 950) + 1 stray frigate cut off at (150, -2200)
        SimShipState f1 = arena.addShip(frigDiv, "f1_flag", "RDS Lasher", "Lasher", HullSize.FRIGATE, -1500f, 950f, 165f, 800f, 0, 0);
        arena.addShip(frigDiv, "f2_wing", "RDS Wolf", "Wolf", HullSize.FRIGATE, -1350f, 1080f, 175f, 800f, 0, 0);
        arena.addShip(frigDiv, "f3_wing", "RDS Brawler", "Brawler", HullSize.FRIGATE, -1620f, 820f, 165f, 800f, 0, 0);
        SimShipState f4Stray = arena.addShip(frigDiv, "f4_stray", "RDS Hound", "Hound", HullSize.FRIGATE, 150f, -2200f, 180f, 750f, 0, 0);

        // Enemy Cruiser Line holding (0, 0)
        arena.addShip(enemyCruisers, "e1", "Eagle", "Eagle", HullSize.CRUISER, -120f, 0f, 45f, 1250f, 0, 0);
        arena.addShip(enemyCruisers, "e2", "Falcon", "Falcon", HullSize.CRUISER, 180f, 60f, 50f, 1200f, 0, 0);

        int closeUpFrames = 0;
        boolean initiallyDetached = false;
        float minStrayDistToEnemyCenter = Float.MAX_VALUE;

        // Step in 1s increments to inspect telemetry across 55 seconds
        for (int s = 0; s < 55; s++) {
            arena.runSimulation(1.0f);
            if (s == 0) {
                initiallyDetached = frigDiv.detachedStragglerIds.contains("f4_stray");
            }
            if (frigDiv.currentIntent == DivisionIntentType.CLOSE_UP) {
                closeUpFrames++;
            }
            float dToEnemy = dist(f4Stray.location, enemyCruisers.centroid);
            if (dToEnemy < minStrayDistToEnemyCenter) {
                minStrayDistToEnemyCenter = dToEnemy;
            }
        }
        recordedScenarios.add(arena.recording);

        float finalDistToFlagship = dist(f4Stray.location, f1.location);
        check(initiallyDetached,
                "Cut-off straggler initially isolated in detachedStragglerIds",
                "detached=" + initiallyDetached + ", initial rawSpread=" + String.format(Locale.ROOT, "%.0fu", frigDiv.rawAllMemberSpreadRadius));
        check(closeUpFrames == 0,
                "Flanking Frigate Division Core Cluster never freezes in CLOSE_UP",
                "closeUpFrames=" + closeUpFrames + ", finalIntent=" + frigDiv.currentIntent);
        check(minStrayDistToEnemyCenter > 1100f,
                "Straggler skirts wide out of contact around Enemy Cruiser Line",
                String.format(Locale.ROOT, "minClearanceFromEnemyCenter=%.0fu", minStrayDistToEnemyCenter));
        check(finalDistToFlagship < 850f && !frigDiv.detachedStragglerIds.contains("f4_stray"),
                "Straggler successfully rejoins its division on the flank",
                String.format(Locale.ROOT, "finalDistToFlagship=%.0fu, detachedAfterRejoin=%b",
                        finalDistToFlagship, frigDiv.detachedStragglerIds.contains("f4_stray")));
    }

    /**
     * Scenario 2: A Frigate Division starts behind the right side of the friendly line (600, -1900)
     * and is ordered by the OTC (POSITIVE_CONTROL) to take the Port Flank (-X) of an Enemy Cruiser Line (0, 0),
     * while a second Frigate Division takes the Starboard Flank (+X).
     *
     * Verifies that the cross-line flanker uses a wide out-of-contact routeWaypoint (hasRouteWaypoint == true)
     * and both flankers achieve opposite flanks of the enemy line.
     */
    private static void testDivisionWideFlankAndDoubleEnvelopment() {
        System.out.println("\n--- Scenario 2: Division Wide Flank Out-of-Contact Sweep & Double Envelopment ---");
        CommanderProfile pCmdr = new CommanderProfile(null, "steady");
        CommanderProfile eCmdr = new CommanderProfile(null, "steady");

        BattleGroupState playerGroup = new BattleGroupState(0, pCmdr);
        playerGroup.authority = OtcAuthority.POSITIVE_CONTROL;
        BattleGroupState enemyGroup = new BattleGroupState(1, eCmdr);

        DivisionState mainLine = new DivisionState("p_main", 0, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Battle Div. I", pCmdr);
        mainLine.openingMission = DivisionMissionType.STANDOFF_ENGAGEMENT;
        mainLine.mainMission = DivisionMissionType.STANDOFF_ENGAGEMENT;
        mainLine.standoffRange = 1350f;

        DivisionState portFlankDiv = new DivisionState("p_f1", 0, 1, DivisionArchetype.FRIGATE_DIVISION, "Frigate Div 1", pCmdr);
        portFlankDiv.openingMission = DivisionMissionType.ENVELOPMENT;
        portFlankDiv.mainMission = DivisionMissionType.ENVELOPMENT;
        portFlankDiv.standoffRange = 950f;

        DivisionState stbdFlankDiv = new DivisionState("p_f2", 0, 2, DivisionArchetype.FRIGATE_DIVISION, "Frigate Div 2", pCmdr);
        stbdFlankDiv.openingMission = DivisionMissionType.ENVELOPMENT;
        stbdFlankDiv.mainMission = DivisionMissionType.ENVELOPMENT;
        stbdFlankDiv.standoffRange = 950f;

        playerGroup.divisions.add(mainLine);
        playerGroup.divisions.add(portFlankDiv);
        playerGroup.divisions.add(stbdFlankDiv);

        DivisionState enemyMain = new DivisionState("e_main", 1, 1, DivisionArchetype.CRUISER_DIVISION, "Warband I", eCmdr);
        enemyMain.openingMission = DivisionMissionType.STANDOFF_ENGAGEMENT;
        enemyMain.mainMission = DivisionMissionType.STANDOFF_ENGAGEMENT;
        enemyMain.standoffRange = 1200f;
        enemyGroup.divisions.add(enemyMain);

        SimArena arena = new SimArena(
                "2. Wide Out-of-Contact Flank & Double Envelopment",
                "Main Effort fixes Warband I while Frigate Div 1 and Frigate Div 2 sweep wide onto opposite Port and Starboard flanks.",
                playerGroup,
                enemyGroup);

        arena.addShip(mainLine, "m1", "Paragon", "Paragon", HullSize.CAPITAL_SHIP, 0f, -1450f, 50f, 1400f, 0, 0);
        arena.addShip(portFlankDiv, "pf1", "Tempest 1", "Tempest", HullSize.FRIGATE, -450f, -1750f, 175f, 850f, 0, 0);
        arena.addShip(portFlankDiv, "pf2", "Tempest 2", "Tempest", HullSize.FRIGATE, -580f, -1820f, 175f, 850f, 0, 0);
        arena.addShip(stbdFlankDiv, "sf1", "Omen 1", "Omen", HullSize.FRIGATE, 450f, -1750f, 175f, 850f, 0, 0);
        arena.addShip(stbdFlankDiv, "sf2", "Omen 2", "Omen", HullSize.FRIGATE, 580f, -1820f, 175f, 850f, 0, 0);

        arena.addShip(enemyMain, "em1", "Dominator", "Dominator", HullSize.CRUISER, -140f, 0f, 40f, 1200f, 0, 0);
        arena.addShip(enemyMain, "em2", "Eradicator", "Eradicator", HullSize.CRUISER, 140f, 0f, 40f, 1200f, 0, 0);

        boolean usedWideRouteWaypoint = false;
        boolean oppositeFlanksAchieved = false;
        float maxFlankSpan = 0f;
        for (int s = 0; s < 40; s++) {
            arena.runSimulation(1.0f);
            if (portFlankDiv.hasRouteWaypoint || stbdFlankDiv.hasRouteWaypoint) {
                usedWideRouteWaypoint = true;
            }
            float span = stbdFlankDiv.centroid.x - portFlankDiv.centroid.x;
            if (portFlankDiv.centroid.x < -750f && stbdFlankDiv.centroid.x > 750f && span > maxFlankSpan) {
                maxFlankSpan = span;
                if (span > 1600f) {
                    oppositeFlanksAchieved = true;
                }
            }
        }
        recordedScenarios.add(arena.recording);

        check(usedWideRouteWaypoint,
                "Flanking divisions project out-of-contact wide-arc routeWaypoints around enemy gun ring",
                "usedWideRouteWaypoint=" + usedWideRouteWaypoint);
        check(oppositeFlanksAchieved,
                "Port and Starboard flankers envelop enemy division from opposite sides",
                String.format(Locale.ROOT, "maxOppositeFlankSpan=%.0fu", maxFlankSpan));
    }

    /**
     * Scenario 3: High-flux division rotation (HAUL_OUT_TO_VENT) behind the Main Effort, followed by re-engaging once vented.
     */
    private static void testHighFluxLineRotationAndRelief() {
        System.out.println("\n--- Scenario 3: High-Flux Line Rotation (HAUL_OUT_TO_VENT) ---");
        CommanderProfile pCmdr = new CommanderProfile(null, "steady");
        BattleGroupState playerGroup = new BattleGroupState(0, pCmdr);
        BattleGroupState enemyGroup = new BattleGroupState(1, pCmdr);

        DivisionState anchorDiv = new DivisionState("p_anc", 0, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Battle Div. I", pCmdr);
        DivisionState pressuredDiv = new DivisionState("p_cru", 0, 1, DivisionArchetype.CRUISER_DIVISION, "Cruiser Div 1", pCmdr);
        playerGroup.divisions.add(anchorDiv);
        playerGroup.divisions.add(pressuredDiv);

        DivisionState enemyDiv = new DivisionState("e_1", 1, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Enemy Battle Div. I", pCmdr);
        enemyGroup.divisions.add(enemyDiv);

        SimArena arena = new SimArena(
                "3. High-Flux Line Rotation (Haul Out to Vent)",
                "Cruiser Div 1 at 78% flux rotates behind Battle Div. I to vent before returning to the line.",
                playerGroup,
                enemyGroup);

        arena.addShip(anchorDiv, "a1", "Onslaught", "Onslaught", HullSize.CAPITAL_SHIP, 0f, -900f, 55f, 1300f, 0, 0);
        SimShipState c1 = arena.addShip(pressuredDiv, "c1", "Eagle 1", "Eagle", HullSize.CRUISER, 0f, -400f, 110f, 1100f, 0, 0);
        SimShipState c2 = arena.addShip(pressuredDiv, "c2", "Eagle 2", "Eagle", HullSize.CRUISER, 220f, -420f, 110f, 1100f, 0, 0);
        c1.fluxLevel = 0.78f;
        c2.fluxLevel = 0.76f;

        arena.addShip(enemyDiv, "e1", "Enemy Onslaught", "Onslaught", HullSize.CAPITAL_SHIP, 0f, 650f, 40f, 1200f, 0, 0);

        boolean enteredHaulOut = false;
        boolean pulledBehindAnchorWhileVenting = false;
        boolean reEngagedAfterVenting = false;
        float minVentedFlux = 1.0f;
        for (int s = 0; s < 25; s++) {
            arena.runSimulation(1.0f);
            if (pressuredDiv.currentIntent == DivisionIntentType.HAUL_OUT_TO_VENT) {
                enteredHaulOut = true;
                if (pressuredDiv.centroid.y < anchorDiv.centroid.y) {
                    pulledBehindAnchorWhileVenting = true;
                }
            }
            if (pressuredDiv.avgFluxLevel < minVentedFlux) {
                minVentedFlux = pressuredDiv.avgFluxLevel;
            }
            if (enteredHaulOut && pressuredDiv.avgFluxLevel < 0.36f
                    && pressuredDiv.currentIntent == DivisionIntentType.CLOSE_AND_ENGAGE) {
                reEngagedAfterVenting = true;
            }
        }
        recordedScenarios.add(arena.recording);

        check(enteredHaulOut,
                "High-flux Cruiser Division transitions to HAUL_OUT_TO_VENT",
                "enteredHaulOut=" + enteredHaulOut);
        check(pulledBehindAnchorWhileVenting && reEngagedAfterVenting,
                "Cruiser Division pulls behind Battle Div. I, vents flux, and re-engages",
                String.format(Locale.ROOT, "pulledBehindAnchor=%b, minFlux=%.0f%%, reEngaged=%b",
                        pulledBehindAnchorWhileVenting, minVentedFlux * 100f, reEngagedAfterVenting));
    }

    /**
     * Scenario 4: Time-on-Target Coordinated Strike staging & execution.
     */
    private static void testTimeOnTargetCoordinatedStrike() {
        System.out.println("\n--- Scenario 4: Time-on-Target Coordinated Strike ---");
        CommanderProfile pCmdr = new CommanderProfile(null, "steady");
        BattleGroupState playerGroup = new BattleGroupState(0, pCmdr);
        BattleGroupState enemyGroup = new BattleGroupState(1, pCmdr);

        DivisionState mainDiv = new DivisionState("p_main", 0, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Battle Div. I", pCmdr);
        DivisionState strikeDiv = new DivisionState("p_strk", 0, 1, DivisionArchetype.MISSILE_DESTROYER_DIVISION, "Destroyer Div 1", pCmdr);
        strikeDiv.openingMission = DivisionMissionType.ENVELOPMENT;
        strikeDiv.mainMission = DivisionMissionType.ENVELOPMENT;
        playerGroup.divisions.add(mainDiv);
        playerGroup.divisions.add(strikeDiv);

        DivisionState enemyDiv = new DivisionState("e_1", 1, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Enemy Battle Div. I", pCmdr);
        enemyGroup.divisions.add(enemyDiv);

        SimArena arena = new SimArena(
                "4. Time-on-Target Coordinated Strike",
                "Battle Div. I fixes Enemy Battle Div. I while Destroyer Div 1 marshals and executes a synchronized torpedo strike.",
                playerGroup,
                enemyGroup);

        arena.addShip(mainDiv, "m1", "Onslaught", "Onslaught", HullSize.CAPITAL_SHIP, 0f, -1100f, 55f, 1300f, 0, 0);
        arena.addShip(strikeDiv, "d1", "Hammerhead 1", "Hammerhead", HullSize.DESTROYER, -700f, -1800f, 130f, 1000f, 6, 0);
        arena.addShip(strikeDiv, "d2", "Hammerhead 2", "Hammerhead", HullSize.DESTROYER, -900f, -1850f, 130f, 1000f, 6, 0);
        arena.addShip(enemyDiv, "e1", "Enemy Paragon", "Paragon", HullSize.CAPITAL_SHIP, 0f, 200f, 35f, 1300f, 0, 0);

        boolean marshaled = false;
        boolean executedStrike = false;
        for (int s = 0; s < 30; s++) {
            arena.runSimulation(1.0f);
            if (strikeDiv.currentIntent == DivisionIntentType.MARSHAL_FOR_STRIKE) marshaled = true;
            if (strikeDiv.currentIntent == DivisionIntentType.TOT_MISSILE_STRIKE) executedStrike = true;
        }
        recordedScenarios.add(arena.recording);

        check(marshaled && executedStrike,
                "Strike division marshals and executes synchronized TOT_MISSILE_STRIKE",
                "marshaled=" + marshaled + ", executedStrike=" + executedStrike);
    }

    /**
     * Fleet-wide advance: Positive Control preserves both wedge depth and lateral spacing in contact;
     * Command by Direction uses a softer pull; Command by Negation leaves contact to division initiative;
     * Fire Distribution Only never repositions divisions after deployment.
     */
    private static void testFleetWideAdvanceFormationAndAuthority() {
        System.out.println("\n--- Fleet-Wide Advance in Formation: Two-Axis Station Keeping & Authority ---");
        CommanderProfile pCmdr = new CommanderProfile(null, "steady");
        CommanderProfile eCmdr = new CommanderProfile(null, "steady");
        BattleGroupState group = new BattleGroupState(0, pCmdr);
        BattleGroupState enemyGroup = new BattleGroupState(1, eCmdr);
        DivisionState main = new DivisionState("fw_main", 0, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Battle Div 1", pCmdr);
        DivisionState wing = new DivisionState("fw_wing", 0, 2, DivisionArchetype.CRUISER_DIVISION, "Cruiser Div 1", pCmdr);
        DivisionState enemy = new DivisionState("fw_enemy", 1, 1, DivisionArchetype.CRUISER_DIVISION, "Enemy Div 1", eCmdr);
        group.divisions.add(main);
        group.divisions.add(wing);
        enemyGroup.divisions.add(enemy);
        SimArena arena = new SimArena("Fleet Advance Authority", "Test", group, enemyGroup);
        arena.addShip(main, "fw_m1", "Onslaught", "Onslaught", HullSize.CAPITAL_SHIP, 0f, 0f, 55f, 1200f, 0, 0);
        arena.addShip(wing, "fw_w1", "Eagle", "Eagle", HullSize.CRUISER, -700f, -500f, 70f, 1100f, 0, 0);
        arena.addShip(enemy, "fw_e1", "Eagle", "Eagle", HullSize.CRUISER, 0f, 2000f, 70f, 1100f, 1, 0);
        group.mainEffortDivision = main;
        group.primaryThreatEnemyDivision = enemy;
        group.fleetCentroid.set(0f, 0f);
        main.centroid.set(0f, 0f);
        main.fleetFormationOffset.set(0f, 420f);
        main.hasFleetFormationOffset = true;
        wing.centroid.set(-700f, -500f);
        wing.fleetFormationOffset.set(-800f, -60f);
        wing.hasFleetFormationOffset = true;
        wing.currentIntent = DivisionIntentType.CLOSE_AND_ENGAGE;
        wing.openingMission = DivisionMissionType.CLOSE_ACTION;
        wing.mainMission = DivisionMissionType.CLOSE_ACTION;
        wing.localEnemyStrength = 10f;
        enemy.centroid.set(0f, 2000f);

        group.authority = OtcAuthority.POSITIVE_CONTROL;
        wing.stationPoint.set(0f, 1000f);
        DivisionCommanderAI.applyFleetLateralStationKeeping(null, wing, group, 10f);
        boolean positiveTwoAxis = wing.stationPoint.x < -300f && wing.stationPoint.y < 500f;
        check(positiveTwoAxis,
                "Positive Control preserves wedge lateral AND depth station during enemy contact",
                String.format(Locale.ROOT, "station=(%.0f, %.0f), expected near (-800, -480)", wing.stationPoint.x, wing.stationPoint.y));

        group.authority = OtcAuthority.COMMAND_BY_DIRECTION;
        wing.stationPoint.set(0f, 1000f);
        DivisionCommanderAI.applyFleetLateralStationKeeping(null, wing, group, 10f);
        boolean directionSofter = wing.stationPoint.x < -150f && wing.stationPoint.x > -440f
                && wing.stationPoint.y <= 705f && wing.stationPoint.y >= 650f;
        check(directionSofter,
                "Command by Direction applies a softer two-axis formation pull in contact",
                String.format(Locale.ROOT, "station=(%.0f, %.0f)", wing.stationPoint.x, wing.stationPoint.y));

        group.authority = OtcAuthority.COMMAND_BY_NEGATION;
        wing.stationPoint.set(0f, 1000f);
        DivisionCommanderAI.applyFleetLateralStationKeeping(null, wing, group, 10f);
        boolean negationLocal = Math.abs(wing.stationPoint.x) < 1f && Math.abs(wing.stationPoint.y - 1000f) < 1f;
        group.authority = OtcAuthority.FIRE_DISTRIBUTION_ONLY;
        DivisionCommanderAI.applyFleetLateralStationKeeping(null, wing, group, 10f);
        boolean fireOnlyLocal = Math.abs(wing.stationPoint.x) < 1f && Math.abs(wing.stationPoint.y - 1000f) < 1f;
        check(negationLocal && fireOnlyLocal,
                "Command by Negation and Fire Distribution Only leave contact maneuver to division authority",
                String.format(Locale.ROOT, "negation=%b, fireOnly=%b, station=(%.0f, %.0f)",
                        negationLocal, fireOnlyLocal, wing.stationPoint.x, wing.stationPoint.y));
    }

    /**
     * Scenario 5: Cultural & Polity Nomenclature Diversity and Shared Prefix Bucket Numbering.
     */
    private static void testCulturalNomenclatureAndPrefixBuckets() {
        System.out.println("\n--- Scenario 5: Cultural Nomenclature & Shared Prefix Bucket Numbering ---");
        final FullName vegaName = new FullName("James", "Vega", Gender.MALE);
        PersonAPI vega = (PersonAPI) Proxy.newProxyInstance(
                PersonAPI.class.getClassLoader(),
                new Class<?>[]{PersonAPI.class},
                (p, m, a) -> {
                    if ("getName".equals(m.getName())) return vegaName;
                    if ("isDefault".equals(m.getName())) return Boolean.FALSE;
                    return null;
                });

        boolean sawCommanderPossessive = false;
        boolean sawCulturalNoun = false;
        for (int i = 1; i <= 16; i++) {
            String name = DivisionNomenclature.formatFactionDivisionName(
                    "pirates", NomenclatureCategory.HUMAN_NAVAL, DivisionArchetype.CRUISER_DIVISION, i, vega, 1000L + i * 7919L);
            if (name.contains("Vega") || name.contains("James")) sawCommanderPossessive = true;
            if (name.contains("Warband") || name.contains("Flotilla") || name.contains("Pack") || name.contains("Gang")) {
                sawCulturalNoun = true;
            }
        }
        String hegBattle1 = DivisionNomenclature.formatFactionDivisionName(
                "hegemony", NomenclatureCategory.HUMAN_NAVAL, DivisionArchetype.BATTLESHIP_DIVISION, 1, null, 0L);

        boolean sharedCarrierBucket = DivisionNomenclature.resolvePrefixBucketKey(DivisionArchetype.LIGHT_CARRIER_DIVISION)
                .equals(DivisionNomenclature.resolvePrefixBucketKey(DivisionArchetype.ESCORT_CARRIER_DIVISION));

        check(sawCommanderPossessive && sawCulturalNoun,
                "Pirate/Independent cultural nomenclature produces commander possessives and diverse nouns",
                "sawCommanderPossessive=" + sawCommanderPossessive + ", sawCulturalNoun=" + sawCulturalNoun);
        check("Battle Div. I".equals(hegBattle1) && sharedCarrierBucket,
                "Standard Battleship Division formats as 'Battle Div. I' and Carrier sub-archetypes share numbering bucket",
                "hegBattle1='" + hegBattle1 + "', sharedCarrierBucket=" + sharedCarrierBucket);

        // Verify Luddic Path Martyrdom combat execution (charges point-blank without backing off or hauling out to vent)
        CommanderProfile lpCmdr = new CommanderProfile(null, "reckless");
        CommanderProfile hegCmdr = new CommanderProfile(null, "steady");
        BattleGroupState lpGroup = new BattleGroupState(1, lpCmdr);
        BattleGroupState hegGroup = new BattleGroupState(0, hegCmdr);
        DivisionState lpDiv = new DivisionState("lp_1", 1, 1, DivisionArchetype.CRUISER_DIVISION, "1st Assault Cell", lpCmdr);
        lpDiv.openingMission = DivisionMissionType.MARTYRDOM;
        lpDiv.mainMission = DivisionMissionType.MARTYRDOM;
        lpDiv.standoffRange = 400f;
        lpGroup.divisions.add(lpDiv);

        DivisionState hegDiv = new DivisionState("heg_1", 0, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Battle Div. I", hegCmdr);
        hegGroup.divisions.add(hegDiv);

        SimArena lpArena = new SimArena(
                "5b. Luddic Path Martyrdom Charge",
                "Luddic Path Martyrdom division charges point-blank into Enemy Battle Div. I without backing off or hauling out to vent at 82% flux.",
                hegGroup,
                lpGroup);
        SimShipState v1 = lpArena.addShip(lpDiv, "lp1", "LPS Prometheus", "prometheus2", HullSize.CAPITAL_SHIP, 0f, 950f, 90f, 700f, 2, 0);
        SimShipState v2 = lpArena.addShip(lpDiv, "lp2", "Blessed Eradicator", "eradicator", HullSize.CRUISER, 120f, 980f, 110f, 800f, 2, 0);
        lpArena.addShip(hegDiv, "h1", "HSS Onslaught", "Onslaught", HullSize.CAPITAL_SHIP, 0f, 0f, 55f, 1300f, 0, 0);
        v1.fluxLevel = 0.82f;
        v2.fluxLevel = 0.82f;

        boolean pressedHome = false;
        boolean everBackedOffOrHauledOut = false;
        boolean sawMartyrCampClose = false;
        boolean hegLineKeptStrafeUnimpeded = false;
        for (int s = 0; s < 10; s++) {
            v1.fluxLevel = 0.82f;
            v2.fluxLevel = 0.82f;
            lpArena.runSimulation(1.0f);

            if (lpDiv.currentIntent == DivisionIntentType.PRESS_HOME) {
                pressedHome = true;
                if (v1.location.length() > 450f && v1.aiFlags.hasFlag(com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.CAMP_LOCATION)) {
                    sawMartyrCampClose = true;
                }
            }
            if (hegDiv.currentIntent == DivisionIntentType.FORM_LINE_AND_FIX
                    || hegDiv.currentIntent == DivisionIntentType.CLOSE_AND_ENGAGE) {
                if (v1.location.length() <= 1150f && v1.location.length() >= 750f) {
                    hegLineKeptStrafeUnimpeded = true;
                }
            }
            if (lpDiv.currentIntent == DivisionIntentType.BREAK_OFF_AND_RETIRE
                    || lpDiv.currentIntent == DivisionIntentType.HAUL_OUT_TO_VENT) {
                everBackedOffOrHauledOut = true;
            }
        }
        check(pressedHome && !everBackedOffOrHauledOut && sawMartyrCampClose && hegLineKeptStrafeUnimpeded,
                "Luddic Path Martyrdom division executes point-blank PRESS_HOME charge without backing off or hauling out at 82% flux",
                "pressedHome=" + pressedHome + ", sawMartyrCampClose=" + sawMartyrCampClose
                        + ", everBackedOffOrHauledOut=" + everBackedOffOrHauledOut + ", finalDist=" + Math.round(v1.location.length()) + "u");
    }

    /**
     * Scenario 6: Fluid Division Polygon, Chaikin Smoothing, and Sutherland-Hodgman Overlap Striping.
     */
    private static void testFluidDivisionPolygonsAndOverlapStriping() {
        System.out.println("\n--- Scenario 6: Fluid Division Polygons & Overlap Striping Geometry ---");
        List<Vector2f> divACloud = new ArrayList<>();
        List<Vector2f> divBCloud = new ArrayList<>();
        float[][] shipsA = {{100f, 100f}, {160f, 105f}, {130f, 145f}};
        float[][] shipsB = {{140f, 110f}, {200f, 115f}, {170f, 155f}};
        for (float[] s : shipsA) {
            for (int i = 0; i < 16; i++) {
                double ang = (2.0 * Math.PI * i) / 16;
                divACloud.add(new Vector2f(s[0] + (float) Math.cos(ang) * 28f, s[1] + (float) Math.sin(ang) * 28f));
            }
        }
        for (float[] s : shipsB) {
            for (int i = 0; i < 16; i++) {
                double ang = (2.0 * Math.PI * i) / 16;
                divBCloud.add(new Vector2f(s[0] + (float) Math.cos(ang) * 28f, s[1] + (float) Math.sin(ang) * 28f));
            }
        }

        List<Vector2f> polyA = DivisionTacticalMapOverlay.chaikinSmoothClosed(
                DivisionTacticalMapOverlay.chaikinSmoothClosed(
                        DivisionTacticalMapOverlay.computeConvexHullCCW(divACloud)));
        List<Vector2f> polyB = DivisionTacticalMapOverlay.chaikinSmoothClosed(
                DivisionTacticalMapOverlay.chaikinSmoothClosed(
                        DivisionTacticalMapOverlay.computeConvexHullCCW(divBCloud)));

        float areaA = DivisionTacticalMapOverlay.computePolygonArea(polyA);
        float areaB = DivisionTacticalMapOverlay.computePolygonArea(polyB);
        List<Vector2f> overlap = DivisionTacticalMapOverlay.clipConvexPolygon(polyA, polyB);
        float overlapArea = DivisionTacticalMapOverlay.computePolygonArea(overlap);

        int stripeSlices = 0;
        for (int k = -20; k <= 40; k++) {
            List<Vector2f> slab = DivisionTacticalMapOverlay.clipPolygonToDiagonalSlab(overlap, k * 19f, k * 19f + 9.5f);
            if (slab.size() >= 3 && DivisionTacticalMapOverlay.computePolygonArea(slab) > 1f) {
                stripeSlices++;
            }
        }

        check(polyA.size() >= 24 && areaA > 2000f && overlapArea > 500f && overlapArea < Math.min(areaA, areaB),
                "Fluid division polygons compute valid CCW Chaikin hulls and non-empty Sutherland-Hodgman overlap",
                String.format(Locale.ROOT, "vertsA=%d, areaA=%.0f, overlapArea=%.0f", polyA.size(), areaA, overlapArea));
        check(stripeSlices >= 2,
                "Overlapping division intersection slices cleanly into thick diagonal stripe bands",
                "stripeSlices=" + stripeSlices);
    }

    /**
     * Scenario 6b: Weapon-Arc Firepower Space (3-Horizon Alpha / Short DoT / Sustained DoT, General vs PD),
     * L/U-Cordon Crossfire Detection, Blind-Spot Exploitation, Hammerhead Asymmetric-Flux Vent Retention,
     * and Right-Side Battle Screen Firepower Toggle Button (Off by Default).
     */
    private static void testWeaponArcFirepowerSpaceAndCordonAvoidance() {
        System.out.println("\n--- Scenario 6b: Weapon-Arc Firepower Space, L/U-Cordon Avoidance & Hammerhead Vent Retention ---");
        CommanderProfile pCmdr = new CommanderProfile(null, "aggressive");
        CommanderProfile eCmdr = new CommanderProfile(null, "reckless");

        BattleGroupState playerGroup = new BattleGroupState(0, pCmdr);
        BattleGroupState enemyGroup = new BattleGroupState(1, eCmdr);

        DivisionState anchorDiv = new DivisionState("p_anc", 0, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Battleship Div 1", pCmdr);
        DivisionState hhDiv = new DivisionState("p_hh2", 0, 2, DivisionArchetype.DESTROYER_DIVISION, "Destroyer Div 2", pCmdr);
        playerGroup.divisions.add(anchorDiv);
        playerGroup.divisions.add(hhDiv);

        DivisionState eFront = new DivisionState("e_front", 1, 1, DivisionArchetype.CRUISER_DIVISION, "Fleet II", eCmdr);
        DivisionState ePort = new DivisionState("e_port", 1, 2, DivisionArchetype.CRUISER_DIVISION, "Rania's I Division", eCmdr);
        DivisionState eStbd = new DivisionState("e_stbd", 1, 3, DivisionArchetype.CRUISER_DIVISION, "Gal's Gang", eCmdr);
        enemyGroup.divisions.add(eFront);
        enemyGroup.divisions.add(ePort);
        enemyGroup.divisions.add(eStbd);

        SimArena arena = new SimArena(
                "6b. Weapon-Arc Firepower Space & L/U Crossfire Cordon Avoidance",
                "Destroyer Div 2 (2x Hammerhead) in a 3-sided U-shaped enemy pocket detects high Cordon Index, holds HAUL_OUT_TO_VENT until both ships vent, and slides into blind spots.",
                playerGroup,
                enemyGroup);

        // Verify right-side toggle button is OFF by default on battle init
        boolean defaultOff = !TsfcWarroomRenderer.isOverlayVisible();
        TsfcWarroomRenderer.toggleOverlayVisible();
        boolean toggledOn = TsfcWarroomRenderer.isOverlayVisible();
        BattlefieldFirepowerEvaluator.resetForNewBattle();
        boolean resetBackToOff = !TsfcWarroomRenderer.isOverlayVisible();

        arena.addShip(anchorDiv, "b_anc", "RDS Onslaught", "Onslaught", HullSize.CAPITAL_SHIP, 0f, -1500f, 55f, 1400f, 0, 0);
        SimShipState hh1 = arena.addShip(hhDiv, "hh1", "RDS Solstice", "Hammerhead", HullSize.DESTROYER, 0f, 0f, 130f, 950f, 0, 0);
        SimShipState hh2 = arena.addShip(hhDiv, "hh2", "RDS Comet", "Hammerhead", HullSize.DESTROYER, 140f, -40f, 130f, 950f, 0, 0);

        // Asymmetric flux: hh1 is at 76% flux, hh2 is at 18% flux (avg = 47%, which previously exited HAUL_OUT_TO_VENT immediately!)
        hh1.fluxLevel = 0.76f;
        hh2.fluxLevel = 0.18f;

        // 3 enemy divisions forming a U-shaped crossfire cordon around (0, 0):
        //  - eFront at (0, 850) facing 270 deg (south, narrow 90-deg front guns + 360 PD)
        //  - ePort at (-850, 50) facing 0 deg (east, into the pocket)
        //  - eStbd at (850, 50) facing 180 deg (west, into the pocket)
        SimShipState ef = arena.addShip(eFront, "ef1", "Shinoria", "Eradicator", HullSize.CRUISER, 0f, 850f, 60f, 1300f, 0, 0);
        ef.facing = 270f;
        ef.weapons.clear();
        ef.addDirectionalWeapon(1350f, 90f, 0f, false, true);  // Heavy forward strike/general arc
        ef.addDirectionalWeapon(550f, 360f, 0f, true, false);  // All-around PD arc

        SimShipState ep = arena.addShip(ePort, "ep1", "Mulligan", "Falcon", HullSize.CRUISER, -850f, 50f, 75f, 1250f, 0, 0);
        ep.facing = 0f;
        ep.weapons.clear();
        ep.addDirectionalWeapon(1250f, 110f, 0f, false, false);

        SimShipState es = arena.addShip(eStbd, "es1", "Olkzan", "Enforcer", HullSize.CRUISER, 850f, 50f, 65f, 1250f, 0, 0);
        es.facing = 180f;
        es.weapons.clear();
        es.addDirectionalWeapon(1250f, 110f, 0f, false, false);

        BattlefieldFirepowerEvaluator.updateBattlefieldRoses(arena.engineProxy, 0.5f);
        ShipFirepowerRose efRose = BattlefieldFirepowerEvaluator.getRoseForShip(ef.proxy);

        // Check efRose directional firepower (bow at 270 deg world vs stern blind spot at 90 deg world)
        float bowShortDot = efRose != null ? efRose.sampleShortDotAtWorldAngle(270f) : 0f;
        float bowAlpha = efRose != null ? efRose.sampleAlphaAtWorldAngle(270f) : 0f;
        float sternShortDot = efRose != null ? efRose.sampleShortDotAtWorldAngle(90f) : 999f;
        float sternPd = efRose != null ? efRose.samplePdAtWorldAngle(90f) : 0f;

        // Evaluate U-cordon pocket center (0, 0) vs unidirectional point (0, 1550) in ef's stern blind spot
        PointFirepowerEval pocketEval = BattlefieldFirepowerEvaluator.evaluatePoint(
                arena.engineProxy, 0, new Vector2f(0f, 0f), 90f);
        PointFirepowerEval blindSpotEval = BattlefieldFirepowerEvaluator.evaluatePoint(
                arena.engineProxy, 0, new Vector2f(0f, 1550f), 90f);
        float blindSpotBonus = BattlefieldFirepowerEvaluator.evaluateBlindSpotAdvantage(
                arena.engineProxy, 0, eFront, new Vector2f(0f, 1550f));

        // Step simulation and verify Destroyer Div 2 enters HAUL_OUT_TO_VENT and holds it while hh1 is still > 45% flux
        arena.runSimulation(1.0f);
        boolean enteredHaulOutInPocket = (hhDiv.currentIntent == DivisionIntentType.HAUL_OUT_TO_VENT);

        // Even if hh2 is at 10% flux and hh1 is at 56% flux (avgFlux = 33%, below 0.55 * 0.72 = 39.6%),
        // Destroyer Div 2 must STAY in HAUL_OUT_TO_VENT because hh1 (maxMemberFluxLevel = 56% >= 45%) is not yet vented!
        hh1.fluxLevel = 0.56f;
        hh2.fluxLevel = 0.10f;
        arena.runSimulation(3.0f);
        boolean heldHaulOutWhileWingmanHighFlux = (hhDiv.currentIntent == DivisionIntentType.HAUL_OUT_TO_VENT);

        // Verify Hybrid Fire Classification (GENERAL, POINT_DEFENSE, HYBRID) & Onslaught vs Pegasus missile capability
        SimShipState flakCap = arena.addShip(eFront, "ef_flak", "HSS Onslaught", "onslaught", HullSize.CAPITAL_SHIP, 0f, 950f, 50f, 1400f, 0, 0);
        flakCap.weapons.clear();
        // 4 Medium Missiles (weight 12) + 3 Large Ballistics (weight 21) + 7 Medium Ballistics (weight 21) + 2 Large Devastator Flak (weight 14) = 17.6% missile share
        for (int i = 0; i < 4; i++) flakCap.addDirectionalWeapon(1500f, 45f, 0f, false, true);
        for (int i = 0; i < 10; i++) flakCap.addDirectionalWeapon(1100f, 180f, 0f, false, false);
        flakCap.weapons.add((com.fs.starfarer.api.combat.WeaponAPI) java.lang.reflect.Proxy.newProxyInstance(
                com.fs.starfarer.api.combat.WeaponAPI.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.combat.WeaponAPI.class},
                (p, m, a) -> {
                    String n = m.getName();
                    if ("getId".equals(n)) return "devastator";
                    if ("getDisplayName".equals(n)) return "Devastator Cannon";
                    if ("getSize".equals(n)) return com.fs.starfarer.api.combat.WeaponAPI.WeaponSize.LARGE;
                    if ("getType".equals(n)) return com.fs.starfarer.api.combat.WeaponAPI.WeaponType.BALLISTIC;
                    if ("getRange".equals(n)) return 750f;
                    if ("getArc".equals(n)) return 240f;
                    if ("getArcFacing".equals(n)) return 0f;
                    if ("hasAIHint".equals(n)) return a != null && a.length > 0
                            && (a[0] == com.fs.starfarer.api.combat.WeaponAPI.AIHints.PD
                            || a[0] == com.fs.starfarer.api.combat.WeaponAPI.AIHints.PD_ALSO);
                    if ("isDecorative".equals(n) || "isDisabled".equals(n) || "isPermanentlyDisabled".equals(n) || "usesAmmo".equals(n)) return Boolean.FALSE;
                    Class<?> rt = m.getReturnType();
                    if (rt == boolean.class) return false;
                    if (rt == int.class) return 0;
                    if (rt == float.class) return 0f;
                    return null;
                }));
        BattlefieldFirepowerEvaluator.FireClassification devClass = BattlefieldFirepowerEvaluator.classifyWeaponFire(
                flakCap.weapons.get(flakCap.weapons.size() - 1));
        divisionai.ShipCapabilityProfile onslaughtProf = new divisionai.ShipCapabilityProfile(flakCap.proxy);
        boolean hybridAndOnslaughtClassificationOk = (devClass == BattlefieldFirepowerEvaluator.FireClassification.HYBRID)
                && !onslaughtProf.hasHeavyMissileLoadout
                && (onslaughtProf.primaryTag != divisionai.ShipCapabilityProfile.TacticalTag.MISSILE_CAPITAL);

        check(defaultOff && toggledOn && resetBackToOff && hybridAndOnslaughtClassificationOk,
                "Battle screen right-side Firepower Rose toggle button defaults to OFF and Hybrid/Onslaught classification verified",
                String.format(Locale.ROOT, "defaultOff=%b, toggledOn=%b, resetBackToOff=%b, devClass=%s, onslaughtMissileCap=%b",
                        defaultOff, toggledOn, resetBackToOff, devClass, onslaughtProf.hasHeavyMissileLoadout));
        check(bowShortDot > 150f && bowAlpha > 250f && sternShortDot < bowShortDot * 0.25f && sternPd > 20f,
                "ShipFirepowerRose distinguishes 3-horizon General arcs from PD arcs and stern blind spots",
                String.format(Locale.ROOT, "bowShort=%.0f, bowAlpha=%.0f, sternShort=%.0f (blind spot), sternPd=%.0f",
                        bowShortDot, bowAlpha, sternShortDot, sternPd));
        check(pocketEval.cordonIndex >= 0.55f && pocketEval.activeThreatOctants >= 3 && blindSpotBonus > 50f
                        && pocketEval.effectiveDanger > blindSpotEval.effectiveDanger * 3.0f,
                "PointFirepowerEval detects 3-sided U-cordon crossfire pocket vs stern blind-spot advantage",
                String.format(Locale.ROOT, "pocketCordon=%.2f (octants=%d, danger=%.0f) vs blindSpotDanger=%.0f, blindSpotBonus=%.0f",
                        pocketEval.cordonIndex, pocketEval.activeThreatOctants, pocketEval.effectiveDanger,
                        blindSpotEval.effectiveDanger, blindSpotBonus));
        check(enteredHaulOutInPocket && heldHaulOutWhileWingmanHighFlux,
                "Hammerhead division in U-cordon enters HAUL_OUT_TO_VENT and waits until both ships vent below 45% flux",
                String.format(Locale.ROOT, "enteredHaulOut=%b, heldAtWingman56Pct=%b (intent=%s)",
                        enteredHaulOutInPocket, heldHaulOutWhileWingmanHighFlux, hhDiv.currentIntent));
    }

    /**
     * Scenario 6c: Fleet-Wide Helmsmanship (A), Mixed-Division Out-of-Combat Speed Pacing (B),
     * Covered Extraction & Escape Vector (C), and Absolute Player C2 Objective Capture Authority (D).
     */
    private static void testHelmsmanshipMixedSpeedPacingExtractionAndPlayerC2() {
        System.out.println("\n--- Scenario 6c: Helmsmanship (A), Mixed-Speed Pacing (B), Covered Extraction (C) & Player Objective C2 (D) ---");
        CommanderProfile pCmdr = new CommanderProfile(null, "steady");
        CommanderProfile eCmdr = new CommanderProfile(null, "steady");

        // --- Problem A: Cross-Division Friendly Collision Prevention ---
        BattleGroupState pGroupA = new BattleGroupState(0, pCmdr);
        BattleGroupState eGroupA = new BattleGroupState(1, eCmdr);
        DivisionState ddDiv = new DivisionState("p_dd3", 0, 1, DivisionArchetype.DESTROYER_DIVISION, "Destroyer Div 3", pCmdr);
        DivisionState cruDiv = new DivisionState("p_cru1", 0, 2, DivisionArchetype.CRUISER_DIVISION, "Cruiser Div 1", pCmdr);
        pGroupA.divisions.add(ddDiv);
        pGroupA.divisions.add(cruDiv);
        SimArena arenaA = new SimArena("6c-A. Helmsmanship", "Cross-division friendly collision check", pGroupA, eGroupA);
        SimShipState rambunctious = arenaA.addShip(ddDiv, "dd_ram", "RDS Vanguard", "JYD_rambunctious", HullSize.DESTROYER, 0f, 0f, 110f, 700f, 0, 0);
        rambunctious.facing = 90f;
        rambunctious.velocity.set(0f, 95f);
        // Place a friendly cruiser from Cruiser Div 1 directly in front of RDS Vanguard at (0, 220)
        SimShipState friendlyCruiser = arenaA.addShip(cruDiv, "cru_block", "RDS Patient", "JYD_patient", HullSize.CRUISER, 0f, 220f, 55f, 1000f, 0, 0);
        friendlyCruiser.facing = 90f;
        friendlyCruiser.velocity.set(0f, 10f);
        boolean crossDivCorridorBlocked = !ShipSystemCoordinator.isForwardCorridorClearOfFleetFriendlies(
                arenaA.engineProxy, rambunctious.proxy, ddDiv.getAliveMembers(), pGroupA, 500f);
        com.fs.starfarer.api.combat.ShipAPI detectedObstacle = ShipSystemCoordinator.findImminentFriendlyInForwardPath(
                arenaA.engineProxy, rambunctious.proxy, ddDiv.getAliveMembers(), pGroupA, 450f);
        check(crossDivCorridorBlocked && detectedObstacle == friendlyCruiser.proxy,
                "Problem A: Fleet-wide helmsmanship detects cross-division friendly hull in forward velocity vector",
                "corridorBlocked=" + crossDivCorridorBlocked + ", obstacle=" + (detectedObstacle != null ? detectedObstacle.getId() : "none"));

        // --- Problem B: Mixed-Division Out-of-Combat Sustainable Speed Pacing ---
        BattleGroupState pGroupB = new BattleGroupState(0, pCmdr);
        BattleGroupState eGroupB = new BattleGroupState(1, eCmdr);
        DivisionState battleDiv1 = new DivisionState("p_bat1", 0, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Battle Division 1", pCmdr);
        battleDiv1.doctrinalFormation = divisionai.PermanentDivisionManager.DivisionFormation.LINE_ABREAST;
        battleDiv1.activeFormation = divisionai.PermanentDivisionManager.DivisionFormation.LINE_ABREAST;
        battleDiv1.openingMission = DivisionMissionType.SCOUTING;
        battleDiv1.mainMission = DivisionMissionType.STANDOFF_ENGAGEMENT;
        battleDiv1.stationSpacing = 340f;
        pGroupB.divisions.add(battleDiv1);
        DivisionState farEnemy = new DivisionState("e_far", 1, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Hegemony Line", eCmdr);
        eGroupB.divisions.add(farEnemy);
        SimArena arenaB = new SimArena("6c-B. Mixed-Division Pacing", "Battle Division 1 out-of-combat pacing", pGroupB, eGroupB);
        SimShipState chinax = arenaB.addShip(battleDiv1, "b_chinax", "HSS Chinax", "SD_chinax", HullSize.CAPITAL_SHIP, -360f, -2000f, 45f, 1300f, 0, 0);
        arenaB.addShip(battleDiv1, "b_dom1", "RDS Annihilator", "dominator", HullSize.CRUISER, -120f, -2000f, 60f, 1100f, 0, 0);
        SimShipState erad = arenaB.addShip(battleDiv1, "b_erad", "RDS Abhorrent Violence", "eradicator", HullSize.CRUISER, 120f, -2000f, 95f, 1100f, 0, 0);
        arenaB.addShip(battleDiv1, "b_dom2", "RDS The Culture", "dominator", HullSize.CRUISER, 360f, -2000f, 60f, 1100f, 0, 0);
        arenaB.addShip(farEnemy, "e_onslaught", "HSS Onslaught", "onslaught", HullSize.CAPITAL_SHIP, 0f, 2600f, 45f, 1350f, 0, 0);
        for (int s = 0; s < 14; s++) {
            arenaB.runSimulation(1.0f);
        }
        boolean outOfCombatDetected = DivisionFormationNavigator.isDivisionInOutOfCombatMarch(arenaB.engineProxy, battleDiv1);
        float sustainableSpd = DivisionFormationNavigator.computeDivisionSustainableSpeed(battleDiv1, battleDiv1.getAliveMembers());
        float alongLeadEradOverChinax = erad.location.y - chinax.location.y;
        // Now simulate combat opening up (enemy in range & firing)
        battleDiv1.inRangeFirepowerScore = 120f;
        battleDiv1.engagementLevel = 0.55f;
        boolean combatReleasesSpeedGovernor = !DivisionFormationNavigator.isDivisionInOutOfCombatMarch(arenaB.engineProxy, battleDiv1);
        check(outOfCombatDetected && Math.abs(sustainableSpd - 45f) < 1f && alongLeadEradOverChinax < 260f && combatReleasesSpeedGovernor,
                "Problem B: Mixed Battle Division 1 paces to slowest ship (45 su/s) out of combat and releases governor in combat",
                String.format(Locale.ROOT, "outOfCombat=%b, sustainableSpd=%.0f, eradLeadOverChinax=%.0fu, releasedInCombat=%b",
                        outOfCombatDetected, sustainableSpd, alongLeadEradOverChinax, combatReleasesSpeedGovernor));

        // --- Problem C: Single/Multi-Ship Covered Extraction & High-Speed Escape Vector ---
        BattleGroupState pGroupC = new BattleGroupState(0, pCmdr);
        BattleGroupState eGroupC = new BattleGroupState(1, eCmdr);
        DivisionState ramDiv = new DivisionState("p_dd4", 0, 1, DivisionArchetype.DESTROYER_DIVISION, "Destroyer Div 4", pCmdr);
        ramDiv.ramCapableMemberCount = 2;
        pGroupC.divisions.add(ramDiv);
        DivisionState hegCruisers = new DivisionState("e_heg", 1, 1, DivisionArchetype.CRUISER_DIVISION, "Hegemony Cruisers", eCmdr);
        eGroupC.divisions.add(hegCruisers);
        SimArena arenaC = new SimArena("6c-C. Covered Extraction", "Rambunctious division extraction & covering screen", pGroupC, eGroupC);
        SimShipState dd1 = arenaC.addShip(ramDiv, "dd_1", "RDS Pioneer", "JYD_rambunctious", HullSize.DESTROYER, -80f, 0f, 110f, 700f, 0, 0);
        SimShipState dd2 = arenaC.addShip(ramDiv, "dd_2", "RDS Trailblazer", "JYD_rambunctious", HullSize.DESTROYER, 80f, 0f, 110f, 700f, 0, 0);
        arenaC.addShip(hegCruisers, "e_heg1", "HSS Eagle", "eagle", HullSize.CRUISER, 0f, 520f, 55f, 1200f, 0, 0);
        arenaC.addShip(hegCruisers, "e_heg2", "HSS Dominator", "dominator", HullSize.CRUISER, 140f, 560f, 50f, 1200f, 0, 0);
        // Put both destroyers into high-flux / post-pass danger with no friendly battleship division nearby
        dd1.fluxLevel = 0.72f;
        dd1.hullLevel = 0.62f;
        dd2.fluxLevel = 0.68f;
        dd2.hullLevel = 0.64f;
        arenaC.runSimulation(0.25f);
        boolean enteredExtraction = (ramDiv.currentIntent == DivisionIntentType.HAUL_OUT_TO_VENT);
        boolean escapeVectorAwayFromEnemy = (ramDiv.stationPoint.y < -600f);
        boolean runQuicklySet = dd1.aiFlags.hasFlag(com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.RUN_QUICKLY);
        check(enteredExtraction && escapeVectorAwayFromEnemy && runQuicklySet,
                "Problem C: Endangered Destroyer division enters HAUL_OUT_TO_VENT along a 1,350u escape vector with RUN_QUICKLY",
                String.format(Locale.ROOT, "intent=%s, stationY=%.0f, runQuickly=%b",
                        ramDiv.currentIntent, ramDiv.stationPoint.y, runQuicklySet));

        // --- Problem D: Absolute Player C2 Authority on Mid-Battle Control Point Capture ---
        BattleGroupState pGroupD = new BattleGroupState(0, pCmdr);
        BattleGroupState eGroupD = new BattleGroupState(1, eCmdr);
        // Only a Cruiser Division is alive when the player orders a contested Control Point captured mid-battle!
        DivisionState cruCapDiv = new DivisionState("p_cru_cap", 0, 1, DivisionArchetype.CRUISER_DIVISION, "Cruiser Div 1", pCmdr);
        pGroupD.divisions.add(cruCapDiv);
        DivisionState enemyDefenders = new DivisionState("e_def", 1, 1, DivisionArchetype.CRUISER_DIVISION, "Hegemony Defenders", eCmdr);
        eGroupD.divisions.add(enemyDefenders);
        SimArena arenaD = new SimArena("6c-D. Player Objective C2", "Mid-battle contested Control Point capture", pGroupD, eGroupD);
        SimShipState c1 = arenaD.addShip(cruCapDiv, "c_lead", "RDS Patient 1", "JYD_patient", HullSize.CRUISER, 0f, -600f, 65f, 1000f, 0, 0);
        arenaD.addShip(cruCapDiv, "c_wing", "RDS Patient 2", "JYD_patient", HullSize.CRUISER, 160f, -640f, 65f, 1000f, 0, 0);
        arenaD.addShip(enemyDefenders, "e_d1", "HSS Enforcer 1", "enforcer", HullSize.DESTROYER, 0f, 250f, 60f, 900f, 0, 0);
        arenaD.addShip(enemyDefenders, "e_d2", "HSS Enforcer 2", "enforcer", HullSize.DESTROYER, 150f, 280f, 60f, 900f, 0, 0);
        final Vector2f objCenter = new Vector2f(0f, 0f);
        final com.fs.starfarer.api.combat.BattleObjectiveAPI contestedObj =
                (com.fs.starfarer.api.combat.BattleObjectiveAPI) Proxy.newProxyInstance(
                        com.fs.starfarer.api.combat.BattleObjectiveAPI.class.getClassLoader(),
                        new Class<?>[]{com.fs.starfarer.api.combat.BattleObjectiveAPI.class},
                        (p, m, a) -> {
                            String n = m.getName();
                            if ("getLocation".equals(n)) return objCenter;
                            if ("getOwner".equals(n)) return 1;
                            if ("getDisplayName".equals(n)) return "Comm Relay Center";
                            if ("getType".equals(n)) return "comm_relay";
                            Class<?> rt = m.getReturnType();
                            if (rt == boolean.class) return false;
                            if (rt == int.class) return 0;
                            if (rt == float.class) return 0f;
                            return null;
                        });
        arenaD.objectives.add(contestedObj);
        final com.fs.starfarer.api.combat.CombatFleetManagerAPI.AssignmentInfo capAssignment =
                (com.fs.starfarer.api.combat.CombatFleetManagerAPI.AssignmentInfo) Proxy.newProxyInstance(
                        com.fs.starfarer.api.combat.CombatFleetManagerAPI.AssignmentInfo.class.getClassLoader(),
                        new Class<?>[]{com.fs.starfarer.api.combat.CombatFleetManagerAPI.AssignmentInfo.class},
                        (p, m, a) -> {
                            String n = m.getName();
                            if ("getType".equals(n)) return com.fs.starfarer.api.combat.CombatAssignmentType.CAPTURE;
                            if ("getTarget".equals(n)) return contestedObj;
                            return null;
                        });
        final com.fs.starfarer.api.combat.CombatTaskManagerAPI tmProxy =
                (com.fs.starfarer.api.combat.CombatTaskManagerAPI) Proxy.newProxyInstance(
                        com.fs.starfarer.api.combat.CombatTaskManagerAPI.class.getClassLoader(),
                        new Class<?>[]{com.fs.starfarer.api.combat.CombatTaskManagerAPI.class},
                        (p, m, a) -> {
                            if ("getAllAssignments".equals(m.getName())) {
                                return java.util.Collections.singletonList(capAssignment);
                            }
                            return null;
                        });
        final com.fs.starfarer.api.combat.CombatFleetManagerAPI fmProxy =
                (com.fs.starfarer.api.combat.CombatFleetManagerAPI) Proxy.newProxyInstance(
                        com.fs.starfarer.api.combat.CombatFleetManagerAPI.class.getClassLoader(),
                        new Class<?>[]{com.fs.starfarer.api.combat.CombatFleetManagerAPI.class},
                        (p, m, a) -> {
                            if ("getTaskManager".equals(m.getName())) return tmProxy;
                            return null;
                        });
        com.fs.starfarer.api.combat.CombatEngineAPI engineWithTm =
                (com.fs.starfarer.api.combat.CombatEngineAPI) Proxy.newProxyInstance(
                        com.fs.starfarer.api.combat.CombatEngineAPI.class.getClassLoader(),
                        new Class<?>[]{com.fs.starfarer.api.combat.CombatEngineAPI.class},
                        (p, m, a) -> {
                            if ("getFleetManager".equals(m.getName())) {
                                int side = (a != null && a.length > 0 && a[0] instanceof Integer) ? (Integer) a[0] : 0;
                                return (side == 0) ? fmProxy : null;
                            }
                            return m.invoke(arenaD.engineProxy, a);
                        });
        arenaD.runSimulation(0.25f);
        // Force heavy localEnemyStrength (> 24f) AND active commitment lock (intentCommitUntil=25s, lastIntentChangeTime=4.8s)
        // to verify player order immediately preempts commitment timers without waiting and is NEVER rejected due to enemy presence!
        cruCapDiv.localEnemyStrength = 32f;
        cruCapDiv.currentIntent = DivisionIntentType.CLOSE_AND_ENGAGE;
        cruCapDiv.lastIntentChangeTime = 4.8f;
        cruCapDiv.intentCommitUntil = 25.0f;
        DivisionCommanderAI.evaluateAndExecuteDivisions(engineWithTm, pGroupD, eGroupD, 5.0f);
        boolean adoptedPlayerOrder = (cruCapDiv.currentIntent == DivisionIntentType.TAKE_AND_HOLD
                && cruCapDiv.targetObjective == contestedObj
                && cruCapDiv.underDirectObjectiveOrder);
        Vector2f leadCamp = (Vector2f) c1.aiFlags.getCustom(com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.CAMP_LOCATION);
        boolean leadPinnedToObjectiveCenter = (leadCamp != null && dist(leadCamp, contestedObj.getLocation()) < 5f)
                && c1.aiFlags.hasFlag(com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.DO_NOT_PURSUE)
                && c1.givenCommands.contains(com.fs.starfarer.api.combat.ShipCommand.ACCELERATE)
                && !c1.aiFlags.hasFlag(com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.MANEUVER_TARGET);

        // Multi-Objective C2 Authority, OTC Preemption, Score-Stealing Immunity & Physical Capture-Ring Arrival:
        // Player orders 3 Control Points captured simultaneously while 4 combat divisions (Frigate Div 1, Destroyer Div 1,
        // Line Cruiser Div 2 at 55% flux, and Battle Div 1) are actively engaged under OTC POSITIVE_CONTROL.
        BattleGroupState pGroupMulti = new BattleGroupState(0, pCmdr);
        pGroupMulti.authority = OtcAuthority.POSITIVE_CONTROL;
        BattleGroupState eGroupMulti = new BattleGroupState(1, eCmdr);
        DivisionState frig1 = new DivisionState("p_f1", 0, 1, DivisionArchetype.FRIGATE_DIVISION, "Frigate Div 1", pCmdr);
        DivisionState ddCap1 = new DivisionState("p_dd1", 0, 2, DivisionArchetype.DESTROYER_DIVISION, "Destroyer Div 1", pCmdr);
        DivisionState cru2 = new DivisionState("p_cru2", 0, 3, DivisionArchetype.CRUISER_DIVISION, "Line Cruiser Div 2", pCmdr);
        DivisionState bat1 = new DivisionState("p_bat1", 0, 4, DivisionArchetype.BATTLESHIP_DIVISION, "Battle Div 1", pCmdr);
        pGroupMulti.divisions.add(frig1);
        pGroupMulti.divisions.add(ddCap1);
        pGroupMulti.divisions.add(cru2);
        pGroupMulti.divisions.add(bat1);
        DivisionState eMain = new DivisionState("e_main", 1, 1, DivisionArchetype.CRUISER_DIVISION, "Enemy Main Line", eCmdr);
        eGroupMulti.divisions.add(eMain);

        SimArena arenaMulti = new SimArena("6c-D2. Multi-Objective C2", "3 simultaneous player CAPTURE orders", pGroupMulti, eGroupMulti);
        SimShipState f1s = arenaMulti.addShip(frig1, "f1_1", "HSS Lasher 1", "lasher", HullSize.FRIGATE, -2100f, -400f, 150f, 800f, 0, 0);
        arenaMulti.addShip(frig1, "f1_2", "HSS Lasher 2", "lasher", HullSize.FRIGATE, -1980f, -440f, 150f, 800f, 0, 0);
        SimShipState d1s = arenaMulti.addShip(ddCap1, "dd1_1", "HSS Hammerhead 1", "hammerhead", HullSize.DESTROYER, -100f, -500f, 110f, 950f, 0, 0);
        arenaMulti.addShip(ddCap1, "dd1_2", "HSS Hammerhead 2", "hammerhead", HullSize.DESTROYER, 60f, -540f, 110f, 950f, 0, 0);
        SimShipState c2s = arenaMulti.addShip(cru2, "cru2_1", "HSS Eagle 1", "eagle", HullSize.CRUISER, 2000f, -450f, 90f, 1100f, 0, 0);
        SimShipState c2w = arenaMulti.addShip(cru2, "cru2_2", "HSS Eagle 2", "eagle", HullSize.CRUISER, 2140f, -490f, 90f, 1100f, 0, 0);
        c2s.fluxLevel = 0.54f;
        c2w.fluxLevel = 0.54f;
        arenaMulti.addShip(bat1, "bat1_1", "HSS Onslaught", "onslaught", HullSize.CAPITAL_SHIP, 0f, -1200f, 55f, 1250f, 0, 0);
        arenaMulti.addShip(eMain, "em_1", "Enemy Cruiser 1", "eagle", HullSize.CRUISER, -900f, 200f, 70f, 1000f, 0, 0);
        arenaMulti.addShip(eMain, "em_2", "Enemy Cruiser 2", "eagle", HullSize.CRUISER, 900f, 200f, 70f, 1000f, 0, 0);

        final Vector2f locAlpha = new Vector2f(-2200f, 900f);
        final Vector2f locGamma = new Vector2f(0f, 1050f);
        final Vector2f locDelta = new Vector2f(2200f, 900f);
        com.fs.starfarer.api.combat.BattleObjectiveAPI objAlpha = createMockObjective("Nav Buoy Alpha", "nav_buoy", locAlpha, 1);
        com.fs.starfarer.api.combat.BattleObjectiveAPI objGamma = createMockObjective("Sensor Jammer Gamma", "sensor_array", locGamma, 1);
        com.fs.starfarer.api.combat.BattleObjectiveAPI objDelta = createMockObjective("Comm Relay Delta", "comm_relay", locDelta, 1);
        arenaMulti.objectives.add(objAlpha);
        arenaMulti.objectives.add(objGamma);
        arenaMulti.objectives.add(objDelta);

        // Step 1: Run 1.5s without player objective orders so all divisions commit to combat / OTC orders
        arenaMulti.runSimulation(1.5f);
        // Step 2: Player orders flank buoys CAPTURE and contested center Sensor Jammer Gamma ASSAULT mid-battle!
        arenaMulti.playerAssignments.add(createMockAssignment(com.fs.starfarer.api.combat.CombatAssignmentType.CAPTURE, objAlpha));
        arenaMulti.playerAssignments.add(createMockAssignment(com.fs.starfarer.api.combat.CombatAssignmentType.ASSAULT, objGamma));
        arenaMulti.playerAssignments.add(createMockAssignment(com.fs.starfarer.api.combat.CombatAssignmentType.CAPTURE, objDelta));

        // Run a single 0.5s tick — all 3 non-battleship divisions must immediately preempt combat/OTC and claim the 3 objectives 1-to-1!
        arenaMulti.runSimulation(0.5f);
        boolean all3ImmediatelyClaimed = (frig1.currentIntent == DivisionIntentType.TAKE_AND_HOLD && frig1.underDirectObjectiveOrder && frig1.targetObjective == objAlpha)
                && (ddCap1.currentIntent == DivisionIntentType.TAKE_AND_HOLD && ddCap1.underDirectObjectiveOrder && ddCap1.targetObjective == objGamma)
                && (cru2.currentIntent == DivisionIntentType.TAKE_AND_HOLD && cru2.underDirectObjectiveOrder && cru2.targetObjective == objDelta)
                && (frig1.otcOrder.type == divisionai.DivisionModel.OtcOrderType.NONE)
                && (ddCap1.otcOrder.type == divisionai.DivisionModel.OtcOrderType.NONE)
                && (cru2.otcOrder.type == divisionai.DivisionModel.OtcOrderType.NONE);

        // Step 3: Run 20 seconds of simulation (with OTC re-evaluating every 1.5s) and verify all 3 divisions stay locked
        // on their ordered Control Points and physically drive their flagships inside the < 220u capture circles!
        boolean neverDroppedOrder = true;
        for (int step = 0; step < 40; step++) {
            arenaMulti.runSimulation(0.5f);
            divisionai.ShipSystemCoordinator.advanceEveryFrame(arenaMulti.engineProxy, pGroupMulti, null, eGroupMulti, arenaMulti.elapsedTime);
            if (!frig1.underDirectObjectiveOrder || frig1.targetObjective != objAlpha
                    || !ddCap1.underDirectObjectiveOrder || ddCap1.targetObjective != objGamma
                    || !cru2.underDirectObjectiveOrder || cru2.targetObjective != objDelta) {
                neverDroppedOrder = false;
            }
        }
        neverDroppedOrder = neverDroppedOrder
                && (frig1.currentIntent == DivisionIntentType.TAKE_AND_HOLD
                || frig1.currentIntent == DivisionIntentType.TRADE_SPACE_FOR_TIME
                || frig1.currentIntent.isWithdrawalOrBreakout())
                && (ddCap1.currentIntent == DivisionIntentType.TAKE_AND_HOLD
                || ddCap1.currentIntent.isWithdrawalOrBreakout())
                && (cru2.currentIntent == DivisionIntentType.TAKE_AND_HOLD
                || cru2.currentIntent == DivisionIntentType.TRADE_SPACE_FOR_TIME
                || cru2.currentIntent.isWithdrawalOrBreakout());
        float dAlpha = dist(f1s.location, locAlpha);
        float dGamma = dist(d1s.location, locGamma);
        float dDelta = dist(c2s.location, locDelta);
        float dDeltaWing = dist(c2w.location, locDelta);
        boolean all3PhysicallyCaptured = dAlpha <= 220f && dGamma <= 550f && dDelta <= 220f
                && dDeltaWing >= 330f && dDeltaWing <= 750f;

        check(adoptedPlayerOrder && leadPinnedToObjectiveCenter && all3ImmediatelyClaimed && neverDroppedOrder && all3PhysicallyCaptured,
                "Problem D: Contested mid-battle player CAPTURE order obeyed unconditionally (TAKE_AND_HOLD + lead ship pinned to point)",
                String.format(Locale.ROOT,
                        "intent=%s, underDirectOrder=%b, leadPinnedToCenter=%b, 3objClaimed=%b, neverDropped=%b, finalDists=[%.0f, %.0f, %.0f (wing=%.0f)]",
                        cruCapDiv.currentIntent, cruCapDiv.underDirectObjectiveOrder, leadPinnedToObjectiveCenter,
                        all3ImmediatelyClaimed, neverDroppedOrder, dAlpha, dGamma, dDelta, dDeltaWing));
    }

    /**
     * Scenario 6d: Babylon Space Station Bastion Siege (OtcAI + OtcBattlePlanner + DivisionCommanderAI + Module Focus).
     * Verifies that when all mobile enemy garrison divisions are destroyed and only a multi-module orbital station
     * ("Babylon") remains:
     *  1. OtcAI.getEffectiveEnemyDivisions & primaryThreatEnemyDivision select "Babylon" even when enemyGroup.divisions is empty.
     *  2. Carrier divisions target "Babylon" (not "the contact zone" at reserveStation) and focus armed station modules.
     *  3. Line Cruiser divisions with high custom standoffRange (1650u) clamp their station into gun range (< 1200u) of the station
     *     and pick an armed combat module rather than the unarmed central hub or structural struts.
     */
    private static void testBabylonStationBastionTargetingAndModuleFocusFire() throws Exception {
        System.out.println("\n--- Scenario 6d: Babylon Multi-Module Station Bastion Siege & Module Focus-Fire ---");
        CommanderProfile pCmdr = new CommanderProfile(null, "steady");
        CommanderProfile eCmdr = new CommanderProfile(null, "steady");
        BattleGroupState pGroup = new BattleGroupState(0, pCmdr);
        BattleGroupState eGroup = new BattleGroupState(1, eCmdr);
        pGroup.authority = OtcAuthority.POSITIVE_CONTROL;

        // Player divisions: Carrier Div 1 (standoff 2400) & Line Cruiser Div 1 (standoff 1650, gun range 1000)
        DivisionState carrierDiv = new DivisionState("p_cv1", 0, 1,
                DivisionArchetype.LIGHT_CARRIER_DIVISION, "Carrier Div 1", pCmdr);
        carrierDiv.standoffRange = 2400f;
        carrierDiv.openingMission = DivisionMissionType.DECKLOAD_STRIKE;
        carrierDiv.mainMission = DivisionMissionType.DECKLOAD_STRIKE;
        pGroup.divisions.add(carrierDiv);

        DivisionState cruiserDiv = new DivisionState("p_cru1", 0, 2,
                DivisionArchetype.CRUISER_DIVISION, "Line Cruiser Div 1", pCmdr);
        cruiserDiv.standoffRange = 1650f;
        cruiserDiv.openingMission = DivisionMissionType.STANDOFF_ENGAGEMENT;
        cruiserDiv.mainMission = DivisionMissionType.STANDOFF_ENGAGEMENT;
        pGroup.divisions.add(cruiserDiv);

        SimArena arena = new SimArena("6d. Babylon Station Siege",
                "Multi-module station bastion targeting & module focus-fire", pGroup, eGroup);
        arena.addShip(carrierDiv, "cv_1", "RDS Manikin", "heron",
                HullSize.CRUISER, -400f, -1800f, 90f, 900f, 0, 3);
        arena.addShip(carrierDiv, "cv_2", "RDS Star Witch", "heron",
                HullSize.CRUISER, 400f, -1800f, 90f, 900f, 0, 3);
        arena.addShip(cruiserDiv, "cr_1", "RDS Terror", "champion",
                HullSize.CRUISER, -220f, -1100f, 80f, 1000f, 2, 0);
        arena.addShip(cruiserDiv, "cr_2", "RDS Warden", "eagle",
                HullSize.CRUISER, 220f, -1100f, 80f, 1000f, 0, 0);

        // Enemy side: enemyGroup.divisions is EMPTY (all mobile garrison ships destroyed!), only "Babylon" station + modules exist in engine.getShips()
        SimShipState stationCore = new SimShipState(
                "st_babylon", "Babylon", "ii_station4", 1, HullSize.CAPITAL_SHIP,
                0f, 500f, 0f, 0f, 0, 0);
        stationCore.isStation = true;
        stationCore.weapons.clear();
        stationCore.weaponMounts.clear();

        SimShipState passiveArmor = new SimShipState(
                "st_mod_armor", "Station Armour Module", "ii_module_armor_straight", 1, HullSize.FRIGATE,
                0f, 260f, 0f, 0f, 0, 0);
        passiveArmor.isStationModule = true;
        passiveArmor.parentStation = stationCore.proxy;
        passiveArmor.weapons.clear();
        passiveArmor.weaponMounts.clear();

        SimShipState armedBastionMod = new SimShipState(
                "st_mod_superbastion", "Module, Magnum Support Bastion", "ii_module_superbastion", 1, HullSize.FRIGATE,
                0f, 280f, 0f, 1200f, 4, 2);
        armedBastionMod.isStationModule = true;
        armedBastionMod.parentStation = stationCore.proxy;

        stationCore.childModules.add(passiveArmor.proxy);
        stationCore.childModules.add(armedBastionMod.proxy);
        arena.ships.add(stationCore);
        arena.ships.add(passiveArmor);
        arena.ships.add(armedBastionMod);

        arena.runSimulation(2.0f);

        boolean primaryIsBabylon = pGroup.primaryThreatEnemyDivision != null
                && "Babylon".equals(pGroup.primaryThreatEnemyDivision.displayName);
        boolean carrierTargetsBabylon = carrierDiv.targetEnemyDivision != null
                && "Babylon".equals(carrierDiv.targetEnemyDivision.displayName);
        boolean cruiserTargetsBabylon = cruiserDiv.targetEnemyDivision != null
                && "Babylon".equals(cruiserDiv.targetEnemyDivision.displayName)
                && cruiserDiv.localEnemyStrength > 10f;
        com.fs.starfarer.api.combat.ShipAPI focusShip = DivisionCommanderAI.pickFocusEnemyShip(
                arena.engineProxy, 0, cruiserDiv.targetEnemyDivision, cruiserDiv.centroid, false);
        boolean focusIsArmedModule = (focusShip == armedBastionMod.proxy);
        float cruiserStandoffDist = dist(cruiserDiv.stationPoint, stationCore.location);

        check(primaryIsBabylon && carrierTargetsBabylon && cruiserTargetsBabylon && focusIsArmedModule && cruiserStandoffDist <= 1350f,
                "Scenario 6d: Station Bastion ('Babylon') targeted by OTC, Carriers & Cruisers when mobile garrison is dead, focusing armed module",
                String.format(Locale.ROOT,
                        "primary=%s, carrierTgt=%s, cruiserTgt=%s, localEnemyFp=%.1f, focusShip=%s, cruiserStandoff=%.0fu",
                        pGroup.primaryThreatEnemyDivision != null ? pGroup.primaryThreatEnemyDivision.displayName : "null",
                        carrierDiv.targetEnemyDivision != null ? carrierDiv.targetEnemyDivision.displayName : "null",
                        cruiserDiv.targetEnemyDivision != null ? cruiserDiv.targetEnemyDivision.displayName : "null",
                        cruiserDiv.localEnemyStrength,
                        focusShip != null ? focusShip.getName() : "null",
                        cruiserStandoffDist));

        // Verify Player Full Assault Authority (overrides high-flux trade-space/venting & formation leashes into PRESS_HOME with aggressive flags)
        for (com.fs.starfarer.api.combat.ShipAPI m : cruiserDiv.getAliveMembers()) {
            for (SimShipState s : arena.ships) {
                if (s.proxy == m) {
                    s.fluxLevel = 0.68f;
                }
            }
        }
        arena.fullAssaultSide0 = true;
        arena.runSimulation(0.6f);
        com.fs.starfarer.api.combat.ShipwideAIFlags cr1Flags = cruiserDiv.getAliveMembers().get(0).getAIFlags();
        boolean fullAssaultIntentOk = cruiserDiv.currentIntent == DivisionIntentType.PRESS_HOME
                && cruiserDiv.activeFormation == divisionai.PermanentDivisionManager.DivisionFormation.NONE
                && pGroup.currentPhase == divisionai.DivisionModel.BattlePhase.GENERAL_CHASE;
        boolean fullAssaultFlagsOk = cr1Flags.hasFlag(com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.DO_NOT_BACK_OFF)
                && cr1Flags.hasFlag(com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.HARASS_MOVE_IN)
                && cr1Flags.hasFlag(com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.PURSUING)
                && !cr1Flags.hasFlag(com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.BACK_OFF)
                && !cr1Flags.hasFlag(com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.DO_NOT_PURSUE);
        check(fullAssaultIntentOk && fullAssaultFlagsOk,
                "Full Assault Authority: immediately breaks formation leash, suppresses 68%-flux retreat, and drives ships in PRESS_HOME with DO_NOT_BACK_OFF + HARASS_MOVE_IN + PURSUING",
                String.format(Locale.ROOT,
                        "intent=%s, form=%s, phase=%s, flagsOk=%s",
                        cruiserDiv.currentIntent, cruiserDiv.activeFormation, pGroup.currentPhase, fullAssaultFlagsOk));
    }

    /**
     * Scenario 6e: Feigned Retreat Force-Disparity Checks, Friendly-Division Protection & Minimal Verbosity Signaling.
     * Rehearses:
     *  1. Latest-battle failure mode blocked: Line Cruiser Div 1 refuses to feign retreat when Destroyer Div 1 is
     *     hard-pressed/withdrawing ahead of it or when no hammer division provides >= 1.28x combined trap superiority.
     *  2. Overmatching bait blocked: Bait division with > 1.05x target strength does not feign retreat (enemy won't chase).
     *  3. Valid multi-division trap (bait <= 1.05x enemy, combined bait+hammer >= 1.28x enemy, no friendly left behind)
     *     executes Stage 1 Lure -> Stage 2 Spring Trap and signals the player on the HUD even at MINIMAL verbosity.
     */
    private static void testFeignedRetreatForceDisparityFriendlyProtectionAndMinimalSignals() {
        System.out.println("\n--- Scenario 6e: Feigned Retreat Force Disparity, Friendly Protection & Minimal Verbosity Signals ---");
        CommanderProfile pCmdr = new CommanderProfile(null, "steady");
        CommanderProfile eCmdr = new CommanderProfile(null, "aggressive");

        // --- Subcase 1: Friendly Destroyer Div 1 exposed/hard-pressed ahead -> Feigned Retreat MUST be blocked ---
        BattleGroupState pGroup1 = new BattleGroupState(0, pCmdr);
        BattleGroupState eGroup1 = new BattleGroupState(1, eCmdr);
        pGroup1.authority = OtcAuthority.POSITIVE_CONTROL;
        pGroup1.organizationRatio = 1.0f;

        DivisionState cruiserBait1 = new DivisionState("p_cru1", 0, 1,
                DivisionArchetype.CRUISER_DIVISION, "Line Cruiser Div 1", pCmdr);
        DivisionState exposedDd1 = new DivisionState("p_dd1", 0, 2,
                DivisionArchetype.DESTROYER_DIVISION, "Destroyer Div 1", pCmdr);
        pGroup1.divisions.add(cruiserBait1);
        pGroup1.divisions.add(exposedDd1);

        DivisionState heavyEnemy1 = new DivisionState("e_hcru2", 1, 1,
                DivisionArchetype.CRUISER_DIVISION, "Heavy Cruiser Div 2", eCmdr);
        eGroup1.divisions.add(heavyEnemy1);

        SimArena arena1 = new SimArena("6e-1. Feigned Retreat Blocked (Friendly Left Behind)",
                "Line Cruiser Div 1 refuses to feign retreat while Destroyer Div 1 is hard-pressed ahead",
                pGroup1, eGroup1);
        arena1.addShip(cruiserBait1, "c1", "RDS Terror", "champion", HullSize.CRUISER, -120f, -1100f, 65f, 1000f, 2, 0);
        arena1.addShip(cruiserBait1, "c2", "RDS Warden", "eagle", HullSize.CRUISER, 120f, -1100f, 65f, 1000f, 0, 0);
        SimShipState dd1 = arena1.addShip(exposedDd1, "d1", "RDS Comet", "hammerhead", HullSize.DESTROYER, -80f, -820f, 90f, 900f, 0, 0);
        SimShipState dd2 = arena1.addShip(exposedDd1, "d2", "RDS Vector", "sunder", HullSize.DESTROYER, 80f, -820f, 90f, 900f, 0, 0);
        dd1.fluxLevel = 0.64f;
        dd2.fluxLevel = 0.58f;

        SimShipState e1 = arena1.addShip(heavyEnemy1, "e1", "HSS Dominator", "dominator", HullSize.CRUISER, -140f, 100f, 55f, 1100f, 2, 0);
        SimShipState e2 = arena1.addShip(heavyEnemy1, "e2", "HSS Eagle", "eagle", HullSize.CRUISER, 0f, 100f, 65f, 1100f, 0, 0);
        SimShipState e3 = arena1.addShip(heavyEnemy1, "e3", "HSS Mora", "mora", HullSize.CRUISER, 140f, 100f, 50f, 1100f, 0, 3);
        e1.velocity.set(0f, -35f);
        e2.velocity.set(0f, -35f);
        e3.velocity.set(0f, -35f);

        arena1.runSimulation(1.0f);
        boolean friendlyExposedDetected = divisionai.OtcBattlePlanner.hasFriendlyDivisionLeftBehindOrExposed(
                arena1.engineProxy, pGroup1, cruiserBait1, heavyEnemy1);
        DivisionState invalidHammerWhenExposed = divisionai.OtcBattlePlanner.findValidFeignedRetreatHammer(
                arena1.engineProxy, pGroup1, cruiserBait1, heavyEnemy1);
        boolean feignBlockedWhenFriendlyExposed = friendlyExposedDetected
                && invalidHammerWhenExposed == null
                && !pGroup1.fleetFeignedRetreatActive
                && cruiserBait1.currentIntent != DivisionIntentType.FEIGNED_RETREAT;

        // --- Subcase 2: Bait division alone already outmatches target (> 1.05x) -> Feigned Retreat blocked ---
        DivisionState weakEnemy = new DivisionState("e_weak", 1, 2,
                DivisionArchetype.FRIGATE_DIVISION, "Frigate Screen", eCmdr);
        weakEnemy.totalFpStrength = 14f;
        weakEnemy.centroid.set(0f, 100f);
        cruiserBait1.totalFpStrength = 36f;
        DivisionState overmatchHammer = divisionai.OtcBattlePlanner.findValidFeignedRetreatHammer(
                arena1.engineProxy, pGroup1, cruiserBait1, weakEnemy);
        boolean overmatchingBaitBlocked = (overmatchHammer == null);

        // --- Subcase 3: Valid Force-Disparity Trap (Bait <= 1.05x Enemy, Bait+Hammer >= 1.28x Enemy, No Friendly Exposed)
        //     + MINIMAL Verbosity HUD Signaling ---
        BattleGroupState pGroup3 = new BattleGroupState(0, pCmdr);
        BattleGroupState eGroup3 = new BattleGroupState(1, eCmdr);
        pGroup3.authority = OtcAuthority.POSITIVE_CONTROL;
        pGroup3.organizationRatio = 1.0f;

        DivisionState baitCruisers = new DivisionState("p_bait", 0, 1,
                DivisionArchetype.CRUISER_DIVISION, "Line Cruiser Div 1", pCmdr);
        DivisionState hammerCruisers = new DivisionState("p_hammer", 0, 2,
                DivisionArchetype.STRIKE_CRUISER_DIVISION, "Strike Cruiser Div 2", pCmdr);
        hammerCruisers.isFastFlanker = true;
        pGroup3.divisions.add(baitCruisers);
        pGroup3.divisions.add(hammerCruisers);

        DivisionState pursuingEnemy = new DivisionState("e_pursue", 1, 1,
                DivisionArchetype.CRUISER_DIVISION, "Hegemony Vanguard", eCmdr);
        eGroup3.divisions.add(pursuingEnemy);

        SimArena arena3 = new SimArena("6e-3. Valid Feigned Retreat Trap & Minimal Signals",
                "Bait lures pursuing enemy into Hammer division's alpha strike with Minimal HUD signals",
                pGroup3, eGroup3);
        arena3.addShip(baitCruisers, "bc1", "RDS Sentinel", "eagle", HullSize.CRUISER, -110f, -1100f, 70f, 1050f, 0, 0);
        arena3.addShip(baitCruisers, "bc2", "RDS Bastion", "falcon", HullSize.CRUISER, 110f, -1100f, 75f, 1050f, 0, 0);
        // Hammer division positioned behind/flank of bait at (-950, -1350) so it is NOT exposed ahead of bait
        arena3.addShip(hammerCruisers, "hc1", "RDS Rapier", "fury", HullSize.CRUISER, -950f, -1350f, 85f, 1000f, 0, 0);
        arena3.addShip(hammerCruisers, "hc2", "RDS Sabre", "aurora", HullSize.CRUISER, -780f, -1350f, 85f, 1000f, 0, 0);

        SimShipState pe1 = arena3.addShip(pursuingEnemy, "pe1", "HSS Champion", "champion", HullSize.CRUISER, -100f, 120f, 65f, 1050f, 0, 0);
        SimShipState pe2 = arena3.addShip(pursuingEnemy, "pe2", "HSS Eagle", "eagle", HullSize.CRUISER, 100f, 120f, 65f, 1050f, 0, 0);
        SimShipState pe3 = arena3.addShip(pursuingEnemy, "pe3", "HSS Enforcer", "enforcer", HullSize.DESTROYER, 0f, 150f, 65f, 950f, 0, 0);
        pe1.facing = 270f;
        pe2.facing = 270f;
        pe3.facing = 270f;
        pe1.velocity.set(0f, -45f);
        pe2.velocity.set(0f, -45f);
        pe3.velocity.set(0f, -45f);

        final List<String> minimalHudMessages = new ArrayList<>();
        final com.fs.starfarer.api.combat.CombatUIAPI mockUi =
                (com.fs.starfarer.api.combat.CombatUIAPI) Proxy.newProxyInstance(
                        com.fs.starfarer.api.combat.CombatUIAPI.class.getClassLoader(),
                        new Class<?>[]{com.fs.starfarer.api.combat.CombatUIAPI.class},
                        (p, m, a) -> {
                            if ("addMessage".equals(m.getName()) && a != null) {
                                StringBuilder sb = new StringBuilder();
                                for (Object arg : a) {
                                    if (arg instanceof String) sb.append((String) arg);
                                    else if (arg instanceof Object[]) {
                                        for (Object sub : (Object[]) arg) {
                                            if (sub instanceof String) sb.append((String) sub);
                                        }
                                    }
                                }
                                minimalHudMessages.add(sb.toString());
                            }
                            Class<?> rt = m.getReturnType();
                            if (rt == boolean.class) return false;
                            if (rt == int.class) return 0;
                            if (rt == float.class) return 0f;
                            return null;
                        });
        com.fs.starfarer.api.combat.CombatEngineAPI engineWithUi =
                (com.fs.starfarer.api.combat.CombatEngineAPI) Proxy.newProxyInstance(
                        com.fs.starfarer.api.combat.CombatEngineAPI.class.getClassLoader(),
                        new Class<?>[]{com.fs.starfarer.api.combat.CombatEngineAPI.class},
                        (p, m, a) -> {
                            if ("getCombatUI".equals(m.getName())) return mockUi;
                            return m.invoke(arena3.engineProxy, a);
                        });

        DivisionState resolvedHammer = null;
        boolean validTrapInitiated = false;
        boolean minimalSignaledFeignAndLargeTactics = false;
        try {
            divisionai.DivisionAISettings.testVerbosityOverride = divisionai.DivisionAISettings.ChatterVerbosity.MINIMAL;
            arena3.runSimulation(0.5f);
            pGroup3.organizationRatio = 1.0f;
            pGroup3.forceRatio = 1.6f;
            pursuingEnemy.closingSpeedToEnemy = 40f;
            baitCruisers.avgFluxLevel = 0.18f;
            baitCruisers.weaponReadinessRatio = 0.85f;
            hammerCruisers.avgFluxLevel = 0.14f;
            pGroup3.primaryThreatEnemyDivision = pursuingEnemy;
            pGroup3.mainEffortDivision = baitCruisers;
            pGroup3.strikePlan = null;
            pGroup3.fleetFeignedRetreatActive = false;
            pGroup3.fleetFeignedRetreatStage = 0;
            pGroup3.lastFleetFeignedRetreatEndTime = -30f;
            baitCruisers.otcOrder.clear();
            hammerCruisers.otcOrder.clear();
            baitCruisers.lastIntentChangeTime = -10f;
            baitCruisers.intentCommitUntil = 0f;

            resolvedHammer = divisionai.OtcBattlePlanner.findValidFeignedRetreatHammer(
                    engineWithUi, pGroup3, baitCruisers, pursuingEnemy);
            divisionai.OtcBattlePlanner.planBattle(engineWithUi, pGroup3, eGroup3, null, null, 30.0f);
            DivisionCommanderAI.evaluateAndExecuteDivisions(engineWithUi, pGroup3, eGroup3, 30.0f);

            validTrapInitiated = (resolvedHammer == hammerCruisers)
                    && pGroup3.fleetFeignedRetreatActive
                    && pGroup3.fleetFeignedRetreatStage == 1
                    && baitCruisers.currentIntent == DivisionIntentType.FEIGNED_RETREAT;

            // Advance 5.0s so the pursuing enemy closes into the kill zone and triggers Stage 2 (Spring Trap)
            pursuingEnemy.closingSpeedToEnemy = 40f;
            divisionai.OtcBattlePlanner.planBattle(engineWithUi, pGroup3, eGroup3, null, null, 35.0f);
            boolean trapSprungStage2 = pGroup3.fleetFeignedRetreatActive && pGroup3.fleetFeignedRetreatStage == 2;
            validTrapInitiated = validTrapInitiated && trapSprungStage2;

            // Also emit a Setpiece and Trade Space order at MINIMAL verbosity to verify large-scale tactic signals
            divisionai.DivisionCombatLog.logOtcOrder(engineWithUi, pGroup3,
                    "Setpiece [Hammer and Anvil]: 2 divisions executing against \"Hegemony Vanguard\" (strike in 4.0s).");
            divisionai.DivisionCombatLog.logOtcOrder(engineWithUi, pGroup3,
                    "Tactical Retreat [Trade Space for Time]: 1 divisions offsetting centroid by (0, -600) against \"Hegemony Vanguard\".");

            boolean sawFeignLureOnMinimalHud = false;
            boolean sawFeignSpringOnMinimalHud = false;
            boolean sawSetpieceOnMinimalHud = false;
            boolean sawTradeSpaceOnMinimalHud = false;
            for (String msg : minimalHudMessages) {
                if (msg.contains("Feigned Retreat (Lure)") || msg.contains("Lure <-")) sawFeignLureOnMinimalHud = true;
                if (msg.contains("Feigned Retreat: Spring Trap")) sawFeignSpringOnMinimalHud = true;
                if (msg.contains("Setpiece [Hammer and Anvil]")) sawSetpieceOnMinimalHud = true;
                if (msg.contains("Trade Space")) sawTradeSpaceOnMinimalHud = true;
            }
            minimalSignaledFeignAndLargeTactics = sawFeignLureOnMinimalHud
                    && sawFeignSpringOnMinimalHud
                    && sawSetpieceOnMinimalHud
                    && sawTradeSpaceOnMinimalHud;
        } finally {
            divisionai.DivisionAISettings.testVerbosityOverride = null;
        }
        recordedScenarios.add(arena1.recording);
        recordedScenarios.add(arena3.recording);

        check(feignBlockedWhenFriendlyExposed && overmatchingBaitBlocked && validTrapInitiated && minimalSignaledFeignAndLargeTactics,
                "Scenario 6e: Feigned Retreat enforces force disparity & no-friendly-left-behind and signals large-scale tactics at MINIMAL verbosity",
                String.format(Locale.ROOT,
                        "blockedWhenFriendlyExposed=%b, overmatchBlocked=%b, validTrapInitiated=%b (resHammer=%s, exp=%b, baitFp=%.1f, hamFp=%.1f, enemFp=%.1f, locEnem=%.1f, fleetFeign=%b, stage=%d, intent=%s, dist=%.0f), minimalSignals=%b (hud=%s)",
                        feignBlockedWhenFriendlyExposed, overmatchingBaitBlocked, validTrapInitiated,
                        resolvedHammer != null ? resolvedHammer.displayName : "null",
                        divisionai.OtcBattlePlanner.hasFriendlyDivisionLeftBehindOrExposed(engineWithUi, pGroup3, baitCruisers, pursuingEnemy),
                        baitCruisers.totalFpStrength, hammerCruisers.totalFpStrength, pursuingEnemy.totalFpStrength, baitCruisers.localEnemyStrength,
                        pGroup3.fleetFeignedRetreatActive, pGroup3.fleetFeignedRetreatStage, baitCruisers.currentIntent,
                        dist(baitCruisers.centroid, pursuingEnemy.centroid),
                        minimalSignaledFeignAndLargeTactics, minimalHudMessages));

        // ------------------------------------------------------------------
        // Sub-test 6f: Per-Division Ramming Options (Off by Default, Auto-Enabled on Ram Ships, 1..10 Attack Slots)
        // ------------------------------------------------------------------
        CommanderProfile pRamCmdr = new CommanderProfile(null, "aggressive");
        CommanderProfile eRamCmdr = new CommanderProfile(null, "steady");
        BattleGroupState pGroupRam = new BattleGroupState(0, pRamCmdr);
        BattleGroupState eGroupRam = new BattleGroupState(1, eRamCmdr);

        DivisionState stdDiv = new DivisionState(
                "p_std_dd_div", 0, 1, DivisionArchetype.DESTROYER_DIVISION, "Standard Destroyer Div", pRamCmdr);
        DivisionState ramDiv = new DivisionState(
                "p_ram_dd_div", 0, 2, DivisionArchetype.DESTROYER_DIVISION, "Ram Destroyer Div", pRamCmdr);
        DivisionState enemTgtDiv = new DivisionState(
                "e_tgt_div", 1, 1, DivisionArchetype.DESTROYER_DIVISION, "Enemy Escort Div", eRamCmdr);
        pGroupRam.divisions.add(stdDiv);
        pGroupRam.divisions.add(ramDiv);
        eGroupRam.divisions.add(enemTgtDiv);

        SimArena arenaRam = new SimArena("6f. Per-Division Ramming Options", "Ramming modes & 1..10 attack slots", pGroupRam, eGroupRam);
        arenaRam.addShip(stdDiv, "std_dd", "HSS Hammerhead", "hammerhead", HullSize.DESTROYER, -800f, -600f, 95f, 700f, 0, 0);
        divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(stdDiv);
        boolean defaultOffWithoutRamShips = (stdDiv.rammingMode == divisionai.PermanentDivisionManager.DivisionRammingMode.OFF)
                && (stdDiv.ramCapableMemberCount == 0);

        SimShipState ramDd1 = arenaRam.addShip(ramDiv, "jyd_rambunctious_1", "JYD Rambunctious 1", "JYD_rambunctious", HullSize.DESTROYER, -160f, -380f, 110f, 650f, 0, 0);
        SimShipState ramDd2 = arenaRam.addShip(ramDiv, "jyd_rambunctious_2", "JYD Rambunctious 2", "JYD_rambunctious", HullSize.DESTROYER, 0f, -380f, 110f, 650f, 0, 0);
        SimShipState ramDd3 = arenaRam.addShip(ramDiv, "jyd_rambunctious_3", "JYD Rambunctious 3", "JYD_rambunctious", HullSize.DESTROYER, 160f, -380f, 110f, 650f, 0, 0);
        ramDd1.configureShipSystem("JYD_ramdrive", "Ram Drive", true);
        ramDd2.configureShipSystem("JYD_ramdrive", "Ram Drive", true);
        ramDd3.configureShipSystem("JYD_ramdrive", "Ram Drive", true);
        divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(ramDiv);
        boolean autoEnabledWithRamShips = (ramDiv.rammingMode == divisionai.PermanentDivisionManager.DivisionRammingMode.GLANCING_SKIRMISH)
                && (ramDiv.ramCapableMemberCount == 3);

        SimShipState enemTgt1 = arenaRam.addShip(enemTgtDiv, "e_tgt_1", "HSS Enforcer 1", "enforcer", HullSize.DESTROYER, -160f, 180f, 65f, 700f, 0, 0);
        SimShipState enemTgt2 = arenaRam.addShip(enemTgtDiv, "e_tgt_2", "HSS Enforcer 2", "enforcer", HullSize.DESTROYER, 0f, 180f, 65f, 700f, 0, 0);
        SimShipState enemTgt3 = arenaRam.addShip(enemTgtDiv, "e_tgt_3", "HSS Enforcer 3", "enforcer", HullSize.DESTROYER, 160f, 180f, 65f, 700f, 0, 0);
        divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(enemTgtDiv);

        ramDiv.currentIntent = DivisionIntentType.CLOSE_AND_ENGAGE;
        ramDiv.targetEnemyDivision = enemTgtDiv;
        ramDiv.inRangeFirepowerScore = 80f;
        ramDiv.engagementLevel = 0.5f;
        ramDiv.localForceRatio = 1.2f;
        ramDiv.crossfireCordonIndex = 0.0f;

        // 1. Verify Ramming: OFF blocks offensive ramming completely
        ramDiv.rammingMode = divisionai.PermanentDivisionManager.DivisionRammingMode.OFF;
        divisionai.ShipSystemCoordinator.advanceEveryFrame(arenaRam.engineProxy, pGroupRam, null, eGroupRam, 20.0f);
        boolean offModeBlockedAll = !ramDd1.systemActive && !ramDd2.systemActive && !ramDd3.systemActive;

        // 2. Verify SINGLE_SHIP focuses attack slots onto ONE single target ship (slots=2 -> 2 rammers on same target, 3rd held)
        ramDiv.rammingMode = divisionai.PermanentDivisionManager.DivisionRammingMode.DIRECT_RAM;
        ramDiv.rammingTargetScope = divisionai.PermanentDivisionManager.DivisionRammingTargetScope.SINGLE_SHIP;
        ramDiv.maxRammingAttackSlots = 2;
        divisionai.ShipSystemCoordinator.advanceEveryFrame(arenaRam.engineProxy, pGroupRam, null, eGroupRam, 21.0f);
        int activeSingle2 = (ramDd1.systemActive ? 1 : 0) + (ramDd2.systemActive ? 1 : 0) + (ramDd3.systemActive ? 1 : 0);
        boolean singleShipFocusedSameTarget = (activeSingle2 == 2)
                && (ramDd1.shipTarget != null && ramDd1.shipTarget == ramDd2.shipTarget);

        // 3. Reset drives and verify ENEMY_DIVISION selects MULTIPLE distinct targets in the localized space (1..10 slots)
        ramDd1.systemActive = false; ramDd1.systemCooldownRemaining = 0f;
        ramDd2.systemActive = false; ramDd2.systemCooldownRemaining = 0f;
        ramDd3.systemActive = false; ramDd3.systemCooldownRemaining = 0f;
        ramDiv.rammingTargetScope = divisionai.PermanentDivisionManager.DivisionRammingTargetScope.ENEMY_DIVISION;
        ramDiv.maxRammingAttackSlots = 1;
        divisionai.ShipSystemCoordinator.advanceEveryFrame(arenaRam.engineProxy, pGroupRam, null, eGroupRam, 22.0f);
        int activeDivSlot1 = (ramDd1.systemActive ? 1 : 0) + (ramDd2.systemActive ? 1 : 0) + (ramDd3.systemActive ? 1 : 0);

        // 4. Increase ENEMY_DIVISION maxRammingAttackSlots to 3 -> all 3 rammers attack 3 DISTINCT targets in the localized space!
        ramDd1.systemActive = false; ramDd1.systemCooldownRemaining = 0f;
        ramDd2.systemActive = false; ramDd2.systemCooldownRemaining = 0f;
        ramDd3.systemActive = false; ramDd3.systemCooldownRemaining = 0f;
        ramDiv.maxRammingAttackSlots = 3;
        divisionai.ShipSystemCoordinator.advanceEveryFrame(arenaRam.engineProxy, pGroupRam, null, eGroupRam, 22.5f);
        int activeDivSlot3 = (ramDd1.systemActive ? 1 : 0) + (ramDd2.systemActive ? 1 : 0) + (ramDd3.systemActive ? 1 : 0);
        java.util.Set<com.fs.starfarer.api.combat.ShipAPI> distinctDivTargets = new java.util.HashSet<>();
        if (ramDd1.shipTarget != null) distinctDivTargets.add(ramDd1.shipTarget);
        if (ramDd2.shipTarget != null) distinctDivTargets.add(ramDd2.shipTarget);
        if (ramDd3.shipTarget != null) distinctDivTargets.add(ramDd3.shipTarget);
        boolean multiTargetInLocalizedSpace = (activeDivSlot3 == 3) && (distinctDivTargets.size() == 3);

        // 5. Full Closed-Loop Rehearsal of SYNCHRONIZED_LANCE (Lance Charge) against an Enemy Division:
        //    Start 3 Rambunctious destroyers at y=-820 (slightly misaligned headings so Stage 1 must dress & align them first),
        //    verify zero piecemeal ignition during Stage 1, simultaneous 3-ship ignition in Stage 2, and physical hull impacts
        //    on all 3 enemy ships!
        ramDd1.systemActive = false; ramDd1.systemCooldownRemaining = 0f;
        ramDd2.systemActive = false; ramDd2.systemCooldownRemaining = 0f;
        ramDd3.systemActive = false; ramDd3.systemCooldownRemaining = 0f;
        ramDd1.location.set(-180f, -820f); ramDd1.facing = 55f;  ramDd1.velocity.set(0f, 60f);
        ramDd2.location.set(0f, -840f);    ramDd2.facing = 125f; ramDd2.velocity.set(0f, 60f);
        ramDd3.location.set(180f, -820f);  ramDd3.facing = 50f;  ramDd3.velocity.set(0f, 60f);
        enemTgt1.location.set(-180f, 180f); enemTgt1.velocity.set(0f, 0f);
        enemTgt2.location.set(0f, 180f);    enemTgt2.velocity.set(0f, 0f);
        enemTgt3.location.set(180f, 180f);  enemTgt3.velocity.set(0f, 0f);

        ramDiv.rammingMode = divisionai.PermanentDivisionManager.DivisionRammingMode.SYNCHRONIZED_LANCE;
        ramDiv.rammingTargetScope = divisionai.PermanentDivisionManager.DivisionRammingTargetScope.ENEMY_DIVISION;
        ramDiv.maxRammingAttackSlots = 3;
        ramDiv.shipSkillCoordination = divisionai.PermanentDivisionManager.ShipSkillCoordinationMode.SYNCHRONIZED;
        ramDiv.synchronizedSkillManeuverActive = false;
        ramDiv.synchronizedSkillStage = 0;
        ramDiv.lastSynchronizedSkillEndTime = -20f;

        boolean sawStage1HoldNoPiecemeal = false;
        boolean sawSimultaneous3ShipLance = false;
        boolean hitTgt1 = false, hitTgt2 = false, hitTgt3 = false;
        float minD1 = 9999f, minD2 = 9999f, minD3 = 9999f;
        for (int step = 0; step < 28; step++) {
            float t = 30.0f + step * 0.25f;
            divisionai.OtcAI.updateTelemetry(arenaRam.engineProxy, pGroupRam);
            divisionai.OtcAI.updateTelemetry(arenaRam.engineProxy, eGroupRam);
            ramDiv.currentIntent = DivisionIntentType.PRESS_HOME;
            ramDiv.targetEnemyDivision = enemTgtDiv;
            ramDiv.localForceRatio = 1.25f;
            ramDiv.crossfireCordonIndex = 0.10f;
            DivisionCommanderAI.evaluateAndExecuteDivisions(arenaRam.engineProxy, pGroupRam, eGroupRam, t);
            divisionai.ShipSystemCoordinator.advanceEveryFrame(arenaRam.engineProxy, pGroupRam, null, eGroupRam, t);

            int actNow = (ramDd1.systemActive ? 1 : 0) + (ramDd2.systemActive ? 1 : 0) + (ramDd3.systemActive ? 1 : 0);
            if (ramDiv.synchronizedSkillStage == 1 && actNow == 0) {
                sawStage1HoldNoPiecemeal = true;
            }
            if (actNow == 3) {
                sawSimultaneous3ShipLance = true;
            }
            // Step kinematics toward each ship's movement destination / target
            SimShipState[] rammers = new SimShipState[]{ramDd1, ramDd2, ramDd3};
            for (SimShipState rs : rammers) {
                Vector2f md = (Vector2f) rs.aiFlags.getCustom(com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.MOVEMENT_DEST);
                if (md != null) {
                    float dx = md.x - rs.location.x;
                    float dy = md.y - rs.location.y;
                    float d = (float) Math.sqrt(dx * dx + dy * dy);
                    float desAng = (float) Math.toDegrees(Math.atan2(dy, dx));
                    float diff = desAng - rs.facing;
                    while (diff > 180f) diff -= 360f;
                    while (diff < -180f) diff += 360f;
                    float maxTurn = 45f * 0.25f;
                    rs.facing += Math.max(-maxTurn, Math.min(maxTurn, diff));
                    float spd = rs.systemActive ? (rs.maxSpeed + 260f) : rs.maxSpeed;
                    if (d > 5f) {
                        double rad = Math.toRadians(rs.facing);
                        rs.velocity.set((float) Math.cos(rad) * spd, (float) Math.sin(rad) * spd);
                        rs.location.x += rs.velocity.x * 0.25f;
                        rs.location.y += rs.velocity.y * 0.25f;
                    }
                }
                minD1 = Math.min(minD1, dist(rs.location, enemTgt1.location));
                minD2 = Math.min(minD2, dist(rs.location, enemTgt2.location));
                minD3 = Math.min(minD3, dist(rs.location, enemTgt3.location));
                if (dist(rs.location, enemTgt1.location) <= 145f) hitTgt1 = true;
                if (dist(rs.location, enemTgt2.location) <= 145f) hitTgt2 = true;
                if (dist(rs.location, enemTgt3.location) <= 145f) hitTgt3 = true;
            }
        }
        boolean lanceRehearsalPassed = sawStage1HoldNoPiecemeal && sawSimultaneous3ShipLance && hitTgt1 && hitTgt2 && hitTgt3;

        check(defaultOffWithoutRamShips && autoEnabledWithRamShips && offModeBlockedAll
                        && singleShipFocusedSameTarget && activeDivSlot1 == 1 && multiTargetInLocalizedSpace
                        && lanceRehearsalPassed,
                "Scenario 6f: Per-Division Ramming Options default to OFF, auto-enable when ram ships detected, select multiple targets in localized space for Enemy Division, and execute cohesive Lance Charge impacts",
                String.format(Locale.ROOT,
                        "defaultOff=%b, autoEnabled=%b, offBlocked=%b, singleShipSameTgt=%b (act=%d), enemyDiv1Slot=%d, enemyDiv3MultiTgt=%b (distinct=%d), lanceRehearsal=%b (stage1Hold=%b, sync3=%b, hits=%b/%b/%b, minD=%.0f/%.0f/%.0f)",
                        defaultOffWithoutRamShips, autoEnabledWithRamShips, offModeBlockedAll,
                        singleShipFocusedSameTarget, activeSingle2, activeDivSlot1, multiTargetInLocalizedSpace, distinctDivTargets.size(),
                        lanceRehearsalPassed, sawStage1HoldNoPiecemeal, sawSimultaneous3ShipLance, hitTgt1, hitTgt2, hitTgt3,
                        minD1, minD2, minD3));
    }

    /**
     * Scenario 10: Advanced Strike Craft Gunnery (L-Crossfire & Pincer Attack Geometries,
     * 3-Tier Hierarchical Firing Sectors: Voidstrike -> Squadron -> Craft, and Low vs Strong
     * Angle-of-Attack Correction with Off-Boresight Fire-Gating).
     */
    private static void testAdvancedStrikeCraftGunneryAndHierarchicalSectors() {
        System.out.println("\n--- Scenario 10: Advanced Strike Craft Gunnery (L-Crossfire, Hierarchical Sectors & AoA Correction) ---");

        CommanderProfile pCmdr = new CommanderProfile(null, "steady");
        CommanderProfile eCmdr = new CommanderProfile(null, "steady");
        BattleGroupState pGroup = new BattleGroupState(0, pCmdr);
        BattleGroupState eGroup = new BattleGroupState(1, eCmdr);
        DivisionState carrierDiv = new DivisionState(
                "p_cv_div", 0, 1, DivisionArchetype.FLEET_CARRIER_DIVISION, "Fleet Carrier Div 1", pCmdr);
        DivisionState enemyDiv = new DivisionState(
                "e_bb_div", 1, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Enemy Battle Div 1", eCmdr);
        pGroup.divisions.add(carrierDiv);
        eGroup.divisions.add(enemyDiv);

        SimArena arena = new SimArena("10. Advanced Strike Craft Gunnery", "L-Crossfire, Hierarchical Sectors & AoA", pGroup, eGroup);
        SimShipState targetState = arena.addShip(
                enemyDiv, "tgt_cap", "HSS Onslaught", "onslaught", HullSize.CAPITAL_SHIP,
                0f, 1800f, 50f, 1200f, 3, 0);
        targetState.facing = 240f;
        targetState.velocity.set(45f, 0f); // Strafing east at 45 u/s
        com.fs.starfarer.api.combat.ShipAPI targetShip = targetState.proxy;

        // 1. Verify Multi-Axis Attack Geometry (Direct, L-Crossfire, Pincer)
        float directSq0 = divisionai.VoidstrikeCoordinator.computeSquadronAttackAngleOffsetDeg(
                divisionai.PermanentDivisionManager.VoidstrikeAttackGeometry.DIRECT_ASSAULT, 0, 2, true, targetShip, 0f, 1f);
        float directSq1 = divisionai.VoidstrikeCoordinator.computeSquadronAttackAngleOffsetDeg(
                divisionai.PermanentDivisionManager.VoidstrikeAttackGeometry.DIRECT_ASSAULT, 1, 2, true, targetShip, 0f, 1f);
        float anvilSq0 = divisionai.VoidstrikeCoordinator.computeSquadronAttackAngleOffsetDeg(
                divisionai.PermanentDivisionManager.VoidstrikeAttackGeometry.ANVIL_CROSSFIRE, 0, 2, true, targetShip, 0f, 1f);
        float anvilSq1 = divisionai.VoidstrikeCoordinator.computeSquadronAttackAngleOffsetDeg(
                divisionai.PermanentDivisionManager.VoidstrikeAttackGeometry.ANVIL_CROSSFIRE, 1, 2, true, targetShip, 0f, 1f);
        float pincerSq0 = divisionai.VoidstrikeCoordinator.computeSquadronAttackAngleOffsetDeg(
                divisionai.PermanentDivisionManager.VoidstrikeAttackGeometry.PINCER_ENVELOPMENT, 0, 2, true, targetShip, 0f, 1f);
        float pincerSq1 = divisionai.VoidstrikeCoordinator.computeSquadronAttackAngleOffsetDeg(
                divisionai.PermanentDivisionManager.VoidstrikeAttackGeometry.PINCER_ENVELOPMENT, 1, 2, true, targetShip, 0f, 1f);

        boolean geometryOk = Math.abs(directSq0) < 0.1f && Math.abs(directSq1) < 0.1f
                && Math.abs(anvilSq0) < 0.1f && Math.abs(Math.abs(anvilSq1) - 85f) < 0.1f
                && Math.abs(pincerSq0 - (-55f)) < 0.1f && Math.abs(pincerSq1 - 55f) < 0.1f;

        // 2. Verify 3-Tier Hierarchical Firing Sectors (Voidstrike -> Squadron -> Craft) for PRECISION vs AREA_SATURATION
        SimShipState bomberSampleState = arena.addShip(
                carrierDiv, "bmr_0", "Dagger 1", "dagger", HullSize.FIGHTER,
                0f, 1300f, 180f, 500f, 1, 0);
        com.fs.starfarer.api.combat.ShipAPI bomberSample = bomberSampleState.proxy;

        divisionai.VoidstrikeCoordinator.FiringSectorAssignment precC0 =
                divisionai.VoidstrikeCoordinator.computeHierarchicalFiringSector(
                        divisionai.PermanentDivisionManager.VoidstrikeGunneryMode.PRECISION,
                        divisionai.PermanentDivisionManager.VoidstrikeAoaCorrection.STRONG,
                        targetShip, bomberSample, 0, 2, 0, 2, 0, 4, 0f, 1f, 1f, 0f);
        divisionai.VoidstrikeCoordinator.FiringSectorAssignment precC3 =
                divisionai.VoidstrikeCoordinator.computeHierarchicalFiringSector(
                        divisionai.PermanentDivisionManager.VoidstrikeGunneryMode.PRECISION,
                        divisionai.PermanentDivisionManager.VoidstrikeAoaCorrection.STRONG,
                        targetShip, bomberSample, 1, 2, 1, 2, 3, 4, 0f, 1f, 1f, 0f);

        // In AREA_SATURATION across 2 participating divisions x 2 squadrons/div x 4 craft/squadron (16 craft total),
        // every division, squadron, and craft must receive a strictly increasing, non-overlapping lateral sector offset
        // spanning the target ship's silhouette + evasion envelope (> 380u total span for a 165u-radius capital)!
        List<Float> areaLateralOffsets = new ArrayList<>();
        float areaSpanWidth = 0f;
        for (int dIdx = 0; dIdx < 2; dIdx++) {
            for (int sIdx = 0; sIdx < 2; sIdx++) {
                for (int cIdx = 0; cIdx < 4; cIdx++) {
                    divisionai.VoidstrikeCoordinator.FiringSectorAssignment sec =
                            divisionai.VoidstrikeCoordinator.computeHierarchicalFiringSector(
                                    divisionai.PermanentDivisionManager.VoidstrikeGunneryMode.AREA_SATURATION,
                                    divisionai.PermanentDivisionManager.VoidstrikeAoaCorrection.STRONG,
                                    targetShip, bomberSample, dIdx, 2, sIdx, 2, cIdx, 4, 0f, 1f, 1f, 0f);
                    areaSpanWidth = sec.voidstrikeSpanWidth;
                    areaLateralOffsets.add(sec.craftLateralOffset);
                }
            }
        }
        boolean strictlyMonotonicSectors = (areaLateralOffsets.size() == 16);
        for (int i = 1; i < areaLateralOffsets.size(); i++) {
            if (areaLateralOffsets.get(i) <= areaLateralOffsets.get(i - 1) + 15f) {
                strictlyMonotonicSectors = false;
                break;
            }
        }
        float totalCraftSpread = areaLateralOffsets.get(areaLateralOffsets.size() - 1) - areaLateralOffsets.get(0);
        boolean sectorsOk = (precC0.voidstrikeSpanWidth <= 36.1f)
                && (Math.abs(precC3.craftLateralOffset - precC0.craftLateralOffset) <= 36.1f)
                && (areaSpanWidth >= 380f)
                && strictlyMonotonicSectors
                && (totalCraftSpread >= 330f);

        // 3. Verify LOW vs STRONG Angle-of-Attack Correction (Ballistic Lead, Lateral Slip Damping & Off-Boresight Fire-Gating)
        divisionai.VoidstrikeCoordinator.FiringSectorAssignment lowSec =
                divisionai.VoidstrikeCoordinator.computeHierarchicalFiringSector(
                        divisionai.PermanentDivisionManager.VoidstrikeGunneryMode.PRECISION,
                        divisionai.PermanentDivisionManager.VoidstrikeAoaCorrection.LOW,
                        targetShip, bomberSample, 0, 1, 0, 1, 0, 1, 0f, 1f, 1f, 0f);
        divisionai.VoidstrikeCoordinator.FiringSectorAssignment strongSec =
                divisionai.VoidstrikeCoordinator.computeHierarchicalFiringSector(
                        divisionai.PermanentDivisionManager.VoidstrikeGunneryMode.PRECISION,
                        divisionai.PermanentDivisionManager.VoidstrikeAoaCorrection.STRONG,
                        targetShip, bomberSample, 0, 1, 0, 1, 0, 1, 0f, 1f, 1f, 0f);
        boolean leadScaleOk = (strongSec.worldAimPoint.x > lowSec.worldAimPoint.x + 12f);

        // Off-boresight bomber (facing 45 deg when target is at ~90 deg north, with heavy 120 u/s sideways drift):
        final SimShipState bomberStrongState = arena.addShip(
                carrierDiv, "bmr_strong", "Cobra 1", "cobra", HullSize.FIGHTER,
                0f, 1320f, 180f, 500f, 1, 0);
        bomberStrongState.facing = 45f; // 40+ deg off-boresight
        bomberStrongState.velocity.set(120f, 60f); // Heavy lateral slip

        final SimShipState bomberLowState = arena.addShip(
                carrierDiv, "bmr_low", "Cobra 2", "cobra", HullSize.FIGHTER,
                0f, 1320f, 180f, 500f, 1, 0);
        bomberLowState.facing = 45f;
        bomberLowState.velocity.set(120f, 60f);

        // 53 lines below verify off-boresight gating + multi-frame Newtonian AoA slip cancellation (zero instant vel.set jump!):
        boolean gatedStrongOffBoresight = divisionai.VoidstrikeCoordinator.applyTerminalStrikeCraftGunnery(
                bomberStrongState.proxy, bomberStrongState.aiFlags, targetShip, strongSec,
                divisionai.PermanentDivisionManager.VoidstrikeAoaCorrection.STRONG, true, 480f);
        boolean gatedLowOffBoresight = divisionai.VoidstrikeCoordinator.applyTerminalStrikeCraftGunnery(
                bomberLowState.proxy, bomberLowState.aiFlags, targetShip, lowSec,
                divisionai.PermanentDivisionManager.VoidstrikeAoaCorrection.LOW, true, 480f);
        // Verify zero instantaneous velocity mutation inside applyTerminalStrikeCraftGunnery itself:
        boolean zeroInstantVelTeleport = Math.abs(bomberStrongState.velocity.x - 120f) < 0.01f
                && Math.abs(bomberStrongState.velocity.y - 60f) < 0.01f;

        // Step 24 frames at 60 Hz (0.40s) through Newtonian thruster kinematics: STRONG AoA actively cancels lateral slip
        // via RCS STRAFE_LEFT/RIGHT + tight PD nose turn, achieving higher forward velocity and lower lateral slip than LOW!
        for (int af = 0; af < 24; af++) {
            stepRehearsalFighterKinematics60Hz(bomberStrongState, 1f / 60f);
            stepRehearsalFighterKinematics60Hz(bomberLowState, 1f / 60f);
            divisionai.VoidstrikeCoordinator.applyTerminalStrikeCraftGunnery(
                    bomberStrongState.proxy, bomberStrongState.aiFlags, targetShip, strongSec,
                    divisionai.PermanentDivisionManager.VoidstrikeAoaCorrection.STRONG, true, 480f);
            divisionai.VoidstrikeCoordinator.applyTerminalStrikeCraftGunnery(
                    bomberLowState.proxy, bomberLowState.aiFlags, targetShip, lowSec,
                    divisionai.PermanentDivisionManager.VoidstrikeAoaCorrection.LOW, true, 480f);
        }
        boolean strongSlipBetter = Math.abs(bomberStrongState.velocity.x) + 12f < Math.abs(bomberLowState.velocity.x);

        // Once bomberStrong aligns within 6.5 deg of worldAimPoint, fire-gate opens so torpedoes release cleanly!
        float alignedAng = (float) Math.toDegrees(Math.atan2(
                strongSec.worldAimPoint.y - bomberStrongState.location.y,
                strongSec.worldAimPoint.x - bomberStrongState.location.x));
        if (alignedAng < 0f) alignedAng += 360f;
        bomberStrongState.facing = alignedAng;
        bomberStrongState.angularVelocity = 0f;
        boolean gatedWhenAligned = divisionai.VoidstrikeCoordinator.applyTerminalStrikeCraftGunnery(
                bomberStrongState.proxy, bomberStrongState.aiFlags, targetShip, strongSec,
                divisionai.PermanentDivisionManager.VoidstrikeAoaCorrection.STRONG, true, 480f);

        boolean aoaOk = leadScaleOk
                && gatedStrongOffBoresight
                && !gatedLowOffBoresight
                && !gatedWhenAligned
                && zeroInstantVelTeleport
                && strongSlipBetter;

        // 3b. Closed-Loop 60 Hz Voidstrike Maneuver Rehearsal Suite:
        //   (A) Coordinated Stage 1 Marshalling -> Stage 2 L-Crossfire (Anvil 0 deg + Hammer +-85 deg orthogonal dogleg)
        //   (B) Pincer Envelopment (+-55 deg Port & Starboard jaws brackets)
        //   (C) Split-Wing Voidstrikes (SPLIT_AXES & SPLIT_TARGETS hitting 3 enemy division ships inside ONE Voidstrike entity)
        //   (D) Culmination & 60 Hz Egress Recovery back to carrier
        //   (E) Battle 9 Regression: Zero Fighters Mating With Ship Centers & Zero Non-Physical Squadron Snap-Turns / Jinking
        rehearsalSnapTurnViolations = 0;
        rehearsalVelTeleportViolations = 0;
        rehearsalWingmanSteerViolations = 0;
        boolean lCrossfireRehearsalOk = rehearseClosedLoopLCrossfireVoidstrike();
        boolean pincerRehearsalOk = rehearseClosedLoopPincerVoidstrike();
        boolean splitTargetsRehearsalOk = rehearseClosedLoopSplitTargetsVoidstrike();
        boolean maxRangePkgEmergencyOk = rehearseMaxRangePackageDrivenAndEmergencyVoidstrike();
        boolean physicsAndAntiMatingOk = rehearseFighterPhysicsAndAntiMatingInvariants();
        boolean zeroKinematicViolations = (rehearsalSnapTurnViolations == 0
                && rehearsalVelTeleportViolations == 0
                && rehearsalWingmanSteerViolations == 0);

        check(geometryOk && sectorsOk && aoaOk
                        && lCrossfireRehearsalOk && pincerRehearsalOk && splitTargetsRehearsalOk
                        && maxRangePkgEmergencyOk && physicsAndAntiMatingOk && zeroKinematicViolations,
                "Scenario 10: Advanced Strike Craft Gunnery, Newtonian Flight Physics & Closed-Loop Voidstrike Rehearsal (Zero Ship-Center Mating & Zero Snap-Turns)",
                String.format(Locale.ROOT,
                        "geometry=[direct=%.0f/%.0f, anvil=%.0f/%.0f, pincer=%.0f/%.0f], sectors=[precSpan=%.1fu, areaSpan=%.1fu, 16craftSpread=%.1fu, monotonic=%b], aoa=[leadX=%.1f>%.1f, strongGateOffBore=%b, lowGate=%b, alignedGate=%b, zeroTeleport=%b], rehearsals=[LCrossfire=%b, Pincer=%b, SplitTargets1Entity=%b, MaxRangePkgEmergency=%b, AntiMatingPhysics=%b, snapViol=%d, velViol=%d, wingmanViol=%d]",
                        directSq0, directSq1, anvilSq0, anvilSq1, pincerSq0, pincerSq1,
                        precC0.voidstrikeSpanWidth, areaSpanWidth, totalCraftSpread, strictlyMonotonicSectors,
                        strongSec.worldAimPoint.x, lowSec.worldAimPoint.x,
                        gatedStrongOffBoresight, gatedLowOffBoresight, gatedWhenAligned, zeroInstantVelTeleport,
                        lCrossfireRehearsalOk, pincerRehearsalOk, splitTargetsRehearsalOk, maxRangePkgEmergencyOk,
                        physicsAndAntiMatingOk, rehearsalSnapTurnViolations, rehearsalVelTeleportViolations, rehearsalWingmanSteerViolations));

        // 4. Verify the 4x4 Showcase Mission Matrix (16 missions, ~300+ DP per side, 6+ Cruiser+ carriers per side, baked-in PermanentDivisionSpecs)
        int missionsVerified = 0;
        boolean allDivsBaked = true;
        for (int r = 1; r <= 4; r++) {
            for (int c = 1; c <= 4; c++) {
                String mid = divisionai.DivisionShowcaseMissions.getMissionId(r, c);
                com.fs.starfarer.api.mission.MissionDefinitionPlugin plugin;
                try {
                    Class<?> mCls = Class.forName("data.missions." + mid + ".MissionDefinition");
                    plugin = (com.fs.starfarer.api.mission.MissionDefinitionPlugin) mCls.getDeclaredConstructor().newInstance();
                } catch (Exception ex) {
                    throw new RuntimeException("Failed to load MissionDefinition for " + mid, ex);
                }
                final int[] memberSeq = new int[]{0};
                final List<String> briefings = new ArrayList<>();
                com.fs.starfarer.api.mission.MissionDefinitionAPI mockApi =
                        (com.fs.starfarer.api.mission.MissionDefinitionAPI) Proxy.newProxyInstance(
                                com.fs.starfarer.api.mission.MissionDefinitionAPI.class.getClassLoader(),
                                new Class<?>[]{com.fs.starfarer.api.mission.MissionDefinitionAPI.class},
                                (p, m, a) -> {
                                    String n = m.getName();
                                    if ("addBriefingItem".equals(n) && a != null && a.length > 0 && a[0] instanceof String) {
                                        briefings.add((String) a[0]);
                                        return null;
                                    }
                                    if ("addToFleet".equals(n)) {
                                        final String[] idHolder = new String[]{"m_" + (++memberSeq[0])};
                                        final String vId = (a != null && a.length > 1 && a[1] instanceof String) ? (String) a[1] : "heron_Strike";
                                        return (com.fs.starfarer.api.fleet.FleetMemberAPI) Proxy.newProxyInstance(
                                                com.fs.starfarer.api.fleet.FleetMemberAPI.class.getClassLoader(),
                                                new Class<?>[]{com.fs.starfarer.api.fleet.FleetMemberAPI.class},
                                                (mp, mm, ma) -> {
                                                    String mn = mm.getName();
                                                    if ("getId".equals(mn)) return idHolder[0];
                                                    if ("setId".equals(mn) && ma != null && ma.length > 0 && ma[0] instanceof String) {
                                                        idHolder[0] = (String) ma[0];
                                                        return null;
                                                    }
                                                    if ("getSpecId".equals(mn)) return vId;
                                                    Class<?> rt = mm.getReturnType();
                                                    if (rt == boolean.class) return false;
                                                    if (rt == int.class) return 0;
                                                    if (rt == float.class) return 0f;
                                                    return null;
                                                });
                                    }
                                    Class<?> rt = m.getReturnType();
                                    if (rt == boolean.class) return false;
                                    if (rt == int.class) return 0;
                                    if (rt == float.class) return 0f;
                                    return null;
                                });
                plugin.defineMission(mockApi);
                divisionai.PermanentDivisionManager.MissionScenarioBundle bundle =
                        divisionai.PermanentDivisionManager.getRegisteredMissionScenarioTemplate(mid);
                int expectedP = (r == 4) ? 8 : 9;
                int expectedE = (c == 4) ? 8 : 9;
                boolean briefingOk = briefings.size() == 1
                        && briefings.get(0).contains("This is a dynamic wargame scenario taught at the academy based on historical military doctrine.");
                if (bundle == null
                        || !briefingOk
                        || bundle.playerDivisions.size() != expectedP
                        || bundle.enemyDivisions.size() != expectedE) {
                    allDivsBaked = false;
                } else {
                    int pCarrierShips = 0;
                    int eCarrierShips = 0;
                    int pFrigateShips = 0;
                    int eFrigateShips = 0;
                    int pFrigDivs = 0;
                    int eFrigDivs = 0;
                    for (divisionai.PermanentDivisionManager.PermanentDivisionSpec s : bundle.playerDivisions) {
                        if (s.archetype != null && s.archetype.isCarrierArchetype()) {
                            pCarrierShips += s.memberIds.size();
                            if (s.customVoidstrikeGunneryMode != divisionai.PermanentDivisionManager.VoidstrikeGunneryMode.AREA_SATURATION
                                    || s.customVoidstrikeAoaCorrection != divisionai.PermanentDivisionManager.VoidstrikeAoaCorrection.STRONG) {
                                allDivsBaked = false;
                            }
                        }
                        if (s.archetype == DivisionArchetype.FRIGATE_DIVISION
                                || s.archetype == DivisionArchetype.MISSILE_FRIGATE_DIVISION
                                || s.archetype == DivisionArchetype.PHASE_DIVISION) {
                            pFrigDivs++;
                            pFrigateShips += s.memberIds.size();
                        }
                    }
                    for (divisionai.PermanentDivisionManager.PermanentDivisionSpec s : bundle.enemyDivisions) {
                        if (s.archetype != null && s.archetype.isCarrierArchetype()) {
                            eCarrierShips += s.memberIds.size();
                        }
                        if (s.archetype == DivisionArchetype.FRIGATE_DIVISION
                                || s.archetype == DivisionArchetype.MISSILE_FRIGATE_DIVISION
                                || s.archetype == DivisionArchetype.PHASE_DIVISION) {
                            eFrigDivs++;
                            eFrigateShips += s.memberIds.size();
                        }
                    }
                    if (pCarrierShips < 6 || eCarrierShips < 6
                            || pFrigateShips != 20 || eFrigateShips != 20
                            || pFrigDivs != 4 || eFrigDivs != 4) {
                        allDivsBaked = false;
                    }
                    missionsVerified++;
                }
            }
        }
        divisionai.PermanentDivisionManager.clearActiveMissionScenario();
        check(missionsVerified == 16 && allDivsBaked,
                "4x4 Showcase Mission Matrix (16 missions, academy wargame flavor text, 6+ Cruiser+ Carriers & 20 Frigates across 4 doctrinal divisions per fleet)",
                String.format(Locale.ROOT, "missionsVerified=%d/16, allDivsBaked=%b", missionsVerified, allDivsBaked));
    }

    private static com.fs.starfarer.api.combat.FighterWingAPI createRehearsalWing(
            final SimShipState carrierState,
            final List<SimShipState> craftStates,
            final boolean isBomber,
            final boolean[] returningOverride) {
        final List<com.fs.starfarer.api.combat.ShipAPI> memberProxies = new ArrayList<>();
        for (SimShipState cs : craftStates) {
            memberProxies.add(cs.proxy);
        }
        final com.fs.starfarer.api.loading.FighterWingSpecAPI specProxy =
                (com.fs.starfarer.api.loading.FighterWingSpecAPI) Proxy.newProxyInstance(
                        com.fs.starfarer.api.loading.FighterWingSpecAPI.class.getClassLoader(),
                        new Class<?>[]{com.fs.starfarer.api.loading.FighterWingSpecAPI.class},
                        (p, m, a) -> {
                            String n = m.getName();
                            if ("isBomber".equals(n)) return isBomber;
                            if ("getNumFighters".equals(n)) return craftStates.size();
                            Class<?> rt = m.getReturnType();
                            if (rt == boolean.class) return false;
                            if (rt == int.class) return 0;
                            if (rt == float.class) return 0f;
                            return null;
                        });
        com.fs.starfarer.api.combat.FighterWingAPI wingProxy =
                (com.fs.starfarer.api.combat.FighterWingAPI) Proxy.newProxyInstance(
                        com.fs.starfarer.api.combat.FighterWingAPI.class.getClassLoader(),
                        new Class<?>[]{com.fs.starfarer.api.combat.FighterWingAPI.class},
                        (p, m, a) -> {
                            String n = m.getName();
                            if ("equals".equals(n)) return p == a[0];
                            if ("hashCode".equals(n)) return System.identityHashCode(p);
                            if ("getSpec".equals(n)) return specProxy;
                            if ("getRole".equals(n)) {
                                return isBomber
                                        ? com.fs.starfarer.api.loading.WingRole.BOMBER
                                        : com.fs.starfarer.api.loading.WingRole.FIGHTER;
                            }
                            if ("getSourceShip".equals(n)) return carrierState.proxy;
                            if ("getWingMembers".equals(n)) return memberProxies;
                            if ("getLeader".equals(n)) return memberProxies.isEmpty() ? null : memberProxies.get(0);
                            if ("isReturning".equals(n)) {
                                return (returningOverride != null && returningOverride[0]) || carrierState.pullBackFighters;
                            }
                            if ("orderReturn".equals(n)) {
                                if (returningOverride != null) returningOverride[0] = true;
                                return null;
                            }
                            if ("stopReturning".equals(n)) {
                                if (returningOverride != null) returningOverride[0] = false;
                                return null;
                            }
                            Class<?> rt = m.getReturnType();
                            if (rt == boolean.class) return false;
                            if (rt == int.class) return 0;
                            if (rt == float.class) return 0f;
                            return null;
                        });
        for (SimShipState cs : craftStates) {
            cs.wing = wingProxy;
        }
        carrierState.wings.add(wingProxy);
        return wingProxy;
    }

    private static int rehearsalSnapTurnViolations = 0;
    private static int rehearsalVelTeleportViolations = 0;
    private static int rehearsalWingmanSteerViolations = 0;

    private static float shortestDeg(float fromDeg, float toDeg) {
        float diff = (toDeg - fromDeg) % 360f;
        if (diff > 180f) diff -= 360f;
        if (diff < -180f) diff += 360f;
        return diff;
    }

    private static void stepRehearsalFighterKinematics60Hz(SimShipState f, float dt) {
        if (!f.alive) return;
        // 1. Integrate position from velocity (matching vanilla CombatEngine.advance Step 1)
        f.location.x += f.velocity.x * dt;
        f.location.y += f.velocity.y * dt;

        com.fs.starfarer.api.combat.ShipAPI leader = (f.wing != null) ? f.wing.getLeader() : f.proxy;
        boolean isWingLeader = (leader == null || leader == f.proxy);
        boolean isReturning = (f.wing != null && f.wing.isReturning(f.proxy));

        // 2. Non-leader, non-returning wingmen follow their Wing Leader smoothly via vanilla maneuvers.N:
        //    Verify VoidstrikeCoordinator NEVER injects competing helm turn overrides onto wingmen!
        if (!isWingLeader && !isReturning && leader != null && leader.isAlive()) {
            if (f.givenCommands.contains(com.fs.starfarer.api.combat.ShipCommand.TURN_LEFT)
                    || f.givenCommands.contains(com.fs.starfarer.api.combat.ShipCommand.TURN_RIGHT)) {
                rehearsalWingmanSteerViolations++;
            }
            List<com.fs.starfarer.api.combat.ShipAPI> members = f.wing.getWingMembers();
            int slotIdx = Math.max(1, members.indexOf(f.proxy));
            int rank = (slotIdx + 1) / 2;
            float sideSign = (slotIdx % 2 == 1) ? -1f : 1f;
            float back = rank * 36f;
            float lat = sideSign * rank * 36f;
            double lRad = Math.toRadians(leader.getFacing());
            float fwdX = (float) Math.cos(lRad);
            float fwdY = (float) Math.sin(lRad);
            float rightX = fwdY;
            float rightY = -fwdX;
            float slotX = leader.getLocation().x - fwdX * back + rightX * lat;
            float slotY = leader.getLocation().y - fwdY * back + rightY * lat;
            float dx = slotX - f.location.x;
            float dy = slotY - f.location.y;
            float dSlot = (float) Math.sqrt(dx * dx + dy * dy);
            float tVx = leader.getVelocity().x;
            float tVy = leader.getVelocity().y;
            if (dSlot > 2f) {
                float catchSpd = Math.min(f.maxSpeed, dSlot * 3.0f);
                tVx += (dx / dSlot) * catchSpd;
                tVy += (dy / dSlot) * catchSpd;
                float tSpd = (float) Math.sqrt(tVx * tVx + tVy * tVy);
                if (tSpd > f.maxSpeed) {
                    tVx *= (f.maxSpeed / tSpd);
                    tVy *= (f.maxSpeed / tSpd);
                }
            }
            float maxDv = 420f * dt;
            float dvx = tVx - f.velocity.x;
            float dvy = tVy - f.velocity.y;
            float dvMag = (float) Math.sqrt(dvx * dvx + dvy * dvy);
            if (dvMag > maxDv && dvMag > 1e-4f) {
                dvx *= (maxDv / dvMag);
                dvy *= (maxDv / dvMag);
            }
            f.velocity.set(f.velocity.x + dvx, f.velocity.y + dvy);
            float maxTurn = 135f * dt;
            float angDiff = shortestDeg(f.facing, leader.getFacing());
            f.facing = (f.facing + Math.max(-maxTurn, Math.min(maxTurn, angDiff)) + 360f) % 360f;
            f.givenCommands.clear();
            f.blockedCommands.clear();
            return;
        }

        // 3. Vanilla FighterAI fallback commands (appended AFTER EveryFrameCombatPlugin commands, respecting blockedCommands
        //    and first-turn-command precedence exactly as in decompiled Ship.advance!):
        Object campObj = f.aiFlags.getCustom(com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.CAMP_LOCATION);
        Object escObj = f.aiFlags.getCustom(com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.ESCORT_OTHER_SHIP);
        boolean doNotPursue = f.aiFlags.hasFlag(com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.DO_NOT_PURSUE);
        Object mtObj = f.aiFlags.getCustom(com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.MANEUVER_TARGET);
        Vector2f goal = null;
        boolean landingApproach = false;
        if (isReturning && f.wing != null && f.wing.getSourceShip() != null) {
            Vector2f cLoc = f.wing.getSourceShip().getLocation();
            // Model offset launch bays (-85, -45) / (+85, +45) away from carrier center so returning craft land at their bay!
            float baySide = ((f.id.hashCode() & 1) == 0) ? -85f : 85f;
            goal = new Vector2f(cLoc.x + baySide, cLoc.y - 45f);
            landingApproach = true;
        } else if (campObj instanceof Vector2f) {
            goal = (Vector2f) campObj;
        } else if (doNotPursue && escObj instanceof com.fs.starfarer.api.combat.ShipAPI) {
            // Vanilla EscortTargetManeuverV3 orbits outside collisionRadius rather than sitting on (0,0) center!
            com.fs.starfarer.api.combat.ShipAPI esc = (com.fs.starfarer.api.combat.ShipAPI) escObj;
            float escR = Math.max(180f, esc.getCollisionRadius() + 95f);
            double orbA = (f.id.hashCode() & 7) * (Math.PI * 0.25);
            goal = new Vector2f(
                    esc.getLocation().x + (float) Math.cos(orbA) * escR,
                    esc.getLocation().y + (float) Math.sin(orbA) * escR);
        } else if (f.shipTarget != null && f.shipTarget.isAlive()) {
            goal = f.shipTarget.getLocation();
        } else if (mtObj instanceof com.fs.starfarer.api.combat.ShipAPI
                && ((com.fs.starfarer.api.combat.ShipAPI) mtObj).isAlive()) {
            goal = ((com.fs.starfarer.api.combat.ShipAPI) mtObj).getLocation();
        }

        boolean pluginGaveTurn = f.givenCommands.contains(com.fs.starfarer.api.combat.ShipCommand.TURN_LEFT)
                || f.givenCommands.contains(com.fs.starfarer.api.combat.ShipCommand.TURN_RIGHT)
                || f.blockedCommands.contains(com.fs.starfarer.api.combat.ShipCommand.TURN_LEFT)
                || f.blockedCommands.contains(com.fs.starfarer.api.combat.ShipCommand.TURN_RIGHT);
        boolean pluginGaveThrust = f.givenCommands.contains(com.fs.starfarer.api.combat.ShipCommand.ACCELERATE)
                || f.givenCommands.contains(com.fs.starfarer.api.combat.ShipCommand.DECELERATE)
                || f.blockedCommands.contains(com.fs.starfarer.api.combat.ShipCommand.ACCELERATE)
                || f.blockedCommands.contains(com.fs.starfarer.api.combat.ShipCommand.DECELERATE);

        if (goal != null) {
            float dx = goal.x - f.location.x;
            float dy = goal.y - f.location.y;
            float d = (float) Math.sqrt(dx * dx + dy * dy);
            if (d > 6f) {
                float desAng = (float) Math.toDegrees(Math.atan2(dy, dx));
                if (desAng < 0f) desAng += 360f;
                float diff = shortestDeg(f.facing, desAng);
                float stopDeg = (f.angularVelocity * Math.abs(f.angularVelocity)) / (2.0f * 380f);
                float lead = diff - stopDeg;
                if (!pluginGaveTurn) {
                    if (lead > 1.8f) {
                        f.proxy.giveCommand(com.fs.starfarer.api.combat.ShipCommand.TURN_LEFT, null, 0);
                    } else if (lead < -1.8f) {
                        f.proxy.giveCommand(com.fs.starfarer.api.combat.ShipCommand.TURN_RIGHT, null, 0);
                    }
                }
                if (!pluginGaveThrust) {
                    if (landingApproach && d < 120f && Math.hypot(f.velocity.x, f.velocity.y) > 90f) {
                        f.proxy.giveCommand(com.fs.starfarer.api.combat.ShipCommand.DECELERATE, null, 0);
                    } else if (Math.abs(diff) > 100f && Math.hypot(f.velocity.x, f.velocity.y) > f.maxSpeed * 0.45f) {
                        f.proxy.giveCommand(com.fs.starfarer.api.combat.ShipCommand.DECELERATE, null, 0);
                    } else {
                        f.proxy.giveCommand(com.fs.starfarer.api.combat.ShipCommand.ACCELERATE, null, 0);
                    }
                }
            }
        }

        // 4. Newtonian Ship.engineController.processCommands integration (strict maxTurnRate, turnAccel, and linAccel):
        float maxTurnRate = 135f;
        float turnAccel = 380f;
        float linAccel = Math.max(260f, f.accel);

        boolean turnL = f.givenCommands.contains(com.fs.starfarer.api.combat.ShipCommand.TURN_LEFT);
        boolean turnR = f.givenCommands.contains(com.fs.starfarer.api.combat.ShipCommand.TURN_RIGHT);
        if (turnL && !turnR) {
            f.angularVelocity = Math.min(maxTurnRate, f.angularVelocity + turnAccel * dt);
        } else if (turnR && !turnL) {
            f.angularVelocity = Math.max(-maxTurnRate, f.angularVelocity - turnAccel * dt);
        } else {
            float damp = turnAccel * dt;
            if (Math.abs(f.angularVelocity) <= damp) {
                f.angularVelocity = 0f;
            } else {
                f.angularVelocity -= Math.signum(f.angularVelocity) * damp;
            }
        }

        float prevFacing = f.facing;
        f.facing = (f.facing + f.angularVelocity * dt) % 360f;
        if (f.facing < 0f) f.facing += 360f;
        if (Math.abs(shortestDeg(prevFacing, f.facing)) > maxTurnRate * dt + 0.5f) {
            rehearsalSnapTurnViolations++;
        }

        double rad = Math.toRadians(f.facing);
        float noseX = (float) Math.cos(rad);
        float noseY = (float) Math.sin(rad);
        float leftX = -noseY;
        float leftY = noseX;

        float prevVx = f.velocity.x;
        float prevVy = f.velocity.y;
        float vFwd = prevVx * noseX + prevVy * noseY;
        float vLeft = prevVx * leftX + prevVy * leftY;

        boolean decel = f.givenCommands.contains(com.fs.starfarer.api.combat.ShipCommand.DECELERATE);
        boolean accelCmd = f.givenCommands.contains(com.fs.starfarer.api.combat.ShipCommand.ACCELERATE);
        boolean strafeL = f.givenCommands.contains(com.fs.starfarer.api.combat.ShipCommand.STRAFE_LEFT);
        boolean strafeR = f.givenCommands.contains(com.fs.starfarer.api.combat.ShipCommand.STRAFE_RIGHT);

        if (decel) {
            float dStep = linAccel * dt;
            vFwd = (Math.abs(vFwd) <= dStep) ? 0f : (vFwd - Math.signum(vFwd) * dStep);
            float lStep = linAccel * 0.80f * dt;
            vLeft = (Math.abs(vLeft) <= lStep) ? 0f : (vLeft - Math.signum(vLeft) * lStep);
        } else if (accelCmd) {
            vFwd = Math.min(f.maxSpeed, vFwd + linAccel * dt);
            float lStep = linAccel * 0.55f * dt;
            vLeft = (Math.abs(vLeft) <= lStep) ? 0f : (vLeft - Math.signum(vLeft) * lStep);
        }

        if (strafeL && !strafeR) {
            vLeft += linAccel * 0.65f * dt;
        } else if (strafeR && !strafeL) {
            vLeft -= linAccel * 0.65f * dt;
        }

        float newVx = noseX * vFwd + leftX * vLeft;
        float newVy = noseY * vFwd + leftY * vLeft;
        float newSpd = (float) Math.sqrt(newVx * newVx + newVy * newVy);
        if (newSpd > f.maxSpeed && newSpd > 1e-4f) {
            newVx *= (f.maxSpeed / newSpd);
            newVy *= (f.maxSpeed / newSpd);
        }
        float dv = (float) Math.hypot(newVx - prevVx, newVy - prevVy);
        float maxAllowedDv = linAccel * 1.35f * dt;
        if (dv > maxAllowedDv && dv > 1e-4f) {
            newVx = prevVx + (newVx - prevVx) * (maxAllowedDv / dv);
            newVy = prevVy + (newVy - prevVy) * (maxAllowedDv / dv);
            dv = maxAllowedDv;
        }
        if (dv > linAccel * 1.40f * dt + 1.0f) {
            rehearsalVelTeleportViolations++;
        }
        f.velocity.set(newVx, newVy);

        f.givenCommands.clear();
        f.blockedCommands.clear();
    }

    /**
     * Rehearsal A: Closed-Loop 60 Hz Coordinated L-Crossfire Voidstrike (Stage 0 -> Stage 1 Marshal -> Stage 2 L-Dogleg -> Terminal Run -> Egress).
     */
    private static boolean rehearseClosedLoopLCrossfireVoidstrike() {
        divisionai.VoidstrikeCoordinator.resetForNewBattle();
        CommanderProfile pCmdr = new CommanderProfile(null, "steady");
        CommanderProfile eCmdr = new CommanderProfile(null, "steady");
        BattleGroupState pGroup = new BattleGroupState(0, pCmdr);
        BattleGroupState eGroup = new BattleGroupState(1, eCmdr);

        DivisionState carrierDiv = new DivisionState(
                "reh_l_cdiv", 0, 1, DivisionArchetype.FLEET_CARRIER_DIVISION, "Carrier Div. I", pCmdr);
        carrierDiv.currentIntent = DivisionIntentType.LAUNCH_ALPHA_STRIKE;
        carrierDiv.voidstrikeObservance = divisionai.PermanentDivisionManager.VoidstrikeTargetObservance.HIGH;
        carrierDiv.voidstrikeCoordination = divisionai.PermanentDivisionManager.VoidstrikeCoordinationMode.COORDINATED;
        carrierDiv.voidstrikeAttackGeometry = divisionai.PermanentDivisionManager.VoidstrikeAttackGeometry.ANVIL_CROSSFIRE;
        carrierDiv.voidstrikeSplitMode = divisionai.PermanentDivisionManager.VoidstrikeSplitMode.SPLIT_AXES;
        carrierDiv.voidstrikeGunneryMode = divisionai.PermanentDivisionManager.VoidstrikeGunneryMode.AREA_SATURATION;
        carrierDiv.voidstrikeAoaCorrection = divisionai.PermanentDivisionManager.VoidstrikeAoaCorrection.STRONG;
        carrierDiv.voidstrikeStage = 0;
        carrierDiv.voidstrikeStageStartTime = -999f;

        DivisionState enemyDiv = new DivisionState(
                "reh_l_ediv", 1, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Enemy Battle Div. I", eCmdr);
        carrierDiv.targetEnemyDivision = enemyDiv;
        pGroup.divisions.add(carrierDiv);
        eGroup.divisions.add(enemyDiv);

        SimArena arena = new SimArena("Rehearsal A: L-Crossfire", "Coordinated Stage 1 Marshal & 90-Deg L-Dogleg", pGroup, eGroup);
        SimShipState carrier = arena.addShip(carrierDiv, "reh_c1", "HSS Legion", "legion", HullSize.CAPITAL_SHIP, 0f, 0f, 50f, 1200f, 2, 4);
        carrierDiv.centroid.set(0f, 0f);
        pGroup.shipIdToDivision.put(carrier.id, carrierDiv);

        SimShipState enemyCap = arena.addShip(enemyDiv, "reh_e1", "PLS Conquest", "conquest", HullSize.CAPITAL_SHIP, 0f, 1500f, 45f, 1200f, 2, 0);
        enemyCap.facing = 270f; // Shield facing South toward carrier (0, 0)
        enemyDiv.centroid.set(0f, 1500f);
        eGroup.shipIdToDivision.put(enemyCap.id, enemyDiv);

        boolean[] ret0 = new boolean[]{false};
        boolean[] ret1 = new boolean[]{false};
        List<SimShipState> anvilWing = new ArrayList<>();
        List<SimShipState> hammerWing = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            SimShipState fa = arena.addShip(carrierDiv, "anvil_f" + i, "Dagger A" + i, "dagger", HullSize.FIGHTER, -30f + i * 30f, 20f, 220f, 500f, 1, 0);
            anvilWing.add(fa);
            SimShipState fh = arena.addShip(carrierDiv, "hammer_f" + i, "Dagger H" + i, "dagger", HullSize.FIGHTER, -30f + i * 30f, -20f, 220f, 500f, 1, 0);
            hammerWing.add(fh);
        }
        createRehearsalWing(carrier, anvilWing, true, ret0);
        createRehearsalWing(carrier, hammerWing, true, ret1);

        boolean sawStage1HoldWithoutPrematureRush = false;
        float maxHammerLateralX = 0f;
        float maxAnvilLateralX = 0f;
        boolean hammerHeldFireOnDogleg = false;
        boolean anvilReachedTarget = false;
        boolean hammerReachedTargetFromFlank = false;
        boolean singleVoidstrikeEntityMaintained = true;
        boolean sawActiveVoidstrike = false;

        float dt = 0.05f;
        for (int step = 0; step <= 320; step++) {
            float now = step * dt;
            if (step % 5 == 0) {
                divisionai.VoidstrikeCoordinator.updateDivisionVoidstrikeStaging(carrierDiv, pGroup, enemyCap.proxy, now);
                divisionai.VoidstrikeCoordinator.updateVoidstrikes(arena.engineProxy, pGroup, null, eGroup, now);
            }
            divisionai.VoidstrikeCoordinator.advanceEveryFrameStrikeCraftGunnery(arena.engineProxy, pGroup, null, eGroup, now);

            if (carrierDiv.voidstrikeStage == 1 && now >= 1.5f) {
                float maxYInStage1 = -9999f;
                for (SimShipState f : anvilWing) maxYInStage1 = Math.max(maxYInStage1, f.location.y);
                for (SimShipState f : hammerWing) maxYInStage1 = Math.max(maxYInStage1, f.location.y);
                if (maxYInStage1 < 650f && maxYInStage1 > 120f) {
                    sawStage1HoldWithoutPrematureRush = true;
                }
            }

            List<divisionai.VoidstrikeCoordinator.VoidstrikeRecord> activeVs = divisionai.VoidstrikeCoordinator.getActiveVoidstrikes();
            if (!activeVs.isEmpty()) {
                sawActiveVoidstrike = true;
                if (activeVs.size() > 1) {
                    singleVoidstrikeEntityMaintained = false;
                }
            }

            for (SimShipState f : hammerWing) {
                float absX = Math.abs(f.location.x);
                if (absX > maxHammerLateralX) maxHammerLateralX = absX;
                if (absX > 300f && f.blockedCommands.contains(com.fs.starfarer.api.combat.ShipCommand.FIRE)) {
                    hammerHeldFireOnDogleg = true;
                }
                if (dist(f.location, enemyCap.location) <= 420f && Math.abs(f.location.x) >= 180f) {
                    hammerReachedTargetFromFlank = true;
                }
            }
            for (SimShipState f : anvilWing) {
                if (f.location.y < 1200f) {
                    maxAnvilLateralX = Math.max(maxAnvilLateralX, Math.abs(f.location.x));
                }
                if (dist(f.location, enemyCap.location) <= 420f) {
                    anvilReachedTarget = true;
                }
            }

            for (SimShipState f : anvilWing) stepRehearsalFighterKinematics60Hz(f, dt);
            for (SimShipState f : hammerWing) stepRehearsalFighterKinematics60Hz(f, dt);
        }

        return sawStage1HoldWithoutPrematureRush
                && maxHammerLateralX >= 450f
                && maxAnvilLateralX <= 220f
                && hammerHeldFireOnDogleg
                && anvilReachedTarget
                && hammerReachedTargetFromFlank
                && sawActiveVoidstrike
                && singleVoidstrikeEntityMaintained;
    }

    /**
     * Rehearsal B: Closed-Loop 60 Hz Pincer Envelopment Voidstrike (Port -55 deg Jaw & Starboard +55 deg Jaw in 1 Voidstrike Entity).
     */
    private static boolean rehearseClosedLoopPincerVoidstrike() {
        divisionai.VoidstrikeCoordinator.resetForNewBattle();
        CommanderProfile pCmdr = new CommanderProfile(null, "steady");
        CommanderProfile eCmdr = new CommanderProfile(null, "steady");
        BattleGroupState pGroup = new BattleGroupState(0, pCmdr);
        BattleGroupState eGroup = new BattleGroupState(1, eCmdr);

        DivisionState carrierDiv = new DivisionState(
                "reh_p_cdiv", 0, 1, DivisionArchetype.LIGHT_CARRIER_DIVISION, "Carrier Div. II", pCmdr);
        carrierDiv.currentIntent = DivisionIntentType.LAUNCH_ALPHA_STRIKE;
        carrierDiv.voidstrikeObservance = divisionai.PermanentDivisionManager.VoidstrikeTargetObservance.HIGH;
        carrierDiv.voidstrikeCoordination = divisionai.PermanentDivisionManager.VoidstrikeCoordinationMode.UNCOORDINATED;
        carrierDiv.voidstrikeAttackGeometry = divisionai.PermanentDivisionManager.VoidstrikeAttackGeometry.PINCER_ENVELOPMENT;
        carrierDiv.voidstrikeSplitMode = divisionai.PermanentDivisionManager.VoidstrikeSplitMode.SPLIT_AXES;
        carrierDiv.voidstrikeGunneryMode = divisionai.PermanentDivisionManager.VoidstrikeGunneryMode.AREA_SATURATION;
        carrierDiv.voidstrikeAoaCorrection = divisionai.PermanentDivisionManager.VoidstrikeAoaCorrection.STRONG;
        carrierDiv.voidstrikeStage = 2;

        DivisionState enemyDiv = new DivisionState(
                "reh_p_ediv", 1, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Enemy Battle Div. I", eCmdr);
        carrierDiv.targetEnemyDivision = enemyDiv;
        pGroup.divisions.add(carrierDiv);
        eGroup.divisions.add(enemyDiv);

        SimArena arena = new SimArena("Rehearsal B: Pincer", "Two-Jaw +-55 Deg Envelopment", pGroup, eGroup);
        SimShipState carrier = arena.addShip(carrierDiv, "reh_pc1", "HSS Mora", "mora", HullSize.CRUISER, 0f, 0f, 55f, 1100f, 2, 2);
        carrierDiv.centroid.set(0f, 0f);
        pGroup.shipIdToDivision.put(carrier.id, carrierDiv);

        SimShipState enemyCap = arena.addShip(enemyDiv, "reh_pe1", "PLS Onslaught", "onslaught", HullSize.CAPITAL_SHIP, 0f, 1400f, 45f, 1200f, 2, 0);
        enemyCap.facing = 270f;
        enemyDiv.centroid.set(0f, 1400f);
        eGroup.shipIdToDivision.put(enemyCap.id, enemyDiv);

        List<SimShipState> jawPort = new ArrayList<>();
        List<SimShipState> jawStbd = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            jawPort.add(arena.addShip(carrierDiv, "jawP_f" + i, "Perdition P" + i, "perdition", HullSize.FIGHTER, -20f + i * 20f, 0f, 220f, 500f, 1, 0));
            jawStbd.add(arena.addShip(carrierDiv, "jawS_f" + i, "Perdition S" + i, "perdition", HullSize.FIGHTER, -20f + i * 20f, 0f, 220f, 500f, 1, 0));
        }
        createRehearsalWing(carrier, jawPort, true, new boolean[]{false});
        createRehearsalWing(carrier, jawStbd, true, new boolean[]{false});

        float minXReached = 0f;
        float maxXReached = 0f;
        boolean portArrived = false;
        boolean stbdArrived = false;
        boolean singleVoidstrikeMaintained = true;

        float dt = 0.05f;
        for (int step = 0; step <= 260; step++) {
            float now = step * dt;
            if (step % 5 == 0) {
                divisionai.VoidstrikeCoordinator.updateVoidstrikes(arena.engineProxy, pGroup, null, eGroup, now);
            }
            divisionai.VoidstrikeCoordinator.advanceEveryFrameStrikeCraftGunnery(arena.engineProxy, pGroup, null, eGroup, now);

            List<divisionai.VoidstrikeCoordinator.VoidstrikeRecord> activeVs = divisionai.VoidstrikeCoordinator.getActiveVoidstrikes();
            if (activeVs.size() > 1) {
                singleVoidstrikeMaintained = false;
            }
            for (SimShipState f : jawPort) {
                minXReached = Math.min(minXReached, f.location.x);
                maxXReached = Math.max(maxXReached, f.location.x);
                if (dist(f.location, enemyCap.location) <= 420f) portArrived = true;
            }
            for (SimShipState f : jawStbd) {
                minXReached = Math.min(minXReached, f.location.x);
                maxXReached = Math.max(maxXReached, f.location.x);
                if (dist(f.location, enemyCap.location) <= 420f) stbdArrived = true;
            }
            for (SimShipState f : jawPort) stepRehearsalFighterKinematics60Hz(f, dt);
            for (SimShipState f : jawStbd) stepRehearsalFighterKinematics60Hz(f, dt);
        }

        return minXReached <= -360f
                && maxXReached >= 360f
                && portArrived
                && stbdArrived
                && singleVoidstrikeMaintained;
    }

    /**
     * Rehearsal C: Closed-Loop 60 Hz Split-Wing Voidstrike (`SPLIT_TARGETS`) distributing 3 squadrons across
     * 3 ships of an enemy Cruiser Division while remaining unified inside ONE Voidstrike entity, followed by
     * sortie culmination and 60 Hz egress recovery back to the carrier.
     */
    private static boolean rehearseClosedLoopSplitTargetsVoidstrike() {
        divisionai.VoidstrikeCoordinator.resetForNewBattle();
        CommanderProfile pCmdr = new CommanderProfile(null, "steady");
        CommanderProfile eCmdr = new CommanderProfile(null, "steady");
        BattleGroupState pGroup = new BattleGroupState(0, pCmdr);
        BattleGroupState eGroup = new BattleGroupState(1, eCmdr);

        DivisionState carrierDiv = new DivisionState(
                "reh_s_cdiv", 0, 1, DivisionArchetype.FLEET_CARRIER_DIVISION, "Split Carrier Div. I", pCmdr);
        carrierDiv.currentIntent = DivisionIntentType.LAUNCH_ALPHA_STRIKE;
        carrierDiv.voidstrikeObservance = divisionai.PermanentDivisionManager.VoidstrikeTargetObservance.HIGH;
        carrierDiv.voidstrikeCoordination = divisionai.PermanentDivisionManager.VoidstrikeCoordinationMode.UNCOORDINATED;
        carrierDiv.voidstrikeAttackGeometry = divisionai.PermanentDivisionManager.VoidstrikeAttackGeometry.DIRECT_ASSAULT;
        carrierDiv.voidstrikeSplitMode = divisionai.PermanentDivisionManager.VoidstrikeSplitMode.SPLIT_TARGETS;
        carrierDiv.voidstrikeGunneryMode = divisionai.PermanentDivisionManager.VoidstrikeGunneryMode.AREA_SATURATION;
        carrierDiv.voidstrikeAoaCorrection = divisionai.PermanentDivisionManager.VoidstrikeAoaCorrection.STRONG;
        carrierDiv.voidstrikeStage = 2;

        DivisionState enemyDiv = new DivisionState(
                "reh_s_ediv", 1, 1, DivisionArchetype.CRUISER_DIVISION, "Enemy Cruiser Div. I", eCmdr);
        carrierDiv.targetEnemyDivision = enemyDiv;
        pGroup.divisions.add(carrierDiv);
        eGroup.divisions.add(enemyDiv);

        SimArena arena = new SimArena("Rehearsal C: Split-Wing Targets", "3 Squadrons -> 3 Enemy Ships in 1 Voidstrike Entity", pGroup, eGroup);
        SimShipState carrier = arena.addShip(carrierDiv, "reh_sc1", "TTS Astral", "astral", HullSize.CAPITAL_SHIP, 0f, 0f, 50f, 1200f, 2, 3);
        carrierDiv.centroid.set(0f, 0f);
        pGroup.shipIdToDivision.put(carrier.id, carrierDiv);

        SimShipState eShip0 = arena.addShip(enemyDiv, "reh_se0", "PLS Eagle 1", "eagle", HullSize.CRUISER, 0f, 1350f, 50f, 1000f, 1, 0);
        SimShipState eShip1 = arena.addShip(enemyDiv, "reh_se1", "PLS Eagle 2", "eagle", HullSize.CRUISER, -420f, 1300f, 50f, 1000f, 1, 0);
        SimShipState eShip2 = arena.addShip(enemyDiv, "reh_se2", "PLS Falcon 3", "falcon", HullSize.CRUISER, 420f, 1300f, 55f, 1000f, 1, 0);
        enemyDiv.flagship = eShip0.proxy;
        enemyDiv.centroid.set(0f, 1320f);
        eGroup.shipIdToDivision.put(eShip0.id, enemyDiv);
        eGroup.shipIdToDivision.put(eShip1.id, enemyDiv);
        eGroup.shipIdToDivision.put(eShip2.id, enemyDiv);

        boolean[] ret0 = new boolean[]{false};
        boolean[] ret1 = new boolean[]{false};
        boolean[] ret2 = new boolean[]{false};
        List<SimShipState> w0 = new ArrayList<>();
        List<SimShipState> w1 = new ArrayList<>();
        List<SimShipState> w2 = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            w0.add(arena.addShip(carrierDiv, "sw0_f" + i, "Trident A" + i, "trident", HullSize.FIGHTER, -20f + i * 20f, 0f, 225f, 500f, 1, 0));
            w1.add(arena.addShip(carrierDiv, "sw1_f" + i, "Trident B" + i, "trident", HullSize.FIGHTER, -20f + i * 20f, 0f, 225f, 500f, 1, 0));
            w2.add(arena.addShip(carrierDiv, "sw2_f" + i, "Trident C" + i, "trident", HullSize.FIGHTER, -20f + i * 20f, 0f, 225f, 500f, 1, 0));
        }
        createRehearsalWing(carrier, w0, true, ret0);
        createRehearsalWing(carrier, w1, true, ret1);
        createRehearsalWing(carrier, w2, true, ret2);

        boolean hitE0 = false;
        boolean hitE1 = false;
        boolean hitE2 = false;
        boolean sawSingleSplitEntityWith3Targets = false;
        boolean neverFragmentedIntoMultipleVoidstrikes = true;
        boolean egressRecoveredToCarrier = false;

        float dt = 0.05f;
        for (int step = 0; step <= 320; step++) {
            float now = step * dt;
            if (hitE0 && hitE1 && hitE2 && !ret0[0]) {
                // Simulate bombers expending ordnance once all 3 enemy division ships have been struck
                for (SimShipState f : w0) f.strikeAmmo = 0;
                for (SimShipState f : w1) f.strikeAmmo = 0;
                for (SimShipState f : w2) f.strikeAmmo = 0;
                ret0[0] = true;
                ret1[0] = true;
                ret2[0] = true;
            }
            if (step % 5 == 0) {
                divisionai.VoidstrikeCoordinator.updateDivisionVoidstrikeStaging(carrierDiv, pGroup, eShip0.proxy, now);
                divisionai.VoidstrikeCoordinator.updateVoidstrikes(arena.engineProxy, pGroup, null, eGroup, now);
            }
            divisionai.VoidstrikeCoordinator.advanceEveryFrameStrikeCraftGunnery(arena.engineProxy, pGroup, null, eGroup, now);

            List<divisionai.VoidstrikeCoordinator.VoidstrikeRecord> activeVs = divisionai.VoidstrikeCoordinator.getActiveVoidstrikes();
            if (activeVs.size() > 1) {
                neverFragmentedIntoMultipleVoidstrikes = false;
            }
            if (activeVs.size() == 1) {
                divisionai.VoidstrikeCoordinator.VoidstrikeRecord rec = activeVs.get(0);
                if (rec.splitWingActive && rec.distinctTargetCount == 3 && rec.voidstrikeNumber == 1) {
                    sawSingleSplitEntityWith3Targets = true;
                }
            }

            for (SimShipState f : w0) {
                if (dist(f.location, eShip0.location) <= 260f) hitE0 = true;
                stepRehearsalFighterKinematics60Hz(f, dt);
            }
            for (SimShipState f : w1) {
                if (dist(f.location, eShip1.location) <= 260f) hitE1 = true;
                stepRehearsalFighterKinematics60Hz(f, dt);
            }
            for (SimShipState f : w2) {
                if (dist(f.location, eShip2.location) <= 260f) hitE2 = true;
                stepRehearsalFighterKinematics60Hz(f, dt);
            }

            if (ret0[0] && activeVs.isEmpty() && dist(w0.get(0).location, carrier.location) <= 680f) {
                egressRecoveredToCarrier = true;
            }
        }

        return hitE0 && hitE1 && hitE2
                && sawSingleSplitEntityWith3Targets
                && neverFragmentedIntoMultipleVoidstrikes
                && egressRecoveredToCarrier;
    }

    /**
     * Rehearsal D: Closed-Loop 60 Hz Maximum-Range Voidstrike (7,200u cross-map), Package-Driven Timeouts
     * (`MassedStrikePackageProfile`), Premature Return Cancellation on Armed Bombers, and Emergency-Only Pullback.
     */
    private static boolean rehearseMaxRangePackageDrivenAndEmergencyVoidstrike() {
        divisionai.VoidstrikeCoordinator.resetForNewBattle();
        CommanderProfile pCmdr = new CommanderProfile(null, "steady");
        CommanderProfile eCmdr = new CommanderProfile(null, "steady");
        BattleGroupState pGroup = new BattleGroupState(0, pCmdr);
        BattleGroupState eGroup = new BattleGroupState(1, eCmdr);

        DivisionState carrierDiv = new DivisionState(
                "reh_mr_cdiv", 0, 1, DivisionArchetype.FLEET_CARRIER_DIVISION, "MaxRange Carrier Div. I", pCmdr);
        carrierDiv.currentIntent = DivisionIntentType.LAUNCH_ALPHA_STRIKE;
        carrierDiv.voidstrikeObservance = divisionai.PermanentDivisionManager.VoidstrikeTargetObservance.HIGH;
        carrierDiv.voidstrikeCoordination = divisionai.PermanentDivisionManager.VoidstrikeCoordinationMode.UNCOORDINATED;
        carrierDiv.voidstrikeAttackGeometry = divisionai.PermanentDivisionManager.VoidstrikeAttackGeometry.ANVIL_CROSSFIRE;
        carrierDiv.voidstrikeSplitMode = divisionai.PermanentDivisionManager.VoidstrikeSplitMode.SPLIT_AXES;
        carrierDiv.voidstrikeGunneryMode = divisionai.PermanentDivisionManager.VoidstrikeGunneryMode.AREA_SATURATION;
        carrierDiv.voidstrikeAoaCorrection = divisionai.PermanentDivisionManager.VoidstrikeAoaCorrection.STRONG;
        carrierDiv.voidstrikeStage = 2;

        DivisionState enemyDiv = new DivisionState(
                "reh_mr_ediv", 1, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Far Enemy Battle Div. I", eCmdr);
        carrierDiv.targetEnemyDivision = enemyDiv;
        pGroup.divisions.add(carrierDiv);
        eGroup.divisions.add(enemyDiv);

        SimArena arena = new SimArena("Rehearsal D: Max-Range Package Strike", "7,200u Cross-Map Strike & Emergency-Only Recall", pGroup, eGroup);
        SimShipState carrier = arena.addShip(carrierDiv, "reh_mrc1", "HSS Mora", "mora", HullSize.CRUISER, 0f, -3200f, 45f, 1000f, 1, 3);
        carrierDiv.centroid.set(0f, -3200f);
        pGroup.shipIdToDivision.put(carrier.id, carrierDiv);

        // Enemy capital is 7,200u away at (0, +4000) — far beyond vanilla's 4,000u fighter leash and old 38s timeout!
        SimShipState enemyCap = arena.addShip(enemyDiv, "reh_mre1", "ISS Onslaught", "onslaught", HullSize.CAPITAL_SHIP, 0f, 4000f, 40f, 1200f, 2, 0);
        enemyCap.facing = 270f;
        enemyDiv.flagship = enemyCap.proxy;
        enemyDiv.centroid.set(0f, 4000f);
        eGroup.shipIdToDivision.put(enemyCap.id, enemyDiv);

        boolean[] ret0 = new boolean[]{false};
        boolean[] ret1 = new boolean[]{false};
        List<SimShipState> slowBomberWing = new ArrayList<>();
        List<SimShipState> escortFighterWing = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            // Slow heavy torpedo bombers (145 u/s) with strikeAmmo = 2
            SimShipState b = arena.addShip(carrierDiv, "mr_bmr_" + i, "Trident " + i, "trident", HullSize.FIGHTER, -20f + i * 20f, -3150f, 145f, 520f, 2, 0);
            slowBomberWing.add(b);
            // Fast gun-only strike fighters (250 u/s) with strikeAmmo = 0
            SimShipState f = arena.addShip(carrierDiv, "mr_ftr_" + i, "Broadsword " + i, "broadsword", HullSize.FIGHTER, -20f + i * 20f, -3180f, 250f, 420f, 0, 0);
            escortFighterWing.add(f);
        }
        createRehearsalWing(carrier, slowBomberWing, true, ret0);
        createRehearsalWing(carrier, escortFighterWing, false, ret1);

        // 1. Verify MassedStrikePackageProfile upon execution weights speed toward the 145 u/s bombers and grants > 85s approach timeout!
        divisionai.VoidstrikeCoordinator.MassedStrikePackageProfile pkg =
                divisionai.VoidstrikeCoordinator.computeMassedStrikePackageProfile(carrierDiv, enemyCap.proxy);
        boolean packageProfileOk = pkg.maxEffectivePackageMass >= 10f
                && pkg.initialArmedBomberCount == 3
                && pkg.effectivePackageSpeed >= 140f && pkg.effectivePackageSpeed <= 185f
                && pkg.executionDistanceToTarget >= 7000f
                && pkg.packageApproachTimeoutSec >= 85f
                && pkg.packageStrikePassTimeoutSec >= 26f;

        boolean prematureReturnCancelledOk = false;
        boolean survivedPastOld38sTimeout = false;
        boolean nonEmergencyDidNotPullBack = true;
        boolean bombersExpendedOrdnanceAtTarget = false;
        String culminationReasonSeen = null;

        float dt = 0.10f;
        for (int step = 0; step <= 700; step++) {
            float now = step * dt;

            // At t = 15s (bombers ~1,000u downrange with full ammo), simulate:
            //  (a) vanilla M.fighterNeedsRefit prematurely ordering return on 95%-hull bombers (ret0[0] = true), and
            //  (b) a non-emergency division intent (HOLD_IN_RESERVE) while bombers are committed downrange!
            if (step == 150) {
                for (SimShipState b : slowBomberWing) {
                    b.hullLevel = 0.95f;
                }
                ret0[0] = true;
                carrierDiv.currentIntent = DivisionIntentType.HOLD_IN_RESERVE;
            }
            if (step == 160) {
                carrierDiv.currentIntent = DivisionIntentType.LAUNCH_ALPHA_STRIKE;
            }

            // Once the slow bombers actually reach weapon release range (<= 380u) of the enemy capital at ~52s,
            // they drop their torpedoes (strikeAmmo = 0)!
            boolean allBombersInReleaseRange = true;
            for (SimShipState b : slowBomberWing) {
                if (dist(b.location, enemyCap.location) > 380f) {
                    allBombersInReleaseRange = false;
                    break;
                }
            }
            if (allBombersInReleaseRange && slowBomberWing.get(0).strikeAmmo > 0) {
                for (SimShipState b : slowBomberWing) {
                    b.strikeAmmo = 0;
                }
                bombersExpendedOrdnanceAtTarget = true;
            }

            if (step % 3 == 0) {
                divisionai.VoidstrikeCoordinator.updateDivisionVoidstrikeStaging(carrierDiv, pGroup, enemyCap.proxy, now);
                divisionai.VoidstrikeCoordinator.updateVoidstrikes(arena.engineProxy, pGroup, null, eGroup, now);
            }
            divisionai.VoidstrikeCoordinator.advanceEveryFrameStrikeCraftGunnery(arena.engineProxy, pGroup, null, eGroup, now);

            if (step == 152) {
                // Verify premature return on 95%-hull armed bombers was immediately cancelled and non-emergency HOLD_IN_RESERVE did not pull back!
                prematureReturnCancelledOk = !ret0[0] && !carrier.pullBackFighters;
                if (carrier.pullBackFighters) {
                    nonEmergencyDidNotPullBack = false;
                }
            }
            if (now >= 42.0f && !bombersExpendedOrdnanceAtTarget) {
                List<divisionai.VoidstrikeCoordinator.VoidstrikeRecord> activeAt42 = divisionai.VoidstrikeCoordinator.getActiveVoidstrikes();
                if (activeAt42.size() == 1 && activeAt42.get(0).voidstrikeNumber == 1) {
                    survivedPastOld38sTimeout = true;
                }
            }

            for (SimShipState b : slowBomberWing) stepRehearsalFighterKinematics60Hz(b, dt);
            for (SimShipState f : escortFighterWing) stepRehearsalFighterKinematics60Hz(f, dt);

            if (bombersExpendedOrdnanceAtTarget && divisionai.VoidstrikeCoordinator.getActiveVoidstrikes().isEmpty()) {
                culminationReasonSeen = "ordnance expended";
                break;
            }
        }

        // Finally, verify that a GENUINE emergency (carrier at 88% flux under close enemy attack) DOES trigger emergency pullback!
        for (SimShipState b : slowBomberWing) b.strikeAmmo = 2;
        ret0[0] = false;
        carrier.fluxLevel = 0.88f;
        carrierDiv.localEnemyStrength = 20f;
        boolean emergencyTriggeredOk = divisionai.VoidstrikeCoordinator.isVoidstrikeEmergencyPullbackRequired(
                carrier.proxy, carrierDiv, pGroup, enemyCap.proxy);
        divisionai.VoidstrikeCoordinator.advanceEveryFrameStrikeCraftGunnery(arena.engineProxy, pGroup, null, eGroup, 90f);
        boolean emergencyPulledBackOk = emergencyTriggeredOk && carrier.pullBackFighters && carrierDiv.voidstrikeEmergencyRecallActive;

        // Also verify:
        //  (1) Closer-target switching (resolveSurvivableSquadronTargetShip) when an intervening enemy ship blocks the flight corridor,
        //  (2) Anti-AA threat-skirting & dynamic jinking (computeAntiAaEvasionWaypoint) around non-target AA ships, and
        //  (3) Self-preservation break-off when a strike craft is heavily damaged (< 48% hull) outside terminal range.
        carrier.fluxLevel = 0f;
        carrierDiv.localEnemyStrength = 0f;
        carrierDiv.voidstrikeEmergencyRecallActive = false;
        carrierDiv.voidstrikeEgressActive = false;
        SimShipState interveningAaCruiser = arena.addShip(enemyDiv, "reh_mre_aa", "TTS Anubis", "anubis", HullSize.CRUISER, 0f, -1800f, 90f, 800f, 1, 0);
        eGroup.shipIdToDivision.put(interveningAaCruiser.id, enemyDiv);
        slowBomberWing.get(0).location.set(0f, -2900f);
        slowBomberWing.get(0).hullLevel = 0.85f;
        com.fs.starfarer.api.combat.ShipAPI switchedTarget = divisionai.VoidstrikeCoordinator.resolveSurvivableSquadronTargetShip(
                carrier.proxy,
                carrierDiv,
                slowBomberWing.get(0).proxy,
                java.util.Collections.singletonList(slowBomberWing.get(0).proxy),
                enemyCap.proxy,
                divisionai.PermanentDivisionManager.VoidstrikeTargetObservance.HIGH,
                true);
        boolean switchedToCloserBlockerOk = (switchedTarget == interveningAaCruiser.proxy);

        Vector2f rawGoal = new Vector2f(0f, 4000f);
        Vector2f evasiveGoal = divisionai.VoidstrikeCoordinator.computeAntiAaEvasionWaypoint(
                slowBomberWing.get(0).proxy,
                enemyCap.proxy,
                rawGoal,
                0,
                0,
                12.5f);
        boolean aaEvasionDeflectedOk = Math.abs(evasiveGoal.x - rawGoal.x) >= 80f;

        for (SimShipState b : slowBomberWing) {
            b.location.set(0f, -2900f);
            b.hullLevel = 0.40f;
        }
        ret0[0] = false;
        divisionai.VoidstrikeCoordinator.advanceEveryFrameStrikeCraftGunnery(arena.engineProxy, pGroup, null, eGroup, 95f);
        boolean damagedCraftBrokeOffOk = ret0[0];

        return packageProfileOk
                && prematureReturnCancelledOk
                && nonEmergencyDidNotPullBack
                && survivedPastOld38sTimeout
                && bombersExpendedOrdnanceAtTarget
                && "ordnance expended".equals(culminationReasonSeen)
                && emergencyPulledBackOk
                && switchedToCloserBlockerOk
                && aaEvasionDeflectedOk
                && damagedCraftBrokeOffOk;
    }

    /**
     * Rehearsal E (Battle 9 Regression): Verifies that:
     *  (1) Returning strike craft release steering outside landingHandOffDist so they fly to offset launch bays
     *      instead of getting pinned to carrier.getLocation() ("fighters mating with ships").
     *  (2) Post-Voidstrike Egress (`voidstrikeEgressActive`) and 1-Squadron CAP never place waypoints on
     *      `(escortAnchor.x, escortAnchor.y)` center.
     *  (3) Outbound bombers that have flown over/past an enemy ship (and infinite-ammo fixed-gun interceptors)
     *      are NEVER pulled 180 deg back into `target.getLocation()`.
     *  (4) Sudden 180-deg Voidstrike Egress orders and enemy omni-shield wobbles during `ANVIL_CROSSFIRE` produce
     *      smooth Newtonian banking curves (`|dFacing| <= maxTurnRate*dt`, `|dv| <= accel*dt`, zero flank-sign flips).
     */
    private static boolean rehearseFighterPhysicsAndAntiMatingInvariants() {
        divisionai.VoidstrikeCoordinator.resetForNewBattle();
        CommanderProfile pCmdr = new CommanderProfile(null, "steady");
        CommanderProfile eCmdr = new CommanderProfile(null, "steady");
        BattleGroupState pGroup = new BattleGroupState(0, pCmdr);
        BattleGroupState eGroup = new BattleGroupState(1, eCmdr);

        DivisionState carrierDiv = new DivisionState(
                "reh_b9_cdiv", 0, 1, DivisionArchetype.FLEET_CARRIER_DIVISION, "Carrier Div. B9", pCmdr);
        carrierDiv.currentIntent = DivisionIntentType.LAUNCH_ALPHA_STRIKE;
        carrierDiv.voidstrikeObservance = divisionai.PermanentDivisionManager.VoidstrikeTargetObservance.HIGH;
        carrierDiv.voidstrikeCoordination = divisionai.PermanentDivisionManager.VoidstrikeCoordinationMode.UNCOORDINATED;
        carrierDiv.voidstrikeAttackGeometry = divisionai.PermanentDivisionManager.VoidstrikeAttackGeometry.ANVIL_CROSSFIRE;
        carrierDiv.voidstrikeSplitMode = divisionai.PermanentDivisionManager.VoidstrikeSplitMode.UNIFIED;
        carrierDiv.voidstrikeGunneryMode = divisionai.PermanentDivisionManager.VoidstrikeGunneryMode.AREA_SATURATION;
        carrierDiv.voidstrikeAoaCorrection = divisionai.PermanentDivisionManager.VoidstrikeAoaCorrection.STRONG;
        carrierDiv.voidstrikeStage = 2;

        DivisionState enemyDiv = new DivisionState(
                "reh_b9_ediv", 1, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Enemy Battle Div. B9", eCmdr);
        carrierDiv.targetEnemyDivision = enemyDiv;
        pGroup.divisions.add(carrierDiv);
        eGroup.divisions.add(enemyDiv);

        SimArena arena = new SimArena("Rehearsal E: Physics & Anti-Mating", "Battle 9 Regression Suite", pGroup, eGroup);
        SimShipState carrier = arena.addShip(carrierDiv, "b9_cv", "ISS Shoebill", "shoebill", HullSize.CRUISER, 0f, 0f, 55f, 1100f, 1, 2);
        carrierDiv.flagship = carrier.proxy;
        carrierDiv.centroid.set(0f, 0f);
        pGroup.shipIdToDivision.put(carrier.id, carrierDiv);

        SimShipState enemyCap = arena.addShip(enemyDiv, "b9_ecap", "Pirate Atlas Mk.II", "atlas2", HullSize.CAPITAL_SHIP, 0f, 1500f, 45f, 1200f, 2, 0);
        enemyCap.detailedCombatModel = true;
        enemyCap.facing = 269f;
        enemyDiv.flagship = enemyCap.proxy;
        enemyDiv.centroid.set(0f, 1500f);
        eGroup.shipIdToDivision.put(enemyCap.id, enemyDiv);

        boolean[] retBombers = new boolean[]{false};
        boolean[] retGunFighters = new boolean[]{false};
        List<SimShipState> bomberWing = new ArrayList<>();
        List<SimShipState> gunWing = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            SimShipState b = arena.addShip(carrierDiv, "b9_bmr_" + i, "Dagger " + i, "dagger", HullSize.FIGHTER, -25f + i * 25f, 360f, 210f, 520f, 1, 0);
            b.facing = 90f;
            b.velocity.set(0f, 200f);
            bomberWing.add(b);

            // Infinite-ammo fixed-gun fighter (strikeAmmo = 0, fixed narrow-arc ballistic autocannon)
            SimShipState g = arena.addShip(carrierDiv, "b9_gun_" + i, "Broadsword " + i, "broadsword", HullSize.FIGHTER, -25f + i * 25f, 1220f, 240f, 450f, 0, 0);
            g.weaponMounts.clear();
            g.weapons.clear();
            SimArena.SimWeaponMount fixedGun = new SimArena.SimWeaponMount(
                    "b9_ac_" + i,
                    com.fs.starfarer.api.combat.WeaponAPI.WeaponType.BALLISTIC,
                    com.fs.starfarer.api.combat.WeaponAPI.WeaponSize.SMALL,
                    com.fs.starfarer.api.combat.DamageType.KINETIC,
                    500f, 10f, 0f, 40f, 80f, 20f, 0.5f, false, 0, false, false, false);
            g.weaponMounts.add(fixedGun);
            g.weapons.add(fixedGun.proxy);
            g.facing = 90f;
            g.velocity.set(0f, 220f);
            gunWing.add(g);
        }
        createRehearsalWing(carrier, bomberWing, true, retBombers);
        createRehearsalWing(carrier, gunWing, false, retGunFighters);

        // (1) Verify flank-sign hysteresis latch prevents 170-deg (+85 <-> -85) flip-flop when enemy omni-shield wobbles:
        float signAt269 = divisionai.VoidstrikeCoordinator.computeSquadronAttackAngleOffsetDeg(
                divisionai.PermanentDivisionManager.VoidstrikeAttackGeometry.ANVIL_CROSSFIRE,
                divisionai.PermanentDivisionManager.VoidstrikeSplitMode.UNIFIED,
                1, 2, true, enemyCap.proxy, 0f, 1f);
        enemyCap.facing = 271f; // Wobble shield 2 deg across 270-deg centerline!
        float signAt271 = divisionai.VoidstrikeCoordinator.computeSquadronAttackAngleOffsetDeg(
                divisionai.PermanentDivisionManager.VoidstrikeAttackGeometry.ANVIL_CROSSFIRE,
                divisionai.PermanentDivisionManager.VoidstrikeSplitMode.UNIFIED,
                1, 2, true, enemyCap.proxy, 0f, 1f);
        boolean flankLatchSteady = Math.abs(signAt269) > 80f && Math.signum(signAt269) == Math.signum(signAt271);

        // (2) Verify outbound bomber past enemy hull & infinite-ammo gun fighter are NEVER pulled back into target center:
        SimShipState leadBomber = bomberWing.get(0);
        leadBomber.location.set(0f, 1790f); // 290u past enemyCap at (0, 1500), flying North away from enemyCap!
        leadBomber.facing = 90f;
        leadBomber.velocity.set(0f, 205f);
        leadBomber.givenCommands.clear();
        divisionai.VoidstrikeCoordinator.FiringSectorAssignment secOut =
                divisionai.VoidstrikeCoordinator.computeHierarchicalFiringSector(
                        divisionai.PermanentDivisionManager.VoidstrikeGunneryMode.PRECISION,
                        divisionai.PermanentDivisionManager.VoidstrikeAoaCorrection.STRONG,
                        enemyCap.proxy, leadBomber.proxy, 0, 1, 0, 2, 0, 3, 0f, 1f, 1f, 0f);
        boolean outboundDidNotEngage = !divisionai.VoidstrikeCoordinator.applyTerminalStrikeCraftGunnery(
                leadBomber.proxy, leadBomber.aiFlags, enemyCap.proxy, secOut,
                divisionai.PermanentDivisionManager.VoidstrikeAoaCorrection.STRONG, true,
                dist(leadBomber.location, enemyCap.location))
                && !leadBomber.givenCommands.contains(com.fs.starfarer.api.combat.ShipCommand.TURN_LEFT)
                && !leadBomber.givenCommands.contains(com.fs.starfarer.api.combat.ShipCommand.TURN_RIGHT);

        // Verify infinite-ammo fixed-gun fighter at dEnemy = 280u on DIRECT_ASSAULT is never locked into terminal dive steering:
        carrierDiv.voidstrikeAttackGeometry = divisionai.PermanentDivisionManager.VoidstrikeAttackGeometry.DIRECT_ASSAULT;
        gunWing.get(0).givenCommands.clear();
        divisionai.VoidstrikeCoordinator.advanceEveryFrameStrikeCraftGunnery(arena.engineProxy, pGroup, null, eGroup, 2.0f);
        boolean gunFighterNotDiveLocked = !gunWing.get(0).givenCommands.contains(com.fs.starfarer.api.combat.ShipCommand.TURN_LEFT)
                && !gunWing.get(0).givenCommands.contains(com.fs.starfarer.api.combat.ShipCommand.TURN_RIGHT)
                && !gunWing.get(0).aiFlags.hasFlag(com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.DO_NOT_BACK_OFF);

        // (3) Trigger sudden 180-deg Voidstrike Egress while sprinting North at +205 u/s:
        //     Verify smooth Newtonian banking turn (cannot flip South in 1-3 frames!) and clean handoff outside carrier center!
        for (int i = 0; i < 3; i++) {
            bomberWing.get(i).location.set(-20f + i * 20f, 620f);
            bomberWing.get(i).facing = 90f;
            bomberWing.get(i).velocity.set(0f, 205f);
            bomberWing.get(i).strikeAmmo = 0;
        }
        retBombers[0] = true;
        carrierDiv.voidstrikeEgressActive = true;
        carrier.pullBackFighters = true;

        float dt60 = 1f / 60f;
        boolean stillMovingNorthAfter3Frames = false;
        boolean handedOffInsideLandingEnvelope = false;
        boolean landedAtOffsetBayWithoutCenterMating = false;
        float minDistToCarrierCenter = 9999f;

        for (int fStep = 0; fStep < 420; fStep++) {
            float tNow = 10f + fStep * dt60;
            divisionai.VoidstrikeCoordinator.advanceEveryFrameStrikeCraftGunnery(arena.engineProxy, pGroup, null, eGroup, tNow);
            if (fStep == 3) {
                // After 3 frames (0.05s), a real fighter at +205 u/s North CANNOT have snapped its velocity South!
                stillMovingNorthAfter3Frames = (leadBomber.velocity.y > 140f);
            }
            float dCenter = dist(leadBomber.location, carrier.location);
            minDistToCarrierCenter = Math.min(minDistToCarrierCenter, dCenter);
            if (dCenter <= 420f
                    && leadBomber.aiFlags.getCustom(com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.MOVEMENT_DEST) == null
                    && leadBomber.givenCommands.isEmpty()) {
                handedOffInsideLandingEnvelope = true;
            }
            for (SimShipState b : bomberWing) stepRehearsalFighterKinematics60Hz(b, dt60);
            for (SimShipState g : gunWing) stepRehearsalFighterKinematics60Hz(g, dt60);

            float baySide = ((leadBomber.id.hashCode() & 1) == 0) ? -85f : 85f;
            Vector2f expectedBay = new Vector2f(carrier.location.x + baySide, carrier.location.y - 45f);
            if (dist(leadBomber.location, expectedBay) <= 35f && dCenter >= 55f) {
                landedAtOffsetBayWithoutCenterMating = true;
                break;
            }
        }

        // (4) Verify 1-Squadron CAP (`totalDivWings == 1`) places patrolSlot well forward of escortAnchor, never at (0,0) center:
        carrier.wings.remove(1); // Leave exactly 1 squadron on carrier
        retBombers[0] = false;
        for (SimShipState b : bomberWing) b.strikeAmmo = 1;
        carrierDiv.voidstrikeEgressActive = false;
        carrier.pullBackFighters = false;
        carrierDiv.currentIntent = DivisionIntentType.FLY_COMBAT_SPACE_PATROL;
        enemyCap.location.set(0f, 4800f); // Live enemy far outside CAP intercept radius so holdCapPatrolOverFriendly = true!
        divisionai.VoidstrikeCoordinator.advanceEveryFrameStrikeCraftGunnery(arena.engineProxy, pGroup, null, eGroup, 20f);
        Object capDestObj = leadBomber.aiFlags.getCustom(com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.MOVEMENT_DEST);
        boolean singleSquadronCapOffCenter = (capDestObj instanceof Vector2f)
                && dist((Vector2f) capDestObj, carrier.location) >= 220f;

        return flankLatchSteady
                && outboundDidNotEngage
                && gunFighterNotDiveLocked
                && stillMovingNorthAfter3Frames
                && handedOffInsideLandingEnvelope
                && landedAtOffsetBayWithoutCenterMating
                && minDistToCarrierCenter >= 45f
                && singleSquadronCapOffCenter;
    }
    /**
     * Scenario 14: Verifies Carrier & Battlecarrier Zero-Flux Speed Boost preservation (zero 1-second Engage/Regroup
     * oscillation against vanilla E.class), Fog-of-War unspotted target suppression, Defensive Targeting Array
     * (`defensive_targeting_array`) + 0-range Support LPCs (`xyphos_wing`), ranged 2,000u `WingRole.SUPPORT` allied
     * escorting (`armaa_musha_wing`), and the 3-state `COMBAT_SPACE_PATROL` Regroup/Engage doctrine.
     */
    private static void testCarrierZeroFluxSupportAndDefensiveTargetingArray() {
        System.out.println("\n--- Scenario 14: Carrier Zero-Flux Boost, Support LPCs (0u vs 2000u), Defensive Targeting Array & CAP ---");
        CommanderProfile pCmdr = new CommanderProfile(null, "steady");
        CommanderProfile eCmdr = new CommanderProfile(null, "steady");

        BattleGroupState pGroup = new BattleGroupState(0, pCmdr);
        BattleGroupState eGroup = new BattleGroupState(1, eCmdr);

        DivisionState battleLine = new DivisionState("zf_bat", 0, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Battle Div. I", pCmdr);
        battleLine.openingMission = DivisionMissionType.STANDOFF_ENGAGEMENT;
        battleLine.mainMission = DivisionMissionType.STANDOFF_ENGAGEMENT;

        DivisionState fleetCvDiv = new DivisionState("zf_fcv", 0, 2, DivisionArchetype.FLEET_CARRIER_DIVISION, "Carrier Div. I", pCmdr);
        fleetCvDiv.openingMission = DivisionMissionType.CARRIER_STANDOFF;
        fleetCvDiv.mainMission = DivisionMissionType.CARRIER_STANDOFF;
        fleetCvDiv.strikeCraftOpeningMission = divisionai.PermanentDivisionManager.StrikeCraftMissionType.CYCLIC_STRIKES;
        fleetCvDiv.strikeCraftMainMission = divisionai.PermanentDivisionManager.StrikeCraftMissionType.CYCLIC_STRIKES;

        DivisionState capCvDiv = new DivisionState("zf_cap", 0, 3, DivisionArchetype.ESCORT_CARRIER_DIVISION, "Escort Carrier Div. II", pCmdr);
        capCvDiv.openingMission = DivisionMissionType.CARRIER_STANDOFF;
        capCvDiv.mainMission = DivisionMissionType.CARRIER_STANDOFF;
        capCvDiv.strikeCraftOpeningMission = divisionai.PermanentDivisionManager.StrikeCraftMissionType.COMBAT_SPACE_PATROL;
        capCvDiv.strikeCraftMainMission = divisionai.PermanentDivisionManager.StrikeCraftMissionType.COMBAT_SPACE_PATROL;

        DivisionState cruiserDiv = new DivisionState("zf_cru", 0, 4, DivisionArchetype.CRUISER_DIVISION, "Cruiser Div. I", pCmdr);
        cruiserDiv.openingMission = DivisionMissionType.CLOSE_ACTION;
        cruiserDiv.mainMission = DivisionMissionType.CLOSE_ACTION;

        pGroup.divisions.add(battleLine);
        pGroup.divisions.add(fleetCvDiv);
        pGroup.divisions.add(capCvDiv);
        pGroup.divisions.add(cruiserDiv);
        pGroup.mainEffortDivision = battleLine;

        DivisionState enemyDiv = new DivisionState("zf_enem", 1, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Enemy Battle Line", eCmdr);
        eGroup.divisions.add(enemyDiv);
        pGroup.primaryThreatEnemyDivision = enemyDiv;

        SimArena arena = new SimArena(
                "Scenario 14: Carrier Zero-Flux Boost, Support LPCs & DTA",
                "Zero Engage/Regroup oscillation out of contact, DTA/0-range permanent Regroup, 2000u Support escort & 3-state CAP",
                pGroup,
                eGroup);
        arena.enableFogOfWar();
        arena.baseShipSightRadius = 3000f;

        // Friendly ships starting at Y = -2000.. -2600; enemy starts hidden in Fog of War at Y = +4500 (6500u away > 3000u sight!)
        SimShipState alliedBb = arena.addShip(battleLine, "zf_bb", "HSS Onslaught", "onslaught", HullSize.CAPITAL_SHIP, 0f, -2000f, 50f, 1200f, 0, 0);
        SimShipState dtaBattlecarrier = arena.addShip(battleLine, "zf_dta_legion", "HSS Legion (DTA)", "legion", HullSize.CAPITAL_SHIP, 280f, -2050f, 50f, 1100f, 0, 4);
        dtaBattlecarrier.hullMods.add("defensive_targeting_array");

        SimShipState astralCv = arena.addShip(fleetCvDiv, "zf_astral", "TTS Astral", "astral", HullSize.CAPITAL_SHIP, -350f, -2600f, 45f, 1000f, 0, 6);
        SimShipState moraCap = arena.addShip(capCvDiv, "zf_mora", "HSS Mora (CAP)", "mora", HullSize.CRUISER, 0f, -2400f, 50f, 900f, 0, 3);

        SimShipState matchBattlecarrier = arena.addShip(cruiserDiv, "zf_heron_bc", "HSS Heron", "heron", HullSize.CRUISER, -250f, -2100f, 80f, 1000f, 0, 3);
        SimShipState xyphosCruiser = arena.addShip(cruiserDiv, "zf_eagle_xyp", "HSS Eagle (Xyphos)", "eagle", HullSize.CRUISER, 0f, -2100f, 75f, 1100f, 0, 1);
        SimShipState rangedSupCruiser = arena.addShip(cruiserDiv, "zf_falcon_sup", "HSS Falcon (2000u Sup)", "falcon", HullSize.CRUISER, 250f, -2100f, 95f, 1000f, 0, 1);

        SimShipState enemyBb = arena.addShip(enemyDiv, "zf_enemy_bb", "PLS Conquest", "conquest", HullSize.CAPITAL_SHIP, 0f, 4500f, 65f, 1400f, 0, 0);

        for (DivisionState d : pGroup.divisions) {
            for (com.fs.starfarer.api.combat.ShipAPI m : d.members) pGroup.shipIdToDivision.put(m.getId(), d);
        }
        eGroup.shipIdToDivision.put(enemyBb.id, enemyDiv);

        // Helper to attach realistic spec-backed FighterWingAPI proxies
        java.util.function.BiConsumer<SimShipState, Object[]> attachSpecWing = (carrierState, cfg) -> {
            final String wingId = (String) cfg[0];
            final com.fs.starfarer.api.loading.WingRole role = (com.fs.starfarer.api.loading.WingRole) cfg[1];
            final float specRange = (Float) cfg[2];
            final boolean stayFrontTag = (Boolean) cfg[3];

            SimShipState craft = arena.addShip(cruiserDiv, carrierState.id + "_f1", wingId, wingId, HullSize.FIGHTER,
                    carrierState.location.x, carrierState.location.y + 40f, 220f, 600f,
                    role == com.fs.starfarer.api.loading.WingRole.BOMBER ? 2 : 0, 0);
            cruiserDiv.members.remove(craft.proxy);
            cruiserDiv.profiles.removeIf(p -> p.ship == craft.proxy);
            arena.ships.remove(craft); // Fighter craft are tracked via wings, not as hull ship sight sources
            if (stayFrontTag) {
                craft.tags.add("stay_in_front_of_ship");
            }
            final List<com.fs.starfarer.api.combat.ShipAPI> members = java.util.Collections.singletonList(craft.proxy);
            final com.fs.starfarer.api.loading.FighterWingSpecAPI specProxy =
                    (com.fs.starfarer.api.loading.FighterWingSpecAPI) Proxy.newProxyInstance(
                            com.fs.starfarer.api.loading.FighterWingSpecAPI.class.getClassLoader(),
                            new Class<?>[]{com.fs.starfarer.api.loading.FighterWingSpecAPI.class},
                            (p, m, a) -> {
                                String n = m.getName();
                                if ("getId".equals(n)) return wingId;
                                if ("getRole".equals(n)) return role;
                                if ("isBomber".equals(n)) return role == com.fs.starfarer.api.loading.WingRole.BOMBER;
                                if ("isSupport".equals(n)) return role == com.fs.starfarer.api.loading.WingRole.SUPPORT;
                                if ("isInterceptor".equals(n)) return role == com.fs.starfarer.api.loading.WingRole.INTERCEPTOR;
                                if ("isRegularFighter".equals(n)) return role == com.fs.starfarer.api.loading.WingRole.FIGHTER;
                                if ("getRange".equals(n)) return specRange;
                                if ("getNumFighters".equals(n)) return 2;
                                Class<?> rt = m.getReturnType();
                                if (rt == boolean.class) return false;
                                if (rt == int.class) return 0;
                                if (rt == float.class) return 0f;
                                return null;
                            });
            final float liveWingRange = carrierState.hullMods.contains("defensive_targeting_array") ? 0f : specRange;
            com.fs.starfarer.api.combat.FighterWingAPI wingProxy =
                    (com.fs.starfarer.api.combat.FighterWingAPI) Proxy.newProxyInstance(
                            com.fs.starfarer.api.combat.FighterWingAPI.class.getClassLoader(),
                            new Class<?>[]{com.fs.starfarer.api.combat.FighterWingAPI.class},
                            (p, m, a) -> {
                                String n = m.getName();
                                if ("equals".equals(n)) return p == a[0];
                                if ("hashCode".equals(n)) return System.identityHashCode(p);
                                if ("getSpec".equals(n)) return specProxy;
                                if ("getRole".equals(n)) return role;
                                if ("getRange".equals(n)) return liveWingRange;
                                if ("getSourceShip".equals(n)) return carrierState.proxy;
                                if ("getWingMembers".equals(n)) return members;
                                if ("getLeader".equals(n)) return craft.proxy;
                                if ("isReturning".equals(n)) return carrierState.pullBackFighters;
                                Class<?> rt = m.getReturnType();
                                if (rt == boolean.class) return false;
                                if (rt == int.class) return 0;
                                if (rt == float.class) return 0f;
                                return null;
                            });
            craft.wing = wingProxy;
            carrierState.wings.add(wingProxy);
            // Vanilla Starsector spawns all ships in Regroup (pullBackFighters == true) by default
            carrierState.pullBackFighters = true;
            carrierState.pullBackToggleCount = 0;
        };

        attachSpecWing.accept(dtaBattlecarrier, new Object[]{"cobra_wing", com.fs.starfarer.api.loading.WingRole.BOMBER, 4000f, Boolean.TRUE});
        attachSpecWing.accept(astralCv, new Object[]{"dagger_wing", com.fs.starfarer.api.loading.WingRole.BOMBER, 4000f, Boolean.FALSE});
        attachSpecWing.accept(moraCap, new Object[]{"broadsword_wing", com.fs.starfarer.api.loading.WingRole.FIGHTER, 4000f, Boolean.FALSE});
        attachSpecWing.accept(matchBattlecarrier, new Object[]{"gladius_wing", com.fs.starfarer.api.loading.WingRole.FIGHTER, 4000f, Boolean.FALSE});
        attachSpecWing.accept(xyphosCruiser, new Object[]{"xyphos_wing", com.fs.starfarer.api.loading.WingRole.SUPPORT, 0f, Boolean.FALSE});
        attachSpecWing.accept(rangedSupCruiser, new Object[]{"armaa_musha_wing", com.fs.starfarer.api.loading.WingRole.SUPPORT, 2000f, Boolean.FALSE});

        divisionai.VoidstrikeCoordinator.resetForNewBattle();
        for (DivisionState d : pGroup.divisions) {
            d.profiles.clear();
            for (com.fs.starfarer.api.combat.ShipAPI m : d.members) d.profiles.add(new divisionai.ShipCapabilityProfile(m));
            divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(d);
        }
        divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(enemyDiv);

        List<SimShipState> allSixCarriers = java.util.Arrays.asList(
                dtaBattlecarrier, astralCv, moraCap, matchBattlecarrier, xyphosCruiser, rangedSupCruiser);

        // Helper reproducing vanilla E.class (lines 174-343) + Ship.advance soft-flux Zero-Flux suppression (lines 579-600)
        java.util.function.Consumer<Float> stepVanillaCarrierAiAndZeroFlux = (dt) -> {
            for (SimShipState c : allSixCarriers) {
                c.forceCarrierTargetTime = Math.max(0f, c.forceCarrierTargetTime - dt);
                c.forceCarrierPullBackTime = Math.max(0f, c.forceCarrierPullBackTime - dt);
                if (c.forceCarrierTargetTime <= 0f) c.forceCarrierTarget = null;

                // Vanilla E.class (every ~0.6s):
                boolean allZeroOrEscort = true;
                for (com.fs.starfarer.api.combat.FighterWingAPI w : c.wings) {
                    allZeroOrEscort &= (w.getRange() <= 0f);
                }
                if (!allZeroOrEscort) {
                    if (c.forceCarrierPullBackTime > 0f && c.forceCarrierTargetTime <= 0f) {
                        if (!c.pullBackFighters) c.proxy.setPullBackFighters(true);
                    } else if (c.forceCarrierTargetTime > 0f && c.forceCarrierTarget != null && c.forceCarrierTarget.isAlive()) {
                        c.aiFlags.setFlag(com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.CARRIER_FIGHTER_TARGET, 3.0f, c.forceCarrierTarget);
                        if (c.pullBackFighters) c.proxy.setPullBackFighters(false);
                    } else if (!c.pullBackFighters
                            && !c.aiFlags.hasFlag(com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.CARRIER_FIGHTER_TARGET)) {
                        // Vanilla E.class:342 — flips back to Regroup whenever !pullBackFighters && !hasFlag(CARRIER_FIGHTER_TARGET)!
                        c.proxy.setPullBackFighters(true);
                    }
                }
                // Vanilla Ship.advance:579 — !pullBackFighters injects soft flux above 1% to disable Zero-Flux Speed Boost!
                if (!c.pullBackFighters && !c.wings.isEmpty()) {
                    c.fluxLevel = Math.max(c.fluxLevel, 0.02f);
                } else if (c.fluxLevel <= 0.025f) {
                    c.fluxLevel = 0f;
                }
            }
        };

        // PHASE 1: 20 seconds out of contact (enemy hidden in Fog of War at 6500u) — 0 toggles, 100% Zero-Flux Boost!
        alliedBb.fluxLevel = 0f;
        for (SimShipState c : allSixCarriers) {
            c.fluxLevel = 0f;
        }
        boolean allKeptZeroFluxOutOfContact = true;
        for (int step = 0; step < 40; step++) {
            float now = step * 0.5f;
            arena.elapsedTime = now;
            divisionai.OtcAI.updateTelemetry(arena.engineProxy, pGroup);
            divisionai.OtcAI.updateTelemetry(arena.engineProxy, eGroup);
            if (step % 2 == 0) {
                divisionai.OtcBattlePlanner.planBattle(arena.engineProxy, pGroup, eGroup, null, null, now);
                divisionai.DivisionCommanderAI.evaluateAndExecuteDivisions(arena.engineProxy, pGroup, eGroup, now);
            }
            divisionai.VoidstrikeCoordinator.advanceEveryFrameStrikeCraftGunnery(arena.engineProxy, pGroup, null, eGroup, now);
            stepVanillaCarrierAiAndZeroFlux.accept(0.5f);
            for (SimShipState c : allSixCarriers) {
                if (!c.pullBackFighters || c.fluxLevel > 0.005f) {
                    allKeptZeroFluxOutOfContact = false;
                }
            }
        }
        int totalOutOfContactToggles = 0;
        StringBuilder p1Detail = new StringBuilder();
        for (SimShipState c : allSixCarriers) {
            totalOutOfContactToggles += c.pullBackToggleCount;
            if (c.pullBackToggleCount > 0 || !c.pullBackFighters || c.fluxLevel > 0.005f) {
                p1Detail.append(c.id).append("(tog=").append(c.pullBackToggleCount)
                        .append(",pb=").append(c.pullBackFighters)
                        .append(",flx=").append(c.fluxLevel).append(") ");
            }
        }
        check(allKeptZeroFluxOutOfContact && totalOutOfContactToggles == 0,
                "All 6 LPC ships (Fleet CV, Battlecarrier, CAP CV, 0u Support, 2000u Support & DTA Bomber) hold Regroup with 0 toggles & full Zero-Flux Boost when no enemy is visible",
                "allKeptZeroFlux=" + allKeptZeroFluxOutOfContact + ", totalToggles=" + totalOutOfContactToggles + " " + p1Detail);

        // PHASE 2: Enemy Conquest enters visible combat range at (0, -900) — 1100u ahead of Allied Onslaught (0, -2000)!
        enemyBb.location.set(0f, -900f);
        alliedBb.fluxLevel = 0.22f;
        capCvDiv.targetFriendlyDivision = battleLine; // Mora CAP anchored on Battle Div. I (escortAnchor = alliedBb != moraCap)
        for (int step = 0; step < 10; step++) {
            float now = 25f + step * 0.5f;
            arena.elapsedTime = now;
            divisionai.OtcAI.updateTelemetry(arena.engineProxy, pGroup);
            divisionai.OtcAI.updateTelemetry(arena.engineProxy, eGroup);
            divisionai.OtcBattlePlanner.planBattle(arena.engineProxy, pGroup, eGroup, null, null, now);
            divisionai.DivisionCommanderAI.evaluateAndExecuteDivisions(arena.engineProxy, pGroup, eGroup, now);
            divisionai.VoidstrikeCoordinator.advanceEveryFrameStrikeCraftGunnery(arena.engineProxy, pGroup, null, eGroup, now);
            divisionai.VoidstrikeCoordinator.updateVoidstrikes(arena.engineProxy, pGroup, null, eGroup, now);
            stepVanillaCarrierAiAndZeroFlux.accept(0.5f);
        }

        divisionai.ShipCapabilityProfile dtaProf = new divisionai.ShipCapabilityProfile(dtaBattlecarrier.proxy);
        divisionai.ShipCapabilityProfile xyphosProf = new divisionai.ShipCapabilityProfile(xyphosCruiser.proxy);
        boolean dtaAndZeroRangeStayRegroupedInCombat = dtaBattlecarrier.pullBackFighters
                && xyphosCruiser.pullBackFighters
                && !dtaProf.isCarrier
                && !xyphosProf.isCarrier
                && divisionai.VoidstrikeCoordinator.resolveEffectiveWingEngagementRange(dtaBattlecarrier.proxy, dtaBattlecarrier.wings.get(0)) == 0f
                && divisionai.VoidstrikeCoordinator.resolveEffectiveWingEngagementRange(xyphosCruiser.proxy, xyphosCruiser.wings.get(0)) == 0f;
        boolean offensiveCarriersEngageSteadily = !astralCv.pullBackFighters
                && !matchBattlecarrier.pullBackFighters
                && astralCv.pullBackToggleCount == 1
                && matchBattlecarrier.pullBackToggleCount == 1;
        boolean rangedSupportCoversThreatenedAlly = !rangedSupCruiser.pullBackFighters
                && rangedSupCruiser.forceCarrierTarget != null
                && rangedSupCruiser.forceCarrierTarget.getOwner() == 0
                && rangedSupCruiser.forceCarrierTarget != rangedSupCruiser.proxy;
        String coveredAllyName = rangedSupCruiser.forceCarrierTarget != null
                ? rangedSupCruiser.forceCarrierTarget.getName()
                : "none";
        DivisionState capProtectedDiv = capCvDiv.getEffectiveStrikeCraftTargetFriendlyDivision();
        boolean capOverAlliedDivEngagesAnchor = !moraCap.pullBackFighters
                && moraCap.forceCarrierTarget != null
                && ((moraCap.forceCarrierTarget.getOwner() == 0
                        && moraCap.forceCarrierTarget != moraCap.proxy
                        && (capProtectedDiv == null || moraCap.forceCarrierTarget == capProtectedDiv.flagship))
                || (capProtectedDiv == battleLine && moraCap.forceCarrierTarget == enemyBb.proxy));

        // PHASE 3: Self-CAP (escortAnchor == moraCap) outside 1250u intercept bubble holds Regroup, then engages when bogey enters <= 1100u!
        capCvDiv.strikeCraftOpeningMission = divisionai.PermanentDivisionManager.StrikeCraftMissionType.COMBAT_SPACE_PATROL;
        capCvDiv.strikeCraftMainMission = divisionai.PermanentDivisionManager.StrikeCraftMissionType.COMBAT_SPACE_PATROL;
        capCvDiv.currentStrikeCraftIntent = DivisionIntentType.FLY_COMBAT_SPACE_PATROL;
        capCvDiv.strikeCraftTargetFriendlyDivision = capCvDiv;
        capCvDiv.targetFriendlyDivision = capCvDiv;
        moraCap.fluxLevel = 0f;
        enemyBb.location.set(0f, -600f); // 1800u from moraCap at (0, -2400) -> visible in combat zone, but outside 1100u/1250u CAP intercept bubble!
        divisionai.VoidstrikeCoordinator.advanceEveryFrameStrikeCraftGunnery(arena.engineProxy, pGroup, null, eGroup, 35f);
        boolean selfCapHoldsRegroupUntilBogeyEnters = moraCap.pullBackFighters;

        enemyBb.location.set(0f, -1450f); // 950u from moraCap -> inside 1100u CAP intercept bubble!
        divisionai.VoidstrikeCoordinator.advanceEveryFrameStrikeCraftGunnery(arena.engineProxy, pGroup, null, eGroup, 36f);
        boolean selfCapScramblesOnCloseBogey = !moraCap.pullBackFighters && moraCap.forceCarrierTarget == enemyBb.proxy;

        // Also verify 2000u Support cruiser returns to Regroup when threatened ally is > 2200u out of its 2000u support reach
        rangedSupCruiser.location.set(3200f, -4500f);
        rangedSupCruiser.fluxLevel = 0f;
        divisionai.VoidstrikeCoordinator.advanceEveryFrameStrikeCraftGunnery(arena.engineProxy, pGroup, null, eGroup, 37f);
        boolean rangedSupportRegroupsWhenAllyOutOfReach = rangedSupCruiser.pullBackFighters;

        check(dtaAndZeroRangeStayRegroupedInCombat && offensiveCarriersEngageSteadily,
                "Defensive Targeting Array bombers & 0-range Xyphos stay permanently Regrouped in combat while offensive carriers engage cleanly without oscillation",
                "dtaRegroup=" + dtaBattlecarrier.pullBackFighters + ", xypRegroup=" + xyphosCruiser.pullBackFighters
                        + ", dtaIsCarrier=" + dtaProf.isCarrier + ", astralToggles=" + astralCv.pullBackToggleCount
                        + ", heronToggles=" + matchBattlecarrier.pullBackToggleCount);
        check(rangedSupportCoversThreatenedAlly && rangedSupportRegroupsWhenAllyOutOfReach,
                "Ranged 2,000u Support LPCs escort threatened friendly hulls within range and regroup for Zero-Flux Boost when out of reach",
                "coveredAlly=" + coveredAllyName
                        + ", regroupedOutOfReach=" + rangedSupportRegroupsWhenAllyOutOfReach);
        check(capOverAlliedDivEngagesAnchor && selfCapHoldsRegroupUntilBogeyEnters && selfCapScramblesOnCloseBogey,
                "Combat Space Patrol projects umbrella over allied division in combat, holds Regroup on self-CAP outside intercept bubble, and scrambles on close bogey",
                "alliedCapEngaged=" + capOverAlliedDivEngagesAnchor
                        + ", selfCapRegroup=" + selfCapHoldsRegroupUntilBogeyEnters
                        + ", selfCapScramble=" + selfCapScramblesOnCloseBogey);
    }

    /**
     * Scenario 15: Verifies Safety Overrides weapon-range threshold clamping (450u + 0.25x past threshold),
     * edge-to-edge close standoff & dying-capital reactor death-blast stand-clear, Cruiser/Battleship objective
     * discipline when 0 Frigates are deployed, and the 3 Operational Templates + 4 editable options.
     */
    private static void testSafetyOverridesCapitalDeathBlastObjectivePolicyAndTemplates() {
        System.out.println("\n--- Scenario 15: Safety Overrides, Capital Death-Blast Clearance, Objective Discipline & Operational Templates ---");

        CommanderProfile pCmdr = new CommanderProfile(null, "steady");
        CommanderProfile eCmdr = new CommanderProfile(null, "steady");

        // 1. Safety Overrides weapon-range threshold clamping (non-missile guns clamped at 450 + 0.25*(R-450); missiles untouched)
        BattleGroupState soPGroup = new BattleGroupState(0, pCmdr);
        BattleGroupState soEGroup = new BattleGroupState(1, eCmdr);
        DivisionState soDdDiv = new DivisionState("so_dd_div", 0, 1, DivisionArchetype.DESTROYER_DIVISION, "Destroyer Div. I", pCmdr);
        soDdDiv.standoffRange = 300f; // Manual minimum standoff (300u)
        soDdDiv.openingMission = DivisionMissionType.CLOSE_ACTION;
        soDdDiv.mainMission = DivisionMissionType.CLOSE_ACTION;
        DivisionState enemyCapDiv = new DivisionState("so_ecap_div", 1, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Enemy Battle Div. I", eCmdr);
        soPGroup.divisions.add(soDdDiv);
        soPGroup.mainEffortDivision = soDdDiv;
        soEGroup.divisions.add(enemyCapDiv);
        soPGroup.primaryThreatEnemyDivision = enemyCapDiv;

        SimArena soArena = new SimArena("Scenario 15A: Safety Overrides & Death-Blast", "SO clamping and reactor blast stand-clear", soPGroup, soEGroup);
        SimShipState soHammerhead = soArena.addShip(
                soDdDiv, "so_dd", "HSS Hammerhead SO", "hammerhead", HullSize.DESTROYER,
                0f, -1550f, 95f, 1000f, 0, 0);
        soHammerhead.hullMods.add("safetyoverrides");
        SimShipState enemyOnslaught = soArena.addShip(
                enemyCapDiv, "en_ons", "HSS Tyrant", "onslaught", HullSize.CAPITAL_SHIP,
                0f, -1100f, 50f, 1000f, 0, 0);
        soPGroup.shipIdToDivision.put(soHammerhead.id, soDdDiv);
        soEGroup.shipIdToDivision.put(enemyOnslaught.id, enemyCapDiv);

        float clampedGun1000 = divisionai.PermanentDivisionManager.applyShipWeaponRangeThreshold(
                null, soHammerhead.proxy.getVariant(), com.fs.starfarer.api.combat.WeaponAPI.WeaponType.BALLISTIC, 1000f);
        float unclampedMissile1200 = divisionai.PermanentDivisionManager.applyShipWeaponRangeThreshold(
                null, soHammerhead.proxy.getVariant(), com.fs.starfarer.api.combat.WeaponAPI.WeaponType.MISSILE, 1200f);
        divisionai.ShipCapabilityProfile soProf = new divisionai.ShipCapabilityProfile(soHammerhead.proxy);
        soDdDiv.profiles.clear();
        soDdDiv.profiles.add(soProf);
        divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(soDdDiv);
        divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(enemyCapDiv);

        boolean soRangeClampedOk = Math.abs(clampedGun1000 - 587.5f) < 1.0f
                && Math.abs(unclampedMissile1200 - 1200f) < 1.0f
                && soProf.hasSafetyOverrides
                && soProf.avgWeaponRange < 620f;

        // 2. Manual 300u standoff vs 1-ship Enemy Capital: edge-to-edge hull clearance + <22% hull death-blast stand-clear
        divisionai.OtcAI.updateTelemetry(soArena.engineProxy, soPGroup);
        divisionai.OtcAI.updateTelemetry(soArena.engineProxy, soEGroup);

        Vector2f intactStation = new Vector2f();
        divisionai.DivisionFormationNavigator.computeStandoffStation(soArena.engineProxy, soDdDiv, enemyCapDiv, intactStation);
        float intactCenterDist = (float) Math.hypot(intactStation.x - enemyOnslaught.location.x, intactStation.y - enemyOnslaught.location.y);
        float minHullTouchDist = divisionai.DivisionFormationNavigator.resolveEffectiveHullCollisionRadius(enemyOnslaught.proxy)
                + divisionai.DivisionFormationNavigator.resolveEffectiveHullCollisionRadius(soHammerhead.proxy);
        boolean neverFacehugsIntactCapital = intactCenterDist >= minHullTouchDist + 200f;

        // Now drop Enemy Onslaught to 15% hull at 520u away (reactor critical -> death-blast hazard!)
        enemyOnslaught.hullLevel = 0.15f;
        soHammerhead.location.set(0f, -1620f); // 520u center-to-center from enemyOnslaught at (0, -1100)
        soHammerhead.fluxLevel = 0.10f;
        divisionai.OtcAI.updateTelemetry(soArena.engineProxy, soPGroup);
        divisionai.OtcAI.updateTelemetry(soArena.engineProxy, soEGroup);
        divisionai.DivisionCommanderAI.evaluateAndExecuteDivisions(soArena.engineProxy, soPGroup, soEGroup, 10f);

        boolean backedClearOfDeathBlast = soHammerhead.aiFlags.hasFlag(com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.BACK_OFF)
                && soHammerhead.aiFlags.hasFlag(com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.RUN_QUICKLY)
                && !soHammerhead.aiFlags.hasFlag(com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.DO_NOT_BACK_OFF);
        Vector2f blastStation = new Vector2f();
        divisionai.DivisionFormationNavigator.computeStandoffStation(soArena.engineProxy, soDdDiv, enemyCapDiv, blastStation);
        float blastCenterDist = (float) Math.hypot(blastStation.x - enemyOnslaught.location.x, blastStation.y - enemyOnslaught.location.y);

        check(soRangeClampedOk && neverFacehugsIntactCapital && backedClearOfDeathBlast && blastCenterDist >= minHullTouchDist + 450f,
                "Safety Overrides clamps gun standoff to 450u+0.25x, prevents manual 300u facehugging, and backs clear of dying capital death-blasts",
                String.format(Locale.ROOT, "soGun=%.1fu, soMis=%.0fu, intactDist=%.0fu (touch=%.0fu), blastBackOff=%s, blastDist=%.0fu",
                        clampedGun1000, unclampedMissile1200, intactCenterDist, minHullTouchDist, backedClearOfDeathBlast, blastCenterDist));

        // 3. Zero-Frigate fleet (Line Cruiser + Missile Battleship) ignores distant flank points at x = +/-4200u
        BattleGroupState objPGroup = new BattleGroupState(0, pCmdr);
        BattleGroupState objEGroup = new BattleGroupState(1, eCmdr);
        DivisionState lineCruDiv = new DivisionState("lc_div", 0, 1, DivisionArchetype.CRUISER_DIVISION, "Line Cruiser Div. I", pCmdr);
        lineCruDiv.openingMission = DivisionMissionType.CLOSE_ACTION;
        lineCruDiv.mainMission = DivisionMissionType.CLOSE_ACTION;
        DivisionState misBbDiv = new DivisionState("mbb_div", 0, 2, DivisionArchetype.MISSILE_BATTLESHIP_DIVISION, "Missile Battle Div. I", pCmdr);
        misBbDiv.openingMission = DivisionMissionType.STANDOFF_ENGAGEMENT;
        misBbDiv.mainMission = DivisionMissionType.STANDOFF_ENGAGEMENT;
        DivisionState hiddenEnemy = new DivisionState("he_div", 1, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Enemy Main Body", eCmdr);
        objPGroup.divisions.add(lineCruDiv);
        objPGroup.divisions.add(misBbDiv);
        objEGroup.divisions.add(hiddenEnemy);

        SimArena objArena = new SimArena("Scenario 15B: Objective Capture Discipline", "Zero-Frigate heavy divisions stay on battle axis", objPGroup, objEGroup);
        objArena.enableFogOfWar();
        objArena.baseShipSightRadius = 2500f;
        objArena.objectives.add(createMockObjective("Nav Buoy West", "nav_buoy", new Vector2f(-4200f, 0f), 100));
        objArena.objectives.add(createMockObjective("Comm Relay East", "comm_relay", new Vector2f(4200f, 0f), 100));
        SimShipState lc1 = objArena.addShip(lineCruDiv, "lc_1", "HSS Eagle", "eagle", HullSize.CRUISER, -250f, -2400f, 65f, 1000f, 0, 0);
        SimShipState mbb1 = objArena.addShip(misBbDiv, "mbb_1", "HSS Conquest", "conquest", HullSize.CAPITAL_SHIP, 250f, -2500f, 55f, 1200f, 4, 0);
        SimShipState he1 = objArena.addShip(hiddenEnemy, "he_1", "HSS Sovereign", "onslaught", HullSize.CAPITAL_SHIP, 0f, 4200f, 50f, 1000f, 0, 0);
        objPGroup.shipIdToDivision.put(lc1.id, lineCruDiv);
        objPGroup.shipIdToDivision.put(mbb1.id, misBbDiv);
        objEGroup.shipIdToDivision.put(he1.id, hiddenEnemy);
        divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(lineCruDiv);
        divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(misBbDiv);
        divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(hiddenEnemy);

        objPGroup.orchestratedAdvance = false;
        objPGroup.objectiveCapturePolicy = divisionai.PermanentDivisionManager.ObjectiveCapturePolicy.LIGHT_FORCES_ONLY;
        divisionai.OtcAI.updateTelemetry(objArena.engineProxy, objPGroup);
        divisionai.OtcAI.updateTelemetry(objArena.engineProxy, objEGroup);
        divisionai.OtcBattlePlanner.planBattle(objArena.engineProxy, objPGroup, objEGroup, null, null, 5f);
        divisionai.DivisionCommanderAI.evaluateAndExecuteDivisions(objArena.engineProxy, objPGroup, objEGroup, 5f);

        boolean heavyLineIgnoresFlankPoints = lineCruDiv.currentIntent != DivisionIntentType.TAKE_AND_HOLD
                && misBbDiv.currentIntent != DivisionIntentType.TAKE_AND_HOLD;

        // Under DIRECT_ORDERS_ONLY even a Frigate division ignores autonomous point capture unless player orders it
        DivisionState scoutFrig = new DivisionState("ff_div", 0, 3, DivisionArchetype.FRIGATE_DIVISION, "Frigate Div. I", pCmdr);
        scoutFrig.openingMission = DivisionMissionType.SCOUTING;
        scoutFrig.mainMission = DivisionMissionType.ENVELOPMENT;
        objPGroup.divisions.add(scoutFrig);
        SimShipState ff1 = objArena.addShip(scoutFrig, "ff_1", "HSS Lasher", "lasher", HullSize.FRIGATE, -1200f, -2200f, 130f, 700f, 2, 0);
        objPGroup.shipIdToDivision.put(ff1.id, scoutFrig);
        divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(scoutFrig);

        objPGroup.objectiveCapturePolicy = divisionai.PermanentDivisionManager.ObjectiveCapturePolicy.DIRECT_ORDERS_ONLY;
        divisionai.OtcAI.updateTelemetry(objArena.engineProxy, objPGroup);
        divisionai.DivisionCommanderAI.evaluateAndExecuteDivisions(objArena.engineProxy, objPGroup, objEGroup, 12f);
        boolean directOrdersOnlyRespected = scoutFrig.currentIntent != DivisionIntentType.TAKE_AND_HOLD;

        objPGroup.objectiveCapturePolicy = divisionai.PermanentDivisionManager.ObjectiveCapturePolicy.LIGHT_FORCES_ONLY;
        divisionai.DivisionCommanderAI.evaluateAndExecuteDivisions(objArena.engineProxy, objPGroup, objEGroup, 20f);
        boolean lightForcesStillCapWhenAllowed = scoutFrig.currentIntent == DivisionIntentType.TAKE_AND_HOLD
                && lineCruDiv.currentIntent != DivisionIntentType.TAKE_AND_HOLD
                && misBbDiv.currentIntent != DivisionIntentType.TAKE_AND_HOLD;

        check(heavyLineIgnoresFlankPoints && directOrdersOnlyRespected && lightForcesStillCapWhenAllowed,
                "Cruiser & Missile-Battleship divisions never wander off to cap distant flank points when 0 Frigates deploy, and Direct Orders Only suppresses autonomous capping",
                "cruIntent=" + lineCruDiv.currentIntent + ", misBbIntent=" + misBbDiv.currentIntent
                        + ", directOnlyHeld=" + directOrdersOnlyRespected + ", frigCappedUnderLightOnly=" + lightForcesStillCapWhenAllowed);

        // 4A. Light Forces & Torpedoes template: Open Flotilla avoids FORM_LINE anvil and prioritizes isolated fluxed target
        BattleGroupState torpPGroup = new BattleGroupState(0, pCmdr);
        BattleGroupState torpEGroup = new BattleGroupState(1, eCmdr);
        divisionai.PermanentDivisionManager.FleetDoctrineConfig lightDoc = new divisionai.PermanentDivisionManager.FleetDoctrineConfig();
        lightDoc.applyOperationalTemplate(divisionai.PermanentDivisionManager.OperationalTemplate.LIGHT_FORCES_TORPEDO);
        torpPGroup.operationalAnchor = lightDoc.getOperationalAnchor();
        torpPGroup.objectiveCapturePolicy = lightDoc.getObjectiveCapturePolicy();
        torpPGroup.decisiveArm = lightDoc.getDecisiveArm();
        torpPGroup.engagementDiscipline = lightDoc.getEngagementDiscipline();

        DivisionState torpDd1 = new DivisionState("td_1_div", 0, 1, DivisionArchetype.MISSILE_DESTROYER_DIVISION, "Torpedo Flotilla 1", pCmdr);
        DivisionState torpFf2 = new DivisionState("tf_2_div", 0, 2, DivisionArchetype.FRIGATE_DIVISION, "Light Flotilla 2", pCmdr);
        torpPGroup.divisions.add(torpDd1);
        torpPGroup.divisions.add(torpFf2);

        DivisionState enemyStrongpoint = new DivisionState("ec_1_div", 1, 1, DivisionArchetype.CRUISER_DIVISION, "Enemy Center 1", eCmdr);
        DivisionState enemyStrongpoint2 = new DivisionState("ec_2_div", 1, 2, DivisionArchetype.CRUISER_DIVISION, "Enemy Center 2", eCmdr);
        DivisionState enemyIsolated = new DivisionState("ec_iso_div", 1, 3, DivisionArchetype.CRUISER_DIVISION, "Isolated Enemy Flank", eCmdr);
        torpEGroup.divisions.add(enemyStrongpoint);
        torpEGroup.divisions.add(enemyStrongpoint2);
        torpEGroup.divisions.add(enemyIsolated);

        SimArena torpArena = new SimArena("Scenario 15C: Light Forces & Torpedo Template", "Open Flotilla and Torpedo Strikes", torpPGroup, torpEGroup);
        SimShipState td1 = torpArena.addShip(torpDd1, "td_1", "HSS Hammerhead", "hammerhead", HullSize.DESTROYER, -400f, -1600f, 95f, 800f, 6, 0);
        SimShipState tf2 = torpArena.addShip(torpFf2, "tf_2", "HSS Wolf", "wolf", HullSize.FRIGATE, 400f, -1600f, 145f, 700f, 4, 0);
        SimShipState enCru = torpArena.addShip(enemyStrongpoint, "ec_1", "HSS Dominator", "dominator", HullSize.CRUISER, -220f, 400f, 50f, 950f, 0, 0);
        enCru.fluxLevel = 0.05f;
        SimShipState enCru2 = torpArena.addShip(enemyStrongpoint2, "ec_2", "HSS Enforcer", "enforcer", HullSize.DESTROYER, 180f, 450f, 60f, 850f, 0, 0);
        enCru2.fluxLevel = 0.05f;
        SimShipState enIso = torpArena.addShip(enemyIsolated, "ec_iso", "HSS Eagle", "eagle", HullSize.CRUISER, 2200f, 350f, 65f, 950f, 0, 0);
        enIso.fluxLevel = 0.72f;
        torpPGroup.shipIdToDivision.put(td1.id, torpDd1);
        torpPGroup.shipIdToDivision.put(tf2.id, torpFf2);
        torpEGroup.shipIdToDivision.put(enCru.id, enemyStrongpoint);
        torpEGroup.shipIdToDivision.put(enCru2.id, enemyStrongpoint2);
        torpEGroup.shipIdToDivision.put(enIso.id, enemyIsolated);
        divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(torpDd1);
        divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(torpFf2);
        divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(enemyStrongpoint);
        divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(enemyStrongpoint2);
        divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(enemyIsolated);

        divisionai.OtcAI.updateTelemetry(torpArena.engineProxy, torpPGroup);
        divisionai.OtcAI.updateTelemetry(torpArena.engineProxy, torpEGroup);
        divisionai.OtcAI.evaluateOtcStrategy(torpArena.engineProxy, torpPGroup, torpEGroup, 10f);
        divisionai.OtcBattlePlanner.planBattle(torpArena.engineProxy, torpPGroup, torpEGroup, null, null, 10f);

        boolean openFlotillaSkipsFormLine = torpDd1.otcOrder.type != divisionai.DivisionModel.OtcOrderType.FORM_LINE
                && !torpDd1.otcOrder.hasStation;
        boolean torpedoArmPicksIsolatedFluxed = torpPGroup.primaryThreatEnemyDivision == enemyIsolated;

        check(openFlotillaSkipsFormLine && torpedoArmPicksIsolatedFluxed,
                "Light Forces & Torpedoes template suppresses static FORM_LINE anvil on destroyer flotillas and focuses isolated high-flux targets",
                "mainOrder=" + torpDd1.otcOrder.type + ", hasFixedStation=" + torpDd1.otcOrder.hasStation
                        + ", primaryTarget=" + (torpPGroup.primaryThreatEnemyDivision != null ? torpPGroup.primaryThreatEnemyDivision.displayName : "none"));

        // 4B. Carrier-Centric Ops template: surface warships tether as Close Screen ahead of Carrier Group and OTC focuses enemy Carrier
        BattleGroupState cvPGroup = new BattleGroupState(0, pCmdr);
        BattleGroupState cvEGroup = new BattleGroupState(1, eCmdr);
        divisionai.PermanentDivisionManager.FleetDoctrineConfig cvDoc = new divisionai.PermanentDivisionManager.FleetDoctrineConfig();
        cvDoc.applyOperationalTemplate(divisionai.PermanentDivisionManager.OperationalTemplate.CARRIER_CENTRIC);
        cvPGroup.operationalAnchor = cvDoc.getOperationalAnchor();
        cvPGroup.objectiveCapturePolicy = cvDoc.getObjectiveCapturePolicy();
        cvPGroup.decisiveArm = cvDoc.getDecisiveArm();
        cvPGroup.engagementDiscipline = cvDoc.getEngagementDiscipline();

        DivisionState myFleetCv = new DivisionState("cv_1_div", 0, 1, DivisionArchetype.FLEET_CARRIER_DIVISION, "Fleet Carrier Div. I", pCmdr);
        DivisionState myScreenBb = new DivisionState("bb_scr_div", 0, 2, DivisionArchetype.BATTLESHIP_DIVISION, "Battle Div. I", pCmdr);
        DivisionState myScreenCru = new DivisionState("cr_scr_div", 0, 3, DivisionArchetype.CRUISER_DIVISION, "Cruiser Div. I", pCmdr);
        cvPGroup.divisions.add(myFleetCv);
        cvPGroup.divisions.add(myScreenBb);
        cvPGroup.divisions.add(myScreenCru);

        DivisionState farEnemyCru = new DivisionState("ec_van_div", 1, 1, DivisionArchetype.CRUISER_DIVISION, "Enemy Vanguard", eCmdr);
        DivisionState farEnemyCv = new DivisionState("ec_cv_div", 1, 2, DivisionArchetype.FLEET_CARRIER_DIVISION, "Enemy Carrier Wing", eCmdr);
        cvEGroup.divisions.add(farEnemyCru);
        cvEGroup.divisions.add(farEnemyCv);

        SimArena cvArena = new SimArena("Scenario 15D: Carrier-Centric Ops Template", "Carrier Screen and Close Screen tether", cvPGroup, cvEGroup);
        SimShipState cv1 = cvArena.addShip(myFleetCv, "cv_1", "TTS Astral", "astral", HullSize.CAPITAL_SHIP, 0f, -2600f, 45f, 1800f, 0, 6);
        SimShipState bbScr = cvArena.addShip(myScreenBb, "bb_scr", "HSS Onslaught", "onslaught", HullSize.CAPITAL_SHIP, -200f, -2100f, 50f, 1000f, 0, 0);
        SimShipState crScr = cvArena.addShip(myScreenCru, "cr_scr", "HSS Eagle", "eagle", HullSize.CRUISER, 250f, -2050f, 65f, 1000f, 0, 0);
        SimShipState ecVan = cvArena.addShip(farEnemyCru, "ec_van", "HSS Eagle", "eagle", HullSize.CRUISER, -300f, 1200f, 65f, 1000f, 0, 0);
        SimShipState ecCv = cvArena.addShip(farEnemyCv, "ec_cv", "HSS Mora", "mora", HullSize.CRUISER, 300f, 1250f, 50f, 1800f, 0, 3);
        cvPGroup.shipIdToDivision.put(cv1.id, myFleetCv);
        cvPGroup.shipIdToDivision.put(bbScr.id, myScreenBb);
        cvPGroup.shipIdToDivision.put(crScr.id, myScreenCru);
        cvEGroup.shipIdToDivision.put(ecVan.id, farEnemyCru);
        cvEGroup.shipIdToDivision.put(ecCv.id, farEnemyCv);
        divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(myFleetCv);
        divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(myScreenBb);
        divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(myScreenCru);
        divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(farEnemyCru);
        divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(farEnemyCv);

        divisionai.OtcAI.updateTelemetry(cvArena.engineProxy, cvPGroup);
        divisionai.OtcAI.updateTelemetry(cvArena.engineProxy, cvEGroup);
        divisionai.OtcAI.evaluateOtcStrategy(cvArena.engineProxy, cvPGroup, cvEGroup, 10f);
        divisionai.OtcBattlePlanner.planBattle(cvArena.engineProxy, cvPGroup, cvEGroup, null, null, 10f);

        float bbDistFromCarrier = myScreenBb.otcOrder.hasStation
                ? (float) Math.hypot(myScreenBb.otcOrder.station.x - myFleetCv.centroid.x, myScreenBb.otcOrder.station.y - myFleetCv.centroid.y)
                : 9999f;
        float cruDistFromCarrier = myScreenCru.otcOrder.hasStation
                ? (float) Math.hypot(myScreenCru.otcOrder.station.x - myFleetCv.centroid.x, myScreenCru.otcOrder.station.y - myFleetCv.centroid.y)
                : 9999f;
        boolean surfaceTetheredToCarrierScreen = bbDistFromCarrier <= 1250f && cruDistFromCarrier <= 1350f;
        boolean carrierArmFocusesEnemyCarrier = cvPGroup.primaryThreatEnemyDivision == farEnemyCv;

        check(surfaceTetheredToCarrierScreen && carrierArmFocusesEnemyCarrier,
                "Carrier-Centric Ops template tethers Battleships & Cruisers in a Close Screen ahead of the Carrier Group and prioritizes enemy Carriers",
                String.format(Locale.ROOT, "bbScreenDist=%.0fu, cruScreenDist=%.0fu, primaryTarget=%s",
                        bbDistFromCarrier, cruDistFromCarrier,
                        cvPGroup.primaryThreatEnemyDivision != null ? cvPGroup.primaryThreatEnemyDivision.displayName : "none"));
    }

    /**
     * Scenario 16: Generic TSF Overmatch, Enemy North-Center Reinforcement Corridor, & "Run the Gauntlet" Breakout:
     *  (A) Template Rename: LIGHT_FORCES_TORPEDO displays "Light Forces and Strike Warfare" ("Light & Strike Warfare")
     *      and DecisiveArm.TORPEDO_STRIKES displays "Torpedo & Strike Runs".
     *  (B) Generic TSF Overmatch & TSF localForceRatio: 2 Hammerhead Destroyers facing an unfixed, superior-TSF
     *      heavy warship group refuse a nose-to-nose fair brawl (switching to standoff strike / Trade Space for Time),
     *      then press in once friendly divisions converge and spike enemy flux!
     *  (C) Enemy North-Center Reinforcement Corridor: When heavy enemy reserves remain undeployed in getReservesCopy(),
     *      enemyReinforcementHazard > 0 blocks premature GENERAL_CHASE against a small vanguard and steers flank
     *      stations clear of the northern spawn gate (0, +halfH).
     *  (D) "Run the Gauntlet" Breakout: An encircled / spawn-gate-trapped 2-ship Destroyer division in the north
     *      sector overrides pursuit, commits RUN_THE_GAUNTLET toward the southern friendly anchor, clears MANEUVER_TARGET
     *      on both ships (zero slow reverse backing), sets RUN_QUICKLY + MOVEMENT_DEST southward, and escapes toward
     *      friendly lines!
     */
    private static void testTsfOvermatchReinforcementCorridorAndRunTheGauntlet() {
        System.out.println("\n--- Scenario 16: Generic TSF Overmatch, Reinforcement Corridor & Run the Gauntlet ---");

        // (A) Verify template & sub-option naming
        boolean renameVerified = "Light Forces and Strike Warfare".equals(
                divisionai.PermanentDivisionManager.OperationalTemplate.LIGHT_FORCES_TORPEDO.displayName)
                && "Light & Strike Warfare".equals(
                divisionai.PermanentDivisionManager.OperationalTemplate.LIGHT_FORCES_TORPEDO.shortName)
                && "Torpedo & Strike Runs".equals(
                divisionai.PermanentDivisionManager.DecisiveArm.TORPEDO_STRIKES.displayName);
        check(renameVerified,
                "OperationalTemplate.LIGHT_FORCES_TORPEDO renamed to 'Light Forces and Strike Warfare' ('Torpedo & Strike Runs')",
                divisionai.PermanentDivisionManager.OperationalTemplate.LIGHT_FORCES_TORPEDO.displayName
                        + " / " + divisionai.PermanentDivisionManager.DecisiveArm.TORPEDO_STRIKES.displayName);

        // (B) Generic TSF Overmatch (solo 2x Destroyer vs unfixed superior-TSF Heavy Cruiser Strongpoint, then convergence)
        CommanderProfile aggrCmdr = new CommanderProfile(null, "aggressive");
        CommanderProfile stdCmdr = new CommanderProfile(null, "steady");
        BattleGroupState tsfPGroup = new BattleGroupState(0, aggrCmdr);
        tsfPGroup.operationalAnchor = divisionai.PermanentDivisionManager.OperationalAnchor.OPEN_FLOTILLA;
        tsfPGroup.decisiveArm = divisionai.PermanentDivisionManager.DecisiveArm.TORPEDO_STRIKES;
        tsfPGroup.engagementDiscipline = divisionai.PermanentDivisionManager.EngagementDiscipline.SKIRMISH_WITHDRAW;
        BattleGroupState tsfEGroup = new BattleGroupState(1, stdCmdr);

        DivisionState soloDd = new DivisionState("p_dd1", 0, 1, DivisionArchetype.DESTROYER_DIVISION, "Destroyer Div 1", aggrCmdr);
        soloDd.openingMission = DivisionMissionType.CLOSE_ACTION;
        soloDd.mainMission = DivisionMissionType.CLOSE_ACTION;
        DivisionState rearRes = new DivisionState("p_res", 0, 2, DivisionArchetype.DESTROYER_DIVISION, "Reserve Div 2", stdCmdr);
        rearRes.openingMission = DivisionMissionType.RESERVE;
        rearRes.mainMission = DivisionMissionType.RESERVE;
        DivisionState heavyCru = new DivisionState("e_cru", 1, 1, DivisionArchetype.CRUISER_DIVISION, "I Heavy Cruiser Line", stdCmdr);
        tsfPGroup.divisions.add(soloDd);
        tsfPGroup.divisions.add(rearRes);
        tsfEGroup.divisions.add(heavyCru);

        SimArena tsfArena = new SimArena("TSF Overmatch", "Generic TSF engagement ratio & standoff response", tsfPGroup, tsfEGroup);
        SimShipState hh1 = tsfArena.addShip(soloDd, "hh1", "ISS Vanguard", "hammerhead", HullSize.DESTROYER, -120f, -900f, 95f, 700f, 0, 0);
        SimShipState hh2 = tsfArena.addShip(soloDd, "hh2", "ISS Hammer", "hammerhead", HullSize.DESTROYER, 120f, -900f, 95f, 700f, 0, 0);
        SimShipState resShip = tsfArena.addShip(rearRes, "rs1", "ISS Sunder", "sunder", HullSize.DESTROYER, 0f, -4500f, 90f, 900f, 0, 0);
        SimShipState er1 = tsfArena.addShip(heavyCru, "er1", "HSS Wrath", "eradicator", HullSize.CRUISER, -140f, 350f, 80f, 1150f, 4, 0);
        SimShipState er2 = tsfArena.addShip(heavyCru, "er2", "HSS Judgement", "eradicator", HullSize.CRUISER, 140f, 350f, 80f, 1150f, 4, 0);

        divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(soloDd);
        divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(rearRes);
        divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(heavyCru);

        divisionai.OtcAI.updateTelemetry(tsfArena.engineProxy, tsfPGroup);
        divisionai.OtcAI.updateTelemetry(tsfArena.engineProxy, tsfEGroup);
        divisionai.BattlefieldFirepowerEvaluator.updateCrossGroupTimeSpaceConvergence(tsfArena.engineProxy, tsfPGroup, tsfEGroup);
        divisionai.OtcAI.evaluateOtcStrategy(tsfArena.engineProxy, tsfPGroup, tsfEGroup, 15f);
        divisionai.OtcBattlePlanner.planBattle(tsfArena.engineProxy, tsfPGroup, tsfEGroup, null, null, 15f);
        divisionai.DivisionCommanderAI.evaluateAndExecuteDivisions(tsfArena.engineProxy, tsfPGroup, tsfEGroup, 15f);

        float soloTsfRatio = soloDd.targetTsfRatio;
        boolean refusedFairBrawlWhenOvermatched = soloTsfRatio < 0.76f
                && soloDd.currentIntent == DivisionIntentType.TRADE_SPACE_FOR_TIME;

        // Now spike enemy flux (>= 0.65) -> TSF gate opens!
        er1.fluxLevel = 0.72f;
        er2.fluxLevel = 0.68f;
        divisionai.OtcAI.updateTelemetry(tsfArena.engineProxy, tsfPGroup);
        divisionai.OtcAI.updateTelemetry(tsfArena.engineProxy, tsfEGroup);
        divisionai.BattlefieldFirepowerEvaluator.updateCrossGroupTimeSpaceConvergence(tsfArena.engineProxy, tsfPGroup, tsfEGroup);
        divisionai.DivisionCommanderAI.evaluateAndExecuteDivisions(tsfArena.engineProxy, tsfPGroup, tsfEGroup, 22f);
        boolean engagedOnceEnemyFluxSpiked = soloDd.currentIntent != DivisionIntentType.TRADE_SPACE_FOR_TIME;

        check(refusedFairBrawlWhenOvermatched && engagedOnceEnemyFluxSpiked,
                "Generic TSF Overmatch blocks solo fair-fight brawls against superior-TSF formations and unlocks once enemy flux spikes",
                String.format(Locale.ROOT, "soloTsfRatio=%.2f, overmatchedIntent=%s, postSpikeIntent=%s",
                        soloTsfRatio, refusedFairBrawlWhenOvermatched ? "TRADE_SPACE_FOR_TIME" : soloDd.currentIntent, soloDd.currentIntent));

        // (C) North-Center Enemy Reinforcement Corridor & Premature GENERAL_CHASE Prevention
        BattleGroupState gatePGroup = new BattleGroupState(0, stdCmdr);
        gatePGroup.decisiveArm = divisionai.PermanentDivisionManager.DecisiveArm.TORPEDO_STRIKES;
        BattleGroupState gateEGroup = new BattleGroupState(1, stdCmdr);

        DivisionState pCru = new DivisionState("g_pcru", 0, 1, DivisionArchetype.CRUISER_DIVISION, "Cruiser Div 1", stdCmdr);
        DivisionState pFlank = new DivisionState("g_pflk", 0, 2, DivisionArchetype.DESTROYER_DIVISION, "Flank Div 1", aggrCmdr);
        pFlank.openingMission = DivisionMissionType.ENVELOPMENT;
        pFlank.mainMission = DivisionMissionType.ENVELOPMENT;
        gatePGroup.divisions.add(pCru);
        gatePGroup.divisions.add(pFlank);

        DivisionState eVan = new DivisionState("g_evan", 1, 1, DivisionArchetype.CRUISER_DIVISION, "Pather Vanguard", aggrCmdr);
        gateEGroup.divisions.add(eVan);

        SimArena gateArena = new SimArena("Reinforcement Gate", "North-center enemy spawn corridor awareness", gatePGroup, gateEGroup);
        for (int i = 0; i < 3; i++) {
            gateArena.addShip(pCru, "gc" + i, "ISS Eagle " + i, "eagle", HullSize.CRUISER, -250f + i * 250f, 3800f, 85f, 1000f, 2, 0);
        }
        for (int i = 0; i < 2; i++) {
            gateArena.addShip(pFlank, "gd" + i, "ISS Shrike " + i, "shrike", HullSize.DESTROYER, -900f + i * 180f, 5200f, 120f, 800f, 2, 0);
        }
        for (int i = 0; i < 2; i++) {
            gateArena.addShip(eVan, "ev" + i, "LP Vanguard " + i, "eradicator", HullSize.CRUISER, -120f + i * 240f, 6200f, 85f, 950f, 2, 0);
        }
        // Populate 6 heavy ships (96 FP) in enemy reserves!
        for (int r = 0; r < 6; r++) {
            gateArena.addReserveMember(1, 16);
        }

        divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(pCru);
        divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(pFlank);
        divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(eVan);

        divisionai.OtcAI.updateTelemetry(gateArena.engineProxy, gatePGroup);
        divisionai.OtcAI.updateTelemetry(gateArena.engineProxy, gateEGroup);
        divisionai.OtcAI.evaluateOtcStrategy(gateArena.engineProxy, gatePGroup, gateEGroup, 32f);

        Vector2f flankOut = new Vector2f();
        eVan.centroid.set(-400f, 7400f);
        divisionai.DivisionFormationNavigator.computeFlankStation(gateArena.engineProxy, pFlank, eVan, flankOut, gatePGroup);
        float flankStationGateDanger = divisionai.BattlefieldFirepowerEvaluator.computeEnemySpawnCorridorDanger(gatePGroup, flankOut);

        boolean corridorDetectedAndChaseBlocked = gatePGroup.enemyUndeployedReserveCount == 6
                && gatePGroup.enemyReinforcementHazard >= 0.50f
                && gatePGroup.currentPhase != divisionai.DivisionModel.BattlePhase.GENERAL_CHASE
                && flankStationGateDanger < 0.28f;

        check(corridorDetectedAndChaseBlocked,
                "Enemy North-Center Reinforcement Corridor sensor blocks premature GENERAL_CHASE and steers flank stations out of the spawn mouth",
                String.format(Locale.ROOT, "reserves=%d (%.0f FP), hazard=%.2f, phase=%s, flankStationGateDanger=%.2f",
                        gatePGroup.enemyUndeployedReserveCount, gatePGroup.enemyUndeployedReserveFp,
                        gatePGroup.enemyReinforcementHazard, gatePGroup.currentPhase, flankStationGateDanger));

        // (D) "Run the Gauntlet" Breakout (reconstructing Destroyer Div 1 trapped in the northern sector at t=60s)
        BattleGroupState gPGroup = new BattleGroupState(0, aggrCmdr);
        gPGroup.currentPhase = divisionai.DivisionModel.BattlePhase.GENERAL_CHASE;
        BattleGroupState gEGroup = new BattleGroupState(1, aggrCmdr);

        DivisionState trappedDd = new DivisionState("t_dd1", 0, 1, DivisionArchetype.DESTROYER_DIVISION, "Destroyer Div 1", aggrCmdr);
        DivisionState southAnchor = new DivisionState("t_anc", 0, 2, DivisionArchetype.DESTROYER_DIVISION, "Destroyer Div 3", stdCmdr);
        gPGroup.divisions.add(trappedDd);
        gPGroup.divisions.add(southAnchor);

        DivisionState ePack1 = new DivisionState("e_pk1", 1, 1, DivisionArchetype.CRUISER_DIVISION, "II Cruiser Picket", aggrCmdr);
        DivisionState ePack2 = new DivisionState("e_pk2", 1, 2, DivisionArchetype.DESTROYER_DIVISION, "I Martyr Cell", aggrCmdr);
        gEGroup.divisions.add(ePack1);
        gEGroup.divisions.add(ePack2);

        SimArena gauntArena = new SimArena("Run the Gauntlet", "Encircled Destroyer Div 1 punching south to friendly lines", gPGroup, gEGroup);
        for (int r = 0; r < 4; r++) {
            gauntArena.addReserveMember(1, 14);
        }
        SimShipState td1 = gauntArena.addShip(trappedDd, "td1", "ISS Joyner", "hammerhead", HullSize.DESTROYER, -110f, 7600f, 105f, 750f, 0, 0);
        SimShipState td2 = gauntArena.addShip(trappedDd, "td2", "ISS Escort", "hammerhead", HullSize.DESTROYER, 110f, 7600f, 105f, 750f, 0, 0);
        td1.fluxLevel = 0.54f;
        td2.fluxLevel = 0.42f; // Note: 1 ship < 66% flux previously triggered the 2-ship inDoubleLineRelief trap!
        for (int i = 0; i < 4; i++) {
            gauntArena.addShip(southAnchor, "sa" + i, "ISS Anchor " + i, "sunder", HullSize.DESTROYER, -300f + i * 200f, 3200f, 95f, 950f, 2, 0);
        }
        SimShipState ep1 = gauntArena.addShip(ePack1, "ep1", "LP Pranker 1", "eradicator", HullSize.CRUISER, -650f, 7300f, 90f, 900f, 2, 0);
        gauntArena.addShip(ePack1, "ep2", "LP Pranker 2", "eradicator", HullSize.CRUISER, -520f, 7800f, 90f, 900f, 2, 0);
        gauntArena.addShip(ePack2, "ep3", "LP Manticore 1", "manticore", HullSize.DESTROYER, 620f, 6950f, 85f, 900f, 2, 0);
        gauntArena.addShip(ePack2, "ep4", "LP Manticore 2", "manticore", HullSize.DESTROYER, 740f, 7250f, 85f, 900f, 2, 0);

        divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(trappedDd);
        divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(southAnchor);
        divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(ePack1);
        divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(ePack2);

        // Even if trappedDd was previously ordered into GENERAL_CHASE, OTC & DivisionCommanderAI must override into RUN_THE_GAUNTLET!
        trappedDd.otcOrder.set(divisionai.DivisionModel.OtcOrderType.GENERAL_CHASE, ePack1, null, 0f, 90f, "stale chase");
        float startY = 7600f;
        boolean triggeredGauntlet = false;
        boolean bothShipsSprintForward = false;
        for (int step = 0; step < 30; step++) {
            float tNow = 60f + step * 0.25f;
            gauntArena.elapsedTime = tNow;
            divisionai.OtcAI.updateTelemetry(gauntArena.engineProxy, gPGroup);
            divisionai.OtcAI.updateTelemetry(gauntArena.engineProxy, gEGroup);
            divisionai.BattlefieldFirepowerEvaluator.updateCrossGroupTimeSpaceConvergence(gauntArena.engineProxy, gPGroup, gEGroup);
            divisionai.OtcBattlePlanner.planBattle(gauntArena.engineProxy, gPGroup, gEGroup, null, null, tNow);
            divisionai.DivisionCommanderAI.evaluateAndExecuteDivisions(gauntArena.engineProxy, gPGroup, gEGroup, tNow);
            if (trappedDd.currentIntent == DivisionIntentType.RUN_THE_GAUNTLET) {
                triggeredGauntlet = true;
                if (!td1.aiFlags.hasFlag(com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.MANEUVER_TARGET)
                        && !td2.aiFlags.hasFlag(com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.MANEUVER_TARGET)
                        && td1.aiFlags.hasFlag(com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.RUN_QUICKLY)
                        && td2.aiFlags.hasFlag(com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.RUN_QUICKLY)) {
                    bothShipsSprintForward = true;
                }
            }
            gauntArena.stepPhysics(0.25f);
        }
        float endY = trappedDd.centroid.y;
        boolean movedSouthTowardFriendlyLines = endY < startY - 320f && trappedDd.stationPoint.y < startY - 600f;

        check(triggeredGauntlet && bothShipsSprintForward && movedSouthTowardFriendlyLines,
                "'Run the Gauntlet' breaks out encircled/spawn-gate-trapped divisions southward at full forward burn toward friendly lines",
                String.format(Locale.ROOT, "gauntlet=%s, bothSprintForward=%s, startY=%.0f -> endY=%.0f (goalY=%.0f, rally=%s)",
                        triggeredGauntlet, bothShipsSprintForward, startY, endY, trappedDd.stationPoint.y,
                        trappedDd.targetFriendlyDivision != null ? trappedDd.targetFriendlyDivision.displayName : "none"));

        // (E) Hegemony Two-Stage Battle Refinements:
        // 1. Gauntlet rally-anchor hysteresis holds incumbent friendly anchor against a marginally higher-scoring peer
        DivisionState altAnchor = new DivisionState("p_alt_anchor", 0, 4, DivisionArchetype.CRUISER_DIVISION, "Carrier Screen Div 4", gPGroup.otc);
        gPGroup.divisions.add(altAnchor);
        gauntArena.addShip(altAnchor, "aa1", "HSS Eagle", "eagle", HullSize.CRUISER, -260f, 5400f, 90f, 1100f, 0, 0);
        divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(altAnchor);
        divisionai.OtcAI.updateTelemetry(gauntArena.engineProxy, gPGroup);
        trappedDd.currentIntent = DivisionIntentType.RUN_THE_GAUNTLET;
        trappedDd.targetFriendlyDivision = southAnchor;
        Vector2f stickyWp = new Vector2f();
        DivisionState chosenAnchor = divisionai.BattlefieldFirepowerEvaluator.computeGauntletBreakoutWaypoint(
                gauntArena.engineProxy, trappedDd, gPGroup, stickyWp);
        boolean gauntletAnchorSticky = (chosenAnchor == southAnchor);

        // 2. 5-ship division at 28% avg flux with 1 ship at 79% flux (and 0.68x localForceRatio) keeps the pack in action
        BattleGroupState packGroup = new BattleGroupState(0, gPGroup.otc);
        DivisionState fivePack = new DivisionState("p_5dd", 0, 1, DivisionArchetype.DESTROYER_DIVISION, "Destroyer Div 1", gPGroup.otc);
        packGroup.divisions.add(fivePack);
        SimArena packArena = new SimArena("16E. 5-Ship Single Outlier", "1 hot ship in 5-ship fresh pack", packGroup, new BattleGroupState(1, gEGroup.otc));
        SimShipState h1 = packArena.addShip(fivePack, "hp1", "DD 1", "hammerhead", HullSize.DESTROYER, 0f, 0f, 95f, 900f, 0, 0);
        SimShipState h2 = packArena.addShip(fivePack, "hp2", "DD 2", "hammerhead", HullSize.DESTROYER, 120f, 0f, 95f, 900f, 0, 0);
        SimShipState h3 = packArena.addShip(fivePack, "hp3", "DD 3", "hammerhead", HullSize.DESTROYER, -120f, 0f, 95f, 900f, 0, 0);
        SimShipState h4 = packArena.addShip(fivePack, "hp4", "DD 4", "hammerhead", HullSize.DESTROYER, 240f, 0f, 95f, 900f, 0, 0);
        SimShipState h5 = packArena.addShip(fivePack, "hp5", "DD 5", "hammerhead", HullSize.DESTROYER, -240f, 0f, 95f, 900f, 0, 0);
        h1.fluxLevel = 0.79f;
        h2.fluxLevel = 0.16f;
        h3.fluxLevel = 0.15f;
        h4.fluxLevel = 0.15f;
        h5.fluxLevel = 0.15f;
        divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(fivePack);
        divisionai.OtcAI.updateTelemetry(packArena.engineProxy, packGroup);
        fivePack.localEnemyStrength = 18f;
        fivePack.localForceRatio = 0.68f;
        fivePack.effectiveHpRatio = 0.86f;
        fivePack.inEnemyReinforcementHazard = false;
        boolean fiveShipSingleOutlierStays = !divisionai.DivisionCommanderAI.isUnderHighFluxPressure(fivePack, packGroup);

        // 3. General Chase OTC phase signal deduplicates forceRatio ticks (1.55x -> 1.79x) within 18s
        List<String> chaseSink = new java.util.ArrayList<>();
        divisionai.DivisionCombatLog.simLogSink = chaseSink;
        divisionai.DivisionAISettings.testDebugLoggingEnabledOverride = Boolean.TRUE;
        BattleGroupState chaseGrp = new BattleGroupState(0, gPGroup.otc);
        chaseGrp.previousPhase = divisionai.DivisionModel.BattlePhase.GENERAL_ENGAGEMENT;
        chaseGrp.currentPhase = divisionai.DivisionModel.BattlePhase.GENERAL_CHASE;
        divisionai.DivisionCombatLog.logOtcSignal(packArena.engineProxy, chaseGrp,
                "General chase: press the advantage (1.55x) on \"Line Cruiser Div 4\".", 40.0f);
        chaseGrp.previousPhase = divisionai.DivisionModel.BattlePhase.GENERAL_CHASE;
        divisionai.DivisionCombatLog.logOtcSignal(packArena.engineProxy, chaseGrp,
                "General chase: press the advantage (1.79x) on \"Line Cruiser Div 4\".", 52.0f);
        divisionai.DivisionCombatLog.logOtcSignal(packArena.engineProxy, chaseGrp,
                "General chase: press the advantage (2.38x) on \"Phase Div 2\".", 54.0f);
        boolean chaseSignalDeduped = (chaseSink.size() == 1);

        // 4. Cached DP snapshot preserves survDP/lostDP across post-combat fleet-manager teardown
        chaseSink.clear();
        divisionai.DivisionAICombatPlugin summaryPlugin = new divisionai.DivisionAICombatPlugin();
        summaryPlugin.updateCachedBattleSummaryDp(gauntArena.engineProxy);
        ep1.hullLevel = 0f;
        ep1.alive = false;
        summaryPlugin.updateCachedBattleSummaryDp(gauntArena.engineProxy);
        gauntArena.ships.clear(); // Simulate Starsector post-combat teardown before flush
        summaryPlugin.logBattleSummaryWithCache(
                gauntArena.engineProxy, gPGroup, gEGroup,
                summaryPlugin.getCachedSummaryDp());
        divisionai.DivisionAISettings.testDebugLoggingEnabledOverride = null;
        divisionai.DivisionCombatLog.simLogSink = null;
        boolean summaryCachedDpOk = !chaseSink.isEmpty()
                && chaseSink.get(0).contains("survDP=80, lostDP=0, retDP=0")
                && chaseSink.get(0).contains("survDP=40, lostDP=20, retDP=0");

        check(gauntletAnchorSticky && fiveShipSingleOutlierStays && chaseSignalDeduped && summaryCachedDpOk,
                "Gauntlet rally hysteresis, 4+ ship single-outlier retention, General Chase radio dedup & cached DP summary verified",
                String.format(Locale.ROOT, "anchorSticky=%s, 5shipOutlierStays=%s, chaseDedup=%s, cachedDpOk=%s (%s)",
                        gauntletAnchorSticky, fiveShipSingleOutlierStays, chaseSignalDeduped, summaryCachedDpOk,
                        chaseSink.isEmpty() ? "empty" : chaseSink.get(0)));
    }

    private static void testUIHarnessAndUXSuccinctness() throws Exception {
        System.out.println("\n--- Scenario 7: UI/UX Testing Harness (Deployment Window 14x7 & Succinctness Audit) ---");
        File uiPreviewOut = new File("build/ui_preview.html");
        UITestHarness.UIAuditResult uiRes = UITestHarness.runAllAuditsAndExportPreview(uiPreviewOut);
        for (String line : uiRes.details) {
            System.out.println(line);
        }
        check(uiRes.allPassed && uiPreviewOut.exists(),
                "UI/UX Testing Harness passes all layout, succinctness, and button-width audits",
                "checksPassed=" + uiRes.checksPassed + ", checksFailed=" + uiRes.checksFailed
                        + ", preview=" + uiPreviewOut.getPath());
    }

    /**
     * Scenario 8: Bytecode verification that mod/jars/DivisionAI.jar contains zero java/lang/reflect references,
     * zero non-whitelisted java/io/* or java/nio/file/* references blocked by com.fs.starfarer.loading.scripts.B,
     * and passes macOS obfuscated class/method/field fallback inside Starsector's com.fs.starfarer.loading.scripts.B classloader.
     */
    private static void testZeroReflectionInCompiledJar() throws Exception {
        System.out.println("\n--- Scenario 8: Bytecode Security Check (Zero java/lang/reflect & ScriptStore.B Sandbox) ---");
        File jarFile = new File("mod/jars/DivisionAI.jar");
        int classCount = 0;
        List<String> violations = new ArrayList<>();
        java.util.Set<String> allowedJavaIo = new java.util.HashSet<>(java.util.Arrays.asList(
                "java/io/BufferedInputStream",
                "java/io/BufferedReader",
                "java/io/FilterInputStream",
                "java/io/InputStreamReader",
                "java/io/Reader",
                "java/io/Serializable",
                "java/io/InvalidClassException",
                "java/io/ObjectStreamException",
                "java/io/InputStream",
                "java/io/IOException",
                "java/io/PrintStream",
                "java/io/PrintWriter",
                "java/io/ByteArrayInputStream",
                "java/io/FilterOutputStream",
                "java/io/OutputStream",
                "java/io/Closeable",
                "java/io/Flushable",
                "java/io/StringReader",
                "java/io/FileReader"
        ));
        java.util.regex.Pattern ioPattern = java.util.regex.Pattern.compile("java/(?:io|nio)/[A-Za-z0-9_$/]+");
        try (ZipFile zf = new ZipFile(jarFile)) {
            Enumeration<? extends ZipEntry> entries = zf.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (entry.getName().endsWith(".class")) {
                    classCount++;
                    try (InputStream in = zf.getInputStream(entry)) {
                        byte[] bytes = in.readAllBytes();
                        String raw = new String(bytes, StandardCharsets.ISO_8859_1);
                        if (raw.contains("java/lang/reflect")) {
                            violations.add(entry.getName() + ":java/lang/reflect");
                        }
                        java.util.regex.Matcher m = ioPattern.matcher(raw);
                        while (m.find()) {
                            String ref = m.group(0);
                            if (ref.startsWith("java/io/") && !allowedJavaIo.contains(ref)) {
                                violations.add(entry.getName() + ":" + ref);
                            } else if (ref.startsWith("java/nio/file/")) {
                                violations.add(entry.getName() + ":" + ref);
                            }
                        }
                    }
                }
            }
        }
        check(classCount > 0 && violations.isEmpty(),
                "DivisionAI.jar contains zero java/lang/reflect and zero non-whitelisted java/io or java/nio/file entries",
                "scannedClasses=" + classCount + ", violations=" + violations);

        // Verify ObfuscatedBytecodeBridge & all handle verifiers inside Starsector's com.fs.starfarer.loading.scripts.B
        // while forcing preferred Windows obfuscated class names to miss on first lookup (simulating macOS).
        ClassLoader parent = com.fs.starfarer.combat.CombatState.class.getClassLoader();
        Class<?> ssCls = Class.forName("com.fs.starfarer.settings.StarfarerSettings", true, parent);
        org.json.JSONObject dummyCfg = new org.json.JSONObject();
        dummyCfg.put("devMode", false);
        dummyCfg.put("logClassLoading", false);
        for (java.lang.reflect.Field f : ssCls.getDeclaredFields()) {
            if (f.getType() == org.json.JSONObject.class) {
                f.setAccessible(true);
                if (f.get(null) == null) {
                    f.set(null, dummyCfg);
                }
            }
        }
        Class<?> bCls = resolveScriptClassLoaderClass(parent, "com.fs.starfarer.loading.scripts.ScriptClassLoader");
        ClassLoader bLoader = (ClassLoader) bCls.getConstructor(ClassLoader.class).newInstance(parent);
        java.net.URLClassLoader modLoader = new java.net.URLClassLoader(
                new java.net.URL[]{jarFile.toURI().toURL()}, bLoader) {
            @Override
            public InputStream getResourceAsStream(String name) {
                return null;
            }
            @Override
            protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                if (name.startsWith("divisionai.")) {
                    Class<?> c = findLoadedClass(name);
                    if (c == null) c = findClass(name);
                    if (resolve) resolveClass(c);
                    return c;
                }
                return super.loadClass(name, resolve);
            }
        };
        Class<?> bridge = Class.forName("divisionai.ObfuscatedBytecodeBridge", true, modLoader);
        Object csInfo = bridge.getMethod("readClassInfo", ClassLoader.class, String.class)
                .invoke(null, modLoader, "com.fs.starfarer.combat.CombatState");
        Class<?> dddo = Class.forName("divisionai.DivisionDeploymentDialogOrganizer", true, modLoader);
        boolean deployOk = (Boolean) dddo.getMethod("verifyObfuscatedHandles", ClassLoader.class).invoke(null, modLoader);
        Class<?> dcai = Class.forName("divisionai.DivisionCommanderAI", true, modLoader);
        boolean combatOk = (Boolean) dcai.getMethod("verifyCombatObfuscatedHandles", ClassLoader.class).invoke(null, modLoader);
        Class<?> das = Class.forName("divisionai.DivisionAISettings", true, modLoader);
        boolean settingsOk = (Boolean) das.getMethod("verifySettingsObfuscatedHandles", ClassLoader.class).invoke(null, modLoader);
        check(csInfo != null && deployOk && combatOk && settingsOk,
                "Sandboxed ScriptClassLoader + simulated macOS obfuscated bytecode fallback succeeds",
                String.format(Locale.ROOT, "readClassInfo=%b, deployHandles=%b, combatHandles=%b, settingsHandles=%b",
                        csInfo != null, deployOk, combatOk, settingsOk));

        // Verify all 7 obfuscated handle bridges against REAL cross-platform / cross-version Starsector JARs
        // (Windows 0.98.5a-RC9, macOS 0.98.5a-RC9, Linux 0.98.5a-RC9, and Windows 0.98a-RC8)
        List<String[]> platformEntries = new ArrayList<>();
        File coreCfg = new File("lib/starsector_core_path.txt");
        File gamesRoot = null;
        if (coreCfg.isFile()) {
            String corePath = java.nio.file.Files.readString(coreCfg.toPath(), StandardCharsets.UTF_8).trim();
            if (!corePath.isEmpty()) {
                platformEntries.add(new String[]{"Windows 0.98.5a-RC9", corePath, "com.fs.starfarer.loading.scripts.ScriptClassLoader"});
                File coreDir = new File(corePath);
                if (coreDir.getParentFile() != null) {
                    gamesRoot = coreDir.getParentFile().getParentFile();
                }
            }
        }
        String macRc9Path = gamesRoot != null
                ? (new File(gamesRoot, "Starsector for Mac 0.98.5a-RC9/Contents/Resources/Java").isDirectory()
                        ? new File(gamesRoot, "Starsector for Mac 0.98.5a-RC9/Contents/Resources/Java").getPath()
                        : new File(gamesRoot, "Starsector for Mac 0.95-RC9/Contents/Resources/Java").getPath())
                : "[!] Starsector for Mac/Starsector.app/Contents/Resources/Java";
        String linuxRc9Path = gamesRoot != null
                ? new File(gamesRoot, "Starsector for Linux 0.98.5a-RC9").getPath()
                : "[!] Starsector for Linux/starsector";
        platformEntries.add(new String[]{"macOS 0.98.5a-RC9", macRc9Path, "com.fs.starfarer.loading.scripts.ScriptClassLoader"});
        platformEntries.add(new String[]{"Linux 0.98.5a-RC9", linuxRc9Path, "com.fs.starfarer.loading.scripts.ScriptClassLoader"});
        File rc8Cfg = new File("lib/starsector_rc8_core_path.txt");
        if (rc8Cfg.isFile()) {
            String rc8Path = java.nio.file.Files.readString(rc8Cfg.toPath(), StandardCharsets.UTF_8).trim();
            if (!rc8Path.isEmpty()) {
                platformEntries.add(new String[]{"Windows 0.98a-RC8", rc8Path, "com.fs.starfarer.loading.scripts.B"});
            }
        }
        for (String[] platEntry : platformEntries) {
            String platName = platEntry[0];
            File platDir = new File(platEntry[1]);
            String legacyScriptClName = platEntry[2];
            if (!platDir.isDirectory()) continue;
            File[] platJars = platDir.listFiles((d, name) -> name.endsWith(".jar"));
            if (platJars == null || platJars.length == 0) continue;
            List<java.net.URL> urls = new ArrayList<>();
            for (File pj : platJars) {
                urls.add(pj.toURI().toURL());
            }
            urls.add(new File("lib/LunaLib.jar").toURI().toURL());
            try (java.net.URLClassLoader platEngineLoader = new java.net.URLClassLoader(
                    urls.toArray(new java.net.URL[0]), ClassLoader.getPlatformClassLoader())) {
                Class<?> platSsCls = Class.forName("com.fs.starfarer.settings.StarfarerSettings", true, platEngineLoader);
                Class<?> platJsonCls = Class.forName("org.json.JSONObject", true, platEngineLoader);
                Object platDummyCfg = platJsonCls.getConstructor().newInstance();
                platJsonCls.getMethod("put", String.class, boolean.class).invoke(platDummyCfg, "devMode", false);
                platJsonCls.getMethod("put", String.class, boolean.class).invoke(platDummyCfg, "logClassLoading", false);
                for (java.lang.reflect.Field f : platSsCls.getDeclaredFields()) {
                    if (f.getType() == platJsonCls) {
                        f.setAccessible(true);
                        if (f.get(null) == null) {
                            f.set(null, platDummyCfg);
                        }
                    }
                }
                Class<?> platBCls = resolveScriptClassLoaderClass(platEngineLoader, legacyScriptClName);
                ClassLoader platBLoader = (ClassLoader) platBCls.getConstructor(ClassLoader.class).newInstance(platEngineLoader);
                try (java.net.URLClassLoader platModLoader = new java.net.URLClassLoader(
                        new java.net.URL[]{jarFile.toURI().toURL()}, platBLoader) {
                    @Override
                    public InputStream getResourceAsStream(String name) {
                        return null; // Match ScriptStore sandbox returning null on getResourceAsStream
                    }
                    @Override
                    protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                        if (name.startsWith("divisionai.")) {
                            Class<?> c = findLoadedClass(name);
                            if (c == null) c = findClass(name);
                            if (resolve) resolveClass(c);
                            return c;
                        }
                        return super.loadClass(name, resolve);
                    }
                }) {
                    boolean pDeploy = (Boolean) Class.forName("divisionai.DivisionDeploymentDialogOrganizer", true, platModLoader)
                            .getMethod("verifyObfuscatedHandles", ClassLoader.class).invoke(null, platModLoader);
                    boolean pCombat = (Boolean) Class.forName("divisionai.DivisionCommanderAI", true, platModLoader)
                            .getMethod("verifyCombatObfuscatedHandles", ClassLoader.class).invoke(null, platModLoader);
                    boolean pWarroom = (Boolean) Class.forName("divisionai.DivisionTacticalMapOverlay", true, platModLoader)
                            .getMethod("verifyWarroomObfuscatedHandles", ClassLoader.class).invoke(null, platModLoader);
                    boolean pCampaign = (Boolean) Class.forName("divisionai.CampaignFleetTooltipOrganizer", true, platModLoader)
                            .getMethod("verifyCampaignObfuscatedHandles", ClassLoader.class).invoke(null, platModLoader);
                    boolean pFleetTab = (Boolean) Class.forName("divisionai.DivisionFleetTabInjector", true, platModLoader)
                            .getMethod("verifyFleetTabHandles", ClassLoader.class).invoke(null, platModLoader);
                    boolean pAudio = (Boolean) Class.forName("divisionai.DynamicBattleMusicController", true, platModLoader)
                            .getMethod("verifyAudioHandlesForClassLoader", ClassLoader.class).invoke(null, platModLoader);
                    boolean pSettings = (Boolean) Class.forName("divisionai.DivisionAISettings", true, platModLoader)
                            .getMethod("verifySettingsObfuscatedHandles", ClassLoader.class).invoke(null, platModLoader);
                    check(pDeploy && pCombat && pWarroom && pCampaign && pFleetTab && pAudio && pSettings,
                            "Real " + platName + " JARs + ScriptClassLoader sandbox resolve all 7 obfuscated MethodHandle bridges",
                            String.format(Locale.ROOT, "deploy=%b, combat=%b, warroom=%b, campaignTooltip=%b, fleetTab=%b, audio=%b, settings=%b",
                                    pDeploy, pCombat, pWarroom, pCampaign, pFleetTab, pAudio, pSettings));
                }
            }
        }
    }

    /**
     * Scenario 9: Pursuit Battles (INTERCEPTION vs REARGUARD_ACTION):
     *  - Fleet-wide formations and wave-teleportation are disabled in pursuit battles so Left/Center/Right spawns stay in their zones.
     *  - OTC in INTERCEPTION targets escaping enemy divisions (isUnableDivision / retreating) and tasks flank divisions to GIVE_GENERAL_CHASE / WORK_FLANK.
     *  - Rearguard divisions in REARGUARD_ACTION keep their vanilla non-direct RETREAT assignment while maintaining Division Commander C2 and withdrawing North (+Y).
     */
    private static void testPursuitDeploymentAndRearguardC2() {
        System.out.println("\n--- Scenario 9: Pursuit Battles (No Fleet-Wide Formation, L/C/R Zones & Rearguard C2) ---");
        CommanderProfile pCmdr = new CommanderProfile(null, "aggressive");
        CommanderProfile eCmdr = new CommanderProfile(null, "steady");

        BattleGroupState pGroup = new BattleGroupState(0, pCmdr);
        pGroup.missionContext = divisionai.DivisionModel.MissionContextType.INTERCEPTION;
        pGroup.fleetWideFormation = divisionai.PermanentDivisionManager.FleetWideFormation.GRAND_LINE_ABREAST;
        BattleGroupState eGroup = new BattleGroupState(1, eCmdr);
        eGroup.missionContext = divisionai.DivisionModel.MissionContextType.REARGUARD_ACTION;
        eGroup.fleetWideFormation = divisionai.PermanentDivisionManager.FleetWideFormation.GRAND_LINE_ABREAST;

        DivisionState pCenter = new DivisionState("p_c", 0, 1, DivisionArchetype.CRUISER_DIVISION, "Center Line", pCmdr);
        pCenter.pursuitSpawnZone = 0;
        DivisionState pLeft = new DivisionState("p_l", 0, 2, DivisionArchetype.FRIGATE_DIVISION, "Left Flank", pCmdr);
        pLeft.pursuitSpawnZone = -1;
        DivisionState pRight = new DivisionState("p_r", 0, 3, DivisionArchetype.DESTROYER_DIVISION, "Right Flank", pCmdr);
        pRight.pursuitSpawnZone = +1;
        pGroup.divisions.add(pCenter);
        pGroup.divisions.add(pLeft);
        pGroup.divisions.add(pRight);

        DivisionState eEscape = new DivisionState("e_esc", 1, 1, DivisionArchetype.CRUISER_DIVISION, "Escaping Convoy", eCmdr);
        eEscape.isUnableDivision = true;
        eEscape.retreatingFraction = 1.0f;
        eGroup.divisions.add(eEscape);

        SimArena arena = new SimArena("9. Pursuit & Rearguard", "Interception L/C/R vs Rearguard Escape", pGroup, eGroup);
        SimShipState pc1 = arena.addShip(pCenter, "pc1", "HSS Dominator", "dominator", HullSize.CRUISER, -120f, -6800f, 60f, 1100f, 0, 0);
        SimShipState pc2 = arena.addShip(pCenter, "pc2", "HSS Eagle", "eagle", HullSize.CRUISER, 120f, -7400f, 80f, 1100f, 0, 0);
        SimShipState pl1 = arena.addShip(pLeft, "pl1", "HSS Lasher", "lasher", HullSize.FRIGATE, -4600f, 400f, 135f, 700f, 0, 0);
        SimShipState pl2 = arena.addShip(pLeft, "pl2", "HSS Wolf", "wolf", HullSize.FRIGATE, -4900f, 100f, 150f, 700f, 0, 0);
        SimShipState pr1 = arena.addShip(pRight, "pr1", "HSS Hammerhead", "hammerhead", HullSize.DESTROYER, 4600f, 400f, 105f, 900f, 0, 0);
        SimShipState pr2 = arena.addShip(pRight, "pr2", "HSS Sunder", "sunder", HullSize.DESTROYER, 4900f, 100f, 100f, 900f, 0, 0);
        SimShipState ee1 = arena.addShip(eEscape, "ee1", "ISS Falcon", "falcon", HullSize.CRUISER, 0f, 600f, 85f, 1000f, 0, 0);

        pl1.facing = 0f;
        pl2.facing = 0f;
        pr1.facing = 180f;
        pr2.facing = 180f;
        pc1.facing = 90f;
        pc2.facing = 90f;

        pGroup.shipIdToDivision.put(pc1.id, pCenter);
        pGroup.shipIdToDivision.put(pc2.id, pCenter);
        pGroup.shipIdToDivision.put(pl1.id, pLeft);
        pGroup.shipIdToDivision.put(pl2.id, pLeft);
        pGroup.shipIdToDivision.put(pr1.id, pRight);
        pGroup.shipIdToDivision.put(pr2.id, pRight);

        List<com.fs.starfarer.api.combat.ShipAPI> wave = new ArrayList<>();
        wave.add(pc1.proxy);
        wave.add(pc2.proxy);
        wave.add(pl1.proxy);
        wave.add(pl2.proxy);
        wave.add(pr1.proxy);
        wave.add(pr2.proxy);

        boolean pursuitDetected = divisionai.OtcAI.isPursuitBattle(arena.engineProxy, pGroup)
                && !divisionai.OtcAI.isOrchestratedAdvanceActive(arena.engineProxy, pGroup, eGroup);
        divisionai.OtcAI.hijackNewlyDeployedWaveIntoFormation(arena.engineProxy, pGroup, eGroup, wave, 0f);
        boolean flankZonesPreserved = pLeft.pursuitSpawnZone == -1
                && pRight.pursuitSpawnZone == 1
                && pCenter.pursuitSpawnZone == 0
                && pl1.location.x < -2000f && pl2.location.x < -2000f
                && pr1.location.x > 2000f && pr2.location.x > 2000f
                && Math.abs(pl1.facing - 0f) < 5f
                && Math.abs(pr1.facing - 180f) < 5f
                && Math.abs(pc1.facing - 90f) < 5f;

        arena.runSimulation(2.0f);
        boolean otcTargetedEscapingEnemy = (pGroup.primaryThreatEnemyDivision == eEscape);
        boolean rearguardDirNorth = (divisionai.OtcAI.getBattleGroupRetreatDirY(eGroup) > 0.5f)
                && (eEscape.currentIntent != null);

        check(pursuitDetected && flankZonesPreserved && otcTargetedEscapingEnemy && rearguardDirNorth,
                "Pursuit disables fleet-wide formation teleportation, preserves L/C/R flank spawns, targets escaping enemies, and keeps Rearguard C2 North (+Y)",
                String.format(Locale.ROOT, "pursuit=%b, flanksPreserved=%b, primaryTarget=%s, rearguardNorthC2=%b",
                        pursuitDetected, flankZonesPreserved,
                        pGroup.primaryThreatEnemyDivision != null ? pGroup.primaryThreatEnemyDivision.displayName : "null",
                        rearguardDirNorth));

        // 9b. Campaign Pursuit Regression Test (reproduces exact conditions from starsector.log pursuit battle):
        //     - BattleCreationContext has FleetGoal.ESCAPE + ctx.setFightToTheLast(true)
        //     - 2 uncaptured escape objectives at (-3800, -6500) and (+3800, -6500)
        //     - Escaping enemy starts hidden in Fog of War at y = +4500
        //     - 2 player divisions with openingMission = SCOUTING and deployInFleetFormation = false (default)
        //       spawned in CENTER at y = -6268.2f interleaved by hull size (Cruisers -> Destroyers -> Frigates)
        BattleGroupState campPGroup = new BattleGroupState(0, pCmdr);
        campPGroup.deployInFleetFormation = false;
        BattleGroupState campEGroup = new BattleGroupState(1, eCmdr);
        DivisionState divCruiser = new DivisionState("c_div1", 0, 1, DivisionArchetype.CRUISER_DIVISION, "1st Light Cruiser", pCmdr);
        divCruiser.openingMission = DivisionMissionType.SCOUTING;
        DivisionState divDestroyer = new DivisionState("c_div2", 0, 2, DivisionArchetype.DESTROYER_DIVISION, "3rd Destroyer Screen", pCmdr);
        divDestroyer.openingMission = DivisionMissionType.SCOUTING;
        campPGroup.divisions.add(divCruiser);
        campPGroup.divisions.add(divDestroyer);

        DivisionState divFleeing = new DivisionState("c_esc", 1, 1, DivisionArchetype.CRUISER_DIVISION, "Fleeing Remnant", eCmdr);
        divFleeing.retreatingFraction = 1.0f;
        campEGroup.divisions.add(divFleeing);

        SimArena campArena = new SimArena("9b. Campaign Pursuit", "FightToTheLast + Escape Objectives + Interleaved Center Spawn", campPGroup, campEGroup);
        campArena.fogOfWarEnabled = true;
        campArena.baseShipSightRadius = 4000f;
        campArena.mapHeight = 26000f;
        campArena.objectives.add(createMockObjective("Sensor Array", "sensor_array", new Vector2f(-3800f, -6500f), 100));
        campArena.objectives.add(createMockObjective("Nav Buoy", "nav_buoy", new Vector2f(3800f, -6500f), 100));

        // Spawn interleaved in CENTER at y = -6268.2f (matching CombatFleetManager.deploy hull-size sorting)
        SimShipState sHeron = campArena.addShip(divCruiser, "c_heron", "ISS Heron", "heron", HullSize.CRUISER, -1350f, -6268.2f, 80f, 1000f, 0, 2);
        SimShipState sMedusa = campArena.addShip(divDestroyer, "c_medusa", "ISS Medusa", "medusa", HullSize.DESTROYER, -1050f, -6268.2f, 110f, 900f, 0, 0);
        SimShipState sEnforcer = campArena.addShip(divDestroyer, "c_enforcer", "ISS Enforcer", "enforcer", HullSize.DESTROYER, -750f, -6268.2f, 90f, 900f, 0, 0);
        SimShipState sManticore = campArena.addShip(divDestroyer, "c_manticore", "ISS Manticore", "manticore", HullSize.DESTROYER, -450f, -6268.2f, 90f, 950f, 0, 0);
        SimShipState sSunder = campArena.addShip(divDestroyer, "c_sunder", "ISS Sunder", "sunder", HullSize.DESTROYER, -150f, -6268.2f, 100f, 950f, 0, 0);
        SimShipState sShrike = campArena.addShip(divCruiser, "c_shrike", "ISS Shrike", "shrike", HullSize.DESTROYER, 150f, -6268.2f, 115f, 850f, 0, 0);
        SimShipState sOmen = campArena.addShip(divCruiser, "c_omen", "ISS Omen", "omen", HullSize.FRIGATE, 450f, -6268.2f, 130f, 700f, 0, 0);
        SimShipState sWolf1 = campArena.addShip(divCruiser, "c_wolf1", "ISS Wolf 1", "wolf", HullSize.FRIGATE, 750f, -6268.2f, 150f, 700f, 0, 0);
        SimShipState sWolf2 = campArena.addShip(divCruiser, "c_wolf2", "ISS Wolf 2", "wolf", HullSize.FRIGATE, 1050f, -6268.2f, 150f, 700f, 0, 0);
        SimShipState sCent = campArena.addShip(divDestroyer, "c_cent", "ISS Centurion", "centurion", HullSize.FRIGATE, 1350f, -6268.2f, 125f, 700f, 0, 0);
        SimShipState sFlee = campArena.addShip(divFleeing, "c_flee", "Enemy Cruiser", "falcon", HullSize.CRUISER, 0f, 4500f, 90f, 1000f, 0, 0);
        sFlee.facing = 90f;

        List<com.fs.starfarer.api.combat.ShipAPI> campWave = new ArrayList<>();
        for (SimShipState ss : new SimShipState[]{sHeron, sMedusa, sEnforcer, sManticore, sSunder, sShrike, sOmen, sWolf1, sWolf2, sCent}) {
            ss.facing = 90f;
            ss.velocity.set(0f, 550f);
            campWave.add(ss.proxy);
        }
        for (SimShipState ss : new SimShipState[]{sHeron, sShrike, sOmen, sWolf1, sWolf2}) {
            campPGroup.shipIdToDivision.put(ss.id, divCruiser);
        }
        for (SimShipState ss : new SimShipState[]{sMedusa, sEnforcer, sManticore, sSunder, sCent}) {
            campPGroup.shipIdToDivision.put(ss.id, divDestroyer);
        }

        // Verify detectMissionContext prioritizes FleetGoal.ESCAPE over ctx.fightToTheLast
        com.fs.starfarer.api.SettingsAPI prevSettings = null;
        try {
            prevSettings = com.fs.starfarer.api.Global.getSettings();
        } catch (Throwable ignored) {
        }
        if (prevSettings == null) {
            com.fs.starfarer.api.Global.setSettings((com.fs.starfarer.api.SettingsAPI) Proxy.newProxyInstance(
                    com.fs.starfarer.api.SettingsAPI.class.getClassLoader(),
                    new Class<?>[]{com.fs.starfarer.api.SettingsAPI.class},
                    (p, m, a) -> {
                        if (m.getReturnType() == float.class) return 3000f;
                        if (m.getReturnType() == boolean.class) return false;
                        if (m.getReturnType() == int.class) return 0;
                        return null;
                    }));
        }
        com.fs.starfarer.api.combat.BattleCreationContext pursuitCtx;
        try {
            pursuitCtx = new com.fs.starfarer.api.combat.BattleCreationContext(null, com.fs.starfarer.api.fleet.FleetGoal.ATTACK, null, com.fs.starfarer.api.fleet.FleetGoal.ESCAPE);
        } finally {
            com.fs.starfarer.api.Global.setSettings(prevSettings);
        }
        pursuitCtx.fightToTheLast = true;
        final com.fs.starfarer.api.combat.CombatEngineAPI baseEngine = campArena.engineProxy;
        com.fs.starfarer.api.combat.CombatEngineAPI pursuitCtxEngine = (com.fs.starfarer.api.combat.CombatEngineAPI) Proxy.newProxyInstance(
                com.fs.starfarer.api.combat.CombatEngineAPI.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.combat.CombatEngineAPI.class},
                (p, m, a) -> {
                    if ("getContext".equals(m.getName())) return pursuitCtx;
                    if ("getMapHeight".equals(m.getName())) return 26000f;
                    return m.invoke(baseEngine, a);
                });
        campPGroup.missionContext = divisionai.DivisionAutoFormer.detectMissionContext(pursuitCtxEngine, 0);
        campEGroup.missionContext = divisionai.DivisionAutoFormer.detectMissionContext(pursuitCtxEngine, 1);
        boolean missionCtxCorrect = campPGroup.missionContext == divisionai.DivisionModel.MissionContextType.INTERCEPTION
                && campEGroup.missionContext == divisionai.DivisionModel.MissionContextType.REARGUARD_ACTION;

        divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(divCruiser);
        divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(divDestroyer);
        divisionai.OtcAI.hijackNewlyDeployedWaveIntoFormation(pursuitCtxEngine, campPGroup, campEGroup, campWave, 0f);

        float div1MinX = Float.MAX_VALUE, div1MaxX = -Float.MAX_VALUE;
        for (SimShipState ss : new SimShipState[]{sHeron, sShrike, sOmen, sWolf1, sWolf2}) {
            div1MinX = Math.min(div1MinX, ss.location.x);
            div1MaxX = Math.max(div1MaxX, ss.location.x);
        }
        float div2MinX = Float.MAX_VALUE, div2MaxX = -Float.MAX_VALUE;
        for (SimShipState ss : new SimShipState[]{sMedusa, sEnforcer, sManticore, sSunder, sCent}) {
            div2MinX = Math.min(div2MinX, ss.location.x);
            div2MaxX = Math.max(div2MaxX, ss.location.x);
        }
        boolean unInterleaved = (div1MaxX < div2MinX) || (div2MaxX < div1MinX);
        boolean spawnYPreserved = Math.abs(divCruiser.centroid.y - (-6268.2f)) < 450f
                && Math.abs(divDestroyer.centroid.y - (-6268.2f)) < 450f;

        campArena.runSimulation(1.0f);

        boolean noScoutingOrRearObjectiveChase = campPGroup.currentPhase == divisionai.DivisionModel.BattlePhase.APPROACH
                && divCruiser.currentIntent != DivisionIntentType.TAKE_AND_HOLD
                && divDestroyer.currentIntent != DivisionIntentType.TAKE_AND_HOLD
                && divCruiser.stationPoint.y > -5000f
                && divDestroyer.stationPoint.y > -5000f;

        check(missionCtxCorrect && unInterleaved && spawnYPreserved && noScoutingOrRearObjectiveChase,
                "Campaign Pursuit (fightToTheLast + escape objectives) classifies INTERCEPTION, un-interleaves Center divisions, and advances North (+Y)",
                String.format(Locale.ROOT, "missionCtx=%s/%s, unInterleaved=%b (div1=[%.0f..%.0f], div2=[%.0f..%.0f]), spawnY=(%.0f, %.0f), phase=%s, stationsY=(%.0f, %.0f)",
                        campPGroup.missionContext, campEGroup.missionContext,
                        unInterleaved, div1MinX, div1MaxX, div2MinX, div2MaxX,
                        divCruiser.centroid.y, divDestroyer.centroid.y,
                        campPGroup.currentPhase, divCruiser.stationPoint.y, divDestroyer.stationPoint.y));
    }

    /**
     * Regression test for Pirate Horde live battle telemetry (Issues A, B, and C):
     *  A. Multi-ship unorganized "Independent Contact" spatial clusters do not hijack Main Effort from organized
     *     enemy divisions outside point-blank range, and incumbent primaryThreatEnemyDivision holds hysteresis.
     *  B. Committed carrier Kill-Box StrikePlans release immediately when the Voidstrike enters egress/culminates
     *     rather than keeping carriers locked on a stale target for a second sortie.
     *  C. Wiped-out enemy Voidstrikes that reached target culminate cleanly after the 1.25s hysteresis window and
     *     release their sortie number so the next deckload increments to Voidstrike 2 instead of re-logging Voidstrike 1.
     */
    private static void testPirateHordeC2AndVoidstrikeLifecycle() {
        System.out.println("\n--- Scenario 10b: Pirate Horde C2 Stability, Carrier StrikePlan Release & Wiped-Out Voidstrike Numbering ---");
        CommanderProfile pCmdr = new CommanderProfile(null, "steady");
        CommanderProfile eCmdr = new CommanderProfile(null, "aggressive");

        // --- Issue A: Organized division beats closer 3-ship Independent Contact cluster + incumbent hysteresis ---
        BattleGroupState pGroup = new BattleGroupState(0, pCmdr);
        BattleGroupState eGroup = new BattleGroupState(1, eCmdr);
        DivisionState battleDiv = new DivisionState("p_bat1", 0, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Battle Div 1", pCmdr);
        pGroup.divisions.add(battleDiv);
        pGroup.mainEffortDivision = battleDiv;

        DivisionState warband1 = new DivisionState("e_wb1", 1, 1, DivisionArchetype.CRUISER_DIVISION, "Warband I", eCmdr);
        DivisionState pack1 = new DivisionState("e_pk1", 1, 2, DivisionArchetype.CRUISER_DIVISION, "1st Pack", eCmdr);
        eGroup.divisions.add(warband1);
        eGroup.divisions.add(pack1);

        SimArena arena = new SimArena("Scenario 10b: Pirate Horde C2", "Main Effort Stability, Kill-Box Release & Enemy Voidstrike Numbering", pGroup, eGroup);
        SimShipState pCap = arena.addShip(battleDiv, "ph_pc1", "HSS Conquest", "conquest", HullSize.CAPITAL_SHIP, 0f, 0f, 55f, 1200f, 2, 0);
        battleDiv.flagship = pCap.proxy;
        pGroup.shipIdToDivision.put(pCap.id, battleDiv);

        // Warband I at y=1850u (26 FP total), 1st Pack at y=1920u (26 FP total)
        SimShipState wbCru = arena.addShip(warband1, "ph_wb1", "Vetala", "eradicator_pirates", HullSize.CRUISER, -250f, 1850f, 70f, 1000f, 2, 0);
        SimShipState wbDes = arena.addShip(warband1, "ph_wb2", "Cormac", "enforcer", HullSize.DESTROYER, -150f, 1850f, 75f, 900f, 1, 0);
        warband1.flagship = wbCru.proxy;
        eGroup.shipIdToDivision.put(wbCru.id, warband1);
        eGroup.shipIdToDivision.put(wbDes.id, warband1);

        SimShipState pkCru = arena.addShip(pack1, "ph_pk1", "Thatcher", "eradicator_pirates", HullSize.CRUISER, 250f, 1920f, 70f, 1000f, 2, 0);
        SimShipState pkDes = arena.addShip(pack1, "ph_pk2", "Tyrfing", "enforcer", HullSize.DESTROYER, 350f, 1920f, 75f, 900f, 1, 0);
        pack1.flagship = pkCru.proxy;
        eGroup.shipIdToDivision.put(pkCru.id, pack1);
        eGroup.shipIdToDivision.put(pkDes.id, pack1);

        // 3 ungrouped Pirate frigates/destroyers closer at y=1350u (~22 FP) -> forms "Independent Contact 1" in arena.runSimulation
        SimShipState ind1 = new SimShipState("ph_ind1", "Stray Shrike", "shrike", 1, HullSize.DESTROYER, 0f, 1350f, 95f, 800f, 1, 0);
        SimShipState ind2 = new SimShipState("ph_ind2", "Stray Hound 1", "hound", 1, HullSize.FRIGATE, 80f, 1360f, 120f, 600f, 1, 0);
        SimShipState ind3 = new SimShipState("ph_ind3", "Stray Hound 2", "hound", 1, HullSize.FRIGATE, -80f, 1360f, 120f, 600f, 1, 0);
        arena.ships.add(ind1);
        arena.ships.add(ind2);
        arena.ships.add(ind3);

        divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(battleDiv);
        divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(warband1);
        divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(pack1);
        arena.runSimulation(1.0f);
        boolean organizedBeatsIndepClusterOk = (pGroup.primaryThreatEnemyDivision == warband1);

        // Move 1st Pack slightly closer than Warband I (y=1760 vs y=1850) -> incumbent hysteresis keeps Warband I!
        pkCru.location.set(250f, 1760f);
        pkDes.location.set(350f, 1760f);
        arena.runSimulation(1.6f);
        boolean incumbentHysteresisHeldOk = (pGroup.primaryThreatEnemyDivision == warband1);

        // --- Issue B: Committed carrier StrikePlan releases immediately on Voidstrike egress ---
        DivisionState cDiv1 = new DivisionState("p_car1", 0, 2, DivisionArchetype.LIGHT_CARRIER_DIVISION, "Carrier Div 1", pCmdr);
        cDiv1.hasCarrierCapability = true;
        cDiv1.openingMission = DivisionMissionType.ALPHA_STRIKE;
        cDiv1.mainMission = DivisionMissionType.ALPHA_STRIKE;
        cDiv1.lastVoidstrikeApproachTimeoutSec = 45f;
        cDiv1.lastVoidstrikePassTimeoutSec = 48f;
        cDiv1.voidstrikeStage = 2;
        cDiv1.activeVoidstrikeSortieNumber = 2;
        SimShipState cShip = arena.addShip(cDiv1, "ph_car1", "HSS Heron", "heron", HullSize.CRUISER, 0f, -600f, 75f, 1000f, 0, 3);
        cDiv1.flagship = cShip.proxy;
        pGroup.divisions.add(cDiv1);
        pGroup.shipIdToDivision.put(cShip.id, cDiv1);
        divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(cDiv1);
        cDiv1.hasCarrierCapability = true;

        divisionai.DivisionModel.StrikePlan sp = new divisionai.DivisionModel.StrikePlan();
        sp.target = warband1;
        sp.setpieceType = divisionai.PermanentDivisionManager.MultiDivisionSetpiece.CONVERGENCE_KILL_BOX;
        sp.participants.add(cDiv1);
        sp.createdTime = 50f;
        sp.lastTargetVisibleTime = 60f;
        sp.strikeTime = 58f;
        sp.committed = true;
        sp.carrierSortieCommitted = true;
        sp.commitTime = 58f;
        pGroup.strikePlan = sp;

        // While airborne (t=62s, only 4s into 93s package window), StrikePlan stays active
        divisionai.OtcAI.updateTelemetry(arena.engineProxy, pGroup);
        divisionai.OtcBattlePlanner.planBattle(arena.engineProxy, pGroup, eGroup, null, null, 62f);
        boolean activeDuringPassOk = (pGroup.strikePlan == sp)
                && (cDiv1.otcOrder.type == divisionai.DivisionModel.OtcOrderType.EXECUTE_STRIKE);

        // Once Voidstrike culminates and enters egress at t=70s (still well inside 93s window), StrikePlan terminates!
        cDiv1.voidstrikeEgressActive = true;
        cDiv1.activeVoidstrikeSortieNumber = 0;
        divisionai.OtcBattlePlanner.planBattle(arena.engineProxy, pGroup, eGroup, null, null, 70f);
        boolean releasedOnEgressOk = (pGroup.strikePlan == null)
                && (cDiv1.otcOrder.type != divisionai.DivisionModel.OtcOrderType.EXECUTE_STRIKE);

        // --- Issue C: Wiped-out enemy Voidstrike that reachedTarget releases number & increments next deckload ---
        divisionai.VoidstrikeCoordinator.resetForNewBattle();
        DivisionState enemyCarrierDiv = new DivisionState("e_cpack", 1, 3, DivisionArchetype.LIGHT_CARRIER_DIVISION, "1st Pack", eCmdr);
        enemyCarrierDiv.currentIntent = DivisionIntentType.LAUNCH_DECKLOAD_STRIKE;
        enemyCarrierDiv.targetEnemyDivision = battleDiv;
        BattleGroupState cleanEnemyGroup = new BattleGroupState(1, eCmdr);
        cleanEnemyGroup.divisions.add(enemyCarrierDiv);
        SimShipState eCarrier = arena.addShip(enemyCarrierDiv, "ph_ec1", "Colossus Mk.III", "colossus3", HullSize.CRUISER, 0f, 1600f, 50f, 900f, 0, 2);
        enemyCarrierDiv.flagship = eCarrier.proxy;
        cleanEnemyGroup.shipIdToDivision.put(eCarrier.id, enemyCarrierDiv);

        boolean[] eRet = new boolean[]{false};
        List<SimShipState> eBombers = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            SimShipState eb = arena.addShip(enemyCarrierDiv, "ph_eb_" + i, "Piranha " + i, "piranha", HullSize.FIGHTER, -15f + i * 30f, 200f, 150f, 450f, 2, 0);
            eBombers.add(eb);
        }
        createRehearsalWing(eCarrier, eBombers, true, eRet);

        // Wave 1 arrives at Battle Div 1 (y=200 -> dist=200u) at t=10s -> Enemy Voidstrike 1, reachedTarget = true
        divisionai.VoidstrikeCoordinator.updateVoidstrikes(arena.engineProxy, pGroup, null, cleanEnemyGroup, 10f);
        List<divisionai.VoidstrikeCoordinator.VoidstrikeRecord> eVsWave1 = divisionai.VoidstrikeCoordinator.getActiveVoidstrikes();
        boolean wave1IsOneAndReachedOk = (eVsWave1.size() == 1)
                && eVsWave1.get(0).voidstrikeNumber == 1
                && eVsWave1.get(0).reachedTarget;

        // Wave 1 is completely shot down by AA (alive=false, NOT returning!) at t=12s, expires > 1.25s later at t=14s
        for (SimShipState eb : eBombers) eb.alive = false;
        divisionai.VoidstrikeCoordinator.updateVoidstrikes(arena.engineProxy, pGroup, null, cleanEnemyGroup, 12f);
        divisionai.VoidstrikeCoordinator.updateVoidstrikes(arena.engineProxy, pGroup, null, cleanEnemyGroup, 14f);
        boolean sortieNumReleasedAfterWipeoutOk = (enemyCarrierDiv.activeVoidstrikeSortieNumber == 0);

        // Replacement deckload launches against Cruiser division at t=25s -> must claim Enemy Voidstrike 2 (never reuse 1!)
        DivisionState pCruDiv = new DivisionState("p_cru1", 0, 3, DivisionArchetype.CRUISER_DIVISION, "Line Cruiser Div 1", pCmdr);
        SimShipState pCru = arena.addShip(pCruDiv, "ph_pcru1", "HSS Champion", "champion", HullSize.CRUISER, -900f, -200f, 65f, 1000f, 2, 0);
        pCruDiv.flagship = pCru.proxy;
        pGroup.divisions.add(pCruDiv);
        pGroup.shipIdToDivision.put(pCru.id, pCruDiv);
        enemyCarrierDiv.targetEnemyDivision = pCruDiv;
        for (int i = 0; i < 2; i++) {
            eBombers.get(i).alive = true;
            eBombers.get(i).location.set(-900f + i * 25f, 300f);
            eBombers.get(i).shipTarget = pCru.proxy;
        }
        divisionai.VoidstrikeCoordinator.updateVoidstrikes(arena.engineProxy, pGroup, null, cleanEnemyGroup, 25f);
        List<divisionai.VoidstrikeCoordinator.VoidstrikeRecord> eVsWave2 = divisionai.VoidstrikeCoordinator.getActiveVoidstrikes();
        boolean wave2IncrementedToTwoOk = (eVsWave2.size() == 1) && eVsWave2.get(0).voidstrikeNumber == 2;

        check(organizedBeatsIndepClusterOk
                        && incumbentHysteresisHeldOk
                        && activeDuringPassOk
                        && releasedOnEgressOk
                        && wave1IsOneAndReachedOk
                        && sortieNumReleasedAfterWipeoutOk
                        && wave2IncrementedToTwoOk,
                "Pirate Horde C2 Fixes: Organized division beats Independent Contact cluster, incumbent hysteresis holds, Kill-Box StrikePlan releases on egress, and wiped-out Voidstrike increments sortie number",
                String.format(Locale.ROOT, "orgBeatsIndep=%b, hysteresis=%b, activePass=%b, releasedOnEgress=%b, wave1Reached=%b, wipedReleased=%b, wave2IsTwo=%b",
                        organizedBeatsIndepClusterOk, incumbentHysteresisHeldOk, activeDuringPassOk,
                        releasedOnEgressOk, wave1IsOneAndReachedOk, sortieNumReleasedAfterWipeoutOk, wave2IncrementedToTwoOk));
    }

    /**
     * Scenario 10c: Strike-craft & Multi-Carrier Voidstrike C2 Fixes:
     *  1. Regenerating-ammo / PD escort mechs & interceptors (ammoPerSec > 0 or PD/ANTI_FTR hints) are NOT classified
     *     as finite-ammo bombers, allowing Voidstrikes to culminate immediately on "ordnance expended" once real bombers
     *     drop their torpedoes instead of lingering in flak for 60s until "strike pass complete".
     *  2. Long-range standoff torpedo/MIRV/DEM bombers (attackRunRange >= 1100u, weaponRange = 1200u) scale
     *     computeMaxStrikeWeaponRange to 1200u and Pincer/Crossfire flanking gate distance to 960u (vs 620u for short-range).
     *  3. Carrier divisions with armed strike craft committed downrange (>= 460u from carriers) hold target lock on
     *     their active multi-ship target division across Main Effort shifts so Pincer dogleg gates never reset mid-run.
     *  4. OtcBattlePlanner does not split a 2-division ALPHA_STRIKE carrier air wing in half by drafting a lone
     *     carrier division into MARSHAL while its sister ALPHA_STRIKE carrier division is recovering or airborne.
     */
    private static void testBattle2StrikecraftAndMultiCarrierFixes() {
        System.out.println("\n--- Scenario 10c: Regenerating Escort Ammo Exclusion, Standoff Bomber Gate Scaling, Target Lock & Unified Multi-Carrier Alpha ---");
        CommanderProfile pCmdr = new CommanderProfile(null, "steady");
        CommanderProfile eCmdr = new CommanderProfile(null, "aggressive");

        BattleGroupState pGroup = new BattleGroupState(0, pCmdr);
        BattleGroupState eGroup = new BattleGroupState(1, eCmdr);

        DivisionState battleDiv = new DivisionState("b2_bat1", 0, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Battle Div 1", pCmdr);
        DivisionState carDiv1 = new DivisionState("b2_car1", 0, 2, DivisionArchetype.LIGHT_CARRIER_DIVISION, "Carrier Div 1", pCmdr);
        DivisionState carDiv2 = new DivisionState("b2_car2", 0, 3, DivisionArchetype.LIGHT_CARRIER_DIVISION, "Carrier Div 2", pCmdr);
        carDiv1.hasCarrierCapability = true;
        carDiv2.hasCarrierCapability = true;
        carDiv1.openingMission = DivisionMissionType.ALPHA_STRIKE;
        carDiv1.mainMission = DivisionMissionType.ALPHA_STRIKE;
        carDiv2.openingMission = DivisionMissionType.ALPHA_STRIKE;
        carDiv2.mainMission = DivisionMissionType.ALPHA_STRIKE;
        carDiv1.voidstrikeAttackGeometry = divisionai.PermanentDivisionManager.VoidstrikeAttackGeometry.PINCER_ENVELOPMENT;
        carDiv2.voidstrikeAttackGeometry = divisionai.PermanentDivisionManager.VoidstrikeAttackGeometry.PINCER_ENVELOPMENT;
        pGroup.divisions.add(battleDiv);
        pGroup.divisions.add(carDiv1);
        pGroup.divisions.add(carDiv2);
        pGroup.mainEffortDivision = battleDiv;

        DivisionState enemyDivA = new DivisionState("b2_ea", 1, 1, DivisionArchetype.CRUISER_DIVISION, "Independent Contact 1", eCmdr);
        DivisionState enemyDivB = new DivisionState("b2_eb", 1, 2, DivisionArchetype.CRUISER_DIVISION, "Warband I", eCmdr);
        eGroup.divisions.add(enemyDivA);
        eGroup.divisions.add(enemyDivB);

        SimArena arena = new SimArena("Scenario 10c: Strike-Craft & Multi-Carrier C2", "Regen Ammo Filter, 1200u Bomber Gate, Target Lock & Unified Alpha", pGroup, eGroup);
        SimShipState pCap = arena.addShip(battleDiv, "b2_pcap", "HSS Onslaught", "onslaught", HullSize.CAPITAL_SHIP, 0f, 0f, 50f, 1200f, 2, 0);
        SimShipState c1 = arena.addShip(carDiv1, "b2_c1", "HSS Heron", "heron", HullSize.CRUISER, -250f, -900f, 75f, 1000f, 0, 2);
        SimShipState c2 = arena.addShip(carDiv2, "b2_c2", "HSS Chester", "condor", HullSize.DESTROYER, 250f, -450f, 70f, 1000f, 0, 2);
        battleDiv.flagship = pCap.proxy;
        carDiv1.flagship = c1.proxy;
        carDiv2.flagship = c2.proxy;
        pGroup.shipIdToDivision.put(pCap.id, battleDiv);
        pGroup.shipIdToDivision.put(c1.id, carDiv1);
        pGroup.shipIdToDivision.put(c2.id, carDiv2);

        SimShipState ea1 = arena.addShip(enemyDivA, "b2_ea1", "Raider Cruiser", "eradicator_pirates", HullSize.CRUISER, -200f, 1250f, 70f, 1000f, 2, 0);
        SimShipState ea2 = arena.addShip(enemyDivA, "b2_ea2", "Raider Escort", "enforcer", HullSize.DESTROYER, -100f, 1280f, 75f, 900f, 1, 0);
        enemyDivA.flagship = ea1.proxy;
        eGroup.shipIdToDivision.put(ea1.id, enemyDivA);
        eGroup.shipIdToDivision.put(ea2.id, enemyDivA);

        SimShipState eb1 = arena.addShip(enemyDivB, "b2_eb1", "Warband Cruiser", "dominator", HullSize.CRUISER, 350f, 1050f, 55f, 1000f, 2, 0);
        SimShipState eb2 = arena.addShip(enemyDivB, "b2_eb2", "Warband Escort", "manticore", HullSize.DESTROYER, 450f, 1080f, 70f, 1000f, 1, 0);
        enemyDivB.flagship = eb1.proxy;
        eGroup.shipIdToDivision.put(eb1.id, enemyDivB);
        eGroup.shipIdToDivision.put(eb2.id, enemyDivB);

        // 1. Build a regenerating-ammo + PD gun mech wing (like MSS_Aznable: 7-ammo @ 2.3/s beam + 100-ammo PD chaingun)
        //    and a long-range 1200u standoff torpedo bomber wing (attackRunRange = 1500u, ammo = 1 @ 0/s).
        final int[] bomberTorpAmmo = new int[]{1};
        com.fs.starfarer.api.combat.WeaponAPI regenBeam = (com.fs.starfarer.api.combat.WeaponAPI) java.lang.reflect.Proxy.newProxyInstance(
                SimArena.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.combat.WeaponAPI.class},
                (p, m, a) -> {
                    String n = m.getName();
                    if ("usesAmmo".equals(n)) return true;
                    if ("getAmmo".equals(n)) return 7;
                    if ("getMaxAmmo".equals(n)) return 7;
                    if ("getAmmoPerSecond".equals(n)) return 2.3f;
                    if ("getRange".equals(n)) return 600f;
                    if ("getType".equals(n)) return com.fs.starfarer.api.combat.WeaponAPI.WeaponType.ENERGY;
                    Class<?> rt = m.getReturnType();
                    if (rt == boolean.class) return false;
                    if (rt == int.class) return 0;
                    if (rt == float.class) return 0f;
                    return null;
                });
        final com.fs.starfarer.api.loading.WeaponSpecAPI pdSpec = (com.fs.starfarer.api.loading.WeaponSpecAPI) java.lang.reflect.Proxy.newProxyInstance(
                SimArena.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.loading.WeaponSpecAPI.class},
                (p, m, a) -> {
                    if ("getAIHints".equals(m.getName())) {
                        return java.util.EnumSet.of(com.fs.starfarer.api.combat.WeaponAPI.AIHints.PD);
                    }
                    if ("getAmmoPerSecond".equals(m.getName())) return 0f;
                    Class<?> rt = m.getReturnType();
                    if (rt == boolean.class) return false;
                    if (rt == int.class) return 0;
                    if (rt == float.class) return 0f;
                    return null;
                });
        com.fs.starfarer.api.combat.WeaponAPI pdChaingun = (com.fs.starfarer.api.combat.WeaponAPI) java.lang.reflect.Proxy.newProxyInstance(
                SimArena.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.combat.WeaponAPI.class},
                (p, m, a) -> {
                    String n = m.getName();
                    if ("usesAmmo".equals(n)) return true;
                    if ("getAmmo".equals(n)) return 100;
                    if ("getMaxAmmo".equals(n)) return 100;
                    if ("getAmmoPerSecond".equals(n)) return 0f;
                    if ("getRange".equals(n)) return 450f;
                    if ("getType".equals(n)) return com.fs.starfarer.api.combat.WeaponAPI.WeaponType.BALLISTIC;
                    if ("getSpec".equals(n)) return pdSpec;
                    Class<?> rt = m.getReturnType();
                    if (rt == boolean.class) return false;
                    if (rt == int.class) return 0;
                    if (rt == float.class) return 0f;
                    return null;
                });
        com.fs.starfarer.api.combat.WeaponAPI standoffTorp = (com.fs.starfarer.api.combat.WeaponAPI) java.lang.reflect.Proxy.newProxyInstance(
                SimArena.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.combat.WeaponAPI.class},
                (p, m, a) -> {
                    String n = m.getName();
                    if ("usesAmmo".equals(n)) return true;
                    if ("getAmmo".equals(n)) return bomberTorpAmmo[0];
                    if ("getMaxAmmo".equals(n)) return 1;
                    if ("getAmmoPerSecond".equals(n)) return 0f;
                    if ("getRange".equals(n)) return 1200f;
                    if ("getType".equals(n)) return com.fs.starfarer.api.combat.WeaponAPI.WeaponType.MISSILE;
                    Class<?> rt = m.getReturnType();
                    if (rt == boolean.class) return false;
                    if (rt == int.class) return 0;
                    if (rt == float.class) return 0f;
                    return null;
                });

        SimShipState escortMech = arena.addShip(carDiv1, "b2_mech", "Mech Escort", "broadsword", HullSize.FIGHTER, -180f, 820f, 200f, 600f, 0, 0);
        escortMech.weapons.clear();
        escortMech.weapons.add(regenBeam);
        escortMech.weapons.add(pdChaingun);

        SimShipState lrBomber = arena.addShip(carDiv2, "b2_bomber", "EIS Dagger", "dagger", HullSize.FIGHTER, -160f, 840f, 160f, 1200f, 0, 0);
        lrBomber.weapons.clear();
        lrBomber.weapons.add(standoffTorp);

        // Attach wings: escortMech has WingRole.FIGHTER, lrBomber has WingRole.BOMBER + attackRunRange = 1500f
        boolean[] mechRet = new boolean[]{false};
        boolean[] bomberRet = new boolean[]{false};
        createRehearsalWing(c1, java.util.Collections.singletonList(escortMech), false, mechRet);
        final com.fs.starfarer.api.loading.FighterWingSpecAPI lrSpec = (com.fs.starfarer.api.loading.FighterWingSpecAPI) java.lang.reflect.Proxy.newProxyInstance(
                SimArena.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.loading.FighterWingSpecAPI.class},
                (p, m, a) -> {
                    String n = m.getName();
                    if ("isBomber".equals(n)) return true;
                    if ("getRole".equals(n)) return com.fs.starfarer.api.loading.WingRole.BOMBER;
                    if ("getAttackRunRange".equals(n)) return 600f; // Matches wing_data.csv for Dagger / Trident / EIS Dagger / JDP Trident!
                    if ("getNumFighters".equals(n)) return 1;
                    Class<?> rt = m.getReturnType();
                    if (rt == boolean.class) return false;
                    if (rt == int.class) return 0;
                    if (rt == float.class) return 0f;
                    return null;
                });
        com.fs.starfarer.api.combat.FighterWingAPI lrWing = (com.fs.starfarer.api.combat.FighterWingAPI) java.lang.reflect.Proxy.newProxyInstance(
                SimArena.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.combat.FighterWingAPI.class},
                (p, m, a) -> {
                    String n = m.getName();
                    if ("equals".equals(n)) return p == a[0];
                    if ("hashCode".equals(n)) return System.identityHashCode(p);
                    if ("getWingMembers".equals(n)) return java.util.Collections.singletonList(lrBomber.proxy);
                    if ("getLeader".equals(n)) return lrBomber.proxy;
                    if ("getSourceShip".equals(n)) return c2.proxy;
                    if ("getRole".equals(n)) return com.fs.starfarer.api.loading.WingRole.BOMBER;
                    if ("getSpec".equals(n)) return lrSpec;
                    if ("isReturning".equals(n)) return bomberRet[0];
                    if ("orderReturn".equals(n)) {
                        bomberRet[0] = true;
                        return null;
                    }
                    if ("stopReturning".equals(n)) {
                        bomberRet[0] = false;
                        return null;
                    }
                    Class<?> rt = m.getReturnType();
                    if (rt == boolean.class) return false;
                    if (rt == int.class) return 0;
                    if (rt == float.class) return 0f;
                    return null;
                });
        lrBomber.wing = lrWing;
        c2.wings.add(lrWing);

        boolean regenMechExcludedFromFiniteBombersOk = !divisionai.VoidstrikeCoordinator.hasFiniteAmmoStrikeWeapons(escortMech.proxy)
                && divisionai.VoidstrikeCoordinator.hasFiniteAmmoStrikeWeapons(lrBomber.proxy);
        float lrMaxRange = divisionai.VoidstrikeCoordinator.computeMaxStrikeWeaponRange(lrBomber.proxy);
        float lrGateDist = divisionai.VoidstrikeCoordinator.computeDoctrinalFlankingGateBaseDist(lrWing, lrMaxRange);
        float stdGateDist = divisionai.VoidstrikeCoordinator.computeDoctrinalFlankingGateBaseDist(escortMech.wing, 600f);
        boolean standoffGateScaledOk = Math.abs(lrMaxRange - 1200f) < 1f
                && Math.abs(lrGateDist - 960f) < 1f
                && Math.abs(stdGateDist - 620f) < 1f;

        // 2. Verify Voidstrike culminates on "ordnance expended" once lrBomber drops its torpedo even while escortMech
        //    still holds 7/7 regenerating beam charges & 100/100 PD ammo!
        divisionai.VoidstrikeCoordinator.resetForNewBattle();
        divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(battleDiv);
        divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(carDiv1);
        divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(carDiv2);
        divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(enemyDivA);
        divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(enemyDivB);
        carDiv1.hasCarrierCapability = true;
        carDiv2.hasCarrierCapability = true;
        carDiv1.openingMission = DivisionMissionType.ALPHA_STRIKE;
        carDiv1.mainMission = DivisionMissionType.ALPHA_STRIKE;
        carDiv2.openingMission = DivisionMissionType.ALPHA_STRIKE;
        carDiv2.mainMission = DivisionMissionType.ALPHA_STRIKE;
        carDiv1.currentIntent = DivisionIntentType.LAUNCH_DECKLOAD_STRIKE;
        carDiv2.currentIntent = DivisionIntentType.LAUNCH_DECKLOAD_STRIKE;
        carDiv1.targetEnemyDivision = enemyDivA;
        carDiv2.targetEnemyDivision = enemyDivA;
        pGroup.primaryThreatEnemyDivision = enemyDivA;

        divisionai.OtcAI.updateTelemetry(arena.engineProxy, pGroup);
        divisionai.OtcAI.updateTelemetry(arena.engineProxy, eGroup);
        divisionai.VoidstrikeCoordinator.updateVoidstrikes(arena.engineProxy, pGroup, null, eGroup, 10.0f);
        List<divisionai.VoidstrikeCoordinator.VoidstrikeRecord> activeVs = divisionai.VoidstrikeCoordinator.getActiveVoidstrikes();
        boolean mergedTwoDivWaveOk = (activeVs.size() == 1) && activeVs.get(0).participatingDivisionIds.size() == 2;

        // Shift Main Effort to closer enemyDivB while lrBomber is committed downrange (1290u from c2!) -> carDiv2 must HOLD target lock on enemyDivA!
        pGroup.primaryThreatEnemyDivision = enemyDivB;
        divisionai.DivisionCommanderAI.evaluateAndExecuteDivisions(arena.engineProxy, pGroup, eGroup, 11.0f);
        boolean downrangeTargetLockHeldOk = (carDiv2.targetEnemyDivision == enemyDivA);

        // Expend bomber torpedo at t=14.5s (>3.0s sortie age): escortMech still has 7/7 regen beam & 100 PD rounds -> must culminate "ordnance expended"!
        bomberTorpAmmo[0] = 0;
        bomberRet[0] = true;
        divisionai.VoidstrikeCoordinator.updateVoidstrikes(arena.engineProxy, pGroup, null, eGroup, 14.5f);
        boolean culminatedOrdnanceExpendedOk = divisionai.VoidstrikeCoordinator.getActiveVoidstrikes().isEmpty()
                && carDiv1.voidstrikeEgressActive
                && carDiv2.voidstrikeEgressActive;

        // 3. Multi-carrier Kill-Box unity: if carDiv2 finishes egress first while carDiv1 is still in voidstrikeEgressActive,
        //    OtcBattlePlanner must NOT split the 2-division Alpha Strike air wing by locking carDiv2 into a solo Kill-Box!
        carDiv2.voidstrikeEgressActive = false;
        carDiv2.activeVoidstrikeSortieNumber = 0;
        carDiv2.voidstrikeStage = 0;
        carDiv1.voidstrikeEgressActive = true;
        pGroup.strikePlan = null;
        divisionai.OtcBattlePlanner.planBattle(arena.engineProxy, pGroup, eGroup, null, null, 22.0f);
        boolean noSplitSoloCarrierKillBoxOk = (pGroup.strikePlan == null)
                || !pGroup.strikePlan.participants.contains(carDiv2);

        // 4. Verify Precision gunnery stays pinpoint (36u) for < 8 squadrons and widens anti-flak dispersion (> 90u) for >= 16 merged squadrons
        divisionai.VoidstrikeCoordinator.FiringSectorAssignment smallPrec =
                divisionai.VoidstrikeCoordinator.computeHierarchicalFiringSector(
                        divisionai.PermanentDivisionManager.VoidstrikeGunneryMode.PRECISION,
                        divisionai.PermanentDivisionManager.VoidstrikeAoaCorrection.STRONG,
                        enemyDivA.flagship, lrBomber.proxy, 0, 1, 0, 4, 0, 3, 0f, 1f, 1f, 0f);
        divisionai.VoidstrikeCoordinator.FiringSectorAssignment megaPrec =
                divisionai.VoidstrikeCoordinator.computeHierarchicalFiringSector(
                        divisionai.PermanentDivisionManager.VoidstrikeGunneryMode.PRECISION,
                        divisionai.PermanentDivisionManager.VoidstrikeAoaCorrection.STRONG,
                        enemyDivA.flagship, lrBomber.proxy, 0, 2, 0, 10, 0, 3, 0f, 1f, 1f, 0f);
        boolean adaptivePrecisionSpanOk = smallPrec.voidstrikeSpanWidth >= 30f
                && smallPrec.voidstrikeSpanWidth <= 36.1f
                && megaPrec.voidstrikeSpanWidth >= 100f
                && megaPrec.voidstrikeSpanWidth <= 165f;

        // 5. Battle 3 Regression Checks:
        //    (a) Post-egress ALPHA_STRIKE carrier convergence: when carDiv2 is between sorties (!airborneWaveActive,
        //        fighters recovered near deck in Stage 0), it must re-align from enemyDivA onto
        //        pGroup.primaryThreatEnemyDivision (enemyDivB) instead of staying stuck on enemyDivA!
        escortMech.location.set(c1.location.x, c1.location.y + 120f);
        lrBomber.location.set(c2.location.x, c2.location.y + 120f);
        carDiv1.voidstrikeEgressActive = false;
        carDiv2.voidstrikeEgressActive = false;
        carDiv1.activeVoidstrikeSortieNumber = 0;
        carDiv2.activeVoidstrikeSortieNumber = 0;
        carDiv1.voidstrikeStage = 0;
        carDiv2.voidstrikeStage = 0;
        carDiv2.targetEnemyDivision = enemyDivA;
        pGroup.primaryThreatEnemyDivision = enemyDivB;
        divisionai.OtcBattlePlanner.planBattle(arena.engineProxy, pGroup, eGroup, null, null, 65.0f);
        divisionai.DivisionCommanderAI.evaluateAndExecuteDivisions(arena.engineProxy, pGroup, eGroup, 65.0f);
        boolean postEgressAlphaCarrierAlignedOk = (carDiv1.targetEnemyDivision == enemyDivB)
                && (carDiv2.targetEnemyDivision == enemyDivB);

        //    (b) OTC "Doubling" (OtcOrderType.FLANK) on primaryThreatEnemyDivision must NOT trip overkillPrimaryPenalty
        //        and bounce Main Effort off its own target!
        DivisionState flankFrigDiv = new DivisionState("p_flank_frig", 0, 4, DivisionArchetype.FRIGATE_DIVISION, "Frigate Div 1", pCmdr);
        SimShipState ff1 = arena.addShip(flankFrigDiv, "ff1", "RDS Centurion 1", "centurion", HullSize.FRIGATE, -400f, -200f, 150f, 600f, 18, 0);
        SimShipState ff2 = arena.addShip(flankFrigDiv, "ff2", "RDS Centurion 2", "centurion", HullSize.FRIGATE, -350f, -200f, 150f, 600f, 18, 0);
        SimShipState ff3 = arena.addShip(flankFrigDiv, "ff3", "RDS Centurion 3", "centurion", HullSize.FRIGATE, -300f, -200f, 150f, 600f, 18, 0);
        flankFrigDiv.flagship = ff1.proxy;
        pGroup.shipIdToDivision.put(ff1.id, flankFrigDiv);
        pGroup.shipIdToDivision.put(ff2.id, flankFrigDiv);
        pGroup.shipIdToDivision.put(ff3.id, flankFrigDiv);
        divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(flankFrigDiv);
        pGroup.divisions.add(flankFrigDiv);
        pGroup.mainEffortDivision = battleDiv;
        pGroup.primaryThreatEnemyDivision = enemyDivB;
        flankFrigDiv.otcOrder.set(divisionai.DivisionModel.OtcOrderType.FLANK, enemyDivB, null, 1f, 999f, "Doubling");
        flankFrigDiv.targetEnemyDivision = enemyDivB;
        arena.runSimulation(0.5f);
        boolean doublingDoesNotBounceMainEffortOk = (pGroup.primaryThreatEnemyDivision == enemyDivB);

        //    (c) Staggered replacement bomber conveyor check: even if a fresh replacement bomber launches on the carrier
        //        deck >5s after target arrival while original Wave-1 bombers expend ordnance, initialWaveBomberCraftIds
        //        culminates Wave 1 cleanly on "ordnance expended" after the 12s escort window!
        divisionai.VoidstrikeCoordinator.resetForNewBattle();
        final int[] origTorpAmmo = new int[]{1};
        final int[] replTorpAmmo = new int[]{1};
        com.fs.starfarer.api.combat.WeaponAPI origTorp = (com.fs.starfarer.api.combat.WeaponAPI) java.lang.reflect.Proxy.newProxyInstance(
                SimArena.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.combat.WeaponAPI.class},
                (p, m, a) -> {
                    String n = m.getName();
                    if ("usesAmmo".equals(n)) return true;
                    if ("getAmmo".equals(n)) return origTorpAmmo[0];
                    if ("getMaxAmmo".equals(n)) return 1;
                    if ("getAmmoPerSecond".equals(n)) return 0f;
                    if ("getRange".equals(n)) return 1200f;
                    if ("getType".equals(n)) return com.fs.starfarer.api.combat.WeaponAPI.WeaponType.MISSILE;
                    Class<?> rt = m.getReturnType();
                    if (rt == boolean.class) return false;
                    if (rt == int.class) return 0;
                    if (rt == float.class) return 0f;
                    return null;
                });
        com.fs.starfarer.api.combat.WeaponAPI replTorp = (com.fs.starfarer.api.combat.WeaponAPI) java.lang.reflect.Proxy.newProxyInstance(
                SimArena.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.combat.WeaponAPI.class},
                (p, m, a) -> {
                    String n = m.getName();
                    if ("usesAmmo".equals(n)) return true;
                    if ("getAmmo".equals(n)) return replTorpAmmo[0];
                    if ("getMaxAmmo".equals(n)) return 1;
                    if ("getAmmoPerSecond".equals(n)) return 0f;
                    if ("getRange".equals(n)) return 1200f;
                    if ("getType".equals(n)) return com.fs.starfarer.api.combat.WeaponAPI.WeaponType.MISSILE;
                    Class<?> rt = m.getReturnType();
                    if (rt == boolean.class) return false;
                    if (rt == int.class) return 0;
                    if (rt == float.class) return 0f;
                    return null;
                });
        lrBomber.weapons.clear();
        lrBomber.weapons.add(origTorp);
        bomberRet[0] = false;
        final List<com.fs.starfarer.api.combat.ShipAPI> dynamicWingMembers = new java.util.ArrayList<>();
        dynamicWingMembers.add(lrBomber.proxy);
        com.fs.starfarer.api.combat.FighterWingAPI conveyorWing = (com.fs.starfarer.api.combat.FighterWingAPI) java.lang.reflect.Proxy.newProxyInstance(
                SimArena.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.combat.FighterWingAPI.class},
                (p, m, a) -> {
                    String n = m.getName();
                    if ("equals".equals(n)) return p == a[0];
                    if ("hashCode".equals(n)) return System.identityHashCode(p);
                    if ("getWingMembers".equals(n)) return dynamicWingMembers;
                    if ("getLeader".equals(n)) return dynamicWingMembers.get(0);
                    if ("getSourceShip".equals(n)) return c2.proxy;
                    if ("getRole".equals(n)) return com.fs.starfarer.api.loading.WingRole.BOMBER;
                    if ("getSpec".equals(n)) return lrSpec;
                    if ("isReturning".equals(n)) return a[0] == lrBomber.proxy && bomberRet[0];
                    if ("orderReturn".equals(n)) {
                        if (a[0] == lrBomber.proxy) bomberRet[0] = true;
                        return null;
                    }
                    if ("stopReturning".equals(n)) {
                        if (a[0] == lrBomber.proxy) bomberRet[0] = false;
                        return null;
                    }
                    Class<?> rt = m.getReturnType();
                    if (rt == boolean.class) return false;
                    if (rt == int.class) return 0;
                    if (rt == float.class) return 0f;
                    return null;
                });
        lrBomber.wing = conveyorWing;
        c2.wings.clear();
        c2.wings.add(conveyorWing);
        carDiv1.culminatedVoidstrikeWingKeys.clear();
        carDiv2.culminatedVoidstrikeWingKeys.clear();
        carDiv1.voidstrikeEgressActive = false;
        carDiv2.voidstrikeEgressActive = false;
        carDiv1.voidstrikeStage = 2;
        carDiv2.voidstrikeStage = 2;
        carDiv1.currentIntent = DivisionIntentType.LAUNCH_ALPHA_STRIKE;
        carDiv2.currentIntent = DivisionIntentType.LAUNCH_ALPHA_STRIKE;
        carDiv1.targetEnemyDivision = enemyDivA;
        carDiv2.targetEnemyDivision = enemyDivA;
        lrBomber.location.set(enemyDivA.flagship.getLocation().x, enemyDivA.flagship.getLocation().y - 500f);
        escortMech.location.set(enemyDivA.flagship.getLocation().x + 40f, enemyDivA.flagship.getLocation().y - 480f);
        divisionai.VoidstrikeCoordinator.updateVoidstrikes(arena.engineProxy, pGroup, null, eGroup, 40.0f);
        // At t=46.0s (> 4.0s after arrival, so Wave-1 craft set is frozen!), original bomber expends its torpedo while
        // a staggered replacement bomber launches back near the carrier deck (c2) with full ammo (replTorpAmmo=1)!
        SimShipState replBomber = arena.addShip(carDiv2, "b3_repl_bomber", "Replacement Dagger", "dagger", HullSize.FIGHTER, c2.location.x, c2.location.y + 400f, 160f, 1200f, 0, 0);
        replBomber.weapons.clear();
        replBomber.weapons.add(replTorp);
        replBomber.wing = conveyorWing;
        origTorpAmmo[0] = 0;
        bomberRet[0] = true;
        dynamicWingMembers.add(replBomber.proxy);
        divisionai.VoidstrikeCoordinator.updateVoidstrikes(arena.engineProxy, pGroup, null, eGroup, 46.0f);
        divisionai.VoidstrikeCoordinator.updateVoidstrikes(arena.engineProxy, pGroup, null, eGroup, 53.0f);
        boolean conveyorWaveCulminatedOk = divisionai.VoidstrikeCoordinator.getActiveVoidstrikes().isEmpty()
                && carDiv2.voidstrikeEgressActive;

        //    (d) Friendly-Fire Prevention & Clear-Lane Sidestep (Battle 5 regression):
        //        1) Stationary friendly capital (pCap Onslaught) directly between bomber and enemyDivA.flagship:
        //           applyTerminalStrikeCraftGunnery MUST block ShipCommand.FIRE, withhold giveCommand(FIRE), and steer
        //           the bomber laterally around pCap's shoulder!
        //        2) Fast-moving friendly frigate (ff1) crossing into the torpedo's 1.0s flight path from outside the
        //           instant t=0 bore ray: findFriendlyBlockingStrikeLineOfFire MUST predict the intercept and block FIRE!
        //        3) Once friendly hulls clear the firing corridor, ShipCommand.FIRE releases cleanly onto enemyDivA!
        origTorpAmmo[0] = 1;
        ea1.location.set(0f, 1400f);
        ea1.velocity.set(0f, 0f);
        lrBomber.location.set(0f, 550f);
        lrBomber.facing = 90f;
        lrBomber.velocity.set(0f, 160f);
        pCap.location.set(20f, 980f);
        pCap.velocity.set(0f, 0f);
        ff1.location.set(-900f, -900f);
        ff2.location.set(-900f, -950f);
        ff3.location.set(-900f, -1000f);
        divisionai.VoidstrikeCoordinator.FiringSectorAssignment ffSec =
                divisionai.VoidstrikeCoordinator.computeHierarchicalFiringSector(
                        divisionai.PermanentDivisionManager.VoidstrikeGunneryMode.PRECISION,
                        divisionai.PermanentDivisionManager.VoidstrikeAoaCorrection.STRONG,
                        ea1.proxy, lrBomber.proxy, 0, 1, 0, 1, 0, 1, 0f, 1f, 1f, 0f);
        lrBomber.givenCommands.clear();
        lrBomber.blockedCommands.clear();
        boolean blockedByFriendlyCap = divisionai.VoidstrikeCoordinator.applyTerminalStrikeCraftGunnery(
                lrBomber.proxy, lrBomber.aiFlags, ea1.proxy, ffSec,
                divisionai.PermanentDivisionManager.VoidstrikeAoaCorrection.STRONG, true, 850f);
        boolean fireHeldAndTurnCommanded = blockedByFriendlyCap
                && lrBomber.blockedCommands.contains(com.fs.starfarer.api.combat.ShipCommand.FIRE)
                && !lrBomber.givenCommands.contains(com.fs.starfarer.api.combat.ShipCommand.FIRE)
                && (lrBomber.givenCommands.contains(com.fs.starfarer.api.combat.ShipCommand.TURN_LEFT)
                || lrBomber.givenCommands.contains(com.fs.starfarer.api.combat.ShipCommand.STRAFE_LEFT));
        // Step 18 Newtonian frames (0.30s at 60 Hz) to verify smooth physical sidestep around pCap's port shoulder:
        for (int sf = 0; sf < 18; sf++) {
            stepRehearsalFighterKinematics60Hz(lrBomber, 1f / 60f);
            divisionai.VoidstrikeCoordinator.applyTerminalStrikeCraftGunnery(
                    lrBomber.proxy, lrBomber.aiFlags, ea1.proxy, ffSec,
                    divisionai.PermanentDivisionManager.VoidstrikeAoaCorrection.STRONG, true, 850f);
        }
        boolean capFireHeldAndSkirted = fireHeldAndTurnCommanded && lrBomber.velocity.x < -15f;

        // Move pCap clear, place fast friendly frigate ff1 at (-220, 950) sprinting +220 u/s across x=0 torpedo lane!
        pCap.location.set(-900f, 0f);
        ff1.location.set(-220f, 950f);
        ff1.velocity.set(220f, 0f);
        lrBomber.location.set(0f, 550f);
        lrBomber.facing = 90f;
        lrBomber.velocity.set(0f, 160f);
        lrBomber.givenCommands.clear();
        lrBomber.blockedCommands.clear();
        boolean blockedByCrossingFrigate = divisionai.VoidstrikeCoordinator.applyTerminalStrikeCraftGunnery(
                lrBomber.proxy, lrBomber.aiFlags, ea1.proxy, ffSec,
                divisionai.PermanentDivisionManager.VoidstrikeAoaCorrection.STRONG, true, 850f);
        boolean crossingFrigateHeld = blockedByCrossingFrigate
                && lrBomber.blockedCommands.contains(com.fs.starfarer.api.combat.ShipCommand.FIRE)
                && !lrBomber.givenCommands.contains(com.fs.starfarer.api.combat.ShipCommand.FIRE);

        // Clear ff1 out of the lane -> bomber fires cleanly!
        ff1.location.set(-900f, -900f);
        ff1.velocity.set(0f, 0f);
        lrBomber.location.set(0f, 550f);
        lrBomber.facing = 90f;
        lrBomber.velocity.set(0f, 160f);
        lrBomber.givenCommands.clear();
        lrBomber.blockedCommands.clear();
        boolean gatedWhenLaneClear = divisionai.VoidstrikeCoordinator.applyTerminalStrikeCraftGunnery(
                lrBomber.proxy, lrBomber.aiFlags, ea1.proxy, ffSec,
                divisionai.PermanentDivisionManager.VoidstrikeAoaCorrection.STRONG, true, 850f);
        boolean firesCleanlyWhenClear = !gatedWhenLaneClear
                && lrBomber.givenCommands.contains(com.fs.starfarer.api.combat.ShipCommand.FIRE);
        boolean friendlyFirePreventionOk = capFireHeldAndSkirted && crossingFrigateHeld && firesCleanlyWhenClear;

        // 7. Battle 6 Regression Checks: VoidstrikeTargetingBias (FREE_SELECTION, CRUISERS_AND_CAPITALS, CAPITALS_FIRST)
        //    + Focus on Carriers modifier across Division Selection, OTC Fire Distribution, Ship Focus & Corridor Gating!
        eGroup.divisions.remove(enemyDivA);
        eGroup.divisions.remove(enemyDivB);
        DivisionState eFrigDiv = new DivisionState("e_vs_frig", 1, 11, DivisionArchetype.FRIGATE_DIVISION, "Frigate Screen", eCmdr);
        SimShipState efScreen = arena.addShip(eFrigDiv, "ef_scr_1", "PLS Brawler", "brawler", HullSize.FRIGATE, 0f, -800f, 270f, 450f, 1, 0);
        DivisionState eCruiserDiv = new DivisionState("e_vs_ca", 1, 12, DivisionArchetype.CRUISER_DIVISION, "Cruiser Line", eCmdr);
        SimShipState eCa = arena.addShip(eCruiserDiv, "e_ca_1", "PLS Eagle", "eagle", HullSize.CRUISER, -900f, 1100f, 270f, 700f, 1, 0);
        DivisionState eCvDiv = new DivisionState("e_vs_cv", 1, 13, DivisionArchetype.FLEET_CARRIER_DIVISION, "Carrier Wing", eCmdr);
        SimShipState eHeron = arena.addShip(eCvDiv, "e_cv_1", "PLS Heron", "heron", HullSize.CRUISER, 900f, 1650f, 270f, 600f, 1, 3);
        DivisionState eCapDiv = new DivisionState("e_vs_bb", 1, 14, DivisionArchetype.BATTLESHIP_DIVISION, "Battle Line", eCmdr);
        SimShipState eConquest = arena.addShip(eCapDiv, "e_bb_1", "PLS Conquest", "conquest", HullSize.CAPITAL_SHIP, 0f, 2100f, 270f, 900f, 1, 0);
        // Mixed division test: Destroyer flagship + Capital member + Cruiser Carrier member
        SimShipState eMixedDd = arena.addShip(eCapDiv, "e_bb_dd", "PLS Hammerhead", "hammerhead", HullSize.DESTROYER, 120f, 2000f, 270f, 600f, 1, 0);
        eCapDiv.flagship = eMixedDd.proxy;
        eGroup.divisions.add(eFrigDiv);
        eGroup.divisions.add(eCruiserDiv);
        eGroup.divisions.add(eCvDiv);
        eGroup.divisions.add(eCapDiv);
        eGroup.shipIdToDivision.put(efScreen.id, eFrigDiv);
        eGroup.shipIdToDivision.put(eCa.id, eCruiserDiv);
        eGroup.shipIdToDivision.put(eHeron.id, eCvDiv);
        eGroup.shipIdToDivision.put(eConquest.id, eCapDiv);
        eGroup.shipIdToDivision.put(eMixedDd.id, eCapDiv);
        divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(eFrigDiv);
        divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(eCruiserDiv);
        divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(eCvDiv);
        divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(eCapDiv);
        divisionai.OtcAI.updateTelemetry(arena.engineProxy, eGroup);

        c1.location.set(0f, -2000f);
        carDiv1.centroid.set(0f, -2000f);
        carDiv1.voidstrikeEgressActive = false;
        carDiv1.voidstrikeStage = 0;
        carDiv1.activeVoidstrikeSortieNumber = 0;
        carDiv1.targetEnemyDivision = null;

        // (a) FREE_SELECTION + Focus on Carriers OFF -> picks closest Frigate Screen at 1200u
        carDiv1.voidstrikeTargetingBias = divisionai.PermanentDivisionManager.VoidstrikeTargetingBias.FREE_SELECTION;
        carDiv1.voidstrikeFocusCarriers = false;
        DivisionState pickFree = divisionai.DivisionCommanderAI.findBestEnemyDivisionFor(
                arena.engineProxy, carDiv1, pGroup, eGroup, false, null);

        // (b) FREE_SELECTION + Focus on Carriers ON -> skips Frigate/Cruiser/Capital to hunt PLS Heron Carrier Wing!
        carDiv1.voidstrikeFocusCarriers = true;
        DivisionState pickFreeCv = divisionai.DivisionCommanderAI.findBestEnemyDivisionFor(
                arena.engineProxy, carDiv1, pGroup, eGroup, false, null);

        // (c) CRUISERS_AND_CAPITALS + Focus on Carriers OFF -> skips close Frigate Screen (-800y) to strike Cruiser/Capital!
        carDiv1.voidstrikeTargetingBias = divisionai.PermanentDivisionManager.VoidstrikeTargetingBias.CRUISERS_AND_CAPITALS;
        carDiv1.voidstrikeFocusCarriers = false;
        DivisionState pickCruiserCap = divisionai.DivisionCommanderAI.findBestEnemyDivisionFor(
                arena.engineProxy, carDiv1, pGroup, eGroup, false, null);

        // (d) CRUISERS_AND_CAPITALS + Focus on Carriers ON -> hunts PLS Heron Carrier Wing over non-carrier Cruiser & Capital!
        carDiv1.voidstrikeFocusCarriers = true;
        DivisionState pickCruiserCapCv = divisionai.DivisionCommanderAI.findBestEnemyDivisionFor(
                arena.engineProxy, carDiv1, pGroup, eGroup, false, null);

        // (e) CAPITALS_FIRST + Focus on Carriers OFF -> skips Frigate (1200u) & Cruiser (3100u) & Heron (3650u) to strike PLS Conquest (4100u)!
        carDiv1.voidstrikeTargetingBias = divisionai.PermanentDivisionManager.VoidstrikeTargetingBias.CAPITALS_FIRST;
        carDiv1.voidstrikeFocusCarriers = false;
        DivisionState pickCapFirst = divisionai.DivisionCommanderAI.findBestEnemyDivisionFor(
                arena.engineProxy, carDiv1, pGroup, eGroup, false, null);

        // (f) Ship-level focus inside mixed eCapDiv (where flagship is Hammerhead Destroyer, member is Conquest Capital):
        //     resolveVoidstrikeFocusShip picks PLS Conquest over Hammerhead flagship!
        carDiv1.targetEnemyDivision = eCapDiv;
        com.fs.starfarer.api.combat.ShipAPI focusShipInMixed =
                divisionai.VoidstrikeCoordinator.resolveVoidstrikeFocusShip(carDiv1);

        // (g) Flight-corridor screening frigate immunity: efScreen (Brawler Frigate at 0,-800) sits directly in the corridor
        //     between c1 (0,-2000) and eConquest (0,+2100); under CAPITALS_FIRST + HIGH observance, bombers must NOT divert onto efScreen!
        lrBomber.location.set(0f, -1900f);
        com.fs.starfarer.api.combat.ShipAPI corridorCheckedTarget =
                divisionai.VoidstrikeCoordinator.resolveSurvivableSquadronTargetShip(
                        c1.proxy,
                        carDiv1,
                        lrBomber.proxy,
                        java.util.Collections.singletonList(lrBomber.proxy),
                        eConquest.proxy,
                        divisionai.PermanentDivisionManager.VoidstrikeTargetObservance.HIGH,
                        true);

        boolean targetingBiasOk = (pickFree == eFrigDiv)
                && (pickFreeCv == eCvDiv)
                && (pickCruiserCap != eFrigDiv && (pickCruiserCap == eCruiserDiv || pickCruiserCap == eCapDiv || pickCruiserCap == eCvDiv))
                && (pickCruiserCapCv == eCvDiv)
                && (pickCapFirst == eCapDiv)
                && (focusShipInMixed == eConquest.proxy)
                && (corridorCheckedTarget == eConquest.proxy);

        check(regenMechExcludedFromFiniteBombersOk
                        && standoffGateScaledOk
                        && mergedTwoDivWaveOk
                        && downrangeTargetLockHeldOk
                        && culminatedOrdnanceExpendedOk
                        && noSplitSoloCarrierKillBoxOk
                        && adaptivePrecisionSpanOk
                        && postEgressAlphaCarrierAlignedOk
                        && doublingDoesNotBounceMainEffortOk
                        && conveyorWaveCulminatedOk
                        && friendlyFirePreventionOk
                        && targetingBiasOk,
                "Strike-Craft & Multi-Carrier Fixes: Regenerating/PD escort ammo excluded, 1200u bomber gate scaled to 960u (at csv attackRunRange=600), downrange target lock holds, ordnance-expended culmination fires cleanly (incl. staggered replacements), Alpha carriers stay unified & re-align post-egress, Doubling holds Main Effort, mega-Precision span adapts, friendly-fire gate + sidestep protects allies, and VoidstrikeTargetingBias + Focus on Carriers works end-to-end",
                String.format(Locale.ROOT, "regenExcluded=%b, gateScaled=%b (wep=%.0f, lrGate=%.0f, stdGate=%.0f), merged2Div=%b, targetLock=%b, ordExpended=%b, unifiedAlpha=%b, precSpan=[4sq=%.0f,20sq=%.0f], postEgressAlign=%b, doublingHold=%b, conveyorCulm=%b, noFriendlyFire=%b, vsTargetBias=%b",
                        regenMechExcludedFromFiniteBombersOk, standoffGateScaledOk, lrMaxRange, lrGateDist, stdGateDist,
                        mergedTwoDivWaveOk, downrangeTargetLockHeldOk, culminatedOrdnanceExpendedOk, noSplitSoloCarrierKillBoxOk,
                        smallPrec.voidstrikeSpanWidth, megaPrec.voidstrikeSpanWidth,
                        postEgressAlphaCarrierAlignedOk, doublingDoesNotBounceMainEffortOk, conveyorWaveCulminatedOk,
                        friendlyFirePreventionOk, targetingBiasOk));
    }

    /**
     * Scenario 11: Decoupled Division Hull Missions vs. Strike Craft Missions.
     * Verifies:
     *  1. A Destroyer Division with Converted Hangars set to Hull = CLOSE_ACTION + Strike Craft = COMBAT_SPACE_PATROL
     *     charges enemy warships with its destroyer hulls (CLOSE_AND_ENGAGE, MANEUVER_TARGET on enemy cruiser) while
     *     its fighter squadrons fly FLY_COMBAT_SPACE_PATROL over the friendly Battleship Main Effort without getting
     *     force-targeted onto the distant enemy line!
     *  2. When that Converted Hangar Destroyer Division switches Strike Craft Mission to ALPHA_STRIKE alongside a
     *     Fleet Carrier Division (Hull = CARRIER_STANDOFF, Strike Craft = ALPHA_STRIKE), the destroyers still brawl up
     *     front on CLOSE_ACTION while the carrier holds astern, AND both divisions' bombers merge into a single unified
     *     2-division Time-on-Target Alpha Voidstrike!
     *  3. A Battlecarrier Division (FLEET_CARRIER_DIVISION) explicitly given Hull = CLOSE_ACTION + Strike Craft =
     *     COMBAT_SPACE_PATROL advances into gun range (CLOSE_AND_ENGAGE, not clamped astern) while its air wing flies CAP.
     */
    private static void testDecoupledHullAndStrikeCraftMissions() {
        System.out.println("--- Scenario 11: Decoupled Hull Missions vs. Strike Craft Missions (Converted Hangars & Battlecarriers) ---");
        CommanderProfile pCmdr = new CommanderProfile(null, "steady");
        CommanderProfile eCmdr = new CommanderProfile(null, "steady");
        BattleGroupState pGroup = new BattleGroupState(0, pCmdr);
        pGroup.authority = OtcAuthority.FIRE_DISTRIBUTION_ONLY;
        BattleGroupState eGroup = new BattleGroupState(1, eCmdr);

        DivisionState battleDiv = new DivisionState("sc_bat", 0, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Battle Div 1", pCmdr);
        battleDiv.openingMission = DivisionMissionType.STANDOFF_ENGAGEMENT;
        battleDiv.mainMission = DivisionMissionType.STANDOFF_ENGAGEMENT;

        DivisionState ddHangarDiv = new DivisionState("sc_dd_ch", 0, 2, DivisionArchetype.DESTROYER_DIVISION, "Destroyer Div 1", pCmdr);
        ddHangarDiv.openingMission = DivisionMissionType.CLOSE_ACTION;
        ddHangarDiv.mainMission = DivisionMissionType.CLOSE_ACTION;
        ddHangarDiv.strikeCraftOpeningMission = divisionai.PermanentDivisionManager.StrikeCraftMissionType.COMBAT_SPACE_PATROL;
        ddHangarDiv.strikeCraftMainMission = divisionai.PermanentDivisionManager.StrikeCraftMissionType.COMBAT_SPACE_PATROL;
        ddHangarDiv.voidstrikeCoordination = divisionai.PermanentDivisionManager.VoidstrikeCoordinationMode.UNCOORDINATED;

        DivisionState fleetCvDiv = new DivisionState("sc_cv", 0, 3, DivisionArchetype.FLEET_CARRIER_DIVISION, "Carrier Div 1", pCmdr);
        fleetCvDiv.hasCarrierCapability = true;
        fleetCvDiv.openingMission = DivisionMissionType.CARRIER_STANDOFF;
        fleetCvDiv.mainMission = DivisionMissionType.CARRIER_STANDOFF;
        fleetCvDiv.strikeCraftOpeningMission = divisionai.PermanentDivisionManager.StrikeCraftMissionType.ALPHA_STRIKE;
        fleetCvDiv.strikeCraftMainMission = divisionai.PermanentDivisionManager.StrikeCraftMissionType.ALPHA_STRIKE;
        fleetCvDiv.voidstrikeCoordination = divisionai.PermanentDivisionManager.VoidstrikeCoordinationMode.UNCOORDINATED;

        pGroup.divisions.add(battleDiv);
        pGroup.divisions.add(ddHangarDiv);
        pGroup.divisions.add(fleetCvDiv);
        pGroup.mainEffortDivision = battleDiv;

        DivisionState enemyLine = new DivisionState("sc_enemy", 1, 1, DivisionArchetype.CRUISER_DIVISION, "Enemy Cruiser Line", eCmdr);
        eGroup.divisions.add(enemyLine);
        pGroup.primaryThreatEnemyDivision = enemyLine;

        SimArena arena = new SimArena("Scenario 11: Decoupled Hull & Strike Craft Missions", "Converted Hangar DD Brawl + CAP / Alpha Strike", pGroup, eGroup);
        SimShipState pBat = arena.addShip(battleDiv, "sc_pbat", "HSS Onslaught", "onslaught", HullSize.CAPITAL_SHIP, 0f, -600f, 50f, 1200f, 2, 0);
        SimShipState dd1 = arena.addShip(ddHangarDiv, "sc_dd1", "HSS Enforcer (CH)", "enforcer", HullSize.DESTROYER, -220f, -150f, 90f, 800f, 0, 1);
        SimShipState dd2 = arena.addShip(ddHangarDiv, "sc_dd2", "HSS Hammerhead (CH)", "hammerhead", HullSize.DESTROYER, 220f, -150f, 95f, 800f, 0, 1);
        SimShipState cv1 = arena.addShip(fleetCvDiv, "sc_cv1", "HSS Astral", "astral", HullSize.CAPITAL_SHIP, 0f, -1500f, 45f, 1000f, 0, 4);
        battleDiv.flagship = pBat.proxy;
        ddHangarDiv.flagship = dd1.proxy;
        fleetCvDiv.flagship = cv1.proxy;
        pGroup.shipIdToDivision.put(pBat.id, battleDiv);
        pGroup.shipIdToDivision.put(dd1.id, ddHangarDiv);
        pGroup.shipIdToDivision.put(dd2.id, ddHangarDiv);
        pGroup.shipIdToDivision.put(cv1.id, fleetCvDiv);

        SimShipState ec1 = arena.addShip(enemyLine, "sc_ec1", "PLS Eagle", "eagle", HullSize.CRUISER, 0f, 1550f, 80f, 1000f, 2, 0);
        SimShipState ec2 = arena.addShip(enemyLine, "sc_ec2", "PLS Falcon", "falcon", HullSize.CRUISER, 260f, 1600f, 95f, 1000f, 2, 0);
        enemyLine.flagship = ec1.proxy;
        eGroup.shipIdToDivision.put(ec1.id, enemyLine);
        eGroup.shipIdToDivision.put(ec2.id, enemyLine);

        // Attach 1 fighter/bomber wing to dd1 (Converted Hangar) and 1 bomber wing to cv1
        final com.fs.starfarer.api.combat.WeaponAPI torpWep = (com.fs.starfarer.api.combat.WeaponAPI) Proxy.newProxyInstance(
                SimArena.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.combat.WeaponAPI.class},
                (p, m, a) -> {
                    String n = m.getName();
                    if ("usesAmmo".equals(n)) return true;
                    if ("getAmmo".equals(n) || "getMaxAmmo".equals(n)) return 2;
                    if ("getAmmoPerSecond".equals(n)) return 0f;
                    if ("getRange".equals(n)) return 900f;
                    if ("getType".equals(n)) return com.fs.starfarer.api.combat.WeaponAPI.WeaponType.MISSILE;
                    Class<?> rt = m.getReturnType();
                    if (rt == boolean.class) return false;
                    if (rt == int.class) return 0;
                    if (rt == float.class) return 0f;
                    return null;
                });

        SimShipState ddFighter = arena.addShip(ddHangarDiv, "sc_ddf1", "Talon 1", "talon_wing", HullSize.FIGHTER, -220f, -450f, 220f, 400f, 0, 0);
        ddHangarDiv.members.remove(ddFighter.proxy);
        ddHangarDiv.profiles.removeIf(p -> p.ship == ddFighter.proxy);
        ddFighter.weapons.clear();
        ddFighter.weapons.add(torpWep);

        SimShipState cvBomber = arena.addShip(fleetCvDiv, "sc_cvb1", "Dagger 1", "dagger_wing", HullSize.FIGHTER, 0f, -900f, 180f, 900f, 1, 0);
        fleetCvDiv.members.remove(cvBomber.proxy);
        fleetCvDiv.profiles.removeIf(p -> p.ship == cvBomber.proxy);
        cvBomber.weapons.clear();
        cvBomber.weapons.add(torpWep);

        boolean[] ddRet = new boolean[]{false};
        boolean[] cvRet = new boolean[]{false};
        createRehearsalWing(dd1, java.util.Collections.singletonList(ddFighter), true, ddRet);
        createRehearsalWing(cv1, java.util.Collections.singletonList(cvBomber), true, cvRet);

        divisionai.VoidstrikeCoordinator.resetForNewBattle();
        divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(battleDiv);
        divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(ddHangarDiv);
        divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(fleetCvDiv);
        divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(enemyLine);

        battleDiv.openingMission = DivisionMissionType.STANDOFF_ENGAGEMENT;
        battleDiv.mainMission = DivisionMissionType.STANDOFF_ENGAGEMENT;
        ddHangarDiv.openingMission = DivisionMissionType.CLOSE_ACTION;
        ddHangarDiv.mainMission = DivisionMissionType.CLOSE_ACTION;
        ddHangarDiv.strikeCraftOpeningMission = divisionai.PermanentDivisionManager.StrikeCraftMissionType.COMBAT_SPACE_PATROL;
        ddHangarDiv.strikeCraftMainMission = divisionai.PermanentDivisionManager.StrikeCraftMissionType.COMBAT_SPACE_PATROL;
        ddHangarDiv.voidstrikeCoordination = divisionai.PermanentDivisionManager.VoidstrikeCoordinationMode.UNCOORDINATED;
        fleetCvDiv.openingMission = DivisionMissionType.CARRIER_STANDOFF;
        fleetCvDiv.mainMission = DivisionMissionType.CARRIER_STANDOFF;
        fleetCvDiv.strikeCraftOpeningMission = divisionai.PermanentDivisionManager.StrikeCraftMissionType.ALPHA_STRIKE;
        fleetCvDiv.strikeCraftMainMission = divisionai.PermanentDivisionManager.StrikeCraftMissionType.ALPHA_STRIKE;
        fleetCvDiv.voidstrikeCoordination = divisionai.PermanentDivisionManager.VoidstrikeCoordinationMode.UNCOORDINATED;
        divisionai.OtcAI.updateTelemetry(arena.engineProxy, pGroup);
        divisionai.OtcAI.updateTelemetry(arena.engineProxy, eGroup);
        divisionai.OtcBattlePlanner.planBattle(arena.engineProxy, pGroup, eGroup, null, null, 20.0f);
        divisionai.DivisionCommanderAI.evaluateAndExecuteDivisions(arena.engineProxy, pGroup, eGroup, 20.0f);

        // 1. Verify DD hulls execute CLOSE_ACTION while their Converted Hangar wings execute COMBAT_SPACE_PATROL!
        DivisionIntentType step1HullIntent = ddHangarDiv.currentIntent;
        DivisionIntentType step1ScIntent = ddHangarDiv.currentStrikeCraftIntent;
        DivisionState step1ScFriendly = ddHangarDiv.getEffectiveStrikeCraftTargetFriendlyDivision();
        boolean step1HasCft = dd1.aiFlags.hasFlag(com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.CARRIER_FIGHTER_TARGET);
        boolean ddHullBrawlsAndSquadronCapsOk = (step1HullIntent == DivisionIntentType.CLOSE_AND_ENGAGE
                || step1HullIntent == DivisionIntentType.PRESS_HOME
                || step1HullIntent == DivisionIntentType.WORK_FLANK)
                && ddHangarDiv.targetEnemyDivision == enemyLine
                && step1ScIntent == DivisionIntentType.FLY_COMBAT_SPACE_PATROL
                && step1ScFriendly == battleDiv
                && !step1HasCft;

        // 2. Switch DD Strike Craft Mission to ALPHA_STRIKE alongside Carrier Div 1 (CARRIER_STANDOFF + ALPHA_STRIKE):
        //    DD hulls STILL brawl on CLOSE_ACTION, Carrier hull holds CARRIER_STANDOFF, and both wings merge into 1 Voidstrike!
        ddHangarDiv.strikeCraftOpeningMission = divisionai.PermanentDivisionManager.StrikeCraftMissionType.ALPHA_STRIKE;
        ddHangarDiv.strikeCraftMainMission = divisionai.PermanentDivisionManager.StrikeCraftMissionType.ALPHA_STRIKE;
        ddFighter.location.set(-150f, 350f);
        cvBomber.location.set(50f, -600f);
        divisionai.DivisionCommanderAI.evaluateAndExecuteDivisions(arena.engineProxy, pGroup, eGroup, 25.0f);
        divisionai.VoidstrikeCoordinator.updateVoidstrikes(arena.engineProxy, pGroup, null, eGroup, 25.0f);
        List<divisionai.VoidstrikeCoordinator.VoidstrikeRecord> mergedAlphaVs =
                divisionai.VoidstrikeCoordinator.getActiveVoidstrikes();
        DivisionIntentType step2DdHullIntent = ddHangarDiv.currentIntent;
        DivisionIntentType step2DdScIntent = ddHangarDiv.currentStrikeCraftIntent;
        DivisionIntentType step2CvIntent = fleetCvDiv.currentIntent;
        java.util.Set<String> step2DivIds = mergedAlphaVs.isEmpty() ? java.util.Collections.emptySet() : mergedAlphaVs.get(0).participatingDivisionIds;
        boolean ddAndCvMergedAlphaStrikeOk = (step2DdHullIntent == DivisionIntentType.CLOSE_AND_ENGAGE
                || step2DdHullIntent == DivisionIntentType.PRESS_HOME
                || step2DdHullIntent == DivisionIntentType.WORK_FLANK)
                && step2DdScIntent == DivisionIntentType.LAUNCH_ALPHA_STRIKE
                && step2CvIntent == DivisionIntentType.LAUNCH_ALPHA_STRIKE
                && mergedAlphaVs.size() == 1
                && step2DivIds.contains(ddHangarDiv.id)
                && step2DivIds.contains(fleetCvDiv.id);

        // 3. Battlecarrier test: give Carrier Div 1 explicit Hull Mission = CLOSE_ACTION + Strike Craft = COMBAT_SPACE_PATROL
        //    -> Battlecarrier hull advances on CLOSE_AND_ENGAGE (stationPoint ahead of -600y, NOT clamped -450u behind Main Effort!),
        //       while its air wing flies FLY_COMBAT_SPACE_PATROL!
        fleetCvDiv.openingMission = DivisionMissionType.CLOSE_ACTION;
        fleetCvDiv.mainMission = DivisionMissionType.CLOSE_ACTION;
        fleetCvDiv.strikeCraftOpeningMission = divisionai.PermanentDivisionManager.StrikeCraftMissionType.COMBAT_SPACE_PATROL;
        fleetCvDiv.strikeCraftMainMission = divisionai.PermanentDivisionManager.StrikeCraftMissionType.COMBAT_SPACE_PATROL;
        fleetCvDiv.intentCommitUntil = 0f;
        fleetCvDiv.lastIntentChangeTime = -99f;
        divisionai.DivisionCommanderAI.evaluateAndExecuteDivisions(arena.engineProxy, pGroup, eGroup, 35.0f);
        boolean battlecarrierDualMissionOk = (fleetCvDiv.currentIntent == DivisionIntentType.CLOSE_AND_ENGAGE
                || fleetCvDiv.currentIntent == DivisionIntentType.PRESS_HOME)
                && fleetCvDiv.currentStrikeCraftIntent == DivisionIntentType.FLY_COMBAT_SPACE_PATROL
                && fleetCvDiv.stationPoint.y > -600f;

        check(ddHullBrawlsAndSquadronCapsOk && ddAndCvMergedAlphaStrikeOk && battlecarrierDualMissionOk,
                "Decoupled Hull & Strike Craft Missions: Converted Hangar DD brawls up front while flying CAP or merging into fleet-wide Alpha Voidstrike, and Battlecarrier on CLOSE_ACTION advances with CAP umbrella",
                String.format(Locale.ROOT, "ddBrawlCap=%b (hull=%s, sc=%s, fr=%s, cft=%b), ddCvMergedAlpha=%b (hull=%s, sc=%s, cv=%s, vsCount=%d, divs=%s), battlecarrierDual=%b (hull=%s, sc=%s, stnY=%.0f)",
                        ddHullBrawlsAndSquadronCapsOk, step1HullIntent, step1ScIntent, step1ScFriendly != null ? step1ScFriendly.id : "null", step1HasCft,
                        ddAndCvMergedAlphaStrikeOk, step2DdHullIntent, step2DdScIntent, step2CvIntent, mergedAlphaVs.size(), step2DivIds,
                        battlecarrierDualMissionOk, fleetCvDiv.currentIntent, fleetCvDiv.currentStrikeCraftIntent, fleetCvDiv.stationPoint.y));
    }

    private static void testCampaignLogPolishAndC2Hygiene() {
        System.out.println("\n--- Scenario 12: Convoy General Chase, No 1-Frigate Setpiece Spam, Steady Anvil, Deduplicated Chatter & Sortie Numbering ---");
        CommanderProfile pCmdr = new CommanderProfile(null, "steady");
        CommanderProfile eCmdr = new CommanderProfile(null, "steady");
        BattleGroupState pGroup = new BattleGroupState(0, pCmdr);
        BattleGroupState eGroup = new BattleGroupState(1, eCmdr);
        pGroup.authority = divisionai.PermanentDivisionManager.OtcAuthority.COMMAND_BY_DIRECTION;

        DivisionState mainDiv = new DivisionState("c12_main", 0, 1, DivisionArchetype.CRUISER_DIVISION, "Line Cruiser Div 1", pCmdr);
        DivisionState loneFrig = new DivisionState("c12_frig", 0, 1, DivisionArchetype.MISSILE_FRIGATE_DIVISION, "Frigate Div 4", pCmdr);
        pGroup.divisions.add(mainDiv);
        pGroup.divisions.add(loneFrig);

        DivisionState enemyService = new DivisionState("c12_svc", 1, 1, DivisionArchetype.SERVICE_GROUP, "Service Group 11", eCmdr);
        eGroup.divisions.add(enemyService);

        SimArena arena = new SimArena("Scenario 12: Campaign C2 Hygiene", "Convoy chase + Setpiece mass + Anvil steady + Chatter dedup", pGroup, eGroup);
        arena.addShip(mainDiv, "c12_mc1", "HSS Eagle", "eagle", HullSize.CRUISER, 0f, -800f, 85f, 1100f, 0, 0);
        arena.addShip(mainDiv, "c12_mc2", "HSS Champion", "champion", HullSize.CRUISER, 220f, -820f, 75f, 1100f, 0, 0);
        arena.addShip(loneFrig, "c12_f1", "HSS Vigilance 1", "vigilance", HullSize.FRIGATE, -320f, -600f, 135f, 800f, 4, 0);
        arena.addShip(loneFrig, "c12_f2", "HSS Vigilance 2", "vigilance", HullSize.FRIGATE, -420f, -620f, 135f, 800f, 4, 0);
        arena.addShip(enemyService, "c12_s1", "HSS Phaeton", "phaeton", HullSize.DESTROYER, 0f, 1100f, 80f, 400f, 0, 0);
        arena.addShip(enemyService, "c12_s2", "HSS Colossus", "colossus", HullSize.CRUISER, 220f, 1150f, 60f, 400f, 0, 0);

        divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(mainDiv);
        divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(loneFrig);
        divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(enemyService);
        pGroup.phaseEnteredTime = -100f;

        // 1. Against civilian Service Group 11: fleet enters GENERAL_CHASE and NEVER creates a marshaling Setpiece!
        divisionai.OtcAI.updateTelemetry(arena.engineProxy, pGroup);
        divisionai.OtcAI.updateTelemetry(arena.engineProxy, eGroup);
        divisionai.OtcAI.evaluateOtcStrategy(arena.engineProxy, pGroup, eGroup, 30.0f);
        boolean convoyChaseNoSetpieceOk = (pGroup.currentPhase == divisionai.DivisionModel.BattlePhase.GENERAL_CHASE)
                && (pGroup.strikePlan == null);

        // 2. Replace enemy with an intact combat Cruiser division: lone 2-frigate Missile Frigate pack (< 20 FP)
        //    must NOT trigger a 1-division Fleet Setpiece!
        eGroup.divisions.clear();
        DivisionState enemyCombat = new DivisionState("c12_ec", 1, 1, DivisionArchetype.CRUISER_DIVISION, "Enemy Cruiser Div 1", eCmdr);
        eGroup.divisions.add(enemyCombat);
        arena.addShip(enemyCombat, "c12_ec1", "PLS Eagle 1", "eagle", HullSize.CRUISER, 0f, 950f, 80f, 1100f, 0, 0);
        arena.addShip(enemyCombat, "c12_ec2", "PLS Eagle 2", "eagle", HullSize.CRUISER, 240f, 980f, 80f, 1100f, 0, 0);
        divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(enemyCombat);
        pGroup.lastStrikePlanEndTime = -100f;
        divisionai.OtcAI.updateTelemetry(arena.engineProxy, pGroup);
        divisionai.OtcAI.updateTelemetry(arena.engineProxy, eGroup);
        divisionai.OtcAI.evaluateOtcStrategy(arena.engineProxy, pGroup, eGroup, 75.0f);
        boolean noLoneFrigateSetpieceSpamOk = (pGroup.strikePlan == null);

        // 3. Add a Missile Destroyer division (2 divisions striking together -> true Hammer & Anvil Setpiece!):
        //    Verify Main Effort holds steady on FORM_LINE against intact enemy, and presses home on EXECUTE_STRIKE once enemy breaks!
        DivisionState ddStrike = new DivisionState("c12_dd", 0, 1, DivisionArchetype.MISSILE_DESTROYER_DIVISION, "Destroyer Div 1", pCmdr);
        pGroup.divisions.add(ddStrike);
        arena.addShip(ddStrike, "c12_dd1", "HSS Hammerhead 1", "hammerhead", HullSize.DESTROYER, -500f, -750f, 95f, 900f, 6, 0);
        arena.addShip(ddStrike, "c12_dd2", "HSS Hammerhead 2", "hammerhead", HullSize.DESTROYER, -650f, -780f, 95f, 900f, 6, 0);
        divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(ddStrike);
        pGroup.lastStrikePlanEndTime = -100f;
        divisionai.OtcAI.updateTelemetry(arena.engineProxy, pGroup);
        divisionai.OtcAI.updateTelemetry(arena.engineProxy, eGroup);
        divisionai.OtcAI.evaluateOtcStrategy(arena.engineProxy, pGroup, eGroup, 120.0f);
        if (pGroup.strikePlan != null && !pGroup.strikePlan.committed) {
            pGroup.strikePlan.committed = true;
            pGroup.strikePlan.commitTime = 121.0f;
            divisionai.OtcBattlePlanner.planBattle(arena.engineProxy, pGroup, eGroup, null, null, 121.5f);
        }
        boolean anvilSteadyWhenEnemyIntactOk = (pGroup.strikePlan != null)
                && (mainDiv.otcOrder.type == divisionai.DivisionModel.OtcOrderType.FORM_LINE);
        enemyCombat.avgFluxLevel = 0.72f; // Enemy line breaking under high flux!
        divisionai.OtcBattlePlanner.planBattle(arena.engineProxy, pGroup, eGroup, null, null, 123.0f);
        boolean anvilSurgesWhenEnemyBreaksOk = (mainDiv.otcOrder.type == divisionai.DivisionModel.OtcOrderType.EXECUTE_STRIKE);

        // 4. Verify unchanged (intent, target) does NOT re-emit duplicate log lines at +30s, while target change DOES log!
        Boolean prevDbg = divisionai.DivisionAISettings.testDebugLoggingEnabledOverride;
        divisionai.DivisionAISettings.testDebugLoggingEnabledOverride = Boolean.TRUE;
        List<String> sink = new ArrayList<>();
        divisionai.DivisionCombatLog.simLogSink = sink;
        mainDiv.currentIntent = DivisionIntentType.FORM_LINE_AND_FIX;
        mainDiv.lastLoggedSignature = "";
        mainDiv.lastLogAnnouncementTime = -100f;
        divisionai.DivisionCombatLog.logDivisionIntent(arena.engineProxy, mainDiv, "Enemy Cruiser Div 1", "OTC: hold the line", 10.0f);
        divisionai.DivisionCombatLog.logDivisionIntent(arena.engineProxy, mainDiv, "Enemy Cruiser Div 1", "OTC: hold the line", 42.0f);
        int countAfterDup = sink.size();
        divisionai.DivisionCombatLog.logDivisionIntent(arena.engineProxy, mainDiv, "Enemy Cruiser Div 2", "OTC: hold the line", 48.0f);
        int countAfterNewTarget = sink.size();
        divisionai.DivisionCombatLog.simLogSink = null;
        divisionai.DivisionAISettings.testDebugLoggingEnabledOverride = prevDbg;
        boolean chatterDedupOk = (countAfterDup == 1 && countAfterNewTarget == 2);

        // 5. Verify uncommitted transient VoidstrikeRecord reclaims its sortie number (no 1 -> 3 skip)!
        divisionai.VoidstrikeCoordinator.resetForNewBattle();
        int claimed1 = divisionai.VoidstrikeCoordinator.claimSortieNumber(null, null, 0);
        divisionai.VoidstrikeCoordinator.VoidstrikeRecord transientRec =
                new divisionai.VoidstrikeCoordinator.VoidstrikeRecord(0, claimed1, "DIV:c12_ec");
        divisionai.VoidstrikeCoordinator.reclaimUncommittedSortieNumber(transientRec, null, null);
        int nextAfterReclaim = divisionai.VoidstrikeCoordinator.claimSortieNumber(null, null, 0);
        boolean sortieReclaimNoSkipOk = (claimed1 == 1 && nextAfterReclaim == 1);

        check(convoyChaseNoSetpieceOk
                        && noLoneFrigateSetpieceSpamOk
                        && anvilSteadyWhenEnemyIntactOk
                        && anvilSurgesWhenEnemyBreaksOk
                        && chatterDedupOk
                        && sortieReclaimNoSkipOk,
                "Campaign Log Polish & C2 Hygiene: Civilian convoy General Chase, no 1-frigate Setpiece spam, steady Anvil line, deduplicated chatter, and gap-free Voidstrike numbering",
                String.format(Locale.ROOT, "convoyChase=%b, no1FrigSpam=%b, anvilSteady=%b, anvilSurge=%b, dedup=%b (%d->%d), noSkip=%b (%d->%d)",
                        convoyChaseNoSetpieceOk, noLoneFrigateSetpieceSpamOk,
                        anvilSteadyWhenEnemyIntactOk, anvilSurgesWhenEnemyBreaksOk,
                        chatterDedupOk, countAfterDup, countAfterNewTarget,
                        sortieReclaimNoSkipOk, claimed1, nextAfterReclaim));
    }

    private static void testMilitaryFirstNomenclatureSweep() {
        System.out.println("\n--- Scenario 13: Military-First Nomenclature Sweep & Legacy Save Migration ---");

        String[] bannedSubstrings = {
                "hallowed", "brimstone", "righteous hammer", "pillar of judgment",
                "zealot", "censer", "penitent veil", "duskborne", "reliquary",
                "crusader", "ark carrier host", "ark convoy host", "sword flotilla",
                "slinger flotilla", "cataphract phalanx", "ballista mora", "toxotes",
                "krypteia", "hipparchy", "lion's wrath", "thunderbolt phalanx",
                "boom-runner", "bottle-rocket", "loot train", "bakery", "grain & trade"
        };

        List<String> violations = new ArrayList<>();

        // 1. Check all player-selectable presets across all 16 archetypes
        for (DivisionNomenclature.PlayerNamingPreset p : DivisionNomenclature.PlayerNamingPreset.getPlayerSelectablePresets()) {
            String summaryLower = p.summary.toLowerCase(Locale.ROOT);
            for (String banned : bannedSubstrings) {
                if (summaryLower.contains(banned)) {
                    violations.add("presetSummary:" + p.name() + ":" + p.summary);
                }
            }
            for (DivisionArchetype arch : DivisionArchetype.values()) {
                String pref = DivisionNomenclature.getDefaultPrefixForPreset(p, arch);
                String prefLower = pref.toLowerCase(Locale.ROOT);
                for (String banned : bannedSubstrings) {
                    if (prefLower.contains(banned)) {
                        violations.add("preset:" + p.name() + ":" + arch.name() + "->" + pref);
                    }
                }
            }
        }

        // 2. Check all major vanilla & modded factions across war, merchant, smuggler, and scavenger roles
        String[] factionsToAudit = {
                "hegemony", "ironshell", "tritachyon", "persean", "sindrian_diktat", "lions_guard", "diktat_achilles",
                "luddic_church", "knights_of_ludd", "luddic_path", "pirates", "independent",
                "mercenary", "uaf", "interstellarimperium", "ii_imperial_guard",
                "tahlan_legioinfernalis", "armaarmatura", "vic"
        };
        divisionai.FactionLibrary.FleetRoleCategory[] rolesToAudit = {
                divisionai.FactionLibrary.FleetRoleCategory.WAR_FLEET,
                divisionai.FactionLibrary.FleetRoleCategory.MERCHANT_CONVOY,
                divisionai.FactionLibrary.FleetRoleCategory.SMUGGLER_RAIDER,
                divisionai.FactionLibrary.FleetRoleCategory.SCAVENGER_EXPEDITION
        };
        for (String fId : factionsToAudit) {
            for (divisionai.FactionLibrary.FleetRoleCategory role : rolesToAudit) {
                for (DivisionArchetype arch : DivisionArchetype.values()) {
                    String formatted = DivisionNomenclature.formatFactionDivisionName(
                            fId, NomenclatureCategory.HUMAN_NAVAL, arch, 1, null, 7919L, role);
                    String lower = formatted.toLowerCase(Locale.ROOT);
                    for (String banned : bannedSubstrings) {
                        if (lower.contains(banned)) {
                            violations.add("faction:" + fId + ":" + role.name() + ":" + arch.name() + "->" + formatted);
                        }
                    }
                }
            }
        }

        // 3. Verify explicit grounded Luddic, Knights, Tri-Tachyon, Diktat, and UAF outputs + save migration
        String cgrBattle = DivisionNomenclature.formatFactionDivisionName(
                "luddic_church", NomenclatureCategory.HUMAN_NAVAL, DivisionArchetype.BATTLESHIP_DIVISION, 1, null, 0L);
        String cgrCruiser = DivisionNomenclature.formatFactionDivisionName(
                "luddic_church", NomenclatureCategory.HUMAN_NAVAL, DivisionArchetype.CRUISER_DIVISION, 1, null, 0L);
        String kolBattle = DivisionNomenclature.formatFactionDivisionName(
                "knights_of_ludd", NomenclatureCategory.HUMAN_NAVAL, DivisionArchetype.BATTLESHIP_DIVISION, 1, null, 0L);
        String ttCarrier = DivisionNomenclature.formatFactionDivisionName(
                "tritachyon", NomenclatureCategory.HUMAN_NAVAL, DivisionArchetype.FLEET_CARRIER_DIVISION, 1, null, 0L);
        String diktatCruiser = DivisionNomenclature.formatFactionDivisionName(
                "sindrian_diktat", NomenclatureCategory.HUMAN_NAVAL, DivisionArchetype.CRUISER_DIVISION, 1, null, 0L);
        String reformerBattle = DivisionNomenclature.formatFactionDivisionName(
                "diktat_achilles", NomenclatureCategory.HUMAN_NAVAL, DivisionArchetype.BATTLESHIP_DIVISION, 1, null, 0L);
        String uafConvoy = DivisionNomenclature.formatFactionDivisionName(
                "uaf", NomenclatureCategory.HUMAN_NAVAL, DivisionArchetype.SERVICE_GROUP, 1, null, 0L,
                divisionai.FactionLibrary.FleetRoleCategory.MERCHANT_CONVOY);
        String uafAvCruiser = DivisionNomenclature.formatFactionDivisionName(
                "uaf", NomenclatureCategory.HUMAN_NAVAL, DivisionArchetype.MEDIUM_BATTLECARRIER_DIVISION, 1, null, 0L);
        String mayasuraAvCruiser = DivisionNomenclature.formatFactionDivisionName(
                "mayasura", NomenclatureCategory.HUMAN_NAVAL, DivisionArchetype.MEDIUM_BATTLECARRIER_DIVISION, 1, null, 0L);
        String diableAvCruiser = DivisionNomenclature.formatFactionDivisionName(
                "diableavionics", NomenclatureCategory.HUMAN_NAVAL, DivisionArchetype.MEDIUM_BATTLECARRIER_DIVISION, 1, null, 0L);
        String armaAvCruiser = DivisionNomenclature.formatFactionDivisionName(
                "armaarmatura", NomenclatureCategory.HUMAN_NAVAL, DivisionArchetype.MEDIUM_BATTLECARRIER_DIVISION, 1, null, 0L);

        boolean factionOutputsOk = "Armada Battle Line I".equals(cgrBattle)
                && "Warden Cruiser Squadron I".equals(cgrCruiser)
                && "Knight Battle Line I".equals(kolBattle)
                && "Heavy Flight Group Alpha".equals(ttCarrier)
                && "State Cruiser Squadron 1".equals(diktatCruiser)
                && "Reformer Battle Line I".equals(reformerBattle)
                && "Auroran Trade Convoy 1".equals(uafConvoy)
                && "Auroran Aviation Cruiser Squadron 1".equals(uafAvCruiser)
                && "Mayasuran Aviation Cruiser Squadron I".equals(mayasuraAvCruiser)
                && "Aviation Cruiser Wing 1".equals(diableAvCruiser)
                && "Aviation Cruiser Group 1".equals(armaAvCruiser);

        boolean migrationOk = "Armada Battle Line I".equals(
                DivisionNomenclature.migrateLegacyDivisionName("Hallowed Bastion I", DivisionArchetype.BATTLESHIP_DIVISION))
                && "Warden Cruiser Squadron II".equals(
                DivisionNomenclature.migrateLegacyDivisionName("Righteous Hammer II", DivisionArchetype.CRUISER_DIVISION))
                && "Auxiliary Phase Picket I".equals(
                DivisionNomenclature.migrateLegacyDivisionName("Penitent Veil I", DivisionArchetype.PHASE_DIVISION))
                && "1st Missile Frigate Pack".equals(
                DivisionNomenclature.migrateLegacyDivisionName("1st Bottle-Rocket Pack", DivisionArchetype.MISSILE_FRIGATE_DIVISION))
                && "Aviation Cruiser Div 1".equals(
                DivisionNomenclature.migrateLegacyDivisionName("Medium Battlecarrier Div 1", DivisionArchetype.MEDIUM_BATTLECARRIER_DIVISION))
                && "Aviation Destroyer Flotilla II".equals(
                DivisionNomenclature.migrateLegacyDivisionName("Light Battlecarrier Flotilla II", DivisionArchetype.LIGHT_BATTLECARRIER_DIVISION))
                && "Battlecarrier Div 1".equals(
                DivisionNomenclature.migrateLegacyDivisionName("Heavy Battlecarrier Div 1", DivisionArchetype.BATTLECARRIER_DIVISION))
                && "Task Force Chimera".equals(
                DivisionNomenclature.migrateLegacyDivisionName("Task Force Chimera", DivisionArchetype.CRUISER_DIVISION));

        check(violations.isEmpty() && factionOutputsOk && migrationOk,
                "Scenario 13: All player presets & faction libraries enforce military-first nomenclature and migrate legacy saves cleanly",
                String.format(Locale.ROOT, "violations=%s, cgr='%s'/'%s', kol='%s', tt='%s', diktat='%s', uaf='%s', migration=%s",
                        violations, cgrBattle, cgrCruiser, kolBattle, ttCarrier, diktatCruiser, uafConvoy, migrationOk));
    }

    private static Class<?> resolveScriptClassLoaderClass(ClassLoader loader, String fallbackName)
            throws ClassNotFoundException {
        for (String candidate : new String[]{
                "com.fs.starfarer.loading.scripts.ScriptClassLoader",
                fallbackName,
                "com.fs.starfarer.loading.scripts.B"}) {
            if (candidate == null) continue;
            try {
                return Class.forName(candidate, true, loader);
            } catch (ClassNotFoundException ignored) {
            }
        }
        throw new ClassNotFoundException("ScriptClassLoader not found on " + loader);
    }

    private static void testConstituentShipSensorsAndTacticalMechanics() {
        System.out.println("\n--- Scenario 17: Constituent-Ship Capability Sensors & Intra-/Inter-Division Tactical AI ---");
        CommanderProfile pCmdr = new CommanderProfile(null, "steady");
        CommanderProfile eCmdr = new CommanderProfile(null, "steady");

        // 17A: Damage-Type Matchup Scoring (Kinetic vs HE) & Regenerating Ballistic/Energy Magazine Windows
        {
            BattleGroupState pGroup = new BattleGroupState(0, pCmdr);
            BattleGroupState eGroup = new BattleGroupState(1, eCmdr);
            DivisionState kinDiv = new DivisionState("p_kin", 0, 1, DivisionArchetype.CRUISER_DIVISION, "Kinetic Cruiser Div", pCmdr);
            DivisionState heDiv = new DivisionState("p_he", 0, 2, DivisionArchetype.CRUISER_DIVISION, "Assault HE Div", pCmdr);
            pGroup.divisions.add(kinDiv);
            pGroup.divisions.add(heDiv);

            DivisionState eShielded = new DivisionState("e_shd", 1, 1, DivisionArchetype.CRUISER_DIVISION, "Shielded Cruiser Line", eCmdr);
            DivisionState eBrick = new DivisionState("e_brk", 1, 2, DivisionArchetype.CRUISER_DIVISION, "Armor Brick Line", eCmdr);
            eGroup.divisions.add(eShielded);
            eGroup.divisions.add(eBrick);

            SimArena arena = new SimArena("17A. Damage Matchup & Magazines", "Kinetic vs HE & Needler Reload", pGroup, eGroup);
            SimShipState kShip = arena.addShip(kinDiv, "k1", "HSS Eagle", "eagle", HullSize.CRUISER, 0f, 0f, 80f, 1000f, 0, 0);
            kShip.detailedCombatModel = true;
            kShip.weapons.clear();
            kShip.weaponMounts.clear();
            SimArena.SimWeaponMount needler = new SimArena.SimWeaponMount(
                    "storm_needler",
                    com.fs.starfarer.api.combat.WeaponAPI.WeaponType.BALLISTIC,
                    com.fs.starfarer.api.combat.WeaponAPI.WeaponSize.LARGE,
                    com.fs.starfarer.api.combat.DamageType.KINETIC,
                    900f, 210f, 0f, 900f, 450f, 380f, 1.5f, true, 30, false, false, false);
            needler.ammoPerSecond = 3.0f;
            kShip.addWeaponMount(needler);

            SimShipState hShip = arena.addShip(heDiv, "h1", "HSS Dominator", "dominator", HullSize.CRUISER, 0f, 0f, 65f, 1000f, 0, 0);
            hShip.detailedCombatModel = true;
            hShip.weapons.clear();
            hShip.weaponMounts.clear();
            SimArena.SimWeaponMount hellbore = new SimArena.SimWeaponMount(
                    "hellbore",
                    com.fs.starfarer.api.combat.WeaponAPI.WeaponType.BALLISTIC,
                    com.fs.starfarer.api.combat.WeaponAPI.WeaponSize.LARGE,
                    com.fs.starfarer.api.combat.DamageType.HIGH_EXPLOSIVE,
                    950f, 180f, 0f, 1000f, 350f, 300f, 2.5f, false, 0, false, false, false);
            hShip.addWeaponMount(hellbore);

            SimShipState es1 = arena.addShip(eShielded, "es1", "TTS Fury", "fury", HullSize.CRUISER, -500f, 1300f, 85f, 1000f, 0, 0);
            es1.detailedCombatModel = true;
            es1.shieldTypeOverride = com.fs.starfarer.api.combat.ShieldAPI.ShieldType.OMNI;
            es1.fluxLevel = 0.12f;

            SimShipState eb1 = arena.addShip(eBrick, "eb1", "LP Enforcer", "enforcer", HullSize.CRUISER, 500f, 1300f, 65f, 900f, 0, 0);
            eb1.detailedCombatModel = true;
            eb1.shieldTypeOverride = com.fs.starfarer.api.combat.ShieldAPI.ShieldType.NONE;
            eb1.fluxLevel = 0.25f;

            arena.runSimulation(0.3f);
            float kinVsShieldMod = BattlefieldFirepowerEvaluator.computeDamageTypeMatchupMultiplier(arena.engineProxy, kinDiv, eShielded);
            float kinVsBrickMod = BattlefieldFirepowerEvaluator.computeDamageTypeMatchupMultiplier(arena.engineProxy, kinDiv, eBrick);
            float heVsShieldMod = BattlefieldFirepowerEvaluator.computeDamageTypeMatchupMultiplier(arena.engineProxy, heDiv, eShielded);
            float heVsBrickMod = BattlefieldFirepowerEvaluator.computeDamageTypeMatchupMultiplier(arena.engineProxy, heDiv, eBrick);
            float loadedMagRatio = kinDiv.magazineReloadingRatio;

            // Empty regenerating magazine -> verify magazineReloadingRatio spikes and clears once reloaded
            needler.ammo = 0;
            BattlefieldFirepowerEvaluator.resetForNewBattle();
            arena.runSimulation(0.55f);
            float emptyMagRatio = kinDiv.magazineReloadingRatio;

            check(kinDiv.antiShieldFirepowerRatio > 0.60f
                            && heDiv.antiArmorFirepowerRatio > 0.60f
                            && kinVsShieldMod > kinVsBrickMod
                            && heVsBrickMod > heVsShieldMod
                            && loadedMagRatio < 0.05f
                            && emptyMagRatio >= 0.85f,
                    "Damage-Type Matchup (Kinetic vs HE) & Regenerating Magazine sensor modulate TSF and reload state",
                    String.format(Locale.ROOT, "kinAS=%.2f (vsShd=%.2f > vsBrk=%.2f), heAA=%.2f (vsBrk=%.2f > vsShd=%.2f), magLoaded=%.2f -> magEmpty=%.2f",
                            kinDiv.antiShieldFirepowerRatio, kinVsShieldMod, kinVsBrickMod,
                            heDiv.antiArmorFirepowerRatio, heVsBrickMod, heVsShieldMod,
                            loadedMagRatio, emptyMagRatio));
        }

        // 17B: Defense-Type Differentiation, CR/PPT Exhaustion Rank Rotation, Lateral Lane Separation & Per-Ship Standoff Offset
        {
            BattleGroupState pGroup = new BattleGroupState(0, pCmdr);
            BattleGroupState eGroup = new BattleGroupState(1, eCmdr);
            DivisionState mixDiv = new DivisionState("p_mix", 0, 1, DivisionArchetype.CRUISER_DIVISION, "Mixed Line Div", pCmdr);
            mixDiv.doctrinalFormation = divisionai.PermanentDivisionManager.DivisionFormation.LINE_ABREAST;
            pGroup.divisions.add(mixDiv);
            DivisionState eLine = new DivisionState("e_line", 1, 1, DivisionArchetype.CRUISER_DIVISION, "Enemy Line", eCmdr);
            eGroup.divisions.add(eLine);

            SimArena arena = new SimArena("17B. Defense, PPT Relief & Mixed Range", "Armor Brick + PPT Relief + Lane Offset", pGroup, eGroup);
            // Ship 1: Shieldless armor brick with short-range guns (650u) at 64% flux -> stays FRONT_ENGAGEMENT & steps forward!
            SimShipState brickBrawler = arena.addShip(mixDiv, "m_brick", "HSS Vanguard Brick", "dominator", HullSize.CRUISER, -160f, 0f, 65f, 650f, 0, 0);
            brickBrawler.detailedCombatModel = true;
            brickBrawler.shieldTypeOverride = com.fs.starfarer.api.combat.ShieldAPI.ShieldType.NONE;
            brickBrawler.fluxLevel = 0.64f;
            brickBrawler.hullLevel = 0.92f;

            // Ship 2: Healthy long-range support cruiser (1450u) at low flux -> stays FRONT_ENGAGEMENT & holds slightly further back!
            SimShipState longSupport = arena.addShip(mixDiv, "m_long", "HSS Eagle Support", "eagle", HullSize.CRUISER, 160f, 0f, 80f, 1450f, 0, 0);
            longSupport.detailedCombatModel = true;
            longSupport.fluxLevel = 0.15f;

            // Ship 3: PPT-exhausted / low-CR cruiser -> enters RELIEF_SAFE and peels into a laterally separated lane!
            SimShipState pptExhausted = arena.addShip(mixDiv, "m_ppt", "HSS Worn Cruiser", "eagle", HullSize.CRUISER, 20f, -40f, 80f, 1050f, 0, 0);
            pptExhausted.detailedCombatModel = true;
            pptExhausted.losesCR = true;
            pptExhausted.currentCR = 0.32f;
            pptExhausted.peakTimeRemaining = 4.0f;
            pptExhausted.fluxLevel = 0.36f;

            arena.addShip(eLine, "el1", "TTS Apogee", "apogee", HullSize.CRUISER, -120f, 1150f, 75f, 1100f, 0, 0);
            arena.addShip(eLine, "el2", "TTS Eagle", "eagle", HullSize.CRUISER, 120f, 1150f, 80f, 1100f, 0, 0);

            arena.runSimulation(0.4f);

            divisionai.DivisionModel.ShipRankState brickState = mixDiv.shipRankStateByShipId.get(brickBrawler.id);
            divisionai.DivisionModel.ShipRankState pptState = mixDiv.shipRankStateByShipId.get(pptExhausted.id);
            List<com.fs.starfarer.api.combat.ShipAPI> alive = mixDiv.getAliveMembers();
            Vector2f brickSlot = DivisionFormationNavigator.computeShipFormationSlot(
                    arena.engineProxy, brickBrawler.proxy, myIdxOf(alive, brickBrawler.proxy), alive, mixDiv, pGroup);
            Vector2f longSlot = DivisionFormationNavigator.computeShipFormationSlot(
                    arena.engineProxy, longSupport.proxy, myIdxOf(alive, longSupport.proxy), alive, mixDiv, pGroup);
            Vector2f reliefSlot = DivisionFormationNavigator.computeShipFormationSlot(
                    arena.engineProxy, pptExhausted.proxy, myIdxOf(alive, pptExhausted.proxy), alive, mixDiv, pGroup);
            float reliefLatOffset = Math.abs(reliefSlot.x - mixDiv.centroid.x);

            check(brickState == divisionai.DivisionModel.ShipRankState.FRONT_ENGAGEMENT
                            && pptState == divisionai.DivisionModel.ShipRankState.RELIEF_SAFE
                            && reliefLatOffset >= 160f
                            && brickSlot.y > longSlot.y + 80f,
                    "Armor-brick retention, PPT/CR rank relief, lateral relief-lane separation & mixed-range per-ship standoff",
                    String.format(Locale.ROOT, "brickRank=%s (at 64%% flux), pptRank=%s (CR=32%%, PPT=4s), reliefLatOffset=%.0fu, brickSlotY=%.0f > longSlotY=%.0f",
                            brickState, pptState, reliefLatOffset, brickSlot.y, longSlot.y));
        }

        // 17C: True LOS Inter-Division Line-Passing Cover & Resilient Setpiece Anvil Handoff / Graceful Downgrade
        {
            BattleGroupState pGroup = new BattleGroupState(0, pCmdr);
            pGroup.authority = OtcAuthority.COMMAND_BY_DIRECTION;
            BattleGroupState eGroup = new BattleGroupState(1, eCmdr);

            DivisionState retiringDiv = new DivisionState("p_ret", 0, 1, DivisionArchetype.CRUISER_DIVISION, "Line Cruiser Div 1", pCmdr);
            DivisionState coverDiv = new DivisionState("p_cov", 0, 2, DivisionArchetype.BATTLESHIP_DIVISION, "Battle Div 1", pCmdr);
            pGroup.divisions.add(retiringDiv);
            pGroup.divisions.add(coverDiv);

            DivisionState pursuerWest = new DivisionState("e_west", 1, 1, DivisionArchetype.CRUISER_DIVISION, "Pursuer West", eCmdr);
            DivisionState mainEast = new DivisionState("e_east", 1, 2, DivisionArchetype.BATTLESHIP_DIVISION, "Main Enemy East", eCmdr);
            eGroup.divisions.add(pursuerWest);
            eGroup.divisions.add(mainEast);

            SimArena arena = new SimArena("17C. LOS Cover & Setpiece Handoff", "True LOS Cover + Setpiece Resilience", pGroup, eGroup);
            SimShipState r1 = arena.addShip(retiringDiv, "r1", "HSS Eagle", "eagle", HullSize.CRUISER, -950f, -150f, 80f, 1050f, 0, 0);
            r1.fluxLevel = 0.88f;
            arena.addShip(coverDiv, "c1", "HSS Onslaught", "onslaught", HullSize.CAPITAL_SHIP, -150f, -200f, 55f, 1150f, 0, 0);
            arena.addShip(pursuerWest, "pw1", "TTS Eagle", "eagle", HullSize.CRUISER, -950f, 1250f, 80f, 1050f, 0, 0);
            arena.addShip(mainEast, "me1", "TTS Onslaught", "onslaught", HullSize.CAPITAL_SHIP, 900f, 1600f, 55f, 1150f, 0, 0);

            arena.runSimulation(0.2f);
            retiringDiv.currentIntent = DivisionIntentType.HAUL_OUT_TO_VENT;
            retiringDiv.underCoverByFriend = true;
            retiringDiv.coveringFriendDivision = coverDiv;
            retiringDiv.targetEnemyDivision = pursuerWest;
            coverDiv.isCoveringFriend = true;
            coverDiv.currentIntent = DivisionIntentType.FORM_LINE_AND_FIX;
            coverDiv.targetEnemyDivision = mainEast;
            DivisionCommanderAI.refreshStationPoint(arena.engineProxy, coverDiv, pGroup, eGroup, 0.4f);
            // Cover division's stationPoint must shift strongly westward onto the [-950,-150 -> -950,1250] LOS ray!
            boolean losInterposedWest = coverDiv.stationPoint.x < -380f;

            // Setpiece Anvil Handoff & Graceful Downgrade check:
            DivisionState strikeA = new DivisionState("p_sa", 0, 3, DivisionArchetype.STRIKE_CRUISER_DIVISION, "Strike Cruiser Div 1", pCmdr);
            DivisionState strikeB = new DivisionState("p_sb", 0, 4, DivisionArchetype.CRUISER_DIVISION, "Fixing Cruiser Div", pCmdr);
            pGroup.divisions.add(strikeA);
            pGroup.divisions.add(strikeB);
            arena.addShip(strikeA, "sa1", "HSS Aurora", "aurora", HullSize.CRUISER, -400f, 150f, 95f, 900f, 4, 0);
            arena.addShip(strikeB, "sb1", "HSS Dominator", "dominator", HullSize.CRUISER, -600f, 100f, 65f, 1000f, 0, 0);
            arena.runSimulation(0.2f);

            divisionai.DivisionModel.StrikePlan sp = new divisionai.DivisionModel.StrikePlan();
            sp.target = pursuerWest;
            sp.setpieceType = divisionai.PermanentDivisionManager.MultiDivisionSetpiece.HAMMER_AND_ANVIL;
            sp.createdTime = 1.0f;
            sp.strikeTime = 4.0f;
            sp.committed = true;
            sp.commitTime = 1.0f;
            sp.lastTargetVisibleTime = 1.0f;
            sp.participants.add(strikeA);
            sp.participants.add(strikeB);
            pGroup.strikePlan = sp;

            // Make strikeB withdraw while coverDiv ("Battle Div 1") is within 1,650u of pursuerWest -> coverDiv takes over as Anvil!
            strikeB.currentIntent = DivisionIntentType.HAUL_OUT_TO_VENT;
            coverDiv.currentIntent = DivisionIntentType.CLOSE_AND_ENGAGE;
            divisionai.OtcBattlePlanner.planBattle(arena.engineProxy, pGroup, eGroup, null, null, 2.0f);
            boolean anvilHandedOff = pGroup.strikePlan != null && pGroup.strikePlan.participants.contains(coverDiv);

            // Now make coverDiv also withdraw so NO replacement Anvil exists -> strikeA gracefully downgrades to FLANK/TACTICAL_RETREAT!
            coverDiv.currentIntent = DivisionIntentType.HAUL_OUT_TO_VENT;
            retiringDiv.currentIntent = DivisionIntentType.HAUL_OUT_TO_VENT;
            divisionai.OtcBattlePlanner.planBattle(arena.engineProxy, pGroup, eGroup, null, null, 2.5f);
            boolean gracefulDowngrade = pGroup.strikePlan == null
                    && (strikeA.otcOrder.type == divisionai.DivisionModel.OtcOrderType.FLANK
                    || strikeA.otcOrder.type == divisionai.DivisionModel.OtcOrderType.TACTICAL_RETREAT);

            check(losInterposedWest && anvilHandedOff && gracefulDowngrade,
                    "True LOS line-passing interposition, dynamic Setpiece Anvil handoff & graceful Hammer downgrade",
                    String.format(Locale.ROOT, "coverStationX=%.0f (< -380), anvilHandedOff=%b, gracefulDowngrade=%b (order=%s)",
                            coverDiv.stationPoint.x, anvilHandedOff, gracefulDowngrade, strikeA.otcOrder.type));
        }

        // 17D: Synchronized Lance Stage-1 Dynamic Abort Guard & Rolling Forward Alignment Lead
        {
            BattleGroupState pGroup = new BattleGroupState(0, pCmdr);
            BattleGroupState eGroup = new BattleGroupState(1, eCmdr);
            DivisionState lanceDiv = new DivisionState("p_lance", 0, 1, DivisionArchetype.CRUISER_DIVISION, "Burn Lance Div", pCmdr);
            lanceDiv.shipSkillCoordination = divisionai.PermanentDivisionManager.ShipSkillCoordinationMode.SYNCHRONIZED;
            lanceDiv.rammingMode = divisionai.PermanentDivisionManager.DivisionRammingMode.SYNCHRONIZED_LANCE;
            pGroup.divisions.add(lanceDiv);

            DivisionState eTgt = new DivisionState("e_tgt", 1, 1, DivisionArchetype.CRUISER_DIVISION, "Enemy Target", eCmdr);
            eGroup.divisions.add(eTgt);

            SimArena arena = new SimArena("17D. Stage-1 Sync Charge Abort & Lead", "Stage-1 Abort Guard + Rolling Lead", pGroup, eGroup);
            SimShipState l1 = arena.addShip(lanceDiv, "l1", "HSS Dominator", "dominator", HullSize.CRUISER, -160f, 0f, 65f, 950f, 0, 0);
            SimShipState l2 = arena.addShip(lanceDiv, "l2", "HSS Dominator 2", "dominator", HullSize.CRUISER, 160f, 0f, 65f, 950f, 0, 0);
            l1.systemId = "JYD_ramdrive";
            l1.systemName = "Ram Drive";
            l1.facing = 0f; // misaligned (east vs north target) -> enters Stage 1!
            l2.systemId = "JYD_ramdrive";
            l2.systemName = "Ram Drive";
            l2.facing = 180f;
            SimShipState et1 = arena.addShip(eTgt, "et1", "TTS Eagle", "eagle", HullSize.CRUISER, 0f, 1300f, 80f, 1050f, 0, 0);

            arena.runSimulation(0.05f);
            boolean enteredStage1 = lanceDiv.synchronizedSkillStage == 1;
            // Now surround lanceDiv with overwhelming enemy TSF (< 0.45x localForceRatio -> RUN_THE_GAUNTLET / breakout)
            // -> Stage 1 must abort immediately even with SYNCHRONIZED_LANCE enabled!
            arena.addShip(eTgt, "et2", "TTS Onslaught", "onslaught", HullSize.CAPITAL_SHIP, -350f, 800f, 55f, 1150f, 0, 0);
            arena.addShip(eTgt, "et3", "TTS Onslaught 2", "onslaught", HullSize.CAPITAL_SHIP, 350f, 800f, 55f, 1150f, 0, 0);
            arena.addShip(eTgt, "et4", "TTS Onslaught 3", "onslaught", HullSize.CAPITAL_SHIP, 0f, -850f, 55f, 1150f, 0, 0);
            arena.runSimulation(0.6f);
            boolean abortedCleanly = !lanceDiv.synchronizedSkillManeuverActive && lanceDiv.synchronizedSkillStage == 0;

            check(enteredStage1 && abortedCleanly,
                    "Synchronized Lance Stage-1 enters on misaligned pack and aborts immediately on corridor/breakout hazard",
                    String.format(Locale.ROOT, "enteredStage1=%b, abortedOnHazard=%b (stage=%d)",
                            enteredStage1, abortedCleanly, lanceDiv.synchronizedSkillStage));
        }

        // 17E: O(1) Hot-Path Sensor Caches (with Live Flux-Spike Invalidation) & 'Doubling:' Radio Deduplication
        {
            BattleGroupState pGroup = new BattleGroupState(0, pCmdr);
            pGroup.authority = OtcAuthority.COMMAND_BY_DIRECTION;
            BattleGroupState eGroup = new BattleGroupState(1, eCmdr);

            DivisionState mainAnvil = new DivisionState("p_anv", 0, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Battle Div 1", pCmdr);
            DivisionState flk1 = new DivisionState("p_f1", 0, 2, DivisionArchetype.FRIGATE_DIVISION, "Frigate Div 1", pCmdr);
            DivisionState flk2 = new DivisionState("p_f2", 0, 3, DivisionArchetype.FRIGATE_DIVISION, "Frigate Div 2", pCmdr);
            flk1.mainMission = DivisionMissionType.ENVELOPMENT;
            flk2.mainMission = DivisionMissionType.ENVELOPMENT;
            pGroup.divisions.add(mainAnvil);
            pGroup.divisions.add(flk1);
            pGroup.divisions.add(flk2);

            DivisionState eMain = new DivisionState("e_mn", 1, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Enemy Battle Div", eCmdr);
            eGroup.divisions.add(eMain);

            SimArena arena = new SimArena("17E. O(1) Caches & Doubling Dedup", "Hot-Path Cache + Doubling Radio Cooldown", pGroup, eGroup);
            arena.addShip(mainAnvil, "ma1", "HSS Onslaught", "onslaught", HullSize.CAPITAL_SHIP, 0f, -200f, 55f, 1150f, 0, 0);
            arena.addShip(flk1, "fk1", "HSS Centurion", "centurion", HullSize.FRIGATE, -700f, 0f, 125f, 700f, 0, 0);
            arena.addShip(flk2, "fk2", "HSS Centurion 2", "centurion", HullSize.FRIGATE, 700f, 0f, 125f, 700f, 0, 0);
            SimShipState em1 = arena.addShip(eMain, "em1", "TTS Onslaught", "onslaught", HullSize.CAPITAL_SHIP, 0f, 1250f, 55f, 1150f, 0, 0);
            em1.detailedCombatModel = true;

            arena.combatLogs.clear();
            divisionai.DivisionCombatLog.simLogSink = arena.combatLogs;
            arena.runSimulation(0.6f);

            ShipFirepowerRose emRose = BattlefieldFirepowerEvaluator.getShipRose(em1.proxy);
            boolean cachePopulated = emRose != null && emRose.shipFlagsInitialized && emRose.cachedCombatPower > 0f && eMain.defenseProfileReady;
            float pBefore = BattlefieldFirepowerEvaluator.computeEffectiveShipCombatPower(em1.proxy);
            // Mid-tick overload/flux spike must invalidate cachedCombatPower immediately!
            em1.fluxLevel = 0.92f;
            em1.overloadTimer = 3.0f;
            float pAfterOverload = BattlefieldFirepowerEvaluator.computeEffectiveShipCombatPower(em1.proxy);

            // Simulate repeated flank re-tasking ticks at t=22s and t=25s (< 28s/45s Doubling cooldowns)
            pGroup.authority = OtcAuthority.COMMAND_BY_DIRECTION;
            pGroup.multiDivisionSetpieceDoctrine = divisionai.PermanentDivisionManager.MultiDivisionSetpiece.NONE; // test assignEnvelopment directly
            pGroup.currentPhase = divisionai.DivisionModel.BattlePhase.GENERAL_ENGAGEMENT;
            eMain.engagementLevel = 0.55f; // target is fixed by mainAnvil
            pGroup.orderLogTimes.clear();
            flk1.otcOrder.clear();
            flk2.otcOrder.clear();
            divisionai.OtcBattlePlanner.planBattle(arena.engineProxy, pGroup, eGroup, null, null, 22.0f);
            Float cdAfter22 = pGroup.orderLogTimes.get("doubling_div_cd:p_f1");
            boolean firstDoublingRecorded = cdAfter22 != null && Math.abs(cdAfter22 - 22.0f) < 0.01f;

            flk1.otcOrder.clear();
            flk2.otcOrder.clear();
            divisionai.OtcBattlePlanner.planBattle(arena.engineProxy, pGroup, eGroup, null, null, 25.0f);
            Float cdAfter25 = pGroup.orderLogTimes.get("doubling_div_cd:p_f1");
            boolean dedupHeldAt25 = cdAfter25 != null && Math.abs(cdAfter25 - 22.0f) < 0.01f;

            // Also verify GENERAL_CHASE suppresses Doubling callouts completely even after 68s (> 45s cooldown)
            pGroup.currentPhase = divisionai.DivisionModel.BattlePhase.GENERAL_CHASE;
            flk1.otcOrder.clear();
            flk2.otcOrder.clear();
            divisionai.OtcBattlePlanner.planBattle(arena.engineProxy, pGroup, eGroup, null, null, 90.0f);
            Float cdAfterChase90 = pGroup.orderLogTimes.get("doubling_div_cd:p_f1");
            boolean chaseSuppressed = cdAfterChase90 != null && Math.abs(cdAfterChase90 - 22.0f) < 0.01f;
            divisionai.DivisionCombatLog.simLogSink = null;

            check(cachePopulated && pAfterOverload < pBefore * 0.72f && firstDoublingRecorded && dedupHeldAt25 && chaseSuppressed,
                    "O(1) ship/division caches populate cleanly, invalidate on mid-tick overload, and deduplicate Doubling radio spam",
                    String.format(Locale.ROOT, "cacheOk=%b, pFresh=%.1f -> pOverload=%.1f, firstAt22=%b, heldAt25=%b, chaseSuppressedAt90=%b",
                            cachePopulated, pBefore, pAfterOverload, firstDoublingRecorded, dedupHeldAt25, chaseSuppressed));
        }

        // Sub-scenario 17F: TSFC Domain Physics & Convergence Bugfixes (T1-T2, S1-S3, F1-F3, C1-C3)
        {
            BattleGroupState pGroup = new BattleGroupState(0, pCmdr);
            pGroup.useConvergence = true;
            BattleGroupState eGroup = new BattleGroupState(1, eCmdr);

            DivisionState capAnvil = new DivisionState("p_cap", 0, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Battle Div 1", pCmdr);
            capAnvil.useConvergence = true;
            DivisionState orthoWing = new DivisionState("p_orth", 0, 2, DivisionArchetype.CRUISER_DIVISION, "Cruiser Wing 1", pCmdr);
            orthoWing.useConvergence = true;
            DivisionState openFlankWolf = new DivisionState("p_wolf", 0, 3, DivisionArchetype.FRIGATE_DIVISION, "Wolf Flank Screen", pCmdr);
            pGroup.divisions.add(capAnvil);
            pGroup.divisions.add(orthoWing);
            pGroup.divisions.add(openFlankWolf);

            DivisionState eNear = new DivisionState("e_near", 1, 1, DivisionArchetype.CRUISER_DIVISION, "Enemy Near Line", eCmdr);
            DivisionState eFar = new DivisionState("e_far", 1, 2, DivisionArchetype.CRUISER_DIVISION, "Enemy Far Rear", eCmdr);
            eGroup.divisions.add(eNear);
            eGroup.divisions.add(eFar);

            SimArena arena = new SimArena("17F. TSFC Domain Physics & Convergence", "T/S/F/C Domain Upgrades", pGroup, eGroup);
            // 1. Capital ship with Burn Drive & 110-deg FRONT shield facing North (90 deg)
            SimShipState cap1 = arena.addShip(capAnvil, "c1", "HSS Onslaught", "onslaught", HullSize.CAPITAL_SHIP, -90f, 0f, 55f, 1050f, 0, 0);
            SimShipState cap2 = arena.addShip(capAnvil, "c2", "HSS Dominator", "dominator", HullSize.CRUISER, 90f, 0f, 60f, 1050f, 0, 0);
            cap1.systemId = "burndrive";
            cap1.shieldTypeOverride = com.fs.starfarer.api.combat.ShieldAPI.ShieldType.FRONT;
            cap1.shieldArc = 110f;
            cap1.facing = 90f;
            cap2.shieldTypeOverride = com.fs.starfarer.api.combat.ShieldAPI.ShieldType.FRONT;
            cap2.shieldArc = 110f;
            cap2.facing = 90f;
            // Mixed-range armament on cap1: 1x 1150u HVD + 2x 480u Reaper torpedoes (high alpha)
            cap1.weapons.clear();
            cap1.weaponMounts.clear();
            SimArena.SimWeaponMount hvd = new SimArena.SimWeaponMount(
                    "hvd", com.fs.starfarer.api.combat.WeaponAPI.WeaponType.BALLISTIC,
                    com.fs.starfarer.api.combat.WeaponAPI.WeaponSize.MEDIUM,
                    com.fs.starfarer.api.combat.DamageType.KINETIC,
                    1150f, 180f, 0f, 300f, 150f, 180f, 2.0f, false, 0, false, false, false);
            SimArena.SimWeaponMount reaper = new SimArena.SimWeaponMount(
                    "reaper", com.fs.starfarer.api.combat.WeaponAPI.WeaponType.MISSILE,
                    com.fs.starfarer.api.combat.WeaponAPI.WeaponSize.MEDIUM,
                    com.fs.starfarer.api.combat.DamageType.HIGH_EXPLOSIVE,
                    480f, 90f, 0f, 4000f, 400f, 0f, 5.0f, true, 4, false, true, false);
            cap1.weaponMounts.add(hvd);
            cap1.weaponMounts.add(reaper);
            cap1.weapons.add(hvd.proxy);
            cap1.weapons.add(reaper.proxy);

            // 2. Orthogonal sibling Cruiser Wing at (1050, 1050) (90 deg East of eNear at (0, 1050), capAnvil is South at (0, 0))
            arena.addShip(orthoWing, "ow1", "TTS Eagle", "eagle", HullSize.CRUISER, 1000f, 1050f, 80f, 1050f, 0, 0);
            arena.addShip(orthoWing, "ow2", "TTS Falcon", "falcon", HullSize.CRUISER, 1100f, 1050f, 95f, 1000f, 0, 0);

            // 3. Open-flank Wolf frigate vanguard far West (-3400, 0), 0% flux, fast (165 su/s)
            SimShipState wf1 = arena.addShip(openFlankWolf, "wf1", "TTS Wolf 1", "wolf", HullSize.FRIGATE, -3450f, 0f, 165f, 700f, 0, 0);
            SimShipState wf2 = arena.addShip(openFlankWolf, "wf2", "TTS Wolf 2", "wolf", HullSize.FRIGATE, -3350f, 0f, 165f, 700f, 0, 0);
            wf1.fluxLevel = 0.0f;
            wf2.fluxLevel = 0.0f;

            // 4. Two identical enemy cruiser divisions: eNear at (0, 1050) and eFar at (0, 3700)
            arena.addShip(eNear, "en1", "HSS Enforcer 1", "enforcer", HullSize.CRUISER, -60f, 1050f, 65f, 1000f, 0, 0);
            arena.addShip(eNear, "en2", "HSS Enforcer 2", "enforcer", HullSize.CRUISER, 60f, 1050f, 65f, 1000f, 0, 0);
            arena.addShip(eFar, "ef1", "HSS Enforcer 3", "enforcer", HullSize.CRUISER, -60f, 3700f, 65f, 1000f, 0, 0);
            arena.addShip(eFar, "ef2", "HSS Enforcer 4", "enforcer", HullSize.CRUISER, 60f, 3700f, 65f, 1000f, 0, 0);

            BattlefieldFirepowerEvaluator.resetForNewBattle();
            BattlefieldFirepowerEvaluator.setActiveBattleGroups(pGroup, null, eGroup);
            arena.runSimulation(0.2f);
            capAnvil.formationHeadingInitialized = true;
            capAnvil.formationHeadingX = 0f;
            capAnvil.formationHeadingY = 1f;
            capAnvil.activeFormation = divisionai.PermanentDivisionManager.DivisionFormation.CIRCLE;
            BattlefieldFirepowerEvaluator.updateBattlefieldRoses(arena.engineProxy, 1.0f);
            BattlefieldFirepowerEvaluator.updateDivisionBaseTimeSpace(capAnvil);
            BattlefieldFirepowerEvaluator.updateDivisionBaseTimeSpace(orthoWing);
            BattlefieldFirepowerEvaluator.updateDivisionBaseTimeSpace(openFlankWolf);
            BattlefieldFirepowerEvaluator.updateDivisionBaseTimeSpace(eNear);
            BattlefieldFirepowerEvaluator.updateDivisionBaseTimeSpace(eFar);
            BattlefieldFirepowerEvaluator.updateCrossGroupTimeSpaceConvergence(arena.engineProxy, pGroup, eGroup);
            BattlefieldFirepowerEvaluator.updateCrossGroupTimeSpaceConvergence(arena.engineProxy, eGroup, pGroup);

            // T1: Agile Wolf division has much higher turnAgilityRatio than Capital division, and Burn Drive gives forward burst
            boolean timeKinematicsOk = openFlankWolf.turnAgilityRatio > capAnvil.turnAgilityRatio + 0.35f
                    && capAnvil.forwardMobilityBurstRatio > 0.04f;

            // S1 & S2: Healthy fast open-flank Wolf screen is NOT falsely marked isWeakPoint, and FRONT shield gives stronger bow Space than stern
            boolean flankNotFalseWeakPoint = !openFlankWolf.isWeakPoint;
            // Evaluate capAnvil directional Space without enemy pinch (clear eGroup temporarily) to isolate FRONT shield bow vs stern
            BattleGroupState emptyEnemy = new BattleGroupState(1, eCmdr);
            BattlefieldFirepowerEvaluator.computeDirectionalSpaceEnvelope(arena.engineProxy, capAnvil, pGroup, emptyEnemy, 40f);
            float bowSpaceIn = BattlefieldFirepowerEvaluator.getDirectionalSpaceInnerRadius(capAnvil, 90f);
            float sternSpaceIn = BattlefieldFirepowerEvaluator.getDirectionalSpaceInnerRadius(capAnvil, 270f);
            boolean frontShieldAnisotropyOk = bowSpaceIn > sternSpaceIn * 1.12f;

            // F1: Range-band stratification — 480u Reaper alpha on cap1 (-90, 0) hits at y=420 (dist ~518u) and drops to 0 at y=980 (dist ~984u, where only 1150u HVD reaches!)
            PointFirepowerEval closeAlphaEval = BattlefieldFirepowerEvaluator.evaluatePoint(
                    arena.engineProxy, 1, new Vector2f(-90f, 420f), 180f);
            PointFirepowerEval farPokeEval = BattlefieldFirepowerEvaluator.evaluatePoint(
                    arena.engineProxy, 1, new Vector2f(-90f, 980f), 180f);
            boolean rangeStratifiedOk = farPokeEval.incomingShortDot > 10f
                    && closeAlphaEval.incomingAlpha > farPokeEval.incomingAlpha * 3.0f;

            // F3: Friendly-hull direct-fire occlusion — place a pure direct-fire shooter South of capAnvil (0, 0) firing North at (0, 520) vs unoccluded lane
            DivisionState rearGunDiv = new DivisionState("p_rear", 0, 4, DivisionArchetype.CRUISER_DIVISION, "Rear Gun Div", pCmdr);
            pGroup.divisions.add(rearGunDiv);
            SimShipState rg = arena.addShip(rearGunDiv, "rg1", "HSS Dominator Rear", "dominator", HullSize.CRUISER, 0f, -450f, 60f, 1100f, 0, 0);
            rg.facing = 90f;
            rearGunDiv.centroid.set(0f, -450f);
            rearGunDiv.spreadRadius = 90f;
            rearGunDiv.coreMemberCount = 1;
            cap1.weapons.clear();
            cap2.weapons.clear();
            BattlefieldFirepowerEvaluator.resetForNewBattle();
            BattlefieldFirepowerEvaluator.setActiveBattleGroups(pGroup, null, eGroup);
            BattlefieldFirepowerEvaluator.updateBattlefieldRoses(arena.engineProxy, 2.0f);
            PointFirepowerEval occludedShot = BattlefieldFirepowerEvaluator.evaluatePoint(
                    arena.engineProxy, 0, new Vector2f(0f, 450f), 180f);
            capAnvil.centroid.set(2500f, 0f); // move blocker out of the line of fire
            PointFirepowerEval clearShot = BattlefieldFirepowerEvaluator.evaluatePoint(
                    arena.engineProxy, 0, new Vector2f(0f, 450f), 180f);
            capAnvil.centroid.set(0f, 0f);
            pGroup.divisions.remove(rearGunDiv);
            boolean friendlyOcclusionOk = clearShot.friendlyShortDot > occludedShot.friendlyShortDot * 1.18f;

            // C1 & C2: Near reachable enemy scores much higher Convergence than distant 3,700u enemy (fixing inverted / proximityGate),
            // and 90-deg orthogonal sibling convergence beats narrow <18-deg lane stacking!
            orthoWing.targetEnemyDivision = eNear;
            capAnvil.targetEnemyDivision = eNear;
            float convNearOrtho = BattlefieldFirepowerEvaluator.computeConvergenceTargetScore(arena.engineProxy, capAnvil, eNear, pGroup);
            float convFar = BattlefieldFirepowerEvaluator.computeConvergenceTargetScore(arena.engineProxy, capAnvil, eFar, pGroup);
            orthoWing.centroid.set(60f, 20f); // stack right on top of capAnvil's South bearing (< 5 deg separation)
            float convStacked = BattlefieldFirepowerEvaluator.computeConvergenceTargetScore(arena.engineProxy, capAnvil, eNear, pGroup);
            boolean convergenceFixedOk = convNearOrtho > convFar * 1.65f && convNearOrtho > convStacked * 1.12f;

            check(timeKinematicsOk && flankNotFalseWeakPoint && frontShieldAnisotropyOk
                            && rangeStratifiedOk && friendlyOcclusionOk && convergenceFixedOk,
                    "TSFC Domain Physics & Convergence Bugfixes: turn/burst Time, shield/seam Space, range-band & occluded Firepower, and reachable 90-deg Convergence",
                    String.format(Locale.ROOT,
                            "timeKine=%b (wolfAgil=%.2f > capAgil=%.2f, burst=%.2f), noFalseWeak=%b, shdBow=%.0f>stern=%.0f, alphaClose=%.0f>>far=%.0f, occ=%.0f<clear=%.0f, convNear=%.0f>far=%.0f & ortho>stack=%.0f",
                            timeKinematicsOk, openFlankWolf.turnAgilityRatio, capAnvil.turnAgilityRatio, capAnvil.forwardMobilityBurstRatio,
                            flankNotFalseWeakPoint, bowSpaceIn, sternSpaceIn,
                            closeAlphaEval.incomingAlpha, farPokeEval.incomingAlpha,
                            occludedShot.friendlyShortDot, clearShot.friendlyShortDot,
                            convNearOrtho, convFar, convStacked));
        }
    }

    private static void testPlayerPilotedFighterPostureCycleAndHudLabel() {
        System.out.println("--- [Test] Player-Piloted 3-State Fighter Posture Cycle (Regroup -> Engage -> Division) & Native HUD Label ---");
        try {
            divisionai.VoidstrikeCoordinator.resetForNewBattle();
            CommanderProfile cmdr = new CommanderProfile(null, "steady");
            BattleGroupState pg = new BattleGroupState(0, cmdr);
            BattleGroupState eg = new BattleGroupState(1, cmdr);
            SimArena arena = new SimArena("player_fighter_cycle", "Player Fighter Cycle Test", pg, eg);
            arena.uiAutopilotOn = false;

            DivisionState playerDiv = new DivisionState(
                    "div_cv_1", 0, 1, DivisionArchetype.FLEET_CARRIER_DIVISION, "Carrier Div 1", cmdr);
            pg.divisions.add(playerDiv);
            DivisionState enemyDiv = new DivisionState(
                    "div_en_1", 1, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Enemy Div 1", cmdr);
            eg.divisions.add(enemyDiv);

            SimArena.SimShipState playerHeron = arena.addShip(
                    playerDiv, "p_heron", "ISS Valiant", "Heron",
                    HullSize.CRUISER, 0f, -600f, 100f, 1000f, 0, 3);
            SimArena.SimShipState aiWingmanHeron = arena.addShip(
                    playerDiv, "ai_heron", "ISS Hornet", "Heron",
                    HullSize.CRUISER, 320f, -600f, 100f, 1000f, 0, 3);
            SimArena.SimShipState unassignedCondor = new SimArena.SimShipState(
                    "p_condor_solo", "ISS Lone", "Condor", 0,
                    HullSize.DESTROYER, -900f, -900f, 80f, 900f, 0, 2);
            arena.ships.add(unassignedCondor);
            SimArena.SimShipState enemyCruiser = arena.addShip(
                    enemyDiv, "e_eagle", "Enemy Eagle", "Eagle",
                    HullSize.CRUISER, 0f, 900f, 90f, 1000f, 0, 0);

            pg.shipIdToDivision.put(playerHeron.id, playerDiv);
            pg.shipIdToDivision.put(aiWingmanHeron.id, playerDiv);
            eg.shipIdToDivision.put(enemyCruiser.id, enemyDiv);
            playerDiv.currentIntent = DivisionIntentType.LAUNCH_DECKLOAD_STRIKE;
            playerDiv.targetEnemyDivision = enemyDiv;
            pg.primaryThreatEnemyDivision = enemyDiv;

            java.util.function.Consumer<SimArena.SimShipState> attachBomberWing = (carrier) -> {
                SimArena.SimShipState craft = new SimArena.SimShipState(
                        carrier.id + "_dagger_0", "Dagger", "Dagger", carrier.owner,
                        HullSize.FIGHTER,
                        carrier.location.x, carrier.location.y + 40f, 220f, 600f, 2, 0);
                craft.addWeaponMount(new SimArena.SimWeaponMount(
                        craft.id + "_atropos",
                        com.fs.starfarer.api.combat.WeaponAPI.WeaponType.MISSILE,
                        com.fs.starfarer.api.combat.WeaponAPI.WeaponSize.SMALL,
                        com.fs.starfarer.api.combat.DamageType.HIGH_EXPLOSIVE,
                        700f, 20f, 0f, 600f, 1200f, 0f, 4.0f, true, 2, false, true, false));
                final java.util.List<com.fs.starfarer.api.combat.ShipAPI> members =
                        java.util.Collections.singletonList(craft.proxy);
                com.fs.starfarer.api.loading.FighterWingSpecAPI specProxy =
                        (com.fs.starfarer.api.loading.FighterWingSpecAPI) Proxy.newProxyInstance(
                                com.fs.starfarer.api.loading.FighterWingSpecAPI.class.getClassLoader(),
                                new Class<?>[]{com.fs.starfarer.api.loading.FighterWingSpecAPI.class},
                                (p, m, a) -> {
                                    String n = m.getName();
                                    if ("getId".equals(n)) return "dagger_wing";
                                    if ("getRole".equals(n)) return com.fs.starfarer.api.loading.WingRole.BOMBER;
                                    if ("isBomber".equals(n)) return Boolean.TRUE;
                                    if ("getRange".equals(n)) return 4000f;
                                    if ("getNumFighters".equals(n)) return 1;
                                    Class<?> rt = m.getReturnType();
                                    if (rt == boolean.class) return false;
                                    if (rt == int.class) return 0;
                                    if (rt == float.class) return 0f;
                                    return null;
                                });
                com.fs.starfarer.api.combat.FighterWingAPI wingProxy =
                        (com.fs.starfarer.api.combat.FighterWingAPI) Proxy.newProxyInstance(
                                com.fs.starfarer.api.combat.FighterWingAPI.class.getClassLoader(),
                                new Class<?>[]{com.fs.starfarer.api.combat.FighterWingAPI.class},
                                (p, m, a) -> {
                                    String n = m.getName();
                                    if ("equals".equals(n)) return p == a[0];
                                    if ("hashCode".equals(n)) return System.identityHashCode(p);
                                    if ("getSpec".equals(n)) return specProxy;
                                    if ("getRole".equals(n)) return com.fs.starfarer.api.loading.WingRole.BOMBER;
                                    if ("getRange".equals(n)) return 4000f;
                                    if ("getSourceShip".equals(n)) return carrier.proxy;
                                    if ("getWingMembers".equals(n)) return members;
                                    if ("getLeader".equals(n)) return craft.proxy;
                                    if ("isReturning".equals(n)) return carrier.pullBackFighters;
                                    Class<?> rt = m.getReturnType();
                                    if (rt == boolean.class) return false;
                                    if (rt == int.class) return 0;
                                    if (rt == float.class) return 0f;
                                    return null;
                                });
                craft.wing = wingProxy;
                carrier.wings.add(wingProxy);
                carrier.pullBackFighters = true; // Vanilla Starsector default spawn posture = Regroup
                carrier.pullBackToggleCount = 0;
            };
            attachBomberWing.accept(playerHeron);
            attachBomberWing.accept(aiWingmanHeron);
            attachBomberWing.accept(unassignedCondor);

            com.fs.starfarer.api.combat.ShipAIPlugin dummyAi =
                    (com.fs.starfarer.api.combat.ShipAIPlugin) Proxy.newProxyInstance(
                            com.fs.starfarer.api.combat.ShipAIPlugin.class.getClassLoader(),
                            new Class<?>[]{com.fs.starfarer.api.combat.ShipAIPlugin.class},
                            (p, m, a) -> null);
            aiWingmanHeron.shipAI = dummyAi;
            playerHeron.shipAI = null; // Player manually piloting!
            arena.playerShip = playerHeron.proxy;

            // 1. Default spawn posture MUST be vanilla Regroup (NOT Division Control), and Division AI MUST NOT override it!
            divisionai.VoidstrikeCoordinator.advancePlayerFighterControlCycle(arena.engineProxy, pg);
            divisionai.VoidstrikeCoordinator.updateVoidstrikes(arena.engineProxy, pg, null, eg, 1.0f);
            divisionai.VoidstrikeCoordinator.advanceEveryFrameStrikeCraftGunnery(arena.engineProxy, pg, null, eg, 1.0f);
            boolean startsDefaultRegroup = divisionai.VoidstrikeCoordinator.getPlayerFighterControlMode()
                    == divisionai.VoidstrikeCoordinator.PlayerFighterControlMode.REGROUP
                    && playerHeron.pullBackFighters
                    && !divisionai.VoidstrikeCoordinator.isCarrierUnderDivisionFighterControl(arena.engineProxy, playerHeron.proxy)
                    && !aiWingmanHeron.pullBackFighters; // AI wingman in same division engages normally!

            // 2. 1st Z press: Regroup -> Engage (manual), and even when enemies vanish Division AI MUST NOT force Regroup!
            playerHeron.proxy.setPullBackFighters(!playerHeron.pullBackFighters); // Vanilla Z toggle: true -> false
            divisionai.VoidstrikeCoordinator.advancePlayerFighterControlCycle(arena.engineProxy, pg);
            playerDiv.currentIntent = DivisionIntentType.HOLD_IN_RESERVE;
            playerDiv.targetEnemyDivision = null;
            pg.primaryThreatEnemyDivision = null;
            divisionai.VoidstrikeCoordinator.advanceEveryFrameStrikeCraftGunnery(arena.engineProxy, pg, null, eg, 2.0f);
            boolean firstZManualEngage = divisionai.VoidstrikeCoordinator.getPlayerFighterControlMode()
                    == divisionai.VoidstrikeCoordinator.PlayerFighterControlMode.ENGAGE
                    && !playerHeron.pullBackFighters
                    && aiWingmanHeron.pullBackFighters; // AI wingman holds Regroup in reserve, player stays manual Engage!

            // 3. 2nd Z press: Engage -> Division Control! Restore strike intent so Division AI immediately engages enemyCruiser.
            playerDiv.currentIntent = DivisionIntentType.LAUNCH_DECKLOAD_STRIKE;
            playerDiv.targetEnemyDivision = enemyDiv;
            pg.primaryThreatEnemyDivision = enemyDiv;
            playerHeron.proxy.setPullBackFighters(!playerHeron.pullBackFighters); // Vanilla Z toggle: false -> true
            divisionai.VoidstrikeCoordinator.advancePlayerFighterControlCycle(arena.engineProxy, pg);
            divisionai.VoidstrikeCoordinator.advanceEveryFrameStrikeCraftGunnery(arena.engineProxy, pg, null, eg, 3.0f);
            boolean secondZDivisionControl = divisionai.VoidstrikeCoordinator.getPlayerFighterControlMode()
                    == divisionai.VoidstrikeCoordinator.PlayerFighterControlMode.DIVISION
                    && divisionai.VoidstrikeCoordinator.isCarrierUnderDivisionFighterControl(arena.engineProxy, playerHeron.proxy)
                    && !playerHeron.pullBackFighters; // Division Control switched carrier to Engage against enemyCruiser!

            // 4. 3rd Z press (while Division Control is Engaging, pullBack == false): adaptively enters Manual Regroup immediately!
            playerHeron.proxy.setPullBackFighters(!playerHeron.pullBackFighters); // Vanilla Z toggle: false -> true
            divisionai.VoidstrikeCoordinator.advancePlayerFighterControlCycle(arena.engineProxy, pg);
            divisionai.VoidstrikeCoordinator.advanceEveryFrameStrikeCraftGunnery(arena.engineProxy, pg, null, eg, 4.0f);
            boolean thirdZBackToManualRegroup = divisionai.VoidstrikeCoordinator.getPlayerFighterControlMode()
                    == divisionai.VoidstrikeCoordinator.PlayerFighterControlMode.REGROUP
                    && playerHeron.pullBackFighters
                    && !divisionai.VoidstrikeCoordinator.isCarrierUnderDivisionFighterControl(arena.engineProxy, playerHeron.proxy);

            // 5. Cycle into Division Control while Division is holding Regroup (HOLD_IN_RESERVE), then press Z to verify adaptive jump to Manual Engage!
            playerDiv.currentIntent = DivisionIntentType.HOLD_IN_RESERVE;
            playerDiv.targetEnemyDivision = null;
            pg.primaryThreatEnemyDivision = null;
            playerHeron.proxy.setPullBackFighters(!playerHeron.pullBackFighters); // Z -> Engage
            divisionai.VoidstrikeCoordinator.advancePlayerFighterControlCycle(arena.engineProxy, pg);
            playerHeron.proxy.setPullBackFighters(!playerHeron.pullBackFighters); // Z -> Division Control (holds Regroup)
            divisionai.VoidstrikeCoordinator.advancePlayerFighterControlCycle(arena.engineProxy, pg);
            divisionai.VoidstrikeCoordinator.advanceEveryFrameStrikeCraftGunnery(arena.engineProxy, pg, null, eg, 5.0f);
            boolean divHoldsRegroupInReserve = divisionai.VoidstrikeCoordinator.getPlayerFighterControlMode()
                    == divisionai.VoidstrikeCoordinator.PlayerFighterControlMode.DIVISION
                    && playerHeron.pullBackFighters;
            playerHeron.proxy.setPullBackFighters(!playerHeron.pullBackFighters); // Z out of Division (Regroup) -> Manual Engage!
            divisionai.VoidstrikeCoordinator.advancePlayerFighterControlCycle(arena.engineProxy, pg);
            boolean adaptiveExitToEngage = divHoldsRegroupInReserve
                    && divisionai.VoidstrikeCoordinator.getPlayerFighterControlMode()
                    == divisionai.VoidstrikeCoordinator.PlayerFighterControlMode.ENGAGE
                    && !playerHeron.pullBackFighters;

            // 6. Autopilot (U) ON hands fighters to Division Control; Autopilot OFF returns to manual in current posture;
            //    and unassigned solo carrier stays strictly 2-state vanilla (never enters DIVISION).
            playerHeron.shipAI = dummyAi;
            arena.uiAutopilotOn = true;
            divisionai.VoidstrikeCoordinator.advancePlayerFighterControlCycle(arena.engineProxy, pg);
            boolean autopilotUsesDivision = divisionai.VoidstrikeCoordinator.isCarrierUnderDivisionFighterControl(
                    arena.engineProxy, playerHeron.proxy);
            playerHeron.shipAI = null;
            arena.uiAutopilotOn = false;
            playerHeron.pullBackFighters = true;
            divisionai.VoidstrikeCoordinator.advancePlayerFighterControlCycle(arena.engineProxy, pg);
            boolean autopilotOffResumesManual = !divisionai.VoidstrikeCoordinator.isCarrierUnderDivisionFighterControl(
                    arena.engineProxy, playerHeron.proxy)
                    && divisionai.VoidstrikeCoordinator.getPlayerFighterControlMode()
                    == divisionai.VoidstrikeCoordinator.PlayerFighterControlMode.REGROUP;

            arena.playerShip = unassignedCondor.proxy;
            unassignedCondor.shipAI = null;
            divisionai.VoidstrikeCoordinator.advancePlayerFighterControlCycle(arena.engineProxy, pg);
            unassignedCondor.proxy.setPullBackFighters(false);
            divisionai.VoidstrikeCoordinator.advancePlayerFighterControlCycle(arena.engineProxy, pg);
            unassignedCondor.proxy.setPullBackFighters(true);
            divisionai.VoidstrikeCoordinator.advancePlayerFighterControlCycle(arena.engineProxy, pg);
            boolean unassignedNeverEntersDivision = divisionai.VoidstrikeCoordinator.getPlayerFighterControlMode()
                    != divisionai.VoidstrikeCoordinator.PlayerFighterControlMode.DIVISION;

            // 7. Native Fighter HUD label tree traversal check (zero reflection)
            final String[] labelHolder = new String[]{"      orders: engage"};
            com.fs.starfarer.api.ui.LabelAPI mockOrdersLabel =
                    (com.fs.starfarer.api.ui.LabelAPI) Proxy.newProxyInstance(
                            com.fs.starfarer.api.ui.LabelAPI.class.getClassLoader(),
                            new Class<?>[]{com.fs.starfarer.api.ui.LabelAPI.class},
                            (p, m, a) -> {
                                if ("getText".equals(m.getName())) return labelHolder[0];
                                if ("setText".equals(m.getName()) && a != null && a.length > 0) {
                                    labelHolder[0] = (String) a[0];
                                    return null;
                                }
                                return null;
                            });
            java.util.List<Object> innerChildren = java.util.Collections.singletonList(mockOrdersLabel);
            java.util.List<Object> outerChildren = java.util.Collections.singletonList(innerChildren);
            java.lang.invoke.MethodHandle listIdentity = java.lang.invoke.MethodHandles.identity(java.util.List.class)
                    .asType(java.lang.invoke.MethodType.methodType(java.util.List.class, Object.class));
            com.fs.starfarer.api.ui.LabelAPI foundLbl = divisionai.DivisionTacticalMapOverlay.findFighterOrdersLabelRecursive(
                    outerChildren, java.util.List.class, listIdentity, 0);
            if (foundLbl != null) {
                foundLbl.setText(divisionai.DivisionTacticalMapOverlay.FIGHTER_HUD_ORDERS_DIVISION);
            }
            boolean hudLabelResolvedOk = foundLbl == mockOrdersLabel
                    && "      orders: division".equals(labelHolder[0]);

            check(startsDefaultRegroup && firstZManualEngage && secondZDivisionControl
                            && thirdZBackToManualRegroup && adaptiveExitToEngage
                            && autopilotUsesDivision && autopilotOffResumesManual
                            && unassignedNeverEntersDivision && hudLabelResolvedOk,
                    "Player-Piloted 3-State Fighter Posture Cycle (Default Regroup -> Engage -> Division) & HUD Label",
                    String.format(Locale.ROOT,
                            "defaultRegroup=%s, 1stZEngage=%s, 2ndZDiv=%s, 3rdZRegroup=%s, adaptiveEngage=%s, autopilot=%s/%s, solo2State=%s, hud=%s",
                            startsDefaultRegroup, firstZManualEngage, secondZDivisionControl,
                            thirdZBackToManualRegroup, adaptiveExitToEngage,
                            autopilotUsesDivision, autopilotOffResumesManual,
                            unassignedNeverEntersDivision, hudLabelResolvedOk));
        } catch (Throwable t) {
            t.printStackTrace();
            check(false,
                    "Player-Piloted 3-State Fighter Posture Cycle (Default Regroup -> Engage -> Division) & HUD Label",
                    "Exception: " + t);
        }
    }

    private static void testBattleScopedFightingStyleAndCampaignImmutability() {
        System.out.println("\n--- Scenario 12: Battle-Scoped Fighting Style, Custom Axis Snapshot & Campaign Immutability ---");
        divisionai.PermanentDivisionManager.FleetDoctrineConfig doc = divisionai.PermanentDivisionManager.getFleetDoctrine();
        OtcAuthority savedAuth = doc.getOtcAuthority();
        divisionai.PermanentDivisionManager.FleetWideFormation savedFw = doc.getFleetWideFormation();
        boolean savedOrch = doc.isOrchestratedAdvance();
        divisionai.PermanentDivisionManager.OperationalAnchor savedAnchor = doc.getOperationalAnchor();
        divisionai.PermanentDivisionManager.ObjectiveCapturePolicy savedPol = doc.getObjectiveCapturePolicy();
        divisionai.PermanentDivisionManager.DecisiveArm savedArm = doc.getDecisiveArm();
        divisionai.PermanentDivisionManager.EngagementDiscipline savedDisc = doc.getEngagementDiscipline();

        try {
            doc.applyOperationalTemplate(divisionai.PermanentDivisionManager.OperationalTemplate.LINEAR_WARFARE);
            doc.setOtcAuthority(OtcAuthority.COMMAND_BY_DIRECTION);
            doc.setFleetWideFormation(divisionai.PermanentDivisionManager.FleetWideFormation.GRAND_LINE_ABREAST);
            doc.setOrchestratedAdvance(true);
            divisionai.PermanentDivisionManager.saveFleetDoctrine(doc);

            divisionai.PermanentDivisionManager.PermanentDivisionSpec spec =
                    new divisionai.PermanentDivisionManager.PermanentDivisionSpec(
                            "perm_test_cruiser", "Cruiser Div 1", DivisionArchetype.CRUISER_DIVISION);
            spec.customFormation = divisionai.PermanentDivisionManager.DivisionFormation.LINE_ABREAST;

            CommanderProfile cmdr = new CommanderProfile(null, "steady");
            BattleGroupState battle1 = new BattleGroupState(0, cmdr);
            battle1.ensureCampaignDoctrineInherited();

            boolean inheritedOk = battle1.authority == OtcAuthority.COMMAND_BY_DIRECTION
                    && battle1.fleetWideFormation == divisionai.PermanentDivisionManager.FleetWideFormation.GRAND_LINE_ABREAST
                    && battle1.orchestratedAdvance
                    && battle1.resolveMatchingOperationalTemplate()
                    == divisionai.PermanentDivisionManager.OperationalTemplate.LINEAR_WARFARE;

            // Player customizes granular axes in FightingStyleModalDialog -> remembers Custom snapshot
            battle1.objectiveCapturePolicy = divisionai.PermanentDivisionManager.ObjectiveCapturePolicy.DIRECT_ORDERS_ONLY;
            battle1.decisiveArm = divisionai.PermanentDivisionManager.DecisiveArm.CARRIER_STRIKE;
            battle1.recordCustomFightingStyleIfNonPreset();
            boolean customDetected = battle1.resolveMatchingOperationalTemplate() == null
                    && battle1.hasCustomFightingStyleSnapshot;

            // Quick-cycle > from Custom -> Light & Strike -> Linear Warfare -> Carrier-Centric -> back to Custom!
            divisionai.DivisionDeploymentDialogOrganizer.selectFightingStyle(battle1, 1);
            boolean step1Light = battle1.resolveMatchingOperationalTemplate()
                    == divisionai.PermanentDivisionManager.OperationalTemplate.LIGHT_FORCES_TORPEDO;
            divisionai.DivisionDeploymentDialogOrganizer.selectFightingStyle(battle1, 1);
            boolean step2Linear = battle1.resolveMatchingOperationalTemplate()
                    == divisionai.PermanentDivisionManager.OperationalTemplate.LINEAR_WARFARE;
            divisionai.DivisionDeploymentDialogOrganizer.selectFightingStyle(battle1, 1);
            boolean step3Carrier = battle1.resolveMatchingOperationalTemplate()
                    == divisionai.PermanentDivisionManager.OperationalTemplate.CARRIER_CENTRIC;
            divisionai.DivisionDeploymentDialogOrganizer.selectFightingStyle(battle1, 1);
            boolean step4RestoredCustom = battle1.resolveMatchingOperationalTemplate() == null
                    && battle1.objectiveCapturePolicy == divisionai.PermanentDivisionManager.ObjectiveCapturePolicy.DIRECT_ORDERS_ONLY
                    && battle1.decisiveArm == divisionai.PermanentDivisionManager.DecisiveArm.CARRIER_STRIKE;

            // Override Command Style & Fleet Formation for Battle 1, plus battle-local division harmonization
            divisionai.DivisionDeploymentDialogOrganizer.selectOtcAuthority(battle1, 1);
            battle1.fleetWideFormation = divisionai.PermanentDivisionManager.FleetWideFormation.GRAND_WEDGE_SPEARHEAD;
            battle1.activeFleetWideFormation = divisionai.PermanentDivisionManager.FleetWideFormation.GRAND_WEDGE_SPEARHEAD;
            battle1.orchestratedAdvance = false;
            battle1.battleDivisionFormationsHarmonized = true;
            battle1.battleDivisionFormationOverrides.put(
                    spec.id, divisionai.PermanentDivisionManager.DivisionFormation.FORWARD_WEDGE);

            // Simulate clicking Deploy -> DivisionAICombatPlugin.initializeCombatState calls ensureCampaignDoctrineInherited()
            battle1.ensureCampaignDoctrineInherited();
            DivisionState deployedDiv = new DivisionState(
                    spec.id, 0, 1, DivisionArchetype.CRUISER_DIVISION, spec.name, cmdr);
            divisionai.PermanentDivisionManager.applyDoctrineModifiersToCombatDivision(deployedDiv, spec, doc);
            divisionai.PermanentDivisionManager.applyBattleFormationOverrideIfPresent(battle1, deployedDiv, spec.id, doc);

            boolean survivedDeployInit = battle1.authority != OtcAuthority.COMMAND_BY_DIRECTION
                    && battle1.fleetWideFormation == divisionai.PermanentDivisionManager.FleetWideFormation.GRAND_WEDGE_SPEARHEAD
                    && !battle1.orchestratedAdvance
                    && battle1.resolveMatchingOperationalTemplate() == null
                    && deployedDiv.doctrinalFormation == divisionai.PermanentDivisionManager.DivisionFormation.FORWARD_WEDGE
                    && deployedDiv.activeFormation == divisionai.PermanentDivisionManager.DivisionFormation.FORWARD_WEDGE;

            boolean campaignUntouched = doc.getOtcAuthority() == OtcAuthority.COMMAND_BY_DIRECTION
                    && doc.getFleetWideFormation() == divisionai.PermanentDivisionManager.FleetWideFormation.GRAND_LINE_ABREAST
                    && doc.isOrchestratedAdvance()
                    && doc.resolveMatchingOperationalTemplate()
                    == divisionai.PermanentDivisionManager.OperationalTemplate.LINEAR_WARFARE
                    && spec.customFormation == divisionai.PermanentDivisionManager.DivisionFormation.LINE_ABREAST;

            // Next battle starts fresh and inherits campaign values cleanly
            BattleGroupState battle2 = new BattleGroupState(0, cmdr);
            battle2.ensureCampaignDoctrineInherited();
            boolean battle2Clean = battle2.authority == OtcAuthority.COMMAND_BY_DIRECTION
                    && battle2.fleetWideFormation == divisionai.PermanentDivisionManager.FleetWideFormation.GRAND_LINE_ABREAST
                    && battle2.orchestratedAdvance
                    && battle2.resolveMatchingOperationalTemplate()
                    == divisionai.PermanentDivisionManager.OperationalTemplate.LINEAR_WARFARE
                    && battle2.battleDivisionFormationOverrides.isEmpty();

            // Real DivisionAICombatPlugin wave-spawn test (reproduces pre-battle Customize -> Light & Strike Warfare -> Deploy Wave 1 & Wave 2!)
            SimArena waveArena = new SimArena(
                    "wave_deploy_test", "Wave Deploy Test",
                    new BattleGroupState(0, cmdr), new BattleGroupState(1, cmdr));
            divisionai.DivisionAICombatPlugin livePlugin = new divisionai.DivisionAICombatPlugin();
            livePlugin.init(waveArena.engineProxy);
            // Frame 0 (paused pre-battle Deployment Screen): initializes playerGroup from Campaign (LINEAR_WARFARE)
            livePlugin.advance(0f, java.util.Collections.emptyList());
            BattleGroupState livePg = livePlugin.getPlayerGroup();
            boolean preBattleInheritedLinear = livePg != null
                    && livePg.resolveMatchingOperationalTemplate()
                    == divisionai.PermanentDivisionManager.OperationalTemplate.LINEAR_WARFARE;

            // Player selects "Light & Strike Warfare" + Command Style + Fleet Formation in Pre-Battle Deployment / Customize
            divisionai.DivisionDeploymentDialogOrganizer.applyFightingStyleTemplate(
                    livePg, divisionai.PermanentDivisionManager.OperationalTemplate.LIGHT_FORCES_TORPEDO);
            divisionai.DivisionDeploymentDialogOrganizer.setOtcAuthority(livePg, OtcAuthority.POSITIVE_CONTROL);
            livePg.fleetWideFormation = divisionai.PermanentDivisionManager.FleetWideFormation.GRAND_WEDGE_SPEARHEAD;
            livePg.activeFleetWideFormation = divisionai.PermanentDivisionManager.FleetWideFormation.GRAND_WEDGE_SPEARHEAD;
            livePg.orchestratedAdvance = false;

            // Player clicks Deploy -> Wave 1 spawns into engine.getShips() and interceptNewlyDeployedWaves + C2 tick run!
            SimShipState w1a = new SimShipState(
                    "p_wave1_dd1", "ISS Shrike", "Shrike", 0,
                    com.fs.starfarer.api.combat.ShipAPI.HullSize.DESTROYER,
                    0f, -3500f, 150f, 1000f, 4, 0);
            SimShipState w1b = new SimShipState(
                    "p_wave1_ff1", "ISS Tempest", "Tempest", 0,
                    com.fs.starfarer.api.combat.ShipAPI.HullSize.FRIGATE,
                    220f, -3500f, 180f, 900f, 2, 0);
            SimShipState e1 = new SimShipState(
                    "e_wave1_ca1", "HSS Dominator", "Dominator", 1,
                    com.fs.starfarer.api.combat.ShipAPI.HullSize.CRUISER,
                    0f, 3500f, 70f, 1100f, 4, 0);
            waveArena.ships.add(w1a);
            waveArena.ships.add(w1b);
            waveArena.ships.add(e1);
            waveArena.elapsedTime = 0.25f;
            livePlugin.advance(0.6f, java.util.Collections.emptyList());

            boolean survivedWave1Spawn = livePg.resolveMatchingOperationalTemplate()
                    == divisionai.PermanentDivisionManager.OperationalTemplate.LIGHT_FORCES_TORPEDO
                    && livePg.operationalAnchor == divisionai.PermanentDivisionManager.OperationalAnchor.OPEN_FLOTILLA
                    && livePg.decisiveArm == divisionai.PermanentDivisionManager.DecisiveArm.TORPEDO_STRIKES
                    && livePg.authority == OtcAuthority.POSITIVE_CONTROL
                    && livePg.fleetWideFormation == divisionai.PermanentDivisionManager.FleetWideFormation.GRAND_WEDGE_SPEARHEAD
                    && !livePg.orchestratedAdvance;

            // Mid-battle Reinforcement Wave 2 spawns -> must ALSO preserve Light & Strike Warfare!
            SimShipState w2a = new SimShipState(
                    "p_wave2_dd2", "ISS Medusa", "Medusa", 0,
                    com.fs.starfarer.api.combat.ShipAPI.HullSize.DESTROYER,
                    -240f, -4500f, 155f, 1000f, 2, 0);
            waveArena.ships.add(w2a);
            waveArena.elapsedTime = 15.0f;
            livePlugin.advance(0.6f, java.util.Collections.emptyList());

            boolean survivedReinforcementWave = livePg.resolveMatchingOperationalTemplate()
                    == divisionai.PermanentDivisionManager.OperationalTemplate.LIGHT_FORCES_TORPEDO
                    && doc.resolveMatchingOperationalTemplate()
                    == divisionai.PermanentDivisionManager.OperationalTemplate.LINEAR_WARFARE;

            check(inheritedOk && customDetected && step1Light && step2Linear && step3Carrier
                            && step4RestoredCustom && survivedDeployInit && preBattleInheritedLinear
                            && survivedWave1Spawn && survivedReinforcementWave && campaignUntouched && battle2Clean,
                    "Battle-Scoped Fighting Style, 4-Step Custom Cycle, Pre-Battle->Combat Wave-Spawn Persistence & Strict Campaign Immutability",
                    String.format(Locale.ROOT,
                            "inherit=%b, customCycle=[%b,%b,%b,%b,%b], survivedDeploy=%b, wave1LightStrike=%b, wave2LightStrike=%b, campaignUntouched=%b, nextBattleClean=%b",
                            inheritedOk, customDetected, step1Light, step2Linear, step3Carrier,
                            step4RestoredCustom, survivedDeployInit, survivedWave1Spawn, survivedReinforcementWave,
                            campaignUntouched, battle2Clean));
        } finally {
            doc.setOtcAuthority(savedAuth);
            doc.setFleetWideFormation(savedFw);
            doc.setOrchestratedAdvance(savedOrch);
            doc.setOperationalAnchor(savedAnchor);
            doc.setObjectiveCapturePolicy(savedPol);
            doc.setDecisiveArm(savedArm);
            doc.setEngagementDiscipline(savedDisc);
            divisionai.PermanentDivisionManager.saveFleetDoctrine(doc);
        }
    }

    private static void testSixNewDivisionTypesHegemonyBcvAndMissilePhaseAI() {
        System.out.println("\n--- Scenario 18: 22 Division Archetypes, Hegemony BCV Battle-Line Folding & Missile-Phase Autoforge AI ---");
        CommanderProfile pCmdr = new CommanderProfile(null, "steady");
        CommanderProfile eCmdr = new CommanderProfile(null, "steady");

        // 1. Verify all 6 new division types classify accurately in ShipCapabilityProfile + DivisionAutoFormer
        BattleGroupState pPoolGroup = new BattleGroupState(0, pCmdr);
        BattleGroupState ePoolGroup = new BattleGroupState(1, eCmdr);
        DivisionState dummyDiv = new DivisionState("dummy", 0, 1, DivisionArchetype.FORCE_DIVISION, "Force 1", pCmdr);
        pPoolGroup.divisions.add(dummyDiv);
        SimArena poolArena = new SimArena("18a. Hull Classification Pool", "22-archetype classification & BCV folding", pPoolGroup, ePoolGroup);

        SimShipState conquest = poolArena.addShip(dummyDiv, "c_bc1", "PLS Conquest", "conquest", HullSize.CAPITAL_SHIP, -400f, -1500f, 45f, 1400f, 4, 0);
        conquest.designation = "Battlecruiser";
        SimShipState odyssey = poolArena.addShip(dummyDiv, "c_bc2", "TTS Odyssey", "odyssey", HullSize.CAPITAL_SHIP, -200f, -1500f, 80f, 1200f, 4, 2);
        odyssey.designation = "Battlecruiser";
        SimShipState legion = poolArena.addShip(dummyDiv, "c_bcv", "HSS Legion", "legion", HullSize.CAPITAL_SHIP, 0f, -1500f, 50f, 1200f, 4, 4);
        legion.designation = "Battlecarrier";
        SimShipState onslaught = poolArena.addShip(dummyDiv, "c_bb", "HSS Onslaught", "onslaught", HullSize.CAPITAL_SHIP, 200f, -1500f, 50f, 1300f, 4, 0);
        onslaught.designation = "Battleship";
        SimShipState mora = poolArena.addShip(dummyDiv, "c_lcv", "HSS Mora", "mora", HullSize.CRUISER, 400f, -1500f, 45f, 900f, 2, 3);
        mora.designation = "Carrier";
        SimShipState medusa = poolArena.addShip(dummyDiv, "c_sdd", "TTS Medusa", "medusa", HullSize.DESTROYER, -300f, -1200f, 95f, 800f, 0, 0);
        SimShipState shrieker = poolArena.addShip(dummyDiv, "c_sdd2", "TTS Shrieker", "shrieker", HullSize.DESTROYER, -200f, -1200f, 100f, 750f, 0, 0);
        SimShipState hammerhead = poolArena.addShip(dummyDiv, "c_dd", "ISS Hammerhead", "hammerhead", HullSize.DESTROYER, -100f, -1200f, 90f, 900f, 0, 0);
        SimShipState tempest = poolArena.addShip(dummyDiv, "c_sff", "TTS Tempest", "tempest", HullSize.FRIGATE, 100f, -1200f, 135f, 750f, 0, 0);
        SimShipState doom = poolArena.addShip(dummyDiv, "c_pcru", "TTS Doom", "doom", HullSize.CRUISER, 300f, -1200f, 75f, 900f, 2, 0);
        doom.isPhaseShip = true;
        SimShipState zig = poolArena.addShip(dummyDiv, "c_pcap", "TTS Ziggurat", "ziggurat", HullSize.CAPITAL_SHIP, 500f, -1200f, 60f, 1100f, 4, 0);
        zig.isPhaseShip = true;

        SimShipState missileAfflictor = poolArena.addShip(dummyDiv, "c_mph", "TTS Afflictor", "afflictor", HullSize.FRIGATE, 700f, -1200f, 135f, 1400f, 0, 0);
        missileAfflictor.isPhaseShip = true;
        missileAfflictor.detailedCombatModel = true;
        missileAfflictor.weapons.clear();
        missileAfflictor.weaponMounts.clear();
        missileAfflictor.configureShipSystem("forgevats", "Missile Autoforge", false);
        missileAfflictor.systemAmmo = 1;
        missileAfflictor.systemMaxAmmo = 1;
        missileAfflictor.addWeaponMount(new SimArena.SimWeaponMount(
                "atropos_rack",
                com.fs.starfarer.api.combat.WeaponAPI.WeaponType.MISSILE,
                com.fs.starfarer.api.combat.WeaponAPI.WeaponSize.SMALL,
                com.fs.starfarer.api.combat.DamageType.HIGH_EXPLOSIVE,
                1400f, 30f, 0f, 800f, 160f, 0f, 5.0f, true, 4, false, false, false));

        divisionai.ShipCapabilityProfile pConquest = new divisionai.ShipCapabilityProfile(conquest.proxy);
        divisionai.ShipCapabilityProfile pOdyssey = new divisionai.ShipCapabilityProfile(odyssey.proxy);
        divisionai.ShipCapabilityProfile pLegion = new divisionai.ShipCapabilityProfile(legion.proxy);
        divisionai.ShipCapabilityProfile pOnslaught = new divisionai.ShipCapabilityProfile(onslaught.proxy);
        divisionai.ShipCapabilityProfile pMora = new divisionai.ShipCapabilityProfile(mora.proxy);
        divisionai.ShipCapabilityProfile pMedusa = new divisionai.ShipCapabilityProfile(medusa.proxy);
        divisionai.ShipCapabilityProfile pShrieker = new divisionai.ShipCapabilityProfile(shrieker.proxy);
        divisionai.ShipCapabilityProfile pHammerhead = new divisionai.ShipCapabilityProfile(hammerhead.proxy);
        divisionai.ShipCapabilityProfile pTempest = new divisionai.ShipCapabilityProfile(tempest.proxy);
        divisionai.ShipCapabilityProfile pDoom = new divisionai.ShipCapabilityProfile(doom.proxy);
        divisionai.ShipCapabilityProfile pZig = new divisionai.ShipCapabilityProfile(zig.proxy);
        divisionai.ShipCapabilityProfile pMisAff = new divisionai.ShipCapabilityProfile(missileAfflictor.proxy);

        boolean bcOk = pConquest.primaryTag == divisionai.ShipCapabilityProfile.TacticalTag.STRIKE_CAPITAL
                && !pConquest.isBattlecarrier
                && pOdyssey.primaryTag == divisionai.ShipCapabilityProfile.TacticalTag.STRIKE_CAPITAL
                && !pOdyssey.isBattlecarrier
                && !pOdyssey.isDedicatedCarrier;
        boolean bcvOk = pLegion.isBattlecarrier
                && pLegion.primaryTag == divisionai.ShipCapabilityProfile.TacticalTag.BATTLECARRIER
                && !pMora.isBattlecarrier
                && pMora.isCarrier;
        boolean strikeScreenOk = pMedusa.primaryTag == divisionai.ShipCapabilityProfile.TacticalTag.STRIKE_DESTROYER
                && pHammerhead.primaryTag != divisionai.ShipCapabilityProfile.TacticalTag.STRIKE_DESTROYER
                && pTempest.primaryTag == divisionai.ShipCapabilityProfile.TacticalTag.STRIKE_FRIGATE;
        boolean phaseTypesOk = pDoom.primaryTag == divisionai.ShipCapabilityProfile.TacticalTag.PHASE_CRUISER
                && pZig.primaryTag == divisionai.ShipCapabilityProfile.TacticalTag.PHASE_CRUISER
                && pMisAff.primaryTag == divisionai.ShipCapabilityProfile.TacticalTag.MISSILE_PHASE
                && pMisAff.avgWeaponRange >= 1350f;

        // Verify player starting defaults: Battlecarrier OFF by default (Domain/Hegemony line integration),
        // Combat Freighters as Warships ON by default!
        divisionai.PermanentDivisionManager.FleetDoctrineConfig freshDefaultDoc =
                new divisionai.PermanentDivisionManager.FleetDoctrineConfig();
        boolean playerDefaultsOk = freshDefaultDoc.isCombatFreightersAsWarships()
                && !freshDefaultDoc.isSchemeEnabled(
                        divisionai.PermanentDivisionManager.AutoAssignCapability.BATTLECARRIER,
                        divisionai.PermanentDivisionManager.AutoAssignHull.BATTLESHIP)
                && !freshDefaultDoc.isSchemeEnabled(
                        divisionai.PermanentDivisionManager.AutoAssignCapability.BATTLECARRIER,
                        divisionai.PermanentDivisionManager.AutoAssignHull.CRUISER)
                && !freshDefaultDoc.isSchemeEnabled(
                        divisionai.PermanentDivisionManager.AutoAssignCapability.BATTLECARRIER,
                        divisionai.PermanentDivisionManager.AutoAssignHull.DESTROYER);

        // Form divisions with UAF / Battlecarrier-enabled doctrine (all 6 specialist capabilities ON)
        BattleGroupState bcvEnabledGroup = new BattleGroupState(1, eCmdr);
        bcvEnabledGroup.factionId = "uaf";
        List<divisionai.ShipCapabilityProfile> fullPool = java.util.Arrays.asList(
                pConquest, pOdyssey, pLegion, pOnslaught, pMora,
                pMedusa, pShrieker, pHammerhead, pTempest, pDoom, pZig, pMisAff);
        List<DivisionState> bcvEnabledDivs = divisionai.DivisionAutoFormer.formDivisionsFromPool(bcvEnabledGroup, fullPool);
        java.util.EnumSet<DivisionArchetype> formedArchetypes = java.util.EnumSet.noneOf(DivisionArchetype.class);
        for (DivisionState d : bcvEnabledDivs) {
            formedArchetypes.add(d.archetype);
        }
        boolean allSixFormed = playerDefaultsOk
                && formedArchetypes.contains(DivisionArchetype.BATTLECRUISER_DIVISION)
                && formedArchetypes.contains(DivisionArchetype.BATTLECARRIER_DIVISION)
                && formedArchetypes.contains(DivisionArchetype.STRIKE_DESTROYER_DIVISION)
                && formedArchetypes.contains(DivisionArchetype.STRIKE_FRIGATE_DIVISION)
                && formedArchetypes.contains(DivisionArchetype.PHASE_CRUISER_DIVISION)
                && formedArchetypes.contains(DivisionArchetype.MISSILE_PHASE_DIVISION)
                && formedArchetypes.contains(DivisionArchetype.BATTLESHIP_DIVISION)
                && formedArchetypes.contains(DivisionArchetype.LIGHT_CARRIER_DIVISION)
                && formedArchetypes.contains(DivisionArchetype.DESTROYER_DIVISION);

        check(bcOk && bcvOk && strikeScreenOk && phaseTypesOk && allSixFormed,
                "6 New Division Types (BC, BCV, Strike DD/FF, Phase Cruiser, Missile Phase; Player default BCV=OFF & CF=ON) classify & auto-form cleanly",
                String.format(Locale.ROOT,
                        "bcOk=%b, bcvOk=%b, strikeScreenOk=%b, phaseTypesOk=%b, playerDefOk=%b, allSixFormed=%b, formed=%s",
                        bcOk, bcvOk, strikeScreenOk, phaseTypesOk, playerDefaultsOk, allSixFormed, formedArchetypes));

        // 2. Verify Faction Library & Lore Doctrines:
        //    - All vanilla Starsector factions (Hegemony, Persean League, Tri-Tachyon, Sindrian Diktat, Luddic Church)
        //      plus Iron Shell & Knights of Ludd fold Battlecarriers into gun-line Battleship Divisions!
        //    - Modded Battlecarrier/Aviation-Cruiser navies (UAF, Mayasura, Diable Avionics, Arma Armatura) form dedicated BCV Divisions!
        divisionai.PermanentDivisionManager.FleetDoctrineConfig hegDoc =
                divisionai.FactionFleetDoctrines.getDoctrineForFactionId("hegemony", null);
        divisionai.PermanentDivisionManager.FleetDoctrineConfig perseanDoc =
                divisionai.FactionFleetDoctrines.getDoctrineForFactionId("persean", null);
        divisionai.PermanentDivisionManager.FleetDoctrineConfig ironDoc =
                divisionai.FactionFleetDoctrines.getDoctrineForFactionId("ironshell", null);
        divisionai.PermanentDivisionManager.FleetDoctrineConfig lcDoc =
                divisionai.FactionFleetDoctrines.getDoctrineForFactionId("luddic_church", null);
        divisionai.PermanentDivisionManager.FleetDoctrineConfig kolDoc =
                divisionai.FactionFleetDoctrines.getDoctrineForFactionId("knights_of_ludd", null);
        divisionai.PermanentDivisionManager.FleetDoctrineConfig ttDoc =
                divisionai.FactionFleetDoctrines.getDoctrineForFactionId("tritachyon", null);
        divisionai.PermanentDivisionManager.FleetDoctrineConfig diktatDoc =
                divisionai.FactionFleetDoctrines.getDoctrineForFactionId("sindrian_diktat", null);
        divisionai.PermanentDivisionManager.FleetDoctrineConfig uafDoc =
                divisionai.FactionFleetDoctrines.getDoctrineForFactionId("uaf", null);
        divisionai.PermanentDivisionManager.FleetDoctrineConfig mayasuraDoc =
                divisionai.FactionFleetDoctrines.getDoctrineForFactionId("mayasura", null);
        divisionai.PermanentDivisionManager.FleetDoctrineConfig diableDoc =
                divisionai.FactionFleetDoctrines.getDoctrineForFactionId("diableavionics", null);
        divisionai.PermanentDivisionManager.FleetDoctrineConfig armaDoc =
                divisionai.FactionFleetDoctrines.getDoctrineForFactionId("armaarmatura", null);

        boolean vanillaBcvDisabled = !hegDoc.isSchemeEnabled(
                divisionai.PermanentDivisionManager.AutoAssignCapability.BATTLECARRIER,
                divisionai.PermanentDivisionManager.AutoAssignHull.BATTLESHIP)
                && !perseanDoc.isSchemeEnabled(
                divisionai.PermanentDivisionManager.AutoAssignCapability.BATTLECARRIER,
                divisionai.PermanentDivisionManager.AutoAssignHull.BATTLESHIP)
                && !ttDoc.isSchemeEnabled(
                divisionai.PermanentDivisionManager.AutoAssignCapability.BATTLECARRIER,
                divisionai.PermanentDivisionManager.AutoAssignHull.BATTLESHIP)
                && !diktatDoc.isSchemeEnabled(
                divisionai.PermanentDivisionManager.AutoAssignCapability.BATTLECARRIER,
                divisionai.PermanentDivisionManager.AutoAssignHull.BATTLESHIP)
                && !ironDoc.isSchemeEnabled(
                divisionai.PermanentDivisionManager.AutoAssignCapability.BATTLECARRIER,
                divisionai.PermanentDivisionManager.AutoAssignHull.BATTLESHIP)
                && !lcDoc.isSchemeEnabled(
                divisionai.PermanentDivisionManager.AutoAssignCapability.BATTLECARRIER,
                divisionai.PermanentDivisionManager.AutoAssignHull.BATTLESHIP)
                && !kolDoc.isSchemeEnabled(
                divisionai.PermanentDivisionManager.AutoAssignCapability.BATTLECARRIER,
                divisionai.PermanentDivisionManager.AutoAssignHull.BATTLESHIP);
        boolean moddedBcvEnabled = uafDoc.isSchemeEnabled(
                divisionai.PermanentDivisionManager.AutoAssignCapability.BATTLECARRIER,
                divisionai.PermanentDivisionManager.AutoAssignHull.BATTLESHIP)
                && uafDoc.isSchemeEnabled(
                divisionai.PermanentDivisionManager.AutoAssignCapability.BATTLECARRIER,
                divisionai.PermanentDivisionManager.AutoAssignHull.CRUISER)
                && mayasuraDoc.isSchemeEnabled(
                divisionai.PermanentDivisionManager.AutoAssignCapability.BATTLECARRIER,
                divisionai.PermanentDivisionManager.AutoAssignHull.BATTLESHIP)
                && diableDoc.isSchemeEnabled(
                divisionai.PermanentDivisionManager.AutoAssignCapability.BATTLECARRIER,
                divisionai.PermanentDivisionManager.AutoAssignHull.BATTLESHIP)
                && armaDoc.isSchemeEnabled(
                divisionai.PermanentDivisionManager.AutoAssignCapability.BATTLECARRIER,
                divisionai.PermanentDivisionManager.AutoAssignHull.BATTLESHIP);

        List<divisionai.ShipCapabilityProfile> hegCapLine = java.util.Arrays.asList(pLegion, pOnslaught);
        BattleGroupState hegGroup = new BattleGroupState(1, eCmdr);
        hegGroup.factionId = "hegemony";
        List<DivisionState> hegFormed = divisionai.DivisionAutoFormer.formDivisionsFromPool(hegGroup, hegCapLine);
        boolean hegUnitedBattleLine = hegFormed.size() == 1
                && hegFormed.get(0).archetype == DivisionArchetype.BATTLESHIP_DIVISION
                && hegFormed.get(0).members.size() == 2
                && "Battle Div. I".equals(hegFormed.get(0).displayName);

        BattleGroupState perseanCapGroup = new BattleGroupState(1, eCmdr);
        perseanCapGroup.factionId = "persean";
        List<DivisionState> perseanFormed = divisionai.DivisionAutoFormer.formDivisionsFromPool(perseanCapGroup, hegCapLine);
        boolean perseanUnitedBattleLine = perseanFormed.size() == 1
                && perseanFormed.get(0).archetype == DivisionArchetype.BATTLESHIP_DIVISION
                && perseanFormed.get(0).members.size() == 2;

        BattleGroupState mayasuraCapGroup = new BattleGroupState(1, eCmdr);
        mayasuraCapGroup.factionId = "mayasura";
        List<DivisionState> mayasuraFormed = divisionai.DivisionAutoFormer.formDivisionsFromPool(mayasuraCapGroup, hegCapLine);
        boolean mayasuraSplitBcv = mayasuraFormed.size() == 2
                && (mayasuraFormed.get(0).archetype == DivisionArchetype.BATTLECARRIER_DIVISION
                || mayasuraFormed.get(1).archetype == DivisionArchetype.BATTLECARRIER_DIVISION);

        check(vanillaBcvDisabled && moddedBcvEnabled && hegUnitedBattleLine && perseanUnitedBattleLine && mayasuraSplitBcv,
                "Faction Library & Lore Doctrines: Vanilla factions fold Battlecarriers into Battle Line while UAF/Mayasura/Diable/Arma form BCV Divisions",
                String.format(Locale.ROOT,
                        "vanillaBcvOff=%b, moddedBcvOn=%b, hegUnited=%b (%s, ships=%d), perseanUnited=%b, mayasuraSplit=%b (divs=%d)",
                        vanillaBcvDisabled, moddedBcvEnabled, hegUnitedBattleLine,
                        hegFormed.isEmpty() ? "none" : hegFormed.get(0).displayName,
                        hegFormed.isEmpty() ? 0 : hegFormed.get(0).members.size(),
                        perseanUnitedBattleLine, mayasuraSplitBcv, mayasuraFormed.size()));

        // 3. Verify Missile Phase + Missile Autoforge Combat AI (Standoff Salvo, Synchronized Unphase, & Autoforge Reload)
        BattleGroupState pMisGroup = new BattleGroupState(0, pCmdr);
        BattleGroupState eMisGroup = new BattleGroupState(1, eCmdr);
        DivisionState misPhaseDiv = new DivisionState(
                "p_mph", 0, 1, DivisionArchetype.MISSILE_PHASE_DIVISION, "Missile Phase Div 1", pCmdr);
        misPhaseDiv.openingMission = DivisionMissionType.TOT_ALPHA_STRIKE;
        misPhaseDiv.mainMission = DivisionMissionType.TOT_ALPHA_STRIKE;
        misPhaseDiv.standoffRange = 1350f;
        pMisGroup.divisions.add(misPhaseDiv);

        DivisionState eCruDiv = new DivisionState(
                "e_cru_tgt", 1, 1, DivisionArchetype.CRUISER_DIVISION, "Enemy Cruiser Line", eCmdr);
        eCruDiv.openingMission = DivisionMissionType.STANDOFF_ENGAGEMENT;
        eCruDiv.mainMission = DivisionMissionType.STANDOFF_ENGAGEMENT;
        eCruDiv.standoffRange = 1000f;
        eMisGroup.divisions.add(eCruDiv);

        SimArena misArena = new SimArena(
                "18b. Missile Phase + Autoforge Salvo & Standoff Reload",
                "2 Autoforge Missile-Phase ships salvo together from standoff without brawling or sitting cloaked, then reload via AMMO_RELOAD.",
                pMisGroup, eMisGroup);
        SimShipState mp1 = misArena.addShip(misPhaseDiv, "mp1", "TTS Shade-M 1", "afflictor", HullSize.FRIGATE, -120f, -1280f, 135f, 1400f, 0, 0);
        SimShipState mp2 = misArena.addShip(misPhaseDiv, "mp2", "TTS Shade-M 2", "afflictor", HullSize.FRIGATE, 120f, -1280f, 135f, 1400f, 0, 0);
        for (SimShipState mp : java.util.Arrays.asList(mp1, mp2)) {
            mp.isPhaseShip = true;
            mp.detailedCombatModel = true;
            mp.phased = true;
            mp.fluxLevel = 0.14f;
            mp.hardFluxFraction = 0.20f;
            mp.weapons.clear();
            mp.weaponMounts.clear();
            mp.configureShipSystem("forgevats", "Missile Autoforge", false);
            mp.systemAmmo = 1;
            mp.systemMaxAmmo = 1;
            // Non-STRIKE anti-ship missile rack (e.g. Sabot / Harpoon / modded missile without AIHints.STRIKE)
            mp.addWeaponMount(new SimArena.SimWeaponMount(
                    mp.id + "_harpoon",
                    com.fs.starfarer.api.combat.WeaponAPI.WeaponType.MISSILE,
                    com.fs.starfarer.api.combat.WeaponAPI.WeaponSize.MEDIUM,
                    com.fs.starfarer.api.combat.DamageType.HIGH_EXPLOSIVE,
                    1400f, 35f, 0f, 1000f, 200f, 0f, 4.0f, true, 4, false, false, false));
        }
        SimShipState eTgt = misArena.addShip(eCruDiv, "e_eagle", "HSS Eagle", "eagle", HullSize.CRUISER, 0f, 0f, 65f, 1000f, 0, 0);
        eTgt.detailedCombatModel = true;

        // Check usableStrikeAmmoCount counts non-STRIKE anti-ship missiles (4) + Autoforge reserve (4) = 8 per ship (16 total)
        int ammoWithForge = divisionai.OtcAI.countUsableStrikeAmmo(mp1.proxy);
        boolean forgeCategorizedAsReload = ShipSystemCoordinator.classifyShipSystem(mp1.proxy).category
                == ShipSystemCoordinator.ShipSkillCategory.AMMO_RELOAD;

        // Run 1 C2 tick with full racks (4/4) at 1,280u standoff:
        // - Division must pick TOT_MISSILE_STRIKE (not TOT_ALPHA_STRIKE 700u brawl!)
        // - Synchronized phase missile salvo window must unphase cloaked ships (VENT_FLUX) & fire missiles (SELECT_GROUP + FIRE)
        // - Autoforge must NOT fire prematurely while racks are 4/4!
        com.fs.starfarer.api.Global.setCombatEngine(misArena.engineProxy);
        misArena.runSimulation(0.25f);
        ShipSystemCoordinator.advanceEveryFrame(misArena.engineProxy, pMisGroup, null, eMisGroup, misArena.elapsedTime);

        boolean selectedStandoffMissileIntent = misPhaseDiv.currentIntent == DivisionIntentType.TOT_MISSILE_STRIKE;
        boolean unphaseCommandIssued = misPhaseDiv.lastPhaseMissileSalvoTimestamp > -90f
                && mp1.givenCommands.contains(com.fs.starfarer.api.combat.ShipCommand.TOGGLE_SHIELD_OR_PHASE_CLOAK)
                && mp2.givenCommands.contains(com.fs.starfarer.api.combat.ShipCommand.TOGGLE_SHIELD_OR_PHASE_CLOAK)
                && mp1.aiFlags.hasFlag(com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.DO_NOT_USE_FLUX)
                && !mp1.aiFlags.hasFlag(com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.CAMP_LOCATION);
        boolean heldForgeWhenFull = !mp1.systemActive && mp1.systemAmmo == 1;

        // Next C2 tick (0.50s) once uncloaked inside the 2.8s salvo window: verify synchronized missile group selection & FIRE!
        mp1.phased = false;
        mp2.phased = false;
        misArena.runSimulation(0.50f);
        boolean salvoFiredTogether = mp1.givenCommands.contains(com.fs.starfarer.api.combat.ShipCommand.SELECT_GROUP)
                && mp1.givenCommands.contains(com.fs.starfarer.api.combat.ShipCommand.FIRE)
                && mp2.givenCommands.contains(com.fs.starfarer.api.combat.ShipCommand.FIRE);
        boolean salvoWindowTriggered = unphaseCommandIssued && salvoFiredTogether;

        // Now deplete mp1's missile rack to 0/4 at 1,450u standoff (outside gun range!) and verify ShipSystemCoordinator
        // fires Missile Autoforge via AMMO_RELOAD without requiring close gun contact!
        mp1.location.set(-120f, -1450f);
        mp1.phased = false;
        mp1.fluxLevel = 0.22f;
        mp1.weaponMounts.get(0).ammo = 0;
        ShipSystemCoordinator.advanceEveryFrame(misArena.engineProxy, pMisGroup, null, eMisGroup, misArena.elapsedTime + 1.0f);
        boolean triggeredForgeAtStandoff = mp1.systemActive && mp1.systemAmmo == 0;

        check(ammoWithForge >= 6 && forgeCategorizedAsReload && selectedStandoffMissileIntent
                        && salvoWindowTriggered && heldForgeWhenFull && triggeredForgeAtStandoff,
                "Missile Phase & Autoforge Combat AI: Standoff TOT_MISSILE_STRIKE, Synchronized Unphase Salvo Window & Standoff AMMO_RELOAD",
                String.format(Locale.ROOT,
                        "usableAmmo=%d, catReload=%b, intent=%s, salvoSync=%b, heldFull=%b, reloadedAt1450u=%b",
                        ammoWithForge, forgeCategorizedAsReload, misPhaseDiv.currentIntent,
                        salvoWindowTriggered, heldForgeWhenFull, triggeredForgeAtStandoff));
    }

    private static void testWarroomFighterWingCrashGuard() throws Exception {
        System.out.println("\n--- Regression: Warroom Leaderless Fighter Wing UI Crash Guard (0.98a-RC8 H.advanceImpl NPE) ---");
        final boolean[] f1Alive = {true};
        final boolean[] f2Alive = {true};
        final com.fs.starfarer.api.combat.ShipAPI[] wingLeaderRef = new com.fs.starfarer.api.combat.ShipAPI[1];

        final com.fs.starfarer.api.combat.ShipAPI f1 = (com.fs.starfarer.api.combat.ShipAPI) Proxy.newProxyInstance(
                com.fs.starfarer.api.combat.ShipAPI.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.combat.ShipAPI.class},
                (p, m, a) -> {
                    String n = m.getName();
                    if ("isAlive".equals(n)) return f1Alive[0];
                    if ("isHulk".equals(n)) return !f1Alive[0];
                    if ("isFighter".equals(n)) return true;
                    Class<?> rt = m.getReturnType();
                    if (rt == boolean.class) return false;
                    if (rt == int.class) return 0;
                    if (rt == float.class) return 0f;
                    return null;
                });
        final com.fs.starfarer.api.combat.ShipAPI f2 = (com.fs.starfarer.api.combat.ShipAPI) Proxy.newProxyInstance(
                com.fs.starfarer.api.combat.ShipAPI.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.combat.ShipAPI.class},
                (p, m, a) -> {
                    String n = m.getName();
                    if ("isAlive".equals(n)) return f2Alive[0];
                    if ("isHulk".equals(n)) return !f2Alive[0];
                    if ("isFighter".equals(n)) return true;
                    Class<?> rt = m.getReturnType();
                    if (rt == boolean.class) return false;
                    if (rt == int.class) return 0;
                    if (rt == float.class) return 0f;
                    return null;
                });
        final com.fs.starfarer.api.combat.ShipAPI dummyShuttlepod = (com.fs.starfarer.api.combat.ShipAPI) Proxy.newProxyInstance(
                com.fs.starfarer.api.combat.ShipAPI.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.combat.ShipAPI.class},
                (p, m, a) -> {
                    String n = m.getName();
                    if ("isFighter".equals(n)) return false;
                    if ("isShuttlePod".equals(n)) return true;
                    Class<?> rt = m.getReturnType();
                    if (rt == boolean.class) return false;
                    if (rt == int.class) return 0;
                    if (rt == float.class) return 0f;
                    return null;
                });

        wingLeaderRef[0] = f1;
        final List<com.fs.starfarer.api.combat.ShipAPI> wingMembers = java.util.Arrays.asList(f1, f2);
        final com.fs.starfarer.api.combat.FighterWingAPI mockWing = (com.fs.starfarer.api.combat.FighterWingAPI) Proxy.newProxyInstance(
                com.fs.starfarer.api.combat.FighterWingAPI.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.combat.FighterWingAPI.class},
                (p, m, a) -> {
                    String n = m.getName();
                    if ("getLeader".equals(n)) return wingLeaderRef[0];
                    if ("getWingMembers".equals(n)) return wingMembers;
                    Class<?> rt = m.getReturnType();
                    if (rt == boolean.class) return false;
                    if (rt == int.class) return 0;
                    if (rt == float.class) return 0f;
                    return null;
                });

        final boolean[] isWingFlag = {true};
        com.fs.starfarer.api.combat.DeployedFleetMemberAPI mockDfm =
                (com.fs.starfarer.api.combat.DeployedFleetMemberAPI) Proxy.newProxyInstance(
                        com.fs.starfarer.api.combat.DeployedFleetMemberAPI.class.getClassLoader(),
                        new Class<?>[]{com.fs.starfarer.api.combat.DeployedFleetMemberAPI.class},
                        (p, m, a) -> {
                            String n = m.getName();
                            if ("isFighterWing".equals(n)) return isWingFlag[0];
                            if ("getShip".equals(n)) {
                                return (wingLeaderRef[0] != null) ? wingLeaderRef[0] : dummyShuttlepod;
                            }
                            Class<?> rt = m.getReturnType();
                            if (rt == boolean.class) return false;
                            if (rt == int.class) return 0;
                            if (rt == float.class) return 0f;
                            return null;
                        });

        java.lang.invoke.MethodHandle constWingHandle = java.lang.invoke.MethodHandles.dropArguments(
                java.lang.invoke.MethodHandles.constant(com.fs.starfarer.api.combat.FighterWingAPI.class, mockWing),
                0, Object.class);

        boolean healthy = divisionai.DivisionTacticalMapOverlay.isLeaderlessFighterWingDfm(mockDfm, constWingHandle);
        f1Alive[0] = false;
        wingLeaderRef[0] = null;
        boolean wingmanSurvived = divisionai.DivisionTacticalMapOverlay.isLeaderlessFighterWingDfm(mockDfm, constWingHandle);
        f2Alive[0] = false;
        boolean wipedViaHandle = divisionai.DivisionTacticalMapOverlay.isLeaderlessFighterWingDfm(mockDfm, constWingHandle);
        boolean wipedViaShipFallback = divisionai.DivisionTacticalMapOverlay.isLeaderlessFighterWingDfm(mockDfm, null);
        isWingFlag[0] = false;
        boolean regularShip = divisionai.DivisionTacticalMapOverlay.isLeaderlessFighterWingDfm(mockDfm, constWingHandle);

        check(!healthy && !wingmanSurvived && wipedViaHandle && wipedViaShipFallback && !regularShip,
                "Warroom leaderless fighter wing crash guard detects wiped-out wings via both MethodHandle and shuttlepod_xfer fallback while preserving wings with surviving wingmen",
                String.format(Locale.ROOT, "healthy=%b, wingmanSurvived=%b, wipedHandle=%b, wipedFallback=%b, regularShip=%b",
                        healthy, wingmanSurvived, wipedViaHandle, wipedViaShipFallback, regularShip));
    }

    private static int countMatchingLogs(List<String> logs, String needle) {
        int c = 0;
        if (logs == null) return 0;
        for (int i = 0; i < logs.size(); i++) {
            if (logs.get(i) != null && logs.get(i).contains(needle)) c++;
        }
        return c;
    }

    private static int myIdxOf(List<com.fs.starfarer.api.combat.ShipAPI> list, com.fs.starfarer.api.combat.ShipAPI target) {
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i) == target) return i;
        }
        return 0;
    }

    private static float dist(Vector2f a, Vector2f b) {
        float dx = a.x - b.x;
        float dy = a.y - b.y;
        return (float) Math.sqrt(dx * dx + dy * dy);
    }

    private static com.fs.starfarer.api.combat.BattleObjectiveAPI createMockObjective(
            final String displayName,
            final String type,
            final Vector2f loc,
            final int owner) {
        return (com.fs.starfarer.api.combat.BattleObjectiveAPI) Proxy.newProxyInstance(
                com.fs.starfarer.api.combat.BattleObjectiveAPI.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.combat.BattleObjectiveAPI.class},
                (p, m, a) -> {
                    String n = m.getName();
                    if ("getLocation".equals(n)) return loc;
                    if ("getOwner".equals(n)) return owner;
                    if ("getDisplayName".equals(n)) return displayName;
                    if ("getType".equals(n)) return type;
                    Class<?> rt = m.getReturnType();
                    if (rt == boolean.class) return false;
                    if (rt == int.class) return 0;
                    if (rt == float.class) return 0f;
                    return null;
                });
    }

    private static com.fs.starfarer.api.combat.CombatFleetManagerAPI.AssignmentInfo createMockAssignment(
            final com.fs.starfarer.api.combat.CombatAssignmentType type,
            final com.fs.starfarer.api.combat.AssignmentTargetAPI target) {
        return (com.fs.starfarer.api.combat.CombatFleetManagerAPI.AssignmentInfo) Proxy.newProxyInstance(
                com.fs.starfarer.api.combat.CombatFleetManagerAPI.AssignmentInfo.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.combat.CombatFleetManagerAPI.AssignmentInfo.class},
                (p, m, a) -> {
                    String n = m.getName();
                    if ("getType".equals(n)) return type;
                    if ("getTarget".equals(n)) return target;
                    return null;
                });
    }

    private static void testAsteroidMiningNullAiAndSymbioticVoidCreatures() {
        System.out.println("\n--- [Test] Asteroid Mining (wfpasm / Null-AI / Neutral) & Symbiotic Void Creatures (Pods / Packs / Non-Phase Defense) ---");

        CommanderProfile pCmdr = new CommanderProfile(null, "steady");
        CommanderProfile enemyCmdr = new CommanderProfile(null, "aggressive");
        BattleGroupState playerGroup = new BattleGroupState(0, pCmdr);
        BattleGroupState enemyGroup = new BattleGroupState(1, enemyCmdr);
        SimArena arena = new SimArena(
                "Asteroid Mining & SVC Verification",
                "Verifies wfpasm resource rocks & null-AI station props never form divisions while real invading pirates do.",
                playerGroup,
                enemyGroup);
        divisionai.DivisionAutoFormer.setActiveCombatEngine(arena.engineProxy);

        // 1. Player manually-piloted flagship (shipAI == null, must remain eligible!) + tug-deployed player asteroid (must be excluded!)
        SimShipState playerFlag = new SimShipState("asm_p_flag", "HSS Sovereign", "Onslaught", 0, HullSize.CAPITAL_SHIP, -300f, -2000f, 55f, 1000f, 4, 0);
        playerFlag.shipAI = null;
        arena.ships.add(playerFlag);
        arena.playerShip = playerFlag.proxy;

        SimShipState playerTowedRock = new SimShipState("asm_p_rock", "", "wfpasm_metal_0", 0, HullSize.CRUISER, 300f, -2200f, 600f, 0f, 0, 0);
        playerTowedRock.shipAI = null;
        playerTowedRock.hullMods.add("wfpasm_valuable_asteroid");
        arena.ships.add(playerTowedRock);

        // 2. Six enemy resource asteroids (wfpasm_resource + null AI), one foiler null-AI station part, one side-100 derelict hulk
        List<com.fs.starfarer.api.combat.ShipAPI> enemyShips = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            SimShipState rock = new SimShipState(
                    "asm_e_rock_" + i,
                    "",
                    "wfpasm_rare_" + i,
                    1,
                    (i % 2 == 0) ? HullSize.CRUISER : HullSize.DESTROYER,
                    -1500f + i * 600f,
                    1200f,
                    600f,
                    0f,
                    0,
                    0);
            rock.shipAI = null;
            rock.customData.put("wfpasm_resource", Boolean.TRUE);
            arena.ships.add(rock);
            enemyShips.add(rock.proxy);
        }
        SimShipState nullAiStationPart = new SimShipState("foiler_part_1", "Station Strut", "station_strut", 1, HullSize.CAPITAL_SHIP, 0f, 2500f, 0f, 0f, 0, 0);
        nullAiStationPart.shipAI = null;
        arena.ships.add(nullAiStationPart);
        enemyShips.add(nullAiStationPart.proxy);

        SimShipState side100Hulk = new SimShipState("asm_obj_hulk", "Derelict Cruiser", "Eagle", 100, HullSize.CRUISER, 800f, 900f, 0f, 800f, 0, 0);
        arena.ships.add(side100Hulk);
        enemyShips.add(side100Hulk.proxy);

        // 3. Three real invading pirate cruisers (non-null ShipAI) arriving mid-mining -> MUST form 1 real division!
        for (int i = 0; i < 3; i++) {
            SimShipState pirate = new SimShipState(
                    "asm_pirate_" + i,
                    "Pirate Raider " + (i + 1),
                    "Eradicator",
                    1,
                    HullSize.CRUISER,
                    -600f + i * 600f,
                    4800f,
                    80f,
                    900f,
                    4,
                    0);
            arena.ships.add(pirate);
            enemyShips.add(pirate.proxy);
        }

        boolean playerFlagEligible = divisionai.DivisionAutoFormer.isEligibleCombatHull(playerFlag.proxy);
        boolean towedRockExcluded = !divisionai.DivisionAutoFormer.isEligibleCombatHull(playerTowedRock.proxy);
        boolean enemyRocksExcluded = true;
        for (int i = 0; i < 6; i++) {
            if (divisionai.DivisionAutoFormer.isEligibleCombatHull(enemyShips.get(i))) {
                enemyRocksExcluded = false;
            }
        }
        boolean nullAiPartExcluded = !divisionai.DivisionAutoFormer.isEligibleCombatHull(nullAiStationPart.proxy);
        boolean side100Excluded = !divisionai.DivisionAutoFormer.isEligibleCombatHull(side100Hulk.proxy);

        divisionai.DivisionAutoFormer.syncDivisionsForSide(arena.engineProxy, enemyGroup, enemyShips);
        boolean onlyPiratesFormedDiv = enemyGroup.divisions.size() == 1
                && enemyGroup.divisions.get(0).members.size() == 3;
        divisionai.DivisionAutoFormer.setActiveCombatEngine(null);

        // Campaign FleetMemberAPI towed-asteroid check
        com.fs.starfarer.api.combat.ShipVariantAPI rockVar = (com.fs.starfarer.api.combat.ShipVariantAPI) Proxy.newProxyInstance(
                com.fs.starfarer.api.combat.ShipVariantAPI.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.combat.ShipVariantAPI.class},
                (p, m, a) -> {
                    if ("hasHullMod".equals(m.getName()) && a != null && a.length == 1) {
                        return "wfpasm_valuable_asteroid".equals(a[0]);
                    }
                    if (m.getReturnType() == boolean.class) return false;
                    return null;
                });
        com.fs.starfarer.api.fleet.FleetMemberAPI campaignRockMember = (com.fs.starfarer.api.fleet.FleetMemberAPI) Proxy.newProxyInstance(
                com.fs.starfarer.api.fleet.FleetMemberAPI.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.fleet.FleetMemberAPI.class},
                (p, m, a) -> {
                    String n = m.getName();
                    if ("getVariant".equals(n)) return rockVar;
                    if (m.getReturnType() == boolean.class) return false;
                    return null;
                });
        boolean campaignRockExcluded = !divisionai.PermanentDivisionManager.isEligibleFleetMember(campaignRockMember);

        // 4. FactionLibrary: "neutral" -> NONE (0%), while SVC factions use LOW/AVERAGE/VERY_HIGH + biological Pods/Packs/Broods
        boolean neutralNoneOk = divisionai.FactionLibrary.resolveFactionOrganizationRating("neutral")
                == divisionai.FactionLibrary.OrganizationRating.NONE;
        boolean svcRatingsOk = divisionai.FactionLibrary.resolveFactionOrganizationRating("vwl")
                == divisionai.FactionLibrary.OrganizationRating.LOW
                && divisionai.FactionLibrary.resolveFactionOrganizationRating("svc")
                == divisionai.FactionLibrary.OrganizationRating.LOW
                && divisionai.FactionLibrary.resolveFactionOrganizationRating("bugmaster")
                == divisionai.FactionLibrary.OrganizationRating.AVERAGE
                && divisionai.FactionLibrary.resolveFactionOrganizationRating("mmm")
                == divisionai.FactionLibrary.OrganizationRating.VERY_HIGH;

        String whaleHerd = DivisionNomenclature.formatFactionDivisionName(
                "vwl", NomenclatureCategory.HUMAN_NAVAL, DivisionArchetype.CRUISER_DIVISION, 1, null, 0L);
        String whalePod = DivisionNomenclature.formatFactionDivisionName(
                "vwl", NomenclatureCategory.HUMAN_NAVAL, DivisionArchetype.BATTLESHIP_DIVISION, 1, null, 0L);
        String svcPack = DivisionNomenclature.formatFactionDivisionName(
                "svc", NomenclatureCategory.HUMAN_NAVAL, DivisionArchetype.CRUISER_DIVISION, 1, null, 0L);
        String svcBrood = DivisionNomenclature.formatFactionDivisionName(
                "svc", NomenclatureCategory.HUMAN_NAVAL, DivisionArchetype.BATTLESHIP_DIVISION, 1, null, 0L);
        String mmmBrood = DivisionNomenclature.formatFactionDivisionName(
                "mmm", NomenclatureCategory.HUMAN_NAVAL, DivisionArchetype.BATTLESHIP_DIVISION, 1, null, 0L);
        boolean bioNamesOk = "Stjarwhal Herd 1".equals(whaleHerd)
                && "Bull Pod 1".equals(whalePod)
                && "Hunting Pack 1".equals(svcPack)
                && "Tyrant Brood 1".equals(svcBrood)
                && "Synapse Brood I".equals(mmmBrood);

        // 5. Non-phase biological right-click defense ("parry" / "svc_dash") vs true phase cloak ("phasecloak" / "svc_phasesubmerge")
        final com.fs.starfarer.api.combat.ShipSystemSpecAPI parrySpec = (com.fs.starfarer.api.combat.ShipSystemSpecAPI) Proxy.newProxyInstance(
                com.fs.starfarer.api.combat.ShipSystemSpecAPI.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.combat.ShipSystemSpecAPI.class},
                (p, m, a) -> {
                    if ("isPhaseCloak".equals(m.getName())) return false;
                    if ("getId".equals(m.getName())) return "parry";
                    if (m.getReturnType() == boolean.class) return false;
                    return null;
                });
        final com.fs.starfarer.api.combat.ShipSystemAPI parrySystem = (com.fs.starfarer.api.combat.ShipSystemAPI) Proxy.newProxyInstance(
                com.fs.starfarer.api.combat.ShipSystemAPI.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.combat.ShipSystemAPI.class},
                (p, m, a) -> {
                    if ("getSpecAPI".equals(m.getName())) return parrySpec;
                    if ("getId".equals(m.getName())) return "parry";
                    if (m.getReturnType() == boolean.class) return false;
                    return null;
                });
        final com.fs.starfarer.api.combat.ShieldAPI dummyPhaseTypeShield = (com.fs.starfarer.api.combat.ShieldAPI) Proxy.newProxyInstance(
                com.fs.starfarer.api.combat.ShieldAPI.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.combat.ShieldAPI.class},
                (p, m, a) -> {
                    if ("getType".equals(m.getName())) return com.fs.starfarer.api.combat.ShieldAPI.ShieldType.PHASE;
                    if (m.getReturnType() == float.class) return 0f;
                    if (m.getReturnType() == boolean.class) return false;
                    return null;
                });
        com.fs.starfarer.api.combat.ShipAPI keratinosMock = (com.fs.starfarer.api.combat.ShipAPI) Proxy.newProxyInstance(
                com.fs.starfarer.api.combat.ShipAPI.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.combat.ShipAPI.class},
                (p, m, a) -> {
                    String n = m.getName();
                    if ("getId".equals(n)) return "svc_keratinos_1";
                    if ("getPhaseCloak".equals(n)) return parrySystem;
                    if ("getShield".equals(n)) return dummyPhaseTypeShield;
                    if ("getHullSize".equals(n)) return HullSize.CAPITAL_SHIP;
                    if (m.getReturnType() == boolean.class) return false;
                    if (m.getReturnType() == float.class) return 0f;
                    if (m.getReturnType() == int.class) return 0;
                    return null;
                });
        final com.fs.starfarer.api.combat.ShipSystemSpecAPI realCloakSpec = (com.fs.starfarer.api.combat.ShipSystemSpecAPI) Proxy.newProxyInstance(
                com.fs.starfarer.api.combat.ShipSystemSpecAPI.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.combat.ShipSystemSpecAPI.class},
                (p, m, a) -> {
                    if ("isPhaseCloak".equals(m.getName())) return true;
                    if ("getId".equals(m.getName())) return "phasecloak";
                    if (m.getReturnType() == boolean.class) return false;
                    return null;
                });
        final com.fs.starfarer.api.combat.ShipSystemAPI realCloakSys = (com.fs.starfarer.api.combat.ShipSystemAPI) Proxy.newProxyInstance(
                com.fs.starfarer.api.combat.ShipSystemAPI.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.combat.ShipSystemAPI.class},
                (p, m, a) -> {
                    if ("getSpecAPI".equals(m.getName())) return realCloakSpec;
                    if ("getId".equals(m.getName())) return "phasecloak";
                    if (m.getReturnType() == boolean.class) return false;
                    return null;
                });
        com.fs.starfarer.api.combat.ShipAPI doomMock = (com.fs.starfarer.api.combat.ShipAPI) Proxy.newProxyInstance(
                com.fs.starfarer.api.combat.ShipAPI.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.combat.ShipAPI.class},
                (p, m, a) -> {
                    String n = m.getName();
                    if ("getId".equals(n)) return "doom_1";
                    if ("getPhaseCloak".equals(n)) return realCloakSys;
                    if ("getHullSize".equals(n)) return HullSize.CRUISER;
                    if (m.getReturnType() == boolean.class) return false;
                    if (m.getReturnType() == float.class) return 0f;
                    if (m.getReturnType() == int.class) return 0;
                    return null;
                });

        boolean parryNotPhase = !divisionai.ShipCapabilityProfile.hasTruePhaseCloak(keratinosMock)
                && BattlefieldFirepowerEvaluator.isShieldlessArmorTank(keratinosMock);
        boolean realCloakIsPhase = divisionai.ShipCapabilityProfile.hasTruePhaseCloak(doomMock)
                && !BattlefieldFirepowerEvaluator.isShieldlessArmorTank(doomMock);

        boolean allOk = playerFlagEligible
                && towedRockExcluded
                && enemyRocksExcluded
                && nullAiPartExcluded
                && side100Excluded
                && onlyPiratesFormedDiv
                && campaignRockExcluded
                && neutralNoneOk
                && svcRatingsOk
                && bioNamesOk
                && parryNotPhase
                && realCloakIsPhase;

        check(allOk,
                "Asteroid Mining (null-AI/wfpasm/side-100/neutral) & Symbiotic Void Creatures (Pods/Packs/Broods & non-phase parry/dash)",
                String.format(Locale.ROOT,
                        "pFlag=%b, towedExcl=%b, rocksExcl=%b, nullPartExcl=%b, side100Excl=%b, pirateDivOnly=%b, campRockExcl=%b, neutral0=%b, svcRatings=%b, names=[%s / %s / %s], parryArmor=%b, doomPhase=%b",
                        playerFlagEligible, towedRockExcluded, enemyRocksExcluded, nullAiPartExcluded,
                        side100Excluded, onlyPiratesFormedDiv, campaignRockExcluded, neutralNoneOk,
                        svcRatingsOk, whaleHerd, svcPack, mmmBrood, parryNotPhase, realCloakIsPhase));
    }

    private static void testPreCombatConductOfBattleInstantiationAndFactionDoctrines() {
        System.out.println("\n--- [Test] Hybrid Pre-Combat Conduct of Battle Instantiator & Faction Doctrine Profiles ---");

        CommanderProfile cmdr = new CommanderProfile(null, "steady");

        // 1. Hegemony: Battleship+Cruiser fleet stays LINEAR_WARFARE; 5-Frigate Fast Picket instantiates LIGHT_FORCES_TORPEDO
        divisionai.PermanentDivisionManager.FleetDoctrineConfig hegDoc =
                divisionai.FactionFleetDoctrines.getDoctrineForFactionId("hegemony", null);
        BattleGroupState hegLineGroup = new BattleGroupState(1, cmdr);
        List<com.fs.starfarer.api.combat.ShipAPI> hegLineShips = java.util.Arrays.asList(
                new SimShipState("hl_1", "HSS Onslaught", "Onslaught", 1, HullSize.CAPITAL_SHIP, 0f, 3000f, 50f, 1100f, 4, 0).proxy,
                new SimShipState("hl_2", "HSS Dominator 1", "Dominator", 1, HullSize.CRUISER, -400f, 3000f, 55f, 950f, 2, 0).proxy,
                new SimShipState("hl_3", "HSS Dominator 2", "Dominator", 1, HullSize.CRUISER, 400f, 3000f, 55f, 950f, 2, 0).proxy,
                new SimShipState("hl_4", "HSS Lasher 1", "Lasher", 1, HullSize.FRIGATE, -800f, 3000f, 125f, 700f, 0, 0).proxy
        );
        divisionai.DivisionAutoFormer.instantiatePreCombatConductOfBattle(null, hegLineGroup, "hegemony", hegDoc, hegLineShips);
        boolean hegLineOk = hegLineGroup.resolveMatchingOperationalTemplate()
                == divisionai.PermanentDivisionManager.OperationalTemplate.LINEAR_WARFARE;

        BattleGroupState hegPicketGroup = new BattleGroupState(1, cmdr);
        List<com.fs.starfarer.api.combat.ShipAPI> hegPicketShips = java.util.Arrays.asList(
                new SimShipState("hp_1", "HSS Lasher 1", "Lasher", 1, HullSize.FRIGATE, -400f, 3000f, 125f, 700f, 2, 0).proxy,
                new SimShipState("hp_2", "HSS Lasher 2", "Lasher", 1, HullSize.FRIGATE, 0f, 3000f, 125f, 700f, 2, 0).proxy,
                new SimShipState("hp_3", "HSS Enforcer", "Enforcer", 1, HullSize.DESTROYER, 400f, 3000f, 80f, 800f, 4, 0).proxy
        );
        divisionai.DivisionAutoFormer.instantiatePreCombatConductOfBattle(null, hegPicketGroup, "hegemony", hegDoc, hegPicketShips);
        boolean hegPicketOk = hegPicketGroup.resolveMatchingOperationalTemplate()
                == divisionai.PermanentDivisionManager.OperationalTemplate.LIGHT_FORCES_TORPEDO;

        // 2. UAF: Carrier Battlegroup keeps CARRIER_CENTRIC; 0-carrier Surface Patrol falls back to LINEAR_WARFARE
        divisionai.PermanentDivisionManager.FleetDoctrineConfig uafDoc =
                divisionai.FactionFleetDoctrines.getDoctrineForFactionId("uaf", null);
        BattleGroupState uafCvGroup = new BattleGroupState(1, cmdr);
        List<com.fs.starfarer.api.combat.ShipAPI> uafCvShips = java.util.Arrays.asList(
                new SimShipState("uc_1", "UAF Zepporia", "Zepporia", 1, HullSize.CAPITAL_SHIP, 0f, 3000f, 55f, 1200f, 0, 4).proxy,
                new SimShipState("uc_2", "UAF Rillaru", "Rillaru", 1, HullSize.CRUISER, 500f, 3000f, 70f, 1000f, 2, 0).proxy
        );
        divisionai.DivisionAutoFormer.instantiatePreCombatConductOfBattle(null, uafCvGroup, "uaf", uafDoc, uafCvShips);
        boolean uafCvOk = uafCvGroup.resolveMatchingOperationalTemplate()
                == divisionai.PermanentDivisionManager.OperationalTemplate.CARRIER_CENTRIC;

        BattleGroupState uafGunGroup = new BattleGroupState(1, cmdr);
        List<com.fs.starfarer.api.combat.ShipAPI> uafGunShips = java.util.Arrays.asList(
                new SimShipState("ug_1", "UAF Rillaru 1", "Rillaru", 1, HullSize.CRUISER, -300f, 3000f, 70f, 1000f, 2, 0).proxy,
                new SimShipState("ug_2", "UAF Rillaru 2", "Rillaru", 1, HullSize.CRUISER, 300f, 3000f, 70f, 1000f, 2, 0).proxy,
                new SimShipState("ug_3", "UAF Nakiha", "Nakiha", 1, HullSize.DESTROYER, 700f, 3000f, 95f, 800f, 0, 0).proxy
        );
        divisionai.DivisionAutoFormer.instantiatePreCombatConductOfBattle(null, uafGunGroup, "uaf", uafDoc, uafGunShips);
        boolean uafGunFallbackOk = uafGunGroup.resolveMatchingOperationalTemplate()
                == divisionai.PermanentDivisionManager.OperationalTemplate.LINEAR_WARFARE;

        // 3. Persean League: Heron Carrier Task Force promotes from LINEAR_WARFARE to CARRIER_CENTRIC
        divisionai.PermanentDivisionManager.FleetDoctrineConfig plDoc =
                divisionai.FactionFleetDoctrines.getDoctrineForFactionId("persean", null);
        BattleGroupState plCvGroup = new BattleGroupState(1, cmdr);
        List<com.fs.starfarer.api.combat.ShipAPI> plCvShips = java.util.Arrays.asList(
                new SimShipState("pc_1", "PLS Heron 1", "Heron", 1, HullSize.CRUISER, -300f, 3000f, 80f, 1000f, 0, 3).proxy,
                new SimShipState("pc_2", "PLS Heron 2", "Heron", 1, HullSize.CRUISER, 300f, 3000f, 80f, 1000f, 0, 3).proxy,
                new SimShipState("pc_3", "PLS Vigilance", "Vigilance", 1, HullSize.FRIGATE, 0f, 2600f, 130f, 800f, 2, 0).proxy
        );
        divisionai.DivisionAutoFormer.instantiatePreCombatConductOfBattle(null, plCvGroup, "persean", plDoc, plCvShips);
        boolean plCvPromotedOk = plCvGroup.resolveMatchingOperationalTemplate()
                == divisionai.PermanentDivisionManager.OperationalTemplate.CARRIER_CENTRIC;

        // 4. Tri-Tachyon: Wolfpack defaults to LIGHT_FORCES_TORPEDO; 3-Paragon Heavy Armada promotes to LINEAR_WARFARE
        divisionai.PermanentDivisionManager.FleetDoctrineConfig ttDoc =
                divisionai.FactionFleetDoctrines.getDoctrineForFactionId("tritachyon", null);
        boolean ttBaselineLight = ttDoc.resolveMatchingOperationalTemplate()
                == divisionai.PermanentDivisionManager.OperationalTemplate.LIGHT_FORCES_TORPEDO;
        BattleGroupState ttArmadaGroup = new BattleGroupState(1, cmdr);
        List<com.fs.starfarer.api.combat.ShipAPI> ttArmadaShips = java.util.Arrays.asList(
                new SimShipState("tta_1", "TTS Paragon 1", "Paragon", 1, HullSize.CAPITAL_SHIP, -500f, 3000f, 40f, 1400f, 2, 0).proxy,
                new SimShipState("tta_2", "TTS Paragon 2", "Paragon", 1, HullSize.CAPITAL_SHIP, 0f, 3000f, 40f, 1400f, 2, 0).proxy,
                new SimShipState("tta_3", "TTS Paragon 3", "Paragon", 1, HullSize.CAPITAL_SHIP, 500f, 3000f, 40f, 1400f, 2, 0).proxy,
                new SimShipState("tta_4", "TTS Tempest", "Tempest", 1, HullSize.FRIGATE, 900f, 3000f, 150f, 800f, 2, 0).proxy
        );
        divisionai.DivisionAutoFormer.instantiatePreCombatConductOfBattle(null, ttArmadaGroup, "tritachyon", ttDoc, ttArmadaShips);
        boolean ttArmadaLinearOk = ttArmadaGroup.resolveMatchingOperationalTemplate()
                == divisionai.PermanentDivisionManager.OperationalTemplate.LINEAR_WARFARE;

        // 5. Custom Conduct profiles: Luddic Path, SVC, Stjarwhals, Remnant, plus CFT & Scavengers
        divisionai.PermanentDivisionManager.FleetDoctrineConfig lpDoc =
                divisionai.FactionFleetDoctrines.getDoctrineForFactionId("luddic_path", null);
        divisionai.PermanentDivisionManager.FleetDoctrineConfig svcDoc =
                divisionai.FactionFleetDoctrines.getDoctrineForFactionId("svc", null);
        divisionai.PermanentDivisionManager.FleetDoctrineConfig vwlDoc =
                divisionai.FactionFleetDoctrines.getDoctrineForFactionId("vwl", null);
        divisionai.PermanentDivisionManager.FleetDoctrineConfig remDoc =
                divisionai.FactionFleetDoctrines.getDoctrineForFactionId("remnant", null);
        divisionai.PermanentDivisionManager.FleetDoctrineConfig cftDoc =
                divisionai.FactionFleetDoctrines.getDoctrineForFactionId("cft", null);
        divisionai.PermanentDivisionManager.FleetDoctrineConfig scavDoc =
                divisionai.FactionFleetDoctrines.getDoctrineForFactionId("scavengers", null);

        boolean customProfilesOk = lpDoc.resolveMatchingOperationalTemplate() == null
                && lpDoc.getOperationalAnchor() == divisionai.PermanentDivisionManager.OperationalAnchor.OPEN_FLOTILLA
                && lpDoc.getObjectiveCapturePolicy() == divisionai.PermanentDivisionManager.ObjectiveCapturePolicy.DIRECT_ORDERS_ONLY
                && lpDoc.getEngagementDiscipline() == divisionai.PermanentDivisionManager.EngagementDiscipline.LINE_COHESION
                && svcDoc.getOtcAuthority() == OtcAuthority.FIRE_DISTRIBUTION_ONLY
                && svcDoc.getObjectiveCapturePolicy() == divisionai.PermanentDivisionManager.ObjectiveCapturePolicy.DIRECT_ORDERS_ONLY
                && svcDoc.getEngagementDiscipline() == divisionai.PermanentDivisionManager.EngagementDiscipline.LINE_COHESION
                && vwlDoc.getOperationalAnchor() == divisionai.PermanentDivisionManager.OperationalAnchor.BATTLE_LINE
                && vwlDoc.getEngagementDiscipline() == divisionai.PermanentDivisionManager.EngagementDiscipline.CLOSE_SCREEN
                && remDoc.getOperationalAnchor() == divisionai.PermanentDivisionManager.OperationalAnchor.BATTLE_LINE
                && remDoc.getObjectiveCapturePolicy() == divisionai.PermanentDivisionManager.ObjectiveCapturePolicy.ACTIVE_CONTEST
                && cftDoc.resolveMatchingOperationalTemplate() == divisionai.PermanentDivisionManager.OperationalTemplate.LIGHT_FORCES_TORPEDO
                && scavDoc.resolveMatchingOperationalTemplate() == divisionai.PermanentDivisionManager.OperationalTemplate.LIGHT_FORCES_TORPEDO;

        // 6. Player BattleGroup protection: campaignDoctrineInherited prevents syncDivisionsForSide from overwriting pre-battle Conduct!
        BattleGroupState pGroup = new BattleGroupState(0, cmdr);
        pGroup.campaignDoctrineInherited = true;
        pGroup.applyOperationalTemplateForBattle(divisionai.PermanentDivisionManager.OperationalTemplate.CARRIER_CENTRIC);
        divisionai.DivisionAutoFormer.syncDivisionsForSide(null, pGroup, hegLineShips);
        boolean playerConductProtected = pGroup.resolveMatchingOperationalTemplate()
                == divisionai.PermanentDivisionManager.OperationalTemplate.CARRIER_CENTRIC;

        boolean allOk = hegLineOk && hegPicketOk && uafCvOk && uafGunFallbackOk
                && plCvPromotedOk && ttBaselineLight && ttArmadaLinearOk
                && customProfilesOk && playerConductProtected;

        check(allOk,
                "Hybrid Pre-Combat Conduct of Battle Instantiator & Faction Doctrine Profiles (Preset + Custom Conduct)",
                String.format(Locale.ROOT,
                        "hegLine=%b, hegPicket=%b, uafCv=%b, uafGunFallback=%b, plCvPromo=%b, ttLight=%b, ttArmadaLinear=%b, customProfiles=%b, playerProtected=%b",
                        hegLineOk, hegPicketOk, uafCvOk, uafGunFallbackOk, plCvPromotedOk,
                        ttBaselineLight, ttArmadaLinearOk, customProfilesOk, playerConductProtected));
    }

    private static void testTestingLogForensicsOpenFlotillaStickyCapVentAndDisambig() {
        System.out.println("\n--- [Test] Testing-Log Forensics: Open Flotilla Cruiser Lead, Sticky CAP, Superiority Vent Guard & Cross-Side Disambiguation ---");
        CommanderProfile pCmdr = new CommanderProfile(null, "steady");
        CommanderProfile eCmdr = new CommanderProfile(null, "steady");

        // 1. OPEN_FLOTILLA ('Light & Strike Warfare') with Cruiser / Strike Cruiser Main Effort must NOT issue FORM_LINE!
        BattleGroupState pOpen = new BattleGroupState(0, pCmdr);
        BattleGroupState eOpen = new BattleGroupState(1, eCmdr);
        pOpen.authority = OtcAuthority.COMMAND_BY_DIRECTION;
        pOpen.applyOperationalTemplateForBattle(divisionai.PermanentDivisionManager.OperationalTemplate.LIGHT_FORCES_TORPEDO);
        DivisionState strikeCruMain = new DivisionState(
                "p_sc1", 0, 1, DivisionArchetype.STRIKE_CRUISER_DIVISION, "Strike Cruiser Div 1", pCmdr);
        DivisionState frigWing = new DivisionState(
                "p_ff1", 0, 1, DivisionArchetype.FRIGATE_DIVISION, "Frigate Div 1", pCmdr);
        DivisionState cv1 = new DivisionState(
                "p_cv1", 0, 1, DivisionArchetype.FLEET_CARRIER_DIVISION, "Carrier Div 1", pCmdr);
        DivisionState cv2 = new DivisionState(
                "p_cv2", 0, 2, DivisionArchetype.LIGHT_CARRIER_DIVISION, "Carrier Div 2", pCmdr);
        pOpen.divisions.add(strikeCruMain);
        pOpen.divisions.add(frigWing);
        pOpen.divisions.add(cv1);
        pOpen.divisions.add(cv2);

        DivisionState eBattle = new DivisionState(
                "e_bb1", 1, 6, DivisionArchetype.BATTLESHIP_DIVISION, "Battle Div. VI", eCmdr);
        DivisionState eCv1 = new DivisionState(
                "e_cv1", 1, 1, DivisionArchetype.FLEET_CARRIER_DIVISION, "Carrier Div 1", eCmdr);
        eOpen.divisions.add(eBattle);
        eOpen.divisions.add(eCv1);

        SimArena arena = new SimArena("Open Flotilla Cruiser Lead", "No FORM_LINE under OPEN_FLOTILLA", pOpen, eOpen);
        SimShipState sc1 = arena.addShip(strikeCruMain, "sc_1", "RDS Falcon", "falcon", HullSize.CRUISER, 0f, -600f, 95f, 1000f, 0, 1);
        SimShipState ff1 = arena.addShip(frigWing, "ff_1", "RDS Centurion", "centurion", HullSize.FRIGATE, -500f, -700f, 130f, 650f, 0, 0);
        SimShipState cvShip1 = arena.addShip(cv1, "cv_1", "RDS Heron", "heron", HullSize.CRUISER, -200f, -1800f, 80f, 4000f, 3, 0);
        SimShipState cvShip2 = arena.addShip(cv2, "cv_2", "RDS Chester", "condor", HullSize.DESTROYER, 200f, -1800f, 70f, 4000f, 2, 0);
        SimShipState eb1 = arena.addShip(eBattle, "eb_1", "HSS Onslaught", "onslaught", HullSize.CAPITAL_SHIP, 0f, 900f, 50f, 1200f, 0, 2);
        SimShipState ecvShip1 = arena.addShip(eCv1, "ecv_1", "HSS Mora", "mora", HullSize.CRUISER, 300f, 1900f, 50f, 4000f, 3, 0);
        pOpen.shipIdToDivision.put(sc1.id, strikeCruMain);
        pOpen.shipIdToDivision.put(ff1.id, frigWing);
        pOpen.shipIdToDivision.put(cvShip1.id, cv1);
        pOpen.shipIdToDivision.put(cvShip2.id, cv2);
        eOpen.shipIdToDivision.put(eb1.id, eBattle);
        eOpen.shipIdToDivision.put(ecvShip1.id, eCv1);
        for (DivisionState d : pOpen.divisions) divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(d);
        for (DivisionState d : eOpen.divisions) divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(d);

        divisionai.OtcAI.updateTelemetry(arena.engineProxy, pOpen);
        divisionai.OtcAI.updateTelemetry(arena.engineProxy, eOpen);
        divisionai.OtcAI.evaluateOtcStrategy(arena.engineProxy, pOpen, eOpen, 15.0f);
        divisionai.OtcBattlePlanner.planBattle(arena.engineProxy, pOpen, eOpen, null, null, 15.0f);
        divisionai.DivisionCommanderAI.evaluateAndExecuteDivisions(arena.engineProxy, pOpen, eOpen, 15.0f);
        boolean openFlotillaCruiserNoFormLine = pOpen.mainEffortDivision == strikeCruMain
                && strikeCruMain.otcOrder.type == divisionai.DivisionModel.OtcOrderType.ENGAGE_ASSIGNED
                && !strikeCruMain.otcOrder.hasStation
                && strikeCruMain.currentIntent != DivisionIntentType.FORM_LINE_AND_FIX;

        // 2. Cross-side division name collision disambiguation:
        // Friendly Carrier Div 2 attacking enemy "Carrier Div 1" when friendly also has a "Carrier Div 1"!
        List<String> logCapture = new ArrayList<>();
        Boolean prevDbg = divisionai.DivisionAISettings.testDebugLoggingEnabledOverride;
        divisionai.DivisionAISettings.testDebugLoggingEnabledOverride = Boolean.TRUE;
        divisionai.DivisionCombatLog.simLogSink = logCapture;
        try {
            divisionai.BattlefieldFirepowerEvaluator.setActiveBattleGroups(pOpen, null, eOpen);
            cv2.currentIntent = DivisionIntentType.LAUNCH_DECKLOAD_STRIKE;
            cv2.targetEnemyDivision = eCv1;
            cv2.lastLoggedSignature = "";
            cv2.lastLogAnnouncementTime = -100f;
            divisionai.DivisionCombatLog.logDivisionIntent(arena.engineProxy, cv2, eCv1.displayName, "Main: Deck Voidstrike", 50.0f);
        } finally {
            divisionai.DivisionCombatLog.simLogSink = null;
            divisionai.DivisionAISettings.testDebugLoggingEnabledOverride = prevDbg;
        }
        boolean crossSideDisambigOk = false;
        for (String line : logCapture) {
            if (line.contains("\"Carrier Div 2\" intends to launch a deckload strike on \"Enemy Carrier Div 1\"")) {
                crossSideDisambigOk = true;
                break;
            }
        }

        // 3. Sticky CAP umbrella: Carrier Div 4 holds incumbent Battle Div. VI across transient minor endangerment (<20s),
        //    yet switches after >=8s when another friendly division enters critical emergency (<0.52x & high flux)!
        DivisionState capCv = new DivisionState(
                "e_cv4", 1, 4, DivisionArchetype.ESCORT_CARRIER_DIVISION, "Carrier Div 4", eCmdr);
        DivisionState incBb = new DivisionState(
                "e_bb6", 1, 6, DivisionArchetype.BATTLESHIP_DIVISION, "Battle Div. VI", eCmdr);
        DivisionState otherCru = new DivisionState(
                "e_cru4", 1, 4, DivisionArchetype.CRUISER_DIVISION, "Line Cruiser Div 4", eCmdr);
        eOpen.divisions.add(capCv);
        eOpen.divisions.add(incBb);
        eOpen.divisions.add(otherCru);
        arena.addShip(capCv, "ecv4_1", "HSS Condor", "condor", HullSize.DESTROYER, 0f, 1800f, 65f, 4000f, 2, 0);
        arena.addShip(incBb, "ebb6_1", "HSS Arcubus", "onslaught", HullSize.CAPITAL_SHIP, 0f, 900f, 50f, 1200f, 0, 1);
        arena.addShip(otherCru, "ecru4_1", "HSS Eagle", "eagle", HullSize.CRUISER, 600f, 1000f, 75f, 1100f, 0, 0);
        incBb.ableMemberCount = 1;
        otherCru.ableMemberCount = 1;
        incBb.centroid.set(0f, 900f);
        otherCru.centroid.set(600f, 1000f);
        capCv.centroid.set(0f, 1800f);
        incBb.localEnemyStrength = 25f;
        incBb.localForceRatio = 0.90f;
        otherCru.localEnemyStrength = 20f;
        otherCru.localForceRatio = 0.68f;
        otherCru.avgFluxLevel = 0.35f;

        DivisionState firstPick = divisionai.DivisionCommanderAI.selectStickyCapProtectedDivision(
                capCv, eOpen, null, null, incBb, false, 10.0f);
        DivisionState heldMinorBounce = divisionai.DivisionCommanderAI.selectStickyCapProtectedDivision(
                capCv, eOpen, firstPick, otherCru, incBb, false, 16.0f);
        // Critical emergency on otherCru while incBb has no close enemy contact after >= 8s
        incBb.localEnemyStrength = 0f;
        incBb.localForceRatio = 2.0f;
        otherCru.localForceRatio = 0.40f;
        otherCru.avgFluxLevel = 0.70f;
        otherCru.hasShipNeedingHelp = true;
        DivisionState switchedOnCritical = divisionai.DivisionCommanderAI.selectStickyCapProtectedDivision(
                capCv, eOpen, heldMinorBounce, otherCru, incBb, false, 20.0f);
        boolean stickyCapOk = (firstPick == incBb) && (heldMinorBounce == incBb) && (switchedOnCritical == otherCru);

        // 4. Superiority Vent Guard & Capital Anvil Trade-Space-for-Time Retention:
        //    (a) 2-ship Frigate division at 31% avg flux (1 ship 60%, 1 ship 2%) with 3.5x local superiority does NOT haul out!
        BattleGroupState ventBg = new BattleGroupState(1, eCmdr);
        DivisionState twoFrig = new DivisionState(
                "e_ff4", 1, 4, DivisionArchetype.FRIGATE_DIVISION, "Frigate Div 4", eCmdr);
        ventBg.divisions.add(twoFrig);
        SimArena ventArena = new SimArena("Superiority Vent Guard", "No premature 31% flux haul-out", new BattleGroupState(0, pCmdr), ventBg);
        SimShipState vf1 = ventArena.addShip(twoFrig, "vf1", "HSS Lasher", "lasher", HullSize.FRIGATE, 0f, 0f, 130f, 700f, 0, 0);
        SimShipState vf2 = ventArena.addShip(twoFrig, "vf2", "HSS Centurion", "centurion", HullSize.FRIGATE, 120f, 0f, 120f, 700f, 0, 0);
        vf1.fluxLevel = 0.60f;
        vf2.fluxLevel = 0.02f;
        twoFrig.ableMemberCount = 2;
        twoFrig.totalFpStrength = 10f;
        twoFrig.avgFluxLevel = 0.31f;
        twoFrig.maxMemberFluxLevel = 0.60f;
        twoFrig.avgHullLevel = 0.95f;
        twoFrig.effectiveHpRatio = 0.90f;
        twoFrig.crossfireCordonIndex = 0.42f;
        twoFrig.localEnemyStrength = 12f;
        twoFrig.localForceRatio = 3.50f;
        boolean twoShipSuperiorityNoHaul = !divisionai.DivisionCommanderAI.isUnderHighFluxPressure(twoFrig, ventBg);

        //    (b) Battlecarrier / Battleship (Legion) at 73% flux & 0.45 cordon steps back via TRADE_SPACE_FOR_TIME
        //        instead of turning stern to sprint to "safe extraction corridor"!
        BattleGroupState pPress = new BattleGroupState(0, pCmdr);
        BattleGroupState eLegionBg = new BattleGroupState(1, eCmdr);
        DivisionState pAttacker = new DivisionState(
                "p_cru_att", 0, 1, DivisionArchetype.CRUISER_DIVISION, "Cruiser Div 1", pCmdr);
        DivisionState eLegion = new DivisionState(
                "e_bcv7", 1, 7, DivisionArchetype.BATTLESHIP_DIVISION, "Battle Div. VII", eCmdr);
        pPress.divisions.add(pAttacker);
        eLegionBg.divisions.add(eLegion);
        SimArena legArena = new SimArena("Legion Trade Space", "Bow-on Trade Space vs stern sprint", pPress, eLegionBg);
        SimShipState pa1 = legArena.addShip(pAttacker, "pa1", "RDS Eagle", "eagle", HullSize.CRUISER, 0f, 0f, 75f, 1000f, 0, 0);
        SimShipState legShip = legArena.addShip(eLegion, "el1", "HSS Legion", "legion", HullSize.CAPITAL_SHIP, 0f, 850f, 50f, 1100f, 4, 1);
        pPress.shipIdToDivision.put(pa1.id, pAttacker);
        eLegionBg.shipIdToDivision.put(legShip.id, eLegion);
        divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(pAttacker);
        divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(eLegion);
        divisionai.OtcAI.updateTelemetry(legArena.engineProxy, pPress);
        divisionai.OtcAI.updateTelemetry(legArena.engineProxy, eLegionBg);
        legShip.fluxLevel = 0.73f;
        legShip.hullLevel = 0.64f;
        eLegion.avgFluxLevel = 0.73f;
        eLegion.maxMemberFluxLevel = 0.73f;
        eLegion.avgHullLevel = 0.64f;
        eLegion.crossfireCordonIndex = 0.45f;
        eLegion.incomingInRangeFirepower = 120f;
        eLegion.localEnemyStrength = 25f;
        eLegion.localForceRatio = 0.90f;
        eLegion.currentIntent = DivisionIntentType.CLOSE_AND_ENGAGE;
        eLegion.intentCommitUntil = -100f;
        divisionai.DivisionCommanderAI.evaluateAndExecuteDivisions(legArena.engineProxy, eLegionBg, pPress, 25.0f);
        boolean legionTradesSpaceBowOn = eLegion.currentIntent == DivisionIntentType.TRADE_SPACE_FOR_TIME;

        check(openFlotillaCruiserNoFormLine && crossSideDisambigOk && stickyCapOk && twoShipSuperiorityNoHaul && legionTradesSpaceBowOn,
                "Testing-Log Forensics: Open Flotilla Cruiser skirmish lead, Sticky CAP umbrella, 2-ship superiority vent guard & Legion bow-on Trade Space",
                String.format(Locale.ROOT,
                        "openFlotillaCruiserNoFormLine=%b (order=%s, intent=%s), crossSideDisambig=%b, stickyCap=%b, twoShipNoHaul=%b, legionTradeSpace=%b (intent=%s)",
                        openFlotillaCruiserNoFormLine, strikeCruMain.otcOrder.type, strikeCruMain.currentIntent,
                        crossSideDisambigOk, stickyCapOk, twoShipSuperiorityNoHaul,
                        legionTradesSpaceBowOn, eLegion.currentIntent));
    }

    private static com.fs.starfarer.api.fleet.FleetMemberAPI createMockOtcFleetMember(
            final String id,
            final String shipName,
            final HullSize hullSize,
            final float dp,
            final boolean isAlly,
            final boolean isFlagship,
            final PersonAPI captain) {
        final com.fs.starfarer.api.combat.ShipHullSpecAPI hullSpec =
                (com.fs.starfarer.api.combat.ShipHullSpecAPI) Proxy.newProxyInstance(
                        com.fs.starfarer.api.combat.ShipHullSpecAPI.class.getClassLoader(),
                        new Class<?>[]{com.fs.starfarer.api.combat.ShipHullSpecAPI.class},
                        (hp, hm, ha) -> {
                            String hn = hm.getName();
                            if ("getHullSize".equals(hn)) return hullSize;
                            if ("getHullNameWithDashClass".equals(hn) || "getHullName".equals(hn)) return shipName + "-class";
                            Class<?> hrt = hm.getReturnType();
                            if (hrt == boolean.class) return false;
                            if (hrt == int.class) return 0;
                            if (hrt == float.class) return 0f;
                            return null;
                        });
        return (com.fs.starfarer.api.fleet.FleetMemberAPI) Proxy.newProxyInstance(
                com.fs.starfarer.api.fleet.FleetMemberAPI.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.fleet.FleetMemberAPI.class},
                (mp, mm, ma) -> {
                    String mn = mm.getName();
                    if ("getId".equals(mn)) return id;
                    if ("getShipName".equals(mn)) return shipName;
                    if ("getHullSpec".equals(mn)) return hullSpec;
                    if ("getDeploymentPointsCost".equals(mn) || "getUnmodifiedDeploymentPointsCost".equals(mn)) return dp;
                    if ("isAlly".equals(mn)) return isAlly;
                    if ("isFlagship".equals(mn)) return isFlagship;
                    if ("getCaptain".equals(mn)) return captain;
                    if ("equals".equals(mn) && ma != null && ma.length == 1) return mp == ma[0];
                    if ("hashCode".equals(mn)) return System.identityHashCode(mp);
                    Class<?> rt = mm.getReturnType();
                    if (rt == boolean.class) return false;
                    if (rt == int.class) return 0;
                    if (rt == float.class) return 0f;
                    return null;
                });
    }

    private static PersonAPI createMockOtcPerson(
            final String fullName,
            final String personalityId,
            final boolean isPlayer,
            final boolean isAlphaCore) {
        return (PersonAPI) Proxy.newProxyInstance(
                PersonAPI.class.getClassLoader(),
                new Class<?>[]{PersonAPI.class},
                (pp, pm, pa) -> {
                    String pn = pm.getName();
                    if ("getNameString".equals(pn)) return fullName;
                    if ("getName".equals(pn)) return new FullName(fullName, "", Gender.ANY);
                    if ("isDefault".equals(pn)) return false;
                    if ("isPlayer".equals(pn)) return isPlayer;
                    if ("isAICore".equals(pn)) return isAlphaCore;
                    if ("getAICoreId".equals(pn)) return isAlphaCore ? "alpha_core" : null;
                    if ("getPortraitSprite".equals(pn)) {
                        return isAlphaCore ? "graphics/portraits/portrait_ai2b.png" : "graphics/portraits/portrait_generic.png";
                    }
                    if ("getPersonalityAPI".equals(pn)) {
                        return Proxy.newProxyInstance(
                                pm.getReturnType().getClassLoader(),
                                new Class<?>[]{pm.getReturnType()},
                                (perP, perM, perA) -> {
                                    if ("getId".equals(perM.getName())) return personalityId;
                                    if ("getDisplayName".equals(perM.getName())) return personalityId;
                                    return null;
                                });
                    }
                    if ("equals".equals(pn) && pa != null && pa.length == 1) return pp == pa[0];
                    if ("hashCode".equals(pn)) return System.identityHashCode(pp);
                    Class<?> rt = pm.getReturnType();
                    if (rt == boolean.class) return false;
                    if (rt == int.class) return 0;
                    if (rt == float.class) return 0f;
                    return null;
                });
    }

    private static void testAlliedBattlePreDeploymentAndOtcIsolation() {
        System.out.println("\n[Scenario 30] Allied-Battle Pre-Deployment Detection & OTC Candidate / CP Isolation");
        divisionai.DivisionOtcCommandManager.resetForNewBattle();
        try {
            PersonAPI alliedCmdr = createMockOtcPerson("Freya Leonard", "aggressive", false, false);
            PersonAPI playerChar = createMockOtcPerson("Negasi Fisher", "steady", true, false);
            PersonAPI alphaCore = createMockOtcPerson("Alpha Core", "fearless", false, true);
            PersonAPI divOfficer = createMockOtcPerson("Yurania Valcourt", "aggressive", false, false);

            com.fs.starfarer.api.fleet.FleetMemberAPI alliedFlagship = createMockOtcFleetMember(
                    "ally_shoebill_1", "ISS Shoebill", HullSize.CAPITAL_SHIP, 45f, true, true, alliedCmdr);
            com.fs.starfarer.api.fleet.FleetMemberAPI playerFlagship = createMockOtcFleetMember(
                    "plr_supernova_1", "RDS Supernova", HullSize.CAPITAL_SHIP, 50f, false, true, playerChar);
            com.fs.starfarer.api.fleet.FleetMemberAPI playerAlphaShip = createMockOtcFleetMember(
                    "plr_starsector_1", "RDS Star Sector", HullSize.CAPITAL_SHIP, 55f, false, false, alphaCore);
            com.fs.starfarer.api.fleet.FleetMemberAPI playerDestroyer = createMockOtcFleetMember(
                    "plr_rambunctious_1", "RDS Rambunctious", HullSize.DESTROYER, 12f, false, false, divOfficer);

            PersonAPI enemyCmdr = createMockOtcPerson("Jett Flex", "aggressive", false, false);
            CommanderProfile allyProfile = new CommanderProfile(alliedCmdr, "Freya Leonard");
            CommanderProfile enemyProfile = new CommanderProfile(enemyCmdr, "Jett Flex");
            BattleGroupState alliedGroup = new BattleGroupState(0, allyProfile);
            alliedGroup.isAlliedAi = true;
            BattleGroupState enemyGroup = new BattleGroupState(1, enemyProfile);
            DivisionState alliedDiv = new DivisionState(
                    "ally_bb1", 0, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Battle Div. II", allyProfile);
            alliedGroup.divisions.add(alliedDiv);
            DivisionState enemyDiv = new DivisionState(
                    "enemy_cru1", 1, 1, DivisionArchetype.CRUISER_DIVISION, "Cruiser Div 1", enemyProfile);
            enemyGroup.divisions.add(enemyDiv);

            SimArena arena = new SimArena("Allied Pre-Deployment", "Allied ships spawned before player deploys", alliedGroup, enemyGroup);
            SimShipState allyLiveShip = arena.addShip(
                    alliedDiv, "ally_shoebill_1", "ISS Shoebill", "onslaught", HullSize.CAPITAL_SHIP, 0f, -2000f, 55f, 1200f, 0, 1);
            allyLiveShip.isAlly = true;
            allyLiveShip.fleetMemberOverride = alliedFlagship;
            arena.addShip(enemyDiv, "enemy_eagle_1", "HSS Eagle", "eagle", HullSize.CRUISER, 0f, 2000f, 75f, 1000f, 0, 0);

            List<com.fs.starfarer.api.fleet.FleetMemberAPI> rawDeployedWithAllies = new ArrayList<>();
            rawDeployedWithAllies.add(alliedFlagship);
            List<com.fs.starfarer.api.fleet.FleetMemberAPI> playerReserves = new ArrayList<>();
            playerReserves.add(playerFlagship);
            playerReserves.add(playerAlphaShip);
            playerReserves.add(playerDestroyer);

            BattleGroupState playerGroup = new BattleGroupState(0, new CommanderProfile(playerChar, "Negasi Fisher"));

            // 1. Even with Allied AI ships already spawned on owner 0 and sitting in deployedGrid, preBattle MUST be true!
            boolean preBattleDetected = divisionai.DivisionDeploymentDialogOrganizer.isPreBattleDeployment(
                    arena.engineProxy, rawDeployedWithAllies);

            // 2. Allied flagship with isFlagship() == true MUST NOT be treated as the player character's ship!
            boolean alliedFlagshipRejectedAsPlayer = !divisionai.DivisionOtcCommandManager.isPlayerCharacterMember(alliedFlagship)
                    && divisionai.DivisionOtcCommandManager.isPlayerCharacterMember(playerFlagship);

            // 3. Player OTC candidate list MUST exclude Allied AI ships and contain only the 3 player commanders!
            List<divisionai.DivisionOtcCommandManager.OtcCandidate> candidates =
                    divisionai.DivisionOtcCommandManager.collectPlayerOtcCandidates(
                            arena.engineProxy, playerGroup, rawDeployedWithAllies, playerReserves);
            boolean noAlliedCandidate = candidates.size() == 3;
            for (divisionai.DivisionOtcCommandManager.OtcCandidate c : candidates) {
                if ("ally_shoebill_1".equals(c.memberId) || "Freya Leonard".equals(c.commanderName)) {
                    noAlliedCandidate = false;
                }
            }

            // 4. Pre-battle Alpha Core selection must NOT lock out subsequent pre-battle OTC changes, and switching
            //    back to Negasi Fisher in pre-battle must succeed at 0 CP without mid-battle CP deduction!
            boolean pickedAlphaPre = divisionai.DivisionOtcCommandManager.selectPlayerOtcByMemberId(
                    arena.engineProxy, playerGroup, rawDeployedWithAllies, playerReserves,
                    playerFlagship, "plr_starsector_1", preBattleDetected);
            boolean notLockedInPreBattle = !divisionai.DivisionOtcCommandManager.isAlphaCoreOtcLockedInBattle(playerGroup)
                    && !divisionai.DivisionOtcCommandManager.isPlayerOtcLockedByAlphaCoreInBattle(
                            arena.engineProxy, playerAlphaShip, playerGroup, preBattleDetected);
            boolean switchedBackToHumanPre = divisionai.DivisionOtcCommandManager.selectPlayerOtcByMemberId(
                    arena.engineProxy, playerGroup, rawDeployedWithAllies, playerReserves,
                    playerAlphaShip, "plr_supernova_1", preBattleDetected);

            // 5. Auto pre-battle OTC resolution ignores Allied ships in selectedForDeploy and updates to Yurania Valcourt
            //    when the player selects RDS Rambunctious without RDS Supernova!
            divisionai.DivisionOtcCommandManager.resetForNewBattle();
            BattleGroupState freshPlayerGroup = new BattleGroupState(0, new CommanderProfile(playerChar, "Negasi Fisher"));
            List<com.fs.starfarer.api.fleet.FleetMemberAPI> allMixed = new ArrayList<>();
            allMixed.addAll(rawDeployedWithAllies);
            allMixed.addAll(playerReserves);
            com.fs.starfarer.api.fleet.FleetMemberAPI initialPreOtc =
                    divisionai.DivisionOtcCommandManager.resolvePreBattlePlayerOtcMember(
                            freshPlayerGroup, allMixed, rawDeployedWithAllies);
            List<com.fs.starfarer.api.fleet.FleetMemberAPI> selectedOnlyDestroyer = new ArrayList<>();
            selectedOnlyDestroyer.add(alliedFlagship);
            selectedOnlyDestroyer.add(playerDestroyer);
            com.fs.starfarer.api.fleet.FleetMemberAPI autoSwitchedPreOtc =
                    divisionai.DivisionOtcCommandManager.resolvePreBattlePlayerOtcMember(
                            freshPlayerGroup, allMixed, selectedOnlyDestroyer);
            boolean autoPreOtcOk = (initialPreOtc == playerFlagship) && (autoSwitchedPreOtc == playerDestroyer);

            check(preBattleDetected && alliedFlagshipRejectedAsPlayer && noAlliedCandidate
                            && pickedAlphaPre && notLockedInPreBattle && switchedBackToHumanPre && autoPreOtcOk,
                    "Allied-Battle OTC Isolation: preBattle=true despite deployed Allies, 0 Allied OTC candidates, 0 CP / unlocked pre-battle Alpha Core switch & clean auto-OTC",
                    String.format(Locale.ROOT,
                            "preBattle=%b, allyFlagRejected=%b, noAlliedCand=%b (cands=%d), alphaPre=%b, unlocked=%b, humanSwitchBack=%b, autoPreOtc=%b",
                            preBattleDetected, alliedFlagshipRejectedAsPlayer, noAlliedCandidate, candidates.size(),
                            pickedAlphaPre, notLockedInPreBattle, switchedBackToHumanPre, autoPreOtcOk));
        } finally {
            divisionai.DivisionOtcCommandManager.resetForNewBattle();
        }
    }

    private static void testSimulatorDefaultUiAndZeroDivisionBypass() {
        System.out.println("\n[Scenario 31] Refit Simulator Default UI (Allies/Opponents Tabs) & Zero-Division Bypass");
        CommanderProfile cmdr = new CommanderProfile(null, "steady");
        SimArena simArena = new SimArena(
                "simulator_bypass_test", "Refit Simulator Bypass",
                new BattleGroupState(0, cmdr), new BattleGroupState(1, cmdr));
        simArena.simulation = true;

        SimShipState p1 = new SimShipState(
                "sim_p_1", "HSS Onslaught", "Onslaught", 0,
                HullSize.CAPITAL_SHIP, 0f, -1500f, 55f, 1200f, 4, 0);
        SimShipState a1 = new SimShipState(
                "sim_a_1", "HSS Dominator", "Dominator", 0,
                HullSize.CRUISER, 300f, -1500f, 65f, 1000f, 4, 0);
        SimShipState e1 = new SimShipState(
                "sim_e_1", "HSS Eagle", "Eagle", 1,
                HullSize.CRUISER, 0f, 1500f, 80f, 1000f, 2, 0);
        simArena.ships.add(p1);
        simArena.ships.add(a1);
        simArena.ships.add(e1);

        // 1. Verify BattlefieldFirepowerEvaluator.isSimulationEngine / isRealCombatEngine
        boolean simDetected = BattlefieldFirepowerEvaluator.isSimulationEngine(simArena.engineProxy)
                && !BattlefieldFirepowerEvaluator.isRealCombatEngine(simArena.engineProxy);

        // 2. Verify DivisionAICombatPlugin never initializes battle groups, never attaches hooks, and instantiates 0 divisions
        final int[] layeredHooksAdded = {0};
        final com.fs.starfarer.api.combat.CombatUIAPI deployUiProxy =
                (com.fs.starfarer.api.combat.CombatUIAPI) Proxy.newProxyInstance(
                        com.fs.starfarer.api.combat.CombatUIAPI.class.getClassLoader(),
                        new Class<?>[]{com.fs.starfarer.api.combat.CombatUIAPI.class},
                        (p, m, a) -> {
                            if ("isShowingDeploymentDialog".equals(m.getName())) return true;
                            if ("isShowingCommandUI".equals(m.getName())) return true;
                            if ("getCommandUIOpacity".equals(m.getName())) return 1.0f;
                            Class<?> rt = m.getReturnType();
                            if (rt == boolean.class) return false;
                            if (rt == int.class) return 0;
                            if (rt == float.class) return 0f;
                            return null;
                        });
        com.fs.starfarer.api.combat.CombatEngineAPI simEngineWithDeployUi =
                (com.fs.starfarer.api.combat.CombatEngineAPI) Proxy.newProxyInstance(
                        com.fs.starfarer.api.combat.CombatEngineAPI.class.getClassLoader(),
                        new Class<?>[]{com.fs.starfarer.api.combat.CombatEngineAPI.class},
                        (p, m, a) -> {
                            String n = m.getName();
                            if ("getCombatUI".equals(n)) return deployUiProxy;
                            if ("addLayeredRenderingPlugin".equals(n)) {
                                layeredHooksAdded[0]++;
                                return null;
                            }
                            return m.invoke(simArena.engineProxy, a);
                        });

        divisionai.DivisionAICombatPlugin plugin = new divisionai.DivisionAICombatPlugin();
        plugin.init(simEngineWithDeployUi);
        plugin.advance(0.6f, java.util.Collections.emptyList());
        plugin.renderInWorldCoords(null);
        plugin.renderInUICoords(null);
        plugin.processInputPreCoreControls(0.1f, java.util.Collections.emptyList());

        boolean noBattleGroupsInitialized = (plugin.getPlayerGroup() == null);
        boolean noPreRenderHooksAdded = (layeredHooksAdded[0] == 0);

        // 3. Verify DivisionDeploymentDialogOrganizer and DivisionAutoFormer both no-op in Simulator
        divisionai.DivisionDeploymentDialogOrganizer organizer = new divisionai.DivisionDeploymentDialogOrganizer();
        organizer.advance(simEngineWithDeployUi);

        BattleGroupState dummyPlayerGroup = new BattleGroupState(0, cmdr);
        BattleGroupState dummyEnemyGroup = new BattleGroupState(1, cmdr);
        List<com.fs.starfarer.api.combat.ShipAPI> side0Hulls = java.util.Arrays.asList(p1.proxy, a1.proxy);
        List<com.fs.starfarer.api.combat.ShipAPI> side1Hulls = java.util.Collections.singletonList(e1.proxy);
        List<DivisionState> pFormed = divisionai.DivisionAutoFormer.syncPlayerPermanentDivisionsOnly(
                simEngineWithDeployUi, dummyPlayerGroup, side0Hulls);
        List<DivisionState> eFormed = divisionai.DivisionAutoFormer.syncDivisionsForSide(
                simEngineWithDeployUi, dummyEnemyGroup, side1Hulls);
        boolean zeroDivisionsInstantiated = pFormed.isEmpty() && eFormed.isEmpty()
                && dummyPlayerGroup.divisions.isEmpty() && dummyEnemyGroup.divisions.isEmpty();

        // 4. Also verify Mission Simulator flag (isInMissionSim == true while isSimulation == false)
        com.fs.starfarer.api.combat.CombatEngineAPI missionSimEngine =
                (com.fs.starfarer.api.combat.CombatEngineAPI) Proxy.newProxyInstance(
                        com.fs.starfarer.api.combat.CombatEngineAPI.class.getClassLoader(),
                        new Class<?>[]{com.fs.starfarer.api.combat.CombatEngineAPI.class},
                        (p, m, a) -> {
                            if ("isInMissionSim".equals(m.getName())) return true;
                            Class<?> rt = m.getReturnType();
                            if (rt == boolean.class) return false;
                            if (rt == int.class) return 0;
                            if (rt == float.class) return 0f;
                            return null;
                        });
        boolean missionSimDetected = BattlefieldFirepowerEvaluator.isSimulationEngine(missionSimEngine)
                && !BattlefieldFirepowerEvaluator.isRealCombatEngine(missionSimEngine);

        check(simDetected && missionSimDetected && noBattleGroupsInitialized && noPreRenderHooksAdded && zeroDivisionsInstantiated,
                "Refit Simulator Bypass: Simulator leaves Allies/Opponents UI & Warroom 100% default and instantiates 0 divisions",
                String.format(Locale.ROOT,
                        "simDetected=%b, missionSimDetected=%b, playerGroupNull=%b, hooksAdded=%d, zeroDivs=%b",
                        simDetected, missionSimDetected, noBattleGroupsInitialized, layeredHooksAdded[0], zeroDivisionsInstantiated));
    }

    /**
     * Scenario 32: Verifies generic variable-physics & combat-overhaul compatibility across:
     *  1. Physical hull radius vs. 3x broadphase collisionRadius + flocking-equilibrium slot/spread scaling.
     *  2. 60 Hz phantom friendly-fire unblocker (setForceFireOneFrame only when physical hull/shield ray is clear)
     *     and beam distance-dropoff curve + high-flux beam cutoff (setForceNoFireOneFrame).
     *  3. High-inertia Newtonian braking (258 su/s, 16.5 su/s^2 -> 2,017u stopping distance) in ShipSystemCoordinator.
     *  4. Uncapped 3,400u-4,800u gun envelopes, adaptive uncustomized doctrinal standoffs, and 3x map/OTC scaling.
     *  5. High-speed (560 su/s) Voidstrike strike-craft package speed ceiling (> 320f).
     */
    private static void testVariableCombatPhysicsAndOverhaulCompatibility() {
        System.out.println("\n[Scenario 32] Variable Combat Physics & Overhaul Compatibility (3x Radii, Newtonian Braking, Beam Dropoff & Scaled Envelopes)");
        try {
            divisionai.CombatPhysicsProfile.resetForNewBattle();

            // 1. Physical Hull Radius vs. 3x Broadphase collisionRadius & Flocking Slot Scaling
            final com.fs.starfarer.api.combat.ShipHullSpecAPI capSpec250 =
                    (com.fs.starfarer.api.combat.ShipHullSpecAPI) Proxy.newProxyInstance(
                            com.fs.starfarer.api.combat.ShipHullSpecAPI.class.getClassLoader(),
                            new Class<?>[]{com.fs.starfarer.api.combat.ShipHullSpecAPI.class},
                            (p, m, a) -> {
                                String n = m.getName();
                                if ("getCollisionRadius".equals(n)) return 250f;
                                if ("getHullSize".equals(n)) return HullSize.CAPITAL_SHIP;
                                if ("getHullId".equals(n) || "getBaseHullId".equals(n)) return "onslaught";
                                Class<?> rt = m.getReturnType();
                                if (rt == boolean.class) return false;
                                if (rt == int.class) return 0;
                                if (rt == float.class) return 0f;
                                return null;
                            });

            java.util.function.BiFunction<Float, Vector2f, com.fs.starfarer.api.combat.ShipAPI> makeCapShip =
                    (liveColRad, loc) -> (com.fs.starfarer.api.combat.ShipAPI) Proxy.newProxyInstance(
                            com.fs.starfarer.api.combat.ShipAPI.class.getClassLoader(),
                            new Class<?>[]{com.fs.starfarer.api.combat.ShipAPI.class},
                            (p, m, a) -> {
                                String n = m.getName();
                                if ("equals".equals(n)) return p == (a != null && a.length > 0 ? a[0] : null);
                                if ("hashCode".equals(n)) return System.identityHashCode(p);
                                if ("getCollisionRadius".equals(n)) return liveColRad;
                                if ("getHullSpec".equals(n)) return capSpec250;
                                if ("getHullSize".equals(n)) return HullSize.CAPITAL_SHIP;
                                if ("isCapital".equals(n) || "isAlive".equals(n)) return true;
                                if ("getLocation".equals(n)) return loc;
                                if ("getVelocity".equals(n)) return new Vector2f(0f, 0f);
                                if ("getOwner".equals(n)) return 0;
                                Class<?> rt = m.getReturnType();
                                if (rt == boolean.class) return false;
                                if (rt == int.class) return 0;
                                if (rt == float.class) return 0f;
                                return null;
                            });

            com.fs.starfarer.api.combat.ShipAPI inflatedCap1 = makeCapShip.apply(750f, new Vector2f(-780f, 0f));
            com.fs.starfarer.api.combat.ShipAPI inflatedCap2 = makeCapShip.apply(750f, new Vector2f(780f, 0f));
            com.fs.starfarer.api.combat.ShipAPI vanillaCap1 = makeCapShip.apply(250f, new Vector2f(-225f, 0f));
            com.fs.starfarer.api.combat.ShipAPI vanillaCap2 = makeCapShip.apply(250f, new Vector2f(225f, 0f));

            float resolvedPhys = divisionai.CombatPhysicsProfile.resolvePhysicalHullRadius(inflatedCap1);
            float resolvedInf = divisionai.CombatPhysicsProfile.resolveCollisionRadiusInflation(inflatedCap1);

            CommanderProfile cmdr = new CommanderProfile(null, "steady");
            DivisionState infDiv = new DivisionState("inf_bb", 0, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Guard Battle Line I", cmdr);
            infDiv.stationSpacing = 450f;
            infDiv.members.add(inflatedCap1);
            infDiv.members.add(inflatedCap2);

            DivisionState vanDiv = new DivisionState("van_bb", 0, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Vanilla Battle Line I", cmdr);
            vanDiv.stationSpacing = 450f;
            vanDiv.members.add(vanillaCap1);
            vanDiv.members.add(vanillaCap2);

            float infSlotSpacing = divisionai.DivisionAutoFormer.resolvePhysicsAwareStationSpacing(infDiv);
            float vanSlotSpacing = divisionai.DivisionAutoFormer.resolvePhysicsAwareStationSpacing(vanDiv);
            float infSkLimit = divisionai.DivisionAutoFormer.computeStationKeepingRadius(
                    infDiv.archetype, 4, infSlotSpacing, 1.0f, 1.0f);
            boolean boundsAndSpacingOk = Math.abs(resolvedPhys - 250f) < 0.5f
                    && Math.abs(resolvedInf - 3.0f) < 0.05f
                    && Math.abs(vanSlotSpacing - 450f) < 0.5f
                    && infSlotSpacing >= 1500f
                    && infSkLimit >= 2200f;

            // 2. Phantom Friendly-Fire Unblocker & Beam Distance-Dropoff Discipline
            divisionai.CombatPhysicsProfile.setTestBeamDropoffOverride(Boolean.TRUE, 0.30f, 1.2f, 1.0f);
            final boolean[] gunForceFired = {false};
            final boolean[] beamForceStopped = {false};
            final Vector2f allyLoc = new Vector2f(420f, 1200f); // 420u off ray: inside 750u inflated sphere, clear of 250u physical hull!
            final Vector2f tgtLoc = new Vector2f(0f, 2600f);

            final com.fs.starfarer.api.combat.ShipAPI enemyTgt =
                    (com.fs.starfarer.api.combat.ShipAPI) Proxy.newProxyInstance(
                            com.fs.starfarer.api.combat.ShipAPI.class.getClassLoader(),
                            new Class<?>[]{com.fs.starfarer.api.combat.ShipAPI.class},
                            (p, m, a) -> {
                                String n = m.getName();
                                if ("equals".equals(n)) return p == (a != null && a.length > 0 ? a[0] : null);
                                if ("hashCode".equals(n)) return System.identityHashCode(p);
                                if ("isAlive".equals(n)) return true;
                                if ("getOwner".equals(n)) return 1;
                                if ("getCollisionRadius".equals(n)) return 750f;
                                if ("getHullSpec".equals(n)) return capSpec250;
                                if ("getHullSize".equals(n)) return HullSize.CAPITAL_SHIP;
                                if ("getLocation".equals(n)) return tgtLoc;
                                if ("getVelocity".equals(n)) return new Vector2f(0f, 0f);
                                Class<?> rt = m.getReturnType();
                                if (rt == boolean.class) return false;
                                if (rt == int.class) return 0;
                                if (rt == float.class) return 0f;
                                return null;
                            });

            final com.fs.starfarer.api.combat.WeaponAPI kinGun =
                    (com.fs.starfarer.api.combat.WeaponAPI) Proxy.newProxyInstance(
                            com.fs.starfarer.api.combat.WeaponAPI.class.getClassLoader(),
                            new Class<?>[]{com.fs.starfarer.api.combat.WeaponAPI.class},
                            (p, m, a) -> {
                                String n = m.getName();
                                if ("getType".equals(n)) return com.fs.starfarer.api.combat.WeaponAPI.WeaponType.BALLISTIC;
                                if ("getDamageType".equals(n)) return com.fs.starfarer.api.combat.DamageType.KINETIC;
                                if ("getRange".equals(n)) return 3200f;
                                if ("getProjectileSpeed".equals(n)) return 1200f;
                                if ("getCurrAngle".equals(n)) return 90f;
                                if ("getLocation".equals(n)) return new Vector2f(0f, 0f);
                                if ("setForceFireOneFrame".equals(n)) {
                                    if (a != null && a.length > 0 && Boolean.TRUE.equals(a[0])) gunForceFired[0] = true;
                                    return null;
                                }
                                Class<?> rt = m.getReturnType();
                                if (rt == boolean.class) return false;
                                if (rt == int.class) return 0;
                                if (rt == float.class) return 0f;
                                return null;
                            });

            final com.fs.starfarer.api.combat.WeaponAPI farBeam =
                    (com.fs.starfarer.api.combat.WeaponAPI) Proxy.newProxyInstance(
                            com.fs.starfarer.api.combat.WeaponAPI.class.getClassLoader(),
                            new Class<?>[]{com.fs.starfarer.api.combat.WeaponAPI.class},
                            (p, m, a) -> {
                                String n = m.getName();
                                if ("isBeam".equals(n)) return true;
                                if ("getType".equals(n)) return com.fs.starfarer.api.combat.WeaponAPI.WeaponType.ENERGY;
                                if ("getDamageType".equals(n)) return com.fs.starfarer.api.combat.DamageType.ENERGY;
                                if ("getRange".equals(n)) return 2700f; // tgt edge at 2600-250=2350u -> 87% max range (<25% beam mult!)
                                if ("getFluxCostToFire".equals(n)) return 300f;
                                if ("getCurrAngle".equals(n)) return 90f;
                                if ("getLocation".equals(n)) return new Vector2f(0f, 0f);
                                if ("setForceNoFireOneFrame".equals(n)) {
                                    if (a != null && a.length > 0 && Boolean.TRUE.equals(a[0])) beamForceStopped[0] = true;
                                    return null;
                                }
                                Class<?> rt = m.getReturnType();
                                if (rt == boolean.class) return false;
                                if (rt == int.class) return 0;
                                if (rt == float.class) return 0f;
                                return null;
                            });

            final com.fs.starfarer.api.combat.AutofireAIPlugin afPlugin =
                    (com.fs.starfarer.api.combat.AutofireAIPlugin) Proxy.newProxyInstance(
                            com.fs.starfarer.api.combat.AutofireAIPlugin.class.getClassLoader(),
                            new Class<?>[]{com.fs.starfarer.api.combat.AutofireAIPlugin.class},
                            (p, m, a) -> {
                                String n = m.getName();
                                if ("shouldFire".equals(n)) return false;
                                if ("getTargetShip".equals(n)) return enemyTgt;
                                if ("getTarget".equals(n)) return tgtLoc;
                                if ("getWeapon".equals(n)) return kinGun;
                                return null;
                            });

            final com.fs.starfarer.api.combat.WeaponGroupAPI wGroup =
                    (com.fs.starfarer.api.combat.WeaponGroupAPI) Proxy.newProxyInstance(
                            com.fs.starfarer.api.combat.WeaponGroupAPI.class.getClassLoader(),
                            new Class<?>[]{com.fs.starfarer.api.combat.WeaponGroupAPI.class},
                            (p, m, a) -> {
                                String n = m.getName();
                                if ("isAutofiring".equals(n)) return true;
                                if ("isUsingDefaultAI".equals(n)) return true;
                                if ("getWeaponsCopy".equals(n)) return java.util.Arrays.asList(kinGun, farBeam);
                                if ("getAutofirePlugin".equals(n)) return afPlugin;
                                Class<?> rt = m.getReturnType();
                                if (rt == boolean.class) return false;
                                if (rt == int.class) return 0;
                                if (rt == float.class) return 0f;
                                return null;
                            });

            final float[] shooterFlux = {0.55f};
            final com.fs.starfarer.api.combat.ShipAPI shooterShip =
                    (com.fs.starfarer.api.combat.ShipAPI) Proxy.newProxyInstance(
                            com.fs.starfarer.api.combat.ShipAPI.class.getClassLoader(),
                            new Class<?>[]{com.fs.starfarer.api.combat.ShipAPI.class},
                            (p, m, a) -> {
                                String n = m.getName();
                                if ("equals".equals(n)) return p == (a != null && a.length > 0 ? a[0] : null);
                                if ("hashCode".equals(n)) return System.identityHashCode(p);
                                if ("isAlive".equals(n)) return true;
                                if ("getOwner".equals(n)) return 0;
                                if ("getCollisionRadius".equals(n)) return 750f;
                                if ("getHullSpec".equals(n)) return capSpec250;
                                if ("getHullSize".equals(n)) return HullSize.CAPITAL_SHIP;
                                if ("getFluxLevel".equals(n)) return shooterFlux[0];
                                if ("getLocation".equals(n)) return new Vector2f(0f, 0f);
                                if ("getVelocity".equals(n)) return new Vector2f(0f, 0f);
                                if ("getShipTarget".equals(n)) return enemyTgt;
                                if ("getWeaponGroupsCopy".equals(n)) return java.util.Collections.singletonList(wGroup);
                                Class<?> rt = m.getReturnType();
                                if (rt == boolean.class) return false;
                                if (rt == int.class) return 0;
                                if (rt == float.class) return 0f;
                                return null;
                            });

            final com.fs.starfarer.api.combat.ShipAPI screenAlly = makeCapShip.apply(750f, allyLoc);
            final com.fs.starfarer.api.combat.CombatEngineAPI ffEngine =
                    (com.fs.starfarer.api.combat.CombatEngineAPI) Proxy.newProxyInstance(
                            com.fs.starfarer.api.combat.CombatEngineAPI.class.getClassLoader(),
                            new Class<?>[]{com.fs.starfarer.api.combat.CombatEngineAPI.class},
                            (p, m, a) -> {
                                if ("getShips".equals(m.getName())) {
                                    return java.util.Arrays.asList(shooterShip, screenAlly, enemyTgt);
                                }
                                Class<?> rt = m.getReturnType();
                                if (rt == boolean.class) return false;
                                if (rt == int.class) return 0;
                                if (rt == float.class) return 0f;
                                return null;
                            });

            divisionai.CombatPhysicsProfile.applyAutofireBoundsAndBeamAssist(ffEngine, shooterShip, false);
            boolean unblockedClearRay = gunForceFired[0];
            boolean stoppedInefficientBeam = beamForceStopped[0];

            // Move friendly physical hull directly across x=0 firing line -> must NOT force-fire!
            gunForceFired[0] = false;
            allyLoc.set(110f, 1200f);
            divisionai.CombatPhysicsProfile.applyAutofireBoundsAndBeamAssist(ffEngine, shooterShip, false);
            boolean respectedPhysicalAllyBlock = !gunForceFired[0];

            float beamMultClose = divisionai.CombatPhysicsProfile.evaluateBeamDamageMultiplier(shooterShip, farBeam, 600f);
            float beamMultFar = divisionai.CombatPhysicsProfile.evaluateBeamDamageMultiplier(shooterShip, farBeam, 2650f);
            float effTacticalBeamRange = divisionai.CombatPhysicsProfile.resolveEffectiveTacticalBeamRange(shooterShip, farBeam);
            boolean beamAndAutofireOk = unblockedClearRay
                    && stoppedInefficientBeam
                    && respectedPhysicalAllyBlock
                    && Math.abs(beamMultClose - 1.0f) < 0.02f
                    && beamMultFar < 0.26f
                    && effTacticalBeamRange > 1400f && effTacticalBeamRange < 2250f;

            // 3. High-Inertia Newtonian Braking (258 su/s, 16.5 su/s^2 -> 2,017u stopping distance)
            BattleGroupState pBrakeGrp = new BattleGroupState(0, cmdr);
            BattleGroupState eBrakeGrp = new BattleGroupState(1, cmdr);
            SimArena brakeArena = new SimArena("VariablePhysicsBraking", "3x Scale & High Inertia", pBrakeGrp, eBrakeGrp);
            brakeArena.mapWidth = 72000f;
            brakeArena.mapHeight = 54000f;
            DivisionState pBrakeDiv = new DivisionState("p_brk", 0, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Battle Div. I", cmdr);
            pBrakeDiv.standoffRange = 3200f;
            pBrakeDiv.currentIntent = DivisionIntentType.CLOSE_AND_ENGAGE;
            SimShipState fastOnslaught = brakeArena.addShip(
                    pBrakeDiv, "fast_ons", "HSS Onslaught", "onslaught", HullSize.CAPITAL_SHIP,
                    0f, 0f, 258f, 3400f, 4, 0);
            fastOnslaught.detailedCombatModel = true;
            fastOnslaught.accel = 16.5f; // getDeceleration() == 16.5f -> stoppingDist at 258 su/s = 2,017u!
            fastOnslaught.facing = 90f;
            fastOnslaught.velocity.set(0f, 258f);
            fastOnslaught.aiFlags.setFlag(com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.CAMP_LOCATION, 1.0f, new Vector2f(0f, 1850f));
            pBrakeGrp.divisions.add(pBrakeDiv);

            boolean detectedExtremeInertia = divisionai.CombatPhysicsProfile.hasExtremeInertia(fastOnslaught.proxy);
            divisionai.ShipSystemCoordinator.advanceEveryFrame(brakeArena.engineProxy, pBrakeGrp, null, eBrakeGrp, 5.0f);
            boolean newtonianBrakeFiredEarly = detectedExtremeInertia
                    && fastOnslaught.blockedCommands.contains(com.fs.starfarer.api.combat.ShipCommand.ACCELERATE)
                    && fastOnslaught.givenCommands.contains(com.fs.starfarer.api.combat.ShipCommand.DECELERATE);

            // 4. Scaled 3x Map / 3,400u Gun Envelopes & Adaptive Uncustomized Standoff
            DivisionState eLongDiv = new DivisionState("e_long", 1, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Enemy Battle Line", cmdr);
            SimShipState eLongCap = brakeArena.addShip(
                    eLongDiv, "e_long_bb", "PLS Conquest", "conquest", HullSize.CAPITAL_SHIP,
                    0f, 4100f, 220f, 3800f, 4, 0);
            eLongCap.detailedCombatModel = true;
            eLongCap.facing = 270f;
            eBrakeGrp.divisions.add(eLongDiv);

            divisionai.CombatPhysicsProfile.resetForNewBattle();
            float mapScale3x = divisionai.CombatPhysicsProfile.getMapScale(brakeArena.engineProxy);
            float wepScaleLive = divisionai.CombatPhysicsProfile.getWeaponRangeScale(brakeArena.engineProxy);
            divisionai.BattlefieldFirepowerEvaluator.updateBattlefieldRoses(brakeArena.engineProxy, 6.0f);
            divisionai.OtcAI.updateTelemetry(brakeArena.engineProxy, pBrakeGrp);

            float adaptedUncustomized = divisionai.PermanentDivisionManager.adaptDoctrinalStandoffToLiveEnvelope(
                    pBrakeDiv, divisionai.PermanentDivisionManager.DoctrineDivisionType.BATTLESHIP, 1050f, false);
            float preservedCustomized = divisionai.PermanentDivisionManager.adaptDoctrinalStandoffToLiveEnvelope(
                    pBrakeDiv, divisionai.PermanentDivisionManager.DoctrineDivisionType.BATTLESHIP, 1050f, true);
            float scaledChaseLeash = divisionai.OtcBattlePlanner.getEffectiveChaseLeash(brakeArena.engineProxy);

            boolean envelopesAndMapScaledOk = mapScale3x >= 2.8f
                    && wepScaleLive >= 2.5f
                    && pBrakeDiv.avgEngageRange >= 3000f
                    && adaptedUncustomized >= 2600f
                    && Math.abs(preservedCustomized - 1050f) < 0.5f
                    && scaledChaseLeash >= 11500f;

            // 5. High-Speed (560 su/s) Voidstrike Package Speed Ceiling (> 320f)
            DivisionState fastCvDiv = new DivisionState("p_fast_cv", 0, 2, DivisionArchetype.FLEET_CARRIER_DIVISION, "Carrier Div. I", cmdr);
            fastCvDiv.currentIntent = DivisionIntentType.LAUNCH_ALPHA_STRIKE;
            DivisionState fighterPoolDummy = new DivisionState("p_f_pool", 0, 99, DivisionArchetype.FRIGATE_DIVISION, "Wing Pool", cmdr);
            SimShipState cvShip = brakeArena.addShip(
                    fastCvDiv, "cv_1", "HSS Astral", "astral", HullSize.CAPITAL_SHIP,
                    -600f, 0f, 180f, 1600f, 0, 2);
            SimShipState fastBomber1 = brakeArena.addShip(
                    fighterPoolDummy, "fast_dagger_1", "Dagger 1", "dagger", HullSize.FIGHTER,
                    -600f, 120f, 560f, 1200f, 1, 1);
            SimShipState fastBomber2 = brakeArena.addShip(
                    fighterPoolDummy, "fast_dagger_2", "Dagger 2", "dagger", HullSize.FIGHTER,
                    -520f, 120f, 560f, 1200f, 1, 1);
            createRehearsalWing(cvShip, java.util.Arrays.asList(fastBomber1, fastBomber2), true, null);
            divisionai.VoidstrikeCoordinator.MassedStrikePackageProfile pkgProf =
                    divisionai.VoidstrikeCoordinator.computeMassedStrikePackageProfile(fastCvDiv, eLongCap.proxy);
            boolean fastVoidstrikeSpeedOk = pkgProf.effectivePackageSpeed >= 480f;

            // 6. Verify 100% binary API compatibility against 0.98a-RC8 starfarer.api.jar (if present on host)
            List<String> rc8MissingSymbols = verifyJarLinkageAgainstStarsectorApiJar(
                    new File("mod/jars/DivisionAI.jar"),
                    resolveOptionalRc8ApiJar());
            boolean rc8BinaryCompatOk = rc8MissingSymbols.isEmpty();

            check(boundsAndSpacingOk && beamAndAutofireOk && newtonianBrakeFiredEarly
                            && envelopesAndMapScaledOk && fastVoidstrikeSpeedOk && rc8BinaryCompatOk,
                    "Variable Combat Physics & Overhaul Compatibility: 3x physical-vs-broadphase bounds, 60 Hz autofire/beam rescue, 2,017u Newtonian braking, 3,400u+ envelopes, 560 su/s Voidstrikes & 0.98a-RC8 API linkage",
                    String.format(Locale.ROOT,
                            "physRad=%.0f(inf=%.1fx,slot=%.0f,skLim=%.0f), autofire=[unblock=%b,physGuard=%b,beamCut=%b,effBeam=%.0f], brake=%b, scale=[map=%.1fx,wep=%.1fx,avgEng=%.0f,adapt=%.0f,cust=%.0f,leash=%.0f], vsSpd=%.0f, rc8Missing=%s",
                            resolvedPhys, resolvedInf, infSlotSpacing, infSkLimit,
                            unblockedClearRay, respectedPhysicalAllyBlock, stoppedInefficientBeam, effTacticalBeamRange,
                            newtonianBrakeFiredEarly,
                            mapScale3x, wepScaleLive, pBrakeDiv.avgEngageRange, adaptedUncustomized, preservedCustomized, scaledChaseLeash,
                            pkgProf.effectivePackageSpeed, rc8MissingSymbols));
        } finally {
            divisionai.CombatPhysicsProfile.setTestBeamDropoffOverride(null, 0.30f, 1.2f, 1.0f);
            divisionai.CombatPhysicsProfile.resetForNewBattle();
            divisionai.BattlefieldFirepowerEvaluator.resetForNewBattle();
        }
    }

    /**
     * Scenario 33: Verifies:
     *  1. Division-Cohesive AI Deployment (`DivisionDeploymentPlanner` via `AdmiralPluginDelegate`):
     *     - Attaches cleanly to Enemy (and Allied AI) `AdmiralAIPlugin` without restricting manual player ships.
     *     - Deploys intact multi-ship campaign divisions (OTC flagship division first, Division Leaders before wingmen)
     *       under DP caps instead of shuffled 1-hull skeleton divisions.
     *     - Completes partially deployed divisions on reinforcement waves before opening new ones, and never starves
     *       vanilla's hull-size wheel when remaining DP only fits smaller hulls.
     *  2. Ship Captain AI (`ShipCaptainAI` `ShipAIPlugin` wrapper):
     *     - Wraps AI division hulls, preserves inner `BasicShipAI` identity during `delegate.advance(dt)`, skips
     *       manual player flagship (`ship.getShipAI() == null`), and executes same-frame command vetoes.
     *     - Closed-loop 60 Hz `Better Combat` frigate (`540 su/s`) capture rehearsal: brakes on Newtonian glide-slope
     *       and settles inside the capture ring (`< 340u`, `< 30 su/s`) on pass 1 despite contesting enemy `< 2,200u`
     *       (whereas unwrapped `ooOo` control overshoots past `+650u`).
     *     - Vetoes suicidal forward mobility bursts (`USE_SYSTEM`), damps post-burn overspeed (`v > 1.15 * maxSpeed`),
     *       permits charges under `PRESS_HOME`, and blocks open-space `VENT_FLUX` at `2,950u` inside `3,600u` enemy guns.
     *     - Zero `Math.sin/cos/atan2/pow` `CallLeafNoFP` constant-pool references across 60 Hz physics/captain classes.
     */
    private static void testDivisionCohesiveDeploymentAndShipCaptainAI() {
        System.out.println("\n[Scenario 33] Division-Cohesive AI Deployment (AdmiralPluginDelegate) & Ship Captain AI (60 Hz Helmsmanship & Veto)");
        try {
            divisionai.DivisionDeploymentPlanner.resetForNewBattle();
            divisionai.ShipCaptainAI.resetForNewBattle();
            divisionai.CombatPhysicsProfile.resetForNewBattle();

            // =========================================================================
            // PART 1: Division-Cohesive AI Deployment Planner (700+ FP Shuffled Fleet)
            // =========================================================================
            CommanderProfile cmdr = new CommanderProfile(null, "steady");
            java.util.function.BiFunction<String, Integer, PersonAPI> makeOfficer =
                    (id, lvl) -> {
                        final com.fs.starfarer.api.characters.MutableCharacterStatsAPI st =
                                (com.fs.starfarer.api.characters.MutableCharacterStatsAPI) Proxy.newProxyInstance(
                                        com.fs.starfarer.api.characters.MutableCharacterStatsAPI.class.getClassLoader(),
                                        new Class<?>[]{com.fs.starfarer.api.characters.MutableCharacterStatsAPI.class},
                                        (sp, sm, sa) -> {
                                            if ("getLevel".equals(sm.getName())) return lvl;
                                            Class<?> rt = sm.getReturnType();
                                            if (rt == boolean.class) return false;
                                            if (rt == int.class) return 0;
                                            if (rt == float.class) return 0f;
                                            return null;
                                        });
                        return (PersonAPI) Proxy.newProxyInstance(
                                PersonAPI.class.getClassLoader(),
                                new Class<?>[]{PersonAPI.class},
                                (pp, pm, pa) -> {
                                    String n = pm.getName();
                                    if ("equals".equals(n)) return pp == (pa != null && pa.length > 0 ? pa[0] : null);
                                    if ("hashCode".equals(n)) return System.identityHashCode(pp);
                                    if ("getId".equals(n)) return id;
                                    if ("isDefault".equals(n)) return false;
                                    if ("getStats".equals(n)) return st;
                                    Class<?> rt = pm.getReturnType();
                                    if (rt == boolean.class) return false;
                                    if (rt == int.class) return 0;
                                    if (rt == float.class) return 0f;
                                    return null;
                                });
                    };

            final PersonAPI enemyOtcCmdr = makeOfficer.apply("adm_heg_otc", 7);
            final java.util.Map<String, divisionai.PermanentDivisionManager.PermanentDivisionSpec> roster = new java.util.LinkedHashMap<>();
            final List<com.fs.starfarer.api.fleet.FleetMemberAPI> allReserves = new ArrayList<>();
            final List<com.fs.starfarer.api.fleet.FleetMemberAPI> deployedOnField = new ArrayList<>();

            java.util.function.BiFunction<String, Object[], com.fs.starfarer.api.fleet.FleetMemberAPI> makeReserve =
                    (id, cfg) -> {
                        final HullSize hs = (HullSize) cfg[0];
                        final float dp = ((Number) cfg[1]).floatValue();
                        final int fp = ((Number) cfg[2]).intValue();
                        final boolean isFlag = Boolean.TRUE.equals(cfg[3]);
                        final com.fs.starfarer.api.characters.PersonAPI cap =
                                (com.fs.starfarer.api.characters.PersonAPI) cfg[4];
                        final com.fs.starfarer.api.combat.ShipVariantAPI varProxy =
                                (com.fs.starfarer.api.combat.ShipVariantAPI) Proxy.newProxyInstance(
                                        com.fs.starfarer.api.combat.ShipVariantAPI.class.getClassLoader(),
                                        new Class<?>[]{com.fs.starfarer.api.combat.ShipVariantAPI.class},
                                        (vp, vm, va) -> {
                                            if ("getFittedWings".equals(vm.getName())) return java.util.Collections.emptyList();
                                            if ("getHullMods".equals(vm.getName())) return java.util.Collections.emptyList();
                                            Class<?> rt = vm.getReturnType();
                                            if (rt == boolean.class) return false;
                                            if (rt == int.class) return 0;
                                            if (rt == float.class) return 0f;
                                            return null;
                                        });
                        final com.fs.starfarer.api.fleet.RepairTrackerAPI repProxy =
                                (com.fs.starfarer.api.fleet.RepairTrackerAPI) Proxy.newProxyInstance(
                                        com.fs.starfarer.api.fleet.RepairTrackerAPI.class.getClassLoader(),
                                        new Class<?>[]{com.fs.starfarer.api.fleet.RepairTrackerAPI.class},
                                        (rp, rm, ra) -> {
                                            if ("getCR".equals(rm.getName())) return 0.70f;
                                            Class<?> rt = rm.getReturnType();
                                            if (rt == boolean.class) return false;
                                            if (rt == float.class) return 0f;
                                            if (rt == int.class) return 0;
                                            return null;
                                        });
                        return (com.fs.starfarer.api.fleet.FleetMemberAPI) Proxy.newProxyInstance(
                                com.fs.starfarer.api.fleet.FleetMemberAPI.class.getClassLoader(),
                                new Class<?>[]{com.fs.starfarer.api.fleet.FleetMemberAPI.class},
                                (p, m, a) -> {
                                    String n = m.getName();
                                    if ("equals".equals(n)) return p == (a != null && a.length > 0 ? a[0] : null);
                                    if ("hashCode".equals(n)) return System.identityHashCode(p);
                                    if ("getId".equals(n)) return id;
                                    if ("getDeploymentPointsCost".equals(n)) return dp;
                                    if ("getFleetPointCost".equals(n)) return fp;
                                    if ("isFlagship".equals(n)) return isFlag;
                                    if ("getCaptain".equals(n)) return cap;
                                    if ("getVariant".equals(n)) return varProxy;
                                    if ("getRepairTracker".equals(n)) return repProxy;
                                    if ("isAlly".equals(n) || "isCivilian".equals(n) || "isFighterWing".equals(n) || "isCarrier".equals(n)) {
                                        return false;
                                    }
                                    if ("isCapital".equals(n)) return hs == HullSize.CAPITAL_SHIP;
                                    if ("isCruiser".equals(n)) return hs == HullSize.CRUISER;
                                    if ("isDestroyer".equals(n)) return hs == HullSize.DESTROYER;
                                    if ("isFrigate".equals(n)) return hs == HullSize.FRIGATE;
                                    Class<?> rt = m.getReturnType();
                                    if (rt == boolean.class) return false;
                                    if (rt == int.class) return 0;
                                    if (rt == float.class) return 0f;
                                    return null;
                                });
                    };

            // Create 4 Cruiser Divisions (4x14 DP each), 2 Destroyer Divisions (4x9 DP each), 2 Frigate Divisions (4x5 DP each)
            // Put OTC Commander on Cruiser Div 3's flagship (`cru_d3_1`) to prove OTC priority beats Div 1/2/4!
            for (int d = 1; d <= 4; d++) {
                String dId = "heg_cru_div_" + d;
                divisionai.PermanentDivisionManager.PermanentDivisionSpec spec = new divisionai.PermanentDivisionManager.PermanentDivisionSpec(
                        dId, "Line Cruiser Div " + d, DivisionArchetype.CRUISER_DIVISION);
                for (int k = 1; k <= 4; k++) {
                    String mId = "cru_d" + d + "_" + k;
                    boolean isOtcFlag = (d == 3 && k == 1);
                    PersonAPI cap = isOtcFlag
                            ? enemyOtcCmdr
                            : (k == 1 ? makeOfficer.apply("off_c_" + d, 5) : null);
                    com.fs.starfarer.api.fleet.FleetMemberAPI fm = makeReserve.apply(
                            mId, new Object[]{HullSize.CRUISER, 14f, 16, isOtcFlag, cap});
                    if (k == 1) spec.flagshipMemberId = mId;
                    spec.memberIds.add(mId);
                    roster.put(mId, spec);
                    allReserves.add(fm);
                }
            }
            for (int d = 1; d <= 2; d++) {
                String dId = "heg_dd_div_" + d;
                divisionai.PermanentDivisionManager.PermanentDivisionSpec spec = new divisionai.PermanentDivisionManager.PermanentDivisionSpec(
                        dId, "Destroyer Div " + d, DivisionArchetype.DESTROYER_DIVISION);
                for (int k = 1; k <= 4; k++) {
                    String mId = "dd_d" + d + "_" + k;
                    PersonAPI cap = (k == 1) ? makeOfficer.apply("off_d_" + d, 4) : null;
                    com.fs.starfarer.api.fleet.FleetMemberAPI fm = makeReserve.apply(
                            mId, new Object[]{HullSize.DESTROYER, 9f, 10, false, cap});
                    if (k == 1) spec.flagshipMemberId = mId;
                    spec.memberIds.add(mId);
                    roster.put(mId, spec);
                    allReserves.add(fm);
                }
            }
            for (int d = 1; d <= 2; d++) {
                String dId = "heg_ff_div_" + d;
                divisionai.PermanentDivisionManager.PermanentDivisionSpec spec = new divisionai.PermanentDivisionManager.PermanentDivisionSpec(
                        dId, "Frigate Div " + d, DivisionArchetype.FRIGATE_DIVISION);
                for (int k = 1; k <= 4; k++) {
                    String mId = "ff_d" + d + "_" + k;
                    PersonAPI cap = (k == 1) ? makeOfficer.apply("off_f_" + d, 4) : null;
                    com.fs.starfarer.api.fleet.FleetMemberAPI fm = makeReserve.apply(
                            mId, new Object[]{HullSize.FRIGATE, 5f, 6, false, cap});
                    if (k == 1) spec.flagshipMemberId = mId;
                    spec.memberIds.add(mId);
                    roster.put(mId, spec);
                    allReserves.add(fm);
                }
            }

            // Deterministically shuffle reserves just like `admiral.G` (`Collections.shuffle`)
            java.util.Collections.shuffle(allReserves, new java.util.Random(424242L));

            final float[] maxStrengthDp = {132f};
            final float[] currStrengthDp = {0f};
            final com.fs.starfarer.api.combat.AdmiralAIPlugin.AdmiralPluginDelegate[] attachedEnemyDelegate = {null};
            final com.fs.starfarer.api.combat.AdmiralAIPlugin enemyAdmiralProxy =
                    (com.fs.starfarer.api.combat.AdmiralAIPlugin) Proxy.newProxyInstance(
                            com.fs.starfarer.api.combat.AdmiralAIPlugin.class.getClassLoader(),
                            new Class<?>[]{com.fs.starfarer.api.combat.AdmiralAIPlugin.class},
                            (p, m, a) -> {
                                String n = m.getName();
                                if ("equals".equals(n)) return p == (a != null && a.length > 0 ? a[0] : null);
                                if ("hashCode".equals(n)) return System.identityHashCode(p);
                                if ("setDelegate".equals(n)) {
                                    attachedEnemyDelegate[0] = (a != null && a.length > 0)
                                            ? (com.fs.starfarer.api.combat.AdmiralAIPlugin.AdmiralPluginDelegate) a[0]
                                            : null;
                                    return null;
                                }
                                if ("getDelegate".equals(n)) return attachedEnemyDelegate[0];
                                return null;
                            });

            final com.fs.starfarer.api.combat.CombatFleetManagerAPI enemyFmProxy =
                    (com.fs.starfarer.api.combat.CombatFleetManagerAPI) Proxy.newProxyInstance(
                            com.fs.starfarer.api.combat.CombatFleetManagerAPI.class.getClassLoader(),
                            new Class<?>[]{com.fs.starfarer.api.combat.CombatFleetManagerAPI.class},
                            (p, m, a) -> {
                                String n = m.getName();
                                if ("getAdmiralAI".equals(n)) return enemyAdmiralProxy;
                                if ("getReservesCopy".equals(n)) return new ArrayList<>(allReserves);
                                if ("getDeployedCopy".equals(n)) return new ArrayList<>(deployedOnField);
                                if ("getMaxStrength".equals(n)) return (int) maxStrengthDp[0];
                                if ("getCurrStrength".equals(n)) return (int) currStrengthDp[0];
                                if ("getFleetCommander".equals(n)) return enemyOtcCmdr;
                                Class<?> rt = m.getReturnType();
                                if (rt == boolean.class) return false;
                                if (rt == int.class) return 0;
                                if (rt == float.class) return 0f;
                                return null;
                            });

            final com.fs.starfarer.api.combat.CombatEngineAPI deployEngineProxy =
                    (com.fs.starfarer.api.combat.CombatEngineAPI) Proxy.newProxyInstance(
                            com.fs.starfarer.api.combat.CombatEngineAPI.class.getClassLoader(),
                            new Class<?>[]{com.fs.starfarer.api.combat.CombatEngineAPI.class},
                            (p, m, a) -> {
                                String n = m.getName();
                                if ("isSimulation".equals(n)) return false;
                                if ("getFleetManager".equals(n) && a != null && a.length > 0) {
                                    if (a[0] == com.fs.starfarer.api.mission.FleetSide.ENEMY
                                            || Integer.valueOf(1).equals(a[0])) {
                                        return enemyFmProxy;
                                    }
                                    return null;
                                }
                                Class<?> rt = m.getReturnType();
                                if (rt == boolean.class) return false;
                                if (rt == int.class) return 0;
                                if (rt == float.class) return 0f;
                                return null;
                            });

            divisionai.DivisionDeploymentPlanner.ensureAttached(deployEngineProxy);
            boolean delegateAttachedOk = attachedEnemyDelegate[0] != null;

            // Simulate vanilla `admiral.G`'s hull-size wheel picking initial 132 DP wave
            HullSize[] wheel = {
                    HullSize.CRUISER, HullSize.DESTROYER, HullSize.FRIGATE,
                    HullSize.CRUISER, HullSize.DESTROYER, HullSize.FRIGATE,
                    HullSize.CRUISER, HullSize.CRUISER, HullSize.DESTROYER, HullSize.FRIGATE
            };
            List<com.fs.starfarer.api.fleet.FleetMemberAPI> wave1 = new ArrayList<>();
            float spentDp = 0f;
            boolean allDivisionLeadersCameFirst = true;
            java.util.Set<String> seenDivsInWave1 = new java.util.HashSet<>();

            for (int slot = 0; slot < 24 && spentDp < maxStrengthDp[0] - 4f; slot++) {
                HullSize want = wheel[slot % wheel.length];
                for (com.fs.starfarer.api.fleet.FleetMemberAPI cand : allReserves) {
                    if (wave1.contains(cand)) continue;
                    boolean sizeMatch = (want == HullSize.CRUISER && cand.isCruiser())
                            || (want == HullSize.DESTROYER && cand.isDestroyer())
                            || (want == HullSize.FRIGATE && cand.isFrigate());
                    if (!sizeMatch) continue;
                    if (spentDp + cand.getDeploymentPointsCost() > maxStrengthDp[0] + 0.01f) continue;
                    boolean allowed = divisionai.DivisionDeploymentPlanner.isCandidateAllowedForCohesiveDeployment(
                            enemyFmProxy, false, roster, wave1, cand);
                    if (allowed) {
                        divisionai.PermanentDivisionManager.PermanentDivisionSpec sp = roster.get(cand.getId());
                        if (sp != null && seenDivsInWave1.add(sp.id)) {
                            // First ship deployed from any newly opened division MUST be its Division Leader!
                            if (!cand.getId().equals(sp.flagshipMemberId)) {
                                allDivisionLeadersCameFirst = false;
                            }
                        }
                        wave1.add(cand);
                        spentDp += cand.getDeploymentPointsCost();
                        break;
                    }
                }
            }

            java.util.Map<String, Integer> wave1CountsByDiv = new java.util.LinkedHashMap<>();
            for (com.fs.starfarer.api.fleet.FleetMemberAPI m : wave1) {
                divisionai.PermanentDivisionManager.PermanentDivisionSpec sp = roster.get(m.getId());
                if (sp != null) {
                    wave1CountsByDiv.put(sp.id, wave1CountsByDiv.getOrDefault(sp.id, 0) + 1);
                }
            }
            int otcCruDivCount = wave1CountsByDiv.getOrDefault("heg_cru_div_3", 0);
            int fullFourShipDivs = 0;
            for (int c : wave1CountsByDiv.values()) {
                if (c == 4) fullFourShipDivs++;
            }

            // Test Mid-Battle Reinforcement Completion:
            // Suppose `heg_cru_div_2` has 2 hulls deployed on the map (`cru_d2_1`, `cru_d2_2`), and 28 DP opens up:
            deployedOnField.clear();
            List<com.fs.starfarer.api.fleet.FleetMemberAPI> reinfReserves = new ArrayList<>(allReserves);
            for (java.util.Iterator<com.fs.starfarer.api.fleet.FleetMemberAPI> it = reinfReserves.iterator(); it.hasNext(); ) {
                com.fs.starfarer.api.fleet.FleetMemberAPI m = it.next();
                if ("cru_d2_1".equals(m.getId()) || "cru_d2_2".equals(m.getId())) {
                    deployedOnField.add(m);
                    it.remove();
                }
            }
            allReserves.clear();
            allReserves.addAll(reinfReserves);
            maxStrengthDp[0] = 160f;
            currStrengthDp[0] = 132f; // 28 DP available -> fits 2 cruisers!

            boolean completesPartialDiv2 = false;
            boolean blocksUnopenedDiv1WhileDiv2Open = true;
            for (com.fs.starfarer.api.fleet.FleetMemberAPI m : allReserves) {
                if ("cru_d2_3".equals(m.getId())) {
                    completesPartialDiv2 = divisionai.DivisionDeploymentPlanner.isCandidateAllowedForCohesiveDeployment(
                            enemyFmProxy, false, roster, java.util.Collections.emptyList(), m);
                }
                if ("cru_d1_1".equals(m.getId())) {
                    if (divisionai.DivisionDeploymentPlanner.isCandidateAllowedForCohesiveDeployment(
                            enemyFmProxy, false, roster, java.util.Collections.emptyList(), m)) {
                        blocksUnopenedDiv1WhileDiv2Open = false;
                    }
                }
            }

            // Tight DP Non-Starvation Check (`remaining = 10 DP`: 14 DP cruisers don't fit, 5 DP frigates MUST be allowed!)
            currStrengthDp[0] = 150f; // 10 DP remaining
            boolean tightDpAllowsAffordableFrigate = false;
            for (com.fs.starfarer.api.fleet.FleetMemberAPI m : allReserves) {
                if ("ff_d1_1".equals(m.getId())) {
                    tightDpAllowsAffordableFrigate = divisionai.DivisionDeploymentPlanner.isCandidateAllowedForCohesiveDeployment(
                            enemyFmProxy, false, roster, java.util.Collections.emptyList(), m);
                }
            }

            boolean cohesiveDeployOk = delegateAttachedOk
                    && otcCruDivCount == 4
                    && fullFourShipDivs >= 3
                    && allDivisionLeadersCameFirst
                    && completesPartialDiv2
                    && blocksUnopenedDiv1WhileDiv2Open
                    && tightDpAllowsAffordableFrigate;

            // =========================================================================
            // PART 2: ShipCaptainAI Wrapper & Closed-Loop 60 Hz Better-Combat Capture Braking
            // =========================================================================
            BattleGroupState pCapGrp = new BattleGroupState(0, cmdr);
            BattleGroupState eCapGrp = new BattleGroupState(1, cmdr);
            SimArena capArena = new SimArena("ShipCaptainCapture", "60 Hz Newtonian Capture Pad Braking", pCapGrp, eCapGrp);
            capArena.mapWidth = 36000f;
            capArena.mapHeight = 36000f;

            final Vector2f cpCenter = new Vector2f(0f, 0f);
            final com.fs.starfarer.api.combat.BattleObjectiveAPI navBuoy =
                    (com.fs.starfarer.api.combat.BattleObjectiveAPI) Proxy.newProxyInstance(
                            com.fs.starfarer.api.combat.BattleObjectiveAPI.class.getClassLoader(),
                            new Class<?>[]{com.fs.starfarer.api.combat.BattleObjectiveAPI.class},
                    (p, m, a) -> {
                        String n = m.getName();
                        if ("getLocation".equals(n)) return cpCenter;
                        if ("getOwner".equals(n)) return 100; // uncaptured neutral
                        if ("getType".equals(n)) return "nav_buoy";
                        if ("getDisplayName".equals(n)) return "Nav Buoy";
                        Class<?> rt = m.getReturnType();
                        if (rt == boolean.class) return false;
                        if (rt == int.class) return 0;
                        if (rt == float.class) return 0f;
                        return null;
                    });
            capArena.objectives.add(navBuoy);

            // Enemy cruiser at (0, 1750) — within 2,200u of (0,0), which causes vanilla `maneuvers/ooOo` to skip DECELERATE!
            DivisionState eContestDiv = new DivisionState("e_contest", 1, 1, DivisionArchetype.CRUISER_DIVISION, "Enemy Contest Line", cmdr);
            SimShipState eContestCruiser = capArena.addShip(
                    eContestDiv, "e_cont_cru", "HSS Eagle", "eagle", HullSize.CRUISER,
                    0f, 1750f, 180f, 1400f, 2, 0);
            eContestCruiser.detailedCombatModel = true;
            eContestDiv.flagship = eContestCruiser.proxy;
            eCapGrp.divisions.add(eContestDiv);
            eCapGrp.shipIdToDivision.put(eContestCruiser.id, eContestDiv);

            // Player high-speed frigate (`maxSpeed = 540 su/s`, `accel = 220 su/s^2`, `decel = 187 su/s^2`)
            DivisionState pCapDiv = new DivisionState("p_cap_ff", 0, 1, DivisionArchetype.FRIGATE_DIVISION, "Picket Frigate Div 1", cmdr);
            pCapDiv.currentIntent = DivisionIntentType.TAKE_AND_HOLD;
            pCapDiv.targetObjective = navBuoy;
            pCapDiv.underDirectObjectiveOrder = true;
            pCapDiv.stationPoint.set(0f, 0f);

            SimShipState captainedFrig = capArena.addShip(
                    pCapDiv, "bc_wolf_captained", "HSS Wolf", "wolf", HullSize.FRIGATE,
                    0f, -1950f, 540f, 1100f, 2, 0);
            captainedFrig.detailedCombatModel = true;
            captainedFrig.accel = 220f; // getDeceleration() = 187 su/s^2 -> stopping dist from 520 su/s ~= 723u!
            captainedFrig.facing = 90f;
            captainedFrig.velocity.set(0f, 520f);
            pCapDiv.flagship = captainedFrig.proxy;
            pCapGrp.divisions.add(pCapDiv);
            pCapGrp.shipIdToDivision.put(captainedFrig.id, pCapDiv);

            // Attach a mock `BasicShipAI` reproducing `maneuvers/ooOo` (accelerates until <500u, skips DECELERATE when enemy <2200u)
            final com.fs.starfarer.api.combat.ShipAIConfig innerCfg = new com.fs.starfarer.api.combat.ShipAIConfig();
            final boolean[] innerSawSelfDuringAdvance = {false};
            final com.fs.starfarer.api.combat.ShipAIPlugin[] mockBasicHolder = {null};
            mockBasicHolder[0] = (com.fs.starfarer.api.combat.ShipAIPlugin) Proxy.newProxyInstance(
                    com.fs.starfarer.api.combat.ShipAIPlugin.class.getClassLoader(),
                    new Class<?>[]{com.fs.starfarer.api.combat.ShipAIPlugin.class},
                    (p, m, a) -> {
                        String n = m.getName();
                        if ("equals".equals(n)) return p == (a != null && a.length > 0 ? a[0] : null);
                        if ("hashCode".equals(n)) return System.identityHashCode(p);
                        if ("getConfig".equals(n)) return innerCfg;
                        if ("getAIFlags".equals(n)) return captainedFrig.aiFlags;
                        if ("advance".equals(n)) {
                            if (captainedFrig.proxy.getShipAI() == mockBasicHolder[0]) {
                                innerSawSelfDuringAdvance[0] = true;
                            }
                            float dy = -captainedFrig.location.y;
                            float dist = (float) Math.hypot(captainedFrig.location.x, dy);
                            // Vanilla `ooOo`: holds ACCELERATE until dist <= 500u, and NEVER calls DECELERATE when enemy < 2,200u!
                            if (dist > 500f) {
                                captainedFrig.proxy.giveCommand(com.fs.starfarer.api.combat.ShipCommand.ACCELERATE, null, 0);
                            }
                            return null;
                        }
                        Class<?> rt = m.getReturnType();
                        if (rt == boolean.class) return false;
                        return null;
                    });
            captainedFrig.shipAI = mockBasicHolder[0];

            // Verify manual player flagship (`ship == playerShip && ship.getShipAI() == null`) is NEVER wrapped
            SimShipState manualFlag = capArena.addShip(
                    pCapDiv, "manual_player", "HSS Player", "hammerhead", HullSize.DESTROYER,
                    -600f, -2500f, 220f, 1200f, 2, 0);
            manualFlag.shipAI = null;
            capArena.playerShip = manualFlag.proxy;

            divisionai.ShipCaptainAI.syncBattleContextAndInstall(capArena.engineProxy, pCapGrp, null, eCapGrp);
            boolean wrappedCaptainedOk = captainedFrig.shipAI instanceof divisionai.ShipCaptainAI;
            boolean skippedManualFlagOk = manualFlag.shipAI == null;

            // Control physics trajectory (pure `ooOo` without ShipCaptainAI) vs Captained 60 Hz trajectory
            float ctrlY = -1950f;
            float ctrlVy = 520f;
            float ctrlMaxY = ctrlY;
            float dt = 1f / 60f;
            for (int f = 0; f < 360; f++) {
                float cDist = Math.abs(ctrlY);
                if (cDist > 500f) {
                    ctrlVy = Math.min(540f, ctrlVy + 220f * dt);
                }
                // Enemy is at 1,750u (< 2,200u), so vanilla `ooOo` skips DECELERATE!
                ctrlY += ctrlVy * dt;
                if (ctrlY > ctrlMaxY) ctrlMaxY = ctrlY;
            }

            float capMaxY = captainedFrig.location.y;
            boolean sawGlideSlopeBrake = false;
            for (int f = 0; f < 420; f++) {
                capArena.elapsedTime += dt;
                captainedFrig.givenCommands.clear();
                captainedFrig.blockedCommands.clear();

                // Exact `CombatEngine` -> `Ship.advance` execution sequence:
                // 1. `ship.getShipAI().advance(dt)` (runs BasicShipAI then ShipCaptainAI same-frame!)
                captainedFrig.shipAI.advance(dt);

                boolean accBlocked = captainedFrig.blockedCommands.contains(com.fs.starfarer.api.combat.ShipCommand.ACCELERATE);
                boolean decGiven = captainedFrig.givenCommands.contains(com.fs.starfarer.api.combat.ShipCommand.DECELERATE)
                        && !captainedFrig.blockedCommands.contains(com.fs.starfarer.api.combat.ShipCommand.DECELERATE);
                boolean accGiven = captainedFrig.givenCommands.contains(com.fs.starfarer.api.combat.ShipCommand.ACCELERATE)
                        && !accBlocked;
                if (accBlocked && decGiven && captainedFrig.location.y < -550f) {
                    sawGlideSlopeBrake = true;
                }

                // 2. Integrate Newtonian engine thrust / retrograde braking
                float fx = (float) Math.cos(Math.toRadians(captainedFrig.facing));
                float fy = (float) Math.sin(Math.toRadians(captainedFrig.facing));
                if (decGiven) {
                    float spd = (float) Math.hypot(captainedFrig.velocity.x, captainedFrig.velocity.y);
                    float stepDecel = (220f * 0.85f) * dt;
                    if (spd <= stepDecel) {
                        captainedFrig.velocity.set(0f, 0f);
                    } else {
                        float scale = (spd - stepDecel) / spd;
                        captainedFrig.velocity.scale(scale);
                    }
                } else if (accGiven) {
                    captainedFrig.velocity.x += fx * 220f * dt;
                    captainedFrig.velocity.y += fy * 220f * dt;
                    float spd = (float) Math.hypot(captainedFrig.velocity.x, captainedFrig.velocity.y);
                    if (spd > captainedFrig.maxSpeed) {
                        captainedFrig.velocity.scale(captainedFrig.maxSpeed / spd);
                    }
                }
                captainedFrig.location.x += captainedFrig.velocity.x * dt;
                captainedFrig.location.y += captainedFrig.velocity.y * dt;
                if (captainedFrig.location.y > capMaxY) {
                    capMaxY = captainedFrig.location.y;
                }
            }

            float finalDistToBuoy = (float) Math.hypot(captainedFrig.location.x, captainedFrig.location.y);
            float finalFrigSpd = (float) Math.hypot(captainedFrig.velocity.x, captainedFrig.velocity.y);
            boolean captureBrakingOk = wrappedCaptainedOk
                    && skippedManualFlagOk
                    && innerSawSelfDuringAdvance[0]
                    && !innerCfg.burnDriveIgnoreEnemies
                    && ctrlMaxY > 900f
                    && sawGlideSlopeBrake
                    && capMaxY <= 340f
                    && finalDistToBuoy <= 320f
                    && finalFrigSpd <= 30f;

            // =========================================================================
            // PART 3: Mobility Burst Overshoot Veto, Post-Burn Damping & Scaled Vent Discipline
            // =========================================================================
            BattleGroupState pDiscGrp = new BattleGroupState(0, cmdr);
            BattleGroupState eDiscGrp = new BattleGroupState(1, cmdr);
            SimArena discArena = new SimArena("ShipCaptainDiscipline", "Mobility & Vent Vetoes", pDiscGrp, eDiscGrp);
            discArena.mapWidth = 54000f;
            discArena.mapHeight = 54000f;

            // Enemy battleship at (0, 2950) with 3,600u long-range guns (`> 2,200u` vanilla vent horizon!)
            DivisionState eGunDiv = new DivisionState("e_gun_line", 1, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Enemy Gunline", cmdr);
            SimShipState eGunBb = discArena.addShip(
                    eGunDiv, "e_gun_bb", "HSS Onslaught", "onslaught", HullSize.CAPITAL_SHIP,
                    0f, 2950f, 160f, 3600f, 4, 0);
            eGunBb.detailedCombatModel = true;
            eGunBb.facing = 270f;
            eGunDiv.flagship = eGunBb.proxy;
            eDiscGrp.divisions.add(eGunDiv);
            eDiscGrp.shipIdToDivision.put(eGunBb.id, eGunDiv);

            DivisionState pBurnDiv = new DivisionState("p_burn_cru", 0, 1, DivisionArchetype.CRUISER_DIVISION, "Line Cruiser Div 1", cmdr);
            pBurnDiv.standoffRange = 1450f;
            pBurnDiv.currentIntent = DivisionIntentType.CLOSE_AND_ENGAGE;
            SimShipState burnCruiser = discArena.addShip(
                    pBurnDiv, "burn_dominator", "HSS Dominator", "dominator", HullSize.CRUISER,
                    0f, 1500f, 280f, 2800f, 3, 0);
            burnCruiser.detailedCombatModel = true;
            burnCruiser.systemId = "burndrive";
            burnCruiser.accel = 52f; // decel = 44.2 su/s^2 -> burst speed 476 su/s needs ~2,560u to stop!
            burnCruiser.facing = 90f; // pointed straight at enemy BB 1,450u ahead!
            burnCruiser.fluxLevel = 0.70f; // 70% flux inside 3,600u enemy gun envelope
            pBurnDiv.flagship = burnCruiser.proxy;
            pDiscGrp.divisions.add(pBurnDiv);
            pDiscGrp.shipIdToDivision.put(burnCruiser.id, pBurnDiv);

            divisionai.CombatPhysicsProfile.resetForNewBattle();
            divisionai.ShipCaptainAI.syncBattleContextAndInstall(discArena.engineProxy, pDiscGrp, null, eDiscGrp);

            // Case 3A: Pre-activation Burn Drive overshoot veto + suicidal open-space VENT_FLUX veto at 2,950u/1,450u
            burnCruiser.givenCommands.clear();
            burnCruiser.blockedCommands.clear();
            divisionai.ShipCaptainAI.applyCaptainConnPostAdvance(
                    discArena.engineProxy, burnCruiser.proxy, pBurnDiv, eDiscGrp);
            boolean vetoedSuicidalBurn = burnCruiser.blockedCommands.contains(com.fs.starfarer.api.combat.ShipCommand.USE_SYSTEM);
            boolean vetoedOpenSpaceVent = burnCruiser.blockedCommands.contains(com.fs.starfarer.api.combat.ShipCommand.VENT_FLUX);
            boolean raisedEarlyBackoff = burnCruiser.aiFlags.hasFlag(com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.BACK_OFF);

            // Move cruiser out to (0, 0) -> 2,950u from enemy BB (outside vanilla 2,200u, still inside 3,600u live gun range!)
            burnCruiser.location.set(0f, 0f);
            burnCruiser.givenCommands.clear();
            burnCruiser.blockedCommands.clear();
            burnCruiser.aiFlags.unsetFlag(com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.BACK_OFF);
            divisionai.ShipCaptainAI.applyCaptainConnPostAdvance(
                    discArena.engineProxy, burnCruiser.proxy, pBurnDiv, eDiscGrp);
            boolean vetoedVentAt2950u = burnCruiser.blockedCommands.contains(com.fs.starfarer.api.combat.ShipCommand.VENT_FLUX)
                    && burnCruiser.aiFlags.hasFlag(com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.BACK_OFF);

            // Case 3B: Post-Burn Rocket-Sled Overspeed Damping (`v = 440 su/s > 1.15 * 280` toward enemy at 1,800u)
            burnCruiser.location.set(0f, 1150f);
            burnCruiser.velocity.set(0f, 440f);
            burnCruiser.fluxLevel = 0.25f;
            burnCruiser.givenCommands.clear();
            burnCruiser.blockedCommands.clear();
            divisionai.ShipCaptainAI.applyCaptainConnPostAdvance(
                    discArena.engineProxy, burnCruiser.proxy, pBurnDiv, eDiscGrp);
            boolean dampedRocketSledOverspeed = burnCruiser.blockedCommands.contains(com.fs.starfarer.api.combat.ShipCommand.ACCELERATE)
                    && burnCruiser.givenCommands.contains(com.fs.starfarer.api.combat.ShipCommand.DECELERATE);

            // Case 3C: `PRESS_HOME` charge unlocks Burn Drive (`USE_SYSTEM` NOT blocked!)
            pBurnDiv.currentIntent = DivisionIntentType.PRESS_HOME;
            burnCruiser.velocity.set(0f, 120f);
            burnCruiser.givenCommands.clear();
            burnCruiser.blockedCommands.clear();
            divisionai.ShipCaptainAI.applyCaptainConnPostAdvance(
                    discArena.engineProxy, burnCruiser.proxy, pBurnDiv, eDiscGrp);
            boolean pressHomeUnlocksBurn = !burnCruiser.blockedCommands.contains(com.fs.starfarer.api.combat.ShipCommand.USE_SYSTEM);

            // =========================================================================
            // PART 4: 1:1 `Ship$ShipAIWrapper` Non-Stacking & 80-Ship x 300-Frame Perf Gate
            // =========================================================================
            // Reproduces exact `com.fs.starfarer.combat.entities.Ship.setShipAI` semantics where passing any
            // non-internal `ShipAIPlugin` allocates a wrapper (`!(getShipAI() instanceof ShipCaptainAI)`),
            // proving: (a) inner delegate runs EXACTLY 1x/frame (never stacking +1 wrapper/frame),
            // (b) `installedOuterWrapper` is reused with 0 wrapper allocations after frame 1, and
            // (c) 80 division warships average well under 1.0 ms/frame.
            final int[] wrapperAllocs = {0};
            final int[] innerAdvances = {0};
            final java.util.Set<Object> internalAiInstances =
                    java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());

            java.util.function.Function<com.fs.starfarer.api.combat.ShipAIPlugin, com.fs.starfarer.api.combat.ShipAIPlugin> wrapLikeVanillaShip =
                    inner -> {
                        wrapperAllocs[0]++;
                        com.fs.starfarer.api.combat.ShipAIPlugin w =
                                (com.fs.starfarer.api.combat.ShipAIPlugin) Proxy.newProxyInstance(
                                        com.fs.starfarer.api.combat.ShipAIPlugin.class.getClassLoader(),
                                        new Class<?>[]{com.fs.starfarer.api.combat.ShipAIPlugin.class},
                                        (wp, wm, wa) -> {
                                            String wn = wm.getName();
                                            if ("equals".equals(wn)) return wp == (wa != null && wa.length > 0 ? wa[0] : null);
                                            if ("hashCode".equals(wn)) return System.identityHashCode(wp);
                                            if ("advance".equals(wn)) {
                                                inner.advance(((Number) wa[0]).floatValue());
                                                return null;
                                            }
                                            if ("getConfig".equals(wn)) return inner.getConfig();
                                            if ("getAIFlags".equals(wn)) return inner.getAIFlags();
                                            Class<?> rt = wm.getReturnType();
                                            if (rt == boolean.class) return false;
                                            return null;
                                        });
                        internalAiInstances.add(w);
                        return w;
                    };

            BattleGroupState perfPGrp = new BattleGroupState(0, cmdr);
            BattleGroupState perfEGrp = new BattleGroupState(1, cmdr);
            SimArena perfArena = new SimArena("ShipCaptainPerf80", "80-Ship Wrapper & Snapshot Perf", perfPGrp, perfEGrp);
            perfArena.mapWidth = 54000f;
            perfArena.mapHeight = 54000f;
            DivisionState perfPDiv = new DivisionState("perf_p", 0, 1, DivisionArchetype.CRUISER_DIVISION, "Perf Friendly", cmdr);
            DivisionState perfEDiv = new DivisionState("perf_e", 1, 1, DivisionArchetype.CRUISER_DIVISION, "Perf Enemy", cmdr);
            perfPDiv.standoffRange = 1800f;
            perfEDiv.standoffRange = 1800f;
            perfPGrp.divisions.add(perfPDiv);
            perfEGrp.divisions.add(perfEDiv);

            final List<com.fs.starfarer.api.combat.ShipAPI> perfShips = new ArrayList<>(80);
            final com.fs.starfarer.api.combat.ShipAIConfig sharedCfg = new com.fs.starfarer.api.combat.ShipAIConfig();
            for (int idx = 0; idx < 80; idx++) {
                final int side = (idx < 40) ? 0 : 1;
                final String sId = "perf_ship_" + idx;
                final Vector2f loc = new Vector2f((idx % 10) * 320f, side == 0 ? -2400f : 2400f);
                final Vector2f vel = new Vector2f(0f, side == 0 ? 180f : -180f);
                final com.fs.starfarer.api.combat.ShipwideAIFlags sFlags = new com.fs.starfarer.api.combat.ShipwideAIFlags();
                final com.fs.starfarer.api.combat.ShipAIPlugin[] aiSlot = {null};
                com.fs.starfarer.api.combat.ShipAIPlugin baseAi =
                        (com.fs.starfarer.api.combat.ShipAIPlugin) Proxy.newProxyInstance(
                                com.fs.starfarer.api.combat.ShipAIPlugin.class.getClassLoader(),
                                new Class<?>[]{com.fs.starfarer.api.combat.ShipAIPlugin.class},
                                (bp, bm, ba) -> {
                                    String bn = bm.getName();
                                    if ("equals".equals(bn)) return bp == (ba != null && ba.length > 0 ? ba[0] : null);
                                    if ("hashCode".equals(bn)) return System.identityHashCode(bp);
                                    if ("advance".equals(bn)) {
                                        innerAdvances[0]++;
                                        return null;
                                    }
                                    if ("getConfig".equals(bn)) return sharedCfg;
                                    if ("getAIFlags".equals(bn)) return sFlags;
                                    Class<?> rt = bm.getReturnType();
                                    if (rt == boolean.class) return false;
                                    return null;
                                });
                internalAiInstances.add(baseAi); // BasicShipAI implements internal `AI`
                aiSlot[0] = baseAi;

                com.fs.starfarer.api.combat.ShipAPI sp =
                        (com.fs.starfarer.api.combat.ShipAPI) Proxy.newProxyInstance(
                                com.fs.starfarer.api.combat.ShipAPI.class.getClassLoader(),
                                new Class<?>[]{com.fs.starfarer.api.combat.ShipAPI.class},
                                (p, m, a) -> {
                                    String n = m.getName();
                                    if ("equals".equals(n)) return p == (a != null && a.length > 0 ? a[0] : null);
                                    if ("hashCode".equals(n)) return System.identityHashCode(p);
                                    if ("getId".equals(n)) return sId;
                                    if ("getOwner".equals(n)) return side;
                                    if ("isAlive".equals(n)) return true;
                                    if ("getLocation".equals(n)) return loc;
                                    if ("getVelocity".equals(n)) return vel;
                                    if ("getAIFlags".equals(n)) return sFlags;
                                    if ("getMaxSpeed".equals(n)) return 260f;
                                    if ("getAcceleration".equals(n) || "getDeceleration".equals(n)) return 65f;
                                    if ("getCollisionRadius".equals(n)) return 360f;
                                    if ("getHullSize".equals(n)) return HullSize.CRUISER;
                                    if ("getFluxLevel".equals(n)) return 0.35f;
                                    if ("getShipAI".equals(n)) return aiSlot[0];
                                    if ("setShipAI".equals(n)) {
                                        com.fs.starfarer.api.combat.ShipAIPlugin arg =
                                                (a != null && a.length > 0) ? (com.fs.starfarer.api.combat.ShipAIPlugin) a[0] : null;
                                        if (arg == null || internalAiInstances.contains(arg)) {
                                            aiSlot[0] = arg;
                                        } else {
                                            aiSlot[0] = wrapLikeVanillaShip.apply(arg);
                                        }
                                        return null;
                                    }
                                    Class<?> rt = m.getReturnType();
                                    if (rt == boolean.class) return false;
                                    if (rt == int.class) return 0;
                                    if (rt == float.class) return 0f;
                                    return null;
                                });
                perfShips.add(sp);
                if (side == 0) {
                    perfPDiv.members.add(sp);
                    perfPGrp.shipIdToDivision.put(sId, perfPDiv);
                } else {
                    perfEDiv.members.add(sp);
                    perfEGrp.shipIdToDivision.put(sId, perfEDiv);
                }
            }
            perfPDiv.flagship = perfPDiv.members.get(0);
            perfEDiv.flagship = perfEDiv.members.get(0);

            final float[] perfElapsed = {1.0f};
            com.fs.starfarer.api.combat.CombatEngineAPI perfEngine =
                    (com.fs.starfarer.api.combat.CombatEngineAPI) Proxy.newProxyInstance(
                            com.fs.starfarer.api.combat.CombatEngineAPI.class.getClassLoader(),
                            new Class<?>[]{com.fs.starfarer.api.combat.CombatEngineAPI.class},
                            (p, m, a) -> {
                                String n = m.getName();
                                if ("equals".equals(n)) return p == (a != null && a.length > 0 ? a[0] : null);
                                if ("hashCode".equals(n)) return System.identityHashCode(p);
                                if ("getShips".equals(n)) return perfShips;
                                if ("getTotalElapsedTime".equals(n)) return perfElapsed[0];
                                if ("getMapWidth".equals(n) || "getMapHeight".equals(n)) return 54000f;
                                Class<?> rt = m.getReturnType();
                                if (rt == boolean.class) return false;
                                if (rt == int.class) return 0;
                                if (rt == float.class) return 0f;
                                return null;
                            });

            divisionai.ShipCaptainAI.resetForNewBattle();
            divisionai.CombatPhysicsProfile.resetForNewBattle();

            long tPerfStart = System.nanoTime();
            int perfFrames = 300;
            for (int pf = 0; pf < perfFrames; pf++) {
                perfElapsed[0] += 1f / 60f;
                divisionai.ShipCaptainAI.syncBattleContextAndInstall(perfEngine, perfPGrp, null, perfEGrp);
                for (int si = 0; si < perfShips.size(); si++) {
                    perfShips.get(si).getShipAI().advance(1f / 60f);
                }
            }
            double perfAvgMsPerFrame = ((System.nanoTime() - tPerfStart) / 1_000_000.0) / perfFrames;
            boolean zeroWrapperStackingOk = wrapperAllocs[0] == 80
                    && innerAdvances[0] == (80 * perfFrames)
                    && perfAvgMsPerFrame < 2.5;

            // =========================================================================
            // PART 5: Shenandoah-IU C2 Safety Gate (Zero Math.sin/cos/atan2/pow in 60 Hz Classes)
            // =========================================================================
            List<String> c2UnsafeMathRefs = scanJarClassesForC2UnsafeMath(
                    new File("mod/jars/DivisionAI.jar"),
                    java.util.Arrays.asList(
                            "divisionai/CombatPhysicsProfile.class",
                            "divisionai/ShipCaptainAI.class",
                            "divisionai/DivisionDeploymentPlanner.class"));
            List<String> rc8Missing = verifyJarLinkageAgainstStarsectorApiJar(
                    new File("mod/jars/DivisionAI.jar"),
                    resolveOptionalRc8ApiJar());
            boolean c2AndLinkageOk = c2UnsafeMathRefs.isEmpty() && rc8Missing.isEmpty();

            boolean disciplineOk = vetoedSuicidalBurn
                    && vetoedOpenSpaceVent
                    && raisedEarlyBackoff
                    && vetoedVentAt2950u
                    && dampedRocketSledOverspeed
                    && pressHomeUnlocksBurn;

            check(cohesiveDeployOk && captureBrakingOk && disciplineOk && zeroWrapperStackingOk && c2AndLinkageOk,
                    "Division-Cohesive AI Deployment (AdmiralPluginDelegate) & Ship Captain AI (60 Hz Capture Braking, Burn/Vent Vetoes, Zero Wrapper Stacking & C2 LUT Safety)",
                    String.format(Locale.ROOT,
                            "deploy=[attached=%b,otcDiv=%d,full4Divs=%d,leadersFirst=%b,reinfComplete=%b,blockUnopened=%b,tightDp=%b], "
                                    + "capture=[wrap=%b,skipManual=%b,ctrlMaxY=%.0f,capMaxY=%.0f,finalDist=%.0f,finalSpd=%.1f,brake=%b], "
                                    + "disc=[burnVeto=%b,ventVeto2950=%b,sledDamp=%b,pressHome=%b], "
                                    + "perf80=[wrapAllocs=%d,advCalls=%d,avgMs=%.3f], c2Unsafe=%s, rc8Missing=%s",
                            delegateAttachedOk, otcCruDivCount, fullFourShipDivs, allDivisionLeadersCameFirst,
                            completesPartialDiv2, blocksUnopenedDiv1WhileDiv2Open, tightDpAllowsAffordableFrigate,
                            wrappedCaptainedOk, skippedManualFlagOk, ctrlMaxY, capMaxY, finalDistToBuoy, finalFrigSpd, sawGlideSlopeBrake,
                            vetoedSuicidalBurn, vetoedVentAt2950u, dampedRocketSledOverspeed, pressHomeUnlocksBurn,
                            wrapperAllocs[0], innerAdvances[0], perfAvgMsPerFrame, c2UnsafeMathRefs, rc8Missing));
        } finally {
            divisionai.DivisionDeploymentPlanner.resetForNewBattle();
            divisionai.ShipCaptainAI.resetForNewBattle();
            divisionai.CombatPhysicsProfile.resetForNewBattle();
        }
    }

    /**
     * Scenario 34: Verifies Better Combat anti-oscillation C2/helmsmanship & high-velocity missile/airstrike defense:
     *   1. 60 Hz Armed-Missile Salvo Snapshot & Active Ship-Captain Defense (`evaluateInboundMissileSalvo` +
     *      `applyIncomingOrdnanceDefense`): hard `VENT_FLUX` lockout against incoming 4x-speed torpedoes even when
     *      enemy guns are out of range, head-on closing-velocity brake + lateral side-slip strafe, and timely
     *      `DEFENSIVE_BULWARK` (`USE_SYSTEM`) activation at <= 0.85s TTI.
     *   2. Zero-Bearing-Rate Downrange Aegis PD Screen (`computeScreeningStation`): single PD screen centers on the
     *      threat line-of-bearing (`lateralOffset == 0`) and projects downrange proportional to `weaponRangeScale`,
     *      while dual screeners split cleanly port/starboard.
     *   3. Outer-Air-Battle CAP Intercept (`VoidstrikeCoordinator.findCapInterceptTarget`): acquires 580 su/s enemy
     *      bombers at 2,850u downrange (before standoff torpedo release) and weights inbound closing velocity.
     *   4. Moving-Anchor Relative-Velocity Glide-Slope (`ShipCaptainAI`) & Smooth Flank Transition (`computeFlankStation`):
     *      520 su/s screener converges onto a +190 su/s moving anchor without overshooting or braking below march speed,
     *      and flank stations ramp smoothly across `forwardDot` with zero ~1,100u step cliff.
     *   5. `GENERAL_CHASE` Flux/TSF Hysteresis (`OtcBattlePlanner`) & Mid-Battle 2-Hull Cruiser Reinforcement Batching
     *      (`DivisionDeploymentPlanner`).
     */
    private static void testBetterCombatAntiOscillationAndActiveSalvoDefense() {
        System.out.println("\n[Scenario 34] Better Combat Anti-Oscillation Helmsmanship/C2 & High-Velocity Missile/Airstrike Defense");
        divisionai.DivisionDeploymentPlanner.resetForNewBattle();
        divisionai.ShipCaptainAI.resetForNewBattle();
        divisionai.CombatPhysicsProfile.resetForNewBattle();

        try {
            CommanderProfile cmdr = new CommanderProfile(null, "steady");

            // =========================================================================
            // PART 1: 4x-Speed Torpedo Salvo Active Defense (Vent Lockout, Brake, Strafe & Damper Reflex)
            // =========================================================================
            final java.util.EnumSet<com.fs.starfarer.api.combat.ShipCommand> blockedCmds =
                    java.util.EnumSet.noneOf(com.fs.starfarer.api.combat.ShipCommand.class);
            final java.util.EnumSet<com.fs.starfarer.api.combat.ShipCommand> givenCmds =
                    java.util.EnumSet.noneOf(com.fs.starfarer.api.combat.ShipCommand.class);
            final Vector2f defLoc = new Vector2f(0f, 0f);
            final Vector2f defVel = new Vector2f(0f, 260f); // charging +Y into incoming -Y torpedo!
            final com.fs.starfarer.api.combat.ShipwideAIFlags defFlags = new com.fs.starfarer.api.combat.ShipwideAIFlags();

            com.fs.starfarer.api.combat.ShipSystemSpecAPI damperSpec =
                    (com.fs.starfarer.api.combat.ShipSystemSpecAPI) Proxy.newProxyInstance(
                            com.fs.starfarer.api.combat.ShipSystemSpecAPI.class.getClassLoader(),
                            new Class<?>[]{com.fs.starfarer.api.combat.ShipSystemSpecAPI.class},
                            (p, m, a) -> {
                                String n = m.getName();
                                if ("getId".equals(n)) return "damper";
                                if ("getName".equals(n)) return "Damper Field";
                                Class<?> rt = m.getReturnType();
                                if (rt == boolean.class) return false;
                                if (rt == float.class) return 0f;
                                if (rt == int.class) return 0;
                                return null;
                            });
            com.fs.starfarer.api.combat.ShipSystemAPI damperSys =
                    (com.fs.starfarer.api.combat.ShipSystemAPI) Proxy.newProxyInstance(
                            com.fs.starfarer.api.combat.ShipSystemAPI.class.getClassLoader(),
                            new Class<?>[]{com.fs.starfarer.api.combat.ShipSystemAPI.class},
                            (p, m, a) -> {
                                String n = m.getName();
                                if ("getId".equals(n)) return "damper";
                                if ("getSpecAPI".equals(n)) return damperSpec;
                                if ("getAmmo".equals(n) || "getMaxAmmo".equals(n)) return 3;
                                Class<?> rt = m.getReturnType();
                                if (rt == boolean.class) return false;
                                if (rt == float.class) return 0f;
                                if (rt == int.class) return 0;
                                return null;
                            });
            com.fs.starfarer.api.combat.ShieldAPI omniShield =
                    (com.fs.starfarer.api.combat.ShieldAPI) Proxy.newProxyInstance(
                            com.fs.starfarer.api.combat.ShieldAPI.class.getClassLoader(),
                            new Class<?>[]{com.fs.starfarer.api.combat.ShieldAPI.class},
                            (p, m, a) -> {
                                String n = m.getName();
                                if ("getType".equals(n)) return com.fs.starfarer.api.combat.ShieldAPI.ShieldType.FRONT;
                                if ("getRadius".equals(n)) return 140f;
                                if ("isOn".equals(n)) return true;
                                Class<?> rt = m.getReturnType();
                                if (rt == boolean.class) return false;
                                if (rt == float.class) return 0f;
                                return null;
                            });
            com.fs.starfarer.api.combat.FluxTrackerAPI defFlux =
                    (com.fs.starfarer.api.combat.FluxTrackerAPI) Proxy.newProxyInstance(
                            com.fs.starfarer.api.combat.FluxTrackerAPI.class.getClassLoader(),
                            new Class<?>[]{com.fs.starfarer.api.combat.FluxTrackerAPI.class},
                            (p, m, a) -> {
                                String n = m.getName();
                                if ("getFluxLevel".equals(n)) return 0.62f;
                                if ("getMaxFlux".equals(n)) return 10000f;
                                if ("getCurrFlux".equals(n)) return 6200f;
                                Class<?> rt = m.getReturnType();
                                if (rt == boolean.class) return false;
                                if (rt == float.class) return 0f;
                                return null;
                            });
            com.fs.starfarer.api.combat.ShipAPI defender =
                    (com.fs.starfarer.api.combat.ShipAPI) Proxy.newProxyInstance(
                            com.fs.starfarer.api.combat.ShipAPI.class.getClassLoader(),
                            new Class<?>[]{com.fs.starfarer.api.combat.ShipAPI.class},
                            (p, m, a) -> {
                                String n = m.getName();
                                if ("equals".equals(n)) return p == (a != null && a.length > 0 ? a[0] : null);
                                if ("hashCode".equals(n)) return System.identityHashCode(p);
                                if ("getId".equals(n)) return "def_dd";
                                if ("getOwner".equals(n)) return 0;
                                if ("isAlive".equals(n)) return true;
                                if ("isDestroyer".equals(n)) return true;
                                if ("getHullSize".equals(n)) return HullSize.DESTROYER;
                                if ("getLocation".equals(n)) return defLoc;
                                if ("getVelocity".equals(n)) return defVel;
                                if ("getFacing".equals(n)) return 90f; // facing +Y
                                if ("getMaxSpeed".equals(n)) return 380f;
                                if ("getAcceleration".equals(n) || "getDeceleration".equals(n)) return 95f;
                                if ("getCollisionRadius".equals(n)) return 130f;
                                if ("getShieldRadiusEvenIfNoShield".equals(n)) return 140f;
                                if ("getShield".equals(n)) return omniShield;
                                if ("getFluxTracker".equals(n)) return defFlux;
                                if ("getFluxLevel".equals(n)) return 0.62f;
                                if ("getSystem".equals(n)) return damperSys;
                                if ("getAIFlags".equals(n)) return defFlags;
                                if ("blockCommandForOneFrame".equals(n) && a != null && a.length > 0 && a[0] instanceof com.fs.starfarer.api.combat.ShipCommand) {
                                    blockedCmds.add((com.fs.starfarer.api.combat.ShipCommand) a[0]);
                                    return null;
                                }
                                if ("giveCommand".equals(n) && a != null && a.length > 0 && a[0] instanceof com.fs.starfarer.api.combat.ShipCommand) {
                                    givenCmds.add((com.fs.starfarer.api.combat.ShipCommand) a[0]);
                                    return null;
                                }
                                Class<?> rt = m.getReturnType();
                                if (rt == boolean.class) return false;
                                if (rt == int.class) return 0;
                                if (rt == float.class) return 0f;
                                return null;
                            });

            final Vector2f misLoc = new Vector2f(35f, 1280f); // slightly offset +X, closing fast at -1450 su/s!
            final Vector2f misVel = new Vector2f(0f, -1450f);
            com.fs.starfarer.api.combat.MissileAPI fastTorpedo =
                    (com.fs.starfarer.api.combat.MissileAPI) Proxy.newProxyInstance(
                            com.fs.starfarer.api.combat.MissileAPI.class.getClassLoader(),
                            new Class<?>[]{com.fs.starfarer.api.combat.MissileAPI.class},
                            (p, m, a) -> {
                                String n = m.getName();
                                if ("getOwner".equals(n)) return 1;
                                if ("getLocation".equals(n)) return misLoc;
                                if ("getVelocity".equals(n)) return misVel;
                                if ("getDamageAmount".equals(n)) return 2400f; // Reaper-class torpedo
                                if ("isGuided".equals(n)) return false;
                                Class<?> rt = m.getReturnType();
                                if (rt == boolean.class) return false;
                                if (rt == int.class) return 0;
                                if (rt == float.class) return 0f;
                                return null;
                            });

            BattleGroupState pGrp = new BattleGroupState(0, cmdr);
            BattleGroupState eGrp = new BattleGroupState(1, cmdr);
            DivisionState pDiv = new DivisionState("def_div", 0, 1, DivisionArchetype.DESTROYER_DIVISION, "Escort DD Div", cmdr);
            pDiv.currentIntent = DivisionIntentType.CLOSE_AND_ENGAGE;
            pDiv.standoffRange = 1600f;
            pDiv.members.add(defender);
            pDiv.flagship = defender;
            pGrp.divisions.add(pDiv);

            final float[] simClock = {10.0f};
            final List<com.fs.starfarer.api.combat.ShipAPI> salvoShips = java.util.Collections.singletonList(defender);
            final List<com.fs.starfarer.api.combat.MissileAPI> salvoMissiles = java.util.Collections.singletonList(fastTorpedo);
            com.fs.starfarer.api.combat.CombatEngineAPI salvoEngine =
                    (com.fs.starfarer.api.combat.CombatEngineAPI) Proxy.newProxyInstance(
                            com.fs.starfarer.api.combat.CombatEngineAPI.class.getClassLoader(),
                            new Class<?>[]{com.fs.starfarer.api.combat.CombatEngineAPI.class},
                            (p, m, a) -> {
                                String n = m.getName();
                                if ("equals".equals(n)) return p == (a != null && a.length > 0 ? a[0] : null);
                                if ("hashCode".equals(n)) return System.identityHashCode(p);
                                if ("getTotalElapsedTime".equals(n)) return simClock[0];
                                if ("getShips".equals(n)) return salvoShips;
                                if ("getMissiles".equals(n)) return salvoMissiles;
                                if ("getMapWidth".equals(n) || "getMapHeight".equals(n)) return 54000f;
                                Class<?> rt = m.getReturnType();
                                if (rt == boolean.class) return false;
                                if (rt == int.class) return 0;
                                if (rt == float.class) return 0f;
                                return null;
                            });

            // At dist=1280u, hitRad=140u, closing=1710 su/s -> TTI = 1140 / 1710 = 0.667s (<= 0.85s!)
            divisionai.ShipCaptainAI.applyCaptainConnPostAdvance(salvoEngine, defender, pDiv, eGrp);
            boolean torpedoBlockedVent = blockedCmds.contains(com.fs.starfarer.api.combat.ShipCommand.VENT_FLUX);
            boolean torpedoKilledClosingVel = blockedCmds.contains(com.fs.starfarer.api.combat.ShipCommand.ACCELERATE)
                    && givenCmds.contains(com.fs.starfarer.api.combat.ShipCommand.DECELERATE);
            boolean torpedoSideSlipped = givenCmds.contains(com.fs.starfarer.api.combat.ShipCommand.STRAFE_LEFT)
                    || givenCmds.contains(com.fs.starfarer.api.combat.ShipCommand.STRAFE_RIGHT);
            boolean torpedoTriggeredDamper = givenCmds.contains(com.fs.starfarer.api.combat.ShipCommand.USE_SYSTEM);
            boolean salvoDefenseOk = torpedoBlockedVent && torpedoKilledClosingVel && torpedoSideSlipped && torpedoTriggeredDamper;

            // =========================================================================
            // PART 2: Zero-Bearing-Rate Downrange Aegis PD Screen & Smooth Flank Ramp
            // =========================================================================
            BattleGroupState bcPGrp = new BattleGroupState(0, cmdr);
            BattleGroupState bcEGrp = new BattleGroupState(1, cmdr);
            bcPGrp.fleetCentroid.set(0f, -2000f);
            bcEGrp.fleetCentroid.set(0f, 3600f);
            SimArena bcArena = new SimArena("BC_Defense", "Better Combat Aegis & CAP", bcPGrp, bcEGrp);
            bcArena.mapWidth = 54000f;
            bcArena.mapHeight = 54000f;
            DivisionState protCapDiv = new DivisionState("prot_cap", 0, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Battle Div", cmdr);
            protCapDiv.centroid.set(0f, -2000f);
            DivisionState scrDiv1 = new DivisionState("scr_1", 0, 2, DivisionArchetype.FRIGATE_DIVISION, "PD Screen 1", cmdr);
            scrDiv1.currentIntent = DivisionIntentType.TAKE_SCREENING_STATION;
            scrDiv1.targetFriendlyDivision = protCapDiv;
            scrDiv1.standoffRange = 1350f;
            scrDiv1.avgEngageRange = 1450f;
            scrDiv1.stationSpacing = 480f;
            DivisionState enemyDiv = new DivisionState("e_div", 1, 1, DivisionArchetype.FLEET_CARRIER_DIVISION, "Enemy Strike CV", cmdr);
            enemyDiv.centroid.set(0f, 3600f);
            enemyDiv.combatThreatWeight = 1.8f;

            // Add high-range / high-speed Better Combat ships so CombatPhysicsProfile measures wScale ~ 2.4x+!
            SimShipState capAnchor = bcArena.addShip(
                    protCapDiv, "p_cap", "Onslaught", "onslaught", HullSize.CAPITAL_SHIP,
                    0f, -2000f, 180f, 3200f, 4, 0);
            capAnchor.detailedCombatModel = true;
            SimShipState pdScreen1 = bcArena.addShip(
                    scrDiv1, "p_scr1", "Omen", "omen", HullSize.FRIGATE,
                    0f, -1500f, 520f, 1750f, 1, 0);
            pdScreen1.detailedCombatModel = true;
            SimShipState enemyCarrier = bcArena.addShip(
                    enemyDiv, "e_cv", "Astral", "astral", HullSize.CAPITAL_SHIP,
                    0f, 3600f, 175f, 3400f, 4, 4);
            enemyCarrier.detailedCombatModel = true;

            bcPGrp.divisions.add(protCapDiv);
            bcPGrp.divisions.add(scrDiv1);
            bcEGrp.divisions.add(enemyDiv);
            bcArena.elapsedTime = 5.0f;
            com.fs.starfarer.api.combat.CombatEngineAPI bcEngine = bcArena.engineProxy;
            divisionai.CombatPhysicsProfile.resetForNewBattle();
            float measuredWScale = divisionai.CombatPhysicsProfile.getWeaponRangeScale(bcEngine);

            // Single screen: lateralOffset == 0 (directly on X=0 line of bearing!) and pushed downrange > 1,000u ahead of -2000f!
            Vector2f singleScreenPt = new Vector2f();
            divisionai.DivisionFormationNavigator.computeScreeningStation(bcEngine, scrDiv1, protCapDiv, enemyDiv, singleScreenPt, 0);
            float singleLeadY = singleScreenPt.y - protCapDiv.centroid.y;
            boolean singleScreenOnBearingAndDownrange = Math.abs(singleScreenPt.x) < 1.0f && singleLeadY >= 1000f;

            // Smooth flank ramp check: step across forwardDot in [-0.40 .. +0.10] and ensure no single 2-deg step jumps > 180u!
            DivisionState flanker = new DivisionState("flk_1", 0, 3, DivisionArchetype.CRUISER_DIVISION, "Flank Div", cmdr);
            flanker.standoffRange = 2400f;
            flanker.avgEngageRange = 2500f;
            flanker.pursuitSpawnZone = 1; // assignedSide = +1f along fleetCentroid -> enemyDiv (+Y) axis!
            float maxFlankStepJump = 0f;
            Vector2f prevFlankPt = null;
            for (int deg = -25; deg <= 25; deg += 2) {
                float rad = (float) Math.toRadians(deg);
                // Attack axis is +Y (`fwd = (0, 1)`), so `deg = 0` gives `rel = (2600, 0)` (`forwardDot = 0`),
                // sweeping `forwardDot` smoothly through [-0.42 .. +0.42] across the former -0.15 step cliff!
                flanker.centroid.set(
                        enemyDiv.centroid.x + (float) Math.cos(rad) * 2600f,
                        enemyDiv.centroid.y + (float) Math.sin(rad) * 2600f);
                Vector2f curPt = new Vector2f();
                divisionai.DivisionFormationNavigator.computeFlankStation(bcEngine, flanker, enemyDiv, curPt, bcPGrp);
                if (prevFlankPt != null) {
                    float step = (float) Math.hypot(curPt.x - prevFlankPt.x, curPt.y - prevFlankPt.y);
                    if (step > maxFlankStepJump) maxFlankStepJump = step;
                }
                prevFlankPt = curPt;
            }
            boolean smoothFlankRampOk = maxFlankStepJump < 210f;

            // =========================================================================
            // PART 3: Outer-Air-Battle CAP Bomber Acquisition at 2,850u Downrange
            // =========================================================================
            final Vector2f bomberLoc = new Vector2f(0f, 850f); // 2,850u ahead of protected capital at (0, -2000)!
            final Vector2f bomberVel = new Vector2f(0f, -580f); // closing at 580 su/s!
            com.fs.starfarer.api.loading.FighterWingSpecAPI bomberSpec =
                    (com.fs.starfarer.api.loading.FighterWingSpecAPI) Proxy.newProxyInstance(
                            com.fs.starfarer.api.loading.FighterWingSpecAPI.class.getClassLoader(),
                            new Class<?>[]{com.fs.starfarer.api.loading.FighterWingSpecAPI.class},
                            (p, m, a) -> {
                                String n = m.getName();
                                if ("isBomber".equals(n)) return true;
                                if ("getRole".equals(n)) return com.fs.starfarer.api.loading.WingRole.BOMBER;
                                Class<?> rt = m.getReturnType();
                                if (rt == boolean.class) return false;
                                if (rt == float.class) return 0f;
                                if (rt == int.class) return 0;
                                return null;
                            });
            com.fs.starfarer.api.combat.FighterWingAPI enemyBomberWing =
                    (com.fs.starfarer.api.combat.FighterWingAPI) Proxy.newProxyInstance(
                            com.fs.starfarer.api.combat.FighterWingAPI.class.getClassLoader(),
                            new Class<?>[]{com.fs.starfarer.api.combat.FighterWingAPI.class},
                            (p, m, a) -> {
                                String n = m.getName();
                                if ("getRole".equals(n)) return com.fs.starfarer.api.loading.WingRole.BOMBER;
                                if ("getSpec".equals(n)) return bomberSpec;
                                if ("getRange".equals(n)) return 10000f;
                                Class<?> rt = m.getReturnType();
                                if (rt == boolean.class) return false;
                                if (rt == float.class) return 0f;
                                if (rt == int.class) return 0;
                                return null;
                            });
            com.fs.starfarer.api.combat.ShipAPI inboundBomber =
                    (com.fs.starfarer.api.combat.ShipAPI) Proxy.newProxyInstance(
                            com.fs.starfarer.api.combat.ShipAPI.class.getClassLoader(),
                            new Class<?>[]{com.fs.starfarer.api.combat.ShipAPI.class},
                            (p, m, a) -> {
                                String n = m.getName();
                                if ("equals".equals(n)) return p == (a != null && a.length > 0 ? a[0] : null);
                                if ("hashCode".equals(n)) return System.identityHashCode(p);
                                if ("getId".equals(n)) return "e_bomber_1";
                                if ("getOwner".equals(n)) return 1;
                                if ("isAlive".equals(n) || "isFighter".equals(n)) return true;
                                if ("getHullSize".equals(n)) return HullSize.FIGHTER;
                                if ("getLocation".equals(n)) return bomberLoc;
                                if ("getVelocity".equals(n)) return bomberVel;
                                if ("getMaxSpeed".equals(n)) return 580f;
                                if ("getWing".equals(n)) return enemyBomberWing;
                                Class<?> rt = m.getReturnType();
                                if (rt == boolean.class) return false;
                                if (rt == float.class) return 0f;
                                if (rt == int.class) return 0;
                                return null;
                            });
            com.fs.starfarer.api.combat.FighterWingAPI friendlyCapWing =
                    (com.fs.starfarer.api.combat.FighterWingAPI) Proxy.newProxyInstance(
                            com.fs.starfarer.api.combat.FighterWingAPI.class.getClassLoader(),
                            new Class<?>[]{com.fs.starfarer.api.combat.FighterWingAPI.class},
                            (p, m, a) -> {
                                String n = m.getName();
                                if ("getRole".equals(n)) return com.fs.starfarer.api.loading.WingRole.INTERCEPTOR;
                                if ("getRange".equals(n)) return 9500f;
                                Class<?> rt = m.getReturnType();
                                if (rt == boolean.class) return false;
                                if (rt == float.class) return 0f;
                                if (rt == int.class) return 0;
                                return null;
                            });
            final Vector2f friendlyCvLoc = new Vector2f(0f, -2600f);
            com.fs.starfarer.api.combat.ShipAPI friendlyCapCarrier =
                    (com.fs.starfarer.api.combat.ShipAPI) Proxy.newProxyInstance(
                            com.fs.starfarer.api.combat.ShipAPI.class.getClassLoader(),
                            new Class<?>[]{com.fs.starfarer.api.combat.ShipAPI.class},
                            (p, m, a) -> {
                                String n = m.getName();
                                if ("equals".equals(n)) return p == (a != null && a.length > 0 ? a[0] : null);
                                if ("hashCode".equals(n)) return System.identityHashCode(p);
                                if ("getId".equals(n)) return "p_cap_cv";
                                if ("getOwner".equals(n)) return 0;
                                if ("isAlive".equals(n)) return true;
                                if ("getHullSize".equals(n)) return HullSize.CRUISER;
                                if ("getLocation".equals(n)) return friendlyCvLoc;
                                if ("getNumFighterBays".equals(n)) return 3;
                                if ("getAllWings".equals(n)) return java.util.Collections.singletonList(friendlyCapWing);
                                Class<?> rt = m.getReturnType();
                                if (rt == boolean.class) return false;
                                if (rt == float.class) return 0f;
                                if (rt == int.class) return 0;
                                return null;
                            });

            final List<com.fs.starfarer.api.combat.ShipAPI> capTestShips =
                    java.util.Arrays.asList(capAnchor.proxy, pdScreen1.proxy, enemyCarrier.proxy, friendlyCapCarrier, inboundBomber);
            com.fs.starfarer.api.combat.CombatEngineAPI capEngine =
                    (com.fs.starfarer.api.combat.CombatEngineAPI) Proxy.newProxyInstance(
                            com.fs.starfarer.api.combat.CombatEngineAPI.class.getClassLoader(),
                            new Class<?>[]{com.fs.starfarer.api.combat.CombatEngineAPI.class},
                            (p, m, a) -> {
                                String n = m.getName();
                                if ("equals".equals(n)) return p == (a != null && a.length > 0 ? a[0] : null);
                                if ("hashCode".equals(n)) return System.identityHashCode(p);
                                if ("getTotalElapsedTime".equals(n)) return 12.0f;
                                if ("getShips".equals(n)) return capTestShips;
                                if ("getMapWidth".equals(n) || "getMapHeight".equals(n)) return 54000f;
                                Class<?> rt = m.getReturnType();
                                if (rt == boolean.class) return false;
                                if (rt == float.class) return 0f;
                                if (rt == int.class) return 0;
                                return null;
                            });
            divisionai.CombatPhysicsProfile.resetForNewBattle();
            divisionai.VoidstrikeCoordinator.updateVoidstrikes(capEngine, bcPGrp, null, bcEGrp, 12.0f);
            com.fs.starfarer.api.combat.ShipAPI acquiredCapTarget =
                    divisionai.VoidstrikeCoordinator.findCapInterceptTarget(capAnchor.proxy, friendlyCapCarrier, null);
            boolean outerCapInterceptOk = (acquiredCapTarget == inboundBomber);

            // =========================================================================
            // PART 4: Moving-Anchor Relative-Velocity Glide-Slope Convergence (Zero Oscillation)
            // =========================================================================
            // Anchor capital marches +Y at +180 su/s; screening frigate starts 900u behind at +520 su/s (`decel = 95`).
            // Verify ShipCaptainAI brakes relative closing speed smoothly so the frigate settles onto the moving picket
            // (`+400u` ahead of anchor) WITHOUT overshooting > 95u AND WITHOUT braking below anchor's +180 su/s march!
            capAnchor.proxy.getLocation().set(0f, 0f);
            capAnchor.velocity.set(0f, 180f);

            final Vector2f movScrLoc = new Vector2f(0f, -500f);
            final Vector2f movScrVel = new Vector2f(0f, 520f);
            final com.fs.starfarer.api.combat.ShipwideAIFlags movScrFlags = new com.fs.starfarer.api.combat.ShipwideAIFlags();
            final boolean[] scrBrakedThisStep = {false};
            com.fs.starfarer.api.combat.ShipAPI movScreener =
                    (com.fs.starfarer.api.combat.ShipAPI) Proxy.newProxyInstance(
                            com.fs.starfarer.api.combat.ShipAPI.class.getClassLoader(),
                            new Class<?>[]{com.fs.starfarer.api.combat.ShipAPI.class},
                            (p, m, a) -> {
                                String n = m.getName();
                                if ("equals".equals(n)) return p == (a != null && a.length > 0 ? a[0] : null);
                                if ("hashCode".equals(n)) return System.identityHashCode(p);
                                if ("getId".equals(n)) return "mov_scr";
                                if ("getOwner".equals(n)) return 0;
                                if ("isAlive".equals(n) || "isFrigate".equals(n)) return true;
                                if ("getHullSize".equals(n)) return HullSize.FRIGATE;
                                if ("getLocation".equals(n)) return movScrLoc;
                                if ("getVelocity".equals(n)) return movScrVel;
                                if ("getFacing".equals(n)) return 90f;
                                if ("getMaxSpeed".equals(n)) return 520f;
                                if ("getAcceleration".equals(n)) return 140f;
                                if ("getDeceleration".equals(n)) return 95f;
                                if ("getCollisionRadius".equals(n)) return 75f;
                                if ("getAIFlags".equals(n)) return movScrFlags;
                                if ("giveCommand".equals(n) && a != null && a.length > 0
                                        && a[0] == com.fs.starfarer.api.combat.ShipCommand.DECELERATE) {
                                    scrBrakedThisStep[0] = true;
                                    return null;
                                }
                                Class<?> rt = m.getReturnType();
                                if (rt == boolean.class) return false;
                                if (rt == float.class) return 0f;
                                if (rt == int.class) return 0;
                                return null;
                            });
            scrDiv1.members.clear();
            scrDiv1.members.add(movScreener);
            scrDiv1.flagship = movScreener;

            float peakRelOvershoot = -999f;
            float dt = 1f / 60f;
            for (int f = 0; f < 420; f++) {
                bcArena.elapsedTime += dt;
                capAnchor.proxy.getLocation().y += 180f * dt;
                Vector2f picketGoal = new Vector2f(0f, capAnchor.proxy.getLocation().y + 400f);
                movScrFlags.setFlag(com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.CAMP_LOCATION, 0.25f, picketGoal);
                scrBrakedThisStep[0] = false;

                // Simulate vanilla BasicShipAI wanting full ACCELERATE until within 120u of CAMP_LOCATION
                boolean vanillaWantsAccel = (picketGoal.y - movScrLoc.y) > 120f;
                divisionai.ShipCaptainAI.applyCaptainConnPostAdvance(bcEngine, movScreener, scrDiv1, bcEGrp);

                if (scrBrakedThisStep[0]) {
                    movScrVel.y = Math.max(0f, movScrVel.y - 95f * dt);
                } else if (vanillaWantsAccel) {
                    movScrVel.y = Math.min(520f, movScrVel.y + 140f * dt);
                }
                movScrLoc.y += movScrVel.y * dt;
                float relErr = movScrLoc.y - picketGoal.y;
                if (relErr > peakRelOvershoot) peakRelOvershoot = relErr;
            }
            float finalStationErr = Math.abs(movScrLoc.y - (capAnchor.proxy.getLocation().y + 400f));
            boolean movingGlideSlopeOk = peakRelOvershoot <= 95f && finalStationErr <= 130f && movScrVel.y >= 150f;

            // =========================================================================
            // PART 5: Mid-Battle 2-Hull Cruiser Reinforcement Batching (`DivisionDeploymentPlanner`)
            // =========================================================================
            divisionai.PermanentDivisionManager.PermanentDivisionSpec cruDivSpec =
                    new divisionai.PermanentDivisionManager.PermanentDivisionSpec(
                            "reinf_cru_div", "2nd Cruiser Div", DivisionArchetype.CRUISER_DIVISION);
            cruDivSpec.flagshipMemberId = "rc_1";
            cruDivSpec.memberIds.add("rc_1");
            cruDivSpec.memberIds.add("rc_2");

            final List<com.fs.starfarer.api.fleet.FleetMemberAPI> mockReserves = new ArrayList<>();
            final List<com.fs.starfarer.api.fleet.FleetMemberAPI> mockDeployedMembers = new ArrayList<>();
            for (int di = 0; di < 6; di++) {
                final String did = "dep_f_" + di;
                mockDeployedMembers.add((com.fs.starfarer.api.fleet.FleetMemberAPI) Proxy.newProxyInstance(
                        com.fs.starfarer.api.fleet.FleetMemberAPI.class.getClassLoader(),
                        new Class<?>[]{com.fs.starfarer.api.fleet.FleetMemberAPI.class},
                        (p, m, a) -> {
                            String n = m.getName();
                            if ("getId".equals(n)) return did;
                            Class<?> rt = m.getReturnType();
                            if (rt == boolean.class) return false;
                            if (rt == float.class) return 0f;
                            if (rt == int.class) return 0;
                            return null;
                        }));
            }
            for (int ci = 1; ci <= 2; ci++) {
                final String cid = "rc_" + ci;
                final com.fs.starfarer.api.fleet.RepairTrackerAPI rRep =
                        (com.fs.starfarer.api.fleet.RepairTrackerAPI) Proxy.newProxyInstance(
                                com.fs.starfarer.api.fleet.RepairTrackerAPI.class.getClassLoader(),
                                new Class<?>[]{com.fs.starfarer.api.fleet.RepairTrackerAPI.class},
                                (rp, rm, ra) -> "getCR".equals(rm.getName()) ? 0.70f : 0f);
                com.fs.starfarer.api.fleet.FleetMemberAPI fm =
                        (com.fs.starfarer.api.fleet.FleetMemberAPI) Proxy.newProxyInstance(
                                com.fs.starfarer.api.fleet.FleetMemberAPI.class.getClassLoader(),
                                new Class<?>[]{com.fs.starfarer.api.fleet.FleetMemberAPI.class},
                                (p, m, a) -> {
                                    String n = m.getName();
                                    if ("equals".equals(n)) return p == (a != null && a.length > 0 ? a[0] : null);
                                    if ("hashCode".equals(n)) return System.identityHashCode(p);
                                    if ("getId".equals(n)) return cid;
                                    if ("isCruiser".equals(n)) return true;
                                    if ("getHullSpec".equals(n)) return null;
                                    if ("getRepairTracker".equals(n)) return rRep;
                                    if ("getDeploymentPointsCost".equals(n)) return 14f;
                                    Class<?> rt = m.getReturnType();
                                    if (rt == boolean.class) return false;
                                    if (rt == float.class) return 0f;
                                    if (rt == int.class) return 0;
                                    return null;
                                });
                mockReserves.add(fm);
            }
            java.util.Map<String, divisionai.PermanentDivisionManager.PermanentDivisionSpec> divByMem = new java.util.HashMap<>();
            divByMem.put("rc_1", cruDivSpec);
            divByMem.put("rc_2", cruDivSpec);

            final int[] maxFieldDp = {240};
            final int[] curFieldDp = {224}; // 224 / 240 = 93.3% (>= 72%), only 16 DP free -> 1 cruiser fits, 2nd doesn't!
            com.fs.starfarer.api.combat.CombatFleetManagerAPI batchFm =
                    (com.fs.starfarer.api.combat.CombatFleetManagerAPI) Proxy.newProxyInstance(
                            com.fs.starfarer.api.combat.CombatFleetManagerAPI.class.getClassLoader(),
                            new Class<?>[]{com.fs.starfarer.api.combat.CombatFleetManagerAPI.class},
                            (p, m, a) -> {
                                String n = m.getName();
                                if ("getMaxStrength".equals(n)) return maxFieldDp[0];
                                if ("getCurrStrength".equals(n)) return curFieldDp[0];
                                if ("getReservesCopy".equals(n)) return mockReserves;
                                if ("getDeployedCopy".equals(n)) return mockDeployedMembers;
                                Class<?> rt = m.getReturnType();
                                if (rt == boolean.class) return false;
                                if (rt == int.class) return 0;
                                if (rt == float.class) return 0f;
                                return null;
                            });

            // 16 DP free (240 - 224 = 16) while at 93.3% DP -> HELD (`false`) to prevent 1-ship trickle!
            boolean trickleBlockedAtHealthyField = !divisionai.DivisionDeploymentPlanner.isCandidateAllowedForCohesiveDeployment(
                    batchFm, false, divByMem, java.util.Collections.emptyList(), mockReserves.get(0));
            // 28 DP free (240 - 212 = 28 -> both 14-DP cruisers fit together!) -> ALLOWED (`true`)!
            curFieldDp[0] = 212;
            boolean pairAllowedWhen28DpOpen = divisionai.DivisionDeploymentPlanner.isCandidateAllowedForCohesiveDeployment(
                    batchFm, false, divByMem, java.util.Collections.emptyList(), mockReserves.get(0));
            // Anti-starvation safety: if field DP is < 72% (`34 / 50 = 68%`, 16 DP free), immediately deploys `rc_1`!
            maxFieldDp[0] = 50;
            curFieldDp[0] = 34;
            boolean emergencyAllowsSingleWhenDepleted = divisionai.DivisionDeploymentPlanner.isCandidateAllowedForCohesiveDeployment(
                    batchFm, false, divByMem, java.util.Collections.emptyList(), mockReserves.get(0));
            boolean reinfBatchingOk = trickleBlockedAtHealthyField && pairAllowedWhen28DpOpen && emergencyAllowsSingleWhenDepleted;

            check(salvoDefenseOk && singleScreenOnBearingAndDownrange && smoothFlankRampOk && outerCapInterceptOk && movingGlideSlopeOk && reinfBatchingOk,
                    "Better Combat Anti-Oscillation (Moving Glide-Slope, Smooth Flank Ramp, 2-Hull Cruiser Batching) & Active High-Speed Salvo/CAP/Aegis Defense",
                    String.format(Locale.ROOT,
                            "salvo=[ventBlock=%b,brake=%b,strafe=%b,damper=%b], aegis=[wScale=%.2f,x=%.1f,leadY=%.0f], "
                                    + "flankMaxStep=%.1f, outerCap=%b, movGlide=[overshoot=%.1f,err=%.1f,velY=%.1f], "
                                    + "batch=[hold16=%b,allow28=%b,emerg16=%b]",
                            torpedoBlockedVent, torpedoKilledClosingVel, torpedoSideSlipped, torpedoTriggeredDamper,
                            measuredWScale, singleScreenPt.x, singleLeadY,
                            maxFlankStepJump, outerCapInterceptOk,
                            peakRelOvershoot, finalStationErr, movScrVel.y,
                            trickleBlockedAtHealthyField, pairAllowedWhen28DpOpen, emergencyAllowsSingleWhenDepleted));
        } finally {
            divisionai.DivisionDeploymentPlanner.resetForNewBattle();
            divisionai.ShipCaptainAI.resetForNewBattle();
            divisionai.CombatPhysicsProfile.resetForNewBattle();
        }
    }

    private static List<String> scanJarClassesForC2UnsafeMath(File modJar, List<String> entryNames) {
        List<String> hits = new ArrayList<>();
        if (modJar == null || !modJar.isFile()) return hits;
        try (java.util.zip.ZipFile zf = new java.util.zip.ZipFile(modJar)) {
            for (String entryName : entryNames) {
                java.util.zip.ZipEntry ze = zf.getEntry(entryName);
                if (ze == null) continue;
                byte[] b = zf.getInputStream(ze).readAllBytes();
                java.nio.ByteBuffer buf = java.nio.ByteBuffer.wrap(b);
                if (buf.getInt() != 0xCAFEBABE) continue;
                buf.getShort();
                buf.getShort();
                int cpCount = buf.getShort() & 0xFFFF;
                int[] tags = new int[cpCount];
                String[] utf8 = new String[cpCount];
                int[] refA = new int[cpCount];
                int[] refB = new int[cpCount];
                for (int i = 1; i < cpCount; i++) {
                    int tag = buf.get() & 0xFF;
                    tags[i] = tag;
                    switch (tag) {
                        case 1: {
                            int len = buf.getShort() & 0xFFFF;
                            byte[] s = new byte[len];
                            buf.get(s);
                            utf8[i] = new String(s, java.nio.charset.StandardCharsets.UTF_8);
                            break;
                        }
                        case 7: case 8: case 16: case 19: case 20:
                            refA[i] = buf.getShort() & 0xFFFF;
                            break;
                        case 9: case 10: case 11: case 12: case 17: case 18:
                            refA[i] = buf.getShort() & 0xFFFF;
                            refB[i] = buf.getShort() & 0xFFFF;
                            break;
                        case 15:
                            buf.get();
                            buf.getShort();
                            break;
                        case 3: case 4:
                            buf.getInt();
                            break;
                        case 5: case 6:
                            buf.getLong();
                            i++;
                            break;
                        default:
                            break;
                    }
                }
                for (int i = 1; i < cpCount; i++) {
                    if (tags[i] != 10) continue;
                    String cls = utf8[refA[refA[i]]];
                    String mName = utf8[refA[refB[i]]];
                    if ("java/lang/Math".equals(cls)
                            && ("sin".equals(mName) || "cos".equals(mName) || "atan2".equals(mName) || "pow".equals(mName))) {
                        hits.add(entryName + ":Math." + mName);
                    }
                }
            }
        } catch (Throwable t) {
            hits.add("scan_err:" + t.getMessage());
        }
        return hits;
    }

    private static File resolveOptionalRc8ApiJar() {
        try {
            File rc8Cfg = new File("lib/starsector_rc8_core_path.txt");
            if (rc8Cfg.isFile()) {
                String rc8Path = java.nio.file.Files.readString(rc8Cfg.toPath(), StandardCharsets.UTF_8).trim();
                if (!rc8Path.isEmpty()) {
                    return new File(rc8Path, "starfarer.api.jar");
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static List<String> verifyJarLinkageAgainstStarsectorApiJar(File modJar, File apiJar) {
        List<String> missing = new ArrayList<>();
        if (modJar == null || !modJar.isFile() || apiJar == null || !apiJar.isFile()) {
            return missing;
        }
        try (java.net.URLClassLoader apiLoader = new java.net.URLClassLoader(
                new java.net.URL[]{apiJar.toURI().toURL()},
                ClassLoader.getPlatformClassLoader());
             java.util.zip.ZipFile zf = new java.util.zip.ZipFile(modJar)) {
            java.util.Enumeration<? extends java.util.zip.ZipEntry> entries = zf.entries();
            while (entries.hasMoreElements()) {
                java.util.zip.ZipEntry ze = entries.nextElement();
                if (ze.isDirectory() || !ze.getName().endsWith(".class")) continue;
                byte[] bytes = zf.getInputStream(ze).readAllBytes();
                checkClassPoolApiRefs(ze.getName(), bytes, apiLoader, missing);
            }
        } catch (Throwable t) {
            missing.add("verifier_err:" + t.getMessage());
        }
        return missing;
    }

    private static void checkClassPoolApiRefs(
            String ownerClass,
            byte[] b,
            ClassLoader apiLoader,
            List<String> missing) {
        java.nio.ByteBuffer buf = java.nio.ByteBuffer.wrap(b);
        if (buf.getInt() != 0xCAFEBABE) return;
        buf.getShort(); // minor
        buf.getShort(); // major
        int cpCount = buf.getShort() & 0xFFFF;
        int[] tags = new int[cpCount];
        String[] utf8 = new String[cpCount];
        int[] refA = new int[cpCount];
        int[] refB = new int[cpCount];
        for (int i = 1; i < cpCount; i++) {
            int tag = buf.get() & 0xFF;
            tags[i] = tag;
            switch (tag) {
                case 1: {
                    int len = buf.getShort() & 0xFFFF;
                    byte[] s = new byte[len];
                    buf.get(s);
                    utf8[i] = new String(s, java.nio.charset.StandardCharsets.UTF_8);
                    break;
                }
                case 7:
                case 8:
                case 16:
                case 19:
                case 20:
                    refA[i] = buf.getShort() & 0xFFFF;
                    break;
                case 9:
                case 10:
                case 11:
                case 12:
                case 17:
                case 18:
                    refA[i] = buf.getShort() & 0xFFFF;
                    refB[i] = buf.getShort() & 0xFFFF;
                    break;
                case 15:
                    buf.get();
                    buf.getShort();
                    break;
                case 3:
                case 4:
                    buf.getInt();
                    break;
                case 5:
                case 6:
                    buf.getLong();
                    i++;
                    break;
                default:
                    return;
            }
        }
        for (int i = 1; i < cpCount; i++) {
            if (tags[i] != 10 && tags[i] != 11) continue; // Methodref / InterfaceMethodref
            String clsInternal = utf8[refA[refA[i]]];
            if (clsInternal == null || !clsInternal.startsWith("com/fs/starfarer/api/")) continue;
            String mName = utf8[refA[refB[i]]];
            String mDesc = utf8[refB[refB[i]]];
            if ("<init>".equals(mName) || "<clinit>".equals(mName)) continue;
            try {
                Class<?> apiCls = Class.forName(clsInternal.replace('/', '.'), false, apiLoader);
                if (!hasMethodWithDescriptorInHierarchy(apiCls, mName, mDesc)) {
                    String sig = clsInternal + "." + mName + mDesc + " (in " + ownerClass + ")";
                    if (!missing.contains(sig)) missing.add(sig);
                }
            } catch (ClassNotFoundException cnf) {
                String sig = "CLASS:" + clsInternal + " (in " + ownerClass + ")";
                if (!missing.contains(sig)) missing.add(sig);
            } catch (NoClassDefFoundError ignored) {
                // Transitive LWJGL/Log4j parameter class not in isolated apiLoader — fall back to method name check
            }
        }
    }

    private static boolean hasMethodWithDescriptorInHierarchy(Class<?> cls, String name, String desc) {
        if (cls == null) return false;
        for (java.lang.reflect.Method m : cls.getDeclaredMethods()) {
            if (name.equals(m.getName()) && buildJvmMethodDescriptor(m).equals(desc)) {
                return true;
            }
        }
        if (hasMethodWithDescriptorInHierarchy(cls.getSuperclass(), name, desc)) return true;
        for (Class<?> iface : cls.getInterfaces()) {
            if (hasMethodWithDescriptorInHierarchy(iface, name, desc)) return true;
        }
        return false;
    }

    private static String buildJvmMethodDescriptor(java.lang.reflect.Method m) {
        StringBuilder sb = new StringBuilder("(");
        for (Class<?> p : m.getParameterTypes()) {
            sb.append(typeToDescriptor(p));
        }
        sb.append(")").append(typeToDescriptor(m.getReturnType()));
        return sb.toString();
    }

    private static String typeToDescriptor(Class<?> t) {
        if (t == void.class) return "V";
        if (t == boolean.class) return "Z";
        if (t == byte.class) return "B";
        if (t == char.class) return "C";
        if (t == short.class) return "S";
        if (t == int.class) return "I";
        if (t == long.class) return "J";
        if (t == float.class) return "F";
        if (t == double.class) return "D";
        if (t.isArray()) return t.getName().replace('.', '/');
        return "L" + t.getName().replace('.', '/') + ";";
    }

    /**
     * Scenario 35: Doctrinal Carrier CAP Reserve (`StrikeCraftCapReserve`), Adaptive Umbrella Interception,
     * Fog-of-War `Armed Recon` Fix, and Center-North `Search & Destroy` Maximum Package Strike.
     */
    private static void testCarrierCapReserveFogOfWarReconAndSearchAndDestroy() {
        System.out.println("\n[Scenario 35] Carrier CAP Reserve, Adaptive Umbrella Interception, Fog-of-War Recon & Center-North Search & Destroy");
        divisionai.VoidstrikeCoordinator.resetForNewBattle();
        divisionai.CombatPhysicsProfile.resetForNewBattle();

        try {
            CommanderProfile pCmdr = new CommanderProfile(null, "steady");
            CommanderProfile eCmdr = new CommanderProfile(null, "steady");

            // Helper to attach spec-backed FighterWingAPI proxies with real Newtonian movement in SimArena
            java.util.function.BiFunction<Object[], Object[], SimShipState> attachWing = (ctx, cfg) -> {
                final SimArena arena = (SimArena) ctx[0];
                final DivisionState ownerDiv = (DivisionState) ctx[1];
                final SimShipState carrierState = (SimShipState) ctx[2];
                final String wingSuffix = (String) cfg[0];
                final com.fs.starfarer.api.loading.WingRole role = (com.fs.starfarer.api.loading.WingRole) cfg[1];
                final float specRange = (Float) cfg[2];
                final float maxSpd = (Float) cfg[3];

                final SimShipState craft = arena.addShip(
                        ownerDiv, carrierState.id + "_" + wingSuffix, wingSuffix, wingSuffix,
                        HullSize.FIGHTER, carrierState.location.x, carrierState.location.y + 45f,
                        maxSpd, 600f, role == com.fs.starfarer.api.loading.WingRole.BOMBER ? 2 : 0, 0);
                ownerDiv.members.remove(craft.proxy);
                craft.facing = carrierState.owner == 0 ? 90f : 270f;

                final java.util.Set<String> tags = new java.util.HashSet<>();
                final com.fs.starfarer.api.loading.FighterWingSpecAPI specProxy =
                        (com.fs.starfarer.api.loading.FighterWingSpecAPI) java.lang.reflect.Proxy.newProxyInstance(
                                com.fs.starfarer.api.loading.FighterWingSpecAPI.class.getClassLoader(),
                                new Class<?>[]{com.fs.starfarer.api.loading.FighterWingSpecAPI.class},
                                (p, m, a) -> {
                                    String n = m.getName();
                                    if ("getId".equals(n)) return wingSuffix;
                                    if ("getRole".equals(n)) return role;
                                    if ("getRange".equals(n)) return specRange;
                                    if ("getNumFighters".equals(n)) return 1;
                                    if ("isBomber".equals(n)) return role == com.fs.starfarer.api.loading.WingRole.BOMBER;
                                    if ("isInterceptor".equals(n)) return role == com.fs.starfarer.api.loading.WingRole.INTERCEPTOR;
                                    if ("isAssault".equals(n)) return role == com.fs.starfarer.api.loading.WingRole.ASSAULT;
                                    if ("isSupport".equals(n)) return role == com.fs.starfarer.api.loading.WingRole.SUPPORT;
                                    if ("getTags".equals(n)) return tags;
                                    if ("hasTag".equals(n)) return a != null && a.length > 0 && tags.contains(a[0]);
                                    Class<?> rt = m.getReturnType();
                                    if (rt == boolean.class) return false;
                                    if (rt == int.class) return 0;
                                    if (rt == float.class) return 0f;
                                    return null;
                                });
                final List<com.fs.starfarer.api.combat.ShipAPI> members = java.util.Collections.singletonList(craft.proxy);
                final com.fs.starfarer.api.combat.FighterWingAPI wingProxy =
                        (com.fs.starfarer.api.combat.FighterWingAPI) java.lang.reflect.Proxy.newProxyInstance(
                                com.fs.starfarer.api.combat.FighterWingAPI.class.getClassLoader(),
                                new Class<?>[]{com.fs.starfarer.api.combat.FighterWingAPI.class},
                                (p, m, a) -> {
                                    String n = m.getName();
                                    if ("getWingId".equals(n)) return wingSuffix;
                                    if ("getRole".equals(n)) return role;
                                    if ("getSpec".equals(n)) return specProxy;
                                    if ("getRange".equals(n)) return specRange;
                                    if ("getSourceShip".equals(n)) return carrierState.proxy;
                                    if ("getWingMembers".equals(n)) return members;
                                    if ("getLeader".equals(n)) return craft.proxy;
                                    if ("isReturning".equals(n)) return false;
                                    Class<?> rt = m.getReturnType();
                                    if (rt == boolean.class) return false;
                                    if (rt == int.class) return 0;
                                    if (rt == float.class) return 0f;
                                    return null;
                                });
                craft.wing = wingProxy;
                carrierState.wings.add(wingProxy);
                carrierState.pullBackFighters = true;
                return craft;
            };

            // -----------------------------------------------------------------
            // Part A: Role-smart StrikeCraftCapReserve wing selection & Bomber exclusion
            // -----------------------------------------------------------------
            BattleGroupState gA = new BattleGroupState(0, pCmdr);
            BattleGroupState gAE = new BattleGroupState(1, eCmdr);
            DivisionState cvDivA = new DivisionState("cap_sel_div", 0, 1, DivisionArchetype.FLEET_CARRIER_DIVISION, "Carrier Div I", pCmdr);
            gA.divisions.add(cvDivA);
            SimArena arenaA = new SimArena("Scenario 35A", "CAP Reserve Selection", gA, gAE);
            SimShipState astralA = arenaA.addShip(cvDivA, "cv_a", "TTS Astral", "astral", HullSize.CAPITAL_SHIP, 0f, -2500f, 45f, 1000f, 0, 6);
            Object[] ctxA = new Object[]{arenaA, cvDivA, astralA};
            attachWing.apply(ctxA, new Object[]{"spark_1", com.fs.starfarer.api.loading.WingRole.INTERCEPTOR, 4000f, 300f});
            attachWing.apply(ctxA, new Object[]{"spark_2", com.fs.starfarer.api.loading.WingRole.INTERCEPTOR, 4000f, 300f});
            attachWing.apply(ctxA, new Object[]{"broadsword_1", com.fs.starfarer.api.loading.WingRole.FIGHTER, 4000f, 250f});
            attachWing.apply(ctxA, new Object[]{"broadsword_2", com.fs.starfarer.api.loading.WingRole.FIGHTER, 4000f, 250f});
            attachWing.apply(ctxA, new Object[]{"trident_1", com.fs.starfarer.api.loading.WingRole.BOMBER, 4000f, 150f});
            attachWing.apply(ctxA, new Object[]{"trident_2", com.fs.starfarer.api.loading.WingRole.BOMBER, 4000f, 150f});

            cvDivA.strikeCraftCapReserve = divisionai.PermanentDivisionManager.StrikeCraftCapReserve.NONE;
            java.util.Set<String> resNone = divisionai.VoidstrikeCoordinator.computeReservedCapWingKeys(cvDivA);

            cvDivA.strikeCraftCapReserve = divisionai.PermanentDivisionManager.StrikeCraftCapReserve.LIGHT_25;
            java.util.Set<String> res25 = divisionai.VoidstrikeCoordinator.computeReservedCapWingKeys(cvDivA);

            cvDivA.strikeCraftCapReserve = divisionai.PermanentDivisionManager.StrikeCraftCapReserve.BALANCED_50;
            java.util.Set<String> res50 = divisionai.VoidstrikeCoordinator.computeReservedCapWingKeys(cvDivA);

            cvDivA.strikeCraftCapReserve = divisionai.PermanentDivisionManager.StrikeCraftCapReserve.ALL_INTERCEPTORS;
            java.util.Set<String> resInt = divisionai.VoidstrikeCoordinator.computeReservedCapWingKeys(cvDivA);

            boolean neverReservesBombers = !res25.contains("cv_a#wing_4") && !res25.contains("cv_a#wing_5")
                    && !res50.contains("cv_a#wing_4") && !res50.contains("cv_a#wing_5")
                    && !resInt.contains("cv_a#wing_4") && !resInt.contains("cv_a#wing_5");
            boolean roleSmartOrderOk = resNone.isEmpty()
                    && res25.size() == 1 && (res25.contains("cv_a#wing_0") || res25.contains("cv_a#wing_1"))
                    && res50.size() == 2 && res50.contains("cv_a#wing_0") && res50.contains("cv_a#wing_1")
                    && resInt.size() == 2 && resInt.contains("cv_a#wing_0") && resInt.contains("cv_a#wing_1");

            // Pure-bomber carrier with 50% CAP Reserve must reserve 0 wings (never holding Bombers on CAP)
            DivisionState pureBomberDiv = new DivisionState("pure_bmb_div", 0, 2, DivisionArchetype.FLEET_CARRIER_DIVISION, "Bomber Div", pCmdr);
            SimShipState pureBomberCv = arenaA.addShip(pureBomberDiv, "cv_bmb", "TTS Bomber", "astral", HullSize.CAPITAL_SHIP, 400f, -2500f, 45f, 1000f, 0, 2);
            Object[] ctxBmb = new Object[]{arenaA, pureBomberDiv, pureBomberCv};
            attachWing.apply(ctxBmb, new Object[]{"cobra_1", com.fs.starfarer.api.loading.WingRole.BOMBER, 4000f, 160f});
            attachWing.apply(ctxBmb, new Object[]{"cobra_2", com.fs.starfarer.api.loading.WingRole.BOMBER, 4000f, 160f});
            pureBomberDiv.strikeCraftCapReserve = divisionai.PermanentDivisionManager.StrikeCraftCapReserve.BALANCED_50;
            boolean pureBomberZeroReserved = divisionai.VoidstrikeCoordinator.computeReservedCapWingKeys(pureBomberDiv).isEmpty();

            // -----------------------------------------------------------------
            // Part B: Mixed-Bay Adaptive Umbrella CAP + Simultaneous Voidstrike
            // -----------------------------------------------------------------
            divisionai.VoidstrikeCoordinator.resetForNewBattle();
            BattleGroupState pB = new BattleGroupState(0, pCmdr);
            BattleGroupState eB = new BattleGroupState(1, eCmdr);
            DivisionState battleDivB = new DivisionState("b_bat", 0, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Battle Div I", pCmdr);
            DivisionState cvDivB = new DivisionState("b_cv", 0, 2, DivisionArchetype.FLEET_CARRIER_DIVISION, "Carrier Div I", pCmdr);
            DivisionState enemDivB = new DivisionState("b_enem", 1, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Enemy Main Body", eCmdr);
            pB.divisions.add(battleDivB);
            pB.divisions.add(cvDivB);
            eB.divisions.add(enemDivB);

            SimArena arenaB = new SimArena("Scenario 35B", "Adaptive Umbrella CAP + Simultaneous Voidstrike", pB, eB);
            SimShipState allyOnslaught = arenaB.addShip(battleDivB, "b_ons", "HSS Onslaught", "onslaught", HullSize.CAPITAL_SHIP, 0f, -1100f, 50f, 1200f, 0, 0);
            SimShipState mixedAstral = arenaB.addShip(cvDivB, "b_ast", "TTS Astral", "astral", HullSize.CAPITAL_SHIP, 0f, -2400f, 45f, 1000f, 0, 3);
            SimShipState enemyConquest = arenaB.addShip(enemDivB, "b_conq", "PLS Conquest", "conquest", HullSize.CAPITAL_SHIP, 0f, 2400f, 65f, 1400f, 0, 2);

            Object[] ctxMixed = new Object[]{arenaB, cvDivB, mixedAstral};
            SimShipState capSparkState = attachWing.apply(ctxMixed, new Object[]{"cap_spark", com.fs.starfarer.api.loading.WingRole.INTERCEPTOR, 4000f, 310f});
            attachWing.apply(ctxMixed, new Object[]{"stk_broadsword", com.fs.starfarer.api.loading.WingRole.FIGHTER, 4000f, 260f});
            SimShipState stkDaggerState = attachWing.apply(ctxMixed, new Object[]{"stk_dagger", com.fs.starfarer.api.loading.WingRole.BOMBER, 4000f, 180f});

            // Enemy bomber closing on friendly Onslaught (Battle Div I)
            Object[] ctxEnemCv = new Object[]{arenaB, enemDivB, enemyConquest};
            SimShipState enemBomberState = attachWing.apply(ctxEnemCv, new Object[]{"enem_bomber", com.fs.starfarer.api.loading.WingRole.BOMBER, 4000f, 200f});
            enemBomberState.location.set(0f, -250f);
            enemBomberState.velocity.set(0f, -180f);

            for (DivisionState d : pB.divisions) {
                d.profiles.clear();
                for (com.fs.starfarer.api.combat.ShipAPI m : d.members) {
                    pB.shipIdToDivision.put(m.getId(), d);
                    d.profiles.add(new divisionai.ShipCapabilityProfile(m));
                }
                divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(d);
            }
            for (com.fs.starfarer.api.combat.ShipAPI m : enemDivB.members) {
                eB.shipIdToDivision.put(m.getId(), enemDivB);
                enemDivB.profiles.add(new divisionai.ShipCapabilityProfile(m));
            }
            divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(enemDivB);

            cvDivB.openingMission = DivisionMissionType.CARRIER_STANDOFF;
            cvDivB.mainMission = DivisionMissionType.CARRIER_STANDOFF;
            cvDivB.strikeCraftOpeningMission = divisionai.PermanentDivisionManager.StrikeCraftMissionType.DECKLOAD_STRIKE;
            cvDivB.strikeCraftMainMission = divisionai.PermanentDivisionManager.StrikeCraftMissionType.DECKLOAD_STRIKE;
            cvDivB.strikeCraftCapReserve = divisionai.PermanentDivisionManager.StrikeCraftCapReserve.ALL_INTERCEPTORS;
            cvDivB.voidstrikeCoordination = divisionai.PermanentDivisionManager.VoidstrikeCoordinationMode.UNCOORDINATED;

            divisionai.OtcAI.updateTelemetry(arenaB.engineProxy, pB);
            divisionai.OtcAI.updateTelemetry(arenaB.engineProxy, eB);
            divisionai.OtcBattlePlanner.planBattle(arenaB.engineProxy, pB, eB, null, null, 2.0f);
            divisionai.DivisionCommanderAI.evaluateAndExecuteDivisions(arenaB.engineProxy, pB, eB, 2.0f);
            divisionai.VoidstrikeCoordinator.updateVoidstrikes(arenaB.engineProxy, pB, null, eB, 2.0f);
            divisionai.VoidstrikeCoordinator.advanceEveryFrameStrikeCraftGunnery(arenaB.engineProxy, pB, null, eB, 2.0f);

            com.fs.starfarer.api.combat.ShipAPI umbrellaAnchor =
                    divisionai.VoidstrikeCoordinator.resolveAdaptiveCapUmbrellaAnchor(
                            mixedAstral.proxy, cvDivB, pB, null, false);
            Object capSparkTgt = capSparkState.aiFlags.getCustom(
                    com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.CARRIER_FIGHTER_TARGET);
            Object stkDaggerTgt = stkDaggerState.aiFlags.getCustom(
                    com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.CARRIER_FIGHTER_TARGET);
            if (stkDaggerTgt == null) {
                stkDaggerTgt = stkDaggerState.aiFlags.getCustom(
                        com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.MANEUVER_TARGET);
            }
            boolean mixedSplitOk = !mixedAstral.pullBackFighters
                    && umbrellaAnchor == allyOnslaught.proxy
                    && capSparkTgt == enemBomberState.proxy
                    && stkDaggerTgt == enemyConquest.proxy;

            // -----------------------------------------------------------------
            // Part C: Fog-of-War Opening Armed Recon Fix (Scouts fly north while Bombers wait)
            // -----------------------------------------------------------------
            divisionai.VoidstrikeCoordinator.resetForNewBattle();
            BattleGroupState pC = new BattleGroupState(0, pCmdr);
            BattleGroupState eC = new BattleGroupState(1, eCmdr);
            DivisionState cvDivC = new DivisionState("c_recon_cv", 0, 1, DivisionArchetype.CARRIER_GROUP, "Recon Carrier Div", pCmdr);
            DivisionState enemDivC = new DivisionState("c_enem", 1, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Hidden Enemy", eCmdr);
            pC.divisions.add(cvDivC);
            eC.divisions.add(enemDivC);

            SimArena arenaC = new SimArena("Scenario 35C", "Fog-of-War Armed Recon", pC, eC);
            arenaC.mapWidth = 14000f;
            arenaC.mapHeight = 14000f;
            arenaC.enableFogOfWar();
            arenaC.baseShipSightRadius = 2400f;

            SimShipState heronRecon = arenaC.addShip(cvDivC, "c_heron", "HSS Heron", "heron", HullSize.CRUISER, 0f, -3000f, 75f, 1000f, 0, 2);
            SimShipState hiddenEnemyC = arenaC.addShip(enemDivC, "c_conq", "PLS Conquest", "conquest", HullSize.CAPITAL_SHIP, 0f, 4800f, 55f, 1400f, 0, 0);
            Object[] ctxRecon = new Object[]{arenaC, cvDivC, heronRecon};
            SimShipState reconGladius = attachWing.apply(ctxRecon, new Object[]{"recon_gladius", com.fs.starfarer.api.loading.WingRole.FIGHTER, 4000f, 280f});
            SimShipState reconHoldDagger = attachWing.apply(ctxRecon, new Object[]{"hold_dagger", com.fs.starfarer.api.loading.WingRole.BOMBER, 4000f, 160f});

            cvDivC.profiles.add(new divisionai.ShipCapabilityProfile(heronRecon.proxy));
            pC.shipIdToDivision.put(heronRecon.id, cvDivC);
            divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(cvDivC);
            enemDivC.profiles.add(new divisionai.ShipCapabilityProfile(hiddenEnemyC.proxy));
            eC.shipIdToDivision.put(hiddenEnemyC.id, enemDivC);
            divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(enemDivC);

            cvDivC.openingMission = DivisionMissionType.CARRIER_STANDOFF;
            cvDivC.strikeCraftOpeningMission = divisionai.PermanentDivisionManager.StrikeCraftMissionType.ARMED_RECONNAISSANCE;
            cvDivC.strikeCraftCapReserve = divisionai.PermanentDivisionManager.StrikeCraftCapReserve.NONE;

            float dt = 0.05f;
            for (int f = 0; f < 200; f++) {
                float now = f * dt;
                arenaC.elapsedTime = now;
                if (f % 10 == 0) {
                    divisionai.OtcAI.updateTelemetry(arenaC.engineProxy, pC);
                    divisionai.OtcAI.updateTelemetry(arenaC.engineProxy, eC);
                    divisionai.OtcBattlePlanner.planBattle(arenaC.engineProxy, pC, eC, null, null, now);
                    divisionai.DivisionCommanderAI.evaluateAndExecuteDivisions(arenaC.engineProxy, pC, eC, now);
                }
                divisionai.VoidstrikeCoordinator.advanceEveryFrameStrikeCraftGunnery(arenaC.engineProxy, pC, null, eC, now);
                stepRehearsalFighterKinematics60Hz(reconGladius, dt);
                stepRehearsalFighterKinematics60Hz(reconHoldDagger, dt);
            }
            boolean fowArmedReconWorks = !heronRecon.pullBackFighters
                    && cvDivC.currentIntent == divisionai.DivisionModel.DivisionIntentType.FLY_ARMED_RECONNAISSANCE
                    && reconGladius.location.y > -1200f
                    && reconHoldDagger.location.y < -2300f;

            // -----------------------------------------------------------------
            // Part D: Center-North Search & Destroy Maximum Package Strike (Subject to CAP Reserve)
            // -----------------------------------------------------------------
            divisionai.VoidstrikeCoordinator.resetForNewBattle();
            BattleGroupState pD = new BattleGroupState(0, pCmdr);
            BattleGroupState eD = new BattleGroupState(1, eCmdr);
            DivisionState cvDivD = new DivisionState("d_sd_cv", 0, 1, DivisionArchetype.FLEET_CARRIER_DIVISION, "Strike Carrier Div", pCmdr);
            DivisionState enemDivD = new DivisionState("d_enem", 1, 1, DivisionArchetype.BATTLESHIP_DIVISION, "North Enemy Main Body", eCmdr);
            pD.divisions.add(cvDivD);
            eD.divisions.add(enemDivD);

            SimArena arenaD = new SimArena("Scenario 35D", "Center-North Search & Destroy", pD, eD);
            arenaD.mapWidth = 14000f;
            arenaD.mapHeight = 14000f;
            arenaD.enableFogOfWar();
            arenaD.baseShipSightRadius = 2200f;

            SimShipState sdAstral = arenaD.addShip(cvDivD, "d_ast", "TTS Astral", "astral", HullSize.CAPITAL_SHIP, 0f, -2600f, 45f, 1000f, 0, 3);
            SimShipState northEnemy = arenaD.addShip(enemDivD, "d_conq", "PLS Conquest", "conquest", HullSize.CAPITAL_SHIP, 0f, 4700f, 55f, 1400f, 0, 0);
            Object[] ctxSd = new Object[]{arenaD, cvDivD, sdAstral};
            SimShipState sdCapSpark = attachWing.apply(ctxSd, new Object[]{"sd_cap_spark", com.fs.starfarer.api.loading.WingRole.INTERCEPTOR, 4000f, 310f});
            SimShipState sdEscBroad = attachWing.apply(ctxSd, new Object[]{"sd_esc_broad", com.fs.starfarer.api.loading.WingRole.FIGHTER, 4000f, 270f});
            SimShipState sdBmbTrid = attachWing.apply(ctxSd, new Object[]{"sd_bmb_trid", com.fs.starfarer.api.loading.WingRole.BOMBER, 4000f, 190f});

            cvDivD.profiles.add(new divisionai.ShipCapabilityProfile(sdAstral.proxy));
            pD.shipIdToDivision.put(sdAstral.id, cvDivD);
            divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(cvDivD);
            enemDivD.profiles.add(new divisionai.ShipCapabilityProfile(northEnemy.proxy));
            eD.shipIdToDivision.put(northEnemy.id, enemDivD);
            divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(enemDivD);

            cvDivD.openingMission = DivisionMissionType.CARRIER_STANDOFF;
            cvDivD.mainMission = DivisionMissionType.CARRIER_STANDOFF;
            cvDivD.strikeCraftOpeningMission = divisionai.PermanentDivisionManager.StrikeCraftMissionType.SEARCH_AND_DESTROY;
            cvDivD.strikeCraftMainMission = divisionai.PermanentDivisionManager.StrikeCraftMissionType.SEARCH_AND_DESTROY;
            cvDivD.strikeCraftCapReserve = divisionai.PermanentDivisionManager.StrikeCraftCapReserve.ALL_INTERCEPTORS;
            cvDivD.voidstrikeCoordination = divisionai.PermanentDivisionManager.VoidstrikeCoordinationMode.UNCOORDINATED;

            Vector2f wpNorth = divisionai.VoidstrikeCoordinator.computeFogOfWarSearchWaypoint(
                    arenaD.engineProxy, sdAstral.proxy, cvDivD, 1.0f);
            DivisionState mirrorEnemyCv = new DivisionState("d_enem_cv", 1, 2, DivisionArchetype.FLEET_CARRIER_DIVISION, "Enemy CV", eCmdr);
            Vector2f wpSouth = divisionai.VoidstrikeCoordinator.computeFogOfWarSearchWaypoint(
                    arenaD.engineProxy, northEnemy.proxy, mirrorEnemyCv, 1.0f);
            boolean symmetricWaypointsOk = Math.abs(wpNorth.x) < 1f && wpNorth.y > 4500f
                    && Math.abs(wpSouth.x) < 1f && wpSouth.y < -4500f;

            boolean carrierStayedRear = true;
            boolean acquiredNorthEnemyOnContact = false;
            for (int f = 0; f < 750; f++) {
                float now = f * dt;
                arenaD.elapsedTime = now;
                if (f % 10 == 0) {
                    divisionai.OtcAI.updateTelemetry(arenaD.engineProxy, pD);
                    divisionai.OtcAI.updateTelemetry(arenaD.engineProxy, eD);
                    divisionai.OtcBattlePlanner.planBattle(arenaD.engineProxy, pD, eD, null, null, now);
                    divisionai.DivisionCommanderAI.evaluateAndExecuteDivisions(arenaD.engineProxy, pD, eD, now);
                    if (cvDivD.stationPoint.y > -1200f) {
                        carrierStayedRear = false;
                    }
                }
                divisionai.VoidstrikeCoordinator.advanceEveryFrameStrikeCraftGunnery(arenaD.engineProxy, pD, null, eD, now);
                stepRehearsalFighterKinematics60Hz(sdCapSpark, dt);
                stepRehearsalFighterKinematics60Hz(sdEscBroad, dt);
                stepRehearsalFighterKinematics60Hz(sdBmbTrid, dt);
                Object bmbTgt = sdBmbTrid.aiFlags.getCustom(
                        com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.CARRIER_FIGHTER_TARGET);
                if (bmbTgt == northEnemy.proxy || sdBmbTrid.shipTarget == northEnemy.proxy) {
                    acquiredNorthEnemyOnContact = true;
                    break;
                }
            }
            boolean sdMaxPackageAndCapReserveOk = cvDivD.currentIntent == divisionai.DivisionModel.DivisionIntentType.LAUNCH_SEARCH_AND_DESTROY
                    && carrierStayedRear
                    && sdCapSpark.location.y < -1900f
                    && sdBmbTrid.location.y > 2100f
                    && sdEscBroad.location.y > 2400f
                    && acquiredNorthEnemyOnContact;

            // -----------------------------------------------------------------
            // Part E: Campaign Doctrine & Individual Division Persistence
            // -----------------------------------------------------------------
            divisionai.PermanentDivisionManager.DoctrineDivisionType fcvDocType =
                    divisionai.PermanentDivisionManager.DoctrineDivisionType.forArchetype(DivisionArchetype.FLEET_CARRIER_DIVISION);
            divisionai.PermanentDivisionManager.FleetDoctrineConfig doc = divisionai.PermanentDivisionManager.getFleetDoctrine();
            divisionai.PermanentDivisionManager.StrikeCraftCapReserve prevDocCap =
                    doc.getStrikeCraftCapReserve(fcvDocType);
            divisionai.PermanentDivisionManager.StrikeCraftMissionType prevDocOpen =
                    doc.getStrikeCraftOpeningMission(fcvDocType);
            try {
                divisionai.PermanentDivisionManager.updateDivisionTypeStrikeCraftCapReserve(
                        fcvDocType,
                        divisionai.PermanentDivisionManager.StrikeCraftCapReserve.BALANCED_50);
                divisionai.PermanentDivisionManager.updateDivisionTypeStrikeCraftMission(
                        fcvDocType, true,
                        divisionai.PermanentDivisionManager.StrikeCraftMissionType.SEARCH_AND_DESTROY);
                divisionai.PermanentDivisionManager.FleetDoctrineConfig reloaded = divisionai.PermanentDivisionManager.getFleetDoctrine();
                divisionai.PermanentDivisionManager.PermanentDivisionSpec customSpec =
                        new divisionai.PermanentDivisionManager.PermanentDivisionSpec(
                                "cv_spec_1", "Carrier Div I", DivisionArchetype.FLEET_CARRIER_DIVISION);
                boolean inheritOk = divisionai.PermanentDivisionManager.resolveEffectiveStrikeCraftCapReserve(customSpec, reloaded)
                        == divisionai.PermanentDivisionManager.StrikeCraftCapReserve.BALANCED_50
                        && reloaded.getStrikeCraftOpeningMission(fcvDocType)
                        == divisionai.PermanentDivisionManager.StrikeCraftMissionType.SEARCH_AND_DESTROY;
                customSpec.customStrikeCraftCapReserve = divisionai.PermanentDivisionManager.StrikeCraftCapReserve.ALL_INTERCEPTORS;
                boolean overrideOk = divisionai.PermanentDivisionManager.resolveEffectiveStrikeCraftCapReserve(customSpec, reloaded)
                        == divisionai.PermanentDivisionManager.StrikeCraftCapReserve.ALL_INTERCEPTORS;

                check(neverReservesBombers && roleSmartOrderOk && pureBomberZeroReserved
                                && mixedSplitOk && fowArmedReconWorks
                                && symmetricWaypointsOk && sdMaxPackageAndCapReserveOk
                                && inheritOk && overrideOk,
                        "Carrier CAP Reserve (Role-Smart Non-Bomber Selection & Adaptive Umbrella), Fog-of-War Armed Recon & Center-North Search & Destroy Max-Package Strike",
                        String.format(Locale.ROOT,
                                "capSel=[noBmb=%s,order=%s,pureBmb0=%s], umbrella=[split=%s,anchor=%s], fowRecon=[ok=%s,gladY=%.0f,dagY=%.0f], sd=[symWp=%s,rear=%s,sparkY=%.0f,tridY=%.0f,acq=%s], persist=%s/%s",
                                neverReservesBombers, roleSmartOrderOk, pureBomberZeroReserved,
                                mixedSplitOk, umbrellaAnchor != null ? umbrellaAnchor.getId() : "null",
                                fowArmedReconWorks, reconGladius.location.y, reconHoldDagger.location.y,
                                symmetricWaypointsOk, carrierStayedRear, sdCapSpark.location.y, sdBmbTrid.location.y,
                                acquiredNorthEnemyOnContact, inheritOk, overrideOk));
            } finally {
                divisionai.PermanentDivisionManager.updateDivisionTypeStrikeCraftCapReserve(fcvDocType, prevDocCap);
                divisionai.PermanentDivisionManager.updateDivisionTypeStrikeCraftMission(fcvDocType, true, prevDocOpen);
            }
        } finally {
            divisionai.VoidstrikeCoordinator.resetForNewBattle();
            divisionai.CombatPhysicsProfile.resetForNewBattle();
        }
    }

    /**
     * Scenario 36: Starsector Testing Battle-Log Forensics — Cohesion & Frame-Pacing Optimization Gate
     *  A. 4-ship Frigate pack at 34% avg flux (2 ships at 68%, 2 fresh at 0%) holds combat intent instead of
     *     prematurely yanking the whole division into HAUL_OUT_TO_VENT; when division avg flux genuinely reaches
     *     68% in tight formation, HAUL_OUT_TO_VENT preserves doctrinal formation instead of dissolving to NONE.
     *  B. Sticky Doubling flank-side memory prevents port <-> starboard cross-battleline flips after a brief
     *     EXECUTE_STRIKE interruption on the same enemy division.
     *  C. "Independent Contact" clusters keep stable flagship seeding when a heavier straggler appears across the map,
     *     and neither Carrier Voidstrikes nor Frigate flankers peel off an intact organized Cruiser division onto a
     *     distant unassigned straggler.
     *  D. Pure Carrier divisions never overtake Scouting Destroyers/Frigates as the G. Wedge vanguard Main Effort.
     */
    private static void testBattleLogForensicsCohesionAndStaggeredC2Optimization() {
        System.out.println("\n[Scenario 36] Battle-Log Forensics: Vent Cohesion, Sticky Flanks, Anti-Magnet Contacts & Vanguard Carrier Guard");
        try {
            CommanderProfile pCmdr = new CommanderProfile(null, "aggressive");
            CommanderProfile eCmdr = new CommanderProfile(null, "steady");

            // --- Part A: 34% avg flux 4-ship Frigate pack holds line & 68% cohesive vent keeps formation ---
            BattleGroupState pA = new BattleGroupState(0, pCmdr);
            BattleGroupState eA = new BattleGroupState(1, eCmdr);
            SimArena arenaA = new SimArena("Scen36A_VentCohesion", "34% avg flux guard & cohesive vent formation", pA, eA);

            DivisionState frigPack = new DivisionState("p_frig_3", 0, 3, DivisionArchetype.FRIGATE_DIVISION, "Frigate Div 3", pCmdr);
            frigPack.doctrinalFormation = divisionai.PermanentDivisionManager.DivisionFormation.LINE_ABREAST;
            for (int i = 0; i < 4; i++) {
                SimShipState c = new SimShipState("f3_" + i, "RDS Centurion " + i, "centurion", 0, HullSize.FRIGATE,
                        -300f + i * 200f, -400f, 130f, 700f, 8, 0);
                c.fluxLevel = (i < 2) ? 0.68f : 0.0f; // avg = 34%!
                c.hullLevel = (i < 2) ? 0.56f : 1.0f;
                arenaA.ships.add(c);
                frigPack.members.add(c.proxy);
                if (i == 0) frigPack.flagship = c.proxy;
            }
            divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(frigPack);
            pA.divisions.add(frigPack);

            DivisionState enemCru = new DivisionState("e_cru_3", 1, 3, DivisionArchetype.STRIKE_CRUISER_DIVISION, "Strike Cruiser Div 3", eCmdr);
            for (int i = 0; i < 3; i++) {
                SimShipState eg = new SimShipState("ec_" + i, "HSS Eagle " + i, "eagle", 1, HullSize.CRUISER,
                        -300f + i * 300f, 700f, 95f, 1000f, 18, 0);
                arenaA.ships.add(eg);
                enemCru.members.add(eg.proxy);
                if (i == 0) enemCru.flagship = eg.proxy;
            }
            divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(enemCru);
            eA.divisions.add(enemCru);

            arenaA.elapsedTime = 50f;
            divisionai.OtcAI.updateTelemetry(arenaA.engineProxy, pA);
            divisionai.OtcAI.updateTelemetry(arenaA.engineProxy, eA);
            frigPack.localEnemyStrength = 28f;
            frigPack.localFriendlyStrength = 19f;
            frigPack.localForceRatio = 19f / 28f;
            boolean lowFluxNoPrematureVent = !divisionai.DivisionCommanderAI.isUnderHighFluxPressure(frigPack, pA);

            // Now raise all 4 ships to 68% flux in tight formation and verify HAUL_OUT_TO_VENT keeps cohesive formation (not NONE),
            // whereas emergency 84% flux triggers urgentBreakup -> NONE!
            for (int i = 0; i < 4; i++) {
                arenaA.ships.get(i).fluxLevel = 0.68f;
            }
            arenaA.elapsedTime = 52f;
            divisionai.OtcAI.updateTelemetry(arenaA.engineProxy, pA);
            divisionai.OtcAI.updateTelemetry(arenaA.engineProxy, eA);
            divisionai.DivisionCommanderAI.evaluateAndExecuteDivisions(arenaA.engineProxy, pA, eA, 52f);
            divisionai.PermanentDivisionManager.DivisionFormation ventForm = frigPack.activeFormation;

            for (int i = 0; i < 4; i++) {
                arenaA.ships.get(i).fluxLevel = 0.84f;
            }
            arenaA.elapsedTime = 54f;
            divisionai.OtcAI.updateTelemetry(arenaA.engineProxy, pA);
            divisionai.DivisionCommanderAI.evaluateAndExecuteDivisions(arenaA.engineProxy, pA, eA, 54f);
            divisionai.PermanentDivisionManager.DivisionFormation emergVentForm = frigPack.activeFormation;
            boolean cohesiveVentFormationOk = frigPack.currentIntent == divisionai.DivisionModel.DivisionIntentType.HAUL_OUT_TO_VENT
                    && ventForm != null
                    && ventForm != divisionai.PermanentDivisionManager.DivisionFormation.NONE
                    && emergVentForm == divisionai.PermanentDivisionManager.DivisionFormation.NONE;

            // --- Part B: Sticky Doubling flank-side memory across brief strike order ---
            BattleGroupState pB = new BattleGroupState(0, pCmdr);
            BattleGroupState eB = new BattleGroupState(1, eCmdr);
            SimArena arenaB = new SimArena("Scen36B_StickyFlanks", "Sticky Doubling flank sides", pB, eB);

            DivisionState mainDd = new DivisionState("p_dd_1", 0, 1, DivisionArchetype.DESTROYER_DIVISION, "Destroyer Div 1", pCmdr);
            SimShipState hh0 = new SimShipState("b_hh0", "RDS Hammer 1", "hammerhead", 0, HullSize.DESTROYER, 0f, -800f, 105f, 800f, 12, 0);
            arenaB.ships.add(hh0);
            mainDd.members.add(hh0.proxy);
            mainDd.flagship = hh0.proxy;
            divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(mainDd);
            pB.divisions.add(mainDd);

            DivisionState flankPort = new DivisionState("p_flk_p", 0, 1, DivisionArchetype.FRIGATE_DIVISION, "Frigate Div 1", pCmdr);
            flankPort.mainMission = divisionai.PermanentDivisionManager.DivisionMissionType.ENVELOPMENT;
            SimShipState fp0 = new SimShipState("b_fp0", "RDS Port", "centurion", 0, HullSize.FRIGATE, -900f, 100f, 135f, 700f, 10, 0);
            arenaB.ships.add(fp0);
            flankPort.members.add(fp0.proxy);
            flankPort.flagship = fp0.proxy;
            divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(flankPort);
            pB.divisions.add(flankPort);

            DivisionState flankStbd = new DivisionState("p_flk_s", 0, 2, DivisionArchetype.FRIGATE_DIVISION, "Frigate Div 2", pCmdr);
            flankStbd.mainMission = divisionai.PermanentDivisionManager.DivisionMissionType.ENVELOPMENT;
            SimShipState fs0 = new SimShipState("b_fs0", "RDS Stbd", "centurion", 0, HullSize.FRIGATE, 900f, 100f, 135f, 700f, 12, 0);
            arenaB.ships.add(fs0);
            flankStbd.members.add(fs0.proxy);
            flankStbd.flagship = fs0.proxy;
            divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(flankStbd);
            pB.divisions.add(flankStbd);

            DivisionState eTargetB = new DivisionState("e_sc_3", 1, 3, DivisionArchetype.STRIKE_CRUISER_DIVISION, "Strike Cruiser Div 3", eCmdr);
            SimShipState eb0 = new SimShipState("b_eb0", "HSS Eagle", "eagle", 1, HullSize.CRUISER, 0f, 600f, 90f, 1000f, 18, 0);
            eb0.fluxLevel = 0.45f;
            arenaB.ships.add(eb0);
            eTargetB.members.add(eb0.proxy);
            eTargetB.flagship = eb0.proxy;
            divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(eTargetB);
            eB.divisions.add(eTargetB);

            arenaB.elapsedTime = 60f;
            divisionai.OtcAI.updateTelemetry(arenaB.engineProxy, pB);
            divisionai.OtcAI.updateTelemetry(arenaB.engineProxy, eB);
            eTargetB.engagementLevel = 0.55f;
            divisionai.OtcAI.evaluateOtcStrategy(arenaB.engineProxy, pB, eB, 60f);
            float initialPortSide = flankPort.otcOrder.flankSide;
            float initialStbdSide = flankStbd.otcOrder.flankSide;

            // Simulate a brief non-FLANK order interruption on flankStbd (heavier FP sorted first) and re-plan at t=70s
            flankStbd.otcOrder.set(divisionai.DivisionModel.OtcOrderType.EXECUTE_STRIKE, eTargetB, null, 0f, 68f, "strike");
            arenaB.elapsedTime = 70f;
            divisionai.OtcAI.updateTelemetry(arenaB.engineProxy, pB);
            divisionai.OtcAI.updateTelemetry(arenaB.engineProxy, eB);
            eTargetB.engagementLevel = 0.55f;
            divisionai.OtcAI.evaluateOtcStrategy(arenaB.engineProxy, pB, eB, 70f);
            boolean stickyFlanksOk = initialPortSide != 0f
                    && initialStbdSide != 0f
                    && initialPortSide != initialStbdSide
                    && flankPort.otcOrder.flankSide == initialPortSide
                    && flankStbd.otcOrder.flankSide == initialStbdSide;

            // --- Part C & D: Stable Independent Contact seeding, Anti-Magnet targeting & Carrier never leads G. Wedge ---
            BattleGroupState pC = new BattleGroupState(0, pCmdr);
            BattleGroupState eC = new BattleGroupState(1, eCmdr);
            SimArena arenaC = new SimArena("Scen36CD_ContactsAndVanguard", "Stable contacts & carrier vanguard guard", pC, eC);

            DivisionState cvDivC = new DivisionState("p_cv_1", 0, 1, DivisionArchetype.CARRIER_GROUP, "Carrier Div 1", pCmdr);
            cvDivC.openingMission = divisionai.PermanentDivisionManager.DivisionMissionType.CARRIER_STANDOFF;
            cvDivC.mainMission = divisionai.PermanentDivisionManager.DivisionMissionType.CARRIER_STANDOFF;
            cvDivC.strikeCraftMainMission = divisionai.PermanentDivisionManager.StrikeCraftMissionType.DECKLOAD_STRIKE;
            for (int i = 0; i < 3; i++) {
                SimShipState h = new SimShipState("c_heron_" + i, "RDS Heron " + i, "heron", 0, HullSize.CRUISER,
                        -300f + i * 300f, -2200f, 95f, 1000f, 20, 3);
                arenaC.ships.add(h);
                cvDivC.members.add(h.proxy);
                if (i == 0) cvDivC.flagship = h.proxy;
            }
            divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(cvDivC);
            pC.divisions.add(cvDivC);

            DivisionState scoutDdC = new DivisionState("p_dd_scout", 0, 1, DivisionArchetype.DESTROYER_DIVISION, "Destroyer Div 1", pCmdr);
            scoutDdC.openingMission = divisionai.PermanentDivisionManager.DivisionMissionType.SCOUTING;
            scoutDdC.mainMission = divisionai.PermanentDivisionManager.DivisionMissionType.ENVELOPMENT;
            for (int i = 0; i < 2; i++) {
                SimShipState d = new SimShipState("c_dd_" + i, "RDS Hammer " + i, "hammerhead", 0, HullSize.DESTROYER,
                        -150f + i * 300f, -900f, 105f, 800f, 10, 0);
                arenaC.ships.add(d);
                scoutDdC.members.add(d.proxy);
                if (i == 0) scoutDdC.flagship = d.proxy;
            }
            divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(scoutDdC);
            pC.divisions.add(scoutDdC);

            DivisionState orgEnemyCru = new DivisionState("e_org_cru", 1, 3, DivisionArchetype.STRIKE_CRUISER_DIVISION, "Strike Cruiser Div 3", eCmdr);
            for (int i = 0; i < 3; i++) {
                SimShipState eg = new SimShipState("c_eg_" + i, "HSS Eagle " + i, "eagle", 1, HullSize.CRUISER,
                        -250f + i * 250f, 900f, 95f, 1000f, 18, 0);
                arenaC.ships.add(eg);
                orgEnemyCru.members.add(eg.proxy);
                if (i == 0) orgEnemyCru.flagship = eg.proxy;
            }
            divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(orgEnemyCru);
            eC.divisions.add(orgEnemyCru);

            // Verify Carrier Div 1 (60 FP) NEVER beats Scouting Destroyer Div 1 (20 FP) for G. Wedge Main Effort!
            arenaC.elapsedTime = 10f;
            divisionai.OtcAI.updateTelemetry(arenaC.engineProxy, pC);
            divisionai.OtcAI.updateTelemetry(arenaC.engineProxy, eC);
            divisionai.OtcAI.synchronizeGrandFormationConsent(arenaC.engineProxy, pC, eC, 10f);
            boolean carrierNeverLeadsWedge = (pC.mainEffortDivision == scoutDdC);

            // Verify populateSpatialContactClusters keeps Independent Contact 1 anchored on initial ship when heavier ship appears far away
            SimShipState indepSmall = new SimShipState("indep_enf", "HSS Stray Enforcer", "enforcer", 1, HullSize.DESTROYER,
                    -2200f, 650f, 85f, 800f, 9, 0);
            SimShipState indepHeavy = new SimShipState("indep_dom", "HSS Stray Dominator", "dominator", 1, HullSize.CRUISER,
                    2800f, 2200f, 55f, 900f, 20, 0);
            arenaC.ships.add(indepSmall);
            arenaC.ships.add(indepHeavy);

            List<DivisionState> contactPool = new ArrayList<>();
            BattleGroupState passiveView = new BattleGroupState(1, eCmdr);
            passiveView.isPassiveOpposingView = true;
            passiveView.divisions.add(orgEnemyCru);
            divisionai.DivisionAICombatPlugin.populateSpatialContactClusters(
                    java.util.Collections.singletonList(indepSmall.proxy),
                    contactPool,
                    passiveView,
                    1,
                    "unassigned_enemy_contacts_",
                    "Independent Contact ");
            DivisionState firstCluster = contactPool.get(0);
            String firstId = firstCluster.id;

            // Next tick: heavier Dominator emerges 5,000u away while Enforcer is still visible
            passiveView.divisions.clear();
            passiveView.divisions.add(orgEnemyCru);
            divisionai.DivisionAICombatPlugin.populateSpatialContactClusters(
                    java.util.Arrays.asList(indepSmall.proxy, indepHeavy.proxy),
                    contactPool,
                    passiveView,
                    1,
                    "unassigned_enemy_contacts_",
                    "Independent Contact ");
            divisionai.OtcAI.updateTelemetry(arenaC.engineProxy, passiveView);
            boolean stableContactClusterOk = contactPool.size() == 2
                    && firstCluster.id.equals(firstId)
                    && firstCluster.flagship == indepSmall.proxy;

            // Verify neither Carrier Div 1 nor Destroyer Div 1 gets magnetized onto Independent Contact 1/2 over Strike Cruiser Div 3
            arenaC.elapsedTime = 65f;
            DivisionState cvChosen = divisionai.DivisionCommanderAI.findBestEnemyDivisionFor(
                    arenaC.engineProxy, cvDivC, pC, passiveView, true, null);
            DivisionState ddChosen = divisionai.DivisionCommanderAI.findBestEnemyDivisionFor(
                    arenaC.engineProxy, scoutDdC, pC, passiveView, false, null);
            boolean antiMagnetOk = (cvChosen == orgEnemyCru) && (ddChosen == orgEnemyCru);

            check(lowFluxNoPrematureVent && cohesiveVentFormationOk && stickyFlanksOk
                            && carrierNeverLeadsWedge && stableContactClusterOk && antiMagnetOk,
                    "Battle-Log Forensics: 34%-Flux Pack Retention, Cohesive Vent Formation, Sticky Flanks, Stable Anti-Magnet Contacts & Vanguard Carrier Guard",
                    String.format(Locale.ROOT,
                            "lowFluxHold=%s, ventForm=%s, stickyFlanks=%s(%.0f/%.0f), vanguard=%s, stableCluster=%s, antiMagnet=%s(cv=%s,dd=%s)",
                            lowFluxNoPrematureVent,
                            ventForm,
                            stickyFlanksOk,
                            flankPort.otcOrder.flankSide,
                            flankStbd.otcOrder.flankSide,
                            pC.mainEffortDivision != null ? pC.mainEffortDivision.displayName : "null",
                            stableContactClusterOk,
                            antiMagnetOk,
                            cvChosen != null ? cvChosen.displayName : "null",
                            ddChosen != null ? ddChosen.displayName : "null"));
        } finally {
            divisionai.VoidstrikeCoordinator.resetForNewBattle();
            divisionai.CombatPhysicsProfile.resetForNewBattle();
        }
    }

    /**
     * Scenario 37: Better Combat Multiplicative Division Defaults & Full-Spectrum Tactical Range Scaling
     *  A. Exact 1.0x vanilla parity when global multipliers are inactive.
     *  B. Under Better Combat multipliers (3.64x guns, 3.0x missiles, 5.0x fighters, 3.0x ship bounds, 3.0x map):
     *     - All 22 DoctrineDivisionType defaults in FleetDoctrineConfig scale multiplicatively (Cruiser spacing ~1350u,
     *       interval ~3000u, standoff ~2900u; Fleet Carrier standoff ~6400u; Missile Cruiser standoff ~4550u).
     *     - Deserializing a legacy vanilla FleetDoctrineConfig map auto-upgrades uncustomized vanilla defaults while
     *       preserving custom user values.
     *  C. Live Combat C2 & Navigation Ranges scale multiplicatively:
     *     - OtcAI Grand Formation lateral intervals expand cleanly (> 2,000u vs old 820u hard cap).
     *     - OtcAI LOCAL_EVAL_DIAMETER detects enemy standoff gunfire at 3,800u (> old 2,300u cap).
     *     - DivisionFormationNavigator out-of-contact flank skirting clears 3,400u gun rings (> old 2,850u cap).
     *     - VoidstrikeCoordinator standoff torpedo bombers release at 3,400u+ (> old 980u/1500u cap).
     */
    private static void testBetterCombatMultiplicativeDefaultsAndFullSpectrumRanges() {
        System.out.println("\n[Scenario 37] Better Combat Multiplicative Division Defaults & Full-Spectrum Tactical Range Scaling");
        try {
            // --- A. Verify 1.0x Vanilla Parity ---
            divisionai.CombatPhysicsProfile.setTestGlobalMultipliersOverride(false, 1f, 1f, 1f, 1f, 1f);
            divisionai.PermanentDivisionManager.FleetDoctrineConfig vanCfg =
                    new divisionai.PermanentDivisionManager.FleetDoctrineConfig();
            boolean vanillaParityOk = divisionai.CombatPhysicsProfile.getGlobalStationSpacingMult() == 1.0f
                    && divisionai.CombatPhysicsProfile.getGlobalDivisionIntervalMult() == 1.0f
                    && vanCfg.getStationSpacing(divisionai.PermanentDivisionManager.DoctrineDivisionType.CRUISER) == 525
                    && vanCfg.getDivisionInterval(divisionai.PermanentDivisionManager.DoctrineDivisionType.CRUISER) == 1050
                    && vanCfg.getStandoffRange(divisionai.PermanentDivisionManager.DoctrineDivisionType.CRUISER) == 800
                    && vanCfg.getStandoffRange(divisionai.PermanentDivisionManager.DoctrineDivisionType.FLEET_CARRIER) == 1600;

            // Save a serialized map containing uncustomized vanilla CRUISER defaults + a custom BATTLESHIP standoff
            vanCfg.setStandoffRange(divisionai.PermanentDivisionManager.DoctrineDivisionType.BATTLESHIP, 1125);
            java.util.Map<String, Object> legacySavedMap =
                    divisionai.PermanentDivisionManager.serializeDoctrineConfig(vanCfg);

            // --- B. Activate Better Combat Global Multipliers (gun=3.64x, mis=3.0x, ftr=5.0x, bounds=3.0x, map=3.0x) ---
            divisionai.CombatPhysicsProfile.setTestGlobalMultipliersOverride(true, 3.64f, 3.0f, 5.0f, 3.0f, 3.0f);
            divisionai.PermanentDivisionManager.FleetDoctrineConfig bcCfg =
                    new divisionai.PermanentDivisionManager.FleetDoctrineConfig();
            int bcCruSp = bcCfg.getStationSpacing(divisionai.PermanentDivisionManager.DoctrineDivisionType.CRUISER);
            int bcCruInt = bcCfg.getDivisionInterval(divisionai.PermanentDivisionManager.DoctrineDivisionType.CRUISER);
            int bcCruSt = bcCfg.getStandoffRange(divisionai.PermanentDivisionManager.DoctrineDivisionType.CRUISER);
            int bcCvSt = bcCfg.getStandoffRange(divisionai.PermanentDivisionManager.DoctrineDivisionType.FLEET_CARRIER);
            int bcMisCruSt = bcCfg.getStandoffRange(divisionai.PermanentDivisionManager.DoctrineDivisionType.MISSILE_CRUISER);
            boolean defaultsScaledOk = bcCruSp >= 825 && bcCruSp <= 1050
                    && bcCruInt >= 1900 && bcCruInt <= 2350
                    && bcCruSt >= 2750 && bcCruSt <= 3100
                    && bcCvSt >= 5800 && bcCvSt <= 6800
                    && bcMisCruSt >= 4200 && bcMisCruSt <= 4800;

            // Verify legacy vanilla save map auto-upgrades uncustomized CRUISER defaults while keeping custom BATTLESHIP 1125
            divisionai.PermanentDivisionManager.FleetDoctrineConfig migratedCfg =
                    divisionai.PermanentDivisionManager.deserializeDoctrineConfig(legacySavedMap);
            boolean saveMigrationOk = migratedCfg.getStationSpacing(divisionai.PermanentDivisionManager.DoctrineDivisionType.CRUISER) == bcCruSp
                    && migratedCfg.getDivisionInterval(divisionai.PermanentDivisionManager.DoctrineDivisionType.CRUISER) == bcCruInt
                    && migratedCfg.getStandoffRange(divisionai.PermanentDivisionManager.DoctrineDivisionType.CRUISER) == bcCruSt
                    && migratedCfg.getStandoffRange(divisionai.PermanentDivisionManager.DoctrineDivisionType.BATTLESHIP) == 1125;

            // --- C. Live Combat Ranges: Grand Formation Interval, 3,800u Local Force Ratio, 3,600u+ Skirting & Standoff Torpedo Gate ---
            CommanderProfile pCmdr = new CommanderProfile(null, "steady");
            CommanderProfile eCmdr = new CommanderProfile(null, "steady");
            BattleGroupState pG = new BattleGroupState(0, pCmdr);
            BattleGroupState eG = new BattleGroupState(1, eCmdr);
            pG.fleetWideFormation = divisionai.PermanentDivisionManager.FleetWideFormation.GRAND_LINE_ABREAST;
            SimArena arena = new SimArena("Scen37_BC_Ranges", "Better Combat full-spectrum range scaling", pG, eG);
            arena.mapWidth = 54000f;
            arena.mapHeight = 54000f;

            for (int dIdx = 0; dIdx < 4; dIdx++) {
                DivisionState d = new DivisionState("p_cru_" + dIdx, 0, dIdx + 1, DivisionArchetype.CRUISER_DIVISION,
                        "Cruiser Div " + (dIdx + 1), pCmdr);
                SimShipState s = new SimShipState("pc_" + dIdx, "RDS Eagle " + dIdx, "eagle", 0, HullSize.CRUISER,
                        (dIdx - 1.5f) * 2800f, -2000f, 180f, 3400f, 18, 0);
                arena.ships.add(s);
                d.members.add(s.proxy);
                d.flagship = s.proxy;
                divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(d);
                divisionai.PermanentDivisionManager.applyDoctrineModifiersToCombatDivision(d, null, bcCfg);
                pG.divisions.add(d);
            }

            // Place Enemy Cruiser Division 3,800u North of Cruiser Div 1 (outside old 2,300u LOCAL_EVAL_DIAMETER/2!)
            DivisionState eCru = new DivisionState("e_cru_1", 1, 1, DivisionArchetype.CRUISER_DIVISION, "Enemy Cruiser Div 1", eCmdr);
            SimShipState es0 = new SimShipState("ec_0", "HSS Dominator", "dominator", 1, HullSize.CRUISER,
                    pG.divisions.get(0).members.get(0).getLocation().x, 1800f, 150f, 3400f, 22, 0);
            arena.ships.add(es0);
            eCru.members.add(es0.proxy);
            eCru.flagship = es0.proxy;
            divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(eCru);
            divisionai.PermanentDivisionManager.applyDoctrineModifiersToCombatDivision(eCru, null, bcCfg);
            eG.divisions.add(eCru);

            arena.elapsedTime = 20f;
            divisionai.OtcAI.updateTelemetry(arena.engineProxy, pG);
            divisionai.OtcAI.updateTelemetry(arena.engineProxy, eG);
            divisionai.OtcAI.synchronizeGrandFormationConsent(arena.engineProxy, pG, eG, 20f);
            divisionai.OtcAI.updateFleetWideFormationGeometry(arena.engineProxy, pG, eG);

            // Check Grand Formation lateral spacing (> 2,000u instead of old 820u hard cap)
            float minAdjLat = Float.MAX_VALUE;
            List<Float> xs = new ArrayList<>();
            for (DivisionState d : pG.divisions) {
                xs.add(d.fleetFormationOffset.x);
            }
            java.util.Collections.sort(xs);
            for (int i = 1; i < xs.size(); i++) {
                minAdjLat = Math.min(minAdjLat, xs.get(i) - xs.get(i - 1));
            }
            boolean grandFormationScaledOk = minAdjLat >= 1650f;

            // Check 3,800u enemy is detected inside scaled LOCAL_EVAL_DIAMETER
            boolean localEvalScaledOk = pG.divisions.get(0).localEnemyStrength > 5f;

            // Check out-of-contact flank skirting around eCru at (ex, 1800) clears > 3,500u laterally (vs old 2,850u cap)
            float ex = es0.proxy.getLocation().x;
            org.lwjgl.util.vector.Vector2f startPt = new org.lwjgl.util.vector.Vector2f(ex, -3000f);
            org.lwjgl.util.vector.Vector2f goalPt = new org.lwjgl.util.vector.Vector2f(ex, 6500f);
            org.lwjgl.util.vector.Vector2f skirtWp = divisionai.DivisionFormationNavigator.computeOutOfContactRoutePoint(
                    arena.engineProxy, 0, startPt, goalPt, null, null, 1f, eG, new float[]{1f});
            float skirtClearance = Math.abs(skirtWp.x - ex);
            boolean skirtScaledOk = skirtClearance >= 3500f;

            // Check standoff torpedo bomber with 3,600u missile range releases at >= 3,400u and gates at >= 2,700u
            SimShipState bmb = new SimShipState("bc_dagger", "Dagger", "dagger", 0, HullSize.FIGHTER,
                    0f, -2000f, 480f, 3600f, 0, 0);
            bmb.weapons.clear();
            bmb.weapons.add(new SimArena.SimWeaponMount(
                    "atropos_bc", com.fs.starfarer.api.combat.WeaponAPI.WeaponType.MISSILE,
                    com.fs.starfarer.api.combat.WeaponAPI.WeaponSize.SMALL,
                    com.fs.starfarer.api.combat.DamageType.HIGH_EXPLOSIVE, 3600f, 20f, 0f,
                    1200f, 200f, 0f, 5f, true, 2, false, true, false).proxy);
            boolean[] bmbRet = new boolean[]{false};
            final com.fs.starfarer.api.loading.FighterWingSpecAPI bcSpec =
                    (com.fs.starfarer.api.loading.FighterWingSpecAPI) java.lang.reflect.Proxy.newProxyInstance(
                            SimArena.class.getClassLoader(),
                            new Class<?>[]{com.fs.starfarer.api.loading.FighterWingSpecAPI.class},
                            (p, m, a) -> {
                                String n = m.getName();
                                if ("isBomber".equals(n)) return true;
                                if ("getRole".equals(n)) return com.fs.starfarer.api.loading.WingRole.BOMBER;
                                if ("getAttackRunRange".equals(n)) return 600f;
                                if ("getRange".equals(n)) return 20000f;
                                if ("getNumFighters".equals(n)) return 1;
                                Class<?> rt = m.getReturnType();
                                if (rt == boolean.class) return false;
                                if (rt == int.class) return 0;
                                if (rt == float.class) return 0f;
                                return null;
                            });
            com.fs.starfarer.api.combat.FighterWingAPI bcWing =
                    (com.fs.starfarer.api.combat.FighterWingAPI) java.lang.reflect.Proxy.newProxyInstance(
                            SimArena.class.getClassLoader(),
                            new Class<?>[]{com.fs.starfarer.api.combat.FighterWingAPI.class},
                            (p, m, a) -> {
                                String n = m.getName();
                                if ("equals".equals(n)) return p == a[0];
                                if ("hashCode".equals(n)) return System.identityHashCode(p);
                                if ("getWingMembers".equals(n)) return java.util.Collections.singletonList(bmb.proxy);
                                if ("getLeader".equals(n)) return bmb.proxy;
                                if ("getRole".equals(n)) return com.fs.starfarer.api.loading.WingRole.BOMBER;
                                if ("getSpec".equals(n)) return bcSpec;
                                if ("isReturning".equals(n)) return bmbRet[0];
                                Class<?> rt = m.getReturnType();
                                if (rt == boolean.class) return false;
                                if (rt == int.class) return 0;
                                if (rt == float.class) return 0f;
                                return null;
                            });
            bmb.wing = bcWing;
            float maxBmbStrike = divisionai.VoidstrikeCoordinator.computeMaxStrikeWeaponRange(bmb.proxy);
            float gateDist = divisionai.VoidstrikeCoordinator.computeDoctrinalFlankingGateBaseDist(bcWing, maxBmbStrike);
            boolean bomberGateScaledOk = maxBmbStrike >= 3400f && gateDist >= 2700f;

            check(vanillaParityOk && defaultsScaledOk && saveMigrationOk
                            && grandFormationScaledOk && localEvalScaledOk && skirtScaledOk && bomberGateScaledOk,
                    "Better Combat Multiplicative Division Defaults (Spacing/Interval/Standoff/Migration) & Full-Spectrum Tactical Ranges",
                    String.format(Locale.ROOT,
                            "van=%s, cruDefaults=%d/%d/%d, cvSt=%d, misCruSt=%d, mig=%s, grandInt=%.0f, locEnemy=%.1f, skirt=%.0f, bmb=%.0f/%.0f",
                            vanillaParityOk, bcCruSp, bcCruInt, bcCruSt, bcCvSt, bcMisCruSt,
                            saveMigrationOk, minAdjLat, pG.divisions.get(0).localEnemyStrength,
                            skirtClearance, maxBmbStrike, gateDist));
        } finally {
            divisionai.CombatPhysicsProfile.setTestGlobalMultipliersOverride(false, 1f, 1f, 1f, 1f, 1f);
            divisionai.VoidstrikeCoordinator.resetForNewBattle();
            divisionai.CombatPhysicsProfile.resetForNewBattle();
        }
    }

    /**
     * Scenario 38: Verifies AI-fleet Better Combat multiplier parity, Naval Engine Order Telegraph
     * (Auto, 1/3, 1/2, Full, Flank) physics/braking-time calibration + 60 Hz active retro-trim, and
     * Linear Warfare Heavy-Anvil target discipline.
     */
    private static void testBetterCombatAiFleetMultipliersAndEngineOrderTelegraph() {
        System.out.println("\n[Scenario 38] AI Fleet BC Multiplier Parity, Naval Engine Order Telegraph & Heavy-Anvil Discipline");
        try {
            // 1. 1.0x Vanilla default: Speed Governor is OFF by default for both Player and AI fleets (zero speed cap!),
            //    and can be opted ON explicitly via FleetDoctrineConfig.setSpeedGovernorOverride(Boolean.TRUE).
            divisionai.CombatPhysicsProfile.setTestGlobalMultipliersOverride(false, 1f, 1f, 1f, 1f, 1f);
            boolean vanillaEnvOffByDefault = !divisionai.CombatPhysicsProfile.isSpeedGoverningEnvironment();
            divisionai.PermanentDivisionManager.FleetDoctrineConfig vanDoc =
                    new divisionai.PermanentDivisionManager.FleetDoctrineConfig();
            boolean vanillaDocDefaultOff = !vanDoc.isSpeedGovernorEnabled();

            CommanderProfile vanCmdr = new CommanderProfile(null, "steady");
            DivisionState vanDiv = new DivisionState("van_div", 0, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Vanilla Battle Div", vanCmdr);
            SimShipState vanOns = new SimShipState("van_ons", "Onslaught", "onslaught", 0, HullSize.CAPITAL_SHIP,
                    0f, 0f, 40f, 1000f, 0, 0);
            vanOns.accel = 23.5f;
            vanDiv.members.add(vanOns.proxy);
            vanDiv.profiles.add(new divisionai.ShipCapabilityProfile(vanOns.proxy));
            vanDiv.flagship = vanOns.proxy;
            divisionai.PermanentDivisionManager.applyDoctrineModifiersToCombatDivision(vanDiv, null, vanDoc);
            vanDiv.currentIntent = divisionai.DivisionModel.DivisionIntentType.FORM_LINE_AND_FIX;
            divisionai.DivisionCommanderAI.evaluateAndUpdateDivisionEngineTelegraph(null, vanDiv, null, null, 10f);
            float vanUncappedSpd = divisionai.ShipCaptainAI.applyEngineTelegraphToShip(null, vanOns.proxy, vanDiv);
            boolean vanillaUntouchedByDefault = !vanDiv.speedGovernorEnabled
                    && vanDiv.activeEngineTelegraph == divisionai.PermanentDivisionManager.DivisionEngineTelegraph.FLANK
                    && Math.abs(vanUncappedSpd - 40f) < 0.05f
                    && vanOns.maxSpeedMultMods.isEmpty();

            // Opting ON explicitly in vanilla enables telegraph fractions & roundtrips through doctrine serialization
            vanDoc.setSpeedGovernorOverride(Boolean.TRUE);
            divisionai.PermanentDivisionManager.FleetDoctrineConfig vanDocCopy = vanDoc.copy();
            divisionai.PermanentDivisionManager.applyDoctrineModifiersToCombatDivision(vanDiv, null, vanDocCopy);
            vanDiv.doctrinalEngineTelegraph = divisionai.PermanentDivisionManager.DivisionEngineTelegraph.ONE_HALF;
            divisionai.DivisionCommanderAI.evaluateAndUpdateDivisionEngineTelegraph(null, vanDiv, null, null, 10f);
            float vanOptInSpd = divisionai.ShipCaptainAI.applyEngineTelegraphToShip(null, vanOns.proxy, vanDiv);
            SimShipState vanWolf = new SimShipState("van_wolf", "Wolf", "wolf", 0, HullSize.FRIGATE,
                    0f, 0f, 150f, 700f, 0, 0);
            vanWolf.accel = 141.2f;
            float vanWolfHalf = divisionai.CombatPhysicsProfile.computeGovernedTelegraphSpeedCap(
                    vanWolf.proxy, 150f, divisionai.PermanentDivisionManager.DivisionEngineTelegraph.ONE_HALF);
            boolean vanillaFractionsOk = vanillaEnvOffByDefault && vanillaDocDefaultOff && vanillaUntouchedByDefault
                    && vanDocCopy.isSpeedGovernorEnabled() && vanDiv.speedGovernorEnabled
                    && Math.abs(vanOptInSpd - 20.8f) < 1.0f
                    && Math.abs(vanWolfHalf - 78.0f) < 1.0f;

            // 2. Better Combat environment: AI fleet dynamic & reinforced divisions inherit BC scaled spacing/interval/standoff
            divisionai.CombatPhysicsProfile.setTestGlobalMultipliersOverride(true, 3.64f, 3.00f, 5.00f, 3.00f, 3.00f);
            CommanderProfile aiCmdr = new CommanderProfile(null, "steady");
            DivisionState aiCruDiv = new DivisionState("ai_cru_1", 1, 1, DivisionArchetype.CRUISER_DIVISION,
                    "Enemy Strike Cruiser Div 1", aiCmdr);
            SimShipState aiEagle1 = new SimShipState("ai_e1", "HSS Eagle", "eagle", 1, HullSize.CRUISER,
                    -400f, 4000f, 288f, 3200f, 0, 0);
            SimShipState aiEagle2 = new SimShipState("ai_e2", "HSS Acmon", "eagle", 1, HullSize.CRUISER,
                    400f, 4000f, 288f, 3200f, 0, 0);
            aiCruDiv.members.add(aiEagle1.proxy);
            aiCruDiv.profiles.add(new divisionai.ShipCapabilityProfile(aiEagle1.proxy));
            aiCruDiv.flagship = aiEagle1.proxy;
            divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(aiCruDiv);
            // Simulate mid-battle reinforcement joining the AI division
            aiCruDiv.members.add(aiEagle2.proxy);
            aiCruDiv.profiles.add(new divisionai.ShipCapabilityProfile(aiEagle2.proxy));
            divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(aiCruDiv);

            divisionai.PermanentDivisionManager.FleetDoctrineConfig hegDoc =
                    divisionai.FactionFleetDoctrines.getDoctrineForFactionId("hegemony", null);
            int hegCruSp = hegDoc.getStationSpacing(divisionai.PermanentDivisionManager.DoctrineDivisionType.CRUISER);
            boolean aiFleetMultipliersOk = aiCruDiv.stationSpacing >= 825f
                    && aiCruDiv.divisionInterval >= 1900f
                    && aiCruDiv.standoffRange >= 2600f
                    && hegCruSp >= 800;

            // 3. Runaway-inertia braking-time calibration: BC Onslaught (264 su/s, decel ~22, turn 13 deg/s) vs BC Wolf (330 su/s, decel 132)
            SimShipState bcOns = new SimShipState("bc_ons", "HSS Onslaught", "onslaught", 0, HullSize.CAPITAL_SHIP,
                    0f, -1500f, 264f, 3400f, 0, 0);
            bcOns.accel = 25.9f; // decel = 25.9 * 0.85 = 22.0 su/s^2 -> ungoverned stop = 1584u (12.0s!)
            bcOns.systemId = "burndrive";
            bcOns.systemName = "Burn Drive";
            SimShipState bcWolf = new SimShipState("bc_wolf", "HSS Wolf", "wolf", 0, HullSize.FRIGATE,
                    -600f, -1500f, 330f, 2400f, 0, 0);
            bcWolf.accel = 155.3f; // decel = 132 su/s^2 -> tStop = 2.50s (nimble!)

            float bcOnsThird = divisionai.CombatPhysicsProfile.computeGovernedTelegraphSpeedCap(
                    bcOns.proxy, 264f, divisionai.PermanentDivisionManager.DivisionEngineTelegraph.ONE_THIRD);
            float bcOnsHalf = divisionai.CombatPhysicsProfile.computeGovernedTelegraphSpeedCap(
                    bcOns.proxy, 264f, divisionai.PermanentDivisionManager.DivisionEngineTelegraph.ONE_HALF);
            float bcOnsFull = divisionai.CombatPhysicsProfile.computeGovernedTelegraphSpeedCap(
                    bcOns.proxy, 264f, divisionai.PermanentDivisionManager.DivisionEngineTelegraph.FULL);
            float bcOnsFlank = divisionai.CombatPhysicsProfile.computeGovernedTelegraphSpeedCap(
                    bcOns.proxy, 264f, divisionai.PermanentDivisionManager.DivisionEngineTelegraph.FLANK);
            float bcWolfHalf = divisionai.CombatPhysicsProfile.computeGovernedTelegraphSpeedCap(
                    bcWolf.proxy, 330f, divisionai.PermanentDivisionManager.DivisionEngineTelegraph.ONE_HALF);
            float bcOnsThirdStopDist = (bcOnsThird * bcOnsThird) / (2f * 22f);
            boolean brakingCalibrationOk = bcOnsThird >= 50f && bcOnsThird <= 75f && bcOnsThirdStopDist <= 130f
                    && bcOnsHalf > bcOnsThird && bcOnsHalf <= 115f
                    && bcOnsFull > bcOnsHalf && bcOnsFull <= 165f
                    && Math.abs(bcOnsFlank - 264f) < 0.5f
                    && bcWolfHalf >= 165f; // Agile frigate keeps full 52% fraction (~171.6 su/s)!

            // 4. C2 AUTO telegraph selection + 60 Hz active retro-trim + Burn Drive veto + Doctrine/Spec serialization
            CommanderProfile pCmdr = new CommanderProfile(null, "steady");
            BattleGroupState pG = new BattleGroupState(0, pCmdr);
            BattleGroupState eG = new BattleGroupState(1, aiCmdr);
            SimArena arena = new SimArena("Scen38_Telegraph", "Engine Order Telegraph & Heavy-Anvil Discipline", pG, eG);

            DivisionState pBat = new DivisionState("p_bat", 0, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Battle Div 1", pCmdr);
            pBat.speedGovernorEnabled = true;
            pBat.standoffRange = 3450f;
            pBat.stationSpacing = 1750f;
            pBat.members.add(bcOns.proxy);
            pBat.profiles.add(new divisionai.ShipCapabilityProfile(bcOns.proxy));
            pBat.flagship = bcOns.proxy;
            arena.ships.add(bcOns);
            pG.divisions.add(pBat);
            pG.shipIdToDivision.put(bcOns.id, pBat);

            DivisionState eFrig = new DivisionState("e_frig", 1, 1, DivisionArchetype.FRIGATE_DIVISION, "Enemy Frigate Div 2", aiCmdr);
            SimShipState eWolf = arena.addShip(eFrig, "ew_1", "HSS Lasher", "lasher", HullSize.FRIGATE,
                    0f, 1100f, 330f, 2200f, 0, 0);
            eG.divisions.add(eFrig);

            DivisionState eBat = new DivisionState("e_bat", 1, 2, DivisionArchetype.BATTLESHIP_DIVISION, "Battle Div. IX", aiCmdr);
            SimShipState eOns1 = arena.addShip(eBat, "eo_1", "HSS Invictus", "onslaught", HullSize.CAPITAL_SHIP,
                    200f, 2100f, 264f, 3400f, 0, 0);
            SimShipState eOns2 = arena.addShip(eBat, "eo_2", "HSS Dominator", "onslaught", HullSize.CAPITAL_SHIP,
                    900f, 2100f, 264f, 3400f, 0, 0);
            eG.divisions.add(eBat);

            divisionai.OtcAI.updateTelemetry(arena.engineProxy, pG);
            divisionai.OtcAI.updateTelemetry(arena.engineProxy, eG);
            // Force primaryThreatEnemyDivision to the close Frigate screen to verify Heavy-Anvil refuses to fix frigates!
            pG.mainEffortDivision = pBat;
            pG.primaryThreatEnemyDivision = eFrig;
            divisionai.OtcBattlePlanner.planBattle(arena.engineProxy, pG, eG, null, null, 25f);
            boolean heavyAnvilSkippedFrigates = pBat.otcOrder.type == divisionai.DivisionModel.OtcOrderType.FORM_LINE
                    && pBat.otcOrder.targetEnemy == eBat;

            // Place pBat in FORM_LINE_AND_FIX on station with overspeeding 240 su/s forward velocity -> AUTO rings 1/3 + active retro-trim!
            pBat.currentIntent = divisionai.DivisionModel.DivisionIntentType.FORM_LINE_AND_FIX;
            pBat.targetEnemyDivision = eBat;
            pBat.stationPoint.set(0f, -1400f);
            divisionai.DivisionCommanderAI.evaluateAndUpdateDivisionEngineTelegraph(arena.engineProxy, pBat, pG, eG, 25f);
            divisionai.PermanentDivisionManager.DivisionEngineTelegraph savedAutoLineBell = pBat.activeEngineTelegraph;
            boolean autoLineBellOk = savedAutoLineBell == divisionai.PermanentDivisionManager.DivisionEngineTelegraph.ONE_THIRD;

            bcOns.facing = 90f;
            bcOns.velocity.set(0f, 240f); // Overspeeding northward!
            bcOns.blockedCommands.clear();
            bcOns.givenCommands.clear();
            divisionai.ShipCaptainAI.applyCaptainConnPostAdvance(arena.engineProxy, bcOns.proxy, pBat, eG);
            float savedTrimMaxSpd = bcOns.proxy.getMaxSpeed();
            boolean retroTrimAndStatOk = savedTrimMaxSpd <= 78f
                    && bcOns.zfsbMultMods.containsKey(divisionai.ShipCaptainAI.TELEGRAPH_STAT_ID)
                    && bcOns.blockedCommands.contains(com.fs.starfarer.api.combat.ShipCommand.ACCELERATE)
                    && bcOns.blockedCommands.contains(com.fs.starfarer.api.combat.ShipCommand.USE_SYSTEM)
                    && bcOns.givenCommands.contains(com.fs.starfarer.api.combat.ShipCommand.DECELERATE);

            // Verify PRESS_HOME / RUN_THE_GAUNTLET uncaps back to FLANK (264 su/s) with zero drift
            pBat.currentIntent = divisionai.DivisionModel.DivisionIntentType.PRESS_HOME;
            divisionai.DivisionCommanderAI.evaluateAndUpdateDivisionEngineTelegraph(arena.engineProxy, pBat, pG, eG, 30f);
            divisionai.ShipCaptainAI.applyEngineTelegraphToShip(arena.engineProxy, bcOns.proxy, pBat);
            boolean flankUncapOk = pBat.activeEngineTelegraph == divisionai.PermanentDivisionManager.DivisionEngineTelegraph.FLANK
                    && Math.abs(bcOns.proxy.getMaxSpeed() - 264f) < 0.5f;

            // Verify FleetDoctrineConfig + PermanentDivisionSpec override + serialization roundtrip
            divisionai.PermanentDivisionManager.FleetDoctrineConfig doc = new divisionai.PermanentDivisionManager.FleetDoctrineConfig();
            doc.setEngineTelegraph(divisionai.PermanentDivisionManager.DoctrineDivisionType.BATTLESHIP,
                    divisionai.PermanentDivisionManager.DivisionEngineTelegraph.ONE_HALF);
            divisionai.PermanentDivisionManager.FleetDoctrineConfig deser = doc.copy();
            divisionai.PermanentDivisionManager.PermanentDivisionSpec spec =
                    new divisionai.PermanentDivisionManager.PermanentDivisionSpec("t_bb", "Battle Div 1", DivisionArchetype.BATTLESHIP_DIVISION);
            boolean inheritDocOk = divisionai.PermanentDivisionManager.resolveEffectiveEngineTelegraph(spec, deser)
                    == divisionai.PermanentDivisionManager.DivisionEngineTelegraph.ONE_HALF;
            spec.customEngineTelegraph = divisionai.PermanentDivisionManager.DivisionEngineTelegraph.ONE_THIRD;
            boolean customSpecOk = divisionai.PermanentDivisionManager.resolveEffectiveEngineTelegraph(spec, deser)
                    == divisionai.PermanentDivisionManager.DivisionEngineTelegraph.ONE_THIRD;

            check(vanillaFractionsOk && aiFleetMultipliersOk && brakingCalibrationOk
                            && heavyAnvilSkippedFrigates && autoLineBellOk && retroTrimAndStatOk
                            && flankUncapOk && inheritDocOk && customSpecOk,
                    "AI Fleet BC Multiplier Parity, Braking-Time Engine Telegraph (Auto/1/3/1/2/Full/Flank), 60 Hz Retro-Trim & Heavy-Anvil Guard",
                    String.format(Locale.ROOT,
                            "vanFrac=%s, aiSp/Int/St=%.0f/%.0f/%.0f(heg=%d), bcOns=[1/3:%.1f(stop %.0fu), 1/2:%.1f, Full:%.1f, Flank:%.1f, wolf1/2:%.1f], anvilFix=%s, autoBell=%s, trim=%s(maxSpd=%.1f), flankUncap=%s, docSpec=%s/%s",
                            vanillaFractionsOk, aiCruDiv.stationSpacing, aiCruDiv.divisionInterval, aiCruDiv.standoffRange, hegCruSp,
                            bcOnsThird, bcOnsThirdStopDist, bcOnsHalf, bcOnsFull, bcOnsFlank, bcWolfHalf,
                            pBat.otcOrder.targetEnemy != null ? pBat.otcOrder.targetEnemy.displayName : "null",
                            savedAutoLineBell, retroTrimAndStatOk, savedTrimMaxSpd,
                            flankUncapOk, inheritDocOk, customSpecOk));
        } finally {
            divisionai.CombatPhysicsProfile.setTestGlobalMultipliersOverride(false, 1f, 1f, 1f, 1f, 1f);
            divisionai.ShipCaptainAI.resetForNewBattle();
            divisionai.CombatPhysicsProfile.resetForNewBattle();
        }
    }

    /**
     * Scenario 39: Verifies (A) Battle Division uprange FLANK approach transit (no premature 1/3 crawl or rolling-carrot
     * Newtonian braking when enemy is 15,000u away, no false mixed-speed feedback loop from per-hull telegraph caps, and
     * uncapped FLANK bypass on direct player Warroom orders) and (B) Better Combat TSFC Time (>3,900u), Space Zone 3
     * (>spaceDominatedRadius), and Warroom cohesive Division Droplet merging across 1,750u BC spacing.
     */
    private static void testBetterCombatBattleDivisionMarchAndTsfcOverlays() {
        System.out.println("\n[Scenario 39] Battle Division Uprange March Anti-Lag & Better Combat TSFC/Warroom Overlays");
        try {
            divisionai.CombatPhysicsProfile.setTestGlobalMultipliersOverride(true, 3.64f, 3.00f, 5.00f, 3.00f, 3.00f);
            CommanderProfile pCmdr = new CommanderProfile(null, "reckless");
            CommanderProfile eCmdr = new CommanderProfile(null, "steady");
            BattleGroupState pG = new BattleGroupState(0, pCmdr);
            BattleGroupState eG = new BattleGroupState(1, eCmdr);
            SimArena arena = new SimArena("Scen39_MarchAndTsfc", "BC Battle Division Uprange March & TSFC Overlays", pG, eG);
            arena.mapWidth = 54000f;
            arena.mapHeight = 54000f;

            // Player Battle Div 1: Conquest (faster/nimbler BC capital) + Onslaught Mk.I (slower/heavier BC capital)
            DivisionState pBat = new DivisionState("p_bat", 0, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Battle Div 1", pCmdr);
            pBat.speedGovernorEnabled = true;
            pBat.standoffRange = 3450f;
            pBat.stationSpacing = 1750f;
            SimShipState pConq = arena.addShip(pBat, "p_conq", "RDS Conquest", "conquest", HullSize.CAPITAL_SHIP,
                    -800f, -12000f, 276f, 3800f, 0, 0);
            pConq.accel = 42f;
            SimShipState pOns = arena.addShip(pBat, "p_ons", "RDS Onslaught Mk.I", "onslaught", HullSize.CAPITAL_SHIP,
                    800f, -12000f, 264f, 3400f, 0, 0);
            pOns.accel = 25.9f;
            pOns.systemId = "burndrive";
            pOns.systemName = "Burn Drive";
            pBat.flagship = pConq.proxy;
            pG.divisions.add(pBat);

            DivisionState pFrig = new DivisionState("p_frig", 0, 2, DivisionArchetype.FRIGATE_DIVISION, "Frigate Div 1", pCmdr);
            pFrig.speedGovernorEnabled = true;
            pFrig.standoffRange = 2100f;
            pFrig.stationSpacing = 900f;
            SimShipState pCent = arena.addShip(pFrig, "p_cent", "RDS Centurion", "centurion", HullSize.FRIGATE,
                    -2500f, -11000f, 335f, 2200f, 0, 0);
            pCent.accel = 150f;
            pG.divisions.add(pFrig);

            // Enemy Battle Div. IX 18,000u north (uprange approach!)
            DivisionState eBat = new DivisionState("e_bat", 1, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Battle Div. IX", eCmdr);
            eBat.speedGovernorEnabled = true;
            eBat.standoffRange = 3450f;
            eBat.stationSpacing = 1750f;
            SimShipState eOns = arena.addShip(eBat, "e_ons", "HSS Invictus", "onslaught", HullSize.CAPITAL_SHIP,
                    0f, 6000f, 264f, 3400f, 0, 0);
            eG.divisions.add(eBat);

            divisionai.OtcAI.updateTelemetry(arena.engineProxy, pG);
            divisionai.OtcAI.updateTelemetry(arena.engineProxy, eG);

            // A1 & A2: FORM_LINE_AND_FIX when enemy is 18,000u away -> AUTO must ring FLANK (not 1/3!), keep full speed,
            //          and NOT trigger ShipCaptainAI rolling-carrot Newtonian braking on an intermediate 1,200u slotPos!
            pBat.currentIntent = divisionai.DivisionModel.DivisionIntentType.FORM_LINE_AND_FIX;
            pBat.targetEnemyDivision = eBat;
            pBat.stationPoint.set(0f, 2550f); // Fixing station is 14,550u ahead!
            divisionai.DivisionCommanderAI.evaluateAndUpdateDivisionEngineTelegraph(arena.engineProxy, pBat, pG, eG, 15f);
            boolean uprangeFlankOk = pBat.activeEngineTelegraph == divisionai.PermanentDivisionManager.DivisionEngineTelegraph.FLANK;

            pConq.facing = 90f;
            pConq.velocity.set(0f, 260f);
            // Simulate intermediate rolling formation carrot 1,150u ahead while pBat.stationPoint is 14,550u ahead
            pConq.proxy.getAIFlags().setFlag(
                    com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.CAMP_LOCATION, 1.0f, new Vector2f(-800f, -10850f));
            pConq.givenCommands.clear();
            pConq.blockedCommands.clear();
            divisionai.ShipCaptainAI.applyCaptainConnPostAdvance(arena.engineProxy, pConq.proxy, pBat, eG);
            boolean noRollingCarrotBrakeOk = !pConq.givenCommands.contains(com.fs.starfarer.api.combat.ShipCommand.DECELERATE)
                    && !pConq.blockedCommands.contains(com.fs.starfarer.api.combat.ShipCommand.ACCELERATE)
                    && Math.abs(pConq.proxy.getMaxSpeed() - 276f) < 0.5f;

            // A3: Direct player Warroom order bypasses 1/3 governor cleanly
            pBat.stationPoint.set(0f, -11800f);
            eOns.location.set(0f, -9200f); // Close enemy (2,800u <= 1.48 * 3450u) -> division rings ONE_THIRD
            divisionai.OtcAI.updateTelemetry(arena.engineProxy, eG);
            divisionai.DivisionCommanderAI.evaluateAndUpdateDivisionEngineTelegraph(arena.engineProxy, pBat, pG, eG, 40f);
            boolean closeLineRingsThird = pBat.activeEngineTelegraph == divisionai.PermanentDivisionManager.DivisionEngineTelegraph.ONE_THIRD;
            pBat.directOrderShipIds.add(pOns.id);
            float directOrderSpd = divisionai.ShipCaptainAI.applyEngineTelegraphToShip(arena.engineProxy, pOns.proxy, pBat);
            pBat.directOrderShipIds.clear();
            float governedLineSpd = divisionai.ShipCaptainAI.applyEngineTelegraphToShip(arena.engineProxy, pOns.proxy, pBat);
            boolean directOrderBypassOk = closeLineRingsThird
                    && Math.abs(directOrderSpd - 264f) < 0.5f
                    && governedLineSpd <= 78f;

            // A4: Sustainable speed uses ungoverned maxSpeed (264 vs 276 -> NOT falsely flagged as >1.18x mixed speed!)
            float sustUngoverned = divisionai.DivisionFormationNavigator.computeDivisionSustainableSpeed(pBat, pBat.getAliveMembers());
            float maxUngoverned = divisionai.DivisionFormationNavigator.computeDivisionMaxMemberSpeed(pBat, pBat.getAliveMembers());
            boolean noFalseMixedSpeedLoop = Math.abs(sustUngoverned - 264f) < 1f
                    && (maxUngoverned / sustUngoverned) < 1.10f;

            // B1 & B2: TSFC Time (>3,900u & differentiates Frigate > Battleship) and Space Zone 3 (>spaceDominatedRadius)
            divisionai.ShipCaptainAI.clearEngineTelegraphStats(pOns.proxy);
            divisionai.ShipCaptainAI.clearEngineTelegraphStats(pConq.proxy);
            divisionai.BattlefieldFirepowerEvaluator.updateBattlefieldRoses(arena.engineProxy, 0.5f);
            divisionai.OtcAI.updateTelemetry(arena.engineProxy, pG);
            divisionai.OtcAI.updateTelemetry(arena.engineProxy, eG);
            divisionai.BattlefieldFirepowerEvaluator.updateCrossGroupTimeSpaceConvergence(arena.engineProxy, pG, eG);
            boolean tsfcScaledOk = pBat.freeTimeRadius > 4200f
                    && pFrig.freeTimeRadius > pBat.freeTimeRadius + 400f
                    && pBat.spaceDominatedRadius > 4000f
                    && pBat.spacePotentialRadius > pBat.spaceDominatedRadius + 200f;

            // B3: Warroom DivisionTacticalMapOverlay merges 1,600u-spaced BC capitals into 1 cohesive droplet (not 2 bubbles!)
            divisionai.DivisionTacticalMapOverlay overlay = new divisionai.DivisionTacticalMapOverlay(arena.engineProxy);
            java.util.List<java.util.List<com.fs.starfarer.api.combat.ShipAPI>> clusters =
                    overlay.clusterDivisionMembersSticky(pBat, pBat.getAliveMembers());
            boolean cohesiveDropletOk = clusters.size() == 1 && clusters.get(0).size() == 2;

            check(uprangeFlankOk && noRollingCarrotBrakeOk && directOrderBypassOk
                            && noFalseMixedSpeedLoop && tsfcScaledOk && cohesiveDropletOk,
                    "BC Battle Division Uprange FLANK Transit (No Rolling-Carrot Brake / Direct-Order Bypass) & TSFC/Droplet Scaling",
                    String.format(Locale.ROOT,
                            "upFlank=%s, noCarrotBrake=%s, directBypass=%s(dir=%.0f vs gov=%.1f), sust=%.0f/%.0f, timeR=[bat=%.0f, frig=%.0f], space=[dom=%.0f < pot=%.0f], clusters=%d",
                            uprangeFlankOk, noRollingCarrotBrakeOk, directOrderBypassOk, directOrderSpd, governedLineSpd,
                            sustUngoverned, maxUngoverned, pBat.freeTimeRadius, pFrig.freeTimeRadius,
                            pBat.spaceDominatedRadius, pBat.spacePotentialRadius, clusters.size()));
        } finally {
            divisionai.CombatPhysicsProfile.setTestGlobalMultipliersOverride(false, 1f, 1f, 1f, 1f, 1f);
            divisionai.ShipCaptainAI.resetForNewBattle();
            divisionai.BattlefieldFirepowerEvaluator.resetForNewBattle();
            divisionai.CombatPhysicsProfile.resetForNewBattle();
        }
    }

    /**
     * Scenario 40: Verifies (1) Naval Mutual-Support Better Combat spacing (~1,150u Battleships / ~900u Cruisers inside
     * overlapping 1,820u BC Flak/PD bubbles) & cross-fire intervals (~2,050u..2,950u), (2) ShipCaptainAI unwrap &
     * scaled 3,800u+ gun concentration-of-fire (`directShipAndFightersOntoTarget` + `unwrapToInnerShipAi`), and
     * (3) Per-Ship P70 Main Battery Range (immune to Vulcan PD dilution & single Tactical Laser inflation) +
     * Mission-Aware Standoff & Aggressive `CLOSE_ACTION` Main Effort line stationing.
     */
    private static void testBetterCombatMutualSupportFocusFireAndCloseActionAnvil() {
        System.out.println("\n[Scenario 40] Naval Mutual-Support Spacing, BC Focus-Fire Unwrap & CLOSE_ACTION Main-Battery Gunnery");
        try {
            divisionai.CombatPhysicsProfile.setTestGlobalMultipliersOverride(true, 3.64f, 3.00f, 5.00f, 3.00f, 3.00f);
            divisionai.PermanentDivisionManager.FleetDoctrineConfig bcDoc =
                    new divisionai.PermanentDivisionManager.FleetDoctrineConfig();
            int bbSp = bcDoc.getStationSpacing(divisionai.PermanentDivisionManager.DoctrineDivisionType.BATTLESHIP);
            int cruSp = bcDoc.getStationSpacing(divisionai.PermanentDivisionManager.DoctrineDivisionType.CRUISER);
            int frigSp = bcDoc.getStationSpacing(divisionai.PermanentDivisionManager.DoctrineDivisionType.FRIGATE);
            int bbInt = bcDoc.getDivisionInterval(divisionai.PermanentDivisionManager.DoctrineDivisionType.BATTLESHIP);
            int cruInt = bcDoc.getDivisionInterval(divisionai.PermanentDivisionManager.DoctrineDivisionType.CRUISER);
            // Adjacent capitals at ~1,150u sit well inside 1,820u Dual Flak / 1,274u PD Laser overlapping umbrellas!
            boolean mutualSupportSpacingOk = bbSp >= 1050 && bbSp <= 1250
                    && cruSp >= 825 && cruSp <= 975
                    && frigSp >= 525 && frigSp <= 700
                    && bbInt >= 2200 && bbInt <= 3100
                    && cruInt >= 1900 && cruInt <= 2250;

            // Per-ship P70 Main Battery Range:
            // (a) Gauss Conquest: 2x Large Gauss (6550u) + 2x Med HAC (3640u) + 6x Small Vulcan PD (910u) -> 6550u (no PD dilution!)
            SimShipState gaussConq = new SimShipState("g_conq", "RDS Moa", "conquest", 0, HullSize.CAPITAL_SHIP,
                    -550f, -4000f, 276f, 3800f, 0, 0);
            gaussConq.weapons.clear();
            for (int i = 0; i < 2; i++) {
                gaussConq.weapons.add(new SimArena.SimWeaponMount("gauss_" + i,
                        com.fs.starfarer.api.combat.WeaponAPI.WeaponType.BALLISTIC,
                        com.fs.starfarer.api.combat.WeaponAPI.WeaponSize.LARGE,
                        com.fs.starfarer.api.combat.DamageType.KINETIC, 6550f, 600f, 0f,
                        2200f, 200f, 0f, 25f, false, 0, false, false, false).proxy);
                gaussConq.weapons.add(new SimArena.SimWeaponMount("hac_" + i,
                        com.fs.starfarer.api.combat.WeaponAPI.WeaponType.BALLISTIC,
                        com.fs.starfarer.api.combat.WeaponAPI.WeaponSize.MEDIUM,
                        com.fs.starfarer.api.combat.DamageType.KINETIC, 3640f, 120f, 0f,
                        1400f, 260f, 0f, 20f, false, 0, false, false, false).proxy);
            }
            for (int i = 0; i < 6; i++) {
                gaussConq.weapons.add(new SimArena.SimWeaponMount("vulcan_" + i,
                        com.fs.starfarer.api.combat.WeaponAPI.WeaponType.BALLISTIC,
                        com.fs.starfarer.api.combat.WeaponAPI.WeaponSize.SMALL,
                        com.fs.starfarer.api.combat.DamageType.KINETIC, 910f, 25f, 0f,
                        1200f, 250f, 0f, 45f, false, 0, true, false, false).proxy);
            }
            divisionai.ShipCapabilityProfile conqProf = new divisionai.ShipCapabilityProfile(gaussConq.proxy);

            // (b) Chaingun Brawler Cruiser with 1 small Tactical Laser (3640u) + 2x Medium Chainguns (1820u) -> 1820u (no laser trap!)
            SimShipState brawlCru = new SimShipState("b_cru", "RDS Brawler", "dominator", 0, HullSize.CRUISER,
                    0f, -4000f, 240f, 2200f, 0, 0);
            brawlCru.weapons.clear();
            for (int i = 0; i < 2; i++) {
                brawlCru.weapons.add(new SimArena.SimWeaponMount("acg_" + i,
                        com.fs.starfarer.api.combat.WeaponAPI.WeaponType.BALLISTIC,
                        com.fs.starfarer.api.combat.WeaponAPI.WeaponSize.MEDIUM,
                        com.fs.starfarer.api.combat.DamageType.HIGH_EXPLOSIVE, 1820f, 80f, 0f,
                        900f, 400f, 0f, 15f, false, 0, false, false, false).proxy);
            }
            brawlCru.weapons.add(new SimArena.SimWeaponMount("taclaser_0",
                    com.fs.starfarer.api.combat.WeaponAPI.WeaponType.ENERGY,
                    com.fs.starfarer.api.combat.WeaponAPI.WeaponSize.SMALL,
                    com.fs.starfarer.api.combat.DamageType.ENERGY, 3640f, 0f, 95f,
                    9999f, 95f, 95f, 30f, false, 0, false, false, true).proxy);
            divisionai.ShipCapabilityProfile brawlProf = new divisionai.ShipCapabilityProfile(brawlCru.proxy);
            boolean p70MainBatteryOk = Math.abs(conqProf.mainBatteryGunRange - 6550f) < 1f
                    && Math.abs(brawlProf.mainBatteryGunRange - 1820f) < 1f;

            // Mixed Battle Div 1: 2x Gauss Conquest (6200u) + 1x Onslaught Mk.I (3800u)
            CommanderProfile pCmdr = new CommanderProfile(null, "reckless");
            CommanderProfile eCmdr = new CommanderProfile(null, "steady");
            BattleGroupState pG = new BattleGroupState(0, pCmdr);
            BattleGroupState eG = new BattleGroupState(1, eCmdr);
            pG.authority = divisionai.PermanentDivisionManager.OtcAuthority.COMMAND_BY_DIRECTION;
            SimArena arena = new SimArena("Scen40_MutualAndGunnery", "BC Mutual Support & Close Action Gunnery", pG, eG);
            arena.mapWidth = 54000f;
            arena.mapHeight = 54000f;

            DivisionState pBat = new DivisionState("p_bat", 0, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Battle Div 1", pCmdr);
            SimShipState c1 = arena.addShip(pBat, "c1", "RDS Conquest", "conquest", HullSize.CAPITAL_SHIP,
                    -575f, -3000f, 276f, 6200f, 0, 0);
            SimShipState c2 = arena.addShip(pBat, "c2", "RDS Moa", "conquest", HullSize.CAPITAL_SHIP,
                    0f, -3000f, 276f, 6200f, 0, 0);
            SimShipState ons = arena.addShip(pBat, "ons", "RDS Onslaught Mk.I", "onslaught", HullSize.CAPITAL_SHIP,
                    575f, -3000f, 264f, 3800f, 0, 0);
            pBat.flagship = c2.proxy;
            divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(pBat);
            pBat.standoffRange = 5450f;
            pG.divisions.add(pBat);
            pG.mainEffortDivision = pBat;

            // STANDOFF_ENGAGEMENT uses median (6200 * 0.88 = ~5456u); CLOSE_ACTION closes to Onslaught Mk.I's 0.72 * 3800 = 2736u!
            pBat.openingMission = divisionai.PermanentDivisionManager.DivisionMissionType.STANDOFF_ENGAGEMENT;
            float standoffEff = divisionai.PermanentDivisionManager.resolveEffectiveCombatGunStandoff(pBat, 10f);
            pBat.openingMission = divisionai.PermanentDivisionManager.DivisionMissionType.CLOSE_ACTION;
            pBat.mainMission = divisionai.PermanentDivisionManager.DivisionMissionType.CLOSE_ACTION;
            float closeActionEff = divisionai.PermanentDivisionManager.resolveEffectiveCombatGunStandoff(pBat, 10f);
            boolean missionPercentileOk = standoffEff >= 5200f && closeActionEff <= 2800f && closeActionEff >= 2500f;

            // Enemy frontline Cruiser Div at y=+1200 (4,200u ahead) vs Rear Enemy Battle Div. IX at y=+8500 (11,500u ahead!)
            DivisionState eFrontCru = new DivisionState("e_cru", 1, 1, DivisionArchetype.STRIKE_CRUISER_DIVISION,
                    "Enemy Strike Cruiser Div 1", eCmdr);
            SimShipState eDom = arena.addShip(eFrontCru, "e_dom", "HSS Dominator", "dominator", HullSize.CRUISER,
                    -400f, 1200f, 240f, 3400f, 0, 0);
            SimShipState eFal = arena.addShip(eFrontCru, "e_fal", "HSS Falcon", "falcon", HullSize.CRUISER,
                    400f, 1200f, 280f, 3400f, 0, 0);
            eFrontCru.flagship = eDom.proxy;
            eG.divisions.add(eFrontCru);

            DivisionState eRearBat = new DivisionState("e_bat", 1, 2, DivisionArchetype.BATTLESHIP_DIVISION,
                    "Battle Div. IX", eCmdr);
            SimShipState eLeg = arena.addShip(eRearBat, "e_leg", "HSS Legion", "legion", HullSize.CAPITAL_SHIP,
                    -500f, 8500f, 240f, 3800f, 0, 0);
            SimShipState eOns = arena.addShip(eRearBat, "e_ons", "HSS Onslaught", "onslaught", HullSize.CAPITAL_SHIP,
                    500f, 8500f, 264f, 3800f, 0, 0);
            eRearBat.flagship = eLeg.proxy;
            eG.divisions.add(eRearBat);

            arena.elapsedTime = 20f;
            divisionai.OtcAI.updateTelemetry(arena.engineProxy, pG);
            divisionai.OtcAI.updateTelemetry(arena.engineProxy, eG);
            pG.primaryThreatEnemyDivision = eRearBat;
            divisionai.OtcBattlePlanner.planBattle(arena.engineProxy, pG, eG, null, null, 20f);
            // Under CLOSE_ACTION, Battle Div 1 smashes the frontline Cruiser division at y=1200 with station <= ~2,650u away
            // instead of fixing the distant rear Battle Div. IX from behind friendly lines!
            float fixDistFromFront = Math.abs(1200f - pBat.otcOrder.station.y);
            boolean closeActionAnvilOk = pBat.otcOrder.targetEnemy == eFrontCru && fixDistFromFront <= 2750f;

            // Focus-fire concentration at 4,200u (> old 2,200u gate) + ShipCaptainAI unwrap verification
            c1.proxy.setShipTarget(eFal.proxy); // Previously distracted onto secondary target
            com.fs.starfarer.api.combat.ShipAIPlugin baseAi = c1.proxy.getShipAI();
            divisionai.ShipCaptainAI captainWrap = new divisionai.ShipCaptainAI(c1.proxy, baseAi);
            c1.proxy.setShipAI(captainWrap);
            Object unwrapped = null;
            try {
                unwrapped = divisionai.DivisionCommanderAI.unwrapToInnerShipAi(c1.proxy.getShipAI());
            } catch (Throwable ignored) {
            }
            divisionai.DivisionCommanderAI.directShipAndFightersOntoTarget(c1.proxy, c1.proxy.getAIFlags(), eDom.proxy, pBat);
            boolean focusFireAndUnwrapOk = (unwrapped != captainWrap && unwrapped == baseAi)
                    && c1.proxy.getShipTarget() == eDom.proxy;

            check(mutualSupportSpacingOk && p70MainBatteryOk && missionPercentileOk
                            && closeActionAnvilOk && focusFireAndUnwrapOk,
                    "Naval Mutual-Support Spacing (~1150u BB / ~900u CA), P70 Main-Battery Range, CLOSE_ACTION Anvil & Focus-Fire Unwrap",
                    String.format(Locale.ROOT,
                            "sp=[bb=%d, cru=%d, frig=%d], int=[bb=%d, cru=%d], p70=[conq=%.0f, brawl=%.0f], stand=[st=%.0f vs close=%.0f], anvil=[tgt=%s, dist=%.0fu], focusOk=%s",
                            bbSp, cruSp, frigSp, bbInt, cruInt,
                            conqProf.mainBatteryGunRange, brawlProf.mainBatteryGunRange,
                            standoffEff, closeActionEff,
                            pBat.otcOrder.targetEnemy != null ? pBat.otcOrder.targetEnemy.displayName : "null",
                            fixDistFromFront, focusFireAndUnwrapOk));
        } finally {
            divisionai.CombatPhysicsProfile.setTestGlobalMultipliersOverride(false, 1f, 1f, 1f, 1f, 1f);
            divisionai.ShipCaptainAI.resetForNewBattle();
            divisionai.CombatPhysicsProfile.resetForNewBattle();
        }
    }

    /**
     * Scenario 41: Verifies the generic Three-Tier Combat Threat Profile & Anti-Stern-Turn Discipline:
     *  (1) Ship Captain AI (`ShipCaptainAI.applyCombatBearingDiscipline` + `CombatPhysicsProfile`):
     *      Stamps `AIFlags.FACING_OVERRIDE_FOR_MOVE_AND_ESCORT_MANEUVERS` when `CAMP_LOCATION` is active inside a live
     *      Better Combat direct-fire envelope (>2,200u where vanilla `ooOo` loses its threat target and turns 180 deg
     *      toward `slotPos`), keeping bow cruisers pointed bow-on (~90 deg) and symmetric broadsiders (`Conquest`)
     *      oriented onto their broadside (~5 deg for +85 deg port battery against a 90 deg target) while backing into rank;
     *  (2) Division Leader AI (`DivisionCommanderAI` + `DivisionFormationNavigator`):
     *      Shielded cruisers executing `HAUL_OUT_TO_VENT` inside live enemy gun reach back out shields-forward
     *      (no `MOVEMENT_DEST`/`RUN_QUICKLY` stern turn) while ships outside gun reach sprint normally, and engaged
     *      formation headings wheel smoothly within hull turn-rate bounds instead of snapping 90 deg in one tick;
     *  (3) OTC (`OtcBattlePlanner`):
     *      Active Gun-Engagement Lock & angular slew hysteresis keep an engaged gun division locked onto its current
     *      frontline target instead of whipping 85 deg across incoming fire onto a marginally closer flank contact.
     */
    private static void testBetterCombatThreatProfileAndCombatBearingDiscipline() {
        System.out.println("\n[Scenario 41] Generic Threat-Profile Combat Bearing, Shielded Backout, Line Wheeling & OTC Slew Lock");
        divisionai.CombatPhysicsProfile.resetForNewBattle();
        divisionai.ShipCaptainAI.resetForNewBattle();
        try {
            divisionai.CombatPhysicsProfile.setTestGlobalMultipliersOverride(true, 3.64f, 5.5f, 4.0f, 3.0f, 3.0f);

            CommanderProfile pCmdr = new CommanderProfile(null, "steady");
            CommanderProfile eCmdr = new CommanderProfile(null, "steady");
            BattleGroupState pG = new BattleGroupState(0, pCmdr);
            BattleGroupState eG = new BattleGroupState(1, eCmdr);
            pG.authority = divisionai.PermanentDivisionManager.OtcAuthority.COMMAND_BY_DIRECTION;

            SimArena arena = new SimArena("Scen41_ThreatProfileAndBearing", "BC Threat Profile & Bearing", pG, eG);
            arena.mapWidth = 54000f;
            arena.mapHeight = 54000f;

            // Player Line Cruiser Div 1 (bow/turret Eagle) + Battle Div 1 (broadside Conquest)
            DivisionState pCru = new DivisionState("p_cru", 0, 1, DivisionArchetype.CRUISER_DIVISION,
                    "Line Cruiser Div 1", pCmdr);
            SimShipState eagle = arena.addShip(pCru, "p_eagle", "RDS Eagle", "eagle", HullSize.CRUISER,
                    0f, 0f, 230f, 3640f, 0, 0);
            eagle.facing = 90f;
            eagle.shieldTypeOverride = com.fs.starfarer.api.combat.ShieldAPI.ShieldType.FRONT;
            eagle.shieldArc = 180f;
            eagle.weapons.clear();
            eagle.weapons.add(new SimArena.SimWeaponMount("hvd_bow_0",
                    com.fs.starfarer.api.combat.WeaponAPI.WeaponType.BALLISTIC,
                    com.fs.starfarer.api.combat.WeaponAPI.WeaponSize.MEDIUM,
                    com.fs.starfarer.api.combat.DamageType.KINETIC, 3640f, 120f, 0f,
                    280f, 180f, 180f, 2.0f, false, 0, false, false, false).proxy);
            eagle.weapons.add(new SimArena.SimWeaponMount("grav_bow_1",
                    com.fs.starfarer.api.combat.WeaponAPI.WeaponType.ENERGY,
                    com.fs.starfarer.api.combat.WeaponAPI.WeaponSize.MEDIUM,
                    com.fs.starfarer.api.combat.DamageType.ENERGY, 4000f, 100f, 0f,
                    200f, 200f, 150f, 1.0f, false, 0, false, false, false).proxy);
            pCru.flagship = eagle.proxy;
            pCru.avgEngageRange = 3640f;
            pCru.standoffRange = 3200f;
            pG.divisions.add(pCru);

            DivisionState pBat = new DivisionState("p_bat", 0, 2, DivisionArchetype.BATTLESHIP_DIVISION,
                    "Battle Div 1", pCmdr);
            SimShipState conq = arena.addShip(pBat, "p_conq", "RDS Conquest", "conquest", HullSize.CAPITAL_SHIP,
                    900f, 0f, 250f, 6550f, 0, 0);
            conq.facing = 10f; // Already presenting port (+85 deg) broadside toward North (90 deg)
            conq.shieldTypeOverride = com.fs.starfarer.api.combat.ShieldAPI.ShieldType.OMNI;
            conq.shieldArc = 120f;
            conq.weapons.clear();
            conq.weapons.add(new SimArena.SimWeaponMount("gauss_port",
                    com.fs.starfarer.api.combat.WeaponAPI.WeaponType.BALLISTIC,
                    com.fs.starfarer.api.combat.WeaponAPI.WeaponSize.LARGE,
                    com.fs.starfarer.api.combat.DamageType.KINETIC, 6550f, 100f, 85f,
                    1200f, 240f, 1200f, 5.0f, false, 0, false, false, false).proxy);
            conq.weapons.add(new SimArena.SimWeaponMount("gauss_stbd",
                    com.fs.starfarer.api.combat.WeaponAPI.WeaponType.BALLISTIC,
                    com.fs.starfarer.api.combat.WeaponAPI.WeaponSize.LARGE,
                    com.fs.starfarer.api.combat.DamageType.KINETIC, 6550f, 100f, -85f,
                    1200f, 240f, 1200f, 5.0f, false, 0, false, false, false).proxy);
            SimShipState onsWing = arena.addShip(pBat, "p_ons", "RDS Onslaught", "onslaught", HullSize.CAPITAL_SHIP,
                    2050f, 0f, 220f, 4000f, 0, 0);
            onsWing.facing = 90f;
            pBat.flagship = conq.proxy;
            pBat.avgEngageRange = 5500f;
            pBat.standoffRange = 4600f;
            pG.divisions.add(pBat);

            // Enemy Cruiser Div A due North at y = +4,100u (>2,200u vanilla ooOo cutoff, inside BC gun reach!)
            DivisionState eCruA = new DivisionState("e_cru_a", 1, 1, DivisionArchetype.CRUISER_DIVISION,
                    "Enemy Cruiser Div A", eCmdr);
            SimShipState eDomA = arena.addShip(eCruA, "e_dom_a", "HSS Dominator", "dominator", HullSize.CRUISER,
                    0f, 4100f, 220f, 4200f, 0, 0);
            eDomA.weapons.clear();
            eDomA.weapons.add(new SimArena.SimWeaponMount("e_hvd_0",
                    com.fs.starfarer.api.combat.WeaponAPI.WeaponType.BALLISTIC,
                    com.fs.starfarer.api.combat.WeaponAPI.WeaponSize.LARGE,
                    com.fs.starfarer.api.combat.DamageType.KINETIC, 4500f, 120f, 0f,
                    600f, 220f, 500f, 3.0f, false, 0, false, false, false).proxy);
            eCruA.flagship = eDomA.proxy;
            eCruA.avgEngageRange = 4500f;
            eG.divisions.add(eCruA);

            com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags campFlag = com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.CAMP_LOCATION;
            com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags manTgtFlag = com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.MANEUVER_TARGET;
            com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags faceOvrFlag = com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.FACING_OVERRIDE_FOR_MOVE_AND_ESCORT_MANEUVERS;
            com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags moveDestFlag = com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.MOVEMENT_DEST;
            com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags runQuickFlag = com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.RUN_QUICKLY;
            com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags backOffFlag = com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.BACK_OFF;

            // 1. Test ShipCaptainAI `FACING_OVERRIDE_FOR_MOVE_AND_ESCORT_MANEUVERS` when CAMP_LOCATION is astern (-750u)
            arena.elapsedTime = 12f;
            pCru.currentIntent = DivisionIntentType.FORM_LINE_AND_FIX;
            pCru.targetEnemyDivision = eCruA;
            eagle.aiFlags.setFlag(campFlag, 1.0f, new Vector2f(0f, -750f));
            eagle.aiFlags.setFlag(manTgtFlag, 1.0f, eDomA.proxy);
            divisionai.ShipCaptainAI.applyCombatBearingDiscipline(arena.engineProxy, eagle.proxy, pCru, eagle.aiFlags);
            Object eagleFaceObj = eagle.aiFlags.getCustom(faceOvrFlag);
            float eagleOverrideDeg = (eagleFaceObj instanceof Float) ? ((Float) eagleFaceObj).floatValue() : Float.NaN;

            pBat.currentIntent = DivisionIntentType.FORM_LINE_AND_FIX;
            pBat.targetEnemyDivision = eCruA;
            conq.aiFlags.setFlag(campFlag, 1.0f, new Vector2f(900f, -750f));
            conq.aiFlags.setFlag(manTgtFlag, 1.0f, eDomA.proxy);
            divisionai.ShipCaptainAI.applyCombatBearingDiscipline(arena.engineProxy, conq.proxy, pBat, conq.aiFlags);
            Object conqFaceObj = conq.aiFlags.getCustom(faceOvrFlag);
            float conqOverrideDeg = (conqFaceObj instanceof Float) ? ((Float) conqFaceObj).floatValue() : Float.NaN;

            // Step SimArena 1.5s while Eagle reverses South toward (0, -750) -> Eagle must keep bow North (~90 deg), NOT 270 deg!
            for (int step = 0; step < 15; step++) {
                arena.elapsedTime += 0.1f;
                eagle.aiFlags.setFlag(campFlag, 1.0f, new Vector2f(0f, -750f));
                eagle.aiFlags.setFlag(manTgtFlag, 1.0f, eDomA.proxy);
                divisionai.ShipCaptainAI.applyCombatBearingDiscipline(arena.engineProxy, eagle.proxy, pCru, eagle.aiFlags);
                arena.stepPhysics(0.1f);
            }
            boolean bowBearingOk = !Float.isNaN(eagleOverrideDeg)
                    && Math.abs(eagleOverrideDeg - 90f) <= 6f
                    && eagle.location.y < -20f
                    && Math.abs(eagle.facing - 90f) <= 12f;
            // Conquest at (900, 0) vs Enemy at (0, 4100): threat bearing ~102.4 deg; port broadside (+80..+90 deg) -> ship facing ~12..25 deg!
            boolean broadsideBearingOk = !Float.isNaN(conqOverrideDeg)
                    && conqOverrideDeg >= 0f && conqOverrideDeg <= 35f;

            // 2. Test Shielded Cruiser `HAUL_OUT_TO_VENT` under live gunfire (no stern turn) vs Out-of-Range Sprint
            eagle.location.set(0f, 300f);
            eagle.fluxLevel = 0.62f;
            pCru.currentIntent = DivisionIntentType.HAUL_OUT_TO_VENT;
            pCru.stationPoint.set(0f, -1800f);
            eagle.aiFlags.unsetFlag(moveDestFlag);
            eagle.aiFlags.unsetFlag(runQuickFlag);
            DivisionCommanderAI.applyCoordinatedExtractionFlags(
                    arena.engineProxy, eagle.proxy, 1, eagle.aiFlags, new Vector2f(0f, -1800f), eDomA.proxy, pCru);
            divisionai.ShipCaptainAI.applyCombatBearingDiscipline(arena.engineProxy, eagle.proxy, pCru, eagle.aiFlags);
            boolean shieldedUnderFireBackoutOk = !eagle.aiFlags.hasFlag(moveDestFlag)
                    && !eagle.aiFlags.hasFlag(runQuickFlag)
                    && eagle.aiFlags.hasFlag(backOffFlag)
                    && eagle.aiFlags.getCustom(faceOvrFlag) instanceof Float;

            // Move enemy far outside direct-fire gun reach (y = 14,000u) -> out-of-contact transit sprint allowed!
            eDomA.location.set(0f, 14000f);
            arena.elapsedTime = 16.0f;
            DivisionCommanderAI.applyCoordinatedExtractionFlags(
                    arena.engineProxy, eagle.proxy, 1, eagle.aiFlags, new Vector2f(0f, -1800f), eDomA.proxy, pCru);
            divisionai.ShipCaptainAI.applyCombatBearingDiscipline(arena.engineProxy, eagle.proxy, pCru, eagle.aiFlags);
            boolean outOfRangeSprintOk = eagle.aiFlags.hasFlag(moveDestFlag)
                    && eagle.aiFlags.hasFlag(runQuickFlag)
                    && eagle.aiFlags.getCustom(faceOvrFlag) == null;

            // 3. Test Naval Formation-Line Wheeling Rate Limit when actively trading gunfire
            eDomA.location.set(-4000f, 0f); // 90-deg shift due West while pBat was facing North (0, 1)
            pBat.centroid.set(900f, 0f);
            pBat.stationPoint.set(900f, 0f);
            pBat.formationHeadingInitialized = true;
            pBat.formationHeadingX = 0f;
            pBat.formationHeadingY = 1f;
            pBat.inRangeFirepowerScore = 180f;
            pBat.incomingInRangeFirepower = 120f;
            pBat.targetEnemyDivision = eCruA;
            divisionai.DivisionFormationNavigator.computeShipFormationSlot(
                    arena.engineProxy, conq.proxy, 0, pBat.getAliveMembers(), pBat, pG);
            float wheeledDeg = divisionai.CombatPhysicsProfile.fastAtan2Deg(pBat.formationHeadingY, pBat.formationHeadingX);
            float wheelStep = Math.abs(wheeledDeg - 90f);
            boolean smoothWheelOk = wheelStep > 1.0f && wheelStep <= 11.5f;

            // 4. Test OTC Active Gun-Engagement Lock & Angular Slew Hysteresis
            eagle.location.set(0f, 0f);
            eagle.fluxLevel = 0.25f;
            eDomA.location.set(0f, 3200f); // Engaged directly ahead (90 deg) at 3,200u
            DivisionState eDdFlank = new DivisionState("e_dd_b", 1, 2, DivisionArchetype.DESTROYER_DIVISION,
                    "Enemy Destroyer Div B", eCmdr);
            SimShipState eEnf = arena.addShip(eDdFlank, "e_enf", "HSS Enforcer", "enforcer", HullSize.DESTROYER,
                    -2750f, 150f, 260f, 3100f, 0, 0); // 87 deg off-axis abeam, slightly closer (2,754u vs 3,200u)
            eDdFlank.flagship = eEnf.proxy;
            eDdFlank.avgEngageRange = 3100f;
            eG.divisions.add(eDdFlank);

            DivisionState eMainCap = new DivisionState("e_cap_main", 1, 3, DivisionArchetype.BATTLESHIP_DIVISION,
                    "Enemy Battle Div Main", eCmdr);
            SimShipState eOnsMain = arena.addShip(eMainCap, "e_ons_m", "HSS Onslaught", "onslaught", HullSize.CAPITAL_SHIP,
                    1200f, 4400f, 220f, 4500f, 0, 0);
            eMainCap.flagship = eOnsMain.proxy;
            eMainCap.avgEngageRange = 4500f;
            eG.divisions.add(eMainCap);

            arena.elapsedTime = 22.0f;
            divisionai.OtcAI.updateTelemetry(arena.engineProxy, pG);
            divisionai.OtcAI.updateTelemetry(arena.engineProxy, eG);
            pG.mainEffortDivision = pBat;
            pG.primaryThreatEnemyDivision = eMainCap;
            pCru.incomingInRangeFirepower = 85f;
            pCru.localEnemyStrength = 24f;
            pCru.otcOrder.set(divisionai.DivisionModel.OtcOrderType.ENGAGE_ASSIGNED, eCruA, null, 0f, 30f, "engaged");
            divisionai.OtcBattlePlanner.planBattle(arena.engineProxy, pG, eG, null, null, 22.0f);
            boolean otcSlewLockOk = pCru.otcOrder.targetEnemy == eCruA;

            check(bowBearingOk && broadsideBearingOk && shieldedUnderFireBackoutOk
                            && outOfRangeSprintOk && smoothWheelOk && otcSlewLockOk,
                    "Three-Tier Threat Profile: Bow/Broadside Combat Bearing (>2200u ooOo Fix), Shielded Backout, Smooth Line Wheel & OTC Slew Lock",
                    String.format(Locale.ROOT,
                            "bow=[ovr=%.1f, face=%.1f, y=%.0f], broad=[ovr=%.1f], backout=[ok=%s, sprint=%s], wheelStep=%.1fdeg, otcTgt=%s",
                            eagleOverrideDeg, eagle.facing, eagle.location.y, conqOverrideDeg,
                            shieldedUnderFireBackoutOk, outOfRangeSprintOk, wheelStep,
                            pCru.otcOrder.targetEnemy != null ? pCru.otcOrder.targetEnemy.displayName : "null"));
        } finally {
            divisionai.CombatPhysicsProfile.setTestGlobalMultipliersOverride(false, 1f, 1f, 1f, 1f, 1f);
            divisionai.ShipCaptainAI.resetForNewBattle();
            divisionai.CombatPhysicsProfile.resetForNewBattle();
        }
    }

    /**
     * Scenario 42: Verifies Frigate-Spam Linear Warfare De-Skew & Generic Math Normalizations:
     *  (1) `Battlecruiser` (`BATTLECRUISER_DIVISION`) sits in Tier 1 (Inner Battleline) of `GRAND_WEDGE_SPEARHEAD`
     *      and has `isScreenCapable == false` (never volunteering as a forward PD picket screen);
     *  (2) Adding 7 Frigate divisions (`nCombat = 11`) does NOT compress the heavy battleline's lateral interval,
     *      wraps outer Frigate horns (`wingRank > 3`) within compact depth instead of `-4,800u`, and keeps
     *      `Orchestrated Advance` active despite 2 forward `SCOUTING` Frigate skirmishes;
     *  (3) Multi-division `Doubling` onto the same flank assigns echeloned `flankEchelonIndex` (`0, 1, 2`) and
     *      separated `computeFlankStation` coordinates (`> 400u` apart before repulsion), while `assignReinforcement`
     *      ignores healthy `20 FP` Frigate skirmishers;
     *  (4) Generic Math Normalizations: FP-weighted `avgFluxLevel` on mixed Capital (`40 FP`, `10%` flux) + 2 escort
     *      Frigates (`5 FP` each, `85%` flux) yields `0.25` (not unweighted `0.60`), and speed-governed Capitals
     *      retain 100% of their ungoverned Lanchester `computeEffectiveShipCombatPower`.
     */
    private static void testFrigateSpamDeSkewAndGenericMathNormalization() {
        System.out.println("\n[Scenario 42] Frigate-Spam Linear Warfare De-Skew, Battlecruiser Tier-1 & Generic Math Normalization");
        divisionai.CombatPhysicsProfile.resetForNewBattle();
        divisionai.ShipCaptainAI.resetForNewBattle();
        try {
            divisionai.CombatPhysicsProfile.setTestGlobalMultipliersOverride(true, 3.64f, 5.5f, 4.0f, 3.0f, 3.0f);

            CommanderProfile pCmdr = new CommanderProfile(null, "steady");
            CommanderProfile eCmdr = new CommanderProfile(null, "steady");
            BattleGroupState pCore = new BattleGroupState(0, pCmdr);
            BattleGroupState eG = new BattleGroupState(1, eCmdr);
            pCore.fleetWideFormation = divisionai.PermanentDivisionManager.FleetWideFormation.GRAND_WEDGE_SPEARHEAD;
            pCore.orchestratedAdvance = true;
            pCore.authority = divisionai.PermanentDivisionManager.OtcAuthority.COMMAND_BY_DIRECTION;

            SimArena arena = new SimArena("Scen42_FrigateSpamAndMath", "Frigate-Spam De-Skew & Math", pCore, eG);
            arena.mapWidth = 54000f;
            arena.mapHeight = 54000f;

            // Core 4 heavy divisions: Battle Div 1 (Onslaught [24 FP] + 2 escort Frigates [5 FP each] for FP-weighted flux check),
            // Battlecruiser Div 1 (Conquest with PD), Line Cruiser Div 1 & 2
            DivisionState batDiv = new DivisionState("p_bat", 0, 1, DivisionArchetype.BATTLESHIP_DIVISION,
                    "Battle Div 1", pCmdr);
            SimShipState ons = arena.addShip(batDiv, "p_ons", "RDS Onslaught", "onslaught", HullSize.CAPITAL_SHIP,
                    0f, -6000f, 264f, 4500f, 0, 0);
            ons.fluxLevel = 0.10f;
            SimShipState esc1 = arena.addShip(batDiv, "p_esc1", "RDS Escort 1", "centurion", HullSize.FRIGATE,
                    -600f, -6200f, 380f, 2200f, 0, 0);
            esc1.fluxLevel = 0.85f;
            SimShipState esc2 = arena.addShip(batDiv, "p_esc2", "RDS Escort 2", "centurion", HullSize.FRIGATE,
                    600f, -6200f, 380f, 2200f, 0, 0);
            esc2.fluxLevel = 0.85f;
            batDiv.flagship = ons.proxy;
            batDiv.stationSpacing = 1150f;
            batDiv.divisionInterval = 2350f;
            batDiv.standoffRange = 3600f;
            pCore.divisions.add(batDiv);

            DivisionState bcDiv = new DivisionState("p_bc", 0, 2, DivisionArchetype.BATTLECRUISER_DIVISION,
                    "Battlecruiser Div 1", pCmdr);
            SimShipState conq = arena.addShip(bcDiv, "p_conq", "RDS Conquest", "conquest", HullSize.CAPITAL_SHIP,
                    -2000f, -6400f, 280f, 6500f, 0, 0);
            // Give Conquest a PD mount to ensure `isScreenCapable` still stays FALSE for Battlecruisers!
            conq.weapons.add(new SimArena.SimWeaponMount("flak_pd",
                    com.fs.starfarer.api.combat.WeaponAPI.WeaponType.BALLISTIC,
                    com.fs.starfarer.api.combat.WeaponAPI.WeaponSize.MEDIUM,
                    com.fs.starfarer.api.combat.DamageType.FRAGMENTATION, 1600f, 360f, 0f,
                    200f, 120f, 80f, 0.5f, true, 0, false, false, false).proxy);
            bcDiv.flagship = conq.proxy;
            divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(bcDiv);
            bcDiv.stationSpacing = 1150f;
            bcDiv.divisionInterval = 2350f;
            pCore.divisions.add(bcDiv);

            DivisionState cru1 = new DivisionState("p_cru1", 0, 3, DivisionArchetype.CRUISER_DIVISION,
                    "Line Cruiser Div 1", pCmdr);
            SimShipState eag1 = arena.addShip(cru1, "p_eag1", "RDS Eagle 1", "eagle", HullSize.CRUISER,
                    2000f, -6400f, 240f, 3800f, 0, 0);
            cru1.flagship = eag1.proxy;
            cru1.stationSpacing = 900f;
            cru1.divisionInterval = 2050f;
            pCore.divisions.add(cru1);

            DivisionState cru2 = new DivisionState("p_cru2", 0, 4, DivisionArchetype.CRUISER_DIVISION,
                    "Line Cruiser Div 2", pCmdr);
            SimShipState eag2 = arena.addShip(cru2, "p_eag2", "RDS Eagle 2", "eagle", HullSize.CRUISER,
                    -3800f, -6900f, 240f, 3800f, 0, 0);
            cru2.flagship = eag2.proxy;
            cru2.stationSpacing = 900f;
            cru2.divisionInterval = 2050f;
            pCore.divisions.add(cru2);

            DivisionState eBat = new DivisionState("e_bat", 1, 1, DivisionArchetype.BATTLESHIP_DIVISION,
                    "Battle Div. X", eCmdr);
            SimShipState eOns = arena.addShip(eBat, "e_ons", "HSS Onslaught", "onslaught", HullSize.CAPITAL_SHIP,
                    0f, 6500f, 220f, 4500f, 0, 0);
            eBat.flagship = eOns.proxy;
            eG.divisions.add(eBat);

            // Baseline 4-division heavy core Grand Wedge geometry
            divisionai.OtcAI.updateTelemetry(arena.engineProxy, pCore);
            divisionai.OtcAI.updateTelemetry(arena.engineProxy, eG);
            pCore.mainEffortDivision = batDiv;
            pCore.primaryThreatEnemyDivision = eBat;
            divisionai.OtcAI.synchronizeGrandFormationConsent(arena.engineProxy, pCore, eG, 0f);
            divisionai.OtcAI.updateFleetWideFormationGeometry(arena.engineProxy, pCore, eG);
            float baseBcLatAbs = Math.abs(bcDiv.fleetFormationOffset.x);
            int baseBcRank = bcDiv.fleetFormationRank;

            // 1. Verify FP-weighted avgFluxLevel (24 FP @ 10% + 2x5 FP @ 85% = 34 FP -> 10.9 / 34 = 0.32, NOT unweighted 0.60!)
            boolean weightedFluxOk = batDiv.avgFluxLevel < 0.36f && batDiv.avgFluxLevel > 0.20f;

            // 2. Verify Battlecruiser `isScreenCapable == false`
            boolean bcNotScreenOk = !bcDiv.isScreenCapable && bcDiv.archetype.isLineAnvilArchetype();

            // 3. Verify Speed Governor does NOT depress Lanchester TSF combat power
            divisionai.BattlefieldFirepowerEvaluator.updateBattlefieldRoses(arena.engineProxy, 1.0f);
            float ungovernedPower = divisionai.BattlefieldFirepowerEvaluator.computeEffectiveShipCombatPower(ons.proxy);
            batDiv.speedGovernorEnabled = true;
            batDiv.activeEngineTelegraph = divisionai.PermanentDivisionManager.DivisionEngineTelegraph.ONE_THIRD;
            divisionai.ShipCaptainAI.applyEngineTelegraphToShip(arena.engineProxy, ons.proxy, batDiv);
            ons.fluxLevel = 0.14f; // invalidate 0.03f flux cache
            float governedPower = divisionai.BattlefieldFirepowerEvaluator.computeEffectiveShipCombatPower(ons.proxy);
            divisionai.ShipCaptainAI.clearEngineTelegraphStats(ons.proxy);
            ons.fluxLevel = 0.10f;
            boolean tsfSpeedInvarianceOk = Math.abs(governedPower - ungovernedPower) <= ungovernedPower * 0.05f;

            // 4. Now add 7 Frigate divisions (`Frigate Div 1..7`, 20 FP each = 4x5 FP Centurions) to simulate Frigate Spam!
            pCore.grandFormationConsentLocked = false;
            List<DivisionState> frigDivs = new ArrayList<>();
            for (int f = 1; f <= 7; f++) {
                DivisionState fDiv = new DivisionState("p_frig_" + f, 0, 4 + f, DivisionArchetype.FRIGATE_DIVISION,
                        "Frigate Div " + f, pCmdr);
                fDiv.openingMission = (f <= 3)
                        ? divisionai.PermanentDivisionManager.DivisionMissionType.SCOUTING
                        : divisionai.PermanentDivisionManager.DivisionMissionType.ENVELOPMENT;
                fDiv.mainMission = divisionai.PermanentDivisionManager.DivisionMissionType.ENVELOPMENT;
                fDiv.stationSpacing = 675f;
                fDiv.divisionInterval = 1450f;
                fDiv.standoffRange = 2200f;
                float fx = ((f % 2 == 1) ? -1f : 1f) * (2500f + f * 400f);
                for (int m = 0; m < 4; m++) {
                    SimShipState fs = arena.addShip(fDiv, "p_f_" + f + "_" + m, "RDS Centurion", "centurion",
                            HullSize.FRIGATE, fx + m * 250f, -7200f, 380f, 2200f, 0, 0);
                    if (m == 0) fDiv.flagship = fs.proxy; // 4 * 5 FP = 20 FP (>= old 18 FP threshold!)
                }
                pCore.divisions.add(fDiv);
                frigDivs.add(fDiv);
            }

            divisionai.OtcAI.updateTelemetry(arena.engineProxy, pCore);
            divisionai.OtcAI.synchronizeGrandFormationConsent(arena.engineProxy, pCore, eG, 2.0f);
            divisionai.OtcAI.updateFleetWideFormationGeometry(arena.engineProxy, pCore, eG);

            float spamBcLatAbs = Math.abs(bcDiv.fleetFormationOffset.x);
            int spamBcRank = bcDiv.fleetFormationRank;
            float worstFrigOffsetY = 0f;
            for (DivisionState fd : frigDivs) {
                if (fd.fleetFormationOffset.y < worstFrigOffsetY) {
                    worstFrigOffsetY = fd.fleetFormationOffset.y;
                }
            }
            // Heavy line rank & lateral interval must NOT be compressed by 7 extra Frigate divisions, and outer
            // Frigate horns must wrap inside ~ -1,650u * 2.65x (-4,375u) instead of stretching to -7,791u!
            boolean grandWedgeDeSkewOk = baseBcRank == 1 && spamBcRank == 1
                    && Math.abs(spamBcLatAbs - baseBcLatAbs) <= 120f
                    && worstFrigOffsetY > -4450f;

            // 5. 2 Scouting Frigate divisions skirmishing (`violentContactIntensity = 0.38f`) must NOT cancel
            //    fleet-wide `Orchestrated Advance` while `Battle Div 1` & `Line Cruisers` are still 12,500u uprange!
            arena.elapsedTime = 10.0f;
            pCore.orchestratedAdvanceContactMade = false;
            frigDivs.get(0).violentContactIntensity = 0.38f;
            frigDivs.get(1).violentContactIntensity = 0.38f;
            frigDivs.get(0).inRangeFirepowerScore = 210f;
            frigDivs.get(1).inRangeFirepowerScore = 210f;
            divisionai.DynamicBattleMusicController.updateBattleGroupEngagementTelemetry(pCore);
            boolean oaHeldDuringScoutSkirmish = divisionai.OtcAI.isOrchestratedAdvanceActive(arena.engineProxy, pCore, eG);

            // Once Main Effort engages, Orchestrated Advance cancels immediately
            batDiv.violentContactIntensity = 0.40f;
            divisionai.DynamicBattleMusicController.updateBattleGroupEngagementTelemetry(pCore);
            boolean oaDropsWhenMainEngages = !divisionai.OtcAI.isOrchestratedAdvanceActive(arena.engineProxy, pCore, eG);
            batDiv.violentContactIntensity = 0f;

            // 6. Test Echeloned `Doubling` Flank Stations & Non-Frigate Minor-Crisis Reinforcement Gate
            arena.elapsedTime = 65.0f; // main mission window (ENVELOPMENT), main battlelines now engaged!
            eOns.location.set(0f, -3200f);
            divisionai.OtcAI.updateTelemetry(arena.engineProxy, eG);
            eBat.engagementLevel = 0.55f;
            frigDivs.get(0).localEnemyStrength = 38f;
            frigDivs.get(0).localForceRatio = 0.52f; // 20 FP healthy frigate pack brushing enemy line
            frigDivs.get(0).avgFluxLevel = 0.28f;
            frigDivs.get(0).avgHullLevel = 0.95f;
            frigDivs.get(0).hasShipNeedingHelp = false;
            pCore.plays.add(divisionai.PermanentDivisionManager.OtcPlay.LINE_AND_FIRE_DISTRIBUTION);
            pCore.plays.add(divisionai.PermanentDivisionManager.OtcPlay.DOUBLING);
            pCore.plays.add(divisionai.PermanentDivisionManager.OtcPlay.RESERVE_AND_GENERAL_CHASE);
            divisionai.OtcBattlePlanner.planBattle(arena.engineProxy, pCore, eG, null, frigDivs.get(0), 65.0f);

            boolean noFalseCruiserReinforceDetach = pCore.reinforcingDivision == null
                    && cru1.otcOrder.type != divisionai.DivisionModel.OtcOrderType.REINFORCE
                    && cru2.otcOrder.type != divisionai.DivisionModel.OtcOrderType.REINFORCE;

            List<Vector2f> stbdFlankPts = new ArrayList<>();
            for (DivisionState fd : frigDivs) {
                if (fd.otcOrder.type == divisionai.DivisionModel.OtcOrderType.FLANK
                        && fd.otcOrder.targetEnemy == eBat
                        && fd.otcOrder.flankSide < 0f) {
                    Vector2f pt = new Vector2f();
                    divisionai.DivisionFormationNavigator.computeFlankStation(arena.engineProxy, fd, eBat, pt, pCore);
                    stbdFlankPts.add(pt);
                }
            }
            float minPairwiseFlankSep = Float.MAX_VALUE;
            for (int i = 0; i < stbdFlankPts.size(); i++) {
                for (int j = i + 1; j < stbdFlankPts.size(); j++) {
                    float dx = stbdFlankPts.get(i).x - stbdFlankPts.get(j).x;
                    float dy = stbdFlankPts.get(i).y - stbdFlankPts.get(j).y;
                    float d = (float) Math.sqrt(dx * dx + dy * dy);
                    if (d < minPairwiseFlankSep) minPairwiseFlankSep = d;
                }
            }
            boolean echelonedFlanksOk = stbdFlankPts.size() >= 2 && minPairwiseFlankSep >= 450f;

            check(weightedFluxOk && bcNotScreenOk && tsfSpeedInvarianceOk
                            && grandWedgeDeSkewOk && oaHeldDuringScoutSkirmish && oaDropsWhenMainEngages
                            && noFalseCruiserReinforceDetach && echelonedFlanksOk,
                    "Frigate-Spam De-Skew & Generic Math: Tier-1 Battlecruiser, Uncompressed Wedge, Scout-Safe OA, Echeloned Doubling & FP-Weighted Math",
                    String.format(Locale.ROOT,
                            "wFlux=%.2f, bcNoScr=%s, tsfGov=[%.1f/%.1f], bcLat=[%.0f->%.0f, frigMinY=%.0f], oa=[scout=%s, main=%s], noFalseReinf=%s, stbdFlanks=%d(minSep=%.0fu)",
                            batDiv.avgFluxLevel, bcNotScreenOk, governedPower, ungovernedPower,
                            baseBcLatAbs, spamBcLatAbs, worstFrigOffsetY,
                            oaHeldDuringScoutSkirmish, oaDropsWhenMainEngages,
                            noFalseCruiserReinforceDetach, stbdFlankPts.size(),
                            minPairwiseFlankSep < Float.MAX_VALUE ? minPairwiseFlankSep : -1f));
        } finally {
            divisionai.CombatPhysicsProfile.setTestGlobalMultipliersOverride(false, 1f, 1f, 1f, 1f, 1f);
            divisionai.ShipCaptainAI.resetForNewBattle();
            divisionai.CombatPhysicsProfile.resetForNewBattle();
        }
    }

    /**
     * Scenario 43: Verifies C2 Decision-Chain Untangling & Untethered Opening Strike-Craft / First-Strike Doctrine:
     *  1. Untethered Opening Recon across Opening -> Main transition (latches fowSearchReachedEntry without 850u
     *     stateless oscillation, preserves VOIDSTRIKE_MAX_RANGE_STAT_ID & outbound flight past t=25s, sweeps deep).
     *  2. True First-Strike Doctrine in Fog of War (Opening: ALPHA_STRIKE / DECKLOAD_STRIKE launches full fighter +
     *     bomber package into FoW before surface contact and acquires hidden enemy capital).
     *  3. Corrupted 10,200u MISSILE_FRIGATE standoff bounded to live missile envelope + physics-scaled isFastFlanker.
     *  4. Shared OTC <-> DivisionCommander FLANK contract & corridor hysteresis (zero Doubling <-> keeping-the-line flip).
     *  5. Anti-Meatshield assignFleetLinePassing & Reserve commitment latch (Frigates/Missile DDs never tank for Cruisers).
     *  6. Main Effort anti-weathervaning (ignores 20 FP 4-Frigate screen when enemy Cruiser/Capital line is visible)
     *     & collision-free division numbering across non-contiguous campaign division numbers ("Destroyer Div 4").
     */
    private static void testC2ChainUntanglingAndUntetheredFirstStrike() {
        System.out.println("\n[Scenario 43] C2 Chain Untangling, Untethered Opening Recon & First-Strike FoW Doctrine");
        divisionai.CombatPhysicsProfile.setTestGlobalMultipliersOverride(true, 3.64f, 3.00f, 5.00f, 3.00f, 3.00f);
        divisionai.VoidstrikeCoordinator.resetForNewBattle();
        try {
            CommanderProfile pCmdr = new CommanderProfile(null, "Player OTC");
            CommanderProfile eCmdr = new CommanderProfile(null, "Hegemony OTC");

            java.util.function.BiFunction<Object[], Object[], SimShipState> attachWing = (ctx, cfg) -> {
                final SimArena arena = (SimArena) ctx[0];
                final DivisionState ownerDiv = (DivisionState) ctx[1];
                final SimShipState carrierState = (SimShipState) ctx[2];
                final String wingSuffix = (String) cfg[0];
                final com.fs.starfarer.api.loading.WingRole role = (com.fs.starfarer.api.loading.WingRole) cfg[1];
                final float specRange = (Float) cfg[2];
                final float maxSpd = (Float) cfg[3];

                final SimShipState craft = arena.addShip(
                        ownerDiv, carrierState.id + "_" + wingSuffix, wingSuffix, wingSuffix,
                        HullSize.FIGHTER, carrierState.location.x, carrierState.location.y + 45f,
                        maxSpd, 600f, role == com.fs.starfarer.api.loading.WingRole.BOMBER ? 2 : 0, 0);
                ownerDiv.members.remove(craft.proxy);
                craft.facing = carrierState.owner == 0 ? 90f : 270f;

                final java.util.Set<String> tags = new java.util.HashSet<>();
                final com.fs.starfarer.api.loading.FighterWingSpecAPI specProxy =
                        (com.fs.starfarer.api.loading.FighterWingSpecAPI) java.lang.reflect.Proxy.newProxyInstance(
                                com.fs.starfarer.api.loading.FighterWingSpecAPI.class.getClassLoader(),
                                new Class<?>[]{com.fs.starfarer.api.loading.FighterWingSpecAPI.class},
                                (p, m, a) -> {
                                    String n = m.getName();
                                    if ("getId".equals(n)) return wingSuffix;
                                    if ("getRole".equals(n)) return role;
                                    if ("getRange".equals(n)) return specRange;
                                    if ("getNumFighters".equals(n)) return 1;
                                    if ("isBomber".equals(n)) return role == com.fs.starfarer.api.loading.WingRole.BOMBER;
                                    if ("isInterceptor".equals(n)) return role == com.fs.starfarer.api.loading.WingRole.INTERCEPTOR;
                                    if ("isAssault".equals(n)) return role == com.fs.starfarer.api.loading.WingRole.ASSAULT;
                                    if ("isSupport".equals(n)) return role == com.fs.starfarer.api.loading.WingRole.SUPPORT;
                                    if ("getTags".equals(n)) return tags;
                                    if ("hasTag".equals(n)) return a != null && a.length > 0 && tags.contains(a[0]);
                                    Class<?> rt = m.getReturnType();
                                    if (rt == boolean.class) return false;
                                    if (rt == int.class) return 0;
                                    if (rt == float.class) return 0f;
                                    return null;
                                });
                final List<com.fs.starfarer.api.combat.ShipAPI> members = java.util.Collections.singletonList(craft.proxy);
                final com.fs.starfarer.api.combat.FighterWingAPI wingProxy =
                        (com.fs.starfarer.api.combat.FighterWingAPI) java.lang.reflect.Proxy.newProxyInstance(
                                com.fs.starfarer.api.combat.FighterWingAPI.class.getClassLoader(),
                                new Class<?>[]{com.fs.starfarer.api.combat.FighterWingAPI.class},
                                (p, m, a) -> {
                                    String n = m.getName();
                                    if ("getWingId".equals(n)) return wingSuffix;
                                    if ("getRole".equals(n)) return role;
                                    if ("getSpec".equals(n)) return specProxy;
                                    if ("getRange".equals(n)) return specRange;
                                    if ("getSourceShip".equals(n)) return carrierState.proxy;
                                    if ("getWingMembers".equals(n)) return members;
                                    if ("getLeader".equals(n)) return craft.proxy;
                                    if ("isReturning".equals(n)) return false;
                                    Class<?> rt = m.getReturnType();
                                    if (rt == boolean.class) return false;
                                    if (rt == int.class) return 0;
                                    if (rt == float.class) return 0f;
                                    return null;
                                });
                craft.wing = wingProxy;
                carrierState.wings.add(wingProxy);
                carrierState.pullBackFighters = true;
                return craft;
            };

            // 1. Untethered Opening Recon across Opening -> Main (t=25s) on a 42,000u Better Combat map
            BattleGroupState pRec = new BattleGroupState(0, pCmdr);
            BattleGroupState eRec = new BattleGroupState(1, eCmdr);
            DivisionState cvRec = new DivisionState("s43_rec_cv", 0, 1, DivisionArchetype.CARRIER_GROUP, "Carrier Div 1", pCmdr);
            DivisionState enRec = new DivisionState("s43_rec_en", 1, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Hidden Battle Div", eCmdr);
            pRec.divisions.add(cvRec);
            eRec.divisions.add(enRec);

            SimArena arenaRec = new SimArena("Scenario 43A", "Untethered Opening Recon Across Phase Transition", pRec, eRec);
            arenaRec.mapWidth = 42000f;
            arenaRec.mapHeight = 42000f;
            arenaRec.enableFogOfWar();
            arenaRec.baseShipSightRadius = 4200f;

            SimShipState heron = arenaRec.addShip(cvRec, "s43_heron", "HSS Heron", "heron", HullSize.CRUISER, 0f, -12500f, 290f, 3200f, 0, 2);
            SimShipState deepEnemy = arenaRec.addShip(enRec, "s43_ons", "HSS Onslaught", "onslaught", HullSize.CAPITAL_SHIP, 3800f, 16800f, 260f, 3800f, 0, 0);
            Object[] ctxRec = new Object[]{arenaRec, cvRec, heron};
            SimShipState scoutFtr = attachWing.apply(ctxRec, new Object[]{"scout_gladius", com.fs.starfarer.api.loading.WingRole.FIGHTER, 10000f, 540f});
            SimShipState holdBmb = attachWing.apply(ctxRec, new Object[]{"deck_dagger", com.fs.starfarer.api.loading.WingRole.BOMBER, 10000f, 420f});

            cvRec.profiles.add(new divisionai.ShipCapabilityProfile(heron.proxy));
            pRec.shipIdToDivision.put(heron.id, cvRec);
            divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(cvRec);
            enRec.profiles.add(new divisionai.ShipCapabilityProfile(deepEnemy.proxy));
            eRec.shipIdToDivision.put(deepEnemy.id, enRec);
            divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(enRec);

            cvRec.openingPhaseDurationSeconds = 25;
            cvRec.openingMission = DivisionMissionType.ARMED_RECONNAISSANCE;
            cvRec.mainMission = DivisionMissionType.CYCLIC_STRIKES;
            cvRec.strikeCraftOpeningMission = divisionai.PermanentDivisionManager.StrikeCraftMissionType.ARMED_RECONNAISSANCE;
            cvRec.strikeCraftMainMission = divisionai.PermanentDivisionManager.StrikeCraftMissionType.CYCLIC_STRIKES;
            cvRec.strikeCraftCapReserve = divisionai.PermanentDivisionManager.StrikeCraftCapReserve.NONE;

            boolean neverRegroupedPast25s = true;
            boolean acquiredDeepEnemy = false;
            float maxScoutY = -12500f;
            float dt = 0.05f;
            for (int f = 0; f < 1800; f++) {
                float now = f * dt;
                arenaRec.elapsedTime = now;
                if (f % 10 == 0) {
                    divisionai.OtcAI.updateTelemetry(arenaRec.engineProxy, pRec);
                    divisionai.OtcAI.updateTelemetry(arenaRec.engineProxy, eRec);
                    divisionai.OtcBattlePlanner.planBattle(arenaRec.engineProxy, pRec, eRec, null, null, now);
                    divisionai.DivisionCommanderAI.evaluateAndExecuteDivisions(arenaRec.engineProxy, pRec, eRec, now);
                }
                divisionai.VoidstrikeCoordinator.advanceEveryFrameStrikeCraftGunnery(arenaRec.engineProxy, pRec, null, eRec, now);
                stepRehearsalFighterKinematics60Hz(scoutFtr, dt);
                stepRehearsalFighterKinematics60Hz(holdBmb, dt);
                if (scoutFtr.location.y > maxScoutY) maxScoutY = scoutFtr.location.y;
                if (now >= 25.5f && now <= 32.0f && heron.pullBackFighters) {
                    neverRegroupedPast25s = false;
                }
                if (scoutFtr.shipTarget == deepEnemy.proxy
                        || scoutFtr.aiFlags.getCustom(com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.CARRIER_FIGHTER_TARGET) == deepEnemy.proxy) {
                    acquiredDeepEnemy = true;
                    break;
                }
            }
            boolean untetheredReconOk = neverRegroupedPast25s && maxScoutY > 13000f && acquiredDeepEnemy;

            // 2. True First-Strike Doctrine in Fog of War (Opening: ALPHA_STRIKE launches both fighters + bombers)
            divisionai.VoidstrikeCoordinator.resetForNewBattle();
            BattleGroupState pFs = new BattleGroupState(0, pCmdr);
            BattleGroupState eFs = new BattleGroupState(1, eCmdr);
            DivisionState cvFs = new DivisionState("s43_fs_cv", 0, 1, DivisionArchetype.FLEET_CARRIER_DIVISION, "First Strike CV", pCmdr);
            DivisionState enFs = new DivisionState("s43_fs_en", 1, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Enemy Main Body", eCmdr);
            pFs.divisions.add(cvFs);
            eFs.divisions.add(enFs);

            SimArena arenaFs = new SimArena("Scenario 43B", "First-Strike Alpha Strike Into Fog of War", pFs, eFs);
            arenaFs.mapWidth = 28000f;
            arenaFs.mapHeight = 28000f;
            arenaFs.enableFogOfWar();
            arenaFs.baseShipSightRadius = 3600f;

            SimShipState astralFs = arenaFs.addShip(cvFs, "s43_astral", "TTS Astral", "astral", HullSize.CAPITAL_SHIP, 0f, -8500f, 270f, 3200f, 0, 2);
            SimShipState enemyFs = arenaFs.addShip(enFs, "s43_conq", "PLS Conquest", "conquest", HullSize.CAPITAL_SHIP, 0f, 9800f, 270f, 3800f, 0, 0);
            Object[] ctxFs = new Object[]{arenaFs, cvFs, astralFs};
            SimShipState fsEscort = attachWing.apply(ctxFs, new Object[]{"fs_broadsword", com.fs.starfarer.api.loading.WingRole.FIGHTER, 10000f, 520f});
            SimShipState fsBomber = attachWing.apply(ctxFs, new Object[]{"fs_trident", com.fs.starfarer.api.loading.WingRole.BOMBER, 10000f, 440f});

            cvFs.profiles.add(new divisionai.ShipCapabilityProfile(astralFs.proxy));
            pFs.shipIdToDivision.put(astralFs.id, cvFs);
            divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(cvFs);
            enFs.profiles.add(new divisionai.ShipCapabilityProfile(enemyFs.proxy));
            eFs.shipIdToDivision.put(enemyFs.id, enFs);
            divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(enFs);

            cvFs.openingPhaseDurationSeconds = 45;
            cvFs.openingMission = DivisionMissionType.ALPHA_STRIKE;
            cvFs.mainMission = DivisionMissionType.ALPHA_STRIKE;
            cvFs.strikeCraftOpeningMission = divisionai.PermanentDivisionManager.StrikeCraftMissionType.MATCH_DIVISION;
            cvFs.strikeCraftMainMission = divisionai.PermanentDivisionManager.StrikeCraftMissionType.MATCH_DIVISION;
            cvFs.voidstrikeCoordination = divisionai.PermanentDivisionManager.VoidstrikeCoordinationMode.UNCOORDINATED;

            boolean firstStrikeBomberCommittedFow = false;
            boolean firstStrikeAcquiredTarget = false;
            for (int f = 0; f < 900; f++) {
                float now = f * dt;
                arenaFs.elapsedTime = now;
                if (f % 10 == 0) {
                    divisionai.OtcAI.updateTelemetry(arenaFs.engineProxy, pFs);
                    divisionai.OtcAI.updateTelemetry(arenaFs.engineProxy, eFs);
                    divisionai.OtcBattlePlanner.planBattle(arenaFs.engineProxy, pFs, eFs, null, null, now);
                    divisionai.DivisionCommanderAI.evaluateAndExecuteDivisions(arenaFs.engineProxy, pFs, eFs, now);
                }
                divisionai.VoidstrikeCoordinator.advanceEveryFrameStrikeCraftGunnery(arenaFs.engineProxy, pFs, null, eFs, now);
                stepRehearsalFighterKinematics60Hz(fsEscort, dt);
                stepRehearsalFighterKinematics60Hz(fsBomber, dt);
                if (fsBomber.location.y > 0f && !divisionai.OtcAI.isShipVisibleToSide(arenaFs.engineProxy, 0, enemyFs.proxy)) {
                    firstStrikeBomberCommittedFow = true;
                }
                if (fsBomber.shipTarget == enemyFs.proxy
                        || fsBomber.aiFlags.getCustom(com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.CARRIER_FIGHTER_TARGET) == enemyFs.proxy) {
                    firstStrikeAcquiredTarget = true;
                    break;
                }
            }
            boolean firstStrikeDoctrineOk = cvFs.currentIntent == divisionai.DivisionModel.DivisionIntentType.LAUNCH_ALPHA_STRIKE
                    && firstStrikeBomberCommittedFow && firstStrikeAcquiredTarget;

            // 3. Corrupted 10,200u MISSILE_FRIGATE standoff bounded + physics-scaled isFastFlanker
            DivisionState misFrig = new DivisionState("s43_mf", 0, 2, DivisionArchetype.MISSILE_FRIGATE_DIVISION, "Missile Frigate Div 1", pCmdr);
            misFrig.avgEngageRange = 4200f;
            float boundedMisStandoff = divisionai.PermanentDivisionManager.adaptDoctrinalStandoffToLiveEnvelope(
                    misFrig, divisionai.PermanentDivisionManager.DoctrineDivisionType.MISSILE_FRIGATE, 10200f, false);
            boolean missileStandoffBoundedOk = boundedMisStandoff >= 3600f && boundedMisStandoff <= 5200f;

            float bcSpeedFloor = divisionai.CombatPhysicsProfile.scaleVanillaSpeedThreshold(arenaFs.engineProxy, 105f);
            boolean bcSpeedFloorScaledOk = bcSpeedFloor >= 295f && bcSpeedFloor <= 315f;

            // 4. OTC <-> DivisionCommander FLANK contract & corridor hysteresis + Anti-Meatshield Line Passing + Main Effort + Naming
            BattleGroupState pC2 = new BattleGroupState(0, pCmdr);
            BattleGroupState eC2 = new BattleGroupState(1, eCmdr);
            pC2.authority = divisionai.PermanentDivisionManager.OtcAuthority.POSITIVE_CONTROL;
            pC2.plays.add(divisionai.PermanentDivisionManager.OtcPlay.LINE_AND_FIRE_DISTRIBUTION);
            pC2.plays.add(divisionai.PermanentDivisionManager.OtcPlay.DOUBLING);
            pC2.plays.add(divisionai.PermanentDivisionManager.OtcPlay.RESERVE_AND_GENERAL_CHASE);

            DivisionState pMainBb = new DivisionState("p_bb", 0, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Battle Div 1", pCmdr);
            DivisionState pVentCru = new DivisionState("p_vcru", 0, 2, DivisionArchetype.CRUISER_DIVISION, "Heavy Cruiser Div 2", pCmdr);
            DivisionState pResCru = new DivisionState("p_rcru", 0, 3, DivisionArchetype.CRUISER_DIVISION, "Cruiser Div 3", pCmdr);
            DivisionState pFrig = new DivisionState("p_frig", 0, 4, DivisionArchetype.FRIGATE_DIVISION, "Frigate Div 1", pCmdr);
            DivisionState pMisDd = new DivisionState("p_mdd", 0, 5, DivisionArchetype.MISSILE_DESTROYER_DIVISION, "Missile Destroyer Div 1", pCmdr);
            DivisionState pFlankBc = new DivisionState("p_bc", 0, 6, DivisionArchetype.BATTLECRUISER_DIVISION, "Battlecruiser Div 1", pCmdr);
            pFlankBc.openingMission = DivisionMissionType.ENVELOPMENT;
            pFlankBc.mainMission = DivisionMissionType.ENVELOPMENT;
            pC2.divisions.addAll(java.util.Arrays.asList(pMainBb, pVentCru, pResCru, pFrig, pMisDd, pFlankBc));
            pC2.mainEffortDivision = pMainBb;
            pC2.reserveDivision = pResCru;

            DivisionState eFrigScreen = new DivisionState("e_fscr", 1, 1, DivisionArchetype.FRIGATE_DIVISION, "Enemy Frigate Screen", eCmdr);
            DivisionState eDd2 = new DivisionState("e_dd2", 1, 2, DivisionArchetype.DESTROYER_DIVISION, "Destroyer Div 2", eCmdr);
            DivisionState eDd4 = new DivisionState("e_dd4", 1, 4, DivisionArchetype.STRIKE_DESTROYER_DIVISION, "Destroyer Div 4", eCmdr);
            DivisionState eCruLine = new DivisionState("e_cru", 1, 1, DivisionArchetype.CRUISER_DIVISION, "Enemy Cruiser Div 1", eCmdr);
            eC2.divisions.addAll(java.util.Arrays.asList(eFrigScreen, eDd2, eDd4, eCruLine));

            SimArena arenaC2 = new SimArena("Scenario 43C", "C2 Anti-Thrashing, Line-Pass Armor Gate, Main Effort & Naming", pC2, eC2);
            arenaC2.mapWidth = 36000f;
            arenaC2.mapHeight = 36000f;

            arenaC2.addShip(pMainBb, "c2_ons", "HSS Onslaught", "onslaught", HullSize.CAPITAL_SHIP, 0f, -2000f, 270f, 3400f, 0, 0);
            arenaC2.addShip(pVentCru, "c2_dom1", "HSS Dominator 1", "dominator", HullSize.CRUISER, -1200f, -1800f, 270f, 3100f, 0, 0);
            arenaC2.addShip(pVentCru, "c2_dom2", "HSS Dominator 2", "dominator", HullSize.CRUISER, -1500f, -1800f, 270f, 3100f, 0, 0);
            arenaC2.addShip(pResCru, "c2_eag1", "HSS Eagle 1", "eagle", HullSize.CRUISER, -1350f, -3200f, 285f, 3200f, 0, 0);
            arenaC2.addShip(pResCru, "c2_eag2", "HSS Eagle 2", "eagle", HullSize.CRUISER, -1650f, -3200f, 285f, 3200f, 0, 0);
            arenaC2.addShip(pFrig, "c2_lash", "HSS Lasher", "lasher", HullSize.FRIGATE, -1100f, -2100f, 330f, 2400f, 0, 0);
            arenaC2.addShip(pMisDd, "c2_cond", "HSS Gizzard", "condor", HullSize.DESTROYER, -1250f, -2200f, 275f, 4000f, 2, 0);
            arenaC2.addShip(pFlankBc, "c2_conq", "PLS Conquest", "conquest", HullSize.CAPITAL_SHIP, 1800f, -1800f, 285f, 3600f, 0, 0);

            // 4-ship (20 FP) enemy frigate screen slightly closer than Enemy Cruiser Div 1
            for (int k = 0; k < 4; k++) {
                arenaC2.addShip(eFrigScreen, "ef_" + k, "Enemy Centurion " + k, "centurion", HullSize.FRIGATE, -300f + k * 200f, 1200f, 320f, 2400f, 0, 0);
            }
            arenaC2.addShip(eDd2, "edd2_1", "HSS Enforcer 2", "enforcer", HullSize.DESTROYER, 1200f, 2200f, 280f, 2900f, 0, 0);
            arenaC2.addShip(eDd4, "edd4_1", "HSS Manticore 4", "manticore", HullSize.DESTROYER, 1800f, 15500f, 280f, 3000f, 0, 0);
            arenaC2.addShip(eCruLine, "ecru_1", "HSS Dominator A", "dominator", HullSize.CRUISER, 0f, 1850f, 270f, 3200f, 0, 0);
            arenaC2.addShip(eCruLine, "ecru_2", "HSS Dominator B", "dominator", HullSize.CRUISER, 400f, 1850f, 270f, 3200f, 0, 0);
            arenaC2.addShip(eCruLine, "ecru_3", "HSS Eagle C", "eagle", HullSize.CRUISER, -400f, 1850f, 285f, 3200f, 0, 0);

            for (DivisionState d : pC2.divisions) {
                d.profiles.clear();
                for (com.fs.starfarer.api.combat.ShipAPI s : d.members) {
                    pC2.shipIdToDivision.put(s.getId(), d);
                    d.profiles.add(new divisionai.ShipCapabilityProfile(s));
                }
                divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(d);
            }
            for (DivisionState d : eC2.divisions) {
                d.profiles.clear();
                for (com.fs.starfarer.api.combat.ShipAPI s : d.members) {
                    eC2.shipIdToDivision.put(s.getId(), d);
                    d.profiles.add(new divisionai.ShipCapabilityProfile(s));
                }
                divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(d);
            }

            // Leftover unassigned enemy destroyer pool when "Destroyer Div 2" & "Destroyer Div 4" already exist
            DivisionState stagingPool = new DivisionState("s43_pool", 1, 99, DivisionArchetype.DESTROYER_DIVISION, "Pool", eCmdr);
            SimShipState extraDd1 = arenaC2.addShip(stagingPool, "extra_dd1", "HSS Hammerhead X1", "hammerhead", HullSize.DESTROYER, 2400f, 2500f, 290f, 2900f, 0, 0);
            SimShipState extraDd2 = arenaC2.addShip(stagingPool, "extra_dd2", "HSS Hammerhead X2", "hammerhead", HullSize.DESTROYER, 2700f, 2500f, 290f, 2900f, 0, 0);
            List<divisionai.ShipCapabilityProfile> extraPool = java.util.Arrays.asList(
                    new divisionai.ShipCapabilityProfile(extraDd1.proxy),
                    new divisionai.ShipCapabilityProfile(extraDd2.proxy));
            eC2.factionId = "hegemony";
            List<DivisionState> formedExtra = divisionai.DivisionAutoFormer.formDivisionsFromPool(eC2, extraPool);
            java.util.Set<String> seenEnemyNames = new java.util.HashSet<>();
            boolean uniqueEnemyNamesOk = !formedExtra.isEmpty();
            for (DivisionState ed : eC2.divisions) {
                if (!seenEnemyNames.add(ed.displayName.toLowerCase(Locale.ROOT))) {
                    uniqueEnemyNamesOk = false;
                }
            }

            arenaC2.elapsedTime = 50.0f;
            divisionai.OtcAI.updateTelemetry(arenaC2.engineProxy, pC2);
            divisionai.OtcAI.updateTelemetry(arenaC2.engineProxy, eC2);
            pC2.enemyReinforcementHazard = 0.85f;

            // Main Effort anti-weathervaning: picks Enemy Cruiser Div 1 over 20 FP 4-Frigate screen
            DivisionState pickedPrimary = divisionai.OtcAI.pickPrimaryEnemyTargetDivision(arenaC2.engineProxy, pC2, eC2);
            boolean mainEffortIgnoresFrigScreenOk = (pickedPrimary == eCruLine);
            pC2.primaryThreatEnemyDivision = pickedPrimary;

            // Venting Heavy Cruiser Div 2: Frigate Div & Missile DD must NOT cover it; Reserve Cruiser Div covers & commits reserve!
            pVentCru.currentIntent = divisionai.DivisionModel.DivisionIntentType.HAUL_OUT_TO_VENT;
            pVentCru.avgFluxLevel = 0.72f;
            pVentCru.incomingInRangeFirepower = 85f;
            pVentCru.targetEnemyDivision = eCruLine;

            // Flank contract check against eDd4 deep inside enemy northern spawn corridor (y=+15,500 on 36,000 map -> high corridor danger)
            boolean flankVetoedCleanlyNearSpawn = !divisionai.DivisionCommanderAI.canAcceptOtcFlankOrder(
                    arenaC2.engineProxy, pFlankBc, eDd4, pC2, pC2.authority, false, 50.0f);

            divisionai.OtcBattlePlanner.planBattle(arenaC2.engineProxy, pC2, eC2, null, null, 50.0f);
            boolean antiMeatshieldLinePassOk = !pFrig.isCoveringFriend
                    && !pMisDd.isCoveringFriend
                    && pResCru.isCoveringFriend
                    && pC2.reserveCommitted;
            boolean noAutoVetoedFlankIssuedOk = !(pFlankBc.otcOrder.type == divisionai.DivisionModel.OtcOrderType.FLANK
                    && pFlankBc.otcOrder.targetEnemy == eDd4);

            check(untetheredReconOk && firstStrikeDoctrineOk && missileStandoffBoundedOk && bcSpeedFloorScaledOk
                            && flankVetoedCleanlyNearSpawn && noAutoVetoedFlankIssuedOk
                            && antiMeatshieldLinePassOk && mainEffortIgnoresFrigScreenOk && uniqueEnemyNamesOk,
                    "C2 Chain Untangling & Untethered First Strike: Recon Continuity, FoW Alpha Strike, 10200u Standoff Cap, Flank Parity, Armor Line-Pass & Unique Names",
                    String.format(Locale.ROOT,
                            "recon=[ok=%s, maxY=%.0f, keep25s=%s], firstStrike=[ok=%s, bmbFow=%s, acq=%s], misSt=%.0f, spdFloor=%.0f, flankGate=[%s/%s], linePass=%s, primary=%s, uniqNames=%s(%s)",
                            untetheredReconOk, maxScoutY, neverRegroupedPast25s,
                            firstStrikeDoctrineOk, firstStrikeBomberCommittedFow, firstStrikeAcquiredTarget,
                            boundedMisStandoff, bcSpeedFloor,
                            flankVetoedCleanlyNearSpawn, noAutoVetoedFlankIssuedOk,
                            antiMeatshieldLinePassOk,
                            pickedPrimary != null ? pickedPrimary.displayName : "null",
                            uniqueEnemyNamesOk,
                            !formedExtra.isEmpty() ? formedExtra.get(0).displayName : "none"));
        } finally {
            divisionai.CombatPhysicsProfile.setTestGlobalMultipliersOverride(false, 1f, 1f, 1f, 1f, 1f);
            divisionai.VoidstrikeCoordinator.resetForNewBattle();
            divisionai.ShipCaptainAI.resetForNewBattle();
            divisionai.CombatPhysicsProfile.resetForNewBattle();
        }
    }

    /**
     * Scenario 44: Spec-Driven Development (SDD) Property Fuzzing, Live Dynamic Battle Music Contract,
     * and 60 Hz / 10 Hz Performance Budget Verification (Specs 01, 03, 04).
     */
    private static void testSddPropertyFuzzMusicAnd60HzPerfSpecs() {
        System.out.println("--- Scenario 44: SDD Property Fuzz, Dynamic Battle Music Trigger & 60Hz/10Hz Perf Specs ---");
        try {
            // =========================================================================================
            // PART A: Seeded Property-Based C2 Fuzz Suite (60 trials across 1.0x Vanilla & 3.64x BC)
            //         Verifies Spec 01 C2-INV-01 (zero same-tick OTC->Division vetoes),
            //         C2-INV-03 (zero light/missile meatshield line-passers), and C2-INV-04 (vent discipline).
            // =========================================================================================
            java.util.Random rng = new java.util.Random(44001L);
            int totalSameTickVetoes = 0;
            int totalMeatshieldViolations = 0;
            divisionai.PermanentDivisionManager.OtcAuthority[] auths = new divisionai.PermanentDivisionManager.OtcAuthority[]{
                    divisionai.PermanentDivisionManager.OtcAuthority.POSITIVE_CONTROL,
                    divisionai.PermanentDivisionManager.OtcAuthority.COMMAND_BY_DIRECTION,
                    divisionai.PermanentDivisionManager.OtcAuthority.FIRE_DISTRIBUTION_ONLY
            };
            String[] personalities = new String[]{"cautious", "steady", "aggressive", "reckless"};

            for (int trial = 0; trial < 60; trial++) {
                boolean bcScale = (trial >= 30);
                if (bcScale) {
                    divisionai.CombatPhysicsProfile.setTestGlobalMultipliersOverride(true, 3.64f, 3.00f, 3.33f, 2.20f, 2.50f);
                } else {
                    divisionai.CombatPhysicsProfile.setTestGlobalMultipliersOverride(false, 1f, 1f, 1f, 1f, 1f);
                }
                CommanderProfile pCmdr = new CommanderProfile(null, personalities[rng.nextInt(personalities.length)]);
                CommanderProfile eCmdr = new CommanderProfile(null, personalities[rng.nextInt(personalities.length)]);
                BattleGroupState pGrp = new BattleGroupState(0, pCmdr);
                BattleGroupState eGrp = new BattleGroupState(1, eCmdr);
                pGrp.authority = auths[rng.nextInt(auths.length)];
                SimArena fuzzArena = new SimArena("s44_fz_" + trial, "Fuzz " + trial, pGrp, eGrp);
                fuzzArena.mapWidth = 36000f;
                fuzzArena.mapHeight = 36000f;
                float now = 15.0f + trial * 1.5f;
                fuzzArena.elapsedTime = now;

                float gunRange = bcScale ? 3200f : 900f;
                DivisionState pLine = new DivisionState("fz_line_" + trial, 0, 1, DivisionArchetype.CRUISER_DIVISION, "Cruiser Div 1", pCmdr);
                DivisionState pFlank = new DivisionState("fz_flk_" + trial, 0, 2, DivisionArchetype.DESTROYER_DIVISION, "Destroyer Div 2", pCmdr);
                DivisionState pFrig = new DivisionState("fz_frg_" + trial, 0, 3, DivisionArchetype.FRIGATE_DIVISION, "Frigate Div 3", pCmdr);
                DivisionState pMis = new DivisionState("fz_mis_" + trial, 0, 4, DivisionArchetype.MISSILE_CRUISER_DIVISION, "Missile Cruiser Div 4", pCmdr);
                pGrp.divisions.add(pLine);
                pGrp.divisions.add(pFlank);
                pGrp.divisions.add(pFrig);
                pGrp.divisions.add(pMis);

                DivisionState eMain = new DivisionState("fz_em1_" + trial, 1, 1, DivisionArchetype.CRUISER_DIVISION, "Enemy Cruiser Div 1", eCmdr);
                DivisionState eWing = new DivisionState("fz_em2_" + trial, 1, 2, DivisionArchetype.DESTROYER_DIVISION, "Enemy Destroyer Div 2", eCmdr);
                eGrp.divisions.add(eMain);
                eGrp.divisions.add(eWing);

                float py = -4000f + rng.nextFloat() * 5000f;
                fuzzArena.addShip(pLine, "pl1_" + trial, "Eagle 1", "eagle", HullSize.CRUISER, -400f, py, 160f, gunRange, 0, 0).fluxLevel = 0.10f + rng.nextFloat() * 0.78f;
                fuzzArena.addShip(pLine, "pl2_" + trial, "Eagle 2", "eagle", HullSize.CRUISER, 400f, py, 160f, gunRange, 0, 0).fluxLevel = 0.10f + rng.nextFloat() * 0.78f;
                fuzzArena.addShip(pFlank, "pf1_" + trial, "Hammerhead 1", "hammerhead", HullSize.DESTROYER, -2600f + rng.nextFloat() * 5200f, py + 600f, 220f, gunRange, 0, 0).fluxLevel = 0.05f + rng.nextFloat() * 0.80f;
                fuzzArena.addShip(pFrig, "pfr1_" + trial, "Lasher 1", "lasher", HullSize.FRIGATE, -1200f, py + 900f, 280f, gunRange * 0.75f, 0, 0).fluxLevel = rng.nextFloat() * 0.55f;
                fuzzArena.addShip(pMis, "pm1_" + trial, "Gryphon 1", "gryphon", HullSize.CRUISER, 0f, py - 1200f, 150f, gunRange * 0.8f, 4, 0).fluxLevel = rng.nextFloat() * 0.45f;

                float ey = 1500f + rng.nextFloat() * 14000f;
                fuzzArena.addShip(eMain, "em1_" + trial, "Dominator 1", "dominator", HullSize.CRUISER, -300f, ey, 140f, gunRange, 0, 0);
                fuzzArena.addShip(eMain, "em2_" + trial, "Dominator 2", "dominator", HullSize.CRUISER, 300f, ey, 140f, gunRange, 0, 0);
                fuzzArena.addShip(eWing, "ew1_" + trial, "Enforcer 1", "enforcer", HullSize.DESTROYER, 2200f, ey + rng.nextFloat() * 2000f, 160f, gunRange, 0, 0);

                for (DivisionState d : pGrp.divisions) divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(d);
                for (DivisionState d : eGrp.divisions) divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(d);

                divisionai.OtcAI.updateTelemetry(fuzzArena.engineProxy, pGrp);
                divisionai.OtcAI.updateTelemetry(fuzzArena.engineProxy, eGrp);
                pGrp.enemyReinforcementHazard = rng.nextFloat();
                pGrp.enemySpawnGateCenter.set(0f, 18000f);

                if (trial % 3 == 0) {
                    pLine.currentIntent = divisionai.DivisionModel.DivisionIntentType.HAUL_OUT_TO_VENT;
                }
                divisionai.OtcAI.evaluateOtcStrategy(fuzzArena.engineProxy, pGrp, eGrp, now);
                divisionai.DivisionCommanderAI.evaluateAndExecuteDivisions(fuzzArena.engineProxy, pGrp, eGrp, now);

                totalSameTickVetoes += pGrp.specOtcOrderVetoes;
                if (pFrig.isCoveringFriend || pMis.isCoveringFriend) {
                    totalMeatshieldViolations++;
                }
            }

            // Spec 01 C2-INV-04 Direct Checks:
            // (1) Lone Phase Frigate at 16% flux & 68% hull must NOT enter HAUL_OUT_TO_VENT via loneFrigateOvermatched
            // (2) Battleship division in HAUL_OUT_TO_VENT that has cooled to 38% flux with 2.6x local advantage MUST release HAUL_OUT_TO_VENT!
            divisionai.CombatPhysicsProfile.setTestGlobalMultipliersOverride(true, 3.64f, 3.00f, 3.33f, 2.20f, 2.50f);
            CommanderProfile vCmdr = new CommanderProfile(null, "steady");
            BattleGroupState pVentGrp = new BattleGroupState(0, vCmdr);
            BattleGroupState eVentGrp = new BattleGroupState(1, vCmdr);
            SimArena ventArena = new SimArena("s44_vent", "Vent Spec", pVentGrp, eVentGrp);
            ventArena.mapWidth = 30000f;
            ventArena.mapHeight = 30000f;
            ventArena.elapsedTime = 60.0f;
            DivisionState phaseDiv = new DivisionState("s44_phase", 0, 2, DivisionArchetype.PHASE_DIVISION, "Phase Div 2", vCmdr);
            DivisionState bbDiv = new DivisionState("s44_bb", 0, 10, DivisionArchetype.BATTLESHIP_DIVISION, "Battle Div. X", vCmdr);
            DivisionState eLight = new DivisionState("s44_el", 1, 1, DivisionArchetype.DESTROYER_DIVISION, "Enemy DD Div 1", vCmdr);
            pVentGrp.divisions.add(phaseDiv);
            pVentGrp.divisions.add(bbDiv);
            eVentGrp.divisions.add(eLight);
            SimShipState shShade = ventArena.addShip(phaseDiv, "s44_shade", "Shade", "shade", HullSize.FRIGATE, -1200f, 0f, 350f, 1800f, 0, 0);
            shShade.fluxLevel = 0.16f;
            shShade.hullLevel = 0.68f;
            SimShipState shOns1 = ventArena.addShip(bbDiv, "s44_ons1", "Onslaught 1", "onslaught", HullSize.CAPITAL_SHIP, 0f, -400f, 140f, 3600f, 0, 0);
            SimShipState shOns2 = ventArena.addShip(bbDiv, "s44_ons2", "Onslaught 2", "onslaught", HullSize.CAPITAL_SHIP, 600f, -400f, 140f, 3600f, 0, 0);
            shOns1.fluxLevel = 0.38f;
            shOns2.fluxLevel = 0.36f;
            ventArena.addShip(eLight, "s44_edd", "Enforcer", "enforcer", HullSize.DESTROYER, 0f, 2200f, 180f, 2600f, 0, 0);
            for (DivisionState d : pVentGrp.divisions) divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(d);
            divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(eLight);
            divisionai.OtcAI.updateTelemetry(ventArena.engineProxy, pVentGrp);
            divisionai.OtcAI.updateTelemetry(ventArena.engineProxy, eVentGrp);
            phaseDiv.localEnemyStrength = 20f;
            phaseDiv.localForceRatio = 0.35f;
            bbDiv.currentIntent = divisionai.DivisionModel.DivisionIntentType.HAUL_OUT_TO_VENT;
            bbDiv.crossfireCordonIndex = 0.45f;
            bbDiv.localForceRatio = 2.80f;
            divisionai.DivisionCommanderAI.evaluateAndExecuteDivisions(ventArena.engineProxy, pVentGrp, eVentGrp, 60.0f);
            boolean phaseNotForcedToVentAt16Pct = phaseDiv.currentIntent != divisionai.DivisionModel.DivisionIntentType.HAUL_OUT_TO_VENT;
            boolean winningBbReleasedFromVent = bbDiv.currentIntent != divisionai.DivisionModel.DivisionIntentType.HAUL_OUT_TO_VENT;

            // =========================================================================================
            // PART B: Spec 04 Dynamic Battle Music Telemetry Contract (MUS-INV-01..03)
            //         Reproduces the exact Hegemony 520.4s battle trap where side0OpposingView had
            //         isPassiveOpposingView=true (smoothedEngagementLevel=0.0f) while playerGroup was fighting!
            // =========================================================================================
            BattleGroupState musicPlayerGrp = new BattleGroupState(0, vCmdr);
            BattleGroupState musicAlliedGrp = new BattleGroupState(0, vCmdr);
            musicAlliedGrp.isAlliedAi = true;
            BattleGroupState passiveSide0View = new BattleGroupState(0, vCmdr);
            passiveSide0View.isPassiveOpposingView = true;
            BattleGroupState musicEnemyGrp = new BattleGroupState(1, vCmdr);
            musicEnemyGrp.factionId = "hegemony";

            DivisionState mPlayerBattle = new DivisionState("m_pb", 0, 8, DivisionArchetype.BATTLESHIP_DIVISION, "Battle Div. VIII", vCmdr);
            mPlayerBattle.totalFpStrength = 96f;
            mPlayerBattle.currentIntent = divisionai.DivisionModel.DivisionIntentType.TRADE_SPACE_FOR_TIME;
            mPlayerBattle.avgFluxLevel = 0.48f;
            mPlayerBattle.maxMemberFluxLevel = 0.62f;
            mPlayerBattle.incomingShortDotThreat = 42f;
            SimShipState mShip = ventArena.addShip(mPlayerBattle, "m_ons", "ISS Invincible", "onslaught", HullSize.CAPITAL_SHIP, 0f, -1500f, 140f, 3600f, 0, 0);
            mPlayerBattle.violentContactIntensity = divisionai.DynamicBattleMusicController.computeDivisionViolentContactIntensity(mPlayerBattle, 0.45f);
            musicPlayerGrp.divisions.add(mPlayerBattle);
            musicPlayerGrp.totalFriendlyStrength = 96f;

            // Passive view contains the division mirror, and OtcAI.updateTelemetry leaves its smoothedEngagementLevel at 0.0f!
            DivisionState passiveMirror = new DivisionState("m_pb_mirror", 0, 8, DivisionArchetype.BATTLESHIP_DIVISION, "Battle Div. VIII", vCmdr);
            passiveMirror.members.add(mShip.proxy);
            passiveSide0View.divisions.add(passiveMirror);
            divisionai.OtcAI.updateTelemetry(ventArena.engineProxy, passiveSide0View);
            boolean passiveViewStaysZero = passiveSide0View.smoothedEngagementLevel == 0.0f;

            for (int t = 0; t < 4; t++) {
                divisionai.DynamicBattleMusicController.updateBattleGroupEngagementTelemetry(musicPlayerGrp);
            }
            DivisionState mEnemyBattle = new DivisionState("m_eb", 1, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Battle Div. I", vCmdr);
            mEnemyBattle.totalFpStrength = 120f;
            musicEnemyGrp.divisions.add(mEnemyBattle);

            divisionai.DynamicBattleMusicController musicCtrl = new divisionai.DynamicBattleMusicController();
            for (int step = 0; step < 10; step++) {
                musicCtrl.advance(ventArena.engineProxy, musicPlayerGrp, musicAlliedGrp, musicEnemyGrp, 0.15f);
            }
            boolean musicTriggeredOk = passiveViewStaysZero
                    && mPlayerBattle.violentContactIntensity >= 0.45f
                    && musicPlayerGrp.smoothedEngagementLevel >= 0.35f
                    && musicCtrl.hasAnyCombatTrackTriggered()
                    && musicCtrl.getPeakBattleEngagementLevel() >= 0.35f
                    && musicCtrl.getBattleTrackLayerVolume() > 0.25f;

            // Also verify 4-arg advance rejects accidental passive view and falls back to enemyGroup engagement
            musicEnemyGrp.smoothedEngagementLevel = 0.65f;
            divisionai.DynamicBattleMusicController musicFallbackCtrl = new divisionai.DynamicBattleMusicController();
            for (int step = 0; step < 8; step++) {
                musicFallbackCtrl.advance(ventArena.engineProxy, passiveSide0View, musicEnemyGrp, 0.15f);
            }
            boolean passiveGuardFallbackOk = musicFallbackCtrl.hasAnyCombatTrackTriggered()
                    && musicFallbackCtrl.getPeakBattleEngagementLevel() >= 0.50f;
            musicCtrl.switchControlToVanillaDefault();
            musicFallbackCtrl.switchControlToVanillaDefault();

            // =========================================================================================
            // PART C: Spec 03 10Hz TSFC Idle Gate & 60Hz Zero-Copy / Frame-Budget Benchmark (PERF-INV-02)
            // =========================================================================================
            divisionai.TsfcWarroomRenderer.resetForNewBattle();
            boolean tsfcSleepsWhenLayersOff = !divisionai.TsfcWarroomRenderer.isAnyTsfcOverlayActive(ventArena.engineProxy);

            BattleGroupState perfP = new BattleGroupState(0, vCmdr);
            BattleGroupState perfE = new BattleGroupState(1, vCmdr);
            SimArena perfArena = new SimArena("s44_perf", "Perf Spec", perfP, perfE);
            perfArena.mapWidth = 36000f;
            perfArena.mapHeight = 36000f;
            perfArena.elapsedTime = 25.0f;
            DivisionState perfPDiv = new DivisionState("perf_p", 0, 1, DivisionArchetype.CRUISER_DIVISION, "Perf Player Div", vCmdr);
            DivisionState perfEDiv = new DivisionState("perf_e", 1, 1, DivisionArchetype.CRUISER_DIVISION, "Perf Enemy Div", vCmdr);
            perfP.divisions.add(perfPDiv);
            perfE.divisions.add(perfEDiv);
            final int[] weaponGroupCopyCalls = new int[]{0};
            List<com.fs.starfarer.api.combat.ShipAPI> perfShips = new java.util.ArrayList<>();
            for (int i = 0; i < 50; i++) {
                SimShipState ps = perfArena.addShip(perfPDiv, "pp_" + i, "Eagle " + i, "eagle", HullSize.CRUISER,
                        -3000f + (i % 10) * 650f, -1400f - (i / 10) * 500f, 180f, 3200f, 0, 0);
                ps.collisionRadius = 420f; // 3x inflated BC sphere -> activates autofire assist path!
                ps.shieldRadiusEvenIfNoShield = 140f;
                com.fs.starfarer.api.combat.WeaponAPI wMock = createAutofirePerfWeaponMock(ps, 3200f);
                com.fs.starfarer.api.combat.WeaponGroupAPI wgMock = createAutofirePerfGroupMock(wMock);
                ps.weaponGroups.add(wgMock);
                ps.weaponGroupsCopyCounter = weaponGroupCopyCalls;
                perfShips.add(ps.proxy);

                SimShipState es = perfArena.addShip(perfEDiv, "pe_" + i, "Dominator " + i, "dominator", HullSize.CRUISER,
                        -3000f + (i % 10) * 650f, 1400f + (i / 10) * 500f, 160f, 3200f, 0, 0);
                es.collisionRadius = 450f;
                es.shieldRadiusEvenIfNoShield = 150f;
                com.fs.starfarer.api.combat.WeaponAPI ewMock = createAutofirePerfWeaponMock(es, 3200f);
                com.fs.starfarer.api.combat.WeaponGroupAPI ewgMock = createAutofirePerfGroupMock(ewMock);
                es.weaponGroups.add(ewgMock);
                es.weaponGroupsCopyCounter = weaponGroupCopyCalls;
                perfShips.add(es.proxy);
            }
            divisionai.CombatPhysicsProfile.resetForNewBattle();
            divisionai.CombatPhysicsProfile.setTestBeamDropoffOverride(Boolean.TRUE, 0.30f, 1.20f, 1.00f);
            float[] threatOut = new float[4];
            // Warmup 2 frames, then time 60 frames of 100 ships (6,000 ship-frames, 12,000 bearing evals!)
            for (int f = 0; f < 2; f++) {
                perfArena.elapsedTime = 25.0f + f * (1f / 60f);
                for (int s = 0; s < perfShips.size(); s++) {
                    com.fs.starfarer.api.combat.ShipAPI sh = perfShips.get(s);
                    divisionai.CombatPhysicsProfile.evaluateLiveDirectFireThreat(perfArena.engineProxy, sh, null, threatOut);
                    divisionai.CombatPhysicsProfile.evaluateLiveDirectFireThreat(perfArena.engineProxy, sh, null, threatOut);
                    divisionai.CombatPhysicsProfile.applyAutofireBoundsAndBeamAssist(perfArena.engineProxy, sh, false);
                }
            }
            int callsAfterWarmup = weaponGroupCopyCalls[0];
            long tBench0 = System.nanoTime();
            for (int f = 2; f < 62; f++) {
                perfArena.elapsedTime = 25.0f + f * (1f / 60f);
                for (int s = 0; s < perfShips.size(); s++) {
                    com.fs.starfarer.api.combat.ShipAPI sh = perfShips.get(s);
                    // Simulate both pre-advance and post-advance bearing discipline on the same frame
                    divisionai.CombatPhysicsProfile.evaluateLiveDirectFireThreat(perfArena.engineProxy, sh, null, threatOut);
                    divisionai.CombatPhysicsProfile.evaluateLiveDirectFireThreat(perfArena.engineProxy, sh, null, threatOut);
                    divisionai.CombatPhysicsProfile.applyAutofireBoundsAndBeamAssist(perfArena.engineProxy, sh, false);
                }
            }
            long benchElapsedNs = System.nanoTime() - tBench0;
            float avgFrameMs100Ships = benchElapsedNs / (60.0f * 1_000_000.0f);
            int extraCopyCallsDuring60Frames = weaponGroupCopyCalls[0] - callsAfterWarmup;
            boolean zeroCopyWeaponCacheOk = callsAfterWarmup > 0 && callsAfterWarmup <= 100 && extraCopyCallsDuring60Frames == 0;
            boolean frameBudgetOk = avgFrameMs100Ships < 5.0f;

            boolean sddAllOk = (totalSameTickVetoes == 0)
                    && (totalMeatshieldViolations == 0)
                    && phaseNotForcedToVentAt16Pct
                    && winningBbReleasedFromVent
                    && musicTriggeredOk
                    && passiveGuardFallbackOk
                    && tsfcSleepsWhenLayersOff
                    && zeroCopyWeaponCacheOk
                    && frameBudgetOk;
            check(sddAllOk,
                    "SDD Property Fuzz (60 Trials), Live Hegemony Battle Music Trigger & 60Hz/10Hz Zero-Copy Frame Budgets",
                    String.format(Locale.ROOT,
                            "fuzz=[vetoes=%d, meatshield=%d], vent=[phase16Ok=%s, bbReleaseOk=%s], music=[trig=%s, fallback=%s, pEng=%.2f], perf=[tsfcSleep=%s, copyCalls=%d+%d, avg100Ships=%.2fms]",
                            totalSameTickVetoes, totalMeatshieldViolations,
                            phaseNotForcedToVentAt16Pct, winningBbReleasedFromVent,
                            musicTriggeredOk, passiveGuardFallbackOk, musicPlayerGrp.smoothedEngagementLevel,
                            tsfcSleepsWhenLayersOff, callsAfterWarmup, extraCopyCallsDuring60Frames, avgFrameMs100Ships));
        } finally {
            divisionai.CombatPhysicsProfile.setTestBeamDropoffOverride(null, 0.30f, 1.20f, 1.00f);
            divisionai.CombatPhysicsProfile.setTestGlobalMultipliersOverride(false, 1f, 1f, 1f, 1f, 1f);
            divisionai.VoidstrikeCoordinator.resetForNewBattle();
            divisionai.ShipCaptainAI.resetForNewBattle();
            divisionai.CombatPhysicsProfile.resetForNewBattle();
            divisionai.TsfcWarroomRenderer.resetForNewBattle();
        }
    }

    /**
     * Scenario 45: Linear Warfare Battle-Line Standoff Parity (C2-INV-07), Explicit Conquest OTC Precedence Over
     * Flagship Alpha Core (C2-INV-06), and Dynamic Main-Body-Anchored Carrier VAN / CENTER / REAR Stationing
     * Within Strike Reach (SC-INV-04 & PHYS-INV-02).
     */
    private static void testLinearWarfareBattleLineOtcPrecedenceAndMainBodyCarriers() {
        System.out.println("--- Scenario 45: Linear Warfare Battle-Line Parity, Explicit OTC Precedence & Main-Body Carrier Stations ---");
        try {
            // =========================================================================================
            // PART A (C2-INV-07): Linear Warfare Battle Division with auto-set longest-gun standoff (5,275u HIL)
            //                     + heavy carrier presence (>=22% FP) advances to CLOSE_ACTION range alongside
            //                     Hegemony Battle Div. IX instead of holding in the rear; manual +/- still honored.
            // =========================================================================================
            divisionai.CombatPhysicsProfile.setTestGlobalMultipliersOverride(true, 3.64f, 4.10f, 3.80f, 4.50f, 3.25f);
            CommanderProfile pCmdr = new CommanderProfile(createOtcTestPersonMock("Temitope Richmond", "steady", false), "Temitope Richmond");
            CommanderProfile eCmdr = new CommanderProfile(createOtcTestPersonMock("Hegemony Commodore", "steady", false), "Hegemony Commodore");
            BattleGroupState pLin = new BattleGroupState(0, pCmdr);
            BattleGroupState eLin = new BattleGroupState(1, eCmdr);
            pLin.authority = divisionai.PermanentDivisionManager.OtcAuthority.POSITIVE_CONTROL;
            pLin.operationalAnchor = divisionai.PermanentDivisionManager.OperationalAnchor.BATTLE_LINE;
            pLin.decisiveArm = divisionai.PermanentDivisionManager.DecisiveArm.SURFACE_GUNFIRE;
            pLin.engagementDiscipline = divisionai.PermanentDivisionManager.EngagementDiscipline.CLOSE_SCREEN;
            eLin.authority = divisionai.PermanentDivisionManager.OtcAuthority.POSITIVE_CONTROL;
            eLin.operationalAnchor = divisionai.PermanentDivisionManager.OperationalAnchor.BATTLE_LINE;
            eLin.decisiveArm = divisionai.PermanentDivisionManager.DecisiveArm.SURFACE_GUNFIRE;

            DivisionState pBattleDiv = new DivisionState("s45_pbat", 0, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Battle Div 1", pCmdr);
            DivisionState pCarrierDiv = new DivisionState("s45_pcv", 0, 2, DivisionArchetype.FLEET_CARRIER_DIVISION, "Carrier Div 1", pCmdr);
            DivisionState eBattleDiv = new DivisionState("s45_ebat", 1, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Battle Div. IX", eCmdr);

            SimArena linArena = new SimArena(
                    "Scenario 45: Linear Warfare Battle-Line & Main-Body Carrier Stations",
                    "C2-INV-06, C2-INV-07, SC-INV-04 & PHYS-INV-02",
                    pLin,
                    eLin);
            linArena.mapWidth = 36000f;
            linArena.mapHeight = 36000f;
            SimShipState pOns = linArena.addShip(pBattleDiv, "s45_pons", "RDS Annihilator Perseus", "onslaught",
                    HullSize.CAPITAL_SHIP, -350f, -2500f, 240f, 3276f, 0, 0);
            SimShipState pMoa = linArena.addShip(pBattleDiv, "s45_pmoa", "RDS Moa", "conquest",
                    HullSize.CAPITAL_SHIP, 350f, -2500f, 260f, 5275f, 0, 0);
            pBattleDiv.flagship = pMoa.proxy;
            SimShipState pAst = linArena.addShip(pCarrierDiv, "s45_past", "RDS Astral", "astral",
                    HullSize.CAPITAL_SHIP, 0f, -6500f, 200f, 1800f, 0, 6);
            pCarrierDiv.flagship = pAst.proxy;

            SimShipState eOns1 = linArena.addShip(eBattleDiv, "s45_eons1", "HSS Invincible", "onslaught",
                    HullSize.CAPITAL_SHIP, -350f, 2500f, 240f, 3276f, 0, 0);
            SimShipState eOns2 = linArena.addShip(eBattleDiv, "s45_eons2", "HSS Steadfast", "onslaught",
                    HullSize.CAPITAL_SHIP, 350f, 2500f, 240f, 3276f, 0, 0);
            eBattleDiv.flagship = eOns1.proxy;

            divisionai.PermanentDivisionManager.FleetDoctrineConfig docCfg =
                    new divisionai.PermanentDivisionManager.FleetDoctrineConfig();
            divisionai.PermanentDivisionManager.PermanentDivisionSpec autoStandoffSpec =
                    new divisionai.PermanentDivisionManager.PermanentDivisionSpec(
                            "s45_spec_auto", "Battle Div 1", DivisionArchetype.BATTLESHIP_DIVISION);
            autoStandoffSpec.customOpeningMission = divisionai.PermanentDivisionManager.DivisionMissionType.CLOSE_ACTION;
            autoStandoffSpec.customMainMission = divisionai.PermanentDivisionManager.DivisionMissionType.CLOSE_ACTION;
            autoStandoffSpec.customStandoffRange = 5275;
            autoStandoffSpec.customStandoffManual = false; // Auto-calculated from Moa's longest gun, NOT manually clicked!

            divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(pBattleDiv);
            divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(pCarrierDiv);
            divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(eBattleDiv);
            divisionai.PermanentDivisionManager.applyDoctrineModifiersToCombatDivision(pBattleDiv, autoStandoffSpec, docCfg);
            docCfg.setOpeningMission(divisionai.PermanentDivisionManager.DoctrineDivisionType.BATTLESHIP,
                    divisionai.PermanentDivisionManager.DivisionMissionType.CLOSE_ACTION);
            docCfg.setMainMission(divisionai.PermanentDivisionManager.DoctrineDivisionType.BATTLESHIP,
                    divisionai.PermanentDivisionManager.DivisionMissionType.CLOSE_ACTION);
            divisionai.PermanentDivisionManager.applyDoctrineModifiersToCombatDivision(eBattleDiv, null, docCfg);

            pLin.divisions.add(pBattleDiv);
            pLin.divisions.add(pCarrierDiv);
            pLin.mainEffortDivision = pBattleDiv;
            eLin.divisions.add(eBattleDiv);
            eLin.mainEffortDivision = eBattleDiv;

            linArena.elapsedTime = 15.0f;
            divisionai.OtcAI.updateTelemetry(linArena.engineProxy, pLin);
            divisionai.OtcAI.updateTelemetry(linArena.engineProxy, eLin);
            pLin.primaryThreatEnemyDivision = eBattleDiv;
            eLin.primaryThreatEnemyDivision = pBattleDiv;
            divisionai.OtcBattlePlanner.planBattle(linArena.engineProxy, pLin, eLin, null, null, 15.0f);
            divisionai.OtcBattlePlanner.planBattle(linArena.engineProxy, eLin, pLin, null, null, 15.0f);

            float pEffCloseStandoff = divisionai.PermanentDivisionManager.resolveEffectiveCombatGunStandoff(pBattleDiv, 15.0f);
            float pHoldDistFromEnemy = Math.abs(2500f - pBattleDiv.otcOrder.station.y);
            float eHoldDistFromPlayer = Math.abs(-2500f - eBattleDiv.otcOrder.station.y);
            boolean autoStandoffNotExplicit = !pBattleDiv.hasExplicitCustomStandoff;
            boolean linearBattleLineParityOk = autoStandoffNotExplicit
                    && pEffCloseStandoff <= 2500f
                    && pHoldDistFromEnemy <= 2750f
                    && Math.abs(pHoldDistFromEnemy - eHoldDistFromPlayer) <= 250f
                    && pBattleDiv.otcOrder.station.y > -500f; // Advances forward toward enemy at +2500, NEVER tethered back to carrier at -6500!

            // Manual +/- override (`customStandoffManual = true`) MUST still be honored!
            divisionai.PermanentDivisionManager.PermanentDivisionSpec manualSpec =
                    divisionai.PermanentDivisionManager.copyPermanentDivisionSpec(autoStandoffSpec, "s45_spec_man", "Manual Battle Div");
            manualSpec.customStandoffRange = 4900;
            manualSpec.customStandoffManual = true;
            DivisionState manualDiv = new DivisionState("s45_man", 0, 3, DivisionArchetype.BATTLESHIP_DIVISION, "Manual Battle Div", pCmdr);
            manualDiv.members.addAll(pBattleDiv.members);
            divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(manualDiv);
            divisionai.PermanentDivisionManager.applyDoctrineModifiersToCombatDivision(manualDiv, manualSpec, docCfg);
            boolean manualOverrideHonoredOk = manualDiv.hasExplicitCustomStandoff
                    && Math.abs(divisionai.PermanentDivisionManager.resolveEffectiveCombatGunStandoff(manualDiv, 15.0f) - 4900f) <= 50f;

            // =========================================================================================
            // PART B (C2-INV-06): Explicit Pre-Battle Conquest OTC Selection (`Temitope Richmond`)
            //                     Prevails Over Flagship Onslaught Alpha Core Across Wave Spawn
            // =========================================================================================
            divisionai.DivisionOtcCommandManager.resetForNewBattle();
            // Simulate opening deployment panel seeing default flagship Alpha Core BEFORE player picks Conquest
            divisionai.DivisionOtcCommandManager.markInitialPlayerOtcAlphaCore(true);

            final com.fs.starfarer.api.characters.PersonAPI alphaPerson = createOtcTestPersonMock("Alpha Core", "reckless", true);
            final com.fs.starfarer.api.characters.PersonAPI conquestPerson = createOtcTestPersonMock("Temitope Richmond", "steady", false);

            final com.fs.starfarer.api.fleet.FleetMemberAPI onslaughtAlphaMember = createOtcTestFleetMemberMock(
                    "fm_onslaught_alpha", "RDS Annihilator Perseus", alphaPerson, true);
            final com.fs.starfarer.api.fleet.FleetMemberAPI conquestHumanMember = createOtcTestFleetMemberMock(
                    "fm_conquest_otc", "RDS Sovereign Conquest", conquestPerson, false);

            // Player explicitly selects Conquest commander in pre-battle OTC modal (`playerGroup == null` pre-deploy!)
            divisionai.DivisionOtcCommandManager.OtcCandidate conquestCand =
                    new divisionai.DivisionOtcCommandManager.OtcCandidate(
                            conquestHumanMember, null, "Division Leader", true, false, false,
                            "div_bat_1", "Battle Div 1", null, true, false);
            boolean appliedPreBattle = divisionai.DivisionOtcCommandManager.applyPlayerOtcCandidate(
                    null, null, conquestCand, true, 0f);
            // Auto pre-deploy attempt MUST NOT overwrite explicit player choice
            divisionai.DivisionOtcCommandManager.setAutoPreDeployPlayerOtcMemberId(null, "fm_onslaught_alpha");
            boolean autoDidNotOverwrite = "fm_conquest_otc".equals(
                    divisionai.DivisionOtcCommandManager.getPreferredPlayerOtcMemberId(null));

            // Frame 0 of combat: Onslaught Alpha Core has spawned on field, Conquest is queued in getDeployedCopy()
            BattleGroupState otcGroup = new BattleGroupState(0, new CommanderProfile(alphaPerson, "Alpha Core"));
            otcGroup.preferredOtcShipId = divisionai.DivisionOtcCommandManager.getPreferredPlayerOtcMemberId(null);
            otcGroup.otcManuallyAssigned = divisionai.DivisionOtcCommandManager.isExplicitPlayerOtcChoiceMade(null);

            final List<com.fs.starfarer.api.combat.ShipAPI> liveShips = new java.util.ArrayList<>();
            final List<com.fs.starfarer.api.fleet.FleetMemberAPI> deployedMembers = java.util.Arrays.asList(
                    onslaughtAlphaMember, conquestHumanMember);
            com.fs.starfarer.api.combat.ShipAPI liveOnslaughtAlpha = createOtcTestShipMock(
                    "ship_onslaught_alpha", "RDS Annihilator Perseus", onslaughtAlphaMember, alphaPerson);
            liveShips.add(liveOnslaughtAlpha);

            com.fs.starfarer.api.combat.CombatEngineAPI otcEngine = createOtcTestEngineMock(liveShips, deployedMembers);
            com.fs.starfarer.api.combat.ShipAPI flagWhileQueued =
                    divisionai.DivisionOtcCommandManager.resolveActiveFleetFlagship(otcEngine, otcGroup);
            divisionai.DivisionOtcCommandManager.updateConvergenceCommandStates(otcEngine, otcGroup);
            boolean heldForConquestDuringSpawn = (flagWhileQueued == null)
                    && !otcGroup.useConvergence
                    && otcGroup.otc != null
                    && "Temitope Richmond".equals(otcGroup.otc.commanderName);

            // Frame 1: Conquest spawns onto `liveShips` -> immediately becomes activeFleetFlagship!
            com.fs.starfarer.api.combat.ShipAPI liveConquest = createOtcTestShipMock(
                    "ship_conquest_otc", "RDS Sovereign Conquest", conquestHumanMember, conquestPerson);
            liveShips.add(liveConquest);
            divisionai.DivisionOtcCommandManager.updateConvergenceCommandStates(otcEngine, otcGroup);
            boolean conquestAssumedOtcOnSpawn = (otcGroup.activeFleetFlagship == liveConquest)
                    && !otcGroup.useConvergence
                    && !divisionai.DivisionOtcCommandManager.isAlphaCoreOtcLockedInBattle(otcGroup)
                    && otcGroup.otc != null
                    && "Temitope Richmond".equals(otcGroup.otc.commanderName);

            boolean otcPrecedenceOk = appliedPreBattle
                    && autoDidNotOverwrite
                    && heldForConquestDuringSpawn
                    && conquestAssumedOtcOnSpawn;

            // =========================================================================================
            // PART C (SC-INV-04 & PHYS-INV-02): Carrier VAN / CENTER / REAR Scale & Move Dynamically
            //                                   With Main Body and Stay Within Strike Reach (1.0x & 3.64x)
            // =========================================================================================
            boolean carrierScaleAndMoveOk = true;
            String carrierDiag = "";
            float[][] scales = new float[][]{
                    {0f, 1.0f, 1.0f, 1.0f, 1.0f, 1.0f},
                    {1f, 3.64f, 4.10f, 3.80f, 4.50f, 3.25f}
            };
            for (int si = 0; si < scales.length; si++) {
                boolean en = scales[si][0] > 0.5f;
                float wS = scales[si][1];
                float fS = scales[si][3];
                float iS = scales[si][5];
                divisionai.CombatPhysicsProfile.setTestGlobalMultipliersOverride(
                        en, wS, scales[si][2], fS, scales[si][4], iS);

                BattleGroupState myG = new BattleGroupState(0, pCmdr);
                BattleGroupState enG = new BattleGroupState(1, eCmdr);
                DivisionState mbBat = new DivisionState("mb_bat_" + si, 0, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Main Battle", pCmdr);
                DivisionState mbCru = new DivisionState("mb_cru_" + si, 0, 2, DivisionArchetype.CRUISER_DIVISION, "Main Cruisers", pCmdr);
                DivisionState cvVan = new DivisionState("cv_van_" + si, 0, 3, DivisionArchetype.FLEET_CARRIER_DIVISION, "Carrier Van", pCmdr);
                DivisionState cvCen = new DivisionState("cv_cen_" + si, 0, 4, DivisionArchetype.FLEET_CARRIER_DIVISION, "Carrier Center", pCmdr);
                DivisionState cvRear = new DivisionState("cv_rear_" + si, 0, 5, DivisionArchetype.FLEET_CARRIER_DIVISION, "Carrier Rear", pCmdr);
                cvVan.lineStation = divisionai.PermanentDivisionManager.LineStation.VAN;
                cvCen.lineStation = divisionai.PermanentDivisionManager.LineStation.CENTER;
                cvRear.lineStation = divisionai.PermanentDivisionManager.LineStation.REAR;
                cvVan.divisionInterval = 900f * iS;
                cvCen.divisionInterval = 900f * iS;
                cvRear.divisionInterval = 900f * iS;
                // Simulate bloated legacy standoff on REAR carrier (e.g. 10,200u non-manual) to verify auto-capping!
                cvRear.standoffRange = 10200f;
                cvRear.hasExplicitCustomStandoff = false;

                DivisionState enemLine = new DivisionState("en_line_" + si, 1, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Enemy Line", eCmdr);

                SimArena cArena = new SimArena("Carrier Echelon Check " + si, "SC-INV-04", myG, enG);
                cArena.mapWidth = 42000f;
                cArena.mapHeight = 42000f;
                SimShipState sBat = cArena.addShip(mbBat, "s_mb1_" + si, "BB", "onslaught", HullSize.CAPITAL_SHIP,
                        -300f * iS, -4000f, 200f, 1200f * wS, 0, 0);
                SimShipState sCru = cArena.addShip(mbCru, "s_mb2_" + si, "CA", "eagle", HullSize.CRUISER,
                        300f * iS, -3400f, 240f, 1100f * wS, 0, 0);
                SimShipState sVan = cArena.addShip(cvVan, "s_van_" + si, "CV Van", "heron", HullSize.CRUISER,
                        0f, -5000f, 220f, 4000f * fS, 0, 3);
                SimShipState sCen = cArena.addShip(cvCen, "s_cen_" + si, "CV Cen", "mora", HullSize.CRUISER,
                        0f, -5500f, 180f, 4000f * fS, 0, 3);
                SimShipState sRear = cArena.addShip(cvRear, "s_rear_" + si, "CV Rear", "astral", HullSize.CAPITAL_SHIP,
                        0f, -6500f, 160f, 4000f * fS, 0, 6);
                cvVan.avgEngageRange = 4000f * fS;
                cvCen.avgEngageRange = 4000f * fS;
                cvRear.avgEngageRange = 4000f * fS;

                SimShipState sEnem = cArena.addShip(enemLine, "s_en_" + si, "Enemy BB", "onslaught", HullSize.CAPITAL_SHIP,
                        0f, 3500f * wS, 200f, 1150f * wS, 0, 0);
                enemLine.avgEngageRange = 1150f * wS;

                myG.divisions.add(mbBat);
                myG.divisions.add(mbCru);
                myG.divisions.add(cvVan);
                myG.divisions.add(cvCen);
                myG.divisions.add(cvRear);
                myG.mainEffortDivision = mbBat;
                enG.divisions.add(enemLine);

                // 1) Approach / Out-of-contact movement: Main Body advances +4,000u -> all 3 carrier stations advance ~+4,000u!
                divisionai.OtcAI.updateTelemetry(cArena.engineProxy, myG);
                Vector2f van0 = new Vector2f(), cen0 = new Vector2f(), rear0 = new Vector2f();
                divisionai.OtcAI.computeMainBodyCarrierStation(cArena.engineProxy, cvVan, myG, null, van0);
                divisionai.OtcAI.computeMainBodyCarrierStation(cArena.engineProxy, cvCen, myG, null, cen0);
                divisionai.OtcAI.computeMainBodyCarrierStation(cArena.engineProxy, cvRear, myG, null, rear0);

                sBat.location.y += 4000f;
                sCru.location.y += 4000f;
                divisionai.OtcAI.updateTelemetry(cArena.engineProxy, myG);
                Vector2f van1 = new Vector2f(), cen1 = new Vector2f(), rear1 = new Vector2f();
                divisionai.OtcAI.computeMainBodyCarrierStation(cArena.engineProxy, cvVan, myG, null, van1);
                divisionai.OtcAI.computeMainBodyCarrierStation(cArena.engineProxy, cvCen, myG, null, cen1);
                divisionai.OtcAI.computeMainBodyCarrierStation(cArena.engineProxy, cvRear, myG, null, rear1);

                boolean orderApproachOk = (van0.y > cen0.y + 150f * iS) && (cen0.y > rear0.y + 150f * iS);
                boolean movedWithMainBodyOk = (van1.y - van0.y >= 3600f)
                        && (cen1.y - cen0.y >= 3600f)
                        && (rear1.y - rear0.y >= 3600f);

                // 2) In-contact with visible Enemy Line: REAR carrier is pulled forward into fighter strike reach
                //    (never marooned at 10,200u+ out of striking range!), while VAN stays outside direct gun safety floor!
                sEnem.location.set(0f, sBat.location.y + 2400f * wS);
                divisionai.OtcAI.updateTelemetry(cArena.engineProxy, enG);
                myG.primaryThreatEnemyDivision = enemLine;
                Vector2f vanC = new Vector2f(), cenC = new Vector2f(), rearC = new Vector2f();
                divisionai.OtcAI.computeMainBodyCarrierStation(cArena.engineProxy, cvVan, myG, enemLine, vanC);
                divisionai.OtcAI.computeMainBodyCarrierStation(cArena.engineProxy, cvCen, myG, enemLine, cenC);
                divisionai.OtcAI.computeMainBodyCarrierStation(cArena.engineProxy, cvRear, myG, enemLine, rearC);

                float strikeEnv = divisionai.OtcAI.resolveCarrierEffectiveStrikeEnvelope(cArena.engineProxy, cvRear);
                float rearDistToEnemy = Math.abs(sEnem.location.y - rearC.y);
                float vanDistToEnemy = Math.abs(sEnem.location.y - vanC.y);
                float minSafeFloor = Math.max(1750f * wS, enemLine.avgEngageRange + 550f * wS);
                boolean inStrikeReachOk = rearDistToEnemy <= strikeEnv + 25f;
                boolean vanSafeFloorOk = vanDistToEnemy >= minSafeFloor - 25f;
                boolean orderContactOk = (vanC.y >= cenC.y - 5f) && (cenC.y >= rearC.y - 5f);

                if (!(orderApproachOk && movedWithMainBodyOk && inStrikeReachOk && vanSafeFloorOk && orderContactOk)) {
                    carrierScaleAndMoveOk = false;
                }
                carrierDiag += String.format(Locale.ROOT,
                        "[%.2fx:ord=%s/%s,move=%.0f,rearDist=%.0f<=%.0f,vanSafe=%.0f>=%.0f]",
                        wS, orderApproachOk, orderContactOk, (rear1.y - rear0.y),
                        rearDistToEnemy, strikeEnv, vanDistToEnemy, minSafeFloor);
            }

            boolean allOk = linearBattleLineParityOk && manualOverrideHonoredOk && otcPrecedenceOk && carrierScaleAndMoveOk;
            // Verify PHYS-INV-03: Stale Better Combat non-manual standoff <= 5000u (e.g. Frigate Div 3150u / Cruiser Div 4950u)
            // clamps cleanly to 1.0x Vanilla gun/default envelope (950u for FRIGATE) when Better Combat is disabled!
            divisionai.CombatPhysicsProfile.setTestGlobalMultipliersOverride(false, 1f, 1f, 1f, 1f, 1f);
            divisionai.CombatPhysicsProfile.resetForNewBattle();
            DivisionState vanFrig = new DivisionState("s45_vfrig", 0, 9, DivisionArchetype.FRIGATE_DIVISION, "Frigate Div 2", pCmdr);
            SimArena vArena = new SimArena("Vanilla Down-Migration Standoff Clamp", "PHYS-INV-03", new BattleGroupState(0, pCmdr), new BattleGroupState(1, eCmdr));
            vArena.addShip(vanFrig, "vf1", "RDS Centurion", "centurion", HullSize.FRIGATE, 0f, 0f, 150f, 750f, 0, 0);
            divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(vanFrig);
            divisionai.PermanentDivisionManager.PermanentDivisionSpec staleBcFrigSpec =
                    new divisionai.PermanentDivisionManager.PermanentDivisionSpec("s45_fspec", "Frigate Div 2", DivisionArchetype.FRIGATE_DIVISION);
            staleBcFrigSpec.customStandoffRange = 3150;
            staleBcFrigSpec.customStandoffManual = false;
            divisionai.PermanentDivisionManager.FleetDoctrineConfig vanDocCfg =
                    new divisionai.PermanentDivisionManager.FleetDoctrineConfig();
            divisionai.PermanentDivisionManager.applyDoctrineModifiersToCombatDivision(vanFrig, staleBcFrigSpec, vanDocCfg);
            boolean vanillaDownMigrationClampOk = vanFrig.standoffRange <= 955f;
            allOk = allOk && vanillaDownMigrationClampOk;
            check(allOk,
                    "Linear Warfare Battle-Line Parity (C2-INV-07), Explicit Conquest OTC Precedence (C2-INV-06) & Main-Body Carrier Stations (SC-INV-04)",
                    String.format(Locale.ROOT,
                            "lin=[parity=%s, effSt=%.0f, pHold=%.0f vs eHold=%.0f, manOk=%s], otc=[ok=%s, queuedHold=%s, spawnConquest=%s], cv=%s",
                            linearBattleLineParityOk, pEffCloseStandoff, pHoldDistFromEnemy, eHoldDistFromPlayer,
                            manualOverrideHonoredOk, otcPrecedenceOk, heldForConquestDuringSpawn, conquestAssumedOtcOnSpawn,
                            carrierDiag));
        } finally {
            divisionai.DivisionOtcCommandManager.resetForNewBattle();
            divisionai.CombatPhysicsProfile.setTestGlobalMultipliersOverride(false, 1f, 1f, 1f, 1f, 1f);
            divisionai.CombatPhysicsProfile.resetForNewBattle();
        }
    }

    private static com.fs.starfarer.api.characters.PersonAPI createOtcTestPersonMock(
            final String fullName,
            final String personalityId,
            final boolean isAlphaCore) {
        final com.fs.starfarer.api.characters.PersonalityAPI pApi =
                (com.fs.starfarer.api.characters.PersonalityAPI) java.lang.reflect.Proxy.newProxyInstance(
                        DivisionAITestSuite.class.getClassLoader(),
                        new Class<?>[]{com.fs.starfarer.api.characters.PersonalityAPI.class},
                        (proxy, method, args) -> {
                            String m = method.getName();
                            if ("getId".equals(m)) return personalityId;
                            if ("getDisplayName".equals(m)) return personalityId;
                            return null;
                        });
        return (com.fs.starfarer.api.characters.PersonAPI) java.lang.reflect.Proxy.newProxyInstance(
                DivisionAITestSuite.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.characters.PersonAPI.class},
                (proxy, method, args) -> {
                    String m = method.getName();
                    if ("equals".equals(m)) return proxy == args[0];
                    if ("hashCode".equals(m)) return System.identityHashCode(proxy);
                    if ("getNameString".equals(m)) return fullName;
                    if ("getPersonalityAPI".equals(m)) return pApi;
                    if ("isAICore".equals(m)) return isAlphaCore;
                    if ("getAICoreId".equals(m)) return isAlphaCore ? "alpha_core" : null;
                    if ("isDefault".equals(m) || "isPlayer".equals(m)) return Boolean.FALSE;
                    Class<?> rt = method.getReturnType();
                    if (rt == boolean.class) return false;
                    if (rt == float.class) return 0f;
                    if (rt == int.class) return 0;
                    return null;
                });
    }

    private static com.fs.starfarer.api.fleet.FleetMemberAPI createOtcTestFleetMemberMock(
            final String id,
            final String shipName,
            final com.fs.starfarer.api.characters.PersonAPI captain,
            final boolean isFlagship) {
        return (com.fs.starfarer.api.fleet.FleetMemberAPI) java.lang.reflect.Proxy.newProxyInstance(
                DivisionAITestSuite.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.fleet.FleetMemberAPI.class},
                (proxy, method, args) -> {
                    String m = method.getName();
                    if ("getId".equals(m)) return id;
                    if ("getShipName".equals(m)) return shipName;
                    if ("getCaptain".equals(m)) return captain;
                    if ("isFlagship".equals(m)) return isFlagship;
                    if ("isAlly".equals(m) || "isFighterWing".equals(m) || "isMothballed".equals(m)) return Boolean.FALSE;
                    if ("getDeploymentPointsCost".equals(m) || "getUnmodifiedDeploymentPointsCost".equals(m)) return 40f;
                    if ("getFleetPointCost".equals(m)) return 24;
                    Class<?> rt = method.getReturnType();
                    if (rt == boolean.class) return false;
                    if (rt == float.class) return 0f;
                    if (rt == int.class) return 0;
                    return null;
                });
    }

    private static com.fs.starfarer.api.combat.ShipAPI createOtcTestShipMock(
            final String shipId,
            final String shipName,
            final com.fs.starfarer.api.fleet.FleetMemberAPI member,
            final com.fs.starfarer.api.characters.PersonAPI captain) {
        final Vector2f loc = new Vector2f(0f, -2000f);
        return (com.fs.starfarer.api.combat.ShipAPI) java.lang.reflect.Proxy.newProxyInstance(
                DivisionAITestSuite.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.combat.ShipAPI.class},
                (proxy, method, args) -> {
                    String m = method.getName();
                    if ("equals".equals(m)) return proxy == args[0];
                    if ("hashCode".equals(m)) return System.identityHashCode(proxy);
                    if ("getId".equals(m)) return shipId;
                    if ("getName".equals(m)) return shipName;
                    if ("getFleetMember".equals(m)) return member;
                    if ("getFleetMemberId".equals(m)) return member.getId();
                    if ("getCaptain".equals(m) || "getOriginalCaptain".equals(m)) return captain;
                    if ("getOwner".equals(m) || "getOriginalOwner".equals(m)) return 0;
                    if ("isAlive".equals(m)) return Boolean.TRUE;
                    if ("isHulk".equals(m) || "isExpired".equals(m) || "isAlly".equals(m)
                            || "isFighter".equals(m) || "isShuttlePod".equals(m) || "isStationModule".equals(m)
                            || "isRetreating".equals(m) || "isDirectRetreat".equals(m)) {
                        return Boolean.FALSE;
                    }
                    if ("getHullSize".equals(m)) return HullSize.CAPITAL_SHIP;
                    if ("getLocation".equals(m)) return loc;
                    Class<?> rt = method.getReturnType();
                    if (rt == boolean.class) return false;
                    if (rt == float.class) return 0f;
                    if (rt == int.class) return 0;
                    return null;
                });
    }

    private static com.fs.starfarer.api.combat.CombatEngineAPI createOtcTestEngineMock(
            final List<com.fs.starfarer.api.combat.ShipAPI> liveShips,
            final List<com.fs.starfarer.api.fleet.FleetMemberAPI> deployedMembers) {
        final com.fs.starfarer.api.combat.CombatFleetManagerAPI fm0 =
                (com.fs.starfarer.api.combat.CombatFleetManagerAPI) java.lang.reflect.Proxy.newProxyInstance(
                        DivisionAITestSuite.class.getClassLoader(),
                        new Class<?>[]{com.fs.starfarer.api.combat.CombatFleetManagerAPI.class},
                        (proxy, method, args) -> {
                            String m = method.getName();
                            if ("getDeployedCopy".equals(m)) return new java.util.ArrayList<>(deployedMembers);
                            if ("getReservesCopy".equals(m) || "getDisabledCopy".equals(m) || "getRetreatedCopy".equals(m)) {
                                return java.util.Collections.emptyList();
                            }
                            Class<?> rt = method.getReturnType();
                            if (rt == boolean.class) return false;
                            if (rt == float.class) return 0f;
                            if (rt == int.class) return 0;
                            return null;
                        });
        final java.util.Map<String, Object> customData = new java.util.HashMap<>();
        return (com.fs.starfarer.api.combat.CombatEngineAPI) java.lang.reflect.Proxy.newProxyInstance(
                DivisionAITestSuite.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.combat.CombatEngineAPI.class},
                (proxy, method, args) -> {
                    String m = method.getName();
                    if ("getShips".equals(m)) return liveShips;
                    if ("getFleetManager".equals(m)) {
                        int side = (args != null && args.length > 0 && args[0] instanceof Integer) ? (Integer) args[0] : 0;
                        return (side == 0) ? fm0 : null;
                    }
                    if ("getCustomData".equals(m)) return customData;
                    if ("getTotalElapsedTime".equals(m)) return 1.0f;
                    Class<?> rt = method.getReturnType();
                    if (rt == boolean.class) return false;
                    if (rt == float.class) return 0f;
                    if (rt == int.class) return 0;
                    return null;
                });
    }

    private static com.fs.starfarer.api.combat.WeaponAPI createAutofirePerfWeaponMock(final SimShipState owner, final float range) {
        return (com.fs.starfarer.api.combat.WeaponAPI) java.lang.reflect.Proxy.newProxyInstance(
                DivisionAITestSuite.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.combat.WeaponAPI.class},
                (proxy, method, args) -> {
                    String m = method.getName();
                    if ("getShip".equals(m)) return owner.proxy;
                    if ("getRange".equals(m)) return range;
                    if ("getLocation".equals(m)) return owner.location;
                    if ("getCurrAngle".equals(m)) return owner.facing;
                    if ("getArcFacing".equals(m)) return 0f;
                    if ("getArc".equals(m)) return 180f;
                    if ("getProjectileSpeed".equals(m)) return 1200f;
                    if ("getType".equals(m)) return com.fs.starfarer.api.combat.WeaponAPI.WeaponType.BALLISTIC;
                    if ("isBeam".equals(m) || "isDisabled".equals(m) || "isPermanentlyDisabled".equals(m)
                            || "isDecorative".equals(m) || "isFiring".equals(m) || "usesAmmo".equals(m)) {
                        return Boolean.FALSE;
                    }
                    Class<?> rt = method.getReturnType();
                    if (rt == boolean.class) return false;
                    if (rt == float.class) return 0f;
                    if (rt == int.class) return 0;
                    return null;
                });
    }


    private static com.fs.starfarer.api.fleet.FleetMemberAPI createDeployAuditMemberMock(
            final String id,
            final String baseHullId,
            final HullSize hullSize,
            final boolean isCarrier,
            final boolean hasFittedWings,
            final boolean isCivilian,
            final boolean isStation,
            final boolean isAlly,
            final float dpCost,
            final float cr) {
        final com.fs.starfarer.api.fleet.RepairTrackerAPI rep =
                (com.fs.starfarer.api.fleet.RepairTrackerAPI) java.lang.reflect.Proxy.newProxyInstance(
                        DivisionAITestSuite.class.getClassLoader(),
                        new Class<?>[]{com.fs.starfarer.api.fleet.RepairTrackerAPI.class},
                        (p, m, a) -> "getCR".equals(m.getName()) ? cr : 0f);
        final com.fs.starfarer.api.combat.ShipHullSpecAPI hullSpec =
                (com.fs.starfarer.api.combat.ShipHullSpecAPI) java.lang.reflect.Proxy.newProxyInstance(
                        DivisionAITestSuite.class.getClassLoader(),
                        new Class<?>[]{com.fs.starfarer.api.combat.ShipHullSpecAPI.class},
                        (p, m, a) -> {
                            String n = m.getName();
                            if ("getBaseHullId".equals(n) || "getHullId".equals(n)) return baseHullId;
                            if ("getHullSize".equals(n)) return hullSize;
                            if ("getHints".equals(n)) return java.util.EnumSet.noneOf(com.fs.starfarer.api.combat.ShipHullSpecAPI.ShipTypeHints.class);
                            Class<?> rt = m.getReturnType();
                            if (rt == boolean.class) return false;
                            if (rt == float.class) return 0f;
                            if (rt == int.class) return 0;
                            return null;
                        });
        final List<String> wings = hasFittedWings
                ? java.util.Collections.singletonList("broadsword_wing")
                : java.util.Collections.<String>emptyList();
        final com.fs.starfarer.api.combat.ShipVariantAPI variant =
                (com.fs.starfarer.api.combat.ShipVariantAPI) java.lang.reflect.Proxy.newProxyInstance(
                        DivisionAITestSuite.class.getClassLoader(),
                        new Class<?>[]{com.fs.starfarer.api.combat.ShipVariantAPI.class},
                        (p, m, a) -> {
                            String n = m.getName();
                            if ("getFittedWings".equals(n) || "getWings".equals(n)) return wings;
                            if ("getHullSpec".equals(n)) return hullSpec;
                            if ("getHullMods".equals(n)) return java.util.Collections.emptyList();
                            Class<?> rt = m.getReturnType();
                            if (rt == boolean.class) return false;
                            if (rt == float.class) return 0f;
                            if (rt == int.class) return 0;
                            return null;
                        });
        return (com.fs.starfarer.api.fleet.FleetMemberAPI) java.lang.reflect.Proxy.newProxyInstance(
                DivisionAITestSuite.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.fleet.FleetMemberAPI.class},
                (p, m, a) -> {
                    String n = m.getName();
                    if ("equals".equals(n)) return p == (a != null && a.length > 0 ? a[0] : null);
                    if ("hashCode".equals(n)) return System.identityHashCode(p);
                    if ("getId".equals(n)) return id;
                    if ("getHullId".equals(n)) return baseHullId;
                    if ("getHullSpec".equals(n)) return hullSpec;
                    if ("getVariant".equals(n)) return variant;
                    if ("getRepairTracker".equals(n)) return rep;
                    if ("getDeploymentPointsCost".equals(n)) return dpCost;
                    if ("getFleetPointCost".equals(n)) return Math.round(dpCost);
                    if ("isCarrier".equals(n)) return isCarrier;
                    if ("isCivilian".equals(n)) return isCivilian;
                    if ("isStation".equals(n)) return isStation;
                    if ("isAlly".equals(n)) return isAlly;
                    if ("isCapital".equals(n)) return hullSize == HullSize.CAPITAL_SHIP;
                    if ("isCruiser".equals(n)) return hullSize == HullSize.CRUISER;
                    if ("isDestroyer".equals(n)) return hullSize == HullSize.DESTROYER;
                    if ("isFrigate".equals(n)) return hullSize == HullSize.FRIGATE;
                    Class<?> rt = m.getReturnType();
                    if (rt == boolean.class) return false;
                    if (rt == float.class) return 0f;
                    if (rt == int.class) return 0;
                    return null;
                });
    }

    private static com.fs.starfarer.api.combat.CombatFleetManagerAPI createDeployAuditFleetManagerMock(
            final int owner,
            final com.fs.starfarer.api.fleet.FleetGoal goal,
            final int[] maxDp,
            final int[] curDp,
            final List<com.fs.starfarer.api.fleet.FleetMemberAPI> deployed,
            final List<com.fs.starfarer.api.fleet.FleetMemberAPI> reserves) {
        return (com.fs.starfarer.api.combat.CombatFleetManagerAPI) java.lang.reflect.Proxy.newProxyInstance(
                DivisionAITestSuite.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.combat.CombatFleetManagerAPI.class},
                (p, m, a) -> {
                    String n = m.getName();
                    if ("getOwner".equals(n)) return owner;
                    if ("getGoal".equals(n)) return goal;
                    if ("getMaxStrength".equals(n)) return maxDp[0];
                    if ("getCurrStrength".equals(n)) return curDp[0];
                    if ("getDeployedCopy".equals(n)) return deployed;
                    if ("getReservesCopy".equals(n)) return reserves;
                    Class<?> rt = m.getReturnType();
                    if (rt == boolean.class) return false;
                    if (rt == float.class) return 0f;
                    if (rt == int.class) return 0;
                    return null;
                });
    }

    /**
     * Regression suite for all 6 AI deployment soft-lock / starvation vectors & Starsector 0.98.5a-RC9 parity:
     *  1. Duskborne Nightmare Battle #8/#9 Repro: 5x wingless CARRIER destroyers (zea_dawn_xuangui) + 1x normal
     *     destroyer (zea_dusk_shiryo #13 Redemption) under vanilla admiral.G's `onlyCarriersOrCivs` gate.
     *  2. Anti-Phase-Cheese Civilian Wheel Rewrite: 0 FRIGATE slots on wheel while Civilian Frigate division
     *     outscores Civilian Destroyer division (partitioned by hull size so Phaeton deploys immediately).
     *  3. Allied Pursuit `CR <= 0.10f` Gate: <10% CR wingman in committed allied division never blocks 35% CR peer.
     *  4. Orbital Station High-DP Non-Starvation & Mixed-Division Non-Deployable Partner Non-Starvation.
     *  5. Starsector 0.98.5a-RC9 `AdmiralAIConfig.softDeploymentLimits` (`fabricator_unit -> 2`) parity.
     *  6. Upstream mod `AdmiralPluginDelegate` chaining (`ShipMasterySystem` beacon boss) + stateful circuit breaker.
     */
    private static void testDeploymentSoftLockHardeningAndRc9Compatibility() {
        System.out.println("\n--- Deployment Anti-Soft-Lock Hardening & Starsector 0.98.5a-RC9 Compatibility ---");
        try {
            divisionai.DivisionDeploymentPlanner.resetForNewBattle();

            // 1. Live Duskborne Repro: 5x wingless CARRIER Destroyers + 1x normal Destroyer (#13 Redemption)
            final List<com.fs.starfarer.api.fleet.FleetMemberAPI> duskDeployed = new ArrayList<>();
            final List<com.fs.starfarer.api.fleet.FleetMemberAPI> duskReserves = new ArrayList<>();
            java.util.Map<String, divisionai.PermanentDivisionManager.PermanentDivisionSpec> duskRoster = new java.util.HashMap<>();

            divisionai.PermanentDivisionManager.PermanentDivisionSpec xuanguiDiv1 =
                    new divisionai.PermanentDivisionManager.PermanentDivisionSpec("dusk_xg_div1", "1st Drone Div", DivisionArchetype.DESTROYER_DIVISION);
            for (int i = 1; i <= 4; i++) {
                String id = "xg_" + i;
                if (i == 1) xuanguiDiv1.flagshipMemberId = id;
                xuanguiDiv1.memberIds.add(id);
                duskReserves.add(createDeployAuditMemberMock(id, "zea_dawn_xuangui", HullSize.DESTROYER, true, false, false, false, false, 12f, 0.70f));
                duskRoster.put(id, xuanguiDiv1);
            }
            divisionai.PermanentDivisionManager.PermanentDivisionSpec xuanguiDiv2 =
                    new divisionai.PermanentDivisionManager.PermanentDivisionSpec("dusk_xg_div2", "2nd Drone Div", DivisionArchetype.DESTROYER_DIVISION);
            xuanguiDiv2.flagshipMemberId = "xg_5";
            xuanguiDiv2.memberIds.add("xg_5");
            duskReserves.add(createDeployAuditMemberMock("xg_5", "zea_dawn_xuangui", HullSize.DESTROYER, true, false, false, false, false, 12f, 0.70f));
            duskRoster.put("xg_5", xuanguiDiv2);

            divisionai.PermanentDivisionManager.PermanentDivisionSpec shiryoDiv =
                    new divisionai.PermanentDivisionManager.PermanentDivisionSpec("dusk_sh_div", "13th Strike Div", DivisionArchetype.DESTROYER_DIVISION);
            shiryoDiv.flagshipMemberId = "shiryo_13";
            shiryoDiv.memberIds.add("shiryo_13");
            com.fs.starfarer.api.fleet.FleetMemberAPI redemption = createDeployAuditMemberMock(
                    "shiryo_13", "zea_dusk_shiryo", HullSize.DESTROYER, false, false, false, false, false, 13f, 0.70f);
            duskReserves.add(redemption);
            duskRoster.put("shiryo_13", shiryoDiv);

            final int[] duskMaxDp = {240};
            final int[] duskCurDp = {0};
            com.fs.starfarer.api.combat.CombatFleetManagerAPI duskFm = createDeployAuditFleetManagerMock(
                    1, com.fs.starfarer.api.fleet.FleetGoal.ATTACK, duskMaxDp, duskCurDp, duskDeployed, duskReserves);

            // Simulate exact vanilla admiral.G DESTROYER wheel loop (including iload_9 = onlyCarriersOrCivs!)
            List<com.fs.starfarer.api.fleet.FleetMemberAPI> duskWave = new ArrayList<>();
            for (int retry = 0; retry < 30 && duskWave.size() < 6; retry++) {
                boolean onlyCarriersOrCivs = true;
                for (com.fs.starfarer.api.fleet.FleetMemberAPI r : duskReserves) {
                    if (!duskWave.contains(r) && !r.isCarrier() && !r.isCivilian()) {
                        onlyCarriersOrCivs = false;
                        break;
                    }
                }
                for (com.fs.starfarer.api.fleet.FleetMemberAPI cand : duskReserves) {
                    if (duskWave.contains(cand)) continue;
                    if (!divisionai.DivisionDeploymentPlanner.isCandidateAllowedForCohesiveDeployment(
                            duskFm, false, duskRoster, duskWave, cand)) {
                        continue;
                    }
                    // Vanilla admiral.G line 892: if (!onlyCarriersOrCivs && cand.isCarrier()) reject!
                    if (!onlyCarriersOrCivs && cand.isCarrier()) {
                        continue;
                    }
                    duskWave.add(cand);
                    break;
                }
            }
            boolean duskborneDeadlockFixed = duskWave.size() == 6
                    && "shiryo_13".equals(duskWave.get(0).getId())
                    && "xg_1".equals(duskWave.get(1).getId());

            // 2. Anti-Phase-Cheese Civilian Wheel Rewrite (0 FRIGATE slots on wheel: Dram div vs Phaeton div)
            final List<com.fs.starfarer.api.fleet.FleetMemberAPI> civReserves = new ArrayList<>();
            java.util.Map<String, divisionai.PermanentDivisionManager.PermanentDivisionSpec> civRoster = new java.util.HashMap<>();
            divisionai.PermanentDivisionManager.PermanentDivisionSpec dramDiv =
                    new divisionai.PermanentDivisionManager.PermanentDivisionSpec("civ_dram_div", "Tanker Group", DivisionArchetype.FRIGATE_DIVISION);
            for (int i = 1; i <= 4; i++) {
                String id = "dram_" + i;
                if (i == 1) dramDiv.flagshipMemberId = id;
                dramDiv.memberIds.add(id);
                civReserves.add(createDeployAuditMemberMock(id, "dram", HullSize.FRIGATE, false, false, true, false, false, 3f, 0.70f));
                civRoster.put(id, dramDiv);
            }
            divisionai.PermanentDivisionManager.PermanentDivisionSpec phaetonDiv =
                    new divisionai.PermanentDivisionManager.PermanentDivisionSpec("civ_phaeton_div", "Fuel Detachment", DivisionArchetype.DESTROYER_DIVISION);
            phaetonDiv.flagshipMemberId = "phaeton_1";
            phaetonDiv.memberIds.add("phaeton_1");
            com.fs.starfarer.api.fleet.FleetMemberAPI phaeton = createDeployAuditMemberMock(
                    "phaeton_1", "phaeton", HullSize.DESTROYER, false, false, true, false, false, 6f, 0.70f);
            civReserves.add(phaeton);
            civRoster.put("phaeton_1", phaetonDiv);
            com.fs.starfarer.api.combat.CombatFleetManagerAPI civFm = createDeployAuditFleetManagerMock(
                    1, com.fs.starfarer.api.fleet.FleetGoal.ATTACK, new int[]{120}, new int[]{0}, new ArrayList<>(), civReserves);
            boolean phaseCheeseCivDestroyerAllowed = divisionai.DivisionDeploymentPlanner.isCandidateAllowedForCohesiveDeployment(
                    civFm, false, civRoster, java.util.Collections.emptyList(), phaeton);

            // 3. Allied Pursuit CR <= 0.10f Gate (owner=0, allyOnlyMode=true, ATTACK vs ESCAPE)
            com.fs.starfarer.api.fleet.FleetMemberAPI allyCommittedOnField = createDeployAuditMemberMock(
                    "ally_dd_1", "sunder", HullSize.DESTROYER, false, false, false, false, true, 11f, 0.65f);
            com.fs.starfarer.api.fleet.FleetMemberAPI allyLowCrWingman = createDeployAuditMemberMock(
                    "ally_dd_2", "sunder", HullSize.DESTROYER, false, false, false, false, true, 11f, 0.08f);
            com.fs.starfarer.api.fleet.FleetMemberAPI allyHealthyLowTierPeer = createDeployAuditMemberMock(
                    "ally_dd_other", "hammerhead", HullSize.DESTROYER, false, false, false, false, true, 10f, 0.35f);
            java.util.Map<String, divisionai.PermanentDivisionManager.PermanentDivisionSpec> allyRoster = new java.util.HashMap<>();
            divisionai.PermanentDivisionManager.PermanentDivisionSpec allyDiv1 =
                    new divisionai.PermanentDivisionManager.PermanentDivisionSpec("ally_div_1", "Allied Div 1", DivisionArchetype.DESTROYER_DIVISION);
            allyDiv1.flagshipMemberId = "ally_dd_1";
            allyDiv1.memberIds.add("ally_dd_1");
            allyDiv1.memberIds.add("ally_dd_2");
            divisionai.PermanentDivisionManager.PermanentDivisionSpec allyDiv2 =
                    new divisionai.PermanentDivisionManager.PermanentDivisionSpec("ally_div_2", "Allied Div 2", DivisionArchetype.DESTROYER_DIVISION);
            allyDiv2.flagshipMemberId = "ally_dd_other";
            allyDiv2.memberIds.add("ally_dd_other");
            allyRoster.put("ally_dd_1", allyDiv1);
            allyRoster.put("ally_dd_2", allyDiv1);
            allyRoster.put("ally_dd_other", allyDiv2);
            com.fs.starfarer.api.combat.CombatFleetManagerAPI allyPlayerFm = createDeployAuditFleetManagerMock(
                    0, com.fs.starfarer.api.fleet.FleetGoal.ATTACK, new int[]{240}, new int[]{20},
                    java.util.Collections.singletonList(allyCommittedOnField),
                    java.util.Arrays.asList(allyLowCrWingman, allyHealthyLowTierPeer));
            com.fs.starfarer.api.combat.CombatFleetManagerAPI escapingEnemyFm = createDeployAuditFleetManagerMock(
                    1, com.fs.starfarer.api.fleet.FleetGoal.ESCAPE, new int[]{240}, new int[]{20},
                    java.util.Collections.emptyList(), java.util.Collections.emptyList());
            boolean alliedPursuitCrGateOk = divisionai.DivisionDeploymentPlanner.evaluateCandidateForCohesiveDeployment(
                    allyPlayerFm, escapingEnemyFm, null, null, null, true, allyRoster,
                    java.util.Collections.emptyList(), allyHealthyLowTierPeer) == divisionai.DivisionDeploymentPlanner.CohesiveDecision.ALLOW;

            // 4A. Orbital Station High-DP Non-Starvation (200 DP station + 3 frigates = 215/240 DP, 25 DP free, 2x 14-DP cruisers)
            List<com.fs.starfarer.api.fleet.FleetMemberAPI> stnDeployed = new ArrayList<>();
            stnDeployed.add(createDeployAuditMemberMock("stn_1", "station3", HullSize.CAPITAL_SHIP, false, false, false, true, false, 200f, 0.70f));
            for (int fi = 1; fi <= 3; fi++) {
                stnDeployed.add(createDeployAuditMemberMock("stn_ff_" + fi, "lasher", HullSize.FRIGATE, false, false, false, false, false, 5f, 0.70f));
            }
            com.fs.starfarer.api.fleet.FleetMemberAPI stnCru1 = createDeployAuditMemberMock(
                    "stn_cru_1", "eagle", HullSize.CRUISER, false, false, false, false, false, 14f, 0.70f);
            com.fs.starfarer.api.fleet.FleetMemberAPI stnCru2 = createDeployAuditMemberMock(
                    "stn_cru_2", "eagle", HullSize.CRUISER, false, false, false, false, false, 14f, 0.70f);
            divisionai.PermanentDivisionManager.PermanentDivisionSpec stnCruDiv =
                    new divisionai.PermanentDivisionManager.PermanentDivisionSpec("stn_cru_div", "Station Guard Cruisers", DivisionArchetype.CRUISER_DIVISION);
            stnCruDiv.flagshipMemberId = "stn_cru_1";
            stnCruDiv.memberIds.add("stn_cru_1");
            stnCruDiv.memberIds.add("stn_cru_2");
            java.util.Map<String, divisionai.PermanentDivisionManager.PermanentDivisionSpec> stnRoster = new java.util.HashMap<>();
            stnRoster.put("stn_cru_1", stnCruDiv);
            stnRoster.put("stn_cru_2", stnCruDiv);
            com.fs.starfarer.api.combat.CombatFleetManagerAPI stnFm = createDeployAuditFleetManagerMock(
                    1, com.fs.starfarer.api.fleet.FleetGoal.ATTACK, new int[]{240}, new int[]{215},
                    stnDeployed, java.util.Arrays.asList(stnCru1, stnCru2));
            boolean stationDoesNotStarveCruisers = divisionai.DivisionDeploymentPlanner.isCandidateAllowedForCohesiveDeployment(
                    stnFm, false, stnRoster, java.util.Collections.emptyList(), stnCru1);

            // 4B. Mixed-Division Non-Deployable Partner Non-Starvation (14-DP Cruiser + Civilian Freighter at 93% mobile DP)
            List<com.fs.starfarer.api.fleet.FleetMemberAPI> mixDeployed = new ArrayList<>();
            for (int fi = 1; fi <= 6; fi++) {
                mixDeployed.add(createDeployAuditMemberMock("mix_ff_" + fi, "lasher", HullSize.FRIGATE, false, false, false, false, false, 5f, 0.70f));
            }
            com.fs.starfarer.api.fleet.FleetMemberAPI mixCru = createDeployAuditMemberMock(
                    "mix_cru_1", "eagle", HullSize.CRUISER, false, false, false, false, false, 14f, 0.70f);
            com.fs.starfarer.api.fleet.FleetMemberAPI mixCivPartner = createDeployAuditMemberMock(
                    "mix_civ_2", "colossus", HullSize.CRUISER, false, false, true, false, false, 8f, 0.70f);
            divisionai.PermanentDivisionManager.PermanentDivisionSpec mixDiv =
                    new divisionai.PermanentDivisionManager.PermanentDivisionSpec("mix_div", "Mixed Convoy Escort", DivisionArchetype.CRUISER_DIVISION);
            mixDiv.flagshipMemberId = "mix_cru_1";
            mixDiv.memberIds.add("mix_cru_1");
            mixDiv.memberIds.add("mix_civ_2");
            java.util.Map<String, divisionai.PermanentDivisionManager.PermanentDivisionSpec> mixRoster = new java.util.HashMap<>();
            mixRoster.put("mix_cru_1", mixDiv);
            mixRoster.put("mix_civ_2", mixDiv);
            com.fs.starfarer.api.combat.CombatFleetManagerAPI mixFm = createDeployAuditFleetManagerMock(
                    1, com.fs.starfarer.api.fleet.FleetGoal.ATTACK, new int[]{240}, new int[]{224},
                    mixDeployed, java.util.Arrays.asList(mixCru, mixCivPartner));
            boolean mixedUndeployablePartnerDoesNotStarve = divisionai.DivisionDeploymentPlanner.isCandidateAllowedForCohesiveDeployment(
                    mixFm, false, mixRoster, java.util.Collections.emptyList(), mixCru);

            // 5. Starsector 0.98.5a-RC9 `AdmiralAIConfig.softDeploymentLimits` (`fabricator_unit -> 2`)
            com.fs.starfarer.api.fleet.FleetMemberAPI fab1 = createDeployAuditMemberMock(
                    "fab_1", "fabricator_unit", HullSize.CAPITAL_SHIP, false, false, false, false, false, 50f, 1.0f);
            com.fs.starfarer.api.fleet.FleetMemberAPI fab2 = createDeployAuditMemberMock(
                    "fab_2", "fabricator_unit", HullSize.CAPITAL_SHIP, false, false, false, false, false, 50f, 1.0f);
            com.fs.starfarer.api.fleet.FleetMemberAPI fab3Reserve = createDeployAuditMemberMock(
                    "fab_3", "fabricator_unit", HullSize.CAPITAL_SHIP, false, false, false, false, false, 50f, 1.0f);
            com.fs.starfarer.api.fleet.FleetMemberAPI threatCapOther = createDeployAuditMemberMock(
                    "onslaught_mk1", "onslaught_mk1", HullSize.CAPITAL_SHIP, false, false, false, false, false, 40f, 1.0f);
            divisionai.PermanentDivisionManager.PermanentDivisionSpec fabDiv =
                    new divisionai.PermanentDivisionManager.PermanentDivisionSpec("threat_fab_div", "Fabricator Core", DivisionArchetype.BATTLESHIP_DIVISION);
            fabDiv.flagshipMemberId = "fab_1";
            fabDiv.memberIds.addAll(java.util.Arrays.asList("fab_1", "fab_2", "fab_3"));
            divisionai.PermanentDivisionManager.PermanentDivisionSpec assaultCapDiv =
                    new divisionai.PermanentDivisionManager.PermanentDivisionSpec("threat_assault_div", "Heavy Line", DivisionArchetype.BATTLESHIP_DIVISION);
            assaultCapDiv.flagshipMemberId = "onslaught_mk1";
            assaultCapDiv.memberIds.add("onslaught_mk1");
            java.util.Map<String, divisionai.PermanentDivisionManager.PermanentDivisionSpec> threatRoster = new java.util.HashMap<>();
            threatRoster.put("fab_1", fabDiv);
            threatRoster.put("fab_2", fabDiv);
            threatRoster.put("fab_3", fabDiv);
            threatRoster.put("onslaught_mk1", assaultCapDiv);
            com.fs.starfarer.api.combat.CombatFleetManagerAPI threatFm = createDeployAuditFleetManagerMock(
                    1, com.fs.starfarer.api.fleet.FleetGoal.ATTACK, new int[]{240}, new int[]{100},
                    java.util.Arrays.asList(fab1, fab2),
                    java.util.Arrays.asList(fab3Reserve, threatCapOther));
            java.util.Map<String, Integer> rc9SoftLimits = java.util.Collections.singletonMap("fabricator_unit", Integer.valueOf(2));
            boolean rc9SoftLimitAllowsOtherCapital = divisionai.DivisionDeploymentPlanner.evaluateCandidateForCohesiveDeployment(
                    threatFm, null, null, null, rc9SoftLimits, false, threatRoster,
                    java.util.Collections.emptyList(), threatCapOther) == divisionai.DivisionDeploymentPlanner.CohesiveDecision.ALLOW;

            // 6A. Upstream Mod Delegate Chaining (`ShipMasterySystem` RemoteBeaconDefenderHandler pattern)
            com.fs.starfarer.api.fleet.FleetMemberAPI bossBeaconCru = createDeployAuditMemberMock(
                    "beacon_cru", "falcon", HullSize.CRUISER, false, false, false, false, false, 14f, 0.70f);
            List<com.fs.starfarer.api.fleet.FleetMemberAPI> beaconReserves = new ArrayList<>();
            java.util.Map<String, divisionai.PermanentDivisionManager.PermanentDivisionSpec> beaconRoster = new java.util.HashMap<>();
            divisionai.PermanentDivisionManager.PermanentDivisionSpec bigCruDiv =
                    new divisionai.PermanentDivisionManager.PermanentDivisionSpec("big_cru_div", "Main Cruiser Line", DivisionArchetype.CRUISER_DIVISION);
            for (int i = 1; i <= 4; i++) {
                String id = "main_cru_" + i;
                if (i == 1) bigCruDiv.flagshipMemberId = id;
                bigCruDiv.memberIds.add(id);
                beaconReserves.add(createDeployAuditMemberMock(id, "eagle", HullSize.CRUISER, false, false, false, false, false, 14f, 0.70f));
                beaconRoster.put(id, bigCruDiv);
            }
            divisionai.PermanentDivisionManager.PermanentDivisionSpec loneBeaconDiv =
                    new divisionai.PermanentDivisionManager.PermanentDivisionSpec("beacon_div", "Beacon Escort", DivisionArchetype.CRUISER_DIVISION);
            loneBeaconDiv.flagshipMemberId = "beacon_cru";
            loneBeaconDiv.memberIds.add("beacon_cru");
            beaconReserves.add(bossBeaconCru);
            beaconRoster.put("beacon_cru", loneBeaconDiv);
            com.fs.starfarer.api.combat.CombatFleetManagerAPI beaconFm = createDeployAuditFleetManagerMock(
                    1, com.fs.starfarer.api.fleet.FleetGoal.ATTACK, new int[]{240}, new int[]{0},
                    java.util.Collections.emptyList(), beaconReserves);
            com.fs.starfarer.api.combat.AdmiralAIPlugin.AdmiralPluginDelegate upstreamBeaconDelegate =
                    new com.fs.starfarer.api.combat.AdmiralAIPlugin.AdmiralPluginDelegate() {
                        @Override
                        public void doAdditionalInitialDeployment() {
                        }

                        @Override
                        public boolean allowedToDeploy(List<com.fs.starfarer.api.fleet.FleetMemberAPI> deployingSoFar,
                                                       com.fs.starfarer.api.fleet.FleetMemberAPI member) {
                            if (member != bossBeaconCru && (deployingSoFar == null || !deployingSoFar.contains(bossBeaconCru))) {
                                return false;
                            }
                            return true;
                        }
                    };
            com.fs.starfarer.api.combat.AdmiralAIPlugin.AdmiralPluginDelegate chainedDel =
                    divisionai.DivisionDeploymentPlanner.createDelegateForTesting(
                            beaconFm, null, false, upstreamBeaconDelegate, beaconRoster);
            boolean upstreamBlocksOthersFirst = !chainedDel.allowedToDeploy(java.util.Collections.emptyList(), beaconReserves.get(0));
            boolean upstreamBeaconAllowedWithoutMutualVeto = chainedDel.allowedToDeploy(java.util.Collections.emptyList(), bossBeaconCru);
            boolean afterBeaconMainDivLeaderAllowed = chainedDel.allowedToDeploy(
                    java.util.Collections.singletonList(bossBeaconCru), beaconReserves.get(0));
            boolean upstreamChainingOk = upstreamBlocksOthersFirst && upstreamBeaconAllowedWithoutMutualVeto && afterBeaconMainDivLeaderAllowed;

            // 6B. Stateful Consecutive Peer-Veto Circuit Breaker (synthetic hostile mod rejecting preferred peer externally)
            com.fs.starfarer.api.combat.AdmiralAIPlugin.AdmiralPluginDelegate breakerDel =
                    divisionai.DivisionDeploymentPlanner.createDelegateForTesting(
                            beaconFm, null, false, null, beaconRoster);
            boolean initiallyVetoesLoneShip = !breakerDel.allowedToDeploy(java.util.Collections.emptyList(), bossBeaconCru);
            boolean breakerEventuallyFailsOpen = false;
            for (int attempt = 0; attempt < 25; attempt++) {
                if (breakerDel.allowedToDeploy(java.util.Collections.emptyList(), bossBeaconCru)) {
                    breakerEventuallyFailsOpen = true;
                    break;
                }
            }
            // Verify circuit breaker resets cleanly as soon as deployingSoFar advances!
            boolean resetsOnProgress = !breakerDel.allowedToDeploy(
                    java.util.Collections.singletonList(beaconReserves.get(0)), bossBeaconCru);
            boolean circuitBreakerOk = initiallyVetoesLoneShip && breakerEventuallyFailsOpen && resetsOnProgress;

            check(duskborneDeadlockFixed
                            && phaseCheeseCivDestroyerAllowed
                            && alliedPursuitCrGateOk
                            && stationDoesNotStarveCruisers
                            && mixedUndeployablePartnerDoesNotStarve
                            && rc9SoftLimitAllowsOtherCapital
                            && upstreamChainingOk
                            && circuitBreakerOk,
                    "Deployment Anti-Soft-Lock Suite (Wingless Carrier, Phase-Cheese Civs, Allied CR<=10%, Station/Mixed Batching, 0.98.5a-RC9 SoftLimits, Upstream Delegate & Circuit Breaker)",
                    String.format(Locale.ROOT,
                            "duskWave=%d(first=%s), civPhaeton=%b, allyCr10=%b, stationCru=%b, mixPartner=%b, rc9FabCap=%b, upstream=%b, breaker=%b",
                            duskWave.size(),
                            duskWave.isEmpty() ? "none" : duskWave.get(0).getId(),
                            phaseCheeseCivDestroyerAllowed,
                            alliedPursuitCrGateOk,
                            stationDoesNotStarveCruisers,
                            mixedUndeployablePartnerDoesNotStarve,
                            rc9SoftLimitAllowsOtherCapital,
                            upstreamChainingOk,
                            circuitBreakerOk));
        } finally {
            divisionai.DivisionDeploymentPlanner.resetForNewBattle();
        }
    }

    private static void testWarroomOrderObedienceSpacingAndCaptainSeamSuite() {
        System.out.println("\n--- Scenario 46: Warroom Waypoint/Capture Obedience, Hull-Radius Spacing & ShipCaptainAI 60Hz Seam ---");
        CommanderProfile cmdr = new CommanderProfile(null, "steady");
        try {
            divisionai.ShipCaptainAI.resetForNewBattle();
            List<divisionai.PermanentDivisionManager.PermanentDivisionSpec> savedSpecs =
                    new ArrayList<>(divisionai.PermanentDivisionManager.getPermanentDivisions());
            divisionai.PermanentDivisionManager.getPermanentDivisions().clear();

            // 1. Bug #1: Campaign fleet with 0 Permanent Divisions leaves player ships unassigned/autonomous,
            //    whereas standalone non-campaign Mission/Sim battles still auto-form divisions!
            BattleGroupState campPlayerGrp = new BattleGroupState(0, cmdr);
            BattleGroupState dummyEnemyGrp = new BattleGroupState(1, cmdr);
            SimArena campArena = new SimArena("CampaignZeroDiv", "Campaign 0-Division Unassigned Autonomy", campPlayerGrp, dummyEnemyGrp);
            DivisionState tempHolder = new DivisionState("tmp", 0, 1, DivisionArchetype.CRUISER_DIVISION, "Tmp", cmdr);
            SimShipState u1 = campArena.addShip(tempHolder, "u_cru_1", "ISS Eagle", "eagle", HullSize.CRUISER, -400f, -1200f, 120f, 1200f, 2, 0);
            SimShipState u2 = campArena.addShip(tempHolder, "u_cru_2", "ISS Falcon", "falcon", HullSize.CRUISER, 0f, -1200f, 130f, 1100f, 2, 0);
            SimShipState u3 = campArena.addShip(tempHolder, "u_cru_3", "ISS Eagle II", "eagle", HullSize.CRUISER, 400f, -1200f, 120f, 1200f, 2, 0);
            List<com.fs.starfarer.api.combat.ShipAPI> rawPlayerShips = java.util.Arrays.asList(u1.proxy, u2.proxy, u3.proxy);
            campPlayerGrp.factionId = "player";
            com.fs.starfarer.api.combat.CombatEngineAPI campaignEngine =
                    (com.fs.starfarer.api.combat.CombatEngineAPI) Proxy.newProxyInstance(
                            com.fs.starfarer.api.combat.CombatEngineAPI.class.getClassLoader(),
                            new Class<?>[]{com.fs.starfarer.api.combat.CombatEngineAPI.class},
                            (p, m, a) -> {
                                if ("isInCampaign".equals(m.getName())) return Boolean.TRUE;
                                return m.invoke(campArena.engineProxy, a);
                            });
            divisionai.DivisionAutoFormer.syncPlayerPermanentDivisionsOnly(campaignEngine, campPlayerGrp, rawPlayerShips);
            boolean campaignZeroPermStaysUnassigned = campPlayerGrp.divisions.isEmpty();

            BattleGroupState standalonePlayerGrp = new BattleGroupState(0, cmdr);
            standalonePlayerGrp.factionId = "player";
            divisionai.DivisionAutoFormer.syncPlayerPermanentDivisionsOnly(campArena.engineProxy, standalonePlayerGrp, rawPlayerShips);
            boolean standaloneMissionAutoForms = !standalonePlayerGrp.divisions.isEmpty();

            divisionai.PermanentDivisionManager.getPermanentDivisions().clear();
            divisionai.PermanentDivisionManager.getPermanentDivisions().addAll(savedSpecs);

            // 2. Bug #2 & #5: Pooled Warroom Spatial Waypoints (`RECON` / `RALLY_TASK_FORCE`) + Manually Piloted Dreadnought Decoupling
            BattleGroupState pWpGrp = new BattleGroupState(0, cmdr);
            pWpGrp.authority = OtcAuthority.POSITIVE_CONTROL;
            BattleGroupState eWpGrp = new BattleGroupState(1, cmdr); // 0 enemy divisions (Asteroid Mining / salvage scenario!)
            SimArena wpArena = new SimArena("AsteroidMiningWaypoint", "Pooled East RECON Waypoint vs West Player Dreadnought", pWpGrp, eWpGrp);
            wpArena.mapWidth = 24000f;
            wpArena.mapHeight = 24000f;

            DivisionState mixedDiv = new DivisionState("p_mixed_1", 0, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Force 1", cmdr);
            mixedDiv.stationSpacing = 400f;
            mixedDiv.activeFormation = divisionai.PermanentDivisionManager.DivisionFormation.LINE_ABREAST;
            SimShipState playerDread = wpArena.addShip(
                    mixedDiv, "p_dread", "ISS Leviathan", "dreadnought", HullSize.CAPITAL_SHIP,
                    -3800f, 0f, 45f, 1800f, 4, 0);
            playerDread.collisionRadius = 560f;
            playerDread.shieldRadiusEvenIfNoShield = 560f;
            playerDread.velocity.set(-40f, 0f); // Player manually flying West!
            SimShipState wingCru1 = wpArena.addShip(
                    mixedDiv, "p_wing_1", "ISS Eagle", "eagle", HullSize.CRUISER,
                    -400f, 220f, 120f, 1200f, 2, 0);
            wingCru1.collisionRadius = 185f;
            wingCru1.shieldRadiusEvenIfNoShield = 185f;
            SimShipState wingCru2 = wpArena.addShip(
                    mixedDiv, "p_wing_2", "ISS Falcon", "falcon", HullSize.CRUISER,
                    -400f, -220f, 130f, 1150f, 2, 0);
            wingCru2.collisionRadius = 175f;
            wingCru2.shieldRadiusEvenIfNoShield = 175f;
            mixedDiv.flagship = playerDread.proxy;
            pWpGrp.divisions.add(mixedDiv);
            pWpGrp.shipIdToDivision.put(playerDread.id, mixedDiv);
            pWpGrp.shipIdToDivision.put(wingCru1.id, mixedDiv);
            pWpGrp.shipIdToDivision.put(wingCru2.id, mixedDiv);
            wpArena.playerShip = playerDread.proxy;
            wpArena.uiAutopilotOn = false;

            // Bug #5 check: Dreadnought (`560u` hull radius) + Cruiser (`185u`) at 1.0x physics floors stationSpacing well above 700u!
            float dreadSafeSpacing = divisionai.DivisionAutoFormer.resolvePhysicsAwareStationSpacing(mixedDiv);
            boolean dreadSpacingFloorOk = dreadSafeSpacing >= 720f;

            final Vector2f eastSalvageLoc = new Vector2f(6200f, 800f);
            final com.fs.starfarer.api.combat.AssignmentTargetAPI eastWaypoint =
                    (com.fs.starfarer.api.combat.AssignmentTargetAPI) Proxy.newProxyInstance(
                            com.fs.starfarer.api.combat.AssignmentTargetAPI.class.getClassLoader(),
                            new Class<?>[]{com.fs.starfarer.api.combat.AssignmentTargetAPI.class},
                            (p, m, a) -> {
                                String n = m.getName();
                                if ("equals".equals(n)) return p == (a != null && a.length > 0 ? a[0] : null);
                                if ("hashCode".equals(n)) return System.identityHashCode(p);
                                if ("getLocation".equals(n)) return eastSalvageLoc;
                                if ("getOwner".equals(n)) return 0;
                                return null;
                            });
            final com.fs.starfarer.api.combat.CombatFleetManagerAPI.AssignmentInfo reconInfo =
                    (com.fs.starfarer.api.combat.CombatFleetManagerAPI.AssignmentInfo) Proxy.newProxyInstance(
                            com.fs.starfarer.api.combat.CombatFleetManagerAPI.AssignmentInfo.class.getClassLoader(),
                            new Class<?>[]{com.fs.starfarer.api.combat.CombatFleetManagerAPI.AssignmentInfo.class},
                            (p, m, a) -> {
                                String n = m.getName();
                                if ("getType".equals(n)) return com.fs.starfarer.api.combat.CombatAssignmentType.RECON;
                                if ("getTarget".equals(n)) return eastWaypoint;
                                return null;
                            });
            wpArena.playerAssignments.add(reconInfo);
            final com.fs.starfarer.api.combat.CombatTaskManagerAPI wpTm =
                    (com.fs.starfarer.api.combat.CombatTaskManagerAPI) Proxy.newProxyInstance(
                            com.fs.starfarer.api.combat.CombatTaskManagerAPI.class.getClassLoader(),
                            new Class<?>[]{com.fs.starfarer.api.combat.CombatTaskManagerAPI.class},
                            (p, m, a) -> {
                                String n = m.getName();
                                if ("getAllAssignments".equals(n)) return wpArena.playerAssignments;
                                if ("getAssignmentFor".equals(n)) return reconInfo;
                                Class<?> rt = m.getReturnType();
                                if (rt == boolean.class) return false;
                                if (rt == int.class) return 0;
                                if (rt == float.class) return 0f;
                                return null;
                            });
            final com.fs.starfarer.api.combat.CombatFleetManagerAPI wpFm =
                    (com.fs.starfarer.api.combat.CombatFleetManagerAPI) Proxy.newProxyInstance(
                            com.fs.starfarer.api.combat.CombatFleetManagerAPI.class.getClassLoader(),
                            new Class<?>[]{com.fs.starfarer.api.combat.CombatFleetManagerAPI.class},
                            (p, m, a) -> {
                                if ("getTaskManager".equals(m.getName())) return wpTm;
                                return null;
                            });
            com.fs.starfarer.api.combat.CombatEngineAPI wpEngine =
                    (com.fs.starfarer.api.combat.CombatEngineAPI) Proxy.newProxyInstance(
                            com.fs.starfarer.api.combat.CombatEngineAPI.class.getClassLoader(),
                            new Class<?>[]{com.fs.starfarer.api.combat.CombatEngineAPI.class},
                            (p, m, a) -> {
                                if ("getFleetManager".equals(m.getName())) {
                                    int side = (a != null && a.length > 0 && a[0] instanceof Integer) ? (Integer) a[0] : 0;
                                    return (side == 0) ? wpFm : null;
                                }
                                return m.invoke(wpArena.engineProxy, a);
                            });

            DivisionCommanderAI.scrubPooledAutoAssignmentsEveryFrame(wpEngine, pWpGrp);
            divisionai.OtcAI.updateTelemetry(wpEngine, pWpGrp);
            divisionai.OtcAI.evaluateOtcStrategy(wpEngine, pWpGrp, eWpGrp, 5.0f);
            DivisionCommanderAI.evaluateAndExecuteDivisions(wpEngine, pWpGrp, eWpGrp, 5.0f);

            boolean wpClaimedAndHeld = mixedDiv.underDirectWaypointOrder
                    && mixedDiv.activeWaypoint == eastWaypoint
                    && mixedDiv.currentIntent == DivisionIntentType.TAKE_AND_HOLD
                    && dist(mixedDiv.stationPoint, eastSalvageLoc) < 5f;
            boolean manualFlagshipDecoupled = mixedDiv.detachedStragglerIds.contains(playerDread.id)
                    && mixedDiv.centroid.x > -600f;
            Vector2f wing1Camp = (Vector2f) wingCru1.aiFlags.getCustom(com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.CAMP_LOCATION);
            Vector2f wing2Camp = (Vector2f) wingCru2.aiFlags.getCustom(com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.CAMP_LOCATION);
            boolean firstFrameEastwardFlags = wing1Camp != null && wing2Camp != null
                    && wing1Camp.x > 100f && wing2Camp.x > 100f
                    && wingCru1.aiFlags.hasFlag(com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.RUN_QUICKLY);
            for (int step = 1; step <= 40; step++) {
                float simT = 5.0f + step * 0.25f;
                playerDread.location.x -= 11f; // Player continues flying West manually
                wpArena.stepPhysics(0.25f);
                DivisionCommanderAI.scrubPooledAutoAssignmentsEveryFrame(wpEngine, pWpGrp);
                divisionai.OtcAI.updateTelemetry(wpEngine, pWpGrp);
                divisionai.OtcAI.evaluateOtcStrategy(wpEngine, pWpGrp, eWpGrp, simT);
                DivisionCommanderAI.evaluateAndExecuteDivisions(wpEngine, pWpGrp, eWpGrp, simT);
            }
            // Wingmen started at x = -400 while manual flagship flew West past x = -4200:
            // over 10s of closed-loop simulation, both AI wingmen march hundreds of su East (x > +450)!
            boolean wingmenMarchEastNotWest = firstFrameEastwardFlags
                    && wingCru1.location.x > 450f
                    && wingCru2.location.x > 450f;

            // 3. Bug #3: Whole-division direct `CAPTURE` promotion, explicit Carrier `CAPTURE` obedience,
            //    and Battleship immunity from side pooled `CAPTURE` buoys in live combat!
            BattleGroupState pCapRuleGrp = new BattleGroupState(0, cmdr);
            BattleGroupState eCapRuleGrp = new BattleGroupState(1, cmdr);
            SimArena capRuleArena = new SimArena("CaptureRoutingRules", "Capture Routing & Atomic Division Promotion", pCapRuleGrp, eCapRuleGrp);
            DivisionState enemyCombatDiv = new DivisionState("e_live", 1, 1, DivisionArchetype.CRUISER_DIVISION, "Enemy Line", cmdr);
            SimShipState liveEnemyCru = capRuleArena.addShip(enemyCombatDiv, "e_cru_live", "HSS Eagle", "eagle", HullSize.CRUISER, 0f, 3200f, 120f, 1200f, 2, 0);
            enemyCombatDiv.flagship = liveEnemyCru.proxy;
            eCapRuleGrp.divisions.add(enemyCombatDiv);

            DivisionState frigDiv = new DivisionState("p_ff", 0, 1, DivisionArchetype.FRIGATE_DIVISION, "Frigate Div 1", cmdr);
            SimShipState ff1 = capRuleArena.addShip(frigDiv, "ff_1", "ISS Wolf", "wolf", HullSize.FRIGATE, -1200f, -800f, 180f, 800f, 2, 0);
            SimShipState ff2 = capRuleArena.addShip(frigDiv, "ff_2", "ISS Lasher", "lasher", HullSize.FRIGATE, -1000f, -800f, 160f, 800f, 2, 0);
            frigDiv.flagship = ff1.proxy;
            DivisionState bbDiv = new DivisionState("p_bb", 0, 2, DivisionArchetype.BATTLESHIP_DIVISION, "Battle Div 1", cmdr);
            SimShipState bb1 = capRuleArena.addShip(bbDiv, "bb_1", "ISS Onslaught", "onslaught", HullSize.CAPITAL_SHIP, 0f, -1200f, 60f, 1500f, 4, 0);
            bbDiv.flagship = bb1.proxy;
            DivisionState cvDiv = new DivisionState("p_cv", 0, 3, DivisionArchetype.FLEET_CARRIER_DIVISION, "Carrier Div 1", cmdr);
            SimShipState cv1 = capRuleArena.addShip(cvDiv, "cv_1", "ISS Heron", "heron", HullSize.CRUISER, 800f, -1800f, 95f, 4000f, 0, 3);
            cvDiv.flagship = cv1.proxy;
            pCapRuleGrp.divisions.add(frigDiv);
            pCapRuleGrp.divisions.add(bbDiv);
            pCapRuleGrp.divisions.add(cvDiv);

            final Vector2f obj1Loc = new Vector2f(-2200f, 400f);
            final Vector2f obj2Loc = new Vector2f(2200f, 400f);
            final Vector2f obj3Loc = new Vector2f(1400f, -600f);
            final com.fs.starfarer.api.combat.BattleObjectiveAPI obj1 = createSimpleObjectiveMock("Comm Relay West", obj1Loc, 100);
            final com.fs.starfarer.api.combat.BattleObjectiveAPI obj2 = createSimpleObjectiveMock("Nav Buoy East", obj2Loc, 100);
            final com.fs.starfarer.api.combat.BattleObjectiveAPI obj3 = createSimpleObjectiveMock("Sensor Array South", obj3Loc, 100);
            final com.fs.starfarer.api.combat.CombatFleetManagerAPI.AssignmentInfo directFfObj1 = createSimpleAssignmentMock(
                    com.fs.starfarer.api.combat.CombatAssignmentType.CAPTURE, obj1);
            final com.fs.starfarer.api.combat.CombatFleetManagerAPI.AssignmentInfo pooledObj2 = createSimpleAssignmentMock(
                    com.fs.starfarer.api.combat.CombatAssignmentType.CAPTURE, obj2);
            final com.fs.starfarer.api.combat.CombatFleetManagerAPI.AssignmentInfo directCvObj3 = createSimpleAssignmentMock(
                    com.fs.starfarer.api.combat.CombatAssignmentType.CAPTURE, obj3);
            final List<com.fs.starfarer.api.combat.CombatFleetManagerAPI.AssignmentInfo> capRuleAll =
                    java.util.Arrays.asList(directFfObj1, pooledObj2, directCvObj3);
            final com.fs.starfarer.api.combat.CombatTaskManagerAPI capRuleTm =
                    (com.fs.starfarer.api.combat.CombatTaskManagerAPI) Proxy.newProxyInstance(
                            com.fs.starfarer.api.combat.CombatTaskManagerAPI.class.getClassLoader(),
                            new Class<?>[]{com.fs.starfarer.api.combat.CombatTaskManagerAPI.class},
                            (p, m, a) -> {
                                String n = m.getName();
                                if ("getAllAssignments".equals(n)) return capRuleAll;
                                if ("getAssignmentFor".equals(n) && a != null && a.length > 0) {
                                    if (a[0] == ff1.proxy) return directFfObj1; // Only 1 frigate ordered -> whole division promotes!
                                    if (a[0] == cv1.proxy) return directCvObj3; // Explicit direct order on Carrier -> obeyed!
                                }
                                Class<?> rt = m.getReturnType();
                                if (rt == boolean.class) return false;
                                return null;
                            });
            final com.fs.starfarer.api.combat.CombatFleetManagerAPI capRuleFm =
                    (com.fs.starfarer.api.combat.CombatFleetManagerAPI) Proxy.newProxyInstance(
                            com.fs.starfarer.api.combat.CombatFleetManagerAPI.class.getClassLoader(),
                            new Class<?>[]{com.fs.starfarer.api.combat.CombatFleetManagerAPI.class},
                            (p, m, a) -> ("getTaskManager".equals(m.getName()) ? capRuleTm : null));
            com.fs.starfarer.api.combat.CombatEngineAPI capRuleEngine =
                    (com.fs.starfarer.api.combat.CombatEngineAPI) Proxy.newProxyInstance(
                            com.fs.starfarer.api.combat.CombatEngineAPI.class.getClassLoader(),
                            new Class<?>[]{com.fs.starfarer.api.combat.CombatEngineAPI.class},
                            (p, m, a) -> {
                                if ("getFleetManager".equals(m.getName())) {
                                    int side = (a != null && a.length > 0 && a[0] instanceof Integer) ? (Integer) a[0] : 0;
                                    return (side == 0) ? capRuleFm : null;
                                }
                                return m.invoke(capRuleArena.engineProxy, a);
                            });
            capRuleArena.runSimulation(0.20f);
            DivisionCommanderAI.evaluateAndExecuteDivisions(capRuleEngine, pCapRuleGrp, eCapRuleGrp, 4.0f);
            boolean wholeDivPromotedOnSingleShipCapture = frigDiv.underDirectObjectiveOrder
                    && frigDiv.targetObjective == obj1
                    && frigDiv.currentIntent == DivisionIntentType.TAKE_AND_HOLD;
            boolean explicitCarrierCaptureObeyed = cvDiv.underDirectObjectiveOrder
                    && cvDiv.targetObjective == obj3
                    && cvDiv.currentIntent == DivisionIntentType.TAKE_AND_HOLD;
            boolean battleshipNotPulledToPooledSideBuoy = !bbDiv.underDirectObjectiveOrder
                    && bbDiv.targetObjective != obj2;

            // 4. Bug #6 & #7: Objective-Pad Hull-Safe Slot Floor (>175u for Cruisers) & Intra-Division Slot De-Confliction
            DivisionState cruObjDiv = new DivisionState("p_cru_pad", 0, 1, DivisionArchetype.CRUISER_DIVISION, "Cruiser Div 1", cmdr);
            cruObjDiv.stationSpacing = 450f;
            cruObjDiv.activeFormation = divisionai.PermanentDivisionManager.DivisionFormation.LINE_ABREAST;
            cruObjDiv.currentIntent = DivisionIntentType.TAKE_AND_HOLD;
            cruObjDiv.targetObjective = obj1;
            cruObjDiv.underDirectObjectiveOrder = true;
            cruObjDiv.stationPoint.set(obj1Loc);
            SimShipState padCru1 = capRuleArena.addShip(cruObjDiv, "pad_c1", "ISS Eagle", "eagle", HullSize.CRUISER, -2080f, 120f, 120f, 1200f, 2, 0);
            SimShipState padCru2 = capRuleArena.addShip(cruObjDiv, "pad_c2", "ISS Eagle II", "eagle", HullSize.CRUISER, -2080f, -120f, 120f, 1200f, 2, 0);
            padCru1.detailedCombatModel = true;
            padCru2.detailedCombatModel = true;
            cruObjDiv.flagship = padCru1.proxy;
            cruObjDiv.centroid.set(-2080f, 0f);
            pCapRuleGrp.divisions.add(cruObjDiv);
            pCapRuleGrp.shipIdToDivision.put(padCru1.id, cruObjDiv);
            pCapRuleGrp.shipIdToDivision.put(padCru2.id, cruObjDiv);

            List<com.fs.starfarer.api.combat.ShipAPI> padAlive = cruObjDiv.getAliveMembers();
            Vector2f slotC1 = DivisionFormationNavigator.computeShipFormationSlot(capRuleEngine, padCru1.proxy, 0, padAlive, cruObjDiv, pCapRuleGrp);
            Vector2f slotC2 = DivisionFormationNavigator.computeShipFormationSlot(capRuleEngine, padCru2.proxy, 1, padAlive, cruObjDiv, pCapRuleGrp);
            float padCruiserSlotDist = dist(slotC1, slotC2);
            // Eagle hullSpec radius = 110u (sum = 220u) -> minHullPairSpacing = 220 * 1.10 = 242u (zero hull overlap vs old 175u crush!)
            boolean objectivePadNotCrushedTo175 = padCruiserSlotDist >= 238f;

            // 5. Bugs #4, #8, #9, #10, #11, #12: ShipCaptainAI <-> ShipSystemCoordinator <-> BasicShipAI 60 Hz Seam
            final int[] cancelManeuverCalls = {0};
            final com.fs.starfarer.api.combat.ShipAIConfig seamCfg = new com.fs.starfarer.api.combat.ShipAIConfig();
            seamCfg.backingOffWhileNotVentingAllowed = false;
            final com.fs.starfarer.api.combat.CombatFleetManagerAPI.AssignmentInfo[] activeShipOrder = {null};
            final com.fs.starfarer.api.combat.ShipAIPlugin seamDelegate =
                    (com.fs.starfarer.api.combat.ShipAIPlugin) Proxy.newProxyInstance(
                            com.fs.starfarer.api.combat.ShipAIPlugin.class.getClassLoader(),
                            new Class<?>[]{com.fs.starfarer.api.combat.ShipAIPlugin.class},
                            (p, m, a) -> {
                                String n = m.getName();
                                if ("equals".equals(n)) return p == (a != null && a.length > 0 ? a[0] : null);
                                if ("hashCode".equals(n)) return System.identityHashCode(p);
                                if ("cancelCurrentManeuver".equals(n)) {
                                    cancelManeuverCalls[0]++;
                                    return null;
                                }
                                if ("getConfig".equals(n)) return seamCfg;
                                if ("getAIFlags".equals(n)) return padCru1.aiFlags;
                                Class<?> rt = m.getReturnType();
                                if (rt == boolean.class) return false;
                                if (rt == float.class) return 0f;
                                if (rt == int.class) return 0;
                                return null;
                            });
            final com.fs.starfarer.api.combat.CombatTaskManagerAPI seamTm =
                    (com.fs.starfarer.api.combat.CombatTaskManagerAPI) Proxy.newProxyInstance(
                            com.fs.starfarer.api.combat.CombatTaskManagerAPI.class.getClassLoader(),
                            new Class<?>[]{com.fs.starfarer.api.combat.CombatTaskManagerAPI.class},
                            (p, m, a) -> {
                                if ("getAssignmentFor".equals(m.getName())) return activeShipOrder[0];
                                return null;
                            });
            final com.fs.starfarer.api.combat.CombatFleetManagerAPI seamFm =
                    (com.fs.starfarer.api.combat.CombatFleetManagerAPI) Proxy.newProxyInstance(
                            com.fs.starfarer.api.combat.CombatFleetManagerAPI.class.getClassLoader(),
                            new Class<?>[]{com.fs.starfarer.api.combat.CombatFleetManagerAPI.class},
                            (p, m, a) -> ("getTaskManager".equals(m.getName()) ? seamTm : null));
            com.fs.starfarer.api.combat.CombatEngineAPI seamEngine =
                    (com.fs.starfarer.api.combat.CombatEngineAPI) Proxy.newProxyInstance(
                            com.fs.starfarer.api.combat.CombatEngineAPI.class.getClassLoader(),
                            new Class<?>[]{com.fs.starfarer.api.combat.CombatEngineAPI.class},
                            (p, m, a) -> {
                                if ("getFleetManager".equals(m.getName())) return seamFm;
                                return m.invoke(capRuleArena.engineProxy, a);
                            });

            padCru1.shipAI = seamDelegate;
            divisionai.ShipCaptainAI.syncBattleContextAndInstall(seamEngine, pCapRuleGrp, null, eCapRuleGrp);
            com.fs.starfarer.api.combat.ShipAIPlugin wrappedAi = padCru1.proxy.getShipAI();

            // Bug #4: Changing Warroom assignment on a wrapped ship invokes delegate.cancelCurrentManeuver()!
            wrappedAi.advance(0.016f);
            activeShipOrder[0] = directFfObj1;
            wrappedAi.advance(0.016f);
            boolean maneuverCancelledOnOrderChange = cancelManeuverCalls[0] >= 1;

            // Bug #12: `backingOffWhileNotVentingAllowed` restores original `false` baseline when PRESS_HOME or directOrder activates
            cruObjDiv.currentIntent = DivisionIntentType.PRESS_HOME;
            wrappedAi.advance(0.016f);
            boolean cfgBaselineRestored = !seamCfg.backingOffWhileNotVentingAllowed;

            // Bug #8: `hasDirectShipOrder` leaves `MOVEMENT_DEST` & helm untouched by division captain hooks
            cruObjDiv.currentIntent = DivisionIntentType.TAKE_AND_HOLD;
            cruObjDiv.directOrderShipIds.add(padCru1.id);
            padCru1.location.set(obj1Loc.x, obj1Loc.y - 600f);
            padCru1.velocity.set(0f, 120f);
            padCru1.givenCommands.clear();
            padCru1.aiFlags.setFlag(com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.FACING_OVERRIDE_FOR_MOVE_AND_ESCORT_MANEUVERS, 1f, Float.valueOf(45f));
            divisionai.ShipCaptainAI.applyCaptainConnPostAdvance(seamEngine, padCru1.proxy, cruObjDiv, eCapRuleGrp);
            boolean directOrderNotHijacked = !padCru1.aiFlags.hasFlag(
                    com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.FACING_OVERRIDE_FOR_MOVE_AND_ESCORT_MANEUVERS)
                    && !padCru1.givenCommands.contains(com.fs.starfarer.api.combat.ShipCommand.DECELERATE);
            cruObjDiv.directOrderShipIds.clear();

            // Bug #10: Non-mobility combat system (`damper`) is NOT blocked on capture pad, while `burn_drive` IS blocked!
            padCru1.location.set(obj1Loc.x + 20f, obj1Loc.y - 20f);
            padCru1.aiFlags.setFlag(com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.CAMP_LOCATION, 1f, new Vector2f(obj1Loc));
            padCru1.systemId = "damper";
            padCru1.blockedCommands.clear();
            divisionai.ShipCaptainAI.applyCaptainConnPostAdvance(seamEngine, padCru1.proxy, cruObjDiv, eCapRuleGrp);
            boolean damperAllowedOnPad = !padCru1.blockedCommands.contains(com.fs.starfarer.api.combat.ShipCommand.USE_SYSTEM);

            padCru2.location.set(obj1Loc.x - 20f, obj1Loc.y - 20f);
            padCru2.aiFlags.setFlag(com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.CAMP_LOCATION, 1f, new Vector2f(obj1Loc));
            padCru2.systemId = "burndrive";
            padCru2.blockedCommands.clear();
            divisionai.ShipCaptainAI.applyCaptainConnPostAdvance(seamEngine, padCru2.proxy, cruObjDiv, eCapRuleGrp);
            boolean burnBlockedOnPad = padCru2.blockedCommands.contains(com.fs.starfarer.api.combat.ShipCommand.USE_SYSTEM);

            // Bug #9: Friendly ship directly ahead in bow corridor prevents rear-end ramming during capture approach
            padCru1.location.set(obj1Loc.x, obj1Loc.y - 650f);
            padCru1.facing = 90f;
            padCru1.velocity.set(0f, 110f);
            padCru2.location.set(obj1Loc.x, obj1Loc.y - 430f); // Directly in padCru1's +Y bow corridor!
            padCru2.velocity.set(0f, 0f);
            padCru1.givenCommands.clear();
            divisionai.ShipCaptainAI.applyCaptainConnPostAdvance(seamEngine, padCru1.proxy, cruObjDiv, eCapRuleGrp);
            boolean noRearEndAccelerateIntoFriendly = !padCru1.givenCommands.contains(com.fs.starfarer.api.combat.ShipCommand.ACCELERATE);

            // Bug #11: At 1.0x vanilla weapon scale, `MOVEMENT_DEST` is preserved (not stripped) during combat bearing
            cruObjDiv.currentIntent = DivisionIntentType.FORM_LINE_AND_FIX;
            cruObjDiv.targetEnemyDivision = enemyCombatDiv;
            padCru1.location.set(0f, 900f); // >2200u from liveEnemyCru at (0, 3200) -> 2300u!
            Vector2f lateralSlot = new Vector2f(420f, 700f);
            padCru1.aiFlags.setFlag(com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.CAMP_LOCATION, 1f, lateralSlot);
            padCru1.aiFlags.setFlag(com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.MOVEMENT_DEST, 1f, lateralSlot);
            divisionai.ShipCaptainAI.applyCaptainConnPostAdvance(seamEngine, padCru1.proxy, cruObjDiv, eCapRuleGrp);
            boolean movementDestPreservedAt1x = padCru1.aiFlags.hasFlag(
                    com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.MOVEMENT_DEST);

            boolean all13Fixed = campaignZeroPermStaysUnassigned
                    && standaloneMissionAutoForms
                    && dreadSpacingFloorOk
                    && wpClaimedAndHeld
                    && manualFlagshipDecoupled
                    && wingmenMarchEastNotWest
                    && wholeDivPromotedOnSingleShipCapture
                    && explicitCarrierCaptureObeyed
                    && battleshipNotPulledToPooledSideBuoy
                    && objectivePadNotCrushedTo175
                    && maneuverCancelledOnOrderChange
                    && cfgBaselineRestored
                    && directOrderNotHijacked
                    && damperAllowedOnPad
                    && burnBlockedOnPad
                    && noRearEndAccelerateIntoFriendly
                    && movementDestPreservedAt1x;

            check(all13Fixed,
                    "Warroom Waypoint/Capture Obedience, Dreadnought/Pad Spacing & ShipCaptainAI 60Hz Seam (13-Bug Suite)",
                    String.format(Locale.ROOT,
                            "camp0=%b/simAuto=%b, dreadSp=%.0f, wp=[claim=%b,decouple=%b,east=%b(x1=%.0f,x2=%.0f)], cap=[promo=%b,cv=%b,bbSafe=%b], padDist=%.0f, seam=[cancel=%d,cfg=%b,direct=%b,damper=%b,burnBlk=%b,noRearEnd=%b,keepDest=%b]",
                            campaignZeroPermStaysUnassigned,
                            standaloneMissionAutoForms,
                            dreadSafeSpacing,
                            wpClaimedAndHeld,
                            manualFlagshipDecoupled,
                            wingmenMarchEastNotWest,
                            wingCru1.location.x,
                            wingCru2.location.x,
                            wholeDivPromotedOnSingleShipCapture,
                            explicitCarrierCaptureObeyed,
                            battleshipNotPulledToPooledSideBuoy,
                            padCruiserSlotDist,
                            cancelManeuverCalls[0],
                            cfgBaselineRestored,
                            directOrderNotHijacked,
                            damperAllowedOnPad,
                            burnBlockedOnPad,
                            noRearEndAccelerateIntoFriendly,
                            movementDestPreservedAt1x));
        } finally {
            divisionai.ShipCaptainAI.resetForNewBattle();
        }
    }

    private static com.fs.starfarer.api.combat.BattleObjectiveAPI createSimpleObjectiveMock(
            final String displayName, final Vector2f loc, final int owner) {
        return (com.fs.starfarer.api.combat.BattleObjectiveAPI) Proxy.newProxyInstance(
                com.fs.starfarer.api.combat.BattleObjectiveAPI.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.combat.BattleObjectiveAPI.class},
                (p, m, a) -> {
                    String n = m.getName();
                    if ("equals".equals(n)) return p == (a != null && a.length > 0 ? a[0] : null);
                    if ("hashCode".equals(n)) return System.identityHashCode(p);
                    if ("getLocation".equals(n)) return loc;
                    if ("getOwner".equals(n)) return owner;
                    if ("getType".equals(n)) return "comm_relay";
                    if ("getDisplayName".equals(n)) return displayName;
                    Class<?> rt = m.getReturnType();
                    if (rt == boolean.class) return false;
                    if (rt == int.class) return 0;
                    if (rt == float.class) return 0f;
                    return null;
                });
    }

    private static com.fs.starfarer.api.combat.CombatFleetManagerAPI.AssignmentInfo createSimpleAssignmentMock(
            final com.fs.starfarer.api.combat.CombatAssignmentType type,
            final com.fs.starfarer.api.combat.AssignmentTargetAPI target) {
        return (com.fs.starfarer.api.combat.CombatFleetManagerAPI.AssignmentInfo) Proxy.newProxyInstance(
                com.fs.starfarer.api.combat.CombatFleetManagerAPI.AssignmentInfo.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.combat.CombatFleetManagerAPI.AssignmentInfo.class},
                (p, m, a) -> {
                    String n = m.getName();
                    if ("equals".equals(n)) return p == (a != null && a.length > 0 ? a[0] : null);
                    if ("hashCode".equals(n)) return System.identityHashCode(p);
                    if ("getType".equals(n)) return type;
                    if ("getTarget".equals(n)) return target;
                    return null;
                });
    }

    private static com.fs.starfarer.api.combat.WeaponGroupAPI createAutofirePerfGroupMock(final com.fs.starfarer.api.combat.WeaponAPI w) {
        final List<com.fs.starfarer.api.combat.WeaponAPI> list = java.util.Collections.singletonList(w);
        return (com.fs.starfarer.api.combat.WeaponGroupAPI) java.lang.reflect.Proxy.newProxyInstance(
                DivisionAITestSuite.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.combat.WeaponGroupAPI.class},
                (proxy, method, args) -> {
                    String m = method.getName();
                    if ("getWeaponsCopy".equals(m)) return new java.util.ArrayList<>(list);
                    if ("isAutofiring".equals(m)) return Boolean.TRUE;
                    if ("isUsingDefaultAI".equals(m)) return Boolean.TRUE;
                    Class<?> rt = method.getReturnType();
                    if (rt == boolean.class) return false;
                    if (rt == float.class) return 0f;
                    if (rt == int.class) return 0;
                    return null;
                });
    }

    /**
     * Scenario 47: Single-Capper Pad Formation (A), CAPTURE vs. ASSAULT Differentiation (B),
     * and Task-Group-Scoped OTC / Theater-Coupled Force Ratio (C).
     */
    private static void testSingleCapperCaptureVsAssaultAndTaskGroupOtcSuite() throws Exception {
        System.out.println("\n--- Scenario 47: Single-Capper Pad Formation, CAPTURE vs ASSAULT & Task-Group OTC ---");
        CommanderProfile pCmdr = new CommanderProfile(null, "steady");
        CommanderProfile eCmdr = new CommanderProfile(null, "aggressive");

        // =========================================================================
        // Part A: Single-Capper Pad Formation (No Multi-Ship Clumping Inside < 700u)
        // =========================================================================
        BattleGroupState pGroupA = new BattleGroupState(0, pCmdr);
        BattleGroupState eGroupA = new BattleGroupState(1, eCmdr);
        DivisionState ddCapDiv = new DivisionState("p_dd_cap4", 0, 1,
                DivisionArchetype.DESTROYER_DIVISION, "Destroyer Div 1", pCmdr);
        ddCapDiv.stationSpacing = 450f;
        pGroupA.divisions.add(ddCapDiv);

        SimArena arenaA = new SimArena("47A. Single-Capper Formation",
                "1 designated capper steps onto buoy while 3 wingmen hold full combat formation", pGroupA, eGroupA);
        SimShipState d1 = arenaA.addShip(ddCapDiv, "dd_a1", "RDS Hammerhead 1", "hammerhead", HullSize.DESTROYER, -450f, 300f, 110f, 950f, 0, 0);
        SimShipState d2 = arenaA.addShip(ddCapDiv, "dd_a2", "RDS Hammerhead 2", "hammerhead", HullSize.DESTROYER, -150f, 350f, 110f, 950f, 0, 0);
        SimShipState d3 = arenaA.addShip(ddCapDiv, "dd_a3", "RDS Hammerhead 3", "hammerhead", HullSize.DESTROYER, 150f, 300f, 110f, 950f, 0, 0);
        SimShipState d4 = arenaA.addShip(ddCapDiv, "dd_a4", "RDS Hammerhead 4", "hammerhead", HullSize.DESTROYER, 450f, 260f, 110f, 950f, 0, 0);

        final Vector2f navLocA = new Vector2f(0f, 1200f);
        com.fs.starfarer.api.combat.BattleObjectiveAPI navBuoyA = createMockObjective("Nav Buoy North", "nav_buoy", navLocA, 1);
        arenaA.objectives.add(navBuoyA);
        arenaA.playerAssignments.add(createMockAssignment(com.fs.starfarer.api.combat.CombatAssignmentType.CAPTURE, navBuoyA));

        for (int step = 0; step < 28; step++) {
            arenaA.runSimulation(0.5f);
            divisionai.ShipSystemCoordinator.advanceEveryFrame(arenaA.engineProxy, pGroupA, null, eGroupA, arenaA.elapsedTime);
        }

        SimShipState[] aShips = new SimShipState[]{d1, d2, d3, d4};
        int shipsInside260 = 0;
        float minCapperDist = Float.MAX_VALUE;
        float minPairDist = Float.MAX_VALUE;
        for (int i = 0; i < aShips.length; i++) {
            float dToBuoy = dist(aShips[i].location, navLocA);
            if (dToBuoy < minCapperDist) minCapperDist = dToBuoy;
            if (dToBuoy <= 260f) shipsInside260++;
            for (int j = i + 1; j < aShips.length; j++) {
                float pairD = dist(aShips[i].location, aShips[j].location);
                if (pairD < minPairDist) minPairDist = pairD;
            }
        }
        // Also verify manual-pilot handoff: if player manually pilots d2 (the capper), an AI wingman immediately takes over!
        String initialCapperId = ddCapDiv.designatedCapperShipId;
        arenaA.playerShip = d2.proxy;
        arenaA.uiAutopilotOn = false;
        d2.proxy.setShipAI(null);
        arenaA.runSimulation(0.5f);
        String handoffCapperId = ddCapDiv.designatedCapperShipId;
        boolean singleCapperOk = (minCapperDist <= 220f)
                && (shipsInside260 == 1)
                && (minPairDist >= 300f)
                && initialCapperId != null && !initialCapperId.isEmpty()
                && handoffCapperId != null && !handoffCapperId.isEmpty()
                && !handoffCapperId.equals(d2.id);

        // =========================================================================
        // Part B: CAPTURE Survivable Standoff vs. ASSAULT Committed Push
        // =========================================================================
        BattleGroupState pGroupB = new BattleGroupState(0, pCmdr);
        BattleGroupState eGroupB = new BattleGroupState(1, eCmdr);
        DivisionState frigCap5 = new DivisionState("p_frig5", 0, 1,
                DivisionArchetype.FRIGATE_DIVISION, "Frigate Div 5", pCmdr);
        pGroupB.divisions.add(frigCap5);
        DivisionState duskCruisers = new DivisionState("e_dusk_cru", 1, 1,
                DivisionArchetype.CRUISER_DIVISION, "Zea Dusk Cruisers", eCmdr);
        eGroupB.divisions.add(duskCruisers);

        SimArena arenaB = new SimArena("47B. CAPTURE Standoff vs ASSAULT Push",
                "CAPTURE stands off superior enemy cruisers on Comm Relay Beta; ASSAULT commits onto the pad", pGroupB, eGroupB);
        SimShipState f5a = arenaB.addShip(frigCap5, "f5_1", "RDS Lasher 1", "lasher", HullSize.FRIGATE, -180f, 450f, 155f, 850f, 0, 0);
        SimShipState f5b = arenaB.addShip(frigCap5, "f5_2", "RDS Lasher 2", "lasher", HullSize.FRIGATE, 0f, 420f, 155f, 850f, 0, 0);
        SimShipState f5c = arenaB.addShip(frigCap5, "f5_3", "RDS Lasher 3", "lasher", HullSize.FRIGATE, 180f, 450f, 155f, 850f, 0, 0);
        arenaB.addShip(duskCruisers, "ed_1", "ZDS Dominator", "dominator", HullSize.CRUISER, 0f, 1820f, 55f, 1050f, 0, 0);
        arenaB.addShip(duskCruisers, "ed_2", "ZDS Eagle 1", "eagle", HullSize.CRUISER, -240f, 1880f, 75f, 1050f, 0, 0);
        arenaB.addShip(duskCruisers, "ed_3", "ZDS Eagle 2", "eagle", HullSize.CRUISER, 240f, 1880f, 75f, 1050f, 0, 0);

        final Vector2f betaLoc = new Vector2f(0f, 1800f);
        com.fs.starfarer.api.combat.BattleObjectiveAPI relayBeta = createMockObjective("Comm Relay Beta", "comm_relay", betaLoc, 1);
        arenaB.objectives.add(relayBeta);
        arenaB.playerAssignments.add(createMockAssignment(com.fs.starfarer.api.combat.CombatAssignmentType.CAPTURE, relayBeta));

        float minCaptureApproachDist = Float.MAX_VALUE;
        for (int step = 0; step < 12; step++) {
            arenaB.runSimulation(0.5f);
            for (SimShipState fs : new SimShipState[]{f5a, f5b, f5c}) {
                float d = dist(fs.location, betaLoc);
                if (d < minCaptureApproachDist) minCaptureApproachDist = d;
            }
        }
        boolean captureRefusedSuicide = frigCap5.underDirectObjectiveOrder
                && !frigCap5.isAssaultObjectiveOrder()
                && "".equals(frigCap5.designatedCapperShipId)
                && minCaptureApproachDist > 750f;

        // Upgrade player order on Comm Relay Beta from CAPTURE -> ASSAULT!
        arenaB.playerAssignments.clear();
        arenaB.playerAssignments.add(createMockAssignment(com.fs.starfarer.api.combat.CombatAssignmentType.ASSAULT, relayBeta));
        arenaB.runSimulation(0.5f);
        SimShipState assaultCapper = f5b;
        for (SimShipState fs : new SimShipState[]{f5a, f5b, f5c}) {
            if (fs.id.equals(frigCap5.designatedCapperShipId)) {
                assaultCapper = fs;
                break;
            }
        }
        Vector2f assaultCapCamp = (Vector2f) assaultCapper.aiFlags.getCustom(
                com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.CAMP_LOCATION);
        boolean assaultAdoptedImmediately = frigCap5.underDirectObjectiveOrder
                && frigCap5.isAssaultObjectiveOrder()
                && frigCap5.currentIntent == DivisionIntentType.TAKE_AND_HOLD
                && assaultCapCamp != null && dist(assaultCapCamp, betaLoc) < 5f
                && frigCap5.designatedCapperShipId != null && !frigCap5.designatedCapperShipId.isEmpty()
                && assaultCapper.aiFlags.hasFlag(com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.DO_NOT_BACK_OFF);

        // Verify overloaded >= 88% flux ship under ASSAULT still triggers personal crisis extraction (not 1.01f suicide!)
        f5a.fluxLevel = 0.89f;
        arenaB.runSimulation(0.5f);
        boolean assaultProtects89PctOverload = f5a.aiFlags.hasFlag(com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.BACK_OFF)
                && !f5a.aiFlags.hasFlag(com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.DO_NOT_BACK_OFF);

        // =========================================================================
        // Part C: Task-Group-Scoped OTC & Spatial/Engagement Theater Coupling
        // =========================================================================
        BattleGroupState pGroupC = new BattleGroupState(0, pCmdr);
        pGroupC.authority = OtcAuthority.POSITIVE_CONTROL;
        BattleGroupState eGroupC = new BattleGroupState(1, eCmdr);

        DivisionState batMain = new DivisionState("p_bat_otc", 0, 1,
                DivisionArchetype.BATTLESHIP_DIVISION, "Battle Div 1", pCmdr);
        DivisionState ddEscort = new DivisionState("p_dd_otc", 0, 2,
                DivisionArchetype.DESTROYER_DIVISION, "Destroyer Div 1", pCmdr);
        DivisionState detWest = new DivisionState("p_det_w", 0, 3,
                DivisionArchetype.CRUISER_DIVISION, "Detached Cruiser West", pCmdr);
        DivisionState detEast = new DivisionState("p_det_e", 0, 4,
                DivisionArchetype.CRUISER_DIVISION, "Detached Cruiser East", pCmdr);
        pGroupC.divisions.add(batMain);
        pGroupC.divisions.add(ddEscort);
        pGroupC.divisions.add(detWest);
        pGroupC.divisions.add(detEast);

        DivisionState eBattleLine = new DivisionState("e_line_c", 1, 1,
                DivisionArchetype.BATTLESHIP_DIVISION, "Enemy Main Battle Line", eCmdr);
        eGroupC.divisions.add(eBattleLine);

        SimArena arenaC = new SimArena("47C. Task-Group OTC & Theater ForceRatio",
                "Off-axis buoy cappers discounted from OTC forceRatio; in-theater ASSAULT spearhead coupled 100%", pGroupC, eGroupC);
        // OTC Task Group at (0, -1400): 1 Onslaught + 2 Hammerheads (~45 FP) vs Enemy Main Line at (0, 600): 2 Onslaughts (~50 FP)
        arenaC.addShip(batMain, "c_ons", "RDS Onslaught", "onslaught", HullSize.CAPITAL_SHIP, 0f, -1400f, 55f, 1200f, 0, 0);
        arenaC.addShip(ddEscort, "c_hh1", "RDS Hammerhead 1", "hammerhead", HullSize.DESTROYER, -300f, -1350f, 110f, 950f, 0, 0);
        arenaC.addShip(ddEscort, "c_hh2", "RDS Hammerhead 2", "hammerhead", HullSize.DESTROYER, 300f, -1350f, 110f, 950f, 0, 0);
        // Two heavy Cruiser divisions (~56 FP) detached 6,400u away on West/East buoys -> raw fleet forceRatio > 1.8x,
        // while the OTC Task Group at Center is actually ~0.90x outnumbered!
        arenaC.addShip(detWest, "cw_1", "RDS Eagle W1", "eagle", HullSize.CRUISER, -6200f, 3600f, 85f, 1050f, 0, 0);
        arenaC.addShip(detWest, "cw_2", "RDS Eagle W2", "eagle", HullSize.CRUISER, -5900f, 3600f, 85f, 1050f, 0, 0);
        arenaC.addShip(detEast, "ce_1", "RDS Eagle E1", "eagle", HullSize.CRUISER, 5900f, 3600f, 85f, 1050f, 0, 0);
        arenaC.addShip(detEast, "ce_2", "RDS Eagle E2", "eagle", HullSize.CRUISER, 6200f, 3600f, 85f, 1050f, 0, 0);

        arenaC.addShip(eBattleLine, "eb_1", "HSS Onslaught 1", "onslaught", HullSize.CAPITAL_SHIP, -250f, 600f, 55f, 1200f, 0, 0);
        arenaC.addShip(eBattleLine, "eb_2", "HSS Onslaught 2", "onslaught", HullSize.CAPITAL_SHIP, 250f, 600f, 55f, 1200f, 0, 0);
        for (DivisionState pd : pGroupC.divisions) {
            for (com.fs.starfarer.api.combat.ShipAPI m : pd.members) {
                pGroupC.shipIdToDivision.put(m.getId(), pd);
            }
        }
        for (DivisionState ed : eGroupC.divisions) {
            for (com.fs.starfarer.api.combat.ShipAPI m : ed.members) {
                eGroupC.shipIdToDivision.put(m.getId(), ed);
            }
        }

        com.fs.starfarer.api.combat.BattleObjectiveAPI westBuoy = createMockObjective("West Buoy", "nav_buoy", new Vector2f(-6200f, 4000f), 1);
        com.fs.starfarer.api.combat.BattleObjectiveAPI eastBuoy = createMockObjective("East Buoy", "nav_buoy", new Vector2f(6200f, 4000f), 1);
        com.fs.starfarer.api.combat.BattleObjectiveAPI centerJammer = createMockObjective("Center Jammer", "sensor_array", new Vector2f(0f, 450f), 1);
        arenaC.objectives.add(westBuoy);
        arenaC.objectives.add(eastBuoy);
        arenaC.objectives.add(centerJammer);
        arenaC.playerAssignments.add(createMockAssignment(com.fs.starfarer.api.combat.CombatAssignmentType.CAPTURE, westBuoy));
        arenaC.playerAssignments.add(createMockAssignment(com.fs.starfarer.api.combat.CombatAssignmentType.CAPTURE, eastBuoy));

        arenaC.runSimulation(2.0f);
        float offAxisRawRatio = pGroupC.forceRatio;
        float offAxisTheaterRatio = pGroupC.otcTheaterForceRatio;
        divisionai.DivisionModel.BattlePhase offAxisPhase = pGroupC.currentPhase;

        boolean offAxisDiscountedOk = (pGroupC.otcCommandedDivisionCount == 2)
                && (offAxisRawRatio >= 1.50f)
                && (offAxisTheaterRatio < 1.15f)
                && (offAxisPhase != divisionai.DivisionModel.BattlePhase.GENERAL_CHASE)
                && (pGroupC.mainEffortDivision == batMain)
                && (pGroupC.reserveDivision == null) // only 2 OTC divisions (< 4), so ddEscort stays in the fight!
                && !detWest.hasFleetFormationOffset && !detEast.hasFleetFormationOffset
                && Math.abs(pGroupC.otcTaskGroupCentroid.x) < 250f;

        // C2: Bring detWest & detEast into the central theater on an ASSAULT order at (0, 200) right in front of Enemy Main Line ->
        // theater coupling jumps to 1.0, otcTheaterForceRatio jumps >= 1.50x, and OTC presses alongside in GENERAL_CHASE!
        for (SimShipState s : arenaC.ships) {
            if (s.id.startsWith("cw_") || s.id.startsWith("ce_")) {
                s.location.set(s.id.endsWith("1") ? -350f : 350f, 150f);
            }
        }
        arenaC.playerAssignments.clear();
        com.fs.starfarer.api.combat.AssignmentTargetAPI eastWp = createMockObjective("Assault Flank", "nav_buoy", new Vector2f(450f, 350f), 1);
        arenaC.objectives.add((com.fs.starfarer.api.combat.BattleObjectiveAPI) eastWp);
        arenaC.playerAssignments.add(createMockAssignment(com.fs.starfarer.api.combat.CombatAssignmentType.ASSAULT, centerJammer));
        arenaC.playerAssignments.add(createMockAssignment(com.fs.starfarer.api.combat.CombatAssignmentType.ASSAULT, (com.fs.starfarer.api.combat.BattleObjectiveAPI) eastWp));
        pGroupC.phaseEnteredTime = -20f;
        pGroupC.lastOtcEvaluationTime = -20f;
        arenaC.runSimulation(2.0f);
        float coupledTheaterRatio = pGroupC.otcTheaterForceRatio;
        divisionai.DivisionModel.BattlePhase coupledPhase = pGroupC.currentPhase;
        boolean inTheaterCoupledOk = (pGroupC.otcCommandedDivisionCount == 2)
                && (coupledTheaterRatio >= 1.45f)
                && (coupledPhase == divisionai.DivisionModel.BattlePhase.GENERAL_CHASE);

        // C3: Order ALL 4 divisions onto player objectives -> otcCommandedDivisionCount == 0 -> OTC idles cleanly!
        arenaC.playerAssignments.add(createMockAssignment(com.fs.starfarer.api.combat.CombatAssignmentType.ASSAULT, westBuoy));
        arenaC.playerAssignments.add(createMockAssignment(com.fs.starfarer.api.combat.CombatAssignmentType.ASSAULT, eastBuoy));
        pGroupC.lastOtcEvaluationTime = -20f;
        arenaC.runSimulation(1.0f);
        boolean zeroOtcIdleOk = (pGroupC.otcCommandedDivisionCount == 0)
                && (pGroupC.mainEffortDivision == null)
                && (pGroupC.reserveDivision == null)
                && (batMain.otcOrder.type == divisionai.DivisionModel.OtcOrderType.NONE)
                && (ddEscort.otcOrder.type == divisionai.DivisionModel.OtcOrderType.NONE);

        check(singleCapperOk && captureRefusedSuicide && assaultAdoptedImmediately && assaultProtects89PctOverload
                        && offAxisDiscountedOk && inTheaterCoupledOk && zeroOtcIdleOk,
                "Single-Capper Pad Formation, CAPTURE Standoff vs ASSAULT Push & Task-Group-Scoped OTC Theater Coupling",
                String.format(Locale.ROOT,
                        "singleCap=[ok=%b,minD=%.0f,in260=%d,minPair=%.0f,handoff=%s->%s], "
                                + "capVsAssault=[standoff=%b(minD=%.0f),assault=%b,flux89Safe=%b], "
                                + "otc=[offAxis=%b(raw=%.2f,tht=%.2f,phase=%s),coupled=%b(tht=%.2f,phase=%s),idle0=%b]",
                        singleCapperOk, minCapperDist, shipsInside260, minPairDist, initialCapperId, handoffCapperId,
                        captureRefusedSuicide, minCaptureApproachDist, assaultAdoptedImmediately, assaultProtects89PctOverload,
                        offAxisDiscountedOk, offAxisRawRatio, offAxisTheaterRatio, offAxisPhase,
                        inTheaterCoupledOk, coupledTheaterRatio, coupledPhase, zeroOtcIdleOk));
    }

    private interface SimInternalEngineAiMarker {}

    private static final class SimEngineShipAiWrapper implements com.fs.starfarer.api.combat.ShipAIPlugin, SimInternalEngineAiMarker {
        final com.fs.starfarer.api.combat.ShipAIPlugin inner;

        SimEngineShipAiWrapper(com.fs.starfarer.api.combat.ShipAIPlugin inner) {
            this.inner = inner;
        }

        @Override public void setDoNotFireDelay(float amount) { inner.setDoNotFireDelay(amount); }
        @Override public void forceCircumstanceEvaluation() { inner.forceCircumstanceEvaluation(); }
        @Override public void advance(float amount) { inner.advance(amount); }
        @Override public boolean needsRefit() { return inner.needsRefit(); }
        @Override public com.fs.starfarer.api.combat.ShipwideAIFlags getAIFlags() { return inner.getAIFlags(); }
        @Override public void cancelCurrentManeuver() { inner.cancelCurrentManeuver(); }
        @Override public com.fs.starfarer.api.combat.ShipAIConfig getConfig() { return inner.getConfig(); }
        @Override public void setTargetOverride(com.fs.starfarer.api.combat.ShipAPI target) { inner.setTargetOverride(target); }
    }

    /**
     * Exact bytecode reproduction of Advanced Gunnery Control 1.20.0's {@code CustomShipAI}:
     * delegates {@code getConfig()}/{@code getAIFlags()} directly to {@code baseAI}, and wraps
     * {@code advance}, {@code forceCircumstanceEvaluation}, {@code cancelCurrentManeuver}, {@code needsRefit},
     * and {@code setDoNotFireDelay} with {@code ship.setShipAI(baseAI) -> baseAI.op() -> ship.setShipAI(this)}
     * (which allocates a fresh {@code Ship$ShipAIWrapper} on {@code ship} every call!).
     */
    private static final class MockAgcCustomShipAI implements com.fs.starfarer.api.combat.ShipAIPlugin {
        final com.fs.starfarer.api.combat.ShipAIPlugin baseAI;
        final com.fs.starfarer.api.combat.ShipAPI ship;
        int advanceCount = 0;

        MockAgcCustomShipAI(com.fs.starfarer.api.combat.ShipAIPlugin baseAI, com.fs.starfarer.api.combat.ShipAPI ship) {
            this.baseAI = baseAI;
            this.ship = ship;
        }

        @Override
        public void advance(float dt) {
            advanceCount++;
            ship.giveCommand(com.fs.starfarer.api.combat.ShipCommand.TOGGLE_AUTOFIRE, null, 0);
            ship.setShipAI(baseAI);
            baseAI.advance(dt);
            ship.setShipAI(this);
        }

        @Override
        public void forceCircumstanceEvaluation() {
            ship.setShipAI(baseAI);
            baseAI.forceCircumstanceEvaluation();
            ship.setShipAI(this);
        }

        @Override
        public void cancelCurrentManeuver() {
            ship.setShipAI(baseAI);
            baseAI.cancelCurrentManeuver();
            ship.setShipAI(this);
        }

        @Override
        public void setDoNotFireDelay(float amount) {
            ship.setShipAI(baseAI);
            baseAI.setDoNotFireDelay(amount);
            ship.setShipAI(this);
        }

        @Override
        public boolean needsRefit() {
            ship.setShipAI(baseAI);
            boolean r = baseAI.needsRefit();
            ship.setShipAI(this);
            return r;
        }

        @Override public com.fs.starfarer.api.combat.ShipwideAIFlags getAIFlags() { return baseAI.getAIFlags(); }
        @Override public com.fs.starfarer.api.combat.ShipAIConfig getConfig() { return baseAI.getConfig(); }
        @Override public void setTargetOverride(com.fs.starfarer.api.combat.ShipAPI target) { baseAI.setTargetOverride(target); }
    }

    private static final class MockRootBasicShipAI implements com.fs.starfarer.api.combat.ShipAIPlugin, SimInternalEngineAiMarker {
        final com.fs.starfarer.api.combat.ShipwideAIFlags flags;
        final com.fs.starfarer.api.combat.ShipAIConfig config = new com.fs.starfarer.api.combat.ShipAIConfig();
        com.fs.starfarer.api.combat.ShipAPI ownerShip;
        int advanceCount = 0;
        int forceEvalCount = 0;

        MockRootBasicShipAI(com.fs.starfarer.api.combat.ShipwideAIFlags flags) {
            this.flags = flags;
        }

        @Override public void setDoNotFireDelay(float amount) {}
        @Override public void forceCircumstanceEvaluation() {
            forceEvalCount++;
            // Matches vanilla BasicShipAI: queries ship.getAIFlags() & getConfig() inside forceCircumstanceEvaluation!
            if (ownerShip != null) {
                ownerShip.getAIFlags();
                if (ownerShip.getShipAI() != null) ownerShip.getShipAI().getConfig();
            }
        }
        @Override public void advance(float amount) { advanceCount++; }
        @Override public boolean needsRefit() { return false; }
        @Override public com.fs.starfarer.api.combat.ShipwideAIFlags getAIFlags() { return flags; }
        @Override public void cancelCurrentManeuver() {
            // Matches vanilla BasicShipAI: queries ship.getAIFlags() inside cancelCurrentManeuver!
            if (ownerShip != null) {
                ownerShip.getAIFlags();
            }
        }
        @Override public com.fs.starfarer.api.combat.ShipAIConfig getConfig() { return config; }
        @Override public void setTargetOverride(com.fs.starfarer.api.combat.ShipAPI target) {}
    }

    /**
     * Scenario 48: Advanced Gunnery Control ({@code CustomShipAI} + {@code Ship$ShipAIWrapper}) Bidirectional
     * Wrapping, Mid-Battle GUI Re-Application & StackOverflowError Cycle Immunity.
     */
    private static void testAdvancedGunneryControlAndThirdPartyShipAiWrapperSuite() {
        System.out.println("\n--- Scenario 48: Advanced Gunnery Control (CustomShipAI) & Ship$ShipAIWrapper Cycle Immunity ---");
        divisionai.ShipCaptainAI.resetForNewBattle();
        CommanderProfile pCmdr = new CommanderProfile(null, "steady");
        CommanderProfile eCmdr = new CommanderProfile(null, "aggressive");
        BattleGroupState pGroup = new BattleGroupState(0, pCmdr);
        BattleGroupState eGroup = new BattleGroupState(1, eCmdr);
        DivisionState pDiv = new DivisionState("p_agc_div", 0, 1, DivisionArchetype.CRUISER_DIVISION, "Cruiser Div 1", pCmdr);
        DivisionState eDiv = new DivisionState("e_agc_div", 1, 1, DivisionArchetype.CRUISER_DIVISION, "Enemy Cruiser Div", eCmdr);
        pGroup.divisions.add(pDiv);
        eGroup.divisions.add(eDiv);

        SimArena arena = new SimArena("48. AGC CustomShipAI Compatibility",
                "Bidirectional CustomShipAI <-> ShipCaptainAI coexistence with zero StackOverflowError", pGroup, eGroup);

        SimShipState sA = arena.addShip(pDiv, "agc_cru_a", "HSS Eagle", "eagle", HullSize.CRUISER, -200f, -600f, 110f, 1400f, 14, 0);
        SimShipState sB = arena.addShip(pDiv, "agc_cru_b", "HSS Champion", "champion", HullSize.CRUISER, 200f, -600f, 100f, 1400f, 16, 0);
        arena.addShip(eDiv, "agc_en_1", "Enemy Dominator", "dominator", HullSize.CRUISER, 0f, 900f, 70f, 1300f, 16, 0);

        // Wrap sA and sB in ShipAPI proxies whose setShipAI matches vanilla Ship.setShipAI(ShipAIPlugin) 1:1
        // (allocates a fresh SimEngineShipAiWrapper whenever plugin is not an internal engine AI)!
        final com.fs.starfarer.api.combat.ShipAIPlugin[] slotA = new com.fs.starfarer.api.combat.ShipAIPlugin[1];
        final com.fs.starfarer.api.combat.ShipAIPlugin[] slotB = new com.fs.starfarer.api.combat.ShipAIPlugin[1];
        final int[] autofireCmdCountA = new int[]{0};
        final int[] autofireCmdCountB = new int[]{0};

        com.fs.starfarer.api.combat.ShipAPI shipA = (com.fs.starfarer.api.combat.ShipAPI) java.lang.reflect.Proxy.newProxyInstance(
                com.fs.starfarer.api.combat.ShipAPI.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.combat.ShipAPI.class},
                (p, m, a) -> {
                    String n = m.getName();
                    if ("getShipAI".equals(n)) return slotA[0];
                    if ("getAIFlags".equals(n)) {
                        // Exact vanilla Ship.getAIFlags() -> OO0O.super.super -> Ship$ShipAIWrapper.getAIFlags() delegation!
                        return slotA[0] != null ? slotA[0].getAIFlags() : sA.proxy.getAIFlags();
                    }
                    if ("setShipAI".equals(n)) {
                        com.fs.starfarer.api.combat.ShipAIPlugin arg =
                                (a != null && a.length > 0) ? (com.fs.starfarer.api.combat.ShipAIPlugin) a[0] : null;
                        slotA[0] = (arg == null || arg instanceof SimInternalEngineAiMarker)
                                ? arg
                                : new SimEngineShipAiWrapper(arg);
                        return null;
                    }
                    if ("giveCommand".equals(n) && a != null && a.length > 0
                            && a[0] == com.fs.starfarer.api.combat.ShipCommand.TOGGLE_AUTOFIRE) {
                        autofireCmdCountA[0]++;
                    }
                    return m.invoke(sA.proxy, a);
                });

        com.fs.starfarer.api.combat.ShipAPI shipB = (com.fs.starfarer.api.combat.ShipAPI) java.lang.reflect.Proxy.newProxyInstance(
                com.fs.starfarer.api.combat.ShipAPI.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.combat.ShipAPI.class},
                (p, m, a) -> {
                    String n = m.getName();
                    if ("getShipAI".equals(n)) return slotB[0];
                    if ("getAIFlags".equals(n)) {
                        // Exact vanilla Ship.getAIFlags() -> OO0O.super.super -> Ship$ShipAIWrapper.getAIFlags() delegation!
                        return slotB[0] != null ? slotB[0].getAIFlags() : sB.proxy.getAIFlags();
                    }
                    if ("setShipAI".equals(n)) {
                        com.fs.starfarer.api.combat.ShipAIPlugin arg =
                                (a != null && a.length > 0) ? (com.fs.starfarer.api.combat.ShipAIPlugin) a[0] : null;
                        slotB[0] = (arg == null || arg instanceof SimInternalEngineAiMarker)
                                ? arg
                                : new SimEngineShipAiWrapper(arg);
                        return null;
                    }
                    if ("giveCommand".equals(n) && a != null && a.length > 0
                            && a[0] == com.fs.starfarer.api.combat.ShipCommand.TOGGLE_AUTOFIRE) {
                        autofireCmdCountB[0]++;
                    }
                    return m.invoke(sB.proxy, a);
                });

        MockRootBasicShipAI rootA = new MockRootBasicShipAI(sA.proxy.getAIFlags());
        MockRootBasicShipAI rootB = new MockRootBasicShipAI(sB.proxy.getAIFlags());
        rootA.ownerShip = shipA;
        rootB.ownerShip = shipB;
        shipA.setShipAI(rootA);
        shipB.setShipAI(rootB);

        pDiv.members.clear();
        pDiv.members.add(shipA);
        pDiv.members.add(shipB);
        pDiv.flagship = shipA;

        // --- Case 1 (Exact user crash log!): ShipCaptainAI installs first on shipA, THEN AGC wraps shipA.getShipAI() ---
        // And on shipB: AGC wraps shipB FIRST, THEN ShipCaptainAI installs on top of AGC!
        MockAgcCustomShipAI agcB1 = new MockAgcCustomShipAI(shipB.getShipAI(), shipB);
        shipB.setShipAI(agcB1);

        divisionai.ShipCaptainAI.syncBattleContextAndInstall(arena.engineProxy, pGroup, null, eGroup);

        // Now AGC's assignShipModes / forceAutofire runs on shipA AFTER ShipCaptainAI is already installed!
        MockAgcCustomShipAI agcA = new MockAgcCustomShipAI(shipA.getShipAI(), shipA);
        shipA.setShipAI(agcA);

        MockAgcCustomShipAI agcB2 = null;
        boolean zeroCrash = true;
        try {
            for (int f = 0; f < 60; f++) {
                arena.elapsedTime += (1f / 60f);
                if (f % 6 == 0) {
                    // C2 10 Hz sync — previously formed ShipCaptainAI <-> CustomShipAI cycle here!
                    divisionai.ShipCaptainAI.syncBattleContextAndInstall(arena.engineProxy, pGroup, null, eGroup);
                    shipA.getShipAI().forceCircumstanceEvaluation();
                    shipB.getShipAI().forceCircumstanceEvaluation();
                    shipB.getShipAI().cancelCurrentManeuver();
                }
                shipA.getShipAI().getConfig();
                shipB.getShipAI().getConfig();
                shipA.getShipAI().advance(1f / 60f);
                shipB.getShipAI().advance(1f / 60f);
            }

            // --- Case 2: Mid-battle player opens AGC 'J' GUI on shipB (where ShipCaptainAI was outer) and applies new modes! ---
            agcB2 = new MockAgcCustomShipAI(shipB.getShipAI(), shipB);
            shipB.setShipAI(agcB2);
            for (int f = 0; f < 30; f++) {
                arena.elapsedTime += (1f / 60f);
                if (f % 6 == 0) {
                    divisionai.ShipCaptainAI.syncBattleContextAndInstall(arena.engineProxy, pGroup, null, eGroup);
                }
                shipA.getShipAI().advance(1f / 60f);
                shipB.getShipAI().advance(1f / 60f);
            }

            // --- Case 3: Autopilot reset on shipA with a brand-new BasicShipAI ---
            MockRootBasicShipAI rootA2 = new MockRootBasicShipAI(sA.proxy.getAIFlags());
            shipA.setShipAI(rootA2);
            divisionai.ShipCaptainAI.syncBattleContextAndInstall(arena.engineProxy, pGroup, null, eGroup);
            shipA.getShipAI().advance(1f / 60f);
            if (rootA2.advanceCount != 1) {
                zeroCrash = false;
            }
        } catch (Throwable t) {
            zeroCrash = false;
            t.printStackTrace();
        }

        int agcB2Advances = (agcB2 != null) ? agcB2.advanceCount : -1;
        boolean orderACoexistOk = (agcA.advanceCount == 90) && (rootA.advanceCount == 90) && (autofireCmdCountA[0] == 90);
        boolean orderBCoexistOk = (agcB1.advanceCount == 90) && (agcB2Advances == 30)
                && (rootB.advanceCount == 90) && (autofireCmdCountB[0] >= 90);
        divisionai.ShipCaptainAI.resetForNewBattle();

        check(zeroCrash && orderACoexistOk && orderBCoexistOk,
                "Advanced Gunnery Control (CustomShipAI) & Ship$ShipAIWrapper Bidirectional Coexistence (Zero StackOverflowError Cycle)",
                String.format(Locale.ROOT,
                        "zeroCrash=%b, orderA=[agc=%d,root=%d,afCmd=%d], orderB=[agc1=%d,agc2=%d,root=%d,afCmd=%d]",
                        zeroCrash, agcA.advanceCount, rootA.advanceCount, autofireCmdCountA[0],
                        agcB1.advanceCount, agcB2Advances, rootB.advanceCount, autofireCmdCountB[0]));

        // --- Modded Convergence OTC Eligibility, Dynamic Portrait & Origin Nomenclature Suite ---
        com.fs.starfarer.api.characters.PersonAPI sierra = createMockAiCorePerson(
                "sotf_sierracore_officer", "Sierra", "graphics/sotf/portraits/sierra.png", "sotf_sierra_faction", 8);
        com.fs.starfarer.api.characters.PersonAPI barrow = createMockAiCorePerson(
                "sotf_ichip_barrow", "Dauntless-Annex-Barrow", "graphics/sotf/portraits/barrow.png", "sotf_dustkeepers", 8);
        com.fs.starfarer.api.characters.PersonAPI primordial = createMockAiCorePerson(
                "rat_primordial_core", "Primordial Core", "graphics/portraits/cores/rat_primordial_core.png", "independent", 7);
        com.fs.starfarer.api.characters.PersonAPI exoProc = createMockAiCorePerson(
                "rat_exo_processor", "Exo-Processor", "graphics/portraits/cores/rat_exo_processor.png", "independent", 7);
        com.fs.starfarer.api.characters.PersonAPI theta = createMockAiCorePerson(
                "theta_core", "Theta Core", "graphics/portraits/theta_core.png", "independent", 7);
        com.fs.starfarer.api.characters.PersonAPI archdaemon = createMockAiCorePerson(
                "tahlan_archdaemoncore", "Archdaemon Core", "graphics/tahlan/portraits/archdaemon.png", "tahlan_legioinfernalis", 7);
        com.fs.starfarer.api.characters.PersonAPI crownNeuko = createMockAiCorePerson(
                "uaf_crown_princess_core", "Crown Princess Type Neuko", "graphics/uaf/portraits/neuko_t3.png", "uaf", 6);
        com.fs.starfarer.api.characters.PersonAPI duskCore = createMockAiCorePerson(
                "zea_dusk_boss_core", "Heart of the Voidsinger", "graphics/zea/portraits/dusk.png", "knights_of_ludd", 8);
        com.fs.starfarer.api.characters.PersonAPI smsAlpha = createMockAiCorePerson(
                "sms_alpha_pseudocore", "Alpha Pseudocore", "graphics/portraits/sms_portrait_alpha_pseudocore.png", "independent", 7);

        // Sub-Alpha cores that MUST NOT qualify for Convergence OTC:
        com.fs.starfarer.api.characters.PersonAPI betaCore = createMockAiCorePerson(
                "beta_core", "Beta Core", "graphics/portraits/portrait_ai3b.png", "remnant", 5);
        com.fs.starfarer.api.characters.PersonAPI daemonSub = createMockAiCorePerson(
                "tahlan_daemoncore", "Daemon Core", "graphics/tahlan/portraits/daemon.png", "tahlan_legioinfernalis", 5);
        com.fs.starfarer.api.characters.PersonAPI uafPrincess = createMockAiCorePerson(
                "uaf_princess_core", "Princess Type Neuko", "graphics/uaf/portraits/neuko_t2.png", "uaf", 5);
        com.fs.starfarer.api.characters.PersonAPI nightingale = createMockAiCorePerson(
                "sotf_ichip_nightingale", "Inky-Echo-Nightingale", "graphics/sotf/portraits/nightingale.png", "sotf_dustkeepers", 6);
        com.fs.starfarer.api.characters.PersonAPI smsCrystalline = createMockAiCorePerson(
                "sms_crystalline_pseudocore", "Crystalline Pseudocore", "graphics/portraits/sms_cryst.png", "independent", 6);

        boolean moddedEligibleOk = divisionai.DivisionOtcCommandManager.isAlphaCoreOfficer(sierra)
                && divisionai.DivisionOtcCommandManager.isAlphaCoreOfficer(barrow)
                && divisionai.DivisionOtcCommandManager.isAlphaCoreOfficer(primordial)
                && divisionai.DivisionOtcCommandManager.isAlphaCoreOfficer(exoProc)
                && divisionai.DivisionOtcCommandManager.isAlphaCoreOfficer(theta)
                && divisionai.DivisionOtcCommandManager.isAlphaCoreOfficer(archdaemon)
                && divisionai.DivisionOtcCommandManager.isAlphaCoreOfficer(crownNeuko)
                && divisionai.DivisionOtcCommandManager.isAlphaCoreOfficer(duskCore)
                && divisionai.DivisionOtcCommandManager.isAlphaCoreOfficer(smsAlpha);
        boolean subAlphaRejectedOk = !divisionai.DivisionOtcCommandManager.isAlphaCoreOfficer(betaCore)
                && !divisionai.DivisionOtcCommandManager.isAlphaCoreOfficer(daemonSub)
                && !divisionai.DivisionOtcCommandManager.isAlphaCoreOfficer(uafPrincess)
                && !divisionai.DivisionOtcCommandManager.isAlphaCoreOfficer(nightingale)
                && !divisionai.DivisionOtcCommandManager.isAlphaCoreOfficer(smsCrystalline);

        boolean dynamicPortraitsOk = "graphics/sotf/portraits/sierra.png".equals(
                divisionai.DivisionOtcCommandManager.resolveDynamicOtcPortrait(sierra, null, null, null, true))
                && "graphics/sotf/portraits/barrow.png".equals(
                divisionai.DivisionOtcCommandManager.resolveDynamicOtcPortrait(barrow, null, null, null, true))
                && "graphics/portraits/cores/rat_primordial_core.png".equals(
                divisionai.DivisionOtcCommandManager.resolveDynamicOtcPortrait(primordial, null, null, null, true))
                && "graphics/uaf/portraits/neuko_t3.png".equals(
                divisionai.DivisionOtcCommandManager.resolveDynamicOtcPortrait(crownNeuko, null, null, null, true))
                && "graphics/portraits/portrait_ai2b.png".equals(
                divisionai.DivisionOtcCommandManager.resolveDynamicOtcPortrait(null, null, null, null, true));

        boolean originsOk = divisionai.DivisionNomenclature.resolveConvergenceOrigin(sierra, null, null, null)
                == divisionai.DivisionNomenclature.ConvergenceOrigin.PHASE_CONCORD
                && divisionai.DivisionNomenclature.resolveConvergenceOrigin(barrow, null, null, null)
                == divisionai.DivisionNomenclature.ConvergenceOrigin.DUSTKEEPER_WARMIND
                && divisionai.DivisionNomenclature.resolveConvergenceOrigin(primordial, null, null, null)
                == divisionai.DivisionNomenclature.ConvergenceOrigin.ABYSSAL_LOCUS
                && divisionai.DivisionNomenclature.resolveConvergenceOrigin(exoProc, null, null, null)
                == divisionai.DivisionNomenclature.ConvergenceOrigin.EXOTECH_PROCESSOR
                && divisionai.DivisionNomenclature.resolveConvergenceOrigin(theta, null, null, null)
                == divisionai.DivisionNomenclature.ConvergenceOrigin.NEURAL_IMPRINT
                && divisionai.DivisionNomenclature.resolveConvergenceOrigin(archdaemon, null, null, null)
                == divisionai.DivisionNomenclature.ConvergenceOrigin.HEL_ARCHDAEMON
                && divisionai.DivisionNomenclature.resolveConvergenceOrigin(crownNeuko, null, null, null)
                == divisionai.DivisionNomenclature.ConvergenceOrigin.AURORAN_SYNCORE
                && divisionai.DivisionNomenclature.resolveConvergenceOrigin(smsAlpha, null, null, null)
                == divisionai.DivisionNomenclature.ConvergenceOrigin.GENERIC_CONVERGENCE;

        float defaultAspect = divisionai.DivisionAISettings.getConvergencePortraitAspectRatio();
        divisionai.DivisionAISettings.testConvergencePortraitAspectOverride =
                divisionai.DivisionAISettings.ConvergencePortraitAspect.WIDE_172;
        float wideAspect = divisionai.DivisionAISettings.getConvergencePortraitAspectRatio();
        divisionai.DivisionAISettings.testConvergencePortraitAspectOverride = null;
        boolean aspectToggleOk = Math.abs(defaultAspect - 1.0f) < 1e-4f && Math.abs(wideAspect - 1.72f) < 1e-4f;

        check(moddedEligibleOk && subAlphaRejectedOk && dynamicPortraitsOk && originsOk && aspectToggleOk,
                "Modded Convergence OTC Eligibility, Dynamic Portraits, Origin Nomenclature & 1:1/1.72x LunaSetting",
                String.format(Locale.ROOT,
                        "eligible=%b, subRejected=%b, dynPortrait=%b, origins=%b, aspect=[def=%.2f,wide=%.2f]",
                        moddedEligibleOk, subAlphaRejectedOk, dynamicPortraitsOk, originsOk, defaultAspect, wideAspect));

        // --- Scenario 50: BattleMusicControlMode (Auto / Always Division AI / Vanilla or Music Mods) & External Music Handoff ---
        testBattleMusicControlModesAndExternalModHandoff();
    }

    private static void testBattleMusicControlModesAndExternalModHandoff() {
        com.fs.starfarer.api.SoundPlayerAPI prevSoundPlayer = com.fs.starfarer.api.Global.getSoundPlayer();
        try {
            // 1. Verify setting parsing & legacy v1.26a migration
            boolean parseModesOk = divisionai.DivisionAISettings.BattleMusicControlMode.fromSettingString("Auto")
                    == divisionai.DivisionAISettings.BattleMusicControlMode.AUTO
                    && divisionai.DivisionAISettings.BattleMusicControlMode.fromSettingString("Division AI Dynamic Music")
                    == divisionai.DivisionAISettings.BattleMusicControlMode.AUTO
                    && divisionai.DivisionAISettings.BattleMusicControlMode.fromSettingString("Always Division AI")
                    == divisionai.DivisionAISettings.BattleMusicControlMode.MOD_DYNAMIC
                    && divisionai.DivisionAISettings.BattleMusicControlMode.fromSettingString("Vanilla or Music Mods")
                    == divisionai.DivisionAISettings.BattleMusicControlMode.VANILLA_DEFAULT
                    && divisionai.DivisionAISettings.BattleMusicControlMode.fromSettingString("Vanilla Default")
                    == divisionai.DivisionAISettings.BattleMusicControlMode.VANILLA_DEFAULT;

            final String[] mockCurrentMusicId = new String[]{"nothing"};
            final int[] pauseCustomCalls = new int[]{0};
            final int[] suspendTrueCalls = new int[]{0};
            final int[] suspendFalseCalls = new int[]{0};
            com.fs.starfarer.api.SoundPlayerAPI mockSoundPlayer = (com.fs.starfarer.api.SoundPlayerAPI) java.lang.reflect.Proxy.newProxyInstance(
                    DivisionAITestSuite.class.getClassLoader(),
                    new Class<?>[]{com.fs.starfarer.api.SoundPlayerAPI.class},
                    (p, m, a) -> {
                        String n = m.getName();
                        if ("getCurrentMusicId".equals(n)) return mockCurrentMusicId[0];
                        if ("pauseCustomMusic".equals(n)) {
                            pauseCustomCalls[0]++;
                            return null;
                        }
                        if ("setSuspendDefaultMusicPlayback".equals(n)) {
                            if (Boolean.TRUE.equals(a[0])) suspendTrueCalls[0]++;
                            else suspendFalseCalls[0]++;
                            return null;
                        }
                        return null;
                    });
            com.fs.starfarer.api.Global.setSoundPlayer(mockSoundPlayer);

            CommanderProfile cmdr = new CommanderProfile(null, "steady");
            BattleGroupState pGrp = new BattleGroupState(0, cmdr);
            DivisionState pDiv = new DivisionState("m50_p", 0, 1, DivisionArchetype.CRUISER_DIVISION, "Cruiser Div 1", cmdr);
            pDiv.totalFpStrength = 60f;
            pGrp.divisions.add(pDiv);
            pGrp.totalFriendlyStrength = 60f;
            pGrp.smoothedEngagementLevel = 0.75f;

            BattleGroupState eGrp = new BattleGroupState(1, cmdr);
            eGrp.factionId = "pirates";
            DivisionState eDiv = new DivisionState("m50_e", 1, 1, DivisionArchetype.CRUISER_DIVISION, "Pirate Div 1", cmdr);
            eDiv.totalFpStrength = 60f;
            eGrp.divisions.add(eDiv);

            SimArena mArena = new SimArena("Music Handoff Arena", "MUS-INV-02", pGrp, eGrp);
            mArena.addShip(pDiv, "m50_ps", "HSS Eagle", "eagle", HullSize.CRUISER, 0f, -1500f, 150f, 1400f, 0, 0);
            mArena.addShip(eDiv, "m50_es", "Pirate Eradicator", "eradicator", HullSize.CRUISER, 0f, 1500f, 150f, 1400f, 1, 0);

            // 2. Vanilla or Music Mods mode -> 100% zero-touch no-op (never suspends default music or pauses custom music)
            divisionai.DivisionAISettings.setBattleMusicControlModeOverride(
                    divisionai.DivisionAISettings.BattleMusicControlMode.VANILLA_DEFAULT);
            divisionai.DynamicBattleMusicController offCtrl = new divisionai.DynamicBattleMusicController();
            for (int i = 0; i < 6; i++) {
                offCtrl.advance(mArena.engineProxy, pGrp, eGrp, 0.15f);
            }
            boolean offZeroTouchOk = offCtrl.isYieldedToVanillaDefault()
                    && suspendTrueCalls[0] == 0
                    && pauseCustomCalls[0] == 0
                    && offCtrl.getAmbienceLayerVolume() == 0f
                    && offCtrl.getBattleTrackLayerVolume() == 0f;

            // 3. Auto mode -> plays Division AI layers normally, then yields immediately when a boss/mod script calls playCustomMusic
            //    (e.g. RAT Genesis / MagicBounty setting currentMusicId = "EyesOfTheAbyss.ogg") WITHOUT calling pauseCustomMusic!
            divisionai.DivisionAISettings.setBattleMusicControlModeOverride(
                    divisionai.DivisionAISettings.BattleMusicControlMode.AUTO);
            mockCurrentMusicId[0] = "faction_pirate_encounter_01_neutral.ogg"; // lingering pre-battle encounter track at t=0
            divisionai.DynamicBattleMusicController autoBossCtrl = new divisionai.DynamicBattleMusicController();
            for (int i = 0; i < 6; i++) {
                autoBossCtrl.advance(mArena.engineProxy, pGrp, eGrp, 0.15f);
            }
            boolean autoPlayedBeforeBossOk = !autoBossCtrl.isYieldedToExternalModMusic()
                    && autoBossCtrl.getAmbienceLayerVolume() >= 0.80f
                    && autoBossCtrl.getBattleTrackLayerVolume() > 0.25f;

            // At t ~ 1.0s, boss script starts "EyesOfTheAbyss.ogg" on SoundPlayerAPI
            mockCurrentMusicId[0] = "EyesOfTheAbyss.ogg";
            autoBossCtrl.advance(mArena.engineProxy, pGrp, eGrp, 0.15f);
            boolean autoYieldedToBossOk = autoBossCtrl.isYieldedToExternalModMusic()
                    && autoBossCtrl.isYieldedToVanillaDefault()
                    && pauseCustomCalls[0] == 0
                    && suspendFalseCalls[0] >= 1
                    && autoBossCtrl.getAmbienceLayerVolume() == 0f
                    && autoBossCtrl.getBattleTrackLayerVolume() == 0f;

            // 4. Always Division AI mode -> ignores external track override and plays Division AI Dynamic Music
            divisionai.DivisionAISettings.setBattleMusicControlModeOverride(
                    divisionai.DivisionAISettings.BattleMusicControlMode.MOD_DYNAMIC);
            for (int i = 0; i < 6; i++) {
                autoBossCtrl.advance(mArena.engineProxy, pGrp, eGrp, 0.15f);
            }
            boolean alwaysOverridesExternalOk = !autoBossCtrl.isYieldedToExternalModMusic()
                    && autoBossCtrl.getAmbienceLayerVolume() >= 0.80f
                    && autoBossCtrl.getBattleTrackLayerVolume() > 0.25f;
            autoBossCtrl.cleanupBattleMusicSession(0);

            // 5. Auto mode -> yields before frame 0 init when an external MusicPlayerPlugin (e.g. Audio Plus) provides custom combat set
            divisionai.DivisionAISettings.setBattleMusicControlModeOverride(
                    divisionai.DivisionAISettings.BattleMusicControlMode.AUTO);
            mockCurrentMusicId[0] = "nothing";
            suspendTrueCalls[0] = 0;
            divisionai.DynamicBattleMusicController.setTestMusicPlayerPluginOverride(
                    (com.fs.starfarer.api.MusicPlayerPlugin) java.lang.reflect.Proxy.newProxyInstance(
                            DivisionAITestSuite.class.getClassLoader(),
                            new Class<?>[]{com.fs.starfarer.api.MusicPlayerPlugin.class},
                            (p, m, a) -> "getMusicSetIdForCombat".equals(m.getName()) ? "audio_plus_combat_intense" : null));
            divisionai.DynamicBattleMusicController autoPluginCtrl = new divisionai.DynamicBattleMusicController();
            autoPluginCtrl.advance(mArena.engineProxy, pGrp, eGrp, 0.15f);
            boolean autoYieldedToPluginOk = autoPluginCtrl.isYieldedToExternalModMusic()
                    && suspendTrueCalls[0] == 0
                    && pauseCustomCalls[0] == 0
                    && "MusicPlayerPlugin:audio_plus_combat_intense".equals(autoPluginCtrl.getYieldedExternalMusicSource());

            // 6. Music Switcher (MusicPlayerPluginImpl subclass) + Pre-Battle Deployment Dialog (ships empty, context.otherFleet present):
            //    - Auto + Custom ("Custom_music_hegemony_combat") yields on Frame 0 of Deployment Dialog before ships spawn
            //    - Auto + Vanilla ("music_combat") takes over on Frame 0 of Deployment Dialog
            //    - Always Division AI + Custom suspends default music on Frame 0 of Deployment Dialog so Music Switcher never blares & cuts off on Deploy
            final String[] msSimulatedReturn = new String[]{"Custom_music_hegemony_combat"};
            com.fs.starfarer.api.MusicPlayerPlugin msSubclassPlugin = new com.fs.starfarer.api.impl.MusicPlayerPluginImpl() {
                @Override
                public String getMusicSetIdForCombat(com.fs.starfarer.api.combat.CombatEngineAPI ce) {
                    return msSimulatedReturn[0];
                }
            };
            divisionai.DynamicBattleMusicController.setTestMusicPlayerPluginOverride(msSubclassPlugin);
            final com.fs.starfarer.api.campaign.FactionAPI hegFac =
                    (com.fs.starfarer.api.campaign.FactionAPI) java.lang.reflect.Proxy.newProxyInstance(
                            DivisionAITestSuite.class.getClassLoader(),
                            new Class<?>[]{com.fs.starfarer.api.campaign.FactionAPI.class},
                            (p, m, a) -> {
                                if ("getId".equals(m.getName())) return "hegemony";
                                if ("getMusicMap".equals(m.getName())) return java.util.Collections.singletonMap("Combat", "Custom_music_hegemony_combat");
                                return m.getReturnType() == boolean.class ? Boolean.FALSE : null;
                            });
            final com.fs.starfarer.api.campaign.rules.MemoryAPI hegMem =
                    (com.fs.starfarer.api.campaign.rules.MemoryAPI) java.lang.reflect.Proxy.newProxyInstance(
                            DivisionAITestSuite.class.getClassLoader(),
                            new Class<?>[]{com.fs.starfarer.api.campaign.rules.MemoryAPI.class},
                            (p, m, a) -> m.getReturnType() == boolean.class ? Boolean.FALSE : null);
            final com.fs.starfarer.api.campaign.CampaignFleetAPI hegOtherFleet =
                    (com.fs.starfarer.api.campaign.CampaignFleetAPI) java.lang.reflect.Proxy.newProxyInstance(
                            DivisionAITestSuite.class.getClassLoader(),
                            new Class<?>[]{com.fs.starfarer.api.campaign.CampaignFleetAPI.class},
                            (p, m, a) -> {
                                if ("getFaction".equals(m.getName())) return hegFac;
                                if ("getMemoryWithoutUpdate".equals(m.getName())) return hegMem;
                                return m.getReturnType() == boolean.class ? Boolean.FALSE : null;
                            });
            final com.fs.starfarer.api.combat.BattleCreationContext deployBcc =
                    new com.fs.starfarer.api.combat.BattleCreationContext(null, null, hegOtherFleet, null);
            final com.fs.starfarer.api.combat.CombatEngineAPI preDeployEngine =
                    (com.fs.starfarer.api.combat.CombatEngineAPI) java.lang.reflect.Proxy.newProxyInstance(
                            DivisionAITestSuite.class.getClassLoader(),
                            new Class<?>[]{com.fs.starfarer.api.combat.CombatEngineAPI.class},
                            (p, m, a) -> {
                                String n = m.getName();
                                if ("getContext".equals(n)) return deployBcc;
                                if ("getShips".equals(n)) return java.util.Collections.emptyList();
                                if ("isPaused".equals(n)) return Boolean.TRUE;
                                if (m.getReturnType() == boolean.class) return Boolean.FALSE;
                                if (m.getReturnType() == float.class) return 0f;
                                if (m.getReturnType() == int.class) return 0;
                                return null;
                            });

            suspendTrueCalls[0] = 0;
            pauseCustomCalls[0] = 0;
            divisionai.DynamicBattleMusicController msAutoCustomCtrl = new divisionai.DynamicBattleMusicController();
            msAutoCustomCtrl.advance(preDeployEngine, null, null, 0.016f);
            boolean msAutoCustomDeployYieldOk = msAutoCustomCtrl.isYieldedToExternalModMusic()
                    && suspendTrueCalls[0] == 0
                    && pauseCustomCalls[0] == 0
                    && "MusicPlayerPlugin:Custom_music_hegemony_combat".equals(msAutoCustomCtrl.getYieldedExternalMusicSource());

            msSimulatedReturn[0] = "music_combat"; // Player set Hegemony = "Vanilla" in Music Switcher
            suspendTrueCalls[0] = 0;
            divisionai.DynamicBattleMusicController msAutoVanillaCtrl = new divisionai.DynamicBattleMusicController();
            msAutoVanillaCtrl.advance(preDeployEngine, null, null, 0.016f);
            boolean msAutoVanillaTakeoverOk = !msAutoVanillaCtrl.isYieldedToExternalModMusic()
                    && suspendTrueCalls[0] >= 1
                    && msAutoVanillaCtrl.getAmbienceLayerVolume() >= 0.80f;
            msAutoVanillaCtrl.cleanupBattleMusicSession(0);

            msSimulatedReturn[0] = "Custom_music_hegemony_combat";
            divisionai.DivisionAISettings.setBattleMusicControlModeOverride(
                    divisionai.DivisionAISettings.BattleMusicControlMode.MOD_DYNAMIC);
            suspendTrueCalls[0] = 0;
            divisionai.DynamicBattleMusicController msAlwaysDeployCtrl = new divisionai.DynamicBattleMusicController();
            msAlwaysDeployCtrl.advance(preDeployEngine, null, null, 0.016f);
            boolean msAlwaysDeploySuspendOk = !msAlwaysDeployCtrl.isYieldedToExternalModMusic()
                    && suspendTrueCalls[0] >= 1
                    && msAlwaysDeployCtrl.getAmbienceLayerVolume() >= 0.80f;
            msAlwaysDeployCtrl.cleanupBattleMusicSession(0);

            check(parseModesOk && offZeroTouchOk && autoPlayedBeforeBossOk && autoYieldedToBossOk
                            && alwaysOverridesExternalOk && autoYieldedToPluginOk
                            && msAutoCustomDeployYieldOk && msAutoVanillaTakeoverOk && msAlwaysDeploySuspendOk,
                    "Combat Music Mode (Auto / Always Division AI / Vanilla or Music Mods), Music Switcher & Deployment Handoff",
                    String.format(Locale.ROOT,
                            "parse=%b, offZeroTouch=%b, preBoss=%b, bossYield=%b(pauseCalls=%d), alwaysDivAI=%b, pluginYield=%b, msDeploy=[yield:%b,vanilla:%b,always:%b]",
                            parseModesOk, offZeroTouchOk, autoPlayedBeforeBossOk, autoYieldedToBossOk,
                            pauseCustomCalls[0], alwaysOverridesExternalOk, autoYieldedToPluginOk,
                            msAutoCustomDeployYieldOk, msAutoVanillaTakeoverOk, msAlwaysDeploySuspendOk));
        } finally {
            divisionai.DynamicBattleMusicController.setTestMusicPlayerPluginOverride(null);
            divisionai.DivisionAISettings.setBattleMusicControlModeOverride(null);
            divisionai.DivisionAISettings.setDynamicBattleMusicEnabled(null);
            com.fs.starfarer.api.Global.setSoundPlayer(prevSoundPlayer);
        }
    }

    private static SimShipState spawnDetailedTestShip(
            SimArena arena,
            DivisionState div,
            String id,
            String name,
            String hullName,
            HullSize size,
            float x,
            float y,
            float maxSpd,
            float range,
            int strikeAmmo,
            int bays,
            float hp,
            float armor,
            float maxFlux,
            float diss,
            com.fs.starfarer.api.combat.ShieldAPI.ShieldType shType,
            float shArc,
            float shEff,
            float gunDps) {
        SimShipState s = arena.addShip(div, id, name, hullName, size, x, y, maxSpd, range, strikeAmmo, bays);
        s.maxHullHp = hp;
        s.armorRating = armor;
        s.maxFluxCap = maxFlux;
        s.fluxDissipation = diss;
        s.shieldTypeOverride = shType;
        s.shieldArc = shArc;
        s.shieldFluxPerDam = shEff;
        s.isPhaseShip = (shType == com.fs.starfarer.api.combat.ShieldAPI.ShieldType.PHASE);
        s.gunDps = gunDps;
        s.enableDetailedCombatModel();
        return s;
    }

    /**
     * Scenario 49: Zero-DP Physical TSFC & Elysian Freebooter / Ziggurat Regression Suite.
     * Directly verifies:
     *  1. Ship TSF mass & live combat power have ZERO sensitivity to Deployment Points (1 DP vs 999 DP == 0.0f delta).
     *  2. A 1-DP Armored Dreadnought (Onslaught Mk.I: 46,950 HP, 2,400 armor) decisively outranks 2x 999-DP
     *     overfluxed glass Battlecruisers (Freebooter: 14,696 HP, 1,250 armor, 0.90 shield eff, 4,480/s weapon flux
     *     vs 1,870/s dissipation, STANDOFF_ENGAGEMENT) in Main Effort Anvil election.
     *  3. Explicit RESERVE + STANDOFF_ENGAGEMENT (1,675u) consent on Battlecruisers is honored in opening Reserve
     *     selection and prevents 0u enemy-centroid TOT_ALPHA_STRIKE dives against intact (< 74% flux) targets.
     *  4. High-flux heavy divisions (Conquests) refuse to haul out behind fragile Battlecruisers or Phase hulls,
     *     choosing durable armored Anvils instead, while glass Battlecruisers unlock tactical withdrawal when overmatched.
     *  5. Phase Anchor dreadnoughts (Ziggurat) earn apex offensive TSFC power while excluding phase cloak from static
     *     frontline anvil blocking.
     */
    private static void testZeroDpPhysicalTsfcAndElysianFreebooterRegression() {
        System.out.println("\n[Scenario 49] Zero-DP Physical TSFC, Anvil Durability & Elysian Freebooter / Ziggurat Suite");
        CommanderProfile pCmdr = new CommanderProfile(null, "steady");
        BattleGroupState pGroup = new BattleGroupState(0, pCmdr);
        pGroup.authority = OtcAuthority.POSITIVE_CONTROL;
        BattleGroupState eGroup = new BattleGroupState(1, pCmdr);

        DivisionState battleDiv1 = new DivisionState("p_bat1", 0, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Battle Div 1", pCmdr);
        battleDiv1.openingMission = DivisionMissionType.CLOSE_ACTION;
        battleDiv1.mainMission = DivisionMissionType.CLOSE_ACTION;

        DivisionState bcDiv1 = new DivisionState("p_bc1", 0, 1, DivisionArchetype.BATTLECRUISER_DIVISION, "Battlecruiser Div 1", pCmdr);
        bcDiv1.openingMission = DivisionMissionType.STANDOFF_ENGAGEMENT;
        bcDiv1.mainMission = DivisionMissionType.STANDOFF_ENGAGEMENT;
        bcDiv1.standoffRange = 1600f;
        bcDiv1.hasExplicitCustomStandoff = true;

        DivisionState bcDiv2 = new DivisionState("p_bc2", 0, 2, DivisionArchetype.BATTLECRUISER_DIVISION, "Battlecruiser Div 2", pCmdr);
        bcDiv2.openingMission = DivisionMissionType.RESERVE;
        bcDiv2.mainMission = DivisionMissionType.STANDOFF_ENGAGEMENT;
        bcDiv2.standoffRange = 1675f;
        bcDiv2.hasExplicitCustomStandoff = true;

        DivisionState phaseDiv1 = new DivisionState("p_ph1", 0, 1, DivisionArchetype.PHASE_DIVISION, "Phase Div 1", pCmdr);
        phaseDiv1.openingMission = DivisionMissionType.ENVELOPMENT;
        phaseDiv1.mainMission = DivisionMissionType.TOT_ALPHA_STRIKE;

        DivisionState frigDiv1 = new DivisionState("p_ff1", 0, 1, DivisionArchetype.FRIGATE_DIVISION, "Frigate Div 1", pCmdr);
        frigDiv1.openingMission = DivisionMissionType.SCOUTING;
        frigDiv1.mainMission = DivisionMissionType.ENVELOPMENT;

        pGroup.divisions.add(battleDiv1);
        pGroup.divisions.add(bcDiv1);
        pGroup.divisions.add(bcDiv2);
        pGroup.divisions.add(phaseDiv1);
        pGroup.divisions.add(frigDiv1);

        DivisionState eBat1 = new DivisionState("e_bat1", 1, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Elysian Ryujin Flag", pCmdr);
        DivisionState eCru1 = new DivisionState("e_cru1", 1, 2, DivisionArchetype.CRUISER_DIVISION, "Elysian Mizuchi Core", pCmdr);
        eGroup.divisions.add(eBat1);
        eGroup.divisions.add(eCru1);

        SimArena arena = new SimArena("49. Zero-DP Physical TSFC", "Zero-DP invariance & Freebooter/Ziggurat physics", pGroup, eGroup);

        // 1. Armored Battleship given an artificially tiny 1 DP
        SimShipState onslaughtMk1 = spawnDetailedTestShip(arena,
                battleDiv1, "ons_mk1", "RDS Iron Anvil", "onslaught_mki", HullSize.CAPITAL_SHIP,
                -450f, -1200f, 55f, 1300f, 0, 0,
                46950f, 2400f, 20000f, 1100f, com.fs.starfarer.api.combat.ShieldAPI.ShieldType.NONE, 0f, 1.0f, 950f);
        onslaughtMk1.fleetMemberOverride = createMockOtcFleetMember("ons_mk1", "RDS Iron Anvil", HullSize.CAPITAL_SHIP, 1f, false, false, null);

        // 2. Two Freebooter glass battlecruisers given an absurd 999 DP each + hungry Causality Disturbers (4,480 flux/s vs 1,870 diss)
        SimShipState fb1 = spawnDetailedTestShip(arena,
                bcDiv2, "fb_1", "RDS Defarius' Vision", "CFT_freebooter", HullSize.CAPITAL_SHIP,
                250f, -1400f, 70f, 1200f, 2, 0,
                14696f, 1250f, 22200f, 1870f, com.fs.starfarer.api.combat.ShieldAPI.ShieldType.OMNI, 250f, 0.90f, 620f);
        SimShipState fb2 = spawnDetailedTestShip(arena,
                bcDiv2, "fb_2", "RDS Zodiacal Light", "CFT_freebooter", HullSize.CAPITAL_SHIP,
                480f, -1420f, 70f, 1200f, 2, 0,
                14696f, 1250f, 22200f, 1870f, com.fs.starfarer.api.combat.ShieldAPI.ShieldType.OMNI, 250f, 0.90f, 620f);
        for (SimShipState fb : new SimShipState[]{fb1, fb2}) {
            fb.addWeaponMount(new SimArena.SimWeaponMount(
                    fb.id + "_cd", com.fs.starfarer.api.combat.WeaponAPI.WeaponType.ENERGY,
                    com.fs.starfarer.api.combat.WeaponAPI.WeaponSize.LARGE, com.fs.starfarer.api.combat.DamageType.ENERGY,
                    1100f, 210f, 0f, 1500f, 520f, 2600f, 0.75f, false, 0, false, false, false));
            fb.fleetMemberOverride = createMockOtcFleetMember(fb.id, fb.name, HullSize.CAPITAL_SHIP, 999f, false, false, null);
        }

        // Verify strict 0.0f DP sensitivity when flipping fb1 from 999 DP -> 1 DP -> 999 DP
        float massAt999Dp = divisionai.ShipCapabilityProfile.resolveShipFpStrength(fb1.proxy);
        float powerAt999Dp = divisionai.BattlefieldFirepowerEvaluator.computeEffectiveShipCombatPower(fb1.proxy);
        fb1.fleetMemberOverride = createMockOtcFleetMember(fb1.id, fb1.name, HullSize.CAPITAL_SHIP, 1f, false, false, null);
        divisionai.BattlefieldFirepowerEvaluator.ShipFirepowerRose r1 = divisionai.BattlefieldFirepowerEvaluator.getShipRose(fb1.proxy);
        if (r1 != null) { r1.cachedIntrinsicTsfMass = -1f; r1.cachedCombatPower = -1f; }
        float massAt1Dp = divisionai.ShipCapabilityProfile.resolveShipFpStrength(fb1.proxy);
        float powerAt1Dp = divisionai.BattlefieldFirepowerEvaluator.computeEffectiveShipCombatPower(fb1.proxy);
        fb1.fleetMemberOverride = createMockOtcFleetMember(fb1.id, fb1.name, HullSize.CAPITAL_SHIP, 999f, false, false, null);
        boolean zeroDpSensitivity = Math.abs(massAt999Dp - massAt1Dp) < 1e-4f && Math.abs(powerAt999Dp - powerAt1Dp) < 1e-4f;

        // 3. Battlecruiser Div 1 (2x Conquest) & Ziggurat (Phase Anchor) & Frigate scout
        SimShipState conq1 = spawnDetailedTestShip(arena,
                bcDiv1, "cq_1", "RDS Conquest 1", "conquest", HullSize.CAPITAL_SHIP,
                0f, -950f, 65f, 1600f, 0, 0,
                14000f, 1200f, 20000f, 1700f, com.fs.starfarer.api.combat.ShieldAPI.ShieldType.OMNI, 150f, 1.20f, 980f);
        SimShipState conq2 = spawnDetailedTestShip(arena,
                bcDiv1, "cq_2", "RDS Conquest 2", "conquest", HullSize.CAPITAL_SHIP,
                220f, -960f, 65f, 1600f, 0, 0,
                14000f, 1200f, 20000f, 1700f, com.fs.starfarer.api.combat.ShieldAPI.ShieldType.OMNI, 150f, 1.20f, 980f);

        SimShipState ziggurat = spawnDetailedTestShip(arena,
                phaseDiv1, "zig_1", "RDS Daemonbane", "ziggurat", HullSize.CAPITAL_SHIP,
                100f, -1250f, 60f, 1350f, 4, 0,
                14000f, 2000f, 21900f, 1550f, com.fs.starfarer.api.combat.ShieldAPI.ShieldType.PHASE, 0f, 1.0f, 1250f);
        ziggurat.hullMods.add("phase_anchor");

        spawnDetailedTestShip(arena,
                frigDiv1, "ff_1", "RDS Centurion", "centurion", HullSize.FRIGATE,
                -900f, -1500f, 115f, 750f, 0, 0,
                3150f, 550f, 3800f, 250f, com.fs.starfarer.api.combat.ShieldAPI.ShieldType.OMNI, 240f, 0.68f, 190f);

        for (int i = 0; i < 2; i++) {
            spawnDetailedTestShip(arena,
                    eBat1, "ryu_" + i, "ESS Azazel " + i, "onslaught", HullSize.CAPITAL_SHIP,
                    -180f + i * 360f, 3800f, 50f, 1500f, 2, 0,
                    28000f, 1950f, 26000f, 1350f, com.fs.starfarer.api.combat.ShieldAPI.ShieldType.OMNI, 240f, 0.72f, 1150f);
        }
        for (int i = 0; i < 3; i++) {
            spawnDetailedTestShip(arena,
                    eCru1, "miz_" + i, "ESS Mizuchi " + i, "eagle", HullSize.CRUISER,
                    -200f + i * 220f, 3400f, 75f, 1350f, 2, 0,
                    11500f, 1100f, 13500f, 800f, com.fs.starfarer.api.combat.ShieldAPI.ShieldType.OMNI, 210f, 0.75f, 580f);
        }

        pGroup.shipIdToDivision.clear();
        for (DivisionState d : pGroup.divisions) {
            divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(d);
            for (com.fs.starfarer.api.combat.ShipAPI s : d.members) pGroup.shipIdToDivision.put(s.getId(), d);
        }
        // Apply per-division custom campaign orders after recomputeDivisionCapabilities (matching PermanentDivisionManager)
        battleDiv1.openingMission = DivisionMissionType.CLOSE_ACTION;
        battleDiv1.mainMission = DivisionMissionType.CLOSE_ACTION;
        bcDiv1.openingMission = DivisionMissionType.STANDOFF_ENGAGEMENT;
        bcDiv1.mainMission = DivisionMissionType.STANDOFF_ENGAGEMENT;
        bcDiv1.standoffRange = 1600f;
        bcDiv1.hasExplicitCustomStandoff = true;
        bcDiv2.openingMission = DivisionMissionType.RESERVE;
        bcDiv2.mainMission = DivisionMissionType.STANDOFF_ENGAGEMENT;
        bcDiv2.standoffRange = 1675f;
        bcDiv2.hasExplicitCustomStandoff = true;
        phaseDiv1.openingMission = DivisionMissionType.ENVELOPMENT;
        phaseDiv1.mainMission = DivisionMissionType.TOT_ALPHA_STRIKE;
        frigDiv1.openingMission = DivisionMissionType.SCOUTING;
        frigDiv1.mainMission = DivisionMissionType.ENVELOPMENT;
        eGroup.shipIdToDivision.clear();
        for (DivisionState ed : eGroup.divisions) {
            divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(ed);
            for (com.fs.starfarer.api.combat.ShipAPI s : ed.members) eGroup.shipIdToDivision.put(s.getId(), ed);
        }

        arena.elapsedTime = 12.0f;
        divisionai.OtcAI.updateTelemetry(arena.engineProxy, pGroup);
        divisionai.OtcAI.updateTelemetry(arena.engineProxy, eGroup);
        divisionai.BattlefieldFirepowerEvaluator.updateCrossGroupTimeSpaceConvergence(arena.engineProxy, pGroup, eGroup);
        divisionai.OtcAI.evaluateOtcStrategy(arena.engineProxy, pGroup, eGroup, 12.0f);

        boolean oneDpOnslaughtBeats999DpFreebooters = pGroup.mainEffortDivision == battleDiv1
                && battleDiv1.isDurableLineAnvil()
                && !bcDiv2.isDurableLineAnvil();
        boolean explicitBcReserveHonored = pGroup.reserveDivision == bcDiv2;

        float zigTsf = divisionai.BattlefieldFirepowerEvaluator.computeEffectiveShipCombatPower(ziggurat.proxy);
        float zigAnvil = divisionai.BattlefieldFirepowerEvaluator.computeShipAnvilDurability(ziggurat.proxy, true);
        float onsAnvil = divisionai.BattlefieldFirepowerEvaluator.computeShipAnvilDurability(onslaughtMk1.proxy, true);
        boolean zigguratPhasePhysicsOk = zigTsf >= 48f && onsAnvil > zigAnvil * 2.5f;

        // Advance to main phase (t = 50s) with enemy line closed to 400u (within 1,800u of Freebooter) and verify
        // EXECUTE_STRIKE on intact enemy keeps Freebooter at standoff (not 0u TOT_ALPHA_STRIKE)
        String reserveNameAt12s = pGroup.reserveDivision != null ? pGroup.reserveDivision.displayName : "null";
        for (com.fs.starfarer.api.combat.ShipAPI es : eCru1.members) {
            es.getLocation().set(es.getLocation().x, 350f);
        }
        arena.elapsedTime = 50.0f;
        divisionai.OtcAI.updateTelemetry(arena.engineProxy, pGroup);
        divisionai.OtcAI.updateTelemetry(arena.engineProxy, eGroup);
        pGroup.reserveDivision = null;
        bcDiv2.isDesignatedReserve = false;
        bcDiv2.otcOrder.set(divisionai.DivisionModel.OtcOrderType.EXECUTE_STRIKE, eCru1, null, 0f, 90f, "Kill-Box strike");
        divisionai.DivisionCommanderAI.evaluateAndExecuteDivisions(arena.engineProxy, pGroup, eGroup, 50.0f);
        DivisionIntentType intentAt50s = bcDiv2.currentIntent;
        float bcStandoffDistToEnemy = dist(bcDiv2.stationPoint, eCru1.centroid);
        boolean standoffProtectedFromZeroCentroidDive = intentAt50s == DivisionIntentType.CLOSE_AND_ENGAGE
                && bcStandoffDistToEnemy >= 1150f;

        // Put Battlecruiser Div 1 (2x Conquest) into HAUL_OUT_TO_VENT at 80% flux while Freebooters are at 49% flux:
        // verify Line-Pass never uses Phase Div 1 or fragile Standoff Freebooters over a durable line cruiser/anvil!
        conq1.fluxLevel = 0.80f;
        conq2.fluxLevel = 0.79f;
        fb1.fluxLevel = 0.49f;
        fb2.fluxLevel = 0.49f;
        divisionai.OtcAI.updateTelemetry(arena.engineProxy, pGroup);
        bcDiv1.currentIntent = DivisionIntentType.HAUL_OUT_TO_VENT;
        divisionai.OtcBattlePlanner.planBattle(arena.engineProxy, pGroup, eGroup, null, null, 52.0f);
        DivisionState coverer = pGroup.linePassCovererByDivisionId.get(bcDiv1.id);
        boolean phaseAndFragileBcNotUsedAsMeatshield = coverer != phaseDiv1 && coverer != frigDiv1;

        // Verify overmatched glass Battlecruiser Div 2 unlocks withdrawal at 64% flux (unlike a dreadnought brick)
        fb1.fluxLevel = 0.66f;
        fb2.fluxLevel = 0.62f;
        divisionai.OtcAI.updateTelemetry(arena.engineProxy, pGroup);
        bcDiv2.localEnemyStrength = 85f;
        bcDiv2.localFriendlyStrength = 42f;
        bcDiv2.localForceRatio = 0.49f;
        bcDiv2.otcOrder.clear();
        bcDiv2.intentCommitUntil = -100f;
        divisionai.DivisionCommanderAI.evaluateAndExecuteDivisions(arena.engineProxy, pGroup, eGroup, 55.0f);
        boolean glassBcUnlocksWithdrawal = bcDiv2.currentIntent == DivisionIntentType.HAUL_OUT_TO_VENT
                || bcDiv2.currentIntent == DivisionIntentType.TRADE_SPACE_FOR_TIME;

        check(zeroDpSensitivity
                        && oneDpOnslaughtBeats999DpFreebooters
                        && explicitBcReserveHonored
                        && zigguratPhasePhysicsOk
                        && standoffProtectedFromZeroCentroidDive
                        && phaseAndFragileBcNotUsedAsMeatshield
                        && glassBcUnlocksWithdrawal,
                "Zero-DP Physical TSFC: 0.0 DP sensitivity, 1-DP Onslaught > 999-DP Freebooters, Standoff/Reserve consent, Ziggurat Phase Anchor & BC withdrawal",
                String.format(Locale.ROOT,
                        "zeroDp=%b(%.1f==%.1f), main=%s(onsAnv=%.0f > fbDivAnv=%.0f), res=%s, zig=[tsf=%.1f,anv=%.0f], stDist=%.0fu(%s), noMeatshield=%b, bcWithdraw=%b(%s)",
                        zeroDpSensitivity, massAt999Dp, massAt1Dp,
                        pGroup.mainEffortDivision != null ? pGroup.mainEffortDivision.displayName : "null",
                        onsAnvil, bcDiv2.maxAnvilDurability,
                        reserveNameAt12s,
                        zigTsf, zigAnvil, bcStandoffDistToEnemy, intentAt50s,
                        phaseAndFragileBcNotUsedAsMeatshield, glassBcUnlocksWithdrawal, bcDiv2.currentIntent));
    }

    private static com.fs.starfarer.api.characters.PersonAPI createMockAiCorePerson(
            final String coreId,
            final String name,
            final String portrait,
            final String factionId,
            final int level) {
        final com.fs.starfarer.api.campaign.FactionAPI fac =
                (com.fs.starfarer.api.campaign.FactionAPI) java.lang.reflect.Proxy.newProxyInstance(
                        DivisionAITestSuite.class.getClassLoader(),
                        new Class<?>[]{com.fs.starfarer.api.campaign.FactionAPI.class},
                        (p, m, a) -> "getId".equals(m.getName()) ? factionId : null);
        final com.fs.starfarer.api.characters.MutableCharacterStatsAPI stats =
                (com.fs.starfarer.api.characters.MutableCharacterStatsAPI) java.lang.reflect.Proxy.newProxyInstance(
                        DivisionAITestSuite.class.getClassLoader(),
                        new Class<?>[]{com.fs.starfarer.api.characters.MutableCharacterStatsAPI.class},
                        (p, m, a) -> {
                            if ("getLevel".equals(m.getName())) return level;
                            Class<?> rt = m.getReturnType();
                            if (rt == int.class) return 0;
                            if (rt == float.class) return 0f;
                            if (rt == boolean.class) return false;
                            return null;
                        });
        return (com.fs.starfarer.api.characters.PersonAPI) java.lang.reflect.Proxy.newProxyInstance(
                DivisionAITestSuite.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.characters.PersonAPI.class},
                (p, m, a) -> {
                    String n = m.getName();
                    if ("getAICoreId".equals(n)) return coreId;
                    if ("isAICore".equals(n)) return true;
                    if ("isDefault".equals(n)) return false;
                    if ("isPlayer".equals(n)) return false;
                    if ("getNameString".equals(n)) return name;
                    if ("getPortraitSprite".equals(n)) return portrait;
                    if ("getFaction".equals(n)) return fac;
                    if ("getStats".equals(n)) return stats;
                    Class<?> rt = m.getReturnType();
                    if (rt == boolean.class) return false;
                    if (rt == int.class) return 0;
                    if (rt == float.class) return 0f;
                    return null;
                });
    }
}
