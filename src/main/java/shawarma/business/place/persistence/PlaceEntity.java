package shawarma.business.place.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import shawarma.business.media.persistence.MediaAssetEntity;
import shawarma.business.place.domain.PlaceSchedule;
import shawarma.business.place.domain.PlaceState;
import shawarma.shared.place.PlaceCoordinates;
import shawarma.shared.place.PlaceStatus;

@Entity(name = "BusinessPlace")
@Table(name = "places")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PlaceEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 150)
    private String name;

    @Column(nullable = false, length = 255)
    private String address;

    @Column(precision = 9, scale = 6)
    private BigDecimal latitude;

    @Column(precision = 9, scale = 6)
    private BigDecimal longitude;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private PlaceStatus status;

    @Column(precision = 2, scale = 1)
    private BigDecimal rating;

    @Column(name = "paused_until")
    private Instant pausedUntil;

    @Column(name = "pause_started_at")
    private Instant pauseStartedAt;

    @Column(name = "opening_time", nullable = false)
    private LocalTime openingTime;

    @Column(name = "closing_time", nullable = false)
    private LocalTime closingTime;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "photo_id", insertable = false, updatable = false)
    private MediaAssetEntity photo;

    public PlaceEntity(String name, String address, PlaceSchedule schedule, PlaceStatus status, Instant createdAt) {
        this.name = name;
        this.address = address;
        this.status = status;
        this.openingTime = schedule.openingTime();
        this.closingTime = schedule.closingTime();
        this.createdAt = createdAt;
    }

    public PlaceSchedule schedule() {
        return new PlaceSchedule(openingTime, closingTime);
    }

    public PlaceCoordinates coordinates() {
        return PlaceCoordinates.ofNullable(latitude, longitude);
    }

    @SuppressWarnings("PMD.NullAssignment") // Сброс координат записывает NULL в обе колонки.
    public void applyCoordinates(PlaceCoordinates coordinates) {
        latitude = coordinates == null ? null : coordinates.latitude();
        longitude = coordinates == null ? null : coordinates.longitude();
    }

    public PlaceState state() {
        return new PlaceState(status, pausedUntil, pauseStartedAt);
    }

    public void applySchedule(PlaceSchedule schedule) {
        openingTime = schedule.openingTime();
        closingTime = schedule.closingTime();
    }

    public void applyState(PlaceState state) {
        status = state.status();
        pausedUntil = state.pausedUntil();
        pauseStartedAt = state.pauseStartedAt();
    }
}
