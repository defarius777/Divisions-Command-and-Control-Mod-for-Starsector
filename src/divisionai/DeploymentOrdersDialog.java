package divisionai;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.campaign.BaseCustomUIPanelPlugin;
import com.fs.starfarer.api.combat.CombatEngineAPI;
import com.fs.starfarer.api.fleet.FleetMemberAPI;
import com.fs.starfarer.api.ui.*;
import divisionai.DivisionModel.BattleGroupState;
import divisionai.EncounterOrders.Order;
import divisionai.PermanentDivisionManager.*;
import java.awt.Color;
import java.util.*;
import org.lwjgl.opengl.GL11;

/** Uses the same reserve-grid modal slot and input polling as Conduct of Battle. */
final class DeploymentOrdersDialog {
    private static final String[] FIELDS = {"Opening mission", "Main mission", "Line station", "Formation",
            "Strike craft: opening", "Strike craft: main"};
    private final List<PermanentDivisionSpec> divisions = new ArrayList<>();
    private final Set<String> flightDecks = new HashSet<>();
    private final Map<String, Order> drafts = new LinkedHashMap<>();
    private final CombatEngineAPI engine;
    private final BattleGroupState group;
    private final EncounterOrders orders;
    private final FleetDoctrineConfig doctrine = PermanentDivisionManager.getFleetDoctrine();
    private final Map<ButtonAPI, Runnable> actions = new LinkedHashMap<>();
    private final ButtonAPI[] prev = new ButtonAPI[6], next = new ButtonAPI[6];
    private final LabelAPI[] defaults = new LabelAPI[6], values = new LabelAPI[6];
    private final Color blue = DeploymentBriefingWings.playerBlue(), text = new Color(211, 229, 243);
    private int index;
    private CustomPanelAPI panel;
    private TooltipMakerAPI bar;
    private LabelAPI title, status;
    private ButtonAPI reset, apply;
    private Runnable close;

    DeploymentOrdersDialog(CombatEngineAPI engine, BattleGroupState group,
            List<FleetMemberAPI> deployed, List<FleetMemberAPI> reserves) {
        this.engine = engine;
        this.group = group;
        orders = group.deploymentOrders;
        orders.observe(engine);
        Set<String> available = new HashSet<>();
        for (FleetMemberAPI m : deployed) orders.observe(m);
        for (FleetMemberAPI m : reserves) {
            if (m == null || m.isAlly() || m.isFighterWing()) continue;
            available.add(m.getId());
            if (m.getHullSpec() != null && DeploymentBriefingWings.countMemberFighterBays(m, m.getHullSpec()) > 0) flightDecks.add(m.getId());
        }
        for (PermanentDivisionSpec spec : PermanentDivisionManager.getNonEmptyPermanentDivisions()) {
            if (spec.archetype == DivisionModel.DivisionArchetype.SERVICE_GROUP
                    || Collections.disjoint(available, spec.memberIds)) continue;
            divisions.add(spec);
        }
        for (int i = 0; i < divisions.size(); i++) if (orders.editable(divisions.get(i))) { index = i; break; }
    }

    CustomPanelAPI create(DivisionDeploymentDialogOrganizer host, UIPanelAPI parent, Object grid, float w, float h) {
        close = () -> host.closeFightingStyleWindow(parent, grid);
        panel = Global.getSettings().createCustom(w, h, new BaseCustomUIPanelPlugin() {
            @Override public void advance(float amount) { poll(host); }
            @Override public void buttonPressed(Object id) { poll(host); }
            @Override public void renderBelow(float alpha) {
                PositionAPI p = panel.getPosition();
                GL11.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
                GL11.glDisable(GL11.GL_TEXTURE_2D);
                GL11.glEnable(GL11.GL_BLEND);
                GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
                GL11.glColor4f(0.02f, 0.05f, 0.09f, 0.98f * alpha);
                GL11.glRectf(p.getX(), p.getY(), p.getX()+p.getWidth(), p.getY()+p.getHeight());
                GL11.glPopAttrib();
            }
        });
        bar = panel.createUIElement(w, h, false);
        title = label("", 66, 11, w-132, blue.brighter());
        button("<", "Previous division", 12, 8, 44, () -> move(-1)).setEnabled(divisions.size() > 1);
        button(">", "Next division", w-56, 8, 44, () -> move(1)).setEnabled(divisions.size() > 1);
        status = label("", 14, 39, w-28, text);
        float x = Math.round(w * 0.27f), y = Math.round(w * 0.58f);
        label("ORDERS", 14, 66, x-18, blue);
        label("CAMPAIGN", x, 66, y-x-8, blue);
        label("THIS ENCOUNTER", y+36, 66, w-y-86, blue);
        float pitch = Math.min(42f, (h-142f)/6f);
        for (int i = 0; i < 6; i++) {
            final int row = i;
            float top = 89f + i*pitch;
            label(FIELDS[i], 14, top+3, x-18, text);
            defaults[i] = label("", x, top+3, y-x-8, new Color(153,185,211));
            values[i] = label("", y+36, top+3, w-y-86, text);
            prev[i] = button("<", "Previous " + FIELDS[i], y, top, 28, () -> change(row,-1));
            next[i] = button(">", "Next " + FIELDS[i], w-40, top, 28, () -> change(row,1));
        }
        reset = button("Campaign Orders", "Restore this division's saved orders", 12, h-34, 150, () -> {
            drafts.put(divisions.get(index).id, new Order()); refresh();
        });
        button("Cancel", "Discard all edits", w-240, h-34, 100, () -> close.run());
        apply = button("Apply Orders", "Apply all edited divisions", w-132, h-34, 120, this::commit);
        bar.setHeightSoFar(h);
        panel.addUIElement(bar).inTL(0,0);
        host.setActiveFightingStylePollHook(() -> poll(host));
        refresh();
        return panel;
    }
    private LabelAPI label(String s, float x, float y, float w, Color color) {
        LabelAPI label = Global.getSettings().createLabel(s, Fonts.GROUP_NUM_FONT);
        label.setColor(color);
        panel.addComponent((UIComponentAPI) label).setSize(w,18).inTL(x,y);
        return label;
    }
    private static void fit(LabelAPI label, String s) {
        label.setText(CampaignFleetTooltipOrganizer.fitSingleLineToWidth(s, label, label.getPosition().getWidth()-2));
    }
    private ButtonAPI button(String s, String action, float x, float y, float w, Runnable handler) {
        ButtonAPI b = bar.addButton(s, action, blue, new Color(24,42,60), Alignment.MID, CutStyle.ALL, w,22f,0f);
        b.getPosition().inTL(x,y);
        DivisionUiWidgets.addTooltip(bar,b,action,"Changes apply only to this encounter. Breaking off restores campaign orders.");
        actions.put(b,handler);
        return b;
    }
    private void poll(DivisionDeploymentDialogOrganizer host) {
        if (host.getActiveFightingStylePanel() != panel) return;
        for (Map.Entry<ButtonAPI,Runnable> e : actions.entrySet()) if (e.getKey().isChecked()) {
            e.getKey().setChecked(false);
            if (e.getKey().isEnabled()) {
                DivisionDeploymentDialogOrganizer.playDeploymentButtonSound();
                e.getValue().run();
            }
            return;
        }
    }
    private void move(int delta) {
        index = Math.floorMod(index+delta, divisions.size());
        refresh();
    }
    private void commit() {
        orders.observe(engine);
        for (PermanentDivisionSpec spec : divisions) {
            if (drafts.containsKey(spec.id) && !orders.editable(spec)) {
                drafts.remove(spec.id);
                index = divisions.indexOf(spec);
                refresh();
                return;
            }
        }
        for (PermanentDivisionSpec spec : divisions) if (drafts.containsKey(spec.id))
            orders.apply(spec, drafts.get(spec.id), null); // validated as one batch on this UI tick
        close.run();
    }
    private Enum<?>[] baseline(PermanentDivisionSpec spec) {
        DivisionFormation formation = group.battleDivisionFormationsHarmonized
                ? group.battleDivisionFormationOverrides.get(spec.id) : null;
        if (formation == null && group.battleDivisionFormationsHarmonized)
            formation = doctrine.getFormation(DoctrineDivisionType.forArchetype(spec.archetype));
        return new Enum<?>[]{PermanentDivisionManager.resolveEffectiveOpeningMission(spec,doctrine),
            PermanentDivisionManager.resolveEffectiveMainMission(spec,doctrine),
            PermanentDivisionManager.resolveEffectiveLineStation(spec,doctrine),
            formation != null ? formation : PermanentDivisionManager.resolveEffectiveFormation(spec,doctrine),
            PermanentDivisionManager.resolveEffectiveStrikeCraftOpeningMission(spec,doctrine),
            PermanentDivisionManager.resolveEffectiveStrikeCraftMainMission(spec,doctrine)};
    }
    private static Enum<?>[] fields(Order d) {
        return new Enum<?>[]{d.opening,d.main,d.station,d.formation,d.airOpening,d.airMain};
    }
    private static String name(Enum<?> v) {
        if (v instanceof DivisionMissionType) return ((DivisionMissionType)v).dropdownLabel;
        if (v instanceof StrikeCraftMissionType) return ((StrikeCraftMissionType)v).dropdownLabel;
        if (v instanceof LineStation) return ((LineStation)v).displayName;
        if (v instanceof DivisionFormation) return ((DivisionFormation)v).displayName;
        return "-";
    }
    private void change(int row, int delta) {
        PermanentDivisionSpec spec = divisions.get(index);
        Order d = drafts.computeIfAbsent(spec.id, orders::draft);
        Enum<?> base = baseline(spec)[row], value = fields(d)[row];
        Enum<?>[] options = row < 2 ? DivisionMissionType.missionsForArchetype(spec.archetype)
                : row == 2 ? LineStation.values() : row == 3 ? DivisionFormation.values() : StrikeCraftMissionType.values();
        int i = Arrays.asList(options).indexOf(value != null ? value : base);
        Enum<?> nextValue = options[Math.floorMod(i+delta,options.length)];
        if (nextValue == base) nextValue = null;
        switch (row) {
            case 0: d.opening = (DivisionMissionType)nextValue; break;
            case 1: d.main = (DivisionMissionType)nextValue; break;
            case 2: d.station = (LineStation)nextValue; break;
            case 3: d.formation = (DivisionFormation)nextValue; break;
            case 4: d.airOpening = (StrikeCraftMissionType)nextValue; break;
            case 5: d.airMain = (StrikeCraftMissionType)nextValue; break;
        }
        refresh();
    }
    private void refresh() {
        PermanentDivisionSpec spec = divisions.isEmpty() ? null : divisions.get(index);
        boolean editable = orders.editable(spec);
        boolean air = spec != null && (spec.archetype.isCarrierArchetype() || !Collections.disjoint(flightDecks,spec.memberIds));
        fit(title, spec == null ? "Division Orders" : (index+1) + " / " + divisions.size() + "    " + spec.name);
        fit(status, spec == null ? "No divisions remain in reserve." : !editable ? "Orders locked. A member of this division has already deployed."
                : "Orders carry over if you engage again. Breaking off restores campaign orders.");
        reset.setEnabled(editable);
        apply.setEnabled(!drafts.isEmpty());
        if (spec == null) { for (int i=0;i<6;i++) { prev[i].setEnabled(false); next[i].setEnabled(false); } return; }
        Enum<?>[] base = baseline(spec);
        Enum<?>[] current = fields(drafts.containsKey(spec.id) ? drafts.get(spec.id) : orders.draft(spec.id));
        for (int i=0;i<6;i++) {
            boolean available = i < 4 || air;
            Enum<?> saved = i == 3 ? PermanentDivisionManager.resolveEffectiveFormation(spec, doctrine) : base[i];
            fit(defaults[i], available ? name(saved) : "-");
            String value = current[i] == null ? name(base[i]) : "* " + name(current[i]);
            if (i == 3 && saved != base[i] && current[i] == null) value += " (fleet)";
            fit(values[i], available ? value : "No flight deck");
            values[i].setColor(current[i] == null ? text : blue.brighter());
            prev[i].setEnabled(available && editable);
            next[i].setEnabled(available && editable);
        }
    }
}
