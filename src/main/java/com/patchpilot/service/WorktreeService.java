package com.patchpilot.service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

import com.fasterxml.jackson.databind.JsonNode;
import com.patchpilot.PatchPilotProperties;
import com.patchpilot.PatchPilotProperties.Project;
import com.patchpilot.PilotException;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

@Service
public class WorktreeService {

    private final RestClient client;
    private final PatchPilotProperties properties;

    public WorktreeService(final RestClient client, final PatchPilotProperties properties) {
        this.client = client;
        this.properties = properties;
    }

    public String refreshBase(final Project project) throws IOException, InterruptedException {
        final String remote = git(project.workingDirectory(), "remote", "get-url", "origin").trim();
        final String expected = project.repository();
        if (!List.of("https://github.com/" + expected, "https://github.com/" + expected + ".git",
                "git@github.com:" + expected + ".git").contains(remote)) {
            throw new PilotException("Configured checkout origin does not match the approved GitHub repository.", 409);
        }
        git(project.workingDirectory(), "check-ref-format", "--branch", project.baseBranch());
        git(project.workingDirectory(), "fetch", "origin", "refs/heads/" + project.baseBranch());
        return git(project.workingDirectory(), "rev-parse", "FETCH_HEAD").trim();
    }

    public Project create(final Project project, final String id, final String branch, final String base)
            throws IOException, InterruptedException {
        final Path directory = Path.of("data", "worktrees", id).toAbsolutePath().normalize();
        Files.createDirectories(directory.getParent());
        git(project.workingDirectory(), "worktree", "add", "-b", branch, directory.toString(), base);
        return new Project(project.id(), project.name(), project.repository(), project.baseBranch(),
                project.adoOrganization(), project.adoProject(), directory.toString());
    }

    public void verifyPullRequest(final Project project, final String branch, final String url) {
        final String number = url.substring(url.lastIndexOf('/') + 1);
        final JsonNode pr = client.get().uri("https://api.github.com/repos/" + project.repository() + "/pulls/" + number)
                .headers(headers -> headers.setBearerAuth(properties.githubToken()))
                .retrieve().body(JsonNode.class);
        if (pr == null || !branch.equals(pr.path("head").path("ref").asText())
                || !project.repository().equals(pr.path("head").path("repo").path("full_name").asText())
                || !project.baseBranch().equals(pr.path("base").path("ref").asText())
                || !"open".equals(pr.path("state").asText())) {
            throw new PilotException("GitHub did not confirm an open PR for this implementation branch and base.", 502);
        }
    }

    private String git(final String directory, final String... arguments) throws IOException, InterruptedException {
        if (Thread.currentThread().isInterrupted()) {
            throw new InterruptedException("Git operation cancelled before launch.");
        }
        final var command = new java.util.ArrayList<>(List.of("git", "-C", directory));
        command.addAll(List.of(arguments));
        final Path output = Files.createTempFile("patchpilot-git-", ".txt");
        Process process = null;
        try {
            process = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(output.toFile()).start();
            if (!process.waitFor(120, TimeUnit.SECONDS)) {
                throw new PilotException("Git operation timed out; inspect the worktree before retrying.", 504);
            }
            if (process.exitValue() != 0) {
                throw new PilotException("Git operation failed. Verify checkout, remote, branch, and credentials.", 502);
            }
            return Files.readString(output, StandardCharsets.UTF_8);
        } finally {
            if (process != null && process.isAlive()) {
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
            }
            Files.deleteIfExists(output);
        }
    }
}
