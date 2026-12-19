package divisionai.sim;

import java.io.IOException;
import java.io.InputStream;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/** Each invocation owns a fresh engine. The class resources stay unchanged on disk. */
final class FleetOverrideTest {
    private static final String SETTINGS = "com.fs.starfarer.settings.StarfarerSettings";

    static void run(URL[] urls, boolean repaired) throws Exception {
        try (URLClassLoader engine = new URLClassLoader(urls, ClassLoader.getPlatformClassLoader()) {
            @Override protected Class<?> findClass(String name) throws ClassNotFoundException {
                if (!repaired || !SETTINGS.equals(name)) return super.findClass(name);
                try (InputStream stream = getResourceAsStream(name.replace('.', '/') + ".class")) {
                    // A modern launcher can replace dotted field names before defining the class.
                    String raw = new String(stream.readAllBytes(), StandardCharsets.ISO_8859_1);
                    byte[] changed = raw.replace("Object.new", "Object_new").replace("new.new", "new_new")
                            .getBytes(StandardCharsets.ISO_8859_1);
                    return defineClass(name, changed, 0, changed.length);
                } catch (IOException ex) {
                    throw new ClassNotFoundException(name, ex);
                }
            }
        }) {
            exercise(engine);
        }
    }

    @SuppressWarnings("unchecked")
    private static void exercise(ClassLoader engine) throws Exception {
        Class<?> settings = engine.loadClass(SETTINGS);
        Class<?> json = engine.loadClass("org.json.JSONObject");
        for (Field field : settings.getDeclaredFields()) {
            if (field.getType() == json) {
                field.setAccessible(true);
                field.set(null, json.getConstructor().newInstance());
            }
        }
        var ctor = engine.loadClass(SETTINGS + "$1").getDeclaredConstructor();
        ctor.setAccessible(true);
        Object api = ctor.newInstance();
        Class<?> apiType = engine.loadClass("com.fs.starfarer.api.SettingsAPI");
        engine.loadClass("com.fs.starfarer.api.Global").getMethod("setSettings", apiType).invoke(null, api);
        Class<?> mod = engine.loadClass("divisionai.DivisionAISettings");
        var apply = mod.getMethod("applyFleetAndBattleSizeOverrides");
        var raw = mod.getMethod("applyRawFleetAndBattleValues", int.class, int.class, int.class,
                int.class, int.class, int.class, int.class);
        var live = apiType.getMethod("getMaxShipsInFleet");
        var config = apiType.getMethod("getInt", String.class);
        Field input = mod.getDeclaredField("liveSettingOverrides");
        input.setAccessible(true);
        Map<String, Object> sliders = (Map<String, Object>) input.get(null);
        sliders.put("divai_override_fleet_battle_size", true);
        sliders.put("divai_max_ships_in_fleet", 65);
        sliders.put("divai_max_ships_in_ai_fleet", 60);
        sliders.put("divai_max_battle_size", 850);
        raw.invoke(null, 400, 400, 200, 35, 40, 15, 8);
        require((int) live.invoke(api) == 35, "initial live setter");
        apply.invoke(null);
        require((int) live.invoke(api) == 65 && (int) config.invoke(api, "maxShipsInAIFleet") == 60,
                "initial player and AI overrides");
        raw.invoke(null, 400, 400, 200, 35, 40, 15, 8);
        apply.invoke(null);
        require((int) live.invoke(api) == 65, "same inputs after engine reset");
        Field setter = mod.getDeclaredField("setMaxShipsInFleetStaticHandle");
        setter.setAccessible(true);
        setter.set(null, MethodHandles.empty(MethodType.methodType(void.class, float.class)));
        sliders.put("divai_max_ships_in_fleet", 75);
        sliders.put("divai_max_battle_size", 900);
        apply.invoke(null);
        require((int) apiType.getMethod("getBattleSize").invoke(api) == 900, "independent battle size");
        apply.invoke(null);
        require((int) live.invoke(api) == 75 && (int) config.invoke(api, "maxShipsInFleet") == 75,
                "retry after silent failure");
        setter.set(null, MethodHandles.empty(MethodType.methodType(void.class, float.class)));
        sliders.put("divai_override_fleet_battle_size", false);
        apply.invoke(null);
        apply.invoke(null);
        require((int) live.invoke(api) == 35 && (int) config.invoke(api, "maxShipsInFleet") == 35
                && (int) config.invoke(api, "maxShipsInAIFleet") == 40
                && (int) apiType.getMethod("getBattleSize").invoke(api) == 400, "retry baseline restoration");
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
