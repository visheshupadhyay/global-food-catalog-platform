package com.vishesh.foodcatalog.catalog.application;

import com.vishesh.foodcatalog.catalog.domain.OutletOverride;

/**
 * The persisted override together with the newer menu-item aggregate version.
 */
public record OutletOverrideChange(OutletOverride outletOverride, Long menuItemVersion) {
}
