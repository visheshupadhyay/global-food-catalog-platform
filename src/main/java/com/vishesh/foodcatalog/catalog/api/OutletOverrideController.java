package com.vishesh.foodcatalog.catalog.api;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.vishesh.foodcatalog.catalog.application.OutletOverrideChange;
import com.vishesh.foodcatalog.catalog.application.OutletOverrideService;

import jakarta.validation.Valid;

/** HTTP command for replacing one outlet's sparse shared-item override. */
@RestController
@RequestMapping("/api/v1/outlets/{outletId}/menu-items/{menuItemId}/override")
public class OutletOverrideController {
	private final OutletOverrideService service;

	public OutletOverrideController(OutletOverrideService service) {
		this.service = service;
	}

	@PutMapping
	public ResponseEntity<OutletOverrideResponse> replace(@PathVariable Long outletId, @PathVariable Long menuItemId,
			@Valid @RequestBody ReplaceOutletOverrideRequest request) {
		OutletOverrideChange change = service.replace(outletId, menuItemId, request.expectedMenuItemVersion(),
				request.price(), request.availability(), request.visibility());
		var saved = change.outletOverride();
		return ResponseEntity.ok(new OutletOverrideResponse(saved.outletId(), saved.menuItemId(), saved.price(),
				saved.availability(), saved.visibility(), change.menuItemVersion()));
	}
}
