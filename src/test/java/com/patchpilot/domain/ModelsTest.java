package com.patchpilot.domain;

import java.time.Instant;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.patchpilot.domain.Models.Job;
import com.patchpilot.domain.Models.Operation;
import com.patchpilot.domain.Models.Status;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ModelsTest {

    @Test
    @DisplayName("Persisted jobs without output retain an absent result after JSON round trip")
    void shouldPreserveAbsentResultAfterPersistence() throws Exception {
        final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        final Job original = new Job("job-1", Operation.SCAN, Status.FAILED, mapper.createObjectNode(),
                null, "Missing credentials", Instant.now(), Instant.now());
        final Job restored = mapper.readValue(mapper.writeValueAsString(original), Job.class);
        assertThat(restored.result()).isNull();
        assertThat(restored.status()).isEqualTo(Status.FAILED);
        assertThat(restored.message()).isEqualTo("Missing credentials");
    }
}
