package com.norte.shared.api;

import com.norte.contract.api.UsersApi;
import com.norte.contract.model.UserDto;
import com.norte.contract.model.UserListDto;
import com.norte.shared.api.security.RequiresPermission;
import com.norte.shared.application.users.TenantUsers;
import com.norte.shared.domain.access.Permission;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

/** Usuarios del tenant para elegir responsable (paso 2.5). */
@RestController
class UsersController implements UsersApi {

	private final TenantUsers users;

	UsersController(TenantUsers users) {
		this.users = users;
	}

	@Override
	@RequiresPermission(Permission.USER_READ)
	public ResponseEntity<UserListDto> listUsers() {
		users.touchCurrent();
		return ResponseEntity.ok(new UserListDto(users.list().stream().map(user -> {
			var dto = new UserDto(user.id(), user.username(), user.name());
			dto.setEmail(user.email());
			return dto;
		}).toList()));
	}

}
