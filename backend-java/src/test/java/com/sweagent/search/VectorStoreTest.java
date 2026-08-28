package com.sweagent.search;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sweagent.config.AgentProperties;
import com.sweagent.tools.CodeIntelligence;
import com.sweagent.tools.FileTools;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** The lexical fallback and chunking are pure logic, testable without a database. */
class VectorStoreTest {

    @TempDir
    Path tempDir;

    private FileTools fileTools;
    private VectorStore vectorStore;

    @BeforeEach
    void setUp() {
        fileTools = new FileTools();
        vectorStore = new VectorStore(new AgentProperties(), null,
                new CodeIntelligence(fileTools), fileTools, new ObjectMapper());
    }

    @Test
    void reportsLexicalBackendWithoutAnApiKey() {
        assertThat(vectorStore.backend()).isEqualTo("lexical");
    }

    @Test
    @DisplayName("identifiers split into snake_case and camelCase sub-tokens")
    void tokenizesIdentifiers() {
        List<String> tokens = VectorStore.tokenize("verify_token AuthHandler");

        assertThat(tokens).contains("verify_token", "verify", "token", "authhandler", "auth", "handler");
    }

    @Test
    void lexicalVectorsAreDeterministicAndNormalised() {
        float[] first = VectorStore.lexicalEmbedding("def verify_token(token): pass");
        float[] second = VectorStore.lexicalEmbedding("def verify_token(token): pass");

        assertThat(first).isEqualTo(second);

        double norm = 0;
        for (float value : first) {
            norm += value * value;
        }
        assertThat(Math.sqrt(norm)).isCloseTo(1.0, org.assertj.core.data.Offset.offset(1e-5));
    }

    @Test
    @DisplayName("similar code scores higher than unrelated code")
    void similarityRanksRelatedCodeHigher() {
        float[] query = VectorStore.lexicalEmbedding("verify token expiration exp claim");
        float[] related = VectorStore.lexicalEmbedding(
                "def verify_token(token, secret): if time.time() > payload['exp']: raise TokenExpiredError");
        float[] unrelated = VectorStore.lexicalEmbedding(
                "def render_invoice_pdf(invoice, printer): layout.draw(invoice)");

        double relatedScore = VectorStore.cosineSimilarity(query, related);
        double unrelatedScore = VectorStore.cosineSimilarity(query, unrelated);

        assertThat(relatedScore).isGreaterThan(unrelatedScore);
    }

    @Test
    void mismatchedDimensionsScoreZeroRatherThanThrowing() {
        assertThat(VectorStore.cosineSimilarity(new float[]{1, 0}, new float[]{1, 0, 0})).isZero();
        assertThat(VectorStore.cosineSimilarity(null, new float[]{1})).isZero();
    }

    @Test
    void chunksOneEntryPerSymbol() {
        fileTools.writeFileSafe(tempDir.toString(), "auth.py", """
                import time

                def create_token(payload, secret):
                    return "token"

                def verify_token(token, secret):
                    return {}
                """);

        List<VectorStore.Chunk> chunks = vectorStore.chunkWorkspace(tempDir.toString());

        assertThat(chunks).extracting(VectorStore.Chunk::symbolName)
                .contains("create_token", "verify_token");
        // The file path is embedded alongside the body so filename relevance counts.
        assertThat(chunks.get(0).content()).contains("auth.py");
    }

    @Test
    @DisplayName("a file with no symbols still gets one whole-file chunk")
    void chunksSymbolLessFiles() {
        fileTools.writeFileSafe(tempDir.toString(), "notes.md", "# Design notes\nSome prose.");

        List<VectorStore.Chunk> chunks = vectorStore.chunkWorkspace(tempDir.toString());

        assertThat(chunks).anyMatch(chunk -> "notes.md".equals(chunk.filePath())
                && "file".equals(chunk.symbolType()));
    }

    @Test
    void vectorsSurviveAJsonRoundTrip() {
        float[] original = VectorStore.lexicalEmbedding("some code");
        float[] restored = vectorStore.readVector(vectorStore.writeVector(original));

        assertThat(restored).hasSameSizeAs(original);
        assertThat(VectorStore.cosineSimilarity(original, restored))
                .isCloseTo(1.0, org.assertj.core.data.Offset.offset(1e-4));
    }

    @Test
    void malformedStoredVectorsDegradeToEmpty() {
        assertThat(vectorStore.readVector("not json")).isEmpty();
        assertThat(vectorStore.readVector(null)).isEmpty();
        assertThat(vectorStore.readVector("{\"not\":\"an array\"}")).isEmpty();
    }
}
