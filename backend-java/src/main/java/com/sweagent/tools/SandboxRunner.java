package com.sweagent.tools;

import com.sweagent.config.AgentProperties;
import com.sweagent.domain.Enums.SandboxMode;
import com.sweagent.domain.Models.TestResult;
import com.sweagent.tools.ProcessRunner.ProcessResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Executes a target repository's test suite.
 *
 * <p>Two runners: a network-isolated, resource-capped Docker container, and a
 * plain host subprocess. The result always records which one actually ran, so a
 * silent fallback to the unisolated runner can never be mistaken for a sandbox.
 */
@Component
public class SandboxRunner {

    private static final Logger log = LoggerFactory.getLogger(SandboxRunner.class);

    private static final Pattern PYTEST_PASSED = Pattern.compile("(\\d+)\\s+passed");
    private static final Pattern PYTEST_FAILED = Pattern.compile("(\\d+)\\s+failed");
    private static final Pattern PYTEST_ERROR = Pattern.compile("(\\d+)\\s+error");
    private static final Pattern JEST_PASSED = Pattern.compile("(\\d+)\\s+passing|Tests:.*?(\\d+)\\s+passed");
    private static final Pattern JEST_FAILED = Pattern.compile("(\\d+)\\s+failing|Tests:.*?(\\d+)\\s+failed");
    private static final Pattern SUREFIRE = Pattern.compile(
            "Tests run:\\s*(\\d+),\\s*Failures:\\s*(\\d+),\\s*Errors:\\s*(\\d+)");

    private static final List<String> DOCKER_INFRA_ERRORS = List.of(
            "cannot connect to the docker daemon",
            "permission denied while trying to connect",
            "unable to find image",
            "error response from daemon",
            "is the docker daemon running"
    );

    private final AgentProperties properties;
    private final ProcessRunner processRunner;

    public SandboxRunner(AgentProperties properties, ProcessRunner processRunner) {
        this.properties = properties;
        this.processRunner = processRunner;
    }

    /**
     * Where a project's tests live: the framework, and the directory to run in.
     *
     * <p>{@code directory} is relative to the workspace root and may be empty.
     */
    public record Detection(String framework, Path directory) {
    }

    /**
     * Directories that commonly hold a sub-project in a monorepo. Checked in
     * order after the root, since a repository like IMAGIFY keeps its Node
     * project in Backend/ with nothing at the top level.
     */
    private static final List<String> SUBPROJECT_DIRS = List.of(
            "backend", "Backend", "server", "Server", "api", "Api", "API",
            "app", "App", "service", "Service", "src", "packages/backend"
    );

    /** Manifest files win over loose sources: a stray .py must not mask a Node project. */
    public String detectFramework(Path workspace) {
        return detect(workspace).framework();
    }

    /**
     * Detect the framework at the root, then in common sub-project directories.
     *
     * <p>Root-only detection silently misclassifies monorepos: with no top-level
     * manifest it fell through to pytest and ran the Python runner against a
     * Node project.
     */
    public Detection detect(Path workspace) {
        String rootFramework = frameworkIn(workspace);
        if (rootFramework != null) {
            return new Detection(rootFramework, workspace);
        }

        for (String candidate : SUBPROJECT_DIRS) {
            Path directory = workspace.resolve(candidate);
            if (!Files.isDirectory(directory)) {
                continue;
            }
            String framework = frameworkIn(directory);
            if (framework != null) {
                // Windows matches "backend" against a directory named "Backend".
                // That path is later used as the container working directory on
                // Linux, where the case must be exact or the run fails.
                Path actual = trueCasePath(directory);
                log.info("No manifest at the repository root; using the {} project in {}/",
                        framework, workspace.relativize(actual));
                return new Detection(framework, actual);
            }
        }

        // Nothing conclusive. pytest is the historical default, but say so.
        log.warn("No test manifest found at {} or in any known sub-project directory; "
                + "defaulting to pytest.", workspace);
        return new Detection("pytest", workspace);
    }

    /**
     * Resolve a path to its real on-disk spelling.
     *
     * <p>Necessary because a case-insensitive host filesystem happily resolves
     * {@code backend} to a directory actually named {@code Backend}, and that
     * name is later used verbatim inside a case-sensitive Linux container.
     */
    private static Path trueCasePath(Path path) {
        try {
            return path.toRealPath();
        } catch (Exception e) {
            return path;
        }
    }

    /** The framework declared by manifests in one directory, or null. */
    private String frameworkIn(Path directory) {
        if (Files.exists(directory.resolve("package.json"))) return "npm";
        if (Files.exists(directory.resolve("pom.xml"))) return "maven";
        if (Files.exists(directory.resolve("build.gradle"))
                || Files.exists(directory.resolve("build.gradle.kts"))) return "gradle";
        if (Files.exists(directory.resolve("pytest.ini"))
                || Files.exists(directory.resolve("pyproject.toml"))
                || Files.exists(directory.resolve("setup.cfg"))
                || Files.exists(directory.resolve("tox.ini"))) return "pytest";
        if (Files.isDirectory(directory.resolve("tests"))
                || Files.isDirectory(directory.resolve("test"))) return "pytest";
        return null;
    }

    public boolean dockerAvailable() {
        return processRunner.isOnPath("docker");
    }

    /**
     * Container networking.
     *
     * <p>Full isolation ({@code --network none}) is the safest sandbox, but it
     * also blocks {@code npm install} and {@code pip install} -- so on any repo
     * that does not vendor its dependencies, every run fails with something like
     * "vitest: not found". Which trade-off applies is a deployment decision, so
     * it is configuration rather than a silent default, and the choice is logged
     * and reported by /api/settings.
     */
    String networkMode(String framework) {
        if (properties.getSandbox().isAllowDependencyNetwork()) {
            return "bridge";
        }
        log.info("Sandbox network is disabled; {} dependencies must already be vendored "
                + "in the repository or the run will fail to resolve them.", framework);
        return "none";
    }

    /** The runner that will actually be used, after availability checks. */
    public SandboxMode effectiveMode() {
        boolean wantDocker = "docker".equalsIgnoreCase(properties.getSandbox().getMode());
        return (wantDocker && dockerAvailable()) ? SandboxMode.DOCKER : SandboxMode.LOCAL;
    }

    public TestResult runTests(Path workspace) {
        Detection detection = detect(workspace);
        String framework = detection.framework();
        // Tests run where the manifest is, not necessarily at the repo root.
        Path runDirectory = detection.directory();
        int timeout = properties.getSandbox().getTimeoutSeconds();

        boolean wantDocker = "docker".equalsIgnoreCase(properties.getSandbox().getMode());
        if (wantDocker && !dockerAvailable()) {
            log.warn("Sandbox mode is docker but the docker CLI was not found on PATH. "
                    + "Falling back to the local subprocess runner (NOT isolated).");
            wantDocker = false;
        }

        if (wantDocker) {
            TestResult dockerResult = runInDocker(workspace, runDirectory, framework, timeout);
            if (dockerResult != null) {
                return dockerResult;
            }
            log.warn("Docker execution could not start; falling back to the local runner.");
        }

        return runLocally(runDirectory, framework, timeout);
    }

    // ----------------------------------------------------------------- docker

    private TestResult runInDocker(Path workspace, Path runDirectory, String framework, int timeout) {
        String image = "npm".equals(framework)
                ? properties.getSandbox().getNodeImage()
                : properties.getSandbox().getPythonImage();

        // A Node project needs its dependencies before its test script can run.
        // "npm test" alone fails with "vitest: not found" on a fresh clone.
        String innerCommand = switch (framework) {
            case "npm" -> "(npm ci --silent || npm install --silent) && npm test --silent";
            case "maven" -> "mvn -q test";
            case "gradle" -> "gradle test";
            default -> "pip install --quiet --disable-pip-version-check pytest && python -m pytest -v";
        };

        // Mount the whole repo so relative imports still resolve, but work in
        // the sub-project that actually holds the manifest.
        String relative = workspace.toAbsolutePath().relativize(runDirectory.toAbsolutePath())
                .toString().replace('\\', '/');
        String workdir = relative.isEmpty() ? "/work" : "/work/" + relative;

        List<String> command = new ArrayList<>(List.of(
                "docker", "run", "--rm",
                "--network", networkMode(framework),
                "--memory", properties.getSandbox().getMemoryLimit(),
                "--cpus", String.valueOf(properties.getSandbox().getCpuLimit()),
                "--pids-limit", "256",
                "-v", workspace.toAbsolutePath() + ":/work",
                "-w", workdir,
                "-e", "PYTHONPATH=/work",
                "-e", "PYTHONDONTWRITEBYTECODE=1",
                image,
                "sh", "-lc", innerCommand
        ));

        log.info("Executing tests in Docker sandbox: image={} framework={}", image, framework);
        ProcessResult result = processRunner.run(workspace, command, Map.of(), timeout + 30L);

        if (result.timedOut()) {
            return timeoutResult(framework, SandboxMode.DOCKER, timeout);
        }

        // Distinguish "docker itself failed" from "the tests failed".
        if (result.exitCode() != 0) {
            String lowered = result.output().toLowerCase(Locale.ROOT);
            if (DOCKER_INFRA_ERRORS.stream().anyMatch(lowered::contains)) {
                log.error("Docker infrastructure error, not a test failure: {}",
                        result.output().substring(0, Math.min(300, result.output().length())));
                return null;
            }
        }

        return parse(framework, result.exitCode(), result.output(), SandboxMode.DOCKER);
    }

    // ------------------------------------------------------------------ local

    private TestResult runLocally(Path runDirectory, String framework, int timeout) {
        List<String> command = switch (framework) {
            // Same reasoning as the container path: a fresh clone has no node_modules.
            case "npm" -> List.of(shell(), shellFlag(),
                    "(npm ci --silent || npm install --silent) && npm test --silent");
            case "maven" -> List.of(shell(), shellFlag(), "mvn -q test");
            case "gradle" -> List.of(shell(), shellFlag(), "gradle test");
            default -> List.of(pythonExecutable(), "-m", "pytest", "-v");
        };

        log.info("Executing tests via LOCAL subprocess (not isolated) in {}: {}",
                runDirectory, String.join(" ", command));

        ProcessResult result = processRunner.run(runDirectory, command, Map.of(
                "PYTHONPATH", runDirectory.toAbsolutePath().toString(),
                "PYTHONDONTWRITEBYTECODE", "1"
        ), timeout);

        if (result.timedOut()) {
            return timeoutResult(framework, SandboxMode.LOCAL, timeout);
        }
        return parse(framework, result.exitCode(), result.output(), SandboxMode.LOCAL);
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    private static String shell() {
        return isWindows() ? "cmd.exe" : "sh";
    }

    private static String shellFlag() {
        return isWindows() ? "/c" : "-c";
    }

    private static String pythonExecutable() {
        return isWindows() ? "python" : "python3";
    }

    // ---------------------------------------------------------------- parsing

    private TestResult timeoutResult(String framework, SandboxMode mode, int timeout) {
        return new TestResult(framework, mode, false, 1, 0, 1,
                List.of("TimeoutError"),
                "Test run timed out after " + timeout + " seconds.",
                "Execution exceeded the sandbox timeout limit.");
    }

    /**
     * Markers for "the runner started but found nothing to run".
     *
     * <p>pytest exits 5 in this case, which is not a failing suite -- and
     * reporting it as one sends the debugger through three pointless repair
     * attempts against a defect that does not exist.
     */
    private static boolean isNoTestsCollected(String framework, int exitCode, String output) {
        String lowered = output.toLowerCase(Locale.ROOT);
        if ("pytest".equals(framework)) {
            return exitCode == 5
                    || lowered.contains("no tests ran")
                    || lowered.contains("collected 0 items");
        }
        if ("npm".equals(framework)) {
            return lowered.contains("no test files found")
                    || lowered.contains("no tests found")
                    || lowered.contains("0 total");
        }
        if ("maven".equals(framework) || "gradle".equals(framework)) {
            return lowered.contains("no tests to run") || lowered.contains("tests run: 0");
        }
        return false;
    }

    TestResult parse(String framework, int exitCode, String output, SandboxMode mode) {
        if (isNoTestsCollected(framework, exitCode, output)) {
            log.warn("The {} runner found no tests. Nothing was verified by this run.", framework);
            return new TestResult(framework, mode, false, 0, 0, 0, List.of(), output,
                    "No tests were found, so these changes are UNVERIFIED. "
                            + "This is not a test failure - the suite is empty.",
                    true);
        }

        boolean passed = exitCode == 0;
        int passedCount = 0;
        int failedCount = 0;
        List<String> failedNames = new ArrayList<>();

        switch (framework) {
            case "pytest" -> {
                passedCount = firstGroup(PYTEST_PASSED, output);
                failedCount = firstGroup(PYTEST_FAILED, output) + firstGroup(PYTEST_ERROR, output);
                for (String line : output.split("\n")) {
                    if (line.startsWith("FAILED ") || line.contains(" FAILED")) {
                        String name = line.contains("FAILED")
                                ? line.substring(line.indexOf("FAILED") + 6).strip()
                                : line.strip();
                        if (name.isEmpty()) {
                            name = line.strip();
                        }
                        if (!failedNames.contains(name)) {
                            failedNames.add(name);
                        }
                    }
                }
            }
            case "npm" -> {
                passedCount = anyGroup(JEST_PASSED, output);
                failedCount = anyGroup(JEST_FAILED, output);
            }
            case "maven", "gradle" -> {
                Matcher matcher = SUREFIRE.matcher(output);
                if (matcher.find()) {
                    int run = Integer.parseInt(matcher.group(1));
                    failedCount = Integer.parseInt(matcher.group(2)) + Integer.parseInt(matcher.group(3));
                    passedCount = Math.max(0, run - failedCount);
                }
            }
            default -> {
                // Unknown framework: exit code is the only signal.
            }
        }

        int total = passedCount + failedCount;
        if (total == 0) {
            total = 1;
            passedCount = passed ? 1 : 0;
            failedCount = passed ? 0 : 1;
        }

        return new TestResult(framework, mode, passed, total, passedCount, failedCount,
                failedNames, output, passed ? null : "Tests failed with errors.");
    }

    private static int firstGroup(Pattern pattern, String text) {
        Matcher matcher = pattern.matcher(text);
        return matcher.find() ? Integer.parseInt(matcher.group(1)) : 0;
    }

    private static int anyGroup(Pattern pattern, String text) {
        Matcher matcher = pattern.matcher(text);
        if (!matcher.find()) {
            return 0;
        }
        for (int group = 1; group <= matcher.groupCount(); group++) {
            if (matcher.group(group) != null) {
                return Integer.parseInt(matcher.group(group));
            }
        }
        return 0;
    }
}
