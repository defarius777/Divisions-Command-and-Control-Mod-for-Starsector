package divisionai;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.campaign.CampaignFleetAPI;
import com.fs.starfarer.api.campaign.FactionAPI;
import com.fs.starfarer.api.campaign.rules.MemoryAPI;
import com.fs.starfarer.api.characters.PersonAPI;
import com.fs.starfarer.api.combat.ShipAPI.HullSize;
import com.fs.starfarer.api.combat.ShipHullSpecAPI;
import com.fs.starfarer.api.combat.ShipHullSpecAPI.ShipTypeHints;
import com.fs.starfarer.api.fleet.FleetMemberAPI;
import com.fs.starfarer.api.impl.campaign.ids.FleetTypes;
import com.fs.starfarer.api.impl.campaign.ids.MemFlags;
import com.fs.starfarer.api.impl.campaign.ids.Personalities;
import divisionai.DivisionModel.DivisionArchetype;
import divisionai.DivisionNomenclature.NomenclatureCategory;
import divisionai.DivisionNomenclature.NumberingStyle;
import divisionai.DivisionNomenclature.PlayerNamingPreset;
import org.apache.log4j.Logger;

import java.io.File;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Open, submodder-accessible Faction & Fleet-Role Library for Divisions: Command and Control.
 *
 * Attributes to each faction:
 *  1. Organization Rating (NONE 0%, LOW 25%, AVERAGE 50%, HIGH 80%, VERY_HIGH 90%, PERFECT 100%)
 *     controlling what fraction of ships in an NPC fleet are organized into divisions vs left as
 *     independent ships. Factions not present in the library default to HIGH (80%) as a fallback.
 *  2. Fleet-Role Adaptation (WAR_FLEET, PATROL_PICKET, MERCHANT_CONVOY, SMUGGLER_RAIDER,
 *     SCAVENGER_EXPEDITION) so non-war fleets adapt both their Organization Rating and their
 *     division nomenclature (e.g., a merchant fleet calls its freighter divisions "Merchant Convoy" /
 *     "Chartered Convoy" / "Commercial Caravan" / "Trade Flotilla" rather than "Service Group",
 *     and calls its warship divisions "Convoy Escort" / "Caravan Guard").
 *  3. Faction Nomenclature (category, naming style, numbering style, commander-possessive chance,
 *     cultural unit nouns, and per-role archetype prefixes).
 *
 * Submodders can extend or override any faction or default entry in two ways:
 *  - Declaratively via {@code data/config/division_faction_library.json} (automatically merged
 *    across all enabled mods via {@code Global.getSettings().getMergedJSONForMod(...)}), or
 *  - Programmatically via {@link #registerFaction(String, FactionAttributes)} /
 *    {@link #getOrCreateFaction(String)}.
 */
public final class FactionLibrary {

    private static final Logger LOG = Global.getLogger(FactionLibrary.class);

    public static final String MOD_ID = "division_ai";
    public static final String CONFIG_PATH = "data/config/division_faction_library.json";

    /**
     * Faction / Fleet Organization Rating: controls the percentage of eligible ships in an NPC fleet
     * that are organized into divisions (the remainder operate as independent ships).
     * Factions not in the library default to {@link #HIGH} (80%).
     */
    public enum OrganizationRating {
        NONE("none", "None (0%)", 0.00f),
        LOW("low", "Low (25%)", 0.25f),
        AVERAGE("average", "Average (50%)", 0.50f),
        HIGH("high", "High (80%)", 0.80f),
        VERY_HIGH("very_high", "Very High (90%)", 0.90f),
        PERFECT("perfect", "Perfect (100%)", 1.00f);

        public final String id;
        public final String displayName;
        public final float fraction;

        OrganizationRating(String id, String displayName, float fraction) {
            this.id = id;
            this.displayName = displayName;
            this.fraction = fraction;
        }

        public OrganizationRating stepDown(int steps) {
            OrganizationRating[] vals = values();
            int idx = Math.max(0, Math.min(vals.length - 1, this.ordinal() - steps));
            return vals[idx];
        }

        public OrganizationRating stepUp(int steps) {
            OrganizationRating[] vals = values();
            int idx = Math.max(0, Math.min(vals.length - 1, this.ordinal() + steps));
            return vals[idx];
        }

        public static OrganizationRating fromId(String raw, OrganizationRating fallback) {
            if (raw == null || raw.trim().isEmpty()) {
                return fallback;
            }
            String norm = raw.trim().toLowerCase(Locale.ROOT)
                    .replace('-', '_')
                    .replace(' ', '_');
            for (OrganizationRating r : values()) {
                if (r.name().equalsIgnoreCase(norm) || r.id.equalsIgnoreCase(norm)) {
                    return r;
                }
            }
            if ("0".equals(norm) || "0%".equals(norm)) return NONE;
            if ("25".equals(norm) || "25%".equals(norm)) return LOW;
            if ("50".equals(norm) || "50%".equals(norm)) return AVERAGE;
            if ("80".equals(norm) || "80%".equals(norm)) return HIGH;
            if ("90".equals(norm) || "90%".equals(norm) || "veryhigh".equals(norm)) return VERY_HIGH;
            if ("100".equals(norm) || "100%".equals(norm)) return PERFECT;
            return fallback;
        }
    }

    /**
     * Functional role of a campaign fleet in the sector.
     * Non-war fleets adapt both their Organization Rating and their division nomenclature.
     */
    public enum FleetRoleCategory {
        WAR_FLEET("war_fleet", "War Fleet"),
        PATROL_PICKET("patrol_picket", "Patrol / Picket"),
        MERCHANT_CONVOY("merchant_convoy", "Merchant / Trade Convoy"),
        SMUGGLER_RAIDER("smuggler_raider", "Smuggler / Raider"),
        SCAVENGER_EXPEDITION("scavenger_expedition", "Scavenger / Expedition");

        public final String id;
        public final String displayName;

        FleetRoleCategory(String id, String displayName) {
            this.id = id;
            this.displayName = displayName;
        }

        public boolean isNonWarFleet() {
            return this == MERCHANT_CONVOY || this == SMUGGLER_RAIDER || this == SCAVENGER_EXPEDITION;
        }

        public static FleetRoleCategory fromId(String raw, FleetRoleCategory fallback) {
            if (raw == null || raw.trim().isEmpty()) return fallback;
            String norm = raw.trim().toLowerCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
            for (FleetRoleCategory c : values()) {
                if (c.name().equalsIgnoreCase(norm) || c.id.equalsIgnoreCase(norm)) {
                    return c;
                }
            }
            if ("merchant".equals(norm) || "trade".equals(norm) || "convoy".equals(norm)) return MERCHANT_CONVOY;
            if ("smuggler".equals(norm) || "raider".equals(norm) || "privateer".equals(norm)) return SMUGGLER_RAIDER;
            if ("scavenger".equals(norm) || "salvage".equals(norm) || "mining".equals(norm) || "expedition".equals(norm)) {
                return SCAVENGER_EXPEDITION;
            }
            if ("patrol".equals(norm) || "picket".equals(norm)) return PATROL_PICKET;
            if ("war".equals(norm) || "military".equals(norm) || "armada".equals(norm)) return WAR_FLEET;
            return fallback;
        }
    }

    /**
     * Cultural naming pattern used for a faction's divisions.
     */
    public enum FactionNamingStyle {
        STANDARD_PREFIX,
        CULTURAL_PIRATE_INDIE,
        CULTURAL_PERSEAN,
        POST_AI_WAR_UNKNOWN,
        THREAT_CORRUPTED,
        ABYSSAL_ERROR;

        public static FactionNamingStyle fromId(String raw, FactionNamingStyle fallback) {
            if (raw == null || raw.trim().isEmpty()) return fallback;
            String norm = raw.trim().toUpperCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
            for (FactionNamingStyle s : values()) {
                if (s.name().equalsIgnoreCase(norm)) return s;
            }
            return fallback;
        }
    }

    /**
     * Complete set of attributes ascribed to a faction in the library.
     * Submodders can inspect or mutate fields directly or register custom instances.
     */
    public static final class FactionAttributes {
        public String factionId;
        public final List<String> aliases = new ArrayList<>();
        public NomenclatureCategory nomenclatureCategory = NomenclatureCategory.HUMAN_NAVAL;
        public FactionNamingStyle namingStyle = FactionNamingStyle.STANDARD_PREFIX;
        public PlayerNamingPreset basePreset = PlayerNamingPreset.NAVAL_STANDARD;
        /** Extensible preset ID from {@code division_faction_library.json} ({@code namingPresets}); may reference a custom submod preset. */
        public String basePresetId = PlayerNamingPreset.NAVAL_STANDARD.name();
        public NumberingStyle defaultNumbering = NumberingStyle.ARABIC;
        public NumberingStyle serviceNumbering = null;
        public NumberingStyle battleshipNumbering = NumberingStyle.ROMAN;
        public boolean battleshipDotRoman = true;
        public int commanderPossessiveChance = 0;
        /** Faction-specific strike-craft wave designation (e.g. "Space Strike", "Strike Package", "Raider Strike", "Voidstrike"). */
        public String voidstrikeTerm = null;
        /** Faction-specific OTC title (e.g. "Hegemony Command", "League Navarchy", "Diktat Command"). */
        public String otcTitle = null;
        /** Optional named-commander OTC title pattern supporting {@code {commander}} (e.g. {@code "Warlord {commander}"} or {@code "{commander}"}). */
        public String commanderOtcTitlePattern = null;
        /** Whether {@link #otcTitle} / {@link #commanderOtcTitlePattern} also apply to alias faction IDs listed under {@link #aliases}. */
        public boolean otcTitleApplyToAliases = true;
        /** Optional Convergence origin ID from {@code convergenceOrigins} (e.g. {@code "DUSTKEEPER_WARMIND"}). */
        public String convergenceOrigin = null;
        /** Optional direct Convergence OTC header prefix (e.g. {@code "CUSTOM NEXUS/"}). */
        public String convergencePrefix = null;
        /** Optional direct Convergence OTC header jitter word (e.g. {@code "OVERMIND"}). */
        public String convergenceJitterWord = null;

        public OrganizationRating warOrganizationRating = OrganizationRating.HIGH;
        public final Map<FleetRoleCategory, OrganizationRating> roleOrganizationOverrides =
                new EnumMap<>(FleetRoleCategory.class);

        // Doctrinal division-organization flags (configurable via division_faction_library.json or submod API):
        //  - separatesBattlecarriers: false by default across Domain, Hegemony, Cruiser-School, Corporate, and Frontier
        //    factions (capital/cruiser/destroyer battlecarriers stand in standard gun-line divisions of their hull class);
        //    set true only for modded Aviation-Cruiser / Battlecarrier-centric navies (UAF, Mayasura, Diable, Arma Armatura).
        //  - separatesBattlecruisers: controls whether fast capitals / Battlecruisers form dedicated Battlecruiser Divisions.
        //  - separatesStrikeScreen: controls whether fast attack Destroyers & Frigates split into Strike Destroyer / Strike Frigate Divisions.
        //  - separatesPhaseSpecialists: controls whether heavy Phase Cruisers & Missile Phase ships form specialist divisions.
        public boolean separatesBattlecarriers = false;
        public boolean separatesBattlecruisers = true;
        public boolean separatesStrikeScreen = true;
        public boolean separatesPhaseSpecialists = true;
        public final Map<String, Boolean> autoSchemeOverrides = new LinkedHashMap<>();

        public final List<String> warUnitNouns = new ArrayList<>();
        public final List<String> merchantConvoyNouns = new ArrayList<>();
        public final List<String> merchantEscortNouns = new ArrayList<>();
        public final List<String> smugglerConvoyNouns = new ArrayList<>();
        public final List<String> smugglerEscortNouns = new ArrayList<>();
        public final List<String> scavengerConvoyNouns = new ArrayList<>();
        public final List<String> scavengerEscortNouns = new ArrayList<>();

        public final Map<DivisionArchetype, String> warFleetPrefixes =
                new EnumMap<>(DivisionArchetype.class);
        public final Map<DivisionArchetype, String> merchantFleetPrefixes =
                new EnumMap<>(DivisionArchetype.class);
        public final Map<DivisionArchetype, String> smugglerFleetPrefixes =
                new EnumMap<>(DivisionArchetype.class);
        public final Map<DivisionArchetype, String> scavengerFleetPrefixes =
                new EnumMap<>(DivisionArchetype.class);

        public FactionAttributes(String factionId) {
            this.factionId = factionId != null ? factionId.trim().toLowerCase(Locale.ROOT) : "default";
        }

        public OrganizationRating getOrganizationRatingForRole(FleetRoleCategory role, boolean isStoryOrArmada) {
            FleetRoleCategory effRole = role != null ? role : FleetRoleCategory.WAR_FLEET;
            OrganizationRating explicit = roleOrganizationOverrides.get(effRole);
            OrganizationRating base = (explicit != null) ? explicit : computeDefaultRoleRating(warOrganizationRating, effRole);
            if (isStoryOrArmada && effRole == FleetRoleCategory.WAR_FLEET && base != OrganizationRating.NONE) {
                // Major named armadas / story fleets are at least one step better organized than ordinary fleets
                return base.stepUp(1);
            }
            return base;
        }

        private static OrganizationRating computeDefaultRoleRating(OrganizationRating warRating, FleetRoleCategory role) {
            OrganizationRating base = warRating != null ? warRating : DEFAULT_FALLBACK_RATING;
            if (base == OrganizationRating.NONE || base == OrganizationRating.PERFECT) {
                return base;
            }
            switch (role) {
                case PATROL_PICKET:
                    return base;
                case MERCHANT_CONVOY:
                    return base == OrganizationRating.LOW ? OrganizationRating.LOW : base.stepDown(1);
                case SCAVENGER_EXPEDITION:
                    return base == OrganizationRating.LOW ? OrganizationRating.LOW : base.stepDown(1);
                case SMUGGLER_RAIDER:
                    return base == OrganizationRating.LOW ? OrganizationRating.LOW : base.stepDown(2).stepUp(base == OrganizationRating.AVERAGE ? 1 : 0);
                case WAR_FLEET:
                default:
                    return base;
            }
        }

        public String resolvePrefixFor(DivisionArchetype archetype, FleetRoleCategory role) {
            DivisionArchetype arch = archetype != null ? archetype : DivisionArchetype.FORCE_DIVISION;
            FleetRoleCategory effRole = role != null ? role : FleetRoleCategory.WAR_FLEET;

            if (effRole == FleetRoleCategory.MERCHANT_CONVOY) {
                String p = merchantFleetPrefixes.get(arch);
                if (p != null && !p.isEmpty()) return p;
                String defMerch = DEFAULT_MERCHANT_PREFIXES.get(arch);
                if (defMerch != null && !defMerch.isEmpty()) return defMerch;
            } else if (effRole == FleetRoleCategory.SMUGGLER_RAIDER) {
                String p = smugglerFleetPrefixes.get(arch);
                if (p != null && !p.isEmpty()) return p;
                String defSmug = DEFAULT_SMUGGLER_PREFIXES.get(arch);
                if (defSmug != null && !defSmug.isEmpty()) return defSmug;
            } else if (effRole == FleetRoleCategory.SCAVENGER_EXPEDITION) {
                String p = scavengerFleetPrefixes.get(arch);
                if (p != null && !p.isEmpty()) return p;
                String defScav = DEFAULT_SCAVENGER_PREFIXES.get(arch);
                if (defScav != null && !defScav.isEmpty()) return defScav;
            }

            String war = warFleetPrefixes.get(arch);
            if (war != null && !war.isEmpty()) {
                return war;
            }
            String pid = (basePresetId != null && !basePresetId.trim().isEmpty())
                    ? basePresetId
                    : (basePreset != null ? basePreset.name() : PlayerNamingPreset.NAVAL_STANDARD.name());
            return DivisionNomenclature.getDefaultPrefixForPresetId(pid, arch);
        }

        public String resolveVoidstrikeTerm() {
            if (nomenclatureCategory == NomenclatureCategory.ABYSSAL_ERROR) {
                return DivisionNomenclature.getAbyssalVoidstrikeTerm();
            }
            if (voidstrikeTerm != null && !voidstrikeTerm.trim().isEmpty()) {
                return voidstrikeTerm.trim();
            }
            if (nomenclatureCategory == NomenclatureCategory.THREAT_SWARM) {
                return DivisionNomenclature.getThreatVoidstrikeTerm();
            }
            if (nomenclatureCategory == NomenclatureCategory.DERELICT_EXPLORARIUM) {
                return DivisionNomenclature.getDerelictVoidstrikeTerm();
            }
            if (nomenclatureCategory == NomenclatureCategory.POST_AI_WAR) {
                return DivisionNomenclature.getPostAiWarVoidstrikeTerm();
            }
            DivisionNomenclature.NamingPresetDef presetDef = DivisionNomenclature.getNamingPresetDefExact(basePresetId);
            if (presetDef != null
                    && !PlayerNamingPreset.NAVAL_STANDARD.name().equalsIgnoreCase(presetDef.id)
                    && presetDef.defaultVoidstrikeTerm != null
                    && !presetDef.defaultVoidstrikeTerm.isEmpty()) {
                return presetDef.defaultVoidstrikeTerm;
            }
            if (basePreset != null
                    && basePreset != PlayerNamingPreset.NAVAL_STANDARD
                    && basePreset.defaultVoidstrikeTerm != null
                    && !basePreset.defaultVoidstrikeTerm.isEmpty()) {
                return basePreset.defaultVoidstrikeTerm;
            }
            return DEFAULT_VOIDSTRIKE_TERM_FOR_FACTIONS;
        }

        public void applyDivisionSchemePreferences(PermanentDivisionManager.FleetDoctrineConfig cfg) {
            if (cfg == null) return;
            for (PermanentDivisionManager.AutoAssignHull h : PermanentDivisionManager.AutoAssignHull.values()) {
                if (PermanentDivisionManager.AutoAssignCapability.BATTLECARRIER.supportsHull(h)) {
                    cfg.setSchemeEnabled(
                            PermanentDivisionManager.AutoAssignCapability.BATTLECARRIER,
                            h,
                            separatesBattlecarriers);
                }
            }
            cfg.setSchemeEnabled(
                    PermanentDivisionManager.AutoAssignCapability.STRIKE,
                    PermanentDivisionManager.AutoAssignHull.BATTLESHIP,
                    separatesBattlecruisers);
            cfg.setSchemeEnabled(
                    PermanentDivisionManager.AutoAssignCapability.STRIKE,
                    PermanentDivisionManager.AutoAssignHull.DESTROYER,
                    separatesStrikeScreen);
            cfg.setSchemeEnabled(
                    PermanentDivisionManager.AutoAssignCapability.STRIKE,
                    PermanentDivisionManager.AutoAssignHull.FRIGATE,
                    separatesStrikeScreen);
            cfg.setSchemeEnabled(
                    PermanentDivisionManager.AutoAssignCapability.PHASE,
                    PermanentDivisionManager.AutoAssignHull.CRUISER,
                    separatesPhaseSpecialists);
            for (PermanentDivisionManager.AutoAssignHull h : PermanentDivisionManager.AutoAssignHull.values()) {
                if (PermanentDivisionManager.AutoAssignCapability.MISSILE_PHASE.supportsHull(h)) {
                    cfg.setSchemeEnabled(
                            PermanentDivisionManager.AutoAssignCapability.MISSILE_PHASE,
                            h,
                            separatesPhaseSpecialists);
                }
            }
            for (Map.Entry<String, Boolean> entry : autoSchemeOverrides.entrySet()) {
                String k = entry.getKey();
                Boolean v = entry.getValue();
                if (k == null || v == null) continue;
                applySchemeOverrideToken(cfg, k, v.booleanValue());
            }
        }
    }

    public static void applySchemeOverrideToken(
            PermanentDivisionManager.FleetDoctrineConfig cfg,
            String rawKey,
            boolean enabled) {
        if (cfg == null || rawKey == null) return;
        String clean = rawKey.trim().toUpperCase(Locale.ROOT);
        int sep = clean.indexOf(':');
        if (sep <= 0 || sep >= clean.length() - 1) return;
        String first = clean.substring(0, sep).trim();
        String second = clean.substring(sep + 1).trim();
        if ("CAPITAL".equals(first)) first = "BATTLESHIP";
        if ("CAPITAL".equals(second)) second = "BATTLESHIP";
        PermanentDivisionManager.AutoAssignCapability cap = PermanentDivisionManager.AutoAssignCapability.fromId(first, null);
        PermanentDivisionManager.AutoAssignHull hull = PermanentDivisionManager.AutoAssignHull.fromId(second, null);
        if (cap == null || hull == null) {
            // Support HULL:CAPABILITY order as well as CAPABILITY:HULL
            hull = PermanentDivisionManager.AutoAssignHull.fromId(first, null);
            cap = PermanentDivisionManager.AutoAssignCapability.fromId(second, null);
        }
        if (cap != null && hull != null && cap.supportsHull(hull)) {
            cfg.setSchemeEnabled(cap, hull, enabled);
        }
    }

    private static OrganizationRating DEFAULT_FALLBACK_RATING = OrganizationRating.HIGH;
    private static String DEFAULT_VOIDSTRIKE_TERM_FOR_FACTIONS = DivisionNomenclature.DEFAULT_FACTION_VOIDSTRIKE_TERM;
    private static final Map<String, FactionAttributes> FACTION_REGISTRY = new LinkedHashMap<>();
    private static final Map<DivisionArchetype, String> DEFAULT_MERCHANT_PREFIXES = new EnumMap<>(DivisionArchetype.class);
    private static final Map<DivisionArchetype, String> DEFAULT_SMUGGLER_PREFIXES = new EnumMap<>(DivisionArchetype.class);
    private static final Map<DivisionArchetype, String> DEFAULT_SCAVENGER_PREFIXES = new EnumMap<>(DivisionArchetype.class);

    private static boolean configLoaded = false;

    static {
        installBuiltInLibrary();
    }

    private FactionLibrary() {
    }

    // =========================================================================
    // PUBLIC SUBMODDER API
    // =========================================================================



    /**
     * Registers or overrides a faction's attributes (and any aliases) in the Faction Library.
     */
    public static synchronized void registerFaction(String factionId, FactionAttributes attributes) {
        if (factionId == null || attributes == null) return;
        String key = factionId.trim().toLowerCase(Locale.ROOT);
        FACTION_REGISTRY.put(key, attributes);
        if (attributes.aliases != null) {
            for (String alias : attributes.aliases) {
                if (alias != null && !alias.trim().isEmpty()) {
                    FACTION_REGISTRY.put(alias.trim().toLowerCase(Locale.ROOT), attributes);
                }
            }
        }
    }

    /**
     * Returns the mutable {@link FactionAttributes} entry for {@code factionId}, creating a new
     * entry initialized with {@link OrganizationRating#HIGH} (80%) if not yet registered.
     */
    public static synchronized FactionAttributes getOrCreateFaction(String factionId) {
        ensureLoaded();
        String key = (factionId != null && !factionId.trim().isEmpty())
                ? factionId.trim().toLowerCase(Locale.ROOT)
                : "independent";
        FactionAttributes existing = FACTION_REGISTRY.get(key);
        if (existing != null) return existing;
        FactionAttributes created = createFallbackAttributes(key);
        FACTION_REGISTRY.put(key, created);
        return created;
    }


    /**
     * Resolves the {@link FactionAttributes} for a faction ID, returning a default entry with
     * {@link OrganizationRating#HIGH} (80%) if the faction is not in the library.
     */
    public static FactionAttributes getAttributesForFaction(String factionId) {
        ensureLoaded();
        if (factionId != null && !factionId.trim().isEmpty()) {
            String key = factionId.trim().toLowerCase(Locale.ROOT);
            FactionAttributes found = FACTION_REGISTRY.get(key);
            if (found != null) {
                return found;
            }
            // Check heuristic AI / Threat / Abyssal substrings for dynamically generated submod IDs
            if (key.contains("abyssal") || key.contains("dweller")) {
                FactionAttributes dw = FACTION_REGISTRY.get("dweller");
                if (dw != null) return dw;
            }
            if (key.contains("threat")) {
                FactionAttributes th = FACTION_REGISTRY.get("threat");
                if (th != null) return th;
            }
            synchronized (FactionLibrary.class) {
                FactionAttributes recheck = FACTION_REGISTRY.get(key);
                if (recheck != null) return recheck;
                FactionAttributes created = createFallbackAttributes(key);
                FACTION_REGISTRY.put(key, created);
                return created;
            }
        }
        FactionAttributes indep = FACTION_REGISTRY.get("independent");
        return indep != null ? indep : createFallbackAttributes("independent");
    }



    // =========================================================================
    // FLEET ROLE DETECTION & ORGANIZATION RATING RESOLUTION
    // =========================================================================

    /**
     * Detects the functional {@link FleetRoleCategory} of a campaign fleet from its memory flags,
     * fleet type ID, fleet name, and civilian/freighter hull composition.
     */
    public static FleetRoleCategory resolveFleetRoleCategory(CampaignFleetAPI fleet) {
        if (fleet == null || fleet.isPlayerFleet()) {
            return FleetRoleCategory.WAR_FLEET;
        }

        MemoryAPI mem = fleet.getMemoryWithoutUpdate();
        String fleetType = null;
        if (mem != null) {
            if (mem.getBoolean(MemFlags.MEMORY_KEY_SMUGGLER)) {
                return FleetRoleCategory.SMUGGLER_RAIDER;
            }
            if (mem.getBoolean(MemFlags.MEMORY_KEY_TRADE_FLEET)) {
                return FleetRoleCategory.MERCHANT_CONVOY;
            }
            if (mem.getBoolean(MemFlags.MEMORY_KEY_SCAVENGER)
                    || mem.getBoolean(MemFlags.SHRINE_PILGRIM_FLEET)
                    || mem.getBoolean(MemFlags.ACADEMY_FLEET)) {
                return FleetRoleCategory.SCAVENGER_EXPEDITION;
            }
            Object rawType = mem.get(MemFlags.MEMORY_KEY_FLEET_TYPE);
            if (rawType instanceof String) {
                fleetType = ((String) rawType).trim();
            }
        }

        if (fleetType != null && !fleetType.isEmpty()) {
            String ft = fleetType.toLowerCase(Locale.ROOT);
            if (FleetTypes.TRADE_SMUGGLER.equalsIgnoreCase(fleetType)
                    || FleetTypes.COMMERCE_RAIDERS.equalsIgnoreCase(fleetType)
                    || FleetTypes.RAIDER.equalsIgnoreCase(fleetType)
                    || FleetTypes.MERC_PRIVATEER.equalsIgnoreCase(fleetType)
                    || ft.contains("smuggl")
                    || ft.contains("raider")
                    || ft.contains("privateer")) {
                return FleetRoleCategory.SMUGGLER_RAIDER;
            }
            if (FleetTypes.TRADE.equalsIgnoreCase(fleetType)
                    || FleetTypes.TRADE_SMALL.equalsIgnoreCase(fleetType)
                    || FleetTypes.TRADE_LINER.equalsIgnoreCase(fleetType)
                    || FleetTypes.SUPPLY_FLEET.equalsIgnoreCase(fleetType)
                    || FleetTypes.FOOD_RELIEF_FLEET.equalsIgnoreCase(fleetType)
                    || ft.contains("trade")
                    || ft.contains("merchant")
                    || ft.contains("convoy")
                    || ft.contains("supply")
                    || ft.contains("relief")
                    || ft.contains("liner")
                    || ft.contains("courier")) {
                return FleetRoleCategory.MERCHANT_CONVOY;
            }
            if (FleetTypes.SCAVENGER_SMALL.equalsIgnoreCase(fleetType)
                    || FleetTypes.SCAVENGER_MEDIUM.equalsIgnoreCase(fleetType)
                    || FleetTypes.SCAVENGER_LARGE.equalsIgnoreCase(fleetType)
                    || FleetTypes.SHRINE_PILGRIMS.equalsIgnoreCase(fleetType)
                    || FleetTypes.ACADEMY_FLEET.equalsIgnoreCase(fleetType)
                    || ft.contains("scaveng")
                    || ft.contains("salvage")
                    || ft.contains("mining")
                    || ft.contains("miner")
                    || ft.contains("pilgrim")
                    || ft.contains("academy")
                    || ft.contains("survey")
                    || ft.contains("prospect")) {
                return FleetRoleCategory.SCAVENGER_EXPEDITION;
            }
            if (FleetTypes.PATROL_SMALL.equalsIgnoreCase(fleetType)
                    || FleetTypes.PATROL_MEDIUM.equalsIgnoreCase(fleetType)
                    || FleetTypes.MERC_SCOUT.equalsIgnoreCase(fleetType)
                    || FleetTypes.MERC_PATROL.equalsIgnoreCase(fleetType)
                    || FleetTypes.MERC_BOUNTY_HUNTER.equalsIgnoreCase(fleetType)
                    || FleetTypes.PERSON_BOUNTY_FLEET.equalsIgnoreCase(fleetType)
                    || FleetTypes.INVESTIGATORS.equalsIgnoreCase(fleetType)
                    || FleetTypes.LEAGUE_ENFORCER.equalsIgnoreCase(fleetType)) {
                return FleetRoleCategory.PATROL_PICKET;
            }
            if (FleetTypes.PATROL_LARGE.equalsIgnoreCase(fleetType)
                    || FleetTypes.TASK_FORCE.equalsIgnoreCase(fleetType)
                    || FleetTypes.INSPECTION_FLEET.equalsIgnoreCase(fleetType)
                    || FleetTypes.LEAGUE_ARMADA.equalsIgnoreCase(fleetType)
                    || FleetTypes.MERC_ARMADA.equalsIgnoreCase(fleetType)
                    || FleetTypes.SACRED_PROTECTORS.equalsIgnoreCase(fleetType)) {
                return FleetRoleCategory.WAR_FLEET;
            }
        }

        float fleetMass = ShipCapabilityProfile.computeCampaignFleetPhysicalMass(fleet);
        if (mem != null) {
            if (mem.getBoolean(MemFlags.MEMORY_KEY_WAR_FLEET)) {
                return FleetRoleCategory.WAR_FLEET;
            }
            if (mem.getBoolean(MemFlags.MEMORY_KEY_PATROL_FLEET)) {
                return fleetMass >= 110f
                        ? FleetRoleCategory.WAR_FLEET
                        : FleetRoleCategory.PATROL_PICKET;
            }
        }

        String name = fleet.getName() != null ? fleet.getName().toLowerCase(Locale.ROOT) : "";
        if (name.contains("smuggl") || name.contains("black market") || name.contains("runner")) {
            return FleetRoleCategory.SMUGGLER_RAIDER;
        }
        if (name.contains("scaveng") || name.contains("salvage") || name.contains("mining")
                || name.contains("prospector") || name.contains("pilgrim") || name.contains("survey")
                || name.contains("expedition")) {
            return FleetRoleCategory.SCAVENGER_EXPEDITION;
        }
        if (name.contains("merchant") || name.contains("trade") || name.contains("convoy")
                || name.contains("caravan") || name.contains("supply") || name.contains("relief")
                || name.contains("starliner") || name.contains("freight") || name.contains("courier")) {
            return FleetRoleCategory.MERCHANT_CONVOY;
        }
        if (name.contains("picket") || name.contains("scout") || name.contains("fast patrol")
                || name.contains("patrol")) {
            return fleetMass >= 110f
                    ? FleetRoleCategory.WAR_FLEET
                    : FleetRoleCategory.PATROL_PICKET;
        }

        // Composition fallback: if >= 35% of eligible hulls are civilian freighters/tankers/liners,
        // treat as a Merchant Convoy (or Scavenger if faction is scavengers).
        if (fleet.getFleetData() != null) {
            int total = 0;
            int civCount = 0;
            for (FleetMemberAPI m : fleet.getFleetData().getMembersListCopy()) {
                if (!PermanentDivisionManager.isEligibleFleetMember(m)) continue;
                total++;
                if (isCivilianLogisticsMember(m)) {
                    civCount++;
                }
            }
            if (total >= 2 && civCount * 100 >= total * 35) {
                String fId = fleet.getFaction() != null ? fleet.getFaction().getId() : "";
                if ("scavengers".equalsIgnoreCase(fId)) {
                    return FleetRoleCategory.SCAVENGER_EXPEDITION;
                }
                return FleetRoleCategory.MERCHANT_CONVOY;
            }
        }

        return FleetRoleCategory.WAR_FLEET;
    }

    /**
     * Resolves the effective {@link OrganizationRating} for a campaign fleet, taking into account
     * both its faction's library entry (defaulting to HIGH 80% if unknown) and its {@link FleetRoleCategory}.
     */
    public static OrganizationRating resolveEffectiveOrganizationRating(CampaignFleetAPI fleet) {
        if (fleet == null) return DEFAULT_FALLBACK_RATING;
        if (fleet.isPlayerFleet()) return OrganizationRating.PERFECT;

        NomenclatureCategory nomCat = DivisionNomenclature.resolveCategoryForCampaignFleet(fleet);
        if (nomCat == NomenclatureCategory.ABYSSAL_ERROR
                || nomCat == NomenclatureCategory.THREAT_SWARM
                || nomCat == NomenclatureCategory.POST_AI_WAR
                || nomCat == NomenclatureCategory.DERELICT_EXPLORARIUM) {
            return OrganizationRating.PERFECT;
        }

        String factionId = (fleet.getFaction() != null && fleet.getFaction().getId() != null)
                ? fleet.getFaction().getId()
                : "independent";
        FactionAttributes attrs = getAttributesForFaction(factionId);
        FleetRoleCategory role = resolveFleetRoleCategory(fleet);
        boolean isStoryOrArmada = FactionFleetDoctrines.isStoryOrSpecialFleet(fleet);
        return attrs.getOrganizationRatingForRole(role, isStoryOrArmada);
    }

    /**
     * Resolves the base War-Fleet {@link OrganizationRating} for a faction ID (defaulting to HIGH 80%
     * if the faction is not in the library).
     */
    public static OrganizationRating resolveFactionOrganizationRating(String factionId) {
        return getAttributesForFaction(factionId).warOrganizationRating;
    }

    /**
     * Resolves the {@link OrganizationRating} for a faction ID and specific {@link FleetRoleCategory}.
     */
    public static OrganizationRating resolveFactionOrganizationRating(String factionId, FleetRoleCategory role) {
        return getAttributesForFaction(factionId).getOrganizationRatingForRole(role, false);
    }

    /**
     * Deterministically filters a fleet's eligible members according to its effective {@link OrganizationRating}
     * and {@link FleetRoleCategory}.
     *
     * Ships not selected by this method remain independent (unassigned) ships in the fleet — they appear
     * in the unassigned rows at the bottom of the campaign fleet tooltip and fight independently in battle.
     *
     * Guarantees that any selected subset can form at least one multi-ship division (>= 2 ships); if the
     * target count rounds below 2, returns an empty list so we never create a 1-ship "division" when
     * ships are supposed to be independent.
     */
    public static List<FleetMemberAPI> selectOrganizedFleetMembers(
            CampaignFleetAPI fleet,
            List<FleetMemberAPI> eligibleMembers,
            PermanentDivisionManager.FleetDoctrineConfig doctrine) {
        if (eligibleMembers == null || eligibleMembers.isEmpty()) {
            return Collections.emptyList();
        }
        OrganizationRating rating = resolveEffectiveOrganizationRating(fleet);
        FleetRoleCategory role = resolveFleetRoleCategory(fleet);
        String factionId = (fleet != null && fleet.getFaction() != null && fleet.getFaction().getId() != null)
                ? fleet.getFaction().getId()
                : "independent";
        long fleetSeed = (fleet != null && fleet.getId() != null)
                ? fleet.getId().hashCode() * 6364136223846793005L
                : 0x9E3779B97F4A7C15L;
        return selectOrganizedFleetMembersForRating(
                eligibleMembers,
                rating,
                role,
                factionId,
                doctrine,
                fleetSeed);
    }

    /**
     * Pure deterministic selection of which ships in {@code eligibleMembers} join divisions vs
     * remain independent under {@code rating} and {@code role}.
     */
    public static List<FleetMemberAPI> selectOrganizedFleetMembersForRating(
            List<FleetMemberAPI> eligibleMembers,
            OrganizationRating rating,
            FleetRoleCategory role,
            String factionId,
            PermanentDivisionManager.FleetDoctrineConfig doctrine,
            long fleetSeed) {
        if (eligibleMembers == null || eligibleMembers.isEmpty()) {
            return Collections.emptyList();
        }
        OrganizationRating effRating = rating != null ? rating : DEFAULT_FALLBACK_RATING;
        if (effRating == OrganizationRating.NONE || effRating.fraction <= 0f) {
            return Collections.emptyList();
        }
        int total = eligibleMembers.size();
        if (effRating == OrganizationRating.PERFECT || effRating.fraction >= 1.0f) {
            return new ArrayList<>(eligibleMembers);
        }
        if (total < 2) {
            return Collections.emptyList();
        }

        int targetCount = Math.round(total * effRating.fraction);
        if (targetCount < 2) {
            // Fewer than 2 ships cannot form a multi-ship division; leave all ships independent.
            return Collections.emptyList();
        }
        if (targetCount >= total) {
            return new ArrayList<>(eligibleMembers);
        }

        final FleetRoleCategory effRole = role != null ? role : FleetRoleCategory.WAR_FLEET;
        final Map<FleetMemberAPI, DivisionArchetype> archByMember = new LinkedHashMap<>();
        final Map<DivisionArchetype, Integer> archCounts = new EnumMap<>(DivisionArchetype.class);
        for (FleetMemberAPI m : eligibleMembers) {
            DivisionArchetype arch = PermanentDivisionManager.classifyFleetMemberArchetype(m, doctrine);
            if (arch == null) arch = DivisionArchetype.FORCE_DIVISION;
            if (arch == DivisionArchetype.CARRIER_GROUP) arch = DivisionArchetype.ESCORT_CARRIER_DIVISION;
            archByMember.put(m, arch);
            Integer c = archCounts.get(arch);
            archCounts.put(arch, (c == null ? 0 : c) + 1);
        }

        // Score each ship for organization affinity:
        //  - Ships belonging to an archetype bucket with >= 2 hulls get a strong cohesion bonus so selected ships
        //    actually group into 2+ ship divisions rather than lone singletons.
        //  - In Merchant/Scavenger convoys, civilian logistics hulls (freighters/tankers/liners/rigs) have high
        //    affinity to form the convoy body, followed by steady escort warships.
        //  - In War/Patrol fleets, flagships, officer-led ships, capitals, cruisers, and carriers have highest
        //    affinity, while reckless/un-officered frigates, converted hulls, and lone auxiliaries stay independent.
        final Map<FleetMemberAPI, Float> scoreByMember = new LinkedHashMap<>();
        for (FleetMemberAPI m : eligibleMembers) {
            DivisionArchetype arch = archByMember.get(m);
            int bucketSize = archCounts.containsKey(arch) ? archCounts.get(arch) : 1;
            float score = computeOrganizationAffinityScore(m, arch, bucketSize, effRole, factionId, fleetSeed);
            scoreByMember.put(m, score);
        }

        List<FleetMemberAPI> ranked = new ArrayList<>(eligibleMembers);
        Collections.sort(ranked, new Comparator<FleetMemberAPI>() {
            @Override
            public int compare(FleetMemberAPI a, FleetMemberAPI b) {
                float sa = scoreByMember.get(a);
                float sb = scoreByMember.get(b);
                int cmp = Float.compare(sb, sa);
                if (cmp != 0) return cmp;
                String idA = a.getId() != null ? a.getId() : "";
                String idB = b.getId() != null ? b.getId() : "";
                return idA.compareTo(idB);
            }
        });

        List<FleetMemberAPI> selected = new ArrayList<>(ranked.subList(0, targetCount));

        // Ensure we don't accidentally pick a lone singleton of an archetype when another ship in `ranked`
        // could complete a 2-ship division within the exact same `targetCount` budget:
        Map<DivisionArchetype, List<FleetMemberAPI>> selectedByArch = new EnumMap<>(DivisionArchetype.class);
        for (FleetMemberAPI m : selected) {
            DivisionArchetype a = archByMember.get(m);
            List<FleetMemberAPI> list = selectedByArch.get(a);
            if (list == null) {
                list = new ArrayList<>();
                selectedByArch.put(a, list);
            }
            list.add(m);
        }

        Set<FleetMemberAPI> selectedSet = new HashSet<>(selected);
        for (int i = selected.size() - 1; i >= 0; i--) {
            FleetMemberAPI candidateToSwapOut = selected.get(i);
            DivisionArchetype outArch = archByMember.get(candidateToSwapOut);
            List<FleetMemberAPI> outBucket = selectedByArch.get(outArch);
            if (outBucket == null || outBucket.size() != 1) continue;

            // Can we swap this singleton out for an unselected ship that joins an existing selected archetype?
            FleetMemberAPI bestReplacement = null;
            for (int j = targetCount; j < ranked.size(); j++) {
                FleetMemberAPI unselected = ranked.get(j);
                if (selectedSet.contains(unselected)) continue;
                DivisionArchetype inArch = archByMember.get(unselected);
                List<FleetMemberAPI> inBucket = selectedByArch.get(inArch);
                if (inBucket != null && !inBucket.isEmpty()) {
                    bestReplacement = unselected;
                    break;
                }
            }
            if (bestReplacement != null) {
                selectedSet.remove(candidateToSwapOut);
                outBucket.remove(candidateToSwapOut);
                selected.set(i, bestReplacement);
                selectedSet.add(bestReplacement);
                selectedByArch.get(archByMember.get(bestReplacement)).add(bestReplacement);
            }
        }

        return selected;
    }

    private static float computeOrganizationAffinityScore(
            FleetMemberAPI m,
            DivisionArchetype arch,
            int bucketSize,
            FleetRoleCategory role,
            String factionId,
            long fleetSeed) {
        if (m == null) return -1000f;
        float score = 0f;

        // 1. Multi-ship archetype availability (strongly prefer ships that can form >= 2 ship divisions)
        if (bucketSize >= 2) {
            score += 400f;
        }

        // 2. Flagship & Officer discipline
        if (m.isFlagship()) {
            score += 220f;
        }
        PersonAPI cap = m.getCaptain();
        if (cap != null && !cap.isDefault()) {
            int lvl = cap.getStats() != null ? cap.getStats().getLevel() : 1;
            score += 45f + lvl * 12f;
            String pers = cap.getPersonalityAPI() != null ? cap.getPersonalityAPI().getId() : null;
            if (Personalities.STEADY.equals(pers) || Personalities.CAUTIOUS.equals(pers)) {
                score += 55f;
            } else if (Personalities.AGGRESSIVE.equals(pers)) {
                score += 25f;
            } else if (Personalities.RECKLESS.equals(pers)) {
                // Reckless captains chafe at rigid formation station-keeping and are likelier to operate solo
                score -= 65f;
            }
        }

        // 3. Fleet Role & Hull Class affinity
        boolean isCiv = isCivilianLogisticsMember(m) || arch == DivisionArchetype.SERVICE_GROUP;
        HullSize size = (m.getHullSpec() != null && m.getHullSpec().getHullSize() != null)
                ? m.getHullSpec().getHullSize()
                : HullSize.FRIGATE;

        if (role == FleetRoleCategory.MERCHANT_CONVOY || role == FleetRoleCategory.SCAVENGER_EXPEDITION) {
            if (isCiv) {
                // In a merchant convoy or salvage expedition, the freighters/liners/rigs form the main convoy
                score += 260f;
            } else {
                // Escort warships: destroyers and cruisers form the close escort, lone frigates rove on the flanks
                switch (size) {
                    case CRUISER:
                    case DESTROYER:
                        score += 120f;
                        break;
                    case CAPITAL_SHIP:
                        score += 140f;
                        break;
                    case FRIGATE:
                    default:
                        score += 40f;
                        break;
                }
            }
        } else {
            if (isCiv) {
                score -= 140f;
            } else {
                switch (size) {
                    case CAPITAL_SHIP:
                        score += 180f;
                        break;
                    case CRUISER:
                        score += 135f;
                        break;
                    case DESTROYER:
                        score += 90f;
                        break;
                    case FRIGATE:
                    default:
                        score += 35f;
                        break;
                }
            }
            if (arch == DivisionArchetype.PHASE_DIVISION) {
                // Phase ships often operate as independent wolfpacks/stalkers unless in a dedicated phase group
                score -= 30f;
            }
        }

        // 4. Deterministic per-hull tie-breaker hash (0..99) so fleets have organic variety
        String mId = m.getId() != null ? m.getId() : "";
        long h = mix64(fleetSeed ^ (mId.hashCode() * 0x9E3779B97F4A7C15L));
        float jitter = (float) (Math.floorMod(h, 1000L) / 10.0); // 0.0 .. 99.9
        score += jitter;
        return score;
    }

    public static boolean isCivilianLogisticsMember(FleetMemberAPI m) {
        if (m == null) return false;
        if (ShipCapabilityProfile.isCombatFreighterHull(m.getHullSpec())) return false;
        if (m.isCivilian()) return true;
        ShipHullSpecAPI spec = m.getHullSpec();
        if (spec == null || spec.getHints() == null) return false;
        EnumSet<ShipTypeHints> hints = spec.getHints();
        return hints.contains(ShipTypeHints.CIVILIAN)
                || hints.contains(ShipTypeHints.FREIGHTER)
                || hints.contains(ShipTypeHints.TANKER)
                || hints.contains(ShipTypeHints.LINER);
    }

    private static long mix64(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    // =========================================================================
    // BUILT-IN FACTION LIBRARY & JSON MERGE LOADER
    // =========================================================================

    private static FactionAttributes createFallbackAttributes(String factionId) {
        FactionAttributes attr = new FactionAttributes(factionId != null ? factionId : "default");
        attr.nomenclatureCategory = NomenclatureCategory.HUMAN_NAVAL;
        attr.namingStyle = FactionNamingStyle.STANDARD_PREFIX;
        attr.basePreset = PlayerNamingPreset.NAVAL_STANDARD;
        attr.basePresetId = PlayerNamingPreset.NAVAL_STANDARD.name();
        attr.defaultNumbering = NumberingStyle.ARABIC;
        attr.battleshipNumbering = NumberingStyle.ROMAN;
        attr.battleshipDotRoman = true;
        attr.warOrganizationRating = DEFAULT_FALLBACK_RATING; // HIGH (80%)
        populateDefaultPresetPrefixes(attr, attr.basePresetId);
        return attr;
    }

    private static void populateDefaultPresetPrefixes(FactionAttributes attr, String presetId) {
        String pid = (presetId != null && !presetId.trim().isEmpty())
                ? presetId.trim().toUpperCase(Locale.ROOT)
                : PlayerNamingPreset.NAVAL_STANDARD.name();
        for (DivisionArchetype arch : DivisionArchetype.values()) {
            attr.warFleetPrefixes.put(arch, DivisionNomenclature.getDefaultPrefixForPresetId(pid, arch));
        }
        DivisionNomenclature.NamingPresetDef presetDef = DivisionNomenclature.getNamingPresetDefExact(pid);
        if (PlayerNamingPreset.NAVAL_STANDARD.name().equalsIgnoreCase(pid)
                || (presetDef != null && presetDef.battleshipDotRoman)) {
            String curBb = attr.warFleetPrefixes.get(DivisionArchetype.BATTLESHIP_DIVISION);
            if ("Battle Div".equals(curBb)) {
                attr.warFleetPrefixes.put(DivisionArchetype.BATTLESHIP_DIVISION, "Battle Div.");
            }
        }
    }


    private static void installBuiltInLibrary() {
        FACTION_REGISTRY.clear();
        DEFAULT_FALLBACK_RATING = OrganizationRating.HIGH;
        DEFAULT_VOIDSTRIKE_TERM_FOR_FACTIONS = DivisionNomenclature.DEFAULT_FACTION_VOIDSTRIKE_TERM;
        DivisionNomenclature.resetNomenclatureDataToBuiltInDefaults();

        // Global role-based prefix defaults (used when a faction doesn't specify custom role prefixes)
        DEFAULT_MERCHANT_PREFIXES.clear();
        DEFAULT_MERCHANT_PREFIXES.put(DivisionArchetype.SERVICE_GROUP, "Merchant Convoy");
        DEFAULT_MERCHANT_PREFIXES.put(DivisionArchetype.BATTLESHIP_DIVISION, "Heavy Convoy Escort");
        DEFAULT_MERCHANT_PREFIXES.put(DivisionArchetype.BATTLECRUISER_DIVISION, "Convoy Fast Capital Escort");
        DEFAULT_MERCHANT_PREFIXES.put(DivisionArchetype.MISSILE_BATTLESHIP_DIVISION, "Heavy Convoy Escort");
        DEFAULT_MERCHANT_PREFIXES.put(DivisionArchetype.BATTLECARRIER_DIVISION, "Convoy Battlecarrier Escort");
        DEFAULT_MERCHANT_PREFIXES.put(DivisionArchetype.MEDIUM_BATTLECARRIER_DIVISION, "Convoy Aviation Cruiser Escort");
        DEFAULT_MERCHANT_PREFIXES.put(DivisionArchetype.LIGHT_BATTLECARRIER_DIVISION, "Convoy Aviation Escort");
        DEFAULT_MERCHANT_PREFIXES.put(DivisionArchetype.FLEET_CARRIER_DIVISION, "Convoy Carrier Escort");
        DEFAULT_MERCHANT_PREFIXES.put(DivisionArchetype.LIGHT_CARRIER_DIVISION, "Convoy Carrier Escort");
        DEFAULT_MERCHANT_PREFIXES.put(DivisionArchetype.ESCORT_CARRIER_DIVISION, "Convoy Escort Wing");
        DEFAULT_MERCHANT_PREFIXES.put(DivisionArchetype.CARRIER_GROUP, "Convoy Carrier Escort");
        DEFAULT_MERCHANT_PREFIXES.put(DivisionArchetype.CRUISER_DIVISION, "Convoy Cruiser Escort");
        DEFAULT_MERCHANT_PREFIXES.put(DivisionArchetype.MISSILE_CRUISER_DIVISION, "Convoy Cruiser Escort");
        DEFAULT_MERCHANT_PREFIXES.put(DivisionArchetype.STRIKE_CRUISER_DIVISION, "Convoy Outrider Escort");
        DEFAULT_MERCHANT_PREFIXES.put(DivisionArchetype.PHASE_CRUISER_DIVISION, "Convoy Phase Escort");
        DEFAULT_MERCHANT_PREFIXES.put(DivisionArchetype.DESTROYER_DIVISION, "Convoy Escort");
        DEFAULT_MERCHANT_PREFIXES.put(DivisionArchetype.STRIKE_DESTROYER_DIVISION, "Convoy Outrider Escort");
        DEFAULT_MERCHANT_PREFIXES.put(DivisionArchetype.MISSILE_DESTROYER_DIVISION, "Convoy Escort");
        DEFAULT_MERCHANT_PREFIXES.put(DivisionArchetype.FRIGATE_DIVISION, "Convoy Picket");
        DEFAULT_MERCHANT_PREFIXES.put(DivisionArchetype.STRIKE_FRIGATE_DIVISION, "Convoy Outrider Picket");
        DEFAULT_MERCHANT_PREFIXES.put(DivisionArchetype.MISSILE_FRIGATE_DIVISION, "Convoy Picket");
        DEFAULT_MERCHANT_PREFIXES.put(DivisionArchetype.PHASE_DIVISION, "Convoy Scout Screen");
        DEFAULT_MERCHANT_PREFIXES.put(DivisionArchetype.MISSILE_PHASE_DIVISION, "Convoy Phase Escort");
        DEFAULT_MERCHANT_PREFIXES.put(DivisionArchetype.FORCE_DIVISION, "Convoy Guard");

        DEFAULT_SMUGGLER_PREFIXES.clear();
        DEFAULT_SMUGGLER_PREFIXES.put(DivisionArchetype.SERVICE_GROUP, "Blockade Runner Group");
        DEFAULT_SMUGGLER_PREFIXES.put(DivisionArchetype.BATTLESHIP_DIVISION, "Heavy Raider Group");
        DEFAULT_SMUGGLER_PREFIXES.put(DivisionArchetype.BATTLECRUISER_DIVISION, "Fast Raider Group");
        DEFAULT_SMUGGLER_PREFIXES.put(DivisionArchetype.MISSILE_BATTLESHIP_DIVISION, "Heavy Raider Group");
        DEFAULT_SMUGGLER_PREFIXES.put(DivisionArchetype.BATTLECARRIER_DIVISION, "Raider Battlecarrier Group");
        DEFAULT_SMUGGLER_PREFIXES.put(DivisionArchetype.MEDIUM_BATTLECARRIER_DIVISION, "Raider Aviation Cruiser Group");
        DEFAULT_SMUGGLER_PREFIXES.put(DivisionArchetype.LIGHT_BATTLECARRIER_DIVISION, "Runner Aviation Escort");
        DEFAULT_SMUGGLER_PREFIXES.put(DivisionArchetype.FLEET_CARRIER_DIVISION, "Raider Carrier Group");
        DEFAULT_SMUGGLER_PREFIXES.put(DivisionArchetype.LIGHT_CARRIER_DIVISION, "Raider Carrier Group");
        DEFAULT_SMUGGLER_PREFIXES.put(DivisionArchetype.ESCORT_CARRIER_DIVISION, "Runner Carrier Group");
        DEFAULT_SMUGGLER_PREFIXES.put(DivisionArchetype.CARRIER_GROUP, "Raider Carrier Group");
        DEFAULT_SMUGGLER_PREFIXES.put(DivisionArchetype.CRUISER_DIVISION, "Raider Cruiser Group");
        DEFAULT_SMUGGLER_PREFIXES.put(DivisionArchetype.MISSILE_CRUISER_DIVISION, "Raider Cruiser Group");
        DEFAULT_SMUGGLER_PREFIXES.put(DivisionArchetype.STRIKE_CRUISER_DIVISION, "Fast Runner Group");
        DEFAULT_SMUGGLER_PREFIXES.put(DivisionArchetype.PHASE_CRUISER_DIVISION, "Shadow Cruiser Group");
        DEFAULT_SMUGGLER_PREFIXES.put(DivisionArchetype.DESTROYER_DIVISION, "Runner Escort");
        DEFAULT_SMUGGLER_PREFIXES.put(DivisionArchetype.STRIKE_DESTROYER_DIVISION, "Fast Runner Escort");
        DEFAULT_SMUGGLER_PREFIXES.put(DivisionArchetype.MISSILE_DESTROYER_DIVISION, "Runner Escort");
        DEFAULT_SMUGGLER_PREFIXES.put(DivisionArchetype.FRIGATE_DIVISION, "Runner Outriders");
        DEFAULT_SMUGGLER_PREFIXES.put(DivisionArchetype.STRIKE_FRIGATE_DIVISION, "Fast Runner Outriders");
        DEFAULT_SMUGGLER_PREFIXES.put(DivisionArchetype.MISSILE_FRIGATE_DIVISION, "Runner Outriders");
        DEFAULT_SMUGGLER_PREFIXES.put(DivisionArchetype.PHASE_DIVISION, "Shadow Runner Group");
        DEFAULT_SMUGGLER_PREFIXES.put(DivisionArchetype.MISSILE_PHASE_DIVISION, "Shadow Torpedo Group");
        DEFAULT_SMUGGLER_PREFIXES.put(DivisionArchetype.FORCE_DIVISION, "Smuggler Group");

        DEFAULT_SCAVENGER_PREFIXES.clear();
        DEFAULT_SCAVENGER_PREFIXES.put(DivisionArchetype.SERVICE_GROUP, "Salvage Convoy");
        DEFAULT_SCAVENGER_PREFIXES.put(DivisionArchetype.BATTLESHIP_DIVISION, "Heavy Salvage Guard");
        DEFAULT_SCAVENGER_PREFIXES.put(DivisionArchetype.BATTLECRUISER_DIVISION, "Fast Salvage Guard");
        DEFAULT_SCAVENGER_PREFIXES.put(DivisionArchetype.MISSILE_BATTLESHIP_DIVISION, "Heavy Salvage Guard");
        DEFAULT_SCAVENGER_PREFIXES.put(DivisionArchetype.BATTLECARRIER_DIVISION, "Salvage Battlecarrier Guard");
        DEFAULT_SCAVENGER_PREFIXES.put(DivisionArchetype.MEDIUM_BATTLECARRIER_DIVISION, "Salvage Aviation Cruiser Guard");
        DEFAULT_SCAVENGER_PREFIXES.put(DivisionArchetype.LIGHT_BATTLECARRIER_DIVISION, "Survey Aviation Guard");
        DEFAULT_SCAVENGER_PREFIXES.put(DivisionArchetype.FLEET_CARRIER_DIVISION, "Salvage Carrier Group");
        DEFAULT_SCAVENGER_PREFIXES.put(DivisionArchetype.LIGHT_CARRIER_DIVISION, "Salvage Carrier Group");
        DEFAULT_SCAVENGER_PREFIXES.put(DivisionArchetype.ESCORT_CARRIER_DIVISION, "Survey Carrier Group");
        DEFAULT_SCAVENGER_PREFIXES.put(DivisionArchetype.CARRIER_GROUP, "Salvage Carrier Group");
        DEFAULT_SCAVENGER_PREFIXES.put(DivisionArchetype.CRUISER_DIVISION, "Salvage Cruiser Guard");
        DEFAULT_SCAVENGER_PREFIXES.put(DivisionArchetype.MISSILE_CRUISER_DIVISION, "Salvage Cruiser Guard");
        DEFAULT_SCAVENGER_PREFIXES.put(DivisionArchetype.STRIKE_CRUISER_DIVISION, "Expedition Outriders");
        DEFAULT_SCAVENGER_PREFIXES.put(DivisionArchetype.PHASE_CRUISER_DIVISION, "Survey Phase Guard");
        DEFAULT_SCAVENGER_PREFIXES.put(DivisionArchetype.DESTROYER_DIVISION, "Salvage Guard");
        DEFAULT_SCAVENGER_PREFIXES.put(DivisionArchetype.STRIKE_DESTROYER_DIVISION, "Expedition Outrider Guard");
        DEFAULT_SCAVENGER_PREFIXES.put(DivisionArchetype.MISSILE_DESTROYER_DIVISION, "Salvage Guard");
        DEFAULT_SCAVENGER_PREFIXES.put(DivisionArchetype.FRIGATE_DIVISION, "Claim Watch");
        DEFAULT_SCAVENGER_PREFIXES.put(DivisionArchetype.STRIKE_FRIGATE_DIVISION, "Expedition Scout Watch");
        DEFAULT_SCAVENGER_PREFIXES.put(DivisionArchetype.MISSILE_FRIGATE_DIVISION, "Claim Watch");
        DEFAULT_SCAVENGER_PREFIXES.put(DivisionArchetype.PHASE_DIVISION, "Survey Recon Group");
        DEFAULT_SCAVENGER_PREFIXES.put(DivisionArchetype.MISSILE_PHASE_DIVISION, "Survey Phase Recon Group");
        DEFAULT_SCAVENGER_PREFIXES.put(DivisionArchetype.FORCE_DIVISION, "Expedition Group");

    }

    public static synchronized void ensureLoaded() {
        if (configLoaded) return;
        configLoaded = true; // Set before parsing so DivisionNomenclature helpers called during parse don't recurse
        installBuiltInLibrary();
        try {
            Object rootJson = JsonReflectBridge.loadMergedModJson(CONFIG_PATH, MOD_ID);
            if (rootJson != null) {
                parseMergedLibraryJson(rootJson);
            }
        } catch (Throwable t) {
            LOG.warn("[DivisionAI] Failed to parse division_faction_library.json; built-in library active.", t);
        }
    }

    /**
     * Resets the library and reloads {@code data/config/division_faction_library.json} cleanly.
     */
    public static synchronized void reload() {
        configLoaded = false;
        ensureLoaded();
    }

    /**
     * Applies an additional JSON overlay (simulating a submod merging into
     * {@code data/config/division_faction_library.json}) onto the currently loaded library.
     */
    public static synchronized boolean applyJsonOverlay(String rawJson) {
        ensureLoaded();
        if (rawJson == null || rawJson.trim().isEmpty()) return false;
        try {
            Object overlay = JsonReflectBridge.newJsonObject(rawJson);
            if (overlay == null) return false;
            parseMergedLibraryJson(overlay);
            return true;
        } catch (Throwable t) {
            LOG.warn("[DivisionAI] Failed to apply faction library JSON overlay.", t);
            return false;
        }
    }

    private static void parseNomenclatureSections(Object rootJson) throws Throwable {
        // 1. Naming Presets (player-selectable and faction base presets; submods can override or add custom preset IDs)
        Object presetsObj = JsonReflectBridge.optJSONObject(rootJson, "namingPresets");
        if (presetsObj != null) {
            Object pNames = JsonReflectBridge.names(presetsObj);
            if (pNames != null) {
                int pLen = JsonReflectBridge.arrayLength(pNames);
                for (int i = 0; i < pLen; i++) {
                    String presetKey = JsonReflectBridge.arrayOptString(pNames, i, "");
                    if (presetKey == null || presetKey.isEmpty() || presetKey.startsWith("#")) continue;
                    Object pObj = JsonReflectBridge.optJSONObject(presetsObj, presetKey);
                    if (pObj == null) continue;

                    DivisionNomenclature.NamingPresetDef def =
                            DivisionNomenclature.getOrCreatePresetForJsonLoad(presetKey);
                    if (def == null) continue;

                    String disp = JsonReflectBridge.optString(pObj, "displayName", "");
                    if (disp != null && !disp.trim().isEmpty()) def.displayName = disp.trim();
                    String sum = JsonReflectBridge.optString(pObj, "summary", "");
                    if (sum != null && !sum.trim().isEmpty()) def.summary = sum.trim();
                    String catStr = JsonReflectBridge.optString(pObj, "category", "");
                    if (catStr != null && !catStr.trim().isEmpty()) {
                        for (NomenclatureCategory c : NomenclatureCategory.values()) {
                            if (c.name().equalsIgnoreCase(catStr.trim())) {
                                def.category = c;
                                break;
                            }
                        }
                    }
                    String numStr = JsonReflectBridge.optString(pObj, "defaultNumbering", "");
                    if (numStr != null && !numStr.trim().isEmpty()) {
                        def.defaultNumbering = NumberingStyle.fromId(numStr, def.defaultNumbering);
                    }
                    String serviceStyle = JsonReflectBridge.optString(pObj, "serviceNumbering", "");
                    if (!serviceStyle.isEmpty()) def.serviceNumbering = NumberingStyle.fromId(serviceStyle, def.serviceNumbering);
                    String bNumStr = JsonReflectBridge.optString(pObj, "battleshipNumbering", "");
                    if (bNumStr != null && !bNumStr.trim().isEmpty()) {
                        def.battleshipNumbering = NumberingStyle.fromId(bNumStr, def.battleshipNumbering);
                    }
                    if (JsonReflectBridge.has(pObj, "battleshipDotRoman")) {
                        def.battleshipDotRoman = JsonReflectBridge.optBoolean(pObj, "battleshipDotRoman", def.battleshipDotRoman);
                    }
                    String otcStr = JsonReflectBridge.optString(pObj, "defaultOtcTitle", "");
                    if (otcStr != null && !otcStr.trim().isEmpty()) {
                        def.defaultOtcTitle = otcStr.trim();
                    }
                    String vsStr = JsonReflectBridge.optString(pObj, "defaultVoidstrikeTerm", "");
                    if (vsStr != null && !vsStr.trim().isEmpty()) {
                        def.defaultVoidstrikeTerm = vsStr.trim();
                    }
                    if (JsonReflectBridge.has(pObj, "playerSelectable")) {
                        def.playerSelectable = JsonReflectBridge.optBoolean(pObj, "playerSelectable", def.playerSelectable);
                    }
                    String reqFacStr = JsonReflectBridge.optString(pObj, "requiresFaction", "");
                    if (reqFacStr != null && !reqFacStr.trim().isEmpty()) {
                        def.requiresFactions.clear();
                        def.requiresFactions.add(reqFacStr.trim());
                    }
                    Object reqFacArr = JsonReflectBridge.optJSONArray(pObj, "requiresFactions");
                    if (reqFacArr != null) {
                        parseStringList(reqFacArr, def.requiresFactions, true);
                    }
                    Object prefObj = JsonReflectBridge.optJSONObject(pObj, "prefixes");
                    if (prefObj != null) {
                        parseArchetypePrefixMap(prefObj, def.prefixes);
                    }
                }
            }
        }

        // 2. Convergence OTC Origins ("prefix" + "jitterWord" pairs for synthetic/AI flagships)
        Object convObj = JsonReflectBridge.optJSONObject(rootJson, "convergenceOrigins");
        if (convObj != null) {
            Object cNames = JsonReflectBridge.names(convObj);
            if (cNames != null) {
                int cLen = JsonReflectBridge.arrayLength(cNames);
                for (int i = 0; i < cLen; i++) {
                    String originKey = JsonReflectBridge.arrayOptString(cNames, i, "");
                    if (originKey == null || originKey.isEmpty() || originKey.startsWith("#")) continue;
                    Object oObj = JsonReflectBridge.optJSONObject(convObj, originKey);
                    if (oObj == null) continue;
                    String prefix = JsonReflectBridge.optString(oObj, "prefix", "");
                    String jitter = JsonReflectBridge.optString(oObj, "jitterWord", "");
                    DivisionNomenclature.registerConvergenceOriginHeader(originKey, prefix, jitter);
                }
            }
        }

        // 3. Global Cultural Pools (phonetic callsigns, pirate/indie & Persean fallback nouns, short role words)
        Object poolsObj = JsonReflectBridge.optJSONObject(rootJson, "culturalPools");
        if (poolsObj != null) {
            List<String> phonetic = JsonReflectBridge.optStringList(poolsObj, "phoneticCallsigns");
            if (!phonetic.isEmpty()) {
                DivisionNomenclature.setPhoneticCallsigns(phonetic);
            }
            List<String> pirateNouns = JsonReflectBridge.optStringList(poolsObj, "pirateIndieUnitNouns");
            if (!pirateNouns.isEmpty()) {
                DivisionNomenclature.setPirateIndieUnitNouns(pirateNouns);
            }
            List<String> perseanNouns = JsonReflectBridge.optStringList(poolsObj, "perseanUnitNouns");
            if (!perseanNouns.isEmpty()) {
                DivisionNomenclature.setPerseanUnitNouns(perseanNouns);
            }
            Object roleWordsObj = JsonReflectBridge.optJSONObject(poolsObj, "shortRoleWords");
            if (roleWordsObj != null) {
                Map<DivisionArchetype, String> parsed = new EnumMap<>(DivisionArchetype.class);
                parseArchetypePrefixMap(roleWordsObj, parsed);
                for (Map.Entry<DivisionArchetype, String> e : parsed.entrySet()) {
                    DivisionNomenclature.putShortRoleWord(e.getKey(), e.getValue());
                }
            }
        }

        // 4. Special Nomenclatures (Post-AI War OpFor, Derelict Explorarium, Threat Swarm, Abyssal Error)
        Object specialObj = JsonReflectBridge.optJSONObject(rootJson, "specialNomenclatures");
        if (specialObj != null) {
            Object postObj = JsonReflectBridge.optJSONObject(specialObj, "postAiWar");
            if (postObj != null) {
                Map<DivisionArchetype, String> typeCodes = new EnumMap<>(DivisionArchetype.class);
                Object tcObj = JsonReflectBridge.optJSONObject(postObj, "typeCodes");
                if (tcObj != null) parseArchetypePrefixMap(tcObj, typeCodes);
                DivisionNomenclature.configurePostAiWarNomenclature(
                        JsonReflectBridge.optString(postObj, "otcTitle", ""),
                        JsonReflectBridge.optString(postObj, "divisionPrefix", ""),
                        JsonReflectBridge.optString(postObj, "divisionSuffix", ""),
                        JsonReflectBridge.optString(postObj, "voidstrikeTerm", ""),
                        typeCodes);
            }
            Object derObj = JsonReflectBridge.optJSONObject(specialObj, "derelict");
            if (derObj != null) {
                Map<DivisionArchetype, String> iffCodes = new EnumMap<>(DivisionArchetype.class);
                Map<DivisionArchetype, String> prefixes = new EnumMap<>(DivisionArchetype.class);
                Object iffObj = JsonReflectBridge.optJSONObject(derObj, "iffCodes");
                if (iffObj != null) parseArchetypePrefixMap(iffObj, iffCodes);
                Object pObj = JsonReflectBridge.optJSONObject(derObj, "prefixes");
                if (pObj != null) parseArchetypePrefixMap(pObj, prefixes);
                DivisionNomenclature.configureDerelictNomenclature(
                        JsonReflectBridge.optString(derObj, "otcTitle", ""),
                        JsonReflectBridge.optString(derObj, "voidstrikeTerm", ""),
                        iffCodes,
                        prefixes);
            }
            Object thrObj = JsonReflectBridge.optJSONObject(specialObj, "threat");
            if (thrObj != null) {
                List<String> frames = JsonReflectBridge.optStringList(thrObj, "frameTemplates");
                Map<DivisionArchetype, String> baseUnits = new EnumMap<>(DivisionArchetype.class);
                Map<DivisionArchetype, String> typeDesigs = new EnumMap<>(DivisionArchetype.class);
                Object buObj = JsonReflectBridge.optJSONObject(thrObj, "baseUnits");
                if (buObj != null) parseArchetypePrefixMap(buObj, baseUnits);
                Object tdObj = JsonReflectBridge.optJSONObject(thrObj, "typeDesignations");
                if (tdObj != null) parseArchetypePrefixMap(tdObj, typeDesigs);
                DivisionNomenclature.configureThreatNomenclature(
                        JsonReflectBridge.optString(thrObj, "otcTitle", ""),
                        JsonReflectBridge.optString(thrObj, "voidstrikeTerm", ""),
                        frames,
                        baseUnits,
                        typeDesigs);
            }
            Object abyObj = JsonReflectBridge.optJSONObject(specialObj, "abyssal");
            if (abyObj != null) {
                DivisionNomenclature.configureAbyssalNomenclature(
                        JsonReflectBridge.optString(abyObj, "errorText", ""),
                        JsonReflectBridge.optString(abyObj, "otcTitle", ""),
                        JsonReflectBridge.optString(abyObj, "voidstrikeTerm", ""));
            }
        }
    }


    private static void parseMergedLibraryJson(Object rootJson) throws Throwable {
        // Parse global nomenclature registries FIRST so factions referencing custom presets inherit them cleanly.
        parseNomenclatureSections(rootJson);

        String defRatingStr = JsonReflectBridge.optString(rootJson, "defaultOrganizationRating", "");
        if (defRatingStr != null && !defRatingStr.trim().isEmpty()) {
            DEFAULT_FALLBACK_RATING = OrganizationRating.fromId(defRatingStr, DEFAULT_FALLBACK_RATING);
        }
        String defVsTerm = JsonReflectBridge.optString(rootJson, "defaultVoidstrikeTerm", "");
        if (defVsTerm != null && !defVsTerm.trim().isEmpty()) {
            DEFAULT_VOIDSTRIKE_TERM_FOR_FACTIONS = defVsTerm.trim();
        }

        Object defMerchObj = JsonReflectBridge.optJSONObject(rootJson, "defaultMerchantPrefixes");
        if (defMerchObj != null) {
            parseArchetypePrefixMap(defMerchObj, DEFAULT_MERCHANT_PREFIXES);
        }
        Object defSmugObj = JsonReflectBridge.optJSONObject(rootJson, "defaultSmugglerPrefixes");
        if (defSmugObj != null) {
            parseArchetypePrefixMap(defSmugObj, DEFAULT_SMUGGLER_PREFIXES);
        }
        Object defScavObj = JsonReflectBridge.optJSONObject(rootJson, "defaultScavengerPrefixes");
        if (defScavObj != null) {
            parseArchetypePrefixMap(defScavObj, DEFAULT_SCAVENGER_PREFIXES);
        }

        Object factionsObj = JsonReflectBridge.optJSONObject(rootJson, "factions");
        if (factionsObj == null) return;
        Object namesArr = JsonReflectBridge.names(factionsObj);
        if (namesArr == null) return;
        int len = JsonReflectBridge.arrayLength(namesArr);
        for (int i = 0; i < len; i++) {
            String factionKey = JsonReflectBridge.arrayOptString(namesArr, i, "");
            if (factionKey == null || factionKey.isEmpty() || factionKey.startsWith("#")) continue;
            Object fObj = JsonReflectBridge.optJSONObject(factionsObj, factionKey);
            if (fObj == null) continue;

            String normKey = factionKey.trim().toLowerCase(Locale.ROOT);
            FactionAttributes attr = FACTION_REGISTRY.get(normKey);
            if (attr == null) {
                attr = createFallbackAttributes(normKey);
            }

            String catStr = JsonReflectBridge.optString(fObj, "nomenclatureCategory", "");
            if (!catStr.isEmpty()) {
                for (NomenclatureCategory c : NomenclatureCategory.values()) {
                    if (c.name().equalsIgnoreCase(catStr.trim())) {
                        attr.nomenclatureCategory = c;
                        break;
                    }
                }
            }

            String styleStr = JsonReflectBridge.optString(fObj, "namingStyle", "");
            if (!styleStr.isEmpty()) {
                attr.namingStyle = FactionNamingStyle.fromId(styleStr, attr.namingStyle);
            }

            String presetStr = JsonReflectBridge.optString(fObj, "basePreset", "");
            if (!presetStr.isEmpty()) {
                String normPresetId = presetStr.trim().toUpperCase(Locale.ROOT);
                attr.basePresetId = normPresetId;
                attr.basePreset = PlayerNamingPreset.fromId(normPresetId, attr.basePreset);
                populateDefaultPresetPrefixes(attr, normPresetId);
            }

            String numStr = JsonReflectBridge.optString(fObj, "defaultNumbering", "");
            if (!numStr.isEmpty()) {
                attr.defaultNumbering = NumberingStyle.fromId(numStr, attr.defaultNumbering);
            }

            String serviceStyle = JsonReflectBridge.optString(fObj, "serviceNumbering", "");
            if (!serviceStyle.isEmpty()) attr.serviceNumbering = NumberingStyle.fromId(serviceStyle, attr.serviceNumbering);
            String bNumStr = JsonReflectBridge.optString(fObj, "battleshipNumbering", "");
            if (!bNumStr.isEmpty()) {
                attr.battleshipNumbering = NumberingStyle.fromId(bNumStr, attr.battleshipNumbering);
            }

            attr.battleshipDotRoman = JsonReflectBridge.optBoolean(fObj, "battleshipDotRoman", attr.battleshipDotRoman);
            attr.commanderPossessiveChance = JsonReflectBridge.optInt(fObj, "commanderPossessiveChance", attr.commanderPossessiveChance);
            String vsTermStr = JsonReflectBridge.optString(fObj, "voidstrikeTerm", "");
            if (vsTermStr != null && !vsTermStr.trim().isEmpty()) {
                attr.voidstrikeTerm = vsTermStr.trim();
            }
            String otcTitleStr = JsonReflectBridge.optString(fObj, "otcTitle", "");
            if (otcTitleStr != null && !otcTitleStr.trim().isEmpty()) {
                attr.otcTitle = otcTitleStr.trim();
            }
            String cmdrOtcPatternStr = JsonReflectBridge.optString(fObj, "commanderOtcTitlePattern", "");
            if (cmdrOtcPatternStr != null && !cmdrOtcPatternStr.trim().isEmpty()) {
                attr.commanderOtcTitlePattern = cmdrOtcPatternStr.trim();
            }
            if (JsonReflectBridge.has(fObj, "otcTitleApplyToAliases")) {
                attr.otcTitleApplyToAliases = JsonReflectBridge.optBoolean(fObj, "otcTitleApplyToAliases", attr.otcTitleApplyToAliases);
            }
            String convOriginStr = JsonReflectBridge.optString(fObj, "convergenceOrigin", "");
            if (convOriginStr != null && !convOriginStr.trim().isEmpty()) {
                attr.convergenceOrigin = convOriginStr.trim().toUpperCase(Locale.ROOT);
            }
            String convPrefStr = JsonReflectBridge.optString(fObj, "convergencePrefix", "");
            if (convPrefStr != null && !convPrefStr.trim().isEmpty()) {
                attr.convergencePrefix = DivisionNomenclature.normalizeConvergencePrefix(convPrefStr);
            }
            String convJitterStr = JsonReflectBridge.optString(fObj, "convergenceJitterWord", "");
            if (convJitterStr != null && !convJitterStr.trim().isEmpty()) {
                attr.convergenceJitterWord = convJitterStr.trim();
            }
            attr.separatesBattlecarriers = JsonReflectBridge.optBoolean(fObj, "separatesBattlecarriers", attr.separatesBattlecarriers);
            attr.separatesBattlecruisers = JsonReflectBridge.optBoolean(fObj, "separatesBattlecruisers", attr.separatesBattlecruisers);
            attr.separatesStrikeScreen = JsonReflectBridge.optBoolean(fObj, "separatesStrikeScreen", attr.separatesStrikeScreen);
            attr.separatesPhaseSpecialists = JsonReflectBridge.optBoolean(fObj, "separatesPhaseSpecialists", attr.separatesPhaseSpecialists);

            Object schemesObj = JsonReflectBridge.optJSONObject(fObj, "autoAssignSchemes");
            if (schemesObj != null) {
                Object schemeKeys = JsonReflectBridge.names(schemesObj);
                if (schemeKeys != null) {
                    int sLen = JsonReflectBridge.arrayLength(schemeKeys);
                    for (int si = 0; si < sLen; si++) {
                        String sKey = JsonReflectBridge.arrayOptString(schemeKeys, si, "");
                        if (sKey == null || sKey.isEmpty() || sKey.startsWith("#")) continue;
                        attr.autoSchemeOverrides.put(sKey.trim(), Boolean.valueOf(JsonReflectBridge.optBoolean(schemesObj, sKey, true)));
                    }
                }
            }

            String orgStr = JsonReflectBridge.optString(fObj, "organizationRating", "");
            if (!orgStr.isEmpty()) {
                attr.warOrganizationRating = OrganizationRating.fromId(orgStr, attr.warOrganizationRating);
            }

            String patrolOrgStr = JsonReflectBridge.optString(fObj, "patrolOrganizationRating", "");
            if (!patrolOrgStr.isEmpty()) {
                attr.roleOrganizationOverrides.put(
                        FleetRoleCategory.PATROL_PICKET,
                        OrganizationRating.fromId(patrolOrgStr, attr.warOrganizationRating));
            }
            String merchOrgStr = JsonReflectBridge.optString(fObj, "merchantOrganizationRating", "");
            if (!merchOrgStr.isEmpty()) {
                attr.roleOrganizationOverrides.put(
                        FleetRoleCategory.MERCHANT_CONVOY,
                        OrganizationRating.fromId(merchOrgStr, attr.warOrganizationRating));
            }
            String smugOrgStr = JsonReflectBridge.optString(fObj, "smugglerOrganizationRating", "");
            if (!smugOrgStr.isEmpty()) {
                attr.roleOrganizationOverrides.put(
                        FleetRoleCategory.SMUGGLER_RAIDER,
                        OrganizationRating.fromId(smugOrgStr, attr.warOrganizationRating));
            }
            String scavOrgStr = JsonReflectBridge.optString(fObj, "scavengerOrganizationRating", "");
            if (!scavOrgStr.isEmpty()) {
                attr.roleOrganizationOverrides.put(
                        FleetRoleCategory.SCAVENGER_EXPEDITION,
                        OrganizationRating.fromId(scavOrgStr, attr.warOrganizationRating));
            }

            Object aliasesArr = JsonReflectBridge.optJSONArray(fObj, "aliases");
            if (aliasesArr != null) {
                parseStringList(aliasesArr, attr.aliases, false);
            }
            Object warNounsArr = JsonReflectBridge.optJSONArray(fObj, "warUnitNouns");
            if (warNounsArr != null) {
                parseStringList(warNounsArr, attr.warUnitNouns, true);
            }
            Object merchConvoyArr = JsonReflectBridge.optJSONArray(fObj, "merchantConvoyNouns");
            if (merchConvoyArr != null) {
                parseStringList(merchConvoyArr, attr.merchantConvoyNouns, true);
            }
            Object merchEscortArr = JsonReflectBridge.optJSONArray(fObj, "merchantEscortNouns");
            if (merchEscortArr != null) {
                parseStringList(merchEscortArr, attr.merchantEscortNouns, true);
            }
            Object smugConvoyArr = JsonReflectBridge.optJSONArray(fObj, "smugglerConvoyNouns");
            if (smugConvoyArr != null) {
                parseStringList(smugConvoyArr, attr.smugglerConvoyNouns, true);
            }
            Object smugEscortArr = JsonReflectBridge.optJSONArray(fObj, "smugglerEscortNouns");
            if (smugEscortArr != null) {
                parseStringList(smugEscortArr, attr.smugglerEscortNouns, true);
            }
            Object scavConvoyArr = JsonReflectBridge.optJSONArray(fObj, "scavengerConvoyNouns");
            if (scavConvoyArr != null) {
                parseStringList(scavConvoyArr, attr.scavengerConvoyNouns, true);
            }
            Object scavEscortArr = JsonReflectBridge.optJSONArray(fObj, "scavengerEscortNouns");
            if (scavEscortArr != null) {
                parseStringList(scavEscortArr, attr.scavengerEscortNouns, true);
            }

            Object warPrefObj = JsonReflectBridge.optJSONObject(fObj, "warFleetPrefixes");
            if (warPrefObj != null) {
                parseArchetypePrefixMap(warPrefObj, attr.warFleetPrefixes);
            }
            Object merchPrefObj = JsonReflectBridge.optJSONObject(fObj, "merchantFleetPrefixes");
            if (merchPrefObj != null) {
                parseArchetypePrefixMap(merchPrefObj, attr.merchantFleetPrefixes);
            }
            Object smugPrefObj = JsonReflectBridge.optJSONObject(fObj, "smugglerFleetPrefixes");
            if (smugPrefObj != null) {
                parseArchetypePrefixMap(smugPrefObj, attr.smugglerFleetPrefixes);
            }
            Object scavPrefObj = JsonReflectBridge.optJSONObject(fObj, "scavengerFleetPrefixes");
            if (scavPrefObj != null) {
                parseArchetypePrefixMap(scavPrefObj, attr.scavengerFleetPrefixes);
            }

            registerFaction(normKey, attr);
        }
    }

    private static void parseStringList(Object jsonArr, List<String> target, boolean clearFirst) throws Throwable {
        if (clearFirst) target.clear();
        int len = JsonReflectBridge.arrayLength(jsonArr);
        for (int i = 0; i < len; i++) {
            String s = JsonReflectBridge.arrayOptString(jsonArr, i, "");
            if (s != null && !s.trim().isEmpty() && !target.contains(s.trim())) {
                target.add(s.trim());
            }
        }
    }

    private static void parseArchetypePrefixMap(Object jsonObj, Map<DivisionArchetype, String> target) throws Throwable {
        Object namesArr = JsonReflectBridge.names(jsonObj);
        if (namesArr == null) return;
        int len = JsonReflectBridge.arrayLength(namesArr);
        for (int i = 0; i < len; i++) {
            String key = JsonReflectBridge.arrayOptString(namesArr, i, "");
            if (key == null || key.isEmpty() || key.startsWith("#")) continue;
            String val = JsonReflectBridge.optString(jsonObj, key, "");
            if (val == null || val.trim().isEmpty()) continue;
            try {
                DivisionArchetype arch = DivisionArchetype.valueOf(DivisionArchetype.resolveLegacyName(key.trim().toUpperCase(Locale.ROOT)));
                target.put(arch, val.trim());
            } catch (IllegalArgumentException ignored) {
            }
        }
    }
}
