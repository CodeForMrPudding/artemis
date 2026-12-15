package io.artemis.storage;

import io.micronaut.context.annotation.ConfigurationProperties;
import io.micronaut.core.bind.annotation.Bindable;

import java.nio.file.Path;

@ConfigurationProperties("artemis.storage")
public record StorageConfiguration(
        @Bindable(defaultValue = "data") String dataDir
) {
    public Path dataPath() {
        return Path.of(dataDir);
    }
}
