package divisionai;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.combat.ShipVariantAPI;
import com.fs.starfarer.api.fleet.FleetMemberAPI;
import com.fs.starfarer.api.graphics.SpriteAPI;
import com.fs.starfarer.api.ui.PositionAPI;
import java.awt.Color;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Shared optimized renderer for Starsector's native {@code FleetMember} ship preview
 * ({@code com.fs.starfarer.title.Object.oO0O} / cross-platform equivalent resolved via
 * {@link ObfuscatedBytecodeBridge#resolveFleetMemberShipPreviewClass(ClassLoader)}).
 *
 * <p>Provides:
 * <ul>
 *   <li>Zero {@code java.lang.reflect.*} usage (pure {@link MethodHandles} + bytecode resolution).</li>
 *   <li>Zero OpenGL attribute-stack push/pop driver stalls.</li>
 *   <li>Per-instance preview cache keyed by member ID + visual state signature (fitted weapons,
 *       hullmods / D-mods, modules, fighter count, hull fraction, disabled/mothball state).</li>
 *   <li>Per-frame {@link #advanceAll(float)} keep-alive calling {@code advance(float)} on active
 *       cached previews so {@code CombatEngine.cleanUpShipsInHolo()} never destroys cached
 *       {@code Ship[]} entities and OpenGL display lists between frames.</li>
 *   <li>Explicit {@link #cleanupAll()} lifecycle teardown to free {@code Ship[]} and OpenGL display lists.</li>
 *   <li>Automatic static hull sprite fallback when native previews are unavailable (e.g. headless tests).</li>
 * </ul>
 */
public final class FleetMemberPreviewRenderer {

    public static final Color SHIP_PREVIEW_TINT_NORMAL = Color.WHITE;
    public static final Color SHIP_PREVIEW_TINT_DISABLED = new Color(125, 125, 125, 255);
    public static final float DEFAULT_SCALE_DOWN_SMALLER_SHIPS_MAGNITUDE = 0.35f;

    private static final class CachedShipPreview {
        final String memberId;
        Object previewInstance;
        int stateSignature;

        CachedShipPreview(String memberId, Object previewInstance, int stateSignature) {
            this.memberId = memberId;
            this.previewInstance = previewInstance;
            this.stateSignature = stateSignature;
        }
    }

    static final class NativeFleetMemberPreviewBridge {
        private static volatile boolean initialized = false;
        private static volatile ClassLoader initializedClassLoader = null;
        private static volatile boolean available = false;
        private static Class<?> fleetMemberClass;
        private static Class<?> previewClass;
        private static MethodHandle ctorHandle;
        private static MethodHandle getStatusHandle;
        private static MethodHandle updateWithStatusHandle;
        private static MethodHandle setScissorHandle;
        private static MethodHandle setScaleDownMagHandle;
        private static MethodHandle setShowDestroyedFightersHandle;
        private static MethodHandle makeLookDisabledHandle;
        private static MethodHandle advanceHandle;
        private static MethodHandle renderHandle;
        private static MethodHandle cleanupHandle;

        static boolean ensureInitialized(ClassLoader cl) {
            ClassLoader effCl = (cl != null) ? cl : FleetMemberPreviewRenderer.class.getClassLoader();
            if (initialized && initializedClassLoader == effCl) return available;
            synchronized (NativeFleetMemberPreviewBridge.class) {
                if (initialized && initializedClassLoader == effCl) return available;
                try {
                    Class<?> fmCls = Class.forName("com.fs.starfarer.campaign.fleet.FleetMember", false, effCl);
                    Class<?> fmsCls = Class.forName("com.fs.starfarer.campaign.fleet.FleetMemberStatus", false, effCl);
                    Class<?> prvCls = ObfuscatedBytecodeBridge.resolveFleetMemberShipPreviewClass(effCl);
                    if (prvCls == null) {
                        available = false;
                        return false;
                    }
                    MethodHandles.Lookup lookup = MethodHandles.publicLookup();

                    MethodHandle ctor = lookup.findConstructor(prvCls, MethodType.methodType(void.class, fmCls))
                            .asType(MethodType.methodType(Object.class, Object.class));
                    MethodHandle getSt = lookup.findVirtual(fmCls, "getStatus", MethodType.methodType(fmsCls))
                            .asType(MethodType.methodType(Object.class, Object.class));
                    MethodHandle updSt = lookup.findVirtual(prvCls, "updateWithStatus", MethodType.methodType(void.class, fmCls, fmsCls))
                            .asType(MethodType.methodType(void.class, Object.class, Object.class, Object.class));
                    MethodHandle setSc = lookup.findVirtual(prvCls, "setScissor", MethodType.methodType(void.class, boolean.class))
                            .asType(MethodType.methodType(void.class, Object.class, boolean.class));
                    MethodHandle setMag = lookup.findVirtual(prvCls, "setScaleDownSmallerShipsMagnitude", MethodType.methodType(void.class, float.class))
                            .asType(MethodType.methodType(void.class, Object.class, float.class));
                    MethodHandle setShowFtr = lookup.findVirtual(prvCls, "setShowDestroyedFighters", MethodType.methodType(void.class, boolean.class))
                            .asType(MethodType.methodType(void.class, Object.class, boolean.class));
                    MethodHandle mkDis = lookup.findVirtual(prvCls, "makeLookDisabled", MethodType.methodType(void.class))
                            .asType(MethodType.methodType(void.class, Object.class));
                    MethodHandle adv = lookup.findVirtual(prvCls, "advance", MethodType.methodType(void.class, float.class))
                            .asType(MethodType.methodType(void.class, Object.class, float.class));
                    MethodHandle rnd = lookup.findVirtual(
                                    prvCls,
                                    "render",
                                    MethodType.methodType(
                                            void.class,
                                            float.class,
                                            float.class,
                                            float.class,
                                            float.class,
                                            float.class,
                                            Color.class,
                                            boolean.class))
                            .asType(MethodType.methodType(
                                    void.class,
                                    Object.class,
                                    float.class,
                                    float.class,
                                    float.class,
                                    float.class,
                                    float.class,
                                    Color.class,
                                    boolean.class));
                    MethodHandle cln = lookup.findVirtual(prvCls, "cleanup", MethodType.methodType(void.class))
                            .asType(MethodType.methodType(void.class, Object.class));

                    fleetMemberClass = fmCls;
                    previewClass = prvCls;
                    ctorHandle = ctor;
                    getStatusHandle = getSt;
                    updateWithStatusHandle = updSt;
                    setScissorHandle = setSc;
                    setScaleDownMagHandle = setMag;
                    setShowDestroyedFightersHandle = setShowFtr;
                    makeLookDisabledHandle = mkDis;
                    advanceHandle = adv;
                    renderHandle = rnd;
                    cleanupHandle = cln;
                    available = true;
                } catch (Throwable ignored) {
                    available = false;
                } finally {
                    initializedClassLoader = effCl;
                    initialized = true;
                }
            }
            return available;
        }

        static boolean isAvailable() {
            return available;
        }

        static Object createConfiguredPreview(
                FleetMemberAPI member,
                boolean disabledLook,
                float scaleDownMagnitude) throws Throwable {
            Object preview = ctorHandle.invokeExact((Object) member);
            setScissorHandle.invokeExact(preview, false);
            setScaleDownMagHandle.invokeExact(preview, scaleDownMagnitude);
            Object status = getStatusHandle.invokeExact((Object) member);
            if (status != null) {
                updateWithStatusHandle.invokeExact(preview, (Object) member, status);
            }
            if (disabledLook) {
                setShowDestroyedFightersHandle.invokeExact(preview, true);
                makeLookDisabledHandle.invokeExact(preview);
            }
            // Register with CombatEngine.doNotCleanupThisFrame immediately so cleanUpShipsInHolo()
            // never destroys this preview's Ship[] and OpenGL display list between frames.
            safeAdvance(preview, 0f);
            return preview;
        }

        static boolean safeAdvance(Object previewInstance, float amount) {
            if (previewInstance == null || advanceHandle == null) return false;
            try {
                advanceHandle.invokeExact(previewInstance, amount);
                return true;
            } catch (Throwable ignored) {
                return false;
            }
        }

        static void safeCleanup(Object previewInstance) {
            if (previewInstance == null || cleanupHandle == null) return;
            try {
                cleanupHandle.invokeExact(previewInstance);
            } catch (Throwable ignored) {
            }
        }
    }

    private final Map<String, CachedShipPreview> previewCache = new LinkedHashMap<>();
    private CachedShipPreview transientGhostPreview = null;
    private final float scaleDownSmallerShipsMagnitude;
    private int totalPreviewsCreated = 0;
    private int totalPreviewsAdvanced = 0;

    public FleetMemberPreviewRenderer() {
        this(DEFAULT_SCALE_DOWN_SMALLER_SHIPS_MAGNITUDE);
    }

    public FleetMemberPreviewRenderer(float scaleDownSmallerShipsMagnitude) {
        this.scaleDownSmallerShipsMagnitude = scaleDownSmallerShipsMagnitude;
    }

    /**
     * Verifies that Starsector's native {@code FleetMember} ship preview class and all 10 unobfuscated
     * {@link MethodHandle}s (including {@code advance(float)} keep-alive for {@code cleanUpShipsInHolo()})
     * bind cleanly against the active obfuscated {@code starfarer_obf.jar} without requiring an OpenGL context.
     */
    public static boolean verifyNativeShipPreviewBridgeForTests(ClassLoader cl) {
        return NativeFleetMemberPreviewBridge.ensureInitialized(cl)
                && NativeFleetMemberPreviewBridge.previewClass != null
                && NativeFleetMemberPreviewBridge.ctorHandle != null
                && NativeFleetMemberPreviewBridge.advanceHandle != null
                && NativeFleetMemberPreviewBridge.renderHandle != null
                && NativeFleetMemberPreviewBridge.updateWithStatusHandle != null
                && NativeFleetMemberPreviewBridge.cleanupHandle != null;
    }

    public static boolean isNativePreviewAvailable(ClassLoader cl) {
        return NativeFleetMemberPreviewBridge.ensureInitialized(cl);
    }

    public static boolean isNativeFleetMember(FleetMemberAPI member) {
        if (member == null) return false;
        ClassLoader cl = member.getClass().getClassLoader();
        return NativeFleetMemberPreviewBridge.ensureInitialized(cl)
                && NativeFleetMemberPreviewBridge.fleetMemberClass != null
                && NativeFleetMemberPreviewBridge.fleetMemberClass.isInstance(member);
    }

    /**
     * Calls {@code advance(dt)} on every active cached preview so {@code CombatEngine.cleanUpShipsInHolo()}
     * preserves their {@code Ship[]} entities and compiled OpenGL display lists across frames.
     */
    public int advanceAll(float amount) {
        return advanceVisible(amount, null);
    }

    /**
     * Calls {@code advance(dt)} ONLY on currently active/visible cached previews whose member keys are
     * contained in {@code visibleKeys} (or all cached previews when {@code visibleKeys == null}).
     * Visible tiles keep their compiled OpenGL display lists and {@code Ship[]} hot across
     * {@code CombatEngine.cleanUpShipsInHolo()}, while scrolled-away off-screen tiles are released
     * automatically and rebuilt lazily when scrolled back into view.
     */
    public int advanceVisible(float amount, Set<String> visibleKeys) {
        if (!NativeFleetMemberPreviewBridge.isAvailable()) return 0;
        float dt = Float.isFinite(amount) ? Math.max(0f, amount) : 0f;
        int advancedCount = 0;
        for (Map.Entry<String, CachedShipPreview> mapEntry : previewCache.entrySet()) {
            if (visibleKeys != null && !visibleKeys.contains(mapEntry.getKey())) {
                continue;
            }
            CachedShipPreview entry = mapEntry.getValue();
            if (entry != null && entry.previewInstance != null) {
                if (NativeFleetMemberPreviewBridge.safeAdvance(entry.previewInstance, dt)) {
                    totalPreviewsAdvanced++;
                    advancedCount++;
                }
            }
        }
        if (visibleKeys == null && transientGhostPreview != null && transientGhostPreview.previewInstance != null) {
            if (NativeFleetMemberPreviewBridge.safeAdvance(transientGhostPreview.previewInstance, dt)) {
                totalPreviewsAdvanced++;
                advancedCount++;
            }
        }
        return advancedCount;
    }

    /**
     * Destroys all cached native previews ({@code cleanup()} freeing {@code Ship[]} and OpenGL display lists)
     * and clears the cache. Must be called whenever the owning dialog closes or resets.
     */
    public void cleanupAll() {
        for (CachedShipPreview entry : previewCache.values()) {
            if (entry != null) {
                NativeFleetMemberPreviewBridge.safeCleanup(entry.previewInstance);
            }
        }
        previewCache.clear();
        if (transientGhostPreview != null) {
            NativeFleetMemberPreviewBridge.safeCleanup(transientGhostPreview.previewInstance);
            transientGhostPreview = null;
        }
    }

    /**
     * Renders a {@link FleetMemberAPI} centered at {@code (centerX, centerY)} within {@code maxW x maxH}
     * using the cached native ship preview (fitted weapons, D-mod damage decals, modules, fighter wings,
     * and hull/mothball state), automatically falling back to {@link #renderFallbackHullSprite} when
     * native previews are unavailable.
     */
    public boolean renderMemberPreview(
            FleetMemberAPI member,
            String memberKey,
            boolean disabledLook,
            int visualSignature,
            float centerX,
            float centerY,
            float maxW,
            float maxH,
            float alpha) {
        if (member == null) return false;
        if (tryRenderNativeShipPreview(
                member, memberKey, disabledLook, visualSignature, centerX, centerY, maxW, maxH, alpha)) {
            return true;
        }
        renderFallbackHullSprite(member, disabledLook, centerX, centerY, maxW, maxH, alpha);
        return false;
    }

    /**
     * Renders a single transient drag-ghost preview (reusing one dedicated preview slot to avoid
     * churning the main tile cache).
     */
    public void renderTransientGhostPreview(
            FleetMemberAPI member,
            float centerX,
            float centerY,
            float maxW,
            float maxH,
            float alpha) {
        if (member == null) return;
        boolean disabledLook = member.isMothballed() || !safeCanBeDeployed(member);
        try {
            ClassLoader cl = member.getClass().getClassLoader();
            if (NativeFleetMemberPreviewBridge.ensureInitialized(cl)
                    && NativeFleetMemberPreviewBridge.fleetMemberClass.isInstance(member)) {
                String mId = member.getId() != null ? member.getId() : "";
                int sig = computeMemberVisualSignature(member, disabledLook);
                if (transientGhostPreview == null
                        || !mId.equals(transientGhostPreview.memberId)
                        || transientGhostPreview.previewInstance == null
                        || transientGhostPreview.stateSignature != sig) {
                    if (transientGhostPreview != null) {
                        NativeFleetMemberPreviewBridge.safeCleanup(transientGhostPreview.previewInstance);
                    }
                    Object prv = NativeFleetMemberPreviewBridge.createConfiguredPreview(
                            member, disabledLook, scaleDownSmallerShipsMagnitude);
                    transientGhostPreview = new CachedShipPreview(mId, prv, sig);
                    totalPreviewsCreated++;
                }
                Color tint = disabledLook ? SHIP_PREVIEW_TINT_DISABLED : SHIP_PREVIEW_TINT_NORMAL;
                NativeFleetMemberPreviewBridge.renderHandle.invokeExact(
                        transientGhostPreview.previewInstance,
                        centerX - maxW * 0.5f,
                        centerY - maxH * 0.5f,
                        maxW,
                        maxH,
                        Math.max(0f, Math.min(1f, alpha)),
                        tint,
                        false);
                return;
            }
        } catch (Throwable ignored) {
        }
        renderFallbackHullSprite(member, disabledLook, centerX, centerY, maxW, maxH, alpha);
    }

    private boolean tryRenderNativeShipPreview(
            FleetMemberAPI member,
            String memberKey,
            boolean disabledLook,
            int visualSignature,
            float centerX,
            float centerY,
            float maxW,
            float maxH,
            float alpha) {
        if (maxW <= 2f || maxH <= 2f || alpha <= 0.001f) return true;
        try {
            ClassLoader cl = member.getClass().getClassLoader();
            if (!NativeFleetMemberPreviewBridge.ensureInitialized(cl)
                    || !NativeFleetMemberPreviewBridge.fleetMemberClass.isInstance(member)) {
                return false;
            }
            String key = (memberKey != null && !memberKey.isEmpty()) ? memberKey : resolveMemberKey(member);
            CachedShipPreview cached = previewCache.get(key);
            if (cached == null || cached.previewInstance == null || cached.stateSignature != visualSignature) {
                if (cached != null) {
                    NativeFleetMemberPreviewBridge.safeCleanup(cached.previewInstance);
                }
                Object prv = NativeFleetMemberPreviewBridge.createConfiguredPreview(
                        member, disabledLook, scaleDownSmallerShipsMagnitude);
                cached = new CachedShipPreview(key, prv, visualSignature);
                previewCache.put(key, cached);
                totalPreviewsCreated++;
            }
            Color tint = disabledLook ? SHIP_PREVIEW_TINT_DISABLED : SHIP_PREVIEW_TINT_NORMAL;
            NativeFleetMemberPreviewBridge.renderHandle.invokeExact(
                    cached.previewInstance,
                    centerX - maxW * 0.5f,
                    centerY - maxH * 0.5f,
                    maxW,
                    maxH,
                    Math.max(0f, Math.min(1f, alpha)),
                    tint,
                    false);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public int getCacheSize() {
        return previewCache.size();
    }

    public int getTotalPreviewsCreated() {
        return totalPreviewsCreated;
    }

    public int getTotalPreviewsAdvanced() {
        return totalPreviewsAdvanced;
    }

    public void resetStats() {
        totalPreviewsCreated = 0;
        totalPreviewsAdvanced = 0;
    }

    public static String resolveMemberKey(FleetMemberAPI member) {
        if (member == null) return "";
        String id = member.getId();
        if (id != null && !id.isEmpty()) return id;
        return String.valueOf(System.identityHashCode(member));
    }

    public static boolean safeCanBeDeployed(FleetMemberAPI member) {
        if (member == null) return false;
        try {
            return member.canBeDeployedForCombat();
        } catch (Throwable ignored) {
            return true;
        }
    }

    public static int computeMemberVisualSignature(FleetMemberAPI member, boolean disabledLook) {
        if (member == null) return 0;
        int h = disabledLook ? 1231 : 1237;
        if (member.getHullId() != null) {
            h = 31 * h + member.getHullId().hashCode();
        }
        if (member.getStatus() != null) {
            h = 31 * h + Math.round(member.getStatus().getHullFraction() * 20f);
            try {
                int numStatuses = member.getStatus().getNumStatuses();
                h = 31 * h + numStatuses;
                if (numStatuses > 1) {
                    int lim = Math.min(numStatuses, 12);
                    for (int i = 0; i < lim; i++) {
                        h = 31 * h + (member.getStatus().isDetached(i) ? 1 : 0);
                        h = 31 * h + Math.round(member.getStatus().getHullFraction(i) * 10f);
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        ShipVariantAPI v = member.getVariant();
        if (v != null) {
            try {
                Collection<String> slots = v.getFittedWeaponSlots();
                if (slots != null) {
                    for (String s : slots) {
                        if (s == null) continue;
                        h = 31 * h + s.hashCode();
                        String wId = v.getWeaponId(s);
                        if (wId != null) h = 31 * h + wId.hashCode();
                    }
                }
                Collection<String> mods = v.getHullMods();
                if (mods != null) {
                    for (String mod : mods) {
                        if (mod != null) h = 31 * h + mod.hashCode();
                    }
                }
                List<String> modSlots = v.getModuleSlots();
                if (modSlots != null && !modSlots.isEmpty()) {
                    for (int i = 0, n = modSlots.size(); i < n; i++) {
                        String ms = modSlots.get(i);
                        if (ms == null) continue;
                        ShipVariantAPI mv = v.getModuleVariant(ms);
                        if (mv != null && mv.getHullSpec() != null && mv.getHullSpec().getHullId() != null) {
                            h = 31 * h + mv.getHullSpec().getHullId().hashCode();
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return h;
    }

    /**
     * Fast screen-space AABB viewport intersection check used by both Fleet Organization
     * ({@link DivisionEditorDialog}) and Fleet Deployment ({@link DivisionDeploymentDialogOrganizer})
     * to cull off-screen ship tiles before creating or rendering native previews.
     */
    public static boolean isRectIntersectingBounds(PositionAPI itemPos, PositionAPI clipPos, float pad) {
        if (itemPos == null) return false;
        float ix = itemPos.getX();
        float iy = itemPos.getY();
        float iw = itemPos.getWidth();
        float ih = itemPos.getHeight();
        if (clipPos != null && clipPos.getWidth() > 0f && clipPos.getHeight() > 0f) {
            float cx = clipPos.getX();
            float cy = clipPos.getY();
            float cw = clipPos.getWidth();
            float ch = clipPos.getHeight();
            if (ix + iw < cx - pad || ix > cx + cw + pad || iy + ih < cy - pad || iy > cy + ch + pad) {
                return false;
            }
        }
        try {
            if (Global.getSettings() != null) {
                float screenW = Global.getSettings().getScreenWidth();
                float screenH = Global.getSettings().getScreenHeight();
                if (screenW > 0f && screenH > 0f) {
                    if (ix + iw < -pad || ix > screenW + pad || iy + ih < -pad || iy > screenH + pad) {
                        return false;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return true;
    }

    public static void renderFallbackHullSprite(
            FleetMemberAPI member,
            boolean disabledLook,
            float centerX,
            float centerY,
            float maxW,
            float maxH,
            float alpha) {
        if (member == null || member.getHullSpec() == null) return;
        String spriteName = member.getHullSpec().getSpriteName();
        if (spriteName == null || spriteName.isEmpty()) return;

        try {
            SpriteAPI sprite = Global.getSettings().getSprite(spriteName);
            if (sprite == null) return;

            float origW = sprite.getWidth();
            float origH = sprite.getHeight();
            if (origW <= 0f || origH <= 0f) return;
            float origCx = sprite.getCenterX();
            float origCy = sprite.getCenterY();

            float scale = Math.min(maxW / origW, maxH / origH);
            scale = Math.min(scale, 0.85f);
            float drawW = origW * scale;
            float drawH = origH * scale;

            Color oldColor = sprite.getColor();
            float oldAlpha = sprite.getAlphaMult();
            float oldAngle = sprite.getAngle();

            sprite.setSize(drawW, drawH);
            sprite.setCenter(drawW * 0.5f, drawH * 0.5f);
            sprite.setAngle(0f);
            sprite.setColor(disabledLook ? SHIP_PREVIEW_TINT_DISABLED : SHIP_PREVIEW_TINT_NORMAL);
            sprite.setAlphaMult(Math.max(0f, Math.min(1f, alpha)));
            sprite.renderAtCenter(centerX, centerY);

            sprite.setSize(origW, origH);
            sprite.setCenter(origCx, origCy);
            sprite.setAngle(oldAngle);
            sprite.setAlphaMult(oldAlpha);
            if (oldColor != null) {
                sprite.setColor(oldColor);
            }
        } catch (Throwable ignored) {
        }
    }
}
