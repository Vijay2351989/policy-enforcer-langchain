package com.policy.enforcer.service;

import com.policy.enforcer.model.PolicyChunk;
import dev.langchain4j.data.document.Document;
import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.document.splitter.DocumentSplitters;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.embedding.onnx.allminilml6v2q.AllMiniLmL6V2QuantizedEmbeddingModel;
import dev.langchain4j.store.embedding.EmbeddingMatch;
import dev.langchain4j.store.embedding.EmbeddingSearchRequest;
import dev.langchain4j.store.embedding.inmemory.InMemoryEmbeddingStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Singleton service responsible for creating and querying vector embeddings
 * of policy documents.
 *
 * <p>Uses {@link AllMiniLmL6V2QuantizedEmbeddingModel} for fully local, no-API-key
 * embedding generation. The vector store is persisted to {@code vectorstore.json}
 * at the project root so embeddings survive application restarts.
 *
 * <p>Thread-safety: {@link #createEmbeddings()} is guarded by {@code storeLock} to
 * prevent concurrent rebuilds. {@link #search} acquires the same lock to ensure
 * it always operates on a consistent store reference. {@link #indexDocument} is also
 * synchronised so individual document indexing from the Enforcer pipeline is safe
 * under concurrent calls.
 */
public class EmbeddingService {

    private static final Logger log = LoggerFactory.getLogger(EmbeddingService.class);
    private static final Path VECTOR_STORE_PATH = Path.of("vectorstore.json");
    private static final EmbeddingService INSTANCE = new EmbeddingService();
    private static final int CHUNK_SIZE = 500;
    private static final int CHUNK_OVERLAP = 100;
    /** Minimum relevance score (cosine similarity) for a chunk to be considered a match. */
    public static final double RELEVANCE_THRESHOLD = 0.80;

    private final EmbeddingModel embeddingModel;

    /**
     * The live store. Written and read under {@code storeLock}.
     */
    private volatile InMemoryEmbeddingStore<TextSegment> embeddingStore;
    private final AtomicInteger chunkCount = new AtomicInteger(0);

    private final Object storeLock = new Object();

    private EmbeddingService() {
        log.info("Initialising local embedding model (AllMiniLmL6V2Quantized)");
        this.embeddingModel = new AllMiniLmL6V2QuantizedEmbeddingModel();
        this.embeddingStore = loadOrCreateStore();
    }

    public static EmbeddingService getInstance() {
        return INSTANCE;
    }

    // -------------------------------------------------------------------------
    // Setup module API
    // -------------------------------------------------------------------------

    /**
     * Reads every file from the {@code docs/} directory, splits them into overlapping
     * chunks, embeds each chunk, and replaces the in-memory store. The store is then
     * persisted to {@code vectorstore.json}.
     *
     * @return total number of embedded chunks
     */
    public int createEmbeddings() {
        var docsDir = Path.of("docs");
        if (!Files.isDirectory(docsDir)) {
            throw new EmbeddingServiceException(
                    "docs/ directory not found at: " + docsDir.toAbsolutePath());
        }

        List<Path> docFiles = collectDocFiles(docsDir);
        if (docFiles.isEmpty()) {
            log.warn("No documents found in docs/ — nothing to embed");
            synchronized (storeLock) {
                embeddingStore = new InMemoryEmbeddingStore<>();
                chunkCount.set(0);
            }
            return 0;
        }

        log.info("Creating embeddings for {} document(s)...", docFiles.size());

        // Build a fresh store to avoid accumulating stale entries on repeated calls.
        var freshStore = new InMemoryEmbeddingStore<TextSegment>();
        var splitter = DocumentSplitters.recursive(CHUNK_SIZE, CHUNK_OVERLAP);
        int total = 0;

        for (var file : docFiles) {
            total += embedFile(file, splitter, freshStore);
        }

        synchronized (storeLock) {
            embeddingStore = freshStore;
            chunkCount.set(total);
        }

        persistStore(freshStore);

        log.info("Embedding complete: {} chunks from {} document(s)", total, docFiles.size());
        return total;
    }

    /**
     * Returns {@code true} when at least one chunk is present in the embedding store.
     */
    public boolean isStoreReady() {
        return chunkCount.get() > 0;
    }

    /**
     * Returns the number of chunks currently in the embedding store.
     */
    public int getChunkCount() {
        return chunkCount.get();
    }

    // -------------------------------------------------------------------------
    // Enforcer module API  (kept for backwards compatibility)
    // -------------------------------------------------------------------------

    /**
     * Index a single policy document into the embedding store.
     *
     * <p>The document is split into overlapping chunks and added to the current store.
     * Unlike {@link #createEmbeddings()}, this method <em>appends</em> to the existing
     * store rather than replacing it.
     *
     * @param content    raw text content of the policy document
     * @param sourceName human-readable identifier (e.g. file name)
     */
    public void indexDocument(String content, String sourceName) {
        log.info("Indexing document: {}", sourceName);

        var document = Document.from(content, Metadata.from("source", sourceName));
        var splitter = DocumentSplitters.recursive(CHUNK_SIZE, CHUNK_OVERLAP);
        var segments = splitter.split(document);

        log.debug("Document '{}' split into {} segments", sourceName, segments.size());

        List<Embedding> embeddings = embeddingModel.embedAll(segments).content();

        synchronized (storeLock) {
            embeddingStore.addAll(embeddings, segments);
            chunkCount.addAndGet(segments.size());
        }

        log.info("Indexed {} segments from '{}'", segments.size(), sourceName);
    }

    /**
     * Remove all indexed content and reset the store to empty.
     */
    public void resetStore() {
        synchronized (storeLock) {
            log.warn("Resetting embedding store — all indexed content will be lost");
            embeddingStore = new InMemoryEmbeddingStore<>();
            chunkCount.set(0);
        }
    }

    // -------------------------------------------------------------------------
    // Search
    // -------------------------------------------------------------------------

    /**
     * Embeds {@code query} and searches the store for the most relevant policy chunks.
     *
     * @param query      natural-language query text
     * @param maxResults maximum number of chunks to return
     * @return ordered list of matching {@link PolicyChunk}s, most relevant first
     * @throws IllegalStateException if the store has no entries
     */
    public List<PolicyChunk> search(String query, int maxResults) {
        return search(query, maxResults, RELEVANCE_THRESHOLD);
    }

    /**
     * Embeds {@code query} and searches the store for the most relevant policy chunks
     * above the supplied {@code minScore} threshold.
     *
     * @param query      natural-language query text
     * @param maxResults maximum number of chunks to return
     * @param minScore   minimum cosine similarity (0–1); use {@link #RELEVANCE_THRESHOLD} for default
     * @return ordered list of matching {@link PolicyChunk}s, most relevant first
     */
    public List<PolicyChunk> search(String query, int maxResults, double minScore) {
        if (!isStoreReady()) {
            throw new IllegalStateException(
                    "Embedding store is not ready. Please create embeddings first.");
        }

        log.debug("Searching embedding store: query='{}', maxResults={}, minScore={}", query, maxResults, minScore);

        var queryEmbedding = embeddingModel.embed(query).content();
        var request = EmbeddingSearchRequest.builder()
                .queryEmbedding(queryEmbedding)
                .maxResults(maxResults)
                .minScore(minScore)
                .build();

        List<EmbeddingMatch<TextSegment>> matches;
        synchronized (storeLock) {
            matches = embeddingStore.search(request).matches();
        }

        var results = new ArrayList<PolicyChunk>(matches.size());
        for (var match : matches) {
            var segment = match.embedded();
            var source = segment.metadata().getString("source");
            results.add(new PolicyChunk(
                    UUID.randomUUID().toString(),
                    segment.text(),
                    source != null ? source : "unknown",
                    match.score()
            ));
        }

        log.debug("Search returned {} results", results.size());
        return results;
    }

    // -------------------------------------------------------------------------
    // Private helpers
    // -------------------------------------------------------------------------

    private InMemoryEmbeddingStore<TextSegment> loadOrCreateStore() {
        if (Files.exists(VECTOR_STORE_PATH)) {
            try {
                log.info("Loading existing vector store from {}",
                        VECTOR_STORE_PATH.toAbsolutePath());
                var store = InMemoryEmbeddingStore.<TextSegment>fromFile(
                        VECTOR_STORE_PATH.toString());
                int estimated = estimateChunkCount(store);
                chunkCount.set(estimated);
                log.info("Vector store loaded, estimated {} chunks", estimated);
                return store;
            } catch (Exception e) {
                log.warn("Failed to load existing vector store, starting fresh: {}",
                        e.getMessage());
            }
        }
        log.info("No existing vector store found — starting with empty store");
        return new InMemoryEmbeddingStore<>();
    }

    /**
     * Estimates the chunk count from a newly loaded store by requesting a large
     * result set. This is a heuristic for the initial load; the accurate count
     * is set by {@link #createEmbeddings()}.
     */
    private int estimateChunkCount(InMemoryEmbeddingStore<TextSegment> store) {
        try {
            var probe = embeddingModel.embed("policy").content();
            var request = EmbeddingSearchRequest.builder()
                    .queryEmbedding(probe)
                    .maxResults(10000)
                    .build();
            return store.search(request).matches().size();
        } catch (Exception e) {
            log.debug("Could not estimate chunk count from loaded store; marking as non-zero", e);
            return 1;
        }
    }

    private int embedFile(Path file,
                          dev.langchain4j.data.document.DocumentSplitter splitter,
                          InMemoryEmbeddingStore<TextSegment> store) {
        try {
            var content = Files.readString(file);
            var sourceName = file.getFileName().toString();
            var metadata = Metadata.from("source", sourceName);
            var document = Document.from(content, metadata);

            var segments = splitter.split(document);
            if (segments.isEmpty()) {
                log.warn("No segments produced for file: {}", sourceName);
                return 0;
            }

            List<Embedding> embeddings = embeddingModel.embedAll(segments).content();
            store.addAll(embeddings, segments);

            log.debug("Embedded {} chunks from {}", segments.size(), sourceName);
            return segments.size();
        } catch (IOException e) {
            log.error("Failed to read file for embedding: {}", file, e);
            throw new EmbeddingServiceException(
                    "Failed to embed file: " + file.getFileName(), e);
        }
    }

    private List<Path> collectDocFiles(Path docsDir) {
        try (var stream = Files.list(docsDir)) {
            return stream
                    .filter(Files::isRegularFile)
                    .toList();
        } catch (IOException e) {
            log.error("Failed to list docs directory: {}", docsDir, e);
            throw new EmbeddingServiceException("Failed to read docs directory", e);
        }
    }

    private void persistStore(InMemoryEmbeddingStore<TextSegment> store) {
        try {
            store.serializeToFile(VECTOR_STORE_PATH.toString());
            log.info("Vector store persisted to {}", VECTOR_STORE_PATH.toAbsolutePath());
        } catch (Exception e) {
            // Non-fatal — embeddings remain in memory for this session.
            log.error("Failed to persist vector store to {}; "
                    + "embeddings will be lost on restart", VECTOR_STORE_PATH, e);
        }
    }

    // -------------------------------------------------------------------------
    // Exception type
    // -------------------------------------------------------------------------

    public static class EmbeddingServiceException extends RuntimeException {

        public EmbeddingServiceException(String message) {
            super(message);
        }

        public EmbeddingServiceException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
