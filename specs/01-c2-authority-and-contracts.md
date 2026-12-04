# Spec 01 — C2 Authority, Hysteresis & Inter-Division Contracts

## 1. OTC $\leftrightarrow$ Subordinate Eligibility Contracts
**Invariant (`C2-INV-01`)**: `OtcBattlePlanner` MUST NEVER issue an `OtcOrderType` on tick $t$ that `DivisionCommanderAI` immediately vetoes into a fallback intent (`keeping the line`) on the same tick $t$.

| Order | Authority | Entry Gate | Exit / Retention Gate (Hysteresis) | Shared Contract Method |
|---|---|---|---|---|
| `FLANK` | `POSITIVE_CONTROL`, `COMMAND_BY_DIRECTION` | `avgFlux < 0.53`, `corridorDanger < 0.38`, `(now - lastBreakOff) >= 12s` | `avgFlux < 0.63`, `corridorDanger < 0.53`, `(now - lastBreakOff) >= 12s` | `DivisionCommanderAI.canAcceptOtcFlankOrder` |
| `HOLD_RESERVE` | `POSITIVE_CONTROL`, `COMMAND_BY_DIRECTION` | `!myGroup.reserveCommitted`, `inRangeFirepower == 0`, `localEnemyStrength < 6` | Released permanently once `myGroup.reserveCommitted == true` | `OtcAI` + `OtcBattlePlanner` |
| `GENERAL_CHASE` | `POSITIVE_CONTROL`, `COMMAND_BY_DIRECTION` | Force-ratio & contact gate met | Held for `>= 16s` (`phaseEnteredTime`) while `forceRatio >= 1.12` and `!crisis` | `OtcAI.evaluatePhase` |

## 2. Fleet-Level Setpiece Marshaling (`C2-INV-02`)
- A 1-division surface gun group already within gun range (`inRangeFirepowerScore > 0` or `dist <= max(1050 * rScale, avgEngageRange * 1.06)`) MUST NOT create a fake Fleet Setpiece marshal hold.
- Multi-division Setpiece strikes (`MARSHAL_FOR_STRIKE`) remain in Stage 1 until `allParticipantsInCombatRange` (or marshal offsets reached), committing early only on `now >= strikeTime` or genuine heavy-fire emergency (`incomingInRangeFirepower > 45 && avgFlux >= 0.42`).

## 3. Fleet Line-Passing Anti-Meatshield Gate (`C2-INV-03`)
When a non-skirmisher warship division (`DESTROYER`, `CRUISER`, `CAPITAL`) enters `HAUL_OUT_TO_VENT`:
- `cand == myGroup.mainEffortDivision` is excluded so the Main Effort anchor does not steal `bestCover` and then ignore the `REINFORCE` order.
- Light skirmishers (`FRIGATE`, `STRIKE_FRIGATE`, `PHASE`, `MISSILE_PHASE`) and missile standoffs (`MISSILE_FRIGATE`, `MISSILE_DESTROYER`, `MISSILE_CRUISER`, `MISSILE_BATTLESHIP`) MUST NEVER be ordered in front of a venting warship division.
- Covering a heavy battleline division (`CRUISER` / `CAPITAL`) additionally requires either `cand.archetype.isHeavyLineArchetype()` or `cand.totalFpStrength >= venting.totalFpStrength * 0.65`.

## 4. `HAUL_OUT_TO_VENT` Entry & Release Discipline (`C2-INV-04`)
- Phase divisions (`PHASE_DIVISION`, `PHASE_CRUISER_DIVISION`, `MISSILE_PHASE_DIVISION`) MUST NOT trigger `loneFrigateOvermatched` below `42%` flux.
- A division already in `HAUL_OUT_TO_VENT` (`stillRotating`) MUST release back into combat once `avgFluxLevel < 0.42` when locally overmatching the enemy (`localForceRatio >= 1.35`), rather than remaining stuck in `HAUL_OUT_TO_VENT` at `35–41%` flux with `1.5x–3.9x` local superiority.

## 5. Unique Combat Division Display Names (`C2-INV-05`)
- Every combat division within a `BattleGroupState` (across permanent player specs, multi-fleet NPC specs in `FactionFleetDoctrines`, and leftover pools in `DivisionAutoFormer`) MUST have a unique case-insensitive `displayName`.

## 6. Explicit Player OTC Selection Precedence (`C2-INV-06`)
- Once the player explicitly selects an OTC commander/ship in the pre-battle Deployment Dialog (`setPreferredPlayerOtcMemberId` -> `explicitPlayerOtcChoiceMade == true`, `otcManuallyAssigned == true`):
  1. `setAutoPreDeployPlayerOtcMemberId` MUST NEVER overwrite `preferredPlayerOtcMemberId` or `playerGroup.preferredOtcShipId` while `isExplicitPlayerOtcChoiceMade(playerGroup)` is true.
  2. `resolvePlayerFlagshipMember` and `resolvePreBattlePlayerOtcMember` MUST resolve the explicit OTC ID across the full union of live deployed ships, deployment-dialog grids, reserves, and campaign fleet members (surviving Starsector's in-place removal of deployed ships from `reservesGrid` on clicking Deploy), and MUST NEVER fall through to largest-ship / Alpha-Core auto-scoring.
  3. While an explicitly selected OTC ship is queued in `getDeployedCopy()` or sitting in `getReservesCopy()` (and has not been destroyed/disabled in battle), `resolveActiveFleetFlagship` MUST NOT substitute a subordinate Alpha Core vessel or trigger `lockPlayerAlphaCoreOtcInBattle`.

## 7. Symmetrical Main-Body Battle Line Fixing (`C2-INV-07`)
- Auto-populated `PermanentDivisionSpec.customStandoffRange` values (from `recalculateDivisionStandoffRangeFromGuns` / `AUTO`) MUST carry `customStandoffManual == false` so `div.hasExplicitCustomStandoff` is true ONLY when the player manually adjusted the division's Line Standoff (`DIV_STANDOFF_RANGE:<val>`). Player and NPC `CLOSE_ACTION` Battle Divisions therefore resolve symmetrical brawl standoffs (`0.72x minMainBatteryRange`) rather than hanging in the rear at a single member's longest-range beam (`5,275u+`).
- `OtcBattlePlanner.computeMainEffortFixingStation` MUST measure its approach axis from the **Main Body Centroid** (`OtcAI.computeMainBodyCentroid`, excluding rear carriers and `SERVICE_GROUP`s) rather than raw `fleetCentroid`, and under `OperationalAnchor.BATTLE_LINE` / `GRAND_WEDGE_SPEARHEAD` MUST NOT station a `CLOSE_ACTION` Battle Division behind committed friendly surface line divisions.

## 8. Harmonized Player Warroom Command Routing (`C2-INV-08`)
- **OTC-Scheme-Agnostic Player Command Authority**: Every player Warroom command in `CombatTaskManagerAPI` (`CAPTURE`, `CONTROL`, `DEFEND`, `ASSAULT`, `PATROL`, `RECON`, `RALLY_*`, `ENGAGE`, `INTERCEPT` ["Eliminate"], `HARASS`, `STRIKE` ["Fighter Strike"], `AVOID`, `IGNORE`, and `LIGHT_ESCORT` / `MEDIUM_ESCORT` / `HEAVY_ESCORT`) MUST route through the OTC and nearby role-suited divisions identically across all four `OtcAuthority` modes (`AUTONOMOUS`, `COMMAND_BY_DIRECTION`, `POSITIVE_CONTROL`, `FIRE_DISTRIBUTION_ONLY`).
- **Zero Division Ship-Poaching & Atomic Division Promotion**:
  1. Pooled `CombatTaskManager.fillTasks()` auto-assignments (`!isDirectPlayerShipOrder`) MUST NEVER detach individual ships from a division (`hasExplicitCommandOrder == false`, `clearAssignedOrdersHandle` invoked on non-waypoint pooled tasks). Unassigned friendly combat hulls (`friendlyIndependentShips`) receive pooled vanilla tasks only when no division claims them or alongside division tasking.
  2. Any explicit per-ship direct Warroom task order (`CAPTURE`, `CONTROL`, `DEFEND`, `ASSAULT`, `PATROL`, `RECON`, `RALLY_*`, `ENGAGE`, `INTERCEPT`, `HARASS`, `STRIKE`, `*_ESCORT`) placed on a member of a division promotes the **entire division** to execute that order cohesively in formation; only `RETREAT`, `DIRECT_RETREAT`, `REPAIR_AND_REFIT`, and `SEARCH_AND_DESTROY` act per-ship.
- **Threat-Triggered `CONTROL` & `DEFEND` Objective Garrison**:
  1. On an uncaptured objective (`owner != 0`), `CONTROL` and `DEFEND` dispatch a nearby suited division to seize the point (`TAKE_AND_HOLD`).
  2. On a player-owned objective (`owner == 0`), `CONTROL` and `DEFEND` act as a standing threat tripwire (`3,200u * rScale` entry, `3,650u * rScale` hysteresis release): while visible enemy forces threaten the zone, a nearby suited combat division garrisons and defends the objective (preferring Cruiser/Destroyer strength when local hostile TSFC is heavy, while explicit Direct orders allow stacking multiple divisions); while uncontested, divisions are released to continue their OTC and doctrinal combat missions.
- **Enemy Target & Friendly Escort Routing**:
  1. `ENGAGE` and `INTERCEPT` ("Eliminate") route to nearby surface combat division(s) scaled by target/group TSFC (`CLOSE_AND_ENGAGE` / `STANDOFF` for `ENGAGE`; committed `PRESS_HOME` + `focusEnemyShip` lock + OTC/Voidstrike target priority for `INTERCEPT`).
  2. `HARASS` routes to the nearest available light/skirmisher/phase/destroyer division (`WORK_FLANK` / standoff harassment with `focusEnemyShip` lock).
  3. `STRIKE` ("Fighter Strike") routes to carrier, battlecarrier, and aviation divisions (`LAUNCH_DECKLOAD_STRIKE` / `LAUNCH_ALPHA_STRIKE` + air-wing `currentStrikeCraftIntent` locked onto the target hull/division while carrier hulls maintain safe standoff).
  4. `IGNORE` and `AVOID` apply fleet-wide across OTC and all divisions (`IGNORE` excludes the target from autonomous pursuit; `AVOID` projects a `2,400u * rScale` keep-out perimeter around the avoided ship, objective, or waypoint).
  5. `DEFEND` and `LIGHT_ESCORT` / `MEDIUM_ESCORT` / `HEAVY_ESCORT` on a friendly ship assign the nearest suitable screening division (`TAKE_SCREENING_STATION`) before falling back to unassigned hulls.

## 9. Endgame Mop-Up Pursuit, `Fire Distribution Only` Main-Effort Autonomy & Scroll-Clipped OTC Pennants (`C2-INV-09`)
- **Fog-Safe Endgame Mop-Up (`OtcAI.isEndgameMopUpActive`)**: When `now >= 25s`, `missionContext != REARGUARD_ACTION`, `enemyUndeployedReserveFp <= 1.0`, `otcTheaterForceRatio >= 4.0` (which already incorporates total live enemy TSFC so unspotted main bodies in Fog of War never trigger false mop-up), and visible enemy TSFC is `> 0.1` and `<= max(30.0, otcTheaterFriendlyStrength * 0.20)`:
  1. `OtcAI` sustains `BattlePhase.GENERAL_CHASE` without dropping out when the final enemy straggler's TSFC falls below `30` or `10` or kites beyond `3,000u`.
  2. `OtcBattlePlanner` suppresses multi-division `MARSHAL_FOR_STRIKE` staging waits (`tryCreateStrikePlan` returns `null`; any uncommitted `strikePlan` commits immediately) and allows all non-carrier, non-service combat divisions—including `mainEffortDivision` and `CRUISER_DIVISION`s—to enter `GENERAL_CHASE` instead of static `FORM_LINE` + `FORWARD_WEDGE`.
  3. `DivisionCommanderAI` transitions every non-carrier, non-service combat division with `avgFluxLevel < 0.65` (not under explicit player hold/waypoint/objective orders) directly to `GIVE_GENERAL_CHASE` (`FLANK` telegraph retaining Zero-Flux boost, `DO_NOT_PURSUE` and `CAMP_LOCATION` cleared) across all four `OtcAuthority` schemes.
- **`FIRE_DISTRIBUTION_ONLY` Main-Effort Autonomy & Kiting-Target Fixing Guard**:
  1. Under `OtcAuthority.FIRE_DISTRIBUTION_ONLY` (`!allowsPositioning()`), `OtcOrderType.FORM_LINE` designates `div.targetEnemyDivision` only and MUST NOT force `FORM_LINE_AND_FIX` or override `orderedFormation`; the Main Effort executes its own doctrinal mission against the designated target.
  2. During `FORM_LINE_AND_FIX`, if `targetEnemyDivision` is actively kiting/withdrawing (`TRADE_SPACE_FOR_TIME`, `HAUL_OUT_TO_VENT`, `BREAK_OFF_AND_RETIRE`, `RUN_THE_GAUNTLET`) beyond `0.92x` effective standoff, `updateDivisionEngineTelegraph` MUST NOT throttle the division to `ONE_THIRD` / `ONE_HALF` and `applyFormLineAndFixFlags` MUST unset `DO_NOT_PURSUE`.
- **Scroll-Viewport Clipping on OTC Pennant & Template Boxes**: `OtcPennantBox` and `OperationalTemplateBox` inside scrollable `TooltipMakerAPI` containers (`DivisionEditorDialog` `rightCol`, `FleetDoctrineDialog` `body`) MUST clip hit-testing to their parent scroll container's visible bounds and yield priority to header/toolbar `ButtonAPI` controls (`Close [Esc]`, `[X]`, tabs) so scrolled-up pennants can never be phantom-clicked behind toolbar buttons.

## 10. Non-Human / Automated Faction Nomenclature & Pause-Gated Threat Timers (`C2-INV-10`)
- **The Mess (`mess`, `mess_remnant`) — Fixed `"Sub-Swarm"` Designations**: Because HMI's self-replicating nanomachine Mess neither communicates nor fields Domain/Remnant EWAR, it MUST NOT alias into `THREAT_SWARM` or receive automatic group-wide Convergence. Mess divisions use fixed sensor-assigned `"Sub-Swarm"` designations (`Heavy Sub-Swarm`, `Carrier Sub-Swarm`, `Cruiser Sub-Swarm`, `Destroyer Sub-Swarm`, `Frigate Sub-Swarm`, `Phase Sub-Swarm`, etc.) with OTC label `"Mess Swarm"`.
- **Remnants (`remnant`, `remnants`) — `"Undesignated Division"`**: Tri-Tachyon Autonomous Tactical System (`POST_AI_WAR`) divisions broadcast no human tactical echelon IFF and MUST all render as `"Undesignated Division"` (`POST_AI_WAR_DIVISION_NAME = "Undesignated Division"`).
- **Derelict Explorarium (`derelict`, `nex_derelict`, `domres`, `indevo_derelict`, `indevo_converters`, `armaa_derelict`, plus neutral Derelict-hull defender fleets) — Domain Legacy IFF Drone Divisions**: Explorarium drones broadcast Domain legacy IFF class codes (`DERELICT_EXPLORARIUM`) that modern Persean Sector avionics render as numbered `"Drone <Class> Division"` units (`Drone Battle Division`, `Drone Cruiser Division`, `Drone Destroyer Division`, `Drone Frigate Division`, `Drone Carrier Division`, etc.) while retaining `OrganizationRating.PERFECT`.
- **Threat (`threat`, `THREAT_SWARM`) — Quantized 5.0-30.0s Pause-Gated Name Changes**:
  1. Each Threat division holds its current corrupted/functional callsign for an independently sampled duration in `[5.0s, 30.0s]` inclusive, quantized in exact `0.1s` steps (`(50 + rng.nextInt(251)) * 0.1f`), and transitions to a *distinct* Threat frame (`newFrame != prevFrame`) when its timer expires.
  2. Threat name timers MUST ONLY progress while simulation time is actively flowing (`engine != null && !engine.isPaused()` in combat using `engine.getTotalElapsedTime(false)`; `Global.getSector() != null && !Global.getSector().isPaused()` in campaign tooltips). Zero `System.currentTimeMillis()` wall-clock polling may mutate Threat division names while paused.

## 11. Doctrinal "Match Guns" Standoff Default & 3-State Inheritance (`C2-INV-11`)
- **Fleet Doctrine `"Match Guns"` Mode & Default**:
  - `FleetDoctrineConfig` MUST model `"Match Guns"` (`isStandoffMatchGuns(DoctrineDivisionType)`) as a first-class per-division-type standoff policy alongside fixed numeric standoff presets (`450u..2000u`), defaulting **`isStandoffMatchGuns(dt) == true` across ALL `DoctrineDivisionType` entries** on new campaigns and `Reset Defaults`.
  - `FleetDoctrineDialog` MUST expose a `[Match Guns]` button (`SET_STANDOFF_RANGE:<DT>:AUTO`) on every division type's `Standoff Range` row and reflect `Standoff Match Guns` vs `Standoff <N>u` in collapsed division-type summary headers.
- **3-State Individual Division Standoff (`PermanentDivisionSpec` & `DivisionConfigureSubscreen`)**:
  - Player `PermanentDivisionSpec` standoff MUST maintain three distinct, non-overlapping states:
    1. **`INHERIT` (`!customStandoffMatchGuns && customStandoffRange == null`)** — Default for newly created and auto-assigned divisions. `syncPermanentDivisions`, `createDivision`, `assignShipToDivision`, and `removeShipFromDivision` MUST NEVER overwrite `INHERIT` with a static `customStandoffRange`. When `FleetDoctrineConfig.isStandoffMatchGuns(dt)` is `true`, `INHERIT` dynamically resolves to the division's live gun/wing envelope (falling back to `cfg.getStandoffRange(dt)` when empty); when `false`, `INHERIT` resolves to `cfg.getStandoffRange(dt)` and sets `div.hasExplicitCustomStandoff = true` for player divisions so doctrinal numeric standoffs (e.g., `800u`) are honored in combat.
    2. **`MATCH_GUNS` (`customStandoffMatchGuns == true`)** — Explicit per-division gun-matching override (`DIV_STANDOFF_RANGE:AUTO`) that dynamically tracks ship assignments and weapon refits even when Fleet Doctrine for `dt` uses a fixed numeric standoff.
    3. **`CUSTOM_MANUAL` (`!customStandoffMatchGuns && customStandoffRange != null && customStandoffManual`)** — Explicit per-division numeric override (`DIV_STANDOFF_RANGE:<N>`), setting `div.hasExplicitCustomStandoff = true`.
  - `DivisionConfigureSubscreen` MUST highlight `[Inherit]` ONLY in `INHERIT` mode and `[Match (...)]` ONLY in explicit `MATCH_GUNS` mode.
- **Main-Battery P70 Gun Standoff Calculation**:
  - `computeDivisionLongestGunRangeFromMembers` MUST compute each ship's OP-weighted 70th-percentile (`P70`) non-PD, non-missile direct-fire main-battery gun range (matching `ShipCapabilityProfile.mainBatteryGunRange`) and take the division median across assigned ships (plus offensive fighter wing reach for carrier archetypes), preventing a single small long-range support mount (e.g., a 4-OP Tactical Laser) from inflating an entire cruiser/battleship division's standoff to `1650u+`.
- **One-Time Save-Load Migration (`divisionai_standoff_match_guns_doctrine_v1`)**:
  - On campaign load (`DivisionAIModPlugin.onGameLoad`), a one-time versioned migration MUST overwrite all division types in `divisionai_fleet_doctrine_v1` (and `divisionai_player_faction_doctrine_v1` if present) to `Match Guns` (`setStandoffMatchGuns(dt, true)`), and reset non-manual `PermanentDivisionSpec` auto-standoffs (`!customStandoffManual`) back to `INHERIT` (`customStandoffRange = null`, `customStandoffMatchGuns = false`).



