package com.vishesh.foodcatalog.catalog.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Currency;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.vishesh.foodcatalog.catalog.domain.ChainStatus;
import com.vishesh.foodcatalog.catalog.domain.MenuItem;
import com.vishesh.foodcatalog.catalog.domain.MenuItemStatus;
import com.vishesh.foodcatalog.catalog.domain.Outlet;
import com.vishesh.foodcatalog.catalog.domain.OutletOverride;
import com.vishesh.foodcatalog.catalog.effective.domain.EffectiveMenuItem;
import com.vishesh.foodcatalog.catalog.event.application.CatalogEventOutboxWriter;
import com.vishesh.foodcatalog.catalog.event.application.MenuItemChangedEventFactory;
import com.vishesh.foodcatalog.catalog.event.domain.MenuItemChangedEvent;
import com.vishesh.foodcatalog.catalog.repository.MenuItemRepository;
import com.vishesh.foodcatalog.catalog.repository.OutletOverrideRepository;
import com.vishesh.foodcatalog.catalog.repository.OutletRepository;

/**
 * Proves that an override and its resolved outlet event are one command flow.
 */
@ExtendWith(MockitoExtension.class)
class OutletOverrideServiceTest {
	private static final Long CHAIN_ID = 1L;
	private static final Long ITEM_ID = 10L;
	private static final Long OUTLET_ID = 20L;

	@Mock
	private MenuItemRepository menuItems;
	@Mock
	private OutletRepository outlets;
	@Mock
	private OutletOverrideRepository overrides;
	@Mock
	private OutletEffectiveMenuItemResolver effectiveItemResolver;
	@Mock
	private MenuItemChangedEventFactory eventFactory;
	@Mock
	private CatalogEventOutboxWriter outboxWriter;
	@Mock
	private MenuItemChangedEvent event;

	private OutletOverrideService service;

	@BeforeEach
	void setUp() {
		service = new OutletOverrideService(menuItems, outlets, overrides, effectiveItemResolver, eventFactory,
				outboxWriter);
	}

	@Test
	void replace_activeOutlet_savesOverrideAdvancesVersionAndPublishesResolvedValues() {
		MenuItem currentItem = sharedItem(3L, MenuItemStatus.ACTIVE);
		MenuItem savedItem = sharedItem(4L, MenuItemStatus.ACTIVE);
		Outlet activeOutlet = outlet(ChainStatus.ACTIVE, CHAIN_ID);
		OutletOverride requestedOverride = new OutletOverride(OUTLET_ID, ITEM_ID, new BigDecimal("11.00"), null, null);

		when(menuItems.findById(ITEM_ID)).thenReturn(Optional.of(currentItem));
		when(outlets.findById(OUTLET_ID)).thenReturn(Optional.of(activeOutlet));
		when(overrides.replace(requestedOverride)).thenReturn(requestedOverride);
		when(menuItems.save(currentItem)).thenReturn(savedItem);
		when(effectiveItemResolver.resolve(savedItem, OUTLET_ID)).thenReturn(
				new EffectiveMenuItem(ITEM_ID, OUTLET_ID, "Classic Burger", new BigDecimal("11.00"), true, true));
		when(eventFactory.create(eq(ITEM_ID), eq(CHAIN_ID), eq(4L), eq(new BigDecimal("11.00")), eq(true), eq(true),
				eq(OUTLET_ID), any(String.class), eq(MenuItemStatus.ACTIVE), eq(null))).thenReturn(event);

		OutletOverrideChange result = service.replace(OUTLET_ID, ITEM_ID, 3L, new BigDecimal("11.00"), null, null);

		assertEquals(requestedOverride, result.outletOverride());
		assertEquals(4L, result.menuItemVersion());
		verify(overrides).replace(requestedOverride);
		verify(menuItems).save(currentItem);
		verify(outboxWriter).save(event);
	}

	@Test
	void replace_draftOutlet_persistsOverrideWithoutPublishingBeforeOnboarding() {
		MenuItem currentItem = sharedItem(3L, MenuItemStatus.ACTIVE);
		MenuItem savedItem = sharedItem(4L, MenuItemStatus.ACTIVE);
		OutletOverride requestedOverride = new OutletOverride(OUTLET_ID, ITEM_ID, null, false, null);

		when(menuItems.findById(ITEM_ID)).thenReturn(Optional.of(currentItem));
		when(outlets.findById(OUTLET_ID)).thenReturn(Optional.of(outlet(ChainStatus.DRAFT, CHAIN_ID)));
		when(overrides.replace(requestedOverride)).thenReturn(requestedOverride);
		when(menuItems.save(currentItem)).thenReturn(savedItem);

		service.replace(OUTLET_ID, ITEM_ID, 3L, null, false, null);

		verify(overrides).replace(requestedOverride);
		verifyNoInteractions(effectiveItemResolver, eventFactory, outboxWriter);
	}

	@Test
	void replace_rejectsAStaleMenuItemVersionBeforeWritingTheOverride() {
		when(menuItems.findById(ITEM_ID)).thenReturn(Optional.of(sharedItem(4L, MenuItemStatus.ACTIVE)));

		assertThrows(MenuItemVersionConflictException.class,
				() -> service.replace(OUTLET_ID, ITEM_ID, 3L, BigDecimal.TEN, null, null));

		verifyNoInteractions(outlets, overrides, effectiveItemResolver, eventFactory, outboxWriter);
		verify(menuItems, never()).save(any());
	}

	@Test
	void replace_rejectsAnOutletFromAnotherChain() {
		when(menuItems.findById(ITEM_ID)).thenReturn(Optional.of(sharedItem(3L, MenuItemStatus.ACTIVE)));
		when(outlets.findById(OUTLET_ID)).thenReturn(Optional.of(outlet(ChainStatus.ACTIVE, 99L)));

		assertThrows(IllegalArgumentException.class,
				() -> service.replace(OUTLET_ID, ITEM_ID, 3L, BigDecimal.TEN, null, null));

		verifyNoInteractions(overrides, effectiveItemResolver, eventFactory, outboxWriter);
		verify(menuItems, never()).save(any());
	}

	private static MenuItem sharedItem(Long version, MenuItemStatus status) {
		Instant timestamp = Instant.parse("2026-12-15T10:00:00Z");
		return new MenuItem(ITEM_ID, "Classic Burger", BigDecimal.TEN, timestamp, 2L, null, null, "CLASSIC-BURGER",
				status, true, true, version, CHAIN_ID, timestamp);
	}

	private static Outlet outlet(ChainStatus status, Long chainId) {
		Instant timestamp = Instant.parse("2026-12-15T10:00:00Z");
		return new Outlet(OUTLET_ID, chainId, "Airport", "AIRPORT-01", Currency.getInstance("EUR"), status, timestamp,
				timestamp, "Europe/Berlin", 0L);
	}
}
