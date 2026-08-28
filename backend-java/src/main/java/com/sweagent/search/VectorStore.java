package com.sweagent.search;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sweagent.config.AgentProperties;
import com.sweagent.domain.Models.CodeSymbol;
import com.sweagent.persistence.CodeEmbeddingEntity;
import com.sweagent.persistence.CodeEmbeddingRepository;
import com.sweagent.tools.CodeIntelligence;
import com.sweagent.tools.FileTools;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClient;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Semantic code retrieval over embedded symbol chunks.
 *
 * <p>Replaces filename-substring matching with similarity search. Two embedding
 * backends, chosen automatically:
 * <ul>
 *   <li><b>Gemini</b> when an API key is configured — genuine semantics.</li>
 *   <li><b>Hashed bag-of-tokens</b> otherwise — a deterministic local fallback
 *       that captures lexical overlap. Better than substring matching, and
 *       honest about not being semantic ({@link #backend()} returns
 *       {@code "lexical"}).</li>
 * </ul>
 *
 * <p>Vectors are stored as JSON text and scored in-process. That is portable
 * across H2 and PostgreSQL and fast enough for a single repository; swap in a
 * pgvector column when the corpus outgrows a linear scan.
 */
@Service
public class VectorStore {

    private static final Logger log = LoggerFactory.getLogger(VectorStore.class);

    private static final int LEXICAL_DIMENSIONS = 512;
    private static final int MAX_CHUNK_CHARS = 4000;
    private static final int MAX_STORED_CONTENT = 8000;
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z_][A-Za-z0-9_]+");
    private static final Pattern CAMEL = Pattern.compile("[A-Z]?[a-z]+|[A-Z]+(?![a-z])");

    private final AgentProperties properties;
    private final CodeEmbeddingRepository repository;
    private final CodeIntelligence codeIntelligence;
    private final FileTools fileTools;
    private final ObjectMapper objectMapper;
    private final RestClient restClient;

    /** Set once a Gemini embedding call fails, so we stop retrying every chunk. */
    private volatile boolean geminiUnavailable;

    public VectorStore(AgentProperties properties, CodeEmbeddingRepository repository,
                       CodeIntelligence codeIntelligence, FileTools fileTools,
                       ObjectMapper objectMapper) {
        this.properties = properties;
        this.repository = repository;
        this.codeIntelligence = codeIntelligence;
        this.fileTools = fileTools;
        this.objectMapper = objectMapper;
        this.restClient = RestClient.builder()
                .baseUrl(properties.getLlm().getEndpoint())
                .build();
    }

    public String backend() {
        return canUseGemini() ? "gemini" : "lexical";
    }

    private boolean canUseGemini() {
        String key = properties.getLlm().getApiKey();
        return !geminiUnavailable && key != null && !key.isBlank();
    }

    // ------------------------------------------------------------- embedding

    public List<float[]> embed(List<String> texts) {
        if (texts.isEmpty()) {
            return List.of();
        }
        if (canUseGemini()) {
            try {
                return embedWithGemini(texts);
            } catch (Exception e) {
                log.warn("Gemini embedding failed ({}); falling back to lexical vectors.",
                        e.getMessage());
                geminiUnavailable = true;
            }
        }
        return texts.stream().map(VectorStore::lexicalEmbedding).toList();
    }

    private List<float[]> embedWithGemini(List<String> texts) throws Exception {
        List<float[]> vectors = new ArrayList<>(texts.size());
        String model = properties.getLlm().getEmbeddingModel();

        // One request per chunk: batchEmbedContents support varies by model, and
        // a partial failure here should not poison the whole index.
        for (String text : texts) {
            ObjectNode request = objectMapper.createObjectNode();
            request.putObject("content").putArray("parts").addObject().put("text", text);

            String body = restClient.post()
                    .uri("/{model}:embedContent?key={key}", model, properties.getLlm().getApiKey())
                    .header("Content-Type", "application/json")
                    .body(objectMapper.writeValueAsString(request))
                    .retrieve()
                    .body(String.class);

            JsonNode values = objectMapper.readTree(body).path("embedding").path("values");
            if (!values.isArray() || values.isEmpty()) {
                throw new IllegalStateException("Gemini returned no embedding values");
            }
            float[] vector = new float[values.size()];
            for (int i = 0; i < values.size(); i++) {
                vector[i] = (float) values.get(i).asDouble();
            }
            vectors.add(vector);
        }
        return vectors;
    }

    /** Deterministic hashed bag-of-tokens vector, L2-normalised. */
    static float[] lexicalEmbedding(String text) {
        float[] vector = new float[LEXICAL_DIMENSIONS];
        for (String token : tokenize(text)) {
            byte[] digest = md5(token);
            int index = Math.floorMod(
                    ((digest[0] & 0xFF) << 24) | ((digest[1] & 0xFF) << 16)
                            | ((digest[2] & 0xFF) << 8) | (digest[3] & 0xFF),
                    LEXICAL_DIMENSIONS);
            vector[index] += (digest[4] % 2 == 0) ? 1f : -1f;
        }
        double norm = 0;
        for (float value : vector) {
            norm += value * value;
        }
        norm = Math.sqrt(norm);
        if (norm > 0) {
            for (int i = 0; i < vector.length; i++) {
                vector[i] /= (float) norm;
            }
        }
        return vector;
    }

    /** Split identifiers into sub-tokens so snake_case and camelCase both match. */
    static List<String> tokenize(String text) {
        List<String> tokens = new ArrayList<>();
        if (text == null) {
            return tokens;
        }
        Matcher matcher = TOKEN.matcher(text);
        while (matcher.find()) {
            String raw = matcher.group();
            String lowered = raw.toLowerCase(Locale.ROOT);
            tokens.add(lowered);
            for (String part : lowered.split("_")) {
                if (!part.isEmpty()) {
                    tokens.add(part);
                }
            }
            Matcher camel = CAMEL.matcher(raw);
            while (camel.find()) {
                tokens.add(camel.group().toLowerCase(Locale.ROOT));
            }
        }
        return tokens;
    }

    private static byte[] md5(String value) {
        try {
            return MessageDigest.getInstance("MD5").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException("MD5 unavailable", e);
        }
    }

    static double cosineSimilarity(float[] a, float[] b) {
        if (a == null || b == null || a.length != b.length || a.length == 0) {
            return 0;
        }
        double dot = 0, normA = 0, normB = 0;
        for (int i = 0; i < a.length; i++) {
            dot += a[i] * b[i];
            normA += a[i] * a[i];
            normB += b[i] * b[i];
        }
        return (normA == 0 || normB == 0) ? 0 : dot / (Math.sqrt(normA) * Math.sqrt(normB));
    }

    // -------------------------------------------------------------- indexing

    public record Chunk(String filePath, String symbolName, String symbolType,
                        int startLine, int endLine, String content) {
    }

    /** One chunk per symbol, plus a whole-file chunk for files with no symbols. */
    List<Chunk> chunkWorkspace(String workspacePath) {
        List<Chunk> chunks = new ArrayList<>();
        Map<String, List<CodeSymbol>> byFile = new LinkedHashMap<>();

        for (CodeSymbol symbol : codeIntelligence.extractSymbols(workspacePath)) {
            byFile.computeIfAbsent(symbol.file(), key -> new ArrayList<>()).add(symbol);
        }

        for (String filePath : fileTools.listFilesRecursive(workspacePath)) {
            String content;
            try {
                content = fileTools.readFileSafe(workspacePath, filePath, 5000);
            } catch (Exception e) {
                continue;
            }
            String[] lines = content.split("\n", -1);
            List<CodeSymbol> symbols = byFile.getOrDefault(filePath, List.of());

            if (symbols.isEmpty()) {
                if (!content.isBlank()) {
                    chunks.add(new Chunk(filePath, null, "file", 1, lines.length,
                            filePath + "\n" + truncate(content)));
                }
                continue;
            }

            List<CodeSymbol> ordered = new ArrayList<>(symbols);
            ordered.sort(Comparator.comparingInt(CodeSymbol::line));

            for (int i = 0; i < ordered.size(); i++) {
                CodeSymbol symbol = ordered.get(i);
                int start = Math.max(0, symbol.line() - 1);
                int end = (i + 1 < ordered.size())
                        ? Math.max(start, ordered.get(i + 1).line() - 1)
                        : lines.length;

                StringBuilder body = new StringBuilder();
                for (int line = start; line < Math.min(end, lines.length); line++) {
                    body.append(lines[line]).append('\n');
                }
                if (body.toString().isBlank()) {
                    continue;
                }
                // Prefix the path and symbol so filename relevance still counts.
                chunks.add(new Chunk(filePath, symbol.name(), symbol.type(), start + 1, end,
                        "%s %s %s\n%s".formatted(filePath, symbol.type(), symbol.name(),
                                truncate(body.toString()))));
            }
        }
        return chunks;
    }

    private static String truncate(String text) {
        return text.length() <= MAX_CHUNK_CHARS ? text : text.substring(0, MAX_CHUNK_CHARS);
    }

    /** Embed and store every chunk in a workspace, replacing any previous index. */
    @Transactional
    public int indexWorkspace(String workspacePath, String repositoryId) {
        List<Chunk> chunks = chunkWorkspace(workspacePath);
        if (chunks.isEmpty()) {
            return 0;
        }

        List<float[]> vectors = embed(chunks.stream().map(Chunk::content).toList());
        String backend = backend();

        repository.deleteByWorkspacePath(workspacePath);

        List<CodeEmbeddingEntity> rows = new ArrayList<>(chunks.size());
        for (int i = 0; i < chunks.size() && i < vectors.size(); i++) {
            Chunk chunk = chunks.get(i);
            float[] vector = vectors.get(i);

            CodeEmbeddingEntity entity = new CodeEmbeddingEntity();
            entity.setRepositoryId(repositoryId);
            entity.setWorkspacePath(workspacePath);
            entity.setFilePath(chunk.filePath());
            entity.setSymbolName(chunk.symbolName());
            entity.setSymbolType(chunk.symbolType());
            entity.setStartLine(chunk.startLine());
            entity.setEndLine(chunk.endLine());
            entity.setContent(chunk.content().length() > MAX_STORED_CONTENT
                    ? chunk.content().substring(0, MAX_STORED_CONTENT) : chunk.content());
            entity.setEmbeddingJson(writeVector(vector));
            entity.setDimensions(vector.length);
            entity.setBackend(backend);
            rows.add(entity);
        }

        repository.saveAll(rows);
        log.info("Indexed {} chunks from {} using {} embeddings", rows.size(), workspacePath, backend);
        return rows.size();
    }

    // ---------------------------------------------------------------- search

    public record SearchHit(double score, String filePath, String symbolName,
                            String symbolType, int startLine, int endLine) {
    }

    @Transactional(readOnly = true)
    public List<SearchHit> search(String workspacePath, String query, int topK) {
        List<CodeEmbeddingEntity> rows = repository.findByWorkspacePath(workspacePath);
        if (rows.isEmpty()) {
            return List.of();
        }

        float[] queryVector = embed(List.of(query)).get(0);

        List<SearchHit> hits = new ArrayList<>(rows.size());
        for (CodeEmbeddingEntity row : rows) {
            float[] vector = readVector(row.getEmbeddingJson());
            // Vectors from different backends are not comparable; skip mismatches
            // rather than scoring nonsense.
            if (vector.length != queryVector.length) {
                continue;
            }
            hits.add(new SearchHit(cosineSimilarity(queryVector, vector), row.getFilePath(),
                    row.getSymbolName(), row.getSymbolType(), row.getStartLine(), row.getEndLine()));
        }

        hits.sort(Comparator.comparingDouble(SearchHit::score).reversed());
        return hits.subList(0, Math.min(topK, hits.size()));
    }

    /** Distinct file paths most relevant to the query, best first. */
    public List<String> findRelevantFiles(String workspacePath, String query, int topK) {
        LinkedHashSet<String> ordered = new LinkedHashSet<>();
        for (SearchHit hit : search(workspacePath, query, topK * 4)) {
            ordered.add(hit.filePath());
            if (ordered.size() >= topK) {
                break;
            }
        }
        return new ArrayList<>(ordered);
    }

    // --------------------------------------------------------------- codecs

    String writeVector(float[] vector) {
        ArrayNode array = objectMapper.createArrayNode();
        for (float value : vector) {
            array.add(value);
        }
        return array.toString();
    }

    float[] readVector(String json) {
        if (json == null || json.isBlank()) {
            return new float[0];
        }
        try {
            JsonNode node = objectMapper.readTree(json);
            if (!node.isArray()) {
                return new float[0];
            }
            float[] vector = new float[node.size()];
            for (int i = 0; i < node.size(); i++) {
                vector[i] = (float) node.get(i).asDouble();
            }
            return vector;
        } catch (Exception e) {
            return new float[0];
        }
    }
}
