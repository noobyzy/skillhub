package com.iflytek.skillhub.storage;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;

@Component
@ConfigurationProperties(prefix = "skillhub.storage.s3")
public class S3StorageProperties {
    private String endpoint;
    private String publicEndpoint;
    private String bucket = "skillhub";
    private String prefix = "";
    private boolean exposeObsDirectory;
    private boolean readableSkillPaths;
    private String accessKey;
    private String secretKey;
    private String region = "us-east-1";
    private boolean forcePathStyle = true;
    private boolean disableChunkedEncoding = false;
    private boolean autoCreateBucket = false;
    private Duration presignExpiry = Duration.ofMinutes(10);
    private Integer maxConnections = 100;
    private Duration connectionAcquisitionTimeout = Duration.ofSeconds(2);
    private Duration apiCallAttemptTimeout = Duration.ofSeconds(10);
    private Duration apiCallTimeout = Duration.ofSeconds(30);

    public String getEndpoint() { return endpoint; }
    public void setEndpoint(String endpoint) { this.endpoint = endpoint; }
    public String getPublicEndpoint() { return publicEndpoint; }
    public void setPublicEndpoint(String publicEndpoint) { this.publicEndpoint = publicEndpoint; }
    public String getBucket() { return bucket; }
    public void setBucket(String bucket) { this.bucket = bucket; }
    public boolean isReadableSkillPaths() { return readableSkillPaths; }
    public void setReadableSkillPaths(boolean value) { this.readableSkillPaths = value; }
    public boolean isExposeObsDirectory() { return exposeObsDirectory; }
    public void setExposeObsDirectory(boolean value) { this.exposeObsDirectory = value; }
    public String getPrefix() { return prefix; }

    /** An empty prefix preserves existing bucket-root deployments. Never silently fall back to root. */
    public void setPrefix(String value) {
        if (value == null || value.isEmpty()) {
            prefix = "";
            return;
        }
        if (!value.matches("(?:[A-Za-z0-9_-][A-Za-z0-9_.-]*/)*[A-Za-z0-9_-][A-Za-z0-9_.-]*/?")) {
            throw new IllegalArgumentException("Invalid S3 prefix: expected relative directory names");
        }
        prefix = value.endsWith("/") ? value : value + "/";
    }

    public String getAccessKey() { return accessKey; }
    public void setAccessKey(String accessKey) { this.accessKey = accessKey; }
    public String getSecretKey() { return secretKey; }
    public void setSecretKey(String secretKey) { this.secretKey = secretKey; }
    public String getRegion() { return region; }
    public void setRegion(String region) { this.region = region; }
    public boolean isForcePathStyle() { return forcePathStyle; }
    public void setForcePathStyle(boolean forcePathStyle) { this.forcePathStyle = forcePathStyle; }
    public boolean isDisableChunkedEncoding() { return disableChunkedEncoding; }
    public void setDisableChunkedEncoding(boolean disableChunkedEncoding) { this.disableChunkedEncoding = disableChunkedEncoding; }
    public boolean isAutoCreateBucket() { return autoCreateBucket; }
    public void setAutoCreateBucket(boolean autoCreateBucket) { this.autoCreateBucket = autoCreateBucket; }
    public Duration getPresignExpiry() { return presignExpiry; }
    public void setPresignExpiry(Duration presignExpiry) { this.presignExpiry = presignExpiry; }
    public Integer getMaxConnections() { return maxConnections; }
    public void setMaxConnections(Integer maxConnections) { this.maxConnections = maxConnections; }
    public Duration getConnectionAcquisitionTimeout() { return connectionAcquisitionTimeout; }
    public void setConnectionAcquisitionTimeout(Duration connectionAcquisitionTimeout) { this.connectionAcquisitionTimeout = connectionAcquisitionTimeout; }
    public Duration getApiCallAttemptTimeout() { return apiCallAttemptTimeout; }
    public void setApiCallAttemptTimeout(Duration apiCallAttemptTimeout) { this.apiCallAttemptTimeout = apiCallAttemptTimeout; }
    public Duration getApiCallTimeout() { return apiCallTimeout; }
    public void setApiCallTimeout(Duration apiCallTimeout) { this.apiCallTimeout = apiCallTimeout; }
}
