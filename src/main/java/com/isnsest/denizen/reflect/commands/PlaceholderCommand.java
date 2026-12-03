package com.isnsest.denizen.reflect.commands;

import com.denizenscript.denizen.objects.PlayerTag;
import com.denizenscript.denizen.tags.BukkitTagContext;
import com.denizenscript.denizen.utilities.implementation.BukkitScriptEntryData;
import com.denizenscript.denizencore.exceptions.InvalidArgumentsRuntimeException;
import com.denizenscript.denizencore.objects.core.ElementTag;
import com.denizenscript.denizencore.scripts.ScriptEntry;
import com.denizenscript.denizencore.scripts.ScriptEntryData;
import com.denizenscript.denizencore.scripts.ScriptRegistry;
import com.denizenscript.denizencore.scripts.commands.AbstractCommand;
import com.denizenscript.denizencore.scripts.commands.generator.*;
import com.denizenscript.denizencore.scripts.containers.core.TaskScriptContainer;
import com.denizenscript.denizencore.scripts.queues.ContextSource;
import com.denizenscript.denizencore.scripts.queues.ScriptQueue;
import com.denizenscript.denizencore.scripts.queues.core.InstantQueue;
import com.denizenscript.denizencore.tags.TagContext;
import com.denizenscript.denizencore.tags.TagManager;
import me.clip.placeholderapi.events.ExpansionsLoadedEvent;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import com.isnsest.denizen.reflect.DenizenReflect;
import com.isnsest.denizen.reflect.events.PlaceholderEvent;
import com.denizenscript.denizencore.utilities.debugging.Debug;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.jetbrains.annotations.NotNull;

import java.util.HashMap;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

public class PlaceholderCommand extends AbstractCommand implements Listener {

    public static HashMap<String, DExpansion> expansions = new HashMap<>();

    // @Plugin denizen-reflect
    public PlaceholderCommand() {
        setName("placeholder");
        setSyntax("placeholder [create/delete] [<placeholder>] [author:<author>] [version:<version>] (executor:{event}/<script>/<section>/<tag>) (async)");
        setRequiredArguments(2, 6);
        setParseArgs(false);
        autoCompile();
        Bukkit.getPluginManager().registerEvents(this, DenizenReflect.getInstance());
    }

    // <--[command]
    // @Name Placeholder
    // @Syntax placeholder [create/delete] [<placeholder>] [author:<author>] [version:<version>] (executor:{event}/<script>/<section>/<tag>) (async)
    // @Required 2
    // @Maximum 6
    // @Short Placeholder manager.
    // @Group denizen-reflect
    //
    // @Description
    // Allows you to create placeholders.
    //
    // By default the placeholder is evaluated on whichever thread PlaceholderAPI requests it from, which is usually the main thread.
    // Use the 'async' option to evaluate the placeholder's executor off the main thread instead, so slow scripts don't lag the server.
    //
    // PlaceholderAPI expects an immediate answer, so an async placeholder requested from the main thread
    // returns the most recently computed value (an empty text until the first computation finishes)
    // and refreshes it in the background. If it is requested from a non-main thread, it is evaluated right away on that thread.
    // Async placeholders run their script off the main thread, so only use thread-safe tags and commands in them.
    //
    // @Usage
    // Use to create placeholder %test%.
    // - placeholder create test author:Nybik_YT version:1.0
    //
    // @Usage
    // Use to create placeholder %slow% whose script runs asynchronously.
    // - placeholder create slow author:Nybik_YT version:1.0 executor:my_slow_task async
    // -->

    @SuppressWarnings("unused")
    public static void autoExecute(ScriptEntry scriptEntry,
                                   @ArgName("action") @ArgLinear String action,
                                   @ArgName("placeholder") @ArgLinear String placeholder,
                                   @ArgName("author") @ArgPrefixed @ArgDefaultNull String author,
                                   @ArgName("version") @ArgPrefixed @ArgDefaultNull String version,
                                   @ArgName("executor") @ArgPrefixed @ArgDefaultText("event") @ArgRaw @ArgNoDebug String executorRaw,
                                   @ArgName("async") boolean async) {

        executorRaw = executorRaw.substring(executorRaw.indexOf(":") + 1);
        Object executorObj = TagManager.tagObject(executorRaw, scriptEntry.context).getJavaObject();
        Object executor = executorRaw;
        if (executorObj instanceof SectionCommand.Section section) {
            executor = section;
        } else if (ScriptRegistry.containsScript(executorRaw, TaskScriptContainer.class)) {
            executor = ScriptRegistry.getScriptContainer(executorRaw);
        }

        switch (action) {
            case "create" -> {
                if (author == null || version == null) {
                    throw new InvalidArgumentsRuntimeException("Author and version cannot be null.");
                }
                DExpansion expansion = new DExpansion();
                expansion.author = author;
                expansion.identifier = placeholder;
                expansion.version = version;
                expansion.executor = executor;
                expansion.async = async;

                expansion.register();
                expansions.put(placeholder, expansion);
            }
            case "delete" -> {
                if (expansions.containsKey(placeholder)) {
                    expansions.get(placeholder).clearCache();
                    expansions.get(placeholder).unregister();
                    expansions.remove(placeholder);
                } else {
                    throw new InvalidArgumentsRuntimeException("Placeholder '" + placeholder + "' does not exist.");
                }
            }
            default -> throw new InvalidArgumentsRuntimeException("Invalid action " + action + ". Expected 'create/delete'");
        }
    }

    @EventHandler
    public void onPapiReload(ExpansionsLoadedEvent event) {
        for (DExpansion expansion : expansions.values()) { expansion.register(); }
    }

    public static class DExpansion extends PlaceholderExpansion {

        String author;
        String identifier;
        String version;
        Object executor;
        boolean async = false;

        private static final int CACHE_PRUNE_SIZE = 256;
        private static final long CACHE_EXPIRE_MS = 5 * 60 * 1000L;

        private final ConcurrentHashMap<String, CacheEntry> cache = new ConcurrentHashMap<>();

        private static class CacheEntry {
            volatile String value = null;
            volatile long lastAccess = System.currentTimeMillis();
            final AtomicBoolean running = new AtomicBoolean(false);
        }

        @Override
        @NotNull
        public String getAuthor() {
            return author; //
        }

        @Override
        @NotNull
        public String getIdentifier() {
            return identifier;
        }

        @Override
        @NotNull
        public String getVersion() {
            return version;
        }

        @Override
        public String onRequest(OfflinePlayer player, @NotNull String params) {
            if (!async || !Bukkit.isPrimaryThread()) {
                // Sync placeholder, or already requested from a non-main thread: evaluate right here.
                return compute(player, params);
            }

            // Async placeholder requested from the main thread: PlaceholderAPI needs an instant answer,
            // so return the last known value and refresh it in the background.
            String key = (player != null ? player.getUniqueId().toString() : "null") + "\0" + params;
            CacheEntry entry = cache.computeIfAbsent(key, k -> new CacheEntry());
            entry.lastAccess = System.currentTimeMillis();

            if (entry.running.compareAndSet(false, true)) {
                Bukkit.getScheduler().runTaskAsynchronously(DenizenReflect.getInstance(), () -> {
                    try {
                        entry.value = compute(player, params);
                    } catch (Throwable t) {
                        Debug.echoError("Error while evaluating async placeholder '" + identifier + "':");
                        Debug.echoError(t);
                    } finally {
                        entry.running.set(false);
                    }
                });
            }
            pruneCache();

            String value = entry.value;
            return value != null ? value : "";
        }

        public void clearCache() {
            cache.clear();
        }

        private void pruneCache() {
            if (cache.size() <= CACHE_PRUNE_SIZE) {
                return;
            }
            long threshold = System.currentTimeMillis() - CACHE_EXPIRE_MS;
            cache.values().removeIf(e -> e.lastAccess < threshold && !e.running.get());
        }

        private String compute(OfflinePlayer player, String params) {

            ContextSource.SimpleMap contextSource = new ContextSource.SimpleMap();
            contextSource.contexts = new HashMap<>();
            contextSource.contexts.put("id", new ElementTag(identifier));
            contextSource.contexts.put("params", new ElementTag(params));

            ScriptEntryData scriptEntryData = new BukkitScriptEntryData(new PlayerTag(player), null);

            if (executor.toString().equals("event")) {
                return PlaceholderEvent.runPlaceholder(identifier, params, player);
            } else if (executor instanceof SectionCommand.Section section) {
                // The section object is shared (entryData is mutated), so concurrent runs must not overlap.
                synchronized (section) {
                    section.entryData = scriptEntryData;
                    ScriptQueue queue = section.run(contextSource);
                    if (queue.determinations.isEmpty()) {
                        return null;
                    }
                    return queue.determinations.getLast();
                }
            } else if (executor instanceof TaskScriptContainer container) {
                List<ScriptEntry> entries = container.getEntries(scriptEntryData, "script");
                InstantQueue queue = new InstantQueue(container.getName());
                queue.addEntries(entries);
                queue.setContextSource(contextSource);
                queue.start();
                if (queue.determinations.isEmpty()) {
                    return null;
                }
                return queue.determinations.getLast();
            } else {
                TagContext context = new BukkitTagContext(new PlayerTag(player), null, null);
                context.debug = false;
                return TagManager.tag(executor.toString(), context);
            }
        }
    }


}