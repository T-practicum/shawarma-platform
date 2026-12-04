package shawarma.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import shawarma.business.media.application.PhotoCleanupService;
import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;
import shawarma.common.security.JwtTokenIssuer;
import shawarma.common.storage.PhotoObjectStorage;
import shawarma.support.PostgresTestConfiguration;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"persistence-test", "security-test"})
@Import(PostgresTestConfiguration.class)
class PhotoManagementIntegrationTest {

    private static final String PLACES = "/api/v1/business/places/";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private ObjectMapper json;

    @Autowired
    private JwtTokenIssuer tokens;

    @Autowired
    private PhotoCleanupService cleanup;

    @MockitoBean
    private PhotoObjectStorage storage;

    private volatile long place;
    private Actor manager;

    @BeforeEach
    void setup() {
        place = insertPlace();
        manager = staff(place, "MANAGER");
    }

    @Test
    void uploadsPhotoForClosedPlaceAndReplacesAndDetachesAnArchivedItemsPhoto() throws Exception {
        long item = item(place);
        var placePhoto = photoId(upload(placePath(), manager, jpeg()));
        var bytes = ArgumentCaptor.forClass(byte[].class);
        verify(storage).put(eq("photos/" + placePhoto), bytes.capture(), eq("image/jpeg"));
        assertThat(ImageIO.read(new ByteArrayInputStream(bytes.getValue())).getWidth())
                .isEqualTo(24);
        assertThat(currentPlacePhoto()).isEqualTo(placePhoto);
        assertThat(assetState(placePhoto)).isEqualTo("READY");

        var first = photoId(upload(itemPath(item), manager, jpeg()));
        var second = photoId(upload(itemPath(item), manager, jpeg()));
        assertThat(second).isNotEqualTo(first);
        assertThat(assetState(first)).isEqualTo("DELETE_PENDING");
        assertThat(assetState(second)).isEqualTo("READY");

        for (int attempt = 0; attempt < 2; attempt++) {
            mvc.perform(delete(itemPath(item)).header("Authorization", manager.bearer()))
                    .andExpect(status().isNoContent());
        }
        assertThat(assetState(second)).isEqualTo("DELETE_PENDING");
        assertThat(jdbc.sql("SELECT photo_id IS NULL FROM menu_items WHERE id = :id")
                        .param("id", item)
                        .query(Boolean.class)
                        .single())
                .isTrue();
        assertThat(currentPlacePhoto()).isEqualTo(placePhoto);
        mvc.perform(delete(placePath()).header("Authorization", manager.bearer()))
                .andExpect(status().isNoContent());
        assertThat(assetState(placePhoto)).isEqualTo("DELETE_PENDING");
    }

    @Test
    void rejectsCrossPlaceTargetsAndStaffWithoutCurrentManagerAccess() throws Exception {
        long otherPlace = insertPlace();
        var cook = staff(place, "COOK");
        upload(placePath(), cook, jpeg()).andExpect(status().isForbidden());
        upload(PLACES + otherPlace + "/photo", manager, jpeg()).andExpect(status().isForbidden());
        upload(itemPath(item(otherPlace)), manager, jpeg()).andExpect(status().isForbidden());
        upload(itemPath(Long.MAX_VALUE), manager, jpeg()).andExpect(status().isNotFound());

        jdbc.sql("UPDATE employees SET role = 'COOK' WHERE id = :id")
                .param("id", manager.id())
                .update();
        upload(placePath(), manager, jpeg()).andExpect(status().isForbidden());
        verifyNoInteractions(storage);
    }

    @Test
    void validatesTheFileAndRejectsDuplicateFileParts() throws Exception {
        upload(placePath(), manager, new byte[] {1, 2, 3})
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.code").value("PHOTO_UNSUPPORTED_FORMAT"));
        upload(placePath(), manager, new byte[8 * 1024 * 1024 + 1])
                .andExpect(status().is(413))
                .andExpect(jsonPath("$.code").value("PHOTO_TOO_LARGE"));
        mvc.perform(multipart(HttpMethod.PUT, placePath())
                        .file(file(jpeg()))
                        .file(file(jpeg()))
                        .header("Authorization", manager.bearer()))
                .andExpect(status().isBadRequest());
        verify(storage, never()).put(anyString(), any(), anyString());
    }

    @Test
    void rejectsAnUploadBeforeReadingThePhotoOrReservingAnAssetWhenStorageIsUnconfigured() throws Exception {
        doThrow(new ApiException(ErrorCode.PHOTO_STORAGE_UNAVAILABLE, "Хранилище фотографий недоступно"))
                .when(storage)
                .requireConfigured();

        upload(placePath(), manager, new byte[] {1, 2, 3})
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("PHOTO_STORAGE_UNAVAILABLE"));
        assertThat(jdbc.sql("SELECT count(*) FROM media_assets WHERE place_id = :placeId")
                        .param("placeId", place)
                        .query(Long.class)
                        .single())
                .isZero();
        verify(storage, never()).put(anyString(), any(), anyString());
    }

    @Test
    void writesOutsideATransactionAndKeepsTheCurrentPhotoWhenStorageFails() throws Exception {
        doAnswer(invocation -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                            .isFalse();
                    return null;
                })
                .when(storage)
                .put(anyString(), any(), anyString());
        var original = photoId(upload(placePath(), manager, jpeg()));

        doThrow(new ApiException(ErrorCode.PHOTO_STORAGE_UNAVAILABLE, "Фото не записано"))
                .when(storage)
                .put(anyString(), any(), anyString());
        upload(placePath(), manager, jpeg())
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("PHOTO_STORAGE_UNAVAILABLE"));

        assertThat(currentPlacePhoto()).isEqualTo(original);
        assertThat(assetState(original)).isEqualTo("READY");
        assertThat(pendingAssets()).isEqualTo(1);
    }

    @Test
    void storageReadErrorHasNoPhotoEtag() throws Exception {
        UUID id = photoId(upload(placePath(), manager, jpeg()));
        when(storage.open("photos/" + id))
                .thenThrow(new ApiException(ErrorCode.PHOTO_STORAGE_UNAVAILABLE, "S3 недоступен"));

        mvc.perform(get("/api/v1/media/{id}", id))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("PHOTO_STORAGE_UNAVAILABLE"))
                .andExpect(header().doesNotExist("ETag"));
    }

    @Test
    void doesNotPublishWhenTheManagerIsDisabledDuringTheUpload() throws Exception {
        doAnswer(invocation -> {
                    jdbc.sql("UPDATE employees SET is_active = false WHERE id = :id")
                            .param("id", manager.id())
                            .update();
                    return null;
                })
                .when(storage)
                .put(anyString(), any(), anyString());

        upload(placePath(), manager, jpeg()).andExpect(status().isUnauthorized());
        assertThat(jdbc.sql("SELECT photo_id IS NULL FROM places WHERE id = :id")
                        .param("id", place)
                        .query(Boolean.class)
                        .single())
                .isTrue();
        assertThat(pendingAssets()).isEqualTo(1);
    }

    @Test
    void concurrentUploadsPublishInCommitOrder() throws Exception {
        var firstWriting = new CountDownLatch(1);
        var releaseFirst = new CountDownLatch(1);
        var writes = new AtomicInteger();
        doAnswer(invocation -> {
                    if (writes.getAndIncrement() == 0) {
                        firstWriting.countDown();
                        if (!releaseFirst.await(10, TimeUnit.SECONDS)) {
                            throw new IllegalStateException("Первой загрузке не разрешили продолжить");
                        }
                    }
                    return null;
                })
                .when(storage)
                .put(anyString(), any(), anyString());

        try (var executor = Executors.newSingleThreadExecutor()) {
            var first = executor.submit(() -> photoId(upload(placePath(), manager, jpeg())));
            UUID second;
            try {
                assertThat(firstWriting.await(10, TimeUnit.SECONDS)).isTrue();
                second = photoId(upload(placePath(), manager, jpeg()));
                assertThat(currentPlacePhoto()).isEqualTo(second);
            } finally {
                releaseFirst.countDown();
            }
            UUID firstId = first.get(10, TimeUnit.SECONDS);
            assertThat(currentPlacePhoto()).isEqualTo(firstId);
            assertThat(assetState(firstId)).isEqualTo("READY");
            assertThat(assetState(second)).isEqualTo("DELETE_PENDING");
        }
    }

    @Test
    void cleanupPreventsLatePublicationAndWaitsBeforeDeletingTheObject() throws Exception {
        UUID original = photoId(upload(placePath(), manager, jpeg()));
        when(storage.isConfigured()).thenReturn(true);
        var writing = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        doAnswer(invocation -> {
                    writing.countDown();
                    assertThat(release.await(10, TimeUnit.SECONDS)).isTrue();
                    return null;
                })
                .when(storage)
                .put(anyString(), any(), anyString());

        try (var executor = Executors.newSingleThreadExecutor()) {
            var request = executor.submit(() -> upload(placePath(), manager, jpeg())
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("PHOTO_UPLOAD_EXPIRED")));
            try {
                assertThat(writing.await(10, TimeUnit.SECONDS)).isTrue();
                jdbc.sql("""
                        UPDATE media_assets SET updated_at = updated_at - INTERVAL '2 hours'
                        WHERE place_id = :place AND status = 'PENDING'
                        """).param("place", place).update();
                cleanup.cleanBatch();
                assertThat(pendingAssets()).isZero();
                verify(storage, never()).delete(anyString());
            } finally {
                release.countDown();
            }
            request.get(10, TimeUnit.SECONDS);
        }
        assertThat(currentPlacePhoto()).isEqualTo(original);
    }

    @Test
    void cleanupRetriesFailedDeletionAfterGraceAndProcessesTheRestOfTheBatch() throws Exception {
        UUID first = photoId(upload(placePath(), manager, jpeg()));
        UUID second = photoId(upload(placePath(), manager, jpeg()));
        UUID ready = photoId(upload(placePath(), manager, jpeg()));
        when(storage.isConfigured()).thenReturn(true);
        String key = "photos/" + first;
        doThrow(new ApiException(ErrorCode.PHOTO_STORAGE_UNAVAILABLE, "S3 недоступен"))
                .doNothing()
                .when(storage)
                .delete(key);

        ageRetiredPhotos();
        cleanup.cleanBatch();
        cleanup.cleanBatch();
        verify(storage).delete(key);
        verify(storage).delete("photos/" + second);
        assertThat(assetState(first)).isEqualTo("DELETE_PENDING");
        assertThat(assetExists(second)).isFalse();

        ageRetiredPhotos();
        cleanup.cleanBatch();
        assertThat(assetExists(first)).isFalse();
        assertThat(currentPlacePhoto()).isEqualTo(ready);
    }

    private void ageRetiredPhotos() {
        jdbc.sql("""
                UPDATE media_assets SET updated_at = updated_at - INTERVAL '10 minutes'
                WHERE place_id = :place AND status = 'DELETE_PENDING'
                """).param("place", place).update();
    }

    private boolean assetExists(UUID id) {
        return jdbc.sql("SELECT EXISTS (SELECT FROM media_assets WHERE id = :id)")
                .param("id", id)
                .query(Boolean.class)
                .single();
    }

    private ResultActions upload(String path, Actor actor, byte[] bytes) throws Exception {
        return mvc.perform(multipart(HttpMethod.PUT, path).file(file(bytes)).header("Authorization", actor.bearer()));
    }

    private static MockMultipartFile file(byte[] bytes) {
        return new MockMultipartFile("file", "image.bin", "application/octet-stream", bytes);
    }

    private UUID photoId(ResultActions result) throws Exception {
        var response = result.andExpect(status().isOk())
                .andExpect(jsonPath("$.width").value(24))
                .andExpect(jsonPath("$.height").value(16))
                .andExpect(jsonPath("$.content_type").value("image/jpeg"))
                .andReturn()
                .getResponse();
        return UUID.fromString(
                json.readTree(response.getContentAsString()).get("photo_id").asString());
    }

    private UUID currentPlacePhoto() {
        return jdbc.sql("SELECT photo_id FROM places WHERE id = :id")
                .param("id", place)
                .query(UUID.class)
                .single();
    }

    private String assetState(UUID id) {
        return jdbc.sql("SELECT status FROM media_assets WHERE id = :id")
                .param("id", id)
                .query(String.class)
                .single();
    }

    private long pendingAssets() {
        return jdbc.sql("SELECT count(*) FROM media_assets WHERE place_id = :placeId AND status = 'PENDING'")
                .param("placeId", place)
                .query(Long.class)
                .single();
    }

    private String placePath() {
        return PLACES + place + "/photo";
    }

    private String itemPath(long item) {
        return PLACES + place + "/menu/" + item + "/photo";
    }

    private long insertPlace() {
        return jdbc.sql("""
                INSERT INTO places (name, address, status, opening_time, closing_time)
                VALUES ('Точка', 'Адрес', 'CLOSED', '09:00', '23:00') RETURNING id
                """).query(Long.class).single();
    }

    private long item(long placeId) {
        return jdbc.sql("""
                INSERT INTO menu_items (place_id, name, base_price, category, cooking_time, is_archived)
                VALUES (:placeId, 'Шаурма', 100.00, 'SHAWARMA', 4, true) RETURNING id
                """).param("placeId", placeId).query(Long.class).single();
    }

    private Actor staff(long placeId, String role) {
        String username = UUID.randomUUID().toString();
        long id = jdbc.sql("""
                INSERT INTO employees (place_id, username, password_hash, full_name, role)
                VALUES (:placeId, :username, 'unused', 'Сотрудник', :role) RETURNING id
                """)
                .param("placeId", placeId)
                .param("username", username)
                .param("role", role)
                .query(Long.class)
                .single();
        String token = tokens.issue(
                username, Map.of("employee_id", id, "role", role, "place_id", placeId, "full_name", "Сотрудник"));
        return new Actor(id, "Bearer " + token);
    }

    private static byte[] jpeg() throws IOException {
        var image = new BufferedImage(24, 16, BufferedImage.TYPE_INT_RGB);
        var bytes = new ByteArrayOutputStream();
        ImageIO.write(image, "jpeg", bytes);
        return bytes.toByteArray();
    }

    private record Actor(long id, String bearer) {}
}
