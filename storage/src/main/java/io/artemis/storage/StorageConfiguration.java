package io.artemis.storage;

import io.artemis.observability.InvalidSettingException;
import io.micronaut.context.annotation.ConfigurationProperties;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.core.bind.annotation.Bindable;

import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.time.Duration;

/**
 * The settings {@code artemis.storage} (UX-002). Numbers are text here, so that a value that is none gets the
 * message of UX-002 too.
 *
 * @param dataDir the directory for this node's data
 * @param syncPolicy {@code per-write} or {@code interval}
 * @param syncIntervalMs the interval between syncs under {@code interval}
 * @param memoryMib the memory for recent writes, for data read from disk and for search graphs, null for three
 *     quarters of the machine's memory. DES-001 compares it with what the machine has
 */
@ConfigurationProperties("artemis.storage")
public record StorageConfiguration(
        @Bindable(defaultValue = "data") String dataDir,
        @Bindable(defaultValue = "per-write") String syncPolicy,
        @Bindable(defaultValue = "10") String syncIntervalMs,
        @Nullable String memoryMib
) {
    private static final long LEAST_MEMORY_MIB = 1_024;
    private static final String PER_WRITE = "per-write";
    private static final String INTERVAL = "interval";

    /** @throws InvalidSettingException when a value breaks its rule in UX-002 */
    public StorageConfiguration {
        if (dataDir.isBlank()) {
            throw new InvalidSettingException("artemis.storage.data-dir", dataDir, "it must name a directory");
        }
        if (!syncPolicy.equals(PER_WRITE) && !syncPolicy.equals(INTERVAL)) {
            throw new InvalidSettingException("artemis.storage.sync-policy", syncPolicy,
                    "it must be 'per-write' or 'interval'");
        }
        if (!isNumber(syncIntervalMs, 1, 1_000)) {
            throw new InvalidSettingException("artemis.storage.sync-interval-ms", syncIntervalMs,
                    "it must be a number from 1 to 1000");
        }
        if (memoryMib != null && !isNumber(memoryMib, LEAST_MEMORY_MIB, 999_999_999)) {
            throw new InvalidSettingException("artemis.storage.memory-mib", memoryMib,
                    "it must be a number, and 1024 or more");
        }
    }

    private static boolean isNumber(String text, long least, long most) {
        return text.matches("[0-9]{1,9}") && Long.parseLong(text) >= least && Long.parseLong(text) <= most;
    }

    /** The data directory. */
    public Path dataPath() {
        return Path.of(dataDir);
    }

    /** When the logs are synced. */
    public SyncPolicy policy() {
        return syncPolicy.equals(PER_WRITE) ? SyncPolicy.perWrite()
                : SyncPolicy.every(Duration.ofMillis(Long.parseLong(syncIntervalMs)));
    }

    /** The memory in bytes. */
    public long memoryBytes() {
        if (memoryMib != null) {
            return Long.parseLong(memoryMib) << 20;
        }
        long machine = ((com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean())
                .getTotalMemorySize();
        return Math.max(LEAST_MEMORY_MIB << 20, machine / 4 * 3);
    }
}
