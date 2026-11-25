package com.villagebooker.dto.user;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record AdminDeleteUserRequest(@NotBlank @Size(max = 255) String reason) {
}
