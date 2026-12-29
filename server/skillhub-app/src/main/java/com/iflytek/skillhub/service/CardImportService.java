package com.iflytek.skillhub.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iflytek.skillhub.auth.rbac.PlatformPrincipal;
import com.iflytek.skillhub.domain.audit.AuditLogService;
import com.iflytek.skillhub.domain.namespace.*;
import com.iflytek.skillhub.domain.shared.exception.DomainForbiddenException;
import com.iflytek.skillhub.domain.skill.*;
import com.iflytek.skillhub.domain.skill.service.SkillPublishService;
import com.iflytek.skillhub.domain.skill.validation.PackageEntry;
import com.iflytek.skillhub.domain.skill.validation.SkillPackageValidator;
import com.iflytek.skillhub.dto.CardImportRow;
import com.iflytek.skillhub.repository.CapabilityCatalog;
import com.iflytek.skillhub.observability.RequestIdAccessor;
import com.iflytek.skillhub.service.CardImportStaging.Item;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.stream.Collectors;

@Service
public class CardImportService {
    private final NamespaceRepository namespaces;
    private final SkillRepository skills;
    private final SkillVersionRepository versions;
    private final SkillFileRepository files;
    private final SkillPublishService publish;
    private final SkillPackageValidator validator;
    private final ObjectMapper json;
    private final AuditLogService audit;
    private final RequestIdAccessor requests;
    private final CapabilityCatalog capabilities;

    public CardImportService(NamespaceRepository namespaces, SkillRepository skills, SkillVersionRepository versions,
            SkillFileRepository files, SkillPublishService publish, SkillPackageValidator validator,
            ObjectMapper json, AuditLogService audit, RequestIdAccessor requests, CapabilityCatalog capabilities) {
        this.capabilities = capabilities;
        this.namespaces = namespaces;
        this.skills = skills;
        this.versions = versions;
        this.files = files;
        this.publish = publish;
        this.validator = validator;
        this.json = json;
        this.audit = audit;
        this.requests = requests;
    }

    public static String requireAdmin(PlatformPrincipal principal) {
        if (principal == null || principal.tokenCapabilities() != null || !principal.platformRoles().contains("SUPER_ADMIN")) {
            throw new DomainForbiddenException("error.auth.forbidden");
        }
        return principal.userId();
    }

    private Namespace target(String slug) {
        return namespaces.findBySlug(slug).filter(n -> n.getStatus() == NamespaceStatus.ACTIVE
                        && n.getType() == NamespaceType.TEAM)
                .orElseThrow(() -> CardImportStaging.invalid(slug));
    }

    private void checkCategories(Item item, Map<String,String> known) {
        for (var name : item.card().path("capability").path("special_capability")) {
            if (!known.containsKey(name.asText())) throw CardImportStaging.invalid(item.ref() + " / " + name.asText());
        }
    }

    @Transactional(readOnly = true)
    public List<CardImportRow> preview(PlatformPrincipal principal, String namespace, List<Item> items)
            throws JsonProcessingException {
        String user = requireAdmin(principal);
        var ns = target(namespace);
        List<CardImportRow> result = new ArrayList<>();
        var known = capabilities.categories();
        for (int i = 0; i < items.size(); i++) {
            var item = items.get(i);
            checkCategories(item, known);
            var previous = existing(ns, item, user, false);
            var check = validator.validate(item.files(), item.metadata());
            result.add(row(i, item, check.passed() ? action(previous, item) : "INVALID",
                    check.passed() ? check.warnings() : check.errors(), previous));
        }
        return result;
    }

    private SkillVersion existing(Namespace ns, Item item, String user, boolean lock) {
        var matches = skills.findByNamespaceIdAndSlug(ns.getId(), item.metadata().name());
        if (matches.isEmpty()) return null;
        if (matches.size() != 1 || !user.equals(matches.getFirst().getOwnerId())) {
            throw CardImportStaging.invalid("owner: " + item.metadata().name());
        }
        var skill = matches.getFirst();
        if (lock) skills.findLockedById(skill.getId()).orElseThrow();
        var version = versions.findBySkillIdAndVersion(skill.getId(), item.metadata().version());
        return lock ? version.map(v -> versions.findByIdForUpdate(v.getId()).orElseThrow()).orElse(null)
                : version.orElse(null);
    }

    private String action(SkillVersion previous, Item item) throws JsonProcessingException {
        if (previous == null) return "CREATE";
        var stored = files.findByVersionId(previous.getId()).stream()
                .collect(Collectors.toMap(SkillFile::getFilePath, SkillFile::getSha256));
        if (!stored.equals(item.hashes())) return "CONFLICT";
        var snapshot = json.readTree(previous.getParsedMetadataJson());
        return item.card().equals(snapshot.path("skillCard")) ? "SKIP" : "UPDATE_CARD";
    }

    private CardImportRow row(int index, Item item, String action, List<String> warnings, SkillVersion version) {
        return new CardImportRow(index, item.ref(), item.metadata().name(), item.metadata().version(),
                item.versionSource(), item.versionConflict(), item.files().size(),
                item.files().stream().mapToLong(PackageEntry::size).sum(), action, warnings,
                version == null ? null : version.getId());
    }

    /** One transaction per package: a failed item never undoes an earlier success. */
    @Transactional(rollbackFor = Exception.class)
    public CardImportRow apply(PlatformPrincipal principal, String namespace, int index, Item item,
                               SkillVisibility visibility, boolean confirm, AuditRequestContext context)
            throws JsonProcessingException {
        String user = requireAdmin(principal);
        var ns = target(namespace);
        checkCategories(item, capabilities.categories());
        var version = existing(ns, item, user, true);
        String action = action(version, item);
        if ("CONFLICT".equals(action)) throw CardImportStaging.invalid("CONFLICT: " + item.ref());
        if ("SKIP".equals(action)) return row(index, item, action, List.of(), version);
        if (item.versionConflict() && !confirm) throw CardImportStaging.invalid("version: " + item.ref());
        if (version == null) {
            version = publish.publishImported(namespace, item.files(), user, principal.platformRoles(),
                    visibility, item.metadata(), confirm).version();
        }
        ObjectNode snapshot = (ObjectNode) json.readTree(version.getParsedMetadataJson());
        snapshot.set("skillCard", item.card());
        version.setParsedMetadataJson(json.writeValueAsString(snapshot));
        versions.save(version);
        audit.record(user, "SKILL_CARD_" + action, "SKILL_VERSION", version.getId(), requests.current(),
                context.clientIp(), context.userAgent(), json.writeValueAsString(Map.of("source", item.ref())));
        return row(index, item, action, List.of(), version);
    }
}
