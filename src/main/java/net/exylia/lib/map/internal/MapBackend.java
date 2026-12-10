package net.exylia.lib.map.internal;

import net.exylia.lib.map.MapArea;

import java.util.ArrayList;
import java.util.Map;
import java.util.Set;

/** One web map plugin; implementations are the only classes touching its types. */
public abstract class MapBackend {

    /** Everything drawn, so a map that starts or reloads later gets it all. */
    protected final Map<String, MapArea> areas = new java.util.concurrent.ConcurrentHashMap<>();

    public abstract void put(MapArea area);

    public abstract void remove(String id);

    /** Stops listening and erases what this layer drew. */
    public abstract void release();

    public void retain(Set<String> ids) {
        new ArrayList<>(areas.keySet()).stream().filter(id -> !ids.contains(id)).forEach(this::remove);
    }

    public void clear() {
        new ArrayList<>(areas.keySet()).forEach(this::remove);
    }

    /** Escapes plain text for the HTML a map shows. */
    protected static String html(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
