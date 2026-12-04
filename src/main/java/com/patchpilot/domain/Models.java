package com.patchpilot.domain;

import java.time.Instant;
import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;

public final class Models {

    private Models() {
    }

    public enum Operation { SCAN, PREVIEW, CREATE_STORIES, PLAN, IMPLEMENT }

    public enum Status { QUEUED, RUNNING, COMPLETED, FAILED, CANCELLED, NEEDS_RECONCILIATION }

    public record Job(String id, Operation operation, Status status, JsonNode input, JsonNode result,
                      String message, Instant createdAt, Instant updatedAt) {
        public Job {
            if (result != null && result.isNull()) {
                result = null;
            }
        }

        public boolean active() {
            return status == Status.QUEUED || status == Status.RUNNING;
        }
    }

    public record Finding(String id, String projectId, String source, long alertNumber,
                          String title, String severity, String category, String sourceUrl,
                          String description, String packageName, String filePath) {
    }

    public record SourceResult(String projectId, String source, String status, Integer count, String message) {
    }

    public record Scan(List<Finding> findings, List<SourceResult> sources) {
    }

    public record ProposedStory(String id, String projectId, List<String> findingIds, String title,
                                String description, List<String> acceptanceCriteria) {
    }

    public record Draft(String id, int revision, String scanId, List<ProposedStory> stories) {
    }

    public record Story(String id, String projectId, List<String> findingIds, String title,
                        long adoId, int adoRevision, String adoUrl, String correlationId) {
    }

    public record Plan(String id, String storyId, int storyRevision, int revision, String markdown) {
    }

    public record Implementation(String storyId, String branch, String pullRequestUrl, String summary) {
    }
}
