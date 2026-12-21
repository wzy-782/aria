package com.aria.companion.game;

import com.aria.companion.planning.verification.ExternalDocumentSanitizer;
import com.aria.companion.protocol.ModpackInspectionPort;
import com.aria.companion.providers.SecretRedactor;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.Handle;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/**
 * Strictly read-only, non-executing ASM bytecode summarizer for owning-mod {@code .class} files.
 * Never invokes {@code Class.forName}, loads classes, or executes any bytecode.
 */
final class ModBytecodeSummarizer {
    private static final int MAX_FIELDS = 30;
    private static final int MAX_METHODS = 24;
    private static final int MAX_PRIORITY_METHODS = 48;
    private static final int MAX_STRING_CONST_CHARS = 80;
    private static final int MAX_STRING_SCAN_CHARS = 512;
    private static final int MAX_SUMMARY_BUILD_CHARS = ModpackInspectionPort.MAX_BEHAVIOR_CHARS + 1_024;
    private static final int MAX_CONSTS_SUMMARY = 20;
    private static final int MAX_CONSTS_DETAILED = 48;
    private static final int MAX_REFS_SUMMARY = 24;
    private static final int MAX_REFS_DETAILED = 48;
    private static final int MAX_EVENTS_DETAILED = 60;

    private static final List<String> PRIORITY_METHODS = List.of(
            "use",
            "useOn",
            "interactLivingEntity",
            "mobInteract",
            "mineBlock",
            "getDestroySpeed",
            "isCorrectToolForDrops",
            "isValidRepairItem",
            "inventoryTick",
            "hurtEnemy",
            "finishUsingItem",
            "appendHoverText",
            "isFood",
            "registerGoals",
            "tick",
            "aiStep",
            "createAttributes",
            "<init>");

    private static final Set<String> NOTABLE_FIELD_OWNERS = Set.of(
            "Items",
            "Blocks",
            "MobEffects",
            "BlockTags",
            "ItemTags",
            "Tiers",
            "DataComponents",
            "Attributes",
            "EntityType",
            "SoundEvents");

    private ModBytecodeSummarizer() {}

    record Summary(
            String className,
            String text,
            boolean forbiddenClass,
            boolean injectionStripped,
            boolean noMatchingMethod,
            boolean truncated) {}

    static Summary summarize(
            byte[] classBytes,
            String methodFilterOrBlank,
            List<String> otherCandidates,
            Predicate<String> isForbiddenClass) {
        ClassReader reader = new ClassReader(classBytes);
        String declaredName = reader.getClassName().replace('/', '.');
        if (isForbiddenClass.test(declaredName)) {
            return new Summary(declaredName, "", true, false, false, false);
        }

        String filter = methodFilterOrBlank == null ? "" : methodFilterOrBlank.trim();
        String filterLower = filter.toLowerCase(Locale.ROOT);
        boolean detailed = !filterLower.isEmpty();
        String modPkgPrefix = packagePrefix(reader.getClassName());

        CollectingClassVisitor visitor = new CollectingClassVisitor(filterLower, detailed, modPkgPrefix);
        reader.accept(visitor, ClassReader.SKIP_FRAMES | ClassReader.SKIP_DEBUG);

        boolean truncated = visitor.methodsTruncated;
        StringBuilder sb = new StringBuilder(1024);
        if (otherCandidates != null && !otherCandidates.isEmpty()) {
            sb.append("other_candidates: ").append(String.join(", ", otherCandidates)).append('\n');
        }
        sb.append(visitor.headerLine()).append('\n');

        if (!visitor.fields.isEmpty() && sb.length() <= MAX_SUMMARY_BUILD_CHARS) {
            sb.append("fields (").append(visitor.totalFields).append("):\n");
            for (String field : visitor.fields) {
                if (sb.length() > MAX_SUMMARY_BUILD_CHARS) {
                    truncated = true;
                    break;
                }
                sb.append("  ").append(field).append('\n');
            }
            if (visitor.totalFields > visitor.fields.size() && sb.length() <= MAX_SUMMARY_BUILD_CHARS) {
                sb.append("  ... (+").append(visitor.totalFields - visitor.fields.size()).append(" more)\n");
            }
        }

        boolean noMatchingMethod = false;
        if (detailed) {
            if (visitor.methods.isEmpty()) {
                noMatchingMethod = true;
                if (sb.length() <= MAX_SUMMARY_BUILD_CHARS) {
                    sb.append("methods: no declared method matched filter '")
                            .append(filter)
                            .append("'\n");
                    if (!visitor.allMethodNames.isEmpty()) {
                        List<String> sample = visitor.allMethodNames.stream().limit(32).toList();
                        sb.append("available_methods: ").append(String.join(", ", sample));
                        if (visitor.allMethodNames.size() > sample.size()) {
                            sb.append(" (+").append(visitor.allMethodNames.size() - sample.size()).append(" more)");
                        }
                        sb.append('\n');
                    }
                }
            } else {
                if (sb.length() <= MAX_SUMMARY_BUILD_CHARS) {
                    if (visitor.totalMatchedMethods > visitor.methods.size()) {
                        sb.append("methods (showing ").append(visitor.methods.size())
                                .append(" of ").append(visitor.totalMatchedMethods).append(" matched):\n");
                    } else {
                        sb.append("methods (matched ").append(visitor.methods.size()).append("):\n");
                    }
                }
                for (MethodSummary ms : visitor.methods) {
                    if (sb.length() > MAX_SUMMARY_BUILD_CHARS) {
                        truncated = true;
                        break;
                    }
                    appendMethod(sb, ms, true);
                }
            }
        } else {
            List<MethodSummary> ordered = new ArrayList<>(visitor.methods);
            ordered.sort(Comparator.comparingInt(MethodSummary::priority).thenComparingInt(ms -> ms.order));
            int total = visitor.totalMatchedMethods;
            int shown = Math.min(MAX_METHODS, ordered.size());
            if (total > shown) {
                truncated = true;
            }
            if (sb.length() <= MAX_SUMMARY_BUILD_CHARS) {
                sb.append("methods (showing ").append(shown).append(" of ").append(total).append("):\n");
            }
            for (int i = 0; i < shown; i++) {
                if (sb.length() > MAX_SUMMARY_BUILD_CHARS) {
                    truncated = true;
                    break;
                }
                appendMethod(sb, ordered.get(i), false);
            }
            if (total > shown && sb.length() <= MAX_SUMMARY_BUILD_CHARS) {
                List<String> omitted = new ArrayList<>();
                for (int i = shown; i < ordered.size() && omitted.size() < 12; i++) {
                    omitted.add(ordered.get(i).name);
                }
                for (int i = 0; i < visitor.skippedMethodNames.size() && omitted.size() < 12; i++) {
                    omitted.add(visitor.skippedMethodNames.get(i));
                }
                sb.append("  ... (+")
                        .append(total - shown)
                        .append(" more: ")
                        .append(String.join(", ", omitted))
                        .append(")\n");
            }
        }

        if (sb.length() > MAX_SUMMARY_BUILD_CHARS) {
            truncated = true;
        }
        String out = sb.toString().trim();
        if (out.length() > MAX_SUMMARY_BUILD_CHARS) {
            out = NeoForgeModInspectionService.truncateSurrogateSafe(out, MAX_SUMMARY_BUILD_CHARS);
            truncated = true;
        }
        return new Summary(declaredName, out, false, visitor.injectionStripped, noMatchingMethod, truncated);
    }

    private static void appendMethod(StringBuilder sb, MethodSummary ms, boolean detailed) {
        if (sb.length() > MAX_SUMMARY_BUILD_CHARS) {
            return;
        }
        sb.append("- ").append(ms.signature).append('\n');
        if (!ms.constants.isEmpty() && sb.length() <= MAX_SUMMARY_BUILD_CHARS) {
            sb.append("  constants: ").append(String.join(", ", ms.constants)).append('\n');
        }
        if (sb.length() <= MAX_SUMMARY_BUILD_CHARS) {
            List<String> fields = ms.mergedFields(detailed ? MAX_REFS_DETAILED : MAX_REFS_SUMMARY);
            if (!fields.isEmpty()) {
                sb.append("  fields: ").append(String.join(", ", fields)).append('\n');
            }
        }
        if (!ms.calls.isEmpty() && sb.length() <= MAX_SUMMARY_BUILD_CHARS) {
            sb.append("  calls: ").append(String.join(", ", ms.calls)).append('\n');
        }
        if (detailed && !ms.events.isEmpty() && sb.length() <= MAX_SUMMARY_BUILD_CHARS) {
            sb.append("  events: ").append(String.join(" -> ", ms.events)).append('\n');
        }
    }

    private static final class CollectingClassVisitor extends ClassVisitor {
        private final String filterLower;
        private final boolean detailed;
        private final String modPkgPrefix;
        private int access;
        private String className = "";
        private String superName = "";
        private String[] interfaces = new String[0];
        private final List<String> fields = new ArrayList<>();
        private int totalFields;
        private final List<MethodSummary> methods = new ArrayList<>();
        private final List<String> skippedMethodNames = new ArrayList<>();
        private final Set<String> allMethodNames = new LinkedHashSet<>();
        private final Map<String, String> formattedStrings = new HashMap<>();
        private int methodOrder;
        private int totalMatchedMethods;
        private int priorityMethods;
        private int nonPriorityMethods;
        private boolean methodsTruncated;
        private boolean injectionStripped;

        CollectingClassVisitor(String filterLower, boolean detailed, String modPkgPrefix) {
            super(Opcodes.ASM9);
            this.filterLower = filterLower;
            this.detailed = detailed;
            this.modPkgPrefix = modPkgPrefix;
        }

        @Override
        public void visit(
                int version, int access, String name, String signature, String superName, String[] interfaces) {
            this.access = access;
            this.className = name == null ? "" : name.replace('/', '.');
            this.superName = superName == null ? "" : superName.replace('/', '.');
            this.interfaces = interfaces == null ? new String[0] : interfaces;
        }

        String headerLine() {
            StringBuilder sb = new StringBuilder();
            if ((access & Opcodes.ACC_INTERFACE) != 0) {
                sb.append("interface ");
            } else if ((access & Opcodes.ACC_ENUM) != 0) {
                sb.append("enum ");
            } else if ((access & Opcodes.ACC_RECORD) != 0) {
                sb.append("record ");
            } else {
                if ((access & Opcodes.ACC_ABSTRACT) != 0) {
                    sb.append("abstract ");
                } else if ((access & Opcodes.ACC_FINAL) != 0) {
                    sb.append("final ");
                }
                sb.append("class ");
            }
            sb.append(className);
            if (!superName.isEmpty() && !"java.lang.Object".equals(superName)) {
                sb.append(" extends ").append(superName);
            }
            if (interfaces.length > 0) {
                List<String> ifaces = new ArrayList<>(interfaces.length);
                for (String iface : interfaces) {
                    ifaces.add(iface.replace('/', '.'));
                }
                sb.append(" implements ").append(String.join(", ", ifaces));
            }
            return sb.toString();
        }

        @Override
        public FieldVisitor visitField(int access, String name, String descriptor, String signature, Object value) {
            if ((access & Opcodes.ACC_SYNTHETIC) != 0) {
                return null;
            }
            totalFields++;
            if (fields.size() < MAX_FIELDS) {
                StringBuilder fb = new StringBuilder();
                if ((access & Opcodes.ACC_STATIC) != 0) {
                    fb.append("static ");
                }
                if ((access & Opcodes.ACC_FINAL) != 0) {
                    fb.append("final ");
                }
                fb.append(shortType(Type.getType(descriptor))).append(' ').append(name);
                if (value != null) {
                    String formatted = formatConstant(value, true);
                    if (formatted != null) {
                        fb.append(" = ").append(formatted);
                    }
                }
                fields.add(fb.toString());
            }
            return null;
        }

        @Override
        public MethodVisitor visitMethod(
                int access, String name, String descriptor, String signature, String[] exceptions) {
            if ((access & (Opcodes.ACC_SYNTHETIC | Opcodes.ACC_BRIDGE)) != 0) {
                return null;
            }
            allMethodNames.add(name);
            if (detailed) {
                if (!name.toLowerCase(Locale.ROOT).contains(filterLower)) {
                    return null;
                }
                totalMatchedMethods++;
                if (methods.size() >= MAX_METHODS) {
                    methodsTruncated = true;
                    return null;
                }
            } else {
                totalMatchedMethods++;
                if (PRIORITY_METHODS.contains(name)) {
                    if (priorityMethods >= MAX_PRIORITY_METHODS) {
                        recordSkippedMethod(name);
                        return null;
                    }
                    priorityMethods++;
                } else {
                    if (nonPriorityMethods >= MAX_METHODS) {
                        recordSkippedMethod(name);
                        return null;
                    }
                    nonPriorityMethods++;
                }
            }
            MethodSummary ms = new MethodSummary(name, formatSignature(access, name, descriptor), methodOrder++);
            methods.add(ms);
            int maxConsts = detailed ? MAX_CONSTS_DETAILED : MAX_CONSTS_SUMMARY;
            int maxRefs = detailed ? MAX_REFS_DETAILED : MAX_REFS_SUMMARY;
            return new MethodVisitor(Opcodes.ASM9) {
                @Override
                public void visitInsn(int opcode) {
                    String c = switch (opcode) {
                        case Opcodes.ICONST_M1 -> "-1";
                        case Opcodes.ICONST_2 -> "2";
                        case Opcodes.ICONST_3 -> "3";
                        case Opcodes.ICONST_4 -> "4";
                        case Opcodes.ICONST_5 -> "5";
                        case Opcodes.FCONST_2 -> "2.0F";
                        default -> null;
                    };
                    if (c != null) {
                        recordConst(ms, c, maxConsts);
                    }
                }

                @Override
                public void visitIntInsn(int opcode, int operand) {
                    if (opcode == Opcodes.BIPUSH || opcode == Opcodes.SIPUSH) {
                        if (detailed || (operand != 0 && operand != 1)) {
                            recordConst(ms, Integer.toString(operand), maxConsts);
                        }
                    }
                }

                @Override
                public void visitLdcInsn(Object value) {
                    if (ms.constants.size() >= maxConsts && (!detailed || ms.events.size() >= MAX_EVENTS_DETAILED)) {
                        return;
                    }
                    String c = formatConstant(value, detailed);
                    if (c != null) {
                        recordConst(ms, c, maxConsts);
                    }
                }

                @Override
                public void visitTypeInsn(int opcode, String type) {
                    if (detailed && (opcode == Opcodes.NEW || opcode == Opcodes.INSTANCEOF)) {
                        String op = opcode == Opcodes.NEW ? "new " : "instanceof ";
                        ms.addEvent(op + shortInternalName(type));
                    }
                }

                @Override
                public void visitFieldInsn(int opcode, String owner, String fieldName, String desc) {
                    String shortOwner = shortInternalName(owner);
                    String ref = shortOwner + "." + fieldName;
                    boolean notable = NOTABLE_FIELD_OWNERS.contains(shortOwner)
                            || (!modPkgPrefix.isEmpty() && owner.startsWith(modPkgPrefix));
                    Set<String> target = notable ? ms.notableFields : ms.otherFields;
                    if (target.size() < maxRefs) {
                        target.add(ref);
                    }
                    if (detailed) {
                        boolean isPut = opcode == Opcodes.PUTFIELD || opcode == Opcodes.PUTSTATIC;
                        ms.addEvent((isPut ? "put " : "get ") + ref);
                    }
                }

                @Override
                public void visitMethodInsn(
                        int opcode, String owner, String methodName, String desc, boolean isInterface) {
                    if ("java/lang/Object".equals(owner) && "<init>".equals(methodName)) {
                        return;
                    }
                    String call = shortInternalName(owner) + "." + methodName;
                    if (ms.calls.size() < maxRefs) {
                        ms.calls.add(call);
                    }
                    if (detailed) {
                        ms.addEvent("call " + call);
                    }
                }

                @Override
                public void visitInvokeDynamicInsn(
                        String indyName, String desc, Handle bsm, Object... bsmArgs) {
                    if (bsmArgs == null) {
                        return;
                    }
                    for (Object arg : bsmArgs) {
                        if (arg instanceof Handle h && !h.getName().startsWith("lambda$")) {
                            String call = shortInternalName(h.getOwner()) + "." + h.getName();
                            if (ms.calls.size() < maxRefs) {
                                ms.calls.add(call);
                            }
                        }
                    }
                }
            };
        }

        private void recordSkippedMethod(String name) {
            methodsTruncated = true;
            if (skippedMethodNames.size() < 12) {
                skippedMethodNames.add(name);
            }
        }

        private void recordConst(MethodSummary ms, String formatted, int maxConsts) {
            if (ms.constants.size() < maxConsts) {
                ms.constants.add(formatted);
            }
            if (detailed) {
                ms.addEvent("const " + formatted);
            }
        }

        private String formatConstant(Object value, boolean includeZeroOne) {
            if (value instanceof Integer i) {
                return (!includeZeroOne && (i == 0 || i == 1)) ? null : i.toString();
            }
            if (value instanceof Long l) {
                return (!includeZeroOne && (l == 0L || l == 1L)) ? null : l + "L";
            }
            if (value instanceof Float f) {
                return (!includeZeroOne && (f == 0.0f || f == 1.0f)) ? null : f + "F";
            }
            if (value instanceof Double d) {
                return (!includeZeroOne && (d == 0.0d || d == 1.0d)) ? null : d + "D";
            }
            if (value instanceof String s) {
                String cached = formattedStrings.get(s);
                if (cached != null) {
                    return cached;
                }
                boolean sliced = s.length() > MAX_STRING_SCAN_CHARS;
                String sample = sliced
                        ? NeoForgeModInspectionService.truncateSurrogateSafe(s, MAX_STRING_SCAN_CHARS)
                        : s;
                String stripped = NeoForgeModInspectionService.stripControlAndBidi(sample, false);
                ExternalDocumentSanitizer.SanitizedText clean =
                        ExternalDocumentSanitizer.sanitizeUntrustedText(stripped);
                if (clean.injectionStripped()) {
                    injectionStripped = true;
                }
                String text = SecretRedactor.redact(clean.text());
                if (text.length() > MAX_STRING_CONST_CHARS) {
                    text = NeoForgeModInspectionService.truncateSurrogateSafe(text, MAX_STRING_CONST_CHARS) + "...";
                } else if (sliced) {
                    text = text + "...";
                }
                String formatted = "\"" + text.replace("\"", "'") + "\"";
                formattedStrings.put(s, formatted);
                return formatted;
            }
            if (value instanceof Type t) {
                if (t.getSort() == Type.METHOD) {
                    return null;
                }
                return shortType(t) + ".class";
            }
            return null;
        }
    }

    private static final class MethodSummary {
        final String name;
        final String signature;
        final int order;
        final Set<String> constants = new LinkedHashSet<>();
        final Set<String> notableFields = new LinkedHashSet<>();
        final Set<String> otherFields = new LinkedHashSet<>();
        final Set<String> calls = new LinkedHashSet<>();
        final List<String> events = new ArrayList<>();

        MethodSummary(String name, String signature, int order) {
            this.name = name;
            this.signature = signature;
            this.order = order;
        }

        int priority() {
            int idx = PRIORITY_METHODS.indexOf(name);
            return idx >= 0 ? idx : PRIORITY_METHODS.size();
        }

        void addEvent(String event) {
            if (events.size() < MAX_EVENTS_DETAILED) {
                events.add(event);
            }
        }

        List<String> mergedFields(int limit) {
            if (notableFields.isEmpty() && otherFields.isEmpty()) {
                return List.of();
            }
            List<String> out = new ArrayList<>(Math.min(limit, notableFields.size() + otherFields.size()));
            for (String f : notableFields) {
                if (out.size() >= limit) {
                    break;
                }
                out.add(f);
            }
            for (String f : otherFields) {
                if (out.size() >= limit) {
                    break;
                }
                out.add(f);
            }
            return out;
        }
    }

    private static String formatSignature(int access, String name, String descriptor) {
        StringBuilder sb = new StringBuilder();
        if ((access & Opcodes.ACC_STATIC) != 0) {
            sb.append("static ");
        }
        Type methodType = Type.getMethodType(descriptor);
        if (!"<init>".equals(name) && !"<clinit>".equals(name)) {
            sb.append(shortType(methodType.getReturnType())).append(' ');
        }
        sb.append(name).append('(');
        Type[] args = methodType.getArgumentTypes();
        for (int i = 0; i < args.length; i++) {
            if (i > 0) {
                sb.append(", ");
            }
            sb.append(shortType(args[i]));
        }
        sb.append(')');
        return sb.toString();
    }

    private static String shortType(Type type) {
        if (type.getSort() == Type.METHOD) {
            return type.getDescriptor();
        }
        if (type.getSort() == Type.ARRAY) {
            return shortType(type.getElementType()) + "[]".repeat(type.getDimensions());
        }
        if (type.getSort() == Type.OBJECT) {
            return shortInternalName(type.getInternalName());
        }
        return type.getClassName();
    }

    private static String shortInternalName(String internalName) {
        if (internalName == null || internalName.isEmpty()) {
            return "";
        }
        int slash = internalName.lastIndexOf('/');
        return slash >= 0 ? internalName.substring(slash + 1) : internalName;
    }

    private static String packagePrefix(String internalName) {
        if (internalName == null) {
            return "";
        }
        int first = internalName.indexOf('/');
        if (first < 0) {
            return "";
        }
        int second = internalName.indexOf('/', first + 1);
        return second > first ? internalName.substring(0, second + 1) : internalName.substring(0, first + 1);
    }
}
