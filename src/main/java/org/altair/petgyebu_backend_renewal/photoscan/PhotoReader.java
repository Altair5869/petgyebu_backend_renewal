package org.altair.petgyebu_backend_renewal.photoscan;

import java.time.LocalDate;
import java.util.List;

// 사진 한 장에서 지출 후보를 읽는다. 실패하면 PhotoReaderUnavailableException을 던진다.
public interface PhotoReader {

    List<ScannedExpense> read(byte[] image, String mediaType, LocalDate today);
}
