package com.vishesh.foodcatalog.catalog.repository;

import com.vishesh.foodcatalog.catalog.domain.OutletOverride;

/**
 * Stores the sparse values an outlet chooses instead of inherited base values.
 */
public interface OutletOverrideRepository {
	OutletOverride replace(OutletOverride outletOverride);
}
