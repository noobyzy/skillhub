package com.iflytek.skillhub.storage;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.*;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.*;

class S3StoragePrefixTest {
    private final S3StorageProperties properties = new S3StorageProperties();
    private final S3Client client = mock(S3Client.class);

    private S3StorageService storage() {
        var service = new S3StorageService(properties);
        ReflectionTestUtils.setField(service, "s3Client", client);
        return service;
    }

    @Test
    void preservesRootByDefaultAndRejectsAmbiguousPrefixes() {
        assertThat(properties.getPrefix()).isEmpty();
        properties.setPrefix("org/skillhub");
        assertThat(properties.getPrefix()).isEqualTo("org/skillhub/");
        for (String invalid : List.of("/", " ", "/app", "app//", "a/../b", "./app", "s3://bucket", "a\\b")) {
            assertThatThrownBy(() -> properties.setPrefix(invalid)).isInstanceOf(IllegalArgumentException.class);
        }
        properties.setPrefix("");
        assertThat(properties.getPrefix()).isEmpty();
    }

    @Test
    void prefixesAllPhysicalRequestsAndKeepsLogicalKeysRelative() {
        properties.setPrefix("skillhub/");
        var storage = storage();
        String key = "skills/1/中文 +#?.md";
        String physical = "skillhub/" + key;
        when(client.headObject(any(HeadObjectRequest.class))).thenReturn(
                HeadObjectResponse.builder().contentLength(1L).build());
        when(client.listObjectsV2(any(ListObjectsV2Request.class))).thenReturn(
                ListObjectsV2Response.builder().isTruncated(false).build());
        when(client.deleteObjects(any(DeleteObjectsRequest.class))).thenReturn(DeleteObjectsResponse.builder().build());
        storage.putObject(key, new ByteArrayInputStream(new byte[1]), 1, "text/plain");
        storage.getObject(key);
        storage.getMetadata(key);
        assertThat(storage.exists(key)).isTrue();
        storage.listPrefixUsage("skills/", 10);
        storage.deleteObject(key);
        storage.deleteObjects(List.of(key, "skillhub/other"));
        verify(client).putObject(argThat((PutObjectRequest r) -> physical.equals(r.key())), any(RequestBody.class));
        verify(client).getObject(argThat((GetObjectRequest r) -> physical.equals(r.key())));
        verify(client, times(2)).headObject(argThat((HeadObjectRequest r) -> physical.equals(r.key())));
        verify(client).listObjectsV2(argThat((ListObjectsV2Request r) -> r.prefix().equals("skillhub/skills/")));
        verify(client).deleteObject(argThat((DeleteObjectRequest r) -> physical.equals(r.key())));
        verify(client).deleteObjects(argThat((DeleteObjectsRequest r) -> r.delete().objects().stream()
                .map(ObjectIdentifier::key).toList().equals(List.of(physical, "skillhub/skillhub/other"))));
    }

    @Test
    void listingStripsOnlyTheConfiguredPrefixAndTraversesPages() {
        properties.setPrefix("skillhub");
        when(client.listObjectsV2(any(ListObjectsV2Request.class)))
                .thenReturn(ListObjectsV2Response.builder().isTruncated(true).nextContinuationToken("next")
                        .contents(S3Object.builder().key("skillhub/skills/1/a").size(5L).build()).build())
                .thenReturn(ListObjectsV2Response.builder().isTruncated(false)
                        .contents(S3Object.builder().key("skillhub/skills/1/b").size(6L).build()).build());
        assertThat(storage().listedKeys("skills/1/", 2)).containsExactlyInAnyOrder("skills/1/a", "skills/1/b");
        verify(client, times(2)).listObjectsV2(
                argThat((ListObjectsV2Request r) -> "skillhub/skills/1/".equals(r.prefix())));
    }

    @Test
    void missingListPermissionLeavesIndividualLookupsAvailable() {
        when(client.listObjectsV2(any(ListObjectsV2Request.class)))
                .thenThrow(S3Exception.builder().statusCode(403).build());
        assertThat(storage().listedKeys("skills/1/", 2)).isEmpty();
    }

    @Test
    void rejectsTraversalBeforeSendingARequest() {
        properties.setPrefix("skillhub/");
        var storage = storage();
        for (String key : List.of("/other", "../other", "a/../other", "a/./b", "a\\b", "a//b", "a\nb")) {
            assertThatThrownBy(() -> storage.deleteObject(key)).isInstanceOf(StorageAccessException.class);
        }
        assertThatThrownBy(() -> storage.deleteObjects(List.of("ok", "../other")))
                .isInstanceOf(StorageAccessException.class);
        verifyNoInteractions(client);
    }

    @Test
    void obsLocationRequiresOptInAndUsesThePhysicalManifestParent() {
        properties.setBucket("example");
        properties.setPrefix("team/registry");
        var storage = storage();
        String key = "skills/34/157/SKILL.md";
        assertThat(storage.installationDirectory(key)).isEmpty();
        properties.setExposeObsDirectory(true);
        assertThat(storage.installationDirectory(key)).contains("obs://example/team/registry/skills/34/157/");
        assertThat(storage.installationDirectory("packages/34/157/bundle.zip")).isEmpty();
        assertThat(storage.installationDirectory("skills/34/157/README.md")).isEmpty();
        properties.setPrefix("");
        assertThat(storage.installationDirectory(key)).contains("obs://example/skills/34/157/");
        verifyNoInteractions(client);
    }

    @Test
    void promotionCopyKeepsBothEndsInsideConfiguredDirectory() {
        properties.setPrefix("skillhub");
        var service = storage();
        assertThat(service.readableSkillPaths()).isFalse();
        properties.setReadableSkillPaths(true);
        assertThat(service.readableSkillPaths()).isTrue();
        service.copyObject("skills/a/1/SKILL.md", "skills/b/2/SKILL.md");
        verify(client).copyObject(argThat((CopyObjectRequest request) ->
                "skillhub/skills/a/1/SKILL.md".equals(request.sourceKey())
                        && "skillhub/skills/b/2/SKILL.md".equals(request.destinationKey())));
    }

    @Test
    void signsPrefixedPathsAtBothEndpoints() {
        properties.setPrefix("org/app");
        properties.setEndpoint("https://internal.example.org");
        properties.setPublicEndpoint("https://public.example.org");
        properties.setAccessKey("test-access");
        properties.setSecretKey("test-secret");
        var storage = new S3StorageService(properties);
        try {
            storage.init();
            var download = URI.create(storage.generatePresignedUrl("a.zip", null, null));
            var upload = URI.create(storage.presignPut("b.zip", Duration.ofMinutes(2)).orElseThrow().url());
            assertThat(download.getHost()).isEqualTo("public.example.org");
            assertThat(download.getPath()).isEqualTo("/skillhub/org/app/a.zip");
            assertThat(upload.getHost()).isEqualTo("internal.example.org");
            assertThat(upload.getPath()).isEqualTo("/skillhub/org/app/b.zip");
        } finally {
            storage.close();
        }
    }
}
