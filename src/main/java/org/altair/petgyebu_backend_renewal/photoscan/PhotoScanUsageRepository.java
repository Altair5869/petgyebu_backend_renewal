package org.altair.petgyebu_backend_renewal.photoscan;

import java.time.LocalDate;
import org.springframework.data.jdbc.repository.query.Modifying;
import org.springframework.data.jdbc.repository.query.Query;
import org.springframework.data.repository.Repository;

// 사용자별·서울 날짜별 사진 인식 호출 횟수. 사진과 인식 결과는 저장하지 않고 횟수만 센다.
public interface PhotoScanUsageRepository extends Repository<PhotoScanUsage, Long> {

    // 한 문장이라 동시 요청에도 횟수가 어긋나지 않는다. 증가한 뒤의 횟수를 돌려준다.
    @Query("""
            INSERT INTO photo_scan_usage (user_id, scan_date, count)
            VALUES (:userId, :scanDate, 1)
            ON CONFLICT (user_id, scan_date)
            DO UPDATE SET count = photo_scan_usage.count + 1
            RETURNING count
            """)
    int incrementAndGet(long userId, LocalDate scanDate);

    // 탈퇴 전용. 사용자의 호출 횟수 행을 모두 지운다.
    @Modifying
    @Query("DELETE FROM photo_scan_usage WHERE user_id = :userId")
    int deleteAllOfUser(long userId);
}
