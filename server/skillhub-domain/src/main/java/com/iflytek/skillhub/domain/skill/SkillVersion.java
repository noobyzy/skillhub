package com.iflytek.skillhub.domain.skill;

import jakarta.persistence.*;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "skill_version")
public class SkillVersion {

    private static final int MAX_DIRECTORY_LENGTH = 384;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "skill_id", nullable = false)
    private Long skillId;

    @Column(nullable = false, length = 64)
    private String version;

    // A publication-time snapshot. Renames and configuration changes cannot move existing data.
    @Column(name = "storage_directory", length = MAX_DIRECTORY_LENGTH)
    private String storageDirectory;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private SkillVersionStatus status;

    @Column(columnDefinition = "TEXT")
    private String changelog;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "parsed_metadata_json", columnDefinition = "jsonb")
    private String parsedMetadataJson;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "manifest_json", columnDefinition = "jsonb")
    private String manifestJson;

    @Enumerated(EnumType.STRING)
    @Column(name = "requested_visibility", length = 20)
    private SkillVisibility requestedVisibility;

    @Column(name = "github_sync_ingestion_id")
    private UUID githubSyncIngestionId;

    @Column(name = "github_sync_revision")
    private Integer githubSyncRevision;

    @Column(name = "file_count", nullable = false)
    private Integer fileCount = 0;

    @Column(name = "total_size", nullable = false)
    private Long totalSize = 0L;

    @Column(name = "published_at")
    private Instant publishedAt;

    @Column(name = "bundle_ready", nullable = false)
    private boolean bundleReady;

    @Column(name = "download_ready", nullable = false)
    private boolean downloadReady;

    @Column(name = "yanked_at")
    private Instant yankedAt;

    @Column(name = "yanked_by", length = 128)
    private String yankedBy;

    @Column(name = "yank_reason", columnDefinition = "TEXT")
    private String yankReason;

    @Column(name = "created_by", nullable = false)
    private String createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected SkillVersion() {
    }

    public SkillVersion(Long skillId, String version, String createdBy) {
        this.skillId = skillId;
        this.version = version;
        this.createdBy = createdBy;
        this.status = SkillVersionStatus.DRAFT;
    }

    @PrePersist
    protected void onCreate() {
        createdAt = Instant.now(Clock.systemUTC());
    }

    public void assignStorageDirectory(String namespace, String slug, String declaredName) {
        if (storageDirectory != null || id == null || skillId == null) {
            throw new IllegalStateException("A storage directory requires a new persisted version");
        }
        // A replacement of the same version must not reuse keys pending rollback or deletion.
        String prefix = segment(namespace) + "/" + id + "/" + segment(version) + "/";
        storageDirectory = prefix + (canUseDeclaredName(declaredName, prefix) ? declaredName : segment(slug));
    }

    private static boolean canUseDeclaredName(String name, String prefix) {
        return name != null && prefix.length() + name.length() <= MAX_DIRECTORY_LENGTH
                && name.matches("[\\p{L}\\p{N}._+-][\\p{L}\\p{N}\\p{M}._+ -]*")
                && !name.endsWith(".") && !name.endsWith(" ")
                && name.getBytes(StandardCharsets.UTF_8).length <= 255;
    }

    private static String segment(String name) {
        if (name == null || name.isBlank() || name.equals(".") || name.equals("..")) {
            throw new IllegalArgumentException("Invalid storage directory segment");
        }
        return name.replaceAll("[^a-zA-Z0-9._+-]", "_");
    }

    private static String directory(Long skillId, Long versionId, String stored) {
        return stored == null ? skillId + "/" + versionId : stored;
    }

    public String fileStoragePrefix() {
        return "skills/" + directory(skillId, id, storageDirectory) + "/";
    }

    public String bundleStorageKey() {
        return bundleStorageKey(skillId, id, storageDirectory);
    }

    public static String bundleStorageKey(Long skillId, Long versionId, String stored) {
        return "packages/" + directory(skillId, versionId, stored) + "/bundle.zip";
    }

    // Getters
    public Long getId() {
        return id;
    }

    public Long getSkillId() {
        return skillId;
    }

    public String getVersion() {
        return version;
    }

    public SkillVersionStatus getStatus() {
        return status;
    }

    public String getChangelog() {
        return changelog;
    }

    public String getParsedMetadataJson() {
        return parsedMetadataJson;
    }

    public String getManifestJson() {
        return manifestJson;
    }

    public SkillVisibility getRequestedVisibility() {
        return requestedVisibility;
    }

    public UUID getGithubSyncIngestionId() {
        return githubSyncIngestionId;
    }

    public Integer getGithubSyncRevision() {
        return githubSyncRevision;
    }

    public void setGithubSyncIngestionId(UUID githubSyncIngestionId) {
        this.githubSyncIngestionId = githubSyncIngestionId;
    }

    public Integer getFileCount() {
        return fileCount;
    }

    public Long getTotalSize() {
        return totalSize;
    }

    public Instant getPublishedAt() {
        return publishedAt;
    }

    public boolean isBundleReady() {
        return bundleReady;
    }

    public boolean isDownloadReady() {
        return downloadReady;
    }

    public Instant getYankedAt() {
        return yankedAt;
    }

    public String getYankedBy() {
        return yankedBy;
    }

    public String getYankReason() {
        return yankReason;
    }

    public String getCreatedBy() {
        return createdBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    // Setters
    public void setStatus(SkillVersionStatus status) {
        this.status = status;
    }

    public void setChangelog(String changelog) {
        this.changelog = changelog;
    }

    public void setParsedMetadataJson(String parsedMetadataJson) {
        this.parsedMetadataJson = parsedMetadataJson;
    }

    public void setManifestJson(String manifestJson) {
        this.manifestJson = manifestJson;
    }

    public void setRequestedVisibility(SkillVisibility requestedVisibility) {
        this.requestedVisibility = requestedVisibility;
    }

    public void setFileCount(Integer fileCount) {
        this.fileCount = fileCount;
    }

    public void setTotalSize(Long totalSize) {
        this.totalSize = totalSize;
    }

    public void setPublishedAt(Instant publishedAt) {
        this.publishedAt = publishedAt;
    }

    public void setBundleReady(boolean bundleReady) {
        this.bundleReady = bundleReady;
    }

    public void setDownloadReady(boolean downloadReady) {
        this.downloadReady = downloadReady;
    }

    public void setYankedAt(Instant yankedAt) {
        this.yankedAt = yankedAt;
    }

    public void setYankedBy(String yankedBy) {
        this.yankedBy = yankedBy;
    }

    public void setYankReason(String yankReason) {
        this.yankReason = yankReason;
    }
}
