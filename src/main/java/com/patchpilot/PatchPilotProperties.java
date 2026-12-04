package com.patchpilot;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("patchpilot")
public record PatchPilotProperties(
        String githubToken,
        String adoToken,
        @Valid Agent agent,
        List<@Valid Project> projects) {

    public PatchPilotProperties {
        projects = projects == null ? List.of() : List.copyOf(projects);
        if (projects.stream().map(Project::id).distinct().count() != projects.size()) {
            throw new IllegalArgumentException("Project identifiers must be unique.");
        }
        if (projects.stream().map(project -> project.repository().toLowerCase(java.util.Locale.ROOT))
                .distinct().count() != projects.size()) {
            throw new IllegalArgumentException("Configure each GitHub repository only once.");
        }
    }

    public record Agent(String executable, String implementationAgent, String pluginDirectory,
                        @Min(1) @Max(7200) int timeoutSeconds,
                        List<String> planningTools, List<String> implementationTools) {
        public Agent {
            planningTools = planningTools == null ? List.of() : List.copyOf(planningTools);
            implementationTools = implementationTools == null ? List.of() : List.copyOf(implementationTools);
        }
    }

    public record Project(
            @NotBlank @Pattern(regexp = "[a-zA-Z0-9_-]+") String id,
            @NotBlank String name,
            @NotBlank @Pattern(regexp = "[a-zA-Z0-9_.-]+/[a-zA-Z0-9_.-]+") String repository,
            @NotBlank String baseBranch,
            @NotBlank String adoOrganization,
            @NotBlank String adoProject,
            @NotBlank String workingDirectory) {
    }

    public Project project(final String id) {
        return projects.stream().filter(project -> project.id().equals(id)).findFirst()
                .orElseThrow(() -> new PilotException("Unknown configured project.", 404));
    }
}
