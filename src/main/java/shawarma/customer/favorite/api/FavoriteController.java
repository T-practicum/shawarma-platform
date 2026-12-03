package shawarma.customer.favorite.api;

import java.util.List;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import shawarma.customer.auth.security.CustomerPrincipal;
import shawarma.customer.favorite.api.dto.FavoritePlaceResponse;
import shawarma.customer.favorite.application.FavoriteService;

@RestController
@RequestMapping("/api/v1/favorites")
@RequiredArgsConstructor
public class FavoriteController {

    private final FavoriteService favorites;

    @GetMapping
    public List<FavoritePlaceResponse> list(
            @AuthenticationPrincipal CustomerPrincipal customer) {

        return favorites.list(customer.userId()).stream()
                .map(FavoritePlaceResponse::from)
                .toList();
    }

    @PutMapping("/{placeId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void add(
            @AuthenticationPrincipal CustomerPrincipal customer,
            @PathVariable long placeId) {

        favorites.add(customer.userId(), placeId);
    }

    @DeleteMapping("/{placeId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void remove(
            @AuthenticationPrincipal CustomerPrincipal customer,
            @PathVariable long placeId) {

        favorites.remove(customer.userId(), placeId);
    }
}
