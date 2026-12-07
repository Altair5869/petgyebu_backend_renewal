package org.altair.petgyebu_backend_renewal.photoscan;

import java.time.LocalDate;
import org.springframework.data.relational.core.mapping.Table;

// 저장소 선언용 행 타입. 기본키는 (user_id, scan_date)이고 엔티티로 읽거나 저장하지 않는다.
@Table("photo_scan_usage")
public record PhotoScanUsage(long userId, LocalDate scanDate, int count) {
}
