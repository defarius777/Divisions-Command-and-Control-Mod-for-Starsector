package divisionai;

import com.fs.starfarer.api.combat.BattleObjectiveAPI;
import com.fs.starfarer.api.combat.CombatEngineAPI;
import com.fs.starfarer.api.combat.ShieldAPI;
import com.fs.starfarer.api.combat.ShipAIConfig;
import com.fs.starfarer.api.combat.ShipAIPlugin;
import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.api.combat.ShipCommand;
import com.fs.starfarer.api.combat.ShipSystemAPI;
import com.fs.starfarer.api.combat.ShipwideAIFlags;
import com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags;
import com.fs.starfarer.api.combat.WeaponAPI;
import divisionai.DivisionModel.BattleGroupState;
import divisionai.DivisionModel.DivisionIntentType;
import divisionai.DivisionModel.DivisionState;
import divisionai.PermanentDivisionManager.DivisionRammingMode;
import divisionai.ShipSystemCoordinator.ShipSkillCategory;
import divisionai.ShipSystemCoordinator.ShipSkillProfile;
import org.lwjgl.util.vector.Vector2f;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.Arrays;
import java.util.List;
import java.util.WeakHashMap;

/**
 * Ship-Level Tactical C2 & Helmsmanship Governor ("Ship Captain").
 *
 * <p>Completes the 5-tier naval C2 hierarchy:
 * <pre>
 *   Player (Admiral) -> OTC (Fleet Command) -> Division Leader -> Ship Captain (ShipCaptainAI) -> Basic Ship AI
 * </pre>
 *
 * <p>In Starsector's {@code CombatEngine.advance(dt)}, each ship executes {@code ship.getAI().advance(dt)}
 * immediately followed on the next line by {@code ship.advance(dt)} (which drains {@code ship.commands},
 * strips {@code ship.blockedCommands}, and runs {@code engineController.processCommands}). By wrapping the
 * underlying {@link ShipAIPlugin} ({@code BasicShipAI} or a third-party ship AI such as {@code AI Tweaks}),
 * {@code ShipCaptainAI} runs <b>in the exact window between {@code BasicShipAI.advance(dt)} and
 * {@code Ship.advance(dt)}</b>, giving the Ship Captain same-frame veto and helm authority ("taking the conn")
 * over suicidal {@code BasicShipAI} impulses:
 * <ol>
 *   <li><b>Closed-Loop Newtonian Objective Capture & Waypoint Braking</b>: Replaces vanilla {@code ooOo}'s
 *       hardcoded {@code 500u} braking gate with true stopping kinematics ({@code v_in^2 / (2 * decel)})
 *       so fast frigates bleed speed smoothly onto Control Points and settle inside the capture ring on the
 *       first pass instead of overshooting by 800-1,200u in pendulum loops.</li>
 *   <li><b>Mobility System Overshoot Veto & Post-Burn Damping</b>: Vetoes forward burst/burn {@code USE_SYSTEM}
 *       commands that would catapult a hull past an uncaptured objective or through its own battleline into
 *       enemy crossfire, and actively damps residual overspeed ({@code v > maxSpeed}) when overhauls disable
 *       vanilla post-system slowdown.</li>
 *   <li><b>Physics-Scaled Vent & Disengagement Discipline</b>: Vetoes suicidal open-space {@code VENT_FLUX}
 *       inside extended enemy weapon envelopes (where vanilla's hardcoded {@code 2,200u} threat horizon thinks
 *       3,000u is safe) and initiates shielded {@code BACK_OFF} before compressed-speed pursuit traps high-flux
 *       hulls.</li>
 * </ol>
 *
 * <p>All trig and angular checks use {@link CombatPhysicsProfile#fastCosDeg(float)} /
 * {@link CombatPhysicsProfile#fastSinDeg(float)} and vector dot/cross products (zero {@code Math.sin/cos/atan2/pow}
 * {@code CallLeafNoFP} nodes in 60 Hz paths, zero reflection, full {@code 0.98a-RC8} and {@code 0.98.5a} binary
 * compatibility).
 */
public final class ShipCaptainAI implements ShipAIPlugin {

    private static CombatEngineAPI activeEngine = null;
    private static BattleGroupState activePlayerGroup = null;
    private static BattleGroupState activeAlliedGroup = null;
    private static BattleGroupState activeEnemyGroup = null;
    private static final float[] SALVO_SCRATCH = new float[6];

    // Tracks installed ShipCaptainAI per ShipAPI.
    // CRITICAL: In Starsector's `Ship.setShipAI(ShipAIPlugin)`, non-internal ShipAIPlugins are wrapped inside a
    // `Ship$ShipAIWrapper` (which implements internal `AI` + `ShipAIPlugin`), so `ship.getShipAI()` returns that
    // `Ship$ShipAIWrapper` instance rather than `this`! Caching `installedOuterWrapper` (1) prevents re-wrapping
    // on subsequent frames (which otherwise stacks +1 nested wrapper layer per frame!), and (2) lets `advance(dt)`
    // restore `installedOuterWrapper` directly via `Ship.setShipAI(AI)` with zero per-frame object allocations!
    private static final WeakHashMap<ShipAPI, ShipCaptainAI> INSTALLED_CAPTAINS = new WeakHashMap<>();

    // Tracks the last MutableShipStats maxSpeed multiplier applied by the Engine Order Telegraph per ship.
    public static final String TELEGRAPH_STAT_ID = "divisionai_engine_telegraph";
    private static final WeakHashMap<ShipAPI, float[]> TELEGRAPH_APPLIED_MULT = new WeakHashMap<>();
    private static final WeakHashMap<ShipAIConfig, Boolean> ORIG_BACKING_OFF_ALLOWED = new WeakHashMap<>();
    private static final ShipAIConfig PROBE_SENTINEL_CONFIG = createProbeConfig();
    private static final ShipwideAIFlags PROBE_SENTINEL_FLAGS = new ShipwideAIFlags();

    private static final int DISPATCH_DO_NOT_FIRE = 1;
    private static final int DISPATCH_FORCE_EVAL = 1 << 1;
    private static final int DISPATCH_NEEDS_REFIT = 1 << 2;
    private static final int DISPATCH_GET_AI_FLAGS = 1 << 3;
    private static final int DISPATCH_CANCEL_MANEUVER = 1 << 4;
    private static final int DISPATCH_GET_CONFIG = 1 << 5;
    private static final int DISPATCH_SET_TARGET = 1 << 6;

    // Zero-reflection MethodHandle to unwrap Starsector's Ship$ShipAIWrapper.getAI() when dispatching
    // public ShipAIPlugin.setTargetOverride(ShipAPI) across third-party/vanilla wrapper layers (C2-INV-37).
    private static volatile boolean shipAiWrapperHandleAttempted = false;
    private static Class<?> shipAiWrapperClass = null;
    private static MethodHandle unwrapShipAiWrapperHandle = null;

    private final ShipAPI ship;
    private ShipAIPlugin delegate;
    private ShipAIPlugin installedOuterWrapper;
    private ShipAIPlugin knownExternalOuterWrapper;
    private ShipwideAIFlags lastKnownFlags = null;
    private ShipAIConfig lastKnownConfig = null;
    private boolean inAdvance = false;
    private int activeDispatchMask = 0;
    private boolean probingDelegation = false;
    private boolean probeReachedSelf = false;
    private boolean targetOverrideDispatched = false;
    private float preAdvanceGovernedCap = -1f;
    private float lastConnFrameTime = -999f;
    private OmegaOtc.Order lastOmegaOrder;
    private ShipAPI lastOmegaTarget, lastDwellerPrey;
    private boolean orderStateInitialized = false;
    private Object lastObservedOrderTarget = null;
    private com.fs.starfarer.api.combat.CombatAssignmentType lastObservedOrderType = null;
    private boolean lastObservedDirectShipOrder = false;
    float lastMobilityVetoAt = -999f;
    float lastVentVetoAt = -999f;

    static void stampCaptainMobilityVeto(CombatEngineAPI engine, ShipAPI ship) {
        if (engine == null || ship == null) return;
        ShipCaptainAI cap = INSTALLED_CAPTAINS.get(ship);
        if (cap != null) {
            cap.lastMobilityVetoAt = engine.getTotalElapsedTime(false);
        }
    }

    static void stampCaptainVentVeto(CombatEngineAPI engine, ShipAPI ship) {
        if (engine == null || ship == null) return;
        ShipCaptainAI cap = INSTALLED_CAPTAINS.get(ship);
        if (cap != null) {
            cap.lastVentVetoAt = engine.getTotalElapsedTime(false);
        }
    }

    public static boolean hadRecentMobilityVeto(ShipAPI ship, float now, float windowSec) {
        if (ship == null) return false;
        ShipCaptainAI cap = INSTALLED_CAPTAINS.get(ship);
        return cap != null && cap.lastMobilityVetoAt >= 0f && (now - cap.lastMobilityVetoAt) <= windowSec;
    }

    public static boolean hadRecentVentVeto(ShipAPI ship, float now, float windowSec) {
        if (ship == null) return false;
        ShipCaptainAI cap = INSTALLED_CAPTAINS.get(ship);
        return cap != null && cap.lastVentVetoAt >= 0f && (now - cap.lastVentVetoAt) <= windowSec;
    }

    /**
     * Safely refreshes a {@link ShipwideAIFlags} flag with an exact duration and custom payload (Spec 01 C2-INV-34).
     *
     * <p>In vanilla Starsector's {@code ShipwideAIFlags.setFlag(AIFlags, float, Object)}, refreshing a flag that is
     * already present resets {@code elapsed = 0f} and updates {@code custom}, but <b>never updates
     * {@code durationOverride}</b> — freezing the TTL at whichever duration first inserted the flag. Unsetting first
     * forces fresh {@code FlagData} creation with exact {@code durationOverride}, {@code elapsed = 0f}, and
     * {@code custom}.
     */
    public static void setFlagSafe(ShipwideAIFlags flags, AIFlags flag, float duration, Object custom) {
        if (flags == null || flag == null) return;
        if (flags.hasFlag(flag)) {
            flags.unsetFlag(flag);
        }
        flags.setFlag(flag, duration, custom);
    }

    public static void setFlagSafe(ShipwideAIFlags flags, AIFlags flag, float duration) {
        setFlagSafe(flags, flag, duration, null);
    }

    private static boolean hasActiveNegationVeto(DivisionState div) {
        return div != null && div.activeNegationVetoTag != null && !div.activeNegationVetoTag.isEmpty();
    }

    private static ShipAIPlugin unwrapShipAiWrapper(ShipAIPlugin ai) {
        ShipAIPlugin curr = ai;
        for (int depth = 0; depth < 6 && curr != null; depth++) {
            if (shipAiWrapperClass != null && shipAiWrapperClass.isInstance(curr) && unwrapShipAiWrapperHandle != null) {
                try {
                    ShipAIPlugin inner = (ShipAIPlugin) unwrapShipAiWrapperHandle.invoke(curr);
                    if (inner == null || inner == curr) break;
                    curr = inner;
                    continue;
                } catch (Throwable ignored) {
                    break;
                }
            }
            if (!shipAiWrapperHandleAttempted
                    && "com.fs.starfarer.combat.entities.Ship$ShipAIWrapper".equals(curr.getClass().getName())) {
                shipAiWrapperHandleAttempted = true;
                try {
                    Class<?> cls = curr.getClass();
                    MethodHandle h = MethodHandles.lookup().findVirtual(
                            cls,
                            "getAI",
                            MethodType.methodType(ShipAIPlugin.class));
                    shipAiWrapperClass = cls;
                    unwrapShipAiWrapperHandle = h;
                    ShipAIPlugin inner = (ShipAIPlugin) h.invoke(curr);
                    if (inner != null && inner != curr) {
                        curr = inner;
                        continue;
                    }
                } catch (Throwable ignored) {
                }
            }
            break;
        }
        return curr;
    }

    /**
     * Public {@link ShipAIPlugin#setTargetOverride(ShipAPI)} bridge (Spec 01 C2-INV-37 Wave 3.3).
     *
     * <p>Safely dispatches {@code setTargetOverride(focusEnemy)} across {@link ShipCaptainAI}, vanilla
     * {@code BasicShipAI}, Starsector's {@code Ship$ShipAIWrapper}, and third-party {@link ShipAIPlugin}
     * decorators (such as Advanced Gunnery Control's {@code CustomShipAI}) with zero {@code java.lang.reflect}
     * and zero {@code instanceof BasicShipAI} wrapper blindness.
     */
    public static void applyPublicTargetOverride(ShipAPI ship, ShipAPI focusEnemy) {
        if (ship == null) return;
        ShipAIPlugin ai = ship.getShipAI();
        if (ai == null) return;
        ShipCaptainAI cap = INSTALLED_CAPTAINS.get(ship);
        if (cap != null) {
            cap.targetOverrideDispatched = false;
            if (ai == cap || ai == cap.installedOuterWrapper) {
                cap.setTargetOverride(focusEnemy);
                return;
            }
        }
        ShipAIPlugin targetAi = unwrapShipAiWrapper(ai);
        if (targetAi != null) {
            try {
                targetAi.setTargetOverride(focusEnemy);
            } catch (Throwable ignored) {
            }
        }
        // If a third-party outer decorator (e.g. CustomShipAI) forwarded to Starsector's Ship$ShipAIWrapper
        // around ShipCaptainAI (which inherits ShipAIPlugin's default no-op setTargetOverride), dispatch through
        // our installed ShipCaptainAI directly so the underlying ShipAIPlugin receives the override.
        if (cap != null && !cap.targetOverrideDispatched && cap.delegate != null) {
            cap.setTargetOverride(focusEnemy);
        }
    }

    // Constructor availability varies between game builds. Resolve once, never per probe.
    private static ShipAIConfig createProbeConfig() {
        try {
            return (ShipAIConfig) MethodHandles.publicLookup().findConstructor(
                    ShipAIConfig.class, MethodType.methodType(void.class)).invokeExact();
        } catch (Throwable unavailable) {
            try {
                return (ShipAIConfig) MethodHandles.publicLookup().findConstructor(
                        ShipAIConfig.class, MethodType.methodType(void.class, ShipAPI.class))
                        .invokeExact((ShipAPI) null);
            } catch (Throwable requiresShip) {
                // probeReachedSelf is set before returning, even for a null config.
                return null;
            }
        }
    }

    public ShipCaptainAI(ShipAPI ship, ShipAIPlugin delegate) {
        this.ship = ship;
        this.delegate = unwrapDelegate(delegate);
    }

    private static ShipAIPlugin unwrapDelegate(ShipAIPlugin ai) {
        ShipAIPlugin curr = ai;
        while (curr instanceof ShipCaptainAI) {
            curr = ((ShipCaptainAI) curr).delegate;
        }
        return curr;
    }

    public ShipAIPlugin getInnerDelegate() {
        return delegate;
    }

    static ShipCaptainAI getInstalledCaptain(ShipAPI ship) {
        return INSTALLED_CAPTAINS.get(ship);
    }

    /**
     * Detects whether {@code candidate} (such as Starsector's {@code Ship$ShipAIWrapper} around Advanced Gunnery
     * Control's {@code CustomShipAI} or any other third-party {@link ShipAIPlugin} decorator) already delegates
     * down to {@code this} {@link ShipCaptainAI} instance.
     *
     * <p>Without this check, if a third-party mod wraps {@code ship.getShipAI()} mid-battle (creating
     * {@code ExternalAI -> Wrapper(ShipCaptainAI) -> BasicShipAI}), naively assigning {@code delegate = ExternalAI}
     * on the next C2 sync closes a cycle ({@code ShipCaptainAI <-> ExternalAI}) and triggers a
     * {@link StackOverflowError}. Uses a zero-reflection, zero-allocation sentinel probe through
     * {@link ShipAIPlugin#getConfig()} / {@link ShipAIPlugin#getAIFlags()}.
     */
    boolean delegationChainContainsSelf(ShipAIPlugin candidate) {
        if (candidate == null) {
            return false;
        }
        if (candidate == this
                || candidate == installedOuterWrapper
                || (knownExternalOuterWrapper != null && candidate == knownExternalOuterWrapper)) {
            return true;
        }
        boolean prevProbing = probingDelegation;
        boolean prevReached = probeReachedSelf;
        probingDelegation = true;
        probeReachedSelf = false;
        try {
            candidate.getConfig();
            if (!probeReachedSelf) {
                candidate.getAIFlags();
            }
            if (probeReachedSelf) {
                knownExternalOuterWrapper = candidate;
                return true;
            }
            return false;
        } catch (Throwable ignored) {
            return probeReachedSelf;
        } finally {
            probingDelegation = prevProbing;
            probeReachedSelf = prevReached;
        }
    }

    public static void resetForNewBattle() {
        activeEngine = null;
        activePlayerGroup = null;
        activeAlliedGroup = null;
        activeEnemyGroup = null;
        INSTALLED_CAPTAINS.clear();
        TELEGRAPH_APPLIED_MULT.clear();
        ORIG_BACKING_OFF_ALLOWED.clear();
        SURVIVAL_STATE.clear();
        ISOLATED_STATE.clear();
        BEARING_HOLD_STATE.clear();
        clearBearingHoldShipCache();
    }

    /**
     * Updates active battle-group context and ensures all eligible AI-controlled division warships have
     * {@link ShipCaptainAI} installed around their underlying {@link ShipAIPlugin}.
     *
     * <p>Respects mod rule #2: if the player fleet has 0 active divisions, player ships are never wrapped.
     * Never wraps fighters, stations, station modules, hulks, or a manually piloted player flagship.
     */
    public static void syncBattleContextAndInstall(
            CombatEngineAPI engine,
            BattleGroupState playerGroup,
            BattleGroupState alliedGroup,
            BattleGroupState enemyGroup) {
        activeEngine = engine;
        activePlayerGroup = playerGroup;
        activeAlliedGroup = alliedGroup;
        activeEnemyGroup = enemyGroup;
        if (engine == null || BattlefieldFirepowerEvaluator.isSimulationEngine(engine)) {
            return;
        }
        installForBattleGroup(engine, playerGroup);
        installForBattleGroup(engine, alliedGroup);
        installForBattleGroup(engine, enemyGroup);
    }

    private static void installForBattleGroup(CombatEngineAPI engine, BattleGroupState group) {
        if (group == null || group.divisions == null || group.divisions.isEmpty()) {
            return;
        }
        List<DivisionState> divs = group.divisions;
        for (int dIdx = 0, dLen = divs.size(); dIdx < dLen; dIdx++) {
            DivisionState div = divs.get(dIdx);
            if (div == null || div.members == null) continue;
            for (int mIdx = 0, mLen = div.members.size(); mIdx < mLen; mIdx++) {
                ShipAPI s = div.members.get(mIdx);
                ensureWrappedIfEligible(engine, s);
            }
        }
    }

    static void ensureWrappedIfEligible(CombatEngineAPI engine, ShipAPI s) {
        if (s == null || !s.isAlive() || s.isHulk() || s.isFighter() || s.isStation() || s.isStationModule()) {
            return;
        }
        if (OtcAI.isPlayerManuallyPiloting(engine, s)) {
            return;
        }
        ShipAIPlugin currentAi = s.getShipAI();
        if (currentAi == null || currentAi instanceof ShipCaptainAI) {
            return;
        }
        ShipCaptainAI existing = INSTALLED_CAPTAINS.get(s);
        if (existing != null) {
            if (currentAi == existing.installedOuterWrapper || currentAi == existing.delegate) {
                if (currentAi == existing.delegate) {
                    // Restore existing wrapper without allocating a new ShipCaptainAI or Ship$ShipAIWrapper
                    s.setShipAI(existing.installedOuterWrapper != null ? existing.installedOuterWrapper : existing);
                    existing.installedOuterWrapper = s.getShipAI();
                }
                return;
            }
            // Third-party decorator (e.g. Advanced Gunnery Control's CustomShipAI) wrapped our ShipCaptainAI:
            // we are already inside currentAi's live delegation chain — keep both wrappers intact with zero cycle!
            if (existing.delegationChainContainsSelf(currentAi)) {
                return;
            }
            // Genuine root AI replacement (e.g. autopilot toggled back on with a fresh BasicShipAI): reuse instance
            existing.knownExternalOuterWrapper = null;
            existing.delegate = unwrapDelegate(currentAi);
            s.setShipAI(existing.installedOuterWrapper != null ? existing.installedOuterWrapper : existing);
            existing.installedOuterWrapper = s.getShipAI();
            return;
        }
        ShipCaptainAI captain = new ShipCaptainAI(s, currentAi);
        s.setShipAI(captain);
        captain.installedOuterWrapper = s.getShipAI();
        INSTALLED_CAPTAINS.put(s, captain);
    }

    // =========================================================================
    // ShipAIPlugin DELEGATION & SAME-FRAME CAPTAIN'S CONN
    // =========================================================================

    @Override
    public void advance(float dt) {
        if (ship == null || ship.isHulk() || !ship.isAlive() || delegate == null) {
            return;
        }
        if (inAdvance) {
            // Hard re-entrancy guard: never recurse if an external wrapper re-invokes this ShipCaptainAI mid-step
            return;
        }
        CombatEngineAPI engine = activeEngine;
        if (engine != null && OtcAI.isPlayerManuallyPiloting(engine, ship)) {
            clearEngineTelegraphStats(ship);
            clearSurvivalBreakOff(ship);
            clearIsolatedCaptainRescue(ship, resolveShipDivision(ship));
            clearBearingHold(ship);
            ship.setShipAI(null);
            return;
        }

        inAdvance = true;
        try {
            DivisionState div = resolveShipDivision(ship);
            BattleGroupState enemyGroup = resolveOpposingBattleGroup(ship);

            // 1. Pre-AI Captaincy Posture, Combat Bearing & Engine Order Telegraph (before BasicShipAI runs)
            preAdvanceGovernedCap = -1f;
            boolean hasDirectShipOrder = div != null
                    && ship.getId() != null
                    && div.directOrderShipIds != null
                    && div.directOrderShipIds.contains(ship.getId());
            cancelDelegateManeuverOnOrderTransition(engine, hasDirectShipOrder);
            BattleGroupState group = div != null ? resolveFriendlyBattleGroup(ship) : null;
            boolean mayDirect = engine != null && dt > 0f && !hasDirectShipOrder && div != null;
            OmegaOtc.Order omega = mayDirect ? OmegaOtc.resolve(engine, group, div, ship) : null;
            ShipAPI prey = mayDirect && omega == null ? SpecialOtc.prey(engine, group, div, ship) : null;
            ShipwideAIFlags specialFlags = null;
            if (prey != null || omega != null || lastOmegaOrder != null || lastDwellerPrey != null) {
                specialFlags = delegate.getAIFlags();
                if (specialFlags == null) specialFlags = ship.getAIFlags();
                SpecialOtc.press(specialFlags, prey != null || omega != null && omega.pressing);
            }
            if (lastDwellerPrey != null && prey == null && specialFlags != null
                    && specialFlags.getCustom(AIFlags.MANEUVER_TARGET) == lastDwellerPrey)
                specialFlags.unsetFlag(AIFlags.MANEUVER_TARGET);
            lastDwellerPrey = prey;
            if (lastOmegaOrder != null && omega == null) {
                ShipwideAIFlags flags = specialFlags;
                if (flags != null && flags.getCustom(AIFlags.MOVEMENT_DEST) == lastOmegaOrder.goal) {
                    flags.unsetFlag(AIFlags.MOVEMENT_DEST);
                    if (flags.getCustom(AIFlags.MANEUVER_TARGET) == lastOmegaTarget) flags.unsetFlag(AIFlags.MANEUVER_TARGET);
                }
            }
            lastOmegaOrder = omega;
            lastOmegaTarget = omega == null ? null : omega.target;
            if (omega != null) {
                clearEngineTelegraphStats(ship);
                clearBearingHold(ship);
                OmegaOtc.prepare(ship, delegate.getAIFlags(), omega);
            } else if (prey != null) {
                clearEngineTelegraphStats(ship);
                clearBearingHold(ship);
                ship.setShipTarget(prey);
                if (specialFlags != null) specialFlags.setFlag(AIFlags.MANEUVER_TARGET, .25f, prey);
                DivisionCombatLog.contactReport(engine, group, ship, engine.getTotalElapsedTime(false),
                        "Wounded Dweller pressing the attack.");
            } else if (div != null) {
                preAdvanceGovernedCap = applyEngineTelegraphToShip(engine, ship, div);
                applyPreAdvanceCaptainConfig(ship, delegate.getConfig(), div, hasDirectShipOrder);
                if (!hasDirectShipOrder) {
                    if (isShipIsolatedUnderCaptainRescue(ship)) {
                        clearBearingHold(ship);
                        enforceIsolatedCaptainFlags(ship, delegate.getAIFlags());
                    } else {
                        applyCombatBearingDiscipline(engine, ship, div, delegate.getAIFlags());
                        // C2-INV-37 Wave 3.2: Suppress offensive push flags under an active OTC negation veto
                        // without ever suppressing SurvivalBreakOff, BearingHold, or defensive shields/venting.
                        applyNegationVetoCaptainFlags(engine, ship, div, delegate.getAIFlags());
                        // C2-INV-16: re-assert a latched survival break-off over any division/system flags set this frame
                        enforceLatchedSurvivalBreakOff(ship, delegate.getAIFlags());
                        if (!isSurvivalBreakOffActive(ship)) {
                            enforceLatchedBearingHold(ship, delegate.getAIFlags());
                        }
                    }
                } else {
                    clearSurvivalBreakOff(ship);
                    clearIsolatedCaptainRescue(ship, div);
                    clearBearingHold(ship);
                    if (delegate.getAIFlags() != null) {
                        delegate.getAIFlags().unsetFlag(AIFlags.FACING_OVERRIDE_FOR_MOVE_AND_ESCORT_MANEUVERS);
                    }
                }
            } else {
                clearEngineTelegraphStats(ship);
            }

            // 2. Delegate to underlying ShipAIPlugin (BasicShipAI or third-party AI such as AI Tweaks).
            // Temporarily expose `delegate` on `ship.getShipAI()` so BasicShipAI's `this.ship.getAI() == this`
            // invariant and vanilla maneuvers (`ooOo` `instanceof BasicShipAI`) execute with 100% fidelity,
            // then restore `installedOuterWrapper` (`Ship$ShipAIWrapper implements AI`, zero allocation!).
            ship.setShipAI(delegate);
            try {
                delegate.advance(dt);
            } finally {
                ShipAIPlugin afterAi = ship.getShipAI();
                if (afterAi == delegate) {
                    ship.setShipAI(installedOuterWrapper != null ? installedOuterWrapper : this);
                    if (installedOuterWrapper == null) {
                        installedOuterWrapper = ship.getShipAI();
                    }
                } else if (afterAi != null && afterAi != installedOuterWrapper && !(afterAi instanceof ShipCaptainAI)) {
                    if (!delegationChainContainsSelf(afterAi)) {
                        this.delegate = unwrapDelegate(afterAi);
                        ship.setShipAI(installedOuterWrapper != null ? installedOuterWrapper : this);
                        this.installedOuterWrapper = ship.getShipAI();
                    }
                }
            }

            // 3. Post-AI Captain's Conn (runs immediately BEFORE Ship.advance drains ship.commands!)
            if (engine != null && div != null && dt > 0f) {
                float now = engine.getTotalElapsedTime(false);
                this.lastConnFrameTime = now;
                if (omega != null) OmegaOtc.steer(ship, omega);
                else if (prey == null) applyCaptainConnPostAdvance(engine, ship, div, enemyGroup);
            }
        } finally {
            inAdvance = false;
        }
    }

    private void restoreOuterIfClobberedByInnerDelegate(ShipAIPlugin beforeAi) {
        if (inAdvance || beforeAi == null || ship == null || beforeAi != installedOuterWrapper) {
            return;
        }
        ShipAIPlugin afterAi = ship.getShipAI();
        if (afterAi != null && afterAi != beforeAi && !(afterAi instanceof ShipCaptainAI)) {
            if (!delegationChainContainsSelf(afterAi)) {
                this.delegate = unwrapDelegate(afterAi);
                ship.setShipAI(installedOuterWrapper);
                this.installedOuterWrapper = ship.getShipAI();
            }
        }
    }

    @Override
    public void setDoNotFireDelay(float amount) {
        if (probingDelegation || (activeDispatchMask & DISPATCH_DO_NOT_FIRE) != 0 || delegate == null || delegate == this) {
            return;
        }
        ShipAIPlugin beforeAi = (!inAdvance && ship != null) ? ship.getShipAI() : null;
        activeDispatchMask |= DISPATCH_DO_NOT_FIRE;
        try {
            delegate.setDoNotFireDelay(amount);
        } finally {
            activeDispatchMask &= ~DISPATCH_DO_NOT_FIRE;
            restoreOuterIfClobberedByInnerDelegate(beforeAi);
        }
    }

    @Override
    public void forceCircumstanceEvaluation() {
        if (probingDelegation || (activeDispatchMask & DISPATCH_FORCE_EVAL) != 0 || delegate == null || delegate == this) {
            return;
        }
        ShipAIPlugin beforeAi = (!inAdvance && ship != null) ? ship.getShipAI() : null;
        activeDispatchMask |= DISPATCH_FORCE_EVAL;
        try {
            delegate.forceCircumstanceEvaluation();
        } finally {
            activeDispatchMask &= ~DISPATCH_FORCE_EVAL;
            restoreOuterIfClobberedByInnerDelegate(beforeAi);
        }
    }

    @Override
    public boolean needsRefit() {
        if (probingDelegation || (activeDispatchMask & DISPATCH_NEEDS_REFIT) != 0 || delegate == null || delegate == this) {
            return false;
        }
        ShipAIPlugin beforeAi = (!inAdvance && ship != null) ? ship.getShipAI() : null;
        activeDispatchMask |= DISPATCH_NEEDS_REFIT;
        try {
            return delegate.needsRefit();
        } finally {
            activeDispatchMask &= ~DISPATCH_NEEDS_REFIT;
            restoreOuterIfClobberedByInnerDelegate(beforeAi);
        }
    }

    @Override
    public ShipwideAIFlags getAIFlags() {
        // CRITICAL: Never call `ship.getAIFlags()` inside `ShipCaptainAI.getAIFlags()`!
        // In vanilla Starsector, `Ship.getAIFlags()` delegates directly back into `ship.getShipAI().getAIFlags()`
        // (`OO0O.super.super`), which immediately re-enters `ShipCaptainAI.getAIFlags()` in a StackOverflowError!
        if (probingDelegation) {
            probeReachedSelf = true;
            return PROBE_SENTINEL_FLAGS;
        }
        if ((activeDispatchMask & DISPATCH_GET_AI_FLAGS) != 0 || delegate == null || delegate == this) {
            return lastKnownFlags != null ? lastKnownFlags : PROBE_SENTINEL_FLAGS;
        }
        activeDispatchMask |= DISPATCH_GET_AI_FLAGS;
        try {
            ShipwideAIFlags resolved = delegate.getAIFlags();
            if (resolved != null && resolved != PROBE_SENTINEL_FLAGS) {
                lastKnownFlags = resolved;
            }
            return resolved != null ? resolved : (lastKnownFlags != null ? lastKnownFlags : PROBE_SENTINEL_FLAGS);
        } finally {
            activeDispatchMask &= ~DISPATCH_GET_AI_FLAGS;
        }
    }

    @Override
    public void cancelCurrentManeuver() {
        if (probingDelegation || (activeDispatchMask & DISPATCH_CANCEL_MANEUVER) != 0 || delegate == null || delegate == this) {
            return;
        }
        ShipAIPlugin beforeAi = (!inAdvance && ship != null) ? ship.getShipAI() : null;
        activeDispatchMask |= DISPATCH_CANCEL_MANEUVER;
        try {
            delegate.cancelCurrentManeuver();
        } finally {
            activeDispatchMask &= ~DISPATCH_CANCEL_MANEUVER;
            restoreOuterIfClobberedByInnerDelegate(beforeAi);
        }
    }

    @Override
    public ShipAIConfig getConfig() {
        if (probingDelegation) {
            probeReachedSelf = true;
            return PROBE_SENTINEL_CONFIG;
        }
        if ((activeDispatchMask & DISPATCH_GET_CONFIG) != 0 || delegate == null || delegate == this) {
            return lastKnownConfig;
        }
        activeDispatchMask |= DISPATCH_GET_CONFIG;
        try {
            ShipAIConfig cfg = delegate.getConfig();
            if (cfg != null && cfg != PROBE_SENTINEL_CONFIG) {
                lastKnownConfig = cfg;
            }
            return cfg;
        } finally {
            activeDispatchMask &= ~DISPATCH_GET_CONFIG;
        }
    }

    @Override
    public void setTargetOverride(ShipAPI target) {
        if (probingDelegation || (activeDispatchMask & DISPATCH_SET_TARGET) != 0 || delegate == null || delegate == this) {
            return;
        }
        targetOverrideDispatched = true;
        ShipAIPlugin beforeAi = (!inAdvance && ship != null) ? ship.getShipAI() : null;
        activeDispatchMask |= DISPATCH_SET_TARGET;
        try {
            ShipAIPlugin inner = unwrapShipAiWrapper(delegate);
            if (inner != null && inner != this) {
                inner.setTargetOverride(target);
            }
        } catch (Throwable ignored) {
        } finally {
            activeDispatchMask &= ~DISPATCH_SET_TARGET;
            restoreOuterIfClobberedByInnerDelegate(beforeAi);
        }
    }

    // =========================================================================
    // CAPTAIN'S CONN DISCIPLINES (Live Wrapper + Direct Unit-Test Entry Point)
    // =========================================================================

    static boolean didCaptainConnRunThisFrame(ShipAPI ship, float now) {
        if (ship == null || now <= 0f) return false;
        ShipCaptainAI cap = INSTALLED_CAPTAINS.get(ship);
        return cap != null && cap.lastConnFrameTime > 0f && Math.abs(cap.lastConnFrameTime - now) < 1e-4f;
    }

    /**
     * Compensates for vanilla {@code CombatTaskManager.cancelManeuver(o0)} checking
     * {@code ship.getAI() instanceof BasicShipAI} (which returns {@code false} when wrapped by {@link ShipCaptainAI}),
     * explicitly breaking stale {@code BasicShipAI} maneuvers whenever a Warroom assignment or direct-order state changes.
     */
    private void cancelDelegateManeuverOnOrderTransition(CombatEngineAPI engine, boolean hasDirectShipOrder) {
        if (engine == null || ship == null || delegate == null) {
            return;
        }
        com.fs.starfarer.api.combat.CombatAssignmentType curType = null;
        Object curTarget = null;
        com.fs.starfarer.api.combat.CombatFleetManagerAPI fm = engine.getFleetManager(ship.getOriginalOwner());
        if (fm != null) {
            com.fs.starfarer.api.combat.CombatTaskManagerAPI tm = fm.getTaskManager(ship.isAlly());
            if (tm != null) {
                com.fs.starfarer.api.combat.CombatFleetManagerAPI.AssignmentInfo info = tm.getAssignmentFor(ship);
                if (info != null) {
                    curType = info.getType();
                    curTarget = info.getTarget();
                }
            }
        }
        if (orderStateInitialized
                && (curType != lastObservedOrderType
                || curTarget != lastObservedOrderTarget
                || hasDirectShipOrder != lastObservedDirectShipOrder)) {
            delegate.cancelCurrentManeuver();
            delegate.forceCircumstanceEvaluation();
        }
        orderStateInitialized = true;
        lastObservedOrderType = curType;
        lastObservedOrderTarget = curTarget;
        lastObservedDirectShipOrder = hasDirectShipOrder;
    }

    private static void applyPreAdvanceCaptainConfig(
            ShipAPI ship,
            ShipAIConfig cfg,
            DivisionState div,
            boolean hasDirectShipOrder) {
        if (cfg == null || div == null) {
            return;
        }
        Boolean origBackOff = ORIG_BACKING_OFF_ALLOWED.get(cfg);
        if (origBackOff == null) {
            origBackOff = Boolean.valueOf(cfg.backingOffWhileNotVentingAllowed);
            ORIG_BACKING_OFF_ALLOWED.put(cfg, origBackOff);
        }
        if (hasDirectShipOrder) {
            cfg.burnDriveIgnoreEnemies = false;
            cfg.backingOffWhileNotVentingAllowed = origBackOff.booleanValue();
            return;
        }
        boolean negationVeto = hasActiveNegationVeto(div);
        boolean allOutCharge = (!negationVeto && div.currentIntent == DivisionIntentType.PRESS_HOME)
                || div.currentIntent == DivisionIntentType.RUN_THE_GAUNTLET;
        // Prevent vanilla BurnDriveAI from blindly burning into enemy gunlines unless ordered to charge/breakout
        cfg.burnDriveIgnoreEnemies = allOutCharge;
        if (negationVeto || (!allOutCharge && (CombatPhysicsProfile.getWeaponRangeScale(activeEngine) > 1.30f
                || CombatPhysicsProfile.hasExtremeInertia(ship)))) {
            cfg.backingOffWhileNotVentingAllowed = true;
        } else {
            cfg.backingOffWhileNotVentingAllowed = origBackOff.booleanValue();
        }
    }

    /**
     * Executes all post-{@code BasicShipAI} Ship Captain disciplines on {@code ship}.
     * Package-private so headless tests can invoke and verify exact command vetoes and braking directly.
     */
    public static void applyCaptainConnPostAdvance(
            CombatEngineAPI engine,
            ShipAPI ship,
            DivisionState div,
            BattleGroupState enemyGroup) {
        if (engine == null || ship == null || !ship.isAlive() || ship.isHulk() || div == null) {
            return;
        }
        if (ship.getTravelDrive() != null && ship.getTravelDrive().isActive()) {
            return;
        }
        ShipwideAIFlags flags = ship.getAIFlags();
        ShipSkillProfile skillProf = ShipSystemCoordinator.getSkillProfile(ship);
        DivisionRammingMode ramMode = (div.rammingMode != null) ? div.rammingMode : DivisionRammingMode.OFF;

        // 0. Naval Engine Order Telegraph (Better Combat default ON; Vanilla default OFF unless opted-in;
        //    ships executing explicit player Warroom orders run uncapped FLANK with 100% helm autonomy!)
        boolean hasDirectShipOrder = ship.getId() != null
                && div.directOrderShipIds != null
                && div.directOrderShipIds.contains(ship.getId());
        ShipCaptainAI installed = INSTALLED_CAPTAINS.get(ship);
        boolean ranPreAdvanceThisStep = installed != null && installed.inAdvance;
        if (hasDirectShipOrder) {
            clearEngineTelegraphStats(ship);
            clearSurvivalBreakOff(ship);
            clearIsolatedCaptainRescue(ship, div);
            clearBearingHold(ship);
            if (flags != null) {
                flags.unsetFlag(AIFlags.FACING_OVERRIDE_FOR_MOVE_AND_ESCORT_MANEUVERS);
            }
            boolean doNotUseFluxDirect = flags != null && flags.hasFlag(AIFlags.DO_NOT_USE_FLUX);
            CombatPhysicsProfile.applyAutofireBoundsAndBeamAssist(engine, ship, doNotUseFluxDirect);
            return;
        }

        // Spec 01 C2-INV-27: Isolated / Cut-Off Ship Autonomous Captain Rescue Authority.
        // While isolated behind enemy lines, the ship captain holds exclusive conn at FLANK speed to escape into
        // friendly sanctuary waters and transit around the rear area until reattaching to the parent division.
        BattleGroupState myGroupCtx = resolveFriendlyBattleGroup(ship);
        boolean isolatedUnderCaptainConn = evaluateAndApplyIsolatedCaptainRescue(
                engine, ship, div, myGroupCtx, enemyGroup, flags);
        if (isolatedUnderCaptainConn) {
            clearBearingHold(ship);
            clearEngineTelegraphStats(ship);
            applyIsolatedCaptainEscapeHelm(engine, ship, div, myGroupCtx, flags, skillProf);
            applySurvivalAndVentDiscipline(engine, ship, div, enemyGroup, flags, skillProf, ramMode);
            if (CombatPhysicsProfile.evaluateInboundMissileSalvo(engine, ship, 2.75f, SALVO_SCRATCH)) {
                applyIncomingOrdnanceDefense(engine, ship, div, flags, skillProf, ramMode);
            }
            boolean doNotUseFluxIso = flags != null && flags.hasFlag(AIFlags.DO_NOT_USE_FLUX);
            CombatPhysicsProfile.applyAutofireBoundsAndBeamAssist(engine, ship, doNotUseFluxIso);
            return;
        }

        if (div.speedGovernorEnabled) {
            float governedSpeedCap = (ranPreAdvanceThisStep && installed.preAdvanceGovernedCap > 0f)
                    ? installed.preAdvanceGovernedCap
                    : applyEngineTelegraphToShip(engine, ship, div);
            applyEngineTelegraphPostAdvanceTrim(ship, div, governedSpeedCap, skillProf, ramMode);
        } else if (!ranPreAdvanceThisStep) {
            clearEngineTelegraphStats(ship);
        }

        // 0.5. Combat Bearing & Anti-Stern-Turn Discipline (when invoked standalone in unit tests outside advance())
        if (!ranPreAdvanceThisStep) {
            applyCombatBearingDiscipline(engine, ship, div, flags);
        }

        // 1. Objective Capture, Waypoint Newtonian Braking & Pre-Contact Formation Strafe-and-Bearing Discipline
        // C2-INV-52: a strafe blocked by station dressing cannot be restored later
        // in this frame. Leave both lateral axes available for the captain and native AI.
        boolean incoming = CombatPhysicsProfile.evaluateInboundMissileSalvo(engine, ship, 2.75f, SALVO_SCRATCH);
        boolean yieldToDodge = incoming && (ship.isDestroyer() || ship.isFrigate())
                && SALVO_SCRATCH[0] >= 650f && SALVO_SCRATCH[1] <= 1.65f;
        boolean allowStationAssist = false;
        boolean handledByObjectiveHelm = tryApplyObjectiveCaptureConn(engine, ship, div, flags);
        if (!handledByObjectiveHelm) {
            arrestWrongWayRejoin(engine, ship, div, myGroupCtx, flags);
            boolean braking = OpeningDiscipline.trim(engine, div, ship, myGroupCtx)
                    || (incoming && canEvadeSalvo(ship, div, skillProf, ramMode) && closingIntoSalvo(ship));
            boolean handledByFormationStrafe = applyFormationStrafeAndBearingConn(
                    engine, ship, div, flags, yieldToDodge, braking);
            if (!handledByFormationStrafe) {
                allowStationAssist = !incoming && !braking && ramMode == DivisionRammingMode.OFF;
                applyStationSlotNewtonianBraking(engine, ship, div, flags, skillProf, ramMode);
            }
        }

        // 2. Mobility System Overshoot Veto & Post-Burn Overspeed Damping
        applyMobilitySystemDiscipline(engine, ship, div, enemyGroup, flags, skillProf, ramMode, handledByObjectiveHelm);

        // 3. OTC Negation Veto Flag Hygiene, TSFC Pocket-Entry Veto, Survival Horizon Break-Off,
        //    Bearing Exchange Hold & Range-Scaled Anti-Suicide Vent Veto (self-preservation always wins!)
        applyNegationVetoCaptainFlags(engine, ship, div, flags);
        applyPocketAndPursuitCaptainVeto(engine, ship, div, flags, skillProf, ramMode);
        applySurvivalHorizonBreakOff(engine, ship, div, flags, skillProf, ramMode);
        applyBearingExchangeDiscipline(engine, ship, div, flags, skillProf, ramMode);
        applySurvivalAndVentDiscipline(engine, ship, div, enemyGroup, flags, skillProf, ramMode);

        // 4. Active Incoming-Salvo Defense (4x-Speed Torpedo Vent Lockout, Closing-Speed Brake & Bulwark Reflex)
        if (incoming) applyIncomingOrdnanceDefense(engine, ship, div, flags, skillProf, ramMode);

        if (!handledByObjectiveHelm && !incoming) assistBroadsideContact(engine, ship, div, myGroupCtx, flags);
        if (allowStationAssist) assistCombatStation(engine, ship, div, myGroupCtx, flags);

        // 5. 60 Hz Per-Weapon Autofire Inflated-Sphere Rescue & Beam Flux Discipline
        // During controlled HAUL_OUT_TO_VENT in formation, keep low-flux (< 50%) wingmen returning covering fire!
        boolean doNotUseFlux = (flags != null && flags.hasFlag(AIFlags.DO_NOT_USE_FLUX))
                || (div.currentIntent == DivisionIntentType.HAUL_OUT_TO_VENT && ship.getFluxLevel() >= 0.50f);
        CombatPhysicsProfile.applyAutofireBoundsAndBeamAssist(engine, ship, doNotUseFlux);
    }

    // =========================================================================
    // C2-INV-57. Use the existing sidetrack slot, not a new CAMP_LOCATION maneuver.
    // Assist one axis only. Never suppress a conflicting native command, including braking.
    private static void assistCombatStation(CombatEngineAPI engine, ShipAPI ship, DivisionState div,
            BattleGroupState group, ShipwideAIFlags flags) {
        ShipAPI target = div.designatedFocusShip;
        if (target == null || flags == null || group == null || div.members.size() < 2
                || (div.currentIntent != DivisionIntentType.FORM_LINE_AND_FIX && div.currentIntent != DivisionIntentType.CLOSE_AND_ENGAGE)
                || !(flags.getCustom(AIFlags.MOVEMENT_DEST_WHILE_SIDETRACKED) instanceof Vector2f slot)
                || flags.getCustom(AIFlags.MANEUVER_TARGET) != target || div.hasRearBlinkOrFlankInfiltration
                || ship.isFighter() || ship.isFrigate() || ship.isPhased() || ship.isRetreating()
                || ship.getHullLevel() < 0.65f || DivisionState.isShipUnable(ship) || isIsolatedCaptainRescueActive(ship)
                || (ship.getSystem() != null && (ship.getSystem().isActive() || ship.getSystem().isChargeup()))
                || target.getOwner() != 1 - div.side || target.isFighter() || DivisionState.isShipUnable(target)) return;
        Vector2f p = ship.getLocation(), v = ship.getVelocity(), q = target.getLocation();
        if (p == null || v == null || q == null) return;
        float fx = CombatPhysicsProfile.fastCosDeg(ship.getFacing()), fy = CombatPhysicsProfile.fastSinDeg(ship.getFacing());
        float dx = slot.x - p.x, dy = slot.y - p.y;
        float port = dy*fx - dx*fy, aft = -dx*fx - dy*fy;
        boolean reverse = aft > Math.abs(port);
        float error = reverse ? aft : Math.abs(port);
        float slack = Math.max(45f, div.stationSpacing * 0.16f);
        if (error <= slack) return;
        float ux = reverse ? -fx : (port > 0f ? -fy : fy);
        float uy = reverse ? -fy : (port > 0f ? fx : -fx);
        float speed = v.x*ux + v.y*uy;
        float cap = ship.getMaxSpeedWithoutBoost() * (reverse ? 0.25f : 0.35f);
        if (speed >= cap || speed < -0.5f*cap || speed*speed >= Math.max(1f, ship.getDeceleration())*(error-slack)) return;
        // A broadside hull's strafe may actually be a charge at the focus.
        float tx = q.x-p.x, ty = q.y-p.y;
        if (tx*ux + ty*uy > 0.12f * (float)Math.sqrt(tx*tx+ty*ty)) return;
        float now = engine.getTotalElapsedTime(false);
        if (!DivisionShipFlagDispatcher.canDressGunLine(engine, ship, flags, target, div, group, now)
                || !CombatPhysicsProfile.evaluateLiveDirectFireThreat(engine, ship, target, CAPTAIN_THREAT_SCRATCH)) return;
        float step = Math.min(error, Math.max(75f, cap*2f));
        float sx = ux*step, sy = uy*step;
        if (!clearStationPath(engine, ship, div, sx, sy)
                || !DivisionShipFlagDispatcher.hasGunLane(ship, target, engine.getShips(), sx, sy)) return;
        ShipCommand cmd = reverse ? ShipCommand.ACCELERATE_BACKWARDS
                : (port > 0f ? ShipCommand.STRAFE_LEFT : ShipCommand.STRAFE_RIGHT);
        ship.giveCommand(cmd, null, 0);
        int index = div.activeEngagementZoneIndex;
        if (index >= 0 && index < group.activeEngagementZoneCount) {
            div.stationAssistAt = now;
            div.stationAssistZoneId = group.engagementZones[index].persistentId;
            div.stationAssistOrderVersion = div.otcOrder.version;
            div.stationAssistIntent = div.currentIntent;
            div.stationAssistContact = target;
        }
    }

    // Sweep the short correction against moving traffic and wrecks, not just the endpoint.
    private static boolean clearStationPath(CombatEngineAPI engine, ShipAPI ship, DivisionState div, float sx, float sy) {
        Vector2f p = ship.getLocation(), v = ship.getVelocity();
        float radius = CombatPhysicsProfile.resolvePhysicalShieldOrHullRadius(ship);
        if (Math.abs(p.x+sx) + radius > engine.getMapWidth()*0.5f
                || Math.abs(p.y+sy) + radius > engine.getMapHeight()*0.5f) return false;
        boolean supported = false;
        for (int i = 0; i < div.members.size(); i++) {
            ShipAPI other = div.members.get(i);
            if (other != ship && !DivisionState.isShipUnable(other) && !other.isPhased()
                    && !div.detachedStragglerIds.contains(other.getId())) { supported = true; break; }
        }
        if (!supported) return false;
        int n = CombatPhysicsProfile.snapshotActiveWarships(engine);
        for (int i = 0; i < n; i++) {
            ShipAPI other = CombatPhysicsProfile.getSnapshotWarship(i);
            if (other == ship || other.isPhased() || other.isExpired()) continue;
            if (other.getOwner() != div.side && !other.isHulk() && !OtcAI.isShipVisibleToSide(engine, div.side, other)) continue;
            Vector2f b = other.getLocation(), w = other.getVelocity();
            float dx = b.x-p.x, dy = b.y-p.y;
            float rx = sx + v.x - (w == null ? 0f : w.x), ry = sy + v.y - (w == null ? 0f : w.y);
            float u = Math.min(1f, Math.max(0f, (dx*rx + dy*ry)/Math.max(1f, rx*rx + ry*ry)));
            dx -= u*rx; dy -= u*ry;
            float gap = radius + CombatPhysicsProfile.resolvePhysicalShieldOrHullRadius(other) + 25f;
            if (dx*dx + dy*dy < gap*gap) return false;
        }
        return true;
    }

    // C2-INV-51: once a line releases CAMP_LOCATION, a move-facing flag alone no longer
    // presents a broadside. Assist rotation only, and release as soon as the battery bears.
    private static void assistBroadsideContact(CombatEngineAPI engine, ShipAPI ship, DivisionState div,
                                               BattleGroupState group, ShipwideAIFlags flags) {
        ShipAPI target = div.designatedFocusShip;
        if (target == null || flags == null || group == null || group.isPassiveOpposingView
                || (div.currentIntent != DivisionIntentType.FORM_LINE_AND_FIX && div.currentIntent != DivisionIntentType.CLOSE_AND_ENGAGE)
                || div.archetype == null || div.archetype.isCarrierArchetype() || div.archetype.isMissileArchetype()
                || div.archetype == DivisionModel.DivisionArchetype.SERVICE_GROUP || ship.isFighter() || ship.isPhased()
                || div.hasActiveLinearSkillBurn || div.hasRouteWaypoint || div.hasRearBlinkOrFlankInfiltration
                || div.setpieceStage > 0 || div.synchronizedSkillManeuverActive || div.isUnderAnyPlayerCommandOrder()
                || !div.directOrderShipIds.isEmpty() || div.lastIntentSource.isPlayerDirectOrder()
                || div.detachedStragglerIds.contains(ship.getId()) || div.activeNegationVetoTag != null
                || div.shipRankStateByShipId.get(ship.getId()) == DivisionModel.ShipRankState.RELIEF_SAFE
                || flags.hasFlag(AIFlags.BACK_OFF) || flags.hasFlag(AIFlags.RUN_QUICKLY)
                || flags.hasFlag(AIFlags.MOVEMENT_DEST) || flags.hasFlag(AIFlags.PURSUING)
                || flags.getCustom(AIFlags.MANEUVER_TARGET) != target || ship.getFluxLevel() >= 0.60f
                || ship.getShield() == null || ship.getShield().getType() != ShieldAPI.ShieldType.OMNI
                || ship.getFluxTracker() == null || ship.getFluxTracker().isOverloadedOrVenting()
                || isBearingHoldActive(ship) || isSurvivalBreakOffActive(ship) || isIsolatedCaptainRescueActive(ship)
                || DivisionState.isShipUnable(ship) || target.getOwner() != 1 - div.side || target.isFighter()
                || !target.isAlive() || target.isHulk() || target.isPhased() || target.getLocation() == null) return;
        float dx = target.getLocation().x - ship.getLocation().x, dy = target.getLocation().y - ship.getLocation().y;
        float rel = shortestAngleDiffDeg(ship.getFacing(), CombatPhysicsProfile.fastAtan2Deg(dy, dx));
        float best = CombatPhysicsProfile.computeShipOptimalTargetRelBearingDeg(ship, rel, ship.getFluxLevel());
        if (Math.abs(best) < 45f || Math.abs(rel) > 115f || Math.abs(best - rel) > 110f
                || OtcAI.isPlayerManuallyPiloting(engine, ship) || OtcAI.isPursuitBattle(engine, group)
                || OtcAI.isFullAssaultActive(engine, group) || SpecialOtc.transcendent(group) || SpecialOtc.dweller(group)
                || !OtcAI.isShipVisibleToSide(engine, div.side, target)
                || !CombatPhysicsProfile.evaluateLiveDirectFireThreat(engine, ship, target, CAPTAIN_THREAT_SCRATCH)) return;
        float dist = (float) Math.sqrt(dx*dx + dy*dy);
        if (dist < 2f * CombatPhysicsProfile.resolvePhysicalShieldOrHullRadius(ship)) return;
        float turn = rel - best;
        float omega = ship.getAngularVelocity();
        if (Math.abs(turn) < 7f || (turn * omega > 0f && Math.abs(turn) <= 5f
                + omega * omega / (2f * Math.max(10f, ship.getTurnDeceleration())))) return;
        var weapons = ship.getAllWeapons();
        if (weapons == null) return;
        boolean gain = false;
        for (int i = 0; i < weapons.size(); i++) {
            WeaponAPI w = weapons.get(i);
            if (!BattlefieldFirepowerEvaluator.isUsableCombatWeapon(w) || w.isDisabled() || w.isPermanentlyDisabled()
                    || (w.usesAmmo() && w.getAmmo() <= 0) || dist > w.getRange() + target.getCollisionRadius()) continue;
            float halfArc = w.getArc() * 0.5f;
            boolean wouldBear = Math.abs(shortestAngleDiffDeg(w.getArcFacing(), best)) <= halfArc;
            if (w.getType() == WeaponAPI.WeaponType.MISSILE) {
                // Let the ship AI line up a loaded bow salvo before turning away.
                if (!wouldBear && w.hasAIHint(WeaponAPI.AIHints.STRIKE) && (w.isFiring() || w.getCooldownRemaining() <= 0f)
                        && Math.abs(shortestAngleDiffDeg(w.getArcFacing(), rel)) <= halfArc
                        + CombatPhysicsProfile.fastAtan2Deg(target.getCollisionRadius(), dist)) return;
            } else if (wouldBear && Math.abs(shortestAngleDiffDeg(w.getArcFacing(), rel)) > halfArc
                    && BattlefieldFirepowerEvaluator.classifyWeaponFire(w) == BattlefieldFirepowerEvaluator.FireClassification.GENERAL) {
                gain = true;
            }
        }
        if (!gain) return;
        ship.blockCommandForOneFrame(turn > 0f ? ShipCommand.TURN_RIGHT : ShipCommand.TURN_LEFT);
        ship.giveCommand(turn > 0f ? ShipCommand.TURN_LEFT : ShipCommand.TURN_RIGHT, null, 0);
    }

    // 0. NAVAL ENGINE ORDER TELEGRAPH (1/3, 1/2, FULL, FLANK) & 3-AXIS TRIM
    // =========================================================================

    public static void clearEngineTelegraphStats(ShipAPI ship) {
        if (ship == null) return;
        float[] slot = TELEGRAPH_APPLIED_MULT.get(ship);
        if (slot != null) {
            slot[0] = 1.0f;
        }
        com.fs.starfarer.api.combat.MutableShipStatsAPI stats = ship.getMutableStats();
        if (stats != null) {
            if (stats.getMaxSpeed() != null) stats.getMaxSpeed().unmodify(TELEGRAPH_STAT_ID);
            if (stats.getZeroFluxSpeedBoost() != null) stats.getZeroFluxSpeedBoost().unmodify(TELEGRAPH_STAT_ID);
        }
    }

    public static float resolveUngovernedMaxSpeed(ShipAPI ship) {
        if (ship == null) return 50f;
        float rawNoBoost = ship.getMaxSpeedWithoutBoost();
        float cur = (rawNoBoost > 1f) ? rawNoBoost : Math.max(1f, ship.getMaxSpeed());
        com.fs.starfarer.api.combat.MutableShipStatsAPI stats = ship.getMutableStats();
        float[] slot = TELEGRAPH_APPLIED_MULT.get(ship);
        float prevMult = (slot != null && slot[0] > 0.05f) ? slot[0] : 1.0f;
        if (prevMult >= 0.9999f) {
            if (stats != null && stats.getMaxSpeed() != null && stats.getMaxSpeed().getMultMods() != null) {
                com.fs.starfarer.api.combat.MutableStat.StatMod mod =
                        stats.getMaxSpeed().getMultMods().get(TELEGRAPH_STAT_ID);
                if (mod != null && mod.getValue() > 0.05f && mod.getValue() < 0.9999f) {
                    prevMult = mod.getValue();
                }
            }
        }
        if (prevMult < 0.9999f) {
            cur = cur / prevMult;
        }

        // Spec 01 C2-INV-24: ShipAPI.getMaxSpeedWithoutBoost() only strips Zero-Flux Speed Boost — it does NOT strip
        // deployment Travel Drive (+600f * effectLevel flat stat mod) or temporary linear burn-drive spikes (+150..+600f).
        // Strip active Travel Drive / transient high-magnitude system flat mods while preserving permanent hullmods/skills
        // (Safety Overrides, Unstable Injector, Helmsmanship, Auxiliary Thrusters, D-mods).
        float transientFlat = 0f;
        float pctMult = 1.0f;
        String activeSysId = (ship.getSystem() != null && ship.getSystem().isActive() && ship.getSystem().getId() != null)
                ? ship.getSystem().getId().toLowerCase(java.util.Locale.ROOT)
                : null;
        if (stats != null && stats.getMaxSpeed() != null) {
            java.util.Map<String, com.fs.starfarer.api.combat.MutableStat.StatMod> pctMods =
                    stats.getMaxSpeed().getPercentMods();
            if (pctMods != null && !pctMods.isEmpty()) {
                float sumPct = 0f;
                for (com.fs.starfarer.api.combat.MutableStat.StatMod pm : pctMods.values()) {
                    if (pm != null) sumPct += pm.getValue();
                }
                pctMult = Math.max(0.20f, 1.0f + sumPct * 0.01f);
            }
            java.util.Map<String, com.fs.starfarer.api.combat.MutableStat.StatMod> flatMods =
                    stats.getMaxSpeed().getFlatMods();
            if (flatMods != null && !flatMods.isEmpty()) {
                for (java.util.Map.Entry<String, com.fs.starfarer.api.combat.MutableStat.StatMod> e : flatMods.entrySet()) {
                    com.fs.starfarer.api.combat.MutableStat.StatMod fm = e.getValue();
                    if (fm == null || fm.getValue() < 75f) continue;
                    String k = e.getKey() != null ? e.getKey().toLowerCase(java.util.Locale.ROOT) : "";
                    boolean isTravelOrBurnFlat = k.contains("traveldrive")
                            || k.contains("travel_drive")
                            || k.contains("burndrive")
                            || k.contains("burn_drive")
                            || k.contains("microburn")
                            || k.contains("plasmaburn")
                            || k.contains("infernium")
                            || (activeSysId != null && (k.contains(activeSysId) || fm.getValue() >= 110f));
                    if (isTravelOrBurnFlat) {
                        transientFlat += fm.getValue();
                    }
                }
            }
        }
        float baseStatSpd = (stats != null && stats.getMaxSpeed() != null) ? stats.getMaxSpeed().getBaseValue() : 0f;
        if (transientFlat <= 0f) {
            com.fs.starfarer.api.combat.ShipSystemAPI td = ship.getTravelDrive();
            if (td != null && (td.isActive() || td.getEffectLevel() > 0.005f)) {
                float eff = td.getEffectLevel() > 0.005f ? td.getEffectLevel() : 1.0f;
                // Only apply the fallback +600 Travel Drive subtraction when `cur` actually includes a Travel Drive spike
                // (prevents clamping real hull speed down to 20 when a mock/mod Travel Drive didn't mutate maxSpeedStat!).
                float expectedSpikedThreshold = (baseStatSpd > 5f) ? (baseStatSpd * pctMult + 180f * eff) : 220f;
                if (cur > expectedSpikedThreshold) {
                    transientFlat += 600f * eff;
                }
            }
        }
        if (transientFlat > 0f) {
            float floorSpd = (baseStatSpd > 5f) ? Math.max(18f, baseStatSpd * 0.70f) : 20f;
            if (ship.getHullSpec() != null
                    && ship.getHullSpec().getEngineSpec() != null
                    && ship.getHullSpec().getEngineSpec().getMaxSpeed() > 5f) {
                floorSpd = Math.max(floorSpd, ship.getHullSpec().getEngineSpec().getMaxSpeed() * 0.70f);
            }
            cur = Math.max(floorSpd, cur - transientFlat * pctMult);
        }
        return cur;
    }

    public static PermanentDivisionManager.DivisionEngineTelegraph resolveEffectiveShipTelegraphBell(
            ShipAPI ship,
            DivisionState div) {
        if (div == null) return PermanentDivisionManager.DivisionEngineTelegraph.FLANK;
        if (ship != null && (isSurvivalBreakOffActive(ship) || isShipIsolatedUnderCaptainRescue(ship))) {
            // C2-INV-16 / C2-INV-27: breaking off to survive or escaping isolation gets every knot the hull has
            return PermanentDivisionManager.DivisionEngineTelegraph.FLANK;
        }
        PermanentDivisionManager.DivisionEngineTelegraph bell = div.activeEngineTelegraph;
        if (bell == null || bell == PermanentDivisionManager.DivisionEngineTelegraph.AUTO) {
            bell = (div.doctrinalEngineTelegraph != null
                    && div.doctrinalEngineTelegraph != PermanentDivisionManager.DivisionEngineTelegraph.AUTO)
                    ? div.doctrinalEngineTelegraph
                    : PermanentDivisionManager.DivisionEngineTelegraph.FULL;
        }
        // Allow a detached straggler catching back up to its division to step up one bell (up to FULL)
        if (ship != null && div.doctrinalEngineTelegraph == PermanentDivisionManager.DivisionEngineTelegraph.AUTO
                && div.detachedStragglerIds != null && div.detachedStragglerIds.contains(ship.getId())) {
            if (bell == PermanentDivisionManager.DivisionEngineTelegraph.ONE_THIRD) {
                return PermanentDivisionManager.DivisionEngineTelegraph.ONE_HALF;
            }
            if (bell == PermanentDivisionManager.DivisionEngineTelegraph.ONE_HALF) {
                return PermanentDivisionManager.DivisionEngineTelegraph.FULL;
            }
        }
        return bell;
    }

    /**
     * Applies {@code ship}'s governed Engine Telegraph ceiling to {@link com.fs.starfarer.api.combat.MutableShipStatsAPI}
     * so {@code BasicShipAI}'s internal steering/flocking solvers plan trajectories at the governed speed, and returns
     * the target speed ceiling in su/s.
     */
    public static float applyEngineTelegraphToShip(
            CombatEngineAPI engine,
            ShipAPI ship,
            DivisionState div) {
        if (ship == null) return 50f;
        float ungoverned = resolveUngovernedMaxSpeed(ship);
        BattleGroupState myGroupCtx = resolveFriendlyBattleGroup(ship);
        boolean allowPreContactApproachPacing = myGroupCtx != null
                && !myGroupCtx.mainBodyContactDeveloped
                && div != null
                && (myGroupCtx.orchestratedAdvance
                    || div.currentIntent == DivisionIntentType.HOLD_IN_RESERVE
                    || div.activeEngineTelegraph == PermanentDivisionManager.DivisionEngineTelegraph.ONE_THIRD
                    || div.activeEngineTelegraph == PermanentDivisionManager.DivisionEngineTelegraph.ONE_HALF);
        boolean allowMixedCarrierPacing = div != null
                && div.archetype != null
                && div.archetype.isCarrierArchetype()
                && div.flagship != null
                && div.flagship != ship
                && DivisionFormationNavigator.isDivisionInOutOfCombatMarch(engine, div);
        if (div == null || (!div.speedGovernorEnabled && !allowPreContactApproachPacing && !allowMixedCarrierPacing)
                || ship.isFighter() || ship.isRetreating()
                || (ship.getId() != null && div.directOrderShipIds != null && div.directOrderShipIds.contains(ship.getId()))
                || (engine != null && OtcAI.isPlayerManuallyPiloting(engine, ship))) {
            clearEngineTelegraphStats(ship);
            return ungoverned;
        }

        PermanentDivisionManager.DivisionEngineTelegraph bell = resolveEffectiveShipTelegraphBell(ship, div);
        if (bell == PermanentDivisionManager.DivisionEngineTelegraph.FLANK) {
            // Spec 01 C2-INV-18 & C2-INV-29: Fleet Guide Cruise Speed Pacing during Pre-Contact Fleet Formation March!
            // Instead of letting fast cruisers/battlecruisers sprint ahead, hit a depth clamp, slam brakes (dropping
            // ZFSB), and larp in the back, pace line & second-echelon divisions smoothly to fleetGuideCruiseSpeed
            // while keeping Zero-Flux Speed Boost active — BOTH when Orchestrated Advance is ON and when any
            // fleet-wide formation is marching in pre-contact formation!
            BattleGroupState myGroup = resolveFriendlyBattleGroup(ship);
            BattleGroupState enemyGroup = resolveOpposingBattleGroup(ship);
            boolean orchAdvanceActive = myGroup != null && OtcAI.isOrchestratedAdvanceActive(engine, myGroup, enemyGroup);
            boolean secondEchelonReservePace = myGroup != null
                    && div.currentIntent == DivisionIntentType.HOLD_IN_RESERVE
                    && !OtcAI.isPursuitBattle(engine, myGroup)
                    && !div.underDirectObjectiveOrder
                    && !div.underDirectWaypointOrder;
            boolean eligibleZoneOrReserve = div.assignedBattleZone == DivisionModel.OtcBattleZoneType.CENTER_ANVIL
                    || div.assignedBattleZone == DivisionModel.OtcBattleZoneType.PORT_WING_SECTOR
                    || div.assignedBattleZone == DivisionModel.OtcBattleZoneType.STARBOARD_WING_SECTOR
                    || secondEchelonReservePace;
            boolean applyGuidePace = myGroup != null
                    && !myGroup.mainBodyContactDeveloped
                    && myGroup.fleetGuideCruiseSpeed > 25f
                    && myGroup.mainEffortDivision != null
                    && myGroup.mainEffortDivision != div
                    && myGroup.mainEffortDivision.centroid != null
                    && div.centroid != null
                    && div.localEnemyStrength < 6f
                    && div.incomingInRangeFirepower <= 0f
                    && div.doctrinalEngineTelegraph == PermanentDivisionManager.DivisionEngineTelegraph.AUTO
                    && eligibleZoneOrReserve
                    && (orchAdvanceActive || secondEchelonReservePace);
            if (applyGuidePace) {
                float ax = myGroup.echelonFrameInitialized ? myGroup.echelonAxisX : 0f;
                float ay = myGroup.echelonFrameInitialized ? myGroup.echelonAxisY : OtcAI.getBattleGroupForwardDirY(myGroup);
                float relCurS = (div.centroid.x - myGroup.mainEffortDivision.centroid.x) * ax
                        + (div.centroid.y - myGroup.mainEffortDivision.centroid.y) * ay;
                float desiredRelS = 0f;
                if (div.currentIntent == DivisionIntentType.HOLD_IN_RESERVE) {
                    desiredRelS = -520f * Math.max(1f, CombatPhysicsProfile.getWeaponRangeScale(engine) * 0.85f);
                } else if (div.hasFleetFormationOffset && myGroup.mainEffortDivision.hasFleetFormationOffset) {
                    float rx = div.fleetFormationOffset.x - myGroup.mainEffortDivision.fleetFormationOffset.x;
                    float ry = div.fleetFormationOffset.y - myGroup.mainEffortDivision.fleetFormationOffset.y;
                    desiredRelS = rx * ax + ry * ay;
                }
                // Under Orchestrated Advance, glide smoothly into dress within 280u behind longitudinal slot.
                // Without Orchestrated Advance, allow normal fleet-formation wings to catch up at full speed and
                // pace smoothly once within 120u of (or ahead of) their formation depth rank so the line arrives together!
                float glideWindow = (orchAdvanceActive ? 280f : 120f)
                        * Math.max(1f, CombatPhysicsProfile.getGlobalStationSpacingMult());
                if (relCurS >= desiredRelS - glideWindow) {
                    com.fs.starfarer.api.combat.MutableShipStatsAPI stats = ship.getMutableStats();
                    float rawZfsb = 0f;
                    if (stats != null && stats.getZeroFluxSpeedBoost() != null
                            && ship.getFluxTracker() != null && ship.getFluxTracker().isEngineBoostActive()) {
                        stats.getZeroFluxSpeedBoost().unmodify(TELEGRAPH_STAT_ID);
                        rawZfsb = Math.max(0f, stats.getZeroFluxSpeedBoost().getModifiedValue());
                    }
                    float totalUngoverned = ungoverned + rawZfsb;
                    float catchupAllowance;
                    if (relCurS < desiredRelS) {
                        catchupAllowance = orchAdvanceActive ? 1.12f : 1.16f;
                    } else if (relCurS > desiredRelS + 260f) {
                        catchupAllowance = 0.88f;
                    } else {
                        catchupAllowance = orchAdvanceActive ? 1.04f : 1.06f;
                    }
                    float guideCap = myGroup.fleetGuideCruiseSpeed * catchupAllowance;
                    if (totalUngoverned > guideCap + 3f) {
                        float guideMult = guideCap / Math.max(1f, totalUngoverned);
                        if (guideMult < 0.25f) guideMult = 0.25f;
                        if (guideMult < 0.995f) {
                            float[] slot = TELEGRAPH_APPLIED_MULT.get(ship);
                            if (slot == null) {
                                slot = new float[]{guideMult};
                                TELEGRAPH_APPLIED_MULT.put(ship, slot);
                            } else {
                                slot[0] = guideMult;
                            }
                            if (stats != null) {
                                if (stats.getMaxSpeed() != null) {
                                    stats.getMaxSpeed().modifyMult(TELEGRAPH_STAT_ID, guideMult);
                                }
                                if (stats.getZeroFluxSpeedBoost() != null) {
                                    if (rawZfsb > 0f) {
                                        stats.getZeroFluxSpeedBoost().modifyMult(TELEGRAPH_STAT_ID, guideMult);
                                    } else {
                                        stats.getZeroFluxSpeedBoost().unmodify(TELEGRAPH_STAT_ID);
                                    }
                                }
                            }
                            return guideCap;
                        }
                    }
                }
            }
            // Spec 01 C2-INV-28: Mixed-speed carrier division 60 Hz formation pacing (e.g., 21 su/s supercarrier
            // flagship + 56 su/s escort Herons). While carrier hulls are safe from surface threat, govern faster
            // escorts via TELEGRAPH_STAT_ID (including ZFSB) once they pull abreast/ahead of their flagship so they
            // dress smoothly instead of sprinting 2,400u ahead as stragglers. Clears instantly on surface threat.
            if (div != null
                    && div.archetype != null
                    && div.archetype.isCarrierArchetype()
                    && div.flagship != null
                    && div.flagship != ship
                    && div.flagship.isAlive()
                    && !div.flagship.isHulk()
                    && div.flagship.getLocation() != null
                    && ship.getLocation() != null
                    && div.doctrinalEngineTelegraph == PermanentDivisionManager.DivisionEngineTelegraph.AUTO
                    && DivisionFormationNavigator.isDivisionInOutOfCombatMarch(engine, div)) {
                float flagSpd = resolveUngovernedMaxSpeed(div.flagship);
                if (flagSpd > 5f && ungoverned > flagSpd + 12f) {
                    float fwdX = div.formationHeadingX;
                    float fwdY = div.formationHeadingY;
                    if (Math.abs(fwdX) < 0.01f && Math.abs(fwdY) < 0.01f) {
                        fwdY = (div.side == 0) ? 1f : -1f;
                    }
                    float shipLead = (ship.getLocation().x - div.flagship.getLocation().x) * fwdX
                            + (ship.getLocation().y - div.flagship.getLocation().y) * fwdY;
                    float sScale = Math.max(1.0f, CombatPhysicsProfile.getGlobalStationSpacingMult());
                    if (shipLead >= -180f * sScale) {
                        com.fs.starfarer.api.combat.MutableShipStatsAPI stats = ship.getMutableStats();
                        float rawZfsb = 0f;
                        if (stats != null && stats.getZeroFluxSpeedBoost() != null
                                && ship.getFluxTracker() != null && ship.getFluxTracker().isEngineBoostActive()) {
                            stats.getZeroFluxSpeedBoost().unmodify(TELEGRAPH_STAT_ID);
                            rawZfsb = Math.max(0f, stats.getZeroFluxSpeedBoost().getModifiedValue());
                        }
                        float totalUngoverned = ungoverned + rawZfsb;
                        float paceMultFactor = (shipLead > 220f * sScale) ? 0.88f : 1.06f;
                        float carrierCap = Math.max(12f, flagSpd * paceMultFactor);
                        if (totalUngoverned > carrierCap + 2f) {
                            float mult = carrierCap / Math.max(1f, totalUngoverned);
                            if (mult < 0.20f) mult = 0.20f;
                            if (mult < 0.995f) {
                                float[] slot = TELEGRAPH_APPLIED_MULT.get(ship);
                                if (slot == null) {
                                    slot = new float[]{mult};
                                    TELEGRAPH_APPLIED_MULT.put(ship, slot);
                                } else {
                                    slot[0] = mult;
                                }
                                if (stats != null) {
                                    if (stats.getMaxSpeed() != null) {
                                        stats.getMaxSpeed().modifyMult(TELEGRAPH_STAT_ID, mult);
                                    }
                                    if (stats.getZeroFluxSpeedBoost() != null) {
                                        if (rawZfsb > 0f) {
                                            stats.getZeroFluxSpeedBoost().modifyMult(TELEGRAPH_STAT_ID, mult);
                                        } else {
                                            stats.getZeroFluxSpeedBoost().unmodify(TELEGRAPH_STAT_ID);
                                        }
                                    }
                                }
                                return carrierCap;
                            }
                        }
                    }
                }
            }
            clearEngineTelegraphStats(ship);
            return ungoverned;
        }

        float cap = CombatPhysicsProfile.computeGovernedTelegraphSpeedCap(ship, ungoverned, bell);
        float mult = cap / Math.max(1f, ungoverned);
        if (mult < 0.12f) mult = 0.12f;
        if (mult > 1.0f) mult = 1.0f;

        float[] slot = TELEGRAPH_APPLIED_MULT.get(ship);
        if (slot == null) {
            slot = new float[]{mult};
            TELEGRAPH_APPLIED_MULT.put(ship, slot);
        } else {
            slot[0] = mult;
        }

        com.fs.starfarer.api.combat.MutableShipStatsAPI stats = ship.getMutableStats();
        if (stats != null) {
            if (stats.getMaxSpeed() != null) {
                stats.getMaxSpeed().modifyMult(TELEGRAPH_STAT_ID, mult);
            }
            if (stats.getZeroFluxSpeedBoost() != null) {
                boolean suppressZfsb = bell == PermanentDivisionManager.DivisionEngineTelegraph.ONE_THIRD
                        || bell == PermanentDivisionManager.DivisionEngineTelegraph.ONE_HALF
                        || CombatPhysicsProfile.hasRunawayBrakingInertia(ship, ungoverned);
                if (suppressZfsb) {
                    stats.getZeroFluxSpeedBoost().modifyMult(TELEGRAPH_STAT_ID, 0f);
                } else {
                    stats.getZeroFluxSpeedBoost().unmodify(TELEGRAPH_STAT_ID);
                }
            }
        }
        return cap;
    }

    /**
     * 60 Hz 3-axis active retro-trim: whenever a ship carries excess momentum above its ordered Engine Telegraph
     * bell (e.g. downshifting from {@code FULL} to {@code 1/2} or {@code 1/3} on arriving at battleline standoff),
     * blocks further thrust along the overspeed axis and pulses retro/counter-thrusters without forcing a 180-deg turn.
     */
    private static void applyEngineTelegraphPostAdvanceTrim(
            ShipAPI ship,
            DivisionState div,
            float governedSpeedCap,
            ShipSkillProfile skillProf,
            DivisionRammingMode ramMode) {
        if (ship == null || div == null) return;
        PermanentDivisionManager.DivisionEngineTelegraph bell = resolveEffectiveShipTelegraphBell(ship, div);
        float[] appliedSlot = TELEGRAPH_APPLIED_MULT.get(ship);
        boolean isGuidePaced = appliedSlot != null && appliedSlot[0] < 0.995f;
        if (bell == PermanentDivisionManager.DivisionEngineTelegraph.FLANK && !isGuidePaced) {
            return;
        }
        boolean activeRam = !hasActiveNegationVeto(div)
                && skillProf != null
                && skillProf.isDesignedToRam
                && ramMode != DivisionRammingMode.OFF;
        if (activeRam && (div.currentIntent == DivisionIntentType.PRESS_HOME || div.hasActiveLinearSkillBurn)) {
            return;
        }

        // Prevent forward burst mobility systems from violating 1/3 or 1/2 Battleline Telegraph orders
        if ((bell == PermanentDivisionManager.DivisionEngineTelegraph.ONE_THIRD
                || bell == PermanentDivisionManager.DivisionEngineTelegraph.ONE_HALF)
                && skillProf != null
                && skillProf.category != null
                && skillProf.category.isLinearVector()
                && (ship.getSystem() == null || !ship.getSystem().isActive())) {
            ship.blockCommandForOneFrame(ShipCommand.USE_SYSTEM);
        }

        Vector2f vel = ship.getVelocity();
        if (vel == null) return;
        float spd = (float) Math.sqrt(vel.x * vel.x + vel.y * vel.y);
        if (spd <= governedSpeedCap * 1.05f || spd < 22f) {
            return;
        }

        float fx = CombatPhysicsProfile.fastCosDeg(ship.getFacing());
        float fy = CombatPhysicsProfile.fastSinDeg(ship.getFacing());
        float vDotF = (vel.x * fx + vel.y * fy) / spd;
        float vPerpPort = (vel.x * (-fy) + vel.y * fx) / spd;

        if (vDotF >= 0.22f) {
            ship.blockCommandForOneFrame(ShipCommand.ACCELERATE);
            ship.giveCommand(ShipCommand.DECELERATE, null, 0);
        } else if (vDotF <= -0.30f) {
            ship.blockCommandForOneFrame(ShipCommand.ACCELERATE_BACKWARDS);
            ship.blockCommandForOneFrame(ShipCommand.DECELERATE);
            ship.giveCommand(ShipCommand.ACCELERATE, null, 0);
        }

        if (vPerpPort > 0.42f) {
            ship.blockCommandForOneFrame(ShipCommand.STRAFE_LEFT);
            ship.giveCommand(ShipCommand.STRAFE_RIGHT, null, 0);
        } else if (vPerpPort < -0.42f) {
            ship.blockCommandForOneFrame(ShipCommand.STRAFE_RIGHT);
            ship.giveCommand(ShipCommand.STRAFE_LEFT, null, 0);
        }
    }

    // =========================================================================
    // 0.5. COMBAT BEARING & ANTI-STERN-TURN DISCIPLINE (Vanilla `ooOo` >2200u Fix)
    // =========================================================================

    /**
     * Prevents vanilla {@code BasicShipAI}'s {@code CampLocationManeuver} ({@code ooOo}, which hardcodes a {@code 2,200u}
     * threat lookup radius) and {@code EscortTargetManeuverV3} from spinning a warship 90-180 deg away from an active
     * enemy inside scaled gun range ({@code 2,200u - 7,000u}) merely to dress onto {@code CAMP_LOCATION}.
     *
     * <p>When {@code CAMP_LOCATION} or {@code ESCORT_OTHER_SHIP} is active inside a live direct-fire envelope (and the
     * ship is not executing an intentional full-turn sprint such as {@code RUN_THE_GAUNTLET}, death-blast stand-clear,
     * or unshielded/light-frigate extraction), stamps {@link AIFlags#FACING_OVERRIDE_FOR_MOVE_AND_ESCORT_MANEUVERS}
     * onto the ship's optimal bow or broadside combat bearing so {@code BasicShipAI} strafes/backs into station with
     * guns and shields trained on the enemy.
     */
    private static final float[] CAPTAIN_THREAT_SCRATCH = new float[4];

    public static void applyCombatBearingDiscipline(
            CombatEngineAPI engine,
            ShipAPI ship,
            DivisionState div,
            ShipwideAIFlags flags) {
        if (ship == null || div == null || flags == null || ship.isFighter()) {
            return;
        }
        if (engine != null && OtcAI.isPlayerManuallyPiloting(engine, ship)) {
            flags.unsetFlag(AIFlags.FACING_OVERRIDE_FOR_MOVE_AND_ESCORT_MANEUVERS);
            return;
        }
        boolean hasCamp = flags.hasFlag(AIFlags.CAMP_LOCATION);
        boolean hasEscort = flags.hasFlag(AIFlags.ESCORT_OTHER_SHIP);
        boolean slowFrontHull = BattlefieldFirepowerEvaluator.isSlowFrontShieldHull(ship);
        boolean shipAdrift = BattlefieldFirepowerEvaluator.isShipEnginesAdriftOrCrippled(ship);
        boolean rearSternAlertOnShip = slowFrontHull
                && (shipAdrift
                || (div.hasRearBlinkOrFlankInfiltration && div.rearThreatProtectedMember == ship));
        if (!hasCamp && !hasEscort && !rearSternAlertOnShip) {
            flags.unsetFlag(AIFlags.FACING_OVERRIDE_FOR_MOVE_AND_ESCORT_MANEUVERS);
            return;
        }

        // Intentional full-turn sprints where nose-toward-destination is mandatory:
        boolean hasSprintDest = flags.hasFlag(AIFlags.RUN_QUICKLY) && flags.hasFlag(AIFlags.MOVEMENT_DEST);
        boolean isLightOrUnshieldedVentSprint = div.currentIntent == DivisionIntentType.HAUL_OUT_TO_VENT
                && (ship.isFrigate()
                || ShipCapabilityProfile.hasTruePhaseCloak(ship)
                || ship.getShield() == null
                || ship.getShield().getType() == com.fs.starfarer.api.combat.ShieldAPI.ShieldType.NONE);
        boolean isDetachedOrWideRoute = div.hasRouteWaypoint
                || (ship.getId() != null && div.detachedStragglerIds != null && div.detachedStragglerIds.contains(ship.getId()) && !shipAdrift);
        if (ship.isRetreating()
                || isShipIsolatedUnderCaptainRescue(ship)
                || isDetachedOrWideRoute
                || div.currentIntent == DivisionIntentType.RUN_THE_GAUNTLET
                || (div.currentIntent == DivisionIntentType.BREAK_OFF_AND_RETIRE && !flags.hasFlag(AIFlags.MANEUVER_TARGET))
                || (hasSprintDest && !(slowFrontHull && shipAdrift))
                || isLightOrUnshieldedVentSprint) {
            flags.unsetFlag(AIFlags.FACING_OVERRIDE_FOR_MOVE_AND_ESCORT_MANEUVERS);
            return;
        }

        ShipAPI focusHint = null;
        Object manObj = flags.getCustom(AIFlags.MANEUVER_TARGET);
        if (manObj instanceof ShipAPI) {
            focusHint = (ShipAPI) manObj;
        } else if (ship.getShipTarget() != null) {
            focusHint = ship.getShipTarget();
        } else if (div.targetEnemyDivision != null) {
            focusHint = div.targetEnemyDivision.flagship;
        }

        if (!CombatPhysicsProfile.evaluateLiveDirectFireThreat(engine, ship, focusHint, CAPTAIN_THREAT_SCRATCH)) {
            // Spec 01 C2-INV-29: Out-of-contact Formation Bearing Discipline (Meta-Inherited Enemy Front!).
            // Entering combat inherently establishes which front the enemy approaches from. During opening cruise
            // and formation dressing (no direct-fire threat yet), hold bows steadily toward the expected enemy front
            // (or broadside combat angle for broadside hulls) so ships STRAFE smoothly into their formation slots
            // instead of spinning 80-150 deg sideways into their own fleet!
            BattleGroupState myGroup = resolveFriendlyBattleGroup(ship);
            boolean canHoldFormationBearing = hasCamp
                    && div.currentIntent != DivisionIntentType.TAKE_AND_HOLD
                    && div.currentIntent != DivisionIntentType.HAUL_OUT_TO_VENT
                    && div.currentIntent != DivisionIntentType.BREAK_OFF_AND_RETIRE
                    && div.currentIntent != DivisionIntentType.RUN_THE_GAUNTLET
                    && !(myGroup != null && OtcAI.isPursuitBattle(engine, myGroup));
            if (canHoldFormationBearing && ship.getLocation() != null) {
                Object campObj = flags.getCustom(AIFlags.CAMP_LOCATION);
                if (campObj instanceof Vector2f) {
                    Vector2f cPt = (Vector2f) campObj;
                    float expectedFrontDeg = resolveExpectedEnemyFrontDeg(engine, ship, div, myGroup);
                    float sdx = cPt.x - ship.getLocation().x;
                    float sdy = cPt.y - ship.getLocation().y;
                    float distToSlot = (float) Math.sqrt(sdx * sdx + sdy * sdy);
                    float slotAngDeg = (distToSlot > 15f)
                            ? CombatPhysicsProfile.fastAtan2Deg(sdy, sdx)
                            : expectedFrontDeg;
                    float slotVsFrontAbs = Math.abs(shortestAngleDiffDeg(expectedFrontDeg, slotAngDeg));
                    float strafeEnvelope = Math.max(1350f, div.stationSpacing * 3.4f);
                    // Hold expected enemy bearing whenever cruising forward, dressing formation, or laterally
                    // strafing within the formation corridor (yield only on very long >1350u rear/flank transits
                    // pointing >105 deg away from the front).
                    if (distToSlot <= strafeEnvelope || slotVsFrontAbs <= 105f) {
                        float curTargetRel = shortestAngleDiffDeg(ship.getFacing(), expectedFrontDeg);
                        float optRel = CombatPhysicsProfile.computeShipOptimalTargetRelBearingDeg(ship, curTargetRel, ship.getFluxLevel());
                        float desiredFacing = (expectedFrontDeg - optRel) % 360f;
                        if (desiredFacing < 0f) desiredFacing += 360f;
                        setFlagSafe(flags, AIFlags.FACING_OVERRIDE_FOR_MOVE_AND_ESCORT_MANEUVERS,
                                Math.max(0.75f, DivisionCommanderAI.FLAG_TTL), Float.valueOf(desiredFacing));
                        return;
                    }
                }
            }
            flags.unsetFlag(AIFlags.FACING_OVERRIDE_FOR_MOVE_AND_ESCORT_MANEUVERS);
            return;
        }
        float threatDist = CAPTAIN_THREAT_SCRATCH[0];
        float threatWorldDeg = CAPTAIN_THREAT_SCRATCH[1];
        float curTargetRel = shortestAngleDiffDeg(ship.getFacing(), threatWorldDeg);
        float optRel = CombatPhysicsProfile.computeShipOptimalTargetRelBearingDeg(ship, curTargetRel, ship.getFluxLevel());
        boolean isBroadsideHull = Math.abs(optRel) >= 25f;
        boolean isBackingWithdrawal = div.currentIntent == DivisionIntentType.HAUL_OUT_TO_VENT
                || div.currentIntent == DivisionIntentType.TRADE_SPACE_FOR_TIME
                || div.currentIntent == DivisionIntentType.FEIGNED_RETREAT
                || (flags.hasFlag(AIFlags.BACK_OFF) && (flags.hasFlag(AIFlags.RUN_QUICKLY) || flags.hasFlag(AIFlags.MOVEMENT_DEST)));
        float wScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        float halfShieldCov = (ship.getShield() != null)
                ? Math.max(45f, ship.getShield().getArc() * 0.5f - 8f)
                : 90f;
        boolean unshieldedSternThreatResolved = slowFrontHull
                && (shipAdrift
                || (threatDist <= 1080f * Math.max(1.0f, Math.min(1.6f, wScale))
                && Math.abs(curTargetRel) > halfShieldCov));
        // Inside <= 1,950u in 1.0x Vanilla, `ooOo` (`2,200u` threat scan) already tracks bow-on gun lead natively
        // ONLY when no close-range blink/flank assassin sits in a slow FRONT-shield hull's unshielded stern cone
        // while MANEUVER_TARGET still points forward!
        if (threatDist <= 1950f && wScale <= 1.15f && !isBroadsideHull && !isBackingWithdrawal && !unshieldedSternThreatResolved) {
            flags.unsetFlag(AIFlags.FACING_OVERRIDE_FOR_MOVE_AND_ESCORT_MANEUVERS);
            return;
        }
        float desiredFacing = (threatWorldDeg - optRel) % 360f;
        if (desiredFacing < 0f) desiredFacing += 360f;

        setFlagSafe(flags, AIFlags.FACING_OVERRIDE_FOR_MOVE_AND_ESCORT_MANEUVERS,
                Math.max(0.75f, DivisionCommanderAI.FLAG_TTL), Float.valueOf(desiredFacing));
        if (unshieldedSternThreatResolved && !shipAdrift && threatDist <= 960f * Math.max(1.0f, wScale)) {
            // Collapse forward drift so the FRONT-shield cruiser rotates its shield onto the stern blinker in formation
            flags.unsetFlag(AIFlags.HARASS_MOVE_IN);
            setFlagSafe(flags, AIFlags.DO_NOT_PURSUE, 0.45f);
            setFlagSafe(flags, AIFlags.BACK_OFF, 0.45f);
        }
        if (wScale > 1.25f && hasCamp && flags.hasFlag(AIFlags.MOVEMENT_DEST) && !flags.hasFlag(AIFlags.RUN_QUICKLY)) {
            Object campObj = flags.getCustom(AIFlags.CAMP_LOCATION);
            if (campObj instanceof Vector2f && ship.getLocation() != null) {
                Vector2f cPt = (Vector2f) campObj;
                float sdx = cPt.x - ship.getLocation().x;
                float sdy = cPt.y - ship.getLocation().y;
                if ((sdx * sdx + sdy * sdy) <= 420f * 420f) {
                    float slotAng = CombatPhysicsProfile.fastAtan2Deg(sdy, sdx);
                    float slotVsCombat = Math.abs(shortestAngleDiffDeg(desiredFacing, slotAng));
                    if (slotVsCombat > 95f) {
                        flags.unsetFlag(AIFlags.MOVEMENT_DEST);
                    }
                }
            }
        }
    }

    private static float resolveExpectedEnemyFrontDeg(
            CombatEngineAPI engine,
            ShipAPI ship,
            DivisionState div,
            BattleGroupState myGroup) {
        if (div != null && div.targetEnemyDivision != null && div.targetEnemyDivision.isCombatEffective()
                && ship != null && ship.getLocation() != null) {
            Vector2f visE = OtcAI.getVisibleCentroidForSide(engine, div.side, div.targetEnemyDivision);
            if (visE != null) {
                float dx = visE.x - ship.getLocation().x;
                float dy = visE.y - ship.getLocation().y;
                if (dx * dx + dy * dy > 160f * 160f) {
                    float ang = CombatPhysicsProfile.fastAtan2Deg(dy, dx);
                    return (ang < 0f) ? (ang + 360f) : ang;
                }
            }
        }
        if (myGroup != null && myGroup.echelonFrameInitialized
                && (Math.abs(myGroup.echelonAxisX) > 0.01f || Math.abs(myGroup.echelonAxisY) > 0.01f)) {
            float ang = CombatPhysicsProfile.fastAtan2Deg(myGroup.echelonAxisY, myGroup.echelonAxisX);
            return (ang < 0f) ? (ang + 360f) : ang;
        }
        if (div != null && div.formationHeadingInitialized
                && (Math.abs(div.formationHeadingX) > 0.01f || Math.abs(div.formationHeadingY) > 0.01f)) {
            float ang = CombatPhysicsProfile.fastAtan2Deg(div.formationHeadingY, div.formationHeadingX);
            return (ang < 0f) ? (ang + 360f) : ang;
        }
        float fwdY = (myGroup != null) ? OtcAI.getBattleGroupForwardDirY(myGroup) : ((div != null && div.side == 1) ? -1f : 1f);
        return (fwdY >= 0f) ? 90f : 270f;
    }

    // C2-INV-45. Chase deliberately yields formation steering to the ship AI. A detached
    // ship can nevertheless keep reversing away from the very waypoint it is facing.
    // Arrest only that component; never point it directly at an enemy or force a turn.
    private static void arrestWrongWayRejoin(CombatEngineAPI engine, ShipAPI ship, DivisionState div,
            BattleGroupState group, ShipwideAIFlags flags) {
        if (div.currentIntent != DivisionIntentType.GIVE_GENERAL_CHASE || flags == null
                || !flags.hasFlag(AIFlags.RUN_QUICKLY) || !flags.hasFlag(AIFlags.DO_NOT_PURSUE)
                || !div.detachedStragglerIds.contains(ship.getId()) || flags.hasFlag(AIFlags.BACK_OFF)
                || ship.getHullLevel() < 0.55f || !DivisionShipFlagDispatcher.isShipFitToPressAttack(ship, div, 0.56f)
                || DivisionState.isShipUnable(ship) || OtcAI.isDivisionUnderPlayerOverride(div)
                || hasActiveNegationVeto(div) || isIsolatedCaptainRescueActive(ship) || isBearingHoldActive(ship)
                || OtcAI.isPlayerManuallyPiloting(engine, ship) || div.synchronizedSkillManeuverActive) return;
        Object goal = flags.getCustom(AIFlags.MOVEMENT_DEST);
        if (!(goal instanceof Vector2f waypoint) || waypoint != flags.getCustom(AIFlags.CAMP_LOCATION)) return;
        Vector2f pos = ship.getLocation(), vel = ship.getVelocity();
        if (pos == null || vel == null) return;
        float dx = waypoint.x - pos.x, dy = waypoint.y - pos.y;
        float distanceSq = dx * dx + dy * dy;
        float approach = vel.x * dx + vel.y * dy;
        if (!(distanceSq > 1000000f && approach < 0f && approach * approach > 144f * distanceSq)) return;
        float fx = CombatPhysicsProfile.fastCosDeg(ship.getFacing());
        float fy = CombatPhysicsProfile.fastSinDeg(ship.getFacing());
        float bow = dx * fx + dy * fy;
        if (!(bow > 0f && bow * bow >= 0.64f * distanceSq && vel.x * fx + vel.y * fy < -12f)) return;
        if (CombatPhysicsProfile.isInsideLiveEnemyGunEnvelope(engine, ship)
                || CombatPhysicsProfile.evaluateInboundMissileSalvo(engine, ship, 2.75f, SALVO_SCRATCH)
                || ShipSystemCoordinator.findImminentFriendlyInForwardPath(engine, ship, div.members, group,
                        Math.max(540f, 2.5f * ship.getCollisionRadius())) != null) return;
        ship.blockCommandForOneFrame(ShipCommand.ACCELERATE_BACKWARDS);
        ship.giveCommand(ShipCommand.DECELERATE, null, 0);
    }

    // C2-INV-41. The OTC wing lock covers line divisions, not a carrier with just one
    // escort division. Conversely, an assigned slot can outlive its supporting line.
    private static float formationSupport(CombatEngineAPI engine, BattleGroupState group, DivisionState div) {
        float now = engine.getTotalElapsedTime(false);
        // Authority changes outrank even a fresh sample. Only geometry is rate-limited.
        if (group == null || group.otcCommandedDivisionCount < 2 || div.isUnableDivision
                || OtcAI.isDivisionUnderPlayerOverride(div) || OtcAI.isFullAssaultActive(engine, group)) {
            div.formationSupportTime = now;
            div.formationSupport = 0f;
            return 0f;
        }
        float dt = now - div.formationSupportTime;
        if (dt >= 0f && dt < 0.25f) return div.formationSupport;
        div.formationSupportTime = now;
        boolean carrier = div.archetype != null && div.archetype.isCarrierArchetype();
        boolean strike = div.currentIntent == DivisionIntentType.TOT_ALPHA_STRIKE;
        float reach = Math.max(div.standoffRange, div.spaceDominatedRadius);
        float best = 0f;
        boolean partner = false;
        if (!div.hasFleetFormationOffset && !strike) return div.formationSupport = 0f;
        for (int i = 0; i < group.divisions.size(); i++) {
            DivisionState peer = group.divisions.get(i);
            if (peer == null || peer == div || !peer.hasFleetFormationOffset || peer.archetype == null
                    || peer.archetype == DivisionModel.DivisionArchetype.SERVICE_GROUP
                    || (peer.isDesignatedReserve && !group.reserveCommitted)
                    || (peer.currentIntent != null && peer.currentIntent.isWithdrawalOrBreakout())
                    || !peer.isAbleCombatEffective() || OtcAI.isDivisionUnderPlayerOverride(peer)) continue;
            boolean carrierPair = carrier != peer.archetype.isCarrierArchetype();
            if (!group.grandFormationConsentLocked && !carrierPair) continue;
            partner = true;
            float coverage = Math.max(1f, reach + Math.max(peer.standoffRange, peer.spaceDominatedRadius));
            float distance = DivisionUiWidgets.distance(div.centroid, peer.centroid);
            // Full control while sustained coverage overlaps; zero at a half-span gap.
            best = Math.max(best, 1f - 2f * Math.max(0f, distance - coverage) / coverage);
            if (best >= 1f) break;
        }
        if (!partner) return div.formationSupport = 0f;
        // Smooth a broken or reforming line over two combat seconds, not render frames.
        // A first observation or a reset must not manufacture a startup delay.
        float step = dt < 0f ? 1f : dt * 0.5f;
        div.formationSupport += Math.max(-step, Math.min(step, best - div.formationSupport));
        return div.formationSupport;
    }

    /**
     * Spec 01 C2-INV-29: 60 Hz Out-of-Contact Formation Strafe-and-Bearing Conn.
     * While cruising in formation before direct-fire engagement, holds ship bows steadily toward the expected
     * enemy front (damped PD turn rate, blocking sideways bow-swings) and glides smoothly to CAMP_LOCATION via
     * forward thrust + port/starboard strafing instead of turning sideways into neighboring ships!
     */
    private static boolean applyFormationStrafeAndBearingConn(
            CombatEngineAPI engine,
            ShipAPI ship,
            DivisionState div,
            ShipwideAIFlags flags, boolean yieldToDodge, boolean braking) {
        if (engine == null || ship == null || div == null || flags == null || ship.isFighter() || ship.isRetreating()) {
            return false;
        }
        if (OtcAI.isPlayerManuallyPiloting(engine, ship)) return false;
        if (isSurvivalBreakOffActive(ship) || isIsolatedCaptainRescueActive(ship) || isBearingHoldActive(ship)) {
            return false;
        }
        if (!flags.hasFlag(AIFlags.CAMP_LOCATION) || !flags.hasFlag(AIFlags.FACING_OVERRIDE_FOR_MOVE_AND_ESCORT_MANEUVERS)) {
            return false;
        }
        if (flags.hasFlag(AIFlags.RUN_QUICKLY) && flags.hasFlag(AIFlags.MOVEMENT_DEST)) return false;
        if (div.hasRouteWaypoint
                || div.currentIntent == DivisionIntentType.TAKE_AND_HOLD
                || div.currentIntent == DivisionIntentType.HAUL_OUT_TO_VENT
                || div.currentIntent == DivisionIntentType.BREAK_OFF_AND_RETIRE
                || div.currentIntent == DivisionIntentType.RUN_THE_GAUNTLET
                || div.currentIntent == DivisionIntentType.GIVE_GENERAL_CHASE) {
            return false;
        }
        if (ship.getId() != null && div.detachedStragglerIds != null && div.detachedStragglerIds.contains(ship.getId())) {
            return false;
        }
        BattleGroupState myGroup = resolveFriendlyBattleGroup(ship);
        if (myGroup != null && OtcAI.isPursuitBattle(engine, myGroup)) return false;

        // C2-INV-40: the formation controller runs after vanilla steering and can cancel its
        // approach thrust before either side reaches gun range. Keep the slot and facing hint,
        // but leave the helm to the ship AI once Convergence has a visible surface target.
        float support = 1f;
        if (div.useConvergence && div.currentIntent != DivisionIntentType.CLOSE_UP
                && div.currentIntent != DivisionIntentType.HOLD_IN_RESERVE
                && div.currentIntent != DivisionIntentType.MARSHAL_FOR_STRIKE) {
            Object directed = flags.getCustom(AIFlags.MANEUVER_TARGET);
            ShipAPI contact = directed instanceof ShipAPI ? (ShipAPI) directed : ship.getShipTarget();
            if (contact != null && contact.getOwner() == 1 - div.side && !contact.isFighter()
                    && OtcAI.isShipVisibleToSide(engine, div.side, contact)) {
                support = formationSupport(engine, myGroup, div);
                if (support <= 0.15f) return false;
            }
        }

        // Only take formation-strafing conn while out of live direct-fire combat!
        ShipAPI focusHint = (div.targetEnemyDivision != null) ? div.targetEnemyDivision.flagship : null;
        if (CombatPhysicsProfile.evaluateLiveDirectFireThreat(engine, ship, focusHint, CAPTAIN_THREAT_SCRATCH)) {
            return false;
        }

        Object campObj = flags.getCustom(AIFlags.CAMP_LOCATION);
        Object faceObj = flags.getCustom(AIFlags.FACING_OVERRIDE_FOR_MOVE_AND_ESCORT_MANEUVERS);
        if (!(campObj instanceof Vector2f) || !(faceObj instanceof Float) || ship.getLocation() == null) {
            return false;
        }
        Vector2f slotPt = (Vector2f) campObj;
        float desiredFacing = ((Float) faceObj).floatValue();
        float dx = slotPt.x - ship.getLocation().x;
        float dy = slotPt.y - ship.getLocation().y;
        float dist = (float) Math.sqrt(dx * dx + dy * dy);
        if (dist > Math.max(1500f, div.stationSpacing * 3.8f)) {
            return false;
        }

        // 1. Collision yield check: if another friendly ship is physically crowding our path, let vanilla avoidance steer
        float selfR = CombatPhysicsProfile.resolvePhysicalShieldOrHullRadius(ship);
        List<ShipAPI> allShips = engine.getShips();
        if (allShips != null) {
            for (int i = 0, n = allShips.size(); i < n; i++) {
                ShipAPI other = allShips.get(i);
                if (other == null || other == ship || !other.isAlive() || other.isHulk() || other.isFighter()) continue;
                if (other.getOwner() != ship.getOwner() || other.getLocation() == null) continue;
                float ox = other.getLocation().x - ship.getLocation().x;
                float oy = other.getLocation().y - ship.getLocation().y;
                float minSep = selfR + CombatPhysicsProfile.resolvePhysicalShieldOrHullRadius(other) + 52f;
                if (ox * ox + oy * oy < minSep * minSep) {
                    return false;
                }
            }
        }

        // At partial support, allow the attack turn and closing speed; correct drift only.
        boolean fullControl = support >= 0.8f;
        if (fullControl) {
            // 2. Rock-solid damped bow bearing hold toward expected enemy front (blocks BasicShipAI sideways turns!)
            float angErr = shortestAngleDiffDeg(ship.getFacing(), desiredFacing); // >0 => CCW (TURN_LEFT)
            float angVel = ship.getAngularVelocity();
            float turnDecel = Math.max(12f, ship.getTurnDeceleration());
            float stopAngle = (angVel * Math.abs(angVel)) / (2f * turnDecel);
            float predErr = angErr - stopAngle * 1.15f;
            if (Math.abs(angErr) <= 2.2f && Math.abs(angVel) <= 4.0f) {
                ship.blockCommandForOneFrame(ShipCommand.TURN_LEFT);
                ship.blockCommandForOneFrame(ShipCommand.TURN_RIGHT);
            } else if (predErr > 1.8f) {
                ship.blockCommandForOneFrame(ShipCommand.TURN_RIGHT);
                ship.giveCommand(ShipCommand.TURN_LEFT, null, 0);
            } else if (predErr < -1.8f) {
                ship.blockCommandForOneFrame(ShipCommand.TURN_LEFT);
                ship.giveCommand(ShipCommand.TURN_RIGHT, null, 0);
            } else {
                ship.blockCommandForOneFrame(ShipCommand.TURN_LEFT);
                ship.blockCommandForOneFrame(ShipCommand.TURN_RIGHT);
            }
        }

        // 3. Smooth ship-local 2-axis Newtonian thrust + strafe into formation slot
        float facing = ship.getFacing();
        float fx = CombatPhysicsProfile.fastCosDeg(facing);
        float fy = CombatPhysicsProfile.fastSinDeg(facing);
        float lx = -fy; // Ship PORT (STRAFE_LEFT)
        float ly = fx;

        float errFwd = dx * fx + dy * fy;
        float errLeft = dx * lx + dy * ly;
        Vector2f vel = ship.getVelocity();
        float vx = (vel != null) ? vel.x : 0f;
        float vy = (vel != null) ? vel.y : 0f;
        float vFwd = vx * fx + vy * fy;
        float vLeft = vx * lx + vy * ly;

        float decel = Math.max(14f, ship.getDeceleration());
        float maxSpd = Math.max(25f, ship.getMaxSpeedWithoutBoost());
        if (ship.getFluxTracker() != null && ship.getFluxTracker().isEngineBoostActive()
                && ship.getMutableStats() != null && ship.getMutableStats().getZeroFluxSpeedBoost() != null) {
            maxSpd += Math.max(0f, ship.getMutableStats().getZeroFluxSpeedBoost().getModifiedValue());
        }

        // Desired ship-local velocity along forward & port axes with Newtonian braking envelope
        float desVFwd = 0f;
        if (Math.abs(errFwd) > 18f) {
            float stopSpd = (float) Math.sqrt(Math.max(0f, 2f * decel * 0.72f * Math.abs(errFwd)));
            desVFwd = Math.signum(errFwd) * Math.min(maxSpd, stopSpd);
        }
        float lateralWeight = fullControl ? 1f : (support - 0.15f) / 0.65f;
        if (!fullControl && Math.abs(errLeft) <= (1f - lateralWeight) * div.stationSpacing * 0.5f) {
            return false;
        }
        float strafeCap = maxSpd * 0.75f * lateralWeight;
        float desVLeft = 0f;
        if (Math.abs(errLeft) > 16f) {
            float stopStrafe = (float) Math.sqrt(Math.max(0f, 2f * decel * 0.65f * Math.abs(errLeft)));
            desVLeft = Math.signum(errLeft) * Math.min(strafeCap, stopStrafe);
        }

        // A command veto lasts the whole frame. Preserve braking independently of strafe.
        if (fullControl && !braking) {
            float dvFwd = desVFwd - vFwd;
            // Only keep a needed reverse correction, never thrust forward into a dodge.
            if (yieldToDodge && (errFwd >= -75f || dvFwd >= -12f)) return true;
            if (dvFwd > 4.5f) {
                ship.blockCommandForOneFrame(ShipCommand.ACCELERATE_BACKWARDS);
                ship.blockCommandForOneFrame(ShipCommand.DECELERATE);
                ship.giveCommand(ShipCommand.ACCELERATE, null, 0);
            } else if (dvFwd < -12f && (errFwd < -35f || vFwd > desVFwd + 18f)) {
                ship.blockCommandForOneFrame(ShipCommand.ACCELERATE);
                if (errFwd < -75f) {
                    ship.blockCommandForOneFrame(ShipCommand.DECELERATE);
                    ship.giveCommand(ShipCommand.ACCELERATE_BACKWARDS, null, 0);
                } else {
                    ship.blockCommandForOneFrame(ShipCommand.ACCELERATE_BACKWARDS);
                    ship.giveCommand(ShipCommand.DECELERATE, null, 0);
                }
            } else {
                ship.blockCommandForOneFrame(ShipCommand.ACCELERATE_BACKWARDS);
                ship.blockCommandForOneFrame(ShipCommand.DECELERATE);
                if (errFwd > 40f && vFwd < desVFwd + 3f) {
                    ship.giveCommand(ShipCommand.ACCELERATE, null, 0);
                } else {
                    ship.blockCommandForOneFrame(ShipCommand.ACCELERATE);
                }
            }
        }

        // Keep the bow and braking commands, but leave lateral control to evasion.
        if (yieldToDodge) return true;
        // Lateral axis: crisp port/starboard strafing while keeping bow facing the enemy!
        float dvLeft = desVLeft - vLeft;
        if (dvLeft > 4.0f) {
            ship.blockCommandForOneFrame(ShipCommand.STRAFE_RIGHT);
            ship.giveCommand(ShipCommand.STRAFE_LEFT, null, 0);
        } else if (dvLeft < -4.0f) {
            ship.blockCommandForOneFrame(ShipCommand.STRAFE_LEFT);
            ship.giveCommand(ShipCommand.STRAFE_RIGHT, null, 0);
        } else {
            ship.blockCommandForOneFrame(ShipCommand.STRAFE_LEFT);
            ship.blockCommandForOneFrame(ShipCommand.STRAFE_RIGHT);
        }
        return true;
    }

    private static float shortestAngleDiffDeg(float fromDeg, float toDeg) {
        float d = (toDeg - fromDeg) % 360f;
        if (d > 180f) d -= 360f;
        if (d < -180f) d += 360f;
        return d;
    }

    // -------------------------------------------------------------------------
    // Discipline 1: Newtonian Objective Capture & Waypoint Glide-Slope Braking
    // -------------------------------------------------------------------------

    private static boolean tryApplyObjectiveCaptureConn(
            CombatEngineAPI engine,
            ShipAPI ship,
            DivisionState div,
            ShipwideAIFlags flags) {
        if (div.currentIntent != DivisionIntentType.TAKE_AND_HOLD) {
            return false;
        }
        if (isSurvivalBreakOffActive(ship) || isIsolatedCaptainRescueActive(ship) || isBearingHoldActive(ship)) {
            return false;
        }
        BattleObjectiveAPI obj = div.targetObjective;
        if (obj == null || obj.getLocation() == null || obj.getOwner() == div.side) {
            return false;
        }
        if (ship.getFluxLevel() >= 0.84f) {
            return false;
        }
        if (ship.getFluxTracker() != null && ship.getFluxTracker().isOverloadedOrVenting()) {
            return false;
        }
        if (!DivisionCommanderAI.isDesignatedObjectiveCapper(engine, div, ship)) {
            return false;
        }
        Vector2f objLoc = obj.getLocation();
        float distToObj = DivisionCommanderAI.distance(ship.getLocation(), objLoc);
        float stopDist = CombatPhysicsProfile.computeShipMaxStoppingDistance(ship);
        float engageCaptureRadius = Math.max(1450f, stopDist * 1.45f + 420f);
        if (!div.underDirectObjectiveOrder && distToObj > engageCaptureRadius) {
            return false;
        }
        if (distToObj > 240f) {
            ShipAPI blockingFriendly = ShipSystemCoordinator.findImminentFriendlyInForwardPath(
                    engine, ship, div.members, resolveFriendlyBattleGroup(ship), 360f);
            if (blockingFriendly != null) {
                return false;
            }
        }

        Vector2f helmGoal = (div.hasRouteWaypoint && distToObj > 1250f && div.routeWaypoint != null)
                ? div.routeWaypoint
                : objLoc;
        float distToGoal = DivisionCommanderAI.distance(ship.getLocation(), helmGoal);

        if (flags != null) {
            flags.unsetFlag(AIFlags.BACK_OFF);
            if (div.isAssaultObjectiveOrder() || (!hasActiveNegationVeto(div) && ship.getFluxLevel() < 0.56f)) {
                setFlagSafe(flags, AIFlags.DO_NOT_BACK_OFF, 0.50f);
            }
            setFlagSafe(flags, AIFlags.DO_NOT_PURSUE, 0.50f);
            setFlagSafe(flags, AIFlags.CAMP_LOCATION, 0.50f, helmGoal);
            setFlagSafe(flags, AIFlags.MOVEMENT_DEST, 0.50f, helmGoal);
        }
        steerShipHelmOntoObjectivePoint(ship, helmGoal, distToGoal, distToObj);
        return true;
    }

    /**
     * Closed-loop Newtonian helm controller for objective capture pads ({@code TAKE_AND_HOLD}).
     *
     * <p>Replaces hardcoded {@code 240u}/{@code 500u} braking gates with true {@code v_close^2 / (2 * decel)}
     * glide-slope braking, lateral-drift damping, and forward-burst system lockout inside the braking envelope
     * so high-speed frigates settle cleanly inside the capture circle on their first pass without overshooting.
     */
    public static void steerShipHelmOntoObjectivePoint(
            ShipAPI ship,
            Vector2f helmGoal,
            float distToGoal,
            float distToObj) {
        if (ship == null || helmGoal == null || ship.getLocation() == null) {
            return;
        }
        if (isSurvivalBreakOffActive(ship) || isIsolatedCaptainRescueActive(ship) || isBearingHoldActive(ship)) {
            return;
        }
        if (ship.getFluxTracker() != null && ship.getFluxTracker().isOverloadedOrVenting()) {
            return;
        }
        Vector2f sLoc = ship.getLocation();
        Vector2f vel = ship.getVelocity();
        float vx = (vel != null) ? vel.x : 0f;
        float vy = (vel != null) ? vel.y : 0f;
        float spd = (float) Math.sqrt(vx * vx + vy * vy);
        float decel = Math.max(20f, ship.getDeceleration());

        // Phase A: Parked inside the Control Point capture pad (<= 340u of objective center and <= 220u of slot).
        // Kill residual velocity so the ship holds station on the pad while leaving facing and combat systems free!
        if (distToObj <= 340f && distToGoal <= 220f) {
            if (hasForwardBurstMobilitySystem(ship)) {
                ship.blockCommandForOneFrame(ShipCommand.USE_SYSTEM);
            }
            float dx = helmGoal.x - sLoc.x;
            float dy = helmGoal.y - sLoc.y;
            float outVel = (distToGoal > 1f) ? (-(dx * vx + dy * vy) / distToGoal) : 0f;
            if (spd > 24f || outVel > 5f) {
                ship.blockCommandForOneFrame(ShipCommand.ACCELERATE);
                ship.blockCommandForOneFrame(ShipCommand.ACCELERATE_BACKWARDS);
                ship.blockCommandForOneFrame(ShipCommand.STRAFE_LEFT);
                ship.blockCommandForOneFrame(ShipCommand.STRAFE_RIGHT);
                ship.giveCommand(ShipCommand.DECELERATE, null, 0);
            }
            return;
        }

        float dx = helmGoal.x - sLoc.x;
        float dy = helmGoal.y - sLoc.y;
        float exactDist = (float) Math.sqrt(dx * dx + dy * dy);
        if (exactDist < 5f) {
            if (spd > 15f) {
                ship.blockCommandForOneFrame(ShipCommand.ACCELERATE);
                ship.giveCommand(ShipCommand.DECELERATE, null, 0);
            }
            return;
        }
        float invD = 1.0f / exactDist;
        float ux = dx * invD;
        float uy = dy * invD;

        // Decompose velocity into closing speed toward helmGoal and sideways tangential drift
        float closingSpd = vx * ux + vy * uy;
        float latSpd = vx * (-uy) + vy * ux; // > 0 means drifting to port (+90 deg) of goal vector

        // Compute true Newtonian stopping distance along approach vector (with 0.78 safety margin + frame reaction pad)
        float posClose = Math.max(0f, closingSpd);
        float brakeDist = (posClose * posClose) / (2.0f * decel * 0.78f) + posClose * 0.22f;

        // Veto forward mobility bursts whenever within 1.4x braking distance + 380u of the capture pad!
        if (exactDist <= brakeDist * 1.40f + 380f || distToObj <= 650f) {
            if (hasForwardBurstMobilitySystem(ship)) {
                ship.blockCommandForOneFrame(ShipCommand.USE_SYSTEM);
            }
        }

        // Phase B: Inside Newtonian Braking Glide-Slope — bleed speed smoothly to settle <= 28 su/s on arrival!
        float targetGlideSpd = (float) Math.sqrt(2.0f * decel * 0.72f * Math.max(0f, exactDist - 85f));
        boolean mustBrake = (exactDist <= brakeDist + 95f && posClose > Math.max(28f, targetGlideSpd))
                || (distToObj <= 420f && exactDist <= 260f && spd > 38f);

        if (mustBrake) {
            ship.blockCommandForOneFrame(ShipCommand.ACCELERATE);
            ship.blockCommandForOneFrame(ShipCommand.ACCELERATE_BACKWARDS);
            ship.blockCommandForOneFrame(ShipCommand.STRAFE_LEFT);
            ship.blockCommandForOneFrame(ShipCommand.STRAFE_RIGHT);
            ship.giveCommand(ShipCommand.DECELERATE, null, 0);
            // Keep bow pointed toward pad while outside 360u so arrival settles inside the ring
            if (distToObj > 360f) {
                steerBowTowardUnitVector(ship, ux, uy);
            }
            return;
        }

        // Between 340u and 420u at low controlled speed, let BasicShipAI track nearby contesting enemies
        if (distToObj <= 420f && exactDist <= 240f && closingSpd >= -6f && spd <= 42f) {
            return;
        }

        // Phase C: Approach Cruise — turn bow onto lead-damped goal vector and thrust cleanly
        float facing = ship.getFacing();
        float fx = CombatPhysicsProfile.fastCosDeg(facing);
        float fy = CombatPhysicsProfile.fastSinDeg(facing);
        float cosErr = fx * ux + fy * uy;
        float sinErr = fx * uy - fy * ux; // > 0 => goal is CCW (TURN_LEFT) from current facing

        steerBowFromCrossDot(ship, cosErr, sinErr);
        ship.blockCommandForOneFrame(ShipCommand.ACCELERATE_BACKWARDS);

        if (cosErr >= 0.42f) { // within ~65 deg of goal
            ship.blockCommandForOneFrame(ShipCommand.DECELERATE);
            // Damp excessive sideways tangential drift so fast ships don't miss the pad into an orbit
            if (Math.abs(latSpd) > 38f && cosErr >= 0.82f) {
                if (latSpd > 0f) {
                    ship.blockCommandForOneFrame(ShipCommand.STRAFE_LEFT);
                    ship.giveCommand(ShipCommand.STRAFE_RIGHT, null, 0);
                } else {
                    ship.blockCommandForOneFrame(ShipCommand.STRAFE_RIGHT);
                    ship.giveCommand(ShipCommand.STRAFE_LEFT, null, 0);
                }
            } else {
                ship.blockCommandForOneFrame(ShipCommand.STRAFE_LEFT);
                ship.blockCommandForOneFrame(ShipCommand.STRAFE_RIGHT);
            }
            ship.giveCommand(ShipCommand.ACCELERATE, null, 0);
        } else {
            // Swinging bow around toward goal: block main forward thrust and strafe toward the goal
            ship.blockCommandForOneFrame(ShipCommand.ACCELERATE);
            if (sinErr > 0f) {
                ship.blockCommandForOneFrame(ShipCommand.STRAFE_RIGHT);
                ship.giveCommand(ShipCommand.STRAFE_LEFT, null, 0);
            } else {
                ship.blockCommandForOneFrame(ShipCommand.STRAFE_LEFT);
                ship.giveCommand(ShipCommand.STRAFE_RIGHT, null, 0);
            }
        }
    }

    private static void steerBowTowardUnitVector(ShipAPI ship, float ux, float uy) {
        float facing = ship.getFacing();
        float fx = CombatPhysicsProfile.fastCosDeg(facing);
        float fy = CombatPhysicsProfile.fastSinDeg(facing);
        steerBowFromCrossDot(ship, fx * ux + fy * uy, fx * uy - fy * ux);
    }

    private static void steerBowFromCrossDot(ShipAPI ship, float cosErr, float sinErr) {
        // 2.2 deg threshold: sin(2.2 deg) ~= 0.0384
        if (cosErr < 0.9992f || Math.abs(sinErr) > 0.0384f) {
            if (sinErr > 0f) {
                ship.blockCommandForOneFrame(ShipCommand.TURN_RIGHT);
                ship.giveCommand(ShipCommand.TURN_LEFT, null, 0);
            } else {
                ship.blockCommandForOneFrame(ShipCommand.TURN_LEFT);
                ship.giveCommand(ShipCommand.TURN_RIGHT, null, 0);
            }
        }
    }

    private static void applyStationSlotNewtonianBraking(
            CombatEngineAPI engine,
            ShipAPI ship,
            DivisionState div,
            ShipwideAIFlags flags,
            ShipSkillProfile skillProf,
            DivisionRammingMode ramMode) {
        if (flags == null || !CombatPhysicsProfile.hasExtremeInertia(ship)) {
            return;
        }
        boolean negationVeto = hasActiveNegationVeto(div);
        if (div.currentIntent == DivisionIntentType.RUN_THE_GAUNTLET
                || (!negationVeto && (div.currentIntent == DivisionIntentType.PRESS_HOME
                || (skillProf != null && skillProf.isDesignedToRam && ramMode != DivisionRammingMode.OFF)))) {
            return;
        }
        Vector2f vel = ship.getVelocity();
        Vector2f loc = ship.getLocation();
        if (vel == null || loc == null) return;
        float spd = (float) Math.sqrt(vel.x * vel.x + vel.y * vel.y);
        if (spd < 45f) return;

        float decel = Math.max(10f, ship.getDeceleration());
        Object campObj = flags.getCustom(AIFlags.CAMP_LOCATION);
        if (campObj instanceof Vector2f && !flags.hasFlag(AIFlags.RUN_QUICKLY)) {
            Vector2f camp = (Vector2f) campObj;
            float dx = camp.x - loc.x;
            float dy = camp.y - loc.y;
            float dist = (float) Math.sqrt(dx * dx + dy * dy);

            // Never brake to a dead stop at an intermediate rolling formation carrot (`slotPos`) while the division's
            // actual `stationPoint` is still far uprange beyond Newtonian stopping distance!
            if (div.currentIntent != DivisionIntentType.CLOSE_UP
                    && div.currentIntent != DivisionIntentType.HOLD_IN_RESERVE
                    && (div.stationPoint.x != 0f || div.stationPoint.y != 0f)) {
                float gdx = div.stationPoint.x - loc.x;
                float gdy = div.stationPoint.y - loc.y;
                float divGoalDist = (float) Math.sqrt(gdx * gdx + gdy * gdy);
                float fullStopHorizon = (spd * spd) / (2f * decel * 0.65f) + 420f;
                if (divGoalDist > Math.max(1350f, fullStopHorizon) && (dx * gdx + dy * gdy) > 0f) {
                    return;
                }
            }

            // Subtract moving reference-frame velocity (`v_anchor`) when station-keeping on a moving friendly anchor
            // (screening/reinforcing a friendly division, or wingman forming up on a moving flagship) so screeners
            // and wingmen match the anchor's velocity smoothly instead of overshooting OR braking below march speed!
            float anchorVx = 0f;
            float anchorVy = 0f;
            ShipAPI refAnchor = null;
            if ((div.currentIntent == DivisionIntentType.TAKE_SCREENING_STATION
                    || div.currentIntent == DivisionIntentType.REINFORCE_DIVISION)
                    && div.targetFriendlyDivision != null
                    && div.targetFriendlyDivision.flagship != null
                    && div.targetFriendlyDivision.flagship.isAlive()) {
                refAnchor = div.targetFriendlyDivision.flagship;
            } else if (div.flagship != null && div.flagship != ship && div.flagship.isAlive()
                    && div.currentIntent != DivisionIntentType.TAKE_AND_HOLD
                    && div.currentIntent != DivisionIntentType.HOLD_IN_RESERVE
                    && !(div.detachedStragglerIds != null && div.detachedStragglerIds.contains(div.flagship.getId()))
                    && !((div.underDirectObjectiveOrder || div.underDirectWaypointOrder)
                            && OtcAI.isPlayerManuallyPiloting(engine, div.flagship))) {
                refAnchor = div.flagship;
            }
            if (refAnchor != null && refAnchor.getVelocity() != null) {
                anchorVx = refAnchor.getVelocity().x;
                anchorVy = refAnchor.getVelocity().y;
            }
            float relVx = vel.x - anchorVx;
            float relVy = vel.y - anchorVy;
            float relSpd = (float) Math.sqrt(relVx * relVx + relVy * relVy);

            if (dist <= 135f) {
                float outVel = (dist > 1f) ? (-(dx * relVx + dy * relVy) / dist) : 0f;
                if (relSpd > 12f && outVel > 3f) {
                    ship.blockCommandForOneFrame(ShipCommand.ACCELERATE);
                    ship.giveCommand(ShipCommand.DECELERATE, null, 0);
                    return;
                }
            } else if (dist < 4200f) {
                float closingSpd = (relVx * dx + relVy * dy) / dist;
                if (closingSpd > 16f) {
                    // Continuous Newtonian arrival glide-slope (no mid-brake cutoff cliff -> zero figure-8 slot orbiting!)
                    float brakeDist = (closingSpd * closingSpd) / (2f * decel * 0.68f) + closingSpd * 0.22f;
                    float targetGlideSpd = (float) Math.sqrt(2.0f * decel * 0.62f * Math.max(0f, dist - 45f));
                    if (dist <= brakeDist + 95f && closingSpd > Math.max(16f, targetGlideSpd)) {
                        ship.blockCommandForOneFrame(ShipCommand.ACCELERATE);
                        ship.giveCommand(ShipCommand.DECELERATE, null, 0);
                        return;
                    }
                }
            }
        }

        // Prevent high-inertia battleline hulls with DO_NOT_PURSUE from sliding inside enemy point-blank range
        ShipAPI focusEnemy = (div.targetEnemyDivision != null) ? div.targetEnemyDivision.flagship : ship.getShipTarget();
        if (focusEnemy != null && focusEnemy.isAlive() && focusEnemy.getLocation() != null
                && flags.hasFlag(AIFlags.DO_NOT_PURSUE)) {
            float edx = focusEnemy.getLocation().x - loc.x;
            float edy = focusEnemy.getLocation().y - loc.y;
            float eDist = (float) Math.sqrt(edx * edx + edy * edy);
            if (eDist > 40f) {
                float closingEnemy = (vel.x * edx + vel.y * edy) / eDist;
                if (closingEnemy > 42f) {
                    float stopTowardEnemy = (closingEnemy * closingEnemy) / (2f * decel);
                    float holdFloor = Math.max(450f, div.standoffRange * 0.78f);
                    if (eDist - stopTowardEnemy < holdFloor) {
                        ship.blockCommandForOneFrame(ShipCommand.ACCELERATE);
                        ship.giveCommand(ShipCommand.DECELERATE, null, 0);
                    }
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // Discipline 2: Mobility System Overshoot Veto & Post-Burn Overspeed Damping
    // -------------------------------------------------------------------------

    private static void applyMobilitySystemDiscipline(
            CombatEngineAPI engine,
            ShipAPI ship,
            DivisionState div,
            BattleGroupState enemyGroup,
            ShipwideAIFlags flags,
            ShipSkillProfile skillProf,
            DivisionRammingMode ramMode,
            boolean onObjectiveApproach) {
        ShipSystemAPI sys = ship.getSystem();
        if (sys == null || skillProf == null) {
            return;
        }
        boolean isForwardBurst = skillProf.category != null && skillProf.category.isLinearVector();
        if (!isForwardBurst) {
            return;
        }
        boolean negationVeto = hasActiveNegationVeto(div);
        boolean aggressiveChargeAllowed = div.currentIntent == DivisionIntentType.RUN_THE_GAUNTLET
                || (!negationVeto && (div.currentIntent == DivisionIntentType.PRESS_HOME
                || (skillProf.isDesignedToRam && ramMode != DivisionRammingMode.OFF)));
        if (aggressiveChargeAllowed) {
            return;
        }

        Vector2f loc = ship.getLocation();
        Vector2f vel = ship.getVelocity();
        if (loc == null || vel == null) return;
        float spd = (float) Math.sqrt(vel.x * vel.x + vel.y * vel.y);
        float maxSpd = Math.max(40f, ship.getMaxSpeed());
        float decel = Math.max(15f, ship.getDeceleration());

        // A. Post-Burn Overspeed Damping ("Rocket Sled" recovery when post-system engine slowdown is absent):
        // If the mobility system has finished firing (`!isActive && !isChargeup`) yet the hull is still hurtling
        // above 1.15x normal maxSpeed toward enemies inside its stopping + standoff envelope, brake immediately!
        if (!sys.isActive() && !sys.isChargeup() && spd > maxSpd * 1.15f) {
            ShipAPI nearestEnemy = CombatPhysicsProfile.findNearestEnemyWarship(engine, ship, 5500f);
            if (nearestEnemy != null && nearestEnemy.getLocation() != null) {
                float edx = nearestEnemy.getLocation().x - loc.x;
                float edy = nearestEnemy.getLocation().y - loc.y;
                float eDist = (float) Math.sqrt(edx * edx + edy * edy);
                if (eDist > 20f) {
                    float vToward = (vel.x * edx + vel.y * edy) / eDist;
                    float stopD = (spd * spd) / (2f * decel);
                    float safeFloor = Math.max(500f, div.standoffRange * 0.85f);
                    if (vToward > 35f && eDist <= safeFloor + stopD * 0.95f) {
                        ship.blockCommandForOneFrame(ShipCommand.ACCELERATE);
                        ship.giveCommand(ShipCommand.DECELERATE, null, 0);
                        stampCaptainMobilityVeto(engine, ship);
                    }
                }
            }
        }

        // B. Pre-Activation Forward Burst Veto:
        // If the system is ready (not yet active) and the ship's bow is pointed into an enemy formation where
        // post-burst momentum (`max(spd, maxSpd * 1.75)`) cannot stop before breaching safe standoff — OR the ship is
        // already holding station near its TAKE_AND_HOLD slot/objective — veto USE_SYSTEM!
        if (!sys.isActive() && !sys.isChargeup() && !onObjectiveApproach) {
            if (div.currentIntent == DivisionIntentType.TAKE_AND_HOLD
                    && (flags == null || !flags.hasFlag(AIFlags.RUN_QUICKLY))) {
                Vector2f holdAnchor = (flags != null && flags.getCustom(AIFlags.CAMP_LOCATION) instanceof Vector2f)
                        ? (Vector2f) flags.getCustom(AIFlags.CAMP_LOCATION)
                        : div.stationPoint;
                if (holdAnchor != null && (holdAnchor.x != 0f || holdAnchor.y != 0f
                        || div.targetObjective != null || div.activeWaypoint != null)) {
                    float projectedBurstSpd = Math.max(spd + 160f, maxSpd * 1.70f);
                    float projectedStop = (projectedBurstSpd * projectedBurstSpd) / (2f * decel);
                    float distToHold = DivisionCommanderAI.distance(loc, holdAnchor);
                    if (distToHold <= Math.max(820f, projectedStop * 1.15f + 320f)) {
                        ship.blockCommandForOneFrame(ShipCommand.USE_SYSTEM);
                        stampCaptainMobilityVeto(engine, ship);
                        return;
                    }
                }
            }
            boolean extracting = div.currentIntent == DivisionIntentType.HAUL_OUT_TO_VENT
                    || div.currentIntent == DivisionIntentType.BREAK_OFF_AND_RETIRE
                    || negationVeto
                    || isBearingHoldActive(ship)
                    || (flags != null && flags.hasFlag(AIFlags.BACK_OFF));
            ShipAPI nearestEnemy = CombatPhysicsProfile.findNearestEnemyWarship(engine, ship, 5500f);
            if (nearestEnemy != null && nearestEnemy.getLocation() != null) {
                float edx = nearestEnemy.getLocation().x - loc.x;
                float edy = nearestEnemy.getLocation().y - loc.y;
                float eDist = (float) Math.sqrt(edx * edx + edy * edy);
                if (eDist > 20f) {
                    float facing = ship.getFacing();
                    float fx = CombatPhysicsProfile.fastCosDeg(facing);
                    float fy = CombatPhysicsProfile.fastSinDeg(facing);
                    float bowDotEnemy = (fx * edx + fy * edy) / eDist;
                    if (extracting) {
                        // While retreating/venting, never fire a forward burst TOWARD the enemy!
                        if (bowDotEnemy > 0.25f) {
                            ship.blockCommandForOneFrame(ShipCommand.USE_SYSTEM);
                            stampCaptainMobilityVeto(engine, ship);
                        }
                    } else if (bowDotEnemy > 0.45f) {
                        boolean sysReady = (sys == null) || (sys.getCooldownRemaining() <= 0.05f && !sys.isOutOfAmmo());
                        boolean chargeIntent = (div.currentIntent == DivisionIntentType.PRESS_HOME
                                || div.currentIntent == DivisionIntentType.TOT_ALPHA_STRIKE
                                || div.currentIntent == DivisionIntentType.GIVE_GENERAL_CHASE);
                        boolean killWindowBurstAllowed = false;
                        if (div.killWindowActive
                                && div.killWindowTarget != null
                                && div.killWindowTarget.isAlive()
                                && !div.killWindowTarget.isHulk()
                                && div.killWindowTarget.getLocation() != null
                                && div.killWindowExposureRisk < 0.55f
                                && ship.getFluxLevel() < 0.58f) {
                            float kwDx = div.killWindowTarget.getLocation().x - loc.x;
                            float kwDy = div.killWindowTarget.getLocation().y - loc.y;
                            float kwDist = (float) Math.sqrt(kwDx * kwDx + kwDy * kwDy);
                            if (kwDist > 20f) {
                                float kwDot = (fx * kwDx + fy * kwDy) / kwDist;
                                float ownReach = BattlefieldFirepowerEvaluator.resolveShipDirectFireReach(ship, div);
                                float kwEdge = Math.max(0f, kwDist - ship.getCollisionRadius() - div.killWindowTarget.getCollisionRadius());
                                if (kwDot > 0.65f && kwEdge > Math.max(340f, ownReach * 0.76f)) {
                                    killWindowBurstAllowed = true;
                                }
                            }
                        }
                        if (sysReady && !killWindowBurstAllowed && !(chargeIntent && ship.getFluxLevel() < 0.50f)) {
                            // Spec 01 C2-INV-32: Calibrate Burn Drive overshoot veto by hull agility class so slow
                            // armored capitals (45-95 su/s Onslaught/Legion/Enforcer) aren't falsely vetoed at
                            // 1,500-2,600u at low flux, while fast cruisers retain full stopping-distance safety.
                            boolean slowArmoredBurnHull = (maxSpd <= 95f);
                            float projectedBurstSpd = slowArmoredBurnHull
                                    ? Math.min(maxSpd + 145f, Math.max(spd + 115f, maxSpd * 2.15f))
                                    : Math.max(spd + 160f, maxSpd * 1.70f);
                            float projectedStop = (projectedBurstSpd * projectedBurstSpd) / (2f * decel);
                            float standoffFloor = Math.max(520f, div.standoffRange * 0.82f);
                            float stopPad = slowArmoredBurnHull
                                    ? Math.min(520f, projectedStop * 0.42f)
                                    : (projectedStop * 0.90f);
                            boolean slowHullNeedsVeto = !slowArmoredBurnHull
                                    || ship.getFluxLevel() >= 0.48f
                                    || eDist <= standoffFloor * 1.04f;
                            if (slowHullNeedsVeto && eDist <= standoffFloor + stopPad) {
                                ship.blockCommandForOneFrame(ShipCommand.USE_SYSTEM);
                                stampCaptainMobilityVeto(engine, ship);
                            }
                        }
                    }
                }
            }
        }
    }

    private static boolean hasForwardBurstMobilitySystem(ShipAPI ship) {
        ShipSkillProfile p = ShipSystemCoordinator.getSkillProfile(ship);
        return p != null && p.category != null && p.category.isLinearVector();
    }

    // -------------------------------------------------------------------------
    // Discipline 3: Extended-Range Suicidal Vent Veto & Early Shielded Backoff
    // -------------------------------------------------------------------------

    private static final float[] POCKET_UX_SCRATCH = new float[12];
    private static final float[] POCKET_UY_SCRATCH = new float[12];

    /**
     * Spec 01 C2-INV-37 Wave 3.2: Enforces active OTC Command-by-Negation vetoes ({@code div.activeNegationVetoTag})
     * at the L4 Ship Captain layer by suppressing offensive close-in/pursuit flags ({@code HARASS_MOVE_IN},
     * {@code PURSUING}, {@code DO_NOT_BACK_OFF}) and asserting {@code DO_NOT_PURSUE}. Never suppresses
     * self-preservation ({@code SurvivalBreakOff}, {@code IsolatedRescue}, {@code BearingHold}, shields, or venting).
     */
    private static void applyNegationVetoCaptainFlags(
            CombatEngineAPI engine,
            ShipAPI ship,
            DivisionState div,
            ShipwideAIFlags flags) {
        if (ship == null || div == null || flags == null || ship.isFighter() || ship.isRetreating()) {
            return;
        }
        if (!hasActiveNegationVeto(div)) {
            return;
        }
        if (div.currentIntent == DivisionIntentType.RUN_THE_GAUNTLET) {
            return;
        }
        BattleGroupState myGroup = resolveFriendlyBattleGroup(ship);
        if (OtcAI.isFullAssaultActive(engine, myGroup)) {
            return;
        }
        flags.unsetFlag(AIFlags.HARASS_MOVE_IN);
        flags.unsetFlag(AIFlags.PURSUING);
        flags.unsetFlag(AIFlags.DO_NOT_BACK_OFF);
        setFlagSafe(flags, AIFlags.DO_NOT_PURSUE, 0.35f);
    }

    /**
     * 60 Hz Ship Captain Pocket-Entry & Anti-Overextension Helm Veto (active at ALL weapon scales,
     * including 1.0x Vanilla; zero {@code Math.sin/cos/atan2/pow} {@code CallLeafNoFP} nodes, zero allocations).
     *
     * <p>Enforces the individual Ship Captain's officer personality ({@code ship.getCaptain()}, default {@code Steady})
     * and TSFC counter-attack survival horizon when {@code BasicShipAI} attempts to accelerate or fire mobility jets
     * (including {@code OMNI_AGILITY_JETS} like {@code maneuveringjets}) into a multi-bearing L/U enemy crossfire pocket
     * or past standoff when {@code DO_NOT_PURSUE} is ordered.
     */
    private static void applyPocketAndPursuitCaptainVeto(
            CombatEngineAPI engine,
            ShipAPI ship,
            DivisionState div,
            ShipwideAIFlags flags,
            ShipSkillProfile skillProf,
            DivisionRammingMode ramMode) {
        if (engine == null || ship == null || div == null || flags == null || ship.isFighter()) {
            return;
        }
        boolean negationVeto = hasActiveNegationVeto(div);
        // Only govern active enemy-engagement intents (never brake friendly-escort screeners, objective cappers, or extraction sprints)
        DivisionIntentType curIntent = div.currentIntent;
        boolean enemyEngagementIntent = curIntent == DivisionIntentType.CLOSE_AND_ENGAGE
                || curIntent == DivisionIntentType.FORM_LINE_AND_FIX
                || curIntent == DivisionIntentType.WORK_FLANK
                || curIntent == DivisionIntentType.TOT_ALPHA_STRIKE
                || curIntent == DivisionIntentType.TOT_MISSILE_STRIKE
                || curIntent == DivisionIntentType.HARASSING_MISSILE_ATTACK
                || (negationVeto && (curIntent == DivisionIntentType.PRESS_HOME
                || curIntent == DivisionIntentType.GIVE_GENERAL_CHASE));
        if (!enemyEngagementIntent) {
            return;
        }
        if (ship.getMaxHitpoints() <= 1f && ship.getFluxTracker() == null) {
            return;
        }
        BattleGroupState myGroup = resolveFriendlyBattleGroup(ship);
        if (OtcAI.isFullAssaultActive(engine, myGroup)
                || div.isEliminateEnemyOrder()
                || div.isAssaultObjectiveOrder()
                || (!negationVeto && skillProf != null && skillProf.isDesignedToRam && ramMode != DivisionRammingMode.OFF)) {
            return;
        }
        PermanentDivisionManager.DivisionMissionType activeM =
                DivisionCommanderAI.resolveActiveMission(div, engine.getTotalElapsedTime(false));
        boolean orderedCloseStrike = !negationVeto && (curIntent == DivisionIntentType.TOT_ALPHA_STRIKE
                || activeM == PermanentDivisionManager.DivisionMissionType.CLOSE_ACTION);
        boolean standoffPosture = negationVeto
                || activeM == PermanentDivisionManager.DivisionMissionType.STANDOFF_ENGAGEMENT
                || activeM == PermanentDivisionManager.DivisionMissionType.CARRIER_STANDOFF
                || activeM == PermanentDivisionManager.DivisionMissionType.SCOUTING
                || curIntent == DivisionIntentType.TOT_MISSILE_STRIKE
                || curIntent == DivisionIntentType.HARASSING_MISSILE_ATTACK;
        com.fs.starfarer.api.characters.PersonAPI cap = ship.getCaptain();
        boolean unofficeredOrAutomated = cap == null || cap.isDefault();
        float effBias = (unofficeredOrAutomated && orderedCloseStrike && div.commander != null)
                ? div.commander.aggressionBias
                : BattlefieldFirepowerEvaluator.resolveEffectivePursuitAggression(ship, div, standoffPosture);
        if (negationVeto && effBias > 1.00f) {
            effBias = 1.00f;
        }
        // Reckless / Fearless captains keep full autonomous aggression at the helm (unless under OTC negation veto)
        if (!negationVeto && effBias > 1.40f) {
            return;
        }

        Vector2f loc = ship.getLocation();
        Vector2f vel = ship.getVelocity();
        if (loc == null || vel == null) return;
        float vx = vel.x;
        float vy = vel.y;
        float spdSq = vx * vx + vy * vy;
        if (spdSq < 18f * 18f) {
            return;
        }
        float spd = (float) Math.sqrt(spdSq);
        // Spec 01 C2-INV-26: Newtonian stopping-horizon lookahead P_stop = x + v * (|v|/a_decel + t_react)
        float decel = Math.max(18f, ship.getDeceleration());
        float reactSec = (skillProf != null && skillProf.category != null && skillProf.category.isLinearVector())
                ? 1.15f
                : 0.65f;
        float stopHorizonSec = Math.max(0.85f, Math.min(3.0f, (spd / decel) + reactSec));
        float lookX = loc.x + vx * stopHorizonSec;
        float lookY = loc.y + vy * stopHorizonSec;

        float wScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        float maxScanDist = 2350f * wScale;
        float maxScanSq = maxScanDist * maxScanDist;

        List<ShipAPI> allShips = engine.getShips();
        if (allShips == null) return;
        int myOwner = ship.getOwner();
        int divAliveCount = Math.max(1, div.countAliveMembers());
        float sharedTargetFactor = Math.max(0.38f, Math.min(1.0f, 1.0f / (float) Math.sqrt((float) divAliveCount)));

        int threatCount = 0;
        float sumTx = 0f;
        float sumTy = 0f;
        float estIncomingDps = 0f;
        float minEnemyDist = Float.MAX_VALUE;
        float nearestCurrentEnemyDist = Float.MAX_VALUE;

        for (int i = 0, n = allShips.size(); i < n; i++) {
            ShipAPI es = allShips.get(i);
            if (es == null || es == ship || es.getOwner() == myOwner || es.isFighter() || !es.isAlive() || es.isHulk()) {
                continue;
            }
            if (es.isRetreating() || DivisionState.isShipUnable(es)) continue;
            if (!OtcAI.isShipVisibleToSide(engine, myOwner, es)) continue;
            Vector2f eLoc = es.getLocation();
            if (eLoc == null) continue;

            float curDx = eLoc.x - loc.x;
            float curDy = eLoc.y - loc.y;
            float curDist = (float) Math.sqrt(curDx * curDx + curDy * curDy);
            if (curDist < nearestCurrentEnemyDist) {
                nearestCurrentEnemyDist = curDist;
            }

            float dx = eLoc.x - lookX;
            float dy = eLoc.y - lookY;
            float dSq = dx * dx + dy * dy;
            if (dSq > maxScanSq || dSq < 1f) continue;

            BattlefieldFirepowerEvaluator.ShipFirepowerRose rose = BattlefieldFirepowerEvaluator.getShipRose(es);
            float rawBearingDps = BattlefieldFirepowerEvaluator.sampleBearingThreatDpsAtPoint(es, rose, lookX, lookY);
            if (rawBearingDps < 14f) continue;

            float d = (float) Math.sqrt(dSq);
            if (d < minEnemyDist) {
                minEnemyDist = d;
            }
            float invD = 1.0f / d;
            float ux = dx * invD;
            float uy = dy * invD;

            // TSFC Firepower Concentration vs Dispersion: full weight when enemy targets this ship; shared across
            // the local friendly formation when enemy is engaging a different friendly hull or unallocated.
            ShipAPI eTarget = es.getShipTarget();
            float targetShare;
            if (eTarget == ship) {
                targetShare = 1.0f;
            } else if (eTarget != null && eTarget.isAlive() && eTarget.getOwner() == myOwner) {
                targetShare = Math.min(0.65f, sharedTargetFactor);
            } else {
                targetShare = sharedTargetFactor;
            }

            estIncomingDps += rawBearingDps * targetShare;
            sumTx += ux * rawBearingDps;
            sumTy += uy * rawBearingDps;
            if (threatCount < POCKET_UX_SCRATCH.length) {
                POCKET_UX_SCRATCH[threatCount] = ux;
                POCKET_UY_SCRATCH[threatCount] = uy;
                threatCount++;
            }
        }

        if (threatCount == 0 || estIncomingDps < 35f) {
            return;
        }

        // Pure dot-product pairwise bearing spread: cos(theta) = u_a . u_b
        //   cos <  0.17 => > 80 deg (L-shaped crossfire)
        //   cos < -0.25 => > 105 deg (U-shaped pocket)
        float minPairCos = 1.0f;
        for (int a = 0; a < threatCount; a++) {
            for (int b = a + 1; b < threatCount; b++) {
                float c = POCKET_UX_SCRATCH[a] * POCKET_UX_SCRATCH[b] + POCKET_UY_SCRATCH[a] * POCKET_UY_SCRATCH[b];
                if (c < minPairCos) {
                    minPairCos = c;
                }
            }
        }

        float shieldArc = BattlefieldFirepowerEvaluator.computeShipShieldArcForEval(ship);
        float shieldVuln = 1.0f + Math.max(0f, (240f - Math.max(60f, Math.min(360f, shieldArc))) / 150f);
        float crossfireMult = (minPairCos < -0.25f)
                ? (1.0f + 1.45f * shieldVuln)
                : ((minPairCos < 0.17f) ? (1.0f + 0.80f * shieldVuln) : 1.0f);
        float effDanger = estIncomingDps * crossfireMult;

        float bufEhp = BattlefieldFirepowerEvaluator.computeShipPursuitSurvivalBuffer(ship, effBias);
        float tEsc = BattlefieldFirepowerEvaluator.computeShipEscapeHorizonSeconds(ship, standoffPosture);
        float minHMult = (effBias <= 0.82f) ? 2.40f : (effBias <= 1.12f ? (standoffPosture ? 1.90f : 1.50f) : 1.15f);
        float maxAllowedCos = (effBias <= 0.82f) ? 0.25f : (effBias <= 1.12f ? (standoffPosture ? 0.12f : -0.10f) : -0.35f);

        boolean severeCrossfirePocket = threatCount >= 2
                && minPairCos < maxAllowedCos
                && effDanger >= Math.max(180f, bufEhp * 0.12f)
                && (divAliveCount <= 1
                || minPairCos < -0.25f
                || div.localForceRatio < 0.85f
                || ship.getFluxLevel() >= 0.44f);
        boolean survivalHorizonViolated = (effDanger * minHMult * tEsc) > bufEhp
                && (threatCount >= 2 || standoffPosture)
                && div.localForceRatio < (effBias <= 1.12f ? 1.35f : 1.10f);

        // Spec 01 C2-INV-26 / C2-INV-37 Wave 3.2: Without multi-bearing crossfire (minPairCos >= 0.08, single forward shield sector),
        // fresh healthy warships (flux < 52%, hull >= 65%, even local force ratio) must NEVER trigger a frontal
        // BACK_OFF veto merely upon entering their own gun range in a peer battle-line engagement.
        float ownCombatReach = BattlefieldFirepowerEvaluator.resolveShipDirectFireReach(ship, div);
        float ownAllGunsBand = ownCombatReach * 0.82f;
        boolean hasMultiBearingCrossfire = threatCount >= 2 && minPairCos < 0.08f;
        boolean shipPressuredForFrontalVeto = ship.getFluxLevel() >= 0.52f
                || ship.getHullLevel() < 0.65f
                || div.localForceRatio < 0.72f
                || divAliveCount <= 1;
        boolean frontalOrCrossfireOvercommit = survivalHorizonViolated
                && (hasMultiBearingCrossfire
                || (standoffPosture && (ship.getFluxLevel() >= 0.42f || (nearestCurrentEnemyDist <= ownAllGunsBand * 0.82f && shipPressuredForFrontalVeto)))
                || (nearestCurrentEnemyDist <= ownAllGunsBand && shipPressuredForFrontalVeto && (!orderedCloseStrike || ship.getFluxLevel() >= 0.58f)));
        boolean violatingStandoffDoNotPursue = standoffPosture
                && flags.hasFlag(AIFlags.DO_NOT_PURSUE)
                && minEnemyDist < div.standoffRange * ((ship.getFluxLevel() >= 0.42f) ? 0.88f : 0.62f);

        if (!severeCrossfirePocket && !frontalOrCrossfireOvercommit && !violatingStandoffDoNotPursue) {
            return;
        }

        float sumLen = (float) Math.sqrt(sumTx * sumTx + sumTy * sumTy);
        float pocketDirX;
        float pocketDirY;
        if (sumLen > 1f) {
            pocketDirX = sumTx / sumLen;
            pocketDirY = sumTy / sumLen;
        } else {
            pocketDirX = POCKET_UX_SCRATCH[0];
            pocketDirY = POCKET_UY_SCRATCH[0];
        }

        // Only veto when the ship is actually moving INTO the enemy pocket / gunline (`vIntoPocket > 16 su/s`),
        // never interfering when the ship is already backing away or sliding laterally out of the pocket!
        float vIntoPocket = vx * pocketDirX + vy * pocketDirY;
        if (vIntoPocket <= 16f) {
            return;
        }

        flags.unsetFlag(AIFlags.HARASS_MOVE_IN);
        flags.unsetFlag(AIFlags.PURSUING);
        flags.unsetFlag(AIFlags.DO_NOT_BACK_OFF);
        setFlagSafe(flags, AIFlags.DO_NOT_PURSUE, 0.45f);
        setFlagSafe(flags, AIFlags.BACK_OFF, 0.45f);

        float facing = ship.getFacing();
        float fx = CombatPhysicsProfile.fastCosDeg(facing);
        float fy = CombatPhysicsProfile.fastSinDeg(facing);
        float bowDotPocket = fx * pocketDirX + fy * pocketDirY;

        if (bowDotPocket > 0.25f) {
            ship.blockCommandForOneFrame(ShipCommand.ACCELERATE);
            // Also block Maneuvering Jets / Linear Thrust from catapulting the hull deeper into the U-pocket!
            if (skillProf != null
                    && (skillProf.category == ShipSkillCategory.OMNI_AGILITY_JETS
                            || (skillProf.category != null && skillProf.category.isLinearVector()))
                    && (ship.getSystem() == null || !ship.getSystem().isActive())) {
                ship.blockCommandForOneFrame(ShipCommand.USE_SYSTEM);
            }
            ship.giveCommand(ShipCommand.DECELERATE, null, 0);
            stampCaptainMobilityVeto(engine, ship);
        }
    }

    private static void applySurvivalAndVentDiscipline(
            CombatEngineAPI engine,
            ShipAPI ship,
            DivisionState div,
            BattleGroupState enemyGroup,
            ShipwideAIFlags flags,
            ShipSkillProfile skillProf,
            DivisionRammingMode ramMode) {
        if (ship.getFluxTracker() != null && ship.getFluxTracker().isOverloadedOrVenting()) {
            return;
        }
        float wScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        if (wScale <= 1.25f && !CombatPhysicsProfile.hasExtremeInertia(ship)) {
            return; // Preserve 100% vanilla vent/backoff thresholds at 1.0x physics
        }

        boolean hasActiveDefense = (ship.getShield() != null && ship.getShield().getType() != ShieldAPI.ShieldType.NONE)
                || ShipCapabilityProfile.hasTruePhaseCloak(ship);
        if (!hasActiveDefense) {
            return;
        }

        float flux = ship.getFluxLevel();
        boolean negationVeto = hasActiveNegationVeto(div);
        boolean allOutCharge = div.currentIntent == DivisionIntentType.RUN_THE_GAUNTLET
                || (!negationVeto && (div.currentIntent == DivisionIntentType.PRESS_HOME
                || (flags != null && flags.hasFlag(AIFlags.DO_NOT_BACK_OFF))
                || (skillProf != null && skillProf.isDesignedToRam && ramMode != DivisionRammingMode.OFF)));

        // Check if any alive enemy warship currently holds this ship inside its live non-PD weapon envelope
        boolean insideLiveEnemyFire = CombatPhysicsProfile.isInsideLiveEnemyGunEnvelope(engine, ship);
        if (!insideLiveEnemyFire) {
            return;
        }

        // A. Suicidal Open-Space Vent Veto:
        // Vanilla VentModule thinks >2,200u is safe to drop shields and vent; under 3,000-4,800u weapon scales,
        // venting in open enemy gun arcs below 88% flux gets cruisers/destroyers deleted instantly.
        if (flux < 0.88f && div.currentIntent != DivisionIntentType.HAUL_OUT_TO_VENT) {
            ship.blockCommandForOneFrame(ShipCommand.VENT_FLUX);
            stampCaptainVentVeto(engine, ship);
        }

        // B. Early Shielded Disengagement under Compressed Hull Speeds:
        // Begin backing out under shields at 65% flux (while 35% shield buffer remains) rather than waiting
        // until 80%+ flux when compressed cruiser/frigate speeds make disengagement impossible.
        if (!allOutCharge && flux >= 0.65f && flags != null) {
            setFlagSafe(flags, AIFlags.BACK_OFF, 0.35f);
            setFlagSafe(flags, AIFlags.DO_NOT_PURSUE, 0.35f);
            flags.unsetFlag(AIFlags.DO_NOT_BACK_OFF);
        }
    }

    // -------------------------------------------------------------------------
    // Discipline 3b: Captain's Survival Horizon Break-Off (Spec 01 C2-INV-16)
    // Time to death (measured intake) vs time to get clear (envelope depth, braking, speed), scaled by the
    // officer's personality. Runs under every division intent, because the division's own crisis test stands down
    // in endgame mop-up and attack intents assert DO_NOT_BACK_OFF over vanilla flux management.
    // -------------------------------------------------------------------------

    private static final float SURVIVAL_SAMPLE_SEC = 0.25f;
    private static final float SURVIVAL_EMA_TAU_SEC = 1.0f;
    private static final float SURVIVAL_MIN_HOLD_SEC = 2.5f;
    private static final float SURVIVAL_MIN_INTAKE_PER_SEC = 15f;
    private static final float SURVIVAL_ARMOR_ABSORB_MULT = 3.0f;
    static final float SURVIVAL_UNBOUNDED_SEC = 9999f;

    /** Per-ship measured-intake state: one allocation per ship per battle, none per frame (PERF-INV-02). */
    static final class SurvivalHorizonState {
        float lastSampleAt = -1f;
        float lastFlux;
        float lastHardFlux;
        float lastStructureHp;
        float lastArmorPool;
        float lastFacingArmorIntegrity = 1.0f;
        float lastArmorRelBearingDeg;
        boolean hasLastArmorRelBearing;
        float emaNetFluxRise;
        float emaHardFluxRise;
        float emaDirectLoss;
        boolean breakingOff;
        boolean exempt;
        float breakOffSince = -999f;
        float lastDepth;
        float lastTimeToDeath = SURVIVAL_UNBOUNDED_SEC;
        float lastTimeToEscape;
        float lastHorizonMult;
        float awayX;
        float awayY;
        boolean hasAwayVector;
        final Vector2f campScratch = new Vector2f();

        void reset() {
            lastSampleAt = -1f;
            lastFlux = 0f;
            lastHardFlux = 0f;
            lastStructureHp = 0f;
            lastArmorPool = 0f;
            lastFacingArmorIntegrity = 1.0f;
            lastArmorRelBearingDeg = 0f;
            hasLastArmorRelBearing = false;
            emaNetFluxRise = 0f;
            emaHardFluxRise = 0f;
            emaDirectLoss = 0f;
            breakingOff = false;
            exempt = false;
            breakOffSince = -999f;
            lastDepth = 0f;
            lastTimeToDeath = SURVIVAL_UNBOUNDED_SEC;
            lastTimeToEscape = 0f;
            lastHorizonMult = 0f;
            awayX = 0f;
            awayY = 0f;
            hasAwayVector = false;
        }
    }

    private static final WeakHashMap<ShipAPI, SurvivalHorizonState> SURVIVAL_STATE = new WeakHashMap<>();
    private static final float[] SURVIVAL_AWAY_SCRATCH = new float[2];

    /** True while {@code ship}'s captain holds a survival break-off (C2-INV-16). */
    public static boolean isSurvivalBreakOffActive(ShipAPI ship) {
        if (ship == null) return false;
        SurvivalHorizonState st = SURVIVAL_STATE.get(ship);
        return st != null && st.breakingOff;
    }

    /** Copies the last all-enemy TSFC escape unit vector for {@code ship} into {@code out[0..1]}; returns true if valid. */
    public static boolean getSurvivalEscapeVector(ShipAPI ship, float[] out) {
        if (ship == null || out == null || out.length < 2) return false;
        SurvivalHorizonState st = SURVIVAL_STATE.get(ship);
        if (st != null && st.hasAwayVector) {
            out[0] = st.awayX;
            out[1] = st.awayY;
            return true;
        }
        return false;
    }

    /** Last evaluated time to death in seconds ({@link #SURVIVAL_UNBOUNDED_SEC} when no lethal intake). */
    public static float getSurvivalTimeToDeath(ShipAPI ship) {
        SurvivalHorizonState st = (ship != null) ? SURVIVAL_STATE.get(ship) : null;
        return st != null ? st.lastTimeToDeath : SURVIVAL_UNBOUNDED_SEC;
    }

    /** Last evaluated time to get clear of every enemy gun envelope, in seconds. */
    public static float getSurvivalTimeToEscape(ShipAPI ship) {
        SurvivalHorizonState st = (ship != null) ? SURVIVAL_STATE.get(ship) : null;
        return st != null ? st.lastTimeToEscape : 0f;
    }

    static void clearSurvivalBreakOff(ShipAPI ship) {
        if (ship == null) return;
        SurvivalHorizonState st = SURVIVAL_STATE.get(ship);
        if (st != null) {
            st.breakingOff = false;
        }
    }

    private static void enforceSurvivalBreakOffFlags(ShipAPI ship, ShipwideAIFlags flags, SurvivalHorizonState st) {
        flags.unsetFlag(AIFlags.DO_NOT_BACK_OFF);
        flags.unsetFlag(AIFlags.HARASS_MOVE_IN);
        flags.unsetFlag(AIFlags.PURSUING);
        flags.unsetFlag(AIFlags.MOVEMENT_DEST_WHILE_SIDETRACKED);
        setFlagSafe(flags, AIFlags.BACK_OFF, 0.35f);
        setFlagSafe(flags, AIFlags.DO_NOT_PURSUE, 0.35f);
        // Spec 01 C2-INV-34 / C2-INV-37 Wave 3.3: Clear stale target overrides via public ShipAIPlugin bridge
        // while breaking off so the hull is never yanked back into enemy fire.
        applyPublicTargetOverride(ship, null);
        if (st.lastDepth <= 0f) {
            flags.unsetFlag(AIFlags.DO_NOT_VENT);
            if (ship != null && ShipCapabilityProfile.hasTruePhaseCloak(ship)) {
                flags.unsetFlag(AIFlags.STAY_PHASED);
            }
        } else if (ship != null && hasActiveIntactShield(ship)) {
            // Spec 01 C2-INV-30: Shielded warships inside live enemy gun envelopes must NEVER spin 180 deg
            // exposing unshielded engines under RUN_QUICKLY + MOVEMENT_DEST; keep shields forward while backing out!
            flags.unsetFlag(AIFlags.RUN_QUICKLY);
            flags.unsetFlag(AIFlags.MOVEMENT_DEST);
            if (ship.getFluxLevel() < 0.70f) {
                setFlagSafe(flags, AIFlags.KEEP_SHIELDS_ON, 0.35f);
            }
            if (st.hasAwayVector) {
                float threatDeg = CombatPhysicsProfile.fastAtan2Deg(-st.awayY, -st.awayX);
                setFlagSafe(flags, AIFlags.FACING_OVERRIDE_FOR_MOVE_AND_ESCORT_MANEUVERS, 0.35f, Float.valueOf(threatDeg));
            }
        }
    }

    private static boolean hasActiveIntactShield(ShipAPI ship) {
        if (ship == null) return false;
        if (ShipCapabilityProfile.hasTruePhaseCloak(ship)) return false;
        ShieldAPI sh = ship.getShield();
        if (sh == null || sh.getType() == ShieldAPI.ShieldType.NONE || sh.getType() == ShieldAPI.ShieldType.PHASE) {
            return false;
        }
        com.fs.starfarer.api.combat.FluxTrackerAPI ft = ship.getFluxTracker();
        return ft == null || !ft.isOverloadedOrVenting();
    }

    private static void enforceLatchedSurvivalBreakOff(ShipAPI ship, ShipwideAIFlags flags) {
        if (ship == null || flags == null) return;
        SurvivalHorizonState st = SURVIVAL_STATE.get(ship);
        if (st != null && st.breakingOff) {
            enforceSurvivalBreakOffFlags(ship, flags, st);
        }
    }

    public static void applySurvivalHorizonBreakOff(
            CombatEngineAPI engine,
            ShipAPI ship,
            DivisionState div,
            ShipwideAIFlags flags,
            ShipSkillProfile skillProf,
            DivisionRammingMode ramMode) {
        if (engine == null || ship == null || div == null || flags == null || ship.isFighter()) {
            return;
        }
        float now = engine.getTotalElapsedTime(false);
        SurvivalHorizonState st = SURVIVAL_STATE.get(ship);
        if (st == null) {
            st = new SurvivalHorizonState();
            SURVIVAL_STATE.put(ship, st);
        }
        if (st.lastSampleAt >= 0f && now < st.lastSampleAt - 0.5f) {
            st.reset(); // battle clock restarted
        }
        // Keep the intake EMAs warm even while exempt, so a lifted exemption evaluates on real data. Exemptions and
        // live enemy gun-envelope depth/threat bearing are evaluated on the 4 Hz sample before sampling facing armor.
        boolean sampled = st.lastSampleAt < 0f || (now - st.lastSampleAt) >= SURVIVAL_SAMPLE_SEC;
        if (sampled) {
            float depth = CombatPhysicsProfile.computeDepthInsideLiveEnemyGunEnvelope(engine, ship, SURVIVAL_AWAY_SCRATCH);
            st.lastDepth = depth;
            float awayLenSq = SURVIVAL_AWAY_SCRATCH[0] * SURVIVAL_AWAY_SCRATCH[0]
                    + SURVIVAL_AWAY_SCRATCH[1] * SURVIVAL_AWAY_SCRATCH[1];
            if (depth > 0f && awayLenSq > 0.01f) {
                st.awayX = SURVIVAL_AWAY_SCRATCH[0];
                st.awayY = SURVIVAL_AWAY_SCRATCH[1];
                st.hasAwayVector = true;
            } else if (depth <= 0f) {
                st.hasAwayVector = false;
            }
            sampleSurvivalIntake(ship, st, now);
            st.exempt = isExemptFromSurvivalBreakOff(engine, ship, div, skillProf, ramMode, now);
        }
        if (st.exempt || ship.isRetreating()) {
            st.breakingOff = false;
            return;
        }
        if (sampled) {
            evaluateSurvivalHorizon(engine, ship, div, st, now);
        }
        if (st.breakingOff) {
            enforceSurvivalBreakOffFlags(ship, flags, st);
            applySurvivalBreakOffEscapeHelm(engine, ship, div, flags, st);
        }
    }

    // =========================================================================
    // Spec 01 C2-INV-36: BEARING EXCHANGE DISCIPLINE (keep out of ruinous enemy reach)
    // =========================================================================

    private static final float BEARING_HOLD_SAMPLE_SEC = 0.25f;
    private static final float BEARING_HOLD_LATCH_SEC = 2.5f;
    private static final float BEARING_HOLD_ENTER_X = 0.20f;
    private static final float BEARING_HOLD_EXIT_X = 0.30f;

    static final class BearingHoldState {
        float lastSampleAt = -1f;
        boolean holding = false;
        float holdUntil = -1f;
        ShipAPI threat = null;
        float exchange = 1f;
        float reach = 0f;
        float dist = 0f;
        final Vector2f slidePoint = new Vector2f();
        float lastLogAt = -100f;
    }

    private static final WeakHashMap<ShipAPI, BearingHoldState> BEARING_HOLD_STATE = new WeakHashMap<>();

    // Per-tick side-partitioned flat active non-fighter, non-civilian combat warship cache for 4 Hz evaluateBearingHold
    // (PERF-INV-02 / C2-INV-37 Wave 3.0): replaces unfiltered O(N^2) per-ship nested engine.getShips() scans.
    private static CombatEngineAPI bhCacheEngine = null;
    private static float bhCacheTime = -999f;
    private static int bhCacheRawSize = -1;
    private static int bhS0Count = 0;
    private static int bhS1Count = 0;
    private static ShipAPI[] bhS0Ships = new ShipAPI[64];
    private static float[] bhS0X = new float[64];
    private static float[] bhS0Y = new float[64];
    private static float[] bhS0Rad = new float[64];
    private static boolean[] bhS0Ovl = new boolean[64];
    private static ShipAPI[] bhS1Ships = new ShipAPI[64];
    private static float[] bhS1X = new float[64];
    private static float[] bhS1Y = new float[64];
    private static float[] bhS1Rad = new float[64];
    private static boolean[] bhS1Ovl = new boolean[64];

    private static void clearBearingHoldShipCache() {
        if (bhS0Count > 0) {
            Arrays.fill(bhS0Ships, 0, Math.min(bhS0Count, bhS0Ships.length), null);
        }
        if (bhS1Count > 0) {
            Arrays.fill(bhS1Ships, 0, Math.min(bhS1Count, bhS1Ships.length), null);
        }
        bhS0Count = 0;
        bhS1Count = 0;
        bhCacheEngine = null;
        bhCacheTime = -999f;
        bhCacheRawSize = -1;
    }

    private static void ensureBearingHoldShipCache(CombatEngineAPI engine, float now) {
        if (engine == null) {
            clearBearingHoldShipCache();
            return;
        }
        List<ShipAPI> ships = engine.getShips();
        if (ships == null || ships.isEmpty()) {
            clearBearingHoldShipCache();
            return;
        }
        int rawSize = ships.size();
        if (now > 0f && engine == bhCacheEngine && now == bhCacheTime && rawSize == bhCacheRawSize) {
            return;
        }
        int prevS0 = bhS0Count;
        int prevS1 = bhS1Count;
        int s0 = 0;
        int s1 = 0;
        for (int i = 0; i < rawSize; i++) {
            ShipAPI s = ships.get(i);
            if (s == null || !s.isAlive() || s.isHulk() || s.isFighter()) continue;
            int owner = s.getOwner();
            if (owner != 0 && owner != 1) continue;
            if (s.getVariant() != null && s.getVariant().isCivilian()) continue;
            Vector2f loc = s.getLocation();
            if (loc == null) continue;
            boolean ovl = s.getFluxTracker() != null && s.getFluxTracker().isOverloadedOrVenting();
            float rad = s.getCollisionRadius();
            if (owner == 0) {
                if (s0 >= bhS0Ships.length) {
                    int nextCap = bhS0Ships.length * 2;
                    bhS0Ships = Arrays.copyOf(bhS0Ships, nextCap);
                    bhS0X = Arrays.copyOf(bhS0X, nextCap);
                    bhS0Y = Arrays.copyOf(bhS0Y, nextCap);
                    bhS0Rad = Arrays.copyOf(bhS0Rad, nextCap);
                    bhS0Ovl = Arrays.copyOf(bhS0Ovl, nextCap);
                }
                bhS0Ships[s0] = s;
                bhS0X[s0] = loc.x;
                bhS0Y[s0] = loc.y;
                bhS0Rad[s0] = rad;
                bhS0Ovl[s0] = ovl;
                s0++;
            } else {
                if (s1 >= bhS1Ships.length) {
                    int nextCap = bhS1Ships.length * 2;
                    bhS1Ships = Arrays.copyOf(bhS1Ships, nextCap);
                    bhS1X = Arrays.copyOf(bhS1X, nextCap);
                    bhS1Y = Arrays.copyOf(bhS1Y, nextCap);
                    bhS1Rad = Arrays.copyOf(bhS1Rad, nextCap);
                    bhS1Ovl = Arrays.copyOf(bhS1Ovl, nextCap);
                }
                bhS1Ships[s1] = s;
                bhS1X[s1] = loc.x;
                bhS1Y[s1] = loc.y;
                bhS1Rad[s1] = rad;
                bhS1Ovl[s1] = ovl;
                s1++;
            }
        }
        if (s0 < prevS0) {
            Arrays.fill(bhS0Ships, s0, Math.min(prevS0, bhS0Ships.length), null);
        }
        if (s1 < prevS1) {
            Arrays.fill(bhS1Ships, s1, Math.min(prevS1, bhS1Ships.length), null);
        }
        bhS0Count = s0;
        bhS1Count = s1;
        bhCacheEngine = engine;
        bhCacheTime = now;
        bhCacheRawSize = rawSize;
    }

    /** True while the captain is keeping out of a live enemy warship's ruinous direct-fire reach (C2-INV-36 / C2-INV-37). */
    public static boolean isBearingHoldActive(ShipAPI ship) {
        if (ship == null) return false;
        BearingHoldState st = BEARING_HOLD_STATE.get(ship);
        return st != null && st.holding && st.threat != null && st.threat.isAlive() && !st.threat.isHulk();
    }

    static void clearBearingHold(ShipAPI ship) {
        if (ship == null) return;
        BearingHoldState st = BEARING_HOLD_STATE.get(ship);
        if (st != null) {
            st.holding = false;
            st.threat = null;
        }
    }

    private static void enforceLatchedBearingHold(ShipAPI ship, ShipwideAIFlags flags) {
        if (ship == null || flags == null) return;
        BearingHoldState st = BEARING_HOLD_STATE.get(ship);
        if (st != null && st.holding && st.threat != null && st.threat.isAlive() && !st.threat.isHulk()) {
            enforceBearingHoldFlagsOnly(ship, flags, st);
        }
    }

    /**
     * Spec 01 C2-INV-36 / C2-INV-37 Wave 3.0: for each FoW-visible enemy warship whose direct-fire rose reach on the
     * bearing to this ship covers it (or will within {@code 450u * rScale} while closing), the ship exchange is
     * {@code (TSF_s / TSF_h)^2 / (bearing fraction x fire share)}, with distance-gated bearing DPS so out-of-range
     * guns, long-range missiles, and carrier wings never trigger bearing holds. Below 0.20 (exit 0.30) the captain
     * slides around that enemy toward the side where its rose fire drops, to direct-fire reach + {@code 200u * rScale},
     * backs off when deeper than 45% of that reach, and blocks forward thrust toward it.
     */
    static void applyBearingExchangeDiscipline(
            CombatEngineAPI engine,
            ShipAPI ship,
            DivisionState div,
            ShipwideAIFlags flags,
            ShipSkillProfile skillProf,
            DivisionRammingMode ramMode) {
        if (engine == null || ship == null || div == null || flags == null || ship.isFighter()) return;
        if (ship.isRetreating() || ship.isDirectRetreat() || ship.getLocation() == null
                || ShipCapabilityProfile.hasTruePhaseCloak(ship)
                || div.currentIntent == DivisionIntentType.RUN_THE_GAUNTLET
                || (!hasActiveNegationVeto(div) && skillProf != null && skillProf.isDesignedToRam && ramMode != DivisionRammingMode.OFF)) {
            clearBearingHold(ship);
            return;
        }
        float now = engine.getTotalElapsedTime(false);
        BattleGroupState myGroup = resolveFriendlyBattleGroup(ship);
        BearingHoldState st = BEARING_HOLD_STATE.get(ship);
        if (st == null) {
            st = new BearingHoldState();
            BEARING_HOLD_STATE.put(ship, st);
        }
        if (OtcAI.isFullAssaultActive(engine, myGroup)
                || (myGroup != null && DivisionCommanderAI.isMartyrdomActive(div, myGroup, now))
                || isSurvivalBreakOffActive(ship)) {
            st.holding = false;
            st.threat = null;
            return;
        }
        if (st.lastSampleAt >= 0f && now < st.lastSampleAt - 0.5f) {
            st.lastSampleAt = -1f; // battle clock restarted
            st.holding = false;
            st.threat = null;
        }
        if (st.lastSampleAt < 0f || now - st.lastSampleAt >= BEARING_HOLD_SAMPLE_SEC) {
            st.lastSampleAt = now;
            boolean wasHolding = st.holding;
            evaluateBearingHold(engine, ship, div, st, now);
            if (st.holding && !wasHolding) {
                if (myGroup != null) myGroup.bearingHolds++;
                if (now - st.lastLogAt >= 20f) {
                    st.lastLogAt = now;
                    DivisionCombatLog.logCaptainBearingHold(div, ship, st.threat, now, st.exchange, st.reach);
                }
            }
        }
        if (!st.holding || st.threat == null || !st.threat.isAlive() || st.threat.isHulk() || st.threat.getLocation() == null) {
            st.holding = false;
            st.threat = null;
            return;
        }
        enforceBearingHold(ship, flags, st);
    }

    private static void evaluateBearingHold(
            CombatEngineAPI engine,
            ShipAPI ship,
            DivisionState div,
            BearingHoldState st,
            float now) {
        int myOwner = ship.getOwner();
        if (myOwner != 0 && myOwner != 1) return;
        ensureBearingHoldShipCache(engine, now);
        ShipAPI[] eShips = (myOwner == 0) ? bhS1Ships : bhS0Ships;
        float[] eX = (myOwner == 0) ? bhS1X : bhS0X;
        float[] eY = (myOwner == 0) ? bhS1Y : bhS0Y;
        boolean[] eOvl = (myOwner == 0) ? bhS1Ovl : bhS0Ovl;
        int eCount = (myOwner == 0) ? bhS1Count : bhS0Count;

        ShipAPI[] fShips = (myOwner == 0) ? bhS0Ships : bhS1Ships;
        float[] fX = (myOwner == 0) ? bhS0X : bhS1X;
        float[] fY = (myOwner == 0) ? bhS0Y : bhS1Y;
        float[] fRad = (myOwner == 0) ? bhS0Rad : bhS1Rad;
        int fCount = (myOwner == 0) ? bhS0Count : bhS1Count;

        float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        float edgePad = 120f * rScale;
        float slideMargin = 200f * rScale;
        float approachBand = 450f * rScale;
        float scanR = 3200f * rScale;
        float scanRSq = scanR * scanR;

        Vector2f sLoc = ship.getLocation();
        Vector2f vel = ship.getVelocity();
        float sRad = ship.getCollisionRadius();
        float sTsf = Math.max(0.5f, BattlefieldFirepowerEvaluator.computeEffectiveShipCombatPower(ship));
        boolean exchangeRun = !hasActiveNegationVeto(div)
                && div.currentIntent == DivisionIntentType.TOT_ALPHA_STRIKE
                && div.strikeRunExchange >= 0.85f
                && div.targetEnemyDivision != null
                && div.targetEnemyDivision.members != null;

        ShipAPI worst = null;
        BattlefieldFirepowerEvaluator.ShipFirepowerRose worstRose = null;
        float worstX = Float.MAX_VALUE;
        float worstReach = 0f;
        float worstDist = 0f;
        float worstRel = 0f;

        for (int i = 0; i < eCount; i++) {
            if (eOvl[i]) continue;
            float hxPos = eX[i];
            float hyPos = eY[i];
            float dx = sLoc.x - hxPos;
            if (dx > scanR || dx < -scanR) continue;
            float dy = sLoc.y - hyPos;
            if (dy > scanR || dy < -scanR) continue;
            float dSq = dx * dx + dy * dy;
            if (dSq > scanRSq) continue;

            ShipAPI h = eShips[i];
            if (exchangeRun && div.targetEnemyDivision.members.contains(h)) continue;
            BattlefieldFirepowerEvaluator.ShipFirepowerRose rose = BattlefieldFirepowerEvaluator.getShipRose(h);
            if (rose == null) continue;
            float relAng = BattlefieldFirepowerEvaluator.normalizeAngle360(
                    CombatPhysicsProfile.fastAtan2Deg(dy, dx) - rose.smoothedFacingDeg);
            float reach = BattlefieldFirepowerEvaluator.sampleDirectFireBearingReach(rose, relAng);
            if (reach < 50f) continue;

            float edge = reach + edgePad + sRad;
            float approachLimit = edge + approachBand;
            if (dSq > approachLimit * approachLimit) continue;

            float dist = (float) Math.sqrt(dSq);
            float closing = (vel != null && dist > 1f) ? -(vel.x * dx + vel.y * dy) / dist : 0f;
            boolean inside = dist <= edge;
            boolean approaching = !inside && dist <= approachLimit && closing > 20f;
            if (!inside && !approaching) continue;
            if (!OtcAI.isShipVisibleToSide(engine, div.side, h)) continue;

            float bFp = BattlefieldFirepowerEvaluator.sampleBearingThreatDpsAtDistance(rose, relAng, dist);
            if (bFp <= 1e-3f) continue;
            float peak = Math.max(1f, Math.max(bFp,
                    0.50f * rose.peakSectorShortDot + 0.50f * rose.peakSectorSustained + 0.12f * rose.peakSectorAlpha));
            float bearingFrac = Math.max(0.05f, Math.min(1f, bFp / peak));

            // Fire share: h splits its distance-gated bearing fire across our non-civilian combat ships inside its
            // direct-fire reach (full weight) and those closing inside the approach band (half weight).
            float totalB = bFp;
            float hRangeBound = (rose.maxGeneralRange > 50f) ? Math.max(reach, rose.maxGeneralRange) : scanR;
            float fScanR = Math.min(scanR, hRangeBound + approachBand + 260f);
            float fScanRSq = fScanR * fScanR;
            for (int j = 0; j < fCount; j++) {
                ShipAPI f = fShips[j];
                if (f == ship) continue;
                float fdx = fX[j] - hxPos;
                if (fdx > fScanR || fdx < -fScanR) continue;
                float fdy = fY[j] - hyPos;
                if (fdy > fScanR || fdy < -fScanR) continue;
                float fd2 = fdx * fdx + fdy * fdy;
                if (fd2 > fScanRSq) continue;
                float fRel = BattlefieldFirepowerEvaluator.normalizeAngle360(
                        CombatPhysicsProfile.fastAtan2Deg(fdy, fdx) - rose.smoothedFacingDeg);
                float fReach = BattlefieldFirepowerEvaluator.sampleDirectFireBearingReach(rose, fRel);
                if (fReach < 50f) continue;
                float fIn = fReach + fRad[j];
                float fOut = fIn + approachBand;
                if (fd2 > fOut * fOut) continue;
                float fDist = (float) Math.sqrt(fd2);
                boolean fInside = fd2 <= fIn * fIn;
                float fW = fInside ? 1f : 0.5f;
                float fSampleDist = fInside ? fDist : Math.min(fDist, fReach);
                float fFp = BattlefieldFirepowerEvaluator.sampleBearingThreatDpsAtDistance(rose, fRel, fSampleDist);
                if (fFp > 0f) {
                    totalB += fW * fFp;
                }
            }
            float share = Math.max(0.05f, Math.min(1f, bFp / Math.max(1e-3f, totalB)));
            float hTsf = Math.max(0.5f, BattlefieldFirepowerEvaluator.computeEffectiveShipCombatPower(h));
            float ratio = sTsf / hTsf;
            float xs = ratio * ratio / Math.max(0.05f, bearingFrac * share);
            if (xs < worstX) {
                worstX = xs;
                worst = h;
                worstRose = rose;
                worstReach = reach;
                worstDist = dist;
                worstRel = relAng;
            }
        }
        float threshold = (st.holding && st.threat == worst) ? BEARING_HOLD_EXIT_X : BEARING_HOLD_ENTER_X;
        if (worst != null && worstX < threshold) {
            st.holding = true;
            st.holdUntil = now + BEARING_HOLD_LATCH_SEC;
            st.threat = worst;
            st.exchange = worstX;
            st.reach = worstReach;
            st.dist = worstDist;
            // Slide around the threat toward the side where its rose fire drops (Firepower), out to its direct-fire reach (Space)
            if (worstRose != null && worst.getLocation() != null) {
                float plusRel = BattlefieldFirepowerEvaluator.normalizeAngle360(worstRel + 60f);
                float minusRel = BattlefieldFirepowerEvaluator.normalizeAngle360(worstRel - 60f);
                float plus = BattlefieldFirepowerEvaluator.ShipFirepowerRose.sampleArrayAtRelAngle(worstRose.shortDot, plusRel);
                float minus = BattlefieldFirepowerEvaluator.ShipFirepowerRose.sampleArrayAtRelAngle(worstRose.shortDot, minusRel);
                float targetRel = (plus <= minus) ? plusRel : minusRel;
                float targetReach = BattlefieldFirepowerEvaluator.sampleDirectFireBearingReach(worstRose, targetRel);
                float outR = Math.max(targetReach, worstReach * 0.6f) + slideMargin + sRad;
                float worldDeg = worstRose.smoothedFacingDeg + targetRel;
                float halfW = (engine.getMapWidth() > 2000f) ? engine.getMapWidth() * 0.5f : 9000f;
                float halfH = (engine.getMapHeight() > 2000f) ? engine.getMapHeight() * 0.5f : 9000f;
                st.slidePoint.set(
                        clampCoordinate(worst.getLocation().x + CombatPhysicsProfile.fastCosDeg(worldDeg) * outR, -halfW + 600f, halfW - 600f),
                        clampCoordinate(worst.getLocation().y + CombatPhysicsProfile.fastSinDeg(worldDeg) * outR, -halfH + 600f, halfH - 600f));
            }
        } else if (st.holding && now >= st.holdUntil) {
            st.holding = false;
            st.threat = null;
        }
    }

    private static void enforceBearingHoldFlagsOnly(ShipAPI ship, ShipwideAIFlags flags, BearingHoldState st) {
        if (ship == null || flags == null || st == null || !st.holding
                || st.threat == null || !st.threat.isAlive() || st.threat.isHulk()) {
            return;
        }
        flags.unsetFlag(AIFlags.HARASS_MOVE_IN);
        flags.unsetFlag(AIFlags.PURSUING);
        flags.unsetFlag(AIFlags.DO_NOT_BACK_OFF);
        flags.unsetFlag(AIFlags.MOVEMENT_DEST);
        flags.unsetFlag(AIFlags.MOVEMENT_DEST_WHILE_SIDETRACKED);
        setFlagSafe(flags, AIFlags.DO_NOT_PURSUE, 0.35f);
        setFlagSafe(flags, AIFlags.CAMP_LOCATION, 0.35f, st.slidePoint);
        applyPublicTargetOverride(ship, null);
        Vector2f sLoc = ship.getLocation();
        Vector2f hLoc = st.threat.getLocation();
        if (sLoc != null && hLoc != null) {
            float hx = hLoc.x - sLoc.x;
            float hy = hLoc.y - sLoc.y;
            float hdSq = hx * hx + hy * hy;
            float backOffDist = st.reach * 0.45f;
            if (hdSq >= 1f && hdSq < backOffDist * backOffDist) {
                setFlagSafe(flags, AIFlags.BACK_OFF, 0.35f);
            }
        }
    }

    private static void enforceBearingHold(ShipAPI ship, ShipwideAIFlags flags, BearingHoldState st) {
        enforceBearingHoldFlagsOnly(ship, flags, st);
        Vector2f sLoc = ship.getLocation();
        Vector2f hLoc = st.threat.getLocation();
        if (sLoc == null || hLoc == null) return;
        float hx = hLoc.x - sLoc.x;
        float hy = hLoc.y - sLoc.y;
        float hdSq = hx * hx + hy * hy;
        if (hdSq < 1f) return;
        float facing = ship.getFacing();
        float fx = CombatPhysicsProfile.fastCosDeg(facing);
        float fy = CombatPhysicsProfile.fastSinDeg(facing);
        float lx = -fy;
        float ly = fx;
        // Never thrust toward the threat's battery (zero Math.sqrt via exact squared dot products)
        Vector2f vel = ship.getVelocity();
        float bowDotH = fx * hx + fy * hy;
        if (bowDotH > 0f && (bowDotH * bowDotH) > 0.09f * hdSq) {
            float vDotH = (vel != null) ? (vel.x * hx + vel.y * hy) : 0f;
            if (vDotH >= 0f || (vDotH * vDotH) < 100f * hdSq) {
                ship.blockCommandForOneFrame(ShipCommand.ACCELERATE);
            }
        }
        // Slide toward the quieter side of its rose (zero Math.sqrt via exact squared dot products)
        float ex = st.slidePoint.x - sLoc.x;
        float ey = st.slidePoint.y - sLoc.y;
        float elSq = ex * ex + ey * ey;
        if (elSq < 3600f) return;
        float fwdDotRaw = fx * ex + fy * ey;
        float leftDotRaw = lx * ex + ly * ey;
        if (fwdDotRaw < 0f && (fwdDotRaw * fwdDotRaw) > 0.04f * elSq) {
            ship.giveCommand(ShipCommand.ACCELERATE_BACKWARDS, null, 0);
        }
        if (leftDotRaw > 0f && (leftDotRaw * leftDotRaw) > 0.04f * elSq) {
            ship.giveCommand(ShipCommand.STRAFE_LEFT, null, 0);
        } else if (leftDotRaw < 0f && (leftDotRaw * leftDotRaw) > 0.04f * elSq) {
            ship.giveCommand(ShipCommand.STRAFE_RIGHT, null, 0);
        }
    }

    private static boolean isExemptFromSurvivalBreakOff(
            CombatEngineAPI engine,
            ShipAPI ship,
            DivisionState div,
            ShipSkillProfile skillProf,
            DivisionRammingMode ramMode,
            float now) {
        if (ship.isRetreating() || ship.isDirectRetreat()) return true;
        if (div.currentIntent == DivisionIntentType.RUN_THE_GAUNTLET) return true;
        if (skillProf != null && skillProf.isDesignedToRam && ramMode != DivisionRammingMode.OFF) return true;
        BattleGroupState myGroup = resolveFriendlyBattleGroup(ship);
        if (OtcAI.isFullAssaultActive(engine, myGroup)) return true;
        if (myGroup != null) {
            if (DivisionCommanderAI.isMartyrdomActive(div, myGroup, now)) return true;
            if (myGroup.isPlayEnabled(PermanentDivisionManager.OtcPlay.MARTYRDOM)
                    && DivisionCommanderAI.isVbiedOrFanaticHull(ship)) {
                return true;
            }
        }
        return false;
    }

    /** Samples flux, hard flux and hull + facing-quadrant armor every {@link #SURVIVAL_SAMPLE_SEC}; returns true on a new sample. */
    private static boolean sampleSurvivalIntake(ShipAPI ship, SurvivalHorizonState st, float now) {
        if (st.lastSampleAt >= 0f && now - st.lastSampleAt < SURVIVAL_SAMPLE_SEC) {
            return false;
        }
        com.fs.starfarer.api.combat.FluxTrackerAPI ft = ship.getFluxTracker();
        float flux = (ft != null) ? ft.getCurrFlux() : 0f;
        float hard = (ft != null) ? ft.getHardFlux() : 0f;
        float threatWorldDeg = resolvePrimaryThreatBearingDeg(ship, st);
        float relBearingDeg = shortestAngleDiffDeg(ship.getFacing(), threatWorldDeg);
        float facingIntegrity = resolveFacingQuadrantArmorIntegrity(ship, threatWorldDeg);
        float armorPool = SURVIVAL_ARMOR_ABSORB_MULT * resolveShipArmorRating(ship) * facingIntegrity;
        float structure = resolveCurrentHullHp(ship) + armorPool;
        if (st.lastSampleAt >= 0f) {
            // If the incoming threat quadrant rotated significantly (> 40 deg relative to ship facing),
            // re-baseline previous structure HP to the new quadrant's armor pool so rotating sides never
            // injects a synthetic direct-loss spike into emaDirectLoss.
            if (st.hasLastArmorRelBearing && Math.abs(shortestAngleDiffDeg(st.lastArmorRelBearingDeg, relBearingDeg)) > 40f) {
                st.lastStructureHp += (armorPool - st.lastArmorPool);
            }
            float dt = Math.max(1e-3f, now - st.lastSampleAt);
            float x = dt / SURVIVAL_EMA_TAU_SEC;
            float expDenom = 1f + x * (1f + x * (0.5f + x * (0.16666667f + x * 0.04166667f)));
            float alpha = 1f - (1f / expDenom);
            if (ft != null && !ft.isOverloadedOrVenting()) {
                st.emaNetFluxRise += ((flux - st.lastFlux) / dt - st.emaNetFluxRise) * alpha;
                st.emaHardFluxRise += ((hard - st.lastHardFlux) / dt - st.emaHardFluxRise) * alpha;
            } else {
                // Shield is down: flux falling through an overload or vent says nothing about incoming fire
                st.emaNetFluxRise -= st.emaNetFluxRise * alpha;
                st.emaHardFluxRise -= st.emaHardFluxRise * alpha;
            }
            st.emaDirectLoss += ((st.lastStructureHp - structure) / dt - st.emaDirectLoss) * alpha;
        }
        st.lastSampleAt = now;
        st.lastFlux = flux;
        st.lastHardFlux = hard;
        st.lastStructureHp = structure;
        st.lastArmorPool = armorPool;
        st.lastFacingArmorIntegrity = facingIntegrity;
        st.lastArmorRelBearingDeg = relBearingDeg;
        st.hasLastArmorRelBearing = true;
        return true;
    }

    private static void evaluateSurvivalHorizon(
            CombatEngineAPI engine,
            ShipAPI ship,
            DivisionState div,
            SurvivalHorizonState st,
            float now) {
        float depth = st.lastDepth;
        PermanentDivisionManager.DivisionMissionType activeM = DivisionCommanderAI.resolveActiveMission(div, now);
        boolean negationVeto = hasActiveNegationVeto(div);
        // Spec 01 C2-INV-36: on a strike run whose own exchange holds, local outnumbering alone is not a standoff posture
        // (the enemy fire it counts is largely committed against our other divisions). Under an OTC negation veto,
        // keep standoff posture conservative (never suppresses SurvivalBreakOff — makes it break off earlier!).
        boolean exchangeStrikeRun = !negationVeto
                && div.currentIntent == DivisionIntentType.TOT_ALPHA_STRIKE
                && div.strikeRunExchange >= 0.85f;
        boolean standoffPosture = negationVeto
                || activeM == PermanentDivisionManager.DivisionMissionType.STANDOFF_ENGAGEMENT
                || activeM == PermanentDivisionManager.DivisionMissionType.SCOUTING
                || (div.localForceRatio < 0.95f && !exchangeStrikeRun);
        float effBias = BattlefieldFirepowerEvaluator.resolveEffectivePursuitAggression(ship, div, standoffPosture);
        float horizonMult;
        float hullRisk;
        if (effBias <= 0.82f) {
            horizonMult = 2.60f; // Timid / Cautious
            hullRisk = 0.20f;
        } else if (effBias <= 1.12f) {
            horizonMult = standoffPosture ? 2.00f : 1.65f; // Steady
            hullRisk = 0.45f;
        } else if (effBias <= 1.40f) {
            horizonMult = 1.25f; // Aggressive
            hullRisk = 0.65f;
        } else {
            horizonMult = 0.80f; // Reckless / Fearless
            hullRisk = 0.85f;
        }
        // Spec 01 C2-INV-30: An already-battered warship (e.g. 54% or 19% hull) must NEVER gamble another 65% of
        // its remaining hull, and a shielded ship with fresh friendly relief hulls ready to cycle in must break off
        // before overloading rather than eating lethal focus fire while healthy allies watch!
        float hullLevel = ship.getHullLevel();
        if (hullLevel < 0.65f) {
            float dmgScale = Math.max(0.08f, Math.min(1.0f, (hullLevel - 0.15f) / 0.50f));
            hullRisk *= dmgScale;
        }
        boolean reliefReady = hasActiveIntactShield(ship)
                && hasFreshReliefPartner(engine, ship, div, resolveFriendlyBattleGroup(ship));
        // Anti-cascade guard: never let > 33% of a division simultaneously invoke early-relief buffer cuts!
        if (reliefReady && div != null && div.members != null) {
            int aliveDivCnt = 0;
            int brkDivCnt = 0;
            for (int i = 0, n = div.members.size(); i < n; i++) {
                ShipAPI m = div.members.get(i);
                if (m == null || !m.isAlive() || m.isHulk() || m.isRetreating()) continue;
                aliveDivCnt++;
                if (m != ship && isSurvivalBreakOffActive(m)) brkDivCnt++;
            }
            if (aliveDivCnt >= 2 && (brkDivCnt + 1) * 3 > aliveDivCnt) {
                reliefReady = false;
            }
        }
        float effectiveArmorMult = 1.0f;
        float currFluxLvl = (ship.getFluxTracker() != null) ? ship.getFluxLevel() : 0f;
        float currHardLvl = (ship.getFluxTracker() != null && ship.getFluxTracker().getMaxFlux() > 1f)
                ? (ship.getFluxTracker().getHardFlux() / ship.getFluxTracker().getMaxFlux())
                : 0f;
        if (reliefReady) {
            // Spec 01 C2-INV-31: Scale early-relief buffer reduction smoothly by actual flux/hull load so fresh
            // front-rank hulls below 42% flux and intact hull use their shield headroom instead of reversing on
            // brief salvo spikes, while pressured (>= 42-64% flux) or battered (< 78% hull) ships cycle out cleanly.
            float fluxPressure = Math.max(0f, Math.min(1f, (currFluxLvl - 0.42f) / 0.24f));
            float hullPressure = Math.max(0f, Math.min(1f, (0.78f - hullLevel) / 0.28f));
            float reliefPressure = Math.max(fluxPressure, hullPressure);
            hullRisk *= (1.0f - 0.45f * reliefPressure);
            effectiveArmorMult = 1.0f - 0.40f * reliefPressure;
            if (reliefPressure >= 0.35f && horizonMult < 1.50f && effBias <= 1.40f) {
                horizonMult = Math.max(horizonMult, 1.0f + 0.40f * reliefPressure);
            }
        }
        boolean steadyIntactLowFluxShield = effBias >= 0.92f
                && hasActiveIntactShield(ship)
                && hullLevel >= 0.80f
                && currFluxLvl < 0.42f
                && currHardLvl < 0.28f
                && st.emaDirectLoss < SURVIVAL_MIN_INTAKE_PER_SEC;
        // Spec 01 C2-INV-32: Synchronized short-range AMB/Strike pack run — when >= 3 packmates are committing into the
        // Strike zone together and this hull is still below 48% flux with >= 72% hull, credit multi-ship target splitting
        // so the lead frigate completes its AMB burst instead of aborting 0.5s early at 30% flux!
        if (!negationVeto
                && div != null
                && div.strikePackWaveActive
                && div.zoneAbleMemberCount >= 3
                && effBias >= 0.92f
                && hullLevel >= 0.72f
                && currFluxLvl < 0.48f) {
            horizonMult *= 0.68f;
        } else if (exchangeStrikeRun && hullLevel >= 0.70f && currFluxLvl < 0.55f) {
            horizonMult *= 0.72f; // Spec 01 C2-INV-36: run credit, not stacked with the strike-pack credit
        }
        float tDeath = steadyIntactLowFluxShield
                ? SURVIVAL_UNBOUNDED_SEC
                : computeSurvivalTimeToDeath(ship, st, hullRisk, effectiveArmorMult);
        float tEscape = computeSurvivalTimeToEscape(
                ship, depth, st.hasAwayVector ? st.awayX : 0f, st.hasAwayVector ? st.awayY : 0f);
        // Cap effective disengage horizon at 14s so slow 25-45 speed capitals (Invictus, Onslaught, Legion, Astral)
        // don't compute 30-50s theoretical escape times and latch permanent BACK_OFF on minor chip damage!
        float effTEscape = Math.min(tEscape, 14.0f);
        boolean slowShieldlessCapital = BattlefieldFirepowerEvaluator.isShieldlessArmorTank(ship)
                && !ShipCapabilityProfile.hasTruePhaseCloak(ship)
                && (ship.getHullSize() == ShipAPI.HullSize.CAPITAL_SHIP
                        || ship.getHullSize() == ShipAPI.HullSize.CRUISER)
                && ship.getMaxSpeed() < 60f;
        // Spec 01 C2-INV-34: When a slow armored / shieldless capital's threat-facing quadrant armor is breached
        // (< 35% intact), unlock Survival Horizon break-off well before catastrophic 35% hull collapse!
        boolean facingArmorBreached = st.lastFacingArmorIntegrity < 0.35f;
        st.lastTimeToDeath = tDeath;
        st.lastTimeToEscape = tEscape;
        st.lastHorizonMult = horizonMult;

        if (!st.breakingOff) {
            boolean allowTrigger = !slowShieldlessCapital
                    || hullLevel < 0.38f
                    || (facingArmorBreached && hullLevel < 0.72f)
                    || tEscape <= 8.0f;
            if (allowTrigger && depth > 0f && tDeath < horizonMult * effTEscape) {
                st.breakingOff = true;
                st.breakOffSince = now;
                ShipCaptainAI inst = INSTALLED_CAPTAINS.get(ship);
                if (inst != null && inst.delegate != null) {
                    inst.delegate.cancelCurrentManeuver();
                    inst.delegate.forceCircumstanceEvaluation();
                }
                DivisionCombatLog.logCaptainBreakOff(div, ship, now, tDeath, tEscape, horizonMult);
            }
            return;
        }
        if (now - st.breakOffSince < SURVIVAL_MIN_HOLD_SEC) {
            return;
        }
        com.fs.starfarer.api.combat.FluxTrackerAPI ft = ship.getFluxTracker();
        float fluxLevel = ship.getFluxLevel();
        float hardFrac = (ft != null && ft.getMaxFlux() > 1f) ? ft.getHardFlux() / ft.getMaxFlux() : 0f;
        boolean clearAndCooling = depth <= 0f && fluxLevel < 0.45f;
        boolean recovered = tDeath >= 2f * horizonMult * effTEscape && fluxLevel < 0.50f && hardFrac < 0.35f;
        boolean cooledReadyToReengage = fluxLevel < 0.38f && hardFrac < 0.24f
                && st.emaDirectLoss < SURVIVAL_MIN_INTAKE_PER_SEC
                && ship.getHullLevel() >= 0.45f;
        boolean slowArmorDreadnoughtHold = slowShieldlessCapital && ship.getHullLevel() >= 0.42f && !facingArmorBreached;
        if (clearAndCooling || recovered || cooledReadyToReengage || slowArmorDreadnoughtHold) {
            st.breakingOff = false;
        }
    }

    /**
     * Seconds until {@code ship} loses its facing-quadrant armor plus the {@code hullRisk} share of its hull at the
     * measured intake:
     * <ul>
     *   <li>Phase hulls ({@code getPhaseCloak() != null}): models cloak-collapse forced-uncloak ceiling above 78% flux
     *       and post-uncloak unshielded vulnerability (Spec 01 C2-INV-34).</li>
     *   <li>Shielded hulls: time to overload, then incoming fire lands on facing-quadrant armor and hull.</li>
     *   <li>Shieldless / shield-down / high-flux hulls: evaluates realistic facing-quadrant armor protection toward
     *       the incoming threat bearing instead of optimistic whole-hull armor × 3.0.</li>
     * </ul>
     */
    static float computeSurvivalTimeToDeath(ShipAPI ship, SurvivalHorizonState st, float hullRisk) {
        return computeSurvivalTimeToDeath(ship, st, hullRisk, 1.0f);
    }

    static float computeSurvivalTimeToDeath(ShipAPI ship, SurvivalHorizonState st, float hullRisk, float armorWeight) {
        com.fs.starfarer.api.combat.FluxTrackerAPI ft = ship.getFluxTracker();
        float directLoss = Math.max(0f, st.emaDirectLoss);
        float maxFlux = (ft != null) ? ft.getMaxFlux() : 0f;
        float currFlux = (ft != null) ? ft.getCurrFlux() : 0f;
        float fluxFrac = (maxFlux > 1f) ? (currFlux / maxFlux) : 0f;

        // 1. Phase-cloak survival model (Spec 01 C2-INV-34): phase ships have no physical shield once forced out of
        // phase; above 78% flux remaining cloak buffer before forced uncloak/overload compresses sharply.
        if (ShipCapabilityProfile.hasTruePhaseCloak(ship)) {
            boolean cloakUsable = ft != null && !ft.isOverloadedOrVenting() && maxFlux > 1f;
            float hardRise = Math.max(0f, st.emaHardFluxRise);
            float netRise = Math.max(0f, st.emaNetFluxRise);
            float effectiveRate = Math.max(hardRise, netRise);
            if (cloakUsable && fluxFrac >= 0.78f && st.lastDepth > 0f) {
                float satNorm = Math.max(0f, Math.min(1f, (fluxFrac - 0.78f) / 0.16f));
                float minCollapseRate = maxFlux * (0.045f + 0.14f * satNorm);
                if (effectiveRate < minCollapseRate) {
                    effectiveRate = minCollapseRate;
                }
            }
            if (directLoss + effectiveRate < SURVIVAL_MIN_INTAKE_PER_SEC) {
                return SURVIVAL_UNBOUNDED_SEC;
            }
            float buffer = resolveEffectiveArmorBuffer(ship, st, armorWeight, true)
                    + hullRisk * resolveCurrentHullHp(ship);
            if (cloakUsable && effectiveRate > 1f) {
                float effectiveCapFrac = (fluxFrac >= 0.78f)
                        ? Math.max(fluxFrac + 0.02f, 0.90f - 0.10f * Math.min(1f, (fluxFrac - 0.78f) / 0.14f))
                        : 0.94f;
                float usableHeadroom = Math.max(0f, effectiveCapFrac * maxFlux - currFlux);
                float tUncloak = usableHeadroom / effectiveRate;
                float lostBeforeUncloak = directLoss * tUncloak;
                if (lostBeforeUncloak >= buffer && directLoss > 1f) {
                    return buffer / directLoss;
                }
                float postUncloakRate = Math.max(directLoss, effectiveRate * 0.85f);
                float postUncloakSurv = (buffer - lostBeforeUncloak) / Math.max(1f, postUncloakRate);
                float uncloakVulnScale = (fluxFrac >= 0.78f)
                        ? Math.max(0.28f, 0.75f - 2.60f * (fluxFrac - 0.78f))
                        : 0.85f;
                return Math.min(SURVIVAL_UNBOUNDED_SEC, tUncloak + postUncloakSurv * uncloakVulnScale);
            }
            return (directLoss > 1f) ? Math.min(SURVIVAL_UNBOUNDED_SEC, buffer / directLoss) : SURVIVAL_UNBOUNDED_SEC;
        }

        // 2. Standard shielded and shieldless armored warships
        ShieldAPI sh = ship.getShield();
        boolean shieldCapable = sh != null
                && sh.getType() != ShieldAPI.ShieldType.NONE
                && sh.getType() != ShieldAPI.ShieldType.PHASE
                && ft != null
                && !ft.isOverloadedOrVenting()
                && maxFlux > 1f;
        float fluxPerDamage = (sh != null) ? Math.max(0.35f, sh.getFluxPerPointOfDamage()) : 1f;
        float shieldDamage = shieldCapable ? Math.max(0f, st.emaHardFluxRise) / fluxPerDamage : 0f;
        if (directLoss + shieldDamage < SURVIVAL_MIN_INTAKE_PER_SEC) {
            return SURVIVAL_UNBOUNDED_SEC;
        }
        boolean unshieldedOrHighFlux = !shieldCapable || fluxFrac >= 0.70f || directLoss >= SURVIVAL_MIN_INTAKE_PER_SEC;
        float buffer = resolveEffectiveArmorBuffer(ship, st, armorWeight, unshieldedOrHighFlux)
                + hullRisk * resolveCurrentHullHp(ship);
        // Only hostile shield hard-flux rise threatens overload at moderate flux — a ship firing its own weapons
        // generates soft flux that halts the moment it eases off the trigger. Above 70% flux (or under direct
        // armor/hull damage), include total net rise so imminent self-overload under fire still breaks off.
        float hardRise = Math.max(0f, st.emaHardFluxRise);
        float rawNetRise = Math.max(0f, st.emaNetFluxRise);
        float effectiveShieldRise = (fluxFrac >= 0.70f || directLoss >= SURVIVAL_MIN_INTAKE_PER_SEC)
                ? Math.max(hardRise, rawNetRise)
                : Math.min(rawNetRise, hardRise * 1.15f);
        if (shieldCapable && effectiveShieldRise > 1f) {
            float headroom = Math.max(0f, maxFlux - currFlux);
            float tOverload = headroom / effectiveShieldRise;
            float lostBeforeOverload = directLoss * tOverload;
            if (lostBeforeOverload >= buffer) {
                return buffer / Math.max(1f, directLoss);
            }
            return Math.min(SURVIVAL_UNBOUNDED_SEC,
                    tOverload + (buffer - lostBeforeOverload) / Math.max(1f, directLoss + shieldDamage));
        }
        return (directLoss > 1f) ? Math.min(SURVIVAL_UNBOUNDED_SEC, buffer / directLoss) : SURVIVAL_UNBOUNDED_SEC;
    }

    /**
     * Spec 01 C2-INV-30: True when at least one healthy, low-flux sister ship in the same division (within 1,650u)
     * or equal/larger friendly combat hull (within 950u) can cycle in and relieve {@code ship}.
     */
    public static boolean hasFreshReliefPartner(
            CombatEngineAPI engine,
            ShipAPI ship,
            DivisionState div,
            BattleGroupState myGroup) {
        if (ship == null || ship.getLocation() == null) return false;
        float wScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        Vector2f sLoc = ship.getLocation();
        if (div != null && div.members != null) {
            float sisLimSq = (1650f * wScale) * (1650f * wScale);
            for (int i = 0, n = div.members.size(); i < n; i++) {
                ShipAPI m = div.members.get(i);
                if (m == null || m == ship || !m.isAlive() || m.isHulk() || m.isRetreating()) continue;
                if (DivisionState.isShipUnable(m) || isSurvivalBreakOffActive(m)) continue;
                if (m.getFluxLevel() >= 0.44f || m.getHullLevel() < 0.70f) continue;
                Vector2f mLoc = m.getLocation();
                if (mLoc == null) continue;
                float dx = mLoc.x - sLoc.x;
                float dy = mLoc.y - sLoc.y;
                if (dx * dx + dy * dy <= sisLimSq) {
                    return true;
                }
            }
        }
        if (myGroup != null && myGroup.divisions != null) {
            int myOrd = ship.getHullSize() != null ? ship.getHullSize().ordinal() : 1;
            float allyLimSq = (950f * wScale) * (950f * wScale);
            for (int dIdx = 0, dn = myGroup.divisions.size(); dIdx < dn; dIdx++) {
                DivisionState allyDiv = myGroup.divisions.get(dIdx);
                if (allyDiv == null || allyDiv == div || !allyDiv.isCombatEffective()) continue;
                if (allyDiv.archetype != null && (allyDiv.archetype.isCarrierArchetype()
                        || allyDiv.archetype == DivisionModel.DivisionArchetype.SERVICE_GROUP)) continue;
                List<ShipAPI> aMembers = allyDiv.members;
                if (aMembers == null) continue;
                for (int i = 0, n = aMembers.size(); i < n; i++) {
                    ShipAPI a = aMembers.get(i);
                    if (a == null || a == ship || !a.isAlive() || a.isHulk() || a.isRetreating()) continue;
                    if (DivisionState.isShipUnable(a) || isSurvivalBreakOffActive(a)) continue;
                    int aOrd = a.getHullSize() != null ? a.getHullSize().ordinal() : 0;
                    if (aOrd < myOrd) continue;
                    if (a.getFluxLevel() >= 0.48f || a.getHullLevel() < 0.72f) continue;
                    Vector2f aLoc = a.getLocation();
                    if (aLoc == null) continue;
                    float dx = aLoc.x - sLoc.x;
                    float dy = aLoc.y - sLoc.y;
                    if (dx * dx + dy * dy <= allyLimSq) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /**
     * Spec 01 C2-INV-30: 60 Hz active escape helm for a captain executing Survival Horizon Break-Off.
     * Immediately arrests any forward drift INTO enemy fire and drives the ship cleanly out along the
     * all-enemy TSFC escape vector — backing/strafing shields-first while inside weapon reach so the ship
     * neither coasts 400u deeper into enemy guns nor freezes at 10 su/s turning its unshielded stern!
     */
    static void applySurvivalBreakOffEscapeHelm(
            CombatEngineAPI engine,
            ShipAPI ship,
            DivisionState div,
            ShipwideAIFlags flags,
            SurvivalHorizonState st) {
        if (engine == null || ship == null || ship.getLocation() == null || st == null) return;
        if (!st.breakingOff || st.lastDepth <= 0f || !st.hasAwayVector) return;
        if (ship.getFluxTracker() != null && ship.getFluxTracker().isOverloadedOrVenting()) return;

        Vector2f sLoc = ship.getLocation();
        float escX = st.awayX;
        float escY = st.awayY;

        // Line-passing anti-jam: if a friendly hull sits directly behind us in our escape lane, slide laterally
        // around it (toward lower hostile TSFC DPS) so we pass lines instead of backing into a friendly nose!
        BattleGroupState myGroup = resolveFriendlyBattleGroup(ship);
        ShipAPI rearBlocker = findFriendlyBlockingEscapeVector(engine, ship, myGroup, escX, escY);
        if (rearBlocker != null && rearBlocker.getLocation() != null) {
            float perpX = -escY;
            float perpY = escX;
            float relX = rearBlocker.getLocation().x - sLoc.x;
            float relY = rearBlocker.getLocation().y - sLoc.y;
            float blockSide = relX * perpX + relY * perpY;
            float slideSign = (Math.abs(blockSide) > 12f) ? -Math.signum(blockSide) : 1f;
            // Verify opposite side isn't dramatically safer from enemy guns
            float dpsChosen = evaluatePointHostileTsfDps(engine, ship.getOwner(),
                    sLoc.x + (escX * 0.74f + perpX * slideSign * 0.67f) * 320f,
                    sLoc.y + (escY * 0.74f + perpY * slideSign * 0.67f) * 320f, 40f);
            float dpsOther = evaluatePointHostileTsfDps(engine, ship.getOwner(),
                    sLoc.x + (escX * 0.74f - perpX * slideSign * 0.67f) * 320f,
                    sLoc.y + (escY * 0.74f - perpY * slideSign * 0.67f) * 320f, 40f);
            if (dpsOther + 45f < dpsChosen) {
                slideSign = -slideSign;
            }
            float bx = escX * 0.74f + perpX * slideSign * 0.67f;
            float by = escY * 0.74f + perpY * slideSign * 0.67f;
            float bl = (float) Math.sqrt(bx * bx + by * by);
            if (bl > 0.01f) {
                escX = bx / bl;
                escY = by / bl;
            }
        }

        if (flags != null) {
            float halfW = (engine.getMapWidth() > 2000f) ? (engine.getMapWidth() * 0.5f) : 9000f;
            float halfH = (engine.getMapHeight() > 2000f) ? (engine.getMapHeight() * 0.5f) : 9000f;
            float pullDist = Math.max(680f, Math.min(1100f, st.lastDepth + 340f));
            st.campScratch.set(
                    clampCoordinate(sLoc.x + escX * pullDist, -halfW + 650f, halfW - 650f),
                    clampCoordinate(sLoc.y + escY * pullDist, -halfH + 650f, halfH - 650f));
            setFlagSafe(flags, AIFlags.CAMP_LOCATION, 0.35f, st.campScratch);
        }

        float facing = ship.getFacing();
        float fx = CombatPhysicsProfile.fastCosDeg(facing);
        float fy = CombatPhysicsProfile.fastSinDeg(facing);
        float lx = -fy;
        float ly = fx;
        float fwdDotEsc = fx * escX + fy * escY;
        float leftDotEsc = lx * escX + ly * escY;

        Vector2f vel = ship.getVelocity();
        float vx = (vel != null) ? vel.x : 0f;
        float vy = (vel != null) ? vel.y : 0f;
        float vAlongEsc = vx * escX + vy * escY;
        float maxSpd = Math.max(35f, resolveUngovernedMaxSpeed(ship));
        boolean shielded = hasActiveIntactShield(ship);

        if (shielded && fwdDotEsc < 0.45f) {
            // Keep bow/shield trained onto the threat while reversing/strafing out of enemy reach!
            if (fwdDotEsc < 0.25f) {
                ship.blockCommandForOneFrame(ShipCommand.ACCELERATE);
            }
            if (vAlongEsc < maxSpd * 0.78f) {
                ship.blockCommandForOneFrame(ShipCommand.DECELERATE);
                if (fwdDotEsc < -0.18f) {
                    ship.giveCommand(ShipCommand.ACCELERATE_BACKWARDS, null, 0);
                } else if (fwdDotEsc > 0.28f) {
                    ship.giveCommand(ShipCommand.ACCELERATE, null, 0);
                }
                if (leftDotEsc > 0.20f) {
                    ship.giveCommand(ShipCommand.STRAFE_LEFT, null, 0);
                } else if (leftDotEsc < -0.20f) {
                    ship.giveCommand(ShipCommand.STRAFE_RIGHT, null, 0);
                }
            }
            // Gently keep bow facing the incoming fire vector (-st.away) so front shield never swings open
            float threatCos = -(fx * st.awayX + fy * st.awayY);
            float threatSin = -(fx * st.awayY - fy * st.awayX);
            if (threatCos < 0.82f) {
                steerBowFromCrossDot(ship, threatCos, threatSin);
            }
        } else {
            // Already facing away or shieldless: sprint cleanly along (escX, escY), never stalling while turning!
            if (fwdDotEsc < 0.55f || vAlongEsc < maxSpd * 0.55f) {
                steerBowFromCrossDot(ship, fwdDotEsc, leftDotEsc);
                if (fwdDotEsc >= 0.35f) {
                    ship.blockCommandForOneFrame(ShipCommand.ACCELERATE_BACKWARDS);
                    ship.blockCommandForOneFrame(ShipCommand.DECELERATE);
                    ship.giveCommand(ShipCommand.ACCELERATE, null, 0);
                } else {
                    ship.blockCommandForOneFrame(ShipCommand.ACCELERATE);
                    ship.blockCommandForOneFrame(ShipCommand.DECELERATE);
                    if (fwdDotEsc < -0.18f) {
                        ship.giveCommand(ShipCommand.ACCELERATE_BACKWARDS, null, 0);
                    }
                    if (leftDotEsc > 0.20f) {
                        ship.giveCommand(ShipCommand.STRAFE_LEFT, null, 0);
                    } else if (leftDotEsc < -0.20f) {
                        ship.giveCommand(ShipCommand.STRAFE_RIGHT, null, 0);
                    }
                }
            }
        }
    }

    private static ShipAPI findFriendlyBlockingEscapeVector(
            CombatEngineAPI engine,
            ShipAPI ship,
            BattleGroupState myGroup,
            float escX,
            float escY) {
        if (engine == null || ship == null || ship.getLocation() == null) return null;
        List<ShipAPI> all = engine.getShips();
        if (all == null) return null;
        int mySide = ship.getOwner();
        Vector2f sLoc = ship.getLocation();
        float myR = CombatPhysicsProfile.resolvePhysicalShieldOrHullRadius(ship);
        ShipAPI closest = null;
        float bestD = Float.MAX_VALUE;
        for (int i = 0, n = all.size(); i < n; i++) {
            ShipAPI o = all.get(i);
            if (o == null || o == ship || !o.isAlive() || o.isHulk() || o.isFighter()) continue;
            if (o.getOwner() != mySide) continue;
            Vector2f oLoc = o.getLocation();
            if (oLoc == null) continue;
            float rx = oLoc.x - sLoc.x;
            float ry = oLoc.y - sLoc.y;
            float proj = rx * escX + ry * escY;
            if (proj <= 10f) continue;
            float oR = CombatPhysicsProfile.resolvePhysicalShieldOrHullRadius(o);
            float maxAhead = myR + oR + 280f;
            if (proj > maxAhead) continue;
            float perp = Math.abs(rx * (-escY) + ry * escX);
            if (perp <= myR + oR + 85f && proj < bestD) {
                bestD = proj;
                closest = o;
            }
        }
        return closest;
    }

    /**
     * Seconds to stop closing on the threats and clear the deepest enemy gun envelope (Spec 01 C2-INV-34).
     *
     * <p>Models phase-cloak hard-flux speed collapse above 58% flux (toward Starsector's ~0.33x phase slowdown floor)
     * and slow armored/shieldless capital reverse-gear vs turn-away escape kinematics.
     */
    static float computeSurvivalTimeToEscape(ShipAPI ship, float depth, float awayX, float awayY) {
        float baseMaxSpd = resolveUngovernedMaxSpeed(ship);
        float maxSpd = Math.max(15f, baseMaxSpd);
        float decel = Math.max(10f, ship.getDeceleration());
        float closing = 0f;
        Vector2f vel = ship.getVelocity();
        if (depth > 0f && vel != null) {
            closing = Math.max(0f, -(vel.x * awayX + vel.y * awayY));
        }
        float brakingDist = closing * closing / (2f * decel);
        float escapeDist = Math.max(0f, depth) + brakingDist;
        float effEscapeSpeed = 0.80f * maxSpd;

        // 1. Phase-ship cloak-collapse speed degradation (Spec 01 C2-INV-34):
        // Starsector slows phase ships down toward ~33% top speed as hard flux climbs past soft thresholds.
        if (ShipCapabilityProfile.hasTruePhaseCloak(ship)) {
            com.fs.starfarer.api.combat.FluxTrackerAPI ft = ship.getFluxTracker();
            float fluxFrac = (ft != null && ft.getMaxFlux() > 1f) ? (ft.getCurrFlux() / ft.getMaxFlux()) : ship.getFluxLevel();
            float hardFrac = (ft != null && ft.getMaxFlux() > 1f) ? (ft.getHardFlux() / ft.getMaxFlux()) : fluxFrac;
            float phaseLoad = Math.max(fluxFrac, hardFrac * 1.15f);
            if (phaseLoad >= 0.58f) {
                float collapseNorm = Math.max(0f, Math.min(1f, (phaseLoad - 0.58f) / 0.34f));
                float phaseSpeedMult = 1.0f - 0.65f * collapseNorm; // 1.00 -> 0.35
                // Avoid double-penalizing if live PhaseCloakStats already depressed ship.getMaxSpeed() below base hull speed
                float hullBaseSpd = (ship.getHullSpec() != null && ship.getHullSpec().getEngineSpec() != null)
                        ? ship.getHullSpec().getEngineSpec().getMaxSpeed()
                        : 0f;
                float alreadyApplied = (hullBaseSpd > 10f && maxSpd < hullBaseSpd * 0.95f)
                        ? Math.max(0.35f, maxSpd / hullBaseSpd)
                        : 1.0f;
                if (phaseSpeedMult < alreadyApplied) {
                    effEscapeSpeed *= (phaseSpeedMult / alreadyApplied);
                }
            }
            return closing / decel + escapeDist / Math.max(10f, effEscapeSpeed) + 1.0f;
        }

        // 2. Slow armored / shieldless capitals & heavy cruisers: model actual reverse-gear vs turn-away kinematics
        // instead of assuming instantaneous 80% forward sprint speed out of the gun envelope.
        boolean slowHeavyHull = (ship.getHullSize() == ShipAPI.HullSize.CAPITAL_SHIP
                || ship.getHullSize() == ShipAPI.HullSize.CRUISER)
                && maxSpd < 70f
                && (BattlefieldFirepowerEvaluator.isShieldlessArmorTank(ship)
                        || !hasActiveIntactShield(ship)
                        || ship.getFluxLevel() >= 0.65f);
        if (slowHeavyHull && depth > 0f && (awayX * awayX + awayY * awayY) > 0.01f) {
            float facing = ship.getFacing();
            float fx = CombatPhysicsProfile.fastCosDeg(facing);
            float fy = CombatPhysicsProfile.fastSinDeg(facing);
            float bowDotAway = fx * awayX + fy * awayY; // -1 = bow toward enemy, +1 = bow already toward escape
            if (bowDotAway < 0.70f) {
                float align01 = Math.max(0f, Math.min(1f, (bowDotAway + 1f) * 0.5f));
                // Reverse-gear backing speed is ~54% of maxSpeed when pointed nose-on to threat, rising to 80% aligned
                float reverseEffSpeed = Math.max(10f, maxSpd * (0.54f + 0.26f * align01));
                float tReverse = closing / decel + escapeDist / reverseEffSpeed + 1.0f;
                // Alternative: turn bow onto escape vector at maxTurnRate then sprint at 78% maxSpeed
                float maxTurnRate = Math.max(6f, ship.getMaxTurnRate());
                float turnDeg = 90f * Math.max(0f, 1f - bowDotAway); // exact linear approx: 180 deg at -1, 90 deg at 0
                float tTurnAndSprint = turnDeg / maxTurnRate
                        + closing / decel
                        + escapeDist / Math.max(10f, 0.78f * maxSpd)
                        + 1.0f;
                return Math.min(tReverse, tTurnAndSprint);
            }
        }

        return closing / decel + escapeDist / Math.max(12f, effEscapeSpeed) + 1.0f;
    }

    private static float resolveCurrentHullHp(ShipAPI ship) {
        float hp = ship.getHitpoints();
        if (hp > 1f) return hp;
        return Math.max(0f, ship.getHullLevel()) * Math.max(1f, ship.getMaxHitpoints());
    }

    private static float resolveShipArmorRating(ShipAPI ship) {
        float rating = 0f;
        com.fs.starfarer.api.combat.ArmorGridAPI grid = ship.getArmorGrid();
        if (grid != null) {
            rating = grid.getArmorRating();
        }
        if (rating <= 0f && ship.getHullSpec() != null) {
            rating = ship.getHullSpec().getArmorRating();
        }
        if (rating <= 0f) {
            rating = ship.isCapital() ? 1500f : (ship.isCruiser() ? 1000f : (ship.isDestroyer() ? 550f : 300f));
        }
        return rating;
    }

    private static float resolvePrimaryThreatBearingDeg(ShipAPI ship, SurvivalHorizonState st) {
        if (st != null && st.hasAwayVector) {
            return CombatPhysicsProfile.fastAtan2Deg(-st.awayY, -st.awayX);
        }
        return (ship != null) ? ship.getFacing() : 0f;
    }

    /**
     * Evaluates armor integrity [0..1] on the ±45 deg quadrant facing {@code threatWorldDeg} via {@link com.fs.starfarer.api.combat.ArmorGridAPI}
     * (zero allocations, zero transcendental Math calls, safe null fallback for headless {@code SimArena} proxies).
     */
    static float resolveFacingQuadrantArmorIntegrity(ShipAPI ship, float threatWorldDeg) {
        if (ship == null) return 1.0f;
        try {
            com.fs.starfarer.api.combat.ArmorGridAPI grid = ship.getArmorGrid();
            if (grid != null) {
                float[][] cells = grid.getGrid();
                if (cells != null && cells.length > 0 && cells[0] != null && cells[0].length > 0) {
                    int gw = cells.length;
                    int gh = cells[0].length;
                    int leftOf = grid.getLeftOf();
                    int below = grid.getBelow();
                    float cx = (leftOf > 0 && leftOf < gw) ? leftOf : (gw - 1) * 0.5f;
                    float cy = (below > 0 && below < gh) ? below : (gh - 1) * 0.5f;
                    float relDeg = shortestAngleDiffDeg(ship.getFacing(), threatWorldDeg);
                    // Starsector armor grid local axes: +Y = bow (relDeg 0), -X = port (+90), +X = starboard (-90), -Y = stern (180)
                    float dirX = -CombatPhysicsProfile.fastSinDeg(relDeg);
                    float dirY = CombatPhysicsProfile.fastCosDeg(relDeg);
                    float maxCell = grid.getMaxArmorInCell();
                    float sum = 0f;
                    int count = 0;
                    for (int ix = 0; ix < gw; ix++) {
                        float dx = ix - cx;
                        float[] col = cells[ix];
                        if (col == null) continue;
                        int colLen = Math.min(gh, col.length);
                        for (int iy = 0; iy < colLen; iy++) {
                            float dy = iy - cy;
                            float dSq = dx * dx + dy * dy;
                            if (dSq < 0.25f) continue;
                            float dot = dx * dirX + dy * dirY;
                            if (dot <= 0f || dot * dot < 0.50f * dSq) continue; // ±45 deg facing quadrant
                            float frac = (maxCell > 0f) ? (col[iy] / maxCell) : grid.getArmorFraction(ix, iy);
                            if (Float.isNaN(frac)) continue;
                            if (frac < 0f) frac = 0f;
                            else if (frac > 1f) frac = 1f;
                            sum += frac;
                            count++;
                        }
                    }
                    if (count > 0) {
                        return Math.max(0f, Math.min(1f, sum / count));
                    }
                }
            }
            float rating = resolveShipArmorRating(ship);
            if (rating > 1f) {
                float sliceAvg = ship.getAverageArmorInSlice(threatWorldDeg, 90f);
                if (sliceAvg > 0f && !Float.isNaN(sliceAvg)) {
                    return Math.max(0f, Math.min(1f, sliceAvg / rating));
                }
            }
        } catch (Throwable ignored) {
        }
        return Math.max(0f, Math.min(1f, BattlefieldFirepowerEvaluator.computeShipArmorIntegrityRatio(ship)));
    }

    /**
     * Effective armor absorption buffer for Survival Horizon TTD.
     * When shields are absent, down, or high-flux, evaluates realistic single-quadrant facing armor protection
     * (~1.55x facing integrity, quadratically tapered once breached below 45%) instead of optimistic 3.0x whole-hull armor.
     */
    private static float resolveEffectiveArmorBuffer(
            ShipAPI ship,
            SurvivalHorizonState st,
            float armorWeight,
            boolean unshieldedOrHighFlux) {
        float w = Math.max(0.25f, armorWeight);
        if (!unshieldedOrHighFlux) {
            return st.lastArmorPool * w;
        }
        float integrity = Math.max(0f, Math.min(1f, st.lastFacingArmorIntegrity));
        // Thin breached Starsector armor loses quadratic damage-reduction efficiency below 45% integrity
        float effIntegrity = (integrity < 0.45f)
                ? (integrity * (0.55f + integrity))
                : integrity;
        float rating = resolveShipArmorRating(ship);
        // When a real ArmorGrid (or shieldless tank hull) is exposed directly to fire, cap facing-quadrant
        // armor absorption to 1.55x rating * effIntegrity rather than optimistic whole-hull 3.0x rating.
        boolean hasConcreteGridOrShieldless = (ship.getArmorGrid() != null)
                || BattlefieldFirepowerEvaluator.isShieldlessArmorTank(ship)
                || ShipCapabilityProfile.hasTruePhaseCloak(ship);
        float mult = hasConcreteGridOrShieldless ? 1.55f : SURVIVAL_ARMOR_ABSORB_MULT;
        float quadrantPool = mult * rating * effIntegrity;
        return Math.min(st.lastArmorPool, quadrantPool) * w;
    }

    /** Armor standing between the fire and the hull: {@code 3 x armor rating x bow armor integrity}. */
    private static float estimateFacingArmorPool(ShipAPI ship) {
        float rating = resolveShipArmorRating(ship);
        float integrity = resolveFacingQuadrantArmorIntegrity(ship, ship != null ? ship.getFacing() : 0f);
        return SURVIVAL_ARMOR_ABSORB_MULT * rating * Math.max(0f, Math.min(1f, integrity));
    }

    // -------------------------------------------------------------------------
    // Discipline 4: Active Incoming-Salvo Defense (Fast Missiles & Standoff Bombers)
    // -------------------------------------------------------------------------

    private static boolean canEvadeSalvo(ShipAPI ship, DivisionState div, ShipSkillProfile skillProf,
                                         DivisionRammingMode ramMode) {
        if (SALVO_SCRATCH[0] < 650f || SALVO_SCRATCH[1] > 2.10f || ship.getVelocity() == null
                || (ship.getFluxTracker() != null && ship.getFluxTracker().isOverloadedOrVenting())) return false;
        boolean negationVeto = hasActiveNegationVeto(div);
        boolean allOutCharge = div.currentIntent == DivisionIntentType.RUN_THE_GAUNTLET
                || (!negationVeto && (div.currentIntent == DivisionIntentType.PRESS_HOME
                || (skillProf != null && skillProf.isDesignedToRam && ramMode != DivisionRammingMode.OFF)));
        return !allOutCharge;
    }

    private static boolean closingIntoSalvo(ShipAPI ship) {
        Vector2f v = ship.getVelocity();
        return v.x * SALVO_SCRATCH[2] + v.y * SALVO_SCRATCH[3] > 55f;
    }

    private static void applyIncomingOrdnanceDefense(
            CombatEngineAPI engine,
            ShipAPI ship,
            DivisionState div,
            ShipwideAIFlags flags,
            ShipSkillProfile skillProf,
            DivisionRammingMode ramMode) {
        if (ship.getFluxTracker() != null && ship.getFluxTracker().isOverloadedOrVenting()) {
            return;
        }
        // Both callers have already sampled this ship in the current frame.
        float inboundDmg = SALVO_SCRATCH[0];
        float minTti = SALVO_SCRATCH[1];
        float tx = SALVO_SCRATCH[2];
        float ty = SALVO_SCRATCH[3];
        float evadeSign = SALVO_SCRATCH[4];

        // 1. Hard Vent Lockout: never drop shields to vent while >= 1100 damage of missiles/torpedoes are < 2.75s out
        //    (below 84% flux; above 84% flux let ships vent cleanly once outside close gun range instead of overloading!)
        boolean hasActiveDefense = (ship.getShield() != null && ship.getShield().getType() != ShieldAPI.ShieldType.NONE)
                || ShipCapabilityProfile.hasTruePhaseCloak(ship);
        if (hasActiveDefense && inboundDmg >= 1100f && ship.getFluxLevel() < 0.84f) {
            ship.blockCommandForOneFrame(ShipCommand.VENT_FLUX);
            stampCaptainVentVeto(engine, ship);
        }

        // Brake before a head-on impact; lateral evasion has a shorter window.
        if (canEvadeSalvo(ship, div, skillProf, ramMode)) {
            if (closingIntoSalvo(ship)) {
                ship.blockCommandForOneFrame(ShipCommand.ACCELERATE);
                if (skillProf != null && skillProf.category != null && skillProf.category.isLinearVector()) {
                    ship.blockCommandForOneFrame(ShipCommand.USE_SYSTEM);
                }
                ship.giveCommand(ShipCommand.DECELERATE, null, 0);
            }
            // Lateral side-slip on light/medium hulls to widen miss distance and reduce closing rate
            // A lone, lighter guided round with a plausible intercept can stay on
            // native evasion until the last second. Never veto an existing dodge.
            boolean covered = inboundDmg < 900f && minTti <= 1.65f && minTti > 1f
                    && (ship.isFrigate() || ship.isDestroyer())
                    && CombatPhysicsProfile.hasNeighborPdWindow(engine, ship, div, (int) SALVO_SCRATCH[5], minTti);
            if (!covered && !ship.isCapital() && minTti <= 1.65f) {
                float facing = ship.getFacing();
                float fx = CombatPhysicsProfile.fastCosDeg(facing);
                float fy = CombatPhysicsProfile.fastSinDeg(facing);
                // Ship's port (+90 deg) unit vector is (-fy, fx); desired evade world dir is (-ty * evadeSign, tx * evadeSign)
                float ex = (-ty) * evadeSign;
                float ey = tx * evadeSign;
                float portDot = (-fy) * ex + fx * ey;
                if (portDot >= 0.25f) {
                    ship.blockCommandForOneFrame(ShipCommand.STRAFE_RIGHT);
                    ship.giveCommand(ShipCommand.STRAFE_LEFT, null, 0);
                } else if (portDot <= -0.25f) {
                    ship.blockCommandForOneFrame(ShipCommand.STRAFE_LEFT);
                    ship.giveCommand(ShipCommand.STRAFE_RIGHT, null, 0);
                }
            }
        }

        // 3. Imminent Heavy Salvo Defensive Bulwark Reflex (Damper Field / Shield Fortification <= 0.85s TTI)
        if (inboundDmg >= 900f && minTti <= 0.85f && skillProf != null
                && skillProf.category == ShipSkillCategory.DEFENSIVE_BULWARK
                && !skillProf.isToggle) {
            ShipSystemAPI sys = ship.getSystem();
            if (sys != null && !sys.isActive() && !sys.isChargeup() && !sys.isCoolingDown() && !sys.isOutOfAmmo()) {
                ship.giveCommand(ShipCommand.USE_SYSTEM, null, 0);
            }
        }
    }

    // =========================================================================
    // DIVISION / BATTLEGROUP LOOKUP HELPERS
    // =========================================================================

    private static DivisionState resolveShipDivision(ShipAPI s) {
        if (s == null || s.getId() == null) return null;
        String id = s.getId();
        if (s.getOwner() == 0) {
            if (s.isAlly()) {
                return (activeAlliedGroup != null && activeAlliedGroup.shipIdToDivision != null)
                        ? activeAlliedGroup.shipIdToDivision.get(id)
                        : null;
            }
            return (activePlayerGroup != null && activePlayerGroup.shipIdToDivision != null)
                    ? activePlayerGroup.shipIdToDivision.get(id)
                    : null;
        }
        if (s.getOwner() == 1) {
            return (activeEnemyGroup != null && activeEnemyGroup.shipIdToDivision != null)
                    ? activeEnemyGroup.shipIdToDivision.get(id)
                    : null;
        }
        return null;
    }

    private static BattleGroupState resolveFriendlyBattleGroup(ShipAPI s) {
        if (s == null) return null;
        if (s.getOwner() == 0) {
            return s.isAlly() ? activeAlliedGroup : activePlayerGroup;
        }
        return (s.getOwner() == 1) ? activeEnemyGroup : null;
    }

    private static BattleGroupState resolveOpposingBattleGroup(ShipAPI s) {
        if (s == null) return null;
        return (s.getOwner() == 0) ? activeEnemyGroup : activePlayerGroup;
    }

    static boolean hasSiblingScreenOnSameAnchor(DivisionState screenDiv, DivisionState protectedDiv, int side) {
        if (screenDiv == null || protectedDiv == null) return false;
        if (side == 1) {
            return groupHasOtherScreener(activeEnemyGroup, screenDiv, protectedDiv);
        }
        return groupHasOtherScreener(activePlayerGroup, screenDiv, protectedDiv)
                || groupHasOtherScreener(activeAlliedGroup, screenDiv, protectedDiv);
    }

    private static boolean groupHasOtherScreener(
            BattleGroupState grp,
            DivisionState screenDiv,
            DivisionState protectedDiv) {
        if (grp == null || grp.divisions == null) return false;
        for (int i = 0, n = grp.divisions.size(); i < n; i++) {
            DivisionState peer = grp.divisions.get(i);
            if (peer != null && peer != screenDiv && peer.isCombatEffective()
                    && peer.currentIntent == DivisionIntentType.TAKE_SCREENING_STATION
                    && peer.targetFriendlyDivision == protectedDiv) {
                return true;
            }
        }
        return false;
    }

    // =========================================================================
    // 3c. ISOLATED / CUT-OFF SHIP AUTONOMOUS CAPTAIN RESCUE AUTHORITY (C2-INV-27)
    // =========================================================================

    public enum IsolatedRescuePhase {
        SEEK_SANCTUARY,
        TRANSIT_REAR_TO_PARENT
    }

    private static final class IsolatedCaptainState {
        boolean active = false;
        IsolatedRescuePhase phase = IsolatedRescuePhase.SEEK_SANCTUARY;
        float enteredAt = -100f;
        float lastEvalAt = -100f;
        String sanctuaryDivId = null;
        String sanctuaryLabel = "friendly rear";
        final Vector2f sanctuaryAnchor = new Vector2f();
        final Vector2f activeWaypoint = new Vector2f();
        final Vector2f steerPoint = new Vector2f();
        final Vector2f flagMoveDestScratch = new Vector2f();
        final Vector2f flagCampLocScratch = new Vector2f();
        float lastSteerBearingDeg = 0f;
        boolean hasSteerPoint = false;
        float transitSkirtSide = 0f;

        void reset() {
            active = false;
            phase = IsolatedRescuePhase.SEEK_SANCTUARY;
            enteredAt = -999f;
            lastEvalAt = -999f;
            sanctuaryDivId = null;
            sanctuaryLabel = null;
            hasSteerPoint = false;
            transitSkirtSide = 0f;
        }
    }

    private static final java.util.Map<ShipAPI, IsolatedCaptainState> ISOLATED_STATE =
            new java.util.WeakHashMap<ShipAPI, IsolatedCaptainState>();

    private static final float ISOLATED_REPLAN_INTERVAL = 0.25f;
    private static final float ISOLATED_MIN_DWELL_SEC = 3.0f;

    /** True while {@code ship} is cut off from its parent division and under autonomous Captain rescue conn. */
    public static boolean isShipIsolatedUnderCaptainRescue(ShipAPI ship) {
        if (ship == null) return false;
        IsolatedCaptainState st = ISOLATED_STATE.get(ship);
        return st != null && st.active;
    }

    /** O(1) query alias for {@link #isShipIsolatedUnderCaptainRescue(ShipAPI)} (Spec 01 C2-INV-34). */
    public static boolean isIsolatedCaptainRescueActive(ShipAPI ship) {
        return isShipIsolatedUnderCaptainRescue(ship);
    }

    /** Returns the active rescue phase ({@code SEEK_SANCTUARY} or {@code TRANSIT_REAR_TO_PARENT}) or null. */
    public static IsolatedRescuePhase getIsolatedCaptainPhase(ShipAPI ship) {
        if (ship == null) return null;
        IsolatedCaptainState st = ISOLATED_STATE.get(ship);
        return (st != null && st.active) ? st.phase : null;
    }

    /** Returns a copy of the active safe-water steering point for an isolated ship, or null if not isolated. */
    public static Vector2f getIsolatedCaptainSteerPoint(ShipAPI ship) {
        if (ship == null) return null;
        IsolatedCaptainState st = ISOLATED_STATE.get(ship);
        return (st != null && st.active && st.hasSteerPoint) ? new Vector2f(st.steerPoint) : null;
    }

    /** Returns the active sanctuary label chosen by the isolated ship's captain, or null if not isolated. */
    public static String getIsolatedCaptainSanctuaryLabel(ShipAPI ship) {
        if (ship == null) return null;
        IsolatedCaptainState st = ISOLATED_STATE.get(ship);
        return (st != null && st.active) ? st.sanctuaryLabel : null;
    }

    static void clearIsolatedCaptainRescue(ShipAPI ship, DivisionState div) {
        if (ship == null) return;
        IsolatedCaptainState st = ISOLATED_STATE.get(ship);
        if (st != null) {
            st.active = false;
            st.hasSteerPoint = false;
        }
        if (div != null && ship.getId() != null) {
            div.isolatedShipIds.remove(ship.getId());
        }
    }

    private static void enforceIsolatedCaptainFlags(ShipAPI ship, ShipwideAIFlags flags) {
        if (ship == null || flags == null) return;
        IsolatedCaptainState st = ISOLATED_STATE.get(ship);
        if (st == null || !st.active || !st.hasSteerPoint) return;
        flags.unsetFlag(AIFlags.MANEUVER_TARGET);
        flags.unsetFlag(AIFlags.HARASS_MOVE_IN);
        flags.unsetFlag(AIFlags.PURSUING);
        flags.unsetFlag(AIFlags.BACK_OFF);
        flags.unsetFlag(AIFlags.DO_NOT_BACK_OFF);
        flags.unsetFlag(AIFlags.FACING_OVERRIDE_FOR_MOVE_AND_ESCORT_MANEUVERS);
        flags.unsetFlag(AIFlags.MOVEMENT_DEST_WHILE_SIDETRACKED);
        setFlagSafe(flags, AIFlags.DO_NOT_PURSUE, 0.75f);
        setFlagSafe(flags, AIFlags.RUN_QUICKLY, 0.75f);
        st.flagMoveDestScratch.set(st.steerPoint);
        st.flagCampLocScratch.set(st.steerPoint);
        setFlagSafe(flags, AIFlags.MOVEMENT_DEST, 0.75f, st.flagMoveDestScratch);
        setFlagSafe(flags, AIFlags.CAMP_LOCATION, 0.75f, st.flagCampLocScratch);
        // Spec 01 C2-INV-34 / C2-INV-37 Wave 3.3: Clear stale target overrides via public ShipAIPlugin bridge
        // throughout SEEK_SANCTUARY and TRANSIT_REAR_TO_PARENT so the cut-off hull is never pulled back into combat.
        applyPublicTargetOverride(ship, null);
    }

    /**
     * Spec 01 C2-INV-27: Evaluates whether {@code ship} is cut off from its parent division by hostile TSFC threat
     * (or critically detached behind enemy lines), transfers temporary conn from the division leader to
     * {@link ShipCaptainAI}, pilots the ship outside enemy threat envelopes to friendly sanctuary waters and
     * around the friendly rear area, and reattaches it once safely back in the parent division's vicinity.
     *
     * @return {@code true} if {@code ship} is currently under autonomous isolated Captain rescue conn.
     */
    public static boolean evaluateAndApplyIsolatedCaptainRescue(
            CombatEngineAPI engine,
            ShipAPI ship,
            DivisionState div,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup,
            ShipwideAIFlags flags) {
        if (engine == null || ship == null || div == null || !ship.isAlive() || ship.isHulk()
                || ship.isFighter() || ship.isStation() || ship.isStationModule()) {
            clearIsolatedCaptainRescue(ship, div);
            return false;
        }
        String shipId = ship.getId();
        IsolatedCaptainState st = ISOLATED_STATE.get(ship);
        boolean directOrder = shipId != null && div.directOrderShipIds != null && div.directOrderShipIds.contains(shipId);
        // Hard aborts always cancel rescue (explicit player/OTC override, full assault, retreat, or gauntlet breakout).
        boolean hardAbort = directOrder
                || ship.isRetreating()
                || OtcAI.isPlayerManuallyPiloting(engine, ship)
                || OtcAI.isFullAssaultActive(engine, myGroup)
                || div.isEliminateEnemyOrder()
                || div.isAssaultObjectiveOrder()
                || div.currentIntent == DivisionIntentType.RUN_THE_GAUNTLET;
        // Spec 01 C2-INV-34: Aggressive division-wide intents block NEW rescue entry, but MUST NOT prematurely
        // abort an ALREADY-ACTIVE isolated rescue mid-escape simply because the distant parent division shifted to
        // CLOSE_UP / PRESS_HOME / GIVE_GENERAL_CHASE while the straggler is still crossing enemy space!
        boolean entryBlockedByIntent = div.currentIntent == DivisionIntentType.GIVE_GENERAL_CHASE
                || div.currentIntent == DivisionIntentType.PRESS_HOME
                || div.currentIntent == DivisionIntentType.CLOSE_UP;
        if (hardAbort || ((st == null || !st.active) && entryBlockedByIntent)) {
            clearIsolatedCaptainRescue(ship, div);
            return false;
        }

        Vector2f sLoc = ship.getLocation();
        if (sLoc == null) return false;
        float now = engine.getTotalElapsedTime(false);

        // O(1) zero-allocation 60 Hz fast path: if not currently isolated and not flagged as a detached straggler
        // by OtcAI telemetry, only inspect ships separated by extreme distance (>= 2400u * wScale) from parent.
        boolean inDetachedSet = shipId != null && div.detachedStragglerIds != null && div.detachedStragglerIds.contains(shipId);
        if ((st == null || !st.active) && !inDetachedSet) {
            Vector2f quickAnchor = (div.flagship != null && div.flagship != ship && div.flagship.isAlive()
                    && !div.flagship.isHulk() && div.flagship.getLocation() != null)
                    ? div.flagship.getLocation()
                    : div.centroid;
            if (quickAnchor == null) return false;
            float wScaleQuick = CombatPhysicsProfile.getWeaponRangeScale(engine);
            float qdx = sLoc.x - quickAnchor.x;
            float qdy = sLoc.y - quickAnchor.y;
            float extremeThresh = 2400f * wScaleQuick;
            if ((qdx * qdx + qdy * qdy) < extremeThresh * extremeThresh) {
                return false;
            }
        }

        if (div.countAliveMembers() < 2) {
            clearIsolatedCaptainRescue(ship, div);
            return false;
        }

        if (st == null) {
            st = new IsolatedCaptainState();
            ISOLATED_STATE.put(ship, st);
        }
        if (st.lastEvalAt >= 0f && now < st.lastEvalAt - 0.5f) {
            st.reset();
        }

        // 4 Hz replanning cadence (immediate on first check or transition); re-assert steer flags at 60 Hz in between.
        if (st.lastEvalAt >= 0f && (now - st.lastEvalAt) < ISOLATED_REPLAN_INTERVAL) {
            if (st.active) {
                if (shipId != null) div.isolatedShipIds.add(shipId);
                enforceIsolatedCaptainFlags(ship, flags);
                return true;
            }
            return false;
        }
        st.lastEvalAt = now;

        float wScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        Vector2f parentAnchor = resolveParentCoreAnchor(div, ship);
        if (parentAnchor == null) {
            clearIsolatedCaptainRescue(ship, div);
            return false;
        }

        float distToParent = DivisionCommanderAI.distance(sLoc, parentAnchor);
        float coreRadius = Math.max(480f * wScale, Math.min(1400f * wScale, div.stationKeepingRadius));
        float detachDistFloor = Math.max(1.60f * coreRadius, 1550f * wScale);
        float reattachDistCeil = Math.max(1.35f * coreRadius, 1280f * wScale);
        float sisterReattachCeil = Math.max(1.25f * coreRadius, 1150f * wScale);

        // Measure distance to the nearest non-isolated sister in the same division so ships fighting together in a
        // coherent sub-group are NEVER falsely marked isolated simply because the flagship moved off!
        float nearestSisterDist = Float.MAX_VALUE;
        List<ShipAPI> members = div.members;
        if (members != null) {
            for (int i = 0, n = members.size(); i < n; i++) {
                ShipAPI m = members.get(i);
                if (m == null || m == ship || !m.isAlive() || m.isHulk() || m.isExpired() || m.getLocation() == null) continue;
                String mid = m.getId();
                if (mid != null && div.isolatedShipIds.contains(mid)) continue;
                float dm = DivisionCommanderAI.distance(sLoc, m.getLocation());
                if (dm < nearestSisterDist) nearestSisterDist = dm;
            }
        }

        if (!st.active && (nearestSisterDist < detachDistFloor
                || (!inDetachedSet && distToParent < Math.max(2.60f * coreRadius, 2450f * wScale))
                || distToParent < Math.max(1.65f * coreRadius, 1700f * wScale))) {
            return false;
        }

        int mySide = ship.getOwner();
        float shipBufEhp = BattlefieldFirepowerEvaluator.computeShipPursuitSurvivalBuffer(ship, 1.0f);
        float shipEscSec = BattlefieldFirepowerEvaluator.computeShipEscapeHorizonSeconds(ship, false);
        float safeDpsCeiling = Math.max(48f, (shipBufEhp / Math.max(1.8f, shipEscSec * 1.45f)) * 0.55f);

        float directCorridorDps = computeCorridorHostileTsfDps(engine, mySide, myGroup, sLoc, parentAnchor);
        float interveningEnemyTsf = computeInterveningEnemyBlockadeTsf(engine, mySide, sLoc, parentAnchor, wScale);
        float ownTsf = Math.max(4f, BattlefieldFirepowerEvaluator.computeEffectiveShipCombatPower(ship));
        boolean chordPhysicallyBlocked = interveningEnemyTsf >= Math.max(ownTsf * 0.90f, 12f);
        boolean directCorridorInterdicted = st.active
                ? (directCorridorDps > safeDpsCeiling || chordPhysicallyBlocked)
                : (chordPhysicallyBlocked && directCorridorDps > safeDpsCeiling * 1.15f);
        float nearestEnemyDist = findNearestVisibleEnemyDist(engine, mySide, sLoc);

        if (!st.active) {
            // Spec 01 C2-INV-30: Never hijack a ship that is actively executing Survival Horizon Break-Off inside live
            // enemy fire OR already adjacent (<= 850u) to a healthy equal/larger friendly warship that can cover it!
            // Stripping CAPTAIN_BREAK_OFF at 81% flux to initiate a slow 180 deg isolated-rescue turn is fatal.
            if (isSurvivalBreakOffActive(ship) && CombatPhysicsProfile.isInsideLiveEnemyGunEnvelope(engine, ship)) {
                return false;
            }
            if (hasFreshReliefPartner(engine, ship, null, myGroup)
                    && CombatPhysicsProfile.isInsideLiveEnemyGunEnvelope(engine, ship)) {
                return false;
            }
            // A healthy ship already safely in friendly rear space far from enemies should simply use normal
            // wide-skirt rejoinWaypoint instead of full 2-phase sanctuary rescue.
            float safeYDirCheck = (mySide == 0) ? -1f : 1f;
            float halfWCheck = (engine.getMapWidth() > 2000f) ? (engine.getMapWidth() * 0.5f) : 9000f;
            float halfHCheck = (engine.getMapHeight() > 2000f) ? (engine.getMapHeight() * 0.5f) : 9000f;
            float wallMarginCheck = Math.min(1050f, Math.max(700f, Math.min(halfWCheck, halfHCheck) * 0.11f));
            Vector2f rearCheck = computeFriendlyRearAnchor(
                    myGroup, enemyGroup, sLoc, safeYDirCheck, halfWCheck, halfHCheck, wallMarginCheck, wScale);
            boolean alreadySafeInFriendlyRear = ((mySide == 0)
                    ? (sLoc.y <= rearCheck.y + 850f * wScale)
                    : (sLoc.y >= rearCheck.y - 850f * wScale))
                    && ship.getHullLevel() >= 0.70f
                    && nearestEnemyDist >= 1450f * wScale;
            if (alreadySafeInFriendlyRear) {
                return false;
            }
            boolean severeCutOff = distToParent >= Math.max(2.60f * coreRadius, 2450f * wScale)
                    && (ship.getHullLevel() < 0.50f || (chordPhysicallyBlocked && nearestEnemyDist < 1750f * wScale));
            if (!directCorridorInterdicted && !severeCutOff) {
                return false;
            }
            // Transfer temporary command authority to ShipCaptainAI
            st.active = true;
            st.enteredAt = now;
            st.phase = IsolatedRescuePhase.SEEK_SANCTUARY;
            st.hasSteerPoint = false;
            clearSurvivalBreakOff(ship);
            if (shipId != null) {
                div.isolatedShipIds.add(shipId);
            }
            planIsolatedCaptainRoute(engine, ship, div, myGroup, enemyGroup, parentAnchor,
                    directCorridorInterdicted, nearestEnemyDist, safeDpsCeiling, wScale, st);
            DivisionCombatLog.logCaptainIsolatedRescue(div, ship, now, st.sanctuaryLabel, distToParent);
            enforceIsolatedCaptainFlags(ship, flags);
            return true;
        }

        // Currently isolated: check clean reattachment to parent division (flagship/core OR safe sister proximity)
        boolean dwellElapsed = (now - st.enteredAt) >= ISOLATED_MIN_DWELL_SEC;
        boolean closeToParentOrSister = (distToParent <= reattachDistCeil)
                || (nearestSisterDist <= sisterReattachCeil);
        boolean tightlyRejoined = (distToParent <= 850f * wScale) || (nearestSisterDist <= 850f * wScale);
        boolean localWaterSafe = tightlyRejoined
                || evaluatePointHostileTsfDps(engine, mySide, sLoc.x, sLoc.y, 120f) <= safeDpsCeiling * 0.75f;
        if (dwellElapsed && closeToParentOrSister && !directCorridorInterdicted && localWaterSafe) {
            st.active = false;
            st.hasSteerPoint = false;
            if (shipId != null) {
                div.isolatedShipIds.remove(shipId);
            }
            DivisionCombatLog.logCaptainReattached(div, ship, now);
            return false;
        }

        // Continue autonomous 2-phase safe-water captain pilotage
        clearSurvivalBreakOff(ship);
        if (shipId != null) {
            div.isolatedShipIds.add(shipId);
        }
        planIsolatedCaptainRoute(engine, ship, div, myGroup, enemyGroup, parentAnchor,
                directCorridorInterdicted, nearestEnemyDist, safeDpsCeiling, wScale, st);
        enforceIsolatedCaptainFlags(ship, flags);
        return true;
    }

    private static Vector2f resolveParentCoreAnchor(DivisionState div, ShipAPI isolatedShip) {
        if (div == null) return null;
        if (div.flagship != null && div.flagship != isolatedShip
                && div.flagship.isAlive() && !div.flagship.isHulk()
                && div.flagship.getLocation() != null
                && !div.detachedStragglerIds.contains(div.flagship.getId())
                && !div.isolatedShipIds.contains(div.flagship.getId())) {
            return div.flagship.getLocation();
        }
        float sx = 0f, sy = 0f;
        int cnt = 0;
        List<ShipAPI> members = div.members;
        if (members != null) {
            for (int i = 0, n = members.size(); i < n; i++) {
                ShipAPI m = members.get(i);
                if (m == null || m == isolatedShip || !m.isAlive() || m.isHulk() || m.isExpired() || m.getLocation() == null) continue;
                String id = m.getId();
                if (id != null && (div.detachedStragglerIds.contains(id) || div.isolatedShipIds.contains(id))) continue;
                sx += m.getLocation().x;
                sy += m.getLocation().y;
                cnt++;
            }
        }
        if (cnt > 0) {
            return new Vector2f(sx / cnt, sy / cnt);
        }
        return (div.centroid != null) ? new Vector2f(div.centroid) : null;
    }

    private static float findNearestVisibleEnemyDist(CombatEngineAPI engine, int mySide, Vector2f pt) {
        if (engine == null || pt == null) return Float.MAX_VALUE;
        List<ShipAPI> all = engine.getShips();
        if (all == null) return Float.MAX_VALUE;
        float bestSq = Float.MAX_VALUE;
        for (int i = 0, n = all.size(); i < n; i++) {
            ShipAPI e = all.get(i);
            if (e == null || !e.isAlive() || e.isHulk() || e.isFighter()) continue;
            if (e.getOwner() == mySide || e.getOwner() == 100) continue;
            if (!OtcAI.isShipVisibleToSide(engine, mySide, e)) continue;
            Vector2f eLoc = e.getLocation();
            if (eLoc == null) continue;
            float dx = eLoc.x - pt.x;
            float dy = eLoc.y - pt.y;
            float dSq = dx * dx + dy * dy;
            if (dSq < bestSq) bestSq = dSq;
        }
        return (bestSq < Float.MAX_VALUE * 0.5f) ? (float) Math.sqrt(bestSq) : Float.MAX_VALUE;
    }

    /**
     * Measures total live visible enemy combat TSF physically positioned BETWEEN {@code from} and {@code to}
     * (projection strictly inside {@code [0.12, 0.88]} along the chord and within perpendicular interdiction width),
     * distinguishing true enemy encirclement/cutoff from an enemy battle line merely sitting ahead of the whole division.
     */
    private static float computeInterveningEnemyBlockadeTsf(
            CombatEngineAPI engine,
            int mySide,
            Vector2f from,
            Vector2f to,
            float wScale) {
        if (engine == null || from == null || to == null) return 0f;
        List<ShipAPI> all = engine.getShips();
        if (all == null || all.isEmpty()) return 0f;
        float dx = to.x - from.x;
        float dy = to.y - from.y;
        float lenSq = dx * dx + dy * dy;
        if (lenSq < 640000f) return 0f; // < 800u chord cannot be physically cut off
        float len = (float) Math.sqrt(lenSq);
        float ux = dx / len;
        float uy = dy / len;
        float sumTsf = 0f;
        for (int i = 0, n = all.size(); i < n; i++) {
            ShipAPI e = all.get(i);
            if (e == null || !e.isAlive() || e.isHulk() || e.isFighter()) continue;
            if (e.getOwner() == mySide || e.getOwner() == 100) continue;
            if (e.isRetreating() || DivisionState.isShipUnable(e)) continue;
            if (!OtcAI.isShipVisibleToSide(engine, mySide, e)) continue;
            Vector2f eLoc = e.getLocation();
            if (eLoc == null) continue;
            float rx = eLoc.x - from.x;
            float ry = eLoc.y - from.y;
            float proj = rx * ux + ry * uy;
            float frac = proj / len;
            if (frac < 0.12f || frac > 0.88f) continue;
            float perp = Math.abs(rx * (-uy) + ry * ux);
            BattlefieldFirepowerEvaluator.ShipFirepowerRose rose = BattlefieldFirepowerEvaluator.getShipRose(e);
            float eReach = (rose != null && rose.maxGeneralRange > 120f) ? rose.maxGeneralRange : (1000f * wScale);
            float blockWidth = Math.max(720f * wScale, Math.min(1150f * wScale, eReach * 0.78f));
            if (perp <= blockWidth) {
                sumTsf += BattlefieldFirepowerEvaluator.computeEffectiveShipCombatPower(e);
            }
        }
        return sumTsf;
    }

    /**
     * Evaluates peak hostile TSFC firepower + reinforcement spawn-chute hazard along the interior of chord A -> B.
     */
    private static float computeCorridorHostileTsfDps(
            CombatEngineAPI engine,
            int mySide,
            BattleGroupState myGroup,
            Vector2f from,
            Vector2f to) {
        if (engine == null || from == null || to == null) return 0f;
        List<ShipAPI> all = engine.getShips();
        if (all == null || all.isEmpty()) return 0f;
        float dx = to.x - from.x;
        float dy = to.y - from.y;
        float chordLen = (float) Math.sqrt(dx * dx + dy * dy);
        if (chordLen < 120f) return 0f;

        int samples = Math.max(3, Math.min(7, (int) Math.ceil(chordLen / 750f)));
        float peakDps = 0f;
        Vector2f samplePt = new Vector2f();
        for (int s = 1; s < samples; s++) {
            float frac = (float) s / (float) samples;
            float sx = from.x + dx * frac;
            float sy = from.y + dy * frac;
            samplePt.set(sx, sy);
            float pointDps = evaluatePointHostileTsfDps(engine, mySide, sx, sy, 90f);
            float gateDanger = BattlefieldFirepowerEvaluator.computeEnemySpawnCorridorDanger(myGroup, samplePt);
            if (gateDanger > 0.12f) {
                pointDps += gateDanger * 420f;
            }
            if (pointDps > peakDps) {
                peakDps = pointDps;
            }
        }
        return peakDps;
    }

    /**
     * Evaluates total live visible hostile TSFC firepower able to threaten point {@code (px, py)} including an
     * extra standoff buffer {@code bufferPad} so isolated ships skirt comfortably outside enemy weapon envelopes.
     */
    private static float evaluatePointHostileTsfDps(
            CombatEngineAPI engine,
            int mySide,
            float px,
            float py,
            float bufferPad) {
        List<ShipAPI> all = engine.getShips();
        if (all == null) return 0f;
        float wScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        float maxScan = (2200f * wScale) + bufferPad;
        float maxScanSq = maxScan * maxScan;
        float sumDps = 0f;
        for (int i = 0, n = all.size(); i < n; i++) {
            ShipAPI e = all.get(i);
            if (e == null || !e.isAlive() || e.isHulk() || e.isFighter()) continue;
            if (e.getOwner() == mySide || e.getOwner() == 100) continue;
            if (e.isRetreating() || DivisionState.isShipUnable(e)) continue;
            if (!OtcAI.isShipVisibleToSide(engine, mySide, e)) continue;
            Vector2f eLoc = e.getLocation();
            if (eLoc == null) continue;
            float ex = px - eLoc.x;
            float ey = py - eLoc.y;
            float dSq = ex * ex + ey * ey;
            if (dSq > maxScanSq) continue;

            BattlefieldFirepowerEvaluator.ShipFirepowerRose rose = BattlefieldFirepowerEvaluator.getShipRose(e);
            float dps = BattlefieldFirepowerEvaluator.sampleBearingThreatDpsAtPoint(e, rose, px, py);
            if (bufferPad > 10f && dSq > 1f) {
                // Over a multi-second transit chord, a hostile ship within weapon reach + standoff buffer can pivot
                // its main battery onto the passing ship; evaluate both bearing DPS and omni-pivot sustained threat.
                float dist = (float) Math.sqrt(dSq);
                float eReach = (rose != null && rose.maxGeneralRange > 120f)
                        ? rose.maxGeneralRange
                        : (1000f * wScale);
                if (dist < eReach + bufferPad) {
                    float t = (dist <= eReach)
                            ? 1.0f
                            : Math.max(0f, 1.0f - (dist - eReach) / Math.max(50f, bufferPad));
                    float omniDps;
                    if (rose != null && rose.peakSectorSustained > 10f) {
                        omniDps = rose.peakSectorSustained * 0.72f * t;
                    } else {
                        omniDps = BattlefieldFirepowerEvaluator.computeEffectiveShipCombatPower(e) * 9.0f * t;
                    }
                    if (omniDps > dps) dps = omniDps;
                }
            }
            sumDps += dps;
        }
        return sumDps;
    }

    private static void planIsolatedCaptainRoute(
            CombatEngineAPI engine,
            ShipAPI ship,
            DivisionState parentDiv,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup,
            Vector2f parentAnchor,
            boolean directCorridorInterdicted,
            float nearestEnemyDist,
            float safeDpsCeiling,
            float wScale,
            IsolatedCaptainState st) {

        Vector2f sLoc = ship.getLocation();
        int mySide = ship.getOwner();
        float maxSpd = Math.max(40f, resolveUngovernedMaxSpeed(ship));
        float safeYDir = (mySide == 0) ? -1f : 1f;
        float halfW = (engine.getMapWidth() > 2000f) ? (engine.getMapWidth() * 0.5f) : 9000f;
        float halfH = (engine.getMapHeight() > 2000f) ? (engine.getMapHeight() * 0.5f) : 9000f;
        float wallMargin = Math.min(1050f, Math.max(700f, Math.min(halfW, halfH) * 0.11f));

        // Compute the friendly fleet rear sanctuary anchor (behind friendly CoG, opposite enemy CoG)
        Vector2f fleetRearAnchor = computeFriendlyRearAnchor(myGroup, enemyGroup, sLoc, safeYDir, halfW, halfH, wallMargin, wScale);

        // Select the safest reachable friendly sanctuary division (e.g. Frigate Div 3 / 5 to the southwest) or fleet rear.
        // Prefer nearby safe friendly divisions over a distant empty fleetRearAnchor so rescued ships rally to living
        // friendly guns rather than flying 5,000u into the back corner of the map.
        DivisionState bestSanctuaryDiv = null;
        Vector2f bestSanctuaryPos = new Vector2f(fleetRearAnchor);
        String bestSanctuaryLabel = "friendly rear";
        float rearChordDps = computeCorridorHostileTsfDps(engine, mySide, myGroup, sLoc, fleetRearAnchor);
        float rearLocalDps = evaluatePointHostileTsfDps(engine, mySide, fleetRearAnchor.x, fleetRearAnchor.y, 260f);
        float bestSanctuaryScore = -DivisionCommanderAI.distance(sLoc, fleetRearAnchor) * 0.17f
                - rearChordDps * 4.5f - rearLocalDps * 4.0f;

        BattleGroupState[] friendlyGroups = (mySide == 0)
                ? new BattleGroupState[]{myGroup, (myGroup == activePlayerGroup ? activeAlliedGroup : activePlayerGroup)}
                : new BattleGroupState[]{myGroup};
        for (int g = 0; g < friendlyGroups.length; g++) {
            BattleGroupState grp = friendlyGroups[g];
            if (grp == null || grp.divisions == null) continue;
            for (int i = 0, n = grp.divisions.size(); i < n; i++) {
                DivisionState fDiv = grp.divisions.get(i);
                if (fDiv == null || fDiv == parentDiv || !fDiv.isAbleCombatEffective()) continue;
                if (fDiv.currentIntent == DivisionIntentType.RUN_THE_GAUNTLET) continue;
                float fTsf = fDiv.getLiveTsfPower();
                if (fTsf < 10f || fDiv.centroid == null) continue;
                Vector2f candPos = new Vector2f(
                        clampCoordinate(fDiv.centroid.x, -halfW + wallMargin, halfW - wallMargin),
                        clampCoordinate(fDiv.centroid.y + safeYDir * (380f * wScale), -halfH + wallMargin, halfH - wallMargin));
                float dCand = DivisionCommanderAI.distance(sLoc, candPos);
                float chordDps = computeCorridorHostileTsfDps(engine, mySide, myGroup, sLoc, candPos);
                float localDps = evaluatePointHostileTsfDps(engine, mySide, candPos.x, candPos.y, 240f);
                float gateD = BattlefieldFirepowerEvaluator.computeEnemySpawnCorridorDanger(myGroup, candPos);
                float fScore = Math.min(260f, fTsf * 4.2f)
                        + (fDiv.localForceRatio >= 0.80f ? 160f : -160f)
                        - dCand * 0.16f
                        - chordDps * 5.2f
                        - localDps * 4.5f
                        - gateD * 950f;
                if (fDiv.id != null && fDiv.id.equals(st.sanctuaryDivId)) {
                    fScore += 140f; // sanctuary hysteresis
                }
                if (fScore > bestSanctuaryScore) {
                    bestSanctuaryScore = fScore;
                    bestSanctuaryDiv = fDiv;
                    bestSanctuaryPos.set(candPos);
                    bestSanctuaryLabel = "\"" + fDiv.displayName + "\"";
                }
            }
        }
        st.sanctuaryDivId = (bestSanctuaryDiv != null) ? bestSanctuaryDiv.id : null;
        st.sanctuaryLabel = bestSanctuaryLabel;
        st.sanctuaryAnchor.set(bestSanctuaryPos);

        float localHostileDps = evaluatePointHostileTsfDps(engine, mySide, sLoc.x, sLoc.y, 220f);
        float distToSanctuary = DivisionCommanderAI.distance(sLoc, bestSanctuaryPos);
        boolean behindFriendlyRearLine = (mySide == 0)
                ? (sLoc.y <= fleetRearAnchor.y + 1150f * wScale)
                : (sLoc.y >= fleetRearAnchor.y - 1150f * wScale);
        // Only treat ship as having reached friendly sanctuary when it is actually near its sanctuary division
        // or already behind the friendly fleet rear line (never merely because nearest enemy is > 1650u while still
        // trapped behind enemy lines on the enemy side of the battlefield!).
        boolean inSafeFriendlyWaters = (localHostileDps <= safeDpsCeiling * 0.25f)
                && (distToSanctuary <= 1550f * wScale || behindFriendlyRearLine);

        if (st.phase == IsolatedRescuePhase.SEEK_SANCTUARY) {
            if (inSafeFriendlyWaters || (!directCorridorInterdicted && nearestEnemyDist >= 1350f * wScale)) {
                st.phase = IsolatedRescuePhase.TRANSIT_REAR_TO_PARENT;
            }
        } else {
            // If chased back into heavy hostile fire before reaching parent, drop back to SEEK_SANCTUARY
            if (localHostileDps > safeDpsCeiling * 0.90f && distToSanctuary > 1700f * wScale) {
                st.phase = IsolatedRescuePhase.SEEK_SANCTUARY;
            }
        }

        if (st.phase == IsolatedRescuePhase.SEEK_SANCTUARY) {
            st.activeWaypoint.set(bestSanctuaryPos);
            computeIsolatedSafeSteerPoint(engine, mySide, myGroup, sLoc, st.activeWaypoint, maxSpd, halfW, halfH, wallMargin, wScale, st);
        } else {
            // Phase 2: TRANSIT_REAR_TO_PARENT — circle behind friendly rear area until direct chord to parent is clear
            if (!directCorridorInterdicted) {
                st.activeWaypoint.set(parentAnchor);
                st.steerPoint.set(
                        clampCoordinate(parentAnchor.x, -halfW + wallMargin, halfW - wallMargin),
                        clampCoordinate(parentAnchor.y, -halfH + wallMargin, halfH - wallMargin));
            } else {
                Vector2f rearLeg = computeRearTransitWaypoint(
                        engine, mySide, myGroup, enemyGroup, sLoc, parentAnchor, fleetRearAnchor,
                        behindFriendlyRearLine, localHostileDps, safeDpsCeiling, halfW, halfH, wallMargin, wScale, st);
                st.activeWaypoint.set(rearLeg);
                computeIsolatedSafeSteerPoint(engine, mySide, myGroup, sLoc, st.activeWaypoint, maxSpd, halfW, halfH, wallMargin, wScale, st);
            }
        }
    }

    private static Vector2f computeFriendlyRearAnchor(
            BattleGroupState myGroup,
            BattleGroupState enemyGroup,
            Vector2f fallbackLoc,
            float safeYDir,
            float halfW,
            float halfH,
            float wallMargin,
            float wScale) {
        float fx = (myGroup != null && myGroup.fleetCentroid != null && (myGroup.fleetCentroid.x != 0f || myGroup.fleetCentroid.y != 0f))
                ? myGroup.fleetCentroid.x : (fallbackLoc != null ? fallbackLoc.x : 0f);
        float fy = (myGroup != null && myGroup.fleetCentroid != null && (myGroup.fleetCentroid.x != 0f || myGroup.fleetCentroid.y != 0f))
                ? myGroup.fleetCentroid.y : (fallbackLoc != null ? fallbackLoc.y : 0f);

        // Anchor behind the most rear-ward friendly non-carrier/main-body cluster so rear transit stays clear of the front line
        if (myGroup != null && myGroup.divisions != null) {
            float rearMostY = fy;
            float rearMostX = fx;
            boolean foundRear = false;
            for (int i = 0, n = myGroup.divisions.size(); i < n; i++) {
                DivisionState d = myGroup.divisions.get(i);
                if (d == null || !d.isAbleCombatEffective() || d.centroid == null) continue;
                if (!foundRear
                        || (safeYDir < 0f && d.centroid.y < rearMostY)
                        || (safeYDir > 0f && d.centroid.y > rearMostY)) {
                    rearMostY = d.centroid.y;
                    rearMostX = d.centroid.x;
                    foundRear = true;
                }
            }
            if (foundRear) {
                fx = fx * 0.45f + rearMostX * 0.55f;
                fy = rearMostY;
            }
        }
        float rearOffset = 1350f * wScale;
        return new Vector2f(
                clampCoordinate(fx, -halfW + wallMargin, halfW - wallMargin),
                clampCoordinate(fy + safeYDir * rearOffset, -halfH + wallMargin, halfH - wallMargin));
    }

    private static Vector2f computeRearTransitWaypoint(
            CombatEngineAPI engine,
            int mySide,
            BattleGroupState myGroup,
            BattleGroupState enemyGroup,
            Vector2f sLoc,
            Vector2f parentAnchor,
            Vector2f fleetRearAnchor,
            boolean alreadyBehindFriendlyRear,
            float localHostileDps,
            float safeDpsCeiling,
            float halfW,
            float halfH,
            float wallMargin,
            float wScale,
            IsolatedCaptainState st) {
        // Candidate 1: Wide out-of-contact tangent around intervening enemy divisions (committed side via st.transitSkirtSide!)
        // Candidate 2: Swing laterally past parent's X in the friendly rear band before turning up to parent
        // Candidate 3: Swing through friendly rear anchor (only when NOT already safe and clear on a flank bypass)
        BattleGroupState oppGroup = (enemyGroup != null) ? enemyGroup : resolveOpposingBattleGroupForSide(mySide);
        float prevSideHint = (st != null) ? st.transitSkirtSide : 0f;
        float[] chosenSide = new float[]{prevSideHint};
        Vector2f wideTangent = DivisionFormationNavigator.computeOutOfContactRoutePoint(
                engine, mySide, sLoc, parentAnchor, null, null, prevSideHint,
                oppGroup, chosenSide);
        if (st != null && Math.abs(chosenSide[0]) > 0.5f) {
            st.transitSkirtSide = Math.signum(chosenSide[0]);
        }
        wideTangent.set(
                clampCoordinate(wideTangent.x, -halfW + wallMargin, halfW - wallMargin),
                clampCoordinate(wideTangent.y, -halfH + wallMargin, halfH - wallMargin));

        // Spec 01 C2-INV-28 / C2-INV-30: Once in TRANSIT_REAR_TO_PARENT and already out of hostile fire
        // (localHostileDps <= 0.25x), take the clear wide out-of-contact tangent around the flank whenever its
        // apex is safe and outside the enemy spawn gate (computeIsolatedSafeSteerPoint handles 16-bearing local
        // gun-envelope skirting along leg 1, eliminating sawtooth ping-pong at the behindFriendlyRearLine boundary!).
        float lateralSpan = Math.abs(parentAnchor.x - sLoc.x);
        if (alreadyBehindFriendlyRear && lateralSpan < 2400f * wScale) {
            return wideTangent;
        }
        float curDistToRear = DivisionCommanderAI.distance(sLoc, fleetRearAnchor);
        float wideLeg1Dist = DivisionCommanderAI.distance(sLoc, wideTangent);
        float wideDistToParent = DivisionCommanderAI.distance(wideTangent, parentAnchor);
        float rearRoundTrip = curDistToRear + DivisionCommanderAI.distance(fleetRearAnchor, parentAnchor);
        boolean antiBacktrackBypass = localHostileDps <= safeDpsCeiling * 0.25f
                && lateralSpan < 3400f * wScale
                && (wideLeg1Dist + wideDistToParent) < rearRoundTrip * 0.96f;
        boolean wideClear = false;
        if (alreadyBehindFriendlyRear || antiBacktrackBypass) {
            float wideLeg1Dps = computeCorridorHostileTsfDps(engine, mySide, myGroup, sLoc, wideTangent);
            float wideLocalDps = evaluatePointHostileTsfDps(engine, mySide, wideTangent.x, wideTangent.y, 60f);
            float wideGate = BattlefieldFirepowerEvaluator.computeEnemySpawnCorridorDanger(myGroup, wideTangent);
            if (wideLeg1Dps <= safeDpsCeiling * 1.65f && wideLocalDps <= safeDpsCeiling * 0.85f && wideGate < 0.20f) {
                wideClear = true;
            }
        }
        if (wideClear) {
            return wideTangent;
        }

        Vector2f rearPastParentX = new Vector2f(
                clampCoordinate(parentAnchor.x, -halfW + wallMargin, halfW - wallMargin),
                clampCoordinate(fleetRearAnchor.y, -halfH + wallMargin, halfH - wallMargin));

        Vector2f[] candidates = (alreadyBehindFriendlyRear && lateralSpan >= 2400f * wScale)
                ? new Vector2f[]{wideTangent, rearPastParentX}
                : (alreadyBehindFriendlyRear
                        ? new Vector2f[]{wideTangent}
                        : new Vector2f[]{wideTangent, fleetRearAnchor, rearPastParentX});
        Vector2f best = wideTangent;
        float bestScore = -Float.MAX_VALUE;
        for (int i = 0; i < candidates.length; i++) {
            Vector2f c = candidates[i];
            float dLeg1 = DivisionCommanderAI.distance(sLoc, c);
            if (dLeg1 < 450f * wScale) continue;
            float dLeg2 = DivisionCommanderAI.distance(c, parentAnchor);
            float dps1 = computeCorridorHostileTsfDps(engine, mySide, myGroup, sLoc, c);
            float dps2 = computeCorridorHostileTsfDps(engine, mySide, myGroup, c, parentAnchor);
            float localC = evaluatePointHostileTsfDps(engine, mySide, c.x, c.y, 90f);
            float gateC = BattlefieldFirepowerEvaluator.computeEnemySpawnCorridorDanger(myGroup, c);
            float sc = -(dLeg1 + dLeg2) * 0.08f
                    - dps1 * 6.0f
                    - dps2 * 2.2f
                    - localC * 4.5f
                    - gateC * 1200f;
            if (sc > bestScore) {
                bestScore = sc;
                best = c;
            }
        }
        return best;
    }

    private static BattleGroupState resolveOpposingBattleGroupForSide(int mySide) {
        return (mySide == 0) ? activeEnemyGroup : activePlayerGroup;
    }

    /**
     * 16-bearing TSFC safe-water steering solver: chooses an immediate collision-/wall-/envelope-free waypoint
     * along a polar ring around {@code sLoc} that maximizes progress toward {@code goal} while staying clear of
     * map borders, the enemy reinforcement spawn gate, and enemy weapon envelopes.
     */
    private static void computeIsolatedSafeSteerPoint(
            CombatEngineAPI engine,
            int mySide,
            BattleGroupState myGroup,
            Vector2f sLoc,
            Vector2f goal,
            float maxSpd,
            float halfW,
            float halfH,
            float wallMargin,
            float wScale,
            IsolatedCaptainState st) {
        float distToGoal = DivisionCommanderAI.distance(sLoc, goal);
        float baseStepDist = Math.max(750f * wScale, Math.min(1500f * wScale, maxSpd * 6.5f));
        float stepDist = Math.min(baseStepDist, Math.max(420f * wScale, distToGoal));
        if (distToGoal <= baseStepDist) {
            float directDps = computeCorridorHostileTsfDps(engine, mySide, myGroup, sLoc, goal);
            float endDps = evaluatePointHostileTsfDps(engine, mySide, goal.x, goal.y, 90f);
            if (directDps < 25f && endDps < 25f) {
                st.steerPoint.set(goal);
                st.lastSteerBearingDeg = CombatPhysicsProfile.fastAtan2Deg(goal.y - sLoc.y, goal.x - sLoc.x);
                st.hasSteerPoint = true;
                return;
            }
        }

        float goalDx = goal.x - sLoc.x;
        float goalDy = goal.y - sLoc.y;
        float goalLen = Math.max(1f, (float) Math.sqrt(goalDx * goalDx + goalDy * goalDy));
        float gUx = goalDx / goalLen;
        float gUy = goalDy / goalLen;

        float bestScore = -Float.MAX_VALUE;
        float bestX = goal.x;
        float bestY = goal.y;
        float bestDeg = st.lastSteerBearingDeg;
        Vector2f probe = new Vector2f();

        for (int k = 0; k < 16; k++) {
            float deg = k * 22.5f;
            float ux = CombatPhysicsProfile.fastCosDeg(deg);
            float uy = CombatPhysicsProfile.fastSinDeg(deg);

            float midX = sLoc.x + ux * (stepDist * 0.50f);
            float midY = sLoc.y + uy * (stepDist * 0.50f);
            float endX = sLoc.x + ux * stepDist;
            float endY = sLoc.y + uy * stepDist;

            // Map-wall exclusion so an isolated ship NEVER backs itself into a map corner!
            float wallPenalty = 0f;
            float edgeClearX = halfW - Math.abs(endX);
            float edgeClearY = halfH - Math.abs(endY);
            float minEdgeClear = Math.min(edgeClearX, edgeClearY);
            if (minEdgeClear < wallMargin) {
                wallPenalty = (wallMargin - minEdgeClear) * 2.4f;
                if (minEdgeClear < 250f) wallPenalty += 2200f;
            }

            // Enemy reinforcement spawn corridor penalty
            probe.set(endX, endY);
            float gateEnd = BattlefieldFirepowerEvaluator.computeEnemySpawnCorridorDanger(myGroup, probe);
            probe.set(midX, midY);
            float gateMid = BattlefieldFirepowerEvaluator.computeEnemySpawnCorridorDanger(myGroup, probe);
            float gatePenalty = Math.max(gateEnd, gateMid) * 1400f;

            // TSFC enemy weapon-envelope avoidance at mid and endpoint (including standoff buffer)
            float midDps = evaluatePointHostileTsfDps(engine, mySide, midX, midY, 60f);
            float endDps = evaluatePointHostileTsfDps(engine, mySide, endX, endY, 60f);
            float threatPenalty = midDps * 4.8f + endDps * 5.8f;

            // Progress toward active waypoint + smooth heading hysteresis to prevent oscillation
            float progressScore = (ux * gUx + uy * gUy) * 420f;
            float continuityBonus = 0f;
            if (st.hasSteerPoint) {
                float angDiff = Math.abs(shortestAngleDiffDeg(deg, st.lastSteerBearingDeg));
                continuityBonus = Math.max(-90f, 110f - angDiff * 1.15f);
            }

            float score = progressScore + continuityBonus - threatPenalty - wallPenalty - gatePenalty;
            if (score > bestScore) {
                bestScore = score;
                bestX = clampCoordinate(endX, -halfW + 450f, halfW - 450f);
                bestY = clampCoordinate(endY, -halfH + 450f, halfH - 450f);
                bestDeg = deg;
            }
        }
        st.steerPoint.set(bestX, bestY);
        st.lastSteerBearingDeg = bestDeg;
        st.hasSteerPoint = true;
    }

    /**
     * 60 Hz escape-helm assist for an isolated ship under autonomous Captain rescue conn:
     * ensures the ship turns its nose onto its safe-water {@code steerPoint} and accelerates away at full FLANK
     * speed rather than stalling or backing into a map wall to trade fire with pursuing enemies.
     */
    private static void applyIsolatedCaptainEscapeHelm(
            CombatEngineAPI engine,
            ShipAPI ship,
            DivisionState div,
            BattleGroupState myGroup,
            ShipwideAIFlags flags,
            ShipSkillProfile skillProf) {
        if (ship == null || ship.getLocation() == null) return;
        if (ship.getFluxTracker() != null && ship.getFluxTracker().isOverloadedOrVenting()) return;
        IsolatedCaptainState st = ISOLATED_STATE.get(ship);
        if (st == null || !st.active || !st.hasSteerPoint) return;

        Vector2f sLoc = ship.getLocation();
        float dx = st.steerPoint.x - sLoc.x;
        float dy = st.steerPoint.y - sLoc.y;
        float dist = (float) Math.sqrt(dx * dx + dy * dy);
        if (dist < 140f) return;

        // Avoid ramming an adjacent friendly hull directly in front
        if (ShipSystemCoordinator.findImminentFriendlyInForwardPath(
                engine, ship, div != null ? div.members : null, myGroup, 260f) != null) {
            return;
        }

        float ux = dx / dist;
        float uy = dy / dist;
        float facing = ship.getFacing();
        float fx = CombatPhysicsProfile.fastCosDeg(facing);
        float fy = CombatPhysicsProfile.fastSinDeg(facing);
        float cosErr = fx * ux + fy * uy;
        float sinErr = fx * uy - fy * ux;

        Vector2f vel = ship.getVelocity();
        float vx = vel != null ? vel.x : 0f;
        float vy = vel != null ? vel.y : 0f;
        float vAlongGoal = vx * ux + vy * uy;
        float maxSpd = Math.max(40f, resolveUngovernedMaxSpeed(ship));

        // Spec 01 C2-INV-30: Never freeze a shielded ship at 10 su/s turning its unshielded stern into live close-range
        // enemy fire! While inside live enemy gun envelopes with an intact shield and flux >= 45% (or cosErr < 0.30),
        // back/strafe shields-first along (ux, uy); and even during a normal bow turn, NEVER block ACCELERATE_BACKWARDS
        // while cosErr < 0.35 — apply reverse + lateral strafe so velocity toward safety is never zero!
        boolean insideLiveFire = CombatPhysicsProfile.isInsideLiveEnemyGunEnvelope(engine, ship);
        boolean holdShieldForwardBackout = insideLiveFire
                && hasActiveIntactShield(ship)
                && cosErr < 0.35f
                && (ship.getFluxLevel() >= 0.45f || ship.getHullLevel() < 0.65f);
        if (holdShieldForwardBackout) {
            if (cosErr < 0.25f) {
                ship.blockCommandForOneFrame(ShipCommand.ACCELERATE);
            }
            if (vAlongGoal < maxSpd * 0.72f) {
                ship.blockCommandForOneFrame(ShipCommand.DECELERATE);
                if (cosErr < -0.18f) {
                    ship.giveCommand(ShipCommand.ACCELERATE_BACKWARDS, null, 0);
                }
                if (sinErr > 0.20f) {
                    ship.giveCommand(ShipCommand.STRAFE_LEFT, null, 0);
                } else if (sinErr < -0.20f) {
                    ship.giveCommand(ShipCommand.STRAFE_RIGHT, null, 0);
                }
            }
            return;
        }

        // Only override BasicShipAI helm when BasicShipAI is not already driving smoothly along the escape vector
        if (cosErr < 0.55f || vAlongGoal < maxSpd * 0.45f) {
            steerBowFromCrossDot(ship, cosErr, sinErr);
            if (cosErr >= 0.45f) {
                ship.blockCommandForOneFrame(ShipCommand.ACCELERATE_BACKWARDS);
                ship.blockCommandForOneFrame(ShipCommand.DECELERATE);
                ship.giveCommand(ShipCommand.ACCELERATE, null, 0);
            } else {
                ship.blockCommandForOneFrame(ShipCommand.ACCELERATE);
                ship.blockCommandForOneFrame(ShipCommand.DECELERATE);
                if (cosErr < -0.18f) {
                    ship.giveCommand(ShipCommand.ACCELERATE_BACKWARDS, null, 0);
                }
                if (sinErr > 0.20f) {
                    ship.giveCommand(ShipCommand.STRAFE_LEFT, null, 0);
                } else if (sinErr < -0.20f) {
                    ship.giveCommand(ShipCommand.STRAFE_RIGHT, null, 0);
                }
            }
        }
    }

    private static float clampCoordinate(float val, float minVal, float maxVal) {
        return Math.max(minVal, Math.min(maxVal, val));
    }
}
