package com.vishesh.foodcatalog.catalog.api;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.vishesh.foodcatalog.catalog.application.MenuItemVersionConflictException;
import com.vishesh.foodcatalog.catalog.application.OutletOverrideChange;
import com.vishesh.foodcatalog.catalog.application.OutletOverrideService;
import com.vishesh.foodcatalog.catalog.domain.OutletOverride;

/** Verifies the HTTP contract for replacing one sparse outlet override. */
@WebMvcTest(OutletOverrideController.class)
class OutletOverrideControllerMvcTest {
	@Autowired
	private MockMvc mockMvc;

	@MockitoBean
	private OutletOverrideService service;

	@Test
	void replace_returnsResolvedSparseOverrideAndNewItemVersion() throws Exception {
		OutletOverride override = new OutletOverride(20L, 10L, new BigDecimal("11.00"), null, null);
		when(service.replace(20L, 10L, 3L, new BigDecimal("11.00"), null, null))
				.thenReturn(new OutletOverrideChange(override, 4L));

		mockMvc.perform(
				put("/api/v1/outlets/20/menu-items/10/override").contentType(MediaType.APPLICATION_JSON).content("""
						{
						  "expectedMenuItemVersion": 3,
						  "price": 11.00
						}
						""")).andExpect(status().isOk()).andExpect(jsonPath("$.outletId").value(20))
				.andExpect(jsonPath("$.menuItemId").value(10)).andExpect(jsonPath("$.price").value(11.00))
				.andExpect(jsonPath("$.menuItemVersion").value(4));

		verify(service).replace(eq(20L), eq(10L), eq(3L), eq(new BigDecimal("11.00")), eq(null), eq(null));
	}

	@Test
	void replace_rejectsAnEmptyOverrideBeforeCallingTheService() throws Exception {
		mockMvc.perform(
				put("/api/v1/outlets/20/menu-items/10/override").contentType(MediaType.APPLICATION_JSON).content("""
						{"expectedMenuItemVersion":3}
						""")).andExpect(status().isBadRequest());

		verifyNoInteractions(service);
	}

	@Test
	void replace_returnsConflictForAStaleMenuItemVersion() throws Exception {
		when(service.replace(20L, 10L, 1L, new BigDecimal("11.00"), null, null))
				.thenThrow(new MenuItemVersionConflictException("Menu item version is stale"));

		mockMvc.perform(
				put("/api/v1/outlets/20/menu-items/10/override").contentType(MediaType.APPLICATION_JSON).content("""
						{"expectedMenuItemVersion":1,"price":11.00}
						""")).andExpect(status().isConflict()).andExpect(jsonPath("$.status").value(409));
	}
}
