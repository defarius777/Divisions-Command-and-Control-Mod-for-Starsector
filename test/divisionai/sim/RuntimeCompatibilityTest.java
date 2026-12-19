package divisionai.sim;

import com.fs.starfarer.api.combat.ShipAIPlugin;
import divisionai.ShipCaptainAI;
import java.lang.reflect.Proxy;

/** Runs in fresh JVMs, never replacing API classes in the main simulation suite. */
public final class RuntimeCompatibilityTest {
    public static void main(String[] args) throws Exception {
        ShipCaptainAI captain = new ShipCaptainAI(null, null);
        boolean[] visited = {false};
        boolean[] gotConfig = {false};
        ShipAIPlugin outer = (ShipAIPlugin) Proxy.newProxyInstance(ShipAIPlugin.class.getClassLoader(),
                new Class<?>[]{ShipAIPlugin.class}, (proxy, method, values) -> {
                    if (method.getName().equals("getConfig")) {
                        visited[0] = true;
                        gotConfig[0] = captain.getConfig() != null;
                    }
                    return null;
                });
        var probe = ShipCaptainAI.class.getDeclaredMethod("delegationChainContainsSelf", ShipAIPlugin.class);
        probe.setAccessible(true);
        if (!(boolean) probe.invoke(captain, outer) || !visited[0]
                || (!Boolean.getBoolean("divisionai.test.rejectNullShip") && !gotConfig[0])) {
            throw new AssertionError("Captain failed to detect the delegating wrapper");
        }
        System.out.println("[PASS] Ship-only config API: captain startup and delegation, sentinel=" + gotConfig[0]);
    }
}
