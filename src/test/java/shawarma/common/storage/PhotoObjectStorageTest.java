package shawarma.common.storage;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;

class PhotoObjectStorageTest {

    @ParameterizedTest
    @CsvSource({
        "'', access, secret",
        "http://127.0.0.1:8333, '', secret",
        "http://127.0.0.1:8333, access, ' '",
        "'http://bad host', access, secret",
        "127.0.0.1:8333, access, secret"
    })
    void startsWithAnUnusableConfigurationAndRejectsWrites(String endpoint, String access, String secret) {
        var storage = new PhotoObjectStorage(endpoint, "shawarma-photos", "us-east-1", access, secret);

        assertThatExceptionOfType(ApiException.class)
                .isThrownBy(storage::requireConfigured)
                .extracting(ApiException::getCode)
                .isEqualTo(ErrorCode.PHOTO_STORAGE_UNAVAILABLE);
        assertThatExceptionOfType(ApiException.class)
                .isThrownBy(() -> storage.put("photos/example", new byte[] {1}, "image/jpeg"))
                .extracting(ApiException::getCode)
                .isEqualTo(ErrorCode.PHOTO_STORAGE_UNAVAILABLE);
    }

    @Test
    void configurationCheckDoesNotContactTheEndpoint() {
        var storage = new PhotoObjectStorage("http://127.0.0.1:1", "shawarma-photos", "us-east-1", "access", "secret");
        try {
            assertThatCode(storage::requireConfigured).doesNotThrowAnyException();
        } finally {
            storage.close();
        }
    }
}
