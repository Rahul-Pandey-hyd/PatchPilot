package com.patchpilot.service;

import java.util.List;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.patchpilot.PilotException;
import com.patchpilot.domain.Models.Finding;
import com.patchpilot.domain.Models.Scan;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowServiceTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final Finding finding = new Finding("f-1", "admin", "DEPENDABOT", 10, "Upgrade package",
            "HIGH", "DEPENDENCY_VULNERABILITY", "https://github.com/example/admin/security/dependabot/10",
            "Evidence", "example:library", "pom.xml");

    @Test
    @DisplayName("Story validation preserves selected membership and proposed content")
    void shouldPreserveMembershipAndContent() throws Exception {
        final var result = WorkflowService.validateStories(mapper.readTree("""
                {"stories":[{"findingIds":["f-1"],"title":"Upgrade library",
                "description":"Upgrade to patched version","acceptanceCriteria":["Tests pass"]}]}
                """), "admin", List.of(finding));

        assertThat(result).singleElement().satisfies(story -> {
            assertThat(story.projectId()).isEqualTo("admin");
            assertThat(story.findingIds()).containsExactly("f-1");
            assertThat(story.title()).isEqualTo("Upgrade library");
            assertThat(story.acceptanceCriteria()).containsExactly("Tests pass");
        });
    }

    @Test
    @DisplayName("Agent cannot introduce unselected findings")
    void shouldRejectInventedFindings() throws Exception {
        final var output = mapper.readTree("""
                {"stories":[{"findingIds":["unknown"],"title":"Fix","description":"Fix","acceptanceCriteria":["Pass"]}]}
                """);
        assertThatThrownBy(() -> WorkflowService.validateStories(output, "admin", List.of(finding)))
                .isInstanceOf(PilotException.class).hasMessageContaining("membership");
    }

    @Test
    @DisplayName("Agent cannot omit selected findings")
    void shouldRejectOmittedFinding() throws Exception {
        final Finding second = new Finding("f-2", "admin", "DEPENDABOT", 11, "Fix second", "LOW",
                "DEPENDENCY_VULNERABILITY", "", "", "", "");
        final var output = mapper.readTree("""
                {"stories":[{"findingIds":["f-1"],"title":"Fix","description":"Fix","acceptanceCriteria":["Pass"]}]}
                """);
        assertThatThrownBy(() -> WorkflowService.validateStories(output, "admin", List.of(finding, second)))
                .isInstanceOf(PilotException.class).hasMessageContaining("omitted");
    }

    @Test
    @DisplayName("Agent cannot duplicate finding membership")
    void shouldRejectDuplicateMembership() throws Exception {
        final var output = mapper.readTree("""
                {"stories":[{"findingIds":["f-1","f-1"],"title":"Fix","description":"Fix","acceptanceCriteria":["Pass"]}]}
                """);
        assertThatThrownBy(() -> WorkflowService.validateStories(output, "admin", List.of(finding)))
                .isInstanceOf(PilotException.class).hasMessageContaining("duplicated");
    }

    @Test
    @DisplayName("Empty criteria are rejected")
    void shouldRejectEmptyCriteria() throws Exception {
        final var output = mapper.readTree("""
                {"stories":[{"findingIds":["f-1"],"title":"Fix","description":"Fix","acceptanceCriteria":[]}]}
                """);
        assertThatThrownBy(() -> WorkflowService.validateStories(output, "admin", List.of(finding)))
                .isInstanceOf(PilotException.class).hasMessageContaining("criteria");
    }

    @Test
    @DisplayName("Selection rejects IDs outside the displayed scan")
    void shouldRejectSelectionOutsideScan() {
        assertThatThrownBy(() -> WorkflowService.selectFindings(new Scan(List.of(finding), List.of()),
                List.of("another-scan-finding"))).isInstanceOf(PilotException.class);
    }

    @Test
    @DisplayName("Selection rejects empty and duplicate selections")
    void shouldRejectEmptyOrDuplicateSelection() {
        final Scan scan = new Scan(List.of(finding), List.of());
        assertThatThrownBy(() -> WorkflowService.selectFindings(scan, List.of())).isInstanceOf(PilotException.class);
        assertThatThrownBy(() -> WorkflowService.selectFindings(scan, List.of("f-1", "f-1")))
                .isInstanceOf(PilotException.class);
    }

    @Test
    @DisplayName("Valid selection returns original evidence")
    void shouldSelectOriginalEvidence() {
        assertThat(WorkflowService.selectFindings(new Scan(List.of(finding), List.of()), List.of("f-1")))
                .containsExactly(finding);
    }
}
