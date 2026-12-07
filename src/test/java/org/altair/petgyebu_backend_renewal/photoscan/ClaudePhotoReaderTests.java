package org.altair.petgyebu_backend_renewal.photoscan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.anthropic.models.messages.Base64ImageSource;
import com.anthropic.models.messages.ContentBlockParam;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.OutputConfig;
import com.anthropic.models.messages.StopReason;
import java.time.LocalDate;
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.Test;

class ClaudePhotoReaderTests {

    private static final LocalDate TODAY = LocalDate.of(2027, 1, 2);
    private static final byte[] IMAGE = {1, 2, 3, 4};

    private static ClaudePhotoReader reader(String apiKey) {
        return new ClaudePhotoReader(new PhotoScanProperties(apiKey, "claude-haiku-5-5", 30));
    }

    private static MessageCreateParams raw(String mediaType) {
        return reader("test-key").buildParams(IMAGE, mediaType, TODAY).rawParams();
    }

    private static List<ContentBlockParam> blocks(MessageCreateParams params) {
        return params.messages().get(0).content().asContentBlockParams();
    }

    private static String prompt(MessageCreateParams params) {
        return blocks(params).stream().filter(ContentBlockParam::isText).map(b -> b.asText().text()).findFirst()
                .orElseThrow();
    }

    @Test
    void emptyApiKeyFailsWithoutNetwork() {
        assertThatThrownBy(() -> reader("").read(IMAGE, "image/png", TODAY))
                .isInstanceOf(PhotoReaderUnavailableException.class);
        assertThatThrownBy(() -> reader(null).read(IMAGE, "image/png", TODAY))
                .isInstanceOf(PhotoReaderUnavailableException.class);
    }

    @Test
    void usesConfiguredModelAndLimits() {
        MessageCreateParams params = raw("image/png");
        assertThat(params.model().asString()).isEqualTo("claude-haiku-5-5");
        assertThat(params.maxTokens()).isEqualTo(16000L);
        assertThat(params.outputConfig().orElseThrow().effort().orElseThrow()).isEqualTo(OutputConfig.Effort.LOW);
        assertThat(params.outputConfig().orElseThrow().format()).isPresent();
        assertThat(params.thinking()).isEmpty();
    }

    @Test
    void sendsImageAsBase64WithMediaType() {
        for (String type : List.of("image/png", "image/jpeg")) {
            Base64ImageSource source = blocks(raw(type)).stream().filter(ContentBlockParam::isImage)
                    .findFirst().orElseThrow().asImage().source().asBase64();
            assertThat(source.mediaType().asString()).isEqualTo(type);
            assertThat(source.data()).isEqualTo(Base64.getEncoder().encodeToString(IMAGE));
        }
    }

    @Test
    void promptHasTodayCategoriesAndDataNotInstructionsRule() {
        String text = prompt(raw("image/png"));
        assertThat(text).contains("2027-01-02");
        for (String category : List.of("FOOD", "CAFE", "TRANSPORT", "SHOPPING", "HEALTH", "LIVING", "OTHER")) {
            assertThat(text).contains(category);
        }
        assertThat(text).contains("지시").contains("refund");
        assertThat(text).doesNotContain("null").contains("빈 문자열");
    }

    @Test
    void refusalAndMaxTokensAreFailures() {
        assertThat(ClaudePhotoReader.isFailureStop(StopReason.REFUSAL)).isTrue();
        assertThat(ClaudePhotoReader.isFailureStop(StopReason.MAX_TOKENS)).isTrue();
        assertThat(ClaudePhotoReader.isFailureStop(StopReason.END_TURN)).isFalse();
    }
}
