package com.handigital.talenthiring.documentservice.storage;

import com.handigital.talenthiring.documentservice.exception.DocumentStorageException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * storageKey is always server-generated (see DocumentServiceImpl.uploadBytes)
 * — nothing in the public API lets a caller supply one. This still verifies
 * the storage provider itself rejects an attempt to escape its root, as a
 * second line of defense.
 */
class FileSystemDocumentStorageProviderTest {

    @TempDir
    Path tempDir;

    private FileSystemDocumentStorageProvider provider(Path root) {
        return new FileSystemDocumentStorageProvider(root.toString());
    }

    @Test
    void store_and_load_roundTripsBytesForAWellFormedKey() {
        FileSystemDocumentStorageProvider storage = provider(tempDir);
        byte[] content = "hello storage provider".getBytes(StandardCharsets.UTF_8);

        storage.store("tenants/t1/candidates/c1/documents/doc1.pdf",
                new ByteArrayInputStream(content), content.length, "application/pdf");

        try (InputStream loaded = storage.load("tenants/t1/candidates/c1/documents/doc1.pdf")) {
            assertEquals("hello storage provider", new String(loaded.readAllBytes(), StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    @Test
    void store_relativePathTraversal_isRejected() {
        FileSystemDocumentStorageProvider storage = provider(tempDir);
        byte[] content = "malicious".getBytes(StandardCharsets.UTF_8);

        assertThrows(DocumentStorageException.class, () ->
                storage.store("../../../../etc/passwd", new ByteArrayInputStream(content), content.length, "text/plain")
        );

        // Nothing must have been written outside the storage root.
        assertTrue(Files.notExists(tempDir.getParent().resolve("etc/passwd")));
    }

    @Test
    void load_relativePathTraversal_isRejected() {
        FileSystemDocumentStorageProvider storage = provider(tempDir);

        assertThrows(DocumentStorageException.class, () ->
                storage.load("../../../../etc/passwd")
        );
    }

    @Test
    void delete_relativePathTraversal_isRejected() {
        FileSystemDocumentStorageProvider storage = provider(tempDir);

        assertThrows(DocumentStorageException.class, () ->
                storage.delete("../outside-root.txt")
        );
    }

    @Test
    void load_missingFile_throwsDocumentStorageException() {
        FileSystemDocumentStorageProvider storage = provider(tempDir);

        assertThrows(DocumentStorageException.class, () ->
                storage.load("tenants/t1/candidates/c1/documents/never-uploaded.pdf")
        );
    }
}
