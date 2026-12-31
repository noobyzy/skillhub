package com.iflytek.skillhub.search.postgres;

import com.iflytek.skillhub.domain.shared.exception.DomainBadRequestException;
import com.iflytek.skillhub.infra.jpa.SkillSearchDocumentEntity;
import com.iflytek.skillhub.infra.jpa.SkillSearchDocumentJpaRepository;
import com.iflytek.skillhub.search.SearchEmbeddingService;
import com.iflytek.skillhub.search.SkillDiscoveryQueryService;
import com.iflytek.skillhub.search.SearchQuery;
import com.iflytek.skillhub.search.SkillSearchSource;
import com.iflytek.skillhub.search.SearchQueryService;
import com.iflytek.skillhub.search.SearchResult;
import com.iflytek.skillhub.search.SearchTextTokenizer;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Locale;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;

import java.util.List;
import java.util.function.Consumer;
import java.util.Map;
import java.util.Set;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.regex.Pattern;

/**
 * PostgreSQL-backed implementation of {@link SearchQueryService}.
 *
 * <p>The query pipeline combines structured visibility filters, full-text
 * ranking, and an optional semantic re-ranking pass over a bounded candidate
 * set.
 *
 * <p>This class is a deliberate direct-persistence exception. Search ranking,
 * FTS predicates, and candidate-window tuning are storage-engine-specific
 * concerns, so keeping the native SQL close to the search adapter is clearer
 * than forcing that logic through domain repository ports or generic
 * controller-facing query repositories.
 */
@Service
public class PostgresFullTextQueryService implements SearchQueryService, SkillDiscoveryQueryService {
    private static final int MAX_QUERY_TERMS = 8;
    private static final int SHORT_PREFIX_LENGTH = 2;
    private static final String TITLE_VECTOR_SQL = "to_tsvector('simple', coalesce(title, ''))";
    private static final String TITLE_SQL = "LOWER(title)";
    private static final String DISCOVERY_EXACT = "(lower(s.slug) = :task OR lower(concat(n.slug, '/', s.slug)) = :task)";
    private static final Pattern DISCOVERY_CURSOR = Pattern.compile("([1-9][0-9]{0,2})\\.([0-9a-f]{64})");

    private final EntityManager entityManager;
    private final SkillSearchDocumentJpaRepository searchDocumentRepository;
    private final SearchEmbeddingService searchEmbeddingService;
    private DiscoveryVectorIndex vectorIndex;
    private DiscoveryCandidateFilter candidateFilter;
    private DiscoveryTaskSelector taskSelector;
    private DiscoveryReranker reranker;
    @Autowired(required = false)
    private DiscoveryModelSettings settings;
    private final DiscoveryRankedWindows rankedWindows = new DiscoveryRankedWindows();

    @Autowired(required = false)
    void enableReranking(DiscoveryReranker reranker) {
        this.reranker = reranker;
    }

    @Autowired(required = false)
    void enableVectorDiscovery(DiscoveryVectorIndex index, java.util.Optional<DiscoveryCandidateFilter> filter) {
        this.vectorIndex = index;
        this.candidateFilter = filter.orElse(null);
    }

    @Autowired(required = false)
    void enableTaskSelection(DiscoveryTaskSelector selector) {
        this.taskSelector = selector;
    }
    private final SearchTextTokenizer searchTextTokenizer;
    private final boolean semanticEnabled;
    private final double semanticWeight;
    private final int candidateMultiplier;
    private final int maxCandidates;

    public PostgresFullTextQueryService(EntityManager entityManager) {
        this(entityManager, null, null, new SearchTextTokenizer(), false, 0.35D, 8, 120);
    }

    @Autowired
    public PostgresFullTextQueryService(EntityManager entityManager,
                                        SkillSearchDocumentJpaRepository searchDocumentRepository,
                                        SearchEmbeddingService searchEmbeddingService,
                                        SearchTextTokenizer searchTextTokenizer,
                                        @Value("${skillhub.search.semantic.enabled:true}") boolean semanticEnabled,
                                        @Value("${skillhub.search.semantic.weight:0.35}") double semanticWeight,
                                        @Value("${skillhub.search.semantic.candidate-multiplier:8}") int candidateMultiplier,
                                        @Value("${skillhub.search.semantic.max-candidates:120}") int maxCandidates) {
        this.entityManager = entityManager;
        this.searchDocumentRepository = searchDocumentRepository;
        this.searchEmbeddingService = searchEmbeddingService;
        this.searchTextTokenizer = searchTextTokenizer;
        this.semanticEnabled = semanticEnabled;
        this.semanticWeight = semanticWeight;
        this.candidateMultiplier = candidateMultiplier;
        this.maxCandidates = maxCandidates;
    }

    /**
     * Executes a search query against the denormalized search document table
     * and optionally re-ranks candidates using embeddings.
     */
    @Override
    public SearchResult search(SearchQuery query) {
        String normalizedKeyword = normalizeKeyword(query.keyword());
        String tsQuery = buildPrefixTsQuery(normalizedKeyword);
        boolean hasKeyword = normalizedKeyword != null;
        boolean hasTsQuery = tsQuery != null;
        boolean useRelevanceOrdering = "relevance".equals(query.sortBy()) && hasKeyword;
        boolean useShortPrefixTitleSearch = hasTsQuery && isShortAsciiPrefixSearch(normalizedKeyword);
        boolean useSemanticRerank = semanticEnabled
                && hasKeyword
                && "relevance".equals(query.sortBy())
                && searchDocumentRepository != null
                && searchEmbeddingService != null;
        long requestedOffset = (long) query.page() * query.size();
        if (useSemanticRerank && requestedOffset + query.size() > maxCandidates) {
            useSemanticRerank = false;
        }
        int sqlLimit = query.size();
        long sqlOffset = requestedOffset;
        if (useSemanticRerank) {
            sqlLimit = Math.min(Math.max((query.page() + 1) * query.size() * candidateMultiplier, query.size() * candidateMultiplier), maxCandidates);
            sqlOffset = 0;
        }
        StringBuilder sql = new StringBuilder();
        sql.append("SELECT d.skill_id ");
        appendEligibility(sql, query);

        // Full-text search
        if (hasKeyword) {
            sql.append("AND (");
            if (hasTsQuery) {
                if (useShortPrefixTitleSearch) {
                    sql.append(TITLE_VECTOR_SQL).append(" @@ to_tsquery('simple', :tsQuery) ");
                } else {
                    sql.append("d.search_vector @@ to_tsquery('simple', :tsQuery) ");
                }
                sql.append(" OR ");
            }
            sql.append(TITLE_SQL).append(" LIKE :titleLike");
            sql.append(") ");
        }

        // Sorting
        if ("downloads".equals(query.sortBy())) {
            sql.append("ORDER BY s.download_count DESC, s.updated_at DESC, d.skill_id DESC ");
        } else if ("rating".equals(query.sortBy())) {
            sql.append("ORDER BY s.rating_avg DESC, s.updated_at DESC, d.skill_id DESC ");
        } else if ("newest".equals(query.sortBy())) {
            sql.append("ORDER BY s.updated_at DESC, d.skill_id DESC ");
        } else if (useRelevanceOrdering) {
            sql.append("ORDER BY CASE ");
            sql.append("WHEN ").append(TITLE_SQL).append(" = :titleExact THEN 4 ");
            sql.append("WHEN ").append(TITLE_SQL).append(" LIKE :titlePrefix THEN 3 ");
            sql.append("WHEN ").append(TITLE_SQL).append(" LIKE :titleLike THEN 2 ");
            sql.append("ELSE 1 END DESC, ");
            if (useShortPrefixTitleSearch) {
                sql.append("ts_rank_cd(").append(TITLE_VECTOR_SQL)
                        .append(", to_tsquery('simple', :tsQuery)) DESC, d.updated_at DESC, d.skill_id DESC ");
            } else if (hasTsQuery) {
                sql.append("ts_rank_cd(d.search_vector, to_tsquery('simple', :tsQuery)) DESC, d.updated_at DESC, d.skill_id DESC ");
            } else {
                sql.append("d.updated_at DESC, d.skill_id DESC ");
            }
        } else {
            sql.append("ORDER BY s.updated_at DESC, d.skill_id DESC ");
        }

        // Pagination
        sql.append("LIMIT :limit OFFSET :offset");

        Query nativeQuery = entityManager.createNativeQuery(sql.toString());
        bindEligibility(nativeQuery, query);


        if (hasKeyword) {
            if (hasTsQuery) {
                nativeQuery.setParameter("tsQuery", tsQuery);
            }
            if (useRelevanceOrdering) {
                nativeQuery.setParameter("titleExact", normalizedKeyword.toLowerCase(Locale.ROOT));
                nativeQuery.setParameter("titlePrefix", normalizedKeyword.toLowerCase(Locale.ROOT) + "%");
            }
            nativeQuery.setParameter("titleLike", "%" + normalizedKeyword.toLowerCase(Locale.ROOT) + "%");
        }

        nativeQuery.setParameter("limit", sqlLimit);
        nativeQuery.setParameter("offset", sqlOffset);

        @SuppressWarnings("unchecked")
        List<Long> skillIds = (List<Long>) nativeQuery.getResultList().stream()
                .map(obj -> ((Number) obj).longValue())
                .toList();

        // Count total
        String countSql = sql.toString().replaceFirst("SELECT d\\.skill_id", "SELECT COUNT(*)");
        int orderByIndex = countSql.indexOf("ORDER BY");
        if (orderByIndex >= 0) {
            countSql = countSql.substring(0, orderByIndex);
        }
        int limitIndex = countSql.indexOf("LIMIT");
        if (limitIndex >= 0) {
            countSql = countSql.substring(0, limitIndex);
        }

        Query countQuery = entityManager.createNativeQuery(countSql);
        bindEligibility(countQuery, query);


        if (hasKeyword) {
            if (hasTsQuery) {
                countQuery.setParameter("tsQuery", tsQuery);
            }
            countQuery.setParameter("titleLike", "%" + normalizedKeyword.toLowerCase(Locale.ROOT) + "%");
        }

        long total = ((Number) countQuery.getSingleResult()).longValue();

        if (useSemanticRerank && !skillIds.isEmpty()) {
            skillIds = rerankBySemanticSimilarity(skillIds, normalizedKeyword, requestedOffset, query.size());
        }

        return new SearchResult(skillIds, total, query.page(), query.size());
    }

    private List<Long> rerankBySemanticSimilarity(List<Long> candidateSkillIds,
                                                  String normalizedKeyword,
                                                  long requestedOffset,
                                                  int pageSize) {
        Map<Long, SkillSearchDocumentEntity> documentsBySkillId = new HashMap<>();
        for (SkillSearchDocumentEntity entity : searchDocumentRepository.findBySkillIdIn(candidateSkillIds)) {
            documentsBySkillId.put(entity.getSkillId(), entity);
        }

        int totalCandidates = Math.max(candidateSkillIds.size(), 1);
        List<RankedSkill> rankedSkills = new java.util.ArrayList<>(candidateSkillIds.size());
        for (int index = 0; index < candidateSkillIds.size(); index++) {
            Long skillId = candidateSkillIds.get(index);
            SkillSearchDocumentEntity entity = documentsBySkillId.get(skillId);
            double baseScore = 1D - (index / (double) totalCandidates);
            double semanticScore = computeSemanticScore(normalizedKeyword, entity);
            double combinedScore = (baseScore * (1D - semanticWeight)) + (semanticScore * semanticWeight);
            rankedSkills.add(new RankedSkill(skillId, combinedScore));
        }

        return rankedSkills.stream()
                .sorted(Comparator.comparingDouble(RankedSkill::score).reversed())
                .skip(requestedOffset)
                .limit(pageSize)
                .map(RankedSkill::skillId)
                .toList();
    }

    private double computeSemanticScore(String normalizedKeyword, SkillSearchDocumentEntity entity) {
        if (entity == null) {
            return 0D;
        }
        String serializedVector = entity.getSemanticVector();
        if (serializedVector == null || serializedVector.isBlank()) {
            serializedVector = searchEmbeddingService.embed(String.join("\n",
                    safe(entity.getTitle()),
                    safe(entity.getSummary()),
                    safe(entity.getKeywords()),
                    safe(entity.getSearchText())));
        }
        return searchEmbeddingService.similarity(normalizedKeyword, serializedVector);
    }

    private String safe(String value) {
        return value == null ? "" : value;
    }

    private String normalizeKeyword(String keyword) {
        if (keyword == null || keyword.isBlank()) {
            return null;
        }
        return keyword.trim().toLowerCase(Locale.ROOT);
    }

    private String buildPrefixTsQuery(String keyword) {
        if (keyword == null) {
            return null;
        }

        List<String> terms = searchTextTokenizer.tokenizeForQuery(keyword).stream()
                .limit(MAX_QUERY_TERMS)
                .toList();

        if (terms.isEmpty()) {
            return null;
        }

        List<String> tsQueryTerms = terms.stream()
                .filter(this::isTsQueryCompatibleTerm)
                .toList();

        if (tsQueryTerms.isEmpty()) {
            return null;
        }

        return tsQueryTerms.stream()
                .map(term -> usePrefixMatch(term) ? term + ":*" : term)
                .reduce((left, right) -> left + " & " + right)
                .orElse(null);
    }

    private boolean isTsQueryCompatibleTerm(String term) {
        return term.chars().anyMatch(ch -> Character.isLetter(ch) || Character.isIdeographic(ch) || ch == '_');
    }

    private boolean usePrefixMatch(String term) {
        return term.chars().allMatch(ch -> ch < 128) && term.chars().anyMatch(Character::isLetter);
    }

    private boolean isShortAsciiPrefixSearch(String keyword) {
        if (keyword == null || keyword.length() > SHORT_PREFIX_LENGTH) {
            return false;
        }
        List<String> terms = searchTextTokenizer.tokenizeForQuery(keyword);
        return !terms.isEmpty() && terms.stream().allMatch(this::usePrefixMatch);
    }

    private void appendEligibility(StringBuilder sql, SearchQuery query) {
        sql.append("FROM skill_search_document d ");
        sql.append("JOIN skill s ON s.id = d.skill_id ");
        sql.append("JOIN namespace n ON n.id = d.namespace_id ");
        if (query.requireInstallableLatest()) {
            sql.append("JOIN skill_version latest ON latest.id = s.latest_version_id ");
        }
        CardEligibility.join(sql, query);
        sql.append("WHERE 1=1 ");

        // Authorize against the current aggregate, even while its asynchronous index is stale.
        sql.append("AND (s.visibility = 'PUBLIC' ");
        if (query.visibilityScope().userId() != null) {
            sql.append("OR (s.visibility = 'NAMESPACE_ONLY' AND s.namespace_id IN :memberNamespaceIds) ");
        }
        sql.append(") ");

        // Status filtering
        sql.append("AND d.status = 'ACTIVE' ");
        sql.append("AND s.status = 'ACTIVE' ");
        sql.append("AND s.hidden = FALSE ");
        if (query.source() == SkillSearchSource.PLATFORM) {
            sql.append("AND s.github_sync_managed = FALSE ");
        } else if (query.source() == SkillSearchSource.GITHUB) {
            sql.append("AND s.github_sync_managed = TRUE ");
        }
        if (query.requireInstallableLatest()) {
            sql.append("AND latest.status = 'PUBLISHED' ");
            sql.append("AND latest.download_ready = TRUE ");
            sql.append("AND latest.yanked_at IS NULL ");
        }
        sql.append("AND (n.status <> 'ARCHIVED' ");
        if (query.visibilityScope().userId() != null) {
            sql.append("OR d.namespace_id IN :memberNamespaceIds ");
        }
        sql.append(") ");

        // Namespace filtering
        if (query.namespaceId() != null) {
            sql.append("AND d.namespace_id = :namespaceId ");
        }

        CardEligibility.append(sql, query);
    }

    private void bindEligibility(Query statement, SearchQuery query) {
        if (query.visibilityScope().userId() != null) {
            Set<Long> members = query.visibilityScope().memberNamespaceIds();
            statement.setParameter("memberNamespaceIds", members.isEmpty() ? Set.of(-1L) : members);
        }
        if (query.namespaceId() != null) statement.setParameter("namespaceId", query.namespaceId());
        CardEligibility.bind(statement, query);
    }

    @Override
    public Page discover(SearchQuery query, int topK, String cursor) {
        return runDiscovery(query, topK, cursor, null, ignored -> {});
    }

    @Override
    public Page discoverPlan(SearchQuery query, int topK, String cursor, boolean auto, Consumer<Progress> progress) {
        return runDiscovery(query, topK, cursor, auto, progress);
    }

    private Page runDiscovery(SearchQuery query, int topK, String cursor, Boolean auto, Consumer<Progress> progress) {
        return settings == null ? retrieve(query, topK, cursor, auto, progress)
                : settings.withModels(() -> retrieve(query, topK, cursor, auto, progress));
    }

    private String discoveryEligibility(SearchQuery query) {
        StringBuilder from = new StringBuilder();
        appendEligibility(from, query);
        from.append("AND n.id = s.namespace_id AND latest.skill_id = s.id ");
        // Check live membership too, including revocations since authentication.
        from.append("AND ((s.visibility = 'PUBLIC' AND n.status <> 'ARCHIVED') OR EXISTS "
                + "(SELECT 1 FROM namespace_member m WHERE m.namespace_id = s.namespace_id AND m.user_id = :reader)) ");
        return from.toString();
    }

    @Override
    public Set<Long> eligibleVersions(SearchQuery query, List<Long> versionIds) {
        if (versionIds.isEmpty()) return Set.of();
        var statement = entityManager.createNativeQuery("SELECT latest.id " + discoveryEligibility(query)
                + "AND latest.id IN :versions");
        bindEligibility(statement, query);
        statement.setParameter("reader", query.visibilityScope().userId());
        statement.setParameter("versions", versionIds);
        @SuppressWarnings("unchecked")
        List<Number> ids = statement.getResultList();
        return ids.stream().map(Number::longValue).collect(java.util.stream.Collectors.toSet());
    }

    private Page retrieve(SearchQuery query, int topK, String cursor, Boolean auto, Consumer<Progress> progress) {
        if (cursor != null && !DISCOVERY_CURSOR.matcher(cursor).matches()) {
            throw new DomainBadRequestException("error.discovery.cursor.invalid");
        }
        String task = normalizeKeyword(query.keyword());
        String eligible = discoveryEligibility(query);
        if (auto != null) {
            if (taskSelector == null || vectorIndex == null || !vectorIndex.ready()) throw new DiscoveryUnavailableException();
            if (auto) progress.accept(new Progress(Stage.PLANNING, List.of()));
            var plan = auto ? taskSelector.plan(query.keyword(), query.visibilityScope().userId())
                    : DiscoveryTaskPlan.manual(query.keyword());
            progress.accept(new Progress(Stage.RETRIEVING, plan.steps()));
            return plannedCandidates(query, eligible, topK, cursor, plan, progress);
        }
        // Slugs never contain spaces. Resolve possible exact lookups before starting inference.
        if (vectorIndex != null && taskSelector != null && task != null && !task.contains(" ")) {
            var exactMatches = lexicalDiscoveryCandidates(query, eligible, task, null, topK, true);
            if (!exactMatches.isEmpty()) return discoveryPage(query, eligible, exactMatches, Map.of(), topK, cursor, true);
        }

        FutureTask<List<Object[]>> semantic = null;
        if (vectorIndex != null) {
            // Independent read statements, with no shared persistence context across threads.
            semantic = new FutureTask<>(() -> semanticCandidates(query, eligible, topK));
            Thread.startVirtualThread(semantic);
        }
        try {
            var candidates = lexicalDiscoveryCandidates(query, eligible, task, buildPrefixTsQuery(task),
                    topK, false);
            if (taskSelector != null) {
                var exactMatches = candidates.stream().filter(row -> Boolean.TRUE.equals(row[1])).toList();
                if (!exactMatches.isEmpty()) return discoveryPage(query, eligible, exactMatches, Map.of(), topK, cursor, true);
            }
            return selectDiscoveredCandidates(query, eligible, topK, cursor, candidates, semantic);
        } finally {
            if (semantic != null) semantic.cancel(true);
        }
    }

    @SuppressWarnings("unchecked")
    private List<Object[]> lexicalDiscoveryCandidates(SearchQuery query, String eligible, String task, String terms,
                                                      int limit, boolean exactOnly) {
        StringBuilder recall = new StringBuilder("SELECT latest.id, ").append(DISCOVERY_EXACT)
                .append(" AS exact_match, s.id ").append(eligible).append("AND (").append(DISCOVERY_EXACT);
        if (!exactOnly) recall.append(" OR lower(d.title) = :task");
        if (terms != null) recall.append(" OR d.search_vector @@ to_tsquery('simple', :terms)");
        recall.append(") ORDER BY exact_match DESC, ");
        if (terms != null) recall.append("ts_rank_cd(d.search_vector, to_tsquery('simple', :terms)) DESC, ");
        Query statement = entityManager.createNativeQuery(recall.append("s.id LIMIT :limit").toString());
        bindEligibility(statement, query);
        statement.setParameter("reader", query.visibilityScope().userId());
        statement.setParameter("task", task);
        statement.setParameter("limit", limit);
        if (terms != null) statement.setParameter("terms", terms);
        return statement.getResultList();
    }

    private Page selectDiscoveredCandidates(SearchQuery query, String eligible, int topK, String cursor,
                                            List<Object[]> candidates, FutureTask<List<Object[]>> semantic) {
        Map<Object, String> matchTypes = new HashMap<>();
        if (semantic != null) {
            try {
                candidates = fuse(candidates, semantic.get(), matchTypes, topK);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new DiscoveryUnavailableException();
            } catch (ExecutionException e) {
                if (e.getCause() instanceof RuntimeException cause) throw cause;
                throw new IllegalStateException("Unexpected discovery recall failure", e.getCause());
            }
        }
        if (reranker != null && !candidates.isEmpty()) {
            var pinned = cursor == null ? null
                    : rankedWindows.restore(cursor.substring(cursor.indexOf('.') + 1), candidates);
            candidates = pinned == null ? rerankCandidates(query, eligible, candidates) : pinned;
        }
        return discoveryPage(query, eligible, candidates, matchTypes, topK, cursor, false);
    }

    private List<Object[]> rerankCandidates(SearchQuery query, String eligible, List<Object[]> candidates) {
        int end = Math.min(DiscoveryReranker.WINDOW, candidates.size());
        var head = candidates.subList(0, end);
        // Recheck live membership and pinned versions before disclosing title and summary.
        var visible = projectCandidates(query, eligible, head, false);
        var ordered = new ArrayList<Object[]>();
        var documents = new ArrayList<String>();
        for (Object[] candidate : head) {
            Object[] row = visible.get(candidate[0]);
            if (row == null) continue;
            ordered.add(candidate);
            documents.add(Objects.toString(row[4], "") + "\n" + Objects.toString(row[5], ""));
        }
        var ranked = new ArrayList<Object[]>(candidates.size());
        for (int index : reranker.rank(query.keyword(), documents)) ranked.add(ordered.get(index));
        // API callers may request up to 500. Keep the tail in fusion order without disclosing it.
        ranked.addAll(candidates.subList(end, candidates.size()));
        return ranked;
    }

    private Page plannedCandidates(SearchQuery query, String eligible, int topK, String cursor,
                                   DiscoveryTaskPlan plan, Consumer<Progress> progress) {
        var inputs = plan.inputs();
        // One concurrent vector path per request, independent of the number of steps.
        // Spring's shared EntityManager proxy resolves a separate persistence context per thread.
        var semantic = new FutureTask<>(() -> planVectors(query, eligible, topK, inputs));
        Thread.startVirtualThread(semantic);
        List<List<Object[]>> words;
        List<List<Object[]>> vectors;
        try {
            words = planWords(query, eligible, topK, inputs);
            vectors = semantic.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new DiscoveryUnavailableException();
        } catch (ExecutionException e) {
            if (e.getCause() instanceof RuntimeException cause) throw cause;
            throw new IllegalStateException("Unexpected discovery plan recall failure", e.getCause());
        } finally {
            semantic.cancel(true);
        }
        var channels = new ArrayList<List<Object[]>>();
        var types = new HashMap<Object, String>();
        for (int i = 0; i < inputs.size(); i++) {
            int quota = PlanRecall.quota(i, inputs.size(), topK);
            var channelTypes = new HashMap<Object, String>();
            var ranked = fuse(words.get(i), vectors.get(i), channelTypes, quota);
            for (var row : ranked) {
                types.merge(row[0], channelTypes.getOrDefault(row[0], "lexical"),
                        (left, right) -> left.equals(right) ? left : "hybrid");
            }
            channels.add(ranked);
        }
        var candidates = DiscoveryTaskPlan.balance(channels, topK);
        if (!candidates.isEmpty()) progress.accept(new Progress(Stage.SELECTING, plan.steps()));
        return discoveryPage(query, eligible, candidates, types, topK, cursor, false, plan);
    }

    private List<List<Object[]>> planWords(SearchQuery query, String eligible, int topK, List<String> inputs) {
        var terms = inputs.stream().map(this::normalizeKeyword)
                .map(text -> new PlanRecall.Input(text, buildPrefixTsQuery(text))).toList();
        var sql = entityManager.createNativeQuery(PlanRecall.lexicalSql(eligible, terms));
        bindEligibility(sql, query);
        sql.setParameter("reader", query.visibilityScope().userId());
        PlanRecall.bindWords(sql, terms);
        return PlanRecall.collect(sql, inputs.size(), topK);
    }

    private List<List<Object[]>> planVectors(SearchQuery query, String eligible, int topK, List<String> inputs) {
        var vectors = vectorIndex.stepVectors(inputs, query.visibilityScope().userId());
        if (vectors.size() != inputs.size()) throw new DiscoveryUnavailableException();
        var sql = entityManager.createNativeQuery(PlanRecall.vectorSql(eligible, vectorIndex.inputHash(), inputs.size()));
        bindEligibility(sql, query);
        sql.setParameter("reader", query.visibilityScope().userId());
        sql.setParameter("generation", vectorIndex.generation());
        for (int i = 0; i < vectors.size(); i++) sql.setParameter("embedding" + i, vectors.get(i));
        return PlanRecall.collect(sql, inputs.size(), topK);
    }

    private Map<Object, DiscoveryTaskPlan.Match> recommendCandidates(SearchQuery query, String eligible,
                                                                      List<Object[]> candidates, DiscoveryTaskPlan plan) {
        var visible = projectCandidates(query, eligible, candidates, true);
        var shortlist = new ArrayList<DiscoveryTaskSelector.Candidate>(visible.size());
        var ordered = new ArrayList<Object[]>(visible.size());
        for (Object[] candidate : candidates) {
            Object[] row = visible.get(candidate[0]);
            if (row == null) continue;
            String documentation = (String) row[7];
            if (documentation.isBlank()) continue;
            ordered.add(candidate);
            shortlist.add(new DiscoveryTaskSelector.Candidate(Objects.toString(row[4], (String) row[2]), documentation));
        }
        var evidence = new HashMap<Object, DiscoveryTaskPlan.Match>();
        if (plan != null) {
            plan.select(taskSelector, query.keyword(), shortlist).forEach((index, match) ->
                    evidence.put(ordered.get(index)[0], match));
            return evidence;
        }
        var selected = taskSelector.select(query.keyword(), shortlist);
        for (var selection : selected) {
            Object[] candidate = ordered.get(selection.index());
            evidence.put(candidate[0], new DiscoveryTaskPlan.Match(selection.evidence(), List.of()));
        }
        return evidence;
    }

    private Page discoveryPage(SearchQuery query, String eligible, List<Object[]> candidates,
                               Map<Object, String> matchTypes, int topK, String cursor, boolean exactOnly) {
        return discoveryPage(query, eligible, candidates, matchTypes, topK, cursor, exactOnly, null);
    }

    private Page discoveryPage(SearchQuery query, String eligible, List<Object[]> candidates,
                               Map<Object, String> matchTypes, int topK, String cursor, boolean exactOnly,
                               DiscoveryTaskPlan plan) {
        List<String> steps = plan == null ? List.of() : plan.steps();
        String fingerprint = cursor == null ? null : discoveryFingerprint(query, topK, candidates, plan);
        int start = 0;
        if (cursor != null) {
            int separator = cursor.indexOf('.');
            if (!fingerprint.equals(cursor.substring(separator + 1))) {
                throw new DomainBadRequestException("error.discovery.cursor.invalid");
            }
            start = Integer.parseInt(cursor, 0, separator, 10);
            if (start >= candidates.size()) throw new DomainBadRequestException("error.discovery.cursor.invalid");
        }
        if (candidates.isEmpty()) return new Page(List.of(), null, steps);

        boolean recommend = !exactOnly && taskSelector != null;
        boolean filter = !exactOnly && candidateFilter != null;
        int batchSize = recommend ? DiscoveryTaskSelector.WINDOW : filter ? DiscoveryCandidateFilter.WINDOW : query.size();
        int end = Math.min(start + batchSize, candidates.size());
        var batch = candidates.subList(start, end);
        Map<Object, DiscoveryTaskPlan.Match> evidence = recommend ? recommendCandidates(query, eligible, batch, plan) : Map.of();
        var selected = recommend ? batch.stream().filter(row -> evidence.containsKey(row[0])).toList()
                : filter ? filterCandidates(query, eligible, batch) : batch;
        // Recheck live eligibility after inference, using only the pinned versions from this batch.
        Map<Object, Object[]> byVersion = selected.isEmpty() ? Map.of() : projectCandidates(query, eligible, selected, false);
        var hits = new ArrayList<Hit>(Math.min(byVersion.size(), query.size()));
        int offset = start;
        while (offset < end && hits.size() < query.size()) {
            Object[] candidate = candidates.get(offset++);
            Object[] row = byVersion.get(candidate[0]);
            if (row != null) hits.add(new Hit((String) row[1], (String) row[2], (String) row[3],
                    (String) row[4], (String) row[5], Boolean.TRUE.equals(row[6]) ? "github" : "platform",
                    Boolean.TRUE.equals(candidate[1]) ? "exact" : matchTypes.getOrDefault(candidate[0], "lexical"),
                    recommend ? evidence.get(candidate[0]).evidence() : null,
                    recommend ? evidence.get(candidate[0]).stepMatches() : List.of(), ((Number) row[0]).longValue()));
        }
        if (offset == candidates.size()) return new Page(hits, null, steps);
        if (fingerprint == null) {
            fingerprint = discoveryFingerprint(query, topK, candidates, plan);
            if (!exactOnly && plan == null && reranker != null) rankedWindows.remember(fingerprint, candidates);
        }
        return new Page(hits, offset + "." + fingerprint, steps);
    }

    private String discoveryFingerprint(SearchQuery query, int topK, List<Object[]> candidates, DiscoveryTaskPlan plan) {
        // Bind an offset to the same identity and order. The digest grants no access to a version.
        var input = new StringBuilder().append(query.visibilityScope().userId()).append('\0')
                .append(query.source()).append('\0').append(query.namespaceId()).append('\0')
                .append(query.labelSlugs()).append('\0').append(query.cardFilters()).append('\0')
                .append(topK).append('\0').append(query.size()).append('\0')
                .append(vectorIndex == null ? "lexical" : vectorIndex.generation()).append('\0')
                .append(taskSelector != null ? "selector" : candidateFilter != null ? "pair" : "recall").append('\0')
                .append(query.keyword()).append('\0');
        if (reranker != null) input.append("rerank:").append(reranker.model()).append('\0');
        if (plan != null) {
            input.append("plan:").append(plan.summary().length()).append(':').append(plan.summary());
            input.append(':').append(plan.steps().size());
            for (var entry : plan.steps()) input.append(':').append(entry.length()).append(':').append(entry);
            for (var entry : plan.constraints()) input.append(':').append(entry.length()).append(':').append(entry);
            input.append('\0');
        }
        if (taskSelector != null) input.append(taskSelector.identity()).append('\0');
        for (Object[] candidate : candidates) input.append(candidate[0]).append(',');
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(input.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private List<Object[]> filterCandidates(SearchQuery query, String eligible, List<Object[]> candidates) {
        var visible = projectCandidates(query, eligible, candidates, false);
        var descriptions = new ArrayList<String>();
        var ordered = new ArrayList<Object[]>();
        for (Object[] candidate : candidates) {
            Object[] row = visible.get(candidate[0]);
            if (row == null) continue;
            ordered.add(candidate);
            if (!Boolean.TRUE.equals(candidate[1])) {
                descriptions.add(row[4] + "\n" + java.util.Objects.toString(row[5], ""));
            }
        }
        var accepted = candidateFilter.accepted(query.keyword(), descriptions);
        int scoreIndex = 0;
        var matches = new ArrayList<Object[]>();
        for (Object[] candidate : ordered) {
            if (Boolean.TRUE.equals(candidate[1]) || accepted.get(scoreIndex++)) matches.add(candidate);
        }
        return matches;
    }

    private Map<Object, Object[]> projectCandidates(SearchQuery query, String eligible, List<Object[]> candidates,
                                                    boolean includeDocumentation) {
        String documentation = includeDocumentation ? ", concat_ws(E'\\n', "
                + "coalesce(nullif(left(latest.parsed_metadata_json ->> 'description', 512), ''), left(s.summary, 512)), "
                + "nullif(left(latest.parsed_metadata_json ->> 'body', 1000), '')) " : " ";
        Query projection = entityManager.createNativeQuery("SELECT latest.id, n.slug, s.slug, latest.version, "
                + "s.display_name, s.summary, s.github_sync_managed" + documentation + eligible + "AND latest.id IN :versions");
        bindEligibility(projection, query);
        projection.setParameter("reader", query.visibilityScope().userId());
        projection.setParameter("versions", candidates.stream().map(row -> row[0]).toList());
        @SuppressWarnings("unchecked")
        List<Object[]> rows = projection.getResultList();
        Map<Object, Object[]> byVersion = new HashMap<>();
        for (Object[] row : rows) byVersion.put(row[0], row);
        return byVersion;
    }

    @SuppressWarnings("unchecked")
    private List<Object[]> semanticCandidates(SearchQuery query, String eligible, int topK) {
        List<String> vectors = vectorIndex.queryVectors(query.keyword(), query.visibilityScope().userId());
        return semanticCandidates(query, eligible, topK, vectors);
    }

    @SuppressWarnings("unchecked")
    private List<Object[]> semanticCandidates(SearchQuery query, String eligible, int topK, List<String> vectors) {
        var distances = new java.util.StringJoiner(", ", "LEAST(", ")");
        for (int i = 0; i < vectors.size(); i++) {
            distances.add("(e.embedding <=> CAST(:embedding" + i + " AS vector))");
        }
        boolean useThreshold = candidateFilter == null && taskSelector == null;
        // The same filtered FROM/WHERE is used by lexical recall and final projection.
        Query sql = entityManager.createNativeQuery("SELECT latest.id, false, s.id " + eligible.replace("WHERE 1=1",
                "JOIN skill_discovery_embedding e ON e.skill_id=s.id AND e.version_id=latest.id WHERE 1=1")
                + "AND e.generation=:generation AND e.input_hash=" + vectorIndex.inputHash()
                + (useThreshold ? " AND " + distances + " <= :maximumDistance" : "")
                + " ORDER BY " + distances + ", s.id LIMIT :topK");
        bindEligibility(sql, query);
        sql.setParameter("reader", query.visibilityScope().userId());
        for (int i = 0; i < vectors.size(); i++) sql.setParameter("embedding" + i, vectors.get(i));
        sql.setParameter("generation", vectorIndex.generation());
        sql.setParameter("topK", topK);
        if (useThreshold) sql.setParameter("maximumDistance", 1 - vectorIndex.threshold);
        return sql.getResultList();
    }

    private List<Object[]> fuse(List<Object[]> lexical, List<Object[]> semantic, Map<Object, String> types, int limit) {
        Map<Object, Object[]> rows = new HashMap<>();
        Map<Object, Double> scores = new HashMap<>();
        for (int i = 0; i < lexical.size(); i++) {
            Object[] row = lexical.get(i);
            rows.put(row[0], row);
            scores.put(row[0], 1.0 / (61 + i));
        }
        for (int i = 0; i < semantic.size(); i++) {
            Object[] row = semantic.get(i);
            boolean alsoLexical = rows.putIfAbsent(row[0], row) != null;
            types.put(row[0], alsoLexical ? "hybrid" : "semantic");
            scores.merge(row[0], 1.0 / (61 + i), Double::sum);
        }
        return rows.values().stream().sorted(Comparator.<Object[], Boolean>comparing(row -> Boolean.TRUE.equals(row[1])).reversed()
                .thenComparing(row -> scores.get(row[0]), Comparator.reverseOrder())
                .thenComparingLong(row -> ((Number) row[2]).longValue())).limit(limit).toList();
    }

    private record RankedSkill(Long skillId, double score) {
    }
}
