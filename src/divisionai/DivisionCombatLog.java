package divisionai;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.combat.CombatEngineAPI;
import com.fs.starfarer.api.combat.CombatUIAPI;
import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.api.util.Misc;
import divisionai.DivisionModel.BattleGroupState;
import divisionai.DivisionModel.DivisionIntentType;
import divisionai.DivisionModel.DivisionState;
import org.apache.log4j.Logger;

import java.awt.Color;
import java.util.List;

/**
 * Emits readable C2 intent messages to the in-game combat log (bottom-left feed)
 * and to starsector.log, with anti-spam throttling so the player sees meaningful
 * tactical transitions such as:
 *   "Destroyer Div 1" intends to launch harassing torpedo attack at "Enemy Destroyer Div 4".
 *   "Destroyer Div 1" intends to screen and escort "Battle Div 2".
 */
public class DivisionCombatLog {

    private static final Logger LOG = Logger.getLogger(DivisionCombatLog.class);
    private static final float MIN_DIVISION_LOG_INTERVAL = 7.5f;
    private static final float MIN_OTC_LOG_INTERVAL = 10.0f;

    /** Optional sink populated during headless tactical simulation runs (./test.sh). */
    public static List<String> simLogSink = null;

    private static void emitLogLine(float now, String text) {
        BattleFlightRecorder.recordActiveEvent(now, text);
        if (DivisionAISettings.isDebugLoggingEnabled()) {
            LOG.info(text);
            if (simLogSink != null) {
                simLogSink.add(String.format(java.util.Locale.ROOT, "[t=%5.1fs] %s", Math.max(0f, now), text));
            }
        }
    }

    // Throttled diagnostics only: no HUD/radio orders or automatic fleet chatter.
    static void logContactRecovery(CombatEngineAPI engine, DivisionState d, DivisionState contact, String reason) {
        if (!DivisionAISettings.isDebugLoggingEnabled() || engine == null) return;
        float now = engine.getTotalElapsedTime(false);
        if (now < d.nextContactDiagnosticTime) return;
        d.nextContactDiagnosticTime = now + 15f;
        emitLogLine(now, "[C2] [" + d.id + "] Contact continuity: " + reason + " [" + contact.id
                + "] speed=" + contact.weightedTimeSpeed + " freedom=" + contact.timeFreedomFactor
                + " engagement=" + contact.engagementLevel);
    }

    public static void logVerboseAiDebug(float now, String text) {
        if (DivisionAISettings.isVerboseAiDebugLoggingEnabled()) {
            LOG.info(text);
            if (simLogSink != null) {
                simLogSink.add(String.format(java.util.Locale.ROOT, "[t=%5.1fs] %s", Math.max(0f, now), text));
            }
        }
    }

    private static Color safeBrightPlayerColor() {
        try {
            if (Global.getSettings() != null) return Misc.getBrightPlayerColor();
        } catch (Throwable ignored) {
        }
        return new Color(110, 230, 145);
    }

    private static Color safePositiveHighlightColor() {
        try {
            if (Global.getSettings() != null) return Misc.getPositiveHighlightColor();
        } catch (Throwable ignored) {
        }
        return new Color(110, 230, 145);
    }

    private static Color safeNegativeHighlightColor() {
        try {
            if (Global.getSettings() != null) return Misc.getNegativeHighlightColor();
        } catch (Throwable ignored) {
        }
        return new Color(255, 100, 100);
    }

    private static Color safeHighlightColor() {
        try {
            if (Global.getSettings() != null) return Misc.getHighlightColor();
        } catch (Throwable ignored) {
        }
        return new Color(255, 215, 90);
    }

    private static Color safeTextColor() {
        try {
            if (Global.getSettings() != null) return Misc.getTextColor();
        } catch (Throwable ignored) {
        }
        return new Color(225, 235, 245);
    }

    private static Color safeGrayColor() {
        try {
            if (Global.getSettings() != null) return Misc.getGrayColor();
        } catch (Throwable ignored) {
        }
        return new Color(155, 165, 175);
    }

    public static void logVoidstrikeCulminated(int side, int number, String reason, float now) {
        String sideName = side == 0 ? "Player" : (side == 1 ? "Enemy" : "Allied");
        BattleGroupState grp = (side == 1)
                ? BattlefieldFirepowerEvaluator.activeEnemyGroupRef
                : (side == 2 ? BattlefieldFirepowerEvaluator.activeAlliedGroupRef : BattlefieldFirepowerEvaluator.activePlayerGroupRef);
        String vsLabel = DivisionNomenclature.formatVoidstrikeLabel(grp, number);
        emitLogLine(now, "[DivisionAI] " + sideName + " " + vsLabel + " culminated (" + reason + "); strike craft egress.");
    }

    public static void logDivisionFormed(CombatEngineAPI engine, DivisionState div, float now) {
        if (div == null) return;
        List<ShipAPI> alive = div.getAliveMembers();
        if (alive.isEmpty()) return;

        StringBuilder hullSummary = new StringBuilder();
        int shown = Math.min(3, alive.size());
        for (int i = 0; i < shown; i++) {
            if (i > 0) hullSummary.append(", ");
            ShipAPI s = alive.get(i);
            String hullName = (s.getHullSpec() != null && s.getHullSpec().getHullName() != null)
                    ? s.getHullSpec().getHullName()
                    : s.getName();
            hullSummary.append(hullName);
        }
        if (alive.size() > shown) {
            hullSummary.append(" +").append(alive.size() - shown);
        }

        String divName = DivisionNomenclature.resolveDynamicDivisionDisplayName(
                div.nomenclatureCategory,
                div.archetype,
                div.divisionNumber,
                div.displayName);
        String text = String.format(
                "[C2] [%s] Formed \"%s\" (%d hulls: %s | Cmdr: %s [%s])",
                div.getTelemetryTag(),
                divName,
                alive.size(),
                hullSummary.toString(),
                div.commander.commanderName,
                div.commander.personalityId);
        emitLogLine(now, text);

        // Show friendly division formations in the HUD log only in Verbose mode when friendly division chatter is enabled
        CombatUIAPI ui = engine != null ? engine.getCombatUI() : null;
        DivisionAISettings.ChatterVerbosity verbosity = DivisionAISettings.getChatterVerbosity();
        if (ui != null
                && verbosity == DivisionAISettings.ChatterVerbosity.VERBOSE
                && div.side == 0
                && DivisionAISettings.isDivisionSignalsEnabled(div.side)) {
            Color divColor = safeBrightPlayerColor();
            Color textColor = safeTextColor();
            Color hlColor = safeHighlightColor();
            if (div.nomenclatureCategory == DivisionNomenclature.NomenclatureCategory.ABYSSAL_ERROR) return;
            ui.addMessage(
                    1,
                    divColor, "\"" + divName + "\"",
                    textColor, " formed (",
                    hlColor, alive.size() + " hulls: " + hullSummary,
                    textColor, ", Cmdr " + div.commander.personalityId + ").");
        }
    }

    public static void logReinforcementJoined(DivisionState div, ShipAPI ship) {
        if (div == null || ship == null) return;
        String divName = DivisionNomenclature.resolveDynamicDivisionDisplayName(
                div.nomenclatureCategory,
                div.archetype,
                div.divisionNumber,
                div.displayName);
        String hullName = (ship.getHullSpec() != null && ship.getHullSpec().getHullName() != null)
                ? ship.getHullSpec().getHullName()
                : ship.getName();
        String sideTag = (div.side == 0)
                ? (ship.isAlly() ? "Allied" : "Friendly")
                : "Enemy";
        emitLogLine(0f, String.format(
                "[C2] [%s] Reinforcement (%s): %s (%s) joined \"%s\" (now %d hulls)",
                div.getTelemetryTag(),
                sideTag,
                ship.getName(),
                hullName,
                divName,
                div.getAliveMembers().size()));
    }

    /** Spec 01 C2-INV-16: one event line per captain's survival break-off. */
    /** Spec 01 C2-INV-36: a captain keeps out of an enemy warship's reach where the ship exchange is ruinous. */
    public static void logCaptainBearingHold(
            DivisionState div,
            ShipAPI ship,
            ShipAPI threat,
            float now,
            float exchange,
            float reach) {
        if (div == null || ship == null || threat == null) return;
        String hullName = (ship.getHullSpec() != null && ship.getHullSpec().getHullName() != null)
                ? ship.getHullSpec().getHullName()
                : ship.getName();
        String threatHull = (threat.getHullSpec() != null && threat.getHullSpec().getHullName() != null)
                ? threat.getHullSpec().getHullName()
                : threat.getName();
        String sideTag = (div.side == 0)
                ? (ship.isAlly() ? "Allied" : "Friendly")
                : "Enemy";
        emitLogLine(now, String.format(java.util.Locale.ROOT,
                "[C2] [%s] (%s) Captain of %s (%s) keeps out of the reach of %s (%s): exchange %.2fx inside %.0fu.",
                div.getTelemetryTag(), sideTag, ship.getName(), hullName, threat.getName(), threatHull, exchange, reach));
    }

    public static void logCaptainBreakOff(
            DivisionState div,
            ShipAPI ship,
            float now,
            float timeToDeath,
            float timeToEscape,
            float horizonMult) {
        if (div == null || ship == null) return;
        String hullName = (ship.getHullSpec() != null && ship.getHullSpec().getHullName() != null)
                ? ship.getHullSpec().getHullName()
                : ship.getName();
        String sideTag = (div.side == 0)
                ? (ship.isAlly() ? "Allied" : "Friendly")
                : "Enemy";
        com.fs.starfarer.api.characters.PersonAPI cap = ship.getCaptain();
        String personality = (cap == null || cap.isDefault() || cap.getPersonalityAPI() == null
                || cap.getPersonalityAPI().getId() == null)
                ? "unofficered"
                : cap.getPersonalityAPI().getId();
        emitLogLine(now, String.format(java.util.Locale.ROOT,
                "[C2] [%s] (%s) Captain of %s (%s) breaks off: %.1fs to death vs %.1fs to get clear (x%.2f %s), flux %d%%, hull %d%%.",
                div.getTelemetryTag(),
                sideTag,
                ship.getName(),
                hullName,
                Math.min(999f, timeToDeath),
                timeToEscape,
                horizonMult,
                personality,
                Math.round(ship.getFluxLevel() * 100f),
                Math.round(ship.getHullLevel() * 100f)));
    }

    public static void logCaptainIsolatedRescue(
            DivisionState div,
            ShipAPI ship,
            float now,
            String sanctuaryLabel,
            float distToParent) {
        if (div == null || ship == null) return;
        String hullName = (ship.getHullSpec() != null && ship.getHullSpec().getHullName() != null)
                ? ship.getHullSpec().getHullName()
                : ship.getName();
        String sideTag = (div.side == 0)
                ? (ship.isAlly() ? "Allied" : "Friendly")
                : "Enemy";
        emitLogLine(now, String.format(java.util.Locale.ROOT,
                "[C2] [%s] (%s) Captain of %s (%s) isolated %.0fu from \"%s\" — taking autonomous conn toward %s (hull %d%%, flux %d%%).",
                div.getTelemetryTag(),
                sideTag,
                ship.getName(),
                hullName,
                distToParent,
                div.displayName,
                sanctuaryLabel != null ? sanctuaryLabel : "friendly rear",
                Math.round(ship.getHullLevel() * 100f),
                Math.round(ship.getFluxLevel() * 100f)));
    }

    public static void logCaptainReattached(
            DivisionState div,
            ShipAPI ship,
            float now) {
        if (div == null || ship == null) return;
        String hullName = (ship.getHullSpec() != null && ship.getHullSpec().getHullName() != null)
                ? ship.getHullSpec().getHullName()
                : ship.getName();
        String sideTag = (div.side == 0)
                ? (ship.isAlly() ? "Allied" : "Friendly")
                : "Enemy";
        emitLogLine(now, String.format(java.util.Locale.ROOT,
                "[C2] [%s] (%s) Captain of %s (%s) rejoined \"%s\" — returning conn to division leader.",
                div.getTelemetryTag(),
                sideTag,
                ship.getName(),
                hullName,
                div.displayName));
    }

    /** A visible maneuver, not a translation of an alien command net. */
    static void contactReport(CombatEngineAPI engine, BattleGroupState group, ShipAPI ship, float now, String message) {
        if (group.isPassiveOpposingView || engine.getCombatUI() == null
                || !DivisionAISettings.isOtcSignalsEnabled(group.side)) return;
        var verbosity = DivisionAISettings.getChatterVerbosity();
        if (verbosity == DivisionAISettings.ChatterVerbosity.OFF || verbosity == DivisionAISettings.ChatterVerbosity.MINIMAL) return;
        float gap = message.equals(group.lastContactReport) ? 40f : 12f;
        if (now - group.lastContactReportTime < gap) return;
        if (group.side != 0 && engine.getFogOfWar(0) != null && !engine.getFogOfWar(0).isVisible(ship)) return;
        group.lastContactReport = message;
        group.lastContactReportTime = now;
        String source = SpecialOtc.omega(ship) ? SpecialOtc.TRANSCENDENT : "Sensors";
        String side = group.side == 1 ? "Enemy " : group.isAlliedAi ? "Allied " : "Friendly ";
        String prefix = "Sensors".equals(source) ? "[Sensors] " : "[" + side + source + "] ";
        engine.getCombatUI().addMessage(1, group.side == 0 ? safePositiveHighlightColor() : safeNegativeHighlightColor(),
                prefix, safeTextColor(), message);
    }

    private static boolean specialReport(BattleGroupState g) {
        return SpecialOtc.transcendent(g) || SpecialOtc.dweller(g)
                || g.nomenclatureCategory == DivisionNomenclature.NomenclatureCategory.ABYSSAL_ERROR;
    }

    private static String resolveOtcTag(BattleGroupState battleGroup) {
        if (battleGroup == null) return "[Fleet Command]";
        String title = DivisionNomenclature.resolveBattleGroupOtcTitle(battleGroup);
        return "[" + title + "]";
    }

    public static void logOtcSignal(
            CombatEngineAPI engine,
            BattleGroupState battleGroup,
            String directiveSummary,
            float now) {
        if (battleGroup == null || directiveSummary == null) return;

        String normSummary = directiveSummary.replaceAll("\\([0-9]+\\.[0-9]+x\\)", "(X)");
        String sig = battleGroup.currentPhase.name() + "|" + normSummary;
        if (sig.equals(battleGroup.lastOtcSignalSignature) && (now - battleGroup.lastOtcSignalLogTime) < 25f) {
            return;
        }
        float minInterval = (battleGroup.previousPhase == DivisionModel.BattlePhase.GENERAL_CHASE
                && battleGroup.currentPhase == DivisionModel.BattlePhase.GENERAL_CHASE)
                ? Math.max(MIN_OTC_LOG_INTERVAL, 18f)
                : MIN_OTC_LOG_INTERVAL;
        if ((now - battleGroup.lastOtcSignalLogTime) < minInterval && battleGroup.previousPhase == battleGroup.currentPhase) {
            return;
        }

        battleGroup.lastOtcSignalSignature = sig;
        battleGroup.lastOtcSignalLogTime = now;

        String sideTag = resolveOtcTag(battleGroup);
        String otcTelemetryTag = (battleGroup.side == 0)
                ? (battleGroup.isAlliedAi ? "[ally_otc]" : "[player_otc]")
                : "[enemy_otc]";
        emitLogLine(now, String.format("%s %s (%s) Phase=%s -> %s",
                sideTag,
                otcTelemetryTag,
                battleGroup.otc.personalityId,
                battleGroup.currentPhase.displayName,
                appendDivisionTelemetryTagsForLog(battleGroup, directiveSummary)));

        CombatUIAPI ui = engine != null ? engine.getCombatUI() : null;
        DivisionAISettings.ChatterVerbosity verbosity = DivisionAISettings.getChatterVerbosity();
        if (ui != null
                && verbosity != DivisionAISettings.ChatterVerbosity.OFF
                && DivisionAISettings.isOtcSignalsEnabled(battleGroup.side)) {
            boolean phaseChanged = (battleGroup.lastOtcHudPhase != battleGroup.currentPhase);
            float hudCooldown = (verbosity == DivisionAISettings.ChatterVerbosity.VERBOSE)
                    ? MIN_OTC_LOG_INTERVAL
                    : (verbosity == DivisionAISettings.ChatterVerbosity.MINIMAL ? 30f : 20f);
            boolean allowHud = true;
            if (verbosity == DivisionAISettings.ChatterVerbosity.MINIMAL && battleGroup.side != 0 && !phaseChanged) {
                allowHud = false;
            } else if (!phaseChanged && (now - battleGroup.lastOtcHudLogTime) < hudCooldown) {
                allowHud = false;
            }
            if (allowHud) {
                battleGroup.lastOtcHudLogTime = now;
                battleGroup.lastOtcHudPhase = battleGroup.currentPhase;
                Color prefixColor = (battleGroup.side == 0) ? safePositiveHighlightColor() : safeNegativeHighlightColor();
                Color textColor = safeTextColor();
                Color hlColor = safeHighlightColor();
                if (specialReport(battleGroup)) return;
                if (verbosity == DivisionAISettings.ChatterVerbosity.VERBOSE) {
                    ui.addMessage(
                            1,
                            prefixColor, sideTag + " ",
                            hlColor, battleGroup.currentPhase.displayName,
                            textColor, " - " + directiveSummary);
                } else if (verbosity == DivisionAISettings.ChatterVerbosity.MINIMAL) {
                    ui.addMessage(
                            1,
                            prefixColor, sideTag + " ",
                            hlColor, formatMinimalOtcPhase(battleGroup.currentPhase));
                } else {
                    // STANDARD ("Medium") and OTC_ONLY: reduced tactical radio alternative
                    ui.addMessage(
                            1,
                            prefixColor, sideTag + " ",
                            hlColor, formatMediumOtcPhase(battleGroup.currentPhase),
                            textColor, " - " + formatMediumOtcDirective(directiveSummary));
                }
            }
        }
    }

    /**
     * Logs a OTC orchestration order (strike plans, relief, pursuit, pincer sides).
     * Throttling is done by the caller per order key.
     */
    /**
     * Log-only C2 note (never a radio message) for plan state that changes while the side's OTC is disrupted, so the
     * disrupted OTC is never shown issuing orders.
     */
    public static void logOtcDisruptedNote(CombatEngineAPI engine, BattleGroupState battleGroup, String noteText) {
        if (battleGroup == null || noteText == null) return;
        String otcTelemetryTag = (battleGroup.side == 0)
                ? (battleGroup.isAlliedAi ? "[ally_otc]" : "[player_otc]")
                : "[enemy_otc]";
        float now = engine != null ? engine.getTotalElapsedTime(false) : 0f;
        emitLogLine(now, String.format("%s %s OTC disrupted: %s",
                resolveOtcTag(battleGroup),
                otcTelemetryTag,
                appendDivisionTelemetryTagsForLog(battleGroup, noteText)));
    }

    public static void logOtcOrder(CombatEngineAPI engine, BattleGroupState battleGroup, String orderText) {
        if (battleGroup == null || orderText == null) return;
        String sideTag = resolveOtcTag(battleGroup);
        String otcTelemetryTag = (battleGroup.side == 0)
                ? (battleGroup.isAlliedAi ? "[ally_otc]" : "[player_otc]")
                : "[enemy_otc]";
        float now = engine != null ? engine.getTotalElapsedTime(false) : 0f;
        emitLogLine(now, String.format("%s %s (%s) Order [%s]: %s",
                sideTag,
                otcTelemetryTag,
                battleGroup.otc.personalityId,
                battleGroup.authority.shortName,
                appendDivisionTelemetryTagsForLog(battleGroup, orderText)));

        CombatUIAPI ui = engine != null ? engine.getCombatUI() : null;
        DivisionAISettings.ChatterVerbosity verbosity = DivisionAISettings.getChatterVerbosity();
        if (ui != null
                && verbosity != DivisionAISettings.ChatterVerbosity.OFF
                && DivisionAISettings.isOtcSignalsEnabled(battleGroup.side)) {
            if (verbosity != DivisionAISettings.ChatterVerbosity.VERBOSE) {
                if (orderText.startsWith("No division free to reinforce")
                        || orderText.startsWith("Doubling:")
                        || orderText.startsWith("General chase:")
                        || orderText.startsWith("Frontage:")) {
                    return;
                }
                boolean isHighPriorityOrder = orderText.startsWith("Execute:")
                        || orderText.startsWith("Committing the reserve")
                        || orderText.startsWith("Time-on-target strike:")
                        || orderText.startsWith("Feigned Retreat")
                        || orderText.startsWith("Setpiece [")
                        || orderText.startsWith("Tactical Retreat [Trade Space for Time]:")
                        || orderText.startsWith("Battle sequence")
                        || orderText.startsWith("Line passing:")
                        || orderText.contains("assumes Battle Group command");
                if (verbosity == DivisionAISettings.ChatterVerbosity.MINIMAL) {
                    if (battleGroup.side != 0 || !isHighPriorityOrder) {
                        return;
                    }
                } else {
                    if (battleGroup.side != 0 && orderText.startsWith("Main Effort")) {
                        return;
                    }
                    float orderCooldown = (verbosity == DivisionAISettings.ChatterVerbosity.OTC_ONLY) ? 6f : 10f;
                    if (!isHighPriorityOrder
                            && battleGroup.lastOtcHudLogTime > 0f
                            && (now - battleGroup.lastOtcHudLogTime) < orderCooldown) {
                        return;
                    }
                }
            }
            if (!orderText.startsWith("Execute:")
                    && !orderText.startsWith("Committing the reserve")
                    && !orderText.startsWith("Time-on-target strike:")
                    && !orderText.startsWith("Feigned Retreat")
                    && !orderText.startsWith("Setpiece [")
                    && !orderText.startsWith("Tactical Retreat [Trade Space for Time]:")
                    && !orderText.startsWith("Battle sequence")
                    && !orderText.startsWith("Line passing:")) {
                battleGroup.lastOtcHudLogTime = now;
            }
            Color prefixColor = (battleGroup.side == 0) ? safePositiveHighlightColor() : safeNegativeHighlightColor();
            if (specialReport(battleGroup)) return;
            String hudOrderText;
            if (verbosity == DivisionAISettings.ChatterVerbosity.VERBOSE) {
                hudOrderText = orderText;
            } else if (verbosity == DivisionAISettings.ChatterVerbosity.MINIMAL) {
                hudOrderText = formatMinimalOtcOrder(orderText);
            } else {
                hudOrderText = formatMediumOtcOrder(orderText);
            }
            ui.addMessage(
                    1,
                    prefixColor, sideTag + " ",
                    safeTextColor(), hudOrderText);
        }
    }

    private static boolean hasFriendlySideDivisionWithDisplayName(int side, String targetName) {
        if (targetName == null || targetName.isEmpty()) return false;
        BattleGroupState[] groups = (side == 0)
                ? new BattleGroupState[]{BattlefieldFirepowerEvaluator.activePlayerGroupRef, BattlefieldFirepowerEvaluator.activeAlliedGroupRef}
                : new BattleGroupState[]{BattlefieldFirepowerEvaluator.activeEnemyGroupRef};
        for (int g = 0; g < groups.length; g++) {
            BattleGroupState bg = groups[g];
            if (bg == null || bg.divisions == null) continue;
            for (int i = 0, n = bg.divisions.size(); i < n; i++) {
                DivisionState d = bg.divisions.get(i);
                if (d == null || d.members.isEmpty()) continue;
                String dName = DivisionNomenclature.resolveDynamicDivisionDisplayName(
                        d.nomenclatureCategory, d.archetype, d.divisionNumber, d.displayName);
                if (targetName.equals(dName) || targetName.equals(d.displayName)) {
                    return true;
                }
            }
        }
        return false;
    }

    public static void logDivisionIntent(
            CombatEngineAPI engine,
            DivisionState div,
            String targetLabel,
            String tacticalReason,
            float now) {
        if (div == null || div.currentIntent == null) return;

        String cleanTarget = (targetLabel != null && !targetLabel.isEmpty()) ? targetLabel : "";
        String sigTargetKey = (div.targetEnemyDivision != null
                && div.targetEnemyDivision.id != null
                && cleanTarget.equals(div.targetEnemyDivision.displayName))
                        ? div.targetEnemyDivision.id
                        : cleanTarget;
        String sig = div.currentIntent.name() + "|" + sigTargetKey;

        // Suppress duplicate back-to-back announcements of the exact same intent+target until either changes
        if (sig.equals(div.lastLoggedSignature)) {
            return;
        }
        // Throttle rapid re-evaluations so the battle log remains crisp and readable
        if (div.lastLogAnnouncementTime > 0f && (now - div.lastLogAnnouncementTime) < 3.5f) {
            return;
        }
        if ((now - div.lastLogAnnouncementTime) < MIN_DIVISION_LOG_INTERVAL
                && div.currentIntent == DivisionIntentType.CLOSE_UP) {
            return;
        }

        div.lastLoggedSignature = sig;
        div.lastLogAnnouncementTime = now;

        String reasonSuffix = (tacticalReason != null && !tacticalReason.isEmpty())
                ? " (" + tacticalReason + ")"
                : "";

        String actorName = DivisionNomenclature.resolveDynamicDivisionDisplayName(
                div.nomenclatureCategory,
                div.archetype,
                div.divisionNumber,
                div.displayName);
        if (!cleanTarget.isEmpty()
                && !cleanTarget.startsWith("Enemy ")
                && !cleanTarget.startsWith("Player ")
                && div.targetEnemyDivision != null
                && div.currentIntent != DivisionIntentType.TAKE_SCREENING_STATION
                && div.currentIntent != DivisionIntentType.FLY_COMBAT_SPACE_PATROL
                && div.currentIntent != DivisionIntentType.REINFORCE_DIVISION
                && div.currentIntent != DivisionIntentType.HAUL_OUT_TO_VENT
                && div.currentIntent != DivisionIntentType.RUN_THE_GAUNTLET
                && (cleanTarget.equals(actorName) || hasFriendlySideDivisionWithDisplayName(div.side, cleanTarget))) {
            cleanTarget = (div.side == 0 ? "Enemy " : "Player ") + cleanTarget;
        }

        boolean friendlySupportIntent = div.currentIntent == DivisionIntentType.TAKE_SCREENING_STATION
                || div.currentIntent == DivisionIntentType.FLY_COMBAT_SPACE_PATROL
                || div.currentIntent == DivisionIntentType.REINFORCE_DIVISION
                || div.currentIntent == DivisionIntentType.HAUL_OUT_TO_VENT
                || div.currentIntent == DivisionIntentType.RUN_THE_GAUNTLET;
        String targetTelemetrySuffix = "";
        if (!cleanTarget.isEmpty()) {
            if (!friendlySupportIntent && div.targetEnemyDivision != null) {
                targetTelemetrySuffix = " [" + div.targetEnemyDivision.getTelemetryTag() + "]";
            } else if (friendlySupportIntent && div.targetFriendlyDivision != null) {
                targetTelemetrySuffix = " [" + div.targetFriendlyDivision.getTelemetryTag() + "]";
            } else if (div.targetEnemyDivision != null
                    && div.targetEnemyDivision.displayName != null
                    && cleanTarget.endsWith(div.targetEnemyDivision.displayName)) {
                targetTelemetrySuffix = " [" + div.targetEnemyDivision.getTelemetryTag() + "]";
            }
        }

        String fullLine;
        if (!cleanTarget.isEmpty()) {
            fullLine = String.format(
                    "\"%s\" intends to %s \"%s\"%s%s.",
                    actorName,
                    div.currentIntent.verbPhrase,
                    cleanTarget,
                    targetTelemetrySuffix,
                    reasonSuffix);
        } else {
            fullLine = String.format(
                    "\"%s\" intends to %s%s.",
                    actorName,
                    div.currentIntent.verbPhrase,
                    reasonSuffix);
        }

        boolean isAllied = div.isAlliedDivision || (div.flagship != null && div.flagship.isAlly());
        String sideTag = (div.side == 0)
                ? (isAllied ? "[Allied]" : "[Friendly]")
                : "[Enemy]";
        // Always write the full verbose chatter to starsector.log regardless of HUD verbosity
        emitLogLine(now, "[DivisionAI] " + sideTag + " [" + div.getTelemetryTag() + "] " + fullLine);

        CombatUIAPI ui = engine != null ? engine.getCombatUI() : null;
        if (ui != null && DivisionAISettings.shouldShowIntentOnHud(div.side, div.currentIntent)) {
            DivisionAISettings.ChatterVerbosity verbosity = DivisionAISettings.getChatterVerbosity();
            if (verbosity != DivisionAISettings.ChatterVerbosity.VERBOSE) {
                float minHudGap = (verbosity == DivisionAISettings.ChatterVerbosity.MINIMAL) ? 18.0f : 14.0f;
                boolean sameIntentAsLastHud = (div.lastHudIntent == div.currentIntent);
                if (div.lastHudAnnouncementTime > 0f && (now - div.lastHudAnnouncementTime) < minHudGap) {
                    return;
                }
                if (sameIntentAsLastHud && (now - div.lastHudAnnouncementTime) < 32.0f) {
                    return;
                }
            }
            div.lastHudAnnouncementTime = now;
            div.lastHudIntent = div.currentIntent;

            if (div.nomenclatureCategory == DivisionNomenclature.NomenclatureCategory.ABYSSAL_ERROR) return;
            Color actorColor = (div.side == 0) ? safeBrightPlayerColor() : safeNegativeHighlightColor();
            Color targetColor = resolveTargetColor(div, cleanTarget);
            Color textColor = safeTextColor();
            Color grayColor = safeGrayColor();

            if (verbosity == DivisionAISettings.ChatterVerbosity.VERBOSE) {
                boolean showReasonOnHud = !reasonSuffix.isEmpty();
                if (!cleanTarget.isEmpty()) {
                    if (showReasonOnHud) {
                        ui.addMessage(
                                1,
                                actorColor, "\"" + actorName + "\"",
                                textColor, " intends to " + div.currentIntent.verbPhrase + " ",
                                targetColor, "\"" + cleanTarget + "\"",
                                grayColor, reasonSuffix + ".");
                    } else {
                        ui.addMessage(
                                1,
                                actorColor, "\"" + actorName + "\"",
                                textColor, " intends to " + div.currentIntent.verbPhrase + " ",
                                targetColor, "\"" + cleanTarget + "\"",
                                textColor, ".");
                    }
                } else {
                    if (showReasonOnHud) {
                        ui.addMessage(
                                1,
                                actorColor, "\"" + actorName + "\"",
                                textColor, " intends to " + div.currentIntent.verbPhrase,
                                grayColor, reasonSuffix + ".");
                    } else {
                        ui.addMessage(
                                1,
                                actorColor, "\"" + actorName + "\"",
                                textColor, " intends to " + div.currentIntent.verbPhrase + ".");
                    }
                }
            } else if (verbosity == DivisionAISettings.ChatterVerbosity.MINIMAL) {
                // Minimal HUD dummy alternative: ultra-terse proword callout
                if (!cleanTarget.isEmpty()) {
                    ui.addMessage(
                            1,
                            actorColor, "\"" + actorName + "\"",
                            textColor, ": " + div.currentIntent.minimalPhrase + " ",
                            targetColor, "\"" + cleanTarget + "\"");
                } else {
                    ui.addMessage(
                            1,
                            actorColor, "\"" + actorName + "\"",
                            textColor, ": " + div.currentIntent.minimalPhrase);
                }
            } else {
                // Standard ("Medium") HUD dummy alternative: reduced radio call without "intends to" or reason suffix
                if (!cleanTarget.isEmpty()) {
                    ui.addMessage(
                            1,
                            actorColor, "\"" + actorName + "\"",
                            textColor, " " + div.currentIntent.mediumPhrase + " ",
                            targetColor, "\"" + cleanTarget + "\"",
                            textColor, ".");
                } else {
                    ui.addMessage(
                            1,
                            actorColor, "\"" + actorName + "\"",
                            textColor, " " + div.currentIntent.mediumPhrase + ".");
                }
            }
        }
    }

    /**
     * Appends {@code [<telemetryTag>]} after quoted division names in OTC file-log lines when
     * an unambiguous division match exists across active battlegroups (HUD text remains untouched).
     */
    private static String appendDivisionTelemetryTagsForLog(BattleGroupState actorGroup, String text) {
        if (text == null || text.indexOf('"') < 0) return text;
        java.util.List<BattleGroupState> groups = new java.util.ArrayList<>(4);
        if (actorGroup != null) groups.add(actorGroup);
        BattleGroupState pG = BattlefieldFirepowerEvaluator.activePlayerGroupRef;
        BattleGroupState aG = BattlefieldFirepowerEvaluator.activeAlliedGroupRef;
        BattleGroupState eG = BattlefieldFirepowerEvaluator.activeEnemyGroupRef;
        if (pG != null && !groups.contains(pG)) groups.add(pG);
        if (aG != null && !groups.contains(aG)) groups.add(aG);
        if (eG != null && !groups.contains(eG)) groups.add(eG);
        if (groups.isEmpty()) return text;

        StringBuilder out = new StringBuilder(text.length() + 32);
        int idx = 0;
        while (idx < text.length()) {
            int q1 = text.indexOf('"', idx);
            if (q1 < 0) {
                out.append(text, idx, text.length());
                break;
            }
            int q2 = text.indexOf('"', q1 + 1);
            if (q2 < 0) {
                out.append(text, idx, text.length());
                break;
            }
            out.append(text, idx, q2 + 1);
            String quotedName = text.substring(q1 + 1, q2);
            DivisionState matched = resolveDivisionForOtcLogQuote(actorGroup, groups, text, q1, quotedName);
            if (matched != null) {
                out.append(" [").append(matched.getTelemetryTag()).append("]");
            }
            idx = q2 + 1;
        }
        return out.toString();
    }

    private static DivisionState resolveDivisionForOtcLogQuote(
            BattleGroupState actorGroup,
            java.util.List<BattleGroupState> groups,
            String fullText,
            int quoteStart,
            String quotedName) {
        if (quotedName == null || quotedName.isEmpty()) return null;
        String before = fullText.substring(Math.max(0, quoteStart - 28), quoteStart).toLowerCase(java.util.Locale.ROOT);
        boolean likelyEnemyTarget = before.contains("against ")
                || before.contains("strike ")
                || before.contains("envelop ")
                || before.contains("on ")
                || before.contains("into ")
                || before.contains("target ")
                || before.contains("fix ")
                || before.contains("of ");
        int actorSide = actorGroup != null ? actorGroup.side : 0;
        DivisionState sameSideMatch = null;
        DivisionState oppSideMatch = null;
        for (BattleGroupState g : groups) {
            if (g == null || g.divisions == null) continue;
            for (DivisionState d : g.divisions) {
                if (d == null || d.displayName == null) continue;
                String dDyn = DivisionNomenclature.resolveDynamicDivisionDisplayName(
                        d.nomenclatureCategory, d.archetype, d.divisionNumber, d.displayName);
                if (quotedName.equals(d.displayName) || quotedName.equals(dDyn)) {
                    if (d.side == actorSide) {
                        if (sameSideMatch == null || (actorGroup != null && g == actorGroup)) {
                            sameSideMatch = d;
                        }
                    } else if (oppSideMatch == null) {
                        oppSideMatch = d;
                    }
                }
            }
        }
        if (sameSideMatch != null && oppSideMatch != null) {
            return likelyEnemyTarget ? oppSideMatch : sameSideMatch;
        }
        return oppSideMatch != null ? oppSideMatch : sameSideMatch;
    }

    private static Color resolveTargetColor(DivisionState actor, String targetLabel) {
        if (targetLabel.startsWith("Enemy ")) {
            return safeNegativeHighlightColor();
        }
        if (actor.currentIntent == DivisionIntentType.TAKE_SCREENING_STATION
                || actor.currentIntent == DivisionIntentType.REINFORCE_DIVISION
                || actor.currentIntent == DivisionIntentType.HAUL_OUT_TO_VENT
                || actor.currentIntent == DivisionIntentType.RUN_THE_GAUNTLET) {
            return (actor.side == 0) ? safePositiveHighlightColor() : safeNegativeHighlightColor();
        }
        if (actor.currentIntent == DivisionIntentType.TAKE_AND_HOLD) {
            return safeHighlightColor();
        }
        return (actor.side == 0) ? safeNegativeHighlightColor() : safeBrightPlayerColor();
    }

    public static String formatMediumOtcPhase(DivisionModel.BattlePhase phase) {
        if (phase == null) return "Command";
        switch (phase) {
            case APPROACH:
                return "Approach";
            case GENERAL_ENGAGEMENT:
                return "Engagement";
            case COORDINATED_STRIKE:
                return "Coord. Strike";
            case REINFORCE_THE_LINE:
                return "Reinforce Line";
            case GENERAL_CHASE:
                return "General Chase";
            case FIGHTING_RETIREMENT:
                return "Retirement";
            default:
                return phase.displayName;
        }
    }

    public static String formatMinimalOtcPhase(DivisionModel.BattlePhase phase) {
        if (phase == null) return "OTC";
        switch (phase) {
            case APPROACH:
                return "Phase: Approach";
            case GENERAL_ENGAGEMENT:
                return "Phase: Engage";
            case COORDINATED_STRIKE:
                return "Phase: Strike";
            case REINFORCE_THE_LINE:
                return "Phase: Reinforce";
            case GENERAL_CHASE:
                return "Phase: Chase";
            case FIGHTING_RETIREMENT:
                return "Phase: Retire";
            default:
                return "Phase: " + phase.displayName;
        }
    }

    public static String formatMediumOtcDirective(String directiveSummary) {
        if (directiveSummary == null || directiveSummary.isEmpty()) return "";
        return directiveSummary
                .replace(", to take objectives and gain contact.", ".")
                .replace("; divisions engaging assigned targets.", ".")
                .replace("Synchronizing missile and carrier strike wings on ", "Strike wings -> ")
                .replace("Holding fire distribution; moving support to relieve ", "Relieving ")
                .replace("Enemy line broken; all fast divisions press the pursuit.", "Enemy broken; pursue.")
                .replace("Conducting fighting withdrawal toward reserve rally line.", "Fighting withdrawal.");
    }

    public static String formatMediumOtcOrder(String orderText) {
        if (orderText == null || orderText.isEmpty()) return "";
        String s = orderText
                .replace("Time-on-target strike: ", "ToT Strike: ")
                .replace(" division(s) to marshal against ", " div(s) marshal vs ")
                .replace(" division to marshal", " div marshal")
                .replace("Execute: ", "Execute Strike: ")
                .replace(" division(s) strike ", " div(s) -> ")
                .replace(" together", "")
                .replace("Supporting divisions envelop ", "Envelop ")
                .replace(" from port and starboard.", " (pincer).")
                .replace("Committing the reserve: ", "Commit Reserve: ")
                .replace("Reserve committed: ", "Commit Reserve: ")
                .replace(" advances to exploit.", " -> exploit.");
        int parenIdx = s.indexOf(" (");
        if (parenIdx > 0 && s.endsWith(").")) {
            s = s.substring(0, parenIdx) + ".";
        } else if (parenIdx > 0 && s.endsWith(")")) {
            s = s.substring(0, parenIdx);
        }
        return s;
    }

    public static String formatMinimalOtcOrder(String orderText) {
        if (orderText == null || orderText.isEmpty()) return "";
        int q1 = orderText.indexOf('"');
        int q2 = (q1 >= 0) ? orderText.indexOf('"', q1 + 1) : -1;
        String firstQuoted = (q1 >= 0 && q2 > q1) ? orderText.substring(q1, q2 + 1) : "";
        if (orderText.startsWith("Time-on-target strike:")) {
            return firstQuoted.isEmpty() ? "ToT Marshal" : ("ToT Marshal -> " + firstQuoted);
        }
        if (orderText.startsWith("Execute:")) {
            return firstQuoted.isEmpty() ? "Execute Strike!" : ("Execute Strike -> " + firstQuoted);
        }
        if (orderText.startsWith("Feigned Retreat [SPRING TRAP]:")) {
            return firstQuoted.isEmpty() ? "Feigned Retreat: Spring Trap!" : ("Feigned Retreat: Spring Trap (" + firstQuoted + ")!");
        }
        if (orderText.startsWith("Feigned Retreat")) {
            return firstQuoted.isEmpty() ? "Feigned Retreat (Lure)" : ("Feigned Retreat (Lure): " + firstQuoted);
        }
        if (orderText.startsWith("Setpiece [")) {
            int closeBracket = orderText.indexOf(']');
            String spTag = (closeBracket > 0) ? orderText.substring(0, closeBracket + 1) : "Setpiece";
            return firstQuoted.isEmpty() ? spTag : (spTag + " -> " + firstQuoted);
        }
        if (orderText.startsWith("Tactical Retreat [Trade Space for Time]:")) {
            return firstQuoted.isEmpty() ? "Trade Space for Time" : ("Trade Space <- " + firstQuoted);
        }
        if (orderText.startsWith("Battle sequence")) {
            if (orderText.contains("Feigned Retreat -> synchronized Alpha Strike")) {
                return firstQuoted.isEmpty() ? "Battle Sequence: Alpha Strike!" : ("Battle Sequence: Alpha Strike -> " + firstQuoted);
            }
            if (orderText.contains("Feigned Retreat lure")) {
                return firstQuoted.isEmpty() ? "Battle Sequence: Feigned Retreat" : ("Battle Sequence: Feigned Retreat -> " + firstQuoted);
            }
            return firstQuoted.isEmpty() ? "Battle Sequence: Trade Space" : ("Battle Sequence: Trade Space <- " + firstQuoted);
        }
        if (orderText.startsWith("Line passing:")) {
            return firstQuoted.isEmpty() ? "Line Pass Cover" : ("Line Pass: " + firstQuoted + " covers withdrawal");
        }
        if (orderText.startsWith("Committing the reserve") || orderText.startsWith("Reserve committed:")) {
            return firstQuoted.isEmpty() ? "Commit Reserve" : ("Reserve -> " + firstQuoted);
        }
        if (orderText.contains("reinforce")) {
            return firstQuoted.isEmpty() ? "Reinforce Line" : ("Reinforce -> " + firstQuoted);
        }
        if (orderText.startsWith("Supporting divisions envelop")) {
            return firstQuoted.isEmpty() ? "Envelop Target" : ("Pincer -> " + firstQuoted);
        }
        if (orderText.contains(SpecialOtc.TRANSCENDENT)) return "Transcendent OTC active";
        if (orderText.contains("assumes Battle Group command") || orderText.contains("assumes Convergence OTC")) {
            return "Convergence OTC active";
        }
        return formatMediumOtcOrder(orderText);
    }
}