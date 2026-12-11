# Spec 05 — Division Script Tuning (DST): Harness-Optimized Values for Existing Division Rules

**Status: DRAFT (2026-12-10), not implemented.** Goal: better values for the division AI's **existing** rules, found by testing candidate values in the Battle Testing Harness. What ships is the scripted division AI with changed constants. No model ships and no new rules are added. A neural network may be trained in the harness only (Part B, `DST-INV-07`), as a guide to where values should move. It is never compiled into `DivisionAI.jar` and never loaded by the game.

**Scope**: the values `DivisionCommanderAI` uses to choose intents, plus the division-layer gates it calls. OTC values (`OtcAI`, `OtcBattlePlanner`), `ShipCaptainAI` values, and carrier and strike-craft values (spec 02) are out of scope. Where a division value is also read by another layer, the table says so, and that layer's behavior becomes part of the group's gate.

Values marked *(initial)* are starting choices for the procedure itself. The first tuning run confirms or replaces them, and this spec is updated first.

## 1. Tunable Value Table: `DivisionTuning` (`DST-INV-01`)
- **One home for every tunable value**: a new class `src/divisionai/DivisionTuning.java` holds each value as a named `public static float`, or a `float[]` for context-split values. Each starts at today's literal, and code reads `DivisionTuning.X` in place of the literal.
- **Extraction is a pure refactor** and must pass before any tuning: defaults equal the current literals, `bash test.sh` stays green, and `--mirror-sanity` trajectories are identical to the pre-refactor jar.
- **Context-split values** are indexed by:
  - `OtcAuthority.ordinal()` (`float[4]`), or
  - the `CommanderProfile` personality cases (`float[5]`: Timid, Cautious, Steady, Aggressive, Reckless). Any other personality id uses Steady, as `CommanderProfile` does today.
- **Harness-only writes**: `DivisionTuning.set(String id, float v)` and `setAt(String id, int index, float v)` are implemented as a `switch` over ids (no `java.lang.reflect`). No other class in `src/divisionai` calls them.
- **Identification**: `DivisionTuning.TUNING_ID` (e.g. `"baseline-2026-12"`) names the shipped value set. `BATTLE SUMMARY` appends `tuning=<TUNING_ID>`, so a real-battle log shows which values were active.
- **Cross-spec values**: when a tuned value is quoted by another spec (`C2-INV-01` flank gates, `C2-INV-04` release, `C2-INV-25` vent dwell, `C2-INV-16` pursuit bands), that spec is updated in the same change. Tests that check a tuned value read it from `DivisionTuning`, not from a copied literal.

## 2. Tuning Groups (`DST-INV-02`)
Tune **one group at a time** (at most 16 values per run), in the order below. Each group's exact id list is fixed during the §1 extraction and recorded here before its run.

| Group | Where | Values (current) | Split by |
|---|---|---|---|
| **G1a** Haul-out entry — **extracted** | `isUnderHighFluxPressure` | `haulEntryFluxFloor` `0.64`, `haulEntryFluxFloorSkirmish` `0.54` (floors under `rotationFluxThreshold`); `memberHighFlux` `0.66`; `memberLowHull` `0.58` with `memberLowHullFlux` `0.40`; `crossfireCordonEntry` `0.36`; `multiShipExtractionFlux` `0.48`, `multiShipExtractionForceRatio` `0.85`, `multiShipExtractionHighFlux` `0.56` (9 values) | — |
| **G1b** Haul-out hold & release — **extracted** | Step 2 of `trySelectWithdrawalOrVentIntent` | `haulHoldRotationMult` `0.52`; crossfire hold `haulHoldCordonAvgFlux` `0.22`, `haulHoldCordonMaxFlux` `0.48`, `haulHoldCordonIndex` `0.34`; deep-cordon hold `haulHoldDeepCordonIndex` `0.40`, `haulHoldDeepCordonAvgFlux` `0.30`; vent dwell (`C2-INV-25`) `ventDwellSeconds` `3.2`, `ventDwellMaxForceRatio` `1.30`, `ventDwellMinFlux` `0.34`; winning release (`C2-INV-04`) `releaseAvgFlux` `0.42`, `releaseMaxMemberFlux` `0.56`, `releaseForceRatio` `1.35`; `frontRankReengageCordon` `0.30`, `frontRankReengageFlux` `0.48`; low-flux guard `lowFluxGuardAvgFlux` `0.28`, `lowFluxGuardMaxFlux` `0.52` (16 values) | Authority: `haulHoldRotationMult`, `releaseAvgFlux`, `releaseMaxMemberFlux`, `releaseForceRatio` (stored as `float[4]`, all entries equal until a split is earned) |
| **G3** Accepting OTC orders | `acceptsStrikeRequest`; `applyOtcOrder` (`REINFORCE`, `GENERAL_CHASE`); `canAcceptOtcFlankOrder` | Strike (`0.60` flux; `20` local enemy strength or `0.90` force ratio); reinforce (`0.58` flux; detach cap `0.30` x live TSF power, min `15`; or `1.0` force ratio); chase declined at `0.50` flux; flank (`0.53` / `0.63` flux, `0.38` / `0.53` corridor danger, `12s` since break-off) | Authority: flank gate only |
| **G2** Breakout & post-strike retirement | Steps 0–1 of `trySelectWithdrawalOrVentIntent` | Encircled overmatch (`0.56` force ratio, `0.28` cordon, `0.36` flux, `0.72` effective HP); spawn-gate trap (`0.76` force ratio, `0.28` flux, `0.30` cordon); gauntlet continuation (`11s` cap, `4s` minimum, `0.92` / `0.78` force ratio); post-strike space (light hulls `0.42` flux or `0.85` force ratio; `0.52` flux outside relief; `0.62` flux; `0.36` cordon with `0.44` flux); trade-space ceiling (`0.72` flux) | — |
| **G4** Authority station-keeping pull | `applyFleetLateralStationKeeping` | Approach / contact weights: Positive Control `0.86` / `0.54`, Direction `0.70` / `0.32`, Negation `0.32` / `0.0`, Fire Distribution Only `0.75` / `0.0`; division authority `0.82 + 0.34 x strictness`, clamped `0.45..1.30` | Authority (already) |
| **G5** Commander personality profiles | `CommanderProfile` | Per personality: `aggressionBias`, `stationKeepingStrictness`, `rotationFluxThreshold`, `commitForceRatio`, `decisionCadenceSeconds`, `intentCommitSeconds` (30 values). One personality per run, Steady first. | Personality (already) |
| **G6** Pursuit permission bands | `BattlefieldFirepowerEvaluator.isPursuitIntoEnemySpacePermissible` | Per band, `minForceRatio` / `maxPermittedCordon` / `maxPocketDepth`. Cautious `1.50` / `0.28` / `180`. Steady standoff `1.38` / `0.34` / `240`, close `1.24` / `0.38` / `340`. Aggressive standoff `1.14` / `0.44`, close `1.02` / `0.50`, depth `480`. Reckless standoff `0.86`, close `0.72`, cordon `0.62`, depth `820`. | Personality band (already) |

- **G1 extraction (2026-12-10)**: G1 was split into G1a and G1b to respect the 16-values-per-run cap. G1a adds the two entry floors (`0.64`, Skirmish `0.54`) that the first draft of this table missed: they are the main haul-out entry threshold (`effFluxThreshold`). Ids equal the `DivisionTuning` field names; `TUNING_ID = "baseline-2026-12"`. Parity: `bash test.sh` passed and the 6 `--mirror-sanity` bouts matched the pre-refactor jar exactly (outcome, sim seconds and damage per bout).
- **G3** values are shared contract predicates (SDD rule 2). The OTC reads the same gates when issuing orders, so tuning them changes issuing and accepting together, and `C2-INV-01` (`vetoes=0`) still holds by construction. The strike, reinforce and chase gates apply only when the order is not binding (`!auth.isBinding()`, i.e. Command by Negation). The flank gate applies under every authority that issues flank orders.
- **G5** `aggressionBias` is also read by `resolveEffectivePursuitAggression`, which `ShipCaptainAI` uses for its survival break-off. Captain behavior is therefore part of G5's gate (`DST-INV-06`), and the band constraint in `DST-INV-03` applies.
- **G6** leaves out `minHorizonMult`: `C2-INV-16` ties it to the captain's survival horizon in `ShipCaptainAI`, which is out of scope.

## 3. Doctrine & Character Constraints (`DST-INV-03`)
Tuning may make values better. It may never make authorities or personalities indistinguishable, or break doctrine:
- **Authority ordering (G4)**: approach and contact weights keep Positive Control `>=` Direction `>=` Negation. The Negation and Fire Distribution Only contact weights stay `0.0` (`C2-INV-14`: no post-deployment repositioning under Fire Distribution Only; Negation keeps only an out-of-contact pull).
- **Personality ordering (G5, G6)**, from Timid to Reckless:
  - non-decreasing: `aggressionBias`, `rotationFluxThreshold`, `maxPermittedCordon`, `maxPocketDepth`
  - non-increasing: `stationKeepingStrictness`, `commitForceRatio`, `intentCommitSeconds`, `minForceRatio`
- **Pursuit bands**: each personality's `aggressionBias` stays inside its current pursuit band (`<= 0.82`, `<= 1.12`, `<= 1.40`, `> 1.40`), so a Steady commander never starts pursuing like an Aggressive one.
- **Bounds**: every value has a `[min, max]` range recorded in the group table: `±40%` of the current value *(initial)*, clipped to its physical range (flux and hull levels within `0.05..0.95`, times `>= 0.5s`, distances `>= 0`).
- **Haul-out floors stay at or below Steady (G1a)**: `haulEntryFluxFloor <= 0.65` and `haulEntryFluxFloorSkirmish <= 0.55` (Steady's `rotationFluxThreshold`, and that minus the `0.10` Skirmish offset). The floor applies to every personality (`effFluxThreshold = max(floor, rotationFluxThreshold - skirmish offset)`), so above Steady it would make Timid, Cautious and Steady haul out at the same flux. Fitness averages over personalities and cannot see that loss, so the cap is a design constraint, decided 2026-12-10. A personality that should haul out later moves its own threshold in G5.
- **Structural ordering (G1)**: pairs of values that only make sense in one order keep it.
  - G1a: `haulEntryFluxFloorSkirmish <= haulEntryFluxFloor` (Skirmish withdraws earlier), `memberLowHullFlux <= memberHighFlux`, `multiShipExtractionFlux <= multiShipExtractionHighFlux`.
  - G1b: `haulHoldCordonAvgFlux <= haulHoldCordonMaxFlux`, `haulHoldCordonIndex <= haulHoldDeepCordonIndex`, `releaseAvgFlux <= releaseMaxMemberFlux`, `lowFluxGuardAvgFlux <= lowFluxGuardMaxFlux`.
- **Constraint handling**: a candidate the optimizer samples is first repaired by projection (clipped to bounds, then sorted into the required ordering), and only then evaluated.
- **Invariants stay invariants**: a candidate that fails any `bash test.sh` property or scenario check is rejected, whatever its score.

## 4. Evaluation & Fitness (`DST-INV-04`)
- **Environment**: the Battle Testing Harness `DistilledBattleArena` (60 Hz, production C2 stack on both sides), compiled against the public `starfarer.api.jar` only.
- **Candidate vs baseline, isolated per side**: each side runs its own C2 runtime through `IsolatedC2ClassLoader`, so the `DivisionTuning` statics are separate per side. Both loaders load the **same** jar, so `verifyDistinctBytecodeLoaded` does not apply here. Before any bout, verify instead that the two runtimes' `DivisionTuning` classes are distinct objects and that their value vectors differ. Without isolation both sides share the statics, and the run silently measures candidate vs candidate.
  - Each candidate gets a **fresh** pair of runtimes, so its score does not depend on which candidates ran before it in the same JVM.
  - A candidate equal to the baseline is accepted only with `--reference`, for the reference run below.
- **Fixed evaluation set per run** (the same battles for every candidate): rosters from the `HUMAN_*` and `CONV_*` brackets x command contexts x 2 side swaps.
  - Command context is sampled per side: `OtcAuthority` (all 4), OTC personality (Timid … Reckless, plus Convergence OTC), division commander personalities, Conduct of Battle components, fleet formation, mission context, and weapon-range scale (`1.0x` and a scaled profile).
  - For a context-split value, the set is stratified so every cell it splits on has `>= 8` bouts *(initial)*.
  - **Implemented so far (2026-12-10)**:
    - **Authority** is pinned per side, re-applied after every doctrine sync and before every OTC evaluation; `DOCTRINE` leaves it to the faction doctrine.
    - **Ship personality** per side sets the captains and, through them, the division commanders.
    - **OTC personality** per side: a person with that personality, or `DEFAULT` for the Steady profile.
    - Convergence comes with the `CONV_*` brackets.
    - Not varied yet: Conduct of Battle components, fleet formation, mission context and weapon-range scale.
  - **Training sets use the division-sized and medium brackets.** Large fleets cost too much wall time per candidate. They are covered by gate 2 of `DST-INV-06` (`--c2-vs-main`, all 6 brackets).
  - **Training and held-out sets never share a roster**: training uses the even-numbered rosters of each bracket, held-out the odd ones.
- **Reference run & paired gain**: the fitness is not zero-sum, because an own retreat keeps its ships while an enemy retreat earns only `0.5` credit (baseline vs baseline averaged `+0.04` on the 6 mirror bouts). So every run first plays baseline vs baseline on its eval set. A candidate's **gain** is its fitness minus the reference's, bout by bout (common random numbers); the standard error comes from those paired differences.
- **Fitness per bout** (candidate side): `(T_enemyLost − T_ownLost) / T_ownInitial`, plus `+0.25` for a win and `−0.25` for a loss *(initial)*.
  - `T` is TSF mass (`computeIntrinsicShipTsfMass`). Own ships that retreat off the map count as preserved; enemy ships that retreat count `0.5` *(initial)*.
  - `T` is computed once per hull before any bout: the jar's own `computeIntrinsicShipTsfMass`, run in a scoring-only isolated loader on undamaged probe ships in a scratch arena. Scoring never touches a battle's runtime state, and every bout values a hull the same way.
  - A `MUTUAL_CLEAR` bout is a draw: exchange term only. The harness summary breaks that tie by DP, which tuning must not use.
  - No DP or FP term.
  - A candidate's fitness is the mean over its bouts.
- **Termination**: annihilation or retreat only. A timed-out bout (`winnerSide = -1`) scores `−0.25` for the candidate. A candidate whose timeout rate exceeds the baseline's is rejected, so tuning never rewards stalling.
- **Thermal rule**: workers are added only below `85°C`, dropped at `88°C`, and paused at `91°C` (set by the user 2026-12-11, replacing a `<= 85°C` ceiling). Each worker JVM is one busy core (`-Xmx768m -XX:+UseSerialGC -XX:ActiveProcessorCount=1`, below-normal priority), so the number of workers running is the thermal knob.
  - Windows does not let a normal process read the Ryzen diode, so the governor (`dst/thermal.py`) reads the CPU temperature from HWiNFO's shared memory or LibreHardwareMonitor's web server, whichever the user runs.
  - With a reading: start at 2 workers; add one while every reading of the last 20 s is below `85°C` (then hold 25 s), up to 8; hold between `85°C` and `88°C`; drop one at `88°C`; at `91°C` (the emergency pause) drop two and pause the bouts running beyond the new count (a paused bout resumes with the same result, since the simulation never reads the clock).
  - Without a reading: 2 workers, the count the rule allows blind.

## 5. Optimizer (`DST-INV-05`)
- **Method**: CMA-ES per group, on values normalized to `[0, 1]` by their bounds.
  - Self-contained `(μ/μ_w, λ)`-CMA-ES (numpy only, after Hansen's reference algorithm). Its full state, random generator included, is saved after every generation, so an interrupted run resumes on the same samples.
  - The objective is `−mean fitness`, plus `1.0 x` the squared normalized distance that repair moved the sample. CMA-ES is told the unrepaired sample.
  - A candidate rejected by the timeout rule gets `+10`.
  - "Best so far" starts as the baseline itself (gain `0`), so `best.txt` only ever holds a candidate that beat the baseline on the training set.
- **Settings** *(initial)*:
  - start mean = current values (or Part B refit values, `DST-INV-07`), `σ0 = 0.15`
  - population `λ = 4 + floor(3 ln n)` (`12` for 16 values)
  - at most `60` generations; stop early after `10` generations without progress: a generation is progress when its best candidate beats the best so far by more than that one's standard error, or when its mean gain over the candidates that finished every block sets a new high (raced-out candidates are left out: their gain covers only the blocks they played) (stall rule 2, 2026-12-11; rule 1 had only the first test and stopped `g1a-a` after generation 10 while it was still climbing `+0.03..0.05` a generation); `--stall-gens 0` turns the early stop off, and the user chose that for `g1a-a` (all 60 generations)
- **Budget**: about `λ x generations x bouts per candidate`, i.e. `12 x 60 x 36 ≈ 26,000` bouts per group *(initial)*. Measure bouts/hour in the first run and re-plan the rest at the throttled rate.
  - Measured wall time per bout on one throttled JVM: division-sized `0.6–2.3s`, medium `12–19s`.
  - Before the worker pool, 2 shards came to roughly `23 min` per G1a generation (`λ = 10`, 36 bouts) *(estimate)*.
  - Measured 2026-12-10 with the worker pool and HWiNFO governor: one G1a generation (360 bouts) took `602 s`, and the 36-bout reference `99 s`. The governor settled at 5–6 workers (mean `78.8°C`, peak `82.5°C`), so 60 generations come to at most about `10 h`.
- **Context splits are earned, not assumed**: first tune the shared value. Then, in a second run, tune per-cell offsets for values marked "split". Keep a split only if it wins on held-out bouts in that cell (`DST-INV-06`); otherwise keep the shared value.
- **Where it lives**: three places, each doing one job.
  - **Mod repo** (ships to players): `DivisionTuning`, this spec, and the tests.
  - **Battle Testing Harness** (runs battles): `TuningEvalRunner` only, compiled against the public `starfarer.api.jar`.
    - `--tuning-worker`: a long-lived worker for the optimizer's pool. It plays one bout per request and keeps the catalog and both runtimes loaded and JIT-warm across bouts and candidates. Before every bout it resets the CANDIDATE runtime to the BASELINE runtime's values, then applies the candidate's. The BASELINE runtime is never written.
    - `--tuning-eval <candidate file> [<candidate file> ...]`: scores candidate files by hand, with fresh runtimes per candidate, and writes a fitness report per candidate.
  - **`Starsector Division AI Machine Learning`**, a sibling folder (runs experiments): the optimizer (`dst/cmaes.py`), evaluation-set definitions (`evalsets/`), candidate files, results, and anything from Part B.
    - Each run first copies the jar, the mod's classes, the harness's classes and its catalog into its own snapshot and evaluates only against that, so rebuilding the mod during a run cannot change what the run measures. It runs bouts through the harness's `--tuning-worker` pool and never touches the mod's source directly. It follows the harness's path rules: sibling-relative paths or environment variables (`${DIVISION_AI_MOD_DIR:-../Starsector Division AI Mod}`, `${HARNESS_DIR:-../Starsector Battle Testing Harness}`), no local paths in tracked files, and `results/` gitignored.
  - A write-back (`DST-INV-06`) is always a normal change in the mod repo: new defaults typed into `DivisionTuning`, never copied over by a script.
- **Candidate file format**: one `id=value` or `id[index]=value` per line, plus a `TUNING_ID` line. `id=value` sets every entry of an authority-split id.
- **Eval-set file format**: TSV with the columns `bout_id, tournament_index, seed, cand_side, cand_authority, base_authority, cand_personality, base_personality, cand_otc_personality, base_otc_personality`.
  - `tournament_index` selects roster, bracket and Convergence from `build180TournamentBouts`.
  - Each pair is the same roster and seed twice, with `cand_side` `0` and `1`.
- **Worker protocol**: `BattleHarnessMain --tuning-worker --jar <DivisionAI.jar> --skip-selftests`. stdin takes `EVAL <job> <candidate file> <eval-set file> <bout id> <reference 0|1>` or `QUIT`; stdout answers `DSTW READY <jar sha256>`, then per bout `DSTW PROGRESS <job> <sim seconds> <ships alive side 0> <side 1>` every 30 sim seconds and finally `DSTW RESULT <job> <tuning id> <changed> <row>` or `DSTW ERROR <job> <message>`. Everything else the JVM prints goes to stderr.
- **Racing**: a generation plays the eval set in 3 blocks of whole pairs with a similar bracket mix. After blocks 1 and 2, candidates leave the race worst first while `μ` others beat them by more than `2` paired standard errors on the bouts played so far (at least `12`), or once they have more timeouts than the whole reference. At least `μ` candidates always finish.
  - Only the top `μ` move CMA-ES (positive weights only), so the update is unchanged unless the race drops a candidate that would have reached the top `μ`. Raced-out candidates rank after every finisher.
  - Bouts are handed out longest first (by the reference run's wall time), so the workers finish a block together.
- **Monitor**: the pool writes `status.json` every second (each worker's bout and progress, the generation and block, temperature and worker count); `python -m dst.monitor` shows it with `progress.tsv` and `thermal.tsv`, reading files only.
- **Harness command** (by hand): `BattleHarnessMain --tuning-eval <candidates...> --eval-set <tsv> --jar <DivisionAI.jar> --out-dir <dir> [--shard i/n] [--reference] --sleep-steps 50 --cooldown-ms 120 --skip-selftests`.
  - Output per candidate: `<name>[.s<i>of<n>].tsv`. Its header records the jar's and eval set's SHA-256 and every changed value; each row holds the bout's outcome, TSF masses and fitness.

## 6. Acceptance & Write-Back (`DST-INV-06`)
A group's tuned values ship only if, on a **held-out** evaluation set (new seeds and rosters the run never saw):
1. They beat the baseline: mean fitness gain `> 0` at 95% confidence.
2. `--c2-vs-main`, 180 mirror-paired bouts vs `origin/main`: no regression in any of the 6 brackets.
3. Full 160-battle organization tournament: PERFECT vs NONE no worse than baseline, and `0` invalid battles.
4. The OTC-vs-vanilla benchmark is no worse than baseline.
5. `bash test.sh` passes with the new defaults, and `--mirror-sanity` gives an exact 50/50 with identical trajectories.
6. Spec counters: `vetoes=0` (`C2-INV-01`) and a rapid-flip rate no higher than baseline. For G5, the captain's break-off counts and `LossAudit` cause mix are no worse than baseline.

**Write-back**, one group per change:
- set the new defaults in `DivisionTuning` and bump `TUNING_ID`
- record old → new values in this spec's table with the evidence (fitness gain and confidence interval, bracket results)
- update any other spec that quotes a changed value

**After shipping**, compare flight-recorder replays from before and after:
- the `BattleReplayAnalyzer.LossAudit` cause mix must not shift toward `HELD_AT_HIGH_FLUX`, `RETREAT_TOO_LATE` or `BREAK_OFF_TOO_LATE`
- `BattleReplayAnalyzer.reconstructSimArenaAtTime` re-runs real snapshots under old and new values to show which decisions changed

## 7. Part B (optional) — Network-Guided Refit (`DST-INV-07`)
A harness-only network learns how a division should act under each authority and personality. Its decisions are turned into **proposed values** for the §2 tables. Those values are only ever a starting point for §5, and everything still passes §6.
- **Hook in the mod**: `DivisionCommanderAI` gets a static field of a new interface `DivisionIntentPolicyHook`, `null` in game (one null check per decision, no `java.lang.reflect`).
  - When the harness sets it, it is consulted inside `selectDivisionIntent` after the scripted pre-emption: player orders (Step 1), Full Assault (Step 1b), endgame mop-up (Step 3b), `SERVICE_GROUP` (Step 4b), Martyrdom, mid-ram lance charge, and carrier archetypes.
  - It returns `OBEY` (executed through `applyOtcOrder`), an `(intent, target)` pair, or `null` (the script decides).
- **Everything else stays out of `DivisionAI.jar`**. The hook's Java implementation (input encoder, masks, forward pass of the network) lives in the harness, because it runs inside battles. The trainer, datasets and network weights live in the `Starsector Division AI Machine Learning` folder (`DST-INV-05`).
- **Masks keep the network inside each authority's rules**:
  - Positive Control and Command by Direction (both binding in today's `applyOtcOrder`) with an acceptable active order: `OBEY` or a withdrawal intent.
  - Command by Negation: `OBEY`, withdrawal or initiative.
  - Fire Distribution Only: target locked to the OTC's designation.
  - Leaving `HAUL_OUT_TO_VENT` is forced when the `C2-INV-04` release holds.
  - Masks are built from shared predicates extracted behavior-preservingly (`isOtcOrderAcceptable` from `applyOtcOrder`, `isWithdrawalEligible` and `mustReleaseHaulOut` from `trySelectWithdrawalOrVentIntent`). The script's own choice must always be allowed by the mask.
- **Inputs**: the division's own state; command context (authority, the OTC's and the division's own `CommanderProfile` numbers, Conduct of Battle components, `OtcPlay` set); the active order; the nearest visible enemy and friendly divisions and objectives; fleet state. Fog-of-war filtered, TSF only (no DP or FP), in a side-symmetric frame.
- **Training**:
  - imitation of the script, plus DAgger
  - then PPO, with reward = team TSF exchange where own losses are weighted by `1 / aggressionBias` of the deciding division's commander, plus an obedience cost (`0.30` Direction, `0.05` Negation *(initial)*), a terminal `±1`, and a KL anchor to the imitation network (`β >= 0.02`)
- **Refit**, for each §2 value that gates a decision (e.g. the G1 hold multiplier gates staying in `HAUL_OUT_TO_VENT`):
  1. Collect the states where that gate decides.
  2. Per context cell, fit a logistic model of the network's choice against the gate's feature, and read the value where the predicted probability is 0.5.
  3. A refit counts only if the refitted gate agrees with the network on `>= 85%` of those states *(initial)*.
  4. Poor fits are logged as "the script may be missing a rule here" findings, for a later spec. They never become values.

## 8. Verification (`DST-INV-08`)
- **Extraction parity**: `bash test.sh` plus identical `--mirror-sanity` trajectories against the pre-refactor jar.
- **Seeded property checks**: constraint projection always lands inside bounds and orderings; `set` / `setAt` round-trip for every id; no class in `src/divisionai` other than `DivisionTuning` references `set` / `setAt`.
- **Isolation check** before every tuning run (`DST-INV-04`).
- **Runner parity** (2026-12-10): a `--reference` run on the 6 `--mirror-sanity` bouts (`DOCTRINE`, Steady, `DEFAULT`) reproduced the mirror-sanity outcomes and sim times exactly.
  - Pinning `COMMAND_BY_DIRECTION` (that roster's doctrine) reproduced the `DOCTRINE` bout exactly; the other three authorities each changed it.
  - A repeated smoke run reproduced the same generation-0 scores.
- **Order independence** (2026-12-10): 4 training bouts (pinned authorities, personalities and OTC personalities) gave identical results run forward, in reverse, and one bout per JVM. So no state leaks from one bout into the next inside a runtime.
- **Stand-in speedup parity** (2026-12-10): the harness's ship and weapon stand-ins dispatch by `switch` instead of string if-chains, and reuse one boxed range per weapon while it is unchanged. The 6 mirror bouts and the 4 candidate bouts above stayed identical; medium bouts run about `1.3x` faster.
- **Worker parity** (2026-12-10): one warm worker ran the reference and a candidate interleaved in scrambled order. Every row matched `--tuning-eval` (fresh runtimes per candidate) apart from wall time. A baseline-equal candidate without the reference flag was refused. The pool's two-generation smoke run reproduced the CLI smoke run's scores (`−0.39986`, `−0.06911`).
- **Part B hook**: a `null` hook gives identical trajectories; the hook adds no `java.lang.reflect`.
- **DP/FP scan**: `DivisionTuning` and the hook reference none of `getDeploymentPointsCost`, `getUnmodifiedDeploymentPointsCost`, `getDeployCost`, `getFleetPoints`, `getFleetPointCost`.

## 9. Out of Scope
- New rules. Part B may point to where one is missing; writing it is a separate spec.
- OTC, Ship Captain, carrier and strike-craft values, except where §2 notes a shared read.
- Running any network in the game.

## 10. Open Decisions
1. Group order (proposed: G1a → G1b → G3 → G2 → G4 → G5 → G6). G1a and G1b are extracted; the others are not yet.
2. Whether Part B runs at all, or only once G1–G6 show where plain tuning stops improving.
3. Fitness constants (enemy-retreat credit `0.5`, win/loss `±0.25`, timeout `−0.25`) and the `±40%` bounds.
4. Whether G5 tunes `aggressionBias` at all, since it also moves the captain's pursuit band.
5. How the next run keeps from memorizing its training set (see §11). Proposed: draw fresh battles (new seeds and contexts, same bracket mix) every generation instead of a fixed set; judge each generation on at least `60` pairs; select by the CMA-ES centre, not the single best candidate; and check the result on a held-out set of at least `60` pairs before gate 1.

## 11. Run Log
- **`g1a-a` (2026-12-11/12): G1a, fixed 36-bout training set, 60 generations, no write-back.**
  - Training: best candidate (`gen046/c05`) `+0.451 ± 0.111`; generation mean reached about `+0.45`; `σ` fell from `0.15` to `0.03`.
  - Gate 1 (held-out, 36 bouts): best `+0.084 ± 0.117` (95% CI `−0.144..+0.313`), final centre `+0.096 ± 0.127` (`−0.152..+0.345`): **FAIL**, so gates 2–6 were not run and `DivisionTuning` keeps `baseline-2026-12`.
  - Diagnostics (120 bouts each, not a second try at gate 1): training rosters with new seeds, centre `−0.043 ± 0.038`, best `−0.017 ± 0.043`; held-out rosters with new seeds, centre `−0.111 ± 0.051`, best `−0.131 ± 0.054`. Pooled over all 276 held-out bouts: centre `−0.055 ± 0.032`, best `−0.053 ± 0.034`.
  - Why: mirror bouts between near-equal fleets are chaotic, so small value changes flip close battles either way. On its fixed training set the best candidate flipped 11 outcomes, all in its favor (10 losses and 1 timeout to wins), and those flips were `+0.418` of its `+0.451`. The search selected values whose flips happened to land well on those 36 battles; on new battles the flips go both ways.
  - Lesson: a real G1a effect, if any, is smaller than about `±0.05`, far below what 36 bouts can resolve (`SE ≈ 0.11`). The shipped G1a values are as good as anything this run found.
