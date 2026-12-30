package com.iflytek.skillhub.service;

import com.iflytek.skillhub.domain.audit.AuditLogService;
import com.iflytek.skillhub.dto.DiscoveryModelConfiguration;
import com.iflytek.skillhub.observability.RequestIdAccessor;
import com.iflytek.skillhub.search.postgres.DiscoveryModelSettings;
import com.iflytek.skillhub.search.postgres.DiscoveryUnavailableException;
import com.iflytek.skillhub.search.postgres.DiscoveryVectorIndex;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

@Service
public class DiscoveryModelAdminService {
    private final ObjectProvider<DiscoveryModelSettings> settings;
    private final ObjectProvider<DiscoveryVectorIndex> index;
    private final AuditLogService audit;
    private final RequestIdAccessor requests;

    public DiscoveryModelAdminService(ObjectProvider<DiscoveryModelSettings> settings,
            ObjectProvider<DiscoveryVectorIndex> index, AuditLogService audit, RequestIdAccessor requests) {
        this.settings = settings;
        this.index = index;
        this.audit = audit;
        this.requests = requests;
    }

    private DiscoveryModelSettings models() {
        var models = settings.getIfAvailable();
        if (models == null || index.getIfAvailable() == null) throw new DiscoveryUnavailableException();
        return models;
    }

    public DiscoveryModelConfiguration read() {
        var models = models();
        return new DiscoveryModelConfiguration(new DiscoveryModelConfiguration.Provider(models.view(DiscoveryModelSettings.Kind.embedding)),
                new DiscoveryModelConfiguration.Provider(models.view(DiscoveryModelSettings.Kind.llm)), index.getObject().ready());
    }

    public DiscoveryModelConfiguration update(DiscoveryModelSettings.Kind kind, DiscoveryModelConfiguration.Update input,
                                               String actor, AuditRequestContext request) {
        models().update(kind, input.url(), input.model(), input.key(), input.maxConcurrency(), input.timeoutSeconds(),
                input.revision(), input.reset(), () ->
                    audit.record(actor, "DISCOVERY_MODEL_CHANGE_REQUESTED", "DISCOVERY_MODEL", null, requests.current(),
                            request.clientIp(), request.userAgent(),
                            "{\"provider\":\"" + kind + "\",\"reset\":" + input.reset() + "}"));
        return read();
    }
}
