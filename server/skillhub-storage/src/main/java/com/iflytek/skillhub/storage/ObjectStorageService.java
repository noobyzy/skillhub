package com.iflytek.skillhub.storage;

import java.io.InputStream;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Storage abstraction for binary skill assets and bundles regardless of the backing provider.
 */
public interface ObjectStorageService {
    void putObject(String key, InputStream data, long size, String contentType);
    InputStream getObject(String key);
    void deleteObject(String key);
    void deleteObjects(List<String> keys);
    boolean exists(String key);
    ObjectMetadata getMetadata(String key);
    String generatePresignedUrl(String key, Duration expiry, String downloadFilename);

    /** Optional installation location. Never include credentials or a signed URL. */
    default Optional<String> installationDirectory(String manifestKey) {
        return Optional.empty();
    }

    default Optional<PresignedUpload> presignPut(String key, Duration expiry) {
        return Optional.empty();
    }

    /** Positive existence hints only. Unlisted keys still require an individual exists check. */
    default Set<String> listedKeys(String prefix, int maxObjects) {
        return Set.of();
    }

    default Optional<StoragePrefixUsage> listPrefixUsage(String prefix, int maxObjects) {
        return Optional.empty();
    }
}
