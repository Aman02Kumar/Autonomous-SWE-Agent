package com.sweagent.tools.parser;

import com.sweagent.domain.Models.CodeSymbol;

import java.util.List;

/**
 * Extracts declared symbols from a source file.
 *
 * <p>Two implementations: {@link TreeSitterSymbolParser} (a real AST) and
 * {@link RegexSymbolParser} (a line-oriented fallback for platforms where the
 * native libraries cannot load). {@link #backend()} reports which is active so
 * the difference is never invisible.
 */
public interface SymbolParser {

    /** "tree-sitter" or "regex". */
    String backend();

    /** True when this parser can handle the given language identifier. */
    boolean supports(String language);

    List<CodeSymbol> parse(String content, String path, String language);
}
