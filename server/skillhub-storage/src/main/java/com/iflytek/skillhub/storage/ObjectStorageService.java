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

    /** Controls new versions only. Existing versions always keep their recorded keys. */
    default boolean readableSkillPaths() { return false; }

    /** Same-provider copy for independent, readable promotion destinations. */
    default void copyObject(String source, String target) {
        throw new UnsupportedOperationException("Object copies are unavailable");
    }

    /** Optional installation location. Never include credentials or a signed URL. */
    default Optional<String> installationDirectory(String manifestKey) {
        return Optional.empty();
    }

    /** Only invoked for authorized, installable discovery results. */
    default Optional<String> persistedBundleUri(String key) { return Optional.empty(); }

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
