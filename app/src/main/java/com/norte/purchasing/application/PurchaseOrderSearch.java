package com.norte.purchasing.application;

import java.util.List;

import com.norte.shared.application.search.SearchProvider;
import com.norte.shared.application.search.SearchProvider.Hit;
import com.norte.shared.domain.access.BusinessModule;
import com.norte.shared.domain.access.Permission;
import com.norte.shared.domain.access.TenantAccess;

import org.springframework.data.domain.ScrollPosition;
import org.springframework.stereotype.Component;

/** Pedidos de compra por número o proveedor en la paleta de comandos (paso 4.1). */
@Component
class PurchaseOrderSearch implements SearchProvider {

	private final PurchaseOrderService orders;

	PurchaseOrderSearch(PurchaseOrderService orders) {
		this.orders = orders;
	}

	@Override
	public int order() {
		return 50;
	}

	@Override
	public boolean available(TenantAccess access) {
		return access.hasModule(BusinessModule.PURCHASING) && access.can(Permission.PURCHASE_ORDER_READ);
	}

	@Override
	public List<Hit> search(String query, int limit) {
		return orders.list(PurchaseOrderService.Filter.ALL, query, null, limit, ScrollPosition.keyset())
			.stream()
			.map(order -> new Hit("purchase_order", order.id(), order.number(), order.partyName(), null))
			.toList();
	}

}
