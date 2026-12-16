# Spec 03 — Physics Scaling Matrix, C2 JIT Safety & Performance Budgets

## 1. Physics Scaling Basis (`PHYS-INV-01`)
**1.0x Vanilla Parity Rule**: When `weaponRangeScale == 1.0`, `shipBoundsScale == 1.0`, and `cachedGlobalSpeedOverhaulActive == false`, every scaled helper MUST return exact `1.0x` vanilla constants, and Speed Governing MUST default to **OFF** (`0` stat mods, `0` retro-trim).

| Tactical Quantity | Scaling Basis | Vanilla `1.0x` | Better Combat (`~3.64x` gun, `~3.0x` mis, `600` target spd) |
|---|---|---|---|
| Intra-division `stationSpacing` | `getGlobalStationSpacingMult()` (`bounds` + PD overlap) | `1.00x` (`525u` CA) | `~1.71x` (`~900u` CA, `~1150u` BB) |
| Inter-division `divisionInterval` | `getGlobalDivisionIntervalMult()` | `1.00x` (`1050u` CA) | `~1.95x` (`~2050u` CA) |
| Gun division `standoffRange` | `getWeaponRangeScale(engine)` + P70 main-battery envelope | `1.00x` (`800u` CA) | `~3.64x` (`~2900u` CA) |
| Missile division `standoffRange` | `getGlobalMissileRangeScale()` + `liveMissileCeiling` (`<= max(1.25x def, 0.96x avgEngage)`) | `1.00x` | Bounded (`~4000–5000u`, auto-heals `>1.80x` double-scaled saves) |
| Carrier `VAN` / `CENTER` / `REAR` echelon & strike cap (`PHYS-INV-02`) | Main-Body Frame (`divisionInterval`) + `getFighterRangeScale(engine)` (`<= 0.88x liveStrikeRange`) | `+0.25x depth` / `-0.35x int` / `-0.85x int`, `<= ~3600u` | Scales with `divisionInterval` (`~1.95x`) & live wing range (`~5500–7600u`, heals `10200u` bloat) |
| Hull speed class thresholds (`105`, `130` su/s) | `scaleVanillaSpeedThreshold(engine, v)` | `105` / `130` su/s | `~303` / `~318` su/s |
| Speed Governor (`DivisionEngineTelegraph`) | `isSpeedGoverningEnvironment()` | **OFF** by default (opt-in) | **ON** by default (`AUTO` -> `1/3`, `1/2`, `FULL`, `FLANK`) |

**Bidirectional Save Migration (`PHYS-INV-03`)**: Toggling Better Combat ON or OFF on an existing campaign save MUST migrate both `FleetDoctrineConfig` defaults and non-manual `PermanentDivisionSpec` spacing, interval, and `customStandoffRange` values in both directions (healing `2,750–4,950u` Better Combat cruiser/destroyer/frigate auto-standoffs down to `1.0x` `liveGun` when returning to Vanilla, not only values `> 5,000u`), without overriding `1.0x` Vanilla `FleetDoctrineConfig` sliders or mixed-battery longest-gun standoffs in `adaptDoctrinalStandoffToLiveEnvelope`.

## 2. Shenandoah-IU C2 JIT Safety (`PERF-INV-01`)
- Hot 60 Hz classes (`CombatPhysicsProfile`, `ShipCaptainAI`, `ShipSystemCoordinator`, `VoidstrikeCoordinator`, `DivisionDeploymentPlanner`) MUST contain **zero** `Math.sin`, `Math.cos`, `Math.atan2`, `Math.pow`, or `Math.exp` bytecode instructions (`scanJarClassesForC2UnsafeMath`). Always use `fastSinDeg`, `fastCosDeg`, `fastAtan2Deg`, `fastUnitPow`, and rational/Padé exponential approximations.

## 3. Combat Frame-Time & Allocation Budgets (`PERF-INV-02`)
1. **10 Hz `updateTsfcKeyframeTick` Idle Gate**: Intermediate `0.10s` TSFC keyframe ticks exist strictly for Warroom TSFC overlay interpolation (`Time`, `Space`, `Firepower`, `Convergence`). When the Warroom (`TAB`) is closed OR all four TSFC overlay toggles are `false`, intermediate 10 Hz ticks MUST NOT run (`0.00 ms/s` idle cost), and running them MUST NOT change division EMA decay rates or orbit speed (`dt`-normalized).
2. **2 Hz `runPeriodicC2EvaluationTick` 7-Stage Multi-Frame Stagger (`Stage 0`..`Stage 6`)**: In live combat (`isRealCombatEngine`), `DivisionAICombatPlugin.advance` staggers each 2 Hz C2 cycle across up to 7 consecutive render frames targeting `maxC2StageFrame <= 6 ms` on 28-division / 160-ship battles while reusing Stage 0's `c2StaggerCycleNow` timestamp so Warroom TSFC keyframe interpolation windows never collapse (headless/non-real-combat tests run all stages synchronously in one tick):
   - **Stage 0 (`runPeriodicC2EvaluationTick`)**: Sync Player/Allied/Enemy divisions (`DivisionAutoFormer`), install `ShipCaptainAI`, update Convergence command states, snapshot pre-update TSFC keyframes (`snapshotGroupDivisionKeyframesBeforeUpdate`), and run Player + Allied AI telemetry & initial deployment (`updateGroupTelemetryAndInitialDeployment`); arm `c2StaggerStage = 1`.
   - **Stage 1 (`runStaggeredC2Stage1`)**: Run Enemy telemetry & initial deployment (or fallback `updateBattlefieldRoses` when zero divisions exist), build `side0OpposingView` & `side1OpposingView`, and register active opposing views with `BattlefieldFirepowerEvaluator`; advance to Stage 2.
   - **Stage 2 (`runStaggeredC2Stage2`)**: Run full cross-group TSFC evaluation (`evaluateAllGroupsTimeSpaceConvergenceOncePerTick` using `c2StaggerCycleNow`, including directional Time, Space, Firepower, and Convergence keyframe envelopes). Branches to Stage 3 when the 1.5s OTC planner fires (`c2StaggerRunOtc`), or skips directly to Stage 5 on non-OTC ticks.
   - **Stage 3 (`runStaggeredC2Stage3PlayerOtc`)**: Run Player + Allied AI `OtcAI.evaluateOtcStrategy` (including OTC Battlezone grid evaluation); branches to Stage 4 if Enemy OTC is active, else Stage 5.
   - **Stage 4 (`runStaggeredC2Stage4EnemyOtc`)**: Run Enemy `OtcAI.evaluateOtcStrategy` (including Enemy OTC Battlezone grid evaluation); advance to Stage 5.
   - **Stage 5 (`runStaggeredC2Stage5PlayerDivisions`)**: Run Player + Allied AI `DivisionCommanderAI.evaluateAndExecuteDivisions`; advance to Stage 6.
   - **Stage 6 (`runStaggeredC2Stage6EnemyDivisionsAndVoidstrikes`)**: Run Enemy `DivisionCommanderAI.evaluateAndExecuteDivisions`, refresh post-C2 Convergence targets & watermarks (`refreshConvergenceTargetsAndWatermarksAfterC2`), run `VoidstrikeCoordinator.updateVoidstrikes`, reset `c2StaggerStage = 0`, and record per-stage performance telemetry (`maxC2StageFrame`).
3. **Read-Only 60 Hz Warroom Rendering & Static Firepower Caches**:
   - `TsfcWarroomRenderer` 60 Hz render methods MUST be strictly read-only with respect to tactical simulation state (`DivisionState`, `BattleGroupState`, `ShipFirepowerRose`, and `BattlefieldFirepowerEvaluator` / `OtcAI` simulation caches): they MUST NOT call BFE/OtcAI mutators (`updateBattlefieldRoses`, `updateDivisionBaseTimeSpace`, `updateCrossGroupTimeSpaceConvergence`, `updateDivisionTsfcWatermarks`, `setActiveBattleGroups`, `updateFleetEchelonFrame`, `updateOtcBattleZones`) or mutate `DivisionState` / `BattleGroupState` / `ShipFirepowerRose` fields during rendering. Directional Convergence envelopes (`convergenceEnvelopeRadius`, `convergenceMinCardinalRadius`, `directionalConvergenceRadii[24]`, and `prev*` keyframe buffers) MUST be precomputed on periodic / 10 Hz TSFC ticks inside `BattlefieldFirepowerEvaluator` and smoothly interpolated at 60 Hz with zero runtime `Math.{sin,cos,atan2,pow,exp,log}` calls.
   - `BattlefieldFirepowerEvaluator` caches immutable per-ship weapon profile and undamaged live max-firepower baselines in `shipStaticWeaponProfileCache` and `shipStaticLiveMaxFpCache` (cleared in `resetForNewBattle()`), bypassing `shipStaticLiveMaxFpCache` whenever any weapon on the ship is permanently disabled (`isPermanentlyDisabled()`) so weapon destruction is reflected immediately with zero stale-state risk.
4. **60 Hz Zero-Copy Weapon, Captain, System & Carrier Caches**:
   - `CombatPhysicsProfile.applyAutofireBoundsAndBeamAssist` MUST cache `WeaponGroupAPI[]` and `WeaponAPI[]` arrays per `ShipAPI` rather than calling `getWeaponGroupsCopy()` / `getWeaponsCopy()` every frame.
   - `ShipCaptainAI.advance` MUST evaluate `applyCombatBearingDiscipline` once per frame (pre-advance), avoid per-frame `getAliveMembers()` / `Vector2f` / `Float` boxing allocations on hot 60 Hz paths (`div.countAliveMembers()` + index loops + primitive `lastConnFrameTime` + scratch vectors), and check its `O(1)` isolated-rescue fast path before inspecting sister lists.
   - `ShipSystemCoordinator.advanceEveryFrame` MUST NOT allocate `getAliveMembers()`, lowercase system IDs, run `pickFocusEnemyShip`, or run `computeDivisionRamTargetAssignments` at 60 Hz (throttle ram-target assignment to `0.25–0.50s` cached on `DivisionState`, precompute `isCooldownResetReload` on `ShipSkillProfile`, and reuse `CombatPhysicsProfile`'s flat ship cache in `findImminentFriendlyInForwardPath`).
   - `VoidstrikeCoordinator` 60 Hz strike-craft gunnery MUST cache `CarrierBayComposition`, CAP reserve keys, and 5 Hz (`0.20s`) carrier contact/FoW target scans per carrier, and skip per-fighter $O(\text{ships})$ flak-avoidance scans on non-leader wingmen following an alive wing leader.

- **C2-INV-39:** Keep engagement membership bounded by the existing visible-contact cap. C2 label placement uses shared preallocated screen-space scratch for one render pass, not a second tactical evaluation or an unbounded layout search. Cache label measurements by stable slot and text.

- **C2-INV-41:** Use friendly core centroids and existing, physics-scaled coverage. Cache each division's local formation support across captains, at most four samples per simulated second during contact. No per-ship fleet scan, per-frame allocation or new persistent campaign state.

- **C2-INV-42:** Initialize C2 layout once per actual label pass. Reuse the existing bounded layout and label measurement caches for echelon badge exclusions. Do not allocate a temporary point per badge or read the campaign layer per frame.

## C2-INV-43 — 15-second forecast budget
Reuse the bounded cluster scratch arrays at the OTC evaluation cadence. Use cached firepower sectors only; no weapon-list rescans, per-frame simulations, fresh collections or allocation in forecast getters. Evaluate turn and recovery while approaching, not as serial travel delays. Keep current and horizon denominators independent.

## C2-INV-44 — degraded target telemetry
Keep target selection finite and local. No new per-frame global searches. Discard non-finite estimates before they contaminate fleet-wide coordination. Any recovery must reuse the existing visibility and combat checks, without allocating in the candidate loop.

## C2-INV-45 — chase recovery
Use the active battle's scale and visible focus. Reuse the existing route and contact data, gate expensive checks behind wrong-way motion and detachment, and avoid allocations in the captain frame loop. Keep finite engagement smoothing on its existing tick.

### Deployment order budget (C2-INV-46)
Track the encounter by identity, not faction or elapsed time. Do not retain game engines, fleets or panels in the encounter store. Scan deployment history at deployment events and order validation, not every render. Rebuild previews on committed changes only.
