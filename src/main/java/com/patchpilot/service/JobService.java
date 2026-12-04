package com.patchpilot.service;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.FutureTask;
import java.util.concurrent.locks.ReentrantLock;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.patchpilot.PilotException;
import com.patchpilot.domain.Models.Job;
import com.patchpilot.domain.Models.Operation;
import com.patchpilot.domain.Models.Status;
import com.patchpilot.store.DocumentStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientException;

@Service
public class JobService {

    private static final Logger LOG = LoggerFactory.getLogger(JobService.class);
    private final DocumentStore store;
    private final ObjectMapper mapper;
    private final WorkflowService workflows;
    private final ThreadPoolTaskExecutor executor;
    private final Map<String, FutureTask<Void>> tasks = new ConcurrentHashMap<>();
    private final ReentrantLock transitions = new ReentrantLock();

    public JobService(final DocumentStore store, final ObjectMapper mapper, final WorkflowService workflows,
                      final ThreadPoolTaskExecutor executor) {
        this.store = store;
        this.mapper = mapper;
        this.workflows = workflows;
        this.executor = executor;
    }

    public Job submit(final String id, final Operation operation, final Object input) {
        final JsonNode payload = mapper.valueToTree(input);
        final Job job = new Job(id, operation, Status.QUEUED, payload, null,
                "Queued for execution.", Instant.now(), Instant.now());
        transitions.lock();
        try {
            try {
                store.insert(id, "JOB", job);
            } catch (DuplicateKeyException exception) {
                final Job existing = get(id);
                if (existing.operation() != operation || !existing.input().equals(payload)) {
                    throw new PilotException("This submission key was already used with different data.", 409);
                }
                return existing;
            }
            final FutureTask<Void> task = new FutureTask<>(() -> {
                run(job);
                return null;
            });
            tasks.put(id, task);
            try {
                executor.execute(task);
            } catch (TaskRejectedException exception) {
                tasks.remove(id);
                finish(job, Status.FAILED, null, "Job queue is full. Submit again later with a new request.");
                throw new PilotException("Job queue is full. Try again later.", 429);
            }
            LOG.info("Submitted job {} operation {}", id, operation);
            return job;
        } finally {
            transitions.unlock();
        }
    }

    private void run(final Job job) {
        try {
            if (!finish(job, Status.RUNNING, null, "Running " + job.operation() + ".")) {
                return;
            }
            final Object result = workflows.execute(job);
            if (!Thread.currentThread().isInterrupted()) {
                finish(job, Status.COMPLETED, mapper.valueToTree(result), "Operation completed. Review the results below.");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            fail(job, "Execution interrupted. Inspect external effects before retrying.");
        } catch (PilotException exception) {
            fail(job, exception.getMessage());
        } catch (RestClientException exception) {
            fail(job, "External service request failed. Check integration access and reconcile any external writes.");
        } catch (IOException exception) {
            fail(job, "Local agent or Git I/O failed. Check executable paths and working-directory permissions.");
        } catch (RuntimeException exception) {
            LOG.error("Unexpected failure for job {} ({})", job.id(), exception.getClass().getSimpleName());
            fail(job, "Unexpected execution failure. Inspect server diagnostics and external effects before retrying.");
        } finally {
            tasks.remove(job.id());
        }
    }

    private void fail(final Job job, final String message) {
        LOG.warn("Job {} operation {} did not complete successfully", job.id(), job.operation());
        finish(job, writes(job.operation()) ? Status.NEEDS_RECONCILIATION : Status.FAILED, null, message);
    }

    private boolean finish(final Job submitted, final Status status, final JsonNode result, final String message) {
        transitions.lock();
        try {
            final Job current = get(submitted.id());
            if (!current.active()) {
                return false;
            }
            store.update(current.id(), "JOB", new Job(current.id(), current.operation(), status, current.input(),
                    result, message, current.createdAt(), Instant.now()));
            return true;
        } finally {
            transitions.unlock();
        }
    }

    public void cancel(final String id) {
        transitions.lock();
        try {
            final Job job = get(id);
            if (!job.active()) {
                throw new PilotException("Job is no longer active.", 409);
            }
            final FutureTask<Void> task = tasks.get(id);
            if (task != null) {
                task.cancel(true);
                tasks.remove(id);
            }
            final Status status = job.status() == Status.RUNNING && writes(job.operation())
                    ? Status.NEEDS_RECONCILIATION : Status.CANCELLED;
            finish(job, status, null, "Cancellation requested. Existing external changes are not rolled back.");
            LOG.info("Cancellation requested for job {}", id);
        } finally {
            transitions.unlock();
        }
    }

    public Job get(final String id) {
        return store.get(id, "JOB", Job.class);
    }

    public List<Job> recent() {
        return store.list("JOB", Job.class);
    }

    @EventListener(ApplicationReadyEvent.class)
    public void recover() {
        int offset = 0;
        List<Job> page;
        do {
            page = store.pageById("JOB", Job.class, offset);
            page.stream().filter(Job::active).forEach(job -> finish(job, Status.NEEDS_RECONCILIATION, null,
                    "Backend restarted before completion. Reconcile external effects before submitting again."));
            offset += page.size();
        } while (page.size() == 200);
    }

    private static boolean writes(final Operation operation) {
        return operation == Operation.CREATE_STORIES || operation == Operation.IMPLEMENT;
    }
}
