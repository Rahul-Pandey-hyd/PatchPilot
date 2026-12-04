package com.patchpilot.service;

import java.util.List;

import com.patchpilot.PatchPilotProperties;
import com.patchpilot.PatchPilotProperties.Project;
import com.patchpilot.PilotException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class WorktreeServiceTest {

    private final Project project = new Project("admin", "Admin", "example/admin", "main",
            "example", "Crew", "C:\\checkout");

    @Test
    @DisplayName("PR confirmation binds repository, implementation branch, base, and open state")
    void shouldVerifyMatchingPullRequest() {
        final RestClient.Builder builder = RestClient.builder();
        final var server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("https://api.github.com/repos/example/admin/pulls/42"))
                .andRespond(withSuccess("""
                        {"state":"open","head":{"ref":"patchpilot/job-1","repo":{"full_name":"example/admin"}},
                        "base":{"ref":"main"}}
                        """, MediaType.APPLICATION_JSON));
        final var service = new WorktreeService(builder.build(),
                new PatchPilotProperties("test-token", "", null, List.of(project)));
        assertThatCode(() -> service.verifyPullRequest(project, "patchpilot/job-1",
                "https://github.com/example/admin/pull/42")).doesNotThrowAnyException();
        server.verify();
    }

    @Test
    @DisplayName("An unrelated PR cannot establish successful implementation")
    void shouldRejectUnrelatedPullRequest() {
        final RestClient.Builder builder = RestClient.builder();
        final var server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("https://api.github.com/repos/example/admin/pulls/42"))
                .andRespond(withSuccess("""
                        {"state":"open","head":{"ref":"unrelated","repo":{"full_name":"example/admin"}},
                        "base":{"ref":"main"}}
                        """, MediaType.APPLICATION_JSON));
        final var service = new WorktreeService(builder.build(),
                new PatchPilotProperties("test-token", "", null, List.of(project)));
        assertThatThrownBy(() -> service.verifyPullRequest(project, "patchpilot/job-1",
                "https://github.com/example/admin/pull/42")).isInstanceOf(PilotException.class)
                .hasMessageContaining("did not confirm");
        server.verify();
    }
}
