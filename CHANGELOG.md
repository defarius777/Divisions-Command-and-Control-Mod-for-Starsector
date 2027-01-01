# Changelog — Divisions: Command and Control (`division_ai`)

All notable changes to **Divisions: Command and Control** are documented in this file.

---

## [Unreleased]

### Added
- **Optional xCORE cooperation (`ShipCaptainAI`):** the Ship Captain step is split into `xcoreBeginAdvance` and `xcoreEndAdvance`. With a version of xCORE that supports split AI, the underlying vanilla ship AI runs on several cores while all Divisions code stays on the game thread. Without xCORE, `advance` runs both halves in the original order. Neither mod requires the other.

### Fixed
- **Fast Rendering and Java 28 (`ObfuscatedBytecodeBridge`, `DivisionTacticalMapOverlay`):** Fast Rendering and xCORE's startup agent rename game members such as `Object.new` to `Object_new`. Divisions looked only for the original names, which disabled the Warroom overlay hooks, parts of the deployment screen and the fleet size override. Both names now work.

---

## [v1.3] — 2026-12-16 (Starsector `0.98.5a-RC10` & `0.98a-RC8`)

### Added
- **Pre-Battle Deployment Briefing Wings & Encounter-Scoped Division Orders (`DeploymentBriefingWings`, `DeploymentOrdersDialog`, `EncounterOrders`, `DivisionDeploymentDialogOrganizer`, `FleetMemberPreviewRenderer`):**
  - Added left/right **Deployment Briefing Wings** displaying live **Battle Plan** selection forecasts and an **Enemy Intel** wing (dual side panels at 1080p+, single-wing toggle at 720p), preserving opening Enemy Intel across mid-battle waves, casualties, and OTC changes while restricting **Shrouded Dweller** intelligence to sensor reports only.
  - Added **Encounter-Scoped Division Orders** so pre-battle per-division orders persist cleanly across reinforcement waves and partial deployments for that encounter without modifying saved Campaign Fleet Doctrine.
  - Added an optimized `FleetMemberPreviewRenderer` for faster, cleaner fleet and deployment ship preview tiles.
- **Full-Spectrum TSFC Battle Zones, `1..K` Contested Engagement Zones & 5-Button Warroom Command Strip (`OtcAI`, `OtcBattlePlanner`, `BattlefieldFirepowerEvaluator`, `DivisionTacticalMapOverlay`, `TsfcWarroomRenderer`):**
  - Replaced rigid formation sectors with continuous **TSFC Battle Zones** and data-driven **`1..K` Contested Engagement Zones**: unified Van Recon Screen blanket (excluding heavy vanguard hulls), battle-line-anchored echelons with side-locked flank lobes, presence-gated rear guard, 1-to-1 objective zone titles, and two-horizon Time-to-Action (TTA) firepower forecasting that separates live local fire from the 15-second support outlook.
  - Expanded the right-hand Warroom (`Tab`) toolbar to **5 active textless icon buttons** (**C2**, **4-State Division Overlay**, **Time**, **Space**, **Firepower**) with active-only `1.35s` ripple animation, hover tooltips, centered battle-line-aligned echelon badges, and live **Warroom C2 Situation Cards** with shared placement bounds across allied fleets.
- **Granular 4-Second Kill-Window Calculus, Captain's Survival Horizon & 60 Hz Escape Helm (`BattlefieldFirepowerEvaluator`, `ShipSystemCoordinator`, `ShipCaptainAI`, `DivisionCommanderAI`):**
  - Added a 10 Hz zero-allocation **Granular TSFC 4-Second Kill-Window Solver** (`T_kill_base` vs. `T_kill_sys`, exposure-risk veto, angular outmaneuver ratio, and superior-force harassment advantage) driving synchronized 60 Hz ship-system activation across linear drives, offensive amps, omni agility jets / Temporal Shell, blink displacers, and targeted debuffs.
  - Added **Captain's Survival Horizon** break-off (4 Hz flux/hard-flux/armor-hull loss EMAs scaled by officer personality from Timid/Cautious through Reckless), active 60 Hz shield-first survival escape helm with anti-hijack guards, fresh-sister relief cycling, and first-principles anti-blink stern-engine defense.
- **Externalized Submoddable Nomenclature Library, New Faction Profiles & Domain Roman Numbering (`division_faction_library.json`, `division_faction_doctrines.json`, `DivisionNomenclature`, `FactionLibrary`):**
  - Externalized naming presets, **14 Convergence OTC origins**, cultural pools, and special nomenclatures into `mod/data/config/division_faction_library.json` with clean submod overlay support.
  - Synchronized player-selectable nomenclatures **1:1** with live AI faction nomenclatures (14 core + 9 auto-unlocked modded presets), added native support for **Mess** (`Sub-Swarms`), **Remnant** (`OpFor Divisions`), **Derelict** (`Drone Divisions`), and **Dustkeepers** (`sotf_dustkeepers`), added pause-gated `5–30s` **Threat** status timers, and applied Roman combat numbering (`I`, `II`, `III`...) for Domain-descendant factions with one-time cached NPC name migration.
- **Optional Battle Flight Recorder (`v3`), Replay Analyzer & Decision Tree Viewer (`BattleFlightRecorder`, `BattleReplayAnalyzer`, `analyze_replays.sh`, `build_viewer.sh`, `DivisionTuning`):**
  - Added an optional **Record Battle Flight-Recorder Replays** LunaLib toggle (default `OFF`) recording zero-allocation 2D ship/division/fleet telemetry to `saves/common/division_ai_replays/`, paired with a 3-tier statistical analyzer, destroyed-ship loss audit, counterfactual snapshot re-evaluator, and standalone HTML replay viewer (`analyze_replays.sh`).
  - Added an automated interactive **Decision Tree Viewer** (`build_viewer.sh` → `docs/division-ai-decision-tree-viewer.html`) and extracted behavior-preserving `DivisionTuning` haul-out tables (`Spec 05`).

### Changed & Improved
- **Pure Physical TSFC Combat C2 Overhaul (Replacing DP Heuristics) (`BattlefieldFirepowerEvaluator`, `OtcAI`, `DivisionCommanderAI`, `DivisionFrontageAndStationPipeline`, `DivisionShipFlagDispatcher`, `DivisionPlayerOrderBridge`):**
  - Replaced DP/FP tactical decision metrics with continuous physical **Time–Space–Firepower–Convergence (TSFC)** metrics (flux-sustained & simultaneous-arc TSF, anvil durability, EHP, speed, and weapon physics) with strict **Side-1 symmetry** and **Fog-of-War honesty**.
  - **Division-Leader Frontage Negotiation:** Divisions targeting the same enemy cluster negotiate non-overlapping angular firing wedges to extend the firing line instead of stacking behind one another, backed by inter-division line-passing corridors and tangential peer deconfliction.
  - **TSFC Marginal Exchange & Kill Conversion:** Every division evaluates its own marginal exchange before committing (preventing suicidal lunges and honoring viable concentration), paired with `50%` less overkill aversion, a wounded-target finish floor so battered hulls stay prioritized until destroyed, Kill-Press Pursuit Overrides against pressured/overloaded/venting targets, arrival-gated Time-on-Target setpiece strikes, and opportunistic safe/LOS-blocked venting.
  - **Doctrinal `"Match Guns"` Standoff Default:** Introduced 3-state standoff inheritance (`Inherit` / `Match Guns` / custom range) defaulting across division types to main-battery bearing range (OP-weighted P30) with automatic one-time save migration.
  - **Modular C2 Pipeline Decomposition:** Split monolithic C2 paths into dedicated modules (`DivisionFrontageAndStationPipeline`, `DivisionPlayerOrderBridge`, `DivisionShipFlagDispatcher`).
- **Voidstrike & Strike Craft Newtonian Physics Overhaul (`VoidstrikeCoordinator`, `DivisionFormationNavigator`, `ShipCaptainAI`):**
  - Added carrier **`"Match Fighter Range"`** standoff (`80%` OP-weighted LPC max range), carrier-rear deployment clamping, discrete roster-locked Voidstrike sorties, 2-tier pure-Newtonian formation flight and terminal gunnery, full-burner inbound approach with zero mid-void braking, guided homing strike friendly-LOF bypass (`fBlk=0`), and TSFC PD/flak-rose skirting.
- **Harmonized Player Warroom Commands & Adaptive Convergence Steering (`DivisionPlayerOrderBridge`, `DivisionCommanderAI`, `OtcAI`, `ShipCaptainAI`):**
  - Harmonized player Warroom commands cleanly across all 4 OTC command authorities, adapted Convergence formation steering to local support (preserving carrier pairs, synchronized strikes, and shared lanes while yielding independent approaches to ship AI on contact), and fixed `BasicShipAI` cooperation across contact and guide handoffs.
- **Consolidated Combat Music Mode (`DivisionAISettings`, `DynamicBattleMusicController`, `LunaSettings.csv`):**
  - Consolidated dynamic battle music settings into a single **Combat Music Mode** radio (`Auto` / `Always Division AI` / `Vanilla or Music Mods`) that automatically yields to boss themes and external music mods (including **Music Switcher** pre-battle deployment handoff), with automatic migration of legacy `v1.26a` LunaSettings JSON.
- **Starsector `0.98.5a-RC10` & `0.98a-RC8` Dual Compatibility (`mod_info.json`, `division_ai.version`, `ObfuscatedBytecodeBridge`):**
  - Verified all **8 zero-reflection `MethodHandle` bridges** (including `FleetMemberPreviewRenderer`) inside `ScriptClassLoader` across Windows, macOS, and Linux **`0.98.5a-RC10`** and Windows **`0.98a-RC8`**, with full `0.98a-RC8` bytecode linkage verification.

### Fixed
- **Convergence OTC Handoff, Disruption Cooldowns & Blackout Strike Lapses (`DivisionOtcCommandManager`, `OtcBattlePlanner`, `DivisionDeploymentDialogOrganizer`):**
  - Handed off Convergence command cleanly on retreat or flagship/hull loss while preserving order disruption across succession (`20s` flagship / `10s` non-flagship Convergence, `60s` regular flagship), keeping reserve selections locked and permitting human reassignment after the final Convergence ship withdraws.
  - Retired pending/committed strike plans cleanly on their own clock during OTC disruption/blackout instead of freezing them.
- **Deployment, Warroom & Tactical Reliability Fixes (`DivisionUiWidgets`, `FleetDoctrineDialog`, `OtcAI`, `ShipSystemCoordinator`, `BattleFlightRecorder`):**
  - Fixed phantom clicks on scrolled OTC pennants, endgame mop-up cruiser bog-downs, Warroom situation card layout resets across modes/resizes, ship-system classification mismatches, unreachable battle-zone relief dispatches, supporting-line target continuity across guide handoffs, and Battle Flight Recorder saves across combat-to-campaign teardown.

---

## [v1.26a] — 2026-11-30 (Starsector `0.98.5a-RC9` & `0.98a-RC8`)

### Fixed & Improved
- **Advanced Gunnery Control (`CustomShipAI`) & Third-Party `ShipAIPlugin` Decorator Compatibility (`ShipCaptainAI`):**
  - Fixed a combat `StackOverflowError` when **Advanced Gunnery Control** (`CustomShipAI`) or other third-party `ShipAIPlugin` decorators wrapped `ShipCaptainAI` mid-battle (`Ship$ShipAIWrapper`). `ShipCaptainAI` now probes delegation chains via zero-reflection, zero-allocation sentinels (`delegationChainContainsSelf`), preserves outer third-party decorators across 10 Hz C2 syncs and inner `setShipAI(this)` re-applications, uses a per-method re-entrancy bitmask (`activeDispatchMask`), and caches `ShipwideAIFlags` directly from `delegate.getAIFlags()` without re-entering vanilla `Ship.getAIFlags()`.
- **Dynamic Convergence OTC Portraits & LunaLib `1:1` / `1.72x` Aspect Setting (`DivisionOtcCommandManager`, `FleetCommandPanel`, `OtcSelectionModalDialog`, `DivisionAISettings`, `LunaSettings.csv`):**
  - Replaced hardcoded stretched Alpha Core portraits (`portrait_ai2b.png`) with dynamic portrait resolution (`resolveDynamicOtcPortrait`) from the active AI persona, ship captain, or AI core commodity icon, and displayed distinct AI persona names (`<Name> (<Hull-Class>)`) on the Deployment Fleet Command card.
  - Added **`Convergence OTC Portrait`** (`divai_convergence_portrait_aspect`: **`1:1`** default vs. **`1.72x`** wide) under **Warroom & Tactical Map (Tab)** in LunaLib Mod Settings.
- **Modded Alpha+ Convergence OTC Eligibility & Origin-Specific Nomenclature (`DivisionOtcCommandManager`, `DivisionNomenclature`, `DivisionDeploymentDialogOrganizer`, `DivisionCombatLog`):**
  - Qualified Alpha Core-equivalent and transcendent modded AI cores, warminds, syncores, archdaemons, and synthetic personas across **Secrets of the Frontier**, **Random Assortment of Things**, **Ashes of the Domain (VoS)**, **Knights of Ludd**, **United Aurora Federation**, **Tahlan Shipworks**, **Ship Mastery System**, **JaydeePiracy**, **Arma Armatura**, **Exotica Technologies**, and **HMI** (plus a generic high-tier `AICoreOfficerPlugin` fallback) while strictly excluding Gamma/Beta/sub-Alpha tiers.
  - Replaced universal Tri-Tachyon `ORDO COGITATOR/MASTER` headers on non-Tri-Tachyon minds with lore-accurate `ConvergenceOrigin` headers across both the Fleet Command panel and combat radio chatter (`DERELICT COMMAND/WARDEN`, `OMEGA NEXUS/PRIME`, `WARMIND NETWORK/ANNEX`, `PHASE CONCORD/PRIME`, `AUTOMATA SYNCORE/PRIME`, `EXOTECH PROCESSOR/PRIME`, `ABYSSAL NEXUS/LOCUS`, `NEURAL NEXUS/PRIME`, `HEL NETWORK/ARCHDAEMON`, `SILBERHERZ/CONTROL`, and `CONVERGENCE NEXUS/MASTER`).

---

## [v1.26] — 2026-11-29 (Starsector `0.98.5a-RC9` & `0.98a-RC8`)

### Added & Improved
- **Single-Capper Objective Pad Formation & `CAPTURE` vs. `ASSAULT` Threat Discipline (`DivisionCommanderAI`, `DivisionFormationNavigator`, `ShipCaptainAI`, `ShipSystemCoordinator`):**
  - **Single-Capper Pad Geometry:** On any objective capture/assault order, a single designated capper ship (`designatedCapperId`, dynamically relaying if damaged/venting) steps onto the pad inside the `700u` capture ring while remaining wingmen hold full combat formation outside the pad (`480u+` forward/lateral), keeping `75%+` of capping divisions screening and firing instead of clumping inside AoE/arc-blocking balls.
  - **`CAPTURE` Standoff vs. `ASSAULT` Push:** Explicit Warroom `CAPTURE` orders now mirror vanilla `com.fs.starfarer.combat.ai.I` threat discipline — divisions stand off (`TRADE_SPACE_FOR_TIME`) from enemy-held objectives defended by locally superior forces while retaining their assigned objective (`underDirectObjectiveOrder`) to re-probe cleanly as friendly fire support arrives, whereas explicit `ASSAULT` orders push onto contested pads unconditionally.
- **Task-Group-Scoped OTC & Player Warroom Detachment (`OtcAI`, `OtcBattlePlanner`, `DivisionCommanderAI`):**
  - Divisions executing direct player Warroom waypoint (`CONTROL` / `DEFEND` / `RALLY`) or objective (`CAPTURE` / `ASSAULT`) orders cleanly detach from OTC macro-formation pulls, while non-detached divisions remain cohesively coupled under OTC Task-Group force-ratio calculation (`coupledTheaterRatio`) so off-axis skirmishes never trigger premature fleet-wide `GENERAL_CHASE`.
  - Campaign battles with `0` player-created divisions leave unassigned player hulls under 100% native vanilla/Warroom control without auto-forming synthetic divisions.
- **Hull-Safe Intra-Division Spacing & 60 Hz `ShipCaptainAI` Seam Hardening (`DivisionFormationNavigator`, `ShipCaptainAI`):**
  - Floored intra-division slot spacing above pairwise physical hull collision radii (`1.35x` radius sum + `120u` margin) so oversized dreadnoughts and modded supercapitals never overlap or rear-end divisionmates.
  - Preserved `BasicShipAI` maneuver state across routine C2 station updates (canceling delegate maneuvers only on genuine `AssignedOrderType` transitions) and suppressed offensive Burn Drive / travel system vetoes when blocked by friendly hulls ahead.
- **Content-Agnostic `"Convergence OTC"` Terminology & Expanded `FleetDoctrineDialog` Tooltips (`DivisionOtcCommandManager`, `DivisionCombatLog`, `FleetCommandPanel`, `OtcSelectionModalDialog`, `DivisionUiWidgets`, `FleetDoctrineDialog`, `DivisionCodexSetup`):**
  - Renamed all user-facing `"Alpha Core OTC"` HUD badges, selection cards, combat chatter, and command-blackout messages (`"final Convergence OTC"`) to `"Convergence OTC"` so modded AI/automated commanders integrate seamlessly alongside vanilla Alpha Cores while preserving custom AI captain names.
  - Added full hover tooltip and `F2` Spacer's Manual jump coverage across recently added `FleetDoctrineDialog` controls and row labels (Conduct of Battle 5-axis custom rows & dropdowns, Speed Governor & Engine Telegraph, Hull-Group & 24 Division-Type accordions, Ship Spacing, Opening/Main Strike Craft dropdowns, Wing Split, Combat Freighters, and the Capability x Hull Division Creation matrix).

---

## [v1.25a] — 2026-11-28 (Starsector `0.98.5a-RC9` & `0.98a-RC8`)

### Fixed
- **Cohesive AI Deployment Soft-Lock & Reinforcement Starvation Hardening (`DivisionDeploymentPlanner`, `DivisionDeploymentDialogOrganizer`):**
  - **Wingless `CARRIER` Hull Deadlock Fix:** Partitioned `VanillaWheelBucket` across all 18 disjoint `(hullSize, isCarrier, hasFittedWings, isCivilian)` combinations isomorphic to vanilla `admiral.G`, fixing a reserve/initial deployment deadlock when modded drone ships (`ShipTypeHints.CARRIER` with `0` fighter bays, e.g. **Knights of Ludd** `zea_dawn_xuangui`) or empty-bay carriers shared reserves with standard combat hulls.
  - **Anti-Phase-Cheese Civilian Wheel Rewrite Fix:** Split civilian reserve buckets by hull class (`Capital`, `Cruiser`, `Destroyer`, `Frigate`) so Civilian Frigates never block Civilian Destroyers/Cruisers/Capitals when vanilla's anti-phase-cheese detector rewrites `FRIGATE` wheel slots to `DESTROYER`.
  - **Allied Pursuit `CR <= 10%` Parity:** Matched vanilla `admiral.G`'s `CR <= 10%` filter on Allied AI fleets in Pursuit battles (`ATTACK` vs `ESCAPE`) so low-CR allied wingmen never block deployable `10%–39%` CR allied ships.
  - **Starsector `0.98.5a-RC9` `AdmiralAIConfig.softDeploymentLimits` Parity:** Added zero-reflection `MethodHandles.publicLookup()` support for `0.98.5a-RC9`'s new `softDeploymentLimits` and `softDeploymentLimitFilters` (such as Threat `fabricator_unit` caps) so soft-capped hulls in active divisions never block uncapped capitals.
  - **Orbital Station & Mixed-Division Reinforcement Batching Fix:** Excluded `isStation()` DP and mid-battle-undeployable division partners from the 2-ship Cruiser/Capital trickle-batching guard so high-DP Star Fortresses/Battlestations never starve mobile Cruiser/Capital reinforcements.
  - **Mod Boss `AdmiralPluginDelegate` Chaining & Circuit-Breaker Failsafe:** Preserved and chained upstream mod `AdmiralPluginDelegate`s (such as **Ship Mastery System** Remote Beacon defenders) with peer pre-filtering to prevent mutual vetoes, added a stateful consecutive peer-veto circuit breaker (`fail-open`) so unforeseen modded deployment rules can never stall a battle, and added defensive tail preservation on player `reserveMembersList` re-layouts.

---

## [v1.25] — 2026-11-26 (Starsector `0.98.5a-RC9` & `0.98a-RC8`)

### Added
- **Better Combat & Variable Combat Physics Integration (`CombatPhysicsProfile`, `DivisionEngineTelegraph`, `DivisionCaptainAIDelegate`, `DivisionAdmiralDelegate`):**
  - Generic live-spec `CombatPhysicsProfile` automatically detects overhaul combat physics (including **Better Combat** `3x+` weapon/missile/fighter envelopes, projectile dropoff, `3x` broadphase vs. physical bounds, and high-velocity kinematics) and scales intra-division station spacing, inter-division intervals, gun/missile/carrier standoffs, TSFC/Warroom overlays, and save-load defaults multiplicatively — with clean bidirectional **Better Combat <-> Vanilla** save migration that preserves manual player overrides.
  - Added a 60 Hz **Ship Captain AI (`DivisionCaptainAIDelegate`)** & **Naval Engine Order Telegraph (`1/3`, `1/2`, `Full`, `Flank`, `Auto`)** with Newtonian braking-distance trimming, incoming missile/airstrike salvo evasion & damper use, beam-dropoff autofire rescue, and burn/vent safety vetoes, plus **Division-Cohesive AI Deployment (`DivisionAdmiralDelegate`)** so NPC admirals deploy cohesive divisions led by their Division Leaders.
- **24 Active Division Archetypes (`Battlecarrier`, `Aviation Cruiser`, `Aviation Destroyer`), `0.98a` Codex Pages & Soft Fleet Intro Tour:**
  - Expanded division archetypes from 22 to **24**, introducing dedicated **Battlecarrier Division** (Capital), **Aviation Cruiser Division** (Cruiser), and **Aviation Destroyer Division** (Destroyer) roles alongside a redesigned **Division Creation** matrix (`By Combat Role` x `By Hull Class`) in `Fleet Doctrine`.
  - Added **6 native `0.98a` `CodexEntryV2` manual pages** (with live `F2` context links from campaign dialogs) and a non-blocking **Soft Fleet Intro Tour** on the Campaign Fleet (`F`) screen with Galatia/tutorial modal conflict guards.
- **Starsector `0.98.5a-RC9` & `0.98a-RC8` Cross-Platform Compatibility:**
  - Verified all 7 zero-reflection `ObfuscatedBytecodeBridge` + `MethodHandles` bridges across **Windows, macOS, and Linux `0.98.5a-RC9`** and **`0.98a-RC8`** (`ScriptClassLoader` sandbox + full constant-pool linkage checks).

### Changed & Improved
- **Lore-Grounded Battlecarrier Doctrine Audit & Military-First Nomenclature Pass:**
  - Aligned starting player defaults with Domain/Hegemony naval organization: **Battlecarrier** division splitting is **`OFF` by default** in `Division Creation` (folding `Legion`s and hybrid hulls into gun-line divisions out of the box, 1-click toggleable `ON` globally or per hull class), and **`Combat Freighters as Warships`** is **`ON` by default**.
  - Audited canonical and modded lore across all **38 faction groups** (`division_faction_library.json` & `division_faction_doctrines.json`): vanilla factions fold battlecarriers into standard battle lines or carrier wings, while canonically battlecarrier/aviation-cruiser-centric modded navies (**UAF**, **Royal November**, **Mayasuran Navy**, **Diable Avionics**, **Arma Armatura**) field dedicated **Battlecarrier**, **Aviation Cruiser**, and **Aviation Destroyer** formations.
  - Completed a military-first, cultural-second nomenclature sweep across all 8 player presets, 38 faction libraries, and legacy save migrations (`Battlecarrier` / `Aviation Cruiser` / `Aviation Destroyer`), and overhauled UI copy across `FleetDoctrineDialog` and `DivisionConfigureSubscreen` in plain, readable English (folding redundant `Posture` bars cleanly into `Mission`).
- **Same-Hull-First Auto-Assign, Untethered First-Strike Recon & Linear Warfare Parity:**
  - Updated `Auto-Assign` and division formation to group identical/canonical hull families together first up to hull limits before mixing hull types.
  - Untangled C2 decision chains (`Scenarios 38–45`): untethered opening Fog-of-War recon & Search-and-Destroy first strikes, three-tier bow/broadside combat bearing discipline, smooth line wheeling, shielded backout, frigate-spam de-skewing, explicit OTC flagship precedence, Linear Warfare battle-line parity, and Main-Body-anchored carrier stations.

### Fixed
- **`"Combat Freighters as Warships"` Live Switch & `civgrade` Warship Conversions:**
  - Detected built-in `"civgrade"` warship conversions (`Buffalo Mk.II`, `Venture`, `Prometheus Mk.II`, `Atlas Mk.II`, `Colossus Mk.II`/`Mk.III`, `Mudskipper Mk.II`) and modded armed freighters/tankers/liners with zero false positives on pure civilians; toggling the switch in `Division Creation` now immediately reconciles existing player divisions between warship divisions and `Service Groups`, sorts `Atlas Mk.II` divisions at capital warship rank, and routes mid-battle reinforcements accurately.
- **Dynamic Battle Music & 60 Hz / 10 Hz Frame-Budget Optimizations:**
  - Fixed live dynamic battle music layer triggering and optimized 60 Hz / 10 Hz / 2 Hz C2 & TSFC frame budgets (`<0.7 ms` avg across 100 ships, zero per-frame combat list copies).

---

## [v1.2.0a] — 2026-11-18 (Starsector `0.98.5a-RC7` & `0.98a-RC8`)

### Fixed
- **Refit Simulator Default UI & Zero-Division Bypass (`BattlefieldFirepowerEvaluator`, `DivisionDeploymentDialogOrganizer`, `DivisionAICombatPlugin`, `DivisionAutoFormer`):**
  - Excluded Refit Simulator sessions (`isSimulation()`, `isInCampaignSim()`, `isInMissionSim()`) from Deployment Dialog organization, Warroom (`Tab`) tactical overlays, pre-render wave hooks, and combat division instantiation so both the Simulator **Opponents** and **Allies** tabs use 100% default vanilla UI and Simulator fights run without instantiating divisions.

---

## [v1.2.0] — 2026-11-18 (Starsector `0.98.5a-RC7` & `0.98a-RC8`)

### Added
- **Conduct of Battle System, Pre-Battle Fighting Style Strip & Naval Pennant Art (`FightingStyleModalDialog`, `FleetCommandPanel`, `FleetDoctrineDialog`):**
  - Added a new fleet-level **Conduct of Battle** operational posture with custom cel-shaded naval pennant icons (monocolor shaded in-game ship and strike-craft sprites over silver tactical geometry):
    - **Light Forces and Strike Warfare** (`Open Flotilla` / `Active Contest` / `Torpedo & Strike Runs` / `Skirmish & Withdraw`)
    - **Linear Warfare** (`Battle Line` / `Light Forces Only` / `Surface Gunfire` / `Line Cohesion`)
    - **Carrier-Centric Operations** (`Carrier Screen` / `Fleet Axis Only` / `Carrier Strike` / `Close Screen`)
    - **Custom Conduct of Battle** via a 4-axis **Customize** modal (`Operational Anchor`, `Objective Capture Policy`, `Decisive Arm`, `Engagement Discipline`)
  - Combined **Command Style**, **Conduct of Battle**, **Fleet Formation**, and **Multi-Division Setpiece** into a streamlined pre-battle Deployment Screen **Fighting Style** strip with **strict battle-scoped doctrine isolation** (pre-battle tweaks persist across reinforcement waves for that encounter and stay cleanly isolated from Allied AI fleets without overwriting your saved Campaign Fleet Doctrine).
  - **Dynamic Hybrid NPC Conduct of Battle:** Enemy and Allied AI commanders dynamically adapt their Conduct of Battle to the hulls actually deployed on the field when their doctrinal battleline or carrier core is absent.
- **6 New Specialist Division Archetypes (22 Active Division Types Total) & Faction Library Expansion:**
  - Expanded division types from 16 to 22: **Battlecruiser Division**, **Battlecarrier Division** (with doctrinal faction-specific folding into Battle Line or Carrier Wing where appropriate), **Phase Cruiser Division**, **Strike Destroyer Division**, **Strike Frigate Division**, and **Missile Phase Division** (including dedicated Missile Autoforge phase-salvo and reload-retreat AI).
  - Expanded `division_faction_library.json` and `division_faction_doctrines.json` to **38 faction groups**, adding native cultural nomenclature and doctrines for **Symbiotic Void Creatures** (`vwl` Void Wildlife, `svc` Symbiotic Void Creatures, `bugmaster` Bugmaster, `mmm` Mind Metamorphosis) plus **Asteroid Mining** compatibility (`neutral` / inert mining asteroid & non-combat entity exclusion).
- **3-State Player Fighter Posture Cycle (`Z` Key) & Carrier Flight-Deck Upgrades:**
  - When personally piloting a ship assigned to a division, pressing **`Z`** now cycles cleanly through **3 postures**: `Regroup`, `Engage`, and `Division Control` (delegating your wings to your Division Commander / Voidstrike Coordinator while retaining manual helm of your ship), with clean handoff on Autopilot (`U`) and Ship Transfer (`X`); unassigned player ships remain strictly 2-state vanilla.
  - Preserved carrier **Zero-Flux Boost** while maneuvering out of combat and added native support for `0u`/DTA and ranged Support LPCs.
- **Starsector `0.98.5a-RC7` & `0.98a-RC8` Dual Compatibility + Native `1280x720` & High-DPI UI Layout:**
  - Verified single-JAR zero-dependency compatibility across **Starsector `0.98.5a-RC7` and `0.98a-RC8`** (Windows, macOS, and Linux), and added responsive `1280x720` and High-DPI layout scaling across `FleetDoctrineDialog`, `DivisionConfigureSubscreen`, `DivisionEditorDialog`, `DivisionFleetTabInjector`, and `DivisionDeploymentDialogOrganizer`.

### Changed & Improved
- **Time-Space-Force Convergence (TSFC), Lanchester Overmatch & Constituent-Ship Tactical AI:**
  - Completed a domain-physics TSFC pass with generic Lanchester force-overmatch scoring (`localForceRatio`), orthogonal crossfire & seam targeting, reachability gating, and Human C2 target/line discipline.
  - Added **Run the Gauntlet** bow-first breakout and **Reinforcement Corridor** protection with rally hysteresis so cut-off or reinforcing divisions punch back to the friendly main body instead of trickling in piecemeal; improved 4+ ship single-outlier retention, **Safety Overrides** standoff clamping, capital **death-blast clearance**, **Open Flotilla** spacing, CAP hysteresis, flux/vent discipline, and objective capture discipline.
  - Overhauled Warroom (`Tab`) division and Voidstrike tactical envelopes to TSFC visual parity with fast `O(N)` concave scanline striping, and decomposed monolithic C2 entry points into focused phase helpers.

### Performance & Fixed
- **`O(1)` Mega-Modded Campaign Scalability, Zero-Stutter Combat & 100% Save-Removal Safety:**
  - Overhauled campaign faction division indexing (`FactionFleetDoctrines`) to `O(1)` for mega-modded / Nexerelin sectors and enforced strict plain-JDK persistence (`HashMap`, `ArrayList`, primitives/Strings) verified before save so the mod remains 100% safe to remove mid-save at any time.
  - Fixed the `~100x/sec` Pirate/low-organization battle stutter by recording intentionally independent hulls once per battle (`BattleGroupState.checkedUnassignedShipIds`), deduplicating `sourceFleet` lookups per wave (`specsBySourceFleet`), and replacing `DivisionNomenclature.migrateLegacyDivisionName`'s nested loop (`47,520` String allocations/call) with an `O(1)` `HashMap` lookup.
  - Added `O(1)` ship/division sensor caches, eliminated per-frame combat list/string allocations, guarded vanilla's Warroom UI against NPE crashes when inspecting wiped-out fighter wings, fixed station C2 sync/haul-out edge cases, and cached live DP battle summaries across post-combat teardown.

---

## [v1.1.2c] — 2026-11-13 (Starsector `0.98.5a-RC5` & `0.98a-RC8`)

### Compatibility, Changed & Added
- **Removed Unused `LazyLib` (`lw_lazylib`) Dependency (Zero Required Dependencies):**
  - Removed the leftover `lw_lazylib` dependency block from `mod/mod_info.json`, build/test classpaths, `README.md`, and the TriOS TriLink badge URL so **Divisions: Command and Control** runs 100% standalone out of the box on both vanilla `0.98.5a-RC5` and `0.98a-RC8` without requiring `LazyLib` (`LunaLib` remains optional for in-game Mod Settings).
- **Dual Starsector `0.98.5a-RC5` & `0.98a-RC8` Compatibility (Windows, macOS & Linux):**
  - Updated `mod_info.json` and `division_ai.version` to `0.98.5a-RC5` while maintaining 100% dual compatibility with `0.98a-RC8` (both Starsector's launcher and TriOS parse `0.98a-RC8` and `0.98.5a-RC5` under the same `0.98` major/minor version family, allowing normal enabling on both versions without force-enabling, and all 10,751 bytecode references + all 7 `ObfuscatedBytecodeBridge` handles resolve cleanly on both `0.98a-RC8` and `0.98.5a-RC5`).
  - Verified all 7 zero-reflection `ObfuscatedBytecodeBridge` + `java.lang.invoke.MethodHandles` bridges (`DivisionDeploymentDialogOrganizer`, `DivisionCommanderAI`, `DivisionTacticalMapOverlay`, `CampaignFleetTooltipOrganizer`, `DivisionFleetTabInjector`, `DynamicBattleMusicController`, and `DivisionAISettings`) inside `com.fs.starfarer.loading.scripts.ScriptClassLoader` across the Windows, macOS, and Linux `0.98.5a-RC5` builds.
- **New `0.98.5a-RC5` Vanilla Faction Support (`diktat_achilles` — Sindrian Reformers):**
  - Added native Fleet Doctrine (`COMMAND_BY_DIRECTION`, `GRAND_WEDGE_SPEARHEAD`, `HAMMER_AND_ANVIL`, `DOUBLING: true`), military-first division nomenclature (`Reformer Battle Line`, `Reformer Cruiser Squadron`, `Reformer Destroyer Flotilla`, `Reformer Frigate Picket`, `Reformer Carrier Wing`), and `Reformer Command` OTC title support for the Reformed Sindrian Diktat (`diktat_achilles`).

### Fixed
- **`StarfarerSettings` Fleet & Battle Size Override Resolution (`DivisionAISettings` & `ObfuscatedBytecodeBridge`):**
  - Fixed `DivisionAISettings` fleet/battle size overrides silently failing on `0.98.5a-RC5` after `StarfarerSettings.new(int)` (`setBattleSize`) and `StarfarerSettings."new.new"` (`maxShipsInFleet` cached float field) were re-obfuscated to `\u00d200000(int)` and `\u00d3\u00d20000`. `DivisionAISettings` now binds public `SettingsAPI.setBattleSize(int)` when present and resolves the `StarfarerSettings` method/field names directly from `StarfarerSettings$1` bytecode across all platforms and versions.
- **"Focus on Carriers" Checkbox Action Binding & `0.98.5a-RC5` Deprecation Cleanups:**
  - Fixed `FleetDoctrineDialog` and `DivisionConfigureSubscreen` accidentally invoking the deprecated 7-argument `TooltipMakerAPI.addCheckbox(..., String font, ...)` overload instead of the 8-argument `(..., Object data, String font, ...)` overload on the **Focus on Carriers** checkbox (which passed the toggle action ID as the font path instead of `ButtonAPI.getCustomData()`), and updated `DivisionShowcaseMissions` objective creation to the non-deprecated 3-argument `MissionDefinitionAPI.addObjective(x, y, type)` API.

---

## [v1.1.2] — 2026-11-13 (Starsector `0.98a-RC8`)

### Added
- **Decoupled Division Hull Missions vs. Strike Craft Missions (`StrikeCraftMissionType` & `CARRIER_STANDOFF`):**
  - Separated warship hull missions (`Scouting`, `Close Action`, `Standoff Engagement`, `Carrier Standoff`, `Envelopment`, `ToT Alpha Strike`, `Screen`, `Reserve`, `Martyrdom`) from flight-deck strike craft missions (`Match Division`, `Armed Recon`, `Space Superiority`, `Combat Space Patrol`, `Cyclic Voidstrikes`, `Deckload Voidstrike`, `Alpha Voidstrike`, `Hold on Deck`) inside **Strike Craft Options** (`FleetDoctrineDialog`, `DivisionConfigureSubscreen`, `DivisionEditorDialog`).
  - Surface divisions with Converted Hangars can now brawl or flank up front while their fighter bays independently fly `Combat Space Patrol` or merge into fleet-wide `Alpha Voidstrikes`, and battlecarriers (`Legion`, `Odyssey`) can push `Close Action` while keeping a dedicated CAP umbrella overhead. Existing carrier saves migrate automatically.
- **Advanced Strike Craft Gunnery, Targeting Controls & 4x4 Academy Wargame Showcase Missions:**
  - Added **Voidstrike Targeting Bias** (`Free Selection`, `Cruisers & Capitals`, `Capitals First`), **Focus on Carriers** toggle, **Attack Geometry** (`Direct`, `L-Crossfire`, `Pincer`), **Split Mode** (`Unified`, `Split Axes`, `Split Targets`), **Gunnery Mode** (`Precision`, `Area`), and **AoA Correction** (`Low`, `Strong`), plus predictive friendly-fire line-of-fire gating and friendly-hull clear-lane sidestepping.
  - Completed a full carrier & Voidstrike doctrinal sweep across all 36 built-in/modded library factions and 4 carrier archetypes (`sd=2, sw=4` defaults), and added 16 playable **Academy Wargame Showcase Missions** (`D1-1` through `D4-4`: Hegemony, Persean League, Tri-Tachyon, and Remnant Ordo).
- **Military-First Fleet Nomenclature Sweep & Legacy Save Migration:**
  - Audited and refined all 8 player-selectable Fleet Nomenclature presets, 30+ vanilla and modded faction libraries (war, merchant, smuggler, and salvage roles), and showcase wargame rosters so hull classes and tactical echelons always come first (`Armada Battle Line`, `Warden Cruiser Squadron`, `Vigil Frigate Picket`, `Heavy Flight Group`, `Cruiser Mora`, `Guard Battle Line`, `Frigate Wolfpack`) and cultural/institutional symbols come second, with automatic save-load migration for unmodified pre-v1.1.2 default names.

### Performance & UI
- **Instant Fleet Doctrine Window & 6-Group Hull-Type Accordion:**
  - Eliminated Fleet Doctrine opening lag by opening on `Command Scheme`, organizing all 16 division types into a clean 6-group hull-type accordion (`Frigates`, `Destroyers`, `Cruisers`, `Capitals`, `Carriers`, `Special & Auxiliary`), culling off-viewport rows, and wrapping UI labels in-place without button overlap.

### Fixed
- **Pure-Command Newtonian Strike Craft Flight Physics (Zero Ship-Center Magnet Bugs):**
  - Removed all direct `fighter.setFacing(...)` and `fighter.getVelocity().set(...)` kinematic overrides from `VoidstrikeCoordinator`, driving strike craft exclusively through vanilla `ShipCommand` thrusters (`TURN_LEFT` / `TURN_RIGHT`, `ACCELERATE`, `DECELERATE`, `STRAFE_*`), inbound-only turn-in gates, latched flank hysteresis, and clean carrier landing-bay handoffs so fighters never snap-turn, teleport velocity, or magnet onto ship centers.
- **Campaign Battle C2 Setpieces, Convoy General Chase, Anvil Stability & Telemetry Hygiene:**
  - Civilian `Service Group` / crippled-only encounters bypass marshaling Setpieces and immediately enter `General Chase` so warships run down fleeing freighters instead of staging backward while convoys escape sensor range.
  - Prevented 1-division light frigate packs (`< 20 FP`) from spamming fleet-wide Setpieces (`35s` Setpiece cooldown), kept the Main Effort anvil steady on `FORM_LINE` during Hammer & Anvil / Double Envelopment / Kill-Box execution until the target visibly breaks, suppressed duplicate 24s repeat intent radio/log lines when `(intent, target)` has not changed, reclaimed uncommitted transient Voidstrike sortie numbers so numbering never skips, and flushed `BATTLE SUMMARY:` logs on early Campaign "Claim Victory" / "Pursue" / "Clean Disengage" exits.
- **Voidstrike Split-Wing (`Pincer Envelopment` / `L-Crossfire` / `Split Axes` / `Split Targets`) Multi-Angle Lethality & Synchronization:**
  - **One-Way Latched Flanking Gates (`flankingGateClearedTargetByFighter`):** Fixed a memoryless gate-oscillation bug in `VoidstrikeCoordinator.advanceEveryFrameStrikeCraftGunnery` where strike craft reaching their flanking turning gate (`<= 185u`) would step inward toward the enemy, fall outside the gate radius while still turning, and flip back into `onFlankingDogleg = true` (blocking `ShipCommand.FIRE` and turning 180° back toward the gate). Once a fighter or its squadron leader clears its flanking gate or crosses the gate plane inward, gate clearance is now latched for that target until ordnance expenditure or return.
  - **Multi-Angle Time-on-Target (ToT) Jaw Pacing:** Added `maxArmedSubWingEtaSec` synchronization across all armed sub-wings in a multi-angle strike (`PINCER_ENVELOPMENT`, `ANVIL_CROSSFIRE`, `SPLIT_AXES`). Shorter/faster attack legs (such as the `0°` Anvil leg in L-Crossfire or the nearer Pincer jaw) pace their approach speed while outside enemy PD range (`> 820u` and not under fire) so all attack axes roll in and release ordnance simultaneously to split and overwhelm enemy PD.
  - **Compact Per-Jaw Formation Indexing & AA-Aware Flank Selection:** Indexed `subColIdx` and `subRankIdx` per sub-wing/jaw (`gateDist = 620 + subRankIdx * 65u`) rather than across all 18+ squadrons in a division, and updated `resolveExposedFlankSign` to penalize flanks guarded by adjacent non-target enemy AA ships within `720u`.
  - **Active Voidstrike Cohesion Across Wide Pincer Jaws:** Updated `reconcileVoidstrikesForSide` Step 1 so squadrons already belonging to the same active `VoidstrikeRecord` remain unified in a single Voidstrike entity even when Port and Starboard Pincer jaws separate by `> 1,200u`.
- **Strike Craft Survivability, Standoff Release & Modded Gunship/Corvette Compatibility:**
  - **PD-Gated Evasive Jinking:** Restricted sinusoidal anti-AA jinking in `computeAntiAaEvasionWaypoint` to actual enemy PD threat envelopes (`dToTarget <= 880u` or within `760u` of an adjacent enemy AA ship, or when actively taking shield/hull damage) so strike craft fly straight at 100% speed during long-range approach instead of bleeding speed outside PD range.
  - **Full-Range Standoff Ordnance Release & No Point-Blank Dive-Through:** Removed the `+240u` behind-target dive projection on `MOVEMENT_DEST`, raised `applyTerminalStrikeCraftGunnery`'s damping envelope to `880u` (closing the `680..880u` gate turn-in dead zone), and triggered on-boresight ordnance release immediately upon entering `maxWepRange + targetRad * 0.90f` (up to `950u` for long-range torpedoes).
  - **Standoff Gunships / Corvettes (`isStandoffGunshipOrCorvette`) & Inner Dive Floor (`minInnerDiveFloor`):** Excluded standoff gunship/corvette wings (wings tagged `"attack_at_an_angle"` or with `"Gunship"`, `"Corvette"`, `"Artillery"`, or `"Platform"` role descriptions, such as UAF Auroran gunships/corvettes) from the 60 Hz dive-bomber nose/velocity lock, and added a hard inner dive floor (`targetRad + 45u`) that releases all 60 Hz velocity/facing overrides and asserts `BACK_OFF` so no strike craft or corvette ever flies onto the center of an enemy ship.
  - **Coordinated Stage 0/1 Range Gate & Forward Slot Projection:** Scoped `Stage 0` carrier orbit and `Stage 1` marshalling to squadrons within `950u` of their carrier or marshal point (preventing mid-flight recall loops when a second carrier division joins a strike), and replaced backward wingman slot-chasing with forward slot offsets on the attack target.
- **Independent Contact Classification & OTC / Carrier Target Prioritization:**
  - Fixed `DivisionAICombatPlugin.populateSpatialContactClusters` hardcoding all unassigned opposing ship clusters (`"Independent Contact X"`) to `CRUISER_DIVISION` and shifting contact numbers when ships entered/left Fog of War; contact clusters now receive accurate hull-based archetypes (`FRIGATE_DIVISION`, `DESTROYER_DIVISION`, `CRUISER_DIVISION`, `BATTLESHIP_DIVISION`) and reserve pooled slots by living flagship ID.
  - Excluded Carrier divisions (`isCarrierDivision`) from surface-line `nonMainCommittedFp` overkill in `OtcAI.pickPrimaryEnemyTargetDivision` and penalized lone 1-ship `"Independent Contact"` stragglers when organized enemy divisions are visible so neither the Fleet Commander (OTC) nor Carrier Divisions abandon enemy Cruiser/Capital divisions to chase lone stragglers.
  - Restored `DIRECT_ASSAULT` + `UNIFIED` as the default Voidstrike geometry/split doctrine for newly created divisions and standard faction doctrines (`PermanentDivisionManager`, `DivisionShowcaseMissions`).
- **Frigate Division Movement, Objective Capture Wingman Braking & Mutual `WORK_FLANK` Anti-Orbiting:**
  - Fixed `DivisionCommanderAI.selectDivisionFormation` locking 100% of `FRIGATE_DIVISION`s into `PROTECTIVE_CIRCLE` whenever any enemy carrier existed on the map; Frigate Divisions only adopt `PROTECTIVE_CIRCLE` when actively screening (`SCREEN_DIVISION`) or under an active incoming Voidstrike within `1,650u`.
  - Fixed wingman braking on `TAKE_AND_HOLD` objective capture orders so wingmen decelerate and hold their formation slots once within `slotTol` (`85u`) inside the capture ring.
  - Added mutual `WORK_FLANK` detection so opposing divisions both attempting to flank each other at `500..650u` standoff collapse their standoff distance (`0.42x`) and engage decisively instead of mutually orbiting.

---

## [v1.1.1d] — 2026-11-10

### Fixed
- **Pursuit Battle (`FleetGoal.ESCAPE`) Deployment Un-Interleaving & Zone-Aware Marshaling:**
  - Fixed a bug in pursuit battles where vanilla Starsector's `DeploymentSpec` hull-size sorting (`Cruisers -> Destroyers -> Frigates`) interleaved mixed divisions across one another around the Center spawn point.
  - `OtcAI.hijackNewlyDeployedWaveIntoFormation` now always runs `marshalPursuitWaveByZones` on pursuit waves (`isPursuitBattle`), un-interleaving divisions within each zone (`CENTER`, `LEFT`, `RIGHT`) into contiguous side-by-side division formations anchored at vanilla's exact pre-advanced pursuit spawn coordinates (`y ≈ -6268.2` for `CENTER`, `x ≈ ∓7270` for flanks) while preserving travel-drive velocity and heading.
- **Campaign Pursuit Mission Classification & Northbound Interception C2:**
  - Fixed `DivisionAutoFormer.detectMissionContext` checking `ctx.fightToTheLast` before `FleetGoal.ESCAPE`, which misclassified campaign pursuit battles (`BattleCreationPluginImpl` sets `ctx.setFightToTheLast(true)`) as `FIGHT_TO_THE_LAST` instead of `INTERCEPTION` / `REARGUARD_ACTION`.
  - Suppressed rear escape objective claiming (`y = -6500`) and `DivisionMissionType.SCOUTING` in pursuit battles so pursuing divisions stay in `BattlePhase.APPROACH` advancing North (`+Y`) in their lanes when fleeing enemies are in Fog of War.
- **Deployment Window `[L]` / `[C]` / `[R]` Pursuit Row Toggle Buttons (Windows / macOS / Linux):**
  - Updated `ObfuscatedBytecodeBridge.resolveMethodNameByDescriptor` to prefer `ACC_PUBLIC` methods so `iconSetDeployStateHandle` always binds the public `setDeployState(int)` method across Windows, macOS, and Linux.
  - Fixed `DivisionDeploymentDialogOrganizer.canMemberDeployLeftRight` (matching vanilla `oO0O`: only frigates can deploy on flanks unless `ForceConcentration` / `can_deploy_left_right` is active) and `setEntryDeployState` (`preDeselectState = canMemberDeployLeftRight ? 3 : 1`) so deselecting ships never increments non-frigates to state `4` (`"DEPLOY RIGHT"` stuck on icon).

---

## [v1.0.4b] — 2026-11-04

### Fixed
- **Stuck Division Circles at Fleet Instantiation (`Grand Wedge`) When Piloting Personally (`Tab` Warroom Map):**
  - Fixed a bug where deploying while personally captaining a ship caused the Warroom (`Tab`) division circles to remain frozen at their initial `t = 0.0s` Grand Wedge instantiation locations for the rest of the battle.
  - **Root cause:** At `t = 0.0s` during initial deployment, `DivisionTacticalMapOverlay.render` cached `cachedRenderedPolys` while `paused = true` (`cachedPolyPaused = true`, `cachedPolyNow = 0.0f`). When piloting a ship in the cockpit, `!ui.isShowingCommandUI()` is `true` while combat time `now` advances, and pressing `Tab` to open the Warroom pauses the combat engine (`paused = true`). Because `reuseGeometry = sameContext && (paused || Math.abs(now - cachedPolyNow) < 0.15f)` short-circuited on `paused == true` without checking `Math.abs(now - cachedPolyNow)` or ship position changes, the `t = 0.0s` cached geometry was reused whenever the Warroom was opened.
  - **Fix:** `reuseGeometry` now requires `Math.abs(now - cachedPolyNow) < 1e-4f` when `paused` is `true` (and `< 0.35f` when unpaused), verifies a live `computeBattleGroupsGeometrySignature` hash (including quantized ship world positions while paused), and invalidates the geometry cache whenever the Warroom is closed or a new wave is formed/repositioned.

### Performance
- **Warroom (`Tab`) & Deployment Screen Lag Elimination:**
  - Stopped rebuilding `buildOverlappingPolygonStripesCache` (O(N²) Sutherland-Hodgman clipping + diagonal slab slicing) on every intermediate 60 FPS frame during unpaused Warroom live translation; overlap stripes are now built on geometry refreshes and transformed in-place during pan/zoom.
  - Cached `PermanentDivisionManager.getFleetDoctrine()`, `PermanentDivisionManager.ensureInitializedForPlayerFleet()`, and `DivisionNomenclature.getPlayerNamingConfig()` by persistent-map reference and fleet signature so Warroom and Deployment UI frames no longer re-deserialize maps, re-scan all fleet weapon slots to sort divisions, and re-serialize back to `PersistentData` on every call.
  - Removed per-frame `hasAnyUninitializedDivisionTimeSpace` calls in `TsfcWarroomRenderer.renderTimeSpaceAndConvergenceScreenSpace` when `staleTime` is `false`.
  - Gated `DivisionAICombatPlugin.advance` convergence command state sync by ship count outside the `0.50s` C2 tick so it no longer clones reserve lists (`getReservesCopy()`) every paused frame when the OTC ship is in reserves, and eliminated duplicate `getDeployedCopyDFM()` list clones in `flushPendingEngineAdds`.
  - Moved `enlargeDeploymentDialogIfNeeded` and `hideVanillaDeployedSectionLabels` after the member signature check in `DivisionDeploymentDialogOrganizer.advance`, and cached layout keys in `FleetCommandPanel` so font-width binary searches (`wrapOtcTextIntoTwoLines` / `fitSingleLineToWidth`) only run when displayed text changes.

---

## [v1.0.4] — 2026-11-03

### Fixed
- **Overlapping Division Polygon Camera-Pan Distortion Fix (`Tab` Warroom Map):**
  - Fixed a bug where friendly and enemy division polygons overlapping one another would distort ("spazz out") when panning or zooming the Warroom camera — especially while paused.
  - **Root cause:** When two opposing divisions overlapped, `buildOverlappingPolygonStripesCache` computed `a.clipHullScreen = computeConvexHullCCW(a.polyScreen)` and clipped `CachedOverlapStripeBand` vertices via `clipConvexPolygon` and `clipPolygonToDiagonalSlab`. Because those helpers reused existing `Vector2f` object references from `polyScreen` rather than allocating independent copies, `transformCachedGeometryInPlace` mutated shared `Vector2f` vertices 2–4 times per camera pan frame (accumulating indefinitely while paused).
  - **Fix:** `computeConvexHullCCW`, `clipConvexPolygon`, `clipPolygonHalfPlaneDiag`, and `CachedOverlapStripeBand` now allocate independent `Vector2f` vertex instances with zero cross-list aliasing, and unpaused intermediate frames refresh overlap stripes after live ship-motion translation.

---

## [v1.0.3] — 2026-11-03

### Fixed
- **Critical Player Targeting (`R` Key) & Manual Helm Hijack Fix:**
  - Fixed a bug where assigning the player's own piloted flagship to a Division caused `DivisionCommanderAI` to overwrite the player's `R`-key target lock (`ship.setShipTarget`) every `0.20s` during manual flight.
  - **Root cause:** Vanilla Starsector's `CombatEngine.isUIAutopilotOn()` returns `!combatUI.isAutopilotOn()` (returning `true` when Autopilot is OFF and `false` when Autopilot is ON). Relying on `!engine.isUIAutopilotOn()` caused `DivisionCommanderAI.executeDivisionIntent` to treat manually piloted player flagships as if Autopilot were enabled.
  - **Fix:** Added `OtcAI.isPlayerManuallyPiloting(engine, ship)` which checks `ship == engine.getPlayerShip() && ship.getShipAI() == null` (matching vanilla `CombatEngine`'s internal manual-control check), and guarded `DivisionCommanderAI.directShipAndFightersOntoTarget` so `ship.setShipTarget(...)` is **never** called on `engine.getPlayerShip()` (even when Autopilot is enabled, preserving manual `R`-key target selection for player-fired missile racks and HUD target inspection).
- **Arma Armatura (`WingCom`) & Player-Piloted Strikecraft Compatibility:**
  - Updated `VoidstrikeCoordinator.dressShipStrikeCraftInFormation` to automatically skip player-piloted strikecraft (`fighter == engine.getPlayerShip()` or `fighter.getShipAI() == null`) and officer-commanded WingCom strikecraft (`fighter.getCaptain() != null && !fighter.getCaptain().isDefault()`), preventing Stage 1 Voidstrike marshalling from tethering WingCom wings.

---

## [v1.0.2] — 2026-11-03

### Performance (Java Flight Recorder Profiling)
- **Command Window (`Tab` Overview) Water-Droplet Polygon Pipeline (2.5x faster avg / 7.7x lower peak spikes):**
  - Precomputed intra-droplet hourglass bridge parameters, meniscus cones, and connected 3-ship triangles with padded AABB bounds (`PrecomputedSdfPrimitives`) + per-row active primitive filtering in `DivisionTacticalMapOverlay`.
  - Replaced boxed `HashMap<Long, ...>` / `HashSet<Long>` edge graphs in `traceMetaballContoursMarchingSquares` with flat primitive arrays.
  - Added 60+ FPS live ship-centroid polygon vertex translation (`translateCachedPolygonsByLiveShipMotion`) across a `0.15s` unpaused Marching Squares rebuild cadence (`~0.38 ms/frame` amortized at 60 FPS).
  - Added AABB fast-reject and ping-pong list reuse to `clipConvexPolygon`, and halved per-frame `mapGetIconHandle` calls in `renderShipSpritesOnTopLayer`.
- **TSFC (`Time`, `Space`, `Firepower`, `Convergence`) Evaluator (8.5x–9.4x faster):**
  - Hoisted sector-invariant Fog-of-War visibility, visible centroid, ship FP strength, friendly peer, and enemy fighter wing lookups out of the 24-sector inner loops in `computeDirectionalTimeEnvelope` and `computeDirectionalSpaceEnvelope`.
  - Made `DivisionState.isCombatEffective()` and `isAbleCombatEffective()` allocation-free and hoisted `engine.getFogOfWar` out of ship loops in `OtcAI`.

### Fixed
- **Mid-Save Mod Removal Compatibility (`CannotResolveClassException` Fix):**
  - `FactionFleetDoctrines` now stores cached NPC fleet division lists (`$divisionai_npc_divisions_v1`) in `MemoryAPI` as plain JDK `ArrayList<HashMap<String, Object>>` maps instead of `PermanentDivisionSpec` instances.
  - `DivisionNomenclature` now stores `divisionai_player_naming_v1` and `divisionai_player_faction_naming_v1` in `SectorAPI.getPersistentData()` as plain `LinkedHashMap<String, Object>` maps instead of `PlayerNamingConfig` instances.
  - Added XStream `readResolve()` migration hooks on `PermanentDivisionSpec` and `PlayerNamingConfig` plus `beforeGameSave()` / `onGameLoad()` sanitizers so older saves (`v0.6.x`–`v1.0.1`) automatically convert legacy serialized instances into plain JDK maps on load.

### Documentation
- Rewrote `README.md` with a **Part 1 — Human-Friendly Player Guide (Step-by-Step)** and a **Part 2 — AI Agent & Developer Reference**.

---

## [v1.0.1] — 2026-11-03

### Architecture & Refactoring
- Extracted `JsonReflectBridge.java`, `DivisionUiWidgets.java`, `OtcSelectionModalDialog.java`, `FleetCommandPanel.java`, and `DivisionConfigureSubscreen.java`.
- Externalized faction attributes (`mod/data/config/division_faction_library.json`) and faction fleet doctrines (`mod/data/config/division_faction_doctrines.json`).
- Decomposed monolithic methods in `DivisionCommanderAI.java`, `BattlefieldFirepowerEvaluator.java`, and `OtcAI.java`.

---

## [v1.0.0] — 2026-11-02

### Added
- Initial `v1.0.0` release of **Divisions: Command and Control**:
  - Two-tier Combat C2 AI (`OtcAI`, `OtcBattlePlanner`, `DivisionCommanderAI`, `VoidstrikeCoordinator`).
  - Campaign **Fleet Organization** (`DivisionEditorDialog`, `DivisionConfigureSubscreen`) & **Fleet Doctrine** (`FleetDoctrineDialog`).
  - Pre-Battle **Deployment Screen** division rows & **Fleet Command Panel** (`DivisionDeploymentDialogOrganizer`).
  - Tactical Map (`Tab`) **Warroom** fluid water-droplet division boundaries & **Time / Space / Firepower / Convergence** overlays (`DivisionTacticalMapOverlay`, `TsfcWarroomRenderer`, `BattlefieldFirepowerEvaluator`).
  - Dynamic 5-state Battle Music Controller (`DynamicBattleMusicController`).
