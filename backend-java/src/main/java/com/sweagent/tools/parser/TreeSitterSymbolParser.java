package com.sweagent.tools.parser;

import com.sweagent.domain.Models.CodeSymbol;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.treesitter.TSLanguage;
import org.treesitter.TSNode;
import org.treesitter.TSParser;
import org.treesitter.TSTree;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Real AST parsing via tree-sitter.
 *
 * <p>Unlike the regex fallback this handles declarations split across lines,
 * decorators, nested definitions and generics correctly, because it walks an
 * actual syntax tree rather than matching text.
 *
 * <p>Native libraries ship inside the grammar jars. Each language is loaded
 * independently and defensively: if one grammar fails on this platform, only
 * that language degrades rather than the whole parser. {@link #isAvailable()}
 * reports whether any grammar loaded at all.
 */
public class TreeSitterSymbolParser implements SymbolParser {

    private static final Logger log = LoggerFactory.getLogger(TreeSitterSymbolParser.class);

    /**
     * Declaration node types per language, mapped to the symbol kind we report.
     * Every one of these exposes a "name" field in its grammar.
     */
    private static final Map<String, Map<String, String>> DECLARATIONS = Map.of(
            "python", Map.of(
                    "function_definition", "function",
                    "class_definition", "class"),
            "java", Map.of(
                    "class_declaration", "class",
                    "interface_declaration", "interface",
                    "enum_declaration", "enum",
                    "record_declaration", "record",
                    "method_declaration", "method",
                    "constructor_declaration", "constructor"),
            "javascript", Map.of(
                    "function_declaration", "function",
                    "generator_function_declaration", "function",
                    "class_declaration", "class",
                    "method_definition", "method"),
            "typescript", Map.of(
                    "function_declaration", "function",
                    "generator_function_declaration", "function",
                    "class_declaration", "class",
                    "method_definition", "method",
                    "interface_declaration", "interface",
                    "type_alias_declaration", "type",
                    "enum_declaration", "enum")
    );

    /** Guards the parser: TSParser is not safe to share across threads. */
    private final ThreadLocal<TSParser> parsers = ThreadLocal.withInitial(TSParser::new);
    private final Map<String, TSLanguage> languages = new LinkedHashMap<>();

    public TreeSitterSymbolParser() {
        load("python", org.treesitter.TreeSitterPython::new);
        load("java", org.treesitter.TreeSitterJava::new);
        load("javascript", org.treesitter.TreeSitterJavascript::new);
        load("typescript", org.treesitter.TreeSitterTypescript::new);

        if (languages.isEmpty()) {
            log.warn("No tree-sitter grammars could be loaded on this platform; "
                    + "symbol extraction will fall back to regexes.");
        } else {
            log.info("tree-sitter parser ready for: {}", String.join(", ", languages.keySet()));
        }
    }

    /**
     * Loading a grammar links a native library, which can fail on an unsupported
     * platform. Catch Throwable, not Exception: the failure surfaces as
     * UnsatisfiedLinkError or NoClassDefFoundError, neither of which is an
     * Exception.
     */
    private void load(String language, Supplier<TSLanguage> factory) {
        try {
            languages.put(language, factory.get());
        } catch (Throwable t) {
            log.warn("tree-sitter grammar for {} unavailable ({}: {}); that language falls back "
                    + "to regexes.", language, t.getClass().getSimpleName(), t.getMessage());
        }
    }

    public boolean isAvailable() {
        return !languages.isEmpty();
    }

    @Override
    public String backend() {
        return "tree-sitter";
    }

    @Override
    public boolean supports(String language) {
        return languages.containsKey(language);
    }

    @Override
    public List<CodeSymbol> parse(String content, String path, String language) {
        TSLanguage grammar = languages.get(language);
        Map<String, String> declarations = DECLARATIONS.get(language);
        if (grammar == null || declarations == null) {
            return List.of();
        }

        try {
            TSParser parser = parsers.get();
            parser.setLanguage(grammar);
            TSTree tree = parser.parseString(null, content);

            List<CodeSymbol> symbols = new ArrayList<>();
            // Byte offsets from tree-sitter index UTF-8, not UTF-16 chars, so a
            // non-ASCII identifier would misalign a String.substring().
            byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
            walk(tree.getRootNode(), bytes, path, declarations, symbols);
            return symbols;
        } catch (Throwable t) {
            log.debug("tree-sitter failed on {}: {}", path, t.getMessage());
            return List.of();
        }
    }

    private void walk(TSNode node, byte[] source, String path,
                      Map<String, String> declarations, List<CodeSymbol> symbols) {
        if (node == null || node.isNull()) {
            return;
        }

        String kind = declarations.get(node.getType());
        if (kind != null) {
            TSNode nameNode = node.getChildByFieldName("name");
            if (nameNode != null && !nameNode.isNull()) {
                String name = slice(source, nameNode.getStartByte(), nameNode.getEndByte());
                if (!name.isBlank()) {
                    symbols.add(new CodeSymbol(name, kind, path, node.getStartPoint().getRow() + 1));
                }
            }
        }

        int children = node.getChildCount();
        for (int i = 0; i < children; i++) {
            walk(node.getChild(i), source, path, declarations, symbols);
        }
    }

    private static String slice(byte[] source, int start, int end) {
        if (start < 0 || end > source.length || end <= start) {
            return "";
        }
        return new String(source, start, end - start, StandardCharsets.UTF_8);
    }
}
