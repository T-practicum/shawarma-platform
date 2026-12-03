package shawarma.business.menu.api;

import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import shawarma.business.menu.api.dto.MenuItemCreateRequest;
import shawarma.business.menu.api.dto.MenuItemResponse;
import shawarma.business.menu.api.dto.MenuItemUpdateRequest;
import shawarma.business.menu.api.dto.MenuModifierResponse;
import shawarma.business.menu.api.dto.ModifierCreateRequest;
import shawarma.business.menu.api.dto.ModifierUpdateRequest;
import shawarma.business.menu.application.MenuCommandService;
import shawarma.business.menu.application.MenuQueryService;

@RestController
@RequestMapping("/api/v1/business/places/{placeId}/menu")
@RequiredArgsConstructor
public class MenuController {

    private final MenuQueryService menu;
    private final MenuCommandService commands;

    @GetMapping
    public List<MenuItemResponse> getMenu(@PathVariable long placeId) {
        return menu.getMenu(placeId).stream().map(MenuItemResponse::from).toList();
    }

    @PostMapping
    public ResponseEntity<MenuItemResponse> createItem(
            @PathVariable long placeId, @Valid @RequestBody MenuItemCreateRequest request) {
        var item = commands.createItem(
                placeId,
                request.name(),
                request.description(),
                request.basePrice(),
                request.category(),
                request.cookingTime());
        return ResponseEntity.created(URI.create("/api/v1/business/places/" + placeId + "/menu/" + item.id()))
                .body(MenuItemResponse.from(item));
    }

    @PatchMapping("/{itemId}")
    public MenuItemResponse updateItem(
            @PathVariable long placeId, @PathVariable long itemId, @Valid @RequestBody MenuItemUpdateRequest request) {
        return MenuItemResponse.from(commands.updateItem(placeId, itemId, request.toUpdate()));
    }

    @PostMapping("/{itemId}/modifiers")
    public ResponseEntity<MenuModifierResponse> createModifier(
            @PathVariable long placeId, @PathVariable long itemId, @Valid @RequestBody ModifierCreateRequest request) {
        var modifier = commands.createModifier(
                placeId, itemId, request.getName(), request.getPrice(), request.getType(), request.isAvailable());
        return ResponseEntity.status(201).body(MenuModifierResponse.from(modifier));
    }

    @PatchMapping("/{itemId}/modifiers/{modifierId}")
    public MenuModifierResponse updateModifier(
            @PathVariable long placeId,
            @PathVariable long itemId,
            @PathVariable long modifierId,
            @Valid @RequestBody ModifierUpdateRequest request) {
        return MenuModifierResponse.from(commands.updateModifier(placeId, itemId, modifierId, request.toUpdate()));
    }

    @DeleteMapping("/{itemId}/modifiers/{modifierId}")
    public ResponseEntity<Void> deleteModifier(
            @PathVariable long placeId, @PathVariable long itemId, @PathVariable long modifierId) {
        commands.deleteModifier(placeId, itemId, modifierId);
        return ResponseEntity.noContent().build();
    }
}
