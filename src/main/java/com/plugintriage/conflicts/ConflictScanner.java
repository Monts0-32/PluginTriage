package com.plugintriage.conflicts;

import com.plugintriage.PluginTriage;
import com.plugintriage.model.Issue;
import com.plugintriage.model.PluginScanResult;
import org.bukkit.command.Command;
import org.bukkit.event.HandlerList;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginDescriptionFile;
import org.bukkit.plugin.RegisteredListener;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Detects three classes of overlap between loaded plugins:
 * <ul>
 *   <li>exact command-name collisions;</li>
 *   <li>permission-node collisions;</li>
 *   <li>listener overlap (two plugins share a listener class + priority).</li>
 * </ul>
 */
public final class ConflictScanner {

    private final PluginTriage plugin;

    public ConflictScanner(PluginTriage plugin) {
        this.plugin = plugin;
    }

    public void apply(List<PluginScanResult> results) {
        scanCommands(results);
        scanPermissions(results);
        scanListeners(results);
    }

    // ---------------------------------------------------------------------
    // Commands
    // ---------------------------------------------------------------------

    private void scanCommands(List<PluginScanResult> results) {
        Map<String, List<String>> owners = new HashMap<>();
        for (Plugin p : plugin.getServer().getPluginManager().getPlugins()) {
            for (String name : knownCommandNames(p)) {
                owners.computeIfAbsent(name.toLowerCase(Locale.ROOT), k -> new ArrayList<>())
                        .add(p.getName());
            }
        }
        for (var e : owners.entrySet()) {
            if (e.getValue().size() < 2) continue;
            for (String name : e.getValue()) {
                PluginScanResult r = findByName(results, name);
                if (r == null) continue;
                r.add(Issue.warn("COMMAND_COLLISION",
                        "Command '/" + e.getKey() + "' is also claimed by: "
                                + String.join(", ", e.getValue()),
                        "command collision: /" + e.getKey()));
            }
        }
    }

    @SuppressWarnings("deprecation")
    private List<String> knownCommandNames(Plugin p) {
        List<String> names = new ArrayList<>();
        try {
            Command c = plugin.getCommand(p.getName().toLowerCase(Locale.ROOT));
            if (c != null) {
                names.add(c.getName());
                if (c.getAliases() != null) names.addAll(c.getAliases());
            }
        } catch (Throwable ignored) {
        }
        return names;
    }

    // ---------------------------------------------------------------------
    // Permissions
    // ---------------------------------------------------------------------

    private void scanPermissions(List<PluginScanResult> results) {
        Map<String, List<String>> owners = new HashMap<>();
        for (Plugin p : plugin.getServer().getPluginManager().getPlugins()) {
            for (String perm : declaredPermissions(p.getDescription())) {
                owners.computeIfAbsent(perm, k -> new ArrayList<>()).add(p.getName());
            }
        }
        for (var e : owners.entrySet()) {
            if (e.getValue().size() < 2) continue;
            for (String name : e.getValue()) {
                PluginScanResult r = findByName(results, name);
                if (r == null) continue;
                r.add(Issue.warn("PERMISSION_COLLISION",
                        "Permission '" + e.getKey() + "' is also declared by: "
                                + String.join(", ", e.getValue()),
                        "permission collision: " + e.getKey()));
            }
        }
    }

    /** Reads the private "permissions" map from a {@link PluginDescriptionFile}. */
    private static List<String> declaredPermissions(PluginDescriptionFile desc) {
        List<String> out = new ArrayList<>();
        try {
            Field permsField = desc.getClass().getDeclaredField("permissions");
            permsField.setAccessible(true);
            Object perms = permsField.get(desc);
            if (perms instanceof Map<?, ?> map) {
                for (Object key : map.keySet()) {
                    if (key != null) out.add(key.toString());
                }
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    // ---------------------------------------------------------------------
    // Listeners
    // ---------------------------------------------------------------------

    private void scanListeners(List<PluginScanResult> results) {
        Map<String, List<String>> owners = new HashMap<>();
        try {
            for (HandlerList list : HandlerList.getHandlerLists()) {
                for (RegisteredListener rl : list.getRegisteredListeners()) {
                    Plugin owner = rl.getPlugin();
                    if (owner == null) continue;
                    String key = rl.getListener().getClass().getName() + "@" + rl.getPriority();
                    owners.computeIfAbsent(key, k -> new ArrayList<>()).add(owner.getName());
                }
            }
        } catch (Throwable t) {
            plugin.getLogger().fine("Listener overlap scan failed: " + t.getMessage());
            return;
        }
        for (var e : owners.entrySet()) {
            if (e.getValue().size() < 2) continue;
            String[] parts = e.getKey().split("@");
            String cls = parts[0];
            String prio = parts.length > 1 ? parts[1] : "?";
            for (String name : e.getValue()) {
                PluginScanResult r = findByName(results, name);
                if (r == null) continue;
                r.add(Issue.warn("LISTENER_OVERLAP",
                        "Listener class " + cls + " is registered by multiple plugins at "
                                + prio + " - potential silent race.",
                        "listener overlap at " + prio));
            }
        }
    }

    private static PluginScanResult findByName(List<PluginScanResult> results, String name) {
        for (PluginScanResult r : results) {
            if (name.equalsIgnoreCase(r.metadata().name())) return r;
        }
        return null;
    }
}
