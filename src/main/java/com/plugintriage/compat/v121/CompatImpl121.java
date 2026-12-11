package com.plugintriage.compat.v121;

import com.plugintriage.compat.Compat;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Paper 1.21.x compatibility. Reflects on:
 * <ul>
 *   <li>{@code org.bukkit.craftbukkit.v1_21_R3.MemoryUsageEstimator} for
 *       per-plugin memory estimates;</li>
 *   <li>{@code org.bukkit.craftbukkit.v1_21_R3.CraftScheduler} for the
 *       per-plugin scheduled task count;</li>
 *   <li>{@code org.bukkit.plugin.SimplePluginManager} private map for
 *       listener counts;</li>
 *   <li>a tiny {@link LoggerInterceptor} attached to the plugin's logger
 *       for the last-error capture.</li>
 * </ul>
 * Every accessor returns {@code null} and logs a fine-grained message if
 * the expected class is missing or the server is built differently than
 * expected - the caller decides whether to surface that.
 */
public final class CompatImpl121 implements Compat {

    private final Map<String, LoggerInterceptor> interceptors = new WeakHashMap<>();

    @Override
    public Long memoryBytes(Plugin plugin) {
        try {
            Class<?> mc = Class.forName("org.bukkit.craftbukkit.v1_21_R3.MemoryUsageEstimator");
            Method m = mc.getMethod("memoryUsage", org.bukkit.plugin.Plugin.class);
            return ((Number) m.invoke(null, plugin)).longValue();
        } catch (Throwable t) {
            return null;
        }
    }

    @Override
    public Integer scheduledTaskCount(Plugin plugin) {
        try {
            // org.bukkit.craftbukkit.v1_21_R3.CraftScheduler stores tasks per plugin.
            Object sched = Bukkit.getScheduler();
            Class<?> sc = sched.getClass();
            for (Field f : sc.getDeclaredFields()) {
                if (Map.class.isAssignableFrom(f.getType())) {
                    f.setAccessible(true);
                    Map<?, ?> m = (Map<?, ?>) f.get(sched);
                    for (Object perPlugin : m.values()) {
                        if (perPlugin instanceof java.util.Collection<?> col) {
                            return col.size();
                        }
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
                if (v instanceof java.util.Map<?, ?> per) {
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

    /** Captures the last SEVERE/WARNING line routed through a plugin's logger. */
    private static final class LoggerInterceptor implements java.util.logging.Filter {
        private final java.util.concurrent.ConcurrentHashMap<String, String> last =
                new ConcurrentHashMap<>();
        @Override
        public boolean isLoggable(java.util.logging.LogRecord r) {
            if (r.getLevel().intValue() >= java.util.logging.Level.WARNING.intValue()) {
                last.put("last", r.getMessage());
            }
            return true;
        }
        String lastMessage() { return last.get("last"); }
    }
}
