package com.vishesh.foodcatalog.catalog.persistence.adapter;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.vishesh.foodcatalog.catalog.domain.OutletOverride;
import com.vishesh.foodcatalog.catalog.repository.OutletOverrideRepository;

/**
 * Uses PostgreSQL's unique outlet/item key to replace one complete sparse
 * override without introducing an unnecessary JPA aggregate for this small
 * table.
 */
@Repository("outletOverridePersistenceAdapter")
public class OutletOverridePersistenceAdapter implements OutletOverrideRepository {
	private static final String REPLACE_OVERRIDE = """
			INSERT INTO outlet_override (
				outlet_id, base_menu_item_id, override_price, override_available, override_visible
			) VALUES (?, ?, ?, ?, ?)
			ON CONFLICT (outlet_id, base_menu_item_id) DO UPDATE
			SET override_price = EXCLUDED.override_price,
				override_available = EXCLUDED.override_available,
				override_visible = EXCLUDED.override_visible
			RETURNING outlet_id, base_menu_item_id, override_price, override_available, override_visible
			""";

	private final JdbcTemplate jdbcTemplate;

	public OutletOverridePersistenceAdapter(JdbcTemplate jdbcTemplate) {
		this.jdbcTemplate = jdbcTemplate;
	}

	@Override
	public OutletOverride replace(OutletOverride outletOverride) {
		if (outletOverride == null) {
			throw new IllegalArgumentException("Outlet override is required");
		}

		return jdbcTemplate.queryForObject(REPLACE_OVERRIDE,
				(resultSet, rowNumber) -> new OutletOverride(resultSet.getLong("outlet_id"),
						resultSet.getLong("base_menu_item_id"), resultSet.getBigDecimal("override_price"),
						(Boolean) resultSet.getObject("override_available"),
						(Boolean) resultSet.getObject("override_visible")),
				outletOverride.outletId(), outletOverride.menuItemId(), outletOverride.price(),
				outletOverride.availability(), outletOverride.visibility());
	}
}
