package com.iflytek.skillhub.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.iflytek.skillhub.auth.rbac.RbacService;
import com.iflytek.skillhub.domain.audit.AuditLogService;
import com.iflytek.skillhub.domain.namespace.NamespaceMember;
import com.iflytek.skillhub.domain.namespace.NamespaceMemberRepository;
import com.iflytek.skillhub.domain.namespace.NamespaceRole;
import com.iflytek.skillhub.domain.shared.exception.DomainForbiddenException;
import com.iflytek.skillhub.domain.skill.SkillVisibility;
import com.iflytek.skillhub.domain.skill.service.SkillDownloadService;
import com.iflytek.skillhub.domain.user.UserAccountRepository;
import com.iflytek.skillhub.dto.CommandDownloadResponse;
import com.iflytek.skillhub.observability.RequestIdAccessor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.Duration;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class CommandDownloadService {
    private record Grant(String user, String namespace, String slug, String version, Long skillId, Long versionId) {}
    private static final Duration TTL = Duration.ofMinutes(10);
    private final SecureRandom random = new SecureRandom();
    private final StringRedisTemplate redis;
    private final ObjectMapper json;
    private final SkillDownloadService downloads;
    private final NamespaceMemberRepository members;
    private final UserAccountRepository users;
    private final RbacService roles;
    private final AuditLogService audit;
    private final RequestIdAccessor requests;
    private final String pin;

    public CommandDownloadService(StringRedisTemplate redis, ObjectMapper json, SkillDownloadService downloads,
            NamespaceMemberRepository members, UserAccountRepository users, RbacService roles, AuditLogService audit,
            RequestIdAccessor requests, @Value("${skillhub.cards.download-pin:}") String pin) {
        this.redis = redis;
        this.json = json;
        this.downloads = downloads;
        this.members = members;
        this.users = users;
        this.roles = roles;
        this.audit = audit;
        this.requests = requests;
        this.pin = pin;
    }

    private static MessageDigest digest() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    private static String key(String token) {
        return "skillhub:command:" + HexFormat.of().formatHex(digest().digest(token.getBytes(StandardCharsets.US_ASCII)));
    }

    private static DomainForbiddenException denied() {
        return new DomainForbiddenException("error.skill.access.denied", "download");
    }

    public CommandDownloadResponse issue(String namespace, String slug, String version, Long skillId, String user,
            Map<Long,NamespaceRole> memberships, Set<String> platformRoles, boolean secure, AuditRequestContext context)
            throws IOException {
        var target = downloads.commandTarget(namespace, slug, version, skillId, user, memberships, platformRoles);
        boolean restricted = target.skill().getVisibility() != SkillVisibility.PUBLIC;
        if (restricted && (user == null || !secure)) throw denied();
        var hash = digest();
        try (var input = new DigestInputStream(target.bundle().openContent(), hash)) {
            input.transferTo(OutputStream.nullOutputStream());
        }
        String token = null;
        if (restricted) {
            byte[] bytes = new byte[32];
            random.nextBytes(bytes);
            token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
            var grant = new Grant(user, namespace, slug, version, target.skill().getId(), target.version().getId());
            audit.record(user, "COMMAND_ISSUE", "SKILL_VERSION", grant.versionId(), requests.current(),
                    context.clientIp(), context.userAgent(), "{}");
            redis.opsForValue().set(key(token), json.writeValueAsString(grant), TTL);
        }
        return new CommandDownloadResponse(HexFormat.of().formatHex(hash.digest()), token,
                restricted ? (int) TTL.toSeconds() : 0, pin);
    }

    @Transactional
    public SkillDownloadService.DownloadResult consume(String token, boolean secure, AuditRequestContext context)
            throws IOException {
        if (!secure || !token.matches("[A-Za-z0-9_-]{43}")) throw denied();
        String stored = redis.opsForValue().getAndDelete(key(token));
        if (stored == null) throw denied();
        Grant grant = json.readValue(stored, Grant.class);
        if (!users.findById(grant.user()).orElseThrow(CommandDownloadService::denied).isActive()) throw denied();
        var memberships = members.findByUserId(grant.user()).stream().collect(
                Collectors.toMap(NamespaceMember::getNamespaceId, NamespaceMember::getRole));
        var target = downloads.commandTarget(grant.namespace(), grant.slug(), grant.version(), grant.skillId(),
                grant.user(), memberships, roles.getUserRoleCodes(grant.user()));
        var result = downloads.consumeCommand(target, grant.versionId(), grant.user());
        audit.record(grant.user(), "COMMAND_DOWNLOAD", "SKILL_VERSION", grant.versionId(), requests.current(),
                context.clientIp(), context.userAgent(), "{}");
        return result;
    }
}
