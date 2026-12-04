package com.patchpilot.integration;

import java.nio.file.Path;
import java.util.List;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.patchpilot.PatchPilotProperties;
import com.patchpilot.PilotException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentRunnerTest {

    private final AgentRunner runner = new AgentRunner(new PatchPilotProperties("", "",
            new PatchPilotProperties.Agent("", "", "", 60, List.of(), List.of()), List.of()), new ObjectMapper());

    @Test
    @DisplayName("Only a strict JSON object is accepted")
    void shouldParseStructuredResult() {
        assertThat(runner.parse("{\"summary\":\"Done\"}").path("summary").asText()).isEqualTo("Done");
    }

    @Test
    @DisplayName("Prose, arrays, and trailing JSON are rejected")
    void shouldRejectUnstructuredOutput() {
        for (String invalid : List.of("All done!", "[]", "{\"ok\":true} {\"extra\":true}")) {
            assertThatThrownBy(() -> runner.parse(invalid)).isInstanceOf(PilotException.class);
        }
    }

    @Test
    @DisplayName("Missing executable fails explicitly")
    void shouldRejectUnconfiguredExecution() {
        assertThatThrownBy(runner::executable).isInstanceOf(PilotException.class)
                .hasMessageContaining("PATCHPILOT_COPILOT");
    }

    @Test
    @DisplayName("CLI arguments never use global permission bypass")
    void shouldUseScopedPermissions() {
        final var command = AgentRunner.command(Path.of("copilot.exe"), List.of("read"));
        assertThat(command).contains("--allow-tool=read", "--no-ask-user", "--silent");
        assertThat(command).doesNotContain("--allow-all", "--allow-all-tools", "--yolo");
    }

    @Test
    @DisplayName("Drafting disables tools")
    void shouldDisableToolsForDrafting() {
        assertThat(AgentRunner.command(Path.of("copilot.exe"), List.of())).contains("--available-tools=");
    }
}
