# Testing Omega in campaign

Use a disposable save or a copy of your campaign. Enable Divisions and Console Commands. With the campaign map open and paused, away from other fleets, open the console (default **Ctrl + Backspace**), paste the entire single line below once, and press Enter. Close the console and unpause. The fleet is hostile and will try to intercept. Reload the original save afterwards: the command creates real campaign entities and is not an undoable simulator fight.

```text
RunCode CampaignFleetAPI p=Global.getSector().getPlayerFleet(); CampaignFleetAPI f=Global.getFactory().createEmptyFleet(Factions.OMEGA,"Omega",true); FleetDataAPI d=f.getFleetData(); for(int i=0;i<2;i++){ FleetMemberAPI m=d.addFleetMember(i==0?"tesseract_Attack":"tesseract_Attack2"); PersonAPI c=Global.getSector().getPluginPicker().pickAICoreOfficerPlugin(Commodities.OMEGA_CORE).createPerson(Commodities.OMEGA_CORE,Factions.OMEGA,new java.util.Random(101L+i)); m.setCaptain(c); if(i==0){f.setCommander(c);d.setFlagship(m);} } f.forceSync(); for(Object o:d.getMembersListCopy()){FleetMemberAPI m=(FleetMemberAPI)o; m.getRepairTracker().setCR(m.getRepairTracker().getMaxCR());} f.getMemoryWithoutUpdate().set(MemFlags.MEMORY_KEY_MAKE_HOSTILE,true); f.getMemoryWithoutUpdate().set(MemFlags.MEMORY_KEY_NO_REP_IMPACT,true); f.getMemoryWithoutUpdate().set(MemFlags.FLEET_FIGHT_TO_THE_LAST,true); p.getContainingLocation().spawnFleet(p,p.getRadius()+f.getRadius()+250f,0f,f); f.addAssignment(FleetAssignment.INTERCEPT,p,2f); Global.getSector().addPing(f,"danger");
```

This uses the vanilla Omega officer plugin, two distinct officers, `tesseract_Attack` and `tesseract_Attack2` at maximum CR. No global faction relationships are changed. The stock `SpawnFleet` command generates a patrol rather than this specific pair.

* In deployment, check that **Enemy Intel** reports two cruisers and **Command scheme and doctrine unknown.** No predicted formation or Convergence link should appear.
* Against a modest deployment one Tesseract keeps normal pressure while its partner attempts a pass. Heavy coverage can delay the maneuver. The exact outcome depends on visibility and positioning.
* Below half hull, even the holding Tesseract can close to attack. High flux can still trigger recovery. To see short contact reports, enable Enemy OTC Signals with Standard or Verbose chatter. The deployment assessment remains unknown.
* Look for `[DivisionAI] Transcendent OTC:` in `starsector.log` to confirm independent helm activation. A released Tesseract or fragment can select a vulnerable ship, recover from high flux and try another approach. Regular command disruption, pursuit and direct orders take priority.
