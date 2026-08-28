package com.sweagent.tools;

import com.sweagent.domain.Models.CodeSymbol;
import com.sweagent.tools.parser.RegexSymbolParser;
import com.sweagent.tools.parser.SymbolParser;
import com.sweagent.tools.parser.TreeSitterSymbolParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Symbol extraction for Python, JavaScript/TypeScript and Java sources.
 *
 * <p>Parses a real syntax tree with tree-sitter, so declarations split across
 * lines, decorated definitions and generics are all handled correctly. If the
 * native grammar libraries cannot load on the host platform, it degrades to
 * line-oriented regexes rather than failing — {@link #parserBackend()} reports
 * which is actually in use, and the settings endpoint surfaces the downgrade.
 */
@Component
public class CodeIntelligence {

    private static final Logger log = LoggerFactory.getLogger(CodeIntelligence.class);

    private static final Set<String> PY_EXT = Set.of(".py");
    private static final Set<String> JS_EXT = Set.of(".js", ".jsx", ".mjs", ".cjs");
    private static final Set<String> TS_EXT = Set.of(".ts", ".tsx");
    private static final Set<String> JAVA_EXT = Set.of(".java");

    private final FileTools fileTools;
    private final TreeSitterSymbolParser treeSitter;
    private final RegexSymbolParser regex = new RegexSymbolParser();

    public CodeIntelligence(FileTools fileTools) {
        this.fileTools = fileTools;

        // Constructing this links native libraries. A failure here must not stop
        // the application from starting -- it only costs parse accuracy.
        TreeSitterSymbolParser parser = null;
        try {
            TreeSitterSymbolParser candidate = new TreeSitterSymbolParser();
            parser = candidate.isAvailable() ? candidate : null;
        } catch (Throwable t) {
            log.warn("tree-sitter unavailable ({}); using the regex parser.", t.getMessage());
        }
        this.treeSitter = parser;
    }

    /** "tree-sitter" when a real AST is in use, "regex" when degraded. */
    public String parserBackend() {
        return treeSitter != null ? treeSitter.backend() : regex.backend();
    }

    /** The parser that will actually handle this language. */
    private SymbolParser parserFor(String language) {
        return (treeSitter != null && treeSitter.supports(language)) ? treeSitter : regex;
    }

    public List<CodeSymbol> extractSymbols(String workspacePath) {
        List<CodeSymbol> symbols = new ArrayList<>();

        for (String relativePath : fileTools.listFilesRecursive(workspacePath)) {
            String language = languageFor(relativePath);
            if (language == null) {
                continue;
            }
            String content;
            try {
                content = fileTools.readFileSafe(workspacePath, relativePath);
            } catch (Exception e) {
                continue;
            }
            SymbolParser parser = parserFor(language);
            List<CodeSymbol> parsed = parser.parse(content, relativePath, language);

            // A grammar can legitimately return nothing for a file it cannot
            // parse. Retry with regexes rather than silently dropping the file.
            if (parsed.isEmpty() && parser != regex) {
                parsed = regex.parse(content, relativePath, language);
            }
            symbols.addAll(parsed);
        }
        return symbols;
    }

    private static String languageFor(String path) {
        String lower = path.toLowerCase(Locale.ROOT);
        if (PY_EXT.stream().anyMatch(lower::endsWith)) return "python";
        if (TS_EXT.stream().anyMatch(lower::endsWith)) return "typescript";
        if (JS_EXT.stream().anyMatch(lower::endsWith)) return "javascript";
        if (JAVA_EXT.stream().anyMatch(lower::endsWith)) return "java";
        return null;
    }

    /**
     * Rank files by keyword hits in the path, in symbol names, and in contents.
     *
     * <p>Symbol-name matches score highest: a file that defines {@code verify_token}
     * is far more relevant than one that merely mentions it.
     */
    public List<String> findRelevantFiles(String workspacePath, List<String> keywords) {
        List<String> allFiles = fileTools.listFilesRecursive(workspacePath);
        if (allFiles.isEmpty()) {
            return List.of();
        }

        List<String> terms = new ArrayList<>();
        for (String keyword : keywords) {
            if (keyword == null) {
                continue;
            }
            for (String token : keyword.toLowerCase(Locale.ROOT).split("[^a-z0-9_]+")) {
                if (token.length() > 2) {
                    terms.add(token);
                }
            }
        }
        if (terms.isEmpty()) {
            return allFiles.stream().limit(10).toList();
        }

        Map<String, List<String>> symbolsByFile = new HashMap<>();
        for (CodeSymbol symbol : extractSymbols(workspacePath)) {
            symbolsByFile.computeIfAbsent(symbol.file(), key -> new ArrayList<>())
                    .add(symbol.name().toLowerCase(Locale.ROOT));
        }

        record Scored(int score, String path) {
        }
        List<Scored> scored = new ArrayList<>();

        for (String path : allFiles) {
            int score = 0;
            String pathLower = path.toLowerCase(Locale.ROOT);
            List<String> symbolNames = symbolsByFile.getOrDefault(path, List.of());

            for (String term : terms) {
                if (pathLower.contains(term)) {
                    score += 5;
                }
                for (String symbolName : symbolNames) {
                    if (symbolName.equals(term)) {
                        score += 8;
                    } else if (symbolName.contains(term)) {
                        score += 3;
                    }
                }
            }

            if (score < 3) {
                try {
                    String content = fileTools.readFileSafe(workspacePath, path)
                            .toLowerCase(Locale.ROOT);
                    for (String term : terms) {
                        if (content.contains(term)) {
                            score += 1;
                        }
                    }
                } catch (Exception ignored) {
                    // Unreadable file contributes nothing.
                }
            }

            if (score > 0) {
                scored.add(new Scored(score, path));
            }
        }

        scored.sort((a, b) -> a.score() != b.score()
                ? Integer.compare(b.score(), a.score())
                : a.path().compareTo(b.path()));

        List<String> ranked = scored.stream().map(Scored::path).toList();
        return ranked.isEmpty() ? allFiles.stream().limit(10).toList() : ranked;
    }
}
