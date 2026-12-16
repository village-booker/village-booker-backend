package com.villagebooker.security;

import com.villagebooker.enums.user.Role;

// The logged-in user: id and email from the JWT, role from the database (JwtAuthFilter), so a role taken away by
// hand in the database counts at once. In controllers: @AuthenticationPrincipal AuthUser user
public record AuthUser(Long id, String email, Role role) {
}
