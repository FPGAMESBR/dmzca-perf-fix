package com.dmzcapf;

import net.minecraftforge.fml.loading.FMLLoader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Mixin plugin that performs surgical ASM bytecode optimizations during class loading:
 * <ol>
 *   <li>Rewrites uncached reflection calls and 45+ helper methods in DMZCA to {@link DmzcaReflectionCache}.</li>
 *   <li>Eliminates all 13 eager {@code LazyOptional.orElse(new StatsData(player))} allocations across
 *       DragonMineZ client render classes (recovering ~20.5% of Render thread CPU in villages).</li>
 *   <li>Adds distance LOD for DMZCA villager {@code NativeMcaPuppet} 3D voxel hair in {@code DMZHairLayer}.</li>
 *   <li>Adds per-entity frame/tick caching to DMZ Ultra's {@code FormPartsLayer.planFor}.</li>
 *   <li>Throttles {@code GenomeBridge.onTick}'s unthrottled {@code GeneticLineageArchive.captureNow} call.</li>
 * </ol>
 */
public final class DmzcaPerfMixinPlugin implements IMixinConfigPlugin {
    private static final String CACHE_OWNER = "com/dmzcapf/DmzcaReflectionCache";
    private static final String CLASS_OWNER = "java/lang/Class";
    private static final String DMZCA_CACHED_REFLECTION = "com/hax/dmzmca/perf/CachedReflection";
    private static final String STATS_DATA_INTERNAL = "com/dragonminez/common/stats/StatsData";
    private static final String LAZY_OPTIONAL_INTERNAL = "net/minecraftforge/common/util/LazyOptional";

    private static final String DESC_PIPE = "(Ljava/lang/Object;Ljava/lang/String;[Ljava/lang/Object;)Ljava/lang/Object;";
    private static final String DESC_STATIC_PIPE = "(Ljava/lang/Class;Ljava/lang/String;[Ljava/lang/Object;)Ljava/lang/Object;";
    private static final String DESC_ARRAY = "(Ljava/lang/Object;[Ljava/lang/String;[Ljava/lang/Class;[Ljava/lang/Object;)Ljava/lang/Object;";
    private static final String DESC_FIELD = "(Ljava/lang/Object;Ljava/lang/String;)Ljava/lang/Object;";
    private static final String DESC_GET_METHODS = "(Ljava/lang/Class;)[Ljava/lang/reflect/Method;";

    private static final Map<String, String> PIPE_NON_THROWING_HELPERS = Map.ofEntries(
        Map.entry("com.hax.dmzmca.client.NativeHybridTailRig", "call"),
        Map.entry("com.hax.dmzmca.client.NativeBioTailAnimator", "method"),
        Map.entry("com.hax.dmzmca.client.NativeTailMotion059", "invoke"),
        Map.entry("com.hax.dmzmca.client.NpcFusionFaceBlend059", "get"),
        Map.entry("com.hax.dmzmca.client.PlayerPotaraLeftEarring", "call"),
        Map.entry("com.hax.dmzmca.combat.KiControlBridge", "tryCall"),
        Map.entry("com.hax.dmzmca.genetics.FusionIdentityRecovery", "call"),
        Map.entry("com.hax.dmzmca.genetics.FusionNameGuard", "call"),
        Map.entry("com.hax.dmzmca.genetics.FusionPersona", "call"),
        Map.entry("com.hax.dmzmca.genetics.FusionStateGuard058", "call"),
        Map.entry("com.hax.dmzmca.genetics.FusionVisualRecovery", "call"),
        Map.entry("com.hax.dmzmca.genetics.NpcNpcLifecycle059", "call"),
        Map.entry("com.hax.dmzmca.genetics.NpcPotaraCakeBridge", "invoke"),
        Map.entry("com.hax.dmzmca.genetics.NpcPotaraUnfusionSafety", "call"),
        Map.entry("com.hax.dmzmca.genetics.PlayerDonorAppearance060", "call"),
        Map.entry("com.hax.dmzmca.genetics.PlayerFusionLook061", "call"),
        Map.entry("com.hax.dmzmca.genetics.PlayerPotaraBirthRecovery", "call"),
        Map.entry("com.hax.dmzmca.genetics.PlayerPotaraDeathLink", "call"),
        Map.entry("com.hax.dmzmca.genetics.PlayerPotaraGate", "call"),
        Map.entry("com.hax.dmzmca.genetics.PlayerPotaraNativeFusion", "call"),
        Map.entry("com.hax.dmzmca.genetics.PlayerPotaraRecovery055", "call"),
        Map.entry("com.hax.dmzmca.genetics.PotaraBabyEntity061", "call"),
        Map.entry("com.hax.dmzmca.genetics.PotaraBirthSafety", "call"),
        Map.entry("com.hax.dmzmca.genetics.PotaraBreedingRuntime", "invoke"),
        Map.entry("com.hax.dmzmca.genetics.PotaraCourtship", "call"),
        Map.entry("com.hax.dmzmca.genetics.PotaraFusionFx", "call"),
        Map.entry("com.hax.dmzmca.genetics.PotaraShutdownRecovery", "call"),
        Map.entry("com.hax.dmzmca.genetics.PotaraSpectatorStasis", "call"),
        Map.entry("com.hax.dmzmca.genetics.PotaraVisualCarrier", "call"),
        Map.entry("com.hax.dmzmca.genetics.ReincarnationAffectionReset", "call"),
        Map.entry("com.hax.dmzmca.genetics.ReincarnationSkillInheritance", "call")
    );

    private static final Map<String, String> PIPE_STRICT_THROWING_HELPERS = Map.of(
        "com.hax.dmzmca.combat.KiControlBridge", "call",
        "com.hax.dmzmca.genetics.PotaraGiftBridge", "call",
        "com.hax.dmzmca.sparring.SparringProgress", "call",
        "com.hax.dmzmca.teleport.McaKiTransmission", "invoke"
    );

    private static final Map<String, String> FIELD_PIPE_HELPERS = Map.ofEntries(
        Map.entry("com.hax.dmzmca.client.EditorPreviewPose", "get"),
        Map.entry("com.hax.dmzmca.client.EnmaReincarnationClient", "field"),
        Map.entry("com.hax.dmzmca.client.KoVisualGuard", "getField"),
        Map.entry("com.hax.dmzmca.client.McaNativeEditorTabs", "field"),
        Map.entry("com.hax.dmzmca.client.NativeBioTailAnimator", "field"),
        Map.entry("com.hax.dmzmca.client.NativeHybridTailRig", "field"),
        Map.entry("com.hax.dmzmca.client.NativeTailMotion059", "field"),
        Map.entry("com.hax.dmzmca.genetics.EnmaPendingGate", "field"),
        Map.entry("com.hax.dmzmca.genetics.HairEditorServer092", "field"),
        Map.entry("com.hax.dmzmca.genetics.NpcPotaraCakeBridge", "field"),
        Map.entry("com.hax.dmzmca.genetics.PlayerPotaraGate", "field"),
        Map.entry("com.hax.dmzmca.genetics.PlayerPotaraNativeFusion", "field"),
        Map.entry("com.hax.dmzmca.genetics.PotaraBreedingRuntime", "field"),
        Map.entry("com.hax.dmzmca.genetics.PotaraCourtship", "findField"),
        Map.entry("com.hax.dmzmca.genetics.PotaraVisualCarrier", "getField"),
        Map.entry("com.hax.dmzmca.genetics.ReincarnationSkillInheritance", "field"),
        Map.entry("com.hax.dmzmca.network.HairNetwork093", "field")
    );

    private static final AtomicInteger TRANSFORMED_CLASSES = new AtomicInteger();
    private static final AtomicInteger REWRITTEN_CALLS = new AtomicInteger();
    private static final AtomicInteger OPTIMIZED_HELPERS = new AtomicInteger();
    private static final AtomicInteger ELIMINATED_EAGER_STATS = new AtomicInteger();
    private static final AtomicInteger RENDER_AND_TICK_PATCHES = new AtomicInteger();

    private boolean dmzcaLoaded = true;
    private boolean dmzLoaded = true;
    private boolean dmzUltraLoaded = true;

    public static int getTransformedClassCount() {
        return TRANSFORMED_CLASSES.get();
    }

    public static int getRewrittenCallCount() {
        return REWRITTEN_CALLS.get();
    }

    public static int getOptimizedHelperCount() {
        return OPTIMIZED_HELPERS.get();
    }

    public static int getEliminatedEagerStatsCount() {
        return ELIMINATED_EAGER_STATS.get();
    }

    public static int getRenderAndTickPatchCount() {
        return RENDER_AND_TICK_PATCHES.get();
    }

    @Override
    public void onLoad(String mixinPackage) {
        try {
            var modList = FMLLoader.getLoadingModList();
            if (modList != null) {
                this.dmzcaLoaded = modList.getModFileById("dmzmcaunified") != null;
                this.dmzLoaded = modList.getModFileById("dragonminez") != null;
                this.dmzUltraLoaded = modList.getModFileById("dmzultra") != null;
            }
        } catch (Throwable ignored) {
            this.dmzcaLoaded = true;
            this.dmzLoaded = true;
            this.dmzUltraLoaded = true;
        }
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        if (targetClassName.startsWith("com.hax.dmzmca.")) {
            return this.dmzcaLoaded;
        }
        if (targetClassName.startsWith("com.dragonminez.")) {
            return this.dmzLoaded;
        }
        if (targetClassName.startsWith("com.dmzultra.")) {
            return this.dmzUltraLoaded;
        }
        return true;
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
    }

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
        transformClassNode(targetClassName, targetClass);
    }

    /**
     * Pure ASM transformation entry point (also directly exercised by standalone unit/ASM verification tests).
     *
     * @return total number of bytecode modifications applied to {@code targetClass}.
     */
    public static int transformClassNode(String targetClassName, ClassNode targetClass) {
        if (targetClass == null || targetClass.methods == null) {
            return 0;
        }

        int rewrites = 0;
        int helpers = 0;
        int eagerStats = 0;
        int renderTickPatches = 0;

        String pipeHelperMethod = PIPE_NON_THROWING_HELPERS.get(targetClassName);
        String strictPipeMethod = PIPE_STRICT_THROWING_HELPERS.get(targetClassName);
        String fieldHelperMethod = FIELD_PIPE_HELPERS.get(targetClassName);
        boolean isCachedReflection = "com.hax.dmzmca.perf.CachedReflection".equals(targetClassName);
        boolean isMcaGeneticsRuntime = "com.hax.dmzmca.genetics.McaGeneticsRuntime".equals(targetClassName);
        boolean isBirthSnapshot = "com.hax.dmzmca.genetics.PotaraBirthSnapshot".equals(targetClassName);
        boolean isKiControlBridge = "com.hax.dmzmca.combat.KiControlBridge".equals(targetClassName);
        boolean isGenomeBridge = "com.hax.dmzmca.genetics.GenomeBridge".equals(targetClassName);
        boolean isDmzHairLayer = "com.dragonminez.client.render.layer.DMZHairLayer".equals(targetClassName);
        boolean isFormPartsLayer = "com.dmzultra.client.forms.FormPartsLayer".equals(targetClassName);
        boolean isDmzClass = targetClassName.startsWith("com.dragonminez.");

        if (isFormPartsLayer) {
            renderTickPatches += optimizeFormPartsLayer(targetClass);
        }

        for (MethodNode mn : targetClass.methods) {
            boolean isStatic = (mn.access & Opcodes.ACC_STATIC) != 0;

            if (isCachedReflection && isStatic && DESC_GET_METHODS.equals(mn.desc)) {
                if ("getMethods".equals(mn.name)) {
                    replaceWithStaticForward(mn, "getMethods", DESC_GET_METHODS, 1);
                    helpers++;
                    continue;
                }
                if ("getDeclaredMethods".equals(mn.name)) {
                    replaceWithStaticForward(mn, "getDeclaredMethods", DESC_GET_METHODS, 1);
                    helpers++;
                    continue;
                }
            }

            if (isMcaGeneticsRuntime && isStatic && "invoke".equals(mn.name) && DESC_ARRAY.equals(mn.desc)) {
                replaceWithStaticForward(mn, "invokeArray", DESC_ARRAY, 4);
                helpers++;
                continue;
            }

            if (isBirthSnapshot && isStatic && "call".equals(mn.name) && DESC_PIPE.equals(mn.desc)) {
                replaceWithStaticForward(mn, "invokePipeThrowing", DESC_PIPE, 3);
                helpers++;
                continue;
            }

            if (strictPipeMethod != null && isStatic && strictPipeMethod.equals(mn.name) && DESC_PIPE.equals(mn.desc)) {
                replaceWithStaticForward(mn, "invokePipeThrowingStrict", DESC_PIPE, 3);
                helpers++;
                continue;
            }

            if (isKiControlBridge && isStatic && "invokeStatic".equals(mn.name) && DESC_STATIC_PIPE.equals(mn.desc)) {
                replaceWithStaticForward(mn, "invokeStaticPipeThrowing", DESC_STATIC_PIPE, 3);
                helpers++;
                continue;
            }

            if (pipeHelperMethod != null && isStatic && pipeHelperMethod.equals(mn.name) && DESC_PIPE.equals(mn.desc)) {
                replaceWithStaticForward(mn, "invokePipe", DESC_PIPE, 3);
                helpers++;
                continue;
            }

            if (fieldHelperMethod != null && isStatic && fieldHelperMethod.equals(mn.name) && DESC_FIELD.equals(mn.desc)) {
                replaceWithStaticForward(mn, "getFieldPipe", DESC_FIELD, 2);
                helpers++;
                continue;
            }

            if (isGenomeBridge && isStatic && "onTick".equals(mn.name)) {
                renderTickPatches += rewriteGenomeBridgeOnTick(mn);
            }

            if (isDmzHairLayer) {
                renderTickPatches += optimizeDmzHairLayerMethod(mn);
            }

            if (isDmzClass) {
                eagerStats += rewriteEagerStatsDataOrElse(mn);
            }

            rewrites += rewriteReflectionCalls(mn);
        }

        int total = rewrites + helpers + eagerStats + renderTickPatches;
        if (total > 0) {
            TRANSFORMED_CLASSES.incrementAndGet();
            REWRITTEN_CALLS.addAndGet(rewrites);
            OPTIMIZED_HELPERS.addAndGet(helpers);
            ELIMINATED_EAGER_STATS.addAndGet(eagerStats);
            RENDER_AND_TICK_PATCHES.addAndGet(renderTickPatches);
        }
        return total;
    }

    /**
     * Rewrites the 5-instruction pattern:
     * <pre>
     *   NEW com/dragonminez/common/stats/StatsData
     *   DUP
     *   ALOAD playerVar
     *   INVOKESPECIAL com/dragonminez/common/stats/StatsData.&lt;init&gt;(Lnet/minecraft/world/entity/player/Player;)V
     *   INVOKEVIRTUAL net/minecraftforge/common/util/LazyOptional.orElse(Ljava/lang/Object;)Ljava/lang/Object;
     * </pre>
     * into:
     * <pre>
     *   ALOAD playerVar
     *   INVOKESTATIC com/dmzcapf/DmzcaReflectionCache.orElseStatsData(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;
     * </pre>
     */
    private static int rewriteEagerStatsDataOrElse(MethodNode mn) {
        if (mn.instructions == null) {
            return 0;
        }
        int count = 0;
        for (AbstractInsnNode node = mn.instructions.getFirst(); node != null; ) {
            AbstractInsnNode next = node.getNext();
            if (node.getOpcode() == Opcodes.NEW
                && node instanceof TypeInsnNode newInsn
                && STATS_DATA_INTERNAL.equals(newInsn.desc)) {
                AbstractInsnNode n1 = nextRealInsn(node.getNext());
                AbstractInsnNode n2 = (n1 != null) ? nextRealInsn(n1.getNext()) : null;
                AbstractInsnNode n3 = (n2 != null) ? nextRealInsn(n2.getNext()) : null;
                AbstractInsnNode n4 = (n3 != null) ? nextRealInsn(n3.getNext()) : null;

                if (n1 != null && n1.getOpcode() == Opcodes.DUP
                    && n2 instanceof VarInsnNode aloadInsn && aloadInsn.getOpcode() == Opcodes.ALOAD
                    && n3 instanceof MethodInsnNode initInsn
                    && initInsn.getOpcode() == Opcodes.INVOKESPECIAL
                    && STATS_DATA_INTERNAL.equals(initInsn.owner)
                    && "<init>".equals(initInsn.name)
                    && "(Lnet/minecraft/world/entity/player/Player;)V".equals(initInsn.desc)
                    && n4 instanceof MethodInsnNode orElseInsn
                    && orElseInsn.getOpcode() == Opcodes.INVOKEVIRTUAL
                    && LAZY_OPTIONAL_INTERNAL.equals(orElseInsn.owner)
                    && "orElse".equals(orElseInsn.name)
                    && "(Ljava/lang/Object;)Ljava/lang/Object;".equals(orElseInsn.desc)) {

                    int playerVar = aloadInsn.var;
                    next = n4.getNext();

                    mn.instructions.insertBefore(node, new VarInsnNode(Opcodes.ALOAD, playerVar));
                    mn.instructions.insertBefore(
                        node,
                        new MethodInsnNode(
                            Opcodes.INVOKESTATIC,
                            CACHE_OWNER,
                            "orElseStatsData",
                            "(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;",
                            false
                        )
                    );

                    mn.instructions.remove(node);
                    mn.instructions.remove(n1);
                    mn.instructions.remove(n2);
                    mn.instructions.remove(n3);
                    mn.instructions.remove(n4);
                    count++;
                }
            }
            node = next;
        }
        return count;
    }

    private static AbstractInsnNode nextRealInsn(AbstractInsnNode node) {
        AbstractInsnNode cur = node;
        while (cur != null && cur.getOpcode() < 0) {
            cur = cur.getNext();
        }
        return cur;
    }

    /**
     * Optimizes {@code DMZHairLayer} distance thresholds for DMZCA {@code NativeMcaPuppet} villagers:
     * <ul>
     *   <li>{@code wantsPixelDetail(Entity)}: 8-block pixel cell detail for puppets vs 32 blocks for players.</li>
     *   <li>{@code physicsSubsteps(AbstractClientPlayer)}: 1 substep within 12 blocks for puppets vs 4/1 up to 48 blocks for players.</li>
     *   <li>{@code shouldRenderHair(AbstractClientPlayer)}: culls 3D voxel hair on puppets beyond 28 blocks (except in portraits).</li>
     * </ul>
     */
    private static int optimizeDmzHairLayerMethod(MethodNode mn) {
        if (mn.instructions == null) {
            return 0;
        }
        int patches = 0;
        int entityVar = ((mn.access & Opcodes.ACC_STATIC) != 0) ? 0 : 1;

        if ("wantsPixelDetail".equals(mn.name) && "(Lnet/minecraft/world/entity/Entity;)Z".equals(mn.desc)) {
            for (AbstractInsnNode node = mn.instructions.getFirst(); node != null; node = node.getNext()) {
                if (node instanceof LdcInsnNode ldc && ldc.cst instanceof Double d && d == 1024.0d) {
                    mn.instructions.insertBefore(ldc, new VarInsnNode(Opcodes.ALOAD, entityVar));
                    mn.instructions.insertBefore(
                        ldc,
                        new MethodInsnNode(Opcodes.INVOKESTATIC, CACHE_OWNER, "getHairPixelDetailDistSqr", "(Ljava/lang/Object;)D", false)
                    );
                    mn.instructions.remove(ldc);
                    patches++;
                    break;
                }
            }
        } else if ("physicsSubsteps".equals(mn.name) && "(Lnet/minecraft/client/player/AbstractClientPlayer;)I".equals(mn.desc)) {
            for (AbstractInsnNode node = mn.instructions.getFirst(); node != null; ) {
                AbstractInsnNode next = node.getNext();
                if (node instanceof LdcInsnNode ldc && ldc.cst instanceof Double d) {
                    if (d == 2304.0d) {
                        mn.instructions.insertBefore(ldc, new VarInsnNode(Opcodes.ALOAD, entityVar));
                        mn.instructions.insertBefore(
                            ldc,
                            new MethodInsnNode(Opcodes.INVOKESTATIC, CACHE_OWNER, "getHairMaxPhysicsDistSqr", "(Ljava/lang/Object;)D", false)
                        );
                        mn.instructions.remove(ldc);
                        patches++;
                    } else if (d == 576.0d) {
                        mn.instructions.insertBefore(ldc, new VarInsnNode(Opcodes.ALOAD, entityVar));
                        mn.instructions.insertBefore(
                            ldc,
                            new MethodInsnNode(Opcodes.INVOKESTATIC, CACHE_OWNER, "getHairFullPhysicsDistSqr", "(Ljava/lang/Object;)D", false)
                        );
                        mn.instructions.remove(ldc);
                        patches++;
                    }
                }
                node = next;
            }
        } else if ("shouldRenderHair".equals(mn.name) && "(Lnet/minecraft/client/player/AbstractClientPlayer;)Z".equals(mn.desc)) {
            for (AbstractInsnNode node = mn.instructions.getFirst(); node != null; node = node.getNext()) {
                if (node instanceof MethodInsnNode call
                    && call.getOpcode() == Opcodes.INVOKESTATIC
                    && "com/dragonminez/client/render/firstperson/dto/FirstPersonManager".equals(call.owner)
                    && "shouldRenderFirstPerson".equals(call.name)
                    && "(Lnet/minecraft/world/entity/player/Player;)Z".equals(call.desc)) {
                    call.owner = CACHE_OWNER;
                    call.name = "shouldSkipWorldHair";
                    call.desc = "(Ljava/lang/Object;)Z";
                    call.itf = false;
                    patches++;
                    break;
                }
            }
        }
        return patches;
    }

    /**
     * Wraps {@code FormPartsLayer.planFor(AbstractClientPlayer, float)} with a lock-free per-entity
     * frame/tick cache so multi-villager rendering does not thrash the 1-slot static {@code lookOf} field
     * or recompute {@code FormParts.state(player)} on all 25 bones of every entity every frame.
     */
    private static int optimizeFormPartsLayer(ClassNode cn) {
        final String planDesc = "(Lnet/minecraft/client/player/AbstractClientPlayer;F)Lcom/dmzultra/client/forms/FormPartsLayer$Plan;";
        MethodNode target = null;
        for (MethodNode mn : cn.methods) {
            if ("dmzcapf$planForOrig".equals(mn.name)) {
                return 0; // Already transformed
            }
            if ("planFor".equals(mn.name) && planDesc.equals(mn.desc) && (mn.access & Opcodes.ACC_STATIC) == 0) {
                target = mn;
            }
        }
        if (target == null) {
            return 0;
        }

        int origAccess = target.access;
        // Rename original method keeping its bytecode and stack frames 100% intact
        target.name = "dmzcapf$planForOrig";
        target.access = (origAccess & ~(Opcodes.ACC_PRIVATE | Opcodes.ACC_PROTECTED)) | Opcodes.ACC_PUBLIC;

        // Add branchless wrapper planFor(AbstractClientPlayer, float) preserving original visibility
        MethodNode wrapper = new MethodNode(
            origAccess,
            "planFor",
            planDesc,
            target.signature,
            null
        );
        InsnList insns = wrapper.instructions;
        insns.add(new VarInsnNode(Opcodes.ALOAD, 0));
        insns.add(new VarInsnNode(Opcodes.ALOAD, 1));
        insns.add(new VarInsnNode(Opcodes.FLOAD, 2));
        insns.add(new MethodInsnNode(
            Opcodes.INVOKESTATIC,
            CACHE_OWNER,
            "getOrComputeFormPlan",
            "(Ljava/lang/Object;Ljava/lang/Object;F)Ljava/lang/Object;",
            false
        ));
        insns.add(new TypeInsnNode(Opcodes.CHECKCAST, "com/dmzultra/client/forms/FormPartsLayer$Plan"));
        insns.add(new InsnNode(Opcodes.ARETURN));
        wrapper.maxStack = 3;
        wrapper.maxLocals = 3;
        cn.methods.add(wrapper);
        return 1;
    }

    /**
     * Rewrites {@code GeneticLineageArchive.captureNow(entity)} inside {@code GenomeBridge.onTick(entity)}
     * to call {@code GeneticLineageArchive.capture(entity)} (which uses DMZCA's 128-tick stagger).
     */
    private static int rewriteGenomeBridgeOnTick(MethodNode mn) {
        if (mn.instructions == null) {
            return 0;
        }
        int patches = 0;
        for (AbstractInsnNode node = mn.instructions.getFirst(); node != null; node = node.getNext()) {
            if (node instanceof MethodInsnNode call
                && call.getOpcode() == Opcodes.INVOKESTATIC
                && "com/hax/dmzmca/genetics/GeneticLineageArchive".equals(call.owner)
                && "captureNow".equals(call.name)
                && "(Lnet/minecraft/world/entity/Entity;)V".equals(call.desc)) {
                call.name = "capture";
                patches++;
            }
        }
        return patches;
    }

    private static void replaceWithStaticForward(MethodNode mn, String targetMethod, String desc, int refParamCount) {
        mn.instructions.clear();
        if (mn.tryCatchBlocks != null) {
            mn.tryCatchBlocks.clear();
        }
        if (mn.localVariables != null) {
            mn.localVariables.clear();
        }
        if (mn.visibleLocalVariableAnnotations != null) {
            mn.visibleLocalVariableAnnotations.clear();
        }
        if (mn.invisibleLocalVariableAnnotations != null) {
            mn.invisibleLocalVariableAnnotations.clear();
        }

        InsnList insns = mn.instructions;
        for (int i = 0; i < refParamCount; i++) {
            insns.add(new VarInsnNode(Opcodes.ALOAD, i));
        }
        insns.add(new MethodInsnNode(Opcodes.INVOKESTATIC, CACHE_OWNER, targetMethod, desc, false));
        insns.add(new InsnNode(Opcodes.ARETURN));
        mn.maxStack = refParamCount;
        mn.maxLocals = refParamCount;
    }

    private static int rewriteReflectionCalls(MethodNode mn) {
        if (mn.instructions == null) {
            return 0;
        }
        int count = 0;
        for (AbstractInsnNode node = mn.instructions.getFirst(); node != null; node = node.getNext()) {
            if (!(node instanceof MethodInsnNode call)) {
                continue;
            }
            if (call.getOpcode() == Opcodes.INVOKEVIRTUAL && CLASS_OWNER.equals(call.owner)) {
                if ("getMethod".equals(call.name) && "(Ljava/lang/String;[Ljava/lang/Class;)Ljava/lang/reflect/Method;".equals(call.desc)) {
                    call.setOpcode(Opcodes.INVOKESTATIC);
                    call.owner = CACHE_OWNER;
                    call.desc = "(Ljava/lang/Class;Ljava/lang/String;[Ljava/lang/Class;)Ljava/lang/reflect/Method;";
                    call.itf = false;
                    count++;
                } else if ("getDeclaredMethod".equals(call.name) && "(Ljava/lang/String;[Ljava/lang/Class;)Ljava/lang/reflect/Method;".equals(call.desc)) {
                    call.setOpcode(Opcodes.INVOKESTATIC);
                    call.owner = CACHE_OWNER;
                    call.desc = "(Ljava/lang/Class;Ljava/lang/String;[Ljava/lang/Class;)Ljava/lang/reflect/Method;";
                    call.itf = false;
                    count++;
                } else if ("getMethods".equals(call.name) && "()[Ljava/lang/reflect/Method;".equals(call.desc)) {
                    call.setOpcode(Opcodes.INVOKESTATIC);
                    call.owner = CACHE_OWNER;
                    call.desc = "(Ljava/lang/Class;)[Ljava/lang/reflect/Method;";
                    call.itf = false;
                    count++;
                } else if ("getDeclaredMethods".equals(call.name) && "()[Ljava/lang/reflect/Method;".equals(call.desc)) {
                    call.setOpcode(Opcodes.INVOKESTATIC);
                    call.owner = CACHE_OWNER;
                    call.desc = "(Ljava/lang/Class;)[Ljava/lang/reflect/Method;";
                    call.itf = false;
                    count++;
                } else if ("getField".equals(call.name) && "(Ljava/lang/String;)Ljava/lang/reflect/Field;".equals(call.desc)) {
                    call.setOpcode(Opcodes.INVOKESTATIC);
                    call.owner = CACHE_OWNER;
                    call.desc = "(Ljava/lang/Class;Ljava/lang/String;)Ljava/lang/reflect/Field;";
                    call.itf = false;
                    count++;
                } else if ("getDeclaredField".equals(call.name) && "(Ljava/lang/String;)Ljava/lang/reflect/Field;".equals(call.desc)) {
                    call.setOpcode(Opcodes.INVOKESTATIC);
                    call.owner = CACHE_OWNER;
                    call.desc = "(Ljava/lang/Class;Ljava/lang/String;)Ljava/lang/reflect/Field;";
                    call.itf = false;
                    count++;
                }
            } else if (call.getOpcode() == Opcodes.INVOKESTATIC && CLASS_OWNER.equals(call.owner)) {
                if ("forName".equals(call.name) && "(Ljava/lang/String;)Ljava/lang/Class;".equals(call.desc)) {
                    call.owner = CACHE_OWNER;
                    call.itf = false;
                    count++;
                }
            } else if (call.getOpcode() == Opcodes.INVOKESTATIC && DMZCA_CACHED_REFLECTION.equals(call.owner)) {
                if (("getMethods".equals(call.name) || "getDeclaredMethods".equals(call.name))
                    && DESC_GET_METHODS.equals(call.desc)) {
                    call.owner = CACHE_OWNER;
                    call.itf = false;
                    count++;
                }
            }
        }
        return count;
    }
}
