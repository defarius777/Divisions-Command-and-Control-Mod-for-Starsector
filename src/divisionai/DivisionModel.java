package divisionai;

import com.fs.starfarer.api.characters.PersonAPI;
import com.fs.starfarer.api.combat.AssignmentTargetAPI;
import com.fs.starfarer.api.combat.BattleObjectiveAPI;
import com.fs.starfarer.api.combat.CombatAssignmentType;
import com.fs.starfarer.api.combat.CombatFleetManagerAPI.AssignmentInfo;
import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.api.impl.campaign.ids.Personalities;
import org.lwjgl.util.vector.Vector2f;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Core data structures for OTC and Division Commander AI.
 */
public class DivisionModel {

    /**
     * How a division was formed and what kind of ship composition it represents.
     */
    public enum DivisionArchetype {
        BATTLESHIP_DIVISION("Battleship Div", true),
        BATTLECRUISER_DIVISION("Battlecruiser Div", false),
        MISSILE_BATTLESHIP_DIVISION("Missile Battleship Div", false),
        BATTLECARRIER_DIVISION("Battlecarrier Div", false),
        MEDIUM_BATTLECARRIER_DIVISION("Aviation Cruiser Div", false),
        LIGHT_BATTLECARRIER_DIVISION("Aviation Destroyer Div", false),
        FLEET_CARRIER_DIVISION("Fleet Carrier Div", false),
        LIGHT_CARRIER_DIVISION("Light Carrier Div", false),
        ESCORT_CARRIER_DIVISION("Escort Carrier Div", false),
        CARRIER_GROUP("Carrier Group", true),
        CRUISER_DIVISION("Line Cruiser Div", false),
        MISSILE_CRUISER_DIVISION("Missile Cruiser Div", false),
        STRIKE_CRUISER_DIVISION("Strike Cruiser Div", false),
        PHASE_CRUISER_DIVISION("Phase Cruiser Div", false),
        DESTROYER_DIVISION("Destroyer Div", false),
        STRIKE_DESTROYER_DIVISION("Strike Destroyer Div", false),
        MISSILE_DESTROYER_DIVISION("Missile Destroyer Div", false),
        FRIGATE_DIVISION("Frigate Div", false),
        STRIKE_FRIGATE_DIVISION("Strike Frigate Div", false),
        MISSILE_FRIGATE_DIVISION("Missile Frigate Div", false),
        PHASE_DIVISION("Phase Div", false),
        MISSILE_PHASE_DIVISION("Missile Phase Div", false),
        SERVICE_GROUP("Service Group", true),
        FORCE_DIVISION("Force", true);

        public final String shortPrefix;
        public final boolean isComposite;

        DivisionArchetype(String shortPrefix, boolean isComposite) {
            this.shortPrefix = shortPrefix;
            this.isComposite = isComposite;
        }

        /** Maps a pre-v0.5.2 saved archetype name to its current name (unchanged names pass through). */
        public static String resolveLegacyName(String name) {
            if (name == null) return null;
            switch (name) {
                case "BATTLE_DIVISION":
                    return BATTLESHIP_DIVISION.name();
                case "CARRIER_AND_ESCORT":
                    return CARRIER_GROUP.name();
                case "TORPEDO_DESTROYER_DIVISION":
                    return MISSILE_DESTROYER_DIVISION.name();
                case "LINE_CRUISER_DIVISION":
                    return CRUISER_DIVISION.name();
                case "AUXILIARY_CONVOY":
                    return SERVICE_GROUP.name();
                case "HEAVY_BATTLECARRIER_DIVISION":
                    return BATTLECARRIER_DIVISION.name();
                default:
                    return name;
            }
        }

        public boolean isBattleshipArchetype() {
            return this == BATTLESHIP_DIVISION
                    || this == BATTLECRUISER_DIVISION
                    || this == MISSILE_BATTLESHIP_DIVISION
                    || this == BATTLECARRIER_DIVISION;
        }

        public boolean isCruiserArchetype() {
            return this == CRUISER_DIVISION
                    || this == MISSILE_CRUISER_DIVISION
                    || this == STRIKE_CRUISER_DIVISION
                    || this == PHASE_CRUISER_DIVISION
                    || this == MEDIUM_BATTLECARRIER_DIVISION;
        }

        public boolean isHeavyLineArchetype() {
            return isBattleshipArchetype() || isCruiserArchetype();
        }

        public boolean isLineAnvilArchetype() {
            return this == BATTLESHIP_DIVISION
                    || this == BATTLECRUISER_DIVISION
                    || this == BATTLECARRIER_DIVISION
                    || this == MEDIUM_BATTLECARRIER_DIVISION
                    || this == CRUISER_DIVISION
                    || this == STRIKE_CRUISER_DIVISION;
        }

        public boolean isDestroyerArchetype() {
            return this == DESTROYER_DIVISION
                    || this == STRIKE_DESTROYER_DIVISION
                    || this == MISSILE_DESTROYER_DIVISION
                    || this == LIGHT_BATTLECARRIER_DIVISION;
        }

        public boolean isBattlecarrierArchetype() {
            return this == BATTLECARRIER_DIVISION
                    || this == MEDIUM_BATTLECARRIER_DIVISION
                    || this == LIGHT_BATTLECARRIER_DIVISION;
        }

        public boolean isFrigateArchetype() {
            return this == FRIGATE_DIVISION
                    || this == STRIKE_FRIGATE_DIVISION
                    || this == MISSILE_FRIGATE_DIVISION;
        }

        public boolean isPhaseArchetype() {
            return this == PHASE_DIVISION
                    || this == PHASE_CRUISER_DIVISION
                    || this == MISSILE_PHASE_DIVISION;
        }

        public boolean isFastStrikeArchetype() {
            return this == BATTLECRUISER_DIVISION
                    || this == STRIKE_CRUISER_DIVISION
                    || this == STRIKE_DESTROYER_DIVISION
                    || this == STRIKE_FRIGATE_DIVISION;
        }

        public boolean isStrikeArchetype() {
            return isFastStrikeArchetype();
        }

        public boolean hasStrikeCraftCapability() {
            return isCarrierArchetype() || isBattlecarrierArchetype();
        }

        public boolean isLightSkirmisherArchetype() {
            return isFrigateArchetype()
                    || this == PHASE_DIVISION
                    || this == MISSILE_PHASE_DIVISION
                    || this == STRIKE_DESTROYER_DIVISION;
        }

        public boolean isCarrierArchetype() {
            return this == FLEET_CARRIER_DIVISION
                    || this == LIGHT_CARRIER_DIVISION
                    || this == ESCORT_CARRIER_DIVISION
                    || this == CARRIER_GROUP;
        }

        public boolean isMissileArchetype() {
            return this == MISSILE_BATTLESHIP_DIVISION
                    || this == MISSILE_CRUISER_DIVISION
                    || this == MISSILE_DESTROYER_DIVISION
                    || this == MISSILE_FRIGATE_DIVISION
                    || this == MISSILE_PHASE_DIVISION;
        }

        /** Canonical lowercase naval hull code for starsector.log telemetry tags (e.g. player_bb_div_1). */
        public String getTelemetryHullCode() {
            switch (this) {
                case BATTLESHIP_DIVISION: return "bb";
                case BATTLECRUISER_DIVISION: return "bc";
                case MISSILE_BATTLESHIP_DIVISION: return "bbg";
                case BATTLECARRIER_DIVISION: return "bcv";
                case MEDIUM_BATTLECARRIER_DIVISION: return "cav";
                case LIGHT_BATTLECARRIER_DIVISION: return "ddv";
                case FLEET_CARRIER_DIVISION: return "cv";
                case LIGHT_CARRIER_DIVISION: return "cvl";
                case ESCORT_CARRIER_DIVISION: return "cve";
                case CARRIER_GROUP: return "cvg";
                case CRUISER_DIVISION: return "ca";
                case MISSILE_CRUISER_DIVISION: return "cg";
                case STRIKE_CRUISER_DIVISION: return "cs";
                case PHASE_CRUISER_DIVISION: return "cp";
                case DESTROYER_DIVISION: return "dd";
                case STRIKE_DESTROYER_DIVISION: return "dds";
                case MISSILE_DESTROYER_DIVISION: return "ddg";
                case FRIGATE_DIVISION: return "ff";
                case STRIKE_FRIGATE_DIVISION: return "ffs";
                case MISSILE_FRIGATE_DIVISION: return "ffg";
                case PHASE_DIVISION: return "pf";
                case MISSILE_PHASE_DIVISION: return "pfg";
                case SERVICE_GROUP: return "aux";
                case FORCE_DIVISION:
                default: return "tf";
            }
        }
    }

    /**
     * Mission-level context derived from BattleCreationContext, FleetGoal, and objectives.
     */
    public enum MissionContextType {
        CONTESTED_OBJECTIVES("Contested Objectives"),
        FLEET_ACTION("Fleet Action"),
        FIGHT_TO_THE_LAST("Fight to the Last"),
        REARGUARD_ACTION("Rearguard Action"),
        INTERCEPTION("Interception");

        public final String displayName;

        MissionContextType(String displayName) {
            this.displayName = displayName;
        }
    }

    /**
     * High-level operational phase chosen by the Battle Group Commander (OTC).
     */
    public enum BattlePhase {
        APPROACH("Approach & Scouting"),
        GENERAL_ENGAGEMENT("General Engagement"),
        COORDINATED_STRIKE("Coordinated Strike"),
        REINFORCE_THE_LINE("Reinforce the Line"),
        GENERAL_CHASE("General Chase"),
        FIGHTING_RETIREMENT("Fighting Retirement");

        public final String displayName;

        BattlePhase(String displayName) {
            this.displayName = displayName;
        }
    }

    /**
     * Concrete tactical intent chosen by a Division Commander (or directed by OTC).
     *  - verbPhrase: full verbose phrase logged to starsector.log and shown in Verbose HUD mode.
     *  - mediumPhrase: reduced chatter alternative for Standard/Medium HUD mode.
     *  - minimalPhrase: ultra-terse proword alternative for Minimal HUD mode.
     */
    public enum DivisionIntentType {
        CLOSE_UP("close up and re-form", "re-forming ranks", "Re-form"),
        CLOSE_AND_ENGAGE("close and engage", "engaging", "Engage ->"),
        HARASSING_MISSILE_ATTACK("make a harassing missile attack on", "harassing with missiles:", "Harass ->"),
        TOT_MISSILE_STRIKE("deliver a time-on-target missile strike on", "launching ToT missile strike on", "ToT Salvo ->"),
        TOT_ALPHA_STRIKE("execute a time-on-target alpha strike on", "executing ToT alpha strike on", "ToT Alpha ->"),
        PRESS_HOME("press home the attack on", "pressing attack on", "Press ->"),
        TAKE_SCREENING_STATION("take screening station on", "screening", "Screen ->"),
        REINFORCE_DIVISION("move to reinforce", "reinforcing", "Reinforce ->"),
        WORK_FLANK("work around the flank of", "flanking", "Flank ->"),
        BREAK_OFF_AND_RETIRE("break off and retire from", "retiring from", "Retire <-"),
        HAUL_OUT_TO_VENT("haul out of the line to vent behind", "venting behind", "Venting"),
        RUN_THE_GAUNTLET("run the gauntlet toward", "breaking out toward", "Breakout ->"),
        HOLD_IN_RESERVE("hold in reserve, awaiting orders", "holding in reserve", "Reserve"),
        TAKE_AND_HOLD("take and hold", "seizing", "Capture ->"),
        FLY_ARMED_RECONNAISSANCE("fly armed reconnaissance toward", "flying armed recon toward", "Recon ->"),
        LAUNCH_SEARCH_AND_DESTROY("launch a search and destroy strike toward", "searching and destroying toward", "S&D ->"),
        FLY_FIGHTER_SWEEP("fly fighter sweeps for space superiority against", "flying fighter sweep on", "Sweep ->"),
        FLY_COMBAT_SPACE_PATROL("fly combat space patrol over", "patrolling over", "CAP ->"),
        FLY_CYCLIC_STRIKES("fly cyclic strikes against", "cycling strikes on", "Strike ->"),
        LAUNCH_DECKLOAD_STRIKE("launch a deckload strike on", "launching deck strike on", "Deck Strike ->"),
        LAUNCH_ALPHA_STRIKE("launch an alpha strike on", "launching alpha strike on", "Alpha Strike ->"),
        FORM_LINE_AND_FIX("form the line and fix", "fixing", "Fix ->"),
        MARSHAL_FOR_STRIKE("proceed to the marshal point to strike", "marshalling to strike", "Marshal ->"),
        GIVE_GENERAL_CHASE("give general chase to", "chasing", "Chase ->"),
        TRADE_SPACE_FOR_TIME("trade space for time against", "trading space for time on", "Kiting <-"),
        FEIGNED_RETREAT("feign retreat to draw in", "feigning retreat from", "Lure <-");

        public final String verbPhrase;
        public final String mediumPhrase;
        public final String minimalPhrase;

        DivisionIntentType(String verbPhrase, String mediumPhrase, String minimalPhrase) {
            this.verbPhrase = verbPhrase;
            this.mediumPhrase = mediumPhrase;
            this.minimalPhrase = minimalPhrase;
        }

        public boolean isWithdrawalOrBreakout() {
            return this == HAUL_OUT_TO_VENT
                    || this == BREAK_OFF_AND_RETIRE
                    || this == RUN_THE_GAUNTLET;
        }
    }

    /**
     * Spec 01 / Wave 4: Structured origin tag for committed division intents (replaces fragile
     * string-matching on log reason prose inside {@code DivisionCommanderAI.commitIntent}).
     */
    public enum IntentSource {
        DOCTRINE,
        OTC_ORDER,
        SURVIVAL_OR_VENT,
        ENDGAME_MOP_UP,
        FULL_ASSAULT,
        PLAYER_DIRECT_OBJECTIVE,
        PLAYER_WAYPOINT,
        PLAYER_COMBAT_ORDER;

        public boolean isPlayerDirectOrder() {
            return this == PLAYER_DIRECT_OBJECTIVE
                    || this == PLAYER_WAYPOINT
                    || this == PLAYER_COMBAT_ORDER;
        }

        public boolean isExemptFromRapidFlipAudit() {
            return this == SURVIVAL_OR_VENT
                    || this == ENDGAME_MOP_UP
                    || this == FULL_ASSAULT
                    || isPlayerDirectOrder();
        }
    }

    /**
     * Kind of task the OTC hands a division while orchestrating the battle.
     */
    public enum OtcOrderType {
        NONE,
        FORM_LINE,      // Main Effort: hold a fixing position on the OTC primary threat
        ENGAGE_ASSIGNED,   // engage a specific allocated enemy division
        FLANK,            // envelop the target enemy division from an assigned flank side
        MARSHAL,     // move to a staging point and wait for the strike time
        EXECUTE_STRIKE,    // strike time reached: everyone commits onto the shared focus target
        REINFORCE,          // the one division sent to relieve the current crisis
        HOLD_RESERVE,     // stay in battlegroup reserve until committed
        GENERAL_CHASE,           // exploit: pursue a broken enemy division within the pursuit leash
        TACTICAL_RETREAT,        // Item E: offset space centroid by (dx, dy) to trade space for time without losing gun uptime
        FEIGN_RETREAT_TRAP,      // Item F: deliberate bait withdrawal that springs a synchronized alpha strike on pursuers
        MARCH_IN_ZONE            // Spec 01 C2-INV-18: monotonic approach march in assigned OTC Battle Zone before main-body contact
    }

    /**
     * Spec 01 C2-INV-18: Dynamic TSFC Operational Battle Zones spawned and deformed by the OTC.
     * Seeded at deployment from the active Grand Formation + LineStation echelons, and deformed in contact
     * by live TSFC supply/demand, weak-point seams, netSpaceControl, and active StrikePlan / Voidstrike kill-boxes.
     */
    public enum OtcBattleZoneType {
        VAN_RECON_SCREEN("FORWARD SCREEN", "SCREEN", PermanentDivisionManager.LineStation.VAN),
        CENTER_ANVIL("CENTER LINE", "CENTER", PermanentDivisionManager.LineStation.CENTER),
        PORT_WING_SECTOR("PORT FLANK", "PORT", PermanentDivisionManager.LineStation.CENTER),
        STARBOARD_WING_SECTOR("STBD FLANK", "STBD", PermanentDivisionManager.LineStation.CENTER),
        REAR_SANCTUARY("REAR LEE", "REAR", PermanentDivisionManager.LineStation.REAR),
        STRIKE_KILL_BOX("KILLZONE", "KILLZONE", PermanentDivisionManager.LineStation.VAN);

        public final String warroomLabel;
        public final String compactTag;
        public final PermanentDivisionManager.LineStation affinityBand;

        OtcBattleZoneType(String warroomLabel, String compactTag, PermanentDivisionManager.LineStation affinityBand) {
            this.warroomLabel = warroomLabel;
            this.compactTag = compactTag;
            this.affinityBand = affinityBand;
        }
    }

    /**
     * Spec 01 C2-INV-19: Dynamic fleet-relative tactical role computed against the live deployed friendly
     * (+ co-belligerent allied) combat roster across relative Anvil durability, P70 gun reach, and Time speed.
     */
    public enum FleetRelativeDivisionRole {
        HEAVY_LINE_ANVIL("Anvil Core"),
        LONG_RANGE_FIRE_SUPPORT("Long-Range Support"),
        INNER_EXPLOITATION("Inner Exploitation"),
        LIGHT_SCREEN_RECON("Light Screen"),
        CARRIER_STRIKE_SUPPORT("Carrier Support");

        public final String displayName;

        FleetRelativeDivisionRole(String displayName) {
            this.displayName = displayName;
        }
    }

    /**
     * Spec 01 C2-INV-20: Distinct C2 spatial coupling primitive corresponding to each {@code OtcAuthority}.
     */
    public enum OtcSpatialPrimitive {
        DRESSED_ECHELON("Dressed Echelon", "DRESSED"),
        OPERATIONAL_ZONES("Operational Zones", "ZONES"),
        VETO_ENVELOPES("Veto Envelopes", "VETO"),
        FIRE_CONTROL_SECTORS("Fire-Control Sectors", "FIRE CTRL");

        public final String displayName;
        public final String hudTag;

        OtcSpatialPrimitive(String displayName, String hudTag) {
            this.displayName = displayName;
            this.hudTag = hudTag;
        }
    }

    /**
     * Spec 01 C2-INV-20: Fleet-level operational maneuver geometry emerging from {@code OtcAuthority x Conduct of Battle}
     * symmetrically across Player, Allied AI, and Enemy OTCs.
     */
    public enum OtcOperationalGeometry {
        DRESSED_BATTLELINE("Dressed Battleline", "BATTLELINE"),
        CRUSHED_WING_OBLIQUE("Oblique Order", "OBLIQUE ORDER"),
        CONVERGENT_WOLFPACKS("Convergent Wolfpacks", "WOLFPACKS"),
        CARRIER_GUIDED_BREAKWATER("Carrier-Guided Breakwater", "BREAKWATER");

        public final String displayName;
        public final String hudTag;

        OtcOperationalGeometry(String displayName, String hudTag) {
            this.displayName = displayName;
            this.hudTag = hudTag;
        }
    }

    /**
     * Pre-allocated per-zone runtime state extracted from the 3-way (Own + Allied) ∩ Enemy TSFC field intersection
     * (zero per-tick heap allocation; divorced from Fleet-Wide Formation echelon boxes).
     */
    public static class OtcBattleZone {
        public static final int MAX_RECON_NODES = 16;

        public final OtcBattleZoneType type;
        public boolean active = false;
        public float lastActiveTime = -100f;
        public final Vector2f center = new Vector2f();
        public final Vector2f peakPoint = new Vector2f();
        public float peakIntensity = 0f;
        public float effectiveRadius = 0f;
        /** Radius for circular / focal zones (STRIKE_KILL_BOX). */
        public float focalRadius = 0f;
        public float friendlyTsfSupply = 0f;
        public float alliedTsfSupply = 0f;
        public float hostileTsfDemand = 0f;
        /** Strictly FoW-visible enemy TSF in this zone (excludes unspotted reserve padding). */
        public float spottedHostileTsfDemand = 0f;
        /** Friendly + Allied TSF actually in weapon reach of this zone's clash right now (TTA <= 3.5s). */
        public float engagedFriendlyTsfNow = 0f;
        /** Time-discounted uncommitted Friendly + Allied TSF closing within 3.5s < TTA <= 15s. */
        public float inboundFriendlyTsf15s = 0f;
        /** Earliest ETA (seconds) of an uncommitted friendly heavy/line division closing on this zone (>0 when inbound). */
        public float earliestReinforceEtaSec = -1f;
        /** True when physical time-horizon TTA supply fields were evaluated for this zone on the current tick. */
        public boolean timeHorizonEvaluated = false;
        /** True only when a friendly forward-screen / scouting surface hull has a visible enemy inside its vision circle. */
        public boolean scoutDirectVisionContact = false;
        /** True on CENTER_ANVIL when non-recon main-body surface combat divisions exist (prevents fake battleline cards in all-scout forces). */
        public boolean isMainBodyPresent = false;
        /** True on REAR_SANCTUARY when durable anvils, carriers, reserves, or venting divisions justify a Rear Lee envelope. */
        public boolean hasRearLeeAssets = false;
        /** Ordered port-to-starboard Recon Screen blanket nodes (zero-allocation primitive buffers for VAN_RECON_SCREEN). */
        public int reconNodeCount = 0;
        public final float[] reconNodeX = new float[MAX_RECON_NODES];
        public final float[] reconNodeY = new float[MAX_RECON_NODES];
        public final float[] reconNodeRadius = new float[MAX_RECON_NODES];
        public float reconSpanWidth = 0f;
        /** True when carrier ARMED_RECONNAISSANCE strike craft are also actively reconnoitering ahead. */
        public boolean hasCarrierReconSupport = false;
        public float seamOpportunityScore = 0f;
        public DivisionState primaryEnemyInZone = null;

        public OtcBattleZone(OtcBattleZoneType type) {
            this.type = type;
        }

        public float getEffectiveHorizonFriendlySupply() {
            if (timeHorizonEvaluated) {
                return engagedFriendlyTsfNow + inboundFriendlyTsf15s;
            }
            return friendlyTsfSupply + alliedTsfSupply;
        }
    }

    /**
     * Spec 01 C2-INV-22: Pre-allocated, data-driven 1..K Contested Engagement Zone ("Battle Zone") emerging wherever
     * opposing forces actually clash or close within a 15-second Time-to-Action (TTA) horizon — never restricted to a
     * fixed 3-slot wing template, and never crediting friendly cruisers/battleships 40 seconds away as present firepower.
     */
    public static class OtcEngagementZone {
        public static final int MAX_ZONES = 6;
        /** Same nonzero key for neighboring sectors of one front, valid only for this update. */
        public int frontKey;

        public boolean active = false;
        /** Stable cluster identity across ticks (matched by spatial/objective proximity for zero-strobe UI & C2). */
        public int persistentId = 0;
        public float lastActiveTime = -100f;
        public final Vector2f center = new Vector2f();
        public final Vector2f friendlyCog = new Vector2f();
        public final Vector2f enemyCog = new Vector2f();
        public float radius = 900f;
        /** Coordinates along the fleet's operational frame (s > 0 ahead of anchor, u < 0 port, u > 0 starboard). */
        public float frameS = 0f;
        public float frameU = 0f;
        /** Contested BattleObjectiveAPI within this clash if fought over an objective, else null. */
        public com.fs.starfarer.api.combat.BattleObjectiveAPI anchorObjective = null;
        /** Clean military sector name (e.g., "NAV BUOY ALPHA", "CENTER CLASH", "PORT FLANK", "FAR STBD CLASH", "REAR SECTOR"). */
        public String zoneTitle = "CENTER CLASH";

        /** Horizon 1 (Now, TTA <= 3.5s): Friendly + Allied TSF currently able to bring weapons to bear in this clash. */
        public float engagedFriendlyTsfNow = 0f;
        /** Horizon 2 (3.5s < TTA <= 15.0s): Time-discounted uncommitted Friendly + Allied TSF closing on this clash. */
        public float inboundFriendlyTsf15s = 0f;
        /** Horizon 1 (Now, TTA <= 3.5s): FoW-visible Hostile TSF currently bearing on this clash. */
        public float engagedHostileTsfNow = 0f;
        /** Horizon 2 (3.5s < TTA <= 15.0s): Time-discounted FoW-visible Hostile TSF closing on this clash. */
        public float inboundHostileTsf15s = 0f;

        /** Physical reach, including alternate fronts. Used for zone continuity and vanguard tactics. */
        public float mainBodyArrivalEtaSec = -1f;
        public DivisionState inboundMainBodyDivision = null;
        /** Earliest heavy division whose primary engagement is here. Not a reinforcement order. */
        public float primaryArrivalEtaSec = -1f;
        public DivisionState primaryArrivalDivision = null;
        public DivisionState leadFriendlyDivision = null;
        public DivisionState primaryEnemyDivision = null;
        // C2-INV-39: membership travels with the zone when clusters are sorted/compacted.
        static final int MAX_CONTACTS = 32;
        private final DivisionState[] contacts = new DivisionState[MAX_CONTACTS];
        private int contactCount;

        void addContact(DivisionState contact) {
            contacts[contactCount++] = contact;
        }
        public int engagedFriendlyDivCount = 0;
        public int engagedEnemyDivCount = 0;

        /** True when light/vanguard forces are severely outgunned right now (< 0.65x) while heavy main-body units are > 12s back. */
        public boolean vanguardOutgunnedTrap = false;
        /** Exposed enemy flank opportunity inside this clash (-1 = enemy port flank exposed, +1 = enemy starboard flank exposed, 0 = none). */
        public int exposedEnemyFlankSide = 0;
        public float exposedFlankScore = 0f;

        public float getImmediateForceRatio() {
            float enemyNow = Math.max(4f, engagedHostileTsfNow);
            return engagedFriendlyTsfNow / enemyNow;
        }

        // C2-INV-43: preserve physical reach for contact detection. Not every reachable
        // formation can deliver its fire at this front; subtract only from inbound TSF.
        float deferredFriendly, deferredHostile;
        // C2-INV-53: additional closing surface forces, never part of immediate or 15s relief.
        float lateFriendly, lateHostile;
        DivisionState closingLine;
        float closingLineEtaSec = -1f;
        public float outlookFriendly() { return projectedFriendlyTsf() + lateFriendly; }
        public float outlookHostile() { return projectedHostileTsf() + lateHostile; }
        public float getHorizon30sForceRatio() { return outlookFriendly() / Math.max(4f, outlookHostile()); }

        public float deliverableFriendly() { return Math.max(0f, inboundFriendlyTsf15s - deferredFriendly); }
        public float deliverableHostile() { return Math.max(0f, inboundHostileTsf15s - deferredHostile); }

        // Marginal arrivals alone are poor evidence that an established lead disappears.
        // Keep matched arrivals on both sides. Phase in the challenger's net surplus
        // over 75..125% of the gap. No prior to protect at first contact or parity.
        private float uncertainSurplus(float leader, float challenger, float net) {
            if (net <= 0f || engagedFriendlyTsfNow < 2f || engagedHostileTsfNow < 6f
                    || leader <= challenger || leader < 1.25f * challenger
                    || (leader == engagedHostileTsfNow && challenger >= 0.80f * leader)) return 0f;
            float confidence = Math.max(0f, Math.min(1f, 2f * (net / (leader - challenger) - 0.75f)));
            return net * (1f - confidence);
        }

        public float projectedFriendlyTsf() {
            float arrival = deliverableFriendly();
            return engagedFriendlyTsfNow + arrival - uncertainSurplus(engagedHostileTsfNow,
                    engagedFriendlyTsfNow, arrival - deliverableHostile());
        }

        public float projectedHostileTsf() {
            float arrival = deliverableHostile();
            return engagedHostileTsfNow + arrival - uncertainSurplus(engagedFriendlyTsfNow,
                    engagedHostileTsfNow, arrival - deliverableFriendly());
        }

        public float getHorizon15sForceRatio() {
            return projectedFriendlyTsf() / Math.max(4f, projectedHostileTsf());
        }

        public void reset() {
            active = false;
            frontKey = 0;
            radius = 900f;
            frameS = 0f;
            frameU = 0f;
            anchorObjective = null;
            engagedFriendlyTsfNow = 0f;
            inboundFriendlyTsf15s = 0f;
            engagedHostileTsfNow = 0f;
            inboundHostileTsf15s = 0f;
            deferredFriendly = deferredHostile = 0f;
            lateFriendly = lateHostile = 0f;
            closingLine = null;
            closingLineEtaSec = -1f;
            mainBodyArrivalEtaSec = -1f;
            inboundMainBodyDivision = null;
            primaryArrivalEtaSec = -1f;
            primaryArrivalDivision = null;
            leadFriendlyDivision = null;
            primaryEnemyDivision = null;
            while (contactCount > 0) contacts[--contactCount] = null;
            engagedFriendlyDivCount = 0;
            engagedEnemyDivCount = 0;
            vanguardOutgunnedTrap = false;
            exposedEnemyFlankSide = 0;
            exposedFlankScore = 0f;
        }
    }

    /**
     * Spec 01 C2-INV-19: Pre-allocated 32x32 zero-allocation scalar field grid storing the 3-way intersection of
     * (Own + Co-Belligerent Allied) TSFC envelopes against FoW-visible Enemy TSFC envelopes. Drives both OTC Battle
     * Zone extraction (watershed lobes that spawn, warp, and dissolve dynamically) and Warroom bilinear heatmap
     * smudges + marching-squares isobar contours.
     */
    public static class OtcTsfcBattleZoneField {
        public static final int GRID_N = 32;
        public static final int GRID_CELLS = GRID_N * GRID_N;

        public boolean valid = false;
        public boolean hasHistory = false;
        public boolean lastHadEnemyGroup = false;
        public float minX = -6000f;
        public float minY = -6000f;
        public float stepX = 400f;
        public float stepY = 400f;
        public float lastEvalTime = -100f;

        public float prevMinX = -6000f;
        public float prevMinY = -6000f;
        public float prevStepX = 400f;
        public float prevStepY = 400f;
        public float prevEvalTime = -100f;

        /** (Own + Allied) Space/Firepower ∩ Enemy Space/Firepower contact ridge [0..1]. */
        public final float[] clashField = new float[GRID_CELLS];
        /** Left/Port enemy-shoulder exploitation seam lobe [0..1] (0 in empty vacuum -> dissolves!). */
        public final float[] seamPortField = new float[GRID_CELLS];
        /** Right/Starboard enemy-shoulder exploitation seam lobe [0..1] (0 in empty vacuum -> dissolves!). */
        public final float[] seamStbdField = new float[GRID_CELLS];
        /** Pre-contact recon corridor haze OR in-contact threat-chord screen interdiction lens [0..1]. */
        public final float[] screenField = new float[GRID_CELLS];
        /** Positive (Own + Allied) anvil lee minus Enemy danger wind-shadow pool [0..1]. */
        public final float[] sanctuaryField = new float[GRID_CELLS];
        /** Signed local force balance [-1..+1] (<0 = enemy overmatch / crimson tint, >0 = friendly dominance / cyan tint). */
        public final float[] balanceField = new float[GRID_CELLS];

        public final float[] prevClashField = new float[GRID_CELLS];
        public final float[] prevSeamPortField = new float[GRID_CELLS];
        public final float[] prevSeamStbdField = new float[GRID_CELLS];
        public final float[] prevScreenField = new float[GRID_CELLS];
        public final float[] prevSanctuaryField = new float[GRID_CELLS];
        public final float[] prevBalanceField = new float[GRID_CELLS];

        public void snapshotToHistory() {
            if (!this.valid || this.stepX <= 1f || this.stepY <= 1f) {
                this.hasHistory = false;
                return;
            }
            this.hasHistory = true;
            this.prevMinX = this.minX;
            this.prevMinY = this.minY;
            this.prevStepX = this.stepX;
            this.prevStepY = this.stepY;
            this.prevEvalTime = this.lastEvalTime;
            System.arraycopy(clashField, 0, prevClashField, 0, GRID_CELLS);
            System.arraycopy(seamPortField, 0, prevSeamPortField, 0, GRID_CELLS);
            System.arraycopy(seamStbdField, 0, prevSeamStbdField, 0, GRID_CELLS);
            System.arraycopy(screenField, 0, prevScreenField, 0, GRID_CELLS);
            System.arraycopy(sanctuaryField, 0, prevSanctuaryField, 0, GRID_CELLS);
            System.arraycopy(balanceField, 0, prevBalanceField, 0, GRID_CELLS);
        }

        public float sampleHistoryChannel(float[] prevArr, float wx, float wy) {
            if (!hasHistory || prevStepX <= 1f || prevStepY <= 1f) return 0f;
            float gxF = (wx - prevMinX) / prevStepX;
            float gyF = (wy - prevMinY) / prevStepY;
            if (gxF < 0f || gyF < 0f || gxF > (GRID_N - 1) || gyF > (GRID_N - 1)) return 0f;
            int gx0 = Math.min(GRID_N - 2, (int) gxF);
            int gy0 = Math.min(GRID_N - 2, (int) gyF);
            float tx = Math.max(0f, Math.min(1f, gxF - gx0));
            float ty = Math.max(0f, Math.min(1f, gyF - gy0));
            int r0 = gy0 * GRID_N;
            int r1 = (gy0 + 1) * GRID_N;
            float v00 = prevArr[r0 + gx0];
            float v10 = prevArr[r0 + gx0 + 1];
            float v01 = prevArr[r1 + gx0];
            float v11 = prevArr[r1 + gx0 + 1];
            float v0 = v00 + (v10 - v00) * tx;
            float v1 = v01 + (v11 - v01) * tx;
            return v0 + (v1 - v0) * ty;
        }

        public void clear() {
            this.valid = false;
            java.util.Arrays.fill(clashField, 0f);
            java.util.Arrays.fill(seamPortField, 0f);
            java.util.Arrays.fill(seamStbdField, 0f);
            java.util.Arrays.fill(screenField, 0f);
            java.util.Arrays.fill(sanctuaryField, 0f);
            java.util.Arrays.fill(balanceField, 0f);
        }

        public void clearHistory() {
            this.hasHistory = false;
        }
    }

    /**
     * Coarse fleet-wide general signals that the OTC can hoist for friendly independent ships
     * (ships without a Division Commander, intra-division formation slots, or division target links).
     */
    public enum FleetIndependentCommand {
        NONE("No Independent Ships"),
        RALLY_ON_FLEET_CENTER("Signal: Rally on Fleet Center"),
        ENGAGE_PRIMARY_SECTOR("Signal: Advance on Primary Threat Sector"),
        REINFORCE_THREATENED_SECTOR("Signal: Rally to Threatened Sector"),
        PRESS_COORDINATED_STRIKE("Signal: Press Fleet Strike"),
        GENERAL_RETREAT_RALLY("Signal: General Recall to Reserve"),
        FULL_ASSAULT_CHARGE("Signal: General Chase / Full Assault");

        public final String displayName;

        FleetIndependentCommand(String displayName) {
            this.displayName = displayName;
        }
    }

    /**
     * A OTC tasking for one division. Re-issued every OTC evaluation; it lapses at
     * {@link #expiresTime} if the OTC stops issuing it.
     */
    public static class OtcOrder {
        public OtcOrderType type = OtcOrderType.NONE;
        public DivisionState targetEnemy;
        public DivisionState targetFriendly;
        public final Vector2f station = new Vector2f();
        public boolean hasStation;
        public float flankSide; // +1 / -1 relative to the enemy's facing axis, 0 = unassigned
        public int flankEchelonIndex = 0; // 0 = lead flanker on this side, 1+ = outer echeloned flankers
        public PermanentDivisionManager.DivisionFormation orderedFormation = null;
        public PermanentDivisionManager.DivisionSetpieceAttack orderedSetpieceAttack = null;
        public float expiresTime = -100f;
        public float issuedTime = -100f;
        public String reason = "";
        /** Incremented whenever the type or target changes, so division commanders re-evaluate immediately. */
        public int version;

        public boolean isActive(float now) {
            return type != OtcOrderType.NONE && now <= expiresTime;
        }

        public void clear() {
            if (type != OtcOrderType.NONE) {
                version++;
            }
            type = OtcOrderType.NONE;
            targetEnemy = null;
            targetFriendly = null;
            hasStation = false;
            flankSide = 0f;
            flankEchelonIndex = 0;
            orderedFormation = null;
            orderedSetpieceAttack = null;
            issuedTime = -100f;
            reason = "";
        }

        /** Sets the tasking and bumps {@link #version} only if it actually changed. */
        public void set(OtcOrderType newType, DivisionState enemy, DivisionState friendly, float side, float expires, String why) {
            boolean roleOrTargetChanged = newType != type
                    || enemy != targetEnemy
                    || friendly != targetFriendly;
            if (roleOrTargetChanged || Math.signum(side) != Math.signum(flankSide)) {
                version++;
            }
            if (roleOrTargetChanged || issuedTime < -50f) {
                issuedTime = Math.max(0f, expires - OtcBattlePlanner.TASK_TTL);
            }
            type = newType;
            targetEnemy = enemy;
            targetFriendly = friendly;
            flankSide = side;
            flankEchelonIndex = 0;
            orderedFormation = null;
            orderedSetpieceAttack = null;
            hasStation = false;
            expiresTime = expires;
            reason = why != null ? why : "";
        }
    }

    /**
     * A synchronized multi-division strike / setpiece: participants stage at their formation IPs,
     * then all commit at the strike time onto the target division in coordinated formation carriages.
     */
    public static class StrikePlan {
        public DivisionState target;
        public PermanentDivisionManager.MultiDivisionSetpiece setpieceType =
                PermanentDivisionManager.MultiDivisionSetpiece.NONE;
        public final List<DivisionState> participants = new ArrayList<>();
        public final Map<String, Vector2f> marshalOffsets = new HashMap<>();
        public final Map<String, PermanentDivisionManager.DivisionSetpieceAttack> participantSetpieces = new HashMap<>();
        public final Map<String, PermanentDivisionManager.DivisionFormation> participantFormations = new HashMap<>();
        public float createdTime;
        public float lastTargetVisibleTime;
        public float strikeTime;
        public boolean committed;
        public boolean carrierSortieCommitted;
        public float commitTime = -100f;
        /** Spec 01 C2-INV-21: when the slowest recruited striker is planned to arrive (now + slowest ETA at planning). */
        public float plannedImpactTime = -100f;
        public ShipAPI focusShip;
        public final Vector2f anchorPos = new Vector2f();
        public boolean anchorInitialized = false;

        public void updateSmoothedAnchor(Vector2f rawPos) {
            if (rawPos == null) return;
            if (!anchorInitialized) {
                anchorPos.set(rawPos);
                anchorInitialized = true;
                return;
            }
            float dx = rawPos.x - anchorPos.x;
            float dy = rawPos.y - anchorPos.y;
            float dist = (float) Math.sqrt(dx * dx + dy * dy);
            if (dist <= 1f) return;
            if (dist <= 260f) {
                anchorPos.x += dx * 0.42f;
                anchorPos.y += dy * 0.42f;
            } else {
                float step = Math.min(dist, Math.max(165f, dist * 0.28f));
                anchorPos.x += (dx / dist) * step;
                anchorPos.y += (dy / dist) * step;
            }
        }
    }

    /**
     * RPG/Commander profile derived from an officer or fleet commander's personality and level.
     */
    public static class CommanderProfile {
        public final PersonAPI person;
        public final String commanderName;
        public final String personalityId;

        public float aggressionBias;      // 0.3 (timid) .. 1.6 (reckless)
        public float stationKeepingStrictness;  // higher = tighter spacing & stricter pursuit leash
        public float rotationFluxThreshold; // avg flux/hull pressure at which division rotates out
        public float commitForceRatio;  // friendly/enemy ratio needed to press or strike
        public float decisionCadenceSeconds;
        public float intentCommitSeconds;   // how long a non-urgent intent is held before it may change

        public CommanderProfile(PersonAPI person, String fallbackTitle) {
            this.person = person;
            if (person != null && person.getNameString() != null && !person.getNameString().trim().isEmpty()) {
                this.commanderName = person.getNameString().trim();
            } else {
                this.commanderName = fallbackTitle;
            }

            String pId = Personalities.STEADY;
            if (person != null && person.getPersonalityAPI() != null && person.getPersonalityAPI().getId() != null) {
                pId = person.getPersonalityAPI().getId();
            }
            this.personalityId = pId;

            int lvl = 1;
            if (person != null && person.getStats() != null) {
                lvl = Math.max(1, person.getStats().getLevel());
            }

            float skillBonus = Math.min(0.25f, (lvl - 1) * 0.035f);
            switch (pId) {
                case Personalities.RECKLESS:
                    this.aggressionBias = 1.55f;
                    this.stationKeepingStrictness = 0.78f + skillBonus * 0.5f;
                    this.rotationFluxThreshold = 0.80f;
                    this.commitForceRatio = 0.72f;
                    this.decisionCadenceSeconds = Math.max(2.2f, 3.2f - skillBonus * 2f);
                    this.intentCommitSeconds = 5.0f;
                    break;
                case Personalities.AGGRESSIVE:
                    this.aggressionBias = 1.28f;
                    this.stationKeepingStrictness = 0.95f + skillBonus * 0.5f;
                    this.rotationFluxThreshold = 0.72f;
                    this.commitForceRatio = 0.88f;
                    this.decisionCadenceSeconds = Math.max(2.0f, 3.0f - skillBonus * 2f);
                    this.intentCommitSeconds = 6.5f;
                    break;
                case Personalities.CAUTIOUS:
                    this.aggressionBias = 0.78f;
                    this.stationKeepingStrictness = 1.25f + skillBonus * 0.5f;
                    this.rotationFluxThreshold = 0.56f;
                    this.commitForceRatio = 1.22f;
                    this.decisionCadenceSeconds = Math.max(2.2f, 3.2f - skillBonus * 2f);
                    this.intentCommitSeconds = 9.5f;
                    break;
                case Personalities.TIMID:
                    this.aggressionBias = 0.55f;
                    this.stationKeepingStrictness = 1.38f + skillBonus * 0.5f;
                    this.rotationFluxThreshold = 0.48f;
                    this.commitForceRatio = 1.45f;
                    this.decisionCadenceSeconds = Math.max(2.5f, 3.5f - skillBonus * 2f);
                    this.intentCommitSeconds = 10.0f;
                    break;
                case Personalities.STEADY:
                default:
                    this.aggressionBias = 1.00f;
                    this.stationKeepingStrictness = 1.10f + skillBonus * 0.5f;
                    this.rotationFluxThreshold = 0.65f;
                    this.commitForceRatio = 1.02f;
                    this.decisionCadenceSeconds = Math.max(2.0f, 3.0f - skillBonus * 2f);
                    this.intentCommitSeconds = 8.0f;
                    break;
            }
        }
    }

    /**
     * T-S-F-C Tactical Zone classification for any point or ship position on the battlefield.
     */
    public enum TacticalZoneType {
        SAFE_ZONE("Safe Zone"),
        OVERMATCH_BAND("Overmatch Band"),
        ENGAGEMENT_ZONE("Engagement Zone"),
        KILL_ZONE("Kill Zone");

        public final String displayName;

        TacticalZoneType(String displayName) {
            this.displayName = displayName;
        }
    }

    /**
     * Intra-division rank-relief state for individual ships within a fighting division.
     */
    public enum ShipRankState {
        FRONT_ENGAGEMENT,
        RELIEF_SAFE,
        RETURNING_FRONT
    }

    /**
     * Intra-division 3-band TSFC Engagement Zone Regime (`STRIKE` / `ENGAGE` / `REAR`), governing both
     * formation geometry (planar `LINE_ABREAST` gun-trading vs concave `REVERSE_SEMICIRCLE` strike envelopment
     * vs `FORWARD_WEDGE` spearhead vs defensive dome/relief) and standoff vs strike station depth.
     */
    public enum DivisionZoneRegime {
        ENGAGE_LINE("Engage Line"),
        STRIKE_ENVELOP("Strike Envelop"),
        STRIKE_SPEARHEAD("Strike Spearhead"),
        REAR_RELIEF("Rear Relief"),
        DEFENSIVE_SCREEN("Defensive Screen");

        public final String displayName;

        DivisionZoneRegime(String displayName) {
            this.displayName = displayName;
        }
    }

    /**
     * runtime state of a single division on either side.
     */
    public static class DivisionState {
        public final String id;
        public final int side; // 0 = player, 1 = enemy
        public boolean isAlliedDivision = false; // true when belonging to side-0 allied AI battlegroup
        public final int divisionNumber;
        public DivisionArchetype archetype;
        float nextContactDiagnosticTime = -100f;
        public String displayName;
        public CommanderProfile commander;
        public DivisionNomenclature.NomenclatureCategory nomenclatureCategory =
                DivisionNomenclature.NomenclatureCategory.HUMAN_NAVAL;
        /** Spec 01 C2-INV-10: Active corrupted/functional Threat callsign frame (`0..5`), or `-1` before init. */
        public int threatNameFrame = -1;
        /** Spec 01 C2-INV-10: Remaining unpaused simulation seconds until the next Threat name change (`5.0..30.0s` in `0.1s` steps). */
        public float threatNameRemainingSeconds = -1f;
        /** Last unpaused `engine.getTotalElapsedTime(false)` reading used to advance {@link #threatNameRemainingSeconds}. */
        public float lastThreatNameClockSeconds = Float.NaN;

        public final List<ShipAPI> members = new ArrayList<>();
        public final List<ShipCapabilityProfile> profiles = new ArrayList<>();
        public ShipAPI flagship;

        // Capabilities aggregated from member profiles
        public boolean hasMissileStrikeCapability;
        public float primaryMissileLoadoutRatio = 0f;
        public float lastPhaseMissileSalvoTimestamp = -100f;
        public boolean hasCarrierCapability;
        public boolean isScreenCapable;
        public boolean isFastFlanker;
        public float avgMaxSpeed = 100f;
        public float avgEngageRange = 800f;
        public float medianMainBatteryRange = 0f;
        /** Spec 01 C2-INV-11: division median of each ship's main-battery bearing range (70% of gun OP bears). */
        public float medianMainBatteryBearingRange = 0f;
        public float minMainBatteryRange = 0f;
        public boolean hasExplicitCustomStandoff = false;
        public boolean hasExplicitCustomStrikeRange = false;
        public float carrierStandoffRange = 3200f;
        public boolean carrierStandoffMatchFighterRange = true;
        public boolean hasExplicitCustomCarrierStandoff = false;

        // Spec 01 C2-INV-31: Division-level concentrated fire target lock & decisive flux-advantage kill-press state
        public ShipAPI designatedFocusShip = null;
        public float focusTargetLockedSince = -100f;

        // C2-INV-57: a recent helm request, not a new order or proof of displacement.
        float stationAssistAt = -100f;
        int stationAssistZoneId, stationAssistOrderVersion;
        ShipAPI stationAssistContact;
        DivisionIntentType stationAssistIntent;

        boolean recentStationAssist(OtcEngagementZone zone, float now) {
            return now >= stationAssistAt && now - stationAssistAt < 0.65f
                    && stationAssistAt >= lastIntentChangeTime && stationAssistIntent == currentIntent
                    && stationAssistOrderVersion == otcOrder.version && stationAssistZoneId == zone.persistentId
                    && stationAssistContact != null && stationAssistContact == designatedFocusShip
                    && !isShipUnable(stationAssistContact) && !stationAssistContact.isPhased()
                    && !isUnderAnyPlayerCommandOrder() && directOrderShipIds.isEmpty();
        }
        public int focusTargetBearingShips = 0;
        public float focusTargetKillPress = 0f;

        // Spec 01 C2-INV-38: Granular 10 Hz TSFC Kill-Window Calculus, Angular Outmaneuver & Superior-Force Harassment
        public ShipAPI killWindowTarget = null;
        public boolean killWindowActive = false;
        public boolean killWindowRequiresSystems = false;
        public float killWindowDurationSec = 0f;
        public float killWindowTtkBaseSec = 999f;
        public float killWindowTtkSysSec = 999f;
        public float killWindowExposureRisk = 0f;
        public float killWindowDetectedAt = -100f;
        public float killWindowExpiresAt = -100f;
        public float killWindowLastEvalTime = -100f;
        public float killWindowPreferredBearingDeg = 0f;
        public float angularOutmaneuverRatio = 0f;
        public float harassmentTimeAdvantage = 0f;

        // Spec 01 C2-INV-32: Division-Leader-owned 3-band Engagement Envelope, whole-division commitment sensor,
        // synchronized short-range AMB/Strike pack-wave cycle, and peer-negotiated firing-lane sector claim
        public boolean engagementEnvelopeValid = false;
        public final Vector2f zoneTargetAnchor = new Vector2f();
        public float zoneTargetHullDepth = 180f;
        public float zoneStrikeInnerRadius = 240f;
        public float zoneStrikeOuterRadius = 520f;
        public float zoneEngageInnerRadius = 520f;
        public float zoneEngageOuterRadius = 1050f;
        public float zoneRearSanctuaryRadius = 1450f;
        public int zoneAbleMemberCount = 0;
        public int zoneBearingMemberCount = 0;
        public int zoneClearLofBearingCount = 0;
        public float zoneEngagedMemberFraction = 0f;
        public boolean strikePackWaveActive = false;
        public float strikePackWaveStateSince = -100f;
        public boolean hasClaimedFiringSector = false;
        public final Vector2f claimedSectorTargetPos = new Vector2f();
        public float claimedSectorBearingDeg = 0f;
        public float claimedSectorHalfSpanDeg = 18f;
        public float claimedSectorInnerRadius = 400f;
        public float claimedSectorOuterRadius = 1100f;

        // Spec 01 C2-INV-35: Division-Leader Frontage Negotiation (extend the line around a shared target, never stack
        // in depth on one bearing; a division with no frontage left seeks work elsewhere)
        public final Vector2f claimedSectorStationPoint = new Vector2f();
        public boolean frontageSlotActive = false;
        /** Side of the friendly front bearing the frontage slot extends to: -1 port, +1 starboard, 0 none. */
        public int frontageSlotSide = 0;
        public String frontageSlotTargetId = null;
        public float frontageSlotBearingDeg = 0f;
        public float frontageSlotClaimTime = -100f; // last time a frontage slot was held
        public float frontageWrapDeg = 0f;
        public float frontageSaturatedSince = -100f;
        public String frontageSaturationCandidateId = null;
        public String frontageSaturatedTargetId = null;
        public float frontageSaturatedUntil = -100f;
        public int frontageExtensionCount = 0;
        /** Held frontage bearing/radius in the target's frame: changed only deliberately (deadband, persistence, rate limit). */
        public String frontageHeldTargetId = null;
        public float frontageHeldBearingDeg = 0f;
        public float frontageHeldRadius = 0f;
        public float frontageHeldTime = -100f;
        public float frontageDriftSince = -1f;
        /** Spec 01 C2-INV-37: Minimum side-switch dwell, arc-walk direction persistence, and flicker tolerance. */
        public float frontageLastSideSwitchTime = -100f;
        public int frontageWalkDirSign = 0;
        public float frontageLastContestedTime = -100f;
        /** Spec 01 C2-INV-37: Preferred Convergence bearing hint published by BFE into frontage negotiation. */
        public String preferredConvergenceBearingTargetId = null;
        public float preferredConvergenceBearingDeg = 0f;
        public float preferredConvergenceBearingTime = -100f;
        // Spec 01 C2-INV-36: TSFC marginal exchange. On an enemy division (as seen by its opponents): friendly TSF in
        // contact with it, cached per evaluation tick.
        public float fixTsfEvalTime = -100f;
        public float fixTsfTotal = 0f;
        public Object fixTsfGroupRef = null;
        // On a striking division: the current run's exchange, its quiet-side approach bearing and contact clock.
        public float strikeRunExchange = 0f;
        public String strikeQuietSideTargetId = null;
        public float strikeQuietSideBearingDeg = 0f;
        public float strikeQuietSideTime = -100f;
        public float strikeRunContactSince = -1f;
        /** Marginal exchange X x catch probability p against the division's resolved target (1 = parity). */
        public float lastTargetExchange = 1f;
        /** True while a peer or friendly obstacle shares this division's target (frontage is actually negotiated). */
        public boolean frontageContested = false;

        // Customizable Fleet Doctrine & Division-specific settings (in-game units; Paragon length = 364u)
        public float stationSpacing = 450f;
        public float divisionInterval = 950f;
        public float standoffRange = 850f;
        /** Close-in Strike engagement band range (torpedo / short-horizon alpha burst envelope, <= standoffRange). */
        public float strikeRange = 560f;
        public float stationKeepingMult = 1.0f;
        public PermanentDivisionManager.DivisionMovementStickiness doctrinalMovementStickiness =
                PermanentDivisionManager.DivisionMovementStickiness.BALANCED;
        public PermanentDivisionManager.DivisionMovementStickiness activeMovementStickiness =
                PermanentDivisionManager.DivisionMovementStickiness.BALANCED;
        public boolean speedGovernorEnabled = false;
        public PermanentDivisionManager.DivisionEngineTelegraph doctrinalEngineTelegraph =
                PermanentDivisionManager.DivisionEngineTelegraph.AUTO;
        public PermanentDivisionManager.DivisionEngineTelegraph activeEngineTelegraph =
                PermanentDivisionManager.DivisionEngineTelegraph.FLANK;
        public final Set<String> directOrderShipIds = new HashSet<>();
        public boolean inIndividualCombatMovementMode = false;
        // Local, refreshed by the division commander. No persistent cap or OTC order.
        ShipAPI openingPaceShip;
        ShipAPI openingPaceContact;
        float openingPaceUntil;
        public float openingPhaseDurationSeconds = 45f;
        public PermanentDivisionManager.DivisionMissionType openingMission =
                PermanentDivisionManager.DivisionMissionType.SCOUTING;
        public PermanentDivisionManager.DivisionMissionType mainMission =
                PermanentDivisionManager.DivisionMissionType.CLOSE_ACTION;
        public PermanentDivisionManager.StrikeCraftMissionType strikeCraftOpeningMission = null;
        public PermanentDivisionManager.StrikeCraftMissionType strikeCraftMainMission = null;
        public PermanentDivisionManager.StrikeCraftCapReserve strikeCraftCapReserve =
                PermanentDivisionManager.StrikeCraftCapReserve.NONE;
        public DivisionIntentType currentStrikeCraftIntent = null;
        public DivisionState strikeCraftTargetEnemyDivision = null;
        public DivisionState strikeCraftTargetFriendlyDivision = null;

        public DivisionIntentType getEffectiveStrikeCraftIntent() {
            return currentStrikeCraftIntent != null ? currentStrikeCraftIntent : currentIntent;
        }

        public DivisionState getEffectiveStrikeCraftTargetEnemyDivision() {
            return currentStrikeCraftIntent != null ? strikeCraftTargetEnemyDivision : targetEnemyDivision;
        }

        public DivisionState getEffectiveStrikeCraftTargetFriendlyDivision() {
            return currentStrikeCraftIntent != null ? strikeCraftTargetFriendlyDivision : targetFriendlyDivision;
        }
        public PermanentDivisionManager.LineStation lineStation =
                PermanentDivisionManager.LineStation.CENTER;
        public PermanentDivisionManager.LineStation observedEchelonBand =
                PermanentDivisionManager.LineStation.CENTER;
        public OtcBattleZoneType assignedBattleZone = OtcBattleZoneType.CENTER_ANVIL;
        public OtcBattleZoneType observedBattleZone = OtcBattleZoneType.CENTER_ANVIL;
        /** Active 1..K Engagement Zone index [0..OtcEngagementZone.MAX_ZONES-1] this division is fighting in or closing on (-1 if out of contact). */
        public int activeEngagementZoneIndex = -1;
        /** Physical Time-to-Action (seconds) to bring this division's main battery to bear on its activeEngagementZoneIndex (0s if already in range). */
        public float activeEngagementZoneTtaSec = 99f;
        public FleetRelativeDivisionRole fleetRelativeRole = FleetRelativeDivisionRole.HEAVY_LINE_ANVIL;
        public float unengagedFlankDwellSec = 0f;
        public float lastFlankDwellUpdateTime = -100f;
        public String lastFlankDwellTargetId = null;
        public float echelonLateralOffset = 0f;
        public boolean echelonLaneInitialized = false;
        public PermanentDivisionManager.DivisionFormation doctrinalFormation =
                PermanentDivisionManager.DivisionFormation.LINE_ABREAST;
        public PermanentDivisionManager.DivisionFormation activeFormation =
                PermanentDivisionManager.DivisionFormation.LINE_ABREAST;
        public PermanentDivisionManager.DivisionFormation otcOrderedFormation = null;
        public float formationHeadingX = 0f;
        public float formationHeadingY = 1f;
        public boolean formationHeadingInitialized = false;
        public float lastFormationChangeTime = -999f;

        // Scope Item 1 & 3: Setpiece Division Attacks in Formation & Multi-Division / Fleet-Wide Formation stationing
        public PermanentDivisionManager.DivisionSetpieceAttack doctrinalSetpieceAttack =
                PermanentDivisionManager.DivisionSetpieceAttack.AUTO_TACTICAL;
        public PermanentDivisionManager.DivisionSetpieceAttack activeSetpieceAttack =
                PermanentDivisionManager.DivisionSetpieceAttack.NONE;
        public int setpieceStage = 0; // 0 = Inactive, 1 = Dressing at IP, 2 = Executing Formation Pass
        public float setpieceStageStartTime = -999f;
        public float lastSetpieceEndTime = -999f;
        public final Vector2f setpieceIpPoint = new Vector2f();
        public final Vector2f setpiecePassTarget = new Vector2f();
        public final Vector2f fleetFormationOffset = new Vector2f();
        public boolean hasFleetFormationOffset = false;
        // C2-INV-41: shared by all captains of this combat division, never persisted to doctrine.
        float formationSupport = 0f;
        float formationSupportTime = -100f;
        public int fleetFormationRank = 0;
        public int fleetFormationWingSide = 0; // -1 = port wing, 0 = center/apex spearhead, +1 = starboard wing
        public int fleetFormationSlotIndex = -1;
        public int consentedWingSide = 0; // Persistent wing side (-1 port, 0 center, +1 starboard) under OTC/Grand Formation Consent
        public int pursuitSpawnZone = 0;  // -1 = deployed Left (port flank), 0 = Center/Regular, +1 = deployed Right (starboard flank)
        public boolean initialDeploymentMarshalled = false;
        // Persistent Doubling / flank-side memory so brief strike/vent/reinforce tasks never flip port <-> starboard on the same enemy division
        public float lastCommittedFlankSide = 0f;
        public String lastCommittedFlankTargetId = null;
        public float lastCommittedFlankTimestamp = -999f;
        public float lastReinforceAssignedTimestamp = -999f;
        public String lastReinforceTargetId = null;

        // OTC Force-Distribution Overkill & Combat Threat Weight telemetry
        public float combatThreatWeight = 1.0f; // [0.25..1.0] discounts stray freighters/auxiliaries relative to warships
        public float committedFriendlyTsfAgainst = 0f;
        public float overkillCapTsf = 0f;
        public boolean isOverkilled = false;

        // Dynamic telemetry updated every evaluation tick
        public final Vector2f centroid = new Vector2f();
        public final Vector2f velocity = new Vector2f();
        public float spreadRadius;
        public float rawAllMemberSpreadRadius;
        public float stationKeepingRadius;
        public float stationKeepingRatio; // spreadRadius / stationKeepingRadius (measured on the core cluster)
        public final Set<String> detachedStragglerIds = new HashSet<>();
        public final Set<String> isolatedShipIds = new HashSet<>();
        public int coreMemberCount;
        public float coreTsfRatio = 1.0f;
        public float avgFluxLevel;
        public float maxMemberFluxLevel;
        public float avgHullLevel;
        public float totalEffectiveHp;
        public float maxEffectiveHp;
        public float effectiveHpRatio = 1.0f;
        public float anvilDurability;
        public float maxAnvilDurability;
        public float localFriendlyStrength;
        public float localEnemyStrength;
        public float localForceRatio; // TSF-synthesized local combat power ratio (Time x Space x Firepower)
        public float tsfCombatPower;  // Division's own Lanchester TSF combat power
        public float targetTsfRatio = 1.5f; // Pairwise TSF engagement ratio against current/candidate target division
        public boolean inEnemyReinforcementHazard = false;
        public float gauntletStartTime = -100f;
        public float antiShieldFirepowerRatio = 0.5f; // [0..1] kinetic/anti-shield share of ready firepower
        public float antiArmorFirepowerRatio = 0.5f;  // [0..1] HE/anti-armor share of ready firepower
        public float magazineReloadingRatio = 0.0f;   // [0..1] fraction of non-missile burst magazines currently depleted/reloading
        public float shieldedActiveDefenseShare = 0.5f; // [0..1] cached share of ready shielded low-flux FP for O(1) matchup checks
        public float armorExposedDefenseShare = 0.2f;   // [0..1] cached share of shieldless/high-flux/overloaded FP
        public float cachedDefenseAvgFlux = -1f;
        public boolean defenseProfileReady = false;
        public float incomingAlphaThreat;
        public float incomingShortDotThreat;
        public float incomingSustainedDotThreat;
        public float incomingPdThreat;
        public float incomingHybridThreat;
        public float crossfireCordonIndex; // 0.0 = unidirectional, >= 0.35 = L-cordon, >= 0.60 = U-cordon
        public float smoothedDangerScore;
        public boolean hasShipNeedingHelp;
        public ShipAPI shipNeedingHelp;
        public boolean hasAdriftMember;
        public ShipAPI adriftMember;
        public boolean hasRearBlinkOrFlankInfiltration;
        public ShipAPI rearInfiltratorEnemyShip;
        public ShipAPI rearThreatProtectedMember;
        public int usableStrikeAmmoCount;
        // Explicit violent contact / engagement telemetry (0.0 = out of contact, 1.0 = full weapon/flux exchange)
        public float activeWeaponFiringRatio = 0f;
        public float violentContactIntensity = 0f;
        public float effectiveEngagementLevel = 0f;    // Combined C2 engagement reading: max(violentContactIntensity, firepowerInRangeUptime * 0.92f) * cohesion
        public float engagedTsfMass = 0f;
        // Live weapon firepower & effective-firepower-in-range uptime (Items A, B, C)
        public float liveFirepowerScore = 0f;         // Current ready weapon firepower (discounts reloading/disabled/empty mounts; phase ships keep latent threat)
        public float maxFirepowerScore = 0f;          // Unreloaded / uninjured peak firepower capacity
        public float weaponReadinessRatio = 1.0f;     // liveFirepowerScore / max(1, maxFirepowerScore)
        public float inRangeFirepowerScore = 0f;      // Friendly weapon firepower currently in range & arc of visible enemies
        public float firepowerInRangeUptime = 0f;     // Smoothed ratio of live firepower currently bearing in range (0..1)
        public float incomingInRangeFirepower = 0f;   // Hostile weapon firepower currently in range & arc of this division
        public float firepowerExchangeRatio = 1.0f;   // (inRangeFirepowerScore + 15) / (incomingInRangeFirepower + 15)
        // Spec 01 C2-INV-24: Live friendly hull line-of-fire occlusion telemetry (0..1 share of ready gunnery shadowed by friendlies)
        public float friendlyLofOccludedFraction = 0f;
        public float friendlyLofUnmaskSign = 0f;      // -1 = unmask starboard/CW, +1 = unmask port/CCW around target bearing

        // Time Layer (Mobility horizon & Directional Engagement Level / Fixing)
        public static final int TIME_DIRECTIONS = 24;
        public float weightedTimeSpeed;       // Weighted division speed (FP-weighted + slowest core hull anchor)
        public float turnAgilityRatio = 0.55f;// [0.18..1.0] weighted hull turn-rate & omni-maneuvering agility
        public float forwardMobilityBurstRatio = 0.0f; // [0.0..0.28] ready mobility ship-system / Zero-Flux forward burst
        public float freeTimeRadius;          // Unencumbered reach over tactical time horizon
        public float engagementLevel;         // 0.0 = free to maneuver, up to 0.85 = pinned by enemy Space/Firepower
        public float timeFreedomFactor = 1.0f;// 1.0 - engagementLevel
        public float effectiveTimeRadius;     // freeTimeRadius * timeFreedomFactor
        public final float[] directionalEngagement = new float[TIME_DIRECTIONS];
        public final float[] directionalTimeRadii = new float[TIME_DIRECTIONS];
        public boolean directionalTimeInitialized = false;

        // Space Layer (Zone of Control: Dominated Up Close, Dominated Nearby, Potentially Dominated)
        public float spaceInnerRadius;        // Directly dominated up close
        public float spaceDominatedRadius;    // Dominated nearby (sustained weapon reach)
        public float spacePotentialRadius;    // Potentially dominated given Time + Firepower
        public float spaceDominanceWeight;    // Firepower & readiness weighted authority
        public float friendlySpaceSupport;    // Overlapping friendly Space authority at division centroid
        public float hostileSpacePressure;    // Overlapping enemy Space authority at division centroid
        public float netSpaceControl;         // friendlySpaceSupport - hostileSpacePressure
        public boolean isStrongpoint;         // High mutual Space overlap in line of battle
        public boolean isWeakPoint;           // Exposed seam / low mutual Space overlap
        public final float[] directionalSpaceInnerRadii = new float[TIME_DIRECTIONS];
        public final float[] directionalSpaceDominatedRadii = new float[TIME_DIRECTIONS];
        public final float[] directionalSpacePotentialRadii = new float[TIME_DIRECTIONS];
        public final float[] directionalFirepowerRadii = new float[TIME_DIRECTIONS];
        public boolean directionalSpaceInitialized = false;
        public float edgeProximityPinch = 0f; // 0.0 in open center, up to 1.0 when pinched against map boundary

        // "Unable" / retreating unit state (Item F)
        public int ableMemberCount = 0;
        public int retreatingMemberCount = 0;
        public float retreatingFraction = 0f;
        public boolean isUnableDivision = false;

        // Convergence Layer (AI / Threat / Abyssal & Alpha Core-commanded flagship decision-making)
        public boolean useConvergence = false;
        public Boolean forceConvergenceOverride = null;
        public float convergenceScore = 0f;
        public final Vector2f convergenceFocalPoint = new Vector2f();
        public float convergenceEnvelopeRadius = 0f;
        public float convergenceMinCardinalRadius = 0f;
        public final float[] directionalConvergenceRadii = new float[TIME_DIRECTIONS];
        public boolean directionalConvergenceInitialized = false;

        // 0.10s TSFC Keyframe Interpolation State (for smooth 60+ FPS Warroom animations; keyframes > 2.0s old are binned)
        public float prevTsfcKeyframeTime = -100f;
        public float currTsfcKeyframeTime = -100f;
        public boolean tsfcKeyframesInitialized = false;
        public float prevFreeTimeRadius = 0f;
        public float prevEffectiveTimeRadius = 0f;
        public float prevEngagementLevel = 0f;
        public float prevSpaceInnerRadius = 0f;
        public float prevSpaceDominatedRadius = 0f;
        public float prevSpacePotentialRadius = 0f;
        public float prevSpaceDominanceWeight = 0f;
        public float prevCrossfireCordonIndex = 0f;
        public float prevConvergenceScore = 0f;
        public final Vector2f prevConvergenceFocalPoint = new Vector2f();
        public float prevConvergenceEnvelopeRadius = 0f;
        public float prevConvergenceMinCardinalRadius = 0f;
        public final float[] prevDirectionalTimeRadii = new float[TIME_DIRECTIONS];
        public final float[] prevDirectionalSpaceInnerRadii = new float[TIME_DIRECTIONS];
        public final float[] prevDirectionalSpaceDominatedRadii = new float[TIME_DIRECTIONS];
        public final float[] prevDirectionalSpacePotentialRadii = new float[TIME_DIRECTIONS];
        public final float[] prevDirectionalFirepowerRadii = new float[TIME_DIRECTIONS];
        public final float[] prevDirectionalConvergenceRadii = new float[TIME_DIRECTIONS];

        // Current C2 orders, station endpoint, and out-of-contact wide-arc route waypoint
        public DivisionIntentType currentIntent = DivisionIntentType.CLOSE_UP;
        public DivisionState targetEnemyDivision;
        public DivisionState targetFriendlyDivision;
        public float lastCapTargetSelectTime = -100f;
        public BattleObjectiveAPI targetObjective;
        public final Vector2f stationPoint = new Vector2f();
        public final Vector2f routeWaypoint = new Vector2f();
        public boolean hasRouteWaypoint = false;
        public float routeSkirtSide = 0f;
        public final Map<String, Float> stragglerSkirtSideByShipId = new HashMap<>();
        // Persistent intra-division station-keeping slot assignment (shipId -> slot index 0..n-1)
        public final Map<String, Integer> assignedSlotByShipId = new HashMap<>();
        public PermanentDivisionManager.DivisionFormation lastSlotAssignedFormation = null;
        public int lastSlotAssignedCount = 0;
        // Tracks wings that already completed a Voidstrike sortie against the current target so non-returning
        // fighter escorts do not keep an eternal Voidstrike alive after the strike wave culminates
        public final Set<String> culminatedVoidstrikeWingKeys = new HashSet<>();
        public String culminatedVoidstrikeTargetKey = null;

        public AssignmentTargetAPI activeWaypoint;
        public float lastIntentEvaluatedTime = -100f;
        public float lastIntentChangeTime = -100f;
        public float lastLogAnnouncementTime = -100f;
        public String lastLoggedSignature = "";
        public float lastHudAnnouncementTime = -100f;
        public DivisionIntentType lastHudIntent = null;
        public float strikeCommittedTimestamp = -100f;
        public float lastBreakOffTimestamp = -100f;
        public boolean isDesignatedReserve = false;
        /** True while the division is executing a player Command Window objective order (outranks OTC tasking). */
        public boolean underDirectObjectiveOrder = false;
        /** Specific Command Window objective assignment type (`CAPTURE`, `ASSAULT`, `CONTROL`, `DEFEND`, `RECON`). */
        public CombatAssignmentType directObjectiveOrderType = null;
        /** Single ship ID designated to step inside the `< 700 su` capture ring while wingmen hold combat formation. */
        public String designatedCapperShipId = null;
        /** True while the division is executing a player Command Window spatial waypoint / rally / recon order. */
        public boolean underDirectWaypointOrder = false;
        /** True while the division's hulls are executing a player Command Window enemy-ship order (`ENGAGE`, `INTERCEPT`, `HARASS`, `STRIKE`). */
        public boolean underDirectEnemyOrder = false;
        public CombatAssignmentType directEnemyOrderType = null;
        public ShipAPI directTargetEnemyShip = null;
        /** True while the division's air wings are executing a player Command Window `STRIKE` ("Fighter Strike") order. */
        public boolean underDirectStrikeCraftOrder = false;
        public ShipAPI directStrikeCraftTargetShip = null;
        /** True while the division is executing a player Command Window friendly-ship escort/defend order (`DEFEND`, `*_ESCORT`). */
        public boolean underDirectEscortOrder = false;
        public CombatAssignmentType directEscortOrderType = null;
        public ShipAPI directEscortTargetShip = null;
        public boolean lastCommittedIntentFromPlayerOrder = false;
        public IntentSource lastIntentSource = IntentSource.DOCTRINE;
        public boolean isDesignatedMainEffort = false;

        public boolean isAssaultObjectiveOrder() {
            return underDirectObjectiveOrder && directObjectiveOrderType == CombatAssignmentType.ASSAULT;
        }

        public boolean isEliminateEnemyOrder() {
            return underDirectEnemyOrder && directEnemyOrderType == CombatAssignmentType.INTERCEPT;
        }

        public boolean isUnderAnyPlayerCommandOrder() {
            return (underDirectObjectiveOrder && targetObjective != null)
                    || (underDirectWaypointOrder && activeWaypoint != null)
                    || (underDirectEnemyOrder && directTargetEnemyShip != null)
                    || (underDirectEscortOrder && directEscortTargetShip != null);
        }

        // Battle Group orchestration & intent commitment
        public final OtcOrder otcOrder = new OtcOrder();
        public int appliedOtcOrderVersion = -1;
        public float intentCommitUntil = -100f;
        public final Set<String> fighterPullbackShipIds = new HashSet<>();

        // Spec 01 C2-INV-20: Per-division C2 Spatial Primitive & Operational Geometry state (zero per-frame allocation)
        public int wolfpackCellIndex = -1;
        public boolean wolfpackLureRole = false;
        public boolean isCrushedWingStrike = false;
        public boolean isRefusedWingScreen = false;
        public String activeNegationVetoTag = null;
        public final Vector2f negationVetoTarget = new Vector2f();
        public float fireSectorDeconflictDeg = 0f;

        // Carrier & Wing Voidstrike Doctrine & Staging (Items C, D, E, D2, F, G, H)
        public PermanentDivisionManager.VoidstrikeTargetingBias voidstrikeTargetingBias =
                PermanentDivisionManager.VoidstrikeTargetingBias.CRUISERS_AND_CAPITALS;
        public boolean voidstrikeFocusCarriers = false;
        public PermanentDivisionManager.VoidstrikeTargetObservance voidstrikeObservance =
                PermanentDivisionManager.VoidstrikeTargetObservance.MEDIUM;
        public PermanentDivisionManager.VoidstrikeCoordinationMode voidstrikeCoordination =
                PermanentDivisionManager.VoidstrikeCoordinationMode.COORDINATED;
        public PermanentDivisionManager.VoidstrikeAttackGeometry voidstrikeAttackGeometry =
                PermanentDivisionManager.VoidstrikeAttackGeometry.DIRECT_ASSAULT;
        public PermanentDivisionManager.VoidstrikeSplitMode voidstrikeSplitMode =
                PermanentDivisionManager.VoidstrikeSplitMode.UNIFIED;
        public PermanentDivisionManager.VoidstrikeGunneryMode voidstrikeGunneryMode =
                PermanentDivisionManager.VoidstrikeGunneryMode.PRECISION;
        public PermanentDivisionManager.VoidstrikeAoaCorrection voidstrikeAoaCorrection =
                PermanentDivisionManager.VoidstrikeAoaCorrection.STRONG;
        public PermanentDivisionManager.ShipSkillCoordinationMode shipSkillCoordination =
                PermanentDivisionManager.ShipSkillCoordinationMode.SYNCHRONIZED;
        public PermanentDivisionManager.DivisionRammingMode rammingMode =
                PermanentDivisionManager.DivisionRammingMode.OFF;
        public PermanentDivisionManager.DivisionRammingTargetScope rammingTargetScope =
                PermanentDivisionManager.DivisionRammingTargetScope.SINGLE_SHIP;
        public int maxRammingAttackSlots = 1;

        // Synchronized Ship Skill telemetry & active maneuver state
        public int ramCapableMemberCount = 0;
        public int linearThrustMemberCount = 0;
        public int offensiveAmpMemberCount = 0;
        public int blinkMemberCount = 0;
        public float readySkillMemberRatio = 0f;
        public boolean hasActiveLinearSkillBurn = false;
        public boolean synchronizedSkillManeuverActive = false;
        public int synchronizedSkillStage = 0; // 0 = Inactive, 1 = Marshaling/Aligning, 2 = Executing Synchronized Skill
        public float synchronizedSkillStageStartTime = -999f;
        public float lastSynchronizedSkillEndTime = -999f;
        public String activeSkillManeuverLabel = "";
        public PermanentDivisionManager.SquadronFormation fighterFormation =
                PermanentDivisionManager.SquadronFormation.WEDGE;
        public PermanentDivisionManager.SquadronFormation fighterVoidstrikeFormation =
                PermanentDivisionManager.SquadronFormation.WEDGE;
        public PermanentDivisionManager.SquadronFormation bomberFormation =
                PermanentDivisionManager.SquadronFormation.LINE_ABREAST;
        public PermanentDivisionManager.SquadronFormation bomberVoidstrikeFormation =
                PermanentDivisionManager.SquadronFormation.LINE_ABREAST;
        public int voidstrikeSquadronDepth = 2;
        public int voidstrikeSquadronWidth = 4;

        // Coordinated Voidstrike staging (0 = Orbit Carrier, 1 = Form Up at Marshal Point, 2 = Attack Run)
        public int voidstrikeStage = 2;
        public float voidstrikeStageStartTime = -999f;
        public String voidstrikeLastTargetKey = null;
        public boolean voidstrikeEgressActive = false;
        /**
         * Voidstrike number of this division's current strike sortie (0 = none). A division keeps ONE number for the
         * whole sortie (launch -> culmination/egress), so wing retargets, fog flicker or cluster splits re-attach to it
         * instead of burning fresh numbers. Cleared when egress begins.
         */
        public int activeVoidstrikeSortieNumber = 0;
        public boolean voidstrikeEmergencyRecallActive = false;
        public float lastVoidstrikePackageMass = 0f;
        public float lastVoidstrikeEffectiveSpeed = 180f;
        public float lastVoidstrikeApproachTimeoutSec = 45f;
        public float lastVoidstrikePassTimeoutSec = 24f;
        public final Vector2f voidstrikeMarshalPoint = new Vector2f(0f, 0f);
        public int voidstrikeTerminalAlignedCraftCount = 0;
        public int voidstrikeFireGatedCraftCount = 0;
        public float lastVoidstrikeSpanWidth = 0f;
        public boolean fowSearchReachedEntry = false;
        public float fowSearchEntryTimestamp = -100f;

        // Item E (Trade Space for Time / Tactical Retreat) & Item F (Feigned Retreat & Trap Suspicion)
        public final Vector2f spaceOffsetVector = new Vector2f(0f, 0f);
        public float tradeSpaceStartTime = -100f;
        public float lastTradeSpaceEndTime = -100f;
        public int feignedRetreatStage = 0; // 0 = inactive, 1 = bait withdrawal, 2 = spring alpha-strike trap
        public float feignedRetreatStartTime = -100f;
        public float lastFeignedRetreatEndTime = -100f;
        public float closingSpeedToEnemy = 0f;
        public float enemyFeignedRetreatSuspicion = 0f;

        // T-S-F-C Engagement Zone & Safe Zone Hierarchy + Intra-Division Double-Line Rank Relief
        public final Map<String, ShipRankState> shipRankStateByShipId = new HashMap<>();
        public final Map<String, TacticalZoneType> shipZoneTypeByShipId = new HashMap<>();
        public final Map<String, Integer> assignedReliefSlotByShipId = new HashMap<>();
        /** Last combat timestamp when the once-per-division formation heading / slot / relief pre-pass ran. */
        public float lastSlotPrePassTickTime = -999f;
        /** Last combat timestamp when division-level TSFC EMAs / cantabrianPhase were stepped (for dt-normalized decay). */
        public float lastTsfcEmaEvalTime = -999f;
        /** Throttled per-division ram-target assignment cache (refreshed at ~2-4 Hz instead of 60 Hz). */
        public final Map<String, ShipAPI> cachedRamTargetsByShipId = new HashMap<>();
        public float lastRamTargetsEvalTime = -999f;
        /** True when this division has compressed its frontage and added a rear relief rank (defensive or offensive depth). */
        public boolean inDoubleLineRelief = false;
        public int strikeZoneShipCount = 0;
        public int engagementZoneShipCount = 0;
        public int safeZoneShipCount = 0;
        public float engagementZoneTsf = 0f;
        public float reliefRankDepth = 460f;
        public final Vector2f safeZonePoint = new Vector2f(0f, 0f);
        public TacticalZoneType currentDivisionZone = TacticalZoneType.SAFE_ZONE;
        public DivisionZoneRegime activeZoneRegime = DivisionZoneRegime.ENGAGE_LINE;
        /** Fractional firepower gain unlocked by closing from Engage (`standoffRange`) into Strike (`strikeRange`). */
        public float strikeFirepowerGainRatio = 0f;
        /** Net TSFC Time-for-Firepower score [-1..+1]: >0 when Strike firepower + target vulnerability beats Time escape cost. */
        public float strikeTimeAdvantageScore = 0f;
        /** TSFC band deformation curvature [-1..+1]: + = concave forward-wrapping crescent, 0 = planar line, - = convex dome/wedge. */
        public float zoneCurvature = 0f;
        /** +1 = offensive depth column (spearhead through a narrow gap), -1 = defensive rank relief (venting), 0 = none. */
        public int depthFormationMode = 0;
        /** Cantabrian Circle (offensive / defensive) on CIRCLE / PROTECTIVE_CIRCLE formations. */
        public boolean cantabrianCircleActive = false;
        public boolean cantabrianOffensive = false;
        public float cantabrianPhase = 0f;
        // Inter-division Mutual Cover & Fleet Line-Passing state
        public DivisionState coveringFriendDivision = null;
        public boolean isCoveringFriend = false;
        public boolean underCoverByFriend = false;
        public boolean linePassActive = false;
        public float linePassUntil = -100f;
        public int fleetBattleSequenceStage = 0; // 0 = none, 1 = Trade Space for Time, 2 = Feigned Retreat lure, 3 = Alpha Strike counter
        public int rapidFlipAuditCount = 0;

        public DivisionState(
                String id,
                int side,
                int divisionNumber,
                DivisionArchetype archetype,
                String displayName,
                CommanderProfile commander) {
            this.id = id;
            this.side = side;
            this.divisionNumber = divisionNumber;
            this.archetype = archetype;
            this.displayName = displayName;
            this.commander = commander;
        }

        /**
         * Machine-readable hidden telemetry tag for starsector.log disambiguation (never shown on HUD).
         * Format: <player|ally|enemy>_<hullCode>_div_<N>, e.g. "player_bb_div_1", "ally_dd_div_1", "enemy_ff_div_1".
         */
        /**
         * Live TSFC combat power (F x S x T) of this division — never uses Fleet Points or Deployment Points.
         */
        public float getLiveTsfPower() {
            if (tsfCombatPower > 0.5f) {
                return tsfCombatPower;
            }
            float ableSum = 0f;
            float aliveSum = 0f;
            int ableCnt = 0;
            for (int i = 0, n = members.size(); i < n; i++) {
                ShipAPI s = members.get(i);
                if (s == null || !s.isAlive() || s.isHulk() || s.isExpired()) continue;
                float p = BattlefieldFirepowerEvaluator.computeEffectiveShipCombatPower(s);
                aliveSum += p;
                if (!isShipUnable(s)) {
                    ableSum += p;
                    ableCnt++;
                }
            }
            float resolved = (ableCnt > 0) ? ableSum : (aliveSum * 0.25f);
            if (resolved > 0.5f) {
                tsfCombatPower = resolved;
                return resolved;
            }
            return Math.max(0f, tsfCombatPower);
        }

        public String getTelemetryTag() {
            boolean allied = isAlliedDivision
                    || (side == 0 && flagship != null && flagship.isAlly());
            if (!allied && side == 0 && !members.isEmpty()) {
                ShipAPI m0 = members.get(0);
                if (m0 != null && m0.isAlly()) {
                    allied = true;
                }
            }
            String sidePrefix = (side == 0) ? (allied ? "ally" : "player") : "enemy";
            String hullCode = (archetype != null) ? archetype.getTelemetryHullCode() : "tf";
            return sidePrefix + "_" + hullCode + "_div_" + Math.max(1, divisionNumber);
        }

        public static boolean isShipUnable(ShipAPI s) {
            if (s == null || !s.isAlive() || s.isHulk() || s.isExpired()) return true;
            if (s.isDirectRetreat()) return true;
            if (!s.isRetreating()) return false;
            try {
                com.fs.starfarer.api.combat.CombatEngineAPI engine = com.fs.starfarer.api.Global.getCombatEngine();
                if (engine != null) {
                    int owner = s.getOwner();
                    com.fs.starfarer.api.combat.BattleCreationContext ctx = engine.getContext();
                    if (ctx != null) {
                        com.fs.starfarer.api.fleet.FleetGoal goal = (owner == 0) ? ctx.getPlayerGoal() : ctx.getOtherGoal();
                        if (goal == com.fs.starfarer.api.fleet.FleetGoal.ESCAPE) {
                            return false;
                        }
                    }
                    com.fs.starfarer.api.combat.CombatFleetManagerAPI fm = engine.getFleetManager(owner);
                    if (fm != null && fm.getGoal() == com.fs.starfarer.api.fleet.FleetGoal.ESCAPE) {
                        return false;
                    }
                }
            } catch (Throwable ignored) {
            }
            return true;
        }

        public static boolean isDivisionEscapingInPursuit(
                com.fs.starfarer.api.combat.CombatEngineAPI engine,
                DivisionState div) {
            if (div == null) return false;
            if (div.isUnableDivision || div.retreatingFraction >= 0.35f) return true;
            for (int i = 0, n = div.members.size(); i < n; i++) {
                ShipAPI s = div.members.get(i);
                if (s != null && s.isAlive() && !s.isHulk() && s.isRetreating()) {
                    return true;
                }
            }
            if (engine != null) {
                try {
                    com.fs.starfarer.api.combat.BattleCreationContext ctx = engine.getContext();
                    if (ctx != null) {
                        com.fs.starfarer.api.fleet.FleetGoal goal = (div.side == 0) ? ctx.getPlayerGoal() : ctx.getOtherGoal();
                        if (goal == com.fs.starfarer.api.fleet.FleetGoal.ESCAPE) {
                            return true;
                        }
                    }
                    com.fs.starfarer.api.combat.CombatFleetManagerAPI fm = engine.getFleetManager(div.side);
                    if (fm != null && fm.getGoal() == com.fs.starfarer.api.fleet.FleetGoal.ESCAPE) {
                        return true;
                    }
                } catch (Throwable ignored) {
                }
            }
            return false;
        }

        public int countAliveMembers() {
            int count = 0;
            for (int i = 0, n = members.size(); i < n; i++) {
                ShipAPI s = members.get(i);
                if (s != null && s.isAlive() && !s.isHulk() && !s.isExpired()) {
                    count++;
                }
            }
            return count;
        }

        public List<ShipAPI> getAliveMembers() {
            List<ShipAPI> alive = new ArrayList<>(members.size());
            for (ShipAPI s : members) {
                if (s != null && s.isAlive() && !s.isHulk() && !s.isExpired()) {
                    alive.add(s);
                }
            }
            return alive;
        }

        public List<ShipAPI> getAbleMembers() {
            List<ShipAPI> able = new ArrayList<>(members.size());
            for (ShipAPI s : members) {
                if (!isShipUnable(s)) {
                    able.add(s);
                }
            }
            return able;
        }

        public boolean isCombatEffective() {
            for (int i = 0, n = members.size(); i < n; i++) {
                ShipAPI s = members.get(i);
                if (s != null && s.isAlive() && !s.isHulk() && !s.isExpired()) {
                    return true;
                }
            }
            return false;
        }

        public boolean isAbleCombatEffective() {
            if (isUnableDivision) return false;
            for (int i = 0, n = members.size(); i < n; i++) {
                if (!isShipUnable(members.get(i))) {
                    return true;
                }
            }
            return false;
        }

        /**
         * Returns true only when this division possesses real frontline damage-soaking physics
         * (armor DR + sustainable shield/hull pool) rather than relying on coarse hull-size or DP tags.
         * Excludes carriers, missile boats, phase ships, civilian auxiliaries, and fragile glass battlecruisers.
         */
        public boolean isDurableLineAnvil() {
            if (archetype == null
                    || (archetype.isCarrierArchetype() && !archetype.isBattlecarrierArchetype())
                    || archetype.isMissileArchetype()
                    || archetype.isPhaseArchetype()
                    || archetype.isFrigateArchetype()
                    || archetype.isDestroyerArchetype()
                    || archetype == DivisionArchetype.SERVICE_GROUP) {
                return false;
            }
            int activeShips = Math.max(1, ableMemberCount > 0 ? ableMemberCount : coreMemberCount);
            if (maxAnvilDurability <= 1f) {
                return archetype == DivisionArchetype.BATTLESHIP_DIVISION
                        || archetype == DivisionArchetype.BATTLECARRIER_DIVISION
                        || archetype == DivisionArchetype.CRUISER_DIVISION;
            }
            float avgMaxAnvil = maxAnvilDurability / activeShips;
            if (archetype.isFastStrikeArchetype()) {
                // Fast Battlecruisers / Strike Cruisers qualify as durable anvils ONLY if built like actual armored dreadnoughts
                return maxAnvilDurability >= 165000f && avgMaxAnvil >= 82000f;
            }
            return (maxAnvilDurability >= 68000f && avgMaxAnvil >= 38000f)
                    || (activeShips >= 3 && maxAnvilDurability >= 115000f && avgMaxAnvil >= 34000f);
        }
    }

    /**
     * Runtime state of a side's OTC and all of its divisions.
     */
    public static class BattleGroupState {
        public final int side;
        public boolean isAlliedAi = false;
        public boolean isPassiveOpposingView = false;
        transient OmegaOtc omegaOtc; // battle-local; only allocated for a deployed Omega core
        transient SpecialOtc dwellerOtc;
        transient float lastContactReportTime = -100f;
        transient String lastContactReport;
        public CommanderProfile otc;
        public DivisionNomenclature.NomenclatureCategory nomenclatureCategory =
                DivisionNomenclature.NomenclatureCategory.HUMAN_NAVAL;
        public String factionId = "independent";
        public MissionContextType missionContext = MissionContextType.FLEET_ACTION;
        public BattlePhase currentPhase = BattlePhase.APPROACH;
        public BattlePhase previousPhase = null;

        public final List<DivisionState> divisions = new ArrayList<>();
        public final Map<String, DivisionState> shipIdToDivision = new HashMap<>();
        public final Set<String> checkedUnassignedShipIds = new HashSet<>();
        public boolean battleGroupDoctrineSynced = false;

        public final Vector2f fleetCentroid = new Vector2f();
        public final Vector2f reserveStation = new Vector2f();
        public final Vector2f fleetSafeCorridorCenter = new Vector2f();
        public final Vector2f fleetEngagementZoneCenter = new Vector2f();
        public float totalFriendlyStrength;
        public float totalEnemyStrength;
        public float forceRatio = 1.0f;
        // Enemy North/South-Center Reinforcement Corridor Awareness (populated from enemy CombatFleetManager reserves)
        public int enemyUndeployedReserveCount = 0;
        public float enemyUndeployedReserveTsf = 0f;
        public float enemyReinforcementHazard = 0f; // 0.0 when enemy reserves exhausted, up to 1.0 while heavy waves remain
        public final Vector2f enemySpawnGateCenter = new Vector2f(0f, 0f);
        public float enemySpawnCorridorHalfWidth = 2250f;
        public float enemySpawnCorridorDepth = 3100f;

        // Explicit Fleet-Wide Engagement / Violent Contact Telemetry (mass-weighted across all divisions)
        public float engagedTsfMass = 0f;
        public float engagedMassFraction = 0f;
        public float otcEngagedMassFraction = 0f;      // OTC-commanded combat mass ratio currently engaged (0..1)
        public float fleetEngagementLevel = 0f;
        public float smoothedEngagementLevel = 0f;
        public int engagedDivisionCount = 0;
        public boolean mainEffortEngaged = false;
        public float fleetLiveFirepower = 0f;
        public float fleetInRangeFirepower = 0f;
        public float fleetFirepowerUptime = 0f;
        // SDD Runtime Spec-Compliance Audit Counters (emitted in BATTLE SUMMARY)
        public int specOtcOrderVetoes = 0;
        // Spec 01 C2-INV-35: frontage telemetry (BATTLE SUMMARY frontage=[L:D, ext, sat])
        public int frontageExtensions = 0;
        public int frontageSaturations = 0;
        public float frontageLdSum = 0f;
        // Spec 01 C2-INV-36: marginal-exchange telemetry (BATTLE SUMMARY exchange=[...])
        public int exchangePickSamples = 0;
        public int exchangeBadPickSamples = 0;
        public int strikeRunsLaunched = 0;
        public int strikeRunsByExchange = 0;
        public int bearingHolds = 0;
        public int frontageLdSamples = 0;
        public float frontageLastSampleTime = -100f;

        // Item D: Awareness of Friendly Independent Ships (disposition, centroid, velocity, FP, and org ratio)
        public final List<ShipAPI> friendlyIndependentShips = new ArrayList<>();
        public final Vector2f independentCentroid = new Vector2f(0f, 0f);
        public final Vector2f independentVelocity = new Vector2f(0f, 0f);
        public final Vector2f independentProjectedCentroid = new Vector2f(0f, 0f);
        public float friendlyIndependentTsf = 0f;
        public float friendlyIndependentLiveFirepower = 0f;
        public float friendlyIndependentEhp = 0f;
        public float organizationRatio = 1.0f;
        /** Simple fleet-wide general signal issued by the OTC to all friendly independent ships. */
        public FleetIndependentCommand activeIndependentCommand = FleetIndependentCommand.NONE;
        public final Vector2f fleetIndependentCommandPoint = new Vector2f(0f, 0f);
        public final Vector2f fleetIndependentCarrierPoint = new Vector2f(0f, 0f);
        public float lastIndependentCommandUpdateTime = -100f;

        // Item E & F: Fleet-Wide Trade Space for Time & Feigned Retreat state
        public final Vector2f fleetSpaceOffsetVector = new Vector2f(0f, 0f);
        public boolean fleetTradeSpaceActive = false;
        public float fleetTradeSpaceUntil = -100f;
        public boolean fleetFeignedRetreatActive = false;
        public int fleetFeignedRetreatStage = 0; // 0 = inactive, 1 = lure, 2 = spring alpha strike
        public float fleetFeignedRetreatStartTime = -100f;
        public float lastFleetFeignedRetreatEndTime = -100f;
        public DivisionState feignedRetreatBaitDivision = null;
        public DivisionState feignedRetreatTargetEnemy = null;
        // Fleet-Wide Engage -> Trade Space -> Feigned Retreat -> Alpha Strike battle-sequence state
        public int fleetBattleSequenceStage = 0;
        public float fleetBattleSequenceStartTime = -100f;
        public float lastFleetBattleSequenceEndTime = -100f;
        public final Map<String, DivisionState> linePassCovererByDivisionId = new HashMap<>();

        public DivisionState mainEffortDivision;
        public DivisionState reserveDivision;
        public DivisionState primaryThreatEnemyDivision;
        /** Player Warroom `IGNORE` and `AVOID` constraints & `INTERCEPT`/`ENGAGE` OTC priority focus (C2-INV-08). */
        public final Set<ShipAPI> playerIgnoredEnemyShips =
                java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        public final List<AssignmentTargetAPI> playerAvoidedTargets = new ArrayList<>();
        public ShipAPI playerPriorityEliminateShip = null;
        public DivisionState playerPriorityEnemyDivision = null;
        /** OTC Fleet-Wide Priority Focus Ship (concentrated fire distribution target across in-range divisions & wings). */
        public ShipAPI fleetPriorityFocusShip = null;
        public float fleetPriorityFocusSince = -100f;
        public float otcCommandedStrength = 0f;
        public float otcTheaterFriendlyStrength = 0f;
        public float otcTheaterForceRatio = 1.0f;
        public int otcCommandedDivisionCount = 0;
        public final Vector2f otcTaskGroupCentroid = new Vector2f(0f, 0f);
        public boolean useConvergence = false;
        public Boolean forceConvergenceOverride = null;
        public ShipAPI activeFleetFlagship = null;

        // Player OTC reassignment / command disruption
        /** Ship id explicitly selected as the player's OTC vessel (survives across battles until flagship dies). */
        public String preferredOtcShipId = null;
        /** True when the currently active OTC was explicitly chosen by the player. */
        public boolean otcManuallyAssigned = false;
        /** Combat time until which this side's OTC command is disabled (flagship destruction). */
        public float otcDisabledUntilTime = -100f;
        /** True while the player's OTC disabled countdown is actively running. */
        public boolean otcDisabledWarningActive = false;
        /** Last player OTC reassignment time (prevents multi-click charge stacking). */
        public float lastOtcReassignmentTime = -100f;
        /** True once an Alpha Core assumes OTC during battle (deliberate swap, Convergence takeover, or deployed start). */
        public boolean alphaCoreOtcLockedInBattle = false;
        /** The last deployed Convergence OTC withdrew; allow a new pick without cancelling prior disruption. */
        public boolean playerOtcReleasedByRetreat = false;
        /** True when the player's OTC ship is destroyed and the game pauses to show the OTC selection screen. */
        public boolean emergencyOtcSelectionPending = false;
        /** Successor flagship chosen by the OTC/Flagship loss succession hierarchy. */
        public ShipAPI designatedSuccessorFlagship = null;
        /** Number of OTC/Flagship successions that have occurred on this side during battle. */
        public int successionCount = 0;
        /** True when the player side's designated OTC ship is not deployed in battle (-75% max CP, -50% CP regen). */
        public boolean otcNotDeployedPenaltyActive = false;

        public float lastOtcEvaluationTime = -100f;
        public float lastOtcSignalLogTime = -100f;
        public String lastOtcSignalSignature = "";
        public float lastOtcHudLogTime = -100f;
        public BattlePhase lastOtcHudPhase = null;

        // Battle Group orchestration (configured in Fleet Doctrine for the player; defaults for AI battlegroups)
        public PermanentDivisionManager.OtcAuthority authority =
                PermanentDivisionManager.OtcAuthority.COMMAND_BY_DIRECTION;
        public PermanentDivisionManager.FleetWideFormation fleetWideFormation =
                PermanentDivisionManager.FleetWideFormation.DOCTRINAL_AUTO;
        public PermanentDivisionManager.FleetWideFormation activeFleetWideFormation =
                PermanentDivisionManager.FleetWideFormation.DOCTRINAL_AUTO;
        public PermanentDivisionManager.MultiDivisionSetpiece multiDivisionSetpieceDoctrine =
                PermanentDivisionManager.MultiDivisionSetpiece.AUTO_DOCTRINAL;
        public PermanentDivisionManager.MultiDivisionSetpiece activeMultiDivisionSetpiece =
                PermanentDivisionManager.MultiDivisionSetpiece.NONE;
        public PermanentDivisionManager.OperationalAnchor operationalAnchor =
                PermanentDivisionManager.OperationalAnchor.BATTLE_LINE;
        public PermanentDivisionManager.ObjectiveCapturePolicy objectiveCapturePolicy =
                PermanentDivisionManager.ObjectiveCapturePolicy.LIGHT_FORCES_ONLY;
        public PermanentDivisionManager.DecisiveArm decisiveArm =
                PermanentDivisionManager.DecisiveArm.SURFACE_GUNFIRE;
        public PermanentDivisionManager.EngagementDiscipline engagementDiscipline =
                PermanentDivisionManager.EngagementDiscipline.LINE_COHESION;
        public boolean deployInFleetFormation = true;
        public boolean orchestratedAdvance = true;
        public boolean orchestratedAdvanceContactMade = false;
        public boolean initialDeploymentDone = false;
        public boolean grandFormationConsentLocked = false;
        public int consentedDivisionCount = 0;
        public final Vector2f enemyCenterOfGravity = new Vector2f();
        public boolean hasEnemyCenterOfGravity = false;
        // 2D Oriented Fleet Echelon Frame (VAN / CENTER / REAR spatial bands orthogonal to OTC threat axis)
        public final Vector2f echelonAnchor = new Vector2f(0f, 0f);
        public float echelonAxisX = 0f;
        public float echelonAxisY = 1f;
        public boolean echelonFrameInitialized = false;
        public float echelonLastUpdateTime = -100f;
        public float echelonRearBackS = -1800f;
        public float echelonCenterRearS = -520f;
        public float echelonCenterFrontS = 520f;
        public float echelonVanFrontS = 1650f;
        public float echelonHalfWidth = 1800f;
        public int echelonLaneSignature = 0;
        // Spec 01 C2-INV-21: Battle-line anchor front-side clamp (keeps the anchor on our side of the enemy main body
        // when the line wraps around it) and the slew-limited post-contact Battle Zone frame axis.
        public final Vector2f echelonEnemyCog = new Vector2f();
        public float echelonEnemyCogTime = -999f;
        public float echelonFrontGap = 0f;
        public float echelonFrontClampOffset = 0f;
        public float echelonFrontClampTime = -999f;
        public float battleZoneAxisX = 0f;
        public float battleZoneAxisY = 1f;
        public boolean battleZoneAxisInitialized = false;
        public float battleZoneAxisLastTime = -999f;
        // Spec 01 C2-INV-18..22: Pre-allocated 3-Way TSFC Field-Intersection Sectors + 1..K Two-Horizon Contested Engagement Zones
        public final OtcBattleZone[] battleZones = new OtcBattleZone[OtcBattleZoneType.values().length];
        public final OtcTsfcBattleZoneField battleZoneField = new OtcTsfcBattleZoneField();
        public final OtcEngagementZone[] engagementZones = new OtcEngagementZone[OtcEngagementZone.MAX_ZONES];
        public int activeEngagementZoneCount = 0;

        /** Only this OTC's visible contacts belong to its port-to-starboard zone numbering. */
        public OtcEngagementZone engagementForContact(DivisionState contact) {
            if (contact == null) return null;
            for (int i = 0; i < activeEngagementZoneCount; i++) {
                OtcEngagementZone zone = engagementZones[i];
                if (!zone.active) continue;
                for (int k = 0; k < zone.contactCount; k++) {
                    if (zone.contacts[k] == contact) return zone;
                }
            }
            return null;
        }

        public int nextEngagementZonePersistentId = 1;
        public BattleGroupState coBelligerentAlliedGroup = null;
        public boolean mainBodyContactDeveloped = false;
        public float unspottedEnemyReserveDemandTsf = 0f;
        public float fleetGuideCruiseSpeed = 0f;
        // Spec 01 C2-INV-29: Locked initial advance lateral origin so lateral bumps never ratchet the Fleet Guide sideways
        public boolean fleetAdvanceOriginInitialized = false;
        public float fleetAdvanceOriginX = 0f;

        // Spec 01 C2-INV-20: Active C2 Spatial Primitive & Operational Geometry state (symmetric across all OTCs)
        public OtcSpatialPrimitive activeSpatialPrimitive = OtcSpatialPrimitive.OPERATIONAL_ZONES;
        public OtcOperationalGeometry activeOperationalGeometry = OtcOperationalGeometry.DRESSED_BATTLELINE;
        public int crushedWingSide = 0;
        public int wolfpackCellCount = 0;
        public final Vector2f[] wolfpackCellCentroids = new Vector2f[]{
                new Vector2f(), new Vector2f(), new Vector2f()
        };
        public final Vector2f[] wolfpackCellTargetPoints = new Vector2f[]{
                new Vector2f(), new Vector2f(), new Vector2f()
        };
        public final boolean[] wolfpackCellLure = new boolean[3];
        public final float[] wolfpackCellTsfSupply = new float[3];
        public final float[] wolfpackCellEnemyDemand = new float[3];
        public final float[] wolfpackCellAvgFlux = new float[3];
        public final int[] wolfpackCellDivCount = new int[3];
        public boolean carrierGuideOrbitActive = false;
        public final Vector2f carrierGuideOrbitTarget = new Vector2f();
        public final Vector2f carrierBreakwaterCenter = new Vector2f();
        public float carrierBreakwaterRadius = 0f;
        public float carrierBreakwaterHeadingDeg = 90f;
        public final Set<String> formationSpawnHijackedShipIds = new HashSet<>();
        /** Dedicated OTC flagship loss / retreat tracking (kept separate from formationSpawnHijackedShipIds). */
        public boolean overallCommanderLost = false;
        public final Set<String> recordedOtcLossShipIds = new HashSet<>();
        public final Set<String> recordedRetreatingShipIds = new HashSet<>();
        public final Set<PermanentDivisionManager.OtcPlay> plays =
                EnumSet.of(
                        PermanentDivisionManager.OtcPlay.LINE_AND_FIRE_DISTRIBUTION,
                        PermanentDivisionManager.OtcPlay.DOUBLING,
                        PermanentDivisionManager.OtcPlay.TIME_ON_TARGET_STRIKES,
                        PermanentDivisionManager.OtcPlay.RESERVE_AND_GENERAL_CHASE);
        public float phaseEnteredTime = 0f;
        public DivisionState crisisDivision;
        public DivisionState reinforcingDivision;
        public float lastReinforceSwitchTime = -999f;
        public boolean reserveCommitted = false;
        public StrikePlan strikePlan;
        public float lastStrikePlanEndTime = -100f;
        public final Map<String, Float> orderLogTimes = new HashMap<>();

        // Transient battle-only doctrine inheritance & overrides (never written back to Campaign FleetDoctrineConfig)
        public boolean campaignDoctrineInherited = false;
        public final Map<String, PermanentDivisionManager.DivisionFormation> battleDivisionFormationOverrides =
                new HashMap<>();
        public boolean battleDivisionFormationsHarmonized = false;
        public transient EncounterOrders deploymentOrders = new EncounterOrders();
        public boolean hasCustomFightingStyleSnapshot = false;
        public PermanentDivisionManager.OperationalAnchor customAnchorSnapshot = null;
        public PermanentDivisionManager.ObjectiveCapturePolicy customObjectivePolicySnapshot = null;
        public PermanentDivisionManager.DecisiveArm customDecisiveArmSnapshot = null;
        public PermanentDivisionManager.EngagementDiscipline customDisciplineSnapshot = null;

        public boolean isPlayEnabled(PermanentDivisionManager.OtcPlay play) {
            return plays.contains(play);
        }

        public void inheritFromFleetDoctrine(PermanentDivisionManager.FleetDoctrineConfig doc) {
            if (doc == null) return;
            this.authority = doc.getOtcAuthority();
            this.fleetWideFormation = doc.getFleetWideFormation();
            this.activeFleetWideFormation = doc.getFleetWideFormation();
            this.multiDivisionSetpieceDoctrine = doc.getMultiDivisionSetpiece();
            this.operationalAnchor = doc.getOperationalAnchor();
            this.objectiveCapturePolicy = doc.getObjectiveCapturePolicy();
            this.decisiveArm = doc.getDecisiveArm();
            this.engagementDiscipline = doc.getEngagementDiscipline();
            this.deployInFleetFormation = doc.isDeployInFleetFormation();
            this.orchestratedAdvance = doc.isOrchestratedAdvance();
            this.plays.clear();
            this.plays.addAll(doc.getEnabledPlays());
            this.battleDivisionFormationOverrides.clear();
            this.battleDivisionFormationsHarmonized = false;
            this.campaignDoctrineInherited = true;
            if (resolveMatchingOperationalTemplate() == null) {
                recordCustomFightingStyleIfNonPreset();
            } else {
                this.hasCustomFightingStyleSnapshot = false;
            }
        }

        public void ensureCampaignDoctrineInherited() {
            if (!campaignDoctrineInherited && side == 0 && !isAlliedAi && !isPassiveOpposingView) {
                inheritFromFleetDoctrine(PermanentDivisionManager.getFleetDoctrine());
            }
        }

        public PermanentDivisionManager.OperationalTemplate resolveMatchingOperationalTemplate() {
            for (PermanentDivisionManager.OperationalTemplate t : PermanentDivisionManager.OperationalTemplate.values()) {
                if (t.defaultAnchor == operationalAnchor
                        && t.defaultObjectivePolicy == objectiveCapturePolicy
                        && t.defaultDecisiveArm == decisiveArm
                        && t.defaultDiscipline == engagementDiscipline) {
                    return t;
                }
            }
            return null;
        }

        public PermanentDivisionManager.OperationalTemplate resolveIconOperationalTemplate() {
            PermanentDivisionManager.OperationalTemplate exact = resolveMatchingOperationalTemplate();
            if (exact != null) return exact;
            if (decisiveArm == PermanentDivisionManager.DecisiveArm.CARRIER_STRIKE
                    || operationalAnchor == PermanentDivisionManager.OperationalAnchor.CARRIER_SCREEN) {
                return PermanentDivisionManager.OperationalTemplate.CARRIER_CENTRIC;
            }
            if (decisiveArm == PermanentDivisionManager.DecisiveArm.TORPEDO_STRIKES
                    || operationalAnchor == PermanentDivisionManager.OperationalAnchor.OPEN_FLOTILLA) {
                return PermanentDivisionManager.OperationalTemplate.LIGHT_FORCES_TORPEDO;
            }
            return PermanentDivisionManager.OperationalTemplate.LINEAR_WARFARE;
        }

        public void applyOperationalTemplateForBattle(PermanentDivisionManager.OperationalTemplate tpl) {
            if (tpl == null) return;
            this.operationalAnchor = tpl.defaultAnchor;
            this.objectiveCapturePolicy = tpl.defaultObjectivePolicy;
            this.decisiveArm = tpl.defaultDecisiveArm;
            this.engagementDiscipline = tpl.defaultDiscipline;
        }

        public void recordCustomFightingStyleIfNonPreset() {
            if (resolveMatchingOperationalTemplate() == null) {
                this.hasCustomFightingStyleSnapshot = true;
                this.customAnchorSnapshot = this.operationalAnchor;
                this.customObjectivePolicySnapshot = this.objectiveCapturePolicy;
                this.customDecisiveArmSnapshot = this.decisiveArm;
                this.customDisciplineSnapshot = this.engagementDiscipline;
            }
        }

        public void restoreCustomFightingStyleSnapshot() {
            if (!hasCustomFightingStyleSnapshot) return;
            if (customAnchorSnapshot != null) this.operationalAnchor = customAnchorSnapshot;
            if (customObjectivePolicySnapshot != null) this.objectiveCapturePolicy = customObjectivePolicySnapshot;
            if (customDecisiveArmSnapshot != null) this.decisiveArm = customDecisiveArmSnapshot;
            if (customDisciplineSnapshot != null) this.engagementDiscipline = customDisciplineSnapshot;
        }

        public BattleGroupState(int side, CommanderProfile otc) {
            this.side = side;
            this.otc = otc;
            OtcBattleZoneType[] zTypes = OtcBattleZoneType.values();
            for (int i = 0; i < zTypes.length; i++) {
                this.battleZones[i] = new OtcBattleZone(zTypes[i]);
            }
            for (int i = 0; i < OtcEngagementZone.MAX_ZONES; i++) {
                this.engagementZones[i] = new OtcEngagementZone();
            }
        }
    }
}
