package com.vishesh.foodcatalog.catalog.api;

import java.math.BigDecimal;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

/** Complete sparse override sent by an administrator for one inherited item. */
public record ReplaceOutletOverrideRequest(@NotNull @PositiveOrZero Long expectedMenuItemVersion,
		@PositiveOrZero BigDecimal price, Boolean availability, Boolean visibility) {

	@AssertTrue(message = "At least one override value is required")
	public boolean hasAnyOverrideValue() {
		return price != null || availability != null || visibility != null;
	}
}
