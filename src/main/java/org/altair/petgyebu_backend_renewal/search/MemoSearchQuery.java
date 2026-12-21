package org.altair.petgyebu_backend_renewal.search;

import org.altair.petgyebu_backend_renewal.common.ApiException;

public record MemoSearchQuery(String text) {

    static final int MAX_CODE_POINTS = 50;

    public static MemoSearchQuery parse(String raw) {
        String text = raw == null ? "" : raw.strip();
        if (text.isEmpty()) {
            throw ApiException.invalidRequest("q", "검색어를 입력해 주세요.");
        }
        // PostgreSQL TEXT는 NUL 문자를 저장할 수 없다.
        if (text.indexOf('\0') >= 0) {
            throw ApiException.invalidRequest("q", "사용할 수 없는 문자가 있습니다.");
        }
        if (text.codePointCount(0, text.length()) > MAX_CODE_POINTS) {
            throw ApiException.invalidRequest("q", "최대 " + MAX_CODE_POINTS + "자입니다.");
        }
        return new MemoSearchQuery(text);
    }

    public String likePattern() {
        return "%" + text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
    }
}
