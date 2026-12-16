package com.vishesh.foodcatalog.catalog.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

import com.vishesh.foodcatalog.catalog.api.MenuItemUpdateRequest;
import com.vishesh.foodcatalog.catalog.domain.MenuGroup;
import com.vishesh.foodcatalog.catalog.domain.MenuItem;
import com.vishesh.foodcatalog.catalog.domain.MenuItemKind;
import com.vishesh.foodcatalog.catalog.domain.MenuItemStatus;
import com.vishesh.foodcatalog.catalog.domain.RestaurantChain;
import com.vishesh.foodcatalog.catalog.effective.domain.EffectiveMenuItem;
import com.vishesh.foodcatalog.catalog.repository.MenuGroupRepository;
import com.vishesh.foodcatalog.catalog.repository.MenuGroupOutletRepository;
import com.vishesh.foodcatalog.catalog.repository.MenuItemRepository;
import com.vishesh.foodcatalog.catalog.repository.OutletRepository;
import com.vishesh.foodcatalog.catalog.repository.RestaurantChainRepository;

import com.vishesh.foodcatalog.catalog.event.application.MenuItemChangedEventFactory;
import com.vishesh.foodcatalog.catalog.event.application.CatalogEventOutboxWriter;
import com.vishesh.foodcatalog.catalog.event.application.OutboxEventFactory;
import com.vishesh.foodcatalog.catalog.event.application.OutboxEventRepository;
import com.vishesh.foodcatalog.catalog.event.domain.MenuItemChangedEvent;
import com.vishesh.foodcatalog.catalog.event.domain.MenuItemChangedEventBuilder;
import com.vishesh.foodcatalog.catalog.event.domain.OutboxEvent;
import com.vishesh.foodcatalog.catalog.event.domain.OutboxEventStatus;
import com.vishesh.foodcatalog.catalog.event.domain.OutboxEventType;

@ExtendWith(MockitoExtension.class)
public class MenuItemServiceTest {
	private static final Long RESTAURANT_CHAIN_ID = 101L;
	private static final Long MENU_ITEM_ID = 701L;
	private static final Long SHARED_MENU_GROUP_ID = 201L;
	private static final Long MENU_CATEGORY_ID = 301L;
	private static final String MENU_ITEM_BUSINESS_CODE = "BURGER-701";
	private static final BigDecimal DEFAULT_ITEM_PRICE = BigDecimal.TEN;
	private static final Instant FIXED_TIME = Instant.parse("2026-01-01T00:00:00Z");

	@Mock
	private MenuItemRepository menuItemRepository;

	@Mock
	private RestaurantChainRepository restaurantChainRepository;

	@Mock
	private OutletRepository outletRepository;

	@Mock
	private MenuGroupRepository menuGroupRepository;

	@Mock
	private MenuGroupOutletRepository menuGroupOutletRepository;

	@Mock
	private MenuItemChangedEventFactory menuItemChangedEventFactory;

	@Mock
	private OutboxEventRepository outboxEventRepository;

	@Mock
	private ObjectMapper objectMapper;

	@Mock
	private BundleRefreshPublisher bundleRefreshPublisher;

	@Mock
	private OutletEffectiveMenuItemResolver outletEffectiveMenuItemResolver;

	MenuItemService service;

	@BeforeEach
	void setUp() {
		service = new MenuItemService(menuItemRepository, restaurantChainRepository, outletRepository,
				menuGroupRepository, menuItemChangedEventFactory,
				new CatalogEventOutboxWriter(new OutboxEventFactory(), outboxEventRepository, objectMapper),
				menuGroupOutletRepository, bundleRefreshPublisher, outletEffectiveMenuItemResolver);

		lenient().when(menuGroupOutletRepository.findOutletIdsByMenuGroupId(anyLong())).thenReturn(List.of());

		MenuItemChangedEvent event = eventBuilder(OutboxEventType.MENU_ITEM_CHANGED, null, 1L)
				.itemChange(BigDecimal.valueOf(12), true, true, MenuItemStatus.ACTIVE, "Veg Burger").build();

		lenient().when(menuItemChangedEventFactory.create(anyLong(), anyLong(), anyLong(), any(), any(), any(), any(),
				any(), any(MenuItemStatus.class), nullable(String.class))).thenReturn(event);

		lenient().when(outletEffectiveMenuItemResolver.resolve(any(MenuItem.class), anyLong()))
				.thenAnswer(invocation -> {
					MenuItem item = invocation.getArgument(0);
					Long outletId = invocation.getArgument(1);
					return new EffectiveMenuItem(item.getId(), outletId, item.getItemName(), item.getItemPrice(),
							item.isAvailability(), item.isVisibility());
				});

		lenient().when(objectMapper.writeValueAsString(any(MenuItemChangedEvent.class))).thenReturn("{\"itemId\":701}");
	}

	@Test
	void createMenuItem_savesNewDraftItem() {
		when(restaurantChainRepository.findById(101L)).thenReturn(Optional.of(mock(RestaurantChain.class)));

		when(menuItemRepository.existsByBusinessCodeAndRestaurantChainId(anyString(), anyLong())).thenReturn(false);

		when(menuItemRepository.save(any(MenuItem.class))).thenAnswer(invocation -> invocation.getArgument(0));

		when(menuGroupRepository.findByIdAndRestaurantChainId(201L, 101L))
				.thenReturn(Optional.of(mock(MenuGroup.class)));

		String businessCode = "BH-GE-101";
		String itemName = "Mc Veg Burger";
		BigDecimal itemPrice = BigDecimal.valueOf(1.5);
		Long restaurantChainId = 101L;
		Long menuGroupId = 201L;
		Long menuCategoryId = 301L;
		Long outletId = null;

		MenuItem menuItem = service.createMenuItem(businessCode, itemName, itemPrice, restaurantChainId, menuGroupId,
				menuCategoryId, outletId);

		assertNotNull(menuItem);
		assertEquals(MenuItemStatus.DRAFT, menuItem.getStatus());
		assertEquals(restaurantChainId, menuItem.getRestaurantChainId());
		assertEquals(itemName, menuItem.getItemName());
		verify(menuItemRepository).save(menuItem);
		assertEquals(0L, menuItem.getVersion());
	}

	@Test
	void createMenuItem_withBundleKind_savesABundleRoot() {
		when(restaurantChainRepository.findById(101L)).thenReturn(Optional.of(mock(RestaurantChain.class)));
		when(menuGroupRepository.findByIdAndRestaurantChainId(201L, 101L))
				.thenReturn(Optional.of(mock(MenuGroup.class)));
		when(menuItemRepository.existsByBusinessCodeAndRestaurantChainId("BURGER-MEAL", 101L)).thenReturn(false);
		when(menuItemRepository.save(any(MenuItem.class))).thenAnswer(invocation -> invocation.getArgument(0));

		MenuItem result = service.createMenuItem("BURGER-MEAL", "Burger Meal", BigDecimal.valueOf(299), 101L, 201L,
				301L, null, MenuItemKind.BUNDLE);

		assertEquals(MenuItemKind.BUNDLE, result.getMenuItemKind());
		verify(menuItemRepository).save(result);
	}

	@Test
	void createMenuItem_rejectsDuplicateBusinessCode() {
		when(restaurantChainRepository.findById(101L)).thenReturn(Optional.of(mock(RestaurantChain.class)));
		when(menuItemRepository.existsByBusinessCodeAndRestaurantChainId(anyString(), anyLong())).thenReturn(true);

		when(menuGroupRepository.findByIdAndRestaurantChainId(201L, 101L))
				.thenReturn(Optional.of(mock(MenuGroup.class)));

		String businessCode = "BH-GE-101";
		String itemName = "Mc Veg Burger";
		BigDecimal itemPrice = BigDecimal.valueOf(1.5);
		Long restaurantChainId = 101L;
		Long menuGroupId = 201L;
		Long menuCategoryId = 301L;
		Long outletId = null;

		assertThrows(DuplicateMenuItemException.class, () -> service.createMenuItem(businessCode, itemName, itemPrice,
				restaurantChainId, menuGroupId, menuCategoryId, outletId));

		verify(menuItemRepository).existsByBusinessCodeAndRestaurantChainId(businessCode, restaurantChainId);
		verify(menuItemRepository, never()).save(any(MenuItem.class));
	}

	@Test
	void createMenuItem_trimsBusinessCodeBeforeCheckingAndSaving() {
		when(restaurantChainRepository.findById(101L)).thenReturn(Optional.of(mock(RestaurantChain.class)));
		when(menuItemRepository.existsByBusinessCodeAndRestaurantChainId("BH-GE-101", 101L)).thenReturn(false);
		when(menuItemRepository.save(any(MenuItem.class))).thenAnswer(invocation -> invocation.getArgument(0));

		when(menuGroupRepository.findByIdAndRestaurantChainId(201L, 101L))
				.thenReturn(Optional.of(mock(MenuGroup.class)));

		MenuItem result = service.createMenuItem("  BH-GE-101  ", "Mc Veg Burger", BigDecimal.valueOf(1.50), 101L, 201L,
				301L, null);

		assertEquals("BH-GE-101", result.getBusinessCode());
		verify(menuItemRepository).existsByBusinessCodeAndRestaurantChainId("BH-GE-101", 101L);
		verify(menuItemRepository).save(result);
	}

	@Test
	void createMenuItem_rejectsMissingRestaurantChain_beforeOwnerChecks() {
		assertThrows(RestaurantChainNotFoundException.class, () -> service.createMenuItem("BH-GE-101", "Mc Veg Burger",
				BigDecimal.valueOf(1.50), 101L, 201L, 301L, null));

		verifyNoInteractions(menuGroupRepository);
		verify(menuItemRepository, never()).existsByBusinessCodeAndRestaurantChainId(anyString(), anyLong());
		verify(menuItemRepository, never()).save(any(MenuItem.class));
	}

	@Test
	void createMenuItem_rejectsNonPositiveRestaurantChainId() {
		String businessCode = "BH-GE-101";
		String itemName = "Mc Veg Burger";
		BigDecimal itemPrice = BigDecimal.valueOf(1.5);
		Long restaurantChainId = -101L;
		Long menuGroupId = 201L;
		Long menuCategoryId = 301L;
		Long outletId = null;

		assertThrows(IllegalArgumentException.class, () -> service.createMenuItem(businessCode, itemName, itemPrice,
				restaurantChainId, menuGroupId, menuCategoryId, outletId));
		verifyNoInteractions(menuItemRepository);
	}

	@Test
	void createMenuItem_rejectsNullDisplayName() {
		String businessCode = "BH-GE-101";
		BigDecimal itemPrice = BigDecimal.valueOf(1.5);
		Long restaurantChainId = 101L;
		Long menuGroupId = 201L;
		Long menuCategoryId = 301L;
		Long outletId = null;

		assertThrows(IllegalArgumentException.class, () -> service.createMenuItem(businessCode, null, itemPrice,
				restaurantChainId, menuGroupId, menuCategoryId, outletId));

		verifyNoInteractions(menuItemRepository);
	}

	@Test
	void createMenuItem_rejectsBlankDisplayName() {
		String businessCode = "BH-GE-101";
		BigDecimal itemPrice = BigDecimal.valueOf(1.5);
		Long restaurantChainId = 101L;
		Long menuGroupId = 201L;
		Long menuCategoryId = 301L;
		Long outletId = null;
		assertThrows(IllegalArgumentException.class, () -> service.createMenuItem(businessCode, "    ", itemPrice,
				restaurantChainId, menuGroupId, menuCategoryId, outletId));
		verifyNoInteractions(menuItemRepository);
	}

	@Test
	void createMenuItem_localItem_checksOutletOwnershipBeforeSaving() {
		when(outletRepository.existsByIdAndRestaurantChainId(anyLong(), anyLong())).thenReturn(true);
		when(restaurantChainRepository.findById(101L)).thenReturn(Optional.of(mock(RestaurantChain.class)));
		when(menuItemRepository.existsByBusinessCodeAndRestaurantChainId(anyString(), anyLong())).thenReturn(false);
		when(menuItemRepository.save(any(MenuItem.class))).thenAnswer(invocation -> invocation.getArgument(0));

		String businessCode = "BH-GE-101";
		String itemName = "Mc Veg Burger";
		BigDecimal itemPrice = BigDecimal.valueOf(1.5);
		Long restaurantChainId = 101L;
		Long menuGroupId = null;
		Long menuCategoryId = 301L;
		Long outletId = 501L;

		MenuItem menuItem = service.createMenuItem(businessCode, itemName, itemPrice, restaurantChainId, menuGroupId,
				menuCategoryId, outletId);

		assertNotNull(menuItem);
		assertEquals(MenuItemStatus.DRAFT, menuItem.getStatus());
		assertEquals(restaurantChainId, menuItem.getRestaurantChainId());
		assertEquals(itemName, menuItem.getItemName());
		verify(menuItemRepository).save(menuItem);
		verify(outletRepository).existsByIdAndRestaurantChainId(outletId, restaurantChainId);
		assertEquals(0L, menuItem.getVersion());
		verifyNoInteractions(menuGroupRepository);

	}

	@Test
	void createMenuItem_sharedItem_doesNotCheckOutletOwnership() {
		when(restaurantChainRepository.findById(101L)).thenReturn(Optional.of(mock(RestaurantChain.class)));
		when(menuItemRepository.existsByBusinessCodeAndRestaurantChainId(anyString(), anyLong())).thenReturn(false);
		when(menuItemRepository.save(any(MenuItem.class))).thenAnswer(invocation -> invocation.getArgument(0));

		when(menuGroupRepository.findByIdAndRestaurantChainId(201L, 101L))
				.thenReturn(Optional.of(mock(MenuGroup.class)));

		String businessCode = "BH-GE-101";
		String itemName = "Mc Veg Burger";
		BigDecimal itemPrice = BigDecimal.valueOf(1.5);
		Long restaurantChainId = 101L;
		Long menuGroupId = 201L;
		Long menuCategoryId = 301L;
		Long outletId = null;

		MenuItem menuItem = service.createMenuItem(businessCode, itemName, itemPrice, restaurantChainId, menuGroupId,
				menuCategoryId, outletId);

		assertNotNull(menuItem);
		assertEquals(MenuItemStatus.DRAFT, menuItem.getStatus());
		assertEquals(restaurantChainId, menuItem.getRestaurantChainId());
		assertEquals(itemName, menuItem.getItemName());
		verify(menuItemRepository).save(menuItem);
		verifyNoInteractions(outletRepository);
		assertEquals(0L, menuItem.getVersion());

	}

	@Test
	void createMenuItem_rejectsMissingOrCrossChainMenuGroup_beforeDuplicateCheck() {
		when(restaurantChainRepository.findById(101L)).thenReturn(Optional.of(mock(RestaurantChain.class)));
		when(menuGroupRepository.findByIdAndRestaurantChainId(201L, 101L)).thenReturn(Optional.empty());

		assertThrows(MenuGroupNotFoundException.class, () -> service.createMenuItem("BH-GE-101", "Halloween Burger",
				BigDecimal.valueOf(1.50), 101L, 201L, 301L, null));

		verify(menuGroupRepository).findByIdAndRestaurantChainId(201L, 101L);
		verify(menuItemRepository, never()).existsByBusinessCodeAndRestaurantChainId(anyString(), anyLong());
		verify(menuItemRepository, never()).save(any(MenuItem.class));
	}

	@Test
	void createMenuItem_rejectsMissingOrMismatchedOutlet_beforeDuplicateCheck() {
		when(restaurantChainRepository.findById(101L)).thenReturn(Optional.of(mock(RestaurantChain.class)));
		when(outletRepository.existsByIdAndRestaurantChainId(501L, 101L)).thenReturn(false);

		assertThrows(OutletNotFoundException.class, () -> service.createMenuItem("BH-GE-101", "Halloween Burger",
				BigDecimal.valueOf(1.50), 101L, null, 301L, 501L));

		verify(outletRepository).existsByIdAndRestaurantChainId(501L, 101L);
		verify(menuItemRepository, never()).existsByBusinessCodeAndRestaurantChainId(anyString(), anyLong());
		verify(menuItemRepository, never()).save(any(MenuItem.class));
	}

	@Test
	void findMenuItemById_returnsItemWhenRepositoryFindsIt() {
		MenuItem existingItem = mock(MenuItem.class);
		when(menuItemRepository.findById(701L)).thenReturn(Optional.of(existingItem));

		MenuItem result = service.findMenuItemById(701L);

		assertEquals(existingItem, result);
		verify(menuItemRepository).findById(701L);
	}

	@Test
	void findMenuItemById_throwsNotFoundWhenRepositoryIsEmpty() {
		when(menuItemRepository.findById(701L)).thenReturn(Optional.empty());

		assertThrows(MenuItemNotFoundException.class, () -> service.findMenuItemById(701L));

		verify(menuItemRepository).findById(701L);
	}

	@Test
	void findMenuItemById_rejectsNullIdBeforeRepositoryCall() {
		assertThrows(IllegalArgumentException.class, () -> service.findMenuItemById(null));

		verifyNoInteractions(menuItemRepository);
	}

	@Test
	void findMenuItemById_rejectsZeroIdBeforeRepositoryCall() {
		assertThrows(IllegalArgumentException.class, () -> service.findMenuItemById(0L));

		verifyNoInteractions(menuItemRepository);
	}

	@Test
	void findMenuItemById_rejectsNegativeIdBeforeRepositoryCall() {
		assertThrows(IllegalArgumentException.class, () -> service.findMenuItemById(-1L));

		verifyNoInteractions(menuItemRepository);
	}

	@Test
	void updateMenuItem_priceOnlyUpdate_changesPriceAndSaves() {
		MenuItem item = persistedItem(0L);
		when(restaurantChainRepository.findById(101L)).thenReturn(Optional.of(mock(RestaurantChain.class)));
		when(menuItemRepository.findByIdAndRestaurantChainId(701L, 101L)).thenReturn(Optional.of(item));
		when(menuItemRepository.save(item)).thenReturn(item);

		MenuItem result = service.updateMenuItem(701L, 101L,
				new com.vishesh.foodcatalog.catalog.api.MenuItemUpdateRequest(0L, BigDecimal.valueOf(12), null, null));

		assertEquals(BigDecimal.valueOf(12), result.getItemPrice());
		assertEquals(0L, item.getVersion());
		assertEquals(true, item.isAvailability());
		assertEquals(true, item.isVisibility());
		verify(menuItemRepository).save(item);
	}

	@Test
	void updateMenuItem_sparseFields_changeOnlyProvidedValues() {
		MenuItem item = persistedItem(2L);
		when(restaurantChainRepository.findById(101L)).thenReturn(Optional.of(mock(RestaurantChain.class)));
		when(menuItemRepository.findByIdAndRestaurantChainId(701L, 101L)).thenReturn(Optional.of(item));
		when(menuItemRepository.save(item)).thenReturn(item);

		service.updateMenuItem(701L, 101L,
				new com.vishesh.foodcatalog.catalog.api.MenuItemUpdateRequest(2L, null, false, null));

		assertEquals(BigDecimal.valueOf(10), item.getItemPrice());
		assertFalse(item.isAvailability());
		assertEquals(true, item.isVisibility());
		verify(menuItemRepository).save(item);
	}

	@Test
	void updateMenuItem_staleVersion_rejectsAndDoesNotSave() {
		MenuItem item = persistedItem(3L);
		when(restaurantChainRepository.findById(101L)).thenReturn(Optional.of(mock(RestaurantChain.class)));
		when(menuItemRepository.findByIdAndRestaurantChainId(701L, 101L)).thenReturn(Optional.of(item));

		assertThrows(MenuItemVersionConflictException.class, () -> service.updateMenuItem(701L, 101L,
				new com.vishesh.foodcatalog.catalog.api.MenuItemUpdateRequest(2L, BigDecimal.valueOf(12), null, null)));

		verify(menuItemRepository, never()).save(any(MenuItem.class));
	}

	@Test
	void updateMenuItem_missingChain_rejectsBeforeLoadingItem() {
		when(restaurantChainRepository.findById(101L)).thenReturn(Optional.empty());

		assertThrows(RestaurantChainNotFoundException.class, () -> service.updateMenuItem(701L, 101L,
				new com.vishesh.foodcatalog.catalog.api.MenuItemUpdateRequest(0L, BigDecimal.valueOf(12), null, null)));

		verifyNoInteractions(menuItemRepository);
	}

	@Test
	void updateMenuItem_missingItemForChain_rejectsAndDoesNotSave() {
		when(restaurantChainRepository.findById(101L)).thenReturn(Optional.of(mock(RestaurantChain.class)));
		when(menuItemRepository.findByIdAndRestaurantChainId(701L, 101L)).thenReturn(Optional.empty());

		assertThrows(MenuItemNotFoundException.class, () -> service.updateMenuItem(701L, 101L,
				new com.vishesh.foodcatalog.catalog.api.MenuItemUpdateRequest(0L, BigDecimal.valueOf(12), null, null)));

		verify(menuItemRepository, never()).save(any(MenuItem.class));
	}

	@Test
	void updateMenuItem_invalidIds_rejectBeforeRepositoryCalls() {
		MenuItemUpdateRequest request = new MenuItemUpdateRequest(0L, BigDecimal.valueOf(12), null, null);

		assertThrows(IllegalArgumentException.class, () -> service.updateMenuItem(0L, 101L, request));
		assertThrows(IllegalArgumentException.class, () -> service.updateMenuItem(701L, 0L, request));

		verifyNoInteractions(menuItemRepository, restaurantChainRepository);
	}

	@Test
	void updateMenuItem_visibilityOnlyUpdate_changesVisibility() {
		MenuItem item = persistedItem(1L);
		when(restaurantChainRepository.findById(101L)).thenReturn(Optional.of(mock(RestaurantChain.class)));
		when(menuItemRepository.findByIdAndRestaurantChainId(701L, 101L)).thenReturn(Optional.of(item));
		when(menuItemRepository.save(item)).thenReturn(item);

		service.updateMenuItem(701L, 101L, new MenuItemUpdateRequest(1L, null, null, false));

		assertFalse(item.isVisibility());
		assertEquals(BigDecimal.valueOf(10), item.getItemPrice());
		assertEquals(true, item.isAvailability());
		verify(menuItemRepository).save(item);
	}

	@Test
	void updateMenuItem_statusOnlyUpdate_changesStatus() {
		MenuItem item = persistedItem(1L);
		when(restaurantChainRepository.findById(101L)).thenReturn(Optional.of(mock(RestaurantChain.class)));
		when(menuItemRepository.findByIdAndRestaurantChainId(701L, 101L)).thenReturn(Optional.of(item));
		when(menuItemRepository.save(item)).thenReturn(item);
		when(menuGroupOutletRepository.findOutletIdsByMenuGroupId(201L)).thenReturn(List.of(501L));

		service.updateMenuItem(701L, 101L, new MenuItemUpdateRequest(1L, null, null, null, MenuItemStatus.HIDDEN));

		assertEquals(MenuItemStatus.HIDDEN, item.getStatus());
		verify(menuItemRepository).save(item);
		verify(menuItemChangedEventFactory).create(anyLong(), anyLong(), anyLong(), any(), any(), any(), anyLong(),
				any(), eq(MenuItemStatus.HIDDEN), nullable(String.class));
		verify(menuItemChangedEventFactory).create(anyLong(), eq(101L), eq(1L), any(), any(), any(), anyLong(), any(),
				eq(MenuItemStatus.HIDDEN), nullable(String.class));
	}

	@Test
	void updateMenuItem_archivedStatus_reachesEventFactory() {
		MenuItem item = persistedItem(1L);
		when(restaurantChainRepository.findById(101L)).thenReturn(Optional.of(mock(RestaurantChain.class)));
		when(menuItemRepository.findByIdAndRestaurantChainId(701L, 101L)).thenReturn(Optional.of(item));
		when(menuItemRepository.save(item)).thenReturn(item);
		when(menuGroupOutletRepository.findOutletIdsByMenuGroupId(201L)).thenReturn(List.of(501L));

		service.updateMenuItem(701L, 101L, new MenuItemUpdateRequest(1L, null, null, null, MenuItemStatus.ARCHIVED));

		verify(menuItemChangedEventFactory).create(anyLong(), anyLong(), anyLong(), any(), any(), any(), anyLong(),
				any(), eq(MenuItemStatus.ARCHIVED), nullable(String.class));
		verify(outboxEventRepository).save(any(OutboxEvent.class));
	}

	@Test
	void updateMenuItem_draftItem_savesCatalogChangeWithoutCreatingCustomerEvent() {
		MenuItem item = persistedItem(1L, MenuItemStatus.DRAFT);
		when(restaurantChainRepository.findById(101L)).thenReturn(Optional.of(mock(RestaurantChain.class)));
		when(menuItemRepository.findByIdAndRestaurantChainId(701L, 101L)).thenReturn(Optional.of(item));
		when(menuItemRepository.save(item)).thenReturn(item);
		when(menuGroupOutletRepository.findOutletIdsByMenuGroupId(201L)).thenReturn(List.of(501L));

		service.updateMenuItem(701L, 101L, new MenuItemUpdateRequest(1L, BigDecimal.valueOf(11), null, null));

		verify(menuItemRepository).save(item);
		verifyNoInteractions(menuItemChangedEventFactory, outboxEventRepository);
	}

	@Test
	void updateMenuItem_draftToActive_createsCompleteActivationOutboxEvent() {
		MenuItem item = persistedItem(1L, MenuItemStatus.DRAFT);
		MenuItemChangedEvent activation = eventBuilder(OutboxEventType.MENU_ITEM_ACTIVATED, 501L, 2L)
				.itemChange(BigDecimal.TEN, true, true, MenuItemStatus.ACTIVE, "Burger").build();
		when(restaurantChainRepository.findById(101L)).thenReturn(Optional.of(mock(RestaurantChain.class)));
		when(menuItemRepository.findByIdAndRestaurantChainId(701L, 101L)).thenReturn(Optional.of(item));
		when(menuItemRepository.save(item)).thenReturn(item);
		when(menuGroupOutletRepository.findOutletIdsByMenuGroupId(201L)).thenReturn(List.of(501L));
		when(menuItemChangedEventFactory.createMenuItemActivated(anyLong(), anyLong(), anyLong(), any(), any(), any(),
				anyLong(), anyString(), any(MenuItemStatus.class), anyString())).thenReturn(activation);

		service.updateMenuItem(701L, 101L, new MenuItemUpdateRequest(1L, null, null, null, MenuItemStatus.ACTIVE));

		verify(menuItemChangedEventFactory).createMenuItemActivated(eq(701L), eq(101L), eq(1L), eq(BigDecimal.TEN),
				eq(true), eq(true), eq(501L), anyString(), eq(MenuItemStatus.ACTIVE), eq("Burger"));
		ArgumentCaptor<OutboxEvent> outbox = ArgumentCaptor.forClass(OutboxEvent.class);
		verify(outboxEventRepository).save(outbox.capture());
		assertEquals(OutboxEventType.MENU_ITEM_ACTIVATED, outbox.getValue().getEventType());
		assertEquals(OutboxEventStatus.PENDING, outbox.getValue().getStatus());
	}

	@Test
	void updateMenuItem_hiddenToActive_includesStoredVisibilityInSparseEvent() {
		MenuItem item = persistedItem(1L, MenuItemStatus.HIDDEN);
		when(restaurantChainRepository.findById(101L)).thenReturn(Optional.of(mock(RestaurantChain.class)));
		when(menuItemRepository.findByIdAndRestaurantChainId(701L, 101L)).thenReturn(Optional.of(item));
		when(menuItemRepository.save(item)).thenReturn(item);
		when(menuGroupOutletRepository.findOutletIdsByMenuGroupId(201L)).thenReturn(List.of(501L));

		service.updateMenuItem(701L, 101L, new MenuItemUpdateRequest(1L, null, null, null, MenuItemStatus.ACTIVE));

		ArgumentCaptor<Boolean> visibility = ArgumentCaptor.forClass(Boolean.class);
		verify(menuItemChangedEventFactory).create(eq(701L), eq(101L), eq(1L), any(), any(), visibility.capture(),
				eq(501L), anyString(), eq(MenuItemStatus.ACTIVE), nullable(String.class));
		assertEquals(Boolean.TRUE, visibility.getValue());
	}

	@Test
	void updateMenuItem_multipleFields_updatesAllProvidedValues() {
		MenuItem item = persistedItem(1L);
		when(restaurantChainRepository.findById(101L)).thenReturn(Optional.of(mock(RestaurantChain.class)));
		when(menuItemRepository.findByIdAndRestaurantChainId(701L, 101L)).thenReturn(Optional.of(item));
		when(menuItemRepository.save(item)).thenReturn(item);

		service.updateMenuItem(701L, 101L, new MenuItemUpdateRequest(1L, BigDecimal.valueOf(12), false, false));

		assertEquals(BigDecimal.valueOf(12), item.getItemPrice());
		assertFalse(item.isAvailability());
		assertFalse(item.isVisibility());
		verify(menuItemRepository).save(item);
	}

	@Test
	void updateMenuItem_localItem_createsOneEventForOwningOutlet() {
		MenuItem item = localPersistedItem(1L, 501L);
		when(restaurantChainRepository.findById(101L)).thenReturn(Optional.of(mock(RestaurantChain.class)));
		when(menuItemRepository.findByIdAndRestaurantChainId(701L, 101L)).thenReturn(Optional.of(item));
		when(menuItemRepository.save(item)).thenReturn(item);

		service.updateMenuItem(701L, 101L, new MenuItemUpdateRequest(1L, BigDecimal.valueOf(12), null, null));

		verify(menuGroupOutletRepository, never()).findOutletIdsByMenuGroupId(anyLong());
		verify(menuItemChangedEventFactory).create(anyLong(), anyLong(), anyLong(), any(), any(), any(), eq(501L),
				any(), any(MenuItemStatus.class), nullable(String.class));
		verify(outboxEventRepository).save(any(OutboxEvent.class));
	}

	@Test
	void updateMenuItem_sharedItem_createsOneEventPerAssignedOutlet() {
		MenuItem item = persistedItem(1L);
		when(restaurantChainRepository.findById(101L)).thenReturn(Optional.of(mock(RestaurantChain.class)));
		when(menuItemRepository.findByIdAndRestaurantChainId(701L, 101L)).thenReturn(Optional.of(item));
		when(menuItemRepository.save(item)).thenReturn(item);
		when(menuGroupOutletRepository.findOutletIdsByMenuGroupId(201L)).thenReturn(List.of(501L, 502L));

		service.updateMenuItem(701L, 101L, new MenuItemUpdateRequest(1L, BigDecimal.valueOf(12), null, null));

		verify(menuGroupOutletRepository).findOutletIdsByMenuGroupId(201L);
		verify(menuItemChangedEventFactory).create(anyLong(), anyLong(), anyLong(), any(), any(), any(), eq(501L),
				any(), any(MenuItemStatus.class), nullable(String.class));
		verify(menuItemChangedEventFactory).create(anyLong(), anyLong(), anyLong(), any(), any(), any(), eq(502L),
				any(), any(MenuItemStatus.class), nullable(String.class));
		verify(outboxEventRepository, times(2)).save(any(OutboxEvent.class));
	}

	@Test
	void updateMenuItem_sharedItemWithoutAssignedOutlets_createsNoEvent() {
		MenuItem item = persistedItem(1L);
		when(restaurantChainRepository.findById(101L)).thenReturn(Optional.of(mock(RestaurantChain.class)));
		when(menuItemRepository.findByIdAndRestaurantChainId(701L, 101L)).thenReturn(Optional.of(item));
		when(menuItemRepository.save(item)).thenReturn(item);
		when(menuGroupOutletRepository.findOutletIdsByMenuGroupId(201L)).thenReturn(List.of());

		service.updateMenuItem(701L, 101L, new MenuItemUpdateRequest(1L, BigDecimal.valueOf(12), null, null));

		verify(outboxEventRepository, never()).save(any(OutboxEvent.class));
	}

	@Test
	void updateMenuItem_priceOnlyUpdate_sendsOnlyChangedFieldsInEvent() {
		MenuItem item = persistedItem(1L);
		when(restaurantChainRepository.findById(101L)).thenReturn(Optional.of(mock(RestaurantChain.class)));
		when(menuItemRepository.findByIdAndRestaurantChainId(701L, 101L)).thenReturn(Optional.of(item));
		when(menuItemRepository.save(item)).thenReturn(item);
		when(menuGroupOutletRepository.findOutletIdsByMenuGroupId(201L)).thenReturn(List.of(401L));

		service.updateMenuItem(item.getId(), item.getRestaurantChainId(),
				new MenuItemUpdateRequest(1L, BigDecimal.valueOf(12), null, null));

		ArgumentCaptor<BigDecimal> priceCaptor = ArgumentCaptor.forClass(BigDecimal.class);
		ArgumentCaptor<Boolean> availabilityCaptor = ArgumentCaptor.forClass(Boolean.class);
		ArgumentCaptor<Boolean> visibilityCaptor = ArgumentCaptor.forClass(Boolean.class);
		ArgumentCaptor<MenuItemStatus> statusCaptor = ArgumentCaptor.forClass(MenuItemStatus.class);
		ArgumentCaptor<String> itemNameCaptor = ArgumentCaptor.forClass(String.class);

		verify(menuItemChangedEventFactory).create(eq(701L), eq(101L), eq(1L), priceCaptor.capture(),
				availabilityCaptor.capture(), visibilityCaptor.capture(), eq(401L), anyString(), statusCaptor.capture(),
				itemNameCaptor.capture());

		assertEquals(BigDecimal.valueOf(12), priceCaptor.getValue());
		assertNull(availabilityCaptor.getValue());
		assertNull(visibilityCaptor.getValue());
		assertNull(itemNameCaptor.getValue());
		assertEquals(MenuItemStatus.ACTIVE, statusCaptor.getValue());
		verify(bundleRefreshPublisher).publishAncestorBundleRefreshes(eq(701L), eq(101L), anyString());

	}

	@Test
	void updateMenuItem_sharedPriceChange_usesEachOutletsResolvedPrice() {
		MenuItem item = persistedItem(1L);
		when(restaurantChainRepository.findById(RESTAURANT_CHAIN_ID))
				.thenReturn(Optional.of(mock(RestaurantChain.class)));
		when(menuItemRepository.findByIdAndRestaurantChainId(MENU_ITEM_ID, RESTAURANT_CHAIN_ID))
				.thenReturn(Optional.of(item));
		when(menuItemRepository.save(item)).thenReturn(item);
		when(menuGroupOutletRepository.findOutletIdsByMenuGroupId(SHARED_MENU_GROUP_ID))
				.thenReturn(List.of(501L, 502L));
		when(outletEffectiveMenuItemResolver.resolve(item, 501L))
				.thenReturn(new EffectiveMenuItem(MENU_ITEM_ID, 501L, "Burger", BigDecimal.valueOf(12), true, true));
		when(outletEffectiveMenuItemResolver.resolve(item, 502L))
				.thenReturn(new EffectiveMenuItem(MENU_ITEM_ID, 502L, "Burger", BigDecimal.valueOf(11), true, true));

		service.updateMenuItem(MENU_ITEM_ID, RESTAURANT_CHAIN_ID,
				new MenuItemUpdateRequest(1L, BigDecimal.valueOf(12), null, null));

		ArgumentCaptor<Long> outletIds = ArgumentCaptor.forClass(Long.class);
		ArgumentCaptor<BigDecimal> prices = ArgumentCaptor.forClass(BigDecimal.class);
		verify(menuItemChangedEventFactory, times(2)).create(eq(MENU_ITEM_ID), eq(RESTAURANT_CHAIN_ID), eq(1L),
				prices.capture(), isNull(), isNull(), outletIds.capture(), anyString(), eq(MenuItemStatus.ACTIVE),
				isNull());
		assertEquals(List.of(501L, 502L), outletIds.getAllValues());
		assertEquals(List.of(BigDecimal.valueOf(12), BigDecimal.valueOf(11)), prices.getAllValues());
	}

	@Test
	void updateMenuItem_sharedAvailabilityAndVisibilityChange_usesEachOutletsResolvedValues() {
		MenuItem item = persistedItem(1L);
		when(restaurantChainRepository.findById(RESTAURANT_CHAIN_ID))
				.thenReturn(Optional.of(mock(RestaurantChain.class)));
		when(menuItemRepository.findByIdAndRestaurantChainId(MENU_ITEM_ID, RESTAURANT_CHAIN_ID))
				.thenReturn(Optional.of(item));
		when(menuItemRepository.save(item)).thenReturn(item);
		when(menuGroupOutletRepository.findOutletIdsByMenuGroupId(SHARED_MENU_GROUP_ID))
				.thenReturn(List.of(501L, 502L));
		when(outletEffectiveMenuItemResolver.resolve(item, 501L))
				.thenReturn(new EffectiveMenuItem(MENU_ITEM_ID, 501L, "Burger", BigDecimal.TEN, false, true));
		when(outletEffectiveMenuItemResolver.resolve(item, 502L))
				.thenReturn(new EffectiveMenuItem(MENU_ITEM_ID, 502L, "Burger", BigDecimal.TEN, true, false));

		service.updateMenuItem(MENU_ITEM_ID, RESTAURANT_CHAIN_ID, new MenuItemUpdateRequest(1L, null, false, true));

		ArgumentCaptor<Long> outletIds = ArgumentCaptor.forClass(Long.class);
		ArgumentCaptor<Boolean> availability = ArgumentCaptor.forClass(Boolean.class);
		ArgumentCaptor<Boolean> visibility = ArgumentCaptor.forClass(Boolean.class);
		verify(menuItemChangedEventFactory, times(2)).create(eq(MENU_ITEM_ID), eq(RESTAURANT_CHAIN_ID), eq(1L),
				isNull(), availability.capture(), visibility.capture(), outletIds.capture(), anyString(),
				eq(MenuItemStatus.ACTIVE), isNull());
		assertEquals(List.of(501L, 502L), outletIds.getAllValues());
		assertEquals(List.of(false, true), availability.getAllValues());
		assertEquals(List.of(true, false), visibility.getAllValues());
	}

	private MenuItem persistedItem(Long version) {
		return persistedItem(version, MenuItemStatus.ACTIVE);
	}

	private MenuItemChangedEventBuilder eventBuilder(OutboxEventType eventType, Long outletId, Long aggregateVersion) {
		return MenuItemChangedEvent.builder().identity(UUID.randomUUID(), null, eventType)
				.target(MENU_ITEM_ID, RESTAURANT_CHAIN_ID, outletId, aggregateVersion).metadata(FIXED_TIME, null);
	}

	private MenuItem persistedItem(Long version, MenuItemStatus status) {
		return new MenuItem(MENU_ITEM_ID, "Burger", DEFAULT_ITEM_PRICE, FIXED_TIME, SHARED_MENU_GROUP_ID,
				MENU_CATEGORY_ID, null, MENU_ITEM_BUSINESS_CODE, status, true, true, version, RESTAURANT_CHAIN_ID,
				FIXED_TIME);
	}

	private MenuItem localPersistedItem(Long version, Long outletId) {
		return new MenuItem(MENU_ITEM_ID, "Burger", DEFAULT_ITEM_PRICE, FIXED_TIME, null, MENU_CATEGORY_ID, outletId,
				MENU_ITEM_BUSINESS_CODE, MenuItemStatus.ACTIVE, true, true, version, RESTAURANT_CHAIN_ID, FIXED_TIME);
	}

}
