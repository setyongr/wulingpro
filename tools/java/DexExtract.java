import org.jf.dexlib2.AccessFlags;
import org.jf.dexlib2.DexFileFactory;
import org.jf.dexlib2.Opcode;
import org.jf.dexlib2.Opcodes;
import org.jf.dexlib2.builder.BuilderInstruction;
import org.jf.dexlib2.builder.MutableMethodImplementation;
import org.jf.dexlib2.builder.instruction.BuilderInstruction10x;
import org.jf.dexlib2.builder.instruction.BuilderInstruction11x;
import org.jf.dexlib2.builder.instruction.BuilderInstruction11n;
import org.jf.dexlib2.builder.instruction.BuilderInstruction21t;
import org.jf.dexlib2.builder.instruction.BuilderInstruction3rc;
import org.jf.dexlib2.builder.instruction.BuilderInstruction21c;
import org.jf.dexlib2.builder.instruction.BuilderInstruction35c;
import org.jf.dexlib2.iface.Annotation;
import org.jf.dexlib2.iface.AnnotationElement;
import org.jf.dexlib2.iface.ClassDef;
import org.jf.dexlib2.iface.DexFile;
import org.jf.dexlib2.iface.ExceptionHandler;
import org.jf.dexlib2.iface.Field;
import org.jf.dexlib2.iface.Method;
import org.jf.dexlib2.iface.MethodParameter;
import org.jf.dexlib2.iface.TryBlock;
import org.jf.dexlib2.iface.instruction.Instruction;
import org.jf.dexlib2.iface.instruction.ReferenceInstruction;
import org.jf.dexlib2.iface.instruction.OneRegisterInstruction;
import org.jf.dexlib2.iface.instruction.formats.Instruction35c;
import org.jf.dexlib2.iface.reference.CallSiteReference;
import org.jf.dexlib2.iface.reference.FieldReference;
import org.jf.dexlib2.iface.reference.MethodHandleReference;
import org.jf.dexlib2.iface.reference.MethodReference;
import org.jf.dexlib2.iface.reference.Reference;
import org.jf.dexlib2.iface.reference.StringReference;
import org.jf.dexlib2.iface.reference.TypeReference;
import org.jf.dexlib2.iface.value.AnnotationEncodedValue;
import org.jf.dexlib2.iface.value.ArrayEncodedValue;
import org.jf.dexlib2.iface.value.EncodedValue;
import org.jf.dexlib2.iface.value.EnumEncodedValue;
import org.jf.dexlib2.iface.value.FieldEncodedValue;
import org.jf.dexlib2.iface.value.MethodEncodedValue;
import org.jf.dexlib2.iface.value.MethodHandleEncodedValue;
import org.jf.dexlib2.iface.value.MethodTypeEncodedValue;
import org.jf.dexlib2.iface.value.TypeEncodedValue;
import org.jf.dexlib2.iface.value.StringEncodedValue;
import org.jf.dexlib2.immutable.ImmutableClassDef;
import org.jf.dexlib2.immutable.ImmutableMethod;
import org.jf.dexlib2.immutable.ImmutableMethodImplementation;
import org.jf.dexlib2.immutable.reference.ImmutableMethodReference;
import org.jf.dexlib2.immutable.reference.ImmutableTypeReference;
import org.jf.dexlib2.immutable.reference.ImmutableStringReference;
import org.jf.dexlib2.immutable.instruction.ImmutableInstruction21c;
import org.jf.dexlib2.immutable.instruction.ImmutableInstruction31c;
import org.jf.dexlib2.immutable.value.ImmutableStringEncodedValue;
import org.jf.dexlib2.immutable.reference.ImmutableFieldReference;
import org.jf.dexlib2.rewriter.EncodedValueRewriter;
import org.jf.dexlib2.rewriter.FieldReferenceRewriter;
import org.jf.dexlib2.rewriter.DexRewriter;
import org.jf.dexlib2.rewriter.InstructionRewriter;
import org.jf.dexlib2.rewriter.Rewriter;
import org.jf.dexlib2.rewriter.RewriterModule;
import org.jf.dexlib2.rewriter.Rewriters;
import org.jf.dexlib2.writer.io.FileDataStore;
import org.jf.dexlib2.writer.pool.DexPool;

import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileWriter;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

/**
 * Deterministically filters the original APK dex set for the independent host.
 *
 * Removes every com.yonyou.cip.sgmw class, including the original host R and
 * generated data-binding mapper. The one generated androidx aggregator that
 * points at the host mapper is rewired to the PATEO SDK mapper, then the kept
 * bytecode is rescanned to prove no reference to a removed host class survives.
 */
public final class DexExtract {
    private static final String HOST_PREFIX = "Lcom/yonyou/cip/sgmw/";
    private static final String KOTLIN_PREFIX = "Lkotlin/";
    private static final String AGGREGATOR = "Landroidx/databinding/DataBinderMapperImpl;";
    private static final String OLD_MAPPER = "Lcom/yonyou/cip/sgmw/DataBinderMapperImpl;";
    private static final String SDK_MAPPER = "Lcom/qinggan/app/arielapp/DataBinderMapperImpl;";
    private static final String PROVIDER_OWNER = "Lcom/qinggan/app/arielapp/capability/upgrade/AppUpgradeManager;";
    private static final String OLD_PROVIDER = "com.qinggan.app.arielapp.id.sdk.fileprovider";
    private static final String NEW_PROVIDER = "dev.wuling.essentials.fileprovider";
    private static final String BLUEKEY = "Lcom/qinggan/bluekey/";
    private static final String TSP = "Lcom/qinggan/mobile/tsp/";
    private static final String OLD_BLE_PERMISSION = "com.pateo.app.permission.BIND_BLE_SERVICE";
    private static final String NEW_BLE_PERMISSION = "dev.wuling.essentials.permission.BIND_BLE_SERVICE";
    private static final String CAST_HOOKS = "Ldev/wuling/essentials/AaCastHooks;";
    private static final Set<String> CAST_PATCH_OWNERS = Set.of(
            "Lcom/qinggan/app/arielapp/capability/cast/ArielCastManager$1;",
            "Lcom/qinggan/app/castlib/castview/AbstractCastViewManager;",
            "Lcom/qinggan/app/arielapp/capability/cast/stable/StablePresentationManager;",
            "Lcom/qinggan/app/arielapp/capability/cast/touch/CastTouchMultiFingerDispatch;",
            "Lcom/qinggan/app/arielapp/helper/AppManager;",
            "Lcom/qinggan/app/arielapp/capability/cast/lifecycle/ArielVirtualClickLifecycler$HomeWatcherReceiver;");

    private DexExtract() {
    }

    public static void main(String[] args) {
        if (args.length != 3) {
            System.err.println("usage: DexExtract <original-dex-dir> <output-dex-dir> <report.tsv>");
            System.exit(2);
        }
        File inputDir = new File(args[0]);
        File outputDir = new File(args[1]);
        File report = new File(args[2]);
        File[] inputs = inputDir.listFiles((dir, name) -> name.matches("classes[0-9]*\\.dex"));
        if (inputs == null || inputs.length == 0) {
            fail("No classes*.dex found in " + inputDir);
        }
        Arrays.sort(inputs, Comparator.comparing(File::getName));
        if (!outputDir.isDirectory() && !outputDir.mkdirs()) {
            fail("Cannot create " + outputDir);
        }
        int totalIn = 0;
        int totalKept = 0;
        int totalRemovedHost = 0;
        int totalRemovedKotlin = 0;
        int aggregatorPatches = 0;
        int providerPatches = 0;
        final int[] blePermissionEdits = {0};
        int httpLoggingEdits = 0;
        final int[] aaCastEdits = {0};
        List<String> failures = new ArrayList<>();
        try (PrintWriter out = new PrintWriter(new FileWriter(report, StandardCharsets.UTF_8))) {
            out.println("input\tinput_classes\tkept_classes\tremoved_host_classes\tremoved_kotlin_classes\tdex_version\toutput");
            for (File input : inputs) {
                int dexVersion = readDexVersion(input);
                if (dexVersion > 37) {
                    fail(input.getName() + " has dex version 0" + dexVersion
                            + "; manifest minSdk 24 requires 037 or lower");
                }
                Opcodes opcodes = Opcodes.forDexVersion(dexVersion);
                DexFile dex = DexFileFactory.loadDexFile(input, opcodes);
                Set<ClassDef> kept = new LinkedHashSet<>();
                int inputCount = 0;
                int removedHost = 0;
                int removedKotlin = 0;
                for (ClassDef cls : dex.getClasses()) {
                    inputCount++;
                    String type = cls.getType();
                    if (type.startsWith(HOST_PREFIX)) {
                        removedHost++;
                        continue;
                    }
                    if (type.startsWith(KOTLIN_PREFIX)) {
                        // The app is compiled with Android Studio's Kotlin
                        // compiler and packages its matching stdlib. Do not
                        // mix two Kotlin runtimes in one class loader.
                        removedKotlin++;
                        continue;
                    }
                    if (AGGREGATOR.equals(type)) {
                        cls = patchAggregator(cls);
                        aggregatorPatches++;
                    }
                    if (PROVIDER_OWNER.equals(type)) {
                        cls = patchProviderAuthority(cls);
                        providerPatches++;
                    }
                    if (type.startsWith(BLUEKEY)) {
                        cls = relocateStrings(cls, OLD_BLE_PERMISSION, NEW_BLE_PERMISSION, blePermissionEdits);
                    }
                    if ((TSP + "manager/ServiceManager;").equals(type)) {
                        cls = disableHttpBodyLogging(cls);
                        httpLoggingEdits++;
                    }
                    if (type.startsWith(BLUEKEY) || type.startsWith(TSP)) {
                        cls = removeSensitiveAndroidLogs(cls);
                    }
                    if (CAST_PATCH_OWNERS.contains(type)) {
                        cls = patchAaCast(cls, aaCastEdits);
                    }
                    kept.add(cls);
                }
                if (kept.isEmpty()) {
                    fail("Filtering " + input + " produced an empty dex");
                }
                verifyNoHostReferences(kept, failures);
                File output = new File(outputDir, input.getName());
                writeDex(output, kept, opcodes);
                verifyDexVersion(output, dexVersion);
                totalIn += inputCount;
                totalKept += kept.size();
                totalRemovedHost += removedHost;
                totalRemovedKotlin += removedKotlin;
                out.println(input.getName() + "\t" + inputCount + "\t" + kept.size() + "\t"
                        + removedHost + "\t" + removedKotlin + "\t" + dexVersion + "\t"
                        + output.getName());
                System.out.println(input.getName() + ": input=" + inputCount + " kept=" + kept.size()
                        + " removed_host=" + removedHost + " removed_kotlin=" + removedKotlin
                        + " dex_version=0" + dexVersion + " sha256=" + sha256(output));
            }
            out.println("TOTAL\t" + totalIn + "\t" + totalKept + "\t" + totalRemovedHost
                    + "\t" + totalRemovedKotlin + "\t");
        } catch (IOException e) {
            fail("Dex filtering failed: " + e);
        }
        if (aggregatorPatches != 1) {
            failures.add("expected exactly one " + AGGREGATOR + " patch, got " + aggregatorPatches);
        }
        if (providerPatches != 1) {
            failures.add("expected one SDK provider-authority owner, got " + providerPatches);
        }
        if (blePermissionEdits[0] < 2 || httpLoggingEdits != 1) {
            failures.add("expected BLE permission definition/use and one HTTP logging configuration");
        }
        if (aaCastEdits[0] != 10) {
            failures.add("expected ten pinned AA cast hooks, got " + aaCastEdits[0]);
        }
        if (!failures.isEmpty()) {
            fail("Extraction invariant failed:\n  " + String.join("\n  ", failures));
        }
        System.out.println("TOTAL: input=" + totalIn + " kept=" + totalKept
                + " removed_host=" + totalRemovedHost + " removed_kotlin=" + totalRemovedKotlin
                + " aggregator_patches=" + aggregatorPatches);
        System.out.println("TRANSFORMS aggregator_patches=" + aggregatorPatches
                + " provider_patches=" + providerPatches
                + " ble_permission_edits=" + blePermissionEdits[0]
                + " http_logging_edits=" + httpLoggingEdits
                + " aa_cast_hooks=" + aaCastEdits[0]);
    }

    private enum HookMode {
        VOID_PREHOOK,
        GUARD_RETURN_VOID,
        GUARD_RETURN_TRUE,
        REPLACE_TOUCH_DISPATCH
    }

    /** Add opt-in Android Auto Stream 0 hooks without removing normal SDK capture behavior. */
    private static ClassDef patchAaCast(ClassDef cls, int[] changed) {
        List<Method> direct = new ArrayList<>();
        List<Method> virtual = new ArrayList<>();
        String owner = cls.getType();
        for (Method method : cls.getMethods()) {
            String hook = null;
            List<String> hookParameters = null;
            HookMode mode = null;
            int argStartOffset = 0; // relative to firstParameter; -1 means `this`
            int argWords = 0;
            String name = method.getName();
            List<? extends CharSequence> params = method.getParameterTypes();

            if (owner.equals("Lcom/qinggan/app/arielapp/capability/cast/ArielCastManager$1;")) {
                if (name.equals("onConnect") && params.equals(List.of("Z"))) {
                    hook = "onCastConnect";
                    hookParameters = List.of("Z");
                    mode = HookMode.VOID_PREHOOK;
                    argStartOffset = 0;
                    argWords = 1;
                } else if (name.equals("onEncoderInit") && params.equals(List.of("I", "I", "I"))) {
                    hook = "onEncoderInit";
                    hookParameters = List.of("I", "I", "I");
                    mode = HookMode.VOID_PREHOOK;
                    argStartOffset = 0;
                    argWords = 3;
                } else if (name.equals("onPresentationManagerCreate") && params.size() == 5) {
                    hook = "onPresentationManagerCreate";
                    hookParameters = List.of("Ljava/lang/String;", "I", "Landroid/view/Surface;", "Ljava/lang/Object;", "Ljava/lang/Object;");
                    mode = HookMode.GUARD_RETURN_VOID;
                    argStartOffset = 0;
                    argWords = 5;
                }
            } else if (owner.equals("Lcom/qinggan/app/castlib/castview/AbstractCastViewManager;")) {
                if (name.equals("updateSurface") && params.equals(List.of("I", "Landroid/view/Surface;"))) {
                    hook = "onUpdateSurface";
                    hookParameters = List.of("I", "Landroid/view/Surface;");
                    mode = HookMode.VOID_PREHOOK;
                    argStartOffset = 0;
                    argWords = 2;
                } else if (name.equals("onDestory") && params.equals(List.of("I"))) {
                    hook = "onDestroyStream";
                    hookParameters = List.of("I");
                    mode = HookMode.GUARD_RETURN_VOID;
                    argStartOffset = 0;
                    argWords = 1;
                } else if (name.equals("containsLauncherPresentation") && params.isEmpty()) {
                    hook = "hasActivePresentation";
                    hookParameters = List.of("Ljava/lang/Object;");
                    mode = HookMode.GUARD_RETURN_TRUE;
                    argStartOffset = -1;
                    argWords = 1;
                }
            } else if (owner.equals("Lcom/qinggan/app/arielapp/capability/cast/stable/StablePresentationManager;")) {
                if (name.equals("showCastContentView") && params.isEmpty()) {
                    hook = "onShowCastContent";
                    hookParameters = List.of();
                    mode = HookMode.GUARD_RETURN_VOID;
                    argStartOffset = 0;
                    argWords = 0;
                }
            } else if (owner.equals("Lcom/qinggan/app/arielapp/capability/cast/touch/CastTouchMultiFingerDispatch;")) {
                if (name.equals("doMotionEvent") && params.equals(List.of("Landroid/view/MotionEvent;"))) {
                    hook = "dispatchTouch";
                    hookParameters = List.of("Landroid/view/MotionEvent;");
                    mode = HookMode.REPLACE_TOUCH_DISPATCH;
                }
            } else if (owner.equals("Lcom/qinggan/app/arielapp/helper/AppManager;")) {
                if (name.equals("openCastLockActivity") && params.equals(List.of("Z"))) {
                    hook = "keepPhoneUsable";
                    hookParameters = List.of();
                    mode = HookMode.GUARD_RETURN_VOID;
                    argStartOffset = 0;
                    argWords = 0;
                }
            } else if (owner.equals("Lcom/qinggan/app/arielapp/capability/cast/lifecycle/ArielVirtualClickLifecycler$HomeWatcherReceiver;")) {
                if (name.equals("onReceive") && params.equals(List.of("Landroid/content/Context;", "Landroid/content/Intent;"))) {
                    hook = "ignorePhoneHome";
                    hookParameters = List.of("Landroid/content/Intent;");
                    mode = HookMode.GUARD_RETURN_VOID;
                    argStartOffset = 1;
                    argWords = 1;
                }
            }

            Method result = method;
            if (hook != null) {
                boolean returnsBoolean = mode == HookMode.GUARD_RETURN_TRUE || mode == HookMode.REPLACE_TOUCH_DISPATCH;
                String expectedOriginalRet = returnsBoolean ? "Z" : "V";
                if (method.getImplementation() == null || !method.getReturnType().equals(expectedOriginalRet)) {
                    fail("Unexpected AA-cast hook signature: " + owner + "->" + name + ":" + method.getReturnType());
                }
                String hookReturnType = mode == HookMode.VOID_PREHOOK ? "V" : "Z";
                ImmutableMethodReference target = new ImmutableMethodReference(
                        CAST_HOOKS, hook, hookParameters, hookReturnType);
                MutableMethodImplementation impl;
                if (mode == HookMode.REPLACE_TOUCH_DISPATCH) {
                    impl = new MutableMethodImplementation(2);
                    impl.addInstruction(new BuilderInstruction35c(Opcode.INVOKE_STATIC, 1, 1, 0, 0, 0, 0, target));
                    impl.addInstruction(new BuilderInstruction11x(Opcode.MOVE_RESULT, 0));
                    impl.addInstruction(new BuilderInstruction11x(Opcode.RETURN, 0));
                } else {
                    impl = new MutableMethodImplementation(method.getImplementation());
                    int parameterWords = 0;
                    for (CharSequence type : params) {
                        parameterWords += type.toString().equals("J") || type.toString().equals("D") ? 2 : 1;
                    }
                    int firstParameter = impl.getRegisterCount() - parameterWords;
                    boolean isStatic = AccessFlags.STATIC.isSet(method.getAccessFlags());
                    int locals = firstParameter - (isStatic ? 0 : 1);
                    if (mode != HookMode.VOID_PREHOOK && locals < 1) {
                        fail("No safe scratch register in " + owner + "->" + name);
                    }
                    int input = firstParameter + argStartOffset;
                    BuilderInstruction callIns = argWords == 0
                            ? new BuilderInstruction35c(Opcode.INVOKE_STATIC, 0, 0, 0, 0, 0, 0, target)
                            : new BuilderInstruction3rc(Opcode.INVOKE_STATIC_RANGE, input, argWords, target);
                    if (mode == HookMode.VOID_PREHOOK) {
                        impl.addInstruction(0, callIns);
                    } else {
                        org.jf.dexlib2.builder.Label original = impl.newLabelForIndex(0);
                        impl.addInstruction(0, callIns);
                        impl.addInstruction(1, new BuilderInstruction11x(Opcode.MOVE_RESULT, 0));
                        impl.addInstruction(2, new BuilderInstruction21t(Opcode.IF_EQZ, 0, original));
                        if (mode == HookMode.GUARD_RETURN_TRUE) {
                            impl.addInstruction(3, new BuilderInstruction11n(Opcode.CONST_4, 0, 1));
                            impl.addInstruction(4, new BuilderInstruction11x(Opcode.RETURN, 0));
                        } else {
                            impl.addInstruction(3, new BuilderInstruction10x(Opcode.RETURN_VOID));
                        }
                    }
                }
                result = new ImmutableMethod(method.getDefiningClass(), method.getName(),
                        method.getParameters(), method.getReturnType(), method.getAccessFlags(),
                        method.getAnnotations(), method.getHiddenApiRestrictions(), ImmutableMethodImplementation.of(impl));
                changed[0]++;
                System.out.println("AA cast hook: " + owner + "->" + name + " => " + hook);
            }
            if (isDirect(result)) direct.add(result); else virtual.add(result);
        }
        return new ImmutableClassDef(cls.getType(), cls.getAccessFlags(), cls.getSuperclass(),
                cls.getInterfaces(), cls.getSourceFile(), cls.getAnnotations(),
                cls.getStaticFields(), cls.getInstanceFields(), direct, virtual);
    }

    private static ClassDef patchProviderAuthority(ClassDef cls) {
        final int[] changed = {0};
        ClassDef result = relocateStrings(cls, OLD_PROVIDER, NEW_PROVIDER, changed);
        if (changed[0] != 1) fail("Expected one FileProvider authority use, got " + changed[0]);
        System.out.println("FileProvider authority: " + OLD_PROVIDER + " -> " + NEW_PROVIDER);
        return result;
    }

    private static ClassDef relocateStrings(ClassDef cls, String from, String to, int[] changed) {
        DexRewriter rewriter = new DexRewriter(new RewriterModule() {
            @Override public Rewriter<Instruction> getInstructionRewriter(Rewriters rewriters) {
                return new InstructionRewriter(rewriters) {
                    @Override public Instruction rewrite(Instruction ins) {
                        if ((ins.getOpcode() == Opcode.CONST_STRING || ins.getOpcode() == Opcode.CONST_STRING_JUMBO)
                                && ins instanceof ReferenceInstruction) {
                            Reference ref = ((ReferenceInstruction) ins).getReference();
                            if (ref instanceof StringReference && from.equals(((StringReference) ref).getString())) {
                                changed[0]++;
                                int register = ((OneRegisterInstruction) ins).getRegisterA();
                                ImmutableStringReference value = new ImmutableStringReference(to);
                                return ins.getOpcode() == Opcode.CONST_STRING
                                        ? new ImmutableInstruction21c(Opcode.CONST_STRING, register, value)
                                        : new ImmutableInstruction31c(Opcode.CONST_STRING_JUMBO, register, value);
                            }
                        }
                        return super.rewrite(ins);
                    }
                };
            }
            @Override public Rewriter<EncodedValue> getEncodedValueRewriter(Rewriters rewriters) {
                return new EncodedValueRewriter(rewriters) {
                    @Override public EncodedValue rewrite(EncodedValue value) {
                        if (value instanceof StringEncodedValue && from.equals(((StringEncodedValue) value).getValue())) {
                            changed[0]++;
                            return new ImmutableStringEncodedValue(to);
                        }
                        return super.rewrite(value);
                    }
                };
            }
        });
        return ImmutableClassDef.of(rewriter.getClassDefRewriter().rewrite(cls));
    }

    private static ClassDef disableHttpBodyLogging(ClassDef cls) {
        final int[] changed = {0};
        DexRewriter rewriter = new DexRewriter(new RewriterModule() {
            @Override public Rewriter<FieldReference> getFieldReferenceRewriter(Rewriters rewriters) {
                return new FieldReferenceRewriter(rewriters) {
                    @Override public FieldReference rewrite(FieldReference field) {
                        if ((TSP + "interceptor/QGHttpLoggingInterceptor$Level;").equals(field.getDefiningClass())
                                && "BODY".equals(field.getName())) {
                            changed[0]++;
                            return new ImmutableFieldReference(field.getDefiningClass(), "NONE", field.getType());
                        }
                        return super.rewrite(field);
                    }
                };
            }
        });
        ClassDef result = ImmutableClassDef.of(rewriter.getClassDefRewriter().rewrite(cls));
        if (changed[0] != 1) fail("Expected one HTTP BODY logging configuration, got " + changed[0]);
        return result;
    }

    private static ClassDef removeSensitiveAndroidLogs(ClassDef cls) {
        List<Method> direct = new ArrayList<>();
        List<Method> virtual = new ArrayList<>();
        for (Method method : cls.getMethods()) {
            Method result = method;
            if (method.getImplementation() != null) {
                MutableMethodImplementation impl = new MutableMethodImplementation(method.getImplementation());
                boolean changed = false;
                List<org.jf.dexlib2.builder.BuilderInstruction> instructions = impl.getInstructions();
                for (int i = 0; i < instructions.size(); i++) {
                    Instruction ins = instructions.get(i);
                    if (!(ins instanceof ReferenceInstruction)) continue;
                    Reference ref = ((ReferenceInstruction) ins).getReference();
                    if (!(ref instanceof MethodReference)) continue;
                    MethodReference called = (MethodReference) ref;
                    if (!"Landroid/util/Log;".equals(called.getDefiningClass())
                            || !(ins.getOpcode() == Opcode.INVOKE_STATIC || ins.getOpcode() == Opcode.INVOKE_STATIC_RANGE)
                            || !(called.getName().equals("d") || called.getName().equals("e")
                            || called.getName().equals("i") || called.getName().equals("w")
                            || called.getName().equals("v") || called.getName().equals("wtf")
                            || called.getName().equals("println"))) continue;
                    if (i + 1 < instructions.size() && instructions.get(i + 1).getOpcode() == Opcode.MOVE_RESULT)
                        fail("Cannot remove a consumed logging result in " + method.getDefiningClass());
                    // Keep instruction width/branch offsets and all real key,
                    // crypto, permission and network operations unchanged.
                    impl.replaceInstruction(i, new BuilderInstruction10x(Opcode.NOP));
                    impl.addInstruction(i + 1, new BuilderInstruction10x(Opcode.NOP));
                    impl.addInstruction(i + 2, new BuilderInstruction10x(Opcode.NOP));
                    i += 2;
                    changed = true;
                }
                if (changed) result = new ImmutableMethod(method.getDefiningClass(), method.getName(),
                        method.getParameters(), method.getReturnType(), method.getAccessFlags(),
                        method.getAnnotations(), method.getHiddenApiRestrictions(), ImmutableMethodImplementation.of(impl));
            }
            if (isDirect(result)) direct.add(result); else virtual.add(result);
        }
        return new ImmutableClassDef(cls.getType(), cls.getAccessFlags(), cls.getSuperclass(),
                cls.getInterfaces(), cls.getSourceFile(), cls.getAnnotations(),
                cls.getStaticFields(), cls.getInstanceFields(), direct, virtual);
    }

    private static ClassDef patchAggregator(ClassDef cls) {
        boolean patched = false;
        List<Method> direct = new ArrayList<>();
        List<Method> virtual = new ArrayList<>();
        for (Method method : cls.getMethods()) {
            Method result = method;
            if ("<init>".equals(method.getName()) && method.getImplementation() != null) {
                MutableMethodImplementation impl =
                        new MutableMethodImplementation(method.getImplementation());
                boolean changed = false;
                List<org.jf.dexlib2.builder.BuilderInstruction> instructions = impl.getInstructions();
                for (int i = 0; i < instructions.size(); i++) {
                    org.jf.dexlib2.builder.BuilderInstruction ins = instructions.get(i);
                    if (ins.getOpcode() == Opcode.NEW_INSTANCE
                            && ins instanceof org.jf.dexlib2.builder.instruction.BuilderInstruction21c) {
                        BuilderInstruction21c i21 = (BuilderInstruction21c) ins;
                        Reference ref = i21.getReference();
                        if (ref instanceof TypeReference && OLD_MAPPER.equals(((TypeReference) ref).getType())) {
                            impl.replaceInstruction(i, new BuilderInstruction21c(
                                    Opcode.NEW_INSTANCE, i21.getRegisterA(),
                                    new ImmutableTypeReference(SDK_MAPPER)));
                            changed = true;
                        }
                    } else if (ins.getOpcode() == Opcode.INVOKE_DIRECT
                            && ins instanceof BuilderInstruction35c) {
                        BuilderInstruction35c i35 = (BuilderInstruction35c) ins;
                        Reference ref = i35.getReference();
                        if (ref instanceof MethodReference
                                && OLD_MAPPER.equals(((MethodReference) ref).getDefiningClass())
                                && "<init>".equals(((MethodReference) ref).getName())) {
                            MethodReference mr = (MethodReference) ref;
                            impl.replaceInstruction(i, new BuilderInstruction35c(
                                    ins.getOpcode(), i35.getRegisterCount(),
                                    i35.getRegisterC(), i35.getRegisterD(),
                                    i35.getRegisterE(), i35.getRegisterF(), i35.getRegisterG(),
                                    new ImmutableMethodReference(SDK_MAPPER, mr.getName(),
                                            mr.getParameterTypes(), mr.getReturnType())));
                            changed = true;
                        }
                    }
                }
                if (changed) {
                    patched = true;
                    result = new ImmutableMethod(method.getDefiningClass(), method.getName(),
                            method.getParameters(), method.getReturnType(), method.getAccessFlags(),
                            method.getAnnotations(), method.getHiddenApiRestrictions(),
                            ImmutableMethodImplementation.of(impl));
                }
            }
            if (isDirect(result)) {
                direct.add(result);
            } else {
                virtual.add(result);
            }
        }
        if (!patched) {
            fail("Could not find the host mapper constructor in " + AGGREGATOR);
        }
        return new ImmutableClassDef(cls.getType(), cls.getAccessFlags(), cls.getSuperclass(),
                cls.getInterfaces(), cls.getSourceFile(), cls.getAnnotations(),
                cls.getStaticFields(), cls.getInstanceFields(), direct, virtual);
    }

    private static boolean isDirect(Method method) {
        int flags = method.getAccessFlags();
        return (flags & AccessFlags.STATIC.getValue()) != 0
                || (flags & AccessFlags.PRIVATE.getValue()) != 0
                || (flags & AccessFlags.CONSTRUCTOR.getValue()) != 0;
    }

    private static void writeDex(File output, Set<ClassDef> classes, Opcodes opcodes)
            throws IOException {
        DexFile dex = new DexFile() {
            @Override
            public Set<? extends ClassDef> getClasses() {
                return classes;
            }

            @Override
            public Opcodes getOpcodes() {
                return opcodes;
            }
        };
        DexPool pool = new DexPool(opcodes);
        for (ClassDef cls : classes) {
            pool.internClass(cls);
        }
        if (pool.hasOverflowed()) {
            fail(output.getName() + " exceeds a dex pool limit");
        }
        FileDataStore store = new FileDataStore(output);
        try {
            pool.writeTo(store);
        } finally {
            store.close();
        }
        if (!output.isFile() || output.length() == 0) {
            fail("dexlib2 did not write " + output);
        }
    }

    private static int readDexVersion(File file) throws IOException {
        try (DataInputStream input = new DataInputStream(new FileInputStream(file))) {
            byte[] header = new byte[8];
            input.readFully(header);
            if (header[0] != 'd' || header[1] != 'e' || header[2] != 'x' || header[3] != '\n') {
                fail("invalid dex magic: " + file);
            }
            try {
                return Integer.parseInt(new String(header, 4, 3, StandardCharsets.US_ASCII));
            } catch (NumberFormatException error) {
                fail("invalid dex version in " + file);
            }
        }
        return 0;
    }

    private static void verifyDexVersion(File file, int expected) throws IOException {
        int actual = readDexVersion(file);
        if (actual != expected) {
            fail(file.getName() + " was written as dex 0" + actual + ", expected 0" + expected);
        }
    }

    private static void verifyNoHostReferences(Set<ClassDef> classes, List<String> failures) {
        for (ClassDef cls : classes) {
            Set<String> refs = new TreeSet<>();
            collectClassRefs(cls, refs);
            for (String ref : refs) {
                if (ref.startsWith(HOST_PREFIX)) {
                    failures.add(cls.getType() + " still references " + ref);
                }
            }
        }
    }

    private static void collectClassRefs(ClassDef cls, Set<String> refs) throws RuntimeException {
        addType(refs, cls.getSuperclass());
        for (String itf : cls.getInterfaces()) {
            addType(refs, itf);
        }
        addAnnotations(refs, cls.getAnnotations());
        for (Field field : cls.getFields()) {
            addType(refs, field.getType());
            addEncoded(refs, field.getInitialValue());
            addAnnotations(refs, field.getAnnotations());
        }
        for (Method method : cls.getMethods()) {
            addType(refs, method.getReturnType());
            for (MethodParameter parameter : method.getParameters()) {
                addType(refs, parameter.getType());
                addAnnotations(refs, parameter.getAnnotations());
            }
            addAnnotations(refs, method.getAnnotations());
            if (method.getImplementation() == null) {
                continue;
            }
            for (Instruction ins : method.getImplementation().getInstructions()) {
                if (ins instanceof ReferenceInstruction) {
                    addReference(refs, ((ReferenceInstruction) ins).getReference());
                }
            }
            for (TryBlock<? extends ExceptionHandler> block : method.getImplementation().getTryBlocks()) {
                for (ExceptionHandler handler : block.getExceptionHandlers()) {
                    addType(refs, handler.getExceptionType());
                }
            }
        }
    }

    private static void addReference(Set<String> refs, Reference ref) {
        if (ref instanceof TypeReference) {
            addType(refs, ((TypeReference) ref).getType());
        } else if (ref instanceof FieldReference) {
            FieldReference field = (FieldReference) ref;
            addType(refs, field.getDefiningClass());
            addType(refs, field.getType());
        } else if (ref instanceof MethodReference) {
            MethodReference method = (MethodReference) ref;
            addType(refs, method.getDefiningClass());
            addType(refs, method.getReturnType());
            for (CharSequence parameter : method.getParameterTypes()) {
                addType(refs, parameter.toString());
            }
        } else if (ref instanceof MethodHandleReference) {
            MethodHandleReference handle = (MethodHandleReference) ref;
            addReference(refs, handle.getMemberReference());
        } else if (ref instanceof CallSiteReference) {
            for (EncodedValue value : ((CallSiteReference) ref).getExtraArguments()) {
                addEncoded(refs, value);
            }
        }
    }

    private static void addAnnotations(Set<String> refs, Iterable<? extends Annotation> annotations) {
        if (annotations == null) {
            return;
        }
        for (Annotation annotation : annotations) {
            addType(refs, annotation.getType());
            for (AnnotationElement element : annotation.getElements()) {
                addEncoded(refs, element.getValue());
            }
        }
    }

    private static void addEncoded(Set<String> refs, EncodedValue value) {
        if (value == null) {
            return;
        }
        if (value instanceof TypeEncodedValue) {
            addType(refs, ((TypeEncodedValue) value).getValue());
        } else if (value instanceof ArrayEncodedValue) {
            for (EncodedValue child : ((ArrayEncodedValue) value).getValue()) {
                addEncoded(refs, child);
            }
        } else if (value instanceof AnnotationEncodedValue) {
            AnnotationEncodedValue annotation = (AnnotationEncodedValue) value;
            addType(refs, annotation.getType());
            for (AnnotationElement element : annotation.getElements()) {
                addEncoded(refs, element.getValue());
            }
        } else if (value instanceof EnumEncodedValue) {
            addReference(refs, ((EnumEncodedValue) value).getValue());
        } else if (value instanceof FieldEncodedValue) {
            addReference(refs, ((FieldEncodedValue) value).getValue());
        } else if (value instanceof MethodEncodedValue) {
            addReference(refs, ((MethodEncodedValue) value).getValue());
        } else if (value instanceof MethodHandleEncodedValue) {
            addReference(refs, ((MethodHandleEncodedValue) value).getValue());
        } else if (value instanceof MethodTypeEncodedValue) {
            org.jf.dexlib2.iface.reference.MethodProtoReference method =
                    ((MethodTypeEncodedValue) value).getValue();
            addType(refs, method.getReturnType());
            for (CharSequence parameter : method.getParameterTypes()) {
                addType(refs, parameter.toString());
            }
        }
    }

    private static void addType(Set<String> refs, String type) {
        if (type != null && type.startsWith("L") && type.endsWith(";")) {
            refs.add(type);
        }
    }

    private static String sha256(File file) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(Files.readAllBytes(file.toPath()));
            StringBuilder out = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                out.append(String.format(Locale.ROOT, "%02x", b & 0xff));
            }
            return out.toString();
        } catch (Exception e) {
            return "sha256-error:" + e.getClass().getSimpleName();
        }
    }

    private static void fail(String message) {
        System.err.println(message);
        System.exit(1);
    }
}
