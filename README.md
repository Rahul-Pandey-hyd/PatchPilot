# PatchPilot

A single Spring Boot application with Spring MVC and Thymeleaf pages for collecting GitHub security alerts, approving Azure DevOps User Stories, and starting agent-assisted remediation. No Angular, Node frontend build, message broker, or separate worker service.

## Run locally

Prerequisites: JDK 21 or later and Maven 3.9+. Repository toolchains remain specific to each target repository.

```powershell
mvn test
mvn spring-boot:run
```

Open `http://127.0.0.1:8080`. The initial console is intentionally empty and makes no external calls on startup.

For a packaged application:

```powershell
mvn package
java -jar .\target\patchpilot-0.1.0-SNAPSHOT.jar
```

Stop with Ctrl+C. Run from the same directory each time: persistent state is stored relative to that directory in `data`. Do not run multiple instances against the same database.

## Configure projects and integrations

Copy `application-example.yaml` to `config\application.yaml` and replace its example project configuration. Spring Boot automatically loads that external configuration. One configured project maps to one GitHub repository and one ADO project; configure multiple entries to manage multiple repositories. Repository and project IDs must be unique.

Set credentials in the process environment or your approved secret-injection mechanism:

- `GITHUB_TOKEN`: repository metadata, Dependabot/code-scanning alert read, PR read, and any write access explicitly needed by the separately configured agent. Alert access depends on organization policy and enabled GitHub security products.
- `AZURE_DEVOPS_PAT`: minimum required ADO work-item read/write access. This local pilot uses PAT authentication, not enterprise Entra integration.
- `PATCHPILOT_COPILOT`: absolute path to the native `copilot.exe` on Windows, or native Copilot executable on another supported host. `.cmd`, `.bat`, and PowerShell launchers are rejected.
- `PATCHPILOT_AGENT`: optional installed custom agent name, such as a supported Maverick agent, for implementation only.
- `PATCHPILOT_PLUGIN`: optional directory of an already-installed trusted Copilot plugin.

Authenticate the Copilot CLI separately before starting PatchPilot. The configured executable must support piped non-interactive prompts, `--silent`, `--no-ask-user`, and the permission switches shown in `AgentRunner`. The inspected Maverick `mav` CLI provides configuration and lifecycle commands, not a generic task executor, so PatchPilot invokes the Copilot runtime directly. Existing Maverick agents/skills can be loaded through the configured trusted plugin and custom agent.

Tool access is controlled only through server configuration:

- Story drafting always has no tools and consumes only backend-collected evidence.
- Planning requires a configured read-only `planning-tools` allowlist. It receives ADO story fields and is instructed to inspect repository standards without editing.
- Implementation requires an explicit `implementation-tools` allowlist, and always follows a separate UI approval.
- Configure permission rules using your installed CLI's `copilot help permissions`; do not use global permission bypasses. This application does not grant blanket tool access.
- Built-in MCP servers and automatic repository instructions are disabled in the direct CLI invocation. A trusted plugin may supply additional capabilities; inspect its permissions before enabling it. The implementation prompt requires the agent to read and follow repository standards.
- Model/provider selection follows the authenticated CLI configuration. PatchPilot does not select or override a model.

The sample deliberately grants no tools. Integrations are not considered proven merely because a path or credential is configured.

## User flow

1. Select projects and collect open Dependabot/code-scanning alerts. Pagination is followed, with explicit per-source completeness and permission failures.
2. Select findings, optionally filter by severity, and request a story preview. The agent must return structured JSON with exactly the selected finding membership.
3. Review proposed story content and approve selected stories. The backend creates ADO User Stories with correlation tags for reconciliation.
4. Open a created story's implementation-plan job. The backend refreshes its ADO revision, fetches the configured Git base, and records the plan.
5. Review and approve the exact plan. If the story or base changed, generate a fresh plan instead.
6. The backend creates a feature branch and separate Git worktree under `data\worktrees`. The configured agent performs the approved changes/checks/reviews and opens a PR.
7. The backend verifies that the returned PR is open in the configured repository and targets the expected branch/base. It does not merge, deploy, accept stories, or dismiss alerts.

The agent is responsible for executing the required build/test/review commands. This pilot does not independently prove their reported results or implement a second CI engine; configure GitHub branch protection and required checks independently. A completed implementation job is not verified alert resolution.

Collection, ADO operations, and implementation only happen after their respective forms are submitted. No agent runs or external writes have been performed as part of application setup.

## MVC routes

This implementation intentionally uses server-rendered forms rather than the earlier proposed JSON API. GET is used only to render navigable pages and static resources. Every action is POST with Spring Security CSRF protection.

| Method | Route | Purpose |
|---|---|---|
| GET | `/` | Projects, recent jobs, and created stories. |
| GET | `/jobs/{id}` | Job status and structured results; refreshes while active. |
| POST | `/scans` | Queue collection for selected configured projects. |
| POST | `/stories/preview` | Queue a preview for selected scan finding IDs. |
| POST | `/stories/create` | Approve a draft revision and create selected stories. |
| POST | `/implementations/plan` | Read the story and prepare a plan. |
| POST | `/implementations/approve` | Approve the stored plan and queue implementation. |
| POST | `/jobs/{id}/cancel` | Request cancellation. |

Submission IDs generated in forms deduplicate repeated submissions; changed payloads with the same ID are rejected. Job history and story lists show the latest 200 records. This is a local pilot, not the complete previous REST request/response contract.

## State and recovery

- Embedded HSQLDB persists typed JSON documents; SQL parameters are bound, not concatenated.
- One background executor runs one job at a time with a bounded 20-job queue.
- Restarted, unfinished jobs are marked `NEEDS_RECONCILIATION`; execution is not silently resumed.
- Story claims are keyed by configured project, alert source, and alert number, not ephemeral scan IDs. They prevent new previews/scans from creating duplicate stories for the same alert.
- ADO creation first searches for the stable draft-story correlation tag. Resubmitting the same approved draft with a new submission ID can reconcile an uncertain create. Successful stories appear on the home page even if another story in the same batch failed.
- A changed finding state blocks story creation. A changed ADO revision or Git base blocks execution.
- Implementation attempts reserve a persistent story claim. A second attempt is deliberately blocked, including after failure, until an operator reconciles existing branches, worktrees, and PRs. There is no automated claim-reset UI in this pilot.
- Cancellation is best effort. It signals the tracked task and terminates tracked agent/Git processes where possible. It does not undo external changes, and uncertain write outcomes require reconciliation.
- Worktrees are retained for inspection; remove a specific worktree with `git worktree remove <exact-path>` only after checking its branch/PR and preserving needed changes. Never recursively delete the whole data directory.

Back up the `data` directory only while the application is stopped or using a database-supported backup procedure. Restrict its filesystem permissions: findings, plans, and story content may contain sensitive repository information.

## Safety and limitations

This is a **single-user, loopback-only pilot**. Requests from non-loopback hosts/addresses are rejected even if the bind address is overridden. Spring Security CSRF, same-site session cookies, escaped Thymeleaf output, and a restrictive Content Security Policy protect the browser interface.

There is no enterprise sign-in or per-project authorization yet. Local approvals identify the local operator implicitly, not an enterprise identity. Do not expose this service through a reverse proxy, tunnel, or shared network interface.

Agent permissions are not an OS sandbox, and a Git worktree is not code-execution isolation. Run only trusted repositories on a dedicated, low-privilege automation host. Authorized build scripts and agent tools can access the host identity and its credentials. Production/shared execution requires stronger isolation, enterprise authentication, secrets handling, retention, and audit controls.

Agent stdout must be a single JSON object; prose, Markdown fences, omitted findings, duplicate membership, and invalid PR URLs fail explicitly. Agent output is size-limited, execution has a timeout, and temporary stdout/stderr files are deleted. Do not place secrets in prompts or repository instructions.

No live GitHub/ADO/Copilot end-to-end run is included in local tests. Tests use mocked external HTTP responses and exercise MVC rendering/validation, CSRF, host checks, job lifecycle, pagination, output contracts, and ADO reconciliation. They do not substitute H2 for a production database.

## Technology choices

Spring Boot 3.5.8 manages Spring MVC, Thymeleaf, Spring Security, Jakarta Validation, JDBC, Jackson, JUnit 5, Mockito, and AssertJ versions. Java targets release 21. Embedded HSQLDB is used only for this standalone application's local persistence; Maven's Boot BOM manages its version. No existing application or dependency BOM was modified.

Before enterprise rollout, review the supported framework baseline and approved dependency versions. The initial local repository has no GitHub remote, so no remote base pull, push, or application PR has been performed.
