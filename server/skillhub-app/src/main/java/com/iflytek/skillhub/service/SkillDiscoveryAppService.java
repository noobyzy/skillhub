package com.iflytek.skillhub.service;

import com.iflytek.skillhub.domain.namespace.NamespaceRole;
import com.iflytek.skillhub.dto.SkillDiscoveryRequest;
import com.iflytek.skillhub.dto.SkillDiscoveryResponse;
import com.iflytek.skillhub.search.SkillDiscoveryQueryService;
import com.iflytek.skillhub.search.SkillDiscoveryQueryService.Progress;
import com.iflytek.skillhub.search.SkillDiscoveryQueryService.Stage;
import com.iflytek.skillhub.search.SkillSearchSource;
import java.util.ArrayList;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import org.springframework.context.MessageSource;
import org.springframework.stereotype.Service;

@Service
public class SkillDiscoveryAppService {
    private final SkillSearchAppService search;
    private final SkillDiscoveryQueryService discovery;
    private final MessageSource messages;
    private final DiscoveryPlanHistory history = new DiscoveryPlanHistory();

    public SkillDiscoveryAppService(SkillSearchAppService search, SkillDiscoveryQueryService discovery, MessageSource messages) {
        this.search = search;
        this.discovery = discovery;
        this.messages = messages;
    }

    public SkillDiscoveryResponse discover(SkillDiscoveryRequest request, String userId, Map<Long, NamespaceRole> roles,
                                          Locale requestLocale) {
        return discover(request, userId, roles, requestLocale, ignored -> {});
    }

    public SkillDiscoveryResponse discover(SkillDiscoveryRequest request, String userId, Map<Long, NamespaceRole> roles,
                                          Locale requestLocale, Consumer<Progress> progress) {
        var source = SkillSearchSource.valueOf(request.source().toUpperCase(Locale.ROOT));
        var query = search.discoveryQuery(request.task(), request.namespace(), request.limit(), userId, roles, source);
        boolean direct = "direct".equals(request.mode());
        var prefix = direct ? null : history.resume(request.cursor(), request.mode());
        var page = direct
                ? discovery.discover(query, request.topK(), request.cursor())
                : discovery.discoverPlan(query, request.topK(), prefix.cursor(), "auto".equals(request.mode()), progress);
        if (!direct) progress.accept(new Progress(Stage.ASSEMBLING, page.steps()));
        Locale locale = request.locale() == null ? requestLocale : Locale.forLanguageTag(request.locale());
        var items = new ArrayList<SkillDiscoveryResponse.Item>(page.hits().size());
        for (var hit : page.hits()) {
            String reason = hit.evidence() == null
                    ? messages.getMessage("discovery.reason." + hit.matchType(), null, locale)
                    : messages.getMessage("discovery.reason.evidence", new Object[]{hit.evidence()}, locale);
            var matches = hit.stepMatches().stream().map(match -> new SkillDiscoveryResponse.StepMatch(
                    match.stepId(), match.score(), match.specialist(),
                    messages.getMessage("discovery.reason.evidence", new Object[]{match.evidence()}, locale))).toList();
            items.add(new SkillDiscoveryResponse.Item(hit.namespace(), hit.slug(), hit.version(), hit.displayName(),
                    hit.summary(), hit.source(), items.size() + 1, hit.matchType(), reason,
                    matches.stream().map(SkillDiscoveryResponse.StepMatch::stepId).toList(), matches));
        }
        if (direct) return new SkillDiscoveryResponse(items, page.nextCursor());
        var scores = new ArrayList<>(prefix.scores());
        int steps = page.steps().size();
        for (var hit : page.hits()) scores.add(new DiscoveryAssignment.Scores(steps, hit.stepMatches()));
        var recommendation = DiscoveryAssignment.recommend(steps, scores);
        var cursor = history.save(page.nextCursor(), request.mode(), scores);
        return new SkillDiscoveryResponse(items, cursor, page.steps(), recommendation);
    }
}
