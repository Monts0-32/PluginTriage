package com.plugintriage.compat.v26;

import com.plugintriage.compat.Compat;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.logging.Level;

/**
 * Paper 26.x compatibility. The CB package layout changed after 1.20.5
 * (obfuscated/Mojang-mapped) and the memory-estimator lives at a
 * different fully-qualified name; we probe a small list of candidates
 * via reflection so we don't bake in a specific build number.
 */
public final class CompatImpl26 implements Compat {

    /** FQNs known to exist on 26.x for MemoryUsageEstimator. */
    private static final String[] MEMORY_ESTIMATORS = {
            "com.destroystokyo.paper.utils.MemorySize",
            "org.bukkit.craftbukkit.MemoryUsageEstimator",
            "net.pl3x.purpur.MemoryUsageEstimator"
    };

    private final Map<String, LoggerInterceptor> interceptors = new WeakHashMap<>();

    @Override
    public Long memoryBytes(Plugin plugin) {
        for (String fqn : MEMORY_ESTIMATORS) {
            try {
                Class<?> mc = Class.forName(fqn);
                for (Method m : mc.getMethods()) {
                    if (m.getParameterCount() == 1
                            && Plugin.class.isAssignableFrom(m.getParameterTypes()[0])
                            && Number.class.isAssignableFrom(m.getReturnType())) {
                        return ((Number) m.invoke(null, plugin)).longValue();
                    }
                }
            } catch (Throwable ignored) {
                // try the next candidate
            }
        }
        return null;
    }

    @Override
    public Integer scheduledTaskCount(Plugin plugin) {
        try {
            Object sched = Bukkit.getScheduler();
            Class<?> sc = sched.getClass();
            for (Field f : sc.getDeclaredFields()) {
                if (Map.class.isAssignableFrom(f.getType())) {
                    f.setAccessible(true);
                    Map<?, ?> m = (Map<?, ?>) f.get(sched);
                    for (Object perPlugin : m.values()) {
                        if (perPlugin instanceof java.util.Collection<?> col) return col.size();
                        if (perPlugin instanceof Map<?, ?> mm) {
                            int total = 0;
                            for (Object v : mm.values()) {
                                if (v instanceof java.util.Collection<?> c) total += c.size();
                                else if (v instanceof Object[]) total += ((Object[]) v).length;
                                else total++;
                            }
                            return total;
                        }
                    }
                }
            }
            return null;
        } catch (Throwable t) {
            return null;
        }
    }

    @Override
    public Integer listenerCount(Plugin plugin) {
        try {
            org.bukkit.plugin.PluginManager pm = Bukkit.getPluginManager();
            Field f = null;
            for (Field cand : pm.getClass().getDeclaredFields()) {
                if (Map.class.isAssignableFrom(cand.getType())) {
                    f = cand;
                    break;
                }
            }
            if (f == null) return null;
            f.setAccessible(true);
            Map<?, ?> m = (Map<?, ?>) f.get(pm);
            for (Object v : m.values()) {
                if (v instanceof Map<?, ?> per) {
                    Object per2 = per.get(plugin);
                    if (per2 instanceof java.util.Collection<?> c) return c.size();
                }
            }
            return null;
        } catch (Throwable t) {
            return null;
        }
    }

    @Override
    public String lastLoggedError(Plugin plugin) {
        java.util.logging.Logger real = plugin.getLogger();
        LoggerInterceptor ic = interceptors.computeIfAbsent(
                plugin.getName(), k -> {
                    LoggerInterceptor i = new LoggerInterceptor();
                    real.setFilter(i);
                    return i;
                });
        return ic.lastMessage();
    }

    private static final class LoggerInterceptor implements java.util.logging.Filter {
        private final java.util.concurrent.ConcurrentHashMap<String, String> last =
                new java.util.concurrent.ConcurrentHashMap<>();
        @Override
        public boolean isLoggable(java.util.logging.LogRecord r) {
            if (r.getLevel().intValue() >= Level.WARNING.intValue()) {
                last.put("last", r.getMessage());
            }
            return true;
        }
        String lastMessage() { return last.get("last"); }
    }
}
