package com.patchpilot.integration;

import java.util.List;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.patchpilot.PatchPilotProperties;
import com.patchpilot.PatchPilotProperties.Project;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class GitHubGatewayTest {

    private MockRestServiceServer server;
    private GitHubGateway gateway;
    private final ObjectMapper mapper = new ObjectMapper();
    private static final Project PROJECT = new Project("admin", "Admin", "example/admin",
            "main", "example", "Crew", "C:\\checkout");

    @BeforeEach
    void setUp() {
        final RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        gateway = new GitHubGateway(builder.build(),
                new PatchPilotProperties("test-token", "", null, List.of(PROJECT)));
    }

    @Test
    @DisplayName("Permission failure is unavailable, not a clean zero")
    void shouldExposeAccessFailure() {
        server.expect(requestTo("https://api.github.com/repos/example/admin/dependabot/alerts?state=open&per_page=100&page=1"))
                .andRespond(withSuccess("[]", MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://api.github.com/repos/example/admin/code-scanning/alerts?state=open&per_page=100&page=1"))
                .andRespond(withStatus(HttpStatus.FORBIDDEN));

        final var result = gateway.collect(List.of("admin"));

        assertThat(result.sources()).hasSize(2);
        assertThat(result.sources().get(0).status()).isEqualTo("SUCCESS");
        assertThat(result.sources().get(0).count()).isZero();
        assertThat(result.sources().get(1).status()).isEqualTo("ACCESS_DENIED");
        assertThat(result.sources().get(1).count()).isNull();
        server.verify();
    }

    @Test
    @DisplayName("Pagination retrieves alerts beyond the first page")
    void shouldCollectAllPages() {
        final String alert = """
                {"number":1,"security_advisory":{"summary":"Upgrade","severity":"high"}}
                """;
        final String page = "[" + String.join(",", java.util.Collections.nCopies(100, alert)) + "]";
        server.expect(requestTo("https://api.github.com/repos/example/admin/dependabot/alerts?state=open&per_page=100&page=1"))
                .andRespond(withSuccess(page, MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://api.github.com/repos/example/admin/dependabot/alerts?state=open&per_page=100&page=2"))
                .andRespond(withSuccess("[" + alert + "]", MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://api.github.com/repos/example/admin/code-scanning/alerts?state=open&per_page=100&page=1"))
                .andRespond(withSuccess("[]", MediaType.APPLICATION_JSON));

        final var result = gateway.collect(List.of("admin"));

        assertThat(result.findings()).hasSize(101);
        assertThat(result.sources().getFirst().count()).isEqualTo(101);
        server.verify();
    }

    @Test
    @DisplayName("Code scanning severity is not fabricated from rule error level")
    void shouldPreserveUnknownSecuritySeverity() throws Exception {
        final var finding = GitHubGateway.normalize("admin", "CODE_SCANNING", mapper.readTree("""
                {"number":2,"rule":{"severity":"error","description":"SQL injection"},
                "most_recent_instance":{"location":{"path":"src/Query.java"}}}
                """));
        assertThat(finding.severity()).isEqualTo("UNKNOWN");
        assertThat(finding.category()).isEqualTo("CODE_WEAKNESS");
        assertThat(finding.title()).isEqualTo("SQL injection");
        assertThat(finding.filePath()).isEqualTo("src/Query.java");
    }
}
