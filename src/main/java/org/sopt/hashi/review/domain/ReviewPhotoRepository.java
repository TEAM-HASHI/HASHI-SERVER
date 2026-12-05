package org.sopt.hashi.review.domain;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** 리뷰 모듈 소유 테이블만 읽는 사진 projection. 전체 리뷰 Entity/사진 목록을 메모리에 적재하지 않는다. */
@Repository
public class ReviewPhotoRepository {
    private static final String FROM = """
            from review_image i join review r on r.id = i.review_id
            where r.restaurant_id = :restaurantId and r.deleted = false
            """;
    private static final String ORDER = "r.created_at desc, r.id desc, i.display_order, i.id";
    private static final String IDENTITY = "cast(case when i.image_asset_id is not null "
            + "then concat('asset:', i.image_asset_id) else concat('key:', i.file_key) end as binary)";
    private final NamedParameterJdbcTemplate jdbc;

    public ReviewPhotoRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * excludedUserIds는 조회자와 차단 관계인 작성자다. 집계·중복 순위·seek 전에 제외해 페이지 누락·중복이 없게 한다.
     */
    public long count(long restaurantId, Collection<Long> excludedUserIds, boolean distinct,
                      Collection<String> excludedKeys) {
        String expression = distinct ? "count(distinct " + IDENTITY + ")" : "count(*)";
        return jdbc.queryForObject("select " + expression + " " + FROM + authorExclusions(excludedUserIds)
                        + exclusions(excludedKeys),
                parameters(restaurantId, excludedUserIds, excludedKeys), Long.class);
    }

    public List<Photo> find(long restaurantId, Collection<Long> excludedUserIds, boolean distinct,
                            Collection<String> excludedKeys, Position after, int limit) {
        String projection = "i.id, i.file_key, i.image_asset_id, r.created_at, r.id as review_id, i.display_order";
        String where = FROM + authorExclusions(excludedUserIds) + exclusions(excludedKeys);
        String inner = distinct
                ? "select " + projection + ", row_number() over(partition by " + IDENTITY + " order by "
                        + ORDER + ") as duplicate_rank " + where
                : "select " + projection + ", 1 as duplicate_rank " + where;
        String seek = seekAfter(after);
        MapSqlParameterSource parameters = parameters(restaurantId, excludedUserIds, excludedKeys)
                .addValue("limit", limit);
        if (after != null) {
            parameters.addValue("createdAt", after.createdAt()).addValue("reviewId", after.reviewId())
                    .addValue("displayOrder", after.displayOrder()).addValue("imageId", after.imageId());
        }
        // 중복 순위를 먼저 계산한 뒤 seek한다. 이전 페이지의 동일 원본이 다시 노출되지 않는다.
        return jdbc.query("select * from (" + inner + ") photos where duplicate_rank = 1" + seek
                        + " order by created_at desc, review_id desc, display_order, id limit :limit", parameters,
                (rs, row) -> {
                    var createdAt = rs.getTimestamp("created_at");
                    return new Photo(rs.getLong("id"), rs.getString("file_key"),
                            rs.getString("image_asset_id") == null ? null
                                    : UUID.fromString(rs.getString("image_asset_id")),
                            new Position(createdAt == null ? null : createdAt.toLocalDateTime(),
                                    rs.getLong("review_id"), rs.getInt("display_order"), rs.getLong("id")));
                });
    }

    private static String seekAfter(Position after) {
        if (after == null) {
            return "";
        }
        if (after.createdAt() == null) {
            return """
                     and created_at is null and (review_id < :reviewId
                       or (review_id = :reviewId and display_order > :displayOrder)
                       or (review_id = :reviewId and display_order = :displayOrder and id > :imageId))
                    """;
        }
        return """
                 and (created_at is null or created_at < :createdAt
                   or (created_at = :createdAt and review_id < :reviewId)
                   or (created_at = :createdAt and review_id = :reviewId and display_order > :displayOrder)
                   or (created_at = :createdAt and review_id = :reviewId
                       and display_order = :displayOrder and id > :imageId))
                """;
    }

    public Set<String> findExistingKeys(long restaurantId, Collection<Long> excludedUserIds, List<String> keys) {
        Set<String> result = new HashSet<>();
        for (int start = 0; start < keys.size(); start += 500) {
            List<String> batch = keys.subList(start, Math.min(start + 500, keys.size()));
            result.addAll(jdbc.query("select distinct cast(i.file_key as binary) as file_key " + FROM
                            + authorExclusions(excludedUserIds) + " and cast(i.file_key as binary) in (:keys)",
                    parameters(restaurantId, excludedUserIds, List.of()).addValue("keys", batch),
                    (rs, row) -> rs.getString("file_key")));
        }
        return result;
    }

    private static String exclusions(Collection<String> keys) {
        return keys.isEmpty() ? "" : " and (i.file_key is null or cast(i.file_key as binary) not in (:excludedKeys))";
    }

    private static String authorExclusions(Collection<Long> userIds) {
        return userIds.isEmpty() ? "" : " and r.user_id not in (:excludedUserIds)";
    }

    private static MapSqlParameterSource parameters(long restaurantId, Collection<Long> excludedUserIds,
                                                    Collection<String> keys) {
        return new MapSqlParameterSource("restaurantId", restaurantId).addValue("excludedKeys", keys)
                .addValue("excludedUserIds", excludedUserIds);
    }

    public record Position(java.time.LocalDateTime createdAt, long reviewId, int displayOrder, long imageId) { }

    public record Photo(long id, String fileKey, UUID imageAssetId, Position position) {
    }
}
