package divisionai;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.campaign.BaseCustomUIPanelPlugin;
import com.fs.starfarer.api.campaign.CustomUIPanelPlugin;
import com.fs.starfarer.api.graphics.SpriteAPI;
import com.fs.starfarer.api.input.InputEventAPI;
import com.fs.starfarer.api.ui.Alignment;
import com.fs.starfarer.api.ui.ButtonAPI;
import com.fs.starfarer.api.ui.CustomPanelAPI;
import com.fs.starfarer.api.ui.CutStyle;
import com.fs.starfarer.api.ui.Fonts;
import com.fs.starfarer.api.ui.LabelAPI;
import com.fs.starfarer.api.ui.PositionAPI;
import com.fs.starfarer.api.ui.ScrollPanelAPI;
import com.fs.starfarer.api.ui.TextFieldAPI;
import com.fs.starfarer.api.ui.TooltipMakerAPI;
import com.fs.starfarer.api.ui.UIComponentAPI;
import com.fs.starfarer.api.ui.UIPanelAPI;
import com.fs.starfarer.api.util.Misc;
import divisionai.DivisionModel.DivisionArchetype;
import divisionai.DivisionNomenclature.NumberingStyle;
import divisionai.DivisionNomenclature.PlayerNamingConfig;
import divisionai.DivisionNomenclature.PlayerNamingPreset;
import divisionai.PermanentDivisionManager.AutoAssignCapability;
import divisionai.PermanentDivisionManager.AutoAssignHull;
import divisionai.PermanentDivisionManager.DoctrineDivisionType;
import divisionai.PermanentDivisionManager.DoctrineHullCategory;
import divisionai.PermanentDivisionManager.DivisionFormation;
import divisionai.PermanentDivisionManager.DivisionMissionType;
import divisionai.PermanentDivisionManager.StrikeCraftMissionType;
import divisionai.PermanentDivisionManager.DivisionMovementStickiness;
import divisionai.PermanentDivisionManager.DivisionEngineTelegraph;
import divisionai.PermanentDivisionManager.DivisionRammingMode;
import divisionai.PermanentDivisionManager.DivisionRammingTargetScope;
import divisionai.PermanentDivisionManager.DivisionSetpieceAttack;
import divisionai.PermanentDivisionManager.FleetDoctrineConfig;
import divisionai.PermanentDivisionManager.FleetWideFormation;
import divisionai.PermanentDivisionManager.MultiDivisionSetpiece;
import divisionai.PermanentDivisionManager.OperationalTemplate;
import divisionai.PermanentDivisionManager.OperationalAnchor;
import divisionai.PermanentDivisionManager.ObjectiveCapturePolicy;
import divisionai.PermanentDivisionManager.DecisiveArm;
import divisionai.PermanentDivisionManager.EngagementDiscipline;
import divisionai.PermanentDivisionManager.OtcAuthority;
import divisionai.PermanentDivisionManager.OtcPlay;
import divisionai.PermanentDivisionManager.LineStation;
import divisionai.PermanentDivisionManager.SquadronFormation;
import divisionai.PermanentDivisionManager.ShipSkillCoordinationMode;
import divisionai.PermanentDivisionManager.VoidstrikeAoaCorrection;
import divisionai.PermanentDivisionManager.VoidstrikeAttackGeometry;
import divisionai.PermanentDivisionManager.VoidstrikeCoordinationMode;
import divisionai.PermanentDivisionManager.VoidstrikeGunneryMode;
import divisionai.PermanentDivisionManager.VoidstrikeSplitMode;
import divisionai.PermanentDivisionManager.VoidstrikeTargetingBias;
import divisionai.PermanentDivisionManager.VoidstrikeTargetObservance;
import org.lwjgl.input.Keyboard;
import org.lwjgl.opengl.GL11;

import java.awt.Color;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Campaign-layer Fleet Doctrine & Battle Group Settings modal screen accessible from the
 * "Fleet Doctrine" button on the left sidebar of the Fleet screen.
 *
 * Configures:
 *  0. Battle Group Command: the OTC's orchestration authority (A. Hybrid, B. Central Planning,
 *     C. Mission-Type Tactics, D. Target Coordination Only) and On/Off toggles for each orchestration play.
 *  1. Battle Group Settings (inherited by divisions of each type unless overridden in Division Settings):
 *     - Intra-division spacing (in units, with Paragon length = 364 units reference subtitle)
 *     - Inter-division spacing (in units)
 *     - Line Standoff distance (in units)
 *     - Opening Mission (drop-down menu: a. Reconnaissance, b. Dominate Space into Brawl,
 *       c. Standoff at Range, d. Outflank and Destroy, e. Screen; 30s - 60s window)
 *     - Main Mission (drop-down menu: a..e; rest of battle)
 *  2. The 14 hull-count rules (minimum & maximum hulls per division across all 7 hull categories,
 *     subject to the hard cap: Maximum division size no matter what is 10).
 */
public class FleetDoctrineDialog extends BaseCustomUIPanelPlugin {

    public static final float DIALOG_WIDTH = 1320f;
    public static final float DIALOG_HEIGHT = 800f;
    private static final float CONTROL_COL_X = 210f;

    public static float resolveDialogWidth(float screenW) {
        if (screenW <= 0f) return DIALOG_WIDTH;
        return Math.max(1000f, Math.min(DIALOG_WIDTH, Math.round(screenW - 40f)));
    }

    public static float resolveDialogHeight(float screenH) {
        if (screenH <= 0f) return DIALOG_HEIGHT;
        return Math.max(600f, Math.min(DIALOG_HEIGHT, Math.round(screenH - 32f)));
    }

    private float activeDialogWidth = DIALOG_WIDTH;
    private float activeDialogHeight = DIALOG_HEIGHT;

    public float getActiveDialogWidth() {
        return activeDialogWidth;
    }

    public float getActiveDialogHeight() {
        return activeDialogHeight;
    }

    public CustomPanelAPI getContentContainer() {
        return contentContainer;
    }

    public ButtonAPI getCommandSchemeTabButton() {
        return commandSchemeTabBtn;
    }

    public ButtonAPI getDivisionDefaultsTabButton() {
        return divisionDefaultsTabBtn;
    }

    public ButtonAPI getDivisionCreationTabButton() {
        return divisionCreationTabBtn;
    }

    public ButtonAPI getHullLimitsTabButton() {
        return hullLimitsTabBtn;
    }

    public ButtonAPI getNomenclatureTabButton() {
        return nomenclatureTabBtn;
    }

    public void selectTabForTour(String tabCmd) {
        if (closed || tabCmd == null) return;
        handleAction(tabCmd);
    }

    public String getActiveTabCommand() {
        switch (activeTab) {
            case BATTLE_GROUP_COMMAND: return "TAB:OTC_COMMAND";
            case DIVISION_MODIFIERS:   return "TAB:MODIFIERS";
            case AUTO_ASSIGN_SCHEMES:  return "TAB:AUTO_ASSIGN";
            case HULL_LIMITS:          return "TAB:HULLS";
            case NAMING_SCHEME:        return "TAB:NAMING";
            default:                   return "TAB:OTC_COMMAND";
        }
    }

    private static final int[] STATION_SPACING_PRESETS = {200, 300, 400, 500, 600, 750, 900, 1100};
    private static final int[] DIVISION_INTERVAL_PRESETS = {500, 700, 900, 1100, 1300, 1500, 1800, 2100};
    private static final int[] STANDOFF_RANGE_PRESETS = {450, 650, 800, 950, 1150, 1400, 1700, 2000};
    private static final int[] STRIKE_RANGE_PRESETS = {350, 500, 650, 800, 950, 1100, 1300, 1500};
    private static final int[] CARRIER_STANDOFF_RANGE_PRESETS = {1600, 2000, 2400, 2800, 3200, 3800, 4400};

    private static int[] getEffectiveStationSpacingPresets() {
        if (CombatPhysicsProfile.getGlobalStationSpacingMult() <= 1.05f) return STATION_SPACING_PRESETS;
        int[] out = new int[STATION_SPACING_PRESETS.length];
        for (int i = 0; i < STATION_SPACING_PRESETS.length; i++) {
            out[i] = PermanentDivisionManager.scaleVanillaStationSpacing(STATION_SPACING_PRESETS[i]);
        }
        return out;
    }

    private static int[] getEffectiveDivisionIntervalPresets() {
        if (CombatPhysicsProfile.getGlobalDivisionIntervalMult() <= 1.05f) return DIVISION_INTERVAL_PRESETS;
        int[] out = new int[DIVISION_INTERVAL_PRESETS.length];
        for (int i = 0; i < DIVISION_INTERVAL_PRESETS.length; i++) {
            out[i] = PermanentDivisionManager.scaleVanillaDivisionInterval(DIVISION_INTERVAL_PRESETS[i]);
        }
        return out;
    }

    private static int[] getEffectiveStandoffRangePresets(DoctrineDivisionType dt) {
        boolean isCarrier = dt != null && dt.isCarrierType();
        boolean isMissile = dt != null && dt.primaryArchetype != null && dt.primaryArchetype.isMissileArchetype();
        if (CombatPhysicsProfile.getGlobalStandoffMult(isCarrier, isMissile) <= 1.05f) return STANDOFF_RANGE_PRESETS;
        int[] out = new int[STANDOFF_RANGE_PRESETS.length];
        for (int i = 0; i < STANDOFF_RANGE_PRESETS.length; i++) {
            out[i] = PermanentDivisionManager.scaleVanillaStandoffRange(dt, STANDOFF_RANGE_PRESETS[i]);
        }
        return out;
    }

    private static int[] getEffectiveStrikeRangePresets(DoctrineDivisionType dt) {
        boolean isCarrier = dt != null && dt.isCarrierType();
        boolean isMissile = dt != null && dt.primaryArchetype != null && dt.primaryArchetype.isMissileArchetype();
        if (CombatPhysicsProfile.getGlobalStandoffMult(isCarrier, isMissile) <= 1.05f) return STRIKE_RANGE_PRESETS;
        int[] out = new int[STRIKE_RANGE_PRESETS.length];
        for (int i = 0; i < STRIKE_RANGE_PRESETS.length; i++) {
            out[i] = PermanentDivisionManager.scaleVanillaStrikeRange(dt, STRIKE_RANGE_PRESETS[i]);
        }
        return out;
    }

    private static int[] getEffectiveCarrierStandoffRangePresets() {
        if (Math.max(CombatPhysicsProfile.getGlobalFighterRangeScale(),
                CombatPhysicsProfile.getGlobalWeaponRangeScale()) <= 1.05f) {
            return CARRIER_STANDOFF_RANGE_PRESETS;
        }
        int[] out = new int[CARRIER_STANDOFF_RANGE_PRESETS.length];
        for (int i = 0; i < CARRIER_STANDOFF_RANGE_PRESETS.length; i++) {
            out[i] = PermanentDivisionManager.scaleVanillaCarrierStandoffRange(CARRIER_STANDOFF_RANGE_PRESETS[i]);
        }
        return out;
    }
    private static final int[] OPENING_DURATION_PRESETS = {30, 35, 40, 45, 50, 55, 60};

    private enum ActiveTab {
        ALL_DOCTRINE,
        BATTLE_GROUP_COMMAND,
        DIVISION_MODIFIERS,
        AUTO_ASSIGN_SCHEMES,
        HULL_LIMITS,
        NAMING_SCHEME
    }

    public enum DoctrineHullGroup {
        BATTLESHIPS(
                "Capital Hulls",
                DoctrineDivisionType.BATTLESHIP,
                DoctrineDivisionType.BATTLECRUISER,
                DoctrineDivisionType.MISSILE_BATTLESHIP,
                DoctrineDivisionType.BATTLECARRIER),
        CRUISERS(
                "Cruiser Hulls",
                DoctrineDivisionType.CRUISER,
                DoctrineDivisionType.STRIKE_CRUISER,
                DoctrineDivisionType.MISSILE_CRUISER,
                DoctrineDivisionType.MEDIUM_BATTLECARRIER,
                DoctrineDivisionType.PHASE_CRUISER),
        DESTROYERS(
                "Destroyer Hulls",
                DoctrineDivisionType.DESTROYER,
                DoctrineDivisionType.STRIKE_DESTROYER,
                DoctrineDivisionType.MISSILE_DESTROYER,
                DoctrineDivisionType.LIGHT_BATTLECARRIER),
        FRIGATES(
                "Frigate Hulls",
                DoctrineDivisionType.FRIGATE,
                DoctrineDivisionType.STRIKE_FRIGATE,
                DoctrineDivisionType.MISSILE_FRIGATE),
        CARRIERS(
                "Dedicated Carriers",
                DoctrineDivisionType.FLEET_CARRIER,
                DoctrineDivisionType.LIGHT_CARRIER,
                DoctrineDivisionType.ESCORT_CARRIER,
                DoctrineDivisionType.CARRIER_GROUP),
        SPECIAL(
                "Phase, Auxiliaries & Mixed",
                DoctrineDivisionType.PHASE,
                DoctrineDivisionType.MISSILE_PHASE,
                DoctrineDivisionType.SERVICE_GROUP,
                DoctrineDivisionType.FORCE);

        public final String displayName;
        public final DoctrineDivisionType[] divisionTypes;

        DoctrineHullGroup(String displayName, DoctrineDivisionType... divisionTypes) {
            this.displayName = displayName;
            this.divisionTypes = divisionTypes;
        }

        public static DoctrineHullGroup forDivisionType(DoctrineDivisionType dt) {
            if (dt == null) return SPECIAL;
            for (DoctrineHullGroup g : values()) {
                for (DoctrineDivisionType member : g.divisionTypes) {
                    if (member == dt) return g;
                }
            }
            return SPECIAL;
        }
    }

    private static final String OTC_AUTHORITY_DROPDOWN_KEY = "OTC_AUTHORITY";
    private static final String NAMING_PRESET_DROPDOWN_KEY = "NAMING_PRESET";
    private static final DivisionArchetype[] CUSTOMIZABLE_ARCHETYPES = {
            DivisionArchetype.BATTLESHIP_DIVISION,
            DivisionArchetype.BATTLECRUISER_DIVISION,
            DivisionArchetype.MISSILE_BATTLESHIP_DIVISION,
            DivisionArchetype.BATTLECARRIER_DIVISION,
            DivisionArchetype.MEDIUM_BATTLECARRIER_DIVISION,
            DivisionArchetype.LIGHT_BATTLECARRIER_DIVISION,
            DivisionArchetype.FLEET_CARRIER_DIVISION,
            DivisionArchetype.LIGHT_CARRIER_DIVISION,
            DivisionArchetype.ESCORT_CARRIER_DIVISION,
            DivisionArchetype.CARRIER_GROUP,
            DivisionArchetype.CRUISER_DIVISION,
            DivisionArchetype.STRIKE_CRUISER_DIVISION,
            DivisionArchetype.MISSILE_CRUISER_DIVISION,
            DivisionArchetype.PHASE_CRUISER_DIVISION,
            DivisionArchetype.DESTROYER_DIVISION,
            DivisionArchetype.STRIKE_DESTROYER_DIVISION,
            DivisionArchetype.MISSILE_DESTROYER_DIVISION,
            DivisionArchetype.FRIGATE_DIVISION,
            DivisionArchetype.STRIKE_FRIGATE_DIVISION,
            DivisionArchetype.MISSILE_FRIGATE_DIVISION,
            DivisionArchetype.PHASE_DIVISION,
            DivisionArchetype.MISSILE_PHASE_DIVISION,
            DivisionArchetype.SERVICE_GROUP,
            DivisionArchetype.FORCE_DIVISION
    };

    private final UIPanelAPI parentCoreUI;
    private CustomPanelAPI rootOverlayPanel;
    private CustomPanelAPI contentContainer;
    private ButtonAPI commandSchemeTabBtn = null;
    private ButtonAPI divisionDefaultsTabBtn = null;
    private ButtonAPI divisionCreationTabBtn = null;
    private ButtonAPI hullLimitsTabBtn = null;
    private ButtonAPI nomenclatureTabBtn = null;
    private ScrollPanelAPI activeBodyScroller = null;
    private float savedScrollY = 0f;
    private boolean closed = false;
    private ActiveTab activeTab = ActiveTab.BATTLE_GROUP_COMMAND;
    private String expandedDropdownKey = null;
    private String pendingConfirmationCmd = null;
    private int lastReinitFleetCount = -1;
    private int lastAppliedDoctrineFleetCount = -1;
    private int lastAppliedNamingFleetCount = -1;

    private static final class CheckboxBinding {
        final String actionId;
        boolean expectedChecked;

        CheckboxBinding(String actionId, boolean expectedChecked) {
            this.actionId = actionId;
            this.expectedChecked = expectedChecked;
        }
    }

    private final Map<ButtonAPI, String> activeButtons = new LinkedHashMap<>();
    private final Map<ButtonAPI, CheckboxBinding> activeCheckboxes = new LinkedHashMap<>();
    private final Map<DivisionArchetype, TextFieldAPI> prefixTextFields = new LinkedHashMap<>();
    private final java.util.Set<DoctrineHullGroup> expandedHullGroups =
            java.util.EnumSet.noneOf(DoctrineHullGroup.class);
    private final java.util.Set<DoctrineDivisionType> collapsedDivisionTypes =
            java.util.EnumSet.noneOf(DoctrineDivisionType.class);
    private final java.util.Set<DoctrineDivisionType> expandedCarrierOptionsTypes =
            java.util.EnumSet.noneOf(DoctrineDivisionType.class);
    private final java.util.Set<DoctrineDivisionType> expandedRammingOptionsTypes =
            java.util.EnumSet.noneOf(DoctrineDivisionType.class);
    private TextFieldAPI customOtcTitleField = null;
    private TextFieldAPI customVoidstrikeTermField = null;
    private TooltipMakerAPI dialogTooltipHost = null;
    private String pendingAction = null;

    private final CustomUIPanelPlugin subPanelPlugin = new BaseCustomUIPanelPlugin() {
        @Override
        public void buttonPressed(Object buttonId) {
            FleetDoctrineDialog.this.buttonPressed(buttonId);
        }
    };

    public FleetDoctrineDialog(UIPanelAPI parentCoreUI) {
        this.parentCoreUI = parentCoreUI;
    }

    public boolean isClosed() {
        return closed;
    }

    public void show() {
        if (parentCoreUI == null) return;
        float screenW = Global.getSettings().getScreenWidth();
        float screenH = Global.getSettings().getScreenHeight();

        rootOverlayPanel = Global.getSettings().createCustom(screenW, screenH, this);
        parentCoreUI.addComponent(rootOverlayPanel).inTL(0f, 0f);
        parentCoreUI.bringComponentToTop(rootOverlayPanel);
        rebuildContent();
    }

    public void close() {
        if (closed) return;
        commitCustomPrefixTextFields();
        closed = true;
        activeButtons.clear();
        activeCheckboxes.clear();
        prefixTextFields.clear();
        customOtcTitleField = null;
        customVoidstrikeTermField = null;
        dialogTooltipHost = null;
        DivisionUiWidgets.resetFallbackTooltipHost();
        if (parentCoreUI != null && rootOverlayPanel != null) {
            parentCoreUI.removeComponent(rootOverlayPanel);
        }
    }

    private void commitCustomPrefixTextFields() {
        if (prefixTextFields.isEmpty() && customOtcTitleField == null && customVoidstrikeTermField == null) return;
        PlayerNamingConfig cfg = DivisionNomenclature.getPlayerNamingConfig();
        PlayerNamingConfig prevSnapshot = cfg.copy();
        if (customOtcTitleField != null) {
            cfg.setCustomOtcTitle(customOtcTitleField.getText());
        }
        if (customVoidstrikeTermField != null) {
            String typedVs = customVoidstrikeTermField.getText() != null
                    ? customVoidstrikeTermField.getText().trim()
                    : "";
            DivisionNomenclature.NamingPresetDef pDef = cfg.getPresetDef();
            String presetVs = pDef != null && pDef.defaultVoidstrikeTerm != null
                    ? pDef.defaultVoidstrikeTerm
                    : DivisionNomenclature.DEFAULT_VOIDSTRIKE_TERM;
            if (typedVs.isEmpty() || typedVs.equals(presetVs)) {
                cfg.setCustomVoidstrikeTerm("");
            } else {
                cfg.setCustomVoidstrikeTerm(typedVs);
            }
        }
        boolean anyPrefixChanged = false;
        for (Map.Entry<DivisionArchetype, TextFieldAPI> e : prefixTextFields.entrySet()) {
            DivisionArchetype arch = e.getKey();
            TextFieldAPI tf = e.getValue();
            if (arch == null || tf == null) continue;
            String typed = tf.getText() != null ? tf.getText().trim() : "";
            String presetDefault = DivisionNomenclature.getDefaultPrefixForPresetId(cfg.getPresetId(), arch);
            String before = cfg.getPrefixForArchetype(arch);
            if (typed.isEmpty() || typed.equals(presetDefault)) {
                cfg.setCustomPrefixForArchetype(arch, null);
            } else {
                cfg.setCustomPrefixForArchetype(arch, typed);
            }
            if (!cfg.getPrefixForArchetype(arch).equals(before)) {
                anyPrefixChanged = true;
            }
        }
        if (anyPrefixChanged) {
            PermanentDivisionManager.updateDefaultNamedPlayerDivisionsAfterNamingChange(prevSnapshot);
        }
    }

    private ButtonAPI registerButton(ButtonAPI button, String actionId) {
        if (button != null && actionId != null) {
            activeButtons.put(button, actionId);
            DivisionUiWidgets.attachActionTooltip(dialogTooltipHost, button, actionId);
        }
        return button;
    }

    private ButtonAPI registerCheckbox(ButtonAPI checkbox, String actionId, boolean initialChecked) {
        if (checkbox != null && actionId != null) {
            checkbox.setChecked(initialChecked);
            activeCheckboxes.put(checkbox, new CheckboxBinding(actionId, initialChecked));
            DivisionUiWidgets.attachActionTooltip(dialogTooltipHost, checkbox, actionId);
        }
        return checkbox;
    }

    private void rebuildContent() {
        if (rootOverlayPanel == null) return;
        if (activeBodyScroller != null) {
            savedScrollY = Math.max(0f, activeBodyScroller.getYOffset());
            activeBodyScroller = null;
        }
        activeButtons.clear();
        activeCheckboxes.clear();
        otcPennantBoxes.clear();
        opTemplateBoxes.clear();
        prefixTextFields.clear();
        customOtcTitleField = null;
        customVoidstrikeTermField = null;
        dialogTooltipHost = null;
        DivisionUiWidgets.resetFallbackTooltipHost();

        if (contentContainer != null) {
            rootOverlayPanel.removeComponent(contentContainer);
        }

        float screenW = Global.getSettings().getScreenWidth();
        float screenH = Global.getSettings().getScreenHeight();
        activeDialogWidth = resolveDialogWidth(screenW);
        activeDialogHeight = resolveDialogHeight(screenH);
        float x = Math.max(12f, Math.round((screenW - activeDialogWidth) * 0.5f));
        float y = Math.max(12f, Math.round((screenH - activeDialogHeight) * 0.5f));

        contentContainer = Global.getSettings().createCustom(activeDialogWidth, activeDialogHeight, subPanelPlugin);
        rootOverlayPanel.addComponent(contentContainer).inTL(x, y);
        dialogTooltipHost = contentContainer.createUIElement(16f, 16f, false);

        FleetDoctrineConfig doctrine = PermanentDivisionManager.getFleetDoctrine();

        Color baseColor = Misc.getBasePlayerColor();
        Color darkColor = Misc.getDarkPlayerColor();
        Color highlight = Misc.getHighlightColor();
        Color positive = Misc.getPositiveHighlightColor();
        Color gray = Misc.getGrayColor();

        // Top-right [X] button
        TooltipMakerAPI topCloseUi = contentContainer.createUIElement(144f, 24f, false);
        ButtonAPI bCodex = registerButton(
                topCloseUi.addButton(
                        "Codex [F2]",
                        "OPEN_CODEX:" + DivisionCodexSetup.ENTRY_OTC,
                        baseColor,
                        darkColor,
                        Alignment.MID,
                        CutStyle.TL_BR,
                        98f,
                        22f,
                        0f),
                "OPEN_CODEX:" + DivisionCodexSetup.ENTRY_OTC);
        bCodex.getPosition().inTL(2f, 1f);

        ButtonAPI bTopX = registerButton(
                topCloseUi.addButton(
                        "X",
                        "CLOSE",
                        Misc.getNegativeHighlightColor(),
                        darkColor,
                        Alignment.MID,
                        CutStyle.ALL,
                        32f,
                        22f,
                        0f),
                "CLOSE");
        bTopX.getPosition().inTL(108f, 1f);
        topCloseUi.setHeightSoFar(24f);
        contentContainer.addUIElement(topCloseUi).inTL(activeDialogWidth - 152f, 8f);

        // 1. Header (subtitle removed per UI Item A)
        TooltipMakerAPI header = contentContainer.createUIElement(activeDialogWidth - 170f, 28f, false);
        header.setTitleOrbitronLarge();
        header.addTitle("FLEET DOCTRINE", baseColor);
        header.setHeightSoFar(28f);
        contentContainer.addUIElement(header).inTL(12f, 8f);

        // 2. Top Toolbar (Left: 5 Filter Tabs with 8px gaps | Right: 3 Action Buttons with 150px separation)
        float toolbarW = activeDialogWidth - 24f;
        CustomPanelAPI toolbarRow = Global.getSettings().createCustom(toolbarW, 30f, subPanelPlugin);
        TooltipMakerAPI tb = toolbarRow.createUIElement(toolbarW, 30f, false);

        ButtonAPI bTabAll = registerButton(
                tb.addButton(
                        "All",
                        "TAB:ALL",
                        activeTab == ActiveTab.ALL_DOCTRINE ? highlight : baseColor,
                        darkColor,
                        Alignment.MID,
                        CutStyle.TL_BR,
                        64f,
                        24f,
                        0f),
                "TAB:ALL");
        if (activeTab == ActiveTab.ALL_DOCTRINE) bTabAll.highlight();
        bTabAll.getPosition().inTL(0f, 3f);

        ButtonAPI bTabOtc = registerButton(
                tb.addButton(
                        "Command Scheme",
                        "TAB:OTC_COMMAND",
                        activeTab == ActiveTab.BATTLE_GROUP_COMMAND ? highlight : baseColor,
                        darkColor,
                        Alignment.MID,
                        CutStyle.TL_BR,
                        136f,
                        24f,
                        0f),
                "TAB:OTC_COMMAND");
        if (activeTab == ActiveTab.BATTLE_GROUP_COMMAND) bTabOtc.highlight();
        bTabOtc.getPosition().inTL(70f, 3f);
        commandSchemeTabBtn = bTabOtc;

        ButtonAPI bTabMod = registerButton(
                tb.addButton(
                        "Division Defaults",
                        "TAB:MODIFIERS",
                        activeTab == ActiveTab.DIVISION_MODIFIERS ? highlight : baseColor,
                        darkColor,
                        Alignment.MID,
                        CutStyle.TL_BR,
                        142f,
                        24f,
                        0f),
                "TAB:MODIFIERS");
        if (activeTab == ActiveTab.DIVISION_MODIFIERS) bTabMod.highlight();
        bTabMod.getPosition().inTL(212f, 3f);
        divisionDefaultsTabBtn = bTabMod;

        ButtonAPI bTabAuto = registerButton(
                tb.addButton(
                        "Division Creation",
                        "TAB:AUTO_ASSIGN",
                        activeTab == ActiveTab.AUTO_ASSIGN_SCHEMES ? highlight : baseColor,
                        darkColor,
                        Alignment.MID,
                        CutStyle.TL_BR,
                        142f,
                        24f,
                        0f),
                "TAB:AUTO_ASSIGN");
        if (activeTab == ActiveTab.AUTO_ASSIGN_SCHEMES) bTabAuto.highlight();
        bTabAuto.getPosition().inTL(360f, 3f);
        divisionCreationTabBtn = bTabAuto;

        ButtonAPI bTabHull = registerButton(
                tb.addButton(
                        "Hull Limits",
                        "TAB:HULLS",
                        activeTab == ActiveTab.HULL_LIMITS ? highlight : baseColor,
                        darkColor,
                        Alignment.MID,
                        CutStyle.TL_BR,
                        108f,
                        24f,
                        0f),
                "TAB:HULLS");
        if (activeTab == ActiveTab.HULL_LIMITS) bTabHull.highlight();
        bTabHull.getPosition().inTL(508f, 3f);
        hullLimitsTabBtn = bTabHull;

        ButtonAPI bTabNaming = registerButton(
                tb.addButton(
                        "Nomenclature",
                        "TAB:NAMING",
                        activeTab == ActiveTab.NAMING_SCHEME ? highlight : baseColor,
                        darkColor,
                        Alignment.MID,
                        CutStyle.TL_BR,
                        122f,
                        24f,
                        0f),
                "TAB:NAMING");
        if (activeTab == ActiveTab.NAMING_SCHEME) bTabNaming.highlight();
        bTabNaming.getPosition().inTL(622f, 3f);
        nomenclatureTabBtn = bTabNaming;

        String reinitLabel = lastReinitFleetCount >= 0
                ? ("Reinitialized (" + lastReinitFleetCount + ")!")
                : "Reinit Sector Divs";
        ButtonAPI bReinitSector = registerButton(
                tb.addButton(
                        reinitLabel,
                        "REINIT_SECTOR_DIVISIONS",
                        lastReinitFleetCount >= 0 ? positive : highlight,
                        darkColor,
                        Alignment.MID,
                        CutStyle.TL_BR,
                        152f,
                        24f,
                        0f),
                "REINIT_SECTOR_DIVISIONS");
        bReinitSector.getPosition().inTL(toolbarW - 116f - 8f - 128f - 8f - 152f, 3f);

        ButtonAPI bReset = registerButton(
                tb.addButton(
                        "Reset Defaults",
                        "RESET_DEFAULTS",
                        baseColor,
                        darkColor,
                        Alignment.MID,
                        CutStyle.TL_BR,
                        128f,
                        24f,
                        0f),
                "RESET_DEFAULTS");
        bReset.getPosition().inTL(toolbarW - 116f - 8f - 128f, 3f);

        ButtonAPI bClose = registerButton(
                tb.addButton(
                        "Close [Esc]",
                        "CLOSE",
                        Misc.getNegativeHighlightColor(),
                        darkColor,
                        Alignment.MID,
                        CutStyle.TL_BR,
                        116f,
                        24f,
                        0f),
                "CLOSE");
        bClose.getPosition().inTL(toolbarW - 116f, 3f);

        tb.setHeightSoFar(30f);
        toolbarRow.addUIElement(tb).inTL(0f, 0f);
        contentContainer.addComponent(toolbarRow).inTL(12f, 38f);

        if (pendingConfirmationCmd != null) {
            buildConfirmationScreen(contentContainer, baseColor, darkColor, highlight);
            return;
        }

        // 3. Scrollable Body
        float bodyTop = 74f;
        float bodyHeight = activeDialogHeight - bodyTop - 14f;
        float bodyWidth = activeDialogWidth - 24f;

        TooltipMakerAPI body = contentContainer.createUIElement(bodyWidth, bodyHeight, true);

        if (activeTab != ActiveTab.NAMING_SCHEME) {
            float factionBarW = bodyWidth - 16f;
            CustomPanelAPI factionBar = Global.getSettings().createCustom(factionBarW, 30f, subPanelPlugin);
            TooltipMakerAPI fbUi = factionBar.createUIElement(factionBarW, 30f, false);
            String statusNote = lastAppliedDoctrineFleetCount >= 0
                    ? ("Applied to personal faction (" + lastAppliedDoctrineFleetCount + " colony fleet(s)).")
                    : "Player Fleet changes save automatically. Click to copy this doctrine to your personal colony fleets.";
            LabelAPI statusLbl = fbUi.addPara(statusNote, 0f, lastAppliedDoctrineFleetCount >= 0 ? positive : gray);
            float noteBottom = DivisionUiWidgets.wrapLabelInPlace(statusLbl, factionBarW - 268f, 6f, 6f);
            ButtonAPI bApplyDocFaction = registerButton(
                    fbUi.addButton(
                            "Apply to Colony Fleets",
                            "APPLY_DOCTRINE_TO_FACTION_FLEETS",
                            highlight,
                            darkColor,
                            Alignment.MID,
                            CutStyle.TL_BR,
                            248f,
                            24f,
                            0f),
                    "APPLY_DOCTRINE_TO_FACTION_FLEETS");
            bApplyDocFaction.getPosition().inTL(factionBarW - 254f, 3f);
            DivisionUiWidgets.resizeRowToFit(factionBar, fbUi, factionBarW, Math.max(30f, noteBottom + 4f));
            factionBar.addUIElement(fbUi).inTL(0f, 0f);
            body.addCustom(factionBar, 2f);
        }

        if (activeTab == ActiveTab.ALL_DOCTRINE || activeTab == ActiveTab.BATTLE_GROUP_COMMAND) {
            body.addSectionHeading(
                    "Command Scheme and Preferred Tactics",
                    highlight,
                    darkColor,
                    Alignment.LMID,
                    4f);
            body.addPara(
                    "Controls how your %s coordinates divisions in combat. Temporary overrides on the Deployment Screen apply to that battle only.",
                    3f,
                    gray,
                    positive,
                    "Officer in Tactical Command (OTC)");

            addAuthorityDropdownRow(
                    body,
                    bodyWidth - 16f,
                    doctrine.getOtcAuthority(),
                    baseColor,
                    darkColor,
                    positive,
                    gray);

            addFleetWideFormationDropdownRow(
                    body,
                    bodyWidth - 16f,
                    doctrine.getFleetWideFormation(),
                    doctrine.isOrchestratedAdvance(),
                    baseColor,
                    darkColor,
                    positive,
                    gray);

            addMultiDivisionSetpieceDropdownRow(
                    body,
                    bodyWidth - 16f,
                    doctrine.getMultiDivisionSetpiece(),
                    baseColor,
                    darkColor,
                    positive,
                    gray);

            for (OtcPlay play : OtcPlay.values()) {
                addPlayToggleRow(
                        body,
                        bodyWidth - 16f,
                        play,
                        doctrine.isPlayEnabled(play),
                        baseColor,
                        darkColor,
                        positive,
                        gray);
            }

            addOperationalDoctrineSection(
                    body,
                    bodyWidth - 16f,
                    doctrine,
                    baseColor,
                    darkColor,
                    highlight,
                    positive,
                    gray);
        }

        if (activeTab == ActiveTab.ALL_DOCTRINE || activeTab == ActiveTab.DIVISION_MODIFIERS) {
            body.addSectionHeading(
                    "DIVISION DEFAULTS  (Click a Hull Group to Expand / Collapse)",
                    highlight,
                    darkColor,
                    Alignment.LMID,
                    4f);
            body.addPara(
                    "Default standing orders, formations, and spacing inherited by every division of each type (unless overridden in %s).",
                    3f,
                    gray,
                    highlight,
                    "Fleet Organization -> Configure");

            // Opening Mission Duration (30s - 60s) + Expand All / Collapse All buttons
            addOpeningDurationRow(
                    body,
                    bodyWidth - 16f,
                    doctrine.getOpeningDurationSeconds(),
                    baseColor,
                    darkColor,
                    positive);

            for (DoctrineHullGroup group : DoctrineHullGroup.values()) {
                boolean groupExpanded = expandedHullGroups.contains(group);
                addHullGroupAccordionRow(
                        body,
                        bodyWidth - 16f,
                        group,
                        groupExpanded,
                        doctrine,
                        baseColor,
                        darkColor,
                        highlight,
                        positive,
                        gray);
                if (!groupExpanded) {
                    continue;
                }

                for (DoctrineDivisionType dt : group.divisionTypes) {
                    int currSpacing = doctrine.getStationSpacing(dt);
                    int currInter = doctrine.getDivisionInterval(dt);
                    int currStandoff = doctrine.getStandoffRange(dt);
                    boolean currMatchGuns = doctrine.isStandoffMatchGuns(dt);
                    int currStrike = doctrine.getStrikeRange(dt);
                    boolean currMatchStrike = doctrine.isStrikeMatchWeapons(dt);
                    DivisionMissionType currOpenMis = doctrine.getOpeningMission(dt);
                    DivisionMissionType currMainMis = doctrine.getMainMission(dt);
                    LineStation currLineStation = doctrine.getLineStation(dt);
                    DivisionFormation currFormation = doctrine.getFormation(dt);
                    DivisionMovementStickiness currStickiness = doctrine.getMovementStickiness(dt);
                    DivisionEngineTelegraph currTelegraph = doctrine.getEngineTelegraph(dt);

                    boolean dtCollapsed = collapsedDivisionTypes.contains(dt);
                    addDivisionTypeCardHeaderRow(
                            body,
                            bodyWidth - 16f,
                            dt,
                            !dtCollapsed,
                            currLineStation,
                            currFormation,
                            currSpacing,
                            currInter,
                            currStandoff,
                            currMatchGuns,
                            currOpenMis,
                            currMainMis,
                            baseColor,
                            darkColor,
                            highlight,
                            positive,
                            gray);
                    if (dtCollapsed) {
                        continue;
                    }

                boolean scaledUi = CombatPhysicsProfile.isGlobalScaledEnvironment();
                int spacingStep = scaledUi ? 100 : 50;
                int intervalStep = scaledUi ? 250 : 100;
                int standoffStep = scaledUi ? 250 : 100;
                int strikeStep = scaledUi ? 150 : 50;
                int carrierStandoffStep = scaledUi ? 500 : 200;
                int currCarrierStandoff = doctrine.getCarrierStandoffRange(dt);
                boolean currMatchFighters = doctrine.isCarrierStandoffMatchFighterRange(dt);

                // 1. Standing Orders first (matching Configure Division): Opening, Main, Line Station, Standoff, Formation, Cohesion
                addMissionDropdownRow(
                        body,
                        bodyWidth - 16f,
                        "Opening (0-" + doctrine.getOpeningDurationSeconds() + "s):",
                        "OPEN_MIS_" + dt.name(),
                        currOpenMis,
                        DivisionMissionType.missionsForDoctrineType(dt),
                        "SET_OPEN_MIS:" + dt.name() + ":",
                        baseColor,
                        darkColor,
                        positive,
                        gray);

                addMissionDropdownRow(
                        body,
                        bodyWidth - 16f,
                        "Main Mission:",
                        "MAIN_MIS_" + dt.name(),
                        currMainMis,
                        DivisionMissionType.missionsForDoctrineType(dt),
                        "SET_MAIN_MIS:" + dt.name() + ":",
                        baseColor,
                        darkColor,
                        highlight,
                        gray);

                addPreferredSpaceRow(
                        body,
                        bodyWidth - 16f,
                        "Line Station: " + currLineStation.displayName,
                        currLineStation,
                        "SET_LINE_STATION:" + dt.name() + ":",
                        baseColor,
                        darkColor,
                        positive);

                boolean openIsCarrierStandoff = currOpenMis == DivisionMissionType.CARRIER_STANDOFF
                        || (currOpenMis != null && currOpenMis.isCarrierMission);
                boolean mainIsCarrierStandoff = currMainMis == DivisionMissionType.CARRIER_STANDOFF
                        || (currMainMis != null && currMainMis.isCarrierMission);
                boolean usesCarrierStandoff = openIsCarrierStandoff || mainIsCarrierStandoff;
                boolean usesGunStandoff = !openIsCarrierStandoff || !mainIsCarrierStandoff;

                if (usesGunStandoff) {
                    addStandoffModifierRow(
                            body,
                            bodyWidth - 16f,
                            currMatchGuns
                                    ? "Standoff Range: Match Guns"
                                    : String.format(Locale.ROOT, "Standoff Range: %du", currStandoff),
                            "Match Guns",
                            currStandoff,
                            currMatchGuns,
                            standoffStep,
                            PermanentDivisionManager.MIN_STANDOFF_RANGE_UNITS,
                            PermanentDivisionManager.getEffectiveMaxStandoffRangeUnits(),
                            getEffectiveStandoffRangePresets(dt),
                            "SET_STANDOFF_RANGE:" + dt.name() + ":",
                            baseColor,
                            darkColor,
                            highlight,
                            positive);
                    addStandoffModifierRow(
                            body,
                            bodyWidth - 16f,
                            currMatchStrike
                                    ? "Strike Range: Match Weapons"
                                    : String.format(Locale.ROOT, "Strike Range: %du", currStrike),
                            "Match Weapons",
                            currStrike,
                            currMatchStrike,
                            strikeStep,
                            PermanentDivisionManager.MIN_STRIKE_RANGE_UNITS,
                            PermanentDivisionManager.getEffectiveMaxStrikeRangeUnits(),
                            getEffectiveStrikeRangePresets(dt),
                            "SET_STRIKE_RANGE:" + dt.name() + ":",
                            baseColor,
                            darkColor,
                            highlight,
                            positive);
                }

                if (usesCarrierStandoff) {
                    addCarrierStandoffModifierRow(
                            body,
                            bodyWidth - 16f,
                            currMatchFighters
                                    ? "Carrier Standoff: Match Fighter Range"
                                    : String.format(Locale.ROOT, "Carrier Standoff: %du", currCarrierStandoff),
                            currCarrierStandoff,
                            currMatchFighters,
                            carrierStandoffStep,
                            PermanentDivisionManager.MIN_CARRIER_STANDOFF_RANGE_UNITS,
                            PermanentDivisionManager.getEffectiveMaxCarrierStandoffRangeUnits(),
                            getEffectiveCarrierStandoffRangePresets(),
                            "SET_CARRIER_STANDOFF_RANGE:" + dt.name() + ":",
                            baseColor,
                            darkColor,
                            highlight,
                            positive);
                }

                addFormationSelectorRow(
                        body,
                        bodyWidth - 16f,
                        "Formation: " + currFormation.shortName,
                        currFormation,
                        "SET_FORMATION:" + dt.name() + ":",
                        baseColor,
                        darkColor,
                        highlight,
                        gray);

                addMovementStickinessRow(
                        body,
                        bodyWidth - 16f,
                        "Cohesion: " + currStickiness.displayName,
                        currStickiness,
                        "SET_STICKINESS:" + dt.name() + ":",
                        baseColor,
                        darkColor,
                        positive,
                        gray);

                // 2. Spacing & C2 Tuning
                addUnitModifierRow(
                        body,
                        bodyWidth - 16f,
                        String.format(Locale.ROOT, "Ship Spacing: %du", currSpacing),
                        currSpacing,
                        spacingStep,
                        PermanentDivisionManager.MIN_STATION_SPACING_UNITS,
                        PermanentDivisionManager.getEffectiveMaxStationSpacingUnits(),
                        getEffectiveStationSpacingPresets(),
                        "SET_STATION_SPACING:" + dt.name() + ":",
                        baseColor,
                        darkColor,
                        positive);

                addUnitModifierRow(
                        body,
                        bodyWidth - 16f,
                        String.format(Locale.ROOT, "Division Interval: %du", currInter),
                        currInter,
                        intervalStep,
                        PermanentDivisionManager.MIN_DIVISION_INTERVAL_UNITS,
                        PermanentDivisionManager.getEffectiveMaxDivisionIntervalUnits(),
                        getEffectiveDivisionIntervalPresets(),
                        "SET_DIVISION_INTERVAL:" + dt.name() + ":",
                        baseColor,
                        darkColor,
                        positive);

                if (dt != DoctrineDivisionType.SERVICE_GROUP && doctrine.isSpeedGovernorEnabled()) {
                    addEngineTelegraphRow(
                            body,
                            bodyWidth - 16f,
                            "Telegraph: " + currTelegraph.shortName,
                            currTelegraph,
                            "SET_ENG_TELEGRAPH:" + dt.name() + ":",
                            baseColor,
                            darkColor,
                            positive,
                            gray);
                }

                if (!dt.isCarrierType() && dt != DoctrineDivisionType.SERVICE_GROUP) {
                    DivisionSetpieceAttack currSetpiece = doctrine.getSetpieceAttack(dt);
                    addDivisionSetpieceAttackRow(
                            body,
                            bodyWidth - 16f,
                            "Setpiece: " + currSetpiece.shortName,
                            currSetpiece,
                            "SET_DIV_SETPIECE:" + dt.name() + ":",
                            baseColor,
                            darkColor,
                            highlight,
                            gray);
                }

                ShipSkillCoordinationMode currSkillCoord = doctrine.getShipSkillCoordination(dt);
                addShipSkillCoordinationRow(
                        body,
                        bodyWidth - 16f,
                        "Ship Skills: " + currSkillCoord.displayName,
                        currSkillCoord,
                        "SET_SKILL_COORD:" + dt.name() + ":",
                        baseColor,
                        darkColor,
                        positive,
                        gray);

                if (!dt.isCarrierType() && dt != DoctrineDivisionType.SERVICE_GROUP) {
                    DivisionRammingMode currRamMode = doctrine.getRammingMode(dt);
                    DivisionRammingTargetScope currRamScope = doctrine.getRammingTargetScope(dt);
                    int currRamSlots = doctrine.getMaxRammingSlots(dt);
                    boolean ramOptsExpanded = expandedRammingOptionsTypes.contains(dt);
                    addRammingOptionsToggleRow(
                            body,
                            bodyWidth - 16f,
                            dt,
                            ramOptsExpanded,
                            currRamMode,
                            currRamScope,
                            currRamSlots,
                            baseColor,
                            darkColor,
                            highlight,
                            positive,
                            gray);
                    if (ramOptsExpanded) {
                        addRammingModeRow(
                                body,
                                bodyWidth - 16f,
                                "Ramming: " + currRamMode.displayName,
                                currRamMode,
                                "SET_RAM_MODE:" + dt.name() + ":",
                                baseColor,
                                darkColor,
                                positive,
                                gray);
                        addRammingTargetScopeRow(
                                body,
                                bodyWidth - 16f,
                                "Ram Target: " + currRamScope.displayName,
                                currRamScope,
                                "SET_RAM_SCOPE:" + dt.name() + ":",
                                baseColor,
                                darkColor,
                                highlight,
                                gray);
                        DivisionUiWidgets.addVoidstrikeDepthRow(
                                body,
                                bodyWidth - 16f,
                                28f,
                                CONTROL_COL_X,
                                subPanelPlugin,
                                buttonRegistrar,
                                "Max Ram Slots: " + currRamSlots,
                                highlight,
                                6f,
                                5f,
                                currRamSlots,
                                "SET_RAM_SLOTS:" + dt.name() + ":",
                                true,
                                false,
                                true,
                                28f,
                                22f,
                                32f,
                                baseColor,
                                darkColor,
                                highlight,
                                positive);
                    }
                }

                // Rows 7a-7g: Strike Craft & Wing Voidstrike Behavior Doctrine (collapsed under "Strike Craft Options")
                StrikeCraftMissionType currScOpenMis = doctrine.getStrikeCraftOpeningMission(dt);
                StrikeCraftMissionType currScMainMis = doctrine.getStrikeCraftMainMission(dt);
                PermanentDivisionManager.StrikeCraftCapReserve currScCapRes = doctrine.getStrikeCraftCapReserve(dt);
                VoidstrikeTargetingBias currVsBias = doctrine.getVoidstrikeTargetingBias(dt);
                boolean currVsFocusCv = doctrine.isVoidstrikeFocusCarriers(dt);
                VoidstrikeTargetObservance currVsObs = doctrine.getVoidstrikeObservance(dt);
                VoidstrikeCoordinationMode currVsCoord = doctrine.getVoidstrikeCoordination(dt);
                VoidstrikeAttackGeometry currVsGeom = doctrine.getVoidstrikeAttackGeometry(dt);
                VoidstrikeSplitMode currVsSplit = doctrine.getVoidstrikeSplitMode(dt);
                VoidstrikeGunneryMode currVsGun = doctrine.getVoidstrikeGunneryMode(dt);
                VoidstrikeAoaCorrection currVsAoa = doctrine.getVoidstrikeAoaCorrection(dt);
                SquadronFormation currFtrFm = doctrine.getFighterFormation(dt);
                SquadronFormation currFtrVsFm = doctrine.getFighterVoidstrikeFormation(dt);
                SquadronFormation currBmbFm = doctrine.getBomberFormation(dt);
                SquadronFormation currBmbVsFm = doctrine.getBomberVoidstrikeFormation(dt);
                int currVsDepth = doctrine.getVoidstrikeSquadronDepth(dt);
                int currVsWidth = doctrine.getVoidstrikeSquadronWidth(dt);

                boolean carrierOptsExpanded = expandedCarrierOptionsTypes.contains(dt);
                addCarrierOptionsToggleRow(
                        body,
                        bodyWidth - 16f,
                        dt,
                        carrierOptsExpanded,
                        currScOpenMis,
                        currScMainMis,
                        currVsObs,
                        currVsCoord,
                        currFtrFm,
                        currFtrVsFm,
                        currBmbFm,
                        currBmbVsFm,
                        currVsDepth,
                        currVsWidth,
                        baseColor,
                        darkColor,
                        highlight,
                        positive,
                        gray);

                if (carrierOptsExpanded) {
                    addStrikeCraftMissionDropdownRow(
                            body,
                            bodyWidth - 16f,
                            "Opening Strike Craft:",
                            "SC_OPEN_DD:" + dt.name(),
                            currScOpenMis,
                            "SET_SC_OPEN_MIS:" + dt.name() + ":",
                            baseColor,
                            darkColor,
                            positive,
                            gray);

                    addStrikeCraftMissionDropdownRow(
                            body,
                            bodyWidth - 16f,
                            "Main Strike Craft:",
                            "SC_MAIN_DD:" + dt.name(),
                            currScMainMis,
                            "SET_SC_MAIN_MIS:" + dt.name() + ":",
                            baseColor,
                            darkColor,
                            highlight,
                            gray);

                    addStrikeCraftCapReserveRow(
                            body,
                            bodyWidth - 16f,
                            "CAP Reserve: " + currScCapRes.displayName,
                            currScCapRes,
                            "SET_SC_CAP_RES:" + dt.name() + ":",
                            baseColor,
                            darkColor,
                            currScCapRes != PermanentDivisionManager.StrikeCraftCapReserve.NONE ? positive : highlight,
                            gray);

                    addVoidstrikeTargetingBiasRow(
                            body,
                            bodyWidth - 16f,
                            "Target Bias: " + currVsBias.displayName,
                            currVsBias,
                            "SET_VS_BIAS:" + dt.name() + ":",
                            baseColor,
                            darkColor,
                            highlight,
                            gray);

                    addVoidstrikeFocusCarriersRow(
                            body,
                            bodyWidth - 16f,
                            currVsFocusCv,
                            "SET_VS_CV_FOCUS:" + dt.name() + ":TOGGLE",
                            baseColor,
                            highlight,
                            positive,
                            gray);

                    addVoidstrikeObservanceRow(
                            body,
                            bodyWidth - 16f,
                            "Voidstrike Focus: " + currVsObs.displayName,
                            currVsObs,
                            "SET_VS_OBS:" + dt.name() + ":",
                            baseColor,
                            darkColor,
                            positive,
                            gray);

                    addVoidstrikeCoordinationRow(
                            body,
                            bodyWidth - 16f,
                            "Voidstrike Launch: " + currVsCoord.displayName,
                            currVsCoord,
                            "SET_VS_COORD:" + dt.name() + ":",
                            baseColor,
                            darkColor,
                            highlight,
                            gray);

                    addVoidstrikeAttackGeometryRow(
                            body,
                            bodyWidth - 16f,
                            "Strike Geometry: " + currVsGeom.displayName,
                            currVsGeom,
                            "SET_VS_GEOM:" + dt.name() + ":",
                            baseColor,
                            darkColor,
                            positive,
                            gray);

                    addVoidstrikeSplitModeRow(
                            body,
                            bodyWidth - 16f,
                            "Wing Split: " + currVsSplit.displayName,
                            currVsSplit,
                            "SET_VS_SPLIT:" + dt.name() + ":",
                            baseColor,
                            darkColor,
                            highlight,
                            gray);

                    addVoidstrikeGunneryModeRow(
                            body,
                            bodyWidth - 16f,
                            "Strike Gunnery: " + currVsGun.displayName,
                            currVsGun,
                            "SET_VS_GUN:" + dt.name() + ":",
                            baseColor,
                            darkColor,
                            highlight,
                            gray);

                    addVoidstrikeAoaCorrectionRow(
                            body,
                            bodyWidth - 16f,
                            "AoA Correction: " + currVsAoa.displayName,
                            currVsAoa,
                            "SET_VS_AOA:" + dt.name() + ":",
                            baseColor,
                            darkColor,
                            positive,
                            gray);

                    addSquadronFormationRow(
                            body,
                            bodyWidth - 16f,
                            "Fighter Form.: " + currFtrFm.shortName,
                            currFtrFm,
                            SquadronFormation.FIGHTER_GENERAL_OPTIONS,
                            "SET_FTR_FM:" + dt.name() + ":",
                            baseColor,
                            darkColor,
                            positive);

                    addSquadronFormationRow(
                            body,
                            bodyWidth - 16f,
                            "Fighter Voidstrike: " + currFtrVsFm.shortName,
                            currFtrVsFm,
                            SquadronFormation.FIGHTER_VOIDSTRIKE_OPTIONS,
                            "SET_FTR_VS_FM:" + dt.name() + ":",
                            baseColor,
                            darkColor,
                            highlight);

                    addSquadronFormationRow(
                            body,
                            bodyWidth - 16f,
                            "Bomber Form.: " + currBmbFm.shortName,
                            currBmbFm,
                            SquadronFormation.BOMBER_GENERAL_OPTIONS,
                            "SET_BMB_FM:" + dt.name() + ":",
                            baseColor,
                            darkColor,
                            positive);

                    addSquadronFormationRow(
                            body,
                            bodyWidth - 16f,
                            "Bomber Voidstrike: " + currBmbVsFm.shortName,
                            currBmbVsFm,
                            SquadronFormation.BOMBER_VOIDSTRIKE_OPTIONS,
                            "SET_BMB_VS_FM:" + dt.name() + ":",
                            baseColor,
                            darkColor,
                            highlight);

                    addVoidstrikeDepthRow(
                            body,
                            bodyWidth - 16f,
                            "Voidstrike Depth: " + currVsDepth,
                            currVsDepth,
                            "SET_VS_DEPTH:" + dt.name() + ":",
                            baseColor,
                            darkColor,
                            positive);

                        addVoidstrikeDepthRow(
                                body,
                                bodyWidth - 16f,
                                "Voidstrike Width: " + currVsWidth,
                                currVsWidth,
                                "SET_VS_WIDTH:" + dt.name() + ":",
                                baseColor,
                                darkColor,
                                highlight);
                    }
                }
            }
        }

        if (activeTab == ActiveTab.ALL_DOCTRINE || activeTab == ActiveTab.AUTO_ASSIGN_SCHEMES) {
            addAutoAssignSchemesSection(
                    body,
                    bodyWidth - 16f,
                    doctrine,
                    baseColor,
                    darkColor,
                    highlight,
                    positive,
                    gray);
        }

        if (activeTab == ActiveTab.ALL_DOCTRINE || activeTab == ActiveTab.HULL_LIMITS) {
            body.addSectionHeading(
                    "HULL LIMITS  (Max " + PermanentDivisionManager.MAX_DIVISION_SIZE + " / Div)",
                    highlight,
                    darkColor,
                    Alignment.LMID,
                    10f);
            body.addPara(
                    "Sets the minimum and maximum ships of each hull class that Fleet Organization and Auto-Assign will group into a single division (up to %s ships total per division).",
                    4f,
                    gray,
                    highlight,
                    String.valueOf(PermanentDivisionManager.MAX_DIVISION_SIZE));

            for (DoctrineHullCategory cat : DoctrineHullCategory.values()) {
                int currMin = doctrine.getMin(cat);
                int currMax = doctrine.getMax(cat);

                String secTitle = String.format(
                        "%s  (%d - %d ships)",
                        cat.displayName.toUpperCase(Locale.ROOT),
                        currMin,
                        currMax);
                body.addSectionHeading(secTitle, baseColor, darkColor, Alignment.LMID, 6f);

                // Row A: Minimum <cat> hulls for division
                addLimitRow(
                        body,
                        bodyWidth - 16f,
                        cat.minLabel,
                        currMin,
                        "SET_MIN:" + cat.name() + ":",
                        baseColor,
                        darkColor,
                        positive,
                        gray);

                // Row B: Maximum <cat> hulls for division
                addLimitRow(
                        body,
                        bodyWidth - 16f,
                        cat.maxLabel,
                        currMax,
                        "SET_MAX:" + cat.name() + ":",
                        baseColor,
                        darkColor,
                        highlight,
                        gray);
            }
        }

        if (activeTab == ActiveTab.ALL_DOCTRINE || activeTab == ActiveTab.NAMING_SCHEME) {
            addPlayerNamingSchemeSection(
                    body,
                    bodyWidth - 16f,
                    baseColor,
                    darkColor,
                    highlight,
                    positive,
                    gray);
        }

        contentContainer.addUIElement(body).inTL(12f, bodyTop);
        activeBodyScroller = body.getExternalScroller();
        if (activeBodyScroller != null && savedScrollY > 0f) {
            float contentH = body.getHeightSoFar();
            if (body.getPosition() != null && body.getPosition().getHeight() > contentH) {
                contentH = body.getPosition().getHeight();
            }
            float maxScroll = Math.max(0f, contentH - bodyHeight);
            if (maxScroll > 0f) {
                activeBodyScroller.setYOffset(Math.max(0f, Math.min(savedScrollY, maxScroll)));
            }
        }
    }

    private void addAutoAssignSchemesSection(
            TooltipMakerAPI body,
            float rowWidth,
            FleetDoctrineConfig doctrine,
            Color baseColor,
            Color darkColor,
            Color highlight,
            Color positive,
            Color gray) {

        body.addSectionHeading(
                "DIVISION CREATION  (Which Division Types Get Instantiated)",
                highlight,
                darkColor,
                Alignment.LMID,
                8f);
        body.addPara(
                "Choose which division types are created when organizing fleets (%s, %s, %s, and unorganized combat ships).",
                4f,
                baseColor,
                highlight,
                "Auto-Assign",
                "Reset & Auto-Form",
                "Colony Fleets");
        body.addPara(
                "Turning a specialist role %s does not exclude those ships - instead, they fold into standard gun-line divisions of their hull class (for example, turning %s OFF places Legions into %s).",
                3f,
                gray,
                positive,
                "OFF",
                "Battlecarrier: Capital",
                "Battleship Divisions");

        boolean cfWarships = doctrine.isCombatFreightersAsWarships();
        CustomPanelAPI cfRow = Global.getSettings().createCustom(rowWidth, 32f, subPanelPlugin);
        TooltipMakerAPI cfUi = cfRow.createUIElement(rowWidth, 32f, false);
        LabelAPI cfLbl = cfUi.addPara("Combat Freighters:", 0f, cfWarships ? positive : baseColor);
        float cfLblBot = DivisionUiWidgets.wrapLabelInPlace(cfLbl, 264f, 4f, 6f);
        DivisionUiWidgets.attachRowLabelTooltip(cfUi, (UIComponentAPI) cfLbl, "Combat Freighters:");
        String cfCmd = "SET_COMBAT_FREIGHTERS_WARSHIPS:" + (cfWarships ? "OFF" : "ON");
        ButtonAPI bCf = registerButton(
                cfUi.addButton(
                        cfWarships ? "As Warships: ON" : "As Warships: OFF",
                        cfCmd,
                        cfWarships ? positive : gray,
                        darkColor,
                        Alignment.MID,
                        CutStyle.TL_BR,
                        186f,
                        22f,
                        0f),
                cfCmd);
        if (cfWarships) bCf.highlight();
        bCf.getPosition().inTL(276f, 5f);
        String cfDesc = cfWarships
                ? "Armed freighters join combat divisions."
                : "Armed freighters group into Service Groups instead.";
        LabelAPI cfDescLbl = cfUi.addPara(cfDesc, 0f, cfWarships ? baseColor : gray);
        float cfDescBot = DivisionUiWidgets.wrapLabelInPlace(cfDescLbl, rowWidth - 480f, 472f, 6f);
        DivisionUiWidgets.attachRowLabelTooltip(cfUi, (UIComponentAPI) cfDescLbl, "Combat Freighters:");
        DivisionUiWidgets.resizeRowToFit(cfRow, cfUi, rowWidth, Math.max(32f, Math.max(cfLblBot + 4f, cfDescBot + 4f)));
        cfRow.addUIElement(cfUi).inTL(0f, 0f);
        body.addCustom(cfRow, 6f);

        body.addSectionHeading(
                "BY COMBAT ROLE  (Shows Created Division Type vs. Fallback When OFF)",
                baseColor,
                darkColor,
                Alignment.LMID,
                6f);

        for (AutoAssignCapability cap : AutoAssignCapability.values()) {
            addCapabilitySchemeRow(body, rowWidth, doctrine, cap, baseColor, darkColor, highlight, positive, gray);
        }

        body.addSectionHeading(
                "BY HULL CLASS  (Master Toggles per Ship Size)",
                baseColor,
                darkColor,
                Alignment.LMID,
                8f);

        for (AutoAssignHull hull : AutoAssignHull.values()) {
            addHullSchemeRow(body, rowWidth, doctrine, hull, baseColor, darkColor, highlight, positive, gray);
        }
    }

    private static String shortSchemeOutcomeLabel(AutoAssignCapability cap, AutoAssignHull hull, boolean effectiveOn) {
        if (effectiveOn) {
            return cap.describeInstantiatedDivision(hull).replace(" Division", " Div");
        }
        String fb = cap.describeFallbackWhenDisabled(hull)
                .replace(" (or Force)", "")
                .replace(" Division", " Div");
        return "-> " + fb;
    }

    private void addCapabilitySchemeRow(
            TooltipMakerAPI body,
            float rowWidth,
            FleetDoctrineConfig doctrine,
            AutoAssignCapability cap,
            Color baseColor,
            Color darkColor,
            Color highlight,
            Color positive,
            Color gray) {
        float rowH = 46f;
        CustomPanelAPI row = Global.getSettings().createCustom(rowWidth, rowH, subPanelPlugin);
        TooltipMakerAPI ui = row.createUIElement(rowWidth, rowH, false);

        boolean capOn = doctrine.isCapabilityEnabled(cap);
        LabelAPI titleLbl = ui.addPara(cap.displayName + ":", 0f, capOn ? positive : baseColor);
        float titleBot = DivisionUiWidgets.wrapLabelInPlace(titleLbl, 264f, 4f, 3f);
        LabelAPI descLbl = ui.addPara(cap.summary, 0f, gray);
        float descBot = DivisionUiWidgets.wrapLabelInPlace(descLbl, 264f, 4f, titleBot + 1f);
        String capTipBody = cap.summary + " Toggle individual hull-size cells on the right to control which division types are instantiated vs. folded into fallback divisions.";
        DivisionUiWidgets.addTooltip(ui, (UIComponentAPI) titleLbl, "Combat Role: " + cap.displayName, capTipBody, null, null, DivisionCodexSetup.ENTRY_ORGANIZATION);
        DivisionUiWidgets.addTooltip(ui, (UIComponentAPI) descLbl, "Combat Role: " + cap.displayName, capTipBody, null, null, DivisionCodexSetup.ENTRY_ORGANIZATION);

        ButtonAPI bMaster = registerButton(
                ui.addButton(
                        capOn ? "Role: ON" : "Role: OFF",
                        "SET_AA_CAP:" + cap.name() + ":" + (capOn ? "OFF" : "ON"),
                        capOn ? positive : gray,
                        darkColor,
                        Alignment.MID,
                        CutStyle.ALL,
                        118f,
                        22f,
                        0f),
                "SET_AA_CAP:" + cap.name() + ":" + (capOn ? "OFF" : "ON"));
        if (capOn) bMaster.highlight();
        bMaster.getPosition().inTL(276f, 4f);

        float colStart = 404f;
        float colStride = Math.max(186f, Math.min(212f, (float) Math.floor((rowWidth - colStart - 4f) / 4f)));
        float cellBtnW = Math.min(182f, colStride - 8f);
        float maxCellBottom = 30f;

        for (AutoAssignHull hull : AutoAssignHull.values()) {
            float colX = colStart + hull.ordinal() * colStride;
            if (!cap.supportsHull(hull)) {
                LabelAPI naLbl = ui.addPara("-", 0f, gray);
                DivisionUiWidgets.wrapLabelInPlace(naLbl, 24f, colX + cellBtnW * 0.45f, 8f);
                continue;
            }
            boolean effectiveOn = doctrine.isSchemeEnabled(cap, hull);
            boolean rawCellOn = doctrine.isRawSchemeCellEnabled(cap, hull);
            boolean nextState = !effectiveOn;
            String cmd = "SET_AA_SCHEME:" + cap.name() + ":" + hull.name() + ":" + (nextState ? "ON" : "OFF");
            ButtonAPI bHull = registerButton(
                    ui.addButton(
                            hull.shortName + ": " + (effectiveOn ? "ON" : "OFF"),
                            cmd,
                            effectiveOn ? highlight : (rawCellOn ? gray : Misc.getNegativeHighlightColor()),
                            darkColor,
                            Alignment.MID,
                            CutStyle.ALL,
                            cellBtnW,
                            22f,
                            0f),
                    cmd);
            if (effectiveOn) bHull.highlight();
            bHull.getPosition().inTL(colX, 4f);

            String outText = shortSchemeOutcomeLabel(cap, hull, effectiveOn);
            LabelAPI outLbl = ui.addPara(outText, 0f, effectiveOn ? baseColor : gray);
            float outBot = DivisionUiWidgets.wrapLabelInPlace(outLbl, cellBtnW + 4f, colX + 2f, 28f);
            if (outBot > maxCellBottom) {
                maxCellBottom = outBot;
            }
        }

        DivisionUiWidgets.resizeRowToFit(row, ui, rowWidth, Math.max(rowH, Math.max(descBot + 4f, maxCellBottom + 4f)));
        row.addUIElement(ui).inTL(0f, 0f);
        body.addCustom(row, 4f);
    }

    private void addHullSchemeRow(
            TooltipMakerAPI body,
            float rowWidth,
            FleetDoctrineConfig doctrine,
            AutoAssignHull hull,
            Color baseColor,
            Color darkColor,
            Color highlight,
            Color positive,
            Color gray) {
        float rowH = 32f;
        CustomPanelAPI row = Global.getSettings().createCustom(rowWidth, rowH, subPanelPlugin);
        TooltipMakerAPI ui = row.createUIElement(rowWidth, rowH, false);

        boolean hullOn = doctrine.isHullEnabled(hull);
        LabelAPI hullLbl = ui.addPara(hull.displayName + " Hulls:", 0f, hullOn ? positive : baseColor);
        float lblBot = DivisionUiWidgets.wrapLabelInPlace(hullLbl, 264f, 4f, 6f);
        DivisionUiWidgets.addTooltip(
                ui,
                (UIComponentAPI) hullLbl,
                hull.displayName + " Division Creation",
                "Controls which combat roles instantiate dedicated " + hull.displayName
                        + " divisions during Auto-Assign, Reset & Auto-Form, and Colony Fleet generation.",
                null,
                null,
                DivisionCodexSetup.ENTRY_ORGANIZATION);

        ButtonAPI bMaster = registerButton(
                ui.addButton(
                        hullOn ? "Hull: ON" : "Hull: OFF",
                        "SET_AA_HULL:" + hull.name() + ":" + (hullOn ? "OFF" : "ON"),
                        hullOn ? positive : gray,
                        darkColor,
                        Alignment.MID,
                        CutStyle.ALL,
                        118f,
                        22f,
                        0f),
                "SET_AA_HULL:" + hull.name() + ":" + (hullOn ? "OFF" : "ON"));
        if (hullOn) bMaster.highlight();
        bMaster.getPosition().inTL(276f, 5f);

        float x = 404f;
        float startCapX = x;
        float btnY = 5f;
        float btnW = 122f;
        for (AutoAssignCapability cap : AutoAssignCapability.values()) {
            if (!cap.supportsHull(hull)) continue;
            if (x + btnW > rowWidth - 6f && x > startCapX) {
                x = startCapX;
                btnY += 26f;
            }
            boolean effectiveOn = doctrine.isSchemeEnabled(cap, hull);
            boolean rawCellOn = doctrine.isRawSchemeCellEnabled(cap, hull);
            boolean nextState = !effectiveOn;
            String cmd = "SET_AA_SCHEME:" + cap.name() + ":" + hull.name() + ":" + (nextState ? "ON" : "OFF");
            ButtonAPI bCap = registerButton(
                    ui.addButton(
                            cap.shortName + ": " + (effectiveOn ? "ON" : "OFF"),
                            cmd,
                            effectiveOn ? highlight : (rawCellOn ? gray : Misc.getNegativeHighlightColor()),
                            darkColor,
                            Alignment.MID,
                            CutStyle.ALL,
                            btnW,
                            22f,
                            0f),
                    cmd);
            if (effectiveOn) bCap.highlight();
            bCap.getPosition().inTL(x, btnY);
            x += btnW + 6f;
        }

        DivisionUiWidgets.resizeRowToFit(row, ui, rowWidth, Math.max(rowH, Math.max(lblBot + 4f, btnY + 27f)));
        row.addUIElement(ui).inTL(0f, 0f);
        body.addCustom(row, 3f);
    }

    private void addPlayerNamingSchemeSection(
            TooltipMakerAPI body,
            float rowWidth,
            Color baseColor,
            Color darkColor,
            Color highlight,
            Color positive,
            Color gray) {

        PlayerNamingConfig namingCfg = DivisionNomenclature.getPlayerNamingConfig();
        DivisionNomenclature.NamingPresetDef currentPreset = namingCfg.getPresetDef();
        NumberingStyle currentNumbering = namingCfg.getNumberingStyle();

        body.addSectionHeading(
                "FLEET NOMENCLATURE",
                highlight,
                darkColor,
                Alignment.LMID,
                10f);

        // 1. Naming Preset Dropdown
        boolean expanded = NAMING_PRESET_DROPDOWN_KEY.equals(expandedDropdownKey);
        CustomPanelAPI presetRow = Global.getSettings().createCustom(rowWidth, 30f, subPanelPlugin);
        TooltipMakerAPI presetUi = presetRow.createUIElement(rowWidth, 30f, false);
        presetUi.addPara("Naming Preset:", 0f, baseColor).getPosition().inTL(6f, 6f);

        String toggleAct = "TOGGLE_DD:" + NAMING_PRESET_DROPDOWN_KEY;
        String btnText = (expanded ? "[^] " : "[v] ") + currentPreset.displayName;
        ButtonAPI bToggle = registerButton(
                presetUi.addButton(
                        btnText,
                        toggleAct,
                        positive,
                        darkColor,
                        Alignment.LMID,
                        CutStyle.TL_BR,
                        510f,
                        24f,
                        0f),
                toggleAct);
        if (expanded) bToggle.highlight();
        bToggle.getPosition().inTL(CONTROL_COL_X, 3f);

        ButtonAPI bApplyNamingFaction = registerButton(
                presetUi.addButton(
                        "Apply to Colony Fleets",
                        "APPLY_NAMING_TO_FACTION_FLEETS",
                        lastAppliedNamingFleetCount >= 0 ? positive : highlight,
                        darkColor,
                        Alignment.MID,
                        CutStyle.TL_BR,
                        224f,
                        24f,
                        0f),
                "APPLY_NAMING_TO_FACTION_FLEETS");
        bApplyNamingFaction.getPosition().inTL(rowWidth - 210f - 8f - 224f, 3f);

        ButtonAPI bApplyExisting = registerButton(
                presetUi.addButton(
                        "Rename Fleet Divs",
                        "APPLY_NAMING_TO_EXISTING",
                        highlight,
                        darkColor,
                        Alignment.MID,
                        CutStyle.ALL,
                        204f,
                        24f,
                        0f),
                "APPLY_NAMING_TO_EXISTING");
        bApplyExisting.getPosition().inTL(rowWidth - 210f, 3f);

        presetUi.setHeightSoFar(30f);
        presetRow.addUIElement(presetUi).inTL(0f, 0f);
        body.addCustom(presetRow, 3f);

        if (expanded) {
            for (DivisionNomenclature.NamingPresetDef opt : DivisionNomenclature.getPlayerSelectablePresetDefs()) {
                boolean isCurrent = (opt != null && currentPreset != null && opt.id.equalsIgnoreCase(currentPreset.id));
                CustomPanelAPI optPanel = Global.getSettings().createCustom(rowWidth, 28f, subPanelPlugin);
                TooltipMakerAPI optUi = optPanel.createUIElement(rowWidth, 28f, false);
                String selAct = "SET_NAMING_PRESET:" + opt.id;
                ButtonAPI bOpt = registerButton(
                        optUi.addButton(
                                (isCurrent ? "* " : "   ") + opt.displayName,
                                selAct,
                                isCurrent ? positive : baseColor,
                                darkColor,
                                Alignment.LMID,
                                CutStyle.ALL,
                                460f,
                                22f,
                                0f),
                        selAct);
                if (isCurrent) bOpt.highlight();
                bOpt.getPosition().inTL(CONTROL_COL_X + 12f, 3f);

                LabelAPI optSumLbl = optUi.addPara(opt.summary, 0f, gray);
                float sumBot = DivisionUiWidgets.wrapLabelInPlace(
                        optSumLbl, rowWidth - (CONTROL_COL_X + 484f) - 8f, CONTROL_COL_X + 484f, 5f);
                DivisionUiWidgets.resizeRowToFit(optPanel, optUi, rowWidth, Math.max(28f, sumBot + 4f));
                optPanel.addUIElement(optUi).inTL(0f, 0f);
                body.addCustom(optPanel, 2f);
            }
        } else {
            float descW = rowWidth - CONTROL_COL_X - 10f;
            CustomPanelAPI descPanel = Global.getSettings().createCustom(rowWidth, 22f, subPanelPlugin);
            TooltipMakerAPI descUi = descPanel.createUIElement(descW, 22f, false);
            LabelAPI descLbl = descUi.addPara(currentPreset.summary, 0f, gray);
            float descBot = DivisionUiWidgets.wrapLabelInPlace(descLbl, descW - 6f, 0f, 2f);
            float descH = Math.max(22f, descBot + 3f);
            descUi.setHeightSoFar(descH);
            if (descUi.getPosition() != null) descUi.getPosition().setSize(descW, descH);
            if (descPanel.getPosition() != null) descPanel.getPosition().setSize(rowWidth, descH);
            descPanel.addUIElement(descUi).inTL(CONTROL_COL_X, 0f);
            body.addCustom(descPanel, 2f);
        }

        // 2. Numbering Style Row
        CustomPanelAPI numRow = Global.getSettings().createCustom(rowWidth, 30f, subPanelPlugin);
        TooltipMakerAPI numUi = numRow.createUIElement(rowWidth, 30f, false);
        LabelAPI numLbl = numUi.addPara("Numbering Style:", 0f, baseColor);
        DivisionUiWidgets.wrapLabelInPlace(numLbl, CONTROL_COL_X - 14f, 6f, 6f);

        float xCursor = CONTROL_COL_X;
        for (NumberingStyle style : NumberingStyle.values()) {
            boolean selected = (style == currentNumbering);
            String act = "SET_NUMBERING_STYLE:" + style.name();
            ButtonAPI bStyle = registerButton(
                    numUi.addButton(
                            style.displayName,
                            act,
                            selected ? positive : baseColor,
                            darkColor,
                            Alignment.MID,
                            CutStyle.ALL,
                            164f,
                            22f,
                            0f),
                    act);
            if (selected) bStyle.highlight();
            bStyle.getPosition().inTL(xCursor, 4f);
            xCursor += 172f;
        }
        numUi.setHeightSoFar(30f);
        numRow.addUIElement(numUi).inTL(0f, 0f);
        body.addCustom(numRow, 4f);

        // 3. Custom Officer in Tactical Command Title Row
        CustomPanelAPI otcTitleRow = Global.getSettings().createCustom(rowWidth, 30f, subPanelPlugin);
        TooltipMakerAPI otcTitleUi = otcTitleRow.createUIElement(rowWidth, 30f, false);
        LabelAPI otcTitleLbl = otcTitleUi.addPara("Officer in Tactical Command:", 0f, baseColor);
        float otcLblBot = DivisionUiWidgets.wrapLabelInPlace(otcTitleLbl, CONTROL_COL_X - 14f, 6f, 6f);
        customOtcTitleField = otcTitleUi.addTextField(240f, 22f, "graphics/fonts/insignia15LTaa.fnt", 0f);
        customOtcTitleField.setText(namingCfg.getCustomOtcTitle());
        customOtcTitleField.getPosition().inTL(CONTROL_COL_X, 4f);

        String resolvedOtcPreview = DivisionNomenclature.resolveOtcCommanderTitle(
                currentPreset.category,
                true,
                false,
                currentPreset.defaultOtcTitle);
        LabelAPI otcPrevLbl = otcTitleUi.addPara(
                "Active Officer in Tactical Command Tag: [%s]",
                0f,
                gray,
                positive,
                resolvedOtcPreview);
        float prevX = CONTROL_COL_X + 256f;
        float saveBtnX = rowWidth - 182f;
        float otcPrevBot = DivisionUiWidgets.wrapLabelInPlace(otcPrevLbl, saveBtnX - prevX - 10f, prevX, 6f);

        ButtonAPI bSavePrefixes = registerButton(
                otcTitleUi.addButton(
                        "Save Custom Prefixes",
                        "SAVE_CUSTOM_PREFIXES",
                        positive,
                        darkColor,
                        Alignment.MID,
                        CutStyle.ALL,
                        176f,
                        24f,
                        0f),
                "SAVE_CUSTOM_PREFIXES");
        bSavePrefixes.getPosition().inTL(saveBtnX, 3f);

        DivisionUiWidgets.resizeRowToFit(
                otcTitleRow, otcTitleUi, rowWidth, Math.max(30f, Math.max(otcLblBot, otcPrevBot) + 4f));
        otcTitleRow.addUIElement(otcTitleUi).inTL(0f, 0f);
        body.addCustom(otcTitleRow, 4f);

        // 3b. Custom Voidstrike / Space Strike Designation Row
        CustomPanelAPI vsTermRow = Global.getSettings().createCustom(rowWidth, 30f, subPanelPlugin);
        TooltipMakerAPI vsTermUi = vsTermRow.createUIElement(rowWidth, 30f, false);
        LabelAPI vsTermLbl = vsTermUi.addPara("Voidstrike Designation:", 0f, baseColor);
        float vsLblBot = DivisionUiWidgets.wrapLabelInPlace(vsTermLbl, CONTROL_COL_X - 14f, 6f, 6f);
        customVoidstrikeTermField = vsTermUi.addTextField(240f, 22f, "graphics/fonts/insignia15LTaa.fnt", 0f);
        String activeVsTerm = namingCfg.getVoidstrikeTerm();
        customVoidstrikeTermField.setText(activeVsTerm);
        customVoidstrikeTermField.getPosition().inTL(CONTROL_COL_X, 4f);

        String vsSample1 = activeVsTerm + " 1";
        String vsSample2 = activeVsTerm + " 2";
        LabelAPI vsPrevLbl = vsTermUi.addPara(
                "Preview:  \"%s\",  \"%s\"",
                0f,
                gray,
                highlight,
                vsSample1,
                vsSample2);
        float vsPrevBot = DivisionUiWidgets.wrapLabelInPlace(
                vsPrevLbl, rowWidth - (CONTROL_COL_X + 256f) - 8f, CONTROL_COL_X + 256f, 6f);
        DivisionUiWidgets.resizeRowToFit(
                vsTermRow, vsTermUi, rowWidth, Math.max(30f, Math.max(vsLblBot, vsPrevBot) + 4f));
        vsTermRow.addUIElement(vsTermUi).inTL(0f, 0f);
        body.addCustom(vsTermRow, 4f);

        // 4. Per-Archetype Custom Prefix Rows
        body.addSectionHeading(
                "DIVISION TYPE PREFIXES",
                baseColor,
                darkColor,
                Alignment.LMID,
                6f);

        for (DivisionArchetype arch : CUSTOMIZABLE_ARCHETYPES) {
            CustomPanelAPI archRow = Global.getSettings().createCustom(rowWidth, 28f, subPanelPlugin);
            TooltipMakerAPI archUi = archRow.createUIElement(rowWidth, 28f, false);

            LabelAPI archLbl = archUi.addPara(arch.shortPrefix + ":", 0f, baseColor);
            float archLblBot = DivisionUiWidgets.wrapLabelInPlace(archLbl, CONTROL_COL_X - 14f, 6f, 5f);

            TextFieldAPI tf = archUi.addTextField(240f, 22f, "graphics/fonts/insignia15LTaa.fnt", 0f);
            tf.setText(namingCfg.getPrefixForArchetype(arch));
            tf.getPosition().inTL(CONTROL_COL_X, 3f);
            prefixTextFields.put(arch, tf);

            String sample1 = DivisionNomenclature.formatPlayerDivisionName(arch, 1);
            String sample2 = DivisionNomenclature.formatPlayerDivisionName(arch, 2);
            LabelAPI sampleLbl = archUi.addPara(
                    "Preview:  \"%s\",  \"%s\"",
                    0f,
                    gray,
                    highlight,
                    sample1,
                    sample2);
            float sampleBot = DivisionUiWidgets.wrapLabelInPlace(
                    sampleLbl, rowWidth - (CONTROL_COL_X + 256f) - 8f, CONTROL_COL_X + 256f, 5f);

            DivisionUiWidgets.resizeRowToFit(
                    archRow, archUi, rowWidth, Math.max(28f, Math.max(archLblBot, sampleBot) + 4f));
            archRow.addUIElement(archUi).inTL(0f, 0f);
            body.addCustom(archRow, 2f);
        }
    }

    private void addHullGroupAccordionRow(
            TooltipMakerAPI body,
            float rowWidth,
            DoctrineHullGroup group,
            boolean expanded,
            FleetDoctrineConfig doctrine,
            Color baseColor,
            Color darkColor,
            Color highlight,
            Color positive,
            Color gray) {
        float baseH = 32f;
        CustomPanelAPI rowPanel = Global.getSettings().createCustom(rowWidth, baseH, subPanelPlugin);
        TooltipMakerAPI rowUi = rowPanel.createUIElement(rowWidth, baseH, false);

        String toggleAct = "TOGGLE_HULL_GROUP:" + group.name();
        String btnLabel = String.format(
                Locale.ROOT,
                "%s %s (%d)",
                expanded ? "[-]" : "[+]",
                group.displayName.toUpperCase(Locale.ROOT),
                group.divisionTypes.length);
        ButtonAPI bGroup = registerButton(
                rowUi.addButton(
                        btnLabel,
                        toggleAct,
                        expanded ? highlight : positive,
                        darkColor,
                        Alignment.LMID,
                        CutStyle.TL_BR,
                        286f,
                        24f,
                        0f),
                toggleAct);
        if (expanded) {
            bGroup.highlight();
        }
        bGroup.getPosition().inTL(4f, 4f);

        DivisionUiWidgets.resizeRowToFit(rowPanel, rowUi, rowWidth, baseH);
        rowPanel.addUIElement(rowUi).inTL(0f, 0f);
        body.addCustom(rowPanel, expanded ? 4f : 3f);
    }

    private void addDivisionTypeCardHeaderRow(
            TooltipMakerAPI body,
            float rowWidth,
            DoctrineDivisionType dt,
            boolean expanded,
            LineStation currLineStation,
            DivisionFormation currFormation,
            int currSpacing,
            int currInter,
            int currStandoff,
            boolean currMatchGuns,
            DivisionMissionType currOpenMis,
            DivisionMissionType currMainMis,
            Color baseColor,
            Color darkColor,
            Color highlight,
            Color positive,
            Color gray) {
        float baseH = 28f;
        CustomPanelAPI rowPanel = Global.getSettings().createCustom(rowWidth, baseH, subPanelPlugin);
        TooltipMakerAPI rowUi = rowPanel.createUIElement(rowWidth, baseH, false);

        String toggleAct = "TOGGLE_DT_CARD:" + dt.name();
        String btnLabel = (expanded ? "[-] " : "[+] ") + dt.displayName.toUpperCase(Locale.ROOT);
        ButtonAPI bCard = registerButton(
                rowUi.addButton(
                        btnLabel,
                        toggleAct,
                        expanded ? highlight : baseColor,
                        darkColor,
                        Alignment.LMID,
                        CutStyle.ALL,
                        278f,
                        22f,
                        0f),
                toggleAct);
        if (expanded) {
            bCard.highlight();
        }
        bCard.getPosition().inTL(14f, 3f);

        FleetDoctrineConfig docMeta = PermanentDivisionManager.getFleetDoctrine();
        StrikeCraftMissionType metaScOpen = docMeta.getStrikeCraftOpeningMission(dt);
        StrikeCraftMissionType metaScMain = docMeta.getStrikeCraftMainMission(dt);
        String scSuffix = (metaScOpen != StrikeCraftMissionType.MATCH_DIVISION
                || metaScMain != StrikeCraftMissionType.MATCH_DIVISION)
                ? ("  |  SC: " + metaScOpen.shortName + " -> " + metaScMain.shortName)
                : "";
        boolean cardUsesCarrierStandoff = (currOpenMis == DivisionMissionType.CARRIER_STANDOFF
                || (currOpenMis != null && currOpenMis.isCarrierMission))
                && (currMainMis == DivisionMissionType.CARRIER_STANDOFF
                || (currMainMis != null && currMainMis.isCarrierMission));
        String standoffSummary = cardUsesCarrierStandoff
                ? (docMeta.isCarrierStandoffMatchFighterRange(dt)
                        ? "Match Fighter Range"
                        : (docMeta.getCarrierStandoffRange(dt) + "u"))
                : (currMatchGuns ? "Match Guns" : (currStandoff + "u"));
        String meta = String.format(
                Locale.ROOT,
                "%s  |  %s  |  Spacing %du / Interval %du / Standoff %s  |  %s -> %s%s",
                currLineStation.displayName,
                currFormation.shortName,
                currSpacing,
                currInter,
                standoffSummary,
                currOpenMis.shortName,
                currMainMis.shortName,
                scSuffix);
        LabelAPI metaLbl = rowUi.addPara(meta, 0f, expanded ? positive : gray);
        float metaBot = DivisionUiWidgets.wrapLabelInPlace(metaLbl, rowWidth - 310f, 302f, 5f);

        DivisionUiWidgets.resizeRowToFit(rowPanel, rowUi, rowWidth, Math.max(baseH, metaBot + 4f));
        rowPanel.addUIElement(rowUi).inTL(0f, 0f);
        body.addCustom(rowPanel, 4f);
    }

    private void addOpeningDurationRow(
            TooltipMakerAPI body,
            float rowWidth,
            int currentSeconds,
            Color baseColor,
            Color darkColor,
            Color activeValueColor) {

        CustomPanelAPI rowPanel = Global.getSettings().createCustom(rowWidth, 28f, subPanelPlugin);
        TooltipMakerAPI rowUi = rowPanel.createUIElement(rowWidth, 28f, false);

        String label = String.format(Locale.ROOT, "Opening Duration: %ds", currentSeconds);
        LabelAPI durLbl = rowUi.addPara(label, 0f, activeValueColor, label);
        float lblBot = DivisionUiWidgets.wrapLabelInPlace(durLbl, CONTROL_COL_X - 14f, 6f, 5f);
        DivisionUiWidgets.attachRowLabelTooltip(rowUi, (UIComponentAPI) durLbl, label);

        float xCursor = CONTROL_COL_X;
        for (int sec : OPENING_DURATION_PRESETS) {
            boolean selected = (sec == currentSeconds);
            String act = "SET_OPEN_DUR:" + sec;
            ButtonAPI bSec = registerButton(
                    rowUi.addButton(
                            sec + "s",
                            act,
                            selected ? activeValueColor : baseColor,
                            darkColor,
                            Alignment.MID,
                            CutStyle.ALL,
                            68f,
                            22f,
                            0f),
                    act);
            if (selected) {
                bSec.highlight();
            }
            bSec.getPosition().inTL(xCursor, 3f);
            xCursor += 76f;
        }

        ButtonAPI bExpandAll = registerButton(
                rowUi.addButton(
                        "Expand All",
                        "EXPAND_ALL_HULL_GROUPS",
                        baseColor,
                        darkColor,
                        Alignment.MID,
                        CutStyle.TL_BR,
                        116f,
                        22f,
                        0f),
                "EXPAND_ALL_HULL_GROUPS");
        bExpandAll.getPosition().inTL(rowWidth - 116f - 8f - 116f, 3f);

        ButtonAPI bCollapseAll = registerButton(
                rowUi.addButton(
                        "Collapse All",
                        "COLLAPSE_ALL_HULL_GROUPS",
                        baseColor,
                        darkColor,
                        Alignment.MID,
                        CutStyle.TL_BR,
                        116f,
                        22f,
                        0f),
                "COLLAPSE_ALL_HULL_GROUPS");
        bCollapseAll.getPosition().inTL(rowWidth - 116f, 3f);

        DivisionUiWidgets.resizeRowToFit(rowPanel, rowUi, rowWidth, Math.max(28f, lblBot + 4f));
        rowPanel.addUIElement(rowUi).inTL(0f, 0f);
        body.addCustom(rowPanel, 4f);
    }


    private final List<DivisionUiWidgets.OtcPennantBox> otcPennantBoxes = new ArrayList<>();
    private final List<DivisionUiWidgets.OperationalTemplateBox> opTemplateBoxes = new ArrayList<>();

    public static void renderOperationalTemplateBox(
            OperationalTemplate template,
            float boxX,
            float boxY,
            float boxW,
            float boxH,
            boolean isSelected,
            boolean isHovered,
            float alphaMult) {
        if (alphaMult <= 0.01f) return;
        float bx = (float) Math.round(boxX);
        float by = (float) Math.round(boxY);
        float bw = (float) Math.round(boxW);
        float bh = (float) Math.round(boxH);

        GL11.glDisable(GL11.GL_TEXTURE_2D);
        GL11.glEnable(GL11.GL_BLEND);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);

        // 1. Dark backing plate + subtle golden deployment wash when selected (matching OTC Authority Pennant box)
        if (isSelected) {
            GL11.glColor4f(0.06f, 0.10f, 0.16f, 0.92f * alphaMult);
        } else if (isHovered) {
            GL11.glColor4f(0.07f, 0.12f, 0.20f, 0.88f * alphaMult);
        } else {
            GL11.glColor4f(0.03f, 0.06f, 0.10f, 0.84f * alphaMult);
        }
        GL11.glBegin(GL11.GL_QUADS);
        GL11.glVertex2f(bx, by);
        GL11.glVertex2f(bx + bw, by);
        GL11.glVertex2f(bx + bw, by + bh);
        GL11.glVertex2f(bx, by + bh);
        GL11.glEnd();

        if (isSelected) {
            GL11.glColor4f(1.0f, 0.84f, 0.16f, 0.11f * alphaMult);
            GL11.glBegin(GL11.GL_QUADS);
            GL11.glVertex2f(bx + 1f, by + 1f);
            GL11.glVertex2f(bx + bw - 1f, by + 1f);
            GL11.glVertex2f(bx + bw - 1f, by + bh - 1f);
            GL11.glVertex2f(bx + 1f, by + bh - 1f);
            GL11.glEnd();
        }
        GL11.glEnable(GL11.GL_TEXTURE_2D);
        GL11.glColor4f(1f, 1f, 1f, 1f);

        // 2. Render Conduct of Battle Naval Pennant sprite centered in box (supports null -> Custom Conduct pennant)
        String iconKey = (template != null)
                ? template.getSettingsIconKey()
                : OperationalTemplate.CUSTOM_CONDUCT_ICON_KEY;
        String spritePath = (template != null)
                ? template.getSpritePath()
                : OperationalTemplate.CUSTOM_CONDUCT_SPRITE_PATH;
        try {
            SpriteAPI sprite = loadFormationSpriteSafe(iconKey, spritePath);
            if (sprite != null) {
                float prevW = sprite.getWidth();
                float prevH = sprite.getHeight();
                float prevCx = sprite.getCenterX();
                float prevCy = sprite.getCenterY();
                Color prevColor = sprite.getColor();
                float prevAlpha = sprite.getAlphaMult();
                float drawSize = (float) Math.round(Math.max(16f, Math.min(bw, bh) - 6f));
                float snapX = (float) Math.round(bx + (bw - drawSize) * 0.5f);
                float snapY = (float) Math.round(by + (bh - drawSize) * 0.5f);
                sprite.setSize(drawSize, drawSize);
                sprite.setCenter(drawSize * 0.5f, drawSize * 0.5f);
                sprite.setColor(Color.WHITE);
                sprite.setAlphaMult((isSelected ? 1.0f : (isHovered ? 0.95f : 0.82f)) * alphaMult);
                sprite.render(snapX, snapY);
                sprite.setSize(prevW, prevH);
                sprite.setCenter(prevCx, prevCy);
                if (prevColor != null) {
                    sprite.setColor(prevColor);
                }
                sprite.setAlphaMult(prevAlpha);
            }
        } catch (Throwable ignored) {
        }

        // 3. Draw deployment-style double-lined golden box when selected, or slate border when unselected
        GL11.glDisable(GL11.GL_TEXTURE_2D);
        GL11.glEnable(GL11.GL_BLEND);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        if (isSelected) {
            GL11.glLineWidth(2.0f);
            GL11.glColor4f(1.0f, 0.85f, 0.18f, 0.96f * alphaMult);
            GL11.glBegin(GL11.GL_LINE_LOOP);
            GL11.glVertex2f(bx, by);
            GL11.glVertex2f(bx + bw, by);
            GL11.glVertex2f(bx + bw, by + bh);
            GL11.glVertex2f(bx, by + bh);
            GL11.glEnd();

            if (bw > 8f && bh > 8f) {
                GL11.glLineWidth(1.0f);
                GL11.glColor4f(1.0f, 0.94f, 0.55f, 0.55f * alphaMult);
                GL11.glBegin(GL11.GL_LINE_LOOP);
                GL11.glVertex2f(bx + 2f, by + 2f);
                GL11.glVertex2f(bx + bw - 2f, by + 2f);
                GL11.glVertex2f(bx + bw - 2f, by + bh - 2f);
                GL11.glVertex2f(bx + 2f, by + bh - 2f);
                GL11.glEnd();
            }
        } else {
            GL11.glLineWidth(isHovered ? 1.5f : 1.0f);
            GL11.glColor4f(0.26f, 0.36f, 0.48f, (isHovered ? 0.88f : 0.48f) * alphaMult);
            GL11.glBegin(GL11.GL_LINE_LOOP);
            GL11.glVertex2f(bx, by);
            GL11.glVertex2f(bx + bw, by);
            GL11.glVertex2f(bx + bw, by + bh);
            GL11.glVertex2f(bx, by + bh);
            GL11.glEnd();
        }
        GL11.glLineWidth(1.0f);
        GL11.glEnable(GL11.GL_TEXTURE_2D);
        GL11.glColor4f(1f, 1f, 1f, 1f);
    }

    public static void renderOtcAuthorityPennantBox(
            OtcAuthority authority,
            float boxX,
            float boxY,
            float boxW,
            float boxH,
            boolean isSelected,
            boolean isHovered,
            float alphaMult) {
        if (authority == null) return;
        float bx = (float) Math.round(boxX);
        float by = (float) Math.round(boxY);
        float bw = (float) Math.round(boxW);
        float bh = (float) Math.round(boxH);

        GL11.glDisable(GL11.GL_TEXTURE_2D);
        GL11.glEnable(GL11.GL_BLEND);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);

        // 1. Dark backing plate + subtle golden deployment wash when selected
        if (isSelected) {
            GL11.glColor4f(0.06f, 0.10f, 0.16f, 0.92f * alphaMult);
        } else if (isHovered) {
            GL11.glColor4f(0.07f, 0.12f, 0.20f, 0.88f * alphaMult);
        } else {
            GL11.glColor4f(0.03f, 0.06f, 0.10f, 0.84f * alphaMult);
        }
        GL11.glBegin(GL11.GL_QUADS);
        GL11.glVertex2f(bx, by);
        GL11.glVertex2f(bx + bw, by);
        GL11.glVertex2f(bx + bw, by + bh);
        GL11.glVertex2f(bx, by + bh);
        GL11.glEnd();

        if (isSelected) {
            GL11.glColor4f(1.0f, 0.84f, 0.16f, 0.11f * alphaMult);
            GL11.glBegin(GL11.GL_QUADS);
            GL11.glVertex2f(bx + 1f, by + 1f);
            GL11.glVertex2f(bx + bw - 1f, by + 1f);
            GL11.glVertex2f(bx + bw - 1f, by + bh - 1f);
            GL11.glVertex2f(bx + 1f, by + bh - 1f);
            GL11.glEnd();
        }
        GL11.glEnable(GL11.GL_TEXTURE_2D);
        GL11.glColor4f(1f, 1f, 1f, 1f);

        // 2. Render Naval Pennant sprite centered in box
        try {
            SpriteAPI sprite = loadFormationSpriteSafe(authority.getSettingsIconKey(), authority.getSpritePath());
            if (sprite != null) {
                float prevW = sprite.getWidth();
                float prevH = sprite.getHeight();
                float prevCx = sprite.getCenterX();
                float prevCy = sprite.getCenterY();
                Color prevColor = sprite.getColor();
                float prevAlpha = sprite.getAlphaMult();
                float drawSize = (float) Math.round(Math.max(16f, Math.min(bw, bh) - 6f));
                float snapX = (float) Math.round(bx + (bw - drawSize) * 0.5f);
                float snapY = (float) Math.round(by + (bh - drawSize) * 0.5f);
                sprite.setSize(drawSize, drawSize);
                sprite.setCenter(drawSize * 0.5f, drawSize * 0.5f);
                sprite.setColor(Color.WHITE);
                sprite.setAlphaMult((isSelected ? 1.0f : (isHovered ? 0.95f : 0.82f)) * alphaMult);
                sprite.render(snapX, snapY);
                sprite.setSize(prevW, prevH);
                sprite.setCenter(prevCx, prevCy);
                if (prevColor != null) {
                    sprite.setColor(prevColor);
                }
                sprite.setAlphaMult(prevAlpha);
            }
        } catch (Throwable ignored) {
        }

        // 3. Draw deployment-style double-lined golden box when selected, or slate border when unselected
        GL11.glDisable(GL11.GL_TEXTURE_2D);
        GL11.glEnable(GL11.GL_BLEND);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        if (isSelected) {
            GL11.glLineWidth(2.0f);
            GL11.glColor4f(1.0f, 0.85f, 0.18f, 0.96f * alphaMult);
            GL11.glBegin(GL11.GL_LINE_LOOP);
            GL11.glVertex2f(bx, by);
            GL11.glVertex2f(bx + bw, by);
            GL11.glVertex2f(bx + bw, by + bh);
            GL11.glVertex2f(bx, by + bh);
            GL11.glEnd();

            if (bw > 8f && bh > 8f) {
                GL11.glLineWidth(1.0f);
                GL11.glColor4f(1.0f, 0.94f, 0.55f, 0.55f * alphaMult);
                GL11.glBegin(GL11.GL_LINE_LOOP);
                GL11.glVertex2f(bx + 2f, by + 2f);
                GL11.glVertex2f(bx + bw - 2f, by + 2f);
                GL11.glVertex2f(bx + bw - 2f, by + bh - 2f);
                GL11.glVertex2f(bx + 2f, by + bh - 2f);
                GL11.glEnd();
            }
        } else {
            GL11.glLineWidth(isHovered ? 1.5f : 1.0f);
            GL11.glColor4f(0.26f, 0.36f, 0.48f, (isHovered ? 0.88f : 0.48f) * alphaMult);
            GL11.glBegin(GL11.GL_LINE_LOOP);
            GL11.glVertex2f(bx, by);
            GL11.glVertex2f(bx + bw, by);
            GL11.glVertex2f(bx + bw, by + bh);
            GL11.glVertex2f(bx, by + bh);
            GL11.glEnd();
        }
        GL11.glLineWidth(1.0f);
        GL11.glEnable(GL11.GL_TEXTURE_2D);
        GL11.glColor4f(1f, 1f, 1f, 1f);
    }

    private void addAuthorityDropdownRow(
            TooltipMakerAPI body,
            float rowWidth,
            final OtcAuthority current,
            Color baseColor,
            Color darkColor,
            Color activeValueColor,
            Color gray) {

        final OtcAuthority[] allAuths = OtcAuthority.values();
        final float cardW = 168f;
        final float cardH = 168f;
        final float cardGap = 24f;
        final float totalCardsW = allAuths.length * cardW + (allAuths.length - 1) * cardGap;
        final float startX = Math.max(CONTROL_COL_X, Math.round((rowWidth - totalCardsW) * 0.5f));
        final float textW = rowWidth - 24f;
        final int maxChars = Math.max(80, Math.round(textW / 7.2f));
        List<String> descLines = DivisionEditorDialog.wrapTextToLines(current.summary, maxChars);
        List<String> posLines = DivisionEditorDialog.wrapTextToLines(current.positiveText, maxChars);
        List<String> negLines = DivisionEditorDialog.wrapTextToLines(current.negativeText, maxChars);
        final float lineStep = 17f;
        final float bannerPanelH = 204f
                + (descLines.size() + posLines.size() + negLines.size()) * lineStep
                + 12f;
        final CustomPanelAPI[] bannerRef = new CustomPanelAPI[1];

        BaseCustomUIPanelPlugin bannerPlugin = new BaseCustomUIPanelPlugin() {
            @Override
            public void renderBelow(float alphaMult) {
                if (!DivisionUiWidgets.isPanelVisibleOnScreen(bannerRef[0])) return;
                PositionAPI p = bannerRef[0].getPosition();
                float px = p.getX();
                float py = p.getY();
                float ph = p.getHeight();
                float cardBottomY = py + ph - 6f - cardH;
                for (int i = 0; i < allAuths.length; i++) {
                    OtcAuthority auth = allAuths[i];
                    float cx = px + startX + i * (cardW + cardGap);
                    renderOtcAuthorityPennantBox(auth, cx, cardBottomY, cardW, cardH, auth == current, false, alphaMult);
                }
            }
        };
        CustomPanelAPI bannerPanel = Global.getSettings().createCustom(rowWidth, bannerPanelH, bannerPlugin);
        bannerRef[0] = bannerPanel;
        for (int i = 0; i < allAuths.length; i++) {
            float relX = startX + i * (cardW + cardGap);
            float relY = bannerPanelH - 6f - cardH;
            otcPennantBoxes.add(new DivisionUiWidgets.OtcPennantBox(
                    allAuths[i], bannerPanel, body, relX, relY, cardW, cardH));
        }
        LabelAPI headerLbl = Global.getSettings().createLabel(current.dropdownLabel, Fonts.ORBITRON_20AA);
        headerLbl.setColor(new Color(255, 222, 90, 255));
        headerLbl.setAlignment(Alignment.MID);
        bannerPanel.addComponent((UIComponentAPI) headerLbl).setSize(textW, 22f).inTL(12f, 180f);
        DivisionUiWidgets.addTooltip(
                body,
                (UIComponentAPI) headerLbl,
                "OTC Command Style: " + current.dropdownLabel,
                current.summary + " Click any of the four naval pennants above to switch command authority.",
                current.positiveText,
                current.negativeText);

        float textY = 204f;
        Color descColor = new Color(195, 220, 240, 245);
        for (String line : descLines) {
            LabelAPI summaryLbl = Global.getSettings().createLabel(line, Fonts.GROUP_NUM_FONT);
            summaryLbl.setColor(descColor);
            summaryLbl.setAlignment(Alignment.MID);
            bannerPanel.addComponent((UIComponentAPI) summaryLbl).setSize(textW, 16f).inTL(12f, textY);
            textY += lineStep;
        }
        textY += 2f;
        for (String line : posLines) {
            LabelAPI posLbl = Global.getSettings().createLabel(line, Fonts.GROUP_NUM_FONT);
            posLbl.setColor(Misc.getPositiveHighlightColor());
            posLbl.setAlignment(Alignment.MID);
            bannerPanel.addComponent((UIComponentAPI) posLbl).setSize(textW, 16f).inTL(12f, textY);
            textY += lineStep;
        }
        textY += 2f;
        for (String line : negLines) {
            LabelAPI negLbl = Global.getSettings().createLabel(line, Fonts.GROUP_NUM_FONT);
            negLbl.setColor(Misc.getNegativeHighlightColor());
            negLbl.setAlignment(Alignment.MID);
            bannerPanel.addComponent((UIComponentAPI) negLbl).setSize(textW, 16f).inTL(12f, textY);
            textY += lineStep;
        }

        body.addCustom(bannerPanel, 4f);
    }

    private CustomPanelAPI createFleetFormationIconRow(
            float rowWidth,
            float rowHeight,
            final FleetWideFormation formation) {
        final CustomPanelAPI[] ref = new CustomPanelAPI[1];
        BaseCustomUIPanelPlugin plugin = new BaseCustomUIPanelPlugin() {
            @Override
            public void renderBelow(float alphaMult) {
                if (!DivisionUiWidgets.isPanelVisibleOnScreen(ref[0])) return;
                PositionAPI p = ref[0].getPosition();
                DivisionDeploymentDialogOrganizer.renderFleetFormationIcon(
                        formation, p.getX() + CONTROL_COL_X - 18f, p.getY() + p.getHeight() * 0.5f, 28f, alphaMult, true);
            }
        };
        CustomPanelAPI panel = Global.getSettings().createCustom(rowWidth, rowHeight, plugin);
        ref[0] = panel;
        return panel;
    }

    private void addFleetWideFormationDropdownRow(
            TooltipMakerAPI body,
            float rowWidth,
            FleetWideFormation current,
            boolean deployInFormation,
            Color baseColor,
            Color darkColor,
            Color activeValueColor,
            Color gray) {

        String ddKey = "FLEET_WIDE_FORMATION_DD";
        boolean expanded = ddKey.equals(expandedDropdownKey);

        CustomPanelAPI rowPanel = createFleetFormationIconRow(rowWidth, 30f, current);
        TooltipMakerAPI rowUi = rowPanel.createUIElement(rowWidth, 30f, false);
        LabelAPI fwLbl = rowUi.addPara("Fleet Formation:", 0f, baseColor);
        float fwLblBot = DivisionUiWidgets.wrapLabelInPlace(fwLbl, CONTROL_COL_X - 38f, 6f, 6f);
        DivisionUiWidgets.attachRowLabelTooltip(rowUi, (UIComponentAPI) fwLbl, "Fleet Formation:");

        String toggleAct = "TOGGLE_DD:" + ddKey;
        String btnText = (expanded ? "[^] " : "[v] ") + current.displayName;
        ButtonAPI bToggle = registerButton(
                rowUi.addButton(
                        btnText,
                        toggleAct,
                        activeValueColor,
                        darkColor,
                        Alignment.LMID,
                        CutStyle.TL_BR,
                        236f,
                        24f,
                        0f),
                toggleAct);
        if (expanded) {
            bToggle.highlight();
        }
        bToggle.getPosition().inTL(CONTROL_COL_X, 3f);
        DivisionUiWidgets.addTooltip(
                rowUi,
                bToggle,
                "Fleet Formation: " + current.displayName,
                current.summary);

        String depAct = "SET_ORCHESTRATED_ADVANCE:" + (deployInFormation ? "OFF" : "ON");
        ButtonAPI bDep = registerButton(
                rowUi.addButton(
                        "Orchestrated Advance: " + (deployInFormation ? "On" : "Off"),
                        depAct,
                        deployInFormation ? activeValueColor : baseColor,
                        darkColor,
                        Alignment.MID,
                        CutStyle.ALL,
                        182f,
                        22f,
                        0f),
                depAct);
        if (deployInFormation) {
            bDep.highlight();
        }
        bDep.getPosition().inTL(CONTROL_COL_X + 244f, 4f);

        LabelAPI fwSumLbl = rowUi.addPara(current.summary, 0f, gray);
        float fwSumX = CONTROL_COL_X + 438f;
        float fwSumBot = DivisionUiWidgets.wrapLabelInPlace(fwSumLbl, rowWidth - fwSumX - 8f, fwSumX, 6f);

        DivisionUiWidgets.resizeRowToFit(rowPanel, rowUi, rowWidth, Math.max(30f, Math.max(fwLblBot, fwSumBot) + 4f));
        rowPanel.addUIElement(rowUi).inTL(0f, 0f);
        body.addCustom(rowPanel, 3f);

        if (expanded) {
            for (FleetWideFormation option : FleetWideFormation.values()) {
                boolean isCurrent = (option == current);
                CustomPanelAPI optPanel = createFleetFormationIconRow(rowWidth, 28f, option);
                TooltipMakerAPI optUi = optPanel.createUIElement(rowWidth, 28f, false);
                String selAct = "SET_FLEET_FORMATION:" + option.name();
                ButtonAPI bOpt = registerButton(
                        optUi.addButton(
                                (isCurrent ? "* " : "   ") + option.displayName,
                                selAct,
                                isCurrent ? activeValueColor : baseColor,
                                darkColor,
                                Alignment.LMID,
                                CutStyle.ALL,
                                224f,
                                22f,
                                0f),
                        selAct);
                if (isCurrent) {
                    bOpt.highlight();
                }
                bOpt.getPosition().inTL(CONTROL_COL_X + 12f, 3f);

                LabelAPI optSum = optUi.addPara(option.summary, 0f, isCurrent ? activeValueColor : gray);
                float optSumBot = DivisionUiWidgets.wrapLabelInPlace(
                        optSum, rowWidth - (CONTROL_COL_X + 252f) - 8f, CONTROL_COL_X + 252f, 5f);

                DivisionUiWidgets.resizeRowToFit(optPanel, optUi, rowWidth, Math.max(28f, optSumBot + 4f));
                optPanel.addUIElement(optUi).inTL(0f, 0f);
                body.addCustom(optPanel, 2f);
            }
        }
    }

    private void addMultiDivisionSetpieceDropdownRow(
            TooltipMakerAPI body,
            float rowWidth,
            MultiDivisionSetpiece current,
            Color baseColor,
            Color darkColor,
            Color activeValueColor,
            Color gray) {

        String ddKey = "MULTI_DIV_SETPIECE_DD";
        boolean expanded = ddKey.equals(expandedDropdownKey);

        CustomPanelAPI rowPanel = Global.getSettings().createCustom(rowWidth, 30f, subPanelPlugin);
        TooltipMakerAPI rowUi = rowPanel.createUIElement(rowWidth, 30f, false);
        LabelAPI mspLbl = rowUi.addPara("Multi-Div Setpiece:", 0f, baseColor);
        float mspLblBot = DivisionUiWidgets.wrapLabelInPlace(mspLbl, CONTROL_COL_X - 14f, 6f, 6f);
        DivisionUiWidgets.attachRowLabelTooltip(rowUi, (UIComponentAPI) mspLbl, "Multi-Div Setpiece:");

        String toggleAct = "TOGGLE_DD:" + ddKey;
        String btnText = (expanded ? "[^] " : "[v] ") + current.displayName;
        ButtonAPI bToggle = registerButton(
                rowUi.addButton(
                        btnText,
                        toggleAct,
                        activeValueColor,
                        darkColor,
                        Alignment.LMID,
                        CutStyle.TL_BR,
                        236f,
                        24f,
                        0f),
                toggleAct);
        if (expanded) {
            bToggle.highlight();
        }
        bToggle.getPosition().inTL(CONTROL_COL_X, 3f);
        DivisionUiWidgets.addTooltip(
                rowUi,
                bToggle,
                "Multi-Div Setpiece: " + current.displayName,
                current.summary);

        LabelAPI curSumLbl = rowUi.addPara(current.summary, 0f, expanded ? activeValueColor : gray);
        float curSumBot = DivisionUiWidgets.wrapLabelInPlace(
                curSumLbl, rowWidth - (CONTROL_COL_X + 252f) - 8f, CONTROL_COL_X + 252f, 6f);

        DivisionUiWidgets.resizeRowToFit(rowPanel, rowUi, rowWidth, Math.max(30f, Math.max(mspLblBot, curSumBot) + 4f));
        rowPanel.addUIElement(rowUi).inTL(0f, 0f);
        body.addCustom(rowPanel, 3f);

        if (expanded) {
            for (MultiDivisionSetpiece option : MultiDivisionSetpiece.values()) {
                boolean isCurrent = (option == current);
                CustomPanelAPI optPanel = Global.getSettings().createCustom(rowWidth, 28f, subPanelPlugin);
                TooltipMakerAPI optUi = optPanel.createUIElement(rowWidth, 28f, false);
                String selAct = "SET_MULTI_SETPIECE:" + option.name();
                ButtonAPI bOpt = registerButton(
                        optUi.addButton(
                                (isCurrent ? "* " : "   ") + option.displayName,
                                selAct,
                                isCurrent ? activeValueColor : baseColor,
                                darkColor,
                                Alignment.LMID,
                                CutStyle.ALL,
                                224f,
                                22f,
                                0f),
                        selAct);
                if (isCurrent) {
                    bOpt.highlight();
                }
                bOpt.getPosition().inTL(CONTROL_COL_X + 12f, 3f);

                LabelAPI optSumLbl = optUi.addPara(option.summary, 0f, isCurrent ? activeValueColor : gray);
                float optSumBot = DivisionUiWidgets.wrapLabelInPlace(
                        optSumLbl, rowWidth - (CONTROL_COL_X + 252f) - 8f, CONTROL_COL_X + 252f, 5f);

                DivisionUiWidgets.resizeRowToFit(optPanel, optUi, rowWidth, Math.max(28f, optSumBot + 4f));
                optPanel.addUIElement(optUi).inTL(0f, 0f);
                body.addCustom(optPanel, 2f);
            }
        }
    }

    private void addOperationalDoctrineSection(
            TooltipMakerAPI body,
            float rowWidth,
            FleetDoctrineConfig doctrine,
            Color baseColor,
            Color darkColor,
            Color highlight,
            Color activeValueColor,
            Color gray) {

        body.addSectionHeading(
                "Conduct of Battle",
                highlight,
                darkColor,
                Alignment.LMID,
                8f);

        final OperationalTemplate matchedTpl = doctrine.resolveMatchingOperationalTemplate();
        final OperationalTemplate[] allTpls = OperationalTemplate.values();
        final float cardSize = 124f;
        final float colGap = (rowWidth >= 1276f)
                ? 36f
                : Math.max(10f, Math.min(36f, (float) Math.floor(
                        (rowWidth - 24f - allTpls.length * 196f) / Math.max(1, allTpls.length - 1))));
        final float colW = (rowWidth >= 1276f)
                ? 224f
                : Math.max(194f, Math.min(224f, (float) Math.floor(
                        (rowWidth - 24f - (allTpls.length - 1) * colGap) / allTpls.length)));
        final float totalColsW = allTpls.length * colW + (allTpls.length - 1) * colGap;
        final float colStartX = Math.max(12f, Math.round((rowWidth - totalColsW) * 0.5f));
        final float topPad = 8f;
        final float tplPanelH = 262f;
        final CustomPanelAPI[] tplBannerRef = new CustomPanelAPI[1];

        BaseCustomUIPanelPlugin tplBannerPlugin = new BaseCustomUIPanelPlugin() {
            @Override
            public void buttonPressed(Object buttonId) {
                FleetDoctrineDialog.this.buttonPressed(buttonId);
            }

            @Override
            public void renderBelow(float alphaMult) {
                if (!DivisionUiWidgets.isPanelVisibleOnScreen(tplBannerRef[0])) return;
                PositionAPI p = tplBannerRef[0].getPosition();
                float px = p.getX();
                float py = p.getY();
                float ph = p.getHeight();
                float cardBottomY = py + ph - topPad - cardSize;
                for (int i = 0; i < allTpls.length; i++) {
                    OperationalTemplate tpl = allTpls[i];
                    float colMidX = colStartX + i * (colW + colGap) + colW * 0.5f;
                    float cardX = px + Math.round(colMidX - cardSize * 0.5f);
                    renderOperationalTemplateBox(tpl, cardX, cardBottomY, cardSize, cardSize, tpl == matchedTpl, false, alphaMult);
                }
            }
        };

        CustomPanelAPI tplPanel = Global.getSettings().createCustom(rowWidth, tplPanelH, tplBannerPlugin);
        tplBannerRef[0] = tplPanel;
        TooltipMakerAPI tplUi = tplPanel.createUIElement(rowWidth, tplPanelH, false);

        float btnW = 192f;
        for (int i = 0; i < allTpls.length; i++) {
            OperationalTemplate tpl = allTpls[i];
            boolean isActive = (tpl == matchedTpl);
            float colMidX = colStartX + i * (colW + colGap) + colW * 0.5f;
            float relCardX = Math.round(colMidX - cardSize * 0.5f);
            float relCardY = tplPanelH - topPad - cardSize;
            opTemplateBoxes.add(new DivisionUiWidgets.OperationalTemplateBox(
                    tpl, tplPanel, body, relCardX, relCardY, cardSize, cardSize));

            String act = "SET_OP_TEMPLATE:" + tpl.name();
            ButtonAPI bTpl = registerButton(
                    tplUi.addButton(
                            tpl.shortName,
                            act,
                            isActive ? activeValueColor : baseColor,
                            darkColor,
                            Alignment.MID,
                            CutStyle.TL_BR,
                            btnW,
                            24f,
                            0f),
                    act);
            if (isActive) {
                bTpl.highlight();
            }
            bTpl.getPosition().inTL(Math.round(colMidX - btnW * 0.5f), topPad + cardSize + 6f);
            DivisionUiWidgets.addTooltip(
                    tplUi,
                    bTpl,
                    "Conduct of Battle: " + tpl.displayName,
                    tpl.summary + " Populates the four operational options below, which can be adjusted individually.");
        }

        OtcAuthority curAuthForCoupling = doctrine.getOtcAuthority();
        String couplingTitle = PermanentDivisionManager.resolveOtcConductCouplingTitle(
                curAuthForCoupling,
                doctrine.getOperationalAnchor(),
                doctrine.getDecisiveArm(),
                doctrine.getEngagementDiscipline());
        String couplingSummary = PermanentDivisionManager.resolveOtcConductCouplingSummary(
                curAuthForCoupling,
                doctrine.getOperationalAnchor(),
                doctrine.getDecisiveArm(),
                doctrine.getEngagementDiscipline());
        String conductLabel = (matchedTpl != null) ? matchedTpl.displayName : "Custom Conduct";
        String bracketTag = "[" + curAuthForCoupling.dropdownLabel + " + " + conductLabel + "]";
        String tplHeaderText = bracketTag + " - " + couplingTitle;
        Color goldBracketColor = new Color(255, 218, 90);
        LabelAPI tplHdrLbl = Global.getSettings().createLabel("", Fonts.GROUP_NUM_FONT);
        tplHdrLbl.setColor(activeValueColor);
        tplHdrLbl.setAlignment(Alignment.MID);
        tplPanel.addComponent((UIComponentAPI) tplHdrLbl).setSize(rowWidth - 24f, 18f).inTL(12f, topPad + cardSize + 34f);
        String fittedHdr = CampaignFleetTooltipOrganizer.fitSingleLineToWidth(tplHeaderText, tplHdrLbl, rowWidth - 32f);
        tplHdrLbl.setText(fittedHdr);
        if (fittedHdr.startsWith(bracketTag)) {
            tplHdrLbl.setHighlight(bracketTag);
            tplHdrLbl.setHighlightColor(goldBracketColor);
        }

        DivisionUiWidgets.addWrappedCenteredLines(
                tplPanel,
                couplingSummary,
                Fonts.GROUP_NUM_FONT,
                new Color(205, 224, 238, 245),
                12f,
                topPad + cardSize + 53f,
                rowWidth - 24f,
                16f,
                4,
                false);
        DivisionUiWidgets.addTooltip(
                tplUi,
                (UIComponentAPI) tplHdrLbl,
                couplingTitle,
                bracketTag + " " + couplingSummary,
                bracketTag,
                goldBracketColor,
                null,
                null,
                DivisionCodexSetup.ENTRY_OTC);

        tplUi.setHeightSoFar(tplPanelH);
        tplPanel.addUIElement(tplUi).inTL(0f, 0f);
        body.addCustom(tplPanel, 4f);

        // 1. Battle Group Anchor
        OperationalAnchor curAnchor = doctrine.getOperationalAnchor();
        OperationalAnchor[] anchors = OperationalAnchor.values();
        String[] anchorNames = new String[anchors.length];
        String[] anchorSums = new String[anchors.length];
        String[] anchorActs = new String[anchors.length];
        int anchorIdx = 0;
        for (int i = 0; i < anchors.length; i++) {
            anchorNames[i] = anchors[i].displayName;
            anchorSums[i] = anchors[i].summary;
            anchorActs[i] = "SET_OP_ANCHOR:" + anchors[i].name();
            if (anchors[i] == curAnchor) anchorIdx = i;
        }
        addGenericOperationalDropdownRow(
                body, rowWidth, "OP_ANCHOR_DD", "Battle Group Anchor:",
                anchorNames, anchorSums, anchorActs, anchorIdx,
                baseColor, darkColor, activeValueColor, gray);

        // 2. Objective Capture Policy
        ObjectiveCapturePolicy curPol = doctrine.getObjectiveCapturePolicy();
        ObjectiveCapturePolicy[] pols = ObjectiveCapturePolicy.values();
        String[] polNames = new String[pols.length];
        String[] polSums = new String[pols.length];
        String[] polActs = new String[pols.length];
        int polIdx = 0;
        for (int i = 0; i < pols.length; i++) {
            polNames[i] = pols[i].displayName;
            polSums[i] = pols[i].summary;
            polActs[i] = "SET_OBJ_POLICY:" + pols[i].name();
            if (pols[i] == curPol) polIdx = i;
        }
        addGenericOperationalDropdownRow(
                body, rowWidth, "OP_OBJ_POLICY_DD", "Objective Capture:",
                polNames, polSums, polActs, polIdx,
                baseColor, darkColor, activeValueColor, gray);

        // 3. Primary Striking Arm
        DecisiveArm curArm = doctrine.getDecisiveArm();
        DecisiveArm[] arms = DecisiveArm.values();
        String[] armNames = new String[arms.length];
        String[] armSums = new String[arms.length];
        String[] armActs = new String[arms.length];
        int armIdx = 0;
        for (int i = 0; i < arms.length; i++) {
            armNames[i] = arms[i].displayName;
            armSums[i] = arms[i].summary;
            armActs[i] = "SET_DECISIVE_ARM:" + arms[i].name();
            if (arms[i] == curArm) armIdx = i;
        }
        addGenericOperationalDropdownRow(
                body, rowWidth, "OP_DECISIVE_ARM_DD", "Primary Striking Arm:",
                armNames, armSums, armActs, armIdx,
                baseColor, darkColor, activeValueColor, gray);

        // 4. Engagement Discipline
        EngagementDiscipline curDisc = doctrine.getEngagementDiscipline();
        EngagementDiscipline[] discs = EngagementDiscipline.values();
        String[] discNames = new String[discs.length];
        String[] discSums = new String[discs.length];
        String[] discActs = new String[discs.length];
        int discIdx = 0;
        for (int i = 0; i < discs.length; i++) {
            discNames[i] = discs[i].displayName;
            discSums[i] = discs[i].summary;
            discActs[i] = "SET_ENG_DISCIPLINE:" + discs[i].name();
            if (discs[i] == curDisc) discIdx = i;
        }
        addGenericOperationalDropdownRow(
                body, rowWidth, "OP_ENG_DISCIPLINE_DD", "Engagement Discipline:",
                discNames, discSums, discActs, discIdx,
                baseColor, darkColor, activeValueColor, gray);

        // 5. Naval Speed Governor (Off by default in Vanilla; On by default in Better Combat)
        boolean bcEnv = CombatPhysicsProfile.isSpeedGoverningEnvironment();
        boolean govOn = doctrine.isSpeedGovernorEnabled();
        String[] govNames = bcEnv
                ? new String[]{"On (Default)", "Off"}
                : new String[]{"Off (Default)", "On"};
        String[] govSums = bcEnv
                ? new String[]{
                        "Caps ship speed by engine order so divisions keep formation in Better Combat.",
                        "No division speed limits; ships fly at full Better Combat speed."}
                : new String[]{
                        "Off in vanilla, where ships already stop cleanly on their own.",
                        "Meant for Better Combat inertia; in vanilla this only slows your ships down."};
        String[] govActs = bcEnv
                ? new String[]{"SET_SPEED_GOVERNOR:DEFAULT", "SET_SPEED_GOVERNOR:OFF"}
                : new String[]{"SET_SPEED_GOVERNOR:DEFAULT", "SET_SPEED_GOVERNOR:ON"};
        int govIdx = bcEnv ? (govOn ? 0 : 1) : (govOn ? 1 : 0);
        addGenericOperationalDropdownRow(
                body, rowWidth, "OP_SPEED_GOVERNOR_DD", "Speed Governor:",
                govNames, govSums, govActs, govIdx,
                baseColor, darkColor, (!bcEnv && govOn) ? highlight : activeValueColor, gray);
    }

    private void addGenericOperationalDropdownRow(
            TooltipMakerAPI body,
            float rowWidth,
            String ddKey,
            String rowTitle,
            String[] optionNames,
            String[] optionSummaries,
            String[] optionActions,
            int selectedIdx,
            Color baseColor,
            Color darkColor,
            Color activeValueColor,
            Color gray) {
        boolean expanded = ddKey.equals(expandedDropdownKey);
        String curName = optionNames[selectedIdx];
        String curSum = optionSummaries[selectedIdx];

        CustomPanelAPI rowPanel = Global.getSettings().createCustom(rowWidth, 30f, subPanelPlugin);
        TooltipMakerAPI rowUi = rowPanel.createUIElement(rowWidth, 30f, false);
        LabelAPI rowLbl = rowUi.addPara(rowTitle, 0f, baseColor);
        float lblBot = DivisionUiWidgets.wrapLabelInPlace(rowLbl, CONTROL_COL_X - 14f, 6f, 6f);
        DivisionUiWidgets.attachRowLabelTooltip(rowUi, (UIComponentAPI) rowLbl, rowTitle);

        String toggleAct = "TOGGLE_DD:" + ddKey;
        String btnText = (expanded ? "[^] " : "[v] ") + curName;
        ButtonAPI bToggle = registerButton(
                rowUi.addButton(
                        btnText,
                        toggleAct,
                        activeValueColor,
                        darkColor,
                        Alignment.LMID,
                        CutStyle.TL_BR,
                        236f,
                        24f,
                        0f),
                toggleAct);
        if (expanded) {
            bToggle.highlight();
        }
        bToggle.getPosition().inTL(CONTROL_COL_X, 3f);
        DivisionUiWidgets.addTooltip(rowUi, bToggle, rowTitle + " " + curName, curSum);

        LabelAPI curSumLbl = rowUi.addPara(curSum, 0f, expanded ? activeValueColor : gray);
        float curSumBot = DivisionUiWidgets.wrapLabelInPlace(
                curSumLbl, rowWidth - (CONTROL_COL_X + 252f) - 8f, CONTROL_COL_X + 252f, 6f);
        DivisionUiWidgets.attachRowLabelTooltip(rowUi, (UIComponentAPI) curSumLbl, rowTitle);

        DivisionUiWidgets.resizeRowToFit(rowPanel, rowUi, rowWidth, Math.max(30f, Math.max(lblBot, curSumBot) + 4f));
        rowPanel.addUIElement(rowUi).inTL(0f, 0f);
        body.addCustom(rowPanel, 3f);

        if (expanded) {
            for (int i = 0; i < optionNames.length; i++) {
                boolean isCurrent = (i == selectedIdx);
                CustomPanelAPI optPanel = Global.getSettings().createCustom(rowWidth, 28f, subPanelPlugin);
                TooltipMakerAPI optUi = optPanel.createUIElement(rowWidth, 28f, false);
                String selAct = optionActions[i];
                ButtonAPI bOpt = registerButton(
                        optUi.addButton(
                                (isCurrent ? "* " : "   ") + optionNames[i],
                                selAct,
                                isCurrent ? activeValueColor : baseColor,
                                darkColor,
                                Alignment.LMID,
                                CutStyle.ALL,
                                224f,
                                22f,
                                0f),
                        selAct);
                if (isCurrent) {
                    bOpt.highlight();
                }
                bOpt.getPosition().inTL(CONTROL_COL_X + 12f, 3f);

                LabelAPI optSumLbl = optUi.addPara(optionSummaries[i], 0f, isCurrent ? activeValueColor : gray);
                float optSumBot = DivisionUiWidgets.wrapLabelInPlace(
                        optSumLbl, rowWidth - (CONTROL_COL_X + 252f) - 8f, CONTROL_COL_X + 252f, 5f);

                DivisionUiWidgets.resizeRowToFit(optPanel, optUi, rowWidth, Math.max(28f, optSumBot + 4f));
                optPanel.addUIElement(optUi).inTL(0f, 0f);
                body.addCustom(optPanel, 2f);
            }
        }
    }


    private void addPlayToggleRow(
            TooltipMakerAPI body,
            float rowWidth,
            OtcPlay play,
            boolean enabled,
            Color baseColor,
            Color darkColor,
            Color activeValueColor,
            Color gray) {

        CustomPanelAPI rowPanel = Global.getSettings().createCustom(rowWidth, 30f, subPanelPlugin);
        TooltipMakerAPI rowUi = rowPanel.createUIElement(rowWidth, 30f, false);

        String label = play.displayName;
        LabelAPI playLbl = rowUi.addPara(label, 0f, enabled ? activeValueColor : gray, label);
        float lblBot = DivisionUiWidgets.wrapLabelInPlace(playLbl, CONTROL_COL_X - 14f, 6f, 6f);
        DivisionUiWidgets.addTooltip(
                rowUi,
                (UIComponentAPI) playLbl,
                "Tactical Play: " + play.displayName,
                play.summary);

        String onAct = "SET_OTC_PLAY:" + play.name() + ":ON";
        ButtonAPI bOn = registerButton(
                rowUi.addButton(
                        "On",
                        onAct,
                        enabled ? activeValueColor : baseColor,
                        darkColor,
                        Alignment.MID,
                        CutStyle.ALL,
                        56f,
                        22f,
                        0f),
                onAct);
        if (enabled) bOn.highlight();
        bOn.getPosition().inTL(CONTROL_COL_X, 4f);

        String offAct = "SET_OTC_PLAY:" + play.name() + ":OFF";
        ButtonAPI bOff = registerButton(
                rowUi.addButton(
                        "Off",
                        offAct,
                        !enabled ? Misc.getNegativeHighlightColor() : baseColor,
                        darkColor,
                        Alignment.MID,
                        CutStyle.ALL,
                        56f,
                        22f,
                        0f),
                offAct);
        if (!enabled) bOff.highlight();
        bOff.getPosition().inTL(CONTROL_COL_X + 64f, 4f);

        LabelAPI playSumLbl = rowUi.addPara(play.summary, 0f, gray);
        playSumLbl.autoSizeToWidth(Math.max(120f, rowWidth - (CONTROL_COL_X + 136f) - 8f)).inTL(CONTROL_COL_X + 136f, 6f);
        float sumBot = 6f + Math.max(16f, playSumLbl.getPosition().getHeight());

        DivisionUiWidgets.resizeRowToFit(rowPanel, rowUi, rowWidth, Math.max(30f, Math.max(lblBot, sumBot) + 4f));
        rowPanel.addUIElement(rowUi).inTL(0f, 0f);

        body.addCustom(rowPanel, 3f);
    }







    private void addFormationSelectorRow(
            TooltipMakerAPI body,
            float rowWidth,
            String labelText,
            final DivisionFormation currentFormation,
            String actionPrefix,
            final Color baseColor,
            Color darkColor,
            final Color activeValueColor,
            Color gray) {

        final DivisionFormation[] formations = DivisionFormation.values();
        final float btnW = 114f;
        final float btnGap = 5f;
        final int cols = 6;
        final float rowH = 52f;
        final ButtonAPI[] formButtons = new ButtonAPI[formations.length];

        final CustomPanelAPI[] rowPanelRef = new CustomPanelAPI[1];
        CustomPanelAPI rowPanel = Global.getSettings().createCustom(rowWidth, rowH, new BaseCustomUIPanelPlugin() {
            @Override
            public void buttonPressed(Object buttonId) {
                FleetDoctrineDialog.this.buttonPressed(buttonId);
            }

            @Override
            public void render(float alphaMult) {
                if (!DivisionUiWidgets.isPanelVisibleOnScreen(rowPanelRef[0])) return;
                for (int i = 0; i < formations.length; i++) {
                    DivisionFormation f = formations[i];
                    ButtonAPI btn = formButtons[i];
                    if (btn == null || btn.getPosition() == null) continue;
                    PositionAPI bp = btn.getPosition();
                    boolean selected = (f == currentFormation);
                    renderFormationIcon(
                            f,
                            bp.getX() + 13f,
                            bp.getY() + bp.getHeight() * 0.5f,
                            16f,
                            selected ? activeValueColor : baseColor,
                            alphaMult);
                }
            }
        });
        rowPanelRef[0] = rowPanel;

        TooltipMakerAPI rowUi = rowPanel.createUIElement(rowWidth, rowH, false);
        LabelAPI fmLbl = rowUi.addPara(labelText, 0f, activeValueColor, labelText);
        float fmLblBot = DivisionUiWidgets.wrapLabelInPlace(fmLbl, CONTROL_COL_X - 14f, 6f, 5f);
        DivisionUiWidgets.attachRowLabelTooltip(rowUi, (UIComponentAPI) fmLbl, labelText);
        float summaryX = CONTROL_COL_X + cols * (btnW + btnGap) + 8f;
        LabelAPI fmSumLbl = rowUi.addPara(currentFormation.summary, 0f, gray);
        float fmSumBot = DivisionUiWidgets.wrapLabelInPlace(fmSumLbl, rowWidth - summaryX - 8f, summaryX, 4f);

        for (int i = 0; i < formations.length; i++) {
            DivisionFormation f = formations[i];
            boolean selected = (f == currentFormation);
            int r = i / cols;
            int c = i % cols;
            float bx = CONTROL_COL_X + c * (btnW + btnGap);
            float by = 2f + r * 24f;
            String act = actionPrefix + f.name();
            ButtonAPI bForm = registerButton(
                    rowUi.addButton(
                            "    " + f.shortName,
                            act,
                            selected ? activeValueColor : baseColor,
                            darkColor,
                            Alignment.MID,
                            CutStyle.ALL,
                            btnW,
                            22f,
                            0f),
                    act);
            if (selected) {
                bForm.highlight();
            }
            bForm.getPosition().inTL(bx, by);
            formButtons[i] = bForm;
        }

        DivisionUiWidgets.resizeRowToFit(rowPanel, rowUi, rowWidth, Math.max(rowH, Math.max(fmLblBot, fmSumBot) + 4f));
        rowPanel.addUIElement(rowUi).inTL(0f, 0f);
        body.addCustom(rowPanel, 2f);
    }

    public static void renderFormationIcon(
            DivisionFormation formation,
            float centerX,
            float centerY,
            float size,
            Color tint,
            float alphaMult) {
        renderFormationIcon(formation, centerX, centerY, size, tint, alphaMult, false, true);
    }

    public static void renderFormationIcon(
            DivisionFormation formation,
            float centerX,
            float centerY,
            float size,
            Color tint,
            float alphaMult,
            boolean isFlagshipDivision) {
        renderFormationIcon(formation, centerX, centerY, size, tint, alphaMult, isFlagshipDivision, true);
    }

    public static void renderFormationIcon(
            DivisionFormation formation,
            float centerX,
            float centerY,
            float size,
            Color tint,
            float alphaMult,
            boolean isFlagshipDivision,
            boolean drawSquareBorder) {
        if (formation == null) return;
        try {
            if (drawSquareBorder) {
                renderFormationSquareBorder(centerX, centerY, size, isFlagshipDivision, alphaMult);
            }
            String iconKey = formation.getSettingsIconKey(isFlagshipDivision);
            String path = formation.getSpritePath(isFlagshipDivision);
            SpriteAPI sprite = loadFormationSpriteSafe(iconKey, path);
            if ((sprite == null || sprite.getTextureId() <= 0) && isFlagshipDivision) {
                sprite = loadFormationSpriteSafe(formation.settingsIconKey, formation.spritePath);
            }
            if (sprite != null) {
                float prevW = sprite.getWidth();
                float prevH = sprite.getHeight();
                float prevCx = sprite.getCenterX();
                float prevCy = sprite.getCenterY();
                Color prevColor = sprite.getColor();
                float prevAlpha = sprite.getAlphaMult();
                float innerSize = (float) Math.round(drawSquareBorder ? Math.max(8f, size - 2f) : size);
                float snapX = (float) Math.round(centerX - innerSize * 0.5f);
                float snapY = (float) Math.round(centerY - innerSize * 0.5f);
                sprite.setSize(innerSize, innerSize);
                sprite.setCenter(innerSize * 0.5f, innerSize * 0.5f);
                // Render formation icons in their native metallic silver or flagship gold gradient (Color.WHITE)
                sprite.setColor(Color.WHITE);
                sprite.setAlphaMult(alphaMult);
                sprite.render(snapX, snapY);
                sprite.setSize(prevW, prevH);
                sprite.setCenter(prevCx, prevCy);
                if (prevColor != null) {
                    sprite.setColor(prevColor);
                }
                sprite.setAlphaMult(prevAlpha);
            }
        } catch (Throwable ignored) {
        }
    }

    private static final java.util.Map<String, SpriteAPI> FORMATION_SPRITE_CACHE = new java.util.HashMap<>();

    public static SpriteAPI loadFormationSpriteSafe(String iconKey, String path) {
        String cacheKey = (iconKey != null ? iconKey : "") + "|" + (path != null ? path : "");
        SpriteAPI cached = FORMATION_SPRITE_CACHE.get(cacheKey);
        if (cached != null && cached.getTextureId() > 0) {
            return cached;
        }
        SpriteAPI sprite = null;
        if (iconKey != null && !iconKey.isEmpty()) {
            try {
                sprite = Global.getSettings().getSprite("division_ai", iconKey);
            } catch (Throwable ignored) {
            }
        }
        if ((sprite == null || sprite.getTextureId() <= 0) && path != null && !path.isEmpty()) {
            try {
                Global.getSettings().loadTexture(path);
            } catch (Throwable ignored) {
            }
            try {
                sprite = Global.getSettings().getSprite(path);
            } catch (Throwable ignored) {
            }
        }
        if (sprite != null && sprite.getTextureId() > 0) {
            FORMATION_SPRITE_CACHE.put(cacheKey, sprite);
        }
        return sprite;
    }

    public static void renderFormationSquareBorder(
            float centerX,
            float centerY,
            float size,
            boolean isFlagshipDivision,
            float alphaMult) {
        float half = size * 0.5f;
        float x0 = (float) Math.round(centerX - half);
        float y0 = (float) Math.round(centerY - half);
        float x1 = (float) Math.round(centerX + half);
        float y1 = (float) Math.round(centerY + half);

        GL11.glDisable(GL11.GL_TEXTURE_2D);
        GL11.glEnable(GL11.GL_BLEND);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);

        // 1. Dark translucent backing plate for contrast against nebulae and bright UI backgrounds
        if (isFlagshipDivision) {
            GL11.glColor4f(0.10f, 0.09f, 0.05f, 0.80f * alphaMult);
        } else {
            GL11.glColor4f(0.06f, 0.08f, 0.11f, 0.80f * alphaMult);
        }
        GL11.glBegin(GL11.GL_QUADS);
        GL11.glVertex2f(x0, y0);
        GL11.glVertex2f(x1, y0);
        GL11.glVertex2f(x1, y1);
        GL11.glVertex2f(x0, y1);
        GL11.glEnd();

        // 2. Dark charcoal outer frame + 3. Beveled binary-rank metallic square border batched in a single GL_LINES pass
        float tlR, tlG, tlB;
        float brR, brG, brB;
        if (isFlagshipDivision) {
            tlR = 248f / 255f; tlG = 218f / 255f; tlB = 132f / 255f;
            brR = 198f / 255f; brG = 146f / 255f; brB = 44f / 255f;
        } else {
            tlR = 232f / 255f; tlG = 239f / 255f; tlB = 246f / 255f;
            brR = 154f / 255f; brG = 166f / 255f; brB = 180f / 255f;
        }
        GL11.glLineWidth(1.2f);
        GL11.glBegin(GL11.GL_LINES);
        // Outer charcoal frame (#303842)
        GL11.glColor4f(48f / 255f, 56f / 255f, 66f / 255f, 0.92f * alphaMult);
        GL11.glVertex2f(x0 - 0.8f, y0 - 0.8f);
        GL11.glVertex2f(x1 + 0.8f, y0 - 0.8f);
        GL11.glVertex2f(x1 + 0.8f, y0 - 0.8f);
        GL11.glVertex2f(x1 + 0.8f, y1 + 0.8f);
        GL11.glVertex2f(x1 + 0.8f, y1 + 0.8f);
        GL11.glVertex2f(x0 - 0.8f, y1 + 0.8f);
        GL11.glVertex2f(x0 - 0.8f, y1 + 0.8f);
        GL11.glVertex2f(x0 - 0.8f, y0 - 0.8f);
        // Top and Left edges (light source highlight)
        GL11.glColor4f(tlR, tlG, tlB, 0.96f * alphaMult);
        GL11.glVertex2f(x0, y1);
        GL11.glVertex2f(x1, y1);
        GL11.glVertex2f(x0, y0);
        GL11.glVertex2f(x0, y1);
        // Bottom and Right edges (metallic mid/shadow tone)
        GL11.glColor4f(brR, brG, brB, 0.96f * alphaMult);
        GL11.glVertex2f(x0, y0);
        GL11.glVertex2f(x1, y0);
        GL11.glVertex2f(x1, y0);
        GL11.glVertex2f(x1, y1);
        GL11.glEnd();

        GL11.glLineWidth(1.0f);
        GL11.glEnable(GL11.GL_TEXTURE_2D);
        GL11.glColor4f(1f, 1f, 1f, 1f);
    }


    private void addUnitModifierRow(
            TooltipMakerAPI body,
            float rowWidth,
            String labelText,
            int currentValue,
            int step,
            int minVal,
            int maxVal,
            int[] presets,
            String actionPrefix,
            Color baseColor,
            Color darkColor,
            Color activeValueColor) {

        CustomPanelAPI rowPanel = Global.getSettings().createCustom(rowWidth, 28f, subPanelPlugin);
        TooltipMakerAPI rowUi = rowPanel.createUIElement(rowWidth, 28f, false);

        LabelAPI unitLbl = rowUi.addPara(labelText, 0f, activeValueColor, labelText);
        float unitLblBot = DivisionUiWidgets.wrapLabelInPlace(unitLbl, CONTROL_COL_X - 14f, 6f, 5f);
        DivisionUiWidgets.attachRowLabelTooltip(rowUi, (UIComponentAPI) unitLbl, labelText);

        float xCursor = CONTROL_COL_X;

        // [-step] button
        String decAct = actionPrefix + Math.max(minVal, currentValue - step);
        ButtonAPI bDec = registerButton(
                rowUi.addButton(
                        "-" + step + "u",
                        decAct,
                        baseColor,
                        darkColor,
                        Alignment.MID,
                        CutStyle.ALL,
                        54f,
                        22f,
                        0f),
                decAct);
        bDec.setEnabled(currentValue > minVal);
        bDec.getPosition().inTL(xCursor, 3f);
        xCursor += 60f;

        for (int p : presets) {
            boolean selected = Math.abs(p - currentValue) < 10;
            String valAct = actionPrefix + p;
            ButtonAPI bVal = registerButton(
                    rowUi.addButton(
                            p + "u",
                            valAct,
                            selected ? activeValueColor : baseColor,
                            darkColor,
                            Alignment.MID,
                            CutStyle.ALL,
                            62f,
                            22f,
                            0f),
                    valAct);
            if (selected) {
                bVal.highlight();
            }
            bVal.getPosition().inTL(xCursor, 3f);
            xCursor += 68f;
        }

        // [+step] button
        String incAct = actionPrefix + Math.min(maxVal, currentValue + step);
        ButtonAPI bInc = registerButton(
                rowUi.addButton(
                        "+" + step + "u",
                        incAct,
                        baseColor,
                        darkColor,
                        Alignment.MID,
                        CutStyle.ALL,
                        54f,
                        22f,
                        0f),
                incAct);
        bInc.setEnabled(currentValue < maxVal);
        bInc.getPosition().inTL(xCursor, 3f);

        DivisionUiWidgets.resizeRowToFit(rowPanel, rowUi, rowWidth, Math.max(28f, unitLblBot + 4f));
        rowPanel.addUIElement(rowUi).inTL(0f, 0f);
        body.addCustom(rowPanel, 2f);
    }

    private void addStandoffModifierRow(
            TooltipMakerAPI body,
            float rowWidth,
            String labelText,
            String autoButtonLabel,
            int currentValue,
            boolean isMatchGuns,
            int step,
            int minVal,
            int maxVal,
            int[] presets,
            String actionPrefix,
            Color baseColor,
            Color darkColor,
            Color activeValueColor,
            Color positive) {

        CustomPanelAPI rowPanel = Global.getSettings().createCustom(rowWidth, 28f, subPanelPlugin);
        TooltipMakerAPI rowUi = rowPanel.createUIElement(rowWidth, 28f, false);

        LabelAPI unitLbl = rowUi.addPara(labelText, 0f, isMatchGuns ? positive : activeValueColor, labelText);
        float unitLblBot = DivisionUiWidgets.wrapLabelInPlace(unitLbl, CONTROL_COL_X - 24f, 14f, 5f);
        DivisionUiWidgets.attachRowLabelTooltip(rowUi, (com.fs.starfarer.api.ui.UIComponentAPI) unitLbl, labelText);

        float xCursor = CONTROL_COL_X;

        String autoAct = actionPrefix + "AUTO";
        float autoBtnW = (autoButtonLabel != null && autoButtonLabel.length() > 11) ? 108f : 96f;
        ButtonAPI bMatch = registerButton(
                rowUi.addButton(
                        autoButtonLabel != null ? autoButtonLabel : "Match Guns",
                        autoAct,
                        isMatchGuns ? positive : baseColor,
                        darkColor,
                        Alignment.MID,
                        CutStyle.TL_BR,
                        autoBtnW,
                        22f,
                        0f),
                autoAct);
        if (isMatchGuns) {
            bMatch.highlight();
        }
        bMatch.getPosition().inTL(xCursor, 3f);
        xCursor += autoBtnW + 6f;

        String decAct = actionPrefix + Math.max(minVal, currentValue - step);
        ButtonAPI bDec = registerButton(
                rowUi.addButton(
                        "-" + step + "u",
                        decAct,
                        baseColor,
                        darkColor,
                        Alignment.MID,
                        CutStyle.ALL,
                        54f,
                        22f,
                        0f),
                decAct);
        bDec.setEnabled(isMatchGuns || currentValue > minVal);
        bDec.getPosition().inTL(xCursor, 3f);
        xCursor += 60f;

        for (int p : presets) {
            boolean selected = !isMatchGuns && Math.abs(p - currentValue) < 10;
            String valAct = actionPrefix + p;
            ButtonAPI bVal = registerButton(
                    rowUi.addButton(
                            p + "u",
                            valAct,
                            selected ? activeValueColor : baseColor,
                            darkColor,
                            Alignment.MID,
                            CutStyle.ALL,
                            62f,
                            22f,
                            0f),
                    valAct);
            if (selected) {
                bVal.highlight();
            }
            bVal.getPosition().inTL(xCursor, 3f);
            xCursor += 66f;
        }

        String incAct = actionPrefix + Math.min(maxVal, currentValue + step);
        ButtonAPI bInc = registerButton(
                rowUi.addButton(
                        "+" + step + "u",
                        incAct,
                        baseColor,
                        darkColor,
                        Alignment.MID,
                        CutStyle.ALL,
                        54f,
                        22f,
                        0f),
                incAct);
        bInc.setEnabled(isMatchGuns || currentValue < maxVal);
        bInc.getPosition().inTL(xCursor, 3f);

        DivisionUiWidgets.resizeRowToFit(rowPanel, rowUi, rowWidth, Math.max(28f, unitLblBot + 4f));
        rowPanel.addUIElement(rowUi).inTL(0f, 0f);
        body.addCustom(rowPanel, 2f);
    }

    private void addCarrierStandoffModifierRow(
            TooltipMakerAPI body,
            float rowWidth,
            String labelText,
            int currentValue,
            boolean isMatchFighterRange,
            int step,
            int minVal,
            int maxVal,
            int[] presets,
            String actionPrefix,
            Color baseColor,
            Color darkColor,
            Color activeValueColor,
            Color positive) {

        CustomPanelAPI rowPanel = Global.getSettings().createCustom(rowWidth, 28f, subPanelPlugin);
        TooltipMakerAPI rowUi = rowPanel.createUIElement(rowWidth, 28f, false);

        LabelAPI unitLbl = rowUi.addPara(labelText, 0f, isMatchFighterRange ? positive : activeValueColor, labelText);
        float unitLblBot = DivisionUiWidgets.wrapLabelInPlace(unitLbl, CONTROL_COL_X - 24f, 14f, 5f);
        DivisionUiWidgets.attachRowLabelTooltip(rowUi, (com.fs.starfarer.api.ui.UIComponentAPI) unitLbl, labelText);

        float xCursor = CONTROL_COL_X;

        String autoAct = actionPrefix + "AUTO";
        ButtonAPI bMatch = registerButton(
                rowUi.addButton(
                        "Match Fighter Range",
                        autoAct,
                        isMatchFighterRange ? positive : baseColor,
                        darkColor,
                        Alignment.MID,
                        CutStyle.TL_BR,
                        152f,
                        22f,
                        0f),
                autoAct);
        if (isMatchFighterRange) {
            bMatch.highlight();
        }
        bMatch.getPosition().inTL(xCursor, 3f);
        xCursor += 158f;

        String decAct = actionPrefix + Math.max(minVal, currentValue - step);
        ButtonAPI bDec = registerButton(
                rowUi.addButton(
                        "-" + step + "u",
                        decAct,
                        baseColor,
                        darkColor,
                        Alignment.MID,
                        CutStyle.ALL,
                        54f,
                        22f,
                        0f),
                decAct);
        bDec.setEnabled(isMatchFighterRange || currentValue > minVal);
        bDec.getPosition().inTL(xCursor, 3f);
        xCursor += 60f;

        for (int p : presets) {
            boolean selected = !isMatchFighterRange && Math.abs(p - currentValue) < 10;
            String valAct = actionPrefix + p;
            ButtonAPI bVal = registerButton(
                    rowUi.addButton(
                            p + "u",
                            valAct,
                            selected ? activeValueColor : baseColor,
                            darkColor,
                            Alignment.MID,
                            CutStyle.ALL,
                            62f,
                            22f,
                            0f),
                    valAct);
            if (selected) {
                bVal.highlight();
            }
            bVal.getPosition().inTL(xCursor, 3f);
            xCursor += 66f;
        }

        String incAct = actionPrefix + Math.min(maxVal, currentValue + step);
        ButtonAPI bInc = registerButton(
                rowUi.addButton(
                        "+" + step + "u",
                        incAct,
                        baseColor,
                        darkColor,
                        Alignment.MID,
                        CutStyle.ALL,
                        54f,
                        22f,
                        0f),
                incAct);
        bInc.setEnabled(isMatchFighterRange || currentValue < maxVal);
        bInc.getPosition().inTL(xCursor, 3f);

        DivisionUiWidgets.resizeRowToFit(rowPanel, rowUi, rowWidth, Math.max(28f, unitLblBot + 4f));
        rowPanel.addUIElement(rowUi).inTL(0f, 0f);
        body.addCustom(rowPanel, 2f);
    }

    private void addLimitRow(
            TooltipMakerAPI body,
            float rowWidth,
            String labelText,
            int currentValue,
            String actionPrefix,
            Color baseColor,
            Color darkColor,
            Color activeValueColor,
            Color gray) {

        CustomPanelAPI rowPanel = Global.getSettings().createCustom(rowWidth, 28f, subPanelPlugin);
        TooltipMakerAPI rowUi = rowPanel.createUIElement(rowWidth, 28f, false);

        LabelAPI limLbl = rowUi.addPara(
                "%s:  %s",
                0f,
                activeValueColor,
                labelText,
                String.valueOf(currentValue));
        float limLblBot = DivisionUiWidgets.wrapLabelInPlace(limLbl, CONTROL_COL_X - 14f, 6f, 5f);
        DivisionUiWidgets.attachRowLabelTooltip(rowUi, (UIComponentAPI) limLbl, labelText);

        float xCursor = CONTROL_COL_X;

        // [-] button
        String decAct = actionPrefix + Math.max(0, currentValue - 1);
        ButtonAPI bDec = registerButton(
                rowUi.addButton(
                        "-",
                        decAct,
                        baseColor,
                        darkColor,
                        Alignment.MID,
                        CutStyle.ALL,
                        32f,
                        22f,
                        0f),
                decAct);
        bDec.setEnabled(currentValue > 0);
        bDec.getPosition().inTL(xCursor, 3f);
        xCursor += 38f;

        // Direct 0..10 selector buttons
        for (int v = 0; v <= PermanentDivisionManager.MAX_DIVISION_SIZE; v++) {
            boolean selected = (v == currentValue);
            String valAct = actionPrefix + v;
            ButtonAPI bVal = registerButton(
                    rowUi.addButton(
                            String.valueOf(v),
                            valAct,
                            selected ? activeValueColor : baseColor,
                            darkColor,
                            Alignment.MID,
                            CutStyle.ALL,
                            42f,
                            22f,
                            0f),
                    valAct);
            if (selected) {
                bVal.highlight();
            }
            bVal.getPosition().inTL(xCursor, 3f);
            xCursor += 48f;
        }

        // [+] button
        String incAct = actionPrefix + Math.min(PermanentDivisionManager.MAX_DIVISION_SIZE, currentValue + 1);
        ButtonAPI bInc = registerButton(
                rowUi.addButton(
                        "+",
                        incAct,
                        baseColor,
                        darkColor,
                        Alignment.MID,
                        CutStyle.ALL,
                        32f,
                        22f,
                        0f),
                incAct);
        bInc.setEnabled(currentValue < PermanentDivisionManager.MAX_DIVISION_SIZE);
        bInc.getPosition().inTL(xCursor, 3f);

        DivisionUiWidgets.resizeRowToFit(rowPanel, rowUi, rowWidth, Math.max(28f, limLblBot + 4f));
        rowPanel.addUIElement(rowUi).inTL(0f, 0f);
        body.addCustom(rowPanel, 2f);
    }

    @Override
    public void buttonPressed(Object buttonId) {
        if (closed || !(buttonId instanceof String)) return;
        pendingAction = (String) buttonId;
    }

    @Override
    public void advance(float amount) {
        if (closed) return;

        for (Map.Entry<ButtonAPI, String> entry : activeButtons.entrySet()) {
            ButtonAPI btn = entry.getKey();
            if (btn != null && btn.isChecked()) {
                btn.setChecked(false);
                pendingAction = entry.getValue();
                break;
            }
        }

        if (pendingAction == null) {
            for (Map.Entry<ButtonAPI, CheckboxBinding> entry : activeCheckboxes.entrySet()) {
                ButtonAPI cb = entry.getKey();
                CheckboxBinding bind = entry.getValue();
                if (cb != null && bind != null && cb.isChecked() != bind.expectedChecked) {
                    bind.expectedChecked = cb.isChecked();
                    pendingAction = bind.actionId;
                    break;
                }
            }
        }

        if (pendingAction != null) {
            String cmd = pendingAction;
            pendingAction = null;
            handleAction(cmd);
        }
    }

    private void buildConfirmationScreen(
            CustomPanelAPI parent,
            Color baseColor,
            Color darkColor,
            Color highlight) {

        float boxW = 600f;
        float boxH = 220f;
        float boxX = Math.round((activeDialogWidth - boxW) * 0.5f);
        float boxY = Math.round((activeDialogHeight - boxH) * 0.5f);

        CustomPanelAPI confirmBox = Global.getSettings().createCustom(boxW, boxH, subPanelPlugin);
        TooltipMakerAPI ui = confirmBox.createUIElement(boxW, boxH, false);

        ui.setTitleOrbitronLarge();
        ui.addTitle("ARE YOU SURE?", highlight);
        String promptText;
        String yesBtnLabel;
        if ("APPLY_DOCTRINE_TO_FACTION_FLEETS".equals(pendingConfirmationCmd)) {
            promptText = "Apply this Fleet Doctrine to your personal faction's colony fleets? "
                    + "(Does not affect commissioned preset faction worlds.)";
            yesBtnLabel = "Yes, Apply Doctrine";
        } else if ("APPLY_NAMING_TO_FACTION_FLEETS".equals(pendingConfirmationCmd)) {
            promptText = "Apply this Fleet Nomenclature to your personal faction's colony fleets? "
                    + "(Does not affect commissioned preset faction worlds.)";
            yesBtnLabel = "Yes, Apply Nomenclature";
        } else {
            promptText = "Reinitialize division lists for all AI fleets across the sector?";
            yesBtnLabel = "Yes, Reinitialize Sector";
        }
        ui.addPara(promptText, 10f, Misc.getTextColor());

        ButtonAPI bYes = registerButton(
                ui.addButton(
                        yesBtnLabel,
                        "CONFIRM_YES",
                        Misc.getPositiveHighlightColor(),
                        darkColor,
                        Alignment.MID,
                        CutStyle.TL_BR,
                        236f,
                        30f,
                        0f),
                "CONFIRM_YES");
        bYes.getPosition().inTL(boxW * 0.5f - 240f, boxH - 46f);

        ButtonAPI bNo = registerButton(
                ui.addButton(
                        "Cancel",
                        "CONFIRM_NO",
                        baseColor,
                        darkColor,
                        Alignment.MID,
                        CutStyle.TL_BR,
                        180f,
                        30f,
                        0f),
                "CONFIRM_NO");
        bNo.getPosition().inTL(boxW * 0.5f + 20f, boxH - 46f);

        ui.setHeightSoFar(boxH);
        confirmBox.addUIElement(ui).inTL(0f, 0f);
        parent.addComponent(confirmBox).inTL(boxX, boxY);
    }

    private void handleAction(String cmd) {
        if ("CLOSE".equals(cmd)) {
            close();
            return;
        }
        if (cmd.startsWith("OPEN_CODEX:")) {
            String entryId = cmd.substring("OPEN_CODEX:".length());
            DivisionCodexSetup.openCodexEntry(entryId);
            return;
        }
        if ("CONFIRM_NO".equals(cmd)) {
            pendingConfirmationCmd = null;
            rebuildContent();
            return;
        }
        if ("CONFIRM_YES".equals(cmd)) {
            String confirmed = pendingConfirmationCmd;
            pendingConfirmationCmd = null;
            if ("REINIT_SECTOR_DIVISIONS".equals(confirmed)) {
                if (Global.getSector() != null) {
                    lastReinitFleetCount = FactionFleetDoctrines.reinitializeSectorWideDivisionLists(Global.getSector());
                }
            } else if ("APPLY_DOCTRINE_TO_FACTION_FLEETS".equals(confirmed)) {
                lastAppliedDoctrineFleetCount = FactionFleetDoctrines.applyPlayerDoctrineToPersonalFactionFleets(Global.getSector());
            } else if ("APPLY_NAMING_TO_FACTION_FLEETS".equals(confirmed)) {
                lastAppliedNamingFleetCount = FactionFleetDoctrines.applyPlayerNomenclatureToPersonalFactionFleets(Global.getSector());
            }
            rebuildContent();
            return;
        }
        if ("REINIT_SECTOR_DIVISIONS".equals(cmd)
                || "APPLY_DOCTRINE_TO_FACTION_FLEETS".equals(cmd)
                || "APPLY_NAMING_TO_FACTION_FLEETS".equals(cmd)) {
            commitCustomPrefixTextFields();
            pendingConfirmationCmd = cmd;
            rebuildContent();
            return;
        }
        // Save any edits in custom prefix fields before switching tabs or applying actions
        commitCustomPrefixTextFields();

        if ("TAB:ALL".equals(cmd)) {
            activeTab = ActiveTab.ALL_DOCTRINE;
            savedScrollY = 0f;
            rebuildContent();
            return;
        }
        if ("TAB:OTC_COMMAND".equals(cmd)) {
            activeTab = ActiveTab.BATTLE_GROUP_COMMAND;
            savedScrollY = 0f;
            rebuildContent();
            return;
        }
        if ("TAB:NAMING".equals(cmd)) {
            activeTab = ActiveTab.NAMING_SCHEME;
            savedScrollY = 0f;
            rebuildContent();
            return;
        }
        if ("EXPAND_ALL_HULL_GROUPS".equals(cmd)) {
            for (DoctrineHullGroup g : DoctrineHullGroup.values()) {
                expandedHullGroups.add(g);
            }
            collapsedDivisionTypes.clear();
            rebuildContent();
            return;
        }
        if ("COLLAPSE_ALL_HULL_GROUPS".equals(cmd)) {
            expandedHullGroups.clear();
            rebuildContent();
            return;
        }
        if (cmd.startsWith("TOGGLE_HULL_GROUP:")) {
            try {
                DoctrineHullGroup g = DoctrineHullGroup.valueOf(cmd.substring("TOGGLE_HULL_GROUP:".length()));
                if (!expandedHullGroups.remove(g)) {
                    expandedHullGroups.add(g);
                }
                rebuildContent();
            } catch (IllegalArgumentException ignored) {
            }
            return;
        }
        if (cmd.startsWith("TOGGLE_DT_CARD:")) {
            try {
                DoctrineDivisionType dt = DoctrineDivisionType.valueOf(cmd.substring("TOGGLE_DT_CARD:".length()));
                if (!collapsedDivisionTypes.remove(dt)) {
                    collapsedDivisionTypes.add(dt);
                }
                rebuildContent();
            } catch (IllegalArgumentException ignored) {
            }
            return;
        }
        if (cmd.startsWith("SET_NAMING_PRESET:")) {
            String presetId = cmd.substring("SET_NAMING_PRESET:".length());
            PlayerNamingConfig cfg = DivisionNomenclature.getPlayerNamingConfig();
            PlayerNamingConfig prevSnapshot = cfg.copy();
            cfg.clearCustomPrefixes();
            cfg.setPresetById(presetId);
            PermanentDivisionManager.updateDefaultNamedPlayerDivisionsAfterNamingChange(prevSnapshot);
            prefixTextFields.clear();
            customOtcTitleField = null;
            customVoidstrikeTermField = null;
            expandedDropdownKey = null;
            rebuildContent();
            return;
        }
        if (cmd.startsWith("SET_NUMBERING_STYLE:")) {
            NumberingStyle style = NumberingStyle.fromId(
                    cmd.substring("SET_NUMBERING_STYLE:".length()),
                    NumberingStyle.ARABIC);
            PlayerNamingConfig cfg = DivisionNomenclature.getPlayerNamingConfig();
            PlayerNamingConfig prevSnapshot = cfg.copy();
            cfg.setNumberingStyle(style);
            PermanentDivisionManager.updateDefaultNamedPlayerDivisionsAfterNamingChange(prevSnapshot);
            rebuildContent();
            return;
        }
        if ("SAVE_CUSTOM_PREFIXES".equals(cmd)) {
            rebuildContent();
            return;
        }
        if ("APPLY_NAMING_TO_EXISTING".equals(cmd)) {
            PermanentDivisionManager.applyPlayerNamingSchemeToExistingDivisions();
            rebuildContent();
            return;
        }
        if (cmd.startsWith("SET_OTC_AUTH:")) {
            OtcAuthority auth = OtcAuthority.fromId(cmd.substring("SET_OTC_AUTH:".length()), null);
            if (auth != null) {
                PermanentDivisionManager.updateOtcAuthority(auth);
            }
            expandedDropdownKey = null;
            rebuildContent();
            return;
        }
        if (cmd.startsWith("SET_FLEET_FORMATION:")) {
            FleetWideFormation fw = FleetWideFormation.fromId(cmd.substring("SET_FLEET_FORMATION:".length()), null);
            if (fw != null) {
                PermanentDivisionManager.updateFleetWideFormation(fw);
                DivisionDeploymentDialogOrganizer.autoHarmonizePermanentDivisionsToFleetFormation(fw);
            }
            expandedDropdownKey = null;
            rebuildContent();
            return;
        }
        if (cmd.startsWith("SET_ORCHESTRATED_ADVANCE:")) {
            boolean enabled = "ON".equals(cmd.substring("SET_ORCHESTRATED_ADVANCE:".length()));
            PermanentDivisionManager.updateOrchestratedAdvance(enabled);
            rebuildContent();
            return;
        }
        if (cmd.startsWith("SET_DEPLOY_IN_FORMATION:")) {
            boolean enabled = "ON".equals(cmd.substring("SET_DEPLOY_IN_FORMATION:".length()));
            PermanentDivisionManager.updateDeployInFleetFormation(enabled);
            rebuildContent();
            return;
        }
        if (cmd.startsWith("SET_MULTI_SETPIECE:")) {
            MultiDivisionSetpiece msp = MultiDivisionSetpiece.fromId(cmd.substring("SET_MULTI_SETPIECE:".length()), null);
            if (msp != null) {
                PermanentDivisionManager.updateMultiDivisionSetpiece(msp);
            }
            expandedDropdownKey = null;
            rebuildContent();
            return;
        }
        if (cmd.startsWith("SET_OP_TEMPLATE:")) {
            OperationalTemplate tpl = OperationalTemplate.fromId(cmd.substring("SET_OP_TEMPLATE:".length()), null);
            if (tpl != null) {
                PermanentDivisionManager.updateOperationalTemplate(tpl);
            }
            expandedDropdownKey = null;
            rebuildContent();
            return;
        }
        if (cmd.startsWith("SET_OP_ANCHOR:")) {
            OperationalAnchor anc = OperationalAnchor.fromId(cmd.substring("SET_OP_ANCHOR:".length()), null);
            if (anc != null) {
                PermanentDivisionManager.updateOperationalAnchor(anc);
            }
            expandedDropdownKey = null;
            rebuildContent();
            return;
        }
        if (cmd.startsWith("SET_OBJ_POLICY:")) {
            ObjectiveCapturePolicy pol = ObjectiveCapturePolicy.fromId(cmd.substring("SET_OBJ_POLICY:".length()), null);
            if (pol != null) {
                PermanentDivisionManager.updateObjectiveCapturePolicy(pol);
            }
            expandedDropdownKey = null;
            rebuildContent();
            return;
        }
        if (cmd.startsWith("SET_DECISIVE_ARM:")) {
            DecisiveArm arm = DecisiveArm.fromId(cmd.substring("SET_DECISIVE_ARM:".length()), null);
            if (arm != null) {
                PermanentDivisionManager.updateDecisiveArm(arm);
            }
            expandedDropdownKey = null;
            rebuildContent();
            return;
        }
        if (cmd.startsWith("SET_ENG_DISCIPLINE:")) {
            EngagementDiscipline disc = EngagementDiscipline.fromId(cmd.substring("SET_ENG_DISCIPLINE:".length()), null);
            if (disc != null) {
                PermanentDivisionManager.updateEngagementDiscipline(disc);
            }
            expandedDropdownKey = null;
            rebuildContent();
            return;
        }
        if (cmd.startsWith("SET_SPEED_GOVERNOR:")) {
            String arg = cmd.substring("SET_SPEED_GOVERNOR:".length()).trim();
            Boolean override = "ON".equals(arg)
                    ? Boolean.TRUE
                    : ("OFF".equals(arg) ? Boolean.FALSE : null);
            PermanentDivisionManager.updateSpeedGovernorOverride(override);
            expandedDropdownKey = null;
            rebuildContent();
            return;
        }
        if (cmd.startsWith("SET_DIV_SETPIECE:")) {
            String rest = cmd.substring("SET_DIV_SETPIECE:".length());
            int sep = rest.indexOf(':');
            if (sep > 0) {
                DoctrineDivisionType dt = DoctrineDivisionType.valueOf(rest.substring(0, sep));
                DivisionSetpieceAttack sp = DivisionSetpieceAttack.valueOf(rest.substring(sep + 1));
                PermanentDivisionManager.updateDivisionTypeSetpieceAttack(dt, sp);
                rebuildContent();
            }
            return;
        }
        if (cmd.startsWith("SET_SKILL_COORD:")) {
            String rest = cmd.substring("SET_SKILL_COORD:".length());
            int sep = rest.indexOf(':');
            if (sep > 0) {
                DoctrineDivisionType dt = DoctrineDivisionType.valueOf(rest.substring(0, sep));
                ShipSkillCoordinationMode mode = ShipSkillCoordinationMode.valueOf(rest.substring(sep + 1));
                PermanentDivisionManager.updateDivisionTypeShipSkillCoordination(dt, mode);
                rebuildContent();
            }
            return;
        }
        if (cmd.startsWith("TOGGLE_RAMMING_OPTS:")) {
            try {
                DoctrineDivisionType dt = DoctrineDivisionType.valueOf(cmd.substring("TOGGLE_RAMMING_OPTS:".length()));
                expandedHullGroups.add(DoctrineHullGroup.forDivisionType(dt));
                collapsedDivisionTypes.remove(dt);
                if (!expandedRammingOptionsTypes.remove(dt)) {
                    expandedRammingOptionsTypes.add(dt);
                }
                rebuildContent();
            } catch (IllegalArgumentException ignored) {
            }
            return;
        }
        if (cmd.startsWith("SET_RAM_MODE:")) {
            String rest = cmd.substring("SET_RAM_MODE:".length());
            int sep = rest.indexOf(':');
            if (sep > 0) {
                DoctrineDivisionType dt = DoctrineDivisionType.valueOf(rest.substring(0, sep));
                DivisionRammingMode mode = DivisionRammingMode.valueOf(rest.substring(sep + 1));
                PermanentDivisionManager.updateDivisionTypeRammingMode(dt, mode);
                rebuildContent();
            }
            return;
        }
        if (cmd.startsWith("SET_RAM_SCOPE:")) {
            String rest = cmd.substring("SET_RAM_SCOPE:".length());
            int sep = rest.indexOf(':');
            if (sep > 0) {
                DoctrineDivisionType dt = DoctrineDivisionType.valueOf(rest.substring(0, sep));
                DivisionRammingTargetScope scope = DivisionRammingTargetScope.valueOf(rest.substring(sep + 1));
                PermanentDivisionManager.updateDivisionTypeRammingTargetScope(dt, scope);
                rebuildContent();
            }
            return;
        }
        if (cmd.startsWith("SET_RAM_SLOTS:")) {
            String rest = cmd.substring("SET_RAM_SLOTS:".length());
            int sep = rest.indexOf(':');
            if (sep > 0) {
                DoctrineDivisionType dt = DoctrineDivisionType.valueOf(rest.substring(0, sep));
                int slots = Integer.parseInt(rest.substring(sep + 1));
                PermanentDivisionManager.updateDivisionTypeMaxRammingSlots(dt, slots);
                rebuildContent();
            }
            return;
        }
        if (cmd.startsWith("SET_OTC_PLAY:")) {
            String rest = cmd.substring("SET_OTC_PLAY:".length());
            int sep = rest.indexOf(':');
            if (sep > 0) {
                OtcPlay play = OtcPlay.valueOf(rest.substring(0, sep));
                PermanentDivisionManager.updateOtcPlay(play, "ON".equals(rest.substring(sep + 1)));
                rebuildContent();
            }
            return;
        }
        if ("TAB:MODIFIERS".equals(cmd)) {
            activeTab = ActiveTab.DIVISION_MODIFIERS;
            savedScrollY = 0f;
            rebuildContent();
            return;
        }
        if ("TAB:AUTO_ASSIGN".equals(cmd)) {
            activeTab = ActiveTab.AUTO_ASSIGN_SCHEMES;
            savedScrollY = 0f;
            rebuildContent();
            return;
        }
        if ("TAB:HULLS".equals(cmd)) {
            activeTab = ActiveTab.HULL_LIMITS;
            savedScrollY = 0f;
            rebuildContent();
            return;
        }
        if (cmd.startsWith("SET_COMBAT_FREIGHTERS_WARSHIPS:")) {
            boolean enabled = "ON".equals(cmd.substring("SET_COMBAT_FREIGHTERS_WARSHIPS:".length()));
            PermanentDivisionManager.updateCombatFreightersAsWarships(enabled);
            rebuildContent();
            return;
        }
        if (cmd.startsWith("SET_AA_CAP:")) {
            String rest = cmd.substring("SET_AA_CAP:".length());
            int sep = rest.indexOf(':');
            if (sep > 0) {
                AutoAssignCapability cap = AutoAssignCapability.valueOf(rest.substring(0, sep));
                boolean enabled = "ON".equals(rest.substring(sep + 1));
                PermanentDivisionManager.updateAutoAssignCapability(cap, enabled);
                rebuildContent();
            }
            return;
        }
        if (cmd.startsWith("SET_AA_HULL:")) {
            String rest = cmd.substring("SET_AA_HULL:".length());
            int sep = rest.indexOf(':');
            if (sep > 0) {
                AutoAssignHull hull = AutoAssignHull.valueOf(rest.substring(0, sep));
                boolean enabled = "ON".equals(rest.substring(sep + 1));
                PermanentDivisionManager.updateAutoAssignHull(hull, enabled);
                rebuildContent();
            }
            return;
        }
        if (cmd.startsWith("SET_AA_SCHEME:")) {
            String rest = cmd.substring("SET_AA_SCHEME:".length());
            String[] parts = rest.split(":");
            if (parts.length == 3) {
                AutoAssignCapability cap = AutoAssignCapability.valueOf(parts[0]);
                AutoAssignHull hull = AutoAssignHull.valueOf(parts[1]);
                boolean enabled = "ON".equals(parts[2]);
                if (enabled) {
                    // If user explicitly enables a cell while its parent capability or hull master toggle was off, enable the parent too
                    FleetDoctrineConfig cfg = PermanentDivisionManager.getFleetDoctrine();
                    if (!cfg.isCapabilityEnabled(cap)) {
                        PermanentDivisionManager.updateAutoAssignCapability(cap, true);
                    }
                    if (!cfg.isHullEnabled(hull)) {
                        PermanentDivisionManager.updateAutoAssignHull(hull, true);
                    }
                }
                PermanentDivisionManager.updateAutoAssignScheme(cap, hull, enabled);
                rebuildContent();
            }
            return;
        }
        if ("RESET_DEFAULTS".equals(cmd)) {
            PermanentDivisionManager.resetFleetDoctrineToDefaults();
            expandedDropdownKey = null;
            rebuildContent();
            return;
        }
        if (cmd.startsWith("TOGGLE_CARRIER_OPTS:")) {
            try {
                DoctrineDivisionType dt = DoctrineDivisionType.valueOf(cmd.substring("TOGGLE_CARRIER_OPTS:".length()));
                expandedHullGroups.add(DoctrineHullGroup.forDivisionType(dt));
                collapsedDivisionTypes.remove(dt);
                if (!expandedCarrierOptionsTypes.remove(dt)) {
                    expandedCarrierOptionsTypes.add(dt);
                }
                rebuildContent();
            } catch (IllegalArgumentException ignored) {
            }
            return;
        }
        if (cmd.startsWith("TOGGLE_DD:")) {
            String key = cmd.substring("TOGGLE_DD:".length());
            expandedDropdownKey = key.equals(expandedDropdownKey) ? null : key;
            rebuildContent();
            return;
        }
        if (cmd.startsWith("SET_OPEN_DUR:")) {
            int sec = Integer.parseInt(cmd.substring("SET_OPEN_DUR:".length()));
            PermanentDivisionManager.updateOpeningDurationSeconds(sec);
            rebuildContent();
            return;
        }
        if (cmd.startsWith("SET_STATION_SPACING:")) {
            String rest = cmd.substring("SET_STATION_SPACING:".length());
            int sep = rest.indexOf(':');
            if (sep > 0) {
                String dtStr = rest.substring(0, sep);
                int val = Integer.parseInt(rest.substring(sep + 1));
                DoctrineDivisionType dt = DoctrineDivisionType.valueOf(dtStr);
                PermanentDivisionManager.updateDivisionTypeStationSpacing(dt, val);
                rebuildContent();
            }
            return;
        }
        if (cmd.startsWith("SET_DIVISION_INTERVAL:")) {
            String rest = cmd.substring("SET_DIVISION_INTERVAL:".length());
            int sep = rest.indexOf(':');
            if (sep > 0) {
                String dtStr = rest.substring(0, sep);
                int val = Integer.parseInt(rest.substring(sep + 1));
                DoctrineDivisionType dt = DoctrineDivisionType.valueOf(dtStr);
                PermanentDivisionManager.updateDivisionTypeDivisionInterval(dt, val);
                rebuildContent();
            }
            return;
        }
        if (cmd.startsWith("SET_STANDOFF_RANGE:")) {
            String rest = cmd.substring("SET_STANDOFF_RANGE:".length());
            int sep = rest.indexOf(':');
            if (sep > 0) {
                String dtStr = rest.substring(0, sep);
                String valStr = rest.substring(sep + 1);
                DoctrineDivisionType dt = DoctrineDivisionType.valueOf(dtStr);
                if ("AUTO".equals(valStr)) {
                    PermanentDivisionManager.updateDivisionTypeStandoffMatchGuns(dt, true);
                } else {
                    int val = Integer.parseInt(valStr);
                    PermanentDivisionManager.updateDivisionTypeStandoffRange(dt, val);
                }
                rebuildContent();
            }
            return;
        }
        if (cmd.startsWith("SET_STRIKE_RANGE:")) {
            String rest = cmd.substring("SET_STRIKE_RANGE:".length());
            int sep = rest.indexOf(':');
            if (sep > 0) {
                String dtStr = rest.substring(0, sep);
                String valStr = rest.substring(sep + 1);
                DoctrineDivisionType dt = DoctrineDivisionType.valueOf(dtStr);
                if ("AUTO".equals(valStr)) {
                    PermanentDivisionManager.updateDivisionTypeStrikeMatchWeapons(dt, true);
                } else {
                    int val = Integer.parseInt(valStr);
                    PermanentDivisionManager.updateDivisionTypeStrikeRange(dt, val);
                }
                rebuildContent();
            }
            return;
        }
        if (cmd.startsWith("SET_CARRIER_STANDOFF_RANGE:")) {
            String rest = cmd.substring("SET_CARRIER_STANDOFF_RANGE:".length());
            int sep = rest.indexOf(':');
            if (sep > 0) {
                String dtStr = rest.substring(0, sep);
                String valStr = rest.substring(sep + 1);
                DoctrineDivisionType dt = DoctrineDivisionType.valueOf(dtStr);
                if ("AUTO".equals(valStr)) {
                    PermanentDivisionManager.updateDivisionTypeCarrierStandoffMatchFighterRange(dt, true);
                } else {
                    int val = Integer.parseInt(valStr);
                    PermanentDivisionManager.updateDivisionTypeCarrierStandoffRange(dt, val);
                }
                rebuildContent();
            }
            return;
        }
        if (cmd.startsWith("SET_LINE_STATION:")) {
            String rest = cmd.substring("SET_LINE_STATION:".length());
            int sep = rest.indexOf(':');
            if (sep > 0) {
                String dtStr = rest.substring(0, sep);
                String psStr = rest.substring(sep + 1);
                DoctrineDivisionType dt = DoctrineDivisionType.valueOf(dtStr);
                LineStation ps = LineStation.valueOf(psStr);
                PermanentDivisionManager.updateDivisionTypeLineStation(dt, ps);
                rebuildContent();
            }
            return;
        }
        if (cmd.startsWith("SET_FORMATION:")) {
            String rest = cmd.substring("SET_FORMATION:".length());
            int sep = rest.indexOf(':');
            if (sep > 0) {
                String dtStr = rest.substring(0, sep);
                String fmStr = rest.substring(sep + 1);
                DoctrineDivisionType dt = DoctrineDivisionType.valueOf(dtStr);
                DivisionFormation fm = DivisionFormation.valueOf(fmStr);
                PermanentDivisionManager.updateDivisionTypeFormation(dt, fm);
                rebuildContent();
            }
            return;
        }
        if (cmd.startsWith("SET_STICKINESS:")) {
            String rest = cmd.substring("SET_STICKINESS:".length());
            int sep = rest.indexOf(':');
            if (sep > 0) {
                String dtStr = rest.substring(0, sep);
                String msStr = rest.substring(sep + 1);
                DoctrineDivisionType dt = DoctrineDivisionType.valueOf(dtStr);
                DivisionMovementStickiness ms = DivisionMovementStickiness.valueOf(msStr);
                PermanentDivisionManager.updateDivisionTypeMovementStickiness(dt, ms);
                rebuildContent();
            }
            return;
        }
        if (cmd.startsWith("SET_ENG_TELEGRAPH:")) {
            String rest = cmd.substring("SET_ENG_TELEGRAPH:".length());
            int sep = rest.indexOf(':');
            if (sep > 0) {
                DoctrineDivisionType dt = DoctrineDivisionType.valueOf(rest.substring(0, sep));
                DivisionEngineTelegraph tel = DivisionEngineTelegraph.valueOf(rest.substring(sep + 1));
                PermanentDivisionManager.updateDivisionTypeEngineTelegraph(dt, tel);
                rebuildContent();
            }
            return;
        }
        if (cmd.startsWith("SET_VS_BIAS:")) {
            String rest = cmd.substring("SET_VS_BIAS:".length());
            int sep = rest.indexOf(':');
            if (sep > 0) {
                DoctrineDivisionType dt = DoctrineDivisionType.valueOf(rest.substring(0, sep));
                VoidstrikeTargetingBias bias = VoidstrikeTargetingBias.valueOf(rest.substring(sep + 1));
                PermanentDivisionManager.updateDivisionTypeVoidstrikeTargetingBias(dt, bias);
                rebuildContent();
            }
            return;
        }
        if (cmd.startsWith("SET_SC_CAP_RES:")) {
            String rest = cmd.substring("SET_SC_CAP_RES:".length());
            int sep = rest.indexOf(':');
            if (sep > 0) {
                DoctrineDivisionType dt = DoctrineDivisionType.valueOf(rest.substring(0, sep));
                PermanentDivisionManager.StrikeCraftCapReserve res =
                        PermanentDivisionManager.StrikeCraftCapReserve.valueOf(rest.substring(sep + 1));
                PermanentDivisionManager.updateDivisionTypeStrikeCraftCapReserve(dt, res);
                rebuildContent();
            }
            return;
        }
        if (cmd.startsWith("SET_VS_CV_FOCUS:")) {
            String rest = cmd.substring("SET_VS_CV_FOCUS:".length());
            int sep = rest.indexOf(':');
            String dtStr = sep > 0 ? rest.substring(0, sep) : rest;
            DoctrineDivisionType dt = DoctrineDivisionType.valueOf(dtStr);
            boolean curr = PermanentDivisionManager.getFleetDoctrine().isVoidstrikeFocusCarriers(dt);
            PermanentDivisionManager.updateDivisionTypeVoidstrikeFocusCarriers(dt, !curr);
            rebuildContent();
            return;
        }
        if (cmd.startsWith("SET_VS_OBS:")) {
            String rest = cmd.substring("SET_VS_OBS:".length());
            int sep = rest.indexOf(':');
            if (sep > 0) {
                DoctrineDivisionType dt = DoctrineDivisionType.valueOf(rest.substring(0, sep));
                VoidstrikeTargetObservance obs = VoidstrikeTargetObservance.valueOf(rest.substring(sep + 1));
                PermanentDivisionManager.updateDivisionTypeVoidstrikeObservance(dt, obs);
                rebuildContent();
            }
            return;
        }
        if (cmd.startsWith("SET_VS_COORD:")) {
            String rest = cmd.substring("SET_VS_COORD:".length());
            int sep = rest.indexOf(':');
            if (sep > 0) {
                DoctrineDivisionType dt = DoctrineDivisionType.valueOf(rest.substring(0, sep));
                VoidstrikeCoordinationMode mode = VoidstrikeCoordinationMode.valueOf(rest.substring(sep + 1));
                PermanentDivisionManager.updateDivisionTypeVoidstrikeCoordination(dt, mode);
                rebuildContent();
            }
            return;
        }
        if (cmd.startsWith("SET_VS_GEOM:")) {
            String rest = cmd.substring("SET_VS_GEOM:".length());
            int sep = rest.indexOf(':');
            if (sep > 0) {
                DoctrineDivisionType dt = DoctrineDivisionType.valueOf(rest.substring(0, sep));
                VoidstrikeAttackGeometry geom = VoidstrikeAttackGeometry.valueOf(rest.substring(sep + 1));
                PermanentDivisionManager.updateDivisionTypeVoidstrikeAttackGeometry(dt, geom);
                rebuildContent();
            }
            return;
        }
        if (cmd.startsWith("SET_VS_SPLIT:")) {
            String rest = cmd.substring("SET_VS_SPLIT:".length());
            int sep = rest.indexOf(':');
            if (sep > 0) {
                DoctrineDivisionType dt = DoctrineDivisionType.valueOf(rest.substring(0, sep));
                VoidstrikeSplitMode split = VoidstrikeSplitMode.valueOf(rest.substring(sep + 1));
                PermanentDivisionManager.updateDivisionTypeVoidstrikeSplitMode(dt, split);
                rebuildContent();
            }
            return;
        }
        if (cmd.startsWith("SET_VS_GUN:")) {
            String rest = cmd.substring("SET_VS_GUN:".length());
            int sep = rest.indexOf(':');
            if (sep > 0) {
                DoctrineDivisionType dt = DoctrineDivisionType.valueOf(rest.substring(0, sep));
                VoidstrikeGunneryMode gun = VoidstrikeGunneryMode.valueOf(rest.substring(sep + 1));
                PermanentDivisionManager.updateDivisionTypeVoidstrikeGunneryMode(dt, gun);
                rebuildContent();
            }
            return;
        }
        if (cmd.startsWith("SET_VS_AOA:")) {
            String rest = cmd.substring("SET_VS_AOA:".length());
            int sep = rest.indexOf(':');
            if (sep > 0) {
                DoctrineDivisionType dt = DoctrineDivisionType.valueOf(rest.substring(0, sep));
                VoidstrikeAoaCorrection aoa = VoidstrikeAoaCorrection.valueOf(rest.substring(sep + 1));
                PermanentDivisionManager.updateDivisionTypeVoidstrikeAoaCorrection(dt, aoa);
                rebuildContent();
            }
            return;
        }
        if (cmd.startsWith("SET_FTR_FM:")) {
            String rest = cmd.substring("SET_FTR_FM:".length());
            int sep = rest.indexOf(':');
            if (sep > 0) {
                DoctrineDivisionType dt = DoctrineDivisionType.valueOf(rest.substring(0, sep));
                SquadronFormation fm = SquadronFormation.valueOf(rest.substring(sep + 1));
                PermanentDivisionManager.updateDivisionTypeFighterFormation(dt, fm);
                rebuildContent();
            }
            return;
        }
        if (cmd.startsWith("SET_FTR_VS_FM:")) {
            String rest = cmd.substring("SET_FTR_VS_FM:".length());
            int sep = rest.indexOf(':');
            if (sep > 0) {
                DoctrineDivisionType dt = DoctrineDivisionType.valueOf(rest.substring(0, sep));
                SquadronFormation fm = SquadronFormation.valueOf(rest.substring(sep + 1));
                PermanentDivisionManager.updateDivisionTypeFighterVoidstrikeFormation(dt, fm);
                rebuildContent();
            }
            return;
        }
        if (cmd.startsWith("SET_BMB_FM:")) {
            String rest = cmd.substring("SET_BMB_FM:".length());
            int sep = rest.indexOf(':');
            if (sep > 0) {
                DoctrineDivisionType dt = DoctrineDivisionType.valueOf(rest.substring(0, sep));
                SquadronFormation fm = SquadronFormation.valueOf(rest.substring(sep + 1));
                PermanentDivisionManager.updateDivisionTypeBomberFormation(dt, fm);
                rebuildContent();
            }
            return;
        }
        if (cmd.startsWith("SET_BMB_VS_FM:")) {
            String rest = cmd.substring("SET_BMB_VS_FM:".length());
            int sep = rest.indexOf(':');
            if (sep > 0) {
                DoctrineDivisionType dt = DoctrineDivisionType.valueOf(rest.substring(0, sep));
                SquadronFormation fm = SquadronFormation.valueOf(rest.substring(sep + 1));
                PermanentDivisionManager.updateDivisionTypeBomberVoidstrikeFormation(dt, fm);
                rebuildContent();
            }
            return;
        }
        if (cmd.startsWith("SET_VS_DEPTH:")) {
            String rest = cmd.substring("SET_VS_DEPTH:".length());
            int sep = rest.indexOf(':');
            if (sep > 0) {
                DoctrineDivisionType dt = DoctrineDivisionType.valueOf(rest.substring(0, sep));
                int depth = Integer.parseInt(rest.substring(sep + 1));
                PermanentDivisionManager.updateDivisionTypeVoidstrikeSquadronDepth(dt, depth);
                rebuildContent();
            }
            return;
        }
        if (cmd.startsWith("SET_VS_WIDTH:")) {
            String rest = cmd.substring("SET_VS_WIDTH:".length());
            int sep = rest.indexOf(':');
            if (sep > 0) {
                DoctrineDivisionType dt = DoctrineDivisionType.valueOf(rest.substring(0, sep));
                int width = Integer.parseInt(rest.substring(sep + 1));
                PermanentDivisionManager.updateDivisionTypeVoidstrikeSquadronWidth(dt, width);
                rebuildContent();
            }
            return;
        }
        if (cmd.startsWith("SET_OPEN_MIS:")) {
            String rest = cmd.substring("SET_OPEN_MIS:".length());
            int sep = rest.indexOf(':');
            if (sep > 0) {
                String dtStr = rest.substring(0, sep);
                String misStr = rest.substring(sep + 1);
                DoctrineDivisionType dt = DoctrineDivisionType.valueOf(dtStr);
                DivisionMissionType mis = DivisionMissionType.valueOf(misStr);
                PermanentDivisionManager.updateDivisionTypeMission(dt, true, mis);
                expandedDropdownKey = null;
                rebuildContent();
            }
            return;
        }
        if (cmd.startsWith("SET_MAIN_MIS:")) {
            String rest = cmd.substring("SET_MAIN_MIS:".length());
            int sep = rest.indexOf(':');
            if (sep > 0) {
                String dtStr = rest.substring(0, sep);
                String misStr = rest.substring(sep + 1);
                DoctrineDivisionType dt = DoctrineDivisionType.valueOf(dtStr);
                DivisionMissionType mis = DivisionMissionType.valueOf(misStr);
                PermanentDivisionManager.updateDivisionTypeMission(dt, false, mis);
                expandedDropdownKey = null;
                rebuildContent();
            }
            return;
        }
        if (cmd.startsWith("SET_SC_OPEN_MIS:")) {
            String rest = cmd.substring("SET_SC_OPEN_MIS:".length());
            int sep = rest.indexOf(':');
            if (sep > 0) {
                DoctrineDivisionType dt = DoctrineDivisionType.valueOf(rest.substring(0, sep));
                StrikeCraftMissionType mis = StrikeCraftMissionType.valueOf(rest.substring(sep + 1));
                PermanentDivisionManager.updateDivisionTypeStrikeCraftMission(dt, true, mis);
                expandedDropdownKey = null;
                rebuildContent();
            }
            return;
        }
        if (cmd.startsWith("SET_SC_MAIN_MIS:")) {
            String rest = cmd.substring("SET_SC_MAIN_MIS:".length());
            int sep = rest.indexOf(':');
            if (sep > 0) {
                DoctrineDivisionType dt = DoctrineDivisionType.valueOf(rest.substring(0, sep));
                StrikeCraftMissionType mis = StrikeCraftMissionType.valueOf(rest.substring(sep + 1));
                PermanentDivisionManager.updateDivisionTypeStrikeCraftMission(dt, false, mis);
                expandedDropdownKey = null;
                rebuildContent();
            }
            return;
        }
        if (cmd.startsWith("SET_MIN:")) {
            String rest = cmd.substring("SET_MIN:".length());
            int sep = rest.indexOf(':');
            if (sep > 0) {
                String catStr = rest.substring(0, sep);
                int val = Integer.parseInt(rest.substring(sep + 1));
                DoctrineHullCategory cat = DoctrineHullCategory.valueOf(catStr);
                PermanentDivisionManager.updateFleetDoctrineLimit(cat, true, val);
                rebuildContent();
            }
            return;
        }
        if (cmd.startsWith("SET_MAX:")) {
            String rest = cmd.substring("SET_MAX:".length());
            int sep = rest.indexOf(':');
            if (sep > 0) {
                String catStr = rest.substring(0, sep);
                int val = Integer.parseInt(rest.substring(sep + 1));
                DoctrineHullCategory cat = DoctrineHullCategory.valueOf(catStr);
                PermanentDivisionManager.updateFleetDoctrineLimit(cat, false, val);
                rebuildContent();
            }
        }
    }

    @Override
    public void processInput(List<InputEventAPI> events) {
        if (closed || events == null) return;
        for (InputEventAPI event : events) {
            if (event.isConsumed()) continue;
            if (event.isKeyDownEvent() && event.getEventValue() == Keyboard.KEY_ESCAPE) {
                event.consume();
                close();
                return;
            }
            if (event.isLMBDownEvent()) {
                float ex = event.getX();
                float ey = event.getY();
                if (!isPointOverAnyRegisteredButton(ex, ey)) {
                    for (DivisionUiWidgets.OtcPennantBox box : otcPennantBoxes) {
                        if (box != null && box.contains(ex, ey) && DivisionUiWidgets.isPanelVisibleOnScreen(box.hostPanel)) {
                            event.consume();
                            try {
                                Global.getSoundPlayer().playUISound("ui_button_pressed", 1f, 1f);
                            } catch (Throwable ignored) {
                            }
                            handleAction("SET_OTC_AUTH:" + box.authority.name());
                            return;
                        }
                    }
                    for (DivisionUiWidgets.OperationalTemplateBox tplBox : opTemplateBoxes) {
                        if (tplBox != null && tplBox.contains(ex, ey) && DivisionUiWidgets.isPanelVisibleOnScreen(tplBox.hostPanel)) {
                            event.consume();
                            try {
                                Global.getSoundPlayer().playUISound("ui_button_pressed", 1f, 1f);
                            } catch (Throwable ignored) {
                            }
                            handleAction("SET_OP_TEMPLATE:" + tplBox.template.name());
                            return;
                        }
                    }
                }
            }
            if (!event.isMouseUpEvent()) {
                event.consume();
            }
        }
    }

    private boolean isPointOverAnyRegisteredButton(float x, float y) {
        for (ButtonAPI btn : activeButtons.keySet()) {
            if (btn != null && DivisionUiWidgets.isPointInsideComponent(x, y, btn)) {
                return true;
            }
        }
        for (ButtonAPI cb : activeCheckboxes.keySet()) {
            if (cb != null && DivisionUiWidgets.isPointInsideComponent(x, y, cb)) {
                return true;
            }
        }
        return false;
    }

    private final DivisionUiWidgets.ButtonRegistrar buttonRegistrar = new DivisionUiWidgets.ButtonRegistrar() {
        @Override
        public ButtonAPI register(ButtonAPI button, String actionId) {
            return registerButton(button, actionId);
        }
    };

    private final DivisionUiWidgets.ButtonPressRelay buttonPressRelay = new DivisionUiWidgets.ButtonPressRelay() {
        @Override
        public void onButtonPressed(Object buttonId) {
            FleetDoctrineDialog.this.buttonPressed(buttonId);
        }
    };

    private void addDivisionSetpieceAttackRow(
            TooltipMakerAPI body,
            float rowWidth,
            String labelText,
            DivisionSetpieceAttack current,
            String actionPrefix,
            Color baseColor,
            Color darkColor,
            Color activeValueColor,
            Color gray) {
        DivisionSetpieceAttack[] opts = DivisionSetpieceAttack.values();
        String[] labels = new String[opts.length];
        String[] acts = new String[opts.length];
        int sel = 0;
        for (int i = 0; i < opts.length; i++) {
            labels[i] = opts[i].shortName;
            acts[i] = actionPrefix + opts[i].name();
            if (opts[i] == current) sel = i;
        }
        DivisionUiWidgets.addOptionStripRow(
                body, rowWidth, 28f, subPanelPlugin, buttonRegistrar,
                labelText, current.shortName, baseColor, 6f, 5f, CONTROL_COL_X,
                labels, acts, sel, 58f, 22f, 62f, baseColor, darkColor, activeValueColor,
                null, true, 0f, activeValueColor, current.summary, gray, 5f);
    }

    private void addShipSkillCoordinationRow(
            TooltipMakerAPI body,
            float rowWidth,
            String labelText,
            ShipSkillCoordinationMode currentCoord,
            String actionPrefix,
            Color baseColor,
            Color darkColor,
            Color activeValueColor,
            Color gray) {
        ShipSkillCoordinationMode[] opts = ShipSkillCoordinationMode.values();
        String[] labels = new String[opts.length];
        String[] acts = new String[opts.length];
        int sel = 0;
        for (int i = 0; i < opts.length; i++) {
            labels[i] = opts[i].displayName;
            acts[i] = actionPrefix + opts[i].name();
            if (opts[i] == currentCoord) sel = i;
        }
        DivisionUiWidgets.addOptionStripRow(
                body, rowWidth, 28f, subPanelPlugin, buttonRegistrar,
                labelText, labelText, activeValueColor, 6f, 5f, CONTROL_COL_X,
                labels, acts, sel, 116f, 22f, 122f, baseColor, darkColor, activeValueColor,
                null, true, 0f, activeValueColor,
                currentCoord != null ? currentCoord.summary : null, gray, 6f);
    }

    private void addRammingOptionsToggleRow(
            TooltipMakerAPI body,
            float rowWidth,
            DoctrineDivisionType dt,
            boolean expanded,
            DivisionRammingMode currRamMode,
            DivisionRammingTargetScope currRamScope,
            int currRamSlots,
            Color baseColor,
            Color darkColor,
            Color highlight,
            Color positive,
            Color gray) {

        CustomPanelAPI rowPanel = Global.getSettings().createCustom(rowWidth, 28f, subPanelPlugin);
        TooltipMakerAPI rowUi = rowPanel.createUIElement(rowWidth, 28f, false);

        LabelAPI ramOptLbl = rowUi.addPara("Ramming Options:", 0f, baseColor);
        float ramLblBot = DivisionUiWidgets.wrapLabelInPlace(ramOptLbl, CONTROL_COL_X - 14f, 6f, 5f);
        DivisionUiWidgets.attachRowLabelTooltip(rowUi, (UIComponentAPI) ramOptLbl, "Ramming Options:");

        String toggleAct = "TOGGLE_RAMMING_OPTS:" + dt.name();
        String btnText = (expanded ? "[^] " : "[v] ") + "Ramming Options";
        ButtonAPI bToggle = registerButton(
                rowUi.addButton(
                        btnText,
                        toggleAct,
                        expanded ? highlight : (currRamMode != DivisionRammingMode.OFF ? positive : baseColor),
                        darkColor,
                        Alignment.LMID,
                        CutStyle.TL_BR,
                        204f,
                        22f,
                        0f),
                toggleAct);
        if (expanded || currRamMode != DivisionRammingMode.OFF) {
            bToggle.highlight();
        }
        bToggle.getPosition().inTL(CONTROL_COL_X, 3f);

        String summary = (currRamMode == DivisionRammingMode.OFF)
                ? "Off (Auto-enabled when auto-assigner detects ram-capable ships in a division)"
                : String.format(
                        Locale.ROOT,
                        "%s  |  %s  |  Max Slots: %d",
                        currRamMode.displayName,
                        currRamScope.displayName,
                        currRamSlots);
        LabelAPI ramSumLbl = rowUi.addPara(summary, 0f, currRamMode != DivisionRammingMode.OFF ? positive : gray);
        float ramSumBot = DivisionUiWidgets.wrapLabelInPlace(
                ramSumLbl, rowWidth - (CONTROL_COL_X + 216f) - 8f, CONTROL_COL_X + 216f, 5f);

        DivisionUiWidgets.resizeRowToFit(rowPanel, rowUi, rowWidth, Math.max(28f, Math.max(ramLblBot, ramSumBot) + 4f));
        rowPanel.addUIElement(rowUi).inTL(0f, 0f);
        body.addCustom(rowPanel, 2f);
    }

    private void addRammingModeRow(
            TooltipMakerAPI body,
            float rowWidth,
            String labelText,
            DivisionRammingMode currentMode,
            String actionPrefix,
            Color baseColor,
            Color darkColor,
            Color activeValueColor,
            Color gray) {
        DivisionRammingMode[] opts = DivisionRammingMode.values();
        String[] labels = new String[opts.length];
        String[] acts = new String[opts.length];
        int sel = 0;
        for (int i = 0; i < opts.length; i++) {
            labels[i] = opts[i].shortName;
            acts[i] = actionPrefix + opts[i].name();
            if (opts[i] == currentMode) sel = i;
        }
        DivisionUiWidgets.addOptionStripRow(
                body, rowWidth, 28f, subPanelPlugin, buttonRegistrar,
                labelText, labelText, activeValueColor, 6f, 5f, CONTROL_COL_X,
                labels, acts, sel, 76f, 22f, 80f, baseColor, darkColor, activeValueColor,
                null, true, 0f, activeValueColor,
                currentMode != null ? currentMode.summary : null, gray, 6f);
    }

    private void addRammingTargetScopeRow(
            TooltipMakerAPI body,
            float rowWidth,
            String labelText,
            DivisionRammingTargetScope currentScope,
            String actionPrefix,
            Color baseColor,
            Color darkColor,
            Color activeValueColor,
            Color gray) {
        DivisionRammingTargetScope[] opts = DivisionRammingTargetScope.values();
        String[] labels = new String[opts.length];
        String[] acts = new String[opts.length];
        int sel = 0;
        for (int i = 0; i < opts.length; i++) {
            labels[i] = opts[i].displayName;
            acts[i] = actionPrefix + opts[i].name();
            if (opts[i] == currentScope) sel = i;
        }
        DivisionUiWidgets.addOptionStripRow(
                body, rowWidth, 28f, subPanelPlugin, buttonRegistrar,
                labelText, labelText, activeValueColor, 6f, 5f, CONTROL_COL_X,
                labels, acts, sel, 116f, 22f, 122f, baseColor, darkColor, activeValueColor,
                null, true, 0f, activeValueColor,
                currentScope != null ? currentScope.summary : null, gray, 6f);
    }

    private void addPreferredSpaceRow(
            TooltipMakerAPI body,
            float rowWidth,
            String labelText,
            LineStation currentSpace,
            String actionPrefix,
            Color baseColor,
            Color darkColor,
            Color activeValueColor) {
        LineStation[] opts = LineStation.values();
        String[] labels = new String[opts.length];
        String[] acts = new String[opts.length];
        int sel = 0;
        for (int i = 0; i < opts.length; i++) {
            labels[i] = opts[i].displayName;
            acts[i] = actionPrefix + opts[i].name();
            if (opts[i] == currentSpace) sel = i;
        }
        DivisionUiWidgets.addOptionStripRow(
                body, rowWidth, 28f, subPanelPlugin, buttonRegistrar,
                labelText, labelText, activeValueColor, 6f, 5f, CONTROL_COL_X,
                labels, acts, sel, 110f, 22f, 118f, baseColor, darkColor, activeValueColor,
                null, true, 0f, activeValueColor, null, null, 5f);
    }

    private void addMovementStickinessRow(
            TooltipMakerAPI body,
            float rowWidth,
            String labelText,
            DivisionMovementStickiness currentStickiness,
            String actionPrefix,
            Color baseColor,
            Color darkColor,
            Color activeValueColor,
            Color gray) {
        DivisionMovementStickiness[] opts = DivisionMovementStickiness.values();
        String[] labels = new String[opts.length];
        String[] acts = new String[opts.length];
        int sel = 0;
        for (int i = 0; i < opts.length; i++) {
            labels[i] = opts[i].displayName;
            acts[i] = actionPrefix + opts[i].name();
            if (opts[i] == currentStickiness) sel = i;
        }
        DivisionUiWidgets.addOptionStripRow(
                body, rowWidth, 28f, subPanelPlugin, buttonRegistrar,
                labelText, labelText, activeValueColor, 6f, 5f, CONTROL_COL_X,
                labels, acts, sel, 74f, 22f, 80f, baseColor, darkColor, activeValueColor,
                null, true, 0f, activeValueColor,
                currentStickiness != null ? currentStickiness.summary : null, gray, 6f);
    }

    private void addEngineTelegraphRow(
            TooltipMakerAPI body,
            float rowWidth,
            String labelText,
            DivisionEngineTelegraph currentTelegraph,
            String actionPrefix,
            Color baseColor,
            Color darkColor,
            Color activeValueColor,
            Color gray) {
        DivisionEngineTelegraph[] opts = DivisionEngineTelegraph.values();
        String[] labels = new String[opts.length];
        String[] acts = new String[opts.length];
        int sel = 0;
        for (int i = 0; i < opts.length; i++) {
            labels[i] = opts[i].shortName;
            acts[i] = actionPrefix + opts[i].name();
            if (opts[i] == currentTelegraph) sel = i;
        }
        DivisionUiWidgets.addOptionStripRow(
                body, rowWidth, 28f, subPanelPlugin, buttonRegistrar,
                labelText, labelText, activeValueColor, 6f, 5f, CONTROL_COL_X,
                labels, acts, sel, 56f, 22f, 60f, baseColor, darkColor, activeValueColor,
                null, true, 0f, activeValueColor,
                currentTelegraph != null ? currentTelegraph.summary : null, gray, 6f);
    }

    private void addCarrierOptionsToggleRow(
            TooltipMakerAPI body,
            float rowWidth,
            DoctrineDivisionType dt,
            boolean expanded,
            StrikeCraftMissionType currScOpenMis,
            StrikeCraftMissionType currScMainMis,
            VoidstrikeTargetObservance currVsObs,
            VoidstrikeCoordinationMode currVsCoord,
            SquadronFormation currFtrFm,
            SquadronFormation currFtrVsFm,
            SquadronFormation currBmbFm,
            SquadronFormation currBmbVsFm,
            int currVsDepth,
            int currVsWidth,
            Color baseColor,
            Color darkColor,
            Color highlight,
            Color positive,
            Color gray) {

        CustomPanelAPI rowPanel = Global.getSettings().createCustom(rowWidth, 28f, subPanelPlugin);
        TooltipMakerAPI rowUi = rowPanel.createUIElement(rowWidth, 28f, false);

        LabelAPI carOptLbl = rowUi.addPara("Strike Craft Options:", 0f, baseColor);
        float carLblBot = DivisionUiWidgets.wrapLabelInPlace(carOptLbl, CONTROL_COL_X - 14f, 6f, 5f);
        DivisionUiWidgets.attachRowLabelTooltip(rowUi, (UIComponentAPI) carOptLbl, "Strike Craft Options:");

        String toggleAct = "TOGGLE_CARRIER_OPTS:" + dt.name();
        String btnText = (expanded ? "[^] " : "[v] ") + "Strike Craft Options";
        ButtonAPI bToggle = registerButton(
                rowUi.addButton(
                        btnText,
                        toggleAct,
                        expanded ? highlight : positive,
                        darkColor,
                        Alignment.LMID,
                        CutStyle.TL_BR,
                        204f,
                        22f,
                        0f),
                toggleAct);
        if (expanded) {
            bToggle.highlight();
        }
        bToggle.getPosition().inTL(CONTROL_COL_X, 3f);

        FleetDoctrineConfig docNow = PermanentDivisionManager.getFleetDoctrine();
        String biasSummary = docNow.getVoidstrikeTargetingBias(dt).shortName
                + (docNow.isVoidstrikeFocusCarriers(dt) ? " (+Carriers)" : "");
        String scMisSummary = (currScOpenMis == currScMainMis)
                ? currScOpenMis.shortName
                : (currScOpenMis.shortName + " -> " + currScMainMis.shortName);
        String summary = String.format(
                Locale.ROOT,
                "Missions: %s  |  Bias: %s  |  Voidstrike: %s / %s  |  %dx%d  |  Ftr: %s/%s  |  Bmb: %s/%s",
                scMisSummary,
                biasSummary,
                currVsObs.displayName,
                currVsCoord.displayName,
                currVsDepth,
                currVsWidth,
                currFtrFm.shortName,
                currFtrVsFm.shortName,
                currBmbFm.shortName,
                currBmbVsFm.shortName);
        LabelAPI carSumLbl = rowUi.addPara(summary, 0f, expanded ? highlight : gray);
        float carSumBot = DivisionUiWidgets.wrapLabelInPlace(
                carSumLbl, rowWidth - (CONTROL_COL_X + 216f) - 8f, CONTROL_COL_X + 216f, 5f);

        DivisionUiWidgets.resizeRowToFit(rowPanel, rowUi, rowWidth, Math.max(28f, Math.max(carLblBot, carSumBot) + 4f));
        rowPanel.addUIElement(rowUi).inTL(0f, 0f);
        body.addCustom(rowPanel, 2f);
    }

    private void addVoidstrikeTargetingBiasRow(
            TooltipMakerAPI body,
            float rowWidth,
            String labelText,
            VoidstrikeTargetingBias currentBias,
            String actionPrefix,
            Color baseColor,
            Color darkColor,
            Color activeValueColor,
            Color gray) {
        VoidstrikeTargetingBias[] opts = VoidstrikeTargetingBias.values();
        String[] labels = new String[opts.length];
        String[] acts = new String[opts.length];
        int sel = 0;
        for (int i = 0; i < opts.length; i++) {
            labels[i] = opts[i].displayName;
            acts[i] = actionPrefix + opts[i].name();
            if (opts[i] == currentBias) sel = i;
        }
        DivisionUiWidgets.addOptionStripRow(
                body, rowWidth, 28f, subPanelPlugin, buttonRegistrar,
                labelText, labelText, activeValueColor, 6f, 5f, CONTROL_COL_X,
                labels, acts, sel, 136f, 22f, 142f, baseColor, darkColor, activeValueColor,
                null, true, 0f, activeValueColor,
                currentBias != null ? currentBias.summary : null, gray, 6f);
    }

    private void addStrikeCraftCapReserveRow(
            TooltipMakerAPI body,
            float rowWidth,
            String labelText,
            PermanentDivisionManager.StrikeCraftCapReserve currentReserve,
            String actionPrefix,
            Color baseColor,
            Color darkColor,
            Color activeValueColor,
            Color gray) {
        PermanentDivisionManager.StrikeCraftCapReserve[] opts =
                PermanentDivisionManager.StrikeCraftCapReserve.values();
        String[] labels = new String[opts.length];
        String[] acts = new String[opts.length];
        int sel = 0;
        for (int i = 0; i < opts.length; i++) {
            labels[i] = opts[i].displayName;
            acts[i] = actionPrefix + opts[i].name();
            if (opts[i] == currentReserve) sel = i;
        }
        DivisionUiWidgets.addOptionStripRow(
                body, rowWidth, 28f, subPanelPlugin, buttonRegistrar,
                labelText, labelText, activeValueColor, 6f, 5f, CONTROL_COL_X,
                labels, acts, sel, 98f, 22f, 104f, baseColor, darkColor, activeValueColor,
                null, true, 0f, activeValueColor,
                currentReserve != null ? currentReserve.summary : null, gray, 6f);
    }

    private void addVoidstrikeFocusCarriersRow(
            TooltipMakerAPI body,
            float rowWidth,
            boolean focusCarriers,
            String toggleActionId,
            Color baseColor,
            Color highlight,
            Color positive,
            Color gray) {
        CustomPanelAPI rowPanel = Global.getSettings().createCustom(rowWidth, 28f, subPanelPlugin);
        TooltipMakerAPI rowUi = rowPanel.createUIElement(rowWidth, 28f, false);
        String labelText = "Carrier Priority: " + (focusCarriers ? "Focus On" : "Standard");
        LabelAPI rowLbl = rowUi.addPara(labelText, 0f, focusCarriers ? positive : baseColor, labelText);
        float rowLblBot = DivisionUiWidgets.wrapLabelInPlace(rowLbl, CONTROL_COL_X - 14f, 6f, 5f);
        DivisionUiWidgets.attachRowLabelTooltip(rowUi, (UIComponentAPI) rowLbl, labelText);

        ButtonAPI cb = registerCheckbox(
                rowUi.addCheckbox(
                        180f,
                        22f,
                        "Focus on Carriers",
                        (Object) toggleActionId,
                        Fonts.DEFAULT_SMALL,
                        focusCarriers ? highlight : baseColor,
                        ButtonAPI.UICheckboxSize.SMALL,
                        0f),
                toggleActionId,
                focusCarriers);
        cb.getPosition().inTL(CONTROL_COL_X, 3f);

        LabelAPI sumLbl = rowUi.addPara(
                "Prioritize enemy Carrier divisions and carrier hulls within target bias.",
                0f,
                gray);
        float sumBot = DivisionUiWidgets.wrapLabelInPlace(
                sumLbl, rowWidth - (CONTROL_COL_X + 194f) - 8f, CONTROL_COL_X + 194f, 6f);
        DivisionUiWidgets.attachRowLabelTooltip(rowUi, (UIComponentAPI) sumLbl, labelText);

        DivisionUiWidgets.resizeRowToFit(rowPanel, rowUi, rowWidth, Math.max(28f, Math.max(rowLblBot, sumBot) + 4f));
        rowPanel.addUIElement(rowUi).inTL(0f, 0f);
        body.addCustom(rowPanel, 2f);
    }

    private void addVoidstrikeObservanceRow(
            TooltipMakerAPI body,
            float rowWidth,
            String labelText,
            VoidstrikeTargetObservance currentObs,
            String actionPrefix,
            Color baseColor,
            Color darkColor,
            Color activeValueColor,
            Color gray) {
        VoidstrikeTargetObservance[] opts = VoidstrikeTargetObservance.values();
        String[] labels = new String[opts.length];
        String[] acts = new String[opts.length];
        int sel = 0;
        for (int i = 0; i < opts.length; i++) {
            labels[i] = opts[i].displayName;
            acts[i] = actionPrefix + opts[i].name();
            if (opts[i] == currentObs) sel = i;
        }
        DivisionUiWidgets.addOptionStripRow(
                body, rowWidth, 28f, subPanelPlugin, buttonRegistrar,
                labelText, labelText, activeValueColor, 6f, 5f, CONTROL_COL_X,
                labels, acts, sel, 84f, 22f, 90f, baseColor, darkColor, activeValueColor,
                null, true, 0f, activeValueColor,
                currentObs != null ? currentObs.summary : null, gray, 6f);
    }

    private void addVoidstrikeCoordinationRow(
            TooltipMakerAPI body,
            float rowWidth,
            String labelText,
            VoidstrikeCoordinationMode currentCoord,
            String actionPrefix,
            Color baseColor,
            Color darkColor,
            Color activeValueColor,
            Color gray) {
        VoidstrikeCoordinationMode[] opts = VoidstrikeCoordinationMode.values();
        String[] labels = new String[opts.length];
        String[] acts = new String[opts.length];
        int sel = 0;
        for (int i = 0; i < opts.length; i++) {
            labels[i] = opts[i].displayName;
            acts[i] = actionPrefix + opts[i].name();
            if (opts[i] == currentCoord) sel = i;
        }
        DivisionUiWidgets.addOptionStripRow(
                body, rowWidth, 28f, subPanelPlugin, buttonRegistrar,
                labelText, labelText, activeValueColor, 6f, 5f, CONTROL_COL_X,
                labels, acts, sel, 116f, 22f, 122f, baseColor, darkColor, activeValueColor,
                null, true, 0f, activeValueColor,
                currentCoord != null ? currentCoord.summary : null, gray, 6f);
    }

    private void addVoidstrikeAttackGeometryRow(
            TooltipMakerAPI body,
            float rowWidth,
            String labelText,
            VoidstrikeAttackGeometry currentGeom,
            String actionPrefix,
            Color baseColor,
            Color darkColor,
            Color activeValueColor,
            Color gray) {
        VoidstrikeAttackGeometry[] opts = VoidstrikeAttackGeometry.values();
        String[] labels = new String[opts.length];
        String[] acts = new String[opts.length];
        int sel = 0;
        for (int i = 0; i < opts.length; i++) {
            labels[i] = opts[i].displayName;
            acts[i] = actionPrefix + opts[i].name();
            if (opts[i] == currentGeom) sel = i;
        }
        DivisionUiWidgets.addOptionStripRow(
                body, rowWidth, 28f, subPanelPlugin, buttonRegistrar,
                labelText, labelText, activeValueColor, 6f, 5f, CONTROL_COL_X,
                labels, acts, sel, 94f, 22f, 100f, baseColor, darkColor, activeValueColor,
                null, true, 0f, activeValueColor,
                currentGeom != null ? currentGeom.summary : null, gray, 6f);
    }

    private void addVoidstrikeSplitModeRow(
            TooltipMakerAPI body,
            float rowWidth,
            String labelText,
            VoidstrikeSplitMode currentSplit,
            String actionPrefix,
            Color baseColor,
            Color darkColor,
            Color activeValueColor,
            Color gray) {
        VoidstrikeSplitMode[] opts = VoidstrikeSplitMode.values();
        String[] labels = new String[opts.length];
        String[] acts = new String[opts.length];
        int sel = 0;
        for (int i = 0; i < opts.length; i++) {
            labels[i] = opts[i].displayName;
            acts[i] = actionPrefix + opts[i].name();
            if (opts[i] == currentSplit) sel = i;
        }
        DivisionUiWidgets.addOptionStripRow(
                body, rowWidth, 28f, subPanelPlugin, buttonRegistrar,
                labelText, labelText, activeValueColor, 6f, 5f, CONTROL_COL_X,
                labels, acts, sel, 94f, 22f, 100f, baseColor, darkColor, activeValueColor,
                null, true, 0f, activeValueColor,
                currentSplit != null ? currentSplit.summary : null, gray, 6f);
    }

    private void addVoidstrikeGunneryModeRow(
            TooltipMakerAPI body,
            float rowWidth,
            String labelText,
            VoidstrikeGunneryMode currentGun,
            String actionPrefix,
            Color baseColor,
            Color darkColor,
            Color activeValueColor,
            Color gray) {
        VoidstrikeGunneryMode[] opts = VoidstrikeGunneryMode.values();
        String[] labels = new String[opts.length];
        String[] acts = new String[opts.length];
        int sel = 0;
        for (int i = 0; i < opts.length; i++) {
            labels[i] = opts[i].displayName;
            acts[i] = actionPrefix + opts[i].name();
            if (opts[i] == currentGun) sel = i;
        }
        DivisionUiWidgets.addOptionStripRow(
                body, rowWidth, 28f, subPanelPlugin, buttonRegistrar,
                labelText, labelText, activeValueColor, 6f, 5f, CONTROL_COL_X,
                labels, acts, sel, 102f, 22f, 108f, baseColor, darkColor, activeValueColor,
                null, true, 0f, activeValueColor,
                currentGun != null ? currentGun.summary : null, gray, 6f);
    }

    private void addVoidstrikeAoaCorrectionRow(
            TooltipMakerAPI body,
            float rowWidth,
            String labelText,
            VoidstrikeAoaCorrection currentAoa,
            String actionPrefix,
            Color baseColor,
            Color darkColor,
            Color activeValueColor,
            Color gray) {
        VoidstrikeAoaCorrection[] opts = VoidstrikeAoaCorrection.values();
        String[] labels = new String[opts.length];
        String[] acts = new String[opts.length];
        int sel = 0;
        for (int i = 0; i < opts.length; i++) {
            labels[i] = opts[i].displayName;
            acts[i] = actionPrefix + opts[i].name();
            if (opts[i] == currentAoa) sel = i;
        }
        DivisionUiWidgets.addOptionStripRow(
                body, rowWidth, 28f, subPanelPlugin, buttonRegistrar,
                labelText, labelText, activeValueColor, 6f, 5f, CONTROL_COL_X,
                labels, acts, sel, 94f, 22f, 100f, baseColor, darkColor, activeValueColor,
                null, true, 0f, activeValueColor,
                currentAoa != null ? currentAoa.summary : null, gray, 6f);
    }

    private void addVoidstrikeDepthRow(
            TooltipMakerAPI body,
            float rowWidth,
            String labelText,
            int currentValue,
            String actionPrefix,
            Color baseColor,
            Color darkColor,
            Color activeValueColor) {
        DivisionUiWidgets.addVoidstrikeDepthRow(
                body, rowWidth, 28f, CONTROL_COL_X, subPanelPlugin, buttonRegistrar,
                labelText, activeValueColor, 6f, 5f, currentValue, actionPrefix,
                true, false, false, 40f, 22f, 46f, baseColor, darkColor, activeValueColor, activeValueColor);
    }

    private void addSquadronFormationRow(
            TooltipMakerAPI body,
            float rowWidth,
            String labelText,
            SquadronFormation currentFormation,
            SquadronFormation[] options,
            String actionPrefix,
            Color baseColor,
            Color darkColor,
            Color activeValueColor) {
        DivisionUiWidgets.addSquadronFormationRow(
                body, rowWidth, CONTROL_COL_X, buttonRegistrar, buttonPressRelay,
                labelText, currentFormation, options, actionPrefix,
                false, false, false, baseColor, darkColor, activeValueColor, activeValueColor);
    }

    private void addMissionDropdownRow(
            TooltipMakerAPI body,
            float rowWidth,
            String labelText,
            String dropdownKey,
            DivisionMissionType currentMission,
            DivisionMissionType[] primaryOptions,
            String selectActionPrefix,
            Color baseColor,
            Color darkColor,
            Color activeValueColor,
            Color gray) {
        DivisionUiWidgets.addMissionDropdownRow(
                body, rowWidth, CONTROL_COL_X, subPanelPlugin, buttonRegistrar,
                labelText, dropdownKey, expandedDropdownKey, currentMission, primaryOptions,
                false, false, false, false, selectActionPrefix,
                baseColor, darkColor, activeValueColor, gray);
    }

    private void addStrikeCraftMissionDropdownRow(
            TooltipMakerAPI body,
            float rowWidth,
            String labelText,
            String dropdownKey,
            StrikeCraftMissionType currentMission,
            String selectActionPrefix,
            Color baseColor,
            Color darkColor,
            Color activeValueColor,
            Color gray) {
        DivisionUiWidgets.addStrikeCraftMissionDropdownRow(
                body, rowWidth, CONTROL_COL_X, subPanelPlugin, buttonRegistrar,
                labelText, dropdownKey, expandedDropdownKey, currentMission,
                false, false, selectActionPrefix,
                baseColor, darkColor, activeValueColor, gray);
    }

    @Override
    public void renderBelow(float alphaMult) {
        if (closed || contentContainer == null) return;
        DivisionUiWidgets.renderModalDialogBackdrop(
                contentContainer, 0.02f, 0.03f, 0.05f, 0.78f, 0.05f, 0.08f, 0.12f, 0.88f, alphaMult);
    }
}
