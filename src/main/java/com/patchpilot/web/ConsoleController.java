package com.patchpilot.web;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.patchpilot.PatchPilotProperties;
import com.patchpilot.PilotException;
import com.patchpilot.domain.Models.Draft;
import com.patchpilot.domain.Models.Implementation;
import com.patchpilot.domain.Models.Job;
import com.patchpilot.domain.Models.Operation;
import com.patchpilot.domain.Models.Plan;
import com.patchpilot.domain.Models.Story;
import com.patchpilot.service.JobService;
import com.patchpilot.service.WorkflowService;
import com.patchpilot.store.DocumentStore;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;

@Controller
public class ConsoleController {

    private final PatchPilotProperties properties;
    private final JobService jobs;
    private final WorkflowService workflows;
    private final DocumentStore store;
    private final ObjectMapper mapper;

    public ConsoleController(final PatchPilotProperties properties, final JobService jobs,
                             final WorkflowService workflows, final DocumentStore store, final ObjectMapper mapper) {
        this.properties = properties;
        this.jobs = jobs;
        this.workflows = workflows;
        this.store = store;
        this.mapper = mapper;
    }

    @ModelAttribute
    void common(final Model model) {
        model.addAttribute("submissionId", UUID.randomUUID().toString());
        model.addAttribute("projectNames", properties.projects().stream()
                .collect(Collectors.toMap(PatchPilotProperties.Project::id, PatchPilotProperties.Project::name)));
    }

    @GetMapping("/")
    String home(final Model model) {
        model.addAttribute("projects", properties.projects());
        model.addAttribute("jobs", jobs.recent());
        model.addAttribute("stories", store.list("STORY", Story.class));
        model.addAttribute("githubReady", properties.githubToken() != null && !properties.githubToken().isBlank());
        model.addAttribute("adoReady", properties.adoToken() != null && !properties.adoToken().isBlank());
        model.addAttribute("agentReady", properties.agent().executable() != null
                && !properties.agent().executable().isBlank());
        return "index";
    }

    @PostMapping("/scans")
    String scan(@Valid @ModelAttribute final ScanForm form) {
        form.projectIds().forEach(properties::project);
        return redirect(jobs.submit(form.submissionId().toString(), Operation.SCAN,
                Map.of("projectIds", form.projectIds().stream().distinct().toList())));
    }

    @GetMapping("/jobs/{id}")
    String job(@PathVariable final String id, final Model model) {
        final Job job = jobs.get(id);
        model.addAttribute("job", job);
        if (job.result() != null) {
            switch (job.operation()) {
                case SCAN -> {
                    final var scan = workflows.scan(id);
                    model.addAttribute("scan", scan);
                    model.addAttribute("counts", scan.findings().stream().collect(Collectors.groupingBy(
                            finding -> finding.severity(), Collectors.counting())));
                }
                case PREVIEW -> model.addAttribute("draft", mapper.convertValue(job.result(), Draft.class));
                case PLAN -> model.addAttribute("plan", mapper.convertValue(job.result(), Plan.class));
                case CREATE_STORIES -> model.addAttribute("createdStories", mapper.convertValue(job.result(),
                        new com.fasterxml.jackson.core.type.TypeReference<List<Story>>() { }));
                case IMPLEMENT -> model.addAttribute("implementation", mapper.convertValue(job.result(), Implementation.class));
                default -> model.addAttribute("resultText", job.result().toPrettyString());
            }
        }
        return "job";
    }

    @PostMapping("/stories/preview")
    String preview(@Valid @ModelAttribute final PreviewForm form) {
        WorkflowService.selectFindings(workflows.scan(form.scanId().toString()), form.findingIds());
        return redirect(jobs.submit(form.submissionId().toString(), Operation.PREVIEW,
                Map.of("scanId", form.scanId().toString(), "findingIds", form.findingIds())));
    }

    @PostMapping("/stories/create")
    String create(@Valid @ModelAttribute final CreateForm form) {
        return redirect(jobs.submit(form.submissionId().toString(), Operation.CREATE_STORIES,
                Map.of("draftId", form.draftId().toString(), "revision", form.revision(), "storyIds", form.storyIds(),
                        "approved", true)));
    }

    @PostMapping("/implementations/plan")
    String plan(@Valid @ModelAttribute final PlanForm form) {
        store.get(form.storyId().toString(), "STORY", Story.class);
        return redirect(jobs.submit(form.submissionId().toString(), Operation.PLAN,
                Map.of("storyId", form.storyId().toString())));
    }

    @PostMapping("/implementations/approve")
    String implement(@Valid @ModelAttribute final ImplementForm form) {
        final Plan plan = store.get(form.planId().toString(), "PLAN", Plan.class);
        if (plan.revision() != form.revision()) {
            throw new PilotException("Plan revision changed. Review it again.", 409);
        }
        return redirect(jobs.submit(form.submissionId().toString(), Operation.IMPLEMENT,
                Map.of("planId", plan.id(), "revision", form.revision(), "approved", true)));
    }

    @PostMapping("/jobs/{id}/cancel")
    String cancel(@PathVariable final String id) {
        jobs.cancel(id);
        return "redirect:/jobs/" + id;
    }

    private String redirect(final Job job) {
        return "redirect:/jobs/" + job.id();
    }

    public record ScanForm(@NotNull UUID submissionId, @NotEmpty @Size(max = 50) List<String> projectIds) {
    }

    public record PreviewForm(@NotNull UUID submissionId, @NotNull UUID scanId,
                              @NotEmpty @Size(max = 100) List<String> findingIds) {
    }

    public record CreateForm(@NotNull UUID submissionId, @NotNull UUID draftId, @Min(1) int revision,
                             @NotEmpty @Size(max = 100) List<String> storyIds,
                             @AssertTrue(message = "Approval is required.") boolean approved) {
    }

    public record PlanForm(@NotNull UUID submissionId, @NotNull UUID storyId) {
    }

    public record ImplementForm(@NotNull UUID submissionId, @NotNull UUID planId, @Min(1) int revision,
                                @AssertTrue(message = "Approval is required.") boolean approved) {
    }
}
