package com.patchpilot.integration;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import com.fasterxml.jackson.databind.JsonNode;
import com.patchpilot.PatchPilotProperties;
import com.patchpilot.PatchPilotProperties.Project;
import com.patchpilot.PilotException;
import com.patchpilot.domain.Models.Finding;
import com.patchpilot.domain.Models.Scan;
import com.patchpilot.domain.Models.SourceResult;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

@Component
public class GitHubGateway {

    private static final List<String> SOURCES = List.of("DEPENDABOT", "CODE_SCANNING");
    private final RestClient client;
    private final PatchPilotProperties properties;

    public GitHubGateway(final RestClient client, final PatchPilotProperties properties) {
        this.client = client;
        this.properties = properties;
    }

    public Scan collect(final List<String> projectIds) {
        requireToken();
        final List<Finding> findings = new ArrayList<>();
        final List<SourceResult> results = new ArrayList<>();
        for (String id : projectIds) {
            final Project project = properties.project(id);
            for (String source : SOURCES) {
                collectSource(project, source, findings, results);
            }
        }
        return new Scan(List.copyOf(findings), List.copyOf(results));
    }

    private void collectSource(final Project project, final String source, final List<Finding> findings,
                               final List<SourceResult> results) {
        final int start = findings.size();
        try {
            for (int page = 1; page <= 1000; page++) {
                if (Thread.currentThread().isInterrupted()) {
                    throw new PilotException("Collection cancelled.", 409);
                }
                final JsonNode alerts = request(project, source, "?state=open&per_page=100&page=" + page);
                if (!alerts.isArray()) {
                    throw new PilotException("GitHub returned an invalid alert response.", 502);
                }
                for (JsonNode alert : alerts) {
                    findings.add(normalize(project.id(), source, alert));
                }
                if (alerts.size() < 100) {
                    results.add(new SourceResult(project.id(), source, "SUCCESS", findings.size() - start, null));
                    return;
                }
            }
            results.add(new SourceResult(project.id(), source, "PARTIAL", findings.size() - start,
                    "Collection page limit reached; narrow the configured repository scope."));
        } catch (RestClientResponseException exception) {
            final String state = exception.getStatusCode().value() == 403 ? "ACCESS_DENIED" : "UNAVAILABLE";
            results.add(new SourceResult(project.id(), source, state,
                    findings.size() == start ? null : findings.size() - start,
                    "GitHub source request failed (HTTP " + exception.getStatusCode().value() + ")."));
        } catch (RestClientException exception) {
            results.add(new SourceResult(project.id(), source, "UNAVAILABLE",
                    findings.size() == start ? null : findings.size() - start,
                    "GitHub could not be reached. Check connectivity and retry collection."));
        }
    }

    public void requireOpen(final Finding finding) {
        requireToken();
        final JsonNode alert = request(properties.project(finding.projectId()), finding.source(), "/" + finding.alertNumber());
        if (!"open".equals(alert.path("state").asText())) {
            throw new PilotException("Selected findings changed at GitHub. Run a fresh collection.", 409);
        }
    }

    private JsonNode request(final Project project, final String source, final String suffix) {
        final String path = source.equals("DEPENDABOT") ? "dependabot" : "code-scanning";
        final JsonNode body = client.get()
                .uri("https://api.github.com/repos/" + project.repository() + "/" + path + "/alerts" + suffix)
                .headers(headers -> headers.setBearerAuth(properties.githubToken()))
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .retrieve().body(JsonNode.class);
        if (body == null) {
            throw new PilotException("GitHub returned an empty response.", 502);
        }
        return body;
    }

    public static Finding normalize(final String projectId, final String source, final JsonNode alert) {
        final boolean dependency = source.equals("DEPENDABOT");
        final JsonNode rule = alert.path("rule");
        final JsonNode advisory = alert.path("security_advisory");
        final String rawSeverity = dependency ? advisory.path("severity").asText()
                : rule.path("security_severity_level").asText();
        final String severity = switch (rawSeverity.toUpperCase(Locale.ROOT)) {
            case "CRITICAL", "HIGH", "MEDIUM", "LOW" -> rawSeverity.toUpperCase(Locale.ROOT);
            default -> "UNKNOWN";
        };
        return new Finding(UUID.randomUUID().toString(), projectId, source, alert.path("number").asLong(),
                dependency ? advisory.path("summary").asText() : rule.path("description").asText(),
                severity, dependency ? "DEPENDENCY_VULNERABILITY" : "CODE_WEAKNESS",
                alert.path("html_url").asText(), dependency ? advisory.path("description").asText()
                        : alert.path("most_recent_instance").path("message").path("text").asText(),
                alert.path("dependency").path("package").path("name").asText(""),
                dependency ? alert.path("dependency").path("manifest_path").asText("")
                        : alert.path("most_recent_instance").path("location").path("path").asText(""));
    }

    private void requireToken() {
        if (properties.githubToken() == null || properties.githubToken().isBlank()) {
            throw new PilotException("Set GITHUB_TOKEN before collecting or refreshing alerts.", 503);
        }
    }
}
