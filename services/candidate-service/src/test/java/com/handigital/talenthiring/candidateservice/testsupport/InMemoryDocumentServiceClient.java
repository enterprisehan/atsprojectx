package com.handigital.talenthiring.candidateservice.testsupport;

import com.handigital.talenthiring.candidateservice.client.DocumentClientResponse;
import com.handigital.talenthiring.candidateservice.client.DocumentServiceClient;
import com.handigital.talenthiring.candidateservice.client.DownloadedDocument;
import com.handigital.talenthiring.candidateservice.exception.ResumeNotFoundException;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Stand-in for document-service in full-context tests, so résumé
 * upload/download/delete round-trips stay inside the test JVM instead of
 * writing to whatever document-service happens to be running on the
 * developer's machine (its document_db and ./storage).
 */
public class InMemoryDocumentServiceClient implements DocumentServiceClient {

    private record StoredDocument(byte[] data, String originalFilename, String contentType) {
    }

    private final Map<UUID, StoredDocument> documents = new ConcurrentHashMap<>();

    @Override
    public DocumentClientResponse uploadDocument(String ownerId, String originalFilename, String contentType,
                                                 byte[] content, String authorization) {
        UUID documentId = UUID.randomUUID();
        documents.put(documentId, new StoredDocument(content.clone(), originalFilename, contentType));
        return new DocumentClientResponse(documentId, originalFilename, contentType, (long) content.length, null);
    }

    @Override
    public DownloadedDocument downloadDocument(UUID documentId, String authorization) {
        StoredDocument document = documents.get(documentId);
        if (document == null) {
            throw new ResumeNotFoundException("Document not found: " + documentId);
        }
        return new DownloadedDocument(document.data().clone(), document.originalFilename(),
                document.contentType(), (long) document.data().length);
    }

    @Override
    public void deleteDocument(UUID documentId, String authorization) {
        documents.remove(documentId);
    }
}
