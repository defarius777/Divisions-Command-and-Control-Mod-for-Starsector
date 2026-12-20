package divisionai;

import com.fs.starfarer.api.combat.CombatEngineAPI;
import com.fs.starfarer.api.combat.FogOfWarAPI;
import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.api.combat.ShipCommand;
import divisionai.DivisionModel.BattleGroupState;
import divisionai.DivisionModel.BattlePhase;
import divisionai.DivisionModel.DivisionIntentType;
import divisionai.DivisionModel.DivisionState;
import divisionai.PermanentDivisionManager.DivisionMissionType;
import org.lwjgl.util.vector.Vector2f;

/** C2-INV-48. Local seamanship, not permission for the OTC to assign a station. */
final class OpeningDiscipline {
    private OpeningDiscipline() {}

    static void project(CombatEngineAPI engine, DivisionState d, BattleGroupState group, float now) {
        boolean flank = d.currentIntent == DivisionIntentType.WORK_FLANK;
        if (!flank && (d.members.size() < 2 || (d.currentIntent != DivisionIntentType.CLOSE_AND_ENGAGE
                && d.currentIntent != DivisionIntentType.FORM_LINE_AND_FIX))) return;
        DivisionState target = d.targetEnemyDivision;
        if (engine == null || group == null || group.isPassiveOpposingView || target == null
                || !DivisionCommanderAI.isInOpeningWindow(d, now) || d.isUnderAnyPlayerCommandOrder()
                || !d.directOrderShipIds.isEmpty() || d.lastIntentSource.isPlayerDirectOrder()
                || group.currentPhase == BattlePhase.GENERAL_CHASE || group.currentPhase == BattlePhase.FIGHTING_RETIREMENT
                || d.isDesignatedReserve && !group.reserveCommitted || d.isUnableDivision
                || d.setpieceStage > 0 || d.hasActiveLinearSkillBurn || d.synchronizedSkillManeuverActive
                || OtcBattlePlanner.isStrikeExecutingOn(group, target)
                || DivisionCommanderAI.resolveActiveMission(d, now) == DivisionMissionType.MARTYRDOM
                || OtcAI.isPursuitBattle(engine, group) || SpecialOtc.transcendent(group) || SpecialOtc.dweller(group)) return;

        // Resolve individual contacts, not a centroid which might include unseen hulls.
        FogOfWarAPI fog = engine.getFogOfWar(d.side);
        ShipAPI lead = null, contact = null;
        float best = Float.MAX_VALUE;
        for (int j = 0; j < target.members.size(); j++) {
            ShipAPI e = target.members.get(j);
            if (!visible(e, fog)) continue;
            for (int i = 0; i < d.members.size(); i++) {
                ShipAPI s = d.members.get(i);
                if (!ready(s) || d.detachedStragglerIds.contains(s.getId())) continue;
                float dx = s.getLocation().x - e.getLocation().x, dy = s.getLocation().y - e.getLocation().y;
                float gap = dx * dx + dy * dy;
                if (gap < best) { best = gap; lead = s; contact = e; }
            }
        }
        if (lead == null || best < 1f || contact.isRetreating()) return;
        Vector2f p = lead.getLocation(), q = contact.getLocation();
        float range = (float) Math.sqrt(best);
        float nx = (q.x - p.x) / range, ny = (q.y - p.y) / range;
        float scale = CombatPhysicsProfile.getWeaponRangeScale(engine);
        // Compare depth along the contact bearing, not distance to the fleet centroid.
        float gap = Float.MAX_VALUE;
        for (int i = 0; i < d.members.size(); i++) {
            ShipAPI s = d.members.get(i);
            if (s == lead || !ready(s) || d.detachedStragglerIds.contains(s.getId())) continue;
            gap = Math.min(gap, (p.x - s.getLocation().x) * nx + (p.y - s.getLocation().y) * ny);
        }
        boolean exposed = gap < Float.MAX_VALUE && gap > Math.max(180f * scale, d.stationSpacing * 0.45f);
        if (!flank && !exposed) return;
        float gun = BattlefieldFirepowerEvaluator.resolveShipDirectFireReach(lead, d);
        if (range > Math.max(2800f * scale, gun * 1.8f)) return;

        // Before entry, look a few seconds ahead along actual closing velocities. A distant
        // formation in a different fight is not cover. Count only ready guns on this bearing.
        float own = BattlefieldFirepowerEvaluator.computeEffectiveShipCombatPower(lead);
        float opposition = 0f;
        int threats = 0;
        var ships = engine.getShips();
        float horizon = Math.max(3600f * scale, gun * 2f);
        for (int i = 0; i < ships.size(); i++) {
            ShipAPI e = ships.get(i);
            if (e.getOwner() != 1 - d.side || !visible(e, fog) || !near(p, e.getLocation(), horizon)) continue;
            if (canBear(e, lead, 4f, 250f * scale)) {
                opposition += BattlefieldFirepowerEvaluator.computeEffectiveShipCombatPower(e);
                threats++;
            }
        }
        if (threats == 0 || opposition <= own * 1.25f) return;
        for (int j = 0; j < group.divisions.size(); j++) {
            DivisionState unit = group.divisions.get(j);
            if (unit.isUnableDivision || unit.currentIntent.isWithdrawalOrBreakout()
                    || unit.isDesignatedReserve && !group.reserveCommitted) continue;
            for (int i = 0; i < unit.members.size(); i++) {
                ShipAPI s = unit.members.get(i);
                if (s == lead || !ready(s) || !near(q, s.getLocation(), horizon)
                        || !canBear(s, contact, 3f, 0f)) continue;
                own += BattlefieldFirepowerEvaluator.computeEffectiveShipCombatPower(s);
                if (opposition <= own * 1.25f) return;
            }
        }
        if (flank) {
            // Remove inward movement only. Leave room to work around the target sideways.
            float beyond = (d.stationPoint.x - d.centroid.x) * nx + (d.stationPoint.y - d.centroid.y) * ny;
            if (beyond > 0f) d.stationPoint.translate(-nx * beyond, -ny * beyond);
        }
        if (exposed) {
            d.openingPaceShip = lead;
            d.openingPaceContact = contact;
            d.openingPaceUntil = now + 0.65f;
        }
    }

    static boolean trim(CombatEngineAPI engine, DivisionState d, ShipAPI ship, BattleGroupState group) {
        if (d.openingPaceShip != ship || d.openingPaceContact == null || group == null
                || engine.getTotalElapsedTime(false) > d.openingPaceUntil || !ready(ship)
                || (d.currentIntent != DivisionIntentType.WORK_FLANK && d.currentIntent != DivisionIntentType.CLOSE_AND_ENGAGE
                        && d.currentIntent != DivisionIntentType.FORM_LINE_AND_FIX)
                || !d.directOrderShipIds.isEmpty() || d.isUnderAnyPlayerCommandOrder() || d.lastIntentSource.isPlayerDirectOrder()
                || OtcAI.isPlayerManuallyPiloting(engine, ship) || OtcAI.isFullAssaultActive(engine, group)
                || ShipCaptainAI.isSurvivalBreakOffActive(ship) || ShipCaptainAI.isBearingHoldActive(ship)
                || !visible(d.openingPaceContact, engine.getFogOfWar(d.side))) return false;
        Vector2f p = ship.getLocation(), q = d.openingPaceContact.getLocation();
        float dx = q.x - p.x, dy = q.y - p.y;
        float dist = (float) Math.sqrt(dx * dx + dy * dy);
        float advance = ship.getVelocity().x * dx + ship.getVelocity().y * dy;
        if (advance <= dist * Math.max(15f, ship.getMaxSpeed() * 0.42f)) return false;
        float angle = (float) Math.toRadians(ship.getFacing());
        if (Math.cos(angle) * dx + Math.sin(angle) * dy < 0.70f * dist) return false;
        // Do not override turning, lateral thrust, weapons, or backwards extraction.
        ship.blockCommandForOneFrame(ShipCommand.ACCELERATE);
        ship.giveCommand(ShipCommand.DECELERATE, null, 0);
        return true;
    }

    private static boolean visible(ShipAPI s, FogOfWarAPI fog) {
        return s != null && (fog == null || fog.isVisible(s)) && ready(s);
    }

    private static boolean ready(ShipAPI s) {
        return s != null && s.isAlive() && !s.isHulk() && !s.isExpired() && !s.isFighter() && !s.isDrone()
                && !s.isStationModule() && !s.isPhased() && !s.isRetreating()
                && (s.getFluxTracker() == null || !s.getFluxTracker().isOverloadedOrVenting());
    }

    private static boolean near(Vector2f a, Vector2f b, float radius) {
        float dx = a.x - b.x, dy = a.y - b.y;
        return dx * dx + dy * dy <= radius * radius;
    }

    private static boolean canBear(ShipAPI from, ShipAPI to, float seconds, float pad) {
        float dx = to.getLocation().x - from.getLocation().x, dy = to.getLocation().y - from.getLocation().y;
        var rose = BattlefieldFirepowerEvaluator.getShipRose(from);
        float reach = rose != null && rose.initialized
                ? BattlefieldFirepowerEvaluator.sampleDirectFireBearingReach(rose,
                        CombatPhysicsProfile.fastAtan2Deg(dy, dx) - from.getFacing())
                : BattlefieldFirepowerEvaluator.resolveShipDirectFireReach(from, null);
        if (reach <= 50f) return false;
        reach += from.getCollisionRadius() + 0.5f * to.getCollisionRadius() + pad;
        if (dx * dx + dy * dy <= reach * reach) return true;
        dx += (to.getVelocity().x - from.getVelocity().x) * seconds;
        dy += (to.getVelocity().y - from.getVelocity().y) * seconds;
        return dx * dx + dy * dy <= reach * reach;
    }
}
