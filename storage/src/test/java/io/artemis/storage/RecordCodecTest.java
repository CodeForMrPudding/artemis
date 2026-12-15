package io.artemis.storage;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

@Disabled("TODO(learner): enable once RecordCodec is implemented")
class RecordCodecTest {

    @Test
    void roundTripsARecord() throws Exception {
        VectorRecord record = new VectorRecord(
                Key.of("user-42"), Vector.of(0.1f, 0.2f, 0.3f), Map.of("category", "shoes"));

        assertEquals(record, RecordCodec.decode(RecordCodec.encode(record)));
    }
}
