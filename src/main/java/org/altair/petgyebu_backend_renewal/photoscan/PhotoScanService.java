package org.altair.petgyebu_backend_renewal.photoscan;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import org.altair.petgyebu_backend_renewal.common.ApiException;
import org.altair.petgyebu_backend_renewal.common.DbErrors;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

@Service
public class PhotoScanService {

    static final int MAX_IMAGE_BYTES = 5 * 1024 * 1024;
    // 5MB를 base64로 만든 길이. 이보다 길면 디코딩하지 않고 거절한다.
    private static final int MAX_BASE64_LENGTH = (MAX_IMAGE_BYTES + 2) / 3 * 4;
    private static final Set<String> MEDIA_TYPES = Set.of("image/jpeg", "image/png");
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    private final PhotoScanUsageRepository usage;
    private final PhotoReader reader;
    private final PhotoScanProperties properties;
    private final Clock clock;

    public PhotoScanService(PhotoScanUsageRepository usage, PhotoReader reader, PhotoScanProperties properties,
            Clock clock) {
        this.usage = usage;
        this.reader = reader;
        this.properties = properties;
        this.clock = clock;
    }

    // 순서: 입력 검증 → 사용 횟수 증가(한도 초과면 429) → 사진 읽기 → 정리.
    // 검증에 실패한 요청은 횟수를 세지 않고, 읽기에 실패한 요청은 센다. 사진과 인식 결과는 저장·로그하지 않는다.
    public List<PhotoScanItem> scan(long userId, String image, String mediaType) {
        if (mediaType == null || !MEDIA_TYPES.contains(mediaType)) {
            throw ApiException.invalidRequest("mediaType", "image/jpeg 또는 image/png만 사용할 수 있습니다.");
        }
        byte[] bytes = decode(image);
        LocalDate today = LocalDate.ofInstant(clock.instant(), SEOUL);
        int count;
        try {
            count = usage.incrementAndGet(userId, today);
        } catch (DataIntegrityViolationException e) {
            // 인증 직후 동시 탈퇴로 사용자 행이 사라졌다면 /users/me와 같이 401로 응답한다.
            if (DbErrors.isForeignKeyViolation(e)) {
                throw ApiException.unauthorized();
            }
            throw e;
        }
        if (count > properties.dailyLimit()) {
            throw ApiException.photoScanLimitExceeded();
        }
        try {
            return PhotoScanItems.normalize(reader.read(bytes, mediaType, today), today);
        } catch (PhotoReaderUnavailableException e) {
            throw ApiException.photoScanUnavailable();
        }
    }

    private static byte[] decode(String image) {
        if (image == null || image.isEmpty()) {
            throw ApiException.invalidRequest("image", "사진이 필요합니다.");
        }
        if (image.length() > MAX_BASE64_LENGTH) {
            throw tooLarge();
        }
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(image);
        } catch (IllegalArgumentException e) {
            throw ApiException.invalidRequest("image", "사진 형식이 올바르지 않습니다.");
        }
        if (bytes.length > MAX_IMAGE_BYTES) {
            throw tooLarge();
        }
        return bytes;
    }

    private static ApiException tooLarge() {
        return ApiException.invalidRequest("image", "사진은 5MB 이하여야 합니다.");
    }
}
