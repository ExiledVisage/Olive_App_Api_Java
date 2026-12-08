package com.olivamore.api.identity.role;

import java.util.List;

record RoleResponse(Long id, String name, boolean requiresGate, List<String> permissions) {
}
