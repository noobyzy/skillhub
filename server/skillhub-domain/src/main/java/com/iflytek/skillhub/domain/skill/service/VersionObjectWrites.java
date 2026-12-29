package com.iflytek.skillhub.domain.skill.service;

import com.iflytek.skillhub.storage.ObjectStorageService;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Register only fresh destination keys, before each write, so rollback can clean even timed-out calls. */
public final class VersionObjectWrites {
    private static final Logger log = LoggerFactory.getLogger(VersionObjectWrites.class);

    private VersionObjectWrites() {}

    public static List<String> track(String namespaceSlug, String slug, ObjectStorageService objectStorageService,
                                     SkillStorageDeletionCompensationService compensationService) {
        List<String> uploadedKeys = new ArrayList<>();
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCompletion(int result) {
                    if (result != STATUS_COMMITTED && !uploadedKeys.isEmpty()) {
                        try {
                            objectStorageService.deleteObjects(List.copyOf(uploadedKeys));
                        } catch (RuntimeException failure) {
                            // Keys contain fresh version IDs only. A failed cleanup must never expose provider secrets.
                            try {
                                compensationService.recordRollbackFailure(namespaceSlug, slug,
                                        List.copyOf(uploadedKeys), failure.getClass().getSimpleName());
                            } catch (RuntimeException compensationFailure) {
                                log.warn("Failed to record rolled-back publication cleanup, failureType={}",
                                        compensationFailure.getClass().getSimpleName());
                            }
                            log.warn("Failed to clean rolled-back publication objects, failureType={}",
                                    failure.getClass().getSimpleName());
                        }
                    }
                }
            });
        }
        return uploadedKeys;
    }
}
