package com.patchpilot.web;

import java.time.Instant;
import java.util.List;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.patchpilot.Configuration;
import com.patchpilot.domain.Models.Draft;
import com.patchpilot.domain.Models.Job;
import com.patchpilot.domain.Models.Operation;
import com.patchpilot.domain.Models.Plan;
import com.patchpilot.domain.Models.ProposedStory;
import com.patchpilot.domain.Models.Scan;
import com.patchpilot.domain.Models.SourceResult;
import com.patchpilot.domain.Models.Status;
import com.patchpilot.domain.Models.Story;
import com.patchpilot.service.JobService;
import com.patchpilot.service.WorkflowService;
import com.patchpilot.store.DocumentStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(ConsoleController.class)
@Import(Configuration.class)
class ConsoleControllerTest {

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper mapper;
    @MockitoBean private JobService jobs;
    @MockitoBean private WorkflowService workflows;
    @MockitoBean private DocumentStore store;

    @BeforeEach
    void setUp() {
        when(jobs.recent()).thenReturn(List.of());
        when(store.list("STORY", Story.class)).thenReturn(List.of());
    }

    @Test
    @DisplayName("Console renders PatchPilot and empty configuration guidance")
    void shouldRenderConsole() throws Exception {
        mvc.perform(get("/")).andExpect(status().isOk())
                .andExpect(content().string(containsString("PatchPilot")))
                .andExpect(content().string(containsString("No projects configured")));
    }

    @Test
    @DisplayName("State-changing forms require CSRF")
    void shouldRejectMissingCsrf() throws Exception {
        mvc.perform(post("/scans").param("projectIds", "admin")).andExpect(status().isForbidden());
        verifyNoInteractions(workflows);
    }

    @Test
    @DisplayName("No projects selected is a validation failure")
    void shouldRejectEmptyProjectSelection() throws Exception {
        mvc.perform(post("/scans").with(csrf())
                        .param("submissionId", "a7fd7e57-d61f-4b2f-bfe9-63561d678ab8"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("Story creation cannot proceed without explicit approval")
    void shouldRequireStoryApproval() throws Exception {
        mvc.perform(post("/stories/create").with(csrf())
                        .param("submissionId", "a7fd7e57-d61f-4b2f-bfe9-63561d678ab8")
                        .param("draftId", "0eb9663e-968f-497d-90b3-d7a7570b765c")
                        .param("revision", "1").param("storyIds", "story-1"))
                .andExpect(status().isBadRequest());
        verify(jobs, never()).submit(any(), any(), any());
    }

    @Test
    @DisplayName("Implementation cannot proceed without plan approval")
    void shouldRequirePlanApproval() throws Exception {
        mvc.perform(post("/implementations/approve").with(csrf())
                        .param("submissionId", "a7fd7e57-d61f-4b2f-bfe9-63561d678ab8")
                        .param("planId", "0eb9663e-968f-497d-90b3-d7a7570b765c").param("revision", "1"))
                .andExpect(status().isBadRequest());
        verify(jobs, never()).submit(any(), any(), any());
    }

    @Test
    @DisplayName("Non-loopback hostnames are rejected")
    void shouldRejectHostRebinding() throws Exception {
        mvc.perform(get("/").header("Host", "attacker.example")).andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("Partial collection page renders source failures explicitly")
    void shouldRenderScanCompleteness() throws Exception {
        final Scan result = new Scan(List.of(), List.of(
                new SourceResult("admin", "CODE_SCANNING", "ACCESS_DENIED", null, "Permission denied.")));
        final Job job = job(Operation.SCAN, mapper.valueToTree(result));
        when(jobs.get("job-1")).thenReturn(job);
        when(workflows.scan("job-1")).thenReturn(result);
        mvc.perform(get("/jobs/job-1")).andExpect(status().isOk())
                .andExpect(content().string(containsString("ACCESS_DENIED")))
                .andExpect(content().string(containsString("Unknown")));
    }

    @Test
    @DisplayName("Story preview is rendered as escaped content")
    void shouldEscapeAgentDraftText() throws Exception {
        final Draft draft = new Draft("draft-1", 1, "scan-1", List.of(new ProposedStory(
                "story-1", "admin", List.of("f-1"), "<script>alert(1)</script>", "Description", List.of("Tests pass"))));
        when(jobs.get("job-1")).thenReturn(job(Operation.PREVIEW, mapper.valueToTree(draft)));
        mvc.perform(get("/jobs/job-1")).andExpect(status().isOk())
                .andExpect(content().string(containsString("&lt;script&gt;")))
                .andExpect(content().string(containsString("Approve and create User Stories")));
    }

    @Test
    @DisplayName("Plan page renders exact plan and approval form")
    void shouldRenderPlanApproval() throws Exception {
        final Plan plan = new Plan("plan-1", "story-1", 2, 1, "Upgrade dependency and test.");
        when(jobs.get("job-1")).thenReturn(job(Operation.PLAN, mapper.valueToTree(plan)));
        mvc.perform(get("/jobs/job-1")).andExpect(status().isOk())
                .andExpect(content().string(containsString("Upgrade dependency and test.")))
                .andExpect(content().string(containsString("Approve and implement")));
    }

    private Job job(final Operation operation, final com.fasterxml.jackson.databind.JsonNode result) {
        return new Job("job-1", operation, Status.COMPLETED, mapper.createObjectNode(), result,
                "Completed", Instant.now(), Instant.now());
    }

    @Test
    @DisplayName("Failed persisted jobs render their error without attempting to render a nonexistent scan")
    void shouldRenderFailedJobWithoutResult() throws Exception {
        final Job failed = new Job("job-1", Operation.SCAN, Status.FAILED, mapper.createObjectNode(),
                mapper.nullNode(), "Missing GitHub credential", Instant.now(), Instant.now());
        when(jobs.get("job-1")).thenReturn(failed);
        mvc.perform(get("/jobs/job-1")).andExpect(status().isOk())
                .andExpect(content().string(containsString("Missing GitHub credential")));
    }
}
