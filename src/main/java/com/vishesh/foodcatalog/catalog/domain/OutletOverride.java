package com.vishesh.foodcatalog.catalog.domain;

import java.math.BigDecimal;

/**
 * The small set of values an outlet intentionally changes from a shared menu
 * item. A null field means that the outlet inherits that value from the base
 * item.
 */
public record OutletOverride(Long outletId, Long menuItemId, BigDecimal price, Boolean availability,
		Boolean visibility) {

	public OutletOverride {
		if (outletId == null || outletId <= 0) {
			throw new IllegalArgumentException("Outlet ID must be positive");
		}
		if (menuItemId == null || menuItemId <= 0) {
			throw new IllegalArgumentException("Menu item ID must be positive");
		}
		if (price != null && price.signum() < 0) {
			throw new IllegalArgumentException("Override price must be zero or greater");
		}
		if (price == null && availability == null && visibility == null) {
			throw new IllegalArgumentException("At least one override value is required");
		}
	}
}
