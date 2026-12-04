package com.patchpilot.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.patchpilot.PilotException;
import com.patchpilot.domain.Models.Job;
import com.patchpilot.domain.Models.Operation;
import com.patchpilot.domain.Models.Status;
import com.patchpilot.store.DocumentStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class JobServiceTest {

    @Mock private DocumentStore store;
    @Mock private WorkflowService workflows;
    @Mock private ThreadPoolTaskExecutor executor;
    private final Map<String, Job> saved = new HashMap<>();
    private final List<Runnable> queued = new ArrayList<>();
    private JobService service;
    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();

    @BeforeEach
    void setUp() {
        service = new JobService(store, mapper, workflows, executor);
        doAnswer(call -> {
            final Job job = call.getArgument(2);
            if (saved.putIfAbsent(call.getArgument(0), job) != null) {
                throw new DuplicateKeyException("Duplicate submission");
            }
            return null;
        }).when(store).insert(anyString(), eq("JOB"), any(Job.class));
        when(store.get(anyString(), eq("JOB"), eq(Job.class)))
                .thenAnswer(call -> saved.get(call.getArgument(0)));
        doAnswer(call -> {
            queued.add(call.getArgument(0));
            return null;
        }).when(executor).execute(any(Runnable.class));
    }

    @Test
    @DisplayName("Duplicate submissions enqueue only one operation")
    void shouldDeduplicateSubmission() {
        service.submit("job-1", Operation.SCAN, Map.of("projectIds", List.of("admin")));
        service.submit("job-1", Operation.SCAN, Map.of("projectIds", List.of("admin")));
        assertThat(queued).hasSize(1);
        assertThat(service.get("job-1").status()).isEqualTo(Status.QUEUED);
    }

    @Test
    @DisplayName("Reusing a key with changed scope is rejected")
    void shouldRejectChangedIdempotencyPayload() {
        service.submit("job-1", Operation.SCAN, Map.of("projectIds", List.of("admin")));
        assertThatThrownBy(() -> service.submit("job-1", Operation.SCAN, Map.of("projectIds", List.of("other"))))
                .isInstanceOf(PilotException.class).hasMessageContaining("different data");
        assertThat(queued).hasSize(1);
    }

    @Test
    @DisplayName("Completed jobs persist structured output")
    void shouldPersistCompletedResult() throws Exception {
        enableUpdates();
        when(workflows.execute(any())).thenReturn(Map.of("count", 4));
        service.submit("job-1", Operation.SCAN, Map.of("projectIds", List.of("admin")));
        queued.getFirst().run();
        final Job result = service.get("job-1");
        assertThat(result.status()).isEqualTo(Status.COMPLETED);
        assertThat(result.result().path("count").asInt()).isEqualTo(4);
    }

    @Test
    @DisplayName("Read-only failures are failed, not successful")
    void shouldPersistReadFailure() throws Exception {
        enableUpdates();
        when(workflows.execute(any())).thenThrow(new PilotException("Missing GitHub access", 503));
        service.submit("job-1", Operation.SCAN, Map.of("projectIds", List.of("admin")));
        queued.getFirst().run();
        assertThat(service.get("job-1").status()).isEqualTo(Status.FAILED);
        assertThat(service.get("job-1").message()).isEqualTo("Missing GitHub access");
    }

    @Test
    @DisplayName("Failed external writes require reconciliation")
    void shouldRequireReconciliationAfterWriteFailure() throws Exception {
        enableUpdates();
        when(workflows.execute(any())).thenThrow(new PilotException("External outcome unknown", 502));
        service.submit("job-1", Operation.CREATE_STORIES, Map.of("draftId", "draft-1"));
        queued.getFirst().run();
        assertThat(service.get("job-1").status()).isEqualTo(Status.NEEDS_RECONCILIATION);
    }

    @Test
    @DisplayName("Cancelling queued work prevents its execution")
    void shouldCancelQueuedJob() {
        enableUpdates();
        service.submit("job-1", Operation.SCAN, Map.of("projectIds", List.of("admin")));
        service.cancel("job-1");
        queued.getFirst().run();
        assertThat(service.get("job-1").status()).isEqualTo(Status.CANCELLED);
    }

    private void enableUpdates() {
        doAnswer(call -> {
            saved.put(call.getArgument(0), call.getArgument(2));
            return null;
        }).when(store).update(anyString(), eq("JOB"), any(Job.class));
    }

    @Test
    @DisplayName("Restart recovery includes unfinished jobs outside the recent history window")
    void shouldRecoverBeyondFirstHistoryPage() {
        enableUpdates();
        service.submit("job-0", Operation.SCAN, Map.of("projectIds", List.of("admin")));
        final List<Job> firstPage = new ArrayList<>();
        firstPage.add(saved.get("job-0"));
        for (int index = 1; index <= 200; index++) {
            final Job job = new Job("job-" + index, Operation.SCAN, Status.QUEUED, mapper.createObjectNode(),
                    null, "Queued", Instant.now(), Instant.now());
            saved.put(job.id(), job);
            if (index < 200) {
                firstPage.add(job);
            }
        }
        when(store.pageById("JOB", Job.class, 0)).thenReturn(firstPage);
        when(store.pageById("JOB", Job.class, 200)).thenReturn(List.of(saved.get("job-200")));
        service.recover();
        assertThat(saved.values()).allSatisfy(job -> assertThat(job.status()).isEqualTo(Status.NEEDS_RECONCILIATION));
    }
}
