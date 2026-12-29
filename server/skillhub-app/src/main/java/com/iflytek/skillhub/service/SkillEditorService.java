package com.iflytek.skillhub.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iflytek.skillhub.auth.rbac.PlatformPrincipal;
import com.iflytek.skillhub.domain.audit.AuditLogService;
import com.iflytek.skillhub.domain.namespace.NamespaceAccessService;
import com.iflytek.skillhub.domain.shared.exception.DomainBadRequestException;
import com.iflytek.skillhub.domain.shared.exception.DomainForbiddenException;
import com.iflytek.skillhub.domain.skill.*;
import com.iflytek.skillhub.domain.skill.metadata.SkillMetadataParser;
import com.iflytek.skillhub.domain.skill.service.SkillEditPolicy;
import com.iflytek.skillhub.domain.skill.service.SkillPublishService;
import com.iflytek.skillhub.dto.*;
import com.iflytek.skillhub.observability.RequestIdAccessor;
import com.iflytek.skillhub.storage.ObjectStorageService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.util.*;

@Service
public class SkillEditorService {
    private final SkillRepository skills;
    private final SkillVersionRepository versions;
    private final SkillFileRepository files;
    private final NamespaceAccessService access;
    private final VisibilityChecker visibility;
    private final ObjectStorageService storage;
    private final SkillMetadataParser parser;
    private final SkillPublishService publish;
    private final AuditLogService audit;
    private final RequestIdAccessor requests;
    private final ObjectMapper json;
    private final Clock clock;

    public SkillEditorService(SkillRepository skills, SkillVersionRepository versions, SkillFileRepository files,
            NamespaceAccessService access, VisibilityChecker visibility, ObjectStorageService storage,
            SkillMetadataParser parser, SkillPublishService publish, AuditLogService audit, RequestIdAccessor requests,
            ObjectMapper json, Clock clock) {
        this.skills = skills;
        this.versions = versions;
        this.files = files;
        this.access = access;
        this.visibility = visibility;
        this.storage = storage;
        this.parser = parser;
        this.publish = publish;
        this.audit = audit;
        this.requests = requests;
        this.json = json;
        this.clock = clock;
    }

    private record Source(Skill skill, SkillVersion version) {}

    private static DomainForbiddenException denied() {
        return new DomainForbiddenException("error.auth.forbidden");
    }

    private Source source(PlatformPrincipal actor, Long id, Long base, boolean lock) {
        if (actor == null || actor.tokenCapabilities() != null) throw denied();
        Skill skill = (lock ? skills.findLockedById(id) : skills.findById(id)).orElseThrow(SkillEditorService::denied);
        var roles = actor.platformRoles();
        var grants = access.rolesForUser(actor.userId());
        SkillEditPolicy.requireAdmin(roles, grants.get(skill.getNamespaceId()),
                visibility.canAccess(skill, actor.userId(), grants, roles));
        if (!base.equals(skill.getLatestVersionId())) throw new DomainBadRequestException("error.skill.editor.stale");
        SkillVersion version = (lock ? versions.findByIdForUpdate(base) : versions.findById(base))
                .orElseThrow(SkillEditorService::denied);
        SkillEditPolicy.checkBase(skill, version);
        return new Source(skill, version);
    }

    private boolean needsSetup(JsonNode metadata) {
        return "no".equals(metadata.at("/skillCard/dependency/is_ootb").asText());
    }

    @Transactional(readOnly = true)
    public SkillEditManifest manifest(PlatformPrincipal actor, Long id, Long base) throws IOException {
        SkillVersion version = source(actor, id, base, false).version();
        var list = files.findByVersionId(base).stream().sorted(Comparator.comparing(SkillFile::getFilePath))
                .map(file -> new SkillEditManifest.SkillEditFileInfo(file.getFilePath(), file.getFileSize())).toList();
        var metadata = json.readTree(version.getParsedMetadataJson());
        return new SkillEditManifest(version.getVersion(), list, needsSetup(metadata),
                needsSetup(metadata) && metadata.hasNonNull("configuredAt"));
    }

    @Transactional(readOnly = true)
    public String file(PlatformPrincipal actor, Long id, Long base, String path) throws IOException {
        source(actor, id, base, false);
        var file = files.findByVersionIdAndFilePath(base, path).orElseThrow(SkillEditorService::denied);
        try (var input = storage.getObject(file.getStorageKey())) {
            return Base64.getEncoder().encodeToString(SkillEditPackage.read(input, file));
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public SkillEditResult submit(PlatformPrincipal actor, Long id, Long base, SkillEditRequest changes,
                                  AuditRequestContext context) throws IOException {
        Source source = source(actor, id, base, true);
        SkillEditPolicy.requireNewVersion(source.version().getVersion(), changes.version());
        if (versions.findBySkillIdAndVersion(id, changes.version()).isPresent()) {
            throw new DomainBadRequestException("error.skill.version.exists", changes.version());
        }
        var previous = json.readTree(source.version().getParsedMetadataJson());
        if (changes.configured() && !needsSetup(previous)) throw new DomainBadRequestException("error.skill.editor.invalid");
        boolean statusChanged = needsSetup(previous) && changes.configured() != previous.hasNonNull("configuredAt");
        if (changes.writes() == null || changes.deletes() == null || !changes.confirmDistribution()
                || (!statusChanged && changes.writes().isEmpty() && changes.deletes().isEmpty())) {
            throw new DomainBadRequestException("error.skill.editor.invalid");
        }
        try (var pack = new SkillEditPackage()) {
            var originals = files.findByVersionId(base);
            pack.load(storage.getObject(source.version().bundleStorageKey()), originals);
            pack.apply(changes);
            var metadata = pack.synchronize(changes.version(), source.skill().getSlug(), previous, json, parser);
            var version = publish.publishEdit(id, base, pack.entries(), actor.userId(),
                    actor.platformRoles(), metadata, changes.confirmWarnings()).version();
            ObjectNode snapshot = (ObjectNode) json.readTree(version.getParsedMetadataJson());
            if (previous.has("skillCard")) snapshot.set("skillCard", previous.get("skillCard"));
            if (changes.configured()) snapshot.put("configuredAt", Instant.now(clock).toString());
            version.setParsedMetadataJson(json.writeValueAsString(snapshot));
            versions.save(version);
            audit.record(actor.userId(), "SKILL_VERSION_EDIT", "SKILL_VERSION", version.getId(), requests.current(),
                    context.clientIp(), context.userAgent(), json.writeValueAsString(Map.of(
                            "skillId", id, "baseVersionId", base, "version", version.getVersion(),
                            "writes", changes.writes().size(), "deletes", changes.deletes().size(),
                            "configured", changes.configured())));
            return new SkillEditResult(version.getId(), version.getVersion(), version.getStatus().name());
        }
    }
}
