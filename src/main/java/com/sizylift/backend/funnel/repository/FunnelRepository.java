package com.sizylift.backend.funnel.repository;

import com.sizylift.backend.funnel.dto.FunnelEvent;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class FunnelRepository {
    private static final String INSERT = """
            INSERT INTO sizylift.funnel_event (id, visitor, device, source, campaign, content, event, playback_second)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT (id) DO NOTHING
            """;
    private static final String CLEANUP = """
            DELETE FROM sizylift.funnel_event WHERE occurred_at < now() - interval '25 months'
            """;

    // Сначала сворачиваем события одного браузера в каждом срезе. Дневные уникальные нельзя суммировать.
    private static final String REPORT = """
            WITH events AS (
                SELECT *, occurred_at >= ? AS current_period,
                       (occurred_at AT TIME ZONE 'Europe/Moscow')::date AS day
                FROM sizylift.funnel_event
                WHERE occurred_at >= ? AND occurred_at < ?
                  AND (? = '' OR device = ?) AND (? = '' OR source = ?) AND (? = '' OR campaign = ?)
            ), people AS (
                SELECT current_period, visitor, day, device, source, campaign, content,
                       count(*) FILTER (WHERE event IN ('VIEW','GUIDE_VIEW')) AS views,
                       count(*) FILTER (WHERE event = 'VIEW') AS landings,
                       count(*) FILTER (WHERE event = 'STORE') AS store,
                       count(*) FILTER (WHERE event = 'GUIDE') AS guide,
                       count(*) FILTER (WHERE event = 'DIARY') AS diary,
                       count(*) FILTER (WHERE event = 'WEB') AS web,
                       count(*) FILTER (WHERE event = 'BACK') AS backs,
                       bool_or(event = 'PLAY') AS played,
                       bool_or(event = 'SOUND') AS sound,
                       bool_or(event = 'FULLSCREEN') AS expanded,
                       bool_or(event = 'Q25') AS q25, bool_or(event = 'Q50') AS q50,
                       bool_or(event = 'Q75') AS q75, bool_or(event = 'COMPLETE') AS completed,
                       bool_or(event = 'GUIDE_PLAY') AS tutorial,
                       bool_or(event = 'GUIDE_COMPLETE') AS finished,
                       bool_or(event = 'GUIDE_FULLSCREEN') AS enlarged,
                       max(playback_second) AS last_second
                FROM events
                GROUP BY current_period, visitor, GROUPING SETS ((), (day), (device), (source,campaign,content))
                HAVING current_period OR (grouping(day,device,source) = 7)
            ), visitors AS (
                SELECT *, store + diary + web > 0 AS converted FROM people WHERE views > 0
            ), summary AS (
                SELECT current_period, day::text, device, source, campaign, content,
                       sum(views) AS views, sum(landings) AS landing_views, count(*) AS visitors, count(*) FILTER (WHERE landings > 0) AS arrivals,
                       sum(store) AS store, sum(guide) AS guide, sum(diary) AS diary, sum(web) AS web, sum(backs) AS backs,
                       count(*) FILTER (WHERE converted) AS converted,
                       count(*) FILTER (WHERE landings > 0 AND store > 0) AS android,
                       count(*) FILTER (WHERE landings > 0 AND guide > 0) AS ios,
                       count(*) FILTER (WHERE landings > 0 AND guide > 0 AND diary > 0) AS opened,
                       count(*) FILTER (WHERE played) AS played,
                       count(*) FILTER (WHERE sound AND played) AS sound,
                       count(*) FILTER (WHERE expanded) AS expanded,
                       count(*) FILTER (WHERE played AND sound AND converted) AS audible,
                       count(*) FILTER (WHERE played AND NOT sound AND converted) AS silent,
                       count(*) FILTER (WHERE q25) AS q25, count(*) FILTER (WHERE q50) AS q50,
                       count(*) FILTER (WHERE q75) AS q75, count(*) FILTER (WHERE completed) AS completed,
                       count(*) FILTER (WHERE tutorial) AS tutorial,
                       count(*) FILTER (WHERE finished) AS finished,
                       count(*) FILTER (WHERE enlarged) AS enlarged
                FROM visitors
                GROUP BY current_period, day, device, source, campaign, content
            ), exits AS (
                SELECT last_second, count(*) AS n FROM visitors
                WHERE current_period AND day IS NULL AND device IS NULL AND source IS NULL
                  AND played AND NOT completed AND last_second IS NOT NULL
                GROUP BY last_second ORDER BY n DESC, last_second LIMIT 1
            )
            SELECT summary.*, exits.last_second, exits.n FROM summary
            LEFT JOIN exits ON current_period AND day IS NULL AND device IS NULL AND source IS NULL
            ORDER BY (source IS NOT NULL), day NULLS FIRST, device NULLS FIRST, current_period DESC,
                     visitors DESC, source, campaign, content LIMIT 1000
            """;

    private final JdbcTemplate jdbc;

    public FunnelRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(FunnelEvent e) {
        jdbc.update(INSERT, e.id(), e.visitor(), e.device().name(), e.source(), e.campaign(),
                e.content(), e.event().name(), e.second());
    }

    public List<Map<String, Object>> report(LocalDate previous, LocalDate from, LocalDate end, ZoneId zone,
                                             String device, String source, String campaign) {
        return jdbc.queryForList(REPORT, from.atStartOfDay(zone).toOffsetDateTime(),
                previous.atStartOfDay(zone).toOffsetDateTime(), end.atStartOfDay(zone).toOffsetDateTime(),
                device, device, source, source, campaign, campaign);
    }

    public void cleanup() {
        jdbc.update(CLEANUP);
    }
}
