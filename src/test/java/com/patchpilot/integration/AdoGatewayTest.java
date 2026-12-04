package com.patchpilot.integration;

import java.util.List;

import com.patchpilot.PatchPilotProperties;
import com.patchpilot.PatchPilotProperties.Project;
import com.patchpilot.domain.Models.ProposedStory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class AdoGatewayTest {

    private MockRestServiceServer server;
    private AdoGateway gateway;
    private static final String BASE = "https://dev.azure.com/example/Crew%20Scheduling";
    private final ProposedStory draft = new ProposedStory("abc-123", "admin", List.of("f-1"),
            "Upgrade library", "<script>unsafe</script>", List.of("Required checks pass"));

    @BeforeEach
    void setUp() {
        final RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        gateway = new AdoGateway(builder.build(), new PatchPilotProperties("", "test-token", null,
                List.of(new Project("admin", "Admin", "example/admin", "main",
                        "example", "Crew Scheduling", "C:\\checkout"))));
    }

    @Test
    @DisplayName("Previously created external story is reconciled instead of recreated")
    void shouldFindPreviouslyCreatedStory() {
        server.expect(requestTo(BASE + "/_apis/wit/wiql?api-version=7.1"))
                .andExpect(method(HttpMethod.POST)).andRespond(withSuccess("""
                        {"workItems":[{"id":123}]}
                        """, MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE + "/_apis/wit/workitems/123?api-version=7.1"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"id\":123,\"rev\":2}", MediaType.APPLICATION_JSON));

        final var story = gateway.createOrFind(draft);

        assertThat(story.adoId()).isEqualTo(123);
        assertThat(story.adoRevision()).isEqualTo(2);
        assertThat(story.correlationId()).isEqualTo("PatchPilot-abc-123");
        assertThat(story.adoUrl()).endsWith("/_workitems/edit/123");
        server.verify();
    }

    @Test
    @DisplayName("New stories escape agent-provided HTML and persist correlation marker")
    void shouldEscapeStoryContentAndTagCreation() {
        server.expect(requestTo(BASE + "/_apis/wit/wiql?api-version=7.1"))
                .andRespond(withSuccess("{\"workItems\":[]}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE + "/_apis/wit/workitems/$User%20Story?api-version=7.1"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("&lt;script&gt;")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("PatchPilot-abc-123")))
                .andRespond(withSuccess("{\"id\":456,\"rev\":1}", MediaType.APPLICATION_JSON));

        assertThat(gateway.createOrFind(draft).adoId()).isEqualTo(456);
        server.verify();
    }
}
