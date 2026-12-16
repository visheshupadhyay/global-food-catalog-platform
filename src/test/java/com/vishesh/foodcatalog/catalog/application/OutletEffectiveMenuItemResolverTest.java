package com.vishesh.foodcatalog.catalog.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.junit.jupiter.api.extension.ExtendWith;

import com.vishesh.foodcatalog.catalog.domain.ChainStatus;
import com.vishesh.foodcatalog.catalog.domain.MenuItem;
import com.vishesh.foodcatalog.catalog.domain.MenuItemStatus;
import com.vishesh.foodcatalog.catalog.effective.application.DefaultEffectiveMenuResolver;
import com.vishesh.foodcatalog.catalog.effective.application.EffectiveMenuDataProvider;
import com.vishesh.foodcatalog.catalog.effective.domain.EffectiveMenuSourceData;
import com.vishesh.foodcatalog.catalog.effective.domain.OutletOverrideSnapshot;

@ExtendWith(MockitoExtension.class)
class OutletEffectiveMenuItemResolverTest {
	private static final long ITEM_ID = 101L;
	private static final long OUTLET_ID = 201L;

	@Mock
	private EffectiveMenuDataProvider sourceData;

	private OutletEffectiveMenuItemResolver resolver;

	@BeforeEach
	void setUp() {
		resolver = new OutletEffectiveMenuItemResolver(sourceData, new DefaultEffectiveMenuResolver());
	}

	@Test
	void resolve_sharedItem_usesOnlyTheFieldsOverriddenByTheOutlet() {
		MenuItem burger = sharedBurger();
		when(sourceData.findByOutletId(OUTLET_ID)).thenReturn(Optional
				.of(sourceWith(new OutletOverrideSnapshot(ITEM_ID, OUTLET_ID, BigDecimal.valueOf(11), false, null))));

		var resolved = resolver.resolve(burger, OUTLET_ID);

		assertEquals(BigDecimal.valueOf(11), resolved.getPrice());
		assertEquals(false, resolved.isAvailable());
		assertEquals(true, resolved.isVisible());
	}

	@Test
	void resolve_localItem_usesItsOwnValuesWithoutLookingUpSharedOverrides() {
		MenuItem localBurger = new MenuItem(ITEM_ID, "Local Burger", BigDecimal.valueOf(14), Instant.EPOCH, null, 1L,
				OUTLET_ID, "LOCAL-BURGER", MenuItemStatus.ACTIVE, true, false, 1L, 1L, Instant.EPOCH);

		var resolved = resolver.resolve(localBurger, OUTLET_ID);

		assertEquals(BigDecimal.valueOf(14), resolved.getPrice());
		assertEquals(false, resolved.isAvailable());
		assertEquals(true, resolved.isVisible());
		verifyNoInteractions(sourceData);
	}

	@Test
	void resolve_localItemForAnotherOutlet_isRejected() {
		MenuItem localBurger = new MenuItem(ITEM_ID, "Local Burger", BigDecimal.valueOf(14), Instant.EPOCH, null, 1L,
				OUTLET_ID, "LOCAL-BURGER", MenuItemStatus.ACTIVE, true, false, 1L, 1L, Instant.EPOCH);

		assertThrows(IllegalArgumentException.class, () -> resolver.resolve(localBurger, 202L));
		verifyNoInteractions(sourceData);
	}

	private EffectiveMenuSourceData sourceWith(OutletOverrideSnapshot override) {
		return new EffectiveMenuSourceData(OUTLET_ID, ChainStatus.ACTIVE, List.of(), List.of(override), List.of());
	}

	private MenuItem sharedBurger() {
		return new MenuItem(ITEM_ID, "Burger", BigDecimal.valueOf(12), Instant.EPOCH, 1L, 1L, null, "BURGER",
				MenuItemStatus.ACTIVE, true, true, 1L, 1L, Instant.EPOCH);
	}
}
