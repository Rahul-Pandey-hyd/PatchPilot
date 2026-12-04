package com.patchpilot.integration;

import java.net.URI;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;
import com.patchpilot.PatchPilotProperties;
import com.patchpilot.PatchPilotProperties.Project;
import com.patchpilot.PilotException;
import com.patchpilot.domain.Models.ProposedStory;
import com.patchpilot.domain.Models.Story;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.HtmlUtils;
import org.springframework.web.util.UriComponentsBuilder;

@Component
public class AdoGateway {

    private final RestClient client;
    private final PatchPilotProperties properties;

    public AdoGateway(final RestClient client, final PatchPilotProperties properties) {
        this.client = client;
        this.properties = properties;
    }

    public Story createOrFind(final ProposedStory draft) {
        final Project project = properties.project(draft.projectId());
        final String marker = "PatchPilot-" + draft.id();
        final JsonNode existing = request(project).post().uri(uri(project, "/_apis/wit/wiql"))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("query", "SELECT [System.Id] FROM WorkItems WHERE [System.TeamProject] = @project "
                        + "AND [System.Tags] CONTAINS '" + marker + "'"))
                .retrieve().body(JsonNode.class);
        if (existing == null || !existing.path("workItems").isArray()) {
            throw new PilotException("ADO reconciliation returned an invalid response.", 502);
        }
        if (existing.path("workItems").size() > 1) {
            throw new PilotException("Multiple ADO stories match this operation. Manual reconciliation required.", 409);
        }
        final JsonNode item;
        if (existing.path("workItems").size() == 1) {
            final long id = existing.path("workItems").get(0).path("id").asLong();
            item = read(project, id);
        } else {
            final List<Map<String, Object>> patch = List.of(
                    field("System.Title", draft.title()),
                    field("System.Description", html(draft.description())),
                    field("Microsoft.VSTS.Common.AcceptanceCriteria", html(String.join("\n", draft.acceptanceCriteria()))),
                    field("System.Tags", marker));
            item = request(project).post().uri(uri(project, "/_apis/wit/workitems/$User Story"))
                    .contentType(MediaType.valueOf("application/json-patch+json"))
                    .body(patch).retrieve().body(JsonNode.class);
        }
        if (item == null || item.path("id").asLong() < 1) {
            throw new PilotException("ADO story outcome could not be verified.", 502);
        }
        final long id = item.path("id").asLong();
        return new Story(draft.id(), draft.projectId(), draft.findingIds(), draft.title(), id,
                item.path("rev").asInt(), browserUri(project, id).toString(), marker);
    }

    public void requireRevision(final Story story, final int revision) {
        final JsonNode current = read(properties.project(story.projectId()), story.adoId());
        if (current == null || current.path("rev").asInt() != revision) {
            throw new PilotException("ADO story changed. Create a fresh plan from the current revision.", 409);
        }
    }

    public Story refresh(final Story story) {
        final JsonNode current = read(properties.project(story.projectId()), story.adoId());
        if (current == null) {
            throw new PilotException("ADO story could not be read.", 502);
        }

        return new Story(story.id(), story.projectId(), story.findingIds(),
                current.path("fields").path("System.Title").asText(), story.adoId(),
                current.path("rev").asInt(), story.adoUrl(), story.correlationId());
    }

    public JsonNode evidence(final Story story) {
        final JsonNode item = read(properties.project(story.projectId()), story.adoId());
        if (item == null || item.path("rev").asInt() != story.adoRevision()) {
            throw new PilotException("ADO story changed while preparing evidence. Generate a fresh plan.", 409);
        }
        return item.path("fields");
    }

    private JsonNode read(final Project project, final long id) {
        return request(project).get().uri(uri(project, "/_apis/wit/workitems/" + id))
                .retrieve().body(JsonNode.class);
    }

    private RestClient request(final Project project) {
        if (properties.adoToken() == null || properties.adoToken().isBlank()) {
            throw new PilotException("Set AZURE_DEVOPS_PAT before accessing ADO stories.", 503);
        }
        return client.mutate().defaultHeaders(headers -> headers.setBasicAuth("", properties.adoToken())).build();
    }

    private static URI uri(final Project project, final String path) {
        return UriComponentsBuilder.fromUriString("https://dev.azure.com")
                .pathSegment(project.adoOrganization(), project.adoProject()).path(path)
                .queryParam("api-version", "7.1").build().encode().toUri();
    }

    private static URI browserUri(final Project project, final long id) {
        return UriComponentsBuilder.fromUriString("https://dev.azure.com")
                .pathSegment(project.adoOrganization(), project.adoProject(), "_workitems", "edit", Long.toString(id))
                .build().encode().toUri();
    }

    private static Map<String, Object> field(final String name, final String value) {
        return Map.of("op", "add", "path", "/fields/" + name, "value", value);
    }

    private static String html(final String text) {
        return "<p>" + HtmlUtils.htmlEscape(text).replace("\n", "<br>") + "</p>";
    }
}
