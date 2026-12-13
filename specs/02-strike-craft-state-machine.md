# Spec 02 — Carrier & Strike-Craft Posture State Machine

## 1. Posture & Range Tether Matrix
**Invariant (`SC-INV-01`)**: Vanilla Starsector's `FighterWing.getRange()` (`M.class`) and `EscortTargetManeuverV3` tether fighters to their parent carrier whenever `engageTarget == null` or distance exceeds `wing.getRange()`. Therefore, every untethered mission MUST simultaneously maintain:
1. `carrier.isPullBackFighters() == false` (`Engage`),
2. `VOIDSTRIKE_MAX_RANGE_STAT_ID >= max(16000, mapWidth + mapHeight + 4000)`, and
3. 60 Hz Wing-Leader `MOVEMENT_DEST` + opposite-turn `blockCommandForOneFrame` (while leaving non-leader wingmen on native `maneuvers.N` leader flocking: `rehearsalWingmanSteerViolations == 0`).

| Active Strike-Craft Doctrine | Enemy Visible? | Outbound Wings Downrange? | `pullBackFighters` | Bombers Committed? | Fighter / Recon Wings | `VOIDSTRIKE_MAX_RANGE_STAT_ID` |
|---|---|---|---|---|---|---|
| `0u` / `DTA` Tethered LPC | Any | N/A | **`true`** (Zero-Flux Boost) | Hold on carrier | Hold on carrier | Unmodified |
| `SUPPORT` (`>0u` range) | Threatened ally in range | N/A | `false` (`engage = ally`) | N/A | Escort ally; else **`true`** | Unmodified |
| `COMBAT_SPACE_PATROL` | Self-CAP, no bogey | No | **`true`** (Zero-Flux Boost) | Hold / Reserve | Scramble on bogey; umbrella over allied div | Unmodified (CAP radius) |
| `CYCLIC_STRIKES` | No (FoW) | **No** (`t=0` cold) | **`true`** (Zero-Flux Boost) | Hold on carrier | Hold on carrier | Unmodified |
| `CYCLIC_STRIKES` / `FIGHTER_SWEEP` | No (FoW) | **Yes** (`Opening -> Main` handoff) | **`false`** (Continuity!) | Keep if already downrange | Continue deep FoW sweep untethered | **Full Map Span** |
| `ARMED_RECONNAISSANCE` | No (FoW) | Any | **`false`** | Hold deckload on carrier | Untethered deep FoW sweep (`fowSearchReachedEntry` latch) | **Full Map Span** |
| `SEARCH_AND_DESTROY` / `DECKLOAD_STRIKE` / `ALPHA_STRIKE` | No (FoW) | Any | **`false`** | **Commit full package** | Screen ~260u ahead of outbound bombers | **Full Map Span** |
| Offensive Strike (`DECKLOAD`, `ALPHA`, `CYCLIC`, `S&D`) | **Yes** (Spotted) | Any | **`false`** | Commit Voidstrike pass | Escort / Split-Axis Voidstrike pass | **Full Map Span** |

## 2. Fog-of-War Honesty (`SC-INV-02`)
- `findLocalEnemyAcquiredByAirGroup` and all enemy-scanning helpers inside `VoidstrikeCoordinator` (including AA evasion skirting, exposed-flank selection, survivable target re-selection, bastion density collapse, hostile fighter counting, and wing target resolution) MUST filter enemy entities strictly through `OtcAI.isShipVisibleToSide(engine, observerSide, enemyShip)` via a shared per-frame cached `collectVisibleEnemyCombatShipsForSide` helper whenever `engine != null`, so air groups never acquire, evade, or flank around hidden hulls in Fog of War. Downrange commitment of one wing MUST NOT bypass FoW visibility checks on other unspotted ships in the target division.

## 3. Multi-Carrier Wave Cohesion (`SC-INV-03`)
- Squadrons from allied/sibling carrier divisions committed against the same target division (or within `3200u * rScale`) MUST merge into the active `Voidstrike` wave rather than spawning orphan 2–3 squadron sub-waves.

## 4. Dynamic Main-Body-Anchored Carrier `VAN` / `CENTER` / `REAR` Stationing (`SC-INV-04`)
- Pure carrier divisions (`CARRIER_STANDOFF` / `isCarrierArchetype()` excluding brawling `BATTLECARRIER`s on `CLOSE_ACTION`) MUST anchor their hull stations (`VAN`, `CENTER`, `REAR`) dynamically to the **Main Body Frame** (`OtcAI.computeMainBodyCarrierStation` — built from active non-carrier, non-service, non-reserve surface combat divisions so carriers never drag their own anchor rearward):
  - **`VAN`**: Forward echelon riding abreast / just behind the leading shoulder of the Main Body (`+0.25x mainBodyHalfDepth`), bounded outside enemy surface-gun safety floor (`minSafeStandoff`).
  - **`CENTER`**: Core pocket tucked inside / immediately behind the Main Body centroid (`-0.35x divisionInterval`) under friendly line PD cover.
  - **`REAR`**: Screened close-rear echelon (`rearEdge - 0.85x divisionInterval`) that translates and maneuvers cohesively with the advancing Main Body (never marooned at static map-rear `reserveStation`).
- Unless an explicit player Carrier Standoff Range (`hasExplicitCustomCarrierStandoff`) is set, carrier hull distance to its enemy target division MUST be clamped within the carrier division's **effective striking envelope** (`<= max(minSafeStandoff, 0.80x opWeightedMaxLpcRange)`), ensuring carriers never hold back out of striking range of the enemy.

## 5. Carrier Standoff Range — `"Match Fighter Range"` (`80%` OP-Weighted LPC Max Range) & Player Overrides (`SC-INV-05`)
- Whenever `CARRIER_STANDOFF` is selected in either Opening Mission or Main Mission (in per-division `DivisionConfigureSubscreen` or per-`DoctrineDivisionType` defaults in `FleetDoctrineDialog`), the UI MUST expose a dedicated **Carrier Standoff Range** selector independent of surface gun `Standoff Range`.
- Default mode across all carrier division archetypes and all factions in `division_faction_doctrines.json` is **`"Match Fighter Range"`** (`carrierStandoffMatchFighterRange = true`), computed as **`0.80 ×` the Ordnance-Point-weighted average maximum engagement range** (`FighterWingSpecAPI.getRange()`, weighted by `FighterWingSpecAPI.getOpCost`) of the division's fitted offensive LPCs:
  - `0`-range escort/PD support wings (`xyphos_wing`, `sarissa_wing`, `mining_drone_wing`, `terminator_wing`) are excluded from the average whenever offensive `> 0`-range wings are present; if *all* fitted wings have `0` range (or `defensive_targeting_array` is installed), standoff falls back to matched gun standoff.
  - Map-wide `100,000` su exotic wings (Omega/Threat/Shrouded) cap per-wing range contribution at `6,500u × fighterRangeScale` (`0.80 × 6,500 = 5,200u` vanilla) so `"Match Fighter Range"` never stations carriers off-map.
- Players may override `"Match Fighter Range"` per division archetype in Fleet Doctrine or per individual division in Configure Division (`Inherit`, `Match Fighter Range`, or manual range presets / `±200u` steps).

## 6. Discrete Roster-Locked Voidstrike Sorties (`SC-INV-06`)
- A **Voidstrike** (`VoidstrikeRecord`) is a discrete, roster-locked offensive strike sortie of **$\ge 2$ strike squadrons** launched with a shared objective, departure window, and culmination lifecycle — never an open-ended collector of every airborne fighter targeting an enemy division.
- **Recruitment Window & Push-Time Manifest Lock (`recruitmentClosed`)**:
  - Squadrons may join or merge into a forming Voidstrike **only** during Stage 0 / Stage 1 marshalling (or within a bounded `2.75s` launch-commit window at departure when Stage 1 marshalling is bypassed, and within `1,350u × rScale` of the departing wave).
  - Upon pushing downrange (`Stage 1 -> Stage 2` commit, `reachedTarget == true`, or expiration of the `2.75s` departure commit window), **`recruitmentClosed` latches `true` and `committedWingKeys` is frozen**.
  - Replacement craft spawning into an *already-committed* wing remain with their wing (without resetting wave timers) unless that bomber wing has already expended its wave ordnance (`expendedBomberWingKeys`).
  - Rearmed bomber wings (`expendedBomberWingKeys` that have refitted near their carrier) and fresh squadrons/divisions launching *after* `Voidstrike N` has closed recruitment **never** join `Voidstrike N`; they stage for or form **`Voidstrike N+1`**.
  - **Strict $\ge 2$-Squadron Instantiation Floor**: Single-squadron trickles (`clusterWingKeys.size() < 2`) never claim a `Voidstrike` wave number (though an *already-active* wave that suffers combat attrition down to `1` surviving squadron retains its wave identity until culmination).
  - **Post-Kill Wave Continuity & `"objective destroyed"` Culmination**: An airborne roster-locked wave (`clusterLockedOwner`) **never** clones itself into `Voidstrike N+1` when its assigned target changes or is destroyed mid-sortie. If its assigned target division/ship is eliminated while a surviving enemy objective lies within exploitation range (`<= 2,600u × scale`), `Voidstrike N` continues seamlessly onto the adjacent target under the **same `Voidstrike N`** designation; if the next target lies beyond exploitation range after `reachedTarget` or no further targets exist, `Voidstrike N` culminates cleanly as **`"objective destroyed"`** (never `"lost local advantage"`).

## 7. Two-Tier Newtonian Formation Flight & Wingman Flocking Purity (`SC-INV-07`)
- **Intra-Squadron (Craft within a Wing)**: Governed **100% by Starsector's native wing-leader flocking (`M.getLeaderFlockingAI()`)**. Non-leader wingmen (`cIdx > 0`) MUST NEVER receive `AIFlags.MOVEMENT_DEST`, `AIFlags.CAMP_LOCATION`, or direct helm overrides (`TURN_LEFT/RIGHT`, `STRAFE_LEFT/RIGHT`, `ACCELERATE`, `DECELERATE`).
- **Inter-Squadron (Squadrons within the Voidstrike — Width $\times$ Depth & Attack Geometry)**:
  - **Width** spreads squadron columns laterally (`colIdx`) to compress Time-on-Target across enemy PD slew arcs; **Depth** staggers echelon ranks (`rankIdx`, biasing fighter/suppression screens ahead of heavy torpedo/bomb squadrons) so shields and flak cooldowns are stripped ahead of heavy ordnance; **Attack Geometry** (`DIRECT`, `ANVIL`, `PINCER`) & **Split Mode** open multi-bearing shield dilemmas.
  - During outbound transit and flanking doglegs (outside terminal release range), **only the Wing Leader (`isWingLeader`)** receives a **moving fly-through lead carrot** projected **`>= 750u` ahead** of the leader along its approach corridor or flank gate — **never** a static park point in front of an enemy hull (which triggers `FighterAI` arrival braking).

## 8. 100% Full-Burner Engagement Speed & Zero Mid-Void Braking (`SC-INV-08`)
- Speed matching / assembly waiting occurs **solely** during Stage 0/1 rear marshalling near the launching carriers (via smooth banking marshal circuits, never hard `DECELERATE` clamps).
- Once a Voidstrike pushes into Stage 2 (outbound transit, flank dogleg, approach, and inside firing range), strike squadrons engage at **100% maximum speed** at all times:
  - Mid-void ToT throttling (`paceForToT` / slowing front squadrons for rear stragglers) is strictly forbidden.
  - Zero `ShipCommand.DECELERATE` and zero `blockCommandForOneFrame(ShipCommand.ACCELERATE)` commands may ever be issued to outbound or attacking strike craft.
  - Upon entering terminal engagement range (`dEnemy <= max(1050u, maxWepRange + 280u)`), transit `MOVEMENT_DEST` on the wing leader is cleared so `FighterAI` flies a native 100%-speed Newtonian attack pass against its assigned `ShipTarget`.

## 9. Pure Newtonian Terminal Gunnery & Trigger Discipline (`SC-INV-09`)
- `applyTerminalStrikeCraftGunnery` MUST NEVER stamp `AIFlags.MOVEMENT_DEST` onto `sector.worldAimPoint` or short forward points, and MUST NEVER lock lateral `STRAFE` thrusters inside deadbands (`blockCommandForOneFrame(STRAFE_LEFT/RIGHT)`).
- While inbound outside inner break-off range, wing leaders maintain full `ShipCommand.ACCELERATE` (`blockCommandForOneFrame(DECELERATE)`). `STRONG` AoA nose/drift trim applies strictly to craft carrying **unguided strike ordnance** (`hasUnguidedOrdnance`), gating off-boresight torpedo/rocket release (`> 9.5°` outside `380u`) and friendly-fire lanes while firing immediately on-boresight at `100%` speed.

## 10. TSFC `PD` & `HYBRID` Flak Rose Skirting and Target Selection (`SC-INV-10`)
- **Dynamic Rose-Driven Anti-AA Keep-Out (`VoidstrikeCoordinator.computeAntiAaEvasionWaypoint`)**:
  - Non-target enemy warship avoidance MUST query `BattlefieldFirepowerEvaluator.getShipRose(eShip)` when initialized: expand `keepOutRadius` dynamically from the `580u + collisionRadius` geometric floor up to `clamp(max(rosePdOrHybridReach * 0.90f, 580u + collR), 580u + collR, 1180u * wScale)` scaled by live readiness (`0.45 + 0.55 * liveReadinessMult`), so outbound and egressing wing leaders skirt outside long-range ITU Flak / Paladin / Devastator envelopes while cutting cleanly past overloaded or PD-light hulls (preserving `SC-INV-07` wingman flocking purity and `SC-INV-08` 100% speed).
- **Flak-Aware Carrier Target Tie-Breaking (`DivisionCommanderAI.selectStickyStrikeCraftTargetDivision`)**:
  - Carrier strike target scoring reads target `incomingPdThreat` / `incomingHybridThreat` and member `ShipFirepowerRose` `PD`/`HYBRID` peaks as a bounded tie-breaker among targets of the same `VoidstrikeTargetingBias` tier (`CRUISERS_AND_CAPITALS` / `CAPITALS_FIRST`) and `Focus on Carriers` priority, preferring PD-degraded or high-flux targets over unbroken flak bastions without overriding doctrinal target-class bias.

