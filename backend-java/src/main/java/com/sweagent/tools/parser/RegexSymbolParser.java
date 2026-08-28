package com.sweagent.tools.parser;

import com.sweagent.domain.Models.CodeSymbol;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Line-oriented fallback parser.
 *
 * <p>Used only when the native tree-sitter libraries cannot load. It finds
 * ordinary single-line declarations reliably, but misses anything split across
 * lines and cannot resolve scope. {@link #backend()} returns {@code "regex"} so
 * callers can report the downgrade.
 */
public class RegexSymbolParser implements SymbolParser {

    private static final Pattern PY_DEF =
            Pattern.compile("^\\s*(?:async\\s+)?def\\s+([A-Za-z_][A-Za-z0-9_]*)\\s*\\(");
    private static final Pattern PY_CLASS =
            Pattern.compile("^\\s*class\\s+([A-Za-z_][A-Za-z0-9_]*)\\s*[(:]");

    private static final Pattern JS_FUNCTION = Pattern.compile(
            "(?:function\\s+([A-Za-z0-9_$]+)"
                    + "|(?:const|let|var)\\s+([A-Za-z0-9_$]+)\\s*=\\s*(?:async\\s*)?(?:\\(|function))");
    private static final Pattern JS_CLASS = Pattern.compile("\\bclass\\s+([A-Za-z0-9_$]+)");
    private static final Pattern TS_TYPE =
            Pattern.compile("\\b(?:interface|type|enum)\\s+([A-Za-z0-9_$]+)");

    private static final Pattern JAVA_TYPE =
            Pattern.compile("\\b(?:class|interface|enum|record)\\s+([A-Za-z0-9_$]+)");
    private static final Pattern JAVA_METHOD = Pattern.compile(
            "^\\s*(?:public|protected|private|static|final|abstract|synchronized|\\s)*"
                    + "[A-Za-z0-9_$<>\\[\\],.\\s]+\\s+([A-Za-z0-9_$]+)\\s*\\([^;]*\\)\\s*"
                    + "(?:throws [\\w,.\\s]+)?\\s*\\{");
    private static final Set<String> JAVA_KEYWORDS =
            Set.of("if", "for", "while", "switch", "catch", "return", "synchronized", "new");

    @Override
    public String backend() {
        return "regex";
    }

    @Override
    public boolean supports(String language) {
        return language != null;
    }

    @Override
    public List<CodeSymbol> parse(String content, String path, String language) {
        List<CodeSymbol> symbols = new ArrayList<>();
        String[] lines = content.split("\n", -1);

        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            int lineNumber = i + 1;

            switch (language) {
                case "python" -> {
                    Matcher cls = PY_CLASS.matcher(line);
                    if (cls.find()) {
                        symbols.add(new CodeSymbol(cls.group(1), "class", path, lineNumber));
                        continue;
                    }
                    Matcher def = PY_DEF.matcher(line);
                    if (def.find()) {
                        symbols.add(new CodeSymbol(def.group(1), "function", path, lineNumber));
                    }
                }
                case "java" -> {
                    Matcher type = JAVA_TYPE.matcher(line);
                    if (type.find()) {
                        symbols.add(new CodeSymbol(type.group(1), "class", path, lineNumber));
                        continue;
                    }
                    Matcher method = JAVA_METHOD.matcher(line);
                    if (method.find() && !JAVA_KEYWORDS.contains(method.group(1))) {
                        symbols.add(new CodeSymbol(method.group(1), "method", path, lineNumber));
                    }
                }
                default -> {
                    Matcher cls = JS_CLASS.matcher(line);
                    if (cls.find()) {
                        symbols.add(new CodeSymbol(cls.group(1), "class", path, lineNumber));
                    }
                    Matcher fn = JS_FUNCTION.matcher(line);
                    if (fn.find()) {
                        String name = fn.group(1) != null ? fn.group(1) : fn.group(2);
                        if (name != null) {
                            symbols.add(new CodeSymbol(name, "function", path, lineNumber));
                        }
                    }
                    if ("typescript".equals(language)) {
                        Matcher declared = TS_TYPE.matcher(line);
                        if (declared.find()) {
                            symbols.add(new CodeSymbol(declared.group(1), "type", path, lineNumber));
                        }
                    }
                }
            }
        }
        return symbols;
    }
}
