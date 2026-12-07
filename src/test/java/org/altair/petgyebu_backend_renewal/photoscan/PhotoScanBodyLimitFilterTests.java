package org.altair.petgyebu_backend_renewal.photoscan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class PhotoScanBodyLimitFilterTests {

    private final PhotoScanBodyLimitFilter filter = new PhotoScanBodyLimitFilter();

    // 길이를 모르는(chunked) 요청처럼 Content-Length를 -1로 돌려준다.
    private static MockHttpServletRequest chunked(String uri, int bytes) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", uri) {
            @Override
            public long getContentLengthLong() {
                return -1;
            }
        };
        request.setContent(new byte[bytes]);
        return request;
    }

    @Test
    void unknownLengthBodyOverLimitFailsWhileReading() {
        MockHttpServletRequest request = chunked(PhotoScanBodyLimitFilter.PATH, 8_388_609);

        assertThatThrownBy(() -> filter.doFilter(request, new MockHttpServletResponse(),
                (req, res) -> req.getInputStream().readAllBytes()))
                .isInstanceOf(RequestBodyTooLargeException.class);
    }

    @Test
    void unknownLengthBodyAtLimitIsReadFully() throws Exception {
        MockHttpServletRequest request = chunked(PhotoScanBodyLimitFilter.PATH, 8_388_608);
        AtomicBoolean read = new AtomicBoolean();

        filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> {
            read.set(req.getInputStream().readAllBytes().length == 8_388_608);
        });

        assertThat(read).isTrue();
    }

    @Test
    void otherPathsAreNotLimited() throws Exception {
        MockHttpServletRequest request = chunked("/api/v1/expenses", 8_388_609);
        AtomicBoolean read = new AtomicBoolean();

        filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> {
            read.set(req.getInputStream().readAllBytes().length == 8_388_609);
        });

        assertThat(read).isTrue();
    }

    @Test
    void contentLengthOverLimitIsRejectedWithoutCallingTheChain() throws IOException, Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", PhotoScanBodyLimitFilter.PATH);
        request.setContent(new byte[8_388_609]);
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean called = new AtomicBoolean();

        filter.doFilter(request, response, (req, res) -> called.set(true));

        assertThat(called).isFalse();
        assertThat(response.getStatus()).isEqualTo(400);
        assertThat(response.getContentAsString()).contains("INVALID_REQUEST").contains("\"field\":\"image\"");
    }
}
