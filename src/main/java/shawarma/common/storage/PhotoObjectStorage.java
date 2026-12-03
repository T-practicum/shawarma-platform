package shawarma.common.storage;

import jakarta.annotation.PreDestroy;
import java.io.InputStream;
import java.net.URI;
import java.time.Duration;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;

@Slf4j
@Component
public class PhotoObjectStorage {

    private final String bucket;
    private final S3Client client;

    public PhotoObjectStorage(
            @Value("${media.s3.endpoint}") String endpoint,
            @Value("${media.s3.bucket}") String bucket,
            @Value("${media.s3.region}") String region,
            @Value("${media.s3.access-key}") String accessKey,
            @Value("${media.s3.secret-key}") String secretKey) {
        this.bucket = bucket;
        this.client = createClient(endpoint, bucket, region, accessKey, secretKey);
    }

    public boolean isConfigured() {
        return client != null;
    }

    public void requireConfigured() {
        if (!isConfigured()) {
            throw unavailable();
        }
    }

    @SuppressWarnings("PMD.PreserveStackTrace") // В журнале оставляем операцию и тип сбоя SDK.
    public void put(String objectKey, byte[] bytes, String contentType) {
        requireConfigured();
        try {
            client.putObject(
                    request -> request.bucket(bucket).key(objectKey).contentType(contentType),
                    RequestBody.fromBytes(bytes));
        } catch (SdkException exception) {
            log.atWarn()
                    .addArgument(() -> exception.getClass().getSimpleName())
                    .log("Запись фото в S3 завершилась ошибкой ({})");
            throw unavailable();
        }
    }

    @SuppressWarnings("PMD.PreserveStackTrace") // Подробности SDK могут содержать данные запроса.
    public InputStream open(String objectKey) {
        requireConfigured();
        try {
            return client.getObject(request -> request.bucket(bucket).key(objectKey));
        } catch (NoSuchKeyException exception) {
            log.warn("Файл опубликованного фото отсутствует в S3: {}", objectKey);
            throw new ApiException(ErrorCode.RESOURCE_NOT_FOUND, "Фото не найдено", exception);
        } catch (SdkException exception) {
            log.atWarn()
                    .addArgument(() -> exception.getClass().getSimpleName())
                    .log("Чтение фото из S3 завершилось ошибкой ({})");
            throw unavailable();
        }
    }

    @SuppressWarnings("PMD.PreserveStackTrace") // Подробности SDK могут содержать данные запроса.
    public void delete(String objectKey) {
        requireConfigured();
        try {
            client.deleteObject(request -> request.bucket(bucket).key(objectKey));
        } catch (NoSuchKeyException ignored) {
            // Объект мог быть удалён при предыдущей попытке.
        } catch (SdkException exception) {
            log.atWarn()
                    .addArgument(() -> exception.getClass().getSimpleName())
                    .log("Удаление фото из S3 завершилось ошибкой ({})");
            throw unavailable();
        }
    }

    @PreDestroy
    void close() {
        if (client != null) {
            client.close();
        }
    }

    private static S3Client createClient(
            String endpoint, String bucket, String region, String accessKey, String secretKey) {
        if (endpoint.isBlank()) {
            return null;
        }
        if (bucket.isBlank() || region.isBlank() || accessKey.isBlank() || secretKey.isBlank()) {
            log.warn(
                    "Загрузка фото отключена. Заполните MEDIA_S3_BUCKET, MEDIA_S3_REGION, MEDIA_S3_ACCESS_KEY и MEDIA_S3_SECRET_KEY.");
            return null;
        }
        try {
            URI uri = URI.create(endpoint);
            if (uri.getHost() == null
                    || !("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))) {
                log.warn("Загрузка фото отключена. Проверьте URL в MEDIA_S3_ENDPOINT.");
                return null;
            }
            return S3Client.builder()
                    .endpointOverride(uri)
                    .region(Region.of(region))
                    .credentialsProvider(
                            StaticCredentialsProvider.create(AwsBasicCredentials.create(accessKey, secretKey)))
                    .serviceConfiguration(S3Configuration.builder()
                            .pathStyleAccessEnabled(true)
                            .chunkedEncodingEnabled(false)
                            .build())
                    .httpClientBuilder(UrlConnectionHttpClient.builder()
                            .connectionTimeout(Duration.ofSeconds(3))
                            .socketTimeout(Duration.ofSeconds(10)))
                    .overrideConfiguration(config ->
                            config.apiCallAttemptTimeout(Duration.ofSeconds(12)).apiCallTimeout(Duration.ofSeconds(20)))
                    .build();
        } catch (IllegalArgumentException exception) {
            log.warn("Загрузка фото отключена. Проверьте настройки MEDIA_S3_*.");
            return null;
        }
    }

    private static ApiException unavailable() {
        return new ApiException(ErrorCode.PHOTO_STORAGE_UNAVAILABLE, "Хранилище фотографий недоступно");
    }
}
