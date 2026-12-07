package org.altair.petgyebu_backend_renewal.photoscan;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

// photo-scan 요청 본문을 읽기 전에 크기를 제한한다. 5MB 사진 검사는 Jackson이 본문 전체를 문자열로 만든 뒤에야
// 실행되므로, 이 필터가 없으면 인증된 클라이언트가 큰 본문을 반복해서 보내 메모리를 소진시킬 수 있다.
// Content-Length가 있으면 읽지 않고 바로 거절하고, 길이를 모르는(chunked) 요청은 한도를 넘는 순간 읽기를 실패시킨다.
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
class PhotoScanBodyLimitFilter extends OncePerRequestFilter {

    static final String PATH = "/api/v1/expenses/photo-scan";
    // base64 5MB 사진(약 6.99M자)과 JSON 구조를 넣고도 남는 값이다.
    static final long MAX_BODY_BYTES = 8_388_608L;

    private static final String TOO_LARGE_JSON = "{\"code\":\"INVALID_REQUEST\",\"message\":\"요청 값이 올바르지 않습니다.\","
            + "\"fields\":[{\"field\":\"image\",\"message\":\"요청 본문이 너무 큽니다.\"}]}";

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !HttpMethod.POST.matches(request.getMethod()) || !PATH.equals(request.getRequestURI());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (request.getContentLengthLong() > MAX_BODY_BYTES) {
            writeTooLarge(response);
            return;
        }
        chain.doFilter(new LimitedRequest(request), response);
    }

    static void writeTooLarge(HttpServletResponse response) throws IOException {
        response.setStatus(HttpStatus.BAD_REQUEST.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(TOO_LARGE_JSON);
    }

    private static final class LimitedRequest extends HttpServletRequestWrapper {

        private ServletInputStream stream;

        LimitedRequest(HttpServletRequest request) {
            super(request);
        }

        @Override
        public ServletInputStream getInputStream() throws IOException {
            if (stream == null) {
                stream = new LimitedStream(super.getInputStream());
            }
            return stream;
        }

        @Override
        public BufferedReader getReader() throws IOException {
            String name = getCharacterEncoding();
            Charset charset = name == null ? StandardCharsets.UTF_8 : Charset.forName(name);
            return new BufferedReader(new InputStreamReader(getInputStream(), charset));
        }
    }

    private static final class LimitedStream extends ServletInputStream {

        private final ServletInputStream delegate;
        private long total;

        LimitedStream(ServletInputStream delegate) {
            this.delegate = delegate;
        }

        private void count(long n) throws IOException {
            if (n > 0) {
                total += n;
                if (total > MAX_BODY_BYTES) {
                    throw new RequestBodyTooLargeException();
                }
            }
        }

        @Override
        public int read() throws IOException {
            int b = delegate.read();
            if (b >= 0) {
                count(1);
            }
            return b;
        }

        @Override
        public int read(byte[] buf, int off, int len) throws IOException {
            int n = delegate.read(buf, off, len);
            count(n);
            return n;
        }

        @Override
        public boolean isFinished() {
            return delegate.isFinished();
        }

        @Override
        public boolean isReady() {
            return delegate.isReady();
        }

        @Override
        public void setReadListener(ReadListener listener) {
            delegate.setReadListener(listener);
        }

        @Override
        public void close() throws IOException {
            delegate.close();
        }
    }
}
