package com.vishesh.foodcatalog.catalog.application;

import java.util.List;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import com.vishesh.foodcatalog.catalog.domain.MenuItem;
import com.vishesh.foodcatalog.catalog.effective.application.EffectiveMenuDataProvider;
import com.vishesh.foodcatalog.catalog.effective.application.EffectiveMenuResolver;
import com.vishesh.foodcatalog.catalog.effective.domain.BaseMenuItemSnapshot;
import com.vishesh.foodcatalog.catalog.effective.domain.EffectiveMenuItem;
import com.vishesh.foodcatalog.catalog.effective.domain.EffectiveMenuSourceData;
import com.vishesh.foodcatalog.catalog.effective.domain.OutletOverrideSnapshot;

/**
 * Resolves the price, availability, and visibility that one outlet should
 * receive for a stored menu item.
 *
 * <p>
 * Catalog is the authority for sparse outlet overrides. Before it publishes a
 * per-outlet event, this class combines the newly saved base item with that
 * outlet's override. Effective Menu therefore never needs to read Catalog's
 * database to rediscover an override.
 * </p>
 */
@Component
public class OutletEffectiveMenuItemResolver {

	private final EffectiveMenuDataProvider sourceData;
	private final EffectiveMenuResolver effectiveMenuResolver;

	public OutletEffectiveMenuItemResolver(
			@Qualifier("postgresEffectiveMenuDataProvider") EffectiveMenuDataProvider sourceData,
			@Qualifier("defaultEffectiveMenuResolver") EffectiveMenuResolver effectiveMenuResolver) {
		this.sourceData = sourceData;
		this.effectiveMenuResolver = effectiveMenuResolver;
	}

	/**
	 * Uses a local item's own values, or resolves a shared item against the
	 * requested outlet's sparse override.
	 */
	public EffectiveMenuItem resolve(MenuItem menuItem, Long outletId) {
		if (menuItem == null) {
			throw new IllegalArgumentException("Menu item is required");
		}
		if (outletId == null || outletId <= 0) {
			throw new IllegalArgumentException("Outlet ID must be greater than zero");
		}

		BaseMenuItemSnapshot baseItem = new BaseMenuItemSnapshot(menuItem.getId(), menuItem.getItemName(),
				menuItem.getItemPrice(), menuItem.isAvailability(), menuItem.isVisibility(), menuItem.getStatus());

		if (menuItem.getOutletId() != null) {
			if (!outletId.equals(menuItem.getOutletId())) {
				throw new IllegalArgumentException("A local menu item can only be resolved for its owning outlet");
			}
			return effectiveMenuResolver.resolve(baseItem, outletId, null);
		}

		EffectiveMenuSourceData outletSource = sourceData.findByOutletId(outletId)
				.orElseThrow(() -> new OutletNotFoundException("Outlet was not found"));
		OutletOverrideSnapshot override = findOverride(outletSource.overrides(), menuItem.getId());
		return effectiveMenuResolver.resolve(baseItem, outletId, override);
	}

	private OutletOverrideSnapshot findOverride(List<OutletOverrideSnapshot> overrides, Long menuItemId) {
		OutletOverrideSnapshot match = null;
		for (OutletOverrideSnapshot override : overrides) {
			if (!menuItemId.equals(override.getMenuItemId())) {
				continue;
			}
			if (match != null) {
				throw new IllegalStateException("Multiple outlet overrides exist for menu item " + menuItemId);
			}
			match = override;
		}
		return match;
	}
}
