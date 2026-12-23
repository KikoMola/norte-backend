package com.norte.sales.application;

import java.util.List;

import com.norte.shared.application.search.SearchProvider;
import com.norte.shared.application.search.SearchProvider.Hit;
import com.norte.shared.domain.access.BusinessModule;
import com.norte.shared.domain.access.Permission;
import com.norte.shared.domain.access.TenantAccess;

import org.springframework.data.domain.ScrollPosition;
import org.springframework.stereotype.Component;

/** Pedidos de venta por número o cliente en la paleta de comandos (paso 3.4). */
@Component
class SalesOrderSearch implements SearchProvider {

	private final SalesOrderService orders;

	SalesOrderSearch(SalesOrderService orders) {
		this.orders = orders;
	}

	@Override
	public int order() {
		return 34;
	}

	@Override
	public boolean available(TenantAccess access) {
		return access.hasModule(BusinessModule.SALES) && access.can(Permission.SALES_ORDER_READ);
	}

	@Override
	public List<Hit> search(String query, int limit) {
		return orders.list(SalesOrderService.Filter.ALL, query, null, limit, ScrollPosition.keyset())
			.stream()
			.map(order -> new Hit("sales_order", order.id(), order.number(), order.partyName(), null))
			.toList();
	}

}
