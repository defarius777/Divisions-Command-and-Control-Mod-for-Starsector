package divisionai;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.campaign.*;
import com.fs.starfarer.api.combat.*;
import com.fs.starfarer.api.fleet.FleetMemberAPI;
import divisionai.PermanentDivisionManager.*;
import java.lang.ref.WeakReference;
import java.util.*;

/** Player only. BattleAPI spans the engagement rounds; CombatEngineAPI does not. */
public final class EncounterOrders {
    private static WeakReference<BattleAPI> key = new WeakReference<>(null);
    private static EncounterOrders current;
    private final Set<String> deployed = new HashSet<>(), locked = new HashSet<>();
    private final Map<String, Order> orders = new HashMap<>();
    int revision;

    public static final class Order {
        public DivisionMissionType opening, main;
        public LineStation station;
        public DivisionFormation formation;
        public StrikeCraftMissionType airOpening, airMain;
        public Order() {}
        public Order(Order source) {
            if (source == null) return;
            opening = source.opening; main = source.main; station = source.station;
            formation = source.formation; airOpening = source.airOpening; airMain = source.airMain;
        }
        boolean empty() {
            return opening == null && main == null && station == null && formation == null
                    && airOpening == null && airMain == null;
        }
    }

    static EncounterOrders start(CombatEngineAPI engine) {
        if (engine == null || !engine.isInCampaign() || engine.isInCampaignSim() || engine.isSimulation()
                || engine.isMission()) return new EncounterOrders();
        SectorAPI sector = Global.getSector();
        BattleAPI battle = playerBattle(sector);
        if (battle == null && engine.getContext() != null && engine.getContext().getPlayerFleet() != null)
            battle = engine.getContext().getPlayerFleet().getBattle();
        return forBattle(battle);
    }

    private static BattleAPI playerBattle(SectorAPI sector) {
        if (sector == null) return null;
        CampaignFleetAPI fleet = sector.getPlayerFleet();
        BattleAPI battle = fleet != null ? fleet.getBattle() : null;
        if (battle != null) return battle;
        CampaignUIAPI ui = sector.getCampaignUI();
        InteractionDialogAPI dialog = ui != null ? ui.getCurrentInteractionDialog() : null;
        if (dialog == null || dialog.getPlugin() == null) return null;
        Object context = dialog.getPlugin().getContext();
        return context instanceof FleetEncounterContextPlugin ? ((FleetEncounterContextPlugin) context).getBattle() : null;
    }

    static EncounterOrders forBattle(BattleAPI battle) {
        if (battle == null) return new EncounterOrders();
        if (key.get() != battle || current == null) {
            key = new WeakReference<>(battle);
            current = new EncounterOrders();
        }
        return current;
    }

    static void campaignTick(SectorAPI sector) {
        if (current == null) return;
        if (key.get() == null || key.get() != playerBattle(sector)) clear();
    }
    static void clear() { key.clear(); current = null; }

    void observe(FleetMemberAPI member) {
        if (member != null && !member.isAlly() && member.getId() != null) deployed.add(member.getId());
    }
    void observe(CombatEngineAPI engine) {
        CombatFleetManagerAPI fm = engine != null ? engine.getFleetManager(0) : null;
        if (fm == null) return;
        List<DeployedFleetMemberAPI> history = fm.getAllEverDeployedCopy();
        if (history != null) for (DeployedFleetMemberAPI entry : history) if (entry != null) observe(entry.getMember());
        List<FleetMemberAPI> live = fm.getDeployedCopy();
        if (live != null) for (FleetMemberAPI member : live) observe(member);
    }
    void deployed(String id) { if (id != null) locked.add(id); }
    public boolean editable(PermanentDivisionSpec spec) {
        if (spec == null || spec.id == null || spec.memberIds == null || spec.memberIds.isEmpty()
                || spec.archetype == null || spec.archetype == DivisionModel.DivisionArchetype.SERVICE_GROUP
                || locked.contains(spec.id)) return false;
        for (String id : spec.memberIds) if (deployed.contains(id)) { deployed(spec.id); return false; }
        return true;
    }
    public Order draft(String id) { return new Order(orders.get(id)); }
    boolean has(String id) { return orders.containsKey(id); }
    DivisionFormation formation(String id) {
        Order order = orders.get(id);
        return order != null ? order.formation : null;
    }
    public boolean apply(PermanentDivisionSpec spec, Order draft, CombatEngineAPI engine) {
        observe(engine);
        if (!editable(spec) || draft == null) return false;
        if (draft.empty()) orders.remove(spec.id); else orders.put(spec.id, new Order(draft));
        revision++;
        return true;
    }
    public PermanentDivisionSpec resolve(PermanentDivisionSpec spec) {
        Order order = spec == null ? null : orders.get(spec.id);
        if (order == null) return spec;
        PermanentDivisionSpec copy = PermanentDivisionManager.copyPermanentDivisionSpec(spec, spec.id, spec.name);
        if (order.opening != null) copy.customOpeningMission = order.opening;
        if (order.main != null) copy.customMainMission = order.main;
        if (order.station != null) copy.customLineStation = order.station;
        if (order.formation != null) copy.customFormation = order.formation;
        if (order.airOpening != null) copy.customStrikeCraftOpeningMission = order.airOpening;
        if (order.airMain != null) copy.customStrikeCraftMainMission = order.airMain;
        return copy;
    }
}
