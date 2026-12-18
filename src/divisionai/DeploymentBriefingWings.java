package divisionai;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.campaign.BaseCustomUIPanelPlugin;
import com.fs.starfarer.api.campaign.CampaignFleetAPI;
import com.fs.starfarer.api.campaign.FactionAPI;
import com.fs.starfarer.api.campaign.FactionSpecAPI;
import com.fs.starfarer.api.combat.CombatEngineAPI;
import com.fs.starfarer.api.combat.CombatFleetManagerAPI;
import com.fs.starfarer.api.combat.ShipAPI.HullSize;
import com.fs.starfarer.api.combat.ShipHullSpecAPI;
import com.fs.starfarer.api.combat.ShipVariantAPI;
import com.fs.starfarer.api.fleet.FleetMemberAPI;
import com.fs.starfarer.api.graphics.SpriteAPI;
import com.fs.starfarer.api.impl.campaign.ids.Factions;
import com.fs.starfarer.api.ui.Alignment;
import com.fs.starfarer.api.ui.ButtonAPI;
import com.fs.starfarer.api.ui.CutStyle;
import com.fs.starfarer.api.ui.CustomPanelAPI;
import com.fs.starfarer.api.ui.Fonts;
import com.fs.starfarer.api.ui.LabelAPI;
import com.fs.starfarer.api.ui.PositionAPI;
import com.fs.starfarer.api.ui.TooltipMakerAPI;
import com.fs.starfarer.api.ui.UIComponentAPI;
import com.fs.starfarer.api.ui.UIPanelAPI;
import com.fs.starfarer.api.util.Misc;
import divisionai.DivisionModel.BattleGroupState;
import divisionai.DivisionModel.DivisionArchetype;
import divisionai.PermanentDivisionManager.DecisiveArm;
import divisionai.PermanentDivisionManager.DivisionMissionType;
import divisionai.PermanentDivisionManager.EngagementDiscipline;
import divisionai.PermanentDivisionManager.FleetDoctrineConfig;
import divisionai.PermanentDivisionManager.FleetWideFormation;
import divisionai.PermanentDivisionManager.OperationalAnchor;
import divisionai.PermanentDivisionManager.OperationalTemplate;
import divisionai.PermanentDivisionManager.OtcAuthority;
import divisionai.PermanentDivisionManager.PermanentDivisionSpec;
import divisionai.PermanentDivisionManager.StrikeCraftMissionType;
import divisionai.PermanentDivisionManager.VoidstrikeTargetingBias;
import org.lwjgl.opengl.GL11;

import java.awt.Color;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Dual side-wing tactical briefing panels flanking the pre-battle and mid-battle Deployment Dialog:
 * <ul>
 *   <li><b>Left Wing (Friendly Battle Plan):</b> Player's commissioned (or Independent/custom) faction flag &amp; name,
 *       golden {@code [OTC Authority + Conduct of Battle]} posture title &amp; description, and live division-by-division
 *       Battle Plan updated when players select ships or change deployment orders.</li>
 *   <li><b>Right Wing (Enemy Intelligence):</b> Opposing faction flag &amp; name, expected OTC Authority &amp; Conduct of Battle,
 *       force composition breakdown (capitals, cruisers, carriers, light screens, phase ships, stations), and predicted opening
 *       fleet formation derived from enemy doctrine &amp; opposing fleet rosters.</li>
 * </ul>
 * On wide monitors ({@code availSide >= 250px}, e.g. 1600x900 / 1920x1080), both wings flank the center dialog automatically.
 * On narrow screens (e.g. 1280x720), either wing can be deployed one at a time via compact buttons in the Fleet Command bar.
 */
public final class DeploymentBriefingWings {

    public static final float DUAL_MODE_MIN_SIDE_PX = 250f;
    public static final float MAX_WING_WIDTH_PX = 410f;
    public static final float COMPACT_WING_WIDTH_PX = 372f;
    public static final float WING_DIALOG_GAP_PX = 10f;
    public static final float SCREEN_EDGE_MARGIN_PX = 12f;

    private static final Color GOLD_BRACKET = new Color(255, 218, 90);
    private static final Color CYAN_ACCENT = new Color(110, 225, 250);
    private static final Color ENEMY_ACCENT = new Color(242, 118, 98);
    private static final Color BODY_TEXT = new Color(214, 229, 240, 245);
    private static final Color MUTED_TEXT = new Color(152, 178, 198, 225);
    private static final Color OUTCOME_TEXT = new Color(224, 238, 248, 250);
    private static final Color HIGHLIGHT_TEAL = new Color(138, 230, 248);
    private static final Color BLUE = new Color(100, 165, 220);
    static Color playerBlue() {
        try { return safeColor(Misc.getBasePlayerColor(), BLUE); }
        catch (RuntimeException unavailable) { return BLUE; }
    }

    private DeploymentBriefingWings() {
    }

    /** Computed screen placement for both wings (supports wide dual-wing and narrow single-wing modes). */
    public static final class WingLayout {
        public final boolean dualMode;
        public final boolean showLeft;
        public final boolean showRight;
        public final float wingWidth;
        public final float maxWingHeight;
        public final float leftX;
        public final float rightX;
        public final float topOffset;

        public WingLayout(
                boolean dualMode,
                boolean showLeft,
                boolean showRight,
                float wingWidth,
                float maxWingHeight,
                float leftX,
                float rightX,
                float topOffset) {
            this.dualMode = dualMode;
            this.showLeft = showLeft;
            this.showRight = showRight;
            this.wingWidth = wingWidth;
            this.maxWingHeight = maxWingHeight;
            this.leftX = leftX;
            this.rightX = rightX;
            this.topOffset = topOffset;
        }
    }

    /** Resolved faction branding (name, flag sprite path, accent color) safe in campaign, missions, and headless tests. */
    public static final class FactionIdentity {
        public final String factionId;
        public final String displayName;
        public final String flagSpritePath;
        public final Color accentColor;
        public final Color brightColor;
        public final boolean commissioned;

        public FactionIdentity(
                String factionId,
                String displayName,
                String flagSpritePath,
                Color accentColor,
                Color brightColor,
                boolean commissioned) {
            this.factionId = factionId;
            this.displayName = displayName;
            this.flagSpritePath = flagSpritePath;
            this.accentColor = accentColor;
            this.brightColor = brightColor;
            this.commissioned = commissioned;
        }
    }

    /** Structured, test-verifiable content model for the Left (Player) Briefing Wing. */
    public static final class PlayerWingModel {
        public final FactionIdentity faction;
        public final String bracketTag;
        public final String postureTitle;
        public final String postureSummary;
        public final List<String> outcomeLines;
        public final List<String> outcomeHighlights;
        public final String formationFooter;
        public final int selectedDivisionCount;
        public final int selectedShipCount;

        public PlayerWingModel(
                FactionIdentity faction,
                String bracketTag,
                String postureTitle,
                String postureSummary,
                List<String> outcomeLines,
                List<String> outcomeHighlights,
                String formationFooter,
                int selectedDivisionCount,
                int selectedShipCount) {
            this.faction = faction;
            this.bracketTag = bracketTag;
            this.postureTitle = postureTitle;
            this.postureSummary = postureSummary;
            this.outcomeLines = outcomeLines;
            this.outcomeHighlights = outcomeHighlights;
            this.formationFooter = formationFooter;
            this.selectedDivisionCount = selectedDivisionCount;
            this.selectedShipCount = selectedShipCount;
        }
    }

    /** Structured, test-verifiable content model for the Right (Enemy) Intelligence Wing. */
    public static final class EnemyWingModel {
        public final FactionIdentity faction;
        public final OtcAuthority likelyAuthority;
        public final OperationalTemplate likelyConduct;
        public final FleetWideFormation likelyFormation;
        public final String doctrineLine;
        public final String[] doctrineHighlights;
        public final List<String> intelLines;
        public final List<String> intelHighlights;
        public final String formationLine;
        public final String formationHighlight;
        public final String traitNote;
        public final int totalEnemyShips;

        public boolean isSensorReportOnly() {
            return likelyAuthority == null && likelyConduct == null && likelyFormation == null
                    && (doctrineLine == null || doctrineLine.isEmpty());
        }

        public EnemyWingModel(
                FactionIdentity faction,
                OtcAuthority likelyAuthority,
                OperationalTemplate likelyConduct,
                FleetWideFormation likelyFormation,
                String doctrineLine,
                String[] doctrineHighlights,
                List<String> intelLines,
                List<String> intelHighlights,
                String formationLine,
                String formationHighlight,
                String traitNote,
                int totalEnemyShips) {
            this.faction = faction;
            this.likelyAuthority = likelyAuthority;
            this.likelyConduct = likelyConduct;
            this.likelyFormation = likelyFormation;
            this.doctrineLine = doctrineLine;
            this.doctrineHighlights = doctrineHighlights;
            this.intelLines = intelLines;
            this.intelHighlights = intelHighlights;
            this.formationLine = formationLine;
            this.formationHighlight = formationHighlight;
            this.traitNote = traitNote;
            this.totalEnemyShips = totalEnemyShips;
        }
    }

    /**
     * Computes wing layout for the current screen and Deployment Dialog rectangle.
     *
     * @param compactOpenSide {@code -1} = left wing open, {@code +1} = right wing open, {@code 0} = none (narrow/720p only).
     */
    public static WingLayout computeWingLayout(
            float screenW,
            float screenH,
            float fddX,
            float fddY,
            float fddW,
            float fddH,
            int compactOpenSide) {
        return computeWingLayout(screenW, screenH, fddX, fddY, fddW, fddH,
                true, true, compactOpenSide);
    }

    /**
     * Computes wing layout for the current screen and Deployment Dialog rectangle, honoring explicit
     * open/closed toggles on both wide (dual-wing) and compact (720p single-wing) displays.
     */
    public static WingLayout computeWingLayout(
            float screenW,
            float screenH,
            float fddX,
            float fddY,
            float fddW,
            float fddH,
            boolean wideLeftOpen,
            boolean wideRightOpen,
            int compactOpenSide) {
        float safeScreenW = Math.max(800f, screenW);
        float safeScreenH = Math.max(600f, screenH);
        float fddTopOff = Math.max(10f, safeScreenH - (fddY + fddH));
        // Span the full vertical length of the deployment dialog (clamped safely to screen bottom)
        float maxH = Math.max(320f, Math.min(Math.max(320f, fddH), safeScreenH - fddTopOff - 10f));

        float availLeft = fddX - (WING_DIALOG_GAP_PX + SCREEN_EDGE_MARGIN_PX);
        float availRight = (safeScreenW - (fddX + fddW)) - (WING_DIALOG_GAP_PX + SCREEN_EDGE_MARGIN_PX);
        float availSide = Math.min(availLeft, availRight);

        if (availSide >= DUAL_MODE_MIN_SIDE_PX) {
            float wingW = Math.min(MAX_WING_WIDTH_PX, Math.max(DUAL_MODE_MIN_SIDE_PX, availSide));
            float leftX = Math.max(SCREEN_EDGE_MARGIN_PX, fddX - WING_DIALOG_GAP_PX - wingW);
            float rightX = Math.min(safeScreenW - SCREEN_EDGE_MARGIN_PX - wingW, fddX + fddW + WING_DIALOG_GAP_PX);
            return new WingLayout(true, wideLeftOpen, wideRightOpen, wingW, maxH, leftX, rightX, fddTopOff);
        }

        // Narrow / 720p mode: allow deploying only one wing at a time as a docked side sheet
        float compactW = Math.min(COMPACT_WING_WIDTH_PX, Math.max(300f, safeScreenW * 0.30f));
        float leftX = SCREEN_EDGE_MARGIN_PX;
        float rightX = Math.max(SCREEN_EDGE_MARGIN_PX, safeScreenW - SCREEN_EDGE_MARGIN_PX - compactW);
        boolean showLeft = (compactOpenSide < 0);
        boolean showRight = (compactOpenSide > 0);
        return new WingLayout(false, showLeft, showRight, compactW, maxH, leftX, rightX, fddTopOff);
    }

    /** Convenience check used by FleetCommandPanel to decide whether to show 720p wing-toggle buttons. */
    public static boolean isCompactSingleWingMode(float screenW, float fddW) {
        float approxMargin = (screenW - fddW) * 0.5f - (WING_DIALOG_GAP_PX + SCREEN_EDGE_MARGIN_PX);
        return approxMargin < DUAL_MODE_MIN_SIDE_PX;
    }

    // -------------------------------------------------------------------------
    // Faction identity resolution (Campaign, Commission, Mission, & Headless)
    // -------------------------------------------------------------------------

    public static FactionIdentity resolvePlayerFactionIdentity(
            CombatEngineAPI engine,
            BattleGroupState playerGroup) {
        try {
            if (Global.getSector() != null) {
                FactionAPI comm = null;
                try {
                    comm = Misc.getCommissionFaction();
                } catch (Throwable ignored) {
                }
                if (comm != null) {
                    return identityFromFaction(comm, true, GOLD_BRACKET);
                }
                FactionAPI playerFac = Global.getSector().getPlayerFaction();
                if (playerFac != null) {
                    String rawName = safeTrim(playerFac.getDisplayName());
                    boolean isGenericPlayer = rawName.isEmpty() || "player".equalsIgnoreCase(rawName);
                    String dispName = isGenericPlayer ? "Independent" : capitalizeFactionName(rawName);
                    String flag = pickBestFlagSprite(playerFac);
                    if ((flag == null || flag.isEmpty()) && Global.getSector().getFaction(Factions.INDEPENDENT) != null) {
                        flag = pickBestFlagSprite(Global.getSector().getFaction(Factions.INDEPENDENT));
                    }
                    Color base = safeColor(playerFac.getBaseUIColor(), GOLD_BRACKET);
                    Color bright = safeColor(playerFac.getBrightUIColor(), GOLD_BRACKET);
                    return new FactionIdentity(
                            isGenericPlayer ? Factions.INDEPENDENT : playerFac.getId(),
                            dispName,
                            flag,
                            base,
                            bright,
                            false);
                }
            }
        } catch (Throwable ignored) {
        }

        // Fallback: combat mission / simulator context
        String facId = null;
        try {
            if (engine != null && engine.getContext() != null && engine.getContext().getPlayerFleet() != null
                    && engine.getContext().getPlayerFleet().getFaction() != null) {
                return identityFromFaction(engine.getContext().getPlayerFleet().getFaction(), false, GOLD_BRACKET);
            }
        } catch (Throwable ignored) {
        }
        if (playerGroup != null && playerGroup.factionId != null && !playerGroup.factionId.trim().isEmpty()) {
            facId = playerGroup.factionId.trim();
        }
        FactionIdentity specId = resolveFromFactionId(facId, GOLD_BRACKET);
        if (specId != null) return specId;
        return new FactionIdentity(Factions.INDEPENDENT, "Independent", null, GOLD_BRACKET, GOLD_BRACKET, false);
    }

    public static FactionIdentity resolveEnemyFactionIdentity(
            CombatEngineAPI engine,
            BattleGroupState enemyGroup) {
        try {
            if (engine != null && engine.getContext() != null && engine.getContext().getOtherFleet() != null
                    && engine.getContext().getOtherFleet().getFaction() != null) {
                return identityFromFaction(engine.getContext().getOtherFleet().getFaction(), false, ENEMY_ACCENT);
            }
        } catch (Throwable ignored) {
        }

        String facId = (enemyGroup != null && enemyGroup.factionId != null && !enemyGroup.factionId.trim().isEmpty())
                ? enemyGroup.factionId.trim()
                : null;
        if (facId == null) {
            PermanentDivisionManager.MissionScenarioBundle missionBundle = PermanentDivisionManager.resolveActiveMissionScenario();
            if (missionBundle != null && missionBundle.enemyFactionId != null && !missionBundle.enemyFactionId.trim().isEmpty()) {
                facId = missionBundle.enemyFactionId.trim();
            }
        }
        if (facId == null) {
            facId = inferEnemyFactionIdFromMembers(engine);
        }
        FactionIdentity resolved = resolveFromFactionId(facId, ENEMY_ACCENT);
        if (resolved != null) return resolved;
        return new FactionIdentity("unknown", "Hostile Force", null, ENEMY_ACCENT, ENEMY_ACCENT, false);
    }

    private static String inferEnemyFactionIdFromMembers(CombatEngineAPI engine) {
        if (engine == null) return null;
        try {
            CombatFleetManagerAPI fm = engine.getFleetManager(1);
            if (fm == null) return null;
            List<FleetMemberAPI> all = collectFullSideRoster(fm, false);
            for (FleetMemberAPI m : all) {
                if (m != null && m.getFleetData() != null && m.getFleetData().getFleet() != null
                        && m.getFleetData().getFleet().getFaction() != null) {
                    return m.getFleetData().getFleet().getFaction().getId();
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static FactionIdentity identityFromFaction(FactionAPI fac, boolean commissioned, Color fallbackAccent) {
        String name = capitalizeFactionName(safeTrim(fac.getDisplayName()));
        if (name.isEmpty()) name = capitalizeFactionName(safeTrim(fac.getId()));
        if (name.isEmpty()) name = "Independent";
        String flag = pickBestFlagSprite(fac);
        Color base = safeColor(fac.getBaseUIColor(), fallbackAccent);
        Color bright = safeColor(fac.getBrightUIColor(), base);
        return new FactionIdentity(fac.getId(), name, flag, base, bright, commissioned);
    }

    private static FactionIdentity resolveFromFactionId(String factionId, Color fallbackAccent) {
        if (factionId == null || factionId.trim().isEmpty()) return null;
        String fid = factionId.trim();
        try {
            if (Global.getSector() != null) {
                FactionAPI fac = Global.getSector().getFaction(fid);
                if (fac != null) return identityFromFaction(fac, false, fallbackAccent);
            }
        } catch (Throwable ignored) {
        }
        try {
            if (Global.getSettings() != null) {
                FactionAPI baseFac = Global.getSettings().createBaseFaction(fid);
                if (baseFac != null) return identityFromFaction(baseFac, false, fallbackAccent);
                FactionSpecAPI spec = Global.getSettings().getFactionSpec(fid);
                if (spec != null) {
                    String name = capitalizeFactionName(safeTrim(spec.getDisplayNameLong()));
                    if (name.isEmpty()) name = prettifyFactionId(fid);
                    String flag = null;
                    if (spec.getFlags() != null && !spec.getFlags().isEmpty()) {
                        flag = spec.getFlags().get(0);
                    } else if (spec.getCrests() != null && !spec.getCrests().isEmpty()) {
                        flag = spec.getCrests().get(0);
                    }
                    return new FactionIdentity(fid, name, flag, fallbackAccent, fallbackAccent, false);
                }
            }
        } catch (Throwable ignored) {
        }
        return new FactionIdentity(fid, prettifyFactionId(fid), null, fallbackAccent, fallbackAccent, false);
    }

    private static String pickBestFlagSprite(FactionAPI fac) {
        if (fac == null) return null;
        try {
            String logo = fac.getLogo();
            if (logo != null && !logo.trim().isEmpty()) return logo.trim();
        } catch (Throwable ignored) {
        }
        try {
            String crest = fac.getCrest();
            if (crest != null && !crest.trim().isEmpty()) return crest.trim();
        } catch (Throwable ignored) {
        }
        return null;
    }

    // -------------------------------------------------------------------------
    // Left Wing Model: Battle Plan for selected divisions
    // -------------------------------------------------------------------------

    private static final class SelectedDivEntry {
        final PermanentDivisionSpec spec;
        final List<FleetMemberAPI> members = new ArrayList<>();
        final boolean carrier;
        final boolean heavyLine;
        final boolean fastLight;
        final boolean destroyer;
        final boolean auxiliary;
        final DivisionMissionType openingMission;
        final DivisionMissionType mainMission;
        final StrikeCraftMissionType scMainMission;
        final VoidstrikeTargetingBias vsBias;
        final boolean vsFocusCarriers;
        final float mainEffortScore;

        SelectedDivEntry(PermanentDivisionSpec spec, List<FleetMemberAPI> members, FleetDoctrineConfig doc) {
            this.spec = spec;
            this.members.addAll(members);
            DivisionArchetype arch = (spec != null && spec.archetype != null)
                    ? spec.archetype : DivisionArchetype.CRUISER_DIVISION;
            this.carrier = arch.isCarrierArchetype();
            this.heavyLine = arch.isBattleshipArchetype()
                    || arch == DivisionArchetype.CRUISER_DIVISION
                    || arch == DivisionArchetype.STRIKE_CRUISER_DIVISION
                    || arch == DivisionArchetype.MISSILE_CRUISER_DIVISION
                    || arch == DivisionArchetype.MEDIUM_BATTLECARRIER_DIVISION;
            this.fastLight = arch.isFrigateArchetype()
                    || arch == DivisionArchetype.PHASE_DIVISION
                    || arch == DivisionArchetype.MISSILE_PHASE_DIVISION;
            this.destroyer = arch.isDestroyerArchetype();
            this.auxiliary = (arch == DivisionArchetype.SERVICE_GROUP);
            this.openingMission = PermanentDivisionManager.resolveEffectiveOpeningMission(spec, doc);
            this.mainMission = PermanentDivisionManager.resolveEffectiveMainMission(spec, doc);
            this.scMainMission = PermanentDivisionManager.resolveEffectiveStrikeCraftMainMission(spec, doc);
            this.vsBias = PermanentDivisionManager.resolveEffectiveVoidstrikeTargetingBias(spec, doc);
            this.vsFocusCarriers = PermanentDivisionManager.resolveEffectiveVoidstrikeFocusCarriers(spec, doc);

            float score = 0f;
            if (!carrier && !auxiliary && mainMission != DivisionMissionType.RESERVE) {
                for (FleetMemberAPI m : members) {
                    if (m == null || m.getHullSpec() == null) continue;
                    HullSize hs = m.getHullSpec().getHullSize();
                    if (hs == HullSize.CAPITAL_SHIP) score += 40f;
                    else if (hs == HullSize.CRUISER) score += 22f;
                    else if (hs == HullSize.DESTROYER) score += 10f;
                    else score += 4f;
                }
                if (arch.isBattleshipArchetype()) score *= 1.45f;
                else if (arch == DivisionArchetype.CRUISER_DIVISION || arch == DivisionArchetype.MEDIUM_BATTLECARRIER_DIVISION) {
                    score *= 1.15f;
                } else if (fastLight || arch == DivisionArchetype.PHASE_CRUISER_DIVISION) {
                    score *= 0.45f;
                }
                if (mainMission == DivisionMissionType.CLOSE_ACTION
                        || mainMission == DivisionMissionType.STANDOFF_ENGAGEMENT
                        || mainMission == DivisionMissionType.MARTYRDOM) {
                    score *= 1.18f;
                } else if (mainMission == DivisionMissionType.SCREEN || mainMission == DivisionMissionType.SCOUTING) {
                    score *= 0.65f;
                }
            }
            this.mainEffortScore = score;
        }
    }

    public static PlayerWingModel buildPlayerWingModel(
            CombatEngineAPI engine,
            BattleGroupState playerGroup,
            List<FleetMemberAPI> deployedMembers,
            List<FleetMemberAPI> selectedMembers,
            List<PermanentDivisionSpec> permanentDivisions) {
        FactionIdentity faction = resolvePlayerFactionIdentity(engine, playerGroup);
        FleetDoctrineConfig doc = PermanentDivisionManager.getFleetDoctrine();
        if (playerGroup != null) {
            playerGroup.ensureCampaignDoctrineInherited();
        }
        OtcAuthority auth = (playerGroup != null && playerGroup.authority != null)
                ? playerGroup.authority
                : (doc != null && doc.getOtcAuthority() != null ? doc.getOtcAuthority() : OtcAuthority.COMMAND_BY_DIRECTION);
        OperationalAnchor anc = (playerGroup != null && playerGroup.operationalAnchor != null)
                ? playerGroup.operationalAnchor
                : (doc != null && doc.getOperationalAnchor() != null ? doc.getOperationalAnchor() : OperationalAnchor.BATTLE_LINE);
        DecisiveArm arm = (playerGroup != null && playerGroup.decisiveArm != null)
                ? playerGroup.decisiveArm
                : (doc != null && doc.getDecisiveArm() != null ? doc.getDecisiveArm() : DecisiveArm.SURFACE_GUNFIRE);
        EngagementDiscipline disc = (playerGroup != null && playerGroup.engagementDiscipline != null)
                ? playerGroup.engagementDiscipline
                : (doc != null && doc.getEngagementDiscipline() != null ? doc.getEngagementDiscipline() : EngagementDiscipline.LINE_COHESION);
        OperationalTemplate matchedTpl = (playerGroup != null)
                ? playerGroup.resolveMatchingOperationalTemplate()
                : (doc != null ? doc.resolveMatchingOperationalTemplate() : OperationalTemplate.LINEAR_WARFARE);
        FleetWideFormation fw = (playerGroup != null && playerGroup.fleetWideFormation != null)
                ? playerGroup.fleetWideFormation
                : (doc != null && doc.getFleetWideFormation() != null ? doc.getFleetWideFormation() : FleetWideFormation.DOCTRINAL_AUTO);

        String conductLabel = (matchedTpl != null) ? matchedTpl.displayName : "Custom Conduct";
        String bracketTag = "[" + auth.dropdownLabel + " + " + conductLabel + "]";
        String title = PermanentDivisionManager.resolveOtcConductCouplingTitle(auth, anc, arm, disc);
        String summary = PermanentDivisionManager.resolveOtcConductCouplingSummary(auth, anc, arm, disc);

        List<FleetMemberAPI> activeMembers = collectUniqueMembers(deployedMembers, selectedMembers, true);
        Map<String, PermanentDivisionSpec> memberToDiv = new HashMap<>();
        if (permanentDivisions != null) {
            for (PermanentDivisionSpec spec : permanentDivisions) {
                if (spec == null || spec.memberIds == null) continue;
                for (String mid : spec.memberIds) {
                    if (mid != null) memberToDiv.put(mid, spec);
                }
            }
        }

        Map<PermanentDivisionSpec, List<FleetMemberAPI>> activeByDiv = new LinkedHashMap<>();
        List<FleetMemberAPI> unassigned = new ArrayList<>();
        for (FleetMemberAPI m : activeMembers) {
            if (m == null || m.getId() == null) continue;
            PermanentDivisionSpec spec = memberToDiv.get(m.getId());
            if (spec != null) {
                List<FleetMemberAPI> list = activeByDiv.get(spec);
                if (list == null) {
                    list = new ArrayList<>();
                    activeByDiv.put(spec, list);
                }
                list.add(m);
            } else {
                unassigned.add(m);
            }
        }

        List<SelectedDivEntry> entries = new ArrayList<>();
        for (Map.Entry<PermanentDivisionSpec, List<FleetMemberAPI>> e : activeByDiv.entrySet()) {
            entries.add(new SelectedDivEntry(playerGroup == null ? e.getKey() : playerGroup.deploymentOrders.resolve(e.getKey()), e.getValue(), doc));
        }

        List<String> outcomeLines = new ArrayList<>();
        List<String> outcomeHighlights = new ArrayList<>();
        OperationalAnchor effectiveAnc = (anc == OperationalAnchor.OPEN_FLOTILLA
                && disc == EngagementDiscipline.CLOSE_SCREEN)
                ? OperationalAnchor.CARRIER_SCREEN
                : anc;

        if (activeMembers.isEmpty()) {
            outcomeLines.add("Select ships or divisions in the deployment grid to preview how the fleet will fight this battle.");
            outcomeHighlights.add("");
        } else {
            // Identify Main Effort / primary fixing divisions (for BATTLE_LINE / CARRIER_SCREEN)
            List<SelectedDivEntry> nonCarrierCombat = new ArrayList<>();
            int surfaceDivCount = 0;
            boolean hasCarrierDiv = false;
            for (SelectedDivEntry e : entries) {
                if (e.carrier && e.mainMission != DivisionMissionType.RESERVE) {
                    hasCarrierDiv = true;
                }
                if (e.carrier || e.auxiliary || e.mainMission == DivisionMissionType.RESERVE) continue;
                // Screens and flankers count toward a flotilla, not the line's main effort.
                surfaceDivCount++;
                if (e.mainMission == DivisionMissionType.CLOSE_ACTION
                        || e.mainMission == DivisionMissionType.STANDOFF_ENGAGEMENT) nonCarrierCombat.add(e);
            }
            Collections.sort(nonCarrierCombat, new Comparator<SelectedDivEntry>() {
                @Override
                public int compare(SelectedDivEntry a, SelectedDivEntry b) {
                    return Float.compare(b.mainEffortScore, a.mainEffortScore);
                }
            });

            Set<PermanentDivisionSpec> mainEffortSet = new HashSet<>();
            if (auth != OtcAuthority.FIRE_DISTRIBUTION_ONLY
                    && effectiveAnc == OperationalAnchor.BATTLE_LINE
                    && !nonCarrierCombat.isEmpty()) {
                SelectedDivEntry top = nonCarrierCombat.get(0);
                if (top.mainEffortScore > 0f) {
                    mainEffortSet.add(top.spec);
                    // Include supporting heavy-line battle/cruiser divisions that fight alongside Main Effort
                    for (int i = 1; i < nonCarrierCombat.size(); i++) {
                        SelectedDivEntry cand = nonCarrierCombat.get(i);
                        if (cand.heavyLine && cand.mainEffortScore >= top.mainEffortScore * 0.35f) {
                            mainEffortSet.add(cand.spec);
                        }
                    }
                }
            }

            // Bucket each division by its exact projected action phrase so identical roles merge naturally
            // e.g. "Frigate Div. 1, 2, and 4 will scout and flank."
            Map<String, List<String>> phraseToDivNames = new LinkedHashMap<>();
            // Preserve logical naval priority ordering: Main Effort -> Line/Breakwater -> Wolfpacks -> Flankers -> Screeners -> Strike -> Carriers -> Reserves -> Aux
            List<String> bucketOrder = new ArrayList<>();
            Map<String, String> bucketHighlight = new HashMap<>();

            for (SelectedDivEntry e : entries) {
                String[] proj = projectDivisionRolePhrase(
                        e, auth, effectiveAnc, fw, mainEffortSet.contains(e.spec), hasCarrierDiv, surfaceDivCount);
                String phrase = proj[0];
                String hl = proj[1];
                List<String> names = phraseToDivNames.get(phrase);
                if (names == null) {
                    names = new ArrayList<>();
                    phraseToDivNames.put(phrase, names);
                    bucketOrder.add(phrase);
                    bucketHighlight.put(phrase, hl);
                }
                names.add(e.spec.name != null ? e.spec.name.trim() : "Division");
            }

            // Sort buckets by tactical priority so Main Effort always comes first and Carriers/Reserves follow cleanly
            Collections.sort(bucketOrder, new Comparator<String>() {
                @Override
                public int compare(String a, String b) {
                    return Integer.compare(phrasePriority(a), phrasePriority(b));
                }
            });

            for (String phrase : bucketOrder) {
                List<String> names = phraseToDivNames.get(phrase);
                String subject = formatDivisionNameList(names);
                outcomeLines.add(subject + " " + phrase);
                outcomeHighlights.add(bucketHighlight.get(phrase));
            }

            if (!unassigned.isEmpty()) {
                String uLine = unassigned.size() == 1
                        ? "The 1 unassigned ship will maneuver independently under general fleet signals."
                        : ("The " + unassigned.size() + " unassigned ships will maneuver independently under general fleet signals.");
                outcomeLines.add(uLine);
                outcomeHighlights.add("");
            }
        }

        String formationFooter;
        if (activeMembers.isEmpty()) {
            formationFooter = "Opening Formation: " + fw.displayName;
        } else {
            String fName = fw.displayName;
            if (fw == FleetWideFormation.DOCTRINAL_AUTO) {
                FleetWideFormation autoPrev = previewAutoFormationForMembers(
                        activeMembers, entries, playerGroup != null && playerGroup.useConvergence, 1.0f);
                fName = "Auto (" + autoPrev.displayName + ")";
            }
            formationFooter = "Opening Formation: " + fName
                    + "  |  " + entries.size() + (entries.size() == 1 ? " div, " : " divs, ")
                    + activeMembers.size() + (activeMembers.size() == 1 ? " ship" : " ships");
        }

        return new PlayerWingModel(
                faction,
                bracketTag,
                title,
                summary,
                outcomeLines,
                outcomeHighlights,
                formationFooter,
                entries.size(),
                activeMembers.size());
    }

    private static String[] projectDivisionRolePhrase(
            SelectedDivEntry e,
            OtcAuthority auth,
            OperationalAnchor effectiveAnc,
            FleetWideFormation fw,
            boolean isMainEffort,
            boolean hasCarrierDiv,
            int surfaceDivCount) {
        if (e.auxiliary) {
            return new String[]{"will hold a rear service station well clear of the main firing line.", "rear service station"};
        }
        if (e.mainMission == DivisionMissionType.RESERVE) {
            if (auth == OtcAuthority.FIRE_DISTRIBUTION_ONLY) {
                return new String[]{"will hold back in reserve and enter the fight on local initiative.", "in reserve"};
            }
            return new String[]{"will hold back in reserve until the OTC commits them to the battle.", "in reserve"};
        }

        // Carrier divisions
        if (e.carrier) {
            return projectCarrierRolePhrase(e, auth, effectiveAnc);
        }

        // Martyrdom
        if (e.mainMission == DivisionMissionType.MARTYRDOM) {
            return new String[]{"will charge straight into point-blank range and refuse to back off.", "charge straight into point-blank range"};
        }

        // Fire Distribution Only overrides maneuver orchestration
        if (auth == OtcAuthority.FIRE_DISTRIBUTION_ONLY) {
            return projectIndependentMissionPhrase(e, true);
        }

        // Carrier-Centric Ops / Breakwater Screen
        if (effectiveAnc == OperationalAnchor.CARRIER_SCREEN && hasCarrierDiv) {
            if (e.heavyLine) {
                if (auth == OtcAuthority.POSITIVE_CONTROL) {
                    return new String[]{"will hold the forward breakwater screen directly ahead of the carrier group.", "forward breakwater screen"};
                } else if (auth == OtcAuthority.COMMAND_BY_DIRECTION) {
                    return new String[]{"will anchor the forward screen protecting the carrier group from enemy advances.", "forward screen"};
                }
                return new String[]{"will fight forward of the carriers on local initiative under OTC recall vetoes.", "forward of the carriers"};
            }
            if (e.mainMission == DivisionMissionType.ENVELOPMENT || e.fastLight) {
                return new String[]{"will scout ahead and patrol the outer carrier screen against raiders.", "outer carrier screen"};
            }
            return new String[]{"will screen the carrier group and intercept incoming enemy flankers.", "screen the carrier group"};
        }

        // Light & Strike Warfare / Open Flotilla
        if (effectiveAnc == OperationalAnchor.OPEN_FLOTILLA) {
            if (e.mainMission == DivisionMissionType.TOT_ALPHA_STRIKE) {
                return new String[]{"will marshal together and execute coordinated strike runs on exposed targets.", "coordinated strike runs"};
            }
            if (e.mainMission == DivisionMissionType.SCREEN) {
                return new String[]{"will scout ahead and screen the flotilla flanks against enemy interceptors.", "scout ahead and screen"};
            }
            if (surfaceDivCount >= 2) {
                if (auth == OtcAuthority.POSITIVE_CONTROL) {
                    return new String[]{"will split into directed wolfpack cells to lure enemy lines and strike their flanks.", "directed wolfpack cells"};
                } else if (auth == OtcAuthority.COMMAND_BY_DIRECTION) {
                    return new String[]{"will split into converging wolfpack cells to kite heavy fire and strike the open flanks.", "converging wolfpack cells"};
                }
                return new String[]{"will hunt in independent wolfpack cells while the OTC guards them with pocket vetoes.", "independent wolfpack cells"};
            }
            return new String[]{"will skirmish at range and strike exposed enemy flanks as openings appear.", "strike exposed enemy flanks"};
        }

        // Linear Warfare / Battle Line
        if (isMainEffort) {
            if (auth == OtcAuthority.POSITIVE_CONTROL) {
                if (fw == FleetWideFormation.REFUSED_FLANK_OBLIQUE || fw == FleetWideFormation.REFUSED_FLANK_LEFT) {
                    return new String[]{"will anchor the oblique battle line and form the main effort for the fleet.", "form the main effort"};
                }
                return new String[]{"will form the main effort and dress the center of the battle line.", "form the main effort"};
            } else if (auth == OtcAuthority.COMMAND_BY_DIRECTION) {
                return new String[]{"will form the main effort and fix the enemy center in place.", "form the main effort"};
            }
            return new String[]{"will anchor the battle line and fight the main engagement on local initiative.", "anchor the battle line"};
        }

        return projectIndependentMissionPhrase(e, false);
    }

    private static String[] projectIndependentMissionPhrase(SelectedDivEntry e, boolean fireDistOnly) {
        boolean scoutsFirst = (e.openingMission == DivisionMissionType.SCOUTING);
        switch (e.mainMission) {
            case ENVELOPMENT:
                return scoutsFirst
                        ? new String[]{"will scout ahead and work the flanks to envelop the enemy.", "scout ahead and work the flanks"}
                        : new String[]{"will work the open flanks and move to envelop the enemy line.", "work the open flanks"};
            case SCREEN:
                return scoutsFirst
                        ? new String[]{"will scout the approaches and screen the battle line against flankers.", "scout the approaches and screen"}
                        : new String[]{"will screen the battle line and block enemy flankers.", "screen the battle line"};
            case SCOUTING:
                return new String[]{"will scout ahead of the fleet and contest the battlefield objectives.", "scout ahead"};
            case TOT_ALPHA_STRIKE:
                return new String[]{"will marshal in formation and deliver synchronized strike salvos.", "synchronized strike salvos"};
            case STANDOFF_ENGAGEMENT:
                return fireDistOnly
                        ? new String[]{"will hold standoff range while following OTC fire distribution.", "standoff range"}
                        : new String[]{"will hold standoff fire along the main battle line.", "standoff fire"};
            case CLOSE_ACTION:
            default:
                return fireDistOnly
                        ? new String[]{"will engage the enemy independently while following OTC fire distribution.", "OTC fire distribution"}
                        : new String[]{"will press forward into close action in support of the main effort.", "support of the main effort"};
        }
    }

    private static String[] projectCarrierRolePhrase(
            SelectedDivEntry e,
            OtcAuthority auth,
            OperationalAnchor effectiveAnc) {
        String targetDesc = formatCarrierTargetPhrase(e.vsBias, e.vsFocusCarriers, effectiveAnc);
        StrikeCraftMissionType sc = (e.scMainMission != null) ? e.scMainMission : StrikeCraftMissionType.MATCH_DIVISION;
        switch (sc) {
            case COMBAT_SPACE_PATROL:
                return new String[]{"will fly defensive combat space patrol to shield friendly divisions from hostile strike craft.", "combat space patrol"};
            case SPACE_SUPERIORITY:
                return new String[]{"will fly space superiority sweeps to clear enemy strike craft from the battlespace.", "space superiority"};
            case HOLD_ON_DECK:
                return new String[]{"will hold their strike craft on deck until the fleet issues launch orders.", "hold their strike craft on deck"};
            case ARMED_RECONNAISSANCE:
                return new String[]{"will fly armed reconnaissance across the field and strike " + targetDesc + ".", "armed reconnaissance"};
            case SEARCH_AND_DESTROY:
                return new String[]{"will launch search-and-destroy strikes to hunt down " + targetDesc + ".", "search-and-destroy strikes"};
            case DECKLOAD_STRIKE:
                return new String[]{"will launch synchronized deckload strikes together against " + targetDesc + ".", "deckload strikes"};
            case CYCLIC_STRIKES:
                return new String[]{"will launch steady cyclic voidstrikes to wear down " + targetDesc + ".", "cyclic voidstrikes"};
            case MATCH_DIVISION:
                return new String[]{"will assign strike craft to support the division.", "support the division"};
            case ALPHA_STRIKE:
            default:
                if (auth == OtcAuthority.FIRE_DISTRIBUTION_ONLY) {
                    return new String[]{"will launch alpha strikes against the OTC-designated targets among " + targetDesc + ".", "alpha strikes"};
                }
                return new String[]{"will launch concentrated alpha strikes against " + targetDesc + ".", "alpha strikes"};
        }
    }

    private static String formatCarrierTargetPhrase(
            VoidstrikeTargetingBias bias,
            boolean focusCarriers,
            OperationalAnchor effectiveAnc) {
        String base;
        if (bias == VoidstrikeTargetingBias.CAPITALS_FIRST) {
            base = "the enemy battleships and capitals first";
        } else if (bias == VoidstrikeTargetingBias.FREE_SELECTION) {
            base = "high-priority targets of opportunity";
        } else {
            base = "the enemy cruisers and battleships";
        }
        if (focusCarriers || effectiveAnc == OperationalAnchor.CARRIER_SCREEN) {
            return "the enemy carriers first, then " + base;
        }
        return base;
    }

    private static int phrasePriority(String phrase) {
        if (phrase == null) return 99;
        String p = phrase.toLowerCase(Locale.ROOT);
        if (p.contains("main effort") || p.contains("anchor the line") || p.contains("anchor the battle line")) return 1;
        if (p.contains("breakwater") || p.contains("forward screen")) return 2;
        if (p.contains("wolfpack")) return 3;
        if (p.contains("support of the main effort") || p.contains("standoff")) return 4;
        if (p.contains("flank") || p.contains("envelop")) return 5;
        if (p.contains("screen")) return 6;
        if (p.contains("scout")) return 7;
        if (p.contains("strike") || p.contains("voidstrike") || p.contains("patrol") || p.contains("superiority")) return 8;
        if (p.contains("reserve")) return 9;
        return 10;
    }

    /**
     * Collapses repeated division prefixes cleanly into natural English:
     * {@code ["Frigate Div. 1", "Frigate Div. 2", "Frigate Div. 4"]} -&gt; {@code "Frigate Div. 1, 2, and 4"}.
     */
    public static String formatDivisionNameList(List<String> names) {
        if (names == null || names.isEmpty()) return "Assigned divisions";
        if (names.size() == 1) return names.get(0);

        // Group adjacent/shared prefix tokens (everything before the final ordinal/Roman numeral/number)
        Map<String, List<String>> prefixGroups = new LinkedHashMap<>();
        List<String> standalone = new ArrayList<>();
        for (String raw : names) {
            String n = (raw != null) ? raw.trim() : "";
            if (n.isEmpty()) continue;
            int sp = n.lastIndexOf(' ');
            if (sp > 0 && sp < n.length() - 1) {
                String prefix = n.substring(0, sp).trim();
                String suffix = n.substring(sp + 1).trim();
                if (isDivisionOrdinalToken(suffix)) {
                    List<String> list = prefixGroups.get(prefix);
                    if (list == null) {
                        list = new ArrayList<>();
                        prefixGroups.put(prefix, list);
                    }
                    list.add(suffix);
                    continue;
                }
            }
            standalone.add(n);
        }

        List<String> phrases = new ArrayList<>();
        for (Map.Entry<String, List<String>> e : prefixGroups.entrySet()) {
            List<String> nums = e.getValue();
            if (nums.size() == 1) {
                phrases.add(e.getKey() + " " + nums.get(0));
            } else {
                phrases.add(e.getKey() + " " + joinEnglishList(nums));
            }
        }
        phrases.addAll(standalone);
        return joinEnglishList(phrases);
    }

    private static boolean isDivisionOrdinalToken(String tok) {
        if (tok == null || tok.isEmpty()) return false;
        if (tok.matches("\\d+[A-Za-z]?")) return true;
        if (tok.matches("[IVXLCDM]+")) return true;
        String lo = tok.toLowerCase(Locale.ROOT);
        return "alpha".equals(lo) || "beta".equals(lo) || "gamma".equals(lo) || "delta".equals(lo)
                || "epsilon".equals(lo) || "prime".equals(lo);
    }

    private static String joinEnglishList(List<String> items) {
        if (items == null || items.isEmpty()) return "";
        if (items.size() == 1) return items.get(0);
        if (items.size() == 2) return items.get(0) + " and " + items.get(1);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) {
                sb.append(i == items.size() - 1 ? ", and " : ", ");
            }
            sb.append(items.get(i));
        }
        return sb.toString();
    }

    // -------------------------------------------------------------------------
    // Right Wing Model: Enemy Force Composition & Doctrine Intelligence
    // -------------------------------------------------------------------------

    // Match the actual encounter, not the broad abyssal naming family shared by Omega and mod factions.
    private static void addContactCount(List<String> counts, int number, String type) {
        if (number > 0) counts.add(number + " " + type + (number == 1 ? "" : "s"));
    }

    private static boolean isDwellerEncounter(FactionIdentity faction, BattleGroupState group, List<FleetMemberAPI> members) {
        if ("dweller".equalsIgnoreCase(faction.factionId)
                || (group != null && "dweller".equalsIgnoreCase(group.factionId))) return true;
        // Missions may not have a campaign faction. Use vanilla hull IDs, not display names or AI cores.
        for (FleetMemberAPI member : members) {
            if (member == null || member.isFighterWing()) continue;
            ShipHullSpecAPI hull = member.getHullSpec();
            if (hull == null) continue;
            String id = hull.getBaseHullId();
            if (id == null || id.isEmpty()) id = hull.getHullId();
            if (id == null) continue;
            switch (id) {
                case "shrouded_vortex", "shrouded_ejecta", "shrouded_tendril",
                        "shrouded_eye", "shrouded_maelstrom", "shrouded_maw" -> { return true; }
            }
        }
        return false;
    }

    public static EnemyWingModel buildEnemyWingModel(
            CombatEngineAPI engine,
            BattleGroupState enemyGroup,
            List<FleetMemberAPI> explicitEnemyMembers,
            List<FleetMemberAPI> playerReferenceMembers) {
        FactionIdentity faction = resolveEnemyFactionIdentity(engine, enemyGroup);

        CampaignFleetAPI enemyCampaignFleet = null;
        FactionAPI enemyFactionApi = null;
        try {
            if (engine != null && engine.getContext() != null) {
                enemyCampaignFleet = engine.getContext().getOtherFleet();
                if (enemyCampaignFleet != null) enemyFactionApi = enemyCampaignFleet.getFaction();
            }
        } catch (Throwable ignored) {
        }
        if (enemyFactionApi == null && faction.factionId != null) {
            try {
                if (Global.getSector() != null) {
                    enemyFactionApi = Global.getSector().getFaction(faction.factionId);
                }
            } catch (Throwable ignored) {
            }
        }

        // Gather opposing roster from explicit test input, CombatFleetManager(1) (including casualties/retreats so
        // late snapshots still see the full initial order of battle), and/or CampaignFleet.
        List<FleetMemberAPI> enemyMembers = new ArrayList<>();
        if (explicitEnemyMembers != null && !explicitEnemyMembers.isEmpty()) {
            enemyMembers.addAll(collectUniqueMembers(explicitEnemyMembers, null, false));
        } else if (engine != null) {
            try {
                CombatFleetManagerAPI fm1 = engine.getFleetManager(1);
                if (fm1 != null) {
                    enemyMembers.addAll(collectFullSideRoster(fm1, false));
                }
            } catch (Throwable ignored) {
            }
            if (enemyMembers.isEmpty() && enemyCampaignFleet != null && enemyCampaignFleet.getFleetData() != null) {
                try {
                    enemyMembers.addAll(collectUniqueMembers(
                            enemyCampaignFleet.getFleetData().getMembersListCopy(), null, false));
                } catch (Throwable ignored) {
                }
            }
        }

        if (isDwellerEncounter(faction, enemyGroup, enemyMembers)) {
            return new EnemyWingModel(faction, null, null, null, "", new String[0],
                    List.of("Sensors have detected numerous anomalous energy signatures.",
                            "These signatures appear to be on an attack vector towards our fleet.",
                            "These have been resolved as enemy contacts."),
                    Collections.emptyList(), "", "", null, 0);
        }

        PermanentDivisionManager.MissionScenarioBundle missionBundle = PermanentDivisionManager.resolveActiveMissionScenario();
        FleetDoctrineConfig enemyDoc = (missionBundle != null && missionBundle.enemyDoctrine != null)
                ? missionBundle.enemyDoctrine
                : FactionFleetDoctrines.getDoctrineForFactionId(faction.factionId, enemyFactionApi);
        boolean enemyGroupDoctrineSynced = (enemyGroup != null)
                && (enemyGroup.battleGroupDoctrineSynced || enemyGroup.campaignDoctrineInherited);
        OtcAuthority likelyAuth = (enemyGroupDoctrineSynced && enemyGroup.authority != null)
                ? enemyGroup.authority
                : (enemyDoc != null && enemyDoc.getOtcAuthority() != null
                        ? enemyDoc.getOtcAuthority()
                        : (enemyGroup != null && enemyGroup.authority != null
                                ? enemyGroup.authority
                                : OtcAuthority.COMMAND_BY_DIRECTION));
        OperationalTemplate likelyConduct = (enemyGroupDoctrineSynced && enemyGroup.operationalAnchor != null)
                ? enemyGroup.resolveMatchingOperationalTemplate()
                : (enemyDoc != null
                        ? enemyDoc.resolveMatchingOperationalTemplate()
                        : (enemyGroup != null && enemyGroup.operationalAnchor != null
                                ? enemyGroup.resolveMatchingOperationalTemplate()
                                : OperationalTemplate.LINEAR_WARFARE));
        String conduct = likelyConduct != null ? likelyConduct.displayName : "Custom Conduct";

        int battleships = 0;
        int battlecarriers = 0;
        int fleetCarriers = 0;
        int lightEscortCarriers = 0;
        int cruisers = 0;
        int destroyers = 0;
        int frigates = 0;
        int phaseShips = 0;
        int fighterBays = 0;
        int stations = 0;
        int combatTotal = 0;
        int omegaHulls = 0;
        boolean hasAiCoreCommander = (enemyGroup != null && enemyGroup.useConvergence);
        float enemyRoughPower = 0f;

        for (FleetMemberAPI m : enemyMembers) {
            if (m == null || m.isFighterWing()) continue;
            ShipHullSpecAPI hull = m.getHullSpec();
            if (hull == null) continue;
            if (m.isStation()) {
                stations++;
                enemyRoughPower += 65f;
                continue;
            }
            if (m.isCivilian() && hull.getFighterBays() <= 0) continue;

            combatTotal++;
            String base = hull.getBaseHullId();
            if (base == null || base.isEmpty()) base = hull.getHullId();
            if (OmegaOtc.isOmegaHull(base)) omegaHulls++;
            HullSize hs = hull.getHullSize();
            int bays = countMemberFighterBays(m, hull);
            fighterBays += bays;
            boolean isPhase = hull.isPhase();
            if (isPhase) phaseShips++;

            if (!hasAiCoreCommander && isAiCoreMember(m)) {
                hasAiCoreCommander = true;
            }

            if (hs == HullSize.CAPITAL_SHIP) {
                enemyRoughPower += 40f;
                if (bays >= 4 && isDedicatedCarrierHull(hull)) {
                    fleetCarriers++;
                } else if (bays >= 2) {
                    battlecarriers++;
                } else {
                    battleships++;
                }
            } else if (hs == HullSize.CRUISER) {
                enemyRoughPower += 22f;
                if (bays >= 2 && isDedicatedCarrierHull(hull)) {
                    lightEscortCarriers++;
                } else {
                    cruisers++;
                }
            } else if (hs == HullSize.DESTROYER) {
                enemyRoughPower += 10f;
                if (bays >= 2 && isDedicatedCarrierHull(hull)) {
                    lightEscortCarriers++;
                } else {
                    destroyers++;
                }
            } else if (hs == HullSize.FRIGATE) {
                enemyRoughPower += 4.5f;
                frigates++;
            }
        }

        // Omega contacts resolve normally. Never predict command, formation or tactics from the hulls.
        if ("omega".equalsIgnoreCase(faction.factionId) || (enemyGroup != null && "omega".equalsIgnoreCase(enemyGroup.factionId))
                || (combatTotal > 0 && omegaHulls == combatTotal && stations == 0)) {
            List<String> counts = new ArrayList<>();
            addContactCount(counts, battleships + battlecarriers + fleetCarriers, "capital ship");
            addContactCount(counts, cruisers, "cruiser");
            addContactCount(counts, lightEscortCarriers, "light carrier");
            addContactCount(counts, destroyers, "destroyer");
            addContactCount(counts, frigates, "frigate");
            addContactCount(counts, stations, "orbital station");
            String count = String.join(", ", counts);
            String contacts = count.isEmpty() ? "No combat ships identified." : "Sensors have identified " + count + ".";
            return new EnemyWingModel(faction, null, null, null, "Command scheme and doctrine unknown.",
                    new String[0], List.of(contacts), List.of(count), "", "", null, combatTotal + stations);
        }

        // Check faction AI-core / Convergence heritage even if commander isn't tagged on member
        String fidLo = (faction.factionId != null) ? faction.factionId.toLowerCase(Locale.ROOT) : "";
        if (!hasAiCoreCommander && ("remnant".equals(fidLo) || "threat".equals(fidLo)
                || "omega".equals(fidLo) || "derelict".equals(fidLo) || "mess".equals(fidLo))) {
            hasAiCoreCommander = true;
        }

        String doctrineLine = combatTotal == 0 ? "Enemy doctrine unknown."
                : "The enemy fleet will likely operate under " + likelyAuth.dropdownLabel + " with " + conduct + ".";
        String[] doctrineHighlights = combatTotal == 0 ? new String[0] : new String[]{likelyAuth.dropdownLabel, conduct};

        List<String> intelLines = new ArrayList<>();
        List<String> intelHighlights = new ArrayList<>();

        if (stations > 0) {
            intelLines.add("The enemy defenses are anchored by an orbital station that will support the opposing battle line.");
            intelHighlights.add("orbital station");
        }

        int totalCapitals = battleships + battlecarriers;
        if (totalCapitals > 0) {
            if (battlecarriers > 0 && battleships > 0) {
                String capStr = totalCapitals + " capital warships (" + battleships
                        + (battleships == 1 ? " battleship, " : " battleships, ")
                        + battlecarriers + (battlecarriers == 1 ? " battlecarrier)" : " battlecarriers)");
                intelLines.add("The enemy fleet can deploy up to " + capStr + " to anchor its heavy line.");
                intelHighlights.add(capStr);
            } else if (battlecarriers > 0) {
                String bcStr = battlecarriers + (battlecarriers == 1 ? " battlecarrier" : " battlecarriers");
                intelLines.add("The enemy fleet can deploy up to " + bcStr + " to anchor its battle line and launch strike craft.");
                intelHighlights.add(bcStr);
            } else {
                String bbStr = battleships + (battleships == 1 ? " battleship" : " battleships");
                intelLines.add("The enemy fleet can deploy up to " + bbStr + " to anchor its heavy gunline.");
                intelHighlights.add(bbStr);
            }
        } else if (combatTotal > 0) {
            intelLines.add("Sensors have detected no enemy battleships in the opposing order of battle.");
            intelHighlights.add("");
        }

        int totalCarriers = fleetCarriers + lightEscortCarriers + battlecarriers;
        if (totalCarriers > 0 && fighterBays >= 3) {
            String cvStr = totalCarriers + (totalCarriers == 1 ? " carrier" : " carriers")
                    + " (" + fighterBays + " fighter bays)";
            intelLines.add("The opposing force includes a strike wing of " + cvStr + ", so the enemy will likely launch coordinated voidstrikes.");
            intelHighlights.add(cvStr);
        }

        if (cruisers >= 4) {
            String cruStr = cruisers + " cruisers";
            intelLines.add("The enemy main line is backed by a heavy cruiser backbone of " + cruStr + " that will carry much of the gunnery weight.");
            intelHighlights.add(cruStr);
        } else if (cruisers >= 1 && totalCapitals == 0) {
            String cruStr = cruisers + (cruisers == 1 ? " cruiser" : " cruisers");
            intelLines.add("The enemy's main surface strength rests on " + cruStr + ", which will form the core of the opposing line.");
            intelHighlights.add(cruStr);
        }

        int lightTotal = destroyers + frigates;
        if (lightTotal >= 8 || (combatTotal >= 6 && lightTotal >= combatTotal * 0.55f)) {
            String light = destroyers == 0 ? "frigates" : frigates == 0 ? "destroyers" : "destroyers and other light warships";
            intelLines.add("The enemy has a large force of " + light + " (" + lightTotal + " hulls) that will contest objectives and probe our flanks.");
            intelHighlights.add(light);
        } else if (lightTotal >= 3) {
            if (destroyers > 0 && frigates > 0) {
                intelLines.add("The enemy main body will be screened by " + destroyers
                        + (destroyers == 1 ? " destroyer and " : " destroyers and ")
                        + frigates + (frigates == 1 ? " frigate." : " frigates."));
            } else if (destroyers > 0) {
                intelLines.add("The enemy main body will be screened by " + destroyers + " destroyers.");
            } else {
                intelLines.add("The enemy main body will be screened by " + frigates + " frigates.");
            }
            intelHighlights.add("");
        } else if (combatTotal == 0 && stations == 0) {
            intelLines.add("No combat ships identified. Strength unknown.");
            intelHighlights.add("");
        }

        if (phaseShips >= 2 && (combatTotal <= 8 || phaseShips >= combatTotal * 0.22f)) {
            String phStr = phaseShips + " phase warships";
            intelLines.add("The enemy brings a notable phase contingent of " + phStr + " that will look for rapid flank ambushes.");
            intelHighlights.add(phStr);
        }

        if (hasAiCoreCommander) {
            intelLines.add("Sensors have detected a Convergence OTC command link, so the enemy fleet will respond with rapid, tightly timed maneuvers.");
            intelHighlights.add("Convergence OTC");
        }

        // Predict enemy opening FleetWideFormation using real doctrine + OtcAI auto-formation logic
        float playerRoughPower = estimateRoughRosterPower(playerReferenceMembers);
        float enemyForceRatio = (playerRoughPower > 1f && enemyRoughPower > 1f)
                ? (enemyRoughPower / playerRoughPower)
                : 1.0f;
        FleetWideFormation likelyForm = combatTotal < 2 ? null : resolveEnemyLikelyFormation(
                enemyDoc, enemyGroup, totalCapitals, cruisers, totalCarriers, lightTotal, hasAiCoreCommander, enemyForceRatio);
        String formationLine = likelyForm != null ? "The enemy fleet will likely deploy in " + likelyForm.displayName + " at the start of the engagement." : "";
        String formationHighlight = likelyForm != null ? likelyForm.displayName : "";

        return new EnemyWingModel(
                faction,
                likelyAuth,
                likelyConduct,
                likelyForm,
                doctrineLine,
                doctrineHighlights,
                intelLines,
                intelHighlights,
                formationLine,
                formationHighlight,
                null,
                combatTotal + stations);
    }

    private static FleetWideFormation resolveEnemyLikelyFormation(
            FleetDoctrineConfig enemyDoc,
            BattleGroupState enemyGroup,
            int capitals,
            int cruisers,
            int carriers,
            int lightTotal,
            boolean useConvergence,
            float enemyForceRatio) {
        if (enemyGroup != null && enemyGroup.activeFleetWideFormation != null
                && enemyGroup.activeFleetWideFormation != FleetWideFormation.DOCTRINAL_AUTO) {
            return enemyGroup.activeFleetWideFormation;
        }
        if (enemyDoc != null && enemyDoc.getFleetWideFormation() != null
                && enemyDoc.getFleetWideFormation() != FleetWideFormation.DOCTRINAL_AUTO) {
            return enemyDoc.getFleetWideFormation();
        }
        int estHeavyLineDivs = (capitals >= 1 ? Math.max(1, (capitals + 3) / 4) : 0)
                + (cruisers >= 2 ? Math.max(1, (cruisers + 3) / 4) : 0);
        int estFastFlankDivs = (lightTotal >= 2 ? Math.max(1, (lightTotal + 3) / 4) : 0);
        int estTotalDivs = estHeavyLineDivs + estFastFlankDivs + (carriers > 0 ? 1 : 0);
        boolean hasCarrier = carriers > 0;

        if (hasCarrier && enemyForceRatio < 0.92f) {
            return FleetWideFormation.FLEET_PROTECTIVE_BASTION;
        }
        if (useConvergence && estFastFlankDivs >= 2 && estTotalDivs >= 3) {
            return FleetWideFormation.CRESCENT_HORNS;
        }
        if ((enemyForceRatio >= 1.22f && estTotalDivs >= 3)
                || (estHeavyLineDivs >= 2 && enemyForceRatio >= 1.05f && estTotalDivs >= 3)) {
            return FleetWideFormation.GRAND_WEDGE_SPEARHEAD;
        }
        if (enemyForceRatio < 0.80f && estTotalDivs >= 3) {
            return FleetWideFormation.REFUSED_FLANK_OBLIQUE;
        }
        if (hasCarrier && estTotalDivs >= 3) {
            return FleetWideFormation.CHECKERBOARD_QUINCUNX;
        }
        return FleetWideFormation.GRAND_LINE_ABREAST;
    }

    private static FleetWideFormation previewAutoFormationForMembers(
            List<FleetMemberAPI> members,
            List<SelectedDivEntry> entries,
            boolean useConvergence,
            float forceRatio) {
        boolean hasCarrier = false;
        int heavyLine = 0;
        int fastFlankers = 0;
        for (SelectedDivEntry e : entries) {
            if (e.carrier) hasCarrier = true;
            if (e.heavyLine) heavyLine++;
            if (e.fastLight || e.mainMission == DivisionMissionType.ENVELOPMENT) fastFlankers++;
        }
        int n = entries.size();
        if (hasCarrier && forceRatio < 0.92f) return FleetWideFormation.FLEET_PROTECTIVE_BASTION;
        if (useConvergence && fastFlankers >= 2 && n >= 3) return FleetWideFormation.CRESCENT_HORNS;
        if ((forceRatio >= 1.22f && n >= 3) || (heavyLine >= 2 && forceRatio >= 1.05f && n >= 3)) {
            return FleetWideFormation.GRAND_WEDGE_SPEARHEAD;
        }
        if (forceRatio < 0.80f && n >= 3) return FleetWideFormation.REFUSED_FLANK_OBLIQUE;
        if (hasCarrier && n >= 3) return FleetWideFormation.CHECKERBOARD_QUINCUNX;
        return FleetWideFormation.GRAND_LINE_ABREAST;
    }

    // -------------------------------------------------------------------------
    // Panel Builders (CustomPanelAPI mounted on widgetPanel)
    // -------------------------------------------------------------------------

    public static CustomPanelAPI createPlayerWingPanel(
            final PlayerWingModel model,
            final float width,
            final float maxHeight,
            final boolean showCloseButton,
            final Runnable onCloseClicked) {
        final float headerH = 22f;
        final float flagH = 58f;
        final float flagW = 92f;
        final float pad = 12f;
        final float contentW = Math.max(180f, width - pad * 2f);
        final float bannerBlockH = flagH + 14f;
        final float bodyTopY = headerH + bannerBlockH;

        final float estimatedBodyH = estimatePlayerBodyHeight(model, contentW);
        final float panelH = Math.max(280f, maxHeight);
        final float scrollH = Math.max(140f, panelH - bodyTopY - 8f);
        final boolean needScroll = (estimatedBodyH + 12f) > scrollH;

        final CustomPanelAPI[] panelRef = new CustomPanelAPI[1];
        final ButtonAPI[] closeBtnRef = new ButtonAPI[1];
        final Color accent = playerBlue();
        final Color bright = safeColor(model.faction.brightColor, GOLD_BRACKET);

        BaseCustomUIPanelPlugin plugin = new BaseCustomUIPanelPlugin() {
            @Override
            public void advance(float amount) {
                ButtonAPI cb = closeBtnRef[0];
                if (cb != null && cb.isChecked()) {
                    cb.setChecked(false);
                    if (onCloseClicked != null) onCloseClicked.run();
                }
            }

            @Override
            public void renderBelow(float alphaMult) {
                CustomPanelAPI self = panelRef[0];
                if (self == null || self.getPosition() == null) return;
                renderWingFrameAndFlag(
                        self.getPosition(),
                        headerH,
                        pad,
                        flagW,
                        flagH,
                        bannerBlockH,
                        model.faction.flagSpritePath,
                        accent,
                        alphaMult);
            }
        };

        CustomPanelAPI panel = Global.getSettings().createCustom(width, panelH, plugin);
        panelRef[0] = panel;

        // Top header bar title
        LabelAPI barLbl = Global.getSettings().createLabel("FRIENDLY ORDER OF BATTLE", Fonts.ORBITRON_12);
        barLbl.setColor(GOLD_BRACKET);
        DivisionDeploymentDialogOrganizer.assertCoolTacticalFonts(barLbl);
        panel.addComponent((UIComponentAPI) barLbl)
                .setSize(width - (showCloseButton ? 44f : 20f), 16f)
                .inTL(10f, 3f);

        // Faction name beside flag
        float nameX = pad + flagW + 10f;
        float nameW = Math.max(90f, width - nameX - pad);
        LabelAPI facLbl = Global.getSettings().createLabel("", Fonts.ORBITRON_20AA);
        facLbl.setColor(bright);
        DivisionDeploymentDialogOrganizer.assertCoolTacticalFonts(facLbl);
        String fittedFac = CampaignFleetTooltipOrganizer.fitSingleLineToWidth(
                model.faction.displayName, facLbl, nameW);
        facLbl.setText(fittedFac);
        panel.addComponent((UIComponentAPI) facLbl).setSize(nameW, 22f).inTL(nameX, headerH + 12f);

        if (model.faction.commissioned) {
            LabelAPI commLbl = Global.getSettings().createLabel("Commissioned", Fonts.GROUP_NUM_FONT);
            commLbl.setColor(MUTED_TEXT);
            DivisionDeploymentDialogOrganizer.assertCoolTacticalFonts(commLbl);
            panel.addComponent((UIComponentAPI) commLbl).setSize(nameW, 15f).inTL(nameX, headerH + 36f);
        }

        // Scrollable content body
        TooltipMakerAPI body = panel.createUIElement(contentW, scrollH, needScroll);
        // Golden [OTC + CoB] + Posture Title
        String headerLine = (model.bracketTag + " - " + model.postureTitle).replace("%", "%%");
        LabelAPI postureLbl = body.addPara(headerLine, 2f, Color.WHITE, GOLD_BRACKET, model.bracketTag);
        postureLbl.setColor(CYAN_ACCENT);
        postureLbl.setHighlight(model.bracketTag);
        postureLbl.setHighlightColor(GOLD_BRACKET);

        // Coupling description
        body.addPara(model.postureSummary.replace("%", "%%"), BODY_TEXT, 5f);

        body.addSectionHeading("Battle Plan", GOLD_BRACKET, new Color(22, 36, 52, 210), Alignment.LMID, 10f);

        for (int i = 0; i < model.outcomeLines.size(); i++) {
            String line = model.outcomeLines.get(i);
            String hl = (i < model.outcomeHighlights.size()) ? model.outcomeHighlights.get(i) : "";
            float padTop = (i == 0) ? 6f : 5f;
            if (hl != null && !hl.isEmpty() && line.contains(hl)) {
                body.addPara(line.replace("%", "%%"), padTop, OUTCOME_TEXT, HIGHLIGHT_TEAL, hl);
            } else {
                body.addPara(line.replace("%", "%%"), model.selectedShipCount == 0 ? MUTED_TEXT : OUTCOME_TEXT, padTop);
            }
        }

        if (model.formationFooter != null && !model.formationFooter.isEmpty()) {
            body.addPara(model.formationFooter.replace("%", "%%"), MUTED_TEXT, 10f);
        }

        panel.addUIElement(body).inTL(pad, bodyTopY);

        if (showCloseButton) {
            TooltipMakerAPI closeUi = panel.createUIElement(28f, headerH, false);
            closeBtnRef[0] = closeUi.addButton("X", "CLOSE_LEFT_WING", GOLD_BRACKET, new Color(26, 36, 48),
                    Alignment.MID, CutStyle.ALL, 20f, 16f, 0f);
            closeBtnRef[0].getPosition().inTL(2f, 3f);
            panel.addUIElement(closeUi).inTL(width - 26f, 0f);
        }

        return panel;
    }

    public static CustomPanelAPI createEnemyWingPanel(
            final EnemyWingModel model,
            final float width,
            final float maxHeight,
            final boolean showCloseButton,
            final Runnable onCloseClicked) {
        final float headerH = 22f;
        final float flagH = 58f;
        final float flagW = 92f;
        final float pad = 12f;
        final float contentW = Math.max(180f, width - pad * 2f);
        final float bannerBlockH = model.isSensorReportOnly() ? 0f : flagH + 14f;
        final float bodyTopY = headerH + bannerBlockH;

        final float estimatedBodyH = estimateEnemyBodyHeight(model, contentW);
        final float panelH = Math.max(260f, maxHeight);
        final float scrollH = Math.max(130f, panelH - bodyTopY - 8f);
        final boolean needScroll = (estimatedBodyH + 12f) > scrollH;

        final CustomPanelAPI[] panelRef = new CustomPanelAPI[1];
        final ButtonAPI[] closeBtnRef = new ButtonAPI[1];
        final Color accent = playerBlue();
        final Color bright = safeColor(model.faction.brightColor, ENEMY_ACCENT);

        BaseCustomUIPanelPlugin plugin = new BaseCustomUIPanelPlugin() {
            @Override
            public void advance(float amount) {
                ButtonAPI cb = closeBtnRef[0];
                if (cb != null && cb.isChecked()) {
                    cb.setChecked(false);
                    if (onCloseClicked != null) onCloseClicked.run();
                }
            }

            @Override
            public void renderBelow(float alphaMult) {
                CustomPanelAPI self = panelRef[0];
                if (self == null || self.getPosition() == null) return;
                renderWingFrameAndFlag(
                        self.getPosition(),
                        headerH,
                        pad,
                        flagW,
                        flagH,
                        bannerBlockH,
                        model.faction.flagSpritePath,
                        accent,
                        alphaMult);
            }
        };

        CustomPanelAPI panel = Global.getSettings().createCustom(width, panelH, plugin);
        panelRef[0] = panel;

        LabelAPI barLbl = Global.getSettings().createLabel("HOSTILE INTELLIGENCE", Fonts.ORBITRON_12);
        barLbl.setColor(ENEMY_ACCENT);
        DivisionDeploymentDialogOrganizer.assertCoolTacticalFonts(barLbl);
        panel.addComponent((UIComponentAPI) barLbl)
                .setSize(width - (showCloseButton ? 44f : 20f), 16f)
                .inTL(10f, 3f);

        TooltipMakerAPI body = panel.createUIElement(contentW, scrollH, needScroll);
        if (!model.isSensorReportOnly()) {
            float nameX = pad + flagW + 10f;
            float nameW = Math.max(90f, width - nameX - pad);
            LabelAPI facLbl = Global.getSettings().createLabel("", Fonts.ORBITRON_20AA);
            facLbl.setColor(bright);
            DivisionDeploymentDialogOrganizer.assertCoolTacticalFonts(facLbl);
            String fittedFac = CampaignFleetTooltipOrganizer.fitSingleLineToWidth(
                    model.faction.displayName, facLbl, nameW);
            facLbl.setText(fittedFac);
            panel.addComponent((UIComponentAPI) facLbl).setSize(nameW, 22f).inTL(nameX, headerH + 16f);

            // Expected OTC Authority + Conduct of Battle
            if (model.doctrineHighlights != null && model.doctrineHighlights.length >= 2) {
                body.addPara(
                        model.doctrineLine.replace("%", "%%"),
                        2f,
                        OUTCOME_TEXT,
                        GOLD_BRACKET,
                        model.doctrineHighlights[0],
                        model.doctrineHighlights[1]);
            } else {
                body.addPara(model.doctrineLine.replace("%", "%%"), OUTCOME_TEXT, 2f);
            }

            body.addSectionHeading("Opposing Force Assessment", ENEMY_ACCENT, new Color(22, 36, 52, 210), Alignment.LMID, 10f);
        }

        for (int i = 0; i < model.intelLines.size(); i++) {
            String line = model.intelLines.get(i);
            String hl = (i < model.intelHighlights.size()) ? model.intelHighlights.get(i) : "";
            float padTop = (i == 0) ? 6f : 5f;
            if (hl != null && !hl.isEmpty() && line.contains(hl)) {
                body.addPara(line.replace("%", "%%"), padTop, BODY_TEXT, GOLD_BRACKET, hl);
            } else {
                body.addPara(line.replace("%", "%%"), BODY_TEXT, padTop);
            }
        }

        if (!model.isSensorReportOnly()) {
            // Likely opening fleet formation
            if (model.formationHighlight != null && !model.formationHighlight.isEmpty()
                    && model.formationLine.contains(model.formationHighlight)) {
                body.addPara(
                        model.formationLine.replace("%", "%%"),
                        9f,
                        OUTCOME_TEXT,
                        GOLD_BRACKET,
                        model.formationHighlight);
            } else {
                if (!model.formationLine.isEmpty()) body.addPara(model.formationLine.replace("%", "%%"), OUTCOME_TEXT, 9f);
            }

            if (model.traitNote != null && !model.traitNote.isEmpty()) {
                body.addPara(model.traitNote.replace("%", "%%"), MUTED_TEXT, 7f);
            }
        }

        panel.addUIElement(body).inTL(pad, bodyTopY);

        if (showCloseButton) {
            TooltipMakerAPI closeUi = panel.createUIElement(28f, headerH, false);
            closeBtnRef[0] = closeUi.addButton("X", "CLOSE_RIGHT_WING", ENEMY_ACCENT, new Color(26, 36, 48),
                    Alignment.MID, CutStyle.ALL, 20f, 16f, 0f);
            closeBtnRef[0].getPosition().inTL(2f, 3f);
            panel.addUIElement(closeUi).inTL(width - 26f, 0f);
        }

        return panel;
    }

    private static void renderWingFrameAndFlag(
            PositionAPI pos,
            float headerH,
            float pad,
            float flagW,
            float flagH,
            float bannerBlockH,
            String flagSpritePath,
            Color accent,
            float alphaMult) {
        float x = pos.getX();
        float y = pos.getY();
        float w = pos.getWidth();
        float h = pos.getHeight();
        float ar = accent.getRed() / 255f;
        float ag = accent.getGreen() / 255f;
        float ab = accent.getBlue() / 255f;

        GL11.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
        GL11.glDisable(GL11.GL_TEXTURE_2D);
        GL11.glEnable(GL11.GL_BLEND);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);

        // Dark tactical background
        GL11.glColor4f(0.02f, 0.05f, 0.09f, 0.94f * alphaMult);
        GL11.glBegin(GL11.GL_QUADS);
        GL11.glVertex2f(x, y);
        GL11.glVertex2f(x + w, y);
        GL11.glVertex2f(x + w, y + h);
        GL11.glVertex2f(x, y + h);
        GL11.glEnd();

        // Top header bar fill
        GL11.glColor4f(ar * 0.22f, ag * 0.24f, ab * 0.28f, 0.90f * alphaMult);
        GL11.glBegin(GL11.GL_QUADS);
        GL11.glVertex2f(x + 1f, y + h - headerH);
        GL11.glVertex2f(x + w - 1f, y + h - headerH);
        GL11.glVertex2f(x + w - 1f, y + h - 1f);
        GL11.glVertex2f(x + 1f, y + h - 1f);
        GL11.glEnd();

        // Subtle divider below faction banner
        float sepY = y + h - headerH - bannerBlockH + 4f;
        GL11.glLineWidth(1.0f);
        GL11.glColor4f(ar, ag, ab, 0.35f * alphaMult);
        GL11.glBegin(GL11.GL_LINES);
        GL11.glVertex2f(x + pad, sepY);
        GL11.glVertex2f(x + w - pad, sepY);
        GL11.glEnd();

        // Outer border
        GL11.glLineWidth(1.5f);
        GL11.glColor4f(ar, ag, ab, 0.72f * alphaMult);
        GL11.glBegin(GL11.GL_LINE_LOOP);
        GL11.glVertex2f(x + 1f, y + 1f);
        GL11.glVertex2f(x + w - 1f, y + 1f);
        GL11.glVertex2f(x + w - 1f, y + h - 1f);
        GL11.glVertex2f(x + 1f, y + h - 1f);
        GL11.glEnd();
        GL11.glPopAttrib();

        if (bannerBlockH <= 0f) return;
        // Faction flag sprite in top-left banner slot
        float flagX = x + pad;
        float flagBottomY = y + h - headerH - 6f - flagH;
        float flagCx = flagX + flagW * 0.5f;
        float flagCy = flagBottomY + flagH * 0.5f;
        if (flagSpritePath != null && !flagSpritePath.isEmpty()) {
            try {
                SpriteAPI sp = Global.getSettings().getSprite(flagSpritePath);
                if (sp != null) {
                    float prevW = sp.getWidth();
                    float prevH = sp.getHeight();
                    float prevAlpha = sp.getAlphaMult();
                    float srcAspect = (prevH > 1f) ? (prevW / prevH) : (flagW / flagH);
                    float drawW = flagW;
                    float drawH = flagH;
                    if (srcAspect > (flagW / flagH)) {
                        drawH = flagW / srcAspect;
                    } else {
                        drawW = flagH * srcAspect;
                    }
                    sp.setSize(drawW, drawH);
                    sp.setAlphaMult(alphaMult);
                    sp.renderAtCenter(flagCx, flagCy);
                    sp.setSize(prevW, prevH);
                    sp.setAlphaMult(prevAlpha);
                }
            } catch (Throwable ignored) {
            }
        }

        // Crisp 1px frame around flag slot
        GL11.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
        GL11.glDisable(GL11.GL_TEXTURE_2D);
        GL11.glEnable(GL11.GL_BLEND);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        GL11.glLineWidth(1.0f);
        GL11.glColor4f(ar, ag, ab, 0.55f * alphaMult);
        GL11.glBegin(GL11.GL_LINE_LOOP);
        GL11.glVertex2f(flagX, flagBottomY);
        GL11.glVertex2f(flagX + flagW, flagBottomY);
        GL11.glVertex2f(flagX + flagW, flagBottomY + flagH);
        GL11.glVertex2f(flagX, flagBottomY + flagH);
        GL11.glEnd();
        GL11.glPopAttrib();
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private static float estimatePlayerBodyHeight(PlayerWingModel model, float contentW) {
        float charsPerLine = Math.max(24f, contentW / 7.2f);
        float h = 8f;
        h += Math.max(1, (int) Math.ceil((model.bracketTag.length() + model.postureTitle.length() + 3) / charsPerLine)) * 17f;
        h += 6f + Math.max(2, (int) Math.ceil(model.postureSummary.length() / charsPerLine)) * 16f;
        h += 32f; // section heading
        for (String line : model.outcomeLines) {
            h += 6f + Math.max(1, (int) Math.ceil(line.length() / charsPerLine)) * 16f;
        }
        if (model.formationFooter != null && !model.formationFooter.isEmpty()) {
            h += 14f + Math.max(1, (int) Math.ceil(model.formationFooter.length() / charsPerLine)) * 15f;
        }
        return h + 14f;
    }

    private static float estimateEnemyBodyHeight(EnemyWingModel model, float contentW) {
        float charsPerLine = Math.max(24f, contentW / 7.2f);
        float h = 8f;
        if (!model.isSensorReportOnly()) {
            h += Math.max(1, (int) Math.ceil(model.doctrineLine.length() / charsPerLine)) * 17f;
            h += 32f; // section heading
            h += 10f + Math.max(1, (int) Math.ceil(model.formationLine.length() / charsPerLine)) * 17f;
        }
        for (String line : model.intelLines) {
            h += 6f + Math.max(1, (int) Math.ceil(line.length() / charsPerLine)) * 16f;
        }
        if (model.traitNote != null && !model.traitNote.isEmpty()) {
            h += 8f + Math.max(1, (int) Math.ceil(model.traitNote.length() / charsPerLine)) * 15f;
        }
        return h + 14f;
    }

    public static boolean isDwellerModel(EnemyWingModel model) {
        return model != null
                && model.totalEnemyShips == 0
                && model.doctrineLine != null && model.doctrineLine.isEmpty()
                && model.intelLines != null && !model.intelLines.isEmpty();
    }

    static List<FleetMemberAPI> collectFullSideRoster(CombatFleetManagerAPI fm, boolean excludeAllies) {
        List<FleetMemberAPI> out = new ArrayList<>();
        if (fm == null) return out;
        Set<String> seen = new HashSet<>();
        try { addUniqueInto(fm.getDeployedCopy(), out, seen, excludeAllies); } catch (Throwable ignored) {}
        try { addUniqueInto(fm.getReservesCopy(), out, seen, excludeAllies); } catch (Throwable ignored) {}
        try { addUniqueInto(fm.getDisabledCopy(), out, seen, excludeAllies); } catch (Throwable ignored) {}
        try { addUniqueInto(fm.getDestroyedCopy(), out, seen, excludeAllies); } catch (Throwable ignored) {}
        try { addUniqueInto(fm.getRetreatedCopy(), out, seen, excludeAllies); } catch (Throwable ignored) {}
        return out;
    }

    private static List<FleetMemberAPI> collectUniqueMembers(
            List<FleetMemberAPI> a,
            List<FleetMemberAPI> b,
            boolean excludeAllies) {
        List<FleetMemberAPI> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        addUniqueInto(a, out, seen, excludeAllies);
        addUniqueInto(b, out, seen, excludeAllies);
        return out;
    }

    private static void addUniqueInto(
            List<FleetMemberAPI> src,
            List<FleetMemberAPI> out,
            Set<String> seen,
            boolean excludeAllies) {
        if (src == null) return;
        for (FleetMemberAPI m : src) {
            if (m == null) continue;
            if (excludeAllies && m.isAlly()) continue;
            String id = m.getId();
            if (id != null && !seen.add(id)) continue;
            out.add(m);
        }
    }

    static int countMemberFighterBays(FleetMemberAPI m, ShipHullSpecAPI hull) {
        int bays = (hull != null) ? hull.getFighterBays() : 0;
        try {
            ShipVariantAPI v = m.getVariant();
            if (v != null && v.getFittedWings() != null) {
                bays = Math.max(bays, v.getFittedWings().size());
            }
        } catch (Throwable ignored) {
        }
        return Math.max(0, bays);
    }

    private static boolean isDedicatedCarrierHull(ShipHullSpecAPI hull) {
        if (hull == null) return false;
        try {
            if (hull.getHints() != null) {
                for (ShipHullSpecAPI.ShipTypeHints h : hull.getHints()) {
                    if (h == ShipHullSpecAPI.ShipTypeHints.CARRIER) return true;
                }
            }
        } catch (Throwable ignored) {
        }
        return hull.getFighterBays() >= 3;
    }

    private static boolean isAiCoreMember(FleetMemberAPI m) {
        if (m == null) return false;
        try {
            if (m.getCaptain() != null && m.getCaptain().isAICore()) return true;
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static float estimateRoughRosterPower(List<FleetMemberAPI> members) {
        if (members == null || members.isEmpty()) return 0f;
        float sum = 0f;
        for (FleetMemberAPI m : members) {
            if (m == null || m.isFighterWing() || m.getHullSpec() == null) continue;
            if (m.isCivilian() && m.getHullSpec().getFighterBays() <= 0) continue;
            HullSize hs = m.getHullSpec().getHullSize();
            if (hs == HullSize.CAPITAL_SHIP) sum += 40f;
            else if (hs == HullSize.CRUISER) sum += 22f;
            else if (hs == HullSize.DESTROYER) sum += 10f;
            else if (hs == HullSize.FRIGATE) sum += 4.5f;
        }
        return sum;
    }

    private static String safeTrim(String s) {
        return (s != null) ? s.trim() : "";
    }

    private static Color safeColor(Color c, Color fallback) {
        return (c != null) ? c : fallback;
    }

    private static String capitalizeFactionName(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        if (Character.isLowerCase(raw.charAt(0))) {
            return Character.toUpperCase(raw.charAt(0)) + raw.substring(1);
        }
        return raw;
    }

    private static String prettifyFactionId(String id) {
        if (id == null || id.trim().isEmpty()) return "Unknown Force";
        String[] parts = id.trim().replace('_', ' ').split("\\s+");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (parts[i].isEmpty()) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(Character.toUpperCase(parts[i].charAt(0)));
            if (parts[i].length() > 1) sb.append(parts[i].substring(1));
        }
        return sb.toString();
    }
}
