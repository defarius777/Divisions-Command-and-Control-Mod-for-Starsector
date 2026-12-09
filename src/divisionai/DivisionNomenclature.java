package divisionai;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.campaign.CampaignFleetAPI;
import com.fs.starfarer.api.campaign.FactionAPI;
import com.fs.starfarer.api.campaign.SectorAPI;
import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.api.combat.ShipHullSpecAPI;
import com.fs.starfarer.api.fleet.FleetMemberAPI;
import divisionai.DivisionModel.DivisionArchetype;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Multi-faction nomenclature system and player division naming customization.
 *
 * Faction Nomenclature Categories:
 *  - HUMAN_NAVAL:
 *      Standard Naval divisions (Battle Division, Carrier Division, Cruiser Division,
 *      Destroyer Division, Frigate Division, Phase Division, Service Group).
 *  - POST_AI_WAR (remnant):
 *      OTC Commander is "ORDO COGITATOR/MASTER".
 *      Because autonomous Remnant tactical systems broadcast no human unit echelon IFF, C2 assigns
 *      numbered OpFor hull-class designations ("OpFor BB Div 1", "OpFor CA Div 1", "OpFor DD Div 1", etc.).
 *  - THREAT_SWARM (threat):
 *      OTC Commander is "INTERDICTORATE PROACT: UNFABRICATE" (per rules.csv Threat comm-link).
 *      Per descriptions.csv ("no fixed designation, no identity... defined by function alone"),
 *      divisions use canonical Threat functional designations (Standoff Unit Type 300, Hive Unit Type 350,
 *      Overseer Unit Type 250, Assault Unit Type 200, Skirmish Unit Type 100, Fabricator Unit Type 450,
 *      Reclamation Swarm) with archaic Domain comm/infosec telemetry cycling.
 *  - ABYSSAL_ERROR (dweller, omega):
 *      "ERROR" everywhere (OTC Commander, division names, intent readouts, and campaign tooltips).
 */
public final class DivisionNomenclature {

    private static final String PERSISTENT_PLAYER_NAMING_KEY = "divisionai_player_naming_v1";
    public static final String PERSISTENT_PLAYER_FACTION_NAMING_KEY = "divisionai_player_faction_naming_v1";

    private static PlayerNamingConfig inMemoryPlayerNamingFallback = new PlayerNamingConfig();
    private static PlayerNamingConfig inMemoryAppliedPlayerFactionNaming = null;

    public static final String POST_AI_WAR_OTC_TITLE = "ORDO COGITATOR/MASTER";
    public static final String POST_AI_WAR_LEGACY_DIVISION_NAME = "Undesignated Division";
    public static final String POST_AI_WAR_DIVISION_PREFIX = "OpFor";
    public static final String THREAT_OTC_TITLE = "INTERDICTORATE PROACT: UNFABRICATE";
    public static final String MESS_OTC_TITLE = "Mess Swarm";
    public static final String ABYSSAL_ERROR_TEXT = "ERROR";
    public static final String DEFAULT_VOIDSTRIKE_TERM = "Voidstrike";
    public static final String DEFAULT_FACTION_VOIDSTRIKE_TERM = "Space Strike";
    /** Minimum Threat division name hold duration in tenths of a second (`50` = `5.0s`). */
    public static final int THREAT_NAME_MIN_TENTHS = 50;
    /** Maximum Threat division name hold duration in tenths of a second (`300` = `30.0s`). */
    public static final int THREAT_NAME_MAX_TENTHS = 300;
    /** Number of distinct Threat corrupted/functional name frames (`0..5`). */
    public static final int THREAT_NAME_FRAME_COUNT = 6;

    /**
     * Origin-specific Convergence OTC header pair ({@code "<PREFIX>/<JITTER_WORD>"}) so non-Tri-Tachyon
     * synthetic/transcendent minds do not display Tri-Tachyon's Remnant-specific {@code ORDO COGITATOR/MASTER}.
     */
    public enum ConvergenceOrigin {
        REMNANT_COGITATOR("ORDO COGITATOR/", "MASTER"),
        DERELICT_WARDEN("DERELICT COMMAND/", "WARDEN"),
        OMEGA_NEXUS("OMEGA NEXUS/", "PRIME"),
        THREAT_PROACT("INTERDICTORATE PROACT/", "UNFABRICATE"),
        DUSTKEEPER_WARMIND("WARMIND NETWORK/", "ANNEX"),
        PHASE_CONCORD("PHASE CONCORD/", "PRIME"),
        AURORAN_SYNCORE("AUTOMATA SYNCORE/", "PRIME"),
        EXOTECH_PROCESSOR("EXOTECH PROCESSOR/", "PRIME"),
        HEL_ARCHDAEMON("HEL NETWORK/", "ARCHDAEMON"),
        ROSENRITTER_CORE("SILBERHERZ/", "CONTROL"),
        ABYSSAL_LOCUS("ABYSSAL NEXUS/", "LOCUS"),
        NEURAL_IMPRINT("NEURAL NEXUS/", "PRIME"),
        GENERIC_CONVERGENCE("CONVERGENCE NEXUS/", "MASTER");

        public final String prefixWithSlash;
        public final String jitterWord;

        ConvergenceOrigin(String prefixWithSlash, String jitterWord) {
            this.prefixWithSlash = prefixWithSlash;
            this.jitterWord = jitterWord;
        }

        public String fullHeaderPrefix() {
            return prefixWithSlash + jitterWord;
        }
    }

    public static ConvergenceOrigin resolveConvergenceOrigin(
            com.fs.starfarer.api.characters.PersonAPI person,
            FleetMemberAPI member,
            ShipAPI ship,
            DivisionModel.BattleGroupState group) {
        String coreId = (person != null && person.getAICoreId() != null)
                ? person.getAICoreId().trim().toLowerCase(Locale.ROOT)
                : "";
        String personFaction = (person != null && person.getFaction() != null && person.getFaction().getId() != null)
                ? person.getFaction().getId().trim().toLowerCase(Locale.ROOT)
                : "";
        String personId = (person != null && person.getId() != null)
                ? person.getId().trim().toLowerCase(Locale.ROOT)
                : "";
        String portrait = (person != null && person.getPortraitSprite() != null)
                ? person.getPortraitSprite().trim().toLowerCase(Locale.ROOT)
                : "";
        String groupFaction = (group != null && group.factionId != null)
                ? group.factionId.trim().toLowerCase(Locale.ROOT)
                : "";
        String rankPost = "";
        if (person != null) {
            String r = person.getRankId() != null ? person.getRankId() : "";
            String p = person.getPostId() != null ? person.getPostId() : "";
            rankPost = (r + " " + p).toLowerCase(Locale.ROOT);
        }

        java.util.Collection<String> hullMods = null;
        String hullId = "";
        String hullManufacturer = "";
        try {
            if (member != null && member.getVariant() != null) {
                hullMods = member.getVariant().getHullMods();
            } else if (ship != null && ship.getVariant() != null) {
                hullMods = ship.getVariant().getHullMods();
            }
        } catch (Throwable ignored) {
        }
        try {
            com.fs.starfarer.api.combat.ShipHullSpecAPI hSpec = null;
            if (member != null && member.getHullSpec() != null) {
                hSpec = member.getHullSpec();
            } else if (ship != null && ship.getHullSpec() != null) {
                hSpec = ship.getHullSpec();
            }
            if (hSpec != null) {
                if (hSpec.getHullId() != null) hullId = hSpec.getHullId().trim().toLowerCase(Locale.ROOT);
                if (hSpec.getManufacturer() != null) hullManufacturer = hSpec.getManufacturer().trim().toLowerCase(Locale.ROOT);
            }
        } catch (Throwable ignored) {
        }

        // 1. Threat Swarm
        if ("threat".equals(groupFaction) || "threat".equals(personFaction)
                || (group != null && group.nomenclatureCategory == NomenclatureCategory.THREAT_SWARM)) {
            return ConvergenceOrigin.THREAT_PROACT;
        }

        // 2. Omega / Tesseract
        if ("omega_core".equals(coreId) || coreId.startsWith("omega_core")
                || "jdp_omega_core".equals(coreId)
                || "omega".equals(personFaction) || "omega".equals(groupFaction)) {
            return ConvergenceOrigin.OMEGA_NEXUS;
        }

        // 3. Secrets of the Frontier — Sierra / Project SIREN / Eidolon Phase Concord
        if (coreId.startsWith("sotf_sierra") || coreId.startsWith("sotf_projectsiren")
                || "sotf_sierra_faction".equals(personFaction)
                || personId.startsWith("sotf_sierra") || personId.startsWith("sotf_eidolon")
                || rankPost.contains("sotf_post_sierra") || rankPost.contains("sotf_post_eidolon")
                || hasAnyHullMod(hullMods, "sotf_sierrasconcord", "sotf_sirensconcord", "sotf_eidolonsconcord")) {
            return ConvergenceOrigin.PHASE_CONCORD;
        }

        // 4. Secrets of the Frontier — Dustkeeper Contingency Warminds (Annex, Barrow, Seraph, Courser, Haven)
        if (personFaction.startsWith("sotf_dustkeepers")
                || groupFaction.startsWith("sotf_dustkeepers")
                || coreId.startsWith("sotf_ichip_")
                || personId.startsWith("sotf_barrow") || personId.startsWith("sotf_seraph")
                || personId.startsWith("sotf_courser") || personId.startsWith("sotf_haven")
                || portrait.contains("sotf_dustkeepers") || portrait.contains("/barrow")
                || portrait.contains("/courser") || portrait.contains("/haven")) {
            return ConvergenceOrigin.DUSTKEEPER_WARMIND;
        }

        // 5. United Aurora Federation — Automata Neuko / Supercap Syncore
        if (coreId.startsWith("uaf_") || "uaf".equals(personFaction)
                || portrait.contains("uaf_neuko")
                || hasAnyHullMod(hullMods, "uaf_supercap_core_slv", "uaf_supercap_core_novaeria")) {
            return ConvergenceOrigin.AURORAN_SYNCORE;
        }

        // 6. Tahlan Shipworks — Legio Archdaemon & Rosenritter Silberherz
        if ("tahlan_archdaemoncore".equals(coreId) || portrait.contains("tahlan_archdaemon")) {
            return ConvergenceOrigin.HEL_ARCHDAEMON;
        }
        if (hasAnyHullMod(hullMods, "tahlan_silberherz")) {
            return ConvergenceOrigin.ROSENRITTER_CORE;
        }

        // 7. Random Assortment of Things — Exotech vs Abyssal vs Neural
        if ("rat_exo_processor".equals(coreId)) {
            return ConvergenceOrigin.EXOTECH_PROCESSOR;
        }
        if ("rat_chronos_core".equals(coreId) || "rat_cosmos_core".equals(coreId)
                || "rat_seraph_core".equals(coreId) || "rat_primordial_core".equals(coreId)
                || "zea_dusk_boss_core".equals(coreId) || "zea_dawn_boss_core".equals(coreId)
                || "sms_amorphous_pseudocore".equals(coreId) || "sms_amorphous_core".equals(coreId)
                || "dweller".equals(personFaction) || "dweller".equals(groupFaction)) {
            return ConvergenceOrigin.ABYSSAL_LOCUS;
        }

        // 8. Uploaded / Neural Imprint Cores (AoTD Project Charon Theta Core, KoL Project Elysia / Elysians, RAT Neuro Core)
        if ("theta_core".equals(coreId)
                || "zea_elysia_boss_core".equals(coreId)
                || "rat_neuro_core".equals(coreId)
                || "zea_elysians".equals(personFaction)
                || "zea_elysians".equals(groupFaction)
                || hullId.startsWith("zea_")
                || hullManufacturer.contains("elysian")) {
            return ConvergenceOrigin.NEURAL_IMPRINT;
        }

        // 9. Domain Explorarium / Old-Guard Derelict Automated Warden (incl. Onslaught Mk.I & Guardian automated dreadnoughts)
        boolean isDerelictHull = hullId.startsWith("onslaught_mk")
                || hullId.startsWith("derelict")
                || "guardian".equals(hullId)
                || "rampart".equals(hullId)
                || "berserker".equals(hullId)
                || "bastillon".equals(hullId)
                || "warden".equals(hullId)
                || "sentry".equals(hullId)
                || "picket".equals(hullId)
                || "defender".equals(hullId);
        if ("derelict".equals(personFaction)
                || "derelict".equals(groupFaction)
                || isDerelictHull
                || hullManufacturer.contains("explorarium")
                || hullManufacturer.contains("domain")) {
            return ConvergenceOrigin.DERELICT_WARDEN;
        }

        // 10. Tri-Tachyon / Remnant Ordo Cogitator (strictly Tri-Tachyon / [REDACTED] Remnant hulls & factions,
        // or headless core-only checks where no non-TT hull is present)
        boolean isRemnantOrTriTachyonHull = hullManufacturer.contains("remnant")
                || hullManufacturer.contains("tri-tachyon")
                || "radiant".equals(hullId)
                || "nova".equals(hullId)
                || "brilliant".equals(hullId)
                || "apex".equals(hullId)
                || "fulgent".equals(hullId)
                || "scintilla".equals(hullId)
                || "glimmer".equals(hullId)
                || "lumen".equals(hullId);
        boolean hasNonRemnantHullContext = !hullId.isEmpty() && !isRemnantOrTriTachyonHull;
        if ("remnant".equals(personFaction) || "tritachyon".equals(personFaction)
                || "remnant".equals(groupFaction) || "tritachyon".equals(groupFaction)
                || isRemnantOrTriTachyonHull
                || (!hasNonRemnantHullContext && ("alpha_core".equals(coreId) || portrait.contains("portrait_ai2")))) {
            return ConvergenceOrigin.REMNANT_COGITATOR;
        }

        // 11. Any other modded Convergence AI core/hullmod or non-Tri-Tachyon flagship running an AI core
        return ConvergenceOrigin.GENERIC_CONVERGENCE;
    }

    private static boolean hasAnyHullMod(java.util.Collection<String> hullMods, String... targets) {
        if (hullMods == null || hullMods.isEmpty() || targets == null) return false;
        for (String hm : hullMods) {
            if (hm == null) continue;
            for (String t : targets) {
                if (t.equalsIgnoreCase(hm)) return true;
            }
        }
        return false;
    }

    public enum NomenclatureCategory {
        HUMAN_NAVAL("Human Naval Standard"),
        POST_AI_WAR("Post-AI War AI (ORDO COGITATOR/MASTER / OpFor [type] Div [number])"),
        DERELICT_EXPLORARIUM("Derelict Explorarium (Domain Legacy IFF / Drone Divisions)"),
        THREAT_SWARM("The Threat (INTERDICTORATE PROACT: UNFABRICATE / Functional Units)"),
        ABYSSAL_ERROR("Abyssal / Otherworldly (ERROR)");

        public final String displayName;

        NomenclatureCategory(String displayName) {
            this.displayName = displayName;
        }
    }

    public enum NumberingStyle {
        ARABIC("Arabic (1, 2)", "Battle Div 1, Battle Div 2."),
        ROMAN("Roman (I, II)", "Battle Div I, Battle Div II."),
        ORDINAL_PREFIX("Ordinal (1st, 2nd)", "1st Battle Div, 2nd Battle Div."),
        PHONETIC("Callsign (Alpha)", "Battle Div Alpha, Battle Div Beta."),
        NONE("None", "Base title only.");

        public final String displayName;
        public final String summary;

        NumberingStyle(String displayName, String summary) {
            this.displayName = displayName;
            this.summary = summary;
        }

        public static NumberingStyle fromId(String id, NumberingStyle fallback) {
            if (id == null) return fallback;
            for (NumberingStyle s : values()) {
                if (s.name().equalsIgnoreCase(id.trim())) {
                    return s;
                }
            }
            return fallback;
        }
    }

    public enum PlayerNamingPreset {
        NAVAL_STANDARD(
                "Naval Standard",
                "Battle Div, Carrier Div, Line Cruiser Div, Destroyer Div, Frigate Div.",
                NomenclatureCategory.HUMAN_NAVAL,
                NumberingStyle.ARABIC,
                "Fleet Command",
                DEFAULT_VOIDSTRIKE_TERM,
                true),
        CLASSIC_NAVAL(
                "Detailed Naval",
                "Battleship Div, Fleet/Light/Escort Carrier Div, Strike Cruiser Div.",
                NomenclatureCategory.HUMAN_NAVAL,
                NumberingStyle.ARABIC,
                "Flag Command",
                "Space Strike",
                true),
        DOMAIN_ARMADA(
                "Domain / Hegemony Armada",
                "Battle Line, Carrier Wing, Cruiser Squadron, Destroyer Flotilla, Picket.",
                NomenclatureCategory.HUMAN_NAVAL,
                NumberingStyle.ROMAN,
                "Armada Command",
                "Space Strike",
                true),
        TRITACHYON_CORPORATE(
                "Tri-Tachyon Corporate",
                "Capital Asset Group, Flight Group, Cruiser Security Unit, Special Phase Unit.",
                NomenclatureCategory.HUMAN_NAVAL,
                NumberingStyle.PHONETIC,
                "Corporate Command",
                "Strike Package",
                true),
        PERSEAN_NAVARCHY(
                "Persean League Navarchy",
                "Battle Phalanx, Carrier Mora, Cruiser Mora, Destroyer Lochos, Frigate Screen.",
                NomenclatureCategory.HUMAN_NAVAL,
                NumberingStyle.ROMAN,
                "Navarch Command",
                "Space Strike",
                true),
        SINDRIAN_GUARD(
                "Sindrian Diktat / Lion's Guard",
                "Guard Battle Line, State Carrier Wing, Guard Cruiser Squadron, Destroyer Flotilla.",
                NomenclatureCategory.HUMAN_NAVAL,
                NumberingStyle.ROMAN,
                "Diktat Command",
                "Space Strike",
                true),
        LUDDIC_ARMADA(
                "Luddic Armada",
                "Armada Battle Line, Carrier Wing, Warden Cruiser Squadron, Vigil Frigate Picket.",
                NomenclatureCategory.HUMAN_NAVAL,
                NumberingStyle.ROMAN,
                "Luddic Command",
                "Space Strike",
                true),
        PIRATE_WOLFPACK(
                "Pirate / Free Captain",
                "Capital Raider Pack, Carrier Raider Group, Cruiser Pack, Frigate Wolfpack.",
                NomenclatureCategory.HUMAN_NAVAL,
                NumberingStyle.ORDINAL_PREFIX,
                "Raider Command",
                "Raider Strike",
                true),
        REMNANT_ORDO(
                "Remnant AI Echelons",
                "Heavy Sub-Ordo, Carrier Sub-Ordo, Cruiser Sub-Ordo, Fragment.",
                NomenclatureCategory.HUMAN_NAVAL,
                NumberingStyle.ROMAN,
                POST_AI_WAR_OTC_TITLE,
                "Sub-Ordo Strike",
                false),
        POST_AI_WAR_UNKNOWN(
                "Post-AI War ('OpFor [type] Div [number]')",
                "OTC is 'ORDO COGITATOR/MASTER'; divisions display 'OpFor BB Div 1', 'OpFor CA Div 1', etc.",
                NomenclatureCategory.POST_AI_WAR,
                NumberingStyle.ARABIC,
                POST_AI_WAR_OTC_TITLE,
                "OpFor Space Strike",
                false),
        THREAT_CORRUPTED(
                "The Threat (Functional Units)",
                "OTC is 'INTERDICTORATE PROACT: UNFABRICATE'; Standoff/Hive/Overseer/Assault/Skirmish Units.",
                NomenclatureCategory.THREAT_SWARM,
                NumberingStyle.NONE,
                THREAT_OTC_TITLE,
                "Attack Swarm",
                false),
        ABYSSAL_ERROR(
                "Abyssal ('ERROR')",
                "OTC and all divisions display 'ERROR'.",
                NomenclatureCategory.ABYSSAL_ERROR,
                NumberingStyle.NONE,
                ABYSSAL_ERROR_TEXT,
                ABYSSAL_ERROR_TEXT,
                false);

        public final String displayName;
        public final String summary;
        public final NomenclatureCategory category;
        public final NumberingStyle defaultNumbering;
        public final String defaultOtcTitle;
        public final String defaultVoidstrikeTerm;
        public final boolean playerSelectable;

        PlayerNamingPreset(
                String displayName,
                String summary,
                NomenclatureCategory category,
                NumberingStyle defaultNumbering,
                String defaultOtcTitle,
                String defaultVoidstrikeTerm,
                boolean playerSelectable) {
            this.displayName = displayName;
            this.summary = summary;
            this.category = category;
            this.defaultNumbering = defaultNumbering;
            this.defaultOtcTitle = defaultOtcTitle;
            this.defaultVoidstrikeTerm = defaultVoidstrikeTerm;
            this.playerSelectable = playerSelectable;
        }

        public static List<PlayerNamingPreset> getPlayerSelectablePresets() {
            java.util.ArrayList<PlayerNamingPreset> list = new java.util.ArrayList<>();
            for (PlayerNamingPreset p : values()) {
                if (p.playerSelectable) {
                    list.add(p);
                }
            }
            return list;
        }

        public static PlayerNamingPreset fromId(String id, PlayerNamingPreset fallback) {
            if (id == null) return fallback;
            for (PlayerNamingPreset p : values()) {
                if (p.name().equalsIgnoreCase(id.trim())) {
                    return p;
                }
            }
            return fallback;
        }
    }

    public static final class PlayerNamingConfig implements Serializable {
        private static final long serialVersionUID = 1L;

        private String presetId = PlayerNamingPreset.NAVAL_STANDARD.name();
        private String numberingStyleId = NumberingStyle.ARABIC.name();
        private String customOtcTitle = "";
        private String customVoidstrikeTerm = "";
        private Map<String, String> customPrefixes = new LinkedHashMap<>();
        private transient Map<String, Object> backingMap = null;

        public PlayerNamingPreset getPreset() {
            PlayerNamingPreset p = PlayerNamingPreset.fromId(presetId, PlayerNamingPreset.NAVAL_STANDARD);
            return (p != null && p.playerSelectable) ? p : PlayerNamingPreset.NAVAL_STANDARD;
        }

        public void setPreset(PlayerNamingPreset preset) {
            if (preset == null || !preset.playerSelectable) preset = PlayerNamingPreset.NAVAL_STANDARD;
            this.presetId = preset.name();
            this.numberingStyleId = preset.defaultNumbering.name();
            syncToBackingMap();
        }

        public NumberingStyle getNumberingStyle() {
            return NumberingStyle.fromId(numberingStyleId, getPreset().defaultNumbering);
        }

        public void setNumberingStyle(NumberingStyle style) {
            if (style != null) {
                this.numberingStyleId = style.name();
                syncToBackingMap();
            }
        }

        public String getCustomOtcTitle() {
            return customOtcTitle != null ? customOtcTitle.trim() : "";
        }

        public void setCustomOtcTitle(String title) {
            this.customOtcTitle = title != null ? title.trim() : "";
            syncToBackingMap();
        }

        public String getCustomVoidstrikeTerm() {
            return customVoidstrikeTerm != null ? customVoidstrikeTerm.trim() : "";
        }

        public void setCustomVoidstrikeTerm(String term) {
            this.customVoidstrikeTerm = term != null ? term.trim() : "";
            syncToBackingMap();
        }

        public String getVoidstrikeTerm() {
            String custom = getCustomVoidstrikeTerm();
            if (!custom.isEmpty()) {
                return custom;
            }
            PlayerNamingPreset preset = getPreset();
            if (preset != null && preset.defaultVoidstrikeTerm != null && !preset.defaultVoidstrikeTerm.isEmpty()) {
                return preset.defaultVoidstrikeTerm;
            }
            return DEFAULT_VOIDSTRIKE_TERM;
        }

        public String getPrefixForArchetype(DivisionArchetype archetype) {
            if (archetype == null) archetype = DivisionArchetype.CRUISER_DIVISION;
            if (customPrefixes != null) {
                String custom = customPrefixes.get(archetype.name());
                if (custom != null && !custom.trim().isEmpty()) {
                    return custom.trim();
                }
            }
            return getDefaultPrefixForPreset(getPreset(), archetype);
        }


        public void setCustomPrefixForArchetype(DivisionArchetype archetype, String prefix) {
            if (archetype == null) return;
            if (customPrefixes == null) {
                customPrefixes = new LinkedHashMap<>();
            }
            if (prefix == null || prefix.trim().isEmpty()) {
                customPrefixes.remove(archetype.name());
            } else {
                customPrefixes.put(archetype.name(), prefix.trim());
            }
            syncToBackingMap();
        }

        public void clearCustomPrefixes() {
            if (customPrefixes != null) {
                customPrefixes.clear();
            }
            customOtcTitle = "";
            customVoidstrikeTerm = "";
            syncToBackingMap();
        }

        public PlayerNamingConfig copy() {
            PlayerNamingConfig cp = new PlayerNamingConfig();
            cp.presetId = this.presetId;
            cp.numberingStyleId = this.numberingStyleId;
            cp.customOtcTitle = this.customOtcTitle;
            cp.customVoidstrikeTerm = this.customVoidstrikeTerm;
            if (this.customPrefixes != null) {
                cp.customPrefixes.putAll(this.customPrefixes);
            }
            return cp;
        }

        public Map<String, Object> toPlainMap() {
            Map<String, Object> map = new HashMap<>();
            writeFieldsToMap(map);
            return map;
        }

        private void writeFieldsToMap(Map<String, Object> map) {
            if (map == null) return;
            map.put("presetId", presetId != null ? presetId : PlayerNamingPreset.NAVAL_STANDARD.name());
            map.put("numberingStyleId", numberingStyleId != null ? numberingStyleId : NumberingStyle.ARABIC.name());
            map.put("customOtcTitle", customOtcTitle != null ? customOtcTitle : "");
            map.put("customVoidstrikeTerm", customVoidstrikeTerm != null ? customVoidstrikeTerm : "");
            Map<String, String> prefs = new HashMap<>();
            if (customPrefixes != null) {
                prefs.putAll(customPrefixes);
            }
            map.put("customPrefixes", prefs);
        }

        private void syncToBackingMap() {
            if (backingMap != null) {
                writeFieldsToMap(backingMap);
            }
        }

        @SuppressWarnings("unchecked")
        public static PlayerNamingConfig fromPlainMap(Map<String, Object> map) {
            PlayerNamingConfig cfg = new PlayerNamingConfig();
            if (map == null) return cfg;
            Object pid = map.get("presetId");
            if (pid instanceof String) cfg.presetId = (String) pid;
            Object nid = map.get("numberingStyleId");
            if (nid instanceof String) cfg.numberingStyleId = (String) nid;
            Object otc = map.get("customOtcTitle");
            if (otc instanceof String) cfg.customOtcTitle = (String) otc;
            Object vst = map.get("customVoidstrikeTerm");
            if (vst instanceof String) cfg.customVoidstrikeTerm = (String) vst;
            Object prefs = map.get("customPrefixes");
            if (prefs instanceof Map) {
                for (Map.Entry<?, ?> e : ((Map<?, ?>) prefs).entrySet()) {
                    if (e.getKey() instanceof String && e.getValue() instanceof String) {
                        cfg.customPrefixes.put((String) e.getKey(), (String) e.getValue());
                    }
                }
            }
            cfg.backingMap = map;
            return cfg;
        }

        /**
         * XStream legacy-save migration hook: if an older save serialized a PlayerNamingConfig
         * instance directly into SectorAPI.getPersistentData(), immediately resolve it to a plain
         * JDK Map<String, Object> during XML unmarshalling.
         */
        private Object readResolve() {
            return toPlainMap();
        }
    }

    private DivisionNomenclature() {
    }

    private static Object cachedPlayerNamingRawRef = null;
    private static PlayerNamingConfig cachedPlayerNamingConfig = null;

    @SuppressWarnings("unchecked")
    public static PlayerNamingConfig getPlayerNamingConfig() {
        SectorAPI sector = Global.getSector();
        if (sector == null || sector.getPersistentData() == null) {
            return inMemoryPlayerNamingFallback;
        }
        Map<String, Object> data = sector.getPersistentData();
        Object raw = data.get(PERSISTENT_PLAYER_NAMING_KEY);
        if (raw instanceof Map) {
            if (raw == cachedPlayerNamingRawRef && cachedPlayerNamingConfig != null) {
                return cachedPlayerNamingConfig;
            }
            PlayerNamingConfig cfg = PlayerNamingConfig.fromPlainMap((Map<String, Object>) raw);
            cachedPlayerNamingRawRef = raw;
            cachedPlayerNamingConfig = cfg;
            return cfg;
        }
        if (raw instanceof PlayerNamingConfig) {
            PlayerNamingConfig legacy = (PlayerNamingConfig) raw;
            Map<String, Object> plain = legacy.toPlainMap();
            data.put(PERSISTENT_PLAYER_NAMING_KEY, plain);
            legacy.backingMap = plain;
            cachedPlayerNamingRawRef = plain;
            cachedPlayerNamingConfig = legacy;
            return legacy;
        }
        PlayerNamingConfig fresh = new PlayerNamingConfig();
        Map<String, Object> plain = fresh.toPlainMap();
        fresh.backingMap = plain;
        data.put(PERSISTENT_PLAYER_NAMING_KEY, plain);
        cachedPlayerNamingRawRef = plain;
        cachedPlayerNamingConfig = fresh;
        return fresh;
    }

    /**
     * Copies the player's current Fleet Nomenclature (preset, numbering style, and custom prefixes)
     * to the player's personal faction ("player") for autonomous colony fleets.
     */
    public static PlayerNamingConfig applyPlayerNamingConfigToPersonalFaction() {
        PlayerNamingConfig snapshot = getPlayerNamingConfig().copy();
        inMemoryAppliedPlayerFactionNaming = snapshot;
        SectorAPI sector = Global.getSector();
        if (sector != null && sector.getPersistentData() != null) {
            Map<String, Object> plain = snapshot.toPlainMap();
            snapshot.backingMap = plain;
            sector.getPersistentData().put(PERSISTENT_PLAYER_FACTION_NAMING_KEY, plain);
        }
        return snapshot;
    }

    @SuppressWarnings("unchecked")
    public static PlayerNamingConfig getAppliedPlayerFactionNamingConfig() {
        SectorAPI sector = Global.getSector();
        if (sector != null && sector.getPersistentData() != null) {
            Map<String, Object> data = sector.getPersistentData();
            Object raw = data.get(PERSISTENT_PLAYER_FACTION_NAMING_KEY);
            if (raw instanceof Map) {
                return PlayerNamingConfig.fromPlainMap((Map<String, Object>) raw);
            }
            if (raw instanceof PlayerNamingConfig) {
                PlayerNamingConfig legacy = (PlayerNamingConfig) raw;
                Map<String, Object> plain = legacy.toPlainMap();
                data.put(PERSISTENT_PLAYER_FACTION_NAMING_KEY, plain);
                legacy.backingMap = plain;
                return legacy;
            }
        }
        return inMemoryAppliedPlayerFactionNaming;
    }

    public static void sanitizePersistentNamingData(SectorAPI sector) {
        if (sector == null || sector.getPersistentData() == null) return;
        Map<String, Object> data = sector.getPersistentData();
        Object raw1 = data.get(PERSISTENT_PLAYER_NAMING_KEY);
        if (raw1 instanceof PlayerNamingConfig) {
            data.put(PERSISTENT_PLAYER_NAMING_KEY, ((PlayerNamingConfig) raw1).toPlainMap());
        }
        Object raw2 = data.get(PERSISTENT_PLAYER_FACTION_NAMING_KEY);
        if (raw2 instanceof PlayerNamingConfig) {
            data.put(PERSISTENT_PLAYER_FACTION_NAMING_KEY, ((PlayerNamingConfig) raw2).toPlainMap());
        }
    }


    public static void clearAppliedPlayerFactionNamingConfigForTests() {
        inMemoryAppliedPlayerFactionNaming = null;
        SectorAPI sector = Global.getSector();
        if (sector != null && sector.getPersistentData() != null) {
            sector.getPersistentData().remove(PERSISTENT_PLAYER_FACTION_NAMING_KEY);
        }
    }

    public static NomenclatureCategory getPlayerNomenclatureCategory() {
        PermanentDivisionManager.MissionScenarioBundle bundle = PermanentDivisionManager.resolveActiveMissionScenario();
        if (bundle != null && bundle.playerNomenclature != null) {
            return bundle.playerNomenclature;
        }
        return getPlayerNamingConfig().getPreset().category;
    }

    /**
     * Resolves the nomenclature category for a faction ID string.
     */
    public static NomenclatureCategory resolveCategoryForFactionId(String factionId) {
        if (factionId == null) return NomenclatureCategory.HUMAN_NAVAL;
        FactionLibrary.FactionAttributes attrs = FactionLibrary.getAttributesForFaction(factionId);
        if (attrs != null && attrs.nomenclatureCategory != null) {
            return attrs.nomenclatureCategory;
        }
        return NomenclatureCategory.HUMAN_NAVAL;
    }

    /**
     * Resolves the nomenclature category for a campaign fleet (inspecting both faction ID
     * and member hull tags so special encounter fleets using neutral faction are properly classified).
     */
    public static NomenclatureCategory resolveCategoryForCampaignFleet(CampaignFleetAPI fleet) {
        if (fleet == null) return NomenclatureCategory.HUMAN_NAVAL;
        if (fleet.isPlayerFleet()) {
            return getPlayerNomenclatureCategory();
        }
        FactionAPI faction = fleet.getFaction();
        String fId = (faction != null && faction.getId() != null) ? faction.getId().trim() : null;
        if ("player".equalsIgnoreCase(fId)) {
            PlayerNamingConfig applied = getAppliedPlayerFactionNamingConfig();
            return applied != null ? applied.getPreset().category : getPlayerNomenclatureCategory();
        }
        if (fId != null) {
            NomenclatureCategory byFaction = resolveCategoryForFactionId(fId);
            if (byFaction != NomenclatureCategory.HUMAN_NAVAL) {
                return byFaction;
            }
        }
        if (fleet.getFleetData() != null && isNeutralOrUnknownFactionId(fId)) {
            List<FleetMemberAPI> members = fleet.getFleetData().getMembersListCopy();
            return resolveCategoryForFleetMembers(members, fId);
        }
        return NomenclatureCategory.HUMAN_NAVAL;
    }

    private static boolean isNeutralOrUnknownFactionId(String factionId) {
        if (factionId == null) return true;
        String id = factionId.trim().toLowerCase(Locale.ROOT);
        return id.isEmpty() || "neutral".equals(id) || "unknown".equals(id);
    }

    public static NomenclatureCategory resolveCategoryForFleetMembers(
            Collection<FleetMemberAPI> members,
            String factionIdHint) {
        if ("player".equalsIgnoreCase(factionIdHint)) {
            PlayerNamingConfig applied = getAppliedPlayerFactionNamingConfig();
            return applied != null ? applied.getPreset().category : getPlayerNomenclatureCategory();
        }
        NomenclatureCategory byFaction = resolveCategoryForFactionId(factionIdHint);
        if (byFaction != NomenclatureCategory.HUMAN_NAVAL) {
            return byFaction;
        }
        if (!isNeutralOrUnknownFactionId(factionIdHint)) {
            return NomenclatureCategory.HUMAN_NAVAL;
        }
        if (members == null || members.isEmpty()) {
            return NomenclatureCategory.HUMAN_NAVAL;
        }
        List<ShipHullSpecAPI> specs = new ArrayList<>();
        for (FleetMemberAPI m : members) {
            if (m != null && !m.isFighterWing()) specs.add(m.getHullSpec());
        }
        return resolveCategoryFromHullSpecs(specs);
    }

    public static NomenclatureCategory resolveCategoryForCombatShips(
            Collection<ShipAPI> ships,
            String factionIdHint,
            boolean isPlayerBattleGroup) {
        if (isPlayerBattleGroup) {
            return getPlayerNomenclatureCategory();
        }
        if ("player".equalsIgnoreCase(factionIdHint)) {
            PlayerNamingConfig applied = getAppliedPlayerFactionNamingConfig();
            return applied != null ? applied.getPreset().category : getPlayerNomenclatureCategory();
        }
        NomenclatureCategory byFaction = resolveCategoryForFactionId(factionIdHint);
        if (byFaction != NomenclatureCategory.HUMAN_NAVAL) {
            return byFaction;
        }
        if (!isNeutralOrUnknownFactionId(factionIdHint)) {
            return NomenclatureCategory.HUMAN_NAVAL;
        }
        if (ships == null || ships.isEmpty()) {
            return NomenclatureCategory.HUMAN_NAVAL;
        }
        List<ShipHullSpecAPI> specs = new ArrayList<>();
        for (ShipAPI s : ships) {
            if (s == null || s.isFighter()) continue;
            if (s.getFleetMember() != null && s.getFleetMember().getFleetData() != null
                    && s.getFleetMember().getFleetData().getFleet() != null) {
                NomenclatureCategory fleetCat = resolveCategoryForCampaignFleet(
                        s.getFleetMember().getFleetData().getFleet());
                if (fleetCat != NomenclatureCategory.HUMAN_NAVAL) {
                    return fleetCat;
                }
            }
            specs.add(s.getHullSpec());
        }
        return resolveCategoryFromHullSpecs(specs);
    }

    private static NomenclatureCategory resolveCategoryFromHullSpecs(List<ShipHullSpecAPI> specs) {
        if (specs == null || specs.isEmpty()) return NomenclatureCategory.HUMAN_NAVAL;
        int dwellerOrOmega = 0;
        int threat = 0;
        int derelict = 0;
        int postAiWar = 0;
        int total = specs.size();
        for (ShipHullSpecAPI spec : specs) {
            if (spec == null) continue;
            NomenclatureCategory hullCat = classifyHullSpec(spec);
            if (hullCat == NomenclatureCategory.ABYSSAL_ERROR) dwellerOrOmega++;
            else if (hullCat == NomenclatureCategory.THREAT_SWARM) threat++;
            else if (hullCat == NomenclatureCategory.DERELICT_EXPLORARIUM) derelict++;
            else if (hullCat == NomenclatureCategory.POST_AI_WAR) postAiWar++;
        }
        if (dwellerOrOmega * 2 >= total) return NomenclatureCategory.ABYSSAL_ERROR;
        if (threat * 2 >= total) return NomenclatureCategory.THREAT_SWARM;
        if (derelict * 2 >= total) return NomenclatureCategory.DERELICT_EXPLORARIUM;
        if (postAiWar * 2 >= total) return NomenclatureCategory.POST_AI_WAR;
        return NomenclatureCategory.HUMAN_NAVAL;
    }

    private static NomenclatureCategory classifyHullSpec(ShipHullSpecAPI spec) {
        if (spec == null) return NomenclatureCategory.HUMAN_NAVAL;
        String hullId = spec.getHullId() != null ? spec.getHullId().toLowerCase(Locale.ROOT) : "";
        Collection<String> tags = spec.getTags();

        if (tags != null) {
            for (String t : tags) {
                if (t == null) continue;
                String tl = t.toLowerCase(Locale.ROOT);
                if ("dweller".equals(tl) || "omega".equals(tl) || "shrouded".equals(tl)) {
                    return NomenclatureCategory.ABYSSAL_ERROR;
                }
                if ("threat".equals(tl)) {
                    return NomenclatureCategory.THREAT_SWARM;
                }
                if ("derelict".equals(tl)) {
                    return NomenclatureCategory.DERELICT_EXPLORARIUM;
                }
                if ("remnant".equals(tl)) {
                    return NomenclatureCategory.POST_AI_WAR;
                }
            }
        }
        if (hullId.startsWith("shrouded_") || "tesseract".equals(hullId) || "facet".equals(hullId) || hullId.startsWith("shard_")) {
            return NomenclatureCategory.ABYSSAL_ERROR;
        }
        if (hullId.endsWith("_unit") || "attack_swarm".equals(hullId)) {
            return NomenclatureCategory.THREAT_SWARM;
        }
        if ("guardian".equals(hullId) || "rampart".equals(hullId) || "berserker".equals(hullId)
                || "bastillon".equals(hullId) || "warden".equals(hullId) || "sentry".equals(hullId)
                || "picket".equals(hullId) || "defender".equals(hullId)) {
            return NomenclatureCategory.DERELICT_EXPLORARIUM;
        }
        if ("radiant".equals(hullId) || "nova".equals(hullId) || "apex".equals(hullId)
                || "brilliant".equals(hullId) || "scintilla".equals(hullId) || "fulgent".equals(hullId)
                || "glimmer".equals(hullId) || "lumen".equals(hullId)) {
            return NomenclatureCategory.POST_AI_WAR;
        }
        return NomenclatureCategory.HUMAN_NAVAL;
    }

    /**
     * Resolves the OTC Commander title for a battle group or faction.
     */
    public static String resolveOtcCommanderTitle(
            NomenclatureCategory category,
            boolean isPlayerGroup,
            boolean isAlliedAiGroup,
            String fallbackTitle) {
        if (category == NomenclatureCategory.ABYSSAL_ERROR) {
            return ABYSSAL_ERROR_TEXT;
        }
        if (category == NomenclatureCategory.THREAT_SWARM) {
            return THREAT_OTC_TITLE;
        }
        if (category == NomenclatureCategory.DERELICT_EXPLORARIUM) {
            return ConvergenceOrigin.DERELICT_WARDEN.fullHeaderPrefix();
        }
        if (category == NomenclatureCategory.POST_AI_WAR) {
            return POST_AI_WAR_OTC_TITLE;
        }
        if (isPlayerGroup) {
            String custom = getPlayerNamingConfig().getCustomOtcTitle();
            if (!custom.isEmpty()) {
                return custom;
            }
            PlayerNamingPreset preset = getPlayerNamingConfig().getPreset();
            if (preset != null && preset.defaultOtcTitle != null && !preset.defaultOtcTitle.isEmpty()) {
                return preset.defaultOtcTitle;
            }
        }
        if (fallbackTitle != null && !fallbackTitle.trim().isEmpty()) {
            String trimmed = fallbackTitle.trim();
            if (!"Player OTC".equalsIgnoreCase(trimmed)
                    && !"Enemy OTC".equalsIgnoreCase(trimmed)
                    && !"OpFor OTC".equalsIgnoreCase(trimmed)
                    && !"Allied OTC".equalsIgnoreCase(trimmed)) {
                return trimmed;
            }
        }
        if (isPlayerGroup) return "Fleet Command";
        if (isAlliedAiGroup) return "Allied Command";
        return "Hostile Command";
    }

    /**
     * Resolves the lore-appropriate Voidstrike / Space Strike term for a faction ID and nomenclature category.
     * Player nomenclature defaults to {@code "Voidstrike"}; conventional NPC navies default to {@code "Space Strike"}.
     */
    public static String resolveVoidstrikeTermForFaction(String factionId, NomenclatureCategory category) {
        if (category == NomenclatureCategory.ABYSSAL_ERROR) {
            return ABYSSAL_ERROR_TEXT;
        }
        if (category == NomenclatureCategory.THREAT_SWARM) {
            return "Attack Swarm";
        }
        if (category == NomenclatureCategory.DERELICT_EXPLORARIUM) {
            return "Drone Strike";
        }
        if ("player".equalsIgnoreCase(factionId)) {
            PlayerNamingConfig applied = getAppliedPlayerFactionNamingConfig();
            return applied != null ? applied.getVoidstrikeTerm() : getPlayerNamingConfig().getVoidstrikeTerm();
        }
        if (factionId != null && !factionId.trim().isEmpty()) {
            FactionLibrary.FactionAttributes attrs = FactionLibrary.getAttributesForFaction(factionId);
            if (attrs != null) {
                String fromLib = attrs.resolveVoidstrikeTerm();
                if (fromLib != null && !fromLib.isEmpty()) {
                    return fromLib;
                }
            }
        }
        if (category == NomenclatureCategory.POST_AI_WAR) {
            return "OpFor Space Strike";
        }
        return DEFAULT_FACTION_VOIDSTRIKE_TERM;
    }

    /**
     * Resolves the active Voidstrike / Space Strike term for a combat {@link DivisionModel.BattleGroupState}.
     */
    public static String resolveVoidstrikeTermForBattleGroup(DivisionModel.BattleGroupState group) {
        if (group == null) {
            return DEFAULT_VOIDSTRIKE_TERM;
        }
        if (group.nomenclatureCategory == NomenclatureCategory.ABYSSAL_ERROR) {
            return ABYSSAL_ERROR_TEXT;
        }
        if (group.nomenclatureCategory == NomenclatureCategory.THREAT_SWARM) {
            return "Attack Swarm";
        }
        if (group.nomenclatureCategory == NomenclatureCategory.DERELICT_EXPLORARIUM) {
            return "Drone Strike";
        }
        boolean isPlayer = (group.side == 0 && !group.isAlliedAi);
        if (isPlayer) {
            return getPlayerNamingConfig().getVoidstrikeTerm();
        }
        String fId = (group.factionId != null) ? group.factionId.trim() : "";
        if (fId.isEmpty()) {
            if (group.nomenclatureCategory == NomenclatureCategory.POST_AI_WAR) {
                return "OpFor Space Strike";
            }
            return DEFAULT_VOIDSTRIKE_TERM;
        }
        return resolveVoidstrikeTermForFaction(fId, group.nomenclatureCategory);
    }

    /**
     * Formats the Warroom / HUD strike wave callsign (e.g. {@code "Voidstrike 1"}, {@code "Space Strike 2"},
     * {@code "Strike Package 1"}, {@code "Attack Swarm 1"}, or {@code "ERROR"}).
     */
    public static String formatVoidstrikeLabel(DivisionModel.BattleGroupState group, int voidstrikeNumber) {
        String term = resolveVoidstrikeTermForBattleGroup(group);
        if (ABYSSAL_ERROR_TEXT.equals(term)
                || (group != null && group.nomenclatureCategory == NomenclatureCategory.ABYSSAL_ERROR)) {
            return ABYSSAL_ERROR_TEXT;
        }
        return term + " " + voidstrikeNumber;
    }

    /**
     * Resolves the faction/culturally appropriate OTC title for any BattleGroupState in combat.
     */
    public static String resolveBattleGroupOtcTitle(DivisionModel.BattleGroupState group) {
        if (group == null) return "Fleet Command";
        if (group.nomenclatureCategory == NomenclatureCategory.ABYSSAL_ERROR) {
            return ABYSSAL_ERROR_TEXT;
        }
        if (group.nomenclatureCategory == NomenclatureCategory.THREAT_SWARM) {
            return THREAT_OTC_TITLE;
        }
        if (group.nomenclatureCategory == NomenclatureCategory.DERELICT_EXPLORARIUM) {
            return ConvergenceOrigin.DERELICT_WARDEN.fullHeaderPrefix();
        }
        if (group.nomenclatureCategory == NomenclatureCategory.POST_AI_WAR) {
            com.fs.starfarer.api.characters.PersonAPI otcPerson =
                    (group.otc != null) ? group.otc.person : null;
            com.fs.starfarer.api.combat.ShipAPI flag = group.activeFleetFlagship;
            com.fs.starfarer.api.fleet.FleetMemberAPI flagMember =
                    (flag != null) ? flag.getFleetMember() : null;
            String grpFac = group.factionId != null ? group.factionId.trim().toLowerCase(Locale.ROOT) : "";
            if ("derelict".equals(grpFac)) {
                return ConvergenceOrigin.DERELICT_WARDEN.fullHeaderPrefix();
            }
            if ("remnant".equals(grpFac)) {
                return POST_AI_WAR_OTC_TITLE;
            }
            return resolveConvergenceOrigin(otcPerson, flagMember, flag, group).fullHeaderPrefix();
        }
        boolean isPlayer = (group.side == 0 && !group.isAlliedAi);
        if (isPlayer) {
            String custom = getPlayerNamingConfig().getCustomOtcTitle();
            if (!custom.isEmpty()) {
                return custom;
            }
            if (group.useConvergence) {
                com.fs.starfarer.api.characters.PersonAPI otcPerson =
                        (group.otc != null) ? group.otc.person : null;
                com.fs.starfarer.api.combat.ShipAPI flag = group.activeFleetFlagship;
                com.fs.starfarer.api.fleet.FleetMemberAPI flagMember =
                        (flag != null) ? flag.getFleetMember() : null;
                return resolveConvergenceOrigin(otcPerson, flagMember, flag, group).fullHeaderPrefix();
            }
            PlayerNamingPreset preset = getPlayerNamingConfig().getPreset();
            if (preset != null && preset.defaultOtcTitle != null && !preset.defaultOtcTitle.isEmpty()) {
                return preset.defaultOtcTitle;
            }
            return "Fleet Command";
        }
        String fId = (group.factionId != null) ? group.factionId.trim().toLowerCase(Locale.ROOT) : "";
        String cmdrName = (group.otc != null && group.otc.commanderName != null) ? group.otc.commanderName.trim() : "";
        boolean hasNamedCmdr = !cmdrName.isEmpty()
                && !"steady".equalsIgnoreCase(cmdrName)
                && !"aggressive".equalsIgnoreCase(cmdrName)
                && !"cautious".equalsIgnoreCase(cmdrName)
                && !"reckless".equalsIgnoreCase(cmdrName)
                && !"timid".equalsIgnoreCase(cmdrName)
                && !"fearless".equalsIgnoreCase(cmdrName)
                && !"Enemy OTC".equalsIgnoreCase(cmdrName)
                && !"Enemy Fleet Command".equalsIgnoreCase(cmdrName)
                && !"OpFor OTC".equalsIgnoreCase(cmdrName)
                && !"Allied OTC".equalsIgnoreCase(cmdrName)
                && !"Allied Fleet Command".equalsIgnoreCase(cmdrName)
                && !"Allied Command".equalsIgnoreCase(cmdrName)
                && !"Hostile Command".equalsIgnoreCase(cmdrName);
        if ("remnant".equals(fId)) {
            return POST_AI_WAR_OTC_TITLE;
        }
        if ("derelict".equals(fId)) {
            return ConvergenceOrigin.DERELICT_WARDEN.fullHeaderPrefix();
        }
        if ("mess".equals(fId) || "mess_remnant".equals(fId)) {
            return MESS_OTC_TITLE;
        }
        if ("threat".equals(fId)) {
            return THREAT_OTC_TITLE;
        }
        if ("dweller".equals(fId) || "omega".equals(fId)) {
            return ABYSSAL_ERROR_TEXT;
        }
        if (group.useConvergence) {
            com.fs.starfarer.api.characters.PersonAPI otcPerson =
                    (group.otc != null) ? group.otc.person : null;
            com.fs.starfarer.api.combat.ShipAPI flag = group.activeFleetFlagship;
            com.fs.starfarer.api.fleet.FleetMemberAPI flagMember =
                    (flag != null) ? flag.getFleetMember() : null;
            return resolveConvergenceOrigin(otcPerson, flagMember, flag, group).fullHeaderPrefix();
        }
        if ("hegemony".equals(fId) || "ironshell".equals(fId)) {
            return "Hegemony Command";
        }
        if ("tritachyon".equals(fId)) {
            return "Tri-Tachyon Command";
        }
        if ("persean".equals(fId) || "persean_league".equals(fId)) {
            return "League Navarchy";
        }
        if ("mayasura".equals(fId) || "mayasuran_guard".equals(fId)) {
            return "Mayasuran Command";
        }
        if ("sindrian_diktat".equals(fId) || "lions_guard".equals(fId)) {
            return "Diktat Command";
        }
        if ("diktat_achilles".equals(fId)) {
            return "Reformer Command";
        }
        if ("luddic_church".equals(fId) || "knights_of_ludd".equals(fId)) {
            return "Luddic Command";
        }
        if ("luddic_path".equals(fId)) {
            return "Pather Command";
        }
        if ("pirates".equals(fId) || "pirate_privateers".equals(fId)) {
            return hasNamedCmdr ? ("Warlord " + cmdrName) : "Pirate Warlord";
        }
        if ("independent".equals(fId) || "mercenary".equals(fId) || "scavengers".equals(fId)) {
            return hasNamedCmdr ? cmdrName : (group.isAlliedAi ? "Allied Command" : "Independent Command");
        }
        // Modded factions (e.g. zea_elysians, uaf, scalartech): derive "<Faction> Command" from the live FactionAPI
        // display name rather than inheriting "Luddic Command" / "Hegemony Command" from a heuristic basePreset!
        if (!fId.isEmpty()) {
            try {
                if (com.fs.starfarer.api.Global.getSector() != null) {
                    com.fs.starfarer.api.campaign.FactionAPI fac = com.fs.starfarer.api.Global.getSector().getFaction(fId);
                    if (fac != null && fac.getDisplayName() != null && !fac.getDisplayName().trim().isEmpty()) {
                        String disp = fac.getDisplayName().trim();
                        if (disp.regionMatches(true, 0, "the ", 0, 4) && disp.length() > 4) {
                            disp = disp.substring(4).trim();
                        }
                        if (disp.endsWith("ians") && disp.length() > 5) {
                            disp = disp.substring(0, disp.length() - 1);
                        }
                        String lowerDisp = disp.toLowerCase(Locale.ROOT);
                        if (lowerDisp.endsWith("command")
                                || lowerDisp.endsWith("authority")
                                || lowerDisp.endsWith("navarchy")
                                || lowerDisp.endsWith("control")
                                || lowerDisp.endsWith("warlord")) {
                            return disp;
                        }
                        return disp + " Command";
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        FactionLibrary.FactionAttributes attrs = FactionLibrary.getAttributesForFaction(fId);
        if (attrs != null && attrs.basePreset != null && attrs.basePreset.defaultOtcTitle != null) {
            return attrs.basePreset.defaultOtcTitle;
        }
        if (hasNamedCmdr) {
            return cmdrName;
        }
        return group.isAlliedAi ? "Allied Command" : "Hostile Command";
    }

    /**
     * Formats a division name for the player fleet according to the player's customized naming scheme.
     */
    public static String formatPlayerDivisionName(DivisionArchetype archetype, int sequenceNumber) {
        return formatDivisionNameWithConfig(getPlayerNamingConfig(), archetype, sequenceNumber);
    }

    public static String formatDivisionNameWithConfig(
            PlayerNamingConfig cfg,
            DivisionArchetype archetype,
            int sequenceNumber) {
        PlayerNamingConfig effectiveCfg = cfg != null ? cfg : getPlayerNamingConfig();
        PlayerNamingPreset preset = effectiveCfg.getPreset();
        if (preset.category == NomenclatureCategory.ABYSSAL_ERROR) {
            return ABYSSAL_ERROR_TEXT;
        }
        if (preset.category == NomenclatureCategory.POST_AI_WAR) {
            return formatPostAiWarOpForDivisionName(archetype, sequenceNumber);
        }
        if (preset.category == NomenclatureCategory.THREAT_SWARM) {
            return formatThreatFrameText(archetype, sequenceNumber, computeInitialThreatFrame(archetype, sequenceNumber));
        }
        String prefix = effectiveCfg.getPrefixForArchetype(archetype);
        return applyNumbering(prefix, sequenceNumber, effectiveCfg.getNumberingStyle());
    }

    /**
     * Returns a canonical numbering bucket key for a DivisionArchetype so sub-archetypes
     * that share a display family (such as FLEET_CARRIER_DIVISION, LIGHT_CARRIER_DIVISION,
     * ESCORT_CARRIER_DIVISION, and CARRIER_GROUP) share a single numbering sequence and
     * never produce duplicate "Carrier Div 1" names in the same fleet or faction table.
     */
    public static String resolvePrefixBucketKey(DivisionArchetype archetype) {
        if (archetype == null) return "FORCE";
        switch (archetype) {
            case BATTLESHIP_DIVISION:
                return "BATTLE";
            case BATTLECRUISER_DIVISION:
                return "BATTLECRUISER";
            case MISSILE_BATTLESHIP_DIVISION:
                return "MISSILE_BATTLESHIP";
            case BATTLECARRIER_DIVISION:
                return "BATTLECARRIER";
            case MEDIUM_BATTLECARRIER_DIVISION:
                return "MEDIUM_BATTLECARRIER";
            case LIGHT_BATTLECARRIER_DIVISION:
                return "LIGHT_BATTLECARRIER";
            case FLEET_CARRIER_DIVISION:
            case LIGHT_CARRIER_DIVISION:
            case ESCORT_CARRIER_DIVISION:
                return "CARRIER";
            case CARRIER_GROUP:
                return "CARRIER_GROUP";
            case MISSILE_CRUISER_DIVISION:
                return "MISSILE_CRUISER";
            case STRIKE_CRUISER_DIVISION:
                return "STRIKE_CRUISER";
            case PHASE_CRUISER_DIVISION:
                return "PHASE_CRUISER";
            case CRUISER_DIVISION:
                return "CRUISER";
            case STRIKE_DESTROYER_DIVISION:
                return "STRIKE_DESTROYER";
            case MISSILE_DESTROYER_DIVISION:
                return "MISSILE_DESTROYER";
            case DESTROYER_DIVISION:
                return "DESTROYER";
            case STRIKE_FRIGATE_DIVISION:
                return "STRIKE_FRIGATE";
            case MISSILE_FRIGATE_DIVISION:
                return "MISSILE_FRIGATE";
            case FRIGATE_DIVISION:
                return "FRIGATE";
            case MISSILE_PHASE_DIVISION:
                return "MISSILE_PHASE";
            case PHASE_DIVISION:
                return "PHASE";
            case SERVICE_GROUP:
                return "SERVICE";
            case FORCE_DIVISION:
                return "FORCE";
            default:
                return archetype.name();
        }
    }

    /**
     * Resolves the numbering bucket key for a player division under the player's active {@link PlayerNamingConfig}.
     * Two archetypes share a numbering sequence if and only if they share the exact same prefix under {@code cfg}
     * (e.g. under Naval Standard, Fleet/Light/Escort Carrier share "Carrier Div", whereas under Detailed Naval
     * "Fleet Carrier Div", "Light Carrier Div", and "Escort Carrier Div" each have their own sequence starting at 1).
     */
    public static String resolvePlayerPrefixBucketKey(PlayerNamingConfig cfg, DivisionArchetype archetype) {
        PlayerNamingConfig effectiveCfg = cfg != null ? cfg : getPlayerNamingConfig();
        DivisionArchetype arch = archetype != null ? archetype : DivisionArchetype.FORCE_DIVISION;
        String prefix = effectiveCfg.getPrefixForArchetype(arch);
        if (prefix == null || prefix.trim().isEmpty()) {
            return resolvePrefixBucketKey(arch);
        }
        return prefix.trim().toUpperCase(Locale.ROOT);
    }

    /**
     * Returns {@code true} if {@code currentName} is an unmodified default division name as per {@code cfg}
     * (character-for-character and case-sensitive). If the player has customized the division's name by even
     * a single character, returns {@code false}.
     */
    public static boolean isDefaultDivisionNameForConfig(
            String currentName,
            DivisionArchetype currentArchetype,
            PlayerNamingConfig cfg) {
        if (currentName == null || currentName.isEmpty()) {
            return true;
        }
        PlayerNamingConfig effectiveCfg = cfg != null ? cfg : getPlayerNamingConfig();
        NomenclatureCategory cat = effectiveCfg.getPreset().category;
        if (cat == NomenclatureCategory.ABYSSAL_ERROR) {
            return ABYSSAL_ERROR_TEXT.equals(currentName);
        }
        if (cat == NomenclatureCategory.POST_AI_WAR) {
            if (POST_AI_WAR_LEGACY_DIVISION_NAME.equals(currentName) || "UNKNOWN".equals(currentName)) {
                return true;
            }
            return currentName.startsWith("OpFor ") && currentName.contains(" Div ");
        }
        if (cat == NomenclatureCategory.THREAT_SWARM) {
            return currentName.contains("UNIT") || currentName.contains("SWARM")
                    || currentName.contains("PROACT") || currentName.contains("ALICIT");
        }
        if (currentArchetype != null) {
            for (int seq = 1; seq <= 99; seq++) {
                if (currentName.equals(formatDivisionNameWithConfig(effectiveCfg, currentArchetype, seq))) {
                    return true;
                }
            }
        }
        for (DivisionArchetype arch : DivisionArchetype.values()) {
            if (arch == currentArchetype) continue;
            for (int seq = 1; seq <= 99; seq++) {
                if (currentName.equals(formatDivisionNameWithConfig(effectiveCfg, arch, seq))) {
                    return true;
                }
            }
        }
        return isRetiredLegacyDefaultDivisionName(currentName);
    }

    private static final String[][] RETIRED_LEGACY_PREFIX_REPLACEMENTS = {
            // Luddic Armada / Knights of Ludd pre-sweep prefixes -> grounded military-first CGR prefixes
            {"Hallowed Bastion", "Armada Battle Line"},
            {"Brimstone Bastion", "Missile Battle Line"},
            {"Ark Carrier Host", "Armada Carrier Wing"},
            {"Ark Convoy Host", "Convoy Carrier Wing"},
            {"Sanctuary Carrier Host", "Sanctuary Carrier Wing"},
            {"Righteous Hammer", "Warden Cruiser Squadron"},
            {"Pillar of Judgment", "Missile Cruiser Squadron"},
            {"Zealot Strike Host", "Strike Cruiser Squadron"},
            {"Sword Flotilla", "Warden Destroyer Flotilla"},
            {"Convoy Sword Flotilla", "Parish Escort Flotilla"},
            {"Slinger Flotilla", "Torpedo Destroyer Flotilla"},
            {"Watchers Picket", "Vigil Frigate Picket"},
            {"Pilgrim Watchers", "Vigil Convoy Picket"},
            {"Shrine Watchers", "Vigil Salvage Picket"},
            {"Censer Missile Picket", "Vigil Missile Picket"},
            {"Penitent Veil", "Auxiliary Phase Picket"},
            {"Duskborne Veil Escort", "Auxiliary Recon Screen"},
            {"Crusader Convoy Guard", "Knight Cruiser Escort"},
            {"Reliquary Escort Flotilla", "Sanctuary Escort Flotilla"},
            {"Pilgrim Convoy", "Parish Supply Convoy"},
            {"Faithful Force", "Vigil Task Group"},
            // Persean Navarchy pre-sweep prefixes
            {"Cataphract Phalanx", "Missile Battle Phalanx"},
            {"Navarch Carrier Group", "Fleet Carrier Mora"},
            {"Light Carrier Lochos", "Light Carrier Mora"},
            {"Escort Carrier Lochos", "Escort Carrier Mora"},
            {"Ballista Mora", "Missile Cruiser Mora"},
            {"Strike Mora", "Strike Cruiser Mora"},
            {"Javelin Lochos", "Torpedo Destroyer Lochos"},
            {"Frigate Peltast", "Frigate Screen"},
            {"Toxotes Missile Peltast", "Missile Frigate Screen"},
            {"Phase Krypteia", "Phase Recon Detachment"},
            {"Supply Hipparchy", "League Supply Convoy"},
            {"League Force", "League Task Group"},
            // Sindrian Guard pre-sweep prefixes
            {"Executor Line", "Guard Battle Line"},
            {"Lion's Wrath Line", "Guard Missile Line"},
            {"Solar Flight Wing", "State Carrier Wing"},
            {"Cruiser Phalanx", "Guard Cruiser Squadron"},
            {"Thunderbolt Phalanx", "Guard Missile Squadron"},
            {"Solar Strike Squadron", "Strike Cruiser Squadron"},
            {"Vanguard Flotilla", "Guard Destroyer Flotilla"},
            {"Breaker Torpedo Flotilla", "Torpedo Destroyer Flotilla"},
            {"Picket Guard", "Guard Frigate Picket"},
            {"Javelin Picket Guard", "Guard Missile Picket"},
            {"Special Guard", "Special Phase Detachment"},
            {"Askonia Supply Train", "Askonia Supply Convoy"},
            {"Sovereign Force", "Guard Task Group"},
            // Tri-Tachyon Corporate pre-sweep prefixes
            {"Stand-Off Capital Group", "Missile Capital Group"},
            {"Astral Flight Group", "Heavy Flight Group"},
            {"Support Flight Group", "Light Flight Group"},
            {"Tactical Flight Group", "Escort Flight Group"},
            {"Integrated Flight Group", "Carrier Asset Group"},
            {"Cruiser Assurance Unit", "Cruiser Security Unit"},
            {"Fast Response Unit", "Strike Cruiser Unit"},
            {"Torpedo Strike Unit", "Torpedo Destroyer Unit"},
            {"Missile Picket Unit", "Missile Frigate Unit"},
            {"Phase Special Affairs", "Special Phase Unit"},
            {"Task Force Asset", "Security Task Group"},
            // Pirate / Free Captain & Domain Armada pre-sweep prefixes
            {"Dreadnought Pack", "Capital Raider Pack"},
            {"Siegebreaker Pack", "Heavy Missile Pack"},
            {"Flattop Pack", "Carrier Raider Group"},
            {"Heavy Raider Pack", "Cruiser Raider Pack"},
            {"Salvo Raider Pack", "Missile Cruiser Pack"},
            {"Outrider Pack", "Strike Cruiser Pack"},
            {"Hunter Pack", "Destroyer Raider Pack"},
            {"Boom-Runner Pack", "Torpedo Destroyer Pack"},
            {"Bottle-Rocket Pack", "Missile Frigate Pack"},
            {"Ghost Pack", "Phase Raider Pack"},
            {"Loot Train", "Prize Supply Convoy"},
            {"Raider Force", "Raider Flotilla"},
            {"Bombard Battle Line", "Missile Battle Line"},
            {"Strike Squadron", "Strike Cruiser Squadron"},
            // Modded faction merchant convoys
            {"Auroran Bakery & Trade Convoy", "Auroran Trade Convoy"},
            {"Imperial Grain & Trade Convoy", "Imperial Trade Convoy"},
            {"Velites Convoy Picket", "Imperial Convoy Picket"},
            {"Speculatores Screen", "Imperial Phase Screen"},
            // Battlecarrier / Aviation Cruiser / Aviation Destroyer nomenclature sweep
            {"Heavy Battlecarrier Div", "Battlecarrier Div"},
            {"Medium Battlecarrier Div", "Aviation Cruiser Div"},
            {"Light Battlecarrier Div", "Aviation Destroyer Div"},
            {"Heavy Battlecarrier Line", "Battlecarrier Line"},
            {"Medium Battlecarrier Squadron", "Aviation Cruiser Squadron"},
            {"Light Battlecarrier Flotilla", "Aviation Destroyer Flotilla"},
            {"Heavy Battlecarrier Asset Group", "Battlecarrier Asset Group"},
            {"Medium Battlecarrier Unit", "Aviation Cruiser Unit"},
            {"Light Battlecarrier Unit", "Aviation Destroyer Unit"},
            {"Heavy Battlecarrier Phalanx", "Battlecarrier Phalanx"},
            {"Medium Battlecarrier Mora", "Aviation Cruiser Mora"},
            {"Light Battlecarrier Lochos", "Aviation Destroyer Lochos"},
            {"Guard Battlecarrier Squadron", "Guard Aviation Cruiser Squadron"},
            {"Guard Battlecarrier Flotilla", "Guard Aviation Destroyer Flotilla"},
            {"Warden Battlecarrier Squadron", "Warden Aviation Cruiser Squadron"},
            {"Warden Battlecarrier Flotilla", "Warden Aviation Destroyer Flotilla"},
            {"Heavy Battlecarrier Pack", "Battlecarrier Raider Pack"},
            {"Medium Battlecarrier Pack", "Aviation Cruiser Pack"},
            {"Light Battlecarrier Pack", "Aviation Destroyer Pack"},
            {"Heavy Battlecarrier Sub-Ordo", "Battlecarrier Sub-Ordo"},
            {"Medium Battlecarrier Sub-Ordo", "Aviation Cruiser Sub-Ordo"},
            {"Light Battlecarrier Fragment", "Aviation Destroyer Fragment"}
    };

    public static boolean isRetiredLegacyDefaultDivisionName(String currentName) {
        if (currentName == null || currentName.trim().isEmpty()) return false;
        return !currentName.equals(migrateLegacyDivisionName(currentName, null));
    }

    private static volatile Map<String, String> legacyDivisionNameMigrationLookup = null;

    private static Map<String, String> getLegacyDivisionNameMigrationLookup() {
        Map<String, String> map = legacyDivisionNameMigrationLookup;
        if (map != null) return map;
        synchronized (DivisionNomenclature.class) {
            if (legacyDivisionNameMigrationLookup != null) {
                return legacyDivisionNameMigrationLookup;
            }
            Map<String, String> built = new HashMap<>(65536);
            NumberingStyle[] styles = NumberingStyle.values();
            for (String[] pair : RETIRED_LEGACY_PREFIX_REPLACEMENTS) {
                String oldP = pair[0];
                String newP = pair[1];
                built.putIfAbsent(oldP, newP);
                for (NumberingStyle style : styles) {
                    if (style == NumberingStyle.NONE) continue;
                    for (int seq = 1; seq <= 99; seq++) {
                        built.putIfAbsent(applyNumbering(oldP, seq, style), applyNumbering(newP, seq, style));
                    }
                }
            }
            for (int seq = 1; seq <= 99; seq++) {
                built.putIfAbsent(
                        applyNumbering("Wolfpack", seq, NumberingStyle.ORDINAL_PREFIX),
                        applyNumbering("Frigate Wolfpack", seq, NumberingStyle.ORDINAL_PREFIX));
            }
            legacyDivisionNameMigrationLookup = built;
            return built;
        }
    }

    /**
     * Migrates unmodified pre-release default division names (both suffix-numbered such as
     * "Hallowed Bastion I" / "Astral Flight Group Alpha" and ordinal-prefixed such as
     * "1st Bottle-Rocket Pack") to their military-first equivalents while leaving any
     * custom player-chosen division name untouched.
     *
     * O(1) constant-time HashMap lookup (replaces 47,520 per-call string allocations on save load).
     */
    public static String migrateLegacyDivisionName(String currentName, DivisionArchetype archetype) {
        if (currentName == null || currentName.isEmpty()) return currentName;
        String trimmed = currentName.trim();
        if (trimmed.isEmpty()) return currentName;
        String migrated = getLegacyDivisionNameMigrationLookup().get(trimmed);
        return migrated != null ? migrated : currentName;
    }

    /**
     * Formats a division name for any NPC faction fleet.
     */
    public static String formatFactionDivisionName(
            String factionId,
            NomenclatureCategory category,
            DivisionArchetype archetype,
            int sequenceNumber) {
        return formatFactionDivisionName(factionId, category, archetype, sequenceNumber, null, 0L);
    }

    /**
     * Formats a division name for an NPC faction fleet, incorporating cultural diversity for
     * Pirates/Independents ("Flotilla", "Fleet", "Warband", "Pack", "Group", "Unit", "Gang", "Division",
     * varied Roman/Arabic/Ordinal numbering, and commander possessive names like
     * "James Vega's 17th Warband" or "Vega's Warband") and Persean League polities.
     */
    public static String formatFactionDivisionName(
            String factionId,
            NomenclatureCategory category,
            DivisionArchetype archetype,
            int sequenceNumber,
            com.fs.starfarer.api.characters.PersonAPI commander,
            long unitSeed) {
        return formatFactionDivisionName(
                factionId,
                category,
                archetype,
                sequenceNumber,
                commander,
                unitSeed,
                FactionLibrary.FleetRoleCategory.WAR_FLEET);
    }

    public static String formatFactionDivisionName(
            String factionId,
            NomenclatureCategory category,
            DivisionArchetype archetype,
            int sequenceNumber,
            com.fs.starfarer.api.characters.PersonAPI commander,
            long unitSeed,
            FactionLibrary.FleetRoleCategory fleetRole) {
        if (category == NomenclatureCategory.ABYSSAL_ERROR) {
            return ABYSSAL_ERROR_TEXT;
        }
        if (category == NomenclatureCategory.POST_AI_WAR) {
            return formatPostAiWarOpForDivisionName(archetype, sequenceNumber);
        }
        if (category == NomenclatureCategory.THREAT_SWARM) {
            return formatThreatFrameText(archetype, sequenceNumber, computeInitialThreatFrame(archetype, sequenceNumber));
        }

        String fId = factionId != null ? factionId.toLowerCase(Locale.ROOT) : "";
        int num = Math.max(1, sequenceNumber);
        FactionLibrary.FleetRoleCategory effRole = fleetRole != null
                ? fleetRole
                : FactionLibrary.FleetRoleCategory.WAR_FLEET;

        if ("player".equals(fId) && !effRole.isNonWarFleet()) {
            PlayerNamingConfig appliedCfg = getAppliedPlayerFactionNamingConfig();
            if (appliedCfg != null) {
                return formatDivisionNameWithConfig(appliedCfg, archetype, num);
            }
        }
        if (category == NomenclatureCategory.DERELICT_EXPLORARIUM
                && (fId.isEmpty() || isNeutralOrUnknownFactionId(fId))) {
            return applyNumbering(getDerelictDroneDivisionPrefix(archetype), num, NumberingStyle.ARABIC);
        }
        long rawSeed = unitSeed != 0L
                ? unitSeed
                : (fId.hashCode() * 6364136223846793005L
                        + num * 1442695040888963407L
                        + (archetype != null ? archetype.ordinal() * 2654435761L : 0L));
        long seed = mixSeed64(rawSeed
                ^ (num * 0x9E3779B97F4A7C15L)
                ^ (archetype != null ? (archetype.ordinal() + 1L) * 0xBF58476D1CE4E5B9L : 0L));

        FactionLibrary.FactionAttributes attrs = FactionLibrary.getAttributesForFaction(fId);
        if (attrs != null) {
            if (attrs.namingStyle == FactionLibrary.FactionNamingStyle.POST_AI_WAR_UNKNOWN) {
                return formatPostAiWarOpForDivisionName(archetype, num);
            }
            if (attrs.namingStyle == FactionLibrary.FactionNamingStyle.THREAT_CORRUPTED) {
                return formatThreatFrameText(archetype, num, computeInitialThreatFrame(archetype, num));
            }
            if (attrs.namingStyle == FactionLibrary.FactionNamingStyle.ABYSSAL_ERROR) {
                return ABYSSAL_ERROR_TEXT;
            }
            if (attrs.namingStyle == FactionLibrary.FactionNamingStyle.CULTURAL_PIRATE_INDIE) {
                return formatPirateOrIndependentDivisionName(fId, archetype, num, commander, seed, effRole, attrs);
            }
            if (attrs.namingStyle == FactionLibrary.FactionNamingStyle.CULTURAL_PERSEAN) {
                return formatPerseanDivisionName(archetype, num, commander, seed, effRole, attrs);
            }

            String prefix = attrs.resolvePrefixFor(archetype, effRole);
            if (!effRole.isNonWarFleet()
                    && archetype == DivisionArchetype.BATTLESHIP_DIVISION
                    && attrs.battleshipDotRoman
                    && ("Battle Div".equals(prefix) || "Battle Div.".equals(prefix))) {
                return "Battle Div. " + toRoman(num);
            }
            NumberingStyle style = (archetype == DivisionArchetype.BATTLESHIP_DIVISION && !effRole.isNonWarFleet() && attrs.battleshipNumbering != null)
                    ? attrs.battleshipNumbering
                    : attrs.defaultNumbering;
            return applyNumbering(prefix, num, style);
        }

        if (isPirateOrIndependentFaction(fId)) {
            return formatPirateOrIndependentDivisionName(fId, archetype, num, commander, seed, effRole, null);
        }
        if (category == NomenclatureCategory.DERELICT_EXPLORARIUM) {
            return applyNumbering(getDerelictDroneDivisionPrefix(archetype), num, NumberingStyle.ARABIC);
        }
        if ("persean".equals(fId) || "persean_league".equals(fId)
                || "mayasura".equals(fId) || "mayasuran_guard".equals(fId)) {
            return formatPerseanDivisionName(archetype, num, commander, seed, effRole, null);
        }

        // Standard Human Naval nomenclature: use Roman numerals for Battle Divisions ("Battle Div. I")
        // or clean Naval Standard elsewhere.
        String prefix = getDefaultPrefixForPreset(PlayerNamingPreset.NAVAL_STANDARD, archetype);
        if (archetype == DivisionArchetype.BATTLESHIP_DIVISION) {
            return "Battle Div. " + toRoman(num);
        }
        return applyNumbering(prefix, num, NumberingStyle.ARABIC);
    }

    private static long mixSeed64(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    private static boolean isPirateOrIndependentFaction(String fId) {
        if (fId == null) return false;
        return "pirates".equals(fId)
                || "pirate_privateers".equals(fId)
                || "jaydeepiracy".equals(fId)
                || "jdp_flowerfish".equals(fId)
                || "hmi_sv".equals(fId)
                || "fang".equals(fId)
                || "independent".equals(fId)
                || "mercenary".equals(fId)
                || "scavengers".equals(fId)
                || "cft".equals(fId)
                || "jyd".equals(fId)
                || "brighton".equals(fId)
                || "hmi_brighton".equals(fId)
                || "luddic_path".equals(fId)
                || "luddenhance".equals(fId);
    }

    private static final String[] PIRATE_INDIE_UNIT_NOUNS = {
            "Flotilla", "Fleet", "Warband", "Pack", "Group", "Unit", "Gang", "Division"
    };

    private static final String[] PERSEAN_UNIT_NOUNS = {
            "Division", "Flotilla", "Squadron", "Group", "Unit", "Fleet", "Phalanx", "Task Group"
    };

    private static String formatPirateOrIndependentDivisionName(
            String factionId,
            DivisionArchetype archetype,
            int num,
            com.fs.starfarer.api.characters.PersonAPI commander,
            long seed,
            FactionLibrary.FleetRoleCategory fleetRole,
            FactionLibrary.FactionAttributes attrs) {

        FactionLibrary.FleetRoleCategory effRole = fleetRole != null
                ? fleetRole
                : FactionLibrary.FleetRoleCategory.WAR_FLEET;
        boolean isCivGroup = (archetype == DivisionArchetype.SERVICE_GROUP);

        List<String> roleNouns = resolveNonWarRoleNouns(attrs, effRole, isCivGroup);

        String noun;
        if (roleNouns != null && !roleNouns.isEmpty()) {
            int rIdx = Math.floorMod((int) (seed ^ (seed >>> 13)), roleNouns.size());
            noun = roleNouns.get(rIdx);
        } else if (effRole.isNonWarFleet() && attrs != null) {
            noun = attrs.resolvePrefixFor(archetype, effRole);
        } else if (attrs != null && attrs.warUnitNouns != null && !attrs.warUnitNouns.isEmpty()) {
            int nounIdx = Math.floorMod((int) (seed ^ (seed >>> 13)), attrs.warUnitNouns.size());
            noun = attrs.warUnitNouns.get(nounIdx);
        } else {
            int nounIdx = Math.floorMod((int) (seed ^ (seed >>> 13)), PIRATE_INDIE_UNIT_NOUNS.length);
            if (!"pirates".equals(factionId) && "Gang".equals(PIRATE_INDIE_UNIT_NOUNS[nounIdx])) {
                if (Math.floorMod((int) (seed >>> 29), 3) != 0) {
                    nounIdx = Math.floorMod(nounIdx + 1, PIRATE_INDIE_UNIT_NOUNS.length);
                }
            }
            noun = PIRATE_INDIE_UNIT_NOUNS[nounIdx];
        }

        boolean includeRole = !effRole.isNonWarFleet() && (Math.floorMod((int) (seed >>> 17), 100) < 70);
        String roleWord = getShortRoleWord(archetype);
        String qualifiedNoun = (includeRole && !noun.startsWith(roleWord) && !"Fleet".equals(noun) && !"Division".equals(noun))
                ? (roleWord + " " + noun)
                : ((includeRole && "Division".equals(noun)) ? (roleWord + " Div") : noun);

        String cmdFirst = null;
        String cmdLast = null;
        if (commander != null && !commander.isDefault() && commander.getName() != null) {
            cmdFirst = commander.getName().getFirst() != null ? commander.getName().getFirst().trim() : "";
            cmdLast = commander.getName().getLast() != null ? commander.getName().getLast().trim() : "";
        }
        boolean hasCommanderName = (cmdFirst != null && !cmdFirst.isEmpty()) || (cmdLast != null && !cmdLast.isEmpty());

        int narcissismRoll = Math.floorMod((int) (seed >>> 19), 100);
        int narcissismThreshold = (attrs != null && attrs.commanderPossessiveChance > 0)
                ? attrs.commanderPossessiveChance
                : ("pirates".equals(factionId) ? 55 : 40);
        if (hasCommanderName && narcissismRoll < narcissismThreshold) {
            String possessive = buildCommanderPossessive(cmdFirst, cmdLast, seed);
            int numStyleRoll = Math.floorMod((int) (seed >>> 27), 100);
            if (numStyleRoll < 42) {
                return possessive + " " + qualifiedNoun;
            } else if (numStyleRoll < 82) {
                return possessive + " " + toOrdinal(num) + " " + noun;
            } else {
                return possessive + " " + toRoman(num) + " " + noun;
            }
        }

        int pattern = Math.floorMod((int) (seed >>> 35), 4);
        switch (pattern) {
            case 0:
                return toRoman(num) + " " + qualifiedNoun;
            case 1:
                return qualifiedNoun + " " + num;
            case 2:
                return toOrdinal(num) + " " + qualifiedNoun;
            case 3:
            default:
                return qualifiedNoun + " " + toRoman(num);
        }
    }

    private static String formatPerseanDivisionName(
            DivisionArchetype archetype,
            int num,
            com.fs.starfarer.api.characters.PersonAPI commander,
            long seed,
            FactionLibrary.FleetRoleCategory fleetRole,
            FactionLibrary.FactionAttributes attrs) {

        FactionLibrary.FleetRoleCategory effRole = fleetRole != null
                ? fleetRole
                : FactionLibrary.FleetRoleCategory.WAR_FLEET;
        boolean isCivGroup = (archetype == DivisionArchetype.SERVICE_GROUP);

        String cmdFirst = null;
        String cmdLast = null;
        if (commander != null && !commander.isDefault() && commander.getName() != null) {
            cmdFirst = commander.getName().getFirst() != null ? commander.getName().getFirst().trim() : "";
            cmdLast = commander.getName().getLast() != null ? commander.getName().getLast().trim() : "";
        }
        boolean hasCommanderName = (cmdLast != null && !cmdLast.isEmpty()) || (cmdFirst != null && !cmdFirst.isEmpty());

        if (effRole.isNonWarFleet()) {
            List<String> roleNouns = resolveNonWarRoleNouns(attrs, effRole, isCivGroup);
            String coreNoun;
            if (roleNouns != null && !roleNouns.isEmpty()) {
                int rIdx = Math.floorMod((int) (seed ^ (seed >>> 11)), roleNouns.size());
                coreNoun = roleNouns.get(rIdx);
            } else if (attrs != null) {
                coreNoun = attrs.resolvePrefixFor(archetype, effRole);
            } else {
                coreNoun = isCivGroup ? "Merchant Flotilla" : "Convoy Escort";
            }

            int narcissismRoll = Math.floorMod((int) (seed >>> 21), 100);
            if (hasCommanderName && narcissismRoll < 20) {
                String owner = (cmdLast != null && !cmdLast.isEmpty()) ? (cmdLast + "'s") : (cmdFirst + "'s");
                return owner + " " + coreNoun;
            }
            int numPattern = Math.floorMod((int) (seed >>> 37), 4);
            switch (numPattern) {
                case 0:
                    return toRoman(num) + " " + coreNoun;
                case 1:
                    return coreNoun + " " + num;
                case 2:
                    return toOrdinal(num) + " " + coreNoun;
                case 3:
                default:
                    return coreNoun + " " + toRoman(num);
            }
        }

        String noun;
        if (attrs != null && attrs.warUnitNouns != null && !attrs.warUnitNouns.isEmpty()) {
            int nounIdx = Math.floorMod((int) (seed ^ (seed >>> 11)), attrs.warUnitNouns.size());
            noun = attrs.warUnitNouns.get(nounIdx);
        } else {
            int nounIdx = Math.floorMod((int) (seed ^ (seed >>> 11)), PERSEAN_UNIT_NOUNS.length);
            noun = PERSEAN_UNIT_NOUNS[nounIdx];
        }

        boolean includeRole = Math.floorMod((int) (seed >>> 17), 100) < 85;
        String roleWord = getShortRoleWord(archetype);
        String coreNoun = (includeRole && !noun.startsWith(roleWord) && !"Fleet".equals(noun))
                ? (roleWord + " " + noun)
                : noun;
        if ("Battle Division".equals(coreNoun) && Math.floorMod((int) (seed >>> 7), 2) == 0) {
            coreNoun = "Battle Div.";
        }

        int narcissismRoll = Math.floorMod((int) (seed >>> 21), 100);
        if (hasCommanderName && narcissismRoll < 15) {
            String owner = (cmdLast != null && !cmdLast.isEmpty()) ? (cmdLast + "'s") : (cmdFirst + "'s");
            if (Math.floorMod((int) (seed >>> 31), 3) == 0) {
                return owner + " " + coreNoun;
            }
            return owner + " " + toOrdinal(num) + " " + coreNoun;
        }

        int numPattern = Math.floorMod((int) (seed >>> 37), 4);
        switch (numPattern) {
            case 0:
                return toRoman(num) + " " + coreNoun;
            case 1:
                return coreNoun + " " + num;
            case 2:
                return toOrdinal(num) + " " + coreNoun;
            case 3:
            default:
                return coreNoun + " " + toRoman(num);
        }
    }

    private static String getShortRoleWord(DivisionArchetype archetype) {
        if (archetype == null) return "Force";
        switch (archetype) {
            case BATTLESHIP_DIVISION:
                return "Battle";
            case BATTLECRUISER_DIVISION:
                return "Battlecruiser";
            case MISSILE_BATTLESHIP_DIVISION:
                return "Missile Battle";
            case BATTLECARRIER_DIVISION:
                return "Battlecarrier";
            case MEDIUM_BATTLECARRIER_DIVISION:
                return "Aviation Cruiser";
            case LIGHT_BATTLECARRIER_DIVISION:
                return "Aviation Destroyer";
            case FLEET_CARRIER_DIVISION:
            case LIGHT_CARRIER_DIVISION:
            case ESCORT_CARRIER_DIVISION:
            case CARRIER_GROUP:
                return "Carrier";
            case MISSILE_CRUISER_DIVISION:
                return "Missile Cruiser";
            case STRIKE_CRUISER_DIVISION:
                return "Strike Cruiser";
            case PHASE_CRUISER_DIVISION:
                return "Phase Cruiser";
            case CRUISER_DIVISION:
                return "Cruiser";
            case STRIKE_DESTROYER_DIVISION:
                return "Strike Destroyer";
            case DESTROYER_DIVISION:
                return "Destroyer";
            case MISSILE_DESTROYER_DIVISION:
                return "Torpedo";
            case STRIKE_FRIGATE_DIVISION:
                return "Strike Frigate";
            case FRIGATE_DIVISION:
                return "Frigate";
            case MISSILE_FRIGATE_DIVISION:
                return "Missile Frigate";
            case MISSILE_PHASE_DIVISION:
                return "Missile Phase";
            case PHASE_DIVISION:
                return "Phase";
            case SERVICE_GROUP:
                return "Supply";
            case FORCE_DIVISION:
            default:
                return "Force";
        }
    }

    private static String buildCommanderPossessive(String first, String last, long seed) {
        boolean hasFirst = first != null && !first.isEmpty();
        boolean hasLast = last != null && !last.isEmpty();
        if (hasFirst && hasLast) {
            int form = Math.floorMod((int) (seed >>> 23), 3);
            if (form == 0) {
                return first + " " + last + "'s";
            } else if (form == 1) {
                return last + "'s";
            } else {
                return first + "'s";
            }
        }
        if (hasLast) return last + "'s";
        return first + "'s";
    }

    /**
     * Resolves the live display name for a division on the Command Window (Tab) or campaign tooltip,
     * applying shifting corrupted text for The Threat fleets, "UNKNOWN" for Post-AI War AI fleets,
     * and "ERROR" for Abyssal/Otherworldly fleets.
     */
    public static String getPostAiWarOpForTypeCode(DivisionArchetype archetype) {
        if (archetype == null) return "TF";
        switch (archetype) {
            case BATTLESHIP_DIVISION:
                return "BB";
            case BATTLECRUISER_DIVISION:
                return "BC";
            case MISSILE_BATTLESHIP_DIVISION:
                return "BBG";
            case BATTLECARRIER_DIVISION:
                return "BCV";
            case MEDIUM_BATTLECARRIER_DIVISION:
                return "CAV";
            case LIGHT_BATTLECARRIER_DIVISION:
                return "DDV";
            case FLEET_CARRIER_DIVISION:
                return "CV";
            case LIGHT_CARRIER_DIVISION:
                return "CVL";
            case ESCORT_CARRIER_DIVISION:
                return "CVE";
            case CARRIER_GROUP:
                return "CVG";
            case CRUISER_DIVISION:
                return "CA";
            case MISSILE_CRUISER_DIVISION:
                return "CG";
            case STRIKE_CRUISER_DIVISION:
                return "CS";
            case PHASE_CRUISER_DIVISION:
                return "CP";
            case DESTROYER_DIVISION:
                return "DD";
            case STRIKE_DESTROYER_DIVISION:
                return "DDS";
            case MISSILE_DESTROYER_DIVISION:
                return "DDG";
            case FRIGATE_DIVISION:
                return "FF";
            case STRIKE_FRIGATE_DIVISION:
                return "FFS";
            case MISSILE_FRIGATE_DIVISION:
                return "FFG";
            case PHASE_DIVISION:
                return "PH";
            case MISSILE_PHASE_DIVISION:
                return "PHG";
            case SERVICE_GROUP:
                return "AUX";
            case FORCE_DIVISION:
            default:
                return "TF";
        }
    }

    public static String getPostAiWarOpForPrefix(DivisionArchetype archetype) {
        return POST_AI_WAR_DIVISION_PREFIX + " " + getPostAiWarOpForTypeCode(archetype) + " Div";
    }

    public static String formatPostAiWarOpForDivisionName(DivisionArchetype archetype, int sequenceNumber) {
        return getPostAiWarOpForPrefix(archetype) + " " + Math.max(1, sequenceNumber);
    }

    public static boolean isLegacyPostAiWarUndesignatedName(String name) {
        if (name == null) return true;
        String t = name.trim();
        return t.isEmpty() || POST_AI_WAR_LEGACY_DIVISION_NAME.equalsIgnoreCase(t) || "UNKNOWN".equalsIgnoreCase(t);
    }

    public static String resolveDynamicDivisionDisplayName(
            NomenclatureCategory category,
            DivisionArchetype archetype,
            int divisionNumber,
            String baseDisplayName) {
        if (category == NomenclatureCategory.ABYSSAL_ERROR) {
            return ABYSSAL_ERROR_TEXT;
        }
        if (category == NomenclatureCategory.POST_AI_WAR) {
            if (!isLegacyPostAiWarUndesignatedName(baseDisplayName)) {
                return baseDisplayName;
            }
            return formatPostAiWarOpForDivisionName(archetype, divisionNumber);
        }
        if (category == NomenclatureCategory.THREAT_SWARM) {
            if (baseDisplayName != null && !baseDisplayName.trim().isEmpty()) {
                return baseDisplayName;
            }
            return formatThreatFrameText(archetype, divisionNumber, computeInitialThreatFrame(archetype, divisionNumber));
        }
        return baseDisplayName != null ? baseDisplayName : "Division " + divisionNumber;
    }

    /**
     * Spec 01 C2-INV-10: Samples a Threat division name hold interval in `[5.0s, 30.0s]` inclusive,
     * quantized in exact `0.1`-second steps (`50..300` tenths of a second).
     */
    public static float sampleThreatNameIntervalSeconds(java.util.Random rng) {
        int span = THREAT_NAME_MAX_TENTHS - THREAT_NAME_MIN_TENTHS + 1; // 251 steps: 50..300 tenths
        int step = (rng != null)
                ? rng.nextInt(span)
                : java.util.concurrent.ThreadLocalRandom.current().nextInt(span);
        return (THREAT_NAME_MIN_TENTHS + step) * 0.1f;
    }

    public static int computeInitialThreatFrame(DivisionArchetype archetype, int divisionNumber) {
        long seed = (Math.max(1, divisionNumber) * 1442695040888963407L)
                + (archetype != null ? (archetype.ordinal() + 1L) * 2654435761L : 0L);
        return Math.floorMod((int) (seed ^ (seed >>> 17)), THREAT_NAME_FRAME_COUNT);
    }

    public static int pickNextDistinctThreatFrame(int currentFrame, java.util.Random rng) {
        int cur = Math.floorMod(currentFrame, THREAT_NAME_FRAME_COUNT);
        int delta = 1 + ((rng != null)
                ? rng.nextInt(THREAT_NAME_FRAME_COUNT - 1)
                : java.util.concurrent.ThreadLocalRandom.current().nextInt(THREAT_NAME_FRAME_COUNT - 1));
        return (cur + delta) % THREAT_NAME_FRAME_COUNT;
    }

    /**
     * Spec 01 C2-INV-10: Advances Threat division name timers for all Threat divisions in {@code battleGroup}
     * strictly when combat simulation time is flowing (`engine != null && !engine.isPaused()`).
     */
    public static void advanceBattleGroupDynamicNomenclature(
            com.fs.starfarer.api.combat.CombatEngineAPI engine,
            DivisionModel.BattleGroupState battleGroup) {
        if (battleGroup == null || battleGroup.divisions == null) return;
        for (int i = 0, n = battleGroup.divisions.size(); i < n; i++) {
            DivisionModel.DivisionState div = battleGroup.divisions.get(i);
            if (div == null) continue;
            NomenclatureCategory cat = div.nomenclatureCategory != null
                    ? div.nomenclatureCategory
                    : battleGroup.nomenclatureCategory;
            advanceCombatDivisionDynamicName(engine, div, cat, null);
        }
    }

    public static String advanceCombatDivisionDynamicName(
            com.fs.starfarer.api.combat.CombatEngineAPI engine,
            DivisionModel.DivisionState div,
            NomenclatureCategory category) {
        return advanceCombatDivisionDynamicName(engine, div, category, null);
    }

    public static String advanceCombatDivisionDynamicName(
            com.fs.starfarer.api.combat.CombatEngineAPI engine,
            DivisionModel.DivisionState div,
            NomenclatureCategory category,
            java.util.Random rng) {
        if (div == null) return "";
        NomenclatureCategory effCat = category != null ? category : div.nomenclatureCategory;
        if (effCat != NomenclatureCategory.THREAT_SWARM) {
            return resolveDynamicDivisionDisplayName(effCat, div.archetype, div.divisionNumber, div.displayName);
        }
        float simNow = (engine != null) ? engine.getTotalElapsedTime(false) : 0f;
        if (div.threatNameFrame < 0 || div.threatNameRemainingSeconds < 0f || Float.isNaN(div.lastThreatNameClockSeconds)) {
            div.threatNameFrame = inferThreatFrameOrDefault(div.displayName, div.archetype, div.divisionNumber);
            div.threatNameRemainingSeconds = sampleThreatNameIntervalSeconds(rng);
            div.lastThreatNameClockSeconds = simNow;
            div.displayName = formatThreatFrameText(div.archetype, div.divisionNumber, div.threatNameFrame);
            return div.displayName;
        }
        // Spec 01 C2-INV-10(B): Timers ONLY progress when battle time is actively flowing (!engine.isPaused())!
        if (engine != null && !engine.isPaused()) {
            float dt = simNow - div.lastThreatNameClockSeconds;
            div.lastThreatNameClockSeconds = simNow;
            if (dt > 0f) {
                div.threatNameRemainingSeconds -= dt;
                if (div.threatNameRemainingSeconds <= 1e-5f) {
                    div.threatNameFrame = pickNextDistinctThreatFrame(div.threatNameFrame, rng);
                    div.threatNameRemainingSeconds = sampleThreatNameIntervalSeconds(rng);
                    div.displayName = formatThreatFrameText(div.archetype, div.divisionNumber, div.threatNameFrame);
                }
            }
        }
        if (div.displayName == null || div.displayName.isEmpty()) {
            div.displayName = formatThreatFrameText(div.archetype, div.divisionNumber, div.threatNameFrame);
        }
        return div.displayName;
    }

    private static int inferThreatFrameOrDefault(String existingName, DivisionArchetype archetype, int divisionNumber) {
        if (existingName != null && !existingName.isEmpty()) {
            for (int f = 0; f < THREAT_NAME_FRAME_COUNT; f++) {
                if (existingName.equals(formatThreatFrameText(archetype, divisionNumber, f))) {
                    return f;
                }
            }
        }
        return computeInitialThreatFrame(archetype, divisionNumber);
    }

    /**
     * Domain legacy IFF transponder code broadcast by Derelict Explorarium automated formations (`IFF:EXP-*`),
     * which modern Persean Sector avionics decode into {@link #getDerelictDroneDivisionPrefix(DivisionArchetype)}.
     */
    public static String getDerelictDomainIffCode(DivisionArchetype archetype) {
        if (archetype == null) return "IFF:EXP-DRN";
        switch (archetype) {
            case BATTLESHIP_DIVISION:
                return "IFF:EXP-BB";
            case BATTLECRUISER_DIVISION:
                return "IFF:EXP-BC";
            case MISSILE_BATTLESHIP_DIVISION:
                return "IFF:EXP-BBG";
            case BATTLECARRIER_DIVISION:
                return "IFF:EXP-BCV";
            case MEDIUM_BATTLECARRIER_DIVISION:
                return "IFF:EXP-CAV";
            case LIGHT_BATTLECARRIER_DIVISION:
                return "IFF:EXP-DDV";
            case FLEET_CARRIER_DIVISION:
            case LIGHT_CARRIER_DIVISION:
            case ESCORT_CARRIER_DIVISION:
            case CARRIER_GROUP:
                return "IFF:EXP-CV";
            case CRUISER_DIVISION:
                return "IFF:EXP-CA";
            case MISSILE_CRUISER_DIVISION:
                return "IFF:EXP-CG";
            case STRIKE_CRUISER_DIVISION:
                return "IFF:EXP-CS";
            case PHASE_CRUISER_DIVISION:
                return "IFF:EXP-CP";
            case DESTROYER_DIVISION:
                return "IFF:EXP-DD";
            case STRIKE_DESTROYER_DIVISION:
                return "IFF:EXP-DDS";
            case MISSILE_DESTROYER_DIVISION:
                return "IFF:EXP-DDG";
            case FRIGATE_DIVISION:
                return "IFF:EXP-FF";
            case STRIKE_FRIGATE_DIVISION:
                return "IFF:EXP-FFS";
            case MISSILE_FRIGATE_DIVISION:
                return "IFF:EXP-FFG";
            case PHASE_DIVISION:
                return "IFF:EXP-FFP";
            case MISSILE_PHASE_DIVISION:
                return "IFF:EXP-FPG";
            case SERVICE_GROUP:
                return "IFF:EXP-AUX";
            case FORCE_DIVISION:
            default:
                return "IFF:EXP-DRN";
        }
    }

    public static String getDerelictDroneDivisionPrefix(DivisionArchetype archetype) {
        if (archetype == null) return "Drone Division";
        switch (archetype) {
            case BATTLESHIP_DIVISION:
                return "Drone Battle Division";
            case BATTLECRUISER_DIVISION:
                return "Drone Battlecruiser Division";
            case MISSILE_BATTLESHIP_DIVISION:
                return "Drone Missile Battle Division";
            case BATTLECARRIER_DIVISION:
                return "Drone Battlecarrier Division";
            case MEDIUM_BATTLECARRIER_DIVISION:
                return "Drone Aviation Cruiser Division";
            case LIGHT_BATTLECARRIER_DIVISION:
                return "Drone Aviation Destroyer Division";
            case FLEET_CARRIER_DIVISION:
            case LIGHT_CARRIER_DIVISION:
            case ESCORT_CARRIER_DIVISION:
            case CARRIER_GROUP:
                return "Drone Carrier Division";
            case CRUISER_DIVISION:
                return "Drone Cruiser Division";
            case MISSILE_CRUISER_DIVISION:
                return "Drone Missile Cruiser Division";
            case STRIKE_CRUISER_DIVISION:
                return "Drone Strike Cruiser Division";
            case PHASE_CRUISER_DIVISION:
                return "Drone Phase Cruiser Division";
            case DESTROYER_DIVISION:
                return "Drone Destroyer Division";
            case STRIKE_DESTROYER_DIVISION:
                return "Drone Strike Destroyer Division";
            case MISSILE_DESTROYER_DIVISION:
                return "Drone Missile Destroyer Division";
            case FRIGATE_DIVISION:
                return "Drone Frigate Division";
            case STRIKE_FRIGATE_DIVISION:
                return "Drone Strike Frigate Division";
            case MISSILE_FRIGATE_DIVISION:
                return "Drone Missile Frigate Division";
            case PHASE_DIVISION:
                return "Drone Phase Division";
            case MISSILE_PHASE_DIVISION:
                return "Drone Missile Phase Division";
            case SERVICE_GROUP:
                return "Drone Survey Group";
            case FORCE_DIVISION:
            default:
                return "Drone Division";
        }
    }

    /**
     * Produces canonical Threat functional unit designations and archaic Domain comm/infosec telemetry
     * faithful to Starsector 0.98a lore (rules.csv lines 30414 & 39741-39765, descriptions.csv lines 337-377,
     * data/hulls/*_unit.ship, and data/variants/*_unit_Type*.variant):
     *  - "Between intercept telemetry and salvage we are forced to conclude that there is no fixed designation,
     *     no identity, to individual swarm elements. They are defined by function alone."
     *  - Ships are designated by function and Domain Type: Standoff Unit (Type 300/301/302), Hive Unit (Type 350),
     *    Overseer Unit (Type 250), Assault Unit (Type 200/201), Skirmish Unit (Type 100/101), Fabricator Unit (Type 450),
     *    and Reclamation / Attack Swarm.
     *  - Comm-link & TriPad telemetry signals: "???? DELUSE", "*** ALICIT REIFICATE ***",
     *    "INTERDICTORATE PROACT: UNFABRICATE", "???? DENYANCE", "INFOSEC ERR".
     */
    public static String formatCorruptedThreatText(
            DivisionArchetype archetype,
            int divisionNumber,
            long timeBucket) {
        if (timeBucket == 0L) {
            return formatThreatFrameText(archetype, divisionNumber, 0);
        }
        long seed = timeBucket * 6364136223846793005L
                + (divisionNumber * 1442695040888963407L)
                + (archetype != null ? archetype.ordinal() * 2654435761L : 0L);
        int frame = Math.floorMod((int) (seed ^ (seed >>> 17)), THREAT_NAME_FRAME_COUNT);
        return formatThreatFrameText(archetype, divisionNumber, frame);
    }

    public static String formatThreatFrameText(
            DivisionArchetype archetype,
            int divisionNumber,
            int frameIndex) {
        String functionalUnit = getThreatBaseWord(archetype);
        String typeTag = getThreatTypeDesignation(archetype);
        int frame = Math.floorMod(frameIndex, THREAT_NAME_FRAME_COUNT);
        switch (frame) {
            case 0:
                return functionalUnit + " // " + typeTag;
            case 1:
                return "???? " + functionalUnit + " ????";
            case 2:
                return "*** ALICIT: " + functionalUnit + " ***";
            case 3:
                return functionalUnit + " // INFOSEC ERR";
            case 4:
                return "PROACT: " + functionalUnit;
            case 5:
            default:
                return "???? DELUSE // " + functionalUnit;
        }
    }

    private static String getThreatBaseWord(DivisionArchetype archetype) {
        if (archetype == null) return "RECLAMATION SWARM";
        switch (archetype) {
            case BATTLESHIP_DIVISION:
            case BATTLECRUISER_DIVISION:
            case MISSILE_BATTLESHIP_DIVISION:
            case BATTLECARRIER_DIVISION:
                return "STANDOFF UNIT";
            case FLEET_CARRIER_DIVISION:
            case LIGHT_CARRIER_DIVISION:
            case ESCORT_CARRIER_DIVISION:
            case CARRIER_GROUP:
                return "HIVE UNIT";
            case CRUISER_DIVISION:
            case MISSILE_CRUISER_DIVISION:
            case MEDIUM_BATTLECARRIER_DIVISION:
            case PHASE_CRUISER_DIVISION:
                return "OVERSEER UNIT";
            case STRIKE_CRUISER_DIVISION:
            case STRIKE_DESTROYER_DIVISION:
            case LIGHT_BATTLECARRIER_DIVISION:
            case DESTROYER_DIVISION:
            case MISSILE_DESTROYER_DIVISION:
                return "ASSAULT UNIT";
            case STRIKE_FRIGATE_DIVISION:
            case FRIGATE_DIVISION:
            case MISSILE_FRIGATE_DIVISION:
            case MISSILE_PHASE_DIVISION:
            case PHASE_DIVISION:
                return "SKIRMISH UNIT";
            case SERVICE_GROUP:
                return "FABRICATOR UNIT";
            case FORCE_DIVISION:
            default:
                return "RECLAMATION SWARM";
        }
    }

    private static String getThreatTypeDesignation(DivisionArchetype archetype) {
        if (archetype == null) return "UNFABRICATE";
        switch (archetype) {
            case BATTLESHIP_DIVISION:
            case BATTLECRUISER_DIVISION:
                return "TYPE 300";
            case MISSILE_BATTLESHIP_DIVISION:
            case BATTLECARRIER_DIVISION:
                return "TYPE 302";
            case FLEET_CARRIER_DIVISION:
            case LIGHT_CARRIER_DIVISION:
            case ESCORT_CARRIER_DIVISION:
            case CARRIER_GROUP:
                return "TYPE 350";
            case CRUISER_DIVISION:
            case MISSILE_CRUISER_DIVISION:
            case MEDIUM_BATTLECARRIER_DIVISION:
            case PHASE_CRUISER_DIVISION:
                return "TYPE 250";
            case STRIKE_CRUISER_DIVISION:
            case STRIKE_DESTROYER_DIVISION:
            case LIGHT_BATTLECARRIER_DIVISION:
            case MISSILE_DESTROYER_DIVISION:
                return "TYPE 201";
            case DESTROYER_DIVISION:
                return "TYPE 200";
            case FRIGATE_DIVISION:
            case STRIKE_FRIGATE_DIVISION:
                return "TYPE 100";
            case MISSILE_FRIGATE_DIVISION:
            case MISSILE_PHASE_DIVISION:
            case PHASE_DIVISION:
                return "TYPE 101";
            case SERVICE_GROUP:
                return "TYPE 450";
            case FORCE_DIVISION:
            default:
                return "UNFABRICATE";
        }
    }

    public static String getDefaultPrefixForPreset(PlayerNamingPreset preset, DivisionArchetype archetype) {
        if (archetype == null) archetype = DivisionArchetype.FORCE_DIVISION;
        if (preset == null) preset = PlayerNamingPreset.NAVAL_STANDARD;

        switch (preset) {
            case NAVAL_STANDARD:
                switch (archetype) {
                    case BATTLESHIP_DIVISION:
                        return "Battle Div";
                    case BATTLECRUISER_DIVISION:
                        return "Battlecruiser Div";
                    case MISSILE_BATTLESHIP_DIVISION:
                        return "Missile Battleship Div";
                    case BATTLECARRIER_DIVISION:
                        return "Battlecarrier Div";
                    case MEDIUM_BATTLECARRIER_DIVISION:
                        return "Aviation Cruiser Div";
                    case LIGHT_BATTLECARRIER_DIVISION:
                        return "Aviation Destroyer Div";
                    case FLEET_CARRIER_DIVISION:
                    case LIGHT_CARRIER_DIVISION:
                    case ESCORT_CARRIER_DIVISION:
                        return "Carrier Div";
                    case CARRIER_GROUP:
                        return "Carrier Group";
                    case CRUISER_DIVISION:
                        return "Line Cruiser Div";
                    case MISSILE_CRUISER_DIVISION:
                        return "Missile Cruiser Div";
                    case STRIKE_CRUISER_DIVISION:
                        return "Strike Cruiser Div";
                    case PHASE_CRUISER_DIVISION:
                        return "Phase Cruiser Div";
                    case DESTROYER_DIVISION:
                        return "Destroyer Div";
                    case STRIKE_DESTROYER_DIVISION:
                        return "Strike Destroyer Div";
                    case MISSILE_DESTROYER_DIVISION:
                        return "Missile Destroyer Div";
                    case FRIGATE_DIVISION:
                        return "Frigate Div";
                    case STRIKE_FRIGATE_DIVISION:
                        return "Strike Frigate Div";
                    case MISSILE_FRIGATE_DIVISION:
                        return "Missile Frigate Div";
                    case PHASE_DIVISION:
                        return "Phase Div";
                    case MISSILE_PHASE_DIVISION:
                        return "Missile Phase Div";
                    case SERVICE_GROUP:
                        return "Service Group";
                    case FORCE_DIVISION:
                        return "Force";
                    default:
                        return archetype.shortPrefix;
                }

            case CLASSIC_NAVAL:
                return archetype.shortPrefix;

            case DOMAIN_ARMADA:
                switch (archetype) {
                    case BATTLESHIP_DIVISION:
                        return "Battle Line";
                    case BATTLECRUISER_DIVISION:
                        return "Battlecruiser Squadron";
                    case MISSILE_BATTLESHIP_DIVISION:
                        return "Missile Battle Line";
                    case BATTLECARRIER_DIVISION:
                        return "Battlecarrier Line";
                    case MEDIUM_BATTLECARRIER_DIVISION:
                        return "Aviation Cruiser Squadron";
                    case LIGHT_BATTLECARRIER_DIVISION:
                        return "Aviation Destroyer Flotilla";
                    case FLEET_CARRIER_DIVISION:
                        return "Fleet Carrier Wing";
                    case LIGHT_CARRIER_DIVISION:
                        return "Light Carrier Wing";
                    case ESCORT_CARRIER_DIVISION:
                        return "Escort Carrier Wing";
                    case CARRIER_GROUP:
                        return "Carrier Task Group";
                    case CRUISER_DIVISION:
                        return "Cruiser Squadron";
                    case MISSILE_CRUISER_DIVISION:
                        return "Missile Cruiser Squadron";
                    case STRIKE_CRUISER_DIVISION:
                        return "Strike Cruiser Squadron";
                    case PHASE_CRUISER_DIVISION:
                        return "Phase Cruiser Detachment";
                    case DESTROYER_DIVISION:
                        return "Destroyer Flotilla";
                    case STRIKE_DESTROYER_DIVISION:
                        return "Strike Destroyer Flotilla";
                    case MISSILE_DESTROYER_DIVISION:
                        return "Torpedo Flotilla";
                    case FRIGATE_DIVISION:
                        return "Frigate Picket";
                    case STRIKE_FRIGATE_DIVISION:
                        return "Strike Frigate Squadron";
                    case MISSILE_FRIGATE_DIVISION:
                        return "Missile Frigate Picket";
                    case PHASE_DIVISION:
                        return "Phase Detachment";
                    case MISSILE_PHASE_DIVISION:
                        return "Ordnance Phase Detachment";
                    case SERVICE_GROUP:
                        return "Auxiliary Train";
                    case FORCE_DIVISION:
                        return "Task Force";
                    default:
                        return archetype.shortPrefix;
                }

            case TRITACHYON_CORPORATE:
                switch (archetype) {
                    case BATTLESHIP_DIVISION:
                        return "Capital Asset Group";
                    case BATTLECRUISER_DIVISION:
                        return "Fast Capital Group";
                    case MISSILE_BATTLESHIP_DIVISION:
                        return "Missile Capital Group";
                    case BATTLECARRIER_DIVISION:
                        return "Battlecarrier Asset Group";
                    case MEDIUM_BATTLECARRIER_DIVISION:
                        return "Aviation Cruiser Unit";
                    case LIGHT_BATTLECARRIER_DIVISION:
                        return "Aviation Destroyer Unit";
                    case FLEET_CARRIER_DIVISION:
                        return "Heavy Flight Group";
                    case LIGHT_CARRIER_DIVISION:
                        return "Light Flight Group";
                    case ESCORT_CARRIER_DIVISION:
                        return "Escort Flight Group";
                    case CARRIER_GROUP:
                        return "Carrier Asset Group";
                    case CRUISER_DIVISION:
                        return "Cruiser Security Unit";
                    case MISSILE_CRUISER_DIVISION:
                        return "Ordnance Cruiser Unit";
                    case STRIKE_CRUISER_DIVISION:
                        return "Strike Cruiser Unit";
                    case PHASE_CRUISER_DIVISION:
                        return "Heavy Phase Unit";
                    case DESTROYER_DIVISION:
                        return "Destroyer Security Unit";
                    case STRIKE_DESTROYER_DIVISION:
                        return "Rapid Response Unit";
                    case MISSILE_DESTROYER_DIVISION:
                        return "Torpedo Destroyer Unit";
                    case FRIGATE_DIVISION:
                        return "Frigate Picket Unit";
                    case STRIKE_FRIGATE_DIVISION:
                        return "Interceptor Frigate Unit";
                    case MISSILE_FRIGATE_DIVISION:
                        return "Missile Frigate Unit";
                    case PHASE_DIVISION:
                        return "Special Phase Unit";
                    case MISSILE_PHASE_DIVISION:
                        return "Ordnance Phase Unit";
                    case SERVICE_GROUP:
                        return "Logistics Asset Group";
                    case FORCE_DIVISION:
                        return "Security Task Group";
                    default:
                        return archetype.shortPrefix;
                }

            case PERSEAN_NAVARCHY:
                switch (archetype) {
                    case BATTLESHIP_DIVISION:
                        return "Battle Phalanx";
                    case BATTLECRUISER_DIVISION:
                        return "Battlecruiser Phalanx";
                    case MISSILE_BATTLESHIP_DIVISION:
                        return "Missile Battle Phalanx";
                    case BATTLECARRIER_DIVISION:
                        return "Battlecarrier Phalanx";
                    case MEDIUM_BATTLECARRIER_DIVISION:
                        return "Aviation Cruiser Mora";
                    case LIGHT_BATTLECARRIER_DIVISION:
                        return "Aviation Destroyer Lochos";
                    case FLEET_CARRIER_DIVISION:
                        return "Fleet Carrier Mora";
                    case LIGHT_CARRIER_DIVISION:
                        return "Light Carrier Mora";
                    case ESCORT_CARRIER_DIVISION:
                        return "Escort Carrier Mora";
                    case CARRIER_GROUP:
                        return "Composite Carrier Mora";
                    case CRUISER_DIVISION:
                        return "Cruiser Mora";
                    case MISSILE_CRUISER_DIVISION:
                        return "Missile Cruiser Mora";
                    case STRIKE_CRUISER_DIVISION:
                        return "Strike Cruiser Mora";
                    case PHASE_CRUISER_DIVISION:
                        return "Phase Cruiser Mora";
                    case DESTROYER_DIVISION:
                        return "Destroyer Lochos";
                    case STRIKE_DESTROYER_DIVISION:
                        return "Strike Destroyer Lochos";
                    case MISSILE_DESTROYER_DIVISION:
                        return "Torpedo Destroyer Lochos";
                    case FRIGATE_DIVISION:
                        return "Frigate Screen";
                    case STRIKE_FRIGATE_DIVISION:
                        return "Outrider Frigate Lochos";
                    case MISSILE_FRIGATE_DIVISION:
                        return "Missile Frigate Screen";
                    case PHASE_DIVISION:
                        return "Phase Recon Detachment";
                    case MISSILE_PHASE_DIVISION:
                        return "Missile Phase Detachment";
                    case SERVICE_GROUP:
                        return "League Supply Convoy";
                    case FORCE_DIVISION:
                        return "League Task Group";
                    default:
                        return archetype.shortPrefix;
                }

            case SINDRIAN_GUARD:
                switch (archetype) {
                    case BATTLESHIP_DIVISION:
                        return "Guard Battle Line";
                    case BATTLECRUISER_DIVISION:
                        return "Guard Battlecruiser Line";
                    case MISSILE_BATTLESHIP_DIVISION:
                        return "Guard Missile Line";
                    case BATTLECARRIER_DIVISION:
                        return "Guard Battlecarrier Line";
                    case MEDIUM_BATTLECARRIER_DIVISION:
                        return "Guard Aviation Cruiser Squadron";
                    case LIGHT_BATTLECARRIER_DIVISION:
                        return "Guard Aviation Destroyer Flotilla";
                    case FLEET_CARRIER_DIVISION:
                    case LIGHT_CARRIER_DIVISION:
                    case ESCORT_CARRIER_DIVISION:
                        return "State Carrier Wing";
                    case CARRIER_GROUP:
                        return "State Carrier Group";
                    case CRUISER_DIVISION:
                        return "Guard Cruiser Squadron";
                    case MISSILE_CRUISER_DIVISION:
                        return "Guard Missile Squadron";
                    case STRIKE_CRUISER_DIVISION:
                        return "Strike Cruiser Squadron";
                    case PHASE_CRUISER_DIVISION:
                        return "Special Phase Cruiser Detachment";
                    case DESTROYER_DIVISION:
                        return "Guard Destroyer Flotilla";
                    case STRIKE_DESTROYER_DIVISION:
                        return "Strike Destroyer Flotilla";
                    case MISSILE_DESTROYER_DIVISION:
                        return "Torpedo Destroyer Flotilla";
                    case FRIGATE_DIVISION:
                        return "Guard Frigate Picket";
                    case STRIKE_FRIGATE_DIVISION:
                        return "Guard Strike Picket";
                    case MISSILE_FRIGATE_DIVISION:
                        return "Guard Missile Picket";
                    case PHASE_DIVISION:
                        return "Special Phase Detachment";
                    case MISSILE_PHASE_DIVISION:
                        return "Special Missile Phase Detachment";
                    case SERVICE_GROUP:
                        return "Askonia Supply Convoy";
                    case FORCE_DIVISION:
                        return "Guard Task Group";
                    default:
                        return archetype.shortPrefix;
                }

            case LUDDIC_ARMADA:
                switch (archetype) {
                    case BATTLESHIP_DIVISION:
                        return "Armada Battle Line";
                    case BATTLECRUISER_DIVISION:
                        return "Fast Battle Line";
                    case MISSILE_BATTLESHIP_DIVISION:
                        return "Missile Battle Line";
                    case BATTLECARRIER_DIVISION:
                        return "Armada Battlecarrier Line";
                    case MEDIUM_BATTLECARRIER_DIVISION:
                        return "Warden Aviation Cruiser Squadron";
                    case LIGHT_BATTLECARRIER_DIVISION:
                        return "Warden Aviation Destroyer Flotilla";
                    case FLEET_CARRIER_DIVISION:
                    case LIGHT_CARRIER_DIVISION:
                    case ESCORT_CARRIER_DIVISION:
                        return "Armada Carrier Wing";
                    case CARRIER_GROUP:
                        return "Armada Carrier Group";
                    case CRUISER_DIVISION:
                        return "Warden Cruiser Squadron";
                    case MISSILE_CRUISER_DIVISION:
                        return "Missile Cruiser Squadron";
                    case STRIKE_CRUISER_DIVISION:
                        return "Strike Cruiser Squadron";
                    case PHASE_CRUISER_DIVISION:
                        return "Auxiliary Phase Squadron";
                    case DESTROYER_DIVISION:
                        return "Warden Destroyer Flotilla";
                    case STRIKE_DESTROYER_DIVISION:
                        return "Pursuit Destroyer Flotilla";
                    case MISSILE_DESTROYER_DIVISION:
                        return "Torpedo Destroyer Flotilla";
                    case FRIGATE_DIVISION:
                        return "Vigil Frigate Picket";
                    case STRIKE_FRIGATE_DIVISION:
                        return "Vigil Outrider Picket";
                    case MISSILE_FRIGATE_DIVISION:
                        return "Vigil Missile Picket";
                    case PHASE_DIVISION:
                        return "Auxiliary Phase Picket";
                    case MISSILE_PHASE_DIVISION:
                        return "Auxiliary Torpedo Picket";
                    case SERVICE_GROUP:
                        return "Parish Supply Convoy";
                    case FORCE_DIVISION:
                        return "Vigil Task Group";
                    default:
                        return archetype.shortPrefix;
                }

            case PIRATE_WOLFPACK:
                switch (archetype) {
                    case BATTLESHIP_DIVISION:
                        return "Capital Raider Pack";
                    case BATTLECRUISER_DIVISION:
                        return "Fast Capital Pack";
                    case MISSILE_BATTLESHIP_DIVISION:
                        return "Heavy Missile Pack";
                    case BATTLECARRIER_DIVISION:
                        return "Battlecarrier Raider Pack";
                    case MEDIUM_BATTLECARRIER_DIVISION:
                        return "Aviation Cruiser Pack";
                    case LIGHT_BATTLECARRIER_DIVISION:
                        return "Aviation Destroyer Pack";
                    case FLEET_CARRIER_DIVISION:
                    case LIGHT_CARRIER_DIVISION:
                    case ESCORT_CARRIER_DIVISION:
                    case CARRIER_GROUP:
                        return "Carrier Raider Group";
                    case CRUISER_DIVISION:
                        return "Cruiser Raider Pack";
                    case MISSILE_CRUISER_DIVISION:
                        return "Missile Cruiser Pack";
                    case STRIKE_CRUISER_DIVISION:
                        return "Strike Cruiser Pack";
                    case PHASE_CRUISER_DIVISION:
                        return "Phase Cruiser Pack";
                    case DESTROYER_DIVISION:
                        return "Destroyer Raider Pack";
                    case STRIKE_DESTROYER_DIVISION:
                        return "Hunter Destroyer Pack";
                    case MISSILE_DESTROYER_DIVISION:
                        return "Torpedo Destroyer Pack";
                    case FRIGATE_DIVISION:
                        return "Frigate Wolfpack";
                    case STRIKE_FRIGATE_DIVISION:
                        return "Hunter Wolfpack";
                    case MISSILE_FRIGATE_DIVISION:
                        return "Missile Frigate Pack";
                    case PHASE_DIVISION:
                        return "Phase Raider Pack";
                    case MISSILE_PHASE_DIVISION:
                        return "Torpedo Phase Pack";
                    case SERVICE_GROUP:
                        return "Prize Supply Convoy";
                    case FORCE_DIVISION:
                        return "Raider Flotilla";
                    default:
                        return archetype.shortPrefix;
                }

            case REMNANT_ORDO:
                switch (archetype) {
                    case BATTLESHIP_DIVISION:
                        return "Heavy Sub-Ordo";
                    case BATTLECRUISER_DIVISION:
                        return "Pursuit Sub-Ordo";
                    case MISSILE_BATTLESHIP_DIVISION:
                        return "Barrage Sub-Ordo";
                    case BATTLECARRIER_DIVISION:
                        return "Battlecarrier Sub-Ordo";
                    case MEDIUM_BATTLECARRIER_DIVISION:
                        return "Aviation Cruiser Sub-Ordo";
                    case LIGHT_BATTLECARRIER_DIVISION:
                        return "Aviation Destroyer Fragment";
                    case FLEET_CARRIER_DIVISION:
                    case LIGHT_CARRIER_DIVISION:
                    case ESCORT_CARRIER_DIVISION:
                    case CARRIER_GROUP:
                        return "Carrier Sub-Ordo";
                    case CRUISER_DIVISION:
                        return "Cruiser Sub-Ordo";
                    case MISSILE_CRUISER_DIVISION:
                        return "Ordnance Sub-Ordo";
                    case STRIKE_CRUISER_DIVISION:
                        return "Strike Sub-Ordo";
                    case PHASE_CRUISER_DIVISION:
                        return "Phase Sub-Ordo";
                    case DESTROYER_DIVISION:
                        return "Destroyer Fragment";
                    case STRIKE_DESTROYER_DIVISION:
                        return "Hunter Fragment";
                    case MISSILE_DESTROYER_DIVISION:
                        return "Torpedo Fragment";
                    case FRIGATE_DIVISION:
                        return "Frigate Fragment";
                    case STRIKE_FRIGATE_DIVISION:
                        return "Pursuit Fragment";
                    case MISSILE_FRIGATE_DIVISION:
                        return "Missile Fragment";
                    case PHASE_DIVISION:
                        return "Phase Fragment";
                    case MISSILE_PHASE_DIVISION:
                        return "Ordnance Phase Fragment";
                    case SERVICE_GROUP:
                        return "Utility Fragment";
                    case FORCE_DIVISION:
                        return "Force Sub-Ordo";
                    default:
                        return archetype.shortPrefix;
                }

            case POST_AI_WAR_UNKNOWN:
                return getPostAiWarOpForPrefix(archetype);

            case THREAT_CORRUPTED:
                return formatCorruptedThreatText(archetype, 1, 0L);

            case ABYSSAL_ERROR:
                return ABYSSAL_ERROR_TEXT;

            default:
                return archetype.shortPrefix;
        }
    }

    public static String applyNumbering(String basePrefix, int number, NumberingStyle style) {
        if (basePrefix == null || basePrefix.trim().isEmpty()) {
            basePrefix = "Division";
        }
        String trimmed = basePrefix.trim();
        if (POST_AI_WAR_LEGACY_DIVISION_NAME.equals(trimmed) || ABYSSAL_ERROR_TEXT.equals(trimmed)) {
            return trimmed;
        }
        if (style == null) style = NumberingStyle.ARABIC;
        int n = Math.max(1, number);
        switch (style) {
            case NONE:
                return trimmed;
            case ROMAN:
                return trimmed + " " + toRoman(n);
            case ORDINAL_PREFIX:
                return toOrdinal(n) + " " + trimmed;
            case PHONETIC:
                return trimmed + " " + toPhonetic(n);
            case ARABIC:
            default:
                return trimmed + " " + n;
        }
    }

    public static String toRoman(int number) {
        int n = Math.max(1, Math.min(99, number));
        int[] values = {90, 50, 40, 10, 9, 5, 4, 1};
        String[] numerals = {"XC", "L", "XL", "X", "IX", "V", "IV", "I"};
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < values.length; i++) {
            while (n >= values[i]) {
                sb.append(numerals[i]);
                n -= values[i];
            }
        }
        return sb.toString();
    }

    public static String toOrdinal(int number) {
        int n = Math.max(1, number);
        int mod100 = n % 100;
        if (mod100 >= 11 && mod100 <= 13) {
            return n + "th";
        }
        switch (n % 10) {
            case 1:
                return n + "st";
            case 2:
                return n + "nd";
            case 3:
                return n + "rd";
            default:
                return n + "th";
        }
    }

    public static String toPhonetic(int number) {
        String[] callsigns = {
                "Alpha", "Beta", "Gamma", "Delta", "Epsilon", "Zeta",
                "Eta", "Theta", "Iota", "Kappa", "Lambda", "Sigma", "Omega"
        };
        int idx = Math.max(0, number - 1);
        if (idx < callsigns.length) {
            return callsigns[idx];
        }
        return callsigns[idx % callsigns.length] + "-" + ((idx / callsigns.length) + 1);
    }
    private static List<String> resolveNonWarRoleNouns(
            FactionLibrary.FactionAttributes attrs,
            FactionLibrary.FleetRoleCategory effRole,
            boolean isCivGroup) {
        if (attrs == null || effRole == null) return null;
        if (effRole == FactionLibrary.FleetRoleCategory.MERCHANT_CONVOY) {
            return isCivGroup ? attrs.merchantConvoyNouns : attrs.merchantEscortNouns;
        }
        if (effRole == FactionLibrary.FleetRoleCategory.SMUGGLER_RAIDER) {
            return isCivGroup ? attrs.smugglerConvoyNouns : attrs.smugglerEscortNouns;
        }
        if (effRole == FactionLibrary.FleetRoleCategory.SCAVENGER_EXPEDITION) {
            return isCivGroup ? attrs.scavengerConvoyNouns : attrs.scavengerEscortNouns;
        }
        return null;
    }
}
