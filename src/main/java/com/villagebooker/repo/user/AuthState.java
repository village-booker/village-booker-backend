package com.villagebooker.repo.user;

import com.villagebooker.enums.user.Role;

import java.time.Instant;

// what JwtAuthFilter needs about the user behind a token (UserRepo.findAuthStateById)
public record AuthState(Role role, Instant blockedAt, int tokenVersion) {
}
