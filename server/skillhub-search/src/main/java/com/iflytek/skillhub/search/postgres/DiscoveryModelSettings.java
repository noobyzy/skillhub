package com.iflytek.skillhub.search.postgres;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.iflytek.skillhub.domain.shared.exception.DomainBadRequestException;
import com.openai.client.OpenAIClient;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Supplier;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.OpenAiEmbeddingModel;
import org.springframework.ai.openai.OpenAiEmbeddingOptions;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/** Single-registry, encrypted operator overrides. Never serialize an internal profile as an API response. */
@Component
@ConditionalOnProperty(name = "skillhub.discovery.settings-key")
public final class DiscoveryModelSettings {
    public enum Kind { embedding, llm }
    public record View(String url, String model, int maxConcurrency, int timeoutSeconds, boolean keyConfigured,
                       String revision, boolean overridden) {}
    private record Profile(String url, String model, int concurrency, int timeout, String key, String revision) {
        @Override public String toString() { return "[model profile]"; }
    }
    private final ObjectMapper mapper;
    private final Path directory;
    private final SecretKeySpec master;
    private final ReentrantReadWriteLock gate = new ReentrantReadWriteLock(true);
    private final Profile initialEmbedding;
    private final Profile initialLlm;
    private final List<String> trusted;
    private volatile Provider embedding;
    private volatile Provider llm;

    static final class Provider {
        private final Profile profile;
        private final Semaphore permits;
        final OpenAiEmbeddingModel encoder;
        final OpenAiEmbeddingOptions options;
        final OpenAiChatModel chat;
        final String identity;
        Provider(Kind kind, Profile config, boolean trusted) {
            this.profile = config;
            permits = new Semaphore(config.concurrency());
            identity = digest(config.url() + "\n" + config.model());
            OpenAIClient api = DiscoveryOpenAi.client(config.url(), config.key(), Duration.ofSeconds(config.timeout()), trusted);
            if (kind == Kind.embedding) {
                options = OpenAiEmbeddingOptions.builder().model(config.model()).dimensions(512).build();
                encoder = OpenAiEmbeddingModel.builder().openAiClient(api).options(options).build();
                chat = null;
            } else {
                options = null;
                encoder = null;
                chat = OpenAiChatModel.builder().openAiClient(api).openAiClientAsync(api.async())
                        .options(OpenAiChatOptions.builder().model(config.model()).build()).build();
            }
        }
        String model() { return profile.model(); }
        <T> T invoke(Supplier<T> call) {
            if (!permits.tryAcquire()) throw new DiscoveryUnavailableException();
            try { return call.get(); }
            finally { permits.release(); }
        }
    }

    public DiscoveryModelSettings(ObjectMapper mapper, Environment env) throws IOException, GeneralSecurityException {
        this.mapper = mapper;
        byte[] key = Base64.getDecoder().decode(env.getRequiredProperty("skillhub.discovery.settings-key"));
        if (key.length != 32 || env.getRequiredProperty("skillhub.discovery.embedding.dimensions", Integer.class) != 512)
            throw new IllegalStateException("Discovery requires a 32-byte settings key and 512 dimensions");
        master = new SecretKeySpec(key, "AES");
        Arrays.fill(key, (byte) 0);
        directory = Path.of(env.getRequiredProperty("skillhub.discovery.settings-dir")).toAbsolutePath();
        if (!Files.isDirectory(directory) || Files.isSymbolicLink(directory)) throw new IOException("Missing settings directory");
        initialEmbedding = initial(env, Kind.embedding);
        initialLlm = initial(env, Kind.llm);
        trusted = Arrays.stream(env.getProperty("skillhub.discovery.trusted-origins", "").split(","))
                .map(String::strip).filter(s -> !s.isEmpty()).toList();
        embedding = load(Kind.embedding);
        llm = load(Kind.llm);
    }

    private Profile initial(Environment env, Kind kind) {
        String prefix = "skillhub.discovery." + (kind == Kind.embedding ? "embedding" : "selector") + ".";
        return new Profile(normalize(env.getProperty(prefix + "provider-url", env.getRequiredProperty(prefix + "endpoint")), kind),
                env.getRequiredProperty(prefix + "model"), 4, kind == Kind.embedding ? 30 : DiscoveryTaskSelector.DEFAULT_TIMEOUT_SECONDS,
                env.getProperty(prefix + "provider-key", env.getProperty(prefix + "secret", "")), "default");
    }

    private Profile original(Kind kind) { return kind == Kind.embedding ? initialEmbedding : initialLlm; }
    Provider embedding() { return embedding; }
    Provider llm() { return llm; }
    String generation(String legacy) {
        var p = embedding.profile;
        return p.url().equals(initialEmbedding.url()) && p.model().equals(initialEmbedding.model())
                ? legacy : "dynamic|512|" + digest(legacy + "\n" + embedding.identity);
    }

    <T> T withModels(Supplier<T> action) {
        gate.readLock().lock();
        try { return action.get(); }
        finally { gate.readLock().unlock(); }
    }

    public View view(Kind kind) {
        var p = (kind == Kind.embedding ? embedding : llm).profile;
        return new View(p.url(), p.model(), p.concurrency(), p.timeout(), !p.key().isEmpty(), p.revision(),
                !"default".equals(p.revision()));
    }

    public View update(Kind kind, String url, String model, String key, int concurrency, int seconds,
                       String revision, boolean reset, Runnable audit) {
        try {
            if (!gate.writeLock().tryLock(5, TimeUnit.SECONDS)) throw new DiscoveryUnavailableException();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new DiscoveryUnavailableException();
        }
        try {
            var current = (kind == Kind.embedding ? embedding : llm).profile;
            if (!current.revision().equals(revision)) throw invalid();
            Profile next = original(kind);
            if (!reset) {
                String base = normalize(url, kind);
                if (model == null || !model.matches("[A-Za-z0-9_./:+@-]{1,160}") || concurrency < 1 || concurrency > 64
                        || seconds < 1 || seconds > 120) throw invalid();
                if (key == null || key.isEmpty()) {
                    if (!base.equals(current.url())) throw invalid();
                    key = current.key();
                } else if (!key.matches("[!-~]{1,4096}")) throw invalid();
                next = new Profile(base, model, concurrency, seconds, key, UUID.randomUUID().toString());
            }
            Provider replacement = build(kind, next);
            audit.run();
            if (reset) Files.deleteIfExists(file(kind));
            else save(kind, next);
            if (kind == Kind.embedding) embedding = replacement;
            else llm = replacement;
            return view(kind);
        } catch (GeneralSecurityException | IOException failure) {
            throw new DiscoveryUnavailableException();
        } finally {
            gate.writeLock().unlock();
        }
    }

    private Provider build(Kind kind, Profile p) {
        URI uri = URI.create(p.url());
        boolean known = original(kind).url().equals(p.url()) || trusted.contains(uri.getScheme() + "://" + uri.getRawAuthority());
        if (!known) {
            if (!"https".equals(uri.getScheme())) throw invalid();
            String host = uri.getHost();
            if (host.equalsIgnoreCase("localhost") || host.endsWith(".localhost")) throw invalid();
            // Some HTTP transports skip the resolver for IP literals.
            if (host.contains(":") || host.matches("[0-9.]+")) {
                try { DiscoveryHttpClient.publicAddresses(host); }
                catch (java.net.UnknownHostException rejected) { throw invalid(); }
            }
        }
        try { return new Provider(kind, p, known); }
        catch (IllegalArgumentException invalidProvider) { throw invalid(); }
    }

    static String normalize(String url, Kind kind) {
        if (url == null || url.length() > 512) throw invalid();
        try {
            URI u = URI.create(url.strip());
            if (u.getHost() == null || !("http".equals(u.getScheme()) || "https".equals(u.getScheme()))
                    || u.getRawQuery() != null || u.getRawFragment() != null || u.getUserInfo() != null
                    || u.getPort() == 0 || u.getPort() > 65535 || !u.getRawPath().matches("[A-Za-z0-9_/.-]*")
                    || !u.normalize().equals(u)) throw invalid();
            String base = u.toString().replaceFirst("/+$", "");
            String suffix = kind == Kind.embedding ? "/embeddings" : "/chat/completions";
            if (base.endsWith(suffix)) base = base.substring(0, base.length() - suffix.length());
            return URI.create(base).getPath().isEmpty() ? base + "/v1" : base;
        } catch (IllegalArgumentException e) { throw invalid(); }
    }

    private Path file(Kind kind) { return directory.resolve(kind.name() + ".enc"); }
    private Provider load(Kind kind) throws IOException, GeneralSecurityException {
        if (Files.notExists(file(kind))) return build(kind, original(kind));
        byte[] bytes = Files.readAllBytes(file(kind));
        if (bytes.length < 28 || bytes.length > 16384) throw new IOException("Invalid model settings");
        Cipher cipher = cipher(kind, Cipher.DECRYPT_MODE, Arrays.copyOf(bytes, 12));
        return build(kind, mapper.readValue(cipher.doFinal(bytes, 12, bytes.length - 12), Profile.class));
    }
    private Cipher cipher(Kind kind, int mode, byte[] nonce) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, master, new GCMParameterSpec(128, nonce));
        cipher.updateAAD(kind.name().getBytes(StandardCharsets.UTF_8));
        return cipher;
    }
    private void save(Kind kind, Profile next) throws IOException, GeneralSecurityException {
        byte[] nonce = new byte[12];
        new SecureRandom().nextBytes(nonce);
        byte[] data = cipher(kind, Cipher.ENCRYPT_MODE, nonce).doFinal(mapper.writeValueAsBytes(next));
        Path temp = Files.createTempFile(directory, "models-", ".tmp",
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        try {
            Files.write(temp, java.nio.ByteBuffer.allocate(12 + data.length).put(nonce).put(data).array());
            Files.move(temp, file(kind), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally { Files.deleteIfExists(temp); }
    }

    private static DomainBadRequestException invalid() { return new DomainBadRequestException("error.discovery.settings.invalid"); }
    static String digest(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException impossible) { throw new IllegalStateException(impossible); }
    }
}
