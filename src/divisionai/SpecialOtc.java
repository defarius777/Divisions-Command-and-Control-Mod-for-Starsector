package divisionai;

import com.fs.starfarer.api.characters.PersonAPI;
import com.fs.starfarer.api.combat.*;
import com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags;
import divisionai.DivisionModel.BattleGroupState;
import divisionai.DivisionModel.DivisionState;

/** Keep command identity separate from shared core succession and fire control. */
final class SpecialOtc {
    static final String TRANSCENDENT = "Transcendent OTC";
    private static final Object PRESS = new Object();

    static boolean omega(PersonAPI captain) {
        return captain != null && "omega_core".equals(captain.getAICoreId());
    }

    static boolean omega(ShipAPI ship) {
        if (ship == null) return false;
        PersonAPI captain = ship.getCaptain();
        return omega(captain != null ? captain : ship.getOriginalCaptain());
    }

    static String coreTitle(PersonAPI captain) {
        return omega(captain) ? TRANSCENDENT : "Convergence OTC";
    }

    static boolean transcendent(BattleGroupState group) {
        if (group == null) return false;
        if (group.activeFleetFlagship != null && group.activeFleetFlagship.getCaptain() != null)
            return omega(group.activeFleetFlagship);
        if (group.otc != null && group.otc.person != null && group.otc.person.getAICoreId() != null)
            return omega(group.otc.person);
        return "omega".equalsIgnoreCase(group.factionId);
    }

    static String coreTitle(BattleGroupState group) {
        return transcendent(group) ? TRANSCENDENT : "Convergence OTC";
    }

    static boolean dwellerHull(String id) {
        return id != null && switch (id) {
            case "shrouded_vortex", "shrouded_ejecta", "shrouded_tendril", "shrouded_eye",
                    "shrouded_maelstrom", "shrouded_maw" -> true;
            default -> false;
        };
    }

    static boolean dweller(BattleGroupState group) {
        return group != null && ("dweller".equalsIgnoreCase(group.factionId)
                || (group.activeFleetFlagship != null && dwellerHull(OmegaOtc.hull(group.activeFleetFlagship))));
    }

    /** Never remove another controller's flag, or disable normal vent/overload handling. */
    static void press(ShipwideAIFlags flags, boolean active) {
        if (flags == null) return;
        if (active) {
            flags.unsetFlag(AIFlags.BACK_OFF);
            if (!flags.hasFlag(AIFlags.DO_NOT_BACK_OFF) || flags.getCustom(AIFlags.DO_NOT_BACK_OFF) == PRESS)
                flags.setFlag(AIFlags.DO_NOT_BACK_OFF, .25f, PRESS);
        } else if (flags.getCustom(AIFlags.DO_NOT_BACK_OFF) == PRESS) {
            flags.unsetFlag(AIFlags.DO_NOT_BACK_OFF);
        }
    }

    /** Native Dweller strategy owns tasks, movement, spawning, systems and venting.
     * Wounded line creatures share one local prey contact instead of a formation destination. */
    static ShipAPI prey(CombatEngineAPI engine, BattleGroupState g, DivisionState d, ShipAPI ship) {
        if (d == null || g == null || g.isPassiveOpposingView || ship.getHullLevel() > .5f
                || !dweller(g) || d.isUnderAnyPlayerCommandOrder() || d.lastCommittedIntentFromPlayerOrder
                || d.directOrderShipIds.contains(ship.getId()) || ship.isFighter() || ship.isStationModule()
                || ship.isPhased() || ship.getFluxLevel() >= .90f || engine.isPaused() || engine.isCombatOver()
                || ship.getFluxTracker() != null && ship.getFluxTracker().isOverloadedOrVenting()
                || ship.getTravelDrive() != null && ship.getTravelDrive().isActive()
                || DivisionOtcCommandManager.isShipRetreatedFromBattle(engine,g,ship)) return null;
        String id = OmegaOtc.hull(ship);
        if (!dwellerHull(id) || "shrouded_vortex".equals(id) || "shrouded_ejecta".equals(id)) return null;
        float now = engine.getTotalElapsedTime(false);
        if (DivisionOtcCommandManager.isOtcDisabled(g,now)) return null;
        if (g.dwellerOtc == null) g.dwellerOtc = new SpecialOtc();
        return g.dwellerOtc.choose(engine, g, ship, now);
    }

    private ShipAPI focus;
    private float next;

    private ShipAPI choose(CombatEngineAPI engine, BattleGroupState g, ShipAPI ship, float now) {
        float radius = 2400f * CombatPhysicsProfile.getGlobalWeaponRangeScale();
        if (now >= next) {
            next = now + .4f;
            if (OtcAI.isPursuitBattle(engine,g)) { focus = null; return null; }
            ShipAPI best = null;
            float high = -Float.MAX_VALUE;
            for (ShipAPI target : engine.getShips()) {
                if (!contact(g, target) || !BattlefieldFirepowerEvaluator.isShipVisibleStickyForSide(engine,g.side,target)) continue;
                float range = OmegaOtc.distance(ship,target);
                if (range > radius) continue;
                float score = 1f - target.getHullLevel() + target.getFluxLevel() - range/radius;
                if (target.getFluxTracker()!=null && target.getFluxTracker().isOverloadedOrVenting()) score += 1f;
                if (target == focus) score += .25f;
                if (score > high) { high = score; best = target; }
            }
            focus = best;
        }
        return contact(g,focus) && OmegaOtc.distance(ship,focus) <= radius ? focus : null;
    }

    private static boolean contact(BattleGroupState g, ShipAPI s) {
        return s != null && s.isAlive() && !s.isHulk() && !s.isExpired() && s.getOwner() == 1-g.side
                && !s.isPhased() && !s.isFighter() && !s.isDrone() && !s.isStationModule();
    }
}
