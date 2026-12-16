package com.vishesh.foodcatalog.catalog.application;

import java.math.BigDecimal;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.vishesh.foodcatalog.catalog.domain.ChainStatus;
import com.vishesh.foodcatalog.catalog.domain.MenuItem;
import com.vishesh.foodcatalog.catalog.domain.MenuItemStatus;
import com.vishesh.foodcatalog.catalog.domain.OutletOverride;
import com.vishesh.foodcatalog.catalog.effective.domain.EffectiveMenuItem;
import com.vishesh.foodcatalog.catalog.event.application.CatalogEventOutboxWriter;
import com.vishesh.foodcatalog.catalog.event.application.MenuItemChangedEventFactory;
import com.vishesh.foodcatalog.catalog.event.domain.MenuItemChangedEvent;
import com.vishesh.foodcatalog.catalog.repository.MenuItemRepository;
import com.vishesh.foodcatalog.catalog.repository.OutletOverrideRepository;
import com.vishesh.foodcatalog.catalog.repository.OutletRepository;

/**
 * Replaces one outlet's sparse values for a shared menu item and publishes the
 * newly resolved item only to that outlet.
 */
@Service
public class OutletOverrideService {
	private final MenuItemRepository menuItems;
	private final OutletRepository outlets;
	private final OutletOverrideRepository overrides;
	private final OutletEffectiveMenuItemResolver effectiveItemResolver;
	private final MenuItemChangedEventFactory eventFactory;
	private final CatalogEventOutboxWriter outboxWriter;

	public OutletOverrideService(@Qualifier("menuItemPersistenceAdapter") MenuItemRepository menuItems,
			@Qualifier("outletPersistenceAdapter") OutletRepository outlets,
			@Qualifier("outletOverridePersistenceAdapter") OutletOverrideRepository overrides,
			OutletEffectiveMenuItemResolver effectiveItemResolver, MenuItemChangedEventFactory eventFactory,
			CatalogEventOutboxWriter outboxWriter) {
		this.menuItems = menuItems;
		this.outlets = outlets;
		this.overrides = overrides;
		this.effectiveItemResolver = effectiveItemResolver;
		this.eventFactory = eventFactory;
		this.outboxWriter = outboxWriter;
	}

	/**
	 * Replaces the complete sparse override. Null values deliberately mean "inherit
	 * from the shared item"; at least one value must remain overridden.
	 */
	@Transactional
	public OutletOverrideChange replace(Long outletId, Long menuItemId, Long expectedMenuItemVersion, BigDecimal price,
			Boolean availability, Boolean visibility) {
		validatePositive(outletId, "Outlet ID");
		validatePositive(menuItemId, "Menu item ID");
		if (expectedMenuItemVersion == null || expectedMenuItemVersion < 0) {
			throw new IllegalArgumentException("Expected menu item version must be zero or greater");
		}

		MenuItem menuItem = menuItems.findById(menuItemId)
				.orElseThrow(() -> new MenuItemNotFoundException("Menu item with ID " + menuItemId + " was not found"));
		if (menuItem.getOutletId() != null) {
			throw new IllegalArgumentException("Only a shared menu item can have an outlet override");
		}
		if (menuItem.getStatus() == MenuItemStatus.ARCHIVED) {
			throw new IllegalStateException("Archived menu items cannot be overridden");
		}
		if (!menuItem.getVersion().equals(expectedMenuItemVersion)) {
			throw new MenuItemVersionConflictException("Menu item version is stale; expected " + menuItem.getVersion()
					+ " but received " + expectedMenuItemVersion);
		}

		var outlet = outlets.findById(outletId)
				.orElseThrow(() -> new OutletNotFoundException("Outlet with ID " + outletId + " was not found"));
		if (!menuItem.getRestaurantChainId().equals(outlet.getRestaurantChainId())) {
			throw new IllegalArgumentException("Outlet and menu item must belong to the same restaurant chain");
		}
		if (outlet.getStatus() == ChainStatus.ARCHIVED) {
			throw new IllegalStateException("Archived outlets cannot be overridden");
		}

		OutletOverride savedOverride = overrides
				.replace(new OutletOverride(outletId, menuItemId, price, availability, visibility));

		// The override changes what customers see. Advancing the shared item's JPA
		// version makes its event newer than the version already in Effective Menu.
		menuItem.markAvailabilityRulesChanged();
		MenuItem savedItem = menuItems.save(menuItem);

		// Draft outlets have no customer snapshot yet. Their initialization event will
		// include the persisted override when an administrator activates the outlet.
		if (outlet.getStatus() == ChainStatus.ACTIVE && savedItem.getStatus() != MenuItemStatus.DRAFT) {
			EffectiveMenuItem resolvedItem = effectiveItemResolver.resolve(savedItem, outletId);
			MenuItemChangedEvent event = eventFactory.create(savedItem.getId(), savedItem.getRestaurantChainId(),
					savedItem.getVersion(), resolvedItem.getPrice(), resolvedItem.isAvailable(),
					resolvedItem.isVisible(), outletId, UUID.randomUUID().toString(), savedItem.getStatus(), null);
			outboxWriter.save(event);
		}

		return new OutletOverrideChange(savedOverride, savedItem.getVersion());
	}

	private static void validatePositive(Long value, String field) {
		if (value == null || value <= 0) {
			throw new IllegalArgumentException(field + " must be positive");
		}
	}
}
