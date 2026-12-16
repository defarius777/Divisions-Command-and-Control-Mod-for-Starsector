package divisionai;

import com.fs.starfarer.api.BaseModPlugin;
import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.campaign.SectorAPI;

/** Mod plugin initializing campaign Permanent Divisions, Fleet Screen Fleet Doctrine & Fleet Organization buttons, and Combat C2 AI for Divisions: Command and Control. */
public class DivisionAIModPlugin extends BaseModPlugin {

    @Override
    public void onApplicationLoad() throws Exception {
        ClassLoader cl = DivisionAIModPlugin.class.getClassLoader();
        boolean uiOk = DivisionDeploymentDialogOrganizer.verifyObfuscatedHandles(cl);
        boolean combatOk = DivisionCommanderAI.verifyCombatObfuscatedHandles(cl);
        boolean audioOk = DynamicBattleMusicController.verifyAudioHandles();
        boolean settingsOk = DivisionAISettings.verifySettingsObfuscatedHandles(cl);
        if (!uiOk || !combatOk || !audioOk || !settingsOk) {
            Global.getLogger(DivisionAIModPlugin.class).warn(String.format(
                    "[DivisionAI] Startup obfuscated MethodHandle check: ui=%b, combat=%b, audio=%b, settings=%b (graceful fallback active where false).",
                    uiOk, combatOk, audioOk, settingsOk));
        }
        DivisionAISettings.migrateLegacyBattleMusicLunaSettings();
        DivisionAISettings.captureBaselineFleetAndBattleSettings();
        DivisionAISettings.applyFleetAndBattleSizeOverrides();
        Global.getLogger(DivisionAIModPlugin.class).info("Divisions: Command and Control v1.26a loaded: Conduct of Battle, 24 Division Archetypes, Campaign Permanent Divisions, Faction Division Record Tables, Cultural Nomenclature & Battlespace Routing active.");
    }

    @Override
    public void onNewGameAfterTimePass() {
        SectorAPI sector = Global.getSector();
        if (sector != null) {
            FactionFleetDoctrines.onGameLoad(sector);
        }
    }

    @Override
    public void onAboutToStartGeneratingCodex() {
        DivisionCodexSetup.onAboutToStartGeneratingCodex();
    }

    @Override
    public void onCodexDataGenerated() {
        DivisionCodexSetup.onCodexDataGenerated();
    }

    @Override
    public void onGameLoad(boolean newGame) {
        CombatPhysicsProfile.invalidateGlobalSpecCache();
        FactionFleetDoctrines.invalidateDoctrineCache();
        EncounterOrders.clear();
        DivisionAISharedData.onGameLoad();
        DivisionAISettings.applyFleetAndBattleSizeOverrides();
        SectorAPI sector = Global.getSector();
        if (sector != null) {
            PermanentDivisionManager.ensureInitializedForPlayerFleet();
            PermanentDivisionManager.migrateAutoStandoffToGunRange();
            PermanentDivisionManager.migrateDoctrineStandoffToMatchGunsDefault(newGame);
            PermanentDivisionManager.syncDoctrineAndDivisionDefaultsWithPhysicsScale();
            PermanentDivisionManager.migrateDivisionNamesToNavalTerms();
            PermanentDivisionManager.migrateFleetWideFormationDefaultToAuto();
            DivisionNomenclature.sanitizePersistentNamingData(sector);
            FactionFleetDoctrines.onGameLoad(sector);
            DivisionAISettings.consumePendingReinitOnGameLoad();
            sector.removeTransientScriptsOfClass(DivisionFleetTabInjector.class);
            sector.addTransientScript(new DivisionFleetTabInjector());
        }
    }

    @Override
    public void beforeGameSave() {
        DivisionAICombatPlugin.flushPendingBattleSummaryIfNeeded();
        SectorAPI sector = Global.getSector();
        if (sector != null) {
            DivisionNomenclature.sanitizePersistentNamingData(sector);
            FactionFleetDoctrines.onBeforeGameSave(sector);
        }
    }
}
