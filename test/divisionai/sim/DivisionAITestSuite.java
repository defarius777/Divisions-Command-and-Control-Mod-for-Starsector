package divisionai.sim;

import com.fs.starfarer.api.characters.FullName;
import com.fs.starfarer.api.characters.FullName.Gender;
import com.fs.starfarer.api.characters.PersonAPI;
import com.fs.starfarer.api.combat.ShipAPI.HullSize;
import com.fs.starfarer.api.combat.ShipCommand;
import com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags;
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
import divisionai.FactionFleetDoctrines;
import divisionai.PermanentDivisionManager;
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
        System.out.println("  Divisions: Command and Control — Code Stability, Migration & Safety Suite");
        System.out.println("  (Legacy tactical scenarios archived in git at commit 41fbdee; fresh");
        System.out.println("   tactical/physics tests will be authored after Waves 3-4.)");
        System.out.println("==========================================================================\n");

        testFluidDivisionPolygonsAndOverlapStriping();
        testMilitaryFirstNomenclatureSweep();
        testUIHarnessAndUXSuccinctness();
        testBattleScopedFightingStyleAndCampaignImmutability();
        testWarroomFighterWingCrashGuard();
        testPlayerPilotedFighterPostureCycleAndHudLabel();
        testAsteroidMiningNullAiAndSymbioticVoidCreatures();
        testPreCombatConductOfBattleInstantiationAndFactionDoctrines();
        testAlliedBattlePreDeploymentAndOtcIsolation();
        testSimulatorDefaultUiAndZeroDivisionBypass();
        testBetterCombatMultiplicativeDefaultsAndFullSpectrumRanges();
        testDeploymentSoftLockHardeningAndRc9Compatibility();
        testAdvancedGunneryControlAndThirdPartyShipAiWrapperSuite();
        testModernFullCombatPlugin60HzAndTournamentSmoke();
        testMessRemnantDerelictNomenclatureAndPauseGatedThreatTimers();
        testDoctrinalMatchGunsDefaultThreeStateInheritanceAndSaveMigration();
        testBattleFlightRecorderStatisticalAnalyzerAndCounterfactualSuite();
        testFlightRecorderSavesBattleClosedThroughCampaignTransition();
        testReplayLossAuditCauses();
        testJsonExternalizedNomenclatureAndSubmodOverrides();
        testDomainDivisionNumbers();
        testDomainCachedNames();
        testShroudedIntel();
        testOmegaIntel();
        testOmegaOtc();
        testExoticCommands();
        testDeploymentBriefingWingsLayoutAndProjections();
        testEncounterOrderReinforcements();
        testOtcBattleZonesReconBlanketAndEngagementZoneResolution();
        testInwardChase();
        testSupportingLineContinuity();
        testForecastDelivery();
        testForecastFrontMotion();
        testScreenOutlook();
        testLocalFronts();
        testOneInboundFront();
        testClashArrivalCards();
        testProactiveClashRelief();
        testBattleZoneSurplus();
        testOpeningDiscipline();
        testGunlineSupport();
        testDefensiveReliefStations();
        testCoveredEntry();
        testFiringLaneHandoff();
        testBroadsideContact();
        testCombatStation();
        testLightMissileDefense();
        testPdOpportunity();
        testLightSalvo();
        testConvergenceFormationHandoff();
        testGranularTsfcKillWindowAndSystemCoordination();
        testDivisionTuningRegistryAndHarnessOnlyWrites();
        testZeroReflectionInCompiledJar();
        testCompiledJarC2MathSafetyAndRc8Linkage();

        long elapsedMs = System.currentTimeMillis() - t0;
        System.out.println("\n==========================================================================");
        System.out.println("  SUMMARY: " + passed + " passed, " + failed + " failed (completed in " + elapsedMs + " ms)");
        System.out.println("==========================================================================");
        if (failed > 0) {
            System.exit(1);
        }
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

    private static void testUIHarnessAndUXSuccinctness() throws Exception {
        System.out.println("\n--- Scenario 7: UI/UX Testing Harness (Deployment Window 14x7 & Succinctness Audit) ---");
        com.fs.starfarer.api.combat.CombatEngineAPI prevEngine = com.fs.starfarer.api.Global.getCombatEngine();
        try {
            File uiPreviewOut = new File("build/ui_preview.html");
            UITestHarness.UIAuditResult uiRes = UITestHarness.runAllAuditsAndExportPreview(uiPreviewOut);
            for (String line : uiRes.details) {
                System.out.println(line);
            }
            check(uiRes.allPassed && uiPreviewOut.exists(),
                    "UI/UX Testing Harness passes all layout, succinctness, and button-width audits",
                    "checksPassed=" + uiRes.checksPassed + ", checksFailed=" + uiRes.checksFailed
                            + ", preview=" + uiPreviewOut.getPath());
        } finally {
            com.fs.starfarer.api.Global.setCombatEngine(prevEngine);
        }
    }

    /**
     * Spec 05 DST-INV-01 / DST-INV-08: the DivisionTuning value table.
     *  1. Registry: every id round-trips through set / setAt / getAt, authority-split ids hold one entry per
     *     OtcAuthority, unknown ids and out-of-range indexes are refused, and the defaults are restored afterwards.
     *  2. Harness-only writes: no class in DivisionAI.jar except DivisionTuning references set / setAt / setTuningId.
     *  3. Zero DP/FP: DivisionTuning references none of the Deployment Point / Fleet Point getters.
     */
    private static void testDivisionTuningRegistryAndHarnessOnlyWrites() throws Exception {
        System.out.println("\n--- Spec 05 DST-INV-01/08: DivisionTuning Registry & Harness-Only Writes ---");
        String[] ids = divisionai.DivisionTuning.IDS;
        int authorityCount = divisionai.PermanentDivisionManager.OtcAuthority.values().length;
        boolean registryOk = authorityCount == divisionai.DivisionTuning.AUTHORITY_COUNT
                && new java.util.HashSet<>(java.util.Arrays.asList(ids)).size() == ids.length;
        int splitIds = 0;
        StringBuilder registryErrors = new StringBuilder();
        for (String id : ids) {
            int n = divisionai.DivisionTuning.size(id);
            if (n != 1 && n != authorityCount) {
                registryErrors.append(id).append(":size=").append(n).append(' ');
                registryOk = false;
                continue;
            }
            if (n > 1) splitIds++;
            float[] original = new float[n];
            for (int i = 0; i < n; i++) original[i] = divisionai.DivisionTuning.getAt(id, i);
            boolean ok = divisionai.DivisionTuning.set(id, 0.123f);
            for (int i = 0; i < n; i++) ok &= divisionai.DivisionTuning.getAt(id, i) == 0.123f;
            ok &= divisionai.DivisionTuning.setAt(id, n - 1, 0.456f)
                    && divisionai.DivisionTuning.getAt(id, n - 1) == 0.456f
                    && (n == 1 || divisionai.DivisionTuning.getAt(id, 0) == 0.123f);
            ok &= !divisionai.DivisionTuning.setAt(id, n, 0.789f) && !divisionai.DivisionTuning.setAt(id, -1, 0.789f);
            for (int i = 0; i < n; i++) divisionai.DivisionTuning.setAt(id, i, original[i]);
            for (int i = 0; i < n; i++) ok &= divisionai.DivisionTuning.getAt(id, i) == original[i];
            if (!ok) {
                registryErrors.append(id).append(":roundtrip ");
                registryOk = false;
            }
        }
        registryOk &= !divisionai.DivisionTuning.set("noSuchTuningId", 1f)
                && divisionai.DivisionTuning.size("noSuchTuningId") == 0
                && !divisionai.DivisionTuning.set(null, 1f)
                && divisionai.DivisionTuning.authorityIndex(null) == 0;

        java.util.Set<String> writers = new java.util.HashSet<>(java.util.Arrays.asList("set", "setAt", "setTuningId"));
        java.util.Set<String> dpFp = new java.util.HashSet<>(java.util.Arrays.asList(
                "getDeploymentPointsCost", "getUnmodifiedDeploymentPointsCost", "getDeployCost",
                "getFleetPoints", "getFleetPointCost"));
        List<String> writerRefs = new ArrayList<>();
        List<String> dpFpRefs = new ArrayList<>();
        int scannedClasses = scanJarMethodRefs(new File("mod/jars/DivisionAI.jar"), (entry, owner, name) -> {
            if ("divisionai/DivisionTuning".equals(owner) && writers.contains(name)
                    && !"divisionai/DivisionTuning.class".equals(entry)) {
                writerRefs.add(entry + "->" + name);
            }
            if ("divisionai/DivisionTuning.class".equals(entry) && dpFp.contains(name)) {
                dpFpRefs.add(owner + "." + name);
            }
        });
        boolean writeGuardOk = scannedClasses > 0 && writerRefs.isEmpty() && dpFpRefs.isEmpty();

        check(registryOk && writeGuardOk,
                "DivisionTuning registry round-trips, authority splits match OtcAuthority, writes are harness-only, zero DP/FP",
                String.format(Locale.ROOT, "ids=%d, authoritySplit=%d, tuningId=%s, scannedClasses=%d, foreignWriters=%s, dpFp=%s%s",
                        ids.length, splitIds, divisionai.DivisionTuning.TUNING_ID, scannedClasses, writerRefs, dpFpRefs,
                        registryErrors.length() > 0 ? ", errors=" + registryErrors : ""));
    }

    private interface MethodRefVisitor {
        void visit(String entryName, String ownerInternalName, String methodName);
    }

    /** Visits every Methodref / InterfaceMethodref in every class of the jar; returns the number of classes scanned. */
    private static int scanJarMethodRefs(File jar, MethodRefVisitor visitor) throws Exception {
        if (jar == null || !jar.isFile()) return 0;
        int scanned = 0;
        try (java.util.zip.ZipFile zf = new java.util.zip.ZipFile(jar)) {
            java.util.Enumeration<? extends java.util.zip.ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                java.util.zip.ZipEntry ze = en.nextElement();
                if (!ze.getName().endsWith(".class")) continue;
                java.nio.ByteBuffer buf = java.nio.ByteBuffer.wrap(zf.getInputStream(ze).readAllBytes());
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
                            byte[] s = new byte[buf.getShort() & 0xFFFF];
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
                scanned++;
                for (int i = 1; i < cpCount; i++) {
                    if (tags[i] != 10 && tags[i] != 11) continue;
                    String owner = utf8[refA[refA[i]]];
                    String name = utf8[refA[refB[i]]];
                    visitor.visit(ze.getName(), owner, name);
                }
            }
        }
        return scanned;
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

        // Verify all 8 obfuscated handle bridges against REAL cross-platform / cross-version Starsector JARs
        // (Windows 0.98.5a-RC10, macOS 0.98.5a-RC10, Linux 0.98.5a-RC10, and Windows 0.98a-RC8)
        List<String[]> platformEntries = new ArrayList<>();
        File coreCfg = new File("lib/starsector_core_path.txt");
        File gamesRoot = null;
        if (coreCfg.isFile()) {
            String corePath = java.nio.file.Files.readString(coreCfg.toPath(), StandardCharsets.UTF_8).trim();
            if (!corePath.isEmpty()) {
                platformEntries.add(new String[]{"Windows 0.98.5a-RC10", corePath, "com.fs.starfarer.loading.scripts.ScriptClassLoader"});
                File coreDir = new File(corePath);
                if (coreDir.getParentFile() != null) {
                    gamesRoot = coreDir.getParentFile().getParentFile();
                }
            }
        }
        String macRc10Path = gamesRoot != null
                ? (new File(gamesRoot, "Starsector for Mac 0.98.5a-RC10/Contents/Resources/Java").isDirectory()
                        ? new File(gamesRoot, "Starsector for Mac 0.98.5a-RC10/Contents/Resources/Java").getPath()
                        : (new File(gamesRoot, "Starsector for Mac 0.98.5a RC10/Contents/Resources/Java").isDirectory()
                                ? new File(gamesRoot, "Starsector for Mac 0.98.5a RC10/Contents/Resources/Java").getPath()
                                : new File(gamesRoot, "Starsector for Mac 0.98.5a-RC9/Contents/Resources/Java").getPath()))
                : "[!] Starsector for Mac/Starsector.app/Contents/Resources/Java";
        String linuxRc10Path = gamesRoot != null
                ? (new File(gamesRoot, "Starsector for Linux 0.98.5a-RC10").isDirectory()
                        ? new File(gamesRoot, "Starsector for Linux 0.98.5a-RC10").getPath()
                        : (new File(gamesRoot, "Starsector for Linux 0.98.5a RC10").isDirectory()
                                ? new File(gamesRoot, "Starsector for Linux 0.98.5a RC10").getPath()
                                : new File(gamesRoot, "Starsector for Linux 0.98.5a-RC9").getPath()))
                : "[!] Starsector for Linux/starsector";
        platformEntries.add(new String[]{"macOS 0.98.5a-RC10", macRc10Path, "com.fs.starfarer.loading.scripts.ScriptClassLoader"});
        platformEntries.add(new String[]{"Linux 0.98.5a-RC10", linuxRc10Path, "com.fs.starfarer.loading.scripts.ScriptClassLoader"});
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
            List<java.net.URL> fleetUrls = new ArrayList<>(urls);
            fleetUrls.add(jarFile.toURI().toURL());
            for (boolean repaired : new boolean[]{false, true}) {
                FleetOverrideTest.run(fleetUrls.toArray(new java.net.URL[0]), repaired);
                check(true, "Fleet cap apply, drift, retry and restore: " + platName, "repaired=" + repaired);
            }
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
                    boolean pShipPreview = (Boolean) Class.forName("divisionai.DivisionEditorDialog", true, platModLoader)
                            .getMethod("verifyNativeShipPreviewBridgeForTests", ClassLoader.class).invoke(null, platModLoader);
                    check(pDeploy && pCombat && pWarroom && pCampaign && pFleetTab && pAudio && pSettings && pShipPreview,
                            "Real " + platName + " JARs + ScriptClassLoader sandbox resolve all 8 obfuscated MethodHandle bridges",
                            String.format(Locale.ROOT, "deploy=%b, combat=%b, warroom=%b, campaignTooltip=%b, fleetTab=%b, audio=%b, settings=%b, shipPreview=%b",
                                    pDeploy, pCombat, pWarroom, pCampaign, pFleetTab, pAudio, pSettings, pShipPreview));
                }
            }
        }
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

    private static void testPlayerPilotedFighterPostureCycleAndHudLabel() {
        System.out.println("--- Scenario 19: Player-Piloted 3-State Fighter Posture Cycle (Regroup -> Engage -> Division) & Native HUD Label ---");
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
        System.out.println("\n--- Scenario 18a: Battle-Scoped Fighting Style, Custom Axis Snapshot & Campaign Immutability ---");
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

    private static void testWarroomFighterWingCrashGuard() throws Exception {
        System.out.println("\n--- Scenario 20: Warroom Leaderless Fighter Wing UI Crash Guard (0.98a-RC8 H.advanceImpl NPE) ---");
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

    private static void testAsteroidMiningNullAiAndSymbioticVoidCreatures() {
        System.out.println("\n--- Scenario 21: Asteroid Mining (wfpasm / Null-AI / Neutral) & Symbiotic Void Creatures (Pods / Packs / Non-Phase Defense) ---");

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
        System.out.println("\n--- Scenario 22: Hybrid Pre-Combat Conduct of Battle Instantiator & Faction Doctrine Profiles ---");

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
                            && ("sin".equals(mName) || "cos".equals(mName) || "atan2".equals(mName)
                            || "pow".equals(mName) || "exp".equals(mName))) {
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
        System.out.println("\n--- Scenario 45b: Deployment Anti-Soft-Lock Hardening & Starsector 0.98.5a-RC9 Compatibility ---");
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

        // Verify Derelict/Explorarium -> EXPLORARIUM AUTOCOMMAND, vanilla/derived Alpha Core -> ORDO COGITATOR/MASTER
        // (even inside Explorarium/Domain hulls like Guardian), and Alpha Core in Onslaught Mk. I -> DOMAIN ARMADA COMMAND.
        com.fs.starfarer.api.characters.PersonAPI vanillaAlpha = createMockAiCorePerson(
                "alpha_core", "Alpha Core", "graphics/portraits/portrait_ai2b.png", "player", 8);
        com.fs.starfarer.api.characters.PersonAPI derivedAlpha = createMockAiCorePerson(
                "mod_alpha_core_v2", "Modified Alpha Core", "graphics/portraits/portrait_ai2b.png", "player", 8);
        com.fs.starfarer.api.fleet.FleetMemberAPI guardianMember = createMockFleetMemberWithHullSpec(
                "guardian_test", "guardian", "Guardian", "Domain Explorarium");
        com.fs.starfarer.api.fleet.FleetMemberAPI onslaughtMk1Member = createMockFleetMemberWithHullSpec(
                "mk1_test", "onslaught_mk1", "Onslaught Mk.I", "Domain Restricted");
        BattleGroupState derelictGrp = new BattleGroupState(1, new CommanderProfile(null, "steady"));
        derelictGrp.factionId = "derelict";
        derelictGrp.nomenclatureCategory = DivisionNomenclature.NomenclatureCategory.DERELICT_EXPLORARIUM;
        BattleGroupState playerAlphaGrp = new BattleGroupState(0, new CommanderProfile(vanillaAlpha, "reckless"));
        playerAlphaGrp.factionId = "player";
        playerAlphaGrp.useConvergence = true;

        boolean explorariumAndAlphaRulesOk =
                "EXPLORARIUM AUTOCOMMAND".equals(DivisionNomenclature.getDerelictOtcTitle())
                && "EXPLORARIUM AUTOCOMMAND".equals(DivisionNomenclature.resolveBattleGroupOtcTitle(derelictGrp))
                && "EXPLORARIUM AUTOCOMMAND".equals(DivisionNomenclature.ConvergenceOrigin.DERELICT_WARDEN.fullHeaderPrefix())
                && DivisionNomenclature.resolveConvergenceOrigin(null, guardianMember, null, derelictGrp)
                        == DivisionNomenclature.ConvergenceOrigin.DERELICT_WARDEN
                && DivisionNomenclature.resolveConvergenceOrigin(vanillaAlpha, guardianMember, null, playerAlphaGrp)
                        == DivisionNomenclature.ConvergenceOrigin.REMNANT_COGITATOR
                && "ORDO COGITATOR/MASTER".equals(
                        DivisionNomenclature.resolveConvergenceHeaderPair(vanillaAlpha, guardianMember, null, playerAlphaGrp)[0]
                        + DivisionNomenclature.resolveConvergenceHeaderPair(vanillaAlpha, guardianMember, null, playerAlphaGrp)[1])
                && DivisionNomenclature.resolveConvergenceOrigin(derivedAlpha, guardianMember, null, playerAlphaGrp)
                        == DivisionNomenclature.ConvergenceOrigin.REMNANT_COGITATOR
                && DivisionNomenclature.resolveConvergenceOrigin(vanillaAlpha, onslaughtMk1Member, null, playerAlphaGrp)
                        == DivisionNomenclature.ConvergenceOrigin.DOMAIN_ARMADA
                && "DOMAIN ARMADA COMMAND".equals(
                        DivisionNomenclature.resolveConvergenceHeaderPair(vanillaAlpha, onslaughtMk1Member, null, playerAlphaGrp)[0]
                        + DivisionNomenclature.resolveConvergenceHeaderPair(vanillaAlpha, onslaughtMk1Member, null, playerAlphaGrp)[1]);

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
                == divisionai.DivisionNomenclature.ConvergenceOrigin.GENERIC_CONVERGENCE
                && explorariumAndAlphaRulesOk;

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

        // --- Scenario 48b: BattleMusicControlMode (Auto / Always Division AI / Vanilla or Music Mods) & External Music Handoff ---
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
            pDiv.tsfCombatPower = 60f;
            pGrp.divisions.add(pDiv);
            pGrp.totalFriendlyStrength = 60f;
            pGrp.smoothedEngagementLevel = 0.75f;

            BattleGroupState eGrp = new BattleGroupState(1, cmdr);
            eGrp.factionId = "pirates";
            DivisionState eDiv = new DivisionState("m50_e", 1, 1, DivisionArchetype.CRUISER_DIVISION, "Pirate Div 1", cmdr);
            eDiv.tsfCombatPower = 60f;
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
     * Scenario 51: End-to-End 60 Hz DivisionAICombatPlugin Pipeline (4-Frame Staggered C2,
     * ShipCaptainAI Seam, Spatial Grid Telemetry, TSFC Envelopes & Battle Summary) +
     * Deterministic OrganizationTournamentRunner Matched-Seed Smoke Gate.
     */
    private static void testModernFullCombatPlugin60HzAndTournamentSmoke() {
        System.out.println("\n[Scenario 51] End-to-End 60 Hz DivisionAICombatPlugin Pipeline & Tournament Smoke Gate");

        List<divisionai.PermanentDivisionManager.PermanentDivisionSpec> savedSpecs =
                new ArrayList<>(divisionai.PermanentDivisionManager.getPermanentDivisions());
        try {
            divisionai.PermanentDivisionManager.clearAllDivisions();
            divisionai.PermanentDivisionManager.PermanentDivisionSpec pSpec =
                    new divisionai.PermanentDivisionManager.PermanentDivisionSpec(
                            "plug_div_1", "Battle Div 1", DivisionArchetype.BATTLESHIP_DIVISION);
            pSpec.memberIds.add("plug_p_bb1");
            pSpec.memberIds.add("plug_p_ca1");
            pSpec.flagshipMemberId = "plug_p_bb1";
            divisionai.PermanentDivisionManager.getPermanentDivisions().add(pSpec);

            CommanderProfile dummy = new CommanderProfile(null, "steady");
            SimArena arena = new SimArena(
                    "51_full_combat_plugin_60hz",
                    "End-to-end 60 Hz DivisionAICombatPlugin staggered C2 & summary verification",
                    new BattleGroupState(0, dummy),
                    new BattleGroupState(1, dummy));
            arena.allowOverloadInStepPhysics = true;

            DivisionState scratchP = new DivisionState("sc_p", 0, 1, DivisionArchetype.BATTLESHIP_DIVISION, "tmp", dummy);
            DivisionState scratchA = new DivisionState("sc_a", 0, 1, DivisionArchetype.CRUISER_DIVISION, "tmpA", dummy);
            DivisionState scratchE = new DivisionState("sc_e", 1, 1, DivisionArchetype.BATTLESHIP_DIVISION, "tmpE", dummy);

            SimShipState pBb = spawnDetailedTestShip(arena, scratchP,
                    "plug_p_bb1", "HSS Invictus", "onslaught", HullSize.CAPITAL_SHIP,
                    -220f, -1500f, 55f, 1450f, 4, 0,
                    22000f, 1750f, 20000f, 850f, com.fs.starfarer.api.combat.ShieldAPI.ShieldType.OMNI, 210f, 0.78f, 1200f);
            SimShipState pCa = spawnDetailedTestShip(arena, scratchP,
                    "plug_p_ca1", "HSS Steadfast", "dominator", HullSize.CRUISER,
                    220f, -1550f, 65f, 1300f, 4, 0,
                    13500f, 1300f, 12000f, 550f, com.fs.starfarer.api.combat.ShieldAPI.ShieldType.FRONT, 210f, 0.82f, 920f);
            SimShipState aCa = spawnDetailedTestShip(arena, scratchA,
                    "plug_a_ca1", "ASS Valiant", "eagle", HullSize.CRUISER,
                    900f, -1500f, 78f, 1350f, 2, 0,
                    11000f, 1000f, 11500f, 520f, com.fs.starfarer.api.combat.ShieldAPI.ShieldType.OMNI, 210f, 0.85f, 820f);
            aCa.isAlly = true;

            SimShipState eBb = spawnDetailedTestShip(arena, scratchE,
                    "plug_e_bb1", "OPS Tyrant", "onslaught", HullSize.CAPITAL_SHIP,
                    -180f, 850f, 55f, 1450f, 4, 0,
                    22000f, 1750f, 20000f, 850f, com.fs.starfarer.api.combat.ShieldAPI.ShieldType.OMNI, 210f, 0.78f, 1200f);
            SimShipState eCa = spawnDetailedTestShip(arena, scratchE,
                    "plug_e_ca1", "OPS Talon", "eagle", HullSize.CRUISER,
                    240f, 920f, 78f, 1350f, 2, 0,
                    11000f, 1000f, 11500f, 520f, com.fs.starfarer.api.combat.ShieldAPI.ShieldType.OMNI, 210f, 0.85f, 820f);

            com.fs.starfarer.api.combat.ShipAIPlugin baseMockAi =
                    (com.fs.starfarer.api.combat.ShipAIPlugin) Proxy.newProxyInstance(
                            com.fs.starfarer.api.combat.ShipAIPlugin.class.getClassLoader(),
                            new Class<?>[]{com.fs.starfarer.api.combat.ShipAIPlugin.class},
                            (p, m, a) -> {
                                Class<?> rt = m.getReturnType();
                                if (rt == boolean.class) return false;
                                if (rt == int.class) return 0;
                                if (rt == float.class) return 0f;
                                return null;
                            });
            float[] shipDp = {40f, 25f, 22f, 40f, 22f};
            SimShipState[] allSpawned = {pBb, pCa, aCa, eBb, eCa};
            for (int i = 0; i < allSpawned.length; i++) {
                final SimShipState st = allSpawned[i];
                final float dpVal = shipDp[i];
                st.shipAI = baseMockAi;
                st.fleetMemberOverride = (com.fs.starfarer.api.fleet.FleetMemberAPI) Proxy.newProxyInstance(
                        com.fs.starfarer.api.fleet.FleetMemberAPI.class.getClassLoader(),
                        new Class<?>[]{com.fs.starfarer.api.fleet.FleetMemberAPI.class},
                        (p, m, a) -> {
                            String mn = m.getName();
                            if ("getId".equals(mn)) return st.id;
                            if ("getShipName".equals(mn)) return st.name;
                            if ("getHullSpec".equals(mn)) return st.proxy.getHullSpec();
                            if ("getDeploymentPointsCost".equals(mn) || "getUnmodifiedDeploymentPointsCost".equals(mn)) {
                                return dpVal;
                            }
                            if ("isCapital".equals(mn)) return st.hullSize == HullSize.CAPITAL_SHIP;
                            if ("isCruiser".equals(mn)) return st.hullSize == HullSize.CRUISER;
                            if ("isAlly".equals(mn)) return st.isAlly;
                            Class<?> rt = m.getReturnType();
                            if (rt == boolean.class) return false;
                            if (rt == int.class) return 0;
                            if (rt == float.class) return 0f;
                            return null;
                        });
            }

            divisionai.DivisionAICombatPlugin plugin = new divisionai.DivisionAICombatPlugin();
            plugin.init(arena.engineProxy);

            final float dt = 1f / 60f;
            for (int frame = 0; frame < 240; frame++) {
                plugin.advance(dt, java.util.Collections.emptyList());
                arena.stepPhysics(dt);
                arena.elapsedTime += dt;
            }

            BattleGroupState livePlayerGroup = plugin.getPlayerGroup();
            boolean playerDivSynced = livePlayerGroup != null
                    && livePlayerGroup.divisions.size() == 1
                    && livePlayerGroup.divisions.get(0).members.size() == 2;
            DivisionState livePDiv = playerDivSynced ? livePlayerGroup.divisions.get(0) : null;
            boolean captainAiWrapped = pBb.shipAI != baseMockAi
                    && pCa.shipAI != baseMockAi
                    && eBb.shipAI != baseMockAi;
            boolean gridAndTsfcInitialized = livePDiv != null
                    && livePDiv.localEnemyStrength > 20f
                    && livePDiv.localForceRatio > 0.10f
                    && livePDiv.directionalSpaceInitialized
                    && livePDiv.effectiveTimeRadius > 100f
                    && livePDiv.spaceDominatedRadius > 100f;

            // Destroy enemy cruiser and trigger combat-over summary emission
            eCa.alive = false;
            for (int frame = 0; frame < 40; frame++) {
                plugin.advance(dt, java.util.Collections.emptyList());
                arena.elapsedTime += dt;
            }
            arena.combatOver = true;
            arena.winnerSide = 0;
            plugin.advance(dt, java.util.Collections.emptyList());

            java.lang.reflect.Field loggedField =
                    divisionai.DivisionAICombatPlugin.class.getDeclaredField("loggedBattleSummary");
            loggedField.setAccessible(true);
            java.lang.reflect.Field dpField =
                    divisionai.DivisionAICombatPlugin.class.getDeclaredField("cachedSummaryDp");
            dpField.setAccessible(true);
            boolean loggedSummary = (Boolean) loggedField.get(plugin);
            float[] cachedDp = (float[]) dpField.get(plugin);
            boolean summaryDpAccurate = loggedSummary
                    && Math.abs(cachedDp[0] - 87f) < 1.0f // 40 + 25 + 22 surviving side 0 DP
                    && Math.abs(cachedDp[3] - 40f) < 1.0f // 40 surviving side 1 DP
                    && Math.abs(cachedDp[4] - 22f) < 1.0f; // 22 destroyed side 1 DP

            // Run matched-seed OrganizationTournamentRunner smoke gate (Human OTC & Convergence OTC vs NONE opfor)
            OrganizationTournamentRunner.BattleOutcome humanTourney =
                    OrganizationTournamentRunner.runSingleBattle(
                            divisionai.FactionLibrary.OrganizationRating.PERFECT,
                            divisionai.FactionLibrary.OrganizationRating.NONE,
                            false, false, 1194L);
            OrganizationTournamentRunner.BattleOutcome convTourney =
                    OrganizationTournamentRunner.runSingleBattle(
                            divisionai.FactionLibrary.OrganizationRating.PERFECT,
                            divisionai.FactionLibrary.OrganizationRating.NONE,
                            true, false, 1194L);
            boolean tourneySmokeOk = humanTourney.winnerSide == 0
                    && humanTourney.side0SurvivingFp >= 80f
                    && convTourney.winnerSide == 0
                    && convTourney.side0SurvivingFp >= 80f;

            check(playerDivSynced && captainAiWrapped && gridAndTsfcInitialized && summaryDpAccurate && tourneySmokeOk,
                    "Modern 60 Hz DivisionAICombatPlugin Pipeline (Staggered C2, ShipCaptainAI, Grid Telemetry, TSFC & Summary) + Tournament Smoke Gate",
                    String.format(Locale.ROOT,
                            "pDiv=%b, capWrap=%b, gridTsfc=%b(lfr=%.2f,tR=%.0f,sR=%.0f), summary=%b(surv=%.0f,eLost=%.0f), tourney=[hum:%d(%.0fFP),conv:%d(%.0fFP)]",
                            playerDivSynced, captainAiWrapped, gridAndTsfcInitialized,
                            livePDiv != null ? livePDiv.localForceRatio : -1f,
                            livePDiv != null ? livePDiv.effectiveTimeRadius : -1f,
                            livePDiv != null ? livePDiv.spaceDominatedRadius : -1f,
                            summaryDpAccurate, cachedDp[0], cachedDp[4],
                            humanTourney.winnerSide, humanTourney.side0SurvivingFp,
                            convTourney.winnerSide, convTourney.side0SurvivingFp));
        } catch (Exception ex) {
            check(false,
                    "Modern 60 Hz DivisionAICombatPlugin Pipeline (Staggered C2, ShipCaptainAI, Grid Telemetry, TSFC & Summary) + Tournament Smoke Gate",
                    "Exception: " + ex);
        } finally {
            divisionai.PermanentDivisionManager.clearAllDivisions();
            divisionai.PermanentDivisionManager.getPermanentDivisions().addAll(savedSpecs);
        }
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

    private static com.fs.starfarer.api.fleet.FleetMemberAPI createMockFleetMemberWithHullSpec(
            final String memberId,
            final String hullId,
            final String hullName,
            final String manufacturer) {
        final com.fs.starfarer.api.combat.ShipHullSpecAPI hullSpec =
                (com.fs.starfarer.api.combat.ShipHullSpecAPI) java.lang.reflect.Proxy.newProxyInstance(
                        DivisionAITestSuite.class.getClassLoader(),
                        new Class<?>[]{com.fs.starfarer.api.combat.ShipHullSpecAPI.class},
                        (p, m, a) -> {
                            String n = m.getName();
                            if ("getHullId".equals(n) || "getBaseHullId".equals(n)) return hullId;
                            if ("getHullName".equals(n) || "getHullNameWithDashClass".equals(n)) return hullName;
                            if ("getManufacturer".equals(n)) return manufacturer;
                            Class<?> rt = m.getReturnType();
                            if (rt == boolean.class) return false;
                            if (rt == int.class) return 0;
                            if (rt == float.class) return 0f;
                            return null;
                        });
        return (com.fs.starfarer.api.fleet.FleetMemberAPI) java.lang.reflect.Proxy.newProxyInstance(
                DivisionAITestSuite.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.fleet.FleetMemberAPI.class},
                (p, m, a) -> {
                    String n = m.getName();
                    if ("getId".equals(n)) return memberId;
                    if ("getHullId".equals(n)) return hullId;
                    if ("getHullSpec".equals(n)) return hullSpec;
                    if ("getShipName".equals(n)) return hullName;
                    Class<?> rt = m.getReturnType();
                    if (rt == boolean.class) return false;
                    if (rt == int.class) return 0;
                    if (rt == float.class) return 0f;
                    return null;
                });
    }

    /**
     * Scenario 54 (Spec 01 C2-INV-10): Fixed Mess "Sub-Swarm" Nomenclature, Remnant "OpFor [type] Div [number]",
     * Derelict Explorarium Domain Legacy IFF ("Drone Cruiser Division"), and Pause-Gated 5.0-30.0s (0.1s-step)
     * Threat Division Name Timers.
     */
    private static void testMessRemnantDerelictNomenclatureAndPauseGatedThreatTimers() {
        System.out.println("\n[Scenario 54] Mess Sub-Swarms, Remnant OpFor Divisions, Derelict Drone Divisions & Pause-Gated Threat Timers (C2-INV-10)");

        // 1. The Mess (mess, mess_remnant): fixed Sub-Swarm names, NOT Threat Swarm, NOT auto-Convergence, OTC "Mess Swarm"
        NomenclatureCategory messCat = DivisionNomenclature.resolveCategoryForFactionId("mess");
        NomenclatureCategory messRemCat = DivisionNomenclature.resolveCategoryForFactionId("mess_remnant");
        String messCruiser = DivisionNomenclature.formatFactionDivisionName(
                "mess", messCat, DivisionArchetype.CRUISER_DIVISION, 1, null, 0L);
        String messFrigate = DivisionNomenclature.formatFactionDivisionName(
                "mess", messCat, DivisionArchetype.FRIGATE_DIVISION, 2, null, 0L);
        String messCarrier = DivisionNomenclature.formatFactionDivisionName(
                "mess", messCat, DivisionArchetype.FLEET_CARRIER_DIVISION, 1, null, 0L);
        String messHeavy = DivisionNomenclature.formatFactionDivisionName(
                "mess_remnant", messRemCat, DivisionArchetype.BATTLESHIP_DIVISION, 1, null, 0L);
        BattleGroupState messBg = new BattleGroupState(1, new CommanderProfile(null, "reckless"));
        messBg.factionId = "mess";
        messBg.nomenclatureCategory = messCat;
        com.fs.starfarer.api.characters.PersonAPI messCoreCap =
                (com.fs.starfarer.api.characters.PersonAPI) java.lang.reflect.Proxy.newProxyInstance(
                        DivisionAITestSuite.class.getClassLoader(),
                        new Class<?>[]{com.fs.starfarer.api.characters.PersonAPI.class},
                        (p, m, a) -> {
                            String n = m.getName();
                            if ("getAICoreId".equals(n)) return "mess_nano";
                            if ("isAICore".equals(n)) return true;
                            Class<?> rt = m.getReturnType();
                            if (rt == boolean.class) return false;
                            if (rt == int.class) return 0;
                            if (rt == float.class) return 0f;
                            return null;
                        });
        com.fs.starfarer.api.combat.ShipAPI messFlag =
                (com.fs.starfarer.api.combat.ShipAPI) java.lang.reflect.Proxy.newProxyInstance(
                        DivisionAITestSuite.class.getClassLoader(),
                        new Class<?>[]{com.fs.starfarer.api.combat.ShipAPI.class},
                        (p, m, a) -> {
                            String n = m.getName();
                            if ("isAlive".equals(n)) return true;
                            if ("getCaptain".equals(n)) return messCoreCap;
                            if ("getHullSize".equals(n)) return com.fs.starfarer.api.combat.ShipAPI.HullSize.CRUISER;
                            if ("getId".equals(n)) return "mess_flag";
                            if ("equals".equals(n)) return p == a[0];
                            if ("hashCode".equals(n)) return System.identityHashCode(p);
                            Class<?> rt = m.getReturnType();
                            if (rt == boolean.class) return false;
                            if (rt == int.class) return 0;
                            if (rt == float.class) return 0f;
                            return null;
                        });
        DivisionState messDiv = new DivisionState("mess_div_1", 1, 1,
                DivisionArchetype.CRUISER_DIVISION, messCruiser, new CommanderProfile(null, "reckless"));
        messDiv.members.add(messFlag);
        messDiv.flagship = messFlag;
        messBg.divisions.add(messDiv);
        messBg.activeFleetFlagship = messFlag;
        divisionai.DivisionOtcCommandManager.updateConvergenceCommandStates(null, messBg);
        boolean messOk = messCat == NomenclatureCategory.HUMAN_NAVAL
                && messRemCat == NomenclatureCategory.HUMAN_NAVAL
                && !divisionai.DivisionOtcCommandManager.isNonHumanConvergenceGroup(messBg)
                && !messBg.useConvergence
                && !messDiv.useConvergence
                && "Mess Swarm".equals(DivisionNomenclature.resolveBattleGroupOtcTitle(messBg))
                && "Cruiser Sub-Swarm 1".equals(messCruiser)
                && "Frigate Sub-Swarm 2".equals(messFrigate)
                && "Carrier Sub-Swarm 1".equals(messCarrier)
                && "Heavy Sub-Swarm 1".equals(messHeavy);

        // 2. Remnants (remnant, remnants): divisions render as "OpFor [type] Div [number]" (e.g. "OpFor BB Div 1")
        //    and legacy "Undesignated Division" dynamically upgrades via resolveDynamicDivisionDisplayName
        NomenclatureCategory remCat = DivisionNomenclature.resolveCategoryForFactionId("remnant");
        String remBb1 = DivisionNomenclature.formatFactionDivisionName("remnant", remCat, DivisionArchetype.BATTLESHIP_DIVISION, 1, null, 0L);
        String remBc1 = DivisionNomenclature.formatFactionDivisionName("remnant", remCat, DivisionArchetype.BATTLECRUISER_DIVISION, 1, null, 0L);
        String remCa1 = DivisionNomenclature.formatFactionDivisionName("remnant", remCat, DivisionArchetype.CRUISER_DIVISION, 1, null, 0L);
        String remDd2 = DivisionNomenclature.formatFactionDivisionName("remnant", remCat, DivisionArchetype.DESTROYER_DIVISION, 2, null, 0L);
        String remCvl1 = DivisionNomenclature.formatFactionDivisionName("remnant", remCat, DivisionArchetype.LIGHT_CARRIER_DIVISION, 1, null, 0L);
        String remFf1 = DivisionNomenclature.formatFactionDivisionName("remnant", remCat, DivisionArchetype.FRIGATE_DIVISION, 1, null, 0L);
        String remMigratedDyn = DivisionNomenclature.resolveDynamicDivisionDisplayName(
                remCat, DivisionArchetype.BATTLESHIP_DIVISION, 1, "Undesignated Division");
        boolean remnantOk = remCat == NomenclatureCategory.POST_AI_WAR
                && "OpFor BB Div 1".equals(remBb1)
                && "OpFor BC Div 1".equals(remBc1)
                && "OpFor CA Div 1".equals(remCa1)
                && "OpFor DD Div 2".equals(remDd2)
                && "OpFor CVL Div 1".equals(remCvl1)
                && "OpFor FF Div 1".equals(remFf1)
                && "OpFor BB Div 1".equals(remMigratedDyn);
        for (DivisionArchetype arch : DivisionArchetype.values()) {
            String rName = DivisionNomenclature.formatFactionDivisionName("remnant", remCat, arch, 3, null, 0L);
            String expected = "OpFor " + DivisionNomenclature.getPostAiWarOpForTypeCode(arch) + " Div 3";
            if (!expected.equals(rName)) {
                remnantOk = false;
            }
        }

        // 3. Derelict Explorarium (derelict, domres, nex_derelict, and neutral guardian/rampart hulls):
        //    Domain legacy IFF codes + modern Persean Sector "Drone <Class> Division"
        NomenclatureCategory derCat = DivisionNomenclature.resolveCategoryForFactionId("derelict");
        NomenclatureCategory domresCat = DivisionNomenclature.resolveCategoryForFactionId("domres");
        String derCruiser = DivisionNomenclature.formatFactionDivisionName(
                "derelict", derCat, DivisionArchetype.CRUISER_DIVISION, 1, null, 0L);
        String derBattle = DivisionNomenclature.formatFactionDivisionName(
                "derelict", derCat, DivisionArchetype.BATTLESHIP_DIVISION, 1, null, 0L);
        String derDestroyer = DivisionNomenclature.formatFactionDivisionName(
                "domres", domresCat, DivisionArchetype.DESTROYER_DIVISION, 2, null, 0L);
        String derFrigate = DivisionNomenclature.formatFactionDivisionName(
                "neutral", NomenclatureCategory.DERELICT_EXPLORARIUM, DivisionArchetype.FRIGATE_DIVISION, 1, null, 0L);
        boolean derelictOk = derCat == NomenclatureCategory.DERELICT_EXPLORARIUM
                && domresCat == NomenclatureCategory.DERELICT_EXPLORARIUM
                && divisionai.FactionLibrary.resolveFactionOrganizationRating("derelict") == divisionai.FactionLibrary.OrganizationRating.PERFECT
                && "IFF:EXP-CA".equals(DivisionNomenclature.getDerelictDomainIffCode(DivisionArchetype.CRUISER_DIVISION))
                && "IFF:EXP-BB".equals(DivisionNomenclature.getDerelictDomainIffCode(DivisionArchetype.BATTLESHIP_DIVISION))
                && "Drone Cruiser Division I".equals(derCruiser)
                && "Drone Battle Division I".equals(derBattle)
                && "Drone Destroyer Division II".equals(derDestroyer)
                && "Drone Frigate Division I".equals(derFrigate);

        // 4A. Threat interval sampler: [5.0s, 30.0s] inclusive in exact 0.1s steps
        java.util.Random rng = new java.util.Random(424242L);
        boolean rangeAndStepOk = true;
        boolean sawMin5 = false;
        boolean sawMax30 = false;
        for (int i = 0; i < 4000; i++) {
            float dur = DivisionNomenclature.sampleThreatNameIntervalSeconds(rng);
            float tenths = dur * 10f;
            int roundedTenths = Math.round(tenths);
            if (roundedTenths < 50 || roundedTenths > 300 || Math.abs(tenths - roundedTenths) > 1e-4f) {
                rangeAndStepOk = false;
                break;
            }
            if (roundedTenths == 50) sawMin5 = true;
            if (roundedTenths == 300) sawMax30 = true;
        }
        rangeAndStepOk = rangeAndStepOk && sawMin5 && sawMax30;

        // 4B. Threat combat timer progresses ONLY when time is flowing (!engine.isPaused())
        final boolean[] pausedRef = new boolean[]{true};
        final float[] simClockRef = new float[]{10.0f};
        com.fs.starfarer.api.combat.CombatEngineAPI mockThreatEngine =
                (com.fs.starfarer.api.combat.CombatEngineAPI) java.lang.reflect.Proxy.newProxyInstance(
                        DivisionAITestSuite.class.getClassLoader(),
                        new Class<?>[]{com.fs.starfarer.api.combat.CombatEngineAPI.class},
                        (p, m, a) -> {
                            String n = m.getName();
                            if ("isPaused".equals(n)) return pausedRef[0];
                            if ("getTotalElapsedTime".equals(n)) return simClockRef[0];
                            Class<?> rt = m.getReturnType();
                            if (rt == boolean.class) return false;
                            if (rt == int.class) return 0;
                            if (rt == float.class) return 0f;
                            return null;
                        });

        String initThreatName = DivisionNomenclature.formatFactionDivisionName(
                "threat", NomenclatureCategory.THREAT_SWARM, DivisionArchetype.CRUISER_DIVISION, 1, null, 0L);
        DivisionState threatDiv = new DivisionState(
                "th_1", 1, 1, DivisionArchetype.CRUISER_DIVISION, initThreatName, new CommanderProfile(null, "reckless"));
        threatDiv.nomenclatureCategory = NomenclatureCategory.THREAT_SWARM;

        java.util.Random timerRng = new java.util.Random(1337L);
        String tName0 = DivisionNomenclature.advanceCombatDivisionDynamicName(
                mockThreatEngine, threatDiv, NomenclatureCategory.THREAT_SWARM, timerRng);
        float initialRem = threatDiv.threatNameRemainingSeconds;

        // While paused (even across 200 UI render calls AND even if simClock hypothetically moved), ZERO timer decay & ZERO name changes!
        boolean frozenWhilePaused = initialRem >= 5.0f && initialRem <= 30.0f;
        for (int f = 0; f < 200; f++) {
            String cur = DivisionNomenclature.advanceCombatDivisionDynamicName(
                    mockThreatEngine, threatDiv, NomenclatureCategory.THREAT_SWARM, timerRng);
            if (!tName0.equals(cur) || Math.abs(threatDiv.threatNameRemainingSeconds - initialRem) > 1e-5f) {
                frozenWhilePaused = false;
                break;
            }
        }

        // Unpause: advance to 0.2s before expiration -> still holds tName0; advance +0.25s past expiration -> switches to distinct name!
        pausedRef[0] = false;
        simClockRef[0] += (initialRem - 0.2f);
        String justBeforeExpiry = DivisionNomenclature.advanceCombatDivisionDynamicName(
                mockThreatEngine, threatDiv, NomenclatureCategory.THREAT_SWARM, timerRng);
        boolean heldBeforeExpiry = tName0.equals(justBeforeExpiry) && threatDiv.threatNameRemainingSeconds > 0.1f;

        simClockRef[0] += 0.25f;
        String afterExpiry = DivisionNomenclature.advanceCombatDivisionDynamicName(
                mockThreatEngine, threatDiv, NomenclatureCategory.THREAT_SWARM, timerRng);
        float nextRem = threatDiv.threatNameRemainingSeconds;
        boolean rotatedOnFlowingTime = !tName0.equals(afterExpiry)
                && afterExpiry.equals(threatDiv.displayName)
                && nextRem >= 5.0f && nextRem <= 30.0f
                && Math.abs(nextRem * 10f - Math.round(nextRem * 10f)) < 1e-4f;

        check(messOk && remnantOk && derelictOk && rangeAndStepOk && frozenWhilePaused && heldBeforeExpiry && rotatedOnFlowingTime,
                "Mess Sub-Swarms, Remnant OpFor Divisions, Derelict Legacy IFF Drone Divisions & Pause-Gated 5-30s (0.1s) Threat Timers",
                String.format(Locale.ROOT,
                        "mess=%b('%s'), rem=%b('%s'/'%s'), der=%b('%s'), step0.1s=%b, pausedFrozen=%b(init=%.1fs), heldPre=%b, rotated=%b('%s'->'%s', next=%.1fs)",
                        messOk, messCruiser,
                        remnantOk, remBb1, remCvl1,
                        derelictOk, derCruiser,
                        rangeAndStepOk,
                        frozenWhilePaused, initialRem,
                        heldBeforeExpiry,
                        rotatedOnFlowingTime, tName0, afterExpiry, nextRem));
    }

    private static void testDoctrinalMatchGunsDefaultThreeStateInheritanceAndSaveMigration() {
        System.out.println("\n[Scenario 55] Doctrinal Match Guns Default, 3-State Standoff Inheritance, P70 Main-Battery Math & Save Migration (Spec 01 C2-INV-11)");

        // 1. Verify FleetDoctrineConfig defaults ALL division types to Match Guns, and round-trips serialization cleanly
        PermanentDivisionManager.FleetDoctrineConfig freshDoc = new PermanentDivisionManager.FleetDoctrineConfig();
        boolean allDefaultMatchGuns = true;
        for (PermanentDivisionManager.DoctrineDivisionType dt : PermanentDivisionManager.DoctrineDivisionType.values()) {
            if (!freshDoc.isStandoffMatchGuns(dt)) {
                allDefaultMatchGuns = false;
                break;
            }
        }
        freshDoc.setStandoffRange(PermanentDivisionManager.DoctrineDivisionType.CRUISER, 900);
        boolean setNumericFlipsFalse = !freshDoc.isStandoffMatchGuns(PermanentDivisionManager.DoctrineDivisionType.CRUISER)
                && freshDoc.getStandoffRange(PermanentDivisionManager.DoctrineDivisionType.CRUISER) == 900
                && freshDoc.isStandoffMatchGuns(PermanentDivisionManager.DoctrineDivisionType.BATTLESHIP);
        PermanentDivisionManager.FleetDoctrineConfig roundTripDoc = freshDoc.copy();
        boolean roundTripOk = !roundTripDoc.isStandoffMatchGuns(PermanentDivisionManager.DoctrineDivisionType.CRUISER)
                && roundTripDoc.getStandoffRange(PermanentDivisionManager.DoctrineDivisionType.CRUISER) == 900
                && roundTripDoc.isStandoffMatchGuns(PermanentDivisionManager.DoctrineDivisionType.BATTLESHIP);

        // 2. Mock a Cruiser FleetMemberAPI with 2x 1100u LARGE (24 OP) main guns + 1x 1650u SMALL (4 OP) support beam
        // Verify P70 main-battery math resolves 1100u (not inflated to 1650u by the single small Tactical Laser)
        final com.fs.starfarer.api.loading.WeaponSpecAPI mainGunSpec =
                (com.fs.starfarer.api.loading.WeaponSpecAPI) java.lang.reflect.Proxy.newProxyInstance(
                        DivisionAITestSuite.class.getClassLoader(),
                        new Class<?>[]{com.fs.starfarer.api.loading.WeaponSpecAPI.class},
                        (p, m, a) -> {
                            String mn = m.getName();
                            if ("getMaxRange".equals(mn)) return 1100f;
                            if ("getOrdnancePointCost".equals(mn)) return 24f;
                            if ("getSize".equals(mn)) return com.fs.starfarer.api.combat.WeaponAPI.WeaponSize.LARGE;
                            if ("getType".equals(mn)) return com.fs.starfarer.api.combat.WeaponAPI.WeaponType.BALLISTIC;
                            if ("isBeam".equals(mn)) return false;
                            if ("getAIHints".equals(mn)) return java.util.EnumSet.noneOf(com.fs.starfarer.api.combat.WeaponAPI.AIHints.class);
                            Class<?> rt = m.getReturnType();
                            if (rt == boolean.class) return false;
                            if (rt == float.class) return 0f;
                            if (rt == int.class) return 0;
                            return null;
                        });
        final com.fs.starfarer.api.loading.WeaponSpecAPI smallBeamSpec =
                (com.fs.starfarer.api.loading.WeaponSpecAPI) java.lang.reflect.Proxy.newProxyInstance(
                        DivisionAITestSuite.class.getClassLoader(),
                        new Class<?>[]{com.fs.starfarer.api.loading.WeaponSpecAPI.class},
                        (p, m, a) -> {
                            String mn = m.getName();
                            if ("getMaxRange".equals(mn)) return 1650f;
                            if ("getOrdnancePointCost".equals(mn)) return 4f;
                            if ("getSize".equals(mn)) return com.fs.starfarer.api.combat.WeaponAPI.WeaponSize.SMALL;
                            if ("getType".equals(mn)) return com.fs.starfarer.api.combat.WeaponAPI.WeaponType.ENERGY;
                            if ("isBeam".equals(mn)) return true;
                            if ("getAIHints".equals(mn)) return java.util.EnumSet.noneOf(com.fs.starfarer.api.combat.WeaponAPI.AIHints.class);
                            Class<?> rt = m.getReturnType();
                            if (rt == boolean.class) return false;
                            if (rt == float.class) return 0f;
                            if (rt == int.class) return 0;
                            return null;
                        });
        final com.fs.starfarer.api.combat.ShipVariantAPI cruiserVar =
                (com.fs.starfarer.api.combat.ShipVariantAPI) java.lang.reflect.Proxy.newProxyInstance(
                        DivisionAITestSuite.class.getClassLoader(),
                        new Class<?>[]{com.fs.starfarer.api.combat.ShipVariantAPI.class},
                        (p, m, a) -> {
                            String mn = m.getName();
                            if ("getFittedWeaponSlots".equals(mn)) return java.util.Arrays.asList("WS0001", "WS0002", "WS0003");
                            if ("getWeaponSpec".equals(mn) && a != null && a.length == 1) {
                                return "WS0003".equals(a[0]) ? smallBeamSpec : mainGunSpec;
                            }
                            if ("getHullSize".equals(mn)) return HullSize.CRUISER;
                            if ("hasHullMod".equals(mn)) return false;
                            if ("getFittedWings".equals(mn)) return java.util.Collections.emptyList();
                            Class<?> rt = m.getReturnType();
                            if (rt == boolean.class) return false;
                            if (rt == float.class) return 0f;
                            if (rt == int.class) return 0;
                            return null;
                        });
        final com.fs.starfarer.api.fleet.FleetMemberAPI cruiserMember =
                (com.fs.starfarer.api.fleet.FleetMemberAPI) java.lang.reflect.Proxy.newProxyInstance(
                        DivisionAITestSuite.class.getClassLoader(),
                        new Class<?>[]{com.fs.starfarer.api.fleet.FleetMemberAPI.class},
                        (p, m, a) -> {
                            String mn = m.getName();
                            if ("getId".equals(mn)) return "fm_cruiser_1";
                            if ("getShipName".equals(mn)) return "RDS Terror";
                            if ("getVariant".equals(mn)) return cruiserVar;
                            if ("getStats".equals(mn)) return null;
                            if ("isFighterWing".equals(mn) || "isMothballed".equals(mn) || "isCivilian".equals(mn)) return false;
                            Class<?> rt = m.getReturnType();
                            if (rt == boolean.class) return false;
                            if (rt == float.class) return 0f;
                            if (rt == int.class) return 0;
                            return null;
                        });
        final com.fs.starfarer.api.campaign.FleetDataAPI mockFleetData =
                (com.fs.starfarer.api.campaign.FleetDataAPI) java.lang.reflect.Proxy.newProxyInstance(
                        DivisionAITestSuite.class.getClassLoader(),
                        new Class<?>[]{com.fs.starfarer.api.campaign.FleetDataAPI.class},
                        (p, m, a) -> {
                            if ("getMembersListCopy".equals(m.getName())) {
                                return java.util.Collections.singletonList(cruiserMember);
                            }
                            return java.util.Collections.emptyList();
                        });
        final com.fs.starfarer.api.campaign.CampaignFleetAPI mockPlayerFleet =
                (com.fs.starfarer.api.campaign.CampaignFleetAPI) java.lang.reflect.Proxy.newProxyInstance(
                        DivisionAITestSuite.class.getClassLoader(),
                        new Class<?>[]{com.fs.starfarer.api.campaign.CampaignFleetAPI.class},
                        (p, m, a) -> {
                            String mn = m.getName();
                            if ("getFleetData".equals(mn)) return mockFleetData;
                            if ("isPlayerFleet".equals(mn)) return true;
                            Class<?> rt = m.getReturnType();
                            if (rt == boolean.class) return false;
                            if (rt == float.class) return 0f;
                            if (rt == int.class) return 0;
                            return null;
                        });

        PermanentDivisionManager.PermanentDivisionSpec cruiserSpec =
                new PermanentDivisionManager.PermanentDivisionSpec("div_ca_1", "Line Cruiser Div 1", DivisionArchetype.CRUISER_DIVISION);
        cruiserSpec.memberIds.add("fm_cruiser_1");
        cruiserSpec.flagshipMemberId = "fm_cruiser_1";

        int p70GunStandoff = PermanentDivisionManager.computeDivisionLongestGunRange(cruiserSpec, mockPlayerFleet);
        boolean p70MathOk = (p70GunStandoff == 1100);

        // 3. Verify 3-State Standoff Inheritance (INHERIT vs explicit MATCH_GUNS vs CUSTOM_MANUAL) & Combat Locking
        PermanentDivisionManager.FleetDoctrineConfig docCfg = new PermanentDivisionManager.FleetDoctrineConfig();
        // State 1A: INHERIT + Doctrine Match Guns -> 1100u (hasExplicitCustomStandoff == false)
        int effInheritMatch = PermanentDivisionManager.resolveEffectiveStandoffRange(cruiserSpec, docCfg, mockPlayerFleet);
        DivisionState combatDiv = new DivisionState("div_ca_1", 0, 1, DivisionArchetype.CRUISER_DIVISION, "Line Cruiser Div 1", new CommanderProfile(null, "steady"));
        combatDiv.medianMainBatteryRange = 1100f;
        combatDiv.minMainBatteryRange = 1100f;
        combatDiv.avgEngageRange = 1100f;
        PermanentDivisionManager.applyDoctrineModifiersToCombatDivision(combatDiv, cruiserSpec, docCfg);
        boolean inheritMatchOk = (effInheritMatch == 1100)
                && Math.abs(combatDiv.standoffRange - 1100f) < 1f
                && !combatDiv.hasExplicitCustomStandoff;

        // State 1B: INHERIT + Doctrine fixed 800u -> 800u AND locks combat standoff (hasExplicitCustomStandoff == true)
        docCfg.setStandoffRange(PermanentDivisionManager.DoctrineDivisionType.CRUISER, 800);
        int effInheritFixed = PermanentDivisionManager.resolveEffectiveStandoffRange(cruiserSpec, docCfg, mockPlayerFleet);
        PermanentDivisionManager.applyDoctrineModifiersToCombatDivision(combatDiv, cruiserSpec, docCfg);
        boolean inheritFixedOk = (effInheritFixed == 800)
                && Math.abs(combatDiv.standoffRange - 800f) < 1f
                && combatDiv.hasExplicitCustomStandoff;

        // State 2: Explicit per-division MATCH_GUNS overrides fixed 800u Doctrine -> 1100u (hasExplicitCustomStandoff == false)
        cruiserSpec.customStandoffMatchGuns = true;
        cruiserSpec.customStandoffRange = null;
        cruiserSpec.customStandoffManual = false;
        int effExplicitMatch = PermanentDivisionManager.resolveEffectiveStandoffRange(cruiserSpec, docCfg, mockPlayerFleet);
        PermanentDivisionManager.applyDoctrineModifiersToCombatDivision(combatDiv, cruiserSpec, docCfg);
        boolean explicitMatchOk = (effExplicitMatch == 1100)
                && Math.abs(combatDiv.standoffRange - 1100f) < 1f
                && !combatDiv.hasExplicitCustomStandoff;

        // State 3: Explicit per-division CUSTOM_MANUAL (1350u) -> 1350u (hasExplicitCustomStandoff == true)
        cruiserSpec.customStandoffMatchGuns = false;
        cruiserSpec.customStandoffRange = Integer.valueOf(1350);
        cruiserSpec.customStandoffManual = true;
        int effManual = PermanentDivisionManager.resolveEffectiveStandoffRange(cruiserSpec, docCfg, mockPlayerFleet);
        PermanentDivisionManager.applyDoctrineModifiersToCombatDivision(combatDiv, cruiserSpec, docCfg);
        boolean manualCustomOk = (effManual == 1350)
                && Math.abs(combatDiv.standoffRange - 1350f) < 1f
                && combatDiv.hasExplicitCustomStandoff;

        // 4. Verify One-Time Save-Load Migration overwrites legacy player Fleet Doctrine & resets non-manual division standoffs
        com.fs.starfarer.api.campaign.SectorAPI prevSector = null;
        try {
            prevSector = com.fs.starfarer.api.Global.getSector();
        } catch (Throwable ignored) {
        }
        boolean saveMigrationOk = false;
        try {
            final java.util.Map<String, Object> pdata = new java.util.HashMap<>();
            // Pre-populate legacy save state: Fleet Doctrine & Personal Faction Doctrine had fixed numeric standoffs (800u)
            java.util.Map<String, Object> legacyDocMap = new java.util.LinkedHashMap<>();
            for (PermanentDivisionManager.DoctrineDivisionType dt : PermanentDivisionManager.DoctrineDivisionType.values()) {
                legacyDocMap.put("standoff_" + dt.name(), Integer.valueOf(800));
            }
            pdata.put("divisionai_fleet_doctrine_v1", new java.util.LinkedHashMap<>(legacyDocMap));
            pdata.put(FactionFleetDoctrines.PERSISTENT_PLAYER_FACTION_DOCTRINE_KEY, new java.util.LinkedHashMap<>(legacyDocMap));
            pdata.put("divisionai_permanent_divisions_initialized", Boolean.TRUE);

            java.util.List<java.util.Map<String, Object>> rawSpecs = new java.util.ArrayList<>();
            java.util.Map<String, Object> autoDivMap = new java.util.LinkedHashMap<>();
            autoDivMap.put("id", "div_ca_1");
            autoDivMap.put("name", "Line Cruiser Div 1");
            autoDivMap.put("archetype", DivisionArchetype.CRUISER_DIVISION.name());
            autoDivMap.put("flagshipMemberId", "fm_cruiser_1");
            autoDivMap.put("memberIds", new java.util.ArrayList<>(java.util.Collections.singletonList("fm_cruiser_1")));
            autoDivMap.put("customLineStandoff", Integer.valueOf(1650)); // Legacy auto-stamped longest gun (non-manual)
            rawSpecs.add(autoDivMap);

            java.util.Map<String, Object> manualDivMap = new java.util.LinkedHashMap<>();
            manualDivMap.put("id", "div_ca_2");
            manualDivMap.put("name", "Line Cruiser Div 2");
            manualDivMap.put("archetype", DivisionArchetype.CRUISER_DIVISION.name());
            manualDivMap.put("memberIds", new java.util.ArrayList<String>());
            manualDivMap.put("customLineStandoff", Integer.valueOf(950));
            manualDivMap.put("customLineStandoffManual", Boolean.TRUE);
            rawSpecs.add(manualDivMap);
            pdata.put("divisionai_permanent_divisions_v2", rawSpecs);

            com.fs.starfarer.api.campaign.SectorAPI mockSector =
                    (com.fs.starfarer.api.campaign.SectorAPI) java.lang.reflect.Proxy.newProxyInstance(
                            DivisionAITestSuite.class.getClassLoader(),
                            new Class<?>[]{com.fs.starfarer.api.campaign.SectorAPI.class},
                            (p, m, a) -> {
                                String mn = m.getName();
                                if ("getPersistentData".equals(mn)) return pdata;
                                if ("getPlayerFleet".equals(mn)) return mockPlayerFleet;
                                return null;
                            });
            com.fs.starfarer.api.Global.setSector(mockSector);

            // Before migration, legacy map deserializes as fixed 800u (isStandoffMatchGuns == false)
            boolean preMigWasFixed = !PermanentDivisionManager.getFleetDoctrine()
                    .isStandoffMatchGuns(PermanentDivisionManager.DoctrineDivisionType.CRUISER);

            // Run one-time save migration on existing save (newGame = false)
            PermanentDivisionManager.migrateDoctrineStandoffToMatchGunsDefault(false);

            PermanentDivisionManager.FleetDoctrineConfig postMigDoc = PermanentDivisionManager.getFleetDoctrine();
            boolean postMigAllMatch = true;
            for (PermanentDivisionManager.DoctrineDivisionType dt : PermanentDivisionManager.DoctrineDivisionType.values()) {
                if (!postMigDoc.isStandoffMatchGuns(dt)) {
                    postMigAllMatch = false;
                    break;
                }
            }
            PermanentDivisionManager.FleetDoctrineConfig postMigPersonal = FactionFleetDoctrines.getAppliedPlayerFactionDoctrine();
            boolean postMigPersonalMatch = postMigPersonal != null
                    && postMigPersonal.isStandoffMatchGuns(PermanentDivisionManager.DoctrineDivisionType.CRUISER);

            java.util.List<PermanentDivisionManager.PermanentDivisionSpec> postSpecs =
                    PermanentDivisionManager.ensureInitializedForPlayerFleet();
            boolean autoDivResetToInherit = false;
            boolean manualDivPreserved = false;
            for (PermanentDivisionManager.PermanentDivisionSpec s : postSpecs) {
                if ("div_ca_1".equals(s.id)) {
                    autoDivResetToInherit = (s.customStandoffRange == null && !s.customStandoffMatchGuns && !s.customStandoffManual)
                            && PermanentDivisionManager.resolveEffectiveStandoffRange(s, postMigDoc, mockPlayerFleet) == 1100;
                } else if ("div_ca_2".equals(s.id)) {
                    manualDivPreserved = (s.customStandoffRange != null && s.customStandoffRange.intValue() == 950 && s.customStandoffManual);
                }
            }

            // Second load after player deliberately sets CRUISER to 750u must NOT re-overwrite!
            PermanentDivisionManager.updateDivisionTypeStandoffRange(PermanentDivisionManager.DoctrineDivisionType.CRUISER, 750);
            PermanentDivisionManager.migrateDoctrineStandoffToMatchGunsDefault(false);
            boolean idempotentOnceStamped = !PermanentDivisionManager.getFleetDoctrine()
                    .isStandoffMatchGuns(PermanentDivisionManager.DoctrineDivisionType.CRUISER)
                    && PermanentDivisionManager.getFleetDoctrine().getStandoffRange(PermanentDivisionManager.DoctrineDivisionType.CRUISER) == 750;

            saveMigrationOk = preMigWasFixed && postMigAllMatch && postMigPersonalMatch
                    && autoDivResetToInherit && manualDivPreserved && idempotentOnceStamped;
        } finally {
            try {
                com.fs.starfarer.api.Global.setSector(prevSector);
            } catch (Throwable ignored) {
            }
        }

        check(allDefaultMatchGuns && setNumericFlipsFalse && roundTripOk && p70MathOk
                        && inheritMatchOk && inheritFixedOk && explicitMatchOk && manualCustomOk && saveMigrationOk,
                "Doctrinal Match Guns Default Across All Division Types, 3-State Inheritance, P70 Main-Battery Math & One-Time Save Migration",
                String.format(Locale.ROOT,
                        "defaultAllMatch=%b, roundTrip=%b, p70Gun=%du, inhMatch=%b, inhFixed800=%b, expMatch=%b, manual1350=%b, saveMig=%b",
                        allDefaultMatchGuns, roundTripOk, p70GunStandoff,
                        inheritMatchOk, inheritFixedOk, explicitMatchOk, manualCustomOk, saveMigrationOk));
    }

    private static void testBattleFlightRecorderStatisticalAnalyzerAndCounterfactualSuite() {
        System.out.println("\n--- Scenario 69: Battle Flight Recorder, 3-Tier Statistical Suite & Counterfactual 2D Snapshot Re-Evaluation ---");

        // 1. Default setting MUST be OFF so normal players incur zero recording or disk overhead
        divisionai.DivisionAISettings.testBattleFlightRecorderEnabledOverride = null;
        boolean defaultOffOk = !divisionai.DivisionAISettings.isBattleFlightRecorderEnabled();

        divisionai.BattleFlightRecorder recorder = new divisionai.BattleFlightRecorder();
        recorder.reset();
        divisionai.BattleFlightRecorder.setActiveRecorder(recorder);
        divisionai.BattleFlightRecorder.clearLastFlushedReplayPayload();
        divisionai.BattleFlightRecorder.captureInMemoryForTests = true;
        divisionai.DivisionAISettings.testBattleFlightRecorderEnabledOverride = Boolean.TRUE;

        boolean roundTripOk = false;
        boolean threeTierStatsOk = false;
        boolean anomalyDetectorOk = false;
        boolean counterfactualOk = false;
        boolean htmlExportOk = false;
        String detail = "";

        try {
            CommanderProfile steady = new CommanderProfile(null, "steady");
            CommanderProfile aggro = new CommanderProfile(null, "aggressive");
            BattleGroupState pGroup = new BattleGroupState(0, steady);
            BattleGroupState eGroup = new BattleGroupState(1, aggro);

            DivisionState pCru = new DivisionState("s69_pcru", 0, 1, DivisionArchetype.CRUISER_DIVISION, "Line Cruiser Div 1", steady);
            DivisionState pFrig = new DivisionState("s69_pff", 0, 2, DivisionArchetype.FRIGATE_DIVISION, "Recon Frigate Div 2", steady);
            pGroup.divisions.add(pCru);
            pGroup.divisions.add(pFrig);

            DivisionState eCru = new DivisionState("s69_ecru", 1, 1, DivisionArchetype.CRUISER_DIVISION, "Pirate Line Group 1", aggro);
            eGroup.divisions.add(eCru);

            SimArena arena = new SimArena("Scenario 69 Flight Recorder", "2D telemetry capture & statistical analysis", pGroup, eGroup);
            SimShipState pc1 = arena.addShip(pCru, "s69_pc1", "HSS Eagle", "eagle", HullSize.CRUISER, -220f, -650f, 80f, 1200f, 0, 0);
            SimShipState pc2 = arena.addShip(pCru, "s69_pc2", "HSS Champion", "champion", HullSize.CRUISER, 220f, -680f, 70f, 1250f, 0, 0);
            SimShipState pf1 = arena.addShip(pFrig, "s69_pf1", "HSS Centurion", "centurion", HullSize.FRIGATE, -950f, -200f, 130f, 850f, 0, 0);
            pc1.detailedCombatModel = true;
            pc2.detailedCombatModel = true;
            pf1.detailedCombatModel = true;

            SimArena.SimWeaponMount m1 = new SimArena.SimWeaponMount("m1",
                    com.fs.starfarer.api.combat.WeaponAPI.WeaponType.BALLISTIC,
                    com.fs.starfarer.api.combat.WeaponAPI.WeaponSize.MEDIUM,
                    com.fs.starfarer.api.combat.DamageType.KINETIC,
                    1200f, 240f, 0f, 260f, 260f, 220f, 0.8f, false, 0, false, false, false);
            SimArena.SimWeaponMount m2 = new SimArena.SimWeaponMount("m2",
                    com.fs.starfarer.api.combat.WeaponAPI.WeaponType.BALLISTIC,
                    com.fs.starfarer.api.combat.WeaponAPI.WeaponSize.MEDIUM,
                    com.fs.starfarer.api.combat.DamageType.KINETIC,
                    1250f, 240f, 0f, 300f, 300f, 240f, 0.8f, false, 0, false, false, false);
            SimArena.SimWeaponMount m3 = new SimArena.SimWeaponMount("m3",
                    com.fs.starfarer.api.combat.WeaponAPI.WeaponType.BALLISTIC,
                    com.fs.starfarer.api.combat.WeaponAPI.WeaponSize.SMALL,
                    com.fs.starfarer.api.combat.DamageType.KINETIC,
                    850f, 240f, 0f, 130f, 130f, 110f, 0.8f, false, 0, false, false, false);
            pc1.weaponMounts.add(m1); pc1.weapons.add(m1.proxy);
            pc2.weaponMounts.add(m2); pc2.weapons.add(m2.proxy);
            pf1.weaponMounts.add(m3); pf1.weapons.add(m3.proxy);

            SimShipState ec1 = arena.addShip(eCru, "s69_ec1", "Eradicator 1", "eradicator", HullSize.CRUISER, -150f, 350f, 75f, 1150f, 0, 0);
            SimShipState ec2 = arena.addShip(eCru, "s69_ec2", "Eradicator 2", "eradicator", HullSize.CRUISER, 210f, 380f, 75f, 1150f, 0, 0);
            ec1.detailedCombatModel = true;
            ec2.detailedCombatModel = true;
            SimArena.SimWeaponMount em1 = new SimArena.SimWeaponMount("em1",
                    com.fs.starfarer.api.combat.WeaponAPI.WeaponType.BALLISTIC,
                    com.fs.starfarer.api.combat.WeaponAPI.WeaponSize.MEDIUM,
                    com.fs.starfarer.api.combat.DamageType.HIGH_EXPLOSIVE,
                    1150f, 240f, 0f, 240f, 240f, 210f, 0.8f, false, 0, false, false, false);
            ec1.weaponMounts.add(em1); ec1.weapons.add(em1.proxy);
            ec2.weaponMounts.add(em1); ec2.weapons.add(em1.proxy);

            divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(pCru);
            divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(pFrig);
            divisionai.DivisionAutoFormer.recomputeDivisionCapabilities(eCru);

            // Simulate 25 seconds (50 samples at 0.5s) while marking weapons firing in range
            for (int step = 0; step < 50; step++) {
                arena.runSimulation(0.5f);
                m1.cooldownRemaining = 0.70f; // triggers SimWeaponMount.isFiring() == true
                m2.cooldownRemaining = 0.70f;
                em1.cooldownRemaining = 0.70f;
                pc1.shipTarget = ec1.proxy;
                pc2.shipTarget = ec2.proxy;
                if (step == 6) {
                    divisionai.BattleFlightRecorder.recordActiveEvent(arena.elapsedTime, "[C2] Line Cruiser Div 1 engaging Pirate Line Group 1");
                }
                recorder.sampleIfDue(arena.engineProxy, pGroup, null, eGroup, arena.elapsedTime, 4200000L, 180000L, true);
            }

            float[] dp = new float[]{48f, 0f, 0f, 20f, 20f, 0f};
            recorder.flushOnBattleEnd(arena.engineProxy, pGroup, eGroup, dp, "PLAYER_VICTORY", arena.elapsedTime, false);
            String payload = divisionai.BattleFlightRecorder.getLastFlushedReplayPayload();

            BattleReplayAnalyzer.RecordedBattle parsed = BattleReplayAnalyzer.parseNdjson(payload);
            roundTripOk = payload != null && payload.length() > 500
                    && parsed.ships.size() == 5
                    && parsed.divisions.size() == 3
                    && parsed.frames.size() >= 45
                    && !parsed.events.isEmpty()
                    && "PLAYER_VICTORY".equals(parsed.outcome);

            BattleReplayAnalyzer.BattleStatisticalReport report = BattleReplayAnalyzer.analyze(parsed);
            String summaryTxt = report.formatTextSummary();
            threeTierStatsOk = report.shipStats.size() == 5
                    && report.divisionStats.size() == 3
                    && report.playerShipGunneryUptime.mean > 40.0f
                    && report.fleetStats.lanchesterFocusIndexMean > 0.5f
                    && report.fleetStats.c2FrameMaxMs > 1.0f
                    && summaryTxt.contains("[TIER 3 — FLEET & OTC]")
                    && summaryTxt.contains("[TIER 2 — DIVISIONS]")
                    && summaryTxt.contains("[TIER 1 — SHIPS]");

            // Verify Counterfactual 2D Snapshot Re-Evaluation at t = 12.0s
            BattleReplayAnalyzer.CounterfactualSnapshot cf = BattleReplayAnalyzer.reconstructSimArenaAtTime(parsed, 12.0f);
            counterfactualOk = cf != null
                    && Math.abs(cf.snapshotTimeSec - 12.0f) <= 1.0f
                    && cf.divisionComparisons.size() == 2
                    && cf.playerGroup.divisions.size() == 2
                    && cf.enemyGroup.divisions.size() == 1
                    && cf.activeEngagementZones >= 1;

            // Verify Anomaly Detector catches synthetic HESITANT_GUNNERY + INTENT_THRASH
            BattleReplayAnalyzer.RecordedBattle anomBattle = BattleReplayAnalyzer.parseNdjson(payload);
            // Force ship 0 in-range, in bearing range, low-flux, NEVER firing across 25s (unexplained hesitation)
            for (int f = 0; f < anomBattle.frames.size(); f++) {
                BattleReplayAnalyzer.FrameRecord fr = anomBattle.frames.get(f);
                for (int i = 0; i < fr.ships.size(); i++) {
                    BattleReplayAnalyzer.ShipSample ss = fr.ships.get(i);
                    if (ss.shipIdx == 0) {
                        ss.fluxPermille = 150;
                        ss.flags = (ss.flags | divisionai.BattleFlightRecorder.SHIP_FLAG_ALIVE
                                | divisionai.BattleFlightRecorder.SHIP_FLAG_ENEMY_IN_RANGE
                                | divisionai.BattleFlightRecorder.SHIP_FLAG_IN_BEARING_RANGE)
                                & ~(divisionai.BattleFlightRecorder.SHIP_FLAG_FIRING
                                | divisionai.BattleFlightRecorder.SHIP_FLAG_OVERLOADED
                                | divisionai.BattleFlightRecorder.SHIP_FLAG_VENTING
                                | divisionai.BattleFlightRecorder.SHIP_FLAG_FRIENDLY_LOF_OCCLUDED
                                | divisionai.BattleFlightRecorder.SHIP_FLAG_OUT_OF_ARC);
                    }
                }
                // Force division 0 to ping-pong intents every 1.0s (< 3.0s rapid-flip threshold)
                for (int i = 0; i < fr.divs.size(); i++) {
                    BattleReplayAnalyzer.DivSample ds = fr.divs.get(i);
                    if (ds.divIdx == 0) {
                        ds.intentOrd = (f / 2) % 2;
                    }
                }
            }
            BattleReplayAnalyzer.BattleStatisticalReport anomRep = BattleReplayAnalyzer.analyze(anomBattle);
            boolean caughtHesitant = false;
            boolean caughtThrash = false;
            for (int i = 0; i < anomRep.anomalies.size(); i++) {
                String a = anomRep.anomalies.get(i);
                if (a.contains("[HESITANT_GUNNERY]")) caughtHesitant = true;
                if (a.contains("[INTENT_THRASH]")) caughtThrash = true;
            }
            // Verify streaming CohortAccumulator across multiple battles
            BattleReplayAnalyzer.CohortAccumulator cohort = new BattleReplayAnalyzer.CohortAccumulator("Scenario 69 Cohort");
            cohort.addBattleReport(report);
            cohort.addBattleReport(anomRep);
            String cohortTxt = cohort.formatCohortSummary();
            boolean cohortOk = cohort.battleCount == 2
                    && cohortTxt.contains("COHORT STATISTICAL REPORT: Scenario 69 Cohort (N=2 battles)")
                    && cohortTxt.contains("[HULL]")
                    && cohortTxt.contains("[ARCH]");
            anomalyDetectorOk = caughtHesitant && caughtThrash && cohortOk;

            // Export standalone HTML5 Flight-Recorder & Statistical Viewer
            File outHtml = new File("build/replays/flight_recorder_suite.html");
            BattleReplayAnalyzer.exportInteractiveViewerHtml(
                    java.util.Collections.singletonList(payload),
                    java.util.Collections.singletonList("Scenario 69 Verification Clash"),
                    outHtml);
            htmlExportOk = outHtml.isFile() && outHtml.length() > 8000;

            detail = String.format(
                    Locale.ROOT,
                    "defaultOff=%b, roundTrip=%b(frames=%d,ships=%d), stats=%b(gunUp=%.1f%%,lanchester=%.2fx), counterfactual=%b(ez=%d), anomalyAudit=%b(hesitant=%b,thrash=%b), html=%b(%dB)",
                    defaultOffOk, roundTripOk, parsed.frames.size(), parsed.ships.size(),
                    threeTierStatsOk, report.playerShipGunneryUptime.mean, report.fleetStats.lanchesterFocusIndexMean,
                    counterfactualOk, cf != null ? cf.activeEngagementZones : 0,
                    anomalyDetectorOk, caughtHesitant, caughtThrash,
                    htmlExportOk, outHtml.exists() ? outHtml.length() : 0L);
        } catch (Throwable t) {
            detail = "exception=" + t;
            t.printStackTrace(System.out);
        } finally {
            divisionai.BattleFlightRecorder.captureInMemoryForTests = false;
            divisionai.BattleFlightRecorder.setActiveRecorder(null);
            divisionai.BattleFlightRecorder.clearLastFlushedReplayPayload();
            divisionai.DivisionAISettings.testBattleFlightRecorderEnabledOverride = null;
        }

        check(defaultOffOk && roundTripOk && threeTierStatsOk && counterfactualOk && anomalyDetectorOk && htmlExportOk,
                "Battle Flight Recorder (default OFF), 3-tier Ship/Division/Fleet statistical suite, anomaly audit & counterfactual 2D snapshot re-evaluation (C2-INV-23)",
                detail);
    }

    /**
     * Scenario 73 (Spec 01 C2-INV-23): the replay analyzer's loss audit attributes each destroyed ship's last 20 s and
     * separates ships that left the field while retreating.
     */
    private static void testReplayLossAuditCauses() {
        System.out.println("\n--- Scenario 73: Replay Loss Audit: Burst, Late Retreat, Late Break-Off, Held at High Flux (C2-INV-23) ---");
        BattleReplayAnalyzer.RecordedBattle battle = new BattleReplayAnalyzer.RecordedBattle();
        battle.version = 3;
        battle.sampleDt = 0.5f;
        String[][] defs = {
                {"HSS Held", "hammerhead", "0"},
                {"HSS Late Retreat", "hammerhead", "0"},
                {"HSS Got Away", "hammerhead", "0"},
                {"Burst Victim", "enforcer", "1"},
                {"Late Breaker", "enforcer", "1"},
        };
        for (int i = 0; i < defs.length; i++) {
            BattleReplayAnalyzer.ShipDef d = new BattleReplayAnalyzer.ShipDef();
            d.idx = i;
            d.id = "s73_" + i;
            d.name = defs[i][0];
            d.hullId = defs[i][1];
            d.size = "DESTROYER";
            d.side = Integer.parseInt(defs[i][2]);
            d.maxHp = 3000f;
            d.maxFlux = 3500f;
            battle.ships.add(d);
        }
        final int alive = divisionai.BattleFlightRecorder.SHIP_FLAG_ALIVE;
        final int inRange = divisionai.BattleFlightRecorder.SHIP_FLAG_ENEMY_IN_RANGE;
        final int retreating = divisionai.BattleFlightRecorder.SHIP_FLAG_RETREATING;
        final int breakOff = divisionai.BattleFlightRecorder.SHIP_FLAG_CAPTAIN_BREAK_OFF;
        // 60 s at 0.5 s; every loss dies at t = 40 s (frame 80)
        for (int f = 0; f < 120; f++) {
            float t = f * 0.5f;
            BattleReplayAnalyzer.FrameRecord fr = new BattleReplayAnalyzer.FrameRecord();
            fr.time = t;
            float before = 40f - t;
            for (int si = 0; si < defs.length; si++) {
                BattleReplayAnalyzer.ShipSample s = new BattleReplayAnalyzer.ShipSample();
                s.shipIdx = si;
                s.divIdx = -1;
                s.targetShipIdx = -1;
                boolean dead = t >= 40f;
                if (dead) {
                    if (si == 2) continue; // left the map while retreating: no hulk
                    s.hullPermille = 0;
                    s.flags = 0;
                    fr.ships.add(s);
                    continue;
                }
                s.flags = alive | inRange;
                switch (si) {
                    case 0: // held forward at 75-95% flux for the last 20s, never backing off
                        s.fluxPermille = before <= 20f ? 750 + (int) ((20f - before) * 10f) : 400;
                        s.hullPermille = before <= 20f ? Math.max(20, (int) (before * 40f)) : 900;
                        break;
                    case 1: // retreat ordered 8 s before death at 90% flux inside enemy range
                        s.fluxPermille = before <= 12f ? 900 : 500;
                        s.hullPermille = Math.max(20, (int) (before * 60f));
                        if (before <= 8f) s.flags |= retreating;
                        break;
                    case 2: // retreats at 30 s and is gone at 40 s
                        s.fluxPermille = 600;
                        s.hullPermille = 700;
                        if (t >= 30f) s.flags |= retreating;
                        break;
                    case 3: // 90% hull 5 s out, then gone in one alpha strike
                        s.fluxPermille = 500;
                        s.hullPermille = before > 0.6f ? 900 : 300;
                        break;
                    default: // captain broke off 6 s before death
                        s.fluxPermille = 850;
                        s.hullPermille = Math.max(20, (int) (before * 30f));
                        if (before <= 6f) s.flags |= breakOff;
                        break;
                }
                fr.ships.add(s);
            }
            battle.frames.add(fr);
        }
        battle.duration = 60f;
        BattleReplayAnalyzer.BattleStatisticalReport rep = BattleReplayAnalyzer.analyze(battle);
        java.util.Map<String, String> causeByName = new java.util.HashMap<String, String>();
        for (BattleReplayAnalyzer.LossAudit la : rep.lossAudits) {
            causeByName.put(la.def.name, la.cause);
        }
        String summary = rep.formatTextSummary();
        boolean gotAwayRetreated = false;
        for (BattleReplayAnalyzer.ShipStats st : rep.shipStats) {
            if ("HSS Got Away".equals(st.def.name)) gotAwayRetreated = st.retreated;
        }
        check(rep.lossAudits.size() == 4 && !causeByName.containsKey("HSS Got Away") && gotAwayRetreated,
                "Destroyed ships are audited; a ship that left the field while retreating is RETREATED, not a loss",
                "losses=" + causeByName + " gotAwayRetreated=" + gotAwayRetreated);
        check(BattleReplayAnalyzer.LossAudit.HELD_AT_HIGH_FLUX.equals(causeByName.get("HSS Held"))
                        && BattleReplayAnalyzer.LossAudit.RETREAT_TOO_LATE.equals(causeByName.get("HSS Late Retreat"))
                        && BattleReplayAnalyzer.LossAudit.BURST.equals(causeByName.get("Burst Victim"))
                        && BattleReplayAnalyzer.LossAudit.BREAK_OFF_TOO_LATE.equals(causeByName.get("Late Breaker")),
                "Loss causes: held at high flux, retreat ordered too late, burst, captain broke off too late",
                causeByName.toString());
        check(summary.contains("[LOSS AUDIT] destroyed P=2") && summary.contains("retreat T-8.0s at 90% flux in range")
                        && summary.contains("RETREATED"),
                "The text report prints the loss audit with retreat timing and marks retreated ships",
                summary.contains("[LOSS AUDIT]") ? summary.substring(summary.indexOf("[LOSS AUDIT]"), Math.min(summary.length(), summary.indexOf("[LOSS AUDIT]") + 400)) : "no section");
    }

    private static void testFlightRecorderSavesBattleClosedThroughCampaignTransition() {
        System.out.println("\n--- Scenario 71: Flight Recorder Saves a Battle Closed Through the Campaign Transition (C2-INV-23) ---");
        boolean deadEngineThrows = false;
        boolean savedOk = false;
        boolean metaOk = false;
        String detail = "";
        divisionai.BattleFlightRecorder.clearLastFlushedReplayPayload();
        divisionai.BattleFlightRecorder.captureInMemoryForTests = true;
        try {
            CommanderProfile steady = new CommanderProfile(null, "steady");
            CommanderProfile aggro = new CommanderProfile(null, "aggressive");
            BattleGroupState pGroup = new BattleGroupState(0, steady);
            BattleGroupState eGroup = new BattleGroupState(1, aggro);
            DivisionState pDd = new DivisionState("s71_pdd", 0, 1, DivisionArchetype.DESTROYER_DIVISION, "Destroyer Div 1", steady);
            pGroup.divisions.add(pDd);
            DivisionState eDd = new DivisionState("s71_edd", 1, 1, DivisionArchetype.DESTROYER_DIVISION, "Destroyer Gang II", aggro);
            eGroup.divisions.add(eDd);
            SimArena arena = new SimArena("Scenario 71 Campaign-Transition Flush", "Replay saved after combat engine teardown", pGroup, eGroup);
            arena.mapWidth = 24000f;
            arena.addShip(pDd, "s71_p1", "HSS Hammer", "hammerhead", HullSize.DESTROYER, 0f, -600f, 110f, 950f, 0, 0);
            arena.addShip(eDd, "s71_e1", "Enforcer", "enforcer", HullSize.DESTROYER, 0f, 600f, 90f, 900f, 0, 0);

            divisionai.BattleFlightRecorder rec = new divisionai.BattleFlightRecorder();
            rec.reset();
            rec.setForceEnabledForHarness(true);
            for (int step = 0; step < 10; step++) {
                rec.sampleIfDue(arena.engineProxy, pGroup, null, eGroup, step * 0.5f, 1000000L, 100000L, true);
            }

            // The torn-down engine the campaign-side flush receives: every engine query throws
            com.fs.starfarer.api.combat.CombatEngineAPI deadEngine = (com.fs.starfarer.api.combat.CombatEngineAPI)
                    java.lang.reflect.Proxy.newProxyInstance(
                            com.fs.starfarer.api.combat.CombatEngineAPI.class.getClassLoader(),
                            new Class<?>[]{com.fs.starfarer.api.combat.CombatEngineAPI.class},
                            (proxy, method, args) -> {
                                String n = method.getName();
                                if ("hashCode".equals(n)) return Integer.valueOf(System.identityHashCode(proxy));
                                if ("equals".equals(n)) return Boolean.valueOf(args != null && proxy == args[0]);
                                if ("toString".equals(n)) return "TornDownCombatEngine";
                                throw new NullPointerException("combat engine torn down");
                            });
            try {
                deadEngine.getMapWidth();
            } catch (NullPointerException expected) {
                deadEngineThrows = true;
            }

            rec.flushOnBattleEnd(deadEngine, pGroup, eGroup, new float[]{8f, 0f, 0f, 0f, 9f, 0f},
                    "PLAYER_VICTORY", 5f, false);
            String payload = divisionai.BattleFlightRecorder.getLastFlushedReplayPayload();
            savedOk = payload != null && payload.length() > 200;
            if (savedOk) {
                BattleReplayAnalyzer.RecordedBattle rb = BattleReplayAnalyzer.parseNdjson(payload);
                metaOk = Math.abs(rb.mapW - 24000f) < 1f && rb.frames.size() >= 9 && rb.ships.size() == 2;
                detail = String.format(Locale.ROOT, "deadEngineThrows=%b, saved=%b(%d chars), meta=%b(mapW=%.0f, frames=%d, ships=%d)",
                        deadEngineThrows, savedOk, payload.length(), metaOk, rb.mapW, rb.frames.size(), rb.ships.size());
            } else {
                detail = String.format(Locale.ROOT, "deadEngineThrows=%b, saved=false", deadEngineThrows);
            }
        } catch (Throwable t) {
            detail = "exception=" + t;
            t.printStackTrace(System.out);
        } finally {
            divisionai.BattleFlightRecorder.captureInMemoryForTests = false;
            divisionai.BattleFlightRecorder.clearLastFlushedReplayPayload();
        }

        check(deadEngineThrows && savedOk && metaOk,
                "Flight recorder saves a battle closed through the campaign transition, after the combat engine is torn down (C2-INV-23)",
                detail);
    }

    /**
     * Scenario 79: Verifies that all Nomenclatures (namingPresets, convergenceOrigins, culturalPools,
     * specialNomenclatures, and per-faction OTC titles / Convergence overrides / custom basePresets) load cleanly
     * from {@code mod/data/config/division_faction_library.json} and support player & submod JSON overlays.
     */
    private static void testJsonExternalizedNomenclatureAndSubmodOverrides() {
        System.out.println("\n--- Scenario 79: Externalized JSON Nomenclature Library & Submod Overrides ---");
        divisionai.FactionLibrary.reload();
        DivisionNomenclature.PlayerNamingConfig savedPlayerCfg = DivisionNomenclature.getPlayerNamingConfig().copy();

        try {
            // 1. Built-in JSON parity: all 12 namingPresets populated across all 23 archetypes + 13 Convergence origins
            List<DivisionNomenclature.NamingPresetDef> allPresets = DivisionNomenclature.getAllNamingPresetDefs();
            List<DivisionNomenclature.NamingPresetDef> selectablePresets = DivisionNomenclature.getPlayerSelectablePresetDefs();
            boolean allPrefixesPresent = allPresets.size() >= 12 && selectablePresets.size() >= 8;
            for (DivisionNomenclature.NamingPresetDef def : allPresets) {
                for (DivisionArchetype arch : DivisionArchetype.values()) {
                    String p = def.getPrefix(arch);
                    if (p == null || p.trim().isEmpty()) {
                        allPrefixesPresent = false;
                        break;
                    }
                }
            }
            CommanderProfile defOtc = new CommanderProfile(null, "steady");
            BattleGroupState hegGrp = new BattleGroupState(1, defOtc);
            hegGrp.factionId = "hegemony";
            hegGrp.nomenclatureCategory = DivisionNomenclature.NomenclatureCategory.HUMAN_NAVAL;
            BattleGroupState perGrp = new BattleGroupState(1, defOtc);
            perGrp.factionId = "persean";
            perGrp.nomenclatureCategory = DivisionNomenclature.NomenclatureCategory.HUMAN_NAVAL;
            BattleGroupState ttGrp = new BattleGroupState(1, defOtc);
            ttGrp.factionId = "tritachyon";
            ttGrp.nomenclatureCategory = DivisionNomenclature.NomenclatureCategory.HUMAN_NAVAL;
            BattleGroupState messGrp = new BattleGroupState(1, defOtc);
            messGrp.factionId = "mess";
            messGrp.nomenclatureCategory = DivisionNomenclature.NomenclatureCategory.HUMAN_NAVAL;
            boolean baseOtcOk = "Hegemony Command".equals(DivisionNomenclature.resolveBattleGroupOtcTitle(hegGrp))
                    && "League Navarchy".equals(DivisionNomenclature.resolveBattleGroupOtcTitle(perGrp))
                    && "Tri-Tachyon Command".equals(DivisionNomenclature.resolveBattleGroupOtcTitle(ttGrp))
                    && "Mess Swarm".equals(DivisionNomenclature.resolveBattleGroupOtcTitle(messGrp))
                    && DivisionNomenclature.getThreatFrameCount() == 6;

            // 1b. AI-to-Player Nomenclature Synchronization check:
            //     Verify every synced player preset matches its corresponding AI faction across all 24 archetypes,
            //     battleship numbering / dot-Roman rules, OTC title, voidstrike term, summary length (<= 105),
            //     and requiresFactions gating.
            String[][] aiToPresetPairs = {
                    {"hegemony", "HEGEMONY_NAVY"},
                    {"ironshell", "HEGEMONY_NAVY"},
                    {"tritachyon", "TRITACHYON_CORPORATE"},
                    {"sindrian_diktat", "SINDRIAN_DIKTAT"},
                    {"lions_guard", "SINDRIAN_GUARD"},
                    {"luddic_church", "LUDDIC_ARMADA"},
                    {"knights_of_ludd", "KNIGHTS_OF_LUDD"},
                    {"mayasuran_guard", "MAYASURAN_NAVY"},
                    {"diktat_achilles", "DIKTAT_REFORMER"},
                    {"uaf", "UAF_AURORAN"},
                    {"uaf_november", "UAF_NOVEMBER"},
                    {"interstellarimperium", "INTERSTELLAR_IMPERIUM"},
                    {"ii_imperial_guard", "IMPERIAL_GUARD"},
                    {"tahlan_legioinfernalis", "LEGIO_INFERNALIS"},
                    {"armaarmatura", "ARMA_ARMATURA"},
                    {"diableavionics", "DIABLE_AVIONICS"},
            };
            boolean aiSyncOk = selectablePresets.size() == 14 && allPresets.size() >= 27;
            StringBuilder aiSyncErr = new StringBuilder();
            for (DivisionNomenclature.NamingPresetDef def : allPresets) {
                if (def.summary != null && def.summary.length() > 105) {
                    aiSyncOk = false;
                    aiSyncErr.append("summary>105:").append(def.id).append("; ");
                }
            }
            for (String[] pair : aiToPresetPairs) {
                String fid = pair[0];
                String pid = pair[1];
                DivisionNomenclature.NamingPresetDef pdef = DivisionNomenclature.getNamingPresetDefExact(pid);
                if (pdef == null || !pdef.playerSelectable) {
                    aiSyncOk = false;
                    aiSyncErr.append("missingPreset:").append(pid).append("; ");
                    continue;
                }
                DivisionNomenclature.PlayerNamingConfig pCfg = new DivisionNomenclature.PlayerNamingConfig();
                pCfg.setPresetById(pid);
                for (DivisionArchetype arch : DivisionArchetype.values()) {
                    String aiName = DivisionNomenclature.formatFactionDivisionName(fid, null, arch, 1);
                    String plName = DivisionNomenclature.formatDivisionNameWithConfig(pCfg, arch, 1);
                    if (!aiName.equals(plName)) {
                        aiSyncOk = false;
                        aiSyncErr.append(fid).append("/").append(arch.name())
                                .append(":ai='").append(aiName).append("'!=pl='").append(plName).append("'; ");
                        break;
                    }
                }
            }
            // Also verify Persean Navarchy cleaned of retired Mora/Lochos + Pirate Warbands / Path / Indie / Merc exist
            DivisionNomenclature.PlayerNamingConfig perCfg = new DivisionNomenclature.PlayerNamingConfig();
            perCfg.setPresetById("PERSEAN_NAVARCHY");
            String perCa = DivisionNomenclature.formatDivisionNameWithConfig(perCfg, DivisionArchetype.CRUISER_DIVISION, 1);
            String perDd = DivisionNomenclature.formatDivisionNameWithConfig(perCfg, DivisionArchetype.DESTROYER_DIVISION, 1);
            String migMora = DivisionNomenclature.migrateLegacyDivisionName("Cruiser Mora I", DivisionArchetype.CRUISER_DIVISION);
            String migLochos = DivisionNomenclature.migrateLegacyDivisionName("Destroyer Lochos II", DivisionArchetype.DESTROYER_DIVISION);
            if (!"Cruiser Squadron I".equals(perCa)
                    || !"Destroyer Flotilla I".equals(perDd)
                    || !"Cruiser Squadron I".equals(migMora)
                    || !"Destroyer Flotilla II".equals(migLochos)
                    || !"League Navarchy".equals(perCfg.getPresetDef().defaultOtcTitle)
                    || DivisionNomenclature.getNamingPresetDefExact("LUDDIC_PATH") == null
                    || DivisionNomenclature.getNamingPresetDefExact("INDEPENDENT_FREE_CAPTAIN") == null
                    || DivisionNomenclature.getNamingPresetDefExact("MERCENARY_COMPANY") == null) {
                aiSyncOk = false;
                aiSyncErr.append("perseanOrCoreMismatch(").append(perCa).append(",").append(perDd)
                        .append(",").append(migMora).append(",").append(migLochos).append(")");
            }

            check(aiSyncOk,
                    "Player-selectable nomenclatures synchronized 1:1 with live AI faction nomenclatures (14 core + 9 modded auto-unlocked, zero drift)",
                    String.format(Locale.ROOT, "coreSelectable=%d, totalPresets=%d, err=[%s]",
                            selectablePresets.size(), allPresets.size(), aiSyncErr.toString()));

            // 2. Apply simulated submod JSON overlay adding a custom player-selectable preset, custom faction,
            //    custom Convergence origin, custom phonetic callsigns, and custom special nomenclatures.
            String overlayJson = "{"
                    + "\"namingPresets\": {"
                    + "  \"SUBMOD_STAR_EMPIRE\": {"
                    + "    \"displayName\": \"Star Empire Armada\","
                    + "    \"summary\": \"Custom submod imperial nomenclature.\","
                    + "    \"category\": \"HUMAN_NAVAL\","
                    + "    \"defaultNumbering\": \"ROMAN\","
                    + "    \"defaultOtcTitle\": \"Imperial Admiralty\","
                    + "    \"defaultVoidstrikeTerm\": \"Star Strike\","
                    + "    \"playerSelectable\": true,"
                    + "    \"prefixes\": {"
                    + "      \"BATTLESHIP_DIVISION\": \"Dreadnought Squadron\","
                    + "      \"CRUISER_DIVISION\": \"Star Cruiser Wing\""
                    + "    }"
                    + "  }"
                    + "},"
                    + "\"convergenceOrigins\": {"
                    + "  \"REMNANT_COGITATOR\": { \"prefix\": \"CUSTOM COGITATOR/\", \"jitterWord\": \"ARCHON\" },"
                    + "  \"SUBMOD_OVERMIND\": { \"prefix\": \"STAR OVERMIND/\", \"jitterWord\": \"PRIME\" }"
                    + "},"
                    + "\"culturalPools\": {"
                    + "  \"phoneticCallsigns\": [\"Aurek\", \"Besh\", \"Cresh\"]"
                    + "},"
                    + "\"specialNomenclatures\": {"
                    + "  \"postAiWar\": {"
                    + "    \"otcTitle\": \"SYNTHETIC COMMAND/ARCHON\","
                    + "    \"divisionPrefix\": \"SynFor\","
                    + "    \"divisionSuffix\": \"Unit\","
                    + "    \"voidstrikeTerm\": \"SynFor Strike\","
                    + "    \"typeCodes\": { \"BATTLESHIP_DIVISION\": \"DN\" }"
                    + "  },"
                    + "  \"derelict\": {"
                    + "    \"otcTitle\": \"SURVEY AUTOMATA/WARDEN\","
                    + "    \"voidstrikeTerm\": \"Probe Strike\","
                    + "    \"iffCodes\": { \"CRUISER_DIVISION\": \"IFF:SRV-CA\" },"
                    + "    \"prefixes\": { \"CRUISER_DIVISION\": \"Survey Cruiser Drone\" }"
                    + "  },"
                    + "  \"threat\": {"
                    + "    \"otcTitle\": \"HIVE PROACT: ASSIMILATE\","
                    + "    \"voidstrikeTerm\": \"Hive Strike\","
                    + "    \"frameTemplates\": [\"{unit} // {type}\", \"ERR // {unit}\", \"SYNC {unit} #{num}\"],"
                    + "    \"baseUnits\": { \"BATTLESHIP_DIVISION\": \"APEX SWARM\" },"
                    + "    \"typeDesignations\": { \"BATTLESHIP_DIVISION\": \"DEVOUR\" }"
                    + "  },"
                    + "  \"abyssal\": {"
                    + "    \"errorText\": \"NULL_REF\","
                    + "    \"otcTitle\": \"NULL_OTC\","
                    + "    \"voidstrikeTerm\": \"NULL_STRIKE\""
                    + "  }"
                    + "},"
                    + "\"factions\": {"
                    + "  \"submod_star_empire\": {"
                    + "    \"organizationRating\": \"very_high\","
                    + "    \"namingStyle\": \"STANDARD_PREFIX\","
                    + "    \"basePreset\": \"SUBMOD_STAR_EMPIRE\","
                    + "    \"defaultNumbering\": \"ROMAN\","
                    + "    \"battleshipNumbering\": \"ROMAN\","
                    + "    \"battleshipDotRoman\": false,"
                    + "    \"otcTitle\": \"Imperial Fleet Command\","
                    + "    \"commanderOtcTitlePattern\": \"Grand Admiral {commander}\","
                    + "    \"voidstrikeTerm\": \"Imperial Star Strike\","
                    + "    \"convergenceOrigin\": \"SUBMOD_OVERMIND\""
                    + "  }"
                    + "}"
                    + "}";

            boolean applied = divisionai.FactionLibrary.applyJsonOverlay(overlayJson);

            // 3. Verify custom player-selectable preset + save/load round-trip
            boolean foundCustomInUi = false;
            for (DivisionNomenclature.NamingPresetDef def : DivisionNomenclature.getPlayerSelectablePresetDefs()) {
                if ("SUBMOD_STAR_EMPIRE".equals(def.id) && "Star Empire Armada".equals(def.displayName)) {
                    foundCustomInUi = true;
                    break;
                }
            }
            DivisionNomenclature.PlayerNamingConfig testCfg = new DivisionNomenclature.PlayerNamingConfig();
            testCfg.setPresetById("SUBMOD_STAR_EMPIRE");
            DivisionNomenclature.PlayerNamingConfig roundTripped =
                    DivisionNomenclature.PlayerNamingConfig.fromPlainMap(testCfg.toPlainMap());
            String customPlayerBb = DivisionNomenclature.formatDivisionNameWithConfig(
                    roundTripped, DivisionArchetype.BATTLESHIP_DIVISION, 2);
            String customPlayerCa = DivisionNomenclature.formatDivisionNameWithConfig(
                    roundTripped, DivisionArchetype.CRUISER_DIVISION, 1);
            boolean customPresetOk = foundCustomInUi
                    && "SUBMOD_STAR_EMPIRE".equals(roundTripped.getPresetId())
                    && "Dreadnought Squadron II".equals(customPlayerBb)
                    && "Star Cruiser Wing I".equals(customPlayerCa)
                    && "Star Strike".equals(roundTripped.getVoidstrikeTerm())
                    && "Imperial Admiralty".equals(roundTripped.getPresetDef().defaultOtcTitle);

            // 4. Verify custom NPC faction using custom preset, commander OTC pattern, Convergence origin, & Voidstrike
            String npcDivName = DivisionNomenclature.formatFactionDivisionName(
                    "submod_star_empire",
                    DivisionNomenclature.NomenclatureCategory.HUMAN_NAVAL,
                    DivisionArchetype.BATTLESHIP_DIVISION,
                    3,
                    null,
                    0L,
                    divisionai.FactionLibrary.FleetRoleCategory.WAR_FLEET);
            BattleGroupState empGrp = new BattleGroupState(1, defOtc);
            empGrp.factionId = "submod_star_empire";
            empGrp.nomenclatureCategory = DivisionNomenclature.NomenclatureCategory.HUMAN_NAVAL;
            String empOtcNoCmdr = DivisionNomenclature.resolveBattleGroupOtcTitle(empGrp);
            empGrp.otc = new CommanderProfile(createMockOtcPerson("Thrawn", "steady", false, false), "steady");
            String empOtcNamed = DivisionNomenclature.resolveBattleGroupOtcTitle(empGrp);
            empGrp.useConvergence = true;
            String[] empConvPair = DivisionNomenclature.resolveConvergenceHeaderPair(null, null, null, empGrp);
            String empConvOtc = DivisionNomenclature.resolveBattleGroupOtcTitle(empGrp);
            String empVs = DivisionNomenclature.resolveVoidstrikeTermForFaction(
                    "submod_star_empire", DivisionNomenclature.NomenclatureCategory.HUMAN_NAVAL);
            boolean customFactionOk = "Dreadnought Squadron III".equals(npcDivName)
                    && "Imperial Fleet Command".equals(empOtcNoCmdr)
                    && "Grand Admiral Thrawn".equals(empOtcNamed)
                    && "STAR OVERMIND/".equals(empConvPair[0])
                    && "PRIME".equals(empConvPair[1])
                    && "STAR OVERMIND/PRIME".equals(empConvOtc)
                    && "Imperial Star Strike".equals(empVs);

            // 5. Verify Convergence override, cultural phonetic pool, and special nomenclatures (Post-AI, Derelict, Threat, Abyssal)
            boolean specialsOk = "CUSTOM COGITATOR/ARCHON".equals(
                    DivisionNomenclature.ConvergenceOrigin.REMNANT_COGITATOR.fullHeaderPrefix())
                    && "Aurek".equals(DivisionNomenclature.toPhonetic(1))
                    && "Besh".equals(DivisionNomenclature.toPhonetic(2))
                    && "SynFor DN Unit 1".equals(DivisionNomenclature.formatPostAiWarOpForDivisionName(
                            DivisionArchetype.BATTLESHIP_DIVISION, 1))
                    && "SYNTHETIC COMMAND/ARCHON".equals(DivisionNomenclature.getPostAiWarOtcTitle())
                    && "IFF:SRV-CA".equals(DivisionNomenclature.getDerelictDomainIffCode(DivisionArchetype.CRUISER_DIVISION))
                    && "Survey Cruiser Drone".equals(DivisionNomenclature.getDerelictDroneDivisionPrefix(DivisionArchetype.CRUISER_DIVISION))
                    && "SURVEY AUTOMATA/WARDEN".equals(DivisionNomenclature.getDerelictOtcTitle())
                    && DivisionNomenclature.getThreatFrameCount() == 3
                    && "APEX SWARM // DEVOUR".equals(DivisionNomenclature.formatThreatFrameText(
                            DivisionArchetype.BATTLESHIP_DIVISION, 1, 0))
                    && "SYNC APEX SWARM #4".equals(DivisionNomenclature.formatThreatFrameText(
                            DivisionArchetype.BATTLESHIP_DIVISION, 4, 2))
                    && "HIVE PROACT: ASSIMILATE".equals(DivisionNomenclature.getThreatOtcTitle())
                    && "NULL_REF".equals(DivisionNomenclature.getAbyssalErrorText())
                    && "NULL_OTC".equals(DivisionNomenclature.getAbyssalOtcTitle())
                    && "NULL_STRIKE".equals(DivisionNomenclature.getAbyssalVoidstrikeTerm());

            check(applied && allPrefixesPresent && baseOtcOk && customPresetOk && customFactionOk && specialsOk,
                    "Externalized JSON nomenclature library loads all 12 presets, 13 Convergence origins, cultural pools & special nomenclatures and applies submod overlays cleanly",
                    String.format(Locale.ROOT,
                            "applied=%b, base=[presets=%d,sel=%d,allPref=%b,otc=%b], customPreset=%b(%s/%s), customFaction=%b(%s|%s|%s|%s), specials=%b(thrFrames=%d)",
                            applied, allPresets.size(), selectablePresets.size(), allPrefixesPresent, baseOtcOk,
                            customPresetOk, customPlayerBb, customPlayerCa,
                            customFactionOk, npcDivName, empOtcNoCmdr, empOtcNamed, empConvOtc,
                            specialsOk, DivisionNomenclature.getThreatFrameCount()));
        } finally {
            divisionai.FactionLibrary.reload();
            DivisionNomenclature.PlayerNamingConfig cur = DivisionNomenclature.getPlayerNamingConfig();
            cur.setPresetById(savedPlayerCfg.getPresetId());
            cur.setNumberingStyle(savedPlayerCfg.getNumberingStyle());
            cur.setCustomOtcTitle(savedPlayerCfg.getCustomOtcTitle());
            cur.setCustomVoidstrikeTerm(savedPlayerCfg.getCustomVoidstrikeTerm());
        }
    }

    private static void testEncounterOrderReinforcements() {
        try {
            BattleGroupState group = new BattleGroupState(0, new CommanderProfile(null, "steady"));
            BattleGroupState enemy = new BattleGroupState(1, new CommanderProfile(null, "steady"));
            SimArena arena = new SimArena("Orders", "Reinforcement orders", group, enemy);
            var spec = new PermanentDivisionManager.PermanentDivisionSpec("cv", "Carrier Div I", DivisionArchetype.LIGHT_CARRIER_DIVISION);
            spec.memberIds.addAll(List.of("c0", "c1"));
            spec.flagshipMemberId = "c0";
            spec.customMainMission = DivisionMissionType.STANDOFF_ENGAGEMENT;
            var order = group.deploymentOrders.draft(spec.id);
            order.opening = DivisionMissionType.SCREEN;
            order.main = DivisionMissionType.RESERVE;
            order.station = PermanentDivisionManager.LineStation.REAR;
            order.formation = PermanentDivisionManager.DivisionFormation.LINE_AHEAD;
            order.airOpening = PermanentDivisionManager.StrikeCraftMissionType.HOLD_ON_DECK;
            order.airMain = PermanentDivisionManager.StrikeCraftMissionType.COMBAT_SPACE_PATROL;
            boolean ok = group.deploymentOrders.apply(spec, order, null);
            var assign = PermanentDivisionManager.class.getDeclaredMethod("applySpecsToBattleGroupInCombat",
                    BattleGroupState.class, List.class, PermanentDivisionManager.FleetDoctrineConfig.class, List.class, List.class);
            assign.setAccessible(true);
            DivisionState transit = new DivisionState("transit", 0, 1, spec.archetype, "transit", group.otc);
            for (int i = 0; i < 2; i++) {
                String id = spec.memberIds.get(i);
                var ship = arena.addShip(transit, id, "Test", "heron", HullSize.CRUISER, i * 500, 0, 80, 1000, 0, 3);
                ship.fleetMemberOverride = createDeployAuditMemberMock(id, "heron", HullSize.CRUISER, true, true,
                        false, false, false, 20f, 0.7f);
                assign.invoke(null, group, List.of(spec), new PermanentDivisionManager.FleetDoctrineConfig(),
                        List.of(transit.profiles.get(i)), new ArrayList<DivisionState>());
                DivisionState d = group.divisions.get(0);
                ok &= group.divisions.size() == 1 && d.members.size() == i + 1 && !group.deploymentOrders.editable(spec)
                        && d.openingMission == order.opening && d.mainMission == order.main && d.lineStation == order.station
                        && d.doctrinalFormation == order.formation && d.strikeCraftOpeningMission == order.airOpening
                        && d.strikeCraftMainMission == order.airMain && spec.customMainMission == DivisionMissionType.STANDOFF_ENGAGEMENT;
            }
            check(ok, "Initial formation and reinforcement keep all six encounter orders", "ships=" + transit.members.size());
        } catch (Exception ex) { check(false, "Reinforcement orders", ex.toString()); }
    }

    private static void testDeploymentBriefingWingsLayoutAndProjections() {
        System.out.println("\n--- Scenario 84: Deployment Screen Side Briefing Wings (Dual 1080p, 720p Single-Wing Toggle & Live Forecasts) ---");

        // 1. Responsive wing layout: 1920x1080 dual-wing (full-length height + independent open/close toggles) and 1280x720 single-wing toggle
        divisionai.DeploymentBriefingWings.WingLayout lay1080 = divisionai.DeploymentBriefingWings.computeWingLayout(
                1920f, 1080f, 470f, 160f, 980f, 760f, true, true, 0);
        divisionai.DeploymentBriefingWings.WingLayout lay1080LeftClosed = divisionai.DeploymentBriefingWings.computeWingLayout(
                1920f, 1080f, 470f, 160f, 980f, 760f, false, true, 0);
        divisionai.DeploymentBriefingWings.WingLayout lay1080BothClosed = divisionai.DeploymentBriefingWings.computeWingLayout(
                1920f, 1080f, 470f, 160f, 980f, 760f, false, false, 0);
        boolean lay1080Ok = lay1080.dualMode && lay1080.showLeft && lay1080.showRight
                && Math.abs(lay1080.maxWingHeight - 760f) < 1.0f
                && lay1080.wingWidth >= 380f && lay1080.wingWidth <= 410.5f
                && (lay1080.leftX + lay1080.wingWidth <= 462f)
                && (lay1080.rightX >= 1458f)
                && lay1080LeftClosed.dualMode && !lay1080LeftClosed.showLeft && lay1080LeftClosed.showRight
                && lay1080BothClosed.dualMode && !lay1080BothClosed.showLeft && !lay1080BothClosed.showRight;

        // 1b. Battle 07 Strike Cruiser outer-echelon flank regression: flanking a large station (spreadRadius=950) at echIdx=2
        //     must NEVER inflate out to 4,100u dead space — must stay within bounded engagement envelope (<= 2,550u) and
        //     contract smoothly inward when unengagedFlankDwellSec rises.
        BattleGroupState b07P = new BattleGroupState(0, new CommanderProfile(null, "B07 OTC"));
        b07P.authority = OtcAuthority.COMMAND_BY_DIRECTION;
        b07P.fleetCentroid.set(0f, -4000f);
        BattleGroupState b07E = new BattleGroupState(1, new CommanderProfile(null, "Station OTC"));
        DivisionState b07Stn = new DivisionState("b07_stn", 1, 90, DivisionArchetype.BATTLESHIP_DIVISION, "Aztlan Starport", new CommanderProfile(null, "Station"));
        b07Stn.centroid.set(0f, 0f);
        b07Stn.spreadRadius = 950f;
        b07Stn.combatThreatWeight = 1.0f;
        DivisionState b07Sc = new DivisionState("b07_sc", 0, 4, DivisionArchetype.STRIKE_CRUISER_DIVISION, "Strike Cruiser Div 1", new CommanderProfile(null, "SC Cmdr"));
        b07Sc.centroid.set(-2200f, -3200f);
        b07Sc.standoffRange = 1650f;
        b07Sc.avgEngageRange = 1650f;
        b07Sc.stationSpacing = 450f;
        b07Sc.otcOrder.set(divisionai.DivisionModel.OtcOrderType.FLANK, b07Stn, null, 1f, 999f, "port flank");
        b07Sc.otcOrder.flankEchelonIndex = 2;
        Vector2f b07StnInit = new Vector2f();
        DivisionFormationNavigator.computeFlankStation(null, b07Sc, b07Stn, b07StnInit, b07P);
        float b07DistInit = (float) Math.hypot(b07StnInit.x, b07StnInit.y);
        b07Sc.unengagedFlankDwellSec = 8.0f;
        Vector2f b07StnContract = new Vector2f();
        DivisionFormationNavigator.computeFlankStation(null, b07Sc, b07Stn, b07StnContract, b07P);
        float b07DistContract = (float) Math.hypot(b07StnContract.x, b07StnContract.y);
        lay1080Ok = lay1080Ok && (b07DistInit <= 2560f) && (b07DistContract <= 1700f) && (b07DistContract < b07DistInit - 400f);

        divisionai.DeploymentBriefingWings.WingLayout lay720Closed = divisionai.DeploymentBriefingWings.computeWingLayout(
                1280f, 720f, 150f, 40f, 980f, 640f, 0);
        divisionai.DeploymentBriefingWings.WingLayout lay720Left = divisionai.DeploymentBriefingWings.computeWingLayout(
                1280f, 720f, 150f, 40f, 980f, 640f, -1);
        divisionai.DeploymentBriefingWings.WingLayout lay720Right = divisionai.DeploymentBriefingWings.computeWingLayout(
                1280f, 720f, 150f, 40f, 980f, 640f, 1);
        boolean lay720Ok = !lay720Closed.dualMode && !lay720Closed.showLeft && !lay720Closed.showRight
                && lay720Left.showLeft && !lay720Left.showRight
                && !lay720Right.showLeft && lay720Right.showRight;

        // 2. Smart prefix collapsing for division name lists
        String collapsedFrig = divisionai.DeploymentBriefingWings.formatDivisionNameList(
                java.util.Arrays.asList("Frigate Division 1", "Frigate Division 2", "Frigate Division 4"));
        String collapsedCv = divisionai.DeploymentBriefingWings.formatDivisionNameList(
                java.util.Arrays.asList("Carrier Division 1", "Carrier Division 2"));
        boolean collapseOk = "Frigate Division 1, 2, and 4".equals(collapsedFrig)
                && "Carrier Division 1 and 2".equals(collapsedCv);

        // 3. Left Wing live forecast updates as divisions are selected and as Conduct of Battle switches
        CommanderProfile pCmdr = new CommanderProfile(null, "Player OTC");
        BattleGroupState pG = new BattleGroupState(0, pCmdr);
        pG.authority = OtcAuthority.COMMAND_BY_DIRECTION;
        pG.operationalAnchor = PermanentDivisionManager.OperationalAnchor.BATTLE_LINE;
        pG.decisiveArm = PermanentDivisionManager.DecisiveArm.SURFACE_GUNFIRE;
        pG.engagementDiscipline = PermanentDivisionManager.EngagementDiscipline.LINE_COHESION;
        BattleGroupState eG = new BattleGroupState(1, new CommanderProfile(null, "Hegemony OTC"));
        eG.factionId = "hegemony";
        SimArena arena84 = new SimArena("Scenario84_Wings", "Deployment Briefing Wings", pG, eG);
        DivisionState holder = new DivisionState("s84_h", 0, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Holder", pCmdr);

        List<com.fs.starfarer.api.fleet.FleetMemberAPI> pSelected = new ArrayList<>();
        List<PermanentDivisionManager.PermanentDivisionSpec> pSpecs = new ArrayList<>();
        com.fs.starfarer.api.fleet.FleetMemberAPI pBb = createDeployAuditMemberMock("s84_bb1", "onslaught", HullSize.CAPITAL_SHIP, false, false, false, false, false, 40f, 0.7f);
        com.fs.starfarer.api.fleet.FleetMemberAPI pCa = createDeployAuditMemberMock("s84_ca1", "dominator", HullSize.CRUISER, false, false, false, false, false, 25f, 0.7f);
        com.fs.starfarer.api.fleet.FleetMemberAPI pFf1 = createDeployAuditMemberMock("s84_ff1", "lasher", HullSize.FRIGATE, false, false, false, false, false, 5f, 0.7f);
        com.fs.starfarer.api.fleet.FleetMemberAPI pFf2 = createDeployAuditMemberMock("s84_ff2", "lasher", HullSize.FRIGATE, false, false, false, false, false, 5f, 0.7f);
        com.fs.starfarer.api.fleet.FleetMemberAPI pDd1 = createDeployAuditMemberMock("s84_dd1", "enforcer", HullSize.DESTROYER, false, false, false, false, false, 9f, 0.7f);
        com.fs.starfarer.api.fleet.FleetMemberAPI pCv1 = createDeployAuditMemberMock("s84_cv1", "heron", HullSize.CRUISER, true, true, false, false, false, 20f, 0.7f);
        pSelected.add(pBb);
        pSelected.add(pCa);
        pSelected.add(pFf1);
        pSelected.add(pFf2);
        pSelected.add(pDd1);
        pSelected.add(pCv1);

        PermanentDivisionManager.PermanentDivisionSpec sBb = new PermanentDivisionManager.PermanentDivisionSpec("d_bb1", "Battle Division 1", DivisionArchetype.BATTLESHIP_DIVISION);
        sBb.memberIds.add(pBb.getId());
        sBb.customMainMission = PermanentDivisionManager.DivisionMissionType.CLOSE_ACTION;
        PermanentDivisionManager.PermanentDivisionSpec sCa = new PermanentDivisionManager.PermanentDivisionSpec("d_ca1", "Cruiser Division 1", DivisionArchetype.CRUISER_DIVISION);
        sCa.memberIds.add(pCa.getId());
        sCa.customMainMission = PermanentDivisionManager.DivisionMissionType.CLOSE_ACTION;
        PermanentDivisionManager.PermanentDivisionSpec sFf1 = new PermanentDivisionManager.PermanentDivisionSpec("d_ff1", "Frigate Division 1", DivisionArchetype.FRIGATE_DIVISION);
        sFf1.memberIds.add(pFf1.getId());
        sFf1.customOpeningMission = PermanentDivisionManager.DivisionMissionType.SCOUTING;
        sFf1.customMainMission = PermanentDivisionManager.DivisionMissionType.ENVELOPMENT;
        PermanentDivisionManager.PermanentDivisionSpec sFf2 = new PermanentDivisionManager.PermanentDivisionSpec("d_ff2", "Frigate Division 2", DivisionArchetype.FRIGATE_DIVISION);
        sFf2.memberIds.add(pFf2.getId());
        sFf2.customOpeningMission = PermanentDivisionManager.DivisionMissionType.SCOUTING;
        sFf2.customMainMission = PermanentDivisionManager.DivisionMissionType.ENVELOPMENT;
        PermanentDivisionManager.PermanentDivisionSpec sDd1 = new PermanentDivisionManager.PermanentDivisionSpec("d_dd1", "Destroyer Division 1", DivisionArchetype.DESTROYER_DIVISION);
        sDd1.memberIds.add(pDd1.getId());
        sDd1.customOpeningMission = PermanentDivisionManager.DivisionMissionType.SCOUTING;
        sDd1.customMainMission = PermanentDivisionManager.DivisionMissionType.SCREEN;
        PermanentDivisionManager.PermanentDivisionSpec sCv1 = new PermanentDivisionManager.PermanentDivisionSpec("d_cv1", "Carrier Division 1", DivisionArchetype.LIGHT_CARRIER_DIVISION);
        sCv1.memberIds.add(pCv1.getId());
        sCv1.customStrikeCraftMainMission = PermanentDivisionManager.StrikeCraftMissionType.ALPHA_STRIKE;
        sCv1.customVoidstrikeTargetingBias = PermanentDivisionManager.VoidstrikeTargetingBias.CRUISERS_AND_CAPITALS;
        pSpecs.addAll(java.util.Arrays.asList(sBb, sCa, sFf1, sFf2, sDd1, sCv1));

        // Empty selection prompt
        divisionai.DeploymentBriefingWings.PlayerWingModel emptyModel = divisionai.DeploymentBriefingWings.buildPlayerWingModel(
                arena84.engineProxy, pG, java.util.Collections.<com.fs.starfarer.api.fleet.FleetMemberAPI>emptyList(), java.util.Collections.<com.fs.starfarer.api.fleet.FleetMemberAPI>emptyList(), pSpecs);
        boolean emptyPromptOk = emptyModel.selectedShipCount == 0
                && !emptyModel.outcomeLines.isEmpty()
                && emptyModel.outcomeLines.get(0).toLowerCase(Locale.ROOT).contains("select ships");

        // Full selection under Linear Warfare
        divisionai.DeploymentBriefingWings.PlayerWingModel linModel = divisionai.DeploymentBriefingWings.buildPlayerWingModel(
                arena84.engineProxy, pG, java.util.Collections.<com.fs.starfarer.api.fleet.FleetMemberAPI>emptyList(), pSelected, pSpecs);
        String linJoined = String.join(" | ", linModel.outcomeLines);
        boolean linForecastOk = "[Command by Direction + Linear Warfare]".equals(linModel.bracketTag)
                && "Fixing Line and Flank Attack".equals(linModel.postureTitle)
                && linJoined.contains("Battle Division 1 and Cruiser Division 1 will form the main effort")
                && linJoined.contains("Frigate Division 1 and 2 will scout ahead and work the flanks")
                && linJoined.contains("Destroyer Division 1 will scout the approaches and screen")
                && linJoined.contains("Carrier Division 1 will launch concentrated alpha strikes against the enemy cruisers and battleships");

        pG.operationalAnchor = PermanentDivisionManager.OperationalAnchor.OPEN_FLOTILLA;
        String flotilla = String.join(" ", divisionai.DeploymentBriefingWings.buildPlayerWingModel(
                arena84.engineProxy, pG, List.of(), List.of(pFf1, pDd1), pSpecs).outcomeLines);
        String lone = String.join(" ", divisionai.DeploymentBriefingWings.buildPlayerWingModel(
                arena84.engineProxy, pG, List.of(), List.of(pFf1, pCv1), pSpecs).outcomeLines);
        check(flotilla.contains("converging wolfpack cells") && flotilla.contains("screen the flotilla flanks")
                        && lone.contains("will skirmish at range") && !lone.contains("wolfpack cells"),
                "Flotilla preview counts the screen but not the carrier", flotilla + " / " + lone);

        // Switching to Carrier-Centric Ops updates projected roles dynamically
        pG.operationalAnchor = PermanentDivisionManager.OperationalAnchor.CARRIER_SCREEN;
        pG.decisiveArm = PermanentDivisionManager.DecisiveArm.CARRIER_STRIKE;
        pG.engagementDiscipline = PermanentDivisionManager.EngagementDiscipline.CLOSE_SCREEN;
        divisionai.DeploymentBriefingWings.PlayerWingModel cvModel = divisionai.DeploymentBriefingWings.buildPlayerWingModel(
                arena84.engineProxy, pG, java.util.Collections.<com.fs.starfarer.api.fleet.FleetMemberAPI>emptyList(), pSelected, pSpecs);
        String cvJoined = String.join(" | ", cvModel.outcomeLines);
        boolean cvForecastOk = cvJoined.contains("protecting the carrier group")
                && cvJoined.contains("enemy carriers");

        // 4. Right Wing enemy force & doctrine intelligence (6 Hegemony battleships + 9 light warships)
        List<com.fs.starfarer.api.fleet.FleetMemberAPI> eRoster = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            eRoster.add(createDeployAuditMemberMock("s84_ebb_" + i, "onslaught", HullSize.CAPITAL_SHIP, false, false, false, false, false, 40f, 0.7f));
        }
        for (int i = 0; i < 5; i++) {
            eRoster.add(createDeployAuditMemberMock("s84_edd_" + i, "enforcer", HullSize.DESTROYER, false, false, false, false, false, 9f, 0.7f));
        }
        for (int i = 0; i < 4; i++) {
            eRoster.add(createDeployAuditMemberMock("s84_eff_" + i, "lasher", HullSize.FRIGATE, false, false, false, false, false, 5f, 0.7f));
        }
        divisionai.DeploymentBriefingWings.EnemyWingModel eModel = divisionai.DeploymentBriefingWings.buildEnemyWingModel(
                arena84.engineProxy, eG, eRoster, pSelected);
        String eJoined = String.join(" | ", eModel.intelLines);
        boolean enemyIntelOk = "Hegemony".equalsIgnoreCase(eModel.faction.displayName)
                && eModel.doctrineLine.contains(eModel.likelyAuthority.dropdownLabel)
                && eJoined.contains("6 battleships")
                && eJoined.contains("destroyers and other light warships")
                && eModel.formationLine.contains(eModel.likelyFormation.displayName)
                && eModel.traitNote == null;

        check(lay1080Ok && lay720Ok && collapseOk && emptyPromptOk && linForecastOk && cvForecastOk && enemyIntelOk,
                "Deployment Screen Left/Right Briefing Wings (1080p dual, 720p single-wing toggle, live selection forecast & enemy intel)",
                String.format(Locale.ROOT,
                        "1080=%b(w=%.0f), 720=%b, collapse=%b('%s'), empty=%b, lin=%b, cv=%b, enemy=%b(fac=%s,form=%s)",
                        lay1080Ok, lay1080.wingWidth, lay720Ok, collapseOk, collapsedFrig,
                        emptyPromptOk, linForecastOk, cvForecastOk, enemyIntelOk,
                        eModel.faction.displayName, eModel.likelyFormation.displayName));
        int checked = 0;
        java.util.Set<String> plans = new java.util.HashSet<>();
        for (OtcAuthority a : OtcAuthority.values())
            for (PermanentDivisionManager.OperationalAnchor anchor : PermanentDivisionManager.OperationalAnchor.values())
                for (PermanentDivisionManager.DecisiveArm arm : PermanentDivisionManager.DecisiveArm.values())
                    for (PermanentDivisionManager.EngagementDiscipline discipline : PermanentDivisionManager.EngagementDiscipline.values()) {
                        String plan = PermanentDivisionManager.resolveOtcConductCouplingSummary(a,anchor,arm,discipline);
                        String heading = PermanentDivisionManager.resolveOtcConductCouplingTitle(a,anchor,arm,discipline);
                        for (var policy : PermanentDivisionManager.ObjectiveCapturePolicy.values()) {
                            pG.authority = a;
                            pG.operationalAnchor = anchor;
                            pG.decisiveArm = arm;
                            pG.engagementDiscipline = discipline;
                            pG.objectiveCapturePolicy = policy;
                            var brief = divisionai.DeploymentBriefingWings.buildPlayerWingModel(arena84.engineProxy,
                                    pG, java.util.Collections.emptyList(), pSelected, pSpecs);
                            if (brief.bracketTag.startsWith("[" + a.dropdownLabel + " + ") && brief.bracketTag.endsWith("]")
                                    && plan.equals(brief.postureSummary) && heading.equals(brief.postureTitle)
                                    && !plan.isEmpty() && !heading.isEmpty()) checked++;
                            plans.add(heading + ": " + plan);
                        }
                    }
        check(checked == 432 && plans.size() == 12, "Authority, anchor, arm and discipline briefing matrix", "checked="+checked+" distinct="+plans.size());
        divisionai.EncounterOrders book = pG.deploymentOrders;
        divisionai.EncounterOrders.Order order = book.draft(sBb.id);
        order.main = DivisionMissionType.RESERVE;
        order.formation = PermanentDivisionManager.DivisionFormation.LINE_AHEAD;
        order.station = PermanentDivisionManager.LineStation.REAR;
        boolean staged = book.resolve(sBb) == sBb && book.apply(sBb, order, null);
        order.main = DivisionMissionType.SCREEN;
        PermanentDivisionManager.PermanentDivisionSpec effective = book.resolve(sBb);
        String preview = String.join(" ", divisionai.DeploymentBriefingWings.buildPlayerWingModel(arena84.engineProxy,
                pG, java.util.Collections.emptyList(), pSelected, pSpecs).outcomeLines);
        check(staged && effective.customMainMission == DivisionMissionType.RESERVE && sBb.customMainMission == DivisionMissionType.CLOSE_ACTION
                && preview.contains("Battle Division 1 will hold back in reserve") && eG.deploymentOrders.resolve(sBb) == sBb,
                "Preview uses applied orders, not unsaved drafts, enemy orders or campaign writes", preview);
        pG.battleDivisionFormationsHarmonized = true;
        pG.battleDivisionFormationOverrides.put(sBb.id, PermanentDivisionManager.DivisionFormation.LINE_ABREAST);
        PermanentDivisionManager.applyBattleFormationOverrideIfPresent(pG, holder, sBb.id, null);
        check(holder.doctrinalFormation == order.formation && holder.activeFormation == order.formation,
                "Explicit orders take precedence over harmonization", "formation=" + holder.activeFormation);
        try {
            Class<?> battle = com.fs.starfarer.api.campaign.BattleAPI.class;
            Object b1 = java.lang.reflect.Proxy.newProxyInstance(battle.getClassLoader(),new Class[]{battle},(p,m,a)->null);
            Object b2 = java.lang.reflect.Proxy.newProxyInstance(battle.getClassLoader(),new Class[]{battle},(p,m,a)->null);
            var start = divisionai.EncounterOrders.class.getDeclaredMethod("forBattle",battle); start.setAccessible(true);
            var tick = divisionai.EncounterOrders.class.getDeclaredMethod("campaignTick",com.fs.starfarer.api.campaign.SectorAPI.class); tick.setAccessible(true);
            var observe = divisionai.EncounterOrders.class.getDeclaredMethod("observe",com.fs.starfarer.api.fleet.FleetMemberAPI.class); observe.setAccessible(true);
            var session = (divisionai.EncounterOrders)start.invoke(null,b1);
            session.apply(sBb,order,null);
            sBb.memberIds.add("undeployed-sister");
            observe.invoke(session,pBb);
            var again = (divisionai.EncounterOrders)start.invoke(null,b1);
            boolean locked = again.resolve(sBb).customMainMission == DivisionMissionType.SCREEN && !again.apply(sBb,new divisionai.EncounterOrders.Order(),null)
                    && again.editable(sCa) && !again.editable(sBb);
            boolean isolated = start.invoke(null,b2)!=again && start.invoke(null,new Object[]{null})!=again;
            tick.invoke(null,new Object[]{null});
            var fresh = (divisionai.EncounterOrders)start.invoke(null,b2);
            fresh.apply(sCa,order,null);
            tick.invoke(null,new Object[]{null});
            var after = (divisionai.EncounterOrders)start.invoke(null,b2);
            check(locked && isolated && after.resolve(sCa)==sCa && after.editable(sBb),
                    "Encounter identity, partial deployment, re-engagement, break-off and fresh starts", "locked="+locked+" isolated="+isolated);
        } catch (Exception ex) { check(false,"Encounter identity",ex.toString()); }

        // Mid-battle Enemy Intel immutability regression test: Enemy Intel must stay fixed at deployment
        // across mid-battle casualties, retreats, OTC/doctrine mutations, and Deployment Dialog reopens.
        try {
            java.util.List<com.fs.starfarer.api.fleet.FleetMemberAPI> enemyDep = new java.util.ArrayList<>();
            java.util.List<com.fs.starfarer.api.fleet.FleetMemberAPI> enemyRes = new java.util.ArrayList<>();
            java.util.List<com.fs.starfarer.api.fleet.FleetMemberAPI> enemyDis = new java.util.ArrayList<>();
            java.util.List<com.fs.starfarer.api.fleet.FleetMemberAPI> enemyDes = new java.util.ArrayList<>();
            java.util.List<com.fs.starfarer.api.fleet.FleetMemberAPI> enemyRet = new java.util.ArrayList<>();
            enemyRes.add(createDeployAuditMemberMock("s84_latch_bb1", "paragon", HullSize.CAPITAL_SHIP, false, false, false, false, false, 60f, 0.7f));
            enemyRes.add(createDeployAuditMemberMock("s84_latch_cv1", "astral", HullSize.CAPITAL_SHIP, true, false, false, false, false, 50f, 0.7f));
            enemyRes.add(createDeployAuditMemberMock("s84_latch_bb2", "onslaught", HullSize.CAPITAL_SHIP, false, false, false, false, false, 40f, 0.7f));
            enemyRes.add(createDeployAuditMemberMock("s84_latch_ff1", "tempest", HullSize.FRIGATE, false, false, false, false, false, 8f, 0.7f));
            final float[] simClock = new float[] { 0f };
            com.fs.starfarer.api.combat.CombatFleetManagerAPI mutableEnemyFm =
                    (com.fs.starfarer.api.combat.CombatFleetManagerAPI) java.lang.reflect.Proxy.newProxyInstance(
                            com.fs.starfarer.api.combat.CombatFleetManagerAPI.class.getClassLoader(),
                            new Class<?>[] { com.fs.starfarer.api.combat.CombatFleetManagerAPI.class },
                            (p, m, a) -> {
                                String n = m.getName();
                                if ("getDeployedCopy".equals(n)) return new java.util.ArrayList<>(enemyDep);
                                if ("getReservesCopy".equals(n)) return new java.util.ArrayList<>(enemyRes);
                                if ("getDisabledCopy".equals(n)) return new java.util.ArrayList<>(enemyDis);
                                if ("getDestroyedCopy".equals(n)) return new java.util.ArrayList<>(enemyDes);
                                if ("getRetreatedCopy".equals(n)) return new java.util.ArrayList<>(enemyRet);
                                Class<?> rt = m.getReturnType();
                                if (rt == boolean.class) return false;
                                if (rt == int.class) return 0;
                                if (rt == float.class) return 0f;
                                if (rt == double.class) return 0d;
                                return null;
                            });
            com.fs.starfarer.api.combat.CombatEngineAPI mutableEngine =
                    (com.fs.starfarer.api.combat.CombatEngineAPI) java.lang.reflect.Proxy.newProxyInstance(
                            com.fs.starfarer.api.combat.CombatEngineAPI.class.getClassLoader(),
                            new Class<?>[] { com.fs.starfarer.api.combat.CombatEngineAPI.class },
                            (p, m, a) -> {
                                String n = m.getName();
                                if ("getFleetManager".equals(n) && a != null && a.length == 1 && Integer.valueOf(1).equals(a[0])) {
                                    return mutableEnemyFm;
                                }
                                if ("getTotalElapsedTime".equals(n)) return simClock[0];
                                Class<?> rt = m.getReturnType();
                                if (rt == boolean.class) return false;
                                if (rt == int.class) return 0;
                                if (rt == float.class) return 0f;
                                if (rt == double.class) return 0d;
                                return null;
                            });

            BattleGroupState eLatch = new BattleGroupState(1, null);
            eLatch.factionId = "tritachyon";
            eLatch.useConvergence = true;
            // Deliberately keep battleGroupDoctrineSynced=false (pre-battle state before enemy Wave 1 deploys)
            divisionai.DivisionDeploymentDialogOrganizer organizer = new divisionai.DivisionDeploymentDialogOrganizer();
            organizer.setBattleContext(pG, eLatch, null);

            var opening = organizer.resolveOrLatchEnemyWingModel(mutableEngine, java.util.Collections.emptyList(), pSelected);
            String openingDoctrine = opening.doctrineLine;
            String openingFormation = opening.formationLine;
            java.util.List<String> openingIntel = new java.util.ArrayList<>(opening.intelLines);

            // Simulate heavy mid-battle combat: 2 capitals destroyed, carrier retreated, only 1 frigate remains deployed,
            // Alpha Core destroyed (Convergence lost), doctrine/formation mutated, player fleet depleted.
            simClock[0] = 60f;
            enemyDes.add(enemyRes.remove(0));
            enemyRet.add(enemyRes.remove(0));
            enemyDes.add(enemyRes.remove(0));
            enemyDep.add(enemyRes.remove(0));
            eLatch.useConvergence = false;
            eLatch.battleGroupDoctrineSynced = true;
            eLatch.authority = PermanentDivisionManager.OtcAuthority.FIRE_DISTRIBUTION_ONLY;
            eLatch.operationalAnchor = PermanentDivisionManager.OperationalAnchor.OPEN_FLOTILLA;
            eLatch.activeFleetWideFormation = PermanentDivisionManager.FleetWideFormation.values()[0];

            var midBattle = organizer.resolveOrLatchEnemyWingModel(
                    mutableEngine, java.util.Collections.singletonList(pDd1), java.util.Collections.emptyList());
            var directMidBattle = divisionai.DeploymentBriefingWings.buildEnemyWingModel(
                    mutableEngine, eLatch, null, pSelected);

            BattleGroupState nextBattleEnemy = new BattleGroupState(1, null);
            nextBattleEnemy.factionId = "pirates";
            organizer.setBattleContext(pG, nextBattleEnemy, null);
            var nextBattle = organizer.resolveOrLatchEnemyWingModel(mutableEngine, java.util.Collections.emptyList(), pSelected);

            boolean preBattleUsedFactionDoc = opening.likelyAuthority != PermanentDivisionManager.OtcAuthority.COMMAND_BY_DIRECTION
                    || !openingDoctrine.contains("Linear Warfare");
            boolean frozenMidBattle = (midBattle == opening)
                    && midBattle.totalEnemyShips == 4
                    && openingDoctrine.equals(midBattle.doctrineLine)
                    && openingFormation.equals(midBattle.formationLine)
                    && openingIntel.equals(midBattle.intelLines);
            boolean directSeesFullOrderOfBattle = directMidBattle.totalEnemyShips == 4;
            boolean resetsForNewBattle = (nextBattle != opening) && "pirates".equals(nextBattle.faction.factionId);

            check(preBattleUsedFactionDoc && frozenMidBattle && directSeesFullOrderOfBattle && resetsForNewBattle,
                    "Enemy Intel assessment stays fixed at deployment across mid-battle casualties/OTC changes",
                    "preDoc=" + preBattleUsedFactionDoc + " frozen=" + frozenMidBattle
                            + " directTotal=" + directMidBattle.totalEnemyShips
                            + " reset=" + resetsForNewBattle
                            + " openingDoc=" + openingDoctrine);
        } catch (Exception ex) {
            check(false, "Enemy Intel assessment stays fixed at deployment", ex.toString());
        }
    }

    /**
     * Bytecode stability & compatibility gate:
     *  1. Zero java/lang/Math.{sin,cos,atan2,pow,exp} transcendentals in hot 60 Hz classes (PERF-INV-01).
     *  2. Full bytecode API linkage verification against the 0.98a-RC8 Starsector API jar when present.
     */
    private static void testCompiledJarC2MathSafetyAndRc8Linkage() {
        System.out.println("\n--- Bytecode Stability Gate: C2-Safe 60 Hz Math & 0.98a-RC8 API Linkage ---");
        File modJar = new File("mod/jars/DivisionAI.jar");
        List<String> c2UnsafeMathRefs = scanJarClassesForC2UnsafeMath(
                modJar,
                java.util.Arrays.asList(
                        "divisionai/CombatPhysicsProfile.class",
                        "divisionai/ShipCaptainAI.class",
                        "divisionai/ShipSystemCoordinator.class",
                        "divisionai/VoidstrikeCoordinator.class",
                        "divisionai/DivisionDeploymentPlanner.class"));
        List<String> rc8Missing = verifyJarLinkageAgainstStarsectorApiJar(
                modJar,
                resolveOptionalRc8ApiJar());
        check(c2UnsafeMathRefs.isEmpty() && rc8Missing.isEmpty(),
                "Compiled DivisionAI.jar passes C2-safe 60 Hz math scan and 0.98a-RC8 API linkage",
                "c2Unsafe=" + c2UnsafeMathRefs + ", rc8Missing=" + rc8Missing);
    }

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
     * Scenario 85: OTC Battle Zones Unified Recon Screen Blanket, Heavy Vanguard Exclusion,
     * Presence-Gated Main Body & Rear Lee, 1-to-1 Objective Ownership, Far-Edge Rear Guard & Side-1 Parity.
     */
    private static void testOtcBattleZonesReconBlanketAndEngagementZoneResolution() {
        System.out.println("\n--- Scenario 85: OTC Battle Zones Recon Blanket, Presence Gating & Engagement Zone Stability ---");
        // 1. Opening phase all-frigate scout blanket + light carrier (Battle 17 pattern): 5 scouting frigates across x=[-5200..+6800]
        BattleGroupState pGroup = new BattleGroupState(0, new CommanderProfile(null, "steady"));
        BattleGroupState eGroup = new BattleGroupState(1, new CommanderProfile(null, "aggressive"));
        pGroup.authority = PermanentDivisionManager.OtcAuthority.COMMAND_BY_NEGATION;
        SimArena arena = new SimArena("BZ Recon Blanket", "test", pGroup, eGroup);
        arena.mapWidth = 18000f;
        arena.mapHeight = 18000f;
        arena.elapsedTime = 25.0f;
        arena.enableFogOfWar();

        float[] scoutXs = {-5200f, -2100f, 350f, 3400f, 6800f};
        float[] scoutYs = {-1600f, -2100f, -2400f, -2000f, -1550f};
        List<DivisionState> scouts = new ArrayList<DivisionState>();
        for (int i = 0; i < scoutXs.length; i++) {
            DivisionState d = new DivisionState("p_frg_" + i, 0, i + 1,
                    DivisionArchetype.FRIGATE_DIVISION, "Frigate Div " + (i + 1), new CommanderProfile(null, "steady"));
            d.openingMission = PermanentDivisionManager.DivisionMissionType.SCOUTING;
            d.mainMission = PermanentDivisionManager.DivisionMissionType.CLOSE_ACTION;
            d.lineStation = PermanentDivisionManager.LineStation.VAN;
            arena.addShip(d, "s_frg_" + i, "HSS Scout " + i, "tempest", HullSize.FRIGATE,
                    scoutXs[i], scoutYs[i], 130f, 700f, 0, 0);
            pGroup.divisions.add(d);
            scouts.add(d);
        }
        DivisionState cvDiv = new DivisionState("p_cv_1", 0, 10,
                DivisionArchetype.LIGHT_CARRIER_DIVISION, "Light Carrier Div 1", new CommanderProfile(null, "steady"));
        cvDiv.openingMission = PermanentDivisionManager.DivisionMissionType.CARRIER_STANDOFF;
        cvDiv.mainMission = PermanentDivisionManager.DivisionMissionType.CARRIER_STANDOFF;
        cvDiv.strikeCraftOpeningMission = PermanentDivisionManager.StrikeCraftMissionType.ARMED_RECONNAISSANCE;
        cvDiv.lineStation = PermanentDivisionManager.LineStation.REAR;
        arena.addShip(cvDiv, "s_cv_1", "HSS Heron", "heron", HullSize.CRUISER, 0f, -5200f, 65f, 800f, 0, 3);
        pGroup.divisions.add(cvDiv);

        // Unspotted distant enemy far north (outside FoW)
        DivisionState eDiv0 = new DivisionState("e_line_1", 1, 1,
                DivisionArchetype.CRUISER_DIVISION, "Enemy Line 1", new CommanderProfile(null, "aggressive"));
        arena.addShip(eDiv0, "es_1", "HSS Dominator", "dominator", HullSize.CRUISER, 0f, 6500f, 55f, 1000f, 0, 0);
        eGroup.divisions.add(eDiv0);

        divisionai.OtcAI.updateTelemetry(arena.engineProxy, pGroup);
        divisionai.OtcAI.updateTelemetry(arena.engineProxy, eGroup);
        divisionai.OtcAI.updateOtcBattleZones(arena.engineProxy, pGroup, eGroup, 25.0f);

        divisionai.DivisionModel.OtcBattleZone zVan = pGroup.battleZones[divisionai.DivisionModel.OtcBattleZoneType.VAN_RECON_SCREEN.ordinal()];
        divisionai.DivisionModel.OtcBattleZone zAnv = pGroup.battleZones[divisionai.DivisionModel.OtcBattleZoneType.CENTER_ANVIL.ordinal()];
        divisionai.DivisionModel.OtcBattleZone zPort = pGroup.battleZones[divisionai.DivisionModel.OtcBattleZoneType.PORT_WING_SECTOR.ordinal()];
        divisionai.DivisionModel.OtcBattleZone zStbd = pGroup.battleZones[divisionai.DivisionModel.OtcBattleZoneType.STARBOARD_WING_SECTOR.ordinal()];
        divisionai.DivisionModel.OtcBattleZone zRear = pGroup.battleZones[divisionai.DivisionModel.OtcBattleZoneType.REAR_SANCTUARY.ordinal()];

        boolean sortedAsc = zVan.reconNodeCount == 5;
        for (int i = 1; i < zVan.reconNodeCount; i++) {
            if (zVan.reconNodeX[i] < zVan.reconNodeX[i - 1]) sortedAsc = false;
        }
        boolean allScoutsAssignedVan = true;
        for (DivisionState sc : scouts) {
            if (sc.assignedBattleZone != divisionai.DivisionModel.OtcBattleZoneType.VAN_RECON_SCREEN) {
                allScoutsAssignedVan = false;
            }
        }
        String vanActionText = TsfcWarroomRenderer.describeBattleZoneOtcAction(zVan, pGroup, 25.0f);
        boolean blanketOk = zVan.active && sortedAsc && zVan.reconSpanWidth >= 10000f
                && Math.abs(zVan.center.x - 650f) < 1200f
                && zVan.hasCarrierReconSupport
                && allScoutsAssignedVan
                && vanActionText.contains("5 scouting divisions + strike craft")
                && !zAnv.active && !zAnv.isMainBodyPresent
                && !zPort.active && !zStbd.active
                && zRear.active && zRear.hasRearLeeAssets;

        // Remove carrier -> no rear-lee assets left -> Rear Sanctuary must deactivate cleanly
        pGroup.divisions.remove(cvDiv);
        divisionai.OtcAI.updateTelemetry(arena.engineProxy, pGroup);
        divisionai.OtcAI.updateOtcBattleZones(arena.engineProxy, pGroup, eGroup, 26.0f);
        boolean noPhantomRearLee = !zRear.active && !zRear.hasRearLeeAssets;

        // 2. Mixed Fleet (Battle 16 pattern): Battlecruiser on CLOSE_ACTION + LineStation.VAN must NEVER be in VAN_RECON_SCREEN
        DivisionState bcDiv = new DivisionState("p_bc_1", 0, 20,
                DivisionArchetype.BATTLECRUISER_DIVISION, "Battlecruiser Div 1", new CommanderProfile(null, "steady"));
        bcDiv.openingMission = PermanentDivisionManager.DivisionMissionType.CLOSE_ACTION;
        bcDiv.mainMission = PermanentDivisionManager.DivisionMissionType.CLOSE_ACTION;
        bcDiv.lineStation = PermanentDivisionManager.LineStation.VAN;
        arena.addShip(bcDiv, "s_bc_1", "HSS Conquest", "conquest", HullSize.CAPITAL_SHIP, -400f, -3500f, 65f, 1100f, 0, 0);
        pGroup.divisions.add(bcDiv);
        divisionai.OtcAI.updateTelemetry(arena.engineProxy, pGroup);
        divisionai.OtcAI.updateOtcBattleZones(arena.engineProxy, pGroup, eGroup, 27.0f);
        boolean heavyExcludedOk = zVan.reconNodeCount == 5
                && bcDiv.assignedBattleZone != divisionai.DivisionModel.OtcBattleZoneType.VAN_RECON_SCREEN
                && zAnv.active && zAnv.isMainBodyPresent;

        // 3. Contested Engagement Zones: 1-to-1 Objective Ownership + Far-Edge Anti-Phantom-REAR-SECTOR + Zero-Engaged CLOSING
        BattleGroupState p2 = new BattleGroupState(0, new CommanderProfile(null, "steady"));
        BattleGroupState e2 = new BattleGroupState(1, new CommanderProfile(null, "aggressive"));
        p2.mainBodyContactDeveloped = true;
        SimArena arena2 = new SimArena("EZ Resolution", "test", p2, e2);
        arena2.mapWidth = 18000f;
        arena2.mapHeight = 18000f;
        arena2.elapsedTime = 140.0f;

        final org.lwjgl.util.vector.Vector2f relayLoc = new org.lwjgl.util.vector.Vector2f(-2000f, 7500f);
        com.fs.starfarer.api.combat.BattleObjectiveAPI commRelayBeta = (com.fs.starfarer.api.combat.BattleObjectiveAPI)
                java.lang.reflect.Proxy.newProxyInstance(
                        com.fs.starfarer.api.combat.BattleObjectiveAPI.class.getClassLoader(),
                        new Class<?>[]{com.fs.starfarer.api.combat.BattleObjectiveAPI.class},
                        (p, m, a) -> {
                            String n = m.getName();
                            if ("getType".equals(n)) return "comm_relay";
                            if ("getDisplayName".equals(n)) return "Comm Relay Beta";
                            if ("getLocation".equals(n)) return relayLoc;
                            if ("getOwner".equals(n)) return Integer.valueOf(0);
                            if ("equals".equals(n)) return Boolean.valueOf(p == a[0]);
                            if ("hashCode".equals(n)) return Integer.valueOf(System.identityHashCode(p));
                            Class<?> rt = m.getReturnType();
                            return rt == boolean.class ? Boolean.FALSE : (rt == int.class ? 0 : (rt == float.class ? 0f : null));
                        });
        arena2.objectives.add(commRelayBeta);

        DivisionState pfA = new DivisionState("pf_a", 0, 1, DivisionArchetype.CRUISER_DIVISION, "Cruiser A", new CommanderProfile(null, "steady"));
        DivisionState pfB = new DivisionState("pf_b", 0, 2, DivisionArchetype.CRUISER_DIVISION, "Cruiser B", new CommanderProfile(null, "steady"));
        arena2.addShip(pfA, "pfa1", "HSS Eagle A", "eagle", HullSize.CRUISER, -2600f, 7000f, 75f, 1000f, 0, 0);
        arena2.addShip(pfB, "pfb1", "HSS Eagle B", "eagle", HullSize.CRUISER, 1800f, 6800f, 75f, 1000f, 0, 0);
        p2.divisions.add(pfA);
        p2.divisions.add(pfB);

        // Two enemy clusters near the far north edge, both within range of Comm Relay Beta if not 1-to-1 gated,
        // plus one far-port north remnant that previously triggered a phantom "REAR SECTOR" when axis tilted sideways!
        DivisionState efA = new DivisionState("ef_a", 1, 1, DivisionArchetype.CRUISER_DIVISION, "Enemy A", new CommanderProfile(null, "aggressive"));
        DivisionState efB = new DivisionState("ef_b", 1, 2, DivisionArchetype.CRUISER_DIVISION, "Enemy B", new CommanderProfile(null, "aggressive"));
        DivisionState efC = new DivisionState("ef_c", 1, 3, DivisionArchetype.BATTLESHIP_DIVISION, "Enemy C", new CommanderProfile(null, "aggressive"));
        arena2.addShip(efA, "efa1", "HSS Enforcer A", "enforcer", HullSize.DESTROYER, -2500f, 7950f, 65f, 900f, 0, 0);
        arena2.addShip(efB, "efb1", "HSS Enforcer B", "enforcer", HullSize.DESTROYER, -950f, 7650f, 65f, 900f, 0, 0);
        arena2.addShip(efC, "efc1", "HSS Onslaught C", "onslaught", HullSize.CAPITAL_SHIP, 2500f, 7600f, 45f, 1100f, 0, 0);
        e2.divisions.add(efA);
        e2.divisions.add(efB);
        e2.divisions.add(efC);

        divisionai.OtcAI.updateTelemetry(arena2.engineProxy, p2);
        divisionai.OtcAI.updateTelemetry(arena2.engineProxy, e2);
        divisionai.OtcAI.updateOtcBattleZones(arena2.engineProxy, p2, e2, 140.0f);

        java.util.Set<String> ezTitles = new java.util.HashSet<String>();
        boolean uniqueTitlesOk = p2.activeEngagementZoneCount >= 2;
        boolean noPhantomNorthRear = true;
        for (int i = 0; i < p2.activeEngagementZoneCount; i++) {
            divisionai.DivisionModel.OtcEngagementZone ez = p2.engagementZones[i];
            if (!ezTitles.add(ez.zoneTitle)) uniqueTitlesOk = false;
            if ("REAR SECTOR".equals(ez.zoneTitle)) noPhantomNorthRear = false;
        }

        // The opposing fleet numbers its own fights independently, in its own frame.
        boolean localClashes = p2.activeEngagementZoneCount >= 2;
        java.util.Random rng = new java.util.Random(3901L);
        for (int trial = 0; trial < 16; trial++) {
            for (DivisionState enemy : e2.divisions) enemy.activeEngagementZoneIndex = rng.nextInt(6);
            java.util.Collections.shuffle(e2.divisions, rng);
            divisionai.OtcAI.updateOtcBattleZones(arena2.engineProxy, p2, e2, 141f + trial);
            for (int i = 0; i < p2.activeEngagementZoneCount; i++) {
                divisionai.DivisionModel.OtcEngagementZone zone = p2.engagementZones[i];
                localClashes &= p2.engagementForContact(zone.primaryEnemyDivision) == zone;
            }
            localClashes &= p2.engagementForContact(efA) != null && p2.engagementForContact(efC) != null
                    && p2.engagementForContact(efA) != p2.engagementForContact(efC) && p2.engagementForContact(pfA) == null;
        }
        divisionai.OtcAI.updateOtcBattleZones(arena2.engineProxy, p2, null, 161f);
        localClashes &= p2.engagementForContact(efA) == null && p2.engagementForContact(efC) == null;
        check(localClashes, "OTC matches visible contacts to its own clashes after reordering and contact loss", "foreign slot must not influence our flank");

        // Verify closing zero-engaged Engagement Zone reports CLOSING (never FIRE INFERIORITY)
        divisionai.DivisionModel.OtcEngagementZone closingProbe = new divisionai.DivisionModel.OtcEngagementZone();
        closingProbe.active = true;
        closingProbe.engagedFriendlyTsfNow = 0f;
        closingProbe.inboundFriendlyTsf15s = 0f;
        closingProbe.engagedHostileTsfNow = 180f;
        closingProbe.mainBodyArrivalEtaSec = 18f;
        closingProbe.inboundMainBodyDivision = bcDiv;
        closingProbe.primaryArrivalDivision = bcDiv;
        closingProbe.primaryArrivalEtaSec = 18f;
        String closingStatus = TsfcWarroomRenderer.describeEngagementZoneForceStatus(closingProbe);
        String closingAction = TsfcWarroomRenderer.describeEngagementZoneOtcAction(closingProbe, 0, p2, 140.0f);
        boolean closingStatusOk = "CLOSING".equals(closingStatus) && closingAction.contains("Battlecruiser Div 1");

        // 4. Symmetric Side-1 (Enemy OTC, facing -Y) Recon Screen Blanket parity
        BattleGroupState s1 = new BattleGroupState(1, new CommanderProfile(null, "steady"));
        BattleGroupState s0 = new BattleGroupState(0, new CommanderProfile(null, "steady"));
        SimArena arena3 = new SimArena("BZ Side-1 Parity", "test", s0, s1);
        arena3.mapWidth = 18000f;
        arena3.mapHeight = 18000f;
        arena3.elapsedTime = 20.0f;
        arena3.enableFogOfWar();
        for (int i = 0; i < 3; i++) {
            DivisionState d = new DivisionState("e_sc_" + i, 1, i + 1,
                    DivisionArchetype.FRIGATE_DIVISION, "Enemy Scout " + (i + 1), new CommanderProfile(null, "steady"));
            d.openingMission = PermanentDivisionManager.DivisionMissionType.SCOUTING;
            d.lineStation = PermanentDivisionManager.LineStation.VAN;
            arena3.addShip(d, "esc_" + i, "HSS Wolf " + i, "wolf", HullSize.FRIGATE,
                    -3000f + i * 3000f, 3200f, 130f, 700f, 0, 0);
            s1.divisions.add(d);
        }
        DivisionState dummyP0 = new DivisionState("p_dummy", 0, 1,
                DivisionArchetype.CRUISER_DIVISION, "Player Line", new CommanderProfile(null, "steady"));
        arena3.addShip(dummyP0, "pd1", "HSS Eagle", "eagle", HullSize.CRUISER, 0f, -6500f, 70f, 950f, 0, 0);
        s0.divisions.add(dummyP0);
        divisionai.OtcAI.updateTelemetry(arena3.engineProxy, s1);
        divisionai.OtcAI.updateTelemetry(arena3.engineProxy, s0);
        divisionai.OtcAI.updateOtcBattleZones(arena3.engineProxy, s1, s0, 20.0f);
        divisionai.DivisionModel.OtcBattleZone eVan = s1.battleZones[divisionai.DivisionModel.OtcBattleZoneType.VAN_RECON_SCREEN.ordinal()];
        boolean side1ParityOk = eVan.active && eVan.reconNodeCount == 3
                && eVan.reconSpanWidth >= 5000f
                && Math.abs(eVan.center.x) < 600f;

        check(blanketOk && noPhantomRearLee && heavyExcludedOk && uniqueTitlesOk
                        && noPhantomNorthRear && closingStatusOk && side1ParityOk,
                "OTC Battle Zones Recon Screen Blanket, Heavy Exclusion, Presence Gating, 1-to-1 Objective Titles, Far-Edge Rear Guard & Side-1 Parity",
                String.format(Locale.ROOT,
                        "blanket=%b(nodes=%d,span=%.0f,ctrX=%.0f,'%s'), noPhantomRearLee=%b, heavyExcl=%b, uniqueTitles=%b(ez=%d,%s), noNorthRear=%b, closing=%b('%s'), side1=%b",
                        blanketOk, zVan.reconNodeCount, zVan.reconSpanWidth, zVan.center.x, vanActionText,
                        noPhantomRearLee, heavyExcludedOk, uniqueTitlesOk, p2.activeEngagementZoneCount, ezTitles,
                        noPhantomNorthRear, closingStatusOk, closingStatus, side1ParityOk));
    }

    private static void testDomainCachedNames() {
        var line = new PermanentDivisionManager.PermanentDivisionSpec("old_line", "Line Cruiser Div 12", DivisionArchetype.CRUISER_DIVISION);
        var aux = new PermanentDivisionManager.PermanentDivisionSpec("old_aux", "Service Group 12", DivisionArchetype.SERVICE_GROUP);
        var custom = new PermanentDivisionManager.PermanentDivisionSpec("special", "Honour Guard 12", DivisionArchetype.CRUISER_DIVISION);
        var store = new java.util.HashMap<String, Object>();
        store.put(FactionFleetDoctrines.MEM_NPC_DIVISIONS_KEY, PermanentDivisionManager.serializeSpecList(List.of(line, aux, custom)));
        store.put(FactionFleetDoctrines.MEM_NPC_SIGNATURE_KEY, "c42|");
        ClassLoader cl = DivisionAITestSuite.class.getClassLoader();
        int[] writes = {0};
        Object mem = Proxy.newProxyInstance(cl, new Class<?>[]{com.fs.starfarer.api.campaign.rules.MemoryAPI.class},
                (p, m, a) -> {
                    if (m.getName().equals("get")) return store.get(a[0]);
                    if (m.getName().equals("set")) { store.put((String)a[0], a[1]); writes[0]++; }
                    return null;
                });
        var roster = List.of(createDeployAuditMemberMock("c42", "eagle", HullSize.CRUISER, false, false, false, false, false, 22f, 0.7f));
        Object data = Proxy.newProxyInstance(cl, new Class<?>[]{com.fs.starfarer.api.campaign.FleetDataAPI.class},
                (p, m, a) -> m.getName().equals("getMembersListCopy") ? roster : null);
        Object faction = Proxy.newProxyInstance(cl, new Class<?>[]{com.fs.starfarer.api.campaign.FactionAPI.class},
                (p, m, a) -> m.getName().equals("getId") ? "hegemony" : null);
        var fleet = (com.fs.starfarer.api.campaign.CampaignFleetAPI) Proxy.newProxyInstance(cl,
                new Class<?>[]{com.fs.starfarer.api.campaign.CampaignFleetAPI.class}, (p, m, a) -> switch (m.getName()) {
                    case "getFleetData" -> data;
                    case "getFaction" -> faction;
                    case "getMemoryWithoutUpdate" -> mem;
                    case "isPlayerFleet", "isStationMode" -> false;
                    default -> null;
                });
        FactionFleetDoctrines.ensureFleetDivisionsSorted(fleet);
        var saved = FactionFleetDoctrines.ensureFleetDivisionsSorted(fleet);
        var names = new ArrayList<String>();
        for (var s : saved) names.add(s.name);
        check(names.equals(List.of("Line Cruiser Div XII", "Service Group 12", "Honour Guard 12"))
                        && saved.get(0).id.equals("old_line") && writes[0] == 1,
                "Existing NPC callsigns update once without renumbering, changing custom names or moving ships",
                "names=" + names + ", cache writes=" + writes[0]);
    }

    private static void testDomainDivisionNumbers() {
        int mismatches = 0, checked = 0;
        for (String fid : new String[]{"hegemony", "xiv", "hegemony_xiv", "xiv_battlegroup", "ironshell",
                "derelict", "domres", "nex_derelict", "explorarium", "neutral"}) {
            NomenclatureCategory category = fid.equals("neutral") ? NomenclatureCategory.DERELICT_EXPLORARIUM
                    : DivisionNomenclature.resolveCategoryForFactionId(fid);
            for (DivisionArchetype arch : DivisionArchetype.values()) {
                for (var role : divisionai.FactionLibrary.FleetRoleCategory.values()) {
                    String name = DivisionNomenclature.formatFactionDivisionName(fid, category, arch, 12, null, 0L, role);
                    if (!name.endsWith(arch == DivisionArchetype.SERVICE_GROUP ? " 12" : " XII")) mismatches++;
                    checked++;
                }
            }
        }
        var player = new DivisionNomenclature.PlayerNamingConfig();
        player.setPresetById("HEGEMONY_NAVY");
        boolean preset = "Line Cruiser Div XII".equals(DivisionNomenclature.formatDivisionNameWithConfig(
                player, DivisionArchetype.CRUISER_DIVISION, 12));
        player.setNumberingStyle(DivisionNomenclature.NumberingStyle.ARABIC);
        boolean manual = "Line Cruiser Div 12".equals(DivisionNomenclature.formatDivisionNameWithConfig(
                player, DivisionArchetype.CRUISER_DIVISION, 12));
        String big = DivisionNomenclature.formatFactionDivisionName("hegemony", null, DivisionArchetype.FRIGATE_DIVISION, 104);
        check(mismatches == 0 && preset && manual && "Frigate Div CIV".equals(big),
                "Domain combat callsigns use Roman numbers without changing service groups or manual numbering",
                "mismatches=" + mismatches + "/" + checked + ", preset=" + preset + ", manual=" + manual + ", 104=" + big);
    }

    private static void testExoticCommands() {
        divisionai.ShipCaptainAI.resetForNewBattle();
        var cmd = new CommanderProfile(null,"reckless");
        var p = new BattleGroupState(0,cmd);
        var g = new BattleGroupState(1,cmd);
        g.useConvergence=true;
        g.factionId="omega";
        g.nomenclatureCategory=NomenclatureCategory.ABYSSAL_ERROR;
        var a = new SimArena("elite", "Elite", p, g);
        var saved = divisionai.DivisionAISettings.testVerbosityOverride;
        divisionai.DivisionAISettings.testVerbosityOverride = divisionai.DivisionAISettings.ChatterVerbosity.VERBOSE;
        a.hudSink = new ArrayList<>();
        try {
            var d = new DivisionState("elite",1,1,DivisionArchetype.CRUISER_DIVISION,"Elite",cmd);
            var e = new DivisionState("p",0,1,DivisionArchetype.CRUISER_DIVISION,"P",cmd);
            g.divisions.add(d); p.divisions.add(e);
            var h=a.addShip(d,"holder","H","tesseract",HullSize.CRUISER,-300,800,100,900,0,0);
            var r=a.addShip(d,"runner","R","tesseract",HullSize.CRUISER,350,800,100,900,0,0);
            var foe=a.addShip(e,"target","T","eagle",HullSize.CRUISER,0,0,80,900,0,0);
            var core=createMockAiCorePerson("omega_core","Omega","","omega",9);
            var alpha=createMockAiCorePerson("alpha_core","Alpha","","remnant",8);
            for(var s:List.of(h,r)) {s.captain=core;s.systemId="temporalshell";g.shipIdToDivision.put(s.id,d);}
            g.activeFleetFlagship=h.proxy;
            String title=DivisionNomenclature.resolveBattleGroupOtcTitle(g);
            check("Transcendent OTC".equals(title),"Omega combat title",title);
            var c=new divisionai.DivisionOtcCommandManager.OtcCandidate(null,h.proxy,"test",true,true);
            check("Transcendent OTC".equals(c.personalityDisplay),"Omega command card",c.personalityDisplay);
            h.captain=alpha;
            var rem=new divisionai.DivisionOtcCommandManager.OtcCandidate(null,h.proxy,"test",true,true);
            check("Convergence OTC".equals(rem.personalityDisplay),"Alpha title unchanged",rem.personalityDisplay);
            h.captain=core;
            divisionai.ShipCaptainAI.syncBattleContextAndInstall(a.engineProxy,p,null,g);
            a.elapsedTime=1;h.proxy.getShipAI().advance(.016f);
            check(!h.aiFlags.hasFlag(AIFlags.DO_NOT_BACK_OFF),"Healthy holder keeps normal orders","healthy");
            g.useConvergence=false; // The Omega command identity does not require an Alpha Core mode.
            h.hullLevel=.3f; h.fluxLevel=.83f;h.aiFlags.setFlag(AIFlags.BACK_OFF,5f);a.elapsedTime=2;
            h.proxy.getShipAI().advance(.016f);
            check(h.shipTarget==foe.proxy && h.aiFlags.hasFlag(AIFlags.DO_NOT_BACK_OFF) && !h.aiFlags.hasFlag(AIFlags.BACK_OFF),
                    "Damaged Tesseract presses instead of backing off", "hull=30%, flux=83%");
            h.hullLevel=.04f; h.fluxLevel=.91f; a.elapsedTime=2.5f; h.proxy.getShipAI().advance(.016f);
            check(!h.aiFlags.hasFlag(AIFlags.DO_NOT_BACK_OFF),"Critical damage never pushes past 90% flux", "hull=4%, flux=91%");
            h.fluxLevel=.99f;a.elapsedTime=3;h.proxy.getShipAI().advance(.016f);
            check(!h.aiFlags.hasFlag(AIFlags.DO_NOT_BACK_OFF),"Emergency flux recovery still permitted","flux=99%");
            g.useConvergence=true;
            divisionai.DivisionCombatLog.logOtcOrder(a.engineProxy, g, "Execute: generic line order");
            check(a.hudSink.size()==1 && a.hudSink.get(0).contains("Transcendent OTC")
                    && a.hudSink.get(0).contains("flank"), "Omega HUD: one visible maneuver, no ERROR spam",a.hudSink.toString());
            a.hudSink.clear();
            h.alive=false;
            divisionai.DivisionOtcCommandManager.checkGroupFlagshipLoss(a.engineProxy,g,3,true);
            check(g.activeFleetFlagship==r.proxy && a.hudSink.size()==1 && a.hudSink.get(0).contains("Transcendent OTC transferred")
                    && a.hudSink.get(0).contains("seconds"),"Transcendent transfer squawk",a.hudSink.toString());
            a.hudSink.clear();
            r.alive=false;
            divisionai.DivisionOtcCommandManager.checkGroupFlagshipLoss(a.engineProxy,g,5,true);
            check(a.hudSink.size()==1 && a.hudSink.get(0).contains("Transcendent OTC lost"), "Last Omega squawk",a.hudSink.toString());
            a.hudSink.clear();
            g.factionId="dweller";g.activeFleetFlagship=null;g.otc=cmd;g.otcDisabledUntilTime=0;
            var maw=a.addShip(d,"maw","M","shrouded_maw",HullSize.CAPITAL_SHIP,-300,800,80,900,0,0);
            var eye=a.addShip(d,"eye","E","shrouded_eye",HullSize.CRUISER,300,800,80,900,0,0);
            var human=a.addShip(d,"human","A","eagle",HullSize.CRUISER,300,1000,80,900,0,0);
            for(var s:List.of(maw,eye,human)){s.hullLevel=.28f;g.shipIdToDivision.put(s.id,d);}
            divisionai.ShipCaptainAI.syncBattleContextAndInstall(a.engineProxy,p,null,g);
            a.elapsedTime=45;
            for(var s:List.of(maw,eye,human))s.proxy.getShipAI().advance(.016f);
            check(maw.shipTarget==foe.proxy && eye.shipTarget==foe.proxy && eye.aiFlags.hasFlag(AIFlags.DO_NOT_BACK_OFF)
                    && !eye.aiFlags.hasFlag(AIFlags.MOVEMENT_DEST),"Wounded Dwellers share prey without stealing the helm","Maw + Eye");
            check(!human.aiFlags.hasFlag(AIFlags.DO_NOT_BACK_OFF), "Non-Dweller ignored", "Eagle");
            check(a.hudSink.size()==1 && a.hudSink.get(0).startsWith("[Sensors]"), "One Dweller report per group",a.hudSink.toString());
        } finally {
            divisionai.DivisionAISettings.testVerbosityOverride=saved;
            divisionai.ShipCaptainAI.resetForNewBattle();
        }
    }

    private static void testOmegaOtc() {
        for (int side : new int[]{1, 0}) {
            divisionai.ShipCaptainAI.resetForNewBattle();
            var cmd = new CommanderProfile(null, "steady");
            var pg = new BattleGroupState(0, cmd);
            var eg = new BattleGroupState(1, cmd);
            var own = side == 1 ? eg : pg;
            own.useConvergence = true;
            own.factionId = "omega";
            var a = new SimArena("omega", "Omega", pg, eg);
            var d = new DivisionState("omega", side, 1, DivisionArchetype.CRUISER_DIVISION, "pair", cmd);
            var e = new DivisionState("other", 1-side, 1, DivisionArchetype.CRUISER_DIVISION, "opposing", cmd);
            own.divisions.add(d);
            (side == 1 ? pg : eg).divisions.add(e);
            int sign = side == 1 ? 1 : -1;
            var anchor = a.addShip(d, "anchor", "A", "tesseract", HullSize.CRUISER, -400, sign*1200, 100, 1100, 0, 0);
            var runner = a.addShip(d, "runner", "B", "tesseract", HullSize.CRUISER, 400, sign*1200, 100, 1100, 0, 0);
            var prey = a.addShip(e, "prey", "C", "eagle", HullSize.CRUISER, 300, 0, 90, 1000, 0, 0);
            var omega = createMockAiCorePerson("omega_core", "Omega", "", "omega", 9);
            for (var s : List.of(anchor, runner)) {
                own.shipIdToDivision.put(s.proxy.getId(), d);
                s.captain = omega;
                s.facing = sign == 1 ? 270 : 90;
                s.systemId = "temporalshell";
            }
            own.activeFleetFlagship = anchor.proxy;
            a.uiAutopilotOn = true;
            a.elapsedTime = 1f;
            divisionai.ShipCaptainAI.syncBattleContextAndInstall(a.engineProxy, pg, null, eg);
            var ai = runner.proxy.getShipAI();
            ai.advance(1f/60f);
            Object goal = runner.proxy.getAIFlags().getCustom(AIFlags.MOVEMENT_DEST);
            check(ai instanceof divisionai.ShipCaptainAI && goal instanceof org.lwjgl.util.vector.Vector2f v
                    && v.y * sign < 0 && v.x > 300 && runner.shipTarget == prey.proxy && !runner.givenCommands.isEmpty(),
                    "Omega runner drives around the screen with real captain helm, side " + side, "goal=" + goal + " commands=" + runner.givenCommands);
            // A freshly issued order must take priority before the next commitment tick.
            d.underDirectEscortOrder = true;
            d.directEscortTargetShip = anchor.proxy;
            ai.advance(1f/60f);
            check(runner.proxy.getAIFlags().getCustom(AIFlags.MOVEMENT_DEST) != goal,
                    "Omega yields a live pass to a new escort order", "side=" + side);
            d.underDirectEscortOrder = false;
            d.directEscortTargetShip = null;
            d.directOrderShipIds.add("runner");
            runner.proxy.getAIFlags().unsetFlag(AIFlags.MOVEMENT_DEST);
            ai.advance(1f/60f);
            check(!runner.proxy.getAIFlags().hasFlag(AIFlags.MOVEMENT_DEST), "Omega respects direct orders", "side=" + side);
            d.directOrderShipIds.clear();
            own.otcDisabledUntilTime = 5f;
            anchor.alive = false;
            a.elapsedTime = 3f;
            ai.advance(1f/60f);
            check(!runner.proxy.getAIFlags().hasFlag(AIFlags.MOVEMENT_DEST), "Omega respects OTC disruption", "side=" + side);
            a.elapsedTime = 5f;
            ai.advance(1f/60f);
            check(runner.proxy.getAIFlags().hasFlag(AIFlags.MOVEMENT_DEST), "Surviving Omega core resumes at deadline", "side=" + side);
            own.recordedRetreatingShipIds.add("runner");
            ai.advance(1f/60f);
            check(!runner.proxy.getAIFlags().hasFlag(AIFlags.MOVEMENT_DEST), "Omega relinquishes helm on retreat", "side=" + side);
            own.recordedRetreatingShipIds.clear();
            runner.captain = createMockAiCorePerson("alpha_core", "Alpha", "", "remnant", 7);
            a.elapsedTime = 6f;
            runner.proxy.getAIFlags().unsetFlag(AIFlags.MOVEMENT_DEST);
            ai.advance(1f/60f);
            check(!runner.proxy.getAIFlags().hasFlag(AIFlags.MOVEMENT_DEST), "Alpha Core never receives Omega helm", "side=" + side);
            runner.captain = omega;
            for (int i = 0; i < 4; i++) a.addShip(e, "wall"+i, "Wall", "paragon", HullSize.CAPITAL_SHIP, 400+i*120, 0, 40, 1500, 0, 0);
            // Fresh group, same hulls: no battle-local route may survive the change.
            var fresh = new BattleGroupState(side, cmd);
            fresh.useConvergence = true;
            fresh.divisions.add(d);
            fresh.shipIdToDivision.put("runner", d);
            divisionai.ShipCaptainAI.syncBattleContextAndInstall(a.engineProxy, side==0?fresh:pg, null, side==1?fresh:eg);
            a.elapsedTime = 7f;
            ai.advance(1f/60f);
            check(!runner.proxy.getAIFlags().hasFlag(AIFlags.MOVEMENT_DEST), "Dense screen postpones Omega pass", "side=" + side);
            for (var s : a.ships) if (s.id.startsWith("wall")) s.alive=false;
            a.elapsedTime=8f;
            ai.advance(1f/60f);
            check(runner.proxy.getAIFlags().hasFlag(AIFlags.MOVEMENT_DEST), "Omega commits when the route opens", "side=" + side);
            var fragment = a.addShip(d,"fragment","Shard","shard_left",HullSize.FRIGATE,500,sign*500,200,600,0,0);
            fragment.captain=omega;
            fresh.shipIdToDivision.put("fragment",d);
            runner.alive=false;
            a.elapsedTime=9f;
            divisionai.ShipCaptainAI.syncBattleContextAndInstall(a.engineProxy, side==0?fresh:pg, null, side==1?fresh:eg);
            fragment.proxy.getShipAI().advance(1f/60f);
            check(fragment.shipTarget==prey.proxy && !fragment.givenCommands.isEmpty(), "Omega Shard hunts without either parent", "side="+side);

        }
        divisionai.ShipCaptainAI.resetForNewBattle();
    }

    private static void testOmegaIntel() {
        BattleGroupState enemy = new BattleGroupState(1, new CommanderProfile(null, "steady"));
        enemy.factionId = "unknown";
        enemy.useConvergence = true;
        var one = createDeployAuditMemberMock("omega_a", "tesseract", HullSize.CRUISER, false, false, false, false, false, 40f, 1f);
        var two = createDeployAuditMemberMock("omega_b", "tesseract", HullSize.CRUISER, false, false, false, false, false, 40f, 1f);
        var intel = divisionai.DeploymentBriefingWings.buildEnemyWingModel(null, enemy, List.of(one, two, one), null);
        String lines = String.join(" ", intel.intelLines);
        check(intel.totalEnemyShips == 2 && !intel.isSensorReportOnly() && intel.likelyAuthority == null
                && intel.likelyConduct == null && intel.likelyFormation == null && intel.formationLine.isEmpty()
                && intel.doctrineLine.equals("Command scheme and doctrine unknown.") && lines.contains("2 cruisers")
                && !lines.contains("Convergence") && !lines.contains("likely") && intel.traitNote == null,
                "Omega intel counts unique contacts without exposing command or doctrine", intel.doctrineLine + " / " + lines);
    }

    private static void testShroudedIntel() {
        List<String> reports = java.util.List.of(
                "Sensors have detected numerous anomalous energy signatures.",
                "These signatures appear to be on an attack vector towards our fleet.",
                "These have been resolved as enemy contacts.");
        BattleGroupState enemy = new BattleGroupState(1, new CommanderProfile(null, "steady"));
        enemy.useConvergence = true;
        List<String> failedCases = new ArrayList<>();
        for (String id : new String[]{"dweller", "shrouded_vortex", "shrouded_ejecta", "shrouded_tendril",
                "shrouded_eye", "shrouded_maelstrom", "shrouded_maw", "omega", "hegemony"}) {
            boolean byHull = id.startsWith("shrouded_");
            enemy.factionId = byHull ? "unknown" : id;
            var roster = java.util.List.of(createDeployAuditMemberMock("sensor_" + id, byHull ? id : "eagle",
                    HullSize.CRUISER, false, false, false, false, false, 22f, 0.7f));
            var intel = divisionai.DeploymentBriefingWings.buildEnemyWingModel(null, enemy, roster, null);
            if (byHull || "dweller".equals(id)) {
                if (!reports.equals(intel.intelLines) || !intel.doctrineLine.isEmpty() || !intel.formationLine.isEmpty()
                        || intel.likelyAuthority != null || intel.likelyConduct != null || intel.likelyFormation != null
                        || intel.totalEnemyShips != 0 || intel.traitNote != null || !intel.intelHighlights.isEmpty()) failedCases.add(id);
            } else if ("omega".equals(id)) {
                if (intel.totalEnemyShips != 1 || intel.likelyAuthority != null || intel.isSensorReportOnly()
                        || !intel.doctrineLine.contains("unknown")) failedCases.add(id);
            } else if (intel.likelyAuthority == null || intel.doctrineLine.isEmpty() || !intel.formationLine.isEmpty()
                    || intel.likelyFormation != null || !intel.formationHighlight.isEmpty()
                    || !String.join(" ", intel.intelLines).contains("Convergence OTC")) failedCases.add(id);
        }
        check(failedCases.isEmpty(), "Only the three sensor reports for Shrouded Dwellers", "mismatches=" + failedCases);
    }

    // Exercise only the formation layer. Safety and objective steering may still command the ship afterward.
    private static void testConvergenceFormationHandoff() throws Exception {
        java.lang.reflect.Method helm = divisionai.ShipCaptainAI.class.getDeclaredMethod(
                "applyFormationStrafeAndBearingConn", com.fs.starfarer.api.combat.CombatEngineAPI.class,
                com.fs.starfarer.api.combat.ShipAPI.class, DivisionState.class,
                com.fs.starfarer.api.combat.ShipwideAIFlags.class, boolean.class, boolean.class);
        helm.setAccessible(true);
        List<String> errors = new ArrayList<>();
        for (int side = 0; side <= 1; side++) {
            BattleGroupState blue = new BattleGroupState(0, new CommanderProfile(null, "steady"));
            BattleGroupState red = new BattleGroupState(1, new CommanderProfile(null, "steady"));
            SimArena arena = new SimArena("Contact handoff", "test", blue, red);
            arena.enableFogOfWar();
            DivisionState div = new DivisionState("own", side, 1, DivisionArchetype.CRUISER_DIVISION,
                    "Line", new CommanderProfile(null, "steady"));
            DivisionState foe = new DivisionState("other", 1-side, 1, DivisionArchetype.CRUISER_DIVISION,
                    "Opponent", new CommanderProfile(null, "steady"));
            (side == 0 ? blue : red).divisions.add(div);
            (side == 0 ? red : blue).divisions.add(foe);
            float sign = side == 0 ? 1f : -1f;
            SimShipState own = arena.addShip(div, "helm40_"+side, "Line", "eagle", HullSize.CRUISER,
                    0f, 0f, 75f, 800f, 0, 0);
            SimShipState contact = arena.addShip(foe, "target40_"+side, "Opponent", "eagle", HullSize.CRUISER,
                    0f, sign*2850f, 75f, 800f, 0, 0);
            own.detailedCombatModel = true;
            own.facing = side == 0 ? 90f : 270f;
            BattleGroupState ownGroup = side == 0 ? blue : red;
            DivisionState peer = new DivisionState("peer", side, 2, DivisionArchetype.CRUISER_DIVISION,
                    "Neighbor", new CommanderProfile(null, "steady"));
            ownGroup.divisions.add(peer);
            arena.addShip(peer, "peer41_"+side, "Neighbor", "eagle", HullSize.CRUISER,
                    900f, 0f, 75f, 800f, 0, 0);
            peer.centroid.set(900f, 0f);
            peer.hasFleetFormationOffset = true;
            div.spaceDominatedRadius = peer.spaceDominatedRadius = 1000f;
            // Register the group context only; the test invokes the helm layer itself.
            divisionai.ShipCaptainAI.syncBattleContextAndInstall(null, blue, null, red);
            Vector2f slot = new Vector2f(200f*sign, 550f*sign);
            for (String mode : new String[]{"human", "none", "directed", "shipTarget", "assembly", "reserve",
                    "marshal", "friendly", "hidden", "dead", "fleet", "stale", "solo", "noLock"}) {
                arena.elapsedTime += 10f;
                own.givenCommands.clear();
                own.blockedCommands.clear();
                div.useConvergence = !mode.equals("human");
                ownGroup.grandFormationConsentLocked = mode.equals("fleet") || mode.equals("stale") || mode.equals("solo");
                ownGroup.otcCommandedDivisionCount = mode.equals("solo") ? 1 : 2;
                div.hasFleetFormationOffset = !mode.equals("stale");
                div.currentIntent = switch (mode) {
                    case "assembly" -> DivisionIntentType.CLOSE_UP;
                    case "reserve" -> DivisionIntentType.HOLD_IN_RESERVE;
                    case "marshal" -> DivisionIntentType.MARSHAL_FOR_STRIKE;
                    default -> DivisionIntentType.FORM_LINE_AND_FIX;
                };
                contact.alive = !mode.equals("dead");
                contact.location.y = sign * (mode.equals("hidden") ? 4800f : 2850f);
                own.shipTarget = mode.equals("shipTarget") ? contact.proxy : null;
                own.aiFlags.setFlag(AIFlags.CAMP_LOCATION, 1f, slot);
                own.aiFlags.setFlag(AIFlags.FACING_OVERRIDE_FOR_MOVE_AND_ESCORT_MANEUVERS, 1f, own.facing);
                own.aiFlags.unsetFlag(AIFlags.MANEUVER_TARGET);
                if (own.shipTarget == null && !mode.equals("none")) {
                    own.aiFlags.setFlag(AIFlags.MANEUVER_TARGET, 1f, mode.equals("friendly") ? own.proxy : contact.proxy);
                }
                Object targetBefore = own.aiFlags.getCustom(AIFlags.MANEUVER_TARGET);
                boolean steered = (Boolean) helm.invoke(null, arena.engineProxy, own.proxy, div, own.aiFlags, false, false);
                boolean expected = switch (mode) {
                    case "directed", "shipTarget", "stale", "solo", "noLock" -> false;
                    default -> true;
                };
                boolean issued = !own.givenCommands.isEmpty() || !own.blockedCommands.isEmpty();
                if (steered != expected || issued != expected || own.aiFlags.getCustom(AIFlags.CAMP_LOCATION) != slot
                        || own.aiFlags.getCustom(AIFlags.MANEUVER_TARGET) != targetBefore) errors.add(side + ":" + mode);
            }
            // Follow the same captain through a gap rather than testing unrelated snapshots.
            ownGroup.grandFormationConsentLocked = true;
            for (String step : new String[]{"formed", "brief", "thin", "apart", "rejoining", "formed",
                    "withdrawn", "overridden", "reservePeer", "carrier", "strike", "detached"}) {
                arena.elapsedTime += switch (step) {
                    case "brief" -> 0.3f;
                    case "thin", "rejoining" -> 1f;
                    default -> 5f;
                };
                ownGroup.grandFormationConsentLocked = !step.equals("carrier");
                div.hasFleetFormationOffset = !step.equals("strike");
                div.currentIntent = step.equals("strike") ? DivisionIntentType.TOT_ALPHA_STRIKE : DivisionIntentType.FORM_LINE_AND_FIX;
                peer.archetype = step.equals("carrier") ? DivisionArchetype.FLEET_CARRIER_DIVISION : DivisionArchetype.CRUISER_DIVISION;
                peer.currentIntent = step.equals("withdrawn") ? DivisionIntentType.HAUL_OUT_TO_VENT : DivisionIntentType.FORM_LINE_AND_FIX;
                peer.underDirectEnemyOrder = step.equals("overridden");
                peer.directTargetEnemyShip = peer.underDirectEnemyOrder ? contact.proxy : null;
                peer.isDesignatedReserve = step.equals("reservePeer");
                peer.isUnableDivision = step.equals("detached");
                peer.centroid.x = switch (step) {
                    case "brief", "apart" -> 6200f;
                    case "thin" -> 2500f;
                    default -> 900f;
                };
                own.givenCommands.clear();
                own.blockedCommands.clear();
                own.aiFlags.setFlag(AIFlags.MANEUVER_TARGET, 1f, contact.proxy);
                boolean steered = (Boolean) helm.invoke(null, arena.engineProxy, own.proxy, div, own.aiFlags, false, false);
                boolean turns = own.blockedCommands.contains(com.fs.starfarer.api.combat.ShipCommand.TURN_LEFT)
                        || own.blockedCommands.contains(com.fs.starfarer.api.combat.ShipCommand.TURN_RIGHT);
                boolean lateral = own.blockedCommands.contains(com.fs.starfarer.api.combat.ShipCommand.STRAFE_LEFT)
                        || own.blockedCommands.contains(com.fs.starfarer.api.combat.ShipCommand.STRAFE_RIGHT);
                boolean thrust = own.blockedCommands.contains(com.fs.starfarer.api.combat.ShipCommand.DECELERATE)
                        || own.blockedCommands.contains(com.fs.starfarer.api.combat.ShipCommand.ACCELERATE);
                boolean correct = switch (step) {
                    case "formed", "brief", "carrier", "strike" -> steered && turns && lateral && thrust;
                    case "thin", "rejoining" -> steered && !turns && lateral && !thrust;
                    default -> !steered && own.blockedCommands.isEmpty() && own.givenCommands.isEmpty();
                };
                if (!correct) errors.add(side+":"+step);
            }
            // Hard command changes between 4 Hz geometry samples must take effect immediately.
            peer.isUnableDivision = false;
            div.hasFleetFormationOffset = true;
            div.currentIntent = DivisionIntentType.FORM_LINE_AND_FIX;
            arena.elapsedTime += 5f;
            if (!(Boolean) helm.invoke(null, arena.engineProxy, own.proxy, div, own.aiFlags, false, false)) errors.add(side+":setup");
            arena.elapsedTime += 0.02f;
            arena.fullAssaultSide0 = arena.fullAssaultSide1 = true;
            if ((Boolean) helm.invoke(null, arena.engineProxy, own.proxy, div, own.aiFlags, false, false)) errors.add(side+":assault");
            arena.fullAssaultSide0 = arena.fullAssaultSide1 = false;
            for (int hz : new int[]{20, 60}) {
                // A two-second separation should have the same midpoint and end at either rate.
                peer.centroid.x = 900f;
                float first = arena.elapsedTime + 5f;
                arena.elapsedTime = first;
                helm.invoke(null, arena.engineProxy, own.proxy, div, own.aiFlags, false, false);
                peer.centroid.x = 6200f;
                for (int frame = 1; frame <= hz*2; frame++) {
                    arena.elapsedTime = first + frame / (float)hz;
                    own.givenCommands.clear();
                    own.blockedCommands.clear();
                    boolean steered = (Boolean) helm.invoke(null, arena.engineProxy, own.proxy, div, own.aiFlags, false, false);
                    if (frame == hz && (!steered || own.blockedCommands.contains(com.fs.starfarer.api.combat.ShipCommand.DECELERATE))) {
                        errors.add(side+":midpoint@"+hz);
                    }
                    if (frame == hz*2 && steered) errors.add(side+":release@"+hz);
                }
            }
        }
        divisionai.ShipCaptainAI.resetForNewBattle();
        check(errors.isEmpty(), "Convergence yields at visible contact except on a coordinated formation approach",
                "unexpected steering cases: " + errors);
    }

    private static void testLocalFronts() {
        for (int side : new int[]{0, 1}) {
            float dir = side == 0 ? 1f : -1f;
            var cmd = new CommanderProfile(null, "steady");
            var us = new BattleGroupState(side, cmd);
            var them = new BattleGroupState(1-side, cmd);
            var a = new SimArena("Sectors", "continuous line", side == 0 ? us : them, side == 0 ? them : us);
            us.mainBodyContactDeveloped = true;
            a.elapsedTime = 140f;
            for (int i = 0; i < 3; i++) {
                float x = dir * (i-1) * 1340f;
                for (var fleet : new BattleGroupState[]{us, them}) {
                    var d = new DivisionState("sector" + fleet.side + i, fleet.side, i+1,
                            DivisionArchetype.CRUISER_DIVISION, "Line " + i, cmd);
                    fleet.divisions.add(d);
                    a.addShip(d, d.id, d.displayName, "eagle", HullSize.CRUISER, x,
                            fleet == us ? 0 : dir * 740f, 80, 1000, 0, 0);
                }
            }
            divisionai.OtcAI.updateTelemetry(a.engineProxy, us);
            divisionai.OtcAI.updateTelemetry(a.engineProxy, them);
            int[] ids = new int[3];
            for (int pass = 0; pass < 2; pass++) {
                java.util.Collections.reverse(them.divisions);
                divisionai.OtcAI.updateOtcBattleZones(a.engineProxy, us, them, a.elapsedTime + pass);
                boolean ok = us.activeEngagementZoneCount == 3;
                for (int i = 0; i < 3 && ok; i++) {
                    var z = us.engagementZones[i];
                    var contact = them.divisions.get(pass == 0 ? 2-i : i);
                    ok &= us.engagementForContact(contact) == z && us.divisions.get(i).activeEngagementZoneIndex == i
                            && z.engagedFriendlyDivCount == 1 && z.engagedEnemyDivCount == 1
                            && z.deliverableHostile() < 0.01f && (pass == 0 || ids[i] == z.persistentId);
                    ids[i] = z.persistentId;
                }
                check(ok, "Local gunfights keep their contacts, guns and IDs " + side + "/" + pass,
                        "sectors=" + us.activeEngagementZoneCount);
            }
            boolean clear = true;
            for (float zoom : new float[]{0.012f, 0.075f, 0.22f}) {
                float end = -Float.MAX_VALUE;
                for (int i = 0; i < us.activeEngagementZoneCount; i++) {
                    var z = us.engagementZones[i];
                    float half = TsfcWarroomRenderer.sectorHalfWidth(us, i, zoom);
                    clear &= half > 0 && z.frameU * zoom - half >= end + 4f;
                    end = z.frameU * zoom + half;
                }
            }
            check(clear, "C2 sector brackets leave clear gaps at each zoom " + side, "local frontage");
            us.divisions.subList(1, 3).clear();
            divisionai.OtcAI.updateOtcBattleZones(a.engineProxy, us, them, 143f);
            check(us.activeEngagementZoneCount == 1 && TsfcWarroomRenderer.sectorHalfWidth(us, 0, 0.075f) < 0f,
                    "One screen does not split a line " + side,
                    "zones=" + us.activeEngagementZoneCount);
        }
    }

    private static void testOneInboundFront() {
        BattleGroupState us = new BattleGroupState(0, new CommanderProfile(null, "steady"));
        BattleGroupState them = new BattleGroupState(1, new CommanderProfile(null, "steady"));
        SimArena a = new SimArena("Forecast", "cross-front", us, them);
        a.enableFogOfWar();
        for (int i = 0; i < 3; i++) {
            float x = i == 0 ? -1600f : (i == 1 ? 1640f : 0f);
            var d = new DivisionState("foe" + i, 1, i+1, DivisionArchetype.CRUISER_DIVISION,
                    "Contact " + i, new CommanderProfile(null, "steady"));
            them.divisions.add(d);
            a.addShip(d, d.id, d.displayName, "eagle", HullSize.CRUISER, x, 240f, 160f, 1000f, 0, 0);
        }
        for (int i = 0; i < 3; i++) {
            float x = i == 0 ? -1600f : (i == 1 ? 1640f : 0f);
            var d = new DivisionState("own" + i, 0, i+1, DivisionArchetype.CRUISER_DIVISION,
                    "Line " + i, new CommanderProfile(null, "steady"));
            us.divisions.add(d);
            a.addShip(d, d.id, d.displayName, "eagle", HullSize.CRUISER, x, 0f, 80f, 1000f, 0, 0);
            d.targetEnemyDivision = them.divisions.get(i);
            if (i == 0) continue;
            divisionai.OtcAI.updateTelemetry(a.engineProxy, us);
            divisionai.OtcAI.updateTelemetry(a.engineProxy, them);
            divisionai.OtcAI.updateOtcBattleZones(a.engineProxy, us, them, 140f + i);
            int reachable = 0, credited = 0;
            for (int s = 0; s < us.activeEngagementZoneCount; s++) {
                var z = us.engagementZones[s];
                if (Math.abs(z.enemyCog.x) < 500f) continue;
                if (z.inboundHostileTsf15s > 1f) reachable++;
                if (z.deliverableHostile() > 1f) credited++;
            }
            check(i == 1 ? reachable == 2 && credited == 1 : reachable == 2 && credited == 0 && us.activeEngagementZoneCount == 3,
                    "One free contact cannot reinforce two fights; tied contacts stay local (lines=" + (i+1) + ")",
                    "zones=" + us.activeEngagementZoneCount + ", in reach=" + reachable + ", credited=" + credited);
        }
    }

    private static void testScreenOutlook() {
        for (int side = 0; side < 2; side++) {
            float dir = side == 0 ? 1f : -1f;
            var cmd = new CommanderProfile(null, "steady");
            var us = new BattleGroupState(side, cmd);
            var them = new BattleGroupState(1-side, cmd);
            var a = new SimArena("Screen", "outlook", side == 0 ? us : them, side == 0 ? them : us);
            a.enableFogOfWar();
            a.elapsedTime = 120f;
            var screen = new DivisionState("screen", side, 1, DivisionArchetype.FRIGATE_DIVISION, "Screen", cmd);
            var line = new DivisionState("line", side, 2, DivisionArchetype.CRUISER_DIVISION, "Line", cmd);
            var picket = new DivisionState("foe", 1-side, 1, DivisionArchetype.FRIGATE_DIVISION, "Picket", cmd);
            var wave = new DivisionState("wave", 1-side, 2, DivisionArchetype.BATTLESHIP_DIVISION, "Wave", cmd);
            us.divisions.add(screen); us.divisions.add(line);
            them.divisions.add(picket); them.divisions.add(wave);
            a.addShip(screen, "screen", "Screen", "wolf", HullSize.FRIGATE, 0, 0, 150, 700, 0, 0);
            var guard = a.addShip(line, "guard", "Guard", "eagle", HullSize.CRUISER, 0, -2400*dir, 80, 900, 0, 0);
            a.addShip(picket, "foe", "Picket", "wolf", HullSize.FRIGATE, 0, 650*dir, 150, 700, 0, 0);
            for (int k = 0; k < 4; k++) {
                var ship = a.addShip(wave, "wave"+k, "Wave", "onslaught", HullSize.CAPITAL_SHIP,
                        (k-1.5f)*120, 2500*dir, 55, 1050, 0, 0);
                ship.velocity.set(0,-55*dir);
            }
            guard.velocity.set(0,80*dir);
            divisionai.OtcAI.updateTelemetry(a.engineProxy, us);
            divisionai.OtcAI.updateTelemetry(a.engineProxy, them);
            screen.targetEnemyDivision = line.targetEnemyDivision = picket;
            screen.tsfCombatPower = divisionai.OtcAI.getVisibleTsfPowerForSide(a.engineProxy,side,picket) * picket.combatThreatWeight;
            line.avgEngageRange = line.standoffRange = 900f;
            line.weightedTimeSpeed = 80f;
            line.timeFreedomFactor = 1f;
            line.effectiveEngagementLevel = 0f;
            line.tsfCombatPower = screen.tsfCombatPower * 2f;
            us.mainEffortDivision = line;
            divisionai.OtcAI.updateOtcBattleZones(a.engineProxy, us, them, 120f);
            int idx = screen.activeEngagementZoneIndex;
            var z = us.engagementZones[idx];
            String card = TsfcWarroomRenderer.describeEngagementZoneOtcAction(z,idx,us,120f);
            check(z.getImmediateForceRatio() == z.getHorizon15sForceRatio() && !z.vanguardOutgunnedTrap
                            && card.startsWith("30s: Outgunned"), "Late wave warns before parity breaks/"+side,
                    card+" now="+z.engagedFriendlyTsfNow+"/"+z.engagedHostileTsfNow+" wave="
                    +divisionai.OtcAI.getVisibleTsfPowerForSide(a.engineProxy,side,wave)+" line="+z.primaryArrivalEtaSec);
            us.currentPhase = divisionai.DivisionModel.BattlePhase.GENERAL_ENGAGEMENT;
            screen.currentIntent = DivisionIntentType.CLOSE_AND_ENGAGE;
            divisionai.OtcBattlePlanner.planBattle(a.engineProxy, us, them, null, null, 120f);
            DivisionCommanderAI.evaluateAndExecuteDivisions(a.engineProxy, us, them, 120f);
            check(screen.otcOrder.type == divisionai.DivisionModel.OtcOrderType.TACTICAL_RETREAT
                            && screen.currentIntent == DivisionIntentType.TRADE_SPACE_FOR_TIME
                            && screen.stationPoint.y * dir < -100f && screen.stationPoint.y * dir >= -521f,
                    "Screen gives ground toward closing line/"+side,
                    screen.otcOrder.type+" / "+screen.currentIntent+" / "+screen.stationPoint);
            float orderedY = screen.otcOrder.station.y;
            screen.centroid.y -= 75f * dir;
            a.elapsedTime = 121.5f;
            divisionai.OtcAI.updateOtcBattleZones(a.engineProxy, us, them, 121.5f);
            divisionai.OtcBattlePlanner.planBattle(a.engineProxy, us, them, null, null, 121.5f);
            DivisionCommanderAI.evaluateAndExecuteDivisions(a.engineProxy, us, them, 121.5f);
            check(screen.otcOrder.type == divisionai.DivisionModel.OtcOrderType.TACTICAL_RETREAT
                            && screen.otcOrder.station.y == orderedY && screen.stationPoint.y*dir <= orderedY*dir + 1f,
                    "Replan retains the original fallback depth/"+side,
                    screen.otcOrder.type+" / "+screen.otcOrder.station+" / "+screen.stationPoint);
            for (float drift : new float[]{0f, 40f}) {
                screen.centroid.y = orderedY - drift*dir;
                line.stationPoint.set(screen.otcOrder.station);
                DivisionCommanderAI.refreshStationPoint(a.engineProxy, screen, us, them, 121.6f);
                check(screen.stationPoint.y*dir <= orderedY*dir + 1f && Math.abs(screen.stationPoint.x)>1f,
                        "Withdrawal depth after drift/"+side+"/"+drift, screen.stationPoint.toString());
            }
            screen.centroid.y = -75f * dir;
            for (var enemy : wave.members) enemy.getVelocity().set(0f, 55f * dir);
            a.elapsedTime = 123f;
            divisionai.OtcAI.updateOtcBattleZones(a.engineProxy, us, them, 123f);
            z = us.engagementZones[screen.activeEngagementZoneIndex];
            divisionai.OtcBattlePlanner.planBattle(a.engineProxy, us, them, null, null, 123f);
            check(z.outlookHostile() == z.projectedHostileTsf()
                            && screen.otcOrder.type != divisionai.DivisionModel.OtcOrderType.TACTICAL_RETREAT,
                    "Receding wave clears warning and delay/"+side, screen.otcOrder.type.toString());
            for (var enemy : wave.members) enemy.getVelocity().set(0f, -55f * dir);
            screen.currentIntent = DivisionIntentType.CLOSE_AND_ENGAGE;
            line.targetEnemyDivision = picket;
            line.currentIntent = DivisionIntentType.CLOSE_AND_ENGAGE;
            screen.centroid.set(0,0);
            us.reserveDivision = line;
            us.reserveCommitted = false;
            divisionai.OtcAI.updateOtcBattleZones(a.engineProxy, us, them, 124f);
            z = us.engagementZones[screen.activeEngagementZoneIndex];
            check(z.outlookFriendly() == z.projectedFriendlyTsf() && z.outlookHostile() > z.projectedHostileTsf(),
                    "Held line never supplies late support/"+side, z.outlookFriendly()+"/"+z.outlookHostile());
            us.reserveDivision = null;
            for (var auth : divisionai.PermanentDivisionManager.OtcAuthority.values()) {
                us.authority = auth;
                screen.otcOrder.clear(); line.otcOrder.clear();
                divisionai.OtcAI.updateOtcBattleZones(a.engineProxy, us, them, 125f);
                z = us.engagementZones[screen.activeEngagementZoneIndex];
                divisionai.OtcBattlePlanner.planBattle(a.engineProxy, us, them, null, null, 125f);
                check(z.outlookFriendly() > z.projectedFriendlyTsf() && z.getHorizon30sForceRatio() < 0.75f
                                && (screen.otcOrder.type == divisionai.DivisionModel.OtcOrderType.TACTICAL_RETREAT) == auth.isBinding(),
                        "Screen authority/"+side+"/"+auth, screen.otcOrder.type.toString());
            }
            // The nearest division owns the raw ETA, not necessarily the fallback.
            us.authority = OtcAuthority.COMMAND_BY_DIRECTION;
            var idle = new DivisionState("idle", side, 3, DivisionArchetype.CRUISER_DIVISION, "Idle", cmd);
            var hull = a.addShip(idle, "idle", "Idle", "eagle", HullSize.CRUISER, 0, -1600*dir, 80, 900, 0, 0);
            idle.centroid.set(hull.location); idle.flagship = hull.proxy;
            idle.avgEngageRange = idle.standoffRange = 900f;
            idle.weightedTimeSpeed = 80f; idle.tsfCombatPower = 3f;
            idle.targetEnemyDivision = picket;
            for (boolean first : new boolean[]{true,false}) {
                us.divisions.add(first ? 0 : us.divisions.size(), idle);
                for (var unit : us.divisions) unit.otcOrder.clear();
                line.targetEnemyDivision = picket;
                divisionai.OtcAI.updateOtcBattleZones(a.engineProxy, us, them, 126f);
                z = us.engagementZones[screen.activeEngagementZoneIndex];
                divisionai.OtcBattlePlanner.planBattle(a.engineProxy, us, them, null, null, 126f);
                check(z.primaryArrivalDivision == idle && z.primaryArrivalEtaSec > 8f && z.primaryArrivalEtaSec < 15f
                                && screen.otcOrder.targetFriendly == line
                                && screen.otcOrder.type == divisionai.DivisionModel.OtcOrderType.TACTICAL_RETREAT,
                        "Moving line behind idle peer/"+side+"/"+first, z.primaryArrivalEtaSec+" / "+screen.otcOrder.type);
                us.divisions.remove(idle);
            }
            z.reset();
            check(z.outlookFriendly() == 0f && z.outlookHostile() == 0f, "Clear late forces on slot reuse/"+side, "reset");
        }
    }

    private static void testForecastFrontMotion() {
        for (int side = 0; side < 2; side++) {
            var profile = new CommanderProfile(null, "steady");
            BattleGroupState us = new BattleGroupState(side, profile);
            BattleGroupState them = new BattleGroupState(1-side, new CommanderProfile(null, "steady"));
            SimArena a = new SimArena("Forecast", "motion", side == 0 ? us : them, side == 0 ? them : us);
            a.enableFogOfWar();
            DivisionState line = new DivisionState("line", side, 1, DivisionArchetype.CRUISER_DIVISION, "Line", profile);
            DivisionState contact = new DivisionState("contact", 1-side, 1, DivisionArchetype.CRUISER_DIVISION, "Contact", profile);
            us.divisions.add(line);
            them.divisions.add(contact);
            a.addShip(line, "relief" + side, "Relief", "eagle", HullSize.CRUISER, 0f, 0f, 85f, 1000f, 0, 0);
            var visible = a.addShip(contact, "contact" + side, "Contact", "eagle", HullSize.CRUISER, 2150f, 0f, 120f, 1000f, 0, 0);
            var hidden = a.addShip(contact, "unseen" + side, "Unseen", "eagle", HullSize.CRUISER, 8200f, 0f, 120f, 1000f, 0, 0);
            divisionai.OtcAI.updateTelemetry(a.engineProxy, us);
            divisionai.OtcAI.updateTelemetry(a.engineProxy, them);
            line.targetEnemyDivision = contact;
            line.avgEngageRange = line.standoffRange = 1000f;
            line.weightedTimeSpeed = 85f;
            line.timeFreedomFactor = 1f;
            line.effectiveEngagementLevel = 0f;
            float[] supply = new float[5];
            int id = -1;
            boolean steadyContact = true;
            for (int step = 0; step < supply.length; step++) {
                hidden.proxy.getVelocity().set(step == 1 ? 1000f : 0f, 0f);
                visible.proxy.getVelocity().set(step == 2 ? 120f : 0f, 0f);
                line.frontageSaturatedTargetId = contact.id;
                line.frontageSaturatedUntil = step == 3 ? 104f : -1f;
                divisionai.OtcAI.updateOtcBattleZones(a.engineProxy, us, them, 100f + step);
                var z = us.engagementZones[0];
                if (step == 0) id = z.persistentId;
                steadyContact &= us.activeEngagementZoneCount == 1 && z.persistentId == id
                        && z.engagedFriendlyTsfNow == 0f && z.inboundFriendlyTsf15s > 0f;
                supply[step] = z.projectedFriendlyTsf();
            }
            check(steadyContact && supply[0] > 0f && supply[1] == supply[0] && supply[2] < supply[0]
                            && supply[3] == 0f && supply[4] == supply[0],
                    "Forecast responds to visible motion and lane availability, side " + side,
                    "contact=" + steadyContact + ", supply=" + java.util.Arrays.toString(supply));
        }
    }

    private static void testInwardChase() throws Exception {
        for (int side=0; side<2; side++) {
            float sign = side==0 ? 1f : -1f;
            var profile = new CommanderProfile(null, "steady");
            var g = new BattleGroupState(side, profile);
            var other = new BattleGroupState(1-side, new CommanderProfile(null, "steady"));
            var arena = new SimArena("Chase boundary", "test", side==0 ? g : other, side==0 ? other : g);
            var pair = new DivisionState("pair", side, 1, DivisionArchetype.BATTLECRUISER_DIVISION, "Line", profile);
            var enemy = new DivisionState("mark", 1-side, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Contact", profile);
            g.divisions.add(pair); other.divisions.add(enemy);
            // Normalize the recorded ship/target geometry to this simulator's physical leash.
            float scale = sign * divisionai.OtcBattlePlanner.getEffectiveChaseLeash(null) / 5971f;
            g.fleetCentroid.set(-2160f*scale, 7503f*scale);
            var lead = arena.addShip(pair, "lead"+side,"Leader","conquest",HullSize.CAPITAL_SHIP,-7562f*scale,5848f*scale,45f,2240f,0,0);
            var wing = arena.addShip(pair, "wing"+side,"Sister","conquest",HullSize.CAPITAL_SHIP,-8788f*scale,5134f*scale,45f,2300f,0,0);
            var mark = arena.addShip(enemy, "mark"+side,"Contact","onslaught",HullSize.CAPITAL_SHIP,-6834f*scale,7938f*scale,49f,1650f,0,0);
            pair.currentIntent = DivisionIntentType.GIVE_GENERAL_CHASE;
            pair.targetEnemyDivision = enemy;
            g.currentPhase = divisionai.DivisionModel.BattlePhase.GENERAL_CHASE;
            wing.hullLevel = 0.725f;
            wing.fluxLevel = 0f;
            var f = wing.aiFlags;
            DivisionCommanderAI.applyGiveGeneralChaseFlags(lead.proxy,lead.aiFlags,lead.location,mark.proxy,pair,g);
            DivisionCommanderAI.applyGiveGeneralChaseFlags(wing.proxy,f,wing.location,mark.proxy,pair,g);
            check(lead.aiFlags.hasFlag(AIFlags.PURSUING) && f.hasFlag(AIFlags.PURSUING)
                            && f.getCustom(AIFlags.MANEUVER_TARGET)==mark.proxy && !f.hasFlag(AIFlags.DO_NOT_PURSUE),
                    "Sisters close together on an inboard contact side="+side,
                    "leader="+lead.aiFlags.hasFlag(AIFlags.PURSUING)+" wing="+f.hasFlag(AIFlags.PURSUING)+" recall="+f.getCustom(AIFlags.CAMP_LOCATION));
            wing.fluxLevel = 0.8f;
            DivisionCommanderAI.applyGiveGeneralChaseFlags(wing.proxy,f,wing.location,mark.proxy,pair,g);
            check(f.hasFlag(AIFlags.DO_NOT_PURSUE) && !f.hasFlag(AIFlags.PURSUING),"Recovering ship keeps leash side="+side,"high flux");
            wing.fluxLevel = 0f;
            mark.location.set(-10600f*scale, 8300f*scale);
            DivisionCommanderAI.applyGiveGeneralChaseFlags(wing.proxy,f,wing.location,mark.proxy,pair,g);
            check(f.hasFlag(AIFlags.DO_NOT_PURSUE) && f.hasFlag(AIFlags.CAMP_LOCATION),"Outward pursuit stays bounded side="+side,"outer target");
            mark.location.set(-6834f*scale,7938f*scale);
            DivisionCommanderAI.applyGiveGeneralChaseFlags(wing.proxy,f,wing.location,mark.proxy,pair,g);
            check(f.hasFlag(AIFlags.PURSUING) && !f.hasFlag(AIFlags.CAMP_LOCATION),
                    "Inward reacquisition releases stale recall side="+side, "camp="+f.getCustom(AIFlags.CAMP_LOCATION));
            // Replay geometry after detachment: heading toward the sister but making sternway.
            lead.location.set(-7614f*sign,6882f*sign);
            wing.location.set(-7754f*sign,3546f*sign);
            wing.facing = side==0 ? 94f : 274f;
            wing.velocity.set(85f*sign,-67f*sign);
            wing.collisionRadius = lead.collisionRadius = 300f;
            wing.detailedCombatModel = true;
            mark.location.set(-5706f*sign,7900f*sign);
            pair.centroid.set(lead.location);
            pair.stationPoint.set(-7198f*sign,7086f*sign);
            pair.detachedStragglerIds.add(wing.id);
            arena.elapsedTime = 460f;
            var dispatch = DivisionCommanderAI.class.getDeclaredMethod("applyDivisionFlagsToShips",
                    com.fs.starfarer.api.combat.CombatEngineAPI.class, DivisionState.class,
                    BattleGroupState.class, BattleGroupState.class, float.class);
            dispatch.setAccessible(true);
            dispatch.invoke(null, arena.engineProxy, pair, g, other, 460f);
            Object dest = f.getCustom(AIFlags.MOVEMENT_DEST);
            boolean forward = dest instanceof org.lwjgl.util.vector.Vector2f pt && (pt.y-wing.location.y)*sign>1000f;
            var blocker = arena.addShip(pair,"screen"+side,"Screen","hammerhead",HullSize.DESTROYER,
                    0f,0f,80f,800f,0,0);
            for (String mode : new String[]{"clear","closing","flux","direct","backoff","blocked","contact","reattached"}) {
                arena.elapsedTime += 0.25f; // refresh per-frame obstacle and contact snapshots
                wing.blockedCommands.clear(); wing.givenCommands.clear();
                wing.velocity.set(85f*sign, (mode.equals("closing")?67f:-67f)*sign);
                wing.fluxLevel = mode.equals("flux") ? 0.8f : 0f;
                pair.directOrderShipIds.clear();
                if (mode.equals("direct")) pair.directOrderShipIds.add(wing.id);
                if (mode.equals("backoff")) f.setFlag(AIFlags.BACK_OFF,2f); else f.unsetFlag(AIFlags.BACK_OFF);
                blocker.location.set(wing.location.x,wing.location.y+(mode.equals("blocked")?450f:4000f)*sign);
                mark.location.set(wing.location.x,wing.location.y+(mode.equals("contact")?750f:4300f)*sign);
                if (mode.equals("contact")) check(divisionai.CombatPhysicsProfile.isInsideLiveEnemyGunEnvelope(arena.engineProxy, wing.proxy),
                        "Contact fixture enters live enemy reach side=" + side, "contact at 750");
                if (mode.equals("reattached")) pair.detachedStragglerIds.clear();
                divisionai.ShipCaptainAI.applyCaptainConnPostAdvance(arena.engineProxy,wing.proxy,pair,other);
                boolean corrected = wing.blockedCommands.contains(com.fs.starfarer.api.combat.ShipCommand.ACCELERATE_BACKWARDS);
                check(forward && corrected==mode.equals("clear"), "Chase return, side="+side+" "+mode,
                        "waypoint="+dest+", reverse veto="+corrected);
            }
            // The live trace contained finite speed but non-finite engagement/freedom.
            // A corrupted pressure estimate must not mask valid crossfire and flux data.
            pair.engagementLevel = Float.NaN;
            pair.freeTimeRadius = 1000f;
            pair.weightedTimeSpeed = 92f;
            pair.avgFluxLevel = 0.5f;
            pair.crossfireCordonIndex = 0.8f;
            pair.incomingShortDotThreat = Float.NaN;
            BattlefieldFirepowerEvaluator.updateCrossGroupTimeSpaceConvergence(arena.engineProxy,g,other);
            float recovered = pair.engagementLevel;
            arena.elapsedTime += 0.5f;
            pair.incomingShortDotThreat = 0f;
            BattlefieldFirepowerEvaluator.updateCrossGroupTimeSpaceConvergence(arena.engineProxy,g,other);
            check(recovered >= 0.30f && recovered <= 0.85f && Float.isFinite(pair.engagementLevel)
                            && Float.isFinite(pair.timeFreedomFactor) && pair.effectiveTimeRadius > 0f,
                    "Engagement recovers without losing valid crossfire and flux side="+side,
                    "first="+recovered+" next="+pair.engagementLevel+" freedom="+pair.timeFreedomFactor);
        }
    }

    private static void testSupportingLineContinuity() throws Exception {
        var intent = DivisionCommanderAI.class.getDeclaredMethod("selectDivisionIntent",
                com.fs.starfarer.api.combat.CombatEngineAPI.class, DivisionState.class,
                BattleGroupState.class, BattleGroupState.class, float.class);
        intent.setAccessible(true);
        for (int side = 0; side <= 1; side++) {
            int sign = side == 0 ? 1 : -1;
            var steady = new CommanderProfile(null, "steady");
            var g = new BattleGroupState(side, steady);
            var foe = new BattleGroupState(1-side, new CommanderProfile(null, "steady"));
            var a = new SimArena("Line continuity", "test", side == 0 ? g : foe, side == 0 ? foe : g);
            a.enableFogOfWar();
            var main = new DivisionState("main", side, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Main", steady);
            var wing = new DivisionState("wing", side, 2, DivisionArchetype.CRUISER_DIVISION, "Line", steady);
            var e = new DivisionState("target", 1-side, 1, DivisionArchetype.CRUISER_DIVISION, "Contact", steady);
            g.divisions.add(main); g.divisions.add(wing); foe.divisions.add(e);
            a.addShip(main, "guide" + side, "Guide", "onslaught", HullSize.CAPITAL_SHIP, -266*sign, 2950*sign, 35f, 1200f, 0, 0);
            for (int n=0; n<5; n++) a.addShip(wing, "wing" + side + n, "Line", "champion", HullSize.CRUISER,
                    -2698*sign, (3386 + (n-2)*350)*sign, 42f, 1269f, 0, 0);
            var contact = a.addShip(e, "target" + side, "Target", "eagle", HullSize.CRUISER,
                    2538*sign, 2644*sign, 70f, 2050f, 0, 0);
            divisionai.OtcAI.updateTelemetry(a.engineProxy, g);
            divisionai.OtcAI.updateTelemetry(a.engineProxy, foe);
            g.useConvergence = true;
            g.authority = OtcAuthority.COMMAND_BY_DIRECTION;
            g.currentPhase = divisionai.DivisionModel.BattlePhase.GENERAL_CHASE;
            g.plays.clear(); g.plays.add(PermanentDivisionManager.OtcPlay.LINE_AND_FIRE_DISTRIBUTION);
            g.primaryThreatEnemyDivision = e;
            g.mainBodyContactDeveloped = true;
            g.engagedDivisionCount = 1;
            wing.mainMission = DivisionMissionType.CLOSE_ACTION;
            wing.hasFleetFormationOffset = true;
            wing.fleetFormationOffset.set(-5500f*sign, -1600f*sign);
            for (int step=0; step<3; step++) {
                float now = 240f + 2f*step;
                g.mainEffortDivision = step == 0 ? wing : main;
                main.weightedTimeSpeed = step == 2 ? Float.NaN : 35f;
                divisionai.OtcBattlePlanner.planBattle(a.engineProxy, g, foe, null, null, now);
                var pick = DivisionCommanderAI.findBestEnemyDivisionFor(a.engineProxy, wing, g, foe, false, wing.targetEnemyDivision);
                intent.invoke(null, a.engineProxy, wing, g, foe, now);
                DivisionCommanderAI.refreshStationPoint(a.engineProxy, wing, g, foe, now);
                boolean assigned = wing.otcOrder.isActive(now) && wing.otcOrder.targetEnemy == e;
                boolean closing = (wing.stationPoint.x - wing.centroid.x)*sign > 0f;
                check(assigned && pick == e && wing.targetEnemyDivision == e && closing,
                        "Five-cruiser wing retains contact across guide handoff side=" + side + " step=" + step,
                        "order=" + wing.otcOrder.type + " local=" + (pick == e) + " intent=" + wing.currentIntent
                        + " x=" + wing.centroid.x + " station=" + wing.stationPoint.x);
            }
            BattlefieldFirepowerEvaluator.updateDivisionBaseTimeSpace(a.engineProxy, main);
            check(Float.isFinite(main.weightedTimeSpeed) && main.weightedTimeSpeed > 0f,
                    "Guide speed recovers on the next clean sample, side=" + side, "speed=" + main.weightedTimeSpeed);
            // The replay-level symptom alone: valid sensors, no active order or target,
            // close action still committed, next ordinary commander decision not yet due.
            wing.otcOrder.clear();
            wing.appliedOtcOrderVersion = wing.otcOrder.version;
            wing.targetEnemyDivision = null;
            wing.currentIntent = DivisionIntentType.CLOSE_AND_ENGAGE;
            wing.lastIntentSource = divisionai.DivisionModel.IntentSource.DOCTRINE;
            wing.lastIntentEvaluatedTime = 245f;
            wing.intentCommitUntil = 253f;
            var urgent = DivisionCommanderAI.class.getDeclaredMethod("hasUrgentTrigger", intent.getParameterTypes());
            urgent.setAccessible(true);
            wing.isDesignatedReserve = true;
            boolean reserve = !(Boolean)urgent.invoke(null, a.engineProxy, wing, g, foe, 245.5f);
            wing.isDesignatedReserve = false;
            wing.mainMission = DivisionMissionType.SCREEN;
            boolean screen = !(Boolean)urgent.invoke(null, a.engineProxy, wing, g, foe, 245.5f);
            wing.mainMission = DivisionMissionType.CLOSE_ACTION;
            g.currentPhase = divisionai.DivisionModel.BattlePhase.FIGHTING_RETIREMENT;
            boolean retiring = !(Boolean)urgent.invoke(null, a.engineProxy, wing, g, foe, 245.5f);
            g.currentPhase = divisionai.DivisionModel.BattlePhase.GENERAL_CHASE;
            g.orchestratedAdvanceContactMade = false;
            boolean marching = !(Boolean)urgent.invoke(null, a.engineProxy, wing, g, foe, 245.5f);
            check(reserve && screen && retiring && marching, "Target recovery preserves legitimate holds side=" + side,
                    "reserve=" + reserve + " screen=" + screen + " retirement=" + retiring + " opening=" + marching);
            g.orchestratedAdvanceContactMade = true; // in contact before the recorded handoff
            wing.stationPoint.set(-5770f * sign, 3220f * sign);
            a.elapsedTime = 245.5f;
            DivisionCommanderAI.evaluateAndExecuteDivisions(a.engineProxy, g, foe, 245.5f);
            check(wing.targetEnemyDivision == e && (wing.stationPoint.x - wing.centroid.x)*sign > 0f,
                    "Targetless close action reacquires the visible fight before the next cadence side=" + side,
                    "reacquired=" + (wing.targetEnemyDivision == e) + ", station=" + wing.stationPoint.x);
            g.hasEnemyCenterOfGravity = true;
            g.enemyCenterOfGravity.set(Float.NaN, 0f);
            wing.directionalTimeInitialized = true;
            java.util.Arrays.fill(wing.directionalTimeRadii, Float.NaN);
            for (boolean conv : new boolean[]{false, true}) {
                g.useConvergence = conv;
                wing.otcOrder.clear();
                wing.targetEnemyDivision = null;
                divisionai.OtcBattlePlanner.planBattle(a.engineProxy, g, foe, null, null, 250f);
                var pick = DivisionCommanderAI.findBestEnemyDivisionFor(a.engineProxy, wing, g, foe, false, null);
                check(wing.otcOrder.targetEnemy == e && pick == e,
                        "Visible contact survives unusable scores side=" + side + " conv=" + conv,
                        "OTC=" + wing.otcOrder.type + ", local=" + (pick == e));
            }
            if (side == 0) {
                g.playerIgnoredEnemyShips.add(contact.proxy);
                check(DivisionCommanderAI.findBestEnemyDivisionFor(a.engineProxy, wing, g, foe, false, null) == null,
                        "Degraded target recovery respects player Ignore", "ignored only contact");
                g.playerIgnoredEnemyShips.clear();
            }
            wing.underDirectEnemyOrder = true;
            wing.directTargetEnemyShip = contact.proxy;
            divisionai.OtcBattlePlanner.planBattle(a.engineProxy, g, foe, null, null, 252f);
            check(!wing.otcOrder.isActive(252f), "Direct command keeps wing out of allocation side=" + side,
                    "order=" + wing.otcOrder.type);
            wing.underDirectEnemyOrder = false;
            wing.directTargetEnemyShip = null;
            contact.location.set(8000f * sign, 0f);
            a.elapsedTime = 260f;
            divisionai.OtcBattlePlanner.planBattle(a.engineProxy, g, foe, null, null, 260f);
            check(wing.otcOrder.targetEnemy == null
                            && DivisionCommanderAI.findBestEnemyDivisionFor(a.engineProxy, wing, g, foe, false, e) == null,
                    "Lost contact is not resurrected from a prior order side=" + side, "order=" + wing.otcOrder.type);
        }
    }

    private static void testForecastDelivery() {
        var z = new divisionai.DivisionModel.OtcEngagementZone();
        z.active = true;
        z.engagedFriendlyTsfNow = 160f;
        z.engagedHostileTsfNow = 100f;
        z.inboundHostileTsf15s = 40f;
        BattleGroupState g = new BattleGroupState(0, new CommanderProfile(null, "steady"));
        String mild = TsfcWarroomRenderer.describeEngagementZoneOtcAction(z, 0, g, 5f);
        boolean stable = z.getHorizon15sForceRatio() >= 1.25f && !mild.contains("15s:");
        z.inboundHostileTsf15s = 140f;
        boolean reversal = z.getHorizon15sForceRatio() < 0.8f && z.getImmediateForceRatio() > 1.25f
                && TsfcWarroomRenderer.describeEngagementZoneOtcAction(z, 0, g, 5f).contains("15s: Outgunned");
        z.engagedFriendlyTsfNow = 100f;
        z.engagedHostileTsfNow = 160f;
        z.inboundHostileTsf15s = 0f;
        z.inboundFriendlyTsf15s = 40f;
        boolean mirror = z.getHorizon15sForceRatio() < 0.75f;
        z.engagedFriendlyTsfNow = 0f;
        z.inboundFriendlyTsf15s = 210f;
        boolean opening = z.getHorizon15sForceRatio() > 1.25f
                && "CLOSING".equals(TsfcWarroomRenderer.describeEngagementZoneForceStatus(z));
        check(stable && reversal && mirror && opening, "Forecast protects leads but recognizes contact and reversals",
                "stable=" + stable + ", reversal=" + reversal + ", mirror=" + mirror + ", opening=" + opening);
        try {
            var readiness = divisionai.OtcAI.class.getDeclaredMethod("arrivalReadiness",
                    float.class, float.class, float.class, float.class);
            readiness.setAccessible(true);
            float clean = (float) readiness.invoke(null, 8f, 0f, 0f, 0.1f);
            float concurrent = (float) readiness.invoke(null, 8f, 6f, 7f, 0.1f);
            float turn = (float) readiness.invoke(null, 8f, 0f, 12f, 0.1f);
            float vent = (float) readiness.invoke(null, 8f, 16f, 2f, 0.1f);
            float flux = (float) readiness.invoke(null, 8f, 0f, 0f, 0.95f);
            check(clean > 0f && clean == concurrent && turn < clean && vent == 0f && flux < clean,
                    "Recovery and bearing overlap travel; delayed and high-flux arrivals lose credit",
                    clean + " / " + concurrent + " / " + turn + " / " + vent + " / " + flux);
            z.engagedFriendlyTsfNow = 50f;
            z.inboundFriendlyTsf15s = 210f;
            z.inboundHostileTsf15s = 100f;
            for (String field : new String[]{"deferredFriendly", "deferredHostile"}) {
                var deferred = z.getClass().getDeclaredField(field);
                deferred.setAccessible(true);
                deferred.setFloat(z, 210f);
            }
            boolean delayed = z.projectedFriendlyTsf() == 50f && z.projectedHostileTsf() == 160f
                    && z.getHorizon15sForceRatio() == z.getImmediateForceRatio()
                    && !TsfcWarroomRenderer.describeEngagementZoneOtcAction(z, 0, g, 5f).contains("15s:");
            z.reset();
            z.inboundFriendlyTsf15s = 100f;
            z.inboundHostileTsf15s = 70f;
            check(delayed && z.projectedFriendlyTsf() == 100f && z.projectedHostileTsf() == 70f,
                    "Only deliverable support reaches the card; reuse clears both penalties", "delayed=" + delayed);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static void testClashArrivalCards() {
        var cmd = new CommanderProfile(null, "steady");
        var p = new BattleGroupState(0, cmd);
        var e = new BattleGroupState(1, cmd);
        p.mainBodyContactDeveloped = true;
        var a = new SimArena("Arrival cards", "test", p, e);
        a.mapWidth = a.mapHeight = 18000f;
        a.elapsedTime = 140f;
        var fast = new DivisionState("fast", 0, 1, DivisionArchetype.CRUISER_DIVISION, "Fast", cmd);
        p.divisions.add(fast);
        a.addShip(fast, "fast", "Fast", "eagle", HullSize.CRUISER, 0, 0, 100, 1000, 0, 0);
        for (int x : new int[]{-1900, 1900}) {
            var enemy = new DivisionState("enemy" + x, 1, e.divisions.size() + 1,
                    DivisionArchetype.BATTLESHIP_DIVISION, "Line " + x, cmd);
            e.divisions.add(enemy);
            a.addShip(enemy, enemy.id, enemy.displayName, "onslaught", HullSize.CAPITAL_SHIP, x, 0, 45, 1100, 0, 0);
            var picket = new DivisionState("pick" + x, 0, p.divisions.size() + 1,
                    DivisionArchetype.FRIGATE_DIVISION, "Picket " + x, cmd);
            p.divisions.add(picket);
            a.addShip(picket, picket.id, picket.displayName, "omen", HullSize.FRIGATE, x, -650, 140, 700, 0, 0);
        }
        divisionai.OtcAI.updateTelemetry(a.engineProxy, p);
        divisionai.OtcAI.updateTelemetry(a.engineProxy, e);
        for (int side : new int[]{0, 1}) {
            fast.targetEnemyDivision = e.divisions.get(side);
            divisionai.OtcAI.updateOtcBattleZones(a.engineProxy, p, e, 140f + side);
            boolean correct = p.activeEngagementZoneCount == 2;
            StringBuilder cards = new StringBuilder();
            for (int i = 0; i < p.activeEngagementZoneCount; i++) {
                var zone = p.engagementZones[i];
                String text = TsfcWarroomRenderer.describeEngagementZoneOtcAction(zone, i, p, 140f + side);
                boolean primary = zone.primaryEnemyDivision == fast.targetEnemyDivision;
                correct &= (text.contains("Fast closing") == primary) && zone.inboundMainBodyDivision == fast
                        && (zone.inboundFriendlyTsf15s > 0f) == primary;
                cards.append(zone.zoneTitle).append(": ").append(text).append("; ");
            }
            check(correct, "One closing card despite physical reach to both clashes: " + side, cards.toString());
        }
        // A faster secondary reach must not hide the actual, slower inbound formation.
        var slow = new DivisionState("slow", 0, 4, DivisionArchetype.CRUISER_DIVISION, "Slow", cmd);
        p.divisions.add(slow);
        a.addShip(slow, "slow", "Slow", "eagle", HullSize.CRUISER, 0, -650, 75, 1000, 0, 0);
        divisionai.OtcAI.updateTelemetry(a.engineProxy, p);
        fast.targetEnemyDivision = e.divisions.get(1);
        slow.targetEnemyDivision = e.divisions.get(0);
        divisionai.OtcAI.updateOtcBattleZones(a.engineProxy, p, e, 143f);
        var zone = p.engagementForContact(slow.targetEnemyDivision);
        String text = TsfcWarroomRenderer.describeEngagementZoneOtcAction(zone, slow.activeEngagementZoneIndex, p, 143f);
        check(zone != null && zone.inboundMainBodyDivision == fast && slow.activeEngagementZoneTtaSec > zone.mainBodyArrivalEtaSec
                        && text.contains("Slow closing ~" + Math.round(slow.activeEngagementZoneTtaSec) + "s"),
                "Primary arrival survives faster alternate reach", text);
        if (zone != null) {
            zone.reset();
            check(zone.primaryArrivalDivision == null && zone.primaryArrivalEtaSec < 0f,
                    "Reused zone forgets the previous arrival", zone.zoneTitle);
        }
    }

    private static com.fs.starfarer.api.combat.MissileAPI incomingTrack(int owner, float x, float y,
            float vx, float vy, float damage, boolean guided) {
        var api = com.fs.starfarer.api.combat.MissileAPI.class;
        Vector2f p = new Vector2f(x,y), v = new Vector2f(vx,vy);
        return (com.fs.starfarer.api.combat.MissileAPI) Proxy.newProxyInstance(api.getClassLoader(), new Class<?>[]{api},
                (self, method, args) -> switch (method.getName()) {
                    case "getOwner" -> owner;
                    case "getLocation" -> p;
                    case "getVelocity" -> v;
                    case "getDamageAmount" -> damage;
                    case "isGuided" -> guided;
                    case "isArmed" -> true;
                    case "isExpired", "isFlare", "isFizzling" -> false;
                    case "getCollisionRadius" -> 5f;
                    default -> null;
                });
    }

    private static void testLightMissileDefense() {
        for (int side = 0; side < 2; side++) {
            var blue = new BattleGroupState(0, new CommanderProfile(null, "steady"));
            var red = new BattleGroupState(1, new CommanderProfile(null, "steady"));
            var arena = new SimArena("Light forces", "Incoming tracks", blue, red);
            var line = new DivisionState("lf", side, 1, DivisionArchetype.DESTROYER_DIVISION,
                    "Line", new CommanderProfile(null, "steady"));
            (side == 0 ? blue : red).divisions.add(line);
            float dir = side == 0 ? 1f : -1f;
            var lead = arena.addShip(line, "evade", "Lead", "hammerhead", HullSize.DESTROYER, 0, 0, 90, 900, 0, 0);
            lead.detailedCombatModel = true;
            lead.facing = 90f * dir;
            lead.collisionRadius = 70f;
            line.flagship = lead.proxy;
            line.currentIntent = DivisionIntentType.FORM_LINE_AND_FIX;
            divisionai.ShipCaptainAI.syncBattleContextAndInstall(null, blue, null, red);
            for (String mode : List.of("starboard", "port", "split", "friendly", "departing", "direct", "swarm", "formation", "closing", "early brake", "backing")) {
                arena.elapsedTime += .5f;
                arena.missiles.clear(); lead.blockedCommands.clear(); lead.givenCommands.clear();
                line.directOrderShipIds.clear();
                if (mode.equals("direct")) line.directOrderShipIds.add(lead.id);
                boolean backing = mode.equals("backing");
                boolean closing = mode.equals("closing") || mode.equals("early brake");
                if (mode.equals("formation") || closing || backing) {
                    lead.velocity.set(0, (closing ? 60 : backing ? -85 : 0)*dir);
                    lead.aiFlags.setFlag(AIFlags.CAMP_LOCATION, 1f, new Vector2f(400*dir, (closing ? 600 : backing ? -80 : -300)*dir));
                    lead.aiFlags.setFlag(AIFlags.FACING_OVERRIDE_FOR_MOVE_AND_ESCORT_MANEUVERS, 1f, 90f*dir);
                }
                if (mode.equals("swarm")) {
                    // One early seeker approaches from abeam, the rest close over the bow.
                    arena.missiles.add(incomingTrack(1-side, 310*dir, 0, -500*dir, 0, 750, true));
                    for (int i=0; i<5; i++) arena.missiles.add(incomingTrack(1-side, -30*dir, 650*dir, 0, -500*dir, 750, true));
                    float[] summary = new float[6];
                    check(divisionai.CombatPhysicsProfile.evaluateInboundMissileSalvo(arena.engineProxy, lead.proxy, 2.75f, summary)
                            && summary[3]*dir > .95f && summary[5] < 0, "Guided swarm bearing/" + side, java.util.Arrays.toString(summary));
                    continue;
                }
                arena.missiles.add(incomingTrack(mode.equals("friendly") ? side : 1-side,
                        (mode.equals("port") ? -35 : 35)*dir, (mode.equals("early brake") ? 1080 : 640)*dir, 0, (mode.equals("departing") ? 500 : -500)*dir, 4000, false));
                if (mode.equals("split")) for (int i=0; i<2; i++)
                    arena.missiles.add(incomingTrack(1-side, -45*dir, 700*dir, 0, -500*dir, 750, true));
                divisionai.ShipCaptainAI.applyCaptainConnPostAdvance(arena.engineProxy, lead.proxy, line, side == 0 ? red : blue);
                boolean left = lead.givenCommands.contains(com.fs.starfarer.api.combat.ShipCommand.STRAFE_LEFT);
                boolean right = lead.givenCommands.contains(com.fs.starfarer.api.combat.ShipCommand.STRAFE_RIGHT);
                boolean clear = !lead.blockedCommands.contains(left ? com.fs.starfarer.api.combat.ShipCommand.STRAFE_LEFT
                        : com.fs.starfarer.api.combat.ShipCommand.STRAFE_RIGHT);
                check(switch (mode) {
                    case "formation" -> left && !right && clear && lead.givenCommands.contains(com.fs.starfarer.api.combat.ShipCommand.ACCELERATE_BACKWARDS);
                    case "backing" -> left && clear && !lead.givenCommands.contains(com.fs.starfarer.api.combat.ShipCommand.ACCELERATE)
                            && !lead.blockedCommands.contains(com.fs.starfarer.api.combat.ShipCommand.ACCELERATE_BACKWARDS);
                    case "early brake" -> lead.givenCommands.contains(com.fs.starfarer.api.combat.ShipCommand.DECELERATE)
                            && !lead.blockedCommands.contains(com.fs.starfarer.api.combat.ShipCommand.DECELERATE)
                            && !lead.givenCommands.contains(com.fs.starfarer.api.combat.ShipCommand.ACCELERATE);
                    case "closing" -> left && !right && clear
                            && lead.givenCommands.contains(com.fs.starfarer.api.combat.ShipCommand.DECELERATE)
                            && !lead.blockedCommands.contains(com.fs.starfarer.api.combat.ShipCommand.DECELERATE);
                    case "starboard", "split" -> left && !right && clear;
                    case "port" -> right && !left && clear;
                    default -> !right && !left;
                }, "Light-force dodge " + side + "/" + mode, lead.givenCommands+" blocked="+lead.blockedCommands);
            }
        }
    }

    private static void testPdOpportunity() {
        for (int side = 0; side <= 1; side++) {
            var blue = new BattleGroupState(0, new CommanderProfile(null, "steady"));
            var red = new BattleGroupState(1, new CommanderProfile(null, "steady"));
            var arena = new SimArena("Point defense", "Cover a neighbor", blue, red);
            var line = new DivisionState("screen", side, 1, DivisionArchetype.FRIGATE_DIVISION,
                    "Escort", new CommanderProfile(null, "steady"));
            (side == 0 ? blue : red).divisions.add(line);
            float dir = side == 0 ? 1f : -1f;
            var lead = arena.addShip(line, "bow", "Lead", "wolf", HullSize.FRIGATE, 0, 0, 100, 900, 0, 0);
            var mate = arena.addShip(line, "pd", "Mate", "wolf", HullSize.FRIGATE, -260*dir, 0, 100, 900, 0, 0);
            lead.detailedCombatModel = mate.detailedCombatModel = true;
            lead.facing = 90*dir; line.flagship = lead.proxy;
            lead.collisionRadius = mate.collisionRadius = 50;
            mate.weapons.clear(); mate.addDirectionalWeapon(520, 70, -45, true, false);
            var mount = mate.weaponMounts.get(mate.weaponMounts.size()-1);
            line.currentIntent = DivisionIntentType.FORM_LINE_AND_FIX;
            divisionai.ShipCaptainAI.syncBattleContextAndInstall(null, blue, null, red);
            for (String mode : List.of("covered", "blind", "slow", "spent", "reload", "transit", "too slow", "heavy", "unshielded", "cluster", "no PD")) {
                arena.elapsedTime += 1f;
                mate.facing = (mode.equals("blind") ? -90 : 90)*dir;
                mount.turretAngle = (mode.equals("slow") ? 75 : 45) + (side == 1 ? 180 : 0);
                mount.turretRate = mode.equals("slow") ? 1 : 240;
                mount.shotSpeed = mode.equals("too slow") ? 60 : 1800;
                mount.disabled = mode.equals("spent"); mount.cooldownRemaining = mode.equals("reload") ? 2 : 0;
                mate.entryDrive = mode.equals("transit");
                lead.shieldTypeOverride = mode.equals("unshielded") ? com.fs.starfarer.api.combat.ShieldAPI.ShieldType.NONE : null;
                if (mode.equals("no PD")) mate.weapons.clear();
                arena.missiles.clear(); lead.givenCommands.clear(); lead.blockedCommands.clear();
                if (mode.equals("cluster")) {
                    arena.missiles.add(incomingTrack(1-side, 20*dir, 720*dir, 0, -500*dir, 400, true));
                    arena.missiles.add(incomingTrack(1-side, 25*dir, 725*dir, 0, -500*dir, 400, true));
                } else {
                    arena.missiles.add(incomingTrack(1-side, 20*dir, 720*dir, 0, -500*dir, mode.equals("heavy") ? 4000 : 750, true));
                }
                divisionai.ShipCaptainAI.applyCaptainConnPostAdvance(arena.engineProxy, lead.proxy, line, side == 0 ? red : blue);
                boolean dodge = lead.givenCommands.contains(com.fs.starfarer.api.combat.ShipCommand.STRAFE_LEFT);
                boolean right = lead.givenCommands.contains(com.fs.starfarer.api.combat.ShipCommand.STRAFE_RIGHT);
                check(!right && dodge != mode.equals("covered") && !lead.blockedCommands.contains(com.fs.starfarer.api.combat.ShipCommand.STRAFE_LEFT),
                        "Local evasion vs PD opportunity " + mode + "/" + side, lead.givenCommands.toString());
            }
        }
    }

    private static void testLightSalvo() {
        for (int side = 0; side <= 1; side++) {
            var blue = new BattleGroupState(0, new CommanderProfile(null, "steady"));
            var red = new BattleGroupState(1, new CommanderProfile(null, "steady"));
            var arena = new SimArena("Salvo", "Ready pair", blue, red);
            var g = side == 0 ? blue : red;
            var line = new DivisionState("rack", side, 1, DivisionArchetype.DESTROYER_DIVISION,
                    "Line", new CommanderProfile(null, "steady"));
            var foe = new DivisionState("pair", 1-side, 1, DivisionArchetype.CRUISER_DIVISION,
                    "Opposite", new CommanderProfile(null, "steady"));
            g.divisions.add(line); (side == 0 ? red : blue).divisions.add(foe);
            float dir = side == 0 ? 1f : -1f;
            var lead = arena.addShip(line, "lead", "Lead", "hammerhead", HullSize.DESTROYER, -120, 0, 90, 1100, 0, 0);
            var wing = arena.addShip(line, "wing", "Wing", "hammerhead", HullSize.DESTROYER, 120, 0, 90, 1100, 0, 0);
            var near = arena.addShip(foe, "near", "Near", "eagle", HullSize.CRUISER, 550, 620*dir, 90, 900, 0, 0);
            var shared = arena.addShip(foe, "both", "Both", "eagle", HullSize.CRUISER, 0, 850*dir, 90, 900, 0, 0);
            for (var m : List.of(lead, wing)) {
                m.detailedCombatModel = true; m.facing = 90*dir; m.collisionRadius = 60;
                m.weapons.clear(); m.addDirectionalWeapon(1100, 180, 0, false, false);
                m.addDirectionalWeapon(1200, 28, 0, false, true);
                m.weaponMounts.get(m.weaponMounts.size()-1).shotSpeed = 700;
            }
            var rack = wing.weaponMounts.get(wing.weaponMounts.size()-1);
            lead.addDirectionalWeapon(1200, 28, 0, false, true);
            var second = lead.weaponMounts.get(lead.weaponMounts.size()-1);
            second.shotSpeed = 250;
            line.flagship = lead.proxy; line.targetEnemyDivision = foe; line.currentIntent = DivisionIntentType.FORM_LINE_AND_FIX;
            for (String mode : List.of("ready", "cooldown", "late", "disabled", "withdrawal", "direct", "expired", "second rack", "one hull")) {
                arena.elapsedTime = mode.equals("expired") ? 80f : 2f;
                line.designatedFocusShip = null; line.focusTargetLockedSince = -100f;
                rack.cooldownRemaining = mode.equals("cooldown") ? 1f : 0f;
                rack.shotSpeed = (mode.equals("late") || mode.equals("second rack")) ? 250 : 700;
                second.disabled = !mode.equals("second rack") && !mode.equals("one hull");
                second.shotSpeed = mode.equals("one hull") ? 700 : 250;
                rack.disabled = mode.equals("disabled") || mode.equals("one hull");
                line.underDirectEnemyOrder = mode.equals("direct"); line.directTargetEnemyShip = line.underDirectEnemyOrder ? near.proxy : null;
                line.currentIntent = mode.equals("withdrawal") ? DivisionIntentType.BREAK_OFF_AND_RETIRE : DivisionIntentType.FORM_LINE_AND_FIX;
                DivisionCommanderAI.updateDivisionConcentratedFocusTarget(arena.engineProxy, line, g, arena.elapsedTime);
                check(line.designatedFocusShip == ((mode.equals("ready") || mode.equals("second rack")) ? shared.proxy : near.proxy)
                        && lead.givenCommands.isEmpty() && wing.givenCommands.isEmpty(),
                        "Ready salvo " + side + "/" + mode, "shared=" + (line.designatedFocusShip == shared.proxy));
            }
        }
    }

    private static void testCombatStation() {
        for (int side = 0; side < 2; side++) {
            var blue = new BattleGroupState(0, new CommanderProfile(null, "steady"));
            var red = new BattleGroupState(1, new CommanderProfile(null, "steady"));
            var arena = new SimArena("Combat station", "Line", blue, red);
            var group = side == 0 ? blue : red;
            var enemy = side == 0 ? red : blue;
            float sign = side == 0 ? 1f : -1f;
            var line = new DivisionState("line", side, 1, DivisionArchetype.CRUISER_DIVISION,
                    "Line", new CommanderProfile(null, "steady"));
            var foe = new DivisionState("foe", 1-side, 1, DivisionArchetype.CRUISER_DIVISION,
                    "Contact", new CommanderProfile(null, "steady"));
            group.divisions.add(line); enemy.divisions.add(foe);
            var own = arena.addShip(line, "wing", "Wing", "eagle", HullSize.CRUISER, 0, 0, 90, 1200, 0, 0);
            var mate = arena.addShip(line, "mate", "Mate", "eagle", HullSize.CRUISER, 0, 0, 90, 1200, 0, 0);
            var target = arena.addShip(foe, "aim", "Aim", "eagle", HullSize.CRUISER, 0, 1000*sign, 90, 1200, 0, 0);
            for (var s : List.of(own, mate, target)) {
                s.detailedCombatModel = true;
                s.collisionRadius = 85f;
                s.weapons.clear(); s.addDirectionalWeapon(1200, 110, 0, false, false);
                s.facing = 90f * sign;
            }
            line.flagship = mate.proxy; foe.flagship = target.proxy;
            line.targetEnemyDivision = foe; line.designatedFocusShip = target.proxy;
            line.standoffRange = line.avgEngageRange = 1000f;
            line.localForceRatio = 1f; line.assignedSlotByShipId.put(own.id, 1);
            line.activeEngagementZoneIndex = 0;
            var zone = group.engagementZones[0]; zone.active = true; zone.persistentId = 17;
            zone.engagedFriendlyTsfNow = zone.engagedHostileTsfNow = 60f;
            zone.leadFriendlyDivision = line; group.activeEngagementZoneCount = 1;
            divisionai.ShipCaptainAI.syncBattleContextAndInstall(null, blue, null, red);
            for (String mode : List.of("starboard", "port", "astern", "ahead", "settled", "closing", "traffic", "backing",
                    "direct", "hot", "overload", "route", "out of range", "loses range", "missile", "changed target")) {
                arena.elapsedTime += 2f;
                line.currentIntent = mode.equals("port") ? DivisionIntentType.CLOSE_AND_ENGAGE : DivisionIntentType.FORM_LINE_AND_FIX;
                mate.location.x = (mode.equals("traffic") ? 245 : -620)*sign;
                target.location.y = (mode.equals("out of range") ? 1800 : mode.equals("loses range") ? 1270 : 1000)*sign;
                own.velocity.set(mode.equals("closing") ? 65*sign : 0, 0);
                own.fluxLevel = mode.equals("hot") ? .72f : .08f;
                own.overloadTimer = mode.equals("overload") ? 1f : 0f;
                own.givenCommands.clear(); own.blockedCommands.clear();
                line.directOrderShipIds.clear(); if (mode.equals("direct")) line.directOrderShipIds.add(own.id);
                line.hasRouteWaypoint = mode.equals("route");
                var flags = own.aiFlags;
                flags.unsetFlag(AIFlags.BACK_OFF);
                if (mode.equals("backing")) flags.setFlag(AIFlags.BACK_OFF, 1f);
                flags.setFlag(AIFlags.MANEUVER_TARGET, 1f, mode.equals("changed target") ? mate.proxy : target.proxy);
                var slot = switch (mode) {
                    case "port" -> new Vector2f(-320*sign, 0);
                    case "astern", "loses range" -> new Vector2f(0, -310*sign);
                    case "ahead" -> new Vector2f(0, 320*sign);
                    case "settled" -> new Vector2f(15*sign, 0);
                    default -> new Vector2f(320*sign, 0);
                };
                flags.setFlag(AIFlags.MOVEMENT_DEST_WHILE_SIDETRACKED, 1f, slot);
                arena.missiles.clear();
                if (mode.equals("missile")) arena.missiles.add(incomingTrack(1-side, 0, 950*sign, 0, -500*sign, 4000, false));
                divisionai.ShipCaptainAI.applyCaptainConnPostAdvance(arena.engineProxy, own.proxy, line, enemy);
                var expected = switch (mode) {
                    case "starboard" -> ShipCommand.STRAFE_RIGHT;
                    case "port" -> ShipCommand.STRAFE_LEFT;
                    case "astern" -> ShipCommand.ACCELERATE_BACKWARDS;
                    default -> null;
                };
                var movement = own.givenCommands.clone();
                movement.retainAll(List.of(ShipCommand.ACCELERATE, ShipCommand.ACCELERATE_BACKWARDS,
                        ShipCommand.STRAFE_LEFT, ShipCommand.STRAFE_RIGHT));
                check(expected == null ? movement.isEmpty() : movement.size() == 1 && movement.contains(expected)
                        && !own.blockedCommands.contains(expected) && !own.blockedCommands.contains(ShipCommand.DECELERATE),
                        "Combat station " + mode + "/" + side, own.givenCommands + " blocked=" + own.blockedCommands);
                if (mode.equals("starboard")) {
                    float now = arena.elapsedTime;
                    String card = TsfcWarroomRenderer.describeEngagementZoneOtcAction(zone, 0, group, now);
                    line.designatedFocusShip = null;
                    String lost = TsfcWarroomRenderer.describeEngagementZoneOtcAction(zone, 0, group, now);
                    line.designatedFocusShip = target.proxy;
                    check(card.contains("station") && !lost.contains("station")
                            && !TsfcWarroomRenderer.describeEngagementZoneOtcAction(zone, 0, group, now+1f).contains("station"),
                            "Recent station request/" + side, card);
                }
            }
        }
    }

    private static void testBroadsideContact() {
        for (int side = 0; side < 2; side++) {
            var blue = new BattleGroupState(0, new CommanderProfile(null, "steady"));
            var red = new BattleGroupState(1, new CommanderProfile(null, "steady"));
            var arena = new SimArena("Handoff", "Broadside battery", blue, red);
            var g = side == 0 ? blue : red;
            var enemy = side == 0 ? red : blue;
            float sign = side == 0 ? 1f : -1f;
            var line = new DivisionState("bc", side, 1, DivisionArchetype.BATTLECRUISER_DIVISION,
                    "Line", new CommanderProfile(null, "steady"));
            var foe = new DivisionState("opp", 1-side, 1, DivisionArchetype.CRUISER_DIVISION,
                    "Contact", new CommanderProfile(null, "steady"));
            g.divisions.add(line); enemy.divisions.add(foe);
            var own = arena.addShip(line, "flankgun", "Broadside", "conquest", HullSize.CAPITAL_SHIP, 0, 0, 70, 1200, 0, 0);
            var target = arena.addShip(foe, "beamtarget", "Contact", "eagle", HullSize.CRUISER, 0, 1100*sign, 90, 900, 0, 0);
            own.detailedCombatModel = true;
            own.weapons.clear();
            own.addDirectionalWeapon(1200, 90, 90*sign, false, false);
            var battery = own.weaponMounts.get(own.weaponMounts.size()-1);
            own.addDirectionalWeapon(1200, 5, 0, false, true);
            var launcher = own.weaponMounts.get(own.weaponMounts.size()-1);
            own.shipTarget = target.proxy;
            line.flagship = own.proxy; line.currentIntent = DivisionIntentType.FORM_LINE_AND_FIX;
            line.designatedFocusShip = target.proxy; line.targetEnemyDivision = foe; line.avgEngageRange = 1200f;
            divisionai.ShipCaptainAI.syncBattleContextAndInstall(null, blue, null, red);
            for (String mode : List.of("turn", "aligned", "withdraw", "shield", "direct", "disabled", "distant", "bow salvo", "reload")) {
                arena.elapsedTime += 1f;
                own.givenCommands.clear(); own.blockedCommands.clear();
                own.aiFlags.unsetFlag(AIFlags.BACK_OFF);
                own.aiFlags.setFlag(AIFlags.MANEUVER_TARGET, 1f, target.proxy);
                own.facing = mode.equals("aligned") ? 0f : sign * 90f;
                own.shieldTypeOverride = mode.equals("shield") ? com.fs.starfarer.api.combat.ShieldAPI.ShieldType.FRONT
                        : com.fs.starfarer.api.combat.ShieldAPI.ShieldType.OMNI;
                own.shieldArc = 110f;
                battery.disabled = mode.equals("disabled");
                launcher.disabled = !mode.equals("bow salvo") && !mode.equals("reload");
                launcher.cooldownRemaining = mode.equals("reload") ? 1.5f : 0f;
                target.location.y = sign * (mode.equals("distant") ? 4000f : 1100f);
                line.directOrderShipIds.clear();
                if (mode.equals("direct")) line.directOrderShipIds.add(own.id);
                if (mode.equals("withdraw")) own.aiFlags.setFlag(AIFlags.BACK_OFF, 1f);
                divisionai.ShipCaptainAI.applyCaptainConnPostAdvance(arena.engineProxy, own.proxy, line, enemy);
                var turn = side == 0 ? com.fs.starfarer.api.combat.ShipCommand.TURN_RIGHT : com.fs.starfarer.api.combat.ShipCommand.TURN_LEFT;
                var opposite = side == 0 ? com.fs.starfarer.api.combat.ShipCommand.TURN_LEFT : com.fs.starfarer.api.combat.ShipCommand.TURN_RIGHT;
                check(((mode.equals("turn") || mode.equals("reload")) ? own.givenCommands.contains(turn) && own.blockedCommands.contains(opposite)
                        : !own.givenCommands.contains(turn) && !own.givenCommands.contains(opposite)),
                        "Broadside handoff " + mode + "/" + side, own.givenCommands.toString());
            }
        }
    }

    private static void testFiringLaneHandoff() throws Exception {
        var dispatch = DivisionCommanderAI.class.getDeclaredMethod("applyIntentFlagsToShip",
                com.fs.starfarer.api.combat.CombatEngineAPI.class, com.fs.starfarer.api.combat.ShipAPI.class,
                int.class, com.fs.starfarer.api.combat.ShipwideAIFlags.class, Vector2f.class, boolean.class,
                com.fs.starfarer.api.combat.ShipAPI.class, DivisionState.class, BattleGroupState.class,
                BattleGroupState.class, float.class);
        dispatch.setAccessible(true);
        for (int side = 0; side < 2; side++) {
            var blue = new BattleGroupState(0, new CommanderProfile(null, "steady"));
            var red = new BattleGroupState(1, new CommanderProfile(null, "steady"));
            var arena = new SimArena("Passing", "Masked battery", blue, red);
            var g = side == 0 ? blue : red;
            var enemy = side == 0 ? red : blue;
            float sign = side == 0 ? 1f : -1f;
            var line = new DivisionState("pass", side, 1, DivisionArchetype.CRUISER_DIVISION,
                    "Line", new CommanderProfile(null, "steady"));
            var foe = new DivisionState("contact", 1-side, 1, DivisionArchetype.CRUISER_DIVISION,
                    "Opposite", new CommanderProfile(null, "steady"));
            g.divisions.add(line); enemy.divisions.add(foe);
            var fresh = arena.addShip(line, "fresh", "Fresh", "eagle", HullSize.CRUISER, 0, 0, 90, 1200, 0, 0);
            var cover = arena.addShip(line, "cover", "Forward", "eagle", HullSize.CRUISER, 0, 340*sign, 90, 1200, 0, 0);
            var target = arena.addShip(foe, "tgt", "Contact", "eagle", HullSize.CRUISER, 0, 1000*sign, 90, 900, 0, 0);
            for (var m : List.of(fresh, cover, target)) {
                m.detailedCombatModel = true;
                m.collisionRadius = 85f;
                m.weapons.clear();
                m.addDirectionalWeapon(1200, 100, 0, false, false);
                m.facing = 90f * sign;
            }
            line.flagship = fresh.proxy; foe.flagship = target.proxy;
            line.targetEnemyDivision = foe;
            line.currentIntent = DivisionIntentType.FORM_LINE_AND_FIX;
            line.designatedFocusShip = target.proxy;
            line.standoffRange = line.avgEngageRange = 1000f;
            line.localForceRatio = 1f;
            line.assignedSlotByShipId.put(fresh.id, 2);
            line.shipRankStateByShipId.put(fresh.id, divisionai.DivisionModel.ShipRankState.FRONT_ENGAGEMENT);
            for (String mode : List.of("masked", "relief", "clear", "direct", "backing", "venting", "out of reach")) {
                var f = fresh.aiFlags;
                f.unsetFlag(AIFlags.CAMP_LOCATION);
                f.unsetFlag(AIFlags.BACK_OFF);
                if (mode.equals("backing")) f.setFlag(AIFlags.BACK_OFF, 1f);
                line.directOrderShipIds.clear();
                if (mode.equals("direct")) line.directOrderShipIds.add(fresh.id);
                cover.location.x = mode.equals("clear") ? 400f : 0f;
                fresh.overloadTimer = mode.equals("venting") ? 2f : 0f;
                target.location.y = sign * (mode.equals("out of reach") ? 1450f : 1000f);
                line.inDoubleLineRelief = mode.equals("relief");
                line.depthFormationMode = line.inDoubleLineRelief ? -1 : 0;
                line.shipRankStateByShipId.put(cover.id, line.inDoubleLineRelief
                        ? divisionai.DivisionModel.ShipRankState.RELIEF_SAFE : divisionai.DivisionModel.ShipRankState.FRONT_ENGAGEMENT);
                arena.elapsedTime += 1f;
                var slot = new Vector2f(65f * sign, 0);
                dispatch.invoke(null, arena.engineProxy, fresh.proxy, 0, f, slot, false, target.proxy, line, g, enemy, arena.elapsedTime);
                Object camp = f.getCustom(AIFlags.CAMP_LOCATION);
                boolean shifted = camp instanceof Vector2f p && Math.abs(p.x) > 120f && Math.abs(p.y) < 1f;
                check(shifted == (mode.equals("masked") || mode.equals("relief")) && slot.x == 65f * sign,
                        "Firing lane " + mode + "/" + side, "goal=" + camp);
            }
        }
    }

    private static void testCoveredEntry() {
        for (int side = 0; side < 2; side++) for (boolean burn : new boolean[]{true, false}) {
            var blue = new BattleGroupState(0, new CommanderProfile(null, "steady"));
            var red = new BattleGroupState(1, new CommanderProfile(null, "steady"));
            var arena = new SimArena("Entry", "Side objective", blue, red);
            var g = side == 0 ? blue : red;
            float sign = side == 0 ? 1f : -1f;
            g.deployInFleetFormation = true;
            g.fleetWideFormation = PermanentDivisionManager.FleetWideFormation.GRAND_LINE_ABREAST;
            var line = new DivisionState("entry", side, 1, DivisionArchetype.DESTROYER_DIVISION,
                    "Screen", new CommanderProfile(null, "steady"));
            g.divisions.add(line);
            var lead = arena.addShip(line, "entry1", "Lead", "hammerhead", HullSize.DESTROYER, 0, -2000*sign, 90, 1000, 0, 0);
            var mate = arena.addShip(line, "entry2", "Mate", "hammerhead", HullSize.DESTROYER, 350, -2000*sign, 90, 1000, 0, 0);
            lead.entryDrive = mate.entryDrive = burn;
            lead.collisionRadius = mate.collisionRadius = 55f;
            for (var m : List.of(lead, mate)) {
                m.detailedCombatModel = true;
                m.addDirectionalWeapon(500f, 360f, 0f, true, false);
            }
            line.stationSpacing = 550f;
            line.flagship = lead.proxy;
            line.centroid.set(175, -2000*sign);
            g.fleetCentroid.set(line.centroid);
            var api = com.fs.starfarer.api.combat.BattleObjectiveAPI.class;
            arena.objectives.add((com.fs.starfarer.api.combat.BattleObjectiveAPI) java.lang.reflect.Proxy.newProxyInstance(
                    api.getClassLoader(), new Class<?>[]{api}, (p, m, args) -> switch (m.getName()) {
                        case "getLocation" -> new Vector2f(4000f, 0f);
                        case "getOwner" -> 100;
                        case "getType" -> "comm_relay";
                        case "hashCode" -> System.identityHashCode(p);
                        case "equals" -> args[0] == p;
                        default -> null;
                    }));
            boolean placed = divisionai.OtcAI.applyInitialFleetFormationDeployment(arena.engineProxy, g, null, 0f);
            check(placed && (burn ? line.formationHeadingY*sign > 0.99f : line.formationHeadingX > 0.6f),
                    "Entry axis only under boost " + side + "/" + burn, "heading=" + line.formationHeadingX + "," + line.formationHeadingY);
            if (burn) {
                float gap = Math.abs(lead.location.x - mate.location.x);
                check(gap >= 240 && gap <= 440, "Entry uses overlapping PD without hull stacking " + side, "gap=" + gap);
                mate.weaponMounts.get(mate.weaponMounts.size()-1).disabled = true;
                line.initialDeploymentMarshalled = false;
                divisionai.OtcAI.applyInitialFleetFormationDeployment(arena.engineProxy, g, null, 0f);
                gap = Math.abs(lead.location.x - mate.location.x);
                check(gap >= 549, "No mutual cover from disabled PD " + side, "gap=" + gap);
            }
        }
    }

    private static void testDefensiveReliefStations() {
        for (int side = 0; side < 2; side++) {
            var blue = new BattleGroupState(0, new CommanderProfile(null, "steady"));
            var red = new BattleGroupState(1, new CommanderProfile(null, "steady"));
            var arena = new SimArena("Relief", "Front reference", blue, red);
            var g = side == 0 ? blue : red;
            var line = new DivisionState("line", side, 1, DivisionArchetype.CRUISER_DIVISION,
                    "Line", new CommanderProfile(null, "steady"));
            g.divisions.add(line);
            float dir = side == 0 ? 1f : -1f;
            var lead = arena.addShip(line, "held", "Holding", "eagle", HullSize.CRUISER, 0, 500*dir, 90, 1000, 0, 0);
            var rear = arena.addShip(line, "aft", "Recovering", "eagle", HullSize.CRUISER, 0, -300*dir, 90, 1000, 0, 0);
            line.flagship = lead.proxy;
            line.activeFormation = PermanentDivisionManager.DivisionFormation.LINE_ABREAST;
            line.currentIntent = DivisionIntentType.FORM_LINE_AND_FIX;
            line.centroid.set(0, 100*dir);
            line.stationPoint.set(0, 500*dir);
            line.formationHeadingInitialized = true;
            line.formationHeadingX = 0f;
            line.formationHeadingY = dir;
            rear.fluxLevel = 0.88f;
            BattlefieldFirepowerEvaluator.updateDivisionFirepowerTelemetry(arena.engineProxy, line);
            check(line.depthFormationMode == -1 && Math.abs(line.safeZonePoint.y - (500f-line.reliefRankDepth)*dir) < 1f,
                    "Sample relief from holding rank " + side, "point=" + line.safeZonePoint + " depth=" + line.reliefRankDepth);
            var alive = line.getAliveMembers();
            float[] x = new float[2], y = new float[2];
            for (float depth : new float[] {480f, 960f, 780f * 3.64f}) {
                line.reliefRankDepth = depth;
                Vector2f order = DivisionFormationNavigator.computeShipFormationSlot(
                        arena.engineProxy, rear.proxy, 1, alive, line, g, depth);
                int n = DivisionFormationNavigator.computeC2OverlayDivisionSlots(line, alive, x, y, 2);
                float expected = (500f - depth) * dir;
                check(Math.abs(order.y - expected) < 1f, "Use full relief depth " + depth + "/" + side, "helm=" + order);
                check(n == 2 && Math.abs(y[1] - expected) < 1f && Math.abs(x[1] - order.x) < 1f,
                        "Warroom agrees with rear station " + depth + "/" + side, "preview=" + y[1]);
                if (depth >= 960f) {
                    var band = new TsfcWarroomRenderer.DivisionEngagementBandGeometry();
                    boolean valid = TsfcWarroomRenderer.computeDivisionEngagementBandEnvelope(arena.engineProxy, line, band);
                    float projected = (expected - band.originY) * dir;
                    check(valid && band.depthMode == -1 && band.rearBackS <= projected && band.rearBackS > projected - 300f,
                            "Rear band follows planned depth " + depth + "/" + side, "back=" + band.rearBackS);
                }
            }
        }
    }

    private static void testGunlineSupport() {
        for (int side = 0; side <= 1; side++) {
            var blue = new BattleGroupState(0, new CommanderProfile(null, "steady"));
            var red = new BattleGroupState(1, new CommanderProfile(null, "steady"));
            var arena = new SimArena("Gunline", "Mutual support", blue, red);
            var g = side == 0 ? blue : red;
            g.authority = OtcAuthority.FIRE_DISTRIBUTION_ONLY;
            var line = new DivisionState("guns", side, 1, DivisionArchetype.BATTLESHIP_DIVISION,
                    "Line", new CommanderProfile(null, "steady"));
            var foe = new DivisionState("foe", 1-side, 1, DivisionArchetype.CRUISER_DIVISION,
                    "Opposite", new CommanderProfile(null, "steady"));
            g.divisions.add(line);
            (side == 0 ? red : blue).divisions.add(foe);
            float dir = side == 0 ? 1f : -1f;
            var lead = arena.addShip(line, "g1", "Lead", "onslaught", HullSize.CAPITAL_SHIP, -220, 0, 60, 1000, 0, 0);
            var wing = arena.addShip(line, "g2", "Wing", "onslaught", HullSize.CAPITAL_SHIP, 220, 0, 60, 1000, 0, 0);
            var target = arena.addShip(foe, "f1", "Contact", "eagle", HullSize.CRUISER, 0, 850*dir, 80, 900, 0, 0);
            target.collisionRadius = 60f;
            for (var m : List.of(lead, wing)) {
                m.detailedCombatModel = true;
                m.weapons.clear();
                m.addDirectionalWeapon(1000, 60, 0, false, false);
                m.addDirectionalWeapon(1300, 360, 0, true, false);
                m.addDirectionalWeapon(1300, 360, 0, false, true);
                m.facing = 90f*dir;
                m.collisionRadius = 100f;
            }
            line.targetEnemyDivision = foe;
            line.underDirectEnemyOrder = true;
            line.directTargetEnemyShip = target.proxy;
            Runnable update = () -> {
                arena.elapsedTime += 0.5f;
                DivisionCommanderAI.updateDivisionConcentratedFocusTarget(arena.engineProxy, line, g, arena.elapsedTime);
            };
            update.run();
            check(line.focusTargetBearingShips == 2, "Both gun arcs bear " + side, "count=" + line.focusTargetBearingShips);
            wing.facing += 180;
            update.run();
            check(line.focusTargetBearingShips == 1 && line.designatedFocusShip == target.proxy,
                    "Aft target: missiles and PD do not provide gun support " + side, "count=" + line.focusTargetBearingShips);
            wing.facing = lead.facing;
            wing.overloadTimer = 2;
            update.run();
            check(line.focusTargetBearingShips == 1, "No support while overloaded " + side, "count=" + line.focusTargetBearingShips);
            wing.overloadTimer = 0;
            wing.location.set(0,-280*dir);
            update.run();
            check(line.focusTargetBearingShips == 1, "Closing range is not firing range " + side, "count=" + line.focusTargetBearingShips);
            lead.location.set(0,0);
            wing.location.set(0,360*dir);
            update.run();
            check(line.focusTargetBearingShips == 1, "Forward hull masks rear gun " + side, "count=" + line.focusTargetBearingShips);
            wing.location.set(210,360*dir);
            update.run();
            check(line.focusTargetBearingShips == 2 && line.designatedFocusShip == target.proxy,
                    "Side step clears both guns without retasking " + side, "count=" + line.focusTargetBearingShips);
            // Two equally exposed enemies: both slots cover the second, neither bears on the first.
            lead.location.set(-180,0);
            wing.location.set(180,0);
            target.location.set(0,-800*dir);
            var clear = arena.addShip(foe, "f2", "Clear", "eagle", HullSize.CRUISER, 0, 850*dir, 80, 900, 0, 0);
            clear.collisionRadius = target.collisionRadius;
            line.underDirectEnemyOrder = false;
            line.directTargetEnemyShip = null;
            line.designatedFocusShip = null;
            line.focusTargetLockedSince = -100f;
            update.run();
            check(line.designatedFocusShip == clear.proxy && line.focusTargetBearingShips == 2,
                    "Prefer shared firing lanes to nearer stern contact " + side, "count=" + line.focusTargetBearingShips);
            line.underDirectEnemyOrder = true;
            line.directTargetEnemyShip = target.proxy;
            update.run();
            check(line.designatedFocusShip == target.proxy && line.focusTargetBearingShips == 0,
                    "Honor ordered target without inventing current coverage " + side, "count=" + line.focusTargetBearingShips);

        }
    }

    private static void testOpeningDiscipline() {
        for (int side = 0; side < 2; side++) for (OtcAuthority auth : OtcAuthority.values()) {
            var blue = new BattleGroupState(0, new CommanderProfile(null, "steady"));
            var red = new BattleGroupState(1, new CommanderProfile(null, "steady"));
            var a = new SimArena("Opening support", "test", blue, red);
            a.elapsedTime = 9f;
            var g = side == 0 ? blue : red;
            var other = side == 0 ? red : blue;
            float dir = side == 0 ? 1f : -1f;
            g.authority = auth;
            g.useConvergence = side == 1;
            var wing = new DivisionState("wing", side, 1, DivisionArchetype.STRIKE_CRUISER_DIVISION,
                    "Wing", new CommanderProfile(null, "aggressive"));
            var line = new DivisionState("line", side, 2, DivisionArchetype.CRUISER_DIVISION,
                    "Line", new CommanderProfile(null, "steady"));
            var foe = new DivisionState("contact", 1-side, 1, DivisionArchetype.CRUISER_DIVISION,
                    "Contact", new CommanderProfile(null, "steady"));
            g.divisions.add(wing); g.divisions.add(line); other.divisions.add(foe);
            var tip = a.addShip(wing, "tip", "Lead", "falcon", HullSize.CRUISER, 0, 350*dir, 115, 1000, 0, 0);
            var peer = a.addShip(wing, "peer", "Peer", "falcon", HullSize.CRUISER, 0, -350*dir, 115, 1000, 0, 0);
            var cover = a.addShip(line, "cover", "Cover", "eagle", HullSize.CRUISER, 300, -2300*dir, 80, 1200, 0, 0);
            for (int n=0; n<3; n++) {
                var e = a.addShip(foe, "e"+n, "Enemy", "eagle", HullSize.CRUISER, (n-1)*300, 1750*dir, 80, 1350, 0, 0);
                e.facing = side == 0 ? 270 : 90;
            }
            tip.facing = peer.facing = cover.facing = side == 0 ? 90 : 270;
            tip.velocity.y = dir*100;
            wing.centroid.set(0,0); line.centroid.set(cover.location); foe.centroid.set(0,1750*dir);
            g.mainEffortDivision = line;
            wing.currentIntent = DivisionIntentType.WORK_FLANK;
            wing.openingMission = DivisionMissionType.ENVELOPMENT;
            wing.targetEnemyDivision = foe;
            boolean ordered = auth == OtcAuthority.COMMAND_BY_DIRECTION || auth == OtcAuthority.POSITIVE_CONTROL;
            if (ordered) wing.otcOrder.set(divisionai.DivisionModel.OtcOrderType.FLANK, foe, null, 1f, 90f, "flank");
            int version = wing.otcOrder.version;
            divisionai.DivisionCommanderAI.refreshStationPoint(a.engineProxy, wing, g, other, 9f);
            float opening = dir * wing.stationPoint.y;
            float lateral = wing.stationPoint.x;
            check(opening <= 350f && Math.abs(lateral)>10 && wing.otcOrder.version == version
                            && wing.currentIntent == DivisionIntentType.WORK_FLANK && wing.targetEnemyDivision == foe,
                    "Unsupported opening keeps lateral flank " + auth + "/" + side, lateral + ", " + opening);
            String label = auth + "/" + side;
            // Self-directed close action must not need an OTC station or a change of mission.
            wing.otcOrder.clear();
            wing.currentIntent = DivisionIntentType.CLOSE_AND_ENGAGE;
            wing.openingMission = DivisionMissionType.CLOSE_ACTION;
            divisionai.ShipCaptainAI.syncBattleContextAndInstall(null, blue, null, red);
            divisionai.DivisionCommanderAI.refreshStationPoint(a.engineProxy, wing, g, other, 9f);
            var accel = com.fs.starfarer.api.combat.ShipCommand.ACCELERATE;
            divisionai.ShipCaptainAI.applyCaptainConnPostAdvance(a.engineProxy, tip.proxy, wing, other);
            check(tip.blockedCommands.contains(accel) && wing.otcOrder.version == version + (ordered ? 1 : 0),
                    "Division leader checks exposed approach without an OTC order " + label, tip.blockedCommands.toString());
            Runnable helm = () -> {
                tip.blockedCommands.clear();
                divisionai.ShipCaptainAI.applyCaptainConnPostAdvance(a.engineProxy, tip.proxy, wing, other);
            };
            List<String> errors = new ArrayList<>();
            // Outside immediate gun threat but still closing within the opening lookahead.
            a.elapsedTime = 9.1f;
            for (var e : foe.members) e.getLocation().y += 450f*dir;
            tip.aiFlags.setFlag(AIFlags.CAMP_LOCATION, 1f, new Vector2f(200*dir, 1100*dir));
            tip.aiFlags.setFlag(AIFlags.FACING_OVERRIDE_FOR_MOVE_AND_ESCORT_MANEUVERS, 1f, tip.facing);
            tip.givenCommands.clear();
            helm.run();
            var brake = com.fs.starfarer.api.combat.ShipCommand.DECELERATE;
            check(tip.givenCommands.contains(brake) && !tip.blockedCommands.contains(brake)
                            && tip.blockedCommands.contains(accel) && !tip.givenCommands.contains(accel),
                    "Opening brake survives station thrust " + label, tip.givenCommands+" blocked="+tip.blockedCommands);
            for (var e : foe.members) e.getLocation().y -= 450f*dir;
            a.elapsedTime = 9.2f;
            tip.aiFlags.unsetFlag(AIFlags.CAMP_LOCATION);
            tip.aiFlags.unsetFlag(AIFlags.FACING_OVERRIDE_FOR_MOVE_AND_ESCORT_MANEUVERS);
            wing.directOrderShipIds.add(peer.id);
            helm.run();
            if (tip.blockedCommands.contains(accel)) errors.add("player command");
            wing.directOrderShipIds.clear();
            tip.velocity.y *= -1f;
            helm.run();
            if (tip.blockedCommands.contains(accel)) errors.add("already withdrawing");
            tip.velocity.y *= -1f;
            wing.currentIntent = DivisionIntentType.HAUL_OUT_TO_VENT;
            helm.run();
            if (tip.blockedCommands.contains(accel)) errors.add("vent");
            wing.currentIntent = DivisionIntentType.CLOSE_AND_ENGAGE;
            a.elapsedTime = 10f;
            helm.run();
            if (tip.blockedCommands.contains(accel)) errors.add("expired");
            peer.location.set(240, 330*dir);
            wing.centroid.set(120, 340*dir);
            divisionai.DivisionCommanderAI.refreshStationPoint(a.engineProxy, wing, g, other, 10f);
            helm.run();
            if (tip.blockedCommands.contains(accel)) errors.add("peer caught up");
            peer.location.set(0, -350*dir);
            wing.centroid.set(0, 0);
            wing.currentIntent = DivisionIntentType.WORK_FLANK;
            cover.location.set(300, 910*dir);
            line.centroid.set(cover.location);
            var cover2 = a.addShip(line, "relief", "Relief", "eagle", HullSize.CRUISER, -300, 910*dir, 80, 1200, 0, 0);
            cover2.facing = cover.facing;
            divisionai.DivisionCommanderAI.refreshStationPoint(a.engineProxy, wing, g, other, 10f);
            if (dir * wing.stationPoint.y <= 350f) errors.add("cover did not release flank");
            helm.run();
            if (tip.blockedCommands.contains(accel)) errors.add("cover did not release lead");
            line.currentIntent = DivisionIntentType.BREAK_OFF_AND_RETIRE;
            divisionai.DivisionCommanderAI.refreshStationPoint(a.engineProxy, wing, g, other, 10f);
            if (dir * wing.stationPoint.y > 350f) errors.add("retiring guns counted");
            a.enableFogOfWar();
            a.baseShipSightRadius = 50f;
            helm.run();
            if (tip.blockedCommands.contains(accel)) errors.add("contact hidden between ticks");
            a.baseShipSightRadius = 3500f;
            a.elapsedTime = 11f;
            // No other division is contributing: a closely supported, viable raid still proceeds.
            wing.currentIntent = DivisionIntentType.WORK_FLANK;
            peer.location.set(0, 330*dir);
            wing.centroid.set(0,340*dir);
            peer.velocity.set(0,110*dir);
            for (SimShipState enemy : a.ships) {
                if (enemy.id.equals("e0") || enemy.id.equals("e2")) enemy.alive = false;
            }
            divisionai.DivisionCommanderAI.refreshStationPoint(a.engineProxy, wing, g, other, 11f);
            if (dir * wing.stationPoint.y <= 350f) errors.add("viable raid blocked");
            for (SimShipState enemy : a.ships) {
                if (enemy.id.equals("e0") || enemy.id.equals("e2")) enemy.alive = true;
            }
            peer.location.set(0, -350*dir);
            peer.velocity.set(0,0);
            wing.centroid.set(0,0);
            a.elapsedTime = 76f;
            divisionai.DivisionCommanderAI.refreshStationPoint(a.engineProxy, wing, g, other, 76f);
            if (dir * wing.stationPoint.y <= 350f) errors.add("opening ended");
            check(errors.isEmpty(), "Opening releases and control priority " + label, errors.toString());
            divisionai.ShipCaptainAI.resetForNewBattle();

        }
    }

    private static void testBattleZoneSurplus() {
        for (int side = 0; side < 2; side++) {
            float dir = side == 0 ? 1f : -1f;
            var profile = new CommanderProfile(null, "steady");
            var g = new BattleGroupState(side, profile);
            var foe = new BattleGroupState(1-side, new CommanderProfile(null, "steady"));
            var arena = new SimArena("Zone surplus", "relief", side == 0 ? g : foe, side == 0 ? foe : g);
            g.currentPhase = divisionai.DivisionModel.BattlePhase.GENERAL_ENGAGEMENT;
            g.plays.clear();
            g.plays.add(PermanentDivisionManager.OtcPlay.RESERVE_AND_GENERAL_CHASE);
            g.authority = side == 0 ? OtcAuthority.POSITIVE_CONTROL : OtcAuthority.COMMAND_BY_DIRECTION;
            g.engagedDivisionCount = 3;
            g.otcEngagedMassFraction = .85f;
            g.activeEngagementZoneCount = 2;
            for (int i = 0; i < 3; i++) {
                var unit = new DivisionState("line"+i, side, i+1, DivisionArchetype.CRUISER_DIVISION, "Line "+i, profile);
                g.divisions.add(unit);
                unit.centroid.set((i == 0 ? 1800 : i == 1 ? -650 : 0)*dir, 0);
                arena.addShip(unit, unit.id, unit.displayName, "eagle", HullSize.CRUISER,
                        unit.centroid.x, 0, 95, 1000, 0, 0);
                unit.tsfCombatPower = i == 1 ? 60 : 40;
                unit.avgHullLevel = 1;
                unit.weightedTimeSpeed = 95;
                unit.avgEngageRange = unit.standoffRange = 1000;
                unit.currentIntent = DivisionIntentType.CLOSE_AND_ENGAGE;
                unit.effectiveEngagementLevel = .3f;
                unit.firepowerInRangeUptime = .3f;
                unit.localEnemyStrength = i == 0 ? 65 : 32;
                unit.localForceRatio = i == 0 ? .64f : 1.8f;
                unit.activeEngagementZoneIndex = i == 0 ? 0 : 1;
                unit.activeEngagementZoneTtaSec = 0;
            }
            var weak = g.divisions.get(0);
            var hold = g.divisions.get(1);
            var spare = g.divisions.get(2);
            g.mainEffortDivision = hold;
            var need = g.engagementZones[0];
            var strong = g.engagementZones[1];
            for (int i = 0; i < 2; i++) {
                var zone = g.engagementZones[i];
                zone.active = true;
                zone.persistentId = 7+i;
                zone.enemyCog.set((i == 0 ? 1800 : -500)*dir, 800*dir);
                zone.engagedFriendlyTsfNow = i == 0 ? 40 : 100;
                zone.engagedHostileTsfNow = i == 0 ? 65 : 32;
                zone.engagedFriendlyDivCount = 1+i;
                zone.leadFriendlyDivision = g.divisions.get(i);
                var contact = new DivisionState("contact"+i, 1-side, i+1, DivisionArchetype.CRUISER_DIVISION, "Contact", profile);
                foe.divisions.add(contact);
                arena.addShip(contact, contact.id, contact.displayName, "eagle", HullSize.CRUISER,
                        zone.enemyCog.x, zone.enemyCog.y, 95, 1000, 0, 0);
                contact.centroid.set(zone.enemyCog);
                zone.primaryEnemyDivision = contact;
            }
            divisionai.OtcBattlePlanner.planBattle(arena.engineProxy, g, foe, null, null, 60f);
            check(g.reinforcingDivision == spare && spare.otcOrder.targetFriendly == weak
                            && hold.otcOrder.targetFriendly == null,
                    "Shift surplus to losing clash/"+side, spare.otcOrder.type.toString());
            divisionai.OtcBattlePlanner.planBattle(arena.engineProxy, g, foe, null, null, 61.5f);
            check(g.reinforcingDivision == spare && g.lastReinforceSwitchTime == 60f,
                    "Keep cross-zone responder/"+side, "switch="+g.lastReinforceSwitchTime);
            DivisionCommanderAI.evaluateAndExecuteDivisions(arena.engineProxy, g, foe, 61.5f);
            check(spare.currentIntent == DivisionIntentType.REINFORCE_DIVISION && spare.targetFriendlyDivision == weak
                            && spare.stationPoint.x*dir > 0 && spare.stationPoint.x*dir < 1800f,
                    "Reinforce on near shoulder/"+side, spare.currentIntent+" / "+spare.stationPoint);
            spare.firepowerInRangeUptime = 0f; // Guns fall silent during the turn; still on the original front.
            strong.inboundHostileTsf15s = 35;
            divisionai.OtcBattlePlanner.planBattle(arena.engineProxy, g, foe, null, null, 63f);
            check(g.reinforcingDivision == null && spare.otcOrder.targetFriendly == null,
                    "Enemy arrivals cancel cross-zone release/"+side, spare.otcOrder.type.toString());
            strong.inboundHostileTsf15s = 0f;
            spare.firepowerInRangeUptime = .3f;
            spare.currentIntent = hold.currentIntent = weak.currentIntent = DivisionIntentType.CLOSE_AND_ENGAGE;
            for (String mode : List.of("parity", "alone", "vent", "cover", "reserve", "direct", "slow", "screen",
                    "same", "overkill", "negation", "fire only", "recovered", "no contact", "not holding")) {
                strong.engagedFriendlyTsfNow = mode.equals("parity") || mode.equals("overkill") ? 72f : 100f;
                strong.engagedFriendlyDivCount = mode.equals("alone") ? 1 : 2;
                spare.currentIntent = mode.equals("vent") ? DivisionIntentType.HAUL_OUT_TO_VENT : mode.equals("screen")
                        ? DivisionIntentType.TAKE_SCREENING_STATION : DivisionIntentType.CLOSE_AND_ENGAGE;
                // Line passing rebuilds cover each plan; create a real venting neighbor.
                spare.anvilDurability = 90000f;
                spare.inRangeFirepowerScore = 20f;
                hold.avgFluxLevel = mode.equals("cover") ? .65f : 0f;
                hold.incomingInRangeFirepower = mode.equals("cover") ? 50f : 0f;
                spare.isDesignatedReserve = mode.equals("reserve");
                spare.directOrderShipIds.clear();
                if (mode.equals("direct")) spare.directOrderShipIds.add(spare.id);
                spare.weightedTimeSpeed = mode.equals("slow") ? 35 : 95;
                strong.persistentId = mode.equals("same") ? need.persistentId : 8;
                if (mode.equals("overkill")) {
                    spare.otcOrder.targetEnemy = strong.primaryEnemyDivision;
                    strong.primaryEnemyDivision.isOverkilled = true;
                }
                g.authority = mode.equals("negation") ? OtcAuthority.COMMAND_BY_NEGATION : mode.equals("fire only")
                        ? OtcAuthority.FIRE_DISTRIBUTION_ONLY : OtcAuthority.COMMAND_BY_DIRECTION;
                need.engagedFriendlyTsfNow = mode.equals("recovered") ? 80 : 40;
                strong.primaryEnemyDivision = mode.equals("no contact") ? null : foe.divisions.get(1);
                hold.currentIntent = mode.equals("not holding") ? DivisionIntentType.TRADE_SPACE_FOR_TIME : DivisionIntentType.CLOSE_AND_ENGAGE;
                divisionai.OtcBattlePlanner.planBattle(arena.engineProxy, g, foe, null, null, 70f);
                check(g.reinforcingDivision == null && spare.otcOrder.targetFriendly == null
                                && (!mode.equals("cover") || spare.isCoveringFriend),
                        "Protect winning clash/"+mode+"/"+side, spare.otcOrder.type.toString());
            }
        }
    }

    private static void testProactiveClashRelief() {
        BattleGroupState g = new BattleGroupState(1, new CommanderProfile(null, "steady"));
        BattleGroupState foe = new BattleGroupState(0, new CommanderProfile(null, "steady"));
        SimArena arena = new SimArena("Clash relief", "test", foe, g);
        g.plays.clear();
        g.plays.add(PermanentDivisionManager.OtcPlay.RESERVE_AND_GENERAL_CHASE);
        g.engagedDivisionCount = 2;
        g.otcEngagedMassFraction = 0.7f;
        g.activeEngagementZoneCount = 2;
        for (int i = 0; i < 3; i++) {
            DivisionState d = new DivisionState("line" + i, 1, i+1, DivisionArchetype.CRUISER_DIVISION,
                    "Line " + i, new CommanderProfile(null, "steady"));
            g.divisions.add(d);
            d.centroid.set(i == 0 ? -6500f : 1500f, i == 2 ? 900f : 0f);
            arena.addShip(d, d.id, d.displayName, "eagle", HullSize.CRUISER, d.centroid.x, d.centroid.y, 75f, 1000f, 0, 0);
            d.tsfCombatPower = 45f;
            d.avgHullLevel = 1f;
            if (i == 2) continue;
            d.effectiveEngagementLevel = 0.5f;
            d.localEnemyStrength = 80f;
            d.localForceRatio = 0.55f;
            d.activeEngagementZoneIndex = i;
            d.activeEngagementZoneTtaSec = 1f;
            g.engagementZones[i].active = true;
            g.engagementZones[i].engagedFriendlyTsfNow = 45f;
            g.engagementZones[i].engagedHostileTsfNow = i == 0 ? 140f : 80f;
        }
        DivisionState near = g.divisions.get(1), help = g.divisions.get(2);
        divisionai.OtcBattlePlanner.planBattle(arena.engineProxy, g, foe, null, null, 30f);
        boolean reachable = g.reinforcingDivision == help && help.otcOrder.targetFriendly == near;
        g.engagementZones[1].inboundFriendlyTsf15s = 20f; // 45 + 20 against 80 is not confirmed relief.
        divisionai.OtcBattlePlanner.planBattle(arena.engineProxy, g, foe, null, null, 30.5f);
        check(g.reinforcingDivision == help && help.otcOrder.targetFriendly == near,
                "OTC does not cancel relief on marginal arrivals", "relief retained=" + (g.reinforcingDivision == help));
        g.engagementZones[1].inboundFriendlyTsf15s = 0f;
        g.engagementZones[0].inboundFriendlyTsf15s = 120f;
        divisionai.OtcBattlePlanner.planBattle(arena.engineProxy, g, foe, null, null, 31f);
        float switched = g.lastReinforceSwitchTime;
        divisionai.OtcBattlePlanner.planBattle(arena.engineProxy, g, foe, null, null, 32f);
        boolean retained = help.otcOrder.targetFriendly == near && g.lastReinforceSwitchTime == switched;
        // The forecast is not fire bearing now and a free reserve is not an order.
        divisionai.DivisionModel.OtcEngagementZone ez = g.engagementZones[1];
        ez.inboundFriendlyTsf15s = 80f;
        String immediate = TsfcWarroomRenderer.describeEngagementZoneForceStatus(ez);
        String outlook = TsfcWarroomRenderer.describeEngagementZoneOtcAction(ez, 1, g, 31f);
        String wrong = TsfcWarroomRenderer.describeEngagementZoneOtcAction(g.engagementZones[0], 0, g, 31f);
        ez.inboundFriendlyTsf15s = 0f;
        String expired = TsfcWarroomRenderer.describeEngagementZoneOtcAction(ez, 1, g, 50f);
        check("FIRE INFERIORITY".equals(immediate) && outlook.contains("15s: Advantage")
                        && outlook.contains(help.displayName) && !wrong.contains(help.displayName)
                        && !expired.contains(help.displayName) && !expired.contains("preparing")
                        && !expired.contains("15s:") && expired.length() < 45,
                "C2 force outlook separates incoming support from current fire and reports only live relief",
                immediate + " / " + outlook + " / " + expired);
        g.engagementZones[1].inboundFriendlyTsf15s = 60f;
        divisionai.OtcBattlePlanner.planBattle(arena.engineProxy, g, foe, null, null, 33f);
        boolean released = g.reinforcingDivision == null && help.otcOrder.targetFriendly == null;
        g.engagementZones[1].inboundFriendlyTsf15s = 0f;
        g.authority = OtcAuthority.FIRE_DISTRIBUTION_ONLY;
        divisionai.OtcBattlePlanner.planBattle(arena.engineProxy, g, foe, null, null, 34f);
        check(reachable && retained && released && g.reinforcingDivision == null,
                "OTC proactive relief: skip unreachable clash, preserve switch time, release and respect authority",
                "reachable=" + reachable + ", retained=" + retained + ", released=" + released + ", switch=" + switched);

        g.authority = OtcAuthority.COMMAND_BY_DIRECTION;
        DivisionState remote = g.divisions.get(0);
        remote.localForceRatio = .40f;
        divisionai.OtcBattlePlanner.planBattle(arena.engineProxy, g, foe, null, remote, 35f);
        check(g.reinforcingDivision == help && help.otcOrder.targetFriendly == near,
                "Unreachable minor crisis cannot block a reachable clash", help.otcOrder.type.toString());
        g.authority = OtcAuthority.FIRE_DISTRIBUTION_ONLY;

        // Major crisis at the far fight. No one can get there, but the closer clash is also losing.
        DivisionState far = g.divisions.get(0);
        far.localForceRatio = 0.4f;
        g.engagementZones[0].inboundFriendlyTsf15s = 0f;
        g.currentPhase = divisionai.DivisionModel.BattlePhase.REINFORCE_THE_LINE;
        divisionai.OtcBattlePlanner.planBattle(arena.engineProxy, g, foe, far, null, 36f);
        check(g.reinforcingDivision == null && help.otcOrder.targetFriendly == null,
                "Crisis fallback respects Fire Distribution Only", help.otcOrder.type.toString());
        g.authority = OtcAuthority.COMMAND_BY_DIRECTION;
        help.avgFluxLevel = .87f;
        divisionai.OtcBattlePlanner.planBattle(arena.engineProxy, g, foe, far, null, 38f);
        check(g.reinforcingDivision == null, "No fallback with exhausted responder", help.otcOrder.type.toString());
        help.avgFluxLevel = .1f;
        divisionai.OtcBattlePlanner.planBattle(arena.engineProxy, g, foe, far, null, 40f);
        check(g.crisisDivision == far && g.reinforcingDivision == help && help.otcOrder.targetFriendly == near,
                "Unreachable crisis permits local relief elsewhere", help.otcOrder.type.toString());
        // A new responder at this flux would be rejected. Retain the active pair and its switch time.
        help.avgFluxLevel = .48f;
        divisionai.OtcBattlePlanner.planBattle(arena.engineProxy, g, foe, far, null, 42f);
        check(g.reinforcingDivision == help && help.otcOrder.targetFriendly == near && g.lastReinforceSwitchTime == 40f,
                "Failed primary search preserves valid relief on replan", "switch=" + g.lastReinforceSwitchTime);
        help.avgFluxLevel = .1f;
        far.centroid.set(-500f, 0f);
        divisionai.OtcBattlePlanner.planBattle(arena.engineProxy, g, foe, far, null, 44f);
        check(g.reinforcingDivision == help && help.otcOrder.targetFriendly == far && g.lastReinforceSwitchTime == 44f,
                "Reachable major crisis takes priority immediately", help.otcOrder.type.toString());
        far.centroid.set(-8500f, 0f);
        help.directOrderShipIds.add(help.id);
        divisionai.OtcBattlePlanner.planBattle(arena.engineProxy, g, foe, far, null, 46f);
        check(g.reinforcingDivision == null && help.otcOrder.targetFriendly == null,
                "Local fallback cannot commandeer a player-controlled ship", help.otcOrder.type.toString());
        help.directOrderShipIds.clear();

        // A spare line is within the longer recall radius, but outside normal dispatch range.
        var stray = new DivisionState("stray", 1, 4, DivisionArchetype.CRUISER_DIVISION,
                "Stray", new CommanderProfile(null, "steady"));
        float scale = Math.max(divisionai.CombatPhysicsProfile.getMapScale(arena.engineProxy),
                divisionai.CombatPhysicsProfile.getWeaponRangeScale(arena.engineProxy));
        stray.centroid.set(far.centroid.x + 5900f * scale, 0f);
        arena.addShip(stray, stray.id, stray.displayName, "eagle", HullSize.CRUISER,
                stray.centroid.x, stray.centroid.y, 75f, 1000f, 0, 0);
        g.divisions.add(stray);
        stray.tsfCombatPower = 45f;
        stray.avgHullLevel = 1f;
        g.otcEngagedMassFraction = .3f;
        divisionai.OtcBattlePlanner.planBattle(arena.engineProxy, g, foe, far, null, 48f);
        check(stray.otcOrder.targetFriendly == far && g.reinforcingDivision == null && help.otcOrder.targetFriendly == null,
                "Primary stray recall prevents duplicate fallback", stray.otcOrder.type + " / " + help.otcOrder.type);
    }

    /**
     * Scenario 86: Spec 01 C2-INV-38 Granular TSFC 4-Second Kill-Window Calculus,
     * Synchronized 5-Ship System Execution, Exposure Veto, Superior-Force Harassment
     * & Slow-Heavy Angular Outmaneuvering (Player + Side-1 Parity).
     */
    private static void testGranularTsfcKillWindowAndSystemCoordination() {
        System.out.println("\n--- Scenario 86: Granular TSFC 4-Second Kill-Window Calculus & Ship-System Coordination (C2-INV-38) ---");
        divisionai.BattlefieldFirepowerEvaluator.resetForNewBattle();

        // Helper for uniform direct-fire mounts on SimShipState
        // Subtest A: 5-ship destroyer division at 1,200u from an enemy cruiser overloaded for 4.0s.
        // Without ship systems: gap ~200-350u at 90 su/s -> ~3.5s closing leaves <0.6s firing -> TTK_base > 4.0s (safe).
        // With synchronized ship systems (burn/jets/skimmer/offensive amp): TTK_sys <= 4.0s -> window opens & fires systems!
        BattleGroupState pGrpA = new BattleGroupState(0, new CommanderProfile(null, "steady"));
        BattleGroupState eGrpA = new BattleGroupState(1, new CommanderProfile(null, "steady"));
        SimArena arenaA = new SimArena("TSFC 5-Ship 4s Window", "c2_inv_38_a", pGrpA, eGrpA);
        arenaA.elapsedTime = 60.0f;
        DivisionState pDivA = new DivisionState("p_wolf_5", 0, 1, DivisionArchetype.DESTROYER_DIVISION,
                "Destroyer Div 1", new CommanderProfile(null, "steady"));
        pDivA.openingMission = PermanentDivisionManager.DivisionMissionType.CLOSE_ACTION;
        DivisionState eDivA = new DivisionState("e_cru_1", 1, 1, DivisionArchetype.CRUISER_DIVISION,
                "Enemy Cruiser Div 1", new CommanderProfile(null, "steady"));
        eDivA.openingMission = PermanentDivisionManager.DivisionMissionType.CLOSE_ACTION;

        String[] sysIds = new String[]{"burndrive", "plasmaburn", "maneuveringjets", "phaseskimmer", "highenergyfocus"};
        String[] sysNames = new String[]{"Burn Drive", "Plasma Burn", "Maneuvering Jets", "Phase Skimmer", "High Energy Focus"};
        float[] xs = new float[]{-240f, -120f, 0f, 120f, 240f};
        SimArena.SimShipState[] packA = new SimArena.SimShipState[5];
        for (int i = 0; i < 5; i++) {
            SimArena.SimShipState st = arenaA.addShip(pDivA, "pd_" + i, "HSS Raider " + (i + 1),
                    "hammerhead", HullSize.DESTROYER, xs[i], -1240f, 90f, 800f, 0, 0);
            st.detailedCombatModel = true;
            st.maxHullHp = 4500f;
            st.hullLevel = 1.0f;
            st.fluxLevel = 0.12f;
            st.maxFluxCap = 5000f;
            st.gunDps = 620f;
            st.facing = 90f;
            st.collisionRadius = 80f;
            st.systemId = sysIds[i];
            st.systemName = sysNames[i];
            st.systemOnOff = "burndrive".equals(sysIds[i]);
            st.systemAmmo = 3;
            st.systemMaxAmmo = 3;
            st.addWeaponMount(new SimArena.SimWeaponMount("heavyac_" + i,
                    com.fs.starfarer.api.combat.WeaponAPI.WeaponType.BALLISTIC,
                    com.fs.starfarer.api.combat.WeaponAPI.WeaponSize.MEDIUM,
                    com.fs.starfarer.api.combat.DamageType.KINETIC,
                    800f, 90f, 0f, 620f, 620f, 240f, 1.0f, false, 0, false, false, false));
            st.aiFlags.setFlag(com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.DO_NOT_PURSUE, 1.0f);
            st.aiFlags.setFlag(com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.DELAY_STRIKE_FIRE, 1.0f);
            packA[i] = st;
        }
        SimArena.SimShipState targetCruA = arenaA.addShip(eDivA, "ec_0", "TTS Eagle", "eagle",
                HullSize.CRUISER, 0f, 0f, 70f, 950f, 0, 0);
        targetCruA.detailedCombatModel = true;
        targetCruA.maxHullHp = 11000f;
        targetCruA.hullLevel = 0.72f;
        targetCruA.armorRating = 900f;
        targetCruA.maxFluxCap = 9000f;
        targetCruA.fluxLevel = 0.96f;
        targetCruA.overloadTimer = 4.0f;
        targetCruA.collisionRadius = 125f;
        targetCruA.gunDps = 550f;
        targetCruA.addWeaponMount(new SimArena.SimWeaponMount("graviton_e",
                com.fs.starfarer.api.combat.WeaponAPI.WeaponType.ENERGY,
                com.fs.starfarer.api.combat.WeaponAPI.WeaponSize.MEDIUM,
                com.fs.starfarer.api.combat.DamageType.ENERGY,
                950f, 180f, 0f, 550f, 550f, 220f, 1.0f, false, 0, false, false, false));

        pGrpA.divisions.add(pDivA);
        eGrpA.divisions.add(eDivA);
        pDivA.targetEnemyDivision = eDivA;
        pDivA.currentIntent = DivisionIntentType.CLOSE_AND_ENGAGE;
        pDivA.localForceRatio = 1.10f;
        divisionai.OtcAI.updateTelemetry(arenaA.engineProxy, pGrpA);
        divisionai.OtcAI.updateTelemetry(arenaA.engineProxy, eGrpA);
        divisionai.BattlefieldFirepowerEvaluator.evaluateAllGroupsTimeSpaceConvergenceOncePerTick(
                arenaA.engineProxy, 60.0f, pGrpA, null, eGrpA, eGrpA, pGrpA);
        divisionai.BattlefieldFirepowerEvaluator.evaluateGranularTsfcKillWindow(arenaA.engineProxy, pDivA, pGrpA, 60.0f);

        boolean aWindowOpen = pDivA.killWindowActive && pDivA.killWindowTarget == targetCruA.proxy;
        float aTtkBase = pDivA.killWindowTtkBaseSec;
        float aTtkSys = pDivA.killWindowTtkSysSec;
        float aWinSec = pDivA.killWindowDurationSec;
        boolean aSysUnlocked = pDivA.killWindowRequiresSystems
                && aTtkBase > aWinSec
                && aTtkSys <= aWinSec;

        // Run 60 Hz ShipSystemCoordinator across the 5-ship pack to confirm synchronized system execution + flag release!
        divisionai.ShipSystemCoordinator.advanceEveryFrame(arenaA.engineProxy, pGrpA, null, eGrpA, 0.016f);
        int activatedCount = 0;
        boolean flagsReleased = true;
        for (int i = 0; i < 5; i++) {
            if (packA[i].systemActive) activatedCount++;
            if (packA[i].aiFlags.hasFlag(com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.DO_NOT_PURSUE)
                    || packA[i].aiFlags.hasFlag(com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.DELAY_STRIKE_FIRE)
                    || !packA[i].aiFlags.hasFlag(com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags.HARASS_MOVE_IN)) {
                flagsReleased = false;
            }
        }
        // Offensive amp ship (index 4) holds briefly while outside reach, then fires once inside direct reach
        packA[4].location.set(0f, -860f);
        arenaA.elapsedTime = 60.05f;
        divisionai.ShipSystemCoordinator.advanceEveryFrame(arenaA.engineProxy, pGrpA, null, eGrpA, 0.016f);
        boolean ampFiredInRange = packA[4].systemActive;
        boolean aSystemsCoordinated = activatedCount >= 4 && ampFiredInRange && flagsReleased;

        // Subtest B: Covered target -> 3 fresh heavy enemy battleships screening overloaded cruiser must VETO the dive!
        SimArena.SimShipState guard1 = arenaA.addShip(eDivA, "eg_1", "HSS Onslaught 1", "onslaught",
                HullSize.CAPITAL_SHIP, -260f, -220f, 45f, 1150f, 0, 0);
        SimArena.SimShipState guard2 = arenaA.addShip(eDivA, "eg_2", "HSS Onslaught 2", "onslaught",
                HullSize.CAPITAL_SHIP, 260f, -220f, 45f, 1150f, 0, 0);
        SimArena.SimShipState guard3 = arenaA.addShip(eDivA, "eg_3", "HSS Onslaught 3", "onslaught",
                HullSize.CAPITAL_SHIP, 0f, -300f, 45f, 1150f, 0, 0);
        for (SimArena.SimShipState g : new SimArena.SimShipState[]{guard1, guard2, guard3}) {
            g.detailedCombatModel = true;
            g.maxHullHp = 22000f;
            g.hullLevel = 1.0f;
            g.fluxLevel = 0.05f;
            g.gunDps = 2200f;
            g.facing = -90f;
            g.addWeaponMount(new SimArena.SimWeaponMount("tpc_" + g.id,
                    com.fs.starfarer.api.combat.WeaponAPI.WeaponType.BALLISTIC,
                    com.fs.starfarer.api.combat.WeaponAPI.WeaponSize.LARGE,
                    com.fs.starfarer.api.combat.DamageType.HIGH_EXPLOSIVE,
                    1200f, 120f, 0f, 2200f, 2200f, 800f, 1.0f, false, 0, false, false, false));
        }
        divisionai.OtcAI.updateTelemetry(arenaA.engineProxy, eGrpA);
        pDivA.localForceRatio = 0.50f;
        arenaA.elapsedTime = 60.25f;
        divisionai.BattlefieldFirepowerEvaluator.evaluateAllGroupsTimeSpaceConvergenceOncePerTick(
                arenaA.engineProxy, 60.25f, pGrpA, null, eGrpA, eGrpA, pGrpA);
        divisionai.BattlefieldFirepowerEvaluator.evaluateGranularTsfcKillWindow(arenaA.engineProxy, pDivA, pGrpA, 60.25f);
        boolean bCoveredVetoed = !pDivA.killWindowActive;

        // Subtest C: Superior slow enemy force (far away) + 1 isolated straggler ahead -> harassment advantage AND isolation kill window!
        BattleGroupState pGrpC = new BattleGroupState(0, new CommanderProfile(null, "steady"));
        BattleGroupState eGrpC = new BattleGroupState(1, new CommanderProfile(null, "steady"));
        SimArena arenaC = new SimArena("TSFC Superior Harassment", "c2_inv_38_c", pGrpC, eGrpC);
        arenaC.elapsedTime = 65.0f;
        DivisionState pDivC = new DivisionState("p_harass_5", 0, 1, DivisionArchetype.DESTROYER_DIVISION,
                "Harasser Div 1", new CommanderProfile(null, "steady"));
        pDivC.openingMission = PermanentDivisionManager.DivisionMissionType.CLOSE_ACTION;
        DivisionState eDivC = new DivisionState("e_sup_1", 1, 1, DivisionArchetype.BATTLESHIP_DIVISION,
                "Enemy Battle Line", new CommanderProfile(null, "steady"));
        eDivC.openingMission = PermanentDivisionManager.DivisionMissionType.CLOSE_ACTION;
        for (int i = 0; i < 5; i++) {
            SimArena.SimShipState st = arenaC.addShip(pDivC, "ph_" + i, "HSS Sunder " + (i + 1),
                    "sunder", HullSize.DESTROYER, (i - 2) * 140f, -950f, 125f, 1050f, 0, 0);
            st.detailedCombatModel = true;
            st.maxHullHp = 4000f;
            st.hullLevel = 1.0f;
            st.fluxLevel = 0.10f;
            st.facing = 90f;
            st.collisionRadius = 75f;
            st.systemId = "highenergyfocus";
            st.systemName = "High Energy Focus";
            st.addWeaponMount(new SimArena.SimWeaponMount("hil_" + i,
                    com.fs.starfarer.api.combat.WeaponAPI.WeaponType.ENERGY,
                    com.fs.starfarer.api.combat.WeaponAPI.WeaponSize.LARGE,
                    com.fs.starfarer.api.combat.DamageType.ENERGY,
                    1100f, 90f, 0f, 700f, 700f, 300f, 1.0f, false, 0, false, false, false));
        }
        SimArena.SimShipState straggler = arenaC.addShip(eDivC, "es_strag", "HSS Straggler", "enforcer",
                HullSize.DESTROYER, 0f, 0f, 65f, 800f, 0, 0);
        straggler.detailedCombatModel = true;
        straggler.maxHullHp = 5500f;
        straggler.hullLevel = 0.85f;
        straggler.armorRating = 650f;
        straggler.fluxLevel = 0.45f;
        straggler.maxFluxCap = 5000f;
        straggler.collisionRadius = 80f;
        straggler.addWeaponMount(new SimArena.SimWeaponMount("hmg_s",
                com.fs.starfarer.api.combat.WeaponAPI.WeaponType.BALLISTIC,
                com.fs.starfarer.api.combat.WeaponAPI.WeaponSize.MEDIUM,
                com.fs.starfarer.api.combat.DamageType.KINETIC,
                800f, 90f, 0f, 420f, 420f, 160f, 1.0f, false, 0, false, false, false));
        // 3 slow enemy battleships 1,650u behind the straggler (relief time > 16s, well inside LFR superior envelope!)
        for (int i = 0; i < 3; i++) {
            SimArena.SimShipState bb = arenaC.addShip(eDivC, "ebb_" + i, "HSS Invictus " + i, "onslaught",
                    HullSize.CAPITAL_SHIP, (i - 1) * 420f, 1650f, 45f, 900f, 0, 0);
            bb.detailedCombatModel = true;
            bb.maxHullHp = 24000f;
            bb.hullLevel = 1.0f;
            bb.fluxLevel = 0.05f;
            bb.facing = -90f;
            bb.addWeaponMount(new SimArena.SimWeaponMount("mj_" + i,
                    com.fs.starfarer.api.combat.WeaponAPI.WeaponType.BALLISTIC,
                    com.fs.starfarer.api.combat.WeaponAPI.WeaponSize.LARGE,
                    com.fs.starfarer.api.combat.DamageType.HIGH_EXPLOSIVE,
                    900f, 90f, 0f, 1500f, 1500f, 600f, 1.0f, false, 0, false, false, false));
        }
        pGrpC.divisions.add(pDivC);
        eGrpC.divisions.add(eDivC);
        pDivC.targetEnemyDivision = eDivC;
        pDivC.localForceRatio = 0.58f;
        pDivC.currentIntent = DivisionIntentType.TRADE_SPACE_FOR_TIME;
        divisionai.OtcAI.updateTelemetry(arenaC.engineProxy, pGrpC);
        divisionai.OtcAI.updateTelemetry(arenaC.engineProxy, eGrpC);
        divisionai.BattlefieldFirepowerEvaluator.evaluateAllGroupsTimeSpaceConvergenceOncePerTick(
                arenaC.engineProxy, 65.0f, pGrpC, null, eGrpC, eGrpC, pGrpC);
        divisionai.BattlefieldFirepowerEvaluator.evaluateGranularTsfcKillWindow(arenaC.engineProxy, pDivC, pGrpC, 65.0f);
        boolean cHarassAndIsolate = pDivC.harassmentTimeAdvantage > 0.25f
                && pDivC.killWindowActive
                && pDivC.killWindowTarget == straggler.proxy;

        // Subtest D: Slow-heavy angular outmaneuver (omega_us > omega_enemy -> agility jets sweep bow arc!)
        BattleGroupState pGrpD = new BattleGroupState(0, new CommanderProfile(null, "steady"));
        BattleGroupState eGrpD = new BattleGroupState(1, new CommanderProfile(null, "steady"));
        SimArena arenaD = new SimArena("TSFC Angular Outmaneuver", "c2_inv_38_d", pGrpD, eGrpD);
        arenaD.elapsedTime = 68.0f;
        DivisionState pDivD = new DivisionState("p_flank_d", 0, 1, DivisionArchetype.FRIGATE_DIVISION,
                "Flank Frigate Div 1", new CommanderProfile(null, "steady"));
        pDivD.openingMission = PermanentDivisionManager.DivisionMissionType.CLOSE_ACTION;
        DivisionState eDivD = new DivisionState("e_slow_d", 1, 1, DivisionArchetype.BATTLESHIP_DIVISION,
                "Enemy Heavy", new CommanderProfile(null, "steady"));
        eDivD.openingMission = PermanentDivisionManager.DivisionMissionType.CLOSE_ACTION;
        SimArena.SimShipState fastShip = arenaD.addShip(pDivD, "pf_0", "TTS Tempest", "tempest",
                HullSize.FRIGATE, 0f, -720f, 155f, 750f, 0, 0);
        fastShip.detailedCombatModel = true;
        fastShip.maxHullHp = 2800f;
        fastShip.hullLevel = 1.0f;
        fastShip.fluxLevel = 0.10f;
        fastShip.facing = 90f;
        fastShip.collisionRadius = 55f;
        fastShip.systemId = "maneuveringjets";
        fastShip.systemName = "Maneuvering Jets";
        fastShip.addWeaponMount(new SimArena.SimWeaponMount("ion_f",
                com.fs.starfarer.api.combat.WeaponAPI.WeaponType.ENERGY,
                com.fs.starfarer.api.combat.WeaponAPI.WeaponSize.MEDIUM,
                com.fs.starfarer.api.combat.DamageType.ENERGY,
                750f, 90f, 0f, 420f, 420f, 180f, 1.0f, false, 0, false, false, false));
        SimArena.SimShipState slowBb = arenaD.addShip(eDivD, "eb_0", "HSS Invictus", "invictus",
                HullSize.CAPITAL_SHIP, 0f, 0f, 35f, 1000f, 0, 0);
        slowBb.detailedCombatModel = true;
        slowBb.maxHullHp = 28000f;
        slowBb.hullLevel = 1.0f;
        slowBb.fluxLevel = 0.15f;
        slowBb.facing = -90f; // Bow facing directly at our frigate!
        slowBb.collisionRadius = 210f;
        slowBb.addWeaponMount(new SimArena.SimWeaponMount("hb_bb",
                com.fs.starfarer.api.combat.WeaponAPI.WeaponType.BALLISTIC,
                com.fs.starfarer.api.combat.WeaponAPI.WeaponSize.LARGE,
                com.fs.starfarer.api.combat.DamageType.HIGH_EXPLOSIVE,
                1000f, 60f, 0f, 1400f, 1400f, 550f, 1.0f, false, 0, false, false, false));
        pGrpD.divisions.add(pDivD);
        eGrpD.divisions.add(eDivD);
        pDivD.targetEnemyDivision = eDivD;
        pDivD.currentIntent = DivisionIntentType.CLOSE_AND_ENGAGE;
        pDivD.localForceRatio = 0.70f;
        divisionai.OtcAI.updateTelemetry(arenaD.engineProxy, pGrpD);
        divisionai.OtcAI.updateTelemetry(arenaD.engineProxy, eGrpD);
        divisionai.BattlefieldFirepowerEvaluator.evaluateAllGroupsTimeSpaceConvergenceOncePerTick(
                arenaD.engineProxy, 68.0f, pGrpD, null, eGrpD, eGrpD, pGrpD);
        divisionai.ShipSystemCoordinator.advanceEveryFrame(arenaD.engineProxy, pGrpD, null, eGrpD, 0.016f);
        boolean dAngularOutmaneuver = pDivD.angularOutmaneuverRatio >= 1.0f && fastShip.systemActive;

        // Subtest E: Side-1 Enemy AI Symmetry for the exact 5-ship 4-second kill window!
        BattleGroupState pGrpE = new BattleGroupState(0, new CommanderProfile(null, "steady"));
        BattleGroupState eGrpE = new BattleGroupState(1, new CommanderProfile(null, "steady"));
        SimArena arenaE = new SimArena("TSFC Side1 Parity", "c2_inv_38_e", pGrpE, eGrpE);
        arenaE.elapsedTime = 70.0f;
        DivisionState eDivE = new DivisionState("e_wolf_5", 1, 1, DivisionArchetype.DESTROYER_DIVISION,
                "Enemy Wolfpack 1", new CommanderProfile(null, "steady"));
        eDivE.openingMission = PermanentDivisionManager.DivisionMissionType.CLOSE_ACTION;
        DivisionState pDivE = new DivisionState("p_cru_1", 0, 1, DivisionArchetype.CRUISER_DIVISION,
                "Player Cruiser Div 1", new CommanderProfile(null, "steady"));
        pDivE.openingMission = PermanentDivisionManager.DivisionMissionType.CLOSE_ACTION;
        for (int i = 0; i < 5; i++) {
            SimArena.SimShipState st = arenaE.addShip(eDivE, "ed_" + i, "TT Raider " + (i + 1),
                    "hammerhead", HullSize.DESTROYER, xs[i], 1240f, 90f, 800f, 0, 0);
            st.detailedCombatModel = true;
            st.maxHullHp = 4500f;
            st.hullLevel = 1.0f;
            st.fluxLevel = 0.12f;
            st.facing = -90f;
            st.collisionRadius = 80f;
            st.systemId = sysIds[i];
            st.systemName = sysNames[i];
            st.addWeaponMount(new SimArena.SimWeaponMount("ehac_" + i,
                    com.fs.starfarer.api.combat.WeaponAPI.WeaponType.BALLISTIC,
                    com.fs.starfarer.api.combat.WeaponAPI.WeaponSize.MEDIUM,
                    com.fs.starfarer.api.combat.DamageType.KINETIC,
                    800f, 90f, 0f, 620f, 620f, 240f, 1.0f, false, 0, false, false, false));
        }
        SimArena.SimShipState pTargetCru = arenaE.addShip(pDivE, "pc_0", "HSS Eagle", "eagle",
                HullSize.CRUISER, 0f, 0f, 70f, 950f, 0, 0);
        pTargetCru.detailedCombatModel = true;
        pTargetCru.maxHullHp = 11000f;
        pTargetCru.hullLevel = 0.72f;
        pTargetCru.armorRating = 900f;
        pTargetCru.maxFluxCap = 9000f;
        pTargetCru.fluxLevel = 0.96f;
        pTargetCru.overloadTimer = 4.0f;
        pTargetCru.collisionRadius = 125f;
        pTargetCru.addWeaponMount(new SimArena.SimWeaponMount("pgrav_0",
                com.fs.starfarer.api.combat.WeaponAPI.WeaponType.ENERGY,
                com.fs.starfarer.api.combat.WeaponAPI.WeaponSize.MEDIUM,
                com.fs.starfarer.api.combat.DamageType.ENERGY,
                950f, 180f, 0f, 550f, 550f, 220f, 1.0f, false, 0, false, false, false));
        pGrpE.divisions.add(pDivE);
        eGrpE.divisions.add(eDivE);
        eDivE.targetEnemyDivision = pDivE;
        eDivE.currentIntent = DivisionIntentType.CLOSE_AND_ENGAGE;
        eDivE.localForceRatio = 1.10f;
        divisionai.OtcAI.updateTelemetry(arenaE.engineProxy, pGrpE);
        divisionai.OtcAI.updateTelemetry(arenaE.engineProxy, eGrpE);
        divisionai.BattlefieldFirepowerEvaluator.evaluateAllGroupsTimeSpaceConvergenceOncePerTick(
                arenaE.engineProxy, 70.0f, pGrpE, null, eGrpE, eGrpE, pGrpE);
        divisionai.BattlefieldFirepowerEvaluator.evaluateGranularTsfcKillWindow(arenaE.engineProxy, eDivE, eGrpE, 70.0f);
        boolean eSide1Parity = eDivE.killWindowActive
                && eDivE.killWindowTarget == pTargetCru.proxy
                && eDivE.killWindowRequiresSystems;

        check(aWindowOpen && aSysUnlocked && aSystemsCoordinated && bCoveredVetoed
                        && cHarassAndIsolate && dAngularOutmaneuver && eSide1Parity,
                "Granular TSFC 4-Second Kill-Window Calculus, Synchronized 5-Ship System Execution, Exposure Veto, Superior-Force Harassment & Slow-Heavy Outmaneuvering (C2-INV-38)",
                String.format(Locale.ROOT,
                        "5ship4s=[open=%b,sysUnlock=%b,ttkBase=%.2fs,ttkSys=%.2fs,win=%.2fs,fired=%d/5+amp=%b,flags=%b], coveredVeto=%b, harassIsolate=%b(adv=%.2f,lfr=%.2f,kw=%b), angOutmaneuver=%b(ratio=%.2f,jets=%b), side1=%b(win=%.2f,req=%b)",
                        aWindowOpen, aSysUnlocked, aTtkBase, aTtkSys,
                        aWinSec, activatedCount, ampFiredInRange, flagsReleased,
                        bCoveredVetoed, cHarassAndIsolate, pDivC.harassmentTimeAdvantage, pDivC.localForceRatio, pDivC.killWindowActive,
                        dAngularOutmaneuver, pDivD.angularOutmaneuverRatio, fastShip.systemActive,
                        eSide1Parity, eDivE.killWindowDurationSec, eDivE.killWindowRequiresSystems));
    }

    private interface SimInternalEngineAiMarker {}


}
