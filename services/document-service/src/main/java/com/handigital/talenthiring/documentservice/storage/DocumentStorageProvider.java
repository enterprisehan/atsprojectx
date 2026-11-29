package com.handigital.talenthiring.documentservice.storage;

import java.io.InputStream;

public interface DocumentStorageProvider {

    void store(String storageKey, InputStream inputStream, long size, String contentType);

    InputStream load(String storageKey);

    void delete(String storageKey);

    boolean exists(String storageKey);
}
