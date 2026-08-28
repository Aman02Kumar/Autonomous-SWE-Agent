package com.sweagent.tools;

import com.sweagent.domain.Models.CodeSymbol;
import com.sweagent.tools.parser.RegexSymbolParser;
import com.sweagent.tools.parser.TreeSitterSymbolParser;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Proves the AST parser handles the cases the regex fallback cannot.
 *
 * <p>Skipped entirely if the native grammars cannot load on this platform —
 * that is a supported degraded state, not a test failure.
 */
@EnabledIf("nativeGrammarsAvailable")
class TreeSitterParserTest {

    private static TreeSitterSymbolParser parser;
    private static final RegexSymbolParser regex = new RegexSymbolParser();

    static boolean nativeGrammarsAvailable() {
        try {
            return new TreeSitterSymbolParser().isAvailable();
        } catch (Throwable t) {
            return false;
        }
    }

    @BeforeAll
    static void setUp() {
        parser = new TreeSitterSymbolParser();
    }

    private static List<String> names(List<CodeSymbol> symbols) {
        return symbols.stream().map(CodeSymbol::name).toList();
    }

    @Test
    @DisplayName("a signature split across lines is found")
    void findsMultiLineSignatures() {
        String source = """
                def verify_token(
                        token: str,
                        secret: str,
                ) -> dict:
                    return {}
                """;

        assertThat(names(parser.parse(source, "jwt.py", "python"))).contains("verify_token");
    }

    @Test
    @DisplayName("code inside a docstring is not a declaration - the regex parser thinks it is")
    void ignoresDeclarationsInsideStrings() {
        String source = """
                def real_function(x):
                    \"""
                    Example usage:
                        def fake_function(y):
                            return y
                    \"""
                    return x
                """;

        List<String> viaAst = names(parser.parse(source, "doc.py", "python"));
        List<String> viaRegex = names(regex.parse(source, "doc.py", "python"));

        assertThat(viaAst).contains("real_function");
        // The AST knows this text is a string literal.
        assertThat(viaAst).doesNotContain("fake_function");
        // The regex parser cannot tell, and reports a symbol that does not exist.
        assertThat(viaRegex).contains("fake_function");
    }

    @Test
    @DisplayName("a Java method whose parameter list spans lines - the regex parser misses it")
    void findsMultiLineJavaSignatures() {
        String source = """
                public class Service {
                    public Map<String, String> complex(
                            String first,
                            String second
                    ) {
                        return null;
                    }
                }
                """;

        List<String> viaAst = names(parser.parse(source, "Service.java", "java"));
        List<String> viaRegex = names(regex.parse(source, "Service.java", "java"));

        assertThat(viaAst).contains("complex");
        // The regex requires the parameter list and the brace on one line.
        assertThat(viaRegex).doesNotContain("complex");
    }

    @Test
    void findsDecoratedAndNestedPythonDefinitions() {
        String source = """
                import functools

                class AuthHandler:
                    @property
                    def token(self):
                        return self._token

                    @staticmethod
                    def build(
                        config,
                    ):
                        def inner_helper(x):
                            return x
                        return inner_helper

                async def refresh(token):
                    pass
                """;

        List<String> found = names(parser.parse(source, "auth.py", "python"));

        assertThat(found).contains("AuthHandler", "token", "build", "inner_helper", "refresh");
    }

    @Test
    void reportsAccurateLineNumbers() {
        String source = """
                import time


                def first():
                    pass


                def second():
                    pass
                """;

        List<CodeSymbol> symbols = parser.parse(source, "m.py", "python");

        assertThat(symbols).anySatisfy(symbol -> {
            assertThat(symbol.name()).isEqualTo("first");
            assertThat(symbol.line()).isEqualTo(4);
        });
        assertThat(symbols).anySatisfy(symbol -> {
            assertThat(symbol.name()).isEqualTo("second");
            assertThat(symbol.line()).isEqualTo(8);
        });
    }

    @Test
    void distinguishesJavaDeclarationKinds() {
        String source = """
                package com.example;

                public interface TokenStore {
                    String get(String key);
                }

                record Pair(String a, String b) {}

                enum Status { OK, FAIL }

                public class Service {
                    public Service() {}

                    public <T extends Comparable<T>> Map<String, List<T>> complex(
                            String first,
                            T second
                    ) throws IllegalStateException {
                        return null;
                    }
                }
                """;

        List<CodeSymbol> symbols = parser.parse(source, "Service.java", "java");

        assertThat(names(symbols)).contains("TokenStore", "Pair", "Status", "Service", "complex");
        assertThat(symbols).anySatisfy(symbol -> {
            assertThat(symbol.name()).isEqualTo("TokenStore");
            assertThat(symbol.type()).isEqualTo("interface");
        });
        assertThat(symbols).anySatisfy(symbol -> {
            assertThat(symbol.name()).isEqualTo("complex");
            assertThat(symbol.type()).isEqualTo("method");
        });
    }

    @Test
    void parsesTypeScriptDeclarations() {
        String source = """
                export interface User { id: string }
                export type Handler = (req: Request) => void;
                export class ApiClient {
                    async fetchUser(id: string): Promise<User> {
                        return null;
                    }
                }
                export function helper(): void {}
                """;

        List<String> found = names(parser.parse(source, "api.ts", "typescript"));

        assertThat(found).contains("User", "Handler", "ApiClient", "fetchUser", "helper");
    }

    @Test
    @DisplayName("syntactically broken source degrades to empty, never throws")
    void handlesUnparseableSourceGracefully() {
        assertThat(parser.parse("def (((( broken", "bad.py", "python")).isNotNull();
        assertThat(parser.parse("", "empty.py", "python")).isEmpty();
    }

    @Test
    void reportsTreeSitterAsTheBackend() {
        assertThat(parser.backend()).isEqualTo("tree-sitter");
        assertThat(parser.supports("python")).isTrue();
        assertThat(parser.supports("cobol")).isFalse();
    }
}
