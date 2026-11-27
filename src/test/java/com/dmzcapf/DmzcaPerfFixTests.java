package com.dmzcapf;

import net.minecraftforge.common.util.LazyOptional;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.util.CheckClassAdapter;

import java.io.InputStream;
import java.io.StringWriter;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * Comprehensive functional, concurrency, bytecode-verification, and benchmark test suite
 * for {@link DmzcaReflectionCache} and {@link DmzcaPerfMixinPlugin} v1.1.0.
 */
public final class DmzcaPerfFixTests {

    private static int passed = 0;

    private static void check(boolean cond, String msg) {
        if (!cond) {
            throw new AssertionError("FAILED: " + msg);
        }
        passed++;
    }

    // -------------------------------------------------------------------------
    // Test Fixtures (superclass hierarchy, SRG aliases, private/protected, static)
    // -------------------------------------------------------------------------

    static class BaseVillagerStub {
        private final String secretBaseField = "base-secret-42";
        protected int hiddenAge = 17;
        private int f_96543_ = 480; // SRG for width
        private int f_96544_ = 270; // SRG for height

        private String hiddenBaseMethod() {
            return "from-base";
        }

        public String m_7755_() {
            return "VillagerMojmapFallback";
        }

        // SRG CompoundTag-style methods to test Mojmap -> SRG automatic resolution
        public String m_128469_(String key) {
            return "compound:" + key;
        }

        public int m_128451_(String key) {
            return "kiControl".equals(key) ? 4 : 0;
        }

        public void m_128405_(String key, int val) {
            this.hiddenAge = val;
        }
    }

    static class VillagerStub extends BaseVillagerStub {
        private static final String STATIC_TAG = "static-tag-ok";
        private final String customName = "Gohan";
        public int powerLevel = 9001;

        public String m_9236_() {
            return "ServerLevelStub";
        }

        public int addNumbers(int a, double b) {
            return (int) (a + b);
        }

        public String greet(String prefix, Object extra) {
            return prefix + ":" + extra;
        }

        public String overloaded(String s) {
            return "str:" + s;
        }

        public String overloaded(Integer i) {
            return "int:" + i;
        }

        private String secretChildMethod(boolean flag) {
            return flag ? "yes" : "no";
        }

        public static String staticHelper(int x) {
            return "static:" + x;
        }

        public String alwaysThrows() {
            throw new IllegalStateException("boom");
        }
    }

    static final class FormPartsLayerStub {
        final AtomicInteger origCalls = new AtomicInteger();

        public Object dmzcapf$planForOrig(Object player, float ageInTicks) {
            origCalls.incrementAndGet();
            return "plan@" + ((int) ageInTicks);
        }
    }

    // -------------------------------------------------------------------------
    // 1. Functional Tests for DmzcaReflectionCache (v1.0.0 + v1.1.0 features)
    // -------------------------------------------------------------------------

    private static void testDirectClassWrappers() throws Exception {
        Method[] pub1 = DmzcaReflectionCache.getMethods(VillagerStub.class);
        Method[] pub2 = DmzcaReflectionCache.getMethods(VillagerStub.class);
        check(pub1 == pub2 && pub1.length > 0, "getMethods returns cached array instance without clone");

        Method[] dec1 = DmzcaReflectionCache.getDeclaredMethods(VillagerStub.class);
        Method[] dec2 = DmzcaReflectionCache.getDeclaredMethods(VillagerStub.class);
        check(dec1 == dec2 && dec1.length > 0, "getDeclaredMethods returns cached array instance without clone");

        Method m1 = DmzcaReflectionCache.getMethod(VillagerStub.class, "m_9236_");
        Method m2 = DmzcaReflectionCache.getMethod(VillagerStub.class, "m_9236_");
        check(m1 == m2 && "m_9236_".equals(m1.getName()), "getMethod 0-arg cached");

        Method mt1 = DmzcaReflectionCache.getMethod(VillagerStub.class, "addNumbers", int.class, double.class);
        Method mt2 = DmzcaReflectionCache.getMethod(VillagerStub.class, "addNumbers", int.class, double.class);
        check(mt1 == mt2, "getMethod typed cached");

        NoSuchMethodException caught1 = null;
        NoSuchMethodException caught2 = null;
        try {
            DmzcaReflectionCache.getMethod(VillagerStub.class, "nonExistentMethod");
        } catch (NoSuchMethodException e) {
            caught1 = e;
        }
        try {
            DmzcaReflectionCache.getMethod(VillagerStub.class, "nonExistentMethod");
        } catch (NoSuchMethodException e) {
            caught2 = e;
        }
        check(caught1 != null && caught1 == caught2, "getMethod miss caches exception instance");
        check(caught1.getStackTrace().length == 0, "getMethod miss exception is stackless");
        check(caught1.toString().startsWith("java.lang.NoSuchMethodException:"), "getMethod miss toString format");

        Method dm = DmzcaReflectionCache.getDeclaredMethod(VillagerStub.class, "secretChildMethod", boolean.class);
        check(dm != null && "secretChildMethod".equals(dm.getName()), "getDeclaredMethod hit");

        Field pf = DmzcaReflectionCache.getField(VillagerStub.class, "powerLevel");
        check(pf == DmzcaReflectionCache.getField(VillagerStub.class, "powerLevel"), "getField cached");
        Field df = DmzcaReflectionCache.getDeclaredField(VillagerStub.class, "customName");
        check(df == DmzcaReflectionCache.getDeclaredField(VillagerStub.class, "customName"), "getDeclaredField cached");

        NoSuchFieldException fmiss = null;
        try {
            DmzcaReflectionCache.getDeclaredField(VillagerStub.class, "dmzca$equipmentOwner");
        } catch (NoSuchFieldException e) {
            fmiss = e;
        }
        check(fmiss != null && fmiss.getStackTrace().length == 0, "getDeclaredField miss is stackless");

        Class<?> strCls = DmzcaReflectionCache.forName("java.lang.String");
        check(strCls == String.class, "forName hit");
        ClassNotFoundException cnf = null;
        try {
            DmzcaReflectionCache.forName("com.does.not.ExistClass999");
        } catch (ClassNotFoundException e) {
            cnf = e;
        }
        check(cnf != null && cnf.getStackTrace().length == 0, "forName miss is stackless");
    }

    private static void testPipeArrayAndSrgFallbacks() throws Exception {
        VillagerStub stub = new VillagerStub();

        // 0-arg pipe fallback (Mojmap first -> SRG second)
        check("VillagerMojmapFallback".equals(DmzcaReflectionCache.invokePipe(stub, "getName|m_7755_")), "invokePipe 0-arg fallback");
        check("from-base".equals(DmzcaReflectionCache.invokePipe(stub, "missingA|hiddenBaseMethod")), "invokePipe private superclass method");
        check("yes".equals(DmzcaReflectionCache.invokePipe(stub, "secretChildMethod", Boolean.TRUE)), "invokePipe 1-arg primitive boolean");
        check(Integer.valueOf(15).equals(DmzcaReflectionCache.invokePipe(stub, "addNumbers", 10, 5)), "invokePipe 2-arg numeric widening int->double");
        check("hi:null".equals(DmzcaReflectionCache.invokePipe(stub, "greet", "hi", null)), "invokePipe null reference argument");
        check("str:abc".equals(DmzcaReflectionCache.invokePipe(stub, "overloaded", "abc")), "invokePipe overload String");
        check("int:7".equals(DmzcaReflectionCache.invokePipe(stub, "overloaded", 7)), "invokePipe overload Integer");
        check("static:99".equals(DmzcaReflectionCache.invokePipe(VillagerStub.class, "missing|staticHelper", 99)), "invokePipe static Class<?> receiver");
        check(VillagerStub.class.getName().equals(DmzcaReflectionCache.invokePipe(VillagerStub.class, "getName")), "invokePipe Class.class instance fallback");
        check(DmzcaReflectionCache.invokePipe(stub, "nope1|nope2") == null, "invokePipe miss returns null");
        check(DmzcaReflectionCache.invokePipe(stub, "alwaysThrows") == null, "invokePipe swallows invocation exceptions");
        check(DmzcaReflectionCache.invokePipe(null, "getName") == null, "invokePipe null target returns null");

        // v1.1.0 Automatic Mojang -> SRG 1.20.1 method & field alias fallback (KiControlBridge & McaNativeEditorTabs)
        check("compound:DMZCAAbilities".equals(DmzcaReflectionCache.invokePipeThrowingStrict(stub, "getCompound", "DMZCAAbilities")),
            "Automatic Mojmap->SRG getCompound -> m_128469_ in invokePipeThrowingStrict");
        check(Integer.valueOf(4).equals(DmzcaReflectionCache.invokePipe(stub, "getInt", "kiControl")),
            "Automatic Mojmap->SRG getInt -> m_128451_ in invokePipe");
        DmzcaReflectionCache.invokePipeThrowingStrict(stub, "putInt", "kiControl", 5);
        check(stub.hiddenAge == 5, "Automatic Mojmap->SRG putInt -> m_128405_ executed");
        check("static:77".equals(DmzcaReflectionCache.invokeStaticPipeThrowing(VillagerStub.class, "staticHelper", 77)),
            "invokeStaticPipeThrowing hit");

        NoSuchMethodException strictMiss = null;
        try {
            DmzcaReflectionCache.invokePipeThrowingStrict(stub, "completelyMissingMethod123");
        } catch (NoSuchMethodException e) {
            strictMiss = e;
        }
        check(strictMiss != null && strictMiss.getStackTrace().length == 0, "invokePipeThrowingStrict miss throws cached stackless NoSuchMethodException");

        check(Integer.valueOf(480).equals(DmzcaReflectionCache.getFieldPipe(stub, "width")), "Automatic Mojmap->SRG field width -> f_96543_");
        check(Integer.valueOf(270).equals(DmzcaReflectionCache.getFieldPipe(stub, "height")), "Automatic Mojmap->SRG field height -> f_96544_");

        // Throwing variant (PotaraBirthSnapshot.call)
        check("VillagerMojmapFallback".equals(DmzcaReflectionCache.invokePipeThrowing(stub, "getName|m_7755_")), "invokePipeThrowing hit");
        boolean threw = false;
        try {
            DmzcaReflectionCache.invokePipeThrowing(stub, "alwaysThrows");
        } catch (ReflectiveOperationException expected) {
            threw = true;
        }
        check(threw, "invokePipeThrowing propagates InvocationTargetException");

        // Array helper (McaGeneticsRuntime.invoke)
        String[] levelNames = new String[]{"level", "m_9236_"};
        check("ServerLevelStub".equals(DmzcaReflectionCache.invokeArray(stub, levelNames, new Class<?>[0])), "invokeArray 2-name SRG fallback");
        check("ServerLevelStub".equals(DmzcaReflectionCache.invokeArray(stub, new String[]{"level"}, new Class<?>[0])), "invokeArray 1-name Mojmap->SRG automatic fallback");
        check(Integer.valueOf(12).equals(DmzcaReflectionCache.invokeArray(stub, new String[]{"missing", "addNumbers"}, new Class<?>[]{int.class, double.class}, 7, 5.0)), "invokeArray typed params");
        check(DmzcaReflectionCache.invokeArray(stub, new String[]{"no1", "no2"}, new Class<?>[0]) == null, "invokeArray miss returns null");

        // Field pipe helper
        check("Gohan".equals(DmzcaReflectionCache.getFieldPipe(stub, "missing|customName")), "getFieldPipe child private field");
        check("base-secret-42".equals(DmzcaReflectionCache.getFieldPipe(stub, "secretBaseField")), "getFieldPipe superclass private field");
        check("static-tag-ok".equals(DmzcaReflectionCache.getFieldPipe(VillagerStub.class, "STATIC_TAG")), "getFieldPipe static Class<?> field");
        check(DmzcaReflectionCache.getFieldPipe(stub, "doesNotExist|stillMissing") == null, "getFieldPipe miss returns null");
    }

    private static void testV110RenderCaches() {
        // 1. LazyOptional StatsData lookup (zero eager allocation when present)
        String expectedStats = "PresentStatsDataInstance";
        LazyOptional<String> presentOpt = LazyOptional.of(() -> expectedStats);
        VillagerStub dummyPlayer = new VillagerStub();
        Object resolved = DmzcaReflectionCache.orElseStatsData(presentOpt, dummyPlayer);
        check(resolved == expectedStats, "orElseStatsData returns present capability value without allocating fallback");

        // 2. Hair distance helpers for regular player vs puppet
        check(DmzcaReflectionCache.getHairPixelDetailDistSqr(dummyPlayer) == 1024.0d, "Player hair pixel detail dist = 1024.0");
        check(DmzcaReflectionCache.getHairMaxPhysicsDistSqr(dummyPlayer) == 2304.0d, "Player hair max physics dist = 2304.0");
        check(DmzcaReflectionCache.getHairFullPhysicsDistSqr(dummyPlayer) == 576.0d, "Player hair full physics dist = 576.0");

        // 3. FormPartsLayer per-entity bone cache (25 bones in same frame -> 1 call to dmzcapf$planForOrig)
        FormPartsLayerStub layerStub = new FormPartsLayerStub();
        Object entityA = new Object();
        Object entityB = new Object();
        for (int bone = 0; bone < 25; bone++) {
            Object pA = DmzcaReflectionCache.getOrComputeFormPlan(layerStub, entityA, 100.25f);
            Object pB = DmzcaReflectionCache.getOrComputeFormPlan(layerStub, entityB, 100.25f);
            check("plan@100".equals(pA) && "plan@100".equals(pB), "getOrComputeFormPlan returns expected plan on bone " + bone);
        }
        check(layerStub.origCalls.get() == 2,
            "25 bones across 2 interleaved entities in the same frame invoked dmzcapf$planForOrig only 2 times (got " + layerStub.origCalls.get() + ")");
    }

    private static void testConcurrency() throws Exception {
        int threads = 8;
        int iters = 2500;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        VillagerStub stub = new VillagerStub();
        String[] names = new String[]{"level", "m_9236_"};

        for (int t = 0; t < threads; t++) {
            pool.submit(() -> {
                try {
                    start.await();
                    for (int i = 0; i < iters; i++) {
                        if (!"VillagerMojmapFallback".equals(DmzcaReflectionCache.invokePipe(stub, "getName|m_7755_"))) {
                            throw new AssertionError("Concurrent invokePipe mismatch");
                        }
                        if (!"ServerLevelStub".equals(DmzcaReflectionCache.invokeArray(stub, names, new Class<?>[0]))) {
                            throw new AssertionError("Concurrent invokeArray mismatch");
                        }
                        if (!"base-secret-42".equals(DmzcaReflectionCache.getFieldPipe(stub, "secretBaseField"))) {
                            throw new AssertionError("Concurrent getFieldPipe mismatch");
                        }
                    }
                } catch (Throwable err) {
                    failure.compareAndSet(null, err);
                } finally {
                    done.countDown();
                }
            });
        }
        start.countDown();
        done.await();
        pool.shutdownNow();
        check(failure.get() == null, "Concurrency stress test (8 threads x 2500 iters) had no errors: " + failure.get());
    }

    // -------------------------------------------------------------------------
    // 2. Real Bytecode Transformation + ASM CheckClassAdapter over DMZCA, DMZ & DMZ Ultra
    // -------------------------------------------------------------------------

    private static void verifyClassNodeWithAsm(String className, ClassNode cn, List<String> verifyErrors) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cn.accept(cw);
        byte[] outBytes = cw.toByteArray();

        StringWriter sw = new StringWriter();
        try {
            ClassReader verifyReader = new ClassReader(outBytes);
            verifyReader.accept(new CheckClassAdapter(new ClassWriter(0), true), 0);
        } catch (Throwable t) {
            verifyErrors.add(className + ": " + t);
        }
        if (sw.getBuffer().length() > 0) {
            verifyErrors.add(className + ": " + sw);
        }
    }

    private static void testTransformAllDmzcaClasses(String dmzcaJarPath) throws Exception {
        int scanned = 0;
        int transformed = 0;
        int remainingDirectClassCalls = 0;
        List<String> verifyErrors = new ArrayList<>();

        try (JarFile jar = new JarFile(dmzcaJarPath)) {
            Enumeration<JarEntry> entries = jar.entries();
            while (entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                String entryName = entry.getName();
                if (!entryName.endsWith(".class") || !entryName.startsWith("com/hax/dmzmca/")) {
                    continue;
                }
                if (entryName.startsWith("com/hax/dmzmca/mixin/")) {
                    continue;
                }
                byte[] originalBytes;
                try (InputStream in = jar.getInputStream(entry)) {
                    originalBytes = in.readAllBytes();
                }
                ClassNode cn = new ClassNode();
                new ClassReader(originalBytes).accept(cn, 0);
                if ((cn.access & Opcodes.ACC_INTERFACE) != 0) {
                    continue;
                }
                scanned++;

                String className = entryName.substring(0, entryName.length() - 6).replace('/', '.');
                int mods = DmzcaPerfMixinPlugin.transformClassNode(className, cn);
                if (mods == 0) {
                    continue;
                }
                transformed++;

                for (MethodNode mn : cn.methods) {
                    if (mn.instructions == null) continue;
                    for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                        if (insn instanceof MethodInsnNode call) {
                            if ("java/lang/Class".equals(call.owner)
                                && ("getMethod".equals(call.name)
                                    || "getDeclaredMethod".equals(call.name)
                                    || "getMethods".equals(call.name)
                                    || "getDeclaredMethods".equals(call.name)
                                    || "getField".equals(call.name)
                                    || "getDeclaredField".equals(call.name)
                                    || ("forName".equals(call.name) && "(Ljava/lang/String;)Ljava/lang/Class;".equals(call.desc)))) {
                                remainingDirectClassCalls++;
                            }
                            if ("com/hax/dmzmca/perf/CachedReflection".equals(call.owner)
                                && ("getMethods".equals(call.name) || "getDeclaredMethods".equals(call.name))) {
                                remainingDirectClassCalls++;
                            }
                        }
                    }
                }

                verifyClassNodeWithAsm(className, cn, verifyErrors);
            }
        }

        check(scanned >= 140, "Scanned DMZCA classes (" + scanned + ")");
        check(transformed >= 140, "Transformed DMZCA classes (" + transformed + ")");
        check(DmzcaPerfMixinPlugin.getOptimizedHelperCount() >= 50,
            "Replaced 50+ hot DMZCA helper methods, got=" + DmzcaPerfMixinPlugin.getOptimizedHelperCount());
        check(remainingDirectClassCalls == 0, "Zero uncached Class.*/CachedReflection.* calls remaining (got=" + remainingDirectClassCalls + ")");
        check(verifyErrors.isEmpty(), "ASM CheckClassAdapter passed on all " + transformed + " transformed DMZCA classes: " + verifyErrors);

        System.out.printf(
            "[ASM VERIFY DMZCA] Scanned=%d, Transformed=%d, RewrittenCalls=%d, ReplacedHelpers=%d, RemainingUncached=%d, Errors=0%n",
            scanned, transformed, DmzcaPerfMixinPlugin.getRewrittenCallCount(), DmzcaPerfMixinPlugin.getOptimizedHelperCount(), remainingDirectClassCalls
        );
    }

    private static void testTransformDmzAndUltraClasses(String dmzJarPath, String dmzUltraJarPath) throws Exception {
        List<String> verifyErrors = new ArrayList<>();
        String[] dmzTargets = new String[]{
            "com/dragonminez/client/render/DMZPlayerRenderer.class",
            "com/dragonminez/client/render/DMZRenderHand.class",
            "com/dragonminez/client/render/layer/DMZCustomArmorLayer.class",
            "com/dragonminez/client/render/layer/DMZHairLayer.class",
            "com/dragonminez/client/render/layer/DMZRacePartsLayer.class",
            "com/dragonminez/client/render/layer/DMZSkinLayer.class",
            "com/dragonminez/client/render/layer/DMZThirdPartyLayerForwarder.class"
        };

        int dmzTransformed = 0;
        int remainingEagerStats = 0;
        try (JarFile jar = new JarFile(dmzJarPath)) {
            for (String entryName : dmzTargets) {
                JarEntry entry = jar.getJarEntry(entryName);
                check(entry != null, "Found DragonMineZ target entry " + entryName);
                byte[] bytes;
                try (InputStream in = jar.getInputStream(entry)) {
                    bytes = in.readAllBytes();
                }
                ClassNode cn = new ClassNode();
                new ClassReader(bytes).accept(cn, 0);
                String className = entryName.substring(0, entryName.length() - 6).replace('/', '.');
                int mods = DmzcaPerfMixinPlugin.transformClassNode(className, cn);
                check(mods > 0, "Transformed DragonMineZ class " + className + " (mods=" + mods + ")");
                dmzTransformed++;

                // Ensure zero NEW StatsData immediately followed by LazyOptional.orElse remain
                for (MethodNode mn : cn.methods) {
                    if (mn.instructions == null) continue;
                    for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                        if (insn.getOpcode() == Opcodes.NEW
                            && insn instanceof TypeInsnNode tin
                            && "com/dragonminez/common/stats/StatsData".equals(tin.desc)) {
                            AbstractInsnNode cur = insn.getNext();
                            for (int step = 0; step < 8 && cur != null; step++, cur = cur.getNext()) {
                                if (cur instanceof MethodInsnNode min
                                    && "net/minecraftforge/common/util/LazyOptional".equals(min.owner)
                                    && "orElse".equals(min.name)) {
                                    remainingEagerStats++;
                                }
                            }
                        }
                    }
                }
                verifyClassNodeWithAsm(className, cn, verifyErrors);
            }
        }

        check(dmzTransformed == 7, "Transformed all 7 DragonMineZ render classes");
        check(DmzcaPerfMixinPlugin.getEliminatedEagerStatsCount() == 13,
            "Eliminated all 13 eager .orElse(new StatsData) sites in DragonMineZ (got=" + DmzcaPerfMixinPlugin.getEliminatedEagerStatsCount() + ")");
        check(remainingEagerStats == 0, "Zero remaining eager .orElse(new StatsData) sites in DragonMineZ");

        try (JarFile ultraJar = new JarFile(dmzUltraJarPath)) {
            String fplEntry = "com/dmzultra/client/forms/FormPartsLayer.class";
            JarEntry entry = ultraJar.getJarEntry(fplEntry);
            check(entry != null, "Found DMZ Ultra FormPartsLayer.class");
            byte[] bytes;
            try (InputStream in = ultraJar.getInputStream(entry)) {
                bytes = in.readAllBytes();
            }
            ClassNode cn = new ClassNode();
            new ClassReader(bytes).accept(cn, 0);
            int mods = DmzcaPerfMixinPlugin.transformClassNode("com.dmzultra.client.forms.FormPartsLayer", cn);
            check(mods == 1, "Transformed FormPartsLayer.planFor (mods=" + mods + ")");
            verifyClassNodeWithAsm("com.dmzultra.client.forms.FormPartsLayer", cn, verifyErrors);
        }

        check(verifyErrors.isEmpty(), "ASM CheckClassAdapter passed on all DragonMineZ + DMZ Ultra classes: " + verifyErrors);
        System.out.printf(
            "[ASM VERIFY DMZ+ULTRA] EliminatedEagerStats=%d, RenderAndTickPatches=%d, Errors=0%n",
            DmzcaPerfMixinPlugin.getEliminatedEagerStatsCount(),
            DmzcaPerfMixinPlugin.getRenderAndTickPatchCount()
        );
    }

    // -------------------------------------------------------------------------
    // 3. Microbenchmark (Old DMZCA uncached reflection vs DmzcaReflectionCache)
    // -------------------------------------------------------------------------

    private static void runMicrobenchmark() {
        VillagerStub stub = new VillagerStub();
        String[] levelNames = new String[]{"level", "m_9236_"};

        for (int i = 0; i < 5_000; i++) {
            legacyUncachedPipe(stub, "getName|m_7755_");
            legacyUncachedArray(stub, levelNames);
            DmzcaReflectionCache.invokePipe(stub, "getName|m_7755_");
            DmzcaReflectionCache.invokeArray(stub, levelNames, new Class<?>[0]);
        }

        final int N = 50_000;

        long t0 = System.nanoTime();
        int sink1 = 0;
        for (int i = 0; i < N; i++) {
            Object a = legacyUncachedPipe(stub, "getName|m_7755_");
            Object b = legacyUncachedArray(stub, levelNames);
            if (a != null) sink1++;
            if (b != null) sink1++;
        }
        long legacyNs = System.nanoTime() - t0;

        long t1 = System.nanoTime();
        int sink2 = 0;
        for (int i = 0; i < N; i++) {
            Object a = DmzcaReflectionCache.invokePipe(stub, "getName|m_7755_");
            Object b = DmzcaReflectionCache.invokeArray(stub, levelNames, new Class<?>[0]);
            if (a != null) sink2++;
            if (b != null) sink2++;
        }
        long cachedNs = System.nanoTime() - t1;

        check(sink1 == sink2 && sink2 == N * 2, "Benchmark parity check");
        double speedup = (double) legacyNs / Math.max(1L, cachedNs);
        check(speedup > 10.0, "Cached reflection speedup > 10x (got " + String.format("%.1fx", speedup) + ")");
        System.out.printf(
            "[BENCHMARK] %d pipe+array lookups: Legacy=%.2f ms vs Cached=%.2f ms (%.1fx faster!)%n",
            N, legacyNs / 1e6, cachedNs / 1e6, speedup
        );
    }

    private static Object legacyUncachedPipe(Object target, String namesPipe) {
        for (String name : namesPipe.split("\\|")) {
            List<Method> all = new ArrayList<>();
            for (Method m : target.getClass().getMethods().clone()) {
                all.add(m);
            }
            for (Class<?> c = target.getClass(); c != null; c = c.getSuperclass()) {
                for (Method m : c.getDeclaredMethods().clone()) {
                    all.add(m);
                }
            }
            for (Method m : all) {
                if (m.getName().equals(name) && m.getParameterCount() == 0) {
                    try {
                        m.setAccessible(true);
                        return m.invoke(target);
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
        return null;
    }

    private static Object legacyUncachedArray(Object target, String[] names) {
        for (String name : names) {
            try {
                Method m = target.getClass().getMethod(name);
                return m.invoke(target);
            } catch (ReflectiveOperationException | SecurityException ignored) {
            }
        }
        return null;
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 3) {
            throw new IllegalArgumentException("Expected paths to DMZCA.jar, dragonminez.jar, and dmzultra.jar");
        }
        testDirectClassWrappers();
        testPipeArrayAndSrgFallbacks();
        testV110RenderCaches();
        testConcurrency();
        testTransformAllDmzcaClasses(args[0]);
        testTransformDmzAndUltraClasses(args[1], args[2]);
        runMicrobenchmark();
        System.out.println("[TESTS] ALL " + passed + " ASSERTIONS PASSED!");
    }
}
