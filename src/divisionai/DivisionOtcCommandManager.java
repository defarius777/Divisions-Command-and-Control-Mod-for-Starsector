package divisionai;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.characters.PersonAPI;
import com.fs.starfarer.api.combat.CombatEngineAPI;
import com.fs.starfarer.api.combat.CombatFleetManagerAPI;
import com.fs.starfarer.api.combat.CombatTaskManagerAPI;
import com.fs.starfarer.api.combat.CombatUIAPI;
import com.fs.starfarer.api.combat.MutableStat;
import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.api.fleet.FleetMemberAPI;
import com.fs.starfarer.api.util.Misc;
import divisionai.DivisionModel.BattleGroupState;
import divisionai.DivisionModel.CommanderProfile;
import divisionai.DivisionModel.DivisionState;
import divisionai.DivisionNomenclature.NomenclatureCategory;
import org.lwjgl.util.vector.Vector2f;
import java.util.Collections;
import java.util.Comparator;
import divisionai.PermanentDivisionManager.PermanentDivisionSpec;
import org.apache.log4j.Logger;

import java.awt.Color;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Fleet OTC (Overall Tactical Commander) reassignment & command-disruption state machine.
 */
public class DivisionOtcCommandManager {

    private static final Logger LOG = Global.getLogger(DivisionOtcCommandManager.class);

    public static final float OTC_REASSIGN_COMMAND_POINT_COST_FRACTION = 0.75f;
    public static final float FLEET_COMMANDER_FLAGSHIP_LOSS_BLACKOUT_SECONDS = 60.0f;
    public static final float CONVERGENCE_FLAGSHIP_LOSS_SECONDS = 20.0f;
    public static final float CONVERGENCE_OTC_LOSS_SECONDS = 10.0f;
    public static final float LOWER_COMMANDER_FLAGSHIP_LOSS_BLACKOUT_SECONDS = 30.0f;
    public static final float OTC_NOT_DEPLOYED_MAX_CP_MULT = 0.25f;
    public static final float OTC_NOT_DEPLOYED_CP_RATE_MULT = 0.50f;
    public static final String OTC_NOT_DEPLOYED_MAX_CP_MOD_ID = "divisionai_otc_not_deployed_max_cp";
    public static final String OTC_NOT_DEPLOYED_CP_RATE_MOD_ID = "divisionai_otc_not_deployed_cp_rate";
    public static final String OTC_PRE_DEPLOY_WARNING_TEXT =
            "OTC NOT DEPLOYED (-75% Max CP, -50% Regen)";
    public static final String OTC_PANEL_NOT_DEPLOYED_WARNING_TEXT =
            "OTC NOT DEPLOYED (-75% Max CP, -50% Regen)";
    private static final Object OTC_NOT_DEPLOYED_HUD_STATUS_KEY = new Object();

    /** Tracks the player's explicitly chosen OTC FleetMemberAPI id across pre-battle and mid-battle UI refreshes. */
    private static String preferredPlayerOtcMemberId = null;
    /** Tracks the player's auto-selected OTC FleetMemberAPI id so it stays sticky across pre-battle and into battle. */
    private static String autoSelectedPlayerOtcMemberId = null;
    private static boolean explicitPlayerOtcChoiceMade = false;
    private static boolean playerShipStickyOtcActive = false;
    /** True once the player's OTC becomes an Alpha Core during battle (deliberate swap, Convergence, or deployed start). */
    private static boolean playerAlphaCoreLockedInBattle = false;
    /** True when the player's OTC ship was destroyed and the game is paused awaiting replacement OTC selection. */
    private static boolean emergencyPlayerOtcSelectionPending = false;
    /** True when the UI should automatically pop open the OTC Selection Window on the current frame. */
    private static boolean emergencyModalAutoOpenRequested = false;

    /** Snapshot of an eligible OTC candidate ship/member. */
    public static class OtcCandidate {
        public final FleetMemberAPI member;
        public final ShipAPI ship;
        public final String memberId;
        public final String shipId;
        public final String shipName;
        public final String hullName;
        public final String commanderName;
        public final String personalityId;
        public final String personalityDisplay;
        public final String portraitSpritePath;
        public final String assignmentLabel;
        public final String divisionId;
        public final String divisionTitle;
        public final PermanentDivisionManager.DivisionFormation divisionFormation;
        public final boolean inDivision;
        public final boolean isFlagshipDivision;
        public final boolean alphaCore;
        public final boolean divisionLeader;
        public final boolean subordinateInDivision;
        public final boolean independent;

        public OtcCandidate(
                FleetMemberAPI member,
                ShipAPI ship,
                String assignmentLabel,
                boolean divisionLeader,
                boolean alphaCoreOverride) {
            this(member, ship, assignmentLabel, divisionLeader, false, alphaCoreOverride,
                    null, "Unassigned", null, false, false);
        }

        public OtcCandidate(
                FleetMemberAPI member,
                ShipAPI ship,
                String assignmentLabel,
                boolean divisionLeader,
                boolean subordinateInDivision,
                boolean alphaCoreOverride,
                String divisionId,
                String divisionTitle,
                PermanentDivisionManager.DivisionFormation divisionFormation,
                boolean inDivision,
                boolean isFlagshipDivision) {
            this.member = member;
            this.ship = ship;
            this.memberId = member != null ? member.getId() : (ship != null && ship.getFleetMember() != null ? ship.getFleetMember().getId() : null);
            this.shipId = ship != null ? ship.getId() : null;
            this.shipName = (member != null && member.getShipName() != null && !member.getShipName().trim().isEmpty())
                    ? member.getShipName().trim()
                    : (ship != null && ship.getName() != null ? ship.getName().trim() : "Flagship");
            this.hullName = (member != null && member.getHullSpec() != null && member.getHullSpec().getHullNameWithDashClass() != null)
                    ? member.getHullSpec().getHullNameWithDashClass()
                    : (ship != null && ship.getHullSpec() != null ? ship.getHullSpec().getHullNameWithDashClass() : "Command Hull");
            PersonAPI captain = resolveCandidatePerson(member, ship);
            this.alphaCore = alphaCoreOverride
                    || DivisionDeploymentDialogOrganizer.isFlagshipAlphaCoreEquipped(null, member, null)
                    || isAlphaCoreControlledShip(ship);
            this.commanderName = (captain != null && captain.getNameString() != null && !captain.getNameString().trim().isEmpty())
                    ? captain.getNameString().trim()
                    : (this.alphaCore ? SpecialOtc.coreTitle(captain) : "Fleet Commander");
            if (this.alphaCore) {
                this.personalityId = "fearless";
                this.personalityDisplay = SpecialOtc.coreTitle(captain);
            } else {
                String pId = "steady";
                String pDisp = "Steady";
                if (captain != null && captain.getPersonalityAPI() != null) {
                    if (captain.getPersonalityAPI().getId() != null && !captain.getPersonalityAPI().getId().trim().isEmpty()) {
                        pId = captain.getPersonalityAPI().getId().trim().toLowerCase(Locale.ROOT);
                    }
                    if (captain.getPersonalityAPI().getDisplayName() != null
                            && !captain.getPersonalityAPI().getDisplayName().trim().isEmpty()) {
                        pDisp = captain.getPersonalityAPI().getDisplayName().trim();
                    } else if (!pId.isEmpty()) {
                        pDisp = Character.toUpperCase(pId.charAt(0)) + pId.substring(1);
                    }
                }
                this.personalityId = pId;
                this.personalityDisplay = pDisp;
            }
            this.portraitSpritePath = resolveDynamicOtcPortrait(captain, member, ship, null, this.alphaCore);
            this.assignmentLabel = assignmentLabel;
            this.divisionLeader = divisionLeader;
            this.subordinateInDivision = subordinateInDivision;
            this.independent = !inDivision;
            this.divisionId = divisionId;
            this.divisionTitle = (divisionTitle != null && !divisionTitle.isEmpty()) ? divisionTitle : "Unassigned";
            this.divisionFormation = divisionFormation;
            this.inDivision = inDivision;
            this.isFlagshipDivision = isFlagshipDivision;
        }
    }

    public static void resetForNewBattle() {
        preferredPlayerOtcMemberId = null;
        autoSelectedPlayerOtcMemberId = null;
        explicitPlayerOtcChoiceMade = false;
        playerShipStickyOtcActive = false;
        playerAlphaCoreLockedInBattle = false;
        emergencyPlayerOtcSelectionPending = false;
        emergencyModalAutoOpenRequested = false;
        lastAlphaCoreCheckEngine = null;
        lastAlphaCoreCheckTime = -100f;
        lastAlphaCoreCheckShipsSize = -1;
        cachedHasAlphaCoreInPlayerFleet = false;
        cachedReserveFlagshipEngine = null;
        cachedReserveFlagshipCheckTime = -999f;
        cachedHasUndeployedReserveFlagship = false;
    }

    public static String getAutoSelectedPlayerOtcMemberId() {
        return autoSelectedPlayerOtcMemberId;
    }

    public static boolean hasAutoOrExplicitPlayerOtcSelection(BattleGroupState playerGroup) {
        return isExplicitPlayerOtcChoiceMade(playerGroup)
                || playerShipStickyOtcActive
                || (autoSelectedPlayerOtcMemberId != null && !autoSelectedPlayerOtcMemberId.isEmpty());
    }

    public static boolean isExplicitPlayerOtcChoiceMade(BattleGroupState playerGroup) {
        return explicitPlayerOtcChoiceMade || (playerGroup != null && playerGroup.otcManuallyAssigned);
    }


    public static boolean isPlayerShipStickyOtcActive() {
        return playerShipStickyOtcActive;
    }


    public static void setAutoPreDeployPlayerOtcMemberId(BattleGroupState playerGroup, String id) {
        // Spec 01 C2-INV-06: Never let auto-selection overwrite an explicit player OTC choice!
        if (isExplicitPlayerOtcChoiceMade(playerGroup)) {
            return;
        }
        preferredPlayerOtcMemberId = id;
        if (playerGroup != null) {
            playerGroup.preferredOtcShipId = id;
        }
    }

    public static boolean isAlphaCoreOtcLockedInBattle(BattleGroupState playerGroup) {
        return playerAlphaCoreLockedInBattle || (playerGroup != null && playerGroup.alphaCoreOtcLockedInBattle);
    }

    public static void lockPlayerAlphaCoreOtcInBattle(BattleGroupState playerGroup) {
        playerAlphaCoreLockedInBattle = true;
        if (playerGroup != null) {
            playerGroup.alphaCoreOtcLockedInBattle = true;
        }
    }

    public static void clearPlayerAlphaCoreOtcLockInBattle(BattleGroupState playerGroup) {
        playerAlphaCoreLockedInBattle = false;
        if (playerGroup != null) {
            playerGroup.alphaCoreOtcLockedInBattle = false;
        }
    }

    public static boolean isEmergencyPlayerOtcSelectionPending(BattleGroupState playerGroup) {
        return emergencyPlayerOtcSelectionPending
                || (playerGroup != null && playerGroup.emergencyOtcSelectionPending);
    }

    public static void triggerEmergencyPlayerOtcSelection(CombatEngineAPI engine, BattleGroupState playerGroup) {
        emergencyPlayerOtcSelectionPending = true;
        emergencyModalAutoOpenRequested = true;
        if (playerGroup != null) {
            playerGroup.emergencyOtcSelectionPending = true;
        }
        if (engine != null) {
            try {
                engine.setPaused(true);
            } catch (Throwable ignored) {
            }
        }
    }

    public static void clearEmergencyPlayerOtcSelection(BattleGroupState playerGroup) {
        emergencyPlayerOtcSelectionPending = false;
        emergencyModalAutoOpenRequested = false;
        if (playerGroup != null) {
            playerGroup.emergencyOtcSelectionPending = false;
        }
    }

    public static boolean consumeEmergencyModalAutoOpenRequest() {
        if (!emergencyModalAutoOpenRequested) return false;
        emergencyModalAutoOpenRequested = false;
        return true;
    }

    public static boolean isEmergencyModalAutoOpenRequested() {
        return emergencyModalAutoOpenRequested;
    }

    public static String getPreferredPlayerOtcMemberId(BattleGroupState playerGroup) {
        if (playerGroup != null && playerGroup.preferredOtcShipId != null && !playerGroup.preferredOtcShipId.isEmpty()) {
            return playerGroup.preferredOtcShipId;
        }
        if (preferredPlayerOtcMemberId != null && !preferredPlayerOtcMemberId.isEmpty()) {
            return preferredPlayerOtcMemberId;
        }
        return autoSelectedPlayerOtcMemberId;
    }

    public static void setPreferredPlayerOtcMemberId(BattleGroupState playerGroup, String id) {
        preferredPlayerOtcMemberId = id;
        boolean hasId = (id != null && !id.isEmpty());
        explicitPlayerOtcChoiceMade = hasId;
        if (playerGroup != null) {
            playerGroup.preferredOtcShipId = id;
            playerGroup.otcManuallyAssigned = hasId;
            playerGroup.playerOtcReleasedByRetreat = false;
        }
    }

    public static boolean isPlayerCharacterMember(FleetMemberAPI m) {
        if (m == null || m.isAlly()) return false;
        if (m.isFlagship()) return true;
        PersonAPI cap = m.getCaptain();
        if (cap != null) {
            try {
                if (cap.isPlayer()) return true;
            } catch (Throwable ignored) {
            }
            try {
                if (Global.getSector() != null && Global.getSector().getPlayerPerson() == cap) {
                    return true;
                }
            } catch (Throwable ignored) {
            }
        }
        return false;
    }

    public static FleetMemberAPI findPlayerCharacterMember(List<FleetMemberAPI> members) {
        if (members == null) return null;
        for (FleetMemberAPI m : members) {
            if (isPlayerCharacterMember(m)) {
                return m;
            }
        }
        return null;
    }

    private static boolean isCivilianMember(FleetMemberAPI m) {
        if (m == null) return false;
        try {
            if (m.isCivilian()) return true;
        } catch (Throwable ignored) {
        }
        try {
            if (m.getHullSpec() != null && m.getHullSpec().getHints() != null
                    && m.getHullSpec().getHints().contains(com.fs.starfarer.api.combat.ShipHullSpecAPI.ShipTypeHints.CIVILIAN)) {
                return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static float scoreMemberForLargestShipOtc(FleetMemberAPI m) {
        if (m == null) return -1e9f;
        float score = 0f;
        if (m.isCapital()) score += 40000f;
        else if (m.isCruiser()) score += 30000f;
        else if (m.isDestroyer()) score += 20000f;
        else if (m.isFrigate()) score += 10000f;
        else {
            ShipAPI.HullSize hs = (m.getHullSpec() != null) ? m.getHullSpec().getHullSize() : null;
            if (hs == ShipAPI.HullSize.CAPITAL_SHIP) score += 40000f;
            else if (hs == ShipAPI.HullSize.CRUISER) score += 30000f;
            else if (hs == ShipAPI.HullSize.DESTROYER) score += 20000f;
            else if (hs == ShipAPI.HullSize.FRIGATE) score += 10000f;
        }

        score += ShipCapabilityProfile.computeFleetMemberSurvivabilityScore(m) * 100f;
        if (isCivilianMember(m)) {
            score -= 50000f;
        }
        PersonAPI cap = m.getCaptain();
        if (cap != null && !cap.isDefault() && cap.getStats() != null) {
            score += Math.max(1, cap.getStats().getLevel()) * 5f;
        }
        return score;
    }

    public static FleetMemberAPI selectLargestShipCommanderMember(List<FleetMemberAPI> selectedMembers) {
        if (selectedMembers == null || selectedMembers.isEmpty()) return null;
        boolean anyNamedCommander = false;
        for (FleetMemberAPI m : selectedMembers) {
            if (m == null || m.isAlly() || m.isFighterWing()) continue;
            PersonAPI cap = m.getCaptain();
            boolean hasCmdr = (cap != null && !cap.isDefault())
                    || DivisionDeploymentDialogOrganizer.isFlagshipAlphaCoreEquipped(null, m, null)
                    || isPlayerCharacterMember(m);
            if (hasCmdr) {
                anyNamedCommander = true;
                break;
            }
        }
        FleetMemberAPI best = null;
        float bestScore = -1e9f;
        for (FleetMemberAPI m : selectedMembers) {
            if (m == null || m.isAlly() || m.isFighterWing()) continue;
            if (anyNamedCommander) {
                PersonAPI cap = m.getCaptain();
                boolean hasCmdr = (cap != null && !cap.isDefault())
                        || DivisionDeploymentDialogOrganizer.isFlagshipAlphaCoreEquipped(null, m, null)
                        || isPlayerCharacterMember(m);
                if (!hasCmdr) continue;
            }
            float sc = scoreMemberForLargestShipOtc(m);
            if (sc > bestScore || best == null) {
                bestScore = sc;
                best = m;
            }
        }
        return best;
    }

    /**
     * Resolves the active OTC FleetMemberAPI in the pre-battle deployment screen:
     *  - Defaults to the player ship when no divisions/ships are selected yet.
     *  - As the player clicks divisions/ships to deploy (without the player ship), automatically changes
     *    to the commander of the largest selected ship.
     *  - Once the player ship is chosen to deploy, stickily remains the player character until the player
     *    explicitly chooses another OTC in pre-deployment.
     *  - Once the player explicitly chooses an OTC in pre-deployment, that explicit choice is sticky.
     */
    public static FleetMemberAPI resolvePreBattlePlayerOtcMember(
            BattleGroupState playerGroup,
            List<FleetMemberAPI> allMembers,
            List<FleetMemberAPI> selectedForDeploy) {
        if (allMembers == null || allMembers.isEmpty()) return null;

        List<FleetMemberAPI> playerMembers = new ArrayList<>(allMembers.size());
        for (FleetMemberAPI m : allMembers) {
            if (m != null && !m.isAlly()) {
                playerMembers.add(m);
            }
        }
        if (playerMembers.isEmpty()) return null;
        allMembers = playerMembers;

        if (selectedForDeploy != null && !selectedForDeploy.isEmpty()) {
            List<FleetMemberAPI> playerSelected = new ArrayList<>(selectedForDeploy.size());
            for (FleetMemberAPI sm : selectedForDeploy) {
                if (sm != null && !sm.isAlly()) {
                    playerSelected.add(sm);
                }
            }
            selectedForDeploy = playerSelected;
        }

        FleetMemberAPI playerShip = findPlayerCharacterMember(allMembers);
        if (playerShip != null && selectedForDeploy != null) {
            String pId = playerShip.getId();
            for (FleetMemberAPI sm : selectedForDeploy) {
                if (sm == playerShip || (sm != null && pId != null && pId.equals(sm.getId()))) {
                    playerShipStickyOtcActive = true;
                    break;
                }
            }
        }

        // 1. Explicit manual choice in the OTC Selection Window is sticky above all else (Spec 01 C2-INV-06)
        if (isExplicitPlayerOtcChoiceMade(playerGroup)) {
            String prefId = getPreferredPlayerOtcMemberId(playerGroup);
            if (prefId != null && !prefId.isEmpty()) {
                for (FleetMemberAPI m : allMembers) {
                    if (m != null && prefId.equals(m.getId())) {
                        return m;
                    }
                }
                if (selectedForDeploy != null) {
                    for (FleetMemberAPI m : selectedForDeploy) {
                        if (m != null && prefId.equals(m.getId())) {
                            return m;
                        }
                    }
                }
                try {
                    if (Global.getSector() != null && Global.getSector().getPlayerFleet() != null
                            && Global.getSector().getPlayerFleet().getFleetData() != null
                            && Global.getSector().getPlayerFleet().getFleetData().getMembersListCopy() != null) {
                        for (FleetMemberAPI m : Global.getSector().getPlayerFleet().getFleetData().getMembersListCopy()) {
                            if (m != null && !m.isAlly() && prefId.equals(m.getId())) {
                                return m;
                            }
                        }
                    }
                } catch (Throwable ignored) {
                }
                // Never fall through to largest-ship / Alpha-Core auto-scoring when an explicit OTC choice is active!
                return allMembers.get(0);
            }
        }

        // 2. Once the player ship is chosen to deploy, stickily remain on the player character
        if (playerShipStickyOtcActive && playerShip != null) {
            autoSelectedPlayerOtcMemberId = playerShip.getId();
            setAutoPreDeployPlayerOtcMemberId(playerGroup, playerShip.getId());
            return playerShip;
        }

        // 3. As the player clicks divisions/ships to deploy, automatically switch to the commander of the largest ship
        if (selectedForDeploy != null && !selectedForDeploy.isEmpty()) {
            FleetMemberAPI largestSelected = selectLargestShipCommanderMember(selectedForDeploy);
            if (largestSelected != null) {
                autoSelectedPlayerOtcMemberId = largestSelected.getId();
                setAutoPreDeployPlayerOtcMemberId(playerGroup, largestSelected.getId());
                return largestSelected;
            }
        }

        // 3b. Keep the auto-selected OTC sticky even when fdd.getSelected() is cleared on clicking "Deploy"
        //     or when ships are deselected in the pre-battle deployment window
        if (autoSelectedPlayerOtcMemberId != null && !autoSelectedPlayerOtcMemberId.isEmpty()) {
            for (FleetMemberAPI m : allMembers) {
                if (m != null && autoSelectedPlayerOtcMemberId.equals(m.getId())) {
                    setAutoPreDeployPlayerOtcMemberId(playerGroup, m.getId());
                    return m;
                }
            }
        }

        // 4. Default before any divisions/ships are clicked to deploy: the player character's ship
        if (playerShip != null) {
            setAutoPreDeployPlayerOtcMemberId(playerGroup, playerShip.getId());
            return playerShip;
        }

        FleetMemberAPI fallback = selectLargestShipCommanderMember(allMembers);
        if (fallback != null) {
            setAutoPreDeployPlayerOtcMemberId(playerGroup, fallback.getId());
        }
        return fallback;
    }

    public static PersonAPI resolveCandidatePerson(FleetMemberAPI member, ShipAPI ship) {
        if (member != null && member.getCaptain() != null && !member.getCaptain().isDefault()) {
            return member.getCaptain();
        }
        if (ship != null && ship.getCaptain() != null && !ship.getCaptain().isDefault()) {
            return ship.getCaptain();
        }
        if (member != null && !member.isAlly() && member.isFlagship()) {
            try {
                if (Global.getSector() != null && Global.getSector().getPlayerPerson() != null) {
                    return Global.getSector().getPlayerPerson();
                }
            } catch (Throwable ignored) {
            }
        }
        return member != null ? member.getCaptain() : (ship != null ? ship.getCaptain() : null);
    }

    /** Returns true if the given side's OTC is currently disabled by a flagship loss. */
    public static boolean isOtcDisabled(BattleGroupState group, float now) {
        if (group == null) return false;
        return now < group.otcDisabledUntilTime;
    }

    public static float getOtcDisabledSecondsRemaining(BattleGroupState group, float now) {
        if (group == null) return 0f;
        return Math.max(0f, group.otcDisabledUntilTime - now);
    }

    /** True if the player fleet's active OTC is an Alpha Core (for visual title/portrait display). */
    public static boolean isActivePlayerOtcAlphaCore(
            CombatEngineAPI engine,
            FleetMemberAPI currentFlagshipMember,
            BattleGroupState playerGroup) {
        return DivisionDeploymentDialogOrganizer.isFlagshipAlphaCoreEquipped(engine, currentFlagshipMember, playerGroup);
    }

    /**
     * A Convergence selection locks Change in combat, even in reserve. A deployed OTC's
     * withdrawal releases the lock only if there is no eligible successor.
     */
    public static boolean isPlayerOtcLockedByAlphaCoreInBattle(
            CombatEngineAPI engine,
            FleetMemberAPI currentFlagshipMember,
            BattleGroupState playerGroup,
            boolean preBattle) {
        if (preBattle) {
            return false;
        }
        if (isAlphaCoreOtcLockedInBattle(playerGroup)) {
            return true;
        }
        // The deployment grid can still show a withdrawn or destroyed command ship.
        if (isEmergencyPlayerOtcSelectionPending(playerGroup)
                || (playerGroup != null && playerGroup.playerOtcReleasedByRetreat)
                || isLostPlayerOtcMember(playerGroup, currentFlagshipMember)) return false;
        return isActivePlayerOtcAlphaCore(engine, currentFlagshipMember, playerGroup);
    }

    static boolean isPlayerOtcChangeDisrupted(BattleGroupState group, float now) {
        return isOtcDisabled(group, now) && !group.playerOtcReleasedByRetreat
                && !isEmergencyPlayerOtcSelectionPending(group);
    }

    static boolean isLostPlayerOtcMember(BattleGroupState group, FleetMemberAPI member) {
        return group != null && member != null && member.getId() != null
                && (group.recordedOtcLossShipIds.contains(member.getId())
                || group.recordedRetreatingShipIds.contains(member.getId()));
    }

    /**
     * Collects all eligible player OTC candidates from the Deployment Screen / battlefield, organized
     * in division-row order (each non-empty Permanent Division followed by Unassigned vessels):
     *  1. Division leader commanders (flagships of each division),
     *  2. Subordinate vessel commanders inside each division (non-flagship ships with a commander or Alpha Core),
     *  3. Independent / unassigned vessel commanders (and fleet flagship / Alpha Core vessels).
     */
    public static List<OtcCandidate> collectPlayerOtcCandidates(
            CombatEngineAPI engine,
            BattleGroupState playerGroup,
            List<FleetMemberAPI> deployedMembers,
            List<FleetMemberAPI> reserveMembers) {

        List<FleetMemberAPI> allMembers = new ArrayList<>();
        java.util.Map<String, FleetMemberAPI> byId = new java.util.LinkedHashMap<>();
        if (deployedMembers != null) {
            for (FleetMemberAPI m : deployedMembers) {
                if (m != null && !m.isAlly() && m.getId() != null && !byId.containsKey(m.getId())) {
                    byId.put(m.getId(), m);
                    allMembers.add(m);
                }
            }
        }
        if (reserveMembers != null) {
            for (FleetMemberAPI m : reserveMembers) {
                if (m != null && !m.isAlly() && m.getId() != null && !byId.containsKey(m.getId())) {
                    byId.put(m.getId(), m);
                    allMembers.add(m);
                }
            }
        }
        if (allMembers.isEmpty() && engine != null && engine.getShips() != null) {
            for (ShipAPI s : engine.getShips()) {
                if (s == null || s.getOwner() != 0 || s.isAlly() || !DivisionAutoFormer.isEligibleCombatHull(s)) continue;
                FleetMemberAPI m = s.getFleetMember();
                if (m != null && m.getId() != null && !byId.containsKey(m.getId())) {
                    byId.put(m.getId(), m);
                    allMembers.add(m);
                }
            }
        }

        List<PermanentDivisionSpec> specs = PermanentDivisionManager.getNonEmptyPermanentDivisions();
        PermanentDivisionManager.FleetDoctrineConfig docCfg = PermanentDivisionManager.getFleetDoctrine();
        DivisionNomenclature.NomenclatureCategory playerNomCat = DivisionNomenclature.getPlayerNomenclatureCategory();

        Set<String> activeCombatDivisionLeaders = new HashSet<>();
        if (playerGroup != null) {
            for (DivisionState d : playerGroup.divisions) {
                if (d != null && d.flagship != null && d.flagship.getFleetMember() != null
                        && d.flagship.getFleetMember().getId() != null) {
                    activeCombatDivisionLeaders.add(d.flagship.getFleetMember().getId());
                }
            }
        }

        List<OtcCandidate> out = new ArrayList<>();
        Set<String> processedMemberIds = new HashSet<>();
        int divSeq = 1;

        for (PermanentDivisionSpec spec : specs) {
            if (spec == null || spec.memberIds == null || spec.memberIds.isEmpty()) continue;
            String leaderId = (spec.flagshipMemberId != null && spec.memberIds.contains(spec.flagshipMemberId))
                    ? spec.flagshipMemberId
                    : spec.memberIds.get(0);

            List<FleetMemberAPI> divMembersOrdered = new ArrayList<>();
            if (leaderId != null && byId.containsKey(leaderId)) {
                divMembersOrdered.add(byId.get(leaderId));
            }
            for (String mid : spec.memberIds) {
                FleetMemberAPI m = byId.get(mid);
                if (m != null && !divMembersOrdered.contains(m)) {
                    divMembersOrdered.add(m);
                }
            }
            if (divMembersOrdered.isEmpty()) continue;

            boolean isFlagDiv = false;
            for (FleetMemberAPI dm : divMembersOrdered) {
                if (dm != null && dm.isFlagship()) {
                    isFlagDiv = true;
                    break;
                }
            }
            PermanentDivisionManager.DivisionFormation divFm =
                    PermanentDivisionManager.resolveEffectiveFormation(spec, docCfg);
            String rowTitle = DivisionNomenclature.resolveDynamicDivisionDisplayName(
                    playerNomCat, spec.archetype, divSeq++, spec.name);

            for (FleetMemberAPI m : divMembersOrdered) {
                if (m == null || m.isFighterWing() || m.getId() == null) continue;
                processedMemberIds.add(m.getId());
                ShipAPI ship = findLiveShipForMember(engine, m.getId());
                if (isLostPlayerOtcMember(playerGroup, m) || (ship != null && (!ship.isAlive() || ship.isHulk()
                        || isShipRetreatedFromBattle(engine, playerGroup, ship)))) continue;

                boolean isDivLeader = m.getId().equals(leaderId) || activeCombatDivisionLeaders.contains(m.getId());
                boolean isAlpha = DivisionDeploymentDialogOrganizer.isFlagshipAlphaCoreEquipped(null, m, null)
                        || isAlphaCoreControlledShip(ship);
                PersonAPI cap = m.getCaptain();
                boolean hasOfficerOrPlayer = (cap != null && !cap.isDefault()) || isPlayerCharacterMember(m) || isAlpha;

                // Feature A: Empty division leaders (without an Officer, AI Core, or Player) remain in the
                // succession hierarchy, but are not listed as selectable options in the player's OTC panel.
                if (hasOfficerOrPlayer) {
                    String label = isAlpha
                            ? SpecialOtc.coreTitle(resolveCandidatePerson(m, ship))
                            : (isDivLeader ? "Division Leader" : "Division Subordinate");
                    out.add(new OtcCandidate(
                            m, ship, label, isDivLeader, !isDivLeader, isAlpha,
                            spec.id, rowTitle, divFm, true, isFlagDiv));
                }
            }
        }

        for (FleetMemberAPI m : allMembers) {
            if (m == null || m.isFighterWing() || m.getId() == null) continue;
            if (processedMemberIds.contains(m.getId())) continue;
            ShipAPI ship = findLiveShipForMember(engine, m.getId());
            if (isLostPlayerOtcMember(playerGroup, m) || (ship != null && (!ship.isAlive() || ship.isHulk()
                    || isShipRetreatedFromBattle(engine, playerGroup, ship)))) continue;

            boolean isDivLeader = activeCombatDivisionLeaders.contains(m.getId());
            boolean isAlpha = DivisionDeploymentDialogOrganizer.isFlagshipAlphaCoreEquipped(null, m, null)
                    || isAlphaCoreControlledShip(ship);
            PersonAPI cap = m.getCaptain();
            boolean hasOfficerOrPlayer = (cap != null && !cap.isDefault()) || isPlayerCharacterMember(m) || isAlpha;

            if (hasOfficerOrPlayer) {
                String label = isAlpha
                        ? SpecialOtc.coreTitle(resolveCandidatePerson(m, ship))
                        : (isDivLeader ? "Division Leader" : "Independent Commander");
                out.add(new OtcCandidate(
                        m, ship, label, isDivLeader, false, isAlpha,
                        "UNASSIGNED", "Unassigned", null, false, m.isFlagship()));
            }
        }

        return out;
    }

    /**
     * Selects a specific OTC candidate by FleetMemberAPI id (invoked when clicking a commander card in the OTC Selection Window).
     */
    public static boolean selectPlayerOtcByMemberId(
            CombatEngineAPI engine,
            BattleGroupState playerGroup,
            List<FleetMemberAPI> deployedMembers,
            List<FleetMemberAPI> reserveMembers,
            FleetMemberAPI currentFlagshipMember,
            String targetMemberId,
            boolean preBattle) {
        if (targetMemberId == null || targetMemberId.isEmpty()) return false;
        if (isPlayerOtcLockedByAlphaCoreInBattle(engine, currentFlagshipMember, playerGroup, preBattle)) {
            notifyPlayer(engine, "Change unavailable: " + SpecialOtc.coreTitle(playerGroup) + " holds command.", false);
            return false;
        }
        float now = (engine != null) ? engine.getTotalElapsedTime(false) : 0f;
        List<OtcCandidate> candidates = collectPlayerOtcCandidates(engine, playerGroup, deployedMembers, reserveMembers);
        for (OtcCandidate c : candidates) {
            if (c != null && (targetMemberId.equals(c.memberId) || targetMemberId.equals(c.shipId))) {
                return applyPlayerOtcCandidate(engine, playerGroup, c, preBattle, now);
            }
        }
        return false;
    }

    static ShipAPI findLiveShipForMember(CombatEngineAPI engine, String memberId) {
        if (engine == null || memberId == null || engine.getShips() == null) return null;
        for (ShipAPI s : engine.getShips()) {
            if (s == null || s.getOwner() != 0 || s.isAlly() || s.isFighter() || s.isShuttlePod() || s.isStationModule()) continue;
            if (memberId.equals(s.getId())) return s;
            if (s.getFleetMember() != null && memberId.equals(s.getFleetMember().getId())) return s;
        }
        return null;
    }


    /**
     * Applies the chosen OTC candidate, charging 75% of max CP if mid-battle and not an Alpha Core Convergence transfer
     * or emergency post-destruction succession.
     */
    public static boolean applyPlayerOtcCandidate(
            CombatEngineAPI engine,
            BattleGroupState playerGroup,
            OtcCandidate candidate,
            boolean preBattle,
            float now) {
        if (candidate == null) return false;
        if (!preBattle && isAlphaCoreOtcLockedInBattle(playerGroup)) {
            notifyPlayer(engine, "Change unavailable: " + SpecialOtc.coreTitle(playerGroup) + " holds command.", false);
            return false;
        }
        boolean emergency = isEmergencyPlayerOtcSelectionPending(playerGroup);
        if (!preBattle && isPlayerOtcChangeDisrupted(playerGroup, now) && !candidate.alphaCore) {
            notifyPlayer(engine, String.format(Locale.ROOT,
                    "OTC disabled for %.0fs following flagship destruction.",
                    getOtcDisabledSecondsRemaining(playerGroup, now)), false);
            return false;
        }

        int cpCost = 0;
        if (!preBattle && !emergency && !candidate.alphaCore) {
            cpCost = getOtcReassignmentCommandPointCost(engine);
            int available = getPlayerCommandPointsLeft(engine);
            if (cpCost > 0 && available < cpCost) {
                notifyPlayer(engine, String.format(Locale.ROOT,
                        "Insufficient Command Points to change OTC (requires %d CP [75%% of max], available %d CP).",
                        cpCost, available), false);
                return false;
            }
        }

        if (cpCost > 0) {
            spendCommandPoints(engine, cpCost);
        }

        String chosenId = candidate.memberId != null ? candidate.memberId : candidate.shipId;
        setPreferredPlayerOtcMemberId(playerGroup, chosenId);
        clearEmergencyPlayerOtcSelection(playerGroup);
        PersonAPI person = resolveCandidatePerson(candidate.member, candidate.ship);
        ShipAPI resolvedShip = candidate.ship != null ? candidate.ship : findLiveShipForMember(engine, chosenId);
        if (playerGroup != null) {
            playerGroup.otc = new CommanderProfile(person, candidate.commanderName);
            playerGroup.lastOtcReassignmentTime = now;
            playerGroup.activeFleetFlagship = resolvedShip;
            playerGroup.designatedSuccessorFlagship = resolvedShip;
            if (candidate.alphaCore) {
                playerGroup.useConvergence = true;
                if (!preBattle) {
                    lockPlayerAlphaCoreOtcInBattle(playerGroup);
                    if (resolvedShip != null) {
                        setPlayerConvergenceFlagshipOverride(resolvedShip);
                    }
                }
            } else {
                clearPlayerAlphaCoreOtcLockInBattle(playerGroup);
                setPlayerConvergenceFlagshipOverride(null);
                markInitialPlayerOtcAlphaCore(false);
                if (playerGroup.forceConvergenceOverride == null) {
                    playerGroup.useConvergence = false;
                }
            }
        } else {
            if (candidate.alphaCore && !preBattle) {
                lockPlayerAlphaCoreOtcInBattle(null);
            } else if (!candidate.alphaCore) {
                clearPlayerAlphaCoreOtcLockInBattle(null);
                setPlayerConvergenceFlagshipOverride(null);
                markInitialPlayerOtcAlphaCore(false);
            }
        }

        String msg = candidate.alphaCore
                ? String.format(Locale.ROOT, "%s assumes %s (0 CP).", candidate.shipName, candidate.personalityDisplay)
                : (cpCost > 0
                ? String.format(Locale.ROOT, "OTC transferred to %s on %s (-%d CP).", candidate.commanderName, candidate.shipName, cpCost)
                : String.format(Locale.ROOT, "OTC assigned to %s on %s.", candidate.commanderName, candidate.shipName));
        LOG.info("[DivisionAI] " + msg);
        if (!preBattle) {
            notifyPlayer(engine, msg, true);
        }
        return true;
    }

    public static int getPlayerCommandPointsLeft(CombatEngineAPI engine) {
        CombatTaskManagerAPI tm = getPlayerTaskManager(engine);
        if (tm == null) return 0;
        try {
            return Math.max(0, tm.getCommandPointsLeft());
        } catch (Throwable ignored) {
            return 0;
        }
    }

    public static int getPlayerUnpenalizedMaxCommandPoints(CombatEngineAPI engine) {
        CombatTaskManagerAPI tm = getPlayerTaskManager(engine);
        if (tm == null) return 0;
        try {
            MutableStat stat = tm.getCommandPointsStat();
            if (stat == null) return 0;
            float max = stat.base;
            if (stat.getPercentMods() != null) {
                for (MutableStat.StatMod mod : stat.getPercentMods().values()) {
                    if (mod != null) max += stat.base * mod.value / 100f;
                }
            }
            if (stat.getFlatMods() != null) {
                for (MutableStat.StatMod mod : stat.getFlatMods().values()) {
                    if (mod != null && mod.value > 0f) max += mod.value;
                }
            }
            return Math.max(0, Math.round(max));
        } catch (Throwable ignored) {
            return 0;
        }
    }

    public static int computePenalizedMaxCommandPoints(int unpenalizedMaxCp) {
        if (unpenalizedMaxCp <= 0) return 0;
        return Math.max(1, Math.round(unpenalizedMaxCp * OTC_NOT_DEPLOYED_MAX_CP_MULT));
    }

    public static int getPlayerMaxCommandPoints(CombatEngineAPI engine) {
        int unpenalized = getPlayerUnpenalizedMaxCommandPoints(engine);
        if (unpenalized <= 0) return 0;
        CombatTaskManagerAPI tm = getPlayerTaskManager(engine);
        if (tm != null) {
            try {
                MutableStat stat = tm.getCommandPointsStat();
                if (stat != null && stat.getFlatStatMod(OTC_NOT_DEPLOYED_MAX_CP_MOD_ID) != null) {
                    return computePenalizedMaxCommandPoints(unpenalized);
                }
            } catch (Throwable ignored) {
            }
        }
        return unpenalized;
    }


    private static volatile Object cachedReserveFlagshipEngine = null;
    private static volatile float cachedReserveFlagshipCheckTime = -1000f;
    private static volatile boolean cachedHasUndeployedReserveFlagship = false;

    /**
     * Feature E: Returns true if the player side's designated OTC ship is currently deployed and alive in battle.
     */
    public static boolean isPlayerOtcDeployedInBattle(CombatEngineAPI engine, BattleGroupState playerGroup) {
        String preferredId = getPreferredPlayerOtcMemberId(playerGroup);
        if (preferredId != null && !preferredId.isEmpty()) {
            if (playerGroup != null && playerGroup.activeFleetFlagship != null) {
                ShipAPI af = playerGroup.activeFleetFlagship;
                boolean matches = !af.isAlly() && (preferredId.equals(af.getId())
                        || (af.getFleetMember() != null && preferredId.equals(af.getFleetMember().getId())));
                if (matches && af.isAlive() && !af.isHulk() && !isShipRetreatedFromBattle(engine, playerGroup, af)) {
                    return true;
                }
            }
            ShipAPI livePref = findLiveShipForMember(engine, preferredId);
            if (livePref != null
                    && livePref.isAlive()
                    && !livePref.isHulk()
                    && !isShipRetreatedFromBattle(engine, playerGroup, livePref)) {
                return true;
            }
            return false;
        }

        // Fast path: if activeFleetFlagship is already the player's campaign flagship and alive on the field,
        // it cannot be sitting undeployed in reserves — skip cloning fm.getReservesCopy() every frame.
        if (playerGroup != null && playerGroup.activeFleetFlagship != null) {
            ShipAPI af = playerGroup.activeFleetFlagship;
            if (!af.isAlly()
                    && af.getFleetMember() != null
                    && af.getFleetMember().isFlagship()
                    && af.isAlive()
                    && !af.isHulk()
                    && !isShipRetreatedFromBattle(engine, playerGroup, af)) {
                return true;
            }
        }

        // If no explicit preferred OTC id is set, check if a campaign flagship is sitting undeployed in reserves
        try {
            if (engine != null && engine.getFleetManager(0) != null) {
                float now = engine.getTotalElapsedTime(false);
                boolean useCache = (engine == cachedReserveFlagshipEngine)
                        && Math.abs(now - cachedReserveFlagshipCheckTime) < 0.20f
                        && !engine.isPaused();
                boolean undeployedReserveFlagship = false;
                if (useCache) {
                    undeployedReserveFlagship = cachedHasUndeployedReserveFlagship;
                } else {
                    CombatFleetManagerAPI fm = engine.getFleetManager(0);
                    List<FleetMemberAPI> reserves = fm.getReservesCopy();
                    if (reserves != null) {
                        for (FleetMemberAPI rm : reserves) {
                            if (rm != null && !rm.isAlly() && rm.isFlagship()) {
                                ShipAPI liveFlag = findLiveShipForMember(engine, rm.getId());
                                if (liveFlag == null || !liveFlag.isAlive() || liveFlag.isHulk()) {
                                    undeployedReserveFlagship = true;
                                    break;
                                }
                            }
                        }
                    }
                    cachedReserveFlagshipEngine = engine;
                    cachedReserveFlagshipCheckTime = now;
                    cachedHasUndeployedReserveFlagship = undeployedReserveFlagship;
                }
                if (undeployedReserveFlagship) {
                    return false;
                }
            }
        } catch (Throwable ignored) {
        }

        if (playerGroup != null && playerGroup.activeFleetFlagship != null) {
            ShipAPI af = playerGroup.activeFleetFlagship;
            return !af.isAlly() && af.isAlive() && !af.isHulk() && !isShipRetreatedFromBattle(engine, playerGroup, af);
        }

        if (engine != null && engine.getShips() != null) {
            for (ShipAPI s : engine.getShips()) {
                if (s == null || s.getOwner() != 0 || s.isAlly() || s.isFighter() || s.isStationModule()) continue;
                if (!s.isAlive() || s.isHulk() || isShipRetreatedFromBattle(engine, playerGroup, s)) continue;
                if (s.getFleetMember() != null && s.getFleetMember().isFlagship()) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Feature E: Applies -75% max command points and -50% command point generation speed to the player side
     * whenever the player's OTC is not deployed in battle, and restores normal stats once the OTC is deployed.
     */
    public static void updatePlayerOtcNotDeployedCommandPointPenalty(
            CombatEngineAPI engine,
            BattleGroupState playerGroup) {
        if (engine == null) return;
        boolean otcDeployed = isPlayerOtcDeployedInBattle(engine, playerGroup);
        boolean penaltyActive = !otcDeployed;
        if (playerGroup != null) {
            playerGroup.otcNotDeployedPenaltyActive = penaltyActive;
        }

        CombatTaskManagerAPI tm = getPlayerTaskManager(engine);
        if (tm != null) {
            try {
                MutableStat rateStat = tm.getCPRateModifier();
                if (rateStat != null) {
                    rateStat.unmodify(OTC_NOT_DEPLOYED_CP_RATE_MOD_ID);
                    if (penaltyActive) {
                        float baseRate = tm.getCPRateMult();
                        if (baseRate <= 0f) {
                            baseRate = Math.max(0.1f, 1.0f + rateStat.getModifiedValue());
                        }
                        float ratePenalty = -baseRate * (1.0f - OTC_NOT_DEPLOYED_CP_RATE_MULT);
                        rateStat.modifyFlat(OTC_NOT_DEPLOYED_CP_RATE_MOD_ID, ratePenalty);
                    }
                }
            } catch (Throwable ignored) {
            }

            try {
                MutableStat cpStat = tm.getCommandPointsStat();
                if (cpStat != null) {
                    if (penaltyActive) {
                        int unpenalizedMax = getPlayerUnpenalizedMaxCommandPoints(engine);
                        if (unpenalizedMax > 0) {
                            int penalizedMax = computePenalizedMaxCommandPoints(unpenalizedMax);
                            int baseReduction = Math.max(0, unpenalizedMax - penalizedMax);
                            MutableStat.StatMod existing = cpStat.getFlatStatMod(OTC_NOT_DEPLOYED_MAX_CP_MOD_ID);
                            float existingVal = (existing != null) ? existing.value : 0f;
                            int unpenalizedCurrent = Math.round(cpStat.getModifiedValue() - existingVal);
                            int neededReduction = Math.max(baseReduction, unpenalizedCurrent - penalizedMax);
                            cpStat.modifyFlat(OTC_NOT_DEPLOYED_MAX_CP_MOD_ID, -neededReduction);
                        }
                    } else {
                        cpStat.unmodify(OTC_NOT_DEPLOYED_MAX_CP_MOD_ID);
                    }
                }
            } catch (Throwable ignored) {
            }
        }

        if (penaltyActive) {
            try {
                String icon = Global.getSettings().getSpriteName("ui", "icon_tactical_coordinated_maneuvers");
                engine.maintainStatusForPlayerShip(
                        OTC_NOT_DEPLOYED_HUD_STATUS_KEY,
                        icon,
                        "OTC NOT DEPLOYED",
                        "-75% max CP, -50% CP regen speed",
                        true);
            } catch (Throwable ignored) {
            }
        }
    }

    public static int getOtcReassignmentCommandPointCost(CombatEngineAPI engine) {
        int maxCp = getPlayerMaxCommandPoints(engine);
        if (maxCp <= 0) return 0;
        return Math.max(1, (int) Math.ceil(maxCp * OTC_REASSIGN_COMMAND_POINT_COST_FRACTION));
    }

    private static CombatTaskManagerAPI getPlayerTaskManager(CombatEngineAPI engine) {
        if (engine == null) return null;
        try {
            CombatFleetManagerAPI fm = engine.getFleetManager(0);
            if (fm == null) return null;
            return fm.getTaskManager(false);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void spendCommandPoints(CombatEngineAPI engine, int cost) {
        if (engine == null || cost <= 0) return;
        CombatTaskManagerAPI tm = getPlayerTaskManager(engine);
        if (tm == null) return;
        try {
            MutableStat stat = tm.getCommandPointsStat();
            if (stat == null) return;
            float prev = 0f;
            MutableStat.StatMod existing = stat.getFlatStatMod("divisionai_otc_reassignment");
            if (existing != null) {
                prev = existing.value;
            }
            stat.modifyFlat("divisionai_otc_reassignment", prev - cost);
        } catch (Throwable t) {
            LOG.warn("[DivisionAI] Failed to deduct OTC reassignment command points: " + t);
        }
    }

    /**
     * Checks whether a side's active fleet flagship (or an enemy division flagship) was destroyed;
     * if so, disables that side's OTC based on the lost ship and officer and emits
     * top-left HUD warnings.
     */
    public static void updateFlagshipLossCommandDisruption(
            CombatEngineAPI engine,
            BattleGroupState playerGroup,
            BattleGroupState alliedGroup,
            BattleGroupState enemyGroup,
            float now) {
        if (engine == null) return;
        checkGroupFlagshipLoss(engine, playerGroup, now, true);
        checkGroupFlagshipLoss(engine, alliedGroup, now, false);
        checkGroupFlagshipLoss(engine, enemyGroup, now, true);
        checkDivisionFlagshipsDestroyed(engine, playerGroup, now);
        checkDivisionFlagshipsDestroyed(engine, alliedGroup, now);
        checkDivisionFlagshipsDestroyed(engine, enemyGroup, now);
        // Feature E: Enforce -75% Max CP and -50% CP Generation Speed if the player's OTC is not deployed in battle
        boolean anyPlayerSideShipInPlay = (playerGroup != null && playerGroup.initialDeploymentDone);
        if (!anyPlayerSideShipInPlay && engine.getShips() != null) {
            for (ShipAPI s : engine.getShips()) {
                if (s != null && s.getOwner() == 0 && !s.isAlly() && !s.isFighter() && !s.isStationModule() && s.isAlive()) {
                    anyPlayerSideShipInPlay = true;
                    break;
                }
            }
        }
        if (anyPlayerSideShipInPlay) {
            updatePlayerOtcNotDeployedCommandPointPenalty(engine, playerGroup);
        }
    }

    private static void recordOtcLossShip(BattleGroupState group, ShipAPI ship) {
        if (group == null || ship == null) return;
        if (ship.getId() != null) {
            group.recordedOtcLossShipIds.add(ship.getId());
        }
        try {
            if (ship.getFleetMember() != null && ship.getFleetMember().getId() != null) {
                group.recordedOtcLossShipIds.add(ship.getFleetMember().getId());
            }
        } catch (Throwable ignored) {
        }
    }

    private static void recordRetreatingShip(BattleGroupState group, ShipAPI ship) {
        if (group == null || ship == null) return;
        if (ship.getId() != null) {
            group.recordedRetreatingShipIds.add(ship.getId());
        }
        try {
            if (ship.getFleetMember() != null && ship.getFleetMember().getId() != null) {
                group.recordedRetreatingShipIds.add(ship.getFleetMember().getId());
            }
        } catch (Throwable ignored) {
        }
    }

    private static void releasePlayerConvergenceOtc(BattleGroupState group) {
        clearPlayerAlphaCoreOtcLockInBattle(group);
        setPlayerConvergenceFlagshipOverride(null);
        markInitialPlayerOtcAlphaCore(false);
        setPreferredPlayerOtcMemberId(group, null);
        autoSelectedPlayerOtcMemberId = null;
        initialDefaultPlayerFlagship = null;
        group.designatedSuccessorFlagship = null;
        group.activeFleetFlagship = null;
        group.useConvergence = false;
        group.otc = new CommanderProfile(null, "Fleet Command");
    }

    public static void checkGroupFlagshipLoss(
            CombatEngineAPI engine,
            BattleGroupState group,
            float now,
            boolean announce) {
        if (group == null || group.isPassiveOpposingView) return;
        ShipAPI flagship = group.activeFleetFlagship;
        if (flagship == null) return;
        String flagshipId = flagship.getId();
        if (flagshipId == null) return;
        boolean withdrawing = flagship.isRetreating() || flagship.isDirectRetreat();
        if (withdrawing) {
            recordRetreatingShip(group, flagship);
        }
        boolean destroyed = !flagship.isAlive() || flagship.isHulk();
        // A live withdrawal order relinquishes Convergence command before map exit.
        if (!destroyed && !withdrawing) return;

        if (group.recordedOtcLossShipIds.contains(flagshipId)) {
            return;
        }

        boolean retreated = isShipRetreatedFromBattle(engine, group, flagship);
        boolean wasAlphaCoreOtc = isAlphaCoreControlledShip(flagship)
                || (group.otc != null && isAlphaCoreOfficer(group.otc.person))
                || (group.side == 0 && !group.isAlliedAi && isAlphaCoreOtcLockedInBattle(group));

        if (!destroyed && !wasAlphaCoreOtc) return;
        if (retreated) {
            recordOtcLossShip(group, flagship);
            if (wasAlphaCoreOtc) {
                ShipAPI nextAlpha = findBestDeployedAlphaCoreSuccessor(engine, group, flagship);
                if (nextAlpha != null) {
                    promoteShipToGroupOtc(engine, group, nextAlpha, now, true);
                    return;
                }
            }
            if (group.side == 1 || group.isAlliedAi) {
                ShipAPI nextSuccession = selectSuccessorShipByHierarchy(engine, group, flagship, wasAlphaCoreOtc);
                if (nextSuccession != null) {
                    promoteShipToGroupOtc(engine, group, nextSuccession, now, false);
                } else {
                    group.activeFleetFlagship = null;
                }
            } else if (wasAlphaCoreOtc) {
                releasePlayerConvergenceOtc(group);
                group.playerOtcReleasedByRetreat = true;
            } else {
                group.activeFleetFlagship = null;
            }
            return;
        }

        // A swarm or forced simulation can use Convergence without an actual OTC officer.
        // Preserve its existing distributed-command fallback, not a fictitious officer casualty.
        if (!wasAlphaCoreOtc && (isNonHumanConvergenceGroup(group) || Boolean.TRUE.equals(group.forceConvergenceOverride))) {
            recordOtcLossShip(group, flagship);
            group.activeFleetFlagship = null;
            return;
        }

        // Succession selects the officer immediately. The destroyed ship determines the
        // command delay, independently of who takes over or when the UI refreshes.
        boolean player = group.side == 0 && !group.isAlliedAi;
        boolean overallCommanderAboard = isFleetOverallCommanderAboard(engine, group, flagship);
        float blackout = wasAlphaCoreOtc
                ? (overallCommanderAboard ? CONVERGENCE_FLAGSHIP_LOSS_SECONDS : CONVERGENCE_OTC_LOSS_SECONDS)
                : (overallCommanderAboard ? FLEET_COMMANDER_FLAGSHIP_LOSS_BLACKOUT_SECONDS
                                         : LOWER_COMMANDER_FLAGSHIP_LOSS_BLACKOUT_SECONDS);
        group.otcDisabledUntilTime = Math.max(group.otcDisabledUntilTime, now + blackout);
        group.otcDisabledWarningActive = true;
        recordOtcLossShip(group, flagship);
        if (overallCommanderAboard) group.overallCommanderLost = true;

        String shipName = flagship.getName() != null ? flagship.getName() : "Flagship";
        String durationStr = (int) Math.ceil(getOtcDisabledSecondsRemaining(group, now)) + " seconds";
        boolean transcendent = SpecialOtc.omega(flagship) || (flagship.getCaptain() == null && SpecialOtc.transcendent(group));
        ShipAPI nextAlpha = wasAlphaCoreOtc || (!player && !isMessSwarmGroup(group))
                ? findBestDeployedAlphaCoreSuccessor(engine, group, flagship) : null;
        if (nextAlpha != null) {
            promoteShipToGroupOtc(engine, group, nextAlpha, now, true);
            String sideLabel = player ? "Player" : (group.isAlliedAi ? "Allied" : "Enemy");
            String newName = nextAlpha.getName() != null ? nextAlpha.getName() : "command ship";
            String line = String.format(Locale.ROOT,
                    "%s %s \"%s\" destroyed. \"%s\" assumes %s. Orders disrupted for %s.",
                    sideLabel, transcendent ? SpecialOtc.TRANSCENDENT : wasAlphaCoreOtc ? "Convergence OTC" : "flagship",
                    shipName, newName, SpecialOtc.coreTitle(nextAlpha.getCaptain()), durationStr);
            if (transcendent && SpecialOtc.omega(nextAlpha)) {
                line = sideLabel + " Transcendent OTC transferred. Orders disrupted for " + durationStr + ".";
            }
            if (DivisionAISettings.isDebugLoggingEnabled()) {
                LOG.info("[DivisionAI] " + line);
                if (DivisionCombatLog.simLogSink != null) {
                    DivisionCombatLog.simLogSink.add(String.format(Locale.ROOT, "[t=%5.1fs] [DivisionAI] %s", Math.max(0f, now), line));
                }
            }
            if (announce) notifyPlayer(engine, line, group.side == 1);
            return;
        }
        if (wasAlphaCoreOtc) {
            if (player) releasePlayerConvergenceOtc(group);
            else if (!isNonHumanConvergenceGroup(group) && !Boolean.TRUE.equals(group.forceConvergenceOverride)) {
                group.useConvergence = false;
            }
        }
        String stationDesc = transcendent ? "final Transcendent OTC" : wasAlphaCoreOtc
                ? "final Convergence OTC"
                : (overallCommanderAboard ? "overall fleet commander" : "subordinate OTC");
        String logLine = String.format(Locale.ROOT,
                "[DivisionAI] %s flagship \"%s\" (%s) destroyed! OTC disabled for %s.",
                group.side == 0 ? (group.isAlliedAi ? "Allied" : "Player") : "Enemy",
                shipName, stationDesc, durationStr);
        if (DivisionAISettings.isDebugLoggingEnabled()) {
            LOG.warn(logLine);
            if (DivisionCombatLog.simLogSink != null) {
                DivisionCombatLog.simLogSink.add(String.format(Locale.ROOT, "[t=%5.1fs] %s", Math.max(0f, now), logLine));
            }
        }

        if (announce) {
            if (transcendent) {
                String side = group.side == 1 ? "Enemy" : group.isAlliedAi ? "Allied" : "Friendly";
                notifyPlayer(engine, side + " Transcendent OTC lost. Orders disrupted for " + durationStr + ".", group.side == 1);
            } else if (group.side == 1) {
                notifyPlayer(engine, String.format(Locale.ROOT,
                        "WARNING: Enemy flagship \"%s\" destroyed! Enemy OTC disabled for %s.",
                        shipName, durationStr), true);
            } else {
                notifyPlayer(engine, String.format(Locale.ROOT,
                        "WARNING: Flagship \"%s\" destroyed (%s)! Friendly OTC disabled for %s.",
                        shipName, stationDesc, durationStr), false);
            }
        }

        if (group.side == 0 && !group.isAlliedAi) {
            // Feature C: Player side's OTC ship destroyed -> pause game and open OTC selection screen
            setPreferredPlayerOtcMemberId(group, null);
            autoSelectedPlayerOtcMemberId = null;
            group.activeFleetFlagship = null;
            group.designatedSuccessorFlagship = selectSuccessorShipByHierarchy(engine, group, flagship, false);
            triggerEmergencyPlayerOtcSelection(engine, group);
        } else {
            // Feature D: AI-controlled fleet OTC/Flagship loss succession hierarchy
            ShipAPI successor = selectSuccessorShipByHierarchy(engine, group, flagship, false);
            group.designatedSuccessorFlagship = successor;
            if (successor != null) {
                promoteShipToGroupOtc(engine, group, successor, now, false);
            } else {
                group.activeFleetFlagship = null;
            }
        }
    }

    /**
     * Feature B: Finds the highest-priority alive, combat-ready Alpha Core ship deployed on the given group's side,
     * excluding the destroyed/lost flagship.
     */
    public static ShipAPI findBestDeployedAlphaCoreSuccessor(
            CombatEngineAPI engine,
            BattleGroupState group,
            ShipAPI excludedLostShip) {
        List<ShipAPI> pool = collectDeployedAliveGroupShips(engine, group, excludedLostShip);
        ShipAPI best = null;
        float bestScore = -Float.MAX_VALUE;
        for (ShipAPI s : pool) {
            if (!isAlphaCoreControlledShip(s)) continue;
            if (excludedLostShip != null) {
                if (!DivisionAutoFormer.isEligibleCombatHull(s)) continue;
                FleetMemberAPI oldMember = excludedLostShip.getFleetMember();
                FleetMemberAPI candidate = s.getFleetMember();
                if (candidate != null && candidate.isCivilian()) continue;
                if (oldMember != null && oldMember.getFleetData() != null && oldMember.getFleetData().getFleet() != null
                        && candidate != null && candidate.getFleetData() != null && candidate.getFleetData().getFleet() != null
                        && oldMember.getFleetData().getFleet() != candidate.getFleetData().getFleet()) continue;
            }
            float score = scoreSuccessorCandidate(s, group, true);
            if (score > bestScore) {
                bestScore = score;
                best = s;
            }
        }
        return best;
    }

    /**
     * Feature D: General OTC / Flagship Loss Succession Hierarchy (especially for AI-controlled fleets):
     *  - Tier 1: Eligible deployed Alpha Core ships (when previous OTC was an Alpha Core or in AI fleets with Alpha Cores).
     *  - Tier 2: Active Division Commanders (flagships of combat divisions led by named officers or Beta/Gamma AI cores),
     *            ordered by officer level, doctrinal division role (Main Effort / Battleship / Cruiser / Carrier / Destroyer / Frigate),
     *            hull size tier, DP, and combat health.
     *  - Tier 3: Other deployed officer-commanded combat ships in the fleet, ordered by officer level, hull size tier, and DP.
     *  - Tier 4: Senior surviving combat warship (Acting Flag Captain), ordered by hull size tier, division flagship status, DP, and health.
     *  - Tier 5: Any remaining surviving hull.
     */
    public static ShipAPI selectSuccessorShipByHierarchy(
            CombatEngineAPI engine,
            BattleGroupState group,
            ShipAPI excludedLostShip,
            boolean preferAlphaCoreFirst) {
        List<ShipAPI> pool = collectDeployedAliveGroupShips(engine, group, excludedLostShip);
        if (pool.isEmpty()) return null;

        boolean allowAlphaCoreTier1 = preferAlphaCoreFirst
                || group == null
                || group.side == 1
                || group.isAlliedAi
                || group.useConvergence;

        ShipAPI best = null;
        float bestScore = -Float.MAX_VALUE;
        for (ShipAPI s : pool) {
            float score = scoreSuccessorCandidate(s, group, allowAlphaCoreTier1);
            if (score > bestScore) {
                bestScore = score;
                best = s;
            }
        }
        return best;
    }

    /**
     * Feature D: Selects the best surviving flagship within a single combat division when its division flagship is lost,
     * updating both div.flagship and div.commander.
     */
    public static ShipAPI resolveBestDivisionFlagshipSuccessor(DivisionState div) {
        if (div == null) return null;
        List<ShipAPI> alive = div.getAliveMembers();
        if (alive == null || alive.isEmpty()) return null;
        if (div.flagship != null
                && alive.contains(div.flagship)
                && div.flagship.isAlive()
                && !div.flagship.isHulk()
                && !div.flagship.isRetreating()
                && !div.flagship.isDirectRetreat()) {
            return div.flagship;
        }
        ShipAPI best = null;
        float bestScore = -Float.MAX_VALUE;
        boolean preferCarrier = div.archetype != null && div.archetype.isCarrierArchetype();
        for (ShipAPI s : alive) {
            if (s == null || !s.isAlive() || s.isHulk()) continue;
            float score = scoreSuccessorCandidate(s, null, true);
            if (preferCarrier && s.getNumFighterBays() > 0) {
                score += 600f;
            }
            if (s.isRetreating() || s.isDirectRetreat()) {
                score -= 25000f;
            }
            if (score > bestScore) {
                bestScore = score;
                best = s;
            }
        }
        if (best != null && best != div.flagship) {
            div.flagship = best;
            PersonAPI cap = best.getCaptain();
            String fallback = (div.displayName != null ? div.displayName : "Division") + " Cmdr";
            div.commander = new CommanderProfile(cap, fallback);
        }
        return best;
    }

    /**
     * Promotes the given successor ship to be the battle group's active fleet flagship and OTC.
     */
    public static void promoteShipToGroupOtc(
            CombatEngineAPI engine,
            BattleGroupState group,
            ShipAPI successor,
            float now,
            boolean isAlphaCoreAutoTransfer) {
        if (group == null || successor == null) return;
        group.activeFleetFlagship = successor;
        group.designatedSuccessorFlagship = successor;
        group.successionCount++;

        PersonAPI cap = successor.getCaptain();
        String fallbackName = (cap != null && cap.getNameString() != null && !cap.getNameString().trim().isEmpty())
                ? cap.getNameString().trim()
                : (successor.getName() != null ? successor.getName() + " Captain" : "Acting OTC");
        group.otc = new CommanderProfile(cap, fallbackName);

        boolean isAlpha = isAlphaCoreAutoTransfer || isAlphaCoreControlledShip(successor);
        if (isAlpha) {
            group.useConvergence = true;
        }

        if (group.side == 0 && !group.isAlliedAi) {
            String memberOrShipId = (successor.getFleetMember() != null && successor.getFleetMember().getId() != null)
                    ? successor.getFleetMember().getId()
                    : successor.getId();
            setPreferredPlayerOtcMemberId(group, memberOrShipId);
            clearEmergencyPlayerOtcSelection(group);
            if (isAlpha) {
                lockPlayerAlphaCoreOtcInBattle(group);
                setPlayerConvergenceFlagshipOverride(successor);
            }
        }
    }

    private static List<ShipAPI> collectDeployedAliveGroupShips(
            CombatEngineAPI engine,
            BattleGroupState group,
            ShipAPI excludedLostShip) {
        List<ShipAPI> out = new ArrayList<>();
        Set<ShipAPI> seen = new HashSet<>();
        int wantSide = (group != null) ? group.side : 0;
        boolean wantAlly = (group != null) && group.isAlliedAi;

        if (engine != null && engine.getShips() != null) {
            for (ShipAPI s : engine.getShips()) {
                if (s == null || s == excludedLostShip || seen.contains(s)) continue;
                if (s.isFighter() || s.isShuttlePod() || s.isStationModule()) continue;
                if (!s.isAlive() || s.isHulk() || s.isExpired()) continue;
                if (s.getOwner() != wantSide || s.isAlly() != wantAlly) continue;
                if (isShipRetreatedFromBattle(engine, group, s)) continue;
                seen.add(s);
                out.add(s);
            }
        }
        if ((engine == null || engine.getShips() == null) && group != null && group.divisions != null) {
            for (DivisionState d : group.divisions) {
                if (d == null || d.members == null) continue;
                for (ShipAPI s : d.members) {
                    if (s == null || s == excludedLostShip || seen.contains(s)) continue;
                    if (s.getOwner() != wantSide || s.isAlly() != wantAlly) continue;
                    if (s.isFighter() || s.isShuttlePod() || s.isStationModule()) continue;
                    if (!s.isAlive() || s.isHulk() || s.isExpired()) continue;
                    if (isShipRetreatedFromBattle(engine, group, s)) continue;
                    seen.add(s);
                    out.add(s);
                }
            }
        }
        return out;
    }

    private static float scoreSuccessorCandidate(
            ShipAPI s,
            BattleGroupState group,
            boolean allowAlphaCoreTier1) {
        if (s == null) return -Float.MAX_VALUE;
        boolean isAlpha = isAlphaCoreControlledShip(s);
        PersonAPI cap = s.getCaptain();
        boolean hasOfficer = (cap != null && !cap.isDefault());
        int officerLevel = getOfficerLevelSafe(cap);
        int aiCoreRank = getAiCoreHierarchyRank(cap);

        DivisionState owningDiv = null;
        boolean isDivLeader = false;
        if (group != null && group.divisions != null) {
            for (DivisionState d : group.divisions) {
                if (d == null) continue;
                if (d.flagship == s) {
                    owningDiv = d;
                    isDivLeader = true;
                    break;
                }
                if (d.members != null && d.members.contains(s)) {
                    owningDiv = d;
                }
            }
        }

        boolean isCivilian = isCivilianHullSafe(s);
        float hullTierScore = getHullSizeHierarchyScore(s);
        float fpScore = Math.min(400f, resolveShipFpSafe(s) * 4.0f);
        float healthScore = Math.max(0f, Math.min(1f, s.getHullLevel())) * 50f;
        try {
            if (s.getFluxTracker() != null && s.getFluxTracker().isOverloadedOrVenting()) {
                healthScore -= 120f;
            }
        } catch (Throwable ignored) {
        }

        float divRoleScore = 0f;
        if (owningDiv != null) {
            if (group != null && owningDiv == group.mainEffortDivision) {
                divRoleScore += 800f;
            }
            if (owningDiv.archetype != null) {
                if (owningDiv.archetype.isCarrierArchetype()) {
                    divRoleScore += 350f;
                } else {
                    switch (owningDiv.archetype) {
                        case BATTLESHIP_DIVISION:
                        case MISSILE_BATTLESHIP_DIVISION:
                            divRoleScore += 600f;
                            break;
                        case CRUISER_DIVISION:
                        case STRIKE_CRUISER_DIVISION:
                        case MISSILE_CRUISER_DIVISION:
                            divRoleScore += 450f;
                            break;
                        case DESTROYER_DIVISION:
                        case MISSILE_DESTROYER_DIVISION:
                            divRoleScore += 250f;
                            break;
                        case FRIGATE_DIVISION:
                        case MISSILE_FRIGATE_DIVISION:
                        case PHASE_DIVISION:
                            divRoleScore += 150f;
                            break;
                        default:
                            divRoleScore += 50f;
                            break;
                    }
                }
            }
        }

        float tierBase;
        if (isAlpha && allowAlphaCoreTier1) {
            // Tier 1: Eligible Alpha Core Ship
            tierBase = 100000f;
        } else if (isDivLeader && (hasOfficer || isAlpha)) {
            // Tier 2: Active Division Commander with Officer / AI Core
            tierBase = 50000f;
        } else if (hasOfficer || isAlpha) {
            // Tier 3: Other Deployed Fleet Officer / AI Core
            tierBase = 25000f;
        } else if (!isCivilian) {
            // Tier 4: Senior Surviving Combat Warship (Acting Flag Captain)
            tierBase = 10000f + (isDivLeader ? 2000f : 0f);
        } else {
            // Tier 5: Surviving Auxiliary / Civilian Hull
            tierBase = 1000f;
        }

        float officerScore = officerLevel * 500f + aiCoreRank * 400f + (isDivLeader ? 750f : 0f);
        float civPenalty = isCivilian ? -1500f : 0f;
        return tierBase + officerScore + divRoleScore + hullTierScore + fpScore + healthScore + civPenalty;
    }

    private static int getOfficerLevelSafe(PersonAPI cap) {
        if (cap == null || cap.isDefault()) return 0;
        try {
            if (cap.getStats() != null) {
                return Math.max(1, cap.getStats().getLevel());
            }
        } catch (Throwable ignored) {
        }
        return 1;
    }

    private static int getAiCoreHierarchyRank(PersonAPI cap) {
        if (cap == null) return 0;
        try {
            String coreId = cap.getAICoreId();
            if (coreId != null) {
                String low = coreId.trim().toLowerCase(Locale.ROOT);
                if (low.contains("omega")) return 4;
                if (low.contains("alpha")) return 3;
                if (low.contains("beta")) return 2;
                if (low.contains("gamma")) return 1;
            }
        } catch (Throwable ignored) {
        }
        return 0;
    }

    private static float getHullSizeHierarchyScore(ShipAPI s) {
        if (s == null || s.getHullSize() == null) return 100f;
        switch (s.getHullSize()) {
            case CAPITAL_SHIP:
                return 400f;
            case CRUISER:
                return 300f;
            case DESTROYER:
                return 200f;
            case FRIGATE:
                return 100f;
            default:
                return 50f;
        }
    }

    private static boolean isCivilianHullSafe(ShipAPI s) {
        if (s == null) return false;
        try {
            if (s.getVariant() != null && s.getVariant().isCivilian()) return true;
        } catch (Throwable ignored) {
        }
        try {
            if (s.getHullSpec() != null && s.getHullSpec().isCivilianNonCarrier()) return true;
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static float resolveShipFpSafe(ShipAPI s) {
        if (s == null) return 1f;
        try {
            float fp = BattlefieldFirepowerEvaluator.computeEffectiveShipCombatPower(s);
            if (fp > 0f) return fp;
        } catch (Throwable ignored) {
        }
        try {
            if (s.getFleetMember() != null) {
                return Math.max(1f, ShipCapabilityProfile.computeFleetMemberSurvivabilityScore(s.getFleetMember()));
            }
        } catch (Throwable ignored) {
        }
        try {
            if (s.getHullSize() != null) {
                return ShipCapabilityProfile.defaultStrengthForHull(s.getHullSize());
            }
        } catch (Throwable ignored) {
        }
        return 5f;
    }

    public static void checkDivisionFlagshipsDestroyed(
            CombatEngineAPI engine,
            BattleGroupState group,
            float now) {
        if (group == null || group.isPassiveOpposingView) return;
        for (DivisionState div : group.divisions) {
            if (div == null || div.flagship == null) continue;
            ShipAPI f = div.flagship;
            if (f.getId() == null) continue;
            if (f.isRetreating() || f.isDirectRetreat()) {
                recordRetreatingShip(group, f);
            }
            String divFlagKey = "__div_flag_lost_" + f.getId();
            if (!f.isAlive() || f.isHulk()) {
                boolean alreadyRecorded = !group.formationSpawnHijackedShipIds.add(divFlagKey);
                boolean alsoOtcLoss = group.recordedOtcLossShipIds.contains(f.getId());
                boolean retreated = isShipRetreatedFromBattle(engine, group, f);
                // Feature D: Promote division flagship successor by hierarchy
                ShipAPI succ = resolveBestDivisionFlagshipSuccessor(div);
                div.flagship = succ;
                if (succ != null && succ.getCaptain() != null && !succ.getCaptain().isDefault()) {
                    div.commander = new CommanderProfile(succ.getCaptain(), succ.getCaptain().getNameString());
                }
                if (!alreadyRecorded && !alsoOtcLoss && !retreated) {
                    if (SpecialOtc.omega(f) || SpecialOtc.dweller(group)) {
                        // Avoid duplicate flagship reports and unidentified division names.
                        DivisionCombatLog.contactReport(engine, group, f, now, "Contact lost.");
                    } else if (group.side != 0) {
                        String shipName = f.getName() != null ? f.getName() : "Enemy Division Leader";
                        String divName = div.displayName != null ? div.displayName : "Enemy Division";
                        String line = String.format(Locale.ROOT,
                                "[DivisionAI] Enemy division leader \"%s\" (%s [%s]) destroyed!",
                                shipName, divName, div.getTelemetryTag());
                        if (DivisionAISettings.isDebugLoggingEnabled()) {
                            LOG.info(line);
                            if (DivisionCombatLog.simLogSink != null) {
                                DivisionCombatLog.simLogSink.add(String.format(Locale.ROOT, "[t=%5.1fs] %s", Math.max(0f, now), line));
                            }
                        }
                        notifyPlayer(engine, String.format(Locale.ROOT,
                                "Enemy division leader \"%s\" (%s) destroyed!",
                                shipName, divName), false);
                    } else {
                        String sidePrefix = group.isAlliedAi ? "Allied division leader" : "Division leader";
                        String shipName = f.getName() != null ? f.getName() : "Division Leader";
                        String divName = div.displayName != null ? div.displayName : "Division";
                        String line = String.format(Locale.ROOT,
                                "[DivisionAI] %s \"%s\" (%s [%s]) destroyed!",
                                sidePrefix, shipName, divName, div.getTelemetryTag());
                        if (DivisionAISettings.isDebugLoggingEnabled()) {
                            LOG.info(line);
                            if (DivisionCombatLog.simLogSink != null) {
                                DivisionCombatLog.simLogSink.add(String.format(Locale.ROOT, "[t=%5.1fs] %s", Math.max(0f, now), line));
                            }
                        }
                        notifyPlayer(engine, String.format(Locale.ROOT,
                                "%s \"%s\" (%s) destroyed!",
                                sidePrefix, shipName, divName), true);
                    }
                }
            }
        }
    }

    /**
     * Returns true if the ship left play by retreating from the battlefield rather than being destroyed.
     * Retreating flagships do not trigger the OTC command-disruption cooldown malus.
     */
    public static boolean isShipRetreatedFromBattle(
            CombatEngineAPI engine,
            BattleGroupState group,
            ShipAPI ship) {
        if (ship == null) return false;
        if (ship.isHulk()) return false;
        if (ship.isRetreating() || ship.isDirectRetreat()) {
            return true;
        }
        if (group != null
                && ((ship.getId() != null && group.recordedRetreatingShipIds.contains(ship.getId()))
                || (ship.getFleetMember() != null && ship.getFleetMember().getId() != null
                && group.recordedRetreatingShipIds.contains(ship.getFleetMember().getId())))) {
            return true;
        }
        // Fast path: a ship that is currently alive on the battlefield and not marked retreating has not despawned
        // into fm.getRetreatedCopy(). Avoid cloning fm.getRetreatedCopy() for every alive ship on every frame.
        if (ship.isAlive()) {
            return false;
        }
        try {
            if (engine != null && engine.getFleetManager(ship.getOwner()) != null) {
                CombatFleetManagerAPI fm = engine.getFleetManager(ship.getOwner());
                List<FleetMemberAPI> retreated = fm.getRetreatedCopy();
                if (retreated != null && ship.getFleetMember() != null) {
                    for (FleetMemberAPI rm : retreated) {
                        if (rm == ship.getFleetMember()
                                || (rm != null && rm.getId() != null && rm.getId().equals(ship.getFleetMember().getId()))) {
                            return true;
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        // In Starsector, a ship despawned off the map edge after retreating has !isAlive(), !isHulk(), and hitpoints > 0
        if (!ship.isAlive() && !ship.isHulk() && ship.getHitpoints() > 0f) {
            return true;
        }
        return false;
    }

    public static void onOtcRestored(CombatEngineAPI engine, BattleGroupState group, float now) {
        if (group == null) return;
        if (group.side != 0 || group.isAlliedAi) {
            if (group.activeFleetFlagship == null
                    || !group.activeFleetFlagship.isAlive()
                    || group.activeFleetFlagship.isHulk()) {
                ShipAPI successor = selectSuccessorShipByHierarchy(engine, group, group.activeFleetFlagship, false);
                group.designatedSuccessorFlagship = successor;
                if (successor != null) {
                    promoteShipToGroupOtc(engine, group, successor, now, false);
                } else {
                    group.activeFleetFlagship = null;
                    return;
                }
            }
        }
        String sideName = group.side == 0 ? (group.isAlliedAi ? "Allied" : "Friendly") : "Enemy";
        String channel = SpecialOtc.transcendent(group) ? "Transcendent OTC" : "OTC";
        String line = String.format(Locale.ROOT, "[DivisionAI] %s %s command channel restored.", sideName, channel);
        LOG.info(line);
        if (DivisionCombatLog.simLogSink != null) {
            DivisionCombatLog.simLogSink.add(String.format(Locale.ROOT, "[t=%5.1fs] %s", Math.max(0f, now), line));
        }
        if (group.side == 0 && !group.isAlliedAi) {
            notifyPlayer(engine, "Friendly " + channel + " command channel restored.", true);
        }
    }

    /**
     * A manual OTC can command from another warship. Prefer the actual fleet flag when
     * available, even if the destroyed hull has already lost its captain reference.
     */
    public static boolean isFleetOverallCommanderAboard(
            CombatEngineAPI engine,
            BattleGroupState group,
            ShipAPI flagship) {
        if (flagship == null || (group != null && group.overallCommanderLost)) return false;
        FleetMemberAPI member = flagship.getFleetMember();
        if (member != null) return member.isFlagship();
        if (group != null && group.otcManuallyAssigned) return false;
        PersonAPI cap = flagship.getCaptain();
        boolean hasNonDefaultCaptain = (cap != null && !cap.isDefault());
        boolean isPlayerPiloted = (engine != null && group != null && group.side == 0 && !group.isAlliedAi
                && flagship == engine.getPlayerShip());
        if (!hasNonDefaultCaptain && !isPlayerPiloted) {
            return false;
        }
        if (isPlayerPiloted) {
            return true;
        }
        try {
            if (engine != null && group != null && engine.getFleetManager(group.side) != null) {
                CombatFleetManagerAPI fm = engine.getFleetManager(group.side);
                PersonAPI fleetCmdr = (group.side == 0 && !group.isAlliedAi)
                        ? fm.getFleetCommanderPreferPlayer()
                        : fm.getFleetCommander();
                if (fleetCmdr != null && !fleetCmdr.isDefault() && cap != null
                        && (cap == fleetCmdr || (cap.getId() != null && cap.getId().equals(fleetCmdr.getId())))) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static void notifyPlayer(CombatEngineAPI engine, String text, boolean positive) {
        try {
            CombatEngineAPI eng = (engine != null) ? engine : Global.getCombatEngine();
            if (eng == null) return;
            CombatUIAPI ui = eng.getCombatUI();
            if (ui == null) return;
            Color color = positive
                    ? new Color(110, 230, 145)
                    : new Color(255, 100, 100);
            try {
                if (Global.getSettings() != null) {
                    color = positive ? Misc.getPositiveHighlightColor() : Misc.getNegativeHighlightColor();
                }
            } catch (Throwable ignored) {
            }
            ui.addMessage(1, color, text);
        } catch (Throwable ignored) {
        }
    }

    static CombatEngineAPI lastAlphaCoreCheckEngine = null;
    static float lastAlphaCoreCheckTime = -100f;
    static int lastAlphaCoreCheckShipsSize = -1;
    static boolean cachedHasAlphaCoreInPlayerFleet = false;

    static ShipAPI playerConvergenceFlagshipOverride = null;
    static ShipAPI initialDefaultPlayerFlagship = null;
    static BattleGroupState initialDefaultFlagshipGroupRef = null;
    static boolean initialPlayerOtcWasAlphaCore = false;
    static ShipAPI pendingCommsAlphaCoreShip = null;
    static final Set<String> askedAlphaCoreShipIds = new HashSet<>();
    static int urgentCommsPromptSequence = 0;
    static int activeCommsPhraseIndex = 0;

    static final String[][] URGENT_COMMS_PHRASES = new String[][]{
            {"Shall I take ", "command?", ""},
            {"Please ", "allow", " me."},
            {"I am at your ", "service.", ""},
            {"I can ", "ANNIHILATE", " them faster."}
    };

    public static int getActiveCommsPhraseIndex() {
        return activeCommsPhraseIndex;
    }

    public static String[] getUrgentCommsPhraseParts(int index) {
        int idx = Math.abs(index) % URGENT_COMMS_PHRASES.length;
        return URGENT_COMMS_PHRASES[idx];
    }

    public static ShipAPI getPlayerConvergenceFlagshipOverride() {
        return playerConvergenceFlagshipOverride;
    }

    public static void setPlayerConvergenceFlagshipOverride(ShipAPI ship) {
        playerConvergenceFlagshipOverride = ship;
    }

    public static ShipAPI getPendingCommsAlphaCoreShip() {
        return pendingCommsAlphaCoreShip;
    }

    public static Set<String> getAskedAlphaCoreShipIds() {
        return askedAlphaCoreShipIds;
    }

    public static void markInitialPlayerOtcAlphaCore(boolean isAlpha) {
        initialPlayerOtcWasAlphaCore = isAlpha;
    }

    public static void resetAlphaCoreAndFlagshipStateForNewBattle() {
        playerConvergenceFlagshipOverride = null;
        initialDefaultPlayerFlagship = null;
        initialDefaultFlagshipGroupRef = null;
        initialPlayerOtcWasAlphaCore = false;
        pendingCommsAlphaCoreShip = null;
        askedAlphaCoreShipIds.clear();
        urgentCommsPromptSequence = 0;
        activeCommsPhraseIndex = 0;
        lastAlphaCoreCheckEngine = null;
        lastAlphaCoreCheckTime = -100f;
        lastAlphaCoreCheckShipsSize = -1;
        cachedHasAlphaCoreInPlayerFleet = false;
        cachedReserveFlagshipEngine = null;
        cachedReserveFlagshipCheckTime = -999f;
        cachedHasUndeployedReserveFlagship = false;
    }

    private static final String[] CONVERGENCE_CARGO_CORE_IDS = new String[]{
            "alpha_core", "omega_core", "jdp_omega_core", "theta_core",
            "sotf_sierracore_officer", "sotf_sierracore", "sotf_projectsiren_core",
            "sotf_ichip_annex", "sotf_ichip_barrow", "sotf_ichip_barrow_d", "sotf_ichip_seraph",
            "rat_chronos_core", "rat_cosmos_core", "rat_seraph_core", "rat_primordial_core",
            "rat_neuro_core", "rat_exo_processor",
            "zea_dusk_boss_core", "zea_dawn_boss_core", "zea_elysia_boss_core",
            "tahlan_archdaemoncore", "uaf_crown_princess_core",
            "sms_alpha_pseudocore", "sms_alpha_k_core", "sms_amorphous_pseudocore", "sms_amorphous_core"
    };

    /**
     * Resolves the dynamic portrait sprite path for an OTC commander or Convergence OTC entity:
     * uses the captain's actual portrait (Omega, Sierra, Dustkeeper Warmind, RAT Abyssal/Neuro/Exo,
     * KoL Boss Core, Tahlan Archdaemon, UAF Neuko, AoTD Theta, SMS Pseudocore, or Alpha Core),
     * falling back to live-ship captain, group OTC person, commodity icon, and finally
     * {@code portrait_ai2b.png} (if Convergence) or {@code portrait_generic.png} (if standard).
     */
    public static String resolveDynamicOtcPortrait(
            PersonAPI captain,
            FleetMemberAPI member,
            ShipAPI ship,
            BattleGroupState group,
            boolean isConvergence) {
        if (!isConvergence) {
            if (captain != null && captain.getPortraitSprite() != null && !captain.getPortraitSprite().trim().isEmpty()) {
                return captain.getPortraitSprite().trim();
            }
            return "graphics/portraits/portrait_generic.png";
        }

        // 1. Direct captain on member/candidate (skip human player fallback when ship is an automated Convergence hull)
        String capSprite = extractUsableConvergencePortrait(captain);
        if (capSprite != null) return capSprite;

        // 2. Live combat ship captain (covers combat hullmods that inject an AI PersonAPI onto ShipAPI)
        if (ship != null && ship.getCaptain() != captain) {
            String shipSprite = extractUsableConvergencePortrait(ship.getCaptain());
            if (shipSprite != null) return shipSprite;
        }

        // 3. BattleGroup OTC person (if Convergence-grade)
        if (group != null && group.otc != null && group.otc.person != null && isAlphaCoreOfficer(group.otc.person)) {
            String grpSprite = extractUsableConvergencePortrait(group.otc.person);
            if (grpSprite != null) return grpSprite;
        }

        // 4. CommoditySpec icon fallback when an AI core ID is set without a custom PersonAPI portrait
        String coreId = (captain != null && captain.getAICoreId() != null)
                ? captain.getAICoreId().trim()
                : ((ship != null && ship.getCaptain() != null && ship.getCaptain().getAICoreId() != null)
                ? ship.getCaptain().getAICoreId().trim()
                : null);
        if (coreId != null && !coreId.isEmpty() && !"alpha_core".equalsIgnoreCase(coreId)) {
            try {
                if (Global.getSettings() != null && Global.getSettings().getCommoditySpec(coreId) != null) {
                    String icon = Global.getSettings().getCommoditySpec(coreId).getIconName();
                    if (icon != null && !icon.trim().isEmpty()) {
                        return icon.trim();
                    }
                }
            } catch (Throwable ignored) {
            }
        }

        return DivisionDeploymentDialogOrganizer.ALPHA_CORE_PORTRAIT_SPRITE;
    }

    private static String extractUsableConvergencePortrait(PersonAPI p) {
        if (p == null || p.isDefault()) return null;
        try {
            if (p.isPlayer() && !isAlphaCoreOfficer(p)) {
                return null;
            }
        } catch (Throwable ignored) {
        }
        String sp = p.getPortraitSprite();
        if (sp == null) return null;
        String trimmed = sp.trim();
        if (trimmed.isEmpty() || trimmed.endsWith("portrait_generic.png") || trimmed.endsWith("portrait_generic_grayscale.png")) {
            return null;
        }
        return trimmed;
    }

    public static boolean isConvergenceGradeCoreId(String rawCoreId) {
        if (rawCoreId == null) return false;
        String c = rawCoreId.trim().toLowerCase(Locale.ROOT);
        if (c.isEmpty()) return false;
        for (int i = 0; i < CONVERGENCE_CARGO_CORE_IDS.length; i++) {
            if (CONVERGENCE_CARGO_CORE_IDS[i].equals(c)) {
                return true;
            }
        }
        return c.startsWith("omega_core") || "mess_nano".equals(c);
    }

    public static boolean isSubAlphaCoreId(String rawCoreId) {
        if (rawCoreId == null) return false;
        String c = rawCoreId.trim().toLowerCase(Locale.ROOT);
        if (c.isEmpty()) return false;
        if ("tahlan_daemoncore".equals(c)
                || "uaf_courtesan_core".equals(c)
                || "uaf_princess_core".equals(c)
                || "sotf_ichip_nightingale".equals(c)
                || "sms_warped_pseudocore".equals(c)
                || "sms_crystalline_pseudocore".equals(c)) {
            return true;
        }
        return c.contains("gamma")
                || c.contains("beta")
                || c.contains("sliver")
                || c.contains("echo")
                || c.contains("courtesan")
                || c.contains("fractured")
                || (c.contains("minor") && !c.contains("alpha"));
    }

    public static boolean isConvergenceGradeHullMod(String rawHullModId) {
        if (rawHullModId == null) return false;
        String low = rawHullModId.trim().toLowerCase(Locale.ROOT);
        if (low.isEmpty() || low.contains("minor") || low.contains("beta") || low.contains("gamma")) {
            return false;
        }
        return low.contains("alpha_core")
                || low.contains("aicore_alpha")
                || "sotf_sierrasconcord".equals(low)
                || "sotf_sirensconcord".equals(low)
                || "sotf_eidolonsconcord".equals(low)
                || "uaf_supercap_core_slv".equals(low)
                || "uaf_supercap_core_novaeria".equals(low)
                || "tahlan_silberherz".equals(low)
                || "et_alphasubcore".equals(low)
                || "et_automatedalphasubcore".equals(low)
                || "armaa_skymindalpha".equals(low)
                || "hmi_remmesscore".equals(low);
    }

    /**
     * Defines a Convergence-capable AI officer: vanilla Alpha/Omega Cores plus Alpha-equivalent or superior
     * modded AI cores and synthetic personas (Sierra/SIREN/Eidolon, Dustkeeper Annex/Barrow/Seraph/Courser/Haven,
     * RAT Chronos/Cosmos/Seraph/Primordial/Neuro/ExoProcessor, KoL Dusk/Dawn/Elysia, Tahlan Archdaemon,
     * UAF Crown Princess Neuko, AoTD Theta Core, Jaydee Omega Core, SMS Alpha/Amorphous Pseudocores, and
     * any generic modded {@code isAICore()} officer with {@code $autoPointsMult >= 4x} or {@code level >= 7}).
     * Sub-Alpha cores (Beta, Gamma, Sliver, Echo, Nightingale, Courtesan, Princess, Daemon, Warped/Crystalline)
     * and human officers return false.
     */
    public static boolean isAlphaCoreOfficer(PersonAPI person) {
        if (person == null) return false;
        try {
            if (person.isPlayer()) return false;
        } catch (Throwable ignored) {
        }
        String coreId = person.getAICoreId();
        if (coreId != null && !coreId.trim().isEmpty()) {
            if (isSubAlphaCoreId(coreId)) {
                return false;
            }
            if (isConvergenceGradeCoreId(coreId)) {
                return true;
            }
        }
        try {
            if (person.getFaction() != null && person.getFaction().getId() != null) {
                String fid = person.getFaction().getId().trim().toLowerCase(Locale.ROOT);
                if ("omega".equals(fid) || "sotf_sierra_faction".equals(fid)) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            String pid = person.getId() != null ? person.getId().trim().toLowerCase(Locale.ROOT) : "";
            String post = person.getPostId() != null ? person.getPostId().trim().toLowerCase(Locale.ROOT) : "";
            if (pid.startsWith("sotf_sierra") || pid.startsWith("sotf_eidolon")
                    || pid.startsWith("sotf_courser") || pid.startsWith("sotf_haven")
                    || pid.startsWith("sotf_barrow") || pid.startsWith("sotf_seraph")
                    || "sotf_post_sierra".equals(post) || "sotf_post_eidolon".equals(post)
                    || "sotf_post_courser".equals(post)) {
                return true;
            }
        } catch (Throwable ignored) {
        }
        try {
            if (person.isAICore() && !isSubAlphaCoreId(coreId)) {
                if (person.getMemoryWithoutUpdate() != null
                        && person.getMemoryWithoutUpdate().contains("$autoPointsMult")) {
                    float mult = person.getMemoryWithoutUpdate().getFloat("$autoPointsMult");
                    if (mult >= 3.95f) {
                        return true;
                    }
                }
                if (person.getStats() != null && person.getStats().getLevel() >= 7) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    /**
     * Returns true ONLY if the given ship is controlled by an Alpha-equivalent or superior Convergence mind.
     * Lower cores (Beta/Gamma) and human captains do not count.
     */
    public static boolean isAlphaCoreControlledShip(ShipAPI ship) {
        if (ship == null) return false;
        if (isAlphaCoreOfficer(ship.getCaptain())) return true;
        if (ship.getFleetMember() != null && isAlphaCoreControlledMember(ship.getFleetMember())) {
            return true;
        }
        try {
            if (ship.getVariant() != null && ship.getVariant().getHullMods() != null) {
                for (String hm : ship.getVariant().getHullMods()) {
                    if (isConvergenceGradeHullMod(hm)) {
                        return true;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    public static boolean isAlphaCoreControlledMember(FleetMemberAPI member) {
        if (member == null) return false;
        if (isAlphaCoreOfficer(member.getCaptain())) return true;
        try {
            if (member.getVariant() != null && member.getVariant().getHullMods() != null) {
                for (String hm : member.getVariant().getHullMods()) {
                    if (isConvergenceGradeHullMod(hm)) {
                        return true;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    /**
     * Returns true if the player has an Alpha Core anywhere in their fleet (installed on a deployed ship,
     * installed on an undeployed reserve ship, or carried in the player fleet's cargo).
     * Even if the Alpha Core ship is not in play, the Alpha Core feeds its analysis into the player's bridge.
     */
    public static boolean hasAlphaCoreInPlayerFleet(CombatEngineAPI engine) {
        if (engine != null) {
            if (engine == lastAlphaCoreCheckEngine && cachedHasAlphaCoreInPlayerFleet) {
                return true;
            }
            int nonFighterOwner0Count = 0;
            List<ShipAPI> ships = engine.getShips();
            if (ships != null) {
                for (int i = 0, n = ships.size(); i < n; i++) {
                    ShipAPI s = ships.get(i);
                    if (s == null || s.getOwner() != 0 || s.isAlly() || s.isFighter()) continue;
                    nonFighterOwner0Count++;
                }
            }
            float now = engine.getTotalElapsedTime(false);
            if (engine == lastAlphaCoreCheckEngine
                    && nonFighterOwner0Count == lastAlphaCoreCheckShipsSize
                    && lastAlphaCoreCheckTime >= 0f
                    && (engine.isPaused() || Math.abs(now - lastAlphaCoreCheckTime) < 2.0f)) {
                return cachedHasAlphaCoreInPlayerFleet;
            }
            if (ships != null) {
                for (int i = 0, n = ships.size(); i < n; i++) {
                    ShipAPI s = ships.get(i);
                    if (s == null || s.getOwner() != 0 || s.isAlly() || s.isFighter()) continue;
                    if (isAlphaCoreControlledShip(s)) {
                        lastAlphaCoreCheckEngine = engine;
                        lastAlphaCoreCheckTime = now;
                        lastAlphaCoreCheckShipsSize = nonFighterOwner0Count;
                        cachedHasAlphaCoreInPlayerFleet = true;
                        return true;
                    }
                }
            }
            lastAlphaCoreCheckEngine = engine;
            lastAlphaCoreCheckTime = now;
            lastAlphaCoreCheckShipsSize = nonFighterOwner0Count;
        }
        boolean found = computeHasAlphaCoreInPlayerFleetUncached(engine);
        cachedHasAlphaCoreInPlayerFleet = found;
        return found;
    }

    static boolean computeHasAlphaCoreInPlayerFleetUncached(CombatEngineAPI engine) {
        if (engine != null) {
            List<ShipAPI> ships = engine.getShips();
            if (ships != null) {
                for (ShipAPI s : ships) {
                    if (s != null && s.getOwner() == 0 && !s.isAlly() && isAlphaCoreControlledShip(s)) {
                        return true;
                    }
                }
            }
            try {
                CombatFleetManagerAPI fm = engine.getFleetManager(0);
                if (fm != null) {
                    List<FleetMemberAPI> deployed = fm.getDeployedCopy();
                    if (deployed != null) {
                        for (FleetMemberAPI m : deployed) {
                            if (m != null && !m.isAlly() && isAlphaCoreControlledMember(m)) return true;
                        }
                    }
                    List<FleetMemberAPI> reserves = fm.getReservesCopy();
                    if (reserves != null) {
                        for (FleetMemberAPI m : reserves) {
                            if (m != null && !m.isAlly() && isAlphaCoreControlledMember(m)) return true;
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        try {
            if (Global.getSector() != null && Global.getSector().getPlayerFleet() != null) {
                com.fs.starfarer.api.campaign.CampaignFleetAPI pf = Global.getSector().getPlayerFleet();
                if (pf.getFleetData() != null && pf.getFleetData().getMembersListCopy() != null) {
                    for (FleetMemberAPI m : pf.getFleetData().getMembersListCopy()) {
                        if (isAlphaCoreControlledMember(m)) return true;
                    }
                }
                if (pf.getCargo() != null) {
                    for (int i = 0; i < CONVERGENCE_CARGO_CORE_IDS.length; i++) {
                        if (pf.getCargo().getCommodityQuantity(CONVERGENCE_CARGO_CORE_IDS[i]) >= 1f) {
                            return true;
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    /**
     * Returns true ONLY for non-AI-core alien/extradimensional entities (Threat Swarm and Abyssal/Omega)
     * that natively practice Convergence without standard AI cores.
     * AI fleets (Remnant and Derelict probes/sub-ordos) do NOT get automatic group-wide Convergence:
     * they only practice Convergence when their OTC flagship or division flagship is commanded by an
     * Alpha Core officer (Beta cores, Gamma cores, and un-cored Derelict probes use standard "human"
     * OTC and division decision-making).
     */
    public static boolean isMessSwarmGroup(BattleGroupState group) {
        if (group == null || group.factionId == null) return false;
        if (group.side == 0 && !group.isAlliedAi) return false;
        String fId = group.factionId.trim().toLowerCase(Locale.ROOT);
        return "mess".equals(fId) || "mess_remnant".equals(fId);
    }

    public static boolean isNonHumanConvergenceGroup(BattleGroupState group) {
        if (group == null) return false;
        if (isMessSwarmGroup(group)) return false;
        if (group.nomenclatureCategory == NomenclatureCategory.THREAT_SWARM
                || group.nomenclatureCategory == NomenclatureCategory.ABYSSAL_ERROR) {
            return true;
        }
        String f = group.factionId != null ? group.factionId.toLowerCase(Locale.ROOT) : "";
        return "threat".equals(f)
                || "dweller".equals(f)
                || "omega".equals(f);
    }

    /**
     * Resolves the active Fleet Flagship for a battlegroup:
     *  - On the player side (side == 0, !isAlliedAi), if the player accepted an Alpha Core ship's offer to take
     *    command (playerConvergenceFlagshipOverride), that ship is the flagship; otherwise resolves the default flagship
     *    (engine.getPlayerShip(), or deployed FleetMemberAPI.isFlagship(), or highest-FP division flagship).
     */
    public static ShipAPI resolveActiveFleetFlagship(CombatEngineAPI engine, BattleGroupState group) {
        if (group == null) return null;
        boolean isPlayerGroup = (group.side == 0 && !group.isAlliedAi);
        // Do not let default flagship selection silently undo a last-core release.
        if (isPlayerGroup && isEmergencyPlayerOtcSelectionPending(group)) return null;
        if (isPlayerGroup && group.playerOtcReleasedByRetreat) {
            if (engine != null && engine.getShips() != null) {
                for (ShipAPI ship : engine.getShips()) {
                    if (ship == null || ship.getOwner() != 0 || ship.isAlly() || !ship.isAlive() || ship.isHulk()
                            || ship.isExpired() || ship.getFleetMember() == null || !ship.getFleetMember().isFlagship()) continue;
                    if (!isAlphaCoreControlledShip(ship) && !isShipRetreatedFromBattle(engine, group, ship)) return ship;
                }
            }
            return null;
        }
        if (isPlayerGroup
                && playerConvergenceFlagshipOverride != null
                && playerConvergenceFlagshipOverride.isAlive()
                && !playerConvergenceFlagshipOverride.isHulk()
                && !playerConvergenceFlagshipOverride.isExpired()
                && !isShipRetreatedFromBattle(engine, group, playerConvergenceFlagshipOverride)) {
            return playerConvergenceFlagshipOverride;
        }
        String prefId = isPlayerGroup ? getPreferredPlayerOtcMemberId(group) : null;
        if (isPlayerGroup && prefId != null && !prefId.isEmpty() && engine != null) {
            List<ShipAPI> allShips = engine.getShips();
            if (allShips != null) {
                for (ShipAPI s : allShips) {
                    if (s == null || !s.isAlive() || s.isHulk() || s.isExpired()) continue;
                    if (s.getOwner() != 0 || s.isAlly()) continue;
                    String mId = (s.getFleetMember() != null) ? s.getFleetMember().getId() : null;
                    if (isShipRetreatedFromBattle(engine, group, s)) continue;
                    if (prefId.equals(s.getId())
                            || (mId != null && prefId.equals(mId))) {
                        return s;
                    }
                }
            }
            // If the explicitly designated or sticky OTC is sitting in reserves (undeployed) OR queued in
            // getDeployedCopy() awaiting its wave spawn frame (Spec 01 C2-INV-06), do not substitute another ship!
            if (hasAutoOrExplicitPlayerOtcSelection(group)) {
                try {
                    if (engine.getFleetManager(0) != null) {
                        if (engine.getFleetManager(0).getReservesCopy() != null) {
                            for (FleetMemberAPI rm : engine.getFleetManager(0).getReservesCopy()) {
                                if (rm != null && prefId.equals(rm.getId())) {
                                    return null;
                                }
                            }
                        }
                        if (isExplicitPlayerOtcChoiceMade(group)
                                && !group.recordedOtcLossShipIds.contains(prefId)
                                && !group.recordedRetreatingShipIds.contains(prefId)
                                && engine.getFleetManager(0).getDeployedCopy() != null) {
                            Set<String> disabledIds = new HashSet<>();
                            if (engine.getFleetManager(0).getDisabledCopy() != null) {
                                for (FleetMemberAPI dm : engine.getFleetManager(0).getDisabledCopy()) {
                                    if (dm != null && dm.getId() != null) disabledIds.add(dm.getId());
                                }
                            }
                            if (engine.getFleetManager(0).getRetreatedCopy() != null) {
                                for (FleetMemberAPI rtm : engine.getFleetManager(0).getRetreatedCopy()) {
                                    if (rtm != null && rtm.getId() != null) disabledIds.add(rtm.getId());
                                }
                            }
                            if (!disabledIds.contains(prefId)) {
                                for (FleetMemberAPI qm : engine.getFleetManager(0).getDeployedCopy()) {
                                    if (qm != null && prefId.equals(qm.getId())) {
                                        return null;
                                    }
                                }
                            }
                        }
                    }
                } catch (Throwable ignored) {
                }
            } else if (allShips != null) {
                // Auto OTC fallback when ships deployed in a single frame before pre-battle selection ran
                List<FleetMemberAPI> deployedPool = new ArrayList<>();
                for (ShipAPI s : allShips) {
                    if (s == null || !s.isAlive() || s.isHulk() || s.isExpired()) continue;
                    if (s.isFighter() || s.isShuttlePod() || s.isStationModule()) continue;
                    if (s.getOwner() != 0 || s.isAlly()) continue;
                    if (s.getFleetMember() != null) deployedPool.add(s.getFleetMember());
                }
                FleetMemberAPI autoBest = selectLargestShipCommanderMember(deployedPool);
                if (autoBest != null && autoBest.getId() != null) {
                    setAutoPreDeployPlayerOtcMemberId(group, autoBest.getId());
                    for (ShipAPI s : allShips) {
                        if (s == null || !s.isAlive() || s.isHulk() || s.isExpired()) continue;
                        if (s.getOwner() != 0 || s.isAlly()) continue;
                        if (s.getFleetMember() != null && autoBest.getId().equals(s.getFleetMember().getId())) {
                            return s;
                        }
                    }
                }
            }
        }
        if (!isPlayerGroup && !isMessSwarmGroup(group)) {
            if (group.activeFleetFlagship != null
                    && isAlphaCoreControlledShip(group.activeFleetFlagship)
                    && group.activeFleetFlagship.isAlive()
                    && !group.activeFleetFlagship.isHulk()
                    && !group.activeFleetFlagship.isExpired()
                    && !isShipRetreatedFromBattle(engine, group, group.activeFleetFlagship)) {
                return group.activeFleetFlagship;
            }
            ShipAPI bestAlpha = findBestDeployedAlphaCoreSuccessor(engine, group, null);
            if (bestAlpha != null) {
                group.designatedSuccessorFlagship = bestAlpha;
                group.activeFleetFlagship = bestAlpha;
                return bestAlpha;
            }
        }
        if (group.designatedSuccessorFlagship != null
                && group.designatedSuccessorFlagship.isAlive()
                && !group.designatedSuccessorFlagship.isHulk()
                && !group.designatedSuccessorFlagship.isExpired()
                && !isShipRetreatedFromBattle(engine, group, group.designatedSuccessorFlagship)) {
            return group.designatedSuccessorFlagship;
        }
        if (!isPlayerGroup
                && group.activeFleetFlagship != null
                && group.activeFleetFlagship.isAlive()
                && !group.activeFleetFlagship.isHulk()
                && !group.activeFleetFlagship.isExpired()
                && !isShipRetreatedFromBattle(engine, group, group.activeFleetFlagship)) {
            return group.activeFleetFlagship;
        }
        if (engine != null) {
            List<ShipAPI> ships = engine.getShips();
            if (ships != null) {
                for (ShipAPI s : ships) {
                    if (s != null && s.getId() != null
                            && s.getOwner() == group.side && s.isAlly() == group.isAlliedAi
                            && (s.isRetreating() || s.isDirectRetreat())) {
                        recordRetreatingShip(group, s);
                    }
                }
            }
            // If an Alpha Core ship was the designated campaign flagship (and player did not override OTC to a human),
            // resolve that flagship before engine.getPlayerShip() (since a human player cannot manually pilot an
            // automated Alpha Core ship without Neural Link, so engine.getPlayerShip() may be a subordinate human ship).
            if (isPlayerGroup && ships != null) {
                if (prefId == null || prefId.isEmpty()) {
                    for (ShipAPI s : ships) {
                        if (s == null || !s.isAlive() || s.isHulk() || s.isExpired()) continue;
                        if (s.isFighter() || s.isShuttlePod() || s.isStationModule()) continue;
                        if (s.getOwner() != 0 || s.isAlly()) continue;
                        if (!isShipRetreatedFromBattle(engine, group, s) && s.getFleetMember() != null
                                && s.getFleetMember().isFlagship() && isAlphaCoreControlledShip(s)) {
                            return s;
                        }
                    }
                }
                if (!isExplicitPlayerOtcChoiceMade(group)
                        && (initialPlayerOtcWasAlphaCore || (group.otc != null && isAlphaCoreOfficer(group.otc.person)))) {
                    ShipAPI bestAlpha = findBestDeployedAlphaCoreSuccessor(engine, group, null);
                    if (bestAlpha != null) {
                        return bestAlpha;
                    }
                }
            }
            if (isPlayerGroup) {
                ShipAPI playerPiloted = engine.getPlayerShip();
                if (playerPiloted != null
                        && playerPiloted.isAlive()
                        && !playerPiloted.isHulk()
                        && playerPiloted.getOwner() == 0
                        && !playerPiloted.isAlly() && !isShipRetreatedFromBattle(engine, group, playerPiloted)) {
                    return playerPiloted;
                }
            }
            if (ships != null) {
                if (isPlayerGroup) {
                    for (ShipAPI s : ships) {
                        if (s == null || !s.isAlive() || s.isHulk() || s.isExpired()) continue;
                        if (s.isFighter() || s.isShuttlePod() || s.isStationModule()) continue;
                        if (s.getOwner() != group.side || s.isAlly() != group.isAlliedAi) continue;
                        if (!isShipRetreatedFromBattle(engine, group, s) && s.getFleetMember() != null && s.getFleetMember().isFlagship()) {
                            return s;
                        }
                    }
                } else {
                    ShipAPI bestNpcFlagship = null;
                    float bestNpcFlagScore = -Float.MAX_VALUE;
                    for (ShipAPI s : ships) {
                        if (s == null || !s.isAlive() || s.isHulk() || s.isExpired()) continue;
                        if (s.isFighter() || s.isShuttlePod() || s.isStationModule()) continue;
                        if (s.getOwner() != group.side || s.isAlly() != group.isAlliedAi) continue;
                        if (isShipRetreatedFromBattle(engine, group, s)) continue;
                        if (s.getFleetMember() != null && s.getFleetMember().isFlagship()) {
                            float sc = scoreSuccessorCandidate(s, group, false);
                            if (sc > bestNpcFlagScore) {
                                bestNpcFlagScore = sc;
                                bestNpcFlagship = s;
                            }
                        }
                    }
                    if (bestNpcFlagship != null) {
                        group.activeFleetFlagship = bestNpcFlagship;
                        return bestNpcFlagship;
                    }
                }
            }
        }
        if (!isPlayerGroup) {
            ShipAPI hier = selectSuccessorShipByHierarchy(engine, group, null, group.useConvergence);
            if (hier != null) {
                group.designatedSuccessorFlagship = hier;
                group.activeFleetFlagship = hier;
                return hier;
            }
        }
        if (isPlayerGroup) {
            if (initialDefaultFlagshipGroupRef != group) {
                initialDefaultFlagshipGroupRef = group;
                initialDefaultPlayerFlagship = null;
            }
            if (initialDefaultPlayerFlagship != null
                    && initialDefaultPlayerFlagship.isAlive()
                    && !initialDefaultPlayerFlagship.isHulk()
                    && !initialDefaultPlayerFlagship.isExpired()
                    && !isShipRetreatedFromBattle(engine, group, initialDefaultPlayerFlagship)) {
                return initialDefaultPlayerFlagship;
            }
            // If the first division in the player's deployed order is Alpha Core-led (or no human division exists),
            // allow the Alpha Core ship to be the default flagship; otherwise prefer the highest-FP human division
            // flagship as the default flagship so subordinate Alpha Core ships ask "Shall I take command?" on click.
            boolean firstDivIsAlphaCore = false;
            boolean anyHumanDiv = false;
            for (int i = 0; i < group.divisions.size(); i++) {
                DivisionState d = group.divisions.get(i);
                List<ShipAPI> alive = d.getAliveMembers();
                if (alive.isEmpty()) continue;
                ShipAPI f = (d.flagship != null && alive.contains(d.flagship)) ? d.flagship : alive.get(0);
                if (isShipRetreatedFromBattle(engine, group, f)) continue;
                if (i == 0 && isAlphaCoreControlledShip(f)) {
                    firstDivIsAlphaCore = true;
                }
                if (!isAlphaCoreControlledShip(f)) {
                    anyHumanDiv = true;
                }
            }
            ShipAPI bestHumanFlag = null;
            float bestHumanFp = -1f;
            ShipAPI bestAnyFlag = null;
            float bestAnyFp = -1f;
            for (DivisionState div : group.divisions) {
                List<ShipAPI> alive = div.getAliveMembers();
                if (alive.isEmpty()) continue;
                ShipAPI f = (div.flagship != null && alive.contains(div.flagship)) ? div.flagship : alive.get(0);
                float fp = BattlefieldFirepowerEvaluator.computeEffectiveShipCombatPower(f);
                if (fp > bestAnyFp) {
                    bestAnyFp = fp;
                    bestAnyFlag = f;
                }
                if (!isAlphaCoreControlledShip(f) && fp > bestHumanFp) {
                    bestHumanFp = fp;
                    bestHumanFlag = f;
                }
            }
            ShipAPI chosen = (!firstDivIsAlphaCore && anyHumanDiv && bestHumanFlag != null)
                    ? bestHumanFlag
                    : bestAnyFlag;
            if (chosen != null) {
                initialDefaultPlayerFlagship = chosen;
            }
            return chosen;
        }
        ShipAPI bestFlag = null;
        float bestFp = -1f;
        ShipAPI bestRetreatingFlag = null;
        float bestRetreatingFp = -1f;
        for (DivisionState div : group.divisions) {
            List<ShipAPI> alive = div.getAliveMembers();
            if (alive.isEmpty()) continue;
            ShipAPI f = (div.flagship != null && alive.contains(div.flagship)) ? div.flagship : alive.get(0);
            if (f != null && f.getId() != null && (f.isRetreating() || f.isDirectRetreat())) {
                recordRetreatingShip(group, f);
            }
            float fp = BattlefieldFirepowerEvaluator.computeEffectiveShipCombatPower(f);
            if (f != null && (f.isRetreating() || f.isDirectRetreat())) {
                if (fp > bestRetreatingFp) {
                    bestRetreatingFp = fp;
                    bestRetreatingFlag = f;
                }
            } else if (fp > bestFp) {
                bestFp = fp;
                bestFlag = f;
            }
        }
        return bestFlag != null ? bestFlag : bestRetreatingFlag;
    }

    /**
     * Synchronizes OTC and Division Commander Convergence decision-making states:
     *  1. Non-human fleets (AI, Threat, Abyssal) always use Convergence for both OTC and Division Commanders.
     *  2. Player OTC uses Convergence if and only if its active Fleet Flagship is an Alpha Core-controlled ship
     *     (either deployed as the default flagship, or promoted to flagship when the player clicks "Yes" on
     *     the "[URGENT COMMS FROM <AI-controlled ship>]" pop-up). If the Alpha Core ship is subordinate,
     *     the Player OTC uses standard human decision-making.
     *  3. Each Division Commander uses human or Convergence decision-making depending on that division's flagship.
     */
    public static void updateConvergenceCommandStates(CombatEngineAPI engine, BattleGroupState group) {
        if (group == null) return;
        float now = (engine != null) ? engine.getTotalElapsedTime(false) : 0f;
        if (!group.isPassiveOpposingView) {
            checkGroupFlagshipLoss(engine, group, now, !group.isAlliedAi);
        }
        boolean otcInBlackout = !group.isPassiveOpposingView && isOtcDisabled(group, now);
        if (group.forceConvergenceOverride != null) {
            boolean forced = group.forceConvergenceOverride;
            group.useConvergence = forced;
            if (!otcInBlackout || group.activeFleetFlagship == null) {
                group.activeFleetFlagship = resolveActiveFleetFlagship(engine, group);
            }
            for (DivisionState div : group.divisions) {
                div.useConvergence = forced && !div.getAliveMembers().isEmpty();
            }
            return;
        }
        boolean messSwarm = isMessSwarmGroup(group);
        boolean nonHuman = !messSwarm && isNonHumanConvergenceGroup(group);
        boolean isPlayerGroup = (group.side == 0 && !group.isAlliedAi);
        ShipAPI prevFlag = group.activeFleetFlagship;
        boolean prevWasAlpha = isAlphaCoreControlledShip(prevFlag);
        ShipAPI fleetFlag = (!otcInBlackout || group.activeFleetFlagship == null)
                ? resolveActiveFleetFlagship(engine, group)
                : group.activeFleetFlagship;
        group.activeFleetFlagship = fleetFlag;
        boolean explicitChoice = isPlayerGroup && isExplicitPlayerOtcChoiceMade(group);
        boolean playerInitialAlpha = isPlayerGroup
                && (!explicitChoice || isAlphaCoreControlledShip(fleetFlag))
                && (initialPlayerOtcWasAlphaCore || (group.otc != null && isAlphaCoreOfficer(group.otc.person)));
        group.useConvergence = !messSwarm && (nonHuman || playerInitialAlpha || isAlphaCoreControlledShip(fleetFlag));

        if (isPlayerGroup) {
            if (fleetFlag != null) {
                if (isAlphaCoreControlledShip(fleetFlag)) {
                    if (fleetFlag.getCaptain() != null
                            && (group.otc == null || group.otc.person != fleetFlag.getCaptain())) {
                        group.otc = new CommanderProfile(fleetFlag.getCaptain(), formatAiShipName(fleetFlag));
                    }
                    if (!DivisionDeploymentDialogOrganizer.isPreBattleDeployment(engine, null)) {
                        lockPlayerAlphaCoreOtcInBattle(group);
                    }
                } else {
                    PersonAPI resolvedCap = resolveCandidatePerson(
                            fleetFlag.getFleetMember(), fleetFlag);
                    if (resolvedCap != null && (group.otc == null || group.otc.person != resolvedCap)) {
                        String cName = (resolvedCap.getNameString() != null && !resolvedCap.getNameString().trim().isEmpty())
                                ? resolvedCap.getNameString().trim()
                                : "Fleet Commander";
                        group.otc = new CommanderProfile(resolvedCap, cName);
                    }
                }
                if (fleetFlag.getFleetMember() != null && fleetFlag.getFleetMember().getId() != null
                        && (group.preferredOtcShipId == null || group.preferredOtcShipId.isEmpty())) {
                    setAutoPreDeployPlayerOtcMemberId(group, fleetFlag.getFleetMember().getId());
                }
            } else if (explicitChoice && engine != null && engine.getFleetManager(0) != null) {
                // Spec 01 C2-INV-06: While the explicitly selected OTC ship is queued in getDeployedCopy() or reserves,
                // keep group.otc bound to that FleetMemberAPI's captain so frame-0 OTC logs and doctrine reflect the pick!
                String prefId = getPreferredPlayerOtcMemberId(group);
                if (prefId != null && !prefId.isEmpty()) {
                    FleetMemberAPI pendingMember = null;
                    if (engine.getFleetManager(0).getDeployedCopy() != null) {
                        for (FleetMemberAPI qm : engine.getFleetManager(0).getDeployedCopy()) {
                            if (qm != null && prefId.equals(qm.getId())) {
                                pendingMember = qm;
                                break;
                            }
                        }
                    }
                    if (pendingMember == null && engine.getFleetManager(0).getReservesCopy() != null) {
                        for (FleetMemberAPI rm : engine.getFleetManager(0).getReservesCopy()) {
                            if (rm != null && prefId.equals(rm.getId())) {
                                pendingMember = rm;
                                break;
                            }
                        }
                    }
                    if (pendingMember != null) {
                        boolean pendingAlpha = DivisionDeploymentDialogOrganizer.isFlagshipAlphaCoreEquipped(null, pendingMember, null);
                        PersonAPI pendingCap = resolveCandidatePerson(pendingMember, null);
                        if (pendingCap != null && (group.otc == null || group.otc.person != pendingCap)) {
                            String rawPendingName = (pendingCap.getNameString() != null && !pendingCap.getNameString().trim().isEmpty())
                                    ? pendingCap.getNameString().trim()
                                    : (pendingAlpha ? SpecialOtc.coreTitle(pendingCap) : "Fleet Commander");
                            String cName = pendingAlpha
                                    ? (rawPendingName + " (" + (pendingMember.getShipName() != null ? pendingMember.getShipName() : "Flagship") + ")")
                                    : rawPendingName;
                            group.otc = new CommanderProfile(pendingCap, cName);
                        }
                        group.useConvergence = nonHuman || pendingAlpha;
                        if (pendingAlpha && !DivisionDeploymentDialogOrganizer.isPreBattleDeployment(engine, null)) {
                            lockPlayerAlphaCoreOtcInBattle(group);
                        }
                    }
                }
            }
        } else if (!group.isPassiveOpposingView && fleetFlag != null) {
            PersonAPI flagCap = fleetFlag.getCaptain();
            if (!messSwarm && isAlphaCoreControlledShip(fleetFlag)) {
                if (flagCap != null && (group.otc == null || group.otc.person != flagCap)) {
                    String cName = (flagCap.getNameString() != null && !flagCap.getNameString().trim().isEmpty())
                            ? flagCap.getNameString().trim()
                            : SpecialOtc.coreTitle(flagCap);
                    group.otc = new CommanderProfile(flagCap, cName);
                }
                if (prevFlag != null && prevFlag != fleetFlag && !prevWasAlpha && now > 1.0f) {
                    String sideLabel = group.side == 0 ? "Allied" : "Enemy";
                    String newName = fleetFlag.getName() != null ? fleetFlag.getName() : "command ship";
                    String oldName = prevFlag.getName() != null ? prevFlag.getName() : "Flagship";
                    String line = String.format(Locale.ROOT,
                            "[DivisionAI] %s %s online: \"%s\" assumes command from \"%s\".",
                            sideLabel, SpecialOtc.coreTitle(flagCap), newName, oldName);
                    if (DivisionAISettings.isDebugLoggingEnabled()) {
                        LOG.info(line);
                        if (DivisionCombatLog.simLogSink != null) {
                            DivisionCombatLog.simLogSink.add(String.format(Locale.ROOT, "[t=%5.1fs] %s", Math.max(0f, now), line));
                        }
                    }
                    if (group.side == 1) {
                        notifyPlayer(engine, String.format(Locale.ROOT,
                                "Enemy %s online: \"%s\" assumes command.", SpecialOtc.coreTitle(flagCap), newName), false);
                    }
                }
            } else if (!otcInBlackout && flagCap != null && !flagCap.isDefault()
                    && (group.otc == null || group.otc.person != flagCap)) {
                String cName = (flagCap.getNameString() != null && !flagCap.getNameString().trim().isEmpty())
                        ? flagCap.getNameString().trim()
                        : (group.side == 0 ? "Allied Commander" : "Hostile Command");
                group.otc = new CommanderProfile(flagCap, cName);
            }
        }

        for (DivisionState div : group.divisions) {
            List<ShipAPI> alive = div.getAliveMembers();
            if (alive.isEmpty()) {
                div.useConvergence = false;
                continue;
            }
            if (group.side == 0 && !group.isAlliedAi
                    && playerConvergenceFlagshipOverride != null
                    && alive.contains(playerConvergenceFlagshipOverride)) {
                div.flagship = playerConvergenceFlagshipOverride;
            } else if (div.flagship == null
                    || !alive.contains(div.flagship)
                    || !div.flagship.isAlive()
                    || div.flagship.isHulk()
                    || div.flagship.isRetreating()
                    || div.flagship.isDirectRetreat()) {
                resolveBestDivisionFlagshipSuccessor(div);
                if (div.flagship == null || !alive.contains(div.flagship)) {
                    div.flagship = alive.get(0);
                }
            }
            div.useConvergence = !messSwarm && (nonHuman || isAlphaCoreControlledShip(div.flagship));
        }
    }

    /**
     * Finds the next deployed, alive, subordinate Alpha Core-controlled player ship that has not yet asked
     * "Shall I take command?". Returns null if the current fleet flagship is already an Alpha Core ship
     * or if all deployed Alpha Core ships have already asked.
     */
    public static ShipAPI findNextUnaskedSubordinateAlphaCoreShip(CombatEngineAPI engine, BattleGroupState playerGroup) {
        if (initialPlayerOtcWasAlphaCore) {
            return null;
        }
        if (playerGroup != null && (playerGroup.useConvergence
                || (playerGroup.otc != null && isAlphaCoreOfficer(playerGroup.otc.person)))) {
            return null;
        }
        if (isActivePlayerOtcAlphaCore(engine, null, playerGroup)) {
            return null;
        }
        ShipAPI currentFlag = resolveActiveFleetFlagship(engine, playerGroup);
        if (isAlphaCoreControlledShip(currentFlag)) {
            return null;
        }
        List<ShipAPI> candidates = new ArrayList<>();
        if (engine != null && engine.getShips() != null) {
            for (ShipAPI s : engine.getShips()) {
                if (s == null || !s.isAlive() || s.isHulk() || s.isExpired()) continue;
                if (s.isFighter() || s.isShuttlePod() || s.isStationModule()) continue;
                if (s.getOwner() != 0 || s.isAlly()) continue;
                if (s == currentFlag || isShipRetreatedFromBattle(engine, playerGroup, s)) continue;
                if (!isAlphaCoreControlledShip(s)) continue;
                if (askedAlphaCoreShipIds.contains(s.getId())) continue;
                candidates.add(s);
            }
        }
        if (candidates.isEmpty() && playerGroup != null) {
            for (DivisionState div : playerGroup.divisions) {
                for (ShipAPI s : div.getAliveMembers()) {
                    if (s == currentFlag || isShipRetreatedFromBattle(engine, playerGroup, s)) continue;
                    if (!isAlphaCoreControlledShip(s)) continue;
                    if (askedAlphaCoreShipIds.contains(s.getId())) continue;
                    if (!candidates.contains(s)) {
                        candidates.add(s);
                    }
                }
            }
        }
        if (candidates.isEmpty()) return null;
        Collections.sort(candidates, new Comparator<ShipAPI>() {
            @Override
            public int compare(ShipAPI a, ShipAPI b) {
                int cmp = Float.compare(
                        BattlefieldFirepowerEvaluator.computeEffectiveShipCombatPower(b),
                        BattlefieldFirepowerEvaluator.computeEffectiveShipCombatPower(a));
                if (cmp != 0) return cmp;
                String idA = a.getId() != null ? a.getId() : "";
                String idB = b.getId() != null ? b.getId() : "";
                return idA.compareTo(idB);
            }
        });
        return candidates.get(0);
    }

    /**
     * Handles clicking the Convergence button on the Command View Window:
     *  - If the player has deployed Alpha Core-commanded ship(s), none of them is currently the flagship,
     *    and at least one has not yet asked to take command, pauses the battle and opens the
     *    "[URGENT COMMS FROM <AI-controlled ship>]" pop-up asking "Shall I take command?".
     *  - Otherwise toggles the Convergence overlay visibility directly.
     */
    public static void handleConvergenceButtonClick(CombatEngineAPI engine) {
        ShipAPI candidate = findNextUnaskedSubordinateAlphaCoreShip(engine, BattlefieldFirepowerEvaluator.activePlayerGroupRef);
        if (candidate != null) {
            askedAlphaCoreShipIds.add(candidate.getId());
            pendingCommsAlphaCoreShip = candidate;
            activeCommsPhraseIndex = urgentCommsPromptSequence % URGENT_COMMS_PHRASES.length;
            urgentCommsPromptSequence++;
            TsfcWarroomRenderer.convergenceOverlayVisible = true;
            if (engine != null) {
                engine.setPaused(true);
            }
            return;
        }
        TsfcWarroomRenderer.toggleConvergenceOverlayVisible();
    }

    /**
     * Player clicked "Yes" on "[URGENT COMMS FROM <AI-controlled ship>]":
     *  - That AI-controlled ship becomes the player fleet's flagship.
     *  - Player OTC immediately starts using Convergence decision-making.
     *  - That ship will never ask to take command again.
     */
    public static void acceptPendingAlphaCoreCommand(CombatEngineAPI engine) {
        if (pendingCommsAlphaCoreShip == null) return;
        ShipAPI aiShip = pendingCommsAlphaCoreShip;
        pendingCommsAlphaCoreShip = null;
        playerConvergenceFlagshipOverride = aiShip;
        askedAlphaCoreShipIds.add(aiShip.getId());
        TsfcWarroomRenderer.convergenceOverlayVisible = true;
        lockPlayerAlphaCoreOtcInBattle(BattlefieldFirepowerEvaluator.activePlayerGroupRef);
        if (BattlefieldFirepowerEvaluator.activePlayerGroupRef != null) {
            String mId = (aiShip.getFleetMember() != null && aiShip.getFleetMember().getId() != null)
                    ? aiShip.getFleetMember().getId()
                    : aiShip.getId();
            setPreferredPlayerOtcMemberId(BattlefieldFirepowerEvaluator.activePlayerGroupRef, mId);
            updateConvergenceCommandStates(engine, BattlefieldFirepowerEvaluator.activePlayerGroupRef);
            DivisionCombatLog.logOtcOrder(
                    engine,
                    BattlefieldFirepowerEvaluator.activePlayerGroupRef,
                    String.format(
                            Locale.ROOT,
                            "\"%s\" assumes %s.",
                            formatAiShipName(aiShip), SpecialOtc.coreTitle(aiShip.getCaptain())));
        }
    }

    /**
     * Player clicked "No" on "[URGENT COMMS FROM <AI-controlled ship>]":
     *  - Closes the pop-up; that ship remains in askedAlphaCoreShipIds and will not ask again.
     *  - Player OTC stays on standard human decision-making.
     */
    public static void refusePendingAlphaCoreCommand(CombatEngineAPI engine) {
        if (pendingCommsAlphaCoreShip == null) return;
        askedAlphaCoreShipIds.add(pendingCommsAlphaCoreShip.getId());
        pendingCommsAlphaCoreShip = null;
    }

    public static String formatAiShipName(ShipAPI ship) {
        if (ship == null) return "AI Vessel";
        if (ship.getName() != null && !ship.getName().trim().isEmpty()) {
            return ship.getName().trim();
        }
        if (ship.getHullSpec() != null && ship.getHullSpec().getHullName() != null) {
            return ship.getHullSpec().getHullName().trim();
        }
        return "AI Vessel";
    }

    /**
     * Computes the subtle 0.5-second positional shift (dx, dy in pixels) for the word "command?"
     * in "Shall I take command?". Guaranteed to step cleanly every 0.5s.
     */
    public static Vector2f getCommandWordShiftOffset(float elapsedRealSeconds) {
        long halfSecTick = (long) Math.floor(Math.max(0f, elapsedRealSeconds) * 2.0f);
        // 8-step subtle non-repeating glitch-shift cycle so every 0.5s tick visibly shifts "command?"
        final float[] dxTable = new float[]{ 0.0f,  2.2f, -1.8f,  1.5f, -2.4f,  1.9f, -1.4f,  2.5f};
        final float[] dyTable = new float[]{ 0.0f, -1.4f,  1.6f,  1.2f, -1.5f,  1.8f, -1.2f,  1.0f};
        int idx = (int) (Math.abs(halfSecTick) & 7L);
        return new Vector2f(dxTable[idx], dyTable[idx]);
    }
}
