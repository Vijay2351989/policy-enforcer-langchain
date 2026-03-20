package com.policy.enforcer.api;

import com.policy.enforcer.service.DocumentService;
import com.policy.enforcer.service.DocumentService.DocumentNotFoundException;
import com.policy.enforcer.service.DocumentService.DocumentServiceException;
import com.policy.enforcer.service.EmbeddingService;
import io.javalin.http.Context;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;

/**
 * HTTP handler for the Setup module.
 *
 * <p>Routes (registered externally in Main.java):
 * <ul>
 *   <li>GET    /api/documents            — list all policy documents
 *   <li>POST   /api/documents            — upload a new policy document (multipart, field "file")
 *   <li>DELETE /api/documents/{name}     — delete a policy document by name
 *   <li>POST   /api/embeddings/create    — create/rebuild vector embeddings from the docs/ folder
 *   <li>GET    /api/embeddings/status    — query whether the embedding store is ready
 * </ul>
 *
 * <p>This controller is stateless; all state lives in {@link DocumentService}
 * and {@link EmbeddingService}.
 */
public class DocumentController {

    private static final Logger log = LoggerFactory.getLogger(DocumentController.class);

    private final DocumentService documentService;
    private final EmbeddingService embeddingService;

    public DocumentController() {
        this(new DocumentService(), EmbeddingService.getInstance());
    }

    /** Package-private constructor for testing with injected services. */
    DocumentController(DocumentService documentService, EmbeddingService embeddingService) {
        this.documentService = documentService;
        this.embeddingService = embeddingService;
    }

    // -------------------------------------------------------------------------
    // Document endpoints
    // -------------------------------------------------------------------------

    /**
     * GET /api/documents
     *
     * <p>Returns a JSON array of {@code DocumentInfo} records for every file in
     * the {@code docs/} folder, sorted alphabetically.
     */
    public void list(Context ctx) {
        try {
            var documents = documentService.listDocuments();
            ctx.status(200).json(documents);
        } catch (DocumentServiceException e) {
            log.error("Failed to list documents", e);
            ctx.status(500).json(Map.of("error", "Failed to list documents: " + e.getMessage()));
        }
    }

    /**
     * POST /api/documents
     *
     * <p>Expects a multipart form upload with a field named {@code file}.
     * Saves the file to the {@code docs/} folder and returns the
     * {@code DocumentInfo} of the newly saved file.
     */
    public void upload(Context ctx) {
        var uploadedFile = ctx.uploadedFile("file");
        if (uploadedFile == null) {
            ctx.status(400).json(Map.of("error", "Missing multipart field 'file'"));
            return;
        }

        var filename = uploadedFile.filename();
        if (filename == null || filename.isBlank()) {
            ctx.status(400).json(Map.of("error", "Uploaded file has no filename"));
            return;
        }

        try (var inputStream = uploadedFile.content()) {
            var saved = documentService.saveDocument(filename, inputStream);
            log.info("Document uploaded: {}", filename);
            ctx.status(201).json(saved);
        } catch (IllegalArgumentException e) {
            log.warn("Invalid filename rejected on upload: {}", filename);
            ctx.status(400).json(Map.of("error", e.getMessage()));
        } catch (DocumentServiceException e) {
            log.error("Failed to save uploaded document: {}", filename, e);
            ctx.status(500).json(Map.of("error", "Failed to save document: " + e.getMessage()));
        } catch (Exception e) {
            log.error("Unexpected error uploading document: {}", filename, e);
            ctx.status(500).json(Map.of("error", "Unexpected error: " + e.getMessage()));
        }
    }

    /**
     * DELETE /api/documents/{name}
     *
     * <p>Deletes the named document from the {@code docs/} folder.
     * Returns 204 No Content on success, 404 if the file does not exist.
     */
    public void delete(Context ctx) {
        var name = ctx.pathParam("name");
        try {
            documentService.deleteDocument(name);
            log.info("Document deleted: {}", name);
            ctx.status(204);
        } catch (DocumentNotFoundException e) {
            ctx.status(404).json(Map.of("error", e.getMessage()));
        } catch (IllegalArgumentException e) {
            ctx.status(400).json(Map.of("error", e.getMessage()));
        } catch (DocumentServiceException e) {
            log.error("Failed to delete document: {}", name, e);
            ctx.status(500).json(Map.of("error", "Failed to delete document: " + e.getMessage()));
        }
    }

    // -------------------------------------------------------------------------
    // Embedding endpoints
    // -------------------------------------------------------------------------

    /**
     * POST /api/embeddings/create
     *
     * <p>Triggers a full rebuild of the vector store from all documents in
     * {@code docs/}. This is a potentially slow operation (30–60 s for local
     * model). Returns {@code {"status":"created","chunkCount":N}} on success.
     *
     * <p>The endpoint blocks until embedding is complete. Frontend should show
     * a spinner and set a generous HTTP timeout (e.g. 120 s).
     */
    public void createEmbeddings(Context ctx) {
        log.info("Embedding creation requested");
        try {
            int count = embeddingService.createEmbeddings();
            log.info("Embedding creation complete: {} chunks", count);
            ctx.status(200).json(Map.of("status", "created", "chunkCount", count));
        } catch (EmbeddingService.EmbeddingServiceException e) {
            log.error("Embedding creation failed", e);
            ctx.status(500).json(Map.of("error", "Embedding creation failed: " + e.getMessage()));
        }
    }

    /**
     * GET /api/embeddings/status
     *
     * <p>Returns the current readiness of the embedding store.
     * Response: {@code {"exists":true,"chunkCount":N}} or {@code {"exists":false}}.
     */
    public void embeddingStatus(Context ctx) {
        boolean ready = embeddingService.isStoreReady();
        if (ready) {
            ctx.status(200).json(Map.of("exists", true, "chunkCount", embeddingService.getChunkCount()));
        } else {
            ctx.status(200).json(Map.of("exists", false));
        }
    }
}
