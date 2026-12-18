package divisionai;

import com.fs.starfarer.api.combat.*;
import com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags;
import divisionai.DivisionModel.BattleGroupState;
import divisionai.DivisionModel.DivisionState;
import org.lwjgl.util.vector.Vector2f;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;

/** Omega's screened pair: keep one Tesseract under Convergence and release the other to hunt.
 * All decisions are per battle group, in world seconds, never per accelerated ship tick. */
final class OmegaOtc {
    private static final float PERIOD = 0.2f;
    private final List<ShipAPI> contacts = new ArrayList<>();
    private final List<ShipAPI> cores = new ArrayList<>();
    private final IdentityHashMap<ShipAPI, Order> orders = new IdentityHashMap<>();
    private ShipAPI holder;
    private float next, fx, fy, front, scale;
    private boolean oriented;

    enum Mode { HOLD, PASS, HUNT, RECOVER }

    static final class Order {
        final Vector2f goal = new Vector2f();
        ShipAPI target;
        Mode mode = Mode.HOLD;
        boolean committed, shell, pressing;
        float lane, gateX, gateY, shoulder, passUntil = -1f;
    }

    static boolean isOmegaHull(String id) {
        return "tesseract".equals(id) || "facet".equals(id) || "shard_left".equals(id) || "shard_right".equals(id);
    }

    static String hull(ShipAPI ship) {
        var spec = ship.getHullSpec();
        if (spec == null) return null;
        String id = spec.getBaseHullId();
        return id == null || id.isEmpty() ? spec.getHullId() : id;
    }

    private static boolean core(ShipAPI ship) {
        return isOmegaHull(hull(ship)) && SpecialOtc.omega(ship);
    }

    private static boolean disabled(ShipAPI s) {
        return s.getFluxTracker() != null && s.getFluxTracker().isOverloadedOrVenting();
    }

    private static boolean viable(ShipAPI s) {
        return s != null && s.isAlive() && !s.isExpired() && !s.isHulk() && !s.isFighter() && !s.isPhased();
    }

    static Order resolve(CombatEngineAPI engine, BattleGroupState group, DivisionState div, ShipAPI ship) {
        if (engine == null || group == null || group.isPassiveOpposingView
                || div == null || div.isUnderAnyPlayerCommandOrder() || div.lastCommittedIntentFromPlayerOrder
                || div.directOrderShipIds.contains(ship.getId())
                || !core(ship) || !viable(ship) || disabled(ship) || engine.isPaused() || engine.isCombatOver()
                || DivisionOtcCommandManager.isShipRetreatedFromBattle(engine, group, ship)
                || (ship.getTravelDrive() != null && ship.getTravelDrive().isActive())) return null;
        float now = engine.getTotalElapsedTime(false);
        if (DivisionOtcCommandManager.isOtcDisabled(group, now)) return null;
        if (group.omegaOtc == null) group.omegaOtc = new OmegaOtc();
        OmegaOtc c = group.omegaOtc;
        if (now >= c.next) c.update(engine, group, now);
        Order o = c.orders.get(ship);
        return o != null && o.mode != Mode.HOLD && viable(o.target) && o.target.getOwner() == 1 - group.side ? o : null;
    }

    // Fix the forward and lateral axes at contact so the route cannot rotate as the runner passes the line.
    private float forward(ShipAPI s) { return s.getLocation().x * fx + s.getLocation().y * fy; }
    private float lateral(ShipAPI s) { return -s.getLocation().x * fy + s.getLocation().y * fx; }
    static float distance(ShipAPI a, ShipAPI b) {
        float x = a.getLocation().x - b.getLocation().x, y = a.getLocation().y - b.getLocation().y;
        return (float)Math.sqrt(x*x + y*y);
    }

    private void update(CombatEngineAPI engine, BattleGroupState group, float now) {
        next = now + PERIOD;
        contacts.clear();
        cores.clear();
        for (Order o : orders.values()) o.shell = false;
        if (!OtcAI.isPursuitBattle(engine, group)) {
            for (DivisionState d : group.divisions) {
                for (ShipAPI s : d.members) {
                    if (s != null && s.getOwner() == group.side && s.isAlive() && !s.isHulk() && !s.isExpired()
                            && core(s) && !DivisionOtcCommandManager.isShipRetreatedFromBattle(engine, group, s)) cores.add(s);
                }
            }
        }
        orders.keySet().retainAll(cores);
        if (cores.isEmpty()) return;
        for (ShipAPI v : engine.getShips()) {
            if (viable(v) && v.getOwner() == 1 - group.side && !v.isStationModule() && !v.isDrone()
                    && BattlefieldFirepowerEvaluator.isShipVisibleStickyForSide(engine, group.side, v)) contacts.add(v);
        }
        if (contacts.isEmpty()) {
            for (Order o : orders.values()) o.target = null;
            return;
        }
        if (!oriented) {
            fx = 0f;
            fy = group.side == 1 ? -1f : 1f;
            if (group.echelonFrameInitialized && group.echelonAxisY * fy > .5f) {
                fx = group.echelonAxisX;
                fy = group.echelonAxisY;
            }
            scale = Math.max(.5f, CombatPhysicsProfile.getGlobalWeaponRangeScale());
            oriented = true;
        }
        front = Float.POSITIVE_INFINITY;
        for (ShipAPI v : contacts) front = Math.min(front, forward(v));
        int parents = 0;
        if (!cores.contains(holder)) holder = null;
        for (ShipAPI s : cores) if ("tesseract".equals(hull(s))) {
            parents++;
            if (holder == null || s == group.activeFleetFlagship) holder = s;
        }
        for (ShipAPI s : cores) {
            Order o = orders.get(s);
            if (o == null) {
                o = new Order();
                o.lane = lateral(s) >= 0 ? 1f : -1f;
                orders.put(s, o);
            }
            boolean parent = "tesseract".equals(hull(s));
            boolean wounded = parent && s.getHullLevel() <= .50f;
            if (parents > 1 && s == holder && !wounded) { o.mode = Mode.HOLD; continue; }
            if (disabled(s) || s.isPhased() || (s.getTravelDrive() != null && s.getTravelDrive().isActive())) {
                o.target = null;
                continue;
            }
            if (parent && !wounded && !o.committed && covered(s, o)) continue;
            o.committed = true;
            ShipAPI best = select(s, o);
            Mode prev = o.mode;
            o.target = best;
            boolean pressed = o.pressing;
            plan(s, o, now, parent);
            if (parent && o.pressing && !pressed && !dutyBlocked(group, s)) DivisionCombatLog.contactReport(engine, group, s, now,
                    "Damaged Tesseract closing to attack.");
            else if (parent && o.mode == Mode.PASS && prev != Mode.PASS && !dutyBlocked(group, s)) DivisionCombatLog.contactReport(engine, group, s, now,
                    "Tesseract breaking around the flank.");
            float w = Math.max(0, engine.getMapWidth() * .5f - 260f);
            float h = Math.max(0, engine.getMapHeight() * .5f - 260f);
            if (w > 0) o.goal.x = Math.max(-w, Math.min(w, o.goal.x));
            if (h > 0) o.goal.y = Math.max(-h, Math.min(h, o.goal.y));
            if (prev == Mode.HOLD) org.apache.log4j.Logger.getLogger(OmegaOtc.class).info(
                    "[DivisionAI] Transcendent OTC: " + s.getId() + " released: " + o.mode + " at " + now + "s");
        }
    }

    private static boolean dutyBlocked(BattleGroupState group, ShipAPI s) {
        DivisionState d = group.shipIdToDivision.get(s.getId());
        return d == null || d.isUnderAnyPlayerCommandOrder() || d.lastCommittedIntentFromPlayerOrder
                || d.directOrderShipIds.contains(s.getId());
    }

    private boolean covered(ShipAPI s, Order o) {
        float load = 0;
        for (ShipAPI v : contacts) {
            float side = o.lane * (lateral(v) - lateral(s));
            if (side < -300*scale || side > 2600*scale || forward(v)-front > 1900*scale || distance(s,v) > 5600*scale) continue;
            load += switch(v.getHullSize()) {
                case CAPITAL_SHIP -> 2f;
                case CRUISER -> 1f;
                case DESTROYER -> .5f;
                default -> .25f;
            };
        }
        return load >= 6f;
    }

    private ShipAPI select(ShipAPI s, Order o) {
        ShipAPI best = null;
        float score = -Float.MAX_VALUE;
        for (ShipAPI v : contacts) {
            float d = distance(s,v)/scale;
            float value = -d + 400*v.getFluxLevel() + 500*(1-v.getHullLevel());
            if (d < 1650) {
                if (disabled(v)) value += 1100;
                if (v.getHullLevel() < .5f) value += 370;
                if (v.getFluxLevel() >= .85f) value += 320;
                if (v.getNumFighterBays() > 0) value += 120;
            }
            if (v == o.target) value += 240;
            if (o.passUntil < 0 && forward(v)-front < 1400*scale)
                value += .5f*Math.min(1100,o.lane*(lateral(v)-lateral(s))/scale);
            if (best == null || value > score) {score = value; best = v;}
        }
        return best;
    }

    private void plan(ShipAPI s, Order o, float now, boolean parent) {
        ShipAPI t = o.target;
        float flux = s.getFluxLevel();
        float dx = s.getLocation().x-t.getLocation().x, dy = s.getLocation().y-t.getLocation().y;
        float d = distance(s,t)/scale;
        int nearby = 0;
        for (ShipAPI v : contacts) if (distance(s,v) < 1200*scale) nearby++;
        // A wounded parent can split. Trade more of its remaining flux headroom for a close pass.
        boolean wounded = parent && s.getHullLevel() <= .50f;
        float aggression = wounded ? Math.max(0f, 1f - 2f*s.getHullLevel()) : 0f;
        float trigger = nearby >= 5 ? .67f : .82f;
        if (wounded) trigger = nearby >= 5 ? .74f + .08f*aggression : .86f + .04f*aggression;
        float resume = wounded ? .58f + .08f*aggression : .46f;
        o.pressing = false;
        if (flux >= (o.mode == Mode.RECOVER ? resume : trigger)) {
            float ax = 0, ay = 0;
            for (ShipAPI v : contacts) {
                float r = Math.max(120f, distance(s,v));
                if (r > 1800*scale) continue;
                ax += (s.getLocation().x-v.getLocation().x)/(r*r);
                ay += (s.getLocation().y-v.getLocation().y)/(r*r);
            }
            if (ax == 0 && ay == 0) { ax = dx; ay = dy; }
            float mult = 1350*scale/Math.max(.000001f,(float)Math.sqrt(ax*ax+ay*ay));
            o.goal.set(s.getLocation().x+ax*mult,s.getLocation().y+ay*mult);
            o.mode = Mode.RECOVER;
            o.shell = parent && flux < .62f;
            return;
        }
        o.pressing = wounded;
        if (wounded) o.passUntil = 0f;
        if (parent && o.passUntil < 0 && d < 2900) {
            float edge = lateral(t), back = front;
            for (ShipAPI v : contacts) if (forward(v)-front < 1500*scale) {
                if (o.lane*(lateral(v)-edge)>0) edge = lateral(v);
                back = Math.max(back,forward(v));
            }
            o.gateX = edge+o.lane*730*scale;
            o.gateY = back+220*scale;
            o.shoulder = front + 370*scale;
            o.passUntil = now+19;
        }
        if (now < o.passUntil && forward(s) < o.gateY-90*scale) {
            float depth = o.lane*(o.gateX-lateral(s)) > 230*scale && forward(s)<o.shoulder ? o.shoulder : o.gateY;
            o.goal.set(fx*depth-fy*o.gateX,fy*depth+fx*o.gateX);
            o.mode = Mode.PASS;
            o.shell = flux < .52f;
            return;
        }
        if (o.passUntil > 0) o.passUntil = 0;
        o.mode = Mode.HUNT;
        double bearing = Math.atan2(dy,dx);
        double delta = Math.toRadians(t.getFacing())+Math.PI-bearing;
        delta = Math.atan2(Math.sin(delta),Math.cos(delta));
        if (Math.abs(delta)>2.85) delta = -o.lane*Math.abs(delta);
        double heading = bearing+Math.max(-1.14,Math.min(1.14,delta));
        boolean weak = disabled(t) || t.getHullLevel() <= .5f || t.getFluxLevel() >= .85f;
        float radius = s.getCollisionRadius()+t.getCollisionRadius()+(wounded ? 170f-90f*aggression : weak ? 180f : 320f)*scale;
        float lead = Math.min(1.2f,d/850);
        o.goal.set(t.getLocation().x+t.getVelocity().x*lead+(float)Math.cos(heading)*radius,
                t.getLocation().y+t.getVelocity().y*lead+(float)Math.sin(heading)*radius);
        o.shell = parent && d < 1950 && flux < .52f;
    }

    static void prepare(ShipAPI ship, ShipwideAIFlags flags, Order o) {
        ship.setShipTarget(o.target);
        if (flags == null) flags = ship.getAIFlags();
        if (flags == null) return;
        flags.unsetFlag(AIFlags.CAMP_LOCATION);
        flags.unsetFlag(AIFlags.FACING_OVERRIDE_FOR_MOVE_AND_ESCORT_MANEUVERS);
        flags.unsetFlag(AIFlags.DO_NOT_PURSUE);
        flags.setFlag(AIFlags.MANEUVER_TARGET, .25f, o.target);
        flags.setFlag(AIFlags.MOVEMENT_DEST, .25f, o.goal);
    }

    // Feed normal ship commands only. The delegate still controls shields, venting, guns and collision response.
    static void steer(ShipAPI s, Order o) {
        if (!viable(o.target) || disabled(s) || s.isRetreating()) return;
        float dx = o.goal.x-s.getLocation().x, dy = o.goal.y-s.getLocation().y;
        float range = Math.max(1f,(float)Math.sqrt(dx*dx+dy*dy));
        float speed = Math.min(s.getMaxSpeed(),(float)Math.sqrt(2*Math.max(15,s.getDeceleration())*range));
        float ex = speed*dx/range-s.getVelocity().x, ey = speed*dy/range-s.getVelocity().y;
        float fx = CombatPhysicsProfile.fastCosDeg(s.getFacing()), fy = CombatPhysicsProfile.fastSinDeg(s.getFacing());
        float tx = o.target.getLocation().x-s.getLocation().x, ty = o.target.getLocation().y-s.getLocation().y;
        float turn = (float)Math.toDegrees(Math.atan2(fx*ty-fy*tx,fx*tx+fy*ty));
        float av = s.getAngularVelocity();
        axis(s,turn-av*Math.abs(av)/(2*Math.max(12,s.getTurnDeceleration())),2,ShipCommand.TURN_LEFT,ShipCommand.TURN_RIGHT);
        if (range > 45f) {
            s.blockCommandForOneFrame(ShipCommand.DECELERATE);
            axis(s,fx*ex+fy*ey,6f,ShipCommand.ACCELERATE,ShipCommand.ACCELERATE_BACKWARDS);
            axis(s,fx*ey-fy*ex,6f,ShipCommand.STRAFE_LEFT,ShipCommand.STRAFE_RIGHT);
        }
        ShipSystemAPI sys = s.getSystem();
        if (o.shell && sys != null && "temporalshell".equals(sys.getId()) && !sys.isActive() && sys.canBeActivated())
            s.giveCommand(ShipCommand.USE_SYSTEM,null,0);
    }

    private static void axis(ShipAPI s,float amount,float deadband,ShipCommand positive,ShipCommand negative) {
        if (Math.abs(amount) <= deadband) return;
        s.blockCommandForOneFrame(amount > 0 ? negative : positive);
        s.giveCommand(amount > 0 ? positive : negative,null,0);
    }
}