package shawarma.customer.catalog.api;

import java.util.ArrayList;
import java.util.List;

import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import shawarma.customer.catalog.api.dto.PublicMenuItemResponse;
import shawarma.customer.catalog.application.CatalogService;

@RestController
@RequestMapping("/api/v1/places")
@RequiredArgsConstructor
public class CatalogController {

    private final CatalogService catalog;

    @GetMapping("/{placeId}/menu")
    @SecurityRequirements
    public List<PublicMenuItemResponse> getMenu(
            @PathVariable long placeId) {

        var menu = catalog.getMenu(placeId);

        List<PublicMenuItemResponse> response = new ArrayList<>();

        for (var item : menu) {
            response.add(PublicMenuItemResponse.from(item));
        }

        return response;
    }
}