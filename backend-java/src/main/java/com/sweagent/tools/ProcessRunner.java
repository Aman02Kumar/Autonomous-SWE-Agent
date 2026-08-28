package com.sweagent.tools;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Runs external processes with a hard timeout and full output capture.
 *
 * <p>Replaces Python's {@code asyncio.create_subprocess_exec}. Every call closes
 * stdin and enforces a deadline, killing the whole process tree on expiry, so a
 * wedged child can never stall an agent run.
 */
@Component
public class ProcessRunner {

    private static final Logger log = LoggerFactory.getLogger(ProcessRunner.class);

    public record ProcessResult(int exitCode, String output, boolean timedOut) {
        public boolean success() {
            return exitCode == 0 && !timedOut;
        }
    }

    public ProcessResult run(Path workingDirectory, List<String> command,
                             Map<String, String> extraEnv, long timeoutSeconds) {
        ProcessBuilder builder = new ProcessBuilder(command);
        if (workingDirectory != null) {
            builder.directory(workingDirectory.toFile());
        }
        builder.redirectErrorStream(true);
        if (extraEnv != null) {
            builder.environment().putAll(extraEnv);
        }

        Process process;
        try {
            process = builder.start();
        } catch (IOException e) {
            log.warn("Could not start {}: {}", command.get(0), e.getMessage());
            return new ProcessResult(-1, "Failed to start process: " + e.getMessage(), false);
        }

        // Nothing to type: guarantees a child asking for input fails instead of hanging.
        try {
            process.getOutputStream().close();
        } catch (IOException ignored) {
            // Not fatal.
        }

        StringBuilder captured = new StringBuilder();
        Thread reader = Thread.ofVirtual().start(() -> {
            try (InputStream in = process.getInputStream()) {
                byte[] buffer = new byte[8192];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    captured.append(new String(buffer, 0, read, StandardCharsets.UTF_8));
                }
            } catch (IOException ignored) {
                // Stream closed when the process was killed.
            }
        });

        boolean finished;
        try {
            finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            process.destroyForcibly();
            return new ProcessResult(-1, "Interrupted", false);
        }

        if (!finished) {
            process.descendants().forEach(ProcessHandle::destroyForcibly);
            process.destroyForcibly();
            try {
                reader.join(2000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            log.warn("Command {} timed out after {}s", command.get(0), timeoutSeconds);
            return new ProcessResult(-1, captured + "\n[timed out after " + timeoutSeconds + "s]", true);
        }

        try {
            reader.join(5000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }

        return new ProcessResult(process.exitValue(), captured.toString(), false);
    }

    public boolean isOnPath(String executable) {
        String pathEnv = System.getenv("PATH");
        if (pathEnv == null) {
            return false;
        }
        String[] extensions = System.getProperty("os.name", "").toLowerCase().contains("win")
                ? new String[]{".exe", ".cmd", ".bat", ""}
                : new String[]{""};

        for (String dir : pathEnv.split(java.io.File.pathSeparator)) {
            if (dir.isBlank()) {
                continue;
            }
            for (String extension : extensions) {
                try {
                    Path candidate = Path.of(dir, executable + extension);
                    if (java.nio.file.Files.isExecutable(candidate)) {
                        return true;
                    }
                } catch (InvalidPathException | SecurityException e) {
                    // Real PATHs contain junk -- Windows shell shortcuts such as
                    // "search-ms:..." are not valid paths. Skip the entry rather
                    // than letting one bad element fail the whole lookup.
                    log.trace("Skipping unusable PATH entry {}: {}", dir, e.getMessage());
                }
            }
        }
        return false;
    }
}
