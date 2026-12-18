package com.aria.companion.perf;

import static org.junit.jupiter.api.Assertions.fail;

import com.aria.companion.game.RuntimeRegistryAndRecipeCapture;
import com.aria.companion.inventory.SaveScopedInventoryService;
import com.aria.companion.tools.LocalModpackKnowledgeService;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Collection;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Pure-Java reflective bridge for Wave-2 deterministic work counters and test-only hooks.
 *
 * <p>Allows every test in {@code com.aria.companion.perf} to stay strictly inside the {@code perf}
 * test package without modifying production visibility, AND ensures that reverting any individual
 * Wave-2 optimization produces a clean JUnit {@code AssertionFailedError} rather than a build break.
 */
final class PerfReflectionSupport {

    private PerfReflectionSupport() {}

    static Object invokeZeroArg(Object target, String methodName, String optLabel) {
        Class<?> cls = target instanceof Class<?> c ? c : target.getClass();
        Object instance = target instanceof Class<?> ? null : target;
        try {
            Method m = cls.getDeclaredMethod(methodName);
            m.setAccessible(true);
            return m.invoke(instance);
        } catch (NoSuchMethodException ex) {
            fail(optLabel + " work counter/hook missing: " + cls.getSimpleName() + "." + methodName
                    + "() — optimization appears reverted");
            return null;
        } catch (InvocationTargetException ex) {
            Throwable cause = ex.getCause() == null ? ex : ex.getCause();
            if (cause instanceof AssertionError ae) {
                throw ae;
            }
            throw new RuntimeException("Failed invoking " + cls.getSimpleName() + "." + methodName, cause);
        } catch (ReflectiveOperationException ex) {
            throw new RuntimeException("Failed invoking " + cls.getSimpleName() + "." + methodName, ex);
        }
    }

    static int invokeInt(Object target, String methodName, String optLabel) {
        Object res = invokeZeroArg(target, methodName, optLabel);
        if (!(res instanceof Number num)) {
            fail(optLabel + " counter " + methodName + " did not return a number: " + res);
            return -1;
        }
        return num.intValue();
    }

    static long invokeLong(Object target, String methodName, String optLabel) {
        Object res = invokeZeroArg(target, methodName, optLabel);
        if (!(res instanceof Number num)) {
            fail(optLabel + " counter " + methodName + " did not return a number: " + res);
            return -1L;
        }
        return num.longValue();
    }

    static boolean invokeBoolean(Object target, String methodName, String optLabel) {
        Object res = invokeZeroArg(target, methodName, optLabel);
        if (!(res instanceof Boolean b)) {
            fail(optLabel + " accessor " + methodName + " did not return a boolean: " + res);
            return false;
        }
        return b;
    }

    static Object invokeMethod(
            Object target,
            String methodName,
            Class<?>[] paramTypes,
            Object[] args,
            String optLabel) {
        Class<?> cls = target instanceof Class<?> c ? c : target.getClass();
        Object instance = target instanceof Class<?> ? null : target;
        try {
            Method m = cls.getDeclaredMethod(methodName, paramTypes);
            m.setAccessible(true);
            return m.invoke(instance, args);
        } catch (NoSuchMethodException ex) {
            fail(optLabel + " method missing: " + cls.getSimpleName() + "." + methodName
                    + " — optimization appears reverted");
            return null;
        } catch (InvocationTargetException ex) {
            Throwable cause = ex.getCause() == null ? ex : ex.getCause();
            if (cause instanceof AssertionError ae) {
                throw ae;
            }
            throw new RuntimeException("Failed invoking " + cls.getSimpleName() + "." + methodName, cause);
        } catch (ReflectiveOperationException ex) {
            throw new RuntimeException("Failed invoking " + cls.getSimpleName() + "." + methodName, ex);
        }
    }

    static void clearCaptureCachesIfPresent() {
        try {
            Field f = RuntimeRegistryAndRecipeCapture.class.getDeclaredField("RECIPE_RECORD_CACHE");
            f.setAccessible(true);
            Object map = f.get(null);
            if (map instanceof Map<?, ?> m) {
                synchronized (m) {
                    m.clear();
                }
            }
        } catch (ReflectiveOperationException ignored) {
            // Optional field across revisions.
        }
        for (String method : new String[] {
            "clearItemMetadataCacheForTesting",
            "clearImmutablePackCacheForTesting"
        }) {
            try {
                Method m = RuntimeRegistryAndRecipeCapture.class.getDeclaredMethod(method);
                m.setAccessible(true);
                m.invoke(null);
            } catch (ReflectiveOperationException ignored) {
                // Absent before P0a/P0b.
            }
        }
        try {
            Class<?> codecCls = Class.forName("com.aria.companion.game.recipe.BoundedRecipeCodecExtractor");
            Method clearMemo = codecCls.getDeclaredMethod("clearMemoCacheForTesting");
            clearMemo.setAccessible(true);
            clearMemo.invoke(null);
        } catch (ReflectiveOperationException ignored) {
            // Optional helper.
        }
    }

    static Object inventoryScopeStore(SaveScopedInventoryService service) {
        try {
            Field f = SaveScopedInventoryService.class.getDeclaredField("store");
            f.setAccessible(true);
            return f.get(service);
        } catch (ReflectiveOperationException ex) {
            throw new RuntimeException("Failed accessing SaveScopedInventoryService.store", ex);
        }
    }

    /**
     * Inspects {@code LocalModpackKnowledgeService.snapshotRef.get().inputItemToRecipeIds} directly
     * across BOTH pre-P1 ({@code Map<String, Set<String>>}) and post-P1 ({@code Map<String, Object>}
     * storing compact {@code String} or {@code String[]}) layouts, returning the true total edge count.
     */
    static int inspectLiveInputItemToRecipeEdgeCount(LocalModpackKnowledgeService service) {
        try {
            Field refField = LocalModpackKnowledgeService.class.getDeclaredField("snapshotRef");
            refField.setAccessible(true);
            AtomicReference<?> ref = (AtomicReference<?>) refField.get(service);
            Object snap = ref.get();
            Field mapField = snap.getClass().getDeclaredField("inputItemToRecipeIds");
            mapField.setAccessible(true);
            Map<?, ?> map = (Map<?, ?>) mapField.get(snap);
            int total = 0;
            for (Object val : map.values()) {
                if (val instanceof Collection<?> col) {
                    total += col.size();
                } else if (val instanceof String[]) {
                    total += ((String[]) val).length;
                } else if (val instanceof String) {
                    total += 1;
                }
            }
            return total;
        } catch (ReflectiveOperationException ex) {
            throw new RuntimeException("Failed inspecting LocalModpackKnowledgeService.inputItemToRecipeIds", ex);
        }
    }
}
