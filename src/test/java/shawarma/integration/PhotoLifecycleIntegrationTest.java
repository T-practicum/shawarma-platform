package shawarma.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;
import shawarma.business.media.application.PhotoCleanupService;
import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;
import shawarma.common.security.JwtTokenIssuer;
import shawarma.common.storage.PhotoObjectStorage;
import shawarma.support.PostgresTestConfiguration;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles({"persistence-test", "security-test"})
@Import(PostgresTestConfiguration.class)
class PhotoLifecycleIntegrationTest {

    private static final String API = "/api/v1";
    private static final String BUCKET = "shawarma-test-photos";
    private static final String ACCESS_KEY = "photo-integration";
    private static final String SECRET_KEY = "photo-integration-secret";
    private static final int S3_PORT = 8333;

    private static final GenericContainer<?> SEAWEED = new GenericContainer<>(
                    DockerImageName.parse("chrislusf/seaweedfs:4.56"))
            .withExposedPorts(S3_PORT)
            .withEnv("MEDIA_S3_BUCKET", BUCKET)
            .withEnv("MEDIA_S3_ACCESS_KEY", ACCESS_KEY)
            .withEnv("MEDIA_S3_SECRET_KEY", SECRET_KEY)
            .withTmpFs(Map.of("/run/photo-storage", "rw"))
            .withCopyFileToContainer(
                    MountableFile.forHostPath("infra/storage/start-photos.sh"), "/etc/seaweedfs/start-photos.sh")
            .withCreateContainerCmdModifier(
                    command -> command.withEntrypoint("/bin/sh", "/etc/seaweedfs/start-photos.sh"))
            .waitingFor(Wait.forHttp("/healthz").forPort(S3_PORT));

    @DynamicPropertySource
    static void storageProperties(DynamicPropertyRegistry properties) {
        SEAWEED.start();
        properties.add("media.s3.endpoint", () -> "http://" + SEAWEED.getHost() + ":" + SEAWEED.getMappedPort(S3_PORT));
        properties.add("media.s3.bucket", () -> BUCKET);
        properties.add("media.s3.access-key", () -> ACCESS_KEY);
        properties.add("media.s3.secret-key", () -> SECRET_KEY);
    }

    @AfterAll
    static void stopStorage() {
        SEAWEED.stop();
    }

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private ObjectMapper json;

    @Autowired
    private JwtTokenIssuer tokens;

    @Autowired
    private PhotoCleanupService cleanup;

    @Autowired
    private PhotoObjectStorage storage;

    private final HttpClient http =
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @Test
    void publishesReadsReplacesAndPurgesPhotosUsingPostgresAndSeaweed() throws Exception {
        long place = jdbc.sql("SELECT place_id FROM employees WHERE username = 'dev_vuz_manager'")
                .query(Long.class)
                .single();
        long manager = jdbc.sql("SELECT id FROM employees WHERE username = 'dev_vuz_manager'")
                .query(Long.class)
                .single();
        String managerToken = tokens.issue(
                "dev_vuz_manager",
                Map.of("employee_id", manager, "role", "MANAGER", "place_id", place, "full_name", "Менеджер"));
        long item = jdbc.sql("SELECT min(id) FROM menu_items WHERE place_id = :place AND NOT is_archived")
                .param("place", place)
                .query(Long.class)
                .single();
        var placePath = API + "/business/places/" + place;
        var itemPath = placePath + "/menu/" + item;

        assertThat(body(send(get(placePath)), 200).get("photo").isNull()).isTrue();
        String placePhoto = upload(placePath + "/photo", managerToken);
        String itemPhoto = upload(itemPath + "/photo", managerToken);
        assertThat(photoUrl(body(send(get(placePath)), 200))).isEqualTo(placePhoto);
        assertThat(photoUrl(card(body(send(get(API + "/business/places")), 200), place)))
                .isEqualTo(placePhoto);
        assertThat(photoUrl(
                        body(send(get(placePath + "/status").header("Authorization", "Bearer " + managerToken)), 200)))
                .isEqualTo(placePhoto);
        assertThat(photoUrl(card(body(send(get(API + "/places/" + place + "/menu")), 200), item)))
                .isEqualTo(itemPhoto);
        var managedMenu = body(send(get(placePath + "/menu").header("Authorization", "Bearer " + managerToken)), 200);
        assertThat(photoUrl(card(managedMenu, item))).isEqualTo(itemPhoto);
        assertFavorite(place, placePhoto);

        var image = send(get(itemPhoto));
        assertThat(image.statusCode()).isEqualTo(200);
        assertThat(image.headers().firstValue("content-type")).contains("image/jpeg");
        assertThat(image.headers().firstValue("cache-control")).contains("public, max-age=300");
        assertThat(ImageIO.read(new java.io.ByteArrayInputStream(image.body())).getWidth())
                .isEqualTo(24);
        String etag = image.headers().firstValue("etag").orElseThrow();
        var cached = send(get(itemPhoto).header("If-None-Match", etag));
        assertThat(cached.statusCode()).isEqualTo(304);
        assertThat(cached.headers().firstValue("etag")).contains(etag);
        assertThat(cached.headers().firstValue("cache-control")).contains("public, max-age=300");

        var archived = body(send(patchArchive(itemPath, managerToken, true)), 200);
        assertThat(archived.get("photo").isNull()).isTrue();
        assertThat(send(get(itemPhoto).header("If-None-Match", etag)).statusCode())
                .isEqualTo(404);
        assertThat(photoUrl(body(send(patchArchive(itemPath, managerToken, false)), 200)))
                .isEqualTo(itemPhoto);
        assertThat(send(get(itemPhoto)).statusCode()).isEqualTo(200);

        String replacement = upload(itemPath + "/photo", managerToken);
        assertThat(replacement).isNotEqualTo(itemPhoto);
        assertThat(send(get(itemPhoto)).statusCode()).isEqualTo(404);
        assertThat(send(get(replacement)).statusCode()).isEqualTo(200);
        assertThat(send(request(itemPath + "/photo")
                                .header("Authorization", "Bearer " + managerToken)
                                .DELETE())
                        .statusCode())
                .isEqualTo(204);
        assertThat(send(get(replacement)).statusCode()).isEqualTo(404);
        assertThat(card(body(send(get(API + "/places/" + place + "/menu")), 200), item)
                        .get("photo")
                        .isNull())
                .isTrue();

        jdbc.sql(
                        "UPDATE media_assets SET updated_at = updated_at - INTERVAL '10 minutes' WHERE status = 'DELETE_PENDING'")
                .update();
        cleanup.cleanBatch();
        assertThat(jdbc.sql("SELECT count(*) FROM media_assets")
                        .query(Long.class)
                        .single())
                .isEqualTo(1);
        for (String removedUrl : new String[] {itemPhoto, replacement}) {
            assertThatExceptionOfType(ApiException.class)
                    .isThrownBy(() -> storage.open(objectKey(removedUrl)))
                    .extracting(ApiException::getCode)
                    .isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
        }
        assertThat(send(get(placePhoto)).statusCode()).isEqualTo(200);

        storage.delete(objectKey(placePhoto));
        var missing = send(get(placePhoto).header("If-None-Match", etag));
        assertThat(body(missing, 404).get("code").asString()).isEqualTo("RESOURCE_NOT_FOUND");
        assertThat(missing.headers().firstValue("etag")).isEmpty();
        assertThat(missing.headers().allValues("cache-control")).noneMatch(value -> value.contains("public"));
    }

    private static String objectKey(String photoUrl) {
        return "photos/" + photoUrl.substring(photoUrl.lastIndexOf('/') + 1);
    }

    private void assertFavorite(long place, String expectedPhoto) throws Exception {
        long user = jdbc.sql("SELECT min(id) FROM users").query(Long.class).single();
        jdbc.sql("INSERT INTO favorites(user_id, place_id) VALUES (:user, :place) ON CONFLICT DO NOTHING")
                .param("user", user)
                .param("place", place)
                .update();
        String token = tokens.issue("customer", Map.of("user_id", user, "role", "ROLE_CUSTOMER", "name", "Клиент"));
        var favoritePlaces = body(send(get(API + "/favorites").header("Authorization", "Bearer " + token)), 200);
        assertThat(photoUrl(card(favoritePlaces, place))).isEqualTo(expectedPhoto);
    }

    private String upload(String path, String token) throws Exception {
        String boundary = UUID.randomUUID().toString();
        var bytes = new ByteArrayOutputStream();
        bytes.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"photo.jpg\"\r\n"
                        + "Content-Type: image/jpeg\r\n\r\n")
                .getBytes(StandardCharsets.UTF_8));
        ImageIO.write(new BufferedImage(24, 16, BufferedImage.TYPE_INT_RGB), "jpeg", bytes);
        bytes.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        var response = send(request(path)
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .PUT(HttpRequest.BodyPublishers.ofByteArray(bytes.toByteArray())));
        return API + "/media/" + body(response, 200).get("photo_id").asString();
    }

    private HttpRequest.Builder patchArchive(String path, String token, boolean archived) {
        return request(path)
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .method("PATCH", HttpRequest.BodyPublishers.ofString("{\"is_archived\":" + archived + "}"));
    }

    private HttpRequest.Builder get(String path) {
        return request(path).GET();
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(25));
    }

    private HttpResponse<byte[]> send(HttpRequest.Builder request) throws IOException, InterruptedException {
        return http.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    private JsonNode body(HttpResponse<byte[]> response, int status) {
        assertThat(response.statusCode())
                .as(new String(response.body(), StandardCharsets.UTF_8))
                .isEqualTo(status);
        return json.readTree(response.body());
    }

    private static JsonNode card(JsonNode cards, long id) {
        for (var card : cards) {
            if (card.get("id").asLong() == id) {
                return card;
            }
        }
        throw new AssertionError("Карточка не найдена: " + id);
    }

    private static String photoUrl(JsonNode card) {
        var photo = card.get("photo");
        assertThat(photo.get("width").asInt()).isEqualTo(24);
        assertThat(photo.get("height").asInt()).isEqualTo(16);
        return photo.get("url").asString();
    }
}
