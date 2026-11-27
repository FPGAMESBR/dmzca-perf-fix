package com.dmzcapf;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.ref.WeakReference;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Lock-free (ClassValue-backed) reflection, capability, and render-plan cache used by
 * rewritten DMZCA, DragonMineZ, and DMZ Ultra bytecode in v1.1.0.
 */
public final class DmzcaReflectionCache {
    private static final Object[] EMPTY_ARGS = new Object[0];
    private static final Class<?>[] EMPTY_CLASSES = new Class<?>[0];
    private static final Class<?> NULL_ARG_MARKER = Void.class;

    private static final String PUPPET_CLASS_NAME = "com.hax.dmzmca.client.NativeMcaPuppet";
    private static final String STATS_DATA_CLASS_NAME = "com.dragonminez.common.stats.StatsData";
    private static final String FIRST_PERSON_MGR_CLASS_NAME = "com.dragonminez.client.render.firstperson.dto.FirstPersonManager";
    private static final String MINECRAFT_CLASS_NAME = "net.minecraft.client.Minecraft";

    // Configurable DMZCA villager hair LOD thresholds (in blocks, squared)
    private static final double HAIR_LOD_CULL_DIST_SQR;
    private static final double HAIR_PUPPET_PIXEL_DETAIL_DIST_SQR;
    private static final double HAIR_PUPPET_MAX_PHYSICS_DIST_SQR;
    private static final double HAIR_PLAYER_PIXEL_DETAIL_DIST_SQR = 1024.0d; // 32 blocks (DMZ default)
    private static final double HAIR_PLAYER_MAX_PHYSICS_DIST_SQR = 2304.0d;  // 48 blocks (DMZ default)
    private static final double HAIR_PLAYER_FULL_PHYSICS_DIST_SQR = 576.0d;  // 24 blocks (DMZ default)

    private static final Method MISSING_METHOD;
    private static final Field MISSING_FIELD;

    /**
     * Automatic Mojmap -> Forge 1.20.1 SRG method alias table.
     * Fixes bugs like KiControlBridge calling CompoundTag.getCompound/putInt/put without SRG fallbacks.
     */
    private static final Map<String, String[]> MOJMAP_TO_SRG_METHODS = Map.ofEntries(
        Map.entry("getCompound", new String[]{"m_128469_"}),
        Map.entry("putInt", new String[]{"m_128405_"}),
        Map.entry("put", new String[]{"m_128365_"}),
        Map.entry("getInt", new String[]{"m_128451_"}),
        Map.entry("getString", new String[]{"m_128461_"}),
        Map.entry("putString", new String[]{"m_128359_"}),
        Map.entry("getBoolean", new String[]{"m_128471_"}),
        Map.entry("putBoolean", new String[]{"m_128379_"}),
        Map.entry("getDouble", new String[]{"m_128459_"}),
        Map.entry("putDouble", new String[]{"m_128347_"}),
        Map.entry("getFloat", new String[]{"m_128457_"}),
        Map.entry("putFloat", new String[]{"m_128350_"}),
        Map.entry("getLong", new String[]{"m_128454_"}),
        Map.entry("putLong", new String[]{"m_128356_"}),
        Map.entry("getShort", new String[]{"m_128448_"}),
        Map.entry("putShort", new String[]{"m_128376_"}),
        Map.entry("getByte", new String[]{"m_128445_"}),
        Map.entry("putByte", new String[]{"m_128344_"}),
        Map.entry("getList", new String[]{"m_128437_"}),
        Map.entry("getUUID", new String[]{"m_20148_", "m_128342_"}),
        Map.entry("putUUID", new String[]{"m_128362_"}),
        Map.entry("hasUUID", new String[]{"m_128403_"}),
        Map.entry("contains", new String[]{"m_128441_", "m_128425_"}),
        Map.entry("remove", new String[]{"m_128473_"}),
        Map.entry("isEmpty", new String[]{"m_128456_", "m_41619_"}),
        Map.entry("copy", new String[]{"m_6426_", "m_41777_"}),
        Map.entry("getAllKeys", new String[]{"m_128431_"}),
        Map.entry("level", new String[]{"m_9236_"}),
        Map.entry("getCommandSenderWorld", new String[]{"m_9236_"}),
        Map.entry("getId", new String[]{"m_19879_"}),
        Map.entry("getName", new String[]{"m_7755_"}),
        Map.entry("getScoreboardName", new String[]{"m_6302_"}),
        Map.entry("getX", new String[]{"m_20185_"}),
        Map.entry("getY", new String[]{"m_20186_"}),
        Map.entry("getZ", new String[]{"m_20189_"}),
        Map.entry("isAlive", new String[]{"m_6084_"}),
        Map.entry("isRemoved", new String[]{"m_213877_"}),
        Map.entry("isSpectator", new String[]{"m_5833_"}),
        Map.entry("isInvisible", new String[]{"m_20145_"}),
        Map.entry("distanceToSqr", new String[]{"m_20280_"})
    );

    /**
     * Automatic Mojmap -> Forge 1.20.1 SRG field alias table (e.g. McaNativeEditorTabs width/height).
     */
    private static final Map<String, String[]> MOJMAP_TO_SRG_FIELDS = Map.of(
        "width", new String[]{"f_96543_"},
        "height", new String[]{"f_96544_"},
        "isClientSide", new String[]{"f_46443_"},
        "tickCount", new String[]{"f_19797_"}
    );

    static {
        int cullBlocks = Math.max(8, Math.min(128, Integer.getInteger("dmzca.hairLodDistanceBlocks", 28)));
        int pixelBlocks = Math.max(4, Math.min(64, Integer.getInteger("dmzca.hairPixelDetailBlocks", 8)));
        int physBlocks = Math.max(4, Math.min(64, Integer.getInteger("dmzca.hairPhysicsBlocks", 12)));
        HAIR_LOD_CULL_DIST_SQR = (double) (cullBlocks * cullBlocks);
        HAIR_PUPPET_PIXEL_DETAIL_DIST_SQR = (double) (pixelBlocks * pixelBlocks);
        HAIR_PUPPET_MAX_PHYSICS_DIST_SQR = (double) (physBlocks * physBlocks);

        try {
            MISSING_METHOD = DmzcaReflectionCache.class.getDeclaredMethod("missingSentinelMethod");
            MISSING_FIELD = DmzcaReflectionCache.class.getDeclaredField("MISSING_SENTINEL_FIELD");
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    @SuppressWarnings("unused")
    private static final Object MISSING_SENTINEL_FIELD = null;

    @SuppressWarnings("unused")
    private static void missingSentinelMethod() {
        // Marker sentinel only; never invoked.
    }

    private static final ClassValue<ClassCache> CLASS_CACHE = new ClassValue<>() {
        @Override
        protected ClassCache computeValue(Class<?> type) {
            return new ClassCache(type);
        }
    };

    private static final ConcurrentHashMap<String, Object> CLASS_FOR_NAME_CACHE = new ConcurrentHashMap<>(64);

    // Lazy constructor for fallback StatsData (used ONLY in the rare case an entity lacks StatsCapability)
    private static volatile Constructor<?> statsDataConstructor;
    private static volatile boolean statsDataConstructorResolved;

    // Lock-free 256-slot immutable FormPartsLayer$Plan cache
    private static final int FORM_PLAN_MASK = 255;
    private static final java.util.concurrent.atomic.AtomicReferenceArray<FormPlanSlot> FORM_PLAN_SLOTS =
        new java.util.concurrent.atomic.AtomicReferenceArray<>(FORM_PLAN_MASK + 1);
    private static volatile PlanHandleHolder planHandleHolder;

    // Lazy MethodHandles for DMZHairLayer distance & FirstPersonManager checks
    private static volatile boolean clientHandlesResolved;
    private static volatile MethodHandle mhFirstPersonCheck;
    private static volatile MethodHandle mhMcGetInstance;
    private static volatile MethodHandle mhMcGetCamera;
    private static volatile MethodHandle mhEntityDistSqr;

    private DmzcaReflectionCache() {
    }

    // -------------------------------------------------------------------------
    // Direct replacements for java.lang.Class.* and CachedReflection.*
    // -------------------------------------------------------------------------

    public static Method[] getMethods(Class<?> cls) {
        if (cls == null) {
            throw new NullPointerException("Class cannot be null");
        }
        return CLASS_CACHE.get(cls).getPublicMethods();
    }

    public static Method[] getDeclaredMethods(Class<?> cls) {
        if (cls == null) {
            throw new NullPointerException("Class cannot be null");
        }
        return CLASS_CACHE.get(cls).getDeclaredMethods();
    }

    public static Method getMethod(Class<?> cls, String name, Class<?>... paramTypes) throws NoSuchMethodException {
        if (cls == null) {
            throw new NullPointerException("Class cannot be null");
        }
        if (name == null) {
            throw new NullPointerException("Method name cannot be null");
        }
        ClassCache cache = CLASS_CACHE.get(cls);
        Object result = (paramTypes == null || paramTypes.length == 0)
            ? cache.getZeroArgPublicMethod(name)
            : cache.getTypedPublicMethod(name, paramTypes);
        if (result instanceof Method m) {
            return m;
        }
        throw (NoSuchMethodException) result;
    }

    public static Method getDeclaredMethod(Class<?> cls, String name, Class<?>... paramTypes) throws NoSuchMethodException {
        if (cls == null) {
            throw new NullPointerException("Class cannot be null");
        }
        if (name == null) {
            throw new NullPointerException("Method name cannot be null");
        }
        ClassCache cache = CLASS_CACHE.get(cls);
        Object result = (paramTypes == null || paramTypes.length == 0)
            ? cache.getZeroArgDeclaredMethod(name)
            : cache.getTypedDeclaredMethod(name, paramTypes);
        if (result instanceof Method m) {
            return m;
        }
        throw (NoSuchMethodException) result;
    }

    public static Field getField(Class<?> cls, String name) throws NoSuchFieldException {
        if (cls == null) {
            throw new NullPointerException("Class cannot be null");
        }
        if (name == null) {
            throw new NullPointerException("Field name cannot be null");
        }
        Object result = CLASS_CACHE.get(cls).getPublicField(name);
        if (result instanceof Field f) {
            return f;
        }
        throw (NoSuchFieldException) result;
    }

    public static Field getDeclaredField(Class<?> cls, String name) throws NoSuchFieldException {
        if (cls == null) {
            throw new NullPointerException("Class cannot be null");
        }
        if (name == null) {
            throw new NullPointerException("Field name cannot be null");
        }
        Object result = CLASS_CACHE.get(cls).getDeclaredField(name);
        if (result instanceof Field f) {
            return f;
        }
        throw (NoSuchFieldException) result;
    }

    public static Class<?> forName(String className) throws ClassNotFoundException {
        if (className == null) {
            throw new NullPointerException("Class name cannot be null");
        }
        Object cached = CLASS_FOR_NAME_CACHE.get(className);
        if (cached == null) {
            cached = resolveClassForName(className);
            Object prev = CLASS_FOR_NAME_CACHE.putIfAbsent(className, cached);
            if (prev != null) {
                cached = prev;
            }
        }
        if (cached instanceof Class<?> cls) {
            return cls;
        }
        throw (ClassNotFoundException) cached;
    }

    private static Object resolveClassForName(String className) {
        ClassLoader primary = DmzcaReflectionCache.class.getClassLoader();
        try {
            return Class.forName(className, true, primary);
        } catch (ClassNotFoundException ignored) {
            ClassLoader tccl = Thread.currentThread().getContextClassLoader();
            if (tccl != null && tccl != primary) {
                try {
                    return Class.forName(className, true, tccl);
                } catch (ClassNotFoundException ignoredAgain) {
                    // Fall through to cached stackless exception.
                }
            }
            return new StacklessClassNotFoundException(className);
        }
    }

    // -------------------------------------------------------------------------
    // v1.1.0 Optimization 1: Lazy StatsData.orElse replacement (eliminates 20.5% Render thread waste)
    // -------------------------------------------------------------------------

    /**
     * Replaces eager {@code lazyOpt.orElse(new StatsData(player))} across DragonMineZ render classes.
     * Avoids constructing {@code StatsData -> Character -> createEmptyHairStyles -> CustomHair}
     * on every bone of every villager/player on every frame when the capability is already present.
     */
    public static Object orElseStatsData(Object lazyOptionalObj, Object playerObj) {
        if (lazyOptionalObj instanceof net.minecraftforge.common.util.LazyOptional<?> lazyOpt) {
            Object present = lazyOpt.orElse(null);
            if (present != null) {
                return present;
            }
        } else if (lazyOptionalObj != null) {
            Object present = invokePipe(lazyOptionalObj, "orElse", new Object[]{null});
            if (present != null) {
                return present;
            }
        }
        return getOrCreateFallbackStatsData(playerObj);
    }

    private static Object getOrCreateFallbackStatsData(Object playerObj) {
        if (playerObj == null) {
            return null;
        }
        Constructor<?> ctor = resolveStatsDataConstructor();
        if (ctor == null) {
            return null;
        }
        try {
            return ctor.newInstance(playerObj);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Constructor<?> resolveStatsDataConstructor() {
        Constructor<?> ctor = statsDataConstructor;
        if (ctor != null || statsDataConstructorResolved) {
            return ctor;
        }
        synchronized (DmzcaReflectionCache.class) {
            if (statsDataConstructorResolved) {
                return statsDataConstructor;
            }
            try {
                Class<?> statsCls = forName(STATS_DATA_CLASS_NAME);
                for (Constructor<?> c : statsCls.getDeclaredConstructors()) {
                    if (c.getParameterCount() == 1) {
                        try {
                            c.setAccessible(true);
                        } catch (Throwable ignored) {
                        }
                        statsDataConstructor = c;
                        break;
                    }
                }
                statsDataConstructorResolved = true;
            } catch (Throwable ignored) {
                // StatsData not on classpath in standalone unit tests
            }
            return statsDataConstructor;
        }
    }

    // -------------------------------------------------------------------------
    // v1.1.0 Optimization 2: DMZHairLayer Distance LOD for DMZCA Villagers (NativeMcaPuppet)
    // -------------------------------------------------------------------------

    public static boolean isMcaPuppet(Object entityObj) {
        return entityObj != null && CLASS_CACHE.get(entityObj.getClass()).isMcaPuppet;
    }

    /**
     * Replaces {@code LdcInsnNode(1024.0d)} inside {@code DMZHairLayer.wantsPixelDetail(Entity)}.
     * Real players keep 32-block sub-pixel detail (1024.0d); DMZCA villager puppets use 8-block
     * sub-pixel detail (64.0d), rendering normal 3D hair blocks from 8..28 blocks without
     * CPU-intensive {@code pixelFace -> emitCell} subdivision.
     */
    public static double getHairPixelDetailDistSqr(Object entityObj) {
        return isMcaPuppet(entityObj) ? HAIR_PUPPET_PIXEL_DETAIL_DIST_SQR : HAIR_PLAYER_PIXEL_DETAIL_DIST_SQR;
    }

    /**
     * Replaces {@code LdcInsnNode(2304.0d)} inside {@code DMZHairLayer.physicsSubsteps(AbstractClientPlayer)}.
     */
    public static double getHairMaxPhysicsDistSqr(Object entityObj) {
        return isMcaPuppet(entityObj) ? HAIR_PUPPET_MAX_PHYSICS_DIST_SQR : HAIR_PLAYER_MAX_PHYSICS_DIST_SQR;
    }

    /**
     * Replaces {@code LdcInsnNode(576.0d)} inside {@code DMZHairLayer.physicsSubsteps(AbstractClientPlayer)}.
     * Returning -1.0d for DMZCA villager puppets makes nearby villagers use 1 physics substep instead of 4.
     */
    public static double getHairFullPhysicsDistSqr(Object entityObj) {
        return isMcaPuppet(entityObj) ? -1.0d : HAIR_PLAYER_FULL_PHYSICS_DIST_SQR;
    }

    /**
     * Replaces {@code FirstPersonManager.shouldRenderFirstPerson(Player)} inside
     * {@code DMZHairLayer.shouldRenderHair(AbstractClientPlayer)} (called AFTER {@code HeadPortraitRenderer.isActive()}).
     * For DMZCA villager puppets beyond 28 blocks (784.0d), returns {@code true} to skip 3D voxel hair emission;
     * for real players, delegates directly to {@code FirstPersonManager.shouldRenderFirstPerson(player)}.
     */
    public static boolean shouldSkipWorldHair(Object playerObj) {
        if (playerObj == null) {
            return true;
        }
        if (isMcaPuppet(playerObj)) {
            double distSqr = getCameraDistanceSqr(playerObj);
            return distSqr > HAIR_LOD_CULL_DIST_SQR;
        }
        ensureClientHandlesResolved(playerObj);
        MethodHandle mh = mhFirstPersonCheck;
        if (mh != null) {
            try {
                return (boolean) mh.invoke(playerObj);
            } catch (Throwable ignored) {
                return false;
            }
        }
        return false;
    }

    private static double getCameraDistanceSqr(Object entityObj) {
        ensureClientHandlesResolved(entityObj);
        MethodHandle getInst = mhMcGetInstance;
        MethodHandle getCam = mhMcGetCamera;
        MethodHandle distSqr = mhEntityDistSqr;
        if (getInst != null && getCam != null && distSqr != null) {
            try {
                Object mc = getInst.invoke();
                if (mc != null) {
                    Object cam = getCam.invoke(mc);
                    if (cam != null) {
                        return (double) distSqr.invoke(entityObj, cam);
                    }
                }
                return 0.0d;
            } catch (Throwable ignored) {
                return 0.0d;
            }
        }
        // Fallback for unit-test stubs providing distanceToCameraSqr()
        Object val = invokePipe(entityObj, "distanceToCameraSqr");
        return (val instanceof Number n) ? n.doubleValue() : 0.0d;
    }

    private static void ensureClientHandlesResolved(Object sampleEntity) {
        if (clientHandlesResolved) {
            return;
        }
        synchronized (DmzcaReflectionCache.class) {
            if (clientHandlesResolved) {
                return;
            }
            MethodHandles.Lookup lookup = MethodHandles.lookup();
            try {
                Class<?> fpCls = forName(FIRST_PERSON_MGR_CLASS_NAME);
                Method fpMtd = findPipeMethodOnClass(fpCls, "shouldRenderFirstPerson", 1, true);
                if (fpMtd != null) {
                    mhFirstPersonCheck = lookup.unreflect(fpMtd);
                }
            } catch (Throwable ignored) {
            }
            try {
                Class<?> mcCls = forName(MINECRAFT_CLASS_NAME);
                Method mInst = findPipeMethodOnClass(mcCls, "m_91087_|getInstance", 0, true);
                Method mCam = findPipeMethodOnClass(mcCls, "m_91288_|getCameraEntity", 0, false);
                if (mInst != null && mCam != null) {
                    mhMcGetInstance = lookup.unreflect(mInst);
                    mhMcGetCamera = lookup.unreflect(mCam);
                }
            } catch (Throwable ignored) {
            }
            if (sampleEntity != null) {
                try {
                    Method mDist = findPipeMethodOnClass(sampleEntity.getClass(), "m_20280_|distanceToSqr", 1, false);
                    if (mDist != null) {
                        mhEntityDistSqr = lookup.unreflect(mDist);
                    }
                } catch (Throwable ignored) {
                }
            }
            clientHandlesResolved = true;
        }
    }

    private static Method findPipeMethodOnClass(Class<?> cls, String namesPipe, int paramCount, boolean isStatic) {
        String[] parts = namesPipe.split("\\|");
        for (String name : parts) {
            for (Method m : getMethods(cls)) {
                if (m.getParameterCount() == paramCount
                    && m.getName().equals(name)
                    && Modifier.isStatic(m.getModifiers()) == isStatic) {
                    tryMakeAccessible(m);
                    return m;
                }
            }
        }
        return null;
    }

    // -------------------------------------------------------------------------
    // v1.1.0 Optimization 3: FormPartsLayer.planFor Per-Entity & Per-Frame Cache
    // -------------------------------------------------------------------------

    /**
     * Caches {@code FormPartsLayer.planFor(AbstractClientPlayer, float)} per entity across all bones
     * in the same frame (and across 4-tick windows for DMZCA {@code NativeMcaPuppet} villagers),
     * preventing 1-slot static {@code lookOf} cache thrashing when multiple villagers are visible.
     */
    public static Object getOrComputeFormPlan(Object layerObj, Object playerObj, float ageInTicks) {
        if (layerObj == null || playerObj == null) {
            return null;
        }
        int idx = System.identityHashCode(playerObj) & FORM_PLAN_MASK;
        int tickBucket = ((int) ageInTicks) >> 2;
        FormPlanSlot slot = FORM_PLAN_SLOTS.get(idx);
        if (slot != null && slot.playerRef.get() == playerObj) {
            if (Float.floatToRawIntBits(slot.ageInTicks) == Float.floatToRawIntBits(ageInTicks)
                || (slot.isPuppet && slot.tickBucket == tickBucket)) {
                return slot.plan;
            }
        }

        Object computed = invokePlanForOrig(layerObj, playerObj, ageInTicks);
        FORM_PLAN_SLOTS.set(idx, new FormPlanSlot(playerObj, isMcaPuppet(playerObj), ageInTicks, tickBucket, computed));
        return computed;
    }

    private static Object invokePlanForOrig(Object layerObj, Object playerObj, float ageInTicks) {
        Class<?> layerCls = layerObj.getClass();
        PlanHandleHolder holder = planHandleHolder;
        if (holder == null || holder.layerClass != layerCls) {
            synchronized (FORM_PLAN_SLOTS) {
                holder = planHandleHolder;
                if (holder == null || holder.layerClass != layerCls) {
                    try {
                        for (Method m : getDeclaredMethods(layerCls)) {
                            if ("dmzcapf$planForOrig".equals(m.getName()) && m.getParameterCount() == 2) {
                                tryMakeAccessible(m);
                                MethodHandle mh = MethodHandles.lookup().unreflect(m);
                                holder = new PlanHandleHolder(layerCls, mh);
                                planHandleHolder = holder;
                                break;
                            }
                        }
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
        if (holder != null && holder.mh != null) {
            try {
                return holder.mh.invoke(layerObj, playerObj, ageInTicks);
            } catch (Throwable ignored) {
                return null;
            }
        }
        return invokePipe(layerObj, "dmzcapf$planForOrig", playerObj, ageInTicks);
    }

    private static final class PlanHandleHolder {
        final Class<?> layerClass;
        final MethodHandle mh;

        PlanHandleHolder(Class<?> layerClass, MethodHandle mh) {
            this.layerClass = layerClass;
            this.mh = mh;
        }
    }

    private static final class FormPlanSlot {
        final WeakReference<Object> playerRef;
        final boolean isPuppet;
        final float ageInTicks;
        final int tickBucket;
        final Object plan;

        FormPlanSlot(Object player, boolean isPuppet, float ageInTicks, int tickBucket, Object plan) {
            this.playerRef = new WeakReference<>(player);
            this.isPuppet = isPuppet;
            this.ageInTicks = ageInTicks;
            this.tickBucket = tickBucket;
            this.plan = plan;
        }
    }

    // -------------------------------------------------------------------------
    // High-level cached replacements for DMZCA reflection helpers
    // -------------------------------------------------------------------------

    /**
     * Replacement for DMZCA's non-throwing pipe-separated reflection helpers:
     * {@code call(Object target, String namesPipe, Object... args)} / {@code invoke(...)} / {@code method(...)}.
     * Supports both instance targets and {@code Class<?>} static targets.
     */
    public static Object invokePipe(Object target, String namesPipe, Object... args) {
        if (target == null || namesPipe == null || namesPipe.isEmpty()) {
            return null;
        }
        Object[] safeArgs = (args == null) ? EMPTY_ARGS : args;
        try {
            if (target instanceof Class<?> staticCls) {
                Method staticMethod = CLASS_CACHE.get(staticCls).resolvePipe(namesPipe, safeArgs, true);
                if (staticMethod != MISSING_METHOD) {
                    return staticMethod.invoke(null, safeArgs);
                }
                Method classObjMethod = CLASS_CACHE.get(Class.class).resolvePipe(namesPipe, safeArgs, false);
                if (classObjMethod != MISSING_METHOD) {
                    return classObjMethod.invoke(staticCls, safeArgs);
                }
                return null;
            }
            Method m = CLASS_CACHE.get(target.getClass()).resolvePipe(namesPipe, safeArgs, false);
            if (m == MISSING_METHOD) {
                return null;
            }
            return m.invoke(target, safeArgs);
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * Replacement for {@code PotaraBirthSnapshot.call(Object, String, Object...) throws ReflectiveOperationException}.
     * Returns {@code null} when method is not found, while preserving exception propagation on {@code Method.invoke}.
     */
    public static Object invokePipeThrowing(Object target, String namesPipe, Object... args)
        throws ReflectiveOperationException {
        if (target == null || namesPipe == null || namesPipe.isEmpty()) {
            return null;
        }
        Object[] safeArgs = (args == null) ? EMPTY_ARGS : args;
        if (target instanceof Class<?> staticCls) {
            Method sm = CLASS_CACHE.get(staticCls).resolvePipe(namesPipe, safeArgs, true);
            if (sm != MISSING_METHOD) {
                return sm.invoke(null, safeArgs);
            }
            return null;
        }
        Method m = CLASS_CACHE.get(target.getClass()).resolvePipe(namesPipe, safeArgs, false);
        if (m == MISSING_METHOD) {
            return null;
        }
        return m.invoke(target, safeArgs);
    }

    /**
     * Replacement for {@code KiControlBridge.call(Object, String, Object...) throws Exception}
     * and {@code SparringProgress.call} / {@code McaKiTransmission.invoke} / {@code PotaraGiftBridge.call},
     * which throw {@code NoSuchMethodException} if the method (and its SRG alias) does not exist.
     */
    public static Object invokePipeThrowingStrict(Object target, String namesPipe, Object... args)
        throws ReflectiveOperationException {
        if (target == null || namesPipe == null || namesPipe.isEmpty()) {
            return null;
        }
        Object[] safeArgs = (args == null) ? EMPTY_ARGS : args;
        if (target instanceof Class<?> staticCls) {
            Method sm = CLASS_CACHE.get(staticCls).resolvePipe(namesPipe, safeArgs, true);
            if (sm == MISSING_METHOD) {
                throw CLASS_CACHE.get(staticCls).getMissingPipeException(namesPipe);
            }
            return sm.invoke(null, safeArgs);
        }
        ClassCache cache = CLASS_CACHE.get(target.getClass());
        Method m = cache.resolvePipe(namesPipe, safeArgs, false);
        if (m == MISSING_METHOD) {
            throw cache.getMissingPipeException(namesPipe);
        }
        return m.invoke(target, safeArgs);
    }

    /**
     * Replacement for {@code KiControlBridge.invokeStatic(Class<?>, String, Object...) throws Exception}.
     */
    public static Object invokeStaticPipeThrowing(Class<?> targetCls, String namesPipe, Object... args)
        throws ReflectiveOperationException {
        if (targetCls == null || namesPipe == null || namesPipe.isEmpty()) {
            return null;
        }
        Object[] safeArgs = (args == null) ? EMPTY_ARGS : args;
        ClassCache cache = CLASS_CACHE.get(targetCls);
        Method sm = cache.resolvePipe(namesPipe, safeArgs, true);
        if (sm == MISSING_METHOD) {
            throw cache.getMissingPipeException(namesPipe);
        }
        return sm.invoke(null, safeArgs);
    }

    /**
     * Replacement for {@code McaGeneticsRuntime.invoke(Object, String[], Class[], Object...)}.
     * Eliminates Mojmap-first NoSuchMethodException thrashing on every tick.
     */
    public static Object invokeArray(Object target, String[] names, Class<?>[] paramTypes, Object... args) {
        if (target == null || names == null || names.length == 0) {
            return null;
        }
        Class<?>[] safeTypes = (paramTypes == null) ? EMPTY_CLASSES : paramTypes;
        Method m = CLASS_CACHE.get(target.getClass()).resolvePublicArray(names, safeTypes);
        if (m == MISSING_METHOD) {
            return null;
        }
        try {
            return m.invoke(target, args == null ? EMPTY_ARGS : args);
        } catch (ReflectiveOperationException | SecurityException ignored) {
            return null;
        }
    }

    /**
     * Replacement for DMZCA's {@code getField(Object, String)} / {@code field(Object, String)} /
     * {@code findField(Object, String)} / {@code get(Object, String)} helpers.
     */
    public static Object getFieldPipe(Object target, String namesPipe) {
        if (target == null || namesPipe == null || namesPipe.isEmpty()) {
            return null;
        }
        try {
            if (target instanceof Class<?> staticCls) {
                Field sf = CLASS_CACHE.get(staticCls).resolveFieldPipe(namesPipe, true);
                if (sf != MISSING_FIELD) {
                    return sf.get(null);
                }
                Field cf = CLASS_CACHE.get(Class.class).resolveFieldPipe(namesPipe, false);
                if (cf != MISSING_FIELD) {
                    return cf.get(staticCls);
                }
                return null;
            }
            Field f = CLASS_CACHE.get(target.getClass()).resolveFieldPipe(namesPipe, false);
            if (f == MISSING_FIELD) {
                return null;
            }
            return f.get(target);
        } catch (Throwable ignored) {
            return null;
        }
    }

    // -------------------------------------------------------------------------
    // Per-Class Cache Structure
    // -------------------------------------------------------------------------

    private static final class ClassCache {
        private final Class<?> owner;
        final boolean isMcaPuppet;

        private volatile Method[] publicMethods;
        private volatile Method[] declaredMethods;
        private volatile Class<?>[] hierarchy;

        // Direct Class.* caches (value = Method/Field or Stackless*Exception)
        private final ConcurrentHashMap<String, Object> zeroArgPublicMethods = new ConcurrentHashMap<>(16);
        private final ConcurrentHashMap<MethodKey, Object> typedPublicMethods = new ConcurrentHashMap<>(16);
        private final ConcurrentHashMap<String, Object> zeroArgDeclaredMethods = new ConcurrentHashMap<>(16);
        private final ConcurrentHashMap<MethodKey, Object> typedDeclaredMethods = new ConcurrentHashMap<>(16);
        private final ConcurrentHashMap<String, Object> publicFields = new ConcurrentHashMap<>(8);
        private final ConcurrentHashMap<String, Object> declaredFields = new ConcurrentHashMap<>(8);
        private final ConcurrentHashMap<String, NoSuchMethodException> missingPipeExceptions = new ConcurrentHashMap<>(4);

        // Pipe-method caches (value = Method or MISSING_METHOD)
        private final ConcurrentHashMap<String, Method> zeroArgPipeInstance = new ConcurrentHashMap<>(32);
        private final ConcurrentHashMap<String, Method> zeroArgPipeStatic = new ConcurrentHashMap<>(8);
        private final ConcurrentHashMap<String, ConcurrentHashMap<Class<?>, Method>> oneArgPipeInstance = new ConcurrentHashMap<>(16);
        private final ConcurrentHashMap<String, ConcurrentHashMap<Class<?>, Method>> oneArgPipeStatic = new ConcurrentHashMap<>(4);
        private final ConcurrentHashMap<PipeArgsKey, Method> multiArgPipe = new ConcurrentHashMap<>(16);

        // Array-method caches (for McaGeneticsRuntime.invoke)
        private final ConcurrentHashMap<String, Method> zeroArgArraySingle = new ConcurrentHashMap<>(8);
        private final ConcurrentHashMap<String, ConcurrentHashMap<String, Method>> zeroArgArrayPair = new ConcurrentHashMap<>(16);
        private final ConcurrentHashMap<NamesTypesKey, Method> generalArrayMethods = new ConcurrentHashMap<>(16);

        // Field-pipe caches (value = Field or MISSING_FIELD)
        private final ConcurrentHashMap<String, Field> fieldPipeInstance = new ConcurrentHashMap<>(16);
        private final ConcurrentHashMap<String, Field> fieldPipeStatic = new ConcurrentHashMap<>(4);

        ClassCache(Class<?> owner) {
            this.owner = owner;
            this.isMcaPuppet = PUPPET_CLASS_NAME.equals(owner.getName());
        }

        NoSuchMethodException getMissingPipeException(String namesPipe) {
            return this.missingPipeExceptions.computeIfAbsent(
                namesPipe,
                k -> new StacklessNoSuchMethodException(this.owner.getName() + "." + k)
            );
        }

        Method[] getPublicMethods() {
            Method[] cached = this.publicMethods;
            if (cached == null) {
                cached = this.owner.getMethods();
                this.publicMethods = cached;
            }
            return cached;
        }

        Method[] getDeclaredMethods() {
            Method[] cached = this.declaredMethods;
            if (cached == null) {
                cached = this.owner.getDeclaredMethods();
                this.declaredMethods = cached;
            }
            return cached;
        }

        private Class<?>[] getHierarchy() {
            Class<?>[] h = this.hierarchy;
            if (h == null) {
                int depth = 0;
                for (Class<?> c = this.owner; c != null; c = c.getSuperclass()) {
                    depth++;
                }
                h = new Class<?>[depth];
                int idx = 0;
                for (Class<?> c = this.owner; c != null; c = c.getSuperclass()) {
                    h[idx++] = c;
                }
                this.hierarchy = h;
            }
            return h;
        }

        Object getZeroArgPublicMethod(String name) {
            Object cached = this.zeroArgPublicMethods.get(name);
            if (cached != null) {
                return cached;
            }
            Object resolved;
            try {
                resolved = this.owner.getMethod(name);
            } catch (NoSuchMethodException ignored) {
                resolved = new StacklessNoSuchMethodException(this.owner.getName() + "." + name + "()");
            }
            Object prev = this.zeroArgPublicMethods.putIfAbsent(name, resolved);
            return prev != null ? prev : resolved;
        }

        Object getTypedPublicMethod(String name, Class<?>[] paramTypes) {
            MethodKey key = new MethodKey(name, paramTypes.clone());
            Object cached = this.typedPublicMethods.get(key);
            if (cached != null) {
                return cached;
            }
            Object resolved;
            try {
                resolved = this.owner.getMethod(name, paramTypes);
            } catch (NoSuchMethodException ignored) {
                resolved = new StacklessNoSuchMethodException(formatMethodSig(this.owner, name, paramTypes));
            }
            Object prev = this.typedPublicMethods.putIfAbsent(key, resolved);
            return prev != null ? prev : resolved;
        }

        Object getZeroArgDeclaredMethod(String name) {
            Object cached = this.zeroArgDeclaredMethods.get(name);
            if (cached != null) {
                return cached;
            }
            Object resolved;
            try {
                resolved = this.owner.getDeclaredMethod(name);
            } catch (NoSuchMethodException ignored) {
                resolved = new StacklessNoSuchMethodException(this.owner.getName() + "." + name + "()");
            }
            Object prev = this.zeroArgDeclaredMethods.putIfAbsent(name, resolved);
            return prev != null ? prev : resolved;
        }

        Object getTypedDeclaredMethod(String name, Class<?>[] paramTypes) {
            MethodKey key = new MethodKey(name, paramTypes.clone());
            Object cached = this.typedDeclaredMethods.get(key);
            if (cached != null) {
                return cached;
            }
            Object resolved;
            try {
                resolved = this.owner.getDeclaredMethod(name, paramTypes);
            } catch (NoSuchMethodException ignored) {
                resolved = new StacklessNoSuchMethodException(formatMethodSig(this.owner, name, paramTypes));
            }
            Object prev = this.typedDeclaredMethods.putIfAbsent(key, resolved);
            return prev != null ? prev : resolved;
        }

        Object getPublicField(String name) {
            Object cached = this.publicFields.get(name);
            if (cached != null) {
                return cached;
            }
            Object resolved;
            try {
                resolved = this.owner.getField(name);
            } catch (NoSuchFieldException ignored) {
                resolved = new StacklessNoSuchFieldException(name);
            }
            Object prev = this.publicFields.putIfAbsent(name, resolved);
            return prev != null ? prev : resolved;
        }

        Object getDeclaredField(String name) {
            Object cached = this.declaredFields.get(name);
            if (cached != null) {
                return cached;
            }
            Object resolved;
            try {
                resolved = this.owner.getDeclaredField(name);
            } catch (NoSuchFieldException ignored) {
                resolved = new StacklessNoSuchFieldException(name);
            }
            Object prev = this.declaredFields.putIfAbsent(name, resolved);
            return prev != null ? prev : resolved;
        }

        Method resolvePipe(String namesPipe, Object[] args, boolean requireStatic) {
            int argCount = args.length;
            if (argCount == 0) {
                ConcurrentHashMap<String, Method> map = requireStatic ? this.zeroArgPipeStatic : this.zeroArgPipeInstance;
                Method cached = map.get(namesPipe);
                if (cached != null) {
                    return cached;
                }
                Method found = findPipeMethod(namesPipe, EMPTY_CLASSES, requireStatic);
                Method prev = map.putIfAbsent(namesPipe, found);
                return prev != null ? prev : found;
            }
            if (argCount == 1) {
                Class<?> arg0Type = (args[0] == null) ? NULL_ARG_MARKER : args[0].getClass();
                ConcurrentHashMap<String, ConcurrentHashMap<Class<?>, Method>> outer =
                    requireStatic ? this.oneArgPipeStatic : this.oneArgPipeInstance;
                ConcurrentHashMap<Class<?>, Method> inner = outer.get(namesPipe);
                if (inner != null) {
                    Method cached = inner.get(arg0Type);
                    if (cached != null) {
                        return cached;
                    }
                } else {
                    inner = outer.computeIfAbsent(namesPipe, k -> new ConcurrentHashMap<>(4));
                }
                Method found = findPipeMethod(namesPipe, new Class<?>[]{arg0Type}, requireStatic);
                Method prev = inner.putIfAbsent(arg0Type, found);
                return prev != null ? prev : found;
            }
            Class<?>[] argTypes = new Class<?>[argCount];
            for (int i = 0; i < argCount; i++) {
                argTypes[i] = (args[i] == null) ? NULL_ARG_MARKER : args[i].getClass();
            }
            PipeArgsKey key = new PipeArgsKey(namesPipe, argTypes, requireStatic);
            Method cached = this.multiArgPipe.get(key);
            if (cached != null) {
                return cached;
            }
            Method found = findPipeMethod(namesPipe, argTypes, requireStatic);
            Method prev = this.multiArgPipe.putIfAbsent(key, found);
            return prev != null ? prev : found;
        }

        private Method findPipeMethod(String namesPipe, Class<?>[] argTypes, boolean requireStatic) {
            int len = namesPipe.length();
            int start = 0;
            while (start <= len) {
                int bar = namesPipe.indexOf('|', start);
                int end = (bar < 0) ? len : bar;
                if (end > start) {
                    String candidateName = namesPipe.substring(start, end);
                    Method match = findSingleMethodWithSrgFallback(candidateName, argTypes, requireStatic);
                    if (match != null) {
                        tryMakeAccessible(match);
                        return match;
                    }
                }
                if (bar < 0) {
                    break;
                }
                start = bar + 1;
            }
            return MISSING_METHOD;
        }

        private Method findSingleMethodWithSrgFallback(String name, Class<?>[] argTypes, boolean requireStatic) {
            Method direct = findSingleMethod(name, argTypes, requireStatic);
            if (direct != null) {
                return direct;
            }
            String[] srgAliases = MOJMAP_TO_SRG_METHODS.get(name);
            if (srgAliases != null) {
                for (String srgName : srgAliases) {
                    Method srgMatch = findSingleMethod(srgName, argTypes, requireStatic);
                    if (srgMatch != null) {
                        return srgMatch;
                    }
                }
            }
            return null;
        }

        private Method findSingleMethod(String name, Class<?>[] argTypes, boolean requireStatic) {
            int argCount = argTypes.length;
            // Pass 1: Public methods (exact/direct match preferred over numeric widening)
            Method wideningFallback = null;
            for (Method m : getPublicMethods()) {
                if (m.getParameterCount() != argCount || !m.getName().equals(name)) {
                    continue;
                }
                if (requireStatic && !Modifier.isStatic(m.getModifiers())) {
                    continue;
                }
                int score = matchScore(m.getParameterTypes(), argTypes);
                if (score == 2) {
                    return m;
                }
                if (score == 1 && wideningFallback == null) {
                    wideningFallback = m;
                }
            }
            if (wideningFallback != null) {
                return wideningFallback;
            }

            // Pass 2: Declared methods across superclass hierarchy (private/protected/package-private)
            for (Class<?> cls : getHierarchy()) {
                Method[] declared = (cls == this.owner) ? getDeclaredMethods() : CLASS_CACHE.get(cls).getDeclaredMethods();
                for (Method m : declared) {
                    if (m.getParameterCount() != argCount || !m.getName().equals(name)) {
                        continue;
                    }
                    if (requireStatic && !Modifier.isStatic(m.getModifiers())) {
                        continue;
                    }
                    int score = matchScore(m.getParameterTypes(), argTypes);
                    if (score == 2) {
                        return m;
                    }
                    if (score == 1 && wideningFallback == null) {
                        wideningFallback = m;
                    }
                }
                if (wideningFallback != null) {
                    return wideningFallback;
                }
            }
            return null;
        }

        Method resolvePublicArray(String[] names, Class<?>[] paramTypes) {
            if (paramTypes.length == 0) {
                if (names.length == 1) {
                    String n0 = names[0];
                    if (n0 == null) {
                        return MISSING_METHOD;
                    }
                    Method cached = this.zeroArgArraySingle.get(n0);
                    if (cached != null) {
                        return cached;
                    }
                    Method found = findPublicArrayMethod(names, EMPTY_CLASSES);
                    Method prev = this.zeroArgArraySingle.putIfAbsent(n0, found);
                    return prev != null ? prev : found;
                }
                if (names.length == 2 && names[0] != null && names[1] != null) {
                    String n0 = names[0];
                    String n1 = names[1];
                    ConcurrentHashMap<String, Method> inner = this.zeroArgArrayPair.get(n0);
                    if (inner != null) {
                        Method cached = inner.get(n1);
                        if (cached != null) {
                            return cached;
                        }
                    } else {
                        inner = this.zeroArgArrayPair.computeIfAbsent(n0, k -> new ConcurrentHashMap<>(4));
                    }
                    Method found = findPublicArrayMethod(names, EMPTY_CLASSES);
                    Method prev = inner.putIfAbsent(n1, found);
                    return prev != null ? prev : found;
                }
            }
            NamesTypesKey key = new NamesTypesKey(names.clone(), paramTypes.clone());
            Method cached = this.generalArrayMethods.get(key);
            if (cached != null) {
                return cached;
            }
            Method found = findPublicArrayMethod(names, paramTypes);
            Method prev = this.generalArrayMethods.putIfAbsent(key, found);
            return prev != null ? prev : found;
        }

        private Method findPublicArrayMethod(String[] names, Class<?>[] paramTypes) {
            for (String name : names) {
                if (name == null || name.isEmpty()) {
                    continue;
                }
                Object res = (paramTypes.length == 0)
                    ? getZeroArgPublicMethod(name)
                    : getTypedPublicMethod(name, paramTypes);
                if (res instanceof Method m) {
                    tryMakeAccessible(m);
                    return m;
                }
                String[] srgAliases = MOJMAP_TO_SRG_METHODS.get(name);
                if (srgAliases != null) {
                    for (String srgName : srgAliases) {
                        Object srgRes = (paramTypes.length == 0)
                            ? getZeroArgPublicMethod(srgName)
                            : getTypedPublicMethod(srgName, paramTypes);
                        if (srgRes instanceof Method sm) {
                            tryMakeAccessible(sm);
                            return sm;
                        }
                    }
                }
            }
            return MISSING_METHOD;
        }

        Field resolveFieldPipe(String namesPipe, boolean requireStatic) {
            ConcurrentHashMap<String, Field> map = requireStatic ? this.fieldPipeStatic : this.fieldPipeInstance;
            Field cached = map.get(namesPipe);
            if (cached != null) {
                return cached;
            }
            Field found = findFieldPipe(namesPipe, requireStatic);
            Field prev = map.putIfAbsent(namesPipe, found);
            return prev != null ? prev : found;
        }

        private Field findFieldPipe(String namesPipe, boolean requireStatic) {
            int len = namesPipe.length();
            int start = 0;
            while (start <= len) {
                int bar = namesPipe.indexOf('|', start);
                int end = (bar < 0) ? len : bar;
                if (end > start) {
                    String candidateName = namesPipe.substring(start, end);
                    Field direct = findSingleFieldInHierarchy(candidateName, requireStatic);
                    if (direct != null) {
                        return direct;
                    }
                    String[] srgAliases = MOJMAP_TO_SRG_FIELDS.get(candidateName);
                    if (srgAliases != null) {
                        for (String srgName : srgAliases) {
                            Field srgField = findSingleFieldInHierarchy(srgName, requireStatic);
                            if (srgField != null) {
                                return srgField;
                            }
                        }
                    }
                }
                if (bar < 0) {
                    break;
                }
                start = bar + 1;
            }
            return MISSING_FIELD;
        }

        private Field findSingleFieldInHierarchy(String candidateName, boolean requireStatic) {
            for (Class<?> cls : getHierarchy()) {
                Object res = (cls == this.owner)
                    ? getDeclaredField(candidateName)
                    : CLASS_CACHE.get(cls).getDeclaredField(candidateName);
                if (res instanceof Field f) {
                    if (requireStatic && !Modifier.isStatic(f.getModifiers())) {
                        continue;
                    }
                    tryMakeAccessible(f);
                    return f;
                }
            }
            return null;
        }
    }

    // -------------------------------------------------------------------------
    // Parameter Matching & Utilities
    // -------------------------------------------------------------------------

    /**
     * Returns 2 for exact/assignable/wrapper match, 1 for primitive numeric widening, 0 for incompatible.
     */
    private static int matchScore(Class<?>[] paramTypes, Class<?>[] argTypes) {
        int score = 2;
        for (int i = 0; i < paramTypes.length; i++) {
            Class<?> param = paramTypes[i];
            Class<?> arg = argTypes[i];
            if (arg == NULL_ARG_MARKER) {
                if (param.isPrimitive()) {
                    return 0;
                }
                continue;
            }
            if (param.isAssignableFrom(arg)) {
                continue;
            }
            if (param.isPrimitive()) {
                int primScore = primitiveMatchScore(param, arg);
                if (primScore == 0) {
                    return 0;
                }
                if (primScore < score) {
                    score = primScore;
                }
                continue;
            }
            return 0;
        }
        return score;
    }

    private static int primitiveMatchScore(Class<?> prim, Class<?> argBox) {
        if (prim == boolean.class) {
            return argBox == Boolean.class ? 2 : 0;
        }
        if (prim == int.class) {
            if (argBox == Integer.class) return 2;
            return (argBox == Short.class || argBox == Byte.class || argBox == Character.class) ? 1 : 0;
        }
        if (prim == long.class) {
            if (argBox == Long.class) return 2;
            return (argBox == Integer.class || argBox == Short.class || argBox == Byte.class || argBox == Character.class) ? 1 : 0;
        }
        if (prim == float.class) {
            if (argBox == Float.class) return 2;
            return (argBox == Integer.class || argBox == Long.class || argBox == Short.class || argBox == Byte.class || argBox == Character.class) ? 1 : 0;
        }
        if (prim == double.class) {
            if (argBox == Double.class) return 2;
            return (argBox == Float.class || argBox == Integer.class || argBox == Long.class || argBox == Short.class || argBox == Byte.class || argBox == Character.class) ? 1 : 0;
        }
        if (prim == short.class) {
            if (argBox == Short.class) return 2;
            return argBox == Byte.class ? 1 : 0;
        }
        if (prim == byte.class) {
            return argBox == Byte.class ? 2 : 0;
        }
        if (prim == char.class) {
            return argBox == Character.class ? 2 : 0;
        }
        return 0;
    }

    private static void tryMakeAccessible(Method method) {
        try {
            method.setAccessible(true);
        } catch (Throwable ignored) {
            // Keep accessible state as-is if module encapsulation restricts it.
        }
    }

    private static void tryMakeAccessible(Field field) {
        try {
            field.setAccessible(true);
        } catch (Throwable ignored) {
            // Keep accessible state as-is if module encapsulation restricts it.
        }
    }

    private static String formatMethodSig(Class<?> owner, String name, Class<?>[] paramTypes) {
        StringBuilder sb = new StringBuilder(owner.getName()).append('.').append(name).append('(');
        for (int i = 0; i < paramTypes.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(paramTypes[i] == null ? "null" : paramTypes[i].getName());
        }
        return sb.append(')').toString();
    }

    // -------------------------------------------------------------------------
    // Immutable Map Keys
    // -------------------------------------------------------------------------

    private static final class MethodKey {
        private final String name;
        private final Class<?>[] paramTypes;
        private final int hash;

        MethodKey(String name, Class<?>[] paramTypes) {
            this.name = name;
            this.paramTypes = paramTypes;
            this.hash = 31 * name.hashCode() + Arrays.hashCode(paramTypes);
        }

        @Override
        public int hashCode() {
            return this.hash;
        }

        @Override
        public boolean equals(Object obj) {
            if (this == obj) return true;
            if (!(obj instanceof MethodKey other)) return false;
            return this.hash == other.hash
                && this.name.equals(other.name)
                && Arrays.equals(this.paramTypes, other.paramTypes);
        }
    }

    private static final class PipeArgsKey {
        private final String namesPipe;
        private final Class<?>[] argTypes;
        private final boolean requireStatic;
        private final int hash;

        PipeArgsKey(String namesPipe, Class<?>[] argTypes, boolean requireStatic) {
            this.namesPipe = namesPipe;
            this.argTypes = argTypes;
            this.requireStatic = requireStatic;
            int h = namesPipe.hashCode();
            h = 31 * h + Arrays.hashCode(argTypes);
            h = 31 * h + (requireStatic ? 1231 : 1237);
            this.hash = h;
        }

        @Override
        public int hashCode() {
            return this.hash;
        }

        @Override
        public boolean equals(Object obj) {
            if (this == obj) return true;
            if (!(obj instanceof PipeArgsKey other)) return false;
            return this.hash == other.hash
                && this.requireStatic == other.requireStatic
                && this.namesPipe.equals(other.namesPipe)
                && Arrays.equals(this.argTypes, other.argTypes);
        }
    }

    private static final class NamesTypesKey {
        private final String[] names;
        private final Class<?>[] paramTypes;
        private final int hash;

        NamesTypesKey(String[] names, Class<?>[] paramTypes) {
            this.names = names;
            this.paramTypes = paramTypes;
            this.hash = 31 * Arrays.hashCode(names) + Arrays.hashCode(paramTypes);
        }

        @Override
        public int hashCode() {
            return this.hash;
        }

        @Override
        public boolean equals(Object obj) {
            if (this == obj) return true;
            if (!(obj instanceof NamesTypesKey other)) return false;
            return this.hash == other.hash
                && Arrays.equals(this.names, other.names)
                && Arrays.equals(this.paramTypes, other.paramTypes);
        }
    }

    // -------------------------------------------------------------------------
    // Stackless Negative-Result Exceptions (100% JDK-compatible subtypes)
    // -------------------------------------------------------------------------

    private static final class StacklessNoSuchMethodException extends NoSuchMethodException {
        StacklessNoSuchMethodException(String message) {
            super(message);
        }

        @Override
        public Throwable fillInStackTrace() {
            return this;
        }

        @Override
        public String toString() {
            String msg = getMessage();
            return msg != null ? ("java.lang.NoSuchMethodException: " + msg) : "java.lang.NoSuchMethodException";
        }
    }

    private static final class StacklessNoSuchFieldException extends NoSuchFieldException {
        StacklessNoSuchFieldException(String message) {
            super(message);
        }

        @Override
        public Throwable fillInStackTrace() {
            return this;
        }

        @Override
        public String toString() {
            String msg = getMessage();
            return msg != null ? ("java.lang.NoSuchFieldException: " + msg) : "java.lang.NoSuchFieldException";
        }
    }

    private static final class StacklessClassNotFoundException extends ClassNotFoundException {
        StacklessClassNotFoundException(String message) {
            super(message);
        }

        @Override
        public Throwable fillInStackTrace() {
            return this;
        }

        @Override
        public String toString() {
            String msg = getMessage();
            return msg != null ? ("java.lang.ClassNotFoundException: " + msg) : "java.lang.ClassNotFoundException";
        }
    }
}
