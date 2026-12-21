package org.altair.petgyebu_backend_renewal.stats;

import java.time.Duration;
import java.time.YearMonth;
import java.util.List;
import java.util.Optional;
import org.altair.petgyebu_backend_renewal.stats.StatsService.Stats;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

// 월 통계 Redis 캐시(실험, 기본 꺼짐). 사용자마다 Hash 하나(stats:{userId}, 필드 = 월, 값 = Stats JSON)를 두고
// 지출·예산이 바뀌면 그 사용자의 Hash를 통째로 지운다. 수정·삭제는 어느 월이 바뀌었는지 모르므로 월 단위로 지우지 않는다.
// Redis 오류는 캐시 미스로 보고 DB 결과로 응답한다. 정답은 항상 DB에 있다.
// shortcut: DB를 읽은 뒤 저장하기 전에 쓰기+삭제가 끼어들면 옛 값이 TTL(10분)까지 남는다. 허용 못 하면 버전 키로 바꾼다.
// 탈퇴가 끼어들면 탈퇴한 사용자의 통계가 TTL까지 남는다(세션 확인이 401이라 조회는 안 된다).
@Component
public class StatsCache {

    private static final Logger log = LoggerFactory.getLogger(StatsCache.class);
    static final Duration TTL = Duration.ofMinutes(10);

    // HSET과 TTL을 한 번에 원자적으로 건다. EXPIRE NX(Redis 7+)는 Hash가 처음 생길 때만 TTL을 정하므로
    // 다른 월을 계속 저장해도 Hash의 모든 필드는 생긴 지 TTL 안에 함께 지워진다.
    private static final RedisScript<Long> PUT = RedisScript.of(
            "redis.call('HSET', KEYS[1], ARGV[1], ARGV[2]); return redis.call('EXPIRE', KEYS[1], ARGV[3], 'NX')",
            Long.class);

    private final boolean enabled;
    private final StringRedisTemplate redis;
    private final JsonMapper json;

    public StatsCache(@Value("${petgyebu.stats-cache.enabled:false}") boolean enabled,
            StringRedisTemplate redis, JsonMapper json) {
        this.enabled = enabled;
        this.redis = redis;
        this.json = json;
    }

    Optional<Stats> get(long userId, YearMonth month) {
        if (!enabled) {
            return Optional.empty();
        }
        try {
            Object value = redis.opsForHash().get(key(userId), month.toString());
            return value == null ? Optional.empty() : Optional.of(json.readValue((String) value, Stats.class));
        } catch (RuntimeException e) {
            log.warn("stats cache read failed: {}", e.toString());
            return Optional.empty();
        }
    }

    void put(long userId, Stats stats) {
        if (!enabled) {
            return;
        }
        try {
            redis.execute(PUT, List.of(key(userId)), stats.month().toString(),
                    json.writeValueAsString(stats), String.valueOf(TTL.toSeconds()));
        } catch (RuntimeException e) {
            log.warn("stats cache write failed: {}", e.toString());
        }
    }

    // 쓰기가 커밋된 뒤 부른다. 실패하면 옛 값이 TTL까지 남을 수 있지만 이미 커밋된 쓰기를 실패로 돌리지 않는다.
    public void evict(long userId) {
        if (!enabled) {
            return;
        }
        try {
            redis.delete(key(userId));
        } catch (RuntimeException e) {
            log.warn("stats cache evict failed: {}", e.toString());
        }
    }

    private static String key(long userId) {
        return "stats:" + userId;
    }
}
