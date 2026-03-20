package com.policy.enforcer.service;

import com.policy.enforcer.model.DocumentInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.List;

/**
 * Manages policy documents stored in the {@code docs/} directory relative to
 * the working directory (project root when run via {@code ./gradlew run}).
 *
 * <p>Thread-safe: individual filesystem operations are atomic at the OS level;
 * listing and deletion are safe for concurrent use.
 */
public class DocumentService {

    private static final Logger log = LoggerFactory.getLogger(DocumentService.class);
    private static final DateTimeFormatter ISO_FORMATTER =
            DateTimeFormatter.ISO_OFFSET_DATE_TIME.withZone(ZoneOffset.UTC);

    private final Path docsDir;

    public DocumentService() {
        this(Path.of("docs"));
    }

    /** Package-private constructor for testing with a custom directory. */
    DocumentService(Path docsDir) {
        this.docsDir = docsDir;
        ensureDocsDirExists();
    }

    /**
     * Returns metadata for every file currently in the docs directory,
     * sorted alphabetically by filename.
     */
    public List<DocumentInfo> listDocuments() {
        try (var stream = Files.list(docsDir)) {
            return stream
                    .filter(Files::isRegularFile)
                    .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                    .map(this::toDocumentInfo)
                    .toList();
        } catch (IOException e) {
            log.error("Failed to list documents in {}", docsDir, e);
            throw new DocumentServiceException("Failed to list documents", e);
        }
    }

    /**
     * Saves the uploaded content under the given filename in the docs directory.
     * If a file with the same name already exists it is overwritten.
     *
     * @return DocumentInfo for the newly saved file
     */
    public DocumentInfo saveDocument(String filename, InputStream content) {
        var sanitized = sanitizeFilename(filename);
        var target = docsDir.resolve(sanitized);
        try {
            Files.copy(content, target, StandardCopyOption.REPLACE_EXISTING);
            log.info("Saved document: {}", sanitized);
            return toDocumentInfo(target);
        } catch (IOException e) {
            log.error("Failed to save document {}", sanitized, e);
            throw new DocumentServiceException("Failed to save document: " + sanitized, e);
        }
    }

    /**
     * Deletes a document by name.
     *
     * @throws DocumentNotFoundException if no file with that name exists
     */
    public void deleteDocument(String name) {
        var sanitized = sanitizeFilename(name);
        var target = docsDir.resolve(sanitized);
        if (!Files.exists(target)) {
            throw new DocumentNotFoundException("Document not found: " + sanitized);
        }
        try {
            Files.delete(target);
            log.info("Deleted document: {}", sanitized);
        } catch (IOException e) {
            log.error("Failed to delete document {}", sanitized, e);
            throw new DocumentServiceException("Failed to delete document: " + sanitized, e);
        }
    }

    /** Returns the absolute path to the docs directory. */
    public Path getDocsDir() {
        return docsDir.toAbsolutePath();
    }

    // -------------------------------------------------------------------------
    // Private helpers
    // -------------------------------------------------------------------------

    private void ensureDocsDirExists() {
        try {
            Files.createDirectories(docsDir);
            log.debug("Docs directory ready: {}", docsDir.toAbsolutePath());
        } catch (IOException e) {
            log.error("Cannot create docs directory: {}", docsDir, e);
            throw new DocumentServiceException("Cannot initialise docs directory", e);
        }
    }

    private DocumentInfo toDocumentInfo(Path file) {
        try {
            var attrs = Files.readAttributes(file, BasicFileAttributes.class);
            var uploadedAt = ISO_FORMATTER.format(
                    Instant.ofEpochMilli(attrs.lastModifiedTime().toMillis()));
            return new DocumentInfo(file.getFileName().toString(), attrs.size(), uploadedAt);
        } catch (IOException e) {
            log.warn("Could not read attributes for {}", file, e);
            return new DocumentInfo(file.getFileName().toString(), -1L, "unknown");
        }
    }

    /**
     * Strips any path separators and leading dots from a filename to prevent
     * directory traversal attacks.
     */
    private static String sanitizeFilename(String filename) {
        var name = Path.of(filename).getFileName().toString();
        // reject names that start with a dot (hidden files) or are blank
        if (name.isBlank() || name.startsWith(".")) {
            throw new IllegalArgumentException("Invalid filename: " + filename);
        }
        return name;
    }

    // -------------------------------------------------------------------------
    // Exception types
    // -------------------------------------------------------------------------

    public static class DocumentServiceException extends RuntimeException {

        public DocumentServiceException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    public static class DocumentNotFoundException extends RuntimeException {

        public DocumentNotFoundException(String message) {
            super(message);
        }
    }
}
