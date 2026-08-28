package com.sweagent.tools;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Applies surgical edits and renders unified diffs.
 *
 * <p>Matching is tried exact first, then whitespace-insensitive line-window.
 * Whole-file replacement happens only when a patch explicitly opts in -- an
 * unmatched snippet must never silently clobber a file, which is the failure
 * mode this class exists to prevent.
 */
@Component
public class PatchTools {

    private static final Logger log = LoggerFactory.getLogger(PatchTools.class);

    public record PatchOutcome(boolean success, String message) {
    }

    private final FileTools fileTools;

    public PatchTools(FileTools fileTools) {
        this.fileTools = fileTools;
    }

    public PatchOutcome applySurgicalPatch(String workspacePath, String filePath,
                                           String originalSnippet, String modifiedSnippet,
                                           boolean allowFullRewrite) {
        try {
            String normalisedModified = normalise(modifiedSnippet).strip();

            if (!fileTools.exists(workspacePath, filePath)) {
                fileTools.writeFileSafe(workspacePath, filePath, normalisedModified);
                return new PatchOutcome(true, "Created new file: " + filePath);
            }

            String current = normalise(fileTools.readFileSafe(workspacePath, filePath));
            String normalisedOriginal = normalise(originalSnippet).strip();

            // 1. Exact match.
            if (!normalisedOriginal.isEmpty() && current.contains(normalisedOriginal)) {
                String updated = replaceFirst(current, normalisedOriginal, normalisedModified);
                fileTools.writeFileSafe(workspacePath, filePath, updated);
                return new PatchOutcome(true, "Applied surgical patch to " + filePath);
            }

            // 2. Whitespace-insensitive window match.
            //
            // Blank lines are ignored on BOTH sides. Comparing a blank-filtered
            // pattern against an unfiltered window silently misaligns the moment
            // the snippet spans an empty line, which is common in real code and
            // in LLM-quoted context.
            List<String> patternLines = Arrays.stream(normalisedOriginal.split("\n", -1))
                    .map(String::strip)
                    .filter(line -> !line.isEmpty())
                    .toList();
            List<String> currentLines = new ArrayList<>(Arrays.asList(current.split("\n", -1)));

            // File indices of the non-blank lines, so a match maps back to the
            // real span including any blank lines inside it.
            List<Integer> significant = new ArrayList<>();
            for (int i = 0; i < currentLines.size(); i++) {
                if (!currentLines.get(i).isBlank()) {
                    significant.add(i);
                }
            }

            if (!patternLines.isEmpty() && patternLines.size() <= significant.size()) {
                for (int start = 0; start <= significant.size() - patternLines.size(); start++) {
                    boolean matches = true;
                    for (int offset = 0; offset < patternLines.size(); offset++) {
                        String candidate = currentLines.get(significant.get(start + offset)).strip();
                        if (!candidate.equals(patternLines.get(offset))) {
                            matches = false;
                            break;
                        }
                    }
                    if (!matches) {
                        continue;
                    }

                    int firstLine = significant.get(start);
                    int lastLine = significant.get(start + patternLines.size() - 1);

                    List<String> rebuilt = new ArrayList<>(currentLines.subList(0, firstLine));
                    rebuilt.addAll(Arrays.asList(normalisedModified.split("\n", -1)));
                    rebuilt.addAll(currentLines.subList(lastLine + 1, currentLines.size()));

                    fileTools.writeFileSafe(workspacePath, filePath, String.join("\n", rebuilt));
                    return new PatchOutcome(true, "Applied fuzzy matched patch to " + filePath);
                }
            }

            // 3. Whole-file replacement, only on explicit opt-in.
            if (allowFullRewrite) {
                fileTools.writeFileSafe(workspacePath, filePath, normalisedModified);
                return new PatchOutcome(true,
                        "Replaced full contents of " + filePath + " (explicitly opted in)");
            }

            return new PatchOutcome(false, "Could not find the target snippet in " + filePath
                    + "; refusing to rewrite the file. Set allow_full_rewrite on the patch to override.");
        } catch (Exception e) {
            log.warn("Patch failed on {}: {}", filePath, e.getMessage());
            return new PatchOutcome(false, "Patch error on " + filePath + ": " + e.getMessage());
        }
    }

    /** Unified diff between two snapshots of the workspace, used when git is unavailable. */
    public String generateUnifiedDiff(Map<String, String> originalFiles,
                                      Map<String, String> modifiedFiles) {
        Set<String> allPaths = new LinkedHashSet<>();
        allPaths.addAll(originalFiles.keySet());
        allPaths.addAll(modifiedFiles.keySet());

        StringBuilder diff = new StringBuilder();
        allPaths.stream().sorted().forEach(path -> {
            String before = originalFiles.getOrDefault(path, "");
            String after = modifiedFiles.getOrDefault(path, "");
            if (before.equals(after)) {
                return;
            }
            diff.append("--- a/").append(path).append('\n');
            diff.append("+++ b/").append(path).append('\n');
            appendHunk(diff, before.split("\n", -1), after.split("\n", -1));
        });
        return diff.toString();
    }

    /**
     * Emits a single whole-file hunk. Sufficient for display: the reviewer and UI
     * consume real {@code git diff} output whenever git is available.
     */
    private void appendHunk(StringBuilder diff, String[] before, String[] after) {
        diff.append("@@ -1,").append(before.length)
                .append(" +1,").append(after.length).append(" @@\n");
        for (String line : before) {
            diff.append('-').append(line).append('\n');
        }
        for (String line : after) {
            diff.append('+').append(line).append('\n');
        }
    }

    private static String normalise(String text) {
        return text == null ? "" : text.replace("\r\n", "\n").replace("\r", "\n");
    }

    private static String replaceFirst(String haystack, String needle, String replacement) {
        int index = haystack.indexOf(needle);
        if (index < 0) {
            return haystack;
        }
        return haystack.substring(0, index) + replacement + haystack.substring(index + needle.length());
    }
}
