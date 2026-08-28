package com.sweagent.tools;

import com.sweagent.config.AgentProperties;
import com.sweagent.domain.Enums.SandboxMode;
import com.sweagent.domain.Models.CodeSymbol;
import com.sweagent.domain.Models.TestResult;
import com.sweagent.tools.PatchTools.PatchOutcome;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ToolsTest {

    @TempDir
    Path tempDir;

    private FileTools fileTools;
    private PatchTools patchTools;
    private CodeIntelligence codeIntelligence;
    private SandboxRunner sandboxRunner;

    @BeforeEach
    void setUp() {
        fileTools = new FileTools();
        patchTools = new PatchTools(fileTools);
        codeIntelligence = new CodeIntelligence(fileTools);
        sandboxRunner = new SandboxRunner(new AgentProperties(), new ProcessRunner());
    }

    private String workspace() {
        return tempDir.toString();
    }

    // ------------------------------------------------------------- file tools

    @Test
    void listsAndReadsWorkspaceFiles() {
        fileTools.writeFileSafe(workspace(), "src/main.py", "def main():\n    print('hello')");

        assertThat(fileTools.listFilesRecursive(workspace())).contains("src/main.py");
        assertThat(fileTools.readFileSafe(workspace(), "src/main.py")).contains("def main():");

        List<Map<String, Object>> hits = fileTools.searchText(workspace(), "hello", null);
        assertThat(hits).hasSize(1);
        assertThat(hits.get(0)).containsEntry("file", "src/main.py");
    }

    @Test
    @DisplayName("a full read is byte-exact, including the trailing newline")
    void readPreservesFileExactly() {
        String original = "line one\n\nline three\n";
        fileTools.writeFileSafe(workspace(), "exact.txt", original);

        // Patches are written back from this string, so anything lost here
        // silently reformats the file and pollutes the diff.
        assertThat(fileTools.readFileSafe(workspace(), "exact.txt")).isEqualTo(original);
    }

    @Test
    @DisplayName("path traversal is refused on both read and write")
    void blocksPathTraversal() {
        assertThatThrownBy(() -> fileTools.readFileSafe(workspace(), "../../../etc/passwd"))
                .isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> fileTools.writeFileSafe(workspace(), "../escaped.txt", "nope"))
                .isInstanceOf(SecurityException.class);
    }

    @Test
    void ignoresBuildArtefactsWhenListing() {
        fileTools.writeFileSafe(workspace(), "src/app.py", "x = 1");
        fileTools.writeFileSafe(workspace(), "node_modules/pkg/index.js", "module.exports = {}");
        fileTools.writeFileSafe(workspace(), "__pycache__/app.pyc", "binary");

        assertThat(fileTools.listFilesRecursive(workspace()))
                .containsExactly("src/app.py");
    }

    // ------------------------------------------------------------ patch tools

    @Test
    void appliesExactSnippetReplacement() {
        fileTools.writeFileSafe(workspace(), "config.py", "line1\nold_value\nline3");

        PatchOutcome outcome = patchTools.applySurgicalPatch(
                workspace(), "config.py", "old_value", "new_value", false);

        assertThat(outcome.success()).isTrue();
        String updated = fileTools.readFileSafe(workspace(), "config.py");
        assertThat(updated).contains("new_value").doesNotContain("old_value");
    }

    @Test
    @DisplayName("a non-matching snippet must never clobber the file")
    void refusesFullRewriteByDefault() {
        String original = "line1\nline2\nline3";
        fileTools.writeFileSafe(workspace(), "small.py", original);

        PatchOutcome outcome = patchTools.applySurgicalPatch(
                workspace(), "small.py", "does_not_exist", "totally different content", false);

        assertThat(outcome.success()).isFalse();
        assertThat(outcome.message()).contains("refusing to rewrite");
        assertThat(fileTools.readFileSafe(workspace(), "small.py")).isEqualTo(original);
    }

    @Test
    void allowsFullRewriteWhenOptedIn() {
        fileTools.writeFileSafe(workspace(), "small.py", "line1\nline2");

        PatchOutcome outcome = patchTools.applySurgicalPatch(
                workspace(), "small.py", "no_match", "replaced", true);

        assertThat(outcome.success()).isTrue();
        assertThat(fileTools.readFileSafe(workspace(), "small.py")).isEqualTo("replaced");
    }

    @Test
    void matchesSnippetsIgnoringIndentation() {
        fileTools.writeFileSafe(workspace(), "svc.py", "class A:\n        def run(self):\n            return 1\n");

        PatchOutcome outcome = patchTools.applySurgicalPatch(
                workspace(), "svc.py", "def run(self):\nreturn 1", "def run(self):\n        return 2", false);

        assertThat(outcome.success()).isTrue();
        assertThat(fileTools.readFileSafe(workspace(), "svc.py")).contains("return 2");
    }

    @Test
    @DisplayName("a snippet spanning a blank line still matches")
    void matchesSnippetsContainingBlankLines() {
        // Exactly the shape of sample-target-repo/src/auth/jwt.py: a commented
        // block, a whitespace-only line, then the return. Filtering blanks from
        // the pattern but not the file used to misalign the window and reject
        // every patch of this shape.
        fileTools.writeFileSafe(workspace(), "jwt.py", """
                    payload = json.loads(decode(p_b64))

                    # BUG: Expired tokens are NOT validated here!
                    # Missing:
                    # if 'exp' in payload:
                    #     raise TokenExpiredError('expired')
                       \s
                    return payload
                """);

        PatchOutcome outcome = patchTools.applySurgicalPatch(workspace(), "jwt.py",
                """
                # BUG: Expired tokens are NOT validated here!
                # Missing:
                # if 'exp' in payload:
                #     raise TokenExpiredError('expired')

                return payload""",
                """
                    if 'exp' in payload and time.time() > payload['exp']:
                        raise TokenExpiredError('Token has expired')
                    return payload""",
                false);

        assertThat(outcome.success()).isTrue();

        String updated = fileTools.readFileSafe(workspace(), "jwt.py");
        assertThat(updated).contains("raise TokenExpiredError('Token has expired')");
        assertThat(updated).doesNotContain("BUG: Expired tokens are NOT validated");
        // The line before the match must survive untouched.
        assertThat(updated).contains("payload = json.loads(decode(p_b64))");
    }

    @Test
    @DisplayName("the replaced span covers the blank lines inside the match")
    void blankLinesInsideAMatchAreConsumed() {
        fileTools.writeFileSafe(workspace(), "m.py", "start\nalpha\n\nbeta\nend\n");

        PatchOutcome outcome = patchTools.applySurgicalPatch(
                workspace(), "m.py", "alpha\nbeta", "replaced", false);

        assertThat(outcome.success()).isTrue();
        // The blank between alpha and beta was part of the span, not left behind.
        assertThat(fileTools.readFileSafe(workspace(), "m.py"))
                .isEqualTo("start\nreplaced\nend\n");
    }

    @Test
    void createsFileWhenTargetIsAbsent() {
        PatchOutcome outcome = patchTools.applySurgicalPatch(
                workspace(), "tests/test_new.py", "", "def test_x():\n    assert True", false);

        assertThat(outcome.success()).isTrue();
        assertThat(fileTools.exists(workspace(), "tests/test_new.py")).isTrue();
    }

    @Test
    void rendersUnifiedDiff() {
        String diff = patchTools.generateUnifiedDiff(
                Map.of("a.py", "old\n"), Map.of("a.py", "new\n"));

        assertThat(diff).contains("--- a/a.py").contains("+++ b/a.py")
                .contains("-old").contains("+new");
    }

    // ------------------------------------------------------ code intelligence

    @Test
    void extractsPythonSymbols() {
        fileTools.writeFileSafe(workspace(), "auth.py", """
                class AuthHandler:
                    def login(self, user):
                        pass

                async def verify_session(token):
                    return True
                """);

        List<String> names = codeIntelligence.extractSymbols(workspace())
                .stream().map(CodeSymbol::name).toList();

        assertThat(names).contains("AuthHandler", "login", "verify_session");
    }

    @Test
    void extractsJavaSymbols() {
        fileTools.writeFileSafe(workspace(), "Service.java", """
                package com.example;

                public class TokenService {
                    public boolean verifyToken(String token) {
                        return true;
                    }
                }
                """);

        List<String> names = codeIntelligence.extractSymbols(workspace())
                .stream().map(CodeSymbol::name).toList();

        assertThat(names).contains("TokenService", "verifyToken");
    }

    @Test
    void extractsTypeScriptSymbols() {
        fileTools.writeFileSafe(workspace(), "api.ts", """
                export interface User { id: string }
                export class ApiClient {}
                export function fetchUser(id: string) { return null; }
                """);

        List<String> names = codeIntelligence.extractSymbols(workspace())
                .stream().map(CodeSymbol::name).toList();

        assertThat(names).contains("User", "ApiClient", "fetchUser");
    }

    @Test
    @DisplayName("a file defining the symbol outranks one merely mentioning it")
    void ranksSymbolDefinitionsHighest() {
        fileTools.writeFileSafe(workspace(), "unrelated.py", "def helper():\n    return 1\n");
        fileTools.writeFileSafe(workspace(), "core/service.py", "def verify_token(token):\n    return True\n");

        List<String> ranked = codeIntelligence.findRelevantFiles(workspace(), List.of("verify_token"));

        assertThat(ranked).isNotEmpty();
        assertThat(ranked.get(0)).isEqualTo("core/service.py");
    }

    // ---------------------------------------------------------------- sandbox

    @Test
    @DisplayName("a Node project in a subdirectory is not misdetected as pytest")
    void detectsFrameworkInSubprojectDirectories() {
        // The IMAGIFY layout: no manifest at the root, the Node project lives in
        // Backend/. Root-only detection fell through to pytest and ran the Python
        // runner against JavaScript.
        fileTools.writeFileSafe(tempDir.resolve("Backend").toString(), "package.json",
                "{\"name\":\"backend\",\"scripts\":{\"test\":\"vitest\"}}");
        fileTools.writeFileSafe(tempDir.resolve("Frontend").toString(), "package.json",
                "{\"name\":\"frontend\"}");

        SandboxRunner.Detection detection = sandboxRunner.detect(tempDir);

        assertThat(detection.framework()).isEqualTo("npm");
        assertThat(detection.directory().getFileName().toString()).isEqualTo("Backend");
    }

    @Test
    void rootManifestWinsOverSubprojects() {
        fileTools.writeFileSafe(tempDir.toString(), "package.json", "{\"name\":\"root\"}");
        fileTools.writeFileSafe(tempDir.resolve("Backend").toString(), "pom.xml", "<project/>");

        SandboxRunner.Detection detection = sandboxRunner.detect(tempDir);

        assertThat(detection.framework()).isEqualTo("npm");
        assertThat(detection.directory()).isEqualTo(tempDir);
    }

    @Test
    @DisplayName("network isolation is a configured choice, not an accident")
    void networkModeFollowsConfiguration() {
        AgentProperties isolated = new AgentProperties();
        isolated.getSandbox().setAllowDependencyNetwork(false);
        assertThat(new SandboxRunner(isolated, new ProcessRunner()).networkMode("npm"))
                .isEqualTo("none");

        AgentProperties permissive = new AgentProperties();
        permissive.getSandbox().setAllowDependencyNetwork(true);
        // Without this, npm/pip cannot install and every fresh clone fails with
        // "vitest: not found" rather than a real test result.
        assertThat(new SandboxRunner(permissive, new ProcessRunner()).networkMode("npm"))
                .isEqualTo("bridge");
    }

    @Test
    @DisplayName("manifests beat loose sources when detecting the framework")
    void detectsFrameworkFromManifests() {
        fileTools.writeFileSafe(workspace(), "package.json", "{\"name\":\"x\"}");
        fileTools.writeFileSafe(workspace(), "scripts/tool.py", "print(1)");
        assertThat(sandboxRunner.detectFramework(tempDir)).isEqualTo("npm");

        Path pythonDir = tempDir.resolve("py");
        fileTools.writeFileSafe(pythonDir.toString(), "pyproject.toml", "[project]");
        assertThat(sandboxRunner.detectFramework(pythonDir)).isEqualTo("pytest");

        Path javaDir = tempDir.resolve("java");
        fileTools.writeFileSafe(javaDir.toString(), "pom.xml", "<project/>");
        assertThat(sandboxRunner.detectFramework(javaDir)).isEqualTo("maven");
    }

    @Test
    void parsesPytestOutput() {
        String output = """
                tests/test_a.py::test_one PASSED
                FAILED tests/test_b.py::test_two
                1 passed, 1 failed in 0.3s
                """;

        TestResult result = sandboxRunner.parse("pytest", 1, output, SandboxMode.LOCAL);

        assertThat(result.passed()).isFalse();
        assertThat(result.passedTests()).isEqualTo(1);
        assertThat(result.failedTests()).isEqualTo(1);
        assertThat(result.totalTests()).isEqualTo(2);
        assertThat(result.sandboxMode()).isEqualTo(SandboxMode.LOCAL);
        assertThat(result.failedTestNames()).anyMatch(name -> name.contains("test_two"));
    }

    @Test
    void parsesSurefireOutput() {
        String output = "Tests run: 12, Failures: 2, Errors: 1, Skipped: 0";

        TestResult result = sandboxRunner.parse("maven", 1, output, SandboxMode.DOCKER);

        assertThat(result.failedTests()).isEqualTo(3);
        assertThat(result.passedTests()).isEqualTo(9);
        assertThat(result.sandboxMode()).isEqualTo(SandboxMode.DOCKER);
    }

    @Test
    @DisplayName("an empty suite is 'unverified', not 'failed'")
    void noTestsCollectedIsNotAFailure() {
        // pytest exits 5 when it collects nothing. Treating that as a failing
        // suite sends the debugger after a defect that does not exist.
        String output = """
                collecting ... collected 0 items

                ============================ no tests ran in 0.01s ============================
                """;

        TestResult result = sandboxRunner.parse("pytest", 5, output, SandboxMode.DOCKER);

        assertThat(result.noTestsFound()).isTrue();
        assertThat(result.unverified()).isTrue();
        assertThat(result.passed()).isFalse();
        assertThat(result.totalTests()).isZero();
        assertThat(result.failedTests()).isZero();
        assertThat(result.errorSummary()).contains("UNVERIFIED").contains("not a test failure");
    }

    @Test
    void realFailuresAreStillReportedAsFailures() {
        TestResult result = sandboxRunner.parse("pytest", 1,
                "FAILED tests/test_a.py::test_one\n1 failed in 0.2s", SandboxMode.LOCAL);

        assertThat(result.noTestsFound()).isFalse();
        assertThat(result.failedTests()).isEqualTo(1);
    }

    @Test
    @DisplayName("with no parseable counts the exit code is the only signal")
    void fallsBackToExitCode() {
        TestResult passed = sandboxRunner.parse("pytest", 0, "no summary here", SandboxMode.LOCAL);
        assertThat(passed.passed()).isTrue();
        assertThat(passed.passedTests()).isEqualTo(1);

        TestResult failed = sandboxRunner.parse("pytest", 1, "no summary here", SandboxMode.LOCAL);
        assertThat(failed.passed()).isFalse();
        assertThat(failed.failedTests()).isEqualTo(1);
    }
}
