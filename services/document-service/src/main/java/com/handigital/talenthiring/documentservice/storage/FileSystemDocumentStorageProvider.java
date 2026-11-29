package com.handigital.talenthiring.documentservice.storage;

import com.handigital.talenthiring.documentservice.exception.DocumentStorageException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;

/**
 * Ported verbatim from application-service. Local filesystem storage — the
 * existing implementation never used S3/GCS/Azure Blob, so none is introduced
 * here; storage modernization is out of scope for this extraction.
 */
@Component
public class FileSystemDocumentStorageProvider implements DocumentStorageProvider {

    private final Path rootPath;

    public FileSystemDocumentStorageProvider(
            @Value("${document.storage.local.root-dir:./storage}") String rootDir
    ) {
        this.rootPath = Paths.get(rootDir).toAbsolutePath().normalize();
        try {
            Files.createDirectories(this.rootPath);
        } catch (IOException e) {
            throw new DocumentStorageException("Failed to initialize document storage directory: " + rootDir, e);
        }
    }

    @Override
    public void store(String storageKey, InputStream inputStream, long size, String contentType) {
        Path targetPath = resolvePath(storageKey);
        try {
            Files.createDirectories(targetPath.getParent());
            Files.copy(inputStream, targetPath, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new DocumentStorageException("Failed to store document file for key: " + storageKey, e);
        }
    }

    @Override
    public InputStream load(String storageKey) {
        Path targetPath = resolvePath(storageKey);
        if (!Files.exists(targetPath) || !Files.isRegularFile(targetPath)) {
            throw new DocumentStorageException("Document file does not exist on storage: " + storageKey);
        }
        try {
            return Files.newInputStream(targetPath);
        } catch (IOException e) {
            throw new DocumentStorageException("Failed to read document file for key: " + storageKey, e);
        }
    }

    @Override
    public void delete(String storageKey) {
        Path targetPath = resolvePath(storageKey);
        try {
            Files.deleteIfExists(targetPath);
        } catch (IOException e) {
            throw new DocumentStorageException("Failed to delete document file for key: " + storageKey, e);
        }
    }

    @Override
    public boolean exists(String storageKey) {
        Path targetPath = resolvePath(storageKey);
        return Files.exists(targetPath) && Files.isRegularFile(targetPath);
    }

    private Path resolvePath(String storageKey) {
        String normalizedKey = storageKey.startsWith("/") || storageKey.startsWith("\\")
                ? storageKey.substring(1)
                : storageKey;
        Path resolved = rootPath.resolve(normalizedKey).normalize();
        if (!resolved.startsWith(rootPath)) {
            throw new DocumentStorageException("Invalid storage key detected (path traversal attempt): " + storageKey);
        }
        return resolved;
    }
}
