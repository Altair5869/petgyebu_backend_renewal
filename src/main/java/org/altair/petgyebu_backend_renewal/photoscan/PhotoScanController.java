package org.altair.petgyebu_backend_renewal.photoscan;

import java.util.List;
import org.altair.petgyebu_backend_renewal.auth.AuthUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class PhotoScanController {

    // 요청 본문은 서비스에서 검증한다. 필드가 없을 때도 같은 INVALID_REQUEST 형식을 쓰기 위해서다.
    record PhotoScanRequest(String image, String mediaType) {
    }

    record PhotoScanResponse(List<PhotoScanItem> items) {
    }

    private final PhotoScanService photoScanService;

    public PhotoScanController(PhotoScanService photoScanService) {
        this.photoScanService = photoScanService;
    }

    @PostMapping("/expenses/photo-scan")
    PhotoScanResponse scan(@AuthenticationPrincipal AuthUser authUser, @RequestBody PhotoScanRequest request) {
        return new PhotoScanResponse(
                photoScanService.scan(authUser.userId(), request.image(), request.mediaType()));
    }
}
