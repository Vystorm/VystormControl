package at.esoren.vystormcontrol.difficulty;

import Vystorm.vystorm_core.storage.VersionedStore;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.logging.Logger;

/**
 * The players' choices in {@code data/players.json}: Core's {@link VersionedStore} (schema 1) over an atomic file.
 * Changes are kept in memory and written together by {@link #flush()} on a background executor; {@link #close()}
 * writes at once. A file that cannot be read is moved aside by Core and the plugin starts with no choices, but never
 * writes over the moved file.
 */
final class PlayerStore {
    static final int SCHEMA = 1;

    /** The stored shape: {@code {"schema": 1, "data": {"players": {uuid: state}}}}. */
    static final class Data {
        Map<String, PlayerState> players = new HashMap<>();
    }

    private final VersionedStore<Data> store;
    private final Map<UUID, PlayerState> states = new java.util.concurrent.ConcurrentHashMap<>();
    private final Executor writer;
    private final Logger log;
    private volatile boolean dirty;
    private volatile long retryAfter;
    private int failures;
    private long sequence;
    private long lastAttempt;
    private boolean writable = true;

    PlayerStore(VersionedStore.Backend backend, Executor writer, Logger log) {
        this.store = new VersionedStore<>(backend, Data.class, SCHEMA, Map.of(), Data::new, null);
        this.writer = writer;
        this.log = log;
    }

    /** A backend over one file, written through Core's atomic writes. */
    static VersionedStore.Backend file(Path file, Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface files) {
        return new VersionedStore.Backend() {
            @Override public String read() {
                try { return Files.exists(file) ? Files.readString(file, StandardCharsets.UTF_8) : null; }
                catch (IOException e) { throw new UncheckedIOException(e); }
            }
            @Override public void write(String value) {
                try { Files.createDirectories(file.getParent()); files.write(file, value.getBytes(StandardCharsets.UTF_8)); }
                catch (IOException e) { throw new UncheckedIOException(e); }
            }
        };
    }

    /** Reads the file; false (and nothing is ever written) when it was unreadable. */
    boolean load() {
        states.clear();
        try {
            Data data = store.load();
            if (data.players != null) for (Map.Entry<String, PlayerState> e : data.players.entrySet()) {
                try { if (e.getValue() != null) states.put(UUID.fromString(e.getKey()), e.getValue()); }
                catch (IllegalArgumentException badKey) { log.warning("players.json: skipped the entry " + e.getKey() + " (not a UUID)"); }
            }
            writable = true;
            return true;
        } catch (RuntimeException unreadable) {
            writable = false;
            log.severe("data/players.json could not be read (" + unreadable.getMessage() + "). The players' choices are not loaded and the file is not written until it is fixed and Control is reloaded.");
            return false;
        }
    }

    /** The player's state, created empty on first use. */
    PlayerState get(UUID player) { return states.computeIfAbsent(player, k -> new PlayerState()); }

    /** The stored state, null when the player never chose anything. */
    PlayerState peek(UUID player) { return states.get(player); }

    Map<UUID, PlayerState> all() { return states; }

    boolean readOnly() { return !writable; }

    void changed() { dirty = true; }

    private Data snapshot() {
        Data data = new Data();
        for (Map.Entry<UUID, PlayerState> e : states.entrySet()) if (!e.getValue().empty()) data.players.put(e.getKey().toString(), e.getValue().copy());
        return data;
    }

    /** Writes the changes since the last write on the background executor (server thread takes the snapshot). */
    void flush() {
        if (!dirty || !writable || System.currentTimeMillis() < retryAfter) return;
        dirty = false;
        Data data = snapshot();
        long version = ++sequence;
        writer.execute(() -> write(data, version));
    }

    /** Writes at once on the calling thread (stop). */
    void close() {
        if (!writable) return;
        dirty = false;
        write(snapshot(), ++sequence);
    }

    private synchronized void write(Data data, long version) {
        if (version <= lastAttempt) return;
        lastAttempt = version;
        try {
            store.save(data);
            if (failures > 0) log.info("Saving data/players.json recovered.");
            failures = 0;
            retryAfter = 0;
        } catch (RuntimeException failure) {
            if (failures == 0) log.warning("Cannot save data/players.json: " + failure.getMessage());
            failures = Math.min(7, failures + 1);
            retryAfter = System.currentTimeMillis() + Math.min(300_000L, 5000L << failures);
            dirty = true;
        }
    }
}
