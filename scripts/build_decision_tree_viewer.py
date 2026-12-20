#!/usr/bin/env python3
"""
Builds `docs/division-ai-decision-tree-viewer.html` directly from the live Java source
in `src/divisionai/*.java`.

What is extracted dynamically on every build:
  1. Source file line counts & exact method declaration line numbers (`File.java:L<line>`)
     so every node in the 6-layer C2 tree links to live source coordinates.
  2. Every public field on `DivisionModel.DivisionState` and `DivisionModel.BattleGroupState`,
     scanned across all AI runtime decision classes, `BattlefieldFirepowerEvaluator.java`, and all
     UI/Overlay/Music/Logging classes for exact read/write counts and `File.java:line` call sites.
  3. Automatic sensor status classification: as soon as an unwired sensor is read by an AI
     decision class in Java, re-running this script flips its badge from UNWIRED -> WIRED
     and updates all read counts and call-site citations automatically.
  4. All C2 & tactical enums (`BattlePhase`, `DivisionIntentType`, `OtcOrderType`, `OtcAuthority`,
     `OperationalTemplate`, `OperationalAnchor`, `FleetWideFormation`, `MultiDivisionSetpiece`,
     `DivisionMissionType`, `StrikeCraftMissionType`, `FleetIndependentCommand`, `TacticalZoneType`).

Usage:
  python scripts/build_decision_tree_viewer.py
"""

from __future__ import annotations

import datetime as dt
import json
import re
import sys
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parent.parent
SRC_DIR = REPO_ROOT / "src" / "divisionai"
OUT_HTML = REPO_ROOT / "docs" / "division-ai-decision-tree-viewer.html"

AI_DECISION_FILES = [
    "DivisionAICombatPlugin.java",
    "DivisionAutoFormer.java",
    "DivisionDeploymentPlanner.java",
    "DivisionOtcCommandManager.java",
    "FactionFleetDoctrines.java",
    "OtcAI.java",
    "OtcBattlePlanner.java",
    "DivisionCommanderAI.java",
    "DivisionPlayerOrderBridge.java",
    "DivisionShipFlagDispatcher.java",
    "DivisionFrontageAndStationPipeline.java",
    "DivisionFormationNavigator.java",
    "VoidstrikeCoordinator.java",
    "ShipCaptainAI.java",
    "ShipSystemCoordinator.java",
    "CombatPhysicsProfile.java",
    "ShipCapabilityProfile.java",
    "ObfuscatedBytecodeBridge.java",
    "PermanentDivisionManager.java",
]

SENSOR_PRODUCER_FILE = "BattlefieldFirepowerEvaluator.java"


def load_sources() -> dict[str, list[str]]:
    sources: dict[str, list[str]] = {}
    for p in sorted(SRC_DIR.glob("*.java")):
        sources[p.name] = p.read_text(encoding="utf-8").splitlines()
    return sources


def find_method_line(sources: dict[str, list[str]], filename: str, method_name: str) -> int | None:
    lines = sources.get(filename, [])
    pat = re.compile(
        rf"^\s*(?:(?:public|private|protected|static|final|synchronized)\s+)*"
        rf"(?!(?:return|throw|else|case|new|if|for|while|switch|catch)\b)[\w\.\?]+(?:<[\w<>\[\],\.\?\s]+>)?(?:\[\])*\s+{re.escape(method_name)}\s*\("
    )
    for idx, line in enumerate(lines, 1):
        s = line.strip()
        if s.startswith("//") or s.startswith("*"):
            continue
        if pat.search(line):
            return idx
    return None


def loc_anchor(sources: dict[str, list[str]], specs: list[tuple[str, str]], missing_out: list[str] | None = None) -> str:
    parts = []
    for fn, mname in specs:
        ln = find_method_line(sources, fn, mname)
        if ln is not None:
            parts.append(f"{fn}:L{ln} ({mname})")
        else:
            if missing_out is not None:
                missing_out.append(f"{fn}#{mname}")
            parts.append(f"{fn} ({mname})")
    return " · ".join(parts)


def extract_model_fields(lines: list[str]) -> tuple[list[dict], list[dict]]:
    in_div = False
    in_bg = False
    div_fields: list[dict] = []
    bg_fields: list[dict] = []

    for i, line in enumerate(lines, 1):
        if "class DivisionState" in line:
            in_div, in_bg = True, False
        elif "class BattleGroupState" in line:
            in_div, in_bg = False, True
        elif re.match(r"^\s*public static (?:final )?(?:class|enum)\s+", line) and "DivisionState" not in line and "BattleGroupState" not in line:
            in_div, in_bg = False, False

        m = re.match(r"^\s*public\s+(?:final\s+)?([\w<>\[\],\.\s]+?)\s+(\w+)\s*(?:=|;)(.*)$", line)
        if m:
            ftype, fname, tail = m.group(1).strip(), m.group(2).strip(), m.group(3).strip()
            if "static " in ftype or fname == "TIME_DIRECTIONS":
                continue
            comment = ""
            if "//" in tail:
                comment = tail.split("//", 1)[1].strip()
            entry = {
                "owner": "DivisionState" if in_div else "BattleGroupState",
                "line": i,
                "type": ftype,
                "name": fname,
                "comment": comment,
            }
            if in_div:
                div_fields.append(entry)
            elif in_bg:
                bg_fields.append(entry)
    return div_fields, bg_fields


def scan_all_field_usages(sources: dict[str, list[str]], fields: list[dict]) -> dict[str, dict]:
    # Build single-pass regex over all field names after a dot `.fieldName`
    field_names = sorted({f["name"] for f in fields})
    name_set = set(field_names)
    dot_pat = re.compile(r"\.([A-Za-z_]\w*)\b")

    usage: dict[str, dict] = {
        name: {
            "ai_reads": [],
            "ai_writes": [],
            "bfe_reads": [],
            "bfe_writes": [],
            "ui_reads": [],
            "ui_writes": [],
        }
        for name in field_names
    }

    ai_set = set(AI_DECISION_FILES)

    for fn, lines in sources.items():
        if fn == "DivisionModel.java":
            continue
        bucket_prefix = "ai" if fn in ai_set else ("bfe" if fn == SENSOR_PRODUCER_FILE else "ui")
        for li, raw in enumerate(lines, 1):
            stripped = raw.strip()
            if stripped.startswith("//") or stripped.startswith("*"):
                continue
            # Strip trailing inline comment before matching
            code_part = raw.split("//", 1)[0]
            for m in dot_pat.finditer(code_part):
                fname = m.group(1)
                if fname not in name_set:
                    continue
                after = code_part[m.end():]
                # Assignment write if followed by `=` (not `==`) or `++` / `--` / `+=` / `-=` / `*=` / `/=`
                is_write = bool(re.match(r"^\s*(?:=(?!=)|\+=|-=|\*=|/=|\+\+|--)", after))
                kind = "writes" if is_write else "reads"
                cite = f"{fn}:{li}"
                lst = usage[fname][f"{bucket_prefix}_{kind}"]
                if not lst or lst[-1]["cite"] != cite:
                    lst.append({"cite": cite, "code": stripped[:115]})

    return usage


def extract_enums(sources: dict[str, list[str]]) -> list[dict]:
    targets = [
        ("DivisionModel.java", "BattlePhase"),
        ("DivisionModel.java", "DivisionIntentType"),
        ("DivisionModel.java", "OtcOrderType"),
        ("DivisionModel.java", "FleetIndependentCommand"),
        ("DivisionModel.java", "TacticalZoneType"),
        ("DivisionModel.java", "OtcBattleZoneType"),
        ("PermanentDivisionManager.java", "OtcAuthority"),
        ("PermanentDivisionManager.java", "OtcPlay"),
        ("PermanentDivisionManager.java", "OperationalTemplate"),
        ("PermanentDivisionManager.java", "OperationalAnchor"),
        ("PermanentDivisionManager.java", "DecisiveArm"),
        ("PermanentDivisionManager.java", "EngagementDiscipline"),
        ("PermanentDivisionManager.java", "FleetWideFormation"),
        ("PermanentDivisionManager.java", "MultiDivisionSetpiece"),
        ("PermanentDivisionManager.java", "DivisionMissionType"),
        ("PermanentDivisionManager.java", "StrikeCraftMissionType"),
        ("PermanentDivisionManager.java", "DivisionMovementStickiness"),
        ("PermanentDivisionManager.java", "DivisionEngineTelegraph"),
    ]
    out = []
    for fn, enum_name in targets:
        txt = "\n".join(sources.get(fn, []))
        m = re.search(rf"public\s+enum\s+{re.escape(enum_name)}\s*\{{", txt)
        if not m:
            continue
        start_pos = m.end()
        line_no = txt[:m.start()].count("\n") + 1
        # Read until top-level `;` or matching `}` of enum constants
        depth = 0
        end_pos = start_pos
        for i in range(start_pos, len(txt)):
            ch = txt[i]
            if ch in "({":
                depth += 1
            elif ch in ")}":
                if depth == 0 and ch == "}":
                    end_pos = i
                    break
                depth = max(0, depth - 1)
            elif ch == ";" and depth == 0:
                end_pos = i
                break
        block = txt[start_pos:end_pos]
        constants = []
        for raw_line in block.splitlines():
            s = raw_line.strip()
            if not s or s.startswith("//") or s.startswith("/*") or s.startswith("*"):
                continue
            cm = re.match(r"^([A-Z][A-Z0-9_]*)\b", s)
            if cm:
                constants.append(cm.group(1))
        out.append({
            "file": fn,
            "line": line_no,
            "name": enum_name,
            "count": len(constants),
            "constants": constants,
        })
    return out


def build_curated_sensors(sources: dict[str, list[str]], usage: dict[str, dict], missing_anchors: list[str]) -> list[dict]:
    # Known architectural blindspots / partial gates even when read count > 0
    partial_blindspots = {
        "violentContactIntensity": "Music/OA tension curve (C2 uses effectiveEngagementLevel)",
        "engagedMassFraction": "Music/OA curve (OTC uses otcEngagedMassFraction)",
        "convergenceScore": "BFE-Indirect (via computeConvergenceTargetScore)",
    }

    specs = [
        # Group A
        ("effectiveEngagementLevel", "A. Engagement & Ratio of Forces Engaged",
         [("OtcAI.java", "updateSingleDivisionTelemetry")],
         "Spec 01 C2-INV-13 per-division combat engagement reading [0.0..1.0] combining firepowerInRangeUptime, activeWeaponFiringRatio, in-range outgoing/incoming fire, and carrier Voidstrike stage (scaled by coreTsfRatio; strictly 0.0 out of weapon range). Wired across OTC theater coupling, overkill cap, stray-line recall, MARSHAL, and HOLD_RESERVE."),
        ("otcEngagedMassFraction", "A. Engagement & Ratio of Forces Engaged",
         [("OtcAI.java", "updateOtcTheaterBalance")],
         "Spec 01 C2-INV-13 OTC-commanded 'Ratio of Forces Engaged' [0.0..1.0] (combat-mass weighted effectiveEngagementLevel + live independent gunfire). Gates GENERAL_CHASE (>=0.42), releases HOLD_RESERVE (<0.48), and triggers stray heavy-line recall."),
        ("violentContactIntensity", "A. Engagement & Ratio of Forces Engaged",
         [("DynamicBattleMusicController.java", "computeDivisionViolentContactIntensity")],
         "3,000u proximity + gunfire/strain tension curve [0.0..1.0] driving Dynamic Battle Music layers and Orchestrated Advance release (>=0.30)."),
        ("engagedMassFraction", "A. Engagement & Ratio of Forces Engaged",
         [("DynamicBattleMusicController.java", "updateBattleGroupEngagementTelemetry")],
         "Fleet-wide tension mass fraction [0.0..1.0] (engagedTsfMass / totalFleetFp) used by Dynamic Battle Music and isOrchestratedAdvanceActive (>=0.20f)."),
        ("firepowerInRangeUptime", "A. Engagement & Ratio of Forces Engaged",
         [("BattlefieldFirepowerEvaluator.java", "updateDivisionFirepowerUptimeTelemetry")],
         "Smoothed [0.0..1.0] share of a division's live ready weapon firepower currently bearing in range & arc of visible enemies. Wired into effectiveEngagementLevel, MARSHAL/HOLD_RESERVE release, flux retention, and reinforcement selection."),
        ("fleetFirepowerUptime", "A. Engagement & Ratio of Forces Engaged",
         [("OtcAI.java", "updateTelemetry")],
         "Fleet-wide share of live gunfire currently bearing in range (fleetInRangeFirepower / fleetLiveFirepower). Wired into GENERAL_CHASE engagement floor (>=0.42f) and HOLD_RESERVE release (<0.58f)."),
        ("fleetEngagementLevel", "A. Engagement & Ratio of Forces Engaged",
         [("DynamicBattleMusicController.java", "updateBattleGroupEngagementTelemetry")],
         "Mass-weighted engagement level + multi-division commitment bonus. Actively used in APPROACH exit, Main Effort consent, and Orchestrated Advance release."),
        ("mainBodyContactDeveloped", "A. Engagement & Ratio of Forces Engaged",
         [("OtcAI.java", "updateContactDevelopmentAndGuideSpeed")],
         "Spec 01 C2-INV-18 anti-scout-magnetism contact development latch: stays false against a lone Frigate scout (<18 TSF) while >45% enemy field TSF remains unspotted, preventing 5-on-1 scout dogpiles, premature StrikePlan launches, echelon frame twists, and Grand Formation breakup until >=2 enemy hulls, >=18 TSF, or a Destroyer+/Carrier contact develops."),

        # Group B
        ("incomingAlphaThreat", "B. 5-Channel Firepower Rose & Bomber Threat",
         [("BattlefieldFirepowerEvaluator.java", "updateDivisionFirepowerTelemetry")],
         "Incoming torpedo/alpha strike firepower at div.centroid — includes enemy fighter/bomber wings via evaluatePoint. Wired into Layer 3 withdrawal/venting (trySelectWithdrawalOrVentIntent / isUnderHighFluxPressure) and Layer 4 personal crisis extraction."),
        ("smoothedDangerScore", "B. 5-Channel Firepower Rose & Bomber Threat",
         [("BattlefieldFirepowerEvaluator.java", "updateDivisionFirepowerTelemetry")],
         "Asymmetrically smoothed total danger score at div.centroid (with hybrid/flak lethality boost for frigates & destroyers). Wired across Layer 3 cautious objective advance, withdrawal/venting, and Layer 4 personal crisis extraction."),
        ("incomingShortDotThreat", "B. 5-Channel Firepower Rose & Bomber Threat",
         [("BattlefieldFirepowerEvaluator.java", "updateDivisionFirepowerTelemetry")],
         "Incoming short-window high-burst DPS threat at div.centroid. Wired into BFE engagementLevel math and Layer 3 high-flux line rotation / withdrawal pressure (isUnderHighFluxPressure)."),
        ("incomingPdThreat", "B. 5-Channel Firepower Rose & Bomber Threat",
         [("BattlefieldFirepowerEvaluator.java", "updateDivisionFirepowerTelemetry")],
         "Hostile point-defense firepower density at division centroid. Wired into Voidstrike anti-AA dogleg skirting, terminal gunnery mode selection, salvo hold gates, and pdSeamExposedBonus focus-ship selection."),
        ("incomingHybridThreat", "B. 5-Channel Firepower Rose & Bomber Threat",
         [("BattlefieldFirepowerEvaluator.java", "updateDivisionFirepowerTelemetry")],
         "Hostile dual-role flak/anti-ship firepower (Devastator, Large Flak, Dual Flak, Paladin PD) at division centroid. Wired into Voidstrike anti-AA routing, light-hull flak standoff floors, and pdSeamExposedBonus target focus."),
        ("crossfireCordonIndex", "B. 5-Channel Firepower Rose & Bomber Threat",
         [("BattlefieldFirepowerEvaluator.java", "updateDivisionFirepowerTelemetry")],
         "Multi-directional enemy crossfire / U-cordon encirclement [0..1] (surface warships only). Actively wired across OTC reinforcement, Trade Space for Time, pocket-entry gates, and Division survival."),
        ("firepowerExchangeRatio", "B. 5-Channel Firepower Rose & Bomber Threat",
         [("BattlefieldFirepowerEvaluator.java", "updateDivisionFirepowerUptimeTelemetry")],
         "(inRangeFirepowerScore + 15) / (incomingInRangeFirepower + 15). Used to trigger Trade Space for Time and end exhausted strike runs."),

        # Group C
        ("localForceRatio", "C. Local Force Balance & Space Control",
         [("OtcAI.java", "evaluateLocalForceRatioViaGrid")],
         "Primary local crisis sensor (<0.72x triggers REINFORCE_THE_LINE). Spec 01 C2-INV-13: discounts withdrawing/venting (0.30x) and overloaded (0.35x) friendly neighbors, modulates double-line relief via engagementZoneTsf, and folds in visible hostile strike craft net of friendly CAP."),
        ("friendlySpaceSupport", "C. Local Force Balance & Space Control",
         [("BattlefieldFirepowerEvaluator.java", "evaluateAllGroupsTimeSpaceConvergenceOncePerTick")],
         "Continuous overlapping friendly Zone-of-Control dominance at division centroid. Wired into OTC reinforcement scoring, cautious objective contest, and withdrawal/trade-space gates."),
        ("netSpaceControl", "C. Local Force Balance & Space Control",
         [("BattlefieldFirepowerEvaluator.java", "evaluateAllGroupsTimeSpaceConvergenceOncePerTick")],
         "(friendlySpaceSupport + ownDominance * 0.65) - hostileSpacePressure. Wired across OTC reinforcement, cautious objective advance, withdrawal/venting, and station arc optimization."),
        ("hostileSpacePressure", "C. Local Force Balance & Space Control",
         [("BattlefieldFirepowerEvaluator.java", "evaluateAllGroupsTimeSpaceConvergenceOncePerTick")],
         "Overlapping enemy Zone-of-Control authority at division centroid. Wired into cautious objective contest, station refresh, and personal crisis extraction."),
        ("isWeakPoint", "C. Local Force Balance & Space Control",
         [("BattlefieldFirepowerEvaluator.java", "evaluateAllGroupsTimeSpaceConvergenceOncePerTick")],
         "Boolean seam indicator for isolated/exposed enemy divisions (TSFC-mass scaled in Human C2 so battleline divisions do not chase light screens)."),
        ("unspottedEnemyReserveDemandTsf", "C. Local Force Balance & Space Control",
         [("OtcAI.java", "updateContactDevelopmentAndGuideSpeed")],
         "Spec 01 C2-INV-18 scalar Fog-of-War enemy TSF demand not yet visible on sensors (deployed field enemy TSF + undeployed reserve TSF minus visible enemy TSF; zero position leakage). Holds main-body divisions on MARCH_IN_ZONE corridors against lone scouts."),

        # Group D
        ("currentDivisionZone", "D. Tactical Zones, Cohesion & Line Pass",
         [("BattlefieldFirepowerEvaluator.java", "evaluateAllGroupsTimeSpaceConvergenceOncePerTick")],
         "Classifies division into SAFE_ZONE, ENGAGEMENT_ZONE, OVERMATCH_BAND, or KILL_ZONE."),
        ("engagementZoneTsf", "D. Tactical Zones, Cohesion & Line Pass",
         [("BattlefieldFirepowerEvaluator.java", "evaluateAllGroupsTimeSpaceConvergenceOncePerTick")],
         "Amount of division TSF combat mass currently in the front firing rank vs cycling to the rear relief rank."),
        ("coreTsfRatio", "D. Tactical Zones, Cohesion & Line Pass",
         [("OtcAI.java", "computeCoreClusterAndStragglers")],
         "Fraction of alive division TSF combat mass inside the cohesive core cluster vs detached stragglers (keeping flamed-out/adrift members inside the core cluster under C2-INV-17)."),
        ("underCoverByFriend", "D. Tactical Zones, Cohesion & Line Pass",
         [("OtcBattlePlanner.java", "assignFleetLinePassing")],
         "Set alongside linePassActive on a venting division when a friendly coverer is interposing in a passage-of-lines maneuver."),
        ("otcDisabledUntilTime", "D. Tactical Zones, Cohesion & Line Pass",
         [("DivisionOtcCommandManager.java", "updateFlagshipLossCommandDisruption")],
         "OTC order disruption after destruction: fleet flagship / other ship = 60s / 30s regular, 20s / 10s Convergence. Retreat adds no delay."),
        ("assignedBattleZone", "D. Tactical Zones, Cohesion & Line Pass",
         [("OtcAI.java", "updateOtcBattleZones")],
         "Spec 01 C2-INV-18 OTC-assigned operational Battle Zone (VAN_RECON_SCREEN, CENTER_ANVIL, PORT_WING_SECTOR, STARBOARD_WING_SECTOR, REAR_SANCTUARY) bridging 13 Grand Formations into MARCH_IN_ZONE approach corridors and 2D wing TSFC force allocation."),
        ("observedBattleZone", "D. Tactical Zones, Cohesion & Line Pass",
         [("OtcAI.java", "updateOtcBattleZones")],
         "Spec 01 C2-INV-18 live observed 2D Battle Zone from echelon-frame projection — drives Fluid Rotation-in-Depth so fresh divisions in REAR_SANCTUARY relieve high-flux frontline divisions via REINFORCE and assignFleetLinePassing."),
        ("battleZones", "D. Tactical Zones, Cohesion & Line Pass",
         [("OtcAI.java", "updateOtcBattleZones")],
         "Spec 01 C2-INV-18 / C2-INV-19 dynamic 5-zone TSFC operational Battle Zone array on BattleGroupState (tracking ownTsfSupply, alliedTsfSupply, hostileTsfDemand, unmetTsfDemand, peakPoint, and marching-squares isobar contours symmetrically for Player, Allied AI, and Enemy OTCs)."),
        ("battleZoneField", "D. Tactical Zones, Cohesion & Line Pass",
         [("OtcAI.java", "updateOtcBattleZones")],
         "Spec 01 C2-INV-19 formation-independent pre-allocated 32x32 3-way (Own + Allied) ∩ Enemy TSFC field intersection raster (clashField, portSeamField, stbdSeamField, screenField, sanctuaryField; 0 per-frame allocations), rendered as hardware-bilinear GL_SMOOTH thermal smudges + isobar contours even when FleetWideFormation == NONE."),
        ("fleetRelativeRole", "D. Tactical Zones, Cohesion & Line Pass",
         [("OtcAI.java", "updateFleetRelativeDivisionRoles")],
         "Spec 01 C2-INV-19 dynamic fleet-relative division role (HEAVY_LINE_ANVIL, LONG_RANGE_FIRE_SUPPORT, INNER_EXPLOITATION, LIGHT_SCREEN_RECON, CARRIER_STRIKE_SUPPORT) computed symmetrically across every OTC's live division distribution rather than static hull-class assumptions."),
        ("unengagedFlankDwellSec", "D. Tactical Zones, Cohesion & Line Pass",
         [("DivisionCommanderAI.java", "evaluateAndExecuteDivisions")],
         "Spec 01 C2-INV-19 on-station zero-uptime flank dwell timer: accumulates when an unbroken flanking division holds near its flank station with zero guns in range, driving computeFlankStation inward toward 0.80x weapon reach and releasing idle wing orbits on dissolved flanks."),
        ("activeSpatialPrimitive", "D. Tactical Zones, Cohesion & Line Pass",
         [("OtcAI.java", "evaluateOperationalGeometryAndPrimitives")],
         "Spec 01 C2-INV-20 active OTC C2 spatial primitive (DRESSED_ECHELON, OPERATIONAL_ZONES, VETO_ENVELOPES, FIRE_CONTROL_SECTORS) mapped symmetrically across Player, Allied AI, and Enemy OTCs."),
        ("activeOperationalGeometry", "D. Tactical Zones, Cohesion & Line Pass",
         [("OtcAI.java", "evaluateOperationalGeometryAndPrimitives")],
         "Spec 01 C2-INV-20 active Conduct of Battle x Authority operational maneuver geometry (DRESSED_BATTLELINE, CRUSHED_WING_OBLIQUE, CONVERGENT_WOLFPACKS, CARRIER_GUIDED_BREAKWATER)."),

        # Group E
        ("turnAgilityRatio", "E. Kinematics, Systems, Convergence & Voidstrike Mass",
         [("BattlefieldFirepowerEvaluator.java", "evaluateAllGroupsTimeSpaceConvergenceOncePerTick")],
         "Weighted hull turn-rate & omni-maneuvering agility [0.18..1.0]. Shapes the 24-spoke Time polygon and is wired into OTC Feigned Retreat / reinforcement kinematic scoring, TSF overmatch standoff, and Captain bearing discipline."),
        ("forwardMobilityBurstRatio", "E. Kinematics, Systems, Convergence & Voidstrike Mass",
         [("BattlefieldFirepowerEvaluator.java", "evaluateAllGroupsTimeSpaceConvergenceOncePerTick")],
         "Ready forward mobility ship-system burst capability [0.0..0.28]. Shapes the 24-spoke Time polygon and is wired into OTC Feigned Retreat / reinforcement kinematic scoring, TSF overmatch standoff, and synchronized system timing."),
        ("lastVoidstrikePackageMass", "E. Kinematics, Systems, Convergence & Voidstrike Mass",
         [("VoidstrikeCoordinator.java", "updateDivisionVoidstrikeStaging")],
         "Effective combat mass of the airborne carrier/missile voidstrike package inbound on an enemy target (wired into strike timing while excluded from surface overkill caps)."),
        ("friendlyIndependentLiveFirepower", "E. Kinematics, Systems, Convergence & Voidstrike Mass",
         [("OtcAI.java", "updateIndependentShipsAndFleetCentroid")],
         "Live ready weapon firepower of friendly independent/allied ships (paired with friendlyIndependentEhp)."),
        ("convergenceScore", "E. Kinematics, Systems, Convergence & Voidstrike Mass",
         [("BattlefieldFirepowerEvaluator.java", "computeConvergenceTargetScore")],
         "Convergence OTC geometric Time x Space x Firepower convergence score (used via computeConvergenceTargetScore when useConvergence == true)."),
        ("offensiveAmpMemberCount", "E. Kinematics, Systems, Convergence & Voidstrike Mass",
         [("ShipSystemCoordinator.java", "updateDivisionSkillTelemetry")],
         "Count of division ships equipped with offensive weapon-amplifier systems (High Energy Focus, Ammo Feeder, etc.). Wired in ShipSystemCoordinator and explicitly excluded from MARSHAL strike gating so gun screens do not stall."),
        ("blinkMemberCount", "E. Kinematics, Systems, Convergence & Voidstrike Mass",
         [("ShipSystemCoordinator.java", "updateDivisionSkillTelemetry")],
         "Count of division ships equipped with phase teleporter / blink systems. Wired into ShipSystemCoordinator, flank/strike mobility checks, and anti-blink stern threat detection (C2-INV-17)."),
        ("readySkillMemberRatio", "E. Kinematics, Systems, Convergence & Voidstrike Mass",
         [("ShipSystemCoordinator.java", "updateDivisionSkillTelemetry")],
         "Fraction of division hulls whose tactical ship system is off cooldown & flux-ready. Wired into OTC strike selection and synchronized Lance charges."),
        ("fleetGuideCruiseSpeed", "E. Kinematics, Systems, Convergence & Voidstrike Mass",
         [("OtcAI.java", "updateContactDevelopmentAndGuideSpeed")],
         "Spec 01 C2-INV-18 Fleet Guide cruise speed (su/s) derived from mainEffortDivision sustainable speed (floor 42 su/s). Governs FLANK ship maxSpeed during Orchestrated Advance in ShipCaptainAI while preserving Zero-Flux Speed Boost."),
    ]

    result = []
    for fid, group, producer_specs, desc in specs:
        u = usage.get(fid, {"ai_reads": [], "bfe_reads": [], "ui_reads": [], "ai_writes": [], "bfe_writes": []})
        ai_r = len(u["ai_reads"])
        bfe_r = len(u["bfe_reads"])

        # Dynamic classification! If an unwired sensor gets wired into AI_DECISION_FILES later,
        # ai_r becomes > 0 and it automatically upgrades from 'unwired' -> 'wired' (unless in partial_blindspots).
        if fid in partial_blindspots:
            if fid == "violentContactIntensity" and ai_r >= 5:
                status, label = "wired", f"Wired ({ai_r} AI reads)"
            elif fid == "engagedMassFraction" and ai_r >= 3:
                status, label = "wired", f"Wired ({ai_r} AI reads)"
            else:
                status, label = "blind", f"{partial_blindspots[fid]} ({ai_r} AI / {bfe_r} BFE)"
        elif ai_r == 0:
            status, label = "unwired", f"Unwired (0 AI reads)"
        else:
            status, label = "wired", f"Wired ({ai_r} AI reads)"

        result.append({
            "id": fid,
            "domain": TSFC_FIELD_DOMAINS.get(fid, ""),
            "group": group,
            "status": status,
            "statusLabel": label,
            "aiReads": ai_r,
            "bfeReads": bfe_r,
            "computedAt": loc_anchor(sources, producer_specs, missing_anchors),
            "desc": desc,
            "aiReadSites": u["ai_reads"][:12],
            "bfeReadSites": u["bfe_reads"][:8],
        })
    return result


def build_c2_layers(sources: dict[str, list[str]], missing_anchors: list[str]) -> list[dict]:
    def anchor(specs: list[tuple[str, str]]) -> str:
        return loc_anchor(sources, specs, missing_anchors)

    return [
        {
            "id": "layer-orchestrator",
            "cls": "layer-orch",
            "badge": "Layer 0",
            "title": "Combat Orchestrator, Symmetric AI Sides, Wave Deployment & Physics Profile",
            "classes": "DivisionAICombatPlugin · DivisionDeploymentPlanner · FactionFleetDoctrines · CombatPhysicsProfile",
            "downBus": [
                "Symmetric 3-Group Execution: <code>playerGroup</code>, <code>alliedAiGroup</code>, and <code>enemyGroup</code> all run the exact same C2 stack",
                "Fog-of-War Opposing Views: <code>side1OpposingView</code> (for Player/Allies) &amp; <code>side0OpposingView</code> (for Enemy) — spatial contact clusters (<code>isPassiveOpposingView</code>) prevent omniscient wallhacks",
                "Deployment orders: the first ship deployed locks its parent division. Temporary missions and formation carry through the same campaign battle only; Battle Plan uses the same orders as the next wave.",
                "Cohesive Reinforcement Waves: <code>DivisionDeploymentPlanner</code> deploys whole divisions together &amp; <code>hijackNewlyDeployedWaveIntoFormation</code> marshals entry formations",
                "Physics Scaling: <code>CombatPhysicsProfile.getWeaponRangeScale()</code> &amp; <code>getMapScale()</code> dynamically adapt ranges/braking for Vanilla vs Better Combat"
            ],
            "upBus": [
                "7-Stage Staggered C2 Tick (<code>Stage 0..6</code>: <code>runPeriodicC2EvaluationTick</code> + <code>runStaggeredC2Stage1..6</code>) spreads telemetry, TSFC, OTC Battlezones, and Division C2 across frames (targeting <code>maxC2StageFrame &lt;= 6 ms</code>) while keeping <code>ShipCaptainAI</code>, <code>ShipSystemCoordinator</code>, and read-only <code>TsfcWarroomRenderer</code> at 60 Hz",
                "<code>DivisionPlayerOrderBridge.scrubPooledAutoAssignmentsEveryFrame</code> stops vanilla <code>CombatTaskManager</code> from hijacking division ships with random auto-escort tasks"
            ],
            "nodes": [
                {
                    "id": "orch-tick",
                    "step": "L0.1",
                    "title": "7-Stage Staggered C2 Tick, 10 Hz TSFC Keyframes & FoW Opposing Views",
                    "loc": anchor([
                        ("DivisionAICombatPlugin.java", "runPeriodicC2EvaluationTick"),
                        ("DivisionAICombatPlugin.java", "runStaggeredC2Stage1"),
                        ("DivisionAICombatPlugin.java", "runStaggeredC2Stage2"),
                        ("DivisionAICombatPlugin.java", "runStaggeredC2Stage3PlayerOtc"),
                        ("DivisionAICombatPlugin.java", "runStaggeredC2Stage4EnemyOtc"),
                        ("DivisionAICombatPlugin.java", "runStaggeredC2Stage5PlayerDivisions"),
                        ("DivisionAICombatPlugin.java", "runStaggeredC2Stage6EnemyDivisionsAndVoidstrikes"),
                        ("DivisionAICombatPlugin.java", "buildSide1OpposingViewForPlayer"),
                        ("BattlefieldFirepowerEvaluator.java", "computeDirectionalConvergenceEnvelope"),
                        ("BattlefieldFirepowerEvaluator.java", "getCachedUnitsForTsfcRendering"),
                    ]),
                    "desc": "Syncs alive ships into permanent/NPC divisions for Player, Allied AI, and Enemy AI; builds Fog-of-War filtered opposing contact views so neither OTC sees unspotted enemy divisions; staggers heavy 2 Hz C2 stages across 7 frames (reusing Stage 0 c2StaggerCycleNow so Warroom TSFC interpolation windows never collapse); precomputes 24-sector Time, Space, Firepower, and directional Convergence keyframes (plus shipStaticLiveMaxFpCache & shipStaticWeaponProfileCache) so 60 Hz TsfcWarroomRenderer is strictly read-only.",
                    "code": "Stage 0: sync divisions + snapshot TSFC keyframes + updateGroupTelemetry(player, allied)\nStage 1: updateGroupTelemetry(enemy) + buildSide0/Side1OpposingView (FoW clusters)\nStage 2: evaluateAllGroupsTimeSpaceConvergenceOncePerTick() incl. directional Convergence (branches -> Stage 3 on 1.5s OTC tick, else Stage 5)\nStage 3: OtcAI.evaluateOtcStrategy() for Player & Allied AI (Battlezones + orders)\nStage 4: OtcAI.evaluateOtcStrategy() for Enemy AI (Battlezones + orders)\nStage 5: DivisionCommanderAI.evaluateAndExecuteDivisions() (Player & Allied AI)\nStage 6: DivisionCommanderAI.evaluateAndExecuteDivisions() (Enemy) + refreshConvergenceTargetsAndWatermarksAfterC2() + VoidstrikeCoordinator.updateVoidstrikes()\n10 Hz Idle-Gated Keyframe Tick (Warroom open + overlay ON): updateTsfcKeyframeTick() -> read-only 60 Hz TsfcWarroomRenderer",
                    "inheritsDown": "Feeds FoW-filtered opposing BattleGroupState into Layer 2 (OTC) and Layer 3 (Division Commander) for both sides, and precomputed TSFC/Convergence keyframes into read-only TsfcWarroomRenderer.",
                    "inheritsUp": "Records per-stage nanosecond telemetry (maxC2StageFrame) & SDD runtime spec-compliance counters for BATTLE SUMMARY.",
                    "wiredSensors": ["smoothedEngagementLevel"],
                    "missingSensors": []
                },
                {
                    "id": "orch-deploy-doctrine",
                    "step": "L0.2",
                    "title": "NPC Faction Doctrines & Cohesive Wave Deployment AI",
                    "loc": anchor([
                        ("FactionFleetDoctrines.java", "applyCampaignNpcDivisionsInCombat"),
                        ("DivisionDeploymentPlanner.java", "evaluateCandidateForCohesiveDeployment"),
                        ("OtcAI.java", "hijackNewlyDeployedWaveIntoFormation"),
                    ]),
                    "desc": "Applies faction-specific C2 Authority, Conduct of Battle, formations, and nomenclature to Allied/Enemy fleets from campaign memory, deploys reinforcement waves as intact divisions, and spawns arriving waves directly in dressed formation.",
                    "code": "FactionFleetDoctrines.getDoctrineForFleet() -> NPC OtcAuthority + OperationalTemplate + Convergence\nDivisionDeploymentPlanner.allowedToDeploy() -> keeps divisionmates together within DP budget\nhijackNewlyDeployedWaveIntoFormation() / marshalPursuitWaveByZones()",
                    "inheritsDown": "Seeds NPC & Allied BattleGroupState doctrines and places newly spawned reinforcement hulls into formation slots.",
                    "inheritsUp": "Updates enemyUndeployedReserveTsf & enemyReinforcementHazard from remaining undeployed FleetMembers.",
                    "wiredSensors": ["enemyReinforcementHazard"],
                    "missingSensors": []
                },
                {
                    "id": "orch-physics",
                    "step": "L0.3",
                    "title": "Combat Physics Profile (Vanilla vs Better Combat Adaptation)",
                    "loc": anchor([
                        ("CombatPhysicsProfile.java", "getWeaponRangeScale"),
                        ("CombatPhysicsProfile.java", "applyAutofireBoundsAndBeamAssist"),
                    ]),
                    "desc": "Detects modded weapon range multipliers (e.g. Better Combat ~2x-3x gun envelopes) and high-inertia hull physics, scaling TSF evaluation radii, standoff clamps, Newtonian braking distances, and 60 Hz autofire sphere bounds.",
                    "code": "rScale = CombatPhysicsProfile.getWeaponRangeScale(engine)\nmapScale = CombatPhysicsProfile.getMapScale(engine)\nhasExtremeInertia(ship) -> enables proactive Newtonian reverse braking & early backoff",
                    "inheritsDown": "Scales spatial thresholds across OtcAI, OtcBattlePlanner, DivisionFormationNavigator, and ShipCaptainAI.",
                    "inheritsUp": "Prevents modded long-range weapons from failing vanilla's unscaled autofire bounding-sphere check.",
                    "wiredSensors": [],
                    "missingSensors": []
                }
            ]
        },
        {
            "id": "layer-player",
            "cls": "layer-player",
            "badge": "Layer 1",
            "title": "Player Command, Campaign Doctrine & OTC Succession / Convergence",
            "classes": "PermanentDivisionManager · DivisionOtcCommandManager · DivisionTacticalMapOverlay",
            "downBus": [
                "<code>OtcAuthority</code> (4 schemes: Positive Control / Command by Direction / Command by Negation / Fire Distribution Only)",
                "<code>OperationalTemplate</code> (3 presets: Linear Warfare / Carrier-Centric / Light &amp; Strike) &rarr; <code>OperationalAnchor</code> (<code>BATTLE_LINE</code> / <code>CARRIER_SCREEN</code> / <code>OPEN_FLOTILLA</code>)",
                "3-State Standoff Inheritance: <code>Inherit</code> &rarr; Doctrinal <code>Match Guns</code> (P70 battery * 0.90) &rarr; <code>Manual</code> slider",
                "Direct Warroom Orders: <code>ASSAULT</code>, <code>CAPTURE</code>, <code>ENGAGE</code>, <code>INTERCEPT</code>, <code>STRIKE</code>, <code>HARASS</code>, <code>ESCORT</code>, <code>WAYPOINT</code>, <code>FULL ASSAULT</code>"
            ],
            "upBus": [
                "<strong>OTC Flagship Loss Shock:</strong> Destroying the OTC flagship sets <code>otcDisabledUntilTime</code> (fleet flagship / other ship: regular 60s / 30s, Convergence 20s / 10s). A successor can take command before orders resume.",
                "<strong>Undeployed OTC Penalty:</strong> Keeping the designated Player OTC off the field reduces max Command Points (<code>updatePlayerOtcNotDeployedCommandPointPenalty</code>)",
                "<code>isDivisionUnderPlayerOverride(div)</code> &amp; <code>directOrderShipIds</code> detach player-tasked units from OTC interference"
            ],
            "nodes": [
                {
                    "id": "p-doctrine",
                    "step": "L1.1",
                    "title": "Battle Group Doctrine & 3-State Standoff Inheritance",
                    "loc": anchor([
                        ("PermanentDivisionManager.java", "resolveEffectiveCombatGunStandoff"),
                        ("PermanentDivisionManager.java", "adaptDoctrinalStandoffToLiveEnvelope"),
                    ]),
                    "desc": "Resolves fleet-wide C2 authority, Conduct of Battle preset (Linear Warfare, Carrier Strike, Light & Strike Warfare, Torpedo Ambush), Grand Formation, and per-division 3-state gun standoff.",
                    "code": "OperationalAnchor: BATTLE_LINE | CARRIER_SCREEN | OPEN_FLOTILLA\nStandoff: Inherit (doctrine default) -> Match Guns (live P70 main-battery * 0.90) -> Manual slider",
                    "inheritsDown": "Configures BattleGroupState.authority, operationalAnchor, plays, activeFleetWideFormation, and div.standoffRange.",
                    "inheritsUp": "Weapon destruction mid-battle dynamically adapts Match Guns standoff downward to surviving working mounts.",
                    "wiredSensors": [],
                    "missingSensors": []
                },
                {
                    "id": "p-otc-succession",
                    "step": "L1.2",
                    "title": "OTC Flagship Command Shock, Succession & Convergence OTC",
                    "loc": anchor([
                        ("DivisionOtcCommandManager.java", "updateFlagshipLossCommandDisruption"),
                        ("DivisionOtcCommandManager.java", "selectSuccessorShipByHierarchy"),
                        ("DivisionOtcCommandManager.java", "updateConvergenceCommandStates"),
                    ]),
                    "desc": "Tracks physical OTC flagship survival and Convergence OTC state. A deployed Convergence OTC hands off to an eligible warship of the same fleet on retreat or destruction. Only destruction interrupts orders. The last withdrawal unlocks Change.",
                    "code": "checkGroupFlagshipLoss() -> sets otcDisabledUntilTime (flagship / other: regular 60s / 30s, Convergence 20s / 10s)\nfindBestDeployedAlphaCoreSuccessor() -> immediate handoff; order timer continues\nuseConvergence (Convergence OTC) -> enables computeConvergenceTargetScore()",
                    "inheritsDown": "Suspends Layer 2 OTC phase/order updates while isOtcDisabled() is true, forcing Layer 3 divisions onto autonomous initiative.",
                    "inheritsUp": "Triggers emergency player OTC selection modal or subordinate Convergence OTC command-request comms.",
                    "wiredSensors": ["otcDisabledUntilTime", "convergenceScore"],
                    "missingSensors": []
                },
                {
                    "id": "p-warroom-orders",
                    "step": "L1.3",
                    "title": "Player Warroom Division, Single-Ship & Fighter Overrides",
                    "loc": anchor([
                        ("DivisionPlayerOrderBridge.java", "syncPlayerObjectiveAssignmentsForGroup"),
                        ("DivisionPlayerOrderBridge.java", "syncPlayerEnemyAndEscortAssignmentsForGroup"),
                        ("VoidstrikeCoordinator.java", "advancePlayerFighterControlCycle"),
                    ]),
                    "desc": "Binds player Tab/Warroom orders onto divisions (ASSAULT, CAPTURE, CONTROL=Contest, DEFEND, WAYPOINT, ENGAGE, INTERCEPT, STRIKE, HARASS, ESCORT), individual ships (directOrderShipIds), Full Assault, and Fighter Control Mode.",
                    "code": "Owned CONTROL/DEFEND -> dormant unless enemy enters <=1200u (1500u release); protects Line Cruisers/BCs/Anvils from poaching\nDivision order -> clears div.otcOrder, locks Step 1 in selectDivisionIntent()\nSingle-ship order -> adds to div.directOrderShipIds; Full Assault -> PRESS_HOME (<86% flux)",
                    "inheritsDown": "Overrides OTC orders at Layer 3 and Engine Telegraph speed caps at Layer 4.",
                    "inheritsUp": "OTC tapers overridden divisions' theater weight (2600u..4800u) so distant buoy cappers don't cause false GENERAL_CHASE.",
                    "wiredSensors": ["localForceRatio"],
                    "missingSensors": []
                }
            ]
        },
        {
            "id": "layer-otc",
            "cls": "layer-otc",
            "badge": "Layer 2",
            "title": "Officer in Tactical Command — OTC Strategy & Battle Planner",
            "classes": "OtcAI.java · OtcBattlePlanner.java · BattlefieldFirepowerEvaluator.java",
            "downBus": [
                "<code>BattlePhase</code> (6 phases): <code>APPROACH</code>, <code>GENERAL_ENGAGEMENT</code>, <code>COORDINATED_STRIKE</code>, <code>REINFORCE_THE_LINE</code>, <code>GENERAL_CHASE</code>, <code>FIGHTING_RETIREMENT</code>",
                "<code>div.otcOrder</code> (12 <code>OtcOrderType</code>s): <code>MARCH_IN_ZONE</code>, <code>FORM_LINE</code>, <code>ENGAGE_ASSIGNED</code>, <code>FLANK</code>, <code>MARSHAL</code>, <code>EXECUTE_STRIKE</code>, <code>REINFORCE</code>, <code>HOLD_RESERVE</code>, <code>GENERAL_CHASE</code>, <code>TACTICAL_RETREAT</code>, <code>FEIGN_RETREAT_TRAP</code>",
                "<code>mainEffortDivision</code>, <code>primaryThreatEnemyDivision</code>, <code>StrikePlan</code> focusShip, <code>battleZones[]</code> (<code>OtcBattleZone</code>), <code>fleetGuideCruiseSpeed</code>, Grand Formation offsets, &amp; <code>FleetIndependentCommand</code> signals"
            ],
            "upBus": [
                "Division crisis &amp; contact telemetry (<code>localForceRatio</code>, <code>effectiveEngagementLevel</code>, <code>otcEngagedMassFraction</code>, <code>firepowerInRangeUptime</code>, <code>crossfireCordonIndex</code>, <code>mainBodyContactDeveloped</code>, <code>observedBattleZone</code>, <code>fleetRelativeRole</code>, <code>unengagedFlankDwellSec</code>)",
                "Order vetoes (<code>specOtcOrderVetoes</code>) &amp; strike consent (<code>acceptsStrikeRequest</code>)",
                "<strong>Spec 01 C2-INV-13, C2-INV-18 &amp; C2-INV-19 Wired:</strong> Symmetric Player/Allied/Enemy 3-way <code>(Own + Allied) &cap; Enemy</code> TSFC Battle Zone fields (<code>battleZoneField</code>), fleet-relative role classification (<code>fleetRelativeRole</code>), inside-out weapon-range flank stacking, anti-scout contact development, and <code>REAR_SANCTUARY</code> Rotation-in-Depth"
            ],
            "nodes": [
                {
                    "id": "otc-theater-balance",
                    "step": "L2.1",
                    "title": "OTC Theater Force Balance & Fog/Reserve Estimation",
                    "loc": anchor([
                        ("OtcAI.java", "updateOtcTheaterBalance"),
                        ("OtcAI.java", "computeTheaterCouplingWeight"),
                    ]),
                    "desc": "Computes otcEngagedMassFraction, otcTheaterFriendlyStrength, and otcForceRatio against sticky-FoW visibleEnemyFp, unspotted enemy floor, and enemyReinforcementHazard.",
                    "code": "Player-overridden & unengaged off-axis OTC divs (>2600u..4800u, effectiveEngagementLevel < 0.12) tapered when contact underway\nisShipVisibleStickyForSide(): 2.75s symmetric Fog grace prevents 1-frame flicker",
                    "inheritsDown": "Feeds otcForceRatio and otcEngagedMassFraction into Phase Machine (L2.2) and Battle Planner (L2.5).",
                    "inheritsUp": "Reads division TSFC, effectiveEngagementLevel, coreTsfRatio, and friendlyIndependentLiveFirepower.",
                    "wiredSensors": ["organizationRatio", "effectiveEngagementLevel", "otcEngagedMassFraction", "coreTsfRatio", "friendlyIndependentLiveFirepower"],
                    "missingSensors": []
                },
                {
                    "id": "otc-phase-machine",
                    "step": "L2.2",
                    "title": "6-Phase Operational State Machine, Anti-Scout Gate & Hysteresis",
                    "loc": anchor([
                        ("OtcAI.java", "evaluateOtcStrategy"),
                        ("OtcAI.java", "updateContactDevelopmentAndGuideSpeed"),
                    ]),
                    "desc": "Transitions BattlePhase with MIN_PHASE_DWELL (8s), anti-scout APPROACH hold (!mainBodyContactDeveloped vs lone Frigate scouts while unspottedEnemyReserveDemandTsf > 45%), and entry/exit hysteresis: FIGHTING_RETIREMENT -> REINFORCE_THE_LINE -> APPROACH -> GENERAL_CHASE -> COORDINATED_STRIKE -> GENERAL_ENGAGEMENT.",
                    "code": "crisis = worstLocalRatio < 0.72f || (hasShipNeedingHelp && worstLocalRatio < 0.85f)\nAPPROACH holds while !mainBodyContactDeveloped unless multi-hull / >=18 TSF / Destroyer+ contact develops\ngeneralChase = !crisis && chaseEngagementFloorMet && otcForceRatio >= chaseForceRatioReq",
                    "inheritsDown": "Sets myGroup.currentPhase, myGroup.crisisDivision, and myGroup.mainBodyContactDeveloped.",
                    "inheritsUp": "Severe crisis (worstLocalRatio < 0.45f) bypasses MIN_PHASE_DWELL immediately.",
                    "wiredSensors": ["localForceRatio", "otcEngagedMassFraction", "fleetFirepowerUptime", "fleetEngagementLevel", "currentDivisionZone", "enemyFeignedRetreatSuspicion", "mainBodyContactDeveloped", "unspottedEnemyReserveDemandTsf"],
                    "missingSensors": []
                },
                {
                    "id": "otc-grand-formation",
                    "step": "L2.3",
                    "title": "13 Grand Formations, Formation-Independent 3-Way TSFC Battle Zones & Fleet-Relative Roles",
                    "loc": anchor([
                        ("OtcAI.java", "updateFleetWideFormationGeometry"),
                        ("OtcAI.java", "synchronizeGrandFormationConsent"),
                        ("OtcAI.java", "updateFleetRelativeDivisionRoles"),
                        ("OtcAI.java", "updateOtcBattleZones"),
                        ("OtcAI.java", "splitLocalFronts"),
                        ("TsfcWarroomRenderer.java", "sectorHalfWidth"),
                        ("OtcAI.java", "isOrchestratedAdvanceActive"),
                    ]),
                    "desc": "Divorces OTC Battle Zones from Fleet-Wide Formations: evaluates the pre-allocated 32x32 3-way (Own + Allied) ∩ Enemy TSFC field intersection (battleZoneField) and fleet-relative division roles (fleetRelativeRole) symmetrically for Player, Allied AI, and Enemy OTCs (even when FleetWideFormation == NONE), while Grand Formations govern pre-contact echelon slotting and fleetGuideCruiseSpeed pacing. A continuous battleline can split into two or three sectors when different surface divisions can fight along its width. C2 brackets show the same local balances used for relief; isolated fights retain rings.",
                    "code": "updateFleetRelativeDivisionRoles() -> classifies ANVIL / LONG_RANGE_FIRE_SUPPORT / INNER_EXPLOITATION / LIGHT_SCREEN_RECON / CARRIER\nupdateOtcBattleZones() -> 32x32 (Own + Allied) ∩ Enemy TSFC smudges + marching-squares contours (dissolves empty wings)\nsplitLocalFronts() -> distinct fighting positions, one home sector per visible contact, six zones overall\nsynchronizeGrandFormationConsent() & isOrchestratedAdvanceActive() -> pre-contact echelon dressing & fleetGuideCruiseSpeed",
                    "inheritsDown": "Sets battleZoneField, battleZones[], fleetRelativeRole, assignedBattleZone, observedBattleZone, and fleetGuideCruiseSpeed.",
                    "inheritsUp": "Allied coBelligerentAlliedGroup TSFC discounts saturated wing lobes so friendly OTCs do not double-stack.",
                    "wiredSensors": ["violentContactIntensity", "engagedMassFraction", "fleetEngagementLevel", "smoothedEngagementLevel", "assignedBattleZone", "observedBattleZone", "battleZones", "battleZoneField", "fleetRelativeRole", "fleetGuideCruiseSpeed", "mainBodyContactDeveloped"],
                    "missingSensors": []
                },
                {
                    "id": "otc-fleet-maneuvers",
                    "step": "L2.4",
                    "title": "Fleet Tactical Maneuvers (Trade Space, Feigned Retreat, Line Pass)",
                    "loc": anchor([
                        ("OtcBattlePlanner.java", "evaluateAndAssignFleetTradeSpaceForTime"),
                        ("OtcBattlePlanner.java", "evaluateAndAssignFleetFeignedRetreat"),
                        ("OtcBattlePlanner.java", "assignFleetLinePassing"),
                    ]),
                    "desc": "Coordinates multi-division maneuvers: Fleet Trade Space for Time, Feigned Retreat (Stage 1 bait withdrawal -> Stage 2 ambush hammer), and Passage of Lines (healthy division interposing for a venting division).",
                    "code": "evaluateAndAssignFleetTradeSpaceForTime() -> synchronized step-back under unfavorable exchange\nevaluateAndAssignFleetFeignedRetreat() -> lures pursuing enemy into ambush hammer\nassignFleetLinePassing() -> maps venting div -> coverer in linePassCovererByDivisionId",
                    "inheritsDown": "Sets linePassCovererByDivisionId, isCoveringFriend, and feigned retreat stages.",
                    "inheritsUp": "Sets underCoverByFriend & linePassActive on venting division (honored in L3 Steps 2-3); gates feigned-retreat bait & hammer via turnAgilityRatio + forwardMobilityBurstRatio.",
                    "wiredSensors": ["firepowerExchangeRatio", "crossfireCordonIndex", "enemyFeignedRetreatSuspicion", "underCoverByFriend", "turnAgilityRatio", "forwardMobilityBurstRatio", "observedBattleZone"],
                    "missingSensors": []
                },
                {
                    "id": "otc-reinforce-reserve",
                    "step": "L2.5",
                    "title": "Crisis Reinforcement, Stray-Line Recall & Mobile Reserve",
                    "loc": anchor([
                        ("OtcBattlePlanner.java", "assignReinforcement"),
                        ("OtcBattlePlanner.java", "selectReinforcement"),
                        ("OtcBattlePlanner.java", "canShiftBattleZone"),
                        ("OtcBattlePlanner.java", "commitReinforcement"),
                        ("OtcBattlePlanner.java", "recallUnengagedStrayLineDivision"),
                        ("OtcAI.java", "selectConsentedReserveCandidate"),
                    ]),
                    "desc": "Checks pressured clashes below 0.75x at 15s using the same deliverable arrivals as C2. Recovery and bearing overlap travel; receding fronts, blocked lanes and commitments reduce credit. Marginal arrivals need to cover an established lead (C2-INV-43). Skips unreachable fights and renews viable relief without resetting the switch clock (C2-INV-39). Major crises take priority. If primary dispatch and stray recall both fail, try another reachable fight (C2-INV-47/55). With no free responder, a binding OTC can shift a division from a winning clash if the remaining line keeps a 25% advantage through 30s and support can reach the other fight within 15s. Also recalls unengaged heavy line divisions stranded >2,800u in empty space when otcEngagedMassFraction < 0.45, and releases HOLD_RESERVE when frontline gun/engagement uptime is low.",
                    "code": "selectReinforcement(): -dist*0.15 + dirTimeReach + overkillDetach + unengagedMarchBonus + kineBonus + rearDepthBonus\ncommitReinforcement(): issue one REINFORCE order for the chosen pair\nrecallUnengagedStrayLineDivision(): recalls empty-space heavy line under Positive Control & Direction\nHOLD_RESERVE released when engagedDivisionCount >= 1 && (forceRatio <= 1.15 || fleetFirepowerUptime < 0.58 || otcEngagedMassFraction < 0.48)",
                    "inheritsDown": "Issues OtcOrderType.REINFORCE or HOLD_RESERVE.",
                    "inheritsUp": "Preserves wing cruisers facing an enemy wing (dNearestEnemy <= 2500u) while recalling empty-space strays.",
                    "wiredSensors": ["crossfireCordonIndex", "fleetFirepowerUptime", "effectiveEngagementLevel", "otcEngagedMassFraction", "firepowerInRangeUptime", "friendlySpaceSupport", "netSpaceControl", "turnAgilityRatio", "forwardMobilityBurstRatio", "observedBattleZone"],
                    "missingSensors": []
                },
                {
                    "id": "otc-strike-planner",
                    "step": "L2.6",
                    "title": "Multi-Division Setpiece & Time-on-Target Strike Planner",
                    "loc": anchor([
                        ("OtcBattlePlanner.java", "tryCreateStrikePlan"),
                        ("OtcBattlePlanner.java", "runStrikePlan"),
                    ]),
                    "desc": "Plans Hammer & Anvil, Double Envelopment, Crossing the T, Echeloned Wave Breach, and Kill-Box setpieces: Stage 1 MARSHAL (ETA alignment) -> Stage 2 EXECUTE_STRIKE on a single focusShip (requiring >=0.78x surface package TSF vs healthy lines).",
                    "code": "tryCreateStrikePlan(): scores vulnerable/isolated enemy divisions & participant ETA window\nrunStrikePlan(): transitions MARSHAL -> EXECUTE_STRIKE when marshalled or already exchanging gunfire",
                    "inheritsDown": "Issues MARSHAL / EXECUTE_STRIKE and locks StrikePlan.focusShip.",
                    "inheritsUp": "Participants auto-advance out of MARSHAL if inRangeFirepowerScore > 0 || firepowerInRangeUptime >= 0.10.",
                    "wiredSensors": ["isWeakPoint", "readySkillMemberRatio", "firepowerInRangeUptime", "lastVoidstrikePackageMass", "blinkMemberCount"],
                    "missingSensors": []
                },
                {
                    "id": "otc-distribute-fire",
                    "step": "L2.7",
                    "title": "Battle-Zone Approach March, Fire Distribution & Inside-Out Weapon-Range Doubling",
                    "loc": anchor([
                        ("OtcBattlePlanner.java", "assignApproachBattleZoneMarch"),
                        ("OtcBattlePlanner.java", "distributeFire"),
                        ("OtcBattlePlanner.java", "assignDoublingSides"),
                        ("OtcBattlePlanner.java", "restackFlankEchelonIndicesByWeaponReach"),
                        ("OtcBattlePlanner.java", "assignGeneralChase"),
                        ("DivisionShipFlagDispatcher.java", "isInwardChase"),
                    ]),
                    "desc": "Issues MARCH_IN_ZONE corridor orders pre-contact, credits own + allied TSFC supply in 2D Wing Battle Zones, distributes fire via Engagement/ETA-Weighted Overkill Cap, restacks same-wing flankers inside-out by weapon reach (shorter-range INNER_EXPLOITATION at echIdx = 0 inside LONG_RANGE_FIRE_SUPPORT at echIdx = 1+), and expands General Chase to unengaged exploitation divisions when otcTheaterForceRatio >= 1.65x. An outlying, fit ship can pursue its assigned contact back inside the chase limit without a conflicting recall (C2-INV-45).",
                    "code": "engagementForContact(target): use only this OTC’s visible cluster for exposed flank choices\nselectBestRemainingForceTarget(): prefer normal scores; if all fail, use the nearest eligible visible contact (C2-INV-44)\nrestackFlankEchelonIndicesByWeaponReach(): INNER_EXPLOITATION inner echIdx = 0, LONG_RANGE_FIRE_SUPPORT outer echIdx = 1+\nassignDoublingSides() & assignGeneralChase(): releases unengaged INNER_EXPLOITATION from dissolved empty flanks",
                    "inheritsDown": "Issues MARCH_IN_ZONE, FORM_LINE, ENGAGE_ASSIGNED, inside-out FLANK orders, and FleetIndependentCommand.",
                    "inheritsUp": "Under Command by Direction, resolveOtcTarget() overrides distant (>2900u) rear targets when a frontline warship blocks <1350u.",
                    "wiredSensors": ["isWeakPoint", "organizationRatio", "convergenceScore", "effectiveEngagementLevel", "firepowerInRangeUptime", "coreTsfRatio", "engagementZoneTsf", "assignedBattleZone", "battleZones", "battleZoneField", "fleetRelativeRole", "unengagedFlankDwellSec", "mainBodyContactDeveloped", "unspottedEnemyReserveDemandTsf", "activeSpatialPrimitive", "activeOperationalGeometry", "crushedWingSide", "wolfpackCellCount", "wolfpackCellLure", "carrierGuideOrbitActive", "wolfpackCellIndex", "wolfpackLureRole", "isCrushedWingStrike", "isRefusedWingScreen"],
                    "missingSensors": []
                }
            ]
        },
        {
            "id": "layer-div",
            "cls": "layer-div",
            "badge": "Layer 3",
            "title": "Division Commander — 13-Step Intent Cascade, Channel B Voidstrike & Navigation",
            "classes": "DivisionCommanderAI.java · DivisionPlayerOrderBridge.java · DivisionFrontageAndStationPipeline.java · VoidstrikeCoordinator.java · DivisionFormationNavigator.java",
            "downBus": [
                "<code>div.currentIntent</code> (26 <code>DivisionIntentType</code>s) + <code>div.currentStrikeCraftIntent</code> (independent Channel B air-wing intent)",
                "<code>div.stationPoint</code> &rarr; <code>div.routeWaypoint</code> (out-of-contact bypass) &rarr; per-ship <code>slotPos</code> (with Double-Line Rank Relief / Cantabrian Circle)",
                "<code>focusEnemyShip</code> &amp; <code>strikeFocusEnemyShip</code>, <code>activeFormation</code>, <code>activeMovementStickiness</code> (<code>STRICT</code>/<code>BALANCED</code>/<code>LOOSE</code>/<code>FREE</code>)"
            ],
            "upBus": [
                "OTC Authority Compliance / Veto gate (<code>applyOtcOrder</code> increments <code>specOtcOrderVetoes</code> when gunfire/flux/authority vetoes fire)",
                "Peer crisis &amp; adrift/blink detection (<code>isEndangered</code> / <code>localForceRatio &lt; 0.72x</code> / <code>isShipEnginesAdriftOrCrippled</code>) triggers OTC <code>REINFORCE_THE_LINE</code> and Step 7 autonomous mutual support"
            ],
            "nodes": [
                {
                    "id": "div-step1",
                    "step": "Steps 1 & 1b",
                    "title": "Player Direct Orders & Full Assault Override",
                    "loc": anchor([
                        ("DivisionCommanderAI.java", "selectDivisionIntent"),
                    ]),
                    "desc": "Top of the 13-step priority cascade: executes Warroom Objective (ASSAULT push vs open-space CONTROL/DEFEND Contest >=420u off pad center + 430u rim-touch capper vs cautious CAPTURE standoff), Waypoint, Enemy Target, Escort, or Full Assault PRESS_HOME.",
                    "code": "Step 1: Objective / Waypoint / Enemy / Escort -> overrides OTC order\nNon-ASSAULT objective (owned or unowned) vs superior enemy -> cautious standoff / TRADE_SPACE_FOR_TIME\nContest vs padEnemy -> open-space weapon standoff (>=420u off objLoc) + applyCloseAndEngageFlags",
                    "inheritsDown": "Locks currentIntent, stationPoint, and designatedCapperShipId.",
                    "inheritsUp": "Clears div.otcOrder so OTC knows division is detached under player command.",
                    "wiredSensors": ["localForceRatio", "smoothedDangerScore", "hostileSpacePressure", "netSpaceControl"],
                    "missingSensors": []
                },
                {
                    "id": "div-step2-3",
                    "step": "Steps 2 & 3",
                    "title": "Survival Breakout, Post-Strike Retirement & High-Flux Venting",
                    "loc": anchor([
                        ("DivisionCommanderAI.java", "trySelectWithdrawalOrVentIntent"),
                        ("DivisionCommanderAI.java", "isUnderHighFluxPressure"),
                    ]),
                    "desc": "Evaluates 3-sided encirclement breakout (RUN_THE_GAUNTLET), spent torpedo/strike retirement (BREAK_OFF_AND_RETIRE), high-flux line rotation behind a friendly coverer or safeZonePoint (HAUL_OUT_TO_VENT), or kiting (TRADE_SPACE_FOR_TIME).",
                    "code": "1. 3-sided encirclement cutoff -> RUN_THE_GAUNTLET\n2. Strike window/ammo spent -> BREAK_OFF_AND_RETIRE\n3. High flux under threat -> HAUL_OUT_TO_VENT (behind coverer / safeZonePoint)\n4. Local overmatch + firepowerExchangeRatio < 0.72 -> TRADE_SPACE_FOR_TIME",
                    "inheritsDown": "Routes division to safe haul-out / trade-space vector.",
                    "inheritsUp": "Marks coverer.isCoveringFriend = true; honors underCoverByFriend line-pass withdrawal and checks KILL_ZONE + incomingAlphaThreat + smoothedDangerScore + netSpaceControl.",
                    "wiredSensors": ["crossfireCordonIndex", "firepowerExchangeRatio", "localForceRatio", "firepowerInRangeUptime", "incomingAlphaThreat", "smoothedDangerScore", "incomingShortDotThreat", "currentDivisionZone", "underCoverByFriend", "netSpaceControl", "friendlySpaceSupport"],
                    "missingSensors": []
                },
                {
                    "id": "div-step3b-4",
                    "step": "Steps 3b & 4",
                    "title": "Endgame Mop-Up, Battle-Zone March & OTC Authority / Veto Gate",
                    "loc": anchor([
                        ("DivisionCommanderAI.java", "applyOtcOrder"),
                        ("DivisionCommanderAI.java", "evaluateAndUpdateDivisionEngineTelegraph"),
                        ("OtcAI.java", "isEndgameMopUpActive"),
                    ]),
                    "desc": "Step 3b forces GIVE_GENERAL_CHASE during Endgame Mop-Up (>=4.0x entry / >=3.4x chase-hold TSFC, <=20%..26% enemy share, 0 enemy reserves). Step 4 executes MARCH_IN_ZONE approach corridors (monotonic forward station + echelonOvershootS Engine Telegraph step-down) and filters div.otcOrder through OtcAuthority and tactical vetoes.",
                    "code": "MARCH_IN_ZONE -> monotonic forward corridor march along assignedBattleZone (0 post-deploy reverse)\nMARSHAL / HOLD_RESERVE vetoed when inRangeFirepowerScore > 0 || firepowerInRangeUptime >= 0.10 || effectiveEngagementLevel >= 0.16\nENGAGE_ASSIGNED honored ONLY under Positive Control — under Direction sets targetEnemy with frontline-blocker guard!",
                    "inheritsDown": "Commits OTC intent & station, or falls through to Steps 5-13 with resolveOtcTarget().",
                    "inheritsUp": "Increments specOtcOrderVetoes on veto.",
                    "wiredSensors": ["fleetFirepowerUptime", "otcEngagedMassFraction", "firepowerInRangeUptime", "effectiveEngagementLevel", "crossfireCordonIndex", "assignedBattleZone", "mainBodyContactDeveloped"],
                    "missingSensors": []
                },
                {
                    "id": "div-step5-8",
                    "step": "Steps 5–8",
                    "title": "Autonomous Objectives, Reserve Hold, Peer Relief & Out-of-Contact Cohesion",
                    "loc": anchor([
                        ("DivisionPlayerOrderBridge.java", "canDivisionAutonomouslyCaptureObjective"),
                    ]),
                    "desc": "(5) Unstationed light/flank divisions capture uncontested objectives; (6) Reserve divisions hold reserveStation; (7) Healthy divisions autonomously reinforce endangered or adrift-member peers (<0.72x); (8) Spread divisions reform (CLOSE_UP) strictly out of contact.",
                    "code": "Step 5: canDivisionAutonomouslyCaptureObjective() -> TAKE_AND_HOLD\nStep 6: RESERVE awaiting call-up -> HOLD_IN_RESERVE\nStep 7: endangeredFriendlyDiv != null -> REINFORCE_DIVISION\nStep 8: stationKeepingRatio > 1.48 && outOfEnemyContact -> CLOSE_UP",
                    "inheritsDown": "Sets TAKE_AND_HOLD, HOLD_IN_RESERVE, REINFORCE_DIVISION, or CLOSE_UP.",
                    "inheritsUp": "Provides decentralized mutual support when OTC is disrupted or non-binding.",
                    "wiredSensors": ["localForceRatio", "fleetEngagementLevel", "coreTsfRatio", "friendlySpaceSupport", "netSpaceControl"],
                    "missingSensors": []
                },
                {
                    "id": "div-step9-13",
                    "step": "Steps 9–13",
                    "title": "Opening / Main Mission Execution, Pocket Horizon & TSF Overmatch",
                    "loc": anchor([
                        ("DivisionCommanderAI.java", "trySelectCarrierMissionIntent"),
                        ("DivisionCommanderAI.java", "trySelectCombatMissionIntent"),
                        ("DivisionCommanderAI.java", "selectFallbackTacticalIntent"),
                    ]),
                    "desc": "Runs Opening Mission (0..45s) or Main Mission (Line Battle, Standoff, Flank, ToT Strike, Screening, Scouting, Martyrdom), gates PRESS_HOME and pocket entry on isPursuitIntoEnemySpacePermissible (C2-INV-16) and adrift-core retention (C2-INV-17), and responds to TSF Overmatch.",
                    "code": "findBestEnemyDivisionFor() -> penalizes computeEnemyScreeningPocketDepth salient baits\nPRESS_HOME gated on isPursuitIntoEnemySpacePermissible() && !hasAdriftCoreMember\nshouldStandOffDueToTsfOvermatch() -> STANDOFF / TRADE_SPACE / WORK_FLANK when TSF ratio unfavorable",
                    "inheritsDown": "Commits combat intent & standoff/flank/screen station.",
                    "inheritsUp": "Includes sibling divisions targeting the same enemy in TSF ratio.",
                    "wiredSensors": ["readySkillMemberRatio", "enemyFeignedRetreatSuspicion", "turnAgilityRatio", "forwardMobilityBurstRatio", "blinkMemberCount"],
                    "missingSensors": []
                },
                {
                    "id": "div-voidstrike",
                    "step": "Channel B",
                    "title": "Parallel Strike-Craft Channel & 6-Stage Voidstrike Pipeline",
                    "loc": anchor([
                        ("DivisionCommanderAI.java", "evaluateDivisionStrikeCraftChannel"),
                        ("VoidstrikeCoordinator.java", "updateDivisionVoidstrikeStaging"),
                    ]),
                    "desc": "Independent air-wing decision channel for carriers & battlecarriers: Adaptive CAP Reserve umbrella, FoW search sweeps, anti-AA dogleg skirting (computeAntiAaEvasionWaypoint), and roster-locked 6-stage Voidstrike (Regroup -> Marshal Orbit -> Package Approach -> Terminal AoA/Gunnery -> Egress).",
                    "code": "Stage 0: Regroup & Deck Ready -> Stage 1: Marshal Orbit -> Stage 2: Roster-Locked Package Push\nStage 3: Anti-AA Dogleg + Terminal Gunnery (PRECISION vs AREA_SATURATION under dense flak) -> Stage 4: Egress",
                    "inheritsDown": "Controls carrier fighter target flags, pull-back state, and 60 Hz Wing-Leader fly-through carrots (0 wingman steer / 0 braking).",
                    "inheritsUp": "Populates lastVoidstrikePackageMass & lastVoidstrikeEffectiveSpeed.",
                    "wiredSensors": ["lastVoidstrikePackageMass", "incomingPdThreat", "incomingHybridThreat"],
                    "missingSensors": []
                },
                {
                    "id": "div-navigator",
                    "step": "Spatial Nav",
                    "title": "Station Modifiers, Zero-Uptime Flank Contraction, Route Bypass & Double-Line Slots",
                    "loc": anchor([
                        ("DivisionFrontageAndStationPipeline.java", "refreshStationPoint"),
                        ("OpeningDiscipline.java", "project"),
                        ("DivisionFrontageAndStationPipeline.java", "negotiateDivisionFrontage"),
                        ("DivisionFormationNavigator.java", "computeStandoffStation"),
                        ("DivisionFormationNavigator.java", "computeFlankStation"),
                        ("DivisionFormationNavigator.java", "computeOutOfContactRoutePoint"),
                        ("DivisionFormationNavigator.java", "resolveDoubleLineReliefSlots"),
                    ]),
                    "desc": "During the opening, a division can keep moving laterally while delaying an exposed flank until friendly guns can bear on the same contact. This applies even when the OTC cannot position that division (C2-INV-48). Pre-samples evaluatePoint + computeEnemyScreeningPocketDepth at standoff stations to clamp onto the outer lip of concave L/U pockets (C2-INV-16), negotiates peer firing lanes & frontage slots (negotiateDivisionFrontage), contracts zero-uptime flank stations inward toward 0.80x weapon reach and live TSFC seam peaks when unengagedFlankDwellSec > 2.5s (C2-INV-19), interposes screens on rear-blink / adrift threats (C2-INV-17), and assigns Double-Line Rank Relief slots.",
                    "code": "computeStandoffStation(): pre-samples cordonIndex & pocketDepth to clamp outside concave salients\ncomputeFlankStation(): contracts flankRadius -> 0.80x weaponReach + clamps spawn-gate pushout as unengagedFlankDwellSec rises\nassignDoubleLineReliefSlots(): front engagementZoneShipCount vs rear safeZoneShipCount relief rank",
                    "inheritsDown": "Outputs per-ship world slotPos and formation heading.",
                    "inheritsUp": "On-station gate (holdingNearFlankStation && detachedStragglerIds.isEmpty()) preserves wide out-of-contact sweeps while pulling parked idle flankers into gun range.",
                    "wiredSensors": ["hostileSpacePressure", "engagementZoneTsf", "safeZonePoint", "convergenceFocalPoint", "unengagedFlankDwellSec", "fleetRelativeRole", "battleZones", "activeNegationVetoTag", "fireSectorDeconflictDeg"],
                    "missingSensors": []
                }
            ]
        },
        {
            "id": "layer-cap",
            "cls": "layer-cap",
            "badge": "Layer 4",
            "title": "Ship Captain Wrapper & Synchronized System Coordinator (60 Hz)",
            "classes": "ShipCaptainAI.java · ShipSystemCoordinator.java · DivisionShipFlagDispatcher.java · DivisionCommanderAI.java · ObfuscatedBytecodeBridge.java",
            "downBus": [
                "Pre-Advance <code>ShipAIConfig</code> + Naval Engine Order Telegraph speed cap (<code>1/3</code>, <code>1/2</code>, <code>FULL</code>, <code>FLANK</code>) + anti-blink <code>FACING_OVERRIDE</code> bow/broadside bearing",
                "<code>ShipwideAIFlags</code> + inner <code>BasicShipAI</code> target override (<code>ObfuscatedBytecodeBridge</code>) + Wingman <code>Clear-My-Six</code> focus",
                "Post-Advance Captain's Conn direct <code>ShipCommand</code> overrides (Newtonian braking, overshoot veto, anti-suicide vent lockout, 4x-speed torpedo defense, 60 Hz autofire rescue, 60 Hz pocket/pursuit captain veto)"
            ],
            "upBus": [
                "Personal crisis &amp; engine-flameout detection (<code>isShipEnginesAdriftOrCrippled</code>) sets <code>div.hasShipNeedingHelp</code> &amp; pulls healthy divisionmates onto the interposing cover chord",
                "<code>detachedStragglerIds</code> retains adrift hulls inside the core cluster while routing distant stragglers around enemies back to the flagship"
            ],
            "nodes": [
                {
                    "id": "cap-crisis-straggler",
                    "step": "L4.1",
                    "title": "Personal Crisis Extraction, Adrift FRONT-Shield Protection & Sister Chord Cover",
                    "loc": anchor([
                        ("DivisionShipFlagDispatcher.java", "applyDivisionFlagsToShips"),
                        ("DivisionShipFlagDispatcher.java", "applyZoneVentingAndRankReliefFlags"),
                        ("DivisionShipFlagDispatcher.java", "isShipInPersonalCrisis"),
                        ("ShipCaptainAI.java", "isSurvivalBreakOffActive"),
                    ]),
                    "desc": "Detects personal flux/hull crises and engine flameouts (isShipEnginesAdriftOrCrippled: isFlamedOut() || disabled >= 50%), retains adrift hulls in the Core Cluster, forbids suicidal tail-turn RUN_QUICKLY sprints on slow-turn ShieldType.FRONT or adrift hulls (keeping MANEUVER_TARGET + FACING_OVERRIDE on the threat while backing out to safeZonePoint), and anchors healthy sister ships on the interposing shield-cover chord.",
                    "code": "Omni/fast hull extraction -> MOVEMENT_DEST(safeZonePoint) + RUN_QUICKLY + KEEP_SHIELDS_ON\nSlow FRONT-shield or adrift hull -> backs out with MANEUVER_TARGET + FACING_OVERRIDE on threat (0 tail-turn)\nHealthy sister ships -> camp interposing line-of-fire chord (anchorStationOnAdriftCoreMember)",
                    "inheritsDown": "Overrides normal slot flags for extracting, adrift, and covering ships.",
                    "inheritsUp": "Raises div.hasShipNeedingHelp for Layer 2 & Layer 3 relief.",
                    "wiredSensors": ["hostileSpacePressure", "incomingAlphaThreat", "smoothedDangerScore", "safeZonePoint"],
                    "missingSensors": []
                },
                {
                    "id": "cap-systems",
                    "step": "L4.2",
                    "title": "Synchronized Ship Systems & 2-Stage Lance / Ram Coordinator",
                    "loc": anchor([
                        ("ShipSystemCoordinator.java", "updateDivisionSkillManeuverState"),
                        ("ShipSystemCoordinator.java", "advanceEveryFrame"),
                        ("ShipSystemCoordinator.java", "computeDivisionRamTargetAssignments"),
                    ]),
                    "desc": "Coordinates 2-Stage Synchronized Lance Charges (Stage 1 bow alignment -> Stage 2 simultaneous burn), deconflicts rammer targets, triggers offensive weapon amplifiers & escape systems, and cuts toggle-drives before friendly collisions or overshoots.",
                    "code": "Stage 1 dress & bow alignment -> Stage 2 simultaneous USE_SYSTEM charge\nmanageActiveLinearDrive(): cuts Burn Drive / Plasma Burn on friendly ray/TCPA hazard or target overshoot",
                    "inheritsDown": "Issues or blocks ShipCommand.USE_SYSTEM at 60 Hz.",
                    "inheritsUp": "Updates readySkillMemberRatio, offensiveAmpMemberCount, and blinkMemberCount.",
                    "wiredSensors": ["readySkillMemberRatio", "offensiveAmpMemberCount", "blinkMemberCount", "forwardMobilityBurstRatio"],
                    "missingSensors": []
                },
                {
                    "id": "cap-intent-flags",
                    "step": "L4.3",
                    "title": "Intent-to-AIFlags Translator, Pocket Discipline & Clear-My-Six Focus",
                    "loc": anchor([
                        ("DivisionShipFlagDispatcher.java", "applyIntentFlagsToShip"),
                        ("DivisionShipFlagDispatcher.java", "updateDivisionConcentratedFocusTarget"),
                        ("DivisionShipFlagDispatcher.java", "hasGunLane"),
                        ("DivisionShipFlagDispatcher.java", "hasReadySalvoPair"),
                        ("DivisionShipFlagDispatcher.java", "clearMaskedBattery"),
                        ("DivisionShipFlagDispatcher.java", "resolveShipAntiBlinkFocusOverride"),
                        ("DivisionShipFlagDispatcher.java", "applyBasicShipAiTargetOverride"),
                    ]),
                    "desc": "Division gunlines distinguish available firing lanes from reach after maneuver. Two clear guns on separate ships favor a common target without overriding direct orders (C2-INV-49). Ready light ships favor a common opening target when predicted missile arrivals overlap, without withholding fire (C2-INV-52). A masked line ship may sidestep if the route is clear and the projected firing lane opens, allowing extra clearance for a retiring ship (C2-INV-51). Maps all 26 division intents into ShipwideAIFlags, enforces hull-size-agnostic DO_NOT_PURSUE pocket discipline when isPursuitIntoEnemySpacePermissible is false (C2-INV-16), and runs Wingman 'Clear-My-Six' anti-blink cross-cover (resolveShipAntiBlinkFocusOverride, C2-INV-17) so adjacent line ships snap fire onto blinkers behind a neighbor's unshielded stern.",
                    "code": "!isPursuitIntoEnemySpacePermissible -> keeps DO_NOT_PURSUE on Capitals/BCs/Cruisers & clears target lock >1.03x reach\nresolveShipAntiBlinkFocusOverride() -> wingman snaps target lock onto blinker inside neighbor's unshielded stern cone",
                    "inheritsDown": "Feeds ShipwideAIFlags & per-ship target override into BasicShipAI.",
                    "inheritsUp": "Writes div.inIndividualCombatMovementMode.",
                    "wiredSensors": ["incomingPdThreat", "incomingHybridThreat"],
                    "missingSensors": []
                },
                {
                    "id": "cap-pre-advance",
                    "step": "L4.4",
                    "title": "ShipCaptainAI Pre-Advance: Engine Telegraph, Fleet Guide Pacing & Stern Bearing",
                    "loc": anchor([
                        ("ShipCaptainAI.java", "advance"),
                        ("OmegaOtc.java", "resolve"),
                        ("OmegaOtc.java", "plan"),
                        ("OmegaOtc.java", "steer"),
                        ("SpecialOtc.java", "prey"),
                        ("ShipCaptainAI.java", "applyEngineTelegraphToShip"),
                        ("ShipCaptainAI.java", "applyEngineTelegraphPostAdvanceTrim"),
                        ("ShipCaptainAI.java", "applyCombatBearingDiscipline"),
                        ("CombatPhysicsProfile.java", "evaluateLiveDirectFireThreat"),
                    ]),
                    "desc": "Transcendent OTC: a screened flanker or fragment hunts independently. At half hull even the holder closes on prey unless flux is critical. Wounded Dwellers share a target but retain native steering. Runs immediately BEFORE delegate.advance(dt): applies Naval Engine Telegraph speed cap (1/3, 1/2, FULL, FLANK) + Fleet Guide cruise speed pacing (fleetGuideCruiseSpeed during Orchestrated Advance with Zero-Flux Speed Boost preserved), sets burnDriveIgnoreEnemies, and enforces zero-trig anti-blink FACING_OVERRIDE.",
                    "code": "applyEngineTelegraphToShip() -> governs maxSpeed + paces FLANK to fleetGuideCruiseSpeed (ZFSB intact)\napplyCombatBearingDiscipline() + evaluateLiveDirectFireThreat() -> pivots FRONT shield onto close rear-engine blinkers",
                    "inheritsDown": "Shapes stats, config, and facing flags seen by BasicShipAI.",
                    "inheritsUp": "Preserves outer ShipCaptainAI wrapper if inner AI swaps sub-delegates.",
                    "wiredSensors": ["turnAgilityRatio", "fleetGuideCruiseSpeed", "mainBodyContactDeveloped"],
                    "missingSensors": []
                },
                {
                    "id": "cap-post-advance",
                    "step": "L4.5",
                    "title": "ShipCaptainAI Post-Advance Conn: Braking, Vent, Salvo, Pocket Veto & Survival Horizon",
                    "loc": anchor([
                        ("ShipCaptainAI.java", "applyCaptainConnPostAdvance"),
                        ("ShipCaptainAI.java", "applyFormationStrafeAndBearingConn"),
                        ("ShipCaptainAI.java", "arrestWrongWayRejoin"),
                        ("OpeningDiscipline.java", "trim"),
                        ("ShipCaptainAI.java", "formationSupport"),
                        ("ShipCaptainAI.java", "applyPocketAndPursuitCaptainVeto"),
                        ("ShipCaptainAI.java", "applySurvivalHorizonBreakOff"),
                        ("ShipCaptainAI.java", "applyStationSlotNewtonianBraking"),
                        ("ShipCaptainAI.java", "applySurvivalAndVentDiscipline"),
                        ("ShipCaptainAI.java", "applyIncomingOrdnanceDefense"),
                        ("CombatPhysicsProfile.java", "hasNeighborPdWindow"),
                        ("ShipCaptainAI.java", "assistBroadsideContact"),
                        ("ShipCaptainAI.java", "assistCombatStation"),
                    ]),
                    "desc": "Under fire, a healthy gunship in line abreast may strafe or back toward its slot if traffic and gun arcs permit. Adjusting station reports a recent helm request, not relief or arrival (C2-INV-57). An exposed lead ship can ease forward thrust while its division catches up. Station thrust yields to opening and head-on missile braking independently of lateral evasion. Player and emergency steering take priority (C2-INV-48/54). Light ships yield station corrections to a missile dodge and check actual allied PD arcs, tracking and time to intercept before easing a light guided-round response (C2-INV-52). An omni-shielded gunship may turn to present a working broadside at a visible shared target; defensive maneuver and ready bow salvos take priority (C2-INV-51). A detached pursuer reversing away from a clear forward rejoin waypoint can brake outside combat. At visible contact Convergence keeps a supported formation, eases to lateral correction as neighbors separate, then yields to ship AI. Carrier pairs need no wing lock. Assembly, reserve and strike marshaling keep formation steering (C2-INV-40/41). Safety and objective controls remain active. Runs immediately AFTER delegate.advance(dt) and BEFORE Ship.advance drains ship.commands: intercepts and overrides dangerous vanilla helm/vent/lunge commands across the captaincy disciplines (including 1.0x Vanilla pocket-entry veto), and breaks a ship off when its measured time to death falls below its officer's multiple of the time it needs to get clear (C2-INV-16).",
                    "code": "1. Objective & Slot Newtonian Braking (v^2 / 2a stopping horizon)\n2. Mobility System Overshoot Veto & Post-Burn Damping\n3. Range-Scaled Anti-Suicide Vent Veto (blockCommandForOneFrame(VENT_FLUX))\n4. Active Incoming-Salvo Defense (4x-Speed Torpedo Vent Lockout & Shield/Damper Reflex)\n5. 60 Hz Autofire Inflated-Sphere Rescue & Beam Flux Discipline\n6. 60 Hz Pocket & Pursuit Captain Veto (applyPocketAndPursuitCaptainVeto: blocks lunge USE_SYSTEM & ACCELERATE into non-permissible pockets)\n7. Survival Horizon Break-Off (applySurvivalHorizonBreakOff: T_death from 1 s intake EMAs vs T_escape from envelope depth, braking & speed; x2.60 Timid/Cautious .. x0.80 Reckless; 2.5 s latch -> BACK_OFF + FLANK bell + division crisis extraction)",
                    "inheritsDown": "Produces final sanitized ShipCommand queue for engine physics.",
                    "inheritsUp": "Maintains 60 Hz per-ship safety floor independent of C2 tick rate.",
                    "wiredSensors": [],
                    "missingSensors": []
                }
            ]
        },
        {
            "id": "layer-basic",
            "cls": "layer-basic",
            "badge": "Layer 5",
            "title": "Basic Ship AI Delegate & Vanilla Combat Engine Physics",
            "classes": "BasicShipAI (Vanilla / AI Tweaks Delegate) · ShipwideAIFlags · ShipCommand · CombatEngineAPI",
            "downBus": [],
            "upBus": [],
            "nodes": [
                {
                    "id": "basic-delegate",
                    "step": "L5.1",
                    "title": "Underlying ShipAIPlugin.advance(dt) & Physics Integration",
                    "loc": anchor([
                        ("ShipCaptainAI.java", "advance"),
                        ("DivisionShipFlagDispatcher.java", "applyBasicShipAiTargetOverride"),
                        ("ObfuscatedBytecodeBridge.java", "resolveClassOrMethodReturn"),
                    ]),
                    "desc": "Executes vanilla BasicShipAI (or third-party ShipAIPlugin like AI Tweaks) with ship.setShipAI(delegate) temporarily exposed so vanilla's `this.ship.getAI() == this` invariant and internal maneuvers execute natively, then restores ShipCaptainAI.",
                    "code": "Inputs: ShipwideAIFlags + MethodHandles/bytecode-bridge target override (0 java.lang.reflect) + ShipAIConfig\nOutputs: raw ShipCommand queue -> filtered by L4.5 Post-Advance Conn -> integrated by CombatEngineAPI",
                    "inheritsDown": "Drives thrusters, turrets, shields, flux vents, and weapon fire in Starsector's combat engine.",
                    "inheritsUp": "Next frame's hull positions, velocities, flux, cooldowns, and Fog visibility feed back into Layer 0/2/3 sensors.",
                    "wiredSensors": [],
                    "missingSensors": []
                }
            ]
        }
    ]



TSFC_FIELD_DOMAINS: dict[str, str] = {
    # Time (T)
    "weightedTimeSpeed": "T",
    "turnAgilityRatio": "T",
    "forwardMobilityBurstRatio": "T",
    "freeTimeRadius": "T",
    "engagementLevel": "T",
    "timeFreedomFactor": "T",
    "effectiveTimeRadius": "T",
    "directionalEngagement": "T",
    "directionalTimeRadii": "T",
    "directionalTimeInitialized": "T",
    "prevFreeTimeRadius": "T",
    "prevEffectiveTimeRadius": "T",
    "prevEngagementLevel": "T",
    "prevDirectionalTimeRadii": "T",
    "closingSpeedToEnemy": "T",
    "lastVoidstrikeEffectiveSpeed": "T",
    "lastVoidstrikeApproachTimeoutSec": "T",
    "lastVoidstrikePassTimeoutSec": "T",
    "otcEngagedMassFraction": "T",
    "effectiveEngagementLevel": "T",
    "fleetEngagementLevel": "T",
    "smoothedEngagementLevel": "T",
    "violentContactIntensity": "T",
    "engagedTsfMass": "T",
    "engagedMassFraction": "T",
    "engagedDivisionCount": "T",
    "mainEffortEngaged": "T",
    "fleetGuideCruiseSpeed": "T",
    "mainBodyContactDeveloped": "T",
    # Spec 01 C2-INV-21: battle-line echelon anchor, front clamp & slew-limited battle-zone axis
    "echelonEnemyCog": "S",
    "echelonEnemyCogTime": "T",
    "echelonFrontGap": "S",
    "echelonFrontClampOffset": "S",
    "echelonFrontClampTime": "T",
    "battleZoneAxisX": "S",
    "battleZoneAxisY": "S",
    "battleZoneAxisInitialized": "S",
    "battleZoneAxisLastTime": "T",
    # Space (S)
    "spaceInnerRadius": "S",
    "spaceDominatedRadius": "S",
    "spacePotentialRadius": "S",
    "spaceDominanceWeight": "S",
    "friendlySpaceSupport": "S",
    "hostileSpacePressure": "S",
    "netSpaceControl": "S",
    "isStrongpoint": "S",
    "isWeakPoint": "S",
    "directionalSpaceInnerRadii": "S",
    "directionalSpaceDominatedRadii": "S",
    "directionalSpacePotentialRadii": "S",
    "directionalSpaceInitialized": "S",
    "prevSpaceInnerRadius": "S",
    "prevSpaceDominatedRadius": "S",
    "prevSpacePotentialRadius": "S",
    "prevSpaceDominanceWeight": "S",
    "prevDirectionalSpaceInnerRadii": "S",
    "prevDirectionalSpaceDominatedRadii": "S",
    "prevDirectionalSpacePotentialRadii": "S",
    "edgeProximityPinch": "S",
    "currentDivisionZone": "S",
    "shipZoneTypeByShipId": "S",
    "shipRankStateByShipId": "S",
    "assignedReliefSlotByShipId": "S",
    "inDoubleLineRelief": "S",
    "strikeZoneShipCount": "S",
    "engagementZoneShipCount": "S",
    "safeZoneShipCount": "S",
    "engagementZoneTsf": "S",
    "reliefRankDepth": "S",
    "safeZonePoint": "S",
    "depthFormationMode": "S",
    "activeZoneRegime": "C",
    "zoneCurvature": "S",
    "strikeRange": "F",
    "strikeFirepowerGainRatio": "F",
    "strikeTimeAdvantageScore": "C",
    "spaceOffsetVector": "S",
    "fleetSpaceOffsetVector": "S",
    "fleetSafeCorridorCenter": "S",
    "fleetEngagementZoneCenter": "S",
    "enemyReinforcementHazard": "S",
    "enemyUndeployedReserveCount": "S",
    "enemyUndeployedReserveTsf": "S",
    "enemySpawnGateCenter": "S",
    "enemySpawnCorridorHalfWidth": "S",
    "enemySpawnCorridorDepth": "S",
    "inEnemyReinforcementHazard": "S",
    "anvilDurability": "S",
    "maxAnvilDurability": "S",
    "totalEffectiveHp": "S",
    "maxEffectiveHp": "S",
    "effectiveHpRatio": "S",
    "shieldedActiveDefenseShare": "S",
    "armorExposedDefenseShare": "S",
    "spreadRadius": "S",
    "stationKeepingRadius": "S",
    "stationKeepingRatio": "S",
    "formationSupport": "S",
    "formationSupportTime": "T",
    "coreTsfRatio": "S",
    "assignedBattleZone": "S",
    "observedBattleZone": "S",
    "battleZones": "S",
    "battleZoneField": "C",
    "lastActiveTime": "T",
    "hasHistory": "T",
    "lastHadEnemyGroup": "S",
    "prevMinX": "S",
    "prevMinY": "S",
    "prevStepX": "S",
    "prevStepY": "S",
    "prevEvalTime": "T",
    "prevClashField": "C",
    "prevSeamPortField": "C",
    "prevSeamStbdField": "C",
    "prevScreenField": "C",
    "prevSanctuaryField": "C",
    "prevBalanceField": "C",
    "coBelligerentAlliedGroup": "C",
    "fleetRelativeRole": "C",
    "unengagedFlankDwellSec": "T",
    "lastFlankDwellUpdateTime": "T",
    "activeSpatialPrimitive": "C",
    "activeOperationalGeometry": "C",
    "crushedWingSide": "C",
    "wolfpackCellCount": "C",
    "wolfpackCellCentroids": "S",
    "wolfpackCellTargetPoints": "S",
    "wolfpackCellLure": "C",
    "carrierGuideOrbitActive": "C",
    "carrierGuideOrbitTarget": "S",
    "carrierBreakwaterCenter": "S",
    "carrierBreakwaterRadius": "S",
    "carrierBreakwaterHeadingDeg": "S",
    "wolfpackCellIndex": "C",
    "wolfpackLureRole": "C",
    "isCrushedWingStrike": "C",
    "isRefusedWingScreen": "C",
    "activeNegationVetoTag": "C",
    "negationVetoTarget": "S",
    "fireSectorDeconflictDeg": "C",
    "claimedSectorInnerRadius": "S",
    "claimedSectorOuterRadius": "S",
    "frontageSlotBearingDeg": "S",
    "frontageExtensionCount": "S",
    "preferredConvergenceBearingDeg": "C",
    "lastIntentSource": "C",
    # Firepower (F)
    "liveFirepowerScore": "F",
    "maxFirepowerScore": "F",
    "weaponReadinessRatio": "F",
    "inRangeFirepowerScore": "F",
    "firepowerInRangeUptime": "F",
    "incomingInRangeFirepower": "F",
    "firepowerExchangeRatio": "F",
    "fleetLiveFirepower": "F",
    "fleetInRangeFirepower": "F",
    "fleetFirepowerUptime": "F",
    "incomingAlphaThreat": "F",
    "incomingShortDotThreat": "F",
    "incomingSustainedDotThreat": "F",
    "incomingPdThreat": "F",
    "incomingHybridThreat": "F",
    "crossfireCordonIndex": "F",
    "prevCrossfireCordonIndex": "F",
    "smoothedDangerScore": "F",
    "antiShieldFirepowerRatio": "F",
    "antiArmorFirepowerRatio": "F",
    "magazineReloadingRatio": "F",
    "directionalFirepowerRadii": "F",
    "prevDirectionalFirepowerRadii": "F",
    "activeWeaponFiringRatio": "F",
    "lastVoidstrikePackageMass": "F",
    "friendlyIndependentLiveFirepower": "F",
    "usableStrikeAmmoCount": "F",
    "medianMainBatteryRange": "F",
    "minMainBatteryRange": "F",
    "avgEngageRange": "F",
    # Convergence & TSF Synthesis (C)
    "useConvergence": "C",
    "forceConvergenceOverride": "C",
    "convergenceScore": "C",
    "prevConvergenceScore": "C",
    "convergenceFocalPoint": "C",
    "prevConvergenceFocalPoint": "C",
    "convergenceEnvelopeRadius": "C",
    "prevConvergenceEnvelopeRadius": "C",
    "convergenceMinCardinalRadius": "C",
    "prevConvergenceMinCardinalRadius": "C",
    "directionalConvergenceRadii": "C",
    "prevDirectionalConvergenceRadii": "C",
    "directionalConvergenceInitialized": "C",
    "tsfCombatPower": "C",
    "targetTsfRatio": "C",
    "localForceRatio": "C",
    "localFriendlyStrength": "C",
    "localEnemyStrength": "C",
    "totalFriendlyStrength": "C",
    "totalEnemyStrength": "C",
    "forceRatio": "C",
    "otcCommandedStrength": "C",
    "otcTheaterFriendlyStrength": "C",
    "otcTheaterForceRatio": "C",
    "committedFriendlyTsfAgainst": "C",
    "overkillCapTsf": "C",
    "isOverkilled": "C",
    "enemyCenterOfGravity": "C",
    "hasEnemyCenterOfGravity": "C",
    "enemyFeignedRetreatSuspicion": "C",
    "unspottedEnemyReserveDemandTsf": "C",
}


def build_method_enclosing_map(lines: list[str]) -> dict[int, str]:
    cur_method = "<class>"
    mmap: dict[int, str] = {}
    pat = re.compile(
        r"^\s*(?:(?:public|private|protected|static|final|synchronized)\s+)*"
        r"(?!(?:return|throw|else|case|new|if|for|while|switch|catch)\b)[\w<>\[\],\.\?]+\s+(\w+)\s*\("
    )
    for idx, line in enumerate(lines, 1):
        s = line.strip()
        if not s.startswith("//") and not s.startswith("*"):
            m = pat.match(line)
            if m:
                cur_method = m.group(1)
        mmap[idx] = cur_method
    return mmap


def scan_tsfc_operators(sources: dict[str, list[str]], missing_anchors: list[str]) -> list[dict]:
    ai_set = set(AI_DECISION_FILES)
    mmaps = {fn: build_method_enclosing_map(lines) for fn, lines in sources.items()}

    operator_specs = [
        (
            "computeEffectiveShipCombatPower",
            "BattlefieldFirepowerEvaluator.java",
            ["T", "S", "F", "C"],
            "Shared TSF Mass",
            "sqrt(F * S) * T * crippledMod — Zero-DP Lanchester ship combat power combining live weapon/wing lethality, EHP * reach, and ungoverned speed.",
            ["otc-theater-balance", "otc-phase-machine", "p-warroom-orders", "div-step1", "div-step2-3"],
        ),
        (
            "evaluateLocalForceRatioViaGrid",
            "OtcAI.java",
            ["T", "S", "F", "C"],
            "Local TSF Crisis",
            "2,300u spatial grid ratio around div.centroid weighting computeEffectiveShipCombatPower by distance, discounting venting/overloaded allies (0.30x-0.35x), folding in hostile fighters net of CAP, and subtracting spawn-corridor hazard.",
            ["otc-phase-machine", "otc-reinforce-reserve", "div-step2-3", "div-step5-8", "div-step9-13"],
        ),
        (
            "evaluateTsfEngagementRatio",
            "BattlefieldFirepowerEvaluator.java",
            ["T", "S", "F", "C"],
            "Pairwise TSF Duel",
            "(myTsf * dmgMatchup + siblingCommittedTsf) / (enemyVisTsf * bearingMod) * transitFactor * dirTimeAdv * spawnGatePenalty — gates frontal dives, doubling, chase, and standoff.",
            ["otc-phase-machine", "otc-strike-planner", "otc-distribute-fire", "div-step9-13"],
        ),
        (
            "computeHumanDirectionalSeamBonus",
            "BattlefieldFirepowerEvaluator.java",
            ["T", "S"],
            "Human Target Seam",
            "Combines 24-spoke getDirectionalTimeRadius reachability with Space isWeakPoint bonus / isStrongpoint penalty (TSF-scaled for battleline divisions so Capitals do not chase light screens).",
            ["otc-distribute-fire", "div-step9-13"],
        ),
        (
            "computeConvergenceTargetScore",
            "BattlefieldFirepowerEvaluator.java",
            ["T", "S", "F", "C"],
            "Convergence OTC Target",
            "baseValue * enemyPinnedBonus * seamVulnerability * fluxCollapseMult * pincerSynergy(delta-tau + 55-125 deg crossfire) * reachabilityGate * skirmisherScreenMult.",
            ["p-otc-succession", "otc-distribute-fire", "div-step9-13"],
        ),
        (
            "optimizeStationAlongArc",
            "BattlefieldFirepowerEvaluator.java",
            ["T", "S", "F"],
            "Human Station Arc",
            "Samples candidate standoff/flank stations around target: +1.15*blindSpot + 0.85*evaluateNetSpaceControlAtPoint + 0.12*friendlyShortDot + edgeScore - 0.55*effectiveDanger - 520*cordonIndex - missilePdPenalty - directionalTimeCost - hysteresis.",
            ["div-step9-13", "div-navigator"],
        ),
        (
            "optimizeConvergenceStation",
            "BattlefieldFirepowerEvaluator.java",
            ["T", "S", "F", "C"],
            "Convergence OTC Station",
            "9-sample phase-locked station optimizer anchored on velocity-extrapolated convergenceFocalPoint (>=28 su/s): +1.65*evaluateNetSpaceControlAtPoint + scorePeerCrossfireSeparation(50-112 deg 3+ div / 24-64 deg 2 div) - 0.65*directionalTimePenalty - missilePdPenalty.",
            ["p-otc-succession", "div-step9-13", "div-navigator"],
        ),
        (
            "evaluatePoint",
            "BattlefieldFirepowerEvaluator.java",
            ["F", "S"],
            "5-Channel Rose & Cordon",
            "Queries all visible ShipFirepowerRoses + hull-core direct-fire LOS occlusion at P(x,y) to output incomingSustained, incomingShortDot, incomingAlpha, incomingPd, incomingHybrid, octant crossfireCordonIndex, and effectiveDanger.",
            ["otc-fleet-maneuvers", "div-step2-3", "div-navigator", "cap-systems"],
        ),
        (
            "evaluateBlindSpotAdvantage",
            "BattlefieldFirepowerEvaluator.java",
            ["F", "T"],
            "Weapon-Arc Blindspot",
            "Scores stern/quarter bearings with <55% of enemy ship peakSectorShortDot plus temporal reload/overload/high-flux windows across visible enemy hulls.",
            ["otc-distribute-fire", "div-navigator"],
        ),
        (
            "getDirectionalTimeRadius",
            "BattlefieldFirepowerEvaluator.java",
            ["T"],
            "24-Spoke Directional Time",
            "Cosine-interpolated maneuver reach along worldAngleDeg from directionalTimeRadii[24] (pinched toward enemy Space/Firepower & map borders, open laterally/astern).",
            ["otc-reinforce-reserve", "otc-distribute-fire", "div-step9-13", "div-navigator"],
        ),
        (
            "evaluateNetSpaceControlAtPoint",
            "BattlefieldFirepowerEvaluator.java",
            ["S"],
            "24-Spoke Directional Space",
            "Friendly minus Enemy 3-tier directional Space dominance + permeable airborne strike-craft Space at P(x,y). Wired across Convergence stationing, Human optimizeStationAlongArc, and computeOutOfContactRoutePoint.",
            ["div-step9-13", "div-navigator"],
        ),
        (
            "evaluateEnemyDivisionAntiAirSaturation",
            "BattlefieldFirepowerEvaluator.java",
            ["F"],
            "PD & Hybrid Flak Umbrella",
            "Samples visible enemy hulls' ShipFirepowerRose directional PD + 1.15*Hybrid power and reach along the attack bearing (flux/overload-discounted) to steer Carrier Voidstrike & Missile target selection toward softer AA seams.",
            ["div-step9-13", "div-voidstrike", "cap-intent-flags"],
        ),
        (
            "updateDivisionZonesAndRankRelief",
            "BattlefieldFirepowerEvaluator.java",
            ["S", "F"],
            "4 Zones & Rank Relief",
            "Classifies per-ship Out:In firepower + crossfire into SAFE_ZONE, OVERMATCH_BAND, ENGAGEMENT_ZONE, KILL_ZONE; drives FRONT_ENGAGEMENT <-> RELIEF_SAFE double-line rotation and Cantabrian Circle.",
            ["otc-phase-machine", "div-step2-3", "div-navigator", "cap-crisis-straggler"],
        ),
        (
            "computeTradeSpaceForTimeOffset",
            "BattlefieldFirepowerEvaluator.java",
            ["T", "S", "F"],
            "Trade Space for Time",
            "Shifts station vector away from peak enemy firepower & L/U crossfire while maintaining 0.94x-1.05x avgEngageRange so friendly guns keep firing during kiting withdrawal.",
            ["otc-fleet-maneuvers", "div-step1", "div-step2-3", "div-step9-13"],
        ),
        (
            "computeGauntletBreakoutWaypoint",
            "BattlefieldFirepowerEvaluator.java",
            ["T", "S", "F"],
            "Gauntlet Seam Finder",
            "Scans candidate breakout rays toward friendly rally divisions/friendly map edge using evaluatePoint + spawn-corridor hazard (+240 incumbent rally bonus) for bow-first encirclement breakouts.",
            ["div-step2-3"],
        ),
        (
            "computeEnemySpawnCorridorDanger",
            "BattlefieldFirepowerEvaluator.java",
            ["S", "T"],
            "Reserve Spawn Chute",
            "Projects [0..1] hazard across enemy North/South reinforcement entry gate from getReservesCopy(); penalizes GENERAL_CHASE, doubling sides, flank stations, and bypass routes.",
            ["orch-deploy-doctrine", "otc-theater-balance", "otc-phase-machine", "div-step2-3", "div-navigator"],
        ),
        (
            "isPursuitIntoEnemySpacePermissible",
            "BattlefieldFirepowerEvaluator.java",
            ["T", "S", "F", "C"],
            "Pocket-Entry & Pursuit Horizon",
            "Blends division commander + ship captain personality (default Steady = 1.00) and checks concave screening pocket depth, projected cordonIndex vs shield arc, cordon-discounted localForceRatio, and counter-attack collapse horizon T_counter = BufferEHP / effectiveDanger vs T_escape.",
            ["div-step9-13", "div-navigator", "cap-intent-flags", "cap-post-advance"],
        ),
        (
            "computeEnemyScreeningPocketDepth",
            "BattlefieldFirepowerEvaluator.java",
            ["S", "C"],
            "Concave Salient Pocket Depth",
            "Measures how deeply a retreating target hull/division sits recessed behind forward or flanking enemy combat hulls along [origin -> targetLoc] so standoff divisions switch onto the outer jaws instead of diving into U-shaped pockets.",
            ["div-step9-13", "div-navigator", "cap-intent-flags"],
        ),
        (
            "resolveEffectivePursuitAggression",
            "BattlefieldFirepowerEvaluator.java",
            ["C"],
            "Commander + Captain Personality",
            "Combines div.commander.aggressionBias with individual ship.getCaptain() personality (Timid 0.55 / Cautious 0.78 / Steady 1.00 / Aggressive 1.28 / Reckless 1.55), weighting standoff posture toward survival when either officer is Steady/Cautious.",
            ["div-step9-13", "div-navigator", "cap-intent-flags", "cap-post-advance"],
        ),
        (
            "findUnshieldedSternThreatForDivision",
            "BattlefieldFirepowerEvaluator.java",
            ["T", "S", "F", "C"],
            "Anti-Blink Stern-Engine Sensor",
            "Detects enemies inside a FRONT/slow-turn member's unshielded stern cone, BLINK_DISPLACER assassins coiled within jump range on the flank/rear, or enemies closing onto an engine-adrift member so wingmen cross-cover and escort screens peel back.",
            ["div-step9-13", "div-navigator", "cap-crisis-straggler", "cap-intent-flags", "cap-pre-advance"],
        ),
        (
            "isShipEnginesAdriftOrCrippled",
            "BattlefieldFirepowerEvaluator.java",
            ["T", "S"],
            "Engine Flameout / Adrift Sensor",
            "First-principles propulsion loss check (isFlamedOut() || computeDisabledFraction() >= 0.50): retains adrift members in Core Cluster, vetoes autonomous PRESS_HOME abandonment, forbids FRONT-shield tail-turn sprints, and triggers sister shield-chord interposition.",
            ["div-step9-13", "div-navigator", "cap-crisis-straggler", "cap-pre-advance"],
        ),
    ]

    results = []
    for mname, decl_file, domains, role, formula, linked_nodes in operator_specs:
        decl_line = find_method_line(sources, decl_file, mname)
        if decl_line is None:
            missing_anchors.append(f"{decl_file}#{mname}")
        pat = re.compile(rf"\b{re.escape(mname)}\s*\(")
        ai_sites = []
        bfe_sites = []
        ui_sites = []

        for fn, lines in sources.items():
            for li, raw in enumerate(lines, 1):
                s = raw.strip()
                if s.startswith("//") or s.startswith("*"):
                    continue
                code = raw.split("//", 1)[0]
                if not pat.search(code):
                    continue
                if fn == decl_file and li == decl_line:
                    continue
                caller_m = mmaps[fn].get(li, "<method>")
                entry = {"cite": f"{fn}:{li} ({caller_m})", "code": s[:115]}
                if fn in ai_set:
                    ai_sites.append(entry)
                elif fn == SENSOR_PRODUCER_FILE:
                    bfe_sites.append(entry)
                else:
                    ui_sites.append(entry)

        results.append({
            "id": mname,
            "declAnchor": f"{decl_file}:L{decl_line}" if decl_line else decl_file,
            "domains": domains,
            "role": role,
            "formula": formula,
            "linkedNodes": linked_nodes,
            "aiCallCount": len(ai_sites),
            "bfeCallCount": len(bfe_sites),
            "uiCallCount": len(ui_sites),
            "aiCallSites": ai_sites[:14],
            "bfeCallSites": bfe_sites[:8],
        })

    return results



def build_tsfc_relationships_data(sources: dict[str, list[str]], missing_anchors: list[str]) -> dict:
    def anchor(specs: list[tuple[str, str]]) -> str:
        return loc_anchor(sources, specs, missing_anchors)

    pillars = [
        {
            "id": "T",
            "name": "Time (T) — Mobility Horizon & Directional Fixing",
            "color": "#38bdf8",
            "anchor": anchor([
                ("BattlefieldFirepowerEvaluator.java", "updateDivisionBaseTimeSpace"),
                ("BattlefieldFirepowerEvaluator.java", "computeDirectionalTimeEnvelope"),
                ("BattlefieldFirepowerEvaluator.java", "getDirectionalTimeRadius"),
            ]),
            "baseFormula": "Immobile Orbital Stations: freeTimeRadius = 0, effectiveTimeRadius = 0, directionalTimeRadii[24] = 0\nMobile Warships: weightedTimeSpeed = 0.68 * TSF/wing-weighted speed + 0.32 * minCoreSpeed (flamed-out 0.30x)\nfreeTimeRadius = clamp(weightedTimeSpeed * 12s + spread * 0.32 + wingTimeBonus, 850..3900u); effectiveTimeRadius = freeTimeRadius * (1.0 - engagementLevel)",
            "crossPinch": "Pinched by Enemy Space overlap + Enemy Short-DoT/Cordon Firepower + Flux + Map-Edge Pinch -> engagementLevel [0..0.85] & 24-spoke directionalTimeRadii[24] (shaped by turnAgilityRatio + forwardMobilityBurstRatio).",
            "c2Consumers": "OtcBattlePlanner.selectReinforcement (dirTimeReach), tryCreateStrikePlan (blinkMemberCount burst + VoidstrikeRecord ETA sync), selectConsentedReserveCandidate, evaluateTsfEngagementRatio, computeConvergenceTargetScore, computeHumanDirectionalSeamBonus (OtcAI + DivisionCommanderAI), WORK_FLANK dirTime check, optimizeStationAlongArc & optimizeConvergenceStation.",
            "blindspots": "Intentional separation: DynamicBattleMusicController tension curves (violentContactIntensity / engagedMassFraction) remain music/Orchestrated-Advance only; Grand Formation wheeling still uses fixed geometric turn rates.",
        },
        {
            "id": "S",
            "name": "Space (S) — 3-Tier Zone of Control, Seams & Tactical Zones",
            "color": "#2dd4bf",
            "anchor": anchor([
                ("BattlefieldFirepowerEvaluator.java", "updateDivisionBaseTimeSpace"),
                ("BattlefieldFirepowerEvaluator.java", "computeDirectionalSpaceEnvelope"),
                ("BattlefieldFirepowerEvaluator.java", "evaluateNetSpaceControlAtPoint"),
                ("BattlefieldFirepowerEvaluator.java", "updateDivisionZonesAndRankRelief"),
            ]),
            "baseFormula": "Tier 1 Inner (solid warships/station modules + 0.50*gunRange; strike craft = 0 permeable)\nTier 2 Dominated (spread*0.72 + effRange*(0.84+0.22*readiness) * ehpRadiusFactor + wingDomBonus)\nTier 3 Potential = clamp(spaceDominatedRadius + effectiveTimeRadius * 0.42 * fpScale) [Stations project full multi-module kill-ring at Time=0]\nnetSpaceControl = (friendlySpaceSupport + 0.65*ownDomWeight) - hostileSpacePressure",
            "crossPinch": "Stretched along formation geometry & FRONT/OMNI shield arcs; pinched by Enemy Space/Firepower & map borders across 24 sectors; classifies Strongpoint vs WeakPoint seams and 4 TacticalZoneTypes (SAFE / OVERMATCH / ENGAGEMENT / KILL) + rear safeZonePoint.",
            "c2Consumers": "Primary/Supporting target seam scoring (isWeakPoint / isStrongpoint), Human & Convergence stationing + bypass routing (evaluateNetSpaceControlAtPoint), Double-Line Rank Relief & personal/uncovered extraction (safeZonePoint, inDoubleLineRelief), stray-line recall & cautious objective capture.",
            "blindspots": "Reinforcement arrival wave stop-lines still use doctrinal Grand Formation offsets rather than sampling evaluatePoint / evaluateNetSpaceControlAtPoint at entry.",
        },
        {
            "id": "F",
            "name": "Firepower (F) — 24-Sector 5-Channel Roses, Cordon & Uptime",
            "color": "#f59e0b",
            "anchor": anchor([
                ("BattlefieldFirepowerEvaluator.java", "updateSingleShipRose"),
                ("BattlefieldFirepowerEvaluator.java", "evaluatePoint"),
                ("BattlefieldFirepowerEvaluator.java", "updateDivisionFirepowerTelemetry"),
                ("BattlefieldFirepowerEvaluator.java", "updateDivisionFirepowerUptimeTelemetry"),
            ]),
            "baseFormula": "Per-ship/module/squadron 24-sector Polar Rose: Sustained, Short-DoT, Alpha, PD, Hybrid + range & kinetic/HE/mag shares\nevaluatePoint(P) & computeShipInRangeFirepowerAgainstTarget: attenuate direct-fire guns (0.32x) behind non-sibling friendly hull disks (isSameStationHierarchy, missiles & fighters 1.0x)\nfirepowerInRangeUptime = EMA(sumInRangeOut / sumLive); firepowerExchangeRatio = (Out + 25) / (In + 25)",
            "crossPinch": "Direct-fire gun sectors and pairwise inRangeFirepowerScore attenuate when masked behind friendly hull Space cores (missiles & wings arc over); enemy PD & Hybrid flak roses shape Voidstrike evasion and missile focus-ship selection.",
            "c2Consumers": "MARSHAL & HOLD_RESERVE release (shot-shadow-aware inRangeFirepowerScore / firepowerInRangeUptime), VoidstrikeCoordinator.computeAntiAaEvasionWaypoint (dynamic PD/Hybrid rose skirting), Carrier & Missile AA-seam target/focus scoring (evaluateEnemyDivisionAntiAirSaturation, incomingPdThreat, incomingHybridThreat), Trade Space for Time & HAUL_OUT_TO_VENT.",
            "blindspots": "Intentional separation: 60 Hz ShipCaptainAI torpedo/vent reflexes scan live projectiles every frame rather than 10 Hz roses for zero-lag shield activation; offensiveAmpMemberCount stays excluded from isStrikeCandidate so Ammo Feeder gun screens do not park in MARSHAL.",
        },
        {
            "id": "C",
            "name": "Convergence (C) — Lanchester TSF Mass & Phase-Locked Kill-Box",
            "color": "#c084fc",
            "anchor": anchor([
                ("BattlefieldFirepowerEvaluator.java", "computeEffectiveShipCombatPower"),
                ("BattlefieldFirepowerEvaluator.java", "evaluateTsfEngagementRatio"),
                ("BattlefieldFirepowerEvaluator.java", "computeConvergenceTargetScore"),
                ("BattlefieldFirepowerEvaluator.java", "optimizeConvergenceStation"),
            ]),
            "baseFormula": "First-Principles EHP = 3-pt Starsector Armor DR(effArmor, minArmorFrac, maxDR) + child bow plates + shield/damper + shieldless hard-flux poise (1.08..1.18x; Brick Anvil >=68k)\nShared Lanchester TSF = sqrt(Firepower * SpaceReachEHP) * TimeMult * CrippledMod (Zero-DP, Zero-FP; static-anchor Convergence inside Station kill-ring)\nConvergence OTC Score = Base(visFp + blindSpot) * Pinned * Seam * FluxCollapse * Pincer(delta-tau, 55-125 deg) * ReachGate * ScreenGuard",
            "crossPinch": "Unifies T, S, and F into two C2 layers: (1) universal Zero-DP physical force balance (localForceRatio, otcTheaterForceRatio, evaluateTsfEngagementRatio) for ALL fleets, and (2) velocity-extrapolated phase-locked crossfire & surface+Voidstrike ETA synchronization.",
            "c2Consumers": "OTC 6-Phase state machine, Overkill Cap (C2-INV-13 surface-only) & Enemy Center of Gravity, Setpiece Kill-Box TSF gate + VoidstrikeRecord ETA sync, Convergence OTC target election & convergenceFocalPoint velocity-lead stationing, Endgame Mop-Up (>=4.0x TSFC).",
            "blindspots": "convergenceScore on DivisionState remains BFE-indirect (C2 calls pairwise computeConvergenceTargetScore per candidate enemy rather than reading the pre-aggregated scalar).",
        },
    ]

    couplings = [
        {
            "from": "F + S",
            "to": "T",
            "title": "Enemy Space & Firepower Pinch Time",
            "loc": anchor([
                ("BattlefieldFirepowerEvaluator.java", "updateCrossGroupTimeSpaceConvergence"),
                ("BattlefieldFirepowerEvaluator.java", "computeDirectionalTimeEnvelope"),
            ]),
            "eq": "engagementLevel = clamp(max(spaceEng, fpEng) + 0.38*min(spaceEng, fpEng) + fluxEng + edgePinch, 0..0.85)\neffectiveTimeRadius = freeTimeRadius * (1 - engagementLevel); 24-spoke directionalTimeRadii pinched along enemy bearings.",
        },
        {
            "from": "T + F",
            "to": "S",
            "title": "Effective Time & Gun/Wing Reach Project Space",
            "loc": anchor([
                ("BattlefieldFirepowerEvaluator.java", "updateDivisionBaseTimeSpace"),
                ("BattlefieldFirepowerEvaluator.java", "computeDirectionalSpaceEnvelope"),
            ]),
            "eq": "spaceDominatedRadius = (spread*0.72 + effRange*(0.84+0.22*readiness)) * ehpRadiusFactor + wingDomBonus\nspacePotentialRadius = clamp(spaceDominatedRadius + effectiveTimeRadius * 0.42 * fpScale); peer overlap -> Strongpoint / WeakPoint.",
        },
        {
            "from": "S",
            "to": "F",
            "title": "Solid Hull Space Occludes Direct Fire & Shapes Zones",
            "loc": anchor([
                ("BattlefieldFirepowerEvaluator.java", "evaluatePoint"),
                ("BattlefieldFirepowerEvaluator.java", "updateDivisionZonesAndRankRelief"),
            ]),
            "eq": "Same-side hull disks occlude rose.directFireFraction (isSameStationHierarchy sibling modules, missiles & fighters exempt); per-ship OutFp vs split InFp + cordonIndex -> SAFE_ZONE | OVERMATCH_BAND | ENGAGEMENT_ZONE | KILL_ZONE.",
        },
        {
            "from": "T x S x F",
            "to": "C",
            "title": "Multiplicative TSF Combat Mass & Convergence Kill-Box",
            "loc": anchor([
                ("BattlefieldFirepowerEvaluator.java", "computeEffectiveShipCombatPower"),
                ("BattlefieldFirepowerEvaluator.java", "computeConvergenceTargetScore"),
            ]),
            "eq": "Ship TSF = sqrt(F * S) * T (Zero-DP); Pairwise TSF = (myTsf*matchup + sibTsf)/(enemyVisTsf*bearing) * transit * dirTimeAdv * gatePen; Convergence OTC adds delta-tau sync + 55-125 deg crossfire.",
        },
    ]

    parity_rows = [
        {
            "capability": "Zero-DP Ship & Fleet Combat Mass (`sqrt(F*S)*T`)",
            "domains": ["T", "S", "F", "C"],
            "warroom": "Drives sliding opacity watermarks",
            "humanC2": "Wired: `localForceRatio`, `otcTheaterForceRatio`, Overkill Cap, Endgame Mop-Up",
            "convC2": "Wired: identical Zero-DP TSF foundation + Convergence target weights",
            "status": "wired",
            "opportunity": "Fully unified across both Human and Convergence C2 (0 DP reads, 0 Fleet Point reads).",
        },
        {
            "capability": "First-Principles Shieldless Armor DR & `Time = 0` Multi-Module Station TSFC",
            "domains": ["T", "S", "F", "C"],
            "warroom": "`Time=0` stations suppress cyan Time ring while rendering full multi-module Space & Firepower roses",
            "humanC2": "Wired: 3-pt Starsector DR quadrature (`getEffectiveArmorBonus`, `minArmorFraction`, child bow plates, shieldless hard-flux poise, `>=68k` anvil) + `isSameStationHierarchy` shot-shadow exemption + station kill-ring bypass",
            "convC2": "Wired: identical physical DR EHP + static-anchor Convergence crossfire inside Orbital Station kill-rings (no false pursuit/feigned-retreat vs `Time=0` stations)",
            "status": "wired",
            "opportunity": "`AblativeArmor` demoted by physics (`34.4k < 38k`), `Invictus`/`Onslaught Mk.I` (`~160k`) & `Champion` (`43.8k`) promoted naturally, and multi-module stations project unoccluded 360-deg kill-rings.",
        },
        {
            "capability": "Pairwise Duel, Shot-Shadow Uptime & Setpiece Overmatch (`C2-INV-15`)",
            "domains": ["T", "S", "F", "C"],
            "warroom": "Implicit in overlapping T/S/F contours & hull-core occlusion",
            "humanC2": "Wired: `evaluateTsfEngagementRatio` (>=0.78x) + `0.32x` friendly-hull shot-shadow attenuation on direct-fire `inRangeFirepowerScore` / `firepowerInRangeUptime`",
            "convC2": "Wired: identical shot-shadow-aware gun uptime + `C2-INV-12` surface dive protection",
            "status": "wired",
            "opportunity": "Direct-fire guns masked behind >=55u non-sibling allied hulls drop `firepowerInRangeUptime` (`isSameStationHierarchy` sibling station modules, missiles & fighters remain 1.0x).",
        },
        {
            "capability": "Target Election (`computeHumanDirectionalSeamBonus` vs `computeConvergenceTargetScore`)",
            "domains": ["T", "S", "F", "C"],
            "warroom": "Strongpoint (solid cyan) / WeakPoint (dashed gold) & Convergence glyph",
            "humanC2": "Wired: `computeHumanDirectionalSeamBonus` shared across `OtcAI.pickPrimaryEnemyTargetDivision`, `OtcAI.distributeFire`, and `DivisionCommanderAI.findBestEnemyDivisionFor`",
            "convC2": "Wired: multiplicative `reachabilityGate * seamVulnerability * fluxCollapse * pincerSynergy(delta-tau, 55-125 deg)`",
            "status": "wired",
            "opportunity": "Human OTC now respects 24-spoke directional Time pinning in both Primary Threat and supporting-division target election.",
        },
        {
            "capability": "Standoff & Flank Arc Stationing (`optimizeStationAlongArc` vs `optimizeConvergenceStation`)",
            "domains": ["T", "S", "F", "C"],
            "warroom": "24-spoke Space, Time & Firepower envelopes",
            "humanC2": "Wired (`T+S+F`): `optimizeStationAlongArc` weights `evaluatePoint`, `blindSpot`, `0.85*evaluateNetSpaceControlAtPoint`, missile PD avoidance, and `getDirectionalTimeRadius`",
            "convC2": "Wired (`T+S+F+C`): adds `scorePeerCrossfireSeparation` (50-112 deg L/U-cordon) + `convergenceFocalPoint` velocity lead",
            "status": "wired",
            "opportunity": "Human stationing holds cohesive friendly Space seams while orthogonal multi-wing crossfire remains Convergence-exclusive.",
        },
        {
            "capability": "24-Spoke Directional Space Contours (`directionalSpaceInner/Dom/Pot`)",
            "domains": ["S"],
            "warroom": "Rendered as 3-tier non-circular pinched Space rings",
            "humanC2": "Wired via `evaluateNetSpaceControlAtPoint` in `optimizeStationAlongArc` and `computeOutOfContactRoutePoint`",
            "convC2": "Wired via `evaluateNetSpaceControlAtPoint` in `optimizeConvergenceStation` and `computeOutOfContactRoutePoint`",
            "status": "wired",
            "opportunity": "Out-of-contact bypass routes and standoff arcs favor friendly Space shoulders on both Human and Convergence fleets.",
        },
        {
            "capability": "Velocity-Extrapolated `convergenceFocalPoint` Lead Vector (`C2-INV-15`)",
            "domains": ["T", "C"],
            "warroom": "Rendered as phase-locked line from division to `visEnemy + vel * lookahead * 0.65`",
            "humanC2": "N/A (Convergence-exclusive predictive lead vector)",
            "convC2": "Wired: `optimizeConvergenceStation` & `CONVERGENCE_KILL_BOX` blend up to `320u * rScale` toward `convergenceFocalPoint` when target speed `>= 28 su/s`",
            "status": "wired",
            "opportunity": "Convergence crossfire cordons lead fast lateral flankers and kiters without shifting stationary-target geometry.",
        },
        {
            "capability": "24-Sector `PD` & `HYBRID` Flak Roses (`SC-INV-10` & `C2-INV-15`)",
            "domains": ["F"],
            "warroom": "Rendered as inner dashed PD & Hybrid flak petals on every ship/squadron",
            "humanC2": "Wired: dynamic rose AA keep-out (`460..1180u`) in `VoidstrikeCoordinator`, `evaluateEnemyDivisionAntiAirSaturation` target tie-breaker, PD-blind `pickFocusEnemyShip`, and `incomingPdThreat` missile push gate",
            "convC2": "Wired: identical rose-driven Voidstrike flak skirting, AA-seam target tie-breaking, and missile PD-cone avoidance",
            "status": "wired",
            "opportunity": "Strike wings skirt wide around active Paladin/Flak umbrellas and cut tight past overloaded/PD-less hulls; missiles focus PD-blind sterns.",
        },
        {
            "capability": "3-Band TSFC-Deformed Engagement Zones (`STRIKE` / `ENGAGE` / `REAR`), `strikeRange` & Zone-Driven Formations (`updateDivisionZonesAndRankRelief`)",
            "domains": ["T", "S", "F", "C"],
            "warroom": "Rendered as 3 TSFC-curved ribbons (`STRIKE` gold-coral, `ENGAGE` cyan-teal, `REAR` sanctuary-blue) + micro-badges (`STRIKE ENVELOP`, `ENGAGE LINE`, `RELIEF`) under C2 `Battlezones`",
            "humanC2": "Wired: `strikeRange` vs `standoffRange` Time-for-Firepower calculus (`strikeTimeAdvantageScore`), `activeZoneRegime` driving `LINE_ABREAST` gun-trading at TSFC parity vs `REVERSE_SEMICIRCLE` target-wrapping strike envelopment on singular strained heavy hulls vs `REAR` rank relief",
            "convC2": "Wired: identical 3-band TSFC zone regimes, `strikeRange` Time-for-Firepower gate, symmetric target-wrapping `REVERSE_SEMICIRCLE` envelopment, and `safeZonePoint` extraction",
            "status": "wired",
            "opportunity": "Sustained-gun Battleships/Cruisers hold planar `ENGAGE` gunlines instead of surrendering Time margin, while Strike Frigate/Destroyer packs surround overfluxed capitals inside `strikeRange` in a concave `REVERSE_SEMICIRCLE`.",
        },
        {
            "capability": "TSFC Counter-Attack Horizon & Officer-Personality Pocket Governor (`C2-INV-16`)",
            "domains": ["T", "S", "F", "C"],
            "warroom": "Reflected in clamped pre-salient standoff stations & C2 slot discipline outside L/U mouths",
            "humanC2": "Wired: `isPursuitIntoEnemySpacePermissible` (`T_counter >= mult * T_escape`), `computeEnemyScreeningPocketDepth`, hull-size-agnostic `DO_NOT_PURSUE`, and 60 Hz `ShipCaptainAI` jet/lunge veto (`1.0x` Vanilla & scaled)",
            "convC2": "Wired: identical TSFC counter-attack survival horizon & U-pocket refusal unless `Full Assault` / `Eliminate` / `Endgame Mop-Up` overrides",
            "status": "wired",
            "opportunity": "`Steady`/`Cautious` standoff Battlecruisers (`Freebooter`, `Conquest`) refuse retreating high-flux baits into U-pockets while `Aggressive`/`Reckless` captains press permissive openings.",
        },
        {
            "capability": "Monotonic Echelon Approach, Fluid Rotation-in-Depth & Dynamic TSFC OTC Battle Zones (`C2-INV-18`)",
            "domains": ["T", "S", "F", "C"],
            "warroom": "Cycle C2 to show battlezones, echelons, or both. The tactical map centers nameplates on each echelon and places situation cards around them before optional division badges (C2-INV-42). Clash headers show current fire balance. Cards show a changed 15s forecast first, otherwise a changed 30s outlook for closing surface forces. Under binding command an isolated light screen can give ground toward its approaching line before the balance turns. The order uses the approaching line’s own ETA and keeps its withdrawal direction through station arrival (C2-INV-53/54). Only a division’s primary clash can name it as closing (C2-INV-47). Only live relief orders name a reinforcing division; available support is not an order.",
            "humanC2": "Wired: post-deploy non-reversing coast ratchets (`OA` ON & OFF), `fleetGuideCruiseSpeed` pacing (ZFSB intact), `!mainBodyContactDeveloped` anti-scout-magnetism (`MARCH_IN_ZONE`), 2D Wing Zone TSFC deficit boost, and `REAR_SANCTUARY` relief priority",
            "convC2": "Wired: single-codebase parity across `MARCH_IN_ZONE`, anti-scout StrikePlan/fire-distribution holds, 2D Wing Zone TSFC allocation, and `REAR_SANCTUARY` Rotation-in-Depth",
            "status": "wired",
            "opportunity": "Eliminates post-deployment reverse braking, preserves Grand Formation wing corridors across Vanilla & Better Combat, prevents 5-on-1 scout dogpiles, and rotates fresh rear divisions into frontline crises.",
        },
        {
            "capability": "Formation-Independent 3-Way `(Own + Allied) ∩ Enemy` TSFC Field Battle Zones, Symmetric OTCs, Fleet-Relative Roles & Flank Contraction (`C2-INV-19`)",
            "domains": ["T", "S", "F", "C"],
            "warroom": "Hardware-bilinear `GL_SMOOTH` OpenGL thermal smudges + linear-interpolated marching-squares isobar contours (`TsfcWarroomRenderer`) rendered independently of `FleetWideFormation` (including `NONE`), with `Own + Allied` TSFC supply accounting",
            "humanC2": "Wired symmetrically across Player, Allied AI, and Enemy OTCs: `32x32` 3-way `(Own + Allied) ∩ Enemy` field intersection, fleet-relative role classification (`FleetRelativeDivisionRole`), inside-out weapon-range `flankEchelonIndex` stacking, and zero-uptime flank contraction (`unengagedFlankDwellSec`)",
            "convC2": "Wired symmetrically across Player, Allied AI, and Enemy Convergence OTCs: identical 3-way TSFC Battle Zone field, allied wing saturation discount, inside-out flank stacking, and dissolved-flank exploitation release",
            "status": "wired",
            "opportunity": "Prevents shorter-range medium/exploitation divisions (`5x Hammerhead`) from parking idle outside gun range behind long-range Battlecruisers (`2x Conquest`), dissolves empty flank zones once an enemy wing collapses, and keeps Allied + Player OTCs from double-stacking saturated wings.",
        },
    ]

    # Node-level TSFC annotations keyed by node.id across all 6 C2 layers
    node_tsfc = {
        "orch-tick": {
            "domains": ["T", "S", "F", "C"],
            "operators": ["updateBattlefieldRoses", "evaluateAllGroupsTimeSpaceConvergenceOncePerTick", "isShipVisibleStickyForSide"],
            "summary": "Runs the 7-stage staggered 2 Hz C2 cycle (`Stage 0..6`: `runPeriodicC2EvaluationTick` + `runStaggeredC2Stage1..6`) and idle-gated 10 Hz `updateTsfcKeyframeTick` pipeline (`updateBattlefieldRoses` -> `updateDivisionFirepowerTelemetry` -> `updateDivisionBaseTimeSpace` -> `updateCrossGroupTimeSpaceConvergence` -> `computeDirectionalConvergenceEnvelope`) with static weapon caches (`shipStaticLiveMaxFpCache`, `shipStaticWeaponProfileCache`) over FoW-filtered opposing views; 60 Hz `TsfcWarroomRenderer` strictly reads precomputed keyframes via `getCachedUnitsForTsfcRendering`.",
            "gap": "None at orchestrator level; sticky 2.75s FoW visibility (`observerSide:shipId`) prevents 1-frame TSFC collapse, and read-only Warroom rendering eliminates render-thread tactical state mutation.",
        },
        "orch-deploy-doctrine": {
            "domains": ["S", "C"],
            "operators": ["computeEnemySpawnCorridorDanger", "computeIntrinsicShipTsfMass"],
            "summary": "Uses Zero-DP physical TSF mass for NPC division organization and polls `updateEnemyReinforcementCorridor` (`enemyReinforcementHazard`) from remaining enemy reserves.",
            "gap": "Reinforcement arrival wave placement uses doctrinal Grand Formation offsets without checking live `evaluatePoint` danger at the entry stop line.",
        },
        "orch-physics": {
            "domains": ["T", "S", "F"],
            "operators": [],
            "summary": "Scales TSFC radii (`getWeaponRangeScale`, `getMapScale`, `getFighterRangeScale`) across `updateDivisionBaseTimeSpace`, `computeDirectionalSpaceEnvelope`, and `evaluateLocalForceRatioViaGrid`.",
            "gap": "60 Hz `CombatPhysicsProfile.evaluateLiveDirectFireThreat` scans weapons directly rather than reading cached `ShipFirepowerRose`.",
        },
        "p-doctrine": {
            "domains": ["F", "S"],
            "operators": [],
            "summary": "Computes doctrinal `Match Guns` surface standoff from OP-weighted P70 main-battery range (`0.90x`) and orthogonal `Match Fighter Range` (`0.80x` LPC range), adapting downward as mounts are destroyed.",
            "gap": "Doctrinal standoff is range-based; enemy weapon-arc blindspots and cordon danger are applied downstream in Layer 3 stationing.",
        },
        "p-otc-succession": {
            "domains": ["T", "S", "F", "C"],
            "operators": ["computeConvergenceTargetScore", "optimizeConvergenceStation"],
            "summary": "Determines `useConvergence` (Convergence OTC) and ranks 4-tier flagship succession using physical survivability/TSF mass (Zero-DP). Enables fleet-wide phase-locked Convergence target & station math.",
            "gap": "Wired (`C2-INV-15`): `optimizeConvergenceStation` and `CONVERGENCE_KILL_BOX` lead moving targets (`>=28 su/s`) via `convergenceFocalPoint`.",
        },
        "p-warroom-orders": {
            "domains": ["S", "C"],
            "operators": ["computeEffectiveShipCombatPower"],
            "summary": "Scales committed divisions on player `INTERCEPT` ('Eliminate') and enforces `CONTROL = Contest` (`C2-INV-08`: tight `1,200u / 1,500u` pad-contest trigger on owned points, zero `ASSAULT` role escalation, and full battleline immunity for Line Cruisers/BCs/Anvils).",
            "gap": "Player `STRIKE` ('Fighter Strike') routes air wings without checking target `incomingPdThreat` / `incomingHybridThreat` saturation.",
        },
        "otc-theater-balance": {
            "domains": ["T", "S", "F", "C"],
            "operators": ["computeEffectiveShipCombatPower", "computeEnemySpawnCorridorDanger"],
            "summary": "Synthesizes `otcTheaterFriendlyStrength` and `otcForceRatio` from division `tsfCombatPower` + `friendlyIndependentLiveFirepower`, tapering unengaged off-axis surface divisions (`effectiveEngagementLevel < 0.12`, `>2600u`) once contact begins.",
            "gap": "Fully wired (`C2-INV-13`); avoids tapering in-theater venting divisions so `otcForceRatio` never triggers false `FIGHTING_RETIREMENT`.",
        },
        "otc-phase-machine": {
            "domains": ["T", "S", "F", "C"],
            "operators": ["evaluateLocalForceRatioViaGrid", "evaluateTsfEngagementRatio", "computeEnemySpawnCorridorDanger"],
            "summary": "Drives 6-phase transitions from `localForceRatio` (`<0.72x` crisis), `otcEngagedMassFraction >= 0.42` / `fleetFirepowerUptime >= 0.42` (`GENERAL_CHASE` floor), `currentDivisionZone`, `enemyReinforcementHazard`, and `enemyFeignedRetreatSuspicion`.",
            "gap": "Phase crisis check uses `localForceRatio` + `hasShipNeedingHelp`; inbound long-range bomber salvos outside 1,150u only register once `incomingAlphaThreat` spikes at centroid.",
        },
        "otc-grand-formation": {
            "domains": ["T", "S"],
            "operators": [],
            "summary": "Paces Grand Formation advance via `fleetEngagementLevel`, `engagedMassFraction`, and `violentContactIntensity`, and orients the 2D `VAN / CENTER / REAR` echelon frame toward primary threat.",
            "gap": "`turnAgilityRatio` is not yet used to widen wheeling radii when pivoting slow armor battlelines in Grand Formations.",
        },
        "otc-fleet-maneuvers": {
            "domains": ["T", "S", "F", "C"],
            "operators": ["computeTradeSpaceForTimeOffset", "evaluatePoint"],
            "summary": "Triggers Fleet `TRADE_SPACE_FOR_TIME` from unfavorable `firepowerExchangeRatio` + `crossfireCordonIndex`, `FEIGNED_RETREAT` using `turnAgilityRatio` + `forwardMobilityBurstRatio`, and `assignFleetLinePassing` using `anvilDurability` + `incomingInRangeFirepower`.",
            "gap": "`assignFleetLinePassing` interposes along `[venting -> threat]` LOS ray without sampling `evaluateNetSpaceControlAtPoint`.",
        },
        "otc-reinforce-reserve": {
            "domains": ["T", "S", "F", "C"],
            "operators": ["getDirectionalTimeRadius", "evaluateLocalForceRatioViaGrid"],
            "summary": "Scores `REINFORCE` candidates with 24-spoke `getDirectionalTimeRadius(d, crisisBearing)` + `turnAgilityRatio` + `forwardMobilityBurstRatio`, recalls unengaged stray heavy lines (`netSpaceControl <= 0`), and releases `HOLD_RESERVE` when `fleetFirepowerUptime < 0.58` or `otcEngagedMassFraction < 0.48`.",
            "gap": "Well-wired across all 4 TSFC domains (`C2-INV-13`).",
        },
        "otc-strike-planner": {
            "domains": ["T", "S", "F", "C"],
            "operators": ["evaluateTsfEngagementRatio"],
            "summary": "Scores Setpiece / `Kill-Box` targets using `isWeakPoint`, `weightedTimeSpeed * timeFreedomFactor` ETA sync, `readySkillMemberRatio`, and local 2,400u surface TSF overmatch gate (`>=0.78x` vs unbroken gunlines); releases `MARSHAL` immediately when `inRangeFirepowerScore > 0`.",
            "gap": "Wired (`C2-INV-15` / `C2-INV-13`): `tryCreateStrikePlan` discounts striker ETA by `blinkMemberCount` burst range and synchronizes `strikeTime` with inbound `VoidstrikeRecord` ETA (surface overkill sums kept separate).",
        },
        "otc-distribute-fire": {
            "domains": ["T", "S", "F", "C"],
            "operators": ["computeConvergenceTargetScore", "computeHumanDirectionalSeamBonus", "evaluateTsfEngagementRatio", "computeEdgeProximityPinch"],
            "summary": "Distributes divisions across Enemy Center of Gravity using `overkillCapTsf` (tapering distant unengaged surface divisions) + `computeConvergenceTargetScore` (Convergence OTC) or `computeHumanDirectionalSeamBonus` + `computeEdgeProximityPinch` (Human OTC).",
            "gap": "Wired (`C2-INV-15`): Human `pickPrimaryEnemyTargetDivision` incorporates `computeHumanDirectionalSeamBonus` (`getDirectionalTimeRadius` + `isWeakPoint`/`isStrongpoint`).",
        },
        "div-step1": {
            "domains": ["S", "F", "C"],
            "operators": ["computeEffectiveShipCombatPower", "computeTradeSpaceForTimeOffset"],
            "summary": "Evaluates `isObjectiveHeldBySuperiorEnemy` (on both owned & unowned points), `hostileSpacePressure`, and `directEscortOrderType` (`LIGHT_ESCORT` wide `1.22x` screen vs `HEAVY_ESCORT`/`DEFEND` tight `0.78x` guard + immediate urgency re-eval); contests `CONTROL`/`DEFEND` enemies in open space (`>=420u` off `objLoc` + `applyCloseAndEngageFlags`).",
            "gap": "Does not check `smoothedDangerScore` or `incomingAlphaThreat` on `WAYPOINT` holds.",
        },
        "div-step2-3": {
            "domains": ["T", "S", "F", "C"],
            "operators": ["computeGauntletBreakoutWaypoint", "computeTradeSpaceForTimeOffset", "evaluateLocalForceRatioViaGrid"],
            "summary": "Heaviest TSFC consumer in Layer 3: combines `crossfireCordonIndex`, `enemyReinforcementHazard`, and `computeGauntletBreakoutWaypoint` for bow-first `RUN_THE_GAUNTLET`, and `currentDivisionZone == KILL_ZONE`, `incomingAlphaThreat`, `incomingSustainedDotThreat`, `smoothedDangerScore`, `firepowerExchangeRatio`, and `netSpaceControl` for `HAUL_OUT_TO_VENT` / `TRADE_SPACE_FOR_TIME`.",
            "gap": "Wired (`C2-INV-15`): non-light uncovered `HAUL_OUT_TO_VENT` anchors pullback depth on low-danger `div.safeZonePoint` while preserving `1,350u` destroyer sprint escapes.",
        },
        "div-step3b-4": {
            "domains": ["T", "F", "C"],
            "operators": [],
            "summary": "Triggers `GIVE_GENERAL_CHASE` on Endgame Mop-Up (`otcTheaterForceRatio >= 4.0x`, 0 reserves) and vetoes `MARSHAL` / `HOLD_RESERVE` when `inRangeFirepowerScore > 0`, `firepowerInRangeUptime >= 0.10`, or `effectiveEngagementLevel >= 0.16`.",
            "gap": "Under `EXECUTE_STRIKE`, overmatched surface divisions (`localForceRatio < 0.75`) pivot to `WORK_FLANK` (`C2-INV-12`).",
        },
        "div-step5-8": {
            "domains": ["T", "S", "C"],
            "operators": ["evaluateLocalForceRatioViaGrid"],
            "summary": "Uses `localForceRatio < 0.72x` for Step 7 autonomous peer relief (`REINFORCE_DIVISION`), `fleetEngagementLevel` for autonomous objective capture, and `stationKeepingRatio > 1.48` out of contact for `CLOSE_UP`.",
            "gap": "Step 5/7/8 do not yet read `netSpaceControl`, `friendlySpaceSupport`, or `coreTsfRatio`.",
        },
        "div-step9-13": {
            "domains": ["T", "S", "F", "C"],
            "operators": ["evaluateTsfEngagementRatio", "computeDamageTypeMatchupMultiplier", "computeConvergenceTargetScore", "computeHumanDirectionalSeamBonus", "computeEdgeProximityPinch", "isPursuitIntoEnemySpacePermissible", "computeEnemyScreeningPocketDepth", "resolveEffectivePursuitAggression", "findUnshieldedSternThreatForDivision", "isShipEnginesAdriftOrCrippled"],
            "summary": "Rechecks targetless close-action line wings after contact through the normal urgent decision path. Ignores invalid guide arrival estimates; recovers a visible opponent only if all scores fail (C2-INV-44). Selects autonomous targets via `findBestEnemyDivisionFor` (weighting `activeEngagementZoneIndex` / `activeEngagementZoneTtaSec` cluster cohesion and penalizing screened salient baits), steers `OPERATIONAL_ZONES` fast flankers onto `OtcEngagementZone` exposed flanks, gates `PRESS_HOME` on `isPursuitIntoEnemySpacePermissible` & `!hasAdriftMember`, and diverts light screens (`TAKE_SCREENING_STATION`) onto rear-infiltrated or adrift divisions.",
            "gap": "Wired (`C2-INV-15`, `C2-INV-16`, `C2-INV-17` & `SC-INV-10`): `WORK_FLANK` checks 24-spoke `getDirectionalTimeRadius`, Carrier/Missile scoring penalizes `evaluateEnemyDivisionAntiAirSaturation`, and `PRESS_HOME` anchors around adrift sister hulls.",
        },
        "div-voidstrike": {
            "domains": ["T", "F"],
            "operators": [],
            "summary": "Outputs `lastVoidstrikePackageMass` (F) and `lastVoidstrikeEffectiveSpeed` (T) into division state while running 6-stage carrier strike marshaling, `SPLIT_TARGETS` sub-package distribution, and `LIGHT_25` CAS reserve.",
            "gap": "Wired (`SC-INV-10`): `computeAntiAaEvasionWaypoint` dynamically scales keep-out (`460..1180u`) from `ShipFirepowerRose` directional `pdRange` & `hybridRange` and live readiness.",
        },
        "div-navigator": {
            "domains": ["T", "S", "F", "C"],
            "operators": ["optimizeConvergenceStation", "optimizeStationAlongArc", "evaluatePoint", "evaluateBlindSpotAdvantage", "evaluateNetSpaceControlAtPoint", "computeEnemySpawnCorridorDanger", "updateDivisionZonesAndRankRelief", "computeEnemyScreeningPocketDepth", "resolveEffectivePursuitAggression", "findUnshieldedSternThreatForDivision", "isShipEnginesAdriftOrCrippled"],
            "summary": "Places standoff/flank/screen stations (including stepped-formation gun-range standoff compensation for Echelons/Wedges, 2-rank Offensive Spearhead & Defensive Relief slot projections, and per-ship weapon-range `computeConstituentStandoffOffset`, mirrored allocation-free into `computeC2OverlayDivisionSlots`). Under entry boost hold the entry axis; `coveredEntrySpacing` can tighten a line abreast within mutual point-defense range and hull clearance (C2-INV-51). Defensive relief samples, helm stations and Warroom previews measure the selected depth from the holding rank (`computeReliefOrigin`, C2-INV-50).",
            "gap": "Wired (`C2-INV-15`, `C2-INV-16` & `C2-INV-17`): pre-entry concave-salient clamp, rear-blink/adrift screen interposition, 2-rank depth/frontage slots, `evaluateNetSpaceControlAtPoint`, and `convergenceFocalPoint` lead.",
        },
        "cap-crisis-straggler": {
            "domains": ["T", "S", "F", "C"],
            "operators": ["updateDivisionZonesAndRankRelief", "findUnshieldedSternThreatForDivision", "isShipEnginesAdriftOrCrippled"],
            "summary": "Reads `TacticalZoneType` / `ShipRankState`, `isShipEnginesAdriftOrCrippled`, and `isSlowFrontShieldHull`: forbids suicidal `RUN_QUICKLY` tail-turns on engine-crippled `FRONT`-shield hulls (keeping `FRONT` shields on the attacker) while healthy sisters step onto the `[adrift -> threat]` shield-cover chord.",
            "gap": "Wired (`C2-INV-15` & `C2-INV-17`): `safeZonePoint` extraction depth + adrift `FRONT`-shield helm protection + sister shield-chord bodyguarding.",
        },
        "cap-systems": {
            "domains": ["T", "F", "C"],
            "operators": ["evaluatePoint"],
            "summary": "Feeds `turnAgilityRatio` & `forwardMobilityBurstRatio` upward via `ShipSystemCoordinator` skill profiles, queries `evaluatePoint` along Synchronized Lance approach corridors, and aborts charges when `localForceRatio < 0.45` or `inEnemyReinforcementHazard`.",
            "gap": "Wired (`C2-INV-15`): `blinkMemberCount` discounts surface striker closure ETA in `OtcBattlePlanner.tryCreateStrikePlan`.",
        },
        "cap-intent-flags": {
            "domains": ["T", "S", "F", "C"],
            "operators": ["isPursuitIntoEnemySpacePermissible", "computeEnemyScreeningPocketDepth", "resolveEffectivePursuitAggression", "findUnshieldedSternThreatForDivision"],
            "summary": "Hull-size-agnostic TSFC pursuit discipline (`C2-INV-16`) plus Wingman 'Clear-My-Six' anti-blink cross-cover (`resolveShipAntiBlinkFocusOverride`, `C2-INV-17`), redirecting line-abreast neighbors and `TAKE_SCREENING_STATION` escorts onto close-range stern assassins.",
            "gap": "Wired (`C2-INV-15`, `C2-INV-16` & `C2-INV-17`): PD-blind missile focus, TSFC counter-attack survival horizon, and wingman stern-clear focus.",
        },
        "cap-pre-advance": {
            "domains": ["T", "S", "F"],
            "operators": ["findUnshieldedSternThreatForDivision", "isShipEnginesAdriftOrCrippled"],
            "summary": "Applies Naval Engine Telegraph speed caps (`1/3`, `1/2`, `FULL`, `FLANK`) and 60 Hz bow/broadside/anti-blink `FACING_OVERRIDE` (`evaluateLiveDirectFireThreat` weights unshielded stern-cone blinkers above distant frontal hints across `1.0x` Vanilla & scaled ranges).",
            "gap": "Wired (`C2-INV-17`): zero-trig dot-product stern-exposure priority pivots `FRONT` shields onto rear-engine assassins and collapses forward drift.",
        },
        "cap-post-advance": {
            "domains": ["T", "S", "F", "C"],
            "operators": ["isPursuitIntoEnemySpacePermissible", "resolveEffectivePursuitAggression"],
            "summary": "60 Hz Captain's Conn safety floor: `applyPocketAndPursuitCaptainVeto` (`1.0x` Vanilla & scaled ranges, reading `ship.getCaptain()` personality to block `maneuveringjets`/`USE_SYSTEM` & `ACCELERATE` into L/U crossfire pockets), Newtonian `v^2 / 2a` slot braking, anti-suicide `VENT_FLUX` veto, and 4x-speed torpedo shield/damper reflex.",
            "gap": "Wired (`C2-INV-16`): zero-trig, zero-allocation 60 Hz pocket/pursuit captain veto complements frame-exact projectile/torpedo reflexes.",
        },
        "basic-delegate": {
            "domains": ["T", "S", "F"],
            "operators": [],
            "summary": "Executes underlying `BasicShipAI` (or `AI Tweaks`) to integrate ship movement, shield/cloak state, weapon cooldowns, and Fog-of-War positions that feed next tick's Layer 0 TSFC sensors.",
            "gap": "Closes the 60 Hz physical feedback loop back into `ShipFirepowerRose` and `DivisionState` TSFC envelopes.",
        },
    }

    return {
        "pillars": pillars,
        "couplings": couplings,
        "parityRows": parity_rows,
        "nodeTsfc": node_tsfc,
    }


HTML_TEMPLATE = """<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="UTF-8" />
<meta name="viewport" content="width=device-width, initial-scale=1.0" />
<title>Starsector Division AI — End-to-End C2 Decision Tree, TSFC Relationships & Live Sensor Audit</title>
<style>
  :root {
    --bg: #080c14;
    --bg-elev: #0e1524;
    --bg-card: #121b2e;
    --bg-card-hover: #18243d;
    --border: #233252;
    --border-bright: #385284;
    --text: #e6edf7;
    --text-muted: #94a6c4;
    --text-dim: #647696;
    --accent-orch: #14b8a6;
    --accent-player: #f59e0b;
    --accent-otc: #38bdf8;
    --accent-div: #a855f7;
    --accent-cap: #22c55e;
    --accent-basic: #64748b;
    --status-wired: #22c55e;
    --status-blind: #f59e0b;
    --status-unwired: #ef4444;
    --flow-down: #38bdf8;
    --flow-up: #f472b6;
    --tsfc-t: #38bdf8;
    --tsfc-s: #2dd4bf;
    --tsfc-f: #f59e0b;
    --tsfc-c: #c084fc;
    --font-mono: 'JetBrains Mono', 'Cascadia Code', 'Consolas', monospace;
    --font-sans: 'Inter', -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, sans-serif;
  }

  * { box-sizing: border-box; }
  body {
    margin: 0;
    padding: 10px 12px;
    background: var(--bg);
    color: var(--text);
    font-family: var(--font-sans);
    font-size: 13px;
    line-height: 1.42;
    overflow-x: hidden;
  }

  .top-bar {
    display: flex;
    flex-wrap: wrap;
    justify-content: space-between;
    align-items: center;
    gap: 8px 12px;
    padding: 9px 14px;
    background: linear-gradient(180deg, #131d32 0%, #0d1422 100%);
    border: 1px solid var(--border);
    border-radius: 8px;
    margin-bottom: 8px;
  }
  .title-block h1 {
    margin: 0;
    font-size: 16.5px;
    font-weight: 700;
    color: #fff;
  }
  .title-block p {
    margin: 3px 0 0 0;
    font-size: 11.5px;
    color: var(--text-muted);
  }
  .meta-stamp {
    font-family: var(--font-mono);
    font-size: 10.5px;
    color: #7dd3fc;
  }

  .controls-row {
    display: flex;
    flex-wrap: wrap;
    gap: 7px;
    align-items: center;
  }
  .tab-btn, .filter-btn {
    background: var(--bg-card);
    color: var(--text-muted);
    border: 1px solid var(--border);
    padding: 6px 11px;
    border-radius: 6px;
    font-size: 11.5px;
    font-weight: 600;
    cursor: pointer;
    transition: all 0.14s ease;
  }
  .tab-btn:hover, .filter-btn:hover {
    background: var(--bg-card-hover);
    color: #fff;
    border-color: var(--border-bright);
  }
  .tab-btn.active {
    background: #1d3158;
    color: #fff;
    border-color: var(--accent-otc);
    box-shadow: 0 0 0 1px rgba(56, 189, 248, 0.25);
  }
  .search-input {
    background: #090e18;
    border: 1px solid var(--border);
    color: var(--text);
    padding: 6px 10px;
    border-radius: 6px;
    font-size: 12px;
    min-width: 205px;
  }
  .search-input:focus {
    outline: none;
    border-color: var(--accent-otc);
  }

  .legend-bar {
    display: flex;
    flex-wrap: wrap;
    gap: 12px;
    align-items: center;
    padding: 8px 14px;
    background: var(--bg-elev);
    border: 1px solid var(--border);
    border-radius: 6px;
    margin-bottom: 12px;
    font-size: 11px;
    color: var(--text-muted);
  }
  .legend-item { display: inline-flex; align-items: center; gap: 5px; }
  .dot { width: 9px; height: 9px; border-radius: 50%; display: inline-block; }

  .pill {
    display: inline-flex;
    align-items: center;
    gap: 4px;
    padding: 2px 7px;
    border-radius: 4px;
    font-size: 10.5px;
    font-weight: 600;
    font-family: var(--font-mono);
  }
  .pill-wired { background: rgba(34, 197, 94, 0.14); color: #4ade80; border: 1px solid rgba(34, 197, 94, 0.35); }
  .pill-blind { background: rgba(245, 158, 11, 0.15); color: #fbbf24; border: 1px solid rgba(245, 158, 11, 0.4); }
  .pill-unwired { background: rgba(239, 68, 68, 0.16); color: #f87171; border: 1px solid rgba(239, 68, 68, 0.45); }
  .pill-down { background: rgba(56, 189, 248, 0.14); color: #38bdf8; border: 1px solid rgba(56, 189, 248, 0.35); }
  .pill-up { background: rgba(244, 114, 182, 0.14); color: #f472b6; border: 1px solid rgba(244, 114, 182, 0.35); }

  .workspace {
    display: grid;
    grid-template-columns: 1fr 385px;
    gap: 14px;
    align-items: start;
  }
  @media (max-width: 1040px) {
    .workspace { grid-template-columns: 1fr; }
  }

  .tree-column { display: flex; flex-direction: column; gap: 12px; }

  .c2-layer {
    background: var(--bg-elev);
    border: 1px solid var(--border);
    border-radius: 8px;
    overflow: hidden;
  }
  .c2-layer-header {
    display: flex;
    justify-content: space-between;
    align-items: center;
    padding: 9px 14px;
    cursor: pointer;
    user-select: none;
    border-bottom: 1px solid var(--border);
  }
  .layer-orch .c2-layer-header { border-left: 4px solid var(--accent-orch); background: rgba(20, 184, 166, 0.08); }
  .layer-player .c2-layer-header { border-left: 4px solid var(--accent-player); background: rgba(245, 158, 11, 0.08); }
  .layer-otc .c2-layer-header { border-left: 4px solid var(--accent-otc); background: rgba(56, 189, 248, 0.08); }
  .layer-div .c2-layer-header { border-left: 4px solid var(--accent-div); background: rgba(168, 85, 247, 0.08); }
  .layer-cap .c2-layer-header { border-left: 4px solid var(--accent-cap); background: rgba(34, 197, 94, 0.08); }
  .layer-basic .c2-layer-header { border-left: 4px solid var(--accent-basic); background: rgba(100, 116, 139, 0.12); }

  .layer-title-group { display: flex; align-items: center; gap: 10px; }
  .layer-badge {
    font-family: var(--font-mono);
    font-size: 11px;
    font-weight: 700;
    padding: 2px 8px;
    border-radius: 4px;
    text-transform: uppercase;
  }
  .layer-orch .layer-badge { background: rgba(20, 184, 166, 0.22); color: #2dd4bf; }
  .layer-player .layer-badge { background: rgba(245, 158, 11, 0.22); color: #fbbf24; }
  .layer-otc .layer-badge { background: rgba(56, 189, 248, 0.22); color: #38bdf8; }
  .layer-div .layer-badge { background: rgba(168, 85, 247, 0.22); color: #c084fc; }
  .layer-cap .layer-badge { background: rgba(34, 197, 94, 0.22); color: #4ade80; }
  .layer-basic .layer-badge { background: rgba(148, 163, 184, 0.22); color: #cbd5e1; }

  .layer-title { font-size: 13.5px; font-weight: 700; color: #fff; }
  .layer-classes { font-family: var(--font-mono); font-size: 10.5px; color: var(--text-muted); }

  .c2-layer-body { padding: 12px 14px; display: flex; flex-direction: column; gap: 10px; }
  .c2-layer.collapsed .c2-layer-body { display: none; }

  .inheritance-bus {
    display: grid;
    grid-template-columns: 1fr 1fr;
    gap: 10px;
    padding: 8px 12px;
    background: #0a101d;
    border: 1px dashed var(--border-bright);
    border-radius: 6px;
    font-size: 11px;
  }
  .bus-col { display: flex; flex-direction: column; gap: 4px; }
  .bus-title { font-family: var(--font-mono); font-weight: 700; font-size: 11px; }
  .bus-down { color: var(--flow-down); }
  .bus-up { color: var(--flow-up); }
  .bus-items { color: var(--text-muted); line-height: 1.42; }
  .bus-items code {
    font-family: var(--font-mono);
    color: #dbeafe;
    background: rgba(255, 255, 255, 0.05);
    padding: 1px 4px;
    border-radius: 3px;
  }

  .node-grid {
    display: grid;
    grid-template-columns: repeat(auto-fill, minmax(275px, 1fr));
    gap: 9px;
  }
  .d-node {
    background: var(--bg-card);
    border: 1px solid var(--border);
    border-radius: 6px;
    padding: 9px 11px;
    cursor: pointer;
    transition: all 0.14s ease;
  }
  .d-node:hover { background: var(--bg-card-hover); border-color: var(--border-bright); }
  .d-node.selected {
    border-color: #38bdf8;
    box-shadow: 0 0 0 1px #38bdf8, 0 4px 14px rgba(0, 0, 0, 0.4);
    background: #172542;
  }
  .d-node.highlighted-wired { border-color: var(--status-wired); box-shadow: 0 0 0 1px var(--status-wired); }
  .d-node.highlighted-missing { border-color: var(--status-unwired); box-shadow: 0 0 0 1px var(--status-unwired); }
  .d-node.dimmed { opacity: 0.24; }

  .node-top { display: flex; justify-content: space-between; align-items: flex-start; gap: 6px; margin-bottom: 4px; }
  .node-step {
    font-family: var(--font-mono);
    font-size: 10.5px;
    font-weight: 700;
    padding: 1px 6px;
    border-radius: 3px;
    background: rgba(255, 255, 255, 0.08);
    color: #fff;
    white-space: nowrap;
  }
  .node-title { font-weight: 700; font-size: 12.5px; color: #fff; flex: 1; }
  .node-loc { font-family: var(--font-mono); font-size: 10px; color: #7dd3fc; word-break: break-word; }
  .node-desc { font-size: 11.5px; color: var(--text-muted); margin: 5px 0 6px 0; }
  .node-code {
    font-family: var(--font-mono);
    font-size: 10.5px;
    color: #cbd5e1;
    background: rgba(0, 0, 0, 0.28);
    padding: 5px 7px;
    border-radius: 4px;
    margin-bottom: 6px;
    border-left: 2px solid var(--border-bright);
    white-space: pre-wrap;
  }
  .node-tags { display: flex; flex-wrap: wrap; gap: 4px; }

  .sidebar {
    position: sticky;
    top: 14px;
    display: flex;
    flex-direction: column;
    gap: 12px;
    max-height: calc(100vh - 28px);
    overflow-y: auto;
  }
  .panel-card {
    background: var(--bg-elev);
    border: 1px solid var(--border);
    border-radius: 8px;
    padding: 12px 14px;
  }
  .panel-card h2 {
    margin: 0 0 8px 0;
    font-size: 13.5px;
    font-weight: 700;
    color: #fff;
    display: flex;
    justify-content: space-between;
    align-items: center;
    gap: 8px;
  }
  .detail-kv { margin-bottom: 8px; }
  .detail-label {
    font-size: 10.5px;
    font-weight: 700;
    text-transform: uppercase;
    letter-spacing: 0.4px;
    color: var(--text-dim);
    margin-bottom: 3px;
  }
  .detail-val { font-size: 12px; color: var(--text); }
  .detail-code {
    font-family: var(--font-mono);
    font-size: 11px;
    background: #080c14;
    border: 1px solid var(--border);
    padding: 7px 9px;
    border-radius: 5px;
    color: #bae6fd;
    white-space: pre-wrap;
    line-height: 1.4;
  }

  .sensor-group-title {
    font-size: 11px;
    font-weight: 700;
    text-transform: uppercase;
    color: var(--text-muted);
    margin: 10px 0 5px 0;
    padding-bottom: 3px;
    border-bottom: 1px solid var(--border);
  }
  .sensor-list { display: flex; flex-direction: column; gap: 5px; }
  .sensor-row {
    display: flex;
    justify-content: space-between;
    align-items: center;
    gap: 8px;
    padding: 6px 8px;
    background: var(--bg-card);
    border: 1px solid var(--border);
    border-radius: 5px;
    cursor: pointer;
  }
  .sensor-row:hover { background: var(--bg-card-hover); border-color: var(--border-bright); }
  .sensor-row.active { border-color: #38bdf8; background: #172746; }
  .sensor-name { font-family: var(--font-mono); font-size: 11.5px; font-weight: 600; color: #fff; }
  .sensor-sub { font-size: 10px; color: var(--text-muted); }

  .matrix-table {
    width: 100%;
    border-collapse: collapse;
    font-size: 11.5px;
    margin-top: 6px;
  }
  .matrix-table th, .matrix-table td {
    border: 1px solid var(--border);
    padding: 6px 8px;
    text-align: left;
    vertical-align: top;
  }
  .matrix-table th { background: #10192b; color: #fff; font-weight: 700; position: sticky; top: 0; }
  .matrix-table td { background: var(--bg-card); color: var(--text-muted); }

  .enum-grid {
    display: grid;
    grid-template-columns: repeat(auto-fill, minmax(260px, 1fr));
    gap: 8px;
    margin-bottom: 14px;
  }
  .enum-card {
    background: var(--bg-card);
    border: 1px solid var(--border);
    border-radius: 6px;
    padding: 8px 10px;
  }
  .enum-head {
    display: flex;
    justify-content: space-between;
    font-family: var(--font-mono);
    font-size: 11.5px;
    font-weight: 700;
    color: #fff;
    margin-bottom: 5px;
  }
  .enum-vals {
    font-family: var(--font-mono);
    font-size: 10.5px;
    color: var(--text-muted);
    line-height: 1.45;
  }


  /* TSFC Domain Palette & Relationship Styling */

  .dom-filter-group {
    display: inline-flex;
    align-items: center;
    gap: 5px;
    padding-left: 8px;
    border-left: 1px solid var(--border);
  }
  .dom-btn {
    font-family: var(--font-mono);
    font-size: 11px;
    font-weight: 700;
    padding: 3px 8px;
    border-radius: 4px;
    cursor: pointer;
    border: 1px solid var(--border);
    background: var(--bg-card);
    color: var(--text-muted);
    transition: all 0.14s ease;
  }
  .dom-btn:hover { border-color: var(--border-bright); color: #fff; }
  .dom-btn-T.active, .pill-dom-T { background: rgba(56, 189, 248, 0.18); color: #7dd3fc; border: 1px solid rgba(56, 189, 248, 0.55); }
  .dom-btn-S.active, .pill-dom-S { background: rgba(45, 212, 191, 0.18); color: #5eead4; border: 1px solid rgba(45, 212, 191, 0.55); }
  .dom-btn-F.active, .pill-dom-F { background: rgba(245, 158, 11, 0.18); color: #fcd34d; border: 1px solid rgba(245, 158, 11, 0.55); }
  .dom-btn-C.active, .pill-dom-C { background: rgba(192, 132, 252, 0.18); color: #d8b4fe; border: 1px solid rgba(192, 132, 252, 0.55); }

  .pill-dom {
    display: inline-flex;
    align-items: center;
    justify-content: center;
    font-family: var(--font-mono);
    font-size: 10px;
    font-weight: 700;
    padding: 1px 5px;
    border-radius: 3px;
    line-height: 1.3;
  }
  .pill-op {
    background: rgba(99, 102, 241, 0.15);
    color: #a5b4fc;
    border: 1px solid rgba(99, 102, 241, 0.42);
    cursor: pointer;
  }
  .pill-op:hover { background: rgba(99, 102, 241, 0.28); color: #fff; }

  .d-node.highlighted-domain {
    border-color: #38bdf8;
    box-shadow: 0 0 0 1px rgba(56, 189, 248, 0.55);
  }
  .d-node.highlighted-operator {
    border-color: #818cf8;
    box-shadow: 0 0 0 1px #818cf8;
  }

  .tsfc-layout {
    display: flex;
    flex-direction: column;
    gap: 14px;
    margin-bottom: 14px;
  }
  .tsfc-top-grid {
    display: grid;
    grid-template-columns: 1fr 380px;
    gap: 14px;
    align-items: start;
  }
  @media (max-width: 1120px) {
    .tsfc-top-grid { grid-template-columns: 1fr; }
  }
  .tsfc-svg-wrap {
    width: 100%;
    overflow-x: auto;
    background: #070b13;
    border: 1px solid var(--border);
    border-radius: 6px;
    padding: 6px;
  }
  .tsfc-pillar-grid {
    display: grid;
    grid-template-columns: repeat(auto-fit, minmax(290px, 1fr));
    gap: 10px;
  }
  .tsfc-pillar-card {
    background: var(--bg-card);
    border: 1px solid var(--border);
    border-radius: 6px;
    padding: 10px 12px;
    cursor: pointer;
    transition: all 0.14s ease;
  }
  .tsfc-pillar-card:hover { background: var(--bg-card-hover); border-color: var(--border-bright); }
  .tsfc-pillar-card.selected { box-shadow: 0 0 0 1px #38bdf8; background: #162440; }

  .coupling-strip {
    display: grid;
    grid-template-columns: repeat(auto-fit, minmax(265px, 1fr));
    gap: 9px;
    margin-top: 10px;
  }
  .coupling-card {
    background: #0b1220;
    border: 1px dashed var(--border-bright);
    border-radius: 6px;
    padding: 8px 10px;
  }
  .svg-node { cursor: pointer; transition: opacity 0.15s ease; }
  .svg-node:hover rect { filter: brightness(1.22); }
  .svg-edge { transition: opacity 0.15s ease, stroke-width 0.15s ease; }
  .hidden { display: none !important; }
</style>
</head>
<body>

<div class="top-bar">
  <div class="title-block">
    <h1>Starsector Division AI — End-to-End C2 Decision Tree & Live Sensor Audit</h1>
    <p>
      Auto-generated from live Java source (`scripts/build_decision_tree_viewer.py`) &middot;
      <span class="meta-stamp" id="metaStamp"></span>
    </p>
  </div>
  <div class="controls-row">
    <button class="tab-btn active" data-mode="all" onclick="setViewMode('all')">6-Layer C2 Tree</button>
    <button class="tab-btn" data-mode="tsfc" onclick="setViewMode('tsfc')">TSFC Relationships</button>
    <button class="tab-btn" data-mode="blindspots" onclick="setViewMode('blindspots')">Blindspots &amp; Unwired</button>
    <button class="tab-btn" data-mode="authority" onclick="setViewMode('authority')">Authority Matrix</button>
    <button class="tab-btn" data-mode="audit" onclick="setViewMode('audit')">Live Source Audit</button>
    <input type="text" class="search-input" id="searchInput" placeholder="Filter nodes, fields, intents..." oninput="handleSearch(this.value)" />
    <button class="filter-btn" onclick="clearSelection()">Reset</button>
  </div>
</div>

<div class="legend-bar">
  <span class="legend-item"><span class="dot" style="background:var(--accent-orch)"></span> <strong>L0:</strong> Orchestrator &amp; Waves</span>
  <span class="legend-item"><span class="dot" style="background:var(--accent-player)"></span> <strong>L1:</strong> Player, Doctrine &amp; Succession</span>
  <span class="legend-item"><span class="dot" style="background:var(--accent-otc)"></span> <strong>L2:</strong> OTC (`OtcAI` / `OtcBattlePlanner`)</span>
  <span class="legend-item"><span class="dot" style="background:var(--accent-div)"></span> <strong>L3:</strong> Division &amp; Voidstrike</span>
  <span class="legend-item"><span class="dot" style="background:var(--accent-cap)"></span> <strong>L4:</strong> Ship Captain &amp; Systems</span>
  <span class="legend-item"><span class="dot" style="background:var(--accent-basic)"></span> <strong>L5:</strong> BasicShipAI &amp; Engine</span>
  <span style="margin-left:auto; display:flex; gap:8px; flex-wrap:wrap;">
    <span class="pill pill-down">&darr; Downward C2</span>
    <span class="pill pill-up">&uarr; Upward Telemetry / Veto</span>
    <span class="pill pill-wired">Wired Sensor</span>
    <span class="pill pill-blind">Partial / Blindspot</span>
    <span class="pill pill-unwired">Unwired (0 AI Reads)</span>
    <span class="dom-filter-group" title="Filter C2 Tree or Source Audit by TSFC Domain">
      <span style="font-size:10.5px;color:var(--text-dim);font-family:var(--font-mono);">TSFC:</span>
      <button class="dom-btn dom-btn-T" id="domBtn_T" onclick="toggleDomainFilter('T')">T · Time</button>
      <button class="dom-btn dom-btn-S" id="domBtn_S" onclick="toggleDomainFilter('S')">S · Space</button>
      <button class="dom-btn dom-btn-F" id="domBtn_F" onclick="toggleDomainFilter('F')">F · Firepower</button>
      <button class="dom-btn dom-btn-C" id="domBtn_C" onclick="toggleDomainFilter('C')">C · Convergence</button>
    </span>
  </span>
</div>


<!-- TSFC Relationships & Decision-Making Architecture View -->
<div id="tsfcDrawer" class="tsfc-layout hidden">
  <div class="tsfc-top-grid">
    <div class="panel-card">
      <h2>
        <span>End-to-End TSFC &harr; C2 Decision-Making Flow Graph (Interactive)</span>
        <span style="font-size:11px; color:var(--text-muted); font-weight:400;">Click any Domain, Operator, or C2 Layer node to trace edges &amp; live code</span>
      </h2>
      <div class="tsfc-svg-wrap" id="tsfcGraphContainer"></div>
      <div class="coupling-strip" id="tsfcCouplingStrip"></div>
    </div>

    <div class="panel-card" style="position:sticky; top:14px;">
      <h2>
        <span id="tsfcInspTitle">TSFC Relationship Inspector</span>
        <span class="pill pill-down" id="tsfcInspBadge">T &middot; S &middot; F &middot; C</span>
      </h2>
      <div id="tsfcInspBody"></div>
    </div>
  </div>

  <div class="panel-card">
    <h2>
      <span>The Four TSFC Domains — Live Source Formulas, Mutual Pinching &amp; C2 Blindspots</span>
      <span class="meta-stamp">Click any domain card to filter or jump to C2 Tree</span>
    </h2>
    <div class="tsfc-pillar-grid" id="tsfcPillarGrid"></div>
  </div>

  <div class="panel-card">
    <h2>
      <span>Warroom Overlay vs. Human C2 vs. Convergence OTC Parity &amp; Mod Improvement Opportunities</span>
      <span class="meta-stamp">Direct guide for wiring missing TSFC relationships</span>
    </h2>
    <div style="overflow-x:auto;">
      <table class="matrix-table" id="tsfcParityTable">
        <thead>
          <tr>
            <th>TSFC Capability / Signal</th>
            <th>Domains</th>
            <th>Warroom Overlay (`TsfcWarroomRenderer`)</th>
            <th>Human OTC C2 (`!useConvergence`)</th>
            <th>Convergence OTC C2 (`useConvergence`)</th>
            <th>Status</th>
            <th>Actionable Opportunity for Divisions Mod</th>
          </tr>
        </thead>
        <tbody id="tsfcParityBody"></tbody>
      </table>
    </div>
  </div>

  <div class="panel-card">
    <h2>
      <span>Live-Scanned `BattlefieldFirepowerEvaluator` &amp; `OtcAI` TSFC Synthesis Operators</span>
      <span class="meta-stamp" id="tsfcOpCountStamp"></span>
    </h2>
    <div style="overflow-x:auto;">
      <table class="matrix-table" id="tsfcOperatorTable">
        <thead>
          <tr>
            <th>Operator Method &amp; Declaration</th>
            <th>Domains</th>
            <th>Role</th>
            <th>Mathematical Synthesis / Gate</th>
            <th>AI Calls</th>
            <th>BFE / UI</th>
            <th>Connected C2 Tree Nodes (Click to Jump)</th>
          </tr>
        </thead>
        <tbody id="tsfcOperatorBody"></tbody>
      </table>
    </div>
  </div>
</div>

<!-- C2 Authority Matrix Drawer -->
<div id="authorityDrawer" class="panel-card hidden" style="margin-bottom:14px;">
  <h2>C2 Authority & Standoff Inheritance Matrix (`PermanentDivisionManager` &rarr; `OtcBattlePlanner` &rarr; `DivisionCommanderAI`)</h2>
  <table class="matrix-table">
    <thead>
      <tr>
        <th>OTC Authority Scheme</th>
        <th>`isBinding()`</th>
        <th>`allowsPositioning()`</th>
        <th>`allowsRetasking()`</th>
        <th>Main Effort (`FORM_LINE`)</th>
        <th>Supporting Divisions (`ENGAGE_ASSIGNED`)</th>
        <th>Reserve / Reinforce / Strike Vetoes &amp; Shock</th>
      </tr>
    </thead>
    <tbody>
      <tr>
        <td><strong>1. Positive Control</strong><br><code>POSITIVE_CONTROL</code></td>
        <td><span class="pill pill-wired">true</span></td>
        <td><span class="pill pill-wired">true</span></td>
        <td><span class="pill pill-wired">true</span></td>
        <td>Forces <code>FORM_LINE_AND_FIX</code> + OTC Fixing Station (unless <code>OPEN_FLOTILLA</code>)</td>
        <td>Forces <code>CLOSE_AND_ENGAGE</code> / <code>STANDOFF</code> + OTC Station (<code>task.station</code>)</td>
        <td>Binding orders; only hard survival (<code>HAUL_OUT_TO_VENT</code>) or active gun contact vetoes <code>MARSHAL</code>/<code>HOLD_RESERVE</code></td>
      </tr>
      <tr>
        <td><strong>2. Command by Direction</strong><br><code>COMMAND_BY_DIRECTION</code></td>
        <td><span class="pill pill-wired">true</span></td>
        <td><span class="pill pill-wired">true</span></td>
        <td><span class="pill pill-wired">true</span></td>
        <td>Holds OTC primary threat (<code>FORM_LINE_AND_FIX</code> on <code>task.station</code>), unless <code>OPEN_FLOTILLA</code></td>
        <td><strong>Target-only</strong> (<code>ENGAGE_ASSIGNED</code> &amp; <code>FLANK</code> check <code>auth == POSITIVE_CONTROL</code> at <code>L3303/3322</code> &amp; return <code>false</code> after <code>resolveOtcTarget</code>)</td>
        <td><code>MARSHAL</code> &amp; <code>REINFORCE</code> are binding (<code>isBinding() == true</code>); division runs own mission &amp; route for general engagement</td>
      </tr>
      <tr>
        <td><strong>3. Command by Negation</strong><br><code>COMMAND_BY_NEGATION</code></td>
        <td><span class="pill pill-unwired">false</span></td>
        <td><span class="pill pill-wired">true</span></td>
        <td><span class="pill pill-wired">true</span></td>
        <td>Holds OTC primary threat on <code>FORM_LINE</code>, unless <code>OPEN_FLOTILLA</code></td>
        <td>Division chooses own target unless overkilling; <code>ENGAGE_ASSIGNED</code>/<code>FLANK</code> return <code>false</code></td>
        <td>Non-binding (<code>isBinding() == false</code>): division declines <code>REINFORCE</code> if <code>avgFlux &gt;= 58%</code> or <code>localRatio &lt; 1.0x</code>, and declines <code>MARSHAL</code> via <code>!acceptsStrikeRequest</code></td>
      </tr>
      <tr>
        <td><strong>4. Fire Distribution Only</strong><br><code>FIRE_DISTRIBUTION_ONLY</code></td>
        <td><span class="pill pill-wired">true</span></td>
        <td><span class="pill pill-unwired">false</span></td>
        <td><span class="pill pill-unwired">false</span></td>
        <td>Designates <code>targetEnemyDivision</code> only (<code>!allowsPositioning()</code>); never forces static <code>FORM_LINE_AND_FIX</code> station</td>
        <td>Deconflicts targets via Overkill Cap (<code>distributeFire</code>); zero spatial station overrides</td>
        <td>No OTC spatial stations, no OTC reserve hold, no OTC reinforcement retasking (<code>!allowsRetasking()</code>)</td>
      </tr>
      <tr>
        <td><strong>Disrupted / Detached State</strong><br><code>isOtcDisabled</code> / <code>otcActiveDivCount == 0</code></td>
        <td><span class="pill pill-blind">suspended</span></td>
        <td><span class="pill pill-unwired">suspended</span></td>
        <td><span class="pill pill-unwired">suspended</span></td>
        <td>Destruction suspends orders (flagship / other): regular 60s / 30s; Convergence 20s / 10s. Retreat adds no disruption.</td>
        <td>100% division-level target selection (<code>findBestEnemyDivisionFor</code>) &amp; mission execution</td>
        <td>Each division acts on own sensors + Step 7 local mutual support until <code>selectSuccessorShipByHierarchy</code> restores OTC</td>
      </tr>
    </tbody>
  </table>
</div>

<!-- Full Live Source Audit View (All Model Fields & Live Enums) -->
<div id="auditDrawer" class="hidden">
  <div class="panel-card" style="margin-bottom:14px;">
    <h2>
      <span>Live Extracted C2 &amp; Tactical Enums (`DivisionModel.java` &amp; `PermanentDivisionManager.java`)</span>
      <span id="enumCountLabel" class="meta-stamp"></span>
    </h2>
    <div class="enum-grid" id="enumGrid"></div>
  </div>

  <div class="panel-card" style="margin-bottom:14px;">
    <h2>
      <span>Complete `DivisionState` &amp; `BattleGroupState` Field Wiring Table (Auto-Scanned Across All 41 Java Files)</span>
      <div style="display:flex; gap:6px;">
        <button class="filter-btn" onclick="setAuditFilter('all')">All Fields</button>
        <button class="filter-btn" onclick="setAuditFilter('zero_ai')">0 AI Decision Reads</button>
        <button class="filter-btn" onclick="setAuditFilter('wired_ai')">&ge;1 AI Decision Reads</button>
      </div>
    </h2>
    <div style="max-height:640px; overflow-y:auto;">
      <table class="matrix-table" id="auditTable">
        <thead>
          <tr>
            <th>Owner &amp; Line</th>
            <th>Field Name &amp; Type</th>
            <th>TSFC</th>
            <th>AI Decision Reads</th>
            <th>BFE Reads</th>
            <th>UI/Log/Music Reads</th>
            <th>Writes</th>
            <th>Sample AI / BFE Call Sites</th>
          </tr>
        </thead>
        <tbody id="auditTableBody"></tbody>
      </table>
    </div>
  </div>
</div>

<!-- Main Tree + Inspector Workspace -->
<div class="workspace" id="mainWorkspace">
  <div class="tree-column" id="treeColumn"></div>

  <div class="sidebar">
    <div class="panel-card" id="inspectorPanel">
      <h2>
        <span id="inspTitle">Select any Decision Node or Sensor</span>
        <span class="pill pill-down" id="inspLayerBadge">Inspector</span>
      </h2>
      <div id="inspBody">
        <p style="color:var(--text-muted); margin:0;">
          Click any <strong>Decision Node</strong> on the left to inspect its live method line numbers, thresholds, upward/downward C2 inheritance, and sensor wiring.<br><br>
          Click any <strong>Sensor</strong> below to highlight every node in the 6-layer tree that reads it (<span style="color:var(--status-wired)">green</span>) vs. nodes where it is missing (<span style="color:var(--status-unwired)">red</span>), plus exact <code>File.java:line</code> call sites extracted from your code.
        </p>
      </div>
    </div>

    <div class="panel-card">
      <h2>
        <span>Live Sensor &amp; Telemetry Matrix</span>
        <span style="font-size:10.5px; color:var(--text-muted); font-weight:400;">Auto-classified from code</span>
      </h2>
      <div id="sensorMatrixContainer"></div>
    </div>
  </div>
</div>

<script>
const BUILD_DATA = __BUILD_DATA_JSON__;
const C2_LAYERS = BUILD_DATA.layers;
const SENSORS = BUILD_DATA.sensors;
const ENUMS = BUILD_DATA.enums;
const ALL_FIELDS = BUILD_DATA.allFields;

const TSFC_DATA = BUILD_DATA.tsfc;
const TSFC_OPERATORS = BUILD_DATA.tsfcOperators;

let activeDomainFilter = null;   // 'T' | 'S' | 'F' | 'C' | null
let activeOperatorId = null;     // operator method name | null
let activeTsfcFocus = { kind: 'pillar', id: 'T' }; // for TSFC tab inspector & SVG graph
let auditDomainFilter = 'all';

function domPillsHtml(domains, clickable) {
  return (domains || []).map(d => {
    const clickAttr = clickable ? `style="cursor:pointer" onclick="event.stopPropagation(); toggleDomainFilter('${d}')"` : '';
    return `<span class="pill-dom pill-dom-${escapeHtml(d)}" ${clickAttr}>${escapeHtml(d)}</span>`;
  }).join(' ');
}

function toggleDomainFilter(dom) {
  if (activeDomainFilter === dom) {
    activeDomainFilter = null;
  } else {
    activeDomainFilter = dom;
    activeSensorId = null;
    activeOperatorId = null;
  }
  updateDomainFilterButtons();
  if (currentViewMode === 'audit') {
    auditDomainFilter = activeDomainFilter || 'all';
    renderAuditTable();
  } else if (currentViewMode === 'tsfc') {
    if (activeDomainFilter) selectTsfcFocus('pillar', activeDomainFilter);
    else renderTsfcView();
  } else {
    renderTree();
    renderSensors();
    if (activeDomainFilter) {
      const p = TSFC_DATA.pillars.find(x => x.id === activeDomainFilter);
      if (p) showDomainInMainInspector(p);
    }
  }
}

function updateDomainFilterButtons() {
  ['T', 'S', 'F', 'C'].forEach(d => {
    const btn = document.getElementById('domBtn_' + d);
    if (btn) btn.classList.toggle('active', activeDomainFilter === d);
  });
}

function showDomainInMainInspector(p) {
  const matchedNodes = [];
  C2_LAYERS.forEach(l => {
    l.nodes.forEach(n => {
      const nt = TSFC_DATA.nodeTsfc[n.id];
      if (nt && nt.domains.includes(p.id)) {
        matchedNodes.push(`<span style="cursor:pointer;color:#7dd3fc;" onclick="jumpToTreeNode('${n.id}')">&bull; ${escapeHtml(n.step)} ${escapeHtml(n.title)}</span>`);
      }
    });
  });
  const matchedOps = TSFC_OPERATORS.filter(o => o.domains.includes(p.id));
  document.getElementById('inspTitle').textContent = p.name;
  document.getElementById('inspLayerBadge').textContent = `Domain ${p.id}`;
  document.getElementById('inspBody').innerHTML = `
    <div class="detail-kv">
      <div class="detail-label">Core Producer Anchors</div>
      <div class="detail-val"><code>${escapeHtml(p.anchor)}</code></div>
    </div>
    <div class="detail-kv">
      <div class="detail-label">Live Domain Equations</div>
      <div class="detail-code">${escapeHtml(p.baseFormula)}</div>
    </div>
    <div class="detail-kv">
      <div class="detail-label">Cross-Domain Pinching &amp; Coupling</div>
      <div class="detail-val">${escapeHtml(p.crossPinch)}</div>
    </div>
    <div class="detail-kv">
      <div class="detail-label">Synthesis Operators (${matchedOps.length})</div>
      <div class="detail-val">${matchedOps.map(o => `<span class="pill pill-op" style="margin:2px;" onclick="selectOperatorOnTree('${o.id}')">${escapeHtml(o.id)} (${o.aiCallCount})</span>`).join(' ')}</div>
    </div>
    <div class="detail-kv">
      <div class="detail-label" style="color:var(--status-wired)">C2 Nodes Driven by ${escapeHtml(p.id)} (${matchedNodes.length})</div>
      <div class="detail-val">${matchedNodes.join('<br>')}</div>
    </div>
    <div class="detail-kv">
      <div class="detail-label" style="color:var(--status-blind)">Current C2 Blindspots</div>
      <div class="detail-val">${escapeHtml(p.blindspots)}</div>
    </div>
  `;
}

function selectOperatorOnTree(opId) {
  const op = TSFC_OPERATORS.find(o => o.id === opId);
  if (!op) return;
  if (currentViewMode === 'tsfc') {
    setViewMode('all');
  }
  activeOperatorId = (activeOperatorId === opId) ? null : opId;
  activeSensorId = null;
  activeDomainFilter = null;
  activeNodeId = null;
  updateDomainFilterButtons();
  renderTree();
  renderSensors();

  if (!activeOperatorId) return;

  const sites = op.aiCallSites.length
    ? op.aiCallSites.map(s => `${s.cite}  ${s.code}`).join('\\n')
    : '(Called inside BattlefieldFirepowerEvaluator — 0 direct external AI calls)';

  document.getElementById('inspTitle').textContent = `Operator: ${op.id}()`;
  document.getElementById('inspLayerBadge').textContent = `${op.aiCallCount} AI calls`;
  document.getElementById('inspBody').innerHTML = `
    <div class="detail-kv">
      <div class="detail-label">Declaration &amp; TSFC Domains</div>
      <div class="detail-val"><code>${escapeHtml(op.declAnchor)}</code> &nbsp; ${domPillsHtml(op.domains, true)}</div>
    </div>
    <div class="detail-kv">
      <div class="detail-label">Mathematical Synthesis / Gate</div>
      <div class="detail-code">${escapeHtml(op.formula)}</div>
    </div>
    <div class="detail-kv">
      <div class="detail-label">Connected C2 Decision Nodes</div>
      <div class="detail-val">${op.linkedNodes.map(nid => `<span class="pill pill-op" style="margin:2px;" onclick="jumpToTreeNode('${nid}')">${escapeHtml(nid)}</span>`).join(' ')}</div>
    </div>
    <div class="detail-kv">
      <div class="detail-label">Live AI Call Sites (${op.aiCallCount} AI / ${op.bfeCallCount} BFE / ${op.uiCallCount} UI)</div>
      <div class="detail-code">${escapeHtml(sites)}</div>
    </div>
  `;
}

function jumpToTreeNode(nodeId) {
  let foundNode = null;
  let foundLayer = null;
  C2_LAYERS.forEach(l => {
    l.nodes.forEach(n => {
      if (n.id === nodeId) {
        foundNode = n;
        foundLayer = l;
      }
    });
  });
  if (!foundNode) return;
  activeOperatorId = null;
  activeDomainFilter = null;
  updateDomainFilterButtons();
  setViewMode('all');
  selectNode(foundNode, foundLayer);
  setTimeout(() => {
    const el = document.getElementById('treeNode_' + nodeId);
    if (el) el.scrollIntoView({ behavior: 'smooth', block: 'center' });
  }, 40);
}

function selectTsfcFocus(kind, id) {
  activeTsfcFocus = { kind, id };
  renderTsfcGraph();
  renderTsfcInspector();
  document.querySelectorAll('.tsfc-pillar-card').forEach(el => {
    el.classList.toggle('selected', kind === 'pillar' && el.dataset.dom === id);
  });
}

function renderTsfcGraph() {
  const container = document.getElementById('tsfcGraphContainer');
  if (!container) return;

  // 4-Column Interactive SVG Architecture Diagram (940 x 500)
  const W = 940, H = 505;
  const colX = { raw: 14, dom: 218, op: 446, c2: 722 };

  const rawBoxes = [
    { id: 'raw-kin', y: 38, h: 86, title: 'Ship Kinematics & Systems', sub: 'MaxSpeed, TurnRate, Burn/Blink', doms: ['T'], stroke: '#64748b' },
    { id: 'raw-ehp', y: 148, h: 86, title: 'Hull, Shield, Armor & Map', sub: 'EHP, Anvil DR, Front/Omni, Edges', doms: ['S'], stroke: '#64748b' },
    { id: 'raw-wep', y: 258, h: 86, title: '24-Sector Weapons & Wings', sub: 'Sust, Short, Alpha, PD, Hybrid', doms: ['F'], stroke: '#64748b' },
    { id: 'raw-c2',  y: 368, h: 86, title: 'Sticky FoW, Reserves & OTC', sub: '2.75s FoW, Spawn Gate, Convergence', doms: ['T','S','F','C'], stroke: '#64748b' },
  ];

  const domBoxes = [
    { id: 'T', y: 34,  h: 92, title: 'TIME (T)', sub: 'freeTimeR · dirTime[24] · engLvl', stroke: '#38bdf8', fill: 'rgba(56,189,248,0.14)' },
    { id: 'S', y: 146, h: 92, title: 'SPACE (S)', sub: '3-Tier ZoC · Seams · 4 Zones', stroke: '#2dd4bf', fill: 'rgba(45,212,191,0.14)' },
    { id: 'F', y: 258, h: 92, title: 'FIREPOWER (F)', sub: 'Roses · Cordon · In-Range Uptime', stroke: '#f59e0b', fill: 'rgba(245,158,11,0.14)' },
    { id: 'C', y: 370, h: 92, title: 'CONVERGENCE (C)', sub: 'sqrt(F*S)*T · Phase-Locked Kill-Box', stroke: '#c084fc', fill: 'rgba(192,132,252,0.15)' },
  ];

  const opGraphItems = [
    { id: 'getDirectionalTimeRadius',        y: 30,  h: 44, label: 'getDirectionalTimeRadius()',    doms: ['T'],             c2: ['c2-l2','c2-l3'], style: 'solid' },
    { id: 'computeEnemySpawnCorridorDanger', y: 82,  h: 44, label: 'computeEnemySpawnCorridor()',   doms: ['T','S'],         c2: ['c2-l0','c2-l2','c2-l3'], style: 'solid' },
    { id: 'evaluateNetSpaceControlAtPoint',  y: 134, h: 44, label: 'evaluateNetSpaceControl()',     doms: ['S'],             c2: ['c2-l3'], style: 'conv' },
    { id: 'updateDivisionZonesAndRankRelief',y: 186, h: 44, label: 'updateZonesAndRankRelief()',    doms: ['S','F'],         c2: ['c2-l2','c2-l3','c2-l4'], style: 'solid' },
    { id: 'evaluatePoint',                   y: 238, h: 44, label: 'evaluatePoint() & BlindSpot()', doms: ['F','S'],         c2: ['c2-l2','c2-l3','c2-l4'], style: 'solid' },
    { id: 'computeTradeSpaceForTimeOffset',  y: 290, h: 44, label: 'TradeSpace & GauntletSeam()',   doms: ['T','S','F'],     c2: ['c2-l2','c2-l3'], style: 'solid' },
    { id: 'evaluateTsfEngagementRatio',      y: 342, h: 44, label: 'evaluateTsfEngagementRatio()',  doms: ['T','S','F','C'], c2: ['c2-l2','c2-l3'], style: 'solid' },
    { id: 'computeEffectiveShipCombatPower', y: 394, h: 44, label: 'computeShipCombatPower() Grid', doms: ['T','S','F','C'], c2: ['c2-l1','c2-l2','c2-l3'], style: 'solid' },
    { id: 'computeConvergenceTargetScore',   y: 446, h: 44, label: 'ConvergenceTarget & Station()', doms: ['T','S','F','C'], c2: ['c2-l1','c2-l2','c2-l3'], style: 'conv' },
  ];

  const c2Boxes = [
    { id: 'c2-l0', layerIdx: 0, y: 28,  h: 62, title: 'L0: Orchestrator & Waves', sub: '10 Hz TSFC · FoW · Reserves', stroke: '#14b8a6', fill: 'rgba(20,184,166,0.13)' },
    { id: 'c2-l1', layerIdx: 1, y: 102, h: 68, title: 'L1: Doctrine & Convergence OTC', sub: 'Match Guns · Eliminate TSFC', stroke: '#f59e0b', fill: 'rgba(245,158,11,0.13)' },
    { id: 'c2-l2', layerIdx: 2, y: 182, h: 88, title: 'L2: OTC Strategy & Planner', sub: '6 Phases · Reinforce · Kill-Box', stroke: '#38bdf8', fill: 'rgba(56,189,248,0.14)' },
    { id: 'c2-l3', layerIdx: 3, y: 282, h: 98, title: 'L3: Division 13-Step & Nav', sub: 'Gauntlet · Standoff · Voidstrike', stroke: '#a855f7', fill: 'rgba(168,85,247,0.14)' },
    { id: 'c2-l4', layerIdx: 4, y: 392, h: 78, title: 'L4: Ship Captain & Systems', sub: 'Rank Relief · Flak Floor · Lance', stroke: '#22c55e', fill: 'rgba(34,197,94,0.13)' },
  ];

  const domColors = { T: '#38bdf8', S: '#2dd4bf', F: '#f59e0b', C: '#c084fc' };
  const domById = Object.fromEntries(domBoxes.map(b => [b.id, b]));
  const c2ById = Object.fromEntries(c2Boxes.map(b => [b.id, b]));

  function isFocusedEdge(edgeDoms, opId, c2Id) {
    if (!activeTsfcFocus) return true;
    if (activeTsfcFocus.kind === 'pillar') return edgeDoms.includes(activeTsfcFocus.id);
    if (activeTsfcFocus.kind === 'operator') return opId === activeTsfcFocus.id;
    if (activeTsfcFocus.kind === 'c2') return c2Id === activeTsfcFocus.id;
    return true;
  }

  let edgesSvg = '';

  // 1. Raw -> Domain edges
  rawBoxes.forEach(rb => {
    const x1 = colX.raw + 168, y1 = rb.y + rb.h * 0.5;
    rb.doms.forEach(d => {
      const db = domById[d];
      const x2 = colX.dom, y2 = db.y + db.h * 0.5;
      const hi = !activeTsfcFocus || (activeTsfcFocus.kind === 'pillar' && activeTsfcFocus.id === d);
      const op = hi ? 0.55 : 0.12;
      edgesSvg += `<path class="svg-edge" d="M ${x1} ${y1} C ${x1+24} ${y1}, ${x2-24} ${y2}, ${x2} ${y2}" fill="none" stroke="${domColors[d]}" stroke-width="${hi ? 1.6 : 1.0}" opacity="${op}" marker-end="url(#arr-${d})"/>`;
    });
  });

  // 2. Inter-Domain Vertical Coupling Arcs (S<->T, F->T, T->S, S->F, T/S/F->C)
  const interArcs = [
    { from: 'S', to: 'T', side: -14, color: '#2dd4bf', label: 'pinch' },
    { from: 'F', to: 'T', side: -22, color: '#f59e0b', label: 'cordon' },
    { from: 'T', to: 'S', side: 14,  color: '#38bdf8', label: 'potR' },
    { from: 'S', to: 'F', side: -14, color: '#2dd4bf', label: 'LOS' },
    { from: 'F', to: 'C', side: 14,  color: '#c084fc', label: 'TSF' },
  ];
  interArcs.forEach(ia => {
    const b1 = domById[ia.from], b2 = domById[ia.to];
    const cx = ia.side < 0 ? colX.dom + 8 : colX.dom + 174;
    const y1 = b1.y + b1.h * 0.5, y2 = b2.y + b2.h * 0.5;
    const hi = !activeTsfcFocus || (activeTsfcFocus.kind === 'pillar' && (activeTsfcFocus.id === ia.from || activeTsfcFocus.id === ia.to));
    edgesSvg += `<path d="M ${cx} ${y1} Q ${cx + ia.side * 1.9} ${(y1+y2)*0.5} ${cx} ${y2}" fill="none" stroke="${ia.color}" stroke-dasharray="3,3" stroke-width="${hi ? 1.5 : 1.0}" opacity="${hi ? 0.72 : 0.15}"/>`;
  });

  // 3. Domain -> Operator edges
  opGraphItems.forEach(op => {
    const x2 = colX.op, y2 = op.y + op.h * 0.5;
    op.doms.forEach(d => {
      const db = domById[d];
      const x1 = colX.dom + 182, y1 = db.y + db.h * 0.5;
      const hi = isFocusedEdge([d], op.id, null) && (activeTsfcFocus.kind !== 'c2' || op.c2.includes(activeTsfcFocus.id));
      const dash = op.style === 'conv' ? 'stroke-dasharray="5,3"' : '';
      edgesSvg += `<path class="svg-edge" d="M ${x1} ${y1} C ${x1+36} ${y1}, ${x2-36} ${y2}, ${x2} ${y2}" fill="none" stroke="${domColors[d]}" ${dash} stroke-width="${hi ? 1.8 : 1.0}" opacity="${hi ? 0.68 : 0.10}"/>`;
    });

    // 4. Operator -> C2 Layer edges
    const ox1 = colX.op + 230, oy1 = op.y + op.h * 0.5;
    const primaryDom = op.doms[op.doms.length - 1];
    op.c2.forEach(cid => {
      const cb = c2ById[cid];
      const cx2 = colX.c2, cy2 = cb.y + cb.h * 0.5;
      const hi = isFocusedEdge(op.doms, op.id, cid);
      const dash = op.style === 'conv' ? 'stroke-dasharray="5,3"' : '';
      edgesSvg += `<path class="svg-edge" d="M ${ox1} ${oy1} C ${ox1+32} ${oy1}, ${cx2-32} ${cy2}, ${cx2} ${cy2}" fill="none" stroke="${domColors[primaryDom]}" ${dash} stroke-width="${hi ? 1.9 : 1.0}" opacity="${hi ? 0.75 : 0.10}" marker-end="url(#arr-${primaryDom})"/>`;
    });
  });

  // 5. Explicit Unwired / Blindspot dashed red callout edge: F (PD/Hybrid Rose) -/-> L3 Channel B Voidstrike
  const fBox = domById['F'], l3Box = c2ById['c2-l3'];
  const gapHi = !activeTsfcFocus || (activeTsfcFocus.kind === 'pillar' && activeTsfcFocus.id === 'F') || (activeTsfcFocus.kind === 'c2' && activeTsfcFocus.id === 'c2-l3');
  edgesSvg += `<path d="M ${colX.dom + 182} ${fBox.y + 74} C ${colX.op + 80} ${fBox.y + 108}, ${colX.op + 170} ${l3Box.y + 82}, ${colX.c2} ${l3Box.y + 78}" fill="none" stroke="#ef4444" stroke-dasharray="4,4" stroke-width="${gapHi ? 1.8 : 1.0}" opacity="${gapHi ? 0.82 : 0.15}"/>`;

  // Render boxes
  let boxesSvg = '';

  // Column headers
  const headers = [
    { x: colX.raw + 84, text: '1. LIVE COMBAT TELEMETRY' },
    { x: colX.dom + 91, text: '2. TSFC COUPLED DOMAINS' },
    { x: colX.op + 115, text: '3. BFE / OTC SYNTHESIS OPERATORS' },
    { x: colX.c2 + 102, text: '4. C2 DECISION HIERARCHY' },
  ];
  headers.forEach(h => {
    boxesSvg += `<text x="${h.x}" y="18" text-anchor="middle" fill="#94a6c4" font-family="JetBrains Mono, monospace" font-size="9.5" font-weight="700">${h.text}</text>`;
  });

  rawBoxes.forEach(b => {
    boxesSvg += `
      <g transform="translate(${colX.raw}, ${b.y})">
        <rect width="168" height="${b.h}" rx="5" fill="#0d1424" stroke="${b.stroke}" stroke-width="1.2"/>
        <text x="9" y="24" fill="#e6edf7" font-family="Inter, sans-serif" font-size="11" font-weight="700">${escapeHtml(b.title)}</text>
        <text x="9" y="42" fill="#94a6c4" font-family="JetBrains Mono, monospace" font-size="9.2">${escapeHtml(b.sub)}</text>
        <text x="9" y="66" fill="#647696" font-family="JetBrains Mono, monospace" font-size="9">Feeds: ${b.doms.join(' · ')}</text>
      </g>`;
  });

  domBoxes.forEach(b => {
    const sel = activeTsfcFocus && activeTsfcFocus.kind === 'pillar' && activeTsfcFocus.id === b.id;
    boxesSvg += `
      <g class="svg-node" transform="translate(${colX.dom}, ${b.y})" onclick="selectTsfcFocus('pillar', '${b.id}')">
        <rect width="182" height="${b.h}" rx="6" fill="#0b1220"/>
        <rect width="182" height="${b.h}" rx="6" fill="${b.fill}" stroke="${b.stroke}" stroke-width="${sel ? 2.6 : 1.6}"/>
        <text x="11" y="26" fill="#ffffff" font-family="JetBrains Mono, monospace" font-size="12" font-weight="700">${escapeHtml(b.title)}</text>
        <text x="11" y="46" fill="#cbd5e1" font-family="JetBrains Mono, monospace" font-size="9.4">${escapeHtml(b.sub)}</text>
        <text x="11" y="72" fill="${b.stroke}" font-family="JetBrains Mono, monospace" font-size="9.2">Click to inspect couplings &rarr;</text>
      </g>`;
  });

  opGraphItems.forEach(op => {
    const fullOp = TSFC_OPERATORS.find(x => x.id === op.id);
    const calls = fullOp ? fullOp.aiCallCount : 0;
    const sel = activeTsfcFocus && activeTsfcFocus.kind === 'operator' && activeTsfcFocus.id === op.id;
    const stroke = op.style === 'conv' ? '#c084fc' : '#475569';
    boxesSvg += `
      <g class="svg-node" transform="translate(${colX.op}, ${op.y})" onclick="selectTsfcFocus('operator', '${op.id}')">
        <rect width="230" height="${op.h}" rx="5" fill="#0f182a" stroke="${sel ? '#38bdf8' : stroke}" stroke-width="${sel ? 2.3 : 1.25}"/>
        <text x="9" y="18" fill="#e2e8f0" font-family="JetBrains Mono, monospace" font-size="10.2" font-weight="700">${escapeHtml(op.label)}</text>
        <text x="9" y="34" fill="#94a6c4" font-family="JetBrains Mono, monospace" font-size="9.2">[${op.doms.join('·')}] · ${calls} AI calls${op.style === 'conv' ? ' · Conv OTC' : ''}</text>
      </g>`;
  });

  c2Boxes.forEach(b => {
    const sel = activeTsfcFocus && activeTsfcFocus.kind === 'c2' && activeTsfcFocus.id === b.id;
    boxesSvg += `
      <g class="svg-node" transform="translate(${colX.c2}, ${b.y})" onclick="selectTsfcFocus('c2', '${b.id}')">
        <rect width="204" height="${b.h}" rx="6" fill="#0b1220"/>
        <rect width="204" height="${b.h}" rx="6" fill="${b.fill}" stroke="${b.stroke}" stroke-width="${sel ? 2.5 : 1.5}"/>
        <text x="10" y="23" fill="#ffffff" font-family="Inter, sans-serif" font-size="11.2" font-weight="700">${escapeHtml(b.title)}</text>
        <text x="10" y="41" fill="#cbd5e1" font-family="JetBrains Mono, monospace" font-size="9.2">${escapeHtml(b.sub)}</text>
        <text x="10" y="${b.h - 10}" fill="${b.stroke}" font-family="JetBrains Mono, monospace" font-size="9">Inspect layer TSFC &rarr;</text>
      </g>`;
  });

  // Legend row at bottom of SVG (outside boxes)
  const legendY = 497;
  boxesSvg += `
    <g font-family="JetBrains Mono, monospace" font-size="9.3" fill="#94a6c4">
      <line x1="16" y1="${legendY-3}" x2="42" y2="${legendY-3}" stroke="#38bdf8" stroke-width="2"/>
      <text x="48" y="${legendY}">Active Human + Conv C2 Flow</text>
      <line x1="238" y1="${legendY-3}" x2="264" y2="${legendY-3}" stroke="#c084fc" stroke-width="2" stroke-dasharray="5,3"/>
      <text x="270" y="${legendY}">Convergence OTC Specialized Path</text>
      <line x1="488" y1="${legendY-3}" x2="514" y2="${legendY-3}" stroke="#2dd4bf" stroke-width="1.6" stroke-dasharray="3,3"/>
      <text x="520" y="${legendY}">Inter-Domain Pinch (T&harr;S&harr;F)</text>
      <line x1="706" y1="${legendY-3}" x2="732" y2="${legendY-3}" stroke="#ef4444" stroke-width="1.8" stroke-dasharray="4,4"/>
      <text x="738" y="${legendY}">Unwired Rose-&gt;Voidstrike AA Gap</text>
    </g>
  `;

  container.innerHTML = `
    <svg viewBox="0 0 ${W} ${H}" width="100%" style="min-width:860px; display:block;">
      <defs>
        <pattern id="tsfcGrid" width="36" height="36" patternUnits="userSpaceOnUse">
          <path d="M 36 0 L 0 0 0 36" fill="none" stroke="#131f35" stroke-width="0.6"/>
        </pattern>
        <marker id="arr-T" viewBox="0 0 8 8" refX="7" refY="4" markerWidth="5" markerHeight="5" orient="auto"><path d="M0,1 L7,4 L0,7 Z" fill="#38bdf8"/></marker>
        <marker id="arr-S" viewBox="0 0 8 8" refX="7" refY="4" markerWidth="5" markerHeight="5" orient="auto"><path d="M0,1 L7,4 L0,7 Z" fill="#2dd4bf"/></marker>
        <marker id="arr-F" viewBox="0 0 8 8" refX="7" refY="4" markerWidth="5" markerHeight="5" orient="auto"><path d="M0,1 L7,4 L0,7 Z" fill="#f59e0b"/></marker>
        <marker id="arr-C" viewBox="0 0 8 8" refX="7" refY="4" markerWidth="5" markerHeight="5" orient="auto"><path d="M0,1 L7,4 L0,7 Z" fill="#c084fc"/></marker>
      </defs>
      <rect width="${W}" height="${H}" fill="url(#tsfcGrid)"/>
      ${edgesSvg}
      ${boxesSvg}
    </svg>
  `;
}

function renderTsfcInspector() {
  const titleEl = document.getElementById('tsfcInspTitle');
  const badgeEl = document.getElementById('tsfcInspBadge');
  const bodyEl = document.getElementById('tsfcInspBody');
  if (!titleEl || !bodyEl) return;

  if (activeTsfcFocus.kind === 'pillar') {
    const p = TSFC_DATA.pillars.find(x => x.id === activeTsfcFocus.id) || TSFC_DATA.pillars[0];
    titleEl.textContent = p.name;
    badgeEl.textContent = `Domain ${p.id}`;
    const ops = TSFC_OPERATORS.filter(o => o.domains.includes(p.id));
    bodyEl.innerHTML = `
      <div class="detail-kv">
        <div class="detail-label">Live Producer Anchors</div>
        <div class="detail-val"><code>${escapeHtml(p.anchor)}</code></div>
      </div>
      <div class="detail-kv">
        <div class="detail-label">Core Domain Equations</div>
        <div class="detail-code">${escapeHtml(p.baseFormula)}</div>
      </div>
      <div class="detail-kv">
        <div class="detail-label">Cross-Domain Pinching</div>
        <div class="detail-val">${escapeHtml(p.crossPinch)}</div>
      </div>
      <div class="detail-kv">
        <div class="detail-label">C2 Decision Consumers</div>
        <div class="detail-val">${escapeHtml(p.c2Consumers)}</div>
      </div>
      <div class="detail-kv">
        <div class="detail-label" style="color:var(--status-blind)">Blindspots / Upgrade Targets</div>
        <div class="detail-val">${escapeHtml(p.blindspots)}</div>
      </div>
      <div class="detail-kv">
        <div class="detail-label">Highlight on 6-Layer C2 Tree</div>
        <div class="detail-val">
          <button class="tab-btn" onclick="setViewMode('all'); toggleDomainFilter('${p.id}')">Filter 6-Layer Tree by [${p.id}] &rarr;</button>
          <div style="margin-top:6px;">${ops.map(o => `<span class="pill pill-op" style="margin:2px;" onclick="selectOperatorOnTree('${o.id}')">${escapeHtml(o.id)}</span>`).join(' ')}</div>
        </div>
      </div>
    `;
  } else if (activeTsfcFocus.kind === 'operator') {
    const op = TSFC_OPERATORS.find(x => x.id === activeTsfcFocus.id) || TSFC_OPERATORS[0];
    titleEl.textContent = `${op.id}()`;
    badgeEl.textContent = `${op.aiCallCount} AI calls`;
    const sites = op.aiCallSites.length
      ? op.aiCallSites.map(s => `${s.cite}\\n  ${s.code}`).join('\\n')
      : '(Internal BFE helper — invoked via optimizeConvergenceStation)';
    bodyEl.innerHTML = `
      <div class="detail-kv">
        <div class="detail-label">Declaration &amp; Domains</div>
        <div class="detail-val"><code>${escapeHtml(op.declAnchor)}</code> &nbsp; ${domPillsHtml(op.domains, false)}</div>
      </div>
      <div class="detail-kv">
        <div class="detail-label">Mathematical Synthesis / Gate</div>
        <div class="detail-code">${escapeHtml(op.formula)}</div>
      </div>
      <div class="detail-kv">
        <div class="detail-label">Connected C2 Nodes (Click to Jump)</div>
        <div class="detail-val">${op.linkedNodes.map(nid => `<span class="pill pill-op" style="margin:2px;" onclick="jumpToTreeNode('${nid}')">${escapeHtml(nid)}</span>`).join(' ')}</div>
      </div>
      <div class="detail-kv">
        <div class="detail-label">Live AI Decision Call Sites</div>
        <div class="detail-code" style="max-height:220px;overflow-y:auto;">${escapeHtml(sites)}</div>
      </div>
    `;
  } else if (activeTsfcFocus.kind === 'c2') {
    const mapIdx = { 'c2-l0': 0, 'c2-l1': 1, 'c2-l2': 2, 'c2-l3': 3, 'c2-l4': 4 };
    const layer = C2_LAYERS[mapIdx[activeTsfcFocus.id] ?? 2];
    titleEl.textContent = `${layer.badge}: ${layer.title}`;
    badgeEl.textContent = `${layer.nodes.length} nodes`;
    const rows = layer.nodes.map(n => {
      const nt = TSFC_DATA.nodeTsfc[n.id] || { domains: [], summary: '', gap: '' };
      return `<div style="margin-bottom:8px;padding-bottom:7px;border-bottom:1px solid var(--border);">
        <div style="display:flex;justify-content:space-between;align-items:center;gap:6px;">
          <strong style="color:#7dd3fc;cursor:pointer;" onclick="jumpToTreeNode('${n.id}')">${escapeHtml(n.step)} ${escapeHtml(n.title)} &rarr;</strong>
          <span>${domPillsHtml(nt.domains, false)}</span>
        </div>
        <div style="font-size:11.2px;color:var(--text-muted);margin-top:3px;">${escapeHtml(nt.summary)}</div>
        ${nt.gap ? `<div style="font-size:10.5px;color:#fbbf24;margin-top:2px;">Gap: ${escapeHtml(nt.gap)}</div>` : ''}
      </div>`;
    }).join('');
    bodyEl.innerHTML = `<div style="max-height:430px;overflow-y:auto;">${rows}</div>`;
  }
}

function renderTsfcView() {
  renderTsfcGraph();
  renderTsfcInspector();

  const cStrip = document.getElementById('tsfcCouplingStrip');
  if (cStrip) {
    cStrip.innerHTML = TSFC_DATA.couplings.map(c => `
      <div class="coupling-card">
        <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:4px;">
          <span style="font-family:var(--font-mono);font-weight:700;color:#7dd3fc;font-size:11px;">${escapeHtml(c.from)} &rarr; ${escapeHtml(c.to)}: ${escapeHtml(c.title)}</span>
        </div>
        <div style="font-family:var(--font-mono);font-size:9.8px;color:#94a6c4;margin-bottom:4px;">${escapeHtml(c.loc)}</div>
        <div class="node-code" style="margin:0;">${escapeHtml(c.eq)}</div>
      </div>
    `).join('');
  }

  const pGrid = document.getElementById('tsfcPillarGrid');
  if (pGrid) {
    pGrid.innerHTML = TSFC_DATA.pillars.map(p => `
      <div class="tsfc-pillar-card ${activeTsfcFocus.kind === 'pillar' && activeTsfcFocus.id === p.id ? 'selected' : ''}" data-dom="${escapeHtml(p.id)}" style="border-top:3px solid ${p.color};" onclick="selectTsfcFocus('pillar', '${p.id}')">
        <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:5px;">
          <strong style="color:#fff;font-size:12.5px;">${escapeHtml(p.name)}</strong>
          ${domPillsHtml([p.id], false)}
        </div>
        <div class="node-loc" style="margin-bottom:5px;">${escapeHtml(p.anchor)}</div>
        <div class="node-code">${escapeHtml(p.baseFormula)}</div>
        <div style="font-size:11px;color:var(--text-muted);margin-bottom:5px;"><strong>Pinch:</strong> ${escapeHtml(p.crossPinch)}</div>
        <div style="font-size:11px;color:#fbbf24;"><strong>Blindspot:</strong> ${escapeHtml(p.blindspots)}</div>
      </div>
    `).join('');
  }

  const parityBody = document.getElementById('tsfcParityBody');
  if (parityBody) {
    parityBody.innerHTML = TSFC_DATA.parityRows.filter(r => {
      if (!searchQuery) return true;
      const blob = `${r.capability} ${r.warroom} ${r.humanC2} ${r.convC2} ${r.opportunity}`.toLowerCase();
      return blob.includes(searchQuery);
    }).map(r => {
      const pillCls = r.status === 'wired' ? 'pill-wired' : (r.status === 'blind' ? 'pill-blind' : 'pill-unwired');
      const statusTxt = r.status === 'wired' ? 'Wired' : (r.status === 'blind' ? 'Asymmetric / Partial' : 'Unwired in AI');
      return `
        <tr>
          <td><strong style="color:#fff;">${escapeHtml(r.capability)}</strong></td>
          <td style="white-space:nowrap;">${domPillsHtml(r.domains, true)}</td>
          <td>${escapeHtml(r.warroom)}</td>
          <td>${escapeHtml(r.humanC2)}</td>
          <td>${escapeHtml(r.convC2)}</td>
          <td><span class="pill ${pillCls}">${statusTxt}</span></td>
          <td style="color:#e2e8f0;">${escapeHtml(r.opportunity)}</td>
        </tr>
      `;
    }).join('');
  }

  const opStamp = document.getElementById('tsfcOpCountStamp');
  if (opStamp) {
    const totalAiCalls = TSFC_OPERATORS.reduce((acc, o) => acc + o.aiCallCount, 0);
    opStamp.textContent = `${TSFC_OPERATORS.length} operators · ${totalAiCalls} live AI call sites scanned`;
  }

  const opBody = document.getElementById('tsfcOperatorBody');
  if (opBody) {
    opBody.innerHTML = TSFC_OPERATORS.filter(o => {
      if (!searchQuery) return true;
      const blob = `${o.id} ${o.declAnchor} ${o.role} ${o.formula} ${o.linkedNodes.join(' ')}`.toLowerCase();
      return blob.includes(searchQuery);
    }).map(o => {
      const pillCls = o.aiCallCount > 0 ? 'pill-wired' : (o.bfeCallCount > 0 ? 'pill-blind' : 'pill-unwired');
      return `
        <tr style="cursor:pointer;" onclick="selectTsfcFocus('operator', '${o.id}')">
          <td style="font-family:var(--font-mono);white-space:nowrap;">
            <strong style="color:#fff;">${escapeHtml(o.id)}()</strong><br>
            <span style="color:#7dd3fc;font-size:10.5px;">${escapeHtml(o.declAnchor)}</span>
          </td>
          <td style="white-space:nowrap;">${domPillsHtml(o.domains, true)}</td>
          <td style="white-space:nowrap;color:#cbd5e1;font-weight:600;">${escapeHtml(o.role)}</td>
          <td style="font-family:var(--font-mono);font-size:10.8px;color:#cbd5e1;">${escapeHtml(o.formula)}</td>
          <td><span class="pill ${pillCls}">${o.aiCallCount}</span></td>
          <td style="font-family:var(--font-mono);white-space:nowrap;">${o.bfeCallCount} BFE / ${o.uiCallCount} UI</td>
          <td>${o.linkedNodes.map(nid => `<span class="pill pill-op" style="margin:2px;" onclick="event.stopPropagation(); jumpToTreeNode('${nid}')">${escapeHtml(nid)}</span>`).join(' ')}</td>
        </tr>
      `;
    }).join('');
  }
}


let activeSensorId = null;
let activeNodeId = null;
let currentViewMode = 'all';
let auditFilterMode = 'all';
let searchQuery = '';

document.getElementById('metaStamp').textContent =
  `${BUILD_DATA.meta.javaFileCount} Java files (${BUILD_DATA.meta.totalJavaLines.toLocaleString()} LOC) · ${ALL_FIELDS.length} state fields · Built ${BUILD_DATA.meta.builtAt}`;

function escapeHtml(str) {
  return String(str || '').replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
}

function renderTree() {
  const container = document.getElementById('treeColumn');
  container.innerHTML = '';

  C2_LAYERS.forEach((layer, idx) => {
    const layerEl = document.createElement('div');
    layerEl.className = `c2-layer ${layer.cls}`;

    const header = document.createElement('div');
    header.className = 'c2-layer-header';
    header.onclick = () => layerEl.classList.toggle('collapsed');
    header.innerHTML = `
      <div class="layer-title-group">
        <span class="layer-badge">${escapeHtml(layer.badge)}</span>
        <span class="layer-title">${escapeHtml(layer.title)}</span>
      </div>
      <span class="layer-classes">${escapeHtml(layer.classes)} &nbsp;&#9662;</span>
    `;
    layerEl.appendChild(header);

    const body = document.createElement('div');
    body.className = 'c2-layer-body';

    const grid = document.createElement('div');
    grid.className = 'node-grid';

    layer.nodes.forEach(node => {
      const nt = (TSFC_DATA && TSFC_DATA.nodeTsfc && TSFC_DATA.nodeTsfc[node.id]) || { domains: [], operators: [], summary: '', gap: '' };
      const searchBlob = `${node.step} ${node.title} ${node.loc} ${node.desc} ${node.code} ${node.wiredSensors.join(' ')} ${node.missingSensors.join(' ')} ${nt.domains.join(' ')} ${nt.operators.join(' ')} ${nt.summary} ${nt.gap}`.toLowerCase();
      if (searchQuery && !searchBlob.includes(searchQuery)) return;

      const nodeEl = document.createElement('div');
      nodeEl.id = 'treeNode_' + node.id;
      nodeEl.className = 'd-node';
      if (activeNodeId === node.id) nodeEl.classList.add('selected');

      if (activeSensorId) {
        const isWired = node.wiredSensors.includes(activeSensorId);
        const isMissing = node.missingSensors.includes(activeSensorId);
        if (isWired) nodeEl.classList.add('highlighted-wired');
        else if (isMissing) nodeEl.classList.add('highlighted-missing');
        else nodeEl.classList.add('dimmed');
      } else if (activeOperatorId) {
        const opObj = TSFC_OPERATORS.find(o => o.id === activeOperatorId);
        const isOpLinked = (opObj && opObj.linkedNodes.includes(node.id)) || nt.operators.includes(activeOperatorId);
        if (isOpLinked) nodeEl.classList.add('highlighted-operator');
        else nodeEl.classList.add('dimmed');
      } else if (activeDomainFilter) {
        if (nt.domains.includes(activeDomainFilter)) nodeEl.classList.add('highlighted-domain');
        else nodeEl.classList.add('dimmed');
      } else if (currentViewMode === 'blindspots') {
        if (node.missingSensors.length > 0) nodeEl.classList.add('highlighted-missing');
        else nodeEl.classList.add('dimmed');
      }

      const domBadges = domPillsHtml(nt.domains, true);
      const opPills = nt.operators.slice(0, 3).map(opName => `<span class="pill pill-op" title="TSFC Synthesis Operator" onclick="event.stopPropagation(); selectOperatorOnTree('${opName}')">${escapeHtml(opName)}()</span>`).join('');
      const wiredPills = node.wiredSensors.map(s => `<span class="pill pill-wired">${escapeHtml(s)}</span>`).join('');
      const missingPills = node.missingSensors.map(s => `<span class="pill pill-unwired">${escapeHtml(s)}</span>`).join('');

      nodeEl.innerHTML = `
        <div class="node-top">
          <span class="node-step">${escapeHtml(node.step)}</span>
          <span class="node-title">${escapeHtml(node.title)}</span>
          <span style="display:inline-flex;gap:3px;flex-shrink:0;">${domBadges}</span>
        </div>
        <div class="node-loc">${escapeHtml(node.loc)}</div>
        <div class="node-desc">${escapeHtml(node.desc)}</div>
        <div class="node-code">${escapeHtml(node.code)}</div>
        <div class="node-tags">${opPills}${wiredPills}${missingPills}</div>
      `;
      nodeEl.onclick = () => selectNode(node, layer);
      grid.appendChild(nodeEl);
    });

    body.appendChild(grid);

    if (layer.downBus.length > 0 || layer.upBus.length > 0) {
      const bus = document.createElement('div');
      bus.className = 'inheritance-bus';
      bus.innerHTML = `
        <div class="bus-col">
          <div class="bus-title bus-down">&darr; Downward C2 Inheritance (${escapeHtml(layer.badge)} &rarr; L${idx + 1})</div>
          <div class="bus-items">${layer.downBus.map(i => `&bull; ${i}`).join('<br>')}</div>
        </div>
        <div class="bus-col">
          <div class="bus-title bus-up">&uarr; Upward Telemetry, Consent &amp; Vetoes (L${idx + 1} &rarr; ${escapeHtml(layer.badge)})</div>
          <div class="bus-items">${layer.upBus.map(i => `&bull; ${i}`).join('<br>')}</div>
        </div>
      `;
      body.appendChild(bus);
    }

    layerEl.appendChild(body);
    container.appendChild(layerEl);
  });
}

function renderSensors() {
  const container = document.getElementById('sensorMatrixContainer');
  container.innerHTML = '';

  const groups = {};
  SENSORS.forEach(s => {
    if (!groups[s.group]) groups[s.group] = [];
    groups[s.group].push(s);
  });

  Object.keys(groups).forEach(gName => {
    const title = document.createElement('div');
    title.className = 'sensor-group-title';
    title.textContent = gName;
    container.appendChild(title);

    const list = document.createElement('div');
    list.className = 'sensor-list';

    groups[gName].forEach(s => {
      const row = document.createElement('div');
      row.className = `sensor-row ${activeSensorId === s.id ? 'active' : ''}`;
      const pillCls = s.status === 'wired' ? 'pill-wired' : (s.status === 'blind' ? 'pill-blind' : 'pill-unwired');
      row.innerHTML = `
        <div>
          <div class="sensor-name">${s.domain ? `<span class="pill-dom pill-dom-${escapeHtml(s.domain)}" style="margin-right:4px;">${escapeHtml(s.domain)}</span>` : ""}${escapeHtml(s.id)}</div>
          <div class="sensor-sub">${escapeHtml(s.computedAt.split(' · ')[0])}</div>
        </div>
        <span class="pill ${pillCls}">${escapeHtml(s.statusLabel)}</span>
      `;
      row.onclick = () => selectSensor(s);
      list.appendChild(row);
    });
    container.appendChild(list);
  });
}

function selectNode(node, layer) {
  activeNodeId = node.id;
  activeSensorId = null;
  activeOperatorId = null;
  renderTree();
  renderSensors();

  document.getElementById('inspTitle').textContent = `${node.step}: ${node.title}`;
  document.getElementById('inspLayerBadge').textContent = layer.badge;

  const wiredList = node.wiredSensors.length
    ? node.wiredSensors.map(s => `<span class="pill pill-wired" style="cursor:pointer;margin:2px;" onclick="selectSensorById('${s}')">${escapeHtml(s)}</span>`).join(' ')
    : '<span style="color:var(--text-dim)">None</span>';

  const missingList = node.missingSensors.length
    ? node.missingSensors.map(s => `<span class="pill pill-unwired" style="cursor:pointer;margin:2px;" onclick="selectSensorById('${s}')">${escapeHtml(s)}</span>`).join(' ')
    : '<span style="color:var(--text-dim)">None</span>';

  document.getElementById('inspBody').innerHTML = `
    <div class="detail-kv">
      <div class="detail-label">Live Source Anchors</div>
      <div class="detail-val"><code>${escapeHtml(node.loc)}</code></div>
    </div>
    <div class="detail-kv">
      <div class="detail-label">Decision Logic</div>
      <div class="detail-val">${escapeHtml(node.desc)}</div>
    </div>
    <div class="detail-kv">
      <div class="detail-label">Key Branches &amp; Thresholds</div>
      <div class="detail-code">${escapeHtml(node.code)}</div>
    </div>
    <div class="detail-kv">
      <div class="detail-label">&darr; Downward C2 Effect</div>
      <div class="detail-val">${escapeHtml(node.inheritsDown)}</div>
    </div>
    <div class="detail-kv">
      <div class="detail-label">&uarr; Upward Feedback / Veto / Quirk</div>
      <div class="detail-val">${escapeHtml(node.inheritsUp)}</div>
    </div>
    <div class="detail-kv">
      <div class="detail-label">TSFC Domain Relationships (${(TSFC_DATA.nodeTsfc[node.id]?.domains || []).join(' · ') || 'C2'})</div>
      <div class="detail-val">
        <div style="margin-bottom:4px;">${domPillsHtml(TSFC_DATA.nodeTsfc[node.id]?.domains || [], true)}</div>
        <div>${escapeHtml(TSFC_DATA.nodeTsfc[node.id]?.summary || '')}</div>
        ${(TSFC_DATA.nodeTsfc[node.id]?.operators || []).length ? `<div style="margin-top:5px;">${TSFC_DATA.nodeTsfc[node.id].operators.map(op => `<span class="pill pill-op" style="margin:2px;" onclick="selectOperatorOnTree('${op}')">${escapeHtml(op)}()</span>`).join(' ')}</div>` : ''}
        ${TSFC_DATA.nodeTsfc[node.id]?.gap ? `<div style="margin-top:5px;font-size:11px;color:#fbbf24;"><strong>TSFC Opportunity / Note:</strong> ${escapeHtml(TSFC_DATA.nodeTsfc[node.id].gap)}</div>` : ''}
      </div>
    </div>
    <div class="detail-kv">
      <div class="detail-label">Wired Sensors (Click to trace)</div>
      <div class="detail-val">${wiredList}</div>
    </div>
    <div class="detail-kv">
      <div class="detail-label">Unwired / Blindspot Sensors</div>
      <div class="detail-val">${missingList}</div>
    </div>
  `;
}

function selectSensor(sensor) {
  if (activeSensorId === sensor.id) {
    clearSelection();
    return;
  }
  activeSensorId = sensor.id;
  activeNodeId = null;
  activeOperatorId = null;
  activeDomainFilter = null;
  updateDomainFilterButtons();
  renderTree();
  renderSensors();

  const pillCls = sensor.status === 'wired' ? 'pill-wired' : (sensor.status === 'blind' ? 'pill-blind' : 'pill-unwired');
  document.getElementById('inspTitle').textContent = `Sensor: ${sensor.id}`;
  document.getElementById('inspLayerBadge').textContent = `${sensor.aiReads} AI / ${sensor.bfeReads} BFE`;

  const wiredNodes = [];
  const missingNodes = [];
  C2_LAYERS.forEach(l => {
    l.nodes.forEach(n => {
      if (n.wiredSensors.includes(sensor.id)) wiredNodes.push(`${n.step} ${n.title}`);
      if (n.missingSensors.includes(sensor.id)) missingNodes.push(`${n.step} ${n.title}`);
    });
  });

  const aiSites = sensor.aiReadSites.length
    ? sensor.aiReadSites.map(r => `${r.cite}  ${r.code}`).join('\\n')
    : `(0 reads across all ${BUILD_DATA.meta.aiDecisionFileCount || 'all'} AI decision classes)`;

  document.getElementById('inspBody').innerHTML = `
    <div class="detail-kv">
      <div class="detail-label">Producer Anchor</div>
      <div class="detail-val"><code>${escapeHtml(sensor.computedAt)}</code></div>
    </div>
    <div class="detail-kv">
      <div class="detail-label">Live Code Status</div>
      <div class="detail-val"><span class="pill ${pillCls}">${escapeHtml(sensor.statusLabel)}</span></div>
    </div>
    <div class="detail-kv">
      <div class="detail-label">Telemetry Role &amp; Architectural Impact</div>
      <div class="detail-val">${escapeHtml(sensor.desc)}</div>
    </div>
    <div class="detail-kv">
      <div class="detail-label" style="color:var(--status-wired)">Tree Nodes Reading Sensor (Green)</div>
      <div class="detail-val">${wiredNodes.length ? wiredNodes.map(x => `&bull; ${escapeHtml(x)}`).join('<br>') : '<span style="color:var(--text-dim)">None</span>'}</div>
    </div>
    <div class="detail-kv">
      <div class="detail-label" style="color:var(--status-unwired)">Tree Nodes Missing Sensor / Blindspot (Red)</div>
      <div class="detail-val">${missingNodes.length ? missingNodes.map(x => `&bull; ${escapeHtml(x)}`).join('<br>') : '<span style="color:var(--text-dim)">None</span>'}</div>
    </div>
    <div class="detail-kv">
      <div class="detail-label">Live AI Decision Read Call Sites</div>
      <div class="detail-code">${escapeHtml(aiSites)}</div>
    </div>
  `;
}

function selectSensorById(id) {
  const found = SENSORS.find(s => s.id === id);
  if (found) selectSensor(found);
}

function renderAuditView() {
  document.getElementById('enumCountLabel').textContent = `${ENUMS.length} enums extracted live`;
  const eg = document.getElementById('enumGrid');
  eg.innerHTML = ENUMS.map(e => `
    <div class="enum-card">
      <div class="enum-head">
        <span>${escapeHtml(e.name)} (${e.count})</span>
        <span style="color:#7dd3fc;font-size:10px;">${escapeHtml(e.file)}:L${e.line}</span>
      </div>
      <div class="enum-vals">${e.constants.map(c => `<code>${escapeHtml(c)}</code>`).join(', ')}</div>
    </div>
  `).join('');

  renderAuditTable();
}

function renderAuditTable() {
  const tbody = document.getElementById('auditTableBody');
  const rows = ALL_FIELDS.filter(f => {
    if (auditFilterMode === 'zero_ai' && f.aiReads > 0) return false;
    if (auditFilterMode === 'wired_ai' && f.aiReads === 0) return false;
    if (activeDomainFilter && f.domain !== activeDomainFilter) return false;
    if (searchQuery) {
      const blob = `${f.owner} ${f.name} ${f.type} ${f.domain || ''} ${f.comment} ${f.sampleSites.join(' ')}`.toLowerCase();
      if (!blob.includes(searchQuery)) return false;
    }
    return true;
  });

  tbody.innerHTML = rows.map(f => {
    const pillCls = f.aiReads > 0 ? 'pill-wired' : (f.bfeReads > 0 ? 'pill-blind' : 'pill-unwired');
    const domCell = f.domain ? `<span class="pill-dom pill-dom-${escapeHtml(f.domain)}">${escapeHtml(f.domain)}</span>` : `<span style="color:var(--text-dim);font-family:var(--font-mono);font-size:10px;">C2</span>`;
    return `
      <tr>
        <td style="font-family:var(--font-mono);white-space:nowrap;">${escapeHtml(f.owner)}<br><span style="color:#7dd3fc">DivisionModel.java:L${f.line}</span></td>
        <td><strong style="color:#fff;font-family:var(--font-mono);">${escapeHtml(f.name)}</strong><br><span style="font-family:var(--font-mono);font-size:10.5px;">${escapeHtml(f.type)}</span>${f.comment ? `<br><span style="font-size:10.5px;color:#94a6c4;">${escapeHtml(f.comment)}</span>` : ''}</td>
        <td>${domCell}</td>
        <td><span class="pill ${pillCls}">${f.aiReads}</span></td>
        <td style="font-family:var(--font-mono);">${f.bfeReads}</td>
        <td style="font-family:var(--font-mono);">${f.uiReads}</td>
        <td style="font-family:var(--font-mono);">${f.totalWrites}</td>
        <td style="font-family:var(--font-mono);font-size:10.5px;">${f.sampleSites.length ? f.sampleSites.map(escapeHtml).join('<br>') : '<span style="color:var(--text-dim)">—</span>'}</td>
      </tr>
    `;
  }).join('');
}

function setAuditFilter(mode) {
  auditFilterMode = mode;
  renderAuditTable();
}

function setViewMode(mode) {
  currentViewMode = mode;
  document.querySelectorAll('.controls-row .tab-btn').forEach(b => {
    b.classList.toggle('active', b.dataset.mode === mode);
  });

  document.getElementById('tsfcDrawer').classList.toggle('hidden', mode !== 'tsfc');
  document.getElementById('authorityDrawer').classList.toggle('hidden', mode !== 'authority');
  document.getElementById('auditDrawer').classList.toggle('hidden', mode !== 'audit');
  document.getElementById('mainWorkspace').classList.toggle('hidden', mode === 'audit' || mode === 'tsfc');

  if (mode === 'audit') {
    renderAuditTable();
  } else if (mode === 'tsfc') {
    renderTsfcView();
  } else {
    activeSensorId = null;
    renderTree();
    renderSensors();
  }
}

function handleSearch(val) {
  searchQuery = val.trim().toLowerCase();
  if (currentViewMode === 'audit') renderAuditTable();
  else if (currentViewMode === 'tsfc') renderTsfcView();
  else renderTree();
}

function clearSelection() {
  activeSensorId = null;
  activeNodeId = null;
  activeOperatorId = null;
  activeDomainFilter = null;
  searchQuery = '';
  auditFilterMode = 'all';
  currentViewMode = 'all';
  updateDomainFilterButtons();
  document.getElementById('searchInput').value = '';
  document.getElementById('tsfcDrawer').classList.add('hidden');
  document.getElementById('authorityDrawer').classList.add('hidden');
  document.getElementById('auditDrawer').classList.add('hidden');
  document.getElementById('mainWorkspace').classList.remove('hidden');
  document.querySelectorAll('.controls-row .tab-btn').forEach((b, i) => b.classList.toggle('active', i === 0));
  renderTree();
  renderSensors();
}

renderTree();
renderSensors();
renderTsfcView();
renderAuditView();
</script>
</body>
</html>
"""


def main() -> int:
    if not SRC_DIR.is_dir():
        print(f"ERROR: Source dir not found: {SRC_DIR}", file=sys.stderr)
        return 1

    sources = load_sources()
    total_lines = sum(len(lines) for lines in sources.values())
    div_fields, bg_fields = extract_model_fields(sources["DivisionModel.java"])
    all_model_fields = div_fields + bg_fields
    usage = scan_all_field_usages(sources, all_model_fields)

    enums = extract_enums(sources)
    missing_anchors: list[str] = []
    sensors = build_curated_sensors(sources, usage, missing_anchors)
    layers = build_c2_layers(sources, missing_anchors)
    tsfc_operators = scan_tsfc_operators(sources, missing_anchors)
    tsfc_data = build_tsfc_relationships_data(sources, missing_anchors)

    if missing_anchors:
        print(f"WARNING: Unresolved Java method anchors: {missing_anchors}", file=sys.stderr)
        if "--strict" in sys.argv:
            return 2

    all_fields_out = []
    for f in all_model_fields:
        u = usage[f["name"]]
        samples = [x["cite"] for x in u["ai_reads"][:4]] + [f"{x['cite']} (BFE)" for x in u["bfe_reads"][:2]]
        all_fields_out.append({
            "owner": f["owner"],
            "line": f["line"],
            "name": f["name"],
            "domain": TSFC_FIELD_DOMAINS.get(f["name"], ""),
            "type": f["type"],
            "comment": f["comment"],
            "aiReads": len(u["ai_reads"]),
            "bfeReads": len(u["bfe_reads"]),
            "uiReads": len(u["ui_reads"]),
            "totalWrites": len(u["ai_writes"]) + len(u["bfe_writes"]) + len(u["ui_writes"]),
            "sampleSites": samples[:5],
        })

    payload = {
        "meta": {
            "javaFileCount": len(sources),
            "aiDecisionFileCount": len([f for f in AI_DECISION_FILES if f in sources]),
            "totalJavaLines": total_lines,
            "builtAt": dt.datetime.now().strftime("%Y-%m-%d %H:%M"),
        },
        "layers": layers,
        "sensors": sensors,
        "tsfc": tsfc_data,
        "tsfcOperators": tsfc_operators,
        "enums": enums,
        "allFields": all_fields_out,
    }

    OUT_HTML.parent.mkdir(parents=True, exist_ok=True)
    html = HTML_TEMPLATE.replace("__BUILD_DATA_JSON__", json.dumps(payload, ensure_ascii=False))
    OUT_HTML.write_text(html, encoding="utf-8")

    unwired_count = sum(1 for s in sensors if s["status"] == "unwired")
    blind_count = sum(1 for s in sensors if s["status"] == "blind")
    wired_count = sum(1 for s in sensors if s["status"] == "wired")
    print(
        f"VIEWER BUILD OK -> {OUT_HTML.relative_to(REPO_ROOT)} "
        f"({len(html):,} bytes | {len(sources)} Java files, {total_lines:,} LOC | "
        f"{len(all_fields_out)} model fields | {len(tsfc_operators)} TSFC operators | Sensors: {wired_count} wired, {blind_count} partial/blindspot, {unwired_count} unwired)"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
