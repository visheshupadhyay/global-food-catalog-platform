package com.vishesh.foodcatalog.catalog.api;

import java.math.BigDecimal;

/**
 * Confirmation of the sparse override and the version used for the next edit.
 */
public record OutletOverrideResponse(Long outletId, Long menuItemId, BigDecimal price, Boolean availability,
		Boolean visibility, Long menuItemVersion) {
}
