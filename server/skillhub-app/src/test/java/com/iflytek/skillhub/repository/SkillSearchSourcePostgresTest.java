package com.iflytek.skillhub.repository;

import com.iflytek.skillhub.domain.namespace.Namespace;
import com.iflytek.skillhub.domain.namespace.NamespaceMember;
import com.iflytek.skillhub.domain.namespace.NamespaceRole;
import com.iflytek.skillhub.domain.skill.Skill;
import com.iflytek.skillhub.domain.skill.SkillVersion;
import com.iflytek.skillhub.domain.skill.SkillVersionStatus;
import com.iflytek.skillhub.search.SkillCardFilters;
import com.iflytek.skillhub.domain.skill.SkillVisibility;
import com.iflytek.skillhub.domain.user.UserAccount;
import com.iflytek.skillhub.infra.jpa.SkillSearchDocumentEntity;
import com.iflytek.skillhub.search.SearchQuery;
import com.iflytek.skillhub.search.SearchVisibilityScope;
import com.iflytek.skillhub.search.SkillSearchSource;
import com.iflytek.skillhub.search.postgres.PostgresFullTextQueryService;
import com.iflytek.skillhub.support.PostgresTestImage;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
@Testcontainers
class SkillSearchSourcePostgresTest {
    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>(PostgresTestImage.name())
            .withCreateContainerCmdModifier(cmd -> cmd.getHostConfig().withMemory(256L * 1024 * 1024));

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.jpa.database-platform", () -> "org.hibernate.dialect.PostgreSQLDialect");
        registry.add("spring.flyway.enabled", () -> true);
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
    }

    @Autowired private EntityManager em;
    private PostgresFullTextQueryService query;
    private Namespace team;
    private Skill platform;
    private Skill github;
    private Skill internal;

    @BeforeEach
    void setup() {
        query = new PostgresFullTextQueryService(em);
        em.persist(new UserAccount("source-owner", "Owner", null, null));
        team = new Namespace("source-team", "Source team", "source-owner");
        em.persist(team);
        em.flush();
        platform = fixture("platform", false, SkillVisibility.PUBLIC, false);
        github = fixture("github", true, SkillVisibility.PUBLIC, false);
        fixture("github-two", true, SkillVisibility.PUBLIC, false);
        internal = fixture("internal", true, SkillVisibility.NAMESPACE_ONLY, false);
        fixture("hidden", true, SkillVisibility.PUBLIC, true);
        fixture("private", false, SkillVisibility.PRIVATE, false);
        em.flush();
    }

    @Test
    void sourceFilteringPrecedesPaginationCountAndKeywordRanking() {
        for (String sort : List.of("newest", "downloads", "relevance")) {
            var first = search(SkillSearchSource.GITHUB, sort, 0, SearchVisibilityScope.anonymous());
            var second = search(SkillSearchSource.GITHUB, sort, 1, SearchVisibilityScope.anonymous());
            var beyond = search(SkillSearchSource.GITHUB, sort, 2, SearchVisibilityScope.anonymous());
            assertThat(first.total()).isEqualTo(2);
            assertThat(second.total()).isEqualTo(2);
            assertThat(first.skillIds()).hasSize(1);
            assertThat(second.skillIds()).hasSize(1).doesNotContainAnyElementsOf(first.skillIds());
            assertThat(beyond.skillIds()).isEmpty();
            assertThat(beyond.total()).isEqualTo(2);
            assertThat(search(SkillSearchSource.PLATFORM, sort, 0, SearchVisibilityScope.anonymous()).skillIds())
                    .containsExactly(platform.getId());
            assertThat(search(SkillSearchSource.ALL, sort, 0, SearchVisibilityScope.anonymous()).total()).isEqualTo(3);
        }
    }

    @Test
    void largeOffsetsRemainEmptyWithoutChangingAuthorizedTotals() {
        for (int page : List.of(107_374_183, Integer.MAX_VALUE)) {
            for (String sort : List.of("newest", "downloads", "relevance")) {
                for (SkillSearchSource source : SkillSearchSource.values()) {
                    var result = query.search(new SearchQuery("shared", team.getId(),
                            SearchVisibilityScope.anonymous(), sort, page, 20, List.of(), false, source));
                    assertThat(result.skillIds()).isEmpty();
                    assertThat(result.total()).isEqualTo(source == SkillSearchSource.PLATFORM ? 1
                            : source == SkillSearchSource.GITHUB ? 2 : 3);
                    assertThat(result.page()).isEqualTo(page);
                }
            }
        }
    }

    @Test
    void currentSourceAndPermissionsOverrideStaleSearchDocuments() {
        var member = new SearchVisibilityScope("member", Set.of(team.getId()), Set.of(), false);
        assertThat(search(SkillSearchSource.GITHUB, "newest", 0, member).total()).isEqualTo(3);
        assertThat(search(SkillSearchSource.GITHUB, "newest", 0, SearchVisibilityScope.anonymous()).total()).isEqualTo(2);
        github.setGithubSyncManaged(false);
        internal.setVisibility(SkillVisibility.PRIVATE);
        em.flush();
        assertThat(search(SkillSearchSource.GITHUB, "newest", 0, member).total()).isEqualTo(1);
        assertThat(search(SkillSearchSource.PLATFORM, "newest", 0, member).total()).isEqualTo(2);
    }

    @Test
    void hardFiltersApplyBeforeCountLimitExactAndVersionRecheck() {
        String card = """
                {"skillCard":{"dependency":{"is_ootb":"yes"},"platform":{"os":["linux","linux"]},
                  "capability":{"special_capability":["数据分析"],"methodology":{
                    "domain_specificity":{"score":"偏通用"},"procedural_orientation":{"score":"偏方法"}}},
                  "quality":{"safety":{"level":"Average"}}}}
                """;
        publish(platform, card.replace("数据分析", "软件工程"));
        var special = publish(github, card);
        publish(internal, card);
        em.createNativeQuery("INSERT INTO label_definition(slug,type) VALUES ('filter-test','RECOMMENDED')").executeUpdate();
        em.createNativeQuery("INSERT INTO skill_label(skill_id,label_id) SELECT :id,id FROM label_definition WHERE slug='filter-test'")
                .setParameter("id", platform.getId()).executeUpdate();
        var filters = new SkillCardFilters("yes", List.of("nonUniversal"), List.of("linux"), List.of("数据分析"), List.of("偏通用"),
                List.of("偏方法"), java.util.Map.of("safety", List.of("Average", "Good")));
        var reader = new SearchVisibilityScope("source-owner", Set.of(), Set.of(), false);
        var mixed = new SearchQuery("shared", team.getId(), reader, "newest", 0, 1,
                List.of("filter-test"), true, SkillSearchSource.ALL, filters);
        assertThat(query.search(mixed).total()).isEqualTo(2);
        var first = query.discover(mixed, 10, null);
        assertThat(first.hits()).hasSize(1);
        assertThat(first.nextCursor()).isNotNull();
        assertThat(query.discover(mixed, 10, first.nextCursor()).hits()).hasSize(1);
        var onlySpecial = new SearchQuery("shared", team.getId(), reader, "newest", 0, 1,
                List.of(), true, SkillSearchSource.ALL, filters);
        assertThat(query.discover(onlySpecial, 1, null).hits()).extracting(h -> h.versionId()).containsExactly(special.getId());
        var exact = new SearchQuery("platform", team.getId(), reader, "newest", 0, 1,
                List.of(), true, SkillSearchSource.ALL, filters);
        assertThat(query.discover(exact, 10, null).hits()).isEmpty();
        assertThat(query.eligibleVersions(mixed, List.of(special.getId()))).containsExactly(special.getId());
        special.setParsedMetadataJson("{}");
        em.flush();
        assertThat(query.eligibleVersions(mixed, List.of(special.getId()))).isEmpty();
        assertThat(query.search(onlySpecial).total()).isZero();
    }

    @Test
    void requireEverySelectedSystemOnAnEligibleNonUniversalVersion() {
        String metadata = "{\"skillCard\":{\"platform\":{\"os\":%s}}}";
        publish(platform, metadata.formatted("[\"win\"]"));
        publish(github, metadata.formatted("[\"linux\"]"));
        var both = fixture("both", false, SkillVisibility.PUBLIC, false);
        var pair = publish(both, metadata.formatted("[\"linux\",\"win\",\"macos\"]"));
        var every = fixture("every", false, SkillVisibility.PUBLIC, false);
        publish(every,
                metadata.formatted("[\"win\",\"linux\",\"macos\",\"Android\",\"ios\",\"HarmonyOS\"]"));
        publish(fixture("missing", false, SkillVisibility.PUBLIC, false), "{}");
        publish(fixture("broken", false, SkillVisibility.PUBLIC, false),
                metadata.formatted("[\"linux\",\"win\",\"unknown\"]"));
        var restricted = publish(internal, metadata.formatted("[\"linux\",\"win\"]"));
        var filters = new SkillCardFilters(null, List.of("nonUniversal"), List.of("win", "linux"), List.of(), List.of(),
                List.of(), java.util.Map.of());
        var search = new SearchQuery("shared", team.getId(), SearchVisibilityScope.anonymous(), "relevance", 0, 1,
                List.of(), true, SkillSearchSource.ALL, filters);
        assertThat(query.search(search).skillIds()).containsExactly(both.getId());
        assertThat(query.search(search).total()).isOne();
        assertThat(query.discover(search, 1, null).hits()).extracting(h -> h.versionId()).containsExactly(pair.getId());
        assertThat(query.eligibleVersions(search, List.of(pair.getId(), restricted.getId()))).containsExactly(pair.getId());
        var ranges = new SkillCardFilters(null, SkillCardFilters.COVERAGES, List.of("win", "linux"),
                List.of(), List.of(), List.of(), java.util.Map.of());
        var union = new SearchQuery("shared", team.getId(), SearchVisibilityScope.anonymous(), "newest", 0, 10,
                List.of(), true, SkillSearchSource.ALL, ranges);
        assertThat(query.search(union).skillIds()).containsExactlyInAnyOrder(both.getId(), every.getId());
        assertThat(query.search(union).total()).isEqualTo(2);
        assertThat(query.discover(union, 10, null).hits()).extracting(h -> h.versionId())
                .containsExactlyInAnyOrder(pair.getId(), every.getLatestVersionId());
        var page = new SearchQuery("shared", team.getId(), new SearchVisibilityScope("source-owner", Set.of(), Set.of(), false),
                "newest", 0, 1, List.of(), true, SkillSearchSource.ALL, ranges);
        var otherReader = new SearchQuery("shared", team.getId(), new SearchVisibilityScope("second-reader", Set.of(), Set.of(), false),
                "newest", 0, 1, List.of(), true, SkillSearchSource.ALL, ranges);
        String cursor = query.discover(page, 10, null).nextCursor();
        assertThat(cursor).isNotNull();
        assertThatThrownBy(() -> query.discover(otherReader, 10, cursor))
                .isInstanceOf(com.iflytek.skillhub.domain.shared.exception.DomainBadRequestException.class);
        assertThat(query.discover(page, 10, cursor).hits()).hasSize(1);
        var marked = new SkillCardFilters(null, SkillCardFilters.COVERAGES, List.of(),
                List.of(), List.of(), List.of(), java.util.Map.of());
        assertThat(query.search(new SearchQuery("shared", team.getId(), SearchVisibilityScope.anonymous(), "newest",
                0, 10, List.of(), true, SkillSearchSource.ALL, marked)).skillIds())
                .containsExactlyInAnyOrder(platform.getId(), github.getId(), both.getId(), every.getId());
        var additional = new SkillCardFilters("yes", SkillCardFilters.COVERAGES, List.of("win"),
                List.of(), List.of(), List.of(), java.util.Map.of());
        assertThat(query.search(new SearchQuery("shared", team.getId(), SearchVisibilityScope.anonymous(), "newest",
                0, 10, List.of(), true, SkillSearchSource.ALL, additional)).total()).isZero();
        em.persist(new UserAccount("member", "Member", null, null));
        var membership = new NamespaceMember(team.getId(), "member", NamespaceRole.MEMBER);
        em.persist(membership);
        em.flush();
        var member = new SearchQuery("shared", team.getId(),
                new SearchVisibilityScope("member", Set.of(team.getId()), Set.of(), false), "newest", 0, 1,
                List.of(), true, SkillSearchSource.ALL, filters);
        assertThat(query.search(member).total()).isEqualTo(2);
        assertThat(query.eligibleVersions(member, List.of(restricted.getId()))).containsExactly(restricted.getId());
        em.remove(membership);
        em.flush();
        assertThat(query.eligibleVersions(member, List.of(restricted.getId()))).isEmpty();
        var replacement = new SkillVersion(both.getId(), "2.0.0", "source-owner");
        replacement.setStatus(SkillVersionStatus.PUBLISHED);
        replacement.setDownloadReady(true);
        replacement.setParsedMetadataJson(metadata.formatted("[\"win\",\"linux\"]"));
        em.persist(replacement);
        em.flush();
        both.setLatestVersionId(replacement.getId());
        em.flush();
        assertThat(query.eligibleVersions(search, List.of(pair.getId(), replacement.getId())))
                .containsExactly(replacement.getId());
        replacement.setStatus(SkillVersionStatus.YANKED);
        em.flush();
        assertThat(query.eligibleVersions(search, List.of(replacement.getId()))).isEmpty();
    }

    @Test
    void projectionTracksCardUpdatesWithoutRemovingLabelOnlyMatches() {
        var latest = publish(platform, "{}");
        publish(github, """
                {"skillCard":{"capability":{"special_capability":[["数据分析"],123]},
                  "platform":{"os":["win","unknown"]}}}
                """);
        em.createNativeQuery("INSERT INTO label_definition(slug,type) VALUES ('no-card','RECOMMENDED')").executeUpdate();
        em.createNativeQuery("INSERT INTO skill_label(skill_id,label_id) SELECT :id,id FROM label_definition WHERE slug='no-card'")
                .setParameter("id", platform.getId()).executeUpdate();
        var filters = new SkillCardFilters(null, List.of(), List.of(), List.of("数据分析", "软件工程"),
                List.of(), List.of(), java.util.Map.of());
        var mixed = new SearchQuery("shared", team.getId(), SearchVisibilityScope.anonymous(), "newest",
                0, 10, List.of("no-card"), true, SkillSearchSource.ALL, filters);
        assertThat(query.search(mixed).skillIds()).containsExactly(platform.getId());
        var grades = new SkillCardFilters("no", List.of("nonUniversal"), List.of("win"), filters.capabilities(),
                List.of(), List.of(), java.util.Map.of("cost_awareness", List.of("Good"), "actionability", List.of("Average"),
                "completeness", List.of("Poor"), "maintainability", List.of("Good"), "safety", List.of("Good")));
        var all = new SearchQuery("shared", team.getId(), SearchVisibilityScope.anonymous(), "newest",
                0, 10, List.of(), true, SkillSearchSource.ALL, grades);
        assertThat(query.search(all).total()).isZero();
        latest.setParsedMetadataJson("""
                {"skillCard":{"capability":{"special_capability":["软件工程"]},"dependency":{"is_ootb":"no"},
                "platform":{"os":["win","win"]},"quality":{"cost_awareness":{"level":"Good"},
                "safety":{"level":"Good"},"actionability":{"level":"Average"},
                "completeness":{"level":"Poor"},"maintainability":{"level":"Good"}}}}
                """);
        em.flush();
        assertThat(query.search(all).skillIds()).containsExactly(platform.getId());
        latest.setParsedMetadataJson("{}");
        em.flush();
        assertThat(query.search(all).total()).isZero();
        assertThat(query.search(mixed).total()).isOne();
    }

    private SkillVersion publish(Skill skill, String metadata) {
        var version = new SkillVersion(skill.getId(), "1.0.0", "source-owner");
        version.setStatus(SkillVersionStatus.PUBLISHED);
        version.setDownloadReady(true);
        version.setParsedMetadataJson(metadata);
        em.persist(version);
        em.flush();
        skill.setLatestVersionId(version.getId());
        em.flush();
        return version;
    }

    private com.iflytek.skillhub.search.SearchResult search(
            SkillSearchSource source, String sort, int page, SearchVisibilityScope scope) {
        return query.search(new SearchQuery("shared", team.getId(), scope, sort, page, 1, List.of(), false, source));
    }

    private Skill fixture(String slug, boolean synced, SkillVisibility visibility, boolean hidden) {
        Skill skill = new Skill(team.getId(), slug, "source-owner", visibility);
        skill.setDisplayName("Shared skill");
        skill.setSummary("Shared content from distinct sources");
        skill.setGithubSyncManaged(synced);
        skill.setHidden(hidden);
        em.persist(skill);
        em.flush();
        // Deliberately identical titles and stale PUBLIC index visibility: current Skill must authorize.
        em.persist(new SkillSearchDocumentEntity(skill.getId(), team.getId(), team.getSlug(), "source-owner",
                "Shared skill", "Shared content", "shared", "shared skill", null, "PUBLIC", "ACTIVE"));
        return skill;
    }
}
