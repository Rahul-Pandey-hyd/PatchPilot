package com.patchpilot;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PatchPilotPropertiesTest {

    private final PatchPilotProperties.Project project = new PatchPilotProperties.Project(
            "admin", "Admin", "example/admin", "main", "example", "Crew", "C:\\checkout");

    @Test
    @DisplayName("Only configured project identifiers can resolve execution settings")
    void shouldResolveOnlyApprovedProjects() {
        final var properties = new PatchPilotProperties("", "", null, List.of(project));
        assertThat(properties.project("admin")).isEqualTo(project);
        assertThatThrownBy(() -> properties.project("unconfigured")).isInstanceOf(PilotException.class)
                .hasMessageContaining("Unknown configured project");
    }

    @Test
    @DisplayName("Duplicate project identifiers fail configuration")
    void shouldRejectDuplicateProjectIds() {
        assertThatThrownBy(() -> new PatchPilotProperties("", "", null, List.of(project, project)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("identifiers");
    }

    @Test
    @DisplayName("Duplicate repositories cannot bypass finding claims through different project IDs")
    void shouldRejectDuplicateRepositories() {
        final var alias = new PatchPilotProperties.Project("other", "Other", "example/admin", "main",
                "example", "Crew", "C:\\checkout");
        assertThatThrownBy(() -> new PatchPilotProperties("", "", null, List.of(project, alias)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("repository");
    }
}
