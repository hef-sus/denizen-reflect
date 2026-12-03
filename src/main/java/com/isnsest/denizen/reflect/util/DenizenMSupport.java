package com.isnsest.denizen.reflect.util;

import com.denizenscript.denizencore.objects.core.DurationTag;
import com.denizenscript.denizencore.objects.core.ListTag;
import com.denizenscript.denizencore.scripts.ScriptEntry;
import com.denizenscript.denizencore.scripts.ScriptEntryData;
import com.denizenscript.denizencore.scripts.containers.ScriptContainer;
import com.denizenscript.denizencore.scripts.queues.ContextSource;
import com.denizenscript.denizencore.scripts.queues.ScriptQueue;
import com.denizenscript.denizencore.utilities.ScriptUtilities;
import com.denizenscript.denizencore.utilities.debugging.Debuggable;

import java.lang.reflect.Method;
import java.util.List;
import java.util.function.Consumer;

/**
 * Optional bridge to DenizenM's async script queues (DenizenM-Core).
 * <p>
 * DenizenReflect is compiled against stock Denizen, which has no async queues, so everything here is looked up
 * by reflection. Without DenizenM {@link #isAvailable()} is false and the plain (main-thread) queue methods are used.
 */
public final class DenizenMSupport {

    private static final Method ARBITRARY_ASYNC;
    private static final Method CONTAINER_ASYNC;

    static {
        Method arbitrary = null;
        Method container = null;
        try {
            Class.forName("com.denizenscript.denizencore.scripts.queues.core.AsyncQueue");
            arbitrary = ScriptUtilities.class.getMethod("createAndStartQueueArbitrary",
                    String.class, List.class, ScriptEntryData.class, ContextSource.class, Consumer.class, boolean.class);
            container = ScriptUtilities.class.getMethod("createAndStartQueue",
                    ScriptContainer.class, String.class, ScriptEntryData.class, ContextSource.class, Consumer.class,
                    DurationTag.class, String.class, ListTag.class, Debuggable.class, boolean.class);
        } catch (Throwable ignored) {
            arbitrary = null;
            container = null;
        }
        ARBITRARY_ASYNC = arbitrary;
        CONTAINER_ASYNC = container;
    }

    private DenizenMSupport() {
    }

    /** Whether the running Denizen is DenizenM with async queue support. */
    public static boolean isAvailable() {
        return ARBITRARY_ASYNC != null && CONTAINER_ASYNC != null;
    }

    /** Starts the given entries as an async queue. Safe to call from any thread. Returns null if it could not start. */
    public static ScriptQueue startArbitraryAsync(String id, List<ScriptEntry> entries, ScriptEntryData data,
                                                  ContextSource context, Consumer<ScriptQueue> configure) throws Exception {
        if (!isAvailable()) {
            throw new IllegalStateException("DenizenM async queues are not available");
        }
        return (ScriptQueue) ARBITRARY_ASYNC.invoke(null, id, entries, data, context, configure, true);
    }

    /** Starts a script container's path as an async queue. Safe to call from any thread. Returns null if it could not start. */
    public static ScriptQueue startContainerAsync(ScriptContainer container, String path, ScriptEntryData data,
                                                  ContextSource context, Consumer<ScriptQueue> configure) throws Exception {
        if (!isAvailable()) {
            throw new IllegalStateException("DenizenM async queues are not available");
        }
        return (ScriptQueue) CONTAINER_ASYNC.invoke(null, container, path, data, context, configure, null, null, null, null, true);
    }
}
