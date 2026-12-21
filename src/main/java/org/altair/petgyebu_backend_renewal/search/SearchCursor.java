package org.altair.petgyebu_backend_renewal.search;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.HexFormat;
import org.altair.petgyebu_backend_renewal.common.ApiException;

// 발급한 사용자·검색어에서만 유효한 불투명 커서. base64url("userId:queryHash:YYYY-MM-DD:id"). 검색어 원문은 넣지 않는다.
public record SearchCursor(long userId, String queryHash, LocalDate expenseDate, long id) {

    public String encode() {
        String raw = userId + ":" + queryHash + ":" + expenseDate + ":" + id;
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    public static SearchCursor decode(String token, long userId, MemoSearchQuery query) {
        SearchCursor cursor;
        try {
            String[] parts = new String(Base64.getUrlDecoder().decode(token), StandardCharsets.UTF_8).split(":", -1);
            if (parts.length != 4) {
                throw ApiException.invalidCursor();
            }
            cursor = new SearchCursor(Long.parseLong(parts[0]), parts[1], LocalDate.parse(parts[2]),
                    Long.parseLong(parts[3]));
        } catch (IllegalArgumentException | DateTimeParseException e) {
            throw ApiException.invalidCursor();
        }
        if (cursor.userId != userId || !cursor.queryHash.equals(hash(query))) {
            throw ApiException.invalidCursor();
        }
        return cursor;
    }

    public static String hash(MemoSearchQuery q) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(q.text().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 8);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
