package com.sweagent.tools;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Sandboxed workspace I/O.
 *
 * <p>Every path is resolved and checked against the workspace root before any
 * read or write, so a traversal sequence from an LLM-generated path can never
 * escape the run's directory.
 */
@Component
public class FileTools {

    private static final Logger log = LoggerFactory.getLogger(FileTools.class);

    private static final Set<String> IGNORED_DIRECTORIES = Set.of(
            ".git", "venv", ".venv", "__pycache__", "node_modules", ".pytest_cache",
            ".DS_Store", "dist", "build", "target", ".mypy_cache", ".ruff_cache", ".idea"
    );

    private static final int DEFAULT_MAX_DEPTH = 6;

    /** Resolve a workspace-relative path, refusing anything that escapes the root. */
    public Path resolveSafe(String workspacePath, String relativePath) {
        Path root = Paths.get(workspacePath).toAbsolutePath().normalize();
        Path resolved = root.resolve(relativePath).toAbsolutePath().normalize();
        if (!resolved.startsWith(root)) {
            throw new SecurityException("Path traversal attempted: " + relativePath);
        }
        return resolved;
    }

    public List<String> listFilesRecursive(String workspacePath) {
        return listFilesRecursive(workspacePath, DEFAULT_MAX_DEPTH);
    }

    public List<String> listFilesRecursive(String workspacePath, int maxDepth) {
        Path root = Paths.get(workspacePath).toAbsolutePath().normalize();
        if (!Files.isDirectory(root)) {
            return List.of();
        }

        List<String> files = new ArrayList<>();
        try (Stream<Path> stream = Files.walk(root, maxDepth)) {
            stream.filter(Files::isRegularFile)
                    .filter(path -> !isIgnored(root, path))
                    .forEach(path -> files.add(
                            root.relativize(path).toString().replace('\\', '/')));
        } catch (IOException e) {
            log.warn("Could not walk workspace {}: {}", workspacePath, e.getMessage());
            return List.of();
        }

        files.sort(Comparator.naturalOrder());
        return files;
    }

    private boolean isIgnored(Path root, Path candidate) {
        Path relative = root.relativize(candidate);
        for (Path segment : relative) {
            String name = segment.toString();
            if (IGNORED_DIRECTORIES.contains(name)) {
                return true;
            }
            if (name.startsWith(".") && !name.equals(relative.getFileName().toString())) {
                return true;
            }
        }
        return relative.getFileName().toString().startsWith(".");
    }

    public String readFileSafe(String workspacePath, String relativePath) {
        return readFileSafe(workspacePath, relativePath, Integer.MAX_VALUE);
    }

    public String readFileSafe(String workspacePath, String relativePath, int maxLines) {
        Path path = resolveSafe(workspacePath, relativePath);
        if (!Files.exists(path)) {
            throw new UncheckedIOException(new IOException("File not found: " + relativePath));
        }

        String content;
        try {
            content = new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }

        if (maxLines == Integer.MAX_VALUE) {
            // Return the file byte-for-byte. Reading line-by-line and rejoining
            // would drop a trailing newline, and since patches are written back
            // from this string that silently reformats every file it touches.
            return content;
        }

        // Truncated read for prompt context: exact fidelity no longer applies.
        String[] lines = content.split("\n", -1);
        if (lines.length <= maxLines) {
            return content;
        }
        return String.join("\n", Arrays.copyOfRange(lines, 0, maxLines));
    }

    public void writeFileSafe(String workspacePath, String relativePath, String content) {
        Path path = resolveSafe(workspacePath, relativePath);
        try {
            Path parent = path.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(path, content, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public boolean exists(String workspacePath, String relativePath) {
        try {
            return Files.exists(resolveSafe(workspacePath, relativePath));
        } catch (SecurityException e) {
            return false;
        }
    }

    /** Case-insensitive literal search across the workspace, capped at 30 hits. */
    public List<Map<String, Object>> searchText(String workspacePath, String query,
                                                List<String> extensions) {
        List<Map<String, Object>> results = new ArrayList<>();
        Pattern pattern = Pattern.compile(Pattern.quote(query), Pattern.CASE_INSENSITIVE);

        for (String relative : listFilesRecursive(workspacePath)) {
            if (extensions != null && !extensions.isEmpty()
                    && extensions.stream().noneMatch(relative::endsWith)) {
                continue;
            }
            try {
                List<String> lines = Files.readAllLines(
                        resolveSafe(workspacePath, relative), StandardCharsets.UTF_8);
                for (int i = 0; i < lines.size(); i++) {
                    if (pattern.matcher(lines.get(i)).find()) {
                        results.add(Map.of(
                                "file", relative,
                                "line", i + 1,
                                "content", lines.get(i).strip()));
                        if (results.size() >= 30) {
                            return results;
                        }
                    }
                }
            } catch (Exception ignored) {
                // Binary or unreadable file: skip it.
            }
        }
        return results;
    }

    /** Recursive copy that skips build artefacts and VCS metadata. */
    public void copyTree(Path source, Path target) throws IOException {
        try (Stream<Path> stream = Files.walk(source)) {
            for (Path path : stream.toList()) {
                Path relative = source.relativize(path);
                if (relative.toString().isEmpty()) {
                    continue;
                }
                boolean skip = false;
                for (Path segment : relative) {
                    if (IGNORED_DIRECTORIES.contains(segment.toString())) {
                        skip = true;
                        break;
                    }
                }
                if (skip) {
                    continue;
                }
                Path destination = target.resolve(relative.toString());
                if (Files.isDirectory(path)) {
                    Files.createDirectories(destination);
                } else {
                    Path parent = destination.getParent();
                    if (parent != null) {
                        Files.createDirectories(parent);
                    }
                    Files.copy(path, destination,
                            java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }
}
