package com.patchpilot.integration;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.patchpilot.PatchPilotProperties;
import com.patchpilot.PatchPilotProperties.Project;
import com.patchpilot.PilotException;
import com.patchpilot.domain.Models.Operation;
import org.springframework.stereotype.Component;

@Component
public class AgentRunner {

    private static final long MAX_OUTPUT_BYTES = 2_000_000;
    private final PatchPilotProperties properties;
    private final ObjectMapper mapper;

    public AgentRunner(final PatchPilotProperties properties, final ObjectMapper mapper) {
        this.properties = properties;
        this.mapper = mapper;
    }

    public JsonNode run(final String prompt, final Project project, final Operation operation)
            throws IOException, InterruptedException {
        if (Thread.currentThread().isInterrupted()) {
            throw new InterruptedException("Agent operation cancelled before launch.");
        }
        requireAvailable(operation);
        final Path executable = executable();
        final Path directory = Path.of(project.workingDirectory()).toAbsolutePath().normalize();
        if (!Files.isDirectory(directory)) {
            throw new PilotException("Configured project working directory does not exist.", 503);
        }
        final List<String> tools = switch (operation) {
            case PREVIEW -> List.of();
            case PLAN -> properties.agent().planningTools();
            case IMPLEMENT -> properties.agent().implementationTools();
            default -> throw new PilotException("Unsupported agent operation.", 400);
        };
        if (operation != Operation.PREVIEW && tools.isEmpty()) {
            throw new PilotException("Agent tool permissions for this operation are not configured. No agent was started.", 503);
        }
        final List<String> command = command(executable, tools);
        if (operation == Operation.IMPLEMENT && properties.agent().implementationAgent() != null
                && !properties.agent().implementationAgent().isBlank()) {
            command.add("--agent=" + properties.agent().implementationAgent());
        }
        if (properties.agent().pluginDirectory() != null && !properties.agent().pluginDirectory().isBlank()) {
            command.add("--plugin-dir=" + properties.agent().pluginDirectory());
        }
        final Path output = Files.createTempFile("patchpilot-agent-", ".txt");
        final Path errors = Files.createTempFile("patchpilot-agent-error-", ".txt");
        Process process = null;
        try {
            process = new ProcessBuilder(command).directory(directory.toFile())
                    .redirectOutput(output.toFile()).redirectError(errors.toFile()).start();
            try (var input = process.outputWriter(StandardCharsets.UTF_8)) {
                input.write(prompt);
                input.write("\n");
            }
            final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(properties.agent().timeoutSeconds());
            while (!process.waitFor(200, TimeUnit.MILLISECONDS)) {
                if (Files.size(output) > MAX_OUTPUT_BYTES || Files.size(errors) > MAX_OUTPUT_BYTES) {
                    throw new PilotException("Agent output exceeded the permitted size.", 502);
                }
                if (System.nanoTime() >= deadline) {
                    throw new PilotException("Agent timed out. Check external effects before retrying.", 504);
                }
            }
            if (process.exitValue() != 0) {
                throw new PilotException("Agent execution failed. Verify CLI authentication and configured tool permissions.", 502);
            }
            if (Files.size(output) > MAX_OUTPUT_BYTES) {
                throw new PilotException("Agent output exceeded the permitted size.", 502);
            }
            final JsonNode result = parse(Files.readString(output, StandardCharsets.UTF_8));
            if (Thread.currentThread().isInterrupted()) {
                throw new InterruptedException("Agent operation cancelled.");
            }
            return result;
        } finally {
            if (process != null) {
                terminate(process);
            }
            Files.deleteIfExists(output);
            Files.deleteIfExists(errors);
        }
    }

    public Path executable() {
        final String value = properties.agent().executable();
        if (value == null || value.isBlank()) {
            throw new PilotException("Set PATCHPILOT_COPILOT to the native Copilot executable.", 503);
        }
        final Path executable = Path.of(value).toAbsolutePath().normalize();
        final String name = executable.getFileName().toString();
        if (!Files.isRegularFile(executable) || name.endsWith(".cmd") || name.endsWith(".bat")
                || name.endsWith(".ps1")) {
            throw new PilotException("Configure a native executable, not a shell script or launcher.", 503);
        }
        return executable;
    }

    public void requireAvailable(final Operation operation) {
        executable();
        if (operation == Operation.PLAN && properties.agent().planningTools().isEmpty()
                || operation == Operation.IMPLEMENT && properties.agent().implementationTools().isEmpty()) {
            throw new PilotException("Configure the operation's agent tool allowlist before starting.", 503);
        }
    }

    static List<String> command(final Path executable, final List<String> tools) {
        final List<String> command = new ArrayList<>(List.of(executable.toString(), "--silent", "--no-ask-user",
                "--no-color", "--no-auto-update", "--disable-builtin-mcps", "--no-custom-instructions"));
        if (tools.isEmpty()) {
            command.add("--available-tools=");
        } else {
            tools.forEach(tool -> command.add("--allow-tool=" + tool));
        }
        return command;
    }

    public JsonNode parse(final String output) {
        try {
            final JsonNode result = mapper.reader().with(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .readTree(output);
            if (result == null || !result.isObject()) {
                throw new PilotException("Agent must return a single JSON object.", 502);
            }
            return result;
        } catch (JsonProcessingException exception) {
            throw new PilotException("Agent returned invalid JSON; no result was accepted.", 502);
        }
    }

    private static void terminate(final Process process) {
        process.toHandle().descendants().forEach(handle -> {
            if (handle.isAlive()) {
                handle.destroyForcibly();
            }
        });
        if (process.isAlive()) {
            process.destroyForcibly();
        }
    }
}
